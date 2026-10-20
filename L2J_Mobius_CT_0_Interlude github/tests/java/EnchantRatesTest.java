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

import org.l2jmobius.gameserver.config.EnchantRates;

/**
 * Standalone (no JUnit, no game server) regression harness for {@link EnchantRates}, the parsing and lookup behind the
 * EnchantSkillRates and EnchantRate* settings in Player.ini.
 *
 * <p>Run from the project root ("L2J_Mobius_CT_0_Interlude github"):
 * <pre>
 *   javac -d build/test-classes \
 *         "java/org/l2jmobius/gameserver/config/EnchantRates.java" \
 *         "tests/java/EnchantRatesTest.java"
 *   java -cp build/test-classes EnchantRatesTest
 * </pre>
 * Exit code is 0 when every check passes, 1 otherwise.
 */
public class EnchantRatesTest
{
	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		testParse();
		testOverride();
		testSkillStep();

		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}

	private static void testParse()
	{
		truth(EnchantRates.parse(null) == null, "null is off");
		truth(EnchantRates.parse("") == null, "blank is off");
		truth(EnchantRates.parse("   ") == null, "spaces are off");
		eq(1, EnchantRates.parse("100").length, "one number is one entry");
		eq(100, EnchantRates.parse("100")[0], "one number keeps its value");
		eq(3, EnchantRates.parse("100, 80,0").length, "list length ignores spaces");
		eq(80, EnchantRates.parse("100, 80,0")[1], "list keeps order and values");
		truth(EnchantRates.parse("101") == null, "over 100 switches the setting off");
		truth(EnchantRates.parse("-1") == null, "negative switches the setting off");
		truth(EnchantRates.parse("50,abc") == null, "one bad token switches the whole list off");
		truth(EnchantRates.parse("50,,60") == null, "an empty token switches the list off");
	}

	private static void testOverride()
	{
		eq(66, EnchantRates.override(null, 3, 66), "no setting keeps the datapack chance");
		eq(100, EnchantRates.override(new int[] { 100 }, 0, 66), "one number covers the first level");
		eq(100, EnchantRates.override(new int[] { 100 }, 29, 66), "one number covers every level");
		eq(80, EnchantRates.override(new int[] { 100, 80 }, 1, 66), "list picks its own level");
		eq(66, EnchantRates.override(new int[] { 100, 80 }, 2, 66), "level past the list keeps the datapack chance");
		eq(66, EnchantRates.override(new int[] { 100, 80 }, -1, 66), "negative level keeps the datapack chance");

		final int[] full = new int[16];
		java.util.Arrays.fill(full, 100);
		full[15] = 40;
		eq(40, (long) EnchantRates.itemChance(full, 15, 0), "+15 to +16 uses entry 15");
		eq(40, (long) EnchantRates.itemChance(full, 16, 0), "above +16 repeats the +15 rate");
		eq(40, (long) EnchantRates.itemChance(full, 29, 0), "far above repeats the +15 rate");
		eq(100, (long) EnchantRates.itemChance(full, 14, 0), "below +15 is unchanged");
		eq(0, (long) EnchantRates.itemChance(new int[] { 100, 80 }, 16, 0), "short list leaves high levels on the datapack");
		eq(7, (long) EnchantRates.itemChance(null, 20, 7), "no setting keeps the datapack");
		eq(100, (long) EnchantRates.itemChance(new int[] { 100 }, 20, 0), "one number covers high levels");
		eq(665, Math.round(EnchantRates.itemChance(null, 3, 66.5) * 10), "a fractional datapack chance is kept");
		eq(665, Math.round(EnchantRates.itemChance(new int[] { 100, 80 }, 5, 66.5) * 10), "a fractional chance past a short list is kept");
	}

	private static void testSkillStep()
	{
		eq(1, EnchantRates.skillStep(101), "route 1 starts at step 1");
		eq(30, EnchantRates.skillStep(130), "route 1 ends at step 30");
		eq(1, EnchantRates.skillStep(141), "route 2 starts at step 1");
		eq(30, EnchantRates.skillStep(170), "route 2 ends at step 30");
		eq(1, EnchantRates.skillStep(201), "route 3 starts at step 1");
		eq(30, EnchantRates.skillStep(230), "route 3 ends at step 30");
		eq(0, EnchantRates.skillStep(99), "a normal skill level is not an enchant step");
		eq(0, EnchantRates.skillStep(131), "between routes is not an enchant step");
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
