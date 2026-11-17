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
import java.util.Set;

import org.l2jmobius.gameserver.livingpop.ClassPath;
import org.l2jmobius.gameserver.livingpop.ColdSeedPlan;
import org.l2jmobius.gameserver.livingpop.GearRules;
import org.l2jmobius.gameserver.livingpop.LivingGear;
import org.l2jmobius.gameserver.livingpop.PhaseSnapshot;

/**
 * Phase snapshots: the phase file's parser (wrong lines give plain errors), the band by bot id (the same id always the same band),
 * the level in the band, the class advanced along the settled class path, and the adena.
 */
public class PhaseSnapshotTest
{
	private static int checks;
	private static int failures;

	private static final List<String> EXAMPLE = List.of("# a comment", "15% level 40-52 grade C", "60% level 20-39 grade D  # most bots", "", "25% level 1-19 grade NG", "adena per level 2000");

	public static void main(String[] args)
	{
		parsing();
		bands();
		classesAndLevels();
		roles();
		System.out.println(checks + " checks, " + failures + " failures");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	private static void parsing()
	{
		final PhaseSnapshot.Parsed good = PhaseSnapshot.parse(EXAMPLE, 80);
		check("the example reads", (good.plan() != null) && good.errors().isEmpty());
		check("three bands in file order", good.plan().bands().size() == 3 && good.plan().bands().get(0).equals(new PhaseSnapshot.Band(15, 40, 52, 2)) && good.plan().bands().get(2).equals(new PhaseSnapshot.Band(25, 1, 19, 0)));
		check("adena per level", good.plan().adenaPerLevel() == 2000L);
		check("no adena line is 0", PhaseSnapshot.parse(List.of("100% level 1-10 grade ng"), 80).plan().adenaPerLevel() == 0L);

		expectError("a line that is no band", List.of("half the bots at level 40"), "Line 1", "not a band");
		expectError("an unknown grade", List.of("50% level 20-39 grade Z"), "Line 1", "unknown grade");
		expectError("a level above the maximum", List.of("50% level 20-90 grade D"), "Line 1", "levels must run from 1 to 80");
		expectError("levels the wrong way round", List.of("50% level 39-20 grade D"), "Line 1", "low to high");
		expectError("a grade the lowest level cannot wear", List.of("# x", "50% level 20-39 grade C"), "Line 2", "cannot be worn at level 20");
		expectError("shares above 100", List.of("60% level 1-19 grade NG", "60% level 20-39 grade D"), "120 percent", "more than 100");
		expectError("an empty file", List.of("# nothing"), "no band", "no band");
		expectError("two adena lines", List.of("100% level 1-19 grade NG", "adena per level 1", "adena per level 2"), "Line 3", "twice");
		check("a wrong file gives no plan", PhaseSnapshot.parse(List.of("nonsense"), 80).plan() == null);
		check("every wrong line is reported", PhaseSnapshot.parse(List.of("nonsense", "50% level 1-10 grade Q"), 80).errors().size() == 2);
	}

	private static void bands()
	{
		final PhaseSnapshot.Plan plan = PhaseSnapshot.parse(EXAMPLE, 80).plan();
		final int[] counts = new int[3];
		boolean same = true;
		boolean inRange = true;
		int differs = 0;
		for (long id = 1; id <= 20_000; id++)
		{
			final PhaseSnapshot.Band band = PhaseSnapshot.bandOf(plan, id, 0L);
			same &= band == PhaseSnapshot.bandOf(plan, id, 0L);
			counts[plan.bands().indexOf(band)]++;
			final PhaseSnapshot.Result result = PhaseSnapshot.assign(plan, id, "Somebody", 0, 0L);
			inRange &= (result.level() >= band.minLevel()) && (result.level() <= band.maxLevel());
			if (PhaseSnapshot.bandOf(plan, id, 7L) != band)
			{
				differs++;
			}
		}
		check("the same id and seed give the same band", same);
		check("the band shares come out near 15, 60 and 25 percent", near(counts[0] / 200.0, 15) && near(counts[1] / 200.0, 60) && near(counts[2] / 200.0, 25));
		check("every level lies in its band", inRange);
		check("another seed gives another split", differs > 1000);
		final PhaseSnapshot.Plan half = PhaseSnapshot.parse(List.of("50% level 20-39 grade D"), 80).plan();
		int left = 0;
		for (long id = 1; id <= 10_000; id++)
		{
			left += (PhaseSnapshot.assign(half, id, "Somebody", 0, 0L) == null) ? 1 : 0;
		}
		check("the share the file leaves out stays level 1 (no result)", near(left / 100.0, 50));
	}

	private static void classesAndLevels()
	{
		final long id = 12;
		check("a level 10 fighter is still a base class", ClassPath.tier(PhaseSnapshot.classAt(0, 10, id, "Somebody")) == 0);
		check("a level 20 fighter has made the first change", ClassPath.tier(PhaseSnapshot.classAt(0, 20, id, "Somebody")) == 1);
		check("a level 45 fighter has made two", ClassPath.tier(PhaseSnapshot.classAt(0, 45, id, "Somebody")) == 2);
		check("a level 78 fighter has made three", ClassPath.tier(PhaseSnapshot.classAt(0, 78, id, "Somebody")) == 3);
		boolean onPath = true;
		for (int start : new int[] { 0, 10, 18, 25, 31, 38, 44, 49, 53 })
		{
			for (long botId = 1; botId <= 200; botId++)
			{
				final int atLevel = PhaseSnapshot.classAt(start, 80, botId, "Somebody");
				// the class it reaches is the end of the path it would settle on at birth, and it descends from the starting class
				onPath &= (atLevel == ClassPath.gearClass(start, botId)) && descendsFrom(atLevel, start);
				onPath &= PhaseSnapshot.classAt(start, 30, botId, "Somebody") == ClassPath.next(start, botId);
			}
		}
		check("the class is always on the bot's own path", onPath);
		check("the owner's bot keeps its fixed path (Gladiator at 45, Duelist at 78)", ColdSeedPlan.is(ColdSeedPlan.OWNER, "aiSateriok") && (PhaseSnapshot.classAt(0, 45, 5, "aiSateriok") == 2) && (PhaseSnapshot.classAt(0, 78, 5, "aiSateriok") == 88));
		check("a level 1 band leaves the class alone", PhaseSnapshot.classAt(18, 5, 3, "Somebody") == 18);

		final PhaseSnapshot.Plan plan = PhaseSnapshot.parse(List.of("100% level 40-52 grade C", "adena per level 2000"), 80).plan();
		final PhaseSnapshot.Result result = PhaseSnapshot.assign(plan, 99, "Somebody", 25, 0L);
		check("adena is the rate times the level", result.adena() == (2000L * result.level()));
		check("the grade is the band's", result.band().grade() == 2);
		check("a mystic at 40-52 has a second class", ClassPath.tier(result.classId()) == 2);
	}

	private static void roles()
	{
		// the role a phased bot is dressed for comes from its advanced class, so a knight line is a tank and a Wizard line a mage
		final int knight = PhaseSnapshot.classAt(0, 45, 1, "x");
		final int wizardStart = 10;
		final LivingGear.Fit mage = new LivingGear.Fit("ROBE", Set.of("BLUNT"), true, false, 1);
		final LivingGear.Fit fighter = new LivingGear.Fit("HEAVY", Set.of("SWORD"), false, true, 1);
		check("a mystic's role is a mage or a healer", Set.of(GearRules.Role.MAGE, GearRules.Role.HEALER).contains(GearRules.wearer(PhaseSnapshot.classAt(wizardStart, 45, 1, "x"), mage, false).role()));
		check("a tank class is dressed as a tank", GearRules.wearer(5, fighter, ClassPath.tank(5)).role() == GearRules.Role.TANK);
		check("a fighter that is no tank wears heavy", !ClassPath.tank(2) && (GearRules.wearer(2, fighter, false).role() == GearRules.Role.HEAVY));
		check("the level 45 class comes from the fighter tree", (knight > 0) && descendsFrom(knight, 0));
	}

	private static boolean descendsFrom(int classId, int start)
	{
		int current = classId;
		for (int step = 0; step < 6 && current >= 0; step++)
		{
			if (current == start)
			{
				return true;
			}
			current = ClassPath.parent(current);
		}
		return false;
	}

	private static void expectError(String name, List<String> lines, String... pieces)
	{
		final PhaseSnapshot.Parsed parsed = PhaseSnapshot.parse(lines, 80);
		final String all = String.join(" | ", parsed.errors());
		boolean ok = (parsed.plan() == null) && !parsed.errors().isEmpty();
		for (String piece : pieces)
		{
			ok &= all.contains(piece);
		}
		check(name + " -> " + all, ok);
	}

	private static boolean near(double a, double b)
	{
		return Math.abs(a - b) < 2.0;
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
