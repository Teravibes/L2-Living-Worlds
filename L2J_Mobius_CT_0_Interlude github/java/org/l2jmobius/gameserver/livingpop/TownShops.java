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
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.IntPredicate;
import java.util.function.IntToLongFunction;
import java.util.function.Supplier;

import org.l2jmobius.gameserver.managers.FakePlayerStoreSupply;
import org.l2jmobius.gameserver.model.Location;

/**
 * Puts a town's stock into the shops of the fake-player vendors nearby, and pays the bots whose items sell. A shop line
 * is an offer of one item in one town; a purchase takes the items out of the stock and pays each owner their share.
 */
public final class TownShops implements FakePlayerStoreSupply
{
	/** The farthest a vendor can stand from a town's arrival point and still sell its stock. */
	private static final long MAX_DISTANCE = 6000L;

	private final TownStock _stock;
	private final Supplier<List<ZoneCatalog.Town>> _towns;
	private final PayOwner _pay;
	private final IntToLongFunction _floor;
	private final IntToLongFunction _price;
	private final IntPredicate _fish;

	/**
	 * A bot stall's goods (FPC-593): what one owner has in one town. A bot's stall sells its hunter listings and its own stock
	 * (two owners, one stall); a trader stall sells the trader's stock alone.
	 * @param town the town
	 * @param bot the bot, or {@link TownStock#TRADER} for the trader's stock
	 */
	public record Stall(String town, long bot)
	{
		long[] owners()
		{
			return (bot == TownStock.TRADER) ? new long[] { TownStock.TRADER } : new long[] { TownStock.hunter(bot), bot };
		}
	}

	/**
	 * A BUY stall line: one open buy order (FPC-593).
	 * @param orderId the order
	 */
	public record Wants(long orderId)
	{
	}

	/** The buy orders a BUY stall line stands for. */
	public interface OrderDesk
	{
		/** @return how many the order still wants, 0 when it is gone */
		long wants(long orderId);

		/**
		 * A player sold into the order: the items go to the buyer, and the order's held adena pays the player.
		 * @return the adena paid, or -1 when the order can not take that many
		 */
		long deliver(long orderId, int itemId, long count);
	}

	private volatile OrderDesk _desk;

	/** @param desk the buy orders behind the BUY stalls, or null */
	public void setOrders(OrderDesk desk)
	{
		_desk = desk;
	}

	/**
	 * @param stall a bot or trader stall
	 * @param skip items it never sells (what a named shopkeeper sells)
	 * @return what it can sell, priced as the vendors price the town's goods, the most valuable first
	 */
	public List<Offer> stallOffers(Stall stall, java.util.Set<Integer> skip)
	{
		final Map<Integer, Long> items = new java.util.HashMap<>();
		for (long owner : stall.owners())
		{
			_stock.ownerItems(stall.town(), owner).forEach((itemId, count) -> items.merge(itemId, count, Long::sum));
		}
		final List<Offer> offers = new ArrayList<>();
		items.forEach((itemId, count) ->
		{
			if (!skip.contains(itemId) && (count > 0L))
			{
				offers.add(new Offer(itemId, (int) Math.min(Integer.MAX_VALUE, count), stall, _floor.applyAsLong(itemId), _price.applyAsLong(itemId), _market.applyAsDouble(itemId)));
			}
		});
		offers.sort(java.util.Comparator.comparingLong((Offer offer) -> -Math.max(offer.price(), offer.minPrice()) * (long) offer.count()));
		return offers;
	}

	/** Pays a bot: the owner's id and the adena. */
	@FunctionalInterface
	public interface PayOwner
	{
		void pay(long owner, long adena);
	}

	/**
	 * @param stock the town stock
	 * @param towns the towns, for finding the nearest one to a shop
	 * @param pay pays an owner
	 */
	public TownShops(TownStock stock, Supplier<List<ZoneCatalog.Town>> towns, PayOwner pay)
	{
		this(stock, towns, pay, itemId -> 0L);
	}

	/**
	 * @param stock the town stock
	 * @param towns the towns, for finding the nearest one to a shop
	 * @param pay pays an owner
	 * @param floor the lowest unit price an item sells at (the Merchant's production cost plus 1), or 0 for the store's own pricing
	 */
	public TownShops(TownStock stock, Supplier<List<ZoneCatalog.Town>> towns, PayOwner pay, IntToLongFunction floor)
	{
		this(stock, towns, pay, floor, itemId -> 0L);
	}

	/**
	 * @param stock the town stock
	 * @param towns the towns, for finding the nearest one to a shop
	 * @param pay pays an owner
	 * @param floor the lowest unit price an item sells at (the Merchant's production cost plus 1), or 0 for the store's own pricing
	 * @param price the unit price a line asks (below the NPC shop's for an item a shop sells), or 0 for the store's own pricing
	 */
	public TownShops(TownStock stock, Supplier<List<ZoneCatalog.Town>> towns, PayOwner pay, IntToLongFunction floor, IntToLongFunction price)
	{
		this(stock, towns, pay, floor, price, itemId -> false);
	}

	/**
	 * @param stock the town stock
	 * @param towns the towns, for finding the nearest one to a shop
	 * @param pay pays an owner
	 * @param floor the lowest unit price an item sells at (the Merchant's production cost plus 1), or 0 for the store's own pricing
	 * @param price the unit price a line asks (below the NPC shop's for an item a shop sells), or 0 for the store's own pricing
	 * @param fish the items of which a shop offers only one kind at a time (fish, FPC-388: many kinds of them crowded out the other goods)
	 */
	public TownShops(TownStock stock, Supplier<List<ZoneCatalog.Town>> towns, PayOwner pay, IntToLongFunction floor, IntToLongFunction price, IntPredicate fish)
	{
		_stock = stock;
		_towns = towns;
		_pay = pay;
		_floor = floor;
		_price = price;
		_fish = fish;
	}

	private volatile java.util.function.IntToDoubleFunction _market = itemId -> 1.0;

	/** @param market the market factor of each item (FPC-538), applied to the store's own pricing; null for none */
	public void setMarket(java.util.function.IntToDoubleFunction market)
	{
		_market = (market == null) ? (itemId -> 1.0) : market;
	}

	@Override
	public List<Offer> offers(Location where)
	{
		final String town = nearest(where.getX(), where.getY());
		final Map<Integer, Long> items = (town == null) ? null : _stock.forSale().get(town); // never what is held for one bot (FPC-588)
		final List<Offer> offers = new ArrayList<>();
		if (items != null)
		{
			final List<Offer> fish = new ArrayList<>();
			items.forEach((itemId, count) -> (_fish.test(itemId) ? fish : offers).add(new Offer(itemId, (int) Math.min(Integer.MAX_VALUE, count), town, _floor.applyAsLong(itemId), _price.applyAsLong(itemId), _market.applyAsDouble(itemId))));
			if (!fish.isEmpty())
			{
				offers.add(fish.get(ThreadLocalRandom.current().nextInt(fish.size()))); // one kind of fish a shop, not a line for each kind
			}
		}
		return offers;
	}

	@Override
	public int available(Object source, int itemId)
	{
		if (source instanceof Stall stall)
		{
			long count = 0L;
			for (long owner : stall.owners())
			{
				count += _stock.count(stall.town(), owner, itemId);
			}
			return (int) Math.min(Integer.MAX_VALUE, count);
		}
		return (source instanceof String town) ? (int) Math.min(Integer.MAX_VALUE, _stock.count(town, itemId)) : 0;
	}

	@Override
	public Object withdraw(Object source, int itemId, int count)
	{
		if (source instanceof Stall stall)
		{
			final List<TownStock.Listing> taken = new ArrayList<>();
			long left = count;
			for (long owner : stall.owners())
			{
				final long part = Math.min(left, _stock.count(stall.town(), owner, itemId));
				final List<TownStock.Listing> got = (part < 1L) ? null : _stock.take(stall.town(), owner, itemId, part);
				if (got != null)
				{
					taken.addAll(got);
					left -= part;
				}
			}
			if (left > 0L)
			{
				_stock.restore(taken); // not that many left: nothing is sold
				return null;
			}
			return new StallReceipt(taken);
		}
		return (source instanceof String town) ? _stock.take(town, itemId, count) : null;
	}

	@Override
	public int wants(Object source, int itemId)
	{
		final OrderDesk desk = _desk;
		return ((desk != null) && (source instanceof Wants line)) ? (int) Math.min(Integer.MAX_VALUE, desk.wants(line.orderId())) : 0;
	}

	@Override
	public long delivered(Object source, int itemId, int count)
	{
		final OrderDesk desk = _desk;
		return ((desk != null) && (source instanceof Wants line)) ? desk.deliver(line.orderId(), itemId, count) : -1L;
	}

	@Override
	@SuppressWarnings("unchecked")
	public void paid(Object receipt, long total)
	{
		final List<TownStock.Listing> taken = (receipt instanceof StallReceipt stall) ? stall.taken() : (List<TownStock.Listing>) receipt;
		final List<Long> shares = TownStock.shares(taken, total);
		long count = 0L;
		for (int i = 0; i < taken.size(); i++)
		{
			_pay.pay(taken.get(i).owner(), shares.get(i));
			count += taken.get(i).count();
		}
		if ((receipt instanceof StallReceipt) && !taken.isEmpty())
		{
			_stock.noteSale(taken.get(0).itemId(), count); // an owner's take is not counted by the stock itself: the market prices see a stall sale once it is paid (FPC-596)
		}
		if (!taken.isEmpty())
		{
			EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_PLAYER, taken.get(0).town(), taken.get(0).itemId(), count, total); // only a player's purchase reaches a store sale
		}
	}

	@Override
	@SuppressWarnings("unchecked")
	public void restore(Object receipt)
	{
		_stock.restore((receipt instanceof StallReceipt stall) ? stall.taken() : (List<TownStock.Listing>) receipt);
	}

	/** What a bot stall sale took (FPC-596): told apart from a town shop's take, which the stock already counted as a sale. */
	private record StallReceipt(List<TownStock.Listing> taken)
	{
	}

	/** @return the name of the town nearest to a point, or null when none is within range */
	private String nearest(int x, int y)
	{
		String best = null;
		long bestDistance = MAX_DISTANCE * MAX_DISTANCE;
		for (ZoneCatalog.Town town : _towns.get())
		{
			final long dx = x - town.arrival().x();
			final long dy = y - town.arrival().y();
			final long distance = (dx * dx) + (dy * dy);
			if (distance < bestDistance)
			{
				bestDistance = distance;
				best = town.name();
			}
		}
		return best;
	}
}
