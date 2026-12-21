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

import java.nio.file.Files;
import java.nio.file.Path;

import org.l2jmobius.gameserver.livingpop.HotFightLearning;
import org.l2jmobius.gameserver.livingpop.HotFightLearning.Stat;

/**
 * Hot hunting 2.0's fight book corrected by real fights ({@link HotFightLearning}, FPC-720): one fight's ratio, the blend of a type's
 * ratio with the bot's over all fights, its limits, and the file that keeps it over a restart.
 */
public class HotFightLearningTest
{
	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args) throws Exception
	{
		check("a fight that cost what the book said: 1", Math.abs(HotFightLearning.sample(300, 300, 1000) - 1) < 1e-9);
		check("the floor keeps a cheap fight's noise small", HotFightLearning.sample(0, 10, 1000) < 1.5);
		check("a free fight that cost a third of the HP: far above 1", HotFightLearning.sample(5, 330, 1000) > 8 - 1e-9);
		check("cut to 8 at most", HotFightLearning.sample(0, 100000, 1000) == 8);
		check("cut to a quarter at least", HotFightLearning.sample(100000, 0, 1000) == 0.25);

		check("nothing learned: 1", HotFightLearning.factor(null, null) == 1);
		check("one fight over all counts a third", Math.abs(HotFightLearning.factor(null, new Stat(4, 1)) - 2) < 1e-9);
		check("three fights over all count in full", Math.abs(HotFightLearning.factor(null, new Stat(4, 3)) - 4) < 1e-9);
		check("a type's own ratio wins once it has four fights", Math.abs(HotFightLearning.factor(new Stat(6, 4), new Stat(2, 10)) - 6) < 1e-9);
		check("two fights of a type: half its own, half the bot's", Math.abs(HotFightLearning.factor(new Stat(6, 2), new Stat(2, 10)) - 4) < 1e-9);
		check("a kind book only lowers it a little", HotFightLearning.factor(new Stat(0.25, 10), new Stat(0.25, 10)) == 0.75);

		check("no correction: the book's cost", HotFightLearning.corrected(50, 1, 1000) == 50);
		check("a free fight learned at x5 costs 12% (FPC-721)", Math.abs(HotFightLearning.corrected(0, 5, 1000) - 120) < 1e-9);
		check("the correction undoes the learned ratio", Math.abs(HotFightLearning.corrected(20, HotFightLearning.sample(20, 300, 1000), 1000) - 300) < 1e-9);
		check("a kind factor never makes the cost negative", HotFightLearning.corrected(0, 0.75, 1000) == 0);
		HotFightLearning.clear();
		check("unknown bot: 1", HotFightLearning.factor(7L, 20001) == 1);
		for (int i = 0; i < 6; i++)
		{
			HotFightLearning.record(7L, 20001, 20, 300, 1000);
		}
		final double learned = HotFightLearning.factor(7L, 20001);
		check("six fights at about x6 teach about x6", (learned > 5) && (learned < 7));
		check("another type of the same bot takes the bot's ratio", HotFightLearning.factor(7L, 20002) > 5);
		check("another bot learns nothing", HotFightLearning.factor(8L, 20001) == 1);
		HotFightLearning.record(9L, 0, 20, 300, 1000);
		check("a fight with other monsters teaches only the ratio over all", HotFightLearning.factor(9L, 20001) == HotFightLearning.factor(9L, 20005));

		final Path folder = Files.createTempDirectory("hotlearn");
		HotFightLearning.save(folder);
		HotFightLearning.clear();
		check("cleared", HotFightLearning.factor(7L, 20001) == 1);
		HotFightLearning.load(folder);
		check("a restart keeps it", Math.abs(HotFightLearning.factor(7L, 20001) - learned) < 1e-3);
		Files.deleteIfExists(folder.resolve("LivingPopulation-hot-learning.txt"));
		Files.deleteIfExists(folder);

		System.out.println("HotFightLearningTest: " + checks + " checks, " + failures + " failures");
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
			System.out.println("FAIL: " + name);
		}
	}
}
