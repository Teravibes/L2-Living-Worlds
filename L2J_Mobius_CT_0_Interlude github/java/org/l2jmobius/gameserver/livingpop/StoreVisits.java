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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.config.custom.OfflineTradeConfig;
import org.l2jmobius.gameserver.data.sql.OfflineTraderTable;
import org.l2jmobius.gameserver.data.xml.ItemData;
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
import org.l2jmobius.gameserver.network.serverpackets.StopMove;
import org.l2jmobius.gameserver.util.LocationUtil;

/**
 * Bots at players' stores (FPC-599): a bot goes live next to a player's store, walks up and trades there through the
 * game's own private store trade. It buys what its open buy orders want (a crafter's materials, a gear wish) and the
 * goods go where an order's goods go (held for it in the order's town). It sells into a player's buy store from its own
 * listings when the store pays at least what the trader would. Offline stores count too: the bot is made live there even
 * with nobody near.
 * <p>
 * The upgrade of 2026-12-30 (FPC-883 to FPC-889, see {@link StorePacing}):
 * <ul>
 * <li>FPC-883: each store has a pace. Visits are spread so what bots want from it clears in about StoreTargetHours, in
 * place of the old three visits an hour at random.</li>
 * <li>FPC-884: haggle room. A bot buys a little over its order's price (more the longer the order waited, paid from its
 * own purse) and sells a little under the trader's price (more the longer its loot waited, never at the vendor price or
 * less). The better the player's price, the sooner the next bot comes.</li>
 * <li>FPC-885: the player sees what bots pay or ask and how long the store may take, on the Market tab and in a message
 * when the store opens.</li>
 * <li>FPC-886: more buyers and sellers. Bots buy the shots and arrows they fire at a player's store when it is no dearer
 * than their usual shop, and sell spare loot from their warehouse, not only what they listed.</li>
 * <li>FPC-887: bots from every town. A bot that wants the item, or has it, in another town takes the gatekeeper over when
 * the deal still pays after the fee, nearest first.</li>
 * <li>FPC-888: visits look like a customer's: the bot browses a few seconds, faces the store, trades and stays a moment.</li>
 * <li>FPC-889: each store's pace and the bots on their way are saved, so a restart or offline mode keeps them.</li>
 * </ul>
 * At most {@link StorePacing#MAX_PER_HOUR} bot visits a store an hour, StoreVisitsAtOnce at once. Planning runs on the
 * population thread (living clock, which runs at 1x while bots can go live), the walk and the trade on the game thread in
 * the bot's live step.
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

		/** @return what the NPC vendor pays for one of an item (FPC-884: a bot never sells to a player for that or less) */
		default long vendorPrice(int itemId)
		{
			return 0L;
		}

		/** @return how long a hunter's loot waits listed before the trader buys it (HunterListingHours), in ms */
		default long listingMs()
		{
			return 24L * 3_600_000L;
		}

		/** Books goods a bot's order bought at a player's store: held for the buyer in the order's town, its wants filled. */
		void delivered(BuyOrders.Fill fill);

		/**
		 * How a trade chat deal (FPC-634) went: the bot came over and opened its store, could not come, or the deal is done.
		 * @param bot the bot
		 * @param player the player's name
		 * @param itemId the item
		 * @param outcome what happened
		 */
		default void dealNews(long bot, String player, int itemId, DealNews outcome)
		{
		}
	}

	/** What happened to a trade chat deal the bot was to finish in person (FPC-634). */
	enum DealNews
	{
		/** It stands next to the player with its store open. */
		OPENED,
		/** It could not come (not live, gone from town, sold out, the player gone): the deal falls back to its stall. */
		FAILED,
		/** It bought at the player's store, or its store next to the player closed: the deal is over. */
		DONE
	}

	/** A visit to a player's store (FPC-599). */
	static final int AT_STORE = 0;
	/** A bot that comes to a player and opens its own SELL store next to them (FPC-634). */
	static final int MEET = 1;
	/** A visit to a player's store for a deal the bot promised in trade chat (FPC-634). */
	static final int PROMISED = 2;
	/** A visit to buy the shots or arrows the bot fires (FPC-886). */
	static final int SUPPLY = 3;
	/** A visit to sell spare loot from its warehouse (FPC-886). */
	static final int FROM_WAREHOUSE = 4;

	/**
	 * One planned visit.
	 * @param bot the bot
	 * @param store the store's character
	 * @param town where
	 * @param botBuys the bot buys at a sell store (else it sells into a buy store)
	 * @param orderId the bot's order a purchase is for (0 for a sale or supplies)
	 * @param itemId the item
	 * @param count how many
	 * @param price the store's price for one
	 * @param plannedAt living clock
	 * @param kind {@link #AT_STORE}, {@link #MEET} (store is then the player the bot comes to), {@link #PROMISED}, {@link #SUPPLY} or {@link #FROM_WAREHOUSE}
	 * @param player the player's name a trade chat deal is with (null for a plain visit)
	 * @param from the town of the listing a sale comes from (FPC-887: it may be another town than the store's), or null
	 */
	record Visit(long bot, int store, String town, boolean botBuys, long orderId, int itemId, long count, long price, long plannedAt, int kind, String player, String from)
	{
		Visit(long bot, int store, String town, boolean botBuys, long orderId, int itemId, long count, long price, long plannedAt)
		{
			this(bot, store, town, botBuys, orderId, itemId, count, price, plannedAt, AT_STORE, null, null);
		}

		Visit(long bot, int store, String town, boolean botBuys, long orderId, int itemId, long count, long price, long plannedAt, int kind, String player)
		{
			this(bot, store, town, botBuys, orderId, itemId, count, price, plannedAt, kind, player, null);
		}

		/** @return the town the goods of a sale come from */
		String source()
		{
			return (from == null) ? town : from;
		}
	}

	/**
	 * A trade chat deal a bot is to finish in person (FPC-634), waiting for the population thread to send it.
	 * @param bot the bot
	 * @param player the player's object id
	 * @param playerName the player's name
	 * @param town the town both stand in
	 * @param botBuys the bot buys at the player's sell store (else it comes over and sells from its own store)
	 * @param orderId the buy order behind a purchase
	 * @param itemId the item
	 * @param count how many
	 * @param price the agreed price of one
	 * @param until when the deal lapses (wall clock)
	 */
	record Meet(long bot, int player, String playerName, String town, boolean botBuys, long orderId, int itemId, long count, long price, long until)
	{
	}

	/** Goods a bot took out of its listing for its store next to a player (FPC-634). */
	private static final class MeetStore
	{
		private long _sitAt; // living clock: when it sat down
		private long _openedAt; // living clock: when the store opened (0: not yet)
		private long _listedAt; // the listing's time, kept when unsold goods go back

		private MeetStore(long sitAt)
		{
			_sitAt = sitAt;
		}
	}

	/**
	 * A deal one bot could make at one store line (FPC-883 to FPC-887).
	 * @param bot the bot
	 * @param kind {@link #AT_STORE}, {@link #SUPPLY} or {@link #FROM_WAREHOUSE}
	 * @param botBuys it buys (else it sells)
	 * @param orderId its order (purchases for an order)
	 * @param itemId the item
	 * @param count how many
	 * @param price the store's price for one
	 * @param fee the gatekeeper fee to the store's town (0 when it is there, or free)
	 * @param trip it comes over from another town (FPC-887)
	 * @param penalty where the price sits for it ({@link StorePacing#penalty})
	 * @param from the town of the listing a sale comes from, or null
	 * @param cheaper a bot in town buys its shots or arrows here for less than it pays elsewhere: it comes now, whatever the pace
	 */
	private record Deal(ColdBot bot, int kind, boolean botBuys, long orderId, int itemId, long count, long price, long fee, boolean trip, double penalty, String from, boolean cheaper)
	{
		Deal(ColdBot bot, int kind, boolean botBuys, long orderId, int itemId, long count, long price, long fee, boolean trip, double penalty, String from)
		{
			this(bot, kind, botBuys, orderId, itemId, count, price, fee, trip, penalty, from, false);
		}
	}

	/**
	 * What bots make of one line of a player's store, for the player (FPC-885).
	 * @param itemId the item
	 * @param enchant its enchant
	 * @param count how many the store holds
	 * @param price the player's price for one
	 * @param botBuys bots buy it there (a sell store), else they sell it there (a buy store)
	 * @param units how many bots want (or have to sell) in all
	 * @param best the most a bot pays for one now (or the least it takes), 0 when none
	 * @param ok whether the player's price works for at least one of them now
	 */
	record LineInfo(int itemId, int enchant, long count, long price, boolean botBuys, long units, long best, boolean ok)
	{
	}

	/**
	 * A player's store as the bots see it (FPC-885).
	 * @param botBuys a sell store (bots buy), else a buy store (bots sell)
	 * @param lines its lines
	 * @param traded how many bots took or brought since it opened
	 * @param etaMs about how long the rest takes at these prices, 0 when no bot wants anything
	 */
	record StoreInfo(boolean botBuys, List<LineInfo> lines, long traded, long etaMs)
	{
	}

	private static final double MEET_LEAVE_RANGE = 1500.0; // a player this far from the bot's store has walked off: it closes
	private static final long MEET_SIT_MS = 1_500L; // it sits a moment before it opens

	private static final long HOUR_MS = 3_600_000L;
	private static final long PAIR_MS = 15L * 60_000L; // one bot comes back to the same store after this at the soonest (was an hour)
	private static final long VISIT_LIMIT_MS = 180_000L; // a bot that cannot reach the store in this time gives up
	private static final long DWELL_MIN_MS = 5_000L; // it browses the store this long at least (FPC-888) ...
	private static final long DWELL_MAX_MS = 12_000L; // ... and this long at most
	private static final long LINGER_MIN_MS = 3_000L; // after the trade it stays a moment (FPC-888) ...
	private static final long LINGER_MAX_MS = 7_000L;
	private static final long TRIP_MS = 20L * 60_000L; // a bot on its way from another town gives up after this (wall clock)
	private static final long FORGET_MS = 7L * 24L * HOUR_MS; // a store not seen open this long (wall clock) loses its pace
	private static final double STAND_OFF = 70.0;

	private final Host _host;
	private final Random _random = new Random();
	private volatile boolean _on;
	private volatile StorePacing.Params _params = StorePacing.Params.defaults();
	private volatile int _maxVisits = 8; // StoreVisitsAtOnce
	private volatile boolean _allTowns = true; // StoreVisitsAllTowns (FPC-887)
	private volatile boolean _supplies = true; // StoreSupplyBuyers (FPC-886)
	private volatile boolean _warehouse = true; // StoreWarehouseSellers (FPC-886)
	private final Map<Long, Visit> _visits = new ConcurrentHashMap<>();
	private final Map<Long, Long> _arrivedAt = new ConcurrentHashMap<>();
	private final Map<Long, Long> _dwellMs = new ConcurrentHashMap<>(); // FPC-888: how long this bot browses
	private final Map<Long, Long> _doneAt = new ConcurrentHashMap<>(); // FPC-888: traded, staying a moment until then
	private final Map<Integer, Deque<Long>> _storeVisits = new HashMap<>(); // under this
	private final Map<String, Long> _pairs = new HashMap<>(); // "bot:store" to the last visit, under this
	private final Map<Integer, StorePacing.Schedule> _schedules = new ConcurrentHashMap<>(); // FPC-883: store to its pace (written under this, read by the Market tab)
	private final Map<Integer, Long> _tradedAt = new ConcurrentHashMap<>(); // what bots took or brought per store since the last pass (game thread, no lock: it holds the bot's)
	private final Map<Long, StorePacing.Trip> _trips = new ConcurrentHashMap<>(); // FPC-887: bots on their way from another town
	private volatile boolean _dirty; // FPC-889: the paces changed since the last save
	private final java.util.Queue<Meet> _meets = new java.util.concurrent.ConcurrentLinkedQueue<>(); // deals to send a bot on (FPC-634)
	private final Map<Integer, Meet> _awaited = new ConcurrentHashMap<>(); // a player's object id to the bot that buys at its store once it opens (FPC-634)
	private final Map<Long, MeetStore> _meetStores = new ConcurrentHashMap<>(); // bot id to its store next to a player
	private volatile long _meetStoreMs = 5L * 60_000L;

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
			_meets.clear();
			_awaited.clear();
			_meetStores.clear(); // an open store closes with its bot (cooling puts what is left in its bag)
		}
	}

	/**
	 * The upgrade's settings (FPC-883 to FPC-887).
	 * @param params the pace and the haggle room
	 * @param atOnce StoreVisitsAtOnce
	 * @param allTowns StoreVisitsAllTowns
	 * @param supplies StoreSupplyBuyers
	 * @param warehouse StoreWarehouseSellers
	 */
	void configure(StorePacing.Params params, int atOnce, boolean allTowns, boolean supplies, boolean warehouse)
	{
		_params = (params == null) ? StorePacing.Params.defaults() : params;
		_maxVisits = Math.max(1, Math.min(50, atOnce));
		_allTowns = allTowns;
		_supplies = supplies;
		_warehouse = warehouse;
	}

	/** @param ms how long a bot that came over keeps its store open next to the player (FPC-634) */
	void setMeetStoreMs(long ms)
	{
		_meetStoreMs = Math.max(60_000L, ms);
	}

	/** @return whether bots visit players (BotsAtPlayerStores), which coming over to a player needs */
	boolean isOn()
	{
		return _on;
	}

	/**
	 * Sends a bot to finish a trade chat deal in person (FPC-634), on the next planning pass (population thread).
	 * @param meet the deal
	 */
	void meet(Meet meet)
	{
		if (_on && (meet != null))
		{
			_meets.add(meet);
		}
	}

	/** @return the visits under way, for the log and the Market view */
	List<Visit> visits()
	{
		return new ArrayList<>(_visits.values());
	}

	/** @return the bots on their way to a store from another town (FPC-887), for the log */
	List<StorePacing.Trip> trips()
	{
		return new ArrayList<>(_trips.values());
	}

	/**
	 * Looks at the players' stores and sends a bot to each that is due for one and has a deal for it (population thread).
	 * @param now the living clock
	 */
	synchronized void plan(long now)
	{
		final ZoneCatalog catalog = _host.catalog();
		final HotColdHandoff handoff = _host.handoff();
		if (!_on || (catalog == null) || (handoff == null))
		{
			return;
		}
		final long wall = System.currentTimeMillis();
		for (Integer store : new ArrayList<>(_tradedAt.keySet()))
		{
			final Long count = _tradedAt.remove(store);
			final StorePacing.Schedule schedule = _schedules.get(store);
			if ((count != null) && (schedule != null))
			{
				schedule.traded += count;
				_dirty = true;
			}
		}
		_pairs.values().removeIf(at -> (now - at) >= PAIR_MS);
		_trips.values().removeIf(trip -> trip.until() <= wall);
		_schedules.values().removeIf(schedule -> (wall - schedule.seenAt) >= FORGET_MS);
		for (Visit visit : new ArrayList<>(_visits.values()))
		{
			// A bot that cooled in the middle of a visit is no longer stepped: the visit would hold its place for good.
			if (!handoff.isHot(visit.bot()) && ((now - visit.plannedAt()) >= (VISIT_LIMIT_MS + _meetStoreMs)))
			{
				_meetStores.remove(visit.bot());
				if (visit.kind() == MEET)
				{
					_host.dealNews(visit.bot(), visit.player(), visit.itemId(), DealNews.DONE);
				}
				else if (visit.kind() == PROMISED)
				{
					_host.dealNews(visit.bot(), visit.player(), visit.itemId(), DealNews.DONE);
				}
				finish(visit);
			}
		}
		// The bots staying in each town now that could go live (or are), and (FPC-887) the cold ones that could take the gatekeeper over.
		final Map<String, List<ColdBot>> inTown = new HashMap<>();
		final List<ColdBot> travellers = new ArrayList<>();
		for (ColdBot bot : _host.bots())
		{
			final String activity = bot.getActivity();
			if ((bot.getTown() == null) || !(ColdLife.IN_TOWN.equals(activity) || ColdLife.AFK.equals(activity)) || _visits.containsKey(bot.getId()))
			{
				continue;
			}
			final boolean hot = handoff.isHot(bot.getId());
			if (hot || handoff.canGoHot(bot, now))
			{
				inTown.computeIfAbsent(bot.getTown(), k -> new ArrayList<>()).add(bot);
			}
			if (_allTowns && !hot && !_trips.containsKey(bot.getId()) && handoff.canGoHot(bot, now))
			{
				travellers.add(bot);
			}
		}
		planMeets(inTown, handoff, now);
		final PhantomManager phantoms = PhantomManager.getInstance();
		final Set<Integer> open = new HashSet<>();
		Map<Integer, List<SaleSource>> listings = null; // built once a pass, for the buy stores only
		for (Player store : World.getInstance().getPlayers())
		{
			final PrivateStoreType type = store.getPrivateStoreType();
			if (((type != PrivateStoreType.SELL) && (type != PrivateStoreType.BUY)) || phantoms.isPhantom(store))
			{
				continue; // a package store is all or nothing: left to players
			}
			final String town = LivingPopulationStalls.townAt(catalog, store.getX(), store.getY());
			if (town == null)
			{
				continue;
			}
			final boolean botBuys = type == PrivateStoreType.SELL;
			open.add(store.getObjectId());
			final StorePacing.Schedule schedule = schedule(store, botBuys, now, wall);
			if (_visits.size() >= _maxVisits)
			{
				continue;
			}
			final List<ColdBot> here = inTown.getOrDefault(town, new ArrayList<>());
			// A bot in town about to buy its shots or arrows comes here first when this store is cheaper than the shops and stalls, as a
			// player would: no pace and no hourly cap for it (owner 2026-12-30, "it doesn't make sense to go elsewhere if I am cheaper").
			final Deal cheaper = botBuys ? cheaperDeal(store, town, here, now) : null;
			if ((cheaper != null) && send(cheaper, store, town, schedule, here, now, handoff))
			{
				continue;
			}
			if (!roomAt(store.getObjectId(), now))
			{
				continue;
			}
			if (!botBuys && (listings == null))
			{
				listings = saleSources();
			}
			// A bot that came over from another town for this store (FPC-887) goes first, whatever the pace says: it paid the fee.
			final Deal arrived = arrivedDeal(store, town, botBuys, here, listings, now);
			if (arrived != null)
			{
				send(arrived, store, town, schedule, here, now, handoff);
				continue;
			}
			if (now < schedule.nextAt)
			{
				continue;
			}
			final List<Deal> best = new ArrayList<>();
			final int lots = deals(store, town, botBuys, here, travellers, listings, now, best);
			if (best.isEmpty())
			{
				if ((schedule.lots != 0) || (schedule.gapMs != 0L))
				{
					schedule.lots = 0;
					schedule.gapMs = 0L;
					_dirty = true;
				}
				continue; // nobody wants anything here now: looked at again next pass
			}
			schedule.lots = lots;
			Deal deal = best.get(0);
			for (Deal other : best)
			{
				if (better(other, deal))
				{
					deal = other;
				}
			}
			final long gap = StorePacing.gap(_params, lots, StorePacing.priceFactor(deal.penalty()), _random.nextDouble());
			schedule.gapMs = gap;
			final String fromTown = deal.bot().getTown();
			if (send(deal, store, town, schedule, here, now, handoff))
			{
				schedule.nextAt = now + gap;
				_dirty = true;
				if (deal.trip())
				{
					travellers.remove(deal.bot());
					final List<ColdBot> left = inTown.get(fromTown);
					if (left != null)
					{
						left.remove(deal.bot()); // it left that town: no visit there this pass
					}
				}
				else
				{
					travellers.remove(deal.bot());
				}
			}
		}
		// A store seen closed by its online owner starts over (FPC-889: an offline store, or one not back yet after a restart, keeps its pace).
		for (java.util.Iterator<StorePacing.Schedule> it = _schedules.values().iterator(); it.hasNext();)
		{
			final StorePacing.Schedule schedule = it.next();
			if (!open.contains(schedule.store))
			{
				final Player owner = World.getInstance().getPlayer(schedule.store);
				if ((owner != null) && owner.isOnline() && (owner.getClient() != null) && !owner.getClient().isDetached())
				{
					it.remove();
					_dirty = true;
				}
			}
		}
	}

	/**
	 * @return the store's pace: a new one when it just opened (or switched between selling and buying), which also tells the
	 *         owner what bots make of it (FPC-885)
	 */
	private StorePacing.Schedule schedule(Player store, boolean botBuys, long now, long wall)
	{
		StorePacing.Schedule schedule = _schedules.get(store.getObjectId());
		if ((schedule == null) || (schedule.sell != botBuys))
		{
			schedule = new StorePacing.Schedule(store.getObjectId(), botBuys, now, now + StorePacing.firstGap(_params, _random.nextDouble()));
			_schedules.put(store.getObjectId(), schedule);
			_dirty = true;
			if (store.isOnline() && (store.getClient() != null) && !store.getClient().isDetached())
			{
				final StorePacing.Schedule fresh = schedule;
				final StoreInfo info = info(store, fresh);
				org.l2jmobius.commons.threads.ThreadPool.execute(() -> tellOwner(store, info));
			}
		}
		schedule.seenAt = wall;
		return schedule;
	}

	/** FPC-885: one message to the owner of a store that just opened: how many of its items bots want, and where to look. */
	private static void tellOwner(Player store, StoreInfo info)
	{
		if ((info == null) || info.lines().isEmpty())
		{
			return;
		}
		int wanted = 0;
		int ok = 0;
		for (LineInfo line : info.lines())
		{
			if (line.units() > 0L)
			{
				wanted++;
			}
			if (line.ok())
			{
				ok++;
			}
		}
		final String who = info.botBuys() ? "buyers" : "sellers";
		final StringBuilder text = new StringBuilder("Living bots: ");
		if (wanted == 0)
		{
			text.append("no bot has ").append(info.botBuys() ? "a use for" : "any of").append(" your items right now. They may later.");
		}
		else
		{
			text.append(wanted).append(" of your ").append(info.lines().size()).append(" items have ").append(who).append(", ").append(ok).append(" at your price");
			text.append((info.etaMs() > 0L) ? (", about " + hours(info.etaMs()) + " to go.") : ".");
		}
		store.sendMessage(text.toString());
		store.sendMessage("Community Board, Market, My orders: what bots pay or ask for each item.");
	}

	/** @return a wait as words: "40 minutes", "2 hours" */
	static String hours(long ms)
	{
		final long minutes = Math.max(1L, (ms + 59_999L) / 60_000L);
		if (minutes < 90L)
		{
			return minutes + " minutes";
		}
		final long hours = (minutes + 30L) / 60L;
		return hours + ((hours == 1L) ? " hour" : " hours");
	}

	/**
	 * The trade chat deals (FPC-634): a bot that sells comes over to its player now; a bot that buys waits for the player's
	 * sell store to open with the item at its price or less, then comes. A bot that left the town, or cannot go live, gives
	 * the deal back to its stall.
	 */
	private void planMeets(Map<String, List<ColdBot>> inTown, HotColdHandoff handoff, long now)
	{
		final long wall = System.currentTimeMillis();
		for (Meet meet; (meet = _meets.poll()) != null;)
		{
			if (meet.botBuys())
			{
				_awaited.put(meet.player(), meet);
				continue;
			}
			final ColdBot bot = pickIn(inTown, meet.town(), meet.bot());
			final Player player = World.getInstance().getPlayer(meet.player());
			if ((bot == null) || (player == null) || handoff.hasStore(bot.getId()) || (_visits.size() >= _maxVisits) || !handoff.goLiveForVisit(bot, now))
			{
				_host.dealNews(meet.bot(), meet.playerName(), meet.itemId(), DealNews.FAILED);
				continue;
			}
			_visits.put(bot.getId(), new Visit(bot.getId(), meet.player(), meet.town(), false, 0L, meet.itemId(), meet.count(), meet.price(), now, MEET, meet.playerName()));
			inTown.get(meet.town()).remove(bot);
			bot.getDecisions().add(now, null, "Goes to " + meet.playerName() + " in " + meet.town() + " to sell " + DecisionLog.num(meet.count()) + " of item " + meet.itemId() + " at " + DecisionLog.num(meet.price()) + " each from its own store, as it offered in trade chat");
		}
		for (Meet meet : new ArrayList<>(_awaited.values()))
		{
			if (meet.until() <= wall)
			{
				_awaited.remove(meet.player(), meet);
				continue;
			}
			final Player store = World.getInstance().getPlayer(meet.player());
			if ((store == null) || (store.getPrivateStoreType() != PrivateStoreType.SELL) || (_visits.size() >= _maxVisits))
			{
				continue;
			}
			final BuyOrders.Order order = _host.book().order(meet.orderId());
			final ColdBot bot = pickIn(inTown, meet.town(), meet.bot());
			if ((order == null) || (order.count() < 1L))
			{
				_awaited.remove(meet.player(), meet);
				continue;
			}
			if ((bot == null) || !meet.town().equals(LivingPopulationStalls.townAt(_host.catalog(), store.getX(), store.getY())))
			{
				continue; // not in the town now (or the store is elsewhere): it may still come back before the deal lapses
			}
			TradeItem line = null;
			for (TradeItem item : new ArrayList<>(store.getSellList().getItems()))
			{
				if ((item.getItem() != null) && (item.getItem().getId() == meet.itemId()) && (item.getEnchant() == 0) && (item.getCount() > 0) && (item.getPrice() > 0) && (item.getPrice() <= order.price()))
				{
					line = item;
					break;
				}
			}
			if ((line == null) || !handoff.goLiveForVisit(bot, now))
			{
				continue;
			}
			_awaited.remove(meet.player(), meet);
			_visits.put(bot.getId(), new Visit(bot.getId(), store.getObjectId(), meet.town(), true, order.id(), meet.itemId(), Math.min(line.getCount(), order.count()), line.getPrice(), now, PROMISED, meet.playerName()));
			_storeVisits.computeIfAbsent(store.getObjectId(), k -> new ArrayDeque<>()).addLast(now);
			_pairs.put(bot.getId() + ":" + store.getObjectId(), now);
			inTown.get(meet.town()).remove(bot);
			bot.getDecisions().add(now, null, "Goes to " + store.getName() + "'s store in " + meet.town() + " to buy item " + meet.itemId() + " at " + DecisionLog.num(line.getPrice()) + " each, as it offered in trade chat");
		}
	}

	/** @return the bot staying in the town that could go live, or null */
	private static ColdBot pickIn(Map<String, List<ColdBot>> inTown, String town, long botId)
	{
		final List<ColdBot> bots = inTown.get(town);
		if (bots == null)
		{
			return null;
		}
		for (ColdBot bot : bots)
		{
			if (bot.getId() == botId)
			{
				return bot;
			}
		}
		return null;
	}

	/** @return whether a store may take another bot visit this hour ({@link StorePacing#MAX_PER_HOUR}) */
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
		return times.size() < StorePacing.MAX_PER_HOUR;
	}

	/**
	 * A hunter's loot listing a bot could sell from (FPC-887: in any town).
	 * @param town where it is listed
	 * @param bot the hunter
	 * @param itemId the item
	 * @param count how many
	 * @param listedAt living clock
	 */
	private record SaleSource(String town, long bot, int itemId, long count, long listedAt)
	{
	}

	/** @return the hunters' listings of the items players' buy stores ask for, by item (one read of the stock a pass) */
	private Map<Integer, List<SaleSource>> saleSources()
	{
		final Set<Integer> asked = new HashSet<>();
		final PhantomManager phantoms = PhantomManager.getInstance();
		for (Player store : World.getInstance().getPlayers())
		{
			if ((store.getPrivateStoreType() == PrivateStoreType.BUY) && !phantoms.isPhantom(store) && (store.getBuyList() != null))
			{
				for (TradeItem item : new ArrayList<>(store.getBuyList().getItems()))
				{
					if (item.getItem() != null)
					{
						asked.add(item.getItem().getId());
					}
				}
			}
		}
		final Map<Integer, List<SaleSource>> sources = new HashMap<>();
		if (asked.isEmpty())
		{
			return sources;
		}
		final TownStock stock = _host.townStock();
		for (TownStock.Listing listing : stock.listings())
		{
			if ((listing.owner() < 0L) && (listing.count() > 0L) && asked.contains(listing.itemId())) // a hunter's own loot (TownStock.hunter)
			{
				sources.computeIfAbsent(listing.itemId(), k -> new ArrayList<>()).add(new SaleSource(listing.town(), -listing.owner(), listing.itemId(), listing.count(), stock.listedAt(listing.town(), listing.owner(), listing.itemId())));
			}
		}
		return sources;
	}

	/** @return the deal a bot that came over from another town for this store (FPC-887) makes now, or null */
	private Deal arrivedDeal(Player store, String town, boolean botBuys, List<ColdBot> here, Map<Integer, List<SaleSource>> listings, long now)
	{
		for (StorePacing.Trip trip : new ArrayList<>(_trips.values()))
		{
			if (trip.store() != store.getObjectId())
			{
				continue;
			}
			ColdBot bot = null;
			for (ColdBot candidate : here)
			{
				if (candidate.getId() == trip.bot())
				{
					bot = candidate;
					break;
				}
			}
			if (bot == null)
			{
				continue; // still on its way
			}
			final List<Deal> best = new ArrayList<>();
			deals(store, town, botBuys, List.of(bot), List.of(), listings, now, best, true);
			_trips.remove(trip.bot());
			_dirty = true;
			if (!best.isEmpty())
			{
				best.sort((a, b) -> Double.compare(a.penalty(), b.penalty()));
				return best.get(0);
			}
			bot.getDecisions().add(now, null, "Came to " + town + " for " + store.getName() + "'s store, but the deal is gone. Stays in town");
		}
		return null;
	}

	private int deals(Player store, String town, boolean botBuys, List<ColdBot> here, List<ColdBot> travellers, Map<Integer, List<SaleSource>> listings, long now, List<Deal> best)
	{
		return deals(store, town, botBuys, here, travellers, listings, now, best, false);
	}

	/**
	 * Finds the best deal for each line of a store, among the bots in its town and (FPC-887) the ones that could come over.
	 * @param best receives the best deal of each line that has one
	 * @param arrived the bots came for this store already: no pair rule
	 * @return about how many visits what bots want there still needs ({@link StorePacing#lots}, summed)
	 */
	private int deals(Player store, String town, boolean botBuys, List<ColdBot> here, List<ColdBot> travellers, Map<Integer, List<SaleSource>> listings, long now, List<Deal> best, boolean arrived)
	{
		final TradeList list = botBuys ? store.getSellList() : store.getBuyList();
		if (list == null)
		{
			return 0;
		}
		final Map<Long, ColdBot> local = new HashMap<>();
		for (ColdBot bot : here)
		{
			if (arrived || !_pairs.containsKey(bot.getId() + ":" + store.getObjectId()))
			{
				local.put(bot.getId(), bot);
			}
		}
		final Map<Long, ColdBot> far = new HashMap<>();
		for (ColdBot bot : travellers)
		{
			if (!local.containsKey(bot.getId()) && !town.equals(bot.getTown()) && !_pairs.containsKey(bot.getId() + ":" + store.getObjectId()))
			{
				far.put(bot.getId(), bot);
			}
		}
		if (local.isEmpty() && far.isEmpty())
		{
			return 0;
		}
		final List<BuyOrders.Order> orders = botBuys ? _host.book().orders() : List.of();
		int lots = 0;
		for (TradeItem item : new ArrayList<>(list.getItems()))
		{
			if ((item.getItem() == null) || (item.getEnchant() > 0) || (item.getCount() < 1) || (item.getPrice() < 1))
			{
				continue;
			}
			Deal pick = null;
			final List<Deal> found = botBuys ? buyDeals(item, town, orders, local, far, now) : sellDeals(item, town, (listings == null) ? List.of() : listings.getOrDefault(item.getItem().getId(), List.of()), local, far, now);
			for (Deal deal : found)
			{
				if ((pick == null) || better(deal, pick))
				{
					pick = deal;
				}
			}
			if (pick != null)
			{
				best.add(pick);
				lots += StorePacing.lots(item.getCount(), pick.count());
			}
		}
		return lots;
	}

	/** @return the best shot or arrow deal of a bot in the store's town that pays less here than elsewhere, or null */
	private Deal cheaperDeal(Player store, String town, List<ColdBot> here, long now)
	{
		final TradeList list = store.getSellList();
		if ((list == null) || here.isEmpty())
		{
			return null;
		}
		final List<ColdBot> local = new ArrayList<>();
		for (ColdBot bot : here)
		{
			if (!_pairs.containsKey(bot.getId() + ":" + store.getObjectId()))
			{
				local.add(bot);
			}
		}
		if (local.isEmpty())
		{
			return null;
		}
		Deal pick = null;
		for (TradeItem item : new ArrayList<>(list.getItems()))
		{
			if ((item.getItem() == null) || (item.getEnchant() > 0) || (item.getCount() < 1) || (item.getPrice() < 1))
			{
				continue;
			}
			final List<Deal> found = new ArrayList<>();
			supplyDeals(found, item, town, local, false, now);
			for (Deal deal : found)
			{
				if (deal.cheaper() && ((pick == null) || (deal.penalty() < pick.penalty())))
				{
					pick = deal;
				}
			}
		}
		return pick;
	}

	/** @return whether a deal beats another: a bot in town before one that travels, then the cheaper trip, then the better price for it */
	private static boolean better(Deal deal, Deal other)
	{
		if (deal.trip() != other.trip())
		{
			return !deal.trip();
		}
		if (deal.fee() != other.fee())
		{
			return deal.fee() < other.fee();
		}
		return deal.penalty() < other.penalty();
	}

	/** @return the gatekeeper fee for a bot to the town (0 in it or free), or -1 when it cannot get there */
	private long feeFor(ColdBot bot, String town)
	{
		if (town.equals(bot.getTown()))
		{
			return 0L;
		}
		final ZoneCatalog catalog = _host.catalog();
		final ZoneCatalog.Town from = (catalog == null) ? null : catalog.town(bot.getTown());
		final HotColdHandoff handoff = _host.handoff();
		final ColdLife.Context life = (handoff == null) ? null : handoff.life();
		if ((from == null) || (life == null) || (catalog.town(town) == null))
		{
			return -1L;
		}
		final long listed = from.feeTo(town);
		if (listed < 0L)
		{
			return -1L;
		}
		return ColdLife.freeTeleport(bot, life) ? 0L : listed;
	}

	/** Bots that buy at a player's sell store: for their orders (FPC-599, FPC-884 haggle) and for the shots and arrows they fire (FPC-886). */
	private List<Deal> buyDeals(TradeItem item, String town, List<BuyOrders.Order> orders, Map<Long, ColdBot> local, Map<Long, ColdBot> far, long now)
	{
		final List<Deal> found = new ArrayList<>();
		final int itemId = item.getItem().getId();
		final long price = item.getPrice();
		for (BuyOrders.Order order : orders)
		{
			if ((order.itemId() != itemId) || BuyOrders.isPlayer(order.buyer()) || (order.count() < 1L))
			{
				continue;
			}
			ColdBot bot = local.get(order.buyer());
			final boolean trip = bot == null;
			if (trip)
			{
				bot = far.get(order.buyer());
				if (bot == null)
				{
					continue;
				}
			}
			final long ceiling = StorePacing.buyCeiling(order.price(), StorePacing.haggle(_params, now - order.posted()));
			if (price > ceiling)
			{
				continue;
			}
			long count = Math.min(item.getCount(), order.count());
			final long over = Math.max(0L, price - order.price());
			if (over > 0L)
			{
				count = Math.min(count, (bot.getAdena() / 4L) / over); // what it pays over the order comes from its own purse: a quarter of it at most
			}
			final long fee = trip ? feeFor(bot, town) : 0L;
			if ((count < 1L) || (fee < 0L) || (trip && (!StorePacing.worthTrip(true, count, price, ceiling, fee) || ((fee + (over * count)) > bot.getAdena()))))
			{
				continue;
			}
			found.add(new Deal(bot, AT_STORE, true, order.id(), itemId, count, price, fee, trip, StorePacing.penalty(price, order.price(), ceiling, true), null));
		}
		if (_supplies)
		{
			supplyDeals(found, item, town, local.values(), false, now);
			supplyDeals(found, item, town, far.values(), true, now);
		}
		return found;
	}

	/** FPC-886: bots that fire this shot or arrow buy it here when it is no dearer than their usual shop (with the trip, when they come over). */
	private void supplyDeals(List<Deal> found, TradeItem item, String town, java.util.Collection<ColdBot> bots, boolean trip, long now)
	{
		final HotColdHandoff handoff = _host.handoff();
		final ColdLife.Context life = (handoff == null) ? null : handoff.life();
		if ((life == null) || bots.isEmpty())
		{
			return;
		}
		final int itemId = item.getItem().getId();
		final long price = item.getPrice();
		final boolean shot = LivingSupplies.isShot(itemId);
		if (!shot && (LivingSupplies.arrowGrade(itemId) < 0))
		{
			return; // neither shots nor arrows
		}
		for (ColdBot bot : bots)
		{
			long want;
			long minimum;
			long planned;
			final SupplyPlanner.Params supply = ColdLife.supplyFor(bot, life);
			if (shot)
			{
				final int fired = (life.workshop() != null) ? life.workshop().shotFor(bot) : 0;
				if (fired != itemId)
				{
					continue;
				}
				want = SupplyPlanner.soulshotTarget(bot.isRewardClaimed(), supply) - bot.getSoulshots();
				minimum = Math.max(1L, SupplyPlanner.soulshotMinPurchase(bot.isRewardClaimed(), supply));
				planned = ColdLife.plannedPrices(bot, life).soulshot();
				if (planned >= SupplyPlanner.NOT_SOLD)
				{
					final ShotCrafting.Recipe recipe = ShotCrafting.byShot(itemId);
					planned = ((recipe == null) || (life.workshop() == null)) ? 0L : Math.max(1L, life.workshop().shotPrice(recipe.saleTown(), itemId)); // nobody sells them now: what the crafters' shelf would ask
				}
			}
			else
			{
				if (ColdLife.arrowFor(bot, life) != itemId)
				{
					continue;
				}
				final long batch = LivingSupplies.arrowBatch();
				want = batch - ((bot.getArrowItem() == itemId) ? bot.getArrows() : 0L);
				minimum = Math.max(1L, batch / 4L);
				planned = Math.max(1L, life.priceBook().listPrice(itemId));
			}
			if ((want < minimum) || (planned <= 0L) || (price > planned))
			{
				continue;
			}
			final long spendable = SupplyPlanner.spendable(bot.getAdena(), SupplyPlanner.reserve(bot.getLevel(), bot.getAdena(), supply));
			final long fee = trip ? feeFor(bot, town) : 0L;
			final long count = Math.min(Math.min(want, item.getCount()), Math.max(0L, spendable - Math.max(0L, fee)) / price);
			if ((count < Math.min(minimum, item.getCount())) || (fee < 0L) || (trip && !StorePacing.worthTrip(true, count, price, planned, fee)))
			{
				continue;
			}
			found.add(new Deal(bot, SUPPLY, true, 0L, itemId, count, price, fee, trip, StorePacing.penalty(price, planned, planned, true), null, !trip && (price < planned)));
		}
	}

	/** Bots that sell into a player's buy store: from their listings in any town (FPC-599, FPC-887) and spare loot in their warehouse (FPC-886). */
	private List<Deal> sellDeals(TradeItem item, String town, List<SaleSource> sources, Map<Long, ColdBot> local, Map<Long, ColdBot> far, long now)
	{
		final List<Deal> found = new ArrayList<>();
		final int itemId = item.getItem().getId();
		final long price = item.getPrice();
		final long trader = _host.traderPrice(itemId);
		if (trader <= 0L)
		{
			return found;
		}
		final long vendor = _host.vendorPrice(itemId);
		final long listingMs = _host.listingMs();
		for (SaleSource source : sources)
		{
			ColdBot bot = local.get(source.bot());
			final boolean trip = bot == null;
			if (trip)
			{
				bot = far.get(source.bot());
				if (bot == null)
				{
					continue;
				}
			}
			final long floor = StorePacing.sellFloor(_params, trader, vendor, now - source.listedAt(), listingMs);
			if (price < floor)
			{
				continue; // the trader pays it more, or will soon: it keeps its listing
			}
			final long count = Math.min(item.getCount(), source.count());
			final long fee = trip ? feeFor(bot, town) : 0L;
			if ((fee < 0L) || (trip && (!StorePacing.worthTrip(false, count, price, floor, fee) || (fee > bot.getAdena()))))
			{
				continue;
			}
			found.add(new Deal(bot, AT_STORE, false, 0L, itemId, count, price, fee, trip, StorePacing.penalty(price, trader, floor, false), source.town()));
		}
		if (_warehouse)
		{
			warehouseDeals(found, item, town, trader, vendor, listingMs, local.values(), false);
			warehouseDeals(found, item, town, trader, vendor, listingMs, far.values(), true);
		}
		return found;
	}

	/** FPC-886: spare loot in a bot's warehouse (what it does not keep for itself) sells into a player's buy store too. */
	private void warehouseDeals(List<Deal> found, TradeItem item, String town, long trader, long vendor, long listingMs, java.util.Collection<ColdBot> bots, boolean trip)
	{
		final HotColdHandoff handoff = _host.handoff();
		final ColdLife.Context life = (handoff == null) ? null : handoff.life();
		if ((life == null) || bots.isEmpty())
		{
			return;
		}
		final int itemId = item.getItem().getId();
		final long price = item.getPrice();
		final long floor = StorePacing.sellFloor(_params, trader, vendor, listingMs / 2L, listingMs); // loot the trader had no room for: half the haggle room
		if (price < floor)
		{
			return;
		}
		for (ColdBot bot : bots)
		{
			final long stored = bot.getItems().warehouseCount(itemId);
			if (stored < 1L)
			{
				continue;
			}
			final long kept = ColdLife.keep(bot, life).getOrDefault(itemId, 0L);
			final long spare = Math.min(stored, bot.getItems().held(itemId) - kept);
			final long count = Math.min(item.getCount(), spare);
			final long fee = trip ? feeFor(bot, town) : 0L;
			if ((count < 1L) || (fee < 0L) || (trip && (!StorePacing.worthTrip(false, count, price, floor, fee) || (fee > bot.getAdena()))))
			{
				continue;
			}
			found.add(new Deal(bot, FROM_WAREHOUSE, false, 0L, itemId, count, price, fee, trip, StorePacing.penalty(price, trader, floor, false), null));
		}
	}

	/**
	 * Sends a bot on a deal: one in the store's town goes live and walks over, one in another town takes the gatekeeper first (FPC-887).
	 * @return whether it went
	 */
	private boolean send(Deal deal, Player store, String town, StorePacing.Schedule schedule, List<ColdBot> here, long now, HotColdHandoff handoff)
	{
		final ColdBot bot = deal.bot();
		if (deal.trip())
		{
			return startTrip(deal, store, town, now, handoff);
		}
		if (!handoff.goLiveForVisit(bot, now))
		{
			return false;
		}
		final Visit visit = new Visit(bot.getId(), store.getObjectId(), town, deal.botBuys(), deal.orderId(), deal.itemId(), deal.count(), deal.price(), now, deal.kind(), null, deal.from());
		_visits.put(bot.getId(), visit);
		_storeVisits.computeIfAbsent(store.getObjectId(), k -> new ArrayDeque<>()).addLast(now);
		_pairs.put(bot.getId() + ":" + store.getObjectId(), now);
		_dwellMs.put(bot.getId(), DWELL_MIN_MS + (long) (_random.nextDouble() * (DWELL_MAX_MS - DWELL_MIN_MS)));
		here.remove(bot);
		final String what = (deal.kind() == SUPPLY) ? "buy what it fires: " : (deal.kind() == FROM_WAREHOUSE) ? "sell from its warehouse " : (deal.botBuys() ? "buy " : "sell ");
		bot.getDecisions().add(now, null, "Goes to " + store.getName() + "'s store in " + town + " to " + what + DecisionLog.num(deal.count()) + " of item " + deal.itemId() + " at " + DecisionLog.num(deal.price()) + " each");
		return true;
	}

	/** FPC-887: a cold bot in another town pays the gatekeeper to the store's town; it is sent to the store once it stands there. */
	private boolean startTrip(Deal deal, Player store, String town, long now, HotColdHandoff handoff)
	{
		final ColdBot bot = deal.bot();
		final ZoneCatalog catalog = _host.catalog();
		final ColdLife.Context life = handoff.life();
		final String fromTown = bot.getTown();
		final ZoneCatalog.Town dest = (catalog == null) ? null : catalog.town(town);
		if ((dest == null) || (life == null) || (fromTown == null))
		{
			return false;
		}
		final long fee = Math.max(0L, deal.fee());
		final boolean went = handoff.whileCold(bot, null, () ->
		{
			if (!fromTown.equals(bot.getTown()) || !(ColdLife.IN_TOWN.equals(bot.getActivity()) || ColdLife.AFK.equals(bot.getActivity())) || (bot.getAdena() < fee))
			{
				return false;
			}
			bot.setAdena(bot.getAdena() - fee);
			EconomyLedger.get().money(EconomyLedger.Flow.TELEPORTS, bot, fromTown, fee);
			bot.setTown(dest.name());
			bot.setActivity(ColdLife.TO_TOWN);
			bot.setLeg(TravelLeg.stay(dest.arrival(), now, life.travel().escapeCastMs()));
			return true;
		});
		if (!went)
		{
			return false;
		}
		_trips.put(bot.getId(), new StorePacing.Trip(bot.getId(), store.getObjectId(), town, deal.botBuys(), deal.itemId(), System.currentTimeMillis() + TRIP_MS));
		_storeVisits.computeIfAbsent(store.getObjectId(), k -> new ArrayDeque<>()).addLast(now);
		_pairs.put(bot.getId() + ":" + store.getObjectId(), now);
		_dirty = true;
		bot.getDecisions().add(now, null, "Takes the gatekeeper from " + fromTown + " to " + town + " (" + DecisionLog.num(fee) + " adena) to " + (deal.botBuys() ? "buy " : "sell ") + DecisionLog.num(deal.count()) + " of item " + deal.itemId() + " at " + store.getName() + "'s store, " + DecisionLog.num(deal.price()) + " each");
		return true;
	}

	@Override
	public boolean visit(ColdBot bot, Player player, long now, Predicate<ZoneCatalog.Point> walkTo)
	{
		final Visit visit = _visits.get(bot.getId());
		if (visit == null)
		{
			return false;
		}
		if (visit.kind() == MEET)
		{
			return meetVisit(visit, bot, player, now, walkTo);
		}
		final Long doneAt = _doneAt.get(bot.getId());
		if (doneAt != null)
		{
			if (now < doneAt)
			{
				return true; // FPC-888: it stays a moment after the trade, as a customer does
			}
			finish(visit);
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
		if (arrived == null)
		{
			face(player, store); // FPC-888: it turns to the store and browses
			player.setTarget(store);
			return true;
		}
		if ((now - arrived) < _dwellMs.getOrDefault(bot.getId(), DWELL_MIN_MS))
		{
			return true;
		}
		long traded = 0L;
		try
		{
			switch (visit.kind())
			{
				case SUPPLY:
				{
					traded = buySupply(visit, bot, player, store);
					break;
				}
				case FROM_WAREHOUSE:
				{
					traded = sell(visit, bot, player, store, true);
					break;
				}
				default:
				{
					traded = visit.botBuys() ? buy(visit, bot, player, store) : sell(visit, bot, player, store, false);
					break;
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.warning("LivingPopulation: " + bot.getName() + " at " + store.getName() + "'s store failed: " + e.getMessage());
		}
		if (traded > 0L)
		{
			noteTraded(visit.store(), traded);
		}
		player.setTarget(null);
		_doneAt.put(bot.getId(), now + LINGER_MIN_MS + (long) (_random.nextDouble() * (LINGER_MAX_MS - LINGER_MIN_MS)));
		return true;
	}

	/** Turns a live bot to face a character, as a player turns to a store. */
	private static void face(Player player, Player target)
	{
		player.setHeading(LocationUtil.calculateHeadingFrom(player, target));
		player.broadcastPacket(new StopMove(player));
	}

	/**
	 * Counts what a bot took from or brought to a store, for the player's progress line (FPC-885). Game thread, holding the
	 * bot's lock: no lock of this here (planning holds this and may wait for a bot's lock), the next pass adds it up.
	 */
	private void noteTraded(int store, long count)
	{
		_tradedAt.merge(store, count, Long::sum);
	}

	/**
	 * The bot buys at a player's sell store for its order: the order's held adena pays up to the order's price, and (FPC-884)
	 * what the store asks over it comes from the bot's own purse.
	 * @return how many it bought
	 */
	private long buy(Visit visit, ColdBot bot, Player player, Player store)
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
		if ((line == null) || (order == null))
		{
			return 0L;
		}
		final long ceiling = (visit.kind() == PROMISED) ? order.price() : StorePacing.buyCeiling(order.price(), StorePacing.haggle(_params, LivingClock.now() - order.posted()));
		if (ceiling < visit.price())
		{
			return 0L;
		}
		int count = (int) Math.min(Math.min(visit.count(), line.getCount()), order.count());
		final long over = Math.max(0L, visit.price() - order.price());
		if (over > 0L)
		{
			count = (int) Math.min(count, (player.getAdena() / 4L) / over); // its own purse pays what is over the order: a quarter of it at most
		}
		final BuyOrders.Fill fill = (count < 1) ? null : _host.book().fillOrder(order.id(), count);
		if ((fill == null) || (fill.paid() > Integer.MAX_VALUE))
		{
			if (fill != null)
			{
				_host.book().undo(List.of(fill));
			}
			return 0L;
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
				return 0L;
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
		if (visit.kind() == PROMISED)
		{
			_host.dealNews(bot.getId(), visit.player(), visit.itemId(), DealNews.DONE);
		}
		final long paidOver = over * booked.count();
		bot.getDecisions().add(LivingClock.now(), null, "Bought " + DecisionLog.num(booked.count()) + " of item " + visit.itemId() + " at " + store.getName() + "'s store in " + visit.town() + " for " + DecisionLog.num(booked.count() * visit.price()) + " adena, for its buy order" + ((paidOver > 0L) ? (" (" + DecisionLog.num(paidOver) + " over what it planned, from its own purse)") : ""));
		return booked.count();
	}

	/**
	 * FPC-886: the bot buys the shots or arrows it fires at a player's sell store, with its own adena. They stay in its live bag,
	 * and the row takes them at once, as when it buys them in town while live.
	 * @return how many it bought
	 */
	private long buySupply(Visit visit, ColdBot bot, Player player, Player store)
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
		if (line == null)
		{
			return 0L;
		}
		final int count = (int) Math.min(Math.min(visit.count(), line.getCount()), player.getAdena() / Math.max(1L, visit.price()));
		if (count < 1)
		{
			return 0L;
		}
		final long before = player.getInventory().getInventoryItemCount(visit.itemId(), -1);
		final int result = list.privateStoreBuy(player, Set.of(new RequestTrade(line.getObjectId(), count, line.getPrice())));
		PrivateStoreMarket.touch(store);
		final long got = Math.max(0L, player.getInventory().getInventoryItemCount(visit.itemId(), -1) - before);
		if (got < 1L)
		{
			if (result == 0)
			{
				closeIfEmpty(store, list);
			}
			return 0L;
		}
		synchronized (bot)
		{
			HotColdHandoff.captureSupplies(bot, player); // the row counts them now, so no supply sync takes them back
		}
		closeIfEmpty(store, list);
		bot.getDecisions().add(LivingClock.now(), null, "Bought " + DecisionLog.num(got) + " of item " + visit.itemId() + " (what it fires) at " + store.getName() + "'s store in " + visit.town() + " for " + DecisionLog.num(got * visit.price()) + " adena, no dearer than its usual shop");
		return got;
	}

	/**
	 * The bot sells into a player's buy store: from its own listing (in any town, FPC-887) or (FPC-886) spare loot from its warehouse.
	 * @param fromWarehouse the goods come out of its warehouse, else out of its listing
	 * @return how many it sold
	 */
	private long sell(Visit visit, ColdBot bot, Player player, Player store, boolean fromWarehouse)
	{
		final TradeList list = store.getBuyList();
		final ItemTemplate template = ItemData.getInstance().getTemplate(visit.itemId());
		final long owner = TownStock.hunter(bot.getId());
		final String source = visit.source();
		final long available = fromWarehouse ? bot.getItems().warehouseCount(visit.itemId()) : _host.townStock().count(source, owner, visit.itemId());
		final int count = (int) Math.min(visit.count(), available);
		if ((template == null) || (count < 1))
		{
			return 0L;
		}
		long listedAt = 0L;
		if (fromWarehouse)
		{
			if (bot.getItems().takeFromWarehouse(visit.itemId(), count) < count)
			{
				return 0L;
			}
		}
		else
		{
			final List<TownStock.Listing> taken = _host.townStock().take(source, owner, visit.itemId(), count);
			if ((taken == null) || taken.isEmpty())
			{
				return 0L;
			}
			listedAt = taken.get(0).listedAt();
		}
		// Into the live bag for the trade. A stackable item joins any copies the character already carries, so the count is taken first.
		final long carriedBefore = template.isStackable() ? player.getInventory().getInventoryItemCount(visit.itemId(), -1) : 0L;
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
		final long givenCount = template.isStackable() ? Math.min(count, Math.max(0L, player.getInventory().getInventoryItemCount(visit.itemId(), -1) - carriedBefore)) : countOf(given); // a stack also holds the copies carried before
		final boolean sold = !trades.isEmpty() && list.privateStoreSell(player, trades.toArray(new RequestTrade[0]));
		PrivateStoreMarket.touch(store);
		// Whatever did not sell goes back out of the bag to where it came from; copies the character carried before stay in its bag.
		long unsold = 0L;
		if (template.isStackable())
		{
			final long left = Math.min(givenCount, Math.max(0L, player.getInventory().getInventoryItemCount(visit.itemId(), -1) - carriedBefore));
			final Item stack = given.isEmpty() ? null : player.getInventory().getItemByObjectId(given.get(0).getObjectId());
			if ((left > 0L) && (stack != null) && player.destroyItem(ItemProcessType.TRANSFER, stack.getObjectId(), (int) left, null, false))
			{
				unsold += left;
			}
		}
		else
		{
			for (Item item : given)
			{
				final Item still = player.getInventory().getItemByObjectId(item.getObjectId());
				if (still != null)
				{
					unsold += still.getCount();
					player.destroyItem(ItemProcessType.TRANSFER, still, null, false);
				}
			}
		}
		unsold += Math.max(0L, count - givenCount); // what never reached the bag
		if (unsold > 0L)
		{
			if (fromWarehouse)
			{
				bot.getItems().putInWarehouse(visit.itemId(), unsold);
			}
			else
			{
				_host.townStock().add(source, owner, visit.itemId(), unsold, listedAt);
			}
		}
		if (!sold)
		{
			return 0L;
		}
		final long paid = Math.max(0L, player.getAdena() - adenaBefore);
		closeIfEmpty(store, list);
		bot.getDecisions().add(LivingClock.now(), null, "Sold " + DecisionLog.num(count - unsold) + " of item " + visit.itemId() + (fromWarehouse ? " from its warehouse" : (" from its listing in " + source)) + " into " + store.getName() + "'s buy store in " + visit.town() + " for " + DecisionLog.num(paid) + " adena");
		return Math.max(0L, count - unsold);
	}

	/** @return how many the items given into the bag hold */
	private static long countOf(List<Item> given)
	{
		long total = 0L;
		for (Item item : given)
		{
			total += item.getCount();
		}
		return total;
	}

	/**
	 * A bot that came over to a player (FPC-634): it walks up, sits, and opens its own SELL store with the goods it took out
	 * of its listing in that town, at the price it offered. The store closes when it sold out, when the player walked off or
	 * logged off, or after the meet time; what is left goes back to its listing. Game thread, in the bot's live step.
	 * @return whether the bot is still busy with it
	 */
	private boolean meetVisit(Visit visit, ColdBot bot, Player character, long now, Predicate<ZoneCatalog.Point> walkTo)
	{
		final Player target = World.getInstance().getPlayer(visit.store());
		final MeetStore open = _meetStores.get(bot.getId());
		final String activity = bot.getActivity();
		final boolean inTown = visit.town().equals(bot.getTown()) && (ColdLife.IN_TOWN.equals(activity) || ColdLife.AFK.equals(activity));
		if (open == null)
		{
			if (((now - visit.plannedAt()) >= VISIT_LIMIT_MS) || (target == null) || !target.isOnline() || !inTown || character.isDead() || character.isInStoreMode())
			{
				_host.dealNews(bot.getId(), visit.player(), visit.itemId(), DealNews.FAILED);
				finish(visit);
				return false;
			}
			final double dx = character.getX() - target.getX();
			final double dy = character.getY() - target.getY();
			final double length = Math.max(1.0, Math.hypot(dx, dy));
			final ZoneCatalog.Point spot = new ZoneCatalog.Point((int) (target.getX() + ((dx / length) * STAND_OFF)), (int) (target.getY() + ((dy / length) * STAND_OFF)), target.getZ());
			if (!walkTo.test(spot))
			{
				return true; // on its way
			}
			final Long arrived = _arrivedAt.putIfAbsent(bot.getId(), now);
			if ((arrived == null) || ((now - arrived) < DWELL_MIN_MS))
			{
				return true;
			}
			PhantomManager.getInstance().livingSit(character, true);
			_meetStores.put(bot.getId(), new MeetStore(now));
			return true;
		}
		if (open._openedAt == 0L)
		{
			if (!inTown || character.isDead() || (target == null) || !target.isOnline())
			{
				_meetStores.remove(bot.getId());
				_host.dealNews(bot.getId(), visit.player(), visit.itemId(), DealNews.FAILED);
				finish(visit);
				return false;
			}
			if (!character.isSitting() || ((now - open._sitAt) < MEET_SIT_MS))
			{
				if ((now - open._sitAt) > 30_000L)
				{
					_meetStores.remove(bot.getId());
					_host.dealNews(bot.getId(), visit.player(), visit.itemId(), DealNews.FAILED);
					finish(visit);
					return false;
				}
				return true;
			}
			final long owner = TownStock.hunter(bot.getId());
			final long count = Math.min(visit.count(), _host.townStock().count(visit.town(), owner, visit.itemId()));
			final List<TownStock.Listing> taken = (count < 1L) ? null : _host.townStock().take(visit.town(), owner, visit.itemId(), count);
			if ((taken == null) || taken.isEmpty())
			{
				_meetStores.remove(bot.getId());
				_host.dealNews(bot.getId(), visit.player(), visit.itemId(), DealNews.FAILED); // sold out in the meantime
				finish(visit);
				return false;
			}
			open._listedAt = taken.get(0).listedAt();
			long got = 0L;
			for (TownStock.Listing listing : taken)
			{
				got += listing.count();
			}
			final List<BotStores.Line> rejected = _host.handoff().openStoreNow(bot, character, List.of(new BotStores.Line(visit.itemId(), got, visit.price())));
			long back = 0L;
			for (BotStores.Line line : rejected)
			{
				back += line.count();
			}
			if (back > 0L)
			{
				_host.townStock().add(visit.town(), owner, visit.itemId(), back, open._listedAt);
			}
			if (back >= got)
			{
				_meetStores.remove(bot.getId());
				_host.dealNews(bot.getId(), visit.player(), visit.itemId(), DealNews.FAILED);
				finish(visit);
				return false;
			}
			open._openedAt = now;
			_host.dealNews(bot.getId(), visit.player(), visit.itemId(), DealNews.OPENED);
			bot.getDecisions().add(now, null, "Opened its store next to " + visit.player() + " in " + visit.town() + ": " + DecisionLog.num(got - back) + " of item " + visit.itemId() + " at " + DecisionLog.num(visit.price()) + " each");
			return true;
		}
		final boolean soldOut = character.getPrivateStoreType() == PrivateStoreType.NONE;
		final boolean gone = (target == null) || !target.isOnline() || (Math.hypot((double) character.getX() - target.getX(), (double) character.getY() - target.getY()) > MEET_LEAVE_RANGE);
		if (!soldOut && !gone && inTown && !character.isDead() && ((now - open._openedAt) < _meetStoreMs))
		{
			return true;
		}
		closeMeetStore(visit, bot, character);
		finish(visit);
		return false;
	}

	/** Closes a bot's store next to a player: what is left goes back to its listing in the town. */
	private void closeMeetStore(Visit visit, ColdBot bot, Player character)
	{
		final MeetStore open = _meetStores.remove(bot.getId());
		if (open == null)
		{
			return;
		}
		final Map<Integer, Long> unsold = _host.handoff().unstageStore(bot, character);
		final long left = unsold.getOrDefault(visit.itemId(), 0L);
		if (left > 0L)
		{
			_host.townStock().add(visit.town(), TownStock.hunter(bot.getId()), visit.itemId(), left, open._listedAt);
		}
		unsold.forEach((itemId, count) ->
		{
			if ((itemId != visit.itemId()) && (count > 0L))
			{
				bot.getItems().takeIn(itemId, count); // not the deal's goods: back to its bag, as any store's
			}
		});
		_host.dealNews(bot.getId(), visit.player(), visit.itemId(), DealNews.DONE);
		bot.getDecisions().add(LivingClock.now(), null, "Closed its store next to " + visit.player() + ": " + DecisionLog.num(left) + " of item " + visit.itemId() + " back to its listing in " + visit.town());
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
		_dwellMs.remove(visit.bot());
		_doneAt.remove(visit.bot());
		final HotColdHandoff handoff = _host.handoff();
		if (handoff != null)
		{
			handoff.endVisit(visit.bot());
		}
	}

	/**
	 * FPC-885: what bots make of a player's store now, for the Market tab. Any thread (reads only).
	 * @param objectId the player
	 * @return the store as the bots see it, or null when the player keeps no store bots trade at
	 */
	StoreInfo info(int objectId)
	{
		final Player store = World.getInstance().getPlayer(objectId);
		if (store == null)
		{
			return null;
		}
		return info(store, _schedules.get(objectId)); // no lock: planning may hold it for a while
	}

	private StoreInfo info(Player store, StorePacing.Schedule schedule)
	{
		final PrivateStoreType type = store.getPrivateStoreType();
		if (!_on || ((type != PrivateStoreType.SELL) && (type != PrivateStoreType.BUY)))
		{
			return null;
		}
		final boolean botBuys = type == PrivateStoreType.SELL;
		final TradeList list = botBuys ? store.getSellList() : store.getBuyList();
		if (list == null)
		{
			return null;
		}
		final long now = LivingClock.now();
		final List<BuyOrders.Order> orders = botBuys ? _host.book().orders() : List.of();
		final List<TownStock.Listing> listed = botBuys ? List.of() : _host.townStock().listings();
		final HotColdHandoff handoff = _host.handoff();
		final ColdLife.Context life = (handoff == null) ? null : handoff.life();
		final List<LineInfo> lines = new ArrayList<>();
		for (TradeItem item : new ArrayList<>(list.getItems()))
		{
			if ((item.getItem() == null) || (item.getCount() < 1))
			{
				continue;
			}
			final int itemId = item.getItem().getId();
			long units = 0L;
			long best = 0L;
			if (item.getEnchant() > 0)
			{
				lines.add(new LineInfo(itemId, item.getEnchant(), item.getCount(), item.getPrice(), botBuys, 0L, 0L, false));
				continue; // bots trade plain copies only
			}
			if (botBuys)
			{
				for (BuyOrders.Order order : orders)
				{
					if ((order.itemId() == itemId) && !BuyOrders.isPlayer(order.buyer()) && (order.count() > 0L))
					{
						units += order.count();
						best = Math.max(best, StorePacing.buyCeiling(order.price(), StorePacing.haggle(_params, now - order.posted())));
					}
				}
				if (_supplies && (life != null))
				{
					final long[] supply = supplyDemand(itemId, life);
					units += supply[0];
					best = Math.max(best, supply[1]);
				}
				lines.add(new LineInfo(itemId, 0, item.getCount(), item.getPrice(), true, units, best, (units > 0L) && (best > 0L) && (item.getPrice() <= best)));
			}
			else
			{
				final long trader = _host.traderPrice(itemId);
				for (TownStock.Listing listing : listed)
				{
					if ((listing.owner() < 0L) && (listing.itemId() == itemId))
					{
						units += listing.count();
					}
				}
				best = (trader <= 0L) ? 0L : StorePacing.sellFloor(_params, trader, _host.vendorPrice(itemId), _host.listingMs(), _host.listingMs()); // the least it takes for loot that waited longest
				lines.add(new LineInfo(itemId, 0, item.getCount(), item.getPrice(), false, units, best, (units > 0L) && (best > 0L) && (item.getPrice() >= best)));
			}
		}
		final long eta = ((schedule == null) || (schedule.lots <= 0)) ? 0L : StorePacing.eta(schedule.lots, (schedule.gapMs > 0L) ? schedule.gapMs : StorePacing.gap(_params, schedule.lots, 1.0, 0.5));
		long etaGuess = eta;
		if ((schedule == null) || (schedule.gapMs == 0L))
		{
			int lots = 0; // not planned yet (a store that just opened): a guess from what bots want
			for (LineInfo line : lines)
			{
				if (line.ok())
				{
					lots += StorePacing.lots(line.count(), Math.max(1L, Math.min(line.count(), line.units())));
				}
			}
			etaGuess = (lots > 0) ? StorePacing.eta(lots, StorePacing.gap(_params, lots, 0.85, 0.5)) : 0L;
		}
		return new StoreInfo(botBuys, lines, (schedule == null) ? 0L : schedule.traded, etaGuess);
	}

	/** @return how many of a shot or arrow the bots that fire it want, and the most one of them pays for one (FPC-886) */
	private long[] supplyDemand(int itemId, ColdLife.Context life)
	{
		final boolean shot = LivingSupplies.isShot(itemId);
		final boolean arrow = !shot && (LivingSupplies.arrowGrade(itemId) >= 0);
		long units = 0L;
		long best = 0L;
		if (!shot && !arrow)
		{
			return new long[] { 0L, 0L };
		}
		for (ColdBot bot : _host.bots())
		{
			if (shot)
			{
				if ((life.workshop() == null) || (life.workshop().shotFor(bot) != itemId))
				{
					continue;
				}
				final SupplyPlanner.Params supply = ColdLife.supplyFor(bot, life);
				final long want = SupplyPlanner.soulshotTarget(bot.isRewardClaimed(), supply) - bot.getSoulshots();
				if (want < Math.max(1L, SupplyPlanner.soulshotMinPurchase(bot.isRewardClaimed(), supply)))
				{
					continue;
				}
				units += want;
				final long planned = ColdLife.plannedPrices(bot, life).soulshot();
				if (planned < SupplyPlanner.NOT_SOLD)
				{
					best = Math.max(best, planned);
				}
			}
			else
			{
				if (ColdLife.arrowFor(bot, life) != itemId)
				{
					continue;
				}
				final long batch = LivingSupplies.arrowBatch();
				final long want = batch - ((bot.getArrowItem() == itemId) ? bot.getArrows() : 0L);
				if (want < Math.max(1L, batch / 4L))
				{
					continue;
				}
				units += want;
				best = Math.max(best, life.priceBook().listPrice(itemId));
			}
		}
		return new long[] { units, best };
	}

	/** FPC-889: whether the paces changed since the last save. */
	boolean dirty()
	{
		return _dirty;
	}

	/** @return the paces and the bots on their way, as the save file's text (FPC-889) */
	synchronized String encode()
	{
		_dirty = false;
		return StorePacing.encode(new ArrayList<>(_schedules.values()), new ArrayList<>(_trips.values()));
	}

	/** Brings back the paces and the bots on their way from the save file (FPC-889). */
	synchronized void decode(String text)
	{
		final Map<Integer, StorePacing.Schedule> schedules = StorePacing.map();
		final Map<Long, StorePacing.Trip> trips = StorePacing.map();
		StorePacing.decode(text, schedules, trips);
		_schedules.clear();
		_schedules.putAll(schedules);
		_trips.clear();
		_trips.putAll(trips);
		_dirty = false;
	}

	/** A population reset: the bots on their way are gone with their bots (the stores keep their pace). */
	void clearTrips()
	{
		_trips.clear();
		_dirty = true;
	}

	/** @return the paces kept, for tests and the log */
	synchronized List<StorePacing.Schedule> schedules()
	{
		return new ArrayList<>(_schedules.values());
	}
}
