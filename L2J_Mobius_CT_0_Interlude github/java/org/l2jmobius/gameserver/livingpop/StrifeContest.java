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

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * Who holds the Seal of Strife while the server runs without a schedule ({@code SevenSignsNoSchedule}, this server's default). In that mode the competition
 * never closes, so the server's own Strife owner never changes. This contest stands in for it (user design, Oct 31 2026):
 * <ul>
 * <li>every seal stone a member trades for Ancient Adena at a priest adds its value (3 blue, 5 green, 10 red) to its side's tally, bots and players alike;</li>
 * <li>a contest lasts {@code StrifeContestDays} (7 by default); when it ends, the side ahead holds Strife for the whole next contest and the tally starts again;</li>
 * <li>"ahead" is the higher stones per contributing member ({@link Scoring#AVERAGE}, the default: Dawn is only the castle clans, a handful of bots, and
 * would almost never win on raw totals) or the higher total ({@link Scoring#TOTAL}), as {@code StrifeContestScoring} says;</li>
 * <li>a tie, or a contest nobody contributed to, leaves the holder as it was (as the stock rules let a seal's owner keep it).</li>
 * </ul>
 * Pure and thread safe (every method is synchronized); the manager saves it with {@link #encode} and reloads it with {@link #decode}.
 */
public final class StrifeContest
{
	/** How the contest compares the two sides. */
	public enum Scoring
	{
		/** Stones per contributing member: a small, busy side can win. */
		AVERAGE,
		/** Stones in all: the bigger side usually wins. */
		TOTAL;

		/**
		 * @param text a setting value
		 * @return the scoring it names, {@link #AVERAGE} for anything else
		 */
		public static Scoring parse(String text)
		{
			return "total".equalsIgnoreCase((text == null) ? "" : text.trim()) ? TOTAL : AVERAGE;
		}
	}

	private final long _lengthMs;
	private final Scoring _scoring;
	private long _startedAt; // 0 until the first roll starts the first contest
	private int _round;
	private int _holder = SevenSignsRules.CABAL_NULL;
	private final Map<Long, Long> _dawn = new HashMap<>(); // contributor -> stone value this contest
	private final Map<Long, Long> _dusk = new HashMap<>();

	/**
	 * @param days the length of one contest (at least 1)
	 * @param scoring how the sides are compared
	 */
	public StrifeContest(int days, Scoring scoring)
	{
		_lengthMs = Math.max(1, days) * 86_400_000L;
		_scoring = (scoring == null) ? Scoring.AVERAGE : scoring;
	}

	/**
	 * @param cabal {@link SevenSignsRules#CABAL_DAWN} or {@link SevenSignsRules#CABAL_DUSK} (anything else is ignored)
	 * @param contributor who traded the stones: a bot's id, or a player's object id negated (so the two never meet)
	 * @param value the stones' value
	 */
	public synchronized void add(int cabal, long contributor, long value)
	{
		final Map<Long, Long> side = (cabal == SevenSignsRules.CABAL_DAWN) ? _dawn : ((cabal == SevenSignsRules.CABAL_DUSK) ? _dusk : null);
		if ((side != null) && (value > 0L))
		{
			side.merge(contributor, value, Long::sum);
		}
	}

	/**
	 * Ends the contest when its time is up: the side ahead holds Strife, the tally starts again. The first call starts the first contest.
	 * @param now the time (the living clock)
	 * @return whether a contest ended on this call
	 */
	public synchronized boolean roll(long now)
	{
		if (_startedAt <= 0L)
		{
			_startedAt = now;
			return false;
		}
		if ((now - _startedAt) < _lengthMs)
		{
			return false;
		}
		final int leader = leader();
		if (leader != SevenSignsRules.CABAL_NULL)
		{
			_holder = leader;
		}
		_dawn.clear();
		_dusk.clear();
		_round++;
		_startedAt = now;
		return true;
	}

	/** @return the side ahead in the running contest, {@link SevenSignsRules#CABAL_NULL} on a tie */
	public synchronized int leader()
	{
		final double dawn = score(_dawn);
		final double dusk = score(_dusk);
		return (dawn > dusk) ? SevenSignsRules.CABAL_DAWN : ((dusk > dawn) ? SevenSignsRules.CABAL_DUSK : SevenSignsRules.CABAL_NULL);
	}

	private double score(Map<Long, Long> side)
	{
		final long total = side.values().stream().mapToLong(Long::longValue).sum();
		return ((_scoring == Scoring.TOTAL) || side.isEmpty()) ? total : ((double) total / side.size());
	}

	/** @return the side holding the Seal of Strife now (won the last contest), {@link SevenSignsRules#CABAL_NULL} before any was won */
	public synchronized int holder()
	{
		return _holder;
	}

	/** @return how many contests have ended (a bot may change sides once a new one has begun) */
	public synchronized int round()
	{
		return _round;
	}

	/** @return one line for the log and the status view: the holder, the running tally and the time left */
	public synchronized String summary(long now)
	{
		final long left = Math.max(0L, (_startedAt <= 0L) ? _lengthMs : (_lengthMs - (now - _startedAt)));
		return String.format(Locale.US, "Strife held by %s; contest %d: Dawn %d from %d, Dusk %d from %d (%s); %.1f days left", name(_holder), _round + 1, total(_dawn), _dawn.size(), total(_dusk), _dusk.size(), _scoring.name().toLowerCase(Locale.US), left / 86_400_000.0);
	}

	private static long total(Map<Long, Long> side)
	{
		return side.values().stream().mapToLong(Long::longValue).sum();
	}

	private static String name(int cabal)
	{
		return (cabal == SevenSignsRules.CABAL_DAWN) ? "Dawn" : ((cabal == SevenSignsRules.CABAL_DUSK) ? "Dusk" : "nobody");
	}

	/** @return the contest as text: a head line "startedAt round holder", then one "D|N id value" line per contributor */
	public synchronized String encode()
	{
		final StringBuilder text = new StringBuilder().append(_startedAt).append(' ').append(_round).append(' ').append(_holder).append('\n');
		_dawn.forEach((id, value) -> text.append("D ").append(id).append(' ').append(value).append('\n'));
		_dusk.forEach((id, value) -> text.append("N ").append(id).append(' ').append(value).append('\n'));
		return text.toString();
	}

	/**
	 * @param text what {@link #encode} wrote, or null/blank for a fresh contest
	 * @param days the length of one contest (the setting now, which may have changed)
	 * @param scoring how the sides are compared (the setting now)
	 * @return the contest; unreadable lines are skipped
	 */
	public static StrifeContest decode(String text, int days, Scoring scoring)
	{
		final StrifeContest contest = new StrifeContest(days, scoring);
		if ((text == null) || text.isBlank())
		{
			return contest;
		}
		final String[] lines = text.split("\n");
		try
		{
			final String[] head = lines[0].trim().split(" ");
			contest._startedAt = Long.parseLong(head[0]);
			contest._round = Integer.parseInt(head[1]);
			contest._holder = Integer.parseInt(head[2]);
		}
		catch (RuntimeException e)
		{
			return new StrifeContest(days, scoring);
		}
		for (int i = 1; i < lines.length; i++)
		{
			final String[] parts = lines[i].trim().split(" ");
			if (parts.length != 3)
			{
				continue;
			}
			try
			{
				final long id = Long.parseLong(parts[1]);
				final long value = Long.parseLong(parts[2]);
				contest.add("D".equals(parts[0]) ? SevenSignsRules.CABAL_DAWN : ("N".equals(parts[0]) ? SevenSignsRules.CABAL_DUSK : SevenSignsRules.CABAL_NULL), id, value);
			}
			catch (NumberFormatException e)
			{
				// skipped
			}
		}
		return contest;
	}
}
