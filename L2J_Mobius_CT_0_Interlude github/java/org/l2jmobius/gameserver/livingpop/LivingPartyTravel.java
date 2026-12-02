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

import java.util.function.BiPredicate;

import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Town;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.ai.Intention;

/**
 * A Living Population bot that joined a party from far away travels to its leader "on the clock": the same time and
 * gatekeeper fees a walk and a teleport would take, but while no real player can see it, it is moved along the route in
 * steps instead of pathfinding across the map. Once it is within sight of the leader (or any real player sees it), it
 * walks for real; close by, the party's own follow takes over. Driven by the party tick (game thread).
 */
public final class LivingPartyTravel implements BiPredicate<Player, Player>
{
	// Within this of the leader the party's own follow takes over.
	static final double ARRIVE_RANGE = 1200.0;
	// Within this of the leader (about out of sight) it stops stepping and walks the rest for real.
	static final double APPEAR_RANGE = 2200.0;
	// Further than this a trip uses a gatekeeper when there is one on the way and it can pay.
	static final double WALK_RANGE = 15000.0;
	// How often an unseen bot is moved along its route.
	private static final long STEP_MS = 3000L;
	// How far a real player sees: inside this, it walks instead of stepping.
	private static final int SEEN_RANGE = 2500;
	// A walk issued for real is aimed this far ahead, so the engine's pathfinding only ever plans a short way.
	private static final double REAL_WALK_STEP = 600.0;
	// How far the floor under a point may be from the height the point was meant at (FPC-488): a slope or a stair, never
	// the surface over a dungeon (more than 800 above the Elven Fortress dungeon, 1300 above the Elven Ruins).
	private static final int FLOOR_SLACK = 300;

	/**
	 * How a bot gets to a point: on foot all the way, or on foot to its town's gatekeeper, a teleport to the town nearest
	 * the point (paid), then on foot.
	 * @param gatekeeper where it takes the teleport, or null for a walk all the way
	 * @param arrival where the teleport lands
	 * @param fee the gatekeeper fee
	 * @param town the town it teleports to
	 * @param seconds the whole trip's time at its walking speed (the teleport itself counted as instant)
	 */
	public record Plan(Point gatekeeper, Point arrival, long fee, String town, long seconds)
	{
		public boolean teleports()
		{
			return gatekeeper != null;
		}
	}

	/**
	 * Plans a trip like a player: walk when it is close or when the gatekeepers do not help, else a gatekeeper teleport
	 * it can afford from the town nearest to it to the town nearest the destination.
	 * @param from where it is
	 * @param to where it goes
	 * @param catalog the towns
	 * @param speed walking speed, units per second
	 * @param adena what it can spend
	 * @param level its level (the gatekeepers teleport low levels for free, as for players, FPC-300)
	 * @return the plan
	 */
	public static Plan plan(Point from, Point to, ZoneCatalog catalog, double speed, long adena, int level)
	{
		return plan(from, to, catalog, speed, adena, false);
	}

	/**
	 * Plans a trip like a player, for a bot that may teleport for free.
	 * @param from where it is
	 * @param to where it goes
	 * @param catalog the towns
	 * @param speed walking speed, units per second
	 * @param adena what it can spend
	 * @param free true when the gatekeepers charge it nothing (its level is at or below the server's MaxFreeTeleportLevel)
	 * @return the plan
	 */
	public static Plan plan(Point from, Point to, ZoneCatalog catalog, double speed, long adena, boolean free)
	{
		final double direct = from.distance(to);
		final double pace = Math.max(1.0, speed);
		final Plan walk = new Plan(null, null, 0L, null, (long) Math.ceil(direct / pace));
		if (catalog == null)
		{
			return walk;
		}
		final Plan inside = teleportInto(from, to, catalog, pace, adena, free);
		if (inside != null)
		{
			return inside;
		}
		if (direct <= WALK_RANGE)
		{
			return walk;
		}
		final Town start = catalog.nearestShoppingTown(from);
		final Town end = catalog.nearestShoppingTown(to);
		if ((start == null) || (end == null) || (start == end) || (start.gatekeeper() == null))
		{
			return walk;
		}
		final long listed = start.feeTo(end.name());
		final long fee = free ? 0L : listed; // free: no charge, but a route must still exist (listed >= 0)
		if ((listed < 0) || (fee > adena))
		{
			return walk;
		}
		final double onFoot = from.distance(start.gatekeeper()) + end.arrival().distance(to);
		if (onFoot >= direct)
		{
			return walk;
		}
		return new Plan(start.gatekeeper(), end.arrival(), fee, end.name(), (long) Math.ceil(onFoot / pace));
	}

	/**
	 * The trip to a leader inside a dungeon that only a gatekeeper's teleport gets into (FPC-488): the Elven Ruins, which
	 * Siff in Talking Island Village sends players into. Walking there led the bot over the sea onto the sea floor above
	 * the ruins, where it could never get in. From the town nearest the bot it teleports to the gatekeeper's town (by the
	 * cheapest chain of gatekeepers when that is another town), then takes the dungeon teleport, paying every fee.
	 * @return the plan, or null when the leader is not in such a dungeon, the bot is already in it, or it cannot pay
	 */
	static Plan teleportInto(Point from, Point to, ZoneCatalog catalog, double pace, long adena, boolean free)
	{
		final ZoneCatalog.Zone zone = catalog.teleportOnlyZoneAt(to);
		if ((zone == null) || zone.teleports().isEmpty())
		{
			return null;
		}
		final ZoneCatalog.Underground under = catalog.undergroundAt(from.x(), from.y());
		final boolean overIt = (under != null) && (from.z() > under.maxZ()); // on the sea floor above the ruins: same island box, not inside
		if (catalog.sameLand(from, to) && !overIt)
		{
			return null; // already inside: it walks to the leader
		}
		final Town start = catalog.nearestShoppingTown(from);
		if ((start == null) || (start.gatekeeper() == null))
		{
			return null;
		}
		Plan best = null;
		for (ZoneCatalog.Teleport teleport : zone.teleports())
		{
			final Long hop = catalog.feesFrom(start).get(teleport.town()); // through other towns' gatekeepers too (most reach Talking Island by Gludin)
			if (hop == null)
			{
				continue; // no gatekeeper route from its town to the dungeon gatekeeper's town
			}
			final long fee = free ? 0L : (hop + teleport.fee());
			if ((fee > adena) || ((best != null) && (fee >= best.fee())))
			{
				continue;
			}
			final double onFoot = from.distance(start.gatekeeper()) + teleport.arrival().distance(to);
			best = new Plan(start.gatekeeper(), teleport.arrival(), fee, zone.ground(), (long) Math.ceil(onFoot / pace));
		}
		return best;
	}

	/**
	 * @param from where it is
	 * @param to where it heads
	 * @param step how far it moves
	 * @return the point {@code step} along the straight line, or {@code to} when that is closer
	 */
	static Point toward(Point from, Point to, double step)
	{
		final double distance = from.distance(to);
		if (distance <= step)
		{
			return to;
		}
		final double t = step / distance;
		return new Point((int) Math.round(from.x() + ((to.x() - from.x()) * t)), (int) Math.round(from.y() + ((to.y() - from.y()) * t)), (int) Math.round(from.z() + ((to.z() - from.z()) * t)));
	}

	private final ZoneCatalog _catalog;
	private final double _speed;
	private final int _freeLevel;
	private Plan _plan;
	private boolean _toGatekeeper;
	private long _lastStepAt;
	private long _lastWalkAt;

	/**
	 * @param catalog the towns and gatekeepers
	 * @param speed walking speed, units per second
	 */
	public LivingPartyTravel(ZoneCatalog catalog, double speed)
	{
		this(catalog, speed, 0);
	}

	/**
	 * @param catalog the towns and gatekeepers
	 * @param speed walking speed, units per second
	 * @param freeTeleportLevel the highest level the gatekeepers teleport for free (0 or less: nobody)
	 */
	public LivingPartyTravel(ZoneCatalog catalog, double speed, int freeTeleportLevel)
	{
		_catalog = catalog;
		_speed = Math.max(1.0, speed);
		_freeLevel = freeTeleportLevel;
	}

	/**
	 * Plans the trip to the leader now (paying nothing yet), for the bot's "omw" line.
	 * @return the plan
	 */
	public Plan start(Player bot, Player leader)
	{
		_plan = plan(point(bot), point(leader), _catalog, _speed, bot.getAdena(), (_freeLevel > 0) && (bot.getLevel() <= _freeLevel));
		_toGatekeeper = _plan.teleports();
		_lastStepAt = LivingClock.now();
		return _plan;
	}

	/**
	 * One party tick for a far member.
	 * @return true while it is still on its way (the party's follow stands aside)
	 */
	@Override
	public boolean test(Player bot, Player leader)
	{
		final long now = LivingClock.now();
		final double distance = bot.calculateDistance2D(leader);
		if (distance <= ARRIVE_RANGE)
		{
			_plan = null; // arrived; a later trip (the leader teleported away) is planned afresh
			_waiting = false; // the leader came to it: from now on it follows and travels as usual
			return false;
		}
		if (_waiting)
		{
			defend(bot); // the leader said they come to it: it stays where it is, fighting only what attacks it
			return true;
		}
		if (_plan == null)
		{
			start(bot, leader);
		}
		if (bot.isSitting())
		{
			bot.standUp();
		}
		if ((distance <= APPEAR_RANGE) || seen(bot))
		{
			walkForReal(bot, _toGatekeeper ? new Location(_plan.gatekeeper().x(), _plan.gatekeeper().y(), _plan.gatekeeper().z()) : leader.getLocation(), now);
			if (_toGatekeeper && (point(bot).distance(_plan.gatekeeper()) <= 150.0))
			{
				takeGatekeeper(bot);
			}
			_lastStepAt = now;
			return true;
		}
		if ((now - _lastStepAt) < STEP_MS)
		{
			return true;
		}
		final double step = (_speed * (now - _lastStepAt)) / 1000.0;
		_lastStepAt = now;
		if (_toGatekeeper)
		{
			final Point next = toward(point(bot), _plan.gatekeeper(), step);
			place(bot, next);
			if (next.equals(_plan.gatekeeper()))
			{
				takeGatekeeper(bot);
			}
			return true;
		}
		// On foot to the leader, wherever the leader is now; stop just out of sight and walk in from there.
		final Point here = point(bot);
		final Point target = point(leader);
		final double left = here.distance(target);
		if (left > (WALK_RANGE * 2))
		{
			_plan = null; // the leader went far away (teleported): plan again, maybe with a gatekeeper
			return true;
		}
		place(bot, toward(here, target, Math.min(step, Math.max(0.0, left - APPEAR_RANGE + 100.0))));
		return true;
	}

	// While it waits for the leader to come to it (FPC-436): it stays put until the leader is close.
	private volatile boolean _waiting;
	// How far it looks for a monster attacking it while it waits.
	private static final int DEFEND_RANGE = 900;

	/**
	 * The leader said they come to the bot (FPC-436): it waits where it is instead of travelling, until the leader is
	 * within {@link #ARRIVE_RANGE}. After that it travels as usual whenever the leader goes far.
	 */
	public void waitForLeader()
	{
		_waiting = true;
	}

	/** @return whether it is still waiting for the leader to come to it */
	public boolean isWaiting()
	{
		return _waiting;
	}

	/** While it waits: fights back a monster that attacks it, so it is not killed standing still. */
	private static void defend(Player bot)
	{
		if (bot.isDead() || bot.isCastingNow() || (bot.getAI().getIntention() == Intention.ATTACK))
		{
			return;
		}
		for (Monster monster : World.getInstance().getVisibleObjectsInRange(bot, Monster.class, DEFEND_RANGE))
		{
			if (!monster.isDead() && (monster.getTarget() == bot) && (Math.abs(monster.getZ() - bot.getZ()) < 800)) // not one on the surface over a dungeon (FPC-488)
			{
				if (bot.isSitting())
				{
					bot.standUp();
				}
				bot.setTarget(monster);
				bot.getAI().setIntention(Intention.ATTACK, monster);
				return;
			}
		}
	}

	/** Pays the gatekeeper and lands at the town nearest the leader; walks the whole way if it cannot pay any more. */
	private void takeGatekeeper(Player bot)
	{
		_toGatekeeper = false;
		if ((_plan.fee() > 0) && !bot.reduceAdena(ItemProcessType.FEE, (int) Math.min(Integer.MAX_VALUE, _plan.fee()), null, false))
		{
			return; // spent its money meanwhile: walks on from here
		}
		land(bot, _plan.arrival());
	}

	private void walkForReal(Player bot, Location target, long now)
	{
		if (bot.isMoving() && ((now - _lastWalkAt) < STEP_MS))
		{
			return;
		}
		_lastWalkAt = now;
		final Point next = toward(point(bot), new Point(target.getX(), target.getY(), target.getZ()), REAL_WALK_STEP);
		final int floor = GeoEngine.getInstance().getHeight(next.x(), next.y(), next.z());
		bot.setRunning();
		// A step point inside rock (a dungeon's wall) has only the surface above as its floor: it walks to the target itself
		// then, which the engine's pathfinding takes around the walls on its own floor (FPC-488).
		bot.getAI().setIntention(Intention.MOVE_TO, onFloor(next, floor) ? new Location(next.x(), next.y(), floor) : target);
	}

	/**
	 * @return whether the floor found under a point is the floor the point was meant on. Over a dungeon under the surface
	 *         (FPC-488) it must be near the point's height, not the surface above the dungeon; anywhere else any floor is.
	 */
	private boolean onFloor(Point at, int floor)
	{
		final ZoneCatalog.Underground under = (_catalog == null) ? null : _catalog.undergroundAt(at.x(), at.y());
		return (under == null) || !under.inBand(at.z()) || (Math.abs(floor - at.z()) <= FLOOR_SLACK);
	}

	/** Lands the bot on a gatekeeper's arrival point. */
	private static void land(Player bot, Point at)
	{
		bot.abortCast();
		bot.teleToLocation(new Location(at.x(), at.y(), GeoEngine.getInstance().getHeight(at.x(), at.y(), at.z())));
		bot.onTeleported();
	}

	/**
	 * Moves the bot along unseen. A point inside a dungeon's rock has only the surface above as its floor (the sea floor
	 * over the Elven Ruins): rather than land up there (FPC-488) it takes the nearest point short of it on its own floor,
	 * or walks for real when there is none. Outside such dungeons the first point is always taken, as before.
	 */
	private void place(Player bot, Point at)
	{
		final Point here = point(bot);
		final double length = here.distance(at);
		for (double share = 1.0; share > 0.0; share -= 0.25)
		{
			final Point stop = toward(here, at, length * share);
			final int floor = GeoEngine.getInstance().getHeight(stop.x(), stop.y(), stop.z());
			if (onFloor(stop, floor))
			{
				bot.abortCast();
				bot.teleToLocation(new Location(stop.x(), stop.y(), floor));
				bot.onTeleported();
				return;
			}
		}
		walkForReal(bot, new Location(at.x(), at.y(), GeoEngine.getInstance().getHeight(at.x(), at.y(), at.z())), LivingClock.now());
	}

	/** @return whether a real player (not a bot) is close enough to see it */
	private static boolean seen(Player bot)
	{
		for (Player player : World.getInstance().getVisibleObjectsInRange(bot, Player.class, SEEN_RANGE))
		{
			if ((player.getClient() != null) && !player.getClient().isDetached() && !player.isBotIgnored())
			{
				return true;
			}
		}
		return false;
	}

	private static Point point(Player player)
	{
		return new Point(player.getX(), player.getY(), player.getZ());
	}
}
