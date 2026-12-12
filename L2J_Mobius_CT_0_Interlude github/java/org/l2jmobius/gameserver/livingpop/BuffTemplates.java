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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.IntPredicate;

/**
 * The bot buff templates (config/bot_buffs.txt): per class and set, the buffs FreeBuffSuite puts on a bot. Pure parsing, no game classes, so it is tested alone.
 * A row is {@code <classId>|<Normal|Extended>|<skillId>:<level>,...}; blank lines and lines starting with # are skipped.
 */
public final class BuffTemplates
{
	/** One buff of a row. */
	public record Buff(int skillId, int level)
	{
	}

	private final Map<String, List<Buff>> _rows = new HashMap<>(); // "classId|set" (set in lower case) -> its buffs

	private BuffTemplates()
	{
	}

	/**
	 * @param lines the file's lines
	 * @param isDance whether a skill is a song or a dance (they have their own pool of slots)
	 * @param maxBuffs the slots for regular buffs (Player.ini MaxBuffAmount)
	 * @param maxDances the slots for songs and dances (Player.ini MaxDanceAmount)
	 * @param warn gets one message for each bad line, a repeated row, and a Normal row that was cut to the caps
	 * @return the rows: a Normal row longer than the caps is cut at its end; a bad or repeated line is skipped
	 */
	public static BuffTemplates parse(Iterable<String> lines, IntPredicate isDance, int maxBuffs, int maxDances, Consumer<String> warn)
	{
		final BuffTemplates out = new BuffTemplates();
		int number = 0;
		for (String raw : lines)
		{
			number++;
			final String line = raw.trim();
			if (line.isEmpty() || line.startsWith("#"))
			{
				continue;
			}
			final String[] parts = line.split("\\|", -1);
			final List<Buff> buffs = (parts.length == 3) ? buffsOf(parts[2]) : null;
			final String set = (parts.length == 3) ? parts[1].trim().toLowerCase() : "";
			final int classId = (parts.length == 3) ? intOf(parts[0]) : -1;
			if ((buffs == null) || buffs.isEmpty() || (classId < 0) || !(set.equals("normal") || set.equals("extended")))
			{
				warn.accept("bot_buffs.txt line " + number + " skipped (want classId|Normal or Extended|skillId:level,...): " + line);
				continue;
			}
			final String key = classId + "|" + set;
			if (out._rows.containsKey(key))
			{
				warn.accept("bot_buffs.txt line " + number + " skipped: class " + classId + " already has a " + parts[1].trim() + " row");
				continue;
			}
			List<Buff> row = buffs;
			if (set.equals("normal"))
			{
				row = cut(buffs, isDance, maxBuffs, maxDances);
				if (row.size() < buffs.size())
				{
					warn.accept("bot_buffs.txt line " + number + ": the Normal row of class " + classId + " is cut to " + maxBuffs + " buffs and " + maxDances + " songs/dances (" + (buffs.size() - row.size()) + " dropped from its end)");
				}
			}
			out._rows.put(key, List.copyOf(row));
		}
		return out;
	}

	/** @return how many rows were read */
	public int size()
	{
		return _rows.size();
	}

	/**
	 * Reads the file again after an edit: the new rows, unless the file now has lines but none of them is a row (it is broken) and there are good rows from
	 * before, which then stay. A file with only comments reads as no rows (every class falls back to the kit).
	 * @param last the rows in use, or null
	 * @return the rows to use from now on
	 */
	public static BuffTemplates reload(BuffTemplates last, Iterable<String> lines, IntPredicate isDance, int maxBuffs, int maxDances, Consumer<String> warn)
	{
		final BuffTemplates parsed = parse(lines, isDance, maxBuffs, maxDances, warn);
		boolean anyLine = false;
		for (String line : lines)
		{
			final String trimmed = line.trim();
			anyLine |= !trimmed.isEmpty() && !trimmed.startsWith("#");
		}
		if (anyLine && (parsed.size() == 0) && (last != null))
		{
			warn.accept("bot_buffs.txt has no usable row now: the earlier templates stay");
			return last;
		}
		return parsed;
	}

	/** @return the buffs of the class in the set (the extended set when {@code extended}), or {@code null} when the file has no row for it */
	public List<Buff> forClass(int classId, boolean extended)
	{
		return _rows.get(classId + (extended ? "|extended" : "|normal"));
	}

	private static List<Buff> cut(List<Buff> buffs, IntPredicate isDance, int maxBuffs, int maxDances)
	{
		final List<Buff> kept = new ArrayList<>();
		int regular = 0;
		int dances = 0;
		for (Buff buff : buffs)
		{
			if (isDance.test(buff.skillId()) ? (++dances > maxDances) : (++regular > maxBuffs))
			{
				continue;
			}
			kept.add(buff);
		}
		return kept;
	}

	private static List<Buff> buffsOf(String text)
	{
		final List<Buff> out = new ArrayList<>();
		for (String token : text.split(",", -1))
		{
			final String[] pair = token.trim().split(":", -1);
			final int id = (pair.length == 2) ? intOf(pair[0]) : -1;
			final int level = (pair.length == 2) ? intOf(pair[1]) : -1;
			if ((id <= 0) || (level <= 0))
			{
				return null; // one bad buff makes the whole line bad
			}
			out.add(new Buff(id, level));
		}
		return out;
	}

	private static int intOf(String text)
	{
		try
		{
			return Integer.parseInt(text.trim());
		}
		catch (NumberFormatException e)
		{
			return -1;
		}
	}
}
