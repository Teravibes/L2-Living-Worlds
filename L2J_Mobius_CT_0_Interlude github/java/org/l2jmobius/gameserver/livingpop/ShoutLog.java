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
 * What a living bot last shouted about, so it never shouts the same thing twice and keeps its cooldowns across restarts.
 * Saved with the bot ({@code stats_json}, key {@code shouts}). The level and class it last told the world about start at its
 * level and class the first time the shout director sees it, so a server that turns shouts on does not hear every bot's old
 * level ups at once. A raid kill waits here until it is shouted or grows stale. Times are real clock milliseconds. Thread safe.
 */
public final class ShoutLog
{
	private int _level; // the level it last told the world (0: not seen yet)
	private int _classId = -1; // the class it last told the world (-1: not seen yet)
	private long _lastAt; // its last shout of any kind
	private long _lfpAt; // its last looking-for-party shout
	private long _recruitAt; // its last clan recruiting shout
	private int _raidBoss; // a raid boss its party killed, waiting to be shouted (0: none)
	private long _raidAt; // when that boss died
	private long _chatAt; // its last free chat shout (FPC-415); kept apart so chat never holds back an event shout
	private long _tradeAt; // its last WTS/WTB ad in trade chat (FPC-634)
	private java.util.List<LivingTrade.Promise> _deals = new java.util.ArrayList<>(); // what it offered in trade chat (FPC-634), saved so a restart keeps it

	/** @return whether the director has seen the bot yet (its level and class are known) */
	public synchronized boolean isSeen()
	{
		return (_level > 0) && (_classId >= 0);
	}

	/**
	 * Takes the bot's level and class as already told, without a shout.
	 * @param level its level now
	 * @param classId its class now
	 */
	public synchronized void see(int level, int classId)
	{
		_level = Math.max(1, level);
		_classId = Math.max(0, classId);
	}

	/** @return the level it last told the world (0: not seen yet) */
	public synchronized int level()
	{
		return _level;
	}

	/** @return the class it last told the world (-1: not seen yet) */
	public synchronized int classId()
	{
		return _classId;
	}

	/** @param level the level it has now told the world (or passed without a shout) */
	public synchronized void setLevel(int level)
	{
		_level = Math.max(1, level);
	}

	/** @param classId the class it has now told the world (or changed to without a shout) */
	public synchronized void setClassId(int classId)
	{
		_classId = Math.max(0, classId);
	}

	/** @return when it last shouted anything (0: never) */
	public synchronized long lastAt()
	{
		return _lastAt;
	}

	/** @return when it last shouted that it looks for a party (0: never) */
	public synchronized long lfpAt()
	{
		return _lfpAt;
	}

	/** @return when it last shouted for its clan (0: never) */
	public synchronized long recruitAt()
	{
		return _recruitAt;
	}

	/** @return the raid boss waiting to be shouted (0: none) */
	/** @return its last free chat shout (FPC-415) */
	public synchronized long chatAt()
	{
		return _chatAt;
	}

	/** @param at when it said a free chat line in shout (FPC-415) */
	public synchronized void chatted(long at)
	{
		_chatAt = at;
	}

	/** @return its last WTS/WTB ad in trade chat (FPC-634) */
	public synchronized long tradeAt()
	{
		return _tradeAt;
	}

	/** @param at when it posted a WTS/WTB ad in trade chat */
	public synchronized void traded(long at)
	{
		_tradeAt = at;
	}

	/**
	 * @param now the wall clock
	 * @return the trade deals it has open (FPC-634)
	 */
	public synchronized java.util.List<LivingTrade.Promise> deals(long now)
	{
		_deals = LivingTrade.live(_deals, now);
		return new java.util.ArrayList<>(_deals);
	}

	/**
	 * @param deal a deal it offers now (an older one for the same player and item gives way)
	 * @param now the wall clock
	 */
	public synchronized void offer(LivingTrade.Promise deal, long now)
	{
		_deals = LivingTrade.add(_deals, deal, now);
	}

	/**
	 * Drops a player's deal for an item (taken, called off, or sold out).
	 * @param player the player (or {@link LivingTrade#ANYONE} for the open ad)
	 * @param itemId the item, or 0 for all of that player's deals
	 */
	public synchronized void drop(String player, int itemId)
	{
		_deals.removeIf(deal -> deal.player().equalsIgnoreCase(player) && ((itemId == 0) || (deal.itemId() == itemId)));
	}

	public synchronized int raidBoss()
	{
		return _raidBoss;
	}

	/** @return when that raid boss died */
	public synchronized long raidAt()
	{
		return _raidAt;
	}

	/**
	 * Notes a raid boss its party killed, to shout about.
	 * @param npcId the boss
	 * @param at when it died
	 */
	public synchronized void raidKilled(int npcId, long at)
	{
		_raidBoss = Math.max(0, npcId);
		_raidAt = at;
	}

	/** Forgets the raid boss waiting to be shouted. */
	public synchronized void clearRaid()
	{
		_raidBoss = 0;
		_raidAt = 0L;
	}

	/**
	 * Records a shout.
	 * @param kind what it was about
	 * @param at when
	 */
	public synchronized void shouted(LivingShouts.Kind kind, long at)
	{
		_lastAt = at;
		switch (kind)
		{
			case RAID:
				clearRaid();
				break;
			case LFP:
				_lfpAt = at;
				break;
			case RECRUIT:
				_recruitAt = at;
				break;
			default:
				break;
		}
	}

	/** @return the {@code shouts} object as stored */
	public synchronized String toJson()
	{
		return "{\"level\":" + _level + ",\"class\":" + _classId + ",\"at\":" + _lastAt + ",\"lfp\":" + _lfpAt + ",\"recruit\":" + _recruitAt + ((_chatAt > 0L) ? (",\"chat\":" + _chatAt) : "") + ((_tradeAt > 0L) ? (",\"trade\":" + _tradeAt) : "") + (_deals.isEmpty() ? "" : (",\"deals\":" + LivingTrade.toJson(_deals))) + ((_raidBoss > 0) ? (",\"raid\":" + _raidBoss + ",\"raidAt\":" + _raidAt) : "") + "}";
	}

	/**
	 * Replaces the state with the stored one. Missing or unreadable values start empty.
	 * @param value the stored {@code shouts} object
	 */
	public synchronized void loadJson(Object value)
	{
		_level = 0;
		_classId = -1;
		_lastAt = 0L;
		_lfpAt = 0L;
		_recruitAt = 0L;
		_chatAt = 0L;
		_tradeAt = 0L;
		_deals = new java.util.ArrayList<>();
		clearRaid();
		if (!(value instanceof Map<?, ?> map))
		{
			return;
		}
		if ((map.get("level") instanceof Number level) && (map.get("class") instanceof Number classId) && (level.intValue() > 0) && (classId.intValue() >= 0))
		{
			_level = level.intValue();
			_classId = classId.intValue();
		}
		_lastAt = time(map.get("at"));
		_lfpAt = time(map.get("lfp"));
		_recruitAt = time(map.get("recruit"));
		_chatAt = time(map.get("chat"));
		_tradeAt = time(map.get("trade"));
		_deals = LivingTrade.fromJson(map.get("deals"));
		if ((map.get("raid") instanceof Number raid) && (raid.intValue() > 0))
		{
			_raidBoss = raid.intValue();
			_raidAt = time(map.get("raidAt"));
		}
	}

	private static long time(Object value)
	{
		return (value instanceof Number number) ? Math.max(0L, number.longValue()) : 0L;
	}
}
