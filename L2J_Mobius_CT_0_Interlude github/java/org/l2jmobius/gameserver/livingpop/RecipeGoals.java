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
import java.util.function.IntPredicate;

/**
 * The recipes the server wants found, as players would chase them when a grade opens up: shot recipes first, then the
 * best gear and the dual-sword parts. A goal is posted to the wanted list once enough bots are close to its grade and
 * nobody has the recipe yet (no crafter knows it and no town's stock holds one); it is taken down again as soon as one
 * of those is true. Read from a hand-kept file (recipe_goals.tsv). Pure (no game types).
 */
public final class RecipeGoals
{
	/** The level each grade opens at (D 20, C 40, B 52, A 61, S 76), and past the last one. */
	private static final int[] GRADE_LEVELS =
	{
		20,
		40,
		52,
		61,
		76,
		Integer.MAX_VALUE
	};
	private static final String GRADES = "DCBAS";

	/**
	 * One goal.
	 * @param recipeItemId the recipe item
	 * @param grade its grade, 0 = D to 4 = S
	 * @param tier 1 = shots, 2 = top gear and dual parts, higher = less wanted
	 * @param town the town the want is posted in
	 * @param group the goals it competes with (one weapon type of one grade, "C-SWORD"), or null for none
	 * @param rank how good it is within its group (its P.Atk or M.Atk as a share of the best, 100 for the best)
	 */
	public record Goal(int recipeItemId, int grade, int tier, String town, String group, int rank)
	{
		/** @return the level the grade opens at */
		public int gradeLevel()
		{
			return GRADE_LEVELS[grade];
		}

		/** @return the level the next grade opens at */
		public int nextGradeLevel()
		{
			return GRADE_LEVELS[grade + 1];
		}
	}

	/**
	 * @param enabled whether goals are posted at all
	 * @param leadLevels how many levels before its grade opens a bot counts toward a goal
	 * @param minBots how many bots near the grade it takes to post a goal
	 */
	public record Params(boolean enabled, int leadLevels, int minBots)
	{
		public static Params defaults()
		{
			return new Params(true, 5, 3);
		}
	}

	private RecipeGoals()
	{
	}

	/**
	 * Reads the goals file: one goal a line, tab or space separated "recipe grade tier town [group/rank]", anything after
	 * a # is a note. A line that does not read is skipped.
	 * @param lines the file's lines
	 * @return the goals, tier first and then grade, in file order within those
	 */
	public static List<Goal> parse(List<String> lines)
	{
		final List<Goal> goals = new ArrayList<>();
		for (String raw : lines)
		{
			final int hash = raw.indexOf('#');
			final String line = ((hash >= 0) ? raw.substring(0, hash) : raw).trim();
			if (line.isEmpty())
			{
				continue;
			}
			final String[] part = line.split("\\s+");
			if (part.length < 4)
			{
				continue;
			}
			try
			{
				final int recipe = Integer.parseInt(part[0]);
				final int grade = (part[1].length() == 1) ? GRADES.indexOf(Character.toUpperCase(part[1].charAt(0))) : -1;
				final int tier = Integer.parseInt(part[2]);
				String group = null;
				int rank = 0;
				if (part.length >= 5)
				{
					final int slash = part[4].lastIndexOf('/');
					if (slash > 0)
					{
						group = part[4].substring(0, slash);
						rank = Integer.parseInt(part[4].substring(slash + 1));
					}
				}
				if ((recipe > 0) && (grade >= 0) && (tier > 0))
				{
					goals.add(new Goal(recipe, grade, tier, part[3], group, rank));
				}
			}
			catch (NumberFormatException e)
			{
				// not a goal line
			}
		}
		goals.sort(Comparator.comparingInt(Goal::tier).thenComparingInt(Goal::grade)); // stable: file order within
		return goals;
	}

	/**
	 * @param goals the goals
	 * @param params when goals are posted
	 * @param levels the levels of the living bots
	 * @param held whether a recipe is already on the server (a crafter knows it, or a town's stock holds one)
	 * @return the goals to post now, in the order given: a goal is not wanted once a better one of its group is held (a
	 *         weaker weapon is worth finding only while nothing better of its type and grade can be made)
	 */
	public static List<Goal> active(List<Goal> goals, Params params, int[] levels, IntPredicate held)
	{
		final List<Goal> active = new ArrayList<>();
		if (!params.enabled())
		{
			return active;
		}
		for (Goal goal : goals)
		{
			int near = 0;
			for (int level : levels)
			{
				if ((level >= (goal.gradeLevel() - Math.max(0, params.leadLevels()))) && (level < goal.nextGradeLevel()))
				{
					near++;
				}
			}
			if ((near >= Math.max(1, params.minBots())) && !held.test(goal.recipeItemId()) && !outdone(goal, goals, held))
			{
				active.add(goal);
			}
		}
		return active;
	}

	/** @return whether a better goal of its group is held */
	private static boolean outdone(Goal goal, List<Goal> goals, IntPredicate held)
	{
		if (goal.group() == null)
		{
			return false;
		}
		for (Goal other : goals)
		{
			if (goal.group().equals(other.group()) && (other.rank() > goal.rank()) && held.test(other.recipeItemId()))
			{
				return true;
			}
		}
		return false;
	}
}
