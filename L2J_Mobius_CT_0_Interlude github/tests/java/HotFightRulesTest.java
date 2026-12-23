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

import org.l2jmobius.gameserver.livingpop.HotFightRules;
import org.l2jmobius.gameserver.livingpop.HotFightRules.Danger;
import org.l2jmobius.gameserver.livingpop.HotFightRules.Hold;
import org.l2jmobius.gameserver.livingpop.HotFightRules.Mode;
import org.l2jmobius.gameserver.livingpop.HotFightRules.Settings;

/**
 * Hot hunting 2.0's rules ({@link HotFightRules}): the mode switch, the death chance, potions over a fight, the pick and rest lines, when MP
 * is worth sitting for, and the danger order. Pure.
 */
public class HotFightRulesTest
{
	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		check("Classic by default", !HotFightRules.settings().v2());
		check("V2 parsed in any case", HotFightRules.parseMode("v2") == Mode.V2);
		check("anything else is Classic", (HotFightRules.parseMode("new") == Mode.CLASSIC) && (HotFightRules.parseMode(null) == Mode.CLASSIC));
		check("run risk never below pick risk", new Settings(Mode.V2, 0.3, 0.1).runRisk() == 0.3);

		check("no spread, room left: almost no death", HotFightRules.deathChance(1000, 500, 0, 0, 0) < 0.01);
		check("no spread, no room: likely death", HotFightRules.deathChance(400, 500, 0, 0, 0) > 0.6);
		check("taken equal to HP: about a coin flip", Math.abs(HotFightRules.deathChance(500, 500, 100 * 100, 0, 0) - 0.5) < 0.001);
		check("potions lower the death chance", HotFightRules.deathChance(500, 600, 100 * 100, 0, 300) < HotFightRules.deathChance(500, 600, 100 * 100, 0, 0));
		check("its own heals count", HotFightRules.deathChance(500, 600, 100 * 100, 300, 0) < (HotFightRules.deathChance(500, 600, 100 * 100, 0, 0) / 2));
		// FPC-764: a fight's damage is never surer than SPREAD_FLOOR of itself, and potions are a reserve, not the plan.
		check("spread floor: no spread given still leaves doubt near the edge", HotFightRules.deathChance(1000, 900, 0, 0, 0) > 0.3);
		check("spread floor: a cheap fight stays safe", HotFightRules.deathChance(1000, 200, 0, 0, 0) < 0.001);
		final HotFightRules.Settings pick = new HotFightRules.Settings(HotFightRules.Mode.V2, 0.02, 0.25);
		check("bare pick: safe with potions and without", HotFightRules.mayPick(0.0, 0.05, pick));
		check("bare pick: a fight only potions win is refused", !HotFightRules.mayPick(0.0, 0.40, pick));
		check("bare pick: the potion line still holds", !HotFightRules.mayPick(0.05, 0.05, pick));
		// FPC-765: runs only from slower monsters, and not twice from the same one in RUN_AGAIN_MS.
		check("outruns a slower monster", HotFightRules.outruns(126, 100));
		check("does not outrun an equal one", !HotFightRules.outruns(126, 126));
		check("no second run from the same monster soon", !HotFightRules.mayRunAgain(5_000L, true));
		check("a second run from another monster", HotFightRules.mayRunAgain(5_000L, false));
		check("a second run from the same monster later", HotFightRules.mayRunAgain(HotFightRules.RUN_AGAIN_MS, true));
		// FPC-771: kiting only from monsters it outruns, more steps from clearly slower ones.
		check("no steps back from a monster as fast", HotFightRules.kiteSteps(126, 126) == 0);
		check("usual steps back from a slightly slower one", HotFightRules.kiteSteps(126, 110) == HotFightRules.KITE_STEPS);
		check("more steps back from a clearly slower one", HotFightRules.kiteSteps(126, 70) == HotFightRules.KITE_STEPS_SLOW);

		check("no potions, no heal", HotFightRules.potionHeal(20, 15, 0, 60) == 0);
		check("a 10 s fight drinks one", HotFightRules.potionHeal(20, 15, 5, 10) == (20 * 10));
		check("a 60 s fight drinks six", HotFightRules.potionHeal(20, 15, 10, 60) == Math.min(6 * 20 * 15, 20 * 60));
		check("it cannot drink more than it carries", HotFightRules.potionHeal(20, 15, 2, 60) == (2 * 20 * 15));

		final Settings v2 = new Settings(Mode.V2, 0.02, 0.25);
		check("a 1% fight may be picked", HotFightRules.mayPick(0.01, v2));
		check("a 3% fight may not", !HotFightRules.mayPick(0.03, v2));
		check("rest first when only a rested fight is allowed", HotFightRules.restFirst(false, true));
		check("no rest when a fight is allowed now", !HotFightRules.restFirst(true, true));
		check("no rest when nothing is allowed even rested", !HotFightRules.restFirst(false, false));

		check("the most careful stands at 98%", HotFightRules.restLine(0) == HotFightRules.REST_LINE_MAX);
		check("the boldest stands at 92%", Math.abs(HotFightRules.restLine(100) - HotFightRules.REST_LINE_MIN) < 1e-9);
		check("a middling one in between", (HotFightRules.restLine(50) > 0.92) && (HotFightRules.restLine(50) < 0.98));

		check("a fighter whose fight barely slows without MP does not sit for it", !HotFightRules.mpMatters(10_000, 12_000, false));
		check("a caster whose fight doubles does", HotFightRules.mpMatters(10_000, 20_000, false));
		check("a stalemate without MP always does", HotFightRules.mpMatters(10_000, 0, true));

		check("a monster with 10% of a 20 s fight left is being finished", HotFightRules.finishing(0.1, 20_000));
		check("one with half a 20 s fight left is not", !HotFightRules.finishing(0.5, 20_000));

		// danger(death with no potion, after its heal, with a potion drunk now, finishing, heal worth it, potion off reuse, may run, settings)
		check("finishing at low odds: finish", HotFightRules.danger(0.05, 1, 1, true, true, true, true, v2) == Danger.FINISH);
		check("finishing past the run line with a potion ready: drink (FPC-739)", HotFightRules.danger(0.9, 1, 1, true, true, true, true, v2) == Danger.DRINK);
		check("finishing past the run line, no potion ready: finish, never run", HotFightRules.danger(0.9, 1, 1, true, true, false, true, v2) == Danger.FINISH);
		check("finish window open at its start (FPC-739)", HotFightRules.finishWindow(0));
		check("finish window open at 2.5 s", HotFightRules.finishWindow(2500));
		check("finish window shut after 2.5 s", !HotFightRules.finishWindow(2501));
		check("finish window shut for a clock gone back", !HotFightRules.finishWindow(-1));
		check("good odds without a potion: fight on", HotFightRules.danger(0.01, 1, 1, false, true, true, true, v2) == Danger.FIGHT_ON);
		check("bad odds, a heal that helps: heal", HotFightRules.danger(0.1, 0.05, 0.05, false, true, true, true, v2) == Danger.HEAL);
		check("bad odds, no heal, a potion that helps: drink", HotFightRules.danger(0.1, 1, 0.05, false, false, true, true, v2) == Danger.DRINK);
		check("past the run line, a potion brings it under: drink, not run", HotFightRules.danger(0.5, 1, 0.2, false, false, true, true, v2) == Danger.DRINK);
		check("past the run line, nothing helps: run", HotFightRules.danger(0.5, 0.4, 0.4, false, true, true, true, v2) == Danger.RUN);
		check("potion on its reuse in a lethal fight: run, not count the potion", HotFightRules.danger(0.5, 1, 1, false, false, false, true, v2) == Danger.RUN);
		check("potion on its reuse that comes off in time: fight on, not run (FPC-723)", HotFightRules.danger(0.5, 1, 0.1, false, false, false, true, v2) == Danger.FIGHT_ON);
		check("past the run line, no way out: drink", HotFightRules.danger(0.5, 1, 0.4, false, false, true, false, v2) == Danger.DRINK);
		check("past the run line, no way out, nothing to drink: fight on", HotFightRules.danger(0.5, 1, 1, false, false, false, false, v2) == Danger.FIGHT_ON);

		check("a heal bigger than the damage during its cast is worth it", HotFightRules.healWorth(500, 100, 400, 1000));
		check("a heal it would die before finishing is not", !HotFightRules.healWorth(500, 380, 400, 1000));
		check("a heal smaller than the damage during its cast is not", !HotFightRules.healWorth(100, 150, 800, 1000));
		check("a heal on nearly full HP is not", !HotFightRules.healWorth(500, 50, 900, 1000));

		check("a monster beside the run's middle is near it", HotFightRules.segmentDistance(0, 0, 300, 0, 150, 100) == 100);
		check("one past the run's end is measured from the end", HotFightRules.segmentDistance(0, 0, 300, 0, 400, 0) == 100);
		check("archer steps back sooner than a mage", HotFightRules.archerTrigger(500, 80) == 252);
		check("a short bow never under the mage's trigger", HotFightRules.archerTrigger(200, 80) == 160);

		composeChecks();

		check("experience a second counts the walk", HotFightRules.expPerSecond(1000, 5000, 5000) == 100);

		check("phase 2 defaults: search after 20 s, skill value on", (v2.searchSeconds() == 20) && v2.skillValue());
		check("search seconds kept in bounds", new Settings(Mode.V2, 0.02, 0.25, 1, false).searchSeconds() == 5);
		check("near its spot, not long idle: wait", HotFightRules.hold(5_000, 20, 100) == Hold.WAIT);
		check("far from its spot: walk back", HotFightRules.hold(5_000, 20, 900) == Hold.RETURN);
		check("idle past the search time: search", HotFightRules.hold(20_000, 20, 900) == Hold.SEARCH);
		check("two runs: stay", HotFightRules.leaveSpot(2, 4, 5) == null);
		check("three runs: leave", HotFightRules.leaveSpot(3, 0, 0) != null);
		check("five refused scans: leave", HotFightRules.leaveSpot(0, 5, 0) != null);
		check("six empty searches: leave", HotFightRules.leaveSpot(0, 0, 6) != null);
		check("five empty searches: stay", HotFightRules.leaveSpot(0, 0, 5) == null);
		check("archer at 100 with a 500 bow steps 300", HotFightRules.archerStep(100, 500, 80, 300) == 300);
		check("archer at 160 steps to 420", HotFightRules.archerStep(160, 500, 80, 300) == 260);
		check("archer already near its reach: no step", HotFightRules.archerStep(350, 500, 80, 300) == 0);
		check("a free skill is valued by its cast time", HotFightRules.skillValue(1000, 1000, 0, 5) == 1000);
		check("MP counts as rest time", HotFightRules.skillValue(1000, 1000, 50, 10) == 1000 * 1000 / 6000.0);
		check("a big cheap nuke beats a small free one only when its rest pays", HotFightRules.skillValue(3000, 1500, 100, 10) < HotFightRules.skillValue(1000, 1000, 0, 10));
		check("no regen: an MP skill is worth nothing", HotFightRules.skillValue(1000, 1000, 10, 0) == 0);
		check("no damage, no value", HotFightRules.skillValue(0, 1000, 0, 10) == 0);

		System.out.println(checks + " checks, " + failures + " failed");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	/** A monster type's fights for compose: one alone takes 10 s and 100 MP (30 s at no MP left), a pack of 3 takes 20 s and 300 MP. */
	private static HotFightRules.Fights fake(double hpPerFight)
	{
		return new HotFightRules.Fights()
		{
			@Override
			public HotFightRules.Leg alone(double mp)
			{
				return (mp >= 100) ? new HotFightRules.Leg(10_000, false, 100, hpPerFight, 0, 0) : new HotFightRules.Leg(30_000, false, 0, hpPerFight * 3, 0, 0);
			}

			@Override
			public HotFightRules.Leg together(int size, double mp)
			{
				return (mp >= 300) ? new HotFightRules.Leg(20_000, false, 300, hpPerFight * 2, 0, 0) : null;
			}
		};
	}

	private static void composeChecks()
	{
		final HotFightRules.Fights wolf = fake(100);
		final HotFightRules.Total packFull = HotFightRules.compose(java.util.List.of(new HotFightRules.Part(wolf, 3, 1)), 300);
		check("a pack it can afford is fought together", packFull.ms() == 20_000);
		final HotFightRules.Total packLow = HotFightRules.compose(java.util.List.of(new HotFightRules.Part(wolf, 3, 1)), 150);
		check("a low MP pack of 3 is fought one by one, not as one monster", packLow.ms() > 30_000);
		check("the low MP pack costs far more HP than one monster", packLow.taken() > (3 * 100));
		final HotFightRules.Total two = HotFightRules.compose(java.util.List.of(new HotFightRules.Part(wolf, 1, 1), new HotFightRules.Part(wolf, 1, 1)), 150);
		check("MP spent on the first leaves the second at its no-MP fight", two.ms() == (10_000 + 30_000));
		check("MP left is carried", two.mpLeft() == 50);
		final HotFightRules.Total hurt = HotFightRules.compose(java.util.List.of(new HotFightRules.Part(wolf, 1, 0.5)), 300);
		check("a half dead monster is half a fight", hurt.ms() == 5_000);
		final HotFightRules.Total waiting = HotFightRules.compose(java.util.List.of(new HotFightRules.Part(wolf, 1, 1), new HotFightRules.Part(wolf, 1, 1)), 1000);
		check("the second monster hits it while it fights the first", waiting.taken() == (100 + 100 + 100));
		partyChecks(wolf);
	}

	private static void partyChecks(HotFightRules.Fights wolf)
	{
		final java.util.List<HotFightRules.Fights> two = java.util.List.of(wolf, wolf);
		final java.util.List<HotFightRules.Mate> swingers = java.util.List.of(new HotFightRules.Mate(true, 1000), new HotFightRules.Mate(true, 1000));
		final HotFightRules.Total pair = HotFightRules.composeParty(swingers, 0, java.util.List.of(new HotFightRules.PartyPart(two, 1, 1)));
		check("two swinging members kill a monster twice as fast", pair.ms() == 5_000);
		check("the holder takes the hits of the shorter fight", pair.taken() == 50);
		final java.util.List<HotFightRules.Mate> withHealer = java.util.List.of(new HotFightRules.Mate(true, 1000), new HotFightRules.Mate(false, 1000));
		final HotFightRules.Total healerParty = HotFightRules.composeParty(withHealer, 0, java.util.List.of(new HotFightRules.PartyPart(two, 1, 1)));
		check("a healer does not add to the kill rate", healerParty.ms() == 10_000);
		final java.util.List<HotFightRules.Mate> nobody = java.util.List.of(new HotFightRules.Mate(false, 1000), new HotFightRules.Mate(false, 1000));
		check("nobody swinging is a stalemate", HotFightRules.composeParty(nobody, 0, java.util.List.of(new HotFightRules.PartyPart(two, 1, 1))).stalemate());
		final java.util.List<HotFightRules.Mate> lowMp = java.util.List.of(new HotFightRules.Mate(true, 1000), new HotFightRules.Mate(true, 150));
		final HotFightRules.Total split = HotFightRules.composeParty(lowMp, 0, java.util.List.of(new HotFightRules.PartyPart(two, 3, 1)));
		final HotFightRules.Total together = HotFightRules.composeParty(swingers, 0, java.util.List.of(new HotFightRules.PartyPart(two, 3, 1)));
		check("a pack both afford is fought together", together.ms() == 10_000);
		check("a pack one swinging member cannot afford is fought one by one", split.ms() > together.ms());
		final java.util.List<HotFightRules.Mate> lowHealer = java.util.List.of(new HotFightRules.Mate(true, 1000), new HotFightRules.Mate(false, 150));
		check("a healer's MP does not split the pack", HotFightRules.composeParty(lowHealer, 0, java.util.List.of(new HotFightRules.PartyPart(two, 3, 1))).ms() == 20_000);
		final HotFightRules.Total queued = HotFightRules.composeParty(swingers, 1, java.util.List.of(new HotFightRules.PartyPart(two, 1, 1), new HotFightRules.PartyPart(two, 1, 1)));
		check("the second monster hits the holder while the party kills the first", queued.taken() == (50 + 50 + 50));
		check("a healer with no MP and no regen heals nothing", HotFightRules.healerPerSecond(300, 3000, 50, 0, 0, 30_000) == 0);
		check("a healer heals only as many casts as its MP pays for", HotFightRules.healerPerSecond(300, 3000, 50, 100, 0, 30_000) == ((2 * 300) / 30.0));
		check("a full healer heals at its pace", HotFightRules.healerPerSecond(300, 3000, 50, 1000, 0, 30_000) == ((10 * 300) / 30.0));
		check("its regen over the fight pays for more", HotFightRules.healerPerSecond(300, 3000, 50, 0, 5, 30_000) == ((3 * 300) / 30.0));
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
