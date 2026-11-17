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
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * The enchant and augmentation of the pieces a Living Population bot owns but does not wear (in its bag or its warehouse). The bag
 * itself counts items by id ({@link BotItems}); this list says which of those copies are special, so a piece taken off keeps its +N
 * and its augmentation, and has them again when it is put back on (FPC-484). Only pieces with an enchant or an augmentation are
 * listed. A spare stands for one copy of its item id: there are never more spares of an id than copies held ({@link #prune}), and
 * when a copy goes, the plainest one goes first, so the best copy stays. Pure, so it is tested without a server.
 */
public final class BotSpares
{
	/**
	 * One special copy.
	 * @param itemId the item
	 * @param enchant its enchant level (0 for none)
	 * @param augmentId its augmentation id (0 for none)
	 */
	public record Spare(int itemId, int enchant, int augmentId)
	{
		/** @return whether the copy is a plain +0 one, nothing to remember */
		public boolean plain()
		{
			return (enchant <= 0) && (augmentId == 0);
		}
	}

	/** The best copy first: higher enchant, then an augmented one. */
	private static final Comparator<Spare> BEST_FIRST = Comparator.comparingInt(Spare::enchant).reversed().thenComparing(spare -> spare.augmentId() == 0);

	private final List<Spare> _spares = new ArrayList<>();

	/** Adds a copy (a plain one is ignored). */
	public synchronized void add(Spare spare)
	{
		if ((spare != null) && (spare.itemId() > 0) && !spare.plain())
		{
			_spares.add(new Spare(spare.itemId(), Math.max(0, spare.enchant()), spare.augmentId()));
		}
	}

	/**
	 * Takes the best copy of an item out of the list, as when it is put on or handed over.
	 * @param itemId the item
	 * @return the copy, or null when no copy of it is special
	 */
	public synchronized Spare take(int itemId)
	{
		Spare best = null;
		for (Spare spare : _spares)
		{
			if ((spare.itemId() == itemId) && ((best == null) || (BEST_FIRST.compare(spare, best) < 0)))
			{
				best = spare;
			}
		}
		if (best != null)
		{
			_spares.remove(best);
		}
		return best;
	}

	/** Removes one copy equal to this one (a plain one is never listed). */
	public synchronized void remove(Spare spare)
	{
		_spares.remove(spare);
	}

	/** @return the special copies of an item, the best first */
	public synchronized List<Spare> of(int itemId)
	{
		final List<Spare> out = new ArrayList<>();
		for (Spare spare : _spares)
		{
			if (spare.itemId() == itemId)
			{
				out.add(spare);
			}
		}
		out.sort(BEST_FIRST);
		return out;
	}

	/** @return the best enchant among the special copies of an item (0 when none) */
	public synchronized int bestEnchant(int itemId)
	{
		final List<Spare> copies = of(itemId);
		return copies.isEmpty() ? 0 : copies.get(0).enchant();
	}

	/**
	 * Drops the copies it no longer holds: of each item at most as many as it holds stay, the best ones.
	 * @param held what it holds, bag and warehouse (BotItems.held)
	 * @return the copies dropped, the plainest first
	 */
	public synchronized List<Spare> prune(Map<Integer, Long> held)
	{
		final List<Spare> kept = kept(held);
		final List<Spare> dropped = new ArrayList<>(_spares);
		for (Spare spare : kept)
		{
			dropped.remove(spare);
		}
		_spares.clear();
		_spares.addAll(kept);
		dropped.sort(BEST_FIRST.reversed());
		return dropped;
	}

	/**
	 * Takes the copies that went with items that left (handed to the clan, put in a store): as {@link #prune} for one item.
	 * @param itemId the item
	 * @param heldNow how many copies it holds now
	 * @return the copies that went, the plainest first
	 */
	public synchronized List<Spare> release(int itemId, long heldNow)
	{
		final List<Spare> copies = of(itemId);
		final List<Spare> out = new ArrayList<>();
		for (int i = (int) Math.max(0L, Math.min(Integer.MAX_VALUE, heldNow)); i < copies.size(); i++)
		{
			out.add(copies.get(i));
			_spares.remove(copies.get(i));
		}
		out.sort(BEST_FIRST.reversed());
		return out;
	}

	/** @return whether no copy is special */
	public synchronized boolean isEmpty()
	{
		return _spares.isEmpty();
	}

	/** @return every special copy */
	public synchronized List<Spare> all()
	{
		return List.copyOf(_spares);
	}

	/** Forgets every copy. */
	public synchronized void clear()
	{
		_spares.clear();
	}

	/**
	 * @param held what it holds, or null to write every copy
	 * @return the saved text, "itemId:enchant:augmentId;..." of the copies it holds (the list itself is left as it is: a piece on its way
	 *         from the bag onto the character is not dropped by a save that reads the row half way)
	 */
	public synchronized String encode(Map<Integer, Long> held)
	{
		final StringBuilder sb = new StringBuilder();
		for (Spare spare : (held == null) ? _spares : kept(held))
		{
			sb.append((sb.length() == 0) ? "" : ";").append(spare.itemId()).append(':').append(spare.enchant()).append(':').append(spare.augmentId());
		}
		return sb.toString();
	}

	/** Replaces the list with the saved text (a damaged entry is dropped). */
	public synchronized void decode(String text)
	{
		_spares.clear();
		if ((text == null) || text.isEmpty())
		{
			return;
		}
		for (String part : text.split(";"))
		{
			final String[] field = part.split(":");
			if (field.length != 3)
			{
				continue;
			}
			try
			{
				add(new Spare(Integer.parseInt(field[0]), Integer.parseInt(field[1]), Integer.parseInt(field[2])));
			}
			catch (NumberFormatException e)
			{
				// a damaged entry is dropped
			}
		}
	}

	/** @return of each item at most as many copies as it holds, the best ones, in list order */
	private List<Spare> kept(Map<Integer, Long> held)
	{
		final Map<Integer, List<Spare>> byItem = new HashMap<>();
		for (Spare spare : _spares)
		{
			byItem.computeIfAbsent(spare.itemId(), k -> new ArrayList<>()).add(spare);
		}
		final List<Spare> keep = new ArrayList<>();
		for (Map.Entry<Integer, List<Spare>> entry : byItem.entrySet())
		{
			final List<Spare> copies = entry.getValue();
			copies.sort(BEST_FIRST);
			final long room = held.getOrDefault(entry.getKey(), 0L);
			for (int i = 0; (i < copies.size()) && (i < room); i++)
			{
				keep.add(copies.get(i));
			}
		}
		final List<Spare> ordered = new ArrayList<>();
		final List<Spare> pool = new ArrayList<>(keep);
		for (Spare spare : _spares)
		{
			if (pool.remove(spare))
			{
				ordered.add(spare);
			}
		}
		return ordered;
	}
}
