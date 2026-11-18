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
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Phase snapshots (pure part): a fresh population is born already at a chosen point of the game instead of all at level 1.
 * The phase file (module.ini PhaseFile) lists bands, one a line:
 *
 * <pre>
 * 15% level 40-52 grade C
 * 60% level 20-39 grade D
 * 25% level 1-19 grade NG
 * adena per level 2000
 * </pre>
 *
 * This class reads the file and decides, for a bot id, its band, its level and the class it has reached by then. Giving the
 * bot its gear, skills, supplies and place is {@link PhaseSnapshots}. Every choice is a hash of the bot id and the seed, so the
 * same ids always get the same result.
 */
public final class PhaseSnapshot
{
	/** The grade names a band may use, by grade number (0 no grade to 5 S). */
	private static final String[] GRADES =
	{
		"NG",
		"D",
		"C",
		"B",
		"A",
		"S"
	};

	private static final Pattern BAND = Pattern.compile("(\\d{1,3})\\s*%\\s*level\\s+(\\d{1,3})\\s*-\\s*(\\d{1,3})\\s+grade\\s+(\\w+)", Pattern.CASE_INSENSITIVE);
	private static final Pattern ADENA = Pattern.compile("adena\\s+per\\s+level\\s+(\\d{1,12})", Pattern.CASE_INSENSITIVE);

	private PhaseSnapshot()
	{
	}

	/**
	 * One band of the population.
	 * @param percent its share of the newborn bots
	 * @param minLevel the lowest level in it
	 * @param maxLevel the highest level in it
	 * @param grade the grade of the gear its bots wear (0 no grade to 5 S)
	 */
	public record Band(int percent, int minLevel, int maxLevel, int grade)
	{
	}

	/**
	 * @param bands the bands in file order (their shares add up to at most 100)
	 * @param adenaPerLevel the adena a bot gets for each level it starts at
	 */
	public record Plan(List<Band> bands, long adenaPerLevel)
	{
	}

	/**
	 * What reading the file gave.
	 * @param plan the plan, or null when any line was wrong (nothing is applied from a file with errors)
	 * @param errors one plain sentence for each wrong line
	 */
	public record Parsed(Plan plan, List<String> errors)
	{
	}

	/**
	 * What a newborn bot becomes.
	 * @param band its band
	 * @param level its level
	 * @param classId the class it has reached at that level, along its settled class path
	 * @param adena its adena
	 */
	public record Result(Band band, int level, int classId, long adena)
	{
	}

	/**
	 * Reads the phase file. A blank line or one starting with # is skipped. Any other line must be a band or the adena line;
	 * the shares must add up to 100 at most (the rest stays ordinary level 1 newborns), and a band's grade must be one its lowest
	 * level may wear.
	 * @param lines the file's lines
	 * @param maxLevel the highest level a bot may have
	 * @return the plan, or the errors
	 */
	public static Parsed parse(List<String> lines, int maxLevel)
	{
		final List<String> errors = new ArrayList<>();
		final List<Band> bands = new ArrayList<>();
		long adena = 0L;
		boolean adenaSeen = false;
		int total = 0;
		for (int index = 0; index < lines.size(); index++)
		{
			final String raw = lines.get(index);
			final int hash = raw.indexOf('#');
			final String line = ((hash >= 0) ? raw.substring(0, hash) : raw).trim();
			if (line.isEmpty())
			{
				continue;
			}
			final String where = "Line " + (index + 1) + " (" + line + "): ";
			final Matcher adenaLine = ADENA.matcher(line);
			if (adenaLine.matches())
			{
				if (adenaSeen)
				{
					errors.add(where + "the adena line is given twice.");
				}
				adenaSeen = true;
				adena = Long.parseLong(adenaLine.group(1));
				continue;
			}
			final Matcher band = BAND.matcher(line);
			if (!band.matches())
			{
				errors.add(where + "not a band. Write it like \"25% level 1-19 grade NG\" or \"adena per level 2000\".");
				continue;
			}
			final int percent = Integer.parseInt(band.group(1));
			final int min = Integer.parseInt(band.group(2));
			final int max = Integer.parseInt(band.group(3));
			final int grade = gradeOf(band.group(4));
			if ((percent < 1) || (percent > 100))
			{
				errors.add(where + "the share must be 1 to 100 percent.");
			}
			else if ((min < 1) || (max > maxLevel) || (min > max))
			{
				errors.add(where + "the levels must run from 1 to " + maxLevel + ", low to high.");
			}
			else if (grade < 0)
			{
				errors.add(where + "unknown grade \"" + band.group(4) + "\". Use NG, D, C, B, A or S.");
			}
			else if (grade > LivingGear.allowedGrade(min))
			{
				errors.add(where + "grade " + GRADES[grade] + " cannot be worn at level " + min + " (it opens at level " + LivingGear.gradeLevel(grade) + ").");
			}
			else
			{
				bands.add(new Band(percent, min, max, grade));
				total += percent;
			}
		}
		if (errors.isEmpty() && bands.isEmpty())
		{
			errors.add("The file has no band.");
		}
		if (errors.isEmpty() && (total > 100))
		{
			errors.add("The shares add up to " + total + " percent, more than 100.");
		}
		return errors.isEmpty() ? new Parsed(new Plan(List.copyOf(bands), adena), List.of()) : new Parsed(null, List.copyOf(errors));
	}

	/**
	 * @param name a grade name (NG, D, C, B, A, S)
	 * @return the grade number, or -1
	 */
	public static int gradeOf(String name)
	{
		for (int grade = 0; grade < GRADES.length; grade++)
		{
			if (GRADES[grade].equals(name.toUpperCase(Locale.ROOT)))
			{
				return grade;
			}
		}
		return -1;
	}

	/**
	 * @param plan the plan
	 * @param botId the bot's id
	 * @param seed the run's seed
	 * @return the band the bot is in by the bands' shares, or null when it falls in the share the file leaves out (it stays level 1)
	 */
	public static Band bandOf(Plan plan, long botId, long seed)
	{
		final int roll = (int) (hash(botId, seed, 1) % 100L);
		int upTo = 0;
		for (Band band : plan.bands())
		{
			upTo += band.percent();
			if (roll < upTo)
			{
				return band;
			}
		}
		return null;
	}

	/**
	 * Works out what a newborn bot becomes. The class is the one on its own class path (the same pick the bot would make at each
	 * class change) at the changes its level has passed.
	 * @param plan the plan
	 * @param botId the bot's id
	 * @param name its name
	 * @param classId its starting class
	 * @param seed the run's seed
	 * @return its band, level, class and adena, or null when it is in no band
	 */
	public static Result assign(Plan plan, long botId, String name, int classId, long seed)
	{
		final Band band = bandOf(plan, botId, seed);
		if (band == null)
		{
			return null;
		}
		final int level = band.minLevel() + (int) (hash(botId, seed, 2) % (band.maxLevel() - band.minLevel() + 1L));
		return new Result(band, level, classAt(classId, level, botId, name), plan.adenaPerLevel() * level);
	}

	/**
	 * @param classId the starting class
	 * @param level the level it starts at
	 * @param botId the bot's id
	 * @param name its name
	 * @return the class it has when it has made every class change its level allows
	 */
	public static int classAt(int classId, int level, long botId, String name)
	{
		int current = classId;
		while (ClassPath.due(current, level))
		{
			final int next = ClassPath.next(current, botId, name);
			if (next < 0)
			{
				break;
			}
			current = next;
		}
		return current;
	}

	/**
	 * The class change quests a bot made on its way from one class to another (quest_classes.tsv, the lists the class master's quests
	 * are walked from), first change first. Noblesse and subclass quests are not class changes, so never in it.
	 * @param quests the class quest tables, or null
	 * @param fromClass the class it was born as
	 * @param toClass the class it has now (on fromClass's line)
	 * @return the quest ids, empty without the tables or when toClass is not reached from fromClass
	 */
	public static List<Integer> classQuests(ColdQuest.Data quests, int fromClass, int toClass)
	{
		final List<Integer> done = new ArrayList<>();
		if (quests == null)
		{
			return done;
		}
		for (int at = toClass; at != fromClass; at = ClassPath.parent(at))
		{
			final int parent = ClassPath.parent(at);
			if (parent < 0)
			{
				return new ArrayList<>(); // toClass is not on fromClass's line
			}
			final List<Integer> change = quests.quests(parent, at);
			if (change != null)
			{
				done.addAll(0, change);
			}
		}
		return done;
	}

	private static long hash(long botId, long seed, int salt)
	{
		long value = (botId * 0x9E3779B97F4A7C15L) ^ (seed * 0xC2B2AE3D27D4EB4FL) ^ (salt * 0x165667B19E3779F9L);
		value ^= value >>> 32;
		value *= 0xBF58476D1CE4E5B9L;
		value ^= value >>> 29;
		return value & Long.MAX_VALUE;
	}
}
