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
package handlers.skill.effects;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.managers.InstanceManager;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.instance.Door;
import org.l2jmobius.gameserver.model.conditions.Condition;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.instancezone.Instance;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.stats.BaseStat;
import org.l2jmobius.gameserver.network.SystemMessageId;

/**
 * Open Door effect implementation.<br>
 * A skill may give one chance per door level (chanceDoorLv1, chanceDoorLv2, chanceDoorLv3), as the Unlock skills do. The
 * chance is then picked by the target door's level and, for a skill that is not an item key, multiplied by the caster's
 * DEX bonus. Without those parameters the flat chance is used.
 * @author Adry_85
 */
public class OpenDoor extends AbstractEffect
{
	private final int _chance;
	private final boolean _isItem;
	private final int[] _doorLevelChances;
	
	public OpenDoor(Condition attachCond, Condition applyCond, StatSet set, StatSet params)
	{
		super(attachCond, applyCond, set, params);
		
		_chance = params.getInt("chance", 0);
		_isItem = params.getBoolean("isItem", false);
		if (params.contains("chanceDoorLv1") || params.contains("chanceDoorLv2") || params.contains("chanceDoorLv3"))
		{
			_doorLevelChances = new int[]
			{
				params.getInt("chanceDoorLv1", 0),
				params.getInt("chanceDoorLv2", 0),
				params.getInt("chanceDoorLv3", 0)
			};
		}
		else
		{
			_doorLevelChances = null;
		}
	}
	
	@Override
	public boolean isInstant()
	{
		return true;
	}
	
	@Override
	public void onStart(Creature effector, Creature effected, Skill skill)
	{
		if (!effected.isDoor())
		{
			return;
		}
		
		Door door = effected.asDoor();
		
		// Check if door in the different instance
		if (effector.getInstanceId() != door.getInstanceId())
		{
			// Search for the instance
			final Instance inst = InstanceManager.getInstance().getInstance(effector.getInstanceId());
			if (inst == null)
			{
				// Instance not found
				return;
			}
			
			final Door instanceDoor = inst.getDoor(door.getId());
			if (instanceDoor != null)
			{
				// Door found
				door = instanceDoor;
			}
			
			// Checking instance again
			if (effector.getInstanceId() != door.getInstanceId())
			{
				return;
			}
		}
		
		if ((!door.isOpenableBySkill() && !_isItem))
		{
			effector.sendPacket(SystemMessageId.THIS_DOOR_CANNOT_BE_UNLOCKED);
			return;
		}
		
		double chance = _chance;
		if (_doorLevelChances != null)
		{
			final int level = door.getLevel();
			chance = ((level >= 1) && (level <= _doorLevelChances.length)) ? _doorLevelChances[level - 1] : 0;
			if (!_isItem)
			{
				chance *= BaseStat.DEX.calcBonus(effector);
			}
		}
		
		if ((Rnd.get(100) < chance) && !door.isOpen())
		{
			door.openMe();
		}
		else
		{
			effector.sendPacket(SystemMessageId.YOU_HAVE_FAILED_TO_UNLOCK_THE_DOOR);
		}
	}
}
