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
package org.l2jmobius.gameserver.model.script;

import java.util.HashMap;

import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;

/**
 * A reward map by class id (the Dimensional Diamond rewards of the class transfer quests): a custom class (a module's) with no entry of its own gets the entry of the stock class it mirrors. Lookups of stock ids are plain {@link HashMap} lookups.
 */
public class ClassRewards extends HashMap<Integer, Integer>
{
	private static final long serialVersionUID = 1L;
	
	@Override
	public Integer get(Object key)
	{
		final Integer reward = super.get(key);
		if ((reward != null) || !(key instanceof Integer))
		{
			return reward;
		}
		
		final PlayerClass playerClass = PlayerClass.getPlayerClass((Integer) key);
		return ((playerClass != null) && playerClass.isCustomSlot()) ? super.get(playerClass.getMirror().getId()) : null;
	}
}
