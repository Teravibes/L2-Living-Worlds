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

import static org.l2jmobius.gameserver.livingpop.ColdLife.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Town;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Zone;

/** The travel half of {@link ColdLife}: planning a trip, walking, hops, mounts and the worth of a zone. Bodies moved unchanged; state stays in ColdLife. */
final class ColdLifeTravel
{
	private ColdLifeTravel()
	{
	}

	/**
	 * Gives a bot without a zone its starting zone when that needs no travel: newbies hunt in their race's newbie grounds
	 * where they were born. Used for new bots and for bots created before Phase 5.
	 * @param bot the bot
	 * @param catalog the catalog
	 * @return whether a zone was assigned
	 */
	public static boolean adoptStartingZone(ColdBot bot, ZoneCatalog catalog)
	{
		if (bot.getZone() != null)
		{
			return false;
		}
		for (Zone zone : catalog.zones())
		{
			if (zone.isStarter() && zone.starterRace().equals(bot.getRace()) && (bot.getLevel() <= zone.maxLevel()))
			{
				bot.setZone(zone.name());
				return true;
			}
		}
		return false;
	}

	/** @return whether a bot that was in the activity {@code before} and is now in {@code after} has set off from its hunt on an area walk (the hot bot must stop hunting first) */
	public static boolean walksOnFromHunt(String before, String after)
	{
		return isHunting(before) && TO_ZONE.equals(after);
	}

	/**
	 * Points the zone names a saved bot holds (its zone, farming zone and dry zone) at a zone that exists now. The death and avoid names of its
	 * risk stay as they are: they are grounds, and an old saved zone name is the ground it became, which the avoid checks match for every area of it
	 * (moving one to a single area would shrink the avoid to that area on every restart).
	 * @param bot the loaded bot
	 * @param catalog the zones
	 * @return the zone name it holds after the move
	 */
	public static String migrateZones(ColdBot bot, ZoneCatalog catalog)
	{
		final int level = bot.getLevel();
		// Where it stands while it hunts, or where its walk ends while on the way: the area it is told it hunts is the one it is in or heads for.
		final TravelLeg leg = bot.getLeg();
		final Point near = (TO_ZONE.equals(bot.getActivity()) && (leg != null)) ? leg.to() : (isHunting(bot.getActivity()) ? point(bot) : null);
		bot.setZone(catalog.migrated(bot.getZone(), level, near));
		bot.setFarming(catalog.migrated(bot.getFarming(), level));
		bot.setDry(catalog.migrated(bot.getDryZone(), level), bot.getDryMs());
		return bot.getZone();
	}

	/** A hunting bot's planning: its wish list, class quest, zone choice and errands (after the span's hunting is settled). */
	static void plan(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final ZoneCatalog catalog = context.catalog();
		final Zone zone = catalog.zone(bot.getZone());
		final Town town = townFor(bot, zone, catalog);
		refreshWish(bot, town, now, context);
		progressClassQuest(bot, now, context, events);
		progressPetQuest(bot, context, events);
		progressSideQuest(bot, now, context, events);
		String betterZone = null;
		String moveReason = null;
		boolean lastResort = false; // betterZone is a walk-fallback pick made while too poor: not worth holding the bot to later
		if (town != null)
		{
			final long budget = SupplyPlanner.spendable(purse(bot, context), context.supply().reserveFloor());
			final String farmedBefore = bot.getFarming();
			final ZoneChooser.Situation here = situation(bot, zone, town, budget, now, context);
			final ZoneChooser.Choice choice = ZoneChooser.choose(here, catalog, null);
			if ((choice != null) && ((zone == null) || !choice.zone().name().equals(zone.name())))
			{
				betterZone = choice.zone().name();
				moveReason = ZoneChooser.leaveReason(here, catalog);
				final String leaveWhy = moveReason; // an avoided zone stays the reason: the party planner sends such a bot at once
				final int wanted = (context.storage() == null) ? 0 : context.storage().chasing(bot);
				if ((moveReason != null) && (wanted > 0) && (bot.getFarming() == null))
				{
					final String name = context.storage().name(wanted);
					moveReason = "it hunts " + ((name == null) ? ("item " + wanted) : name) + " there for a crafter's wanted list";
				}
				else if ((moveReason != null) && (bot.getFarming() != null))
				{
					moveReason = "it farms adena there for " + bot.getSaving() + " (" + DecisionLog.num(bot.getSavingGap()) + " adena short), faster than leveling would earn it";
				}
				else if ((moveReason != null) && (farmedBefore != null) && (zone != null) && farmedBefore.equals(zone.name()))
				{
					moveReason = "it is done farming adena for its goal and goes back to leveling";
				}
				if (ZoneChooser.isAvoidMove(leaveWhy))
				{
					moveReason = leaveWhy;
					// FPC-699: the whole party lost the spot or found the zone dry, so every member avoids it. They go where its first mover
					// went, when that suits them, and meet there again, instead of each reading a scroll to a zone of its own.
					final String own = betterZone;
					final String shared = PartyMoves.follow(bot.getParty(), own, now, name ->
					{
						final Zone target = catalog.zone(name);
						return (target != null) && ((zone == null) || !target.name().equals(zone.name())) && target.suits(bot.getLevel()) && !here.avoids(target) && !here.warns(target) && !here.shut(target) && !here.cannotReturnFrom(target, catalog);
					});
					if (!own.equals(shared))
					{
						betterZone = shared;
						events.add(new DecisionLog.Event(null, "Goes where its party goes: " + shared + " (it picked " + own + ")"));
					}
				}
			}
			else if ((choice == null) && (zone != null) && (bot.getLevel() > zone.lastLevel()))
			{
				// Outleveled and too poor for any gatekeeper: a zone that fits on its own land is still a walk away.
				final ZoneChooser.Choice walk = ZoneChooser.walkFallback(situation(bot, zone, town, budget, now, context), catalog);
				if ((walk != null) && walk.zone().suits(bot.getLevel()) && !walk.zone().name().equals(zone.name()))
				{
					betterZone = walk.zone().name();
					lastResort = true;
				}
			}
			else if ((choice == null) && (zone != null) && here.avoids(zone))
			{
				// FPC-624: it stays away from its zone (deaths, or nothing it could fight there) but no zone it can pay for fits: it walks to the nearest
				// one on its land rather than hunting on where it found nothing. Aeltha, with no adena, logged "stays away" four times in Tanor Canyon
				// and hunted there for 2.5 hours.
				final ZoneChooser.Choice walk = ZoneChooser.walkFallback(here, catalog);
				if ((walk != null) && !walk.zone().name().equals(zone.name()))
				{
					betterZone = walk.zone().name();
					moveReason = ZoneChooser.leaveReason(here, catalog);
					lastResort = true;
				}
			}
		}

		final ZoneChooser.Choice questWay = (town == null) ? null : questWay(bot, town, now, context);
		if (questWay != null)
		{
			lastResort = false;
			betterZone = ((zone == null) || !questWay.zone().name().equals(zone.name())) ? questWay.zone().name() : null; // the quest's monsters are where it hunts them
		}

		final SupplyPlanner.Prices prices = plannedPrices(bot, context);
		// It plans with what it will have once its loot is sold, which it does first thing in town.
		final Needs needs = needsOf(bot, town, context, now);
		final String[] classErrand = needs.classErrand();
		final String[] skillErrand = needs.skillErrand();
		final String[] gearErrand = needs.gearErrand();
		final String[] craftErrand = needs.craftErrand();
		final String[] bagErrand = bagErrand(bot, context);
		final String[] arrowErrand = arrowErrand(bot, context);
		final String newbieErrand = newbieErrand(bot, town, now, context);
		final GoalPlanner.View view = new GoalPlanner.View(bot.getLevel(), purse(bot, context), bot.getPotions(), bot.getSoulshots(), bot.getEscapes(), bot.getGearTier(), bot.isRewardClaimed(), (zone == null) ? null : zone.name(), (zone == null) ? 0 : zone.minLevel(), (zone == null) ? 0 : zone.maxLevel(), betterZone, classErrand[0], classErrand[1], skillErrand[0], skillErrand[1], gearErrand[0], gearErrand[1], gearErrand[2], (zone == null) ? 0 : zone.lastLevel(), craftErrand[0], craftErrand[1], bagErrand[0], bagErrand[1], arrowErrand[0], arrowErrand[1], (arrowErrand[0] != null) && ((bot.getArrows() == 0L) || (bot.getArrowItem() != arrowFor(bot, context))), moveReason, newbieErrand);
		final GoalPlanner.Plan alone = GoalPlanner.plan(view, prices, supplyFor(bot, context), LivingSupplies.isMystic(bot.getClassId()));
		final GoalPlanner.Plan plan = (bot.getParty() != 0L) ? GoalPlanner.inParty(alone) : alone; // routine errands wait while it hunts with a party
		final boolean relocating = plan.chosen().goal() == GoalPlanner.Goal.RELOCATE;
		final boolean waits = relocating && (zone != null) && areaWalkWaits(bot, zone, (betterZone == null) ? null : catalog.zone(betterZone), now, context);
		final boolean told = waits && goalLabel(GoalPlanner.Goal.RELOCATE).equals(bot.getGoal()); // the wait already said so
		bot.setGoal(goalLabel(plan.chosen().goal()));
		if (!told)
		{
			events.add(new DecisionLog.Event(planKey(plan), GoalPlanner.describe(plan), DecisionLog.exporting() ? GoalPlanner.exportJson(plan) : null));
		}
		if (relocating)
		{
			bot.setMoveTarget((lastResort || waits) ? null : betterZone); // the town stop goes where the plan decided (leaveTown), not where a fresh pick lands; never an area the cooldown holds back
		}
		else if (plan.chosen().goal() == GoalPlanner.Goal.HUNT)
		{
			bot.setMoveTarget(null);
		}

		final boolean emergency = bot.isEmergencyTrip(); // a hot bot that ran from a train wants town now, whatever the plan says: no area walk, no wait
		final boolean unstuck = bot.isUnstuckTrip(); // the stuck watchdog's escape: town by scroll, or free by the server's own return when it has none
		bot.setEmergencyTrip(false);
		bot.setUnstuckTrip(false);
		if (!emergency && waits && plan.considered().stream().noneMatch(c -> (c.goal() == GoalPlanner.Goal.TOWN) && c.available()))
		{
			// The cooldown between two areas of one ground holds whichever way the move would go: an area it cannot walk to (too far, another
			// floor, water) must not send it through town instead, with a scroll and a fee, to the move it was meant to wait out. A town
			// errand of its own still takes it to town (with no planned move, as above).
			bot.setMoveTarget(null);
			return;
		}
		if (!emergency && areaWalk(bot, zone, betterZone, plan, now, context, events, moveReason))
		{
			bot.setMoveTarget(null); // walked on, or waiting out the cooldown: a wait must not turn into a town trip to the same area that skips it
			return;
		}

		// Its off-hours (DowntimePercent): a hunter that has nothing else in town goes there anyway and hangs out (see finishErrands).
		final long offUntil = ((bot.getParty() == 0L) && !bearsCursed(bot) && !onClassQuest(bot)) ? offDutyUntil(bot, now) : 0L; // a cursed weapon's bearer, or a bot on its class change quest, takes no off-hours
		final boolean offTrip = (offUntil - now) >= DOWNTIME_TRIP_MIN_MS; // a window nearly over is not worth a scroll or a fee
		final boolean olympiad = bot.isOlympiadTrip(); // a hot noble picked for the Olympiad goes to town to sign up, by the usual rule for a scroll or a walk
		if (HandoffPolicy.huntsOn(plan.chosen().goal() == GoalPlanner.Goal.HUNT, offTrip, emergency, olympiad) || (town == null) || (bot.isHoldTrip() && !emergency)) // a flagged hot bot plans all but the trip
		{
			return;
		}
		final ZoneCatalog.Route home = unstuck ? null : homeVisit(bot, town, context); // a custom bot's home town, when it can afford the way there
		final Town visit = (home == null) ? town : home.last();
		if (emergency && (plan.chosen().goal() == GoalPlanner.Goal.HUNT))
		{
			events.add(new DecisionLog.Event(null, "Ran from a train of monsters: heads to " + visit.name() + " now"));
		}
		else if (olympiad && (plan.chosen().goal() == GoalPlanner.Goal.HUNT))
		{
			events.add(new DecisionLog.Event(null, "Heads to " + visit.name() + " to sign up for the Grand Olympiad"));
		}
		else if (plan.chosen().goal() == GoalPlanner.Goal.HUNT)
		{
			events.add(new DecisionLog.Event(null, "Its off-hours: stops hunting and heads to " + visit.name() + " to hang out for about " + minutes(offUntil - now)));
		}

		final Point from = point(bot);
		bot.setTown(visit.name());
		bot.setOlympiadTrip(false); // the visit is planned
		// On foot a bot heads straight for the shops; a scroll lands it at the town's arrival point.
		final Point shops = shopsOf(visit);
		final boolean viaGatekeeper = (home != null) && usesEscape(bot, visit, context); // not the walk home (a town that close is reached on foot)
		if ((emergency && (bot.getEscapes() > 0)) || usesEscape(bot, visit, context) || unstuck) // a bot that ran from a train reads its scroll, it does not walk back through it
		{
			final boolean free = unstuck && (bot.getEscapes() <= 0); // an unstuck return with no scroll costs none
			bot.setEscapes(Math.max(0L, bot.getEscapes() - 1));
			bot.setActivity(ESCAPING);
			// The bot stands still while the scroll is cast, then appears at the town's arrival point (arriveInTown).
			bot.setLeg(TravelLeg.stay(from, now, context.travel().escapeCastMs()));
			final long homeFee = viaGatekeeper ? home.fee() : 0L; // the scroll takes it to the nearest town, the gatekeepers on home
			bot.setAdena(bot.getAdena() - homeFee);
			EconomyLedger.get().money(EconomyLedger.Flow.TELEPORTS, bot, visit.name(), homeFee);
			events.add(new DecisionLog.Event(null, (free ? "Is stuck with no Scroll of Escape: the server's return takes it to " : "Used a Scroll of Escape to ") + (!viaGatekeeper ? visit.name() : (town.name() + ", then the gatekeeper home to " + visit.name() + ((homeFee > 0) ? (" for " + DecisionLog.num(homeFee) + " adena") : ""))) + " (" + DecisionLog.num(bot.getEscapes()) + " left)"));
		}
		else if (!catalog.sameLand(from, shops))
		{
			// No scroll, and water between it and the town (an island without a town): it cannot walk, so it goes back
			// the way it came, paying what the gatekeeper's way here cost (FPC-277).
			// Never a home visit (homeVisit wants a scroll or a walk), so visit is the nearest town here.
			final ZoneCatalog.Teleport link = (zone == null) ? null : zone.teleportFrom(town.name());
			final long fee = ((link == null) || freeTeleport(bot, context)) ? 0L : Math.min(Math.max(0L, bot.getAdena()), link.fee());
			bot.setAdena(bot.getAdena() - fee);
			EconomyLedger.get().money(EconomyLedger.Flow.TELEPORTS, bot, town.name(), fee);
			bot.setActivity(TO_TOWN);
			bot.setLeg(TravelLeg.stay(from, now, context.travel().escapeCastMs()));
			events.add(new DecisionLog.Event(null, "Has no Scroll of Escape and water lies between it and " + town.name() + ", so takes the gatekeeper's way back" + ((fee > 0) ? (" for " + DecisionLog.num(fee) + " adena") : "")));
		}
		else
		{
			final TravelLeg walk = TravelLeg.walk(from, shops, now, travelSpeed(bot, context.travel().moveSpeed()));
			bot.setActivity(WALKING_TO_TOWN);
			bot.setLeg(walk);
			events.add(new DecisionLog.Event(null, ((bot.getEscapes() > 0) ? (visit.name() + " is close, so " + (rides(bot, context.travel().moveSpeed()) ? "rides its strider there" : "walks there")) : ("Has no Scroll of Escape, so walks to " + visit.name())) + " (about " + minutes(walk.durationMs()) + ")"));
		}
	}

	/**
	 * A bot whose only reason to leave its area is a better area of the same ground walks there on foot, on the real distance, without
	 * the trip to town and the gatekeeper's fee (the same walking leg a trip from town ends in, so a hot bot walks it as it walks any zone leg).
	 * A bot with a town errand, a party, water or more than a zone walk between the areas goes through town as before.
	 * // shortcut: only the planner's relocate goal walks (a town visit still picks its area through the gatekeeper), and the chooser still prices the area as a gatekeeper trip, upgrade if poor bots miss moves.
	 * @return whether it set off, or stays where it hunts for now (the cooldown, or the other area not clearly better); false when the move goes through town
	 */
	private static boolean areaWalk(ColdBot bot, Zone zone, String betterZone, GoalPlanner.Plan plan, long now, Context context, List<DecisionLog.Event> events, String moveReason)
	{
		final ZoneCatalog catalog = context.catalog();
		final Zone target = (betterZone == null) ? null : catalog.zone(betterZone);
		if ((zone == null) || (target == null) || (plan.chosen().goal() != GoalPlanner.Goal.RELOCATE) || !plan.chosen().available() || (bot.getParty() != 0L) || bot.wantsParty()
			|| target.name().equals(zone.name()) || !target.ground().equals(zone.ground()) || plan.considered().stream().anyMatch(c -> (c.goal() == GoalPlanner.Goal.TOWN) && c.available()))
		{
			return false;
		}
		final Point from = point(bot);
		Point spot = null;
		double reach = Double.MAX_VALUE;
		for (Point candidate : target.spots())
		{
			final double d = walkDistance(from, candidate);
			if (d < reach)
			{
				spot = candidate;
				reach = d;
			}
		}
		// No ramp data: another floor (a height gap over AREA_WALK_Z_GAP) is not walked to, and the height counts toward the distance.
		if ((spot == null) || (reach > ZoneChooser.WALK_RANGE) || (Math.abs(spot.z() - from.z()) > AREA_WALK_Z_GAP) || !catalog.sameLand(from, spot))
		{
			return false;
		}
		// Waiting means it keeps hunting (returns true): falling through would send it to town for the same move, with a scroll and a fee, and the swap would happen anyway.
		if (areaWalkWaits(bot, zone, target, now, context))
		{
			return true;
		}
		countMove(context.occupancy(), zone.name(), target.name());
		bot.setWalkedFrom(null);
		bot.setTown(null);
		bot.setAreaWalkAt(now);
		bot.setZone(target.name());
		bot.setActivity(TO_ZONE);
		bot.setLeg(TravelLeg.walk(from, spot, now, context.travel().moveSpeed()));
		events.add(new DecisionLog.Event(null, "Walks on from " + zone.name() + " to " + target.name() + target.levelsText() + ", the same ground, no trip to town" + ((moveReason == null) ? "" : (": " + moveReason))));
		return true;
	}

	/**
	 * A swap A to B to A: while the area it is in still fits it, it waits out a cooldown after the last walk and moves only for an area clearly better.
	 * A hard exit (mustLeave) is not waited out. Both the area walk and the planned move through town ask this, so neither skips the cooldown.
	 * @return whether a move from the zone to another area of its ground is held back for now
	 */
	private static boolean areaWalkWaits(ColdBot bot, Zone zone, Zone target, long now, Context context)
	{
		if ((target == null) || target.name().equals(zone.name()) || !target.ground().equals(zone.ground()) || !zone.suits(bot.getLevel()))
		{
			return false;
		}
		final ZoneCatalog catalog = context.catalog();
		final ZoneChooser.Situation here = situation(bot, zone, townFor(bot, zone, catalog), SupplyPlanner.spendable(purse(bot, context), context.supply().reserveFloor()), now, context);
		if (mustLeave(here, zone))
		{
			return false;
		}
		if ((now - bot.getAreaWalkAt()) < AREA_WALK_COOLDOWN_MS)
		{
			return true;
		}
		final double now0 = here.worth(zone);
		final double there = here.worth(target);
		return !Double.isNaN(now0) && !Double.isNaN(there) && (now0 > 0.0) && (there < (now0 / ZoneChooser.POOL_SHARE));
	}

	/** @return whether a hard exit holds in the zone, which no cooldown waits out: a death warning, an avoided area, a zone over its limit, or a loss of more experience than it earns (ZoneChooser.leaveReason) */
	public static boolean mustLeave(ZoneChooser.Situation here, Zone zone)
	{
		return here.warns(zone) || here.avoids(zone) || ZoneChooser.overFull(zone, here) || (here.worth(zone) < 0.0);
	}

	/** @return the planar distance and the height gap together: a cliff or another floor is a longer walk */
	private static double walkDistance(Point from, Point to)
	{
		return Math.hypot(from.distance(to), from.z() - to.z());
	}

	static void arriveInTown(ColdBot bot, long now, Context context, List<DecisionLog.Event> events, boolean escaped)
	{
		final Town town = context.catalog().town(bot.getTown());
		if (town == null)
		{
			bot.setLeg(null);
			bot.setActivity(HUNTING);
			return;
		}
		if (escaped)
		{
			moveTo(bot, town.arrival()); // a walker is already where its walk ended, at the shops
		}
		if (!bot.isHotLock() && (bot.getKarma() > 0) && !ColdLifeQuests.onRepentRun(bot))
		{
			// The town guards (type Guard, level 80) attack a red name in sight (AttackableAI); a hot bot's live character meets them for real.
			// shortcut: every cold red name dies to them whatever its level, and the shops after its recovery are not guarded; upgrade by a guard matchup row
			events.add(new DecisionLog.Event(null, "Arrived in " + town.name() + " as a red name (karma " + bot.getKarma() + ") and the guards attacked it"));
			diedInRaid(bot, town, "the town guards", now, context, events);
			return;
		}
		events.add(new DecisionLog.Event(null, "Arrived in " + town.name() + ". Heading to the shops"));
		startErrands(bot, now, context);
	}

	/**
	 * Where a bot running its errands is: walking from where it started to the grocer, stopping there, walking on to the
	 * gatekeeper and stopping there, the same timing {@link ColdLife#startErrands} gives the whole visit. Keeps a cold bot in the
	 * middle of town where players see it, rather than parked at the town's arrival point.
	 * @param town the town
	 * @param from where the errands started
	 * @param startAt when they started
	 * @param now the time
	 * @param travel travel tuning
	 * @return the position
	 */
	public static Point errandPosition(Town town, Point from, long startAt, long now, Params travel)
	{
		long elapsed = Math.max(0L, now - startAt);
		Point cursor = from;
		for (Point stop : new Point[]
		{
			town.grocer(),
			town.gatekeeper()
		})
		{
			if (stop == null)
			{
				continue;
			}
			final TravelLeg walk = TravelLeg.walk(cursor, stop, 0L, travel.moveSpeed());
			if (elapsed < walk.durationMs())
			{
				return walk.positionAt(elapsed);
			}
			elapsed -= walk.durationMs();
			if (elapsed < travel.errandStopMs())
			{
				return stop;
			}
			elapsed -= travel.errandStopMs();
			cursor = stop;
		}
		return cursor;
	}

	/** Pays the gatekeeper to another town for a Merchant's business there; its errands run again on arrival. */
	static boolean hop(ColdBot bot, Town from, String to, String why, long now, Context context, List<DecisionLog.Event> events)
	{
		final Town dest = context.catalog().town(to);
		final long fee = (dest == null) ? -1L : from.feeTo(to);
		if ((fee < 0L) || (dest == from))
		{
			return false;
		}
		final long pay = 0L; // a true merchant moves its money and goods by alt and warehouse: no gatekeeper fee between towns
		bot.setTown(dest.name());
		bot.setActivity(TO_TOWN);
		bot.setLeg(TravelLeg.stay(dest.arrival(), now, context.travel().escapeCastMs()));
		events.add(new DecisionLog.Event(null, "Goes to " + dest.name() + " for " + why + " (gatekeeper " + DecisionLog.num(pay) + " adena)"));
		return true;
	}

	/** Back from the isle in Giran: sells there, or pays the gatekeeper to the town it meant to sell in. */
	static void arriveFromIsle(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final Town giran = context.catalog().town(MATERIALS_TOWN);
		if (giran == null)
		{
			bot.setCarry(0, 0L, null);
			bot.setLeg(null);
			bot.setActivity(HUNTING);
			return;
		}
		moveTo(bot, giran.arrival());
		bot.setTown(giran.name());
		final String sale = (bot.getCarryTown() == null) ? giran.name() : bot.getCarryTown();
		final Town dest = context.catalog().town(sale);
		final long fee = (dest == null) ? -1L : giran.feeTo(sale);
		final long pay = 0L; // the Merchant's trips between towns cost no gatekeeper fee
		if (sale.equals(giran.name()) || (fee < 0L))
		{
			listCarry(bot, context, events);
			if (!visitTrainer(bot, giran, now, context, events))
			{
				leaveTown(bot, now, context, events);
			}
			return;
		}
		bot.setTown(dest.name());
		bot.setActivity(DELIVERING);
		bot.setLeg(TravelLeg.stay(dest.arrival(), now, context.travel().escapeCastMs()));
		events.add(new DecisionLog.Event(null, "Back in Giran. Heads to " + dest.name() + " to sell its " + carryNoun(bot) + " (gatekeeper " + DecisionLog.num(pay) + " adena)"));
	}

	/**
	 * Pays the first gatekeeper hop of a route to a town with the {@code what} it wants, when the whole route is covered
	 * (free, or every hop and the reserve floor are in the purse). Its errands run again on arrival.
	 * @return whether it set off
	 */
	static boolean gatekeeperHop(ColdBot bot, Town town, ZoneCatalog.Route route, String what, long now, Context context, List<DecisionLog.Event> events)
	{
		final boolean free = freeTeleport(bot, context);
		if ((route == null) || (route.first() == town) || !(free || ((route.fee() + context.supply().reserveFloor()) <= bot.getAdena())))
		{
			return false;
		}
		final Town other = route.first();
		final long listed = town.feeTo(other.name());
		final long fee = free ? 0L : Math.max(0L, listed);
		bot.setAdena(bot.getAdena() - fee);
		EconomyLedger.get().money(EconomyLedger.Flow.TELEPORTS, bot, town.name(), fee);
		bot.setTown(other.name());
		bot.setActivity(TO_TOWN);
		bot.setLeg(TravelLeg.stay(other.arrival(), now, context.travel().escapeCastMs()));
		final String hops = (other == route.last()) ? "" : (" on its way to " + route.last().name());
		events.add(new DecisionLog.Event(null, (fee > 0L) ? ("Paid the " + town.name() + " gatekeeper " + DecisionLog.num(fee) + " adena to go to the " + what + " in " + other.name() + hops) : ("Took the " + town.name() + " gatekeeper (free) to go to the " + what + " in " + other.name() + hops)));
		return true;
	}

	/** @return whether bots ride their striders (module.ini BotMounts) */
	public static boolean mountsOn()
	{
		return _mounts;
	}

	/** @return the Dragon Bugle the bot holds (bag and warehouse as {@link ColdLife#fluteOf}), or 0 */
	public static int bugleOf(ColdBot bot)
	{
		final Map<Integer, Long> items = bot.getItems().held();
		for (int id : STRIDER_ITEMS)
		{
			if (items.getOrDefault(id, 0L) > 0L)
			{
				return id;
			}
		}
		return 0;
	}

	/**
	 * @param bot the bot
	 * @param walkSpeed its speed on foot
	 * @return whether it rides its strider on a walk outside a fight (see {@link BotMounts#rides})
	 */
	public static boolean rides(ColdBot bot, double walkSpeed)
	{
		return BotMounts.rides(walkSpeed, _mounts && (bugleOf(bot) != 0), bot.getPetLevel(), bot.getLevel());
	}

	/**
	 * @param bot the bot, leaving {@code town} on foot
	 * @param town the town it leaves
	 * @param random the dice
	 * @param crystals the B-grade crystals it holds: the row's count for a cold bot, the live bag's for a hot one
	 * @return whether this lord rents a wyvern for the trip: it leads the clan that owns this town's castle, the castle is open, it owns a strider of level 55 and holds the fee, and the dice say so
	 */
	public static boolean wantsWyvern(ColdBot bot, String town, Random random, long crystals)
	{
		final String castle = _wyverns ? ClanHooks.castleTown(bot) : null;
		return (castle != null) && castle.equals(town) && BotMounts.canRentWyvern(true, ClanHooks.wyvernOpen(bot), bugleOf(bot) != 0, bot.getPetLevel(), crystals) && (random.nextDouble() < BotMounts.WYVERN_CHANCE);
	}

	/** @return the speed the bot walks a leg outside a fight at: its strider's when it rides it, else {@code walkSpeed} */
	// shortcut: the other TravelLeg.walk estimates (route and teleport choices, town errands) still use the walking speed, and a hungry strider's halved speed is not modeled cold (hot checks hunger at mount time only), upgrade by passing travelSpeed to them.
	public static double travelSpeed(ColdBot bot, double walkSpeed)
	{
		return BotMounts.legSpeed(walkSpeed, _mounts && (bugleOf(bot) != 0), bot.getPetLevel(), bot.getLevel());
	}

	/**
	 * @param bot the bot
	 * @return whether it starts Q421 now: it chose a hatchling (never a wolf), earned its flute (pet quest done), is level 45, its pet is level 55 and it
	 *         holds that one flute (Q00421_LittleWingsBigAdventure.java), and has not done the quest
	 */
	public static boolean wantsStrider(ColdBot bot)
	{
		return _striders && PET_DONE.equals(bot.getPetRun()) && petIsHatchling(bot.getId()) && (bot.getLevel() >= 45) && (bot.getPetLevel() >= 55) && (fluteOf(bot) != 0) && !bot.questDone(421);
	}

	/**
	 * The zone its plan decided to move to, when going there still makes sense from this town (reachable, affordable, fits its
	 * level, not avoided, warned, full or one it could not come back from); otherwise null and it logs why the move is off.
	 */
	private static ZoneChooser.Choice plannedMove(ColdBot bot, Town town, ZoneChooser.Situation situation, ZoneCatalog catalog, List<DecisionLog.Event> events)
	{
		final String planned = bot.getMoveTarget();
		if (planned == null)
		{
			return null;
		}
		final String name = catalog.migrated(planned, situation.level()); // a ground's old name stands for the area of it that suits the bot
		final Zone target = catalog.zone(name);
		final ZoneChooser.Choice way = (target == null) ? null : ZoneChooser.route(target, town, catalog, situation.freeTeleport());
		final String why;
		if (target == null)
		{
			why = "that zone is gone";
		}
		else if (way == null)
		{
			why = "there is no way there from " + town.name();
		}
		else if (way.fee() > situation.budget())
		{
			why = "it cannot afford the " + DecisionLog.num(way.fee()) + " adena way";
		}
		else if (!target.suits(situation.level()))
		{
			why = "it no longer suits its level";
		}
		else if (situation.avoids(target) || situation.warns(target))
		{
			why = "it is staying away from it after dying there";
		}
		else if (situation.shut(target))
		{
			why = "the Seven Signs shut its side out of it";
		}
		else if (situation.cannotReturnFrom(target, catalog))
		{
			why = "it has no scroll to get back from it";
		}
		else if (ZoneChooser.full(target, situation))
		{
			why = "it is full";
		}
		else
		{
			return way;
		}
		bot.setMoveTarget(null);
		events.add(new DecisionLog.Event(null, "Its planned move to " + name + " is off: " + why));
		return null;
	}

	/** Picks the next zone and the way there, pays for it and sets off; or waits in town when it cannot afford one. */
	static void leaveTown(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final ZoneCatalog catalog = context.catalog();
		final Town town = catalog.town(bot.getTown());
		if (town == null)
		{
			bot.setLeg(null);
			bot.setActivity(HUNTING);
			return;
		}
		// Its off-hours (DowntimePercent): every way out of town comes through here, so it stays and hangs out until they end.
		// A cursed weapon's bearer, or a bot on its class change quest, takes none.
		final long offUntil = ((bot.getParty() == 0L) && !bearsCursed(bot) && !onClassQuest(bot)) ? offDutyUntil(bot, now) : 0L;
		if (offUntil > now)
		{
			bot.setActivity(AFK);
			bot.setLeg(TravelLeg.stay(point(bot), now, offUntil - now));
			events.add(new DecisionLog.Event(null, (logsOff(bot.getId(), now) ? ("Logs off in " + town.name() + " for its off-hours (about ") : ("Hangs out in " + town.name() + " for its off-hours (about ")) + minutes(offUntil - now) + ")"));
			return;
		}
		final Zone current = catalog.zone(bot.getZone());
		joinSide(bot, town, context, events);
		final long budget = SupplyPlanner.spendable(bot.getAdena(), context.supply().reserveFloor());
		final ZoneChooser.Situation situation = situation(bot, current, town, budget, now, context);
		final ZoneChooser.Choice questWay = questWay(bot, town, now, context);
		final ZoneChooser.Choice mammonWay = (questWay != null) ? null : mammonWay(bot, town, now, context);
		ZoneChooser.Choice choice = (questWay != null) ? questWay : ((mammonWay != null) ? mammonWay : ZoneChooser.choose(situation, catalog, context.random()));
		if ((questWay == null) && (mammonWay == null))
		{
			final ZoneChooser.Choice planned = plannedMove(bot, town, situation, catalog, events);
			if (planned != null)
			{
				choice = planned;
			}
		}
		if ((choice == null) && (current != null))
		{
			// Nothing better it can afford: go back to where it was, even if it no longer fits perfectly.
			final ZoneChooser.Choice back = ZoneChooser.route(current, town, catalog, situation.freeTeleport());
			// Not to a zone it has outgrown: a fitting zone on foot comes first (below), and the old one is the last resort.
			final boolean outgrown = bot.getLevel() > current.lastLevel();
			if ((back != null) && !outgrown && (back.fee() <= bot.getAdena()) && !situation.cannotReturnFrom(current, catalog) && !situation.avoids(current) && !situation.shut(current))
			{
				choice = back;
			}
		}
		boolean broke = false;
		if (choice == null)
		{
			// Too poor for any gatekeeper: it walks to the nearest zone that fits, however far, as a broke player does,
			// rather than wait in a town where it earns nothing.
			choice = ZoneChooser.walkFallback(situation, catalog);
			broke = choice != null;
		}
		if ((choice == null) && (current != null))
		{
			// Nothing on foot either: the zone it has outgrown beats waiting in town where it earns nothing.
			final ZoneChooser.Choice back = ZoneChooser.route(current, town, catalog, situation.freeTeleport());
			if ((back != null) && (back.fee() <= bot.getAdena()) && !situation.cannotReturnFrom(current, catalog) && !situation.avoids(current) && !situation.shut(current))
			{
				choice = back;
			}
		}
		if (choice == null)
		{
			bot.setActivity(IN_TOWN);
			bot.setLeg(TravelLeg.stay(point(bot), now, context.travel().retryMs()));
			final boolean allAvoided = catalog.zones().stream().anyMatch(z -> !z.isStarter() && z.suits(bot.getLevel())) && catalog.zones().stream().noneMatch(z -> !z.isStarter() && z.suits(bot.getLevel()) && !situation.avoids(z));
			events.add(new DecisionLog.Event("stuck-" + town.name(), allAvoided ? ("Waits in " + town.name() + ": every zone that fits is avoided for now") : ("Cannot afford the way to a zone that fits from " + town.name() + " yet. Waits in town")));
			return;
		}

		choice = priestHop(bot, choice, town, context);
		bot.setAdena(Math.max(0L, bot.getAdena() - choice.fee()));
		EconomyLedger.get().money(EconomyLedger.Flow.TELEPORTS, bot, town.name(), choice.fee());
		final Zone zone = choice.zone();
		final Point spot = zone.spots().get(context.random().nextInt(zone.spots().size()));
		final String change = ((current == null) || !current.name().equals(zone.name())) ? "Moving on to " : "Back to ";
		final Point start;
		boolean flies = false;
		switch (choice.way())
		{
			case GATEKEEPER:
			{
				start = choice.arrival();
				events.add(new DecisionLog.Event(null, change + zone.name() + zone.levelsText() + ((choice.fee() > 0) ? (". Paid the " + town.name() + " gatekeeper " + DecisionLog.num(choice.fee()) + " adena") : (" by the " + town.name() + " gatekeeper, free at its level"))));
				break;
			}
			case ENTRANCE:
			{
				final boolean here = town.name().equals(choice.viaTown());
				start = here ? point(bot) : choice.arrival();
				events.add(new DecisionLog.Event(null, change + zone.name() + " (levels " + zone.minLevel() + " to " + zone.maxLevel() + "), on foot to its Dungeon Gatekeeper" + (here ? "" : (" from " + choice.viaTown() + " by gatekeeper" + ((choice.fee() > 0) ? (", " + DecisionLog.num(choice.fee()) + " adena") : "")))));
				break;
			}
			case PRIEST:
			{
				start = choice.arrival();
				final long cost = priestPrice(bot, zone.teleportFrom(town.name()));
				bot.getItems().remove(SevenSignsRules.ANCIENT_ADENA, cost);
				events.add(new DecisionLog.Event(null, change + zone.name() + " (levels " + zone.minLevel() + " to " + zone.maxLevel() + "), by the Dusk priestess' hunting-grounds hop in " + town.name() + " for " + DecisionLog.num(cost) + " Ancient Adena, then on foot to its Dungeon Gatekeeper"));
				break;
			}
			case HOP:
			{
				start = choice.arrival();
				events.add(new DecisionLog.Event(null, change + zone.name() + zone.levelsText() + " by gatekeeper through " + choice.viaTown() + ((choice.fee() > 0) ? (", " + DecisionLog.num(choice.fee()) + " adena in fees") : ", free at its level")));
				break;
			}
			default:
			{
				start = point(bot); // sets off on foot from where it finished its errands
				// A castle lord sometimes rents a wyvern for a trip on foot from its castle town. A hot lord rents it at the Wyvern Manager itself (HotColdHandoff.step, the same way out), the script takes the crystals and the capture reads them back.
				flies = !bot.isHotLock() && wantsWyvern(bot, town.name(), context.random(), bot.getItems().held().getOrDefault(BotMounts.WYVERN_CRYSTAL, 0L));
				if (flies)
				{
					bot.getItems().remove(BotMounts.WYVERN_CRYSTAL, BotMounts.WYVERN_FEE); // paid up front
					EconomyLedger.get().move(EconomyLedger.Move.WYVERN_RIDES, town.name(), BotMounts.WYVERN_CRYSTAL, BotMounts.WYVERN_FEE, 0L);
				}
				events.add(new DecisionLog.Event(null, change + zone.name() + zone.levelsText() + " " + (flies ? ("on a wyvern from the " + town.name() + " castle (paid " + BotMounts.WYVERN_FEE + " B-grade crystals)") : (rides(bot, context.travel().moveSpeed()) ? "riding its strider" : "on foot")) + (broke ? ", as it cannot afford a gatekeeper" : "")));
				break;
			}
		}
		moveTo(bot, start);
		countMove(context.occupancy(), bot.getZone(), zone.name());
		bot.setWalkedFrom((choice.way() == ZoneChooser.Way.WALK) ? town.name() : null); // only a trip on foot can be turned into fishing by the town
		bot.setZone(zone.name()); // also drops its planned move
		bot.setTown(null);
		final boolean toGate = (choice.way() == ZoneChooser.Way.ENTRANCE) || (choice.way() == ZoneChooser.Way.PRIEST);
		bot.setActivity(toGate ? TO_ENTRANCE : TO_ZONE);
		bot.setLeg(TravelLeg.walk(start, toGate ? zone.entrance().gate() : spot, now, flies ? BotMounts.WYVERN_SPEED : travelSpeed(bot, context.travel().moveSpeed())));
		bot.setFlightEnd(flies ? bot.getLeg().endAt() : 0L);
	}

	/**
	 * A cold lord that paid for a flight goes hot before it lands: the live character rides its strider on from where it stands, so the fee goes back to its bag.
	 * @return whether it was refunded
	 */
	public static boolean refundFlight(ColdBot bot, long now)
	{
		if ((bot.getFlightEnd() <= now) || !TO_ZONE.equals(bot.getActivity()))
		{
			bot.setFlightEnd(0L);
			return false;
		}
		bot.setFlightEnd(0L);
		bot.getItems().takeIn(BotMounts.WYVERN_CRYSTAL, BotMounts.WYVERN_FEE);
		EconomyLedger.get().move(EconomyLedger.Move.WYVERN_REFUNDS, bot.getTown(), BotMounts.WYVERN_CRYSTAL, BotMounts.WYVERN_FEE, 0L);
		return true;
	}

	/**
	 * Moves a bot from one zone to another in this tick's head counts at once, so bots leaving town in the same tick see
	 * it and do not all pick the same zone past its limit.
	 */
	private static void countMove(Map<String, Integer> occupancy, String from, String to)
	{
		if ((occupancy == null) || to.equals(from))
		{
			return;
		}
		if (from != null)
		{
			occupancy.computeIfPresent(from, (name, count) -> (count > 1) ? (count - 1) : null);
		}
		occupancy.merge(to, 1, Integer::sum);
	}

	/**
	 * @return whether the gatekeepers teleport this bot for free: its own level (not the lower one it hunts at while avoiding a
	 *         zone) is at or below the server's MaxFreeTeleportLevel, as for a player
	 */
	static boolean freeTeleport(ColdBot bot, Context context)
	{
		final int limit = context.travel().freeTeleportLevel();
		return (limit > 0) && (bot.getLevel() <= limit);
	}

	/** @return the gatekeeper fee from this town back to the bot's zone (0 on foot or when it has no zone) */
	static long feeBack(ColdBot bot, Town town, Context context)
	{
		final Zone zone = context.catalog().zone(bot.getZone());
		final ZoneChooser.Choice back = (zone == null) ? null : ZoneChooser.route(zone, town, context.catalog(), freeTeleport(bot, context));
		return (back == null) ? 0L : Math.max(0L, back.fee());
	}

	/**
	 * Newbie grounds have nothing easier to retreat to, so a bot still in their level range never avoids them or turns wary
	 * of them: an Orc Mystic has no attack spell before level 7 and dies in them, but there is nowhere gentler to go.
	 */
	static boolean newbieGrounds(ColdBot bot, String zoneName, Context context)
	{
		final Zone zone = (zoneName == null) ? null : context.catalog().zone(zoneName);
		return (zone != null) && zone.isStarter() && zone.starterRace().equals(bot.getRace()) && (bot.getLevel() <= zone.lastLevel()); // not once outgrown (FPC-485)
	}

	private static ZoneChooser.Situation situation(ColdBot bot, Zone current, Town town, long budget, long now, Context context)
	{
		// The occupancy counts every bot, this one included; take it out of its own zone so it never crowds itself out.
		Map<String, Integer> occupancy = context.occupancy();
		if ((occupancy != null) && (bot.getZone() != null) && occupancy.containsKey(bot.getZone()))
		{
			occupancy = new HashMap<>(occupancy);
			occupancy.merge(bot.getZone(), -1, Integer::sum);
		}
		// After dying twice in a zone it stays away from it, and hunts a little below its level meanwhile.
		final ColdRisk.State risk = bot.getRisk();
		final List<String> avoided = new ArrayList<>(risk.avoidedZones(now));
		avoided.removeIf(name -> newbieGrounds(bot, name, context));
		final boolean avoiding = !avoided.isEmpty();
		// A live healer or buffer with no party hunts alone for real (no imagined party carries it, as a cold one has), so it also picks ground a
		// little below its level until a party takes it (FPC-853).
		final boolean soloLiveSupport = bot.isHotLock() && (bot.getParty() == 0L) && ZoneCombat.isSupport(bot.getClassId());
		final int level = (avoiding || soloLiveSupport) ? Math.max(1, bot.getLevel() - ColdRisk.AVOID_LEVEL_PENALTY) : bot.getLevel();
		final ColdRisk.Params riskParams = context.risk();
		final String wary = ((riskParams != null) && (risk.deathZone() != null) && !avoided.contains(risk.deathZone()) && (risk.zoneDeaths() > 0) && ((now - risk.lastDeathAt()) < riskParams.avoidMs()) && !newbieGrounds(bot, risk.deathZone(), context)) ? risk.deathZone() : null;
		final CrowdRules.Memory crowd = _crowd;
		final CrowdRules.Params crowdParams = _crowdParams;
		final Map<String, Integer> exact = occupancy;
		final int capacity = context.travel().zoneCapacity();
		// Learned crowding: what it believes of each area, its own included, the same measure for all (the exact count still decides which areas are full, in the chooser).
		// The busy hours are the sim's hours of the day, read once for this choice at any speed.
		final int hour = (crowd == null) ? -1 : crowd.hourAt(now, CrowdRules.useBusyHours(crowdParams.busyHours()));
		final java.util.function.ToIntFunction<String> believed = (crowd == null || !crowdParams.learn()) ? (name -> (exact == null) ? 0 : exact.getOrDefault(name, 0)) : (name ->
		{
			final Zone area = context.catalog().zone(name);
			return (area == null) ? 0 : crowd.believed(bot.getId(), name, name.equals(bot.getZone()) && isHunting(bot.getActivity()), (exact == null) ? 0 : exact.getOrDefault(name, 0), ZoneChooser.capacityOf(area, capacity), now, hour);
		});
		// The stay counts from when it began hunting there; on a trip or in town it is not locked (it is deciding where to go) but the trip still counts against a move.
		final long minStay = crowdParams.minStayMs();
		// A zone the bots lately found too little to fight in is not chosen (FPC-546); its quest hunts still go there (questWay).
		final CrowdRules.Stay stay = ((crowd == null) || !crowdParams.sticky() || (bot.getZone() == null)) ? null : new CrowdRules.Stay(isHunting(bot.getActivity()) ? crowd.stayed(bot.getId(), bot.getZone(), now) : minStay, minStay);
		return new ZoneChooser.Situation(level, bot.getRace(), current, town, budget, occupancy, capacity, avoiding ? avoided.get(0) : null, freeTeleport(bot, context), bot.getEscapes() > 0, wary, zoneWorth(bot, believed, context), stay, avoided, z -> mayEnter(bot, z) && !ColdLife.zoneYield().dry(z.name(), now));
	}

	private static java.util.function.ToDoubleFunction<Zone> zoneWorth(ColdBot bot, java.util.function.ToIntFunction<String> crowd, Context context)
	{
		final ZoneJudge judge = _judge4;
		final ZoneCombat combat = context.combat();
		if (((judge == null) && ((combat == null) || !combat.enabled())) || (context.expToNext() == null))
		{
			return null;
		}
		final int level = bot.getLevel();
		final java.util.function.ToDoubleFunction<Zone> kills;
		final java.util.function.ToDoubleFunction<Zone> exp;
		java.util.function.ToDoubleFunction<Zone> mixed = null; // 4.0 with ZoneMoneyWeight: experience and adena by its greed
		java.util.function.ToDoubleFunction<Zone> money = null; // 4.0: the judge's adena an hour; null: the zone's average loot times kills
		if (judge != null)
		{
			// Cold sim 4.0: the averaged model judges the zone (section 8); the loop hunts it. Kills a minute and the scored
			// experience an hour come from it; the goal farming and wanted-item hunting below read them as they read 2.0's.
			final double loss = (ColdRisk.expLossPercent(level) / 100.0) * context.expToNext().applyAsLong(level);
			final Map<String, double[]> seen = new HashMap<>();
			final java.util.function.Function<Zone, double[]> judged = zone -> seen.computeIfAbsent(zone.name(), name -> judge.judge(bot, zone, crowd.applyAsInt(name), loss));
			kills = zone -> judged.apply(zone)[1] / 60.0;
			exp = zone -> judged.apply(zone)[0];
			money = zone ->
			{
				final double[] value = judged.apply(zone);
				return Double.isNaN(value[0]) ? Double.NaN : ((value.length > 2) ? value[2] : 0);
			};
			final double weight = (bot.getTraits().greed() / 100.0) * _zoneMoneyWeight;
			if (weight > 0)
			{
				// The bests it measures against, worked out once on first use: the zones it could hunt (as the goal route counts
				// them) that it may enter. With no zone that gains it experience there is nothing to measure against: experience alone.
				final double[][] best = new double[1][];
				mixed = zone ->
				{
					if (best[0] == null)
					{
						double bestExp = 0;
						double bestMoney = 0;
						for (Zone other : context.catalog().zones())
						{
							if (!other.isStarter() && ZoneChooser.huntable(other) && other.suits(level) && mayEnter(bot, other))
							{
								final double[] value = judged.apply(other);
								if (!Double.isNaN(value[0]) && (value[0] >= 0))
								{
									bestExp = Math.max(bestExp, value[0]);
									bestMoney = Math.max(bestMoney, (value.length > 2) ? value[2] : 0);
								}
							}
						}
						best[0] = new double[]
						{
							bestExp,
							bestMoney
						};
					}
					final double[] value = judged.apply(zone);
					return (best[0][0] <= 0) ? value[0] : GoalRoute.blend(value[0], best[0][0], (value.length > 2) ? value[2] : 0, best[0][1], weight);
				};
			}
		}
		else
		{
			final ZoneCombat.Stats stats = statsOf(bot, context.gear(), combat);
			final double habit = potionCeiling(bot, context.travel().potionsPerHour() * LivingSupplies.potionUseFactor(bot.getClassId()));
			final double lossPerDeath = (ColdRisk.expLossPercent(level) / 100.0) * context.expToNext().applyAsLong(level);
			kills = zone ->
			{
				final double cap = combat.respawnCap(zone.name(), crowd.applyAsInt(zone.name()) + 1, ZONE_SHARE);
				final double perHour = (bot.getPotions() > 0) ? weighedPotions(combat, bot, zone.name(), level, stats, 1.0, false, habit, cap) : 0.0;
				return Math.min(combat.killsPerMinute(zone.name(), bot.getClassId(), level, stats, 1.0, 1.0, false, perHour), cap);
			};
				exp = zone ->
			{
				final double share = ZoneCombat.expShare(level, combat.mobLevel(zone.name())); // the server pays less as the bot outlevels the zone
				if (!combat.knows(zone.name()) || (combat.expPerKill(zone.name()) <= 0.0))
				{
					return Double.NaN;
				}
				final double rate = combat.deathsPerHour(zone.name(), bot.getClassId(), level, stats);
				final double deaths = (rate >= 0.0) ? ColdRisk.fromRate(rate, bot.getPotions()).deathsPerHour() : 0.0;
				return (kills.applyAsDouble(zone) * 60.0 * combat.expPerKill(zone.name()) * share) - (deaths * lossPerDeath);
			};
		}
		// Saving up for something it cannot afford: when a zone that pays more adena gets it there clearly sooner, it farms there.
		final GoalRoute.Route route = goalRoute(bot, context, exp, kills, money);
		bot.setFarming(route.farm() ? route.farmZone() : null);
		final Storage storage = context.storage();
		final boolean spoiler = LivingSupplies.isSpoiler(bot.getClassId());
		final int wanted = (route.farm() || (storage == null)) ? 0 : storage.chasing(bot);
		if (wanted > 0)
		{
			// It hunts an item a crafter wanted-listed: the zone that drops the most of it an hour, never one it loses experience in.
			return zone ->
			{
				final double gain = exp.applyAsDouble(zone);
				if (Double.isNaN(gain) || (gain < 0.0))
				{
					return gain;
				}
				final double found = storage.itemsPerKill(zone.name(), level, spoiler, wanted);
				return Double.isNaN(found) ? Double.NaN : (kills.applyAsDouble(zone) * 60.0 * found);
			};
		}
		if (!route.farm())
		{
			final Quests quests = context.starterQuests();
			final java.util.function.ToDoubleFunction<Zone> worth = (mixed != null) ? mixed : exp;
			if ((quests == null) || (quests.zoneBonus() <= 0.0) || (bot.getQuests().count() == 0))
			{
				return worth;
			}
			// A zone where its quest monsters live is worth more to it, as a player hunts where the quest sends it.
			return zone ->
			{
				final double gain = worth.applyAsDouble(zone);
				return (Double.isNaN(gain) || (gain <= 0.0) || !questZone(bot, zone, context)) ? gain : (gain * (1.0 + quests.zoneBonus()));
			};
		}
		final java.util.function.ToDoubleFunction<Zone> paid = money;
		return zone ->
		{
			final double gain = exp.applyAsDouble(zone);
			if (Double.isNaN(gain) || (gain < 0.0))
			{
				return gain; // a zone it cannot judge, or one where it loses experience, is never farmed
			}
			if (paid != null)
			{
				return paid.applyAsDouble(zone);
			}
			final double income = storage.incomePerKill(zone.name(), level, spoiler);
			return Double.isNaN(income) ? Double.NaN : (kills.applyAsDouble(zone) * 60.0 * income);
		};
	}

	/** @return how it gets to what it saves up for: leveling, or farming the zone that pays the most adena an hour */
	private static GoalRoute.Route goalRoute(ColdBot bot, Context context, java.util.function.ToDoubleFunction<Zone> exp, java.util.function.ToDoubleFunction<Zone> kills, java.util.function.ToDoubleFunction<Zone> money)
	{
		final GoalRoute.Params params = _goalRoute;
		final Storage storage = context.storage();
		if (!params.enabled() || (storage == null) || (bot.getSavingGap() <= 0L) || isMerchant(bot))
		{
			return GoalRoute.Route.LEVEL;
		}
		final boolean spoiler = LivingSupplies.isSpoiler(bot.getClassId());
		final List<GoalRoute.Option> options = new ArrayList<>();
		for (Zone zone : context.catalog().zones())
		{
			if (zone.isStarter() || !ZoneChooser.huntable(zone) || !zone.suits(bot.getLevel()))
			{
				continue;
			}
			final double gain = exp.applyAsDouble(zone);
			final double income = (money != null) ? money.applyAsDouble(zone) : (kills.applyAsDouble(zone) * 60.0 * storage.incomePerKill(zone.name(), bot.getLevel(), spoiler));
			if (!Double.isNaN(gain) && !Double.isNaN(income))
			{
				options.add(new GoalRoute.Option(zone.name(), gain, income));
			}
		}
		return GoalRoute.decide(bot.getSavingGap(), options, params);
	}

	private static String planKey(GoalPlanner.Plan plan)
	{
		final StringBuilder key = new StringBuilder("plan:").append(plan.chosen().key());
		for (GoalPlanner.Candidate candidate : plan.considered())
		{
			if (!candidate.available())
			{
				key.append('|').append(candidate.key());
			}
		}
		return key.toString();
	}

	private static String goalLabel(GoalPlanner.Goal goal)
	{
		switch (goal)
		{
			case TOWN:
			{
				return "town";
			}
			case RELOCATE:
			{
				return "relocate";
			}
			default:
			{
				return "hunting";
			}
		}
	}

	static String minutes(long ms)
	{
		final long seconds = Math.max(0L, ms) / 1000L;
		if (seconds < 90)
		{
			return seconds + " s";
		}
		return Math.round(seconds / 60.0) + " min";
	}

	/**
	 * How far a bot stands from the edge of a town, for the walk or scroll choice: the nearest of the town's arrival point and its NPCs (gatekeeper,
	 * grocer, Newbie Guide, other shops), not its grocer alone, which in some towns stands at the far side (Talking Island Village, Rune) and
	 * made a bot hunting just outside the near side read a Scroll of Escape (FPC-476).
	 * @return the planar distance from here to the nearest point of the town
	 */
	public static double distanceToTown(Point here, Town town)
	{
		double nearest = here.distance(town.arrival());
		for (Point point : new Point[]
		{
			town.gatekeeper(),
			town.grocer(),
			town.newbieGuide()
		})
		{
			if (point != null)
			{
				nearest = Math.min(nearest, here.distance(point));
			}
		}
		if (town.shops() != null)
		{
			for (Point point : town.shops())
			{
				nearest = Math.min(nearest, here.distance(point));
			}
		}
		return nearest;
	}

	/**
	 * @return whether a trip to this town uses a Scroll of Escape: the bot has one and the town is not close enough to
	 *         walk (its nearest point, {@link #distanceToTown}), or is across the water (the same rule the trip itself follows)
	 */
	static boolean usesEscape(ColdBot bot, Town town, Context context)
	{
		final Point here = point(bot);
		return (bot.getEscapes() > 0) && ((distanceToTown(here, town) > context.travel().escapeMinDistance()) || !context.catalog().sameLand(here, shopsOf(town)));
	}

	/**
	 * The town a bot hunting in a zone goes to: the nearest one with shops on its own land. On an island without such a
	 * town, the cheapest town whose gatekeeper goes to the zone, as the way it came (FPC-277).
	 */
	static Town townFor(ColdBot bot, Zone zone, ZoneCatalog catalog)
	{
		final Point here = point(bot);
		final Town town = catalog.nearestShoppingTown(here);
		if ((town == null) || (zone == null) || catalog.sameLand(here, town.arrival()))
		{
			return town;
		}
		Town best = null;
		long bestFee = Long.MAX_VALUE;
		for (ZoneCatalog.Teleport teleport : zone.teleports())
		{
			final Town candidate = catalog.town(teleport.town());
			if ((candidate != null) && candidate.hasGrocer() && (teleport.fee() < bestFee))
			{
				best = candidate;
				bestFee = teleport.fee();
			}
		}
		return (best != null) ? best : town;
	}

	/** A custom bot's home town by bot id (its design's town), or null for any other bot and a design without one; set by the manager. */
	private static volatile java.util.function.LongFunction<String> _homeTowns = botId -> null;

	/** @param homes the home town of the custom bot with this id, or null; null resets */
	static void setHomeTowns(java.util.function.LongFunction<String> homes)
	{
		_homeTowns = (homes == null) ? (botId -> null) : homes;
	}

	/**
	 * Where a custom bot with a home town goes on a town visit (shops, rest, selling, its class master if the town has one) instead of
	 * the nearest town: home, when it can afford the way from where it stands. Close enough to walk on the same land is free; otherwise
	 * a Scroll of Escape to the nearest town, then the gatekeepers from there, with the fees out of the adena it holds above its reserve.
	 * @param near the nearest town ({@link #townFor})
	 * @return the way home (last = home, fee = the gatekeepers' fees beyond the nearest town, 0 on foot), or null for the nearest town as before
	 */
	static ZoneCatalog.Route homeVisit(ColdBot bot, Town near, Context context)
	{
		final String name = (near == null) ? null : _homeTowns.apply(bot.getId());
		final Town home = (name == null) ? null : context.catalog().town(name);
		if ((home == null) || home.name().equals(near.name()) || !home.hasGrocer())
		{
			return null;
		}
		final Point here = point(bot);
		if (context.catalog().sameLand(here, shopsOf(home)) && (distanceToTown(here, home) <= context.travel().escapeMinDistance()))
		{
			return new ZoneCatalog.Route(home, home, 0L); // close: walks there, as to any town that near (usesEscape says no)
		}
		if (bot.getEscapes() <= 0)
		{
			return null; // far and no scroll: the nearest town, where it buys one
		}
		final ZoneCatalog.Route way = context.catalog().townRoute(home, near);
		if (way == null)
		{
			return null;
		}
		final long fee = freeTeleport(bot, context) ? 0L : way.fee();
		return (fee <= SupplyPlanner.spendable(bot.getAdena(), context.supply().reserveFloor())) ? new ZoneCatalog.Route(way.first(), home, fee) : null;
	}

	static Point point(ColdBot bot)
	{
		return new Point(bot.getX(), bot.getY(), bot.getZ());
	}

	static void moveTo(ColdBot bot, Point point)
	{
		bot.setX(point.x());
		bot.setY(point.y());
		bot.setZ(point.z());
	}
}
