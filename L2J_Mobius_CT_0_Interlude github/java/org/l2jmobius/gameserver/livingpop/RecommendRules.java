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

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.List;
import java.util.Random;

/**
 * Whom a live bot recommends (/evaluate) and when. A bot spends only the recommendations the server gives its
 * character (3, 6 or 9 a day by level, reset at 13:00) and follows the server's own rules: level 10 or more, not itself,
 * a target under 255 and not already recommended by it. On top of that it recommends only someone it was in a party with
 * in the last day, now and then, and a real player likelier than another bot. Pure rules (no game objects), so the live
 * sync and the tests use the same code.
 */
public final class RecommendRules
{
	/** A party member counts for this long after the party (the server's recommendation day). */
	public static final long DAY_MS = 24L * 3_600_000L;
	/** The lowest level that may recommend (the server's rule). */
	public static final int MIN_LEVEL = 10;
	/** The most recommendations a character can have (the server's cap). */
	public static final int MAX_HAVE = 255;
	/** A real player weighs this much against another bot's 1. */
	static final double HUMAN_WEIGHT = 3.0;
	/** A bot looks for someone to recommend this often, in real minutes, at random between the two. */
	static final int CHECK_MIN_MINUTES = 10;
	static final int CHECK_MAX_MINUTES = 60;
	
	private RecommendRules()
	{
	}
	
	/**
	 * A character's recommendation counts and when the server last reset them.
	 * @param have how many it has received
	 * @param left how many it can still give
	 * @param lastUpdate when the credits were last reset (ms)
	 * @param reset whether this call reset them (the character's given-recommendation rows are cleared then)
	 */
	public record Credits(int have, int left, long lastUpdate, boolean reset)
	{
	}
	
	/**
	 * The server's daily reset for a character that is not loaded (Player.checkRecom and restartRecom): a day after the last
	 * reset, from level 10, it gets 3, 6 or 9 credits (under 20, under 40, 40 and up) and loses 1, 2 or 3 of the
	 * recommendations it has; the reset time becomes 13:00 today (yesterday before 13:00).
	 * @param level the character's level
	 * @param have recommendations received
	 * @param left credits left
	 * @param lastUpdate when it was last reset (ms)
	 * @param now the time now (ms)
	 * @param zone the server's time zone
	 * @return the counts as the server would have them now
	 */
	public static Credits dailyReset(int level, int have, int left, long lastUpdate, long now, ZoneId zone)
	{
		final ZonedDateTime nowAt = Instant.ofEpochMilli(now).atZone(zone);
		if ((level < MIN_LEVEL) || Instant.ofEpochMilli(lastUpdate).atZone(zone).plusDays(1).isAfter(nowAt))
		{
			return new Credits(have, left, lastUpdate, false);
		}
		final int credits = (level < 20) ? 3 : ((level < 40) ? 6 : 9);
		ZonedDateTime stamp = nowAt.withHour(13); // as Player.restartRecom: only the hour is set, the minute and second stay
		if (nowAt.getHour() < 13)
		{
			stamp = stamp.minusDays(1);
		}
		return new Credits(Math.max(0, have - (credits / 3)), credits, stamp.toInstant().toEpochMilli(), true);
	}
	
	/**
	 * @param level the giver's level
	 * @param credits its counts now (after {@link #dailyReset})
	 * @param alreadyGave whether it already recommended this target today
	 * @param altRecommend whether the server lets a character recommend the same target again (AltRecommend)
	 * @param targetHave how many the target has received
	 * @return whether the server would let it give this recommendation
	 */
	public static boolean mayGive(int level, Credits credits, boolean alreadyGave, boolean altRecommend, int targetHave)
	{
		return (level >= MIN_LEVEL) && (credits.left() > 0) && (targetHave < MAX_HAVE) && (altRecommend || !alreadyGave);
	}
	
	/**
	 * @param human whether it is a real player
	 * @param togetherAt when they last shared a party (the time now while they still do)
	 * @param allowed whether the server lets this bot recommend them now (not itself, not recommended by it already) and the bot does not avoid them
	 * @param recHave how many recommendations they have
	 */
	public record Candidate(boolean human, long togetherAt, boolean allowed, int recHave)
	{
	}
	
	/**
	 * @param candidates the characters it partied with
	 * @param now the time now
	 * @param level the bot's level
	 * @param recomLeft the recommendations the server lets it give now
	 * @param random the dice
	 * @return the index of whom to recommend, or -1 for nobody (no credit, too low a level, or nobody fits)
	 */
	public static int pick(List<Candidate> candidates, long now, int level, int recomLeft, Random random)
	{
		if ((recomLeft <= 0) || (level < MIN_LEVEL))
		{
			return -1;
		}
		final double[] weights = new double[candidates.size()];
		for (int i = 0; i < weights.length; i++)
		{
			final Candidate c = candidates.get(i);
			final boolean fits = c.allowed() && (c.recHave() < MAX_HAVE) && ((now - c.togetherAt()) <= DAY_MS);
			weights[i] = !fits ? 0.0 : (c.human() ? HUMAN_WEIGHT : 1.0);
		}
		return RelationRules.pick(weights, random);
	}
	
	/**
	 * @param random the dice
	 * @return how long until the bot looks again, in milliseconds
	 */
	public static long nextCheckMs(Random random)
	{
		return (CHECK_MIN_MINUTES + random.nextInt(CHECK_MAX_MINUTES - CHECK_MIN_MINUTES + 1)) * 60_000L;
	}
}
