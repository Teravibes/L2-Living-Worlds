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

import org.l2jmobius.gameserver.livingpop.PvpReferee;
import org.l2jmobius.gameserver.livingpop.BotDuels;
import org.l2jmobius.gameserver.livingpop.BotLottery;
import org.l2jmobius.gameserver.livingpop.BotRace;
import org.l2jmobius.gameserver.livingpop.BotTraits;
import org.l2jmobius.gameserver.livingpop.PartyHistory;
import org.l2jmobius.gameserver.livingpop.PartyMoves;
import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.DecisionLog;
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
		testBotLottery();
		testBotRace();
		testPartyGathers();
		testPartyMovesTogether();
		System.out.println("LivingPartyRulesTest: " + (_checks - _failures) + "/" + _checks + " checks passed.");
		if (_failures > 0) { System.exit(1); }
	}

	static void testPartyMovesTogether()
	{
		PartyMoves.clear();
		final long t = 1_000_000L;
		check("a bot in no party keeps its own pick", "B".equals(PartyMoves.follow(0L, "B", t, z -> true)));
		check("the first mover of a party keeps its own pick", "A".equals(PartyMoves.follow(7L, "A", t, z -> true)));
		check("a party mate goes where the first mover went", "A".equals(PartyMoves.follow(7L, "B", t + 60_000L, z -> true)));
		check("a mate the shared zone does not suit keeps its own pick", "C".equals(PartyMoves.follow(7L, "C", t + 60_000L, z -> !"A".equals(z))));
		check("another party is not steered", "D".equals(PartyMoves.follow(8L, "D", t + 60_000L, z -> true)));
		check("an old pick no longer holds", "E".equals(PartyMoves.follow(7L, "E", t + (2 * 60L * 60L * 1000L), z -> true)));
		PartyMoves.clear();
	}

	static void testBotParties()
	{
		final BotParties.Params params = BotParties.Params.defaults();
		// Experience as the server shares it: the bonus for the member count, split by level squared.
		check("a bot alone keeps all its experience", BotParties.expShare(30, new int[] { 30 }) == 1.0);
		check("two of one level get 1.30 over two each", Math.abs(BotParties.expShare(30, new int[] { 30, 30 }) - 0.65) < 1e-9);
		final double[] retailBonus = { 1.0, 1.30, 1.39, 1.50, 1.54, 1.58, 1.63, 1.67, 1.72, 1.72 };
		boolean retailOk = true;
		for (int n = 1; n <= 10; n++)
		{
			retailOk &= BotParties.expBonus(n) == retailBonus[n - 1];
		}
		check("party exp bonus is the retail table: 1.00, 1.30, 1.39, 1.50, 1.54, 1.58, 1.63, 1.67, 1.72 (capped at nine)", retailOk);
		final int[] mixed = { 40, 36, 38 };
		final double total = BotParties.expShare(40, mixed) + BotParties.expShare(36, mixed) + BotParties.expShare(38, mixed);
		check("the shares of three add up to the 1.39 bonus", Math.abs(total - 1.39) < 1e-9);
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
		// FPC-853: healers and buffers take their seats first, go where none of their kind sits yet, ask a damage dealer along, and live bots group too.
		final List<BotParties.Member> seats = List.of(
			new BotParties.Member(50, 30, "Woods", 300, false, false, true, 0L, true),
			new BotParties.Member(51, 30, "Woods", 300, true, false, true, 0L, false),
			new BotParties.Member(52, 31, "Woods", 301, false, false, true, 0L, true),
			new BotParties.Member(53, 31, "Woods", 0, true, true, true, 0L, false));
		check("a healer joins the party that has no healer, not the one that has", BotParties.form(seats, () -> next[0]++, params).equals(List.of(new BotParties.Join(53L, 301L))));
		final List<BotParties.Member> oneSeat = List.of(
			new BotParties.Member(60, 30, "Woods", 310, false, false, true, 0L, true),
			new BotParties.Member(61, 30, "Woods", 0, false, true, true, 0L, true),
			new BotParties.Member(62, 31, "Woods", 0, true, true, true, 0L, false));
		final BotParties.Params three = new BotParties.Params(true, 5, 2, 3_600_000L, 3L * 3_600_000L, 2, 0.75, 3.0);
		check("with one seat left the healer takes it before a damage dealer", BotParties.form(oneSeat, () -> next[0]++, three).get(0).equals(new BotParties.Join(62L, 310L)));
		final long[] ids = { 400L };
		final List<BotParties.Join> asked = BotParties.form(List.of(
			new BotParties.Member(70, 30, "Woods", 0, true, true, true, 0L, false),
			new BotParties.Member(71, 33, "Woods", 0, false, false, true, 0L, true),
			new BotParties.Member(72, 31, "Woods", 0, false, false, false, 0L, true),
			new BotParties.Member(73, 30, "Woods", 0, false, false, true, 0L, true, false, true)), () -> ids[0]++, params);
		check("a lone healer asks a free cold damage dealer of its level along (not a busy or live one)", asked.equals(List.of(new BotParties.Join(70L, 400L), new BotParties.Join(71L, 400L))));
		final List<BotParties.Join> liveJoins = BotParties.form(List.of(
			new BotParties.Member(80, 30, "Woods", 0, true, true, true, 0L, false, false, true),
			new BotParties.Member(81, 31, "Woods", 0, false, true, true, 0L, true, false, false),
			new BotParties.Member(82, 32, "Woods", 0, false, false, true, 0L, true, false, true)), () -> ids[0]++, params);
		check("a live healer groups with a live damage dealer, not a cold one", liveJoins.stream().map(BotParties.Join::id).sorted().toList().equals(List.of(80L, 82L)));
		check("a live bot joins no cold party", BotParties.form(List.of(
			new BotParties.Member(90, 30, "Woods", 320, false, false, true, 0L, true),
			new BotParties.Member(91, 30, "Woods", 0, false, true, true, 0L, true, false, true)), () -> ids[0]++, params).isEmpty());
		check("a live bot's join into a live party is not capped (no spawn)", BotParties.capHotJoins(List.of(new BotParties.Join(91L, 330L), new BotParties.Join(92L, 330L)), Set.of(330L), 0, Set.of(91L)).equals(List.of(new BotParties.Join(91L, 330L))));
		check("a buffer is a support and goes first", new BotParties.Member(1, 1, "W", 0, false, true, true, 0L, false, true, false).support());
		// FPC-551: a level 25 party holds 5. With 2 of its 5 resting and left off the ground, a seeker saw 3 and joined, and the size
		// check put it out again about 35 seconds later, all night long. Resting members hold their seats.
		final List<BotParties.Member> resting = new ArrayList<>();
		for (int i = 0; i < 5; i++)
		{
			final boolean rests = i >= 3;
			resting.add(new BotParties.Member(60 + i, 25, ColdLife.holdsPartySeat(rests ? ColdLife.RESTING : "hunting") ? "Woods" : null, 300, false, false, !rests));
		}
		resting.add(new BotParties.Member(70, 25, "Woods", 0, false, true, true));
		final List<BotParties.Join> intoResting = BotParties.form(resting, () -> next[0]++, params);
		check("a party of 5 at level 25 with 2 resting takes no 6th member", intoResting.stream().noneMatch(j -> j.party() == 300L));
		check("resting in the field holds a party seat, hunting too", ColdLife.holdsPartySeat(ColdLife.RESTING) && ColdLife.holdsPartySeat("hunting"));
		check("an errand in town does not", !ColdLife.holdsPartySeat(ColdLife.IN_TOWN));
		final List<BotParties.Member> before = new ArrayList<>(resting);
		before.replaceAll(m -> (m.party() == 300L) && (m.id() >= 63) ? new BotParties.Member(m.id(), m.level(), null, m.party(), false, false, false) : m);
		check("left off the ground, as before the fix, the seeker took the seat", BotParties.form(before, () -> next[0]++, params).stream().anyMatch(j -> (j.id() == 70L) && (j.party() == 300L)));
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
		// FPC-509: out of shots, or wearing no weapon, it leaves the party for town as well; a shot top-up still waits.
		final GoalPlanner.Plan shotsOut = GoalPlanner.inParty(GoalPlanner.plan(new GoalPlanner.View(30, 1_000_000L, 10L, 0L, 2L, 3, true, "Near Woods", 25, 35, null), prices(), supply));
		check("out of shots it goes, leaving the party", (shotsOut.chosen().goal() == GoalPlanner.Goal.TOWN) && GoalPlanner.SHOTS_OUT.equals(shotsOut.chosen().key()));
		final GoalPlanner.Plan shotsLow = GoalPlanner.inParty(GoalPlanner.plan(new GoalPlanner.View(30, 1_000_000L, 10L, 10L, 2L, 3, true, "Near Woods", 25, 35, null), prices(), supply));
		check("with a few shots left it hunts on with its party", shotsLow.chosen().goal() == GoalPlanner.Goal.HUNT);
		final GoalPlanner.Plan unarmed = GoalPlanner.inParty(GoalPlanner.plan(new GoalPlanner.View(30, 1_000_000L, 10L, 5000L, 2L, 3, true, "Near Woods", 25, 35, null, null, null, null, null, "Wears no weapon: can afford Willow Staff", null, GoalPlanner.WEAPON_KEY + "8", 0, null, null, null, null), prices(), supply));
		check("wearing no weapon it goes for a stop-gap one, leaving the party", (unarmed.chosen().goal() == GoalPlanner.Goal.TOWN) && unarmed.chosen().key().startsWith(GoalPlanner.WEAPON_KEY));
		// FPC-534: a weapon of its grade (or a coupon swap) while it wears one below that grade does not wait for a break either.
		final GoalPlanner.Plan belowGrade = GoalPlanner.inParty(GoalPlanner.plan(new GoalPlanner.View(45, 1_000_000L, 10L, 5000L, 2L, 3, true, "Near Woods", 40, 50, null, null, null, null, null, "Can swap a Shadow Item Exchange Coupon for Shadow Item: Crimson Sword", null, GoalPlanner.GRADE_WEAPON_KEY + "16", 0, null, null, null, null), prices(), supply));
		check("a weapon below its grade sends it to town, leaving the party", (belowGrade.chosen().goal() == GoalPlanner.Goal.TOWN) && belowGrade.chosen().key().startsWith(GoalPlanner.GRADE_WEAPON_KEY));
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

		// FPC-855: below RealPartyMinLevel bots do not party with each other.
		final BotParties.Params floor15 = new BotParties.Params(true, 5, 9, 1L, 2L, 2, 0.75, 3.0, 15);
		check("FPC-855: nine level 9 seekers stay solo under a level 15 floor", BotParties.form(young, () -> next[0]++, floor15).isEmpty());
		check("FPC-855: a level 14 healer asks no damage dealer along", BotParties.form(List.of(
			new BotParties.Member(90, 14, "Field", 0, true, true, true),
			new BotParties.Member(91, 14, "Field", 0, false, false, true)), () -> next[0]++, floor15).isEmpty());
		check("FPC-855: a level 14 seeker joins no party of level 15 bots", BotParties.form(List.of(
			new BotParties.Member(92, 15, "Field", 810, false, false, true),
			new BotParties.Member(93, 16, "Field", 810, false, false, true),
			new BotParties.Member(94, 14, "Field", 0, false, true, true)), () -> next[0]++, floor15).isEmpty());
		final List<BotParties.Join> atFloor = BotParties.form(List.of(
			new BotParties.Member(95, 15, "Field", 0, false, true, true),
			new BotParties.Member(96, 16, "Field", 0, false, true, true),
			new BotParties.Member(97, 14, "Field", 0, false, true, true)), () -> next[0]++, floor15);
		check("FPC-855: level 15 and 16 seekers still pair up, the level 14 one stays out", (atFloor.size() == 2) && atFloor.stream().noneMatch(j -> j.id() == 97L));
		check("FPC-855: the module default floor is 15", BotParties.Params.defaults().minLevel() == 15);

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

	static void testBotLottery()
	{
		int gamblers = 0;
		for (long id = 1; id <= 1000; id++)
		{
			gamblers += BotLottery.isGambler(id) ? 1 : 0;
		}
		check("a small share of bots gamble, the same ones every time", (gamblers > 40) && (gamblers < 130) && (BotLottery.isGambler(77L) == BotLottery.isGambler(77L)));
		check("a ticket costs at most 2 percent of the spare adena", BotLottery.affordable(2000L, 100_000L) && !BotLottery.affordable(2000L, 99_999L) && !BotLottery.affordable(2000L, 0L) && !BotLottery.affordable(0L, 100_000L));
		final int[] picked = BotLottery.pick(new Random(5L));
		check("a pick is five different numbers from 1 to 20 packed as the seller packs them", (BotLottery.numbers(picked[0], picked[1]).size() == 5) && BotLottery.numbers(picked[0], picked[1]).stream().allMatch(n -> (n >= 1) && (n <= 20)));
		check("the seller's packing: 1, 2, 16, 17 and 20", java.util.Arrays.equals(new int[] { 1 + 2 + 32768, 1 + 8 }, packed(1, 2, 16, 17, 20)));
		final long[] jackpot = { 0L };
		final int[] draw = { 5 };
		final boolean[] drawn = { true };
		final boolean[] issueFails = { false };
		final boolean[] removeFails = { false };
		final Set<Integer> items = new HashSet<>(); // the ticket items that exist
		BotLottery.install(new BotLottery.Desk()
		{
			private int next = 100;

			@Override
			public int issue(ColdBot bot, int d, int enchant, int type2)
			{
				if (issueFails[0])
				{
					return 0;
				}
				items.add(++next);
				return next;
			}

			@Override
			public boolean holds(ColdBot bot, int objectId)
			{
				return items.contains(objectId);
			}

			@Override
			public boolean busy(ColdBot bot)
			{
				return false;
			}

			@Override
			public boolean remove(ColdBot bot, int objectId)
			{
				if (removeFails[0])
				{
					return false;
				}
				items.remove(objectId);
				return true;
			}

			@Override
			public boolean drawn(int d)
			{
				return drawn[0];
			}

			@Override
			public long price()
			{
				return 2000L;
			}

			@Override
			public int draw()
			{
				return draw[0];
			}

			@Override
			public void sold(long price)
			{
				jackpot[0] += price;
			}

			@Override
			public long prize(int d, int enchant, int type2)
			{
				return 700L;
			}
		});
		long gamblerId = 1;
		while (!BotLottery.isGambler(gamblerId))
		{
			gamblerId++;
		}
		long plainId = 1;
		while (BotLottery.isGambler(plainId))
		{
			plainId++;
		}
		final Random always = new Random()
		{
			private int count;

			@Override
			public int nextInt(int bound)
			{
				return (bound == 100) ? 0 : (count++ % bound); // the visit roll always buys; the picks are different numbers
			}
		};
		final long NOW0 = 5_000_000L;
		final List<DecisionLog.Event> events = new ArrayList<>();
		final ColdBot plain = new ColdBot();
		plain.setId(plainId);
		plain.setAdena(1_000_000L);
		BotLottery.visit(plain, "Giran", 1_000_000L, NOW0, always, events);
		check("a bot without the streak buys no ticket", (plain.getLottoTicket() == null) && (plain.getAdena() == 1_000_000L) && items.isEmpty());
		final ColdBot gambler = new ColdBot();
		gambler.setId(gamblerId);
		gambler.setAdena(1_000_000L);
		BotLottery.visit(gambler, "Dark Elf Village", 1_000_000L, NOW0, always, events);
		check("no ticket where there is no seller", gambler.getLottoTicket() == null);
		issueFails[0] = true;
		BotLottery.visit(gambler, "Giran", 1_000_000L, NOW0, always, events);
		check("a bot that cannot hold the ticket item pays nothing", (gambler.getAdena() == 1_000_000L) && (jackpot[0] == 0L) && (gambler.getLottoTicket() == null));
		issueFails[0] = false;
		BotLottery.visit(gambler, "Giran", 1_000_000L, NOW0, always, events);
		check("a gambler (cold or hot alike) gets a real ticket item, pays the price into the jackpot and holds it", (gambler.getAdena() == 998_000L) && (jackpot[0] == 2000L) && gambler.getLottoTicket().startsWith("5:") && (items.size() == 1));
		BotLottery.visit(gambler, "Giran", 1_000_000L, NOW0, always, events);
		check("it holds one ticket until the draw is over", (gambler.getAdena() == 998_000L) && (jackpot[0] == 2000L) && (items.size() == 1));
		final ColdBot reloaded = new ColdBot();
		reloaded.setId(gamblerId);
		reloaded.setStatsJson(gambler.getStatsJson());
		check("the ticket and its item id survive a restart", gambler.getLottoTicket().equals(reloaded.getLottoTicket()));
		draw[0] = 6;
		BotLottery.visit(gambler, "Giran", 1_000_000L, NOW0, new Random()
		{
			@Override
			public int nextInt(int bound)
			{
				return bound - 1;
			}
		}, events);
		check("after the draw the server's prize is paid and the ticket item is deleted", (gambler.getAdena() == 998_700L) && (gambler.getLottoTicket() == null) && items.isEmpty());
		final ColdBot stale = new ColdBot();
		stale.setId(gamblerId);
		stale.setAdena(1_000_000L);
		items.add(7);
		stale.setLottoTicket("9:1:1:" + NOW0 + ":7");
		BotLottery.visit(stale, "Giran", 1_000_000L, NOW0, always, events);
		check("a ticket from a draw ahead of the lottery (a reset) is dropped unpaid and its item deleted", (stale.getLottoTicket() == null) && (stale.getAdena() == 1_000_000L) && items.isEmpty());
		items.add(7);
		stale.setLottoTicket("3:1:1:" + NOW0 + ":7");
		BotLottery.visit(stale, "Giran", 1_000_000L, NOW0 + BotLottery.KEEP_MS + 1L, always, events);
		check("a ticket older than two weeks is dropped unpaid", (stale.getAdena() == 1_000_000L) && (stale.getLottoTicket() == null) && items.isEmpty());
		stale.setLottoTicket("3:1:1:" + NOW0 + ":8");
		BotLottery.visit(stale, "Giran", 1_000_000L, NOW0, always, events);
		check("a row ticket whose item is gone is dropped unpaid", (stale.getAdena() == 1_000_000L) && (stale.getLottoTicket() == null));
		items.add(7);
		stale.setLottoTicket("3:1:1:" + NOW0 + ":7");
		drawn[0] = false;
		BotLottery.visit(stale, "Giran", 1_000_000L, NOW0, always, events);
		check("a draw missing at claim drops the ticket and its item unpaid", (stale.getAdena() == 1_000_000L) && (stale.getLottoTicket() == null) && items.isEmpty());
		items.add(7);
		stale.setLottoTicket("3:1:1:" + NOW0 + ":7");
		drawn[0] = true;
		draw[0] = 6;
		removeFails[0] = true;
		BotLottery.visit(stale, "Giran", 1_000_000L, NOW0, always, events);
		check("a ticket whose item cannot be deleted is kept and not paid", (stale.getAdena() == 1_000_000L) && (stale.getLottoTicket() != null));
		removeFails[0] = false;
		BotLottery.visit(stale, "Giran", 1_000_000L, NOW0, new Random()
		{
			@Override
			public int nextInt(int bound)
			{
				return bound - 1;
			}
		}, events);
		check("the next visit claims it and pays once", (stale.getAdena() == 1_000_700L) && (stale.getLottoTicket() == null));
		check("a damaged saved ticket reads as none", (BotLottery.parse("5:1:1:2") == null) && (BotLottery.parse("a:b") == null) && (BotLottery.parse("5:1:1:2:3").length == 5));
		BotLottery.install(null);
	}

	static void testBotRace()
	{
		final long[] prices = { 100L, 500L, 1000L, 5000L, 10000L, 20000L, 50000L, 100000L };
		check("a stake is picked among those within 2 percent of the spare adena", (BotRace.stake(prices, 5_000L, new Random(1L)) == 1) && (BotRace.stake(prices, 4_999L, new Random(1L)) == 0) && (BotRace.stake(prices, 0L, new Random(1L)) == 0));
		boolean inRange = true;
		for (int i = 0; i < 200; i++)
		{
			final int pick = BotRace.stake(prices, 100_000L, new Random(i)); // 2000 at most: stakes 1 to 3
			inRange &= (pick >= 1) && (pick <= 3);
		}
		check("a rich-enough bot never stakes above the slice", inRange);
		boolean lanes = true;
		for (int i = 0; i < 200; i++)
		{
			final int lane = BotRace.lane(new Random(i));
			lanes &= (lane >= 1) && (lane <= 8);
		}
		check("a lane is one of the 8", lanes);
		check("a ticket is claimable once its race is over, not before", BotRace.claimable(4, 5) && !BotRace.claimable(5, 5) && !BotRace.claimable(6, 5) && !BotRace.claimable(0, 5));
		check("a damaged or impossible saved ticket reads as none", (BotRace.parse("5:1:1:2") == null) && (BotRace.parse("5:9:1:2:3") == null) && (BotRace.parse("5:1:0:2:3") == null) && (BotRace.parse("a:b") == null) && (BotRace.parse("5:8:8:2:3").length == 5));

		final int[] race = { 5 };
		final boolean[] betting = { true };
		final long[] recorded = { 0L }; // what the server's result pays a ticket of race 5
		final Set<Integer> items = new HashSet<>();
		final int[] laneBets = new int[9];
		final boolean[] removeFails = { false };
		final boolean[] noRecord = { false };
		BotRace.install(new BotRace.Desk()
		{
			private int next = 500;

			@Override
			public int issue(ColdBot bot, int r, int lane, int priceIndex)
			{
				if (!betting[0] || (r != race[0]))
				{
					return 0;
				}
				laneBets[lane] += (int) prices[priceIndex - 1];
				items.add(++next);
				return next;
			}

			@Override
			public boolean holds(ColdBot bot, int objectId)
			{
				return items.contains(objectId);
			}

			@Override
			public boolean busy(ColdBot bot)
			{
				return false;
			}

			@Override
			public boolean remove(ColdBot bot, int objectId)
			{
				if (removeFails[0])
				{
					return false;
				}
				items.remove(objectId);
				return true;
			}

			@Override
			public boolean betting()
			{
				return betting[0];
			}

			@Override
			public int race()
			{
				return race[0];
			}

			@Override
			public long[] prices()
			{
				return prices;
			}

			@Override
			public long payout(int r, int lane, int priceIndex)
			{
				return ((r < race[0]) && !noRecord[0]) ? recorded[0] : -1L;
			}
		});
		long gamblerId = 1;
		while (!BotLottery.isGambler(gamblerId))
		{
			gamblerId++;
		}
		final Random zero = new Random()
		{
			@Override
			public int nextInt(int bound)
			{
				return 0;
			}
		};
		final Random never = new Random()
		{
			@Override
			public int nextInt(int bound)
			{
				return bound - 1;
			}
		};
		final long NOW0 = 9_000_000L;
		final List<DecisionLog.Event> events = new ArrayList<>();
		final ColdBot gambler = new ColdBot();
		gambler.setId(gamblerId);
		gambler.setAdena(1_000_000L);
		check("no trip from a town whose gatekeeper does not go to the track", !BotRace.wantsTrip(gambler, "Dark Elf Village", 1_000_000L, NOW0, zero, events));
		check("a gambler that does not roll the chance stays home", !BotRace.wantsTrip(gambler, "Giran", 1_000_000L, NOW0, never, events));
		betting[0] = false;
		check("and none while the server takes no bets", !BotRace.wantsTrip(gambler, "Giran", 1_000_000L, NOW0, zero, events));
		betting[0] = true;
		check("a gambler that rolls the chance with a stake that fits rides to the track", BotRace.wantsTrip(gambler, "Giran", 1_000_000L, NOW0, zero, events));
		check("one with too little spare adena does not", !BotRace.wantsTrip(gambler, "Giran", 4_000L, NOW0, zero, events));
		BotRace.atManager(gambler, "Giran", 1_000_000L, NOW0, zero, events);
		check("at the manager it gets a real ticket item and pays the stake into the lane", (gambler.getAdena() == 999_900L) && gambler.getRaceTicket().startsWith("5:1:1:") && (items.size() == 1) && (laneBets[1] == 100));
		check("it holds one ticket while the race runs: no trip, no second bet", !BotRace.wantsTrip(gambler, "Giran", 1_000_000L, NOW0, zero, events));
		final ColdBot reloaded = new ColdBot();
		reloaded.setId(gamblerId);
		reloaded.setStatsJson(gambler.getStatsJson());
		check("the ticket and its item id survive a restart", gambler.getRaceTicket().equals(reloaded.getRaceTicket()));
		BotRace.atManager(gambler, "Giran", 1_000_000L, NOW0, zero, events);
		check("at the manager before the race is over it is left alone", (gambler.getAdena() == 999_900L) && (items.size() == 1));
		race[0] = 6;
		betting[0] = false;
		check("once its race is over a ticket sends it to the track, even with no bets taken", BotRace.wantsTrip(gambler, "Giran", 1_000_000L, NOW0, never, events));
		recorded[0] = 125L;
		BotRace.atManager(gambler, "Giran", 1_000_000L, NOW0, never, events);
		check("the server's recorded result pays it and the item is deleted", (gambler.getAdena() == 1_000_025L) && (gambler.getRaceTicket() == null) && items.isEmpty());
		BotRace.atManager(reloaded, "Giran", 1_000_000L, NOW0, never, events);
		check("the same ticket on a copy of the bot (a handoff) cannot pay twice: its item is gone", (reloaded.getAdena() == 0L));
		BotRace.wantsTrip(reloaded, "Giran", 1_000_000L, NOW0, never, events);
		check("and the copy drops the dead ticket at its next town visit", reloaded.getRaceTicket() == null);
		betting[0] = true;
		gambler.setAdena(1_000_000L);
		BotRace.atManager(gambler, "Giran", 1_000_000L, NOW0, zero, events);
		check("a bot that came to bet bets at once in the new race", gambler.getRaceTicket().startsWith("6:"));
		race[0] = 7;
		recorded[0] = -0L;
		BotRace.atManager(gambler, "Giran", 1_000_000L, NOW0, never, events);
		check("a claim that wins nothing pays nothing and the claimer rolls again before it bets", (gambler.getRaceTicket() == null) && (items.isEmpty()));
		final ColdBot stale = new ColdBot();
		stale.setId(gamblerId);
		stale.setAdena(1_000_000L);
		BotRace.atManager(stale, "Giran", 1_000_000L, NOW0, zero, events);
		final String ticket = stale.getRaceTicket();
		check("the 7th race ticket is held", ticket.startsWith("7:"));
		race[0] = 3;
		check("a ticket of a race number the server no longer has is dropped, unpaid", !BotRace.wantsTrip(stale, "Giran", 1_000_000L, NOW0, never, events) && (stale.getRaceTicket() == null) && items.isEmpty());
		// A delete that fails: the claim trip does nothing, and the bot does not ride out again at once.
		final ColdBot loop = new ColdBot();
		loop.setId(gamblerId);
		loop.setAdena(1_000_000L);
		race[0] = 10;
		betting[0] = true;
		BotRace.atManager(loop, "Giran", 1_000_000L, NOW0, zero, events); // a ticket of race 10
		race[0] = 11;
		betting[0] = false;
		check("a ticket whose race is over sends it out", BotRace.wantsTrip(loop, "Giran", 1_000_000L, NOW0, never, events));
		removeFails[0] = true;
		BotRace.atManager(loop, "Giran", 1_000_000L, NOW0, never, events);
		check("a failed delete pays nothing and keeps the ticket", (loop.getRaceTicket() != null) && (loop.getAdena() == 999_900L));
		check("and it does not ride out again right away", !BotRace.wantsTrip(loop, "Giran", 1_000_000L, NOW0 + 60_000L, never, events));
		check("but it may after the cooldown", BotRace.wantsTrip(loop, "Giran", 1_000_000L, NOW0 + BotRace.COOLDOWN_MS + 1L, never, events));
		final ColdBot loopBack = new ColdBot();
		loopBack.setId(gamblerId);
		loopBack.setStatsJson(loop.getStatsJson());
		check("the cooldown survives a restart", loopBack.getRaceTripAt() == loop.getRaceTripAt());
		removeFails[0] = false;
		BotRace.atManager(loop, "Giran", 1_000_000L, NOW0, never, events);
		check("a trip that paid clears the cooldown", loop.isRaceTripDone() && (loop.getRaceTicket() == null));

		// An old ticket: paid while the server still has its result, dropped only when it does not.
		final ColdBot old = new ColdBot();
		old.setId(gamblerId);
		old.setAdena(1_000_000L);
		race[0] = 20;
		betting[0] = true;
		BotRace.atManager(old, "Giran", 1_000_000L, NOW0, zero, events);
		race[0] = 21;
		final long later = NOW0 + BotRace.KEEP_MS + 1L;
		check("an old ticket whose result is on record still sends it to be paid", BotRace.wantsTrip(old, "Giran", 1_000_000L, later, never, events) && (old.getRaceTicket() != null));
		noRecord[0] = true;
		old.setRaceTrip(0L, false);
		check("an old ticket with no result on record is dropped unpaid", !BotRace.wantsTrip(old, "Giran", 1_000_000L, later, never, events) && (old.getRaceTicket() == null) && items.isEmpty());

		// payout < 0 at the manager: a ticket with no result on record is dropped, nothing paid.
		noRecord[0] = false;
		final ColdBot gone = new ColdBot();
		gone.setId(gamblerId);
		gone.setAdena(1_000_000L);
		race[0] = 30;
		BotRace.atManager(gone, "Giran", 1_000_000L, NOW0, zero, events);
		race[0] = 31;
		betting[0] = false;
		noRecord[0] = true;
		BotRace.atManager(gone, "Giran", 1_000_000L, NOW0, never, events);
		check("no result on record: the ticket is dropped and nothing is paid", (gone.getRaceTicket() == null) && (gone.getAdena() == 999_900L) && items.isEmpty());
		check("the ride back is told once", !gone.takeRaceBack());
		gone.setRaceBack(true);
		check("a ride back skips the gambling once", gone.takeRaceBack() && !gone.takeRaceBack());
		BotRace.install(null);
	}

	static int[] packed(int... numbers)
	{
		int enchant = 0;
		int type2 = 0;
		for (int n : numbers)
		{
			if (n < 17)
			{
				enchant += 1 << (n - 1);
			}
			else
			{
				type2 += 1 << (n - 17);
			}
		}
		return new int[] { enchant, type2 };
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


	/** FPC-576: a cold party spread over two areas of one ground gathers in one zone, so its span runs on 4.0 with its quest kills. */
	static void testPartyGathers() throws Exception
	{
		final ZoneCatalog ruins = ZoneCatalog.parse("<zones>" //
			+ "<zone name=\"Ruins: Area 2\" minLevel=\"19\" maxLevel=\"21\" ground=\"Ruins\"><spot x=\"1000\" y=\"0\" z=\"5\"/><spot x=\"9000\" y=\"0\" z=\"6\"/><monster npcId=\"20359\" count=\"2\"/></zone>" //
			+ "<zone name=\"Ruins: Area 3\" minLevel=\"17\" maxLevel=\"19\" ground=\"Ruins\"><spot x=\"5000\" y=\"0\" z=\"0\"/><monster npcId=\"20029\" count=\"1\"/></zone>" //
			+ "</zones>");
		final ColdBot a = partyBot(1, "Ruins: Area 2", ColdLife.HUNTING);
		final ColdBot b = partyBot(2, "Ruins: Area 3", ColdLife.HUNTING);
		final ColdBot c = partyBot(3, "Ruins: Area 3", ColdLife.RESTING);
		check("FPC-576: a party spread over two areas gathers", BotParties.gather(List.of(a, b, c), ruins, null, id -> false, 1000L));
		check("in the area most of it hunts", "Ruins: Area 3".equals(a.getZone()) && "Ruins: Area 3".equals(b.getZone()) && "Ruins: Area 3".equals(c.getZone()));
		check("at that area's spot nearest where it stood", (a.getX() == 5000) && (a.getZ() == 0));
		check("a gathered party does not move again", !BotParties.gather(List.of(a, b, c), ruins, null, id -> false, 2000L));
		final ColdBot d = partyBot(4, "Ruins: Area 2", ColdLife.HUNTING);
		final ColdBot e = partyBot(5, "Ruins: Area 3", ColdLife.HUNTING);
		check("on a tie the lowest id's area holds", BotParties.gather(List.of(e, d), ruins, null, id -> false, 1000L) && "Ruins: Area 2".equals(e.getZone()));
		final ColdBot hot = partyBot(6, "Ruins: Area 2", ColdLife.HUNTING);
		final ColdBot g = partyBot(7, "Ruins: Area 3", ColdLife.HUNTING);
		check("a live member is not moved, nor moved to", !BotParties.gather(List.of(hot, g), ruins, null, id -> id == 6, 1000L) && "Ruins: Area 2".equals(hot.getZone()) && "Ruins: Area 3".equals(g.getZone()));
		final ColdBot away = partyBot(8, "Ruins: Area 2", ColdLife.IN_TOWN);
		final ColdBot h = partyBot(9, "Ruins: Area 3", ColdLife.HUNTING);
		check("nor one away on an errand", !BotParties.gather(List.of(away, h), ruins, null, id -> false, 1000L) && "Ruins: Area 2".equals(away.getZone()));
	}

	private static ColdBot partyBot(long id, String zone, String activity)
	{
		final ColdBot bot = new ColdBot();
		bot.setId(id);
		bot.setName("Bot" + id);
		bot.setZone(zone);
		bot.setActivity(activity);
		bot.setX(4000);
		return bot;
	}
}
