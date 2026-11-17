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
	private static final long CHECK_MS = SevenSignsCalendar.CHECK_MS;
	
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
		periodStarted(System.currentTimeMillis());
	}
	
	/** @param at when the period began (Living Population: back from the sim calendar, the real time the running period's age points to) */
	public static void periodStarted(long at)
	{
		GlobalVariablesManager.getInstance().set(PERIOD_START, at);
		GlobalVariablesManager.getInstance().storeMe();
	}
	
	/** @return when the period began, in real time (0 if never) */
	public static long periodStart()
	{
		return GlobalVariablesManager.getInstance().getLong(PERIOD_START, 0L);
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
		return Math.max(0L, (start + (days * SevenSignsCalendar.DAY_MS)) - System.currentTimeMillis());
	}
	
	private static void check()
	{
		if (SevenSigns.simOwned())
		{
			return; // Living Population: above 1x the cold layer runs the day timers on the sim calendar (LivingSevenSignsBridge)
		}
		try
		{
			checkAt(periodStart(), System.currentTimeMillis());
		}
		catch (RuntimeException e)
		{
			LOGGER.warning("SevenSigns: the no-schedule timer failed: " + e.getMessage());
		}
	}
	
	/**
	 * One look of the day timer.
	 * @param start when the period began
	 * @param now the time (the sim clock above 1x)
	 * @return whether it moved the period on
	 */
	static boolean checkAt(long start, long now)
	{
		final SevenSigns signs = SevenSigns.getInstance();
		final int period = signs.getCurrentPeriod();
		switch (SevenSignsCalendar.noScheduleAction(period, start, now, SevenSignsFestival.getInstance().isFestivalInProgress(), FeatureConfig.SSQ_NO_SCHEDULE_COMPETITION_DAYS, FeatureConfig.SSQ_NO_SCHEDULE_VALIDATION_DAYS))
		{
			case PERIOD_CHANGE:
			{
				// Recruiting and results only last a moment without a schedule (the priest and //signs go through them in one go): one left standing is a
				// transition that broke off or a single admin step, so carry it on to the next lasting period.
				LOGGER.info("SevenSigns: the " + signs.getCurrentPeriodName() + " period has stood for " + ((now - start) / 60_000L) + " minutes, moving on.");
				signs.forcePeriodChange();
				return true;
			}
			case SEAL_VALIDATION:
			{
				if (signs.isCompetitionPeriod())
				{
					LOGGER.info("SevenSigns: the competition ran " + FeatureConfig.SSQ_NO_SCHEDULE_COMPETITION_DAYS + " days with nobody closing it, closing it now.");
				}
				else
				{
					LOGGER.info("SevenSigns: the " + signs.getCurrentPeriodName() + " period has stood for " + ((now - start) / 60_000L) + " minutes, moving on.");
				}
				signs.forceSealValidation();
				return true;
			}
			case NEW_CYCLE:
			{
				LOGGER.info("SevenSigns: the seal validation period ran " + FeatureConfig.SSQ_NO_SCHEDULE_VALIDATION_DAYS + " days with nobody starting a new cycle, starting one now.");
				signs.forceNewCycle();
				return true;
			}
			default:
			{
				return false;
			}
		}
	}
}
