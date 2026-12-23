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

import java.util.List;

/**
 * The pure decisions behind the Phase 3 hot/cold handoff: whether a cold bot should go hot because a real player is near,
 * and whether a hot bot should cool back because no player has been near for long enough. It is deliberately free of any
 * game type so the boundaries (activation radius, hysteresis, the cooldown grace window) are locked down in the standalone
 * test lane, exactly like {@link ColdProgression} and {@link PopulationDirector}. The orchestration that reads player and
 * bot positions and actually spawns or despawns the phantom lives in {@link HotColdHandoff}.
 */
public final class HandoffPolicy
{
	private HandoffPolicy()
	{
	}

	/**
	 * Handoff tuning. Kept here, in the pure layer, so {@link LivingPopulationConfig} can build and expose it without
	 * depending on the game-typed {@link HotColdHandoff} (which the standalone test lane cannot compile).
	 * @param activationRadius how close a real player must be (planar units) for a cold bot to go hot
	 * @param deactivationRadius the wider radius a player must leave before a hot bot may cool (hysteresis)
	 * @param cooldownGraceMs how long no player may be within the deactivation radius before a hot bot cools
	 * @param maxHotBots the ceiling on simultaneously hot bots
	 * @param allHot every bot is hot while any real player is online, wherever it is (the radii are ignored)
	 */
	public record Params(double activationRadius, double deactivationRadius, long cooldownGraceMs, int maxHotBots, boolean allHot)
	{
	}

	/**
	 * Every scan reads a live bot's place back into its row and moves its leg to where it stands. A fishing trip is a stay at a spot by the
	 * water which a live bot first has to walk to, so its leg is left alone (FPC-859).
	 * @param activity the bot's activity
	 * @return whether the leg stays as it was set
	 */
	public static boolean keepsLegWhileLive(String activity)
	{
		return ColdLife.FISHING.equals(activity);
	}

	/**
	 * One roll for a fishing trip per departure from town. A cold bot's departure is its leg's start; a live walker's leg is set again on every
	 * scan, so its start is no mark: it rolled anew on each pass, all the way to its hunting ground (FPC-860). Live, any roll since it was last
	 * seen off the road counts.
	 * @param rolledFor the leg start it was rolled for since it was last off the road, or null for none
	 * @param legStart its leg's start now
	 * @param hot whether it is live
	 * @return whether this departure was rolled already
	 */
	public static boolean fishingRolled(Long rolledFor, long legStart, boolean hot)
	{
		return (rolledFor != null) && (hot || (rolledFor.longValue() == legStart));
	}

	/**
	 * Planar (x/y) distance between two points. The handoff ignores z on purpose: a player and a bot on stacked geodata
	 * layers at the same map spot should still count as together.
	 * @param x1 first x
	 * @param y1 first y
	 * @param x2 second x
	 * @param y2 second y
	 * @return the distance in game units
	 */
	public static double planarDistance(int x1, int y1, int x2, int y2)
	{
		final double dx = (double) x1 - x2;
		final double dy = (double) y1 - y2;
		return Math.sqrt((dx * dx) + (dy * dy));
	}

	/**
	 * @param x the x to measure from
	 * @param y the y to measure from
	 * @param spots the candidate spots
	 * @return the index of the spot nearest (planar) to x/y, the first on a tie, or -1 when there are none
	 */
	public static int nearestSpot(int x, int y, List<ZoneCatalog.Point> spots)
	{
		int best = -1;
		double bestDistance = Double.MAX_VALUE;
		for (int i = 0; i < spots.size(); i++)
		{
			final double distance = planarDistance(x, y, spots.get(i).x(), spots.get(i).y());
			if (distance < bestDistance)
			{
				bestDistance = distance;
				best = i;
			}
		}
		return best;
	}

	/** Activities in which a bot stands in a town, where a TO_TOWN decision means it takes that town's gatekeeper. */
	private static final java.util.Set<String> IN_TOWN_ACTIVITIES = java.util.Set.of(ColdLife.IN_TOWN, ColdLife.AFK, ColdLife.RESTING, ColdLife.CLASS_MASTER, ColdLife.VILLAGE_MASTER, ColdLife.TRAINER, ColdLife.NEWBIE_GUIDE, ColdLife.SIGNS_PRIEST);

	/**
	 * @param before the activity it had before the decision
	 * @param townBefore the town its row was in before it
	 * @param townAfter the town its row is in after it
	 * @return whether a TO_TOWN decision is a paid gatekeeper teleport from the town it stands in to another one (not a scroll or escape cast, not the free ride back
	 *         from the race track, not a bot in the field)
	 */
	public static boolean paidGatekeeperHop(String before, String townBefore, String townAfter)
	{
		return (before != null) && IN_TOWN_ACTIVITIES.contains(before) && (townBefore != null) && !townBefore.equals(townAfter);
	}

	/**
	 * @param x the x to measure from
	 * @param y the y to measure from
	 * @param spots the candidate spots
	 * @param tried the spots already tried
	 * @param maxDistance the farthest (planar) a spot may be
	 * @param reachable whether a spot is on the bot's own land
	 * @return the spot nearest (planar) to x/y that is not among those tried, within reach, or null when none is left
	 */
	public static ZoneCatalog.Point nearestUntried(int x, int y, List<ZoneCatalog.Point> spots, java.util.Collection<ZoneCatalog.Point> tried, double maxDistance, java.util.function.Predicate<ZoneCatalog.Point> reachable)
	{
		final List<ZoneCatalog.Point> left = new java.util.ArrayList<>();
		for (ZoneCatalog.Point spot : spots)
		{
			if (!tried.contains(spot) && (planarDistance(x, y, spot.x(), spot.y()) <= maxDistance) && reachable.test(spot))
			{
				left.add(spot);
			}
		}
		final int index = nearestSpot(x, y, left);
		return (index < 0) ? null : left.get(index);
	}

	/**
	 * @param huntGoal the plan chose to go on hunting
	 * @param offTrip its off-hours send it to town
	 * @param emergency an emergency trip is asked
	 * @param olympiadPick it was picked for the Olympiad: its next plan is a town visit to the manager
	 * @return whether the plan leaves it hunting (no town visit planned)
	 */
	public static boolean huntsOn(boolean huntGoal, boolean offTrip, boolean emergency, boolean olympiadPick)
	{
		return huntGoal && !offTrip && !emergency && !olympiadPick;
	}

	/** What the stuck watchdog does to a hot bot that has not moved for its threshold. */
	public enum StuckAction
	{
		NONE,
		HOP,
		ESCAPE,
		/** Hot hunting 2.0 (FPC-735): a longer path search, else a walk back to where it last moved freely. */
		RECOVER
	}

	/**
	 * The stuck watchdog's ladder: the first time a bot passes the threshold it is hopped forward, and if it is still stuck one
	 * more threshold later it goes to town. The caller sets its stage to 1 after a hop and back to 0 after the escape (or when
	 * the bot moves on its own).
	 * @param stage 0 before any hop, 1 after a hop
	 * @param stuckMs how long it has been stuck since the last action
	 * @param thresholdMs the watchdog's threshold
	 * @return the action to take now
	 */
	public static StuckAction stuckAction(int stage, long stuckMs, long thresholdMs)
	{
		if ((thresholdMs <= 0) || (stuckMs < thresholdMs))
		{
			return StuckAction.NONE;
		}
		return (stage <= 0) ? StuckAction.HOP : StuckAction.ESCAPE;
	}

	/** Hot hunting 2.0 (FPC-735): how often the watchdog tries a longer search or a walk back on one walk before it hops or escapes. */
	public static final int STUCK_RECOVERIES = 2;

	/**
	 * The stuck watchdog's next action under hot hunting 2.0 (FPC-735): first {@link StuckAction#RECOVER} (a longer path search, else a
	 * walk back to where it last moved freely), up to {@link #STUCK_RECOVERIES} times on one walk; then {@link StuckAction#HOP} (which
	 * hops only out of every player's sight and otherwise escapes); still stuck after the hop, {@link StuckAction#ESCAPE}.
	 * @param stage 0 before any action, 1 after a recovery, 2 after a hop
	 * @param stuckMs how long it has been stuck since the last action
	 * @param thresholdMs the watchdog's threshold
	 * @param recoveries how often it was already recovered on this walk
	 * @return the action to take now
	 */
	public static StuckAction stuckActionV2(int stage, long stuckMs, long thresholdMs, int recoveries)
	{
		if ((thresholdMs <= 0) || (stuckMs < thresholdMs))
		{
			return StuckAction.NONE;
		}
		if ((stage <= 0) && (recoveries < STUCK_RECOVERIES))
		{
			return StuckAction.RECOVER;
		}
		return (stage <= 1) ? StuckAction.HOP : StuckAction.ESCAPE;
	}

	/**
	 * Whether a cold bot should be materialized. True when a real player is within the activation radius of the bot.
	 * @param nearestPlayerDistance the distance to the nearest real player, or a negative value when none are online
	 * @param activationRadius the radius within which a player triggers activation
	 * @return true to go hot
	 */
	public static boolean shouldActivate(double nearestPlayerDistance, double activationRadius)
	{
		return (nearestPlayerDistance >= 0.0) && (nearestPlayerDistance <= activationRadius);
	}

	/**
	 * Whether a hot bot is still being watched. True while a real player is within the (wider) deactivation radius, which
	 * refreshes the "last near" stamp so the cooldown grace never starts. The gap between this and
	 * {@link #shouldActivate(double, double)} is the hysteresis that stops spawn/despawn thrash at the edge.
	 * @param nearestPlayerDistance the distance to the nearest real player, or a negative value when none are online
	 * @param deactivationRadius the radius a player must leave before the cooldown grace can begin
	 * @return true while still watched
	 */
	public static boolean isStillWatched(double nearestPlayerDistance, double deactivationRadius)
	{
		return (nearestPlayerDistance >= 0.0) && (nearestPlayerDistance <= deactivationRadius);
	}

	/**
	 * Whether a hot bot should cool back to cold: no real player has been within the deactivation radius for at least the
	 * grace window.
	 * @param lastNearAt the epoch-ms stamp of the last time a player was within the deactivation radius
	 * @param now the current epoch-ms time
	 * @param graceMs the grace window in milliseconds
	 * @return true to cool back
	 */
	public static boolean shouldCool(long lastNearAt, long now, long graceMs)
	{
		return (now - lastNearAt) >= graceMs;
	}

	/**
	 * @param bornAt the moment the bot went hot (epoch ms), the same value its "last near" time starts from
	 * @param graceMs how long it keeps hunting before it may plan a trip
	 * @return the time from which it may plan a trip
	 */
	public static long planAfter(long bornAt, long graceMs)
	{
		return bornAt + graceMs;
	}
}
