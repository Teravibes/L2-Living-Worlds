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

import java.util.List;
import java.util.Map;

import org.l2jmobius.gameserver.livingpop.StorePacing;

/** Bots at players' stores, the pace and haggle room (FPC-883 to FPC-889). */
public class StorePacingTest
{
	private static final long HOUR = 3_600_000L;
	private static final StorePacing.Params DEFAULTS = StorePacing.Params.defaults();

	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		testHaggle();
		testSellFloor();
		testPenaltyAndSpeed();
		testGapsFitTheTarget();
		testTrips();
		testSaveFile();
		testParamsBounds();

		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}

	private static void testHaggle()
	{
		check("fresh order haggles 5%", Math.abs(StorePacing.haggle(DEFAULTS, 0L) - 0.05) < 1e-9);
		check("half a day haggles 10%", Math.abs(StorePacing.haggle(DEFAULTS, 12L * HOUR) - 0.10) < 1e-9);
		check("a day or more haggles 15%", Math.abs(StorePacing.haggle(DEFAULTS, 72L * HOUR) - 0.15) < 1e-9);
		check("1 adena over a 100 order is fine now", StorePacing.buyCeiling(100L, StorePacing.haggle(DEFAULTS, 0L)) >= 101L);
		check("ceiling of 100 at 15% is 115", StorePacing.buyCeiling(100L, 0.15) == 115L);
		check("no order price, no ceiling", StorePacing.buyCeiling(0L, 0.15) == 0L);
		final StorePacing.Params exact = new StorePacing.Params(4L * HOUR, 0, 0, 0);
		check("0 0 0 keeps the exact price", StorePacing.buyCeiling(100L, StorePacing.haggle(exact, 48L * HOUR)) == 100L);
	}

	private static void testSellFloor()
	{
		check("fresh loot: trader price", StorePacing.sellFloor(DEFAULTS, 1200L, 1000L, 0L, 24L * HOUR) == 1200L);
		check("loot that waited the whole time: 10% under, above the vendor", StorePacing.sellFloor(DEFAULTS, 1200L, 1000L, 24L * HOUR, 24L * HOUR) == 1080L);
		check("never at the vendor price or less", StorePacing.sellFloor(new StorePacing.Params(4L * HOUR, 5, 15, 50), 1200L, 1000L, 24L * HOUR, 24L * HOUR) == 1001L);
		check("no trader price, no floor", StorePacing.sellFloor(DEFAULTS, 0L, 0L, 0L, HOUR) == 0L);
	}

	private static void testPenaltyAndSpeed()
	{
		check("buying 15% under its price: best", StorePacing.penalty(85L, 100L, 115L, true) == 0.0);
		check("buying at its ceiling: worst", StorePacing.penalty(115L, 100L, 115L, true) == 1.0);
		final double mid = StorePacing.penalty(100L, 100L, 115L, true);
		check("buying at its own price: in between", (mid > 0.0) && (mid < 1.0));
		check("selling 15% over the trader: best", StorePacing.penalty(1380L, 1200L, 1080L, false) == 0.0);
		check("selling at its floor: worst", StorePacing.penalty(1080L, 1200L, 1080L, false) == 1.0);
		check("best price waits 65%", Math.abs(StorePacing.priceFactor(0.0) - 0.65) < 1e-9);
		check("edge price waits all of it", Math.abs(StorePacing.priceFactor(1.0) - 1.0) < 1e-9);
	}

	private static void testGapsFitTheTarget()
	{
		check("one line, one bot: one lot", StorePacing.lots(40L, 40L) == 1);
		check("1000 shots, 300 a bot: 4 lots", StorePacing.lots(1000L, 300L) == 4);
		check("lots capped at 20", StorePacing.lots(1_000_000L, 1L) == 20);
		check("nothing wanted: no lots", StorePacing.lots(10L, 0L) == 0);
		long total = 0L;
		final int lots = 8;
		for (int i = 0; i < lots; i++)
		{
			total += StorePacing.gap(DEFAULTS, lots, 1.0, 0.5);
		}
		check("8 lots at the edge price clear in about the target", Math.abs(total - (4L * HOUR)) <= 60_000L);
		check("a better price clears sooner", StorePacing.gap(DEFAULTS, lots, StorePacing.priceFactor(0.0), 0.5) < StorePacing.gap(DEFAULTS, lots, 1.0, 0.5));
		check("never sooner than a minute", StorePacing.gap(DEFAULTS, 1000, 0.65, 0.0) >= StorePacing.MIN_GAP_MS);
		check("never longer than the target", StorePacing.gap(DEFAULTS, 1, 1.0, 1.0) <= (4L * HOUR));
		check("first visitor within 10 minutes", StorePacing.firstGap(DEFAULTS, 1.0) <= (10L * 60_000L));
		check("eta: lots times the gap", StorePacing.eta(3, 600_000L) == 1_800_000L);
		check("eta: nothing wanted is 0", StorePacing.eta(0, 600_000L) == 0L);
	}

	private static void testTrips()
	{
		check("a 150 fee fits 10 at 100 each under a 115 ceiling", StorePacing.worthTrip(true, 10L, 100L, 115L, 150L));
		check("but not a 200 fee", !StorePacing.worthTrip(true, 10L, 100L, 115L, 200L));
		check("a seller needs the price over its floor to pay the fee", StorePacing.worthTrip(false, 5L, 1300L, 1200L, 500L) && !StorePacing.worthTrip(false, 5L, 1300L, 1200L, 501L));
		check("free trips always pay when the price works", StorePacing.worthTrip(true, 1L, 100L, 100L, 0L));
		check("no count, no trip", !StorePacing.worthTrip(true, 0L, 100L, 115L, 0L));
	}

	private static void testSaveFile()
	{
		final StorePacing.Schedule schedule = new StorePacing.Schedule(268_435_457, true, 1_000L, 2_000L);
		schedule.traded = 12L;
		schedule.lots = 3;
		schedule.gapMs = 900_000L;
		schedule.seenAt = 1_767_000_000_000L;
		final StorePacing.Trip trip = new StorePacing.Trip(42L, 268_435_457, "Town of Giran", true, 1835, 1_767_000_600_000L);
		final String text = StorePacing.encode(List.of(schedule), List.of(trip));
		final Map<Integer, StorePacing.Schedule> schedules = StorePacing.map();
		final Map<Long, StorePacing.Trip> trips = StorePacing.map();
		StorePacing.decode(text + "garbage line\nS\tbad\n", schedules, trips);
		final StorePacing.Schedule back = schedules.get(268_435_457);
		check("schedule comes back", (back != null) && back.sell && (back.openedAt == 1_000L) && (back.nextAt == 2_000L) && (back.traded == 12L) && (back.lots == 3) && (back.gapMs == 900_000L) && (back.seenAt == 1_767_000_000_000L));
		check("trip comes back, town with spaces whole", trip.equals(trips.get(42L)));
		check("bad lines skipped", (schedules.size() == 1) && (trips.size() == 1));
		StorePacing.decode(null, schedules, trips);
		check("no file: nothing", schedules.isEmpty() && trips.isEmpty());
	}

	private static void testParamsBounds()
	{
		final StorePacing.Params wild = new StorePacing.Params(500L * HOUR, -5, 99, 99);
		check("target capped at 48 hours", wild.targetMs() == (48L * HOUR));
		check("haggle min at least 0", wild.haggleMinPercent() == 0);
		check("haggle max at most 50", wild.haggleMaxPercent() == 50);
		check("discount at most 50", wild.discountMaxPercent() == 50);
		final StorePacing.Params swapped = new StorePacing.Params(0L, 20, 10, 0);
		check("target at least an hour", swapped.targetMs() == HOUR);
		check("max never under min", swapped.haggleMaxPercent() == 20);
	}

	private static void check(String what, boolean ok)
	{
		checks++;
		if (!ok)
		{
			failures++;
			System.out.println("FAIL: " + what);
		}
	}
}
