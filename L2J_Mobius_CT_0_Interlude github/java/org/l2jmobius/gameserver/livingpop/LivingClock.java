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
 * The Living Population's clock. Every time the simulation reads or stores (resolve spans, travel legs, crafts, orders,
 * demand buckets, the ledger, decision logs) comes from here, so the cold simulation can run faster than real time for
 * testing (the {@code SimSpeed} setting, {@code .livingpop speed N}).
 * <ul>
 * <li>At speed 1 it is real time plus a saved offset. The offset only exists after a faster run: it keeps the clock from
 * going backwards, so times stored during that run never land in the future.</li>
 * <li>Above speed 1 it is stepped: each resolver tick moves it forward by exactly one resolve interval, and the ticks are
 * scheduled speed times as often. A server that cannot keep up runs slower than asked, never with longer spans.</li>
 * </ul>
 * The offset is saved next to the other Living Population files and must stay with the database it belongs to.
 */
public final class LivingClock
{
	/** The highest speed accepted; each step of speed is that many more resolver ticks per real second. */
	public static final int MAX_SPEED = 100;

	private static int _speed = 1;
	private static long _offset; // speed 1: now = real time + offset
	private static long _sim; // above speed 1: moved only by step()

	private LivingClock()
	{
	}

	/** @return the simulation's current time, in milliseconds */
	public static synchronized long now()
	{
		return (_speed > 1) ? _sim : (System.currentTimeMillis() + _offset);
	}

	/** @return the current speed, 1 = real time */
	public static synchronized int speed()
	{
		return _speed;
	}

	/**
	 * Sets the speed, clamped to 1..{@link #MAX_SPEED}. The clock carries on from where it is, in either direction.
	 * @param speed the wanted speed
	 * @return the speed now in effect
	 */
	public static synchronized int setSpeed(int speed)
	{
		final int wanted = Math.max(1, Math.min(MAX_SPEED, speed));
		if (wanted == _speed)
		{
			return _speed;
		}
		final long at = now();
		if (wanted > 1)
		{
			_sim = at;
		}
		else
		{
			_offset = at - System.currentTimeMillis();
		}
		_speed = wanted;
		return _speed;
	}

	/**
	 * Moves the clock forward by one resolve interval. Does nothing at speed 1, where the clock follows real time.
	 * @param ms the interval
	 */
	public static synchronized void step(long ms)
	{
		if (_speed > 1)
		{
			_sim += Math.max(0L, ms);
		}
	}

	/** @return the offset from real time to save, in milliseconds */
	public static synchronized long offset()
	{
		return now() - System.currentTimeMillis();
	}

	/**
	 * Restores a saved offset at start. The clock never moves backwards: a saved offset behind the current clock is
	 * ignored.
	 * @param offset the saved offset from {@link #offset()}
	 */
	public static synchronized void restore(long offset)
	{
		final long at = Math.max(now(), System.currentTimeMillis() + offset);
		if (_speed > 1)
		{
			_sim = at;
		}
		else
		{
			_offset = at - System.currentTimeMillis();
		}
	}
}
