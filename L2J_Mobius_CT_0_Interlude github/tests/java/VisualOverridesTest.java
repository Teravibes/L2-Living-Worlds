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

import org.l2jmobius.gameserver.model.actor.VisualOverrides;

/** Drawn-id precedence: module override (0 = nothing) over transmog over the item's display id; empty means unchanged. */
public class VisualOverridesTest
{
	private static int failures = 0;

	public static void main(String[] args)
	{
		final VisualOverrides v = new VisualOverrides();
		eq(VisualOverrides.NONE, v.get(10), "no override by default");
		eq(55, VisualOverrides.resolve(v.get(10), 0, 55), "unused: item display id");
		eq(77, VisualOverrides.resolve(v.get(10), 77, 55), "unused: transmog beats item");
		v.set(10, 62511);
		eq(62511, VisualOverrides.resolve(v.get(10), 77, 55), "override beats transmog and item");
		v.set(11, 0);
		eq(0, VisualOverrides.resolve(v.get(11), 77, 55), "override 0 draws nothing");
		eq(VisualOverrides.NONE, v.get(12), "other slots untouched");
		v.set(13, -5);
		eq(0, v.get(13), "negative id is stored as 0 (draw nothing), never as NONE");
		v.clear();
		eq(55, VisualOverrides.resolve(v.get(10), 0, 55), "cleared: item again");
		v.addEffect(900);
		v.addEffect(900);
		eq(1, v.getEffects().size(), "effect set dedupes");
		v.clear();
		eq(0, v.getEffects().size(), "clear() also clears effects");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}

	private static void eq(int expected, int actual, String what)
	{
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
}
