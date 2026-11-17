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
package org.l2jmobius.gameserver.model.olympiad;

import java.util.Calendar;
import java.util.Set;
import java.util.TimeZone;

/**
 * The stock Olympiad's calendar (Olympiad.java: init, updateCompStatus, getMillisToCompBegin, setNewCompBegin, setNewOlympiadEnd, scheduleWeeklyChange, OlympiadEndTask,
 * ValidationEndTask) as a pure state machine on a clock that is passed in, so the Living Population can run it on sim time above speed 1
 * (LivingOlympiadBridge). Every rule is a copy of the stock one, with the stock's own settings (Olympiad.ini); the calendar only decides WHEN
 * ({@link Listener}); the bridge makes the stock code do the state changes (points, heroes, ranking, saving).
 * <p>Copied as the stock does it, quirks included: the competition window is the configured hour on the day the window was last worked out (the
 * seconds of that moment are kept); a window already over moves to the next competition day; the period end is noon on the last day of the
 * configured length ({@code OlympiadPeriod}, {@code OlympiadPeriodMultiplier}, or the first of next month without custom settings); the weekly
 * points come at a fixed rate from the first weekly change; the validation period starts when the period ends; a period end inside a competition
 * window leaves the stock flag set (nothing is open meanwhile, {@link #open}).
 */
public final class OlympiadCalendar
{
	/**
	 * The stock settings (Olympiad.ini) the calendar reads.
	 * @param startHour OlympiadStartTime
	 * @param startMin OlympiadMin
	 * @param compPeriodMs OlympiadCPeriod
	 * @param weeklyPeriodMs OlympiadWPeriod
	 * @param validationPeriodMs OlympiadVPeriod
	 * @param custom OlympiadUseCustomPeriodSettings
	 * @param period OlympiadPeriod: DAY, WEEK or MONTH
	 * @param multiplier OlympiadPeriodMultiplier
	 * @param days OlympiadCompetitionDays (Calendar.DAY_OF_WEEK values, 1 = Sunday)
	 */
	public record Config(int startHour, int startMin, long compPeriodMs, long weeklyPeriodMs, long validationPeriodMs, boolean custom, String period, int multiplier, Set<Integer> days)
	{
	}

	/** What the stock code has to do, in the order the calendar reaches it. */
	public interface Listener
	{
		/** The weekly points are due (Olympiad.addWeeklyPoints). */
		void weekly(long at);

		/** A competition window closed (the stock saves the status). */
		void compEnd(long at);

		/** The period ended: heroes, ranking, the month's data and the passes (OlympiadEndTask); the validation period starts. */
		void periodEnd(long at);

		/** The validation period ended: the next cycle starts, the nobles are deleted (ValidationEndTask). */
		void validationEnd(long at);
	}

	/** The stock sign-up closes this long before the window ends (Olympiad.registerNoble). */
	public static final long REGISTRATION_CLOSE_MS = 600_000L;
	/** One advance never runs more events than this (a clock that was left far behind). */
	private static final int MAX_EVENTS = 10_000;
	private static final long NONE = Long.MAX_VALUE;

	private final Config _config;
	private final TimeZone _zone;
	private int _period; // 0 competition period, 1 validation period
	private long _olympiadEnd;
	private long _validationEnd;
	private long _nextWeeklyChange;
	private long _compStart;
	private long _compEnd;
	private boolean _inComp;
	private long _compStartAt = NONE;
	private long _compEndAt = NONE;
	private long _periodEndAt = NONE;
	private long _weeklyAt = NONE;
	private long _validationEndAt = NONE;

	private OlympiadCalendar(Config config, TimeZone zone)
	{
		_config = config;
		_zone = zone;
	}

	/**
	 * The calendar as the stock Olympiad stands, its stamps moved onto the sim clock by {@code shift}.
	 * @param config the settings
	 * @param zone the server's time zone
	 * @param shift sim clock minus real clock (0 when the sim has not run ahead)
	 * @param now the sim time
	 * @param period the stock period (0 competition, 1 validation)
	 * @param olympiadEnd the stock end of the competition period (real time)
	 * @param validationEnd the stock end of the validation period (real time)
	 * @param nextWeeklyChange the stock next weekly change (real time)
	 * @param compStart the stock competition window start (real time, 0 if none)
	 * @param compEnd the stock competition window end (real time, 0 if none)
	 * @param inComp the stock competition flag
	 * @return the calendar
	 */
	public static OlympiadCalendar fromStock(Config config, TimeZone zone, long shift, long now, int period, long olympiadEnd, long validationEnd, long nextWeeklyChange, long compStart, long compEnd, boolean inComp)
	{
		final OlympiadCalendar c = new OlympiadCalendar(config, zone);
		c._period = period;
		c._olympiadEnd = olympiadEnd + shift;
		c._validationEnd = validationEnd + shift;
		c._nextWeeklyChange = nextWeeklyChange + shift;
		c._compStart = (compStart > 0) ? (compStart + shift) : 0;
		c._compEnd = (compEnd > 0) ? (compEnd + shift) : 0;
		c._inComp = inComp;
		if (period == 1)
		{
			c._validationEndAt = Math.max(c._validationEnd, now);
			return c;
		}
		c._periodEndAt = Math.max(c._olympiadEnd, now);
		c._weeklyAt = (nextWeeklyChange > 0) ? Math.max(c._nextWeeklyChange, now) : NONE;
		if (inComp)
		{
			c._compEndAt = Math.max(c._compEnd, now);
		}
		else
		{
			c.scheduleComp(now);
		}
		return c;
	}

	/**
	 * Runs every event up to {@code now}, each at its own time, in time order.
	 * @param now the sim time
	 * @param listener what the stock code does at each
	 */
	public void advance(long now, Listener listener)
	{
		for (int i = 0; i < MAX_EVENTS; i++)
		{
			final long t = Math.min(Math.min(Math.min(_periodEndAt, _compEndAt), Math.min(_compStartAt, _weeklyAt)), _validationEndAt);
			if (t > now)
			{
				return;
			}
			if (_periodEndAt == t)
			{
				_periodEndAt = NONE;
				_weeklyAt = NONE; // OlympiadEndTask cancels the weekly task
				_period = 1;
				_validationEnd = t + _config.validationPeriodMs();
				_validationEndAt = Math.max(_validationEnd, t);
				listener.periodEnd(t);
			}
			else if (_compEndAt == t)
			{
				_compEndAt = NONE;
				if (_period == 0)
				{
					_inComp = false;
					listener.compEnd(t);
					init(t);
				}
			}
			else if (_compStartAt == t)
			{
				_compStartAt = NONE;
				if (_period == 0)
				{
					_inComp = true;
					_compEndAt = Math.max(_compEnd, t);
				}
			}
			else if (_weeklyAt == t)
			{
				listener.weekly(t);
				_nextWeeklyChange = t + _config.weeklyPeriodMs();
				_weeklyAt = (_config.weeklyPeriodMs() > 0) ? (_weeklyAt + _config.weeklyPeriodMs()) : NONE; // scheduleAtFixedRate
			}
			else
			{
				_validationEndAt = NONE;
				_period = 0;
				listener.validationEnd(t);
				setNewOlympiadEnd(t);
				init(t);
			}
		}
	}

	/**
	 * @param now the sim time
	 * @return whether a bot may sign up now: the stock check ({@code LivingOlympiadBridge.inCompPeriod}): the window is open, it is the competition period, and
	 *         the window has at least ten minutes left
	 */
	public boolean open(long now)
	{
		return _inComp && (_period == 0) && ((_compEnd - now) >= REGISTRATION_CLOSE_MS);
	}

	public int period()
	{
		return _period;
	}

	public long olympiadEnd()
	{
		return _olympiadEnd;
	}

	public long validationEnd()
	{
		return _validationEnd;
	}

	public long nextWeeklyChange()
	{
		return _nextWeeklyChange;
	}

	public long compStart()
	{
		return _compStart;
	}

	public long compEnd()
	{
		return _compEnd;
	}

	public boolean inComp()
	{
		return _inComp;
	}

	/** Olympiad.init: a fresh window, the period end task, the window's start. */
	private void init(long t)
	{
		final Calendar c = calendar(t);
		if (_config.custom())
		{
			final int dayCounter = daysToCompetition(c.get(Calendar.DAY_OF_WEEK));
			if (dayCounter > 0)
			{
				c.add(Calendar.DAY_OF_MONTH, dayCounter);
			}
		}
		c.set(Calendar.HOUR_OF_DAY, _config.startHour());
		c.set(Calendar.MINUTE, _config.startMin());
		_compStart = c.getTimeInMillis();
		_compEnd = _compStart + _config.compPeriodMs();
		_periodEndAt = Math.max(_olympiadEnd, t);
		scheduleComp(t);
	}

	/** Olympiad.updateCompStatus with getMillisToCompBegin. */
	private void scheduleComp(long t)
	{
		if ((_compStart < t) && (_compEnd > t))
		{
			_compStartAt = t;
		}
		else if (_compStart > t)
		{
			_compStartAt = _compStart;
		}
		else
		{
			_compStartAt = newCompBegin(t);
		}
	}

	/** Olympiad.setNewCompBegin. */
	private long newCompBegin(long t)
	{
		final Calendar c = calendar(t);
		int currentDay = c.get(Calendar.DAY_OF_WEEK);
		c.set(Calendar.HOUR_OF_DAY, _config.startHour());
		c.set(Calendar.MINUTE, _config.startMin());
		if (currentDay == c.get(Calendar.DAY_OF_WEEK)) // today's competitions ended, check from the next day
		{
			currentDay = (currentDay == Calendar.SATURDAY) ? Calendar.SUNDAY : (currentDay + 1);
		}
		if (_config.custom())
		{
			final int dayCounter = daysToCompetition(currentDay);
			if (dayCounter > 0)
			{
				c.add(Calendar.DAY_OF_MONTH, dayCounter);
			}
		}
		c.add(Calendar.HOUR_OF_DAY, 24);
		_compStart = c.getTimeInMillis();
		_compEnd = _compStart + _config.compPeriodMs();
		return _compStart;
	}

	/** The stock day search (OlympiadCompetitionDays): days to skip from {@code currentDay} to the first competition day. */
	private int daysToCompetition(int currentDay)
	{
		boolean dayFound = false;
		int dayCounter = 0;
		for (int i = currentDay; i < 8; i++)
		{
			if (_config.days().contains(i))
			{
				dayFound = true;
				break;
			}
			dayCounter++;
		}
		if (!dayFound)
		{
			for (int i = 1; i < 8; i++)
			{
				if (_config.days().contains(i))
				{
					break;
				}
				dayCounter++;
			}
		}
		return dayCounter;
	}

	/** Olympiad.setNewOlympiadEnd (without the broadcast) and the weekly task's first run. */
	private void setNewOlympiadEnd(long t)
	{
		final Calendar currentTime = calendar(t);
		if (!_config.custom())
		{
			currentTime.add(Calendar.MONTH, 1);
			currentTime.set(Calendar.DAY_OF_MONTH, 1);
			currentTime.set(Calendar.AM_PM, Calendar.AM);
			currentTime.set(Calendar.HOUR_OF_DAY, 12);
			currentTime.set(Calendar.MINUTE, 0);
			currentTime.set(Calendar.SECOND, 0);
			_olympiadEnd = currentTime.getTimeInMillis();
			_nextWeeklyChange = t + _config.weeklyPeriodMs();
		}
		else
		{
			currentTime.set(Calendar.AM_PM, Calendar.AM);
			currentTime.set(Calendar.HOUR_OF_DAY, 12);
			currentTime.set(Calendar.MINUTE, 0);
			currentTime.set(Calendar.SECOND, 0);
			final int multiplier = _config.multiplier();
			switch (_config.period())
			{
				case "DAY":
				{
					currentTime.add(Calendar.DAY_OF_MONTH, multiplier);
					currentTime.add(Calendar.DAY_OF_MONTH, -1); // last day is for validation
					if (multiplier >= 14)
					{
						_nextWeeklyChange = t + _config.weeklyPeriodMs();
					}
					else if (multiplier >= 7)
					{
						_nextWeeklyChange = t + (_config.weeklyPeriodMs() / 2);
					} // else the stock warns and keeps the old stamp
					break;
				}
				case "WEEK":
				{
					currentTime.add(Calendar.WEEK_OF_MONTH, multiplier);
					currentTime.add(Calendar.DAY_OF_MONTH, -1);
					_nextWeeklyChange = t + ((multiplier > 1) ? _config.weeklyPeriodMs() : (_config.weeklyPeriodMs() / 2));
					break;
				}
				case "MONTH":
				{
					currentTime.add(Calendar.MONTH, multiplier);
					currentTime.add(Calendar.DAY_OF_MONTH, -1);
					_nextWeeklyChange = t + _config.weeklyPeriodMs();
					break;
				}
				default:
				{
					break;
				}
			}
			_olympiadEnd = currentTime.getTimeInMillis();
		}
		_weeklyAt = Math.max(_nextWeeklyChange, t); // scheduleWeeklyChange: the first run at the stamp, then every weekly period
	}

	private Calendar calendar(long ms)
	{
		final Calendar c = Calendar.getInstance(_zone);
		c.setTimeInMillis(ms);
		return c;
	}
}
