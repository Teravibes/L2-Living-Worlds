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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.config.custom.OfflineTradeConfig;
import org.l2jmobius.gameserver.data.sql.OfflineTraderTable;
import org.l2jmobius.gameserver.fermata.market.PrivateStoreMarket;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.holders.RequestTrade;
import org.l2jmobius.gameserver.network.holders.TradeItem;
import org.l2jmobius.gameserver.network.holders.TradeList;

/**
 * Bots at players' stores (FPC-599): a bot staying in a town where a player keeps a store goes live next to it, walks up
 * and trades there through the game's own private store trade. It buys what its open buy orders want (a crafter's
 * materials, a gear wish) at no more than the order pays, and the goods go where an order's goods go (held for it in the
 * order's town). It sells into a player's buy store from its own listings in that town when the store pays at least what
 * the trader would. Offline stores count too: the bot is made live there even with nobody near.
 * <p>
 * At most {@link #PER_STORE_HOUR} bot visits a store an hour, one visit a bot and store an hour, {@link #MAX_VISITS} at once.
 * Planning runs on the population thread (living clock, which runs at 1x while bots can go live), the walk and the trade on the game thread in the bot's live step.
 */
final class StoreVisits implements HotColdHandoff.StoreVisitor
{
	private static final Logger LOGGER = Logger.getLogger(StoreVisits.class.getName());

	/** What the visits need from the population. */
	interface Host
	{
		BuyOrders book();

		TownStock townStock();

		ZoneCatalog catalog();

		HotColdHandoff handoff();

		List<ColdBot> bots();

		/** @return what the town trader pays a bot for one of an item */
		long traderPrice(int itemId);

		/** Books goods a bot's order bought at a player's store: held for the buyer in the order's town, its wants filled. */
		void delivered(BuyOrders.Fill fill);
	}

	/**
	 * One planned visit.
	 * @param bot the bot
	 * @param store the store's character
	 * @param town where
	 * @param botBuys the bot buys at a sell store (else it sells into a buy store)
	 * @param orderId the bot's order a purchase is for (0 for a sale)
	 * @param itemId the item
	 * @param count how many
	 * @param price the store's price for one
	 * @param plannedAt living clock
	 */
	record Visit(long bot, int store, String town, boolean botBuys, long orderId, int itemId, long count, long price, long plannedAt)
	{
	}

	static final int PER_STORE_HOUR = 3;
	static final int MAX_VISITS = 5;
	private static final long HOUR_MS = 3_600_000L;
	private static final long VISIT_LIMIT_MS = 180_000L; // a bot that cannot reach the store in this time gives up
	private static final long DWELL_MS = 3_000L; // it looks at the store a moment before it trades
	private static final double STAND_OFF = 70.0;

	private final Host _host;
	private volatile boolean _on;
	private final Map<Long, Visit> _visits = new ConcurrentHashMap<>();
	private final Map<Long, Long> _arrivedAt = new ConcurrentHashMap<>();
	private final Map<Integer, Deque<Long>> _storeVisits = new HashMap<>(); // under this
	private final Map<String, Long> _pairs = new HashMap<>(); // "bot:store" to the last visit, under this

	StoreVisits(Host host)
	{
		_host = host;
	}

	/** @param on BotsAtPlayerStores */
	void configure(boolean on)
	{
		_on = on;
		if (!on)
		{
			for (Visit visit : new ArrayList<>(_visits.values()))
			{
				finish(visit);
			}
		}
	}

	/** @return the visits under way, for the log and the Market view */
	List<Visit> visits()
	{
		return new ArrayList<>(_visits.values());
	}

	/**
	 * Looks at the players' stores and sends a bot to each that has a deal for one (population thread).
	 * @param now the living clock
	 */
	synchronized void plan(long now)
	{
		final ZoneCatalog catalog = _host.catalog();
		final HotColdHandoff handoff = _host.handoff();
		if (!_on || (catalog == null) || (handoff == null) || (_visits.size() >= MAX_VISITS))
		{
			return;
		}
		_pairs.values().removeIf(at -> (now - at) >= HOUR_MS);
		// The bots staying in each town now that could go live (or are).
		final Map<String, List<ColdBot>> inTown = new HashMap<>();
		for (ColdBot bot : _host.bots())
		{
			final String activity = bot.getActivity();
			if ((bot.getTown() != null) && (ColdLife.IN_TOWN.equals(activity) || ColdLife.AFK.equals(activity)) && !_visits.containsKey(bot.getId()) && (handoff.isHot(bot.getId()) || handoff.canGoHot(bot, now)))
			{
				inTown.computeIfAbsent(bot.getTown(), k -> new ArrayList<>()).add(bot);
			}
		}
		if (inTown.isEmpty())
		{
			return;
		}
		final PhantomManager phantoms = PhantomManager.getInstance();
		for (Player store : World.getInstance().getPlayers())
		{
			if (_visits.size() >= MAX_VISITS)
			{
				return;
			}
			final PrivateStoreType type = store.getPrivateStoreType();
			if (((type != PrivateStoreType.SELL) && (type != PrivateStoreType.BUY)) || phantoms.isPhantom(store) || !roomAt(store.getObjectId(), now))
			{
				continue; // a package store is all or nothing: left to players
			}
			final String town = LivingPopulationStalls.townAt(catalog, store.getX(), store.getY());
			final List<ColdBot> bots = (town == null) ? null : inTown.get(town);
			if ((bots == null) || bots.isEmpty())
			{
				continue;
			}
			final Visit visit = (type == PrivateStoreType.SELL) ? buyDeal(store, town, bots, now) : sellDeal(store, town, bots, now);
			final ColdBot bot = (visit == null) ? null : bots.stream().filter(b -> b.getId() == visit.bot()).findFirst().orElse(null);
			if ((bot == null) || !handoff.goLiveForVisit(bot, now))
			{
				continue;
			}
			_visits.put(visit.bot(), visit);
			_storeVisits.computeIfAbsent(store.getObjectId(), k -> new ArrayDeque<>()).addLast(now);
			_pairs.put(visit.bot() + ":" + store.getObjectId(), now);
			bots.remove(bot);
			{
				bot.getDecisions().add(now, null, "Goes to " + store.getName() + "'s store in " + town + " to " + (visit.botBuys() ? "buy " : "sell ") + DecisionLog.num(visit.count()) + " of item " + visit.itemId() + " at " + DecisionLog.num(visit.price()) + " each");
			}
		}
	}

	/** @return whether a store may take another bot visit this hour */
	private boolean roomAt(int store, long now)
	{
		final Deque<Long> times = _storeVisits.get(store);
		if (times == null)
		{
			return true;
		}
		while (!times.isEmpty() && ((now - times.peekFirst()) >= HOUR_MS))
		{
			times.pollFirst();
		}
		if (times.isEmpty())
		{
			_storeVisits.remove(store);
			return true;
		}
		return times.size() < PER_STORE_HOUR;
	}

	/** @return a purchase at a player's sell store for one of the town's bots' open orders, or null */
	private Visit buyDeal(Player store, String town, List<ColdBot> bots, long now)
	{
		final TradeList list = store.getSellList();
		if (list == null)
		{
			return null;
		}
		final Set<Long> here = new java.util.HashSet<>();
		bots.forEach(bot -> here.add(bot.getId()));
		final List<BuyOrders.Order> orders = _host.book().orders();
		for (TradeItem item : new ArrayList<>(list.getItems()))
		{
			if ((item.getItem() == null) || (item.getEnchant() > 0) || (item.getCount() < 1) || (item.getPrice() < 1))
			{
				continue;
			}
			for (BuyOrders.Order order : orders)
			{
				if ((order.itemId() == item.getItem().getId()) && !BuyOrders.isPlayer(order.buyer()) && here.contains(order.buyer()) && order.town().equals(town) && (order.price() >= item.getPrice()) && !_pairs.containsKey(order.buyer() + ":" + store.getObjectId()))
				{
					return new Visit(order.buyer(), store.getObjectId(), town, true, order.id(), order.itemId(), Math.min(item.getCount(), order.count()), item.getPrice(), now);
				}
			}
		}
		return null;
	}

	/** @return a sale into a player's buy store from one of the town's bots' listings there, or null */
	private Visit sellDeal(Player store, String town, List<ColdBot> bots, long now)
	{
		final TradeList list = store.getBuyList();
		if (list == null)
		{
			return null;
		}
		for (TradeItem item : new ArrayList<>(list.getItems()))
		{
			if ((item.getItem() == null) || (item.getCount() < 1) || (item.getPrice() < 1))
			{
				continue;
			}
			final int itemId = item.getItem().getId();
			final long trader = _host.traderPrice(itemId);
			if ((trader <= 0L) || (item.getPrice() < trader))
			{
				continue; // the trader pays more: the bot keeps its listing
			}
			for (ColdBot bot : bots)
			{
				final long listed = _host.townStock().count(town, TownStock.hunter(bot.getId()), itemId);
				if ((listed > 0L) && !_pairs.containsKey(bot.getId() + ":" + store.getObjectId()))
				{
					return new Visit(bot.getId(), store.getObjectId(), town, false, 0L, itemId, Math.min(item.getCount(), listed), item.getPrice(), now);
				}
			}
		}
		return null;
	}

	@Override
	public boolean visit(ColdBot bot, Player player, long now, Predicate<ZoneCatalog.Point> walkTo)
	{
		final Visit visit = _visits.get(bot.getId());
		if (visit == null)
		{
			return false;
		}
		final Player store = World.getInstance().getPlayer(visit.store());
		final PrivateStoreType wanted = visit.botBuys() ? PrivateStoreType.SELL : PrivateStoreType.BUY;
		final String activity = bot.getActivity();
		if (((now - visit.plannedAt()) >= VISIT_LIMIT_MS) || (store == null) || (store.getPrivateStoreType() != wanted) || !visit.town().equals(bot.getTown()) || !(ColdLife.IN_TOWN.equals(activity) || ColdLife.AFK.equals(activity)) || player.isDead() || player.isInStoreMode())
		{
			finish(visit);
			return false;
		}
		final double dx = player.getX() - store.getX();
		final double dy = player.getY() - store.getY();
		final double length = Math.max(1.0, Math.hypot(dx, dy));
		final ZoneCatalog.Point spot = new ZoneCatalog.Point((int) (store.getX() + ((dx / length) * STAND_OFF)), (int) (store.getY() + ((dy / length) * STAND_OFF)), store.getZ());
		if (!walkTo.test(spot))
		{
			return true; // still on its way
		}
		final Long arrived = _arrivedAt.putIfAbsent(bot.getId(), now);
		if ((arrived == null) || ((now - arrived) < DWELL_MS))
		{
			return true;
		}
		try
		{
			if (visit.botBuys())
			{
				buy(visit, bot, player, store);
			}
			else
			{
				sell(visit, bot, player, store);
			}
		}
		catch (Exception e)
		{
			LOGGER.warning("LivingPopulation: " + bot.getName() + " at " + store.getName() + "'s store failed: " + e.getMessage());
		}
		finish(visit);
		return false;
	}

	/** The bot buys at a player's sell store for its order: the order's held adena pays, what is left of it stays the bot's. */
	private void buy(Visit visit, ColdBot bot, Player player, Player store)
	{
		final TradeList list = store.getSellList();
		TradeItem line = null;
		for (TradeItem item : new ArrayList<>(list.getItems()))
		{
			if ((item.getItem() != null) && (item.getItem().getId() == visit.itemId()) && (item.getPrice() == visit.price()) && (item.getEnchant() == 0) && (item.getCount() > 0))
			{
				line = item;
				break;
			}
		}
		final BuyOrders.Order order = _host.book().order(visit.orderId());
		if ((line == null) || (order == null) || (order.price() < visit.price()))
		{
			return;
		}
		final int count = (int) Math.min(Math.min(visit.count(), line.getCount()), order.count());
		final BuyOrders.Fill fill = (count < 1) ? null : _host.book().fillOrder(order.id(), count);
		if ((fill == null) || (fill.paid() > Integer.MAX_VALUE))
		{
			if (fill != null)
			{
				_host.book().undo(List.of(fill));
			}
			return;
		}
		final Set<Integer> had = new java.util.HashSet<>();
		long before = 0L;
		for (Item item : player.getInventory().getAllItemsByItemId(visit.itemId()))
		{
			had.add(item.getObjectId());
			before += item.getCount();
		}
		player.addAdena(ItemProcessType.REFUND, (int) fill.paid(), null, false); // the order's held adena, for this purchase
		EconomyLedger.get().hotAdjust(bot.getId(), fill.paid());
		final int result = list.privateStoreBuy(player, Set.of(new RequestTrade(line.getObjectId(), count, line.getPrice())));
		PrivateStoreMarket.touch(store);
		long after = 0L;
		for (Item item : player.getInventory().getAllItemsByItemId(visit.itemId()))
		{
			after += item.getCount();
		}
		final long got = Math.max(0L, Math.min(count, after - before));
		BuyOrders.Fill booked = fill;
		if (got < count)
		{
			// Nothing (or less) bought: the order gets its adena back, for the part not bought.
			_host.book().undo(List.of(fill));
			booked = (got > 0L) ? _host.book().fillOrder(order.id(), got) : null;
			final long back = fill.paid() - ((booked == null) ? 0L : booked.paid());
			player.reduceAdena(ItemProcessType.REFUND, (int) Math.min(back, player.getAdena()), null, false);
			EconomyLedger.get().hotAdjust(bot.getId(), -back);
			if (booked == null)
			{
				if (result == 0)
				{
					closeIfEmpty(store, list);
				}
				return;
			}
		}
		// The goods go where an order's goods go: held for the buyer in the order's town, out of the live bag.
		long left = booked.count();
		for (Item item : new ArrayList<>(player.getInventory().getAllItemsByItemId(visit.itemId())))
		{
			if (left < 1L)
			{
				break;
			}
			if (had.contains(item.getObjectId()) && !item.isStackable())
			{
				continue; // its own copy, not the bought one
			}
			final int part = (int) Math.min(left, item.getCount());
			if (player.destroyItem(ItemProcessType.TRANSFER, item.getObjectId(), part, null, false))
			{
				left -= part;
			}
		}
		_host.delivered(new BuyOrders.Fill(booked.order(), booked.count() - left, booked.paid()));
		closeIfEmpty(store, list);
		bot.getDecisions().add(LivingClock.now(), null, "Bought " + DecisionLog.num(booked.count()) + " of item " + visit.itemId() + " at " + store.getName() + "'s store in " + visit.town() + " for " + DecisionLog.num(booked.count() * visit.price()) + " adena, for its buy order");
	}

	/** The bot sells into a player's buy store from its own listing in that town. */
	private void sell(Visit visit, ColdBot bot, Player player, Player store)
	{
		final TradeList list = store.getBuyList();
		final ItemTemplate template = org.l2jmobius.gameserver.data.xml.ItemData.getInstance().getTemplate(visit.itemId());
		final long owner = TownStock.hunter(bot.getId());
		final int count = (int) Math.min(visit.count(), _host.townStock().count(visit.town(), owner, visit.itemId()));
		if ((template == null) || (count < 1))
		{
			return;
		}
		final List<TownStock.Listing> taken = _host.townStock().take(visit.town(), owner, visit.itemId(), count);
		if (taken == null)
		{
			return;
		}
		// Into the live bag for the trade.
		final List<Item> given = new ArrayList<>();
		if (template.isStackable())
		{
			final Item item = player.addItem(ItemProcessType.TRANSFER, visit.itemId(), count, null, false);
			if (item != null)
			{
				given.add(item);
			}
		}
		else
		{
			for (int i = 0; i < count; i++)
			{
				final Item item = player.addItem(ItemProcessType.TRANSFER, visit.itemId(), 1, null, false);
				if (item != null)
				{
					given.add(item);
				}
			}
		}
		final long adenaBefore = player.getAdena();
		final List<RequestTrade> trades = new ArrayList<>();
		if (template.isStackable() && !given.isEmpty())
		{
			trades.add(new RequestTrade(given.get(0).getObjectId(), visit.itemId(), count, (int) visit.price()));
		}
		else
		{
			for (Item item : given)
			{
				trades.add(new RequestTrade(item.getObjectId(), visit.itemId(), 1, (int) visit.price()));
			}
		}
		final boolean sold = !trades.isEmpty() && list.privateStoreSell(player, trades.toArray(new RequestTrade[0]));
		PrivateStoreMarket.touch(store);
		// Whatever did not sell goes back out of the bag into its listing.
		long unsold = 0L;
		for (Item item : given)
		{
			final Item still = player.getInventory().getItemByObjectId(item.getObjectId());
			if (still != null)
			{
				unsold += still.getCount();
				player.destroyItem(ItemProcessType.TRANSFER, still, null, false);
			}
		}
		if (unsold > 0L)
		{
			_host.townStock().add(visit.town(), owner, visit.itemId(), unsold, taken.get(0).listedAt());
		}
		if (!sold)
		{
			return;
		}
		final long paid = Math.max(0L, player.getAdena() - adenaBefore);
		closeIfEmpty(store, list);
		bot.getDecisions().add(LivingClock.now(), null, "Sold " + DecisionLog.num(count - unsold) + " of item " + visit.itemId() + " from its listing into " + store.getName() + "'s buy store in " + visit.town() + " for " + DecisionLog.num(paid) + " adena");
	}

	/** As the store packets do after a trade: the offline record follows, and an emptied store closes. */
	private static void closeIfEmpty(Player store, TradeList list)
	{
		if (OfflineTradeConfig.OFFLINE_TRADE_ENABLE && OfflineTradeConfig.STORE_OFFLINE_TRADE_IN_REALTIME && ((store.getClient() == null) || store.getClient().isDetached()))
		{
			OfflineTraderTable.getInstance().onTransaction(store, list.getItemCount() == 0, false);
		}
		if (list.getItemCount() == 0)
		{
			store.setPrivateStoreType(PrivateStoreType.NONE);
			store.broadcastUserInfo();
		}
	}

	private void finish(Visit visit)
	{
		_visits.remove(visit.bot(), visit);
		_arrivedAt.remove(visit.bot());
		final HotColdHandoff handoff = _host.handoff();
		if (handoff != null)
		{
			handoff.endVisit(visit.bot());
		}
	}
}
