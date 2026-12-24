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

import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.data.xml.OptionData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;

/**
 * Used to store an augmentation and its bonuses.
 * @author durgus
 */
public class Augmentation
{
	private int _effectsId = 0;
	private AugmentationStatBonus _bonus = null;
	
	public Augmentation(int effects)
	{
		_effectsId = effects;
		_bonus = new AugmentationStatBonus(_effectsId);
	}
	
	public static class AugmentationStatBonus
	{
		private static final Logger LOGGER = Logger.getLogger(AugmentationStatBonus.class.getName());
		private final List<Options> _options = new ArrayList<>();
		private final List<Options> _copies = new ArrayList<>(0); // passive skills another worn item had given first
		private boolean _active;
		
		public AugmentationStatBonus(int augmentationId)
		{
			_active = false;
			final int[] stats = new int[2];
			stats[0] = 0x0000FFFF & augmentationId;
			stats[1] = (augmentationId >> 16);
			for (int stat : stats)
			{
				if (stat == 0)
				{
					continue; // no option in this word
				}
				
				final Options op = OptionData.getInstance().getOptions(stat);
				if (op != null)
				{
					_options.add(op);
				}
				else
				{
					LOGGER.log(Level.WARNING, getClass().getSimpleName() + ": Couldn't find option: " + stat);
				}
			}
		}
		
		public void applyBonus(Player player)
		{
			applyBonus(player, List.of());
		}
		
		void applyBonus(Player player, List<AugmentationStatBonus> others)
		{
			// make sure the bonuses are not applied twice..
			if (_active)
			{
				return;
			}
			
			for (Options op : _options)
			{
				apply(player, op, others);
			}
			
			_active = true;
		}
		
		private void apply(Player player, Options op, List<AugmentationStatBonus> others)
		{
			final boolean copy = op.hasPassiveSkill() && others.stream().anyMatch(other -> other.gave(op.getPassiveSkill().getId()));
			op.apply(player, copy);
			if (copy)
			{
				_copies.add(op);
			}
		}
		
		/** @return whether this item is what put the passive skill in the wearer's skill list */
		private boolean gave(int skillId)
		{
			return _active && _options.stream().anyMatch(op -> op.hasPassiveSkill() && (op.getPassiveSkill().getId() == skillId) && !_copies.contains(op));
		}
		
		public void removeBonus(Player player)
		{
			removeBonus(player, List.of());
		}
		
		/**
		 * Two worn jewels can hold the same option or skill, and taking one off takes the shared stat changes and skill with it: the others get theirs back.
		 */
		void removeBonus(Player player, List<AugmentationStatBonus> others)
		{
			// make sure the bonuses are not removed twice
			if (!_active)
			{
				return;
			}
			
			final List<Integer> gone = new ArrayList<>(1);
			for (Options op : _options)
			{
				if (op.hasPassiveSkill() && !_copies.contains(op))
				{
					gone.add(op.getPassiveSkill().getId());
				}
				
				op.remove(player, _copies.remove(op));
			}
			
			_active = false;
			
			for (AugmentationStatBonus other : others)
			{
				if (!other._active)
				{
					continue;
				}
				
				for (Options op : other._options)
				{
					if (_options.contains(op) || (op.hasPassiveSkill() && gone.contains(op.getPassiveSkill().getId())))
					{
						op.remove(player, other._copies.remove(op));
						other.apply(player, op, others.stream().filter(o -> o != other).toList());
					}
				}
			}
		}
	}
	
	/**
	 * Get the augmentation "id" used in serverpackets.
	 * @return augmentationId
	 */
	public int getAugmentationId()
	{
		return _effectsId;
	}
	
	/**
	 * Applies the bonuses to the player.
	 * @param player
	 */
	public void applyBonus(Player player)
	{
		_bonus.applyBonus(player, otherWornBonuses(player));
	}
	
	/**
	 * Removes the augmentation bonuses from the player.
	 * @param player
	 */
	public void removeBonus(Player player)
	{
		if (_bonus._active) // an item that was never worn is removed with any actor, also none
		{
			_bonus.removeBonus(player, otherWornBonuses(player));
		}
	}
	
	private List<AugmentationStatBonus> otherWornBonuses(Player player)
	{
		final List<AugmentationStatBonus> others = new ArrayList<>();
		for (Item item : player.getInventory().getPaperdollItems())
		{
			final Augmentation other = item.getAugmentation();
			if ((other != null) && (other != this))
			{
				others.add(other._bonus);
			}
		}
		
		return others;
	}
}
