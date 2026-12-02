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

import org.l2jmobius.gameserver.modules.OutcomeResist;

/** The resisted matching behind ModuleDamage.outcome: same attacker, target and skill, read once. Pure class, no server. */
public class OutcomeResistTest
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

	public static void main(String[] args)
	{
		final Object attacker = new Object();
		final Object target = new Object();
		final Object skill = new Object();

		check("nothing marked is not resisted", !OutcomeResist.take(attacker, target, skill));

		OutcomeResist.mark(attacker, target, skill);
		check("same triple is resisted", OutcomeResist.take(attacker, target, skill));
		check("cleared after one read", !OutcomeResist.take(attacker, target, skill));

		OutcomeResist.mark(attacker, target, skill);
		check("different target is not resisted", !OutcomeResist.take(attacker, new Object(), skill));
		check("a mismatching read still clears", !OutcomeResist.take(attacker, target, skill));

		OutcomeResist.mark(attacker, target, skill);
		check("different skill is not resisted", !OutcomeResist.take(attacker, target, null));

		OutcomeResist.mark(attacker, target, null);
		check("null skill (auto attack) matches only null", OutcomeResist.take(attacker, target, null));

		if (failures > 0)
		{
			System.out.println(failures + " failure(s)");
			System.exit(1);
		}
		System.out.println("OutcomeResistTest: all passed");
	}
}
