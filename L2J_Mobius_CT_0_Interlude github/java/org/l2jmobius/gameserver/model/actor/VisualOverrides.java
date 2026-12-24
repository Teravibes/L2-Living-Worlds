/*
 * Copyright (c) 2013 L2jMobius
 *
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.model.actor;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What a player's paperdoll slots are DRAWN as, set by modules: paperdoll slot to display item id (0 = draw nothing). Only the
 * visual packets read it; what is worn, item lists and stats are untouched. Empty (the normal case) changes nothing.
 */
public final class VisualOverrides
{
	/** No override for the slot. */
	public static final int NONE = -1;

	private final Map<Integer, Integer> _slots = new ConcurrentHashMap<>();
	private final Set<Integer> _effects = ConcurrentHashMap.newKeySet();

	public void set(int slot, int displayId)
	{
		_slots.put(slot, Math.max(0, displayId));
	}

	/** Extra P110 abnormal visual effect ids drawn on the player (e.g. a custom flame effect). */
	public void addEffect(int id)
	{
		_effects.add(id);
	}

	public void removeEffect(int id)
	{
		_effects.remove(id);
	}
	
	public void clearEffects()
	{
		_effects.clear();
	}

	public Set<Integer> getEffects()
	{
		return _effects;
	}

	public void clear()
	{
		_slots.clear();
		_effects.clear();
	}

	/** @return the id the slot is drawn as, 0 for nothing, or {@link #NONE} */
	public int get(int slot)
	{
		return _slots.getOrDefault(slot, NONE);
	}

	/** Precedence for the drawn id: override, then transmog (0 = none), then the item's display id. */
	public static int resolve(int override, int transmog, int itemDisplay)
	{
		if (override != NONE)
		{
			return override;
		}
		return (transmog > 0) ? transmog : itemDisplay;
	}
}
