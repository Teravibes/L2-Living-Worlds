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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.livingpop.WarBattleRules;
import org.l2jmobius.gameserver.livingpop.WarBattleRules.Band;
import org.l2jmobius.gameserver.livingpop.WarBattleRules.CcClaims;
import org.l2jmobius.gameserver.livingpop.WarBattleRules.CcKind;
import org.l2jmobius.gameserver.livingpop.WarBattleRules.FightAction;
import org.l2jmobius.gameserver.livingpop.WarBattleRules.Fighter;
import org.l2jmobius.gameserver.livingpop.WarBattleRules.Role;
import org.l2jmobius.gameserver.livingpop.WarBattleRules.Stance;
import org.l2jmobius.gameserver.livingpop.WarBattleRules.StanceInput;

/**
 * Standalone (no JUnit, no game server) harness for {@link WarBattleRules}: strength, stances, focus choice,
 * slots, healer triage, rez, CC claims, peeling and battle end.
 *
 * <p>Run from the project root ("L2J_Mobius_CT_0_Interlude github"):
 * <pre>
 *   javac -d build/test-classes "java/org/l2jmobius/gameserver/livingpop/WarBattleRules.java" "tests/java/WarBattleRulesTest.java"
 *   java -cp build/test-classes WarBattleRulesTest
 * </pre>
 */
public class WarBattleRulesTest
{
	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		testStrength();
		testStanceCycle();
		testStanceRout();
		testFocusHysteresis();
		testFocusOutHealed();
		testFocusHealerOutranks();
		testFocusReach();
		testBandsAndSlots();
		testFightAction();
		testTriage();
		testResurrect();
		testCc();
		testClaims();
		testPeel();
		testBattleEnd();
		testTemperamentAndOrders();
		testWindowAndMedian();
		testEarlyRelease();
		testApproachAndRout();
		testMeleeTarget();
		testEstimates();
		testPlayerLedNeverRouts();

		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}

	/** Fighter at (x, 0), 1000 max HP, no CP, 100 defense, the given output; HP was 100 higher 3 s ago (taking damage). */
	private static Fighter f(int id, int side, Role role, double x, double hp, double dealt, double healed)
	{
		return new Fighter(id, side, 1, role, x, 0, hp, 1000, 0, 0, 100, 100, 100, 100, false, 0, false, false, false, dealt, healed, 0, hp + 100);
	}

	private static Fighter withTarget(Fighter o, int target)
	{
		return new Fighter(o.id(), o.side(), o.party(), o.role(), o.x(), o.y(), o.hp(), o.maxHp(), o.cp(), o.maxCp(), o.mp(), o.maxMp(), o.pDef(), o.mDef(), o.magic(), target, o.casting(), o.dead(), o.invulnerable(), o.damageDealt10s(), o.healingDone10s(), o.damageTaken3s(), o.hpCp3sAgo());
	}

	private static Fighter withHp(Fighter o, double hp, double hpCp3sAgo)
	{
		return new Fighter(o.id(), o.side(), o.party(), o.role(), o.x(), o.y(), hp, o.maxHp(), o.cp(), o.maxCp(), o.mp(), o.maxMp(), o.pDef(), o.mDef(), o.magic(), o.targetId(), o.casting(), o.dead(), o.invulnerable(), o.damageDealt10s(), o.healingDone10s(), o.damageTaken3s(), hpCp3sAgo);
	}

	private static Fighter withTaken(Fighter o, double taken)
	{
		return new Fighter(o.id(), o.side(), o.party(), o.role(), o.x(), o.y(), o.hp(), o.maxHp(), o.cp(), o.maxCp(), o.mp(), o.maxMp(), o.pDef(), o.mDef(), o.magic(), o.targetId(), o.casting(), o.dead(), o.invulnerable(), o.damageDealt10s(), o.healingDone10s(), taken, o.hpCp3sAgo());
	}

	private static Fighter dead(Fighter o)
	{
		return new Fighter(o.id(), o.side(), o.party(), o.role(), o.x(), o.y(), 0, o.maxHp(), 0, o.maxCp(), o.mp(), o.maxMp(), o.pDef(), o.mDef(), o.magic(), 0, false, true, false, o.damageDealt10s(), o.healingDone10s(), o.damageTaken3s(), o.hpCp3sAgo());
	}

	private static Fighter mp(Fighter o, double mp)
	{
		return new Fighter(o.id(), o.side(), o.party(), o.role(), o.x(), o.y(), o.hp(), o.maxHp(), o.cp(), o.maxCp(), mp, o.maxMp(), o.pDef(), o.mDef(), o.magic(), o.targetId(), o.casting(), o.dead(), o.invulnerable(), o.damageDealt10s(), o.healingDone10s(), o.damageTaken3s(), o.hpCp3sAgo());
	}

	private static Map<Integer, Double> reach(List<Fighter> dealers, double r)
	{
		final Map<Integer, Double> m = new HashMap<>();
		for (Fighter d : dealers)
		{
			m.put(d.id(), r);
		}
		return m;
	}

	private static StanceInput st(Stance cur, double own, double enemy, double shift, boolean healersDown, boolean atRally, double hpShare, long regroupMs, int standing, int start)
	{
		return new StanceInput(cur, own, enemy, shift, healersDown, atRally, hpShare, regroupMs, standing, start);
	}

	/** Strength is DPS sum x pool sum over the standing; the dead do not count; estimatedDps follows attack/defense. */
	private static void testStrength()
	{
		final List<Fighter> side = List.of(f(1, 0, Role.MELEE, 0, 1000, 1000, 0), f(2, 0, Role.NUKER, 0, 500, 3000, 0), dead(f(3, 0, Role.MELEE, 0, 1000, 9000, 0)));
		eq(true, near(WarBattleRules.strength(side), (100 + 300) * 1500.0), "strength = (sum DPS) x (sum HP+CP) of the standing");
		eq(true, near(WarBattleRules.estimatedDps(1000, 2, 700), 200), "estimated DPS = attack x 70 / defense x rate");
		eq(true, WarBattleRules.estimatedDps(1000, 2, 700) > WarBattleRules.estimatedDps(1000, 2, 1400), "more defense, less DPS");
	}

	/** FALL_BACK -> REGROUP at the rally point -> ENGAGE when ratio clears and the party is healed; temperament shifts the lines. */
	private static void testStanceCycle()
	{
		eq(Stance.ENGAGE, WarBattleRules.nextStance(st(Stance.HOLD, 1.3, 1, 0, false, false, 1, 0, 5, 5)), "ratio over the engage line engages");
		eq(Stance.HOLD, WarBattleRules.nextStance(st(Stance.ENGAGE, 1.0, 1, 0, false, false, 1, 0, 5, 5)), "between the lines holds");
		eq(Stance.FALL_BACK, WarBattleRules.nextStance(st(Stance.ENGAGE, 0.7, 1, 0, false, false, 1, 0, 5, 5)), "ratio under the fall-back line falls back");
		eq(Stance.FALL_BACK, WarBattleRules.nextStance(st(Stance.HOLD, 1.0, 1, 0, true, false, 1, 0, 5, 5)), "no healer left (or all dry) falls back in an even fight");
		eq(Stance.ENGAGE, WarBattleRules.nextStance(st(Stance.HOLD, 1.5, 1, 0, true, false, 1, 0, 5, 5)), "...but a side winning by far keeps engaging without healers");
		eq(Stance.HOLD, WarBattleRules.nextStance(st(Stance.HOLD, 0.7, 1, 0.15, false, false, 1, 0, 5, 5)), "a bold temperament shifts the fall-back line down");
		eq(Stance.FALL_BACK, WarBattleRules.nextStance(st(Stance.HOLD, 0.9, 1, -0.15, false, false, 1, 0, 5, 5)), "a timid temperament shifts it up");
		eq(Stance.FALL_BACK, WarBattleRules.nextStance(st(Stance.FALL_BACK, 1.5, 1, 0, false, false, 1, 0, 5, 5)), "FALL_BACK holds until the rally point");
		eq(Stance.REGROUP, WarBattleRules.nextStance(st(Stance.FALL_BACK, 0.5, 1, 0, false, true, 0.4, 0, 5, 5)), "FALL_BACK becomes REGROUP at the rally point");
		eq(Stance.REGROUP, WarBattleRules.nextStance(st(Stance.REGROUP, 1.5, 1, 0, false, true, 0.5, 1000, 5, 5)), "REGROUP waits while not healed up");
		eq(Stance.ENGAGE, WarBattleRules.nextStance(st(Stance.REGROUP, 1.5, 1, 0, false, true, 0.95, 1000, 5, 5)), "REGROUP -> ENGAGE when ratio clears and healed up");
		eq(Stance.REGROUP, WarBattleRules.nextStance(st(Stance.REGROUP, 1.0, 1, 0, false, true, 0.95, 1000, 5, 5)), "healed but the ratio has not cleared: still REGROUP");
		eq(Stance.ENGAGE, WarBattleRules.nextStance(st(Stance.REGROUP, 1.5, 1, 0, false, true, 0.5, WarBattleRules.REGROUP_LIMIT_MILLIS, 5, 5)), "time limit re-engages if the ratio clears");
	}

	/** After the regroup limit without a clear ratio, or too few standing, the party routs; ROUT is final. */
	private static void testStanceRout()
	{
		eq(Stance.HOLD, WarBattleRules.nextStance(st(Stance.REGROUP, 1.0, 1, 0, false, true, 1, WarBattleRules.REGROUP_LIMIT_MILLIS, 5, 5)), "at the limit an even fight rejoins the line (HOLD)");
		eq(Stance.REGROUP, WarBattleRules.nextStance(st(Stance.REGROUP, 1.0, 1, 0, false, true, 1, 1000, 5, 5)), "before the limit an even fight keeps regrouping");
		eq(Stance.ROUT, WarBattleRules.nextStance(st(Stance.REGROUP, 0.5, 1, 0, false, true, 1, WarBattleRules.REGROUP_LIMIT_MILLIS, 5, 5)), "cannot re-engage after the limit -> ROUT");
		eq(Stance.ROUT, WarBattleRules.nextStance(st(Stance.ENGAGE, 2, 1, 0, false, false, 1, 0, 1, 5)), "under the standing share of the start count -> ROUT");
		eq(Stance.ROUT, WarBattleRules.nextStance(st(Stance.ROUT, 9, 1, 0, false, true, 1, 0, 5, 5)), "ROUT is final");
		eq(Stance.ENGAGE, WarBattleRules.nextStance(st(Stance.HOLD, 1, 0, 0, false, false, 1, 0, 5, 5)), "an enemy with no strength is ratio infinity");
	}

	/** The current focus stays until a challenger is 30% better; it is dropped beyond the lose range. */
	private static void testFocusHysteresis()
	{
		final List<Fighter> dealers = List.of(f(1, 0, Role.MELEE, 0, 1000, 1000, 0));
		final Map<Integer, Double> r = reach(dealers, 5000);
		// 100 DPS. Enemy 10 has 1000 HP (ttk 10 s), enemy 11 has 800 (ttk 8 s, only 20% better).
		final List<Fighter> enemies = List.of(f(10, 1, Role.MELEE, 400, 1000, 0, 0), f(11, 1, Role.MELEE, 400, 800, 0, 0));
		eq(10, WarBattleRules.chooseFocus(dealers, r, enemies, 10, 9999), "a challenger only 20% better does not replace the focus");
		eq(11, WarBattleRules.chooseFocus(dealers, r, enemies, 0, 0), "with no focus the best scorer is chosen");
		final List<Fighter> enemies2 = List.of(f(10, 1, Role.MELEE, 400, 1000, 0, 0), f(11, 1, Role.MELEE, 400, 600, 0, 0));
		eq(11, WarBattleRules.chooseFocus(dealers, r, enemies2, 10, 9999), "a challenger 40% better replaces it");
		final List<Fighter> far = List.of(f(10, 1, Role.MELEE, 1300, 1000, 0, 0), f(11, 1, Role.MELEE, 400, 1000, 0, 0));
		eq(11, WarBattleRules.chooseFocus(dealers, r, far, 10, 9999), "a focus beyond the lose range is dropped");
		final Fighter inv = new Fighter(10, 1, 1, Role.MELEE, 400, 0, 1000, 1000, 0, 0, 0, 0, 100, 100, false, 0, false, false, true, 0, 0, 0, 1000);
		eq(11, WarBattleRules.chooseFocus(dealers, r, List.of(inv, f(11, 1, Role.MELEE, 400, 1000, 0, 0)), 10, 9999), "an invulnerable focus is dropped");
		eq(11, WarBattleRules.chooseFocus(dealers, r, List.of(dead(f(10, 1, Role.MELEE, 400, 1000, 0, 0)), f(11, 1, Role.MELEE, 400, 1000, 0, 0)), 10, 9999), "a dead focus is dropped");
	}

	/** A focus whose HP+CP is not below its value 3 s ago is out-healed: switch to the next best. */
	private static void testFocusOutHealed()
	{
		final List<Fighter> dealers = List.of(f(1, 0, Role.MELEE, 0, 1000, 1000, 0));
		final Map<Integer, Double> r = reach(dealers, 5000);
		final Fighter stuck = withTaken(withHp(f(10, 1, Role.MELEE, 400, 300, 0, 0), 300, 300), 200); // took damage, healed back: would score far best
		final Fighter other = f(11, 1, Role.MELEE, 400, 900, 0, 0);
		eq(11, WarBattleRules.chooseFocus(dealers, r, List.of(stuck, other), 10, 5000), "out-healed focus switches to the next best");
		final Fighter dropping = withHp(f(10, 1, Role.MELEE, 400, 300, 0, 0), 300, 500);
		eq(10, WarBattleRules.chooseFocus(dealers, r, List.of(dropping, other), 10, 5000), "a falling focus is kept");
		final Fighter untouched = withHp(f(10, 1, Role.MELEE, 400, 300, 0, 0), 300, 300); // nobody hit it yet
		eq(10, WarBattleRules.chooseFocus(dealers, r, List.of(untouched, other), 10, 5000), "a focus nobody has damaged yet is not out-healed");
		eq(10, WarBattleRules.chooseFocus(dealers, r, List.of(stuck, other), 10, 500), "a focus younger than 3 s is not judged out-healed yet");
	}

	/** A healer with high output outranks an equal-HP dealer; enemy healing in range makes a target worse. */
	private static void testFocusHealerOutranks()
	{
		final List<Fighter> dealers = List.of(f(1, 0, Role.MELEE, 0, 1000, 1000, 0));
		final Map<Integer, Double> r = reach(dealers, 5000);
		final Fighter healer = new Fighter(20, 1, 1, Role.HEALER, 3000, 0, 800, 1000, 0, 0, 100, 100, 100, 100, false, 0, false, false, false, 0, 200, 0, 900);
		final Fighter dealer = f(21, 1, Role.MELEE, 400, 800, 0, 0);
		eq(20, WarBattleRules.chooseFocus(dealers, r, List.of(dealer, healer), 0, 0), "a healer with high output outranks an equal-HP dealer with none");
		final Fighter healerNear = new Fighter(22, 1, 1, Role.HEALER, 450, 0, 800, 1000, 0, 0, 100, 100, 100, 100, false, 0, false, false, false, 0, 500, 0, 800);
		final Fighter near = f(23, 1, Role.MELEE, 400, 800, 0, 0);
		final Fighter distant = f(24, 1, Role.MELEE, 5000, 800, 0, 0);
		eq(true, WarBattleRules.focusScore(near, dealers, List.of(near, healerNear, distant)) > WarBattleRules.focusScore(distant, dealers, List.of(near, healerNear, distant)), "healing within heal range slows the kill, so the target scores worse");
		eq(true, WarBattleRules.timeToKill(near, 50, 60) >= WarBattleRules.HUGE_TTK, "healing >= damage is a huge time to kill");
		// Defense scaling: a dealer hits the softer of two equal-HP targets better.
		final Fighter hard = new Fighter(30, 1, 1, Role.MELEE, 400, 0, 800, 1000, 0, 0, 0, 0, 300, 100, false, 0, false, false, false, 0, 0, 0, 800);
		final Fighter soft = new Fighter(31, 1, 1, Role.MELEE, 400, 0, 800, 1000, 0, 0, 0, 0, 100, 100, false, 0, false, false, false, 0, 0, 0, 800);
		eq(31, WarBattleRules.chooseFocus(dealers, r, List.of(hard, soft), 0, 0), "lower P.Def target is the better focus for a physical dealer");
	}

	/** Only enemies reachable by at least half of the dealers count. */
	private static void testFocusReach()
	{
		final List<Fighter> dealers = List.of(f(1, 0, Role.MELEE, 0, 1000, 1000, 0), f(2, 0, Role.MELEE, 0, 1000, 1000, 0), f(3, 0, Role.ARCHER, 0, 1000, 1000, 0));
		final Map<Integer, Double> r = new HashMap<>();
		r.put(1, 100.0);
		r.put(2, 100.0);
		r.put(3, 700.0);
		eq(0, WarBattleRules.chooseFocus(dealers, r, List.of(f(10, 1, Role.MELEE, 500, 100, 0, 0)), 0, 0), "an enemy only the archer reaches (1 of 3) is not a candidate");
		eq(10, WarBattleRules.chooseFocus(dealers, r, List.of(f(10, 1, Role.MELEE, 90, 100, 0, 0)), 0, 0), "an enemy all reach is");
		eq(0, WarBattleRules.chooseFocus(List.of(), r, List.of(f(10, 1, Role.MELEE, 90, 100, 0, 0)), 0, 0), "no dealers, no focus");
	}

	/** Role bands, desired distances, centred slot spread, AoE widening, move slack. */
	private static void testBandsAndSlots()
	{
		eq(Band.FRONT, Role.TANK.band(), "tank is front");
		eq(Band.FRONT, Role.SONG.band(), "song is front");
		eq(Band.FRONT, Role.DAGGER.band(), "dagger is treated as melee");
		eq(Band.MID, Role.NUKER.band(), "nuker is mid");
		eq(Band.MID, Role.ARCHER.band(), "archer is mid");
		eq(Band.BACK, Role.HEALER.band(), "healer is back");
		eq(Band.BACK, Role.BUFFER.band(), "buffer is back");
		eq(true, near(WarBattleRules.desiredDistance(Role.MELEE, 80, 80, 0), 80), "front = own attack range");
		eq(true, near(WarBattleRules.desiredDistance(Role.NUKER, 600, 80, 0), 600 - WarBattleRules.MID_MARGIN), "mid = range minus margin");
		eq(true, near(WarBattleRules.desiredDistance(Role.HEALER, 600, 80, 0), 80 + WarBattleRules.BACK_MARGIN), "back = enemy melee reach plus margin");
		eq(true, near(WarBattleRules.desiredDistance(Role.SONG, 80, 80, 400), 80 + 400 - WarBattleRules.SONG_EDGE_MARGIN), "song stands at the rear edge of the front band");

		// Enemy centre at the origin, we are to the west: facing (1, 0) from us to them; the line runs along y.
		final double[] a = WarBattleRules.slotPosition(0, 0, 1, 0, 500, 0, 3, 120);
		final double[] b = WarBattleRules.slotPosition(0, 0, 1, 0, 500, 1, 3, 120);
		final double[] c = WarBattleRules.slotPosition(0, 0, 1, 0, 500, 2, 3, 120);
		eq(true, near(a[0], -500) && near(b[0], -500) && near(c[0], -500), "slots sit the desired distance from the enemy centre");
		eq(true, near(b[1], 0) && near(a[1] + c[1], 0), "an odd count is centred on the anchor line");
		eq(true, near(Math.abs(c[1] - a[1]), 240), "neighbours are one spacing apart");
		final double[] e0 = WarBattleRules.slotPosition(0, 0, 1, 0, 500, 0, 2, 120);
		final double[] e1 = WarBattleRules.slotPosition(0, 0, 1, 0, 500, 1, 2, 120);
		eq(true, near(e0[1] + e1[1], 0) && near(Math.abs(e1[1] - e0[1]), 120), "an even count is centred too");
		eq(true, near(WarBattleRules.spacing(0), 120), "base spacing without AoE casters");
		eq(true, near(WarBattleRules.spacing(2), 240), "widened with AoE casters");
		final double[] w0 = WarBattleRules.slotPosition(0, 0, 1, 0, 500, 0, 3, WarBattleRules.spacing(2));
		final double[] w2 = WarBattleRules.slotPosition(0, 0, 1, 0, 500, 2, 3, WarBattleRules.spacing(2));
		eq(true, Math.abs(w2[1] - w0[1]) > Math.abs(c[1] - a[1]), "the AoE line is wider");
		final double[] d = WarBattleRules.slotPosition(0, 0, 0, 5, 100, 0, 1, 120);
		eq(true, near(d[0], 0) && near(d[1], -100), "facing is normalised");
		eq(false, WarBattleRules.shouldMove(500, true), "no moving mid-cast");
		eq(false, WarBattleRules.shouldMove(WarBattleRules.SLOT_SLACK, false), "inside the slack stays put");
		eq(true, WarBattleRules.shouldMove(WarBattleRules.SLOT_SLACK + 1, false), "outside the slack moves");
	}

	/** The war fighter's per-tick decision: stance by band table. Args: stance, band, peel, healer, hasTarget, inReach, hasSlot, slotDist, casting, hit, healerEnemyClose. */
	private static void testFightAction()
	{
		final double far = WarBattleRules.SLOT_SLACK + 100;
		final double on = 0;
		eq(FightAction.TO_SLOT, WarBattleRules.fightAction(Stance.ENGAGE, Band.BACK, false, false, true, false, true, far, false, false, false), "a back band target out of reach: back to the slot, no chase");
		eq(FightAction.STAND, WarBattleRules.fightAction(Stance.ENGAGE, Band.MID, false, false, true, false, true, on, false, false, false), "a mid band target out of reach, on the slot: it stands (does not walk toward the target)");
		eq(FightAction.FIGHT, WarBattleRules.fightAction(Stance.ENGAGE, Band.MID, false, false, true, true, true, far, false, false, false), "a mid band target in reach: fight");
		eq(FightAction.FIGHT, WarBattleRules.fightAction(Stance.ENGAGE, Band.FRONT, false, false, true, false, true, on, false, false, false), "the front band chases");
		eq(FightAction.FIGHT, WarBattleRules.fightAction(Stance.ENGAGE, Band.BACK, true, false, true, false, true, on, false, false, false), "a peeler chases whatever its band");
		eq(FightAction.STAND, WarBattleRules.fightAction(Stance.HOLD, Band.FRONT, false, false, true, false, true, on, false, false, false), "HOLD never chases past the slot");
		eq(FightAction.TO_SLOT, WarBattleRules.fightAction(Stance.HOLD, Band.FRONT, true, false, true, false, true, far, false, false, false), "HOLD, target out of reach, off the slot: back to it");
		eq(FightAction.FIGHT, WarBattleRules.fightAction(Stance.HOLD, Band.FRONT, false, false, true, true, true, far, false, false, false), "HOLD fights a target in reach");
		eq(FightAction.TO_SLOT, WarBattleRules.fightAction(Stance.ENGAGE, Band.FRONT, false, false, false, false, true, far, false, false, false), "no target: to the slot");
		eq(FightAction.STAND, WarBattleRules.fightAction(Stance.ENGAGE, Band.FRONT, false, false, false, false, true, far, true, false, false), "no moving mid-cast");
		eq(FightAction.STAND, WarBattleRules.fightAction(Stance.ENGAGE, Band.FRONT, false, false, false, false, false, far, false, false, false), "no slot given: it stays");
		eq(FightAction.TO_SLOT, WarBattleRules.fightAction(Stance.ENGAGE, Band.BACK, false, true, true, true, true, far, false, false, false), "a healer with nothing to heal holds its slot");
		eq(FightAction.FIGHT, WarBattleRules.fightAction(Stance.ENGAGE, Band.BACK, false, true, true, true, true, far, false, false, true), "a healer fights an enemy on top of it");
		eq(FightAction.TO_SLOT, WarBattleRules.fightAction(Stance.FALL_BACK, Band.FRONT, false, false, true, true, true, far, false, false, false), "falling back: walk, not hit");
		eq(FightAction.FIGHT, WarBattleRules.fightAction(Stance.FALL_BACK, Band.FRONT, false, false, true, true, true, far, false, true, false), "falling back and hit: fight back");
		eq(FightAction.TO_SLOT, WarBattleRules.fightAction(Stance.REGROUP, Band.BACK, false, true, true, true, true, far, false, true, true), "a regrouping healer never fights back");
		eq(FightAction.STAND, WarBattleRules.fightAction(Stance.ROUT, Band.FRONT, false, false, true, true, true, far, false, true, false), "a rout is walked by the loop");
	}

	/** Urgency, CP waiting, party before side, group heal, recharge. */
	private static void testTriage()
	{
		final Fighter a = withHp(f(1, 0, Role.MELEE, 0, 500, 0, 0), 500, 500); // missing 0.5
		final Fighter b = new Fighter(2, 0, 1, Role.MELEE, 0, 0, 800, 1000, 0, 0, 0, 0, 100, 100, false, 0, false, false, false, 0, 0, 400, 800); // missing 0.2 + 0.4 taken
		eq(2, WarBattleRules.pickHealTarget(List.of(a, b), List.of(a, b)), "urgency adds damage taken over 3 s");
		final Fighter cpTank = new Fighter(3, 0, 1, Role.TANK, 0, 0, 100, 1000, 900, 1000, 0, 0, 100, 100, false, 0, false, false, false, 0, 0, 0, 1000);
		eq(0, WarBattleRules.pickHealTarget(List.of(cpTank), List.of()), "a member with CP left waits");
		final Fighter sideHurt = f(4, 0, Role.MELEE, 0, 100, 0, 0);
		eq(4, WarBattleRules.pickHealTarget(List.of(f(5, 0, Role.MELEE, 0, 1000, 0, 0)), List.of(sideHurt)), "own side is healed when the party is fine");
		eq(1, WarBattleRules.pickHealTarget(List.of(a), List.of(sideHurt)), "own party comes before the side");
		eq(0, WarBattleRules.pickHealTarget(List.of(dead(a)), List.of()), "the dead are not healed");
		eq(true, WarBattleRules.groupHeal(List.of(f(1, 0, Role.MELEE, 0, 400, 0, 0), f(2, 0, Role.MELEE, 0, 500, 0, 0), f(3, 0, Role.MELEE, 0, 300, 0, 0), f(4, 0, Role.MELEE, 0, 1000, 0, 0)), 60), "three under the band percent group-heal");
		eq(false, WarBattleRules.groupHeal(List.of(f(1, 0, Role.MELEE, 0, 400, 0, 0), f(2, 0, Role.MELEE, 0, 500, 0, 0), f(4, 0, Role.MELEE, 0, 1000, 0, 0)), 60), "two do not");
		final Fighter h1 = mp(f(6, 0, Role.HEALER, 0, 1000, 0, 0), 30);
		final Fighter h2 = mp(f(7, 0, Role.HEALER, 0, 1000, 0, 0), 10);
		final Fighter h3 = mp(f(8, 0, Role.HEALER, 0, 1000, 0, 0), 90);
		eq(7, WarBattleRules.rechargeTarget(List.of(h1, h2, h3)), "recharge goes to the lowest MP share under the line");
		eq(0, WarBattleRules.rechargeTarget(List.of(h3)), "nobody under the line, nobody recharged");
	}

	private static void testResurrect()
	{
		final List<Fighter> ok = List.of(f(1, 0, Role.MELEE, 0, 900, 0, 0));
		final List<Fighter> hurt = List.of(f(1, 0, Role.MELEE, 0, 400, 0, 0));
		final List<Fighter> farEnemy = List.of(f(9, 1, Role.MELEE, 2000, 1000, 0, 0));
		final List<Fighter> nearEnemy = List.of(f(9, 1, Role.MELEE, 500, 1000, 0, 0));
		eq(true, WarBattleRules.mayResurrect(ok, farEnemy, 0, 0), "rez when allies are fine and no enemy is near the body");
		eq(false, WarBattleRules.mayResurrect(hurt, farEnemy, 0, 0), "no rez while an ally is under 50%");
		eq(false, WarBattleRules.mayResurrect(ok, nearEnemy, 0, 0), "no rez with an enemy within 600");
		eq(true, WarBattleRules.mayResurrect(ok, List.of(dead(f(9, 1, Role.MELEE, 100, 1000, 0, 0))), 0, 0), "a dead enemy is no threat");
	}

	/** Sleep is never picked on the focus; healers first, then those hitting our back; claimed targets are skipped. */
	private static void testCc()
	{
		final Fighter enemyHealer = f(10, 1, Role.HEALER, 0, 1000, 0, 100);
		final Fighter hitsBack = withTarget(f(11, 1, Role.MELEE, 0, 1000, 500, 0), 99);
		final Fighter plain = f(12, 1, Role.NUKER, 0, 1000, 900, 0);
		final List<Fighter> enemies = List.of(enemyHealer, hitsBack, plain);
		final Set<Integer> back = Set.of(99);
		eq(10, WarBattleRules.pickCcTarget(enemies, 0, back, CcKind.SLEEP, id -> false), "enemy healers first");
		eq(11, WarBattleRules.pickCcTarget(enemies, 10, back, CcKind.SLEEP, id -> false), "sleep is never chosen on the focus: next the enemy hitting our back");
		eq(10, WarBattleRules.pickCcTarget(enemies, 10, back, CcKind.STUN, id -> false), "a non-breaking control may hit the focus");
		eq(11, WarBattleRules.pickCcTarget(enemies, 0, back, CcKind.SLEEP, id -> id == 10), "claimed targets are skipped");
		eq(0, WarBattleRules.pickCcTarget(List.of(plain), 0, back, CcKind.SLEEP, id -> false), "an enemy that is neither healer nor back-line threat is not a CC target");
	}

	/** A claim by one caster blocks others until it expires; the holder refreshes; kinds and targets are independent. */
	private static void testClaims()
	{
		final CcClaims c = new CcClaims();
		eq(true, c.claim(1, 50, CcKind.SLEEP, 1000, 7, 3000), "first caster claims");
		eq(false, c.claim(1, 50, CcKind.SLEEP, 1500, 8, 3000), "another caster is blocked while it is live");
		eq(true, c.isHeldByOther(1, 50, CcKind.SLEEP, 1500, 8), "held by other shows for the asker");
		eq(false, c.isHeldByOther(1, 50, CcKind.SLEEP, 1500, 7), "own claim is not 'other'");
		eq(true, c.claim(1, 50, CcKind.SLEEP, 1700, 7, 3000), "the holder refreshes");
		eq(false, c.claim(1, 50, CcKind.SLEEP, 4600, 8, 3000), "the refresh extended the hold");
		eq(true, c.claim(1, 50, CcKind.SLEEP, 4700, 8, 3000), "an expired claim frees itself");
		eq(true, c.claim(1, 50, CcKind.STUN, 4800, 9, 3000), "another kind on the same target is independent");
		eq(true, c.claim(1, 51, CcKind.SLEEP, 4800, 9, 3000), "another target is independent");
		eq(true, c.claim(2, 50, CcKind.SLEEP, 4800, 9, 3000), "the other side's claim is independent");
		c.release(1, 50, CcKind.SLEEP, 1);
		eq(false, c.claim(1, 50, CcKind.SLEEP, 4900, 9, 3000), "a release by a non-holder changes nothing");
		c.release(1, 50, CcKind.SLEEP, 8);
		eq(true, c.claim(1, 50, CcKind.SLEEP, 4900, 9, 3000), "the holder's release frees it");
	}

	/** Threats are enemies targeting our back band; tank with taunt first, else nearest melee; ranged never peel; release rules. */
	private static void testPeel()
	{
		final Fighter healer = f(1, 0, Role.HEALER, -600, 1000, 0, 0);
		final Fighter threat = withTarget(f(50, 1, Role.MELEE, -500, 1000, 0, 0), 1);
		final Fighter other = withTarget(f(51, 1, Role.MELEE, 0, 1000, 0, 0), 5);
		final List<Fighter> th = WarBattleRules.threats(List.of(threat, other, dead(withTarget(f(52, 1, Role.MELEE, 0, 1000, 0, 0), 1))), List.of(healer));
		eq(1, th.size(), "only the live enemy targeting our back band is a threat");
		final Fighter tank = f(2, 0, Role.TANK, 0, 1000, 0, 0);
		final Fighter melee = f(3, 0, Role.MELEE, -450, 1000, 0, 0);
		final Fighter archer = f(4, 0, Role.ARCHER, -500, 1000, 0, 0);
		final List<Fighter> ours = List.of(tank, melee, archer, healer);
		eq(2, WarBattleRules.pickPeeler(threat, ours, Set.of(), Set.of(2)), "a tank with a taunt peels first even when farther");
		eq(3, WarBattleRules.pickPeeler(threat, ours, Set.of(), Set.of()), "without a taunt the nearest melee peels, never the nearer archer");
		eq(3, WarBattleRules.pickPeeler(threat, ours, Set.of(2), Set.of(2)), "a busy tank is skipped");
		eq(0, WarBattleRules.pickPeeler(threat, List.of(archer, healer), Set.of(), Set.of()), "ranged never peel");
		eq(false, WarBattleRules.shouldReleasePeel(threat, List.of(healer)), "keep peeling a live threat on the back band");
		eq(true, WarBattleRules.shouldReleasePeel(dead(threat), List.of(healer)), "release when the threat dies");
		eq(true, WarBattleRules.shouldReleasePeel(null, List.of(healer)), "release when the threat is gone");
		eq(true, WarBattleRules.shouldReleasePeel(withTarget(threat, 5), List.of(healer)), "release when it switches target");
		eq(true, WarBattleRules.shouldReleasePeel(withTarget(f(50, 1, Role.MELEE, 1000, 1000, 0, 0), 1), List.of(healer)), "release when it is beyond range of the back band");
	}

	/** One side empty for 60 s, or the cap, ends the battle. */
	private static void testBattleEnd()
	{
		final List<Fighter> near = List.of(f(1, 0, Role.MELEE, 100, 1000, 0, 0));
		final List<Fighter> far = List.of(f(2, 1, Role.MELEE, 3000, 1000, 0, 0), dead(f(3, 1, Role.MELEE, 0, 1000, 0, 0)));
		eq(1, WarBattleRules.standingWithinRadius(near, 0, 0), "a standing fighter in the radius counts");
		eq(0, WarBattleRules.standingWithinRadius(far, 0, 0), "outside the radius and dead do not");
		long since = WarBattleRules.emptySince(WarBattleRules.NOT_EMPTY, 0, 10_000);
		eq(10_000L, since, "the empty clock starts when the side empties");
		since = WarBattleRules.emptySince(since, 0, 20_000);
		eq(10_000L, since, "and keeps its start");
		eq(WarBattleRules.NOT_EMPTY, WarBattleRules.emptySince(since, 1, 30_000), "someone returns, the clock resets");
		final long cap = WarBattleRules.DEFAULT_CAP_MILLIS;
		eq(false, WarBattleRules.isOver(69_999, 0, cap, 10_000, WarBattleRules.NOT_EMPTY), "empty under 60 s is not over");
		eq(true, WarBattleRules.isOver(70_000, 0, cap, 10_000, WarBattleRules.NOT_EMPTY), "empty for 60 s is over");
		eq(true, WarBattleRules.isOver(70_000, 0, cap, WarBattleRules.NOT_EMPTY, 10_000), "either side");
		eq(false, WarBattleRules.isOver(cap - 1, 0, cap, WarBattleRules.NOT_EMPTY, WarBattleRules.NOT_EMPTY), "both present, before the cap");
		eq(true, WarBattleRules.isOver(cap, 0, cap, WarBattleRules.NOT_EMPTY, WarBattleRules.NOT_EMPTY), "past the cap is over");
	}

	/** The clan temperament maps to a clamped boldness; party-chat orders are whole-line matches. */
	private static void testTemperamentAndOrders()
	{
		eq(true, WarBattleRules.temperamentShift("PEACEFUL") < 0, "peaceful clans are more careful");
		eq(true, WarBattleRules.temperamentShift("BLOODTHIRSTY") > WarBattleRules.temperamentShift("AGGRESSIVE"), "bloodthirsty is bolder than aggressive");
		eq(true, Math.abs(WarBattleRules.temperamentShift("BLOODTHIRSTY")) <= WarBattleRules.MAX_TEMPERAMENT_SHIFT, "no temperament passes the clamp");
		eq(0.0, WarBattleRules.temperamentShift("nonsense"), "an unknown name shifts nothing");
		eq(Stance.ENGAGE, WarBattleRules.parseOrder(" Push "), "push is ENGAGE");
		eq(Stance.HOLD, WarBattleRules.parseOrder("HOLD"), "hold is HOLD");
		eq(Stance.FALL_BACK, WarBattleRules.parseOrder("fall   back"), "fall back is FALL_BACK");
		eq(true, WarBattleRules.parseOrder("hold the door") == null, "a longer line is chat");
		eq(true, WarBattleRules.parseOrder(null) == null, "null is no order");
	}

	/** The trailing window sums only what is inside it; the median takes the middle. */
	private static void testWindowAndMedian()
	{
		final WarBattleRules.Window w = new WarBattleRules.Window(10_000);
		w.add(1_000, 100);
		w.add(5_000, 50);
		w.add(9_000, 25);
		eq(175.0, w.sum(9_500, 10_000), "all three inside ten seconds");
		eq(75.0, w.sum(9_500, 5_000), "only the last two inside five seconds");
		eq(75.0, w.sum(12_000, 10_000), "the first has aged out of the ring");
		eq(0.0, w.sum(30_000, 10_000), "everything aged out");
		eq(0L, WarBattleRules.median(List.of()), "no values, no median");
		eq(5L, WarBattleRules.median(List.of(9L, 1L, 5L)), "odd count takes the middle");
		eq(4L, WarBattleRules.median(List.of(2L, 6L, 1L, 9L)), "even count takes the mean of the middle two");
	}

	/** A healer's approach to a far patient stops in range and short of the enemy; a rout runs away from the enemy's centre. */
	private static void testApproachAndRout()
	{
		final List<Fighter> none = List.of();
		double[] p = WarBattleRules.approachPoint(0, 0, 1000, 0, 600, 100, none);
		eq(true, (p != null) && (p[0] >= 400) && (p[0] <= 450) && (p[1] == 0), "no enemy: it walks until the patient is in cast range");
		eq(true, WarBattleRules.approachPoint(0, 0, 500, 0, 600, 100, none) == null, "already in range: nothing to approach");
		final List<Fighter> wall = List.of(f(9, 1, Role.MELEE, 700, 1000, 0, 0));
		p = WarBattleRules.approachPoint(0, 0, 1000, 0, 200, 100, wall);
		eq(true, (p != null) && (p[0] <= (700 - 100 - WarBattleRules.HEALER_APPROACH_MARGIN)) && (p[0] > 0), "an enemy in the way: it stops short of reach plus margin");
		eq(true, WarBattleRules.approachPoint(0, 0, 1000, 0, 200, 100, List.of(f(9, 1, Role.MELEE, 120, 1000, 0, 0))) == null, "an enemy right ahead: no safe step, it holds");
		eq(true, WarBattleRules.approachPoint(0, 0, 1000, 0, 200, 100, List.of(dead(f(9, 1, Role.MELEE, 700, 1000, 0, 0)))) [0] > 700, "a dead enemy does not block");

		final double[] away = WarBattleRules.routPoint(100, 0, 0, 0, 800);
		eq(true, (Math.abs(away[0] - 900) < 1e-6) && (Math.abs(away[1]) < 1e-6), "rout destination is on the far side from the enemy centre");
		eq(true, WarBattleRules.routPoint(5, 5, 5, 5, 800)[0] == 805, "on the enemy centre it still picks a direction");
		final double[] c = WarBattleRules.centre(List.of(f(1, 1, Role.MELEE, 100, 1000, 0, 0), f(2, 1, Role.MELEE, 300, 1000, 0, 0), dead(f(3, 1, Role.MELEE, 9000, 1000, 0, 0))));
		eq(true, (c != null) && (c[0] == 200), "centre counts standing enemies only");
		eq(true, WarBattleRules.centre(none) == null, "no enemies, no centre");
		eq(true, WarBattleRules.enemyWithin(List.of(f(1, 1, Role.MELEE, 800, 1000, 0, 0)), 0, 0, 900), "an enemy at 800 is within 900");
		eq(false, WarBattleRules.enemyWithin(List.of(f(1, 1, Role.MELEE, 1000, 1000, 0, 0)), 0, 0, 900), "an enemy at 1000 is not");
	}

	/** Dead fighters and routed parties are let go by the rules, not held to the cap. */
	private static void testEarlyRelease()
	{
		eq(false, WarBattleRules.shouldReleaseDead(Stance.ENGAGE, 5000, true), "an engaged party keeps its dead for a rez, however far");
		eq(false, WarBattleRules.shouldReleaseDead(Stance.HOLD, 5000, true), "a holding party keeps them");
		eq(false, WarBattleRules.shouldReleaseDead(Stance.REGROUP, 800, true), "a regrouping party keeps a body within rez reach");
		eq(true, WarBattleRules.shouldReleaseDead(Stance.FALL_BACK, 901, true), "a falling-back party drops a body beyond rez reach");
		eq(true, WarBattleRules.shouldReleaseDead(Stance.ROUT, 0, true), "a routed party drops every body");
		eq(true, WarBattleRules.shouldReleaseDead(Stance.HOLD, 0, false), "no resurrector standing on the side, no rez");
		eq(false, WarBattleRules.shouldReleaseRouted(10_000, 0, 100), "a fresh rout nearby is not released yet");
		eq(true, WarBattleRules.shouldReleaseRouted(10_000, 0, WarBattleRules.BATTLE_RADIUS + 1), "beyond the battle radius it is released");
		eq(true, WarBattleRules.shouldReleaseRouted(WarBattleRules.ROUT_RELEASE_MILLIS, 0, 100), "30 s after the rout it is released");
	}

	/** Front-band melee: the focus within 300 of it, else the nearest standing enemy in front of it (toward the enemy), else the focus. */
	private static void testMeleeTarget()
	{
		final Fighter self = f(1, 0, Role.MELEE, 0, 1000, 1000, 0); // at x = 0, facing +x
		final Fighter nearFocus = f(10, 1, Role.MELEE, 250, 1000, 1000, 0);
		final Fighter farFocus = f(11, 1, Role.NUKER, 900, 1000, 1000, 0);
		final Fighter closeEnemy = f(12, 1, Role.MELEE, 120, 1000, 1000, 0);
		final Fighter behind = f(13, 1, Role.MELEE, -50, 1000, 1000, 0);
		eq(10, WarBattleRules.pickMeleeTarget(self, nearFocus, List.of(nearFocus, closeEnemy), 1, 0), "the focus within 300 is taken even with a nearer enemy");
		eq(12, WarBattleRules.pickMeleeTarget(self, farFocus, List.of(farFocus, closeEnemy), 1, 0), "a focus out of reach: the nearest enemy in front");
		eq(11, WarBattleRules.pickMeleeTarget(self, farFocus, List.of(farFocus, behind), 1, 0), "an enemy behind is not picked, the focus stays");
		eq(12, WarBattleRules.pickMeleeTarget(self, farFocus, List.of(farFocus, dead(f(14, 1, Role.MELEE, 60, 1000, 1000, 0)), closeEnemy), 1, 0), "the dead are skipped");
		eq(0, WarBattleRules.pickMeleeTarget(self, null, List.of(behind), 1, 0), "no focus and nobody in front: none");
	}

	/** The estimates the opening damage uses: the server's magic damage base and the cast cycle (cast time or reuse, whichever is longer). */
	private static void testEstimates()
	{
		eq(true, near(WarBattleRules.estimatedCastDamage(10000, 100, 500), 91 * 100 * 100 / 500.0), "cast damage = 91 x sqrt(M.Atk) x power / M.Def");
		eq(true, near(WarBattleRules.castCycleSeconds(2000, 1000), 2.0), "the cast time sets the cycle when it is longer");
		eq(true, near(WarBattleRules.castCycleSeconds(1000, 6000), 6.0), "the reuse sets the cycle when it is longer");
	}

	/** A player-led party is never routed by the commander: ROUT becomes FALL_BACK; everything else is unchanged. */
	private static void testPlayerLedNeverRouts()
	{
		eq(Stance.FALL_BACK, WarBattleRules.commanderStance(Stance.ROUT, true), "player-led: rout becomes fall back");
		eq(Stance.ROUT, WarBattleRules.commanderStance(Stance.ROUT, false), "bot-led: rout stays");
		eq(Stance.ENGAGE, WarBattleRules.commanderStance(Stance.ENGAGE, true), "player-led: other stances unchanged");
	}

	private static boolean near(double a, double b)
	{
		return Math.abs(a - b) < 1e-6;
	}

	private static void eq(Object expected, Object actual, String what)
	{
		checks++;
		if (!expected.equals(actual))
		{
			failures++;
			System.out.println("FAIL: " + what + " (expected " + expected + ", got " + actual + ")");
		}
	}
}
