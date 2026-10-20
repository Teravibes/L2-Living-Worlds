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
import java.util.function.IntToLongFunction;

/**
 * The server gear plan: every way to get a B grade or better piece (and the recipes for them), read from the server's
 * own data. Pure: the manager gathers the sources, this ranks them and prices a craft. Read-only for now (Work Orders
 * board); the CraftManager will route wishes through it.
 */
public final class GearSources
{
	/** How an item is had, in the order the board lists them. */
	public enum Kind
	{
		SHOP,
		CRAFT,
		EXCHANGE,
		DROP,
		SPOIL,
		RAID
	}

	/**
	 * One way to get an item.
	 * @param kind how
	 * @param where the vendor, recipe, exchange (its npc and what it takes) or monster (with its zone when known)
	 * @param level the monster's level, or the recipe's craft level
	 * @param chance per kill for drops, spoils and raids; the success rate for a craft; 1 for a shop
	 * @param cost the shop price, what one craft's materials cost per piece, or what an exchange takes; 0 when not counted, -1 when an ingredient has no price
	 * @param recipeItemId the recipe item for a craft, else 0
	 */
	public record Source(Kind kind, String where, int level, double chance, long cost, int recipeItemId)
	{
	}

	/**
	 * An item and its sources, best first.
	 * @param itemId the item
	 * @param name its name
	 * @param grade its grade (3 = B, 4 = A, 5 = S; 0 for a recipe)
	 * @param sources how to get it, ranked
	 */
	public record Entry(int itemId, String name, int grade, List<Source> sources)
	{
	}

	// shortcut: ranks within a kind only (shop, craft and exchange by cost, the rest by chance); kinds are not compared with each other until the CraftManager prices bot-hours.
	private static final Comparator<Source> RANK = Comparator.comparing(Source::kind).thenComparingLong(s -> ((s.kind() == Kind.SHOP) || (s.kind() == Kind.CRAFT) || (s.kind() == Kind.EXCHANGE)) ? ((s.cost() < 0) ? Long.MAX_VALUE : s.cost()) : 0L).thenComparing(Comparator.comparingDouble(Source::chance).reversed());

	private GearSources()
	{
	}

	/**
	 * @param sources the sources of one item
	 * @return them ranked: by kind, then the cheaper shop, craft or exchange first, then the likelier drop first
	 */
	public static List<Source> ranked(List<Source> sources)
	{
		final List<Source> list = new ArrayList<>(sources);
		list.sort(RANK);
		return List.copyOf(list);
	}

	/**
	 * What one piece costs to craft in materials, counting failed attempts: a failure eats the materials but keeps the recipe.
	 * @param ingredients item id to count, for one attempt
	 * @param perCraft pieces one success makes
	 * @param successPercent the recipe's success rate in percent
	 * @param price an ingredient's price (0 or less when it has none)
	 * @return the expected material cost per piece, or -1 when an ingredient has no price
	 */
	public static long craftCost(Map<Integer, Integer> ingredients, int perCraft, int successPercent, IntToLongFunction price)
	{
		long attempt = 0;
		for (Map.Entry<Integer, Integer> part : ingredients.entrySet())
		{
			final long each = price.applyAsLong(part.getKey());
			if (each <= 0)
			{
				return -1L;
			}
			attempt += each * part.getValue();
		}
		final double success = Math.max(1, Math.min(100, successPercent)) / 100.0;
		return Math.round(attempt / success / Math.max(1, perCraft));
	}
}
