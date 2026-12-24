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
package org.l2jmobius.gameserver.model.multisell;

import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.gameserver.data.xml.EnsoulData;
import org.l2jmobius.gameserver.data.xml.EnsoulData.Ability;
import org.l2jmobius.gameserver.data.xml.EnsoulData.Slots;
import org.l2jmobius.gameserver.model.item.instance.Item;

/** The rune abilities of the pieces an exchange destroys: {@link #fill} places them in products, the rest go back. */
public class RuneCarry
{
	private final List<Integer> _normal = new ArrayList<>();
	private final List<Integer> _special = new ArrayList<>();
	private int _lost;
	
	public RuneCarry(List<Item> taken)
	{
		for (Item item : taken)
		{
			for (int slot = 0; slot <= EnsoulData.SPECIAL_SLOT; slot++)
			{
				if (item.getRuneId(slot) != 0)
				{
					(slot == EnsoulData.SPECIAL_SLOT ? _special : _normal).add(item.getRuneId(slot));
				}
			}
		}
	}
	
	/** @return the abilities of the three raw slots of one new piece of this item, 0 for empty */
	public int[] fill(int itemId)
	{
		final int[] result = new int[3];
		final Slots slots = EnsoulData.getInstance().getSlots(itemId);
		if (slots != null)
		{
			final List<Ability> placed = new ArrayList<>();
			for (int slot = 0; slot < slots.normal(); slot++)
			{
				result[slot] = take(_normal, placed);
			}
			if (slots.special() > 0)
			{
				result[EnsoulData.SPECIAL_SLOT] = take(_special, placed);
			}
		}
		return result;
	}
	
	private static int take(List<Integer> pool, List<Ability> placed)
	{
		for (int i = 0; i < pool.size(); i++)
		{
			final Ability ability = EnsoulData.getInstance().getAbility(pool.get(i));
			if ((ability == null) || placed.stream().noneMatch(ability::clashes))
			{
				if (ability != null)
				{
					placed.add(ability);
				}
				return pool.remove(i);
			}
		}
		return 0;
	}
	
	/** @return the rune items for what no product took, to be asked once, after the last {@link #fill} */
	public List<Integer> leftover()
	{
		final List<Integer> items = new ArrayList<>();
		_lost = 0;
		for (int type = 1; type <= 2; type++)
		{
			for (int ability : type == 1 ? _normal : _special)
			{
				final int item = EnsoulData.getInstance().getStoneId(type, ability);
				if (item == 0)
				{
					_lost++;
				}
				else
				{
					items.add(item);
				}
			}
		}
		return items;
	}
	
	/** @return how many leftover abilities no rune holds; set by {@link #leftover} */
	public int lost()
	{
		return _lost;
	}
}
