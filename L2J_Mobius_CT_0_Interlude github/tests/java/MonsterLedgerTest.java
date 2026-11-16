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
import java.util.Random;

import org.l2jmobius.gameserver.livingpop.ColdBosses;
import org.l2jmobius.gameserver.livingpop.MonsterLedger;
import org.l2jmobius.gameserver.livingpop.SimGameClock;

/**
 * The cold sim's sim-time monster ledger (SimSpeed above 1): when a killed monster is back (corpse time, the spawn's fixed or min/max respawn delay, the two
 * 1 s task polls), dead or alive and in the world's lists by sim time, cleared when the speed goes back to 1; and the game clock on sim time.
 */
public class MonsterLedgerTest
{
	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		testFixedDelay();
		testRandomDelay();
		testDeadAndListedByTime();
		testNoRespawn();
		testReviveAndClear();
		testPeriodCap();
		testSeeded();
		testGameClock();
		testBossDelays();

		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}

	/** A fixed delay: back after the corpse time plus the delay, plus at most the two 1 s polls (not the delay alone, not 0). */
	static void testFixedDelay()
	{
		final long now = 1_000_000L;
		boolean inRange = true;
		long earliest = Long.MAX_VALUE;
		for (int seed = 0; seed < 500; seed++)
		{
			final MonsterLedger<String> ledger = new MonsterLedger<>();
			final long alive = ledger.kill("m", 1, now, 7_000L, true, 30_000L, 30_000L, MonsterLedger.NEVER, MonsterLedger.NEVER, new Random(seed));
			final long floor = now + 7_000L + 30_000L;
			inRange &= (alive > floor) && (alive <= (floor + 2_000L)); // each poll finds it 1 to 1,000 ms late
			earliest = Math.min(earliest, alive);
		}
		truth(inRange, "a 30 s fixed delay and a 7 s corpse bring it back 37 s plus the two polls after the kill, never sooner");
		truth(earliest > (now + 37_000L), "never at or before kill + corpse + delay");
		eq(now + 7_000L + 1 + 30_000L + 1, new MonsterLedger<String>().kill("m", 1, now, 7_000L, true, 30_000L, 30_000L, MonsterLedger.NEVER, MonsterLedger.NEVER, new Scripted(0, 0)), "with both polls at 1 ms it is exactly kill + corpse + delay + 2 ms");
		eq(now + 7_000L + 1_000 + 30_000L + 1_000, new MonsterLedger<String>().kill("m", 1, now, 7_000L, true, 30_000L, 30_000L, MonsterLedger.NEVER, MonsterLedger.NEVER, new Scripted(999, 999)), "and with both at 1,000 ms it is 2 s later");
	}

	/** A random that answers nextInt(bound) from a script (value modulo bound is not applied: a value past the bound is a test bug), then zeros. */
	private static final class Scripted extends Random
	{
		private final int[] _values;
		private int _next;

		Scripted(int... values)
		{
			_values = values;
		}

		@Override
		public int nextInt(int bound)
		{
			final int value = (_next < _values.length) ? _values[_next++] : 0;
			if (value >= bound)
			{
				throw new IllegalStateException("scripted " + value + " for bound " + bound);
			}
			return value;
		}
	}

	/** A min/max delay is a draw between them, both ends included (Rnd.get is inclusive); min == max is the fixed delay and rolls no delay. */
	static void testRandomDelay()
	{
		// the order of the host random's draws: decay poll, delay, respawn poll
		final long shortest = new MonsterLedger<String>().kill("m", 1, 0L, 7_000L, true, 10_000L, 10_004L, MonsterLedger.NEVER, MonsterLedger.NEVER, new Scripted(0, 0, 0));
		eq(7_000L + 1 + 10_000L + 1, shortest, "the lowest draws: corpse + 1 ms poll + minimum delay + 1 ms poll");
		final long longest = new MonsterLedger<String>().kill("m", 1, 0L, 7_000L, true, 10_000L, 10_004L, MonsterLedger.NEVER, MonsterLedger.NEVER, new Scripted(999, 4, 999));
		eq(7_000L + 1_000 + 10_004L + 1_000, longest, "the highest draws: the maximum delay is reachable (inclusive), and the polls add up to 1 s each");
		eq(10_000L + 2, MonsterLedger.aliveAt(0L, true, 10_000L, 10_000L, new Scripted(1)), "min == max rolls only the poll");
		final Random rng = new Random(7);
		boolean inside = true;
		for (int i = 0; i < 20_000; i++)
		{
			final long delay = MonsterLedger.aliveAt(0L, true, 10_000L, 40_000L, rng);
			inside &= (delay >= 10_001L) && (delay <= 41_000L);
		}
		truth(inside, "a random delay of 10 to 40 s lands between 10 s and 40 s plus the poll");
	}

	static void testDeadAndListedByTime()
	{
		final MonsterLedger<String> ledger = new MonsterLedger<>();
		final long now = 50_000L;
		final long alive = ledger.kill("wolf", 11, now, 7_000L, true, 20_000L, 20_000L, MonsterLedger.NEVER, MonsterLedger.NEVER, new Random(3));
		truth(!ledger.dead(99, now), "a monster it never saw is alive");
		truth(ledger.listed(99, now), "and in the world");
		truth(ledger.dead(11, now), "at the kill it is dead");
		truth(ledger.listed(11, now), "its corpse is in the world's lists");
		truth(ledger.dead(11, now + 6_999L) && ledger.listed(11, now + 6_999L), "still a corpse just before its corpse time ends");
		truth(ledger.dead(11, now + 8_001L) && !ledger.listed(11, now + 8_001L), "after the corpse decays it is gone from the world and not back yet");
		truth(ledger.dead(11, alive - 1) && !ledger.listed(11, alive - 1), "dead and gone one ms before its time");
		truth(!ledger.dead(11, alive) && ledger.listed(11, alive), "alive and in the world at its time");
		truth(ledger.revive(alive - 1).isEmpty(), "nothing is due before its time");
		eq(1, ledger.size(), "still held until it is taken out");
	}

	static void testNoRespawn()
	{
		final MonsterLedger<String> ledger = new MonsterLedger<>();
		ledger.kill("m", 5, 0L, 7_000L, false, 20_000L, 20_000L, MonsterLedger.NEVER, MonsterLedger.NEVER, new Random(1));
		truth(ledger.dead(5, Long.MAX_VALUE - 1), "a spawn that does not respawn (or no spawn) never brings it back");
		truth(ledger.revive(Long.MAX_VALUE - 1).isEmpty(), "and it is never due");
	}

	static void testReviveAndClear()
	{
		final MonsterLedger<String> ledger = new MonsterLedger<>();
		final long a = ledger.kill("a", 1, 0L, 0L, true, 10_000L, 10_000L, MonsterLedger.NEVER, MonsterLedger.NEVER, new Random(1));
		final long b = ledger.kill("b", 2, 0L, 0L, true, 60_000L, 60_000L, MonsterLedger.NEVER, MonsterLedger.NEVER, new Random(2));
		final List<String> back = ledger.revive(a);
		eq(1, back.size(), "only the one whose time came is due");
		truth("a".equals(back.get(0)), "it is the first");
		truth(!ledger.dead(1, a) && ledger.listed(1, a), "and it is out of the ledger, alive");
		truth(ledger.dead(2, b - 1), "the other is still dead");
		eq(1, ledger.clear(), "going back to speed 1 clears what the ledger held and says how many");
		truth(!ledger.dead(2, 0L) && ledger.listed(2, 0L), "after the clear the real monsters are alive: nothing is dead, whatever the time");
		eq(0, ledger.size(), "and it is empty");
	}

	/** A day-only or night-only spawn is deleted by the stock server when its period ends and spawned fresh when the next starts. */
	static void testPeriodCap()
	{
		final MonsterLedger<String> ledger = new MonsterLedger<>();
		final long alive = ledger.kill("n", 8, 0L, 7_000L, true, 600_000L, 600_000L, 100_000L, 5_000_000L, new Random(1));
		eq(5_000_000L, alive, "a respawn after the period's end is the next period's start");
		final MonsterLedger<String> inside = new MonsterLedger<>();
		final long soon = inside.kill("n", 8, 0L, 7_000L, true, 30_000L, 30_000L, 3_600_000L, 5_000_000L, new Random(1));
		truth(soon < 100_000L, "a respawn inside the period stays");
		final MonsterLedger<String> never = new MonsterLedger<>();
		eq(5_000_000L, never.kill("n", 8, 0L, 7_000L, false, 0L, 0L, 100_000L, 5_000_000L, new Random(1)), "one that would never respawn is still fresh at the next period");
	}

	static void testSeeded()
	{
		final long a = new MonsterLedger<String>().kill("m", 1, 0L, 7_000L, true, 20_000L, 40_000L, MonsterLedger.NEVER, MonsterLedger.NEVER, new Random(42));
		final long b = new MonsterLedger<String>().kill("m", 1, 0L, 7_000L, true, 20_000L, 40_000L, MonsterLedger.NEVER, MonsterLedger.NEVER, new Random(42));
		eq(a, b, "the same seed gives the same return time");
	}

	/** The sim game clock is GameTimeTaskManager's formula on sim time. */
	static void testGameClock()
	{
		final long ref = 1_700_000_000_000L - (1_700_000_000_000L % 86_400_000L); // any reference
		boolean same = true;
		for (long t = ref; t < (ref + 200_000_000L); t += 7_919L)
		{
			final long ticks = (t - ref) / 100;
			final long gameTime = (ticks % 144_000L) / 100;
			final int hour = (int) (gameTime / 60);
			same &= (SimGameClock.hour(t, ref) == hour) && (SimGameClock.isNight(t, ref) == (hour < 6));
		}
		truth(same, "hour and night match GameTimeTaskManager's formula over several game days from the reference (the stock clock never sees an earlier time)");
		truth(SimGameClock.isNight(ref, ref) && SimGameClock.isNight(ref + 3_599_999L, ref), "the first 6 game hours (1 real hour) of a game day are night");
		truth(!SimGameClock.isNight(ref + 3_600_000L, ref) && !SimGameClock.isNight(ref + 14_399_999L, ref), "and the other 18 are day");
		truth(SimGameClock.isNight(ref + 14_400_000L, ref), "the next game day starts with night, 4 real hours later");
		eq(ref + 3_600_000L, SimGameClock.periodEnd(ref + 10_000L, ref), "night ends 1 real hour into the game day");
		eq(ref + 14_400_000L, SimGameClock.periodEnd(ref + 4_000_000L, ref), "day ends at the end of the game day");
		eq(ref + 14_400_000L, SimGameClock.nextStart(true, ref + 10_000L, ref), "the next night starts with the next game day");
		eq(ref + 14_400_000L + 3_600_000L, SimGameClock.nextStart(false, ref + 4_000_000L, ref), "the next day starts an hour into the next game day");
		eq(ref + 3_600_000L, SimGameClock.nextStart(false, ref + 10_000L, ref), "from night the day starts when the night ends");
		truth(SimGameClock.night(true, false, ref + 10_000L, ref) && !SimGameClock.night(true, true, ref + 4_000_000L, ref), "above speed 1 the night is the sim clock's, whatever the real one says");
		truth(SimGameClock.night(false, true, ref + 4_000_000L, ref) && !SimGameClock.night(false, false, ref + 10_000L, ref), "at speed 1 it is the real clock's");
		eq(0, SimGameClock.hour(ref, ref), "game hour 0 at the reference midnight");
		eq(23, SimGameClock.hour(ref + 14_399_999L, ref), "game hour 23 at the end of the game day");
	}

	/** The boss respawn rules of RaidBossSpawnManager.updateStatus and the grand boss scripts, for the boss ledger. */
	static void testBossDelays()
	{
		final Random rng = new Random(11);
		boolean raidIn = true;
		boolean spread = false;
		long first = -1;
		for (int i = 0; i < 2000; i++)
		{
			final long d = ColdBosses.raidDelay(36_000_000L, 72_000_000L, 1.0, 2.0, rng);
			raidIn &= (d >= 36_000_000L) && (d <= 144_000_000L);
			if (first < 0)
			{
				first = d;
			}
			spread |= d != first;
		}
		truth(raidIn && spread, "a raid boss waits between its spawn's min delay times the min multiplier and its max delay times the max multiplier, at random");
		eq(30_000_000L, ColdBosses.raidDelay(30_000_000L, 30_000_000L, 1.0, 1.0, rng), "a fixed raid delay is that delay");
		boolean grandIn = true;
		long lowest = Long.MAX_VALUE;
		long highest = Long.MIN_VALUE;
		for (int i = 0; i < 4000; i++)
		{
			final long d = ColdBosses.grandDelay(36, 12, rng);
			grandIn &= (d >= (24 * 3_600_000L)) && (d <= (48 * 3_600_000L));
			lowest = Math.min(lowest, d);
			highest = Math.max(highest, d);
		}
		truth(grandIn && (lowest < (26 * 3_600_000L)) && (highest > (46 * 3_600_000L)), "a grand boss waits its interval hours plus or minus the random hours (36 +- 12 h: 24 to 48 h)");
		eq(36 * 3_600_000L, ColdBosses.grandDelay(36, 0, rng), "with no random part it waits the interval");
		truth("zaken_unlock".equals(ColdBosses.unlockEvent(29022)) && "Zaken".equals(ColdBosses.script(29022)) && (ColdBosses.script(1) == null), "the script and unlock event of each grand boss");
	}

	private static void eq(long expected, long actual, String what)
	{
		checks++;
		if (expected == actual)
		{
			System.out.println("  ok   " + what);
		}
		else
		{
			failures++;
			System.out.println("  FAIL " + what + " (expected " + expected + ", got " + actual + ")");
		}
	}

	private static void truth(boolean condition, String what)
	{
		checks++;
		if (condition)
		{
			System.out.println("  ok   " + what);
		}
		else
		{
			failures++;
			System.out.println("  FAIL " + what);
		}
	}
}
