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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Who a living bot has partied with: for each partner bot, how many times they were in a party together and when they last were.
 * Saved with the bot ({@code stats_json}) and kept small: past {@link #MAX_PARTNERS} the partner with the fewest runs together (the
 * longest ago on a tie) is forgotten. The clan phases that follow read it (leaders, joining). Thread safe.
 */
public final class PartyHistory
{
	/** The most partners a bot remembers. MANUAL value, adjust freely. */
	public static final int MAX_PARTNERS = 20;

	/**
	 * One partner.
	 * @param botId the partner's row id
	 * @param runs how many times they were in a party together
	 * @param lastAt when they last joined one together (ms)
	 */
	public record Partner(long botId, int runs, long lastAt)
	{
	}

	private final Map<Long, Partner> _partners = new HashMap<>();

	/**
	 * Counts one more party run with a partner.
	 * @param botId the partner's row id
	 * @param now the time
	 */
	public synchronized void record(long botId, long now)
	{
		final Partner was = _partners.get(botId);
		_partners.put(botId, new Partner(botId, (was == null) ? 1 : (was.runs() + 1), now));
		while (_partners.size() > MAX_PARTNERS)
		{
			final Partner least = _partners.values().stream().min(Comparator.comparingInt(Partner::runs).thenComparingLong(Partner::lastAt).thenComparingLong(Partner::botId)).orElseThrow();
			_partners.remove(least.botId());
		}
	}

	/**
	 * @param botId a partner's row id
	 * @return how many times the bot partied with it (0 for never)
	 */
	public synchronized int runsWith(long botId)
	{
		final Partner partner = _partners.get(botId);
		return (partner == null) ? 0 : partner.runs();
	}

	/** @return the partners, most runs together first (then the most recent) */
	public synchronized List<Partner> partners()
	{
		final List<Partner> list = new ArrayList<>(_partners.values());
		list.sort(Comparator.comparingInt(Partner::runs).reversed().thenComparing(Comparator.comparingLong(Partner::lastAt).reversed()).thenComparingLong(Partner::botId));
		return list;
	}

	/** @return whether it remembers nobody */
	public synchronized boolean isEmpty()
	{
		return _partners.isEmpty();
	}

	/** Forgets everyone. */
	public synchronized void clear()
	{
		_partners.clear();
	}

	/** @return the {@code partners} array as stored ({@code [[id,runs,lastAt],...]}) */
	public synchronized String toJson()
	{
		final StringBuilder sb = new StringBuilder("[");
		for (Partner partner : partners())
		{
			if (sb.length() > 1)
			{
				sb.append(',');
			}
			sb.append('[').append(partner.botId()).append(',').append(partner.runs()).append(',').append(partner.lastAt()).append(']');
		}
		return sb.append(']').toString();
	}

	/**
	 * Replaces the partners with the stored ones. Unreadable entries are skipped.
	 * @param value the stored {@code partners} array
	 */
	public synchronized void loadJson(Object value)
	{
		_partners.clear();
		if (!(value instanceof List<?> list))
		{
			return;
		}
		for (Object entry : list)
		{
			if ((entry instanceof List<?> row) && (row.size() >= 3) && (row.get(0) instanceof Number id) && (row.get(1) instanceof Number runs) && (row.get(2) instanceof Number at) && (runs.intValue() > 0))
			{
				_partners.put(id.longValue(), new Partner(id.longValue(), runs.intValue(), at.longValue()));
			}
		}
		while (_partners.size() > MAX_PARTNERS)
		{
			final Partner least = _partners.values().stream().min(Comparator.comparingInt(Partner::runs).thenComparingLong(Partner::lastAt).thenComparingLong(Partner::botId)).orElseThrow();
			_partners.remove(least.botId());
		}
	}
}
