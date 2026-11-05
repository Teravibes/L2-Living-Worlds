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

import java.util.Random;

import org.l2jmobius.gameserver.livingpop.BotTraits;
import org.l2jmobius.gameserver.livingpop.RelationRules;
import org.l2jmobius.gameserver.livingpop.RelationRules.Settings;
import org.l2jmobius.gameserver.livingpop.Relationships;

/**
 * What a living bot does about what it remembers ({@link RelationRules}, FPC-414): a kill makes it refuse, an attack keeps
 * it from offering, trust makes it offer first and helps a clan say yes, and 0 turns a rule off. Pure classes.
 */
public class RelationRulesTest
{
	private static final long MINUTE = 60_000L;
	private static final long DAY = 24L * 60L * MINUTE;
	private static final long T0 = 1_000L * DAY;
	private static final Settings RULES = RelationRules.DEFAULTS;

	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		final Relationships memory = new Relationships();
		memory.whisper(1L, "Stranger", "hi", "yo", T0);
		memory.attacked(2L, "Rude", T0);
		memory.killed(3L, "Pk", T0);
		for (int i = 0; i < 6; i++)
		{
			memory.partyStarted(4L, "Friend", T0);
			memory.partyEnded(4L, null, 60 * MINUTE, T0);
		}
		check("nobody known is refused or avoided", !RelationRules.refuses(null, RULES) && !RelationRules.avoids(null, RULES));
		check("a chat changes nothing", !RelationRules.refuses(memory.memory(1L, T0), RULES) && !RelationRules.avoids(memory.memory(1L, T0), RULES));
		check("an attack: no offers, but invites are still taken", RelationRules.avoids(memory.memory(2L, T0), RULES) && !RelationRules.refuses(memory.memory(2L, T0), RULES));
		check("a kill: invites and clan requests refused", RelationRules.refuses(memory.memory(3L, T0), RULES) && RelationRules.avoids(memory.memory(3L, T0), RULES));
		check("an old kill fades to its floor and is taken again", !RelationRules.refuses(memory.memory(3L, T0 + 100 * DAY), RULES));
		check("0 turns refusing and avoiding off", !RelationRules.refuses(memory.memory(3L, T0), new Settings(0, 0, 2.0, 20.0)) && !RelationRules.avoids(memory.memory(3L, T0), new Settings(0, 0, 2.0, 20.0)));
		check("a stranger weighs 1, a trusted friend up to 3", (RelationRules.offerWeight(null, RULES) == 1.0) && (RelationRules.offerWeight(memory.memory(4L, T0), RULES) > 2.9));
		check("distrust gives no weight below a stranger", RelationRules.offerWeight(memory.memory(3L, T0), RULES) == 1.0);
		check("trust adds up to 20 percent to a clan's yes", (Math.abs(RelationRules.withTrust(0.5, memory.memory(4L, T0), RULES) - 0.7) < 0.001) && (RelationRules.withTrust(0.5, null, RULES) == 0.5) && (RelationRules.withTrust(0.95, memory.memory(4L, T0), RULES) == 1.0));
		final Random dice = new Random(3);
		int friendFirst = 0;
		for (int i = 0; i < 4000; i++)
		{
			if (RelationRules.pick(new double[] { 1.0, 3.0 }, dice) == 1)
			{
				friendFirst++;
			}
		}
		check("the trusted player is picked about 3 times as often", (friendFirst > 2850) && (friendFirst < 3150));
		check("nothing to pick", (RelationRules.pick(new double[0], dice) == -1) && (RelationRules.pick(new double[] { 0.0 }, dice) == -1));
		check("refusal lines", !RelationRules.partyRefusal(new BotTraits(50, 50, 50, 90), dice).isBlank() && !RelationRules.partyRefusal(null, dice).isBlank() && !RelationRules.clanRefusal(new BotTraits(50, 50, 50, 10), dice).isBlank());
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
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
