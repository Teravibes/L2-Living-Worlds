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
package org.l2jmobius.gameserver.taskmanagers;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tells the auto potion loop when to send "out of potions": once when a player runs out, and again only after they had potions again and ran out again.
 */
public class AutoPotionNotice
{
	private final Set<Object> _warned = ConcurrentHashMap.newKeySet();
	
	/**
	 * @param player the player key
	 * @param hasPotions whether the player has any potion for the enabled kinds
	 * @return true when the "out of potions" message should be sent now
	 */
	public boolean outOfPotions(Object player, boolean hasPotions)
	{
		if (hasPotions)
		{
			_warned.remove(player);
			return false;
		}
		
		return _warned.add(player);
	}
	
	public void clear(Object player)
	{
		_warned.remove(player);
	}
}
