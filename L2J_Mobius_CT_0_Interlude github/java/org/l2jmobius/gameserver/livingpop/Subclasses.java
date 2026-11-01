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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which subclass a bot may take and which it picks, by the village masters' rules (VillageMaster.getSubclasses): a
 * subclass is a second-profession class, never Overlord or Warsmith, never the bot's own class (or the class its third
 * profession grew from), an elf takes no dark elf class and a dark elf no elf class, and a knight, a rogue, an archer, a
 * summoner or a nuker takes none of its own group (Paladin, Dark Avenger, Temple Knight and Shillien Knight are one
 * group). A bot picks the way players mostly did: a buffer or a healer first, then a dancer or singer, with a stable roll
 * per bot. Subclasses start at level 40. Pure (no game types).
 */
public final class Subclasses
{
	/** The level a new subclass starts at by default (the server's BaseSubclassLevel). */
	public static final int START_LEVEL = 40;
	private static volatile int _startLevel = START_LEVEL;
	/** The level a bot must reach on its main class to take a subclass (the village master's rule). */
	public static final int MAIN_LEVEL = 75;

	/** Second-profession classes by race (Human, Elf, DarkElf, Orc, Dwarf). */
	private static final Map<Integer, String> SECOND = Map.ofEntries(Map.entry(2, "Human"), Map.entry(3, "Human"), Map.entry(5, "Human"), Map.entry(6, "Human"), Map.entry(8, "Human"), Map.entry(9, "Human"), Map.entry(12, "Human"), Map.entry(13, "Human"), Map.entry(14, "Human"), Map.entry(16, "Human"), Map.entry(17, "Human"), //
		Map.entry(20, "Elf"), Map.entry(21, "Elf"), Map.entry(23, "Elf"), Map.entry(24, "Elf"), Map.entry(27, "Elf"), Map.entry(28, "Elf"), Map.entry(30, "Elf"), //
		Map.entry(33, "DarkElf"), Map.entry(34, "DarkElf"), Map.entry(36, "DarkElf"), Map.entry(37, "DarkElf"), Map.entry(40, "DarkElf"), Map.entry(41, "DarkElf"), Map.entry(43, "DarkElf"), //
		Map.entry(46, "Orc"), Map.entry(48, "Orc"), Map.entry(51, "Orc"), Map.entry(52, "Orc"), //
		Map.entry(55, "Dwarf"), Map.entry(57, "Dwarf"));

	/** The second profession each third profession grew from. */
	private static final Map<Integer, Integer> PARENT = Map.ofEntries(Map.entry(88, 2), Map.entry(89, 3), Map.entry(90, 5), Map.entry(91, 6), Map.entry(92, 9), Map.entry(93, 8), Map.entry(94, 12), Map.entry(95, 13), Map.entry(96, 14), Map.entry(97, 16), Map.entry(98, 17), //
		Map.entry(99, 20), Map.entry(100, 21), Map.entry(101, 23), Map.entry(102, 24), Map.entry(103, 27), Map.entry(104, 28), Map.entry(105, 30), //
		Map.entry(106, 33), Map.entry(107, 34), Map.entry(108, 36), Map.entry(109, 37), Map.entry(110, 40), Map.entry(111, 41), Map.entry(112, 43), //
		Map.entry(113, 46), Map.entry(114, 48), Map.entry(115, 51), Map.entry(116, 52), Map.entry(117, 55), Map.entry(118, 57));

	/** Never a subclass. */
	private static final Set<Integer> NEVER = Set.of(51, 57);
	/** Groups that take none of their own: knights, rogues, archers, summoners, nukers. */
	private static final List<Set<Integer>> GROUPS = List.of(Set.of(6, 5, 20, 33), Set.of(8, 36, 23), Set.of(9, 24, 37), Set.of(14, 28, 41), Set.of(12, 27, 40));

	/** What players mostly took, in order: buffers and healers, then dancers and singers, then a summoner or a nuker. */
	private static final List<Integer> FIGHTER_PICKS = List.of(52, 17, 34, 21, 43, 30);
	private static final List<Integer> MAGE_PICKS = List.of(52, 17, 30, 43, 13, 14);
	private static final List<Integer> HEALER_PICKS = List.of(52, 43, 17, 30, 14, 34);
	/** The share of bots taking each of the first three allowed picks. */
	private static final double[] PICK_SHARES =
	{
		0.5,
		0.3,
		0.2
	};

	private Subclasses()
	{
	}

	/** @param level the level a new subclass starts at (the server's BaseSubclassLevel) */
	public static void setStartLevel(int level)
	{
		_startLevel = Math.max(1, Math.min(80, level));
	}

	/** @return the level a new subclass starts at */
	public static int startLevel()
	{
		return _startLevel;
	}

	/** Healers and buffers (clerics and their lines, prophets, orc shamans and their lines). */
	private static final Set<Integer> HEALERS = Set.of(15, 16, 17, 29, 30, 42, 43, 49, 50, 51, 52, 97, 98, 105, 112, 115, 116);

	/** @return whether a class heals or buffs (its picks lean to the other support classes) */
	public static boolean healer(int classId)
	{
		return HEALERS.contains(classId);
	}

	/** @return the second profession a class is or grew from, or -1 below the second profession */
	public static int second(int classId)
	{
		if (SECOND.containsKey(classId))
		{
			return classId;
		}
		return PARENT.getOrDefault(classId, -1);
	}

	/** @return the race a second-profession class belongs to, or null */
	public static String raceOf(int classId)
	{
		return SECOND.get(second(classId));
	}

	/**
	 * @param mainClass the bot's main class (second or third profession)
	 * @param race its race (ColdBot.getRace)
	 * @return the subclasses it may take, by the village masters' rules (empty below the second profession)
	 */
	public static Set<Integer> allowed(int mainClass, String race)
	{
		final int own = second(mainClass);
		final Set<Integer> out = new LinkedHashSet<>();
		if (own < 0)
		{
			return out;
		}
		for (Map.Entry<Integer, String> entry : new java.util.TreeMap<>(SECOND).entrySet())
		{
			final int c = entry.getKey();
			if ((c == own) || NEVER.contains(c) || ("Elf".equals(race) && "DarkElf".equals(entry.getValue())) || ("DarkElf".equals(race) && "Elf".equals(entry.getValue())))
			{
				continue;
			}
			boolean sameGroup = false;
			for (Set<Integer> group : GROUPS)
			{
				sameGroup |= group.contains(own) && group.contains(c);
			}
			if (!sameGroup)
			{
				out.add(c);
			}
		}
		return out;
	}

	/**
	 * The subclass a bot takes: among the first three allowed of its role's picks, a stable roll from its id (half the
	 * bots the first, three in ten the second, two in ten the third).
	 * @param mainClass its main class
	 * @param race its race
	 * @param mystic whether its main class is a mystic
	 * @param healer whether its main class heals or buffs
	 * @param botId its id
	 * @return the subclass, or -1 when none is allowed
	 */
	public static int pick(int mainClass, String race, boolean mystic, boolean healer, long botId)
	{
		final Set<Integer> allowed = allowed(mainClass, race);
		final List<Integer> options = new ArrayList<>();
		for (int c : healer ? HEALER_PICKS : mystic ? MAGE_PICKS : FIGHTER_PICKS)
		{
			if (allowed.contains(c) && (options.size() < PICK_SHARES.length))
			{
				options.add(c);
			}
		}
		if (options.isEmpty())
		{
			return allowed.isEmpty() ? -1 : allowed.iterator().next();
		}
		long h = (botId ^ 0x5DEECE66DL) * 0x9E3779B97F4A7C15L;
		h ^= (h >>> 29);
		final double roll = (h >>> 11) / (double) (1L << 53);
		double total = 0.0;
		for (int i = 0; i < options.size(); i++)
		{
			total += PICK_SHARES[i];
		}
		double at = roll * total;
		for (int i = 0; i < options.size(); i++)
		{
			at -= PICK_SHARES[i];
			if (at < 0.0)
			{
				return options.get(i);
			}
		}
		return options.get(options.size() - 1);
	}
}
