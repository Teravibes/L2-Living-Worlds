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

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Living clans phase 6 (FPC-421 to FPC-424): what each living clan feels about other clans and real players, what really
 * happened between it and a player (so a clan can tell a true accusation from a lie), the liars it caught, and the wars
 * it chose. The clan's temperament (its rolled {@link ClanRules.Stance}) sets how hard a hit lands, how fast a grudge
 * fades, when it declares war and when it makes peace. Pure; kept in the clan book so all of it survives a restart.
 * <p>
 * A grudge runs from -100 (the clan likes them) to +100 (hatred) and fades toward 0 by the temperament's daily fade.
 */
public final class ClanGrudges
{
	/** Something that happened to a clan, and how much grudge it is worth before the temperament's scale. */
	public enum Hit
	{
		MEMBER_KILLED(15),
		MEMBER_ATTACKED(5),
		CONTEST_LOST(20),
		CASTLE_LOST(40),
		SKIRMISH_LOST(10),
		RAISED(-10),
		PARTIED(-5),
		SAME_SIDE(-10);

		final int _points;

		Hit(int points)
		{
			_points = points;
		}

		public int points()
		{
			return _points;
		}
	}

	/** What really happened between a clan's members and a player (kept {@link Settings#deedDays} days). */
	public enum Deed
	{
		KILLED_BY_PLAYER,
		KILLED_PLAYER,
		ATTACKED_BY_PLAYER,
		RAISED_BY_PLAYER,
		PARTIED
	}

	/**
	 * A temperament.
	 * @param hitPercent how hard a hit lands, in percent of its points (a help lands at 100 for everyone)
	 * @param fadePerDay how many points a grudge loses toward 0 per day
	 * @param warAt the grudge at which it declares war (0: it never starts one, it only answers)
	 * @param peaceBelow it stops its side of a war once the grudge is below this (101: as soon as the war is old enough)
	 * @param maxWars the most wars it starts
	 * @param rivalPercentPerDay the chance per day that it picks a rival clan with no grudge at all (0: never)
	 * @param takesStrongHurter whether it takes in a player who hurt its members when the player is strong
	 */
	public record Temper(int hitPercent, double fadePerDay, int warAt, int peaceBelow, int maxWars, double rivalPercentPerDay, boolean takesStrongHurter)
	{
	}

	/**
	 * The rules (clans.ini).
	 * @param peaceful the peaceful temperament
	 * @param aggressive the aggressive temperament
	 * @param bloodthirsty the bloodthirsty temperament
	 * @param wars whether living clans declare real wars
	 * @param warOnPlayerClans whether a bloodthirsty clan may declare war on a real player's clan (only after that clan's members killed its own)
	 * @param warMinDays a war lasts at least this long before either side makes peace
	 * @param peaceDays after a peace, no new war between the two for this long
	 * @param skirmishPercent the chance per clan pass that two cold members of clans at war who hunt the same zone meet
	 * @param alliances whether living clans form real alliances
	 * @param allyAt both clans' grudges toward each other at or below this to ally (negative: they like each other)
	 * @param hurterRefuseAt a clan with this grudge or more toward a player does not take it in
	 * @param deedDays how long a clan remembers what happened between it and a player
	 * @param lieDays how long a lie is held against a player
	 * @param liarAt lies at which the clan no longer believes the player
	 */
	public record Settings(Temper peaceful, Temper aggressive, Temper bloodthirsty, boolean wars, boolean warOnPlayerClans, double warMinDays, double peaceDays, double skirmishPercent, boolean alliances, int allyAt, int hurterRefuseAt, double deedDays, double lieDays, int liarAt)
	{
		/** @return the temperament of a stance (peaceful for null) */
		public Temper temper(ClanRules.Stance stance)
		{
			if (stance == ClanRules.Stance.BLOODTHIRSTY)
			{
				return bloodthirsty;
			}
			return (stance == ClanRules.Stance.AGGRESSIVE) ? aggressive : peaceful;
		}
	}

	public static final Temper PEACEFUL = new Temper(50, 10.0, 0, 101, 0, 0.0, false);
	public static final Temper AGGRESSIVE = new Temper(100, 5.0, 60, 20, 3, 0.0, false);
	public static final Temper BLOODTHIRSTY = new Temper(150, 2.0, 30, 5, 6, 20.0, true);
	public static final Settings DEFAULTS = new Settings(PEACEFUL, AGGRESSIVE, BLOODTHIRSTY, true, true, 2.0, 3.0, 20.0, true, -50, 30, 3.0, 7.0, 2);

	private static volatile Settings _settings = DEFAULTS;

	/** @return the rules in use (clans.ini) */
	public static Settings settings()
	{
		return _settings;
	}

	/** @param settings the rules to use from now on (null keeps the defaults) */
	public static void setSettings(Settings settings)
	{
		_settings = (settings == null) ? DEFAULTS : settings;
	}

	static final long DAY_MS = 86_400_000L;
	static final int MAX = 100;
	/** The deeds kept per clan and player. */
	static final int DEEDS_KEPT = 8;

	private static final String GRUDGE_CLAN = "grudgeclan";
	private static final String GRUDGE_PLAYER = "grudgeplayer";
	private static final String DEED = "deed";
	private static final String LIE = "lie";
	private static final String WAR = "war";
	private static final String PEACE = "peace";

	private final Map<Long, double[]> _clans = new HashMap<>(); // (clan, other clan) -> {grudge, when it was set}
	private final Map<Long, double[]> _players = new HashMap<>(); // (clan, player) -> {grudge, when it was set}
	private final Map<Long, Deque<long[]>> _deeds = new HashMap<>(); // (clan, player) -> {deed ordinal, when}, the newest last
	private final Map<Long, long[]> _lies = new HashMap<>(); // (clan, player) -> {lies, the last one}
	private final Map<Long, Long> _wars = new HashMap<>(); // (clan, other clan) -> since when this clan is at war with the other by its own choice
	private final Map<Long, Long> _peace = new HashMap<>(); // (clan, other clan) -> no new war before
	private boolean _dirty;

	static long key(int a, int b)
	{
		return (((long) a) << 32) | (b & 0xFFFFFFFFL);
	}

	private static int first(long key)
	{
		return (int) (key >>> 32);
	}

	private static int second(long key)
	{
		return (int) key;
	}

	/** @return the grudge after fading from when it was set until now */
	static double faded(double value, long at, long now, double fadePerDay)
	{
		final double fade = Math.max(0.0, fadePerDay) * (Math.max(0L, now - at) / (double) DAY_MS);
		return (value > 0.0) ? Math.max(0.0, value - fade) : Math.min(0.0, value + fade);
	}

	private static double add(Map<Long, double[]> map, long key, Hit hit, Temper temper, long now)
	{
		final double[] old = map.get(key);
		final double current = (old == null) ? 0.0 : faded(old[0], (long) old[1], now, temper.fadePerDay());
		final double points = (hit.points() > 0) ? ((hit.points() * temper.hitPercent()) / 100.0) : hit.points();
		final double value = Math.max(-MAX, Math.min(MAX, current + points));
		map.put(key, new double[] { value, now });
		return value;
	}

	private static double read(Map<Long, double[]> map, long key, Temper temper, long now)
	{
		final double[] old = map.get(key);
		return (old == null) ? 0.0 : faded(old[0], (long) old[1], now, temper.fadePerDay());
	}

	/** Another clan did something to this clan. @return the grudge now */
	public synchronized double hitByClan(int clanId, int otherId, Hit hit, Temper temper, long now)
	{
		if ((clanId <= 0) || (otherId <= 0) || (clanId == otherId))
		{
			return 0.0;
		}
		_dirty = true;
		return add(_clans, key(clanId, otherId), hit, temper, now);
	}

	/** A real player did something to this clan. @return the grudge now */
	public synchronized double hitByPlayer(int clanId, int playerId, Hit hit, Temper temper, long now)
	{
		if ((clanId <= 0) || (playerId <= 0))
		{
			return 0.0;
		}
		_dirty = true;
		return add(_players, key(clanId, playerId), hit, temper, now);
	}

	/** @return this clan's grudge toward another clan now */
	public synchronized double towardClan(int clanId, int otherId, Temper temper, long now)
	{
		return read(_clans, key(clanId, otherId), temper, now);
	}

	/** @return this clan's grudge toward a player now */
	public synchronized double towardPlayer(int clanId, int playerId, Temper temper, long now)
	{
		return read(_players, key(clanId, playerId), temper, now);
	}

	/**
	 * @param clanId a clan
	 * @param temper its temperament
	 * @param now the time
	 * @param least the least grudge that counts
	 * @return the clan it holds the biggest grudge against, at least {@code least}, or 0
	 */
	public synchronized int rival(int clanId, Temper temper, long now, double least)
	{
		int best = 0;
		double bestValue = least;
		for (Map.Entry<Long, double[]> entry : _clans.entrySet())
		{
			if (first(entry.getKey()) != clanId)
			{
				continue;
			}
			final double value = faded(entry.getValue()[0], (long) entry.getValue()[1], now, temper.fadePerDay());
			if (value >= bestValue)
			{
				best = second(entry.getKey());
				bestValue = value;
			}
		}
		return best;
	}

	/** Records what happened between a clan's member and a player. */
	public synchronized void deed(int clanId, int playerId, Deed deed, long now)
	{
		if ((clanId <= 0) || (playerId <= 0))
		{
			return;
		}
		final Deque<long[]> list = _deeds.computeIfAbsent(key(clanId, playerId), k -> new ArrayDeque<>());
		list.addLast(new long[] { deed.ordinal(), now });
		while (list.size() > DEEDS_KEPT)
		{
			list.removeFirst();
		}
		_dirty = true;
	}

	/** @return whether that happened between the clan and the player since then */
	public synchronized boolean happened(int clanId, int playerId, Deed deed, long since)
	{
		final Deque<long[]> list = _deeds.get(key(clanId, playerId));
		if (list != null)
		{
			for (long[] d : list)
			{
				if ((d[0] == deed.ordinal()) && (d[1] >= since))
				{
					return true;
				}
			}
		}
		return false;
	}

	/** @return whether anything at all happened between the clan's members and the player since then */
	public synchronized boolean met(int clanId, int playerId, long since)
	{
		final Deque<long[]> list = _deeds.get(key(clanId, playerId));
		if (list != null)
		{
			for (long[] d : list)
			{
				if (d[1] >= since)
				{
					return true;
				}
			}
		}
		return false;
	}

	/** Lies told within this long of the last one count once (saying it again in the same hour is not a new lie). */
	static final long LIE_GAP_MS = 3_600_000L;

	/** The player lied about the clan. @return its lies now */
	public synchronized int lied(int clanId, int playerId, long now, long lieMs)
	{
		final int before = lies(clanId, playerId, now, lieMs);
		final long[] last = _lies.get(key(clanId, playerId));
		if ((before > 0) && (last != null) && ((now - last[1]) < LIE_GAP_MS))
		{
			return before; // the same claim again: one lie
		}
		_lies.put(key(clanId, playerId), new long[] { before + 1, now });
		_dirty = true;
		return before + 1;
	}

	/**
	 * Credibility: what to make of a player's claim that the clan killed them.
	 * @param killed a member of the clan killed the player recently (on record)
	 * @param met anything at all happened between them recently
	 * @return "true" (it happened), "unsure" (they crossed paths, no kill on record: not held against the player) or "false" (no contact at all: a lie)
	 */
	public static String judge(boolean killed, boolean met)
	{
		return killed ? "true" : (met ? "unsure" : "false");
	}

	/** @return the player's lies about the clan that still count (all of them fade together after the last one) */
	public synchronized int lies(int clanId, int playerId, long now, long lieMs)
	{
		final long[] lies = _lies.get(key(clanId, playerId));
		return ((lies == null) || ((now - lies[1]) > lieMs)) ? 0 : (int) lies[0];
	}

	/** This clan went to war with the other by its own choice. */
	public synchronized void warStarted(int clanId, int otherId, long now)
	{
		_wars.put(key(clanId, otherId), now);
		_dirty = true;
	}

	/** @return since when this clan is at war with the other by its own choice, or 0 */
	public synchronized long warSince(int clanId, int otherId)
	{
		return _wars.getOrDefault(key(clanId, otherId), 0L);
	}

	/** This clan stopped its war with the other: no new one before {@code until}. */
	public synchronized void peace(int clanId, int otherId, long until)
	{
		_wars.remove(key(clanId, otherId));
		_peace.put(key(clanId, otherId), until);
		_dirty = true;
	}

	/** The war is gone (the other side or the server ended it): forgets it without a peace wait. */
	public synchronized void warGone(int clanId, int otherId)
	{
		_dirty |= _wars.remove(key(clanId, otherId)) != null;
	}

	/** @return whether a new war of this clan on the other must wait */
	public synchronized boolean inPeace(int clanId, int otherId, long now)
	{
		return _peace.getOrDefault(key(clanId, otherId), 0L) > now;
	}

	/** @return the wars this clan chose (other clan ids) */
	public synchronized java.util.List<Integer> warsOf(int clanId)
	{
		final java.util.List<Integer> result = new java.util.ArrayList<>();
		for (long key : _wars.keySet())
		{
			if (first(key) == clanId)
			{
				result.add(second(key));
			}
		}
		return result;
	}

	/** Forgets a clan that is gone, on both sides. */
	public synchronized void remove(int clanId)
	{
		for (Map<Long, ?> map : java.util.List.<Map<Long, ?>> of(_clans, _wars, _peace))
		{
			_dirty |= map.keySet().removeIf(k -> (first(k) == clanId) || (second(k) == clanId));
		}
		for (Map<Long, ?> map : java.util.List.<Map<Long, ?>> of(_players, _deeds, _lies))
		{
			_dirty |= map.keySet().removeIf(k -> first(k) == clanId);
		}
	}

	public synchronized boolean dirty()
	{
		return _dirty;
	}

	public synchronized void saved()
	{
		_dirty = false;
	}

	public synchronized void clear()
	{
		_clans.clear();
		_players.clear();
		_deeds.clear();
		_lies.clear();
		_wars.clear();
		_peace.clear();
		_dirty = false;
	}

	/**
	 * Writes the grudges as book lines. A grudge that faded to almost nothing, an old deed, an old lie and an old peace wait are left out.
	 * @param text where the lines go
	 * @param settings the rules (for the fades and how long things are kept)
	 * @param stance each clan's stance
	 * @param now the time
	 */
	public synchronized void encode(StringBuilder text, Settings settings, java.util.function.IntFunction<ClanRules.Stance> stance, long now)
	{
		for (Map.Entry<Long, double[]> e : _clans.entrySet())
		{
			line(text, GRUDGE_CLAN, e.getKey(), e.getValue(), settings.temper(stance.apply(first(e.getKey()))), now);
		}
		for (Map.Entry<Long, double[]> e : _players.entrySet())
		{
			line(text, GRUDGE_PLAYER, e.getKey(), e.getValue(), settings.temper(stance.apply(first(e.getKey()))), now);
		}
		final long deedMs = (long) (settings.deedDays() * DAY_MS);
		for (Map.Entry<Long, Deque<long[]>> e : _deeds.entrySet())
		{
			for (long[] d : e.getValue())
			{
				if ((now - d[1]) <= deedMs)
				{
					text.append(DEED).append('|').append(first(e.getKey())).append('|').append(second(e.getKey())).append('|').append(Deed.values()[(int) d[0]].name()).append('|').append(d[1]).append('\n');
				}
			}
		}
		final long lieMs = (long) (settings.lieDays() * DAY_MS);
		for (Map.Entry<Long, long[]> e : _lies.entrySet())
		{
			if ((now - e.getValue()[1]) <= lieMs)
			{
				text.append(LIE).append('|').append(first(e.getKey())).append('|').append(second(e.getKey())).append('|').append(e.getValue()[0]).append('|').append(e.getValue()[1]).append('\n');
			}
		}
		for (Map.Entry<Long, Long> e : _wars.entrySet())
		{
			text.append(WAR).append('|').append(first(e.getKey())).append('|').append(second(e.getKey())).append('|').append(e.getValue()).append('\n');
		}
		for (Map.Entry<Long, Long> e : _peace.entrySet())
		{
			if (e.getValue() > now)
			{
				text.append(PEACE).append('|').append(first(e.getKey())).append('|').append(second(e.getKey())).append('|').append(e.getValue()).append('\n');
			}
		}
	}

	private static void line(StringBuilder text, String tag, long key, double[] value, Temper temper, long now)
	{
		final double current = faded(value[0], (long) value[1], now, temper.fadePerDay());
		if (Math.abs(current) >= 0.5)
		{
			text.append(tag).append('|').append(first(key)).append('|').append(second(key)).append('|').append(Math.round(current * 10.0) / 10.0).append('|').append(now).append('\n');
		}
	}

	/**
	 * Reads a line {@link #encode} wrote.
	 * @param part the line split on |
	 * @return whether it was a grudge line (read, or skipped as damaged)
	 */
	public synchronized boolean decode(String[] part)
	{
		if ((part.length == 0) || !(GRUDGE_CLAN.equals(part[0]) || GRUDGE_PLAYER.equals(part[0]) || DEED.equals(part[0]) || LIE.equals(part[0]) || WAR.equals(part[0]) || PEACE.equals(part[0])))
		{
			return false;
		}
		try
		{
			final long key = key(Integer.parseInt(part[1]), Integer.parseInt(part[2]));
			switch (part[0])
			{
				case GRUDGE_CLAN:
				{
					_clans.put(key, new double[] { Math.max(-MAX, Math.min(MAX, Double.parseDouble(part[3]))), Long.parseLong(part[4]) });
					break;
				}
				case GRUDGE_PLAYER:
				{
					_players.put(key, new double[] { Math.max(-MAX, Math.min(MAX, Double.parseDouble(part[3]))), Long.parseLong(part[4]) });
					break;
				}
				case DEED:
				{
					final Deque<long[]> list = _deeds.computeIfAbsent(key, k -> new ArrayDeque<>());
					list.addLast(new long[] { Deed.valueOf(part[3]).ordinal(), Long.parseLong(part[4]) });
					while (list.size() > DEEDS_KEPT)
					{
						list.removeFirst();
					}
					break;
				}
				case LIE:
				{
					_lies.put(key, new long[] { Long.parseLong(part[3]), Long.parseLong(part[4]) });
					break;
				}
				case WAR:
				{
					_wars.put(key, Long.parseLong(part[3]));
					break;
				}
				default:
				{
					_peace.put(key, Long.parseLong(part[3]));
					break;
				}
			}
		}
		catch (RuntimeException e)
		{
			// a damaged line is skipped
		}
		return true;
	}

	// ---------------------------------------------------------------------------------------------------------------
	// Decisions
	// ---------------------------------------------------------------------------------------------------------------

	/**
	 * A shout in which the speaker says they themselves were killed: "ganked me", "pked me", "killed me", "murdered me", "camping me".
	 * "BloodRaven are killers" or "pkers everywhere" says nothing about the speaker and is not an accusation.
	 */
	private static final Pattern KILL_ACCUSATION = Pattern.compile("(?i)\\b(gank(ed|ing|s)?|pk'?(ed|d|ing|s)?|kill(ed|s|ing)?|murder(ed|ing|s)?|camp(ed|ing|s)?|one ?shot(ted|s)?)\\s+(me|us)\\b|\\bi\\s+(got|get|was|keep getting)\\s+(ganked|pk'?e?d|killed|murdered)\\b");

	/** @return whether the shout says the speaker was killed (the one accusation a clan can check) */
	public static boolean accusesOfKilling(String text)
	{
		return (text != null) && KILL_ACCUSATION.matcher(text).find();
	}

	/**
	 * @param temper the clan's temperament
	 * @param grudge its grudge toward the other clan now
	 * @param warsStarted how many wars it chose already
	 * @return whether it declares war on the other clan
	 */
	public static boolean declares(Temper temper, double grudge, int warsStarted)
	{
		return (temper.warAt() > 0) && (grudge >= temper.warAt()) && (warsStarted < temper.maxWars());
	}

	/**
	 * @param temper the clan's temperament
	 * @param grudge its grudge toward the other clan now
	 * @param since since when it is at war (0: unknown, counts as old enough)
	 * @param now the time
	 * @param minDays the least days a war lasts
	 * @return whether it stops its side of the war
	 */
	public static boolean wantsPeace(Temper temper, double grudge, long since, long now, double minDays)
	{
		return ((since <= 0L) || ((now - since) >= (minDays * DAY_MS))) && (grudge < temper.peaceBelow());
	}

	/**
	 * @param temper the clan's temperament
	 * @param grudge its grudge toward the player
	 * @param refuseAt the grudge at which a clan refuses a player
	 * @param strong whether the player is strong (at or above the clan's average level)
	 * @return whether the clan refuses the player for what it did to its members
	 */
	public static boolean refusesHurter(Temper temper, double grudge, int refuseAt, boolean strong)
	{
		return (refuseAt > 0) && (grudge >= refuseAt) && !(temper.takesStrongHurter() && strong);
	}

	/** @return whether two clans that feel this way about each other ally */
	public static boolean allies(double aTowardB, double bTowardA, int allyAt)
	{
		return (aTowardB <= allyAt) && (bTowardA <= allyAt);
	}

	/**
	 * @param levelA the first side's level
	 * @param levelB the other side's level
	 * @return the chance that the first side wins a skirmish: even at the same level, about 4 in 5 at 4 levels up
	 */
	public static double skirmishWinChance(int levelA, int levelB)
	{
		return 1.0 / (1.0 + Math.exp(-0.35 * (levelA - levelB)));
	}

	/**
	 * @param grudge a clan's grudge toward someone
	 * @return how its members feel about them, in words for the brain ("" when it does not matter)
	 */
	public static String feeling(double grudge)
	{
		if (grudge >= 50)
		{
			return "hates";
		}
		if (grudge >= 20)
		{
			return "dislikes";
		}
		return (grudge <= -20) ? "likes" : "";
	}
}
