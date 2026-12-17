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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntToLongFunction;
import java.util.function.LongPredicate;
import java.util.function.LongSupplier;
import java.util.function.ToLongBiFunction;

/**
 * The items each town holds, like a back-end auction house. Loot hunters sold to the town trader belongs to the trader
 * ({@link #TRADER}): it paid for it once, so a sale pays no one and the money leaves the bot economy. Other items belong
 * to the bot that put them up (the Merchant's crafts), and what a buyer pays goes to that owner. Items leave through shop
 * sales ({@link #take}), the traders' surplus moving to Giran ({@link #overflow}) and, only while bots keep loot as a
 * value instead of items, the stock clearing ({@link #decay}). With hunters owning their loot (FPC-537), what a hunter
 * brings to town stays its own listing ({@link #hunter}) and is paid when it sells, until it has waited long enough
 * unsold and the trader buys it ({@link #mature}).
 * Pure (no game types), so the standalone test lane covers it.
 */
public final class TownStock
{
	/** The owner id of what the town traders bought: last in id order, so a sale takes the bots' own listings first. */
	public static final long TRADER = Long.MAX_VALUE;

	/**
	 * @param botId a hunting bot
	 * @return the owner id of its own loot listings (FPC-537): its id made negative, so they never mix with what it put up
	 *         as a crafter or a store, and every bot may buy them like the trader's stock
	 */
	public static long hunter(long botId)
	{
		return -botId;
	}

	/**
	 * @param owner a listing's owner
	 * @return the bot its sales pay: a hunter listing's bot, or the owner itself
	 */
	public static long payee(long owner)
	{
		return (owner < 0L) ? -owner : isHeld(owner) ? (owner - HELD_BASE) : owner;
	}

	private static final long HELD_BASE = 1L << 48;

	/**
	 * @param botId a bot
	 * @return the owner id of what is held in a town for that bot alone (FPC-588): what its buy orders brought (materials, gear
	 *         waiting to be picked up) and what it refined. Nobody else buys it, players included.
	 */
	public static long held(long botId)
	{
		return HELD_BASE + botId;
	}

	/** @return whether an owner id holds items for one bot alone ({@link #held}) */
	public static boolean isHeld(long owner)
	{
		return (owner >= HELD_BASE) && (owner != TRADER);
	}

	/**
	 * @param owner a listing's owner
	 * @return whether every bot may buy its items: the trader's stock and the hunters' own loot (not a crafter's piece or a
	 *         store's goods, which are kept for their buyer)
	 */
	public static boolean market(long owner)
	{
		return (owner == TRADER) || (owner < 0L);
	}

	/**
	 * @param town the town the items are in
	 * @param owner the id of the bot they belong to
	 * @param itemId the item
	 * @param count how many
	 */
	public record Listing(String town, long owner, int itemId, long count, long listedAt)
	{
		/** A listing without its listing time (0: a restore lists it as new). */
		public Listing(String town, long owner, int itemId, long count)
		{
			this(town, owner, itemId, count, 0L);
		}
	}

	private record Key(String town, long owner, int itemId)
	{
	}

	private final Map<Key, Long> _listings = new ConcurrentHashMap<>();
	// FPC-701: running totals per town and item, kept with every change to _listings, so a count is one lookup and not a
	// walk over every listing on the server (that walk was most of the server's CPU with a few thousand listings).
	private final Map<String, Map<Integer, Long>> _marketTotals = new ConcurrentHashMap<>(); // what every bot may buy: market owners
	private final Map<String, Map<Integer, Long>> _openTotals = new ConcurrentHashMap<>(); // whoever owns it, held stock left out
	private final Map<Long, Map<Key, Long>> _pendingSales = new HashMap<>();
	private final Set<Key> _changed = new HashSet<>(); // FPC-303: listings changed or emptied since the last save
	private final Map<Key, Long> _listedAt = new HashMap<>(); // FPC-537: when each hunter listing went up, weighted by the counts added
	private volatile LongSupplier _clock = System::currentTimeMillis;

	/** @param clock the time hunter listings go up by (the living clock in the game, a fixed one in tests) */
	public void setClock(LongSupplier clock)
	{
		_clock = clock;
	}

	/**
	 * Adds the items a span of hunting dropped: each item's expected count rounded up or down at random, so small
	 * amounts still add up over many spans.
	 * @param town the town the bot sells in (ignored when null)
	 * @param owner the hunting bot's id
	 * @param perKill item id to expected count per kill
	 * @param kills how many kills the span had
	 * @param random the rounding source
	 * @return item id to how many were added (empty when none)
	 */
	public synchronized Map<Integer, Long> deposit(String town, long owner, Map<Integer, Double> perKill, double kills, Random random)
	{
		final Map<Integer, Long> added = new HashMap<>();
		if ((town == null) || (kills <= 0))
		{
			return added;
		}
		for (Map.Entry<Integer, Double> entry : perKill.entrySet())
		{
			final double expected = entry.getValue() * kills;
			final long whole = (long) expected;
			final long count = whole + ((random.nextDouble() < (expected - whole)) ? 1 : 0);
			if (count > 0)
			{
				add(town, owner, entry.getKey(), count);
				added.merge(entry.getKey(), count, Long::sum);
			}
		}
		return added;
	}

	/**
	 * @param town a town
	 * @param owner the bot the items belong to
	 * @param itemId an item
	 * @param count how many to add
	 */
	public synchronized void add(String town, long owner, int itemId, long count)
	{
		add(town, owner, itemId, count, 0L);
	}

	/**
	 * {@link #add(String, long, int, long)}, for a hunter listing loaded with the time it went up.
	 * @param town a town
	 * @param owner the owner
	 * @param itemId an item
	 * @param count how many to add
	 * @param listedAt when a hunter listing went up, or 0 for now
	 */
	public synchronized void add(String town, long owner, int itemId, long count, long listedAt)
	{
		final Key key = new Key(town, owner, itemId);
		final long before = _listings.getOrDefault(key, 0L);
		put(key, before + count);
		_changed.add(key);
		if ((owner < 0L) && (count > 0L))
		{
			// A listing that grows ages as the average of what it holds, so a hunter's older items still mature on time.
			final long at = (listedAt > 0L) ? listedAt : _clock.getAsLong();
			final Long old = _listedAt.get(key);
			_listedAt.put(key, ((old == null) || (before <= 0L)) ? at : (old + Math.round((at - old) * ((double) count / (before + count)))));
		}
	}

	/** Takes a listing out, with the time it went up. */
	private void drop(Key key)
	{
		final Long old = _listings.remove(key);
		if (old != null)
		{
			track(key, -old);
		}
		_listedAt.remove(key);
	}

	/** Sets a listing's count, keeping the town totals in step (FPC-701). Called under this stock's monitor. */
	private void put(Key key, long count)
	{
		final Long old = _listings.put(key, count);
		track(key, count - ((old == null) ? 0L : old));
	}

	/** Moves the town totals of a listing's item by a change of its count (FPC-701). */
	private void track(Key key, long delta)
	{
		if (delta == 0L)
		{
			return;
		}
		if (market(key.owner()))
		{
			addTotal(_marketTotals, key, delta);
		}
		if (!isHeld(key.owner()))
		{
			addTotal(_openTotals, key, delta);
		}
	}

	private static void addTotal(Map<String, Map<Integer, Long>> totals, Key key, long delta)
	{
		final Map<Integer, Long> town = totals.computeIfAbsent(key.town(), name -> new ConcurrentHashMap<>());
		town.compute(key.itemId(), (id, total) ->
		{
			final long sum = ((total == null) ? 0L : total) + delta;
			return (sum == 0L) ? null : sum;
		});
	}

	/**
	 * @param town a town
	 * @param owner the owner
	 * @param itemId an item
	 * @return when a hunter listing went up (now when it is not up yet), or 0 for any other owner
	 */
	public synchronized long listedAt(String town, long owner, int itemId)
	{
		return (owner < 0L) ? _listedAt.getOrDefault(new Key(town, owner, itemId), _clock.getAsLong()) : 0L;
	}

	/** Reserves a deposit without exposing it to buyers or independent stock saves. */
	public synchronized void stageSale(long botId, String town, int itemId, long count)
	{
		stageSale(botId, town, TRADER, itemId, count);
	}

	/** {@link #stageSale(long, String, int, long)} for an owner: the trader, or the seller's own hunter listing (FPC-537). */
	public synchronized void stageSale(long botId, String town, long owner, int itemId, long count)
	{
		_pendingSales.computeIfAbsent(botId, id -> new HashMap<>()).merge(new Key(town, owner, itemId), count, Long::sum);
	}

	/** The seller's uncommitted quantity, for its bot-row transaction. */
	public synchronized long pendingSale(long botId, String town, int itemId)
	{
		return pendingSale(botId, town, TRADER, itemId);
	}

	/** {@link #pendingSale(long, String, int)} for an owner. */
	public synchronized long pendingSale(long botId, String town, long owner, int itemId)
	{
		return _pendingSales.getOrDefault(botId, Map.of()).getOrDefault(new Key(town, owner, itemId), 0L);
	}

	/**
	 * @return the owners a seller's uncommitted deposits of an item in a town go to (the trader, its own listing, a buyer's
	 *         order), for its bot-row transaction
	 */
	public synchronized Set<Long> pendingOwners(long botId, String town, int itemId)
	{
		final Set<Long> owners = new HashSet<>();
		for (Key key : _pendingSales.getOrDefault(botId, Map.of()).keySet())
		{
			if (key.town().equals(town) && (key.itemId() == itemId))
			{
				owners.add(key.owner());
			}
		}
		return owners;
	}

	/** Published stock plus every seller's reserved deposits, for trader caps. */
	public synchronized long reservedCount(String town, int itemId)
	{
		long count = count(town, itemId);
		for (Map<Key, Long> pending : _pendingSales.values())
		{
			for (Map.Entry<Key, Long> entry : pending.entrySet())
			{
				if (entry.getKey().town().equals(town) && (entry.getKey().itemId() == itemId))
				{
					count += entry.getValue();
				}
			}
		}
		return count;
	}

	/** Called under this stock's monitor, only after the seller transaction commits. */
	public synchronized void commitSales(long botId)
	{
		final Map<Key, Long> pending = _pendingSales.remove(botId);
		if (pending != null)
		{
			pending.forEach((key, count) -> add(key.town(), key.owner(), key.itemId(), count));
		}
	}

	/**
	 * Takes items out of a town for a sale, from the owners in id order.
	 * @param town a town
	 * @param itemId an item
	 * @param count how many
	 * @return what was taken, by owner, or null when the town holds fewer than that (nothing is taken then)
	 */
	/** Told of every item a buyer takes out of the stock (FPC-538: the market prices count sales). */
	public interface SaleListener
	{
		void sold(int itemId, long count);
	}

	private volatile SaleListener _saleListener;

	/** @param listener told of every sale ({@link #take(String, int, long)} and {@link #takeMarket}), or null */
	public void setSaleListener(SaleListener listener)
	{
		_saleListener = listener;
	}

	private List<Listing> sold(List<Listing> taken, int itemId, long count)
	{
		final SaleListener listener = _saleListener;
		if ((taken != null) && (listener != null))
		{
			listener.sold(itemId, count);
		}
		return taken;
	}

	public synchronized List<Listing> take(String town, int itemId, long count)
	{
		if ((count < 1) || (count(town, itemId) < count))
		{
			return null;
		}
		final List<Listing> taken = new ArrayList<>();
		long left = count;
		for (Listing listing : listings())
		{
			if (!listing.town().equals(town) || (listing.itemId() != itemId) || isHeld(listing.owner()))
			{
				continue; // what is held for one bot is not for sale (FPC-588)
			}
			final long part = Math.min(left, listing.count());
			final Key key = new Key(town, listing.owner(), itemId);
			final long at = _listedAt.getOrDefault(key, 0L); // kept, so a restore keeps the listing's age (FPC-589)
			if (part >= listing.count())
			{
				drop(key);
			}
			else
			{
				put(key, listing.count() - part);
			}
			_changed.add(key);
			taken.add(new Listing(town, listing.owner(), itemId, part, at));
			left -= part;
			if (left == 0)
			{
				break;
			}
		}
		return sold(taken, itemId, count);
	}

	/**
	 * @param town a town
	 * @param itemId an item
	 * @return how many of it every bot may buy there: the trader's stock and the hunters' own loot
	 */
	public long marketCount(String town, int itemId)
	{
		return _marketTotals.getOrDefault(town, Map.of()).getOrDefault(itemId, 0L); // FPC-701: one lookup, not a walk over every listing
	}

	/**
	 * @param town a town
	 * @return item to how many every bot may buy there ({@link #marketCount} for each item the town has), a copy
	 */
	public Map<Integer, Long> marketItems(String town)
	{
		return new TreeMap<>(_marketTotals.getOrDefault(town, Map.of()));
	}

	/**
	 * Takes items every bot may buy out of a town: the hunters' listings first, the longest waiting first, then the
	 * trader's stock. A crafter's piece or a store's goods are never taken.
	 * @param town a town
	 * @param itemId an item
	 * @param count how many
	 * @return what was taken, by owner, or null when the town holds fewer than that for sale (nothing is taken then)
	 */
	public synchronized List<Listing> takeMarket(String town, int itemId, long count)
	{
		if ((count < 1) || (marketCount(town, itemId) < count))
		{
			return null;
		}
		final List<Listing> open = new ArrayList<>();
		for (Listing listing : listings())
		{
			if (market(listing.owner()) && listing.town().equals(town) && (listing.itemId() == itemId))
			{
				open.add(listing);
			}
		}
		open.sort(Comparator.comparingLong((Listing listing) -> (listing.owner() == TRADER) ? Long.MAX_VALUE : _listedAt.getOrDefault(new Key(town, listing.owner(), itemId), 0L)).thenComparingLong(Listing::owner));
		final List<Listing> taken = new ArrayList<>();
		long left = count;
		for (Listing listing : open)
		{
			final long part = Math.min(left, listing.count());
			final Key key = new Key(town, listing.owner(), itemId);
			final long at = _listedAt.getOrDefault(key, 0L); // kept, so a restore keeps the listing's age (FPC-589)
			if (part >= listing.count())
			{
				drop(key);
			}
			else
			{
				put(key, listing.count() - part);
			}
			_changed.add(key);
			taken.add(new Listing(town, listing.owner(), itemId, part, at));
			left -= part;
			if (left == 0)
			{
				break;
			}
		}
		return sold(taken, itemId, count);
	}

	/**
	 * Hands the hunter listings that waited unsold long enough to the trader (FPC-537): each moves whole into the
	 * trader's stock of its town, and its hunter is paid the trader's price by the caller.
	 * @param now the time
	 * @param ageMs how long a listing waits before the trader buys it
	 * @return the listings that moved, so their hunters can be paid
	 */
	public synchronized List<Listing> mature(long now, long ageMs)
	{
		final List<Listing> moved = new ArrayList<>();
		for (Listing listing : listings())
		{
			if (listing.owner() >= 0L)
			{
				continue;
			}
			final Key key = new Key(listing.town(), listing.owner(), listing.itemId());
			if ((now - _listedAt.getOrDefault(key, now)) < ageMs)
			{
				continue;
			}
			drop(key);
			_changed.add(key);
			add(listing.town(), TRADER, listing.itemId(), listing.count());
			moved.add(listing);
		}
		return moved;
	}

	/**
	 * Takes items one owner has in a town (the Merchant's own crafted piece), never another owner's copies of it.
	 * @param town a town
	 * @param owner the owner
	 * @param itemId an item
	 * @param count how many
	 * @return what was taken, or null when the owner has fewer than that there (nothing is taken then)
	 */
	public synchronized List<Listing> take(String town, long owner, int itemId, long count)
	{
		final Key key = new Key(town, owner, itemId);
		final long have = _listings.getOrDefault(key, 0L);
		if ((count < 1) || (have < count))
		{
			return null;
		}
		final long at = _listedAt.getOrDefault(key, 0L); // kept, so a restore keeps the listing's age (FPC-596, as FPC-589)
		if (have == count)
		{
			drop(key);
		}
		else
		{
			put(key, have - count);
		}
		_changed.add(key);
		return new ArrayList<>(List.of(new Listing(town, owner, itemId, count, at)));
	}

	/**
	 * Removes a share of every listing, as the town clearing out its unsold goods: each listing loses its count times
	 * the fraction, rounded up or down at random.
	 * @param fraction the share to remove (0 to 1)
	 * @param random the rounding source
	 * @return what was removed, so the owners can be paid for it
	 */
	public synchronized List<Listing> decay(double fraction, Random random)
	{
		return decay(fraction, random, Set.of());
	}

	/**
	 * {@link #decay(double, Random)}, leaving some items alone (a Merchant's shots stay on sale until they sell).
	 * @param fraction the share to remove (0 to 1)
	 * @param random the rounding source
	 * @param keep item ids that are not cleared
	 * @return what was removed, so the owners can be paid for it
	 */
	public synchronized List<Listing> decay(double fraction, Random random, Set<Integer> keep)
	{
		final List<Listing> removed = new ArrayList<>();
		for (Listing listing : listings())
		{
			if (keep.contains(listing.itemId()))
			{
				continue;
			}
			final double expected = listing.count() * Math.max(0.0, Math.min(1.0, fraction));
			final long whole = (long) expected;
			final long count = Math.min(listing.count(), whole + ((random.nextDouble() < (expected - whole)) ? 1 : 0));
			if (count < 1)
			{
				continue;
			}
			final Key key = new Key(listing.town(), listing.owner(), listing.itemId());
			if (count == listing.count())
			{
				drop(key);
			}
			else
			{
				put(key, listing.count() - count);
			}
			_changed.add(key);
			removed.add(new Listing(listing.town(), listing.owner(), listing.itemId(), count));
		}
		return removed;
	}

	/**
	 * One move of trader stock to the overflow town.
	 * @param from the town it left
	 * @param itemId the item
	 * @param count how many
	 */
	public record Transfer(String from, int itemId, long count)
	{
	}

	/**
	 * Moves the traders' surplus to the overflow town (Giran) in one step: a town keeps its reserve of an item, counting
	 * every owner's copies, and only trader stock above it moves, up to the room the overflow town has left under its
	 * cap. What leaves a town is exactly what the overflow town gains; nobody is paid, and nothing moves back. The
	 * biggest surplus goes first, so a full overflow town takes from the towns that hold the most.
	 * @param hub the overflow town
	 * @param reserve how many of an item a town keeps (town, item id)
	 * @param hubCap how many of an item the overflow town may hold
	 * @return what moved
	 */
	public synchronized List<Transfer> overflow(String hub, ToLongBiFunction<String, Integer> reserve, IntToLongFunction hubCap)
	{
		final List<Transfer> surplus = new ArrayList<>();
		for (Listing listing : listings())
		{
			if ((listing.owner() != TRADER) || listing.town().equals(hub))
			{
				continue;
			}
			final long over = Math.min(listing.count(), count(listing.town(), listing.itemId()) - Math.max(0L, reserve.applyAsLong(listing.town(), listing.itemId())));
			if (over > 0)
			{
				surplus.add(new Transfer(listing.town(), listing.itemId(), over));
			}
		}
		surplus.sort(Comparator.comparingLong(Transfer::count).reversed().thenComparing(Transfer::from).thenComparingInt(Transfer::itemId));
		final List<Transfer> moved = new ArrayList<>();
		for (Transfer transfer : surplus)
		{
			final long count = Math.min(transfer.count(), hubCap.applyAsLong(transfer.itemId()) - count(hub, transfer.itemId()));
			if ((count > 0) && (take(transfer.from(), TRADER, transfer.itemId(), count) != null))
			{
				add(hub, TRADER, transfer.itemId(), count);
				moved.add(new Transfer(transfer.from(), transfer.itemId(), count));
			}
		}
		return moved;
	}

	/** The lowest level of each grade (none, D, C, B, A, S), as in the game. */
	private static final int[] GRADE_LEVELS =
	{
		1,
		20,
		40,
		52,
		61,
		76
	};

	/**
	 * Whether hunters of a level range can use an item of a grade: no grade always (materials, recipes); a grade when
	 * its levels (up to the next grade's) overlap the range.
	 * @param grade the grade (0 none, 1 D up to 5 S)
	 * @param levels {lowest, highest} hunter level, or null when no hunters sell there
	 * @return whether it is worth keeping there
	 */
	public static boolean gradeFits(int grade, int[] levels)
	{
		if (grade <= 0)
		{
			return true;
		}
		if (levels == null)
		{
			return false;
		}
		final int from = GRADE_LEVELS[Math.min(grade, GRADE_LEVELS.length - 1)];
		final int to = ((grade + 1) < GRADE_LEVELS.length) ? (GRADE_LEVELS[grade + 1] - 1) : Integer.MAX_VALUE;
		return (from <= levels[1]) && (levels[0] <= to);
	}

	/**
	 * Puts back what {@link #take} took, to the same owners.
	 * @param taken the listings it returned
	 */
	public synchronized void restore(List<Listing> taken)
	{
		for (Listing listing : taken)
		{
			add(listing.town(), listing.owner(), listing.itemId(), listing.count(), listing.listedAt()); // with its age, if it had one
		}
	}

	/**
	 * @param town a town
	 * @param itemId an item
	 * @return how many the town holds, whoever owns them
	 */
	public long count(String town, int itemId)
	{
		return _openTotals.getOrDefault(town, Map.of()).getOrDefault(itemId, 0L); // FPC-701: one lookup, not a walk over every listing
	}

	/**
	 * @param town a town
	 * @param owner a bot
	 * @param itemId an item
	 * @return how many of it the bot has in the town
	 */
	public long count(String town, long owner, int itemId)
	{
		return _listings.getOrDefault(new Key(town, owner, itemId), 0L);
	}

	/** @return every listing, in town, owner, item order */
	public List<Listing> listings()
	{
		final List<Listing> all = new ArrayList<>();
		_listings.forEach((key, count) -> all.add(new Listing(key.town(), key.owner(), key.itemId(), count)));
		all.sort(Comparator.comparing(Listing::town).thenComparingLong(Listing::owner).thenComparingInt(Listing::itemId));
		return all;
	}

	/** Counts a sale that did not go through the stock (a hunter selling straight into a buy order), for the market prices (FPC-589). */
	public void noteSale(int itemId, long count)
	{
		final SaleListener listener = _saleListener;
		if ((listener != null) && (count > 0L))
		{
			listener.sold(itemId, count);
		}
	}

	/** @return {@link #totals()} without what is held for one bot ({@link #held}): what buyers may take (FPC-588) */
	public Map<String, Map<Integer, Long>> forSale()
	{
		final Map<String, Map<Integer, Long>> totals = new TreeMap<>();
		_listings.forEach((key, count) ->
		{
			if (!isHeld(key.owner()))
			{
				totals.computeIfAbsent(key.town(), town -> new TreeMap<>()).merge(key.itemId(), count, Long::sum);
			}
		});
		return totals;
	}

	/** @return item to how many every bot may buy, in all towns together: the trader's stock and the hunters' listings (FPC-589) */
	public Map<Integer, Long> marketItems()
	{
		final Map<Integer, Long> items = new TreeMap<>();
		_listings.forEach((key, count) ->
		{
			if (market(key.owner()))
			{
				items.merge(key.itemId(), count, Long::sum);
			}
		});
		return items;
	}

	/**
	 * @param town a town
	 * @param owner an owner id
	 * @return item to how many that owner has in that town (a bot stall's goods, FPC-593)
	 */
	public Map<Integer, Long> ownerItems(String town, long owner)
	{
		final Map<Integer, Long> items = new TreeMap<>();
		_listings.forEach((key, count) ->
		{
			if ((key.owner() == owner) && key.town().equals(town) && (count > 0L))
			{
				items.merge(key.itemId(), count, Long::sum);
			}
		});
		return items;
	}

	/** @return every owner with stock in a town, held stock left out */
	public Map<String, Set<Long>> owners()
	{
		final Map<String, Set<Long>> owners = new TreeMap<>();
		_listings.forEach((key, count) ->
		{
			if ((count > 0L) && !isHeld(key.owner()))
			{
				owners.computeIfAbsent(key.town(), town -> new java.util.TreeSet<>()).add(key.owner());
			}
		});
		return owners;
	}

	/**
	 * @param botId a bot
	 * @return item to how many is held for that bot alone ({@link #held}), in all towns together
	 */
	public Map<Integer, Long> heldBy(long botId)
	{
		final long owner = held(botId);
		final Map<Integer, Long> items = new TreeMap<>();
		_listings.forEach((key, count) ->
		{
			if (key.owner() == owner)
			{
				items.merge(key.itemId(), count, Long::sum);
			}
		});
		return items;
	}

	/**
	 * Hands what is held for bots that are gone (removed, or lost in a reset) to the town's trader, where every buyer may take it
	 * as before the stock was held (FPC-592). Nothing is paid: the bot and its adena are gone.
	 * @param gone whether a bot id no longer exists
	 * @return what moved
	 */
	public synchronized List<Listing> releaseHeld(LongPredicate gone)
	{
		final List<Listing> moved = new ArrayList<>();
		for (Listing listing : listings())
		{
			if (!isHeld(listing.owner()) || !gone.test(payee(listing.owner())))
			{
				continue;
			}
			final Key key = new Key(listing.town(), listing.owner(), listing.itemId());
			drop(key);
			_changed.add(key);
			add(listing.town(), TRADER, listing.itemId(), listing.count());
			moved.add(listing);
		}
		return moved;
	}

	/** @return each town's items and how many it holds in all, towns and items in order */
	public Map<String, Map<Integer, Long>> totals()
	{
		final Map<String, Map<Integer, Long>> totals = new TreeMap<>();
		_listings.forEach((key, count) -> totals.computeIfAbsent(key.town(), town -> new TreeMap<>()).merge(key.itemId(), count, Long::sum));
		return totals;
	}

	/**
	 * Splits what a buyer paid among the owners of the items taken, by how many of them each owned; the last owner gets
	 * the remainder, so the shares always add up to the total.
	 * @param taken what {@link #take} returned
	 * @param total the adena paid
	 * @return each listing's share, in the same order
	 */
	public static List<Long> shares(List<Listing> taken, long total)
	{
		final long units = taken.stream().mapToLong(Listing::count).sum();
		final List<Long> shares = new ArrayList<>();
		long left = total;
		for (int i = 0; i < taken.size(); i++)
		{
			final long share = (i == (taken.size() - 1)) ? left : ((total * taken.get(i).count()) / units);
			shares.add(share);
			left -= share;
		}
		return shares;
	}

	/**
	 * What a store asks for town stock that an NPC shop also sells: a share of the shop's price, so a player has a reason
	 * to buy it there, but never below what the trader paid (above the vendor's price), so buying it and selling it to an
	 * NPC vendor never pays.
	 * @param shop the NPC shop's price
	 * @param vendor what the NPC vendor pays for one
	 * @param traderPercent what the trader paid, in percent of the vendor price
	 * @param share the share of the shop's price asked (0.7 to 0.9 by default)
	 * @return the unit price
	 */
	public static long shopListPrice(long shop, long vendor, int traderPercent, double share)
	{
		final long paid = Math.max(vendor + 1L, (vendor * traderPercent) / 100L);
		return Math.max(paid, Math.round(shop * share));
	}

	/** Empties the stock (before it is loaded again). */
	public synchronized void clear()
	{
		_listings.clear();
		_marketTotals.clear();
		_openTotals.clear();
		_listedAt.clear();
		_pendingSales.clear();
		_changed.clear();
	}

	/** Empties the stock for good: every listing is marked changed, so the next save deletes its rows. */
	public synchronized void wipe()
	{
		_changed.addAll(_listings.keySet());
		_listings.clear();
		_marketTotals.clear();
		_openTotals.clear();
		_listedAt.clear();
	}

	/** @return whether anything changed since the last save */
	public synchronized boolean dirty()
	{
		return !_changed.isEmpty();
	}

	/** Marks the stock as saved. */
	public synchronized void clean()
	{
		_changed.clear();
	}

	/**
	 * Takes the listings that changed since the last call, for a save. An emptied listing comes back with a count of 0,
	 * so the save deletes its row instead of leaving the old count to be loaded again.
	 * @return the changed listings, with their current counts
	 */
	public synchronized List<Listing> changes()
	{
		final List<Listing> changes = new ArrayList<>();
		for (Key key : _changed)
		{
			changes.add(new Listing(key.town(), key.owner(), key.itemId(), _listings.getOrDefault(key, 0L)));
		}
		_changed.clear();
		return changes;
	}

	/**
	 * Marks listings from {@link #changes()} as changed again, when their save failed.
	 * @param changes the listings that were not saved
	 */
	public synchronized void unsaved(List<Listing> changes)
	{
		for (Listing listing : changes)
		{
			_changed.add(new Key(listing.town(), listing.owner(), listing.itemId()));
		}
	}
}
