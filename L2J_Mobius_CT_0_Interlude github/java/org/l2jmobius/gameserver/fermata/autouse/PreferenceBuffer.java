package org.l2jmobius.gameserver.fermata.autouse;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BooleanSupplier;

/**
 * Bounded coalescing outbox with pinned online entries and a cache of recent committed values for a quick relog.
 */
final class PreferenceBuffer
{
	record Write(int owner, String value, long generation)
	{
	}

	private static final class Entry
	{
		String _value;
		long _generation;
		boolean _dirty;
		boolean _pinned;

		Entry(String value)
		{
			_value = value;
		}
	}

	private final int _capacity;
	private final LinkedHashMap<Integer, Entry> _entries = new LinkedHashMap<>(16, 0.75f, true);

	PreferenceBuffer(int capacity)
	{
		_capacity = capacity;
	}

	synchronized boolean contains(int owner)
	{
		return _entries.containsKey(owner);
	}

	/** Pins the owner's entry. Evicts only a clean unpinned entry; false when none can go. */
	synchronized boolean activate(int owner, String restored)
	{
		Entry entry = _entries.get(owner);
		if (entry == null)
		{
			if (_entries.size() >= _capacity)
			{
				boolean evicted = false;
				final Iterator<Map.Entry<Integer, Entry>> iterator = _entries.entrySet().iterator();
				while (iterator.hasNext())
				{
					final Entry candidate = iterator.next().getValue();
					if (!candidate._pinned && !candidate._dirty)
					{
						iterator.remove();
						evicted = true;
						break;
					}
				}

				if (!evicted)
				{
					return false;
				}
			}

			entry = new Entry(restored);
			_entries.put(owner, entry);
		}

		entry._pinned = true;
		return true;
	}

	synchronized void release(int owner)
	{
		final Entry entry = _entries.get(owner);
		if (entry != null)
		{
			entry._pinned = false;
		}
	}

	synchronized String restore(int owner, String fallback)
	{
		final Entry entry = _entries.get(owner);
		return entry == null ? fallback : entry._value;
	}

	/** A detached or replaced session may finish a running action; it must never overwrite its successor. */
	synchronized boolean trySave(int owner, String value, BooleanSupplier current)
	{
		final Entry entry = _entries.get(owner);
		if ((entry == null) || !entry._pinned || !current.getAsBoolean())
		{
			return false;
		}

		entry._value = value;
		entry._generation++;
		entry._dirty = true;
		return true;
	}

	synchronized List<Write> pending(int budget)
	{
		final List<Write> result = new ArrayList<>(Math.min(budget, _entries.size()));
		for (Map.Entry<Integer, Entry> entry : _entries.entrySet())
		{
			if (entry.getValue()._dirty)
			{
				result.add(new Write(entry.getKey(), entry.getValue()._value, entry.getValue()._generation));
				if (result.size() == budget)
				{
					break;
				}
			}
		}
		return result;
	}

	synchronized void committed(Write write)
	{
		final Entry entry = _entries.get(write.owner());
		if ((entry != null) && (entry._generation == write.generation()))
		{
			entry._dirty = false;
		}
	}
}
