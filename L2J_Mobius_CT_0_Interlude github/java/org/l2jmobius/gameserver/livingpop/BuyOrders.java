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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Predicate;

/**
 * Bots' buy orders (FPC-539, shop economy phase 4): a bot that wants an item posts an order for a count at a price per
 * piece, and the adena for all of it leaves its purse at once and is held here. A hunter that brings the item to town
 * sells into the oldest open order first and is paid from the held adena; what is left of an order when it runs out
 * goes back to the buyer. Crafters also keep refining plans: the raw materials they ordered become the intermediate
 * material (Coke, Steel, Leather) their gear recipe lacks once all of them have arrived.
 * <p>
 * Gear wish orders (FPC-540, shop economy phase 5): a bot that would buy a piece of gear "from another player" (no seller)
 * orders it from the other bots first. Such an order names the gear slot it is for ({@link #gearProduct}); what fills it
 * waits for the buyer to pick it up ({@link #pickups}), and one that runs out unfilled leaves a miss ({@link #missed}), so
 * the buyer falls back to the old way for that piece until the miss runs out too.
 * <p>
 * Players post orders too (FPC-598): a player's buyer id is {@link #playerBuyer} of its character, far above any bot id.
 * Pure (no game types), so the standalone test lane covers it.
 */
public final class BuyOrders
{
	/**
	 * @param id the order's number
	 * @param buyer the bot that posted it
	 * @param town where the items are delivered (into the town stock, under the buyer's own name)
	 * @param itemId the item
	 * @param productId what the buyer wants it for (0 when nothing in particular)
	 * @param count how many it still wants
	 * @param price what it pays for one
	 * @param posted when it went up
	 * @param expires when what is left goes back to the buyer
	 */
	public record Order(long id, long buyer, String town, int itemId, int productId, long count, long price, long posted, long expires)
	{
		/** @return the adena held for what is left of it */
		public long locked()
		{
			return count * price;
		}
	}

	/**
	 * One sale into an order.
	 * @param order the order as it was before the sale
	 * @param count how many were sold into it
	 * @param paid what the seller was paid for them
	 */
	public record Fill(Order order, long count, long paid)
	{
	}

	/**
	 * A crafter's plan to turn raw materials into an intermediate one.
	 * @param crafter the crafter
	 * @param town where the materials arrive and the product goes
	 * @param productId the intermediate material
	 * @param perCraft how many one craft makes
	 * @param ingredients item id to how many one craft takes
	 * @param crafts how many crafts are still to do
	 */
	public record Refine(long crafter, String town, int productId, int perCraft, Map<Integer, Integer> ingredients, long crafts)
	{
	}

	private final Map<Long, Order> _orders = new TreeMap<>(); // by id, so oldest first even after an order is put back
	private final List<Refine> _refines = new ArrayList<>();
	private final Map<Pickup, Long> _pickups = new LinkedHashMap<>(); // FPC-540: filled gear orders waiting for their buyer
	private final Map<Long, Map<Integer, Long>> _missed = new TreeMap<>(); // FPC-540: buyer to piece to until when it buys it the old way
	private long _nextId = 1L;

	/** Where players' buyer ids start (FPC-598): above every bot id, below the town stock's held owners. */
	public static final long PLAYER_BASE = 1L << 40;

	/** @return the buyer id of a player's orders */
	public static long playerBuyer(int objectId)
	{
		return PLAYER_BASE + objectId;
	}

	/** @return whether a buyer is a player */
	public static boolean isPlayer(long buyer)
	{
		return (buyer >= PLAYER_BASE) && (buyer < (PLAYER_BASE << 1));
	}

	/** @return the character a player buyer id stands for */
	public static int playerOf(long buyer)
	{
		return (int) (buyer - PLAYER_BASE);
	}

	/** @return a buyer's open orders, oldest first */
	public synchronized List<Order> ordersOf(long buyer)
	{
		final List<Order> mine = new ArrayList<>();
		for (Order order : _orders.values())
		{
			if (order.buyer() == buyer)
			{
				mine.add(order);
			}
		}
		return mine;
	}

	/**
	 * Takes one open order off the book (its buyer cancels it), so its held adena can go back.
	 * @return the order as it was, or null when it is gone
	 */
	public synchronized Order withdraw(long id)
	{
		return _orders.remove(id);
	}

	/**
	 * Gear a filled order brought, waiting in a town's stock under its buyer's name.
	 * @param buyer the bot
	 * @param town where it waits
	 * @param itemId the piece
	 */
	public record Pickup(long buyer, String town, int itemId)
	{
	}

	/**
	 * @param slot the gear slot's number (0 and up)
	 * @return the product id a gear wish order for that slot carries: negative, so it never clashes with a crafter's product
	 */
	public static int gearProduct(int slot)
	{
		return -1 - Math.max(0, slot);
	}

	/** @return whether an order is a gear wish order */
	public static boolean isGear(Order order)
	{
		return order.productId() < 0;
	}

	/** @return how many open gear wish orders a buyer has for a product (a gear slot, see {@link #gearProduct}) */
	public synchronized long gearOpen(long buyer, int product)
	{
		long total = 0L;
		for (Order order : _orders.values())
		{
			if ((order.buyer() == buyer) && (order.productId() == product))
			{
				total += order.count();
			}
		}
		return total;
	}

	/** @return whether a buyer's gear wish order for a piece ran out unfilled not long ago: it buys that piece the old way for now */
	public synchronized boolean missed(long buyer, int itemId, long now)
	{
		final Map<Integer, Long> mine = _missed.get(buyer);
		final Long until = (mine == null) ? null : mine.get(itemId);
		return (until != null) && (now < until);
	}

	/** Forgets a buyer's miss for a piece (it bought it). */
	public synchronized void forgetMiss(long buyer, int itemId)
	{
		final Map<Integer, Long> mine = _missed.get(buyer);
		if (mine != null)
		{
			mine.remove(itemId);
			if (mine.isEmpty())
			{
				_missed.remove(buyer);
			}
		}
	}

	/** @return a buyer's filled gear waiting to be picked up, in every town */
	public synchronized Map<Pickup, Long> pickups(long buyer)
	{
		final Map<Pickup, Long> mine = new LinkedHashMap<>();
		_pickups.forEach((key, count) ->
		{
			if (key.buyer() == buyer)
			{
				mine.put(key, count);
			}
		});
		return mine;
	}

	/** Marks gear picked up (or found gone): the pickup shrinks by the count and goes when none is left. */
	public synchronized void pickedUp(Pickup pickup, long count)
	{
		final Long had = _pickups.get(pickup);
		if (had == null)
		{
			return;
		}
		if (had <= count)
		{
			_pickups.remove(pickup);
		}
		else
		{
			_pickups.put(pickup, had - count);
		}
	}

	private void addPickup(Order order, long count)
	{
		if (isGear(order) && (count != 0L))
		{
			final Pickup key = new Pickup(order.buyer(), order.town(), order.itemId());
			final long now = _pickups.getOrDefault(key, 0L) + count;
			if (now > 0L)
			{
				_pickups.put(key, now);
			}
			else
			{
				_pickups.remove(key);
			}
		}
	}

	/**
	 * Posts an order. The caller has already taken {@code count * price} from the buyer.
	 * @return the order, or null when the count or price is not positive
	 */
	public synchronized Order post(long buyer, String town, int itemId, int productId, long count, long price, long now, long lifeMs)
	{
		if ((count < 1L) || (price < 1L) || (town == null))
		{
			return null;
		}
		final Order order = new Order(_nextId++, buyer, town, itemId, productId, count, price, now, now + Math.max(1L, lifeMs));
		_orders.put(order.id(), order);
		return order;
	}

	/** @return how many of an item a buyer's open orders still want */
	public synchronized long open(long buyer, int itemId)
	{
		long total = 0L;
		for (Order order : _orders.values())
		{
			if ((order.buyer() == buyer) && (order.itemId() == itemId))
			{
				total += order.count();
			}
		}
		return total;
	}

	/** @return how many of an item all open orders want, a seller's own left out */
	public synchronized long wanted(int itemId, long seller)
	{
		long total = 0L;
		for (Order order : _orders.values())
		{
			if ((order.itemId() == itemId) && (order.buyer() != seller))
			{
				total += order.count();
			}
		}
		return total;
	}

	/**
	 * Sells items into the open orders for them, the oldest first, never into the seller's own.
	 * @param itemId the item
	 * @param count how many the seller offers
	 * @param seller the seller (its own orders are skipped)
	 * @return each sale, in order; together they take at most {@code count}
	 */
	public synchronized List<Fill> fill(int itemId, long count, long seller)
	{
		return fill(itemId, count, seller, order -> true);
	}

	/**
	 * As {@link #fill(int, long, long)}, into the orders the seller accepts only (a player's order priced under what the
	 * trader pays is passed by, FPC-598).
	 */
	public synchronized List<Fill> fill(int itemId, long count, long seller, Predicate<Order> accept)
	{
		final List<Fill> fills = new ArrayList<>();
		long left = count;
		for (Order order : new ArrayList<>(_orders.values()))
		{
			if (left < 1L)
			{
				break;
			}
			if ((order.itemId() != itemId) || (order.buyer() == seller) || !accept.test(order))
			{
				continue;
			}
			final long part = Math.min(left, order.count());
			fills.add(new Fill(order, part, part * order.price()));
			addPickup(order, part);
			left -= part;
			if (part >= order.count())
			{
				_orders.remove(order.id());
			}
			else
			{
				_orders.put(order.id(), new Order(order.id(), order.buyer(), order.town(), order.itemId(), order.productId(), order.count() - part, order.price(), order.posted(), order.expires()));
			}
		}
		return fills;
	}

	/** @return the open order with that number, or null when it filled up, ran out or never was */
	public synchronized Order order(long id)
	{
		return _orders.get(id);
	}

	/**
	 * Sells items into one order (a player at a bot's buy stall, FPC-593).
	 * @param id the order
	 * @param count how many the seller offers
	 * @return the sale, or null when the order is gone or wants fewer than that
	 */
	public synchronized Fill fillOrder(long id, long count)
	{
		final Order order = _orders.get(id);
		if ((order == null) || (count < 1L) || (count > order.count()))
		{
			return null;
		}
		addPickup(order, count);
		if (count >= order.count())
		{
			_orders.remove(id);
		}
		else
		{
			_orders.put(id, new Order(order.id(), order.buyer(), order.town(), order.itemId(), order.productId(), order.count() - count, order.price(), order.posted(), order.expires()));
		}
		return new Fill(order, count, count * order.price());
	}

	/**
	 * Puts sales back that could not be delivered: each order gets its count back (or comes back whole).
	 * @param fills what {@link #fill} returned
	 */
	public synchronized void undo(List<Fill> fills)
	{
		for (Fill fill : fills)
		{
			final Order now = _orders.get(fill.order().id());
			final long count = ((now == null) ? 0L : now.count()) + fill.count();
			final Order base = (now == null) ? fill.order() : now;
			addPickup(base, -fill.count());
			_orders.put(base.id(), new Order(base.id(), base.buyer(), base.town(), base.itemId(), base.productId(), count, base.price(), base.posted(), base.expires()));
		}
	}

	/**
	 * Takes the orders that ran out, so their held adena can go back to their buyers.
	 * @param now the time
	 * @return the orders taken
	 */
	public synchronized List<Order> expire(long now)
	{
		final List<Order> gone = new ArrayList<>();
		for (Order order : new ArrayList<>(_orders.values()))
		{
			if (now >= order.expires())
			{
				_orders.remove(order.id());
				gone.add(order);
				if (isGear(order))
				{
					// Nobody had it: the buyer buys it the old way for as long again as the order was up.
					_missed.computeIfAbsent(order.buyer(), k -> new TreeMap<>()).put(order.itemId(), now + Math.max(1L, order.expires() - order.posted()));
				}
			}
		}
		for (Map<Integer, Long> mine : _missed.values())
		{
			mine.values().removeIf(until -> now >= until);
		}
		_missed.values().removeIf(Map::isEmpty);
		return gone;
	}

	/**
	 * Takes every order of a buyer (it left the world), so its held adena can go back to it.
	 * @return the orders taken
	 */
	public synchronized List<Order> cancel(long buyer)
	{
		final List<Order> gone = new ArrayList<>();
		for (Order order : new ArrayList<>(_orders.values()))
		{
			if (order.buyer() == buyer)
			{
				_orders.remove(order.id());
				gone.add(order);
			}
		}
		_refines.removeIf(refine -> refine.crafter() == buyer);
		_pickups.keySet().removeIf(key -> key.buyer() == buyer);
		_missed.remove(buyer);
		return gone;
	}

	/** @return every bot the book holds something for: open orders, refining plans, pickups and misses */
	public synchronized java.util.Set<Long> buyers()
	{
		final java.util.Set<Long> ids = new java.util.TreeSet<>();
		_orders.values().forEach(order -> ids.add(order.buyer()));
		_refines.forEach(refine -> ids.add(refine.crafter()));
		_pickups.keySet().forEach(key -> ids.add(key.buyer()));
		ids.addAll(_missed.keySet());
		return ids;
	}

	/** @return every open order, oldest first */
	public synchronized List<Order> orders()
	{
		return new ArrayList<>(_orders.values());
	}

	/** @return the adena all open orders hold */
	public synchronized long locked()
	{
		long total = 0L;
		for (Order order : _orders.values())
		{
			total += order.locked();
		}
		return total;
	}

	/** @return the adena one buyer's open orders hold */
	public synchronized long locked(long buyer)
	{
		long total = 0L;
		for (Order order : _orders.values())
		{
			if (order.buyer() == buyer)
			{
				total += order.locked();
			}
		}
		return total;
	}

	/**
	 * Adds crafts to a crafter's refining plan for a product (one plan per crafter, town and product).
	 * @param refine the plan, with the crafts to add
	 */
	public synchronized void plan(Refine refine)
	{
		if (refine.crafts() < 1L)
		{
			return;
		}
		for (int i = 0; i < _refines.size(); i++)
		{
			final Refine old = _refines.get(i);
			if ((old.crafter() == refine.crafter()) && old.town().equals(refine.town()) && (old.productId() == refine.productId()))
			{
				_refines.set(i, new Refine(old.crafter(), old.town(), old.productId(), old.perCraft(), old.ingredients(), old.crafts() + refine.crafts()));
				return;
			}
		}
		_refines.add(refine);
	}

	/** @return how many crafts of a product a crafter still plans */
	public synchronized long planned(long crafter, int productId)
	{
		long total = 0L;
		for (Refine refine : _refines)
		{
			if ((refine.crafter() == crafter) && (refine.productId() == productId))
			{
				total += refine.crafts();
			}
		}
		return total;
	}

	/** @return every refining plan */
	public synchronized List<Refine> refines()
	{
		return new ArrayList<>(_refines);
	}

	/**
	 * Marks crafts of a plan done (the plan goes when none are left).
	 * @param refine the plan as {@link #refines} gave it
	 * @param crafts how many were done
	 */
	public synchronized void refined(Refine refine, long crafts)
	{
		for (int i = 0; i < _refines.size(); i++)
		{
			final Refine old = _refines.get(i);
			if ((old.crafter() == refine.crafter()) && old.town().equals(refine.town()) && (old.productId() == refine.productId()))
			{
				if (old.crafts() <= crafts)
				{
					_refines.remove(i);
				}
				else
				{
					_refines.set(i, new Refine(old.crafter(), old.town(), old.productId(), old.perCraft(), old.ingredients(), old.crafts() - crafts));
				}
				return;
			}
		}
	}

	/**
	 * How many crafts the materials on hand allow.
	 * @param ingredients item id to how many one craft takes
	 * @param have item id to how many are on hand
	 * @param most the most crafts wanted
	 * @return the crafts (0 to most)
	 */
	public static long craftable(Map<Integer, Integer> ingredients, Map<Integer, Long> have, long most)
	{
		long crafts = most;
		for (Map.Entry<Integer, Integer> ingredient : ingredients.entrySet())
		{
			if (ingredient.getValue() > 0)
			{
				crafts = Math.min(crafts, have.getOrDefault(ingredient.getKey(), 0L) / ingredient.getValue());
			}
		}
		return Math.max(0L, crafts);
	}

	/** Empties the book (before it is loaded again). */
	public synchronized void clear()
	{
		_orders.clear();
		_refines.clear();
		_pickups.clear();
		_missed.clear();
		_nextId = 1L;
	}

	/**
	 * The book as text: "N nextId", one "O id buyer itemId productId count price posted expires town" per order and one
	 * "R crafter productId perCraft crafts item:count,item:count town" per refining plan, one "P buyer itemId count town" per
	 * gear pickup and one "M buyer itemId until" per miss. The town is last, so a name with spaces reads back whole.
	 * @return the text
	 */
	public synchronized String encode()
	{
		final StringBuilder sb = new StringBuilder();
		sb.append("N ").append(_nextId).append('\n');
		for (Order o : _orders.values())
		{
			sb.append("O ").append(o.id()).append(' ').append(o.buyer()).append(' ').append(o.itemId()).append(' ').append(o.productId()).append(' ').append(o.count()).append(' ').append(o.price()).append(' ').append(o.posted()).append(' ').append(o.expires()).append(' ').append(o.town()).append('\n');
		}
		for (Refine r : _refines)
		{
			final StringBuilder parts = new StringBuilder();
			r.ingredients().forEach((item, count) -> parts.append((parts.length() == 0) ? "" : ",").append(item).append(':').append(count));
			sb.append("R ").append(r.crafter()).append(' ').append(r.productId()).append(' ').append(r.perCraft()).append(' ').append(r.crafts()).append(' ').append(parts).append(' ').append(r.town()).append('\n');
		}
		_pickups.forEach((key, count) -> sb.append("P ").append(key.buyer()).append(' ').append(key.itemId()).append(' ').append(count).append(' ').append(key.town()).append('\n'));
		_missed.forEach((buyer, mine) -> mine.forEach((itemId, until) -> sb.append("M ").append(buyer).append(' ').append(itemId).append(' ').append(until).append('\n')));
		return sb.toString();
	}

	/**
	 * Replaces the book with text from {@link #encode}. Lines that cannot be read are skipped.
	 * @param text the text
	 * @return how many orders and plans were read
	 */
	public synchronized int decode(String text)
	{
		clear();
		int read = 0;
		for (String line : text.split("\n"))
		{
			try
			{
				if (line.startsWith("N "))
				{
					_nextId = Math.max(1L, Long.parseLong(line.substring(2).trim()));
				}
				else if (line.startsWith("O "))
				{
					final String[] p = line.split(" ", 10);
					final Order order = new Order(Long.parseLong(p[1]), Long.parseLong(p[2]), p[9].trim(), Integer.parseInt(p[3]), Integer.parseInt(p[4]), Long.parseLong(p[5]), Long.parseLong(p[6]), Long.parseLong(p[7]), Long.parseLong(p[8]));
					_orders.put(order.id(), order);
					_nextId = Math.max(_nextId, order.id() + 1L);
					read++;
				}
				else if (line.startsWith("R "))
				{
					final String[] p = line.split(" ", 7);
					final Map<Integer, Integer> ingredients = new LinkedHashMap<>();
					for (String part : p[5].split(","))
					{
						final int colon = part.indexOf(':');
						ingredients.put(Integer.parseInt(part.substring(0, colon)), Integer.parseInt(part.substring(colon + 1)));
					}
					_refines.add(new Refine(Long.parseLong(p[1]), p[6].trim(), Integer.parseInt(p[2]), Integer.parseInt(p[3]), Map.copyOf(ingredients), Long.parseLong(p[4])));
					read++;
				}
				else if (line.startsWith("P "))
				{
					final String[] p = line.split(" ", 5);
					final long count = Long.parseLong(p[3]);
					if (count > 0L)
					{
						_pickups.merge(new Pickup(Long.parseLong(p[1]), p[4].trim(), Integer.parseInt(p[2])), count, Long::sum);
						read++;
					}
				}
				else if (line.startsWith("M "))
				{
					final String[] p = line.trim().split(" ");
					_missed.computeIfAbsent(Long.parseLong(p[1]), k -> new TreeMap<>()).put(Integer.parseInt(p[2]), Long.parseLong(p[3]));
					read++;
				}
			}
			catch (RuntimeException e)
			{
				// an unreadable line is skipped
			}
		}
		return read;
	}
}
