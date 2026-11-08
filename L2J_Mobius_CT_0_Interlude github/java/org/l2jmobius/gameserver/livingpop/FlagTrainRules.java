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
package org.l2jmobius.gameserver.livingpop;

/**
 * The rules for a bot's PvP flag and for monster trains (a crowd of monsters that came for a bot it did not pull), kept
 * apart from the game objects so they can be tested. A flagged (purple) bot keeps hunting instead of walking into town,
 * and a bot does not start a fight that flags it next to the guards. A trained bot fights when it can win, else runs
 * (away from other players, so the train does not land on them) or reads a Scroll of Escape. Pure; the settings are the
 * module.ini values, set once at start.
 */
public final class FlagTrainRules
{
	/**
	 * @param waitOutFlag a flagged bot keeps hunting instead of planning a town trip, and a hot bot is not cooled while flagged
	 * @param waitMaxMs the longest it waits (wall clock): after that it goes anyway, so a flag that keeps renewing never holds it forever
	 * @param avoidGuards a bot does not start a fight that would flag it with a guard this close
	 * @param guardRange how close a guard is "near"
	 * @param trainReact a hot bot trained by monsters it did not pull fights, runs or escapes
	 * @param trainMinMobs how many monsters it did not pull make a train
	 * @param trainFleeMs how long it runs
	 * @param trainFleeSteer the run steers away from other players
	 * @param coldTrains a cold bot that dies on a spot can tow the monsters onto another cold bot there (default off)
	 * @param coldTrainPercent the chance of that in 100
	 * @param coldTrainWindowMs the span of danger the other bot is rolled for, with its own death odds
	 */
	public record Settings(boolean waitOutFlag, long waitMaxMs, boolean avoidGuards, int guardRange, boolean trainReact, int trainMinMobs, long trainFleeMs, boolean trainFleeSteer, boolean coldTrains, int coldTrainPercent, long coldTrainWindowMs)
	{
	}

	/** What a trained bot does. */
	public enum Reaction
	{
		/** It can win, or there is no train. */
		FIGHT,
		/** It would lose and has no scroll: it runs. */
		FLEE,
		/** It would lose and has a Scroll of Escape: it runs, then reads it once nothing is hitting it. */
		ESCAPE
	}

	/** A run that would end this close to a real player is not taken: the train would follow it onto them. */
	public static final double REAL_PLAYER_CLEARANCE = 600.0;
	private static final double[] STEER_OFFSETS =
	{
		0.0,
		Math.PI / 4,
		-Math.PI / 4,
		Math.PI / 2,
		-Math.PI / 2
	};

	private static volatile Settings _settings = new Settings(true, 180_000L, true, 900, true, 4, 8_000L, true, false, 10, 600_000L);

	private FlagTrainRules()
	{
	}

	public static Settings settings()
	{
		return _settings;
	}

	public static void setSettings(Settings settings)
	{
		_settings = settings;
	}

	/**
	 * @param flagged whether the bot is flagged now
	 * @param flaggedSince when (wall clock ms) it was first seen flagged in this wait, 0 if not waiting yet
	 * @param now the wall clock ms
	 * @param maxWaitMs the longest wait
	 * @return whether it holds off its town trip: flagged, and not yet waited the longest
	 */
	public static boolean holdTrip(boolean flagged, long flaggedSince, long now, long maxWaitMs)
	{
		return flagged && ((flaggedSince == 0L) || ((now - flaggedSince) < maxWaitMs));
	}

	/**
	 * @param targetFlaggedOrRed the target is already flagged or red, so hitting it costs the bot no flag
	 * @param guardNear a town guard is close
	 * @return whether the bot may start the fight: it flags itself only away from guards
	 */
	public static boolean mayFlagHere(boolean targetFlaggedOrRed, boolean guardNear)
	{
		return targetFlaggedOrRed || !guardNear;
	}

	/**
	 * @param foreignMobs monsters going for the bot that it did not pull
	 * @param minMobs how many make a train
	 * @param outmatched the bot would lose the fight against them (PhantomManager.outmatchedBy)
	 * @param hasScroll it carries a Scroll of Escape
	 * @return what it does
	 */
	public static Reaction trainReaction(int foreignMobs, int minMobs, boolean outmatched, boolean hasScroll)
	{
		if ((foreignMobs < Math.max(1, minMobs)) || !outmatched)
		{
			return Reaction.FIGHT;
		}
		return hasScroll ? Reaction.ESCAPE : Reaction.FLEE;
	}

	/** A run heading and how far from the nearest listed player a run of one step along it ends. */
	public record Heading(double angle, double clearance)
	{
	}

	/**
	 * @param x where the bot is
	 * @param y where the bot is
	 * @param awayAngle straight away from the monsters, in radians
	 * @param playerX the other players' x
	 * @param playerY the other players' y
	 * @param step the length of one run step, the distance the probe is scored at
	 * @return the direction to run: straight away, or turned up to 90 degrees when that keeps it farther from every player, and the
	 *         clearance of that heading (Double.MAX_VALUE with no players)
	 */
	public static Heading fleeHeading(double x, double y, double awayAngle, double[] playerX, double[] playerY, double step)
	{
		double best = awayAngle;
		double bestClear = -1.0;
		for (double offset : STEER_OFFSETS)
		{
			final double angle = awayAngle + offset;
			final double endX = x + (Math.cos(angle) * step);
			final double endY = y + (Math.sin(angle) * step);
			double clear = Double.MAX_VALUE;
			for (int i = 0; i < playerX.length; i++)
			{
				clear = Math.min(clear, Math.hypot(playerX[i] - endX, playerY[i] - endY));
			}
			if (clear > (bestClear + 1.0)) // a tie keeps the straighter run
			{
				bestClear = clear;
				best = angle;
			}
		}
		return new Heading(best, bestClear);
	}

	/**
	 * @param bestClearance the clearance of the best heading to the nearest REAL player
	 * @return whether running is safe for them: below {@link #REAL_PLAYER_CLEARANCE} every way leads the train onto a real player
	 */
	public static boolean mayRun(double bestClearance)
	{
		return bestClearance >= REAL_PLAYER_CLEARANCE;
	}
}
