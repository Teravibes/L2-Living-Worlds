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

import static org.l2jmobius.gameserver.livingpop.HotColdHandoff.*;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ThreadLocalRandom;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.data.SpawnTable;
import org.l2jmobius.gameserver.data.xml.MapRegionData;
import org.l2jmobius.gameserver.geoengine.pathfinding.GeoLocation;
import org.l2jmobius.gameserver.geoengine.pathfinding.PathFinding;
import org.l2jmobius.gameserver.livingpop.HotColdHandoff.*;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Town;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.TeleportWhereType;
import org.l2jmobius.gameserver.model.spawns.Spawn;
import org.l2jmobius.gameserver.model.zone.ZoneId;

/** What a hot living bot does in town: errands, strolls, waiting, AFK and loiter spots, stops in front of NPCs, roofs and walls. Bodies moved unchanged from {@link HotColdHandoff}; state stays in the handoff. */
final class LivingTownMovement
{
	private final HotColdHandoff _mgr;

	LivingTownMovement(HotColdHandoff owner)
	{
		_mgr = owner;
	}

	void runErrands(HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		final Town town = life.catalog().town(bot.getTown());
		if ((town == null) || errandsDone(entry) || (now < entry._errandsAfter))
		{
			if ((entry._counterStop != null) && ((town == null) || errandsDone(entry)))
			{
				COUNTERS.release(entry._counterStop, bot.getId()); // V2: done at the counters, its talk spot is free
				entry._counterStop = null;
			}
			return;
		}
		// A bot that is due the Newbie Helper's buffs goes to the guide first: the real supportmagic bypass on the real NPC.
		final boolean guide = !entry._guideDone && (entry._errandStep == 0) && (town.newbieGuide() != null) && ColdLife.newbieDue(bot, now);
		if (!guide)
		{
			entry._guideDone = true;
		}
		if (guide && (entry._guideFrom == 0L))
		{
			entry._guideFrom = now;
		}
		final Point stop = guide ? town.newbieGuide() : entry._errands.get(entry._errandStep);
		// Its own spot in front of the NPC; once near that spot it is also there when it stands still.
		final GeoTerrain terrain = new GeoTerrain(player.getInstanceId());
		final Point spot = HotFightRules.settings().v2() ? counterSpot(entry, bot, stop, terrain) : frontSpot(seed(entry, bot), stop, terrain);
		if (onRoof(player, stop, terrain))
		{
			// Up on a roof near the shops (an older walk ended up there): back down at its spot, like a stuck walk.
			PhantomManager.getInstance().livingTeleport(player, spot.x(), spot.y(), spot.z());
			clearRoute(entry);
			entry._townWalkTarget = null;
			resetProgress(entry, now);
			return;
		}
		final boolean standingNear = standingAt(player, spot, terrain);
		// Along the town's streets (an arrival point can be thousands of units from the shops, as in the Dwarven Village).
		// It stands its while at each stop; at the gatekeeper the wait in town takes over.
		final boolean there = standingNear || walkInTown(entry, player, bot, spot, now, ERRAND_SPOT_RANGE);
		if (there && (stop.equals(town.gatekeeper()) || dwelled(entry, true, now)))
		{
			if (guide)
			{
				final List<DecisionLog.Event> events = new ArrayList<>();
				if (PhantomManager.getInstance().livingNewbieBuffs(player, stop.x(), stop.y()))
				{
					ColdLife.finishNewbieGuide(bot, now, life, events); // the guide was there and cast its buffs
				}
				else
				{
					events.add(new DecisionLog.Event(null, "Found no Newbie Guide in " + bot.getTown())); // not spawned: it is not counted as buffed
				}
				bot.getDecisions().addTick(now, events);
				entry._guideDone = true;
				// The cold town timer has no guide stop in it: add the time this one took, so the shops after it still get walked to.
				final TravelLeg leg = bot.getLeg();
				if (leg != null)
				{
					bot.setLeg(new TravelLeg(leg.from(), leg.to(), leg.startAt(), leg.endAt() + (now - entry._guideFrom)));
				}
			}
			else
			{
				if ((entry._olympiadStop != null) && stop.equals(entry._olympiadStop))
				{
					_mgr.olympiadAtManager(entry, player, bot); // stood its while at the Grand Olympiad Manager: signs up there
				}
				entry._errandStep++;
			}
			entry._dwellUntil = 0L;
			resetProgress(entry, now);
		}
	}

	/** V2 (FPC-737): the talk spots held at the town NPCs. */
	static final CounterSpots COUNTERS = new CounterSpots();
	/** V2: the talk spots in front of each stop, worked out once per stop. */
	private static final java.util.Map<Point, List<Point>> COUNTER_SPOTS = new java.util.concurrent.ConcurrentHashMap<>();
	/** V2: the talk spots' distances in front of an NPC and their shares of FRONT_SIDE_SPREAD to its side, nearest first. */
	private static final int[] COUNTER_DEPTHS = { 80, 120, 160 };
	private static final double[] COUNTER_SIDES = { 0.0, 1.0, -1.0, 0.5, -0.5 };
	/** Two talk spots closer than this are one. */
	private static final double COUNTER_GAP = 40.0;

	/**
	 * Hot hunting 2.0 (FPC-737): the talk spot this bot holds at a stop, or takes now (the free one nearest its own preferred one); the
	 * spot it held at its last stop is let go. With every spot held by others, or an NPC without a known front, it stands at its own
	 * front spot as before.
	 */
	private static Point counterSpot(HotEntry entry, ColdBot bot, Point stop, GeoTerrain terrain)
	{
		if ((entry._counterStop != null) && !entry._counterStop.equals(stop))
		{
			COUNTERS.release(entry._counterStop, bot.getId());
		}
		entry._counterStop = stop;
		final List<Point> spots = COUNTER_SPOTS.computeIfAbsent(stop, key -> counterSpots(key, terrain));
		final int index = COUNTERS.reserve(stop, spots.size(), bot.getId(), seed(entry, bot), System.currentTimeMillis());
		return (index >= 0) ? spots.get(index) : frontSpot(seed(entry, bot), stop, terrain);
	}

	/** @return the talk spots in front of a stop: on the street on the side the NPC faces, on its floor, none on another (may be empty) */
	static List<Point> counterSpots(Point stop, LivingRoute.Terrain terrain)
	{
		final List<Point> out = new ArrayList<>();
		final int heading = stopHeading(stop);
		if ((heading < 0) || !terrain.known(stop.x(), stop.y()))
		{
			return out;
		}
		final double angle = heading * ((2 * Math.PI) / 0x10000);
		for (int distance : COUNTER_DEPTHS)
		{
			final int fx = (int) Math.round(stop.x() + (Math.cos(angle) * distance));
			final int fy = (int) Math.round(stop.y() + (Math.sin(angle) * distance));
			if (!terrain.known(fx, fy))
			{
				continue;
			}
			final int fz = terrain.height(fx, fy, stop.z());
			if ((Math.abs(fz - stop.z()) > FRONT_LEVEL_RANGE) || terrain.water(fx, fy, fz))
			{
				continue;
			}
			for (double share : COUNTER_SIDES)
			{
				final int sx = (int) Math.round(fx - (Math.sin(angle) * FRONT_SIDE_SPREAD * share));
				final int sy = (int) Math.round(fy + (Math.cos(angle) * FRONT_SIDE_SPREAD * share));
				if (!terrain.known(sx, sy))
				{
					continue;
				}
				final int sz = terrain.height(sx, sy, fz);
				if ((Math.abs(sz - stop.z()) > FRONT_LEVEL_RANGE) || terrain.water(sx, sy, sz) || ((share != 0.0) && (!terrain.canWalk(fx, fy, fz, sx, sy, sz) || !terrain.canWalk(sx, sy, sz, fx, fy, fz))))
				{
					continue;
				}
				final Point spot = new Point(sx, sy, sz);
				boolean apart = true;
				for (Point other : out)
				{
					if (HandoffPolicy.planarDistance(other.x(), other.y(), sx, sy) < COUNTER_GAP)
					{
						apart = false;
						break;
					}
				}
				if (apart)
				{
					out.add(spot);
				}
			}
		}
		return out;
	}

	/** @return whether the live bot has been to every stop of its town visit */
	static boolean errandsDone(HotEntry entry)
	{
		return entry._errandStep >= entry._errands.size();
	}

	/** @return whether the bot is in a town with a gatekeeper, where it strolls about while it waits instead of standing still */
	static boolean strollsInTown(ColdBot bot, ColdLife.Context life)
	{
		final Town town = (bot.getTown() == null) ? null : life.catalog().town(bot.getTown());
		return (town != null) && (town.gatekeeper() != null);
	}

	/** @return the town's class masters and trainers (guild masters), each once */
	private static List<Point> guildNpcs(Town town)
	{
		final Set<Point> npcs = new LinkedHashSet<>(town.masters().values());
		npcs.addAll(town.trainers().values());
		return new ArrayList<>(npcs);
	}

	/**
	 * A member of a living clan recovering from a death in the town its clan's hall is in recovers in the hall: it goes in and sits; the hall's support
	 * buffs come from the chamberlain, one at a time, while it stays (the step's DEAD case, ClanHallPass.support). The cold stay was already shortened by the hall's regeneration (ClanHooks.recoverMs). It is
	 * taken back to the town's arrival point when the stay ends (the hall's doors are shut).
	 */
	static void recoverInHall(PhantomManager phantoms, Player player, ColdBot bot)
	{
		if (!ColdLife.DEAD.equals(bot.getActivity()))
		{
			return;
		}
		final Location spot = ClanHallPass.spot(bot);
		if (spot == null)
		{
			return;
		}
		if (!player.isInsideZone(ZoneId.CLAN_HALL))
		{
			phantoms.livingTeleport(player, spot.getX(), spot.getY(), spot.getZ());
			phantoms.livingSit(player, true);
		}
	}

	/** @return whether the leg starts far from the character: a gatekeeper trip it has not teleported on yet */
	static boolean teleportPending(Player player, TravelLeg leg)
	{
		return HandoffPolicy.planarDistance(player.getX(), player.getY(), leg.from().x(), leg.from().y()) > TELEPORT_START_RANGE;
	}

	/** At the gatekeeper on its way out of town: teleports to the destination's arrival point, then walks to its hunting spot. */
	static void teleportOut(HotEntry entry, Player player, ColdBot bot, TravelLeg leg)
	{
		final Point arrival = arrivalSpot(bot, leg.from());
		PhantomManager.getInstance().livingTeleport(player, arrival.x(), arrival.y(), arrival.z());
		entry._gatekeeperTown = null;
		clearRoute(entry);
		entry._townWalkTarget = null;
		// Teleported away from whoever was watching: let the next scan cool it at once if nobody is near the new spot.
		entry._lastNearAt = 0L;
	}

	/** @return the seed of this bot's spots on this town visit: its own, and new on every visit */
	static long seed(HotEntry entry, ColdBot bot)
	{
		return bot.getId() ^ entry._visitSeed;
	}

	/**
	 * Starts a new town visit (or errand) for the live character: new spots of its own at the NPCs and along the walks, so
	 * it does not stand in the same place every visit, and in town the NPCs it visits this time, in its own order.
	 */
	static void newVisit(HotEntry entry, ColdBot bot, ColdLife.Context life)
	{
		entry._visitSeed = Rnd.nextLong();
		entry._errandsAfter = 0L;
		entry._dwellUntil = 0L;
		entry._loiterSpot = null;
		entry._loiterUntil = 0L;
		entry._gatekeeperTown = null;
		entry._fishTried = null;
		entry._olympiadStop = null;
		final Town town = (bot.getTown() == null) ? null : life.catalog().town(bot.getTown());
		entry._errands = ColdLife.IN_TOWN.equals(bot.getActivity()) ? TownErrands.plan(town, ColdLife.visitStops(bot, town, life), ThreadLocalRandom.current()) : List.of(); // the shops it buys from first (what it buys is still settled at the end of the visit)
		if ((town != null) && ColdLife.IN_TOWN.equals(bot.getActivity()) && (HotColdHandoff.olympiadPick(entry) != null))
		{
			final Point manager = HotColdHandoff.olympiadManagerOf(town);
			if (manager != null)
			{
				entry._errands = TownErrands.withStop(entry._errands, manager, town.gatekeeper()); // the Grand Olympiad Manager before the gatekeeper: it signs up there
				entry._olympiadStop = manager;
			}
			else
			{
				entry._olympiadWanted = null; // this town has none: the pick lapses
				bot.setOlympiadTrip(false);
			}
		}
	}

	/** @return whether a bot at its place has stood there its while: a random 5 to 40 seconds from when it got there */
	static boolean dwelled(HotEntry entry, boolean there, long now)
	{
		if (!there)
		{
			return false;
		}
		if (entry._dwellUntil == 0L)
		{
			entry._dwellUntil = now + Rnd.get(DWELL_MIN_MS, DWELL_MAX_MS);
		}
		return now >= entry._dwellUntil;
	}

	/** Stands the character up if it sat down while it strolled about town. */
	static void standUp(Player player, HotEntry entry)
	{
		if (entry._loiterSat)
		{
			PhantomManager.getInstance().livingSit(player, false);
			entry._loiterSat = false;
		}
	}

	/**
	 * A live bot that has done its errands and waits in town (AFK, or no way on it can afford yet). With a long wait ahead
	 * it strolls between places near the gatekeeper, staying a while at each and sitting down at some (AFK: it sits at the
	 * first one), and it is back at its own spot at the gatekeeper before the wait is over. A short wait it spends there.
	 * @return whether it stands at its spot at the gatekeeper and has stood there its while, so it may go on
	 */
	boolean waitInTown(HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, TravelLeg leg, long now, boolean afk)
	{
		final Town town = (bot.getTown() == null) ? null : life.catalog().town(bot.getTown());
		if ((town == null) || (town.gatekeeper() == null))
		{
			return true;
		}
		final GeoTerrain terrain = new GeoTerrain(player.getInstanceId());
		final long left = leg.endAt() - now;
		final boolean stood = afk || ((entry._dwellUntil > 0L) && (now >= entry._dwellUntil));
		if ((entry._loiterSpot == null) && stood && (left > LOITER_START_MS))
		{
			entry._loiterSpot = afk ? afkSpot(entry, player, bot, town, terrain) : loiterSpot(entry, player, bot, town, terrain);
			entry._loiterSince = now;
			entry._loiterUntil = 0L;
		}
		if (entry._loiterSpot != null)
		{
			if (left > LOITER_RETURN_MS)
			{
				final boolean arrived = standingAt(player, entry._loiterSpot, terrain) || walkInTown(entry, player, bot, entry._loiterSpot, now, ERRAND_SPOT_RANGE);
				if (arrived && (entry._loiterUntil == 0L))
				{
					entry._loiterUntil = afk ? Math.min(leg.endAt() - LOITER_RETURN_MS, now + Rnd.get(AFK_STAY_MIN_MS, AFK_STAY_MAX_MS)) : (now + Rnd.get(LOITER_STAY_MIN_MS, LOITER_STAY_MAX_MS));
					if (afk || (Rnd.get(100) < LOITER_SIT_PERCENT))
					{
						PhantomManager.getInstance().livingSit(player, true);
						entry._loiterSat = true;
					}
				}
				else if ((arrived && (now >= entry._loiterUntil)) || (!arrived && ((now - entry._loiterSince) > LOITER_STAY_MAX_MS)))
				{
					standUp(player, entry);
					entry._loiterSpot = null; // on to the next place (or one it could not get to): picked on the next tick
				}
				return false;
			}
			standUp(player, entry);
			entry._loiterSpot = null;
			entry._dwellUntil = 0L; // back at the gatekeeper it stands its while again
		}
		final Point spot = frontSpot(seed(entry, bot), town.gatekeeper(), terrain);
		final boolean there = standingAt(player, spot, terrain) || walkInTown(entry, player, bot, spot, now, ERRAND_SPOT_RANGE);
		return dwelled(entry, there, now);
	}

	/**
	 * @return a street point of the town's walks near its gatekeeper for an AFK bot to hang out at (FPC-389): away from where it
	 *         stands and from the other live bots' spots; the usual waiting places when the town has no such point
	 */
	private Point afkSpot(HotEntry entry, Player player, ColdBot bot, Town town, GeoTerrain terrain)
	{
		final List<Point> taken = new ArrayList<>();
		for (HotEntry other : _mgr._hot.values())
		{
			final Point spot = other._loiterSpot;
			if ((other != entry) && (spot != null))
			{
				taken.add(spot);
			}
		}
		final long seed = seed(entry, bot);
		final List<Point> free = new ArrayList<>();
		final List<Point> any = new ArrayList<>();
		for (Point point : _mgr._townWalks.pointsNear(town.name(), town.gatekeeper(), AFK_LOITER_RANGE))
		{
			final Point place = loosen(seed + any.size(), List.of(point), terrain).get(0);
			if (HandoffPolicy.planarDistance(player.getX(), player.getY(), place.x(), place.y()) <= ERRAND_RANGE)
			{
				continue; // where it stands now: it strolls on
			}
			any.add(place);
			if (taken.stream().noneMatch(t -> HandoffPolicy.planarDistance(t.x(), t.y(), place.x(), place.y()) < AFK_SPACING))
			{
				free.add(place);
			}
		}
		if (!free.isEmpty())
		{
			return free.get(Rnd.get(free.size()));
		}
		return any.isEmpty() ? loiterSpot(entry, player, bot, town, terrain) : any.get(Rnd.get(any.size()));
	}

	/**
	 * @return a place near the town's gatekeeper for a waiting bot to stroll to: a street point of the town's walks, or
	 *         its own spot in front of the grocer or a class master, not where it stands now
	 */
	private Point loiterSpot(HotEntry entry, Player player, ColdBot bot, Town town, GeoTerrain terrain)
	{
		final Point gatekeeper = town.gatekeeper();
		final long seed = seed(entry, bot);
		final List<Point> places = new ArrayList<>();
		for (Point point : _mgr._townWalks.pointsNear(town.name(), gatekeeper, LOITER_RANGE))
		{
			places.add(loosen(seed + places.size(), List.of(point), terrain).get(0));
		}
		final List<Point> npcs = guildNpcs(town);
		if (town.grocer() != null)
		{
			npcs.add(town.grocer());
		}
		for (Point npc : npcs)
		{
			if (HandoffPolicy.planarDistance(npc.x(), npc.y(), gatekeeper.x(), gatekeeper.y()) <= LOITER_RANGE)
			{
				places.add(frontSpot(seed + places.size(), npc, terrain));
			}
		}
		final List<Point> away = new ArrayList<>();
		for (Point place : places)
		{
			if (HandoffPolicy.planarDistance(player.getX(), player.getY(), place.x(), place.y()) > ERRAND_RANGE)
			{
				away.add(place);
			}
		}
		if (away.isEmpty())
		{
			return frontSpot(Rnd.nextLong(), gatekeeper, terrain); // nothing else near: another place at the gatekeeper
		}
		return away.get(Rnd.get(away.size()));
	}

	/**
	 * Walks a live bot to a spot in town along the town's street walks ({@link TownWalks}): to the walk point nearest the
	 * spot, then the last short stretch to the spot itself. A town without walks, or a bot too far from them, walks
	 * straight there as before. While on a walk a stuck bot is never placed ahead: a placement inside a town can land it
	 * behind a wall or outside the town wall, so it plans the stretch again instead (the errand overtime still moves it on).
	 * @return whether it has arrived at the spot
	 */
	boolean walkInTown(HotEntry entry, Player player, ColdBot bot, Point target, long now, double arriveRange)
	{
		return walkInTown(entry, player, bot, bot.getTown(), target, now, arriveRange);
	}

	/**
	 * As {@link #walkInTown(HotEntry, Player, ColdBot, Point, long, double)}, on the walks of a given town (a bot leaving
	 * town no longer has one on its row).
	 */
	boolean walkInTown(HotEntry entry, Player player, ColdBot bot, String townName, Point target, long now, double arriveRange)
	{
		// Planned once per spot; while there is no walk yet (the bot is still far from the town's walks, as from the Dwarven
		// Village arrival point) it is planned again every few seconds as the bot comes closer.
		if (!target.equals(entry._townWalkTarget) || (((entry._townWalk == null) || entry._townWalk.isEmpty()) && ((now - entry._townWalkPlannedAt) >= TOWN_WALK_REPLAN_MS)))
		{
			entry._townWalkTarget = target;
			entry._townWalkPlannedAt = now;
			final GeoTerrain terrain = new GeoTerrain(player.getInstanceId());
			final List<Point> street = _mgr._townWalks.route(townName, new Point(player.getX(), player.getY(), player.getZ()), target, point -> clearWay(terrain, point, target), seed(entry, bot));
			entry._townWalk = HotFightRules.settings().v2() ? lane(bot.getId(), street, terrain) : loosen(seed(entry, bot), street, terrain); // V2: its own side of the street (FPC-736)
			entry._townWalkIndex = 0;
			// Now and then it stops for a moment at a point along the way.
			entry._townWalkPause = ((entry._townWalk.size() >= 3) && (Rnd.get(100) < WALK_PAUSE_PERCENT)) ? Rnd.get(1, entry._townWalk.size() - 2) : -1;
			entry._townWalkPauseUntil = 0L;
		}
		final List<Point> walk = entry._townWalk;
		final boolean onWalk = (walk != null) && !walk.isEmpty();
		while (onWalk && (entry._townWalkIndex < walk.size()))
		{
			if (HotFightRules.settings().v2() && giveWay(entry, player, walk.get(entry._townWalkIndex)))
			{
				return false; // waiting a moment behind a bot, or stepping aside
			}
			if (!_mgr.walkToward(entry, player, walk.get(entry._townWalkIndex), now, ROUTE_POINT_RANGE, false))
			{
				return false;
			}
			if (entry._townWalkIndex == entry._townWalkPause)
			{
				if (entry._townWalkPauseUntil == 0L)
				{
					entry._townWalkPauseUntil = now + Rnd.get(WALK_PAUSE_MIN_MS, WALK_PAUSE_MAX_MS);
				}
				if (now < entry._townWalkPauseUntil)
				{
					return false;
				}
				entry._townWalkPause = -1;
			}
			entry._townWalkIndex++;
		}
		return _mgr.walkToward(entry, player, target, now, arriveRange, !onWalk);
	}

	/**
	 * @return whether a character has a short way from one point to the other: close enough, and walkable straight or
	 *         along a path at most half as long again as the straight line (a way round a corner or a counter, not round
	 *         the whole building to a door on its far side)
	 */
	private static boolean clearWay(GeoTerrain terrain, Point from, Point to)
	{
		final double straight = HandoffPolicy.planarDistance(from.x(), from.y(), to.x(), to.y());
		if (straight > CLEAR_WAY_RANGE)
		{
			return false;
		}
		if (terrain.canWalk(from.x(), from.y(), from.z(), to.x(), to.y(), to.z()))
		{
			return true;
		}
		final List<GeoLocation> path = PathFinding.getInstance().findPath(from.x(), from.y(), from.z(), to.x(), to.y(), to.z(), terrain._instanceId, true);
		if ((path == null) || (path.size() < 2))
		{
			return false;
		}
		double length = 0;
		int x = from.x();
		int y = from.y();
		for (GeoLocation step : path)
		{
			length += HandoffPolicy.planarDistance(x, y, step.getX(), step.getY());
			x = step.getX();
			y = step.getY();
		}
		return length <= ((straight * CLEAR_WAY_DETOUR) + 100);
	}

	/** @return whether a standing character counts as at its spot: near it, on its level, and with no wall between */
	static boolean standingAt(Player player, Point spot, LivingRoute.Terrain terrain)
	{
		return !player.isMoving() && (HandoffPolicy.planarDistance(player.getX(), player.getY(), spot.x(), spot.y()) <= ERRAND_RANGE) && (Math.abs(player.getZ() - spot.z()) <= ROOF_RISE) && terrain.canWalk(player.getX(), player.getY(), player.getZ(), spot.x(), spot.y(), spot.z());
	}

	/**
	 * @return the walk with each point moved up to {@link HotColdHandoff#WALK_SPREAD} in a direction of the bot's own, so bots on one
	 *         walk go along the street loosely side by side instead of in single file over the same points; a moved point
	 *         that leaves the street (another level, water, or not walkable from the walk point) stays where it was
	 */
	static List<Point> loosen(long seed, List<Point> walk, LivingRoute.Terrain terrain)
	{
		if (walk.isEmpty())
		{
			return walk;
		}
		final List<Point> out = new ArrayList<>(walk.size());
		for (int i = 0; i < walk.size(); i++)
		{
			final Point point = walk.get(i);
			final long mixed = ((seed * 0x9E3779B97F4A7C15L) + (i * 0xC2B2AE3D27D4EB4FL)) ^ (seed >>> 17);
			final double angle = ((mixed >>> 11) & 0xFFFF) * ((2 * Math.PI) / 0x10000);
			final double radius = (((mixed >>> 33) & 0xFF) / 255.0) * WALK_SPREAD;
			final int x = (int) Math.round(point.x() + (Math.cos(angle) * radius));
			final int y = (int) Math.round(point.y() + (Math.sin(angle) * radius));
			if (terrain.known(x, y))
			{
				final int z = terrain.height(x, y, point.z());
				if ((Math.abs(z - point.z()) <= FRONT_LEVEL_RANGE) && !terrain.water(x, y, z) && terrain.canWalk(point.x(), point.y(), point.z(), x, y, z))
				{
					out.add(new Point(x, y, z));
					continue;
				}
			}
			out.add(point);
		}
		return out;
	}

	/**
	 * Hot hunting 2.0 (FPC-736): the street walk moved to this bot's own side (the same side and distance on the whole walk, from its id),
	 * so bots on one street walk in lanes. A moved point that leaves the street (another level, water, or not walkable from the walk
	 * point) stays where it was.
	 */
	static List<Point> lane(long botId, List<Point> walk, LivingRoute.Terrain terrain)
	{
		if (walk.isEmpty())
		{
			return walk;
		}
		final double side = TownLanes.side(botId);
		final List<Point> out = new ArrayList<>(walk.size());
		for (int i = 0; i < walk.size(); i++)
		{
			final Point point = walk.get(i);
			final Point moved = TownLanes.shift((i > 0) ? walk.get(i - 1) : null, point, (i < (walk.size() - 1)) ? walk.get(i + 1) : null, side);
			if (!moved.equals(point) && terrain.known(moved.x(), moved.y()))
			{
				final int z = terrain.height(moved.x(), moved.y(), point.z());
				if ((Math.abs(z - point.z()) <= FRONT_LEVEL_RANGE) && !terrain.water(moved.x(), moved.y(), z) && terrain.canWalk(point.x(), point.y(), point.z(), moved.x(), moved.y(), z))
				{
					out.add(new Point(moved.x(), moved.y(), z));
					continue;
				}
			}
			out.add(point);
		}
		return out;
	}

	/**
	 * Hot hunting 2.0 (FPC-736): near a real player, twice a second, a walking bot that has another bot right ahead on its line waits a
	 * moment behind it when that one goes its way, or steps aside when it stands or comes the other way.
	 * @return whether the bot is giving way now (its walk waits this step)
	 */
	private static boolean giveWay(HotEntry entry, Player player, Point next)
	{
		final long wall = System.currentTimeMillis();
		if (wall < entry._laneWaitUntil)
		{
			return true;
		}
		if (((wall - entry._laneLookAt) < TownLanes.LOOK_MS) || !player.isMoving())
		{
			return false;
		}
		entry._laneLookAt = wall;
		if (!LivingMovement.realPlayerWithin(player, TownLanes.PLAYER_RANGE))
		{
			return false;
		}
		final PhantomManager phantoms = PhantomManager.getInstance();
		final double myWay = Math.atan2(next.y() - player.getY(), next.x() - player.getX());
		for (Player other : World.getInstance().getVisibleObjectsInRange(player, Player.class, (int) TownLanes.LOOK_AHEAD))
		{
			if ((other == player) || phantoms.isRealPlayer(other) || other.isDead())
			{
				continue; // a real player is walked round by the path itself; only bots keep lanes
			}
			final double[] place = TownLanes.relative(player.getX(), player.getY(), next.x(), next.y(), other.getX(), other.getY());
			if (!TownLanes.inTheWay(place))
			{
				continue;
			}
			final double otherWay = other.getHeading() * ((2 * Math.PI) / 0x10000);
			if (other.isMoving() && TownLanes.sameWay(myWay, otherWay))
			{
				player.stopMove(null); // slows behind it: walks on in a moment
				entry._laneWaitUntil = wall + TownLanes.WAIT_MS;
				return true;
			}
			final Point aside = TownLanes.stepAside(player.getX(), player.getY(), player.getZ(), next.x(), next.y(), place[1]);
			final GeoTerrain terrain = new GeoTerrain(player.getInstanceId());
			if (terrain.known(aside.x(), aside.y()))
			{
				final int z = terrain.height(aside.x(), aside.y(), player.getZ());
				if (!terrain.water(aside.x(), aside.y(), z) && terrain.canWalk(player.getX(), player.getY(), player.getZ(), aside.x(), aside.y(), z) && phantoms.livingMoveTo(player, aside.x(), aside.y(), z))
				{
					entry._laneWaitUntil = wall + TownLanes.WAIT_MS;
					return true;
				}
			}
			return false;
		}
		return false;
	}

	/**
	 * @return where a bot stands at a town NPC: in front of it, on the side it faces (its spawn heading), at its own place
	 *         to the side and at its own depth so several bots stand spread before the counter; the first distance in
	 *         front with street under it, from the bot's own start, is used. An NPC without a known heading, or with no street in front, falls back to
	 *         {@link #errandSpot}.
	 */
	static Point frontSpot(long seed, Point stop, LivingRoute.Terrain terrain)
	{
		final int heading = stopHeading(stop);
		if ((heading < 0) || !terrain.known(stop.x(), stop.y()))
		{
			return errandSpot(seed, stop, terrain);
		}
		final double angle = heading * ((2 * Math.PI) / 0x10000);
		final long mixed = (seed * 0x9E3779B97F4A7C15L) ^ (seed >>> 17);
		final double side = (((((mixed >>> 11) & 0xFF) / 255.0) * 2) - 1) * FRONT_SIDE_SPREAD;
		final int start = (int) ((mixed >>> 23) % FRONT_DEPTHS);
		for (int index = 0; index < FRONT_DISTANCES.length; index++)
		{
			final int distance = FRONT_DISTANCES[(index < FRONT_DEPTHS) ? ((start + index) % FRONT_DEPTHS) : index];
			final int x = (int) Math.round(stop.x() + (Math.cos(angle) * distance));
			final int y = (int) Math.round(stop.y() + (Math.sin(angle) * distance));
			if (!terrain.known(x, y))
			{
				continue;
			}
			final int z = terrain.height(x, y, stop.z());
			if ((Math.abs(z - stop.z()) > FRONT_LEVEL_RANGE) || terrain.water(x, y, z))
			{
				continue;
			}
			// Its own place along the counter: full step to its side, the same on the other side, then smaller steps, or
			// the middle, whichever stays on the street.
			for (double share : FRONT_SIDE_SHARES)
			{
				final int sx = (int) Math.round(x - (Math.sin(angle) * side * share));
				final int sy = (int) Math.round(y + (Math.cos(angle) * side * share));
				if (!terrain.known(sx, sy))
				{
					continue;
				}
				final int sz = terrain.height(sx, sy, z);
				if ((Math.abs(sz - stop.z()) <= FRONT_LEVEL_RANGE) && !terrain.water(sx, sy, sz) && terrain.canWalk(x, y, z, sx, sy, sz) && terrain.canWalk(sx, sy, sz, x, y, z))
				{
					return new Point(sx, sy, sz);
				}
			}
			return new Point(x, y, z);
		}
		return errandSpot(seed, stop, terrain);
	}

	/** @return the spawn heading of the NPC standing at a town stop (looked up once per stop), or -1 when none is known */
	private static int stopHeading(Point stop)
	{
		return STOP_HEADINGS.computeIfAbsent(stop, point ->
		{
			for (Set<Spawn> spawns : SpawnTable.getInstance().getSpawnTable().values())
			{
				for (Spawn spawn : spawns)
				{
					if ((Math.abs(spawn.getX() - point.x()) <= 16) && (Math.abs(spawn.getY() - point.y()) <= 16) && (Math.abs(spawn.getZ() - point.z()) <= 64))
					{
						final int heading = spawn.getHeading();
						return ((heading >= 0) && (heading < 0x10000)) ? heading : -1;
					}
				}
			}
			return -1;
		});
	}

	/**
	 * @return where around a town errand stop this bot stands: the same spot every visit, at its own angle and distance
	 *         from the stop, on the street. A spot on a roof or a wall top (no street layer under it) or in water is
	 *         turned a further eighth around, up to eight times, and when none fits the bot stands at the stop itself.
	 */
	static Point errandSpot(long seed, Point stop, LivingRoute.Terrain terrain)
	{
		final long mixed = (seed * 0x9E3779B97F4A7C15L) ^ (seed >>> 17);
		final double angle = ((mixed >>> 11) & 0xFFFF) * ((2 * Math.PI) / 0x10000);
		final double radius = ERRAND_SPREAD_MIN + ((((mixed >>> 33) & 0xFF) / 255.0) * (ERRAND_SPREAD_MAX - ERRAND_SPREAD_MIN));
		if (!terrain.known(stop.x(), stop.y()))
		{
			return new Point((int) Math.round(stop.x() + (Math.cos(angle) * radius)), (int) Math.round(stop.y() + (Math.sin(angle) * radius)), stop.z());
		}
		for (int attempt = 0; attempt < 8; attempt++)
		{
			final double turn = angle + (attempt * (Math.PI / 4));
			final int x = (int) Math.round(stop.x() + (Math.cos(turn) * radius));
			final int y = (int) Math.round(stop.y() + (Math.sin(turn) * radius));
			if (!terrain.known(x, y))
			{
				continue;
			}
			final int z = terrain.height(x, y, stop.z());
			if ((Math.abs(z - stop.z()) <= ROOF_RISE) && !terrain.water(x, y, z))
			{
				return new Point(x, y, z);
			}
		}
		return new Point(stop.x(), stop.y(), terrain.height(stop.x(), stop.y(), stop.z()));
	}

	/**
	 * @return whether the character stands on a roof near an errand stop: well above the stop, with a street layer at the
	 *         stop's height under it (an upper street, as in Rune, has none, so it never counts)
	 */
	static boolean onRoof(Player player, Point stop, LivingRoute.Terrain terrain)
	{
		if ((player.getZ() - stop.z()) <= ROOF_RISE)
		{
			return false;
		}
		if ((HandoffPolicy.planarDistance(player.getX(), player.getY(), stop.x(), stop.y()) > ROOF_CHECK_RANGE) || !terrain.known(player.getX(), player.getY()))
		{
			return false;
		}
		return Math.abs(terrain.height(player.getX(), player.getY(), stop.z()) - stop.z()) <= ROOF_RISE;
	}

	/**
	 * @return whether a move or a placement at this point would lift the character up a wall: a point that is more than
	 *         a roof's height above it and closer than it is high, which no slope or stair climbs
	 */
	static boolean upWall(Player player, LivingRoute.Terrain terrain, int x, int y, int z)
	{
		final int rise = terrain.height(x, y, z) - player.getZ();
		return (rise > ROOF_RISE) && (rise > HandoffPolicy.planarDistance(player.getX(), player.getY(), x, y));
	}

	/**
	 * Stands a dead live bot up in a town, the way a player does: at the server's own "to village" point when a town with
	 * shops is near it, otherwise at that town. The row then recovers there and runs its errands (see
	 * {@link ColdLife#diedHot}). Game thread, under the bot's monitor.
	 */
	void reviveInTown(HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		final Point where = townPointFor(player, life);
		final List<DecisionLog.Event> events = new ArrayList<>();
		if (ColdLife.diedHot(bot, where, player.isInsideZone(org.l2jmobius.gameserver.model.zone.ZoneId.TOWN), now, life, events) == null)
		{
			return; // no town known: stays down until one is (the catalog always has towns in practice)
		}
		bot.getDecisions().addTick(now, events);
		final Point stand = arrivalSpot(bot, where);
		PhantomManager.getInstance().livingRevive(player, stand.x(), stand.y(), stand.z());
		PhantomManager.getInstance().setLivingIdle(player, true); // its party lets go now, before its members follow it to town
		entry._deadSince = 0;
		entry._fightingSince = 0;
		entry._applied = null; // the next step sits it down to recover
		clearRoute(entry);
		entry._townWalkTarget = null;
		resetProgress(entry, now);
	}

	/** Where a dead character stands up: the server's "to village" point, or the nearest town with shops when that is far from it. */
	static Point townPointFor(Player player, ColdLife.Context life)
	{
		final Location village = MapRegionData.getInstance().getTeleToLocation(player, TeleportWhereType.TOWN);
		final Point where = (village == null) ? new Point(player.getX(), player.getY(), player.getZ()) : new Point(village.getX(), village.getY(), village.getZ());
		final Town nearest = life.catalog().nearestShoppingTown(where);
		return ((nearest != null) && (nearest.arrival().distance(where) > REVIVE_TOWN_RANGE)) ? nearest.arrival() : where;
	}

	/** @return the town stop (a master, the grocer or the gatekeeper) the cold bot stands at, or null when at none */
	Point townStopAt(ColdBot bot)
	{
		final ColdLife.Context life = _mgr._life;
		final Town town = ((life == null) || (bot.getTown() == null)) ? null : life.catalog().town(bot.getTown());
		if (town == null)
		{
			return null;
		}
		final Point here = new Point(bot.getX(), bot.getY(), bot.getZ());
		final List<Point> stops = guildNpcs(town);
		stops.add(town.grocer());
		stops.add(town.gatekeeper());
		for (Point stop : stops)
		{
			if ((stop != null) && (stop.distance(here) <= SPAWN_STOP_RANGE))
			{
				return stop;
			}
		}
		return null;
	}

	/**
	 * @return the errand a bot going hot at a town stop carries on with: one appearing at the gatekeeper has done its
	 *         shopping (the grocer is behind it), anywhere else it starts at the grocer (FPC-311)
	 */
	int spawnErrandStep(ColdBot bot)
	{
		final ColdLife.Context life = _mgr._life;
		final Town town = ((life == null) || (bot.getTown() == null)) ? null : life.catalog().town(bot.getTown());
		final Point stop = townStopAt(bot);
		return ((town != null) && (stop != null) && stop.equals(town.gatekeeper())) ? ERRANDS_DONE : 0;
	}

	/**
	 * @return this bot's own spot around a point every bot arrives on (a Scroll of Escape or gatekeeper arrival, a revive
	 *         point), so a wave of arrivals does not land stacked on one spot (FPC-311)
	 */
	static Point arrivalSpot(ColdBot bot, Point point)
	{
		return LivingRoute.spread(new GeoTerrain(0), bot.getId(), point, point, SPAWN_SPREAD_MIN, SPAWN_SPREAD_MAX);
	}
}
