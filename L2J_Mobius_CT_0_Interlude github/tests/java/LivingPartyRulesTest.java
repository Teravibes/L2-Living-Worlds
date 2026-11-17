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
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.l2jmobius.gameserver.livingpop.PvpReferee;
import org.l2jmobius.gameserver.livingpop.BotDuels;
import org.l2jmobius.gameserver.livingpop.BotTraits;
import org.l2jmobius.gameserver.livingpop.PartyHistory;
import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.GoalPlanner;
import org.l2jmobius.gameserver.livingpop.GoalRoute;
import org.l2jmobius.gameserver.livingpop.BotParties;
import org.l2jmobius.gameserver.livingpop.SupplyPlanner;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog;
import org.l2jmobius.gameserver.livingpop.SevenSignsRules;
import org.l2jmobius.gameserver.livingpop.ZoneChooser;

/** Standalone PartyRules behavior characterizations. */
public class LivingPartyRulesTest extends LivingTestFixtures
{
	public static void main(String[] args) throws Exception
	{
		testBotParties();
		testNewbieGroundsEndAndPartySize();
		testPartyDrinksNoPotions();
		testClanmateParties();
		testTraitsAndPartners();
		System.out.println("LivingPartyRulesTest: " + (_checks - _failures) + "/" + _checks + " checks passed.");
		if (_failures > 0) { System.exit(1); }
	}

	static void testBotParties()
	{
		final BotParties.Params params = BotParties.Params.defaults();
		// Experience as the server shares it: the bonus for the member count, split by level squared.
		check("a bot alone keeps all its experience", BotParties.expShare(30, new int[] { 30 }) == 1.0);
		check("two of one level get 1.10 over two each", Math.abs(BotParties.expShare(30, new int[] { 30, 30 }) - 0.55) < 1e-9);
		final int[] mixed = { 40, 36, 38 };
		final double total = BotParties.expShare(40, mixed) + BotParties.expShare(36, mixed) + BotParties.expShare(38, mixed);
		check("the shares of three add up to the 1.20 bonus", Math.abs(total - 1.20) < 1e-9);
		check("the higher level gets the bigger share", BotParties.expShare(40, mixed) > BotParties.expShare(36, mixed));
		check("kills are the members' damage added up", Math.abs(BotParties.killsPerMinute(new double[] { 2.0, 1.5, 0.5 }) - 4.0) < 1e-9);
		check("deaths spread over the members", Math.abs(BotParties.deathsPerHour(0.6, 3, false, params) - 0.2) < 1e-9);
		check("and a healer covers its share", Math.abs(BotParties.deathsPerHour(0.6, 3, true, params) - 0.05) < 1e-9);
		check("a party's own members are not its rivals for the zone", BotParties.rivals(5, 3) == 2);
		check("a bot alone counts only itself out", BotParties.rivals(5, 0) == 4);
		check("rivals never go below zero", BotParties.rivals(2, 3) == 0);

		// Forming: same zone, within 5 levels, 2 to 4 members, a free bot that wants a group.
		final long[] next = { 100L };
		final List<BotParties.Member> bots = new ArrayList<>(List.of(
			new BotParties.Member(1, 30, "Woods", 0, false, true, true),
			new BotParties.Member(2, 33, "Woods", 0, false, true, true),
			new BotParties.Member(3, 34, "Woods", 0, false, true, true),
			new BotParties.Member(4, 40, "Woods", 0, false, true, true),
			new BotParties.Member(5, 31, "Hills", 0, false, true, true),
			new BotParties.Member(6, 32, "Woods", 0, false, false, true),
			new BotParties.Member(7, 32, "Woods", 0, false, true, false)));
		final List<BotParties.Join> joins = BotParties.form(bots, () -> next[0]++, params);
		check("three bots within 5 levels in one zone form one party", joins.size() == 3 && joins.stream().allMatch(j -> j.party() == 100L) && joins.stream().map(BotParties.Join::id).toList().equals(List.of(1L, 2L, 3L)));
		check("a bot too far in level, alone in its zone, not wanting or not free stays alone", joins.stream().noneMatch(j -> (j.id() == 4L) || (j.id() == 5L) || (j.id() == 6L) || (j.id() == 7L)));
		final List<BotParties.Member> later = List.of(
			new BotParties.Member(1, 30, "Woods", 100, false, false, true),
			new BotParties.Member(2, 33, "Woods", 100, false, false, true),
			new BotParties.Member(8, 35, "Woods", 0, true, true, true),
			new BotParties.Member(9, 34, "Woods", 0, false, true, true));
		final List<BotParties.Join> fill = BotParties.form(later, () -> next[0]++, params);
		check("a seeker joins a party with room before a new one forms", fill.size() == 2 && fill.stream().allMatch(j -> j.party() == 100L));
		// A party with live members (not free, so never seekers) takes cold seekers of its zone and level; the pulls are capped.
		final List<BotParties.Member> liveLed = List.of(
			new BotParties.Member(40, 30, "Woods", 200, false, true, false),
			new BotParties.Member(41, 32, "Woods", 200, true, true, false),
			new BotParties.Member(42, 31, "Woods", 0, false, true, true),
			new BotParties.Member(43, 33, "Woods", 0, false, true, true),
			new BotParties.Member(44, 60, "Woods", 0, false, true, true),
			new BotParties.Member(45, 31, "Hills", 0, false, true, true));
		final List<BotParties.Join> pick = BotParties.form(liveLed, () -> next[0]++, params);
		check("cold bots of the zone and level fill the live party's seats", pick.stream().map(BotParties.Join::id).toList().equals(List.of(42L, 43L)) && pick.stream().allMatch(j -> j.party() == 200L));
		check("the live party's pulls are capped per pass", BotParties.capHotJoins(pick, Set.of(200L), 1).size() == 1);
		check("one free live slot and two joiners: only one is pulled", BotParties.capHotJoins(pick, Set.of(200L), Math.min(BotParties.HOT_PULLS_PER_PASS, 1)).size() == 1);
		check("a bot that cannot go hot takes no seat in a live party", BotParties.form(liveLed, () -> next[0]++, params, Set.of(200L), id -> id != 42L).stream().map(BotParties.Join::id).toList().equals(List.of(43L)));
		check("joins into cold parties are not capped", BotParties.capHotJoins(pick, Set.of(), 0).size() == 2);
		final List<BotParties.Member> full = new ArrayList<>();
		for (int i = 0; i < 6; i++)
		{
			full.add(new BotParties.Member(20 + i, 50, "Cave", 0, false, true, true));
		}
		final List<BotParties.Join> big = BotParties.form(full, () -> next[0]++, params);
		check("six seekers make a party of four and one of two", (big.stream().filter(j -> j.party() == big.get(0).party()).count() == 4L) && (big.stream().filter(j -> j.party() != big.get(0).party()).count() == 2L));
		check("parties off: nobody groups", BotParties.form(full, () -> next[0]++, new BotParties.Params(false, 5, 4, 1L, 2L, 2, 0.75)).isEmpty());
		// FPC-441: healers and buffers do not attack in a party fight, so a party of them alone is not formed or joined.
		final List<BotParties.Join> healers = BotParties.form(List.of(
			new BotParties.Member(30, 25, "Mines", 0, true, true, true),
			new BotParties.Member(31, 26, "Mines", 0, true, true, true),
			new BotParties.Member(32, 22, "Mines", 0, false, true, true, 0L, false)), () -> next[0]++, params); // a buffer
		check("FPC-441: two healers and a buffer form no party", healers.isEmpty());
		final List<BotParties.Join> withDealer = BotParties.form(List.of(
			new BotParties.Member(33, 25, "Mines", 0, true, true, true),
			new BotParties.Member(34, 26, "Mines", 0, true, true, true),
			new BotParties.Member(35, 27, "Mines", 0, false, true, true)), () -> next[0]++, params);
		check("with one member that attacks the three group", (withDealer.size() == 3) && withDealer.stream().map(BotParties.Join::party).distinct().count() == 1L);
		final List<BotParties.Join> intoHealers = BotParties.form(List.of(
			new BotParties.Member(36, 25, "Mines", 900, true, false, true),
			new BotParties.Member(37, 26, "Mines", 900, true, false, true),
			new BotParties.Member(38, 25, "Mines", 0, true, true, true),
			new BotParties.Member(39, 26, "Mines", 0, false, true, true)), () -> next[0]++, params);
		check("a healer does not join a party where nobody attacks, one that attacks does", intoHealers.stream().anyMatch(j -> (j.id() == 39L) && (j.party() == 900L)) && intoHealers.stream().noneMatch(j -> (j.id() == 38L) && (j.party() == 900L)));
		check("the Warcryer line swings, other supports do not", BotParties.swings(52, true) && BotParties.swings(116, true) && !BotParties.swings(30, true) && BotParties.swings(30, false));

		// Leaving: an urgent errand, deaths, level drift, or its rolled time.
		check("an urgent errand makes it leave", "Potions low (0 of 10)".equals(BotParties.leaveReason(0L, 10L, 0, new int[] { 30, 31 }, "Potions low (0 of 10)", params)));
		check("two deaths make it leave", BotParties.leaveReason(0L, 10L, 2, new int[] { 30, 31 }, null, params) != null);
		check("levels 6 apart make it leave", BotParties.leaveReason(0L, 10L, 0, new int[] { 30, 36 }, null, params) != null);
		check("its rolled time makes it leave", BotParties.leaveReason(10L, 10L, 0, new int[] { 30, 31 }, null, params) != null);
		check("otherwise it stays", BotParties.leaveReason(5L, 10L, 1, new int[] { 30, 35 }, null, params) == null);
		final Random dice = new Random(3);
		boolean inRange = true;
		for (int i = 0; i < 50; i++)
		{
			final long stay = BotParties.rollStay(params, dice);
			inRange &= (stay >= params.minStayMs()) && (stay <= params.maxStayMs());
		}
		check("a stay is rolled between one and three hours", inRange);

		// Saved with the row, deaths counted from when it joined.
		final ColdBot member = new ColdBot();
		member.setDeaths(3);
		member.setParty(42L, 9_000L);
		check("a member saves its party, leave time and deaths at join", "42:9000:3".equals(member.encodeParty()));
		final ColdBot reloaded = new ColdBot();
		reloaded.decodeParty(member.encodeParty());
		check("and reads them back", (reloaded.getParty() == 42L) && (reloaded.getPartyLeaveAt() == 9_000L) && (reloaded.getPartyDeathsAtJoin() == 3));
		member.setParty(0L, 9_000L);
		check("leaving clears it", (member.encodeParty() == null) && (member.getPartyLeaveAt() == 0L));
		reloaded.decodeParty("junk");
		check("an unreadable party is none", reloaded.getParty() == 0L);

		// In a party routine errands wait; running out of potions still wins.
		final SupplyPlanner.Params supply = supply();
		final GoalPlanner.Plan gear = GoalPlanner.plan(new GoalPlanner.View(30, 1_000_000L, 10L, 5000L, 2L, 3, true, "Near Woods", 25, 35, null, null, null, "3 new skills at the trainer", null, "Can afford a better weapon", null, "gear-weapon", 0, null, null, null, null), prices(), supply);
		check("alone it goes to town for a gear upgrade", gear.chosen().goal() == GoalPlanner.Goal.TOWN);
		final GoalPlanner.Plan gearInParty = GoalPlanner.inParty(gear);
		check("in a party it keeps hunting and says why", (gearInParty.chosen().goal() == GoalPlanner.Goal.HUNT) && GoalPlanner.describe(gearInParty).contains("it hunts with its party until a break"));
		final GoalPlanner.Plan potions = GoalPlanner.inParty(GoalPlanner.plan(new GoalPlanner.View(30, 1_000_000L, 0L, 5000L, 2L, 3, true, "Near Woods", 25, 35, null), prices(), supply));
		check("out of potions it still goes, leaving the party", (potions.chosen().goal() == GoalPlanner.Goal.TOWN) && "potions".equals(potions.chosen().key()));
		final GoalPlanner.Plan arrowsOut = GoalPlanner.inParty(GoalPlanner.plan(new GoalPlanner.View(45, 1_000_000L, 10L, 5000L, 2L, 4, true, "Near Woods", 40, 50, null, null, null, null, null, null, null, null, 0, null, null, null, null, "Arrows low (0 of 2,000)", null, true), prices(), supply));
		check("and so it does out of arrows", "arrows".equals(arrowsOut.chosen().key()));
	}

	/** FPC-485 to 487: newbie grounds end where their monsters stop paying, party size follows level, crowded newbie grounds spill instead of grouping. */
	static void testNewbieGroundsEndAndPartySize() throws Exception
	{
		final ZoneCatalog grounds = ZoneCatalog.parse("<zones>" //
			+ "<town name=\"Alpha\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/></town>" //
			+ "<zone name=\"Home Field\" minLevel=\"1\" maxLevel=\"10\" mobLevel=\"4.3\" starterRace=\"Dwarf\"><spot x=\"2000\" y=\"0\" z=\"0\"/><monster npcId=\"20120\" count=\"40\"/></zone>" //
			+ "<zone name=\"Old Field\" minLevel=\"1\" maxLevel=\"10\" starterRace=\"Human\"><spot x=\"2500\" y=\"0\" z=\"0\"/><monster npcId=\"20120\" count=\"40\"/></zone>" //
			+ "<zone name=\"Brigand Den\" minLevel=\"9\" maxLevel=\"11\" mobLevel=\"10.4\"><spot x=\"4000\" y=\"0\" z=\"0\"/><monster npcId=\"20121\" count=\"10\"/></zone>" //
			+ "</zones>");
		final ZoneCatalog.Town alpha = grounds.town("Alpha");
		final ZoneCatalog.Zone home = grounds.zone("Home Field");
		check("FPC-485: newbie grounds end 5 levels above their monsters", home.lastLevel() == 9);
		check("and never past the top of their range", grounds.zone("Old Field").lastLevel() == 10);
		final ZoneChooser.Choice nine = ZoneChooser.choose(new ZoneChooser.Situation(9, "Dwarf", null, alpha, 100_000L, Map.of(), 40), grounds, null);
		check("a level 9 Dwarf still hunts its newbie grounds", (nine != null) && "Home Field".equals(nine.zone().name()));
		final ZoneChooser.Choice ten = ZoneChooser.choose(new ZoneChooser.Situation(10, "Dwarf", home, alpha, 100_000L, Map.of(), 40), grounds, null);
		check("a level 10 Dwarf leaves them for a field that fits", (ten != null) && "Brigand Den".equals(ten.zone().name()));
		final GoalPlanner.Plan outgrown = GoalPlanner.plan(new GoalPlanner.View(10, 100_000L, 10L, 5000L, 2L, 1, true, "Home Field", 1, 10, "Brigand Den", null, null, null, null, null, null, null, home.lastLevel(), null, null, null, null, null, null, false, null), prices(), supply());
		check("and the planner calls them outleveled", (outgrown.chosen().goal() == GoalPlanner.Goal.RELOCATE) && outgrown.chosen().key().startsWith("outleveled-"));

		// FPC-486: party size by the lowest member's level, never above RealPartyMaxSize.
		final BotParties.Params nine9 = new BotParties.Params(true, 5, 9, 1L, 2L, 2, 0.75);
		check("FPC-486: 3 below level 20, 5 from 20, 7 from 40, 9 from 52", (BotParties.maxSizeFor(1, nine9) == 3) && (BotParties.maxSizeFor(19, nine9) == 3) && (BotParties.maxSizeFor(20, nine9) == 5) && (BotParties.maxSizeFor(40, nine9) == 7) && (BotParties.maxSizeFor(51, nine9) == 7) && (BotParties.maxSizeFor(52, nine9) == 9));
		check("never above RealPartyMaxSize", BotParties.maxSizeFor(60, new BotParties.Params(true, 5, 4, 1L, 2L, 2, 0.75)) == 4);
		final long[] next = { 700L };
		final List<BotParties.Member> young = new ArrayList<>();
		for (int i = 0; i < 9; i++)
		{
			young.add(new BotParties.Member(60 + i, 9, "Field", 0, false, true, true));
		}
		final List<BotParties.Join> small = BotParties.form(young, () -> next[0]++, nine9);
		final Map<Long, Long> sizes = new HashMap<>();
		small.forEach(j -> sizes.merge(j.party(), 1L, Long::sum));
		check("nine level 9 seekers make three parties of three, not one of nine", (small.size() == 9) && (sizes.size() == 3) && sizes.values().stream().allMatch(n -> n == 3L));
		final List<BotParties.Join> noSeat = BotParties.form(List.of(
			new BotParties.Member(70, 9, "Field", 800, false, false, true),
			new BotParties.Member(71, 9, "Field", 800, false, false, true),
			new BotParties.Member(72, 10, "Field", 800, false, false, true),
			new BotParties.Member(73, 9, "Field", 0, false, true, true)), () -> next[0]++, nine9);
		check("a seeker does not join a young party that is already full", noSeat.stream().noneMatch(j -> j.party() == 800L));

		// FPC-487: the spill out of crowded newbie grounds is not held back by a party.
		final ZoneChooser.Situation packed = new ZoneChooser.Situation(6, "Dwarf", home, alpha, 100_000L, Map.of("Home Field", 60), 40);
		final String spillWhy = ZoneChooser.leaveReason(packed, grounds);
		check("FPC-487: crowded newbie grounds give a spill reason", ZoneChooser.isStarterSpill(spillWhy) && spillWhy.startsWith("it is crowded"));
		check("an ordinary crowded zone does not", !ZoneChooser.isStarterSpill("it is crowded (9 bots for 5)"));
		final GoalPlanner.Plan spillMove = GoalPlanner.inParty(GoalPlanner.plan(new GoalPlanner.View(6, 100_000L, 10L, 5000L, 2L, 1, true, "Home Field", 1, 10, "Brigand Den", null, null, null, null, null, null, null, 9, null, null, null, null, null, null, false, spillWhy), prices(), supply()));
		check("a party member leaves crowded newbie grounds without waiting for a break", (spillMove.chosen().goal() == GoalPlanner.Goal.RELOCATE) && spillMove.chosen().key().startsWith("spill-"));
	}

	static void testPartyDrinksNoPotions() throws Exception
	{
		final ColdLife.Context context = context(0);
		final ColdBot solo = bot(15, "Near Woods", 20_000L, 100L, 2L, 5000);
		ColdLife.advance(solo, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		final ColdBot grouped = bot(15, "Near Woods", 20_000L, 100L, 2L, 5000);
		grouped.setPartyDeaths(1.0, 0.3);
		ColdLife.advance(grouped, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("a bot hunting alone drinks potions", solo.getPotions() < 100L);
		check("one in a party keeps them: its healer keeps it up", grouped.getPotions() == 100L);
	}

	static void testClanmateParties()
	{
		final BotParties.Params params = BotParties.Params.defaults();
		check("a clanmate in the zone triples the chance to want a group, at most certain", near(BotParties.groupChance(0.25, true), 0.75) && near(BotParties.groupChance(0.25, false), 0.25) && near(BotParties.groupChance(0.5, true), 1.0) && near(BotParties.groupChance(0.0, true), 0.0));
		final long[] next = { 500L };
		// Two parties with room in the zone: the bot is closer in level to party 300, but its clanmate is in party 400.
		final List<BotParties.Join> joins = BotParties.form(List.of(
			new BotParties.Member(1, 30, "Woods", 300, false, false, true, 0L),
			new BotParties.Member(2, 30, "Woods", 300, false, false, true, 0L),
			new BotParties.Member(3, 34, "Woods", 400, false, false, true, 77L),
			new BotParties.Member(4, 34, "Woods", 400, false, false, true, 0L),
			new BotParties.Member(5, 31, "Woods", 0, false, true, true, 77L)), () -> next[0]++, params);
		check("a bot joins the party with its clanmate before a closer one", (joins.size() == 1) && (joins.get(0).id() == 5L) && (joins.get(0).party() == 400L));
		final List<BotParties.Join> noClan = BotParties.form(List.of(
			new BotParties.Member(1, 30, "Woods", 300, false, false, true, 0L),
			new BotParties.Member(3, 34, "Woods", 400, false, false, true, 0L),
			new BotParties.Member(5, 31, "Woods", 0, false, true, true, 0L)), () -> next[0]++, params);
		check("without a clan it still takes the closest in level", (noClan.size() == 1) && (noClan.get(0).party() == 300L));
		// PartyClanWeight: the clanmate's party counts its gap plus one as clanWeight times smaller, so a much closer party still wins, and 1 is no preference.
		final List<BotParties.Member> farMate = List.of(
			new BotParties.Member(1, 30, "Woods", 300, false, false, true, 0L),
			new BotParties.Member(3, 34, "Woods", 400, false, false, true, 77L),
			new BotParties.Member(5, 30, "Woods", 0, false, true, true, 77L));
		final List<BotParties.Join> far = BotParties.form(farMate, () -> next[0]++, params);
		check("a party much closer in level beats a clanmate's (gap 0 against 4 at weight 3)", (far.size() == 1) && (far.get(0).party() == 300L));
		final List<BotParties.Join> unweighted = BotParties.form(List.of(
			new BotParties.Member(1, 30, "Woods", 300, false, false, true, 0L),
			new BotParties.Member(2, 30, "Woods", 300, false, false, true, 0L),
			new BotParties.Member(3, 34, "Woods", 400, false, false, true, 77L),
			new BotParties.Member(4, 34, "Woods", 400, false, false, true, 0L),
			new BotParties.Member(5, 31, "Woods", 0, false, true, true, 77L)), () -> next[0]++, new BotParties.Params(true, 5, 4, 1L, 2L, 2, 0.75, 1.0));
		check("PartyClanWeight 1 gives a clanmate's party no preference", (unweighted.size() == 1) && (unweighted.get(0).party() == 300L));
		// New parties: four seekers by level 40, 41 (clan 9), 42, 43 (clan 9): the clanmates pair up first.
		final List<BotParties.Join> pairs = BotParties.form(List.of(
			new BotParties.Member(11, 40, "Cave", 0, false, true, true, 0L),
			new BotParties.Member(12, 41, "Cave", 0, false, true, true, 9L),
			new BotParties.Member(13, 42, "Cave", 0, false, true, true, 0L),
			new BotParties.Member(14, 43, "Cave", 0, false, true, true, 9L)), () -> next[0]++, new BotParties.Params(true, 5, 2, 1L, 2L, 2, 0.75));
		final Map<Long, Long> partyOf = new HashMap<>();
		for (BotParties.Join join : pairs)
		{
			partyOf.put(join.id(), join.party());
		}
		check("seekers of one clan form their own party first", (pairs.size() == 4) && partyOf.get(12L).equals(partyOf.get(14L)) && partyOf.get(11L).equals(partyOf.get(13L)) && !partyOf.get(11L).equals(partyOf.get(12L)));
		check("a bot without the clan argument is in no clan", new BotParties.Member(1, 30, "Woods", 0, false, true, true).clan() == 0L);
	}

	static void testTraitsAndPartners()
	{
		final BotTraits fighter = new BotTraits(50, 50, 50, 60);
		check("a bot with enough aggression accepts a duel within 5 levels", BotDuels.accepts(fighter, 40, 45) && BotDuels.accepts(fighter, 40, 35));
		check("a bot declines a duel more than 5 levels apart", !BotDuels.accepts(fighter, 40, 46) && !BotDuels.accepts(fighter, 40, 34));
		check("a meek bot declines every duel", !BotDuels.accepts(new BotTraits(50, 50, 50, 29), 40, 40));
		check("only an aggressive bot challenges", BotDuels.mayChallenge(fighter) && !BotDuels.mayChallenge(new BotTraits(50, 50, 50, 59)) && !BotDuels.mayChallenge(null));
		{
			final ColdBot d1 = bot(40, "x", 0, 0, 0, 0);
			final ColdBot d2 = bot(41, "x", 0, 0, 0, 0);
			final ColdBot d3 = bot(40, "x", 0, 0, 0, 0);
			final ColdBot d4 = bot(40, "x", 0, 0, 0, 0);
			d1.setId(1);
			d2.setId(2);
			d3.setId(3);
			d4.setId(4);
			for (ColdBot d : List.of(d1, d2, d3, d4))
			{
				d.setActivity(ColdLife.IN_TOWN);
				d.setTown("Giran");
				d.setTraits(new BotTraits(50, 50, 50, 90));
			}
			d3.setHotLock(true);
			d4.setParty(7L, 0L);
			final long adena = d1.getAdena() + d2.getAdena();
			final int deaths = d1.getDeaths() + d2.getDeaths();
			final BotDuels duels = new BotDuels(new Random(1), b -> {}, new PvpReferee());
			for (int pass = 0; (pass < 400) && d1.getDecisions().newestFirst().isEmpty(); pass++)
			{
				duels.pass(pass * 3_600_000L, List.of(d1, d2, d3, d4));
			}
			final int lines1 = d1.getDecisions().newestFirst().size();
			check("cold town duels exactly one log line each for the two free bots, none for a hot or partied one", (lines1 == 1) && (lines1 == d2.getDecisions().newestFirst().size()) && d3.getDecisions().newestFirst().isEmpty() && d4.getDecisions().newestFirst().isEmpty());
			check("a cold duel changes nothing but the log", (adena == (d1.getAdena() + d2.getAdena())) && (deaths == (d1.getDeaths() + d2.getDeaths())) && ColdLife.IN_TOWN.equals(d1.getActivity()));
		}
		final BotTraits first = BotTraits.roll(4242L);
		check("traits are rolled the same for the same bot id", first.equals(BotTraits.roll(4242L)));
		boolean differ = false;
		boolean inRange = true;
		for (long id = 1; id <= 200; id++)
		{
			final BotTraits t = BotTraits.roll(id);
			differ |= !t.equals(first);
			inRange &= (t.sociability() >= 0) && (t.sociability() <= 100) && (t.ambition() >= 0) && (t.ambition() <= 100) && (t.loyalty() >= 0) && (t.loyalty() <= 100) && (t.aggression() >= 0) && (t.aggression() <= 100);
		}
		check("traits differ between bots and stay within 0 to 100", differ && inRange);
		check("traits are clamped to 0 to 100", new BotTraits(-5, 150, 50, 0).equals(new BotTraits(0, 100, 50, 0)));
		// Greed (zone money): rolled after the four, saved, and a save from before greed keeps its four and gets its id's greed.
		final BotTraits greedy = BotTraits.roll(4242L);
		final Map<String, Object> preGreed = new HashMap<>();
		preGreed.put("sociability", 11);
		preGreed.put("ambition", 22);
		preGreed.put("loyalty", 33);
		preGreed.put("aggression", 44);
		final BotTraits oldLoaded = BotTraits.fromJson(preGreed, 4242L);
		check("a save from before greed keeps its four traits and gets the greed its id rolls", oldLoaded.equals(new BotTraits(11, 22, 33, 44, greedy.greed())));
		preGreed.put("greed", 77);
		check("a saved greed is kept", BotTraits.fromJson(preGreed, 4242L).greed() == 77);
		check("greed is saved with the traits", greedy.toJson().contains("\"greed\":" + greedy.greed()));
		check("four traits alone mean middling greed", new BotTraits(1, 2, 3, 4).greed() == 50);
		// The money blend: each measured against the bot's best, mixed by its money weight.
		check("with no money weight the zone's experience score is unchanged", GoalRoute.blend(1234.0, 5000.0, 99.0, 100.0, 0.0) == 1234.0);
		check("a zone where it loses experience keeps the loss, whatever it pays", GoalRoute.blend(-5.0, 100.0, 100.0, 100.0, 0.9) == -5.0);
		check("a zone it cannot judge stays unjudged", Double.isNaN(GoalRoute.blend(Double.NaN, 100.0, 100.0, 100.0, 0.5)));
		final double weightGreedy = 0.6;
		final double weightLevel = 0.1;
		check("a greedy bot picks the zone that pays over the one that levels", GoalRoute.blend(60.0, 100.0, 100.0, 100.0, weightGreedy) > GoalRoute.blend(100.0, 100.0, 10.0, 100.0, weightGreedy));
		check("a bot that cares little for adena picks the zone that levels", GoalRoute.blend(100.0, 100.0, 10.0, 100.0, weightLevel) > GoalRoute.blend(60.0, 100.0, 100.0, 100.0, weightLevel));
		// A member's seal stones are worth the Ancient Adena they trade for, sold at half its price.
		check("a red seal stone brings a member 55 adena at an Ancient Adena price of 11", SevenSignsRules.stoneSalePrice(SevenSignsRules.STONE_RED, 11L) == 55L);
		check("a blue one 16 (3 Ancient Adena)", SevenSignsRules.stoneSalePrice(SevenSignsRules.STONE_BLUE, 11L) == 16L);
		check("an item that is not a seal stone has no stone price", SevenSignsRules.stoneSalePrice(57, 11L) == -1L);

		final PartyHistory history = new PartyHistory();
		history.record(7L, 100L);
		history.record(7L, 200L);
		history.record(8L, 150L);
		check("runs together are counted per partner", (history.runsWith(7L) == 2) && (history.runsWith(8L) == 1) && (history.runsWith(9L) == 0));
		check("partners come most runs first", history.partners().get(0).botId() == 7L);
		for (long id = 100; id < 100 + PartyHistory.MAX_PARTNERS; id++)
		{
			history.record(id, 300L + id);
		}
		check("the history stays capped and forgets the partner with the fewest runs, oldest first", (history.partners().size() == PartyHistory.MAX_PARTNERS) && (history.runsWith(7L) == 2) && (history.runsWith(8L) == 0));

		// Both survive a save and a reload of the bot row (stats_json), as a restart does.
		final ColdBot bot = new ColdBot();
		bot.setId(4242L);
		bot.getPartners().record(5L, 1000L);
		bot.getPartners().record(5L, 2000L);
		bot.getPartners().record(6L, 1500L);
		final BotTraits rolled = bot.getTraits();
		final String saved = bot.getStatsJson();
		check("the bot row saves its traits and party history", saved.contains("\"traits\":") && saved.contains("\"partners\":"));
		final ColdBot reloaded = new ColdBot();
		reloaded.setId(4242L);
		reloaded.setTraits(new BotTraits(1, 2, 3, 4));
		reloaded.setStatsJson(saved);
		check("traits come back after a restart", reloaded.getTraits().equals(rolled));
		check("party history comes back after a restart", (reloaded.getPartners().runsWith(5L) == 2) && (reloaded.getPartners().runsWith(6L) == 1));
		final ColdBot custom = new ColdBot();
		custom.setId(4242L);
		custom.setTraits(new BotTraits(10, 20, 30, 40));
		final ColdBot customReloaded = new ColdBot();
		customReloaded.setId(4242L);
		customReloaded.setStatsJson(custom.getStatsJson());
		check("saved traits win over the roll", customReloaded.getTraits().equals(new BotTraits(10, 20, 30, 40)));
		final ColdBot old = new ColdBot();
		old.setId(4242L);
		old.setStatsJson("{\"decisions\":[]}");
		check("an older row without traits rolls the same ones again", old.getTraits().equals(rolled) && old.getPartners().isEmpty());
		final ColdBot fresh = new ColdBot();
		check("a bot without a row id saves no traits yet", !fresh.getStatsJson().contains("traits"));
	}

}
