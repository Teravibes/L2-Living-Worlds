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
package org.l2jmobius.gameserver.livingpop;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Rows whose stored copy is older than their object, written later (ColdBotDao above speed 1). A row is only marked; the
 * flush writes the object as it is by then, so a row marked many times is written once and an older state never lands over a
 * newer one. Any thread may mark, unmark and flush.
 * @param <T> the row's object (compared by equals, like a set)
 */
public final class WriteBehind<T>
{
	private final Set<T> _dirty = ConcurrentHashMap.newKeySet();

	/** @param row the row to write at the next flush */
	public void mark(T row)
	{
		_dirty.add(row);
	}

	/** @param row a row that is written now or gone: the next flush leaves it out */
	public void unmark(T row)
	{
		_dirty.remove(row);
	}

	/** @return whether no row waits */
	public boolean isEmpty()
	{
		return _dirty.isEmpty();
	}

	/**
	 * Writes every marked row. A row is unmarked before its write, so a change marked during the write is written by the
	 * next flush; a row whose write fails stays marked.
	 * @param write writes one row, true on success
	 * @return how many writes failed
	 */
	public int flush(Predicate<T> write)
	{
		int failed = 0;
		@SuppressWarnings("unchecked")
		final T[] rows = (T[]) _dirty.toArray();
		for (T row : rows)
		{
			if (_dirty.remove(row) && !write.test(row))
			{
				_dirty.add(row);
				failed++;
			}
		}
		return failed;
	}
}
