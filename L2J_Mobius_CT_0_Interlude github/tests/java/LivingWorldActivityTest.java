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

import org.l2jmobius.gameserver.livingpop.BotTraits;
import org.l2jmobius.gameserver.livingpop.ColdKarma;
import org.l2jmobius.gameserver.livingpop.ColdQuest;
import org.l2jmobius.gameserver.livingpop.BotHennas;
import org.l2jmobius.gameserver.livingpop.Augments;
import org.l2jmobius.gameserver.livingpop.FishRewards;
import org.l2jmobius.gameserver.livingpop.ClanRules;
import org.l2jmobius.gameserver.livingpop.BotItems;
import org.l2jmobius.gameserver.livingpop.ColdFishing;
import org.l2jmobius.gameserver.livingpop.ClassPath;
import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.ColdHeroes;
import org.l2jmobius.gameserver.livingpop.ColdOlympiad;
import org.l2jmobius.gameserver.livingpop.HotOlympiad;
import org.l2jmobius.gameserver.livingpop.ColdCursed;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.DecisionLog;
import org.l2jmobius.gameserver.livingpop.DropYield;
import org.l2jmobius.gameserver.livingpop.RaidLoot;
import org.l2jmobius.gameserver.livingpop.RaidPlanner;
import org.l2jmobius.gameserver.livingpop.RaidStats;
import org.l2jmobius.gameserver.livingpop.GearRules;
import org.l2jmobius.gameserver.livingpop.LivingGear;
import org.l2jmobius.gameserver.livingpop.LivingSupplies;
import org.l2jmobius.gameserver.livingpop.TravelLeg;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.FestivalDirector;
import org.l2jmobius.gameserver.livingpop.FestivalRules;
import org.l2jmobius.gameserver.livingpop.MammonRules;
import org.l2jmobius.gameserver.livingpop.SevenSignsRules;
import org.l2jmobius.gameserver.livingpop.StrifeContest;
import org.l2jmobius.gameserver.livingpop.ZoneChooser;

/** Standalone WorldActivity behavior characterizations. */
public class LivingWorldActivityTest extends LivingTestFixtures
{
	public static void main(String[] args) throws Exception
	{
		testBotHennas();
		testFishRewards();
		testBotAugmentation();
		testColdCursed();
		testColdKarma();
		testRaids();
		testRaidPhases();
		testColdFishing();
		testRaidStats();
		testColdOlympiad();
		testHotOlympiad();
		testColdHeroes();
		testRaidGear();
		testRaidLastHit();
		testSevenSigns();
		testSevenSignsEntrance();
		testSealStones();
		testStrifeContest();
		testFestivalRules();
		testSevenSignsData();
		testMammon();
		System.out.println("LivingWorldActivityTest: " + (_checks - _failures) + "/" + _checks + " checks passed.");
		if (_failures > 0) { System.exit(1); }
	}

	static void testColdKarma()
	{
		int prone = 0;
		for (long id = 1L; id <= 100_000L; id++)
		{
			prone += ColdKarma.prone(BotTraits.roll(id)) ? 1 : 0;
		}
		check("about 3 bots in 100 are prone to killing (" + prone + " of 100000)", (prone > 2_400) && (prone < 4_200));
		check("a prone bot is aggressive and unsociable, not one or the other", ColdKarma.prone(new BotTraits(30, 50, 50, 70)) && !ColdKarma.prone(new BotTraits(31, 50, 50, 90)) && !ColdKarma.prone(new BotTraits(10, 50, 50, 69)));
		check("a real player or an autopilot character is a target only with BotPkPlayers on; a living bot always", ColdKarma.mayTarget(true, false) && ColdKarma.mayTarget(true, true) && !ColdKarma.mayTarget(false, false) && ColdKarma.mayTarget(false, true));
		check("a strike target is 1 to 9 levels weaker, white, alone and not a clanmate", ColdKarma.mayStrike(50, 49, 0, false, false) && ColdKarma.mayStrike(50, 41, 0, false, false) && !ColdKarma.mayStrike(50, 40, 0, false, false) && !ColdKarma.mayStrike(50, 50, 0, false, false) && !ColdKarma.mayStrike(50, 60, 0, false, false) && !ColdKarma.mayStrike(50, 45, 100, false, false) && !ColdKarma.mayStrike(50, 45, 0, true, false) && !ColdKarma.mayStrike(50, 45, 0, false, true));
		check("a strike needs a prone bot, a target and a roll under the chance", ColdKarma.strikes(true, true, 5.0, 0.049) && !ColdKarma.strikes(true, true, 5.0, 0.05) && !ColdKarma.strikes(false, true, 100.0, 0.0) && !ColdKarma.strikes(true, false, 100.0, 0.0) && !ColdKarma.strikes(true, true, 0.0, 0.0));
		check("an even match is always hit back (a PvP kill, no PK); nine levels up almost never", !ColdKarma.diedUnflagged(0.5, 0.0) && ColdKarma.diedUnflagged(0.96, 0.5) && !ColdKarma.diedUnflagged(0.96, 0.95));
		check("experience works karma off like Formulas.calculateKarmaLost: exp / rate / level modifier / 30", ColdKarma.lostByExp(27_000_000L, 50.0, 18.0) == 1000 && ColdKarma.lostByExp(540_000L, 1.0, 2.0) == 9000 && ColdKarma.lostByExp(0L, 50.0, 18.0) == 0 && ColdKarma.lostByExp(-5L, 50.0, 18.0) == 0 && ColdKarma.lostByExp(100L, 50.0, 18.0) == 0);
		check("a death clears karma under 200 and takes a quarter of the rest", (ColdKarma.afterDeath(150) == 0) && (ColdKarma.afterDeath(200) == 150) && (ColdKarma.afterDeath(1000) == 750) && (ColdKarma.afterDeath(0) == 0));
		final ColdKarma.DropRates all = new ColdKarma.DropRates(100, 100, 100, 100, 3, 5);
		final List<ColdKarma.Piece> carried = List.of(new ColdKarma.Piece(1, true, true), new ColdKarma.Piece(2, true, false), new ColdKarma.Piece(3, false, false), new ColdKarma.Piece(4, false, false));
		check("a red name with enough PKs drops up to the limit", ColdKarma.dropped(new Random(1), 500, 5, all, carried).size() == 3);
		check("no drop with too few PKs, no karma, or a 0% death chance", ColdKarma.dropped(new Random(1), 500, 4, all, carried).isEmpty() && ColdKarma.dropped(new Random(1), 0, 9, all, carried).isEmpty() && ColdKarma.dropped(new Random(1), 500, 9, new ColdKarma.DropRates(0, 100, 100, 100, 3, 5), carried).isEmpty());
		check("the weapon, worn pieces and bag items use their own chances", ColdKarma.dropped(new Random(1), 500, 9, new ColdKarma.DropRates(100, 0, 100, 0, 10, 5), carried).equals(List.of(new ColdKarma.Piece(1, true, true))) && ColdKarma.dropped(new Random(1), 500, 9, new ColdKarma.DropRates(100, 0, 0, 100, 10, 5), carried).size() == 2);
		boolean inRange = true;
		final Random dice = new Random(7);
		for (int i = 0; i < 1000; i++)
		{
			final int roll = ColdKarma.reliefRoll(dice);
			inRange &= (roll >= 1) && (roll <= 10);
		}
		check("Q422 takes 1 to 10 PKs off and zeroes a count that is not above it", inRange && (ColdKarma.relieved(11, 5) == 6) && (ColdKarma.relieved(5, 5) == 0) && (ColdKarma.relieved(3, 10) == 0));
		final ColdQuest.Side repent = new ColdQuest.Side(41, 99, Set.of(), -1, true, Set.of(), Set.of(), Set.of("pk>=1", ColdQuest.SIN_EATER_GATE));
		check("Q422's PK gate opens with a PK, its other gates stay closed", !repent.gatesOpen(0) && repent.gatesOpen(1) && repent.allows(45, "Human", false, 1, q -> false, 422, 3) && !repent.allows(45, "Human", false, 1, q -> false, 422, 0) && !repent.allows(45, "Human", false, 1, q -> false, 422) && !new ColdQuest.Side(1, 99, Set.of(), -1, true, Set.of(), Set.of(), Set.of("pk>=1", "noble")).gatesOpen(9));
		check("a pass that spanned a hot run counts no experience or deaths (they would be taken twice)", ColdKarma.coldSince(2, 2, false) && !ColdKarma.coldSince(2, 3, false) && !ColdKarma.coldSince(2, 2, true));
		final ColdBot runs = bot(50, "Near Woods", 0L, 0L, 0L, 0);
		final int before = runs.getHotRuns();
		runs.setHotLock(true);
		runs.setHotLock(true);
		runs.setHotLock(false);
		check("a bot's hot runs count each time it turns hot", runs.getHotRuns() == (before + 1));
		check("a drop skips shadow, time-limited, quest, cursed or hero, listed and pet items", ColdKarma.mayDrop(true, false, false, false, false, false, false) && !ColdKarma.mayDrop(false, false, false, false, false, false, false) && !ColdKarma.mayDrop(true, true, false, false, false, false, false) && !ColdKarma.mayDrop(true, false, true, false, false, false, false) && !ColdKarma.mayDrop(true, false, false, true, false, false, false) && !ColdKarma.mayDrop(true, false, false, false, true, false, false) && !ColdKarma.mayDrop(true, false, false, false, false, true, false) && !ColdKarma.mayDrop(true, false, false, false, false, false, true));
		final ColdBot red = bot(50, "Near Woods", 0L, 0L, 0L, 0);
		red.setKarma(1234);
		red.setPkKills(7);
		final ColdBot back = bot(50, "Near Woods", 0L, 0L, 0L, 0);
		back.setStatsJson(red.getStatsJson());
		check("karma and the PK count are saved with the bot", (back.getKarma() == 1234) && (back.getPkKills() == 7) && (bot(50, "Near Woods", 0L, 0L, 0L, 0).getKarma() == 0));
		red.holdPkRelief(4);
		red.holdPkRelief(3);
		check("a hot bot's PK relief is held once for the live character", (red.takePkRelief() == 7) && (red.takePkRelief() == 0));
	}

	static void testColdCursed()
	{
		check("no kills, no cursed weapon", ColdCursed.dropChance(1, 0) == 0);
		check("one kill at 1/100000", Math.abs(ColdCursed.dropChance(1, 1) - 0.00001) < 1e-9);
		check("100000 kills at 1/100000 is about 63%", Math.abs(ColdCursed.dropChance(1, 100_000) - 0.632) < 0.001);
		check("nobody around, no fight", ColdCursed.fights(0, 3_600_000L, new java.util.Random(1)) == 0);
		check("a crowded zone caps the fights", ColdCursed.fights(100, 3_600_000L, new java.util.Random(1)) == ColdCursed.MAX_FIGHTS);
		check("never more fights than bots in the zone, however long the span", ColdCursed.fights(1, 3 * 3_600_000L, new java.util.Random(1)) == 1);
		check("the bearer beats its own level most times", ColdCursed.bearerWins(60, 60) == 0.8);
		check("a much higher bot stands a chance", ColdCursed.bearerWins(40, 70) == 0.2);
	}

	/** Cold sim 4.0 raid parts: burst/steady phases, where a burst ends, self buff uptime, the boss skill cycle, the tank's potions. */
	static void testRaidPhases()
	{
		final RaidPlanner.Phase phase = new RaidPlanner.Phase(60.0, 100.0, 40.0);
		check("phase: the burst rate until the burst ends", Math.abs(phase.upTo(30.0) - 3000.0) < 1e-9);
		check("phase: the steady rate after it", Math.abs(phase.upTo(100.0) - (6000.0 + 1600.0)) < 1e-9);
		check("phase: time to an amount inside and past the burst", (Math.abs(phase.timeTo(3000.0) - 30.0) < 1e-9) && (Math.abs(phase.timeTo(7600.0) - 100.0) < 1e-9));
		check("phase: a flat rate never changes", Math.abs(RaidPlanner.Phase.flat(5.0).upTo(1000.0) - 5000.0) < 1e-9);
		check("phase: no steady rate never reaches past the burst", Double.isInfinite(new RaidPlanner.Phase(10.0, 1.0, 0.0).timeTo(11.0)));
		// A member whose shots run out at 80 s: shot phase to 80 s, then the plain phase's rate from 80 s on (its burst already spent by the clock).
		final RaidPlanner.Phase shot = new RaidPlanner.Phase(60.0, 200.0, 80.0);
		final RaidPlanner.Phase plain = new RaidPlanner.Phase(60.0, 100.0, 40.0);
		final RaidPlanner.Member member = new RaidPlanner.Member(1, RaidPlanner.Seat.DAMAGE, 150.0, 1000.0, 100.0, 0.0, 1.0, 75.0, 80.0, 0.0, 0.0, shot, plain);
		check("phases: shot burst, shot steady, then plain steady", Math.abs(member.damageIn(100.0) - ((200.0 * 60.0) + (80.0 * 20.0) + (40.0 * 20.0))) < 1e-9);
		check("phases: shots that run out inside the burst hand over to the plain burst", Math.abs(new RaidPlanner.Member(1, RaidPlanner.Seat.DAMAGE, 150.0, 1000.0, 100.0, 0.0, 1.0, 75.0, 30.0, 0.0, 0.0, shot, plain).damageIn(60.0) - ((200.0 * 30.0) + (100.0 * 30.0))) < 1e-9);
		check("phases: the average over a fight is its damage over its time", Math.abs(member.dpsOver(100.0) - (member.damageIn(100.0) / 100.0)) < 1e-9);
		check("phases: a flat member keeps its old damage", Math.abs(new RaidPlanner.Member(1, RaidPlanner.Seat.DAMAGE, 150.0, 1000.0, 100.0, 0.0, 1.0, 75.0, 80.0, 0.0, 0.0).damageIn(100.0) - ((150.0 * 80.0) + (75.0 * 20.0))) < 1e-9);
		// A planned fight with phases ends later than one at the burst rate and sooner than one at the steady rate.
		final RaidPlanner.Params params = RaidPlanner.Params.defaults();
		final RaidPlanner.Boss boss = new RaidPlanner.Boss(1, 100_000.0, 1.0, 0.5);
		final RaidPlanner.Member tank = new RaidPlanner.Member(2, RaidPlanner.Seat.TANK, 0.0, 1_000_000.0, 1_000.0, 0.0, 1.0, 0.0, Double.POSITIVE_INFINITY, 0.0, 0.0);
		final RaidPlanner.Member dealer = new RaidPlanner.Member(3, RaidPlanner.Seat.DAMAGE, 150.0, 1000.0, 100.0, 0.0, 1.0, 150.0, Double.POSITIVE_INFINITY, 0.0, 0.0, plain, plain);
		final double kill = RaidPlanner.fight(boss, List.of(tank, dealer), params).killSeconds();
		check("phases: the planner solves the kill time on the phases (100k HP: 6000 in the burst, the rest at 40/s)", Math.abs(kill - (60.0 + ((100_000.0 - 6_000.0) / 40.0))) < 1e-3);
		// Where the burst ends.
		check("burst end: MP that never gets to the reserve never ran out", RaidPlanner.burstEnd(new double[] { 900, 800, 700, 650 }, 150, 50) == -1);
		check("burst end: the first sample within the band of the lowest MP", RaidPlanner.burstEnd(new double[] { 900, 500, 180, 160, 190, 170 }, 150, 50) == 2);
		check("burst end: no samples, no end", RaidPlanner.burstEnd(new double[0], 150, 50) == -1);
		// Self buff uptime: its reuse starts at the cast's start, so one cast every max(reuse, cast time).
		check("uptime: a buff shorter than its reuse is up its share", Math.abs(RaidPlanner.uptimeShare(30_000, 300_000, 1_500) - 0.1) < 1e-12);
		check("uptime: a buff that outlasts its reuse is kept up", RaidPlanner.uptimeShare(1_200_000, 60_000, 4_000) == 1.0);
		check("uptime: a cast longer than the reuse sets the cycle", Math.abs(RaidPlanner.uptimeShare(1_000, 500, 2_000) - 0.5) < 1e-12);
		check("cycle: max(reuse, cast), not their sum", (RaidPlanner.cycleMs(10_000, 2_000) == 10_000) && (RaidPlanner.cycleMs(1_000, 3_000) == 3_000));
		// The tank's potions: kind by kind, one a reuse, no faster than the heal's power a second.
		final double[] potions = RaidPlanner.potions(new long[] { 0, 10, 5 }, new double[] { 30, 40, 50 }, new double[] { 15, 15, 15 }, new double[] { 10, 10, 10 });
		check("potions: they last a reuse each", Math.abs(potions[1] - 150.0) < 1e-9);
		check("potions: a heal longer than the reuse gives its power a second", Math.abs(potions[0] - (((100.0 * 40.0) + (50.0 * 50.0)) / 150.0)) < 1e-9);
		check("potions: a heal shorter than the reuse is spread over it", Math.abs(RaidPlanner.potions(new long[] { 4 }, new double[] { 30 }, new double[] { 5 }, new double[] { 10 })[0] - 15.0) < 1e-9);
		check("potions drunk: the first kind first, then the next, one a reuse", java.util.Arrays.equals(RaidPlanner.drunk(new long[] { 0, 3, 5 }, new double[] { 10, 10, 10 }, 55.0), new long[] { 0, 3, 3 }));
		check("potions drunk: never more than carried", java.util.Arrays.equals(RaidPlanner.drunk(new long[] { 2 }, new double[] { 10 }, 600.0), new long[] { 2 }));
		// On 4.0 (a measured buff hook) only the planned tank's potions count; the fight names the tank.
		final RaidPlanner.Member drinker = new RaidPlanner.Member(4, RaidPlanner.Seat.TANK, 0.0, 10.0, 1.0, 0.0, 1.0, 0.0, Double.POSITIVE_INFINITY, 1_000.0, 1_000.0);
		final RaidPlanner.Boss area = new RaidPlanner.Boss(1, 100_000.0, 1.0, 0.5, List.of(new RaidPlanner.Strike(1_000.0, 1.0, true)));
		final List<RaidPlanner.Member> two = List.of(tank, drinker, dealer);
		final RaidPlanner.Team fourTeam = RaidPlanner.fight(area, two, params, (party, m) -> RaidPlanner.BuffGain.NONE);
		final RaidPlanner.Team twoTeam = RaidPlanner.fight(area, two, params);
		check("potions: the fight names its tank", fourTeam.tankId() == 2);
		// A siege saves the tank its first wave's fight picked (buffed HP x P.Def on 4.0), not the raw sturdiest tank seat.
		final RaidPlanner.Buffs drinkerBuffed = (party, m) -> (m.id() == 4) ? new RaidPlanner.BuffGain(1.0, 1_000_000.0, 1_000.0) : RaidPlanner.BuffGain.NONE;
		check("siege: the saved tank is the one the first wave's fight picked", (RaidPlanner.fightWaves(List.of(boss), two, params, new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, Map.of(), 0.0, RaidPlanner.State.WHOLE, drinkerBuffed)).tankId() == 4L) && (RaidPlanner.fightWaves(List.of(boss), two, params, -1.0, 2).tankId() == 2L));
		check("potions: on 4.0 a second tank seat's potions do not count, on 2.0 they still do", fourTeam.ratio() < twoTeam.ratio());
		// FPC-566: the raid check's detail line reads the same team the fight planned, with the sturdiest tank and the measured gains.
		final RaidPlanner.Buffs halfHp = (party, m) -> (m.id() == 3) ? new RaidPlanner.BuffGain(1.0, 0.4, 1.0) : RaidPlanner.BuffGain.NONE;
		final String detail = RaidPlanner.explain(area, RaidPlanner.fight(area, two, params, halfHp), params, halfHp);
		check("raid detail: seats, the sturdiest tank's HP and a weak gain are named", detail.startsWith("3 bots (2 tank, 0 healer, 0 buffer, 1 damage)") && detail.contains("tank 1000000 HP, P.Def 1000") && detail.contains("(1 under x0.5)") && detail.contains("others avg 205 HP"));
		check("raid detail: the boss's area strikes load each other member", detail.contains("area on each other ") && !detail.contains("area on each other 0 HP/s"));
		// FPC-571: its minions' HP, load on the tank and respawn are named too.
		final RaidPlanner.Boss guarded = new RaidPlanner.Boss(1, 100_000.0, 1.0, 0.5, List.of(new RaidPlanner.Strike(1_000.0, 1.0, false, 5_000.0, 360.0, 0.0, 0.0)));
		final String guardedDetail = RaidPlanner.explain(guarded, RaidPlanner.fight(guarded, two, params, halfHp), params, halfHp);
		check("raid detail: minions named", guardedDetail.contains("minions 5000 HP in all, on the tank 70 HP/s while they stand, back after 360 s") && !detail.contains("minions"));
		// FPC-573: a healer's heal on its MP terms over a fight, and the pass or fail raid checks.
		final RaidPlanner.HealMana mana = new RaidPlanner.HealMana(100.0, 2.0, 50.0, 500.0, 1.0);
		check("heal mana: a short fight casts as fast as it can", Math.abs(mana.perSecondOver(10.0) - 50.0) < 1e-9);
		check("heal mana: a long fight runs out of MP (12 casts in 100 s)", Math.abs(mana.perSecondOver(100.0) - 12.0) < 1e-9);
		check("heal mana: an endless fight heals at its regen's pace", Math.abs(mana.perSecondOver(Double.POSITIVE_INFINITY) - 2.0) < 1e-9);
		final RaidPlanner.Params checked = new RaidPlanner.Params(6, 9, 0.8, 70.0, 1.0, 1.8, 240.0, 1800.0, 15.0, 1.0, RaidPlanner.Checks.defaults());
		final RaidPlanner.Member healer = new RaidPlanner.Member(5, RaidPlanner.Seat.HEALER, 0.0, 1000.0, 100.0, 10.0, 1.0, 0.0, Double.POSITIVE_INFINITY, 0.0, 0.0);
		final RaidPlanner.Member flat = new RaidPlanner.Member(3, RaidPlanner.Seat.DAMAGE, 150.0, 1000.0, 100.0, 0.0, 1.0, 150.0, Double.POSITIVE_INFINITY, 0.0, 0.0);
		final RaidPlanner.Team passed = RaidPlanner.fight(boss, List.of(tank, healer, flat), checked);
		check("raid checks: a team that passes all four wins at 95%", (passed.winChance() == 0.95) && passed.checks().contains("kill 667 s of 720 ok") && !passed.checks().contains("FAIL"));
		final RaidPlanner.Member slow = new RaidPlanner.Member(3, RaidPlanner.Seat.DAMAGE, 100.0, 1000.0, 100.0, 0.0, 1.0, 100.0, Double.POSITIVE_INFINITY, 0.0, 0.0);
		final RaidPlanner.Team tooSlow = RaidPlanner.fight(boss, List.of(tank, healer, slow), checked);
		check("raid checks: a kill past 12 minutes fails", (tooSlow.winChance() == 0.0) && tooSlow.checks().contains("kill 1000 s of 720 FAIL"));
		final RaidPlanner.Team noHealer = RaidPlanner.fight(boss, List.of(tank, flat), checked);
		check("raid checks: no heal for the hits fails", (noHealer.winChance() == 0.0) && noHealer.checks().contains("needed FAIL"));
		final RaidPlanner.Buffs manaHook = new RaidPlanner.Buffs()
		{
			@Override
			public RaidPlanner.BuffGain gain(List<RaidPlanner.Member> party, RaidPlanner.Member member)
			{
				return RaidPlanner.BuffGain.NONE;
			}

			@Override
			public RaidPlanner.HealMana healMana(RaidPlanner.Member member)
			{
				return (member.id() == 5) ? new RaidPlanner.HealMana(100.0, 2.0, 50.0, 500.0, 1.0) : null;
			}
		};
		final RaidPlanner.Team onMana = RaidPlanner.fight(boss, List.of(tank, healer, flat), checked, manaHook);
		check("raid checks: the healer's heal is its MP over the whole fight", onMana.checks().contains("heal " + Math.round(new RaidPlanner.HealMana(100.0, 2.0, 50.0, 500.0, 1.0).perSecondOver(onMana.killSeconds())) + " + potions"));
		check("raid checks: the detail line names them", RaidPlanner.explain(boss, passed, checked, null).contains("; checks: kill 667 s"));
		check("raid checks: without them the win chance is as before", RaidPlanner.fight(boss, List.of(tank, healer, flat), params).checks() == null);
	}

	/** RaidPlanner's per-member buff hook (cold sim 4.0 measures each member's gain): the default is the old single multiple, a gain reaches only its own party, and the cap holds. */
	static void testRaidBuffHook(RaidPlanner.Params params, RaidPlanner.Boss boss, List<RaidPlanner.Member> team, List<RaidPlanner.Member> big)
	{
		final RaidPlanner.Team old = RaidPlanner.fight(boss, team, params);
		final RaidPlanner.Team viaNull = RaidPlanner.fight(boss, team, params, null);
		check("buff hook: no hook gives the old result exactly", (old.killSeconds() == viaNull.killSeconds()) && (old.ratio() == viaNull.ratio()) && (old.winChance() == viaNull.winChance()));
		// A hook that hands every member the old one-party multiple (1 + the buffers' gains) gives the old fight (to rounding: per member, not on the sum).
		final RaidPlanner.Buffs oldWay = (party, member) -> new RaidPlanner.BuffGain(1.0 + party.stream().filter(m -> m.seat() == RaidPlanner.Seat.BUFFER).mapToDouble(m -> Math.max(0.0, m.buff() - 1.0)).sum(), 1.0, 1.0);
		final RaidPlanner.Team same = RaidPlanner.fight(boss, team, params, oldWay);
		check("buff hook: the old multiple through the hook gives the old fight", (Math.abs(same.killSeconds() - old.killSeconds()) < (1e-6 * old.killSeconds())) && ((same.ratio() == old.ratio()) || (Math.abs(same.ratio() - old.ratio()) < (1e-6 * old.ratio()))) && (same.winChance() == old.winChance()));
		// One dealer gets +50%: the boss's HP over the team's damage with that dealer's share raised (no minions, shots last).
		final RaidPlanner.Boss plainBoss = new RaidPlanner.Boss(1, 1_000_000.0, 1.0, 0.5);
		final RaidPlanner.Member dealer = team.stream().filter(m -> m.seat() == RaidPlanner.Seat.DAMAGE).findFirst().orElseThrow();
		final double total = team.stream().mapToDouble(RaidPlanner.Member::dps).sum();
		final double oneDealer = RaidPlanner.fight(plainBoss, team, params, (party, member) -> (member == dealer) ? new RaidPlanner.BuffGain(1.5, 1.0, 1.0) : RaidPlanner.BuffGain.NONE).killSeconds();
		check("buff hook: a per-dealer gain raises the team's damage by that dealer's share", Math.abs(oneDealer - (1_000_000.0 / (total + (0.5 * dealer.dps())))) < 1e-3);
		// 4.0's measured gains are not capped (owner decision); 2.0's buffer multiple still is.
		final RaidPlanner.Team uncapped = RaidPlanner.fight(plainBoss, team, params, (party, member) -> new RaidPlanner.BuffGain(3.0, 1.0, 1.0));
		check("buff hook: a measured damage gain past buffCap is not capped", (params.buffCap() < 3.0) && (Math.abs(uncapped.killSeconds() - (1_000_000.0 / (total * 3.0))) < 1e-3));
		final List<RaidPlanner.Member> bigBuffer = new ArrayList<>(team);
		bigBuffer.replaceAll(m -> (m.seat() == RaidPlanner.Seat.BUFFER) ? new RaidPlanner.Member(m.id(), m.seat(), m.dps(), m.hp(), m.pDef(), m.healPerSecond(), 3.0) : m);
		final double bigTotal = bigBuffer.stream().mapToDouble(RaidPlanner.Member::dps).sum();
		check("buff hook: without the hook (2.0) the buffers' multiple is still capped at buffCap", Math.abs(RaidPlanner.fight(plainBoss, bigBuffer, params).killSeconds() - (1_000_000.0 / (bigTotal * params.buffCap()))) < 1e-3);
		final int dealerAt = team.indexOf(dealer);
		final RaidPlanner.Team oneGain = RaidPlanner.fight(plainBoss, team, params, (party, member) -> (member == dealer) ? new RaidPlanner.BuffGain(1.5, 1.0, 1.0) : RaidPlanner.BuffGain.NONE);
		check("buff hook: the team keeps each member's gain, so exp splits by buffed damage", (Math.abs(oneGain.buffedDps(dealerAt) - (1.5 * dealer.dps())) < 1e-9) && (RaidPlanner.fight(plainBoss, team, params).buffedDps(dealerAt) == dealer.dps()));
		// The tank's P.Def from the hook: it lasts longer under the same boss.
		final RaidPlanner.Boss hitter = new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 6.0, false)));
		final double tankRatio = RaidPlanner.fight(hitter, team, params, (party, member) -> (member.seat() == RaidPlanner.Seat.TANK) ? new RaidPlanner.BuffGain(1.0, 1.0, 2.0) : RaidPlanner.BuffGain.NONE).ratio();
		check("buff hook: a P.Def gain on the tank makes it last longer", tankRatio > RaidPlanner.fight(hitter, team, params).ratio());
		// A command channel of two parties with a buffer only in the first: the second party's members are handed their own party, so they gain nothing.
		final List<RaidPlanner.Member> eighteen = new ArrayList<>(big.subList(0, 3)); // a tank, a healer, a buffer
		eighteen.addAll(big.subList(12, 18)); // six dealers: the first party of 9
		eighteen.add(big.get(4)); // a healer heads the second party
		eighteen.addAll(big.subList(18, 26)); // eight dealers
		final java.util.Set<String> wrongParty = new java.util.HashSet<>();
		final RaidPlanner.Buffs byParty = (party, member) ->
		{
			final int at = eighteen.indexOf(member);
			if ((party.size() != 9) || !party.equals(eighteen.subList((at / 9) * 9, ((at / 9) * 9) + 9)))
			{
				wrongParty.add(String.valueOf(member.id()));
			}
			return party.stream().anyMatch(m -> m.seat() == RaidPlanner.Seat.BUFFER) ? new RaidPlanner.BuffGain(1.5, 1.0, 1.0) : RaidPlanner.BuffGain.NONE;
		};
		final double first = eighteen.subList(0, 9).stream().mapToDouble(RaidPlanner.Member::dps).sum();
		final double second = eighteen.subList(9, 18).stream().mapToDouble(RaidPlanner.Member::dps).sum();
		final double channel = RaidPlanner.fight(plainBoss, eighteen, params, byParty).killSeconds();
		check("buff hook: each member is handed its own party of 9 in the team's order", wrongParty.isEmpty());
		check("buff hook: in a command channel a buffer's gain reaches only its own party", Math.abs(channel - (1_000_000.0 / ((1.5 * first) + second))) < 1e-3);
		final double single = RaidPlanner.fight(plainBoss, eighteen.subList(0, 9), params, byParty).killSeconds();
		check("buff hook: one party gets the whole gain", Math.abs(single - (1_000_000.0 / (1.5 * first))) < 1e-3);
		final RaidPlanner.Team slow = RaidPlanner.assemble(boss, team, params, id -> 0L, (party, member) -> new RaidPlanner.BuffGain(0.5, 1.0, 1.0));
		check("buff hook: assemble plans with the hook (halved damage: a slower fight than the same members without it)", (slow != null) && (slow.killSeconds() > RaidPlanner.fight(boss, slow.members(), params).killSeconds()));
	}

	/** The clan weight only orders the seats: a weak clan tank that cannot clear the win chance does not make the boss wait when a stronger tank can. */
	static void testRaidClanFallback(RaidPlanner.Params params)
	{
		final RaidPlanner.Boss boss = new RaidPlanner.Boss(1, 400_000.0, 12_000.0, 0.5);
		final RaidPlanner.Member weak = new RaidPlanner.Member(1, RaidPlanner.Seat.TANK, 100.0, 5000.0, 600.0, 0.0, 1.0); // 3 x 5000 x 600 outranks 9000 x 900
		final RaidPlanner.Member strong = new RaidPlanner.Member(2, RaidPlanner.Seat.TANK, 100.0, 9000.0, 900.0, 0.0, 1.0);
		final List<RaidPlanner.Member> rest = new ArrayList<>();
		rest.add(new RaidPlanner.Member(3, RaidPlanner.Seat.HEALER, 10.0, 5000.0, 400.0, 600.0, 1.0));
		rest.add(new RaidPlanner.Member(4, RaidPlanner.Seat.BUFFER, 10.0, 5000.0, 400.0, 0.0, 1.3));
		for (int i = 0; i < 8; i++)
		{
			rest.add(new RaidPlanner.Member(10 + i, RaidPlanner.Seat.DAMAGE, 250.0 - (i * 10), 6000.0, 500.0, 0.0, 1.0));
		}
		final List<RaidPlanner.Member> weakOnly = new ArrayList<>(rest);
		weakOnly.add(weak);
		final List<RaidPlanner.Member> strongOnly = new ArrayList<>(rest);
		strongOnly.add(strong);
		final List<RaidPlanner.Member> both = new ArrayList<>(weakOnly);
		both.add(strong);
		final java.util.function.LongUnaryOperator clan = id -> ((id == 1) || ((id >= 10) && (id < 15))) ? 7L : 0L;
		final RaidPlanner.Params weighted = new RaidPlanner.Params(params.minSize(), params.maxSize(), params.minWinChance(), params.hitScale(), params.burst(), params.buffCap(), params.healSeconds(), params.maxFightSeconds(), params.skillSeconds(), 3.0);
		check("clan fallback: the weak tank alone cannot clear it", RaidPlanner.assemble(boss, weakOnly, weighted, clan) == null);
		check("clan fallback: the strong tank alone can", RaidPlanner.assemble(boss, strongOnly, weighted, clan) != null);
		final RaidPlanner.Team team = RaidPlanner.assemble(boss, both, weighted, clan);
		check("clan fallback: with both, the weighted plan fails and the plan on strength alone finds a team with the strong tank", (team != null) && team.members().contains(strong) && (team.winChance() >= params.minWinChance()));
		// Without a clan among the candidates the weight changes nothing: the plan runs once (the same fights as with no weight), not twice.
		final RaidPlanner.Params unweighted = new RaidPlanner.Params(params.minSize(), params.maxSize(), params.minWinChance(), params.hitScale(), params.burst(), params.buffCap(), params.healSeconds(), params.maxFightSeconds(), params.skillSeconds(), 1.0);
		final int[] calls = new int[1];
		final RaidPlanner.Buffs counting = (party, member) ->
		{
			calls[0]++;
			return RaidPlanner.BuffGain.NONE;
		};
		check("clan fallback: no clan, the weighted pool still fails", RaidPlanner.assemble(boss, weakOnly, weighted, id -> 0L, counting) == null);
		final int weightedCalls = calls[0];
		calls[0] = 0;
		RaidPlanner.assemble(boss, weakOnly, unweighted, id -> 0L, counting);
		check("clan fallback: runs only when some candidate has a clan", (weightedCalls > 0) && (weightedCalls == calls[0]));
	}

	static void testRaids()
	{
		final RaidPlanner.Params params = RaidPlanner.Params.defaults();
		final RaidPlanner.Boss boss = new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5);
		final List<RaidPlanner.Member> pool = new ArrayList<>();
		pool.add(new RaidPlanner.Member(1, RaidPlanner.Seat.TANK, 100.0, 9000.0, 900.0, 0.0, 1.0));
		pool.add(new RaidPlanner.Member(2, RaidPlanner.Seat.HEALER, 10.0, 5000.0, 400.0, 600.0, 1.0));
		pool.add(new RaidPlanner.Member(3, RaidPlanner.Seat.BUFFER, 10.0, 5000.0, 400.0, 0.0, 1.3));
		for (int i = 0; i < 6; i++)
		{
			pool.add(new RaidPlanner.Member(10 + i, RaidPlanner.Seat.DAMAGE, 250.0 - (i * 10), 6000.0, 500.0, 0.0, 1.0));
		}
		final RaidPlanner.Team team = RaidPlanner.assemble(boss, pool, params);
		check("a strong pool makes a team that can win", (team != null) && (team.winChance() >= params.minWinChance()));
		check("the team is as small as it can be and no smaller than the minimum", (team != null) && (team.members().size() >= params.minSize()) && (team.members().size() <= params.maxSize()));
		check("it takes the sturdiest tank and the best damage dealers first", (team != null) && team.members().get(0).id() == 1 && team.members().stream().anyMatch(m -> m.id() == 10));
		check("a boss too tough for the pool waits", RaidPlanner.assemble(new RaidPlanner.Boss(1, 50_000_000.0, 2400.0, 0.5), pool, params) == null);
		final List<RaidPlanner.Member> noHealer = new ArrayList<>(pool);
		noHealer.removeIf(m -> m.seat() == RaidPlanner.Seat.HEALER);
		check("no healer means no raid", RaidPlanner.assemble(boss, noHealer, params) == null);
		final RaidPlanner.Team weak = RaidPlanner.fight(boss, List.of(pool.get(0), pool.get(1)), params);
		check("two bots cannot kill it in time", weak.winChance() < 0.5);
		check("buffers raise the damage and shorten the fight", RaidPlanner.fight(boss, pool, params).killSeconds() < RaidPlanner.fight(boss, noBuffer(pool), params).killSeconds());
		// The boss's side: minions and skills add damage on the tank, area skills hit everybody.
		final RaidPlanner.Team base = RaidPlanner.fight(boss, team.members(), params);
		final RaidPlanner.Team withMinions = RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, false))), team.members(), params);
		check("minions and skills on the tank shorten how long it lasts", (withMinions.ratio() < base.ratio()) && (withMinions.winChance() < base.winChance()));
		final RaidPlanner.Team withArea = RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, true))), team.members(), params);
		check("area skills hurt more than the same skill on the tank alone", withArea.ratio() < RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, false))), team.members(), params).ratio());
		final RaidPlanner.Team minionsDie = RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, false, 20_000.0))), team.members(), params);
		check("minions that die hit only until they are dead, so they hurt less than a skill of the same power", minionsDie.ratio() > withMinions.ratio());
		check("their HP is part of the work", minionsDie.killSeconds() > base.killSeconds());
		check("a boss whose area skills outrun the healing wipes the team", RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(60_000.0, 1.0, true))), team.members(), params).winChance() == 0.0);
		check("a boss with strikes can leave the pool short of a team", RaidPlanner.assemble(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(60_000.0, 1.0, true))), pool, params) == null);
		check("a lower win chance lets the same pool go for it", RaidPlanner.assemble(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, false))), pool, new RaidPlanner.Params(params.minSize(), params.maxSize(), 0.0, params.hitScale(), params.burst(), params.buffCap(), params.healSeconds(), params.maxFightSeconds(), params.skillSeconds())) != null);
		// Shots and potions last as long as the stock: a member with a few shots does its shot damage for a moment, a tank with a few potions heals itself for a moment.
		final List<RaidPlanner.Member> dry = new ArrayList<>();
		for (RaidPlanner.Member m : team.members())
		{
			dry.add((m.seat() == RaidPlanner.Seat.DAMAGE) ? new RaidPlanner.Member(m.id(), m.seat(), m.dps(), m.hp(), m.pDef(), m.healPerSecond(), m.buff(), m.dps() * 0.5, 5.0, 0.0, 0.0) : m);
		}
		check("damage dealers whose shots run out take longer to kill the boss", RaidPlanner.fight(boss, dry, params).killSeconds() > base.killSeconds());
		final List<RaidPlanner.Member> halfShot = new ArrayList<>();
		for (RaidPlanner.Member m : team.members())
		{
			halfShot.add((m.seat() == RaidPlanner.Seat.DAMAGE) ? new RaidPlanner.Member(m.id(), m.seat(), m.dps(), m.hp(), m.pDef(), m.healPerSecond(), m.buff(), m.dps() * 0.5, base.killSeconds() / 2.0, 0.0, 0.0) : m);
		}
		// Minions that come back and heal (respawn times, Queen Ant's nurses): the fight takes longer, and a boss healed faster than the team hurts it waits.
		final RaidPlanner.Team stayDead = RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, false, 20_000.0))), team.members(), params);
		final RaidPlanner.Team comeBack = RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, false, 20_000.0, 30.0, 0.0))), team.members(), params);
		final RaidPlanner.Team healed = RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, false, 20_000.0, 30.0, 300.0))), team.members(), params);
		check("minions that come back make the fight longer, and healers longer still", (comeBack.killSeconds() > stayDead.killSeconds()) && (healed.killSeconds() > comeBack.killSeconds()));
		check("a boss healed faster than the team can hurt it is never killed", RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, false, 20_000.0, 10.0, 1.0e7))), team.members(), params).winChance() == 0.0);
		// Command channels: past one party of 9, each party takes the next healer and buffer before its damage dealers.
		final List<RaidPlanner.Member> big = new ArrayList<>();
		for (int i = 0; i < 4; i++)
		{
			big.add(new RaidPlanner.Member(100 + i, RaidPlanner.Seat.TANK, 100.0 - i, 9000.0, 900.0 - i, 0.0, 1.0));
			big.add(new RaidPlanner.Member(200 + i, RaidPlanner.Seat.HEALER, 10.0, 5000.0, 400.0, 600.0 - i, 1.0));
			big.add(new RaidPlanner.Member(300 + i, RaidPlanner.Seat.BUFFER, 10.0, 5000.0, 400.0, 0.0, 1.3 - (i * 0.01)));
		}
		for (int i = 0; i < 40; i++)
		{
			big.add(new RaidPlanner.Member(400 + i, RaidPlanner.Seat.DAMAGE, 250.0 - i, 6000.0, 500.0, 0.0, 1.0));
		}
		final RaidPlanner.Params cc = new RaidPlanner.Params(2, 45, 0.8, params.hitScale(), params.burst(), params.buffCap(), params.healSeconds(), params.maxFightSeconds(), params.skillSeconds());
		final RaidPlanner.Team channel = RaidPlanner.assemble(new RaidPlanner.Boss(25202, 6_000_000.0, 2400.0, 0.5), big, cc);
		check("a boss too big for one party gets a command channel", (channel != null) && (channel.members().size() > 9));
		if (channel != null)
		{
			final List<RaidPlanner.Member> second = channel.members().subList(9, Math.min(18, channel.members().size()));
			check("the second party starts with a healer and a buffer", (second.get(0).seat() == RaidPlanner.Seat.HEALER) && (second.size() > 1) && (second.get(1).seat() == RaidPlanner.Seat.BUFFER));
		}
		check("the parties of a raid are of 9", (RaidPlanner.parties(9) == 1) && (RaidPlanner.parties(10) == 2) && (RaidPlanner.parties(45) == 5) && (RaidPlanner.parties(200) == 23));
		final List<RaidPlanner.Member> nine = new ArrayList<>(big.subList(0, 3));
		nine.addAll(big.subList(12, 18));
		final List<RaidPlanner.Member> eighteen = new ArrayList<>(nine);
		eighteen.addAll(big.subList(18, 27));
		final double nineMultiple = RaidPlanner.fight(new RaidPlanner.Boss(1, 1_000_000.0, 1.0, 0.5), nine, params).killSeconds() * (big.subList(12, 18).stream().mapToDouble(RaidPlanner.Member::dps).sum() + 120.0);
		check("one party's buffer buffs only its party: eighteen bots with one buffer gain less a head than nine", RaidPlanner.fight(new RaidPlanner.Boss(1, 1_000_000.0, 1.0, 0.5), eighteen, params).killSeconds() * (eighteen.stream().mapToDouble(RaidPlanner.Member::dps).sum()) > nineMultiple);
		// Siege waves (LivingSieges): one after the other with the same team, attackers coming back from their flag.
		final RaidPlanner.Siege twoWaves = RaidPlanner.fightWaves(List.of(boss, boss), team.members(), params, -1.0, 2);
		final RaidPlanner.Team oneWave = RaidPlanner.fight(boss, team.members(), params);
		check("siege waves: two waves take the time of both, at the chance of both", (Math.abs(twoWaves.killSeconds() - (2.0 * oneWave.killSeconds())) < 1e-6) && (Math.abs(twoWaves.winChance() - (oneWave.winChance() * oneWave.winChance())) < 1e-9));
		final RaidPlanner.Boss swarm = new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 30.0, false, 50_000.0)));
		final RaidPlanner.Team swarmOnce = RaidPlanner.fight(swarm, team.members(), params);
		final RaidPlanner.Siege noComeback = RaidPlanner.fightWaves(List.of(swarm), team.members(), params, -1.0, 2);
		final RaidPlanner.Siege comeback = RaidPlanner.fightWaves(List.of(swarm), team.members(), params, 0.0, 100);
		check("a swarm the tank cannot hold is lost without coming back", (swarmOnce.ratio() < 1.0) && (noComeback.winChance() == swarmOnce.winChance()) && (noComeback.wipes() == 0));
		check("but taken by attackers rising at their flag, every fall counted", (comeback.winChance() == 1.0) && (comeback.wipes() >= 1));
		check("unless it would take more tries than they come back for", RaidPlanner.fightWaves(List.of(swarm), team.members(), params, 0.0, 1).winChance() == 0.0);
		final RaidPlanner.Params short_ = new RaidPlanner.Params(params.minSize(), params.maxSize(), params.minWinChance(), params.hitScale(), params.burst(), params.buffCap(), params.healSeconds(), oneWave.killSeconds() * 1.5, params.skillSeconds());
		check("a siege is lost when the time runs out before the last wave", RaidPlanner.fightWaves(List.of(boss, boss), team.members(), short_, 0.0, 2).winChance() == 0.0);
		check("a gate (no attack) is broken for sure", RaidPlanner.fightWaves(List.of(new RaidPlanner.Boss(1, 600_000.0, 0.0, 0.1)), team.members(), params, 0.0, 2).winChance() == 1.0);
		check("a contested castle goes to the living clan with the best paper chance, then the biggest", (ClanRules.strongest(Map.of(5, 0.8, 6, 0.9), Map.of(5, 40, 6, 20)) == 6) && (ClanRules.strongest(Map.of(5, 0.9, 6, 0.9), Map.of(5, 40, 6, 20)) == 5) && (ClanRules.strongest(Map.of(), Map.of()) == 0));
		final Map<Integer, ClanRules.SiegeProfile> profiles = ClanRules.siegeProfiles(List.of("castle_id\tcastle\tartifact_x\tartifact_y\tartifact_z\twave\tnpc_id\tcount\tdoor_hp\tdoor_pdef\tdoor_mdef", "1\tGludio\t-18113\t107972\t-2480\t3\t35071\t5\t0\t0\t0", "1\tGludio\t-18113\t107972\t-2480\t1\t35080\t8\t0\t0\t0", "1\tGludio\t-18113\t107972\t-2480\t1\t35081\t4\t0\t0\t0", "1\tGludio\t-18113\t107972\t-2480\t2\t19210002\t1\t633000.0\t644.0\t518.0", "broken"));
		final ClanRules.SiegeProfile gludio = profiles.get(1);
		check("a castle's siege profile reads its artifact, its waves in order, and a gate as a wave of its own", (profiles.size() == 1) && (gludio.x() == -18113) && (gludio.z() == -2480) && (gludio.waves().size() == 3) && (gludio.waves().get(0).guards().get(35080) == 8) && (gludio.waves().get(0).guards().get(35081) == 4) && (gludio.waves().get(1).door() == 19210002) && (gludio.waves().get(1).doorHp() == 633000.0) && gludio.waves().get(1).guards().isEmpty() && (gludio.waves().get(2).guards().get(35071) == 5));
		final Map<Integer, ClanRules.SiegeProfile> walked = ClanRules.siegeProfiles(List.of("castle_id\tcastle\tartifact_x\tartifact_y\tartifact_z\twave\tnpc_id\tcount\tdoor_hp\tdoor_pdef\tdoor_mdef\twalk", "1\tGludio\t-18113\t107972\t-2480\t1\t35080\t8\t0\t0\t0\t120", "1\tGludio\t-18113\t107972\t-2480\t2\t19210002\t1\t633000.0\t644.0\t518.0\t837"));
		check("a siege profile reads each wave's walk from the flag", (walked.get(1).waves().get(0).walk() == 120.0) && (walked.get(1).waves().get(1).walk() == 837.0) && (gludio.waves().get(0).walk() == 0.0));
		testSiegeRests(boss, team.members(), params, swarm);
		testSiegeReviewFixes(boss, team.members(), params);
		testSiegeMana(boss, team.members(), params);
		testSiegeShortcutFixes(params);
		final double mid = RaidPlanner.fight(boss, halfShot, params).killSeconds();
		check("shots that last half the fight give half the bonus (between the two extremes)", (mid > base.killSeconds()) && (mid < RaidPlanner.fight(boss, dry, params).killSeconds()));
		final RaidPlanner.Boss heavy = new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 6.0, false)));
		final List<RaidPlanner.Member> potionTeam = new ArrayList<>();
		final List<RaidPlanner.Member> fewPotions = new ArrayList<>();
		for (RaidPlanner.Member m : team.members())
		{
			final boolean tank = m.seat() == RaidPlanner.Seat.TANK;
			potionTeam.add(tank ? new RaidPlanner.Member(m.id(), m.seat(), m.dps(), m.hp(), m.pDef(), m.healPerSecond(), m.buff(), m.plainDps(), m.shotSeconds(), 400.0, 1.0e9) : m);
			fewPotions.add(tank ? new RaidPlanner.Member(m.id(), m.seat(), m.dps(), m.hp(), m.pDef(), m.healPerSecond(), m.buff(), m.plainDps(), m.shotSeconds(), 400.0, 5.0) : m);
		}
		final double none = RaidPlanner.fight(heavy, team.members(), params).ratio();
		check("potions help the tank while they last", RaidPlanner.fight(heavy, potionTeam, params).ratio() > none);
		check("a tank with a few potions gets only a little of that", RaidPlanner.fight(heavy, fewPotions, params).ratio() < RaidPlanner.fight(heavy, potionTeam, params).ratio());
		check("coverage is the share of the span the stock lasts", (LivingSupplies.coverage(30, 60.0, 1.0) == 0.5) && (LivingSupplies.coverage(500, 60.0, 1.0) == 1.0) && (LivingSupplies.coverage(0, 60.0, 1.0) == 0.0) && (LivingSupplies.coverage(0, 0.0, 1.0) == 1.0) && (LivingSupplies.coverage(1, 60.0, 0.0) == 1.0) && (LivingSupplies.coverage(0, 60.0, 0.0) == 0.0));
		testRaidBuffHook(params, boss, team.members(), big);
		testRaidClanFallback(params);
		// Loot: the groups roll, and the items are shared evenly.
		final java.util.Random random = new java.util.Random(7);
		final List<RaidLoot.Group> groups = List.of(new RaidLoot.Group(100.0, List.of(new RaidLoot.Entry(57, 100.0, 1000L, 1000L))), new RaidLoot.Group(100.0, List.of(new RaidLoot.Entry(81, 50.0, 1L, 1L), new RaidLoot.Entry(2500, 50.0, 1L, 1L))), new RaidLoot.Group(0.0, List.of(new RaidLoot.Entry(151, 100.0, 1L, 1L))));
		final List<RaidLoot.Drop> drops = RaidLoot.roll(groups, 1.0, 1.0, 7, random);
		check("a group at 100 percent always drops one of its items and one at 0 never does", (drops.size() == 2) && drops.stream().noneMatch(d -> d.itemId() == 151));
		// Ten sure-to-roll groups of a 50% item each: only the cap's worth of chance-based drops come, the sure adena still does.
		final List<RaidLoot.Group> rich = new ArrayList<>(List.of(new RaidLoot.Group(100.0, List.of(new RaidLoot.Entry(57, 100.0, 5L, 5L)))));
		for (int i = 0; i < 10; i++)
		{
			rich.add(new RaidLoot.Group(50.0, List.of(new RaidLoot.Entry(1000 + i, 100.0, 1L, 1L))));
		}
		int most = 0;
		boolean adenaAlways = true;
		for (int seed = 0; seed < 200; seed++)
		{
			final List<RaidLoot.Drop> capped = RaidLoot.roll(rich, 1.0, 1.0, 3, new java.util.Random(seed));
			most = Math.max(most, capped.size());
			adenaAlways &= capped.stream().anyMatch(d -> d.itemId() == 57);
		}
		check("raid loot keeps the server's cap on chance-based drops", (most == 4) && adenaAlways);
		check("raid loot past a 100 percent rate is not capped", RaidLoot.roll(rich, 2.0, 1.0, 3, new java.util.Random(1)).size() == 11);
		// A sure group whose item only drops by chance counts toward the cap too: past it, the group gives nothing.
		final List<RaidLoot.Group> mixed = new ArrayList<>();
		for (int i = 0; i < 6; i++)
		{
			mixed.add(new RaidLoot.Group(100.0, List.of(new RaidLoot.Entry(2000 + i, 50.0, 1L, 1L))));
		}
		int mixedMost = 0;
		for (int seed = 0; seed < 200; seed++)
		{
			mixedMost = Math.max(mixedMost, RaidLoot.roll(mixed, 1.0, 1.0, 2, new java.util.Random(seed)).size());
		}
		check("raid loot caps a chance item inside a sure group", mixedMost == 2);
		// The server's level gap check: full drops up to 5 levels above (items) or 8 (adena), the minimum chance at 10 and 15.
		check("raid loot level gap chance follows the server's scale", (RaidLoot.levelGapChance(40, 45, 5, 10, 10.0) == 100.0) && (RaidLoot.levelGapChance(40, 50, 5, 10, 10.0) == 10.0) && (Math.abs(RaidLoot.levelGapChance(40, 48, 5, 10, 10.0) - 46.0) < 1e-9) && (RaidLoot.levelGapChance(40, 30, 5, 10, 10.0) == 100.0));
		check("raid boss drop gap matches L2Reborn's boss column (2..8 to 10%)", (RaidLoot.levelGapChance(40, 42, 2, 8, 10.0) == 100.0) && (Math.abs(RaidLoot.levelGapChance(40, 43, 2, 8, 10.0) - 85.0) < 1e-9) && (Math.abs(RaidLoot.levelGapChance(40, 44, 2, 8, 10.0) - 70.0) < 1e-9) && (Math.abs(RaidLoot.levelGapChance(40, 45, 2, 8, 10.0) - 55.0) < 1e-9) && (Math.abs(RaidLoot.levelGapChance(40, 46, 2, 8, 10.0) - 40.0) < 1e-9) && (Math.abs(RaidLoot.levelGapChance(40, 47, 2, 8, 10.0) - 25.0) < 1e-9) && (RaidLoot.levelGapChance(40, 48, 2, 8, 10.0) == 10.0) && (RaidLoot.levelGapChance(40, 55, 2, 8, 10.0) == 10.0));
		int gapped = 0;
		for (int seed = 0; seed < 200; seed++)
		{
			gapped += RaidLoot.roll(groups, 1.0, 1.0, 7, 0.0, 100.0, new java.util.Random(seed)).size();
		}
		check("a raid party far above the boss loses the item drops but keeps the adena", gapped == 200);
		// Rates.ini drop rules: an item that never drops is skipped, and a single item drops one copy whatever the amount rate.
		final List<RaidLoot.Group> sure = List.of(new RaidLoot.Group(100.0, List.of(new RaidLoot.Entry(7000, 100.0, 1L, 1L))), new RaidLoot.Group(100.0, List.of(new RaidLoot.Entry(7001, 100.0, 2L, 2L))), new RaidLoot.Group(100.0, List.of(new RaidLoot.Entry(7002, 100.0, 1L, 1L))));
		final List<RaidLoot.Drop> ruled = RaidLoot.roll(sure, 1.0, 10.0, 7, 100.0, 100.0, id -> id == 7002, id -> id == 7000, new java.util.Random(3));
		check("raid loot follows the never drop list and drops one copy of a single item (" + ruled + ")", (ruled.size() == 2) && ruled.contains(new RaidLoot.Drop(7000, 1L)) && ruled.contains(new RaidLoot.Drop(7001, 20L)));
		// Independent rolls (DropGroupIndependentRolls): a 50% group of two 50% items drops each about 25% of kills, both at once sometimes, no cap.
		final List<RaidLoot.Group> halves = List.of(new RaidLoot.Group(50.0, List.of(new RaidLoot.Entry(7100, 50.0, 1L, 1L), new RaidLoot.Entry(7101, 50.0, 1L, 1L))));
		final java.util.Random indDice = new java.util.Random(11);
		int first = 0;
		int both = 0;
		for (int i = 0; i < 20000; i++)
		{
			final List<RaidLoot.Drop> got = RaidLoot.rollIndependent(halves, 1.0, 1.0, 7, 100.0, 100.0, null, null, indDice);
			first += got.contains(new RaidLoot.Drop(7100, 1L)) ? 1 : 0;
			both += (got.size() == 2) ? 1 : 0;
		}
		check("independent raid loot drops each item at group x item chance (" + first + "/20000)", Math.abs(first - 5000) < 300);
		check("independent raid loot can drop two items of one group (" + both + "/20000)", Math.abs(both - 1250) < 200);
		check("independent raid loot follows the never drop list", RaidLoot.rollIndependent(sure, 1.0, 1.0, 7, 100.0, 100.0, id -> id == 7002, null, new java.util.Random(3)).size() == 2);
		check("independent raid loot drops nothing with a cap of 0, as the server", RaidLoot.rollIndependent(sure, 1.0, 1.0, 0, 100.0, 100.0, null, null, new java.util.Random(3)).isEmpty());
		// Per-item rates (Rates.ini DropChanceMultiplierByItemId / DropAmountMultiplierByItemId): raid chance x3, but item 9000 listed at x1 and adena amount x8.
		final List<RaidLoot.Group> perItem = List.of(new RaidLoot.Group(10.0, List.of(new RaidLoot.Entry(9000, 50.0, 1L, 1L), new RaidLoot.Entry(9001, 50.0, 1L, 1L))), new RaidLoot.Group(100.0, List.of(new RaidLoot.Entry(57, 100.0, 100L, 100L))));
		final java.util.function.IntToDoubleFunction perChance = id -> (id == 9000) ? 1.0 : 3.0;
		final java.util.function.IntToDoubleFunction perAmount = id -> (id == 57) ? 8.0 : 1.0;
		final java.util.Random perDice = new java.util.Random(17);
		int listed = 0;
		int unlisted = 0;
		int indListed = 0;
		boolean adenaEight = true;
		for (int i = 0; i < 40000; i++)
		{
			final List<RaidLoot.Drop> got = RaidLoot.roll(perItem, perChance, perAmount, 7, 100.0, 100.0, null, null, perDice);
			listed += got.contains(new RaidLoot.Drop(9000, 1L)) ? 1 : 0;
			unlisted += got.contains(new RaidLoot.Drop(9001, 1L)) ? 1 : 0;
			adenaEight &= got.contains(new RaidLoot.Drop(57, 800L));
			indListed += RaidLoot.rollIndependent(perItem, perChance, perAmount, 7, 100.0, 100.0, null, null, perDice).contains(new RaidLoot.Drop(9000, 1L)) ? 1 : 0;
		}
		check("raid loot gives an item listed at x1 its own rate, not the raid x3 (" + listed + "/40000, about 2000)", Math.abs(listed - 2000) < 250);
		check("raid loot keeps the raid x3 for an item not listed (" + unlisted + "/40000, about 6000)", Math.abs(unlisted - 6000) < 400);
		check("independent raid loot gives a listed item its own rate (" + indListed + "/40000, about 2000)", Math.abs(indListed - 2000) < 250);
		check("raid loot takes the adena amount rate of its own line", adenaEight);
		final DropYield.Items ruledItems = new DropYield.Items()
		{
			@Override
			public long sellPrice(int itemId)
			{
				return 100L;
			}

			@Override
			public boolean herb(int itemId)
			{
				return false;
			}

			@Override
			public boolean neverDrops(int itemId)
			{
				return itemId == 7002;
			}

			@Override
			public boolean single(int itemId)
			{
				return itemId == 7000;
			}
		};
		final List<DropYield.Drop> yieldDrops = List.of(new DropYield.Drop(7000, 100, 50, 1, 1), new DropYield.Drop(7001, 100, 50, 2, 2), new DropYield.Drop(7002, 100, 50, 1, 1));
		final DropYield.Rates tenTimes = new DropYield.Rates(1, 10, 1, 1, Map.of(), Map.of(), 0, DropYield.Gap.NONE, DropYield.Gap.NONE);
		final Map<Integer, Double> expected = DropYield.counts(yieldDrops, List.of(), false, 20, 20, tenTimes, ruledItems);
		check("bot loot estimates follow the drop rules (" + expected + ")", near(expected.get(7000), 0.5) && near(expected.get(7001), 10.0) && !expected.containsKey(7002));
		final List<RaidLoot.Drop> many = List.of(new RaidLoot.Drop(57, 1003L), new RaidLoot.Drop(1, 1L), new RaidLoot.Drop(2, 1L), new RaidLoot.Drop(3, 1L), new RaidLoot.Drop(4, 1L), new RaidLoot.Drop(5, 1L), new RaidLoot.Drop(6, 1L));
		final List<List<RaidLoot.Drop>> shares = RaidLoot.share(many, 3, 57, d -> (d.itemId() == 57) ? d.count() : (d.count() * (d.itemId() == 1 ? 300L : 100L)), 1);
		long total = 0L;
		long adena = 0L;
		long low = Long.MAX_VALUE;
		long high = 0L;
		for (List<RaidLoot.Drop> share : shares)
		{
			long mine = 0L;
			for (RaidLoot.Drop drop : share)
			{
				mine += (drop.itemId() == 57) ? drop.count() : (drop.count() * (drop.itemId() == 1 ? 300L : 100L));
				adena += (drop.itemId() == 57) ? drop.count() : 0L;
			}
			total += mine;
			low = Math.min(low, mine);
			high = Math.max(high, mine);
		}
		check("nothing is lost when the loot is shared", (adena == 1003L) && (total == 1003L + 300L + 500L));
		check("the shares are as even as whole items allow", (high - low) <= 301L);
		check("every member gets an item", shares.stream().allMatch(s -> s.stream().anyMatch(d -> d.itemId() != 57)));
	}

	/** Siege waves on 4.0: magic against M.Def, the defenders' heals, rests between waves, buff rounds, walks back from the flag, a hurt start, the save. */
	static void testSiegeShortcutFixes(RaidPlanner.Params params)
	{
		final RaidPlanner.Member tank = new RaidPlanner.Member(1L, RaidPlanner.Seat.TANK, 100.0, 50_000.0, 2000.0, 0.0, 1.0);
		final RaidPlanner.Member healer = new RaidPlanner.Member(2L, RaidPlanner.Seat.HEALER, 0.0, 20_000.0, 800.0, 150.0, 1.0);
		final RaidPlanner.Member mage = new RaidPlanner.Member(3L, RaidPlanner.Seat.DAMAGE, 400.0, 20_000.0, 800.0, 0.0, 1.0).withMagicShare(1.0);
		final List<RaidPlanner.Member> team = List.of(tank, healer, mage);
		final RaidPlanner.Boss plain = new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5);
		final double base = RaidPlanner.fight(plain, team, params).killSeconds();
		// 25: magic damage against the side's M.Def (a side twice as hard to hurt with magic halves the mage's worth).
		final RaidPlanner.Boss warded = new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5, List.of(), 0.0, 0.5, 0.25);
		check("a caster's damage counts against the side's M.Def (magic factor 0.5: 100 + 200 a second, not 500)", Math.abs(RaidPlanner.fight(warded, team, params).killSeconds() - (base * 500.0 / 300.0)) < 1e-3);
		check("a raid boss (factor 1) is fought as before whatever the magic share", RaidPlanner.fight(plain, List.of(tank, healer, mage.withMagicShare(0.0)), params).killSeconds() == base);
		// 22: a group of guards that heal while they stand; the lead's heal the whole wave on its MP terms.
		final RaidPlanner.Boss group = new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5, List.of(new RaidPlanner.Strike(100.0, 1.0, false, 50_000.0)));
		final RaidPlanner.Boss healingGroup = new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5, List.of(new RaidPlanner.Strike(100.0, 1.0, false, 50_000.0, 0.0, 100.0)));
		final double unhealed = RaidPlanner.fight(group, team, params).killSeconds();
		check("minions that heal while they stand (no respawn) make the wave longer", RaidPlanner.fight(healingGroup, team, params).killSeconds() > unhealed);
		final RaidPlanner.Boss outhealed = new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5, List.of(new RaidPlanner.Strike(100.0, 1.0, false, 50_000.0, 0.0, 600.0)), 1e9, 1.0, 0.25);
		check("a heal that outpaces the team's damage: the wave never falls", RaidPlanner.fight(outhealed, team, params).winChance() == 0.0);
		final RaidPlanner.Strike leadHeal = new RaidPlanner.Strike(0.0, 0.0, false, 0.0, 0.0, 200.0);
		final double longTail = RaidPlanner.fight(new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5, List.of(leadHeal), 60.0, 1.0, 1.0), team, params).killSeconds();
		final double shortTail = RaidPlanner.fight(new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5, List.of(leadHeal), 60.0, 1.0, 0.1), team, params).killSeconds();
		check("a side's heal past its MP runs at its tail share (a smaller tail, a shorter wave)", (shortTail < longTail) && (Math.abs(longTail - (300_000.0 / 300.0)) < 1e-3));
		final ClanRules.GuardHeal sorcerers = ClanRules.guardHeal(2, 628.0 / 15.0, 98.0 / 15.0, 1574.0, 1.0);
		check("guard heals: 95 casts in 100, until half MP, then as fast as the regen brings a cast back", (Math.abs(sorcerers.healPerSecond() - (2 * 0.95 * 628.0 / 15.0)) < 1e-9) && (Math.abs(sorcerers.fullSeconds() - (787.0 / (0.95 * 98.0 / 15.0))) < 1e-9) && (Math.abs(sorcerers.tail() - (1.0 / (0.95 * 98.0 / 15.0))) < 1e-9));
		check("a guard with no heal heals nothing", ClanRules.guardHeal(3, 0.0, 0.0, 1000.0, 1.0) == null);
		// Review of f7edb6c8: a heal's cycle is the longer of its reuse and its cast (Creature.beginCast starts the reuse at the cast's start), at least 1 s.
		check("a cast cycle is its reuse when the reuse is longer (not reuse + cast)", ClanRules.castCycleSeconds(15_000.0, 2_000.0) == 15.0);
		check("a cast cycle is its cast time when the cast is longer", ClanRules.castCycleSeconds(1_000.0, 4_000.0) == 4.0);
		check("a cast cycle is at least the AI's 1 s think", ClanRules.castCycleSeconds(300.0, 500.0) == 1.0);
		// Review of f7edb6c8: wave HP and gates are made worth the strongest guard's modded P.Def (Gludio Guard 35072 4229 HP at 462.55 against the
		// Royal Knight 35066's 502.13, as their bodies read in the SiegeWaves run); a P.Def below 1 counts as 1.
		check("a guard's HP worth the strongest guard's P.Def", Math.abs(ClanRules.worthHp(4229.0, 462.55, 502.13) - ((4229.0 * 462.55) / 502.13)) < 1e-9);
		check("the strongest guard's own HP is worth itself", ClanRules.worthHp(4941.0, 502.13, 502.13) == 4941.0);
		check("a P.Def below 1 counts as 1", ClanRules.worthHp(1000.0, 0.0, 0.5) == 1000.0);
		// 26: a minion group's area skills fall on every member while it stands, not on the tank only.
		final RaidPlanner.Boss single = new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5, List.of(new RaidPlanner.Strike(100.0, 1.0, false, 50_000.0)));
		final RaidPlanner.Boss areaGroup = new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5, List.of(new RaidPlanner.Strike(100.0, 1.0, false, 50_000.0, 0.0, 0.0, 0.0, 0.0, 30_000.0)));
		final RaidPlanner.Team noArea = RaidPlanner.fight(single, team, params);
		final RaidPlanner.Team withArea = RaidPlanner.fight(areaGroup, team, params);
		check("a minion group's area skills hurt the others too", (noArea.othersSpent() == 0.0) && (withArea.othersSpent() > 0.0) && (withArea.killSeconds() == noArea.killSeconds()));
		// 28: the host's measured buffs reach the siege's waves (2.0's whole-team multiple when there are none).
		final RaidPlanner.Buffs doubled = (party, member) -> new RaidPlanner.BuffGain(2.0, 1.0, 1.0);
		final RaidPlanner.Terms measured = new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, Map.of(), 0.0, RaidPlanner.State.WHOLE, doubled);
		check("a siege on 4.0 fights its waves with the measured gains", Math.abs(RaidPlanner.fightWaves(List.of(plain), team, params, measured).killSeconds() - (base / 2.0)) < 1e-3);
		check("its whole time too", Math.abs(RaidPlanner.wholeSeconds(List.of(plain, plain), team, params, doubled) - base) < 1e-3);
		// 25/28: a clan as foes: its casters strike the members' M.Def, the attackers' magic is worth the foes' M.Def, the measured gains count.
		final RaidPlanner.Member caster = new RaidPlanner.Member(5L, RaidPlanner.Seat.DAMAGE, 70.0, 10_000.0, 500.0, 0.0, 1.0, 70.0, Double.POSITIVE_INFINITY, 0.0, 0.0, 1000.0).withMagicShare(1.0);
		final RaidPlanner.Member knight = new RaidPlanner.Member(6L, RaidPlanner.Seat.TANK, 70.0, 40_000.0, 1000.0, 0.0, 1.0, 70.0, Double.POSITIVE_INFINITY, 0.0, 0.0, 500.0);
		final RaidPlanner.Boss foes = ClanRules.asFoes(9, List.of(caster, knight), 1000.0, 500.0, params, 1.0, null);
		final RaidPlanner.Strike casterStrike = foes.strikes().get(0);
		check("a foe caster's damage is magic (against the members' M.Def), a fighter's physical", (casterStrike.power() == 0.0) && (Math.abs(casterStrike.magicPower() - (70.0 * 500.0 / params.hitScale())) < 1e-9) && (Math.abs(foes.pAtk() - (70.0 * 1000.0 / params.hitScale())) < 1e-9));
		check("the attackers' magic is worth the foes' M.Def against their P.Def", Math.abs(foes.magicFactor() - (((40_000.0 * 1000.0 / 1000.0) + (10_000.0 * 500.0 / 1000.0)) / ((40_000.0 * 500.0 / 500.0) + (10_000.0 * 1000.0 / 500.0)))) < 1e-9);
		final RaidPlanner.Boss buffedFoes = ClanRules.asFoes(9, List.of(caster, knight), 1000.0, 500.0, params, 1.0, (party, member) -> new RaidPlanner.BuffGain(2.0, 1.5, 1.0));
		check("a clan as foes takes its measured gains", (Math.abs(buffedFoes.pAtk() - (2.0 * foes.pAtk())) < 1e-9) && (Math.abs(buffedFoes.hp() - (1.5 * foes.hp())) < 1e-9));
		// 24: the defenders' fall chance is saved; a save from before it was kept reads as none.
		final ClanRules.SiegeSave save = new ClanRules.SiegeSave(1, 2, 3, 4L, "Gludio", 0, 0, 0, "Gludio", 0.9, 1.4, 0, 0.05, 1.0, 1.0, 0.0, 1.0, List.of(7L), List.of(9L), Map.of(), 0.3);
		final String line = ClanRules.encodeSieges(new ClanRules.SiegeBook(List.of(save), Map.of()));
		check("the defenders' fall chance is saved and read back", ClanRules.decodeSieges(line).assaults().get(0).defenderFall() == 0.3);
		final String noTank = line.substring(0, line.lastIndexOf('\t')) + "\n";
		final String old = noTank.substring(0, noTank.lastIndexOf('\t')) + "\n";
		check("a save from before the fall chance reads as none", (ClanRules.decodeSieges(old).assaults().size() == 1) && (ClanRules.decodeSieges(old).assaults().get(0).defenderFall() == 0.0));
		final ClanRules.SiegeSave tanked = new ClanRules.SiegeSave(1, 2, 3, 4L, "Gludio", 0, 0, 0, "Gludio", 0.9, 1.4, 0, 0.05, 1.0, 1.0, 0.0, 1.0, List.of(7L), List.of(9L), Map.of(), 0.3, 7L);
		check("the siege's tank is saved and read back; a save from before it reads as none", (ClanRules.decodeSieges(ClanRules.encodeSieges(new ClanRules.SiegeBook(List.of(tanked), Map.of()))).assaults().get(0).tankId() == 7L) && (ClanRules.decodeSieges(noTank).assaults().get(0).tankId() == 0L) && (ClanRules.decodeSieges(noTank).assaults().get(0).defenderFall() == 0.3));
	}

	static void testSiegeMana(RaidPlanner.Boss boss, List<RaidPlanner.Member> team, RaidPlanner.Params params)
	{
		// A member's MP (cold sim 4.0), off its window's phases: burst while its MP lasts (from the share it has), steady pace after, back in rests, at least
		// the respawn MP at the flag; no extra cut on top of the phases.
		final RaidPlanner.Mana mana = new RaidPlanner.Mana(new RaidPlanner.Phase(85.0, 10.0, 0.5), 1000.0, 0.15); // 850 MP in an 85 s burst: out at 15%
		check("a member's burst lasts as long as its MP share lets it", (Math.abs(mana.outAt() - 0.15) < 1e-12) && (Math.abs(mana.burstFrom(1.0) - 85.0) < 1e-9) && (Math.abs(mana.burstFrom(0.5) - 35.0) < 1e-9) && (mana.burstFrom(0.1) == 0.0) && (Math.abs(mana.lostSeconds(0.5) - 50.0) < 1e-9));
		check("its MP falls at the burst rate, then holds where it ran out", (Math.abs(mana.spent(1.0, 50.0) - 0.5) < 1e-12) && (Math.abs(mana.spent(0.5, 100.0) - 0.15) < 1e-12) && (mana.spent(0.1, 10.0) == 0.1));
		final RaidPlanner.Mana unmeasured = new RaidPlanner.Mana(RaidPlanner.Phase.flat(5.0), 1000.0, 0.15);
		check("a window whose MP never ran out runs out at the reserve; one that spends none never does", (Math.abs(unmeasured.burstFrom(1.0) - 170.0) < 1e-9) && (new RaidPlanner.Mana(RaidPlanner.Phase.flat(0.0), 1000.0, 0.15).burstFrom(0.0) == Double.POSITIVE_INFINITY));
		// The dealers fight in phases (their burst while their MP lasts from full, their steady pace after).
		final List<RaidPlanner.Member> phased = new ArrayList<>();
		final Map<Long, RaidPlanner.Mana> dealers = new HashMap<>();
		long dealerId = -1;
		long healerId = -1;
		for (RaidPlanner.Member m : team)
		{
			if (m.seat() == RaidPlanner.Seat.DAMAGE)
			{
				final RaidPlanner.Phase phase = new RaidPlanner.Phase(85.0, m.dps(), m.dps() * 0.3);
				phased.add(new RaidPlanner.Member(m.id(), m.seat(), m.dps(), m.hp(), m.pDef(), m.healPerSecond(), m.buff(), m.plainDps(), m.shotSeconds(), m.potionHps(), m.potionSeconds(), phase, phase));
				dealers.put(m.id(), mana);
				dealerId = m.id();
				continue;
			}
			if (m.seat() == RaidPlanner.Seat.HEALER)
			{
				healerId = m.id();
				dealers.put(m.id(), mana); // a healer's entry is not used: its MP is the heal time (healerMp)
			}
			phased.add(m);
		}
		final long halfId = dealerId;
		final RaidPlanner.Member cut = RaidPlanner.atMp(phased, new RaidPlanner.State(1.0, 1.0, 1.0, Map.of(dealerId, 0.5)), dealers).stream().filter(m -> m.id() == halfId).findFirst().get();
		check("a dealer at half MP bursts only until its MP is out (35 s of the 85), then fights at its steady pace", (Math.abs(cut.shotPhase().burstSeconds() - 35.0) < 1e-9) && (cut.shotPhase().steadyRate() == cut.plainPhase().steadyRate()));
		final double raid = RaidPlanner.fight(boss, phased, params).killSeconds();
		final RaidPlanner.Siege oneFromFull = RaidPlanner.fightWaves(List.of(boss), phased, params, new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, Map.of(), 0.0, RaidPlanner.State.WHOLE, null, dealers));
		check("a wave from full MP is fought as the raid planner fights it: no extra cut on the phases (" + Math.round(raid) + " s)", (raid > 85.0) && (Math.abs(oneFromFull.killSeconds() - raid) < 1e-6));
		// A wave started at half MP with no MP regen to rest on (sitting regen 0): fought slower than from full.
		final Map<Long, RaidPlanner.Recovery> noMpBack = new HashMap<>();
		final Map<Long, Double> halfMp = new HashMap<>();
		for (RaidPlanner.Member m : phased)
		{
			noMpBack.put(m.id(), new RaidPlanner.Recovery(1e9, 0.0, 1000.0, 1000.0));
			if (m.seat() == RaidPlanner.Seat.DAMAGE)
			{
				halfMp.put(m.id(), 0.5);
			}
		}
		final RaidPlanner.Siege fromFull = RaidPlanner.fightWaves(List.of(boss), phased, params, new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, noMpBack, 0.0, RaidPlanner.State.WHOLE, null, dealers));
		final RaidPlanner.Siege fromHalf = RaidPlanner.fightWaves(List.of(boss), phased, params, new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, noMpBack, 0.0, new RaidPlanner.State(1.0, 1.0, 1.0, halfMp), null, dealers));
		check("dealers that start a wave at half MP (none back in the rest) kill it slower than from full (" + Math.round(fromFull.killSeconds()) + " s, " + Math.round(fromHalf.killSeconds()) + " s)", fromHalf.killSeconds() > fromFull.killSeconds());
		check("the waves' whole time (the rests' budget) is MP-paced: the second wave from where the first left the MP", (RaidPlanner.wholeSeconds(List.of(boss, boss), phased, params, null, dealers) > RaidPlanner.wholeSeconds(List.of(boss, boss), phased, params, null)) && (Math.abs(RaidPlanner.wholeSeconds(List.of(boss), phased, params, null, dealers) - raid) < 1e-6));
		final RaidPlanner.State spent = RaidPlanner.after(RaidPlanner.State.WHOLE, new RaidPlanner.Team(team, 60.0, 2.0, 1.0, 0.0, 0.0), 60.0, 240.0, Map.of(dealerId, mana));
		check("a fight spends each followed member's MP at its burst rate", (Math.abs(spent.mpOf(dealerId) - 0.4) < 1e-12) && (spent.mpOf(healerId) == 1.0) && (Math.abs(spent.healerMp() - 0.75) < 1e-12));
		final Map<Long, RaidPlanner.Recovery> recovery = new HashMap<>();
		for (RaidPlanner.Member m : team)
		{
			recovery.put(m.id(), new RaidPlanner.Recovery(10.0, 5.0, 1000.0, 1000.0));
		}
		final RaidPlanner.Rested sat = RaidPlanner.rest(team, spent, recovery, 1e9);
		check("the team rests until a dealer's MP is back too (600 MP at 5 a second)", (Math.abs(sat.seconds() - 120.0) < 1e-6) && (sat.state().mpOf(dealerId) == 1.0));
		final RaidPlanner.Rested cutShort = RaidPlanner.rest(team, spent, recovery, 60.0);
		check("a rest cut short leaves the dealer's MP part way back", Math.abs(cutShort.state().mpOf(dealerId) - 0.7) < 1e-9);
		final RaidPlanner.Rested unknown = RaidPlanner.rest(team, spent, Map.of(-1L, new RaidPlanner.Recovery(10.0, 5.0, 1000.0, 1000.0)), 1e9);
		check("a dealer with no regen read stands up whole, as the others", (unknown.seconds() == 0.0) && (unknown.state().mpOf(dealerId) == 1.0));
		// Coming back from the flag with the respawn MP floor (Player.ini RespawnRestoreMP) on a dealer that fell dry.
		final RaidPlanner.Boss swarm = new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 30.0, false, 50_000.0)));
		final RaidPlanner.Mana thirsty = new RaidPlanner.Mana(new RaidPlanner.Phase(10.0, 100.0, 0.0), 1000.0, 0.15); // its whole MP in 10 s
		final List<RaidPlanner.Member> mostlySteady = new ArrayList<>(); // dealers that keep 90% of their pace once dry: the swarm is still taken
		for (RaidPlanner.Member m : team)
		{
			mostlySteady.add((m.seat() != RaidPlanner.Seat.DAMAGE) ? m : new RaidPlanner.Member(m.id(), m.seat(), m.dps(), m.hp(), m.pDef(), m.healPerSecond(), m.buff(), m.plainDps(), m.shotSeconds(), m.potionHps(), m.potionSeconds(), new RaidPlanner.Phase(85.0, m.dps(), m.dps() * 0.9), new RaidPlanner.Phase(85.0, m.dps(), m.dps() * 0.9)));
		}
		final RaidPlanner.Siege floor = RaidPlanner.fightWaves(List.of(swarm), mostlySteady, params, new RaidPlanner.Terms(0.0, 100, 0.0, List.of(), 0.65, 0.5, Map.of(), 0.0, RaidPlanner.State.WHOLE, null, Map.of(dealerId, thirsty)));
		final RaidPlanner.Siege noFloor = RaidPlanner.fightWaves(List.of(swarm), mostlySteady, params, new RaidPlanner.Terms(0.0, 100, 0.0, List.of(), 0.65, 0.0, Map.of(), 0.0, RaidPlanner.State.WHOLE, null, Map.of(dealerId, thirsty)));
		check("a dealer that rises at its flag has at least the respawn MP: it falls no more often than one that rises dry (" + floor.winChance() + ", " + floor.wipes() + " / " + noFloor.wipes() + ")", (floor.winChance() == 1.0) && (floor.wipes() <= noFloor.wipes()));
		// Rooted guards (siege_waves.tsv in_reach): a row's guards that land plain hits; all of them when the column is missing.
		final Map<Integer, ClanRules.SiegeProfile> reach = ClanRules.siegeProfiles(List.of("h", "1\tGludio\t-18113\t107972\t-2480\t1\t35080\t8\t0\t0\t0\t120\t0\t0\t0\t1200\t3", "1\tGludio\t-18113\t107972\t-2480\t1\t35081\t4\t0\t0\t0\t120\t0\t0\t0\t1200\t4", "1\tGludio\t-18113\t107972\t-2480\t2\t35082\t2\t0\t0\t0\t150", "1\tGludio\t-18113\t107972\t-2480\t3\t19210002\t1\t633000.0\t644.0\t518.0\t837\t0\t0\t0\t1200\t0"));
		final List<ClanRules.SiegeWave> rows = reach.get(1).waves();
		check("a siege profile reads how many of each kind reach the route, every guard without the column", (rows.get(0).hittingOf(35080) == 3) && (rows.get(0).hittingOf(35081) == 4) && (rows.get(0).guards().get(35080) == 8) && (rows.get(1).hittingOf(35082) == 2) && (rows.get(2).door() == 19210002) && (rows.get(0).hittingOf(1) == 0));
		// Rooted guards' skills (skill_reach): how many of a row's guards can cast each skill; every guard every skill without the column; none for "-".
		final Map<Integer, ClanRules.SiegeProfile> casts = ClanRules.siegeProfiles(List.of("h", "1\tGludio\t-18113\t107972\t-2480\t1\t35080\t8\t0\t0\t0\t120\t0\t0\t0\t1200\t3\t4026:5", "1\tGludio\t-18113\t107972\t-2480\t1\t35081\t4\t0\t0\t0\t120\t0\t0\t0\t1200\t4\t-", "1\tGludio\t-18113\t107972\t-2480\t2\t35080\t2\t0\t0\t0\t150\t0\t0\t0\t1200\t2", "1\tGludio\t-18113\t107972\t-2480\t3\t19210002\t1\t633000.0\t644.0\t518.0\t837\t0\t0\t0\t1200\t0\t-"));
		final List<ClanRules.SiegeWave> castRows = casts.get(1).waves();
		check("a siege profile reads how many of each kind cast each skill", (castRows.get(0).castingOf(35080, 4026) == 5) && (castRows.get(0).castingOf(35080, 4027) == 0) && (castRows.get(0).castingOf(35081, 4027) == 0) && (castRows.get(1).castingOf(35080, 4026) == 2) && (castRows.get(2).door() == 19210002));
		// skill_melee: how many cast each skill in melee; none without the column.
		final List<ClanRules.SiegeWave> meleeRows = ClanRules.siegeProfiles(List.of("h", "1\tGludio\t-18113\t107972\t-2480\t1\t35080\t8\t0\t0\t0\t120\t0\t0\t0\t1200\t3\t4026:2\t4026:9")).get(1).waves();
		check("a siege profile reads how many cast each skill in melee (at most the row's guards), none without the column", (meleeRows.get(0).meleeCastingOf(35080, 4026) == 8) && (meleeRows.get(0).castingOf(35080, 4026) == 2) && (castRows.get(0).meleeCastingOf(35080, 4026) == 0));
	}

	static void testSiegeReviewFixes(RaidPlanner.Boss boss, List<RaidPlanner.Member> team, RaidPlanner.Params params)
	{
		// A member with no regen never gets back what it lacks: the rest runs to the budget and its share stays, the others still recover.
		final Map<Long, RaidPlanner.Recovery> recovery = new HashMap<>();
		for (RaidPlanner.Member m : team)
		{
			recovery.put(m.id(), new RaidPlanner.Recovery((m.seat() == RaidPlanner.Seat.TANK) ? 0.0 : 10.0, 5.0, 1000.0, 1000.0));
		}
		final RaidPlanner.Rested stuck = RaidPlanner.rest(team, new RaidPlanner.State(0.5, 0.5, 1.0), recovery, 120.0);
		check("a tank with no regen is not whole at once: the rest is cut by the budget and its HP stays", (stuck.seconds() == 120.0) && (stuck.state().tankHp() == 0.5) && (stuck.state().othersHp() == 1.0));
		final Map<Long, RaidPlanner.Recovery> missing = new HashMap<>(recovery);
		missing.remove(team.get(0).id());
		missing.put(-1L, new RaidPlanner.Recovery(10.0, 5.0, 1000.0, 1000.0)); // not empty: bodies are known, the tank's is not
		final RaidPlanner.Rested unread = RaidPlanner.rest(team, new RaidPlanner.State(0.5, 1.0, 1.0), missing, 60.0);
		check("a member missing from the regen is unknown: it stands up whole and holds nobody's rest up", (unread.seconds() == 0.0) && (unread.state().tankHp() == 1.0));
		final Map<Long, RaidPlanner.Recovery> oneMissing = new HashMap<>(recovery);
		oneMissing.remove(team.get(team.size() - 1).id());
		final RaidPlanner.Rested others = RaidPlanner.rest(team, new RaidPlanner.State(1.0, 0.5, 1.0), oneMissing, 1e9);
		check("one member without a regen record does not stop the others resting", (others.seconds() == 50.0) && (others.state().othersHp() == 1.0));
		// A tank with no HP left lasts nothing, even when nothing hits it (was 0 / 0 = NaN).
		final RaidPlanner.Boss gate = new RaidPlanner.Boss(1, 600_000.0, 0.0, 0.1);
		final RaidPlanner.Team dead = RaidPlanner.fight(gate, RaidPlanner.withState(team, new RaidPlanner.State(0.0, 1.0, 1.0)), params);
		check("a tank at 0 HP has ratio 0 and no win chance", (dead.ratio() == 0.0) && (dead.winChance() == 0.0));
		final RaidPlanner.Terms startDead = new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, recovery, 0.0, new RaidPlanner.State(0.0, 1.0, 1.0)); // the tank has no regen: it cannot rest back up
		final RaidPlanner.Siege lostAtGate = RaidPlanner.fightWaves(List.of(gate), team, params, startDead);
		check("a siege that starts with a dead tank is lost, not NaN", (lostAtGate.winChance() == 0.0) && !Double.isNaN(lostAtGate.ratio()));
		// An infinite paper time comes home at the siege's end, not at an overflowed time.
		check("an infinite paper time is clamped to the siege time left", ClanRules.siegeEndAt(1_000L, 7_200_000L, Double.POSITIVE_INFINITY, 180_000L) == 7_201_000L);
		check("a NaN paper time is the siege time left", ClanRules.siegeEndAt(1_000L, 7_200_000L, Double.NaN, 180_000L) == 7_201_000L);
		check("a short paper time plus the engraving", ClanRules.siegeEndAt(1_000L, 7_200_000L, 600.0, 180_000L) == 781_000L);
		// A lost siege pays no guard experience, whatever its paper chance (as a lost raid); a win pays every wave.
		check("a lost siege pays no waves' experience", ClanRules.expWaves(false, 5) == 0);
		check("a won siege pays every wave's experience", ClanRules.expWaves(true, 5) == 5);
	}

	static void testSiegeRests(RaidPlanner.Boss boss, List<RaidPlanner.Member> team, RaidPlanner.Params params, RaidPlanner.Boss swarm)
	{
		// Magic is counted against M.Def.
		final RaidPlanner.Boss mage = new RaidPlanner.Boss(1, 400_000.0, 0.0, 0.5, List.of(new RaidPlanner.Strike(0.0, 4.0, true, 0.0, 0.0, 0.0, 1500.0)));
		final List<RaidPlanner.Member> warded = new ArrayList<>();
		for (RaidPlanner.Member m : team)
		{
			warded.add(m.withMDef(m.pDef() * 3.0));
		}
		check("a guard's magic hurts less a team with more M.Def", RaidPlanner.fight(mage, warded, params).ratio() > RaidPlanner.fight(mage, team, params).ratio());
		check("a member with no M.Def given takes magic on its P.Def", new RaidPlanner.Member(1, RaidPlanner.Seat.TANK, 1.0, 1.0, 700.0, 0.0, 1.0).mDef() == 700.0);
		// The defending clan's healers heal its side: it takes longer to kill.
		final RaidPlanner.Boss healed = new RaidPlanner.Boss(1, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(0.0, 0.0, false, 0.0, 0.0, 200.0)), params.healSeconds());
		check("a side that heals takes longer to kill", RaidPlanner.fight(healed, team, params).killSeconds() > RaidPlanner.fight(boss, team, params).killSeconds());
		// Rests: the slowest member decides, cut by the time left.
		final Map<Long, RaidPlanner.Recovery> recovery = new HashMap<>();
		for (RaidPlanner.Member m : team)
		{
			recovery.put(m.id(), new RaidPlanner.Recovery(10.0, 5.0, 1000.0, 1000.0));
		}
		final RaidPlanner.Rested full = RaidPlanner.rest(team, new RaidPlanner.State(0.5, 1.0, 1.0), recovery, 1e9);
		check("a tank at half HP sits until it is whole (500 HP at 10 a second)", (Math.abs(full.seconds() - 50.0) < 1e-6) && (full.state().tankHp() == 1.0));
		final RaidPlanner.Rested cut = RaidPlanner.rest(team, new RaidPlanner.State(0.5, 1.0, 0.0), recovery, 20.0);
		check("a rest cut short leaves the team hurt (20 s: 200 HP and 100 MP back)", (cut.seconds() == 20.0) && (Math.abs(cut.state().tankHp() - 0.7) < 1e-9) && (Math.abs(cut.state().healerMp() - 0.1) < 1e-9));
		check("with no bodies to read the team stands up whole at once", RaidPlanner.rest(team, new RaidPlanner.State(0.1, 0.1, 0.1), Map.of(), 1e9).equals(new RaidPlanner.Rested(0.0, RaidPlanner.State.WHOLE)));
		final RaidPlanner.Terms resting = new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, recovery, 0.0, RaidPlanner.State.WHOLE);
		final RaidPlanner.Siege rested = RaidPlanner.fightWaves(List.of(boss, boss), team, params, resting);
		final RaidPlanner.Siege whole = RaidPlanner.fightWaves(List.of(boss, boss), team, params, -1.0, 2);
		check("between waves the team rests, and the rest counts in the siege's time", (rested.restSeconds() > 0.0) && (Math.abs(rested.killSeconds() - whole.killSeconds()) < 1e-6) && (rested.seconds() > whole.seconds()));
		final RaidPlanner.Boss hitter = new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 3.1, false))); // the tank holds, losing HP
		final RaidPlanner.Siege hitWhole = RaidPlanner.fightWaves(List.of(hitter, hitter), team, params, -1.0, 2);
		final RaidPlanner.Siege hurried = RaidPlanner.fightWaves(List.of(hitter, hitter), team, RaidPlanner.withTimes(params, params.healSeconds(), hitWhole.killSeconds() * 1.0001), resting);
		final RaidPlanner.Siege calm = RaidPlanner.fightWaves(List.of(hitter, hitter), team, RaidPlanner.withTimes(params, params.healSeconds(), 1e9), resting);
		check("with no time to rest the next wave starts hurt", (hurried.restSeconds() < 1.0) && (hurried.ratio() < calm.ratio()) && (calm.restSeconds() > 0.0));
		final RaidPlanner.Team second = RaidPlanner.fight(boss, team, params);
		// Comebacks: a buff round before the first wave and after each wipe, the wait at the flag and the walk back.
		final RaidPlanner.Terms comeback = new RaidPlanner.Terms(1.0, 100, 2.0, List.of(3.0), 0.65, 0.0, Map.of(), 0.0, RaidPlanner.State.WHOLE);
		final RaidPlanner.Siege fell = RaidPlanner.fightWaves(List.of(swarm), team, params, comeback);
		check("each wipe costs a buff round, the wait at the flag and the walk back", (fell.wipes() >= 1) && (Math.abs(fell.buffSeconds() - (2.0 * (1 + fell.wipes()))) < 1e-6) && (Math.abs(fell.restSeconds() - ((1.0 + 3.0) * fell.wipes())) < 1e-6) && (fell.winChance() == 1.0));
		check("and a siege that cannot fit them in its time is lost", RaidPlanner.fightWaves(List.of(swarm), team, RaidPlanner.withTimes(params, params.healSeconds(), fell.seconds() - 1.0), comeback).winChance() == 0.0);
		check("a siege that wins took every wave", (rested.wavesCleared() == 2) && (RaidPlanner.fightWaves(List.of(boss, new RaidPlanner.Boss(2, 1e12, 2400.0, 0.5)), team, params, -1.0, 2).wavesCleared() == 1));
		// A clash winner goes on from where the clash left it: hurt, and its time counted.
		final RaidPlanner.Terms afterClash = new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, Map.of(), 300.0, new RaidPlanner.State(0.3, 0.5, 0.2));
		final RaidPlanner.Siege clashed = RaidPlanner.fightWaves(List.of(boss), team, params, afterClash);
		check("a clash's time counts in the siege's", Math.abs(clashed.killSeconds() - (300.0 + second.killSeconds())) < 1e-6);
		final RaidPlanner.Terms hurtNoRest = new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, recovery, 0.0, new RaidPlanner.State(0.3, 0.5, 0.2));
		final RaidPlanner.Team hitOnce = RaidPlanner.fight(hitter, team, params);
		check("a team that cannot rest after a clash fights the waves hurt", RaidPlanner.fightWaves(List.of(hitter), team, RaidPlanner.withTimes(params, params.healSeconds(), hitOnce.killSeconds() * 1.0001), hurtNoRest).ratio() < hitOnce.ratio());
		final List<RaidPlanner.Member> lost = new ArrayList<>(team.subList(0, team.size() - 2));
		check("a clash winner that lost members is slower on the waves", RaidPlanner.fightWaves(List.of(boss), lost, params, -1.0, 2).killSeconds() > second.killSeconds());
		final RaidPlanner.State after = RaidPlanner.after(RaidPlanner.State.WHOLE, new RaidPlanner.Team(team, 100.0, 2.0, 1.0, 0.4, 0.1), 60.0, 240.0);
		check("a fight leaves the HP it took and the healers' MP its healing used", (Math.abs(after.tankHp() - 0.6) < 1e-9) && (Math.abs(after.othersHp() - 0.9) < 1e-9) && (Math.abs(after.healerMp() - 0.75) < 1e-9));
		// A siege under way and the paper chances survive a restart.
		final Map<Long, long[]> exp = new HashMap<>();
		exp.put(7L, new long[] { 1000L, 10L, 300L, 3L });
		final ClanRules.SiegeSave save = new ClanRules.SiegeSave(1, 268_435_457, 0, 123_456_789L, "Gludio", -18113, 107972, -2480, "Gludio", 0.9, 1.4, 2, 0.05, 240.0, 900.0, 0.0, 300.0, List.of(7L, 8L), List.of(9L), exp);
		final ClanRules.SiegeBook back = ClanRules.decodeSieges(ClanRules.encodeSieges(new ClanRules.SiegeBook(List.of(save), Map.of((1L << 32) | 5L, 0.85))) + "assault\tbroken\n");
		final ClanRules.SiegeSave read = back.assaults().isEmpty() ? null : back.assaults().get(0);
		check("a siege under way is saved and read back (a broken line is skipped)", (back.assaults().size() == 1) && (read.castleId() == 1) && (read.clanId() == 268_435_457) && (read.endAt() == 123_456_789L) && read.town().equals("Gludio") && (read.z() == -2480) && (read.wipes() == 2) && (read.restSeconds() == 300.0) && read.members().equals(List.of(7L, 8L)) && read.defenders().equals(List.of(9L)) && (read.exp().get(7L)[2] == 300L));
		check("the paper chances are saved and read back", Double.valueOf(0.85).equals(back.strength().get((1L << 32) | 5L)));
	}

	static void testColdFishing()
	{
		// One fish of each level and group: 20 s to the first bite with a 10 s start, a 30 s fight (45 s a cast).
		final ColdFishing.Table table = (level, group) -> List.of(new ColdFishing.Fish(6400 + level, 10, 30));
		check("Fishing Expertise follows the skill tree (1 at level 1, 14 at 40, 27 at 79 and up)", (ColdFishing.expertise(1) == 1) && (ColdFishing.expertise(40) == 14) && (ColdFishing.expertise(80) == 27));
		final long h = 3_600_000L;
		check("fishing: game night (the first real hour of every four from midnight) catches nothing with the bots' lure", (ColdFishing.dayMs(0L, h, 0L) == 0L) && (ColdFishing.dayMs(h, 3 * h, 0L) == (3 * h)) && (ColdFishing.dayMs(h / 2, h, 0L) == (h / 2)) && (ColdFishing.dayMs(0L, 8 * h, 0L) == (6 * h)) && (ColdFishing.dayMs((4 * h) - 60_000L, 2 * h, 0L) == h) && (ColdFishing.dayMs(-(h / 2), h, 0L) == (h / 2)));
		final ColdFishing.Trip hour = ColdFishing.trip(40, 3_600_000L, 1000, table, new Random(1));
		check("an hour of fishing is 80 casts of 45 s (" + hour.casts() + "), the last ending past the hour, and lands about three in four that are not a monster (" + hour.catches() + ")", (hour.casts() == 80) && (hour.ms() >= 3_600_000L) && (hour.catches() > 40) && (hour.catches() < 70));
		final ColdFishing.Trip few = ColdFishing.trip(40, 3_600_000L, 5, table, new Random(1));
		check("it stops when the lures run out", few.casts() == 5);
		check("the fish caught are those of its expertise level and the next ones (14 +/- 1 at level 40)", hour.caught().keySet().stream().allMatch(id -> (id >= 6413) && (id <= 6415)));
	}

	static void testRaidStats()
	{
		final RaidStats stats = new RaidStats(20);
		for (int i = 0; i < 20; i++)
		{
			stats.record(25001, "Greyclaw Kutus", 23, 0.8, false, 6, 300.0, 1.2);
		}
		final RaidStats.Line deadly = stats.line(25001);
		check("it counts the fights, wins and the wins expected", (deadly.attempts() == 20) && (deadly.wins() == 0) && (Math.abs(deadly.expectedWins() - 16.0) < 1e-9));
		check("20 losses at an 80% chance is an outlier, deadlier than modeled", (deadly.z() < -RaidStats.OUTLIER_Z) && (deadly.flag() != null) && deadly.flag().startsWith("Deadlier"));
		check("it raises one alert for it", stats.takeAlerts().size() == 1);
		stats.record(25001, "Greyclaw Kutus", 23, 0.8, false, 6, 300.0, 1.2);
		check("and does not repeat the alert while it stays an outlier", stats.takeAlerts().isEmpty());
		final RaidStats fair = new RaidStats(20);
		for (int i = 0; i < 20; i++)
		{
			fair.record(25002, "Fair", 30, 0.8, i % 5 != 0, 7, 400.0, 1.0); // 16 wins in 20, as predicted
		}
		check("results as predicted are not flagged", (fair.line(25002).flag() == null) && fair.takeAlerts().isEmpty());
		final RaidStats few = new RaidStats(20);
		for (int i = 0; i < 4; i++)
		{
			few.record(25003, "Few", 30, 0.8, false, 7, 400.0, 1.0);
		}
		check("a few fights are not enough to call an outlier", few.line(25003).flag() == null);
		final RaidStats easy = new RaidStats(20);
		for (int i = 0; i < 20; i++)
		{
			easy.record(25004, "Easy", 30, 0.3, true, 7, 400.0, 1.0);
		}
		check("wins where the model said they would lose is an easier boss than modeled", (easy.line(25004).flag() != null) && easy.line(25004).flag().startsWith("Easier"));
		check("only the latest fights count: the window slides", (stats.line(25001).recentAttempts() == 20) && (stats.line(25001).attempts() == 21));
		check("the most out of line boss comes first", stats.lines().get(0).id() == 25001);
		final RaidStats copy = new RaidStats(20);
		copy.decode(stats.encode());
		check("the figures read back from their text", (copy.line(25001) != null) && (copy.line(25001).attempts() == 21) && (copy.line(25001).recentAttempts() == 20) && (copy.line(25001).flag() != null) && "Greyclaw Kutus".equals(copy.line(25001).name()));
		check("a boss that was already an outlier before a restart does not alert again", copy.takeAlerts().isEmpty() && copy.line(25001).flag() != null);
		copy.decode("junk\n25009|Bad|x");
		check("garbage reads as nothing", copy.lines().isEmpty());
		check("the JSON lists the bosses and their flags", stats.toJson().contains("\"id\":25001") && stats.toJson().contains("\"flag\":\"Deadlier"));
	}

	static void testColdHeroes()
	{
		final LivingGear.Items items = HERO_PIECES::get;
		check("a sword and shield class takes the Infinity Blade", ColdHeroes.pick(new LivingGear.Fit("HEAVY", Set.of("SWORD", "BLUNT"), false, true, 1), items) == 6611);
		check("a two-handed sword class takes the Cleaver", ColdHeroes.pick(new LivingGear.Fit("HEAVY", Set.of("SWORD"), false, false, 2), items) == 6612);
		check("a blunt one-hander takes the Axe, a mage with a rod the Rod, a mage with a staff the Scepter", (ColdHeroes.pick(new LivingGear.Fit("LIGHT", Set.of("BLUNT"), false, true, 1), items) == 6613) && (ColdHeroes.pick(new LivingGear.Fit("MAGIC", Set.of("BLUNT"), true, true, 1), items) == 6614) && (ColdHeroes.pick(new LivingGear.Fit("MAGIC", Set.of("BLUNT"), true, false, 2), items) == 6616));
		check("dagger, bow, spear, dual fists and dual swords take their own", (ColdHeroes.pick(new LivingGear.Fit("LIGHT", Set.of("DAGGER"), false, false, 1), items) == 6617) && (ColdHeroes.pick(new LivingGear.Fit("LIGHT", Set.of("BOW"), false, false, 2), items) == 6619) && (ColdHeroes.pick(new LivingGear.Fit("HEAVY", Set.of("POLE"), false, false, 2), items) == 6621) && (ColdHeroes.pick(new LivingGear.Fit("LIGHT", Set.of("DUALFIST"), false, false, 2), items) == 6618) && (ColdHeroes.pick(new LivingGear.Fit("LIGHT", Set.of("DUAL"), false, false, 2), items) == 6620));
		check("a class none of them fits takes none", ColdHeroes.pick(new LivingGear.Fit("HEAVY", Set.of("RAPIER"), false, false, 1), items) == 0);
		final LivingGear.Fit knight = new LivingGear.Fit("HEAVY", Set.of("SWORD"), false, true, 1);
		final Map<LivingGear.Slot, Integer> gear = new java.util.EnumMap<>(LivingGear.Slot.class);
		gear.put(LivingGear.Slot.WEAPON, 50);
		gear.put(LivingGear.Slot.SHIELD, 53);
		final List<Integer> removed = new ArrayList<>();
		check("a hero puts the weapon on and the old one comes off", (ColdHeroes.wear(gear, knight, items, removed) != null) && (gear.get(LivingGear.Slot.WEAPON) == 6611) && removed.equals(List.of(50)) && (gear.get(LivingGear.Slot.SHIELD) == 53));
		check("it does not take a second one", ColdHeroes.wear(gear, knight, items, new ArrayList<>()) == null);
		check("a better shop weapon does not replace it", LivingGear.target(gear, HERO_PIECES.get(52), knight, 80, items) == null);
		final Map<LivingGear.Slot, Integer> plain = new java.util.EnumMap<>(LivingGear.Slot.class);
		plain.put(LivingGear.Slot.WEAPON, 50);
		check("without it a better weapon is still taken", LivingGear.target(plain, HERO_PIECES.get(52), knight, 80, items) == LivingGear.Slot.WEAPON);
		final Map<LivingGear.Slot, Integer> great = new java.util.EnumMap<>(LivingGear.Slot.class);
		great.put(LivingGear.Slot.WEAPON, 6612);
		great.put(LivingGear.Slot.SHIELD, 53);
		check("when the period ends the weapon goes and nothing else", ColdHeroes.strip(gear) && !gear.containsKey(LivingGear.Slot.WEAPON) && (gear.get(LivingGear.Slot.SHIELD) == 53) && !ColdHeroes.strip(gear) && ColdHeroes.strip(great));
		final ColdLife.GearShop shop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return items;
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return knight;
			}

			@Override
			public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
			{
				return List.of();
			}

			@Override
			public boolean wearable(int itemId)
			{
				return true;
			}

			@Override
			public int tierStep()
			{
				return 10;
			}
		};
		final ColdBot hero = bot(80, "Z", 0L, 0L, 0L, 0);
		hero.setGear("weapon:50,shield:53");
		check("an unclaimed hero changes nothing yet", (ColdHeroes.sync(hero, ColdHeroes.UNCLAIMED, shop) == null) && "weapon:50,shield:53".equals(hero.getGear()));
		final String took = ColdHeroes.sync(hero, ColdHeroes.HERO, shop);
		check("a claimed hero wears the weapon and keeps the old one in its bag to sell", (took != null) && took.contains("Infinity Blade") && "weapon:6611,shield:53".equals(hero.getGear()) && (hero.getItems().held().getOrDefault(50, 0L) == 1L));
		check("the weapon's grade raises its gear tier", hero.getGearTier() == LivingGear.tierFor(5, 10));
		check("no second weapon on the next pass", ColdHeroes.sync(hero, ColdHeroes.HERO, shop) == null);
		check("a bot that is no hero any more loses it", (ColdHeroes.sync(hero, ColdHeroes.NONE, shop) != null) && "shield:53".equals(hero.getGear()) && (ColdHeroes.sync(hero, ColdHeroes.NONE, shop) == null));
		final Random dice = new Random(3);
		final long due = ColdHeroes.nextShout(1000L, 120_000L, dice);
		check("the shared beat: the first call only sets it, then one speaker per beat", !ColdHeroes.shoutDue(1000L, 120_000L, new Random(5)) && !ColdHeroes.shoutDue(1500L, 120_000L, new Random(5)) && ColdHeroes.shoutDue(1000L + 200_000L, 120_000L, new Random(5)) && !ColdHeroes.shoutDue(1000L + 200_001L, 120_000L, new Random(5)));
		check("a shout comes 0.6 to 1.4 gaps on, with a line", (due >= (1000L + 72_000L)) && (due <= (1000L + 168_000L)) && !ColdHeroes.shoutLine(dice).isBlank());
	}

	static void testHotOlympiad()
	{
		check("a sign-up takes the pick when it has the points, a class match only below 5 points, none below 3", (ColdOlympiad.matchKind(9, true) == ColdOlympiad.MatchKind.CLASSED) && (ColdOlympiad.matchKind(9, false) == ColdOlympiad.MatchKind.NON_CLASSED) && (ColdOlympiad.matchKind(4, false) == ColdOlympiad.MatchKind.CLASSED) && (ColdOlympiad.matchKind(2, true) == ColdOlympiad.MatchKind.NONE));
		check("a hot bot signs up only as a free noble hunting on its main class, alive, not already signed up", HotOlympiad.maySignUp(true, false, true, true, false, false, false, false) && !HotOlympiad.maySignUp(false, false, true, true, false, false, false, false) && !HotOlympiad.maySignUp(true, true, true, true, false, false, false, false) && !HotOlympiad.maySignUp(true, false, false, true, false, false, false, false) && !HotOlympiad.maySignUp(true, false, true, false, false, false, false, false) && !HotOlympiad.maySignUp(true, false, true, true, true, false, false, false));
		check("a hot bot in a party, on a player's autopilot, or kept cold by the model (raid, siege, clan quest) does not sign up", !HotOlympiad.maySignUp(true, false, true, true, false, true, false, false) && !HotOlympiad.maySignUp(true, false, true, true, false, false, true, false) && !HotOlympiad.maySignUp(true, false, true, true, false, false, false, true));
		check("a queued bot leaves the queue when dead, at 80% of its bag, or when its wait is over, and otherwise holds", (HotOlympiad.queueAction(true, 10, 100, 0L) == HotOlympiad.QueueAction.LEAVE) && (HotOlympiad.queueAction(false, 80, 100, 0L) == HotOlympiad.QueueAction.LEAVE) && (HotOlympiad.queueAction(false, 79, 100, 0L) == HotOlympiad.QueueAction.HOLD) && (HotOlympiad.queueAction(false, 10, 100, HotOlympiad.MAX_QUEUE_MS) == HotOlympiad.QueueAction.LEAVE) && (HotOlympiad.queueAction(false, 10, 100, 1L) == HotOlympiad.QueueAction.HOLD));
		check("a bot stays hot in a game until the cap and while queued within the wait, and not once idle", HotOlympiad.holdsHot(HotOlympiad.Stage.IN_GAME, 0L, HotOlympiad.MAX_GAME_MS - 1L) && !HotOlympiad.holdsHot(HotOlympiad.Stage.IN_GAME, 0L, HotOlympiad.MAX_GAME_MS) && HotOlympiad.holdsHot(HotOlympiad.Stage.QUEUED, 1L, 0L) && !HotOlympiad.holdsHot(HotOlympiad.Stage.QUEUED, HotOlympiad.MAX_QUEUE_MS, 0L) && !HotOlympiad.holdsHot(HotOlympiad.Stage.IDLE, 0L, 0L));
		check("cooling is refused in a game until the cap, takes a queued bot off the queue first, and goes on otherwise", (HotOlympiad.coolAction(HotOlympiad.Stage.IN_GAME, 0L) == HotOlympiad.CoolAction.REFUSE) && (HotOlympiad.coolAction(HotOlympiad.Stage.IN_GAME, HotOlympiad.MAX_GAME_MS) == HotOlympiad.CoolAction.COOL) && (HotOlympiad.coolAction(HotOlympiad.Stage.QUEUED, 0L) == HotOlympiad.CoolAction.UNREGISTER_FIRST) && (HotOlympiad.coolAction(HotOlympiad.Stage.IDLE, 0L) == HotOlympiad.CoolAction.COOL));
		check("a character out of the world is in the game's teleport for 2 minutes, then gone", HotOlympiad.teleportGrace(119_999L) && !HotOlympiad.teleportGrace(HotOlympiad.TELEPORT_GRACE_MS));
		final ColdBot winner = bot(80, "zone", 1000L, 0L, 0L, 0);
		final long took = HotOlympiad.takeTokens(winner, 13722, 3L) + HotOlympiad.takeTokens(winner, 13722, 0L);
		final ColdBot staged = bot(80, "zone", 1000L, 0L, 0L, 100);
		staged.setY(200);
		staged.setZ(-300);
		staged.setSimHp(55.0);
		staged.setSimMp(66.0);
		final HotOlympiad.Place place = HotOlympiad.Place.of(staged);
		staged.setLevel(81);
		staged.setAdena(5000L);
		staged.setX(-114000);
		staged.setSimHp(-1.0);
		staged.setSimMp(1.0);
		place.restore(staged);
		check("after a shutdown capture in a game the row keeps its place and last known health, and the level and adena captured stay", (staged.getX() == 100) && (staged.getY() == 200) && (staged.getZ() == -300) && (staged.getSimHp() == 55.0) && (staged.getSimMp() == 66.0) && (staged.getLevel() == 81) && (staged.getAdena() == 5000L));
		check("the winner's tokens the live character holds go into the row's bag, none when it holds none", (took == 3L) && (winner.getItems().carried().getOrDefault(13722, 0L) == 3L));
	}

	static void testColdOlympiad()
	{
		check("a match moves the smaller points over 3 (class) or 5, capped", (ColdOlympiad.pointDiff(18, 30, true, 10) == 6) && (ColdOlympiad.pointDiff(18, 30, false, 10) == 3) && (ColdOlympiad.pointDiff(90, 60, true, 10) == 10) && (ColdOlympiad.pointDiff(2, 50, false, 10) == 0));
		final ColdOlympiad.Duelist strong = new ColdOlympiad.Duelist(200.0, 4000.0, 0.0);
		final ColdOlympiad.Duelist weak = new ColdOlympiad.Duelist(100.0, 4000.0, 0.0);
		check("twice as fast a killer wins four times in five", Math.abs(ColdOlympiad.winChance(strong, weak) - 0.8) < 1e-9);
		check("equal duelists are even", Math.abs(ColdOlympiad.winChance(weak, weak) - 0.5) < 1e-9);
		// The 4.0 duel: both bots' measured numbers on a reference boss, fought both ways as a siege clash.
		{
			final RaidPlanner.Params d = RaidPlanner.Params.defaults();
			final RaidPlanner.Params duel = new RaidPlanner.Params(1, 1, d.minWinChance(), d.hitScale(), d.burst(), d.buffCap(), d.healSeconds(), 360.0, d.skillSeconds(), d.clanWeight());
			final RaidPlanner.Member hard = new RaidPlanner.Member(1, RaidPlanner.Seat.DAMAGE, 3000.0, 1500.0, 800.0, 0.0, 1.0);
			final RaidPlanner.Member soft = new RaidPlanner.Member(2, RaidPlanner.Seat.DAMAGE, 1200.0, 1500.0, 800.0, 0.0, 1.0);
			int hardWins = 0;
			int evenWins = 0;
			final Random dice = new Random(5);
			for (int i = 0; i < 400; i++)
			{
				hardWins += (ColdOlympiad.duel(hard, soft, 800.0, 600.0, duel, dice) > 0) ? 1 : 0;
				evenWins += (ColdOlympiad.duel(hard, new RaidPlanner.Member(3, RaidPlanner.Seat.DAMAGE, 3000.0, 1500.0, 800.0, 0.0, 1.0), 800.0, 600.0, duel, dice) > 0) ? 1 : 0;
			}
			check("on 4.0 the harder hitter wins most duels (" + hardWins + "/400)", hardWins > 320);
			check("on 4.0 equal duelists are about even (" + evenWins + "/400)", (evenWins > 150) && (evenWins < 250));
			final RaidPlanner.Member healer = new RaidPlanner.Member(6, RaidPlanner.Seat.HEALER, 3000.0, 1500.0, 800.0, 200.0, 1.0);
			int healerWins = 0;
			for (int i = 0; i < 400; i++)
			{
				healerWins += (ColdOlympiad.duel(healer, hard, 800.0, 600.0, duel, dice) > 0) ? 1 : 0;
			}
			check("its own heal keeps a duelist up: a healer that hits as hard wins most (" + healerWins + "/400)", healerWins > 220);
			final RaidPlanner.Member idle = new RaidPlanner.Member(4, RaidPlanner.Seat.DAMAGE, 0.0, 4000.0, 800.0, 0.0, 1.0);
			check("two duelists that cannot kill each other in the time draw", ColdOlympiad.duel(idle, new RaidPlanner.Member(5, RaidPlanner.Seat.DAMAGE, 0.0, 4000.0, 800.0, 0.0, 1.0), 800.0, 600.0, duel, dice) == 0);
		}
		final ColdOlympiad.Duelist healer = new ColdOlympiad.Duelist(20.0, 4000.0, 150.0);
		check("one that outheals the other's damage never loses to it", ColdOlympiad.winChance(healer, weak) == 1.0);
		check("neither killing the other in the time: equal damage is a draw, more damage wins", (ColdOlympiad.outcome(new ColdOlympiad.Duelist(5.0, 4000.0, 0.0), new ColdOlympiad.Duelist(5.0, 4000.0, 0.0), 360.0, new java.util.Random(1)) == 0) && (ColdOlympiad.outcome(new ColdOlympiad.Duelist(8.0, 4000.0, 0.0), new ColdOlympiad.Duelist(5.0, 4000.0, 0.0), 360.0, new java.util.Random(1)) == 1));
		check("two healers who outheal each other: the one dealing more damage wins", ColdOlympiad.outcome(new ColdOlympiad.Duelist(30.0, 4000.0, 50.0), new ColdOlympiad.Duelist(20.0, 4000.0, 40.0), 360.0, new java.util.Random(1)) == 1);
		check("only one able to kill in the time wins", ColdOlympiad.outcome(new ColdOlympiad.Duelist(5.0, 4000.0, 0.0), new ColdOlympiad.Duelist(100.0, 4000.0, 0.0), 360.0, new java.util.Random(1)) == -1);
		check("a draw costs each its own points over 5, capped", (ColdOlympiad.drawLoss(18, 10) == 3) && (ColdOlympiad.drawLoss(80, 10) == 10) && (ColdOlympiad.drawLoss(4, 10) == 0));
		boolean interestInRange = true;
		for (long id = 1L; id <= 500L; id++)
		{
			final double i = ColdOlympiad.interest(id);
			interestInRange &= (i >= 0.1) && (i <= 0.4) && (i == ColdOlympiad.interest(id));
		}
		check("a bot's sign-up chance is stable, 0.1 to 0.4", interestInRange);
		final List<ColdOlympiad.Entrant> entrants = new ArrayList<>();
		for (long id = 1L; id <= 40L; id++)
		{
			entrants.add(new ColdOlympiad.Entrant(id, (int) (88 + (id % 4)), (id == 1L) ? 2 : (id == 2L) ? 4 : 18));
		}
		final List<ColdOlympiad.Pairing> pairs = ColdOlympiad.pair(entrants, new java.util.Random(7));
		final Set<Long> seen = new HashSet<>();
		boolean rules = !pairs.isEmpty();
		for (ColdOlympiad.Pairing pair : pairs)
		{
			rules &= seen.add(pair.a().botId()) && seen.add(pair.b().botId());
			rules &= !pair.classed() || (pair.a().classId() == pair.b().classId());
			rules &= pair.classed() ? ((pair.a().points() >= 3) && (pair.b().points() >= 3)) : ((pair.a().points() >= 5) && (pair.b().points() >= 5));
		}
		check("pairs: each bot once, class matches within a class, the stock minimum points", rules && !seen.contains(1L) && (seen.size() >= 32));
	}

	/** FPC-353: raid gear goes to the member it fits and is put on, the old piece into the bag. */
	static void testRaidGear() throws Exception
	{
		final ColdLife.Context context = storageContext(20, null);
		final ColdBot wearsShort = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		wearsShort.setGear("weapon:10,chest:22");
		final ColdBot wearsLong = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		wearsLong.setId(2);
		wearsLong.setGear("weapon:11,chest:22");
		check("a better raid piece has a gain", ColdLife.wearGain(wearsShort, 11, context) > 0);
		check("the piece it already wears has none", ColdLife.wearGain(wearsLong, 11, context) == 0);
		check("a grade above its level has none", ColdLife.wearGain(wearsShort, 13, context) == 0);

		// The even split gave the Long Sword to the member who wears one: it moves to the one who gains from it.
		final List<List<RaidLoot.Drop>> loot = new ArrayList<>();
		loot.add(new ArrayList<>(List.of(new RaidLoot.Drop(11, 1L), new RaidLoot.Drop(DropYield.ADENA, 500L))));
		loot.add(new ArrayList<>(List.of(new RaidLoot.Drop(50, 1L))));
		ColdLife.fitRaidGear(loot, List.of(wearsLong, wearsShort), context);
		check("the piece goes to the member who can use it", loot.get(1).stream().anyMatch(d -> d.itemId() == 11) && loot.get(0).stream().noneMatch(d -> d.itemId() == 11));
		check("adena stays where it was", loot.get(0).stream().anyMatch(d -> d.itemId() == DropYield.ADENA));

		// It puts the piece on and keeps the old one in its bag to sell or keep.
		final List<DecisionLog.Event> log = new ArrayList<>();
		check("it puts the raid piece on", ColdLife.wearRaidPiece(wearsShort, 11, context, log) && "weapon:11,chest:22".equals(wearsShort.getGear()));
		check("the old piece goes into its bag", wearsShort.getItems().held().getOrDefault(10, 0L) == 1L);
		check("the log says so", log.stream().anyMatch(e -> e.text().startsWith("Took Long Sword") && e.text().endsWith("from the raid and put it on")));
		check("a piece it would not wear is left for the trader", !ColdLife.wearRaidPiece(wearsLong, 13, context, new ArrayList<>()) && "weapon:11,chest:22".equals(wearsLong.getGear()));
	}

	/** Owner item 19: the raid points go to the party drawn by its share of the damage (the expected last hitter). */
	static void testRaidLastHit()
	{
		final double[] dps = new double[18];
		for (int i = 0; i < 18; i++)
		{
			dps[i] = (i < 9) ? 1.0 : 3.0;
		}
		final double[] shares = RaidPlanner.partyShares(dps);
		check("each party's share of the damage", (shares.length == 2) && (Math.abs(shares[0] - 0.25) < 1e-9) && (Math.abs(shares[1] - 0.75) < 1e-9));
		check("the last hit is drawn by the shares", (RaidPlanner.lastHitParty(shares, 0.0) == 0) && (RaidPlanner.lastHitParty(shares, 0.2499) == 0) && (RaidPlanner.lastHitParty(shares, 0.25) == 1) && (RaidPlanner.lastHitParty(shares, 0.9999) == 1));
		check("one party always lands it", (RaidPlanner.lastHitParty(RaidPlanner.partyShares(new double[] { 5, 1, 0 }), 0.99) == 0));
		final double[] none = RaidPlanner.partyShares(new double[10]);
		check("with no damage, by members (9 and 1)", (Math.abs(none[0] - 0.9) < 1e-9) && (Math.abs(none[1] - 0.1) < 1e-9));
		final Random dice = new Random(4);
		int second = 0;
		for (int i = 0; i < 4000; i++)
		{
			second += RaidPlanner.lastHitParty(shares, dice.nextDouble());
		}
		check("and over many raids the second party lands about three in four", Math.abs((second / 4000.0) - 0.75) < 0.03);
	}

	/** Slots by class level, the dye a role picks, the +5 cap, and the Symbol Maker errand with a class change. */
	static void testBotHennas() throws Exception
	{
		check("a base class holds no symbol, the first class two, later classes three", (BotHennas.slots(0) == 0) && (BotHennas.slots(1) == 2) && (BotHennas.slots(2) == 3) && (BotHennas.slots(3) == 3));
		// STR, CON, DEX, INT, MEN, WIT
		final BotHennas.Dye strCon = dye(1, 1000L, 1, -1, 0, 0, 0, 0);
		final BotHennas.Dye strDex = dye(2, 1000L, 1, 0, -3, 0, 0, 0);
		final BotHennas.Dye intMen = dye(3, 1000L, 0, 0, 0, 1, -1, 0);
		final BotHennas.Dye conStr = dye(4, 1000L, -3, 2, 0, 0, 0, 0);
		final BotHennas.Dye intBig = dye(5, 5000L, 0, 0, 0, 3, -1, 0);
		final List<BotHennas.Dye> all = List.of(strCon, strDex, intMen, conStr, intBig);
		check("a fighter takes the dye that adds the most power", BotHennas.pick(GearRules.Role.HEAVY, List.of(), all, 2, 10_000L, BASE).get(0).id() == 1);
		check("a mage takes the INT dye, the dearer one that adds more when it can pay", (BotHennas.pick(GearRules.Role.MAGE, List.of(), all, 2, 10_000L, BASE).get(0).id() == 5) && (BotHennas.pick(GearRules.Role.MAGE, List.of(), all, 2, 2000L, BASE).get(0).id() == 3));
		check("no dye that adds less than the minimum is drawn", BotHennas.pick(GearRules.Role.HEAVY, List.of(), List.of(strDex, conStr), 2, 10_000L, BASE).isEmpty());
		check("it fills only the free slots and never past its budget", (BotHennas.pick(GearRules.Role.HEAVY, List.of(strCon), List.of(strCon), 2, 10_000L, BASE).size() == 1) && BotHennas.pick(GearRules.Role.HEAVY, List.of(), all, 2, 999L, BASE).isEmpty());
		check("a stat's gain stops at +5", BotHennas.total(List.of(intBig, intBig), BASE)[3] == 5);
		check("the +5 cap is on the sum, whatever the slot order", (BotHennas.total(List.of(dye(6, 1L, 0, 0, 0, 4, 0, 0), dye(7, 1L, 0, 0, 0, 4, 0, 0), dye(8, 1L, 0, 0, 0, -3, 0, 0)), BASE)[3] == 5) && (BotHennas.total(List.of(dye(8, 1L, 0, 0, 0, -3, 0, 0), dye(6, 1L, 0, 0, 0, 4, 0, 0), dye(7, 1L, 0, 0, 0, 4, 0, 0)), BASE)[3] == 5));
		// Owner decision R11: no stat is reduced to 0 (base + dyes >= 1): the total is floored and a dye that would do it is not drawn.
		final int[] low = {40, 40, 40, 40, 5, 40};
		final BotHennas.Dye menBig = dye(9, 1000L, 0, 0, 0, 3, -5, 0);
		check("a dye may not reduce a stat to zero, a bot does not draw it and the total is floored at base 1", !BotHennas.fits(List.of(), menBig, low) && BotHennas.fits(List.of(), dye(10, 1000L, 0, 0, 0, 3, -3, 0), low) && !BotHennas.fits(List.of(dye(10, 1000L, 0, 0, 0, 3, -3, 0)), dye(11, 1000L, 0, 0, 0, 0, -2, 0), low) && (BotHennas.total(List.of(menBig), low)[4] == -4) && (BotHennas.total(List.of(menBig, menBig), low)[4] == -4) && BotHennas.pick(GearRules.Role.MAGE, List.of(), List.of(menBig), 2, 10_000L, low).isEmpty());
		check("a dye is described by its stats", "STR+1 CON-1".equals(BotHennas.describe(strCon)) && "1,3".equals(BotHennas.encode(List.of(strCon, intMen))));

		// The errand: a knight (class 19, first class) in a Symbol Maker town draws one dye; its second class cannot keep it.
		final Map<Integer, BotHennas.Dye> byId = new HashMap<>();
		all.forEach(d -> byId.put(d.id(), d));
		final BotHennas.Book book = new BotHennas.Book()
		{
			@Override
			public List<BotHennas.Dye> allowed(int classId)
			{
				return (classId == 19) ? List.of(strCon) : List.of(conStr);
			}

			@Override
			public int tier(int classId)
			{
				return (classId == 19) ? 1 : 2;
			}

			@Override
			public BotHennas.Dye dye(int dyeId)
			{
				return byId.get(dyeId);
			}

			@Override
			public boolean symbolMaker(String town)
			{
				return "Alpha".equals(town);
			}

			@Override
			public int[] base(int classId)
			{
				return BASE;
			}
		};
		final ColdLife.Context base = context(0);
		final ColdLife.Context life = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), base.gear(), base.combat(), null, null, null, Integer.MAX_VALUE, null, book);
		final ColdBot knight = bot(25, "Near Woods", 500_000L, 0L, 2L, 5000);
		knight.setClassId(19);
		final List<DecisionLog.Event> events = new ArrayList<>();
		LivingTravelTest.runUntil(knight, 0L, life, events, b -> ColdLife.TO_ZONE.equals(b.getActivity()) || ColdLife.HUNTING.equals(b.getActivity()) && !events.isEmpty() && "Alpha".equals(b.getTown()));
		check("a knight in town fills both slots and the log says where and for how much", "1,1".equals(knight.getHennas()) && (events.stream().filter(e -> e.text().equals("Got the dye STR+1 CON-1 at Alpha's symbol maker for 1,000 adena")).count() == 2));
		// A second class that cannot keep the dye takes it off and pays the cancel fee (50 each), then finds nothing worth drawing.
		knight.setClassId(20);
		knight.setPotions(0L);
		knight.setActivity(ColdLife.HUNTING);
		knight.setZone("Near Woods");
		knight.setLeg(null);
		final long purse = knight.getAdena();
		final List<DecisionLog.Event> again = new ArrayList<>();
		LivingTravelTest.runUntil(knight, 10_000_000L, life, again, b -> again.stream().anyMatch(e -> e.text().startsWith("Moving on")) || again.stream().anyMatch(e -> e.text().startsWith("Heading back")));
		check("a new class takes off the dye it can not keep", knight.getHennas().isEmpty() && again.stream().anyMatch(e -> e.text().equals("Its new class can not keep the dye STR+1 CON-1: the symbol came off")) && (knight.getAdena() < purse));
		check("a bot without hennas in the context draws nothing", base.hennas() == null);
	}

	static void testFishRewards() throws Exception
	{
		// The data as the files have it: a green fish opens into 6 oil (27.6) or a gem (16.56); oil exchanges 1 to 1; Expand Inventory 1 costs 4000 proofs at level 10.
		final String skills = "<list><skill id=\"2190\" levels=\"2\"><table name=\"#itemConsumeId\">6411 6412</table><effects><effect name=\"RestorationRandom\"><items>"
			+ "<value level=\"1\"><item chance=\"27.6\"><item id=\"6908\" count=\"6\"/></item><item chance=\"16.56\"><item id=\"6913\" count=\"1\"/></item></value>"
			+ "<value level=\"2\"><item chance=\"30\"><item id=\"6908\" count=\"6\"/></item></value></items></effect></effects></skill></list>";
		final String sell = "<list><item><ingredient count=\"1\" id=\"6908\"/><production count=\"1\" id=\"7609\"/></item><item><ingredient count=\"1\" id=\"6913\"/><production count=\"10\" id=\"7609\"/></item>"
			+ "<item><ingredient count=\"150\" id=\"8356\"/><ingredient count=\"15000\" id=\"57\"/><production count=\"1\" id=\"6924\"/></item></list>";
		final Map<Integer, List<FishRewards.Group>> opens = FishRewards.parseOpens(new java.io.ByteArrayInputStream(skills.getBytes()));
		final Map<Integer, Long> proofs = FishRewards.parseExchange(new java.io.ByteArrayInputStream(sell.getBytes()));
		check("the fish openings and the guild's one for one exchanges are read (a recipe that costs adena is not an exchange)", (opens.get(6411).size() == 2) && (opens.get(6412).get(0).chance() == 30.0) && (proofs.size() == 2) && (proofs.get(6913) == 10L));
		final Map<Integer, List<FishRewards.Step>> steps = Map.of(FishRewards.INVENTORY_SKILL, List.of(new FishRewards.Step(1372, 1, 10, 4000L), new FishRewards.Step(1372, 2, 20, 8000L)));
		final FishRewards.Data data = new FishRewards.Data(opens, proofs, steps);
		final Map<Integer, Integer> known = new java.util.TreeMap<>();
		final FishRewards.Step first = FishRewards.target(data, known, 12);
		check("a proof is worth the slots of the expansion it saves for (6 slots at 100000 over 4000 proofs: 150 adena)", (first.level() == 1) && (FishRewards.proofValue(first) == 150L) && (FishRewards.target(data, known, 9) == null));
		check("the exchange rule: oil (1 proof, sells for 25) goes to the guild at 150 a proof, and is sold when the proof is worth 20", FishRewards.exchanges(1, 25, 150) && !FishRewards.exchanges(1, 25, 20) && !FishRewards.exchanges(0, 0, 150));
		final java.util.function.IntToLongFunction price = id -> (id == 6411) ? 69L : (id == 6908) ? 25L : (id == 6913) ? 120L : 0L;
		check("a fish is opened when its oil and gems are worth more, as proofs, than the fish sold (not at a proof worth 2)", FishRewards.opens(data, 6411, price, 150L) && !FishRewards.opens(data, 6411, price, 2L));
		final FishRewards.Data chest = new FishRewards.Data(Map.of(6492, List.of(new FishRewards.Group(50.0, Map.of(7609, 8L)))), Map.of(), Map.of());
		check("a treasure chest that gives proofs is opened when the proofs are worth more than the chest sold", FishRewards.opens(chest, 6492, id -> 153L, 150L) && !FishRewards.opens(chest, 6492, id -> 153L, 0L));
		final Map<Integer, Long> held = new java.util.TreeMap<>(Map.of(6411, 4000L, 6908, 10L));
		final FishRewards.Bag bag = new FishRewards.Bag()
		{
			@Override
			public long held(int id)
			{
				return held.getOrDefault(id, 0L);
			}
			
			@Override
			public void take(int id, long n)
			{
				held.merge(id, -n, Long::sum);
			}
			
			@Override
			public void give(int id, long n)
			{
				held.merge(id, n, Long::sum);
			}
		};
		final FishRewards.Result done = FishRewards.visit(data, bag, price, known, 12, true, List.of(6411, 6908), new Random(3));
		check("a visit opens the fish, exchanges what they gave and learns Expand Inventory 1 when the proofs reach 4000 (" + done + ")", (done.opened().get(6411) == 4000L) && (done.proofs() > 4000L) && (known.get(1372) == 1) && (done.learned().size() == 1) && (held.get(7609) >= 0L) && (FishRewards.slots(known, 1372) == 6));
		final Map<Integer, Integer> none = new java.util.TreeMap<>();
		final Map<Integer, Long> small = new java.util.TreeMap<>(Map.of(6908, 10L));
		final FishRewards.Result sold = FishRewards.visit(data, new FishRewards.Bag()
		{
			@Override
			public long held(int id)
			{
				return small.getOrDefault(id, 0L);
			}
			
			@Override
			public void take(int id, long n)
			{
				small.merge(id, -n, Long::sum);
			}
			
			@Override
			public void give(int id, long n)
			{
				small.merge(id, n, Long::sum);
			}
		}, price, none, 12, false, List.of(6908), new Random(3));
		check("a bot whose bag is not crowded and holds no proofs only sells its oil", !sold.any() && (small.get(6908) == 10L) && none.isEmpty());
	}

	/** Bots augment their weapon: the decision rule, the stones kept, the fee bought from stock, the saved augmentation. */
	static void testBotAugmentation() throws Exception
	{
		// The server's rules as a stand-in: ids 100 (C) and 101 (S) can be augmented, 102 is a shadow weapon; Life Stones 8723 to 8762 need 46 to 76.
		final int[] needs = {46, 49, 52, 55, 58, 61, 64, 67, 70, 76};
		final Augments.Rules rules = new Augments.Rules()
		{
			@Override
			public boolean augmentable(int weaponId)
			{
				return (weaponId == 100) || (weaponId == 101);
			}

			@Override
			public int stoneLevel(int itemId)
			{
				return ((itemId >= 8723) && (itemId <= 8762)) ? needs[(itemId - 8723) % 10] : 0;
			}

			@Override
			public int minStoneLevel(int weaponId)
			{
				return (weaponId == 101) ? 76 : 0; // the S weapon takes the level 76 stone only
			}

			@Override
			public int gemstoneId(int weaponId)
			{
				return (weaponId == 101) ? 2131 : 2130;
			}

			@Override
			public int gemstones(int weaponId)
			{
				return (weaponId == 101) ? 25 : 20;
			}

			@Override
			public int roll(int stoneId, int weaponId)
			{
				return (stoneId * 7) + weaponId;
			}

			@Override
			public double[] bonus(int augmentId)
			{
				return new double[]
				{
					10.0,
					0.0,
					2.0,
					0.0
				};
			}

			@Override
			public String effect(int augmentId)
			{
				return "pAtk +10.0";
			}
		};
		check("the best usable Life Stone is the highest id its level can use", Augments.usableStone(Map.of(8723, 1L, 8733, 1L, 8762, 1L), 60, 100, rules) == 8733);
		check("no stone it can use gives none", (Augments.usableStone(Map.of(8762, 1L), 60, 100, rules) == 0) && (Augments.usableStone(Map.of(8733, 0L), 60, 100, rules) == 0));
		// Owner decision R12: the stone must fit the weapon's grade.
		check("life stone level by weapon grade: C and below any, B 52, A 61, S 76", (Augments.minStonePlayerLevel("NONE") == 0) && (Augments.minStonePlayerLevel("D") == 0) && (Augments.minStonePlayerLevel("C") == 0) && (Augments.minStonePlayerLevel("B") == 52) && (Augments.minStonePlayerLevel("A") == 61) && (Augments.minStonePlayerLevel("S") == 76));
		check("an S weapon takes only the level 76 stone, never a lower one", (Augments.usableStone(Map.of(8723, 1L, 8733, 1L), 80, 101, rules) == 0) && (Augments.usableStone(Map.of(8723, 1L, 8762, 1L), 80, 101, rules) == 8762) && (Augments.plan(101, false, Map.of(8723, 1L), 80, rules) == null));
		check("a weapon of its grade with a far grade is kept, one a grade behind or about to be replaced is not", Augments.keeps(2, 2, 46, 52, 5, false) && !Augments.keeps(1, 2, 46, 52, 5, false) && !Augments.keeps(2, 2, 50, 52, 5, false) && !Augments.keeps(2, 2, 46, 52, 5, true) && Augments.keeps(5, 5, 80, 0, 5, false));
		check("it plans the stone and the fee, none for a weapon that cannot be augmented or already is", (Augments.plan(100, false, Map.of(8723, 1L), 46, rules).equals(new Augments.Plan(8723, 2130, 20))) && (Augments.plan(102, false, Map.of(8723, 1L), 46, rules) == null) && (Augments.plan(100, true, Map.of(8723, 1L), 46, rules) == null) && (Augments.plan(100, false, Map.of(), 46, rules) == null));
		check("it keeps one stone and the fee's gemstones (no more), nothing for a weapon that cannot take them or has one", Augments.keep(100, false, Map.of(8723, 3L, 8762, 1L, 2130, 27L), 46, rules, 50L, 0L).equals(Map.of(8723, 1L, 2130, 20L)) && Augments.keep(102, false, Map.of(8723, 1L), 46, rules, 50L, 9999L).isEmpty() && Augments.keep(100, true, Map.of(8723, 1L), 46, rules, 50L, 9999L).isEmpty());
		check("a plan it cannot pay the fee for keeps nothing", Augments.keep(100, false, Map.of(8723, 1L, 2130, 5L), 46, rules, 50L, 700L).isEmpty() && Augments.keep(100, false, Map.of(8723, 1L), 46, rules, 0L, 9999L).isEmpty() && Augments.keep(100, false, Map.of(2130, 20L), 46, rules, 50L, 9999L).isEmpty());
		check("the augmentation counts for the weapon it was made on only", (Augments.bonus(100, 100, 5, rules)[0] == 10.0) && (Augments.bonus(101, 100, 5, rules)[0] == 0.0) && (Augments.bonus(100, 100, 0, rules)[0] == 0.0));

		// The errand, with the town trader's gemstones in stock.
		final ColdLife.Context base = storageContext(10, null);
		final ColdLife.Storage plain = base.storage();
		final Map<Integer, Long> stock = new HashMap<>();
		final LivingGear.Items items = id -> (id == 100) ? new LivingGear.Piece(100, "C Sword", LivingGear.Kind.WEAPON, 2, "SWORD", false, false, false, 100, 50, 0, 0, 5000L) : (id == 101) ? new LivingGear.Piece(101, "S Sword", LivingGear.Kind.WEAPON, 5, "SWORD", false, false, false, 300, 90, 0, 0, 50_000L) : (id == 102) ? new LivingGear.Piece(102, "Shadow Item: C Sword", LivingGear.Kind.WEAPON, 2, "SWORD", false, false, false, 100, 50, 0, 0, 0L) : PIECES.get(id);
		final ColdLife.GearShop shop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return items;
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return WARRIOR;
			}

			@Override
			public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
			{
				return List.of();
			}

			@Override
			public boolean wearable(int itemId)
			{
				return true;
			}

			@Override
			public int tierStep()
			{
				return 10;
			}

			@Override
			public Augments.Rules augments()
			{
				return rules;
			}
		};
		final ColdLife.Storage storage = new ColdLife.Storage()
		{
			@Override
			public BotItems.Catalog catalog()
			{
				return plain.catalog();
			}

			@Override
			public int carryLimit(ColdBot bot)
			{
				return 50;
			}

			@Override
			public int warehouseLimit(ColdBot bot)
			{
				return 50;
			}

			@Override
			public String name(int itemId)
			{
				return (itemId == 8723) ? "Life Stone: level 46" : (itemId == 8762) ? "Top-Grade Life Stone: level 76" : plain.name(itemId);
			}

			@Override
			public int futureGearLevels()
			{
				return 5;
			}

			@Override
			public long stocked(String town, int itemId)
			{
				return stock.getOrDefault(itemId, 0L);
			}

			@Override
			public long usedPrice(int itemId)
			{
				return 50L;
			}

			@Override
			public boolean buyUsed(ColdBot bot, String town, int itemId, long price)
			{
				if (stock.getOrDefault(itemId, 0L) <= 0L)
				{
					return false;
				}
				stock.merge(itemId, -1L, Long::sum);
				return true;
			}
		};
		final ColdLife.Context context = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), shop, base.combat(), null, storage);
		final ZoneCatalog.Point spot = new ZoneCatalog.Point(0, 0, 0);
		final ZoneCatalog.Town smithy = new ZoneCatalog.Town("Alpha", spot, spot, spot, Map.of(), Map.of(), Map.of(), List.of(), null, null, null, spot);
		final ZoneCatalog.Town noSmith = new ZoneCatalog.Town("Alpha", spot, spot, spot, Map.of(), Map.of());

		// It holds the stone and the whole fee: augmented at once, and both are used up.
		final ColdBot rich = bot(46, "Near Woods", 100_000L, 10L, 2L, 5000);
		rich.setGear("weapon:100,chest:20");
		rich.getItems().takeIn(8723, 1L);
		rich.getItems().takeIn(2130, 20L);
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.augmentWeapon(rich, noSmith, context, log);
		check("a town without a Blacksmith augments nothing", (rich.getAugId() == 0) && log.isEmpty());
		ColdLife.augmentWeapon(rich, smithy, context, log);
		check("a bot with the stone and the fee augments its weapon", (rich.getAugWeapon() == 100) && (rich.getAugId() == (8723 * 7) + 100) && rich.getItems().held().isEmpty());
		check("and says so with the stone and the effect", log.stream().anyMatch(e -> e.text().equals("Augmented C Sword with a Life Stone of level 46: pAtk +10.0")));
		ColdLife.augmentWeapon(rich, smithy, context, log);
		check("one augment, no re-roll", rich.getAugId() == (8723 * 7) + 100);

		// The augmentation is saved with the bot, and goes with the weapon.
		final ColdBot reloaded = bot(46, "Near Woods", 0L, 10L, 2L, 5000);
		reloaded.setStatsJson(rich.getStatsJson());
		check("the augmentation survives a save and load (and so a hand-off)", (reloaded.getAugWeapon() == 100) && (reloaded.getAugId() == rich.getAugId()));
		reloaded.setGear("weapon:100,chest:22");
		check("the same weapon keeps it", reloaded.getAugId() != 0);
		reloaded.setGear("weapon:101,chest:22");
		check("another weapon leaves it behind", (reloaded.getAugWeapon() == 0) && (reloaded.getAugId() == 0));

		// Missing gemstones come from the trader's stock and are paid for; with none in stock it waits.
		final ColdBot buyer = bot(46, "Near Woods", 100_000L, 10L, 2L, 5000);
		buyer.setGear("weapon:100,chest:20");
		buyer.getItems().takeIn(8723, 1L);
		buyer.getItems().takeIn(2130, 5L);
		final List<DecisionLog.Event> buyLog = new ArrayList<>();
		ColdLife.augmentWeapon(buyer, smithy, context, buyLog);
		check("no gemstones in stock: it waits and keeps its stone", (buyer.getAugId() == 0) && (buyer.getItems().held().getOrDefault(8723, 0L) == 1L) && (buyer.getAdena() == 100_000L));
		check("what it holds is kept, not sold", ColdLife.keep(buyer, context).equals(Map.of(8723, 1L, 2130, 5L)));
		// One planned augment keeps exactly that many stones and gems; the rest is sold. No plan keeps none.
		final ColdBot planned = bot(46, "Near Woods", 100_000L, 10L, 2L, 5000);
		planned.setGear("weapon:100,chest:20");
		planned.getItems().takeIn(8723, 4L);
		planned.getItems().takeIn(8733, 2L);
		planned.getItems().takeIn(2130, 27L);
		check("one planned augment keeps one stone and the fee's 20 gemstones, the rest is sold", ColdLife.keep(planned, context).equals(Map.of(8733, 1L, 2130, 20L)));
		final ColdBot unplanned = bot(46, "Near Woods", 100_000L, 10L, 2L, 5000);
		unplanned.setGear("weapon:100,chest:20");
		unplanned.getItems().takeIn(2130, 27L);
		unplanned.getItems().takeIn(8762, 3L);
		check("no usable stone, no plan: it keeps none of the gemstones or stones", ColdLife.keep(unplanned, context).isEmpty());
		stock.put(2130, 30L);
		ColdLife.augmentWeapon(buyer, smithy, context, buyLog);
		check("it buys the 15 gemstones it lacks (50 each) and augments", (buyer.getAugWeapon() == 100) && (buyer.getAdena() == (100_000L - 750L)) && (stock.get(2130) == 15L) && buyer.getItems().held().isEmpty());

		// A bot that cannot pay for the missing gemstones does not buy them.
		final ColdBot poor = bot(46, "Near Woods", 400L, 10L, 2L, 5000);
		poor.setGear("weapon:100,chest:20");
		poor.getItems().takeIn(8723, 1L);
		ColdLife.augmentWeapon(poor, smithy, context, new ArrayList<>());
		check("without the adena for the fee it buys nothing", (poor.getAugId() == 0) && (poor.getAdena() == 400L) && (stock.get(2130) == 15L));

		// A weapon about to be replaced (the next grade opens in 2 levels) is not augmented; a shadow weapon never is.
		final ColdBot soon = bot(50, "Near Woods", 100_000L, 10L, 2L, 5000);
		soon.setGear("weapon:100,chest:20");
		soon.getItems().takeIn(8723, 1L);
		soon.getItems().takeIn(2130, 20L);
		ColdLife.augmentWeapon(soon, smithy, context, new ArrayList<>());
		check("a weapon it is about to outgrow is left alone", soon.getAugId() == 0);
		final ColdBot shadow = bot(46, "Near Woods", 100_000L, 10L, 2L, 5000);
		shadow.setGear("weapon:102,chest:20");
		shadow.getItems().takeIn(8723, 1L);
		shadow.getItems().takeIn(2130, 20L);
		ColdLife.augmentWeapon(shadow, smithy, context, new ArrayList<>());
		check("a shadow weapon is never augmented, and its stone is not kept", (shadow.getAugId() == 0) && !ColdLife.keep(shadow, context).containsKey(8723));

		// A stone above its level goes to the trader like other loot; a top weapon at the top grade is kept for good.
		final ColdBot low = bot(46, "Near Woods", 100_000L, 10L, 2L, 5000);
		low.setGear("weapon:100,chest:20");
		low.getItems().takeIn(8762, 1L);
		check("a stone its level cannot use is not kept", !ColdLife.keep(low, context).containsKey(8762));
		final ColdBot top = bot(80, "Near Woods", 100_000L, 10L, 2L, 5000);
		top.setGear("weapon:101,chest:20");
		top.getItems().takeIn(8762, 1L);
		top.getItems().takeIn(2131, 25L);
		ColdLife.augmentWeapon(top, smithy, context, new ArrayList<>());
		check("an S weapon takes the S fee in C gemstones", (top.getAugWeapon() == 101) && top.getItems().held().isEmpty());
	}

	/** The Seven Signs rules as the server reads them (SignsPriest, DungeonGatekeeper, SevenSigns), a bot's Dusk registration, and the zone choice and trip that follow. */
	static void testSevenSigns() throws Exception
	{
		final SevenSignsRules.State competition = signs(SevenSignsRules.PERIOD_COMPETITION, 0, 0, 0);
		check("joining Dusk: a member of the first class change in the competition period", SevenSignsRules.mayJoinDusk(competition, 1, false, false));
		check("not with a base class (SignsPriest case 4)", !SevenSignsRules.mayJoinDusk(competition, 0, false, false));
		check("not before or after the competition", !SevenSignsRules.mayJoinDusk(signs(SevenSignsRules.PERIOD_COMP_RECRUITING, 0, 0, 0), 1, false, false) && !SevenSignsRules.mayJoinDusk(signs(SevenSignsRules.PERIOD_COMP_RESULTS, 0, 0, 0), 1, false, false) && !SevenSignsRules.mayJoinDusk(signs(SevenSignsRules.PERIOD_SEAL_VALIDATION, 0, 0, 0), 1, false, false));
		check("not twice", !SevenSignsRules.mayJoinDusk(competition, 1, true, false));
		check("a clan with a castle may not (AltCastleForDusk) unless the setting is off", !SevenSignsRules.mayJoinDusk(competition, 1, false, true) && SevenSignsRules.mayJoinDusk(new SevenSignsRules.State(1, 3, 0, 0, 0, false, false, false), 1, false, true));
		// Living bots' sides (user decisions): a castle in the clan or its alliance means Dawn, else Dusk; the stock join and fee rules hold.
		check("a castle in its clan or its alliance takes Dawn, none Dusk", (SevenSignsRules.sideFor(SevenSignsRules.CLAN_CASTLE) == SevenSignsRules.CABAL_DAWN) && (SevenSignsRules.sideFor(SevenSignsRules.ALLY_CASTLE) == SevenSignsRules.CABAL_DAWN) && (SevenSignsRules.sideFor(SevenSignsRules.NO_CASTLE) == SevenSignsRules.CABAL_DUSK));
		check("Dawn takes a first class change and a castle clan; Dusk refuses its own clan's castle (SignsPriest case 4)", SevenSignsRules.mayJoin(competition, SevenSignsRules.CABAL_DAWN, 1, false, true) && !SevenSignsRules.mayJoin(competition, SevenSignsRules.CABAL_DUSK, 1, false, true) && !SevenSignsRules.mayJoin(competition, SevenSignsRules.CABAL_DAWN, 0, false, false));
		check("the Dawn fee: from the second class change, unless its own clan holds a castle (50,000 by default)", (SevenSignsRules.dawnFee(competition, 2, false) == 50000L) && (SevenSignsRules.dawnFee(competition, 1, false) == 0L) && (SevenSignsRules.dawnFee(competition, 2, true) == 0L));

		final int dusk = SevenSignsRules.CABAL_DUSK;
		final int dawn = SevenSignsRules.CABAL_DAWN;
		final String cata = SevenSignsRules.CATACOMB;
		final String necro = SevenSignsRules.NECROPOLIS;
		check("before the validation a member may enter both, a stranger neither", SevenSignsRules.mayBeIn(competition, cata, dusk) && SevenSignsRules.mayBeIn(competition, necro, dusk) && !SevenSignsRules.mayBeIn(competition, cata, 0) && SevenSignsRules.mayBeIn(signs(0, 0, 0, 0), necro, dusk));
		check("an ordinary zone is always open", SevenSignsRules.mayBeIn(competition, null, 0));
		check("the results period keeps only the winning side", SevenSignsRules.mayBeIn(signs(2, dusk, 0, 0), cata, dusk) && !SevenSignsRules.mayBeIn(signs(2, dawn, 0, 0), cata, dusk));
		check("validation: the winner enters the dungeon of a seal it owns (Gnosis for a Catacomb, Avarice for a Necropolis), not the other", SevenSignsRules.mayBeIn(signs(3, dusk, dawn, dusk), cata, dusk) && !SevenSignsRules.mayBeIn(signs(3, dusk, dawn, dusk), necro, dusk) && SevenSignsRules.mayBeIn(signs(3, dusk, dusk, dawn), necro, dusk) && !SevenSignsRules.mayBeIn(signs(3, dusk, dusk, dawn), cata, dusk));
		check("validation: the losing side is shut out", !SevenSignsRules.mayBeIn(signs(3, dawn, dawn, dawn), cata, dusk));
		check("a tie lets any member in, as the gatekeeper does (DungeonGatekeeper.java:80), a stranger still not", SevenSignsRules.mayBeIn(signs(3, 0, 0, 0), cata, dusk) && SevenSignsRules.mayBeIn(signs(3, 0, 0, 0), necro, dawn) && SevenSignsRules.mayBeIn(signs(2, 0, 0, 0), cata, dusk) && !SevenSignsRules.mayBeIn(signs(3, 0, 0, 0), cata, 0));
		check("the open-dungeon settings let everyone in", SevenSignsRules.mayBeIn(new SevenSignsRules.State(3, 3, dawn, dawn, dawn, true, true, true), cata, 0));

		// Registration: a bot of the first class change joins Dusk with one of the three seals when it reaches town while the server takes members, and only then.
		final java.util.concurrent.atomic.AtomicReference<SevenSignsRules.State> now = new java.util.concurrent.atomic.AtomicReference<>(competition);
		ColdLife.setSevenSigns(now::get);
		check("the first class change tier is 1 in the class table", ClassPath.tier(1) == 1);
		final ColdLife.Context context = signsContext();
		final java.util.Set<Integer> chosen = new java.util.HashSet<>();
		for (int i = 0; i < 60; i++)
		{
			final ColdBot joiner = signsBot(100 + i, 20);
			joiner.setActivity(ColdLife.HUNTING);
			joiner.setPotions(0L);
			final List<DecisionLog.Event> events = new ArrayList<>();
			LivingTravelTest.throughTown(joiner, context, events);
			chosen.add(joiner.getSignsSeal());
			if (i == 0)
			{
				check("it joins at the priestess with a seal and the cycle it joined in, and says so", (joiner.getSignsSeal() >= 1) && (joiner.getSignsSeal() <= 3) && (joiner.getSignsCycle() == 3) && ColdLife.isMember(joiner, now.get()) && events.stream().anyMatch(e -> e.text().startsWith("Joined the Revolutionaries of Dusk")));
				final ColdBot loaded = new ColdBot();
				loaded.setStatsJson(joiner.getStatsJson());
				check("the registration is kept with the counters (no schema change) and survives a reload", (loaded.getSignsSeal() == joiner.getSignsSeal()) && (loaded.getSignsCycle() == 3));
			}
		}
		check("every bot votes the Seal of Strife, the one seal the sides contest (" + chosen + ")", chosen.equals(java.util.Set.of(SevenSignsRules.SEAL_STRIFE)));
		final ColdBot base = signsBot(200, 20);
		base.setClassId(0);
		base.setActivity(ColdLife.HUNTING);
		base.setPotions(0L);
		LivingTravelTest.throughTown(base, context, new ArrayList<>());
		check("a base class bot does not join", base.getSignsSeal() == 0);
		now.set(signs(SevenSignsRules.PERIOD_SEAL_VALIDATION, dusk, dusk, dusk));
		final ColdBot late = signsBot(201, 20);
		late.setActivity(ColdLife.HUNTING);
		late.setPotions(0L);
		LivingTravelTest.throughTown(late, context, new ArrayList<>());
		check("nor when the server takes no members", late.getSignsSeal() == 0);
		now.set(competition);

		// A new cycle forgets the members, as the server does.
		final ColdBot old = signsBot(202, 20);
		old.setSigns(2, 2);
		check("a registration of an earlier cycle is no registration", !ColdLife.isMember(old, now.get()));

		// Zone choice: a dungeon is picked only when the bot may be in it now.
		final ZoneCatalog catalog = ZoneCatalog.parse(SIGNS_XML);
		final ZoneCatalog.Town alpha = catalog.town("Alpha");
		final ColdBot member = signsBot(203, 20);
		member.setSigns(1, 3);
		final java.util.function.ToDoubleFunction<ZoneCatalog.Zone> crypts = zone -> zone.isSevenSigns() ? 100.0 : 10.0;
		int inCompetition = 0;
		for (int i = 0; i < 30; i++)
		{
			final ZoneChooser.Choice pick = ZoneChooser.choose(new ZoneChooser.Situation(20, "Elf", null, alpha, 100_000L, null, 0, null, false, true, null, crypts, z -> ColdLife.mayEnter(member, z)), catalog, new Random(i));
			inCompetition += ((pick != null) && pick.zone().isSevenSigns()) ? 1 : 0;
		}
		check("a member picks a dungeon that pays most in the competition period (" + inCompetition + " of 30)", inCompetition > 0);
		for (SevenSignsRules.State shut : new SevenSignsRules.State[] { signs(3, dawn, dawn, dawn), signs(2, dawn, 0, 0) })
		{
			now.set(shut);
			int picked = 0;
			for (int i = 0; i < 30; i++)
			{
				final ZoneChooser.Choice pick = ZoneChooser.choose(new ZoneChooser.Situation(20, "Elf", null, alpha, 100_000L, null, 0, null, false, true, null, crypts, z -> ColdLife.mayEnter(member, z)), catalog, new Random(i));
				picked += ((pick != null) && pick.zone().isSevenSigns()) ? 1 : 0;
			}
			check("and none once the period shuts its side out (period " + shut.period() + ", winner " + shut.winner() + ")", picked == 0);
		}
		now.set(competition);
		final ColdBot stranger = signsBot(204, 20);
		int strangerPicks = 0;
		for (int i = 0; i < 30; i++)
		{
			final ZoneChooser.Choice pick = ZoneChooser.choose(new ZoneChooser.Situation(20, "Elf", null, alpha, 100_000L, null, 0, null, false, true, null, crypts, z -> ColdLife.mayEnter(stranger, z)), catalog, new Random(i));
			strangerPicks += ((pick != null) && pick.zone().isSevenSigns()) ? 1 : 0;
		}
		check("a bot that is no member never picks one", strangerPicks == 0);

		// The route: not on foot (a dungeon lies under the surface), through the priestess list's gatekeeper hop, and the fee is paid.
		final ZoneChooser.Choice route = ZoneChooser.route(catalog.zone("Dark Crypt"), alpha, catalog, 99);
		check("the way in is the entrance hop with its fee (" + ((route == null) ? "none" : route.fee()) + ")", (route != null) && (route.way() == ZoneChooser.Way.GATEKEEPER) && (route.fee() == 700L) && route.arrival().equals(new Point(50000, 0, -5000)));
		check("a dungeon is its own land: nobody walks to it or off it", !catalog.sameLand(catalog.zone("Dark Crypt").center(), alpha.arrival()) && catalog.sameLand(catalog.zone("Near Woods").center(), alpha.arrival()));
		final ColdBot trip = signsBot(205, 25);
		trip.setSigns(3, 3);
		trip.setZone("Near Woods");
		final long purse = trip.getAdena();
		final List<DecisionLog.Event> events = new ArrayList<>();
		LivingTravelTest.runUntil(trip, 0L, context, events, b -> ColdLife.HUNTING.equals(b.getActivity()) && !"Near Woods".equals(b.getZone()));
		check("a member that has outgrown the woods travels to a dungeon and pays the entrance fee (" + trip.getZone() + ", " + (purse - trip.getAdena()) + " adena)", trip.getZone().equals("Dark Crypt") || trip.getZone().equals("Old Tomb"));
		check("the fee left its purse", (purse - trip.getAdena()) >= (trip.getZone().equals("Dark Crypt") ? 700L : 900L));

		// A period change that shuts its side out: the server teleports it to town, so it leaves.
		now.set(signs(SevenSignsRules.PERIOD_SEAL_VALIDATION, dawn, dawn, dawn));
		final List<DecisionLog.Event> thrown = new ArrayList<>();
		final String where = trip.getZone();
		ColdLife.advance(trip, 3_600_000L, 60_000L, context, thrown);
		check("the bot in " + where + " is thrown out when the period shuts its side out, and says so", ColdLife.IN_TOWN.equals(trip.getActivity()) && thrown.stream().anyMatch(e -> e.text().startsWith("The Seven Signs shut its side out of " + where)));
		// A member's seal stones are never sold (the priestess takes them); Ancient Adena is priced (AncientAdenaPrice) and sells like loot.
		final ColdLife.Context stored = storageContext(100, null);
		now.set(signs(SevenSignsRules.PERIOD_COMPETITION, SevenSignsRules.CABAL_NULL, 0, 0));
		final ColdBot holder = signsBot(300, 20);
		holder.setSigns(SevenSignsRules.SEAL_GNOSIS, 3);
		holder.getItems().takeIn(SevenSignsRules.STONE_RED, 7L);
		holder.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 50L);
		final Map<Integer, Long> kept = ColdLife.keep(holder, stored);
		check("a member keeps its seal stones from the vendor but sells its Ancient Adena", (kept.getOrDefault(SevenSignsRules.STONE_RED, 0L) == 7L) && (kept.getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L));
		// From A grade a member saves its Ancient Adena for Mammon's unsealing; a crafter does not save for A/S duals (never quotable).
		final ColdBot saver = signsBot(301, 65);
		saver.setSigns(SevenSignsRules.SEAL_GNOSIS, 3);
		saver.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 40L);
		check("a member at A grade sells its Ancient Adena while no Blacksmith of Mammon is open to it", ColdLife.keep(saver, stored).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
		final ColdBot smith = signsBot(302, 65);
		smith.setClassId(57);
		smith.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 40L);
		check("a crafter that is no member sells it (it does not save for Mammon's dual swords)", ColdLife.keep(smith, stored).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
		ColdLife.setSevenSigns(null);
	}

	/** Entering a Catacomb: on foot to the real Dungeon Gatekeeper, the priestess' hop only with the Ancient Adena and when it is quicker. */
	static void testSevenSignsEntrance() throws Exception
	{
		final java.util.concurrent.atomic.AtomicReference<SevenSignsRules.State> now = new java.util.concurrent.atomic.AtomicReference<>(signs(SevenSignsRules.PERIOD_COMPETITION, 0, 0, 0));
		ColdLife.setSevenSigns(now::get);
		final ColdLife.Context context = entranceContext(42000);
		final ZoneCatalog catalog = context.catalog();
		final ZoneChooser.Choice way = ZoneChooser.route(catalog.zone("Deep Crypt"), catalog.town("Alpha"), catalog, false);
		check("the way in is the gatekeepers to the town nearest the Dungeon Gatekeeper (Beta, 500), then on foot", (way != null) && (way.way() == ZoneChooser.Way.ENTRANCE) && "Beta".equals(way.viaTown()) && (way.fee() == 500L));

		final ColdBot walker = signsBot(300, 25);
		walker.setSigns(3, 3);
		walker.setZone("Near Woods");
		final long purse = walker.getAdena();
		final List<DecisionLog.Event> events = new ArrayList<>();
		final List<String> seen = LivingTravelTest.toDungeon(walker, context, events);
		check("a member walks to the Dungeon Gatekeeper first (" + seen + ") and pays only the gatekeepers (" + (purse - walker.getAdena()) + ")", seen.contains(ColdLife.TO_ENTRANCE) && "Deep Crypt".equals(walker.getZone()) && ((purse - walker.getAdena()) >= 500L) && (walker.getItems().carried().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L));
		check("it comes out inside the dungeon", events.stream().anyMatch(e -> e.text().startsWith("The Dungeon Gatekeeper let it into Deep Crypt")) && (walker.getZ() <= -4500));

		final ColdBot rich = signsBot(301, 25);
		rich.setSigns(3, 3);
		rich.setZone("Near Woods");
		rich.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 1000L);
		final long richPurse = rich.getAdena();
		final List<DecisionLog.Event> richEvents = new ArrayList<>();
		LivingTravelTest.toDungeon(rich, context, richEvents);
		check("with the Ancient Adena it takes the priestess' hop, quicker than the walk from Beta, and pays no gatekeeper", richEvents.stream().anyMatch(e -> e.text().contains("hunting-grounds hop in Alpha for 1,000 Ancient Adena")) && (rich.getItems().carried().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L) && (rich.getAdena() >= (richPurse - 1000L)));

		final ColdBot poor = signsBot(302, 25);
		poor.setSigns(3, 3);
		poor.setZone("Near Woods");
		poor.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 999L);
		final List<DecisionLog.Event> poorEvents = new ArrayList<>();
		LivingTravelTest.toDungeon(poor, context, poorEvents);
		check("one Ancient Adena short it walks the gatekeeper's way", poorEvents.stream().noneMatch(e -> e.text().contains("hunting-grounds hop")) && (poor.getItems().carried().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 999L));

		final ColdLife.Context near = entranceContext(300); // the gatekeeper is by Alpha: the walk beats the hop's landing
		final ColdBot close = signsBot(303, 25);
		close.setSigns(3, 3);
		close.setZone("Near Woods");
		close.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
		final List<DecisionLog.Event> closeEvents = new ArrayList<>();
		LivingTravelTest.toDungeon(close, near, closeEvents);
		check("when the walk is quicker than the hop the Ancient Adena stays in the bag", closeEvents.stream().noneMatch(e -> e.text().contains("hunting-grounds hop")) && (close.getItems().carried().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 5000L) && "Deep Crypt".equals(close.getZone()));

		final ColdBot turned = signsBot(304, 25);
		turned.setSigns(3, 3);
		turned.setZone("Near Woods");
		final List<DecisionLog.Event> turnedEvents = new ArrayList<>();
		LivingTravelTest.runUntil(turned, 0L, context, turnedEvents, b ->
		{
			if (ColdLife.TO_ENTRANCE.equals(b.getActivity()))
			{
				now.set(signs(SevenSignsRules.PERIOD_SEAL_VALIDATION, SevenSignsRules.CABAL_DAWN, SevenSignsRules.CABAL_DAWN, SevenSignsRules.CABAL_DAWN)); // the period turns while it walks
			}
			return ColdLife.IN_TOWN.equals(b.getActivity()) && turnedEvents.stream().anyMatch(e -> e.text().contains("turned it away"));
		});
		check("a period that shuts its side out while it walks: the gatekeeper turns it away and it goes back to town", turnedEvents.stream().anyMatch(e -> e.text().contains("Dungeon Gatekeeper turned it away")));
		ColdLife.setSevenSigns(null);
	}

	/** The Dusk priestess takes seal stones as the server does: score and Ancient Adena owed in the competition, collected and exchanged in the validation. */
	static void testSealStones() throws Exception
	{
		check("a stone is worth 3, 5 and 10 (SevenSigns.java:110-112)", SevenSignsRules.stoneValue(1, 1, 1) == 18);
		check("a huge stack of red stones is worth its full value, never a negative wrap", SevenSignsRules.stoneValue(0, 0, 214_748_365L) == 2_147_483_650L);
		check("with no schedule a festival cycle starts only when the day timer leaves room for it", !FestivalRules.cycleFits(false, 60_000L, 2_160_000L) && FestivalRules.cycleFits(false, Long.MAX_VALUE, 2_160_000L));
		check("the cap takes red first, then green, then blue, only what fits (SignsPriest.java:513)", java.util.Arrays.equals(SevenSignsRules.contribute(0, 40, 10, 4, 2), new long[] { 0, 4, 2 }) && java.util.Arrays.equals(SevenSignsRules.contribute(0, 1_000_000, 10, 4, 2), new long[] { 10, 4, 2 }) && java.util.Arrays.equals(SevenSignsRules.contribute(40, 40, 10, 4, 2), new long[3]));
		final java.util.concurrent.atomic.AtomicReference<SevenSignsRules.State> now = new java.util.concurrent.atomic.AtomicReference<>(signs(SevenSignsRules.PERIOD_COMPETITION, 0, 0, 0));
		ColdLife.setSevenSigns(now::get);
		final List<String> desk = new ArrayList<>();
		ColdLife.setSignsDesk(new ColdLife.SignsDesk()
		{
			@Override
			public void contributed(ColdBot bot, long blue, long green, long red)
			{
				desk.add("give " + blue + "," + green + "," + red);
			}

			@Override
			public void claimed(ColdBot bot)
			{
				desk.add("claim");
			}
		});
		final ColdLife.Context context = entranceContext(42000);
		final ColdBot giver = signsBot(310, 25);
		giver.setLeg(new TravelLeg(new Point(0, 0, 0), new Point(0, 0, 0), 0L, 0L));
		giver.setSigns(3, 3);
		giver.getItems().takeIn(SevenSignsRules.STONE_BLUE, 10L);
		giver.getItems().takeIn(SevenSignsRules.STONE_GREEN, 4L);
		giver.getItems().takeIn(SevenSignsRules.STONE_RED, 2L);
		final List<DecisionLog.Event> events = new ArrayList<>();
		LivingTravelTest.throughTown(giver, context, events);
		check("a member with stones hands them to the Dusk priestess in the competition: score and Ancient Adena owed 70, the server told (" + desk + ")", (giver.getSignsScore() == 70) && (giver.getSignsOwed() == 70L) && desk.equals(List.of("give 10,4,2")) && (giver.getItems().carried().getOrDefault(SevenSignsRules.STONE_RED, 0L) == 0L) && (giver.getItems().carried().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L));
		check("it walked to her (an errand) and says so", events.stream().anyMatch(e -> e.text().startsWith("Handed the Dusk priestess 16 seal stones")));
		check("the account is kept with the row", giver.getStatsJson().contains("\"signsScore\":70") && giver.getStatsJson().contains("\"signsOwed\":70"));

		now.set(new SevenSignsRules.State(SevenSignsRules.PERIOD_COMPETITION, 3, 0, 0, 0, false, false, true, 40));
		final ColdBot capped = signsBot(311, 25);
		capped.setLeg(new TravelLeg(new Point(0, 0, 0), new Point(0, 0, 0), 0L, 0L));
		capped.setSigns(3, 3);
		capped.getItems().takeIn(SevenSignsRules.STONE_BLUE, 10L);
		capped.getItems().takeIn(SevenSignsRules.STONE_RED, 2L);
		LivingTravelTest.throughTown(capped, context, new ArrayList<>());
		check("under a cap of 40 the red go first (20) and only 6 of the 10 blue fit (18): score 38, 4 stay in the bag", (capped.getSignsScore() == 38) && (capped.getItems().carried().getOrDefault(SevenSignsRules.STONE_BLUE, 0L) == 4L));

		desk.clear();
		now.set(signs(SevenSignsRules.PERIOD_SEAL_VALIDATION, SevenSignsRules.CABAL_DUSK, SevenSignsRules.CABAL_DUSK, SevenSignsRules.CABAL_DUSK));
		final ColdBot winner = signsBot(312, 25);
		winner.setLeg(new TravelLeg(new Point(0, 0, 0), new Point(0, 0, 0), 0L, 0L));
		winner.setSigns(3, 3);
		winner.setSignsAccount(70, 70L);
		winner.getItems().takeIn(SevenSignsRules.STONE_BLUE, 3L);
		LivingTravelTest.throughTown(winner, context, new ArrayList<>());
		check("the winning side collects what it is owed and exchanges the stones left: 70 + 9 Ancient Adena (" + winner.getItems().carried().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) + ")", (winner.getItems().carried().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 79L) && (winner.getSignsOwed() == 0L) && desk.equals(List.of("claim")) && (winner.getItems().carried().getOrDefault(SevenSignsRules.STONE_BLUE, 0L) == 0L));

		now.set(signs(SevenSignsRules.PERIOD_SEAL_VALIDATION, 0, 0, 0));
		final ColdBot tied = signsBot(313, 25);
		tied.setLeg(new TravelLeg(new Point(0, 0, 0), new Point(0, 0, 0), 0L, 0L));
		tied.setSigns(3, 3);
		tied.setSignsAccount(70, 70L);
		tied.getItems().takeIn(SevenSignsRules.STONE_BLUE, 3L);
		LivingTravelTest.throughTown(tied, context, new ArrayList<>());
		check("on a tie the priestess has nothing for it (dusk_priest_2d.htm)", (tied.getSignsOwed() == 70L) && (tied.getItems().carried().getOrDefault(SevenSignsRules.STONE_BLUE, 0L) == 3L));
		ColdLife.setSignsDesk(null);
		ColdLife.setSevenSigns(null);
	}

	static void testFestivalRules() throws Exception
	{
		final int dusk = SevenSignsRules.CABAL_DUSK;
		final int dawn = SevenSignsRules.CABAL_DAWN;
		// Brackets: the lowest one whose cap takes the party's highest level (31, 42, 53, 64, none).
		check("festival: level 31 is the first bracket, 32 the second", (FestivalRules.bracketFor(31) == 0) && (FestivalRules.bracketFor(32) == 1) && (FestivalRules.bracketFor(64) == 3) && (FestivalRules.bracketFor(65) == 4) && (FestivalRules.bracketFor(80) == 4));
		check("festival: the fee is the guide's (900 blue, 540 green, 270 red for the first)", java.util.Arrays.equals(FestivalRules.fee(0), new long[] { 900, 540, 270 }) && java.util.Arrays.equals(FestivalRules.fee(4), new long[] { 6000, 3600, 1800 }));
		// Splitting a fee: equal shares, a short member pays what it has and the rest share the remainder; nothing when the party holds too little.
		final long[] split = FestivalRules.split(new long[] { 10, 500, 500 }, 900);
		check("festival: a short member pays all it has, the others share the rest", (split != null) && (split[0] == 10) && (split[1] == 445) && (split[2] == 445));
		check("festival: a party that holds too few stones pays nothing", FestivalRules.split(new long[] { 100, 100 }, 201) == null);
		check("festival: the shares add up to the fee", java.util.Arrays.stream(FestivalRules.split(new long[] { 7, 300, 1, 300, 300 }, 541)).sum() == 541);
		// Entry: five members of one side, the stones between them cover a kind.
		final long[] rich = { 0, 0, 100 };
		final java.util.List<FestivalRules.Member> party = new java.util.ArrayList<>();
		for (int i = 0; i < 5; i++)
		{
			party.add(new FestivalRules.Member(i + 1, 28 + i, dusk, rich.clone()));
		}
		final FestivalRules.Entry entry = FestivalRules.entry(party, 5);
		check("festival: five Dusk members with 500 red stones between them enter the second bracket (highest level 32) for 450 red", (entry != null) && (entry.oracle() == dusk) && (entry.bracket() == 1) && (entry.stone() == SevenSignsRules.STONE_RED) && (entry.count() == 450));
		check("festival: the fee comes out of the members' stones in full", (entry != null) && (java.util.Arrays.stream(entry.pay()).sum() == 450));
		final java.util.List<FestivalRules.Member> poor = new java.util.ArrayList<>();
		for (int i = 0; i < 5; i++)
		{
			poor.add(new FestivalRules.Member(i + 1, 20, dusk, new long[] { 0, 0, 10 }));
		}
		check("festival: fifty red stones do not cover the first bracket's 270", FestivalRules.entry(poor, 5) == null);
		check("festival: fewer members than the minimum do not enter", FestivalRules.entry(party.subList(0, 4), 5) == null);
		final java.util.List<FestivalRules.Member> mixed = new java.util.ArrayList<>(party);
		mixed.set(2, new FestivalRules.Member(3, 30, dawn, rich.clone()));
		check("festival: a party with a member of the other side does not enter", FestivalRules.entry(mixed, 5) == null);
		mixed.set(2, new FestivalRules.Member(3, 30, SevenSignsRules.CABAL_NULL, rich.clone()));
		check("festival: a party with an unregistered member does not enter", FestivalRules.entry(mixed, 5) == null);
		// Offerings: kills at the party's pace, scaled by level against the monsters, capped by the monsters the arena spawns.
		final long min = 60_000L;
		final long strong = FestivalRules.offerings(10.0, 31, 0, 30, 20, 18 * min, 2 * min, 9 * min);
		final long weak = FestivalRules.offerings(10.0, 20, 0, 30, 20, 18 * min, 2 * min, 9 * min);
		check("festival: a party at the monsters' level collects 10 kills a minute for the 16 minutes (160)", strong == 160);
		check("festival: a party under the monsters' level collects fewer", (weak > 0) && (weak < strong));
		check("festival: the arena's monsters cap the kills (2 first-spawn spots, 17 monsters each; none from the second)", FestivalRules.offerings(1000.0, 31, 0, 2, 0, 18 * min, 2 * min, 9 * min) == 34);
		check("festival: a party that kills nothing collects nothing", FestivalRules.offerings(0.0, 31, 0, 30, 20, 18 * min, 2 * min, 9 * min) == 0);
		check("festival: an offering is worth 5 points", FestivalRules.score(160) == 800);
		final java.util.Set<String> bonusPaid = new java.util.HashSet<>();
		check("festival bonus: a party of 4 over 1000 pays 250, then 333 to the next, then 500, then 1000 (the pool left is shared by those not yet paid)", (FestivalRules.bonusShare(1000, "A,B,C,D", "A", bonusPaid) == 250) && bonusPaid.add("A") && (FestivalRules.bonusShare(750, "A,B,C,D", "B", bonusPaid) == 250) && bonusPaid.add("B") && (FestivalRules.bonusShare(500, "A,B,C,D", "C", bonusPaid) == 250) && bonusPaid.add("C") && (FestivalRules.bonusShare(250, "A,B,C,D", "D", bonusPaid) == 250));
		check("festival bonus: a member already paid gets nothing on a repeat claim", FestivalRules.bonusShare(750, "A,B,C,D", "A", bonusPaid) == 0);
		check("festival: the saved party matches whole names only", FestivalRules.lists("Kaito,Mira", "Kaito") && !FestivalRules.lists("Kaito,Mira", "Kai") && !FestivalRules.lists("Kaito,Mira", "ira") && !FestivalRules.lists("", "Kai"));
		check("festival: a cycle needs the next period change to be a cycle away on a schedule", FestivalRules.cycleFits(false, 2_280_000L, 2_280_000L) && !FestivalRules.cycleFits(false, 2_279_999L, 2_280_000L) && !FestivalRules.cycleFits(false, -5L, 2_280_000L));
		check("festival: without a schedule the cycle always fits", FestivalRules.cycleFits(true, -5L, 2_280_000L) && FestivalRules.cycleFits(true, 0L, 2_280_000L));
		// Pay on completion: the pool times the score over the bracket's best, shared by the members, and what is paid leaves the pool.
		final long[] best = FestivalRules.completion(1000, 400, 400, 5, 5);
		check("festival payout: the best score takes the whole pool, shared by five (200 each, 1000 out)", (best[0] == 200) && (best[1] == 1000));
		final long[] half = FestivalRules.completion(1000, 200, 400, 5, 5);
		check("festival payout: half the best score takes half the pool (100 each, 500 out)", (half[0] == 100) && (half[1] == 500));
		check("festival payout: a score above the best does not take more than the pool", FestivalRules.completion(1000, 900, 400, 5, 5)[1] == 1000);
		final long[] absent = FestivalRules.completion(1000, 400, 400, 5, 3);
		check("festival payout: the share of a member who is not there stays in the pool (3 of 5 paid: 600 out)", (absent[0] == 200) && (absent[1] == 600));
		check("festival payout: a run with no offerings is paid nothing, nor an empty pool", (FestivalRules.completion(1000, 0, 400, 5, 5)[1] == 0) && (FestivalRules.completion(0, 400, 400, 5, 5)[0] == 0) && (FestivalRules.completion(1000, 400, 400, 5, 0)[1] == 0));
		check("festival payout: the paid shares never pass the pool", FestivalRules.completion(7, 400, 400, 5, 5)[1] <= 7);
		testFestivalDirector();
	}

	static void testFestivalDirector() throws Exception
	{
		final SevenSignsRules.State state = signs(SevenSignsRules.PERIOD_COMPETITION, 0, 0, 0);
		ColdLife.setSevenSigns(() -> state);
		final int[] paid = new int[1];
		final FestivalDirector.Host host = new FestivalDirector.Host()
		{
			@Override
			public boolean open()
			{
				return true;
			}

			@Override
			public boolean running()
			{
				return false;
			}

			@Override
			public boolean scoring()
			{
				return true;
			}

			@Override
			public int minSize()
			{
				return 5;
			}

			@Override
			public long[] timing()
			{
				return new long[] { 18 * 60_000L, 2 * 60_000L, 9 * 60_000L };
			}

			@Override
			public int[] spawns(int oracle, int bracket)
			{
				return new int[] { 30, 20 };
			}

			@Override
			public long msToPeriodChange()
			{
				return Long.MAX_VALUE;
			}

			@Override
			public boolean cold(ColdBot bot)
			{
				return true;
			}

			@Override
			public void paid(int bracket, int stone, long count)
			{
				paid[0]++;
			}

			@Override
			public long payout(int oracle, int bracket, long score, int members)
			{
				return 0;
			}

			@Override
			public boolean submit(int oracle, int bracket, long score, List<String> names)
			{
				return true;
			}

			@Override
			public void save(ColdBot bot)
			{
			}
		};
		for (long each : new long[] { 50L, 60L }) // 250 red between five members cannot pay the 270 of the first bracket, 300 can
		{
			final List<ColdBot> party = new ArrayList<>();
			for (int i = 0; i < 5; i++)
			{
				final ColdBot member = signsBot(300 + i, 28);
				member.setActivity(ColdLife.HUNTING);
				member.setSigns(SevenSignsRules.SEAL_STRIFE, 3);
				member.setSignsSide(SevenSignsRules.CABAL_DUSK, 0);
				member.setSoloKillRate(3.0);
				member.getItems().takeIn(SevenSignsRules.STONE_RED, each);
				party.add(member);
			}
			final FestivalDirector director = new FestivalDirector(true);
			director.tick(1_000L, party, java.util.Map.of(1L, party), signsContext(), host);
			long left = 0;
			for (ColdBot member : party)
			{
				left += member.getItems().held().getOrDefault(SevenSignsRules.STONE_RED, 0L);
			}
			if (each == 50L)
			{
				check("festival: a party short of the fee loses no stones, enters nothing and is told nothing to the server", (left == 250) && (paid[0] == 0) && ColdLife.HUNTING.equals(party.get(0).getActivity()));
			}
			else
			{
				check("festival: a party that can pay gives the fee (270 of 300) up front and is in the festival", (left == 30) && (paid[0] == 1) && ColdLife.FESTIVAL.equals(party.get(4).getActivity()));
				director.tick(1_000L + (18 * 60_000L) - 1, party, java.util.Map.of(), signsContext(), host);
				final boolean early = ColdLife.FESTIVAL.equals(party.get(4).getActivity());
				director.tick(1_000L + (18 * 60_000L), party, java.util.Map.of(), signsContext(), host);
				check("festival: the run ends when its length has passed on the living clock (not before), whatever the speed", early && !ColdLife.FESTIVAL.equals(party.get(4).getActivity()));
			}
		}
	}

	/** The Seal of Strife contest of the no-schedule mode, the sides bots take by their clan's castle, and the instant stone exchange. */
	static void testStrifeContest() throws Exception
	{
		final int dawn = SevenSignsRules.CABAL_DAWN;
		final int dusk = SevenSignsRules.CABAL_DUSK;
		final long day = 86_400_000L;
		// Average: two Dawn bots at 30 beat ten Dusk bots at 10 (100 in all); Total: Dusk's 100 beats Dawn's 60.
		final StrifeContest average = new StrifeContest(7, StrifeContest.Scoring.AVERAGE);
		final StrifeContest total = new StrifeContest(7, StrifeContest.Scoring.TOTAL);
		for (StrifeContest contest : new StrifeContest[] { average, total })
		{
			contest.roll(1_000L);
			contest.add(dawn, 1, 30);
			contest.add(dawn, 2, 30);
			for (int i = 0; i < 10; i++)
			{
				contest.add(dusk, 100 + i, 10);
			}
		}
		check("average: the few busy Dawn members lead", average.leader() == dawn);
		check("total: the bigger Dusk side leads", total.leader() == dusk);
		check("nothing changes before the contest is over", !average.roll(1_000L + (6 * day)) && (average.holder() == SevenSignsRules.CABAL_NULL) && (average.round() == 0));
		check("after 7 days the leader holds Strife, the tally starts again and the round moves on", average.roll(1_000L + (7 * day)) && (average.holder() == dawn) && (average.round() == 1) && (average.leader() == SevenSignsRules.CABAL_NULL));
		check("an empty contest (a tie) keeps the holder", average.roll(1_000L + (14 * day)) && (average.holder() == dawn) && (average.round() == 2));
		average.add(dusk, 7, 12);
		final StrifeContest reloaded = StrifeContest.decode(average.encode(), 7, StrifeContest.Scoring.AVERAGE);
		check("it is saved and reloaded with its holder, round, start and tally", (reloaded.holder() == dawn) && (reloaded.round() == 2) && (reloaded.leader() == dusk) && reloaded.encode().equals(average.encode()));
		check("a blank file starts a fresh contest, the scoring setting reads Total or anything else as Average", (StrifeContest.decode("", 7, null).holder() == SevenSignsRules.CABAL_NULL) && (StrifeContest.Scoring.parse("total") == StrifeContest.Scoring.TOTAL) && (StrifeContest.Scoring.parse("x") == StrifeContest.Scoring.AVERAGE));

		// The no-schedule mode: the competition never closes, so a member trades its stones for Ancient Adena at once and their value counts for its side.
		final java.util.concurrent.atomic.AtomicReference<SevenSignsRules.State> now = new java.util.concurrent.atomic.AtomicReference<>(new SevenSignsRules.State(SevenSignsRules.PERIOD_COMPETITION, 3, 0, 0, 0, false, false, true, 1000000, true, 50000, true));
		ColdLife.setSevenSigns(now::get);
		final StrifeContest contest = new StrifeContest(7, StrifeContest.Scoring.AVERAGE);
		contest.roll(1_000L);
		ColdLife.setStrifeContest(contest);
		final ColdLife.Context context = entranceContext(42000);
		final ColdBot trader = signsBot(320, 25);
		trader.setLeg(new TravelLeg(new Point(0, 0, 0), new Point(0, 0, 0), 0L, 0L));
		trader.setSigns(SevenSignsRules.SEAL_STRIFE, 3);
		trader.getItems().takeIn(SevenSignsRules.STONE_BLUE, 10L);
		trader.getItems().takeIn(SevenSignsRules.STONE_RED, 2L);
		final List<DecisionLog.Event> events = new ArrayList<>();
		LivingTravelTest.throughTown(trader, context, events);
		check("no schedule: all its stones become Ancient Adena at once (50), no score is kept", (trader.getItems().carried().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 50L) && (trader.getItems().carried().getOrDefault(SevenSignsRules.STONE_BLUE, 0L) == 0L) && (trader.getSignsScore() == 0));
		check("and their value counts for its side, Dusk (" + contest.summary(1_000L) + ")", (contest.leader() == dusk) && events.stream().anyMatch(e -> e.text().startsWith("Traded 12 seal stones for 50 Ancient Adena at the Dusk priestess")));

		// Sides by castle: a castle clan's bot joins Dawn free; an alliance bot of its second class change pays the fee or waits for it.
		final java.util.Map<Long, Integer> castles = new java.util.HashMap<>();
		ColdLife.setCastleOf(b -> castles.getOrDefault(b.getId(), SevenSignsRules.NO_CASTLE));
		final ColdBot lord = signsBot(330, 45);
		lord.setClassId(2); // second class change
		lord.setActivity(ColdLife.HUNTING);
		lord.setPotions(0L);
		castles.put(330L, SevenSignsRules.CLAN_CASTLE);
		final long lordAdena = lord.getAdena();
		LivingTravelTest.throughTown(lord, context, new ArrayList<>());
		check("a castle clan's bot joins Dawn free, for Strife", (lord.getSignsCabal() == dawn) && (lord.getSignsSeal() == SevenSignsRules.SEAL_STRIFE) && (lord.getAdena() >= (lordAdena - 50000L)));
		final ColdBot poorAlly = signsBot(331, 45);
		poorAlly.setClassId(2);
		poorAlly.setActivity(ColdLife.HUNTING);
		poorAlly.setPotions(0L);
		poorAlly.setAdena(1_000L);
		castles.put(331L, SevenSignsRules.ALLY_CASTLE);
		LivingTravelTest.throughTown(poorAlly, context, new ArrayList<>());
		check("an alliance bot short of the 50,000 fee does not join yet (it waits rather than take Dusk)", poorAlly.getSignsCabal() == SevenSignsRules.CABAL_NULL);

		// Changing sides (no schedule only): once a new contest has begun since it joined, a member whose castle changed moves over.
		final ColdBot turncoat = signsBot(332, 25);
		turncoat.setActivity(ColdLife.HUNTING);
		turncoat.setPotions(0L);
		turncoat.setSigns(SevenSignsRules.SEAL_STRIFE, 3);
		turncoat.setSignsSide(dusk, 0);
		castles.put(332L, SevenSignsRules.CLAN_CASTLE);
		LivingTravelTest.throughTown(turncoat, context, new ArrayList<>());
		check("its clan took a castle, but within the contest it joined in it stays Dusk", turncoat.getSignsCabal() == dusk);
		contest.roll(1_000L + (7 * day));
		turncoat.setActivity(ColdLife.HUNTING);
		turncoat.setPotions(0L);
		final List<DecisionLog.Event> turned = new ArrayList<>();
		LivingTravelTest.throughTown(turncoat, context, turned);
		check("a new contest: it changes to Dawn and says why", (turncoat.getSignsCabal() == dawn) && (turncoat.getSignsRound() == 1) && turned.stream().anyMatch(e -> e.text().startsWith("Changed sides to the Lords of Dawn")));
		final ColdBot reload = new ColdBot();
		reload.setStatsJson(turncoat.getStatsJson());
		check("the side and round are kept with the counters", (reload.getSignsCabal() == dawn) && (reload.getSignsRound() == 1));
		final ColdBot pilot = signsBot(-333, 25); // a real player's character on autopilot has the negative object id as its row id
		pilot.setActivity(ColdLife.HUNTING);
		pilot.setPotions(0L);
		LivingTravelTest.throughTown(pilot, context, new ArrayList<>());
		check("a real player's character on autopilot never joins a side: that registration is the player's own", pilot.getSignsCabal() == SevenSignsRules.CABAL_NULL);
		ColdLife.setCastleOf(null);
		ColdLife.setStrifeContest(null);
		ColdLife.setSevenSigns(null);
	}

	/** The Mammon rules: who may use them, whether the bot can pay, whether unsealing pays, and what the Merchant sells to the bots. */
	static void testMammon() throws Exception
	{
		final int dusk = SevenSignsRules.CABAL_DUSK;
		final int dawn = SevenSignsRules.CABAL_DAWN;
		check("Mammon: anybody uses him when the server is not strict", MammonRules.mayUse(false, dawn, dusk, SevenSignsRules.CABAL_NULL));
		check("Mammon, strict: the winning side that owns the seal uses him", MammonRules.mayUse(true, dawn, dawn, dawn));
		check("Mammon, strict: not the losing side, not a seal owned by the other, not on a tie", !MammonRules.mayUse(true, dawn, dawn, dusk) && !MammonRules.mayUse(true, dawn, dusk, dawn) && !MammonRules.mayUse(true, SevenSignsRules.CABAL_NULL, SevenSignsRules.CABAL_NULL, SevenSignsRules.CABAL_NULL));
		check("Mammon: it can pay with exactly the cost, not with one less", MammonRules.canAfford(87000L, 87000L) && !MammonRules.canAfford(86999L, 87000L));
		// Dark Crystal Gloves: 87,000 Ancient Adena (multisell 311262506), reference price 1,160,000, sells at half; Ancient Adena 11 adena each.
		final long aaValue = 87000L * 11L;
		check("Mammon: an upgrade within the gear budget pays", MammonRules.pays(40L, 87000L, 11L, 580000L, 580000L, aaValue + 580000L));
		check("Mammon: an upgrade past the gear budget does not", !MammonRules.pays(40L, 87000L, 11L, 580000L, 580000L, aaValue + 579999L));
		check("Mammon: no upgrade and no gain on sale (same price sealed and unsealed) does not", !MammonRules.pays(0L, 87000L, 11L, 580000L, 580000L, Long.MAX_VALUE));
		check("Mammon: no upgrade but worth more sold than it costs would pay", MammonRules.pays(0L, 100L, 11L, 1000L, 5000L, 0L));
		check("Mammon: a worn piece's sale price is part of the cost", !MammonRules.pays(1L, 100L, 11L, 1000L, 1000L, 2099L) && MammonRules.pays(1L, 100L, 11L, 1000L, 1000L, 2100L));
		check("Merchant: a wanted good below its market price is bought", MammonRules.merchantBuys(true, 1000L, 11L, 0L, 11000L));
		check("Merchant: not above its market price (a Blessed Scroll of Escape is 150,000 Ancient Adena)", !MammonRules.merchantBuys(true, 150000L, 11L, 0L, 1000L));
		check("Merchant: not something the bot economy does not want, however cheap", !MammonRules.merchantBuys(false, 1L, 11L, 0L, 1000000L));
		check("Merchant: the Blank Scrolls it takes count toward the cost", !MammonRules.merchantBuys(true, 1000L, 11L, 1L, 11000L));
		testMammonMultisells();
		testMammonExchange();
	}

	/** The Blacksmith's four unseal lists, as GearCatalog reads them: the sealed piece is ingredient 0, Ancient Adena ingredient 1, one product. */
	static void testMammonMultisells() throws Exception
	{
		final Map<String, Integer> sizes = Map.of("311262504", 14, "311262505", 3, "311262506", 55, "311262507", 6);
		for (Map.Entry<String, Integer> list : sizes.entrySet())
		{
			final org.w3c.dom.NodeList items = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new java.io.File("dist/game/data/multisell/" + list.getKey() + ".xml")).getElementsByTagName("item");
			boolean shape = items.getLength() == list.getValue();
			for (int i = 0; i < items.getLength(); i++)
			{
				final org.w3c.dom.Element item = (org.w3c.dom.Element) items.item(i);
				final org.w3c.dom.NodeList in = item.getElementsByTagName("ingredient");
				shape &= (in.getLength() == 2) && (item.getElementsByTagName("production").getLength() == 1) && !"5575".equals(((org.w3c.dom.Element) in.item(0)).getAttribute("id")) && "5575".equals(((org.w3c.dom.Element) in.item(1)).getAttribute("id")) && (Long.parseLong(((org.w3c.dom.Element) in.item(1)).getAttribute("count")) >= 87000L);
			}
			check("Mammon multisell " + list.getKey() + ": sealed piece first, Ancient Adena (87,000 or more) second, one product, " + list.getValue() + " entries", shape);
		}
	}

	/** A bot in the Catacomb with a sealed piece and the Ancient Adena for it: the exchange takes both and gives the piece (worn), once, and nothing when he is gone or moved. */
	static void testMammonExchange() throws Exception
	{
		PIECES.put(900, armor(900, "Sealed Plate", LivingGear.Kind.CHEST, "HEAVY", false, 0, 0, 3000));
		PIECES.put(901, armor(901, "Dark Plate", LivingGear.Kind.CHEST, "HEAVY", false, 80, 0, 3000));
		PIECES.put(902, armor(902, "Rank Plate", LivingGear.Kind.CHEST, "HEAVY", false, 90, 0, 3000)); // better, but needs a clan rank the body never has
		PIECES.put(903, armor(903, "Sealed Rank Plate", LivingGear.Kind.CHEST, "HEAVY", false, 0, 0, 3000));
		PIECES.put(907, armor(907, "Sealed Gauntlets", LivingGear.Kind.GLOVES, "HEAVY", false, 5, 0, 0));
		PIECES.put(908, armor(908, "Leather Gloves", LivingGear.Kind.GLOVES, "LIGHT", false, 9, 0, 3000)); // sells for more than it costs, but a heavy fighter does not wear it
		PIECES.put(909, armor(909, "Sealed Dark Plate", LivingGear.Kind.CHEST, "HEAVY", false, 80, 0, 3000)); // the same stats as Dark Plate (901), which heads no set
		PIECES.put(910, armor(910, "Sealed Set Plate", LivingGear.Kind.CHEST, "HEAVY", false, 80, 0, 3000)); // the same stats as Set Plate (911), the chest of a set
		PIECES.put(911, armor(911, "Set Plate", LivingGear.Kind.CHEST, "HEAVY", false, 80, 0, 3000));
		PIECES.put(912, armor(912, "Sealed Set Gauntlets", LivingGear.Kind.GLOVES, "HEAVY", false, 5, 0, 0)); // the same stats as Set Gauntlets (913), of 911's set
		PIECES.put(913, armor(913, "Set Gauntlets", LivingGear.Kind.GLOVES, "HEAVY", false, 5, 0, 0));
		PIECES.put(914, weapon(914, "Mammon Pair", 1, "DUAL", false, true, 95, 40, 30_000));
		final LivingGear.Fit dualHeavy = new LivingGear.Fit("HEAVY", Set.of("DUAL"), false, false, 0);
		final LivingGear.Smithing mammonPair = new LivingGear.Smithing(914, List.of(10, 10), Map.of(), 1000L, 100L, 0);
		final boolean[] dualOn = {false};
		final long[] chestAa = {100L}; // the Ancient Adena the set chest's (910) unsealing takes
		final ColdLife.Context base = storageContext(10, null);
		final ColdLife.GearShop plain = base.gear();
		final LivingGear.Items setItems = new LivingGear.Items()
		{
			@Override
			public LivingGear.Piece piece(int itemId)
			{
				return plain.items().piece(itemId);
			}

			@Override
			public boolean inSet(int chestId, int pieceId)
			{
				return (chestId == 911) && (pieceId == 913);
			}

			@Override
			public boolean setChest(int chestId)
			{
				return chestId == 911;
			}
		};
		final ColdLife.GearShop shop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return setItems;
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return dualOn[0] ? dualHeavy : plain.fit(classId);
			}

			@Override
			public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
			{
				return plain.offers(town);
			}

			@Override
			public boolean wearable(int itemId)
			{
				return plain.wearable(itemId);
			}

			@Override
			public int tierStep()
			{
				return plain.tierStep();
			}

			@Override
			public List<LivingGear.Smithing> smithings()
			{
				return dualOn[0] ? List.of(mammonPair) : List.of();
			}

			@Override
			public List<MammonRules.Unseal> unseals()
			{
				return List.of(new MammonRules.Unseal(900, 901, 100L), new MammonRules.Unseal(900, 902, 100L), new MammonRules.Unseal(903, 902, 100L), new MammonRules.Unseal(907, 908, 100L), new MammonRules.Unseal(909, 901, 100L), new MammonRules.Unseal(910, 911, chestAa[0]), new MammonRules.Unseal(912, 913, 100L));
			}

			@Override
			public boolean bodyCanEquip(int itemId)
			{
				return itemId != 902;
			}

			@Override
			public long ancientAdenaPrice()
			{
				return 1L;
			}
		};
		final ColdLife.Context context = new ColdLife.Context(ZoneCatalog.parse(SIGNS_XML), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), shop, base.combat(), base.workshop(), base.storage(), base.quests(), base.maxLevel(), base.starterQuests());
		final java.util.concurrent.atomic.AtomicReference<ZoneCatalog.Point> spot = new java.util.concurrent.atomic.AtomicReference<>(new ZoneCatalog.Point(52000, 0, -5000));
		final boolean[] strict = {false};
		ColdLife.setSevenSigns(() -> signs(SevenSignsRules.PERIOD_COMPETITION, 0, 0, 0));
		ColdLife.setMammonDesk(new ColdLife.MammonDesk()
		{
			@Override
			public ZoneCatalog.Point blacksmith()
			{
				return spot.get();
			}

			@Override
			public ZoneCatalog.Point merchant()
			{
				return null;
			}

			@Override
			public boolean strict()
			{
				return strict[0];
			}
		});
		try
		{
			// He is there: the bot arrives in the Catacomb, walks to him, and the exchange is done once.
			final ColdBot bot = mammonBot(300L);
			final List<DecisionLog.Event> events = new ArrayList<>();
			LivingTravelTest.runUntil(bot, 0L, context, events, b -> events.stream().anyMatch(e -> e.text().contains("unseal")) && ColdLife.HUNTING.equals(b.getActivity()));
			check("Mammon: it set off for him and had the piece unsealed", events.stream().anyMatch(e -> e.text().startsWith("Sets off for the Blacksmith of Mammon")) && events.stream().anyMatch(e -> e.text().startsWith("Had the Blacksmith of Mammon unseal Dark Plate for 100")));
			check("Mammon: the Ancient Adena and the sealed piece are gone, 50 Ancient Adena left", (bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 50L) && (bot.getItems().held().getOrDefault(900, 0L) == 0L));
			check("Mammon: the unsealed piece is worn (the shirt it took off is in the bag), not held twice", bot.getGear().contains("chest:901") && (bot.getItems().held().getOrDefault(901, 0L) == 0L) && (bot.getItems().held().getOrDefault(20, 0L) == 1L));
			final long adena = bot.getAdena();
			ColdLife.advance(bot, 10_000_000L, 0L, context, new ArrayList<>());
			check("Mammon: a second step does not charge again", bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 50L);

			// A piece the body cannot equip is no upgrade: with only that one to unseal nothing is spent; with a choice the wearable one is taken.
			final ColdBot ranked = mammonBot(303L);
			ranked.getItems().remove(900, 1L);
			ranked.getItems().takeIn(903, 1L);
			final List<DecisionLog.Event> rankedLog = new ArrayList<>();
			LivingTravelTest.runUntil(ranked, 0L, context, rankedLog, b -> ColdLife.HUNTING.equals(b.getActivity()));
			check("Mammon: a piece the body cannot put on is never unsealed, the Ancient Adena is kept", (ranked.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && (ranked.getItems().held().getOrDefault(903, 0L) == 1L) && !ranked.getGear().contains("902") && rankedLog.stream().noneMatch(e -> e.text().contains("unseal")));
			check("Mammon: with a choice it unsealed the one the body can wear, not the better one it cannot", bot.getGear().contains("chest:901") && !bot.getGear().contains("chest:902"));

			// He moved to a spot farther than the reach while it walked: nothing is taken and it hunts.
			final ColdBot late = mammonBot(301L);
			final List<DecisionLog.Event> lateLog = new ArrayList<>();
			ColdLife.advance(late, 0L, 0L, context, lateLog);
			check("Mammon: it is on its way to him", ColdLife.MAMMON.equals(late.getActivity()));
			spot.set(new ZoneCatalog.Point(52000, 900, -5000)); // the old spot is 900 units off: still within reach
			check("Mammon: a small shift is within reach", !ColdLife.mammonGone(late, context));
			spot.set(new ZoneCatalog.Point(50000, 900, -5000)); // 2,000 units from where it walks
			check("Mammon: a spot too far from where it walks counts as gone", ColdLife.mammonGone(late, context));
			ColdLife.advance(late, 1L, 1L, context, lateLog);
			check("Mammon: the walker stops and hunts, keeping its gear and Ancient Adena", ColdLife.HUNTING.equals(late.getActivity()) && (late.getItems().held().getOrDefault(900, 0L) == 1L) && (late.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && lateLog.stream().anyMatch(e -> e.text().contains("not where it went")));

			// He despawned: the same.
			spot.set(new ZoneCatalog.Point(52000, 0, -5000));
			final ColdBot gone = mammonBot(302L);
			ColdLife.advance(gone, 0L, 0L, context, new ArrayList<>());
			spot.set(null);
			ColdLife.advance(gone, 1L, 1L, context, new ArrayList<>());
			check("Mammon: a walker whose Blacksmith despawned hunts", ColdLife.HUNTING.equals(gone.getActivity()) && (gone.getItems().held().getOrDefault(900, 0L) == 1L));

			// A sealed piece it wears: with strict rules and the wrong side it is not unsealed and its Ancient Adena is not hoarded.
			spot.set(new ZoneCatalog.Point(52000, 0, -5000));
			strict[0] = true;
			final ColdBot shut = wornSealedBot(304L);
			final List<DecisionLog.Event> shutLog = new ArrayList<>();
			ColdLife.advance(shut, 0L, 0L, context, shutLog);
			check("Mammon: strict rules, wrong side: a worn sealed piece is not taken to him nor unsealed", !ColdLife.MAMMON.equals(shut.getActivity()) && shut.getGear().contains("chest:900") && (shut.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && shutLog.stream().noneMatch(e -> e.text().contains("unseal")));
			check("Mammon: strict rules, wrong side: its Ancient Adena is not kept for him", ColdLife.keep(shut, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
			strict[0] = false;

			// With access: it keeps the Ancient Adena, walks to him, the piece is taken off, unsealed and the unsealed one worn, and the ledger shows it.
			final ColdBot wears = wornSealedBot(305L);
			check("Mammon: with access it keeps the 100 Ancient Adena the worn piece's unsealing costs, not all 150", ColdLife.keep(wears, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 100L);
			final long ledgerBefore = unsealedInLedger();
			final List<DecisionLog.Event> wearsLog = new ArrayList<>();
			LivingTravelTest.runUntil(wears, 0L, context, wearsLog, b -> wearsLog.stream().anyMatch(e -> e.text().contains("unseal")) && ColdLife.HUNTING.equals(b.getActivity()));
			check("Mammon: the worn sealed piece was unsealed and the unsealed one is worn, neither left in the bag", wears.getGear().contains("chest:901") && !wears.getGear().contains("chest:900") && (wears.getItems().held().getOrDefault(900, 0L) == 0L) && (wears.getItems().held().getOrDefault(901, 0L) == 0L) && (wears.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 50L));
			check("Mammon: the worn unsealing is in the economy ledger", unsealedInLedger() == (ledgerBefore + 1L));

			// A worn piece whose unsealing gives a piece it would not wear (light gloves for a heavy fighter) is left alone, though the product sells for more:
			// no Ancient Adena kept for it, no trip, and the slot never goes empty.
			final ColdBot gloved = mammonBot(307L);
			gloved.getItems().remove(900, 1L);
			gloved.setGear("weapon:11,chest:20,legs:21,gloves:907");
			check("Mammon: no Ancient Adena is kept to swap worn gloves for ones it cannot wear", ColdLife.keep(gloved, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
			final List<DecisionLog.Event> glovedLog = new ArrayList<>();
			LivingTravelTest.runUntil(gloved, 0L, context, glovedLog, b -> ColdLife.HUNTING.equals(b.getActivity()));
			check("Mammon: worn gloves are not unsealed into gloves it cannot wear; they stay on", gloved.getGear().contains("gloves:907") && (gloved.getItems().held().getOrDefault(908, 0L) == 0L) && (gloved.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && glovedLog.stream().noneMatch(e -> e.text().contains("unseal")));

			// A worn sealed piece with the product's own stats (a gain of 0 as the slot stands) that is of no set adds nothing: it stays sealed and no
			// Ancient Adena is kept or spent for it (sealed Majestic gauntlets under a Dark Crystal chest).
			final ColdBot same = mammonBot(309L);
			same.getItems().remove(900, 1L);
			same.setGear("weapon:11,chest:909,legs:21");
			check("Mammon: no Ancient Adena is kept for a same-stats worn piece of no set", ColdLife.keep(same, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
			final List<DecisionLog.Event> sameLog = new ArrayList<>();
			LivingTravelTest.runUntil(same, 0L, context, sameLog, b -> ColdLife.HUNTING.equals(b.getActivity()));
			check("Mammon: a same-stats worn piece of no set is not unsealed, its Ancient Adena untouched", same.getGear().contains("chest:909") && (same.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && sameLog.stream().noneMatch(e -> e.text().contains("unseal")));
			final ColdBot offSet = mammonBot(312L);
			offSet.getItems().remove(900, 1L);
			offSet.setGear("weapon:11,chest:20,legs:21,gloves:912");
			check("Mammon: no Ancient Adena is kept for same-stats worn gloves of a set it does not wear", ColdLife.keep(offSet, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);

			// A fully sealed set it wears is unsealed piece by piece though each piece has the same stats: the chest and its gloves (the set bonus).
			final ColdBot sealedSet = mammonBot(313L);
			sealedSet.getItems().remove(900, 1L);
			sealedSet.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 100L);
			sealedSet.setGear("weapon:11,chest:910,legs:21,gloves:912");
			check("Mammon: a worn sealed set keeps the Ancient Adena of both unsealings (200 of 250)", ColdLife.keep(sealedSet, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 200L);
			final List<DecisionLog.Event> setLog = new ArrayList<>();
			LivingTravelTest.runUntil(sealedSet, 0L, context, setLog, b -> (setLog.stream().filter(e -> e.text().contains("unseal")).count() >= 2) && ColdLife.HUNTING.equals(b.getActivity()));
			check("Mammon: the worn sealed set is unsealed piece by piece and worn (" + sealedSet.getGear() + ")", sealedSet.getGear().contains("chest:911") && sealedSet.getGear().contains("gloves:913") && (sealedSet.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 50L));

			// A worn sealed set whose chest's unsealing never passes the budget: the chest stays sealed, so its gloves are not unsealed for the set bonus
			// either (the Ancient Adena would buy nothing): none is kept for them and a trip to him leaves them sealed.
			chestAa[0] = 100_000_000L;
			final ColdBot sealedChest = mammonBot(314L);
			sealedChest.getItems().remove(900, 1L);
			sealedChest.setGear("weapon:11,chest:910,legs:21,gloves:912");
			check("Mammon: no Ancient Adena is kept for the gloves of a sealed chest that stays sealed", ColdLife.keep(sealedChest, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
			final List<DecisionLog.Event> chestLog = new ArrayList<>();
			LivingTravelTest.runUntil(sealedChest, 0L, context, chestLog, b -> ColdLife.HUNTING.equals(b.getActivity()));
			check("Mammon: the gloves of a sealed chest that stays sealed are not unsealed (" + sealedChest.getGear() + ")", sealedChest.getGear().contains("chest:910") && sealedChest.getGear().contains("gloves:912") && (sealedChest.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && chestLog.stream().noneMatch(e -> e.text().contains("unseal")));
			chestAa[0] = 100L;

			// A town visit (where unsealing used to happen) never unseals a worn piece: with the Blacksmith open it leaves town still wearing it sealed, the
			// Ancient Adena for it kept; with him despawned it makes no trip and the piece stays sealed.
			for (boolean open : new boolean[] {true, false})
			{
				spot.set(open ? new ZoneCatalog.Point(52000, 0, -5000) : null);
				final ColdBot visitor = mammonBot(open ? 310L : 311L);
				visitor.getItems().remove(900, 1L);
				visitor.setGear("weapon:11,chest:910,legs:21"); // 80 P.Def: no shop piece beats it; the chest of a set, so Mammon would unseal it
				visitor.setTown("Alpha");
				visitor.setX(0);
				visitor.setY(0);
				visitor.setZ(0);
				visitor.setActivity(ColdLife.IN_TOWN);
				visitor.setLeg(TravelLeg.stay(new ZoneCatalog.Point(0, 0, 0), 0L, 0L));
				final List<DecisionLog.Event> visitLog = new ArrayList<>();
				LivingTravelTest.runUntil(visitor, 1L, context, visitLog, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
				check("Mammon (" + (open ? "open" : "despawned") + "): a town visit leaves the worn sealed piece sealed (" + visitor.getActivity() + ", " + visitor.getGear() + ")", !ColdLife.IN_TOWN.equals(visitor.getActivity()) && visitor.getGear().contains("chest:910") && visitLog.stream().noneMatch(e -> e.text().contains("unseal")));
				if (!open)
				{
					LivingTravelTest.runUntil(visitor, 2L * 3_600_000L, context, visitLog, b -> false);
					check("Mammon (despawned): no trip to him and the piece is still sealed", !ColdLife.MAMMON.equals(visitor.getActivity()) && visitor.getGear().contains("chest:910") && visitLog.stream().noneMatch(e -> e.text().contains("Blacksmith of Mammon")));
				}
			}
			spot.set(new ZoneCatalog.Point(52000, 0, -5000));

			// A Mammon dual and an unsealing never claim the same Ancient Adena: the unsealing comes first (it is worked out at Mammon, after the town
			// visit where the dual is made), so the dual takes only what is above the unsealing's share.
			dualOn[0] = true;
			try
			{
				final ColdBot both = mammonBot(314L); // a sealed piece (900, 100 Ancient Adena to unseal) and 150 Ancient Adena
				both.setClassId(88); // a class whose row trains DUAL (Duelist): since the weapon rules only dual classes pursue Mammon's dual
				both.getItems().takeIn(10, 2L); // the two swords of Mammon's dual (100 Ancient Adena)
				final ZoneCatalog.Town alpha = context.catalog().town("Alpha");
				check("Mammon: it keeps the Ancient Adena of the unsealing and of the dual (200)", ColdLife.keep(both, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 200L);
				final List<DecisionLog.Event> bothLog = new ArrayList<>();
				check("Mammon: with 150 Ancient Adena the dual is not made from the unsealing's 100", !ColdLife.smithDual(both, alpha, context, LivingGear.decode(both.getGear()), dualHeavy, 1_000_000L, bothLog) && (both.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && !both.getGear().contains("914"));
				both.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 100L);
				check("Mammon: with 250 the dual is made and the unsealing's 100 are left for it", ColdLife.smithDual(both, alpha, context, LivingGear.decode(both.getGear()), dualHeavy, 1_000_000L, bothLog) && both.getGear().contains("weapon:914") && (both.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && (both.getItems().held().getOrDefault(900, 0L) == 1L));
			}
			finally
			{
				dualOn[0] = false;
			}

			// A real player's character on autopilot: nothing is touched.
			final ColdBot auto = wornSealedBot(-306L);
			final List<DecisionLog.Event> autoLog = new ArrayList<>();
			ColdLife.advance(auto, 0L, 0L, context, autoLog);
			check("Mammon: an autopilot character's sealed gear and Ancient Adena are untouched", !ColdLife.MAMMON.equals(auto.getActivity()) && auto.getGear().contains("chest:900") && (auto.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && (ColdLife.keep(auto, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L));
		}
		finally
		{
			ColdLife.setMammonDesk(null);
			ColdLife.setSevenSigns(null);
		}
	}

	/** The shipped catalog and fight tables: the dungeons are in them, apart from the surface, and read from the datapack. */
	static void testSevenSignsData() throws Exception
	{
		final java.nio.file.Path module = java.nio.file.Path.of("dist/game/modules/living-population/data");
		final ZoneCatalog catalog = ZoneCatalog.parse(java.nio.file.Files.readString(module.resolve("zones.xml")));
		final java.util.List<ZoneCatalog.Zone> dungeons = catalog.zones().stream().filter(ZoneCatalog.Zone::isSevenSigns).toList();
		check("the catalog holds the 14 Catacombs and Necropolises (" + dungeons.size() + ")", dungeons.size() == 14);
		check("six Catacombs and eight Necropolises", dungeons.stream().filter(z -> SevenSignsRules.CATACOMB.equals(z.signs())).count() == 6 && dungeons.stream().filter(z -> SevenSignsRules.NECROPOLIS.equals(z.signs())).count() == 8);
		boolean reachable = true;
		boolean apart = true;
		boolean spotsInside = true;
		for (ZoneCatalog.Zone zone : dungeons)
		{
			reachable &= zone.teleports().size() >= 2; // the towns whose Dusk priestess lists it
			apart &= !catalog.sameLand(zone.center(), catalog.town(zone.teleports().get(0).town()).arrival());
			spotsInside &= zone.spots().stream().allMatch(p -> catalog.islandAt(p) != null);
		}
		check("each dungeon is entered from two towns or more", reachable);
		final ZoneCatalog.Town giran = catalog.town("Giran");
		check("each has its Dungeon Gatekeeper, reached from Giran by the gatekeepers and on foot", dungeons.stream().allMatch(z -> (z.entrance() != null) && (ZoneChooser.route(z, giran, catalog, false) != null) && (ZoneChooser.route(z, giran, catalog, false).way() == ZoneChooser.Way.ENTRANCE)));
		check("each priestess hop lands within a short walk of its gatekeeper and costs Ancient Adena", dungeons.stream().allMatch(z -> z.teleports().stream().allMatch(t -> (t.ancient() > t.ancientLow()) && (t.ancientLow() > 0) && (t.arrival().distance(z.entrance().gate()) < 5000))));
		check("eleven towns have a Dusk priestess", catalog.towns().stream().filter(t -> t.priest() != null).count() == 11);
		check("each lies on an island of its own, away from the surface town, and holds all its spots", apart && spotsInside);
		final List<ZoneCatalog.Zone> shared = catalog.zones().stream().filter(z -> "Forest of Mirrors".equals(z.ground()) || "Fields of Massacre".equals(z.ground())).toList();
		check("the surface zones that shared the dungeons' x and y no longer hold their spots (every area of Forest of Mirrors and Fields of Massacre)", !shared.isEmpty() && shared.stream().allMatch(z -> z.spots().stream().allMatch(p -> catalog.islandAt(p) == null)));
		final String combat = java.nio.file.Files.readString(module.resolve("zone_combat.tsv"));
		boolean rows = true;
		for (ZoneCatalog.Zone zone : dungeons)
		{
			rows &= combat.contains("ZONE\t" + zone.name() + "\t");
		}
		check("every dungeon has a zone combat row", rows);
	}

}
