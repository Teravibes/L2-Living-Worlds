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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The materials and recipes crafters are short of, posted in their town like a player's "WTB" shout: an entry names the
 * item, how many, who wants it and for which piece. Hunters whose level fits a zone that drops it take it up and hunt
 * there; what they bring in sells to the town traders, who take wanted items past their usual cap, and that fills the
 * entry. How many hunters chase one entry follows how many are wanted and how fast one hunter finds them, so 600 Varnish
 * gets several and 3 Animal Bones one. An entry is dropped when it is filled or runs out of time (about twice the
 * expected time once someone chases it), and the same want is not posted again for a while after it ran out. Kept in
 * memory: after a restart the crafters post again what they still lack. Thread safe; pure (no game types).
 */
public final class WantedList
{
	/**
	 * @param enabled whether crafters post wants at all
	 * @param targetHours how long the chasers together should take to bring an entry in; more are sent when one would take longer
	 * @param maxChasers the most hunters on one entry
	 * @param maxHours how long an entry stays up when nobody can chase it, and the most time it ever gets
	 * @param minRecipeChasers the fewest hunters sent after a recipe wanted for itself (a server recipe goal or a shot crafter's
	 *            recipe, FPC-468): one recipe would otherwise always get a single hunter, since one is all the count asks for
	 */
	public record Params(boolean enabled, double targetHours, int maxChasers, double maxHours, int minRecipeChasers)
	{
		public Params(boolean enabled, double targetHours, int maxChasers, double maxHours)
		{
			this(enabled, targetHours, maxChasers, maxHours, 1);
		}

		public static Params defaults()
		{
			return new Params(true, 4.0, 5, 24.0, 3);
		}
	}

	/** One want. */
	public static final class Entry
	{
		private final String _town;
		private final int _itemId;
		private final int _productId;
		private final long _wantedBy;
		private final long _posted;
		private long _count;
		private long _filled;
		private long _deadline;
		private int _needed = 1;
		private final Set<Long> _chasers = new HashSet<>();

		Entry(String town, int itemId, int productId, long wantedBy, long count, long now, long deadline)
		{
			_town = town;
			_itemId = itemId;
			_productId = productId;
			_wantedBy = wantedBy;
			_count = count;
			_posted = now;
			_deadline = deadline;
		}

		/** @return the town it was posted in */
		public String town()
		{
			return _town;
		}

		/** @return the item wanted */
		public int itemId()
		{
			return _itemId;
		}

		/** @return the piece it is for */
		public int productId()
		{
			return _productId;
		}

		/** @return the crafter who wants it */
		public long wantedBy()
		{
			return _wantedBy;
		}

		/** @return when it was posted */
		public long posted()
		{
			return _posted;
		}

		/** @return how many are still wanted */
		public synchronized long remaining()
		{
			return Math.max(0L, _count - _filled);
		}

		/** @return how many were brought in so far */
		public synchronized long filled()
		{
			return _filled;
		}

		/** @return when it is dropped if not filled */
		public synchronized long deadline()
		{
			return _deadline;
		}

		/** @return how many hunters it wants chasing it */
		public synchronized int needed()
		{
			return _needed;
		}

		/** @return the hunters chasing it */
		public synchronized Set<Long> chasers()
		{
			return Set.copyOf(_chasers);
		}

		/** @return whether it is a recipe wanted for itself (a server recipe goal or a shot crafter's recipe), not a material for a piece */
		public boolean recipe()
		{
			return _productId == _itemId;
		}

		private String key()
		{
			return WantedList.key(_productId, _itemId);
		}
	}

	private static String key(int productId, int itemId)
	{
		return productId + "|" + itemId;
	}

	private final Map<String, Entry> _entries = new LinkedHashMap<>();
	private final Map<String, Long> _cooldown = new HashMap<>(); // key -> no repost before this time
	private final Map<Long, String> _chasing = new HashMap<>(); // hunter -> entry key
	private volatile Params _params = Params.defaults();

	public void setParams(Params params)
	{
		_params = (params == null) ? Params.defaults() : params;
	}

	public Params params()
	{
		return _params;
	}

	/**
	 * A crafter posts what it lacks for a piece. Posting again for the same piece and item only raises the count to what is
	 * lacking now; it never stacks up.
	 * @return the entry, or null when wants are off, nothing is lacking, or the same want ran out of time not long ago
	 */
	public synchronized Entry want(String town, int itemId, int productId, long wantedBy, long count, long now)
	{
		final Params params = _params;
		final String key = key(productId, itemId);
		if (!params.enabled() || (count <= 0L) || (now < _cooldown.getOrDefault(key, Long.MIN_VALUE)))
		{
			return null;
		}
		final Entry entry = _entries.get(key);
		if (entry != null)
		{
			synchronized (entry)
			{
				entry._count = Math.max(entry._count, entry._filled + count);
			}
			return entry;
		}
		final Entry added = new Entry(town, itemId, productId, wantedBy, count, now, now + hoursMs(params.maxHours()));
		_entries.put(key, added);
		return added;
	}

	/**
	 * A standing want (a clan goal's farm, FPC-758): set to what is lacking now and kept open while the goal runs, with no cooldown
	 * after a deadline. Its owner takes it down with {@link #withdraw(int, long)} when the goal is met, paused or cancelled.
	 * @param count what is still lacking (0 or less takes this item's want down)
	 * @return the entry, or null when wants are off or nothing is lacking
	 */
	public synchronized Entry hold(String town, int itemId, int productId, long wantedBy, long count, long now)
	{
		if (count <= 0L)
		{
			final Entry gone = _entries.get(key(productId, itemId));
			if ((gone != null) && (gone.wantedBy() == wantedBy))
			{
				drop(gone);
			}
			return null;
		}
		if (!_params.enabled())
		{
			return null;
		}
		final String key = key(productId, itemId);
		_cooldown.remove(key);
		final Entry entry = _entries.get(key);
		final long deadline = now + hoursMs(_params.maxHours());
		if (entry == null)
		{
			final Entry added = new Entry(town, itemId, productId, wantedBy, count, now, deadline);
			_entries.put(key, added);
			return added;
		}
		synchronized (entry)
		{
			entry._count = entry._filled + count;
			entry._deadline = Math.max(entry._deadline, deadline);
		}
		return entry;
	}

	/**
	 * A hunter takes up a want, or keeps the one it chases.
	 * @param hunter the hunter
	 * @param rateOf how many of an item an hour this hunter would bring in from the best zone for it (0 or less: it cannot)
	 * @param now the time
	 * @return the entry it chases, or null
	 */
	public synchronized Entry chase(long hunter, java.util.function.IntToDoubleFunction rateOf, long now)
	{
		return chase(hunter, rateOf, entry -> true, now);
	}

	/**
	 * As {@link #chase(long, java.util.function.IntToDoubleFunction, long)}, only for the entries this hunter may take: one
	 * it chases that it may no longer take is let go.
	 * @param may the entries it may take
	 */
	public synchronized Entry chase(long hunter, java.util.function.IntToDoubleFunction rateOf, java.util.function.Predicate<Entry> may, long now)
	{
		expire(now);
		final String held = _chasing.get(hunter);
		if (held != null)
		{
			final Entry entry = _entries.get(held);
			if ((entry != null) && may.test(entry))
			{
				return entry;
			}
			release(hunter);
		}
		final Params params = _params;
		for (Entry entry : _entries.values())
		{
			if ((entry.wantedBy() == hunter) || !may.test(entry))
			{
				continue;
			}
			final double rate = rateOf.applyAsDouble(entry.itemId());
			if (rate <= 0.0)
			{
				continue;
			}
			synchronized (entry)
			{
				final long remaining = Math.max(0L, entry._count - entry._filled);
				// As many hunters as it takes to bring it in within the target time, at this hunter's pace.
				final int byPace = (int) Math.max(1L, Math.min(Math.max(1, params.maxChasers()), (long) Math.ceil(remaining / (rate * Math.max(0.1, params.targetHours())))));
				// A recipe wanted for itself is a rare drop: send at least the set number after it, as players would all look for it (FPC-468).
				entry._needed = entry.recipe() ? Math.max(byPace, Math.max(1, params.minRecipeChasers())) : byPace;
				if (entry._chasers.size() >= entry._needed)
				{
					continue;
				}
				if (entry._chasers.isEmpty())
				{
					// Its time runs from the first chaser: about twice what the chasers should take at the pace count (extra recipe
					// hunters do not shorten it, so the want is not dropped and put on cooldown sooner), within the longest allowed.
					final double expected = remaining / (rate * byPace);
					entry._deadline = now + Math.min(hoursMs(params.maxHours()), Math.max(hoursMs(1.0), hoursMs(2.0 * expected)));
				}
				entry._chasers.add(hunter);
			}
			_chasing.put(hunter, entry.key());
			return entry;
		}
		return null;
	}

	/** @return the entry a hunter chases, or null */
	public synchronized Entry chasing(long hunter)
	{
		final String key = _chasing.get(hunter);
		return (key == null) ? null : _entries.get(key);
	}

	/** A hunter stops chasing (it left, moved up, or found a goal of its own). */
	public synchronized void release(long hunter)
	{
		final String key = _chasing.remove(hunter);
		final Entry entry = (key == null) ? null : _entries.get(key);
		if (entry != null)
		{
			synchronized (entry)
			{
				entry._chasers.remove(hunter);
			}
		}
	}

	/** @return how many of an item are still wanted, all entries together */
	public synchronized long remaining(int itemId)
	{
		long total = 0L;
		for (Entry entry : _entries.values())
		{
			if (entry.itemId() == itemId)
			{
				total += entry.remaining();
			}
		}
		return total;
	}

	/** @return whether an item is wanted */
	public boolean isWanted(int itemId)
	{
		return remaining(itemId) > 0L;
	}

	/**
	 * Items reached a trader: the oldest entries for that item are filled first, and a filled entry is dropped.
	 * @return the entries that were filled by this
	 */
	public synchronized List<Entry> fill(int itemId, long count)
	{
		return fill(itemId, count, Long.MIN_VALUE);
	}

	/**
	 * Items reached one bot alone (its buy order or its refining, FPC-590): only that bot's entries for the item are filled.
	 * @return the entries that were filled by this
	 */
	public synchronized List<Entry> fillFor(long wantedBy, int itemId, long count)
	{
		return fill(itemId, count, wantedBy);
	}

	private List<Entry> fill(int itemId, long count, long wantedBy)
	{
		final List<Entry> done = new ArrayList<>();
		long left = count;
		for (Entry entry : new ArrayList<>(_entries.values()))
		{
			if ((left <= 0L) || (entry.itemId() != itemId) || ((wantedBy != Long.MIN_VALUE) && (entry.wantedBy() != wantedBy)))
			{
				continue;
			}
			synchronized (entry)
			{
				final long take = Math.min(left, Math.max(0L, entry._count - entry._filled));
				entry._filled += take;
				left -= take;
				if (entry._filled >= entry._count)
				{
					done.add(entry);
				}
			}
		}
		done.forEach(this::drop);
		return done;
	}

	/** A crafter no longer needs a piece's materials (its wish is gone or it crafted it): its wants go. */
	public synchronized void withdraw(int productId)
	{
		for (Entry entry : new ArrayList<>(_entries.values()))
		{
			if (entry.productId() == productId)
			{
				drop(entry);
			}
		}
	}

	/**
	 * Drops only the wants of a piece that one poster made: the server's recipe goals take back their own want of a recipe, never a
	 * shot crafter's want of the same recipe (FPC-444), which holds the one entry when it posted first.
	 */
	public synchronized void withdraw(int productId, long wantedBy)
	{
		for (Entry entry : new ArrayList<>(_entries.values()))
		{
			if ((entry.productId() == productId) && (entry.wantedBy() == wantedBy))
			{
				drop(entry);
			}
		}
	}

	/**
	 * Drops the entries out of time; the same want waits {@link Params#maxHours()} before it is posted again.
	 * @return the entries dropped
	 */
	public synchronized List<Entry> expire(long now)
	{
		final List<Entry> gone = new ArrayList<>();
		for (Entry entry : new ArrayList<>(_entries.values()))
		{
			if (now >= entry.deadline())
			{
				gone.add(entry);
				drop(entry);
				_cooldown.put(entry.key(), now + hoursMs(_params.maxHours()));
			}
		}
		_cooldown.values().removeIf(until -> until <= now);
		return gone;
	}

	/** @return every open entry, oldest first */
	public synchronized List<Entry> entries()
	{
		return List.copyOf(_entries.values());
	}

	/** Forgets every entry, chaser and cooldown (a population reset: the crafters that posted them are gone). */
	public synchronized void clear()
	{
		_entries.clear();
		_cooldown.clear();
		_chasing.clear();
	}

	private void drop(Entry entry)
	{
		_entries.remove(entry.key());
		_chasing.values().removeIf(key -> key.equals(entry.key()));
	}

	private static long hoursMs(double hours)
	{
		return (long) (Math.max(0.0, hours) * 3_600_000.0);
	}
}
