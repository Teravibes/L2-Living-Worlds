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

import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.gameserver.livingpop.WriteBehind;

/**
 * Rows held back above SimSpeed 1: a row marked many times is written once with its newest state, a deleted row is never
 * written, a failed write stays marked, and a change marked during a write is kept for the next flush.
 */
public class WriteBehindTest
{
	private static int checks = 0;
	private static int failures = 0;

	/** A row object whose state is what a flush would write. */
	private static final class Row
	{
		int state;
	}

	public static void main(String[] args)
	{
		final WriteBehind<Row> rows = new WriteBehind<>();
		final Row a = new Row();
		final Row b = new Row();
		final List<Integer> written = new ArrayList<>();
		a.state = 1;
		rows.mark(a);
		a.state = 2;
		rows.mark(a);
		a.state = 3;
		rows.mark(a);
		rows.mark(b);
		rows.unmark(b);
		eq(0, rows.flush(r -> written.add(r.state)), "a flush with no failure reports none");
		eq(List.of(3), written, "a row marked three times is written once, with its newest state; an unmarked row is not written");
		truth(rows.isEmpty(), "and nothing is left");
		written.clear();
		rows.flush(r -> written.add(r.state));
		eq(0, written.size(), "a second flush writes nothing");

		rows.mark(a);
		eq(1, rows.flush(r -> false), "a failed write is counted");
		truth(!rows.isEmpty(), "and the row stays marked");
		rows.flush(r -> written.add(r.state));
		eq(List.of(3), written, "and is written by the next flush");

		written.clear();
		rows.mark(a);
		rows.flush(r ->
		{
			written.add(r.state);
			a.state = 4;
			rows.mark(a); // changed while it was being written
			return true;
		});
		truth(!rows.isEmpty(), "a change marked during the write is kept for the next flush");
		rows.flush(r -> written.add(r.state));
		eq(List.of(3, 4), written, "and the newest state is written after it");

		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}

	private static void eq(Object expected, Object actual, String what)
	{
		truth(expected.equals(actual), what + " (expected " + expected + ", got " + actual + ")");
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
