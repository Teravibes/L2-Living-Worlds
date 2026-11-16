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

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Random;

import org.l2jmobius.gameserver.livingpop.RecommendRules;
import org.l2jmobius.gameserver.livingpop.RecommendRules.Candidate;
import org.l2jmobius.gameserver.livingpop.RecommendRules.Credits;

/**
 * Whom a live bot recommends ({@link RecommendRules}): only with a credit and from level 10, only someone it partied
 * with in the last day whom the server lets it recommend, a real player likelier than a bot. Pure class.
 */
public class RecommendRulesTest
{
	private static final long NOW = 5_000_000_000L;
	private static final Random DICE = new Random(7);

	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		final Candidate human = new Candidate(true, NOW, true, 3);
		final Candidate bot = new Candidate(false, NOW, true, 3);
		check("no credit left: nobody", RecommendRules.pick(List.of(human), NOW, 40, 0, DICE) == -1);
		check("under level 10: nobody", RecommendRules.pick(List.of(human), NOW, 9, 5, DICE) == -1);
		check("nobody partied with: nobody", RecommendRules.pick(List.of(), NOW, 40, 5, DICE) == -1);
		check("a party partner is picked", RecommendRules.pick(List.of(human), NOW, 40, 5, DICE) == 0);
		check("a party from over a day ago does not count", RecommendRules.pick(List.of(new Candidate(true, NOW - RecommendRules.DAY_MS - 1, true, 3)), NOW, 40, 5, DICE) == -1);
		check("a party exactly a day ago still counts", RecommendRules.pick(List.of(new Candidate(true, NOW - RecommendRules.DAY_MS, true, 3)), NOW, 40, 5, DICE) == 0);
		check("one the server forbids (recommended already) is skipped", RecommendRules.pick(List.of(new Candidate(true, NOW, false, 3), bot), NOW, 40, 5, DICE) == 1);
		check("one at 255 is skipped", RecommendRules.pick(List.of(new Candidate(true, NOW, true, RecommendRules.MAX_HAVE), bot), NOW, 40, 5, DICE) == 1);
		int humanFirst = 0;
		for (int i = 0; i < 4000; i++)
		{
			if (RecommendRules.pick(List.of(bot, human), NOW, 40, 5, DICE) == 1)
			{
				humanFirst++;
			}
		}
		check("a real player is picked about 3 times as often as a bot", (humanFirst > 2850) && (humanFirst < 3150));
		final ZoneId zone = ZoneId.of("UTC");
		final long noon = ZonedDateTime.of(2026, 11, 8, 12, 0, 0, 0, zone).toInstant().toEpochMilli(); // before 13:00
		final long evening = ZonedDateTime.of(2026, 11, 8, 18, 0, 0, 0, zone).toInstant().toEpochMilli();
		final long yesterday13 = ZonedDateTime.of(2026, 11, 7, 13, 0, 0, 0, zone).toInstant().toEpochMilli();
		final Credits same = RecommendRules.dailyReset(45, 10, 2, yesterday13, noon, zone);
		check("less than a day since the reset: counts stay", !same.reset() && (same.left() == 2) && (same.have() == 10));
		final Credits reset = RecommendRules.dailyReset(45, 10, 2, yesterday13, evening, zone);
		check("a day later at 40+: 9 credits, 3 fewer received, stamped hour 13 today", reset.reset() && (reset.left() == 9) && (reset.have() == 7) && (ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(reset.lastUpdate()), zone).getHour() == 13));
		final Credits early = RecommendRules.dailyReset(25, 1, 0, yesterday13 - 86_400_000L, noon, zone);
		check("a reset before 13:00 is stamped yesterday 13:00; 6 credits under 40, 2 fewer received (not below 0)", early.reset() && (early.left() == 6) && (early.have() == 0) && (ZonedDateTime.ofInstant(java.time.Instant.ofEpochMilli(early.lastUpdate()), zone).toLocalDate().equals(java.time.LocalDate.of(2026, 11, 7))));
		check("under 20: 3 credits", RecommendRules.dailyReset(15, 5, 0, yesterday13, evening, zone).left() == 3);
		check("under level 10 never resets", !RecommendRules.dailyReset(9, 5, 0, yesterday13 - 86_400_000L, evening, zone).reset());
		check("may give with a credit", RecommendRules.mayGive(40, new Credits(5, 1, 0L, false), false, false, 10));
		check("no credit, low level, target at 255, or already given: no", !RecommendRules.mayGive(40, new Credits(5, 0, 0L, false), false, false, 10) && !RecommendRules.mayGive(9, new Credits(5, 3, 0L, false), false, false, 10) && !RecommendRules.mayGive(40, new Credits(5, 3, 0L, false), false, false, 255) && !RecommendRules.mayGive(40, new Credits(5, 3, 0L, false), true, false, 10));
		check("AltRecommend allows the same target again", RecommendRules.mayGive(40, new Credits(5, 3, 0L, false), true, true, 10));
		final long next = RecommendRules.nextCheckMs(DICE);
		check("it looks again in 10 to 60 minutes", (next >= 600_000L) && (next <= 3_600_000L));
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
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
