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
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * Bot stalls (FPC-593): which living bots get a store figure in a town, titled [Offline], selling their own goods there or
 * buying for their open buy orders while they hunt. Each town has its caps; the bots with the most goods get most spots and a
 * share goes to others by chance, and a standing stall keeps its spot until the next rotation. Pure: no game types, so the
 * standalone tests cover it.
 */
public final class BotStalls
{
	/**
	 * A town's caps.
	 * @param sell SELL stalls of bots
	 * @param buy BUY stalls of bots (their buy orders)
	 * @param trader stalls that sell the town trader's stock
	 */
	public record Cap(int sell, int buy, int trader)
	{
	}

	/**
	 * A bot that could stand a stall.
	 * @param town the town
	 * @param bot the bot
	 * @param buy a BUY stall (its buy orders), else a SELL stall (its goods)
	 * @param value what its stall would hold or pay, in adena
	 */
	public record Candidate(String town, long bot, boolean buy, long value)
	{
		/** @return its stall's key */
		public Key key()
		{
			return new Key(town, bot, buy);
		}
	}

	/** A stall: a bot's SELL or BUY stall in a town. */
	public record Key(String town, long bot, boolean buy)
	{
	}

	/** The caps when a town is not named and there is no "*" entry. */
	public static final Cap NONE = new Cap(0, 0, 0);

	private BotStalls()
	{
	}

	/**
	 * Reads "Giran:80:40:30, Gludio:15:8:6, *:10:5:3" (town:sell:buy:trader, "*" for every other town). Bad entries are skipped.
	 * @param text the setting
	 * @return town name (lower case) to its caps
	 */
	public static Map<String, Cap> parseCaps(String text)
	{
		final Map<String, Cap> caps = new HashMap<>();
		if (text == null)
		{
			return caps;
		}
		for (String entry : text.split(","))
		{
			final String[] part = entry.trim().split(":");
			if (part.length != 4)
			{
				continue;
			}
			try
			{
				caps.put(part[0].trim().toLowerCase(Locale.ROOT), new Cap(Math.max(0, Integer.parseInt(part[1].trim())), Math.max(0, Integer.parseInt(part[2].trim())), Math.max(0, Integer.parseInt(part[3].trim()))));
			}
			catch (NumberFormatException e)
			{
				// a bad entry is skipped
			}
		}
		return caps;
	}

	/** @return a town's caps: its own entry, else the "*" entry, else none */
	public static Cap capOf(Map<String, Cap> caps, String town)
	{
		final Cap own = (town == null) ? null : caps.get(town.toLowerCase(Locale.ROOT));
		return (own != null) ? own : caps.getOrDefault("*", NONE);
	}

	/**
	 * Picks the stalls.
	 * @param candidates every bot that could stand one, with what its stall would hold
	 * @param caps each town's caps
	 * @param standing the stalls up now
	 * @param rotate whether the spots are dealt again (a rotation): else a standing stall that still has goods keeps its spot
	 * @param chanceShare the share of a town's spots that goes to bots by chance at a rotation (0.2 = one in five), the rest by
	 *            value
	 * @param random the chance
	 * @return the stalls to stand, at most each town's caps
	 */
	public static List<Candidate> pick(List<Candidate> candidates, Map<String, Cap> caps, Set<Key> standing, boolean rotate, double chanceShare, Random random)
	{
		final Map<List<Object>, List<Candidate>> groups = new LinkedHashMap<>();
		for (Candidate candidate : candidates)
		{
			if (candidate.value() > 0L)
			{
				groups.computeIfAbsent(List.of(candidate.town(), candidate.buy()), k -> new ArrayList<>()).add(candidate);
			}
		}
		final List<Candidate> picked = new ArrayList<>();
		for (List<Candidate> group : groups.values())
		{
			final Cap cap = capOf(caps, group.get(0).town());
			final int room = group.get(0).buy() ? cap.buy() : cap.sell();
			if (room < 1)
			{
				continue;
			}
			final List<Candidate> rest = new ArrayList<>(group);
			rest.sort(Comparator.comparingLong(Candidate::value).reversed().thenComparingLong(Candidate::bot));
			final List<Candidate> chosen = new ArrayList<>();
			if (!rotate)
			{
				for (Candidate candidate : rest)
				{
					if ((chosen.size() < room) && standing.contains(candidate.key()))
					{
						chosen.add(candidate);
					}
				}
				rest.removeAll(chosen);
				while ((chosen.size() < room) && !rest.isEmpty())
				{
					chosen.add(rest.remove(0)); // a free spot goes to the most goods
				}
			}
			else
			{
				final int byValue = Math.max(0, Math.min(room, (int) Math.round(room * (1.0 - Math.max(0.0, Math.min(1.0, chanceShare))))));
				while ((chosen.size() < byValue) && !rest.isEmpty())
				{
					chosen.add(rest.remove(0));
				}
				while ((chosen.size() < room) && !rest.isEmpty())
				{
					chosen.add(rest.remove(random.nextInt(rest.size())));
				}
			}
			picked.addAll(chosen);
		}
		return picked;
	}

	/**
	 * Splits a town trader's goods over its stalls, the most valuable first.
	 * @param items how many items there are to show
	 * @param cap the town's trader stalls
	 * @param linesPerStall the lines one stall shows
	 * @return how many trader stalls stand
	 */
	public static int traderStalls(int items, int cap, int linesPerStall)
	{
		if ((items < 1) || (cap < 1) || (linesPerStall < 1))
		{
			return 0;
		}
		return Math.min(cap, (items + linesPerStall - 1) / linesPerStall);
	}
}
