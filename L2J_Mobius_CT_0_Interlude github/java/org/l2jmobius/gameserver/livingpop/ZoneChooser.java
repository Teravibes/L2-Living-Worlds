/*
 * Copyright (c) 2013 L2jMobius
 *
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntPredicate;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Teleport;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Town;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Zone;

/**
 * Picks the hunting zone a bot goes to next and how it gets there, the way L2Solo's spot selection does: newbies stay in
 * their race's newbie grounds, a bot keeps its zone while it still fits and is not crowded, and otherwise it picks among
 * the zones that fit its level best, skipping full ones (unless all are full, then the least crowded) and ones it cannot afford to reach. Pure (randomness comes from
 * the caller's {@link Random}).
 */
public final class ZoneChooser
{
	/** A zone counts as reachable on foot from a town when its center is this close to the town. */
	/** A zone is in the pool of good choices when it is worth at least this share of the best one to the bot. */
	public static final double POOL_SHARE = 0.75;
	/** A bot leaves the zone it is in when another that fits is worth this much more (its worth is under this share of the best). */
	public static final double STAY_SHARE = 0.7;
	public static final double WALK_RANGE = 15000;
	/** Levels past a zone's top a bot keeps hunting there when its monster level is unknown (L2Solo allows about 4). */
	public static final int OUTLEVEL_SLACK = 4;
	/** The furthest below its level a bot looks for a zone that pays when nothing within {@link #OUTLEVEL_SLACK} does. */
	public static final int RETREAT_MAX = 10;
	/** Up to this level a bot prefers zones near its race's home village, like a new player (L2Solo: about 20). */
	public static final int LOCAL_UNTIL_LEVEL = 20;
	/** One bot for every this many monsters a zone spawns, at most (FPC-438). */
	public static final double MONSTERS_PER_BOT = 2.0;
	/** The fewest bots a zone with monsters takes. */
	public static final int MIN_ZONE_CAPACITY = 3;
	/** How far from its home village's newbie grounds a zone may be to count as local (L2Solo's starter region). */
	public static final double LOCAL_RADIUS = 42000;
	/**
	 * From this level a newbie whose race's newbie grounds are crowded hunts the fields around them instead (FPC-479): a whole
	 * race is born there within hours, far more than the grounds' monsters keep busy.
	 */
	public static final int STARTER_SPILL_LEVEL = 5;
	/**
	 * A zone that spawns fewer monsters than this (a quest monster's own small ground, a stray spawn or two) is left to the
	 * quests that need it: ordinary hunting never picks it (FPC-480). A zone with no monster counts in the data keeps its place.
	 */
	public static final int MIN_HUNT_MONSTERS = 3;

	private ZoneChooser()
	{
	}

	/** How a bot gets from a town to a zone. */
	public enum Way
	{
		/** On foot from the town. */
		WALK,
		/** This town's gatekeeper goes there directly. */
		GATEKEEPER,
		/** Gatekeeper to another town first, then that town's gatekeeper. */
		HOP,
		/** A dungeon: gatekeeper to the town nearest its Dungeon Gatekeeper (none when it is this town), then on foot to him; his teleport is free. */
		ENTRANCE,
		/** A dungeon, by the Dusk priestess' hunting-grounds hop (paid in Ancient Adena), then on foot to the Dungeon Gatekeeper. */
		PRIEST
	}

	/**
	 * A zone and the way there.
	 * @param zone the zone
	 * @param way how to get there
	 * @param viaTown for {@link Way#HOP}, the town to hop through; otherwise null
	 * @param fee total gatekeeper fees
	 * @param arrival where the last teleport lands (for {@link Way#WALK}, the town arrival point)
	 */
	public record Choice(Zone zone, Way way, String viaTown, long fee, Point arrival)
	{
	}

	/**
	 * The situation the choice is made in.
	 * @param level bot level
	 * @param race bot race label
	 * @param currentZone the zone it hunts in now, or null
	 * @param town the town it leaves from
	 * @param budget adena it may spend on fees
	 * @param occupancy how many bots are in or heading to each zone (the bot itself excluded)
	 * @param capacity how many bots a zone takes before it counts as full
	 * @param avoid a zone it is staying away from after dying there, or null
	 * @param avoided all the zones it is staying away from (it can remember up to {@link ColdRisk#MAX_AVOIDS}), also those in {@code avoid}
	 * @param freeTeleport whether the bot's own level is low enough for the gatekeepers to teleport it for free (the server's
	 *            MaxFreeTeleportLevel); its own level, not {@code level}, which drops while it avoids a zone
	 * @param hasEscape whether the bot carries a Scroll of Escape. Without one it does not go where there is no way home on foot
	 *            or by gatekeeper (an island without a town; see {@link #needsEscape})
	 * @param wary a zone it died in once not long ago, or null
	 * @param scorer what hunting a zone is worth this bot, in net experience an hour (after the experience its deaths cost), or null to choose by level fit alone; NaN for a zone it cannot judge
	 * @param stay how long it has hunted its zone and the shortest stay (CrowdStickiness), or null for the old rule: it leaves at once for a zone that is clearly better, the trip not counted
	 * @param canEnter whether the bot may be in a zone now (the Seven Signs decide for a Catacomb or Necropolis), or null when every zone is open to it
	 */
	public record Situation(int level, String race, Zone currentZone, Town town, long budget, Map<String, Integer> occupancy, int capacity, String avoid, boolean freeTeleport, boolean hasEscape, String wary, java.util.function.ToDoubleFunction<Zone> scorer, CrowdRules.Stay stay, List<String> avoided, java.util.function.Predicate<Zone> canEnter)
	{
		public Situation(int level, String race, Zone currentZone, Town town, long budget, Map<String, Integer> occupancy, int capacity, String avoid, boolean freeTeleport, boolean hasEscape, String wary, java.util.function.ToDoubleFunction<Zone> scorer, CrowdRules.Stay stay, List<String> avoided)
		{
			this(level, race, currentZone, town, budget, occupancy, capacity, avoid, freeTeleport, hasEscape, wary, scorer, stay, avoided, null);
		}

		public Situation(int level, String race, Zone currentZone, Town town, long budget, Map<String, Integer> occupancy, int capacity, String avoid, boolean freeTeleport, boolean hasEscape, String wary, java.util.function.ToDoubleFunction<Zone> scorer, java.util.function.Predicate<Zone> canEnter)
		{
			this(level, race, currentZone, town, budget, occupancy, capacity, avoid, freeTeleport, hasEscape, wary, scorer, null, List.of(), canEnter);
		}

		public Situation(int level, String race, Zone currentZone, Town town, long budget, Map<String, Integer> occupancy, int capacity, String avoid, boolean freeTeleport, boolean hasEscape, String wary, java.util.function.ToDoubleFunction<Zone> scorer)
		{
			this(level, race, currentZone, town, budget, occupancy, capacity, avoid, freeTeleport, hasEscape, wary, scorer, null, List.of(), null);
		}

		public Situation(int level, String race, Zone currentZone, Town town, long budget, Map<String, Integer> occupancy, int capacity, String avoid, boolean freeTeleport, boolean hasEscape, String wary)
		{
			this(level, race, currentZone, town, budget, occupancy, capacity, avoid, freeTeleport, hasEscape, wary, null);
		}

		public Situation(int level, String race, Zone currentZone, Town town, long budget, Map<String, Integer> occupancy, int capacity, String avoid, boolean freeTeleport, boolean hasEscape)
		{
			this(level, race, currentZone, town, budget, occupancy, capacity, avoid, freeTeleport, hasEscape, null, null);
		}

		public Situation(int level, String race, Zone currentZone, Town town, long budget, Map<String, Integer> occupancy, int capacity)
		{
			this(level, race, currentZone, town, budget, occupancy, capacity, null, false, true);
		}

		public Situation(int level, String race, Zone currentZone, Town town, long budget, Map<String, Integer> occupancy, int capacity, String avoid)
		{
			this(level, race, currentZone, town, budget, occupancy, capacity, avoid, false, true);
		}

		public Situation(int level, String race, Zone currentZone, Town town, long budget, Map<String, Integer> occupancy, int capacity, String avoid, boolean freeTeleport)
		{
			this(level, race, currentZone, town, budget, occupancy, capacity, avoid, freeTeleport, true);
		}

		/** @return whether the bot died once in this zone not long ago and should prefer another that fits */
		boolean warns(Zone zone)
		{
			return (wary != null) && (wary.equals(zone.name()) || wary.equals(zone.ground())); // deaths count per ground
		}

		/** @return whether the bot may not be in this zone now (a Seven Signs dungeon its side is shut out of, or a zone the bots lately found too little to fight in, FPC-546) */
		boolean shut(Zone zone)
		{
			return (canEnter != null) && !canEnter.test(zone);
		}

		boolean avoids(Zone zone)
		{
			return ((avoid != null) && (avoid.equals(zone.name()) || avoid.equals(zone.ground()))) || ((avoided != null) && (avoided.contains(zone.name()) || avoided.contains(zone.ground()))); // a ground avoided after deaths, or one area it was dry in; up to ColdRisk.MAX_AVOIDS of them
		}

		/** @return what the zone is worth this bot, or NaN when there is no scorer or the zone is not one it can judge */
		double worth(Zone zone)
		{
			return (scorer == null) ? Double.NaN : scorer.applyAsDouble(zone);
		}

		/** @return whether the bot should stay away from this zone because it has no scroll to get back from it */
		boolean cannotReturnFrom(Zone zone, ZoneCatalog catalog)
		{
			return !hasEscape && needsEscape(zone, catalog);
		}
	}

	/**
	 * @param zone a zone
	 * @param catalog the catalog
	 * @return whether getting home from the zone takes a Scroll of Escape: no town with shops on its own land, so there is no
	 *         way back on foot and no gatekeeper there (Devil's Isle)
	 */
	public static boolean needsEscape(Zone zone, ZoneCatalog catalog)
	{
		final Town home = catalog.nearestShoppingTown(zone.center());
		return (home == null) || !catalog.sameLand(zone.center(), home.arrival());
	}

	/**
	 * Chooses the zone.
	 * @param situation the situation
	 * @param catalog the catalog
	 * @param random randomness for variety among equally good zones
	 * @return the choice, or null when no fitting zone can be reached (the bot then stays where it is)
	 */
	public static Choice choose(Situation situation, ZoneCatalog catalog, Random random)
	{
		final Town town = situation.town();
		if (town == null)
		{
			return null;
		}

		// Newbies hunt in their own race's newbie grounds, like new players.
		for (Zone zone : catalog.zones())
		{
			// By its own level: while it avoids a zone it picks as if a little lower, which must not send a level 11 or 12
			// bot back to newbie grounds it has outgrown (FPC-320). They end where their monsters stop paying (FPC-485).
			if (zone.isStarter() && zone.starterRace().equals(situation.race()) && (ownLevel(situation) <= zone.lastLevel()) && !situation.avoids(zone) && !starterCrowded(zone, situation))
			{
				// On foot from a town on their land, by gatekeeper from one across the water (FPC-277).
				final Choice starter = route(zone, town, catalog, situation.freeTeleport());
				if ((starter != null) && (starter.fee() <= situation.budget()))
				{
					return starter;
				}
			}
		}

		// Keep the current zone until it is outgrown (more than Zone.OUTGROWN_GAP levels above its average monster) and
		// while it is not clearly overcrowded. A zone just at its limit is kept: the bots already there do not all bounce
		// out to another one.
		final Zone current = situation.currentZone();
		if ((current != null) && !current.isStarter() && huntable(current) && !situation.avoids(current) && !situation.shut(current) && !situation.warns(current) && !situation.cannotReturnFrom(current, catalog) && (situation.level() >= current.minLevel()) && (situation.level() <= current.lastLevel()) && !overFull(current, situation) && !clearlyWorse(current, situation, catalog, town) && !(situation.worth(current) < 0.0))
		{
			final Choice stay = route(current, town, catalog, situation.freeTeleport());
			if ((stay != null) && (stay.fee() <= situation.budget()))
			{
				return stay;
			}
		}

		final List<Choice> options = new ArrayList<>();
		final List<Choice> crowded = new ArrayList<>();
		for (Zone zone : catalog.zones())
		{
			if (zone.isStarter() || !huntable(zone) || !zone.suits(situation.level()) || situation.avoids(zone) || situation.shut(zone) || situation.cannotReturnFrom(zone, catalog))
			{
				continue;
			}
			final Choice choice = route(zone, town, catalog, situation.freeTeleport());
			if ((choice != null) && (choice.fee() <= situation.budget()))
			{
				(full(zone, situation) ? crowded : options).add(choice);
			}
		}
		// One death in a zone is a warning: it moves on to another zone that fits when there is one. With none, it stays.
		if ((options.size() > 1) || !crowded.isEmpty())
		{
			final List<Choice> others = new ArrayList<>(options);
			others.removeIf(c -> situation.warns(c.zone()));
			if (!others.isEmpty())
			{
				options.clear();
				options.addAll(others);
			}
			else if (crowded.stream().anyMatch(c -> !situation.warns(c.zone())))
			{
				// Only the warned zone is open and the others that fit are just crowded: crowded is a preference, a death is a warning.
				options.clear();
				crowded.removeIf(c -> situation.warns(c.zone()));
			}
		}
		retreatIfLosing(options, crowded, situation, catalog, town);
		if (options.isEmpty())
		{
			// The zone limit is a preference, not a wall: when every zone that fits is full, the bot still travels the
			// normal way, to the least crowded of them, so a large population spreads out instead of piling up.
			if (crowded.isEmpty())
			{
				return starterFallback(situation, catalog); // fail-safe: nothing fits (say, a race with no newbie grounds in the data)
			}
			crowded.sort(Comparator.comparingInt((Choice c) -> occupancy(c.zone(), situation)).thenComparingDouble(c -> fitScore(c.zone(), situation.level())).thenComparingLong(Choice::fee));
			return crowded.get(0);
		}

		// Young bots stay near home when there is anything suitable there, instead of crossing the map at level 11.
		if (situation.level() <= LOCAL_UNTIL_LEVEL)
		{
			final Point home = home(situation.race(), catalog);
			if (home != null)
			{
				final List<Choice> local = new ArrayList<>();
				for (Choice option : options)
				{
					if (option.zone().center().distance(home) <= LOCAL_RADIUS)
					{
						local.add(option);
					}
				}
				if (!local.isEmpty())
				{
					options.clear();
					options.addAll(local);
				}
			}
		}

		// With the zone model: what each zone is worth to this bot (its gear, potions and the deaths it would cost), best first. Zones it cannot judge keep the fit order.
		final List<Choice> scored = new ArrayList<>();
		for (Choice option : options)
		{
			if (!Double.isNaN(situation.worth(option.zone())))
			{
				scored.add(option);
			}
		}
		if (!scored.isEmpty())
		{
			scored.sort(Comparator.comparingDouble((Choice c) -> -situation.worth(c.zone())).thenComparingLong(Choice::fee));
			final double top = situation.worth(scored.get(0).zone());
			// Only zones that are worth something near the best: a bot is not sent to a zone that earns a fraction of what another does.
			scored.removeIf(c -> (top > 0.0) && (situation.worth(c.zone()) < (top * POOL_SHARE)));
			final int worthPool = Math.min(3, scored.size());
			return scored.get((random == null) ? 0 : random.nextInt(worthPool));
		}

		// Best fit first: a level about a third of the way into the zone's range (room to grow), then the cheapest trip.
		options.sort(Comparator.comparingDouble((Choice c) -> fitScore(c.zone(), situation.level())).thenComparingLong(Choice::fee));
		final int pool = Math.min(3, options.size());
		return options.get((random == null) ? 0 : random.nextInt(pool));
	}

	/**
	 * The last resort for a young bot nothing else suits: the newbie grounds of any race nearest its town that it can still
	 * use and afford. It runs only when no zone fits at all, so a bot whose race has no grounds of its own (a typo in the
	 * data, a new race) is never left standing where it is.
	 * @return the choice, or null when there are no newbie grounds it can use
	 */
	/**
	 * When every zone that fits the bot's level nets it a loss (its deaths cost more experience than its kills give: weak gear,
	 * no potions, a hard class), a zone a few levels below pays better and keeps it alive until it grows into the band. Looks
	 * down {@link #OUTLEVEL_SLACK} levels first and up to {@link #RETREAT_MAX} only when nothing closer pays; the zone worth already
	 * drops a zone whose monsters are past the server's experience level gap. Does nothing without zone worths, or while any zone that fits pays.
	 * A full zone that fits and pays counts too: when every such zone is full the bot goes to the least crowded of them, not
	 * below its level (FPC-319).
	 */
	private static void retreatIfLosing(List<Choice> options, List<Choice> crowded, Situation situation, ZoneCatalog catalog, Town town)
	{
		double best = Double.NEGATIVE_INFINITY;
		boolean known = false;
		final List<Choice> fitting = new ArrayList<>(options);
		fitting.addAll(crowded);
		for (Choice option : fitting)
		{
			final double worth = situation.worth(option.zone());
			if (!Double.isNaN(worth))
			{
				known = true;
				best = Math.max(best, worth);
			}
		}
		if ((!known && !fitting.isEmpty()) || (best > 0.0))
		{
			return;
		}
		Choice top = null;
		for (int depth : new int[] { OUTLEVEL_SLACK, RETREAT_MAX }) // a short step down first; the long one only when nothing close pays
		{
			double topWorth = Math.max(0.0, best);
			for (Zone zone : catalog.zones())
			{
				if (zone.isStarter() || !huntable(zone) || zone.fits(situation.level()) || (zone.maxLevel() >= situation.level()) || (zone.maxLevel() < (situation.level() - depth)) || situation.avoids(zone) || situation.shut(zone) || situation.cannotReturnFrom(zone, catalog) || full(zone, situation))
				{
					continue;
				}
				final double worth = situation.worth(zone);
				final Choice choice = Double.isNaN(worth) ? null : route(zone, town, catalog, situation.freeTeleport());
				if ((choice != null) && (choice.fee() <= situation.budget()) && (worth > topWorth))
				{
					top = choice;
					topWorth = worth;
				}
			}
			if (top != null)
			{
				break;
			}
		}
		if (top != null)
		{
			options.clear();
			options.add(top);
		}
	}

	private static Choice starterFallback(Situation situation, ZoneCatalog catalog)
	{
		Choice nearest = null;
		double nearestDistance = Double.MAX_VALUE;
		for (Zone zone : catalog.zones())
		{
			if (!zone.isStarter() || (situation.level() > zone.maxLevel()) || situation.avoids(zone))
			{
				continue;
			}
			final Choice choice = route(zone, situation.town(), catalog, situation.freeTeleport());
			if ((choice == null) || (choice.fee() > situation.budget()))
			{
				continue;
			}
			final double distance = zone.center().distance(situation.town().arrival());
			if (distance < nearestDistance)
			{
				nearest = choice;
				nearestDistance = distance;
			}
		}
		return nearest;
	}

	/**
	 * The cheapest way from a town to a zone, at the listed fees.
	 * @param zone the zone
	 * @param town the town
	 * @param catalog the catalog (for hops)
	 * @return the way, or null when the zone cannot be reached from this town
	 */
	public static Choice route(Zone zone, Town town, ZoneCatalog catalog)
	{
		return cheapest(zone, town, catalog);
	}

	/**
	 * The cheapest way from a town to a zone, for a bot that may be low enough in level to teleport for free.
	 * @param zone the zone
	 * @param town the town
	 * @param catalog the catalog (for hops)
	 * @param freeTeleport true when the gatekeepers charge this bot nothing (it is at or below the server's MaxFreeTeleportLevel)
	 * @return the way, with no fee when {@code freeTeleport}, or null when the zone cannot be reached from this town
	 */
	public static Choice route(Zone zone, Town town, ZoneCatalog catalog, boolean freeTeleport)
	{
		final Choice way = cheapest(zone, town, catalog);
		return (freeTeleport && (way != null) && (way.fee() > 0)) ? new Choice(way.zone(), way.way(), way.viaTown(), 0L, way.arrival()) : way;
	}

	/**
	 * The cheapest way from a town to a zone for a bot of this level: free when the catalog's free teleport level covers it
	 * (FPC-300), as for a player.
	 * @param level the bot's own level
	 */
	public static Choice route(Zone zone, Town town, ZoneCatalog catalog, int level)
	{
		return route(zone, town, catalog, (catalog.freeTeleportLevel() > 0) && (level <= catalog.freeTeleportLevel()));
	}

	private static Choice cheapest(Zone zone, Town town, ZoneCatalog catalog)
	{
		// Never on foot across water (FPC-277): a zone on another island is reached through the gatekeepers only.
		final boolean sameLand = catalog.sameLand(zone.center(), town.arrival());
		if (sameLand && !zone.isSevenSigns() && (zone.center().distance(town.arrival()) <= WALK_RANGE)) // a dungeon is below the ground: only its gatekeeper gets in
		{
			return new Choice(zone, Way.WALK, null, 0L, town.arrival());
		}
		if (zone.isStarter())
		{
			// Far newbie grounds: the gatekeeper to the shopping town on their land, then on foot. Walking them from any
			// town on the same land sent bots across the whole continent, Giran to the Elven Village (FPC-296); on foot
			// only from that town itself or when no gatekeeper goes there.
			final Town home = catalog.nearestShoppingTown(zone.center());
			final boolean homeOnLand = (home != null) && catalog.sameLand(zone.center(), home.arrival());
			final long fee = !homeOnLand || home.name().equals(town.name()) ? -1L : catalog.feesFrom(town).getOrDefault(home.name(), -1L);
			if (fee >= 0)
			{
				return new Choice(zone, Way.GATEKEEPER, null, fee, home.arrival());
			}
			return sameLand ? new Choice(zone, Way.WALK, null, 0L, town.arrival()) : null;
		}
		if (zone.entrance() != null)
		{
			return entranceWay(zone, town, catalog);
		}
		final Town walkFrom = (zone.walkFrom() == null) ? null : catalog.town(zone.walkFrom());
		if ((walkFrom != null) && catalog.sameLand(zone.center(), walkFrom.arrival()))
		{
			// FPC-768: its landing's walk crosses ground far above its level (Execution Ground through Tanor Canyon, 72 deaths in one night)
			// or goes the long way round (Gorgon's Flower Garden from Hardin's Academy): on foot from that town, by gatekeeper to it from another.
			if (walkFrom.name().equals(town.name()))
			{
				return new Choice(zone, Way.WALK, null, 0L, town.arrival());
			}
			final Long fee = catalog.feesFrom(town).get(walkFrom.name());
			if (fee != null)
			{
				return new Choice(zone, Way.GATEKEEPER, null, fee, walkFrom.arrival());
			}
		}
		final Teleport direct = zone.teleportFrom(town.name());
		if (direct != null)
		{
			return new Choice(zone, Way.GATEKEEPER, null, direct.fee(), direct.arrival());
		}
		// Through any chain of gatekeepers (Gludin Village to Talking Island to Giran, say), the whole trip's fees added up so
		// the bot knows what it costs before it sets out.
		final Map<String, Long> fees = catalog.feesFrom(town);
		Choice best = null;
		for (Teleport teleport : zone.teleports())
		{
			final Long hop = fees.get(teleport.town());
			if (hop == null)
			{
				continue;
			}
			final long fee = hop + teleport.fee();
			if ((best == null) || (fee < best.fee()))
			{
				best = new Choice(zone, Way.HOP, teleport.town(), fee, teleport.arrival());
			}
		}
		return best;
	}

	/**
	 * The way to a dungeon's Dungeon Gatekeeper: the gatekeeper hop to the town nearest to him that this town's gatekeepers reach (and that
	 * lies on his land), the fees of the hops added up. The Dusk priestess' hop (Ancient Adena) is the bot's own choice later, {@link ColdLife}.
	 */
	private static Choice entranceWay(Zone zone, Town town, ZoneCatalog catalog)
	{
		final Point gate = zone.entrance().gate();
		final Map<String, Long> fees = catalog.feesFrom(town);
		Town home = null;
		for (Town candidate : catalog.towns())
		{
			// His x and y at the town's height: some gatekeepers stand in the sunken ziggurat, inside the dungeon's z band, whose island is not for walking.
			if (fees.containsKey(candidate.name()) && catalog.sameLand(candidate.arrival(), new Point(gate.x(), gate.y(), candidate.arrival().z())) && ((home == null) || (candidate.arrival().distance(gate) < home.arrival().distance(gate))))
			{
				home = candidate;
			}
		}
		return (home == null) ? null : new Choice(zone, Way.ENTRANCE, home.name(), fees.get(home.name()), home.arrival());
	}

	/**
	 * The way on for a bot too poor for any gatekeeper: on foot, however far, to the zone nearest its town that fits its
	 * level and lies on the same land, one that is not full when there is one. A bot that has outgrown every zone on its
	 * land takes the highest one below its level.
	 * @param situation the situation
	 * @param catalog the catalog
	 * @return the walk, or null when no zone on its land fits or lies below its level
	 */
	public static Choice walkFallback(Situation situation, ZoneCatalog catalog)
	{
		final Town town = situation.town();
		if (town == null)
		{
			return null;
		}
		Zone best = null;
		boolean bestFull = true;
		double bestDistance = Double.MAX_VALUE;
		for (Zone zone : catalog.zones())
		{
			// Never on foot across the sea (FPC-277).
			if (zone.isStarter() || !huntable(zone) || zone.isSevenSigns() || !zone.suits(situation.level()) || situation.avoids(zone) || !catalog.sameLand(zone.center(), town.arrival()))
			{
				continue;
			}
			final boolean full = full(zone, situation);
			final double distance = zone.center().distance(town.arrival());
			if ((best == null) || (bestFull && !full) || ((bestFull == full) && (distance < bestDistance)))
			{
				best = zone;
				bestFull = full;
				bestDistance = distance;
			}
		}
		if (best == null)
		{
			// Outgrown every zone on this land (a level 17 on Talking Island, whose zones end at 16) and too poor to leave:
			// hunt the highest zone it has outgrown rather than wait in town forever (FPC-297).
			for (Zone zone : catalog.zones())
			{
				if (zone.isStarter() || !huntable(zone) || zone.isSevenSigns() || (top(zone) >= situation.level()) || situation.avoids(zone) || !catalog.sameLand(zone.center(), town.arrival()))
				{
					continue;
				}
				final double distance = zone.center().distance(town.arrival());
				if ((best == null) || (top(zone) > top(best)) || ((top(zone) == top(best)) && (distance < bestDistance)))
				{
					best = zone;
					bestDistance = distance;
				}
			}
		}
		return (best == null) ? null : new Choice(best, Way.WALK, null, 0L, town.arrival());
	}

	/** @return the highest level a bot picks this zone at: its top, or less when it is outgrown sooner */
	private static int top(Zone zone)
	{
		return Math.min(zone.maxLevel(), zone.lastLevel());
	}

	/** The center of the race's newbie grounds, standing in for its home village; null when the race has none. */
	private static Point home(String race, ZoneCatalog catalog)
	{
		for (Zone zone : catalog.zones())
		{
			if (zone.isStarter() && zone.starterRace().equals(race))
			{
				return zone.center();
			}
		}
		return null;
	}

	/** @return the bot's own level: {@link Situation#level()} is two lower while it avoids a zone ({@link ColdRisk#AVOID_LEVEL_PENALTY}) */
	private static int ownLevel(Situation situation)
	{
		return ((situation.avoid() != null) || ((situation.avoided() != null) && !situation.avoided().isEmpty())) ? (situation.level() + ColdRisk.AVOID_LEVEL_PENALTY) : situation.level();
	}

	private static int occupancy(Zone zone, Situation situation)
	{
		final Integer count = (situation.occupancy() == null) ? null : situation.occupancy().get(zone.name());
		return (count == null) ? 0 : count.intValue();
	}

	static boolean full(Zone zone, Situation situation)
	{
		if (crowdedLately(zone))
		{
			return true;
		}
		final Integer count = (situation.occupancy() == null) ? null : situation.occupancy().get(zone.name());
		final int capacity = capacityOf(zone, situation.capacity());
		return (capacity > 0) && (count != null) && (count.intValue() >= capacity);
	}

	/** How long a zone counts as full after a hunt there found nothing because other bots held every monster in reach (FPC-518). */
	public static final long CROWDED_MS = 60L * 60 * 1000;

	/**
	 * Zones a hunt lately found crowded (FPC-518), with the LivingClock time the mark runs out. Not saved: it only steers the next choices,
	 * and the first empty hunts after a restart mark a zone that is still crowded again.
	 */
	private static final Map<String, Long> CROWDED_UNTIL = new ConcurrentHashMap<>();

	/** Marks a zone as crowded for {@link #CROWDED_MS}: bots choosing a zone pick it only when no zone with room fits them (FPC-518). */
	public static void markCrowded(String zoneName, long now)
	{
		if (zoneName != null)
		{
			CROWDED_UNTIL.put(zoneName, now + CROWDED_MS);
		}
	}

	/** @return whether a hunt in the zone found it crowded within the last {@link #CROWDED_MS} */
	static boolean crowdedLately(Zone zone)
	{
		final Long until = CROWDED_UNTIL.get(zone.name());
		if (until == null)
		{
			return false;
		}
		if (until.longValue() <= LivingClock.now())
		{
			CROWDED_UNTIL.remove(zone.name(), until);
			return false;
		}
		return true;
	}

	/**
	 * How many bots a zone takes (FPC-438): the ZoneCapacity setting, but no more than one bot for every
	 * {@link #MONSTERS_PER_BOT} monsters it spawns, so a small zone (The Immortal Plateau's 11 monsters) is not shared by a
	 * dozen bots that then find nothing to fight. At least {@link #MIN_ZONE_CAPACITY}; a zone with no monster counts keeps the setting.
	 * @param zone the zone
	 * @param capacity the ZoneCapacity setting (0 or less: no limit)
	 * @return its limit
	 */
	public static int capacityOf(Zone zone, int capacity)
	{
		if (capacity <= 0)
		{
			return capacity;
		}
		int monsters = 0;
		for (ZoneCatalog.Monster monster : zone.monsters())
		{
			monsters += Math.max(0, monster.count());
		}
		if (monsters <= 0)
		{
			return capacity;
		}
		return Math.max(MIN_ZONE_CAPACITY, Math.min(capacity, (int) Math.ceil(monsters / MONSTERS_PER_BOT)));
	}

	/** The leave reason for a zone it avoids; also what makes a party member go at once ({@link #isAvoidMove}). */
	private static final String LEAVE_AVOIDS = "it stays away from it for now (deaths, or nothing it could fight there)";
	private static final String LEAVE_WARY = "it died there not long ago";

	/** The end of the leave reason for crowded newbie grounds ({@link #isStarterSpill}). */
	private static final String STARTER_SPILL = " and its newbie grounds have no room";

	/** @return whether a leave reason is the spill out of crowded newbie grounds, which a party does not hold back (FPC-487) */
	public static boolean isStarterSpill(String reason)
	{
		return (reason != null) && reason.endsWith(STARTER_SPILL);
	}

	/** @return whether a leave reason is the bot avoiding or fearing its zone, not a mere preference */
	public static boolean isAvoidMove(String reason)
	{
		return LEAVE_AVOIDS.equals(reason) || LEAVE_WARY.equals(reason);
	}

	/**
	 * Why a bot would leave a zone that still fits its level in the middle of a hunt, the way a player moves on from a spot
	 * that went bad: it died there not long ago, it got crowded, it loses experience there, or another zone it can reach
	 * pays it far better (for one farming adena, in adena). Outgrowing a zone is not one: the planner has its own reasons for that.
	 * @return the reason in plain words, or null when it has none to leave
	 */
	public static String leaveReason(Situation situation, ZoneCatalog catalog)
	{
		final Zone current = situation.currentZone();
		final Town town = situation.town();
		if ((current != null) && (town != null) && current.isStarter() && current.starterRace().equals(situation.race()) && starterCrowded(current, situation))
		{
			// Its race's newbie grounds are well over their limit: from STARTER_SPILL_LEVEL it tries the fields around (FPC-479),
			// and a party there does not hold it back (FPC-487).
			return "it is crowded (" + occupancy(current, situation) + " bots for " + capacityOf(current, situation.capacity()) + ")" + STARTER_SPILL;
		}
		if ((current == null) || (town == null) || current.isStarter() || (ownLevel(situation) < current.minLevel()) || (situation.level() > current.lastLevel()))
		{
			return null;
		}
		if (situation.warns(current))
		{
			return LEAVE_WARY;
		}
		if (situation.avoids(current))
		{
			return LEAVE_AVOIDS;
		}
		if (overFull(current, situation))
		{
			return "it is crowded (" + occupancy(current, situation) + " bots for " + capacityOf(current, situation.capacity()) + ")";
		}
		if (situation.worth(current) < 0.0)
		{
			return "it loses more experience there than it earns";
		}
		if (clearlyWorse(current, situation, catalog, town))
		{
			return "another zone it can reach pays it far better";
		}
		return null;
	}

	/**
	 * Whether a bot of {@link #STARTER_SPILL_LEVEL} or more passes over its race's newbie grounds for the fields around (FPC-479):
	 * one hunting there leaves only once they are clearly over their limit ({@link #overFull}), one elsewhere comes back only
	 * once they have room ({@link #full}), so the bots do not bounce in and out at the limit.
	 */
	static boolean starterCrowded(Zone zone, Situation situation)
	{
		if (situation.level() < STARTER_SPILL_LEVEL)
		{
			return false;
		}
		final Zone current = situation.currentZone();
		return ((current != null) && current.name().equals(zone.name())) ? overFull(zone, situation) : full(zone, situation);
	}

	/** Which npc ids are quest monsters no bot hunts for itself; set from the server's npc data at start, none until then (FPC-543). */
	private static volatile IntPredicate _questMonster = id -> false;

	/** @param questMonster which npc ids are quest monsters (their title says "Quest Monster"), or null for none */
	public static void setQuestMonsters(IntPredicate questMonster)
	{
		_questMonster = (questMonster == null) ? (id -> false) : questMonster;
	}

	/**
	 * @return whether ordinary hunting may pick the zone: at least {@link #MIN_HUNT_MONSTERS} monsters it may hunt, or no counts in the data
	 *         (FPC-480). Quest monsters do not count: a zone of nothing else is kept for the quest that hunts them, not for hunting (FPC-543)
	 */
	public static boolean huntable(Zone zone)
	{
		final IntPredicate quest = _questMonster;
		int monsters = 0;
		int huntable = 0;
		for (ZoneCatalog.Monster monster : zone.monsters())
		{
			monsters += Math.max(0, monster.count());
			if (!quest.test(monster.npcId()))
			{
				huntable += Math.max(0, monster.count());
			}
		}
		return (monsters <= 0) || (huntable >= MIN_HUNT_MONSTERS);
	}

	/** @return whether a zone is clearly over its limit: a quarter more bots than it takes, and at least one more */
	static boolean overFull(Zone zone, Situation situation)
	{
		final Integer count = (situation.occupancy() == null) ? null : situation.occupancy().get(zone.name());
		final int capacity = capacityOf(zone, situation.capacity());
		return (capacity > 0) && (count != null) && (count.intValue() >= (capacity + Math.max(1, capacity / 4)));
	}

	/**
	 * @return whether the zone it is in earns the bot clearly less than the best zone that fits and that it could actually
	 *         move to now: reachable, affordable, not full, and near home while it is young (with no scorer, never)
	 */
	private static boolean clearlyWorse(Zone current, Situation situation, ZoneCatalog catalog, Town town)
	{
		final double here = situation.worth(current);
		if (Double.isNaN(here))
		{
			return false;
		}
		final Point home = (situation.level() <= LOCAL_UNTIL_LEVEL) ? home(situation.race(), catalog) : null;
		double best = Double.NEGATIVE_INFINITY;
		final boolean sticky = situation.stay() != null;
		for (Zone zone : catalog.zones())
		{
			if (zone.isStarter() || !huntable(zone) || !zone.suits(situation.level()) || situation.avoids(zone) || situation.shut(zone) || situation.cannotReturnFrom(zone, catalog) || ((zone != current) && full(zone, situation)))
			{
				continue;
			}
			if ((home != null) && (zone.center().distance(home) > LOCAL_RADIUS))
			{
				continue;
			}
			final Choice choice = route(zone, town, catalog, situation.freeTeleport());
			if ((choice == null) || (choice.fee() > situation.budget()))
			{
				continue;
			}
			double worth = situation.worth(zone);
			if (!Double.isNaN(worth))
			{
				if (sticky)
				{
					// shortcut: a hop counts as 2 gatekeeper legs (a guess), and the trip is the straight line from the zone it hunts (a walk) or a minute a gatekeeper leg, not the road from town; upgrade when the road length is at hand
					worth = CrowdRules.afterTravel(worth, CrowdRules.travelMinutes(choice.way() == Way.WALK, (choice.way() == Way.HOP) ? 2 : 1, current.center().distance(zone.center())));
				}
				best = Math.max(best, worth);
			}
		}
		// shortcut: up to CrowdMinStayMinutes in a dry or full-but-not-overfull area, hard exits still apply (the death warning, the overfull limit, a losing zone and an outgrown zone are checked before this)
		return CrowdRules.leaves(here, best, STAY_SHARE, situation.stay());
	}

	private static double fitScore(Zone zone, int level)
	{
		final double sweet = zone.minLevel() + ((zone.maxLevel() - zone.minLevel()) / 3.0);
		return Math.abs(level - sweet);
	}
}
