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
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.managers.FakePlayerChatManager;
import org.l2jmobius.gameserver.managers.FakePlayerStoreFactory;
import org.l2jmobius.gameserver.managers.FakePlayerStoreSupply;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerStoreItem;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;

/**
 * Living bots in trade chat (FPC-634). Now and then, while the brain answers, a living bot posts a WTS for goods it really
 * has listed in a town or a WTB for one of its open buy orders. A player's WTS or WTB in trade chat is answered by the
 * living bot that really has the item or wants it, before the town fakes: it whispers its fixed price and where the deal
 * ends. A bot staying in the player's town comes over (it opens its own store next to the player, or buys at the player's
 * sell store); any other deal ends at the bot's stall in the goods' town, held for the player. Whispering a bot about its ad
 * or deal is answered here too. What a bot offered is saved with its shouts ({@link ShoutLog}), so a restart keeps the
 * stalls held.
 */
final class LivingTradeDesk implements FakePlayerChatManager.LivingTradeAnswers
{
	private static final Logger LOGGER = Logger.getLogger(LivingTradeDesk.class.getName());

	/** What the desk needs from the population. */
	interface Host
	{
		List<ColdBot> bots();

		ColdBot botById(long id);

		TownStock townStock();

		BuyOrders buyOrders();

		ZoneCatalog catalog();

		HotColdHandoff handoff();

		StoreVisits storeVisits();

		Set<Integer> shopkeeperItems();

		/** @return what this bot's stall leaves out (FPC-639), as LivingPopulationStalls */
		default Set<Integer> stallSkip(long owner)
		{
			return shopkeeperItems();
		}

		Random random();

		boolean closing();

		/** @return whether the bot stalls stand (BotStalls) */
		boolean stallsOn();

		/** Looks the stalls over now, so a held line shows at once. */
		void syncStalls();

		/** @return the place name the bot's zone has, for the brain */
		String ground(String zone);
	}

	private final Host _host;
	private volatile LivingTrade.Settings _settings = LivingTrade.Settings.defaults();
	private volatile long _worldAdAt; // the last ad of any bot (not saved: a restart waits one interval at most)

	LivingTradeDesk(Host host)
	{
		_host = host;
	}

	void setSettings(LivingTrade.Settings settings)
	{
		_settings = (settings == null) ? LivingTrade.Settings.defaults() : settings;
	}

	LivingTrade.Settings settings()
	{
		return _settings;
	}

	// ===== The held stall lines =====

	/** @return every stall line held now: an open ad's for anyone, a deal's for its player */
	Map<BotStalls.Key, Map<Integer, Long>> holds()
	{
		final long now = System.currentTimeMillis();
		final Map<BotStalls.Key, Map<Integer, Long>> out = new HashMap<>();
		for (ColdBot bot : _host.bots())
		{
			for (LivingTrade.Promise deal : bot.getShouts().deals(now))
			{
				out.computeIfAbsent(new BotStalls.Key(deal.town(), bot.getId(), deal.botBuys()), k -> new HashMap<>()).put(deal.itemId(), deal.price());
			}
		}
		return out;
	}

	// ===== Ads =====

	/** A bot's best ad: a listing it sells or an order it buys for. */
	private record Ad(ColdBot bot, LivingTrade.Promise deal, ItemTemplate item)
	{
	}

	/** Posts at most one ad (the population's executor, every shout pass). Only while a real player is online. */
	void safeAdTick()
	{
		if (_host.closing())
		{
			return;
		}
		try
		{
			adTick();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: trade ad pass failed: " + e.getMessage(), e);
		}
	}

	private void adTick()
	{
		final LivingTrade.Settings settings = _settings;
		final long now = System.currentTimeMillis();
		if (!settings.ads() || ((now - _worldAdAt) < settings.adIntervalMs()) || !anyHuman())
		{
			return;
		}
		final long sim = LivingClock.now();
		final Map<Long, Player> hot = PhantomManager.getInstance().livingPopulationPhantoms();
		final Map<Long, List<TownStock.Listing>> listings = new HashMap<>();
		for (TownStock.Listing listing : _host.townStock().listings())
		{
			if ((listing.owner() < 0L) && (listing.count() > 0L))
			{
				listings.computeIfAbsent(TownStock.payee(listing.owner()), k -> new ArrayList<>()).add(listing);
			}
		}
		final Map<Long, List<BuyOrders.Order>> orders = new HashMap<>();
		for (BuyOrders.Order order : _host.buyOrders().orders())
		{
			if (!BuyOrders.isPlayer(order.buyer()) && (order.count() > 0L))
			{
				orders.computeIfAbsent(order.buyer(), k -> new ArrayList<>()).add(order);
			}
		}
		final List<Ad> ads = new ArrayList<>();
		final List<Double> weights = new ArrayList<>();
		for (ColdBot bot : _host.bots())
		{
			if (!LivingPopulationSocial.canSpeak(bot, hot.get(bot.getId()), sim) || ((now - bot.getShouts().tradeAt()) < settings.adBotCooldownMs()) || (bot.getShouts().deals(now).size() >= LivingTrade.MAX_PROMISES))
			{
				continue;
			}
			final Ad ad = bestAd(bot, listings.get(bot.getId()), orders.get(bot.getId()), settings, now);
			if (ad != null)
			{
				ads.add(ad);
				weights.add(LivingChatter.replyWeight(bot.getTraits().sociability()));
			}
		}
		final int chosen = LivingTrade.pick(weights.stream().mapToDouble(Double::doubleValue).toArray(), _host.random().nextDouble());
		if (chosen < 0)
		{
			return;
		}
		final Ad ad = ads.get(chosen);
		_worldAdAt = now;
		ad.bot().getShouts().traded(now); // now, so a slow brain answer cannot make it two ads
		final String itemName = itemName(ad.item());
		final String facts = LivingTrade.facts(ad.deal(), itemName, ad.item().isStackable(), ad.bot().getName(), settings.holdMs() / 60_000L);
		ask(ad.bot(), hot.get(ad.bot().getId()), "AD", "", facts, line ->
		{
			if (line == null)
			{
				return; // the brain is off or gave nothing: no ad (living bots only advertise while the brain answers)
			}
			final String said = LivingTrade.fitsAd(line, ad.deal().botBuys(), itemName, ad.deal().price()) ? line : LivingTrade.plainAd(ad.deal().botBuys(), itemName, ad.deal().count(), ad.deal().price(), ad.item().isStackable(), ad.deal().town());
			if (!FakePlayerChatManager.reserveSparePublicChat())
			{
				return;
			}
			sayInTrade(ad.bot(), said);
			ad.bot().getShouts().offer(ad.deal(), System.currentTimeMillis());
			ad.bot().getDecisions().add(LivingClock.now(), null, "Posted in trade chat: " + said);
			_host.syncStalls(); // its stall shows the line at once
		});
	}

	/** @return the bot's most valuable ad worth posting: a listing at its stall price, or an open buy order; null when none is worth it */
	private Ad bestAd(ColdBot bot, List<TownStock.Listing> listings, List<BuyOrders.Order> orders, LivingTrade.Settings settings, long now)
	{
		Ad best = null;
		long bestValue = settings.minAdValue() - 1L;
		final boolean stalls = _host.stallsOn();
		if (stalls && (listings != null))
		{
			for (TownStock.Listing listing : listings)
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(listing.itemId());
				final long price = (item == null) ? 0L : sellPrice(bot.getId(), listing.town(), listing.itemId());
				final long count = item == null ? 0L : _host.townStock().count(listing.town(), TownStock.hunter(bot.getId()), listing.itemId());
				if ((price > 0L) && (count > 0L) && ((price * count) > bestValue))
				{
					bestValue = price * count;
					best = new Ad(bot, new LivingTrade.Promise(LivingTrade.ANYONE, listing.town(), false, listing.itemId(), count, price, now + settings.holdMs(), false, 0L), item);
				}
			}
		}
		if (stalls && (orders != null))
		{
			for (BuyOrders.Order order : orders)
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(order.itemId());
				final long value = order.count() * order.price();
				if ((item != null) && (order.price() > 0L) && (value > bestValue))
				{
					bestValue = value;
					best = new Ad(bot, new LivingTrade.Promise(LivingTrade.ANYONE, order.town(), true, order.itemId(), order.count(), order.price(), now + settings.holdMs(), false, order.id()), item);
				}
			}
		}
		return best;
	}

	/**
	 * @return the price the bot's stall in that town asks for one of the item, rounded down to what it says ({@link LivingTrade#quote}),
	 *         or 0 when its stall would not sell it
	 */
	private long sellPrice(long botId, String town, int itemId)
	{
		if (!(FakePlayerStoreFactory.supply() instanceof TownShops shops))
		{
			return 0L;
		}
		for (FakePlayerStoreSupply.Offer offer : shops.stallOffers(new TownShops.Stall(town, botId), _host.stallSkip(botId)))
		{
			if (offer.itemId() == itemId)
			{
				final List<FakePlayerStoreItem> line = FakePlayerStoreFactory.stallStock(List.of(offer), 1);
				return line.isEmpty() ? 0L : LivingTrade.quote(line.get(0).getPrice());
			}
		}
		return 0L;
	}

	// ===== Players' ads =====

	@Override
	public boolean answerAd(Player player, boolean playerSelling, int itemId, long wanted)
	{
		final LivingTrade.Settings settings = _settings;
		if (!settings.answers() || (player == null) || !LivingPopulationSocial.isHuman(player) || _host.closing())
		{
			return false;
		}
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		if (item == null)
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		final long sim = LivingClock.now();
		final Map<Long, Player> hot = PhantomManager.getInstance().livingPopulationPhantoms();
		final String here = (_host.catalog() == null) ? null : LivingPopulationStalls.townAt(_host.catalog(), player.getX(), player.getY());
		final Deal deal = playerSelling ? buyer(player, item, wanted, here, hot, sim, now) : seller(player, item, wanted, here, hot, sim, now);
		if (deal == null)
		{
			return false;
		}
		offer(deal.bot(), player, deal.promise(), item, hot.get(deal.bot().getId()), now);
		return true;
	}

	private record Deal(ColdBot bot, LivingTrade.Promise promise)
	{
	}

	/** @return whether a bot may make a player an offer now: awake, not dead, not holding a grudge, room for one more deal */
	private boolean mayOffer(ColdBot bot, Player player, Map<Long, Player> hot, long sim, long now)
	{
		return LivingPopulationSocial.canSpeak(bot, hot.get(bot.getId()), sim) && !LivingPopulationSocial.resents(bot, player) && ((bot.getShouts().deals(now).size() < LivingTrade.MAX_PROMISES) || bot.getShouts().deals(now).stream().anyMatch(d -> d.isFor(player.getName()) || d.isAd()));
	}

	/** @return whether a bot stays in the town and could go live there to come over */
	private boolean canCome(ColdBot bot, String town)
	{
		final StoreVisits visits = _host.storeVisits();
		final HotColdHandoff handoff = _host.handoff();
		if ((town == null) || (visits == null) || !visits.isOn() || (handoff == null) || !town.equals(bot.getTown()))
		{
			return false;
		}
		final String activity = bot.getActivity();
		return (ColdLife.IN_TOWN.equals(activity) || ColdLife.AFK.equals(activity)) && !handoff.hasStore(bot.getId()) && (handoff.isHot(bot.getId()) || handoff.canGoHot(bot, LivingClock.now()));
	}

	/** The bot with the item listed: one in the player's town that can come over first, then a listing in the player's town, then the cheapest. */
	private Deal seller(Player player, ItemTemplate item, long wanted, String here, Map<Long, Player> hot, long sim, long now)
	{
		final boolean stalls = _host.stallsOn();
		Deal best = null;
		int bestRank = -1;
		for (TownStock.Listing listing : _host.townStock().listings())
		{
			if ((listing.owner() >= 0L) || (listing.itemId() != item.getId()) || (listing.count() < 1L))
			{
				continue;
			}
			final ColdBot bot = _host.botById(TownStock.payee(listing.owner()));
			if ((bot == null) || !mayOffer(bot, player, hot, sim, now))
			{
				continue;
			}
			final long listed = _host.townStock().count(listing.town(), listing.owner(), item.getId());
			final long price = sellPrice(bot.getId(), listing.town(), item.getId());
			if ((listed < 1L) || (price < 1L))
			{
				continue;
			}
			final boolean comes = listing.town().equals(here) && canCome(bot, here);
			if (!comes && !stalls)
			{
				continue; // with no stalls and no way over, there is nowhere to end the deal
			}
			final int rank = comes ? 2 : listing.town().equals(here) ? 1 : 0;
			final long count = item.isStackable() ? ((wanted > 0L) ? Math.min(wanted, listed) : listed) : Math.min(listed, Math.max(1L, wanted));
			if ((best == null) || (rank > bestRank) || ((rank == bestRank) && (price < best.promise().price())))
			{
				bestRank = rank;
				best = new Deal(bot, new LivingTrade.Promise(player.getName(), listing.town(), false, item.getId(), count, price, now + _settings.holdMs(), comes, 0L));
			}
		}
		return best;
	}

	/** The bot with an open buy order for the item: one in the player's town that can come over first, then an order there, then the best paying. */
	private Deal buyer(Player player, ItemTemplate item, long offered, String here, Map<Long, Player> hot, long sim, long now)
	{
		final boolean stalls = _host.stallsOn();
		Deal best = null;
		int bestRank = -1;
		for (BuyOrders.Order order : _host.buyOrders().orders())
		{
			if (BuyOrders.isPlayer(order.buyer()) || (order.itemId() != item.getId()) || (order.count() < 1L) || (order.price() < 1L))
			{
				continue;
			}
			final ColdBot bot = _host.botById(order.buyer());
			if ((bot == null) || !mayOffer(bot, player, hot, sim, now))
			{
				continue;
			}
			final boolean comes = order.town().equals(here) && canCome(bot, here);
			if (!comes && !stalls)
			{
				continue;
			}
			final int rank = comes ? 2 : order.town().equals(here) ? 1 : 0;
			final long count = (offered > 0L) ? Math.min(offered, order.count()) : order.count();
			if ((best == null) || (rank > bestRank) || ((rank == bestRank) && (order.price() > best.promise().price())))
			{
				bestRank = rank;
				best = new Deal(bot, new LivingTrade.Promise(player.getName(), order.town(), true, item.getId(), count, order.price(), now + _settings.holdMs(), comes, order.id()));
			}
		}
		return best;
	}

	/** Makes the deal: saves it with the bot, holds its stall or sends it over, and whispers the player. */
	private void offer(ColdBot bot, Player player, LivingTrade.Promise deal, ItemTemplate item, Player live, long now)
	{
		bot.getShouts().drop(LivingTrade.ANYONE, deal.itemId()); // its open ad for this item is now this player's deal
		bot.getShouts().offer(deal, now);
		final String itemName = itemName(item);
		bot.getDecisions().add(LivingClock.now(), null, "Offered " + player.getName() + " in trade chat to " + (deal.botBuys() ? "buy " : "sell ") + DecisionLog.num(deal.count()) + " " + itemName + " at " + DecisionLog.num(deal.price()) + " each, " + (deal.comes() ? ("coming over in " + deal.town()) : ("at its stall in " + deal.town())));
		if (deal.comes())
		{
			_host.storeVisits().meet(new StoreVisits.Meet(bot.getId(), player.getObjectId(), player.getName(), deal.town(), deal.botBuys(), deal.orderId(), deal.itemId(), deal.count(), deal.price(), deal.until()));
		}
		_host.syncStalls(); // the stall line stands for the player (a bot that comes over keeps it too, in case it cannot)
		final String facts = LivingTrade.facts(deal, itemName, item.isStackable(), bot.getName(), _settings.holdMs() / 60_000L);
		final String plain = LivingTrade.plainOffer(deal, itemName, item.isStackable(), bot.getName());
		ask(bot, live, "OFFER", player.getName(), facts, line -> tell(player, bot, ((line != null) && LivingTrade.fits(line, itemName, deal.price())) ? line : plain));
	}

	// ===== Whispers about an ad or a deal =====

	/**
	 * A player whispers a bot that has an open ad or a deal with them (FPC-634): answered here when it is about that deal.
	 * @param player who whispered
	 * @param bot the bot
	 * @param text what they said
	 * @return whether it was answered here
	 */
	boolean whisper(Player player, ColdBot bot, String text)
	{
		if ((player == null) || (bot == null) || (text == null) || _host.closing())
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		final List<LivingTrade.Promise> deals = bot.getShouts().deals(now);
		LivingTrade.Promise mine = null;
		LivingTrade.Promise ad = null;
		for (LivingTrade.Promise deal : deals)
		{
			if (deal.isFor(player.getName()))
			{
				mine = deal;
			}
			else if (deal.isAd())
			{
				ad = deal;
			}
		}
		final LivingTrade.Promise about = (mine != null) ? mine : ad;
		final ItemTemplate item = (about == null) ? null : ItemData.getInstance().getTemplate(about.itemId());
		if ((item == null) || !LivingTrade.tradeTalk(text, itemName(item)) || LivingPopulationSocial.resents(bot, player))
		{
			return false;
		}
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		player.sendPacket(new CreatureSay(player, ChatType.WHISPER, "->" + bot.getName(), text));
		final String itemName = itemName(item);
		if (mine == null)
		{
			// The player answers its ad: the ad becomes their deal, ended in person when both stand in the town.
			if (!_settings.answers() || !stillThere(bot, ad))
			{
				tell(player, bot, LivingTrade.cancels(text) ? "np" : "sorry, thats gone already");
				bot.getShouts().drop(LivingTrade.ANYONE, ad.itemId());
				_host.syncStalls();
				return true;
			}
			if (LivingTrade.cancels(text))
			{
				tell(player, bot, "np");
				return true;
			}
			final String here = (_host.catalog() == null) ? null : LivingPopulationStalls.townAt(_host.catalog(), player.getX(), player.getY());
			final boolean comes = ad.town().equals(here) && canCome(bot, here);
			offer(bot, player, ad.forPlayer(player.getName(), now + _settings.holdMs(), comes), item, live, now);
			return true;
		}
		if (LivingTrade.cancels(text))
		{
			bot.getShouts().drop(player.getName(), mine.itemId());
			_host.syncStalls();
			tell(player, bot, "np, maybe next time");
			bot.getDecisions().add(LivingClock.now(), null, player.getName() + " called off the trade chat deal for " + itemName);
			return true;
		}
		final String facts = LivingTrade.facts(mine, itemName, item.isStackable(), bot.getName(), Math.max(1L, (mine.until() - now) / 60_000L)) + (LivingTrade.haggles(text) ? "note: they try to change the price; the price is fixed, say so kindly\n" : "") + "they said: " + text + "\n";
		final String plain = LivingTrade.haggles(text) ? ("price is fixed sorry, " + LivingTrade.say(mine.price()) + (item.isStackable() ? " each" : "")) : LivingTrade.plainOffer(mine, itemName, item.isStackable(), bot.getName());
		final LivingTrade.Promise deal = mine;
		ask(bot, live, "REPLY", player.getName(), facts, line -> tell(player, bot, ((line != null) && LivingTrade.fits(line, itemName, deal.price())) ? line : plain));
		return true;
	}

	/** @return whether the goods or the order of an ad are still there */
	private boolean stillThere(ColdBot bot, LivingTrade.Promise ad)
	{
		if (ad.botBuys())
		{
			final BuyOrders.Order order = _host.buyOrders().order(ad.orderId());
			return (order != null) && (order.count() > 0L);
		}
		return _host.townStock().count(ad.town(), TownStock.hunter(bot.getId()), ad.itemId()) > 0L;
	}

	// ===== News from a bot that came over =====

	/**
	 * @param botId the bot
	 * @param playerName the player
	 * @param itemId the item
	 * @param news what happened
	 */
	void dealNews(long botId, String playerName, int itemId, StoreVisits.DealNews news)
	{
		final ColdBot bot = _host.botById(botId);
		final Player player = (playerName == null) ? null : World.getInstance().getPlayer(playerName);
		if (bot == null)
		{
			return;
		}
		final long now = System.currentTimeMillis();
		LivingTrade.Promise deal = null;
		for (LivingTrade.Promise open : bot.getShouts().deals(now))
		{
			if (open.isFor(playerName) && (open.itemId() == itemId))
			{
				deal = open;
			}
		}
		switch (news)
		{
			case OPENED:
			{
				if (player != null)
				{
					tell(player, bot, "here, shop is up right next to you");
				}
				break;
			}
			case FAILED:
			{
				if (deal == null)
				{
					break;
				}
				final boolean fallback = _host.stallsOn() && (deal.botBuys() || (_host.townStock().count(deal.town(), TownStock.hunter(botId), itemId) > 0L));
				bot.getShouts().offer(new LivingTrade.Promise(deal.player(), deal.town(), deal.botBuys(), itemId, deal.count(), deal.price(), deal.until(), false, deal.orderId()), now);
				if (!fallback)
				{
					bot.getShouts().drop(deal.player(), itemId);
				}
				_host.syncStalls();
				if (player != null)
				{
					tell(player, bot, fallback ? (deal.botBuys() ? ("cant come over after all sry, my buy stall in " + deal.town() + " takes it at " + LivingTrade.say(deal.price())) : ("cant come over after all sry, its on my stall in " + deal.town() + " for u, " + LivingTrade.say(deal.price()))) : "sorry, its gone already");
				}
				break;
			}
			case DONE:
			{
				if (deal != null)
				{
					bot.getShouts().drop(deal.player(), itemId);
					_host.syncStalls();
				}
				if ((player != null) && (deal != null) && deal.botBuys())
				{
					tell(player, bot, "got it, ty");
				}
				break;
			}
		}
	}

	// ===== Speaking =====

	/** Asks the brain for a line; {@code onLine} gets null when the brain is off or gave nothing. */
	private void ask(ColdBot bot, Player live, String kind, String playerName, String facts, java.util.function.Consumer<String> onLine)
	{
		final int level = (live != null) ? live.getLevel() : bot.getLevel();
		final PlayerClass playerClass = PlayerClass.getPlayerClass((live != null) ? live.getPlayerClass().getId() : bot.getClassId());
		final String location = (live != null) ? FakePlayerChatManager.nearestLocation(live) : FakePlayerChatManager.nearestLocation(bot.getX(), bot.getY());
		final String activity = LivingChat.activity(bot.getActivity(), _host.ground(bot.getZone()), bot.getTown());
		FakePlayerChatManager.getInstance().askLivingTrade(bot.getName(), level, LivingPopulationSocial.displayName(playerClass), LivingPopulationSocial.displayName(bot.getRace()), location, activity, kind, playerName, facts, onLine);
	}

	private static void tell(Player player, ColdBot bot, String text)
	{
		if ((player != null) && player.isOnline() && (text != null) && !text.isBlank())
		{
			player.sendPacket(new CreatureSay(null, ChatType.WHISPER, bot.getName(), text));
			bot.getDecisions().add(LivingClock.now(), null, "Whispered " + player.getName() + ": " + text);
		}
	}

	/** Says an ad in trade chat, heard by every real player (as the town fakes' trade chat). */
	private static void sayInTrade(ColdBot bot, String text)
	{
		final Player speaker = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		final CreatureSay packet = new CreatureSay(speaker, ChatType.TRADE, bot.getName(), text);
		for (Player player : World.getInstance().getPlayers())
		{
			if ((player != null) && player.isOnline() && (player.getClient() != null) && !player.isBuddyBot())
			{
				player.sendPacket(packet);
			}
		}
	}

	private static boolean anyHuman()
	{
		for (Player player : World.getInstance().getPlayers())
		{
			if ((player != null) && player.isOnline() && (player.getClient() != null) && !player.isBuddyBot() && !player.isBotIgnored())
			{
				return true;
			}
		}
		return false;
	}

	/** @return the item's name as players write it (no Common Item star) */
	static String itemName(ItemTemplate item)
	{
		return item.getName().replace("*", "").trim();
	}
}
