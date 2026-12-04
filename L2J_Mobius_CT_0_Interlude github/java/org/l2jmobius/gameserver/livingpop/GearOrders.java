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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * The book of gear orders that the hunters and the crafters share. A hunter that wishes for a piece a crafter can craft
 * puts a wish in the book; the crafters work through the wishes strongest hunter first (the highest level gets the first
 * grab at their time and at the materials), and the first crafter to take a wish turns it into its own order: one crafter
 * an order, each crafting one at a time. When the piece is ready it is parked in a town for the hunter to come and trade for. A wish stays in the book until it is filled or goes stale, so demand does not vanish
 * while she crafts. Pure (no game types), so the standalone test lane covers it. {@link #encode} and {@link #decode} keep it
 * across a restart.
 */
public final class GearOrders
{
	/** Where an order is. */
	public enum State
	{
		/** The hunter wishes for it. */
		WISH,
		/** She has bought the materials and is crafting it. */
		CRAFTING,
		/** It is crafted and parked in a town for the hunter. */
		READY
	}

	/**
	 * @param botId the hunter
	 * @param botLevel its level, when it last wished (the strongest are served first)
	 * @param productId the piece
	 * @param budget what it could spend on it when it last wished
	 * @param state where the order is
	 * @param price what it pays in all (0 until she quotes)
	 * @param advance what it has already paid her toward the price
	 * @param town the town the finished piece is parked in (READY)
	 * @param craftMs how long she crafts it (CRAFTING)
	 * @param at when the order last changed state or was refreshed
	 * @param crafter the crafter that took it (0 while it is a wish)
	 * @param pieces how many of the product the order hands over: 1 for a piece of gear, a player's whole stack of materials or
	 *            shots (FPC-659)
	 */
	public record Order(long botId, int botLevel, int productId, long budget, State state, long price, long advance, String town, long craftMs, long at, long crafter, int pieces)
	{
		public Order(long botId, int botLevel, int productId, long budget, State state, long price, long advance, String town, long craftMs, long at, long crafter)
		{
			this(botId, botLevel, productId, budget, state, price, advance, town, craftMs, at, crafter, 1);
		}

		public Order(long botId, int botLevel, int productId, long budget, State state, long price, long advance, String town, long craftMs, long at)
		{
			this(botId, botLevel, productId, budget, state, price, advance, town, craftMs, at, 0L);
		}

		/** @return what the hunter still owes when it comes for the piece */
		public long due()
		{
			return Math.max(0L, price - advance);
		}
	}

	private final Map<Long, Order> _orders = new LinkedHashMap<>();
	private volatile boolean _dirty;

	/**
	 * A hunter wishes for a piece. A wish already being crafted or ready stays as it is.
	 * @param budget what the hunter can spend on it now
	 */
	public synchronized void wish(long botId, int botLevel, int productId, long budget, long now)
	{
		wish(botId, botLevel, productId, budget, now, 1);
	}

	/**
	 * A wish for a number of the product (a player's stack of materials or shots, FPC-659). A wish already being crafted or ready stays as it is.
	 * @param pieces how many it hands over
	 */
	public synchronized void wish(long botId, int botLevel, int productId, long budget, long now, int pieces)
	{
		final Order old = _orders.get(botId);
		if ((old != null) && (old.state() != State.WISH))
		{
			return;
		}
		_orders.put(botId, new Order(botId, botLevel, productId, budget, State.WISH, 0L, 0L, null, 0L, now, 0L, Math.max(1, pieces)));
		_dirty = true;
	}

	/** A hunter no longer wishes for anything: only a wish is dropped, never an order she is crafting or has ready. */
	public synchronized void clearWish(long botId)
	{
		final Order old = _orders.get(botId);
		if ((old != null) && (old.state() == State.WISH))
		{
			_orders.remove(botId);
			_dirty = true;
		}
	}

	/** @return the hunter's order, or null */
	public synchronized Order of(long botId)
	{
		return _orders.get(botId);
	}

	/** @return every wish, the strongest hunter first (the oldest first among equals) */
	public synchronized List<Order> wishes()
	{
		final List<Order> wishes = new ArrayList<>();
		for (Order order : _orders.values())
		{
			if (order.state() == State.WISH)
			{
				wishes.add(order);
			}
		}
		wishes.sort(Comparator.comparingInt(Order::botLevel).reversed().thenComparingLong(Order::at).thenComparingLong(Order::botId));
		return wishes;
	}

	/** @return how many orders are in a state */
	public synchronized int count(State state)
	{
		int count = 0;
		for (Order order : _orders.values())
		{
			count += (order.state() == state) ? 1 : 0;
		}
		return count;
	}

	/** @return how many of a piece the ready orders hold (parked, reserved for their hunters and players) */
	public synchronized int ready(int productId)
	{
		int count = 0;
		for (Order order : _orders.values())
		{
			count += ((order.state() == State.READY) && (order.productId() == productId)) ? order.pieces() : 0;
		}
		return count;
	}

	/** @return how many of a piece one crafter's ready orders hold (its own pieces parked for their hunters and players) */
	public synchronized int ready(int productId, long crafter)
	{
		int count = 0;
		for (Order order : _orders.values())
		{
			count += ((order.state() == State.READY) && (order.productId() == productId) && (order.crafter() == crafter)) ? order.pieces() : 0;
		}
		return count;
	}

	/** @return how many orders a crafter has taken and not yet handed over (crafting or ready) */
	public synchronized int open(long crafter)
	{
		int count = 0;
		for (Order order : _orders.values())
		{
			count += ((order.state() != State.WISH) && (order.crafter() == crafter)) ? 1 : 0;
		}
		return count;
	}

	/**
	 * Gives the orders taken before orders had a crafter (saved by an older version, when only the Merchant crafted) to her.
	 * @param crafter the Merchant
	 */
	public synchronized void adopt(long crafter)
	{
		for (Map.Entry<Long, Order> entry : _orders.entrySet())
		{
			final Order o = entry.getValue();
			if ((o.state() != State.WISH) && (o.crafter() == 0L))
			{
				entry.setValue(new Order(o.botId(), o.botLevel(), o.productId(), o.budget(), o.state(), o.price(), o.advance(), o.town(), o.craftMs(), o.at(), crafter, o.pieces()));
				_dirty = true;
			}
		}
	}

	/**
	 * A crafter takes the wish and starts crafting it. Only one crafter gets it: the wish is gone once it is taken.
	 * @param crafter the crafter
	 * @param route the last town of its buying trip (where it crafts)
	 * @return the order, or null when there was no wish (another crafter took it, or it was dropped)
	 */
	public synchronized Order accept(long botId, long crafter, long price, long advance, long craftMs, String route, long now)
	{
		final Order old = _orders.get(botId);
		if ((old == null) || (old.state() != State.WISH) || (crafter == botId))
		{
			return null;
		}
		final Order order = new Order(botId, old.botLevel(), old.productId(), old.budget(), State.CRAFTING, price, advance, route, craftMs, now, crafter, old.pieces());
		_orders.put(botId, order);
		_dirty = true;
		return order;
	}

	/** The piece is crafted and parked in a town. @return the order, or null when it is gone */
	public synchronized Order ready(long botId, String town, long now)
	{
		final Order old = _orders.get(botId);
		if ((old == null) || (old.state() != State.CRAFTING))
		{
			return null;
		}
		final Order order = new Order(botId, old.botLevel(), old.productId(), old.budget(), State.READY, old.price(), old.advance(), town, 0L, now, old.crafter(), old.pieces());
		_orders.put(botId, order);
		_dirty = true;
		return order;
	}

	/** @return every order in any state (a population reset settles them) */
	public synchronized List<Order> all()
	{
		return new ArrayList<>(_orders.values());
	}

	/** Drops every order (a population reset). */
	public synchronized void clear()
	{
		_dirty |= !_orders.isEmpty();
		_orders.clear();
	}

	/** The order is done or cancelled. @return the order that was removed, or null */
	public synchronized Order remove(long botId)
	{
		final Order old = _orders.remove(botId);
		_dirty |= old != null;
		return old;
	}

	/** @return the orders in a state, oldest first */
	public synchronized List<Order> orders(State state)
	{
		final List<Order> list = new ArrayList<>();
		for (Order order : _orders.values())
		{
			if (order.state() == state)
			{
				list.add(order);
			}
		}
		list.sort(Comparator.comparingLong(Order::at));
		return list;
	}

	/** @return the order a crafter is crafting now, or null (each crafts one at a time) */
	public synchronized Order crafting(long crafter)
	{
		for (Order order : _orders.values())
		{
			if ((order.state() == State.CRAFTING) && (order.crafter() == crafter))
			{
				return order;
			}
		}
		return null;
	}

	/**
	 * Drops what has gone stale: a wish nobody has refreshed, and a piece nobody came for.
	 * @param wishMs how long a wish lives without being refreshed
	 * @param readyMs how long a finished piece waits for its hunter
	 * @param craftingMs how long an order may sit in CRAFTING (it is lost if the Merchant's trip was lost, say in a restart)
	 * @return the orders that were dropped
	 */
	public synchronized List<Order> expire(long now, long wishMs, long readyMs, long craftingMs)
	{
		final List<Order> gone = new ArrayList<>();
		for (Order order : new ArrayList<>(_orders.values()))
		{
			final boolean stale = ((order.state() == State.WISH) && ((now - order.at()) > wishMs)) || ((order.state() == State.READY) && ((now - order.at()) > readyMs)) || ((order.state() == State.CRAFTING) && ((now - order.at()) > craftingMs));
			if (stale)
			{
				_orders.remove(order.botId());
				gone.add(order);
			}
		}
		_dirty |= !gone.isEmpty();
		return gone;
	}

	public boolean dirty()
	{
		return _dirty;
	}

	/** @return the book as text, one order a line */
	public synchronized String encode()
	{
		final StringBuilder sb = new StringBuilder();
		for (Order o : _orders.values())
		{
			sb.append(o.botId()).append('|').append(o.botLevel()).append('|').append(o.productId()).append('|').append(o.budget()).append('|').append(o.state()).append('|').append(o.price()).append('|').append(o.advance()).append('|').append((o.town() == null) ? "" : o.town()).append('|').append(o.craftMs()).append('|').append(o.at()).append('|').append(o.crafter()).append('|').append(o.pieces()).append('\n');
		}
		_dirty = false;
		return sb.toString();
	}

	/** Reads what {@link #encode} wrote; lines that cannot be read are skipped. */
	public synchronized void decode(String text)
	{
		_orders.clear();
		if (text == null)
		{
			return;
		}
		for (String line : text.split("\n"))
		{
			try
			{
				final String[] p = line.split("\\|", -1);
				final long botId = Long.parseLong(p[0]);
				_orders.put(botId, new Order(botId, Integer.parseInt(p[1]), Integer.parseInt(p[2]), Long.parseLong(p[3]), State.valueOf(p[4]), Long.parseLong(p[5]), Long.parseLong(p[6]), p[7].isEmpty() ? null : p[7], Long.parseLong(p[8]), Long.parseLong(p[9]), (p.length > 10) ? Long.parseLong(p[10]) : 0L, (p.length > 11) ? Math.max(1, Integer.parseInt(p[11])) : 1));
			}
			catch (RuntimeException e)
			{
				// skip the line
			}
		}
	}
}
