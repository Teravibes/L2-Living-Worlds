/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.model.sevensigns;

import java.util.Calendar;
import java.util.TimeZone;

/**
 * The stock Seven Signs period schedule as a pure state machine on a clock that is passed in, so the Living Population can run it on sim time
 * above speed 1 (LivingSevenSignsBridge). The rules are the stock ones, shared with the stock code where it can be:
 * <ul>
 * <li>the weekly schedule (SevenSigns.setCalendarForNextPeriodChange): the competition and the seal validation last until the next Monday 18:00,
 * the quest event initialization and the results last 15 minutes ({@link #nextScheduledChange});</li>
 * <li>the no-schedule mode's day timers (SevenSignsAutoClose, this server's default): the competition closes after SevenSignsCompetitionDays,
 * the validation after SevenSignsValidationDays, a recruiting or results period left standing for ten minutes moves on, nothing in the middle of
 * a festival run; the stock timer looks every minute ({@link #noScheduleAction}, which SevenSignsAutoClose itself uses).</li>
 * </ul>
 * The calendar only decides WHEN; the {@link Host} makes the stock code do the period change (cabal winner, seal owners, festival cycle, scores).
 */
public final class SevenSignsCalendar
{
	public static final int PERIOD_COMP_RECRUITING = 0;
	public static final int PERIOD_COMPETITION = 1;
	public static final int PERIOD_COMP_RESULTS = 2;
	public static final int PERIOD_SEAL_VALIDATION = 3;

	/** SevenSigns.PERIOD_START_HOUR / PERIOD_START_MINS / PERIOD_START_DAY / PERIOD_MINOR_LENGTH. */
	private static final int START_HOUR = 18;
	private static final int START_MINS = 0;
	private static final int START_DAY = Calendar.MONDAY;
	private static final long MINOR_LENGTH_MS = 900_000L;

	public static final long DAY_MS = 86_400_000L;
	/** How often the stock day timer looks. */
	public static final long CHECK_MS = 60_000L;
	/** A recruiting or results period this old is a transition that broke off. */
	public static final long STUCK_MS = 10 * 60_000L;
	/** One advance never runs more period changes than this (a clock that was left far behind). */
	private static final int MAX_CHANGES = 1_000;

	/** What the no-schedule day timer does. */
	public enum Action
	{
		NONE,
		/** forcePeriodChange: a recruiting period left standing. */
		PERIOD_CHANGE,
		/** forceSealValidation: a results period left standing, or the competition ran its days. */
		SEAL_VALIDATION,
		/** forceNewCycle: the validation ran its days. */
		NEW_CYCLE
	}

	/** The stock side of a period change. */
	public interface Host
	{
		/** Scheduled mode: the stock period change (SevenSigns.forcePeriodChange). @return the period now in effect */
		int changePeriod();

		/** No-schedule mode: the stock timer's look at {@code (start, now)}. @return whether it moved the period on */
		boolean check(long start, long now);
	}

	private final boolean _noSchedule;
	private final TimeZone _zone;
	private int _period; // scheduled mode: the period in effect
	private long _changeAt; // scheduled mode: the next change
	private long _start; // no-schedule mode: when the period began
	private long _lastCheck; // no-schedule mode

	private SevenSignsCalendar(boolean noSchedule, TimeZone zone)
	{
		_noSchedule = noSchedule;
		_zone = zone;
	}

	/**
	 * @param zone the server's time zone
	 * @param period the period in effect
	 * @param changeAt when the stock schedule changes it next, on the sim clock
	 * @return the weekly schedule's calendar
	 */
	public static SevenSignsCalendar scheduled(TimeZone zone, int period, long changeAt)
	{
		final SevenSignsCalendar c = new SevenSignsCalendar(false, zone);
		c._period = period;
		c._changeAt = changeAt;
		return c;
	}

	/**
	 * @param start when the period began, on the sim clock
	 * @param now the sim time
	 * @return the no-schedule mode's calendar
	 */
	public static SevenSignsCalendar noSchedule(long start, long now)
	{
		final SevenSignsCalendar c = new SevenSignsCalendar(true, TimeZone.getDefault());
		c._start = start;
		c._lastCheck = now;
		return c;
	}

	/**
	 * Runs the stock schedule up to {@code now}.
	 * @param now the sim time
	 * @param host the stock side
	 * @return the number of period changes made (the stock timer's actions count as one)
	 */
	public int advance(long now, Host host)
	{
		int changes = 0;
		if (_noSchedule)
		{
			if ((now - _lastCheck) >= CHECK_MS)
			{
				_lastCheck = now;
				if (host.check(_start, now))
				{
					_start = now; // every period change restarts the count
					changes++;
				}
			}
			return changes;
		}
		while ((_changeAt <= now) && (changes < MAX_CHANGES))
		{
			// the next change is set first: a stock change that throws part-way has moved the period, and must not be forced again by the next tick
			final long due = _changeAt;
			_period = (_period + 1) % 4; // the stock change moves the period first, so a failure part-way leaves it moved
			_changeAt = nextScheduledChange(_period, due, _zone);
			_period = host.changePeriod();
			changes++;
		}
		return changes;
	}

	/**
	 * @param period the stock period in effect (no-schedule mode: read from the stock, it moves by itself)
	 * @param now the sim time
	 * @param compDays SevenSignsCompetitionDays
	 * @param validDays SevenSignsValidationDays
	 * @return the time until the stock moves the period on by itself, {@link Long#MAX_VALUE} when it never does in this period (SevenSigns.msToNextPeriodChange)
	 */
	public long msToChange(int period, long now, int compDays, int validDays)
	{
		if (!_noSchedule)
		{
			return _changeAt - now;
		}
		return msToNoScheduleChange(period, _start, now, compDays, validDays);
	}

	/** @return the period the weekly schedule has in effect (scheduled mode) */
	public int period()
	{
		return _period;
	}

	/** @return the next change (scheduled mode) */
	public long changeAt()
	{
		return _changeAt;
	}

	/** @return when the period began (no-schedule mode) */
	public long start()
	{
		return _start;
	}

	/**
	 * @param periodStart when the period began
	 * @param days the period's length setting (0 or less: never by itself)
	 * @param now the time
	 * @return whether the period has run its length
	 */
	public static boolean due(long periodStart, int days, long now)
	{
		return (days > 0) && (periodStart > 0L) && ((now - periodStart) >= (days * DAY_MS));
	}

	/**
	 * The no-schedule day timer's decision (SevenSignsAutoClose).
	 * @param period the period in effect
	 * @param start when it began
	 * @param now the time
	 * @param festivalInProgress whether a festival run is under way (never closed in the middle of one)
	 * @param compDays SevenSignsCompetitionDays
	 * @param validDays SevenSignsValidationDays
	 * @return what the timer does
	 */
	public static Action noScheduleAction(int period, long start, long now, boolean festivalInProgress, int compDays, int validDays)
	{
		if (((period == PERIOD_COMP_RECRUITING) || (period == PERIOD_COMP_RESULTS)) && (start > 0L) && ((now - start) >= STUCK_MS))
		{
			return (period == PERIOD_COMP_RECRUITING) ? Action.PERIOD_CHANGE : Action.SEAL_VALIDATION;
		}
		if (festivalInProgress)
		{
			return Action.NONE;
		}
		if ((period == PERIOD_COMPETITION) && due(start, compDays, now))
		{
			return Action.SEAL_VALIDATION;
		}
		if ((period == PERIOD_SEAL_VALIDATION) && due(start, validDays, now))
		{
			return Action.NEW_CYCLE;
		}
		return Action.NONE;
	}

	/** SevenSignsAutoClose.msToPeriodChange. */
	public static long msToNoScheduleChange(int period, long start, long now, int compDays, int validDays)
	{
		final int days = (period == PERIOD_COMPETITION) ? compDays : ((period == PERIOD_SEAL_VALIDATION) ? validDays : 0);
		if ((days <= 0) || (start <= 0L))
		{
			return Long.MAX_VALUE;
		}
		return Math.max(0L, (start + (days * DAY_MS)) - now);
	}

	/**
	 * SevenSigns.setCalendarForNextPeriodChange: the change after the one scheduled for {@code previous}.
	 * @param period the period that just began
	 * @param previous the time the change that began it was scheduled for
	 * @param zone the server's time zone
	 * @return the next change
	 */
	public static long nextScheduledChange(int period, long previous, TimeZone zone)
	{
		final Calendar next = Calendar.getInstance(zone);
		next.setTimeInMillis(previous);
		switch (period)
		{
			case PERIOD_SEAL_VALIDATION:
			case PERIOD_COMPETITION:
			{
				final int numDays = next.get(Calendar.DAY_OF_WEEK) - START_DAY;
				int daysToChange = (numDays < 0) ? (0 - numDays) : (7 - numDays);
				if (daysToChange == 7)
				{
					if (next.get(Calendar.HOUR_OF_DAY) < START_HOUR)
					{
						daysToChange = 0;
					}
					else if ((next.get(Calendar.HOUR_OF_DAY) == START_HOUR) && (next.get(Calendar.MINUTE) < START_MINS))
					{
						daysToChange = 0;
					}
				}
				if (daysToChange > 0)
				{
					next.add(Calendar.DATE, daysToChange);
				}
				next.set(Calendar.HOUR_OF_DAY, START_HOUR);
				next.set(Calendar.MINUTE, START_MINS);
				break;
			}
			case PERIOD_COMP_RECRUITING:
			case PERIOD_COMP_RESULTS:
			{
				next.add(Calendar.MILLISECOND, (int) MINOR_LENGTH_MS);
				break;
			}
			default:
			{
				break;
			}
		}
		return next.getTimeInMillis();
	}
}
