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
import java.util.List;

/**
 * Who killed a bot and what it does about it (revenge, calls for help, corpse camping). One list per bot, kept on its
 * {@link ColdBot} row (saved in {@code stats_json}), so it is the same whether the bot is cold or hot and survives
 * the handoff both ways and a restart. All stamps are wall clock ({@code System.currentTimeMillis()}), never the
 * sim clock, because a grudge is about real hours a player can see. Pure: no game classes, so the rules are unit tested.
 * <p>
 * The rules are static; the module.ini switches are {@link Settings}.
 */
public final class Revenge
{
	/**
	 * The switches (module.ini).
	 * @param revenge whether a bot remembers who killed it and goes after them
	 * @param callForHelp whether a bot losing a fight shouts for its clan or party
	 * @param corpseCamping whether a bot may wait where a bot that keeps coming back will return, and whether such a bot gives up the zone (off by default)
	 * @param ttlMs how long a killer is remembered after the last time they killed the bot
	 * @param campMs the longest a camper waits
	 * @param campAfterKills the camper's kills of one bot before it camps
	 * @param giveUpDeaths the deaths to one killer after which the victim leaves the zone
	 * @param helpRadius how far a call for help carries, in game units
	 * @param helpers the most cold clanmates one cold fight pulls in per side
	 */
	public record Settings(boolean revenge, boolean callForHelp, boolean corpseCamping, long ttlMs, long campMs, int campAfterKills, int giveUpDeaths, int helpRadius, int helpers)
	{
	}

	public static final Settings DEFAULTS = new Settings(true, true, false, 24L * 3_600_000L, 10L * 60_000L, 2, 3, 1800, 3);

	/** The most killers a bot remembers; the one that killed it longest ago is forgotten first. */
	public static final int MAX_ENTRIES = 5;
	/** A bot only goes after a killer when it wins at least this often (the skirmish odds at its level against theirs). */
	public static final double FAIR_CHANCE = 0.35;
	/** A bot that wins less often than this in a fight it is in shouts for help. */
	public static final double LOSING_CHANCE = 0.50;
	/** Each helper that joined a side counts as this many levels more for its strength. */
	public static final int HELPER_LEVELS = 2;
	/** A bot below this much health goes after nobody. */
	public static final int REVENGE_MIN_HP_PERCENT = 70;
	/** A bot shouts for help at most this often. */
	public static final long HELP_REPEAT_MS = 60_000L;
	/** Two cold bots fight on paper at most this often (the same pair), so a fight cannot feed the next one. */
	public static final long PAIR_COOLDOWN_MS = 3_600_000L;
	/** The same, for a camper and the bot it waits for (a camp lasts minutes). */
	public static final long CAMP_PAIR_COOLDOWN_MS = 300_000L;
	/** A bot that attacked a real player first is not told the player was the aggressor when they hit back, for this long. */
	public static final long STARTED_MS = 600_000L;
	/** A call for help is heard for this long. */
	public static final long HELP_HEARD_MS = 30_000L;

	private static volatile Settings _settings = DEFAULTS;

	/** @return the switches in use */
	public static Settings settings()
	{
		return _settings;
	}

	/** @param settings the switches to use from now on (null keeps the defaults) */
	public static void setSettings(Settings settings)
	{
		_settings = (settings == null) ? DEFAULTS : settings;
	}

	/**
	 * One killer.
	 * @param human whether it is a real player (the id is the character's object id) or a living bot (the id is its row id)
	 * @param id the killer's id
	 * @param name its name when it last killed
	 * @param deaths how many times it killed the bot while remembered
	 * @param lastAt when it last did (wall clock)
	 */
	public record Entry(boolean human, long id, String name, int deaths, long lastAt)
	{
	}

	private final List<Entry> _entries = new ArrayList<>();
	private long _campVictim; // the bot row id a camper waits for (0: not camping)
	private long _campUntil;

	// ---- the rules ----

	/**
	 * @param killerHuman whether the killer is a real player
	 * @param killerWasAggressor whether the real player attacked first (the bot was not flagged and not a player killer)
	 * @return whether the bot should remember the killer: any bot, but a real player only when the player was the aggressor
	 */
	public static boolean recordable(boolean killerHuman, boolean killerWasAggressor)
	{
		return !killerHuman || killerWasAggressor;
	}

	/** @return whether a killer last seen at {@code lastAt} is forgotten by {@code now} */
	public static boolean expired(long lastAt, long now, long ttlMs)
	{
		return (now - lastAt) > ttlMs;
	}

	/** @return the chance the first side wins a fight, from its level and the helpers each side has (the clan skirmish odds, a helper is worth {@link #HELPER_LEVELS} levels) */
	public static double winChance(int levelA, int helpersA, int levelB, int helpersB)
	{
		return ClanGrudges.skirmishWinChance(levelA + (HELPER_LEVELS * Math.max(0, helpersA)), levelB + (HELPER_LEVELS * Math.max(0, helpersB)));
	}

	/** @return the chance a bot wins its fight now: the level odds, cut by how hurt it is below 40% health */
	public static double fightChance(int selfLevel, int targetLevel, int selfHpPercent)
	{
		final double chance = winChance(selfLevel, 0, targetLevel, 0);
		return (selfHpPercent >= 40) ? chance : (chance * Math.max(0, selfHpPercent) / 40.0);
	}

	/**
	 * @param settings the switches
	 * @param entryHuman whether the remembered killer is a real player
	 * @param targetHuman whether the one in sight is a real player
	 * @param lastAt when the killer last killed the bot
	 * @param now the wall clock
	 * @param targetLegal whether the target may be attacked without the bot turning outlaw (flagged or a player killer)
	 * @param othersWithTarget the target's clanmates, allies and party in sight (it must be alone)
	 * @param selfLevel the bot's level
	 * @param targetLevel the target's level
	 * @param selfHpPercent the bot's health
	 * @return whether the bot attacks the one in sight to settle the score
	 */
	public static boolean mayAttack(Settings settings, boolean entryHuman, boolean targetHuman, long lastAt, long now, boolean targetLegal, int othersWithTarget, int selfLevel, int targetLevel, int selfHpPercent)
	{
		return settings.revenge() && (entryHuman == targetHuman) && !expired(lastAt, now, settings.ttlMs()) && targetLegal && (othersWithTarget == 0) //
			&& (selfHpPercent >= REVENGE_MIN_HP_PERCENT) && (fightChance(selfLevel, targetLevel, selfHpPercent) >= FAIR_CHANCE);
	}

	/**
	 * @param settings the switches
	 * @param winChance the bot's chance in the fight it is in
	 * @param lastCallAt when it last shouted (0: never)
	 * @param now the wall clock
	 * @return whether the bot shouts for help now
	 */
	public static boolean shouldCallForHelp(Settings settings, double winChance, long lastCallAt, long now)
	{
		return settings.callForHelp() && (winChance < LOSING_CHANCE) && ((now - lastCallAt) >= HELP_REPEAT_MS);
	}

	/**
	 * @param distance2D how far the helper is from the one calling, in game units
	 * @param heightGap the difference in height
	 * @param radius how far a call carries
	 * @return whether a helper is close enough to come (same level of the map, within the radius)
	 */
	public static boolean inHelpRange(double distance2D, int heightGap, int radius)
	{
		return (distance2D <= radius) && (Math.abs(heightGap) <= 600);
	}

	/**
	 * @param settings the switches
	 * @param killsOfThisBot how many times the winner killed the same bot (the bot keeps coming back)
	 * @param victimIsBot whether the victim is a living bot (a real player is never camped)
	 * @return whether the winner waits for the victim to return
	 */
	public static boolean shouldCamp(Settings settings, int killsOfThisBot, boolean victimIsBot)
	{
		return settings.corpseCamping() && victimIsBot && (killsOfThisBot >= settings.campAfterKills());
	}

	/** @return whether a pair that last fought at {@code lastFightAt} (0: never) may fight again */
	public static boolean pairReady(long lastFightAt, long now, long cooldownMs)
	{
		return (lastFightAt == 0L) || ((now - lastFightAt) >= cooldownMs);
	}

	/**
	 * @param settings the switches
	 * @param deathsToOneKiller how many times one bot killed this one
	 * @param killerIsBot whether the killer is a living bot
	 * @return whether the bot gives up on the zone and the revenge (with revenge on; it does not depend on the camping switch)
	 */
	public static boolean shouldGiveUp(Settings settings, int deathsToOneKiller, boolean killerIsBot)
	{
		return settings.revenge() && killerIsBot && (deathsToOneKiller >= settings.giveUpDeaths());
	}

	// ---- the list ----

	/**
	 * Notes a kill.
	 * @param human whether the killer is a real player
	 * @param id the killer's id
	 * @param name the killer's name
	 * @param now the wall clock
	 * @param ttlMs how long killers are remembered
	 * @return how many times this killer has now killed the bot while remembered
	 */
	public synchronized int killedBy(boolean human, long id, String name, long now, long ttlMs)
	{
		prune(now, ttlMs);
		final String safe = (name == null) ? "" : name.replace("\\", "").replace("\"", "");
		int deaths = 1;
		for (int i = 0; i < _entries.size(); i++)
		{
			final Entry e = _entries.get(i);
			if ((e.human() == human) && (e.id() == id))
			{
				deaths = e.deaths() + 1;
				_entries.remove(i);
				break;
			}
		}
		_entries.add(new Entry(human, id, safe, deaths, now));
		while (_entries.size() > MAX_ENTRIES)
		{
			_entries.remove(_entries.stream().min(Comparator.comparingLong(Entry::lastAt)).orElseThrow());
		}
		return deaths;
	}

	/**
	 * Counts one more death to a killer already remembered, without renewing the time it is held against them (a paper fight must not feed itself).
	 * @return the deaths now, or 0 when the killer is not remembered
	 */
	public synchronized int addDeath(boolean human, long id, long now, long ttlMs)
	{
		prune(now, ttlMs);
		for (int i = 0; i < _entries.size(); i++)
		{
			final Entry e = _entries.get(i);
			if ((e.human() == human) && (e.id() == id))
			{
				_entries.set(i, new Entry(human, id, e.name(), e.deaths() + 1, e.lastAt()));
				return e.deaths() + 1;
			}
		}
		return 0;
	}

	private void prune(long now, long ttlMs)
	{
		_entries.removeIf(e -> expired(e.lastAt(), now, ttlMs));
	}

	/** @return the killers still remembered */
	public synchronized List<Entry> entries(long now, long ttlMs)
	{
		prune(now, ttlMs);
		return List.copyOf(_entries);
	}

	/** @return the entry for this killer, or null when forgotten or never remembered */
	public synchronized Entry find(boolean human, long id, long now, long ttlMs)
	{
		prune(now, ttlMs);
		for (Entry e : _entries)
		{
			if ((e.human() == human) && (e.id() == id))
			{
				return e;
			}
		}
		return null;
	}

	/** Forgets a killer (the score is settled, or the bot gave up). */
	public synchronized void forget(boolean human, long id)
	{
		_entries.removeIf(e -> (e.human() == human) && (e.id() == id));
	}

	public synchronized boolean isEmpty()
	{
		return _entries.isEmpty() && (_campVictim == 0L);
	}

	public synchronized void clear()
	{
		_entries.clear();
		_campVictim = 0L;
		_campUntil = 0L;
	}

	// ---- camping (the camper's side; not saved: it is bounded by minutes) ----

	/** The bot waits for this bot to come back, until the time given. */
	public synchronized void startCamp(long victimId, long until)
	{
		_campVictim = victimId;
		_campUntil = until;
	}

	/** @return the bot row id it waits for, or 0 when it is not camping at {@code now} */
	public synchronized long campVictim(long now)
	{
		if ((_campVictim != 0L) && (now >= _campUntil))
		{
			_campVictim = 0L;
			_campUntil = 0L;
		}
		return _campVictim;
	}

	public synchronized void endCamp()
	{
		_campVictim = 0L;
		_campUntil = 0L;
	}

	// ---- saving ----

	/** @return the {@code revenge} array as stored ({@code [[human,id,deaths,lastAt,"name"],...]}) */
	public synchronized String toJson()
	{
		final StringBuilder sb = new StringBuilder("[");
		for (Entry e : _entries)
		{
			if (sb.length() > 1)
			{
				sb.append(',');
			}
			sb.append('[').append(e.human() ? 1 : 0).append(',').append(e.id()).append(',').append(e.deaths()).append(',').append(e.lastAt()).append(",\"").append(e.name()).append("\"]");
		}
		return sb.append(']').toString();
	}

	/**
	 * Replaces the list with the stored one. Unreadable entries are skipped.
	 * @param value the stored {@code revenge} array
	 */
	public synchronized void loadJson(Object value)
	{
		_entries.clear();
		_campVictim = 0L;
		_campUntil = 0L;
		if (!(value instanceof List<?> list))
		{
			return;
		}
		for (Object item : list)
		{
			if ((item instanceof List<?> row) && (row.size() >= 5) && (row.get(0) instanceof Number human) && (row.get(1) instanceof Number id) && (row.get(2) instanceof Number deaths) && (row.get(3) instanceof Number at) && (deaths.intValue() > 0))
			{
				_entries.add(new Entry(human.intValue() != 0, id.longValue(), String.valueOf(row.get(4)), deaths.intValue(), at.longValue()));
			}
		}
		while (_entries.size() > MAX_ENTRIES)
		{
			_entries.remove(_entries.stream().min(Comparator.comparingLong(Entry::lastAt)).orElseThrow());
		}
	}
}
