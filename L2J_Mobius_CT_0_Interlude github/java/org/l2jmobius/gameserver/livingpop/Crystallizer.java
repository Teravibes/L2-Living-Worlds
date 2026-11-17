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

import java.util.Map;
import java.util.TreeMap;
import java.util.function.IntToLongFunction;

/**
 * Crafters break gear down into crystals with the Crystallize skill, the way a dwarf player does: D grade from level 20 as
 * an Artisan, then C at 40, B at 52, A at 60 and S at 70 as a Warsmith (and Maestro). A piece is crystallized only when it
 * is not protected (a set on the protected list, gear the bot keeps for itself, materials it keeps for an order) and its
 * crystals are worth more than the piece sold as it is. Pure (no game types), so the standalone test lane covers it.
 */
public final class Crystallizer
{
	/** The crystal item of each grade, by grade (1 D, 2 C, 3 B, 4 A, 5 S). */
	private static final int[] CRYSTAL_ITEMS =
	{
		0,
		1458,
		1459,
		1460,
		1461,
		1462
	};

	/**
	 * What one piece breaks down into.
	 * @param grade its grade (1 D to 5 S)
	 * @param crystals how many crystals of that grade
	 */
	public record Yield(int grade, long crystals)
	{
		/** @return the crystal item it gives */
		public int crystalItem()
		{
			return crystalItem(grade);
		}

		/** @return the crystal item of a grade, or 0 */
		public static int crystalItem(int grade)
		{
			return ((grade < 1) || (grade >= CRYSTAL_ITEMS.length)) ? 0 : CRYSTAL_ITEMS[grade];
		}
	}

	/** What the crafter knows about items. */
	public interface Items
	{
		/** @return what one of this item breaks down into, or null when it cannot be crystallized (not gear, no grade) */
		Yield yield(int itemId);

		/**
		 * @param enchant its enchant when a scroll failed on it
		 * @return what a failed normal enchant scroll leaves of it (RequestEnchantItem: its crystals at that enchant less half its base crystals), or
		 *         null when it cannot be crystallized
		 */
		default Yield failedEnchant(int itemId, int enchant)
		{
			final Yield base = this.yield(itemId);
			return (base == null) ? null : new Yield(base.grade(), Math.max(0L, base.crystals() - ((base.crystals() + 1L) / 2L)));
		}

		/** @return whether this item is on the protected list (a popular set worth more whole) */
		boolean isProtected(int itemId);
	}

	private Crystallizer()
	{
	}

	/**
	 * @param classId the bot's class
	 * @param level its level
	 * @return the highest grade it can crystallize (1 D to 5 S), or 0 when it cannot crystallize at all
	 */
	public static int grade(int classId, int level)
	{
		if (classId == 56)
		{
			return (level >= 20) ? 1 : 0; // Artisan
		}
		if ((classId == 57) || (classId == 118))
		{
			// Warsmith and Maestro
			if (level >= 70)
			{
				return 5;
			}
			if (level >= 60)
			{
				return 4;
			}
			if (level >= 52)
			{
				return 3;
			}
			return (level >= 40) ? 2 : 1;
		}
		return 0;
	}

	/**
	 * Chooses what to crystallize: every piece of a grade it can break down, not protected, beyond what it keeps, whose
	 * crystals are worth more than the piece as it is.
	 * @param held what it holds
	 * @param keep what it keeps (gear for itself, an order's materials, wanted items); never crystallized
	 * @param maxGrade the highest grade it can crystallize
	 * @param items what it knows about items
	 * @param asIs what one piece is worth sold as it is (to the trader, or to the NPC vendor when the trader takes no more)
	 * @param crystalValue what one crystal is worth, by crystal item
	 * @return item id to how many to crystallize
	 */
	public static Map<Integer, Long> choose(Map<Integer, Long> held, Map<Integer, Long> keep, int maxGrade, Items items, IntToLongFunction asIs, IntToLongFunction crystalValue)
	{
		final Map<Integer, Long> chosen = new TreeMap<>();
		if (maxGrade < 1)
		{
			return chosen;
		}
		for (Map.Entry<Integer, Long> entry : held.entrySet())
		{
			final int itemId = entry.getKey();
			final long spare = entry.getValue() - keep.getOrDefault(itemId, 0L);
			if (spare <= 0L)
			{
				continue;
			}
			final Yield yield = items.yield(itemId);
			if ((yield == null) || (yield.grade() < 1) || (yield.grade() > maxGrade) || (yield.crystals() <= 0L) || items.isProtected(itemId))
			{
				continue;
			}
			if (worthIt(yield, asIs.applyAsLong(itemId), crystalValue.applyAsLong(yield.crystalItem())))
			{
				chosen.put(itemId, spare);
			}
		}
		return chosen;
	}

	/**
	 * @param yield what one piece breaks down into
	 * @param asIs what the piece is worth as it is: what the trader would pay for a drop (or the vendor, when the trader
	 *            takes no more), or what the bot paid for a piece it bought to break down
	 * @param crystalValue what one crystal is worth
	 * @return whether breaking it down is worth more, so buying a piece to crystallize and selling the crystals never pays
	 *         unless the crystals really are worth more than the price
	 */
	public static boolean worthIt(Yield yield, long asIs, long crystalValue)
	{
		return (yield != null) && (crystalValue > 0L) && ((yield.crystals() * crystalValue) > Math.max(0L, asIs));
	}

	/**
	 * @param pieces item id to how many are crystallized
	 * @param items what it knows about items
	 * @return crystal item to how many crystals they make
	 */
	public static Map<Integer, Long> crystals(Map<Integer, Long> pieces, Items items)
	{
		final Map<Integer, Long> crystals = new TreeMap<>();
		for (Map.Entry<Integer, Long> entry : pieces.entrySet())
		{
			final Yield yield = items.yield(entry.getKey());
			if ((yield != null) && (yield.crystalItem() > 0))
			{
				crystals.merge(yield.crystalItem(), yield.crystals() * entry.getValue(), Long::sum);
			}
		}
		return crystals;
	}

	/** @return whether this item is a crystal, and its grade (0 when it is not) */
	public static int crystalGrade(int itemId)
	{
		for (int grade = 1; grade < CRYSTAL_ITEMS.length; grade++)
		{
			if (CRYSTAL_ITEMS[grade] == itemId)
			{
				return grade;
			}
		}
		return 0;
	}
}
