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

import org.l2jmobius.gameserver.livingpop.FlagTrainRules;
import org.l2jmobius.gameserver.livingpop.FlagTrainRules.Reaction;

/**
 * The flag and monster train rules ({@link FlagTrainRules}): a flagged bot holds its town trip for a while, no flag beside a guard,
 * a trained bot fights, runs or escapes, and the run turns off other players. Pure.
 */
public class FlagTrainRulesTest
{
	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		check("an unflagged bot does not hold its trip", !FlagTrainRules.holdTrip(false, 0L, 1000L, 180_000L));
		check("a flagged bot holds its trip", FlagTrainRules.holdTrip(true, 1000L, 60_000L, 180_000L));
		check("a flag held too long no longer holds it", !FlagTrainRules.holdTrip(true, 1000L, 181_001L, 180_000L));

		check("a guard stops a fight that flags the bot", !FlagTrainRules.mayFlagHere(false, true));
		check("no guard, no problem", FlagTrainRules.mayFlagHere(false, false));
		check("a flagged or red target costs no flag, guard or not", FlagTrainRules.mayFlagHere(true, true));

		check("fewer monsters than a train: fight", FlagTrainRules.trainReaction(3, 4, true, true) == Reaction.FIGHT);
		check("a train it can win: fight", FlagTrainRules.trainReaction(6, 4, false, true) == Reaction.FIGHT);
		check("a train it would lose, no scroll: run", FlagTrainRules.trainReaction(6, 4, true, false) == Reaction.FLEE);
		check("a train it would lose, with a scroll: escape", FlagTrainRules.trainReaction(6, 4, true, true) == Reaction.ESCAPE);

		final double away = 0.0; // east
		final double[] none = new double[0];
		check("no players: straight away, unlimited clearance", (FlagTrainRules.fleeHeading(0, 0, away, none, none, 300).angle() == away) && FlagTrainRules.mayRun(FlagTrainRules.fleeHeading(0, 0, away, none, none, 300).clearance()));
		final FlagTrainRules.Heading ahead = FlagTrainRules.fleeHeading(0, 0, away, new double[]
		{
			300
		}, new double[]
		{
			0
		}, 300);
		check("a player straight ahead: it turns", Math.abs(ahead.angle() - away) > 0.1);
		check("a player behind the bot does not turn it", FlagTrainRules.fleeHeading(0, 0, away, new double[]
		{
			-600
		}, new double[]
		{
			0
		}, 300).angle() == away);
		final FlagTrainRules.Heading boxed = FlagTrainRules.fleeHeading(0, 0, away, new double[]
		{
			300,
			0,
			0
		}, new double[]
		{
			0,
			300,
			-300
		}, 300);
		check("players on every side: no safe run", !FlagTrainRules.mayRun(boxed.clearance()));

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
