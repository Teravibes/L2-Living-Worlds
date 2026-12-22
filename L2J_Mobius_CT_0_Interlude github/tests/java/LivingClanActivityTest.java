/*
 * Copyright (c) 2013 L2jMobius
 *
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;

import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.PvpReferee;
import org.l2jmobius.gameserver.livingpop.ColdRevenge;
import org.l2jmobius.gameserver.livingpop.Revenge;
import org.l2jmobius.gameserver.livingpop.ClanCastleRules;
import org.l2jmobius.gameserver.livingpop.ClanGoals;
import org.l2jmobius.gameserver.livingpop.ClanHalls;
import org.l2jmobius.gameserver.livingpop.HallSieges;
import org.l2jmobius.gameserver.livingpop.ClanQuests;
import org.l2jmobius.gameserver.livingpop.ClanRules;
import org.l2jmobius.gameserver.livingpop.BotTraits;
import org.l2jmobius.gameserver.livingpop.ClanLife;
import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.DropYield;
import org.l2jmobius.gameserver.livingpop.LivingChat;
import org.l2jmobius.gameserver.livingpop.SevenSignsRules;
import org.l2jmobius.gameserver.livingpop.TravelLeg;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;

/** Standalone ClanActivity behavior characterizations. */
public class LivingClanActivityTest extends LivingTestFixtures
{
	public static void main(String[] args) throws Exception
	{
		testClanCastleRules();
		testHallSiegeSave();
		testClans();
		testClanTreasury();
		testClanMembership();
		testRevenge();
		testClanQuests();
		testClanQuestReplay();
		testClanQuestRuns();
		testClanQuestTrips();
		testClanUnits();
		System.out.println("LivingClanActivityTest: " + (_checks - _failures) + "/" + _checks + " checks passed.");
		if (_failures > 0) { System.exit(1); }
	}

	static void testClans()
	{
		final long now = 1_000_000L;
		check("a level 9 bot cannot found a clan", !ClanRules.mayFound(9, 0, 0L, now));
		check("a level 10 bot can", ClanRules.mayFound(10, 0, 0L, now));
		check("not one already in a clan, nor one under the create penalty", !ClanRules.mayFound(40, 7, 0L, now) && !ClanRules.mayFound(40, 0, now + 1, now) && ClanRules.mayFound(40, 0, now, now));
		check("names: 2 to 16 letters and digits", ClanRules.validName("Ab") && ClanRules.validName("Dunael123") && !ClanRules.validName("A") && !ClanRules.validName("Abcdefghijklmnopq") && !ClanRules.validName("Bad Name"));

		check("founding mean 0 founds every missing clan on the next pass", (ClanRules.foundingChance(300_000L, 0L) == 1.0) && (ClanRules.foundingsNow(15, 1.0, () -> 0.99) == 15));
		check("founding chance per 5 minute pass with a 12 hour mean is about 0.7%", Math.abs(ClanRules.foundingChance(300_000L, 43_200_000L) - (1.0 - Math.exp(-300_000.0 / 43_200_000.0))) < 1e-12 && (ClanRules.foundingChance(300_000L, 43_200_000L) < 0.01));
		check("a missing clan is founded only on a roll under the chance", (ClanRules.foundingsNow(15, 0.01, () -> 0.5) == 0) && (ClanRules.foundingsNow(3, 0.01, () -> 0.0) == 3) && (ClanRules.foundingsNow(0, 1.0, () -> 0.0) == 0));
		{
			final java.util.Random rnd = new java.util.Random(42L);
			final double chance = ClanRules.foundingChance(300_000L, 43_200_000L);
			int missing = 15;
			int passes = 0;
			int firstAt = -1;
			while ((missing > 0) && (passes < 100_000))
			{
				passes++;
				final int now0 = ClanRules.foundingsNow(missing, chance, rnd::nextDouble);
				if ((now0 > 0) && (firstAt < 0))
				{
					firstAt = passes;
				}
				missing -= now0;
			}
			check("15 missing clans are spread over many passes, not founded at once (first " + firstAt + ", last " + passes + ")", (missing == 0) && (passes > 100) && (firstAt < passes));
		}
		check("join wait 0 lets a clan fill every place at once", (ClanRules.intake(300_000L, 0L, 7, () -> 0.5) == 7) && (ClanRules.intake(300_000L, 0L, 0, () -> 0.5) == 0));
		{
			final java.util.Random rnd = new java.util.Random(7L);
			int taken = 0;
			int most = 0;
			final int passes = 24 * 12 * 50; // 50 game days of 5 minute passes
			for (int i = 0; i < passes; i++)
			{
				final int n = ClanRules.intake(300_000L, 7_200_000L, 40, rnd::nextDouble);
				taken += n;
				most = Math.max(most, n);
			}
			final double perHour = taken / (50.0 * 24.0);
			check("a 2 hour join wait takes about one bot every 2 game hours (" + perHour + " an hour, at most " + most + " in a pass)", (perHour > 0.45) && (perHour < 0.55) && (most <= 3));
		}
		check("a clan never takes more than its room", ClanRules.intake(300_000L, 1L, 3, () -> 0.9999) == 3);
		check("the clan count set wins; with none, one clan per 100 bots, at least one", (ClanRules.clanCount(500, 15, 100) == 15) && (ClanRules.clanCount(5000, 15, 100) == 15) && (ClanRules.clanCount(500, 0, 100) == 5) && (ClanRules.clanCount(50, 0, 100) == 1) && (ClanRules.clanCount(3100, 0, 100) == 31));
		final Random dice = new Random(11);
		final List<ClanRules.Candidate> pool = new ArrayList<>();
		for (int i = 0; i < 400; i++)
		{
			pool.add(new ClanRules.Candidate(i, 10 + (i % 70), 88 + (i % 31), "z" + (i % 5)));
		}
		final List<ClanRules.Candidate> leaders = ClanRules.chooseLeaders(pool, Set.of(), ClanRules.clanCount(3100, 0, 100));
		final Set<Integer> classes = new HashSet<>();
		for (ClanRules.Candidate leader : leaders)
		{
			classes.add(leader.third());
		}
		check("leaders: 31 of them, one for every third class", (leaders.size() == 31) && (classes.size() == 31));
		check("leaders: never more than the clans wanted, each from a different third class first", (ClanRules.chooseLeaders(pool, Set.of(), 15).size() == 15) && (ClanRules.chooseLeaders(pool, Set.of(), 15).stream().map(ClanRules.Candidate::third).distinct().count() == 15) && ClanRules.chooseLeaders(pool, Set.of(), 0).isEmpty());
		check("a covered class gets no second leader before the others", ClanRules.chooseLeaders(pool, Set.of(88), 30).stream().noneMatch(c -> c.third() == 88));
		check("a class nobody can lead is left out, the rest still get theirs", ClanRules.chooseLeaders(pool.stream().filter(c -> c.third() != 100).toList(), Set.of(), 30).stream().map(ClanRules.Candidate::third).distinct().count() == 30);
		check("past the floor the highest levels lead", ClanRules.chooseLeaders(pool, Set.of(), 33).stream().filter(c -> c.level() >= 79).count() >= 3);

		final int[] sizes = new int[4];
		final int[] ambitions = new int[4];
		final int[] stances = new int[3];
		boolean inBands = true;
		boolean sizeFits = true;
		final int n = 20_000;
		for (int i = 0; i < n; i++)
		{
			final ClanRules.Roll roll = ClanRules.roll(dice, 30, 80, 120);
			final int sizeIndex = java.util.Arrays.binarySearch(ClanRules.SIZES, roll.size());
			if (sizeIndex >= 0)
			{
				sizes[sizeIndex]++;
			}
			final int a = java.util.Arrays.binarySearch(ClanRules.AMBITIONS, roll.ambition());
			ambitions[a]++;
			stances[roll.stance().ordinal()]++;
			final double[] band = ClanRules.TITHE_BANDS[a];
			inBands &= (roll.tithe() >= band[0]) && (roll.tithe() <= band[1]);
			sizeFits &= (roll.ambition() < 7) || (roll.size() >= ((roll.ambition() >= 8) ? 120 : 80));
		}
		check("rolls: the tithe falls in its ambition's band", inBands);
		check("rolls: the size is raised to fit the ambition (7 needs 80; 8 needs 120, more than any size, so 120)", sizeFits && (ClanRules.fitSize(15, 7, 30, 80, 120) == 80) && (ClanRules.fitSize(15, 8, 30, 80, 120) == 120) && (ClanRules.fitSize(15, 5, 30, 80, 120) == 15) && (ClanRules.fitSize(15, 6, 30, 80, 120) == 30));
		check("rolls: ambitions 40/30/20/10 and stances 70/25/5 percent", (Math.abs(ambitions[0] / (double) n - 0.40) < 0.02) && (Math.abs(ambitions[1] / (double) n - 0.30) < 0.02) && (Math.abs(ambitions[2] / (double) n - 0.20) < 0.02) && (Math.abs(ambitions[3] / (double) n - 0.10) < 0.02) && (Math.abs(stances[0] / (double) n - 0.70) < 0.02) && (Math.abs(stances[1] / (double) n - 0.25) < 0.02) && (Math.abs(stances[2] / (double) n - 0.05) < 0.02));
		check("rolls: every size comes up", (sizes[0] > 0) && (sizes[1] > 0) && (sizes[2] > 0) && (sizes[3] > 0));

		final List<String> crestSets = new ArrayList<>();
		for (int i = 0; i < 60; i++)
		{
			crestSets.add("clan-" + i);
		}
		final Set<String> used = new HashSet<>(Set.of("clan-0", "clan-1"));
		boolean unique = true;
		for (int i = 0; i < 58; i++)
		{
			final String set = ClanRules.pickCrest(crestSets, used, dice);
			unique &= (set != null) && used.add(set);
		}
		check("crests: no set is worn twice, and none is left when all are used", unique && (ClanRules.pickCrest(crestSets, used, dice) == null));

		final ClanRules.Candidate leader = new ClanRules.Candidate(1, 50, 90, "gludio");
		final List<ClanRules.Candidate> near = ClanRules.nearest(leader, List.of(new ClanRules.Candidate(2, 50, 0, "giran"), new ClanRules.Candidate(3, 20, 0, "gludio"), new ClanRules.Candidate(4, 49, 0, "giran"), new ClanRules.Candidate(5, 80, 0, null)), 3);
		check("recruits: the leader's zone first, then the nearest level", near.stream().map(ClanRules.Candidate::id).toList().equals(List.of(3L, 2L, 4L)));
		check("recruits: up to the target or the server's cap, whichever is lower", (ClanRules.room(30, 10, 4) == 6) && (ClanRules.room(15, 40, 15) == 0) && (ClanRules.room(15, 40, 20) == 0) && (ClanRules.room(80, 40, 3) == 37));

		final ClanRules.Book book = new ClanRules.Book();
		book.put(new ClanRules.Entry(268500001, new ClanRules.Roll(40, 7, 6.35, ClanRules.Stance.AGGRESSIVE), "clan-0123"));
		book.put(new ClanRules.Entry(268500002, new ClanRules.Roll(15, 2, 1.0, ClanRules.Stance.PEACEFUL), ""));
		final ClanRules.Book reloaded = new ClanRules.Book();
		reloaded.decode(book.encode() + "garbage\n");
		check("writing the book out does not mark it saved; only a save that reached the disk does", book.dirty() && !book.encode().isEmpty() && book.dirty());
		book.saved();
		check("after a save that reached the disk the book is clean until the next change", !book.dirty());
		check("the book survives a restart, a damaged line is skipped", reloaded.entries().size() == 2 && reloaded.get(268500001).equals(book.get(268500001)) && reloaded.get(268500002).equals(book.get(268500002)) && !reloaded.dirty());
		boolean snapshot = true;
		try
		{
			for (ClanRules.Entry entry : reloaded.entries())
			{
				reloaded.put(new ClanRules.Entry(entry.clanId() + 10, entry.roll(), entry.crest())); // a hot founding recorded while the pass reads
			}
		}
		catch (java.util.ConcurrentModificationException e)
		{
			snapshot = false;
		}
		check("the book's entries are a snapshot: a founding recorded mid-read does not break the reader", snapshot && (reloaded.entries().size() == 4));

		final ColdBot member = new ColdBot();
		member.setId(7);
		member.setCharId(9001);
		final ColdBot fresh = new ColdBot();
		fresh.setId(8);
		final List<ColdBot> bots = List.of(member, fresh);
		ClanRules.restoreMembership(bots, Map.of(9001L, 268500001));
		check("membership comes back from the server's rows after a restart; a bot with no character has none", (member.getClanId() == 268500001L) && (fresh.getClanId() == 0L));
		check("a bot that goes hot is linked to its clan once, and again if it lost the link", ClanRules.needsAttach(268500001, false, 268500001) && ClanRules.needsAttach(268500001, true, 0) && !ClanRules.needsAttach(268500001, true, 268500001) && !ClanRules.needsAttach(0, false, 0));
		ClanRules.restoreMembership(bots, Map.of(9001L, 268500001));
		check("and a hot-then-cold bot keeps its clan id", member.getClanId() == 268500001L);
	}

	/** Owner items 17 and 18: one Scroll of Escape per teleported trip, and the walk when the traveller cannot pay the route's fee. */
	static void testClanQuestTrips()
	{
		final ClanQuests.Purse purse = new ClanQuests.Purse(10_000L, 3L, false);
		check("a teleported trip needs a scroll beyond the one kept for home and the fee from what is left", ClanQuests.canTeleport(purse, 0, 0L, 5_000L) && ClanQuests.canTeleport(purse, 1, 5_000L, 5_000L) && !ClanQuests.canTeleport(purse, 2, 0L, 0L) && !ClanQuests.canTeleport(purse, 1, 6_000L, 5_000L));
		final ZoneCatalog.Point here = new ZoneCatalog.Point(83000, 148000, -3400);
		final Map<Long, ZoneCatalog.Point> crew = new java.util.LinkedHashMap<>();
		crew.put(2L, here);
		crew.put(3L, here);
		crew.put(4L, here);
		final Map<Long, Long> rich = Map.of(2L, 50_000L, 3L, 50_000L, 4L, 50_000L);
		final java.util.function.BiFunction<ClanQuests.Purse, Map<Long, Long>, ClanQuests.Result> runWith = (p, held) ->
		{
			final ClanQuests.Fights base = questFights(30_000L, 5, Set.of());
			return ClanQuests.alliance(1L, here, crew, new ClanQuests.Fights()
			{
				@Override
				public ClanQuests.Span span(long bot, String hunt)
				{
					return base.span(bot, hunt);
				}

				@Override
				public ClanQuests.Span partySpan(List<Long> team, String hunt)
				{
					return base.partySpan(team, hunt);
				}

				@Override
				public ZoneCatalog.Point at(String hunt)
				{
					return base.at(hunt);
				}

				@Override
				public long travelMs(ZoneCatalog.Point from, ZoneCatalog.Point to)
				{
					return base.travelMs(from, to);
				}

				@Override
				public ClanQuests.Way way(ZoneCatalog.Point from, ZoneCatalog.Point to)
				{
					final long walk = base.travelMs(from, to);
					return new ClanQuests.Way(walk, Math.min(walk, 30_000L) - 1L, 2_000L); // the teleport always a little sooner, 2000 adena
				}

				@Override
				public ClanQuests.Purse purse(long bot)
				{
					return p;
				}

				@Override
				public ClanQuests.Span fight(List<Long> team, List<Integer> foes)
				{
					return base.fight(team, foes);
				}
			}, held, 60_000L, new Random(3));
		};
		final java.util.function.Function<ClanQuests.Purse, ClanQuests.Result> run = p -> runWith.apply(p, rich);
		final ClanQuests.Result paid = run.apply(new ClanQuests.Purse(1_000_000L, 100L, false));
		final int scrolls = paid.escapes().values().stream().mapToInt(Integer::intValue).sum();
		final long fees = paid.fees().values().stream().mapToLong(Long::longValue).sum();
		check("each teleported trip uses one Scroll of Escape and owes its fee", (scrolls > 1) && (fees == (scrolls * 2_000L)) && paid.done());
		final ClanQuests.Result broke = run.apply(new ClanQuests.Purse(0L, 100L, false));
		check("a traveller that cannot pay the fee walks: no scroll, no fee, a longer run", broke.escapes().isEmpty() && broke.fees().isEmpty() && (broke.ms() > paid.ms()));
		final ClanQuests.Result free = run.apply(new ClanQuests.Purse(0L, 100L, true));
		check("a free teleport needs no adena: it teleports and owes nothing", (free.escapes().values().stream().mapToInt(Integer::intValue).sum() == scrolls) && free.fees().isEmpty());
		final ClanQuests.Result one = run.apply(new ClanQuests.Purse(1_000_000L, 1L, false));
		check("with one scroll it walks every trip (the scroll is for home)", one.escapes().isEmpty());
		final ClanQuests.Result three = run.apply(new ClanQuests.Purse(1_000_000L, 3L, false));
		check("with three scrolls each traveller teleports at most twice", !three.escapes().isEmpty() && three.escapes().values().stream().allMatch(n -> n <= 2));
		final Map<Long, Long> justEnough = Map.of(2L, ClanQuests.CHEST_FEE, 3L, ClanQuests.CHEST_FEE, 4L, ClanQuests.CHEST_FEE);
		final ClanQuests.Result payerShort = runWith.apply(new ClanQuests.Purse(1_000_000L, 100L, false), justEnough);
		final ClanQuests.Result payerWalked = runWith.apply(new ClanQuests.Purse(1_000_000L, 1L, false), justEnough);
		check("the trips' fees come out of the adena Athrea is paid from", !payerShort.done() && payerShort.reason().contains("Athrea") && payerWalked.done());
		final long tight = ClanQuests.CHEST_FEE + 2_000L; // Athrea's fee and one trip's fee
		final ClanQuests.Result kept = runWith.apply(new ClanQuests.Purse(tight, 100L, false), Map.of(2L, tight, 3L, tight, 4L, tight));
		check("Q501 herb hunters' teleports keep Athrea's fee: a tight purse still pays her", kept.done() && kept.fees().entrySet().stream().filter(e -> e.getKey() != 1L).allMatch(e -> e.getValue() <= 2_000L));
		check("a teleport keeps a reserve only when it costs a fee", ClanQuests.canTeleport(new ClanQuests.Purse(tight, 3L, false), 0, 0L, 2_000L, ClanQuests.CHEST_FEE) && !ClanQuests.canTeleport(new ClanQuests.Purse(tight, 3L, false), 0, 1L, 2_000L, ClanQuests.CHEST_FEE) && ClanQuests.canTeleport(new ClanQuests.Purse(0L, 3L, true), 0, 0L, 0L, ClanQuests.CHEST_FEE));
		final ClanQuests.Saved saved = new ClanQuests.Saved(5, ClanQuests.ALLIANCE_MANIFESTO, 9L, 60_000L, 1_000L, 1L, here, new java.util.LinkedHashMap<>(crew), new java.util.LinkedHashMap<>(rich), new ArrayList<>(), new java.util.LinkedHashMap<>(Map.of(1L, new ClanQuests.Purse(123L, 4L, true), 2L, new ClanQuests.Purse(5L, 2L, false))));
		final ClanQuests.Saved back = ClanQuests.decode(ClanQuests.encode(new ClanQuests.Book(List.of(saved), Map.of()))).runs().get(0);
		check("the purses are saved with the run", back.purses().equals(saved.purses()));
		final ClanQuests.Saved old = ClanQuests.decode("run|5|3874|9|60000|1000|1|1,2,3\nmember|2|1,2,3|10\n").runs().get(0);
		check("a run saved before purses reads back with none", old.purses().isEmpty() && (old.adena().get(2L) == 10L));
	}

	/** Owner item 1: the academy, royal guards and orders of knights, and the academy's graduation, by the server's rules. */
	static void testClanUnits()
	{
		check("the academy takes level 40 and below with no 2nd class (Clan.java:2274)", ClanRules.mayJoinAcademy(40, 1) && ClanRules.mayJoinAcademy(1, 0) && !ClanRules.mayJoinAcademy(41, 1) && !ClanRules.mayJoinAcademy(30, 2) && !ClanRules.mayJoinAcademy(30, -1));
		check("a member graduates at its 2nd class change, only with a join level", ClanRules.graduates(20, 2) && ClanRules.graduates(20, 3) && !ClanRules.graduates(20, 1) && !ClanRules.graduates(0, 2));
		check("the graduation pays the server's reputation by join level (400 to 16, 170 from 39, 10 less a level between)", (ClanRules.graduationReputation(10, 170, 400) == 400) && (ClanRules.graduationReputation(16, 170, 400) == 400) && (ClanRules.graduationReputation(20, 170, 400) == 360) && (ClanRules.graduationReputation(38, 170, 400) == 180) && (ClanRules.graduationReputation(39, 170, 400) == 170) && (ClanRules.graduationReputation(40, 170, 400) == 170));
		final java.util.List<ClanRules.SkillOption> skillOptions = java.util.List.of(new ClanRules.SkillOption(370, 1, 500, true), new ClanRules.SkillOption(376, 1, 1000, true), new ClanRules.SkillOption(377, 1, 1000, true), new ClanRules.SkillOption(375, 1, 3900, true), new ClanRules.SkillOption(378, 1, 3900, false));
		final Set<ClanRules.ClanRole> tankDamage = Set.of(ClanRules.ClanRole.TANK, ClanRules.ClanRole.DAMAGE);
		check("a clan skill helping the members' roles beats a cheaper one that helps all", ClanRules.pickSkill(skillOptions, tankDamage, 5_000, 0).skillId() == 376);
		check("a clan skill for a role the clan lacks is not taken (Clarity needs a healer or buffer)", ClanRules.pickSkill(java.util.List.of(new ClanRules.SkillOption(375, 1, 900, true)), tankDamage, 5_000, 0) == null);
		check("the reputation reserve is kept: what leaves it short is skipped, the universal skill is taken", ClanRules.pickSkill(skillOptions, tankDamage, 1_900, 1_000).skillId() == 370);
		check("the clan skill items are not special raid loot: the trader never buys them (they reach the bag, then the warehouse)", ClanRules.isSkillItem(8166) && ClanRules.isSkillItem(8176) && !ClanRules.isSkillItem(1419));
		check("a skill whose item the clan lacks is not taken", ClanRules.pickSkill(java.util.List.of(new ClanRules.SkillOption(378, 1, 900, false)), tankDamage, 9_000, 0) == null);
		check("the reserve is the next level's cost while below the ambition, plus the wanted unit", (ClanRules.skillReserve(5, 8, new int[] {5_000, 10_000, 20_000}, 0) == 5_000) && (ClanRules.skillReserve(8, 8, new int[] {5_000, 10_000, 20_000}, 0) == 0) && (ClanRules.skillReserve(6, 6, new int[] {5_000, 10_000, 20_000}, 3_000) == 3_000));
		final int[] req = { 30, 50, 80 };
		check("no unit while the pledges hold the clan's aim", ClanRules.nextSubUnit(8, 8, 50_000, 40, 40, Set.of(), 5_000, 10_000, req) == ClanRules.MAIN);
		check("no unit below clan level 5", ClanRules.nextSubUnit(4, 8, 50_000, 80, 40, Set.of(), 5_000, 10_000, req) == ClanRules.MAIN);
		check("the academy first, at level 5, for no reputation", ClanRules.nextSubUnit(5, 8, 0, 80, 40, Set.of(), 5_000, 10_000, req) == ClanRules.ACADEMY);
		check("no royal guard at level 5", ClanRules.nextSubUnit(5, 5, 50_000, 80, 60, Set.of(ClanRules.ACADEMY), 5_000, 10_000, req) == ClanRules.MAIN);
		check("no royal guard while the pledges hold the next level's members: the reputation goes to the level (level 6: 60 hold level 7's 50)", ClanRules.nextSubUnit(6, 8, 50_000, 80, 60, Set.of(ClanRules.ACADEMY), 5_000, 10_000, req) == ClanRules.MAIN);
		check("a royal guard at level 7 for its reputation when level 8's 80 do not fit", ClanRules.nextSubUnit(7, 8, 6_000, 80, 60, Set.of(ClanRules.ACADEMY), 5_000, 10_000, req) == 100);
		check("and a clan at its ambition fills to its aim", ClanRules.nextSubUnit(6, 6, 6_000, 80, 60, Set.of(ClanRules.ACADEMY), 5_000, 10_000, req) == 100);
		check("nor below its cost", ClanRules.nextSubUnit(7, 8, 4_999, 80, 60, Set.of(ClanRules.ACADEMY), 5_000, 10_000, req) == ClanRules.MAIN);
		check("the second royal guard after the first", ClanRules.nextSubUnit(7, 8, 6_000, 100, 80 - 1, Set.of(ClanRules.ACADEMY, 100), 5_000, 10_000, req) == 200);
		check("orders of knights from level 7 for their cost, in the server's order", (ClanRules.nextSubUnit(8, 8, 10_000, 120, 100, Set.of(ClanRules.ACADEMY, 100, 200), 5_000, 10_000, req) == 1001) && (ClanRules.nextSubUnit(8, 8, 10_000, 120, 110, Set.of(ClanRules.ACADEMY, 100, 200, 1001, 1002), 5_000, 10_000, req) == 2001) && (ClanRules.nextSubUnit(8, 8, 9_999, 120, 100, Set.of(ClanRules.ACADEMY, 100, 200), 5_000, 10_000, req) == ClanRules.MAIN) && (ClanRules.nextSubUnit(6, 6, 50_000, 120, 100, Set.of(ClanRules.ACADEMY, 100, 200), 5_000, 10_000, req) == ClanRules.MAIN));
		check("a pledge takes up to its cap and the clan up to its aim", (ClanRules.unitRoom(80, 75, 20, 18) == 2) && (ClanRules.unitRoom(80, 70, 20, 5) == 10) && (ClanRules.unitRoom(80, 80, 20, 0) == 0) && (ClanRules.unitRoom(80, 85, 20, 0) == 0) && (ClanRules.unitRoom(80, 40, 20, 25) == 0));
	}

	static void testClanQuests()
	{
		final ZoneCatalog.Point here = new ZoneCatalog.Point(83000, 148000, -3400);
		final Map<Long, ZoneCatalog.Point> crew = new java.util.LinkedHashMap<>();
		crew.put(2L, here);
		crew.put(3L, here);
		crew.put(4L, here);
		final Map<Long, Long> rich = Map.of(2L, 50_000L, 3L, 50_000L, 4L, 50_000L);
		boolean allDone = true;
		boolean statueOnly = true;
		for (int seed = 0; seed < 40; seed++)
		{
			final ClanQuests.Result r = ClanQuests.alliance(1L, here, crew, questFights(30_000L, 5, Set.of()), rich, 60_000L, new Random(seed));
			allDone &= r.done() && (r.fee() == ClanQuests.CHEST_FEE) && crew.containsKey(r.payer());
			statueOnly &= r.deaths().values().stream().mapToInt(Integer::intValue).sum() <= 3; // nobody dies hunting in the stub: only the statue kills
		}
		check("Q501 is done with quick hunts, every roll of the dice: the chests always give the fourth bingo by the sixteenth, a member pays Athrea", allDone);
		check("and only the Statue of Offering kills (at most once each member)", statueOnly);
		final ClanQuests.Result slow = ClanQuests.alliance(1L, here, crew, questFights(ClanQuests.POISON_MS, 1, Set.of()), rich, 60_000L, new Random(1));
		check("Q501 is lost when the herbs and the Blood come back after the poison wore off", !slow.done() && slow.reason().contains("poison"));
		final ClanQuests.Result poor = ClanQuests.alliance(1L, here, crew, questFights(30_000L, 5, Set.of()), Map.of(), 60_000L, new Random(1));
		check("and when the member with the first herb cannot pay Athrea", !poor.done() && poor.reason().contains("pay"));
		final ClanQuests.Result dry = ClanQuests.alliance(1L, here, crew, questFights(30_000L, 5, Set.of("vanor")), rich, 60_000L, new Random(1));
		check("a hunt with no kills is given up, not played forever", !dry.done() && dry.reason().contains("vanor"));
		final Map<Long, ZoneCatalog.Point> hunters = new java.util.LinkedHashMap<>(crew);
		final ClanQuests.Result seal = ClanQuests.aspiration(1L, here, hunters, questFights(30_000L, 5, Set.of()), 60_000L, new Random(7));
		check("Q503 is done with quick hunts: eggs, power stones, the six keys and the coffer", seal.done() && (seal.ms() > 0L) && seal.log().contains("Opened the Coffer for the Scepter of Judgement"));
		final ClanQuests.Result noKeys = ClanQuests.aspiration(1L, here, hunters, questFights(30_000L, 5, Set.of("keymaster")), 60_000L, new Random(7));
		check("Q503 stops when the Grave Keymasters cannot be killed", !noKeys.done() && noKeys.reason().contains("Keys"));
		final ClanQuests.Result wyrms = ClanQuests.aspiration(1L, here, hunters, questFights(30_000L, 5, Set.of("blitz")), 60_000L, new Random(7));
		check("Q503 stops when the Blitz Wyrms beat the party, each try costing every fighter a death", !wyrms.done() && wyrms.reason().contains("Blitz") && wyrms.deaths().values().stream().allMatch(d -> d == 5) && (wyrms.deaths().size() == 4));
		// Athrea's fee only when the chests were fought: a chest fight that cannot be played (null) spawns nothing to pay for; a lost one does.
		final ClanQuests.Fights base = questFights(30_000L, 5, Set.of());
		final ClanQuests.Fights noChests = new ClanQuests.Fights()
		{
			@Override
			public ClanQuests.Span span(long bot, String hunt)
			{
				return base.span(bot, hunt);
			}

			@Override
			public ClanQuests.Span partySpan(List<Long> team, String hunt)
			{
				return base.partySpan(team, hunt);
			}

			@Override
			public ZoneCatalog.Point at(String hunt)
			{
				return base.at(hunt);
			}

			@Override
			public long travelMs(ZoneCatalog.Point from, ZoneCatalog.Point to)
			{
				return base.travelMs(from, to);
			}

			@Override
			public ClanQuests.Span fight(List<Long> team, List<Integer> foes)
			{
				return null;
			}
		};
		final ClanQuests.Result unplayed = ClanQuests.alliance(1L, here, crew, noChests, rich, 60_000L, new Random(1));
		check("Q501: chests that could not be fought cost no fee", !unplayed.done() && (unplayed.fee() == 0L) && (unplayed.payer() == 0L));
		final ClanQuests.Result lostChests = ClanQuests.alliance(1L, here, crew, questFights(30_000L, 5, Set.of("chests")), rich, 60_000L, new Random(1));
		check("and chests fought and lost still cost Athrea's fee", !lostChests.done() && (lostChests.fee() == ClanQuests.CHEST_FEE) && crew.containsKey(lostChests.payer()));
		check("the run's spawned foes are measured up front: Q501 all five chests, Q503 the Blitz Wyrm and the Grave Keymaster", ClanQuests.spawnedFoes(ClanQuests.ALLIANCE_MANIFESTO).equals(List.of(27173, 27174, 27175, 27176, 27177)) && ClanQuests.spawnedFoes(ClanQuests.SEAL_OF_ASPIRATION).equals(List.of(27178, 27179)));
		check("only the members who fight them are measured: Q501 the three herb hunters (one pays and fights the chests), Q503 everyone", ClanQuests.spawnedFighters(ClanQuests.ALLIANCE_MANIFESTO, List.of(1L, 2L, 3L, 4L)).equals(List.of(2L, 3L, 4L)) && ClanQuests.spawnedFighters(ClanQuests.SEAL_OF_ASPIRATION, List.of(1L, 2L, 3L)).equals(List.of(1L, 2L, 3L)));
		check("a not-ready quest fight waits until the cap, then is played", ClanQuests.waitForMeasures(1_000L, 1_000L + 59_999L, 60_000L) && !ClanQuests.waitForMeasures(1_000L, 1_000L + 60_000L, 60_000L));
	}

	/** The clan director replays a run's script every tick with the same dice, answering the fights it played before from a record (LivingClans.replay). */
	static void testClanQuestReplay()
	{
		final ZoneCatalog.Point here = new ZoneCatalog.Point(83000, 148000, -3400);
		final Map<Long, ZoneCatalog.Point> crew = new java.util.LinkedHashMap<>();
		crew.put(2L, here);
		crew.put(3L, here);
		crew.put(4L, here);
		final ClanQuests.Result whole = ClanQuests.aspiration(1L, here, crew, questFights(30_000L, 2, Set.of()), 60_000L, new Random(11));
		// The same run, one new fight a "tick": every replay starts over and stops at the first fight not played yet.
		final List<ClanQuests.Span> played = new ArrayList<>();
		final ClanQuests.Fights live = questFights(30_000L, 2, Set.of());
		ClanQuests.Result replayed = null;
		int ticks = 0;
		while ((replayed == null) && (ticks++ < 10_000))
		{
			final int[] next = { 0 };
			final boolean[] fought = { false };
			final java.util.function.Function<Supplier<ClanQuests.Span>, ClanQuests.Span> play = fight ->
			{
				if (next[0] < played.size())
				{
					return played.get(next[0]++);
				}
				if (fought[0])
				{
					throw new IllegalStateException("wait");
				}
				fought[0] = true;
				played.add(fight.get());
				return played.get(next[0]++);
			};
			try
			{
				replayed = ClanQuests.aspiration(1L, here, crew, new ClanQuests.Fights()
				{
					@Override
					public ClanQuests.Span span(long bot, String hunt)
					{
						return play.apply(() -> live.span(bot, hunt));
					}

					@Override
					public ClanQuests.Span partySpan(List<Long> team, String hunt)
					{
						return play.apply(() -> live.partySpan(team, hunt));
					}

					@Override
					public ZoneCatalog.Point at(String hunt)
					{
						return live.at(hunt);
					}

					@Override
					public long travelMs(ZoneCatalog.Point from, ZoneCatalog.Point to)
					{
						return live.travelMs(from, to);
					}

					@Override
					public ClanQuests.Span fight(List<Long> team, List<Integer> foes)
					{
						return play.apply(() -> live.fight(team, foes));
					}
				}, 60_000L, new Random(11));
			}
			catch (IllegalStateException e)
			{
				// waits for the next tick
			}
		}
		check("a clan quest replayed one fight a tick ends as the run played at once", (replayed != null) && (replayed.done() == whole.done()) && (replayed.ms() == whole.ms()) && replayed.log().equals(whole.log()) && (played.size() > 1));
	}

	/** Clan quest runs: their trips (time and gatekeeper fees), each fight told when it is due, and a run saved mid-way that goes on after a restart. */
	static void testClanQuestRuns()
	{
		// Trips: Alpha -> Beta -> Gamma by gatekeeper (5,000 + 3,000), no direct way from Alpha to Gamma.
		final ZoneCatalog.Town alpha = new ZoneCatalog.Town("Alpha", new ZoneCatalog.Point(0, 0, 0), new ZoneCatalog.Point(0, 0, 0), new ZoneCatalog.Point(0, 0, 0), Map.of("Beta", 5_000L), Map.of());
		final ZoneCatalog.Town beta = new ZoneCatalog.Town("Beta", new ZoneCatalog.Point(100_000, 0, 0), new ZoneCatalog.Point(100_000, 0, 0), new ZoneCatalog.Point(100_000, 0, 0), Map.of("Alpha", 5_000L, "Gamma", 3_000L), Map.of());
		final ZoneCatalog.Town gamma = new ZoneCatalog.Town("Gamma", new ZoneCatalog.Point(200_000, 0, 0), new ZoneCatalog.Point(200_000, 0, 0), new ZoneCatalog.Point(200_000, 0, 0), Map.of("Beta", 3_000L), Map.of());
		final ZoneCatalog towns = new ZoneCatalog(List.of(alpha, beta, gamma), List.of());
		final ZoneCatalog.Point start = new ZoneCatalog.Point(1_000, 0, 0);
		final ZoneCatalog.Point far = new ZoneCatalog.Point(200_500, 0, 0);
		final ClanQuests.Way longWay = ClanQuests.ways(start, far, towns, 100.0, 20_000L);
		check("a far stop is reached by a Scroll of Escape and two gatekeeper hops (a scroll's cast each) and a walk, paying both fees",
			(longWay.teleportMs() == ((3 * 20_000L) + TravelLeg.walk(gamma.arrival(), far, 0L, 100.0).durationMs())) && (longWay.fee() == 8_000L) && (longWay.teleportMs() < longWay.walkMs()));
		final ClanQuests.Way shortWay = ClanQuests.ways(start, new ZoneCatalog.Point(3_000, 0, 0), towns, 100.0, 20_000L);
		check("a near stop is sooner on foot", (shortWay.walkMs() == 20_000L) && (shortWay.walkMs() < shortWay.teleportMs()));
		final ZoneCatalog island = new ZoneCatalog(List.of(alpha, new ZoneCatalog.Town("Gamma", gamma.arrival(), gamma.gatekeeper(), gamma.grocer(), Map.of(), Map.of())), List.of());
		check("with no gatekeeper way it walks, however far", ClanQuests.ways(start, far, island, 100.0, 20_000L).teleportMs() == Long.MAX_VALUE);

		// Every fight is told when it starts on the run's clock, in order, before it is asked for; the fees are added up per traveller.
		final ZoneCatalog.Point here = new ZoneCatalog.Point(83000, 148000, -3400);
		final Map<Long, ZoneCatalog.Point> crew = new java.util.LinkedHashMap<>();
		crew.put(2L, here);
		crew.put(3L, here);
		crew.put(4L, here);
		final ClanQuests.Fights stub = questFights(30_000L, 2, Set.of());
		final List<Long> dues = new ArrayList<>();
		final int[] asked = { 0 };
		final int[] trips = { 0 };
		final ClanQuests.Fights timed = new ClanQuests.Fights()
		{
			@Override
			public ClanQuests.Span span(long bot, String hunt)
			{
				asked[0]++;
				return stub.span(bot, hunt);
			}

			@Override
			public ClanQuests.Span partySpan(List<Long> team, String hunt)
			{
				asked[0]++;
				return stub.partySpan(team, hunt);
			}

			@Override
			public ZoneCatalog.Point at(String hunt)
			{
				return stub.at(hunt);
			}

			@Override
			public long travelMs(ZoneCatalog.Point from, ZoneCatalog.Point to)
			{
				return stub.travelMs(from, to);
			}

			@Override
			public ClanQuests.Way way(ZoneCatalog.Point from, ZoneCatalog.Point to)
			{
				trips[0]++;
				final long walk = stub.travelMs(from, to);
				return new ClanQuests.Way(walk, walk - 1L, 10L); // always teleported (no purse: by time), 10 adena
			}

			@Override
			public void due(long ms)
			{
				dues.add(ms);
			}

			@Override
			public ClanQuests.Span fight(List<Long> team, List<Integer> foes)
			{
				asked[0]++;
				return stub.fight(team, foes);
			}
		};
		final ClanQuests.Result seal = ClanQuests.aspiration(1L, here, crew, timed, 60_000L, new Random(11));
		check("each fight is told its start first, the first one after the walks to it (Gustav, Martien, Kurtz, Lutz), none after the run's end",
			seal.done() && (dues.size() == asked[0]) && (dues.get(0) > 0L) && dues.stream().allMatch(t -> t <= seal.ms()));
		check("the gatekeeper fees are added up per traveller, the leader's walks too", (seal.fees().values().stream().mapToLong(Long::longValue).sum() == (10L * trips[0])) && (seal.fees().getOrDefault(1L, 0L) > 0L));

		// A run saved after some fights, read back and replayed with those fights answered from the record, ends as the run played at once.
		final ClanQuests.Result whole = ClanQuests.aspiration(1L, here, crew, questFights(30_000L, 2, Set.of()), 60_000L, new Random(11));
		final List<ClanQuests.Span> played = new ArrayList<>();
		final ClanQuests.Fights live = questFights(30_000L, 2, Set.of());
		final int cut = 7;
		final java.util.function.Function<Supplier<ClanQuests.Span>, ClanQuests.Span> record = fight ->
		{
			if (played.size() >= cut)
			{
				throw new IllegalStateException("restart");
			}
			final ClanQuests.Span span = fight.get();
			played.add(span);
			return span;
		};
		try
		{
			ClanQuests.aspiration(1L, here, crew, recording(live, record), 60_000L, new Random(11));
		}
		catch (IllegalStateException e)
		{
			// the server stops here
		}
		final ClanQuests.Span real = played.get(1);
		played.set(1, null); // a fight that could not be fought is saved too
		final ClanQuests.Saved saved = new ClanQuests.Saved(268_500_001, ClanQuests.SEAL_OF_ASPIRATION, 11L, 60_000L, 5_000L, 1L, here, crew, Map.of(2L, 10L, 3L, 20L, 4L, 30L), played);
		final String text = ClanQuests.encode(new ClanQuests.Book(List.of(saved), Map.of(268_500_002, 99L)));
		final ClanQuests.Book back = ClanQuests.decode(text);
		check("a saved run reads back as it was: the members, where they stood, their adena, the fights played (a null one too), the retry times",
			(back.runs().size() == 1) && back.runs().get(0).equals(saved) && back.retryAt().equals(Map.of(268_500_002, 99L)) && (back.runs().get(0).played().get(1) == null));
		check("a broken saved run is dropped, the others are kept", ClanQuests.decode(text + "run|1|2|x\nmember|9|1,2,3|0\n" + text).runs().equals(List.of(saved, saved)));
		played.set(1, real); // back to what was really fought, for the replay
		final List<ClanQuests.Span> restored = new ArrayList<>(ClanQuests.decode(ClanQuests.encode(new ClanQuests.Book(List.of(new ClanQuests.Saved(1, ClanQuests.SEAL_OF_ASPIRATION, 11L, 60_000L, 0L, 1L, here, crew, Map.of(), played)), Map.of()))).runs().get(0).played());
		final int[] next = { 0 };
		final ClanQuests.Result resumed = ClanQuests.aspiration(1L, here, crew, recording(live, fight -> (next[0] < restored.size()) ? restored.get(next[0]++) : fight.get()), 60_000L, new Random(11));
		check("a run saved mid-way goes on after a restart and ends as the run played at once", (resumed.done() == whole.done()) && (resumed.ms() == whole.ms()) && resumed.log().equals(whole.log()) && (next[0] == cut));

		// Clan levels 6 to 8 take reputation and members (Clan.levelUpClan); the defaults of Feature.ini (C5 patch notes, owner decision R8): 10,000/20,000/40,000 and 30/80/120.
		final int[] costs = { 10_000, 20_000, 40_000 };
		final int[] members = { 30, 80, 120 };
		check("a level 5 clan with 10,000 reputation and 30 members goes to 6 for 10,000", ClanRules.reputationCost(5, 8, 10_000, 30, costs, members) == 10_000);
		check("not one point or one member short", (ClanRules.reputationCost(5, 8, 9_999, 30, costs, members) < 0) && (ClanRules.reputationCost(5, 8, 10_000, 29, costs, members) < 0));
		check("level 7 to 8 costs 40,000 and 120 members; none past 8, none below 5, none past the ambition",
			(ClanRules.reputationCost(7, 8, 40_000, 120, costs, members) == 40_000) && (ClanRules.reputationCost(8, 9, 99_999, 999, costs, members) < 0) && (ClanRules.reputationCost(4, 8, 99_999, 999, costs, members) < 0) && (ClanRules.reputationCost(5, 5, 99_999, 999, costs, members) < 0));
	}

	static void testClanCastleRules()
	{
		check("castle mercenaries: the cheapest allowed ticket wins (lowest id on a tie), none when nothing is allowed or priced", (ClanCastleRules.cheapestTicket(new int[]{1, 2, 3, 4}, id -> id != 2, id -> (id == 4) ? 0 : (id == 3) ? 10 : 20) == 3) && (ClanCastleRules.cheapestTicket(new int[]{5, 6}, id -> true, id -> 7) == 5) && (ClanCastleRules.cheapestTicket(new int[]{5}, id -> false, id -> 7) == 0));
		check("castle mercenaries: bought up to the cap less those placed, only from the treasury above the reserve", (ClanCastleRules.mercCount(10_000_000L, 50_000, 0, 5) == 5) && (ClanCastleRules.mercCount(10_000_000L, 50_000, 3, 5) == 2) && (ClanCastleRules.mercCount(10_000_000L, 50_000, 5, 5) == 0) && (ClanCastleRules.mercCount(1_100_000L, 50_000, 0, 5) == 2) && (ClanCastleRules.mercCount(900_000L, 50_000, 0, 5) == 0) && (ClanCastleRules.mercCount(10_000_000L, 0, 0, 5) == 0));
		long mercTreasury = 10_000_000L;
		int mercBought = 0;
		while (ClanCastleRules.mercCount(mercTreasury, 50_000, mercBought, ClanCastleRules.MERC_CAP) > 0)
		{
			mercTreasury -= 50_000;
			mercBought++;
		}
		check("castle mercenaries: the buying loop (stop when none more) buys the cap from an empty keep, not fewer", mercBought == ClanCastleRules.MERC_CAP);
		check("the Seal of Strife has an effect only in the validation period", (SevenSignsRules.strifeInForce(false, SevenSignsRules.CABAL_DAWN) == SevenSignsRules.CABAL_NULL) && (SevenSignsRules.strifeInForce(true, SevenSignsRules.CABAL_DUSK) == SevenSignsRules.CABAL_DUSK));
		check("castle tax limit follows the Seal of Strife: Dawn 25, Dusk 5, none 15", (ClanCastleRules.taxLimit(true, false) == 25) && (ClanCastleRules.taxLimit(false, true) == 5) && (ClanCastleRules.taxLimit(false, false) == 15));
		final int greedy = ClanCastleRules.taxPick(new BotTraits(0, 100, 50, 100), 15);
		final int kind = ClanCastleRules.taxPick(new BotTraits(100, 0, 50, 0), 15);
		check("castle tax: a driven aggressive lord taxes more than a sociable gentle one, both inside 1 to the limit, no traits is the middle", (greedy > kind) && (kind >= 1) && (greedy <= 15) && (ClanCastleRules.taxPick(null, 15) == ClanCastleRules.taxPick(new BotTraits(50, 50, 50, 50), 15)) && (ClanCastleRules.taxPick(null, 0) == 0));
		check("castle tax changes rarely: not again inside the rest, at once when never set or over the new limit, never to the same rate", (ClanCastleRules.taxChange(9, 12, 15, 1_000L) == -1) && (ClanCastleRules.taxChange(9, 12, 15, ClanCastleRules.TAX_REST_MS) == 12) && (ClanCastleRules.taxChange(0, 9, 15, 0L) == 9) && (ClanCastleRules.taxChange(20, 5, 5, 0L) == 5) && (ClanCastleRules.taxChange(9, 9, 15, Long.MAX_VALUE) == -1));
		// seed 5016 style numbers: limit 8100 seeds at 5 to 10 adena, crops 9000 at 3 to 9
		final ClanCastleRules.Crop busy = new ClanCastleRules.Crop(5016, 5073, 10, 8100, 9000, 5, 10, 6, 3, 9, 4, 40, 0, 0);
		final ClanCastleRules.Crop sold = new ClanCastleRules.Crop(5017, 5068, 13, 8100, 9000, 5, 10, 6, 3, 9, 4, 0, 1000, 200);
		final ClanCastleRules.Crop idle = new ClanCastleRules.Crop(5018, 5065, 16, 8100, 9000, 5, 10, 6, 3, 9, 4, 0, 0, 0);
		final ClanCastleRules.ManorPlan plan = ClanCastleRules.manorPlan(List.of(busy, sold, idle), 100_000_000L);
		check("manor plan: sized from hunters and last sales, a crop nobody wants is left out", (plan.seeds().size() == 2) && (plan.seeds().get(0).id() == 5017) && (plan.seeds().get(0).amount() == 1200) && (plan.seeds().get(1).id() == 5016) && (plan.seeds().get(1).amount() == 400) && (plan.crops().size() == 2));
		boolean sane = true;
		for (ClanCastleRules.Line line : plan.seeds())
		{
			sane &= (line.amount() > 0) && (line.amount() <= 8100) && (line.price() >= 5) && (line.price() <= 10);
		}
		for (ClanCastleRules.Line line : plan.crops())
		{
			sane &= (line.amount() > 0) && (line.amount() <= 9000) && (line.price() >= 3) && (line.price() <= 9);
		}
		check("manor plan stays inside the server's limits and price ranges", sane);
		final ClanCastleRules.ManorPlan poor = ClanCastleRules.manorPlan(List.of(busy, sold), 10_000L);
		check("manor plan costs at most half the treasury, and nothing is planned from an empty treasury or a world with no demand", (poor.cost() <= 5_000L) && (poor.cost() > 0L) && ClanCastleRules.manorPlan(List.of(busy), 0L).isEmpty() && ClanCastleRules.manorPlan(List.of(idle), 100_000_000L).isEmpty());
		check("manor price: the reference inside the range, never 0", (ClanCastleRules.price(2, 5, 10) == 5) && (ClanCastleRules.price(50, 5, 10) == 10) && (ClanCastleRules.price(0, 0, 0) == 1));
		check("door upgrade price follows the Seal of Strife: x3 Dusk, x0.8 Dawn, as the chamberlain's", (ClanCastleRules.sealPrice(3_000_000, false, false) == 3_000_000) && (ClanCastleRules.sealPrice(3_000_000, true, false) == 2_400_000) && (ClanCastleRules.sealPrice(750_000, false, true) == 2_250_000) && (ClanCastleRules.sealPrice(1_600_001, true, false) == 1_280_000));
		final int[] none =
		{
			0,
			0,
			0,
			0
		};
		final java.util.function.IntBinaryOperator prices = (kindId, level) -> (kindId == 1 ? 3_000_000 : kindId == 2 ? 750_000 : 1_600_000) * (level == 2 ? 1 : level == 3 ? 2 : 3);
		check("defence: nothing is spent from a treasury at its reserve, the reserve is the larger of 1M and 40%", ClanCastleRules.defensePlan(1_000_000L, none, prices).isEmpty() && (ClanCastleRules.reserve(10_000_000L) == 4_000_000L) && (ClanCastleRules.reserve(100L) == 1_000_000L));
		final List<ClanCastleRules.Upgrade> bought = ClanCastleRules.defensePlan(10_000_000L, none, prices);
		long total = 0L;
		for (ClanCastleRules.Upgrade upgrade : bought)
		{
			total += upgrade.price();
		}
		check("defence: the cheapest door first, the best level the money above the reserve pays for, the reserve kept", (bought.get(0).kind() == 2) && (bought.get(0).level() == 5) && (total <= (10_000_000L - ClanCastleRules.reserve(10_000_000L))));
		final int[] done =
		{
			0,
			5,
			5,
			3
		};
		check("defence: a door already at the level is not bought again, a better level is", ClanCastleRules.defensePlan(1_000_000_000L, done, prices).stream().allMatch(u -> u.kind() == 3 ? (u.level() == 5) : false) && (ClanCastleRules.defensePlan(1_000_000_000L, done, prices).size() == 1));
	}

	static void testClanTreasury()
	{
		final java.util.function.IntPredicate none = item -> false;
		final java.util.function.IntPredicate all = item -> true;
		final ClanRules.Cost first = ClanRules.levelUpCost(0, 2, 30_000L, 650_000L, none);
		final ClanRules.Cost second = ClanRules.levelUpCost(1, 2, 150_000L, 2_500_000L, none);
		check("a clan with funds and a qualifying leader levels up and pays exactly the server cost (0 to 1: 30,000 SP and 650,000 adena)", (first != null) && (first.sp() == 30_000L) && (first.adena() == 650_000L) && (first.item() == 0));
		check("1 to 2 costs 150,000 SP and 2,500,000 adena", (second != null) && (second.sp() == 150_000L) && (second.adena() == 2_500_000L));
		check("a poor clan does not (one adena short), nor a leader short of SP", (ClanRules.levelUpCost(0, 2, 30_000L, 649_999L, none) == null) && (ClanRules.levelUpCost(0, 2, 29_999L, 650_000L, none) == null) && (ClanRules.levelUpCost(1, 2, 150_000L, 2_499_999L, none) == null));
		check("level 2 to 3 needs the Blood Mark held, level 3 the Manifesto, level 4 the Seal", (ClanRules.levelUpCost(2, 5, 500_000L, 0L, none) == null) && (ClanRules.levelUpCost(2, 5, 500_000L, 0L, all).item() == 1419) && (ClanRules.levelUpCost(3, 5, 1_400_000L, 0L, all).item() == 3874) && (ClanRules.levelUpCost(4, 5, 3_500_000L, 0L, all).item() == 3870));
		check("the level stops at the ambition", (ClanRules.levelUpCost(2, 2, 9_999_999L, 99_999_999L, all) == null) && (ClanRules.levelUpCost(5, 5, 9_999_999L, 99_999_999L, all) == null) && (ClanRules.levelUpCost(1, 2, 9_999_999L, 99_999_999L, all) != null));
		check("level 5 and up need reputation (Phase C3): no cost here, whatever the ambition", (ClanRules.levelCost(5) == null) && (ClanRules.levelUpCost(5, 8, 9_999_999L, 99_999_999L, all) == null) && (ClanRules.levelUpCost(7, 8, 9_999_999L, 99_999_999L, all) == null));
		boolean inBand = true;
		final Random dice = new Random(3);
		for (int i = 0; i < 2000; i++)
		{
			final ClanRules.Roll roll = ClanRules.roll(dice, 30, 80, 120);
			final long paid = ClanRules.tithe(100_000L, roll.tithe(), Long.MAX_VALUE);
			final double[] band = ClanRules.TITHE_BANDS[java.util.Arrays.binarySearch(ClanRules.AMBITIONS, roll.ambition())];
			inBand &= (paid >= Math.floor(100_000L * band[0] / 100.0)) && (paid <= Math.ceil(100_000L * band[1] / 100.0));
		}
		check("the tithe follows its band: 1-10 percent of income, by ambition", inBand && (ClanRules.tithe(100_000L, 3.5, Long.MAX_VALUE) == 3_500L) && (ClanRules.tithe(0L, 5.0, 10L) == 0L));
		check("a member never pays more than it holds", ClanRules.tithe(100_000L, 10.0, 400L) == 400L);
		final DropYield.Items clanItems = new DropYield.Items()
		{
			@Override
			public long sellPrice(int itemId)
			{
				return (itemId == 1419) || (itemId == 900) ? 0L : 100L; // Blood Mark has no price, 900 is a quest item
			}

			@Override
			public boolean herb(int itemId)
			{
				return itemId == 8600;
			}

			@Override
			public boolean carried(int itemId)
			{
				return itemId == 1419;
			}
		};
		final List<DropYield.Drop> bloodQueen = List.of(new DropYield.Drop(1419, 100, 40, 1, 1), new DropYield.Drop(900, 100, 100, 1, 1), new DropYield.Drop(8600, 100, 100, 1, 1));
		final Map<Integer, Double> found = DropYield.counts(bloodQueen, List.of(), false, 60, 60, DropYield.Rates.plain(), clanItems);
		check("an unpriced real drop (Blood Mark) lands in the bag, a herb and a quest item still do not", (found.size() == 1) && found.containsKey(1419) && (found.get(1419) > 0.0));
		check("it adds no loot value", near(DropYield.perKill(bloodQueen, List.of(), false, 60, 60, DropYield.Rates.plain(), clanItems).loot(), 0.0));
		check("the clan items are Blood Mark, Manifesto and Seal", java.util.Arrays.equals(ClanRules.CLAN_ITEMS, new int[] {1419, 3874, 3870}));
		final ClanRules.Pending pending = new ClanRules.Pending();
		pending.add(7, 100L);
		pending.add(7, 50L);
		pending.add(8, 5L);
		pending.add(9, 0L);
		check("the adena waiting for a clan can be read without draining it", (pending.waiting(7) == 150L) && (pending.waiting(9) == 0L) && (pending.waiting(42) == 0L));
		final Map<Integer, Long> drained = pending.drain();
		check("tithes wait and drain whole at the snapshot, then nothing is left to lose", drained.equals(Map.of(7, 150L, 8, 5L)) && pending.drain().isEmpty());
		pending.add(7, 11L, "Ann", 30L);
		pending.add(7, 12L, "Bob", 50L);
		pending.add(7, 11L, "Ann", 20L);
		check("each member's tithes add up in its own share, and the clan's total still reads whole", pending.waiting(7) == 100L);
		final List<ClanRules.Pending.Share> shares = pending.drainShares().get(7);
		check("the shares come oldest first", (shares.size() == 2) && (shares.get(0).botId() == 11L) && (shares.get(0).adena() == 50L) && (shares.get(1).botId() == 12L) && (shares.get(1).adena() == 50L) && pending.drainShares().isEmpty());
		final List<ClanRules.Pending.Share> left = new java.util.ArrayList<>();
		final List<ClanRules.Pending.Share> paid = ClanRules.Pending.credit(shares, 70L, left);
		check("a partial deposit pays the oldest shares first and splits the one it only partly covers", (paid.size() == 2) && (paid.get(0).adena() == 50L) && (paid.get(1).botId() == 12L) && (paid.get(1).adena() == 20L) && (left.size() == 1) && (left.get(0).botId() == 12L) && (left.get(0).adena() == 30L));
		check("a real player's clan gets a tithe in the middle band, 3 to 5 percent (MANUAL)", (ClanRules.PLAYER_CLAN_TITHE >= 3.0) && (ClanRules.PLAYER_CLAN_TITHE <= 5.0) && (ClanRules.tithe(100_000L, ClanRules.PLAYER_CLAN_TITHE, Long.MAX_VALUE) == 4_000L));
		check("a hot leader's cost is judged on its live SP like a cold one's", (ClanRules.levelUpCost(0, 2, 30_000L, 650_000L, item -> false) != null) && (ClanRules.levelUpCost(0, 2, 29_999L, 650_000L, item -> false) == null));
		final int[] cap = {10, 15, 20, 30, 40, 40}; // Clan.getMaxNrOfMembers(0) for levels 0 to 5 (Clan.java:617-654)
		check("the cap grows with the level, and recruiting follows it up to the target", (ClanRules.room(30, cap[0], 10) == 0) && (ClanRules.room(30, cap[1], 10) == 5) && (ClanRules.room(30, cap[3], 10) == 20) && (ClanRules.room(80, cap[4], 10) == 30));
	}

	static void testClanMembership()
	{
		final ClanRules.Settings set = ClanRules.DEFAULTS;
		check("clan settings default to the agreed values (1 day rejoin wait, 5% a day, any player level, 60% yes, 1 hour retry)", (set.rejoinWaitMs() == 86_400_000L) && near(set.leavePercentPerDay(), 5.0) && (set.playerMinLevel() == 1) && near(set.playerBaseChance(), 60.0) && (set.playerRetryMs() == 3_600_000L) && (set.leavesPerPass() == 10) && near(set.playerClanLeaveFactor(), 0.5) && set.playerClanKeepWhileLeaderOnline());

		check("roles come from the class line", (ClanRules.roleOf(90) == ClanRules.ClanRole.TANK) && (ClanRules.roleOf(97) == ClanRules.ClanRole.HEALER) && (ClanRules.roleOf(116) == ClanRules.ClanRole.BUFFER) && (ClanRules.roleOf(118) == ClanRules.ClanRole.CRAFTER) && (ClanRules.roleOf(117) == ClanRules.ClanRole.SPOILER) && (ClanRules.roleOf(93) == ClanRules.ClanRole.DAMAGE));
		final List<ClanRules.ClanRole> roster = List.of(ClanRules.ClanRole.TANK, ClanRules.ClanRole.TANK, ClanRules.ClanRole.TANK, ClanRules.ClanRole.DAMAGE);
		check("a role nobody plays is needed in full, one under its share half, one well covered not at all", near(ClanRules.roleNeed(ClanRules.ClanRole.HEALER, roster), 1.0) && near(ClanRules.roleNeed(ClanRules.ClanRole.DAMAGE, roster), 0.5) && near(ClanRules.roleNeed(ClanRules.ClanRole.TANK, roster), 0.0));

		final BotTraits leaderLike = new BotTraits(90, 95, 50, 50);
		final BotTraits loner = new BotTraits(5, 10, 50, 50);
		check("the leader score favours ambition, sociability and many partners", ClanRules.leaderScore(leaderLike, 20, set) > 0.9 && ClanRules.leaderScore(loner, 0, set) < 0.1);
		final List<ClanRules.Candidate> lead = List.of(new ClanRules.Candidate(1, 70, 90, "z"), new ClanRules.Candidate(2, 20, 90, "z"));
		final Map<Long, Double> scores = Map.of(1L, 0.1, 2L, 0.9);
		check("a class's leader is the best score, not the highest level", ClanRules.chooseLeaders(lead, Set.of(), 1, c -> scores.get(c.id())).get(0).id() == 2L);
		check("without scores the highest level still leads", ClanRules.chooseLeaders(lead, Set.of(), 1).get(0).id() == 1L);

		check("a loner rarely looks for a clan, a sociable bot always does", near(ClanRules.lookChance(0, set), 0.2) && near(ClanRules.lookChance(100, set), 1.0) && near(ClanRules.lookChance(50, set), 0.6));
		final double good = ClanRules.fit(1.0, 5, true, 0, set);
		final double poor = ClanRules.fit(0.0, 0, false, 25, set);
		check("fit: a needed role, partners, the leader's zone and level make a full fit; none of them make none", near(good, 1.0) && near(poor, 0.0) && (ClanRules.fit(1.0, 0, false, 25, set) > ClanRules.fit(0.0, 0, true, 0, set)));

		final ClanRules.Mood content = ClanRules.mood(0.5, false, 30, 80, 0.0, set);
		check("a member with friends in a growing clan is content", (content.unhappiness() < 0.05) && (content.why() == null));
		final ClanRules.Mood lonely = ClanRules.mood(0.0, false, 1, 80, 0.0, set);
		check("a member with no friends in the clan is unhappy for that", (lonely.unhappiness() > 0.3) && "few friends in the clan".equals(lonely.why()));
		check("a slow clan only counts after the patience days, and by the member's ambition", near(ClanRules.mood(0.5, true, 3, 100, 0.0, set).unhappiness(), 0.0) && (ClanRules.mood(0.5, true, 8, 100, 0.0, set).unhappiness() > ClanRules.mood(0.5, true, 8, 20, 0.0, set).unhappiness()));
		check("a much better clan elsewhere counts from a fit 0.25 better", near(ClanRules.mood(0.5, false, 1, 50, 0.2, set).unhappiness(), 0.0) && "another clan suits it better".equals(ClanRules.mood(0.5, false, 1, 50, 0.5, set).why()));

		final long day = 86_400_000L;
		check("leaving: the daily chance is 5% for a fully unhappy bot with no loyalty", near(ClanRules.leaveChance(1.0, 0, false, day, set), 0.05));
		check("leaving: spread over the passes of a day it adds up to the daily chance", Math.abs((1.0 - Math.pow(1.0 - ClanRules.leaveChance(1.0, 0, false, 300_000L, set), 288)) - 0.05) < 1e-9);
		check("leaving: a loyal or content bot never leaves, in a player's clan at half the chance", near(ClanRules.leaveChance(1.0, 100, false, day, set), 0.0) && near(ClanRules.leaveChance(0.0, 0, false, day, set), 0.0) && near(ClanRules.leaveChance(1.0, 0, true, day, set), 0.025) && near(ClanRules.leaveChance(1.0, 50, false, day, set), 0.025));

		final long now = 1_000_000L;
		check("a player in a clan, with a penalty, or a full clan is turned down by the rules", (ClanRules.playerRefusal(40, 7, 0, 5, 10, 0, now, set) != null) && (ClanRules.playerRefusal(40, 0, now + 1, 5, 10, 0, now, set) != null) && (ClanRules.playerRefusal(40, 0, 0, 10, 10, 0, now, set) != null) && (ClanRules.playerRefusal(40, 0, 0, 5, 10, now + 1, now, set) != null));
		check("by default a level 1 player is not turned down for the level, as bots and retail", ClanRules.playerRefusal(1, 0, 0, 5, 10, 0, now, set) == null);
		check("a player who meets the rules goes to the roll", ClanRules.playerRefusal(20, 0, now, 5, 10, now, now, set) == null);
		check("the yes chance: 60%, +20% for a missing role, the leader's sociability moves it 20% either way", near(ClanRules.playerJoinChance(false, 50, set), 0.6) && near(ClanRules.playerJoinChance(true, 50, set), 0.8) && near(ClanRules.playerJoinChance(true, 100, set), 1.0) && near(ClanRules.playerJoinChance(false, 0, set), 0.4));

		final ClanRules.Book book = new ClanRules.Book();
		book.put(new ClanRules.Entry(268500001, new ClanRules.Roll(30, 5, 4.0, ClanRules.Stance.PEACEFUL), "clan-0001"));
		final long t = System.currentTimeMillis();
		book.refuse(42, 268500001, t + 3_600_000L);
		book.refuse(43, 268500001, t - 1L);
		final ClanRules.Book reloaded = new ClanRules.Book();
		reloaded.decode(book.encode());
		check("a player's wait to ask again survives a restart, a wait that is over is not kept", (reloaded.refusedUntil(42, 268500001, t) == (t + 3_600_000L)) && (reloaded.refusedUntil(43, 268500001, t - 10L) == 0L) && (reloaded.refusedUntil(42, 268500002, t) == 0L) && (reloaded.entries().size() == 1));

		check("officers: 20% of the members, at least one once there is a member", (ClanRules.officerSlots(0, 20) == 0) && (ClanRules.officerSlots(3, 20) == 1) && (ClanRules.officerSlots(10, 20) == 2) && (ClanRules.officerSlots(40, 20) == 8));
		check("officers: 3 days in the clan, and loyalty 60 for a bot; a player needs only the days", ClanRules.officerReady(3.0, 60, set) && !ClanRules.officerReady(2.9, 90, set) && !ClanRules.officerReady(10.0, 59, set) && ClanRules.officerReady(3.0, -1, set));
		final ClanRules.Book members = new ClanRules.Book();
		final long first = members.memberSince(42, 268500001, 1_000L);
		final long later = members.memberSince(42, 268500001, 9_000L);
		members.memberSince(43, 268500001, 2_000L);
		members.keepMembers(Set.of(ClanRules.Book.memberKey(42, 268500001)));
		final ClanRules.Book membersReloaded = new ClanRules.Book();
		membersReloaded.decode(members.encode());
		check("a player's time in a living clan counts from when the book first saw it, survives a restart, and is forgotten once it left", (first == 1_000L) && (later == 1_000L) && (membersReloaded.memberSince(42, 268500001, 50_000L) == 1_000L) && (membersReloaded.memberSince(43, 268500001, 50_000L) == 50_000L));

		final ClanRules.Book allies = new ClanRules.Book();
		allies.put(new ClanRules.Entry(268500001, new ClanRules.Roll(30, 5, 4.0, ClanRules.Stance.PEACEFUL), "clan-0001"));
		allies.allyCrest(268500001, "ally-0042");
		allies.allyCrest(268500005, "ally-0007");
		allies.keepAllyCrests(Set.of(268500001));
		final ClanRules.Book alliesReloaded = new ClanRules.Book();
		alliesReloaded.decode(allies.encode());
		check("an alliance's crest set survives a restart, an ended alliance frees its set", "ally-0042".equals(alliesReloaded.allyCrest(268500001)) && (alliesReloaded.allyCrest(268500005) == null) && alliesReloaded.allyCrestSets().equals(Set.of("ally-0042")) && (alliesReloaded.entries().size() == 1));
		alliesReloaded.remove(268500001);
		check("a dissolved leading clan frees its alliance's crest set", (alliesReloaded.allyCrest(268500001) == null) && alliesReloaded.allyCrestSets().isEmpty());

		final ClanGoals.Settings goalSet = ClanGoals.DEFAULTS;
		check("clan goals: 2 goals at the two lowest ambitions, 3 above (FPC-557)", (ClanGoals.goalCount(2, goalSet) == 2) && (ClanGoals.goalCount(5, goalSet) == 2) && (ClanGoals.goalCount(7, goalSet) == 3) && (ClanGoals.goalCount(8, goalSet) == 3));
		final long hallEnd = 10L * 86_400_000L;
		final ClanHalls.Offer hallOffer = new ClanHalls.Offer(22, "Gludio", ClanHalls.needed(20_000_000L, 0L), 500_000L, hallEnd);
		check("clan halls: the Auctioneer's rules (clan level 2, no hall, one auction at a time) and the lowest leading bid", ClanHalls.canBid(2, 0, 0, 22) && ClanHalls.canBid(3, 0, 22, 22) && !ClanHalls.canBid(1, 0, 0, 22) && !ClanHalls.canBid(3, 24, 0, 22) && !ClanHalls.canBid(3, 0, 23, 22) && (hallOffer.needed() == 20_000_000L) && (ClanHalls.needed(20_000_000L, 21_000_000L) == 21_000_000L + 1L));
		check("clan halls: bids only in the last day, within twice the starting bid, and with the bid and 3 weeks of rent spare", ClanHalls.bids(hallOffer, 20_000_000L, 21_500_000L, hallEnd - 86_400_000L) && !ClanHalls.bids(hallOffer, 20_000_000L, 21_500_000L, hallEnd - 86_400_001L) && !ClanHalls.bids(hallOffer, 20_000_000L, 21_499_999L, hallEnd) && !ClanHalls.bids(new ClanHalls.Offer(22, "Gludio", 40_000_001L, 1L, hallEnd), 20_000_000L, 900_000_000L, hallEnd));
		final ClanHalls.Offer giranHall = new ClanHalls.Offer(42, "Giran", 50_000_000L, 1_000_000L, hallEnd);
		final ClanHalls.Offer gludioDear = new ClanHalls.Offer(23, "Gludio", 30_000_000L, 500_000L, hallEnd);
		check("clan halls: prefers the home town's hall even when dearer, else the cheapest, ties to the lowest id", (ClanHalls.pick(List.of(giranHall, gludioDear, hallOffer), "Gludio").hallId() == 22) && (ClanHalls.pick(List.of(giranHall, gludioDear), "Gludio").hallId() == 23) && (ClanHalls.pick(List.of(giranHall, gludioDear), "Dion").hallId() == 23) && (ClanHalls.pick(List.of(), "Dion") == null));
		final Map<Integer, List<ClanHalls.Tier>> hallTiers = Map.of(3, List.of(new ClanHalls.Tier(20, 700L), new ClanHalls.Tier(40, 800L), new ClanHalls.Tier(80, 1_000L)), 4, List.of(new ClanHalls.Tier(5, 2_000L), new ClanHalls.Tier(10, 3_750L)), 6, List.of(new ClanHalls.Tier(1, 2_500L), new ClanHalls.Tier(2, 5_000L)), 1, List.of(new ClanHalls.Tier(1, 7_000L)));
		final Map<Integer, Long> hallDay = Map.of(3, 86_400_000L, 4, 86_400_000L, 6, 86_400_000L, 1, 604_800_000L);
		final List<ClanHalls.Pick> hallRich = ClanHalls.pickFunctions(1_000_000L, hallTiers, hallDay);
		final List<ClanHalls.Pick> hallThin = ClanHalls.pickFunctions(25_000L, hallTiers, hallDay);
		check("clan halls: a rich clan buys HP, MP and support at the top level and no teleport; a thin one a lower HP level and nothing else", (hallRich.size() == 3) && (hallRich.get(0).level() == 80) && (hallRich.get(1).level() == 10) && (hallRich.get(2).level() == 2) && (hallThin.size() == 1) && (hallThin.get(0).type() == 3) && (hallThin.get(0).level() == 40));
		final List<ClanHalls.Pick> hallHeld = List.of(new ClanHalls.Pick(3, 80, 1_000L), new ClanHalls.Pick(6, 2, 5_000L));
		check("clan halls: drops the dearest function a day first until 3 days of fees fit the spare money, keeps all when they fit", ClanHalls.drops(hallHeld, hallDay, 18_000L).isEmpty() && ClanHalls.drops(hallHeld, hallDay, 17_999L).equals(List.of(6)) && ClanHalls.drops(hallHeld, hallDay, 2_999L).equals(List.of(6, 3)));
		check("clan halls: the regeneration shortens a recovery stay by half the stay per function, none without a hall's function", (ClanHalls.recoverMs(600_000L, 0, 0) == 600_000L) && (ClanHalls.recoverMs(600_000L, 100, 100) == 300_000L) && (ClanHalls.recoverMs(600_000L, 100, 0) == 450_000L));
		check("hall sieges: the boss-kill halls (Devastated Castle, Fortress of Resistance, Fortress of the Dead) and the flag wars (Bandit Stronghold, Wild Beast Reserve) are played, and Rainbow Springs is", HallSieges.supported(34) && HallSieges.supported(21) && HallSieges.supported(64) && HallSieges.supported(35) && HallSieges.supported(63) && HallSieges.supported(62) && HallSieges.game(62) && !HallSieges.supported(1) && HallSieges.bossHall(64) && !HallSieges.bossHall(35) && HallSieges.flagWar(63) && !HallSieges.flagWar(34));
		check("hall sieges: each boss hall has its boss, a flag war none", (HallSieges.boss(34) == 35410) && (HallSieges.boss(21) == 35375) && (HallSieges.boss(64) == 35629) && (HallSieges.boss(63) == 0) && (HallSieges.boss(35) == 0));
		check("hall sieges: a flag war has five allies of its own, the first nobody holds is picked, none when all are held", (HallSieges.allies(35).length == 5) && (HallSieges.allies(35)[0] == 35428) && (HallSieges.allies(63)[4] == 35622) && (HallSieges.allies(34).length == 0) && (HallSieges.pickAlly(35, List.of(0, 35428, 35430)) == 35429) && (HallSieges.pickAlly(63, List.of()) == 35618) && (HallSieges.pickAlly(35, List.of(35428, 35429, 35430, 35431, 35432)) == 0));
		check("hall sieges: a flag war takes a fifth clan and not a sixth, and only a leader with the 200000 fee", HallSieges.flagRoom(4, 200_000L) && !HallSieges.flagRoom(5, 1_000_000L) && !HallSieges.flagRoom(0, 199_999L));
		check("hall sieges: a flag-war clan fights its rivals' warriors, not its own, and one with no ally has none to be fought", HallSieges.rivals(List.of(35428, 35429, 35430), 1).equals(Map.of(35428, 1, 35430, 1)) && HallSieges.rivals(List.of(35428, 0, 35430), 0).equals(Map.of(35430, 1)) && HallSieges.rivals(List.of(35428), 0).isEmpty());
		check("hall sieges: bots fill one place less than a flag war or Rainbow Springs has, so a real clan always has one, and any number in the boss halls", (HallSieges.maxBots(35) == 4) && (HallSieges.maxBots(63) == 4) && (HallSieges.maxBots(62) == 3) && (HallSieges.maxBots(34) == Integer.MAX_VALUE));
		check("hall sieges: flag numbering: the owner has the royal flag, challengers the first free red one (35423 for the first, not the royal id plus the list size), a sixth has none", (HallSieges.flagNumber(35422, true, List.of()) == 35422) && (HallSieges.flagNumber(35422, false, List.of()) == 35423) && (HallSieges.flagNumber(35422, false, List.of(35422, 35423, 35425)) == 35424) && (HallSieges.flagNumber(35606, false, List.of(35607, 35608, 35609, 35610, 35611)) == 0));
		check("hall sieges: flag places: round one red flags 0 to 4 and the royal flag 5, never -1; the final the owner 5 and the challenger 6", (HallSieges.flagPlace(35422, 35423, true, false) == 0) && (HallSieges.flagPlace(35422, 35427, true, false) == 4) && (HallSieges.flagPlace(35422, 35422, true, true) == 5) && (HallSieges.flagPlace(35422, 35424, false, false) == 6) && (HallSieges.flagPlace(35422, 35422, false, true) == 5));
		check("hall sieges: a two-clan flag war with an owner is the final at once, and the next fallen warrior ends it with the survivor the winner (the server's end then reopens the registration)", !HallSieges.flagFirstRound(true, 2, true) && HallSieges.flagFirstRound(false, 2, false) && HallSieges.flagFirstRound(true, 3, true) && (HallSieges.flagStep(1, false, false) == HallSieges.FlagStep.WIN) && (HallSieges.flagStep(1, true, true) == HallSieges.FlagStep.WIN));
		check("hall sieges: round one goes on until the owner and one challenger are left, then the final; an owner already out means the last clan wins; an empty list does nothing", (HallSieges.flagStep(4, true, true) == HallSieges.FlagStep.NONE) && (HallSieges.flagStep(2, true, true) == HallSieges.FlagStep.FINAL) && (HallSieges.flagStep(2, true, false) == HallSieges.FlagStep.NONE) && (HallSieges.flagStep(2, false, true) == HallSieges.FlagStep.NONE) && (HallSieges.flagStep(0, true, true) == HallSieges.FlagStep.NONE));
		final long hallBegan = 1_000_000L + (4L * 3_600_000L);
		check("hall sieges: a siege that waited for night has its whole length from when it began, not from its date", (HallSieges.siegeLeft(hallBegan, 3_600_000L, hallBegan + 600_000L) == 3_000_000L) && (HallSieges.siegeLeft(1_000_000L, 3_600_000L, hallBegan) == 1L));
		check("hall sieges: Rainbow Springs gives the arenas to the clans with the most decrees, each clan once, the lower id first on a tie, none to a clan with no decree", HallSieges.topClans(new java.util.LinkedHashMap<>(Map.of(7, 3)), 4).equals(List.of(7)) && HallSieges.topClans(Map.of(7, 3, 5, 3, 9, 10, 2, 1, 4, 2, 6, 0), 4).equals(List.of(9, 5, 7, 4)));
		final long[] hallPurse = { 500L };
		final boolean hallRefused = HallSieges.enroll(change -> hallPurse[0] += change, () -> false, 200L);
		boolean hallThrown = false;
		try
		{
			HallSieges.enroll(change -> hallPurse[0] += change, () ->
			{
				throw new IllegalStateException("registration failed");
			}, 200L);
		}
		catch (IllegalStateException e)
		{
			hallThrown = true;
		}
		final boolean hallPaid = HallSieges.enroll(change -> hallPurse[0] += change, () -> true, 200L);
		check("hall sieges: the fee is given back when the registration is refused or throws, and kept when it goes through", !hallRefused && hallThrown && hallPaid && (hallPurse[0] == 300L));
		check("hall sieges: a withdrawing flag-war clan's leader gets the 200000 fee back whatever the list keeps, a Rainbow Springs leader the decrees it handed in, never a negative sum", (HallSieges.refund(35, 0L) == 200_000L) && (HallSieges.refund(63, 99L) == 200_000L) && (HallSieges.refund(62, 7L) == 7L) && (HallSieges.refund(62, -3L) == 0L));
		final int[] hallAllies = HallSieges.allies(35);
		final Map<Integer, Integer> hallAllyHeld = Map.of(11, 35428, 12, 35430, 13, 0); // 11 and 12 may be real or living: the rule does not tell them apart
		check("hall sieges: an ally goes to one clan only, whoever holds it, real or living; a clan may pick its own again, and an id outside the five is refused", (HallSieges.allyChoice(hallAllies, hallAllyHeld, 13, 35428) == HallSieges.ALLY_TAKEN) && (HallSieges.allyChoice(hallAllies, hallAllyHeld, 14, 35430) == HallSieges.ALLY_TAKEN) && (HallSieges.allyChoice(hallAllies, hallAllyHeld, 11, 35428) == HallSieges.ALLY_OK) && (HallSieges.allyChoice(hallAllies, hallAllyHeld, 13, 35429) == HallSieges.ALLY_OK) && (HallSieges.allyChoice(hallAllies, hallAllyHeld, 13, 35618) == HallSieges.ALLY_UNKNOWN) && (HallSieges.allyChoice(hallAllies, Map.of(), 1, 35432) == HallSieges.ALLY_OK));
		check("hall sieges: a clan registers at the hall's clan level, and never where a real clan is registered or owns the hall", HallSieges.mayRegister(4, 4, false, false) && !HallSieges.mayRegister(3, 4, false, false) && !HallSieges.mayRegister(5, 4, true, false) && !HallSieges.mayRegister(5, 4, false, true));
		final List<int[]> hallRows = List.of(new int[] { 35410, 178298, -17624 }, new int[] { 35408, 178306, -17535 }, new int[] { 35409, 178304, -17712 }, new int[] { 35413, 178222, -14944 }, new int[] { 35413, 178255, -14944 });
		check("hall sieges: the boss's room is the boss, his privates and the guards within 1000 of his spawn, not the guards far off, and just the boss and privates when he is not in the rows", HallSieges.room(hallRows, 35410, Map.of()).equals(Map.of(35410, 1, 35408, 1, 35409, 1)) && HallSieges.room(hallRows, 35375, Map.of(35377, 8)).equals(Map.of(35375, 1, 35377, 8)));
		final List<HallSieges.Entry> hallClans = List.of(new HallSieges.Entry(7, 1.0, 600.0), new HallSieges.Entry(5, 1.0, 400.0), new HallSieges.Entry(9, 0.0, 100.0));
		check("hall sieges: of the clans that kill the boss the fastest takes the hall, a clan with no chance never does, and with none killing it is a draw", (HallSieges.winner(hallClans, new Random(1L)) == 5) && (HallSieges.winner(List.of(new HallSieges.Entry(9, 0.0, 100.0)), new Random(1L)) == 0) && (HallSieges.winner(List.of(), new Random(1L)) == 0) && (HallSieges.winner(List.of(new HallSieges.Entry(8, 1.0, 50.0), new HallSieges.Entry(3, 1.0, 50.0)), new Random(1L)) == 3));
		int hallWins = 0;
		final Random hallDice = new Random(42L);
		for (int i = 0; i < 2000; i++)
		{
			hallWins += (HallSieges.winner(List.of(new HallSieges.Entry(1, 0.25, 100.0)), hallDice) == 1) ? 1 : 0;
		}
		check("hall sieges: a clan with a 25% paper chance takes an uncontested hall about a quarter of the time", (hallWins > 400) && (hallWins < 600));
		final ClanGoals.Goal goal = new ClanGoals.Goal(ClanGoals.Kind.GEAR, 2499, 0, 7L, 1_000L, 0, 1);
		check("clan goals: a goal stalls after 3 days", !ClanGoals.stale(goal, 1_000L + (3L * 86_400_000L), goalSet) && ClanGoals.stale(goal, 1_001L + (3L * 86_400_000L), goalSet));
		check("clan goals: a goal spends at most 30% of the treasury and never the adena held for the next level-up, at most half the treasury (FPC-510)", (ClanGoals.budget(1_000_000L, 0L, goalSet) == 300_000L) && (ClanGoals.budget(1_000_000L, 800_000L, goalSet) == 150_000L) && (ClanGoals.budget(500_000L, 650_000L, goalSet) == 75_000L) && (ClanGoals.budget(2_000_000L, 650_000L, goalSet) == 405_000L));
		check("clan goals: the fair price at a player's store is 1.2x the trader's, none without a trader price", (ClanGoals.fairCap(1_000L, goalSet) == 1_200L) && (ClanGoals.fairCap(0L, goalSet) == 0L));
		final List<ClanGoals.Seller> sellers = List.of(new ClanGoals.Seller(ClanGoals.Source.PLAYER_STORE, 1_100L, 1L, "cheap player"), new ClanGoals.Seller(ClanGoals.Source.PLAYER_STORE, 900L, 1L, "cheapest player"), new ClanGoals.Seller(ClanGoals.Source.PLAYER_STORE, 5_000L, 5L, "too high"), new ClanGoals.Seller(ClanGoals.Source.SHOP, 2_000L, 9L, "shop"));
		final List<ClanGoals.Seller> two = ClanGoals.cheapest(sellers, 2L, 10_000L, 1_200L);
		check("clan goals: buys from the cheapest sellers first and never above the fair price at a player's store", (two.size() == 2) && (two.get(0).unitPrice() == 900L) && (two.get(1).unitPrice() == 1_100L));
		final List<ClanGoals.Seller> four = ClanGoals.cheapest(sellers, 4L, 10_000L, 1_200L);
		check("clan goals: the shop fills what the players' stores lack, and a budget short of the whole count buys nothing", (four.size() == 3) && (four.get(2).source() == ClanGoals.Source.SHOP) && (four.get(2).count() == 2L) && ClanGoals.cheapest(sellers, 4L, 5_000L, 1_200L).isEmpty());
		check("clan goals: a clan raid takes at most half outsiders and at least one member", ClanGoals.raidMix(3, 3, goalSet) && !ClanGoals.raidMix(2, 3, goalSet) && !ClanGoals.raidMix(0, 2, goalSet) && ClanGoals.raidMix(5, 0, goalSet));
		final ClanRules.Book goalBook = new ClanRules.Book();
		goalBook.ledger().setGoals(268500001, List.of(goal, new ClanGoals.Goal(ClanGoals.Kind.CRAFT, 2500, 0, 9L, 2_000L, 4, 10)));
		for (int i = 0; i < 25; i++)
		{
			goalBook.ledger().log(268500001, i, "line " + i + " | with a bar");
		}
		final ClanRules.Book goalReloaded = new ClanRules.Book();
		goalReloaded.decode(goalBook.encode());
		check("clan goals and the clan log survive a restart; the log keeps the last 20 lines", goalReloaded.ledger().goals(268500001).equals(goalBook.ledger().goals(268500001)) && (goalReloaded.ledger().log(268500001).size() == 20) && goalReloaded.ledger().log(268500001).get(0).text().equals("line 5 / with a bar") && !goalReloaded.dirty());
		check("clan goals: a price too large for a purse buys nothing", ClanGoals.cheapest(List.of(new ClanGoals.Seller(ClanGoals.Source.SHOP, Long.MAX_VALUE / 2L, 5L, null)), 3L, Long.MAX_VALUE, 0L).isEmpty() && (ClanGoals.total(Long.MAX_VALUE, 2L) == -1L) && ClanGoals.cheapest(List.of(new ClanGoals.Seller(ClanGoals.Source.SHOP, 3_000_000_000L, 1L, null)), 1L, Long.MAX_VALUE, 0L).isEmpty());
		// FPC-805: a player's deposit lent while the leader shares gear goes back when sharing turns off; the clan's own pieces stay marked.
		goalBook.ledger().share(268500001, 111);
		goalBook.ledger().lend(268500001, 222);
		goalBook.ledger().lend(268500001, 111);
		final ClanRules.Book lentReloaded = new ClanRules.Book();
		lentReloaded.decode(goalBook.encode());
		check("clan desk: lent and own marks survive a restart", lentReloaded.ledger().shared(268500001, 111) && lentReloaded.ledger().shared(268500001, 222));
		lentReloaded.ledger().unlendAll(268500001);
		check("clan desk: sharing off takes back the lent deposit and keeps the clan's own piece", lentReloaded.ledger().shared(268500001, 111) && !lentReloaded.ledger().shared(268500001, 222));
		goalBook.ledger().unshare(268500001, 111);
		goalBook.ledger().unshare(268500001, 222);
		final long restUntil = System.currentTimeMillis() + 3_600_000L;
		goalBook.ledger().rest(268500001, goal, restUntil);
		final ClanRules.Book restReloaded = new ClanRules.Book();
		restReloaded.decode(goalBook.encode());
		check("clan goals: a goal dropped unreached rests for its target and member, across a restart", restReloaded.ledger().resting(268500001, ClanGoals.Kind.GEAR, 2499, 7L, restUntil - 1L) && !restReloaded.ledger().resting(268500001, ClanGoals.Kind.GEAR, 2499, 8L, restUntil - 1L) && !restReloaded.ledger().resting(268500001, ClanGoals.Kind.GEAR, 2499, 7L, restUntil) && (restReloaded.entries().size() == 0));
		goalReloaded.remove(268500001);
		check("clan goals: a clan that is gone loses its goals and log", goalReloaded.ledger().goals(268500001).isEmpty() && goalReloaded.ledger().log(268500001).isEmpty() && goalReloaded.dirty());
		// Lifetime budget per goal (user decision, 2026-10-29).
		final ClanGoals.Goal fresh = ClanGoals.assess(goal, 1_000_000L, 0L, goalSet);
		check("clan goals: a new goal's allowance is its share of the treasury then", (goal.allowance() == -1L) && (fresh.allowance() == 300_000L) && (fresh.base() == 1_000_000L) && (fresh.spent() == 0L) && (ClanGoals.spendable(goal, 1_000_000L, 0L, goalSet) == 0L));
		// FPC-439: a goal that bought nothing follows its share of the treasury now (Xanuranor's Mage Staff waited at 221,740 while the
		// treasury had grown to 1,163,850 with 650,000 kept for the level-up).
		final ClanGoals.Goal unspent = ClanGoals.assess(ClanGoals.assess(goal, 871_740L, 650_000L, goalSet), 1_163_850L, 650_000L, goalSet);
		check("clan goals: an unspent goal's allowance follows the treasury, never the level-up money", (ClanGoals.assess(goal, 871_740L, 650_000L, goalSet).allowance() == 130_761L) && (unspent.allowance() == 174_577L) && (unspent.base() == 1_163_850L) && (ClanGoals.spendable(unspent, 1_163_850L, 650_000L, goalSet) == 174_577L) && (ClanGoals.assess(unspent, 700_000L, 650_000L, goalSet).allowance() == 105_000L) && ClanGoals.assess(unspent, 1_163_850L, 650_000L, goalSet).equals(unspent));
		final ClanGoals.Goal spentSome = fresh.spending(250_000L);
		check("clan goals: a goal spends what is left of its allowance, never more than its share of the treasury now", (ClanGoals.spendable(spentSome, 750_000L, 0L, goalSet) == 50_000L) && (ClanGoals.spendable(spentSome, 100_000L, 0L, goalSet) == 30_000L) && (ClanGoals.spendable(spentSome, 750_000L, 740_000L, goalSet) == 50_000L) && (ClanGoals.spendable(spentSome, 100_000L, 740_000L, goalSet) == 15_000L) && (ClanGoals.spendable(spentSome.spending(50_000L), 750_000L, 0L, goalSet) == 0L));
		check("clan goals: the allowance is not set again while the treasury has not doubled", ClanGoals.assess(spentSome, 1_900_000L, 0L, goalSet).equals(spentSome) && !ClanGoals.raiseDue(1_000_000L, 1_999_999L, goalSet) && ClanGoals.raiseDue(1_000_000L, 2_000_000L, goalSet) && !ClanGoals.raiseDue(1_000_000L, 5_000_000L, new ClanGoals.Settings(1, 3, 1L, 30.0, 50.0, 120.0, true, 1L, 5, 1L, 0.0)));
		final ClanGoals.Goal raised = ClanGoals.assess(spentSome, 2_000_000L, 0L, goalSet);
		check("clan goals: after substantial income the allowance is what it spent plus its share now", (raised.allowance() == 850_000L) && (raised.spent() == 250_000L) && (raised.base() == 2_000_000L) && (ClanGoals.spendable(raised, 2_000_000L, 0L, goalSet) == 600_000L));
		final ClanRules.Book budgetBook = new ClanRules.Book();
		budgetBook.ledger().setGoals(268500002, List.of(raised));
		final ClanRules.Book budgetReloaded = new ClanRules.Book();
		budgetReloaded.decode(budgetBook.encode());
		final ClanRules.Book oldBook = new ClanRules.Book();
		oldBook.decode("goal|268500003|LEVEL|2|0|0|5000|0|1\n");
		check("clan goals: the allowance and what a goal spent survive a restart; a goal saved before allowances gets one on its next pass", budgetReloaded.ledger().goals(268500002).equals(List.of(raised)) && (oldBook.ledger().goals(268500003).size() == 1) && (oldBook.ledger().goals(268500003).get(0).allowance() == -1L));
		// Only the clan's own pieces are handed out (user decision, 2026-10-29).
		final ClanRules.Book shareBook = new ClanRules.Book();
		shareBook.ledger().share(268500004, 1001);
		shareBook.ledger().share(268500004, 1002);
		final ClanRules.Book shareReloaded = new ClanRules.Book();
		shareReloaded.decode(shareBook.encode());
		check("clan goals: the clan's marked pieces survive a restart; a piece never marked is not the clan's", shareReloaded.ledger().shared(268500004, 1001) && shareReloaded.ledger().shared(268500004, 1002) && !shareReloaded.ledger().shared(268500004, 1003) && !shareReloaded.ledger().shared(268500005, 1001));
		shareReloaded.ledger().keepShared(268500004, java.util.Set.of(1002, 1003));
		shareReloaded.ledger().unshare(268500004, 1002);
		check("clan goals: a marked piece that left the warehouse loses its mark", !shareReloaded.ledger().shared(268500004, 1001) && !shareReloaded.ledger().shared(268500004, 1002) && !shareReloaded.ledger().shared(268500004, 1003) && shareReloaded.dirty());
		// Weighted goal picks from the leader's traits.
		final List<ClanGoals.Kind> allKinds = List.of(ClanGoals.Kind.values());
		final BotTraits schemer = new BotTraits(0, 100, 0, 0);
		final BotTraits brute = new BotTraits(0, 0, 0, 100);
		check("clan goals: an ambitious leader leans toward a level, an aggressive one toward a raid, and every kind keeps some weight", (ClanGoals.weight(ClanGoals.Kind.LEVEL, schemer) == 3.0) && (ClanGoals.weight(ClanGoals.Kind.RAID, brute) == 3.0) && (ClanGoals.weight(ClanGoals.Kind.RAID, schemer) == 0.5) && (ClanGoals.weight(ClanGoals.Kind.GEAR, null) == 2.0));
		final int[] picks = new int[ClanGoals.Kind.values().length];
		final java.util.Random pickDice = new java.util.Random(7L);
		for (int i = 0; i < 10_000; i++)
		{
			picks[ClanGoals.weightedPick(allKinds, schemer, pickDice.nextDouble())]++;
		}
		check("clan goals: picks follow the weights (ambition 100: level about half the time)", (picks[0] > 4_500) && (picks[0] < 5_500) && (picks[3] > 600) && (picks[3] < 1_100) && (ClanGoals.weightedPick(List.of(), schemer, 0.5) == -1) && (ClanGoals.weightedPick(List.of(ClanGoals.Kind.CRAFT), brute, 0.999) == 0));

		final ClanLife life = new ClanLife();
		life.joined(5_000L);
		life.left(268500001, 10_000L);
		check("a bot stays away from the clan it left for the wait, not from others", life.staysAway(268500001, 10_000L + day - 1, day) && !life.staysAway(268500001, 10_000L + day, day) && !life.staysAway(268500002, 10_001L, day));
		final ColdBot bot = new ColdBot();
		bot.setId(77L);
		bot.getClanLife().left(268500001, 10_000L);
		bot.getClanLife().joined(20_000L);
		bot.getClanLife().mood(0.42, "few friends in the clan");
		final ColdBot again = new ColdBot();
		again.setId(77L);
		again.setStatsJson(bot.getStatsJson());
		check("its clan life (joined, last left, mood) survives a restart", (again.getClanLife().joinedAt() == 20_000L) && (again.getClanLife().leftClan() == 268500001) && (again.getClanLife().leftAt() == 10_000L) && (again.getClanLife().mood() == 42) && "few friends in the clan".equals(again.getClanLife().why()));
		final ColdBot old = new ColdBot();
		old.setId(78L);
		old.setStatsJson("{\"decisions\":[]}");
		check("an older row has an empty clan life and saves none", old.getClanLife().isEmpty() && !old.getStatsJson().contains("\"clan\""));

		check("a whisper asking to join the clan is recognised, party talk is not", LivingChat.asksToJoinClan("hey can I join your clan?") && LivingChat.asksToJoinClan("invite me to the guild pls") && !LivingChat.asksToJoinClan("can I join your party?") && !LivingChat.asksToJoinClan("invite me") && !LivingChat.asksToJoinClan("nice clan crest"));
		check("after a recruiting shout a plain join answers it, party talk does not", LivingChat.asksToJoin("hey can I join") && LivingChat.asksToJoin("then invite me") && LivingChat.asksToJoin("can i join ur clan") && !LivingChat.asksToJoin("can I join your party?") && !LivingChat.asksToJoin("invite me to pt") && !LivingChat.asksToJoin("lfp, inv?") && !LivingChat.asksToJoin("hi there") && !LivingChat.asksToJoin(null));
	}

	/** A clan hall paper siege under way is saved with the castle sieges and read back after a restart (HallSieges.encodeRuns / decodeRuns). */
	static void testHallSiegeSave()
	{
		final Map<Long, long[]> exp = new java.util.LinkedHashMap<>();
		exp.put(501L, new long[]
		{
			10L,
			2L,
			0L,
			0L
		});
		final HallSieges.SavedRun run = new HallSieges.SavedRun(35, "Bandit\tStronghold", 123456L, 268, "Oren", List.of(new HallSieges.SavedHeld(268, List.of(501L, 502L), exp, 30.0, 120.5, 0.0, 0.25, 1, 501L), new HallSieges.SavedHeld(270, List.of(503L), new HashMap<>(), 1.0, 2.0, 3.0, 0.5, 0, 0L)));
		final HallSieges.SavedRun draw = new HallSieges.SavedRun(21, "Fortress of Resistance", 99L, 0, "Dion", List.of());
		final String text = "strength\t5\t0.5\n" + HallSieges.encodeRuns(List.of(run, draw)) + "hallheld\t35\tbroken\nhall\tx\n";
		final List<HallSieges.SavedRun> back = HallSieges.decodeRuns(text);
		check("hall siege save: both sieges read back, damaged lines skipped", back.size() == 2);
		final HallSieges.SavedRun r = back.get(0);
		check("hall siege save: the siege's head", (r.hallId() == 35) && r.hallName().equals("Bandit Stronghold") && (r.endAt() == 123456L) && (r.winnerId() == 268) && r.town().equals("Oren"));
		check("hall siege save: its two clans", (r.held().size() == 2) && r.held().get(0).members().equals(List.of(501L, 502L)) && r.held().get(1).members().equals(List.of(503L)));
		final HallSieges.SavedHeld h = r.held().get(0);
		check("hall siege save: the fight numbers", (h.clanId() == 268) && (h.buffSeconds() == 30.0) && (h.killSeconds() == 120.5) && (h.lostSeconds() == 0.0) && (h.deathChance() == 0.25) && (h.wipes() == 1) && (h.tankId() == 501L));
		check("hall siege save: the experience shares", java.util.Arrays.equals(h.exp().get(501L), new long[] { 10L, 2L, 0L, 0L }) && r.held().get(1).exp().isEmpty());
		check("hall siege save: a draw with no clan line has none", (back.get(1).winnerId() == 0) && back.get(1).held().isEmpty());
		check("hall siege save: the castle sieges do not read the hall lines", ClanRules.decodeSieges(text).assaults().isEmpty() && (ClanRules.decodeSieges(text).strength().size() == 1));
		check("hall siege save: written again the same", HallSieges.encodeRuns(back).equals(HallSieges.encodeRuns(List.of(new HallSieges.SavedRun(35, "Bandit Stronghold", 123456L, 268, "Oren", run.held()), draw))));
	}

	private static ColdBot revengeBot(long id, String name, int level, long clan)
	{
		final ColdBot b = bot(level, "Near Woods", 1_000L, 10L, 2L, 5000);
		b.setId(id);
		b.setName(name);
		b.setClanId(clan);
		return b;
	}

	/** Revenge, calls for help, corpse camping: the pure rules, the list on the row, and the cold paper fight. */
	private static void testRevenge() throws Exception
	{
		final Revenge.Settings on = Revenge.DEFAULTS;
		final long hour = 3_600_000L;
		check("any bot is remembered, a real player only when it started the fight", Revenge.recordable(false, false) && Revenge.recordable(true, true) && !Revenge.recordable(true, false));
		final Revenge list = new Revenge();
		check("a killer is remembered once and counted", (list.killedBy(false, 7L, "Rex", 1_000L, hour) == 1) && (list.killedBy(false, 7L, "Rex", 2_000L, hour) == 2) && (list.entries(2_000L, hour).size() == 1));
		check("a real player and a bot with the same id are different killers", (list.killedBy(true, 7L, "Rex", 3_000L, hour) == 1) && (list.entries(3_000L, hour).size() == 2));
		check("a killer expires by the wall clock", list.entries(3_000L + hour + 1L, hour).isEmpty() && (list.find(false, 7L, 3_000L + hour + 1L, hour) == null));
		final Revenge many = new Revenge();
		for (long i = 1; i <= 8; i++)
		{
			many.killedBy(false, i, "K" + i, i * 10L, hour);
		}
		check("the list is bounded and forgets the oldest killer", (many.entries(100L, hour).size() == Revenge.MAX_ENTRIES) && (many.find(false, 1L, 100L, hour) == null) && (many.find(false, 8L, 100L, hour) != null));
		final Revenge saved = new Revenge();
		saved.loadJson(org.l2jmobius.gameserver.modules.Json.parse(many.toJson()));
		check("the list survives saving", saved.entries(100L, hour).size() == Revenge.MAX_ENTRIES);
		// Eligibility.
		check("a fair, legal, lone target is attacked", Revenge.mayAttack(on, false, false, 1_000L, 2_000L, true, 0, 20, 20, 100));
		check("not when it is not legal to attack, not alone, hurt, too strong, or the wrong kind", !Revenge.mayAttack(on, false, false, 1_000L, 2_000L, false, 0, 20, 20, 100) && !Revenge.mayAttack(on, false, false, 1_000L, 2_000L, true, 1, 20, 20, 100)
			&& !Revenge.mayAttack(on, false, false, 1_000L, 2_000L, true, 0, 20, 20, 50) && !Revenge.mayAttack(on, false, false, 1_000L, 2_000L, true, 0, 20, 26, 100) && !Revenge.mayAttack(on, false, true, 1_000L, 2_000L, true, 0, 20, 20, 100));
		check("not after the grudge expired, nor with revenge off", !Revenge.mayAttack(on, false, false, 1_000L, 1_000L + on.ttlMs() + 1L, true, 0, 20, 20, 100) && !Revenge.mayAttack(new Revenge.Settings(false, true, false, hour, hour, 2, 3, 1800, 3), false, false, 1_000L, 2_000L, true, 0, 20, 20, 100));
		// Help.
		check("a bot shouts when it expects to lose, not when it expects to win, and not twice in a minute", Revenge.shouldCallForHelp(on, 0.3, 0L, 100_000L) && !Revenge.shouldCallForHelp(on, 0.7, 0L, 100_000L) && !Revenge.shouldCallForHelp(on, 0.3, 90_000L, 100_000L) && Revenge.shouldCallForHelp(on, 0.3, 30_000L, 100_000L));
		check("a call carries only so far and not to another height", Revenge.inHelpRange(1_700.0, 100, 1800) && !Revenge.inHelpRange(1_900.0, 0, 1800) && !Revenge.inHelpRange(500.0, 900, 1800) && !Revenge.shouldCallForHelp(new Revenge.Settings(true, false, false, hour, hour, 2, 3, 1800, 3), 0.1, 0L, 100_000L));
		check("helpers change the odds", Revenge.winChance(12, 0, 13, 0) < 0.5 && Revenge.winChance(12, 1, 13, 0) > 0.5);
		// Camping and giving up: off by default, bots only.
		final Revenge.Settings camp = new Revenge.Settings(true, true, true, hour, 600_000L, 2, 3, 1800, 3);
		check("corpse camping is off by default", !Revenge.DEFAULTS.corpseCamping() && !Revenge.shouldCamp(on, 5, true));
		check("giving up does not depend on the camping switch", Revenge.shouldGiveUp(on, 3, true) && !Revenge.shouldGiveUp(on, 2, true) && !Revenge.shouldGiveUp(new Revenge.Settings(false, true, true, hour, hour, 2, 3, 1800, 3), 9, true));
		check("a pair fights again only after its cooldown", Revenge.pairReady(0L, 5L, Revenge.PAIR_COOLDOWN_MS) && !Revenge.pairReady(1_000L, 2_000L, Revenge.PAIR_COOLDOWN_MS) && Revenge.pairReady(1_000L, 1_000L + Revenge.PAIR_COOLDOWN_MS, Revenge.PAIR_COOLDOWN_MS));
		final Revenge counted = new Revenge();
		counted.killedBy(false, 3L, "Kay", 1_000L, hour);
		check("a paper death adds a death without renewing the grudge, and adds nothing for a stranger", (counted.addDeath(false, 3L, 2_000L, hour) == 2) && (counted.find(false, 3L, 2_000L, hour).lastAt() == 1_000L) && (counted.addDeath(false, 9L, 2_000L, hour) == 0));
		check("it camps a bot that keeps coming back, never a real player", Revenge.shouldCamp(camp, 2, true) && !Revenge.shouldCamp(camp, 1, true) && !Revenge.shouldCamp(camp, 5, false));
		check("a camped bot gives up after the set deaths, and only to a bot", Revenge.shouldGiveUp(camp, 3, true) && !Revenge.shouldGiveUp(camp, 2, true) && !Revenge.shouldGiveUp(camp, 9, false));
		final Revenge waiting = new Revenge();
		waiting.startCamp(9L, 5_000L);
		check("a camp ends by the clock", (waiting.campVictim(4_999L) == 9L) && (waiting.campVictim(5_000L) == 0L));

		// The cold paper fight: Rex (12) killed Max (12) once; Max hunts the same zone, with a clanmate who comes to help.
		final boolean pvpWas = FakePlayersConfig.PHANTOM_PVP_ENABLED;
		final boolean betweenWas = FakePlayersConfig.PHANTOM_PVP_BETWEEN_PHANTOMS;
		FakePlayersConfig.PHANTOM_PVP_ENABLED = true;
		FakePlayersConfig.PHANTOM_PVP_BETWEEN_PHANTOMS = true;
		final ColdLife.Context life = riskyContext(0.0, 0L);
		final Random always = new Random()
		{
			@Override
			protected int next(int bits)
			{
				return 0; // every roll is 0.0: the fight happens and the first side wins
			}
		};
		final List<Integer> grudges = new ArrayList<>();
		final ColdRevenge cold = new ColdRevenge(always, row -> { }, (victim, killer) -> grudges.add(victim * 1000 + killer), (x, y) -> false, new PvpReferee());
		final ColdBot max = revengeBot(1L, "Max", 12, 5L);
		final ColdBot rex = revengeBot(2L, "Rex", 13, 6L);
		final ColdBot pal = revengeBot(3L, "Pal", 12, 5L);
		for (ColdBot b : List.of(max, rex, pal))
		{
			b.setExpIntoLevel(50_000L);
		}
		final long wall = 10_000_000L;
		max.getRevenge().killedBy(false, 2L, "Rex", wall - 1_000L, on.ttlMs());
		check("a bot with a score to settle fights the killer in its zone", cold.pass(60_000L, wall, List.of(max, rex, pal), life) == 1);
		check("a losing side pulled in its clanmate", max.getDecisions().toJson().contains("Called its clanmates for help against Rex") && pal.getDecisions().toJson().contains("Came to help Max against Rex"));
		check("the loser paid a death and did not record the winner, the winner forgot the score", (rex.getDeaths() == 1) && (rex.getExpIntoLevel() < 50_000L) && (rex.getRevenge().find(false, 1L, wall, on.ttlMs()) == null) && (max.getRevenge().find(false, 2L, wall, on.ttlMs()) == null));
		check("the clans' grudge grew (victim clan toward killer clan)", grudges.equals(List.of(6 * 1000 + 5)));
		check("the revenge list is on the row, so it survives the handoff and a restart", saveAndReload(max).getRevenge().isEmpty() && saveAndReload(prey0(wall, on.ttlMs())).getRevenge().find(false, 2L, wall, on.ttlMs()) != null);
		check("the pass waits between runs", cold.pass(70_000L, wall + 1_000L, List.of(max, rex, pal), life) == 0);
		check("nothing happens with revenge off", offPass(life) == 0);
		// The attacker loses: the pair does not fight again within the cooldown, and the grudge is not renewed by the fight.
		final double[] dice = {0.0, 0.999, 0.0, 0.0, 0.0, 0.999}; // pass 1: roll, outcome; pass 2: a roll per bot; pass 3: roll, outcome
		final int[] at = {0};
		final Random scripted = new Random()
		{
			@Override
			public double nextDouble()
			{
				return (at[0] < dice.length) ? dice[at[0]++] : 0.0;
			}
		};
		final ColdRevenge again = new ColdRevenge(scripted, row -> { }, (x, y) -> { }, (x, y) -> false, new PvpReferee());
		final ColdBot ann = revengeBot(6L, "Ann", 13, 0L);
		final ColdBot bob = revengeBot(7L, "Bob", 14, 0L);
		ann.setExpIntoLevel(50_000L);
		ann.getRevenge().killedBy(false, 7L, "Bob", wall - 1_000L, on.ttlMs());
		check("a revenger that loses pays the death", (again.pass(60_000L, wall, List.of(ann, bob), life) == 1) && (ann.getDeaths() == 1) && (bob.getDeaths() == 0));
		check("and the fight did not renew the grudge", (ann.getRevenge().find(false, 7L, wall, on.ttlMs()).lastAt() == wall - 1_000L) && (ann.getRevenge().find(false, 7L, wall, on.ttlMs()).deaths() == 2) && (bob.getRevenge().find(false, 6L, wall, on.ttlMs()) == null));
		check("the same pair does not fight again within the cooldown", again.pass(120_000L, wall + 60_000L, List.of(ann, bob), life) == 0);
		check("but may after it", again.pass(400_000L, wall + Revenge.PAIR_COOLDOWN_MS + 60_000L, List.of(ann, bob), life) == 1);
		// Clans at war are left to ClanWars.
		final ColdBot cat = revengeBot(8L, "Cat", 13, 11L);
		final ColdBot dan = revengeBot(9L, "Dan", 13, 12L);
		cat.getRevenge().killedBy(false, 9L, "Dan", wall - 1_000L, on.ttlMs());
		check("a pair whose clans are at war is not played here", new ColdRevenge(always, row -> { }, (x, y) -> { }, (x, y) -> true, new PvpReferee()).pass(60_000L, wall, List.of(cat, dan), life) == 0);
		// The PvP master switch and the bot-versus-bot switch gate it.
		final boolean savedPvp = FakePlayersConfig.PHANTOM_PVP_ENABLED;
		FakePlayersConfig.PHANTOM_PVP_ENABLED = false;
		check("with PvP off nothing is played", new ColdRevenge(always, row -> { }, (x, y) -> { }, (x, y) -> false, new PvpReferee()).pass(60_000L, wall, List.of(cat, dan), life) == 0);
		FakePlayersConfig.PHANTOM_PVP_ENABLED = savedPvp;
		// Camping and giving up, switched on.
		Revenge.setSettings(new Revenge.Settings(true, true, true, hour, 600_000L, 1, 1, 1800, 3));
		try
		{
			final ColdBot hunter = revengeBot(4L, "Hunter", 20, 0L);
			final ColdBot prey = revengeBot(5L, "Prey", 18, 0L);
			prey.setExpIntoLevel(50_000L);
			prey.getRevenge().killedBy(false, 4L, "Hunter", wall - 1_000L, hour); // it has died to Hunter before
			hunter.getRevenge().killedBy(false, 5L, "Prey", wall - 1_000L, hour); // and Hunter's list names it, so they meet
			new ColdRevenge(always, row -> { }, (a, b) -> { }, (x, y) -> false, new PvpReferee()).pass(60_000L, wall, List.of(hunter, prey), life);
			check("the camper waits for the bot that keeps coming back", hunter.getRevenge().campVictim(wall) == 5L);
			check("the victim gives up the zone and the revenge after enough deaths", prey.getRisk().avoids("Near Woods", 60_000L) && (prey.getRevenge().find(false, 4L, wall, hour) == null));
		}
		finally
		{
			Revenge.setSettings(null);
			FakePlayersConfig.PHANTOM_PVP_ENABLED = pvpWas;
			FakePlayersConfig.PHANTOM_PVP_BETWEEN_PHANTOMS = betweenWas;
		}
	}

	private static ColdBot prey0(long wall, long ttl)
	{
		final ColdBot b = revengeBot(1L, "Max", 12, 0L);
		b.getRevenge().killedBy(false, 2L, "Rex", wall, ttl);
		return b;
	}

	private static int offPass(ColdLife.Context life) throws Exception
	{
		Revenge.setSettings(new Revenge.Settings(false, true, false, 1L, 1L, 2, 3, 1800, 3));
		try
		{
			final ColdBot a = revengeBot(1L, "A", 12, 0L);
			final ColdBot b = revengeBot(2L, "B", 12, 0L);
			a.getRevenge().killedBy(false, 2L, "B", 1L, 1_000_000L);
			return new ColdRevenge(new Random(1), row -> { }, (x, y) -> { }, (x, y) -> false, new PvpReferee()).pass(1L, 1_000_000_000L, List.of(a, b), life);
		}
		finally
		{
			Revenge.setSettings(null);
		}
	}

	private static ColdBot saveAndReload(ColdBot bot)
	{
		final ColdBot copy = new ColdBot();
		copy.setStatsJson(bot.getStatsJson());
		return copy;
	}
}
