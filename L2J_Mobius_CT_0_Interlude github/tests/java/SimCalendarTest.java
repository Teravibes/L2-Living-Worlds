import java.util.ArrayList;
import java.util.Calendar;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

import org.l2jmobius.gameserver.model.olympiad.OlympiadCalendar;
import org.l2jmobius.gameserver.model.sevensigns.SevenSignsCalendar;

/**
 * The sim calendars of the Olympiad and the Seven Signs (SimSpeed above 1): the stock schedule rules on a clock that is passed in. Every date is UTC so the
 * test does not depend on the machine's zone.
 */
public class SimCalendarTest
{
	private static final TimeZone UTC = TimeZone.getTimeZone("UTC");
	private static final long H = 3_600_000L;
	private static final long DAY = 24 * H;
	private static int checks;

	private static void check(boolean condition, String message)
	{
		checks++;
		if (!condition)
		{
			throw new AssertionError(message);
		}
	}

	private static long at(int year, int month, int day, int hour, int minute)
	{
		final Calendar c = Calendar.getInstance(UTC);
		c.clear();
		c.set(year, month - 1, day, hour, minute, 0);
		return c.getTimeInMillis();
	}

	/** This server's Olympiad.ini: a weekly period, the stock hour and lengths. */
	private static OlympiadCalendar.Config weekly()
	{
		return new OlympiadCalendar.Config(18, 0, 21_600_000L, 604_800_000L, 86_400_000L, true, "WEEK", 1, Set.of(1, 2, 3, 4, 5, 6, 7));
	}

	/** The stock defaults: no custom settings, the period ends on the first of the next month. */
	private static OlympiadCalendar.Config monthly()
	{
		return new OlympiadCalendar.Config(18, 0, 21_600_000L, 604_800_000L, 86_400_000L, false, "MONTH", 1, Set.of(1, 2, 3, 4, 5, 6, 7));
	}

	private static final class Log implements OlympiadCalendar.Listener
	{
		final List<String> events = new ArrayList<>();

		@Override
		public void weekly(long at)
		{
			events.add("weekly@" + at);
		}

		@Override
		public void compEnd(long at)
		{
			events.add("compEnd@" + at);
		}

		@Override
		public void periodEnd(long at)
		{
			events.add("periodEnd@" + at);
		}

		@Override
		public void validationEnd(long at)
		{
			events.add("validationEnd@" + at);
		}
	}

	/** Tuesday 6 Jan 2026 10:00, a window set for 18:00 today, the period ending Saturday noon, weekly points on Thursday 10:00. */
	private static OlympiadCalendar tuesday(OlympiadCalendar.Config config)
	{
		return OlympiadCalendar.fromStock(config, UTC, 0, at(2026, 1, 6, 10, 0), 0, at(2026, 1, 10, 12, 0), 0, at(2026, 1, 8, 10, 0), at(2026, 1, 6, 18, 0), at(2026, 1, 6, 18, 0) + (6 * H), false);
	}

	private static void competitionWindow()
	{
		final OlympiadCalendar c = tuesday(weekly());
		final Log log = new Log();
		c.advance(at(2026, 1, 6, 17, 59), log);
		check(!c.open(at(2026, 1, 6, 17, 59)), "nothing is open before the window");
		c.advance(at(2026, 1, 6, 18, 0), log);
		check(c.inComp() && c.open(at(2026, 1, 6, 18, 0)), "the window opens at the stock hour");
		check(c.open(at(2026, 1, 6, 23, 50)), "sign-up is open until the last ten minutes begin (the stock check is < 10 minutes)");
		check(!c.open(at(2026, 1, 6, 23, 50) + 1), "sign-up closes in the last ten minutes");
		c.advance(at(2026, 1, 7, 0, 0), log);
		check(!c.inComp() && log.events.contains("compEnd@" + at(2026, 1, 7, 0, 0)), "the window closes after the stock competition period and the stock saves");
		check(c.compStart() == at(2026, 1, 7, 18, 0), "the next window is the next day's 18:00");
		c.advance(at(2026, 1, 7, 18, 0), log);
		check(c.open(at(2026, 1, 7, 18, 30)), "and it opens");
	}

	private static void competitionDays()
	{
		final OlympiadCalendar.Config saturdays = new OlympiadCalendar.Config(18, 0, 21_600_000L, 604_800_000L, 86_400_000L, true, "WEEK", 1, Set.of(Calendar.SATURDAY));
		final OlympiadCalendar c = OlympiadCalendar.fromStock(saturdays, UTC, 0, at(2026, 1, 6, 10, 0), 0, at(2026, 1, 20, 12, 0), 0, at(2026, 1, 8, 10, 0), at(2026, 1, 5, 18, 0), at(2026, 1, 6, 0, 0), false); // the last window (Monday) is over
		final Log log = new Log();
		c.advance(at(2026, 1, 6, 23, 0), log);
		check(!c.inComp(), "a window on a day that is not a competition day never opens");
		check(c.compStart() == at(2026, 1, 10, 18, 0), "the next window is the next competition day (Saturday 10 Jan), got " + c.compStart());
		c.advance(at(2026, 1, 10, 19, 0), log);
		check(c.open(at(2026, 1, 10, 19, 0)), "the Saturday window opens");
		c.advance(at(2026, 1, 11, 0, 0), log);
		check(c.compStart() == at(2026, 1, 17, 18, 0), "and the next one is the Saturday after, got " + c.compStart());
	}

	private static void periodEnd()
	{
		final OlympiadCalendar c = tuesday(weekly());
		final Log log = new Log();
		c.advance(at(2026, 1, 10, 11, 59), log);
		check(c.period() == 0, "the period runs until its end");
		c.advance(at(2026, 1, 10, 12, 0), log);
		check(c.period() == 1 && log.events.contains("periodEnd@" + at(2026, 1, 10, 12, 0)), "the period ends at the stock stamp and the stock end of period runs");
		check(c.validationEnd() == at(2026, 1, 11, 12, 0), "the validation period lasts OlympiadVPeriod");
		check(!c.open(at(2026, 1, 10, 19, 0)), "no sign-up in the validation period, whatever the window says");
		c.advance(at(2026, 1, 11, 12, 0), log);
		check(c.period() == 0 && log.events.contains("validationEnd@" + at(2026, 1, 11, 12, 0)), "the validation ends and the next cycle starts");
		check(c.olympiadEnd() == at(2026, 1, 17, 12, 0), "a weekly period ends noon on the seventh day (WEEK x1, the last day is for validation), got " + c.olympiadEnd());
		c.advance(at(2026, 1, 11, 18, 0), log);
		check(c.open(at(2026, 1, 11, 18, 30)), "the new cycle's first window is the same evening");
	}

	private static void monthEnd()
	{
		final OlympiadCalendar c = OlympiadCalendar.fromStock(monthly(), UTC, 0, at(2026, 1, 6, 10, 0), 0, at(2026, 2, 1, 12, 0), 0, at(2026, 1, 8, 10, 0), at(2026, 1, 6, 18, 0), at(2026, 1, 7, 0, 0), false);
		final Log log = new Log();
		c.advance(at(2026, 2, 1, 12, 0), log);
		check(c.period() == 1, "the month ends on the first at noon");
		c.advance(at(2026, 2, 2, 12, 0), log);
		check(c.period() == 0 && c.olympiadEnd() == at(2026, 3, 1, 12, 0), "the next month's end is the first of the month after, got " + c.olympiadEnd());
	}

	private static void weeklyPoints()
	{
		final OlympiadCalendar c = tuesday(weekly());
		final Log log = new Log();
		c.advance(at(2026, 1, 8, 9, 59), log);
		check(!log.events.contains("weekly@" + at(2026, 1, 8, 10, 0)), "not before the stamp");
		c.advance(at(2026, 1, 8, 10, 0), log);
		check(log.events.contains("weekly@" + at(2026, 1, 8, 10, 0)), "the first weekly change is at its stamp");
		c.advance(at(2026, 1, 10, 12, 0), log);
		int weekly = 0;
		for (String e : log.events)
		{
			weekly += e.startsWith("weekly") ? 1 : 0;
		}
		check(weekly == 1, "the next weekly change (a week on) does not come, the period ended first: " + log.events);
		c.advance(at(2026, 1, 11, 12, 0), log);
		c.advance(at(2026, 1, 15, 0, 0), log);
		check(log.events.contains("weekly@" + (at(2026, 1, 11, 12, 0) + (7 * DAY / 2))), "a new weekly period's first weekly change is half a week on (WEEK x1): " + log.events);
		c.advance(at(2026, 1, 15, 0, 0) + (10 * DAY), log);
		check(log.events.contains("weekly@" + (at(2026, 1, 11, 12, 0) + (7 * DAY / 2) + (7 * DAY))), "then every OlympiadWPeriod (fixed rate)");
	}

	private static void steppedEqualsJump()
	{
		// 100x runs the calendar in 30 second sim steps, 1x in one go: the events are the same, at the same times.
		final Log jump = new Log();
		final Log stepped = new Log();
		final OlympiadCalendar a = tuesday(weekly());
		final OlympiadCalendar b = tuesday(weekly());
		final long from = at(2026, 1, 6, 10, 0);
		final long to = from + (40 * DAY);
		a.advance(to, jump);
		for (long t = from; t <= to; t += 30_000L)
		{
			b.advance(t, stepped);
		}
		check(jump.events.equals(stepped.events), "stepped and jumped calendars agree: " + jump.events + " vs " + stepped.events);
		check(jump.events.size() > 20, "a long run has many events");
		check((a.period() == b.period()) && (a.olympiadEnd() == b.olympiadEnd()) && (a.compStart() == b.compStart()), "and the same state");
	}

	private static void shiftedStamps()
	{
		final long shift = 3 * DAY;
		final OlympiadCalendar c = OlympiadCalendar.fromStock(weekly(), UTC, shift, at(2026, 1, 6, 10, 0) + shift, 0, at(2026, 1, 10, 12, 0), 0, at(2026, 1, 8, 10, 0), at(2026, 1, 6, 18, 0), at(2026, 1, 7, 0, 0), false);
		check(c.olympiadEnd() == at(2026, 1, 10, 12, 0) + shift, "stamps entering a sim clock that is ahead are moved by the offset");
	}

	private static class Signs implements SevenSignsCalendar.Host
	{
		int period;
		final List<String> events = new ArrayList<>();
		boolean festival;
		long periodStart;

		@Override
		public int changePeriod()
		{
			period = (period + 1) % 4;
			return period;
		}

		@Override
		public boolean check(long start, long now)
		{
			final SevenSignsCalendar.Action action = SevenSignsCalendar.noScheduleAction(period, start, now, festival, 7, 7);
			switch (action)
			{
				case PERIOD_CHANGE:
				{
					changePeriod();
					break;
				}
				case SEAL_VALIDATION:
				{
					while (period != SevenSignsCalendar.PERIOD_SEAL_VALIDATION)
					{
						changePeriod();
					}
					break;
				}
				case NEW_CYCLE:
				{
					do
					{
						changePeriod();
					}
					while (period != SevenSignsCalendar.PERIOD_COMPETITION);
					break;
				}
				default:
				{
					return false;
				}
			}
			events.add(action + "@" + now + "->" + period);
			return true;
		}
	}

	private static void weeklySchedule()
	{
		final Signs host = new Signs();
		host.period = SevenSignsCalendar.PERIOD_SEAL_VALIDATION;
		final long monday = at(2026, 1, 5, 18, 0);
		final SevenSignsCalendar c = SevenSignsCalendar.scheduled(UTC, host.period, monday);
		c.advance(monday - 1, host);
		check(host.period == 3, "validation runs until the Monday 18:00");
		c.advance(monday, host);
		check(host.period == 0 && c.changeAt() == monday + (15 * 60_000L), "the cycle restarts, the quest event initialization lasts 15 minutes");
		c.advance(monday + (15 * 60_000L), host);
		check(host.period == 1 && c.changeAt() == at(2026, 1, 12, 18, 0), "then the competition until the next Monday 18:00, got " + c.changeAt());
		c.advance(at(2026, 1, 12, 18, 0), host);
		check(host.period == 2, "results");
		c.advance(at(2026, 1, 12, 18, 15), host);
		check(host.period == 3 && c.changeAt() == at(2026, 1, 19, 18, 0), "seal validation until the Monday after, got " + c.changeAt());
		check(c.msToChange(3, at(2026, 1, 19, 17, 0), 7, 7) == H, "the time to the next change");
	}

	private static void failedChangeIsNotForcedAgain()
	{
		final Signs host = new Signs()
		{
			@Override
			public int changePeriod()
			{
				super.changePeriod();
				throw new IllegalStateException("stock change failed part-way");
			}
		};
		host.period = SevenSignsCalendar.PERIOD_COMP_RECRUITING;
		final long due = at(2026, 1, 5, 18, 0);
		final SevenSignsCalendar c = SevenSignsCalendar.scheduled(UTC, host.period, due);
		try
		{
			c.advance(due, host);
			check(false, "the failure reaches the caller");
		}
		catch (IllegalStateException expected)
		{
			// the stock change moved the period once
		}
		check(host.period == 1 && c.changeAt() == at(2026, 1, 12, 18, 0), "the next change is already set, so the next tick does not force a second change: " + c.changeAt());
		try
		{
			c.advance(due + 30_000L, host);
		}
		catch (IllegalStateException unexpected)
		{
			check(false, "no second change on the next tick");
		}
		check(host.period == 1, "the period moved once");
		try
		{
			c.advance(at(2026, 1, 12, 18, 0), host); // fails again: the calendar must still know the period moved (competition -> results)
		}
		catch (IllegalStateException expected)
		{
			// as above
		}
		check(host.period == 2 && c.changeAt() == at(2026, 1, 12, 18, 15), "a failed change leaves the calendar's period moved, so the next change is the 15 minute results slot, got " + c.changeAt());
	}

	private static void noScheduleRules()
	{
		final long start = at(2026, 1, 5, 12, 0);
		check(SevenSignsCalendar.noScheduleAction(1, start, start + (7 * DAY) - 1, false, 7, 7) == SevenSignsCalendar.Action.NONE, "the competition runs its days");
		check(SevenSignsCalendar.noScheduleAction(1, start, start + (7 * DAY), false, 7, 7) == SevenSignsCalendar.Action.SEAL_VALIDATION, "then closes");
		check(SevenSignsCalendar.noScheduleAction(1, start, start + (7 * DAY), true, 7, 7) == SevenSignsCalendar.Action.NONE, "never in the middle of a festival run");
		check(SevenSignsCalendar.noScheduleAction(1, start, start + (30 * DAY), false, 0, 7) == SevenSignsCalendar.Action.NONE, "0 days: never by itself");
		check(SevenSignsCalendar.noScheduleAction(3, start, start + (7 * DAY), false, 7, 7) == SevenSignsCalendar.Action.NEW_CYCLE, "the validation period ends in a new cycle");
		check(SevenSignsCalendar.noScheduleAction(0, start, start + (10 * 60_000L), true, 7, 7) == SevenSignsCalendar.Action.PERIOD_CHANGE, "a recruiting period left standing for ten minutes moves on, festival or not");
		check(SevenSignsCalendar.noScheduleAction(2, start, start + (10 * 60_000L) - 1, false, 7, 7) == SevenSignsCalendar.Action.NONE, "not before ten minutes");
		check(SevenSignsCalendar.noScheduleAction(2, start, start + (10 * 60_000L), false, 7, 7) == SevenSignsCalendar.Action.SEAL_VALIDATION, "a results period left standing goes on to validation");
		check(SevenSignsCalendar.msToNoScheduleChange(1, start, start + DAY, 7, 7) == (6 * DAY), "time left of the competition");
		check(SevenSignsCalendar.msToNoScheduleChange(0, start, start + DAY, 7, 7) == Long.MAX_VALUE, "none in a period without a timer");
	}

	private static void noScheduleCycle()
	{
		final Signs host = new Signs();
		host.period = SevenSignsCalendar.PERIOD_COMPETITION;
		final long start = at(2026, 1, 5, 12, 0);
		final SevenSignsCalendar c = SevenSignsCalendar.noSchedule(start, start);
		// 100x: 30 second sim steps for 15 days
		for (long t = start; t <= start + (15 * DAY); t += 30_000L)
		{
			c.advance(t, host);
		}
		check(host.events.size() == 2, "two changes in 15 days: " + host.events);
		check(host.events.get(0).startsWith("SEAL_VALIDATION@") && host.events.get(0).endsWith("->3"), "the competition closes into the seal validation: " + host.events);
		final long closed = Long.parseLong(host.events.get(0).substring(16, host.events.get(0).indexOf("->")));
		check((closed >= (start + (7 * DAY))) && (closed < (start + (7 * DAY) + 60_000L)), "within the stock timer's minute of the 7th day: " + (closed - start));
		check(host.events.get(1).startsWith("NEW_CYCLE@") && host.events.get(1).endsWith("->1"), "the validation ends in a new cycle: " + host.events);
		final long cycle = Long.parseLong(host.events.get(1).substring(10, host.events.get(1).indexOf("->")));
		check((cycle - closed) >= (7 * DAY) && (cycle - closed) < ((7 * DAY) + 60_000L), "the count restarts at each change: " + (cycle - closed));
		check(c.start() == cycle, "the calendar's period start is the change");
	}

	public static void main(String[] args)
	{
		competitionWindow();
		competitionDays();
		periodEnd();
		monthEnd();
		weeklyPoints();
		steppedEqualsJump();
		shiftedStamps();
		weeklySchedule();
		failedChangeIsNotForcedAgain();
		noScheduleRules();
		noScheduleCycle();
		System.out.println("SimCalendarTest: " + checks + " checks passed");
	}
}
