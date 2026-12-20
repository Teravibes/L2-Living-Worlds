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

import java.util.List;

import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.geoengine.pathfinding.GeoLocation;
import org.l2jmobius.gameserver.geoengine.pathfinding.PathFinding;
import org.l2jmobius.gameserver.livingpop.HotColdHandoff.*;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;

/** How a hot living bot walks in the field: routes, straight walks, engine paths and dungeon floors. Bodies moved unchanged from {@link HotColdHandoff}; state stays in the handoff. */
final class LivingMovement
{
	private final HotColdHandoff _mgr;

	LivingMovement(HotColdHandoff owner)
	{
		_mgr = owner;
	}

	/**
	 * Keeps the live character walking toward a target the way a player would: along a route planned around water and
	 * over bridges ({@link LivingRoute}), one stretch at a time, the engine's pathfinding handling each short stretch. A
	 * long walk is planned in pieces. Where there is no terrain data to plan on, the old walk is used: a target close
	 * enough is walked to directly, a far one one waypoint at a time on the straight heading or headings to either side. A
	 * walk that stops gaining ground is planned again, and if it stays stuck the character is placed at its next waypoint
	 * (never in water) and carries on.
	 * @param arriveRange how close counts as there
	 * @return whether it has arrived
	 */
	boolean walkToward(HotEntry entry, Player player, Point target, long now, double arriveRange)
	{
		return walkToward(entry, player, target, now, arriveRange, true);
	}

	/**
	 * As {@link #walkToward(HotEntry, Player, Point, long, double)}.
	 * @param mayHop whether a walk that stays stuck may place the character ahead (never inside a town walk)
	 */
	boolean walkToward(HotEntry entry, Player player, Point target, long now, double arriveRange, boolean mayHop)
	{
		final double distance = HandoffPolicy.planarDistance(player.getX(), player.getY(), target.x(), target.y());
		if (distance <= arriveRange)
		{
			final ZoneCatalog.Underground below = overDungeonTarget(player, target);
			if (below != null)
			{
				// Right over a point in a dungeon under the surface (FPC-488): on the land or the sea floor above it, not in
				// it. Walking on would not get it down, and it hunted up there before: it is put on the target's floor.
				PhantomManager.getInstance().livingTeleport(player, target.x(), target.y(), target.z());
			}
			clearRoute(entry);
			return true;
		}
		if (!target.equals(entry._routeTarget))
		{
			clearRoute(entry);
			entry._routeTarget = target;
			resetProgress(entry, now);
		}
		if (PhantomManager.isLivingUnderAttack(player))
		{
			resetProgress(entry, now); // held up by a fight, not by the terrain: never hop it away mid-fight
			entry._route = null; // a fight moves it off its route: plan again from where it ends
			return false;
		}
		final GeoTerrain terrain = new GeoTerrain(player.getInstanceId());
		final boolean v2 = HotFightRules.settings().v2();
		if ((entry._route == null) && !entry._routeFailed && v2 && !entry._wayRefused)
		{
			// V2 (FPC-734): a walking way worked out ahead on the geodata, from the bot's own spot on it to near the target.
			final List<Point> way = _mgr._townWays.wayFor(new Point(player.getX(), player.getY(), player.getZ()), target);
			if (way != null)
			{
				entry._route = way;
				entry._onWay = true;
				entry._routeIndex = 0;
				resetProgress(entry, now);
			}
		}
		if ((entry._route == null) && !entry._routeFailed)
		{
			entry._onWay = false;
			entry._route = LivingRoute.plan(terrain, new Point(player.getX(), player.getY(), player.getZ()), target);
			// A partial plan (its coarse grid found no way through, as through a shop's narrow door) ends by the wall nearest
			// the target, and the bot walked along the outside wall before it turned back to the door. When the engine's own
			// pathfinding reaches the target from here, it walks with that instead (FPC-347).
			if ((entry._route != null) && !entry._route.isEmpty() && !target.equals(entry._route.getLast()) && (distance <= DIRECT_WALK_RANGE) && enginePath(player, target))
			{
				entry._route = null;
			}
			entry._routeIndex = 0;
			entry._routeFailed = entry._route == null;
			resetProgress(entry, now);
		}
		if (entry._route != null)
		{
			return followRoute(entry, player, terrain, now, mayHop);
		}
		return walkStraight(entry, player, target, distance, terrain, now, mayHop);
	}

	/** One tick along the planned route. */
	private boolean followRoute(HotEntry entry, Player player, GeoTerrain terrain, long now, boolean mayHop)
	{
		final PhantomManager phantoms = PhantomManager.getInstance();
		Point next = entry._route.get(entry._routeIndex);
		double toNext = HandoffPolicy.planarDistance(player.getX(), player.getY(), next.x(), next.y());
		boolean advanced = false;
		while ((toNext <= ROUTE_POINT_RANGE) && (entry._routeIndex < (entry._route.size() - 1)))
		{
			entry._routeIndex++;
			next = entry._route.get(entry._routeIndex);
			toNext = HandoffPolicy.planarDistance(player.getX(), player.getY(), next.x(), next.y());
			advanced = true;
		}
		if (toNext <= ROUTE_POINT_RANGE)
		{
			if (entry._onWay)
			{
				entry._onWay = false;
				entry._wayRefused = true; // V2: the way's end: the last stretch to the target is its own plan
			}
			entry._route = null; // the end of a partial plan: plan the rest from here on the next tick
			resetProgress(entry, now);
			return false;
		}
		if (advanced)
		{
			resetProgress(entry, now);
			entry._lastGood = new Point(player.getX(), player.getY(), player.getZ()); // a waypoint reached: it walks freely here
		}
		else if (toNext < (entry._bestDistance - 50.0))
		{
			entry._bestDistance = toNext;
			entry._progressAt = now;
		}
		if ((now - entry._progressAt) > STUCK_MS)
		{
			if (entry._onWay)
			{
				// V2: the way does not go on from here for this bot (a closed door, a monster in a narrow pass): its own plan from here on.
				entry._wayRefused = true;
				entry._onWay = false;
				entry._route = null;
				resetProgress(entry, now);
				return false;
			}
			if (!entry._replanned)
			{
				entry._replanned = true; // first plan again from where it stands
				entry._route = null;
			}
			else
			{
				entry._replanned = false;
				if (mayHop && !hiddenHopBlocked(player) && !terrain.water(next.x(), next.y(), next.z()) && !upWall(player, terrain, next.x(), next.y(), next.z()))
				{
					phantoms.livingTeleport(player, next.x(), next.y(), next.z());
				}
				entry._route = null;
			}
			resetProgress(entry, now);
			return false;
		}
		if (player.isMoving() && !advanced)
		{
			return false;
		}
		if (upWall(player, terrain, next.x(), next.y(), next.z()) || !phantoms.livingMoveTo(player, next.x(), next.y(), next.z()))
		{
			entry._route = null; // the stretch cannot be walked after all (a door, a moved obstacle): plan again
			if (entry._onWay)
			{
				entry._wayRefused = true; // V2: on its own plan from here
				entry._onWay = false;
			}
		}
		return false;
	}

	/** The walk used where there is no terrain data to plan a route on. */
	private boolean walkStraight(HotEntry entry, Player player, Point target, double distance, GeoTerrain terrain, long now, boolean mayHop)
	{
		if (distance < (entry._bestDistance - 50.0))
		{
			entry._bestDistance = distance;
			entry._progressAt = now;
		}
		if ((now - entry._progressAt) > STUCK_MS)
		{
			final Point hop = waypoint(player, target, distance, WAYPOINT_STEP, 0.0);
			if (mayHop && !hiddenHopBlocked(player) && !terrain.water(hop.x(), hop.y(), terrain.height(hop.x(), hop.y(), hop.z())) && !upWall(player, terrain, hop.x(), hop.y(), hop.z()))
			{
				PhantomManager.getInstance().livingTeleport(player, hop.x(), hop.y(), hop.z());
			}
			entry._routeFailed = false; // try planning again from the new spot
			resetProgress(entry, now);
			return false;
		}
		if (player.isMoving())
		{
			return false;
		}
		final PhantomManager phantoms = PhantomManager.getInstance();
		if ((distance <= DIRECT_WALK_RANGE) && !upWall(player, terrain, target.x(), target.y(), target.z()) && phantoms.livingMoveTo(player, target.x(), target.y(), target.z()))
		{
			return false;
		}
		for (double step : WAYPOINT_STEPS)
		{
			for (double turn : WAYPOINT_TURNS)
			{
				final Point hop = waypoint(player, target, distance, step, turn);
				if (!upWall(player, terrain, hop.x(), hop.y(), hop.z()) && phantoms.livingMoveTo(player, hop.x(), hop.y(), hop.z()))
				{
					return false;
				}
			}
		}
		return false; // nothing reachable this tick; the stuck fallback takes over if it stays that way
	}

	/**
	 * @return the dungeon under the surface (FPC-488) the target lies in while the character stands above its floors, or
	 *         null when they are on the same level (or the target is not in such a dungeon)
	 */
	private ZoneCatalog.Underground overDungeonTarget(Player player, Point target)
	{
		final ColdLife.Context life = _mgr._life;
		final ZoneCatalog.Underground underground = (life == null) ? null : life.catalog().undergroundAt(target.x(), target.y());
		return ((underground != null) && underground.inBand(target.z()) && (player.getZ() > underground.maxZ())) ? underground : null;
	}

	/**
	 * Puts a hunting bot that ended up above its dungeon (FPC-488) back down at the zone's spot nearest to it: on the sea
	 * floor over the Elven Ruins, or the land over the Elven Fortress dungeon, where it was dragged by a chase or clipped
	 * into a wall. Its hunt starts again from there.
	 * @return whether it was put back
	 */
	boolean backIntoDungeon(Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		final ZoneCatalog.Zone zone = life.catalog().zone(bot.getZone());
		final ZoneCatalog.Underground underground = life.catalog().undergroundOf(zone);
		if ((underground == null) || !underground.covers(player.getX(), player.getY()) || (player.getZ() <= underground.maxZ()) || player.isCastingNow())
		{
			return false;
		}
		final Point here = new Point(player.getX(), player.getY(), player.getZ());
		Point best = null;
		for (Point spot : zone.spots())
		{
			if (underground.holds(spot) && ((best == null) || (spot.distance(here) < best.distance(here))))
			{
				best = spot;
			}
		}
		if (best == null)
		{
			return false;
		}
		final PhantomManager phantoms = PhantomManager.getInstance();
		phantoms.setLivingIdle(player, true); // drops its target and stops the hunt, so nothing drags it back up
		phantoms.livingTeleport(player, best.x(), best.y(), best.z());
		phantoms.setLivingIdle(player, false); // hunts again, around the spot
		bot.getDecisions().add(now, null, "Back down into " + underground.name() + ": it stood above the dungeon at " + here.z());
		return true;
	}

	/**
	 * The stuck watchdog's hop: places a stuck bot one waypoint ahead along its route, toward its walk target or leg target, or (a hunter)
	 * toward the nearest spot of its zone. Never into water, up a wall, to a spot it could not walk to, or inside a town walk. Game thread, under the bot's lock.
	 * @return whether it was moved
	 */
	/** The most a hop's ground may differ from both the bot's height and its aim's: one floor. */
	private static final int STUCK_HOP_FLOOR = 800;
	/** How far the stuck hop puts a bot: a short step, so a player watching sees a nudge and not a jump. */
	private static final double STUCK_HOP_STEP = 300.0;

	boolean stuckHop(HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		if ((entry._townWalkTarget != null) || (life == null))
		{
			return false; // a town walk is never hopped
		}
		final Point aim = stuckAim(entry, player, bot, life);
		if (aim == null)
		{
			return false;
		}
		final double distance = HandoffPolicy.planarDistance(player.getX(), player.getY(), aim.x(), aim.y());
		if (distance < 1.0)
		{
			return false;
		}
		final GeoTerrain terrain = new GeoTerrain(player.getInstanceId());
		for (double turn : WAYPOINT_TURNS)
		{
			final Point guess = waypoint(player, aim, distance, STUCK_HOP_STEP, turn);
			if (!terrain.known(guess.x(), guess.y()))
			{
				continue; // no geodata there: its height is a guess
			}
			final int ground = terrain.height(guess.x(), guess.y(), guess.z()); // the ground at that spot, not the line between the two heights
			if ((Math.abs(ground - player.getZ()) > STUCK_HOP_FLOOR) && (Math.abs(ground - aim.z()) > STUCK_HOP_FLOOR))
			{
				continue; // another floor than the bot's and the aim's
			}
			final Point hop = new Point(guess.x(), guess.y(), ground);
			if (!terrain.water(hop.x(), hop.y(), hop.z()) && !upWall(player, terrain, hop.x(), hop.y(), hop.z()) && terrain.canWalk(player.getX(), player.getY(), player.getZ(), hop.x(), hop.y(), hop.z())) // a spot it could walk to: never through a wall, a gate or over a cliff
			{
				PhantomManager.getInstance().livingTeleport(player, hop.x(), hop.y(), hop.z());
				clearRoute(entry); // plans again from where it landed
				resetProgress(entry, now);
				return true;
			}
		}
		return false;
	}

	/** The node budget of the stuck watchdog's longer search (FPC-735): twelve times a walk's own plan. */
	private static final int RECOVER_NODES = LivingRoute.MAX_NODES * 12;
	/** A longer search must end at least this much closer to the aim than the bot stands to be walked. */
	private static final double RECOVER_GAIN = 300.0;
	/** A last good point closer than this is where it stands: no walk back. */
	private static final double RECOVER_BACK_MIN = 150.0;

	/**
	 * Hot hunting 2.0 (FPC-735), the stuck watchdog's first step: a longer path search toward what it walks to; when that finds no way
	 * on, a walk back to where it last walked or fought freely, from where its walk is planned again. No hop: the bot stays where a
	 * player sees it walking. Game thread, under the bot's lock.
	 * @return what it did, for its decision log
	 */
	String recoverStuck(HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		if (life == null)
		{
			return "nothing to do yet";
		}
		final Point here = new Point(player.getX(), player.getY(), player.getZ());
		final Point aim = (entry._routeTarget != null) ? entry._routeTarget : stuckAim(entry, player, bot, life);
		final GeoTerrain terrain = new GeoTerrain(player.getInstanceId());
		if ((aim != null) && (entry._routeTarget != null))
		{
			final List<Point> route = LivingRoute.plan(terrain, here, aim, RECOVER_NODES);
			final double left = HandoffPolicy.planarDistance(here.x(), here.y(), aim.x(), aim.y());
			if ((route != null) && !route.isEmpty() && (HandoffPolicy.planarDistance(route.getLast().x(), route.getLast().y(), aim.x(), aim.y()) < (left - RECOVER_GAIN)))
			{
				entry._route = route; // walked by walkToward on its next step; the target stays the same
				entry._routeIndex = 0;
				entry._onWay = false;
				entry._wayRefused = true;
				entry._replanned = false;
				resetProgress(entry, now);
				return "searched further and found a way on (" + route.size() + " points)";
			}
		}
		final Point back = entry._lastGood;
		if ((back != null) && (HandoffPolicy.planarDistance(here.x(), here.y(), back.x(), back.y()) >= RECOVER_BACK_MIN))
		{
			if (entry._routeTarget != null)
			{
				entry._route = new java.util.ArrayList<>(List.of(back)); // then plans its walk again from there
				entry._routeIndex = 0;
				entry._onWay = false;
				entry._wayRefused = true;
				entry._replanned = false;
				resetProgress(entry, now);
			}
			else
			{
				PhantomManager.getInstance().livingMoveTo(player, back.x(), back.y(), back.z()); // a hunter: its hunt goes on from there
			}
			return "walks back to where it last moved freely (" + back.x() + "," + back.y() + "," + back.z() + ")";
		}
		return "found no way on and has no place to walk back to";
	}

	/** @return whether hot hunting 2.0 keeps a walk's own hop from the character: a player is near enough to see it (FPC-735) */
	private static boolean hiddenHopBlocked(Player player)
	{
		return HotFightRules.settings().v2() && realPlayerWithin(player, STUCK_SEEN_RANGE);
	}

	/** @return whether a real player (not a bot) is within the range of the character */
	static boolean realPlayerWithin(Player player, int range)
	{
		final PhantomManager phantoms = PhantomManager.getInstance();
		for (Player other : World.getInstance().getVisibleObjectsInRange(player, Player.class, range))
		{
			if (phantoms.isRealPlayer(other))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * @return what a stuck bot heads for: the next point of its route, its walk target, its leg's end, or (a hunter) the nearest spot of its
	 *         zone; null when none
	 */
	private static Point stuckAim(HotEntry entry, Player player, ColdBot bot, ColdLife.Context life)
	{
		Point aim = null;
		if ((entry._route != null) && (entry._routeIndex < entry._route.size()))
		{
			aim = entry._route.get(entry._routeIndex);
		}
		else if (entry._routeTarget != null)
		{
			aim = entry._routeTarget;
		}
		else if ((bot.getLeg() != null) && (bot.getLeg().to() != null))
		{
			aim = bot.getLeg().to();
		}
		else if (ColdLife.isHunting(bot.getActivity()))
		{
			final ZoneCatalog.Zone zone = life.catalog().zone(bot.getZone());
			if (zone != null)
			{
				final Point here = new Point(player.getX(), player.getY(), player.getZ());
				for (Point spot : zone.spots())
				{
					if ((aim == null) || (spot.distance(here) < aim.distance(here)))
					{
						aim = spot;
					}
				}
			}
		}
		return aim;
	}

	/** @return whether the engine's pathfinding has a way from the character to the target (or it can walk there straight) */
	private static boolean enginePath(Player player, Point target)
	{
		final int z = GeoEngine.getInstance().getHeight(target.x(), target.y(), target.z());
		if (GeoEngine.getInstance().canMoveToTarget(player.getX(), player.getY(), player.getZ(), target.x(), target.y(), z, player.getInstanceId()))
		{
			return true;
		}
		final List<GeoLocation> path = PathFinding.getInstance().findPath(player.getX(), player.getY(), player.getZ(), target.x(), target.y(), z, player.getInstanceId(), true);
		return (path != null) && (path.size() >= 2);
	}

	static void clearRoute(HotEntry entry)
	{
		entry._route = null;
		entry._routeIndex = 0;
		entry._routeTarget = null;
		entry._routeFailed = false;
		entry._replanned = false;
		entry._onWay = false;
		entry._wayRefused = false;
	}

	/** A point {@code step} units from the character, on the heading to the target turned by {@code turn} radians. */
	static Point waypoint(Player player, Point target, double distance, double step, double turn)
	{
		final double length = Math.min(step, distance);
		final double heading = Math.atan2(target.y() - player.getY(), target.x() - player.getX()) + turn;
		final double t = length / Math.max(1.0, distance);
		return new Point((int) Math.round(player.getX() + (Math.cos(heading) * length)), (int) Math.round(player.getY() + (Math.sin(heading) * length)), (int) Math.round(player.getZ() + ((target.z() - player.getZ()) * t)));
	}

	static void resetProgress(HotEntry entry, long now)
	{
		entry._bestDistance = Double.MAX_VALUE;
		entry._progressAt = now;
	}
}
