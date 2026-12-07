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

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.l2jmobius.gameserver.modules.LootShareRules;

/** How the loot share rules' answers combine into one decision. Pure class, no server. */
public class ModuleLootShareTest
{
	private static int failures;

	private static void check(String name, boolean ok)
	{
		if (!ok)
		{
			failures++;
			System.out.println("FAIL: " + name);
		}
	}

	private static List<Boolean> answers(Boolean... values)
	{
		return Arrays.asList(values);
	}

	public static void main(String[] args)
	{
		check("no answers, fallback true", LootShareRules.decide(Collections.emptyList(), true));
		check("no answers, fallback false", !LootShareRules.decide(Collections.emptyList(), false));
		check("all null, fallback true", LootShareRules.decide(answers(null, null), true));
		check("all null, fallback false", !LootShareRules.decide(answers(null, null), false));
		check("one false among trues is false", !LootShareRules.decide(answers(true, false, true), true));
		check("true with nulls is true, fallback false", LootShareRules.decide(answers(null, true, null), false));
		check("false with nulls is false, fallback true", !LootShareRules.decide(answers(null, false, null), true));

		if (failures > 0)
		{
			System.out.println(failures + " failure(s)");
			System.exit(1);
		}
		System.out.println("ModuleLootShareTest: all passed");
	}
}
