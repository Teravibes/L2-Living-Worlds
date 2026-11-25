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
package org.l2jmobius.gameserver.managers;

import java.util.List;

import org.l2jmobius.gameserver.model.Location;

/**
 * The goods the SELL stores of the fake-player vendors are made from. A module sets one with
 * {@link FakePlayerStoreFactory#setSupply(FakePlayerStoreSupply)}; without one the SELL stores
 * are rolled as before, and with one a spot it offers too little at has no SELL store. A store line made from an offer remembers its source, and a purchase of that line goes
 * through {@link #withdraw}, {@link #paid} and {@link #restore} so whoever owns the goods is paid.
 */
public interface FakePlayerStoreSupply
{
	/**
	 * One item the supply can put in a store.
	 * @param itemId the item
	 * @param count how many it holds
	 * @param source what to hand back to the other methods (opaque to the store)
	 * @param minPrice the lowest unit price the line may be sold at, or 0 for the store's own pricing
	 * @param price the unit price the supply asks (never below minPrice), or 0 for the store's own pricing
	 * @param factor what the store's own pricing is multiplied by (the Living Population market prices, 1.0 = unchanged)
	 */
	record Offer(int itemId, int count, Object source, long minPrice, long price, double factor)
	{
		public Offer(int itemId, int count, Object source, long minPrice, long price)
		{
			this(itemId, count, source, minPrice, price, 1.0);
		}

		public Offer(int itemId, int count, Object source)
		{
			this(itemId, count, source, 0L, 0L);
		}

		public Offer(int itemId, int count, Object source, long minPrice)
		{
			this(itemId, count, source, minPrice, 0L);
		}
	}

	/**
	 * @param where where the store stands
	 * @return the goods available there, empty when there are none or the spot is not covered
	 */
	List<Offer> offers(Location where);

	/**
	 * @param source a store line's source
	 * @param itemId the item
	 * @return how many of it the supply holds now
	 */
	int available(Object source, int itemId);

	/**
	 * Takes goods out of the supply for a sale in progress.
	 * @param source the line's source
	 * @param itemId the item
	 * @param count how many
	 * @return a receipt for {@link #paid} or {@link #restore}, or null when that many are no longer there
	 */
	Object withdraw(Object source, int itemId, int count);

	/**
	 * The sale went through.
	 * @param receipt the receipt from {@link #withdraw}
	 * @param total what the buyer paid for these goods, in adena
	 */
	void paid(Object receipt, long total);

	/**
	 * The sale fell through: puts the goods back.
	 * @param receipt the receipt from {@link #withdraw}
	 */
	void restore(Object receipt);

	/**
	 * A BUY store line's demand (a bot stall's buy order, FPC-593).
	 * @param source the line's source
	 * @param itemId the item
	 * @return how many of it are still wanted; 0 when the source is not a demand this supply knows
	 */
	default int wants(Object source, int itemId)
	{
		return 0;
	}

	/**
	 * A player sold items into a BUY store line that has a source: the supply takes them and pays for them.
	 * @param source the line's source
	 * @param itemId the item
	 * @param count how many the player gave up
	 * @return the adena the player gets, or -1 when the demand is gone (the player gets the items back)
	 */
	default long delivered(Object source, int itemId, int count)
	{
		return -1L;
	}
}
