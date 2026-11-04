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

import java.util.List;
import java.util.Random;

import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.LivingShouts;
import org.l2jmobius.gameserver.livingpop.LivingShouts.Facts;
import org.l2jmobius.gameserver.livingpop.LivingShouts.Kind;
import org.l2jmobius.gameserver.livingpop.LivingShouts.Settings;
import org.l2jmobius.gameserver.livingpop.LivingShouts.Shout;
import org.l2jmobius.gameserver.livingpop.ShoutLog;
import org.l2jmobius.gameserver.modules.Json;

/**
 * Living bot shouts ({@link LivingShouts}, {@link ShoutLog}): a bot shouts each real event once, old news is settled without a
 * shout, the 20/40/76 milestones give way to the class change shout, raid kills come first, the cooldowns hold, and what a bot
 * last shouted survives a save and load. Pure classes only.
 */
public class LivingShoutsTest
{
	private static final long MINUTE = 60_000L;
	private static final Settings SETTINGS = Settings.defaults();

	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args) throws Exception
	{
		testMilestones();
		testFirstLook();
		testLevel();
		testClass();
		testRaid();
		testCooldowns();
		testPick();
		testSaving();
		testLines();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	private static Facts facts(int level, int classId, int tier, int toldTier)
	{
		return new Facts(level, classId, tier, toldTier, "Bishop", "Cruma Tower", false, null, 0, null);
	}

	private static Shout consider(ShoutLog log, Facts facts, long now)
	{
		return LivingShouts.consider(log, facts, SETTINGS, now, 0L, 0L, new Random(1));
	}

	private static ShoutLog seen(int level, int classId)
	{
		final ShoutLog log = new ShoutLog();
		log.see(level, classId);
		return log;
	}

	private static void testMilestones()
	{
		check("19 to 20 passes 20", LivingShouts.milestone(19, 20) == 20);
		check("20 to 39 passes none", LivingShouts.milestone(20, 39) == 0);
		check("the highest milestone passed counts", LivingShouts.milestone(39, 62) == 61);
		check("a level already told is not passed again", LivingShouts.milestone(52, 52) == 0);
		check("grades follow the levels", LivingShouts.grade(19).equals("no") && LivingShouts.grade(52).equals("B") && LivingShouts.grade(76).equals("S"));
	}

	private static void testFirstLook()
	{
		final ShoutLog log = new ShoutLog();
		check("a bot seen for the first time does not shout", consider(log, facts(55, 16, 2, 0), MINUTE) == null);
		check("its level and class are taken as told", log.isSeen() && (log.level() == 55) && (log.classId() == 16));
		check("nothing to shout afterwards", consider(log, facts(55, 16, 2, 2), 2 * MINUTE) == null);
	}

	private static void testLevel()
	{
		final ShoutLog log = seen(51, 16);
		final Shout shout = consider(log, facts(52, 16, 2, 2), MINUTE);
		check("reaching 52 is shouted", (shout != null) && (shout.kind() == Kind.LEVEL));
		LivingShouts.sent(log, shout, facts(52, 16, 2, 2), MINUTE);
		check("once shouted, 52 is told", log.level() == 52);
		check("52 is not shouted twice", consider(log, facts(52, 16, 2, 2), 60 * MINUTE) == null);

		final ShoutLog stale = seen(50, 16);
		check("a milestone passed long ago is not shouted", consider(stale, facts(56, 16, 2, 2), MINUTE) == null);
		check("and is taken as told", stale.level() == 56);

		final ShoutLog twenty = seen(19, 0);
		check("with class changes on, level 20 waits for the class change shout", consider(twenty, facts(20, 0, 0, 0), MINUTE) == null);
		check("and is taken as told", twenty.level() == 20);
		final Settings noClasses = new Settings(true, 30_000L, 20 * MINUTE, 45 * MINUTE, 3 * MINUTE, 180 * MINUTE, 10 * MINUTE, 30 * MINUTE, false);
		final Shout off = LivingShouts.consider(seen(19, 0), facts(20, 0, 0, 0), noClasses, MINUTE, 0L, 0L, new Random(1));
		check("with class changes off, level 20 is shouted", (off != null) && (off.kind() == Kind.LEVEL));
		final ShoutLog lowered = seen(40, 16);
		consider(lowered, facts(30, 16, 2, 2), MINUTE);
		check("a lowered level starts again from there", lowered.level() == 30);
	}

	private static void testClass()
	{
		final ShoutLog log = seen(20, 10);
		final Shout shout = consider(log, facts(20, 15, 1, 0), MINUTE);
		check("a class change is shouted", (shout != null) && (shout.kind() == Kind.CLASS));
		LivingShouts.sent(log, shout, facts(20, 15, 1, 0), MINUTE);
		check("the new class is told", log.classId() == 15);
		check("a class change is shouted once", consider(log, facts(20, 15, 1, 1), 60 * MINUTE) == null);
		final ShoutLog late = seen(30, 10);
		check("a class change long after its level is not shouted", consider(late, facts(30, 15, 1, 0), MINUTE) == null);
		check("and is taken as told", late.classId() == 15);
	}

	private static void testRaid()
	{
		final ShoutLog log = seen(51, 16);
		log.raidKilled(29001, MINUTE);
		final Facts raid = new Facts(52, 16, 2, 2, "Bishop", null, false, null, 0, "Queen Ant");
		final Shout shout = consider(log, raid, 2 * MINUTE);
		check("a raid kill comes before a level", (shout != null) && (shout.kind() == Kind.RAID) && shout.line().contains("Queen Ant"));
		LivingShouts.sent(log, shout, raid, 2 * MINUTE);
		check("a shouted raid kill is forgotten", log.raidBoss() == 0);
		check("the level stays to be shouted later", log.level() == 51);
		final ShoutLog old = seen(51, 16);
		old.raidKilled(29001, MINUTE);
		check("an old raid kill is dropped", (consider(old, raid, 40 * MINUTE).kind() == Kind.LEVEL) && (old.raidBoss() == 0));
		final ShoutLog unknown = seen(51, 16);
		unknown.raidKilled(1, MINUTE);
		consider(unknown, facts(51, 16, 2, 2), 2 * MINUTE);
		check("a raid boss with no name is dropped", unknown.raidBoss() == 0);
	}

	private static void testCooldowns()
	{
		final long B = 10_000L * MINUTE;
		final ShoutLog log = seen(52, 16);
		final Facts lfp = new Facts(52, 16, 2, 2, "Bishop", "Cruma Tower", true, null, 0, null);
		final Shout first = consider(log, lfp, B + MINUTE);
		check("a bot that wants a party says so", (first != null) && (first.kind() == Kind.LFP));
		LivingShouts.sent(log, first, lfp, B + MINUTE);
		check("not again within the bot cooldown", consider(log, lfp, B + 10 * MINUTE) == null);
		check("not again within its looking-for-party cooldown", consider(log, lfp, B + 30 * MINUTE) == null);
		check("again after it", consider(log, lfp, B + 50 * MINUTE) != null);
		check("not while another bot said so moments ago", LivingShouts.consider(seen(52, 16), lfp, SETTINGS, B + 10 * MINUTE, B + 9 * MINUTE, 0L, new Random(1)) == null);

		final Facts leader = new Facts(52, 16, 2, 2, "Bishop", null, false, "Wolfpack", 3, null);
		final ShoutLog clan = seen(52, 16);
		final Shout recruit = consider(clan, leader, B + MINUTE);
		check("a leader with room recruits", (recruit != null) && (recruit.kind() == Kind.RECRUIT) && recruit.line().contains("Wolfpack"));
		LivingShouts.sent(clan, recruit, leader, B + MINUTE);
		check("not again within the recruit cooldown", consider(clan, leader, B + 120 * MINUTE) == null);
		check("again after it", consider(clan, leader, B + 200 * MINUTE) != null);
		check("not while another leader recruited moments ago", LivingShouts.consider(seen(52, 16), leader, SETTINGS, B + 10 * MINUTE, 0L, B + 5 * MINUTE, new Random(1)) == null);
	}

	private static void testPick()
	{
		final List<Shout> shouts = List.of(new Shout(Kind.LFP, "a"), new Shout(Kind.RAID, "b"), new Shout(Kind.LEVEL, "c"));
		check("the most important shout wins", LivingShouts.pick(shouts, s -> s, new Random(3)).kind() == Kind.RAID);
		check("no shouts, no pick", LivingShouts.pick(List.<Shout> of(), s -> s, new Random(3)) == null);
	}

	private static void testSaving() throws Exception
	{
		final ShoutLog log = seen(52, 16);
		log.shouted(Kind.LFP, 5 * MINUTE);
		log.shouted(Kind.RECRUIT, 7 * MINUTE);
		log.raidKilled(29001, 6 * MINUTE);
		final ShoutLog back = new ShoutLog();
		back.loadJson(Json.parse(log.toJson()));
		check("the log survives a save", (back.level() == 52) && (back.classId() == 16) && (back.lfpAt() == 5 * MINUTE) && (back.recruitAt() == 7 * MINUTE) && (back.lastAt() == 7 * MINUTE) && (back.raidBoss() == 29001) && (back.raidAt() == 6 * MINUTE));
		final ShoutLog empty = new ShoutLog();
		empty.loadJson("not a map");
		check("an unreadable log starts unseen", !empty.isSeen() && (empty.raidBoss() == 0));

		final ColdBot bot = new ColdBot();
		bot.setId(7L);
		bot.getShouts().see(40, 16);
		bot.getShouts().shouted(Kind.LFP, 9 * MINUTE);
		final ColdBot loaded = new ColdBot();
		loaded.setId(7L);
		loaded.setStatsJson(bot.getStatsJson());
		check("the bot's row keeps its shouts", (loaded.getShouts().level() == 40) && (loaded.getShouts().lfpAt() == 9 * MINUTE));
		final ColdBot fresh = new ColdBot();
		fresh.setId(8L);
		check("an unseen bot saves no shouts", !fresh.getStatsJson().contains("shouts"));
	}

	private static void testLines()
	{
		final long now = 10_000L * MINUTE;
		final Random random = new Random(5);
		final java.util.Map<Kind, Integer> seen = new java.util.EnumMap<>(Kind.class);
		for (int i = 0; i < 40; i++)
		{
			final ShoutLog raid = seen(52, 16);
			raid.raidKilled(29001, now);
			line(seen, LivingShouts.consider(raid, new Facts(52, 16, 2, 2, "Bishop", null, false, null, 0, "Queen Ant"), SETTINGS, now, 0L, 0L, random), "Queen Ant");
			line(seen, LivingShouts.consider(seen(40, 15), new Facts(40, 16, 2, 1, "Bishop", null, false, null, 0, null), SETTINGS, now, 0L, 0L, random), "Bishop");
			line(seen, LivingShouts.consider(seen(51, 16), new Facts(52, 16, 2, 2, "Bishop", null, false, null, 0, null), SETTINGS, now, 0L, 0L, random), "52");
			line(seen, LivingShouts.consider(seen(52, 16), new Facts(52, 16, 2, 2, "Bishop", null, false, "Wolfpack", 3, null), SETTINGS, now, 0L, 0L, random), "Wolfpack");
			line(seen, LivingShouts.consider(seen(52, 16), new Facts(52, 16, 2, 2, "Bishop", "Cruma Tower", true, null, 0, null), SETTINGS, now, 0L, 0L, random), "Bishop");
		}
		check("every kind of shout was made", seen.size() == Kind.values().length);
	}

	private static void line(java.util.Map<Kind, Integer> seen, Shout shout, String must)
	{
		check("a line names the real thing (" + must + ")", (shout != null) && shout.line().contains(must));
		if (shout != null)
		{
			seen.merge(shout.kind(), 1, Integer::sum);
			check("a line is short and plain: " + shout.line(), (shout.line().length() <= 80) && !shout.line().contains("\u2014") && !shout.line().contains("\u2013") && !shout.line().contains("--"));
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
