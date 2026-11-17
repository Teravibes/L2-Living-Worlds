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

import java.util.Calendar;

/**
 * The castle siege calendar's rules, as pure numbers: the stock server's own next-siege-date rule (Siege.setNextSiegeDate) and the time a siege has left.
 * The server runs it on the clock {@code Siege.stockNow()} gives: real time at speed 1, the Living Population's sim clock above it, so the same rule makes
 * the castle's dates at any speed.
 */
public final class SiegeCalendar
{
	/** How long before its siege a castle's registration ends (Siege.ScheduleStartSiegeTask: 24 h). */
	public static final long REGISTRATION_END_MS = 86_400_000L;
	/** The stock's lower bound of that window (ScheduleStartSiegeTask: 13600000 ms). */
	public static final long REGISTRATION_LAST_MS = 13_600_000L;

	private SiegeCalendar()
	{
	}

	/**
	 * The stock rule for a castle's next siege date, moved on in place: from the later of the castle's date and now, the schedule's weekday and hour (minutes
	 * and seconds zero), and the siege cycle's weeks more when that is already past.
	 * @param date the castle's siege date (changed)
	 * @param now the clock's now, milliseconds
	 * @param dayOfWeek the schedule's {@link Calendar#DAY_OF_WEEK} (SiegeSchedule.xml)
	 * @param hour the schedule's hour of day
	 * @param cycleWeeks weeks between two sieges (Siege.ini SiegeCycle)
	 */
	public static void advance(Calendar date, long now, int dayOfWeek, int hour, int cycleWeeks)
	{
		if (date.getTimeInMillis() < now)
		{
			date.setTimeInMillis(now);
		}
		date.set(Calendar.DAY_OF_WEEK, dayOfWeek);
		date.set(Calendar.HOUR_OF_DAY, hour);
		date.set(Calendar.MINUTE, 0);
		date.set(Calendar.SECOND, 0);
		if (date.getTimeInMillis() <= now)
		{
			date.add(Calendar.WEEK_OF_YEAR, cycleWeeks); // not before: a siege that ends in the very millisecond of its slot (the sim clock steps in whole seconds) must not get the same slot again
		}
	}

	/**
	 * @param dateMs the castle's siege date
	 * @param lengthMinutes the siege's length (Siege.ini SiegeLength)
	 * @param stockNow the clock the siege date is on ({@code Siege.stockNow()}), never the cold clock when a speed change has set the two apart
	 * @return how long the siege has left, at least 1 ms
	 */
	public static long siegeLeft(long dateMs, int lengthMinutes, long stockNow)
	{
		return Math.max(1L, (dateMs + (lengthMinutes * 60_000L)) - stockNow);
	}

	/**
	 * @param dateMs the castle's siege date
	 * @param stockNow the siege clock's now
	 * @return whether the stock marks the registration over now: only when the siege is within 24 hours and more than 13600000 ms (the stock's own bound,
	 *         about 3.8 hours) away, as Siege.ScheduleStartSiegeTask does; a siege date set closer than that gets no end of registration
	 */
	public static boolean registrationEnds(long dateMs, long stockNow)
	{
		final long left = dateMs - stockNow;
		return (left <= REGISTRATION_END_MS) && (left > REGISTRATION_LAST_MS);
	}
}
