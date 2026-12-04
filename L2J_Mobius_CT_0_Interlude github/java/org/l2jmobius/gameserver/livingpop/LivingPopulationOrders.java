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

import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ScheduledExecutorService;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;

/** Request, settlement and refund orchestration on the existing manager execution paths. */
final class LivingPopulationOrders
{
	interface Host
	{
		List<ColdBot> bots();
		LivingPopulationManager.MerchantConfig merchant();
		HotColdHandoff handoff();
		TownStock townStock();
		ScheduledExecutorService executor();
		ColdBot botById(long id);
		ColdBot merchantBot();
		boolean isBotId(long id);
		void payOwner(long id, long adena, EconomyLedger.Flow flow, String town);
		void tell(long playerId, String text);
		/** Whispers a real player as this crafter (nothing when it is a bot or offline). */
		void tellAs(long playerId, String crafter, String text);
		void whisper(Player player, String name, String text);
		GearCrafting.Market snapshotMarket(double share, long forPlayer);
		GearCrafting.Market snapshotMarket(double share, long forPlayer, long crafter);
		Crafters.Trade tradeOf(ColdBot bot);
		GearCrafting.Recipe gearRecipeOf(int productId);
		List<GearCrafting.Recipe> gearRecipeList();
		/** @return the gear, materials and shots a player can order (FPC-659), the gear first */
		List<GearCrafting.Recipe> craftRecipeList();
		/** @return the recipe of the gear, materials or shots a player can order (FPC-659), or null */
		GearCrafting.Recipe craftRecipeOf(int productId);
	}
	private final Host _host;
	private static final Logger LOGGER = Logger.getLogger(LivingPopulationManager.class.getName());
	private final PlayerRequests _requests = new PlayerRequests(); // what real players asked the gear crafters for, and what they laid out on their orders (saved)
	private final Map<Long, long[]> _blocked = new ConcurrentHashMap<>(); // hunters held up by stock a player's request set aside: bot id to {product, time}
	private final GearOrders _gearOrders = new GearOrders(); // the book of gear orders the hunters and the Merchant share (saved)
	private static final String HELP = "I craft to order: gear, and materials and shots too. Whisper me: craft <exact item name or item id> (it has to be the exact name, I can't guess; use the item id if the name has odd characters), or craft <how many> <item> for materials and shots, like craft 50 Steel (the materials are set aside for you), cancel, status, trade (when I tell you it is ready). One request an hour. Or whisper me 'open shop' and I'll come to your town and open a craft shop for 30 minutes, for you to craft with your own materials.";
	/** What a player whispers a gear crafter to have it open a craft shop in the player's town (FPC-660), and to close it. */
	static final Set<String> SHOP_OPEN = Set.of("open shop", "open a shop", "open craft shop", "open a craft shop", "craft shop");
	static final Set<String> SHOP_CLOSE = Set.of("close shop", "close the shop", "close craft shop", "close your shop");

	/**
	 * A player asks a gear crafter for a craft shop (FPC-660): the crafter goes to the player's town (the nearest one when the
	 * player is out in the field) and sits in a dwarven manufacture store there with every recipe it knows ({@link ColdLifeCrafting#tendShopRequest}).
	 * @return what the crafter answers
	 */
	String openShop(Player sender, ColdBot bot, long now)
	{
		final long id = sender.getObjectId();
		if (!(ColdLife._craftersHot && ColdLife._privateStores && ColdLife._manufactureStores))
		{
			return "Craft shops are not open on this server, sorry.";
		}
		if (ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName()))
		{
			return "I can't leave my shot business for a craft shop. Ask another crafter.";
		}
		if (bot.getShopFor() == id)
		{
			return bot.isShopOpen() ? ("My craft shop is open in " + bot.getShopTown() + ". Whisper me 'close shop' when you are done.") : ("I'm on my way to " + bot.getShopTown() + " to open your craft shop.");
		}
		if (bot.getShopFor() != 0L)
		{
			return "I'm already keeping a craft shop for someone else. Ask me again later.";
		}
		for (ColdBot other : _host.bots())
		{
			if (other.getShopFor() == id)
			{
				return "You already have a craft shop with " + other.getName() + ". One at a time.";
			}
		}
		if ((bot.getRecipes() == 0) && bot.getGearRecipes().isEmpty())
		{
			return "I don't know any recipes yet, so I'd have nothing to offer in a shop.";
		}
		final String activity = bot.getActivity();
		if ((bot.getParty() != 0L) || ColdLife.RAIDING.equals(activity) || ColdLife.SIEGING.equals(activity) || ColdLife.CLAN_QUEST.equals(activity) || ColdLife.FESTIVAL.equals(activity))
		{
			return "I'm busy with my group right now. Ask me again later.";
		}
		final ColdLife.Context life = _host.handoff().life();
		ZoneCatalog.Town town = null;
		if (life != null)
		{
			final ZoneCatalog.Point here = new ZoneCatalog.Point(sender.getX(), sender.getY(), sender.getZ());
			double best = Double.MAX_VALUE;
			for (ZoneCatalog.Town candidate : life.catalog().towns())
			{
				final double distance = candidate.arrival().distance(here);
				if (distance < best)
				{
					best = distance;
					town = candidate;
				}
			}
		}
		if (town == null)
		{
			return "I can't tell where you are. Try again in a town.";
		}
		bot.setShop(id, town.name(), now + ColdLifeCrafting.SHOP_REACH_MS, false);
		final boolean busy = (_gearOrders.crafting(bot.getId()) != null) || ((activity != null) && activity.startsWith("gear_"));
		return "Alright, I'll come to " + town.name() + " and open a craft shop there for " + (ColdLifeCrafting.SHOP_MS / 60_000L) + " minutes" + (busy ? ", once I've finished the job I'm on" : "") + ". I'll whisper you when it's open. Bring your own materials.";
	}

	/** @return what the crafter answers when the player asks it to close (or not open) the player's craft shop (FPC-660) */
	String closeShop(Player sender, ColdBot bot, long now)
	{
		final long id = sender.getObjectId();
		if (bot.getShopFor() != id)
		{
			return "I'm not keeping a craft shop for you.";
		}
		if (!bot.isShopOpen())
		{
			bot.setShop(0L, null, 0L, false);
			return "Alright, I won't come then.";
		}
		bot.setShop(0L, null, 0L, false);
		if (ColdLife.AFK.equals(bot.getActivity()) && (bot.getLeg() != null) && !bot.getLeg().done(now))
		{
			bot.setLeg(TravelLeg.stay(new ZoneCatalog.Point(bot.getX(), bot.getY(), bot.getZ()), now, 0L)); // its break there ends with the shop
		}
		return "Alright, I'm closing up. Good luck with your crafts.";
	}

	/** The most crafts one player's order of materials or shots may take (FPC-659). */
	static final int MAX_CRAFTS = 100;
	private static final double TRADE_RANGE = 3000.0;
	private static final int PLAYER_PRIORITY = 998;
	LivingPopulationOrders(Host host) { _host = host; }

	/** @return whether a product is a player's materials or shots (FPC-659), not gear: kept by its crafter until the trade, never in the town stock */
	boolean isGoods(int productId)
	{
		return (_host.gearRecipeOf(productId) == null) && (_host.craftRecipeOf(productId) != null);
	}

	/** @return whether this bot takes players' craft jobs: any crafter of the gear trade (FPC-636; before only the Merchant) */
	boolean takesPlayerCrafts(ColdBot bot)
	{
		final Crafters.Trade trade = (bot == null) ? null : _host.tradeOf(bot);
		return (trade != null) && trade.gear();
	}

	/** @return the id of the crafter a player's job is with (0: the Merchant, as saved before FPC-636), or -1 when it has none */
	long crafterIdOf(long playerId)
	{
		final GearOrders.Order order = _gearOrders.of(playerId);
		if ((order != null) && (order.state() != GearOrders.State.WISH))
		{
			return order.crafter();
		}
		final PlayerRequests.Request request = _requests.of(playerId);
		return (request != null) ? request.crafter() : (order != null) ? 0L : -1L;
	}

	/** @return the crafter a player's job is with, or null (none, or that crafter left the population) */
	ColdBot crafterOf(long playerId)
	{
		final long id = crafterIdOf(playerId);
		return (id < 0L) ? null : (id == 0L) ? _host.merchantBot() : _host.botById(id);
	}

	/** @return the name the player's crafter whispers under; the Merchant's when it has none */
	String crafterName(long playerId)
	{
		final ColdBot crafter = crafterOf(playerId);
		return (crafter == null) ? ShotCrafting.MERCHANT : crafter.getName();
	}

	/** @return whether some gear crafter could craft this with that stock (the hunter held up could then be served) */
	private boolean anyGearCrafterCan(GearCrafting.Recipe recipe, GearCrafting.Market market)
	{
		for (ColdBot crafter : _host.bots())
		{
			if (takesPlayerCrafts(crafter) && GearCrafting.craftable(recipe, crafter.getLevel(), crafter.getGearRecipes(), market))
			{
				return true;
			}
		}
		return false;
	}

	/** @return a crafter's name by id (0 or gone: the Merchant's) */
	private String nameOf(long crafterId)
	{
		final ColdBot crafter = (crafterId == 0L) ? null : _host.botById(crafterId);
		return (crafter == null) ? ShotCrafting.MERCHANT : crafter.getName();
	}

	/** @return the player's craft job for the Market tab's My orders, or null when it has none */
	MarketBoard.CraftJob craftJob(long playerId)
	{
		final GearOrders.Order order = _gearOrders.of(playerId);
		final PlayerRequests.Request request = _requests.of(playerId);
		if ((order == null) && (request == null))
		{
			return null;
		}
		final ColdBot crafter = crafterOf(playerId);
		final String where = (crafter == null) || (crafter.getTown() == null) ? "" : crafter.getTown();
		final int productId = (order != null) ? order.productId() : request.productId();
		final String name = (crafter == null) ? ShotCrafting.MERCHANT : crafter.getName();
		final int pieces = (order == null) ? 1 : order.pieces();
		if ((order == null) || (order.state() == GearOrders.State.WISH))
		{
			return new MarketBoard.CraftJob(productId, name, where, _requests.asked(playerId) ? "Waiting for your yes" : "Queued", 0L, pieces);
		}
		if (order.state() == GearOrders.State.CRAFTING)
		{
			return new MarketBoard.CraftJob(productId, name, where, "Being made", order.due(), pieces);
		}
		return new MarketBoard.CraftJob(productId, name, (order.town() == null) ? where : order.town(), "Ready, come and trade", order.due(), pieces);
	}

	/** @return whether this crafter is the one the player's job is with */
	boolean isPlayersCrafter(long playerId, ColdBot crafter)
	{
		final long id = crafterIdOf(playerId);
		return (crafter != null) && ((id == 0L) ? ShotCrafting.MERCHANT.equalsIgnoreCase(crafter.getName()) : (id == crafter.getId()));
	}
	PlayerRequests requests() { return _requests; }
	GearOrders gearOrders() { return _gearOrders; }
	Map<Long, long[]> blocked() { return _blocked; }
	boolean completeTrade(long botId, String town, int productId, long paid)
	{
		final GearOrders.Order order = _gearOrders.of(botId);
		if ((order == null) || (order.state() != GearOrders.State.READY) || (order.productId() != productId) || !town.equals(order.town()))
		{
			return false;
		}
		final long crafter = order.crafter();
		if (isGoods(productId))
		{
			// A player's materials or shots (FPC-659) are never parked in the town stock, where another craft could use them up: the
			// crafter hands them over from its own bag and is paid the whole price.
			if (crafter == 0L)
			{
				return false;
			}
			_host.payOwner(crafter, Math.max(0L, paid), EconomyLedger.Flow.BOT_TRADE_IN, town);
			EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, town, productId, order.pieces(), Math.max(0L, paid));
			_gearOrders.remove(botId);
			_requests.settle(botId);
			return true;
		}
		final List<TownStock.Listing> taken = (crafter == 0L) ? null : _host.townStock().take(town, crafter, productId, order.pieces()); // the crafter's own piece (a player's whole stack, FPC-659), never a hunter's or the trader's copy of it
		if (taken == null)
		{
			return false;
		}
		final List<Long> shares = TownStock.shares(taken, Math.max(0L, paid));
		for (int i = 0; i < taken.size(); i++)
		{
			_host.payOwner(taken.get(i).owner(), shares.get(i), EconomyLedger.Flow.BOT_TRADE_IN, town);
		}
		EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, town, productId, order.pieces(), Math.max(0L, paid));
		_gearOrders.remove(botId);
		_requests.settle(botId);
		// The pieces of the craft beyond the ones its other orders hold are excess once this trade is done: the crafter sells them to a vendor at half their reference price.
		final long spare = _host.townStock().count(town, crafter, productId) - _gearOrders.ready(productId, crafter);
		if ((spare > 0L) && (_host.townStock().take(town, crafter, productId, spare) != null))
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(productId);
			final long value = spare * ((item == null) ? 0L : Math.max(0L, item.getReferencePrice() / 2L));
			_host.payOwner(crafter, value, EconomyLedger.Flow.VENDOR_SALES, town);
			EconomyLedger.get().move(EconomyLedger.Move.VENDORED, town, productId, spare, value);
		}
		return true;
	}

	boolean chargeBot(long id, long adena)
	{
		final long held = _host.handoff().hotAdena(id);
		if (held >= 0L)
		{
			final boolean charged = (held >= adena) && _host.handoff().chargeHot(id, adena); // a live character is charged only what it holds
			if (charged)
			{
				EconomyLedger.get().money(EconomyLedger.Flow.BOT_TRADE_OUT, _host.botById(id), null, adena);
			}
			return charged;
		}
		for (ColdBot bot : _host.bots())
		{
			if (bot.getId() == id)
			{
				synchronized (bot)
				{
					if (bot.getAdena() < adena)
					{
						return false;
					}
					bot.setAdena(bot.getAdena() - adena);
				}
				EconomyLedger.get().money(EconomyLedger.Flow.BOT_TRADE_OUT, bot, null, adena);
				return true;
			}
		}
		final Player player = World.getInstance().getPlayer((int) id); // a real player
		if ((player != null) && (adena <= Integer.MAX_VALUE) && (player.getAdena() >= adena))
		{
			return player.reduceAdena(ItemProcessType.REWARD, (int) adena, null, true);
		}
		return false;
	}

	void expireGearOrders()
	{
		final GearCrafting.Params params = (_host.merchant() == null) ? null : _host.merchant().gear();
		if (params == null)
		{
			return;
		}
		final long now = LivingClock.now();
		final ColdBot merchant = _host.merchantBot();
		if (merchant != null)
		{
			_gearOrders.adopt(merchant.getId()); // orders saved before orders had a crafter were all hers
		}
		// A player that has not come for its piece in an hour: she is refunded and keeps the materials.
		for (GearOrders.Order late : _gearOrders.orders(GearOrders.State.READY))
		{
			if ((_requests.spent(late.botId()) != null) && ((now - late.at()) > PlayerRequests.HOLD_MS) && !_host.isBotId(late.botId()) && (_gearOrders.remove(late.botId()) != null)) // lapse whispers as late.crafter()
			{
				lapse(late, _host.botById(late.crafter()));
			}
		}
		for (GearOrders.Order gone : _gearOrders.expire(now, params.wishMs(), params.readyMs(), 24L * 3_600_000L))
		{
			if (gone.state() == GearOrders.State.WISH)
			{
				final PlayerRequests.Request dropped = _requests.remove(gone.botId());
				if (dropped != null)
				{
					_host.tellAs(gone.botId(), nameOf(dropped.crafter()), "Your request has waited too long, so I've let it go and released the materials I set aside.");
				}
				continue;
			}
			lapse(gone, _host.botById(gone.crafter()));
		}
	}

	void lapse(GearOrders.Order gone, ColdBot merchant)
	{
		if (gone.advance() > 0L)
		{
			refund(gone.botId(), gone.advance());
			if (merchant != null)
			{
				synchronized (merchant)
				{
					merchant.setAdena(Math.max(0L, merchant.getAdena() - gone.advance()));
				}
				EconomyLedger.get().money(EconomyLedger.Flow.ADVANCES_RETURNED, merchant, gone.town(), gone.advance());
			}
		}
		final boolean piece = (gone.state() == GearOrders.State.READY) && (gone.town() != null) && (merchant != null) && (isGoods(gone.productId()) || (_host.townStock().take(gone.town(), merchant.getId(), gone.productId(), gone.pieces()) != null)); // a player's materials or shots are in the crafter's bag (FPC-659)
		final PlayerRequests.Spent spent = _requests.settle(gone.botId());
		if ((spent != null) && (merchant != null))
		{
			final String town = (gone.town() != null) ? gone.town() : GearCrafting.C_TOWN;
			spent.mats().forEach((item, count) ->
			{
				_host.townStock().add(town, merchant.getId(), item, count);
				EconomyLedger.get().move(EconomyLedger.Move.RETURNED, town, item, count, 0L);
			});
			_host.tellAs(gone.botId(), (merchant != null) ? merchant.getName() : ShotCrafting.MERCHANT, "You didn't come for your order in time, so I've cancelled it" + ((gone.advance() > 0L) ? " and returned your advance." : "."));
		}
		else if (piece && (merchant != null))
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(gone.productId());
			final long value = (item == null) ? 0L : (gone.pieces() * Math.max(0L, item.getReferencePrice() / 2L));
			_host.payOwner(merchant.getId(), value, EconomyLedger.Flow.VENDOR_SALES, gone.town());
			EconomyLedger.get().move(EconomyLedger.Move.VENDORED, gone.town(), gone.productId(), gone.pieces(), value);
		}
	}

	void refund(long id, long adena)
	{
		if ((adena <= 0L) || _host.isBotId(id) || (World.getInstance().getPlayer((int) id) != null))
		{
			_host.payOwner(id, adena, EconomyLedger.Flow.REFUNDS, null);
			return;
		}
		_requests.owe(id, adena);
	}

	void payOwed()
	{
		for (Map.Entry<Long, Long> owed : _requests.owed().entrySet())
		{
			final Player player = World.getInstance().getPlayer((int) owed.getKey().longValue());
			if ((player != null) && player.isOnline())
			{
				final long adena = _requests.clearOwed(owed.getKey());
				if (adena > 0L)
				{
					_host.payOwner(owed.getKey(), adena, EconomyLedger.Flow.REFUNDS, null);
					_host.tell(owed.getKey(), "You weren't around when your order was cancelled, so here are the " + adena + " adena of your advance.");
				}
			}
		}
	}

	void checkRequests()
	{
		final long now = LivingClock.now();
		payOwed();
		for (PlayerRequests.Request gone : _requests.expire(now))
		{
			_gearOrders.clearWish(gone.playerId());
			_host.tellAs(gone.playerId(), nameOf(gone.crafter()), "Your request has lapsed, so I've released the materials I set aside.");
		}
		_blocked.values().removeIf(entry -> (now - entry[1]) > 30 * 60_000L);
		if (_blocked.isEmpty())
		{
			return;
		}
		for (PlayerRequests.Request request : _requests.askable(now))
		{
			final GearOrders.Order order = _gearOrders.of(request.playerId());
			if ((order == null) || (order.state() != GearOrders.State.WISH))
			{
				continue;
			}
			// A hunter that could be served if this request's stock were free?
			final GearCrafting.Market free = _host.snapshotMarket(GearCrafting.STOCK_SHARE, request.playerId());
			for (long[] entry : _blocked.values())
			{
				final GearCrafting.Recipe recipe = _host.gearRecipeOf((int) entry[0]);
				if ((recipe == null) || !anyGearCrafterCan(recipe, free))
				{
					continue;
				}
				final boolean uses = request.mats().containsKey(recipe.recipeItemId()) || recipe.ingredients().keySet().stream().anyMatch(request.mats()::containsKey);
				if (uses && _requests.ask(request.playerId(), now))
				{
					final ItemTemplate item = ItemData.getInstance().getTemplate(request.productId());
					_host.tell(request.playerId(), "Another buyer wants materials I set aside for your " + ((item == null) ? "order" : item.getName()) + ". Do you want to go ahead with the exchange now? Whisper me 'yes' to continue, or 'no' and I'll release them (I'll take silence as a no in " + (PlayerRequests.ANSWER_MS / 60_000L) + " minutes).");
					return;
				}
			}
		}
	}

	boolean handleRequestCommand(Player sender, ColdBot bot, String text)
	{
		final GearCrafting.Params params = (_host.merchant() == null) ? null : _host.merchant().gear();
		if ((params == null) || !takesPlayerCrafts(bot))
		{
			return false; // only a crafter of the gear trade takes craft jobs (FPC-636)
		}
		final String line = text.trim();
		final String lower = line.toLowerCase(java.util.Locale.ROOT);
		final long id = sender.getObjectId();
		final boolean command = _requests.asked(id) ? (lower.equals("yes") || lower.equals("no") || lower.equals("y") || lower.equals("n")) : (lower.startsWith("craft ") || lower.startsWith("order ") || lower.equals("craft") || lower.equals("cancel") || lower.equals("status") || lower.equals("trade") || lower.equals("pay") || SHOP_OPEN.contains(lower) || SHOP_CLOSE.contains(lower));
		if (!command)
		{
			return false;
		}
		if (!ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName()) && !lower.startsWith("craft") && !lower.startsWith("order ") && !SHOP_OPEN.contains(lower) && !SHOP_CLOSE.contains(lower) && !isPlayersCrafter(id, bot))
		{
			return false; // a bare "cancel", "trade" or "status" to another crafter is for its other talk (a trade chat deal), unless the player's job is with it
		}
		sender.sendPacket(new CreatureSay(sender, ChatType.WHISPER, "->" + bot.getName(), text));
		// Answered on the population's own thread, the one that accepts, finishes and lapses orders, so a cancel or a trade
		// never lands halfway through one of those.
		final ScheduledExecutorService executor = _host.executor();
		if (executor != null)
		{
			executor.execute(() ->
			{
				try
				{
					_host.whisper(sender, bot.getName(), requestAnswer(sender, bot, line, lower));
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: gear request from " + sender.getName() + " failed: " + e.getMessage(), e);
				}
			});
		}
		return true;
	}

	String requestAnswer(Player sender, ColdBot bot, String line, String lower)
	{
		final long id = sender.getObjectId();
		final long now = LivingClock.now();
		if (!_requests.asked(id) && (SHOP_OPEN.contains(lower) || SHOP_CLOSE.contains(lower)))
		{
			return SHOP_OPEN.contains(lower) ? openShop(sender, bot, now) : closeShop(sender, bot, now); // a craft shop is not a craft job (FPC-660)
		}
		final long with = crafterIdOf(id);
		if ((with >= 0L) && !isPlayersCrafter(id, bot))
		{
			return "Your craft job is with " + crafterName(id) + ", not me. Whisper them 'status'. One job at a time.";
		}
		String answer;
		if (_requests.asked(id))
		{
			if (lower.startsWith("y"))
			{
				_requests.confirm(id, now);
				final PlayerRequests.Request request = _requests.of(id);
				if (request != null)
				{
					final GearOrders.Order queued = _gearOrders.of(id);
					_gearOrders.wish(id, PLAYER_PRIORITY, request.productId(), sender.getAdena(), now, (queued == null) ? 1 : queued.pieces()); // first in line now, for the same number (FPC-659)
				}
				answer = "Good, I'll start on it as soon as I'm free.";
			}
			else
			{
				_requests.remove(id);
				_gearOrders.clearWish(id);
				answer = "Alright, I've released the materials.";
			}
		}
		else if (lower.equals("cancel"))
		{
			final GearOrders.Order order = _gearOrders.of(id);
			if ((order != null) && (order.state() != GearOrders.State.WISH))
			{
				answer = "I've already started yours, so I can't drop it now. Whisper 'status' to see where it is.";
			}
			else
			{
				_requests.remove(id);
				_gearOrders.clearWish(id);
				answer = (order == null) ? "You have no request with me." : "Done, I've released the materials.";
			}
		}
		else if (lower.equals("status"))
		{
			final GearOrders.Order order = _gearOrders.of(id);
			final long wait = _requests.cooldownLeft(id, now);
			answer = (order == null) ? ("You have nothing with me." + ((wait > 0L) ? (" You can ask for something new in " + (wait / 60_000L + 1L) + " minutes.") : "")) : switch (order.state())
			{
				case WISH -> "Your request is in my queue.";
				case CRAFTING -> "I'm making it now.";
				case READY -> "It's ready in " + order.town() + ": whisper 'trade' when you are there with " + order.due() + " adena" + ((order.pieces() > 1) ? (" for all " + order.pieces() + ".") : ".");
			};
		}
		else if (lower.equals("trade") || lower.equals("pay"))
		{
			answer = playerTrade(sender, bot);
		}
		else
		{
			answer = playerRequest(sender, bot, line.length() > 6 ? line.substring(6).trim() : "", now);
		}
		return answer;
	}

	/**
	 * @param merchant the crafter asked: any crafter of the gear trade (FPC-636)
	 */
	String playerRequest(Player sender, ColdBot merchant, String what, long now)
	{
		final long id = sender.getObjectId();
		if ((merchant == null) || !takesPlayerCrafts(merchant) || what.isEmpty())
		{
			return HELP;
		}
		if ((_requests.of(id) != null) || (_gearOrders.of(id) != null))
		{
			return isPlayersCrafter(id, merchant) ? "You already have an order with me. Whisper 'status'." : ("You already have a craft job with " + crafterName(id) + ". Whisper them 'status'. One job at a time.");
		}
		final long wait = _requests.cooldownLeft(id, now);
		if (wait > 0L)
		{
			return "I can only take one request from you an hour. Ask me again in " + (wait / 60_000L + 1L) + " minutes.";
		}
		// "craft 50 Steel" (FPC-659): a number first asks for that many of a material or shot, rounded up to whole crafts.
		String name = what;
		long wanted = 0L;
		final java.util.regex.Matcher counted = java.util.regex.Pattern.compile("^(\\d{1,9})\\s+(.+)$").matcher(what);
		if (counted.matches())
		{
			wanted = Long.parseLong(counted.group(1));
			name = counted.group(2).trim();
		}
		GearCrafting.Recipe single = null;
		boolean gear = false;
		final List<GearCrafting.Recipe> list = _host.craftRecipeList();
		final int gearCount = _host.gearRecipeList().size();
		for (int i = 0; i < list.size(); i++)
		{
			final GearCrafting.Recipe candidate = list.get(i);
			final ItemTemplate item = ItemData.getInstance().getTemplate(candidate.productId());
			if ((item != null) && (name.equals(String.valueOf(candidate.productId())) || item.getName().equalsIgnoreCase(name)))
			{
				single = candidate;
				gear = i < gearCount;
				break;
			}
		}
		if ((single == null) && (wanted > 0L) && !name.equals(what))
		{
			// An item whose name starts with a number: the whole line is its name.
			for (GearCrafting.Recipe candidate : list)
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(candidate.productId());
				if ((item != null) && item.getName().equalsIgnoreCase(what))
				{
					single = candidate;
					wanted = 0L;
					break;
				}
			}
		}
		if (single == null)
		{
			return "I can only work from the exact item name, spelled exactly as the game shows it, or its item id; I can't guess. If the name has unusual characters or several items share it, give me the item id instead. I don't know a piece called that.";
		}
		if (gear && (wanted > 1L))
		{
			return "I make gear one piece at a time. Ask me for one, without a number.";
		}
		// Gear is one piece; materials and shots are whole crafts: what was asked for, rounded up, one craft when no number was given.
		final int perCraft = Math.max(1, single.perCraft());
		final int crafts = gear ? 1 : (int) Math.max(1L, Math.min(MAX_CRAFTS, (Math.max(1L, wanted) + perCraft - 1L) / perCraft));
		if (!gear && (wanted > ((long) MAX_CRAFTS * perCraft)))
		{
			return "That's more than I can take on in one job. I can make up to " + ((long) MAX_CRAFTS * perCraft) + " at once.";
		}
		final int pieces = gear ? 1 : (crafts * perCraft);
		final boolean stack = pieces > 1;
		final GearCrafting.Recipe recipe = stack ? single.lot(crafts) : single;
		final GearCrafting.Market market = _host.snapshotMarket(0.7, id, merchant.getId()); // as the crafter will see it when it takes the job (LivingPopulationWorkshop.gearAccept)
		final GearCrafting.Quote quote = stack ? GearCrafting.quoteWhole(recipe, merchant.getLevel(), merchant.getGearRecipes(), market, sender.getAdena(), GearCrafting.SURCHARGE_MAX) : GearCrafting.quote(recipe, merchant.getLevel(), merchant.getGearRecipes(), market, sender.getAdena(), GearCrafting.SURCHARGE_MAX);
		if (quote == null)
		{
			final boolean possible = (stack ? GearCrafting.quoteWhole(recipe, merchant.getLevel(), merchant.getGearRecipes(), market, Long.MAX_VALUE, GearCrafting.SURCHARGE_MAX) : GearCrafting.quote(recipe, merchant.getLevel(), merchant.getGearRecipes(), market, Long.MAX_VALUE, GearCrafting.SURCHARGE_MAX)) != null;
			_requests.deny(id, now);
			return (possible ? "That would cost more than you have on you." : "I can't make that right now.") + " You can ask me again in " + (PlayerRequests.DENIED_COOLDOWN_MS / 60_000L) + " minutes.";
		}
		final Map<Integer, Long> mats = new HashMap<>();
		recipe.ingredients().forEach((item, count) -> {
			final GearCrafting.Cost cost = GearCrafting.cost(item, count, market);
			if ((cost != null) && (cost.fromStock() > 0L))
			{
				mats.put(item, cost.fromStock());
			}
		});
		if (quote.recipeCost() > 0L)
		{
			final GearCrafting.Cost cost = GearCrafting.cost(recipe.recipeItemId(), 1L, market);
			if ((cost != null) && (cost.fromStock() > 0L))
			{
				mats.put(recipe.recipeItemId(), cost.fromStock());
			}
		}
		_requests.open(id, sender.getName(), sender.getLevel(), recipe.productId(), mats, now, ShotCrafting.MERCHANT.equalsIgnoreCase(merchant.getName()) ? 0L : merchant.getId());
		_gearOrders.wish(id, PLAYER_PRIORITY, recipe.productId(), sender.getAdena(), now, pieces); // a player's own request goes ahead of the hunters' queue
		final boolean busy = (_gearOrders.crafting(merchant.getId()) != null) || (merchant.getActivity() != null && merchant.getActivity().startsWith("gear_"));
		final ItemTemplate product = ItemData.getInstance().getTemplate(recipe.productId());
		return (stack ? ("I can make " + pieces + " " + ((product == null) ? "of them" : product.getName()) + ((pieces != wanted) && (wanted > 0L) ? (" (" + crafts + " craft" + ((crafts > 1) ? "s" : "") + ", each makes " + perCraft + ")") : "") + " for about " + quote.price() + " adena in all. ") : ("I can make that for about " + quote.price() + " adena. ")) + "I've set the materials aside for you. "
			+ (busy ? "I'm busy with another job right now; I'll message you when I'm done with it and start yours. " : "I'll start as soon as I'm next free and whisper you. ")
			+ "When it's ready, come to me and whisper 'trade'. Keep the adena on you: I check that you can pay when I start and again when you trade. If you haven't paid within " + (PlayerRequests.HOLD_MS / 60_000L) + " minutes of it being ready, I cancel the order (any advance goes back to you) and keep the materials. Whisper 'cancel' to drop it before I start.";
	}

	String playerTrade(Player sender, ColdBot bot)
	{
		final long id = sender.getObjectId();
		final GearOrders.Order order = _gearOrders.of(id);
		if ((order == null) || (order.state() != GearOrders.State.READY) || (_requests.spent(id) == null) || !isPlayersCrafter(id, bot))
		{
			return "Nothing of yours is ready.";
		}
		final ColdLife.Context life = _host.handoff().life();
		final ZoneCatalog.Town town = (life == null) ? null : life.catalog().town(order.town());
		if (town == null)
		{
			return "Come to " + order.town() + " first, then whisper 'trade'.";
		}
		// Within 3000 units of her while she is in the town (her live character if she has one), else of the town's arrival point.
		ZoneCatalog.Point meet = town.arrival();
		if (order.town().equals(bot.getTown()))
		{
			final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
			meet = (live != null) ? new ZoneCatalog.Point(live.getX(), live.getY(), live.getZ()) : new ZoneCatalog.Point(bot.getX(), bot.getY(), bot.getZ());
		}
		if (meet.distance(new ZoneCatalog.Point(sender.getX(), sender.getY(), sender.getZ())) > TRADE_RANGE)
		{
			return "Come to " + order.town() + " first (within " + (int) TRADE_RANGE + " of me), then whisper 'trade'.";
		}
		if (sender.getAdena() < order.due())
		{
			return "You need " + order.due() + " adena for it.";
		}
		if (!chargeBot(id, order.due()))
		{
			return "I couldn't take the adena. Try again.";
		}
		if (!completeTrade(id, order.town(), order.productId(), order.due()))
		{
			_host.payOwner(id, order.due(), EconomyLedger.Flow.REFUNDS, order.town());
			return "I couldn't find your piece. Try again in a moment.";
		}
		sender.addItem(ItemProcessType.REWARD, order.productId(), order.pieces(), null, true);
		return "Pleasure doing business. Take care of it.";
	}

	void cancelForReset(Set<Long> resetBotIds)
	{
		// A player's request is an order in the same book, and its materials or finished piece sit in the stock wiped below,
		// so the requests are cancelled too: an advance the player paid comes back, and the player is told. The advance is
		// paid when the crafter starts crafting, and that is also when the request leaves the open requests, so every player
		// order is read from the order book in any state (wish, crafting or ready), plus the open requests that have no
		// order yet. The orders of the deleted hunters need nothing: their bots are gone.
		final Set<Long> players = new LinkedHashSet<>();
		for (GearOrders.Order order : _gearOrders.all())
		{
			if (!resetBotIds.contains(order.botId()))
			{
				players.add(order.botId());
			}
		}
		for (PlayerRequests.Request request : _requests.all())
		{
			players.add(request.playerId());
		}
		for (long playerId : players)
		{
			final GearOrders.Order order = _gearOrders.of(playerId);
			final long advance = (order == null) ? 0L : order.advance();
			if (advance > 0L)
			{
				// Owed first and paid once everything is saved (below, or at the next login): a stop in the middle of the wipe
				// then never pays an advance twice, and the owed amount is saved with the cancelled requests (cancelAll keeps it).
				_requests.owe(playerId, advance);
			}
			_requests.settle(playerId);
			_host.tell(playerId, "The world was reset, so I've cancelled your craft " + ((order != null) && (order.state() != GearOrders.State.WISH) ? "order" : "request") + ((advance > 0L) ? " and your advance comes back to you." : ".") + " You can ask me again now.");
		}
		_requests.cancelAll();
	}
}
