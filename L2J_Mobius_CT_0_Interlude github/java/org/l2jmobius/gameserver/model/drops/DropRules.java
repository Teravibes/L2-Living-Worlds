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
package org.l2jmobius.gameserver.model.drops;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import org.l2jmobius.gameserver.config.RatesConfig;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.SkillTreeData;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
import org.l2jmobius.gameserver.model.item.type.EtcItemType;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.skill.holders.SkillLearn;

/**
 * Project drop rules on top of the stock rates (Rates.ini): items that never drop from monsters or spoil
 * ({@code DropExcludedItems}, {@code DropExcludeSkillBooks}), and {@code DropAmountStackableOnly}, which keeps the amount
 * multipliers off single items (gear, skill books) so a higher amount rate gives more materials, not piles of copies.
 * Called by {@code NpcTemplate} where it rolls drops, so players, phantoms and cold bots all follow it.
 */
public final class DropRules
{
	/** The items the class skill trees ask for (spellbooks, amulets, ancient books, blueprints...), filled on first use. */
	private static volatile Set<Integer> _skillBooks;

	private DropRules()
	{
	}

	/** Forgets the skill book list, so the next drop reads it again (after a config or skill tree reload). */
	public static void reset()
	{
		_skillBooks = null;
	}

	/**
	 * @param itemId the item
	 * @return whether this item never drops from monsters or spoil
	 */
	public static boolean excluded(int itemId)
	{
		if (RatesConfig.DROP_EXCLUDED_ITEMS.contains(itemId))
		{
			return true;
		}
		return RatesConfig.DROP_EXCLUDE_SKILL_BOOKS && skillBooks().contains(itemId);
	}

	/**
	 * @param itemId the item
	 * @param base the amount the drop list rolled (min to max)
	 * @param rate the amount multipliers the server applies
	 * @return how many drop: base times rate, but just base for an item that does not stack (or a recipe) when DropAmountStackableOnly is on
	 */
	public static int amount(int itemId, long base, double rate)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		return amount((item == null) || (item.isStackable() && !isRecipe(item)), base, rate, RatesConfig.DROP_AMOUNT_STACKABLE_ONLY);
	}

	/**
	 * @param itemId the item
	 * @return whether it drops one copy whatever the amount rate (DropAmountStackableOnly on, and the item does not stack or is a recipe)
	 */
	public static boolean single(int itemId)
	{
		if (!RatesConfig.DROP_AMOUNT_STACKABLE_ONLY)
		{
			return false;
		}
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		return (item != null) && (!item.isStackable() || isRecipe(item));
	}
	
	/**
	 * A recipe stacks, but more than one copy of the same recipe is no use to anyone, so DropAmountStackableOnly drops it one at a time like gear.
	 * @param item an item
	 * @return whether it is a recipe
	 */
	private static boolean isRecipe(ItemTemplate item)
	{
		return item.getItemType() == EtcItemType.RECIPE;
	}

	/**
	 * @param stackable whether the item stacks
	 * @param base the amount the drop list rolled
	 * @param rate the amount multipliers
	 * @param stackableOnly DropAmountStackableOnly
	 * @return the amount that drops
	 */
	public static int amount(boolean stackable, long base, double rate, boolean stackableOnly)
	{
		if (stackableOnly && !stackable)
		{
			return (int) Math.max(0L, base);
		}
		return (int) (base * rate);
	}

	/** @return the items any class skill tree needs to learn a skill, adena left out (a module may price a trainer skill in adena; it is no book) */
	public static Set<Integer> skillBooks()
	{
		Set<Integer> books = _skillBooks;
		if (books == null)
		{
			books = new HashSet<>();
			for (PlayerClass playerClass : PlayerClass.definedValues())
			{
				for (SkillLearn learn : SkillTreeData.getInstance().getCompleteClassSkillTree(playerClass).values())
				{
					for (ItemHolder item : learn.getRequiredItems())
					{
						if (item.getId() != Inventory.ADENA_ID)
						{
							books.add(item.getId());
						}
					}
				}
			}
			books = Collections.unmodifiableSet(books);
			if (!books.isEmpty())
			{
				_skillBooks = books; // empty: the skill trees are not loaded yet, read again next time
			}
		}
		return books;
	}
}
