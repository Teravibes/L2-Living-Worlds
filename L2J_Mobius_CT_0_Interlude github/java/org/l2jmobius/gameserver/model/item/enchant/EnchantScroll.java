/*
 * Copyright (c) 2013 L2jMobius
 * 
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 * 
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 * 
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package org.l2jmobius.gameserver.model.item.enchant;

import java.util.Collection;
import java.util.HashMap;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.ToDoubleBiFunction;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.data.xml.EnchantItemData;
import org.l2jmobius.gameserver.data.xml.EnchantItemGroupsData;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.type.EtcItemType;
import org.l2jmobius.gameserver.model.item.type.ItemType;

/**
 * @author UnAfraid, Mobius
 */
public class EnchantScroll extends AbstractEnchantItem
{
	/**
	 * Living World: extra success chance in percent for one player, from this player variable (kept by a module, e.g. the
	 * Interlude+ Enchanting profession). Read only for risky attempts (a chance below 100).
	 */
	public static final String ENCHANT_BONUS_VAR = "EnchantBonus";
	/**
	 * Living World: told about every risky attempt (a chance below 100): the player and {scroll item id, 1 = success / 0 =
	 * failure, enchant level before}. Set by a module (plain JDK types, so a module can set it by reflection and still
	 * compile on a server without this hook); null = nobody listens.
	 */
	public static volatile BiConsumer<Player, int[]> ENCHANT_HOOK;
	/**
	 * Living World: a module's extra success chance in percent for this player on this item (risky attempts only), added to the
	 * ENCHANT_BONUS_VAR bonus; null = none. Lets a bonus depend on the item (jewelry, the level it is at), which the variable,
	 * set before the item is picked, cannot.
	 */
	public static volatile ToDoubleBiFunction<Player, Item> ENCHANT_BONUS_HOOK;

	private final boolean _isWeapon;
	private final boolean _isBlessed;
	private final boolean _isSafe;
	private final int _scrollGroupId;
	private final Map<Integer, Integer> _items = new HashMap<>();
	
	public EnchantScroll(StatSet set)
	{
		super(set);
		_scrollGroupId = set.getInt("scrollGroupId", 0);
		
		final ItemType type = getItem().getItemType();
		_isWeapon = (type == EtcItemType.ANCIENT_CRYSTAL_ENCHANT_WP) || (type == EtcItemType.BLESS_SCRL_ENCHANT_WP) || (type == EtcItemType.SCRL_ENCHANT_WP);
		_isBlessed = (type == EtcItemType.BLESS_SCRL_ENCHANT_AM) || (type == EtcItemType.BLESS_SCRL_ENCHANT_WP);
		_isSafe = (type == EtcItemType.ANCIENT_CRYSTAL_ENCHANT_AM) || (type == EtcItemType.ANCIENT_CRYSTAL_ENCHANT_WP);
	}
	
	@Override
	public boolean isWeapon()
	{
		return _isWeapon;
	}
	
	/**
	 * @return {@code true} for blessed scrolls (enchanted item will remain on failure), {@code false} otherwise
	 */
	public boolean isBlessed()
	{
		return _isBlessed;
	}
	
	/**
	 * @return {@code true} for safe-enchant scrolls (enchant level will remain on failure), {@code false} otherwise
	 */
	public boolean isSafe()
	{
		return _isSafe;
	}
	
	/**
	 * Enforces current scroll to use only those items as possible items to enchant
	 * @param itemId
	 * @param scrollGroupId
	 */
	public void addItem(int itemId, int scrollGroupId)
	{
		_items.put(itemId, scrollGroupId > -1 ? scrollGroupId : _scrollGroupId);
	}
	
	/**
	 * @param itemId an item
	 * @return the scroll group this scroll uses for that item (the one getChance reads)
	 */
	public int getScrollGroupId(int itemId)
	{
		return _items.getOrDefault(itemId, _scrollGroupId);
	}
	
	public Collection<Integer> getItems()
	{
		return _items.keySet();
	}
	
	/**
	 * @param itemToEnchant the item to be enchanted
	 * @return {@code true} if this scroll can be used with the specified support item and the item to be enchanted, {@code false} otherwise
	 */
	@Override
	public boolean isValid(Item itemToEnchant)
	{
		if (!_items.isEmpty() && !_items.containsKey(itemToEnchant.getId()))
		{
			return false;
		}
		
		if (_items.isEmpty())
		{
			for (EnchantScroll scroll : EnchantItemData.getInstance().getScrolls())
			{
				if (scroll.getId() == getId())
				{
					continue;
				}
				
				final Collection<Integer> scrollItems = scroll.getItems();
				if (!scrollItems.isEmpty() && scrollItems.contains(itemToEnchant.getId()))
				{
					return false;
				}
			}
		}
		
		return super.isValid(itemToEnchant);
	}
	
	/**
	 * @param player
	 * @param enchantItem
	 * @return the chance of current scroll's group.
	 */
	public double getChance(Player player, Item enchantItem)
	{
		if (enchantItem == null)
		{
			return -1;
		}
		
		final int scrollGroupId = _items.getOrDefault(enchantItem.getId(), _scrollGroupId);
		if (EnchantItemGroupsData.getInstance().getScrollGroup(scrollGroupId) == null)
		{
			LOGGER.warning(getClass().getSimpleName() + ": Unexistent enchant scroll group specified for enchant scroll: " + getId());
			return -1;
		}
		
		final EnchantItemGroup group = EnchantItemGroupsData.getInstance().getItemGroup(enchantItem.getTemplate(), scrollGroupId);
		if (group == null)
		{
			LOGGER.warning(getClass().getSimpleName() + ": Couldn't find enchant item group for scroll: " + getId() + " requested by: " + player);
			return -1;
		}
		
		return group.getChance(enchantItem.getEnchantLevel());
	}
	
	/**
	 * @param player
	 * @param enchantItem
	 * @param support the support item used with the scroll, or null
	 * @return the total chance for success rate of this scroll
	 */
	public EnchantResultType calculateSuccess(Player player, Item enchantItem, EnchantSupportItem support)
	{
		if (!isValid(enchantItem))
		{
			return EnchantResultType.ERROR;
		}
		
		final double chance = getChance(player, enchantItem);
		if (chance == -1)
		{
			return EnchantResultType.ERROR;
		}
		
		final double ownBonus = getBonusRate() + (support == null ? 0 : support.getBonusRate()); // a support item counts as part of the scroll
		final boolean risky = ((chance + ownBonus) > 0) && (Math.min(chance + ownBonus, 100) < 100); // a real gamble: not a sure success (safe level, crystal scroll) nor a sure failure
		double bonusRate = ownBonus + (risky ? Math.max(0, player.getVariables().getDouble(ENCHANT_BONUS_VAR, 0)) : 0); // Living World: module bonus
		final ToDoubleBiFunction<Player, Item> byItem = ENCHANT_BONUS_HOOK;
		if (risky && (byItem != null)) // Living World: a module bonus that depends on the item
		{
			try
			{
				final double extra = byItem.applyAsDouble(player, enchantItem);
				if (extra > 0) // NaN and negatives add nothing
				{
					bonusRate += extra;
				}
			}
			catch (RuntimeException e)
			{
				LOGGER.warning(getClass().getSimpleName() + ": Enchant bonus hook failed: " + e);
			}
		}
		final double finalChance = Math.min(chance + bonusRate, 100);
		final double random = 100 * Rnd.nextDouble();
		final boolean success = (random < finalChance);
		final BiConsumer<Player, int[]> hook = ENCHANT_HOOK;
		if (risky && (finalChance < 100) && (hook != null)) // the module bonus can make it a sure success: no longer a gamble
		{
			try
			{
				hook.accept(player, new int[]
				{
					getId(),
					success ? 1 : 0,
					enchantItem.getEnchantLevel()
				});
			}
			catch (RuntimeException e)
			{
				LOGGER.warning(getClass().getSimpleName() + ": Enchant hook failed: " + e);
			}
		}
		return success ? EnchantResultType.SUCCESS : EnchantResultType.FAILURE;
	}
}
