/*
 * Copyright (c) 2013 L2jMobius
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package org.l2jmobius.gameserver.livingpop;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.logging.Logger;

/**
 * How new living bots arrive (FPC-697, module.ini ArrivalMode and the Arrival* keys). Fixed is the old way: BirthBatch bots every
 * BirthIntervalMinutes. Natural works like new players finding a server: arrivals follow an hourly rate and each resolver tick rolls
 * how many came, so some hours bring none and some bring a few at once. The rate is the sum of
 * <ul>
 * <li>the launch wave: a share of the population in the first hours after the world opened, most of it at the very start;</li>
 * <li>the hype fade: a share that arrives after the launch, halving every few days;</li>
 * <li>the baseline: a small steady flow that never stops while the world is below its size;</li>
 * <li>surges: now and then a group joins within a couple of hours (a streamer, a big patch).</li>
 * </ul>
 * The hype fade and the baseline follow the time of day (evening prime time up, night down, averaged so a day still brings its
 * share) and get a weekend bump. Arrivals come alone or as friends: a small group born together in one starting village who know
 * each other. Every part has its own switch. Everything runs on the sim clock ({@link LivingClock}), so it speeds up with SimSpeed.
 * <p>Nothing here needs its own save file: the world's opening is the birth of its oldest bot (saved with every bot), and the
 * surges of each sim week are drawn from a random source seeded by the opening and the week, so a restart finds the same ones.
 * Pure apart from the settings; thread safe.
 */
public final class LivingArrivals
{
	private static final Logger LOGGER = Logger.getLogger(LivingArrivals.class.getName());

	static final long HOUR_MS = 3_600_000L;
	static final long DAY_MS = 24L * HOUR_MS;
	static final long WEEK_MS = 7L * DAY_MS;

	/**
	 * The module.ini settings. Hour windows are inclusive and may wrap past midnight (22 to 3).
	 * @param natural ArrivalMode = Natural (false: Fixed, the BirthBatch waves)
	 * @param launch ArrivalLaunchWave
	 * @param launchPercent ArrivalLaunchPercent: the share of PopulationSize born in the launch wave
	 * @param launchHours ArrivalLaunchHours: how long the launch wave lasts
	 * @param hype ArrivalHypeFade
	 * @param hypePercent ArrivalHypePercent: the share of PopulationSize that arrives over the whole fade
	 * @param hypeHalfLifeDays ArrivalHypeHalfLifeDays: the fade's rate halves every this many days
	 * @param baseline ArrivalBaseline
	 * @param baselinePerDay ArrivalBaselinePerDay: bots a day once the hype is gone
	 * @param prime ArrivalPrimeTime
	 * @param primeFrom first hour of prime time
	 * @param primeTo last hour of prime time
	 * @param primeFactor ArrivalPrimeTimeFactor
	 * @param night ArrivalNightLull
	 * @param nightFrom first hour of the night lull
	 * @param nightTo last hour of the night lull
	 * @param nightFactor ArrivalNightFactor
	 * @param weekend ArrivalWeekendBump
	 * @param weekendFactor ArrivalWeekendFactor (Saturday and Sunday)
	 * @param friends ArrivalFriendGroups
	 * @param friendChance ArrivalFriendGroupChance: the chance in 100 that an arrival is a group of friends
	 * @param friendMax ArrivalFriendGroupMax: the largest group (at least 2)
	 * @param surges ArrivalSurges
	 * @param surgesPerWeek ArrivalSurgesPerWeek: how many surges a week on average
	 * @param surgeMin the smallest surge
	 * @param surgeMax the largest surge
	 * @param surgeHours ArrivalSurgeHours: how long a surge lasts
	 */
	public record Settings(boolean natural, boolean launch, double launchPercent, double launchHours, boolean hype, double hypePercent, double hypeHalfLifeDays, boolean baseline, double baselinePerDay, boolean prime, int primeFrom, int primeTo, double primeFactor, boolean night, int nightFrom, int nightTo, double nightFactor, boolean weekend, double weekendFactor, boolean friends, double friendChance, int friendMax, boolean surges, double surgesPerWeek, int surgeMin, int surgeMax, double surgeHours)
	{
		/** Clamps every number into a sensible range. */
		public Settings
		{
			launchPercent = clamp(launchPercent, 0.0, 100.0);
			launchHours = clamp(launchHours, 0.5, 24.0 * 14);
			hypePercent = clamp(hypePercent, 0.0, 100.0);
			hypeHalfLifeDays = clamp(hypeHalfLifeDays, 0.1, 365.0);
			baselinePerDay = clamp(baselinePerDay, 0.0, 100_000.0);
			primeFrom = hour(primeFrom);
			primeTo = hour(primeTo);
			primeFactor = clamp(primeFactor, 0.0, 100.0);
			nightFrom = hour(nightFrom);
			nightTo = hour(nightTo);
			nightFactor = clamp(nightFactor, 0.0, 100.0);
			weekendFactor = clamp(weekendFactor, 0.0, 100.0);
			friendChance = clamp(friendChance, 0.0, 100.0);
			friendMax = Math.max(2, Math.min(9, friendMax));
			surgesPerWeek = clamp(surgesPerWeek, 0.0, 50.0);
			surgeMin = Math.max(1, surgeMin);
			surgeMax = Math.max(surgeMin, surgeMax);
			surgeHours = clamp(surgeHours, 0.25, 48.0);
		}

		/** @return the defaults: Fixed mode, and the Natural parts all on with their shipped numbers */
		public static Settings defaults()
		{
			return new Settings(false, true, 40.0, 6.0, true, 30.0, 3.0, true, 15.0, true, 18, 23, 2.5, true, 2, 8, 0.3, true, 1.5, true, 25.0, 4, true, 1.0, 10, 30, 2.0);
		}

		/** @return whether any part brings bots by itself (prime time, night, weekend and friends only shape the others) */
		public boolean anySource()
		{
			return launch || hype || baseline || surges;
		}
	}

	private static volatile Settings _settings = Settings.defaults();

	private LivingArrivals()
	{
	}

	/**
	 * Sets the arrival settings. When Natural is on but the launch wave, hype fade, baseline and surges are all off, the baseline is
	 * used anyway so bots still arrive; the log says so (and says when that baseline is 0, so nothing arrives).
	 * @param settings the module.ini settings
	 */
	public static void configure(Settings settings)
	{
		Settings applied = (settings == null) ? Settings.defaults() : settings;
		if (applied.natural() && !applied.anySource())
		{
			applied = new Settings(true, false, applied.launchPercent(), applied.launchHours(), false, applied.hypePercent(), applied.hypeHalfLifeDays(), true, applied.baselinePerDay(), applied.prime(), applied.primeFrom(), applied.primeTo(), applied.primeFactor(), applied.night(), applied.nightFrom(), applied.nightTo(), applied.nightFactor(), applied.weekend(), applied.weekendFactor(), applied.friends(), applied.friendChance(), applied.friendMax(), false, applied.surgesPerWeek(), applied.surgeMin(), applied.surgeMax(), applied.surgeHours());
			LOGGER.warning("LivingPopulation: ArrivalMode Natural has the launch wave, hype fade, baseline and surges all off; using the baseline of " + applied.baselinePerDay() + " bots a day.");
		}
		if (applied.natural() && applied.baseline() && !applied.launch() && !applied.hype() && !applied.surges() && (applied.baselinePerDay() <= 0.0))
		{
			LOGGER.warning("LivingPopulation: ArrivalMode Natural with ArrivalBaselinePerDay 0 and no other source: no new bots will arrive.");
		}
		_settings = applied;
	}

	/** @return the settings in use */
	public static Settings settings()
	{
		return _settings;
	}

	/**
	 * Reads an hour window such as "18-23" (inclusive, may wrap past midnight like "22-3").
	 * @param text the text
	 * @param from the first hour when the text cannot be read
	 * @param to the last hour when the text cannot be read
	 * @return the first and last hour
	 */
	public static int[] hours(String text, int from, int to)
	{
		if (text != null)
		{
			final String[] parts = text.trim().split("\\s*-\\s*");
			if (parts.length == 2)
			{
				try
				{
					final int a = Integer.parseInt(parts[0]);
					final int b = Integer.parseInt(parts[1]);
					if ((a >= 0) && (a <= 23) && (b >= 0) && (b <= 23))
					{
						return new int[]
						{
							a,
							b
						};
					}
				}
				catch (NumberFormatException e)
				{
					// falls back below
				}
			}
			LOGGER.warning("LivingPopulation: hour window \"" + text + "\" is not like 18-23; using " + from + "-" + to + ".");
		}
		return new int[]
		{
			from,
			to
		};
	}

	/**
	 * Reads a size range such as "10-30" (or a single number).
	 * @param text the text
	 * @param min the smallest when the text cannot be read
	 * @param max the largest when the text cannot be read
	 * @return the smallest and largest
	 */
	public static int[] range(String text, int min, int max)
	{
		if (text != null)
		{
			final String[] parts = text.trim().split("\\s*-\\s*");
			try
			{
				final int a = Integer.parseInt(parts[0]);
				final int b = (parts.length > 1) ? Integer.parseInt(parts[1]) : a;
				return new int[]
				{
					Math.min(a, b),
					Math.max(a, b)
				};
			}
			catch (NumberFormatException e)
			{
				LOGGER.warning("LivingPopulation: size range \"" + text + "\" is not like 10-30; using " + min + "-" + max + ".");
			}
		}
		return new int[]
		{
			min,
			max
		};
	}

	/** @return whether the hour lies in the inclusive window, which may wrap past midnight */
	static boolean within(int hour, int from, int to)
	{
		return (from <= to) ? ((hour >= from) && (hour <= to)) : ((hour >= from) || (hour <= to));
	}

	/** @return the plain time of day factor at this hour: prime time wins over the night lull where the two overlap */
	static double rawHourFactor(Settings s, int hour)
	{
		if (s.prime() && within(hour, s.primeFrom(), s.primeTo()))
		{
			return s.primeFactor();
		}
		if (s.night() && within(hour, s.nightFrom(), s.nightTo()))
		{
			return s.nightFactor();
		}
		return 1.0;
	}

	/**
	 * The time of day factor, divided by its day average, so a whole day brings the same number of bots with or without the
	 * prime time and night switches; only when in the day they come changes.
	 * @param s the settings
	 * @param hour the sim hour of the day
	 * @return the factor (1 with both switches off)
	 */
	public static double hourFactor(Settings s, int hour)
	{
		double sum = 0.0;
		for (int h = 0; h < 24; h++)
		{
			sum += rawHourFactor(s, h);
		}
		return (sum <= 0.0) ? 0.0 : (rawHourFactor(s, hour) * 24.0) / sum;
	}

	/** @return the weekend factor on Saturday and Sunday, else 1 */
	public static double dayFactor(Settings s, DayOfWeek day)
	{
		return (s.weekend() && ((day == DayOfWeek.SATURDAY) || (day == DayOfWeek.SUNDAY))) ? s.weekendFactor() : 1.0;
	}

	/**
	 * The launch wave's rate: falls in a straight line from twice its average at the opening to 0 at its end, so most of it comes early.
	 * @return bots an hour
	 */
	static double launchRate(Settings s, int target, long age)
	{
		if (!s.launch() || (age < 0L))
		{
			return 0.0;
		}
		final double hours = age / (double) HOUR_MS;
		if (hours >= s.launchHours())
		{
			return 0.0;
		}
		final double total = (target * s.launchPercent()) / 100.0;
		return ((2.0 * total) / s.launchHours()) * (1.0 - (hours / s.launchHours()));
	}

	/** @return the hype fade's rate in bots an hour, before the time of day and weekend factors; it starts when the launch wave ends */
	static double hypeRate(Settings s, int target, long age)
	{
		if (!s.hype())
		{
			return 0.0;
		}
		final double since = (age - (s.launch() ? (long) (s.launchHours() * HOUR_MS) : 0L)) / (double) DAY_MS;
		if (since < 0.0)
		{
			return 0.0;
		}
		final double total = (target * s.hypePercent()) / 100.0;
		final double perDayAtStart = (total * Math.log(2.0)) / s.hypeHalfLifeDays(); // the area under the fade is the total
		return (perDayAtStart * Math.pow(0.5, since / s.hypeHalfLifeDays())) / 24.0;
	}

	/**
	 * One surge.
	 * @param start when it starts (sim time)
	 * @param end when it ends
	 * @param size how many bots it brings
	 */
	public record Surge(long start, long end, int size)
	{
		/** @return its rate while it lasts, in bots an hour */
		public double rate()
		{
			return (size * (double) HOUR_MS) / Math.max(1L, end - start);
		}
	}

	/**
	 * The surges of one sim week since the opening, drawn from a random source seeded by the opening and the week, so the same
	 * world always gets the same ones (a restart finds them again; a new world gets new ones). None in the launch wave.
	 * @param s the settings
	 * @param opening the world's opening (sim time)
	 * @param week the week since the opening, from 0
	 * @return the week's surges, by start
	 */
	public static List<Surge> surges(Settings s, long opening, long week)
	{
		final List<Surge> list = new ArrayList<>();
		if (!s.surges() || (s.surgesPerWeek() <= 0.0) || (week < 0L))
		{
			return list;
		}
		final Random random = new Random((opening * 31L) ^ ((week + 1L) * 1_000_003L) ^ 0x5DEECE66DL);
		final int count = poisson(s.surgesPerWeek(), random);
		final long launchEnd = opening + (s.launch() ? (long) (s.launchHours() * HOUR_MS) : 0L);
		for (int index = 0; index < count; index++)
		{
			final long start = opening + (week * WEEK_MS) + (long) (random.nextDouble() * WEEK_MS);
			final int size = s.surgeMin() + random.nextInt((s.surgeMax() - s.surgeMin()) + 1);
			if (start >= launchEnd)
			{
				list.add(new Surge(start, start + (long) (s.surgeHours() * HOUR_MS), size));
			}
		}
		list.sort((a, b) -> Long.compare(a.start(), b.start()));
		return list;
	}

	/** @return the surge running at this time, or null */
	public static Surge surgeAt(Settings s, long opening, long now)
	{
		final long week = Math.floorDiv(now - opening, WEEK_MS);
		for (long w = week - 1L; w <= week; w++) // a surge late in last week can still run
		{
			for (Surge surge : surges(s, opening, w))
			{
				if ((now >= surge.start()) && (now < surge.end()))
				{
					return surge;
				}
			}
		}
		return null;
	}

	/**
	 * How many bots an hour arrive at this moment, all parts together.
	 * @param s the settings
	 * @param target PopulationSize
	 * @param opening the world's opening (sim time)
	 * @param now the sim time
	 * @param zone the time zone of the sim calendar
	 * @return bots an hour
	 */
	public static double ratePerHour(Settings s, int target, long opening, long now, ZoneId zone)
	{
		final long age = now - opening;
		final ZonedDateTime at = Instant.ofEpochMilli(now).atZone(zone);
		double steady = hypeRate(s, target, age) + (s.baseline() ? (s.baselinePerDay() / 24.0) : 0.0);
		steady *= hourFactor(s, at.getHour()) * dayFactor(s, at.getDayOfWeek());
		final Surge surge = surgeAt(s, opening, now);
		return launchRate(s, target, age) + steady + ((surge == null) ? 0.0 : surge.rate());
	}

	/** @return the average size of one arrival: 1 alone, more with friend groups */
	static double meanGroup(Settings s)
	{
		return s.friends() ? (1.0 + ((s.friendChance() / 100.0) * (((2.0 + s.friendMax()) / 2.0) - 1.0))) : 1.0;
	}

	/**
	 * Rolls the arrivals of one resolver tick.
	 * @param s the settings
	 * @param target PopulationSize
	 * @param missing how many bots the world is short (never more arrive)
	 * @param opening the world's opening (sim time)
	 * @param now the sim time
	 * @param stepMs the sim time this tick stands for
	 * @param zone the time zone of the sim calendar
	 * @param random the random source
	 * @return the arrivals, one entry per group with its size (1 = alone); empty for none
	 */
	public static List<Integer> roll(Settings s, int target, int missing, long opening, long now, long stepMs, ZoneId zone, Random random)
	{
		final List<Integer> groups = new ArrayList<>();
		if ((missing <= 0) || (stepMs <= 0L))
		{
			return groups;
		}
		final double expected = (ratePerHour(s, target, opening, now, zone) * stepMs) / HOUR_MS;
		final int arrivals = poisson(expected / meanGroup(s), random); // groups bring more than one each, so fewer arrivals keep the total
		int left = missing;
		for (int index = 0; (index < arrivals) && (left > 0); index++)
		{
			int size = 1;
			if (s.friends() && ((random.nextDouble() * 100.0) < s.friendChance()))
			{
				size = 2 + random.nextInt(s.friendMax() - 1);
			}
			size = Math.min(size, left);
			groups.add(size);
			left -= size;
		}
		return groups;
	}

	/** @return a Poisson draw with this mean (a normal approximation above 60) */
	static int poisson(double mean, Random random)
	{
		if (mean <= 0.0)
		{
			return 0;
		}
		if (mean > 60.0)
		{
			return (int) Math.max(0L, Math.round(mean + (Math.sqrt(mean) * random.nextGaussian())));
		}
		final double limit = Math.exp(-mean);
		double product = random.nextDouble();
		int count = 0;
		while (product > limit)
		{
			product *= random.nextDouble();
			count++;
		}
		return count;
	}

	private static double clamp(double value, double min, double max)
	{
		return Double.isNaN(value) ? min : Math.max(min, Math.min(max, value));
	}

	private static int hour(int value)
	{
		return Math.max(0, Math.min(23, value));
	}
}
