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
package org.l2jmobius.gameserver.model.options;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;

/**
 * Optional module hook: augmenting of jewelry (ring, earring, necklace). Register with {@link Hook#instance}; {@code null} (default) = stock behaviour, no jewelry augmenting.<br>
 * A stone named here goes on jewelry only, the stock Life Stones on weapons only.
 */
public interface JewelryAugment
{
	/**
	 * @param itemId an item
	 * @return the player level this Life Stone needs if it is one for jewelry, else 0
	 */
	int playerLevel(int itemId);
	
	/**
	 * Asked before anything is taken from the player.
	 * @param player who augments
	 * @param jewel the ring, earring or necklace
	 * @param stoneItemId the Life Stone
	 * @return the option id the jewel gets, 0 = refuse and take nothing
	 */
	int roll(Player player, Item jewel, int stoneItemId);
	
	/** Holder of the active hook, set by a module (interfaces cannot hold a volatile field). */
	final class Hook
	{
		public static volatile JewelryAugment instance = null;
		
		private Hook()
		{
		}
	}
}
