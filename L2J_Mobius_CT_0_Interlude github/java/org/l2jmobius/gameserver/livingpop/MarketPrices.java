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

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntFunction;

/**
 * Market prices for the town stock (shop economy phase 3, FPC-538): each item keeps a price factor on top of the price it
 * sold at before (1.0 = unchanged). Every review, an item that sat in stock the whole time without a sale gets cheaper by
 * one step, and an item that sold out, or that buy orders still wait for while no town holds it, gets dearer by one step.
 * The factor stays inside the item's walls (never under what the trader pays, never over the NPC shop price or the cap).
 * Pure: no game types, so the standalone tests cover it.
 */
public final class MarketPrices
{
	/** Which way a review last moved an item's price. */
	public static final int DOWN = -1;
	public static final int UP = 1;

	private final Map<Integer, Double> _factor = new HashMap<>();
	private final Map<Integer, Integer> _moved = new HashMap<>(); // item -> DOWN or UP at its last move
	private final Map<Integer, Long> _sold = new HashMap<>(); // item -> sold since the last review
	private Set<Integer> _stocked = new HashSet<>(); // items some town held at the last review
	private long _reviewedAt;

	/** @return the item's price factor (1.0 when the market never moved it) */
	public synchronized double factor(int itemId)
	{
		return _factor.getOrDefault(itemId, 1.0);
	}

	/** @return {@link #DOWN}, {@link #UP} or 0: which way the last review that moved it went */
	public synchronized int moved(int itemId)
	{
		return _moved.getOrDefault(itemId, 0);
	}

	/** @return every item whose factor is not 1.0, with its factor */
	public synchronized Map<Integer, Double> factors()
	{
		return new TreeMap<>(_factor);
	}

	/** @return when the last review ran (0 before the first) */
	public synchronized long reviewedAt()
	{
		return _reviewedAt;
	}

	/** Counts items taken out of town stock by a buyer, bot or player. */
	public synchronized void noteSold(int itemId, long count)
	{
		if (count > 0L)
		{
			_sold.merge(itemId, count, Long::sum);
		}
	}

	/**
	 * @return whether a review is due; the very first call only starts the clock (so a fresh market waits one span before it judges
	 *         anything)
	 */
	public synchronized boolean due(long now, long reviewMs)
	{
		if (_reviewedAt <= 0L)
		{
			_reviewedAt = now;
			return false;
		}
		return (now - _reviewedAt) >= reviewMs;
	}

	/**
	 * Moves the prices.
	 * @param stockedNow the items some town's open stock holds now
	 * @param wanted the items open buy orders still wait for
	 * @param step the share a price moves in one review (0.05 = 5%)
	 * @param walls the lowest and highest factor of an item ({lo, hi}), or null for an item the market leaves alone (shots)
	 * @param now the time
	 * @return how many prices moved
	 */
	public synchronized int review(Set<Integer> stockedNow, Set<Integer> wanted, double step, IntFunction<double[]> walls, long now)
	{
		final Set<Integer> items = new HashSet<>(stockedNow);
		items.addAll(_stocked);
		items.addAll(_sold.keySet());
		items.addAll(wanted);
		int moves = 0;
		for (int itemId : items)
		{
			final double[] wall = walls.apply(itemId);
			if (wall == null)
			{
				continue;
			}
			final long sold = _sold.getOrDefault(itemId, 0L);
			final boolean inStock = stockedNow.contains(itemId);
			int way = 0;
			if (!inStock && ((sold > 0L) || wanted.contains(itemId)))
			{
				way = UP; // it sold out, or buyers wait and nobody has it
			}
			else if (inStock && _stocked.contains(itemId) && (sold == 0L))
			{
				way = DOWN; // it sat in stock the whole span and nobody bought one
			}
			final double before = factor(itemId);
			double after = (way == UP) ? (before * (1.0 + step)) : (way == DOWN) ? (before * (1.0 - step)) : before;
			after = Math.max(Math.min(wall[0], 1.0), Math.min(Math.max(wall[1], 1.0), after));
			if (Math.abs(after - before) > 1e-9)
			{
				moves++;
				_moved.put(itemId, (after > before) ? UP : DOWN);
			}
			if (Math.abs(after - 1.0) < 1e-9)
			{
				_factor.remove(itemId);
				_moved.remove(itemId);
			}
			else
			{
				_factor.put(itemId, after);
			}
		}
		_stocked = new HashSet<>(stockedNow);
		_sold.clear();
		_reviewedAt = now;
		return moves;
	}

	/**
	 * A price moved by the market inside its walls.
	 * @param base what it cost before the market (today's price)
	 * @param factor the market factor
	 * @param floor what the trader pays for one (the price never drops under it, unless today's price already is)
	 * @param ceiling the NPC shop price or the cap (the price never rises over it, unless today's price already does)
	 * @return the unit price
	 */
	public static long price(long base, double factor, long floor, long ceiling)
	{
		if (base <= 0L)
		{
			return base;
		}
		final long low = Math.min(base, Math.max(1L, floor));
		final long high = Math.max(base, ceiling);
		return Math.max(low, Math.min(high, Math.round(base * factor)));
	}

	/** Forgets everything (a world reset). */
	public synchronized void clear()
	{
		_factor.clear();
		_moved.clear();
		_sold.clear();
		_stocked = new HashSet<>();
		_reviewedAt = 0L;
	}

	/**
	 * The market as text: "R reviewedAt", "F item factor moved" per moved price, "S item count" per sale since the review, "K item" per
	 * item that was in stock at the review.
	 */
	public synchronized String encode()
	{
		final StringBuilder sb = new StringBuilder(1024);
		sb.append("R ").append(_reviewedAt).append('\n');
		new TreeMap<>(_factor).forEach((item, factor) -> sb.append("F ").append(item).append(' ').append(factor).append(' ').append(_moved.getOrDefault(item, 0)).append('\n'));
		new TreeMap<>(_sold).forEach((item, count) -> sb.append("S ").append(item).append(' ').append(count).append('\n'));
		_stocked.stream().sorted().forEach(item -> sb.append("K ").append(item).append('\n'));
		return sb.toString();
	}

	/** Reads {@link #encode()} back, replacing what it holds; bad lines are skipped. */
	public synchronized void decode(String text)
	{
		clear();
		for (String line : text.split("\n"))
		{
			final String[] part = line.trim().split(" ");
			try
			{
				switch (part[0])
				{
					case "R" -> _reviewedAt = Long.parseLong(part[1]);
					case "F" ->
					{
						final double factor = Double.parseDouble(part[2]);
						if (!Double.isFinite(factor) || (factor <= 0.0))
						{
							continue; // a damaged price (NaN, infinite, zero or less) is skipped (FPC-589)
						}
						_factor.put(Integer.parseInt(part[1]), factor);
						final int moved = (part.length > 3) ? Integer.parseInt(part[3]) : 0;
						if (moved != 0)
						{
							_moved.put(Integer.parseInt(part[1]), moved);
						}
					}
					case "S" -> _sold.put(Integer.parseInt(part[1]), Long.parseLong(part[2]));
					case "K" -> _stocked.add(Integer.parseInt(part[1]));
					default ->
					{
					}
				}
			}
			catch (RuntimeException e)
			{
				// a damaged line is skipped
			}
		}
	}
}
