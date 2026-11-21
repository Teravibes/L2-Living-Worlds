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
package org.l2jmobius.gameserver.model.olympiad;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.Set;
import java.util.TimeZone;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.gameserver.config.OlympiadConfig;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.model.StatSet;

/**
 * Project-owned bridge between the cold noble bots (Living Population, ColdOlympiad) and the stock Olympiad's nobles
 * records. It lives in the stock package to reach the records (Olympiad.getNobleStats, addNobleStats). A cold match is
 * written as OlympiadGame writes a played one (points, matches done, won, lost, drawn), so the stock save and the stock
 * hero choice at the end of the month count bots like players. Every call takes the matcher's monitor, as
 * PhantomOlympiadBridge does.
 */
public final class LivingOlympiadBridge
{
	private static final Logger LOGGER = Logger.getLogger(LivingOlympiadBridge.class.getName());

	private LivingOlympiadBridge()
	{
	}

	/** The sim calendar above speed 1 (null at speed 1, where the stock calendar runs on real time). Changed on the resolver thread only. */
	private static volatile OlympiadCalendar _sim;
	private static long _lastNow;
	private static long _retryAt; // real time
	private static final long RETRY_MS = 30_000L;

	private static final OlympiadCalendar.Listener STOCK = new OlympiadCalendar.Listener()
	{
		@Override
		public void weekly(long at)
		{
			Olympiad.getInstance().addWeeklyPoints();
			LOGGER.info("LivingPopulation: Olympiad weekly points added on the sim calendar.");
		}

		@Override
		public void compEnd(long at)
		{
			Olympiad.getInstance().saveOlympiadStatus();
		}

		@Override
		public void periodEnd(long at)
		{
			Olympiad.getInstance().simPeriodEnd(); // heroes, the month's data, the ranking and the Gate Pass rewards, as the stock end of period does them
			LOGGER.info("LivingPopulation: Olympiad period " + Olympiad.getInstance().getCurrentCycle() + " ended on the sim calendar: heroes chosen, validation period begins.");
		}

		@Override
		public void validationEnd(long at)
		{
			Olympiad.getInstance().simValidationEnd(); // the nobles are deleted, the next cycle begins
			LOGGER.info("LivingPopulation: Olympiad validation period ended on the sim calendar: cycle " + Olympiad.getInstance().getCurrentCycle() + " begins.");
		}
	};

	/**
	 * The Olympiad's calendar, once per resolver tick. At speed 1 nothing is done here (the stock timers run on real time). Above 1 the competition window,
	 * the weekly points and the period and validation ends run on sim time, by the stock rules and settings (Olympiad.ini, {@link OlympiadCalendar}), and
	 * make the stock state changes through the stock code; the stock real-time timers are held, and armed again from real time when the speed is back to 1.
	 * @param now the sim time
	 * @param speed the sim speed
	 */
	public static synchronized void calendarTick(long now, int speed)
	{
		if (System.currentTimeMillis() < _retryAt)
		{
			return; // a failed tick: no retry (and no new warning) for a while
		}
		if (!OlympiadConfig.OLYMPIAD_ENABLED)
		{
			return;
		}
		try
		{
			_lastNow = now;
			if (speed > 1)
			{
				if (_sim == null)
				{
					enterSim(now, speed);
				}
				_sim.advance(now, STOCK);
			}
			else if (_sim != null)
			{
				leaveSim(now);
			}
		}
		catch (RuntimeException e)
		{
			_retryAt = System.currentTimeMillis() + RETRY_MS;
			LOGGER.log(Level.WARNING, "LivingPopulation: the Olympiad sim calendar failed (trying again in " + (RETRY_MS / 1000L) + " s): " + e.getMessage(), e);
		}
	}

	/** The stock timers resume (the population stopped while the sim calendar ran). */
	public static synchronized void release()
	{
		if (_sim != null)
		{
			try
			{
				leaveSim(_lastNow);
			}
			catch (RuntimeException e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not hand the Olympiad timers back: " + e.getMessage(), e);
			}
		}
	}

	private static void enterSim(long now, int speed)
	{
		final Olympiad olympiad = Olympiad.getInstance();
		final long shift = now - System.currentTimeMillis();
		final long[] s = olympiad.simSnapshot();
		final OlympiadCalendar.Config config = new OlympiadCalendar.Config(OlympiadConfig.OLYMPIAD_START_TIME, OlympiadConfig.OLYMPIAD_MIN, OlympiadConfig.OLYMPIAD_CPERIOD, OlympiadConfig.OLYMPIAD_WPERIOD, OlympiadConfig.OLYMPIAD_VPERIOD, OlympiadConfig.OLYMPIAD_USE_CUSTOM_PERIOD_SETTINGS, OlympiadConfig.OLYMPIAD_PERIOD, OlympiadConfig.OLYMPIAD_PERIOD_MULTIPLIER, Set.copyOf(OlympiadConfig.OLYMPIAD_COMPETITION_DAYS));
		olympiad.holdForSim();
		_sim = OlympiadCalendar.fromStock(config, TimeZone.getDefault(), shift, now, (int) s[0], s[1], s[2], s[3], s[4], s[5], s[6] != 0);
		LOGGER.info("LivingPopulation: the Olympiad runs on the sim calendar at " + speed + "x (the stock timers are held).");
		if (shift != 0)
		{
			// shortcut: the period end and the weekly change are the stock stamps moved by the clock offset, so with the sim clock ahead of real time the first of them is off the stock noon grid (the competition windows and every later period follow the rules exactly); upgrade by working the first period end out from the sim time
			LOGGER.info("LivingPopulation: the first Olympiad period end at " + speed + "x is approximate (the stock stamp moved by the sim clock's offset from real time).");
		}
	}

	private static void leaveSim(long now)
	{
		final OlympiadCalendar sim = _sim;
		_sim = null;
		Olympiad.getInstance().resumeFromSim((sim.period() == 1) ? Math.max(0L, sim.validationEnd() - now) : 0L);
		// shortcut: back at 1x the stock schedule is armed from real time as after a server restart (a period end already passed in real time is closed now, heroes and rewards included, FPC-581); the period, the cycle, the points and the heroes carry over; upgrade by carrying the sim calendar's period end over
		LOGGER.info("LivingPopulation: the Olympiad is back on the stock timers at 1x (armed from real time as at a server start, so the period end is approximate).");
	}

	/**
	 * @param now the sim time
	 * @return {@link #inCompPeriod()} on real time at speed 1, the sim calendar's window above it
	 */
	public static boolean inCompPeriod(long now)
	{
		final OlympiadCalendar sim = _sim;
		return (sim != null) ? sim.open(now) : inCompPeriod();
	}

	/** @return whether the Olympiad is running its competition period (matches may be played) */
	public static boolean inCompPeriod()
	{
		final Olympiad olympiad = Olympiad.getInstance();
		return (olympiad != null) && olympiad.inCompPeriod() && !olympiad.isOlympiadEnd() && (olympiad.getMillisToCompEnd() >= 600_000L); // as the stock sign-up: none in the last 10 minutes
	}

	/**
	 * @param charId the bot's character id
	 * @param classId its main class (the class its record ranks under)
	 * @param name its name
	 * @return its points, its record made as a new noble's when it has none (and its class brought up to date: the hero choice reads it)
	 */
	public static int points(int charId, int classId, String name)
	{
		final int points;
		final boolean stored;
		synchronized (OlympiadManager.getInstance())
		{
			final StatSet noble = Olympiad.addNobleStats(charId, classId, name);
			points = noble.getInt(Olympiad.POINTS, 0);
			if (noble.getInt(Olympiad.CLASS_ID, classId) == classId)
			{
				return points;
			}
			// A bot made noble before its third class change: its record follows its class, as the hero choice (by class) reads it.
			noble.set(Olympiad.CLASS_ID, classId);
			stored = !noble.getBoolean("to_save", false);
		}
		if (stored)
		{
			// The stock save writes the class only with a new record: a stored one is set here.
			try (Connection con = DatabaseFactory.getConnection();
				PreparedStatement statement = con.prepareStatement("UPDATE olympiad_nobles SET class_id = ? WHERE charId = ?"))
			{
				statement.setInt(1, classId);
				statement.setInt(2, charId);
				statement.execute();
			}
			catch (SQLException e)
			{
				LOGGER.log(Level.WARNING, "LivingOlympiadBridge: could not update the class of noble " + charId, e);
			}
		}
		return points;
	}

	/**
	 * Writes a played match, as OlympiadGame does.
	 * @param winner the winner's character id (on a draw, one side)
	 * @param loser the loser's (on a draw, the other side)
	 * @param pointDiff the points it moves (unused on a draw)
	 * @param draw neither won: each loses its own points over 5, at most the cap (OlympiadGame)
	 * @return false when either has no record
	 */
	public static boolean record(int winner, int loser, int pointDiff, boolean draw)
	{
		synchronized (OlympiadManager.getInstance())
		{
			final StatSet one = Olympiad.getNobleStats(winner);
			final StatSet two = Olympiad.getNobleStats(loser);
			if ((one == null) || (two == null))
			{
				return false;
			}
			one.set(Olympiad.COMP_DONE, one.getInt(Olympiad.COMP_DONE, 0) + 1);
			two.set(Olympiad.COMP_DONE, two.getInt(Olympiad.COMP_DONE, 0) + 1);
			if (draw)
			{
				one.set(Olympiad.POINTS, one.getInt(Olympiad.POINTS, 0) - Math.min(one.getInt(Olympiad.POINTS, 0) / 5, OlympiadConfig.OLYMPIAD_MAX_POINTS));
				two.set(Olympiad.POINTS, two.getInt(Olympiad.POINTS, 0) - Math.min(two.getInt(Olympiad.POINTS, 0) / 5, OlympiadConfig.OLYMPIAD_MAX_POINTS));
				one.set(Olympiad.COMP_DRAWN, one.getInt(Olympiad.COMP_DRAWN, 0) + 1);
				two.set(Olympiad.COMP_DRAWN, two.getInt(Olympiad.COMP_DRAWN, 0) + 1);
			}
			else
			{
				one.set(Olympiad.POINTS, one.getInt(Olympiad.POINTS, 0) + pointDiff);
				two.set(Olympiad.POINTS, two.getInt(Olympiad.POINTS, 0) - pointDiff);
				one.set(Olympiad.COMP_WON, one.getInt(Olympiad.COMP_WON, 0) + 1);
				two.set(Olympiad.COMP_LOST, two.getInt(Olympiad.COMP_LOST, 0) + 1);
			}
			return true;
		}
	}

	/** A character that is no hero (ColdHeroes.NONE). */
	public static final int HERO_NONE = 0;
	/** A hero of the month that has not claimed the status yet. */
	public static final int HERO_UNCLAIMED = 1;
	/** A hero that has claimed the status. */
	public static final int HERO_CLAIMED = 2;

	/**
	 * @param charId a character
	 * @return its hero status as the stock {@link Hero} holds it: {@link #HERO_NONE}, {@link #HERO_UNCLAIMED} or {@link #HERO_CLAIMED}
	 */
	public static int heroState(int charId)
	{
		final Hero hero = Hero.getInstance();
		return hero.isHero(charId) ? HERO_CLAIMED : (hero.isUnclaimedHero(charId) ? HERO_UNCLAIMED : HERO_NONE);
	}

	/**
	 * A cold hero bot claims its status, as a player does at the Monument of Heroes.
	 * @param charId the bot's character (not in the world)
	 * @param clanId its clan, 0 for none
	 */
	public static void claimHero(int charId, int clanId)
	{
		Hero.getInstance().claimHero(charId, (clanId == 0) ? null : ClanTable.getInstance().getClan(clanId));
	}

	/** @return the match's time limit in seconds (OlympiadBattle) */
	public static double battleSeconds()
	{
		return OlympiadConfig.OLYMPIAD_BATTLE / 1000.0;
	}

	/** @return the stock cap on the points one match moves (OlympiadMaxPoints) */
	public static int maxPoints()
	{
		return OlympiadConfig.OLYMPIAD_MAX_POINTS;
	}

	/** @return the item and count a match's winner gets ({OlympiadBattleRewardItem, the class or non-class count}) */
	public static int[] reward(boolean classed)
	{
		return new int[] { OlympiadConfig.OLYMPIAD_BATTLE_REWARD_ITEM, classed ? OlympiadConfig.OLYMPIAD_CLASSED_RITEM_C : OlympiadConfig.OLYMPIAD_NONCLASSED_RITEM_C };
	}

	/**
	 * A noble bot takes the Noblesse Gate Pass reward the stock Olympiad worked out for its character after a period (kept in points in the
	 * character's variables, as for a player at the Olympiad Manager), so it is not given twice.
	 * @param charId the bot's character (not in the world)
	 * @return {item, count} with OlympiadGPPerPoint applied, or null when it has none
	 */
	public static int[] claimPasses(int charId)
	{
		int points = 0;
		try (Connection con = DatabaseFactory.getConnection())
		{
			final boolean autoCommit = con.getAutoCommit();
			con.setAutoCommit(false);
			try
			{
				try (PreparedStatement select = con.prepareStatement("SELECT val FROM character_variables WHERE charId=? AND var=? FOR UPDATE"))
				{
					select.setInt(1, charId);
					select.setString(2, Olympiad.UNCLAIMED_OLYMPIAD_PASSES_VAR);
					try (java.sql.ResultSet rs = select.executeQuery())
					{
						if (rs.next())
						{
							points = Math.max(0, OlympiadRewardRules.parseStored(rs.getString(1)));
						}
					}
				}
				if (points > 0)
				{
					try (PreparedStatement delete = con.prepareStatement("DELETE FROM character_variables WHERE charId=? AND var=?"))
					{
						delete.setInt(1, charId);
						delete.setString(2, Olympiad.UNCLAIMED_OLYMPIAD_PASSES_VAR);
						delete.executeUpdate();
					}
				}
				con.commit();
			}
			catch (SQLException e)
			{
				con.rollback();
				throw e;
			}
			finally
			{
				con.setAutoCommit(autoCommit);
			}
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "LivingOlympiadBridge: could not take the Olympiad reward of character " + charId + ": " + e.getMessage(), e);
			return null;
		}
		return (points <= 0) ? null : new int[] { OlympiadConfig.OLYMPIAD_COMP_RITEM, (int) Math.min(Integer.MAX_VALUE, (long) points * OlympiadConfig.OLYMPIAD_GP_PER_POINT) };
	}
}
