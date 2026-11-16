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

import java.util.TimeZone;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.config.FeatureConfig;

/**
 * Project-owned bridge between the Living Population's sim clock and the stock Seven Signs. At speed 1 nothing changes: the stock schedule (the
 * weekly period change, or the no-schedule day timers of {@link SevenSignsAutoClose}) runs on real time. Above speed 1 the cold layer runs the
 * same schedule on sim time ({@link SevenSignsCalendar}, the stock rules and settings) and makes each period change through the stock code
 * ({@code SevenSigns.forcePeriodChange} and the forced closes): cabal winner, seal owners, the festival cycle, the Ancient Adena and stone
 * scores, all as the stock routine does them. The stock real-time schedule is held meanwhile (nothing happens twice) and armed again from real
 * time when the speed is back to 1. Called from the resolver tick only.
 */
public final class LivingSevenSignsBridge
{
	private static final Logger LOGGER = Logger.getLogger(LivingSevenSignsBridge.class.getName());

	private static SevenSignsCalendar _sim;
	private static long _lastNow;
	private static long _retryAt; // real time
	private static final long RETRY_MS = 30_000L;
	private static volatile long _msToChange = Long.MAX_VALUE;

	private static final SevenSignsCalendar.Host HOST = new SevenSignsCalendar.Host()
	{
		@Override
		public int changePeriod()
		{
			final SevenSigns signs = SevenSigns.getInstance();
			signs.forcePeriodChange();
			LOGGER.info("LivingPopulation: Seven Signs period change on the sim calendar: " + signs.getCurrentPeriodName());
			return signs.getCurrentPeriod();
		}

		@Override
		public boolean check(long start, long now)
		{
			return SevenSignsAutoClose.checkAt(start, now);
		}
	};

	private LivingSevenSignsBridge()
	{
	}

	/**
	 * @param now the sim time
	 * @param speed the sim speed: above 1 the sim calendar runs the period schedule, at 1 the stock one does
	 */
	public static synchronized void calendarTick(long now, int speed)
	{
		if (System.currentTimeMillis() < _retryAt)
		{
			return; // a failed tick: no retry (and no new warning) for a while
		}
		try
		{
			_lastNow = now;
			if (speed > 1)
			{
				if (_sim == null)
				{
					enter(now, speed);
				}
				_sim.advance(now, HOST);
				_msToChange = _sim.msToChange(SevenSigns.getInstance().getCurrentPeriod(), now, FeatureConfig.SSQ_NO_SCHEDULE_COMPETITION_DAYS, FeatureConfig.SSQ_NO_SCHEDULE_VALIDATION_DAYS);
			}
			else if (_sim != null)
			{
				leave(now);
			}
		}
		catch (RuntimeException e)
		{
			_retryAt = System.currentTimeMillis() + RETRY_MS;
			LOGGER.log(Level.WARNING, "LivingPopulation: the Seven Signs sim calendar failed (trying again in " + (RETRY_MS / 1000L) + " s): " + e.getMessage(), e);
		}
	}

	/** The stock schedule resumes (the population stopped while the sim calendar ran). */
	public static synchronized void release()
	{
		if (_sim != null)
		{
			try
			{
				leave(_lastNow);
			}
			catch (RuntimeException e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not hand the Seven Signs schedule back: " + e.getMessage(), e);
			}
		}
	}

	private static void enter(long now, int speed)
	{
		final SevenSigns signs = SevenSigns.getInstance();
		final long shift = now - System.currentTimeMillis();
		if (FeatureConfig.ALT_SEVENSIGNS_NO_SCHEDULE)
		{
			final long start = SevenSignsAutoClose.periodStart();
			_sim = SevenSignsCalendar.noSchedule((start > 0L) ? (start + shift) : 0L, now);
		}
		else
		{
			_sim = SevenSignsCalendar.scheduled(TimeZone.getDefault(), signs.getCurrentPeriod(), now + signs.getMilliToPeriodChange());
		}
		_msToChange = _sim.msToChange(signs.getCurrentPeriod(), now, FeatureConfig.SSQ_NO_SCHEDULE_COMPETITION_DAYS, FeatureConfig.SSQ_NO_SCHEDULE_VALIDATION_DAYS);
		signs.holdSchedule(() -> _msToChange);
		LOGGER.info("LivingPopulation: Seven Signs runs on the sim calendar at " + speed + "x (" + (FeatureConfig.ALT_SEVENSIGNS_NO_SCHEDULE ? "the no-schedule day timers" : "the weekly schedule") + "; the stock timers are held).");
		if ((shift != 0) && !FeatureConfig.ALT_SEVENSIGNS_NO_SCHEDULE)
		{
			// shortcut: the weekly schedule's next change is the stock stamp moved by the clock offset, so with the sim clock ahead of real time the first change is off the Monday 18:00 grid, the later ones are on it; upgrade by working the first change out from the sim time
			LOGGER.info("LivingPopulation: the first Seven Signs change at " + speed + "x is approximate (the stock stamp moved by the sim clock's offset from real time).");
		}
	}

	private static void leave(long now)
	{
		final SevenSigns signs = SevenSigns.getInstance();
		if (FeatureConfig.ALT_SEVENSIGNS_NO_SCHEDULE && (_sim.start() > 0L))
		{
			SevenSignsAutoClose.periodStarted(_sim.start() - (now - System.currentTimeMillis())); // the running period keeps its age
		}
		_sim = null;
		signs.releaseSchedule();
		LOGGER.info("LivingPopulation: Seven Signs back on the stock schedule at 1x" + (FeatureConfig.ALT_SEVENSIGNS_NO_SCHEDULE ? "." : " (armed from real time as at a server start: the period carries over, the next change is the next real Monday 18:00 or 15 minutes)."));
	}
}
