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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;

/**
 * Players' buy orders (FPC-598): a player posts an order in the town it stands in, the adena for all of it is taken at once
 * and held in the bots' order book, hunters sell into it on their town visits (when it pays at least what the trader would),
 * and what they bring waits in that town until the player collects it from the Market tab. What is left when the order runs
 * out or is cancelled goes back to the player, on its next login when it is offline.
 */
final class PlayerBuyOrders
{
	/** What the orders need from the population. */
	interface Host
	{
		BuyOrders book();

		TownStock townStock();

		ZoneCatalog catalog();

		/** @return whether the bots' buy orders run (BuyOrders, town stock shops and saving) */
		boolean ordersRun();

		/** @return the lowest price an NPC shop sells an item at, 0 when none does */
		long vendorPrice(int itemId);

		/** Gives a player adena back: now when online, else on its next login. */
		void refund(int objectId, long adena);
	}

	/** At most this many of one item in one order. */
	static final long MAX_COUNT = 1_000_000L;

	private final Host _host;
	private volatile boolean _on;
	private volatile int _max = 5;
	private volatile long _lifeMs = 48 * 3_600_000L;
	private volatile Map<String, List<Integer>> _names; // lower case name to item ids, built on first use

	PlayerBuyOrders(Host host)
	{
		_host = host;
	}

	/**
	 * @param on PlayerBuyOrders
	 * @param max PlayerBuyOrderMax: open orders a player may have
	 * @param hours PlayerBuyOrderHours: how long an order runs
	 */
	void configure(boolean on, int max, double hours)
	{
		_on = on;
		_max = Math.max(1, max);
		_lifeMs = Math.max(60_000L, Math.round(hours * 3_600_000.0));
	}

	/** @return whether players can post orders now */
	boolean isOn()
	{
		return _on && _host.ordersRun() && (_host.catalog() != null);
	}

	/** @return how many open orders a player may have */
	int max()
	{
		return _max;
	}

	/** @return a player's open orders, oldest first */
	List<BuyOrders.Order> orders(Player player)
	{
		return _host.book().ordersOf(BuyOrders.playerBuyer(player.getObjectId()));
	}

	/** @return what hunters brought a player, by town and item, waiting to be collected */
	Map<String, Map<Integer, Long>> waiting(Player player)
	{
		final Map<String, Map<Integer, Long>> waiting = new LinkedHashMap<>();
		final ZoneCatalog catalog = _host.catalog();
		if (catalog == null)
		{
			return waiting;
		}
		final long owner = TownStock.held(BuyOrders.playerBuyer(player.getObjectId()));
		for (ZoneCatalog.Town town : catalog.towns())
		{
			final Map<Integer, Long> items = _host.townStock().ownerItems(town.name(), owner);
			if (!items.isEmpty())
			{
				waiting.put(town.name(), items);
			}
		}
		return waiting;
	}

	/** @return the town a player stands in, or null */
	String townOf(Player player)
	{
		final ZoneCatalog catalog = _host.catalog();
		return (catalog == null) ? null : LivingPopulationStalls.townAt(catalog, player.getX(), player.getY());
	}

	/**
	 * Posts a player's order in the town it stands in.
	 * @param player the player
	 * @param what the item: its id or its exact name
	 * @param countText how many
	 * @param priceText adena for one
	 * @param now the time
	 * @return what to tell the player
	 */
	String post(Player player, String what, String countText, String priceText, long now)
	{
		if (!isOn())
		{
			return "Buy orders are not open on this server.";
		}
		final String town = townOf(player);
		if (town == null)
		{
			return "Post a buy order from inside a town: the goods are brought there.";
		}
		final long count = number(countText);
		final long price = number(priceText);
		if ((count < 1L) || (count > MAX_COUNT) || (price < 1L))
		{
			return "Give a count (1 to " + MAX_COUNT + ") and a price for one.";
		}
		final ItemTemplate item = find(what);
		if (item == null)
		{
			return "No tradeable item is called \"" + MarketBoard.clean(what) + "\". Use the exact name as the game shows it, or the item id.";
		}
		if (_host.vendorPrice(item.getId()) > 0L)
		{
			return "An NPC shop sells " + item.getName() + ": buy it there.";
		}
		final long buyer = BuyOrders.playerBuyer(player.getObjectId());
		if (_host.book().ordersOf(buyer).size() >= _max)
		{
			return "You have " + _max + " open orders already. Cancel one first.";
		}
		if ((count * price) > Integer.MAX_VALUE)
		{
			return "That order is too big: it would hold more than " + String.format(Locale.ROOT, "%,d", Integer.MAX_VALUE) + " adena.";
		}
		final int total = (int) (count * price);
		if (!player.reduceAdena(ItemProcessType.FEE, total, null, true))
		{
			return "You need " + String.format(Locale.ROOT, "%,d", total) + " adena on you for that order.";
		}
		if (_host.book().post(buyer, town, item.getId(), 0, count, price, now, _lifeMs) == null)
		{
			player.addAdena(ItemProcessType.REFUND, total, null, true);
			return "The order could not be posted.";
		}
		return "Posted in " + town + ": " + String.format(Locale.ROOT, "%,d", count) + " " + item.getName() + " at " + String.format(Locale.ROOT, "%,d", price) + " each, " + String.format(Locale.ROOT, "%,d", total) + " adena held. Hunters bring it here; collect it on this tab.";
	}

	/** Cancels one of a player's orders. @return what to tell the player */
	String cancel(Player player, String idText)
	{
		final long id = number(idText);
		final BuyOrders.Order order = (id < 1L) ? null : _host.book().order(id);
		if ((order == null) || (order.buyer() != BuyOrders.playerBuyer(player.getObjectId())))
		{
			return "That order is gone already.";
		}
		final BuyOrders.Order gone = _host.book().withdraw(id);
		if (gone == null)
		{
			return "That order is gone already.";
		}
		_host.refund(player.getObjectId(), gone.locked());
		return "Order cancelled: " + String.format(Locale.ROOT, "%,d", gone.locked()) + " adena came back.";
	}

	/** Hands a player what hunters brought it in the town it stands in. @return what to tell the player */
	String collect(Player player)
	{
		final String town = townOf(player);
		if (town == null)
		{
			return "Collect in the town the goods were brought to.";
		}
		final long owner = TownStock.held(BuyOrders.playerBuyer(player.getObjectId()));
		final Map<Integer, Long> items = _host.townStock().ownerItems(town, owner);
		if (items.isEmpty())
		{
			return "Nothing is waiting for you in " + town + ".";
		}
		int got = 0;
		int left = 0;
		for (Map.Entry<Integer, Long> entry : items.entrySet())
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(entry.getKey());
			if (item == null)
			{
				continue;
			}
			final long count = Math.min(entry.getValue(), item.isStackable() ? Integer.MAX_VALUE : 100L);
			final long slots = item.isStackable() ? ((player.getInventory().getItemByItemId(item.getId()) == null) ? 1L : 0L) : count;
			if (!player.getInventory().validateCapacity(slots) || !player.getInventory().validateWeight(item.getWeight() * count))
			{
				left++;
				continue;
			}
			if (_host.townStock().take(town, owner, item.getId(), count) == null)
			{
				continue;
			}
			if (item.isStackable())
			{
				player.addItem(ItemProcessType.TRANSFER, item.getId(), (int) count, null, true);
			}
			else
			{
				for (long i = 0; i < count; i++)
				{
					player.addItem(ItemProcessType.TRANSFER, item.getId(), 1, null, true); // one by one: the stock server may make only one copy per call
				}
			}
			got++;
			if (count < entry.getValue())
			{
				left++;
			}
		}
		if (got == 0)
		{
			return "Your bag is too full or heavy to take what waits for you.";
		}
		return (left > 0) ? "Collected what fits. More waits for you here." : "Collected everything waiting for you in " + town + ".";
	}

	/**
	 * @param what an item id or its exact name, case ignored
	 * @return the tradeable item it names, or null (unknown, not tradeable, or a name several tradeable items share)
	 */
	ItemTemplate find(String what)
	{
		final String text = (what == null) ? "" : what.trim();
		if (text.isEmpty())
		{
			return null;
		}
		if (text.matches("\\d{1,9}"))
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(Integer.parseInt(text));
			return ((item != null) && item.isTradeable()) ? item : null;
		}
		Map<String, List<Integer>> names = _names;
		if (names == null)
		{
			names = new HashMap<>();
			for (ItemTemplate item : ItemData.getInstance().getAllItems())
			{
				if ((item != null) && item.isTradeable())
				{
					names.computeIfAbsent(item.getName().toLowerCase(Locale.ROOT), k -> new ArrayList<>()).add(item.getId());
				}
			}
			_names = names;
		}
		final List<Integer> ids = names.get(text.toLowerCase(Locale.ROOT));
		return ((ids == null) || (ids.size() != 1)) ? null : ItemData.getInstance().getTemplate(ids.get(0));
	}

	private static long number(String text)
	{
		try
		{
			return Long.parseLong((text == null) ? "" : text.trim().replace(",", ""));
		}
		catch (NumberFormatException e)
		{
			return -1L;
		}
	}
}
