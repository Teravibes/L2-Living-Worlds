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

import java.util.Map;

/**
 * A living bot's life in clans (Phase 2): when it joined its clan, the clan it last left and when, and how it feels about its
 * clan. Saved with the bot ({@code stats_json}) so a restart keeps its rejoin wait and its time in the clan. Thread safe.
 */
public final class ClanLife
{
	private long _joinedAt; // when it joined its current clan, 0 when unknown or in none
	private int _leftClan; // the clan it last left, 0 for none
	private long _leftAt;
	private int _mood = -1; // unhappiness 0 to 100, -1 before the first pass has judged it
	private String _why; // the main reason it is unhappy, null when content

	public synchronized long joinedAt()
	{
		return _joinedAt;
	}

	/** @param at when it joined its clan (0 when it is in none) */
	public synchronized void joined(long at)
	{
		_joinedAt = at;
		_mood = -1;
		_why = null;
	}

	/**
	 * It left a clan.
	 * @param clanId the clan
	 * @param at when
	 */
	public synchronized void left(int clanId, long at)
	{
		_leftClan = clanId;
		_leftAt = at;
		_joinedAt = 0L;
		_mood = -1;
		_why = null;
	}

	/**
	 * @param clanId a clan
	 * @param now the time
	 * @param waitMs how long a bot stays away from the clan it left
	 * @return whether it still stays away from that clan
	 */
	public synchronized boolean staysAway(int clanId, long now, long waitMs)
	{
		return (clanId != 0) && (clanId == _leftClan) && (now < (_leftAt + waitMs));
	}

	public synchronized int leftClan()
	{
		return _leftClan;
	}

	public synchronized long leftAt()
	{
		return _leftAt;
	}

	/**
	 * @param unhappiness 0 to 1
	 * @param why the main reason, null when content
	 */
	public synchronized void mood(double unhappiness, String why)
	{
		_mood = (int) Math.round(Math.max(0.0, Math.min(1.0, unhappiness)) * 100.0);
		_why = why;
	}

	/** @return unhappiness 0 to 100, -1 when not judged yet */
	public synchronized int mood()
	{
		return _mood;
	}

	public synchronized String why()
	{
		return _why;
	}

	/** @return whether there is nothing worth saving */
	public synchronized boolean isEmpty()
	{
		return (_joinedAt == 0L) && (_leftClan == 0) && (_mood < 0);
	}

	public synchronized void clear()
	{
		_joinedAt = 0L;
		_leftClan = 0;
		_leftAt = 0L;
		_mood = -1;
		_why = null;
	}

	/** @return the {@code clan} object as stored */
	public synchronized String toJson()
	{
		final StringBuilder sb = new StringBuilder("{");
		sb.append("\"joined\":").append(_joinedAt);
		if (_leftClan != 0)
		{
			sb.append(",\"left\":").append(_leftClan).append(",\"leftAt\":").append(_leftAt);
		}
		if (_mood >= 0)
		{
			sb.append(",\"mood\":").append(_mood);
			if (_why != null)
			{
				sb.append(",\"why\":\"").append(_why.replace("\\", "").replace("\"", "")).append('"');
			}
		}
		return sb.append('}').toString();
	}

	/**
	 * Replaces the state with the stored one; anything unreadable is left empty.
	 * @param value the stored {@code clan} object
	 */
	public synchronized void loadJson(Object value)
	{
		clear();
		if (!(value instanceof Map<?, ?> map))
		{
			return;
		}
		if (map.get("joined") instanceof Number joined)
		{
			_joinedAt = Math.max(0L, joined.longValue());
		}
		if ((map.get("left") instanceof Number left) && (map.get("leftAt") instanceof Number leftAt))
		{
			_leftClan = left.intValue();
			_leftAt = leftAt.longValue();
		}
		if (map.get("mood") instanceof Number mood)
		{
			_mood = Math.max(0, Math.min(100, mood.intValue()));
			_why = (map.get("why") instanceof String why) ? why : null;
		}
	}
}
