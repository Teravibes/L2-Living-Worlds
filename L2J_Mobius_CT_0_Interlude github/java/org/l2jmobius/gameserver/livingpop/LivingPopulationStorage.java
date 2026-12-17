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

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.data.xml.SkillTreeData;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
import org.l2jmobius.gameserver.model.item.type.CrystalType;
import org.l2jmobius.gameserver.model.item.type.EtcItemType;
import org.l2jmobius.gameserver.model.skill.holders.SkillLearn;

/** Native storage adapter; mutable world values are read through a live port. */
final class LivingPopulationStorage implements ColdLife.Storage
{
	private final Host _host;
	private static final Logger LOGGER = Logger.getLogger(LivingPopulationManager.class.getName());
	interface Host
	{
		boolean townStockShops();
		TownStock townStock();
		WantedList wanted();
		LivingPopulationManager.TraderConfig traders();

		/** @return the reference price under which an item nobody wants goes to the NPC vendor, not the town's stalls (TraderMinItemPrice) */
		default long traderMinItemPrice()
		{
			return 0L;
		}
		PlayerRequests requests();
		GearCatalog gear();
		HotColdHandoff handoff();
		int shopPriceMin();
		int shopPriceMax();
		long crystalKeep();
		TravelConfig travelConfig();
		boolean stockSaving();
		/** @return whether hunters keep their loot as their own listings in town stock instead of selling it to the trader (FPC-537) */
		boolean huntersOwnLoot();
		/** @return the bots' buy orders, or null while they are off (FPC-539) */
		BuyOrders buyOrders();
		/** @return the buy order book, on or off (what filled orders brought is picked up either way) */
		BuyOrders orderBook();
		/** @return whether gear from bots first is on (FPC-540) */
		boolean gearFromBots();
		/** @return how long a gear wish order stays up (FPC-540) */
		long gearOrderMs();
		/** @return what a buy order pays for one of an item (BuyOrderPricePercent of its reference price), 0 when it has none */
		long orderPrice(int itemId);
		/** @return the price the market asks for one of an item that costs {@code base} without it (FPC-538) */
		long marketPrice(int itemId, long base);
		long traderCap(String town, int itemId, boolean stackable);
		boolean isFish(int itemId);
		void syncShopkeepers();
		Set<Integer> crystalProtected();
		DropYield.Yield zoneYield(String zone, int level, boolean spoiler);
		Map<Integer, Double> zoneItems(String zone, int level, boolean spoiler);
		void payOwner(long id, long adena, EconomyLedger.Flow flow, String town);
		ColdBot botById(long id);
	}

	// Adena, soulshots or spiritshots, potions, Scrolls of Escape and arrows each take a bag slot of a live bot.
	private static final int SUPPLY_SLOTS = 5;
	private static final int ESCAPE_ID = 736;
	private static volatile double[] _conBonus; // CON value to weight limit bonus, from data/stats/statBonus.xml

	private final int _futureGearLevels;
	private final int _loadPercent;
	private final double _townAt;
	private final BotItems.Catalog _catalog = new BotItems.Catalog()
	{
		@Override
		public long vendorPrice(int itemId)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			return ((item == null) || !item.isSellable() || item.isQuestItem()) ? 0L : Math.max(0L, item.getReferencePrice() / 2L);
		}

		@Override
		public boolean stackable(int itemId)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			return (item != null) && item.isStackable();
		}

		@Override
		public long weight(int itemId)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			return (item == null) ? 0L : Math.max(0, item.getWeight());
		}
	};

	LivingPopulationStorage(Host host, int futureGearLevels, int loadPercent, double townAt)
	{
		_host = host;
		_futureGearLevels = futureGearLevels;
		_loadPercent = loadPercent;
		_townAt = townAt;
	}

	@Override
	public long loadLimit(ColdBot bot)
	{
		final PlayerTemplate template = PlayerTemplateData.getInstance().getTemplate(bot.getClassId());
		final double[] bonus = conBonus();
		if ((template == null) || (bonus == null))
		{
			return Long.MAX_VALUE; // no weight data: slots alone
		}
		final int con = Math.max(0, Math.min(bonus.length - 1, template.getBaseCON()));
		final long maxLoad = (long) Math.floor(bonus[con] * 69000 * PlayerConfig.ALT_WEIGHT_LIMIT);
		long fixed = 0;
		for (int itemId : ColdLife.gearOf(bot).values())
		{
			fixed += _catalog.weight(itemId);
		}
		for (int potion : LivingSupplies.POTION_IDS)
		{
			fixed += bot.getPotionCount(potion) * _catalog.weight(potion);
		}
		fixed += bot.getArrows() * _catalog.weight(bot.getArrowItem());
		fixed += bot.getEscapes() * _catalog.weight(ESCAPE_ID);
		if (bot.getShotItem() > 0)
		{
			fixed += bot.getSoulshots() * _catalog.weight(bot.getShotItem());
		}
		return Math.max(0L, ((maxLoad * _loadPercent) / 100L) - fixed);
	}

	@Override
	public double townAt()
	{
		return _townAt;
	}

	/** @return the game's CON bonus table (index = CON), read once from the same file the server uses, or null */
	private static double[] conBonus()
	{
		double[] bonus = _conBonus;
		if (bonus != null)
		{
			return (bonus.length == 0) ? null : bonus;
		}
		bonus = new double[0];
		try
		{
			final java.io.File file = new java.io.File(org.l2jmobius.gameserver.config.ServerConfig.DATAPACK_ROOT, "data/stats/statBonus.xml");
			final javax.xml.parsers.DocumentBuilderFactory factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
			factory.setIgnoringComments(true);
			final org.w3c.dom.NodeList stats = factory.newDocumentBuilder().parse(file).getElementsByTagName("CON");
			final Map<Integer, Double> values = new HashMap<>();
			int max = -1;
			for (int i = 0; i < stats.getLength(); i++)
			{
				for (org.w3c.dom.Node node = stats.item(i).getFirstChild(); node != null; node = node.getNextSibling())
				{
					if ("stat".equalsIgnoreCase(node.getNodeName()))
					{
						final int value = Integer.parseInt(node.getAttributes().getNamedItem("value").getNodeValue());
						values.put(value, Double.parseDouble(node.getAttributes().getNamedItem("bonus").getNodeValue()));
						max = Math.max(max, value);
					}
				}
			}
			if (max >= 0)
			{
				bonus = new double[max + 1];
				for (Map.Entry<Integer, Double> entry : values.entrySet())
				{
					bonus[entry.getKey()] = entry.getValue();
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the CON bonus table, bots count bag slots only: " + e.getMessage(), e);
		}
		_conBonus = bonus;
		return (bonus.length == 0) ? null : bonus;
	}

	@Override
	public BotItems.Catalog catalog()
	{
		return _catalog;
	}

	@Override
	public int carryLimit(ColdBot bot)
	{
		final int slots = dwarf(bot) ? PlayerConfig.INVENTORY_MAXIMUM_DWARF : PlayerConfig.INVENTORY_MAXIMUM_NO_DWARF;
		int kinds = 0; // each kind of potion it carries takes a slot of its own
		for (int potion : LivingSupplies.POTION_IDS)
		{
			kinds += (bot.getPotionCount(potion) > 0) ? 1 : 0;
		}
		final int guild = FishRewards.slots(SkillPlanner.decode(bot.getSkills()), FishRewards.INVENTORY_SKILL); // Expand Inventory from the Fishing Guild
		return Math.max(0, slots + guild - ColdLife.gearOf(bot).size() - SUPPLY_SLOTS - Math.max(0, kinds - 1));
	}

	private volatile FishRewards.Data _fishRewards;

	@Override
	public FishRewards.Data fishRewards()
	{
		FishRewards.Data data = _fishRewards;
		if (data == null)
		{
			try
			{
				final java.io.File root = new java.io.File(org.l2jmobius.gameserver.config.ServerConfig.DATAPACK_ROOT, "data");
				final Map<Integer, List<FishRewards.Group>> opens = new HashMap<>();
				for (String file : new String[]
				{
					"02100-02199.xml",
					"02200-02299.xml"
				})
				{
					try (java.io.InputStream in = new java.io.FileInputStream(new java.io.File(root, "stats/skills/" + file)))
					{
						opens.putAll(FishRewards.parseOpens(in));
					}
				}
				final Map<Integer, Long> proofs;
				try (java.io.InputStream in = new java.io.FileInputStream(new java.io.File(root, "multisell/009.xml")))
				{
					proofs = FishRewards.parseExchange(in);
				}
				final Map<Integer, List<FishRewards.Step>> steps = new HashMap<>();
				for (org.l2jmobius.gameserver.model.skill.holders.SkillLearn learn : org.l2jmobius.gameserver.data.xml.SkillTreeData.getInstance().getFishingSkillTree().values())
				{
					if ((learn.getSkillId() == FishRewards.INVENTORY_SKILL) || (learn.getSkillId() == FishRewards.STORAGE_SKILL))
					{
						for (org.l2jmobius.gameserver.model.item.holders.ItemHolder cost : learn.getRequiredItems())
						{
							if (cost.getId() == FishRewards.PROOF)
							{
								steps.computeIfAbsent(learn.getSkillId(), k -> new ArrayList<>()).add(new FishRewards.Step(learn.getSkillId(), learn.getSkillLevel(), learn.getGetLevel(), cost.getCount()));
							}
						}
					}
				}
				steps.values().forEach(list -> list.sort(java.util.Comparator.comparingInt(FishRewards.Step::level)));
				data = new FishRewards.Data(Map.copyOf(opens), Map.copyOf(proofs), Map.copyOf(steps));
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not read what fishing gives, bots sell their catch: " + e.getMessage(), e);
				data = new FishRewards.Data(Map.of(), Map.of(), Map.of()); // shortcut: a failed read caches empty data until restart, upgrade to a retry if the files can change live
			}
			_fishRewards = data;
		}
		return data;
	}

	@Override
	public int warehouseLimit(ColdBot bot)
	{
		return Math.max(0, (dwarf(bot) ? PlayerConfig.WAREHOUSE_SLOTS_DWARF : PlayerConfig.WAREHOUSE_SLOTS_NO_DWARF) + FishRewards.slots(SkillPlanner.decode(bot.getSkills()), FishRewards.STORAGE_SKILL)); // Expand Storage from the Fishing Guild
	}

	@Override
	public String name(int itemId)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		return (item == null) ? null : item.getName();
	}

	@Override
	public int futureGearLevels()
	{
		return _futureGearLevels;
	}

	/**
	 * The town trader, while town stock reaches the shops. It buys an item until the town's stock holds its cap of it.
	 * Only the NPC vendor takes no grade gear, no grade shots, arrows and potions (FPC-473), fish, and items players
	 * cannot trade.
	 */
	@Override
	public BotItems.Market market(ColdBot bot, String town)
	{
		if ((town == null) || !_host.townStockShops())
		{
			return null;
		}
		return new BotItems.Market()
		{
			@Override
			public long room(int itemId)
			{
				// A wanted item is taken past the usual cap, as many as the crafters still want.
				final BuyOrders orders = _host.buyOrders(); // and as many as other bots' buy orders still want (FPC-539)
				final long ordered = (orders == null) ? 0L : orders.wanted(itemId, bot.getId());
				return Math.max(Math.max(Math.max(0L, _host.traderCap(town, itemId, _catalog.stackable(itemId)) - _host.townStock().reservedCount(town, itemId)), _host.wanted().remaining(itemId)), ordered);
			}

			@Override
			public boolean vendorOnly(int itemId)
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				if ((item == null) || !item.isTradeable() || (_catalog.vendorPrice(itemId) <= 0L))
				{
					return true;
				}
				if (_host.isFish(itemId))
				{
					return true; // FPC-388: the trader does not stock fish (nobody buys them, so they filled the town stores); the vendor takes them
				}
				if ((item.getReferencePrice() < _host.traderMinItemPrice()) && !((item instanceof EtcItem material) && (material.getItemType() == EtcItemType.MATERIAL)) && !_host.wanted().isWanted(itemId) && ((_host.buyOrders() == null) || (_host.buyOrders().wanted(itemId, bot.getId()) < 1L)))
				{
					return true; // cheap and wanted by nobody (a Waking Scroll, Bone Arrows): nobody buys it from a stall, so the NPC vendor takes it; crafting materials stay
				}
				if (item.getCrystalType() != CrystalType.NONE)
				{
					return false;
				}
				if ((item instanceof EtcItem etc) && ((etc.getItemType() == EtcItemType.SHOT) || (etc.getItemType() == EtcItemType.ARROW) || (etc.getItemType() == EtcItemType.POTION)))
				{
					return true; // FPC-473 (Nick): no grade shots, arrows and potions (antidotes, healing and haste potions) go to the grocer, never to the town shops
				}
				return item.isEquipable(); // no grade gear
			}
		};
	}

	@Override
	public long vendorPrice(int itemId)
	{
		return _catalog.vendorPrice(itemId);
	}

	@Override
	public long traderPrice(int itemId)
	{
		return (_catalog.vendorPrice(itemId) * _host.traders().pricePercent()) / 100L;
	}

	/**
	 * @return how many of an item a bot may buy in a town: the trader's stock and the hunters' own loot (FPC-537), less what
	 *         players' requests set aside, which is never sold to a bot
	 */
	private long traderStock(String town, int itemId)
	{
		return Math.max(0L, _host.townStock().marketCount(town, itemId) - _host.requests().reserved(-1L).getOrDefault(itemId, 0L)); // what players' requests set aside is never sold to a bot
	}

	/**
	 * Takes items a bot buys from the open stock and pays their owners: a hunter its share of the price (FPC-537), the
	 * trader nobody (it paid for its stock once, so that share leaves the bot economy).
	 * @return whether the town had that many for sale (nothing is taken or paid otherwise)
	 */
	private boolean takeMarket(String town, int itemId, long count, long paid)
	{
		final List<TownStock.Listing> taken = _host.townStock().takeMarket(town, itemId, count);
		if (taken == null)
		{
			return false;
		}
		final List<Long> shares = TownStock.shares(taken, paid);
		for (int i = 0; i < taken.size(); i++)
		{
			_host.payOwner(taken.get(i).owner(), shares.get(i), EconomyLedger.Flow.BOT_TRADE_IN, town);
		}
		return true;
	}

	@Override
	public long traderSellPrice(int itemId)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		return _host.marketPrice(itemId, Math.max(traderPrice(itemId), (item == null) ? 0L : item.getReferencePrice())); // no NPC shop sells it: the stores' lowest price, moved by the market (FPC-538)
	}

	@Override
	public long buyFromTrader(ColdBot bot, String town, int itemId, long count, long maxPrice)
	{
		final long price = traderSellPrice(itemId);
		final long n = ((price <= 0L) || (price > maxPrice)) ? 0L : Math.min(Math.min(count, stocked(town, itemId)), bot.getAdena() / price);
		final long paid = n * price;
		if ((n <= 0L) || !takeMarket(town, itemId, n, paid))
		{
			return 0L;
		}
		bot.setAdena(bot.getAdena() - paid);
		EconomyLedger.get().money(EconomyLedger.Flow.GEAR, bot, town, paid);
		EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, town, itemId, n, paid);
		bot.getItems().takeIn(itemId, n);
		_host.syncShopkeepers();
		return n;
	}

	@Override
	public int buyFromTrader(ColdBot bot, String town, List<Integer> itemIds, long maxPrice)
	{
		for (int itemId : itemIds)
		{
			if (traderStock(town, itemId) <= 0L)
			{
				continue;
			}
			final long price = traderSellPrice(itemId);
			if ((price <= 0L) || (price > maxPrice) || (bot.getAdena() < price) || !takeMarket(town, itemId, 1L, price))
			{
				continue;
			}
			bot.setAdena(bot.getAdena() - price);
			EconomyLedger.get().money(EconomyLedger.Flow.GEAR, bot, town, price);
			EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, town, itemId, 1L, price);
			bot.getItems().takeIn(itemId, 1L);
			_host.syncShopkeepers();
			return itemId;
		}
		return 0;
	}

	@Override
	public Map<Integer, Long> usedGear(String town)
	{
		final GearCatalog gear = _host.gear();
		if ((town == null) || !_host.townStockShops() || (gear == null))
		{
			return Map.of();
		}
		final Map<Integer, Long> used = new HashMap<>();
		final Map<Integer, Long> reserved = _host.requests().reserved(-1L); // what players' requests set aside is never sold to a bot
		// Only what the trader and the hunters hold: a crafter's parked piece belongs to the hunter it was made for.
		// FPC-701: the town's market totals in one read, not a walk over every listing on the server for each item.
		_host.townStock().marketItems(town).forEach((itemId, count) ->
		{
			final long free = count - reserved.getOrDefault(itemId, 0L);
			if ((free > 0L) && (gear.piece(itemId) != null))
			{
				used.put(itemId, free);
			}
		});
		return used;
	}

	private final Map<Long, String> _storeTown = new java.util.concurrent.ConcurrentHashMap<>(); // cold bots' open listings: bot id to the town
	private final Map<Long, Map<Integer, Long>> _storeItems = new java.util.concurrent.ConcurrentHashMap<>(); // and what they listed (shortcut: not saved, a restart leaves the listing to sell or decay to its owner)

	@Override
	public boolean storeOpen(ColdBot bot)
	{
		return _storeTown.containsKey(bot.getId()) || _host.handoff().hasStore(bot.getId());
	}

	@Override
	public boolean storeStale(ColdBot bot)
	{
		return bot.isHotLock() && _storeTown.containsKey(bot.getId());
	}

	@Override
	public boolean openStore(ColdBot bot, String town, List<BotStores.Line> sell, List<BotStores.Line> buy)
	{
		if (bot.isHotLock())
		{
			return _host.handoff().stageStore(bot, sell, buy); // a real store on the live character, opened when it sits
		}
		if (!_host.townStockShops() || sell.isEmpty())
		{
			return false; // shortcut: a cold listing only when the town stock shops are on. A cold bot's BUY is not a store: it buys off the Merchant's shelf while idle (ColdLife.buyIdleShots) has no one to buy from: only its listing in the town stock is seen
		}
		final Map<Integer, Long> items = new HashMap<>();
		for (BotStores.Line line : sell)
		{
			_host.townStock().add(town, bot.getId(), line.itemId(), line.count()); // the crowd vendors show it and pay the bot when it sells
			items.merge(line.itemId(), line.count(), Long::sum);
		}
		_storeTown.put(bot.getId(), town);
		_storeItems.put(bot.getId(), items);
		LOGGER.info("LivingPopulation: " + bot.getName() + " listed " + items + " in the " + town + " stock (private store)");
		return true;
	}

	@Override
	public boolean openWorkshop(ColdBot bot, List<BotStores.Line> craft)
	{
		return bot.isHotLock() && _host.handoff().stageStore(bot, List.of(), List.of(), craft); // hot only: a cold crafter has no customer
	}

	@Override
	public Map<Integer, Long> closeStore(ColdBot bot)
	{
		if (_host.handoff().hasStore(bot.getId()))
		{
			return _host.handoff().unstageStore(bot, null);
		}
		final String town = _storeTown.remove(bot.getId());
		final Map<Integer, Long> items = _storeItems.remove(bot.getId());
		final Map<Integer, Long> back = new HashMap<>();
		if ((town != null) && (items != null))
		{
			items.forEach((itemId, count) ->
			{
				final long here = Math.min(count, _host.townStock().count(town, bot.getId(), itemId)); // the rest sold, and its price was paid to the bot
				if ((here > 0L) && (_host.townStock().take(town, bot.getId(), itemId, here) != null))
				{
					back.put(itemId, here);
				}
			});
			LOGGER.info("LivingPopulation: " + bot.getName() + " closed its " + town + " listing, takes back " + back);
		}
		return back;
	}

	@Override
	public long stocked(String town, int itemId)
	{
		return ((town == null) || !_host.townStockShops()) ? 0L : traderStock(town, itemId);
	}

	@Override
	public long usedPrice(int itemId)
	{
		return _host.marketPrice(itemId, staticUsedPrice(itemId)); // moved by the market like every other stock price (FPC-589)
	}

	private long staticUsedPrice(int itemId)
	{
		// What the town's SELL stores ask, at the middle of their range, never below what the trader paid.
		final GearCatalog gear = _host.gear();
		final long shop = (gear == null) ? 0L : gear.vendorPrice(itemId);
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		final long vendor = (item == null) ? 0L : Math.max(0L, item.getReferencePrice() / 2L);
		if (shop <= 0L)
		{
			return Math.max(traderPrice(itemId), (item == null) ? 0L : item.getReferencePrice()); // no shop sells it: the stores' lowest price
		}
		return TownStock.shopListPrice(shop, vendor, _host.traders().pricePercent(), (_host.shopPriceMin() + _host.shopPriceMax()) / 200.0);
	}

	@Override
	public boolean buyUsed(ColdBot bot, String town, int itemId, long price)
	{
		// From the open stock only: a hunter's listing pays the hunter (FPC-537), the trader's pays nobody (it paid for it once: the price
		// leaves the bot economy, as for a player buyer). Never what a player's request set aside; the caller takes the price from the bot.
		if ((traderStock(town, itemId) <= 0L) || !takeMarket(town, itemId, 1L, price))
		{
			return false;
		}
		EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, town, itemId, 1L, price);
		_host.syncShopkeepers();
		return true;
	}

	@Override
	public long orderGear(ColdBot bot, String town, int itemId, int slot, long cash)
	{
		final BuyOrders orders = _host.buyOrders();
		if (!_host.gearFromBots() || (orders == null) || (town == null) || bot.isHotLock())
		{
			return -1L; // off, or a live character's purse is its own: the old way
		}
		final long now = LivingClock.now();
		if (orders.missed(bot.getId(), itemId, now))
		{
			return -1L; // nobody had it when it last asked: the old way for now
		}
		final int product = BuyOrders.gearProduct(slot);
		if (orders.gearOpen(bot.getId(), product) > 0L)
		{
			return 0L; // it waits on its order for this slot
		}
		final long price = _host.orderPrice(itemId);
		if ((price <= 0L) || (price > cash) || (orders.post(bot.getId(), town, itemId, product, 1L, price, now, _host.gearOrderMs()) == null))
		{
			return -1L;
		}
		EconomyLedger.get().money(EconomyLedger.Flow.BUY_ORDERS, bot, town, price);
		return price;
	}

	@Override
	public boolean waitsOnGear(ColdBot bot, int slot)
	{
		final BuyOrders orders = _host.buyOrders();
		return _host.gearFromBots() && (orders != null) && (orders.gearOpen(bot.getId(), BuyOrders.gearProduct(slot)) > 0L);
	}

	@Override
	public Map<Integer, Long> collectGear(ColdBot bot)
	{
		final BuyOrders book = _host.orderBook();
		if ((book == null) || bot.isHotLock())
		{
			return Map.of();
		}
		final Map<Integer, Long> got = new HashMap<>();
		for (Map.Entry<BuyOrders.Pickup, Long> entry : book.pickups(bot.getId()).entrySet())
		{
			final BuyOrders.Pickup pickup = entry.getKey();
			// What a hunter sold into the order is staged with its row and counts once that is saved: what is not here yet waits.
			// It is held for this bot (FPC-588); a piece saved before that sits under its plain id.
			for (long owner : new long[] { TownStock.held(bot.getId()), bot.getId() })
			{
				final long left = book.pickups(bot.getId()).getOrDefault(pickup, 0L);
				final long here = Math.min(left, _host.townStock().count(pickup.town(), owner, pickup.itemId()));
				if ((here > 0L) && (_host.townStock().take(pickup.town(), owner, pickup.itemId(), here) != null))
				{
					book.pickedUp(pickup, here);
					bot.getItems().takeIn(pickup.itemId(), here);
					got.merge(pickup.itemId(), here, Long::sum);
				}
			}
		}
		if (!got.isEmpty())
		{
			_host.syncShopkeepers();
		}
		return got;
	}

	@Override
	public Crystallizer.Items crystalItems()
	{
		return new Crystallizer.Items()
		{
			@Override
			public Crystallizer.Yield yield(int itemId)
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				if ((item == null) || !item.isEquipable() || item.isQuestItem() || (item.getCrystalType() == CrystalType.NONE) || (item.getCrystalCount() <= 0))
				{
					return null;
				}
				final int grade = item.getCrystalType().ordinal(); // D 1 to S 5
				return ((grade < 1) || (grade > 5)) ? null : new Crystallizer.Yield(grade, item.getCrystalCount());
			}

			@Override
			public Crystallizer.Yield failedEnchant(int itemId, int enchant)
			{
				final Crystallizer.Yield base = this.yield(itemId);
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				return ((base == null) || (item == null)) ? null : new Crystallizer.Yield(base.grade(), Math.max(0L, item.getCrystalCount(enchant) - ((item.getCrystalCount() + 1) / 2))); // as RequestEnchantItem
			}

			@Override
			public boolean isProtected(int itemId)
			{
				return _host.crystalProtected().contains(itemId) || _host.wanted().isWanted(itemId); // a crafter wants it as it is
			}
		};
	}

	@Override
	public long crystalKeep()
	{
		return _host.crystalKeep();
	}

	@Override
	public double incomePerKill(String zone, int level, boolean spoiler)
	{
		final DropYield.Yield yield = _host.travelConfig().dropIncome() ? _host.zoneYield(zone, level, spoiler) : null;
		return (yield == null) ? Double.NaN : (yield.adena() + yield.loot());
	}

	@Override
	public long stockFor(String town, int itemId)
	{
		return Math.max(0L, _host.townStock().count(town, itemId) - _host.requests().reserved(-1L).getOrDefault(itemId, 0L)); // a player's request's set-aside is never sold to a bot
	}

	@Override
	public long stockPrice(int itemId)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		return _host.marketPrice(itemId, Math.max(traderPrice(itemId), (item == null) ? 0L : item.getReferencePrice())); // no NPC shop sells it: the stores' lowest price, moved by the market (FPC-538)
	}

	@Override
	public long buyStock(ColdBot bot, String town, int itemId, long count)
	{
		final long price = stockPrice(itemId);
		final long n = (price <= 0L) ? 0L : Math.min(Math.min(count, stockFor(town, itemId)), bot.getAdena() / price);
		final List<TownStock.Listing> taken = (n <= 0L) ? null : _host.townStock().take(town, itemId, n);
		if (taken == null)
		{
			return 0L;
		}
		final long paid = n * price;
		bot.setAdena(bot.getAdena() - paid);
		EconomyLedger.get().money(EconomyLedger.Flow.GEAR, bot, town, paid);
		final List<Long> shares = TownStock.shares(taken, paid);
		for (int i = 0; i < taken.size(); i++)
		{
			_host.payOwner(taken.get(i).owner(), shares.get(i), EconomyLedger.Flow.BOT_TRADE_IN, town);
		}
		EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, town, itemId, n, paid);
		bot.getItems().takeIn(itemId, n);
		_host.syncShopkeepers();
		return n;
	}

	@Override
	public void toTrader(ColdBot bot, String town, int itemId, long count)
	{
		toStock(bot, town, TownStock.TRADER, itemId, count);
	}

	@Override
	public boolean huntersOwnLoot()
	{
		return _host.huntersOwnLoot();
	}

	@Override
	public boolean listLoot(ColdBot bot, String town, int itemId, long count)
	{
		if (!_host.huntersOwnLoot())
		{
			return false;
		}
		toStock(bot, town, TownStock.hunter(bot.getId()), itemId, count);
		return true;
	}

	@Override
	public long[] sellToOrders(ColdBot bot, String town, int itemId, long count)
	{
		final BuyOrders orders = _host.buyOrders();
		if ((orders == null) || (count < 1L))
		{
			return new long[2];
		}
		long sold = 0L;
		long paid = 0L;
		for (BuyOrders.Fill fill : orders.fill(itemId, count, bot.getId(), order -> !BuyOrders.isPlayer(order.buyer()) || (order.price() >= traderPrice(order.itemId())))) // a player's order only when it pays at least the trader's price (FPC-598)
		{
			toStock(bot, fill.order().town(), TownStock.held(fill.order().buyer()), itemId, fill.count()); // held for the buyer alone in its town (FPC-588), saved with this hunter's row
			sold += fill.count();
			paid += fill.paid();
			EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_ORDERS, fill.order().town(), itemId, fill.count(), fill.paid());
			_host.townStock().noteSale(itemId, fill.count()); // a sale for the market prices too (FPC-589)
			EconomyLedger.get().vanished(EconomyLedger.Vanish.HUNTER_TO_ORDER, town, fill.paid());
			if (BuyOrders.isGear(fill.order()))
			{
				EconomyLedger.get().vanished(EconomyLedger.Vanish.GEAR_FROM_BOTS, fill.order().town(), fill.paid()); // a gear wish order filled (FPC-540)
			}
			final ColdBot buyer = _host.botById(fill.order().buyer());
			if (buyer != null)
			{
				buyer.getDecisions().add(LivingClock.now(), null, bot.getName() + " sold " + DecisionLog.num(fill.count()) + " of item " + itemId + " into its buy order (delivered to " + fill.order().town() + ")");
			}
		}
		return new long[] { sold, paid };
	}

	/** Puts what a bot brought into a town's stock under an owner, saved with the bot's row when the stock is saved. */
	private void toStock(ColdBot bot, String town, long owner, int itemId, long count)
	{
		if (_host.stockSaving())
		{
			_host.townStock().stageSale(bot.getId(), town, owner, itemId, count);
		}
		else
		{
			_host.townStock().add(town, owner, itemId, count);
		}
		bot.soldToTrader(town, itemId); // its row save writes this listing in the same step
		// Held for one buyer, it fills that buyer's wants only; in open stock, anyone's (FPC-590).
		for (WantedList.Entry filled : TownStock.isHeld(owner) ? _host.wanted().fillFor(TownStock.payee(owner), itemId, count) : _host.wanted().fill(itemId, count))
		{
			final ColdBot crafter = _host.botById(filled.wantedBy());
			if (crafter != null)
			{
				crafter.getDecisions().add(LivingClock.now(), null, "Its want for " + DecisionLog.num(filled.filled()) + " of item " + filled.itemId() + " is filled: the hunters brought them to the traders");
			}
		}
	}

	@Override
	public double itemsPerKill(String zone, int level, boolean spoiler, int itemId)
	{
		final Map<Integer, Double> items = _host.zoneItems(zone, level, spoiler);
		return items.isEmpty() ? Double.NaN : items.getOrDefault(itemId, 0.0);
	}

	@Override
	public int chasing(ColdBot bot)
	{
		final WantedList.Entry entry = _host.wanted().chasing(bot.getId());
		return (entry == null) ? 0 : entry.itemId();
	}

	private static boolean dwarf(ColdBot bot)
	{
		return "Dwarf".equalsIgnoreCase(bot.getRace());
	}
}
