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

/**
 * Bots' buy orders (FPC-539, shop economy phase 4): a bot that wants an item posts an order for a count at a price per
 * piece, and the adena for all of it leaves its purse at once and is held here. A hunter that brings the item to town
 * sells into the oldest open order first and is paid from the held adena; what is left of an order when it runs out
 * goes back to the buyer. Crafters also keep refining plans: the raw materials they ordered become the intermediate
 * material (Coke, Steel, Leather) their gear recipe lacks once all of them have arrived.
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
	private long _nextId = 1L;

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
		final List<Fill> fills = new ArrayList<>();
		long left = count;
		for (Order order : new ArrayList<>(_orders.values()))
		{
			if (left < 1L)
			{
				break;
			}
			if ((order.itemId() != itemId) || (order.buyer() == seller))
			{
				continue;
			}
			final long part = Math.min(left, order.count());
			fills.add(new Fill(order, part, part * order.price()));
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
			}
		}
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
		return gone;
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
		_nextId = 1L;
	}

	/**
	 * The book as text: "N nextId", one "O id buyer itemId productId count price posted expires town" per order and one
	 * "R crafter productId perCraft crafts item:count,item:count town" per refining plan. The town is last, so a name with
	 * spaces reads back whole.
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
			}
			catch (RuntimeException e)
			{
				// an unreadable line is skipped
			}
		}
		return read;
	}
}
