/*
 * This file is part of the L2J Mobius project.
 * 
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 * 
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.model.item.enchant;

import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.type.EtcItemType;

/**
 * @author UnAfraid
 */
public class EnchantSupportItem extends AbstractEnchantItem
{
	private final boolean _isWeapon;
	private final boolean _isBlessed;
	private final boolean _forBlessed;
	private final int _minEnchantLevel;
	
	public EnchantSupportItem(StatSet set)
	{
		super(set);
		_isWeapon = getItem().getItemType() == EtcItemType.SCRL_INC_ENCHANT_PROP_WP;
		if (!_isWeapon && (getItem().getItemType() != EtcItemType.SCRL_INC_ENCHANT_PROP_AM))
		{
			throw new IllegalAccessError(); // a scroll is no support item
		}
		_isBlessed = set.getBoolean("blessed", false);
		_forBlessed = set.getBoolean("forBlessed", false);
		_minEnchantLevel = set.getInt("minEnchant", 0);
	}
	
	/**
	 * @return {@code true} if a failed enchant with this item sets the level to 0 instead of crystallizing
	 */
	public boolean isBlessed()
	{
		return _isBlessed;
	}
	
	/**
	 * With a minimum set, one-piece armor also has to be at its safe level, +4, or above.
	 */
	@Override
	public boolean isValid(Item itemToEnchant)
	{
		return super.isValid(itemToEnchant) && ((_minEnchantLevel == 0) || (itemToEnchant.getEnchantLevel() >= (itemToEnchant.getTemplate().getBodyPart() == BodyPart.FULL_ARMOR ? Math.max(_minEnchantLevel, 4) : _minEnchantLevel)));
	}
	
	/**
	 * @param scroll the scroll in use
	 * @param itemToEnchant the item to be enchanted
	 * @return {@code true} if this item can support that scroll on that item
	 */
	public boolean fits(EnchantScroll scroll, Item itemToEnchant)
	{
		// Not with a crystal (safe) scroll, nor with a scroll made for listed items only. A forBlessed item goes with a blessed scroll, any other with a normal one.
		return !scroll.isSafe() && scroll.getItems().isEmpty() && (scroll.isBlessed() == _forBlessed) && scroll.isValid(itemToEnchant) && isValid(itemToEnchant);
	}
	
	@Override
	public boolean isWeapon()
	{
		return _isWeapon;
	}
}
