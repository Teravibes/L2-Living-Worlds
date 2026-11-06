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
import java.util.Locale;
import java.util.Map;

/**
 * What a living bot remembers about each real player it has dealt with (FPC-407, Living Relationships phase 2): counts of
 * what happened between them, three scores, and the last whisper lines. Keyed by the player's character id, so a rename
 * keeps the memory; the name is kept for display only. Only events the server confirmed are recorded here, never what the
 * brain said happened. Saved in its own column of the bot's row ({@code relationships}), so it survives restarts and the
 * bot going hot and cold.
 * <p>Two parts with different lifetimes: the facts (counts and scores) last until the player is forgotten for a more
 * important one; the whisper lines are dropped after {@link #LINE_DAYS} days. Pure and thread safe.
 */
public final class Relationships
{
	/** The most players a bot remembers. MANUAL value (owner, 2026-11-04). */
	public static final int MAX_PLAYERS = 10;
	/** The most whisper lines kept per player, both sides together. MANUAL value (owner, 2026-11-04). */
	public static final int MAX_LINES = 12;
	/** The longest whisper line kept, in characters. */
	public static final int MAX_LINE_LENGTH = 100;
	/** Whisper lines older than this many days are dropped (the facts stay). */
	public static final int LINE_DAYS = 14;
	/** The longest player name kept. */
	private static final int MAX_NAME_LENGTH = 35;

	private static final long DAY_MS = 86_400_000L;
	/** A whisper counts toward familiarity at most once per this long (a long chat is one meeting). */
	static final long WHISPER_GAP_MS = 5L * 60_000L;

	// Score changes. MANUAL values, adjust freely (phase 4 reads the scores for decisions).
	static final int FAMILIARITY_WHISPER = 1;
	static final int FAMILIARITY_PARTY = 5;
	static final int TRUST_PARTY_MAX = 10; // a party run adds 1 trust per 6 minutes together, up to this
	static final long TRUST_PARTY_STEP_MS = 6L * 60_000L;
	static final int TRUST_ATTACKED = -10;
	static final int RESENT_ATTACKED = 15;
	static final int TRUST_KILLED = -20;
	static final int RESENT_KILLED = 30;
	static final int TRUST_RESURRECTED = 10;
	static final int FAMILIARITY_RESURRECTED = 3;
	static final int RESENT_FADE_PER_DAY = 2;
	static final int RESENT_FLOOR_PER_KILL = 10; // resentment never fades below this per kill, up to 3 kills
	static final int TRUST_START = 50;
	/** Gossip (FPC-416) can make a bot wary of a player (cold, offers skipped) but never hostile: only a real kill does that. */
	static final int GOSSIP_RESENT_CAP = 20;
	/** Gossip can make a bot like a player up to friendly. */
	static final int GOSSIP_TRUST_CAP = 70;
	/** What a clanmate's resentment is worth when it is passed on: a third. */
	static final int GOSSIP_SHARE = 3;
	/** What a clanmate's liking is worth when it is passed on: a half (praise travels better than a grudge). */
	static final int GOSSIP_TRUST_SHARE = 2;

	/** One whisper line. */
	public record Line(boolean fromBot, String text, long at)
	{
	}

	/** What the bot remembers about one player. Mutable, guarded by the {@link Relationships} lock. */
	public static final class Relation
	{
		final long _charId;
		String _name;
		int _met;
		int _parties;
		long _partyMs;
		int _attacks;
		int _kills;
		int _resurrections;
		int _familiarity;
		int _trust = TRUST_START;
		int _resentment;
		long _resentAt; // when resentment last changed or faded (fading is worked out from it)
		long _lastAt;
		long _lastWhisperAt;
		long _killAt; // the last time this player killed the bot
		long _attackAt; // the last fight this player started with the bot
		long _resAt; // the last time this player resurrected the bot
		long _partyEndAt; // the last party together ended
		int _heard; // how often a clanmate told it about this player (FPC-416)
		String _heardKind; // what it heard last: killer, helper or partner
		String _heardFrom; // who told it
		final List<Line> _lines = new ArrayList<>();

		Relation(long charId)
		{
			_charId = charId;
		}

		public long charId()
		{
			return _charId;
		}

		public String name()
		{
			return _name;
		}

		public int met()
		{
			return _met;
		}

		public int parties()
		{
			return _parties;
		}

		public long partyMs()
		{
			return _partyMs;
		}

		public int attacks()
		{
			return _attacks;
		}

		public int kills()
		{
			return _kills;
		}

		public int resurrections()
		{
			return _resurrections;
		}

		public int familiarity()
		{
			return _familiarity;
		}

		public int trust()
		{
			return _trust;
		}

		public int resentment()
		{
			return _resentment;
		}

		public long lastAt()
		{
			return _lastAt;
		}

		public List<Line> lines()
		{
			return List.copyOf(_lines);
		}

		/** @return how often a clanmate told it about this player (FPC-416) */
		public int heard()
		{
			return _heard;
		}

		/** @return how much the bot cares to keep this one: the higher, the later it is forgotten */
		int value()
		{
			return _familiarity + _resentment + Math.abs(_trust - TRUST_START);
		}

		private int resentFloor()
		{
			return RESENT_FLOOR_PER_KILL * Math.min(3, _kills);
		}

		/** Lets resentment fade by the days passed since it last changed. */
		void fade(long now)
		{
			if ((_resentment > 0) && (_resentAt > 0L) && (now > _resentAt))
			{
				final long days = (now - _resentAt) / DAY_MS;
				if (days > 0)
				{
					_resentment = Math.max(Math.min(_resentment, resentFloor()), _resentment - (int) Math.min(100L, days * RESENT_FADE_PER_DAY));
					_resentAt += days * DAY_MS;
				}
			}
		}

		void resent(int delta, long now)
		{
			fade(now);
			_resentment = clamp(_resentment + delta);
			_resentAt = now;
		}

		void dropOldLines(long now)
		{
			_lines.removeIf(line -> (now - line.at()) > (LINE_DAYS * DAY_MS));
		}
	}

	private final Map<Long, Relation> _players = new HashMap<>();

	/**
	 * @param charId a player's character id
	 * @param now the time (real clock), for the fading
	 * @return what the bot remembers about that player, or null
	 */
	public synchronized Relation get(long charId, long now)
	{
		final Relation relation = _players.get(charId);
		if (relation != null)
		{
			relation.fade(now);
			relation.dropOldLines(now);
		}
		return relation;
	}

	/** @return the players it remembers, the most recent first */
	public synchronized List<Relation> all()
	{
		final List<Relation> list = new ArrayList<>(_players.values());
		list.sort(Comparator.comparingLong((Relation r) -> r._lastAt).reversed().thenComparingLong(r -> r._charId));
		return list;
	}

	/** @return how many players it remembers */
	public synchronized int size()
	{
		return _players.size();
	}

	/** @return whether it remembers nobody */
	public synchronized boolean isEmpty()
	{
		return _players.isEmpty();
	}

	/**
	 * A whisper exchange with a player: the player's line and the bot's answer (either may be null, for the bot's own
	 * offer or an answer to an invite). Counts one meeting per {@link #WHISPER_GAP_MS}.
	 * @param charId the player
	 * @param name the player's name now
	 * @param playerLine what the player whispered, or null
	 * @param botLine what the bot answered, or null
	 * @param now the time (real clock)
	 */
	public synchronized void whisper(long charId, String name, String playerLine, String botLine, long now)
	{
		final Relation relation = touch(charId, name, now);
		if ((now - relation._lastWhisperAt) >= WHISPER_GAP_MS)
		{
			relation._met++;
			relation._familiarity = clamp(relation._familiarity + FAMILIARITY_WHISPER);
		}
		relation._lastWhisperAt = now;
		addLine(relation, false, playerLine, now);
		addLine(relation, true, botLine, now);
		evict();
	}

	/**
	 * The bot and the player are in a party together (one call per time they team up).
	 * @param charId the player
	 * @param name the player's name now
	 * @param now the time (real clock)
	 */
	public synchronized void partyStarted(long charId, String name, long now)
	{
		final Relation relation = touch(charId, name, now);
		relation._met++;
		relation._parties++;
		relation._familiarity = clamp(relation._familiarity + FAMILIARITY_PARTY);
		evict();
	}

	/**
	 * The party with the player ended: time together builds trust.
	 * @param charId the player
	 * @param name the player's name now
	 * @param togetherMs how long they were in the party together
	 * @param now the time (real clock)
	 */
	public synchronized void partyEnded(long charId, String name, long togetherMs, long now)
	{
		final Relation relation = touch(charId, name, now);
		final long ms = Math.max(0L, togetherMs);
		relation._partyMs += ms;
		relation._partyEndAt = now;
		relation._trust = clamp(relation._trust + (int) Math.min(TRUST_PARTY_MAX, ms / TRUST_PARTY_STEP_MS));
		evict();
	}

	/**
	 * The player attacked the bot (once per fight; the caller groups the hits).
	 * @param charId the player
	 * @param name the player's name now
	 * @param now the time (real clock)
	 */
	public synchronized void attacked(long charId, String name, long now)
	{
		final Relation relation = touch(charId, name, now);
		relation._attacks++;
		relation._attackAt = now;
		relation._trust = clamp(relation._trust + TRUST_ATTACKED);
		relation.resent(RESENT_ATTACKED, now);
		evict();
	}

	/**
	 * The player killed the bot.
	 * @param charId the player
	 * @param name the player's name now
	 * @param now the time (real clock)
	 */
	public synchronized void killed(long charId, String name, long now)
	{
		final Relation relation = touch(charId, name, now);
		relation._kills++;
		relation._killAt = now;
		relation._trust = clamp(relation._trust + TRUST_KILLED);
		relation.resent(RESENT_KILLED, now);
		evict();
	}

	/**
	 * The player brought the bot back from death (once per death; the caller only counts a resurrection that stood it up).
	 * @param charId the player
	 * @param name the player's name now
	 * @param now the time (real clock)
	 */
	public synchronized void resurrected(long charId, String name, long now)
	{
		final Relation relation = touch(charId, name, now);
		relation._resurrections++;
		relation._resAt = now;
		relation._trust = clamp(relation._trust + TRUST_RESURRECTED);
		relation._familiarity = clamp(relation._familiarity + FAMILIARITY_RESURRECTED);
		evict();
	}

	/**
	 * A clanmate told the bot about a player (gossip, FPC-416): a third of the clanmate's resentment or half its liking is
	 * passed on, never past {@link #GOSSIP_RESENT_CAP} or {@link #GOSSIP_TRUST_CAP}, so gossip alone never makes a bot refuse a
	 * player. A player it does not know yet is only added while it has room, so gossip never pushes out a real memory.
	 * @param charId the player
	 * @param name the player's name
	 * @param kind what it heard: killer, helper or partner
	 * @param from who told it
	 * @param resentment the teller's resentment toward the player
	 * @param trust the teller's trust in the player
	 * @param now the time (real clock)
	 * @return whether it was taken in
	 */
	public synchronized boolean heard(long charId, String name, String kind, String from, int resentment, int trust, long now)
	{
		if (!_players.containsKey(charId) && (_players.size() >= MAX_PLAYERS))
		{
			return false;
		}
		final Relation relation = touch(charId, name, now);
		final int resentShare = resentment / GOSSIP_SHARE;
		if ((resentShare > 0) && (relation._resentment < GOSSIP_RESENT_CAP))
		{
			relation.resent(Math.min(resentShare, GOSSIP_RESENT_CAP - relation._resentment), now);
		}
		final int trustShare = (trust - TRUST_START) / ((trust > TRUST_START) ? GOSSIP_TRUST_SHARE : GOSSIP_SHARE);
		if ((trustShare > 0) && (relation._trust < GOSSIP_TRUST_CAP))
		{
			relation._trust = Math.min(GOSSIP_TRUST_CAP, relation._trust + trustShare);
		}
		else if (trustShare < 0)
		{
			relation._trust = clamp(Math.min(relation._trust, TRUST_START + trustShare));
		}
		relation._heard++;
		relation._heardKind = kind;
		relation._heardFrom = cut(from, MAX_NAME_LENGTH);
		return true;
	}

	/** A bot passes on only strong feelings of its own, from a kill, a res or parties together (never what it heard). */
	static final int GOSSIP_MIN_RESENT = 15;
	static final int GOSSIP_MIN_HELPER_TRUST = 60;
	static final int GOSSIP_MIN_PARTNER_TRUST = 65;

	/**
	 * @param relation what a bot knows first hand about a player
	 * @return what it would tell a clanmate about them (killer, helper, partner), or null for nothing worth telling
	 */
	public static String gossipKind(Relation relation)
	{
		if ((relation.kills() > 0) && (relation.resentment() >= GOSSIP_MIN_RESENT))
		{
			return "killer";
		}
		if ((relation.resurrections() > 0) && (relation.trust() >= GOSSIP_MIN_HELPER_TRUST))
		{
			return "helper";
		}
		return ((relation.parties() >= 2) && (relation.trust() >= GOSSIP_MIN_PARTNER_TRUST)) ? "partner" : null;
	}

	/** Something that happened with a player that the bot has not talked about with them since (FPC-413). */
	public enum Moment
	{
		KILLED,
		ATTACKED,
		RESURRECTED,
		PARTIED
	}

	/** A moment older than this is no longer brought up. */
	static final long MOMENT_MAX_AGE_MS = 3L * DAY_MS;

	/**
	 * What the bot remembers about one player, copied under the lock so it can be read anywhere (FPC-413).
	 * @param moment the latest thing that happened since they last whispered, not yet talked about, or null
	 * @param momentAt when it happened
	 */
	public record Memory(String name, int met, int parties, long partyMs, int attacks, int kills, int resurrections, int familiarity, int trust, int resentment, long lastPartyAt, long killAt, long attackAt, long resAt, Moment moment, long momentAt, List<Line> lines, int heard, String heardKind, String heardFrom)
	{
	}

	/**
	 * @param charId the player
	 * @param now the time (real clock)
	 * @return what the bot remembers about this player, or null when it never met them
	 */
	public synchronized Memory memory(long charId, long now)
	{
		final Relation r = _players.get(charId);
		if (r == null)
		{
			return null;
		}
		r.fade(now);
		r.dropOldLines(now);
		Moment moment = null;
		long momentAt = 0L;
		final long[] times = { r._killAt, r._attackAt, r._resAt, r._partyEndAt };
		final Moment[] kinds = { Moment.KILLED, Moment.ATTACKED, Moment.RESURRECTED, Moment.PARTIED };
		for (int i = 0; i < times.length; i++)
		{
			// The latest one wins; a kill and the fight it ended happen together, so the kill (listed first) is kept on a tie.
			if ((times[i] > r._lastWhisperAt) && ((now - times[i]) <= MOMENT_MAX_AGE_MS) && (times[i] > momentAt))
			{
				moment = kinds[i];
				momentAt = times[i];
			}
		}
		return new Memory(r._name, r._met, r._parties, r._partyMs, r._attacks, r._kills, r._resurrections, r._familiarity, r._trust, r._resentment, r._partyEndAt, r._killAt, r._attackAt, r._resAt, moment, momentAt, List.copyOf(r._lines), r._heard, r._heardKind, r._heardFrom);
	}

	/** Forgets everyone. */
	public synchronized void clear()
	{
		_players.clear();
	}

	private Relation touch(long charId, String name, long now)
	{
		final Relation relation = _players.computeIfAbsent(charId, Relation::new);
		relation.fade(now);
		relation.dropOldLines(now);
		if ((name != null) && !name.isBlank())
		{
			relation._name = cut(name, MAX_NAME_LENGTH);
		}
		relation._lastAt = Math.max(relation._lastAt, now);
		return relation;
	}

	private static void addLine(Relation relation, boolean fromBot, String text, long now)
	{
		if ((text == null) || text.isBlank())
		{
			return;
		}
		relation._lines.add(new Line(fromBot, cut(text.replaceAll("\\s+", " ").trim(), MAX_LINE_LENGTH), now));
		while (relation._lines.size() > MAX_LINES)
		{
			relation._lines.remove(0);
		}
	}

	/** Forgets the players past {@link #MAX_PLAYERS}: the one it cares least about first, the longest ago on a tie. */
	private void evict()
	{
		while (_players.size() > MAX_PLAYERS)
		{
			final Relation least = _players.values().stream().min(Comparator.comparingInt(Relation::value).thenComparingLong(r -> r._lastAt).thenComparingLong(r -> r._charId)).orElseThrow();
			_players.remove(least._charId);
		}
	}

	/** @return the {@code relationships} column value (null when it remembers nobody) */
	public synchronized String toJson()
	{
		if (_players.isEmpty())
		{
			return null;
		}
		final StringBuilder sb = new StringBuilder("[");
		for (Relation r : all())
		{
			if (sb.length() > 1)
			{
				sb.append(',');
			}
			sb.append("{\"id\":").append(r._charId);
			sb.append(",\"name\":").append(quote(r._name));
			sb.append(",\"met\":").append(r._met).append(",\"parties\":").append(r._parties).append(",\"partyMs\":").append(r._partyMs);
			sb.append(",\"attacks\":").append(r._attacks).append(",\"kills\":").append(r._kills).append(",\"res\":").append(r._resurrections);
			sb.append(",\"fam\":").append(r._familiarity).append(",\"trust\":").append(r._trust).append(",\"resent\":").append(r._resentment).append(",\"resentAt\":").append(r._resentAt);
			sb.append(",\"at\":").append(r._lastAt).append(",\"whisperAt\":").append(r._lastWhisperAt);
			if (r._heard > 0)
			{
				sb.append(",\"heard\":").append(r._heard).append(",\"heardKind\":").append(quote(r._heardKind)).append(",\"heardFrom\":").append(quote(r._heardFrom));
			}
			sb.append(",\"killAt\":").append(r._killAt).append(",\"attackAt\":").append(r._attackAt).append(",\"resAt\":").append(r._resAt).append(",\"partyAt\":").append(r._partyEndAt);
			sb.append(",\"lines\":[");
			for (int i = 0; i < r._lines.size(); i++)
			{
				final Line line = r._lines.get(i);
				sb.append((i == 0) ? "" : ",").append('[').append(line.fromBot() ? 1 : 0).append(',').append(line.at()).append(',').append(quote(line.text())).append(']');
			}
			sb.append("]}");
		}
		return sb.append(']').toString();
	}

	/**
	 * Replaces the memory with the stored one. Unreadable entries are skipped; the limits are applied again.
	 * @param value the parsed {@code relationships} column value (a list), or null
	 */
	public synchronized void loadJson(Object value)
	{
		_players.clear();
		if (!(value instanceof List<?> list))
		{
			return;
		}
		for (Object entry : list)
		{
			if (!(entry instanceof Map<?, ?> map) || !(map.get("id") instanceof Number id) || (id.longValue() <= 0L))
			{
				continue;
			}
			final Relation r = new Relation(id.longValue());
			r._name = (map.get("name") instanceof String name) ? cut(name, MAX_NAME_LENGTH) : null;
			r._met = count(map.get("met"));
			r._parties = count(map.get("parties"));
			r._partyMs = Math.max(0L, number(map.get("partyMs"), 0L));
			r._attacks = count(map.get("attacks"));
			r._kills = count(map.get("kills"));
			r._resurrections = count(map.get("res"));
			r._familiarity = clamp((int) number(map.get("fam"), 0L));
			r._trust = clamp((int) number(map.get("trust"), TRUST_START));
			r._resentment = clamp((int) number(map.get("resent"), 0L));
			r._resentAt = Math.max(0L, number(map.get("resentAt"), 0L));
			r._lastAt = Math.max(0L, number(map.get("at"), 0L));
			r._lastWhisperAt = Math.max(0L, number(map.get("whisperAt"), 0L));
			r._killAt = Math.max(0L, number(map.get("killAt"), 0L));
			r._attackAt = Math.max(0L, number(map.get("attackAt"), 0L));
			r._resAt = Math.max(0L, number(map.get("resAt"), 0L));
			r._partyEndAt = Math.max(0L, number(map.get("partyAt"), 0L));
			r._heard = count(map.get("heard"));
			r._heardKind = (map.get("heardKind") instanceof String kind) ? cut(kind, MAX_NAME_LENGTH) : null;
			r._heardFrom = (map.get("heardFrom") instanceof String from) ? cut(from, MAX_NAME_LENGTH) : null;
			if (map.get("lines") instanceof List<?> lines)
			{
				for (Object item : lines)
				{
					if ((item instanceof List<?> row) && (row.size() >= 3) && (row.get(0) instanceof Number from) && (row.get(1) instanceof Number at) && (row.get(2) instanceof String text) && !text.isBlank())
					{
						r._lines.add(new Line(from.intValue() == 1, cut(text, MAX_LINE_LENGTH), at.longValue()));
					}
				}
				while (r._lines.size() > MAX_LINES)
				{
					r._lines.remove(0);
				}
			}
			_players.put(r._charId, r);
		}
		evict();
	}

	/**
	 * @param text a text
	 * @return it as a JSON string, quotes, backslashes and control characters escaped ("null" for null)
	 */
	static String quote(String text)
	{
		if (text == null)
		{
			return "null";
		}
		final StringBuilder sb = new StringBuilder(text.length() + 2).append('"');
		for (int i = 0; i < text.length(); i++)
		{
			final char c = text.charAt(i);
			switch (c)
			{
				case '"':
					sb.append("\\\"");
					break;
				case '\\':
					sb.append("\\\\");
					break;
				case '\n':
					sb.append("\\n");
					break;
				case '\r':
					sb.append("\\r");
					break;
				case '\t':
					sb.append("\\t");
					break;
				default:
					if (c < 0x20)
					{
						sb.append(String.format(Locale.US, "\\u%04x", (int) c));
					}
					else
					{
						sb.append(c);
					}
			}
		}
		return sb.append('"').toString();
	}

	private static String cut(String text, int max)
	{
		if (text.length() <= max)
		{
			return text;
		}
		// Never split a surrogate pair (an emoji) in half.
		final int end = Character.isHighSurrogate(text.charAt(max - 1)) ? (max - 1) : max;
		return text.substring(0, end);
	}

	private static int clamp(int value)
	{
		return Math.max(0, Math.min(100, value));
	}

	private static int count(Object value)
	{
		return (int) Math.max(0L, Math.min(Integer.MAX_VALUE, number(value, 0L)));
	}

	private static long number(Object value, long fallback)
	{
		return (value instanceof Number n) ? n.longValue() : fallback;
	}
}
