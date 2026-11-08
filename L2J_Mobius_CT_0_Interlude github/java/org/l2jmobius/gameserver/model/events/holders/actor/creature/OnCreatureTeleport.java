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
package org.l2jmobius.gameserver.model.events.holders.actor.creature;

import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.IBaseEvent;

/**
 * A creature is about to teleport. Fired before anything moves; a listener that returns a terminating TerminateReturn
 * refuses the teleport, and the creature stays where it is. ON_CREATURE_TELEPORTED still fires after a teleport that happens.
 * <p>
 * Every teleport asks, forced ones too: a boat's oust, a zone sending a player out (boss, siege, no-restart, Olympiad stadium), an
 * instance's exit, an Olympiad port, entering and leaving observer mode. Their callers change state first (a vehicle left, an instance
 * id or a mode set), so a listener refuses only what is safe to refuse and returns {@code null} otherwise; a refusal should be
 * {@code new TerminateReturn(true, true, true)} so another listener cannot mask it. A dead or reviving creature is never asked.
 * Gatekeepers ask before taking the fee (Creature.isTeleportRefused); a skill's own items are better refused at ON_CREATURE_SKILL_USE.
 */
public class OnCreatureTeleport implements IBaseEvent
{
	private final Creature _creature;
	private final int _x;
	private final int _y;
	private final int _z;
	private final int _instanceId;
	
	public OnCreatureTeleport(Creature creature, int x, int y, int z, int instanceId)
	{
		_creature = creature;
		_x = x;
		_y = y;
		_z = z;
		_instanceId = instanceId;
	}
	
	public Creature getCreature()
	{
		return _creature;
	}
	
	public int getX()
	{
		return _x;
	}
	
	public int getY()
	{
		return _y;
	}
	
	public int getZ()
	{
		return _z;
	}
	
	/**
	 * @return the instance the teleport goes to (0 is the main world)
	 */
	public int getInstanceId()
	{
		return _instanceId;
	}
	
	@Override
	public EventType getType()
	{
		return EventType.ON_CREATURE_TELEPORT;
	}
}
