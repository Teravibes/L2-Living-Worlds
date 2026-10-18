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

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.config.EnchantRates;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.holders.RangeChanceHolder;

/**
 * @author UnAfraid
 */
public class EnchantItemGroup
{
	private static final Logger LOGGER = Logger.getLogger(EnchantItemGroup.class.getName());
	private final List<RangeChanceHolder> _chances = new ArrayList<>();
	private final String _name;
	
	public EnchantItemGroup(String name)
	{
		_name = name;
	}
	
	/**
	 * @return name of current enchant item group.
	 */
	public String getName()
	{
		return _name;
	}
	
	/**
	 * @param holder
	 */
	public void addChance(RangeChanceHolder holder)
	{
		_chances.add(holder);
	}
	
	/**
	 * @param index
	 * @return chance for success rate for current enchant item group.
	 */
	public double getChance(int index)
	{
		final double dataChance = getDataChance(index);
		final int[] rates = getConfigRates();
		if ((rates == null) || (index >= EnchantRates.ITEM_LEVELS))
		{
			return dataChance;
		}
		return EnchantRates.override(rates, index, (int) dataChance);
	}
	
	/**
	 * @return the Player.ini rate list for this group, or {@code null} when the group has none set
	 */
	private int[] getConfigRates()
	{
		switch (_name)
		{
			case "ARMOR_GROUP":
			{
				return PlayerConfig.ENCHANT_RATE_ARMOR;
			}
			case "FULL_ARMOR_GROUP":
			{
				return PlayerConfig.ENCHANT_RATE_FULL_ARMOR;
			}
			case "FIGHTER_WEAPON_GROUP":
			{
				return PlayerConfig.ENCHANT_RATE_FIGHTER_WEAPON;
			}
			case "MAGE_WEAPON_GROUP":
			{
				return PlayerConfig.ENCHANT_RATE_MAGE_WEAPON;
			}
			default:
			{
				return null;
			}
		}
	}
	
	private double getDataChance(int index)
	{
		if (!_chances.isEmpty())
		{
			for (RangeChanceHolder holder : _chances)
			{
				if ((holder.getMin() <= index) && (holder.getMax() >= index))
				{
					return holder.getChance();
				}
			}
			// LOGGER.log(Level.WARNING, getClass().getSimpleName() + ": Couldn't match proper chance for item group: " + _name);
			return _chances.get(_chances.size() - 1).getChance();
		}
		
		LOGGER.log(Level.WARNING, getClass().getSimpleName() + ": item group: " + _name + " doesn't have any chances!");
		return -1;
	}
}
