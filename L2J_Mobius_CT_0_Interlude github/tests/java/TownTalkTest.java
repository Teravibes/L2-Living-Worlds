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

import org.l2jmobius.gameserver.livingpop.TownTalk;
import org.l2jmobius.gameserver.livingpop.TownTalk.Mood;
import org.l2jmobius.gameserver.livingpop.TownTalk.News;
import org.l2jmobius.gameserver.livingpop.TownTalk.Topic;

/**
 * Town conversations between idle hot bots (hot hunting 2.0 phase 4, FPC-718): moods, how likely a bot starts, what two bots talk
 * about, news from a bot's row and pickups, and what counts as a good drop. Pure class.
 */
public class TownTalkTest
{
	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		final long min = 60_000L;
		check("off by default", !TownTalk.OFF.enabled());
		check("just killed: keeps to itself", TownTalk.mood(90, 10, 10, false, 5 * min) == Mood.GUARDED);
		check("killed a while ago: itself again", TownTalk.mood(90, 10, 10, false, 30 * min) == Mood.SOCIABLE);
		check("AFK: tired", TownTalk.mood(90, 10, 10, true, -1) == Mood.TIRED);
		check("quiet: guarded", TownTalk.mood(20, 10, 10, false, -1) == Mood.GUARDED);
		check("bold: restless", TownTalk.mood(50, 80, 10, false, -1) == Mood.RESTLESS);
		check("ambitious: focused", TownTalk.mood(50, 10, 80, false, -1) == Mood.FOCUSED);
		check("middling: calm", TownTalk.mood(50, 50, 50, false, -1) == Mood.CALM);

		final double calm = TownTalk.startChance(10, Mood.CALM, 60_000L);
		check("a calm bot starts at the set chance a minute", Math.abs(calm - 0.10) < 1e-9);
		check("the chance a minute holds for a 30 s pass", Math.abs((1 - Math.pow(1 - TownTalk.startChance(10, Mood.CALM, 30_000L), 2)) - 0.10) < 1e-9);
		check("a sociable bot starts more often", TownTalk.startChance(10, Mood.SOCIABLE, 60_000L) > calm);
		check("a guarded bot rarely", TownTalk.startChance(10, Mood.GUARDED, 60_000L) < (calm / 4));
		check("zero chance never starts", TownTalk.startChance(0, Mood.SOCIABLE, 60_000L) == 0);

		final long now = 10L * 3_600_000L;
		check("first sight is no level up", News.NONE.seen(20, 0, "z", now).levelUpAt() == 0L);
		final News seen = News.NONE.seen(20, 0, "z", now);
		check("a level up is news", seen.seen(21, 0, "z", now + 1000).levelUpAt() == (now + 1000));
		check("a death is news, with its ground", "Cruma".equals(seen.seen(20, 1, "Cruma", now + 1000).diedZone()));
		check("no change, no news", seen.seen(20, 0, "z", now + 1000).equals(seen));
		final News drop = seen.dropped("Sword of Revolution", now);

		check("its own level up first", TownTalk.topic(seen.seen(21, 0, "z", now), true, true, now) == Topic.LEVELUP);
		check("a drop next", TownTalk.topic(drop, true, true, now) == Topic.DROP);
		check("a death next", TownTalk.topic(seen.seen(20, 1, "z", now), true, true, now) == Topic.DEATH);
		check("then a shared clan", TownTalk.topic(seen, true, true, now) == Topic.CLAN);
		check("then a shared ground", TownTalk.topic(seen, false, true, now) == Topic.ZONE);
		check("else small talk", TownTalk.topic(seen, false, false, now) == Topic.SMALL);
		check("old news is not talked about", TownTalk.topic(drop, false, false, now + TownTalk.NEWS_MS + 1) == Topic.SMALL);
		check("topics name their files", Topic.DROP.open().equals("talk.open.drop") && Topic.DROP.reply().equals("talk.reply.drop"));

		check("the pair key is the same both ways", TownTalk.pairKey(5, 9).equals(TownTalk.pairKey(9, 5)));
		check("adena is no drop", !TownTalk.goodDrop(1_000_000L, true, true));
		check("a weapon worth something is", TownTalk.goodDrop(20_000L, false, false));
		check("a cheap weapon is not", !TownTalk.goodDrop(1_000L, false, false));
		check("cheap materials are not", !TownTalk.goodDrop(500L, true, false));
		check("a pricey stack is", TownTalk.goodDrop(50_000L, true, false));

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
