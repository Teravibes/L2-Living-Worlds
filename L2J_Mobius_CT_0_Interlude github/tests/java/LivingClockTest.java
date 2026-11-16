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


import org.l2jmobius.gameserver.livingpop.LivingClock;
import org.l2jmobius.gameserver.livingpop.MammonRotation;

/**
 * The Living Population sim clock: real time at speed 1, stepped above it, never backwards across a speed change or a
 * restart (restore of the saved offset).
 */
public class LivingClockTest
{
	private static int checks = 0;
	private static int failures = 0;
	private static final long SLACK = 200L; // real time passing while the test runs

	public static void main(String[] args)
	{
		mammonRotation();
		final long t0 = LivingClock.now();
		near(System.currentTimeMillis(), t0, "speed 1 starts at real time");
		LivingClock.step(60_000L);
		near(System.currentTimeMillis(), LivingClock.now(), "a step does nothing at speed 1");

		eq(10, LivingClock.setSpeed(10), "speed 10 is taken");
		final long start = LivingClock.now();
		truth(start >= t0, "switching to 10x does not move the clock back");
		for (int i = 0; i < 10; i++)
		{
			LivingClock.step(30_000L);
		}
		eq(start + 300_000L, LivingClock.now(), "ten steps of 30s move the sim clock exactly 5 minutes, whatever real time did");
		near(300_000L, LivingClock.offset(), "the saved offset is 5 minutes ahead");

		final long before = LivingClock.now();
		eq(1, LivingClock.setSpeed(1), "back to speed 1");
		truth(LivingClock.now() >= before, "back to real time keeps the clock where it was");
		near(System.currentTimeMillis() + 300_000L, LivingClock.now(), "and it then follows real time 5 minutes ahead");

		final long ahead = LivingClock.now();
		LivingClock.restore(0L);
		truth(LivingClock.now() >= ahead, "restoring an older, smaller offset never moves the clock back");
		LivingClock.restore(600_000L);
		near(System.currentTimeMillis() + 600_000L, LivingClock.now(), "a restart restores a larger saved offset");

		eq(100, LivingClock.MAX_SPEED, "the highest speed is 100");
		eq(100, LivingClock.setSpeed(100), "100x is taken");
		eq(LivingClock.MAX_SPEED, LivingClock.setSpeed(500), "speed is capped");
		LivingClock.restore(900_000L);
		near(System.currentTimeMillis() + 900_000L, LivingClock.now(), "a saved offset is restored above speed 1 too");
		final long stepped = LivingClock.now();
		LivingClock.step(-5L);
		eq(stepped, LivingClock.now(), "a negative step is ignored");
		eq(1, LivingClock.setSpeed(0), "speed below 1 means real time");

		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}

	private static void near(long expected, long actual, String what)
	{
		truth(Math.abs(expected - actual) <= SLACK, what + " (expected about " + expected + ", got " + actual + ")");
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

	/** The Mammon rotation on the sim clock follows the stock auto-spawn rule: a move every respawn delay, gone 1 s before the despawn delay. */
	private static void mammonRotation()
	{
		final java.util.Random rng = new java.util.Random(1);
		final MammonRotation.State start = new MammonRotation.State(0, 0L, 3_600_000L);
		final MammonRotation.State in = MammonRotation.step(start, 3_599_999L, 3_600_000L, 4, false, rng);
		truth(in == start, "no move before the respawn delay has passed");
		final MammonRotation.State after = MammonRotation.step(start, 7_200_000L, 3_600_000L, 4, false, rng);
		truth((after.index() == 2) && (after.shownAt() == 7_200_000L) && (after.nextAt() == 10_800_000L), "two delays passed: two moves in order, shown since the last one");
		truth(MammonRotation.shown(after, 7_200_000L + 1_000_000L, 1_800_000L), "shown within the despawn delay");
		truth(!MammonRotation.shown(after, 7_200_000L + 1_799_000L, 1_800_000L), "gone 1 s before the despawn delay, as the stock despawner");
		truth(MammonRotation.step(new MammonRotation.State(3, 0L, 3_600_000L), 3_600_000L, 3_600_000L, 4, false, rng).index() == 0, "in order, it wraps to the first location");
	}
}
