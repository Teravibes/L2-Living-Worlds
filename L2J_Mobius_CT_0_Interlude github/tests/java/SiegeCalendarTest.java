

import java.util.Calendar;
import java.util.TimeZone;

import org.l2jmobius.gameserver.livingpop.HallClock;
import org.l2jmobius.gameserver.livingpop.SiegeCalendar;

/**
 * The castle siege calendar's rules ({@link SiegeCalendar}): the stock next-date rule on any clock (real time, or the Living Population's sim clock above
 * speed 1), the registration end, and the time a siege has left on the clock its date is on.
 */
public class SiegeCalendarTest
{
	private static final TimeZone UTC = TimeZone.getTimeZone("UTC");
	private static int checks = 0;
	private static int failures = 0;

	private static Calendar at(int year, int month, int day, int hour, int minute)
	{
		final Calendar c = Calendar.getInstance(UTC);
		c.setFirstDayOfWeek(Calendar.SUNDAY);
		c.clear();
		c.set(year, month - 1, day, hour, minute, 0);
		return c;
	}

	public static void main(String[] args)
	{
		// Saturday 18:00 every 2 weeks (a castle's SiegeSchedule entry and Siege.ini SiegeCycle).
		final int sat = Calendar.SATURDAY;
		final Calendar siege = at(2026, 11, 14, 18, 0);
		eq(sat, siege.get(Calendar.DAY_OF_WEEK), "the fixture date is a Saturday");

		// A siege that just ended: the next one is the cycle later, same weekday and hour.
		Calendar next = at(2026, 11, 14, 18, 0);
		SiegeCalendar.advance(next, at(2026, 11, 14, 20, 0).getTimeInMillis(), sat, 18, 2);
		eq(at(2026, 11, 28, 18, 0).getTimeInMillis(), next.getTimeInMillis(), "after a Saturday siege the next is two weeks on, same hour");

		// Back in the same week before the schedule's slot: stays in the week (the date is first moved to now).
		next = at(2026, 11, 7, 18, 0);
		final Calendar mondayNow = at(2026, 11, 16, 10, 0);
		SiegeCalendar.advance(next, mondayNow.getTimeInMillis(), sat, 18, 2);
		eq(at(2026, 11, 21, 18, 0).getTimeInMillis(), next.getTimeInMillis(), "a date long past moves to the schedule's slot of now's week");

		// The sim clock far ahead of the date (100 sim days later): the date follows the sim clock, never stays in the past of it.
		next = at(2026, 11, 28, 18, 0);
		final long simNow = at(2027, 3, 3, 9, 30).getTimeInMillis();
		SiegeCalendar.advance(next, simNow, sat, 18, 2);
		truth(next.getTimeInMillis() >= simNow, "on the sim clock the next siege is not before the sim now");
		eq(sat, next.get(Calendar.DAY_OF_WEEK), "and it keeps the schedule's weekday");
		eq(18, next.get(Calendar.HOUR_OF_DAY), "and hour");
		truth(next.getTimeInMillis() - simNow < 3L * 7 * 86_400_000L, "and is within a cycle and a week of the sim now");

		// A date still ahead is only snapped to the slot.
		next = at(2026, 11, 20, 3, 0);
		SiegeCalendar.advance(next, at(2026, 11, 16, 10, 0).getTimeInMillis(), sat, 18, 2);
		eq(at(2026, 11, 21, 18, 0).getTimeInMillis(), next.getTimeInMillis(), "a date ahead is set to the weekday and hour of its week");

		// The siege's left time is on the clock the date is on.
		final long date = at(2026, 11, 21, 18, 0).getTimeInMillis();
		eq(90L * 60_000L, SiegeCalendar.siegeLeft(date, 120, date + (30L * 60_000L)), "30 minutes into a 2 hour siege there are 90 left");
		eq(1L, SiegeCalendar.siegeLeft(date, 120, date + (3L * 3_600_000L)), "a siege past its end has 1 ms left");
		// The old bug: the date (real) against the cold clock ahead of real time (a faster run) read the siege as over at once.
		final long coldAheadOfReal = date + (5L * 86_400_000L);
		eq(1L, SiegeCalendar.siegeLeft(date, 120, coldAheadOfReal), "against a clock days ahead the date reads as over (why the siege clock is passed in)");
		eq(120L * 60_000L, SiegeCalendar.siegeLeft(date, 120, date), "against the siege's own clock at its start the full length is left");

		// A siege that ends in the very millisecond of its slot gets the next slot, never the same one again (the sim clock steps in whole seconds).
		next = at(2026, 11, 21, 18, 0);
		SiegeCalendar.advance(next, at(2026, 11, 21, 18, 0).getTimeInMillis(), sat, 18, 2);
		eq(at(2026, 12, 5, 18, 0).getTimeInMillis(), next.getTimeInMillis(), "at exactly the slot the next siege is a cycle on");

		// Registration ends within 24 hours of the siege, and the stock marks it only while more than 13600000 ms are left.
		truth(!SiegeCalendar.registrationEnds(date, date - 86_400_000L - 1L), "registration is not ended more than 24 hours before");
		truth(SiegeCalendar.registrationEnds(date, date - 86_400_000L), "registration ends 24 hours before");
		truth(SiegeCalendar.registrationEnds(date, date - 13_600_001L), "and still just over the stock's lower bound");
		truth(!SiegeCalendar.registrationEnds(date, date - 13_600_000L), "but not in the last 13600000 ms (the stock never marks it there)");
		truth(!SiegeCalendar.registrationEnds(date, date + 1L), "nor while the siege is on");

		// Hall dates: the marks 0 (never) and -1 (temporary fee) stay, a stamp moves with the clock and back.
		eq(0L, HallClock.shift(0L, 5_000L), "a never-set date stays 0 on a clock switch");
		eq(-1L, HallClock.shift(-1L, 5_000L), "the temporary-fee mark stays -1");
		eq(1_005_000L, HallClock.shift(1_000_000L, 5_000L), "a stamp moves to the sim clock");
		eq(1_000_000L, HallClock.shift(HallClock.shift(1_000_000L, 5_000L), -5_000L), "and back keeps its time left");
		// The weekly rent: weeks added until it is in the future; a hall never paid is paid a week from now.
		final long week = 604_800_000L;
		eq(10L * week, HallClock.paidUntilAfterFee(9L * week, 9L * week, week), "rent due now is paid until a week on");
		eq(12L * week, HallClock.paidUntilAfterFee(9L * week, (11L * week) + 5L, week), "a rent two weeks behind (a fast run) catches up to the first future week");
		eq((7L * week) + week, HallClock.paidUntilAfterFee(0L, 7L * week, week), "a hall never paid is paid a week from now");

		if (failures > 0)
		{
			System.out.println(failures + " of " + checks + " checks failed");
			System.exit(1);
		}
		System.out.println("OK");
	}

	private static void eq(long expected, long actual, String what)
	{
		checks++;
		if (expected == actual)
		{
			System.out.println("  ok   " + what);
		}
		else
		{
			failures++;
			System.out.println("  FAIL " + what + " (expected " + expected + ", got " + actual + ")");
		}
	}

	private static void truth(boolean condition, String what)
	{
		checks++;
		if (condition)
		{
			System.out.println("  ok   " + what);
		}
		else
		{
			failures++;
			System.out.println("  FAIL " + what);
		}
	}
}
