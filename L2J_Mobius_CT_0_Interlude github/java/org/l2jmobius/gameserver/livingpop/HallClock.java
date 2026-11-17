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
 * The clan hall economy's time rules as pure numbers (auction end, weekly rent, function fees). The server runs them on {@code Siege.stockNow()}: real time at
 * speed 1, the Living Population's sim clock above it.
 */
public final class HallClock
{
	/** "No sim timer set". */
	public static final long NONE = Long.MIN_VALUE;

	private HallClock()
	{
	}

	/**
	 * @param stamp a stored date; 0 and -1 are the server's "not set" and "temporary fee" marks, and stay as they are
	 * @param shiftMs the move to the other clock
	 * @return the date on the other clock
	 */
	public static long shift(long stamp, long shiftMs)
	{
		return (stamp > 0L) ? (stamp + shiftMs) : stamp;
	}

	/**
	 * The rent's paid-until after a payment (AuctionableHall.FeeTask): the weeks added until it is in the future, or a week from now for a hall never paid.
	 * @param paidUntil the date it was paid until (0 never)
	 * @param time the clock's now
	 * @param rateMs the rent period
	 * @return the new paid-until
	 */
	public static long paidUntilAfterFee(long paidUntil, long time, long rateMs)
	{
		if (paidUntil == 0L)
		{
			return time + rateMs;
		}
		long out = paidUntil;
		while (out <= time)
		{
			out += rateMs;
		}
		return out;
	}
}
