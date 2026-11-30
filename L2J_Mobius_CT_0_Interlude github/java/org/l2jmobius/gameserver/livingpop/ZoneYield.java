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

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What the bots have lately got out of each hunting zone, shared by all of them (FPC-546). Every cold hunting span adds its
 * hunting minutes and its kills to the zone's record; older records fade by half every {@link Params#halfLifeMs()}. A zone with
 * enough hunting behind it ({@link Params#evidenceMinutes()}) and fewer kills a minute than {@link Params#minKillsPerMinute()}
 * counts as dry: the zone chooser does not send bots there, the way players hear that a spot is empty and stop going. The zone
 * stays in the catalog: once nobody hunts there its record fades below the evidence, a bot tries it again, and good hunting
 * there opens it for everyone. A bot's own give-up (FPC-438) still makes it leave a zone it finds nothing in.
 */
public final class ZoneYield
{
	/** The most hunting minutes a zone's record holds, as a multiple of the evidence: a long-dry zone reopens within about two half-lives of nobody trying it. */
	public static final double MAX_EVIDENCE_FACTOR = 4.0;

	/**
	 * The module settings.
	 * @param enabled whether the shared record steers the zone chooser (ZoneYieldLearning); it is kept either way
	 * @param minKillsPerMinute the kills a minute of hunting under which a zone counts as dry (ZoneYieldMinKillsPerMinute)
	 * @param evidenceMinutes the hunting minutes a zone's record needs before it can count as dry (ZoneYieldEvidenceMinutes)
	 * @param halfLifeMs how fast old hunting fades (ZoneYieldHalfLifeHours, sim time)
	 */
	public record Params(boolean enabled, double minKillsPerMinute, double evidenceMinutes, long halfLifeMs)
	{
		public static Params defaults()
		{
			return new Params(true, 0.35, 60.0, 3L * 3_600_000L);
		}
	}

	private static final class Entry
	{
		double minutes;
		double kills;
		long at;
	}

	private final Map<String, Entry> _zones = new ConcurrentHashMap<>();
	private volatile Params _params = Params.defaults();

	public void setParams(Params params)
	{
		_params = (params == null) ? Params.defaults() : params;
	}

	public Params params()
	{
		return _params;
	}

	/** Fades a record to {@code now}; a clock that went back (a restart on another clock) is taken as no time passed. */
	private void fade(Entry entry, long now)
	{
		final long half = Math.max(60_000L, _params.halfLifeMs());
		if (now > entry.at)
		{
			final double factor = Math.pow(0.5, (double) (now - entry.at) / half);
			entry.minutes *= factor;
			entry.kills *= factor;
		}
		entry.at = now;
	}

	/**
	 * Adds a hunting span to its zone's record.
	 * @param zone the zone's name
	 * @param kills the span's kills
	 * @param huntedMs the span's hunting time
	 * @param now the sim time
	 */
	public void record(String zone, double kills, long huntedMs, long now)
	{
		if ((zone == null) || (huntedMs <= 0L) || !Double.isFinite(kills) || (kills < 0.0))
		{
			return;
		}
		final Entry entry = _zones.computeIfAbsent(zone, z -> new Entry());
		synchronized (entry)
		{
			fade(entry, now);
			entry.minutes += huntedMs / 60_000.0;
			entry.kills += kills;
			final double cap = Math.max(1.0, _params.evidenceMinutes() * MAX_EVIDENCE_FACTOR);
			if (entry.minutes > cap)
			{
				// Keeps the rate and drops the oldest weight, so the record never outweighs a few hours of fresh hunting.
				entry.kills *= cap / entry.minutes;
				entry.minutes = cap;
			}
		}
	}

	/** @return the zone's kills a minute of hunting lately, or NaN when its record holds less than the evidence */
	public double killsPerMinute(String zone, long now)
	{
		final Entry entry = (zone == null) ? null : _zones.get(zone);
		if (entry == null)
		{
			return Double.NaN;
		}
		synchronized (entry)
		{
			fade(entry, now);
			return (entry.minutes < _params.evidenceMinutes()) ? Double.NaN : (entry.kills / entry.minutes);
		}
	}

	/** @return the zone's hunting minutes on record (faded to {@code now}) */
	public double minutes(String zone, long now)
	{
		final Entry entry = (zone == null) ? null : _zones.get(zone);
		if (entry == null)
		{
			return 0.0;
		}
		synchronized (entry)
		{
			fade(entry, now);
			return entry.minutes;
		}
	}

	/** @return whether the bots lately found too little to fight in the zone for it to be worth going to; always false when the learning is off */
	public boolean dry(String zone, long now)
	{
		if (!_params.enabled())
		{
			return false;
		}
		final double rate = killsPerMinute(zone, now);
		return !Double.isNaN(rate) && (rate < _params.minKillsPerMinute());
	}

	/** @return the records as text, one zone a line: name, minutes, kills, time */
	public String encode()
	{
		final StringBuilder out = new StringBuilder();
		_zones.forEach((zone, entry) ->
		{
			synchronized (entry)
			{
				if (entry.minutes >= 0.01)
				{
					out.append(zone).append('\t').append(String.format(Locale.ROOT, "%.3f", entry.minutes)).append('\t').append(String.format(Locale.ROOT, "%.3f", entry.kills)).append('\t').append(entry.at).append('\n');
				}
			}
		});
		return out.toString();
	}

	/** @return how many zone records it read; a malformed line is skipped */
	public int decode(String text)
	{
		int read = 0;
		for (String line : text.split("\n"))
		{
			final String[] part = line.strip().split("\t");
			if ((part.length != 4) || part[0].isEmpty())
			{
				continue;
			}
			try
			{
				final double minutes = Double.parseDouble(part[1]);
				final double kills = Double.parseDouble(part[2]);
				final long at = Long.parseLong(part[3]);
				if (!Double.isFinite(minutes) || !Double.isFinite(kills) || (minutes < 0.0) || (kills < 0.0))
				{
					continue;
				}
				final Entry entry = _zones.computeIfAbsent(part[0], z -> new Entry());
				synchronized (entry)
				{
					entry.minutes = minutes;
					entry.kills = kills;
					entry.at = at;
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

	/** Forgets every record (tests). */
	public void clear()
	{
		_zones.clear();
	}
}
