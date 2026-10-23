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
package org.l2jmobius.gameserver.model.events.holders.actor.player;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.IBaseEvent;

/**
 * Living World: a craft finished (made or failed). The crafter is the player who used the recipe.
 */
public class OnPlayerCraft implements IBaseEvent
{
	private final Player _player;
	private final int _recipeId;
	private final boolean _success;
	
	public OnPlayerCraft(Player player, int recipeId, boolean success)
	{
		_player = player;
		_recipeId = recipeId;
		_success = success;
	}
	
	public Player getPlayer()
	{
		return _player;
	}
	
	public int getRecipeId()
	{
		return _recipeId;
	}
	
	public boolean isSuccess()
	{
		return _success;
	}
	
	@Override
	public EventType getType()
	{
		return EventType.ON_PLAYER_CRAFT;
	}
}
