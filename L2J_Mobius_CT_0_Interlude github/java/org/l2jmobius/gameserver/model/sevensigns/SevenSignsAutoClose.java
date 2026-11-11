/*
 * This file is part of the L2J Mobius project.
 * 
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.model.sevensigns;

import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.FeatureConfig;
import org.l2jmobius.gameserver.managers.GlobalVariablesManager;
import org.l2jmobius.gameserver.model.StatSet;

/**
 * Timers for the no-schedule mode (SevenSignsNoSchedule): the competition closes by itself after
 * SevenSignsCompetitionDays and the seal validation period starts a new cycle after SevenSignsValidationDays, unless a
 * player moves the cycle on earlier at a priest (every period change restarts the count). A close with no player
 * contribution this cycle ends in a tie. The period start is kept in the global variables, so a restart keeps the count.
 */
public final class SevenSignsAutoClose
{
	private static final Logger LOGGER = Logger.getLogger(SevenSignsAutoClose.class.getName());
	private static final String PERIOD_START = "SevenSignsNoSchedulePeriodStart";
	private static final String PLAYER_FESTIVAL_CYCLE = "SevenSignsPlayerFestivalCycle";
	private static final long DAY_MS = 86_400_000L;
	private static final long CHECK_MS = 60_000L;
	private static final long STUCK_MS = 10 * 60_000L; // a recruiting or results period this old is a transition that broke off
	
	private SevenSignsAutoClose()
	{
	}
	
	/** Starts the check, once, at server start in no-schedule mode. A server without a saved period start counts from now. */
	public static void start()
	{
		if (!FeatureConfig.ALT_SEVENSIGNS_NO_SCHEDULE)
		{
			return;
		}
		if (GlobalVariablesManager.getInstance().getLong(PERIOD_START, 0L) <= 0L)
		{
			periodStarted();
		}
		ThreadPool.scheduleAtFixedRate(SevenSignsAutoClose::check, CHECK_MS, CHECK_MS);
	}
	
	/** @return whether the day timers can move the server's cycle on (no schedule, and either setting above 0) */
	public static boolean timersOn()
	{
		return FeatureConfig.ALT_SEVENSIGNS_NO_SCHEDULE && ((FeatureConfig.SSQ_NO_SCHEDULE_COMPETITION_DAYS > 0) || (FeatureConfig.SSQ_NO_SCHEDULE_VALIDATION_DAYS > 0));
	}
	
	/** @return no schedule and no day timers: only a player or admin ever moves the cycle (the living bots' own Strife contest then stands in for the seal) */
	public static boolean manualCycle()
	{
		return FeatureConfig.ALT_SEVENSIGNS_NO_SCHEDULE && !timersOn();
	}
	
	/** Every period change, by a player, an admin or this timer, restarts the count. */
	public static void periodStarted()
	{
		GlobalVariablesManager.getInstance().set(PERIOD_START, System.currentTimeMillis());
		GlobalVariablesManager.getInstance().storeMe();
	}
	
	/** A player party registered a festival score this cycle: that counts as taking part. */
	public static void playerFestivalScored()
	{
		GlobalVariablesManager.getInstance().set(PLAYER_FESTIVAL_CYCLE, SevenSigns.getInstance().getCurrentCycle());
		GlobalVariablesManager.getInstance().storeMe();
	}
	
	/**
	 * @param signs the Seven Signs
	 * @return whether a player took part in this cycle's competition: a registered player (a living bot has no seal vote) contributed seal stones, or a
	 *         player party registered a festival score
	 */
	static boolean playerTookPart(SevenSigns signs)
	{
		if (GlobalVariablesManager.getInstance().getInt(PLAYER_FESTIVAL_CYCLE, -1) == signs.getCurrentCycle())
		{
			return true;
		}
		synchronized (signs) // every registration writer holds this lock (setPlayerInfo, setLivingMember), as does a period change
		{
			for (StatSet member : signs._signsPlayerData.values())
			{
				if ((member.getInt("seal", SevenSigns.SEAL_NULL) != SevenSigns.SEAL_NULL) && (member.getInt("contribution_score", 0) > 0))
				{
					return true;
				}
			}
		}
		return false;
	}
	
	/**
	 * @param periodStart when the period began
	 * @param days the period's length setting (0 or less: never by itself)
	 * @param now the time
	 * @return whether the period has run its length
	 */
	static boolean due(long periodStart, int days, long now)
	{
		return (days > 0) && (periodStart > 0L) && ((now - periodStart) >= (days * DAY_MS));
	}
	
	/** @return the time left before the timer moves the period on, or Long.MAX_VALUE when it never does in this period */
	public static long msToPeriodChange()
	{
		final SevenSigns signs = SevenSigns.getInstance();
		final int days = signs.isCompetitionPeriod() ? FeatureConfig.SSQ_NO_SCHEDULE_COMPETITION_DAYS : (signs.isSealValidationPeriod() ? FeatureConfig.SSQ_NO_SCHEDULE_VALIDATION_DAYS : 0);
		final long start = GlobalVariablesManager.getInstance().getLong(PERIOD_START, 0L);
		if ((days <= 0) || (start <= 0L))
		{
			return Long.MAX_VALUE;
		}
		return Math.max(0L, (start + (days * DAY_MS)) - System.currentTimeMillis());
	}
	
	private static void check()
	{
		try
		{
			final SevenSigns signs = SevenSigns.getInstance();
			final long start = GlobalVariablesManager.getInstance().getLong(PERIOD_START, 0L);
			final long now = System.currentTimeMillis();
			final int period = signs.getCurrentPeriod();
			if (((period == SevenSigns.PERIOD_COMP_RECRUITING) || (period == SevenSigns.PERIOD_COMP_RESULTS)) && (start > 0L) && ((now - start) >= STUCK_MS))
			{
				// Recruiting and results only last a moment without a schedule (the priest and //signs go through them in one go): one left standing is a
				// transition that broke off or a single admin step, so carry it on to the next lasting period.
				LOGGER.info("SevenSigns: the " + signs.getCurrentPeriodName() + " period has stood for " + ((now - start) / 60_000L) + " minutes, moving on.");
				if (period == SevenSigns.PERIOD_COMP_RECRUITING)
				{
					signs.forcePeriodChange();
				}
				else
				{
					signs.forceSealValidation();
				}
			}
			else if (SevenSignsFestival.getInstance().isFestivalInProgress())
			{
				return; // never in the middle of a festival run: it closes at the next check after the run (no new cycle starts when the close is near, cycleFits)
			}
			else if (signs.isCompetitionPeriod() && due(start, FeatureConfig.SSQ_NO_SCHEDULE_COMPETITION_DAYS, now))
			{
				LOGGER.info("SevenSigns: the competition ran " + FeatureConfig.SSQ_NO_SCHEDULE_COMPETITION_DAYS + " days with nobody closing it, closing it now.");
				signs.forceSealValidation();
			}
			else if (signs.isSealValidationPeriod() && due(start, FeatureConfig.SSQ_NO_SCHEDULE_VALIDATION_DAYS, now))
			{
				LOGGER.info("SevenSigns: the seal validation period ran " + FeatureConfig.SSQ_NO_SCHEDULE_VALIDATION_DAYS + " days with nobody starting a new cycle, starting one now.");
				signs.forceNewCycle();
			}
		}
		catch (RuntimeException e)
		{
			LOGGER.warning("SevenSigns: the no-schedule timer failed: " + e.getMessage());
		}
	}
}
