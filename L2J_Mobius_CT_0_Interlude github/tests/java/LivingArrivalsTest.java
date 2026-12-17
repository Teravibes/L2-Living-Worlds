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

import java.time.DayOfWeek;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Random;

import org.l2jmobius.gameserver.livingpop.LivingArrivals;
import org.l2jmobius.gameserver.livingpop.LivingArrivals.Settings;

/**
 * Natural arrival of new living bots (FPC-697): the launch wave, hype fade, baseline, time of day, weekend, friend groups and
 * surges, each with its own switch, and the same surges after a restart.
 */
public class LivingArrivalsTest
{
	private static int checks = 0;
	private static int failures = 0;
	private static final ZoneId UTC = ZoneOffset.UTC;
	private static final long HOUR = 3_600_000L;
	private static final long TICK = 30_000L;

	public static void main(String[] args)
	{
		final Settings d = Settings.defaults();
		truth(!d.natural(), "Fixed is the default mode");
		final Settings on = with(d, true, true, true, true, true, true, true, true);
		// A Monday at 00:00 UTC as the opening.
		final long open = ZonedDateTime.of(2026, 12, 14, 0, 0, 0, 0, UTC).toInstant().toEpochMilli();

		// Totals over simulated time, ticks of 30 s.
		final int[] launchOnly = simulate(with(d, true, true, false, false, false, false, false, false), 500, open, 24, 1);
		near(200, launchOnly[0], 30, "launch wave alone: about 40% of 500 on the first day");
		truth(launchOnly[1] > launchOnly[0] / 2, "launch wave: most of it in the first 3 hours");

		final int[] everything = simulateDays(on, 500, open, 7, 2);
		truth((everything[0] > 150) && (everything[0] <= 500), "all parts: a big first day (" + everything[0] + ")");
		truth(everything[6] < everything[0], "all parts: day 7 brings fewer than day 1");
		int week = 0;
		for (int day : everything)
		{
			week += day;
		}
		truth(week <= 500, "never more than the population size");

		final int[] noSources = simulate(with(d, true, false, false, false, false, false, false, false), 500, open, 48, 3);
		eq(0, noSources[0], "every source off in the settings themselves: nobody arrives");
		LivingArrivals.configure(with(d, true, false, false, false, false, false, false, false));
		truth(LivingArrivals.settings().baseline(), "configure falls back to the baseline when every source is off");
		LivingArrivals.configure(Settings.defaults());

		// Baseline alone, a long run, about its per-day number.
		final int[] base = simulateDays(with(d, true, false, false, true, false, false, false, false), 5000, open, 20, 4);
		int sum = 0;
		for (int day : base)
		{
			sum += day;
		}
		near(15 * 20, sum, 60, "baseline: about 15 a day");

		// Time of day: a day's average stays 1.
		double day = 0.0;
		for (int h = 0; h < 24; h++)
		{
			day += LivingArrivals.hourFactor(on, h);
		}
		near(24.0, day, 0.001, "time of day factors average 1 over a day");
		truth(LivingArrivals.hourFactor(on, 20) > LivingArrivals.hourFactor(on, 12), "prime time above midday");
		truth(LivingArrivals.hourFactor(on, 4) < LivingArrivals.hourFactor(on, 12), "night below midday");
		final Settings flat = with(d, true, false, false, true, false, false, false, false);
		near(1.0, LivingArrivals.hourFactor(flat, 4), 0.0001, "prime time and night off: flat day");
		eq(1.5, LivingArrivals.dayFactor(on, DayOfWeek.SATURDAY), "weekend bump on Saturday");
		eq(1.0, LivingArrivals.dayFactor(on, DayOfWeek.WEDNESDAY), "no bump midweek");
		eq(1.0, LivingArrivals.dayFactor(flat, DayOfWeek.SUNDAY), "weekend off: no bump");
		truth(LivingArrivals.hourFactor(with(d, true, false, false, true, true, false, false, false), 23) > 1.0, "prime time alone works");
		final int[] wrap = LivingArrivals.hours("22-3", 0, 0);
		eq(22, wrap[0], "wrapping window read");
		final Settings wrapped = new Settings(true, false, 0, 6, false, 0, 3, true, 15, true, 22, 3, 2.0, false, 2, 8, 0.3, false, 1.5, false, 25, 4, false, 1, 10, 30, 2);
		truth(LivingArrivals.hourFactor(wrapped, 1) > LivingArrivals.hourFactor(wrapped, 12), "a window past midnight covers 1 am");
		eq(18, LivingArrivals.hours("bad", 18, 23)[0], "a bad window falls back");
		eq(30, LivingArrivals.range("10-30", 1, 2)[1], "size range read");

		// Friend groups.
		final Random random = new Random(5);
		int groups = 0;
		int bots = 0;
		for (int i = 0; i < 2000; i++)
		{
			for (int size : LivingArrivals.roll(with(d, true, false, false, true, false, false, false, true), 500, 500, open, open + (i * TICK), 10L * HOUR, UTC, random))
			{
				truth((size >= 1) && (size <= 4), "group size 1 to 4");
				groups += (size > 1) ? 1 : 0;
				bots += size;
			}
		}
		truth(groups > 0, "friends arrive in groups (" + groups + ")");
		near(15.0 * (10.0 / 24.0) * 2000, bots, 400, "groups keep the total the same");
		final List<Integer> capped = LivingArrivals.roll(on, 500, 3, open, open, HOUR, UTC, new Random(1));
		truth(capped.stream().mapToInt(Integer::intValue).sum() <= 3, "never more than missing");

		// Surges: none with the switch off, same ones on the same world (a restart), none in the launch wave.
		final Settings surgy = new Settings(true, true, 40, 6, false, 0, 3, false, 0, false, 18, 23, 1, false, 2, 8, 1, false, 1, false, 0, 4, true, 3.0, 10, 30, 2);
		final List<LivingArrivals.Surge> first = LivingArrivals.surges(surgy, open, 1);
		final List<LivingArrivals.Surge> again = LivingArrivals.surges(surgy, open, 1);
		eq(first, again, "a restart finds the same surges");
		truth(!LivingArrivals.surges(surgy, open + 1000L, 1).equals(first) || first.isEmpty(), "a new world gets other surges");
		eq(0, LivingArrivals.surges(with(d, true, true, false, false, false, false, false, false), open, 1).size(), "surges off: none");
		for (int w = 0; w < 20; w++)
		{
			for (LivingArrivals.Surge surge : LivingArrivals.surges(surgy, open, w))
			{
				truth(surge.start() >= open + (6 * HOUR), "no surge in the launch wave");
				truth((surge.size() >= 10) && (surge.size() <= 30), "surge size in range");
			}
		}
		int surgeBots = 0;
		final Random sr = new Random(9);
		for (long t = open + (6 * HOUR); t < open + (20L * 7 * 24 * HOUR); t += TICK)
		{
			surgeBots += LivingArrivals.roll(surgy, 100_000, 100_000, open, t, TICK, UTC, sr).stream().mapToInt(Integer::intValue).sum();
		}
		near(3.0 * 20 * 20, surgeBots, 300, "surges alone: about 3 a week of about 20");

		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	/** Natural settings with the defaults' numbers and these switches. */
	private static Settings with(Settings d, boolean natural, boolean launch, boolean hype, boolean baseline, boolean prime, boolean night, boolean weekend, boolean friends)
	{
		return new Settings(natural, launch, d.launchPercent(), d.launchHours(), hype, d.hypePercent(), d.hypeHalfLifeDays(), baseline, d.baselinePerDay(), prime, d.primeFrom(), d.primeTo(), d.primeFactor(), night, d.nightFrom(), d.nightTo(), d.nightFactor(), weekend, d.weekendFactor(), friends, d.friendChance(), d.friendMax(), false, d.surgesPerWeek(), d.surgeMin(), d.surgeMax(), d.surgeHours());
	}

	/** @return bots born in the whole run and in its first 3 hours */
	private static int[] simulate(Settings s, int target, long open, int hours, long seed)
	{
		final Random random = new Random(seed);
		int total = 0;
		int early = 0;
		for (long t = open; t < open + (hours * HOUR); t += TICK)
		{
			final int born = LivingArrivals.roll(s, target, target - total, open, t, TICK, UTC, random).stream().mapToInt(Integer::intValue).sum();
			total += born;
			if (t < open + (3 * HOUR))
			{
				early += born;
			}
		}
		return new int[]
		{
			total,
			early
		};
	}

	/** @return bots born on each day */
	private static int[] simulateDays(Settings s, int target, long open, int days, long seed)
	{
		final Random random = new Random(seed);
		final int[] perDay = new int[days];
		int total = 0;
		for (long t = open; t < open + (days * 24 * HOUR); t += TICK)
		{
			final int born = LivingArrivals.roll(s, target, target - total, open, t, TICK, UTC, random).stream().mapToInt(Integer::intValue).sum();
			total += born;
			perDay[(int) ((t - open) / (24 * HOUR))] += born;
		}
		System.out.println("  per day: " + java.util.Arrays.toString(perDay));
		return perDay;
	}

	private static void truth(boolean condition, String what)
	{
		checks++;
		if (!condition)
		{
			failures++;
			System.out.println("FAIL: " + what);
		}
	}

	private static void eq(Object expected, Object actual, String what)
	{
		truth(java.util.Objects.equals(expected, actual), what + " (expected " + expected + ", got " + actual + ")");
	}

	private static void near(double expected, double actual, double slack, String what)
	{
		truth(Math.abs(expected - actual) <= slack, what + " (expected about " + expected + ", got " + actual + ")");
	}
}
