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
import java.util.List;
import java.util.function.IntUnaryOperator;
import java.util.function.ToLongFunction;

/**
 * The town crowd (the decorative fake players) as a mirror of the living population: a new town fake copies the level of
 * a random living bot, give or take a couple of levels, inside its crowd's own level range, and wears no better grade than
 * that bot really wears. On a young world the towns are full of low levels in plain gear, and the crowd grows up with the
 * bots from one boot to the next. Pure (no game types), so the standalone test lane covers it.
 */
public final class TownCrowd
{
	/** How far a fake's level may stray from the bot it copies. */
	public static final int LEVEL_SPREAD = 2;
	/** The level from which a fake may wear the dearest no-grade pieces (D grade opens at 20). */
	private static final int NO_GRADE_TOP_LEVEL = 19;
	/** The cheapest share of the no-grade pieces open to a level 1 fake. */
	private static final double NO_GRADE_LOW_SHARE = 0.25;

	private TownCrowd()
	{
	}

	/**
	 * A living bot as the crowd sees it.
	 * @param level its level
	 * @param armorGrade the grade of its chest piece (0 no grade to 5 S)
	 * @param weaponGrade the grade of its weapon (0 no grade to 5 S)
	 */
	public record Sample(int level, int armorGrade, int weaponGrade)
	{
	}

	/**
	 * What a new town fake looks like.
	 * @param level its level
	 * @param armorGrade the highest armor grade it may wear
	 * @param weaponGrade the highest weapon grade it may carry
	 */
	public record Look(int level, int armorGrade, int weaponGrade)
	{
	}

	/**
	 * Picks the look of a new town fake from the living bots. Only bots whose level lands inside the crowd's range (within
	 * {@link #LEVEL_SPREAD}) are copied; when none does, the fake takes the level of the range nearest to the bots (its
	 * lowest level on a young world) and the gear of the bot nearest to that level.
	 * @param samples the living bots
	 * @param minLevel the crowd's lowest level
	 * @param maxLevel the crowd's highest level
	 * @param random a source of random numbers: given n, returns 0 to n - 1
	 * @return the look, or null when there are no bots to copy (the caller keeps its own roll)
	 */
	public static Look pick(List<Sample> samples, int minLevel, int maxLevel, IntUnaryOperator random)
	{
		if ((samples == null) || samples.isEmpty())
		{
			return null;
		}
		final int low = Math.min(minLevel, maxLevel);
		final int high = Math.max(minLevel, maxLevel);
		final List<Sample> inRange = new ArrayList<>();
		for (Sample sample : samples)
		{
			if ((sample.level() >= (low - LEVEL_SPREAD)) && (sample.level() <= (high + LEVEL_SPREAD)))
			{
				inRange.add(sample);
			}
		}
		if (inRange.isEmpty())
		{
			final Sample nearest = samples.stream().min(Comparator.comparingInt(sample -> distance(sample.level(), low, high))).get();
			final int level = clamp(nearest.level(), low, high);
			return new Look(level, Math.min(nearest.armorGrade(), LivingSupplies.gradeFor(level)), Math.min(nearest.weaponGrade(), LivingSupplies.gradeFor(level)));
		}
		final Sample copied = inRange.get(random.applyAsInt(inRange.size()));
		final int level = clamp(copied.level() + (random.applyAsInt((2 * LEVEL_SPREAD) + 1) - LEVEL_SPREAD), low, high);
		final int allowed = LivingSupplies.gradeFor(level);
		return new Look(level, Math.min(copied.armorGrade(), allowed), Math.min(copied.weaponGrade(), allowed));
	}

	/**
	 * Picks a no-grade piece that suits a level: the pieces are ranked by price, a level 1 fake picks among the cheapest
	 * quarter, and the share opens up to every piece by level 19, so the dearest no-grade gear is only seen near D grade.
	 * @param ids the candidate pieces
	 * @param price an item's price
	 * @param level the fake's level
	 * @param random a source of random numbers: given n, returns 0 to n - 1
	 * @return the piece, or 0 when there is none
	 */
	public static int noGradePick(List<Integer> ids, ToLongFunction<Integer> price, int level, IntUnaryOperator random)
	{
		if ((ids == null) || ids.isEmpty())
		{
			return 0;
		}
		final List<Integer> sorted = new ArrayList<>(ids);
		sorted.sort(Comparator.comparingLong(price).thenComparingInt(Integer::intValue));
		final int open = noGradeOpen(sorted.size(), level);
		return sorted.get(random.applyAsInt(open));
	}

	/**
	 * @param size how many no-grade pieces there are
	 * @param level the fake's level
	 * @return how many of the cheapest of them it may pick from (at least 1)
	 */
	public static int noGradeOpen(int size, int level)
	{
		if (size <= 0)
		{
			return 0;
		}
		final double progress = Math.max(0, Math.min(NO_GRADE_TOP_LEVEL, level - 1)) / (double) (NO_GRADE_TOP_LEVEL - 1);
		final double share = Math.min(1.0, NO_GRADE_LOW_SHARE + ((1.0 - NO_GRADE_LOW_SHARE) * progress));
		return Math.max(1, Math.min(size, (int) Math.ceil(size * share)));
	}

	private static int distance(int level, int low, int high)
	{
		return (level < low) ? (low - level) : ((level > high) ? (level - high) : 0);
	}

	private static int clamp(int level, int low, int high)
	{
		return Math.max(low, Math.min(high, level));
	}
}
