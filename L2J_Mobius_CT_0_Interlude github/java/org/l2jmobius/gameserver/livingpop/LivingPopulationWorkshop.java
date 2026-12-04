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
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.ItemTemplate;

/** Per-context merchant view; captured tuning and live world reads retain their original timing. */
final class LivingPopulationWorkshop implements ColdLife.Workshop
{
	interface Host
	{
		List<ColdBot> bots();
		TownStock townStock();
		LivingPopulationManager.MerchantConfig merchant();
		HotColdHandoff handoff();
		boolean crystalFallback();
		ShotDemand shotDemand();
		WantedList wanted();
		GearCatalog gear();
		GearOrders gearOrders();
		Map<Long, long[]> blocked();
		PlayerRequests requests();
		ColdLife.Storage storage();
		int shotOf(ColdBot bot, int tierStep);
		long shotFloor(int itemId);
		List<String> stallTowns(int itemId);
		long stallPrice(int itemId);
		Crafters.Trade tradeOf(ColdBot bot);
		ColdBot botById(long id);
		void syncShopkeepers();
		void payOwner(long id, long adena, EconomyLedger.Flow flow, String town);
		GearCrafting.Market snapshotMarket(double share);
		GearCrafting.Market snapshotMarket(double share, long forPlayer);

		/** @return as {@link #snapshotMarket(double, long)}, with what is held for that crafter alone counted too (FPC-592) */
		GearCrafting.Market snapshotMarket(double share, long forPlayer, long crafter);
		List<GearCrafting.Recipe> gearRecipeList();
		GearCrafting.Recipe gearRecipeOf(int productId);
		/** @return the recipe of the gear, materials or shots a player can order from a gear crafter (FPC-659), or null */
		GearCrafting.Recipe craftRecipeOf(int productId);
		boolean anyCrafterCan(GearCrafting.Recipe recipe, long wisher, GearCrafting.Market market);
		void postWants(GearCrafting.Recipe recipe, long wisher, GearCrafting.Market market, long now);
		boolean isBotId(long id);
		boolean chargeBot(long id, long adena);
		Map<Integer, Long> toLongs(Map<Integer, Integer> ingredients);
		void tell(long playerId, String text);
		/** Whispers a real player as this crafter (nothing when it is a bot or offline). */
		void tellAs(long playerId, String crafter, String text);
		boolean completeTrade(long botId, String town, int productId, long paid);
	}
	private final Host _host;

	private final LivingPopulationManager.MerchantConfig _config;
	private final int _tierStep;

	LivingPopulationWorkshop(Host host, LivingPopulationManager.MerchantConfig config, int tierStep)
	{
		_host = host;
		_config = config;
		_tierStep = tierStep;
	}

	@Override
	public int shotFor(ColdBot bot)
	{
		return _host.shotOf(bot, _tierStep);
	}

	@Override
	public long shotPrice(String town, int shotItemId)
	{
		return _host.shotFloor(shotItemId);
	}

	@Override
	public List<String> stallTowns(int shotItemId)
	{
		return _host.stallTowns(shotItemId);
	}

	@Override
	public long stallPrice(int shotItemId)
	{
		return _host.stallPrice(shotItemId);
	}

	@Override
	public boolean suppliesShot(int shotItemId)
	{
		final ShotCrafting.Recipe recipe = ShotCrafting.byShot(shotItemId);
		if (recipe == null)
		{
			return false;
		}
		if (_host.townStock().count(recipe.saleTown(), shotItemId) > 0L)
		{
			return true;
		}
		for (ColdBot crafter : _host.bots())
		{
			final Crafters.Trade trade = _host.tradeOf(crafter);
			if ((trade != null) && trade.shots() && ((crafter.getRecipes() & ShotCrafting.bit(recipe)) != 0))
			{
				return true; // a crafter that knows the recipe supplies it
			}
		}
		return false;
	}

	@Override
	public Crafters.Trade trade(ColdBot bot)
	{
		return _host.tradeOf(bot);
	}

	@Override
	public long inFlight(int shotItemId, long exceptBot)
	{
		long count = 0L;
		for (ColdBot crafter : _host.bots())
		{
			if ((crafter.getId() != exceptBot) && (crafter.getCarryItem() == shotItemId) && (crafter.getCarryCount() > 0L))
			{
				count += crafter.getCarryCount();
			}
		}
		return count;
	}

	@Override
	public String crafterName(long crafterId)
	{
		final ColdBot crafter = _host.botById(crafterId);
		return (crafter == null) ? ShotCrafting.MERCHANT : crafter.getName();
	}

	@Override
	public long buyBack(int shotItemId, long count)
	{
		final ShotCrafting.Recipe recipe = ShotCrafting.byShot(shotItemId);
		ColdBot merchant = null;
		for (ColdBot present : _host.bots())
		{
			if (ShotCrafting.MERCHANT.equalsIgnoreCase(present.getName()))
			{
				merchant = present;
				break;
			}
		}
		final LivingPopulationManager.MerchantConfig config = _host.merchant();
		if ((recipe == null) || (merchant == null) || (config == null) || (count <= 0L))
		{
			return -1L;
		}
		// She buys back at her plain production price, without the shortage markup, and only what she can pay in full:
		// otherwise the hunter sells to a vendor, so no adena comes from nowhere.
		final long total = count * ShotCrafting.floorPrice(recipe, config.prices());
		final long hot = _host.handoff().hotAdena(merchant.getId());
		if (hot >= 0L)
		{
			if ((hot < total) || !_host.handoff().chargeHot(merchant.getId(), total))
			{
				return -1L;
			}
		}
		else
		{
			synchronized (merchant)
			{
				if (merchant.getAdena() < total)
				{
					return -1L;
				}
				merchant.setAdena(merchant.getAdena() - total);
			}
		}
		EconomyLedger.get().money(EconomyLedger.Flow.BOT_TRADE_OUT, merchant, recipe.saleTown(), total);
		EconomyLedger.get().move(EconomyLedger.Move.BOUGHT_BACK, recipe.saleTown(), shotItemId, count, total);
		_host.townStock().add(recipe.saleTown(), merchant.getId(), shotItemId, count); // onto the shelf, owned by Sateya, whose sales pay her
		_host.syncShopkeepers();
		return total;
	}

	@Override
	public boolean buyShots(String town, int shotItemId, long count, long unitPrice)
	{
		final List<TownStock.Listing> taken = _host.townStock().take(town, shotItemId, count);
		if (taken == null)
		{
			return false;
		}
		final List<Long> shares = TownStock.shares(taken, count * unitPrice);
		for (int i = 0; i < taken.size(); i++)
		{
			_host.payOwner(taken.get(i).owner(), shares.get(i), EconomyLedger.Flow.BOT_TRADE_IN, town);
		}
		EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, town, shotItemId, count, count * unitPrice);
		return true;
	}

	@Override
	public ShotCrafting.Prices prices()
	{
		return _config.prices();
	}

	@Override
	public boolean crystalFallback()
	{
		return _host.crystalFallback();
	}

	@Override
	public Map<Integer, Double> wanted()
	{
		final long now = LivingClock.now();
		final Map<Integer, Double> wanted = new HashMap<>();
		for (ShotCrafting.Recipe recipe : ShotCrafting.RECIPES)
		{
			wanted.put(recipe.shotItemId(), _host.shotDemand().perHour(recipe.saleTown(), recipe.shotItemId(), _config.demandHours(), now).wanted());
		}
		return wanted;
	}

	@Override
	public long onSale(String town, int shotItemId)
	{
		return _host.townStock().count(town, shotItemId);
	}

	@Override
	public String recipeTown(int recipeItemId, String preferred)
	{
		if (_host.townStock().count(preferred, recipeItemId) > 0)
		{
			return preferred;
		}
		for (Map.Entry<String, Map<Integer, Long>> town : _host.townStock().totals().entrySet())
		{
			if (town.getValue().getOrDefault(recipeItemId, 0L) > 0)
			{
				return town.getKey();
			}
		}
		return null;
	}

	@Override
	public boolean wantRecipe(ColdBot crafter, String town, int recipeItemId, long now)
	{
		// Its product is the recipe itself: one want for each recipe, whichever shot crafter posts it first.
		final boolean fresh = _host.wanted().entries().stream().noneMatch(e -> (e.productId() == recipeItemId) && (e.itemId() == recipeItemId));
		if ((_host.wanted().want(town, recipeItemId, recipeItemId, crafter.getId(), 1L, now) == null) || !fresh)
		{
			return false;
		}
		final ItemTemplate item = ItemData.getInstance().getTemplate(recipeItemId);
		crafter.getDecisions().add(now, null, "Posted a want in " + town + " for 1 " + ((item == null) ? ("item " + recipeItemId) : item.getName()) + ": no town's traders have it, and it needs it to craft the shots hunters want");
		return true;
	}

	@Override
	public long recipePrice(int recipeItemId)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(recipeItemId);
		return (item == null) ? Long.MAX_VALUE : Math.max(1L, item.getReferencePrice());
	}

	@Override
	public boolean buyRecipe(String town, int recipeItemId, long price)
	{
		final List<TownStock.Listing> taken = _host.townStock().take(town, recipeItemId, 1);
		if (taken == null)
		{
			return false;
		}
		final List<Long> shares = TownStock.shares(taken, price);
		for (int i = 0; i < taken.size(); i++)
		{
			_host.payOwner(taken.get(i).owner(), shares.get(i), EconomyLedger.Flow.BOT_TRADE_IN, town);
		}
		EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, town, recipeItemId, 1L, price);
		return true;
	}

	@Override
	public void list(String town, long owner, int shotItemId, long count)
	{
		_host.townStock().add(town, owner, shotItemId, count);
		EconomyLedger.get().move(EconomyLedger.Move.CRAFTED, town, shotItemId, count, 0L);
		_host.syncShopkeepers();
	}

	@Override
	public long craftMs()
	{
		return _config.craftMs();
	}

	@Override
	public double hoursOfStock()
	{
		return _config.hoursOfStock();
	}

	@Override
	public long maxCrafts()
	{
		return _config.maxCrafts();
	}

	@Override
	public GearCrafting.Params gearParams()
	{
		return (_host.gear() == null) ? null : _config.gear();
	}

	@Override
	public GearCrafting.Market gearMarket(double share)
	{
		return (gearParams() == null) ? null : _host.snapshotMarket(share);
	}

	@Override
	public GearCrafting.Market gearMarket(double share, long forBot)
	{
		return (gearParams() == null) ? null : _host.snapshotMarket(share, forBot);
	}

	@Override
	public GearCrafting.Market gearMarket(double share, long forBot, long crafter)
	{
		return (gearParams() == null) ? null : _host.snapshotMarket(share, forBot, crafter);
	}

	@Override
	public List<GearCrafting.Recipe> gearRecipes()
	{
		return (gearParams() == null) ? List.of() : _host.gearRecipeList();
	}

	@Override
	public void tellPlayer(long playerId, String crafter, String text)
	{
		if (!_host.isBotId(playerId))
		{
			_host.tellAs(playerId, crafter, text);
		}
	}

	@Override
	public GearCrafting.Recipe orderRecipe(int productId)
	{
		return (gearParams() == null) ? null : _host.craftRecipeOf(productId);
	}

	@Override
	public void gearWish(long botId, int botLevel, int productId, long budget, long now)
	{
		final GearCrafting.Recipe recipe = (gearParams() == null) ? null : _host.gearRecipeOf(productId);
		// Only what a gear crafter (not the wisher itself) can craft now is asked for: a wish nobody can fill is no demand.
		final GearCrafting.Market market = (recipe == null) ? null : _host.snapshotMarket(GearCrafting.STOCK_SHARE);
		if ((recipe != null) && _host.anyCrafterCan(recipe, botId, market))
		{
			_host.gearOrders().wish(botId, botLevel, productId, budget, now);
			_host.blocked().remove(botId);
			_host.wanted().withdraw(productId); // nothing is lacking for it any more
		}
		else
		{
			_host.gearOrders().clearWish(botId);
			if (recipe != null)
			{
				_host.postWants(recipe, botId, market, now); // lacking materials or the recipe: a crafter asks the hunters for them
			}
			// Held up only by stock a player's request has set aside? Remembered, so the player can be asked.
			if ((recipe != null) && _host.anyCrafterCan(recipe, botId, _host.snapshotMarket(GearCrafting.STOCK_SHARE, PlayerRequests.ALL_FREE)))
			{
				_host.blocked().put(botId, new long[]
				{
					productId,
					now
				});
			}
		}
	}

	@Override
	public boolean gearPlayerBusy()
	{
		// A request holds the hunters back only while its player is online and for its first hour: an absent or slow
		// player cannot stall everyone's gear, and once the hunters wish again the player can be asked to go ahead.
		final long now = LivingClock.now();
		for (PlayerRequests.Request request : _host.requests().all())
		{
			if (((now - request.since()) < 60 * 60_000L) && (World.getInstance().getPlayer((int) request.playerId()) != null))
			{
				return true;
			}
		}
		for (GearOrders.Order order : _host.gearOrders().orders(GearOrders.State.CRAFTING))
		{
			if (!_host.isBotId(order.botId()))
			{
				return true;
			}
		}
		for (GearOrders.Order order : _host.gearOrders().orders(GearOrders.State.READY))
		{
			if (!_host.isBotId(order.botId()))
			{
				return true;
			}
		}
		return false;
	}

	@Override
	public long gearPlayerCrafter(long playerId)
	{
		final PlayerRequests.Request request = _host.requests().of(playerId);
		return (request == null) ? 0L : request.crafter();
	}

	@Override
	public ColdBot gearBot(long botId)
	{
		for (ColdBot bot : _host.bots())
		{
			if (bot.getId() == botId)
			{
				return bot;
			}
		}
		return null;
	}

	@Override
	public long gearFunds(long botId)
	{
		final long hot = _host.handoff().hotAdena(botId);
		if (hot >= 0L)
		{
			return hot;
		}
		final ColdBot bot = gearBot(botId);
		if (bot != null)
		{
			return bot.getAdena();
		}
		final Player player = World.getInstance().getPlayer((int) botId); // a real player asking for a piece
		return ((player == null) || (_host.requests().of(botId) == null)) ? -1L : player.getAdena();
	}

	@Override
	public void gearClear(long botId)
	{
		_host.gearOrders().clearWish(botId);
	}

	@Override
	public GearOrders.Order gearOrder(long botId)
	{
		return _host.gearOrders().of(botId);
	}

	@Override
	public List<GearOrders.Order> gearWishes()
	{
		return _host.gearOrders().wishes();
	}

	@Override
	public GearOrders.Order gearCrafting(long crafter)
	{
		return _host.gearOrders().crafting(crafter);
	}

	@Override
	public ColdLife.GearAccepted gearAccept(ColdBot crafter, GearOrders.Order wish, GearCrafting.Quote quote, long advance, long craftMs, long now)
	{
		final GearCrafting.Recipe recipe = quote.recipe();
		// The hunter pays its advance first; if it cannot, nothing happens.
		if ((advance > 0L) && !_host.chargeBot(wish.botId(), advance))
		{
			return null;
		}
		final List<String> towns = new ArrayList<>();
		final GearCrafting.Market market = _host.snapshotMarket(quote.share(), wish.botId(), crafter.getId()); // the same look the quote had: a player's own set-aside stock counts as free
		final Map<Integer, Long> needs = new HashMap<>();
		recipe.ingredients().forEach((item, count) -> needs.merge(item, (long) count, Long::sum));
		if (quote.recipeCost() > 0L)
		{
			needs.merge(recipe.recipeItemId(), 1L, Long::sum);
		}
		// Living clans (Phase 3): for a clanmate's order the clan warehouse's materials go in first, and the hunter pays that much less.
		final int clanId = LivingClans.sharedClan(crafter.getId(), wish.botId());
		final Map<Integer, Long> fromClan = new HashMap<>();
		long clanSaved = 0L;
		for (Map.Entry<Integer, Long> need : (clanId == 0) ? Map.<Integer, Long>of().entrySet() : needs.entrySet())
		{
			final GearCrafting.Cost whole = GearCrafting.cost(need.getKey(), need.getValue(), market);
			final long took = (whole == null) ? 0L : LivingClans.takeMaterials(clanId, need.getKey(), need.getValue());
			final GearCrafting.Cost rest = (took <= 0L) ? null : GearCrafting.cost(need.getKey(), need.getValue() - took, market);
			if (took > 0L)
			{
				fromClan.put(need.getKey(), took);
				clanSaved += (rest == null) ? 0L : Math.max(0L, whole.adena() - rest.adena());
				need.setValue(need.getValue() - took);
			}
		}
		// The crystals it made by crystallizing go in first: taken out of its bag now, put back if the order falls through. For a
		// clanmate it puts in any material of its own.
		final Map<Integer, Long> ownCrystals = new HashMap<>();
		long saved = 0L;
		if (_host.storage() != null)
		{
			final Map<Integer, Long> bag = crafter.getItems().held();
			for (Map.Entry<Integer, Long> need : needs.entrySet())
			{
				final long own = ((Crystallizer.crystalGrade(need.getKey()) > 0) || (clanId != 0)) ? Math.min(need.getValue(), bag.getOrDefault(need.getKey(), 0L)) : 0L;
				final GearCrafting.Cost whole = (own > 0L) ? GearCrafting.cost(need.getKey(), need.getValue(), market) : null;
				final GearCrafting.Cost rest = (whole == null) ? null : GearCrafting.cost(need.getKey(), need.getValue() - own, market);
				if ((rest != null) && crafter.getItems().remove(need.getKey(), own))
				{
					ownCrystals.put(need.getKey(), own);
					saved += Math.max(0L, whole.adena() - rest.adena());
					need.setValue(need.getValue() - own);
				}
			}
		}
		final List<TownStock.Listing> receipts = new ArrayList<>();
		for (Map.Entry<Integer, Long> need : needs.entrySet())
		{
			if (need.getValue() <= 0L)
			{
				continue; // all of it from its own crystals
			}
			final GearCrafting.Cost cost = GearCrafting.cost(need.getKey(), need.getValue(), market);
			boolean ok = cost != null;
			long left = ok ? cost.fromStock() : 0L;
			// What its own buy orders brought it goes in first (held for it alone, FPC-588); it pays itself for it as before.
			for (Map.Entry<String, Map<Integer, Long>> town : ok ? _host.townStock().totals().entrySet() : Map.<String, Map<Integer, Long>>of().entrySet())
			{
				final long mine = Math.min(left, _host.townStock().count(town.getKey(), TownStock.held(crafter.getId()), need.getKey()));
				final List<TownStock.Listing> taken = (mine < 1L) ? null : _host.townStock().take(town.getKey(), TownStock.held(crafter.getId()), need.getKey(), mine);
				if (taken != null)
				{
					receipts.addAll(taken);
					left -= mine;
					if (!towns.contains(town.getKey()))
					{
						towns.add(town.getKey());
					}
				}
			}
			for (Map.Entry<String, Map<Integer, Long>> town : ok ? _host.townStock().forSale().entrySet() : Map.<String, Map<Integer, Long>>of().entrySet())
			{
				final long here = Math.min(left, town.getValue().getOrDefault(need.getKey(), 0L));
				if (here < 1L)
				{
					continue;
				}
				final List<TownStock.Listing> taken = _host.townStock().take(town.getKey(), need.getKey(), here);
				if (taken != null)
				{
					receipts.addAll(taken);
					left -= here;
					if (!towns.contains(town.getKey()))
					{
						towns.add(town.getKey());
					}
				}
			}
			ok &= (left <= 0L) || (market.vendorPrice(need.getKey()) > 0L);
			if (!ok)
			{
				_host.townStock().restore(receipts); // the stock moved since she planned: nothing is bought
				ownCrystals.forEach((item, count) -> crafter.getItems().takeIn(item, count));
				fromClan.forEach((item, count) -> LivingClans.returnMaterials(clanId, item, count));
				if (advance > 0L)
				{
					_host.payOwner(wish.botId(), advance, EconomyLedger.Flow.REFUNDS, null);
				}
				return null;
			}
		}
		if (towns.isEmpty())
		{
			towns.add(GearCrafting.C_TOWN); // everything came from the vendors: one stop at the shops in Giran
		}
		final long price = (clanId == 0) ? quote.price() : Math.max(Math.max(1L, advance), quote.price() - clanSaved - saved); // a clanmate pays only what the craft cost the crafter
		if (_host.gearOrders().accept(wish.botId(), crafter.getId(), price, advance, craftMs, towns.get(towns.size() - 1), now) == null)
		{
			_host.townStock().restore(receipts); // the wish was dropped meanwhile (cancelled): nothing is bought
			ownCrystals.forEach((item, count) -> crafter.getItems().takeIn(item, count));
			fromClan.forEach((item, count) -> LivingClans.returnMaterials(clanId, item, count));
			if (advance > 0L)
			{
				_host.payOwner(wish.botId(), advance, EconomyLedger.Flow.REFUNDS, null);
			}
			return null;
		}
		// Everything is in hand: the owners of what came out of the stock are paid their share of the reference price.
		for (TownStock.Listing taken : receipts)
		{
			final long paid = taken.count() * GearCrafting.stockPrice(market.referencePrice(taken.itemId()), quote.share());
			_host.payOwner(taken.owner(), paid, EconomyLedger.Flow.BOT_TRADE_IN, taken.town());
			EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, taken.town(), taken.itemId(), taken.count(), paid);
		}
		ownCrystals.forEach((item, count) -> EconomyLedger.get().move(EconomyLedger.Move.CRYSTALS_USED, towns.get(towns.size() - 1), item, count, 0L));
		// What she laid out stays on record until the order is paid: if nobody pays, she keeps the materials.
		_host.requests().spend(wish.botId(), quote.outlay(), _host.toLongs(recipe.ingredients()));
		if (_host.requests().remove(wish.botId()) != null)
		{
			_host.tell(wish.botId(), "I'm done with my last job. I have the materials and I'm starting on yours now: it takes about " + Math.max(1L, craftMs / 60_000L) + " minutes. I'll whisper you when it's ready.");
		}
		if (!fromClan.isEmpty())
		{
			LivingClans.logClan(clanId, crafter.getName() + " took " + fromClan.values().stream().mapToLong(Long::longValue).sum() + " materials from the clan warehouse for item " + recipe.productId() + " (" + DecisionLog.num(clanSaved) + " adena off for a clanmate)");
		}
		return new ColdLife.GearAccepted(towns, saved + clanSaved);
	}

	@Override
	public void gearReady(long botId, String town, long now)
	{
		final GearOrders.Order order = _host.gearOrders().ready(botId, town, now);
		if ((order != null) && (order.crafter() != 0L))
		{
			final GearCrafting.Recipe recipe = _host.craftRecipeOf(order.productId());
			// The piece is parked in the town's stock under its crafter's name; extra pieces of a craft stay for later orders. A player's
			// stack of materials or shots is all of what its crafts made (FPC-659).
			final long made = Math.max(order.pieces(), (recipe == null) ? 1L : recipe.perCraft());
			if ((recipe == null) || (_host.gearRecipeOf(order.productId()) != null))
			{
				_host.townStock().add(town, order.crafter(), order.productId(), made);
			} // a player's materials or shots stay with the crafter until the trade, where no other craft can use them up (LivingPopulationOrders.completeTrade)
			EconomyLedger.get().move(EconomyLedger.Move.CRAFTED, town, order.productId(), made, 0L);
			if (!_host.isBotId(botId))
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(order.productId());
				_host.tell(botId, "Your " + ((order.pieces() > 1) ? (order.pieces() + " ") : "") + ((item == null) ? "piece" : item.getName()) + " is ready in " + town + ". Come to me there within " + (PlayerRequests.HOLD_MS / 60_000L) + " minutes, whisper me 'trade', and bring " + order.due() + " adena.");
			}
		}
	}

	@Override
	public List<LivingGear.Offer> gearOffers(long botId, String town, LivingGear.Items items)
	{
		final GearOrders.Order order = _host.gearOrders().of(botId);
		if ((order == null) || (order.state() != GearOrders.State.READY) || !town.equals(order.town()) || (_host.townStock().count(town, order.crafter(), order.productId()) < 1L))
		{
			return List.of();
		}
		final LivingGear.Piece piece = items.piece(order.productId());
		return (piece == null) ? List.of() : List.of(new LivingGear.Offer(piece, Math.max(1L, order.due()), true));
	}

	@Override
	public boolean gearTrade(long botId, String town, int productId, long paid)
	{
		return _host.completeTrade(botId, town, productId, paid);
	}

	@Override
	public long isleMinCrafts()
	{
		return _config.isleMinCrafts();
	}

}
