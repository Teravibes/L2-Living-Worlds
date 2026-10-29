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
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Pure rules for the goals of a living clan beyond levelling (Phase 3): how many goals a leader keeps, when a goal has
 * stalled, what a goal may spend from the treasury, the fair price a clan pays at a real player's store, the cheapest
 * seller, and the clan log. The goals and the log are kept in the clan book ({@link ClanRules.Book}) so they survive a
 * restart; the items and the adena are the real clan warehouse's.
 */
public final class ClanGoals
{
	/** The most lines the clan log keeps for each clan. */
	public static final int LOG_SIZE = 20;

	/** What a goal works toward. */
	public enum Kind
	{
		/** Raise the clan a level (the leader's level-up pays it). */
		LEVEL,
		/** Put a better piece on the clan's weakest member: from the warehouse, or bought with the treasury. */
		GEAR,
		/** A clan crafter makes a piece a clanmate wishes for, from materials the clan gathers. */
		CRAFT,
		/** Kill a raid boss with the clan's members, for a drop a member wants or for the loot. */
		RAID
	}

	/**
	 * One goal of a clan.
	 * @param kind what it works toward
	 * @param target the clan level aimed for (LEVEL), the item (GEAR), the product (CRAFT) or the boss (RAID)
	 * @param item for a raid, the drop a member wants (0 for the loot)
	 * @param forBot the member it is for (0 for the whole clan)
	 * @param setAt when the leader set it
	 * @param progress how far it is: the materials in the warehouse for a craft, else 0 or 1
	 * @param need what it takes: the materials a craft needs, else 1
	 */
	public record Goal(Kind kind, int target, int item, long forBot, long setAt, int progress, int need)
	{
		/** @return the same goal with this progress */
		public Goal progressed(int value)
		{
			return new Goal(kind, target, item, forBot, setAt, Math.max(0, Math.min(need, value)), need);
		}
	}

	/** One line of the clan log. */
	public record LogLine(long at, String text)
	{
	}

	/**
	 * The goal settings a server owner can change (clans.ini). The defaults are the values the user agreed (2026-10-29).
	 * @param goalsMin goals the least ambitious clan keeps
	 * @param goalsMax goals the most ambitious clan keeps
	 * @param staleMs how long a goal may stand without being reached before it is dropped
	 * @param treasuryPercent the most of the treasury, in percent, one goal spends
	 * @param raidOutsiderPercent the most outside bots in a clan raid party, in percent of the party
	 * @param playerStorePercent the most a clan pays at a real player's store, in percent of the town trader's price
	 * @param shareGear whether outgrown gear goes to the clan warehouse for a clanmate and members are handed pieces from it
	 * @param craftBuyAfterMs how long a craft gathers materials before the treasury buys what is still missing
	 * @param handOutsPerPass the most pieces a clan hands out in one pass
	 * @param retryMs how long a goal that was dropped unreached (or a raid that failed) is not set again for the same target
	 */
	public record Settings(int goalsMin, int goalsMax, long staleMs, double treasuryPercent, double raidOutsiderPercent, double playerStorePercent, boolean shareGear, long craftBuyAfterMs, int handOutsPerPass, long retryMs)
	{
	}

	/** The agreed values (user, 2026-10-29): 1 to 3 goals by ambition, a stalled goal dropped after 3 days, at most half outsiders, 30% of the treasury, 1.2 times the trader price. */
	public static final Settings DEFAULTS = new Settings(1, 3, 3L * 86_400_000L, 30.0, 50.0, 120.0, true, 86_400_000L, 5, 2L * 86_400_000L);

	private ClanGoals()
	{
	}

	/**
	 * @param ambition the clan level the clan aims for (one of {@link ClanRules#AMBITIONS})
	 * @param settings the settings
	 * @return how many goals its leader keeps at a time: the least for the lowest ambition, the most for the top one
	 */
	public static int goalCount(int ambition, Settings settings)
	{
		int index = 0;
		for (int i = 0; i < ClanRules.AMBITIONS.length; i++)
		{
			if (ambition >= ClanRules.AMBITIONS[i])
			{
				index = i;
			}
		}
		final int low = Math.max(0, Math.min(settings.goalsMin(), settings.goalsMax()));
		final int high = Math.max(low, settings.goalsMax());
		final int steps = ClanRules.AMBITIONS.length - 1;
		return low + (int) Math.round(((high - low) * (double) index) / steps);
	}

	/** @return whether the goal has stood too long without being reached */
	public static boolean stale(Goal goal, long now, Settings settings)
	{
		return (now - goal.setAt()) > settings.staleMs();
	}

	/**
	 * @param treasury the adena in the clan warehouse
	 * @param reserve what the next level-up needs (0 when the clan is at its ambition)
	 * @param settings the settings
	 * @return what one goal may spend: its share of the treasury, never what the next level-up needs
	 */
	public static long budget(long treasury, long reserve, Settings settings)
	{
		final long share = (long) Math.floor((Math.max(0L, treasury) * Math.max(0.0, settings.treasuryPercent())) / 100.0);
		return Math.max(0L, Math.min(share, treasury - Math.max(0L, reserve)));
	}

	/**
	 * @param traderPrice what the town trader pays for one
	 * @param settings the settings
	 * @return the most a clan pays for one at a real player's store (0 when the item has no trader price: it buys none there)
	 */
	public static long fairCap(long traderPrice, Settings settings)
	{
		return (traderPrice <= 0L) ? 0L : (long) Math.floor((traderPrice * Math.max(0.0, settings.playerStorePercent())) / 100.0);
	}

	/** Where a clan can buy an item. */
	public enum Source
	{
		/** A real player's private store (online or offline trade), at its price but never above the fair price. */
		PLAYER_STORE,
		/** The town stock the bots' stores sell, at what a bot pays another for stock. */
		TOWN_STOCK,
		/** An NPC shop, or another player's listing as a bot buys it. */
		SHOP
	}

	/**
	 * Someone who sells the item.
	 * @param source where
	 * @param unitPrice what one costs
	 * @param count how many it has
	 * @param where the store's owner (its object id), or the town, for the buyer to find it again
	 */
	public record Seller(Source source, long unitPrice, long count, Object where)
	{
	}

	/**
	 * @param sellers who sells the item
	 * @param count how many the clan wants
	 * @param budget the most it may spend
	 * @param fairCap the most it pays one at a real player's store
	 * @return the sellers it buys from, cheapest first, with how many from each; empty when the budget does not cover the whole count
	 */
	public static List<Seller> cheapest(List<Seller> sellers, long count, long budget, long fairCap)
	{
		final List<Seller> sorted = new ArrayList<>();
		for (Seller seller : sellers)
		{
			if ((seller.count() > 0L) && (seller.unitPrice() > 0L) && ((seller.source() != Source.PLAYER_STORE) || (seller.unitPrice() <= fairCap)))
			{
				sorted.add(seller);
			}
		}
		sorted.sort(Comparator.comparingLong(Seller::unitPrice).thenComparing(Seller::source));
		final List<Seller> picked = new ArrayList<>();
		long left = count;
		long cost = 0L;
		for (Seller seller : sorted)
		{
			if (left <= 0L)
			{
				break;
			}
			final long take = Math.min(left, seller.count());
			final long part = total(seller.unitPrice(), take);
			if ((part < 0L) || (cost > (Long.MAX_VALUE - part)))
			{
				return List.of(); // a price no purse holds (FPC-369)
			}
			cost += part;
			picked.add(new Seller(seller.source(), seller.unitPrice(), take, seller.where()));
			left -= take;
		}
		return ((left > 0L) || (cost > budget) || (cost > Integer.MAX_VALUE)) ? List.of() : picked; // a warehouse adena stack is an int
	}

	/** @return the price of this many at this unit price, or -1 when it does not fit in a long */
	public static long total(long unitPrice, long count)
	{
		try
		{
			return Math.multiplyExact(unitPrice, count);
		}
		catch (ArithmeticException e)
		{
			return -1L;
		}
	}

	/**
	 * @param members the clan members in the party
	 * @param outsiders the other bots in it
	 * @param settings the settings
	 * @return whether a clan raid may go with this party: at least one clan member and no more outsiders than allowed
	 */
	public static boolean raidMix(int members, int outsiders, Settings settings)
	{
		final int size = members + outsiders;
		return (members > 0) && ((outsiders * 100.0) <= (size * Math.max(0.0, settings.raidOutsiderPercent())));
	}

	/**
	 * The clans' goals and logs, as the clan book keeps them. Thread safe.
	 */
	public static final class Ledger
	{
		static final String GOAL = "goal";
		static final String LOG = "log";
		static final String REST = "rest";

		private final Map<Integer, List<Goal>> _goals = new LinkedHashMap<>();
		private final Map<Integer, Deque<LogLine>> _logs = new LinkedHashMap<>();
		private final Map<String, Long> _resting = new LinkedHashMap<>(); // clan|kind|target|forBot -> not set again before (FPC-371)
		private boolean _dirty;

		/** Remembers a goal that was dropped unreached, so the leader picks another for a while. */
		public synchronized void rest(int clanId, Goal goal, long until)
		{
			_resting.put(restKey(clanId, goal.kind(), goal.target(), goal.forBot()), until);
			_dirty = true;
		}

		/** @return whether a goal of this kind, target and member was dropped lately and is not set again yet */
		public synchronized boolean resting(int clanId, Kind kind, int target, long forBot, long now)
		{
			final Long until = _resting.get(restKey(clanId, kind, target, forBot));
			return (until != null) && (until > now);
		}

		private static String restKey(int clanId, Kind kind, int target, long forBot)
		{
			return clanId + "|" + kind.name() + "|" + target + "|" + forBot;
		}

		/** @return a copy of the clan's goals, oldest first */
		public synchronized List<Goal> goals(int clanId)
		{
			final List<Goal> goals = _goals.get(clanId);
			return (goals == null) ? List.of() : List.copyOf(goals);
		}

		/** Replaces the clan's goals. */
		public synchronized void setGoals(int clanId, List<Goal> goals)
		{
			final List<Goal> old = _goals.get(clanId);
			if ((old == null) ? goals.isEmpty() : old.equals(goals))
			{
				return;
			}
			if (goals.isEmpty())
			{
				_goals.remove(clanId);
			}
			else
			{
				_goals.put(clanId, new ArrayList<>(goals));
			}
			_dirty = true;
		}

		/** Adds a line to the clan log; the oldest goes once it holds {@link #LOG_SIZE}. */
		public synchronized void log(int clanId, long at, String text)
		{
			final Deque<LogLine> log = _logs.computeIfAbsent(clanId, id -> new ArrayDeque<>());
			log.addLast(new LogLine(at, clean(text)));
			while (log.size() > LOG_SIZE)
			{
				log.removeFirst();
			}
			_dirty = true;
		}

		/** @return the clan log, oldest first */
		public synchronized List<LogLine> log(int clanId)
		{
			final Deque<LogLine> log = _logs.get(clanId);
			return (log == null) ? List.of() : List.copyOf(log);
		}

		/** Forgets a clan that is gone. */
		public synchronized void remove(int clanId)
		{
			_dirty |= (_goals.remove(clanId) != null) | (_logs.remove(clanId) != null) | _resting.keySet().removeIf(key -> key.startsWith(clanId + "|"));
		}

		public synchronized boolean dirty()
		{
			return _dirty;
		}

		public synchronized void saved()
		{
			_dirty = false;
		}

		/** @param text the book's text so far; the goals and logs are added as {@code goal|...} and {@code log|...} lines */
		public synchronized void encode(StringBuilder text)
		{
			for (Map.Entry<Integer, List<Goal>> clan : _goals.entrySet())
			{
				for (Goal g : clan.getValue())
				{
					text.append(GOAL).append('|').append(clan.getKey()).append('|').append(g.kind().name()).append('|').append(g.target()).append('|').append(g.item()).append('|').append(g.forBot()).append('|').append(g.setAt()).append('|').append(g.progress()).append('|').append(g.need()).append('\n');
				}
			}
			for (Map.Entry<Integer, Deque<LogLine>> clan : _logs.entrySet())
			{
				for (LogLine line : clan.getValue())
				{
					text.append(LOG).append('|').append(clan.getKey()).append('|').append(line.at()).append('|').append(line.text()).append('\n');
				}
			}
			final long now = System.currentTimeMillis();
			for (Map.Entry<String, Long> rest : _resting.entrySet())
			{
				if (rest.getValue() > now) // a rest that is over is not kept
				{
					text.append(REST).append('|').append(rest.getKey()).append('|').append(rest.getValue()).append('\n');
				}
			}
		}

		/** @return whether the line was a goal or a log line (read, or skipped when damaged) */
		public synchronized boolean decode(String[] part)
		{
			if ((part.length == 9) && GOAL.equals(part[0]))
			{
				try
				{
					final int clanId = Integer.parseInt(part[1]);
					_goals.computeIfAbsent(clanId, id -> new ArrayList<>()).add(new Goal(Kind.valueOf(part[2]), Integer.parseInt(part[3]), Integer.parseInt(part[4]), Long.parseLong(part[5]), Long.parseLong(part[6]), Integer.parseInt(part[7]), Integer.parseInt(part[8])));
				}
				catch (RuntimeException e)
				{
					// skipped: a damaged goal is set again by the leader's next pass
				}
				return true;
			}
			if ((part.length == 6) && REST.equals(part[0]))
			{
				try
				{
					_resting.put(restKey(Integer.parseInt(part[1]), Kind.valueOf(part[2]), Integer.parseInt(part[3]), Long.parseLong(part[4])), Long.parseLong(part[5]));
				}
				catch (RuntimeException e)
				{
					// skipped: the goal may be set again sooner
				}
				return true;
			}
			if ((part.length == 4) && LOG.equals(part[0]))
			{
				try
				{
					final Deque<LogLine> log = _logs.computeIfAbsent(Integer.parseInt(part[1]), id -> new ArrayDeque<>());
					log.addLast(new LogLine(Long.parseLong(part[2]), part[3]));
					while (log.size() > LOG_SIZE)
					{
						log.removeFirst();
					}
				}
				catch (RuntimeException e)
				{
					// skipped
				}
				return true;
			}
			return false;
		}

		public synchronized void clear()
		{
			_goals.clear();
			_logs.clear();
			_resting.clear();
			_dirty = false;
		}

		/** @return the text without the book's separators (a bar or a line break would split its line) */
		private static String clean(String text)
		{
			return (text == null) ? "" : text.replace('|', '/').replace('\n', ' ').replace('\r', ' ');
		}
	}
}
