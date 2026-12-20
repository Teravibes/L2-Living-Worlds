/*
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

import java.util.HashMap;
import java.util.Map;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;

/**
 * Hot hunting 2.0 phase 3 (FPC-737): the talk spots in front of each town NPC are held one bot each, so bots at a busy counter stand
 * side by side instead of two on one spot. A bot takes the free spot nearest its own preferred one and holds it while it renews it
 * (each step at the NPC); it lets go when it moves on, and a hold not renewed for {@link #HOLD_MS} (a bot that went cold or left
 * town) is free again. Pure: no game state; thread safe.
 */
public final class CounterSpots
{
	/** A hold not renewed for this long (wall clock) is free again. */
	public static final long HOLD_MS = 60_000L;

	private static final class Holds
	{
		final long[] owners;
		final long[] until;

		Holds(int size)
		{
			owners = new long[size];
			until = new long[size];
		}
	}

	private final Map<Point, Holds> _holds = new HashMap<>();

	/**
	 * Takes (or renews) a talk spot at a stop for a bot.
	 * @param stop the NPC's stop
	 * @param spots how many talk spots the stop has
	 * @param botId the bot
	 * @param seed the bot's own seed (picks the spot it prefers)
	 * @param now the wall clock in ms
	 * @return the spot's index, or -1 when every spot is held by others
	 */
	public synchronized int reserve(Point stop, int spots, long botId, long seed, long now)
	{
		if (spots <= 0)
		{
			return -1;
		}
		Holds holds = _holds.get(stop);
		if ((holds == null) || (holds.owners.length != spots))
		{
			holds = new Holds(spots);
			_holds.put(stop, holds);
		}
		for (int i = 0; i < spots; i++)
		{
			if ((holds.owners[i] == botId) && (holds.until[i] >= now))
			{
				holds.until[i] = now + HOLD_MS;
				return i;
			}
		}
		final int start = (int) Math.floorMod(seed, (long) spots);
		for (int step = 0; step < spots; step++)
		{
			final int i = (start + step) % spots;
			if ((holds.owners[i] == 0L) || (holds.until[i] < now) || (holds.owners[i] == botId))
			{
				holds.owners[i] = botId;
				holds.until[i] = now + HOLD_MS;
				return i;
			}
		}
		return -1;
	}

	/**
	 * Lets go of a bot's talk spot at a stop.
	 * @param stop the stop
	 * @param botId the bot
	 */
	public synchronized void release(Point stop, long botId)
	{
		final Holds holds = (stop == null) ? null : _holds.get(stop);
		if (holds == null)
		{
			return;
		}
		for (int i = 0; i < holds.owners.length; i++)
		{
			if (holds.owners[i] == botId)
			{
				holds.owners[i] = 0L;
				holds.until[i] = 0L;
			}
		}
	}

	/**
	 * @param stop the stop
	 * @param now the wall clock in ms
	 * @return how many of its spots are held now
	 */
	public synchronized int held(Point stop, long now)
	{
		final Holds holds = _holds.get(stop);
		int count = 0;
		if (holds != null)
		{
			for (int i = 0; i < holds.owners.length; i++)
			{
				if ((holds.owners[i] != 0L) && (holds.until[i] >= now))
				{
					count++;
				}
			}
		}
		return count;
	}
}
