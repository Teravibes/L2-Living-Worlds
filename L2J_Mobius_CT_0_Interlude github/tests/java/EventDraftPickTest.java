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
import java.util.Random;

import org.l2jmobius.gameserver.livingpop.EventDraftPick;
import org.l2jmobius.gameserver.livingpop.EventDraftPick.Candidate;

/** The pick rule of a PvP event's draft of Living Population bots ({@link EventDraftPick}): level window, exclusions, order, count. Pure. */
public class EventDraftPickTest
{
	private static int checks = 0;
	private static int failures = 0;

	private static Candidate free(long id, int level)
	{
		return new Candidate(id, level, true, false, false, false, false, false, false);
	}

	public static void main(String[] args)
	{
		final Random random = new Random(7);

		final List<Candidate> window = List.of(free(1, 40), free(2, 45), free(3, 46), free(4, 35), free(5, 34), free(6, 55));
		final List<Long> inWindow = EventDraftPick.pick(window, 40, 5, 10, random);
		check("only levels within the spread are taken, both ends included", inWindow.size() == 3 && inWindow.containsAll(List.of(1L, 2L, 4L)));
		check("a zero or negative spread takes only the exact level", EventDraftPick.pick(window, 40, 0, 10, random).equals(List.of(1L)) && EventDraftPick.pick(window, 40, -3, 10, random).equals(List.of(1L)));

		final List<Candidate> near = List.of(free(10, 44), free(11, 40), free(12, 38), free(13, 41), free(14, 36));
		final List<Long> ordered = EventDraftPick.pick(near, 40, 5, 10, random);
		check("nearest level first, then farther ones (equals in either order)", ordered.size() == 5 && ordered.subList(0, 3).equals(List.of(11L, 13L, 12L)) && ordered.subList(3, 5).containsAll(List.of(10L, 14L)));
		check("a short count keeps the nearest ones", EventDraftPick.pick(near, 40, 5, 2, random).containsAll(List.of(11L, 13L)) && EventDraftPick.pick(near, 40, 5, 2, random).size() == 2);

		final List<Candidate> equals = new ArrayList<>();
		for (long id = 20; id < 40; id++)
		{
			equals.add(free(id, 40));
		}
		final List<Long> a = EventDraftPick.pick(equals, 40, 5, 20, new Random(1));
		final List<Long> b = EventDraftPick.pick(equals, 40, 5, 20, new Random(2));
		check("bots at the same distance come in a random order (two seeds differ), all of them present", !a.equals(b) && a.size() == 20 && b.size() == 20 && a.containsAll(b));
		check("the same seed gives the same pick", EventDraftPick.pick(equals, 40, 5, 6, new Random(9)).equals(EventDraftPick.pick(equals, 40, 5, 6, new Random(9))));

		final List<Candidate> excluded = List.of(
			new Candidate(30, 40, false, false, false, false, false, false, false),
			new Candidate(31, 40, true, true, false, false, false, false, false),
			new Candidate(32, 40, true, false, true, false, false, false, false),
			new Candidate(33, 40, true, false, false, true, false, false, false),
			new Candidate(34, 40, true, false, false, false, true, false, false),
			new Candidate(35, 40, true, false, false, false, false, true, false),
			new Candidate(36, 40, true, false, false, false, false, false, true),
			free(37, 40));
		check("a class the event refuses, a pilot, a pin refusal, an Olympiad game, a siege field, an already drafted bot and an unsafe one are never taken", EventDraftPick.pick(excluded, 40, 5, 10, random).equals(List.of(37L)));

		final List<Candidate> mixed = List.of(new Candidate(40, 40, true, false, false, false, false, false, false), new Candidate(41, 40, true, false, false, false, false, false, false));
		check("hunting, travelling or raiding bots are not a reason to skip (the caller sends only the safety flags)", EventDraftPick.pick(mixed, 40, 5, 10, random).size() == 2);

		check("no candidates, none wanted, or nothing in the window gives an empty pick", EventDraftPick.pick(List.of(), 40, 5, 3, random).isEmpty() && EventDraftPick.pick(null, 40, 5, 3, random).isEmpty() && EventDraftPick.pick(near, 40, 5, 0, random).isEmpty() && EventDraftPick.pick(List.of(free(50, 80)), 40, 5, 3, random).isEmpty());

		System.out.println(checks + " checks, " + failures + " failed");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	private static void check(String name, boolean ok)
	{
		checks++;
		if (!ok)
		{
			failures++;
			System.out.println("FAIL " + name);
		}
	}
}
