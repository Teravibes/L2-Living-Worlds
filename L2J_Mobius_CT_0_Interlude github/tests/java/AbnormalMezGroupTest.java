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

import org.l2jmobius.gameserver.model.skill.AbnormalType;

/**
 * Standalone regression harness for {@link AbnormalType#mezGroup()}, the retail chain-CC grouping.
 *
 * <p>Run from the project root ("L2J_Mobius_CT_0_Interlude github"):
 * <pre>
 *   javac -d build/test-classes \
 *         "java/org/l2jmobius/gameserver/model/skill/AbnormalType.java" \
 *         "tests/java/AbnormalMezGroupTest.java"
 *   java -cp build/test-classes AbnormalMezGroupTest
 * </pre>
 */
public class AbnormalMezGroupTest
{
	public static void main(String[] args)
	{
		int failures = 0;
		failures += check(AbnormalType.SLEEP.mezGroup() != 0, "sleep is a mez group");
		failures += check(AbnormalType.ROOT_MAGICALLY.mezGroup() == AbnormalType.ROOT_PHYSICALLY.mezGroup(), "both roots are one hold group");
		failures += check(AbnormalType.ROOT_MAGICALLY.mezGroup() != 0, "hold is a mez group");
		failures += check(AbnormalType.PARALYZE.mezGroup() != 0, "paralysis is a mez group");
		failures += check((AbnormalType.SLEEP.mezGroup() != AbnormalType.PARALYZE.mezGroup()) && (AbnormalType.SLEEP.mezGroup() != AbnormalType.ROOT_MAGICALLY.mezGroup()) && (AbnormalType.PARALYZE.mezGroup() != AbnormalType.ROOT_MAGICALLY.mezGroup()), "the three groups differ");
		failures += check((AbnormalType.STUN.mezGroup() == 0) && (AbnormalType.NONE.mezGroup() == 0), "other types are not grouped");
		System.out.println(failures == 0 ? "OK" : (failures + " failure(s)"));
		if (failures > 0)
		{
			System.exit(1);
		}
	}
	
	private static int check(boolean ok, String name)
	{
		if (!ok)
		{
			System.out.println("FAIL: " + name);
		}
		return ok ? 0 : 1;
	}
}
