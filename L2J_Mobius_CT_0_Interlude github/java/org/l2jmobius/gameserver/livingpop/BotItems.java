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
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;
import java.util.TreeSet;

/**
 * The items a living bot holds by id: what it carries and what its warehouse keeps. Saved in the bot's own row, so its
 * items and its adena are written in one statement and can never be saved apart. A stack uses one slot, every piece of an
 * item that does not stack uses one of its own. Pure (no game types), so the standalone test lane covers it.
 *
 * <p>Protected items are given by the caller as a map of item id to how many of it the bot keeps (future gear, the
 * materials its gear order needs). Protection is met from the warehouse first, so what it carries is what it can lose
 * first. Every method takes the bot's items under one lock.
 */
public final class BotItems
{
	/** The item facts the store needs. */
	public interface Catalog
	{
		/**
		 * @param itemId an item
		 * @return what the NPC vendor pays for one (0 when it does not buy it)
		 */
		long vendorPrice(int itemId);

		/**
		 * @param itemId an item
		 * @return whether many of it share one slot
		 */
		boolean stackable(int itemId);

		/**
		 * @param itemId an item
		 * @return what one weighs (0 for nothing, as adena)
		 */
		default long weight(int itemId)
		{
			return 0L;
		}
	}

	/**
	 * What a pickup did.
	 * @param taken how many of the item it took
	 * @param dropped what it left behind to make room (item id to count), empty when it had room
	 */
	public record Pickup(long taken, Map<Integer, Long> dropped)
	{
	}

	/** The town trader a bot sells to on a visit. */
	public interface Market
	{
		/**
		 * @param itemId an item
		 * @return how many more of it the trader buys now (0 once its cap for the item is reached)
		 */
		long room(int itemId);

		/**
		 * @param itemId an item
		 * @return whether only the NPC vendor takes it (no grade junk, supplies the bot has outgrown, items that cannot be traded)
		 */
		boolean vendorOnly(int itemId);
	}

	/**
	 * What a town visit did.
	 * @param stored what moved from the bag into the warehouse (item id to count)
	 * @param sold what it sells to the NPC vendor (item id to count), already taken out of its items
	 * @param traded what it sells to the town trader (item id to count), already taken out of its items
	 * @param unsold what the trader had no room for and the bot keeps to offer again (item id to count, bag and warehouse)
	 * @param full whether protected items stayed in the bag because the warehouse had no room
	 */
	public record Visit(Map<Integer, Long> stored, Map<Integer, Long> sold, Map<Integer, Long> traded, Map<Integer, Long> unsold, boolean full)
	{
	}

	private final TreeMap<Integer, Long> _carried = new TreeMap<>();
	private final TreeMap<Integer, Long> _warehouse = new TreeMap<>();

	/**
	 * @param carried the saved bag ("id:count,id:count"), null or empty for none
	 * @param warehouse the saved warehouse, in the same form
	 * @return the items; a malformed entry is skipped
	 */
	public static BotItems decode(String carried, String warehouse)
	{
		final BotItems items = new BotItems();
		read(carried, items._carried);
		read(warehouse, items._warehouse);
		return items;
	}

	private static void read(String text, Map<Integer, Long> into)
	{
		if ((text == null) || text.isBlank())
		{
			return;
		}
		for (String part : text.split(","))
		{
			final int colon = part.indexOf(':');
			if (colon <= 0)
			{
				continue;
			}
			try
			{
				final int itemId = Integer.parseInt(part.substring(0, colon).trim());
				final long count = Long.parseLong(part.substring(colon + 1).trim());
				if ((itemId > 0) && (count > 0))
				{
					into.merge(itemId, count, Long::sum);
				}
			}
			catch (NumberFormatException e)
			{
				// skip the entry
			}
		}
	}

	private static String write(Map<Integer, Long> items)
	{
		if (items.isEmpty())
		{
			return null;
		}
		final StringBuilder sb = new StringBuilder(items.size() * 10);
		for (Map.Entry<Integer, Long> entry : items.entrySet())
		{
			if (sb.length() > 0)
			{
				sb.append(',');
			}
			sb.append(entry.getKey()).append(':').append(entry.getValue());
		}
		return sb.toString();
	}

	/** @return the bag as saved, null when empty */
	public synchronized String encodeCarried()
	{
		return write(_carried);
	}

	/** @return the warehouse as saved, null when empty */
	public synchronized String encodeWarehouse()
	{
		return write(_warehouse);
	}

	/** @return the bag and the warehouse as saved, read together (each null when empty) */
	public synchronized String[] encode()
	{
		return new String[]
		{
			write(_carried),
			write(_warehouse)
		};
	}

	/** @return a copy of what it carries, by item id */
	public synchronized Map<Integer, Long> carried()
	{
		return new TreeMap<>(_carried);
	}

	/** @return a copy of what its warehouse keeps, by item id */
	public synchronized Map<Integer, Long> warehouse()
	{
		return new TreeMap<>(_warehouse);
	}

	/** @return everything it holds, bag and warehouse together, by item id */
	public synchronized Map<Integer, Long> held()
	{
		final Map<Integer, Long> held = new TreeMap<>(_carried);
		_warehouse.forEach((itemId, count) -> held.merge(itemId, count, Long::sum));
		return held;
	}

	/** @return whether it holds nothing */
	public synchronized boolean isEmpty()
	{
		return _carried.isEmpty() && _warehouse.isEmpty();
	}

	/** @return the slots its bag uses */
	public synchronized int carriedSlots(Catalog catalog)
	{
		return slots(_carried, catalog);
	}

	/** @return the slots its warehouse uses */
	public synchronized int warehouseSlots(Catalog catalog)
	{
		return slots(_warehouse, catalog);
	}

	private static int slots(Map<Integer, Long> items, Catalog catalog)
	{
		long slots = 0;
		for (Map.Entry<Integer, Long> entry : items.entrySet())
		{
			slots += catalog.stackable(entry.getKey()) ? 1L : entry.getValue();
		}
		return (int) Math.min(Integer.MAX_VALUE, slots);
	}

	/** @return how many of an item in the bag are not protected (protection is met from the warehouse first) */
	private long loose(int itemId, Map<Integer, Long> keep)
	{
		final long carried = _carried.getOrDefault(itemId, 0L);
		final long kept = Math.max(0L, keep.getOrDefault(itemId, 0L) - _warehouse.getOrDefault(itemId, 0L));
		return Math.max(0L, carried - kept);
	}

	/**
	 * Picks up loot in the field, within the bag's slots and weight. A stack it already has takes more without a slot.
	 * When the bag is full it leaves behind its least valuable unprotected slot to make room, but only for something worth
	 * more and only when that makes room; with only protected items (or only better ones) in the bag, it leaves the new
	 * item where it lies. A protected item always makes room if unprotected slots can go.
	 * @param itemId the item
	 * @param count how many dropped
	 * @param limit the slots its bag has for loot
	 * @param loadLimit the weight its bag has for loot
	 * @param keep the protected items (item id to how many it keeps)
	 * @param catalog item facts
	 * @return what it took and what it left behind
	 */
	public synchronized Pickup pickUp(int itemId, long count, int limit, long loadLimit, Map<Integer, Long> keep, Catalog catalog)
	{
		final Map<Integer, Long> dropped = new HashMap<>();
		if ((itemId <= 0) || (count <= 0))
		{
			return new Pickup(0L, dropped);
		}
		final boolean stacks = catalog.stackable(itemId);
		final long unit = Math.max(0L, catalog.vendorPrice(itemId));
		final long unitWeight = Math.max(0L, catalog.weight(itemId));
		long taken = 0;
		while (taken < count)
		{
			final long left = count - taken;
			final boolean stacked = stacks && _carried.containsKey(itemId);
			final int free = limit - slots(_carried, catalog);
			final long bySlots = stacked ? left : stacks ? ((free > 0) ? left : 0L) : Math.max(0L, free);
			final long room = loadLimit - load(catalog);
			final long byWeight = (unitWeight <= 0) ? left : Math.max(0L, room / unitWeight);
			final long take = Math.min(left, Math.min(bySlots, byWeight));
			if (take > 0)
			{
				_carried.merge(itemId, take, Long::sum);
				taken += take;
				continue;
			}
			// Full: what one slot of the new item is worth, against the cheapest slot that can go.
			final long wanted = Math.max(0L, keep.getOrDefault(itemId, 0L) - held(itemId));
			final long worth = (wanted > 0) ? Long.MAX_VALUE : (stacks ? saturate(unit, left) : unit);
			final Integer cheapest = cheapestLoose(keep, catalog, itemId);
			if ((cheapest == null) || (slotWorth(cheapest, keep, catalog) >= worth) || !roomAfter(worth, stacked ? 0 : 1, unitWeight, limit, loadLimit, keep, catalog, itemId))
			{
				break;
			}
			final long out = catalog.stackable(cheapest) ? _carried.get(cheapest) : 1L;
			takeOut(_carried, cheapest, out);
			dropped.merge(cheapest, out, Long::sum);
		}
		return new Pickup(taken, dropped);
	}

	/** As {@link #pickUp(int, long, int, long, Map, Catalog)} with no weight limit. */
	public synchronized Pickup pickUp(int itemId, long count, int limit, Map<Integer, Long> keep, Catalog catalog)
	{
		return pickUp(itemId, count, limit, Long.MAX_VALUE, keep, catalog);
	}

	/** @return whether leaving every loose slot worth less than {@code worth} would make room for one more of the item */
	private boolean roomAfter(long worth, int slotNeeded, long unitWeight, int limit, long loadLimit, Map<Integer, Long> keep, Catalog catalog, int except)
	{
		int slots = slots(_carried, catalog);
		long load = load(catalog);
		for (Map.Entry<Integer, Long> entry : _carried.entrySet())
		{
			final int itemId = entry.getKey();
			final long loose = loose(itemId, keep);
			if ((itemId == except) || (loose <= 0) || (slotWorth(itemId, keep, catalog) >= worth))
			{
				continue;
			}
			if (catalog.stackable(itemId))
			{
				if (loose == entry.getValue())
				{
					slots--;
					load -= saturate(Math.max(0L, catalog.weight(itemId)), loose);
				}
			}
			else
			{
				slots -= (int) Math.min(Integer.MAX_VALUE, loose);
				load -= saturate(Math.max(0L, catalog.weight(itemId)), loose);
			}
		}
		return ((slots + slotNeeded) <= limit) && ((load + unitWeight) <= loadLimit);
	}

	/** @return the weight of what its bag holds */
	public synchronized long carriedWeight(Catalog catalog)
	{
		return load(catalog);
	}

	private long load(Catalog catalog)
	{
		long load = 0;
		for (Map.Entry<Integer, Long> entry : _carried.entrySet())
		{
			load = Math.min(Long.MAX_VALUE / 2L, load + saturate(Math.max(0L, catalog.weight(entry.getKey())), entry.getValue()));
		}
		return load;
	}

	/**
	 * @param keep the protected items
	 * @param catalog item facts
	 * @return whether every slot of its bag holds protected items, so a full bag can make no room (false for an empty bag)
	 */
	public synchronized boolean onlyKept(Map<Integer, Long> keep, Catalog catalog)
	{
		return !_carried.isEmpty() && (cheapestLoose(keep, catalog, 0) == null);
	}

	/** @return how many of an item it holds, in the bag and the warehouse */
	public synchronized long held(int itemId)
	{
		return _carried.getOrDefault(itemId, 0L) + _warehouse.getOrDefault(itemId, 0L);
	}

	/** @return the bag slot that is cheapest to lose and wholly unprotected (a whole stack, or one piece), or null */
	private Integer cheapestLoose(Map<Integer, Long> keep, Catalog catalog, int except)
	{
		Integer cheapest = null;
		long cheapestWorth = Long.MAX_VALUE;
		for (Map.Entry<Integer, Long> entry : _carried.entrySet())
		{
			final int itemId = entry.getKey();
			if (itemId == except)
			{
				continue;
			}
			final long loose = loose(itemId, keep);
			// A stack frees its slot only when none of it is protected; a piece frees one with any loose piece.
			if ((loose <= 0) || (catalog.stackable(itemId) && (loose < entry.getValue())))
			{
				continue;
			}
			final long worth = slotWorth(itemId, keep, catalog);
			if ((cheapest == null) || (worth < cheapestWorth))
			{
				cheapest = itemId;
				cheapestWorth = worth;
			}
		}
		return cheapest;
	}

	private long slotWorth(int itemId, Map<Integer, Long> keep, Catalog catalog)
	{
		final long unit = Math.max(0L, catalog.vendorPrice(itemId));
		return catalog.stackable(itemId) ? saturate(unit, _carried.getOrDefault(itemId, 0L)) : unit;
	}

	private static long saturate(long unit, long count)
	{
		return ((count > 0) && (unit > (Long.MAX_VALUE / count))) ? Long.MAX_VALUE : unit * count;
	}

	private static void takeOut(Map<Integer, Long> items, int itemId, long count)
	{
		final long left = items.getOrDefault(itemId, 0L) - count;
		if (left > 0)
		{
			items.put(itemId, left);
		}
		else
		{
			items.remove(itemId);
		}
	}

	/**
	 * Takes items its live character already picked up into the bag. These are never refused, even past the bag's slots:
	 * they were in its real inventory, and the next town visit sorts them.
	 * @param itemId the item
	 * @param count how many
	 */
	public synchronized void takeIn(int itemId, long count)
	{
		if ((itemId > 0) && (count > 0))
		{
			_carried.merge(itemId, count, Long::sum);
		}
	}

	/**
	 * Sets the total held of an item (bag and warehouse together) to what a live character reports it holds, once, so an item that sat in both is not
	 * counted twice: more is taken into the bag, fewer is taken from the bag first and then the warehouse.
	 * @param itemId the item
	 * @param count how many the character holds now
	 */
	public synchronized void setHeld(int itemId, long count)
	{
		final long have = held(itemId);
		if (count > have)
		{
			takeIn(itemId, count - have);
		}
		else if (count < have)
		{
			remove(itemId, have - count);
		}
	}

	/**
	 * Moves copies of an item from the warehouse into the bag (chest keys go with it on the hunt).
	 * @param itemId the item
	 * @param count at most how many
	 * @return how many moved
	 */
	public synchronized long carryOut(int itemId, long count)
	{
		final long move = Math.min(Math.max(0L, count), _warehouse.getOrDefault(itemId, 0L));
		if (move > 0L)
		{
			takeOut(_warehouse, itemId, move);
			_carried.merge(itemId, move, Long::sum);
		}
		return move;
	}

	/**
	 * Takes items out to use them (gear it puts on), from the bag first and then the warehouse.
	 * @param itemId the item
	 * @param count how many
	 * @return whether it had that many (nothing is taken otherwise)
	 */
	/** @return how many of an item its warehouse keeps (not its bag) */
	public synchronized long warehouseCount(int itemId)
	{
		return _warehouse.getOrDefault(itemId, 0L);
	}

	/**
	 * Takes items out of its warehouse only (FPC-886: spare loot it sells at a player's store), never out of its bag.
	 * @return how many it took (0 when the warehouse holds fewer)
	 */
	public synchronized long takeFromWarehouse(int itemId, long count)
	{
		if ((count <= 0) || (_warehouse.getOrDefault(itemId, 0L) < count))
		{
			return 0L;
		}
		takeOut(_warehouse, itemId, count);
		return count;
	}

	/** Puts items back into its warehouse (what did not sell at a player's store, FPC-886). */
	public synchronized void putInWarehouse(int itemId, long count)
	{
		if ((itemId > 0) && (count > 0))
		{
			_warehouse.merge(itemId, count, Long::sum);
		}
	}

	public synchronized boolean remove(int itemId, long count)
	{
		if ((count <= 0) || (held(itemId) < count))
		{
			return false;
		}
		final long fromBag = Math.min(count, _carried.getOrDefault(itemId, 0L));
		takeOut(_carried, itemId, fromBag);
		takeOut(_warehouse, itemId, count - fromBag);
		return true;
	}

	/**
	 * What its unprotected items fetch at the vendor: the adena it counts on once it has sold up in town.
	 * @param keep the protected items
	 * @param catalog item facts
	 * @return the adena
	 */
	public synchronized long worth(Map<Integer, Long> keep, Catalog catalog)
	{
		long worth = 0;
		for (Map.Entry<Integer, Long> entry : held().entrySet())
		{
			final long loose = Math.max(0L, entry.getValue() - keep.getOrDefault(entry.getKey(), 0L));
			worth = Math.min(Long.MAX_VALUE / 2L, worth + saturate(Math.max(0L, catalog.vendorPrice(entry.getKey())), loose));
		}
		return worth;
	}

	/**
	 * A town visit with only the NPC vendor: every unprotected item, in the bag or the warehouse, leaves for sale (the
	 * caller pays for it), and the protected items in the bag go into the warehouse while it has room, the most valuable
	 * first. What does not fit stays in the bag.
	 * @param keep the protected items, checked again by the caller on this visit
	 * @param warehouseLimit the warehouse's slots
	 * @param catalog item facts
	 * @return what moved and what is for sale
	 */
	public synchronized Visit visit(Map<Integer, Long> keep, int warehouseLimit, Catalog catalog)
	{
		return visit(keep, warehouseLimit, catalog, null);
	}

	/**
	 * A town visit. Every unprotected item, in the bag or the warehouse, is sold: vendor-only items to the NPC vendor, the
	 * rest to the town trader while it has room for them (the caller pays for both). What the trader has no room for is
	 * kept to offer again on a later visit. The protected items in the bag then go into the warehouse while it has room,
	 * the most valuable first, and after them the items kept for the trader. Kept trader items that find no room are sold
	 * to the NPC vendor, so only protected items can stay in the bag.
	 * @param keep the protected items, checked again by the caller on this visit
	 * @param warehouseLimit the warehouse's slots
	 * @param catalog item facts
	 * @param market the town trader, or null when there is none (everything unprotected goes to the NPC vendor)
	 * @return what moved and what is for sale
	 */
	public synchronized Visit visit(Map<Integer, Long> keep, int warehouseLimit, Catalog catalog, Market market)
	{
		final Map<Integer, Long> sold = new TreeMap<>();
		final Map<Integer, Long> traded = new TreeMap<>();
		final Map<Integer, Long> unsold = new TreeMap<>();
		final Map<Integer, Long> pulled = new TreeMap<>(); // kept trader copies taken out of the warehouse for the sort
		for (int itemId : new TreeSet<>(held().keySet()))
		{
			final long loose = held(itemId) - Math.min(held(itemId), keep.getOrDefault(itemId, 0L));
			if (loose <= 0)
			{
				continue;
			}
			final boolean vendor = (market == null) || market.vendorOnly(itemId);
			final long trade = vendor ? 0L : Math.min(loose, Math.max(0L, market.room(itemId)));
			final long out = vendor ? loose : trade;
			if (out > 0)
			{
				final long fromBag = Math.min(out, _carried.getOrDefault(itemId, 0L));
				takeOut(_carried, itemId, fromBag);
				takeOut(_warehouse, itemId, out - fromBag);
				(vendor ? sold : traded).put(itemId, out);
			}
			if (loose > out)
			{
				// Kept for the trader: these copies come out of the warehouse for now, so the protected items get its room first.
				final long over = loose - out;
				final long fromWarehouse = Math.min(over, Math.max(0L, _warehouse.getOrDefault(itemId, 0L) - keep.getOrDefault(itemId, 0L)));
				takeOut(_warehouse, itemId, fromWarehouse);
				if (fromWarehouse > 0)
				{
					_carried.merge(itemId, fromWarehouse, Long::sum);
					pulled.put(itemId, fromWarehouse);
				}
				unsold.put(itemId, over);
			}
		}

		// Into the warehouse: first the protected copies in the bag, then the copies kept for the trader.
		final Map<Integer, Long> stored = new TreeMap<>();
		store(inBag(keep, true), warehouseLimit, catalog, stored);
		store(inBag(keep, false), warehouseLimit, catalog, stored);

		// Kept trader items that found no room in the warehouse go to the NPC vendor instead of filling the bag.
		for (Map.Entry<Integer, Long> entry : inBag(keep, false).entrySet())
		{
			takeOut(_carried, entry.getKey(), entry.getValue());
			sold.merge(entry.getKey(), entry.getValue(), Long::sum);
			final long remaining = unsold.getOrDefault(entry.getKey(), 0L) - entry.getValue();
			if (remaining > 0)
			{
				unsold.put(entry.getKey(), remaining);
			}
			else
			{
				unsold.remove(entry.getKey());
			}
		}
		// What went back where it was is no move: only what reached the warehouse from the bag counts as stored.
		final Map<Integer, Long> moved = new TreeMap<>();
		stored.forEach((itemId, count) ->
		{
			if ((count - pulled.getOrDefault(itemId, 0L)) > 0)
			{
				moved.put(itemId, count - pulled.getOrDefault(itemId, 0L));
			}
		});
		return new Visit(moved, sold, traded, unsold, !_carried.isEmpty());
	}

	/**
	 * Splits the bag by protection, which is met from the warehouse first.
	 * @param keep the protected items
	 * @param kept true for the protected copies in the bag, false for the others
	 * @return item id to how many of those copies the bag holds
	 */
	private Map<Integer, Long> inBag(Map<Integer, Long> keep, boolean kept)
	{
		final Map<Integer, Long> part = new TreeMap<>();
		for (Map.Entry<Integer, Long> entry : _carried.entrySet())
		{
			final long protectedTotal = Math.min(held(entry.getKey()), keep.getOrDefault(entry.getKey(), 0L));
			final long protectedHere = Math.min(entry.getValue(), protectedTotal - Math.min(_warehouse.getOrDefault(entry.getKey(), 0L), protectedTotal));
			final long count = kept ? protectedHere : (entry.getValue() - protectedHere);
			if (count > 0)
			{
				part.put(entry.getKey(), count);
			}
		}
		return part;
	}

	/** Moves copies from the bag into the warehouse while it has room, the most valuable first; adds what moved to stored. */
	private void store(Map<Integer, Long> candidates, int warehouseLimit, Catalog catalog, Map<Integer, Long> stored)
	{
		final List<Integer> order = new ArrayList<>(candidates.keySet());
		Collections.sort(order, (a, b) -> Long.compare(saturate(Math.max(0L, catalog.vendorPrice(b)), catalog.stackable(b) ? candidates.get(b) : 1L), saturate(Math.max(0L, catalog.vendorPrice(a)), catalog.stackable(a) ? candidates.get(a) : 1L)));
		for (int itemId : order)
		{
			final long count = Math.min(candidates.get(itemId), _carried.getOrDefault(itemId, 0L));
			final long move;
			if (catalog.stackable(itemId))
			{
				move = (_warehouse.containsKey(itemId) || (slots(_warehouse, catalog) < warehouseLimit)) ? count : 0L;
			}
			else
			{
				move = Math.min(count, Math.max(0L, warehouseLimit - slots(_warehouse, catalog)));
			}
			if (move > 0)
			{
				takeOut(_carried, itemId, move);
				_warehouse.merge(itemId, move, Long::sum);
				stored.merge(itemId, move, Long::sum);
			}
		}
	}

	/**
	 * @param keep the protected items
	 * @param warehouseLimit the warehouse's slots
	 * @param catalog item facts
	 * @return whether a town visit with only the NPC vendor would free bag slots (worked out on a copy; nothing changes)
	 */
	public synchronized boolean visitFrees(Map<Integer, Long> keep, int warehouseLimit, Catalog catalog)
	{
		return visitFrees(keep, warehouseLimit, catalog, null);
	}

	/**
	 * @param keep the protected items
	 * @param warehouseLimit the warehouse's slots
	 * @param catalog item facts
	 * @param market the town trader, or null for none
	 * @return whether a town visit now would free bag slots (it is worked out on a copy; nothing changes)
	 */
	public synchronized boolean visitFrees(Map<Integer, Long> keep, int warehouseLimit, Catalog catalog, Market market)
	{
		final BotItems copy = new BotItems();
		copy._carried.putAll(_carried);
		copy._warehouse.putAll(_warehouse);
		final int before = slots(copy._carried, catalog);
		copy.visit(keep, warehouseLimit, catalog, market);
		return slots(copy._carried, catalog) < before;
	}

	/**
	 * Rolls what a stretch of hunting dropped: each item's expected count rounded up or down at random, so small amounts
	 * still add up over many stretches (the roll the town stock used).
	 * @param perKill item id to expected count per kill
	 * @param kills how many kills
	 * @param random the dice
	 * @return item id to count, without the items that did not drop
	 */
	public static Map<Integer, Long> roll(Map<Integer, Double> perKill, double kills, Random random)
	{
		final Map<Integer, Long> found = new TreeMap<>();
		if (kills <= 0)
		{
			return found;
		}
		for (Map.Entry<Integer, Double> entry : perKill.entrySet())
		{
			final double expected = entry.getValue() * kills;
			final long whole = (long) expected;
			final long count = whole + ((random.nextDouble() < (expected - whole)) ? 1 : 0);
			if (count > 0)
			{
				found.put(entry.getKey(), count);
			}
		}
		return found;
	}
}
