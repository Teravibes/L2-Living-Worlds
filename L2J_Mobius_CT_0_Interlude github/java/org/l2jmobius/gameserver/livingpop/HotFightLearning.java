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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Hot hunting 2.0's fight book, corrected by real fights (FPC-720): after each solo fight a V2 bot judged from its book, it compares the HP
 * the fight really cost with the HP the book said it would, and keeps the ratio per monster type and over all its fights. The book's HP
 * cost is then multiplied by that ratio, so a bot whose book is too kind (its first live log: "death chance 0.0%" at 35% HP, dead two
 * fights later) learns within a few fights. The ratio is always taken against the raw book, never the corrected one, so it settles
 * instead of chasing itself. Kept in {@code LivingPopulation-hot-learning.txt} so a restart keeps what was learned.
 */
public final class HotFightLearning
{
	private static final Logger LOGGER = Logger.getLogger(HotFightLearning.class.getName());
	private static final String FILE = "LivingPopulation-hot-learning.txt";
	/** Weight of the newest fight in a running ratio. */
	static final double NEW_WEIGHT = 0.3;
	/** A single fight's ratio is cut to this range (a fight the book called free and that cost a third of the HP is not a 1000x). */
	static final double RATIO_MIN = 0.25;
	static final double RATIO_MAX = 8;
	/** The correction never goes below this: a book that guessed too high only lowers it a little, never makes the bot bold. */
	static final double FACTOR_MIN = 0.75;
	/** HP share added to both sides of a ratio, so a cheap fight's noise does not swing it. */
	static final double FLOOR_SHARE = 0.03;
	/** Fights of one type before its own ratio counts in full (fewer: blended with the bot's ratio over all its fights). */
	static final int TYPE_FULL = 4;
	/** Fights over all before the bot's own ratio counts in full (fewer: blended with 1). */
	static final int BOT_FULL = 3;
	/** NPC id the ratio over all of a bot's fights is kept under. */
	static final int ALL = 0;

	/** A running ratio of real to booked HP cost, and how many fights made it. */
	public record Stat(double ratio, int fights)
	{
		Stat add(double sample)
		{
			return (fights == 0) ? new Stat(sample, 1) : new Stat((ratio * (1 - NEW_WEIGHT)) + (sample * NEW_WEIGHT), Math.min(1000, fights + 1));
		}
	}

	private static final ConcurrentHashMap<Long, ConcurrentHashMap<Integer, Stat>> STATS = new ConcurrentHashMap<>();
	private static volatile boolean _dirty;

	private HotFightLearning()
	{
	}

	/**
	 * One fight's ratio of real to booked HP cost.
	 * @param booked the HP the raw book said it would cost
	 * @param real the HP it really cost
	 * @param maxHp the bot's max HP
	 * @return the ratio, cut to {@link #RATIO_MIN} to {@link #RATIO_MAX}
	 */
	public static double sample(double booked, double real, double maxHp)
	{
		final double floor = Math.max(1, maxHp * FLOOR_SHARE);
		final double ratio = (Math.max(0, real) + floor) / (Math.max(0, booked) + floor);
		return Math.max(RATIO_MIN, Math.min(RATIO_MAX, ratio));
	}

	/**
	 * The correction from what was learned: the type's own ratio blended with the bot's over all its fights, that one blended with 1.
	 * @param type the type's stat, or null
	 * @param all the bot's stat over all its fights, or null
	 * @return the factor the book's HP cost is multiplied by
	 */
	public static double factor(Stat type, Stat all)
	{
		final double botWeight = (all == null) ? 0 : Math.min(1.0, all.fights() / (double) BOT_FULL);
		final double bot = (all == null) ? 1 : ((all.ratio() * botWeight) + (1 - botWeight));
		final double typeWeight = (type == null) ? 0 : Math.min(1.0, type.fights() / (double) TYPE_FULL);
		final double value = (type == null) ? bot : ((type.ratio() * typeWeight) + (bot * (1 - typeWeight)));
		return Math.max(FACTOR_MIN, Math.min(RATIO_MAX, value));
	}

	/**
	 * The book's HP cost corrected by a factor, the same way the factor was learned: (cost + floor) times the factor, less the floor. A fight
	 * the book prices at nothing that really costs a tenth of the HP is then priced at a tenth (FPC-721: multiplying left it at nothing, and
	 * bots picked fights at 4% HP).
	 * @param booked the book's HP cost
	 * @param factor the learned factor
	 * @param maxHp the bot's max HP
	 * @return the corrected HP cost, never below 0
	 */
	public static double corrected(double booked, double factor, double maxHp)
	{
		if (factor == 1)
		{
			return booked;
		}
		final double floor = Math.max(1, maxHp * FLOOR_SHARE);
		return Math.max(0, ((Math.max(0, booked) + floor) * factor) - floor);
	}

	/**
	 * Books one fight.
	 * @param botId the living bot
	 * @param npcId the monster type, or 0 when the fight had other monsters in it (then only the bot's ratio over all learns)
	 * @param booked the HP the raw book said it would cost
	 * @param real the HP it really cost
	 * @param maxHp its max HP
	 * @return the fight's ratio
	 */
	public static double record(long botId, int npcId, double booked, double real, double maxHp)
	{
		final double ratio = sample(booked, real, maxHp);
		final Map<Integer, Stat> stats = STATS.computeIfAbsent(botId, id -> new ConcurrentHashMap<>());
		stats.merge(ALL, new Stat(ratio, 1), (old, one) -> old.add(ratio));
		if (npcId != ALL)
		{
			stats.merge(npcId, new Stat(ratio, 1), (old, one) -> old.add(ratio));
		}
		_dirty = true;
		return ratio;
	}

	/**
	 * @param botId the living bot
	 * @param npcId the monster type
	 * @return the factor its book's HP cost for this type is multiplied by (1 while nothing is learned)
	 */
	public static double factor(long botId, int npcId)
	{
		final Map<Integer, Stat> stats = STATS.get(botId);
		return (stats == null) ? 1 : factor(stats.get(npcId), stats.get(ALL));
	}

	/** Forgets everything (tests). */
	public static void clear()
	{
		STATS.clear();
	}

	/**
	 * Reads what was learned before the restart.
	 * @param folder the Living Population log folder
	 */
	public static void load(Path folder)
	{
		final Path file = (folder == null) ? null : folder.resolve(FILE);
		if ((file == null) || !Files.isRegularFile(file))
		{
			return;
		}
		try
		{
			int count = 0;
			for (String line : Files.readAllLines(file, StandardCharsets.UTF_8))
			{
				final String[] parts = line.split("\t");
				if ((parts.length < 4) || line.startsWith("#"))
				{
					continue;
				}
				try
				{
					final long botId = Long.parseLong(parts[0]);
					final int npcId = Integer.parseInt(parts[1]);
					final double ratio = Math.max(RATIO_MIN, Math.min(RATIO_MAX, Double.parseDouble(parts[2])));
					final int fights = Math.max(0, Integer.parseInt(parts[3]));
					if (fights > 0)
					{
						STATS.computeIfAbsent(botId, id -> new ConcurrentHashMap<>()).put(npcId, new Stat(ratio, fights));
						count++;
					}
				}
				catch (NumberFormatException e)
				{
					// a damaged line: skipped
				}
			}
			LOGGER.info("HotFightLearning: loaded " + count + " learned fight costs.");
		}
		catch (IOException e)
		{
			LOGGER.warning("HotFightLearning: could not read " + file + ": " + e.getMessage());
		}
	}

	/**
	 * Writes what was learned, when anything changed since the last write (atomic: a temp file moved over the old one).
	 * @param folder the Living Population log folder
	 */
	public static void save(Path folder)
	{
		if (!_dirty || (folder == null))
		{
			return;
		}
		_dirty = false;
		final List<String> lines = new ArrayList<>();
		lines.add("# bot id, npc id (0 = all its fights), real to booked HP cost, fights");
		for (Map.Entry<Long, ConcurrentHashMap<Integer, Stat>> bot : STATS.entrySet())
		{
			for (Map.Entry<Integer, Stat> type : bot.getValue().entrySet())
			{
				lines.add(bot.getKey() + "\t" + type.getKey() + "\t" + String.format(Locale.ROOT, "%.4f", type.getValue().ratio()) + "\t" + type.getValue().fights());
			}
		}
		final Path file = folder.resolve(FILE);
		final Path temp = folder.resolve(FILE + ".tmp");
		try
		{
			Files.write(temp, lines, StandardCharsets.UTF_8);
			Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		}
		catch (IOException e)
		{
			_dirty = true;
			LOGGER.warning("HotFightLearning: could not write " + file + ": " + e.getMessage());
		}
	}
}
