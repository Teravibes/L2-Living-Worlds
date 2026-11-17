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
 * Who owns the stock server's calendars that the Living Population can run on sim time (castle and clan hall sieges, cursed weapons, clan hall auctions, rent and
 * fees): the sim calendar owns them only from the resolver tick that took them over ({@link LivingSieges#stockClocks}) until it hands them back, and only then are
 * the stock real-time timers held and the stock clock the sim clock. A speed above 1 with the population not running (or not yet ticking) leaves the stock
 * calendars on real time, so nothing is held that nothing runs.
 */
public final class LivingStockClock
{
	private static volatile boolean _owned;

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
}
