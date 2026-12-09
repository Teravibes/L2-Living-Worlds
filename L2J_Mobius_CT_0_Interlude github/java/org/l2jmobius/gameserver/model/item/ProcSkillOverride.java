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
package org.l2jmobius.gameserver.model.item;

import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.skill.Skill;

/**
 * Optional module hook: swaps the skill cast by a weapon Special Ability proc or an augment option proc skill.<br>
 * Chance rolls and conditions stay stock, only the cast skill changes. Register with {@link #instance}; {@code null} (default) = stock behaviour.
 */
@FunctionalInterface
public interface ProcSkillOverride
{
	/**
	 * @param caster the creature whose proc fires
	 * @param weapon the caster's active weapon instance, can be {@code null}
	 * @param stock the template skill
	 * @return the skill to cast, {@code stock} for stock behaviour, {@code null} to skip the cast
	 */
	Skill override(Creature caster, Item weapon, Skill stock);
	
	/** Holder of the active hook, set by a module (interfaces cannot hold a volatile field). */
	final class Hook
	{
		public static volatile ProcSkillOverride instance = null;
		
		private Hook()
		{
		}
		
		/**
		 * @param caster the creature whose proc fires
		 * @param stock the template skill
		 * @return the skill to cast ({@code null} = skip); {@code stock} when no hook is set
		 */
		public static Skill resolve(Creature caster, Skill stock)
		{
			final ProcSkillOverride hook = instance;
			return hook == null ? stock : hook.override(caster, caster.getActiveWeaponInstance(), stock);
		}
	}
}
