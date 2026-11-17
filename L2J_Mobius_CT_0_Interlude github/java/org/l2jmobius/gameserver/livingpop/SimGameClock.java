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
 * The game clock (GameTimeTaskManager) applied to the sim clock. The stock one follows real time (a game day is 4 real hours, 24 game hours of 10
 * real minutes, night while the game hour is under 6, so the first 1 real hour of each 4 hours counted from the server's reference midnight); above speed 1
 * the sim's days run faster than it, and the cold sim's day-only and night-only monsters follow this one.
 */
public final class SimGameClock
{
	/** GameTimeTaskManager.MILLIS_PER_IG_DAY: 24 hours / 6 game days a day. */
	public static final long DAY_MS = 14_400_000L;
	/** The first 6 game hours of a game day (GameTimeTaskManager: night while the game hour is under 6). */
	public static final long NIGHT_MS = 3_600_000L;
	private static final long HOUR_MS = DAY_MS / 24;

	private SimGameClock()
	{
	}

	/** @return how far into its game day the time is, in milliseconds */
	private static long into(long time, long referenceTime)
	{
		return Math.floorMod(time - referenceTime, DAY_MS);
	}

	/**
	 * @param time a sim time
	 * @param referenceTime GameTimeTaskManager.getReferenceTime
	 * @return the game hour, 0 to 23, as GameTimeTaskManager.getGameHour gives it for that time
	 */
	public static int hour(long time, long referenceTime)
	{
		return (int) (into(time, referenceTime) / HOUR_MS);
	}

	/** @return whether it is game night (the game hour is under 6) at that sim time */
	public static boolean isNight(long time, long referenceTime)
	{
		return into(time, referenceTime) < NIGHT_MS;
	}

	/** @return when the game day or night the time is in ends */
	public static long periodEnd(long time, long referenceTime)
	{
		final long dayStart = time - into(time, referenceTime);
		return dayStart + (isNight(time, referenceTime) ? NIGHT_MS : DAY_MS);
	}

	/**
	 * @param night the period of a day-only (false) or night-only (true) spawn
	 * @param time a sim time inside that period
	 * @param referenceTime GameTimeTaskManager.getReferenceTime
	 * @return when the next period of it starts, after the one the time is in
	 */
	public static long nextStart(boolean night, long time, long referenceTime)
	{
		final long dayStart = time - into(time, referenceTime);
		if (night)
		{
			return dayStart + DAY_MS;
		}
		return dayStart + (isNight(time, referenceTime) ? NIGHT_MS : (DAY_MS + NIGHT_MS));
	}

	/**
	 * Which night a cold calculation reads: the real game clock's at speed 1, the sim's above it.
	 * @param fast whether the sim runs above speed 1
	 * @param realNight GameTimeTaskManager.isNight now
	 * @param simNow the sim time
	 * @param referenceTime GameTimeTaskManager.getReferenceTime
	 * @return whether it is night for the cold sim
	 */
	public static boolean night(boolean fast, boolean realNight, long simNow, long referenceTime)
	{
		return fast ? isNight(simNow, referenceTime) : realNight;
	}
}
