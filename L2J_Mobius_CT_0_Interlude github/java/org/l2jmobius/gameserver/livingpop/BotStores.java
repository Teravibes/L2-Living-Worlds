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
import java.util.List;
import java.util.Map;
import java.util.function.IntPredicate;
import java.util.function.IntToLongFunction;

/**
 * The pick and price rules of a bot's own private store, for a bot sitting AFK or resting in town. A SELL store lists the
 * surplus the bot would otherwise carry on (what its bag holds beyond what it keeps), priced from the same price book the
 * town stock uses; a BUY store asks for the shots it needs when the shot shelf cannot serve it. Pure (no game types), so the
 * standalone test lane covers it.
 */
public final class BotStores
{
	/** The most lines a bot's store lists (an Interlude character's own sell-store limit starts at 4). */
	public static final int MAX_LINES = 4;
	/** The share of its spendable adena a BUY store may commit. */
	public static final double BUY_BUDGET_SHARE = 0.5;
	/** The share of a craft's product value a dwarven manufacture store asks as its fee (the customer also brings the materials). */
	public static final double CRAFT_FEE_SHARE = 0.10;

	private BotStores()
	{
	}

	/**
	 * One line of a store.
	 * @param itemId the item
	 * @param count how many it sells (SELL) or wants (BUY)
	 * @param price the unit price
	 */
	public record Line(int itemId, long count, long price)
	{
		/** @return what the whole line is worth */
		public long total()
		{
			return count * price;
		}
	}

	/**
	 * Picks what a SELL store lists: the bag's items beyond what the bot keeps, tradeable, with a price, the dearest lines first.
	 * @param held what the bot holds (item id to count)
	 * @param keep what it keeps (item id to count)
	 * @param price the unit price the town's stores ask for an item (0: not for sale)
	 * @param listable whether a player could want it (false for junk only an NPC vendor takes)
	 * @param maxLines the store's line limit
	 * @return the lines, empty when there is nothing to list
	 */
	public static List<Line> sellLines(Map<Integer, Long> held, Map<Integer, Long> keep, IntToLongFunction price, IntPredicate listable, int maxLines)
	{
		final List<Line> lines = new ArrayList<>();
		for (Map.Entry<Integer, Long> entry : held.entrySet())
		{
			final long surplus = entry.getValue() - keep.getOrDefault(entry.getKey(), 0L);
			final long unit = price.applyAsLong(entry.getKey());
			if ((surplus > 0L) && (unit > 0L) && listable.test(entry.getKey()))
			{
				lines.add(new Line(entry.getKey(), surplus, unit));
			}
		}
		lines.sort(Comparator.comparingLong(Line::total).reversed().thenComparingInt(Line::itemId));
		return (lines.size() > maxLines) ? new ArrayList<>(lines.subList(0, Math.max(0, maxLines))) : lines;
	}

	/**
	 * How many shots an idle bot buys off the Merchant's shelf: what it lacks, what the shelf holds and no more than the same share of its
	 * spendable adena the BUY line commits.
	 * @param wanted how many it lacks
	 * @param minimum the least worth a purchase
	 * @param onShelf how many the shelf holds
	 * @param price the shelf's unit price
	 * @param spendable the adena it can spend
	 * @return the count, 0 when under the minimum
	 */
	public static long shelfCount(long wanted, long minimum, long onShelf, long price, long spendable)
	{
		if (price <= 0L)
		{
			return 0L;
		}
		final long count = Math.min(wanted, Math.min(onShelf, (long) (spendable * BUY_BUDGET_SHARE) / price));
		return (count < Math.max(1L, minimum)) ? 0L : count;
	}

	/**
	 * What goes back to the bag when a store closes: a store that went live holds what the character still has (players bought
	 * the rest), one that never did returns everything staged. Never both, so no unit comes back twice.
	 * @param live whether the store was opened on the character
	 * @param staged the lines staged
	 * @param onCharacter what the character still held in its open store (item id to count)
	 * @return the unsold goods (item id to count)
	 */
	public static Map<Integer, Long> closeBack(boolean live, List<Line> staged, Map<Integer, Long> onCharacter)
	{
		final Map<Integer, Long> back = new java.util.HashMap<>();
		if (live)
		{
			back.putAll(onCharacter);
		}
		else
		{
			staged.forEach(line -> back.merge(line.itemId(), line.count(), Long::sum));
		}
		return back;
	}

	/**
	 * Picks what a BUY store asks for: the shots the bot lacks, only when the shot shelf holds too little to serve it (the
	 * shop phantoms are empty), for no more than the shelf price and within its budget.
	 * @param shotId the shot it fires
	 * @param wanted how many it lacks
	 * @param minimum the least worth a purchase
	 * @param onShelf how many the shot shelf holds
	 * @param shelfPrice the shelf's unit price (the most it offers)
	 * @param spendable the adena it can spend
	 * @return the line, or null when it needs none, the shelf can serve it, or it cannot afford a purchase
	 */
	public static Line buyLine(int shotId, long wanted, long minimum, long onShelf, long shelfPrice, long spendable)
	{
		if ((shotId <= 0) || (shelfPrice <= 0L) || (wanted < Math.max(1L, minimum)) || (onShelf >= Math.max(1L, minimum)))
		{
			return null;
		}
		final long count = Math.min(wanted, (long) (spendable * BUY_BUDGET_SHARE) / shelfPrice);
		return (count < Math.max(1L, minimum)) ? null : new Line(shotId, count, shelfPrice);
	}

	/**
	 * Picks what a dwarven manufacture store lists: the recipes the crafter knows, the dearest products first, each at a fee of
	 * {@link #CRAFT_FEE_SHARE} of what one craft yields at the town price (at least 1 adena). The customer brings the materials.
	 * @param crafts what each known recipe yields per craft, at the town price (recipe item id to adena; 0: unpriced, never listed)
	 * @param maxLines the store's line limit
	 * @return lines of (recipe item id, 1, fee), empty when it knows none worth listing
	 */
	public static List<Line> craftLines(Map<Integer, Long> crafts, int maxLines)
	{
		final List<Line> lines = new ArrayList<>();
		crafts.forEach((recipeItemId, value) ->
		{
			if (value > 0L)
			{
				lines.add(new Line(recipeItemId, 1L, Math.max(1L, Math.round(value * CRAFT_FEE_SHARE))));
			}
		});
		lines.sort(Comparator.comparingLong(Line::price).reversed().thenComparingInt(Line::itemId));
		return (lines.size() > maxLines) ? new ArrayList<>(lines.subList(0, Math.max(0, maxLines))) : lines;
	}
}
