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
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.random.RandomGenerator;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Town;

/**
 * The stops of one town visit by a live bot: most visits include the grocer, and most one or two more of the town's
 * shops, class masters or trainers near it or the gatekeeper, all in a random order, with the gatekeeper last. Every visit has at least one
 * stop before the gatekeeper when the town has any. Bots that come into town together then head for different NPCs along
 * different streets instead of all crowding the grocer. Only the walk changes: what a bot buys and sells is settled at
 * the end of the visit wherever it walked. Pure.
 */
public final class TownErrands
{
	/** Of every 100 visits this many go to the grocer. */
	public static final int GROCER_PERCENT = 60;
	/**
	 * Other stops are chosen among the town's NPCs this close to its grocer or its gatekeeper. Talking Island's grocer
	 * stands at the north edge of the village, 3600 from the weapon shop and 4000 from the warehouse, so a range around the
	 * grocer alone left one trader next door, and every bot walked grocer to gatekeeper in one convoy.
	 */
	public static final double EXTRA_RANGE = 3500.0;
	/** Of every 100 visits: this many have no other stop, up to {@link #TWO_EXTRAS_FROM} have one, and the rest have two. */
	public static final int NO_EXTRA_PERCENT = 25;
	public static final int TWO_EXTRAS_FROM = 70;

	private TownErrands()
	{
	}

	/**
	 * @param town the town
	 * @param random the dice
	 * @return the NPC positions to visit in order: the grocer (on {@link #GROCER_PERCENT} of visits) and the other stops
	 *         shuffled, then the gatekeeper; empty when the town has none of them
	 */
	public static List<Point> plan(Town town, RandomGenerator random)
	{
		if (town == null)
		{
			return List.of();
		}
		final List<Point> stops = new ArrayList<>();
		final List<Point> pool = extras(town);
		// The grocer is skipped on some visits, but never when there is nothing else to look in.
		if ((town.grocer() != null) && (pool.isEmpty() || (random.nextInt(100) < GROCER_PERCENT)))
		{
			stops.add(town.grocer());
		}
		final int roll = random.nextInt(100);
		int count = Math.min(pool.size(), Math.max(stops.isEmpty() ? 1 : 0, (roll < NO_EXTRA_PERCENT) ? 0 : (roll < TWO_EXTRAS_FROM) ? 1 : 2));
		while (count-- > 0)
		{
			stops.add(pool.remove(random.nextInt(pool.size())));
		}
		Collections.shuffle(stops, random);
		if (town.gatekeeper() != null)
		{
			stops.add(town.gatekeeper());
		}
		return Collections.unmodifiableList(stops);
	}

	/**
	 * The stops of a visit whose purchases are known: the shops it buys from first (whatever order), at most one random extra stop to browse, then the
	 * gatekeeper. A visit that buys nothing it knows of is {@link #plan(Town, RandomGenerator)}.
	 * @param town the town
	 * @param buys the shop points it buys from this visit (a point the town's gatekeeper stands at is left to the last stop)
	 * @param random the dice
	 * @return the NPC positions to visit in order
	 */
	public static List<Point> plan(Town town, List<Point> buys, RandomGenerator random)
	{
		if ((town == null) || buys.isEmpty())
		{
			return plan(town, random);
		}
		final List<Point> stops = new ArrayList<>(new LinkedHashSet<>(buys));
		stops.remove(town.gatekeeper());
		final List<Point> pool = extras(town);
		pool.removeAll(stops);
		if (!pool.isEmpty() && (random.nextInt(100) >= NO_EXTRA_PERCENT))
		{
			stops.add(pool.remove(random.nextInt(pool.size())));
		}
		Collections.shuffle(stops, random);
		if (town.gatekeeper() != null)
		{
			stops.add(town.gatekeeper());
		}
		return Collections.unmodifiableList(stops);
	}

	/**
	 * @param town the town
	 * @param spawns the spawns of one kind of NPC
	 * @return the spawn nearest the town's gatekeeper (or its grocer) within {@link #EXTRA_RANGE} of it, or null when none stands that near
	 */
	public static Point managerNear(Town town, List<Point> spawns)
	{
		final Point anchor = (town == null) ? null : ((town.gatekeeper() != null) ? town.gatekeeper() : town.grocer());
		Point best = null;
		for (Point spawn : spawns)
		{
			if ((anchor != null) && (spawn.distance(anchor) <= EXTRA_RANGE) && ((best == null) || (spawn.distance(anchor) < best.distance(anchor))))
			{
				best = spawn;
			}
		}
		return best;
	}

	/** @return the stops with one more before the gatekeeper (at the end when the last stop is not the gatekeeper), unchanged when it is already among them */
	public static List<Point> withStop(List<Point> stops, Point stop, Point gatekeeper)
	{
		if (stops.contains(stop))
		{
			return stops;
		}
		final List<Point> out = new ArrayList<>(stops);
		out.add(((gatekeeper != null) && !out.isEmpty() && out.get(out.size() - 1).equals(gatekeeper)) ? (out.size() - 1) : out.size(), stop);
		return Collections.unmodifiableList(out);
	}

	/** @return the town's shops, class masters and trainers near its grocer or gatekeeper, each once, without those two */
	public static List<Point> extras(Town town)
	{
		if ((town.grocer() == null) && (town.gatekeeper() == null))
		{
			return new ArrayList<>();
		}
		final Set<Point> all = new LinkedHashSet<>(town.shops());
		all.addAll(town.masters().values());
		all.addAll(town.trainers().values());
		all.remove(town.grocer());
		all.remove(town.gatekeeper());
		final List<Point> near = new ArrayList<>();
		for (Point point : all)
		{
			if (((town.grocer() != null) && (point.distance(town.grocer()) <= EXTRA_RANGE)) || ((town.gatekeeper() != null) && (point.distance(town.gatekeeper()) <= EXTRA_RANGE)))
			{
				near.add(point);
			}
		}
		return near;
	}
}
