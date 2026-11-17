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

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.gameserver.managers.GlobalVariablesManager;

/**
 * Who owns the stock server's calendars that the Living Population can run on sim time (castle and clan hall sieges, cursed weapons, clan hall auctions, rent and
 * fees): the sim calendar owns them only from the resolver tick that took them over ({@link LivingSieges#stockClocks}) until it hands them back, and only then are
 * the stock real-time timers held and the stock clock the sim clock. A speed above 1 with the population not running (or not yet ticking) leaves the stock
 * calendars on real time, so nothing is held that nothing runs.
 */
public final class LivingStockClock
{
	private static final Logger LOGGER = Logger.getLogger(LivingStockClock.class.getName());

	/**
	 * global_variables: present exactly while the stock dates in the database are on the sim clock (set and deleted in the same transaction that moves them,
	 * {@link #convertStored}); its value is the sim clock minus real time, kept current while the sim calendar owns them. A clean stop removes it; one still
	 * there at boot means the server went down above speed 1 and {@link #recoverAfterCrash} turns the dates back into real ones.
	 */
	static final String ON_SIM_VAR = "LP_STOCK_CLOCKS_ON_SIM";
	/** How often (real time) the marker's offset is written while the sim calendar owns the stock calendars. */
	private static final long MARK_EVERY_MS = 10_000L;
	/**
	 * Every stock date column a sim run stores on the sim clock. A switch moves all of them in one transaction ({@link #convertStored}) before the castles,
	 * halls, auctions and cursed weapons move their dates in memory and store them again (Siege.toSimClock and toRealClock, CursedWeapon.switchClock, ClanHall and
	 * AuctionableHall.switchClock, ClanHallAuction.switchClock, LivingHallSieges.switchClock); the stock code run by the sim calendar stores sim dates meanwhile.
	 */
	private static final String[][] DATE_COLUMNS =
	{
		{"castle", "siegeDate"},
		{"castle", "regTimeEnd"},
		{"cursed_weapons", "endTime"},
		{"clanhall", "paidUntil"},
		{"clanhall_functions", "endTime"},
		{"auction", "endDate"},
		{"siegable_clanhall", "nextSiege"},
	};

	private static volatile boolean _owned;
	private static long _markedAt;

	private LivingStockClock()
	{
	}

	/** @return whether the sim calendar owns the stock calendars: their timers are held and their dates are on the sim clock */
	public static boolean owns()
	{
		return _owned;
	}

	/** @param owned set when the sim calendar takes the stock calendars over, cleared when it hands them back */
	static void set(boolean owned)
	{
		_owned = owned;
	}

	/** @return the stock calendars' clock: the sim clock while the sim calendar owns them, real time otherwise */
	public static long now()
	{
		return _owned ? LivingClock.now() : System.currentTimeMillis();
	}

	/**
	 * The database side of a switch, in ONE transaction: every stock date column ({@link #DATE_COLUMNS}) moves to the other clock and the marker is written
	 * (to the sim clock) or deleted (back to real time) with it, so the marker always says which clock every stored date is on, whatever the moment of a crash.
	 * The switch runs it before the castles, halls, auctions and cursed weapons move their own dates in memory; their saves after it write the same dates again.
	 * @param toSim true: the dates move onto the sim clock (+shift) and the marker is set; false: they move back (-shift) and the marker goes
	 * @param shift the sim clock minus real time
	 * @return whether it was committed; nothing changed otherwise
	 */
	static synchronized boolean convertStored(boolean toSim, long shift)
	{
		try (Connection con = DatabaseFactory.getConnection())
		{
			final boolean autoCommit = con.getAutoCommit();
			con.setAutoCommit(false);
			try
			{
				if (shift > 0L)
				{
					for (String[] column : DATE_COLUMNS)
					{
						// 0 means no date. Going back, only stamps past the shift move: an unsigned column must not go below 0.
						try (PreparedStatement ps = con.prepareStatement("UPDATE " + column[0] + " SET " + column[1] + " = " + column[1] + (toSim ? " + ?" : " - ?") + " WHERE " + column[1] + " > ?"))
						{
							ps.setLong(1, shift);
							ps.setLong(2, toSim ? 0L : shift);
							ps.executeUpdate();
						}
					}
				}
				if (toSim)
				{
					try (PreparedStatement ps = con.prepareStatement("REPLACE INTO global_variables (var, value) VALUES (?, ?)"))
					{
						ps.setString(1, ON_SIM_VAR);
						ps.setString(2, Long.toString(shift));
						ps.execute();
					}
				}
				else
				{
					try (PreparedStatement ps = con.prepareStatement("DELETE FROM global_variables WHERE var = ?"))
					{
						ps.setString(1, ON_SIM_VAR);
						ps.execute();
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
			LOGGER.log(Level.WARNING, "LivingPopulation: could not move the stored castle and clan hall dates to the " + (toSim ? "sim" : "real") + " clock: " + e.getMessage(), e);
			return false;
		}
		// The variables' own store at shutdown rewrites the whole table from memory: memory follows the committed row.
		if (toSim)
		{
			GlobalVariablesManager.getInstance().set(ON_SIM_VAR, shift);
			_markedAt = System.currentTimeMillis();
		}
		else
		{
			GlobalVariablesManager.getInstance().remove(ON_SIM_VAR);
			_markedAt = 0L;
		}
		return true;
	}

	/**
	 * While the sim calendar owns the stock calendars: keeps the marker's offset current, at most once every {@link #MARK_EVERY_MS} of real time (the offset
	 * grows with every tick above speed 1, and a recovery after a crash takes the dates back by the last one written). Only the value changes: every stored
	 * date is already on the sim clock.
	 * @param offset the sim clock minus real time
	 */
	static synchronized void keepMark(long offset)
	{
		final long real = System.currentTimeMillis();
		if ((_markedAt == 0L) || ((real - _markedAt) < MARK_EVERY_MS))
		{
			return; // not marked (the takeover's conversion failed), or written a moment ago
		}
		_markedAt = real;
		GlobalVariablesManager.getInstance().set(ON_SIM_VAR, offset);
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("UPDATE global_variables SET value = ? WHERE var = ?"))
		{
			ps.setString(1, Long.toString(offset));
			ps.setString(2, ON_SIM_VAR);
			ps.execute();
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not write the sim calendar marker: " + e.getMessage(), e);
		}
	}

	/**
	 * At boot, after the global variables and before the stock castles, clan halls, auctions and cursed weapons load (GameServer): when the server went down
	 * while the sim calendar owned the stock calendars (the marker is still there), every stock date column goes back to real time by the marker's offset and
	 * the marker is deleted in the same transaction ({@link #convertStored}), so a crash during the recovery itself leaves either everything to do again or
	 * nothing. The stock code then loads real dates as after a clean stop. Nothing happens on a normal boot.
	 * shortcut: the offset is at most {@link #MARK_EVERY_MS} of real time old (at 100x up to about 17 sim minutes), so a recovered date can be that much early;
	 * upgrade by writing the marker every tick.
	 */
	public static void recoverAfterCrash()
	{
		final GlobalVariablesManager variables = GlobalVariablesManager.getInstance();
		if (!variables.hasVariable(ON_SIM_VAR))
		{
			return;
		}
		final long offset = Math.max(0L, variables.getLong(ON_SIM_VAR, 0L));
		if (!convertStored(false, offset))
		{
			LOGGER.warning("LivingPopulation: the server went down with the castle and clan hall dates on the sim clock, and taking them back to real time failed (they stay " + (offset / 60_000L) + " minute(s) late until a start succeeds).");
			return; // the marker stays: the next boot tries again
		}
		LOGGER.warning("LivingPopulation: the server went down above SimSpeed 1. The castle sieges, clan hall rent, fees, auctions and sieges and the cursed weapons' end times were on the sim clock and are taken back to real time (" + (offset / 60_000L) + " minute(s)).");
	}
}
