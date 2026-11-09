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

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * How bots deal with crowded hunting areas the way players do. Pure (no game types), so the standalone test lane covers it.
 * <ul>
 * <li>Learned crowding: a bot knows the crowd of an area it has been to or heard about, not the exact live count of every
 * area. What it does not know it expects from the busy-hour memory, or from a neutral prior. The exact count still decides
 * which areas are full (the hard capacity); this only changes what an area is worth to the bot.</li>
 * <li>Share before fighting: a bot that arrives at an area over its share first tries to join a party there (or pair up with
 * a solo), and otherwise takes the shared yield. Disputing the spot is for a PvP-minded bot only, and lives on another branch.</li>
 * <li>Stickiness: a bot stays in the area it hunts for a minimum time, and then leaves only for an alternative that is
 * clearly better after the trip there.</li>
 * <li>Busy-hour memory: a rolling record of how many bots are in each area at each hour of the day.</li>
 * </ul>
 */
public final class CrowdRules
{
	/** A sighting counts for nothing after this long (sim time), and fades linearly until then. */
	public static final long STALE_MS = 60 * 60_000L;
	/** The most areas a bot remembers the crowd of. */
	public static final int MAX_KNOWN = 8;
	/** What a bot expects of an area it knows nothing about: this share of the area's capacity. */
	// shortcut: a guessed half, not measured from the world; upgrade when the busy-hour memory covers most areas (then the prior is rarely used)
	public static final double PRIOR_FILL = 0.5;
	/** The busy-hour memory is read this far ahead of now (about how long a trip takes). */
	// shortcut: a fixed guess instead of the trip's real time; upgrade by passing the choice's travel minutes in
	public static final long ARRIVAL_LEAD_MS = 10 * 60_000L;
	/** The largest crowd the busy-hour memory or an estimate may hold (a corrupt file cannot push a bot's belief past it). */
	public static final double MAX_CROWD = 500.0;
	/** The busy-hour memory is trusted for an hour of the day once it has this many days of samples. */
	public static final int MIN_DAYS = 3;
	/** How far one day's average moves the remembered average of an hour (about a week of memory). */
	public static final double DAY_ALPHA = 1.0 / 7.0;
	/** The first minutes after arriving at an area during which a bot looks for a party instead of taking the shared yield (sim time). */
	public static final long SHARE_WINDOW_MS = 15 * 60_000L;
	/** The time over which a better area pays back its trip, in minutes. */
	public static final double STAY_HORIZON_MIN = 60.0;
	/** A walk covers this many game units a minute (the module's default MoveSpeed of 120 a second). */
	public static final double WALK_UNITS_PER_MIN = 7200.0;
	/** A gatekeeper trip takes about this many minutes. */
	// shortcut: a guess (cast and arrival), the same for every town; upgrade when the gatekeeper's real delay is known (a hop is counted as 2 legs by the chooser, also a guess)
	public static final double GATE_MIN = 1.0;
	private static final long HOUR_MS = 3_600_000L;

	private CrowdRules()
	{
	}

	/**
	 * The module settings.
	 * @param learn whether bots judge areas by the crowd they know instead of the exact live count (CrowdLearning)
	 * @param shareFirst whether a bot that arrives at a crowded area first looks for a party there (CrowdShareFirst)
	 * @param sticky whether a bot keeps its area for a minimum time and leaves only for a clearly better one after the trip (CrowdStickiness)
	 * @param busyHours whether the busy-hour memory feeds the expected crowd (CrowdBusyHours)
	 * @param minStayMs the shortest time a bot keeps an area it hunts (CrowdMinStayMinutes)
	 */
	public record Params(boolean learn, boolean shareFirst, boolean sticky, boolean busyHours, long minStayMs)
	{
		public static Params defaults()
		{
			return new Params(true, true, true, true, 30 * 60_000L);
		}
	}

	/**
	 * How long a bot has hunted its area, for the chooser.
	 * @param stayedMs time since it started there
	 * @param minStayMs the shortest stay before it may leave for a better area
	 */
	public record Stay(long stayedMs, long minStayMs)
	{
	}

	/**
	 * A crowd a bot saw or heard about.
	 * @param count the other bots there
	 * @param at when it was true (sim time); a heard sighting keeps the time of the one who saw it
	 */
	public record Sighting(int count, long at)
	{
	}

	/** What a bot does about a crowd at the area it hunts. */
	public enum Step
	{
		/** The area is not over its share. */
		NONE,
		/** Look for a party there: join one with room, else pair up with a solo (BotParties.form), or invite a real player through the usual path. */
		SEEK_PARTY,
		/** No party to be had: take the free spots and the shared yield. */
		TAKE_SHARED,
		/** No party and the bot is PvP-minded: it would dispute the spot (feat/pvp-spot-disputes, not in this stack). */
		DISPUTE
	}

	/**
	 * @param capacity the area's capacity (0 or less: no limit)
	 * @return what a bot expects of an area it knows nothing about
	 */
	public static int prior(int capacity)
	{
		return (capacity <= 0) ? 0 : (int) Math.round(capacity * PRIOR_FILL);
	}

	/**
	 * @param seen what the bot saw or heard of the area, or null
	 * @param now the time (sim)
	 * @param expected the crowd it expects there without seeing it (busy-hour memory, else the prior)
	 * @return the crowd it believes is there: the sighting, fading into the expectation as it gets old
	 */
	public static int estimate(Sighting seen, long now, double expected)
	{
		final double wanted = Double.isFinite(expected) ? Math.max(0.0, Math.min(MAX_CROWD, expected)) : 0.0;
		if (seen == null)
		{
			return (int) Math.round(wanted);
		}
		final double fresh = Math.max(0.0, 1.0 - (Math.max(0L, now - seen.at()) / (double) STALE_MS));
		return (int) Math.max(0L, Math.min((long) MAX_CROWD, Math.round((fresh * Math.max(0, seen.count())) + ((1.0 - fresh) * wanted))));
	}

	/**
	 * @param others the other bots in the area, the bot itself not counted
	 * @param capacity the area's capacity (0 or less: no limit)
	 * @return whether the area is at its share: with the bot it holds as many as it takes. The chooser stops sending bots in at the capacity, so
	 *         others never reaches it, and the bot that takes the last place is the one that must share
	 */
	public static boolean overShare(int others, int capacity)
	{
		return (capacity > 0) && ((others + 1) >= capacity);
	}

	/**
	 * What a hunting bot does about the crowd of its area, as the manager decides it once a tick.
	 * @param params the settings
	 * @param headCount the bots in the area, this one counted (the occupancy)
	 * @param capacity the area's capacity
	 * @param inParty whether it is in a party
	 * @param huntedMs how long it has hunted the area (from the time it began hunting there)
	 * @param pvpMinded whether it settles spots by force
	 * @return the step
	 */
	public static Step stepFor(Params params, int headCount, int capacity, boolean inParty, long huntedMs, boolean pvpMinded)
	{
		return shareStep(overShare(Math.max(0, headCount - 1), capacity), inParty, huntedMs, pvpMinded, params.shareFirst());
	}

	/**
	 * @param busyHours the CrowdBusyHours setting
	 * @param speed the sim speed (LivingClock.speed())
	 * @return whether the busy-hour memory is read and written: above speed 1 the sim's days no longer follow the wall clock
	 */
	public static boolean useBusyHours(boolean busyHours, int speed)
	{
		return busyHours && (speed == 1);
	}

	/**
	 * What a bot does at an area, in order: a party first, then the shared yield, and a dispute only for a PvP-minded bot.
	 * @param overShare whether the area is over its share
	 * @param inParty whether the bot is in a party already
	 * @param stayedMs how long it has been there
	 * @param pvpMinded whether it settles spots by force
	 * @param shareFirst the CrowdShareFirst setting (off: the bot never looks for a party because of a crowd)
	 * @return the step
	 */
	public static Step shareStep(boolean overShare, boolean inParty, long stayedMs, boolean pvpMinded, boolean shareFirst)
	{
		if (!overShare || inParty)
		{
			return Step.NONE;
		}
		if (shareFirst && (stayedMs < SHARE_WINDOW_MS))
		{
			return Step.SEEK_PARTY;
		}
		return pvpMinded ? Step.DISPUTE : Step.TAKE_SHARED;
	}

	/**
	 * @param worth what an area is worth
	 * @param travelMin the trip there, in minutes
	 * @return its worth after the trip: the trip eats its share of {@link #STAY_HORIZON_MIN}
	 */
	public static double afterTravel(double worth, double travelMin)
	{
		return worth * Math.max(0.0, 1.0 - (travelMin / STAY_HORIZON_MIN));
	}

	/**
	 * @param walk whether the trip is on foot
	 * @param hops gatekeeper legs (1 direct, 2 through another town)
	 * @param distance the straight-line distance, for a walk
	 * @return the trip in minutes
	 */
	public static double travelMinutes(boolean walk, int hops, double distance)
	{
		return walk ? (distance / WALK_UNITS_PER_MIN) : (GATE_MIN * Math.max(1, hops));
	}

	/**
	 * Whether a bot leaves the area it hunts for the best other one.
	 * @param here what its area is worth
	 * @param bestAfterTravel what the best other area is worth after the trip
	 * @param share the share of the best one under which it leaves (the worth of its area must be clearly below)
	 * @param stay how long it has hunted here, or null for the old rule (no minimum stay)
	 * @return whether it leaves
	 */
	public static boolean leaves(double here, double bestAfterTravel, double share, Stay stay)
	{
		// shortcut: up to CrowdMinStayMinutes in a dry or full-but-not-overfull area, hard exits still apply (the callers keep the death warning, the overfull limit, a losing zone and an outgrown zone ahead of this)
		if ((stay != null) && (stay.stayedMs() < stay.minStayMs()))
		{
			return false;
		}
		return (bestAfterTravel > 0.0) && (here < (bestAfterTravel * share));
	}

	/**
	 * @param wallMs a wall-clock time
	 * @param zone the time zone
	 * @return its hour of the day, 0 to 23
	 */
	public static int hourOf(long wallMs, ZoneId zone)
	{
		return Instant.ofEpochMilli(wallMs).atZone(zone).getHour();
	}

	/** What one bot knows, and since when it hunts where it is. */
	private static final class Known
	{
		final Map<String, Sighting> seen = new HashMap<>();
		String zone;
		long since;
		boolean invited; // it already asked someone to group for this arrival
	}

	/** One area's busy-hour record: the average crowd of each hour of the day, and the hour being collected now. */
	private static final class Busy
	{
		final double[] average = new double[24];
		final int[] days = new int[24];
		long slot = Long.MIN_VALUE;
		double sum;
		int samples;
	}

	/**
	 * What the bots know about crowds, and the busy-hour record of each area. Kept in memory in a map keyed by bot id, not on the
	 * bot row: a sighting is worth an hour at most, so there is nothing to save, and a restart simply leaves each bot with the prior
	 * until it has seen the areas again. The busy hours are the part worth keeping: {@link #encode} / {@link #decode} save them.
	 */
	public static final class Memory
	{
		private final Map<Long, Known> _known = new ConcurrentHashMap<>();
		private final Map<String, Busy> _busy = new ConcurrentHashMap<>();
		private final ZoneId _zone;

		public Memory(ZoneId zone)
		{
			_zone = zone;
		}

		/** Notes that the bot hunts this zone, so {@link #stayed} counts from the time it began. Call it only while it hunts. */
		public void arrive(long botId, String zone, long now)
		{
			final Known known = _known.computeIfAbsent(botId, id -> new Known());
			synchronized (known)
			{
				if (!zone.equals(known.zone))
				{
					known.zone = zone;
					known.since = now;
					known.invited = false;
				}
			}
		}

		/** The bot stopped hunting (a trip, a town visit): coming back to the same zone starts its stay and its share window again. */
		public void leave(long botId)
		{
			final Known known = _known.get(botId);
			if (known != null)
			{
				synchronized (known)
				{
					known.zone = null;
				}
			}
		}

		/** @return true once per arrival: the bot may ask someone to group for this crowd (a live bot's whisper to a real player) */
		public boolean claimInvite(long botId)
		{
			final Known known = _known.get(botId);
			if (known == null)
			{
				return false;
			}
			synchronized (known)
			{
				if (known.invited || (known.zone == null))
				{
					return false;
				}
				known.invited = true;
				return true;
			}
		}

		/** Forgets every bot that is not in the set (it left the world or was deleted). */
		public void retain(java.util.Set<Long> botIds)
		{
			_known.keySet().retainAll(botIds);
		}

		/** @return how long the bot has hunted this zone, 0 when it has not been noted there */
		public long stayed(long botId, String zone, long now)
		{
			final Known known = _known.get(botId);
			if (known == null)
			{
				return 0L;
			}
			synchronized (known)
			{
				return zone.equals(known.zone) ? Math.max(0L, now - known.since) : 0L;
			}
		}

		/** The bot sees the crowd of the area it is in. */
		public void see(long botId, String zone, int others, long now)
		{
			put(_known.computeIfAbsent(botId, id -> new Known()), zone, new Sighting(Math.max(0, others), now));
		}

		/** @return what the bot knows of the zone, or null */
		public Sighting known(long botId, String zone)
		{
			final Known known = _known.get(botId);
			if (known == null)
			{
				return null;
			}
			synchronized (known)
			{
				return known.seen.get(zone);
			}
		}

		/** Bots that hunt together (a party, a clan, one area) tell each other what they know: each takes the freshest sighting of every area. */
		public void share(Collection<Long> botIds)
		{
			if (botIds.size() < 2)
			{
				return;
			}
			final Map<String, Sighting> freshest = new HashMap<>();
			final List<Known> group = new ArrayList<>();
			for (long id : botIds)
			{
				final Known known = _known.get(id);
				if (known == null)
				{
					continue;
				}
				group.add(known);
				synchronized (known)
				{
					known.seen.forEach((zone, sighting) -> freshest.merge(zone, sighting, (a, b) -> (a.at() >= b.at()) ? a : b));
				}
			}
			for (Known known : group)
			{
				freshest.forEach((zone, sighting) -> put(known, zone, sighting));
			}
		}

		private static void put(Known known, String zone, Sighting sighting)
		{
			synchronized (known)
			{
				final Sighting old = known.seen.get(zone);
				if ((old != null) && (old.at() >= sighting.at()))
				{
					return;
				}
				known.seen.put(zone, sighting);
				while (known.seen.size() > MAX_KNOWN)
				{
					String oldest = null;
					for (Map.Entry<String, Sighting> entry : known.seen.entrySet())
					{
						if ((oldest == null) || (entry.getValue().at() < known.seen.get(oldest).at()))
						{
							oldest = entry.getKey();
						}
					}
					known.seen.remove(oldest);
				}
			}
		}

		/** Adds one count of an area to the hour being collected (wall clock). A finished hour folds into the day average of its hour of the day. */
		public void sample(String zone, int count, long wallMs)
		{
			final Busy busy = _busy.computeIfAbsent(zone, z -> new Busy());
			final long slot = Math.floorDiv(wallMs, HOUR_MS);
			synchronized (busy)
			{
				if (slot != busy.slot)
				{
					if (busy.samples > 0)
					{
						final int hour = hourOf(busy.slot * HOUR_MS, _zone);
						final double mean = busy.sum / busy.samples;
						busy.average[hour] = (busy.days[hour] == 0) ? mean : (busy.average[hour] + ((mean - busy.average[hour]) * DAY_ALPHA));
						busy.days[hour]++;
					}
					busy.slot = slot;
					busy.sum = 0.0;
					busy.samples = 0;
				}
				busy.sum += count;
				busy.samples++;
			}
		}

		/** @return the hour of the day to read the busy hours at for a bot that arrives soon, or -1 when they are not used (off, or the sim runs faster than the wall clock) */
		public int hourAt(long wallMs, boolean useBusyHours)
		{
			return useBusyHours ? hourOf(wallMs + ARRIVAL_LEAD_MS, _zone) : -1;
		}

		/** @return the usual crowd of the zone at this hour of the day (wall clock), or NaN before {@link #MIN_DAYS} days of samples */
		public double busyAt(String zone, long wallMs)
		{
			return busyAtHour(zone, hourOf(wallMs, _zone));
		}

		/** @return as {@link #busyAt} for an hour of the day; NaN for an hour out of range (-1: not used) */
		public double busyAtHour(String zone, int hour)
		{
			final Busy busy = _busy.get(zone);
			if ((busy == null) || (hour < 0) || (hour > 23))
			{
				return Double.NaN;
			}
			synchronized (busy)
			{
				return (busy.days[hour] >= MIN_DAYS) ? busy.average[hour] : Double.NaN;
			}
		}

		/**
		 * @param botId the bot
		 * @param zone the area
		 * @param capacity the area's capacity
		 * @param now the sim time
		 * @param hour the hour of the day to read the busy hours at ({@link #hourAt}), -1 for the prior only
		 * @return the crowd the bot believes is in the area
		 */
		public int estimate(long botId, String zone, int capacity, long now, int hour)
		{
			final double busy = busyAtHour(zone, hour);
			return CrowdRules.estimate(known(botId, zone), now, Double.isNaN(busy) ? prior(capacity) : busy);
		}

		/**
		 * What a bot believes of an area, the same measure for the area it hunts and every other: its own sighting, faded into the expectation.
		 * It falls back to the exact count only for its own area when it has not seen it yet.
		 * @param here whether the bot hunts this area now
		 * @param exact the exact count of the other bots there
		 */
		public int believed(long botId, String zone, boolean here, int exact, int capacity, long now, int hour)
		{
			if (here && (known(botId, zone) == null))
			{
				return Math.max(0, exact);
			}
			return estimate(botId, zone, capacity, now, hour);
		}

		/** @return the busy hours as lines "zone, hour, average, days" for the days that have samples */
		public String encode()
		{
			final StringBuilder out = new StringBuilder();
			_busy.forEach((zone, busy) ->
			{
				synchronized (busy)
				{
					for (int hour = 0; hour < 24; hour++)
					{
						if (busy.days[hour] > 0)
						{
							out.append(zone).append('\t').append(hour).append('\t').append(busy.average[hour]).append('\t').append(busy.days[hour]).append('\n');
						}
					}
				}
			});
			return out.toString();
		}

		/** @return how many hour records it read; a malformed line is skipped */
		public int decode(String text)
		{
			int read = 0;
			for (String line : text.split("\n"))
			{
				final String[] part = line.strip().split("\t");
				if (part.length != 4)
				{
					continue;
				}
				try
				{
					final int hour = Integer.parseInt(part[1]);
					final double average = Double.parseDouble(part[2]);
					final int days = Integer.parseInt(part[3]);
					if ((hour < 0) || (hour > 23) || (days <= 0) || !Double.isFinite(average) || (average < 0.0))
					{
						continue;
					}
					final Busy busy = _busy.computeIfAbsent(part[0], z -> new Busy());
					synchronized (busy)
					{
						busy.average[hour] = Math.min(MAX_CROWD, average);
						busy.days[hour] = Math.min(days, 100_000);
					}
					read++;
				}
				catch (NumberFormatException e)
				{
					// skipped
				}
			}
			return read;
		}

		/** Forgets everything (a world reset). */
		public void clear()
		{
			_known.clear();
			_busy.clear();
		}
	}
}
