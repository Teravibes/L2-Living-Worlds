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

		check("no spread, room left: no death", HotFightRules.deathChance(1000, 500, 0, 0, 0) == 0.0);
		check("no spread, no room: death", HotFightRules.deathChance(400, 500, 0, 0, 0) == 1.0);
		check("taken equal to HP: about a coin flip", Math.abs(HotFightRules.deathChance(500, 500, 100 * 100, 0, 0) - 0.5) < 0.001);
		check("potions lower the death chance", HotFightRules.deathChance(500, 600, 100 * 100, 0, 300) < HotFightRules.deathChance(500, 600, 100 * 100, 0, 0));
		check("its own heals count", HotFightRules.deathChance(500, 600, 100 * 100, 300, 0) < 0.03);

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

		check("finish first whatever the odds", HotFightRules.danger(0.9, true, true, true, true, v2) == Danger.FINISH);
		check("good odds: fight on", HotFightRules.danger(0.01, false, true, true, true, v2) == Danger.FIGHT_ON);
		check("bad odds with a heal ready: heal", HotFightRules.danger(0.1, false, true, true, true, v2) == Danger.HEAL);
		check("bad odds, no heal: drink", HotFightRules.danger(0.1, false, false, true, true, v2) == Danger.DRINK);
		check("past the run line: run", HotFightRules.danger(0.5, false, false, true, true, v2) == Danger.RUN);
		check("past the run line, no way out: drink", HotFightRules.danger(0.5, false, false, true, false, v2) == Danger.DRINK);
		check("past the run line, no way out, nothing to drink: fight on", HotFightRules.danger(0.5, false, false, false, false, v2) == Danger.FIGHT_ON);

		check("experience a second counts the walk", HotFightRules.expPerSecond(1000, 5000, 5000) == 100);

		check("phase 2 defaults: search after 20 s, skill value on", (v2.searchSeconds() == 20) && v2.skillValue());
		check("search seconds kept in bounds", new Settings(Mode.V2, 0.02, 0.25, 1, false).searchSeconds() == 5);
		check("near its spot, not long idle: wait", HotFightRules.hold(5_000, 20, 100) == Hold.WAIT);
		check("far from its spot: walk back", HotFightRules.hold(5_000, 20, 900) == Hold.RETURN);
		check("idle past the search time: search", HotFightRules.hold(20_000, 20, 900) == Hold.SEARCH);
		check("two runs: stay", HotFightRules.leaveSpot(2, 4) == null);
		check("three runs: leave", HotFightRules.leaveSpot(3, 0) != null);
		check("five refused scans: leave", HotFightRules.leaveSpot(0, 5) != null);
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
