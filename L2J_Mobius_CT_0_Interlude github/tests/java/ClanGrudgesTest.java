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

import org.l2jmobius.gameserver.livingpop.ClanGrudges;
import org.l2jmobius.gameserver.livingpop.ClanGrudges.Deed;
import org.l2jmobius.gameserver.livingpop.ClanGrudges.Hit;
import org.l2jmobius.gameserver.livingpop.ClanRules;
import org.l2jmobius.gameserver.livingpop.ClanWarFights;

/**
 * Living clans phase 6: grudges by temperament, fading, deeds and lies (credibility), wars and peace, alliances, and the
 * save through the clan book.
 */
public class ClanGrudgesTest
{
	private static int checks;
	private static int failures;

	private static final long DAY = 86_400_000L;

	public static void main(String[] args)
	{
		final ClanGrudges.Settings s = ClanGrudges.DEFAULTS;
		final ClanGrudges.Temper peaceful = s.temper(ClanRules.Stance.PEACEFUL);
		final ClanGrudges.Temper aggressive = s.temper(ClanRules.Stance.AGGRESSIVE);
		final ClanGrudges.Temper bloodthirsty = s.temper(ClanRules.Stance.BLOODTHIRSTY);
		final long t0 = 1_000_000_000_000L;

		// Hits by temperament.
		final ClanGrudges g = new ClanGrudges();
		check("an aggression 0 bot never wants a war fight", !ClanWarFights.wants(0, 0) && ClanWarFights.wants(70, 69) && !ClanWarFights.wants(70, 70));
		check("a war fight needs a mutual war", !ClanWarFights.mayStart(false, 40, 40, true, true) && ClanWarFights.mayStart(true, 40, 40, true, false));
		check("a war fight allows a gap of 10 and no more", ClanWarFights.mayStart(true, 40, 50, true, false) && ClanWarFights.mayStart(true, 50, 40, true, false) && !ClanWarFights.mayStart(true, 40, 51, true, false));
		check("an autopilot or fake player (not a living bot) is not fought by default", !ClanWarFights.mayStart(true, 40, 40, false, false));
		check("a real player is fought only when allowed", !ClanWarFights.mayStart(true, 40, 40, false, false) && ClanWarFights.mayStart(true, 40, 40, false, true));
		check("a peaceful clan takes half a kill", near(g.hitByClan(1, 2, Hit.MEMBER_KILLED, peaceful, t0), 7.5));
		check("an aggressive clan takes a whole kill", near(g.hitByClan(3, 2, Hit.MEMBER_KILLED, aggressive, t0), 15));
		check("a bloodthirsty clan takes a kill and a half", near(g.hitByClan(4, 2, Hit.MEMBER_KILLED, bloodthirsty, t0), 22.5));
		check("help counts in full for everyone", near(g.hitByClan(1, 5, Hit.RAISED, peaceful, t0), -10));
		check("a clan holds no grudge against itself", near(g.hitByClan(1, 1, Hit.MEMBER_KILLED, peaceful, t0), 0) && near(g.towardClan(1, 1, peaceful, t0), 0));
		check("grudges are one way", near(g.towardClan(2, 1, peaceful, t0), 0));

		// Fading.
		check("a peaceful grudge fades in a day", near(g.towardClan(1, 2, peaceful, t0 + DAY), 0));
		check("an aggressive grudge fades 5 a day", near(g.towardClan(3, 2, aggressive, t0 + DAY), 10));
		check("liking fades too", near(g.towardClan(1, 5, peaceful, t0 + (DAY / 2)), -5));
		check("capped at 100", near(capped(), 100));

		// Rivals.
		g.hitByClan(3, 7, Hit.CASTLE_LOST, aggressive, t0);
		check("the biggest grudge is the rival", g.rival(3, aggressive, t0, 30) == 7);
		check("no rival under the mark", g.rival(1, peaceful, t0, 30) == 0);

		// Wars and peace.
		check("a peaceful clan never declares", !ClanGrudges.declares(peaceful, 100, 0));
		check("an aggressive clan declares at 60", ClanGrudges.declares(aggressive, 60, 0) && !ClanGrudges.declares(aggressive, 59, 0));
		check("not past its most wars", !ClanGrudges.declares(aggressive, 90, 3));
		check("a bloodthirsty clan declares at 30", ClanGrudges.declares(bloodthirsty, 30, 5));
		check("no peace before the war is old enough", !ClanGrudges.wantsPeace(peaceful, 0, t0, t0 + DAY, 2));
		check("a peaceful clan makes peace once it may", ClanGrudges.wantsPeace(peaceful, 80, t0, t0 + (2 * DAY), 2));
		check("an aggressive clan keeps a hot war", !ClanGrudges.wantsPeace(aggressive, 40, t0, t0 + (5 * DAY), 2) && ClanGrudges.wantsPeace(aggressive, 19, t0, t0 + (5 * DAY), 2));
		g.warStarted(3, 7, t0);
		check("a war is remembered", (g.warSince(3, 7) == t0) && g.warsOf(3).contains(7));
		g.peace(3, 7, t0 + (3 * DAY));
		check("peace ends it and makes it wait", g.warsOf(3).isEmpty() && g.inPeace(3, 7, t0 + DAY) && !g.inPeace(3, 7, t0 + (4 * DAY)));

		// Joining and alliances.
		check("a hurter is refused", ClanGrudges.refusesHurter(aggressive, 30, 30, true) && !ClanGrudges.refusesHurter(aggressive, 29, 30, false));
		check("a bloodthirsty clan takes a strong hurter", !ClanGrudges.refusesHurter(bloodthirsty, 80, 30, true) && ClanGrudges.refusesHurter(bloodthirsty, 80, 30, false));
		check("allies when both like each other", ClanGrudges.allies(-60, -50, -50) && !ClanGrudges.allies(-60, -40, -50));
		check("a skirmish is even at the same level", near(ClanGrudges.skirmishWinChance(40, 40), 0.5));
		check("higher level wins more", ClanGrudges.skirmishWinChance(44, 40) > 0.75);

		// Credibility.
		check("a gank is an accusation", ClanGrudges.accusesOfKilling("BloodRaven ganked me at cruma"));
		check("pked me is an accusation", ClanGrudges.accusesOfKilling("raven pked me again"));
		check("i got ganked is an accusation", ClanGrudges.accusesOfKilling("i got ganked by bloodraven"));
		check("calling a clan killers is not", !ClanGrudges.accusesOfKilling("BloodRaven are killers"));
		check("pkers everywhere is not", !ClanGrudges.accusesOfKilling("raven pkers everywhere"));
		check("murdered them is not", !ClanGrudges.accusesOfKilling("we murdered them at the siege"));
		check("killed me is an accusation", ClanGrudges.accusesOfKilling("those guys killed me twice"));
		check("a question is not", !ClanGrudges.accusesOfKilling("is bloodraven recruiting?"));
		check("killing mobs is not", !ClanGrudges.accusesOfKilling("killing mobs in cruma with raven"));
		g.deed(3, 900, Deed.KILLED_PLAYER, t0);
		check("a real kill is on record", g.happened(3, 900, Deed.KILLED_PLAYER, t0 - DAY));
		check("an old kill is not counted", !g.happened(3, 900, Deed.KILLED_PLAYER, t0 + 1));
		check("another player has no record", !g.happened(3, 901, Deed.KILLED_PLAYER, 0));
		for (int i = 0; i < 12; i++)
		{
			g.deed(3, 902, Deed.PARTIED, t0 + i);
		}
		check("deeds are capped", !g.happened(3, 902, Deed.PARTIED, 0) || g.happened(3, 902, Deed.PARTIED, t0 + 4));
		check("one lie", g.lied(3, 901, t0, 7 * DAY) == 1);
		check("the same claim within the hour is one lie", g.lied(3, 901, t0 + 60_000L, 7 * DAY) == 1);
		check("two lies", g.lied(3, 901, t0 + DAY, 7 * DAY) == 2);
		check("a kill on record is true", ClanGrudges.judge(true, true).equals("true"));
		check("crossed paths with no kill is unsure, not a lie", ClanGrudges.judge(false, true).equals("unsure"));
		check("no contact at all is a lie", ClanGrudges.judge(false, false).equals("false"));
		g.deed(3, 903, Deed.ATTACKED_BY_PLAYER, t0);
		check("any contact counts as met", g.met(3, 903, t0 - DAY) && !g.met(3, 904, 0));
		check("lies count", g.lies(3, 901, t0 + (2 * DAY), 7 * DAY) == 2);
		check("lies are forgotten", g.lies(3, 901, t0 + (9 * DAY), 7 * DAY) == 0);
		check("feelings", ClanGrudges.feeling(55).equals("hates") && ClanGrudges.feeling(25).equals("dislikes") && ClanGrudges.feeling(-30).equals("likes") && ClanGrudges.feeling(5).isEmpty());

		// Players.
		g.hitByPlayer(3, 900, Hit.MEMBER_KILLED, aggressive, t0);
		g.hitByPlayer(3, 900, Hit.MEMBER_KILLED, aggressive, t0);
		check("a player's grudge adds up", near(g.towardPlayer(3, 900, aggressive, t0), 30));

		// Saved with the clan book and read back.
		final ClanRules.Book book = new ClanRules.Book();
		book.put(new ClanRules.Entry(3, new ClanRules.Roll(30, 5, 4.0, ClanRules.Stance.AGGRESSIVE), "set1"));
		final long now = System.currentTimeMillis();
		book.grudges().hitByClan(3, 7, Hit.CASTLE_LOST, aggressive, now);
		book.grudges().hitByPlayer(3, 900, Hit.MEMBER_KILLED, aggressive, now);
		book.grudges().deed(3, 900, Deed.KILLED_PLAYER, now);
		book.grudges().lied(3, 901, now, 7 * DAY);
		book.grudges().warStarted(3, 7, now - DAY);
		book.grudges().peace(3, 8, now + DAY);
		check("the book is dirty", book.dirty());
		final String text = book.encode();
		final ClanRules.Book back = new ClanRules.Book();
		back.decode(text);
		check("the clan entry survives", back.get(3) != null);
		check("a clan grudge survives", near(back.grudges().towardClan(3, 7, aggressive, now), 40));
		check("a player grudge survives", near(back.grudges().towardPlayer(3, 900, aggressive, now), 15));
		check("a deed survives", back.grudges().happened(3, 900, Deed.KILLED_PLAYER, now - 1));
		check("a lie survives", back.grudges().lies(3, 901, now, 7 * DAY) == 1);
		check("a war survives", back.grudges().warSince(3, 7) == (now - DAY));
		check("a peace wait survives", back.grudges().inPeace(3, 8, now));
		check("read back is clean", !back.dirty());
		back.remove(3);
		check("a gone clan forgets everything", near(back.grudges().towardClan(3, 7, aggressive, now), 0) && (back.grudges().lies(3, 901, now, 7 * DAY) == 0) && back.grudges().warsOf(3).isEmpty());
		final ClanRules.Book damaged = new ClanRules.Book();
		damaged.decode("grudgeclan|x|7|40|1\nwar|3|7|5\n");
		check("a damaged line is skipped, the rest read", damaged.grudges().warSince(3, 7) == 5L);

		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	private static double capped()
	{
		final ClanGrudges g = new ClanGrudges();
		final ClanGrudges.Temper t = ClanGrudges.DEFAULTS.bloodthirsty();
		for (int i = 0; i < 10; i++)
		{
			g.hitByClan(1, 2, Hit.CASTLE_LOST, t, 0);
		}
		return g.towardClan(1, 2, t, 0);
	}

	private static boolean near(double a, double b)
	{
		return Math.abs(a - b) < 0.01;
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
