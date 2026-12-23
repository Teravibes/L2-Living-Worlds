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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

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
	 * @param allowance what the goal may spend from the treasury over its whole life ({@link #assess}), or -1 before it is set
	 * @param spent what its purchases have cost so far (a purchase that failed or was refunded is not counted)
	 * @param base the treasury when the allowance was last set, to tell substantial new income
	 */
	public record Goal(Kind kind, int target, int item, long forBot, long setAt, int progress, int need, long allowance, long spent, long base)
	{
		/** A goal whose allowance is not set yet. */
		public Goal(Kind kind, int target, int item, long forBot, long setAt, int progress, int need)
		{
			this(kind, target, item, forBot, setAt, progress, need, -1L, 0L, 0L);
		}

		/** @return the same goal with this progress */
		public Goal progressed(int value)
		{
			return new Goal(kind, target, item, forBot, setAt, Math.max(0, Math.min(need, value)), need, allowance, spent, base);
		}

		/** @return the same goal after a purchase that cost this much */
		public Goal spending(long cost)
		{
			return (cost <= 0L) ? this : new Goal(kind, target, item, forBot, setAt, progress, need, allowance, Math.max(0L, spent + cost), base);
		}

		/** @return the same goal with this allowance, set at this treasury */
		public Goal budgeted(long value, long treasury)
		{
			return new Goal(kind, target, item, forBot, setAt, progress, need, Math.max(0L, value), spent, Math.max(0L, treasury));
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
	 * @param raisePercent how much the treasury must grow, in percent of what it held when a goal's allowance was set, before the
	 *            allowance is set again (0: never)
	 */
	public record Settings(int goalsMin, int goalsMax, long staleMs, double treasuryPercent, double raidOutsiderPercent, double playerStorePercent, boolean shareGear, long craftBuyAfterMs, int handOutsPerPass, long retryMs, double raisePercent)
	{
	}

	/**
	 * The agreed values (user, 2026-10-29): 1 to 3 goals by ambition (2 to 3 since FPC-557, user 2026-11-20: a low ambition clan's one goal was its
	 * level-up, which waits days on the treasury, so it never raided), a stalled goal dropped after 3 days, at most half outsiders, 30% of
	 * the treasury over a goal's life, 1.2 times the trader price, the allowance set again once the treasury has doubled.
	 */
	public static final Settings DEFAULTS = new Settings(2, 3, 3L * 86_400_000L, 30.0, 50.0, 120.0, true, 86_400_000L, 5, 2L * 86_400_000L, 100.0);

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
	 * @return what one goal may spend: its share of the treasury that is not held for the next level-up. At most half the treasury is
	 *         held for it (user decision, 2026-11-17, FPC-510): holding the whole cost left a clan below it, a new clan most of all, unable to
	 *         spend on any goal for weeks.
	 */
	public static long budget(long treasury, long reserve, Settings settings)
	{
		final long held = Math.min(Math.max(0L, reserve), Math.max(0L, treasury) / 2L);
		final long free = Math.max(0L, treasury - held);
		return (long) Math.floor((free * Math.max(0.0, settings.treasuryPercent())) / 100.0); // its share of what is not held
	}

	/**
	 * A goal's lifetime allowance (user decision, 2026-10-29): set once, when the goal is new, to its share of the treasury then; set
	 * again only when the treasury has grown substantially since ({@link Settings#raisePercent}), to what it spent plus its share of
	 * the treasury now. A restart keeps both, so it never starts the goal over. A goal that has bought nothing yet (FPC-439) follows its
	 * share of the treasury now, so one set while the treasury was low is not left unable to buy what it waits for once the treasury holds
	 * enough.
	 * @param goal the goal
	 * @param treasury the adena in the clan warehouse now
	 * @param reserve what the next level-up needs
	 * @param settings the settings
	 * @return the goal with its allowance set or raised, or the same goal
	 */
	public static Goal assess(Goal goal, long treasury, long reserve, Settings settings)
	{
		if (goal.allowance() < 0L)
		{
			return goal.budgeted(budget(treasury, reserve, settings), treasury);
		}
		if (goal.spent() <= 0L)
		{
			final long share = budget(treasury, reserve, settings);
			return ((share == goal.allowance()) && (treasury == goal.base())) ? goal : goal.budgeted(share, treasury);
		}
		if (!raiseDue(goal.base(), treasury, settings))
		{
			return goal;
		}
		final long share = budget(treasury, reserve, settings);
		final long raised = (goal.spent() > (Long.MAX_VALUE - share)) ? Long.MAX_VALUE : (goal.spent() + share);
		return goal.budgeted(Math.max(goal.allowance(), raised), treasury);
	}

	/** @return whether the treasury has grown enough since the allowance was set to set it again */
	public static boolean raiseDue(long base, long treasury, Settings settings)
	{
		if ((settings.raisePercent() <= 0.0) || (treasury <= base))
		{
			return false;
		}
		return ((double) treasury - base) >= Math.max(1.0, (Math.max(0L, base) * settings.raisePercent()) / 100.0);
	}

	/**
	 * @return what the goal may still spend on its next purchase: what is left of its allowance, and never more than its share of the
	 *         real treasury now or what the next level-up needs (both checked again before every purchase)
	 */
	public static long spendable(Goal goal, long treasury, long reserve, Settings settings)
	{
		if (goal.allowance() < 0L)
		{
			return 0L;
		}
		return Math.max(0L, Math.min(goal.allowance() - goal.spent(), budget(treasury, reserve, settings)));
	}

	/**
	 * How much a leader leans toward a kind of goal (user decision, 2026-10-29: from its own traits, no other personality model):
	 * an ambitious leader raises the clan's level, a sociable one gears its members, a loyal one has a clanmate crafted for, an
	 * aggressive one raids. Every kind keeps some weight, so any leader may set any viable goal.
	 * @return the weight, above 0
	 */
	public static double weight(Kind kind, BotTraits traits)
	{
		final BotTraits t = (traits == null) ? new BotTraits(50, 50, 50, 50) : traits;
		switch (kind)
		{
			case LEVEL:
			{
				return 1.0 + (t.ambition() / 50.0);
			}
			case GEAR:
			{
				return 1.0 + (t.sociability() / 50.0);
			}
			case CRAFT:
			{
				return 1.0 + (t.loyalty() / 50.0);
			}
			default:
			{
				return 0.5 + (t.aggression() / 40.0);
			}
		}
	}

	/**
	 * @param kinds the kinds of goal that are viable now
	 * @param traits the leader's traits
	 * @param roll a random number from 0 (inclusive) to 1 (exclusive)
	 * @return the index of the kind picked, each in proportion to its {@link #weight}, or -1 when there is none
	 */
	public static int weightedPick(List<Kind> kinds, BotTraits traits, double roll)
	{
		double total = 0.0;
		for (Kind kind : kinds)
		{
			total += weight(kind, traits);
		}
		double left = Math.max(0.0, Math.min(roll, 0.999_999)) * total;
		for (int i = 0; i < kinds.size(); i++)
		{
			left -= weight(kinds.get(i), traits);
			if (left < 0.0)
			{
				return i;
			}
		}
		return kinds.isEmpty() ? -1 : (kinds.size() - 1);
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
		static final String SHARE = "share";
		static final String LENT = "lent";
		static final String CLAN_GEAR = "clan"; // FPC-822: a mark that is the clan's own gear (raid loot), written since the ledger tells the two apart

		private final Map<Integer, List<Goal>> _goals = new LinkedHashMap<>();
		private final Map<Integer, Deque<LogLine>> _logs = new LinkedHashMap<>();
		private final Map<String, Long> _resting = new LinkedHashMap<>(); // clan|kind|target|forBot -> not set again before (FPC-371)
		private final Map<Integer, Set<Integer>> _shared = new LinkedHashMap<>(); // clan -> warehouse object ids the clan may hand out
		private final Map<Integer, Set<Integer>> _lent = new LinkedHashMap<>(); // clan -> the marked ids that are players' deposits, lent while the leader shares gear (FPC-805)
		private boolean _dirty;

		/**
		 * Marks a warehouse item as the clan's to hand out (user decision, 2026-10-29): a member's outgrown piece or one the treasury
		 * bought. Anything not marked (a player's deposit, or an item whose origin is not known) is never handed out automatically.
		 */
		public synchronized void share(int clanId, int objectId)
		{
			if (_shared.computeIfAbsent(clanId, id -> new LinkedHashSet<>()).add(objectId))
			{
				_dirty = true;
			}
			// FPC-822: a mark from an older ledger (it could be a player's deposit) that is marked as the clan's gear again is proven clan gear.
			final Set<Integer> lent = _lent.get(clanId);
			if ((lent != null) && lent.remove(objectId))
			{
				if (lent.isEmpty())
				{
					_lent.remove(clanId);
				}
				_dirty = true;
			}
		}

		/**
		 * Marks a player's deposit as the clan's to hand out while the leader shares the warehouse gear (FPC-805). Unlike {@link #share},
		 * the mark is lent: {@link #unlendAll} takes it back when the leader turns sharing off. A piece already marked stays as it is.
		 */
		public synchronized void lend(int clanId, int objectId)
		{
			if (_shared.computeIfAbsent(clanId, id -> new LinkedHashSet<>()).add(objectId))
			{
				_lent.computeIfAbsent(clanId, id -> new LinkedHashSet<>()).add(objectId);
				_dirty = true;
			}
		}

		/** Takes back every lent mark of the clan: its players' deposits are no longer handed out (sharing turned off). */
		public synchronized void unlendAll(int clanId)
		{
			final Set<Integer> lent = _lent.remove(clanId);
			if ((lent == null) || lent.isEmpty())
			{
				return;
			}
			_dirty = true;
			final Set<Integer> shared = _shared.get(clanId);
			if (shared != null)
			{
				shared.removeAll(lent);
				if (shared.isEmpty())
				{
					_shared.remove(clanId);
				}
			}
		}

		/** Forgets a marked item (it left the warehouse). */
		public synchronized void unshare(int clanId, int objectId)
		{
			final Set<Integer> shared = _shared.get(clanId);
			if ((shared != null) && shared.remove(objectId))
			{
				_dirty = true;
				if (shared.isEmpty())
				{
					_shared.remove(clanId);
				}
			}
			final Set<Integer> lent = _lent.get(clanId);
			if ((lent != null) && lent.remove(objectId) && lent.isEmpty())
			{
				_lent.remove(clanId);
			}
		}

		/** @return whether the clan may hand out this warehouse item */
		public synchronized boolean shared(int clanId, int objectId)
		{
			final Set<Integer> shared = _shared.get(clanId);
			return (shared != null) && shared.contains(objectId);
		}

		/** Keeps the marks of the items still in the warehouse only (one taken out by a player, or destroyed, loses its mark). */
		public synchronized void keepShared(int clanId, Set<Integer> present)
		{
			final Set<Integer> shared = _shared.get(clanId);
			if ((shared != null) && shared.retainAll(present))
			{
				_dirty = true;
				if (shared.isEmpty())
				{
					_shared.remove(clanId);
				}
			}
			final Set<Integer> lent = _lent.get(clanId);
			if ((lent != null) && lent.retainAll(present) && lent.isEmpty())
			{
				_lent.remove(clanId);
			}
		}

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
			_dirty |= (_goals.remove(clanId) != null) | (_logs.remove(clanId) != null) | (_shared.remove(clanId) != null) | (_lent.remove(clanId) != null) | _resting.keySet().removeIf(key -> key.startsWith(clanId + "|"));
		}

		public synchronized boolean dirty()
		{
			return _dirty;
		}

		public synchronized void saved()
		{
			_dirty = false;
		}

		/** @param text the book's text so far; the goals, logs, marked items and rests are added as {@code goal|}, {@code log|}, {@code share|} and {@code rest|} lines (a lent mark ends in {@code |lent}) */
		public synchronized void encode(StringBuilder text)
		{
			for (Map.Entry<Integer, List<Goal>> clan : _goals.entrySet())
			{
				for (Goal g : clan.getValue())
				{
					text.append(GOAL).append('|').append(clan.getKey()).append('|').append(g.kind().name()).append('|').append(g.target()).append('|').append(g.item()).append('|').append(g.forBot()).append('|').append(g.setAt()).append('|').append(g.progress()).append('|').append(g.need()).append('|').append(g.allowance()).append('|').append(g.spent()).append('|').append(g.base()).append('\n');
				}
			}
			for (Map.Entry<Integer, Deque<LogLine>> clan : _logs.entrySet())
			{
				for (LogLine line : clan.getValue())
				{
					text.append(LOG).append('|').append(clan.getKey()).append('|').append(line.at()).append('|').append(line.text()).append('\n');
				}
			}
			for (Map.Entry<Integer, Set<Integer>> clan : _shared.entrySet())
			{
				final Set<Integer> lent = _lent.getOrDefault(clan.getKey(), Set.of());
				for (int objectId : clan.getValue())
				{
					text.append(SHARE).append('|').append(clan.getKey()).append('|').append(objectId).append('|').append(lent.contains(objectId) ? LENT : CLAN_GEAR).append('\n');
				}
			}
			final long now = LivingClock.now(); // the rests are set on the living clock (ClanGoalDirector)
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
			if (((part.length == 9) || (part.length == 12)) && GOAL.equals(part[0]))
			{
				try
				{
					final int clanId = Integer.parseInt(part[1]);
					final Goal goal = new Goal(Kind.valueOf(part[2]), Integer.parseInt(part[3]), Integer.parseInt(part[4]), Long.parseLong(part[5]), Long.parseLong(part[6]), Integer.parseInt(part[7]), Integer.parseInt(part[8]));
					// A goal saved before allowances (9 parts) gets its allowance on the next pass.
					_goals.computeIfAbsent(clanId, id -> new ArrayList<>()).add((part.length == 9) ? goal : new Goal(goal.kind(), goal.target(), goal.item(), goal.forBot(), goal.setAt(), goal.progress(), goal.need(), Long.parseLong(part[9]), Long.parseLong(part[10]), Long.parseLong(part[11])));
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
			if (((part.length == 3) || (part.length == 4)) && SHARE.equals(part[0]))
			{
				try
				{
					final int clanId = Integer.parseInt(part[1]);
					final int objectId = Integer.parseInt(part[2]);
					_shared.computeIfAbsent(clanId, id -> new LinkedHashSet<>()).add(objectId);
					// FPC-822: a three part mark is from a ledger before FPC-805, which could not tell a player's deposit from the clan's gear. It is
					// kept as lent, so turning sharing off takes it back too (it used to stay shared for good); clan gear marked again is proven.
					if ((part.length == 3) || LENT.equals(part[3]))
					{
						_lent.computeIfAbsent(clanId, id -> new LinkedHashSet<>()).add(objectId);
					}
				}
				catch (RuntimeException e)
				{
					// skipped: that item is not handed out (its origin is no longer known)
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
			_shared.clear();
			_lent.clear();
			_dirty = false;
		}

		/** @return the text without the book's separators (a bar or a line break would split its line) */
		private static String clean(String text)
		{
			return (text == null) ? "" : text.replace('|', '/').replace('\n', ' ').replace('\r', ' ');
		}
	}
}
