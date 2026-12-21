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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.managers.FakePlayerAppearanceFactory;
import org.l2jmobius.gameserver.managers.FakePlayerBehaviorManager;
import org.l2jmobius.gameserver.managers.FakePlayerStoreFactory;
import org.l2jmobius.gameserver.managers.FakePlayerStoreSupply;
import org.l2jmobius.gameserver.managers.ZoneManager;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.WorldRegion;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.creature.Race;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerAppearance;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerStoreItem;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.zone.type.WaterZone;
import org.l2jmobius.gameserver.network.holders.TradeItem;
import org.l2jmobius.gameserver.network.holders.TradeList;

/**
 * Bot stalls (FPC-593): living bots keep a store in town while they hunt. A stall is a store figure with the bot's name and
 * look and the title [Offline]; a SELL stall sells the bot's own goods in that town (its hunter listings and its own stock)
 * and pays the bot, a BUY stall buys for its open buy orders there and pays the player from the order's held adena. The town
 * trader's own stock sells from trader stalls. While stalls are on, the town crowd's SELL and BUY vendors stay out of the
 * world. Stalls hold nothing of their own: they are rebuilt from the saved town stock and buy orders.
 */
final class LivingPopulationStalls implements TownShops.OrderDesk
{
	private static final Logger LOGGER = Logger.getLogger(LivingPopulationStalls.class.getName());

	/** What the stalls need from the population. */
	interface Host
	{
		TownStock townStock();

		BuyOrders buyOrders();

		ColdBot botById(long id);

		ColdBotDao dao();

		ZoneCatalog catalog();

		WantedList wanted();

		Set<Integer> shopkeeperItems();

		/** @return what a stall of this owner leaves out (FPC-639): shots everywhere, and the gear a crafter makes only on that crafter's own stall */
		default Set<Integer> stallSkip(long owner)
		{
			return shopkeeperItems();
		}

		boolean isBotId(long id);

		/**
		 * The stall lines held for trade chat deals (FPC-634): such a stall stands whatever the town's caps, with the held items
		 * first, a SELL line at the price the bot offered.
		 * @return the stall to the held item ids and their price (the price only counts on a SELL stall)
		 */
		default Map<BotStalls.Key, Map<Integer, Long>> holds()
		{
			return Map.of();
		}
	}

	/** The lines a stall shows, as many as a player store. */
	static final int LINES = 5;
	/** The share of a town's spots dealt by chance at a rotation. */
	private static final double CHANCE_SHARE = 0.2;
	/** How often the stalls are looked over at most. */
	private static final long SYNC_MS = 60_000L;
	/** How far a town's store area may be from its arrival point. */
	private static final int TOWN_RANGE = 6000;
	/** Least distance between two stalls or stores (FPC-747): their title bubbles stop overlapping at about this gap. */
	private static final int STALL_GAP = 110;
	/** Least distance from a stall to a standing town NPC (guide, merchant, gatekeeper) (FPC-747). */
	private static final int NPC_GAP = 160;
	/** Spots tried per stall before the roomiest dry one is taken (FPC-747). */
	private static final int SPOT_TRIES = 24;
	/** The title of a bot's stall. */
	static final String OFFLINE_TITLE = "[Offline]";
	/** The title of a trader stall. */
	static final String TRADER_TITLE = "Town trader";
	/** The store kinds of the town crowd that stalls stand in for. */
	private static final Set<String> CROWD_KINDS = Set.of("SELL", "PACKAGE", "BUY");

	private final Host _host;
	private final Random _random = new Random();
	private final Map<BotStalls.Key, Npc> _stalls = new HashMap<>();
	private final Map<String, Npc> _traders = new HashMap<>(); // "town#n"
	private final Map<Long, int[]> _looks = new ConcurrentHashMap<>(); // bot id to {sex, face, hairStyle, hairColor}
	private volatile boolean _on;
	private volatile Map<String, BotStalls.Cap> _caps = Map.of();
	private volatile long _rotateMs = 3L * 3_600_000L;
	private long _syncedAt;
	private long _rotatedAt;
	private boolean _crowdOff;

	LivingPopulationStalls(Host host)
	{
		_host = host;
	}

	/**
	 * @param on BotStalls
	 * @param caps BotStallTowns
	 * @param rotateHours BotStallRotateHours
	 */
	synchronized void configure(boolean on, String caps, double rotateHours)
	{
		_on = on;
		_caps = BotStalls.parseCaps(caps);
		_rotateMs = (long) (Math.max(0.25, rotateHours) * 3_600_000.0);
		_syncedAt = 0L;
	}

	boolean isOn()
	{
		return _on;
	}

	/**
	 * Looks the stalls over: restocks the standing ones, takes down the empty ones, and gives free spots to the bots with the
	 * most goods (dealt again at every rotation). At most once a minute unless forced.
	 * @param force whether to look now
	 */
	synchronized void sync(boolean force)
	{
		final long now = System.currentTimeMillis();
		if (!force && ((now - _syncedAt) < SYNC_MS))
		{
			return;
		}
		_syncedAt = now;
		final ZoneCatalog catalog = _host.catalog();
		if (!_on || (catalog == null) || !(FakePlayerStoreFactory.supply() instanceof TownShops shops))
		{
			removeAll();
			if (!_on && _crowdOff)
			{
				_crowdOff = false;
				FakePlayerBehaviorManager.getInstance().setStoreKindsOff(Set.of()); // the crowd's vendors come back at the next deploy (a restart)
			}
			return;
		}
		if (!_crowdOff)
		{
			_crowdOff = true;
			FakePlayerBehaviorManager.getInstance().setStoreKindsOff(CROWD_KINDS);
		}
		final TownStock stock = _host.townStock();
		final List<BotStalls.Candidate> candidates = new ArrayList<>();
		final Map<BotStalls.Key, List<FakePlayerStoreSupply.Offer>> sells = new HashMap<>();
		final Map<String, List<FakePlayerStoreSupply.Offer>> traderGoods = new TreeMap<>();
		for (Map.Entry<String, Set<Long>> town : stock.owners().entrySet())
		{
			final Set<Long> bots = new HashSet<>();
			for (long owner : town.getValue())
			{
				if (owner == TownStock.TRADER)
				{
					traderGoods.put(town.getKey(), shops.stallOffers(new TownShops.Stall(town.getKey(), TownStock.TRADER), _host.stallSkip(TownStock.TRADER)));
				}
				else if (owner < 0L)
				{
					bots.add(TownStock.payee(owner));
				}
				else if (_host.isBotId(owner))
				{
					bots.add(owner);
				}
			}
			for (long bot : bots)
			{
				if (_host.botById(bot) == null)
				{
					continue;
				}
				final List<FakePlayerStoreSupply.Offer> offers = shops.stallOffers(new TownShops.Stall(town.getKey(), bot), _host.stallSkip(bot));
				final long value = value(offers);
				if (value > 0L)
				{
					final BotStalls.Candidate candidate = new BotStalls.Candidate(town.getKey(), bot, false, value);
					candidates.add(candidate);
					sells.put(candidate.key(), offers);
				}
			}
		}
		final Map<BotStalls.Key, List<BuyOrders.Order>> buys = new HashMap<>();
		for (BuyOrders.Order order : _host.buyOrders().orders())
		{
			if (_host.botById(order.buyer()) != null)
			{
				buys.computeIfAbsent(new BotStalls.Key(order.town(), order.buyer(), true), k -> new ArrayList<>()).add(order);
			}
		}
		buys.forEach((key, orders) ->
		{
			orders.sort(java.util.Comparator.comparingLong(BuyOrders.Order::locked).reversed());
			candidates.add(new BotStalls.Candidate(key.town(), key.bot(), true, orders.stream().limit(LINES).mapToLong(BuyOrders.Order::locked).sum()));
		});
		final boolean rotate = (now - _rotatedAt) >= _rotateMs;
		if (rotate)
		{
			_rotatedAt = now;
		}
		final Set<BotStalls.Key> keep = new HashSet<>();
		final FakePlayerBehaviorManager vendors = FakePlayerBehaviorManager.getInstance();
		final Map<BotStalls.Key, Map<Integer, Long>> holds = _host.holds();
		final List<BotStalls.Candidate> picked = new ArrayList<>(BotStalls.pick(candidates, _caps, _stalls.keySet(), rotate, CHANCE_SHARE, _random));
		final Set<BotStalls.Key> pickedKeys = new HashSet<>();
		picked.forEach(candidate -> pickedKeys.add(candidate.key()));
		for (BotStalls.Candidate candidate : candidates)
		{
			if (holds.containsKey(candidate.key()) && pickedKeys.add(candidate.key()))
			{
				picked.add(candidate); // a stall a bot promised a player stands whatever the caps (FPC-634)
			}
		}
		for (BotStalls.Candidate candidate : picked)
		{
			final BotStalls.Key key = candidate.key();
			final Map<Integer, Long> held = holds.getOrDefault(key, Map.of());
			final List<FakePlayerStoreItem> lines = key.buy() ? buyLines(heldFirst(buys.get(key), held)) : sellLines(sells.get(key), held);
			final ColdBot bot = _host.botById(key.bot());
			if (lines.isEmpty() || (bot == null))
			{
				continue;
			}
			Npc npc = standing(_stalls.get(key));
			if (npc == null)
			{
				final Location spot = freeSpot(catalog, key.town(), key.buy());
				npc = (spot == null) ? null : vendors.placeStall(spot, look(bot));
				if (npc == null)
				{
					continue;
				}
				_stalls.put(key, npc);
			}
			else if (dress(npc.getFakePlayerAppearance(), bot))
			{
				vendors.refreshStall(npc); // the bot changed its gear, level, class or clan since the figure was placed (FPC-668)
			}
			vendors.restockShopkeeper(npc, lines, key.buy());
			keep.add(key);
		}
		for (Map.Entry<BotStalls.Key, Npc> stall : new ArrayList<>(_stalls.entrySet()))
		{
			if (!keep.contains(stall.getKey()))
			{
				_stalls.remove(stall.getKey());
				vendors.removeShopkeeper(stall.getValue());
			}
		}
		syncTraders(catalog, traderGoods, vendors);
	}

	/** The town traders' stock on their own stalls: their goods split over as many stalls as their cap allows, the most valuable first. */
	private void syncTraders(ZoneCatalog catalog, Map<String, List<FakePlayerStoreSupply.Offer>> goods, FakePlayerBehaviorManager vendors)
	{
		final Set<String> keep = new HashSet<>();
		goods.forEach((town, offers) ->
		{
			final int stalls = BotStalls.traderStalls(offers.size(), BotStalls.capOf(_caps, town).trader(), LINES);
			for (int i = 0; i < stalls; i++)
			{
				final String key = town + "#" + i;
				final List<FakePlayerStoreItem> lines = FakePlayerStoreFactory.stallStock(offers.subList(i * LINES, Math.min(offers.size(), (i + 1) * LINES)), LINES);
				if (lines.isEmpty())
				{
					continue;
				}
				Npc npc = standing(_traders.get(key));
				if (npc == null)
				{
					final Location spot = freeSpot(catalog, town, false);
					if (spot == null)
					{
						continue;
					}
					final FakePlayerAppearance look = FakePlayerAppearanceFactory.generate(20, 60);
					look.setTitle(TRADER_TITLE);
					npc = vendors.placeStall(spot, look);
					if (npc == null)
					{
						continue;
					}
					_traders.put(key, npc);
				}
				vendors.restockShopkeeper(npc, lines, false);
				keep.add(key);
			}
		});
		for (Map.Entry<String, Npc> stall : new ArrayList<>(_traders.entrySet()))
		{
			if (!keep.contains(stall.getKey()))
			{
				_traders.remove(stall.getKey());
				vendors.removeShopkeeper(stall.getValue());
			}
		}
	}

	/** @return the stall's figure, or null when it is gone from the world */
	private static Npc standing(Npc npc)
	{
		return ((npc == null) || !npc.isSpawned() || npc.isDead()) ? null : npc;
	}

	/** Takes every stall down (stalls turned off, or the module stopping). */
	synchronized void removeAll()
	{
		if (_stalls.isEmpty() && _traders.isEmpty())
		{
			return;
		}
		final FakePlayerBehaviorManager vendors = FakePlayerBehaviorManager.getInstance();
		_stalls.values().forEach(vendors::removeShopkeeper);
		_traders.values().forEach(vendors::removeShopkeeper);
		LOGGER.info("LivingPopulation: took down " + (_stalls.size() + _traders.size()) + " stall(s).");
		_stalls.clear();
		_traders.clear();
	}

	/** @return what a stall's first lines are worth, to rank the bots: their asking price, else the item's reference price */
	private static long value(List<FakePlayerStoreSupply.Offer> offers)
	{
		long value = 0L;
		for (int i = 0; i < Math.min(LINES, offers.size()); i++)
		{
			final FakePlayerStoreSupply.Offer offer = offers.get(i);
			final ItemTemplate item = ItemData.getInstance().getTemplate(offer.itemId());
			final long each = Math.max(Math.max(offer.price(), offer.minPrice()), (item == null) ? 0L : item.getReferencePrice());
			value += Math.max(1L, each) * Math.max(0, offer.count());
		}
		return value;
	}

	/** @return the orders with the held items first, the rest as they were */
	private static List<BuyOrders.Order> heldFirst(List<BuyOrders.Order> orders, Map<Integer, Long> held)
	{
		if ((orders == null) || held.isEmpty())
		{
			return orders;
		}
		final List<BuyOrders.Order> out = new ArrayList<>();
		orders.stream().filter(order -> held.containsKey(order.itemId())).forEach(out::add);
		orders.stream().filter(order -> !held.containsKey(order.itemId())).forEach(out::add);
		return out;
	}

	/** @return a SELL stall's lines: the held items first at the price the bot offered (FPC-634), then its most valuable goods */
	private static List<FakePlayerStoreItem> sellLines(List<FakePlayerStoreSupply.Offer> offers, Map<Integer, Long> held)
	{
		if (held.isEmpty() || (offers == null))
		{
			return FakePlayerStoreFactory.stallStock(offers, LINES);
		}
		final List<FakePlayerStoreItem> lines = new ArrayList<>();
		final List<FakePlayerStoreSupply.Offer> rest = new ArrayList<>();
		for (FakePlayerStoreSupply.Offer offer : offers)
		{
			final Long price = held.get(offer.itemId());
			if ((price != null) && (price > 0L) && (price <= Integer.MAX_VALUE) && (offer.count() > 0) && (lines.size() < LINES))
			{
				lines.add(FakePlayerStoreFactory.demandLine(offer.itemId(), offer.count(), (int) (long) price, offer.source())); // the offered price, paid to the stall's owners as any line
			}
			else
			{
				rest.add(offer);
			}
		}
		lines.addAll(FakePlayerStoreFactory.stallStock(rest, LINES - lines.size()));
		return lines;
	}

	/** @return a BUY stall's lines: its biggest orders in the town */
	private static List<FakePlayerStoreItem> buyLines(List<BuyOrders.Order> orders)
	{
		final List<FakePlayerStoreItem> lines = new ArrayList<>();
		if (orders != null)
		{
			for (BuyOrders.Order order : orders)
			{
				if (lines.size() >= LINES)
				{
					break;
				}
				if ((order.count() > 0L) && (order.price() > 0L) && (order.price() <= Integer.MAX_VALUE))
				{
					lines.add(FakePlayerStoreFactory.demandLine(order.itemId(), (int) Math.min(Integer.MAX_VALUE, order.count()), (int) order.price(), new TownShops.Wants(order.id())));
				}
			}
		}
		return lines;
	}

	/**
	 * A stall spot that keeps a gap to the other stalls and stores (STALL_GAP) and to standing town NPCs such as guides,
	 * merchants and gatekeepers (NPC_GAP), and is never in water (fountains). Tries SPOT_TRIES spots; when none is clear
	 * it takes the dry one farthest from its nearest neighbour, so a full store area still gets its stall.
	 * @param catalog the zone catalog
	 * @param townName the town
	 * @param buying a BUY stall's area, else a SELL stall's
	 * @return the spot, or null when the town has none
	 */
	private static Location freeSpot(ZoneCatalog catalog, String townName, boolean buying)
	{
		Location best = null;
		double bestRoom = -1;
		for (int i = 0; i < SPOT_TRIES; i++)
		{
			final Location spot = spot(catalog, townName, buying);
			if (spot == null)
			{
				return null;
			}
			if (ZoneManager.getInstance().getZone(spot.getX(), spot.getY(), spot.getZ(), WaterZone.class) != null)
			{
				continue;
			}
			final double room = room(spot);
			if (room >= 1)
			{
				return spot;
			}
			if (room > bestRoom)
			{
				bestRoom = room;
				best = spot;
			}
		}
		return best;
	}

	/** @return the free room around a spot: 1 or more when every neighbour is past its gap, below 1 the share of the gap left to the nearest one */
	private static double room(Location spot)
	{
		final WorldRegion region = World.getInstance().getRegion(spot.getX(), spot.getY(), spot.getZ());
		if (region == null)
		{
			return 1;
		}
		double room = Double.MAX_VALUE;
		for (WorldRegion near : region.getSurroundingRegions())
		{
			for (WorldObject object : near.getVisibleObjects())
			{
				final int gap;
				if (object.isNpc())
				{
					final Npc npc = object.asNpc();
					if (npc.isMoving() || npc.isDead() || npc.isMonster())
					{
						continue; // the walking town crowd moves on; monsters are not town furniture
					}
					gap = npc.isFakePlayer() ? STALL_GAP : NPC_GAP;
				}
				else if (object.isPlayer() && object.asPlayer().isInStoreMode())
				{
					gap = STALL_GAP;
				}
				else
				{
					continue;
				}
				if (Math.abs(object.getZ() - spot.getZ()) > 300)
				{
					continue; // another floor
				}
				final double dx = object.getX() - spot.getX();
				final double dy = object.getY() - spot.getY();
				room = Math.min(room, Math.sqrt((dx * dx) + (dy * dy)) / gap);
			}
		}
		return room;
	}

	/** @return a spot in the town's store area (the town crowd's, when its file was read), else near the town's arrival point */
	private static Location spot(ZoneCatalog catalog, String townName, boolean buying)
	{
		final ZoneCatalog.Town town = catalog.town(townName);
		if (town == null)
		{
			return null;
		}
		final Location area = FakePlayerBehaviorManager.getInstance().storeSpot(buying, town.arrival().x(), town.arrival().y(), TOWN_RANGE);
		if (area != null)
		{
			return area;
		}
		return new Location(town.arrival().x() + Rnd.get(-400, 400), town.arrival().y() + Rnd.get(-400, 400), town.arrival().z());
	}

	/** @return a figure that looks like the bot: its name, class, race, face and hair, level, worn gear and clan, titled [Offline] */
	private FakePlayerAppearance look(ColdBot bot)
	{
		final PlayerClass playerClass = PlayerClass.getPlayerClass(bot.getClassId());
		final Race race = (playerClass == null) ? null : playerClass.getRace();
		final int level = Math.max(1, bot.getLevel());
		final FakePlayerAppearance look = (race == null) ? FakePlayerAppearanceFactory.generate(level, level) : FakePlayerAppearanceFactory.generate(level, level, race, true);
		look.setName(bot.getName());
		look.setTitle(OFFLINE_TITLE);
		dress(look, bot);
		return look;
	}

	/**
	 * Puts the bot's own look on a figure (FPC-668): its face, hair and sex (its character's, else its custom design's, else the fixed
	 * look its character will be made with, so every stall of the bot matches it), its level and class, its worn gear and its clan crest.
	 * @param look the figure's look
	 * @param bot the bot
	 * @return whether anything shown changed
	 */
	private boolean dress(FakePlayerAppearance look, ColdBot bot)
	{
		if (look == null)
		{
			return false;
		}
		final String before = shown(look);
		final int level = Math.max(1, bot.getLevel());
		look.setLevel(level);
		final PlayerClass playerClass = PlayerClass.getPlayerClass(bot.getClassId());
		if (playerClass != null)
		{
			look.setPlayerClass(playerClass);
		}
		final int[] dna = _looks.computeIfAbsent(bot.getId(), id -> dnaOf(bot));
		look.setFemale(dna[0] == 1);
		look.setFace(dna[1]);
		look.setHairStyle(dna[2]);
		look.setHairColor(dna[3]);
		final Map<LivingGear.Slot, Integer> worn = LivingGear.decode(bot.getGear());
		if (worn != null)
		{
			look.setWeapon(worn.getOrDefault(LivingGear.Slot.WEAPON, 0), worn.getOrDefault(LivingGear.Slot.SHIELD, 0));
			look.setArmor(worn.getOrDefault(LivingGear.Slot.HEAD, 0), worn.getOrDefault(LivingGear.Slot.CHEST, 0), worn.getOrDefault(LivingGear.Slot.LEGS, 0), worn.getOrDefault(LivingGear.Slot.GLOVES, 0), worn.getOrDefault(LivingGear.Slot.FEET, 0), 0);
		}
		look.setClanId((int) bot.getClanId());
		return !before.equals(shown(look));
	}

	/** @return the bot's {sex, face, hair style, hair color}: its character's, else its custom design's, else its fixed look (BotLook) */
	private int[] dnaOf(ColdBot bot)
	{
		final int[] stored = (bot.getCharId() > 0L) ? _host.dao().looks(bot.getCharId()) : null;
		if (stored != null)
		{
			return stored;
		}
		final int[] designed = LivingPopulationManager.getInstance().customLook(bot.getName());
		return (designed != null) ? designed : BotLook.of(bot.getName());
	}

	/** @return what a figure shows of the bot, to tell when it changed */
	private static String shown(FakePlayerAppearance look)
	{
		return look.getLevel() + "/" + look.getPlayerClass() + "/" + look.isFemale() + "/" + look.getFace() + "/" + look.getHairStyle() + "/" + look.getHairColor() + "/" + look.getEquipRHand() + "/" + look.getEquipLHand() + "/" + look.getEquipHead() + "/" + look.getEquipChest() + "/" + look.getEquipLegs() + "/" + look.getEquipGloves() + "/" + look.getEquipFeet() + "/" + look.getClanId();
	}

	@Override
	public long wants(long orderId)
	{
		final BuyOrders.Order order = _on ? _host.buyOrders().order(orderId) : null;
		return (order == null) ? 0L : order.count();
	}

	@Override
	public long deliver(long orderId, int itemId, long count)
	{
		final BuyOrders orders = _host.buyOrders();
		final BuyOrders.Order order = _on ? orders.order(orderId) : null;
		if ((order == null) || (order.itemId() != itemId))
		{
			return -1L;
		}
		final BuyOrders.Fill fill = orders.fillOrder(orderId, count);
		if (fill == null)
		{
			return -1L;
		}
		// The items wait in the town for the buyer alone (FPC-588), and its held adena pays the player.
		_host.townStock().add(order.town(), TownStock.held(order.buyer()), itemId, count);
		_host.wanted().fillFor(order.buyer(), itemId, count);
		_host.townStock().noteSale(itemId, count);
		EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_ORDERS, order.town(), itemId, count, fill.paid());
		EconomyLedger.get().vanished(EconomyLedger.Vanish.PLAYER_TO_ORDER, order.town(), fill.paid());
		final ColdBot buyer = _host.botById(order.buyer());
		if (buyer != null)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			buyer.getDecisions().add(LivingClock.now(), null, "A player sold " + DecisionLog.num(count) + " " + ((item == null) ? ("item " + itemId) : item.getName()) + " into its buy order at its stall in " + order.town() + " for " + DecisionLog.num(fill.paid()) + " adena");
		}
		return fill.paid();
	}

	/**
	 * One line of a standing stall, for the market page (FPC-594).
	 * @param itemId the item
	 * @param enchant its enchant
	 * @param count how many it sells or still buys
	 * @param price the unit price
	 * @param seller the stall's name
	 * @param town the town
	 * @param objectId the stall figure, to mark it on the radar
	 */
	record Line(int itemId, int enchant, long count, long price, String seller, String town, int objectId)
	{
	}

	/**
	 * @param buying the BUY stalls' lines (what players can sell), else the SELL stalls' and the trader stalls' (what players can buy)
	 * @return every line of the stalls standing now
	 */
	synchronized List<Line> lines(boolean buying)
	{
		final List<Line> lines = new ArrayList<>();
		_stalls.forEach((key, npc) ->
		{
			if (key.buy() == buying)
			{
				addLines(lines, npc, key.town());
			}
		});
		if (!buying)
		{
			_traders.forEach((key, npc) -> addLines(lines, npc, key.substring(0, key.lastIndexOf('#'))));
		}
		return lines;
	}

	static void addLines(List<Line> lines, Npc npc, String town)
	{
		final FakePlayerAppearance look = standing(npc) == null ? null : npc.getFakePlayerAppearance();
		if ((look == null) || (look.getStoreItems() == null))
		{
			return;
		}
		final List<FakePlayerStoreItem> items;
		synchronized (look.storeLock())
		{
			items = new ArrayList<>(look.getStoreItems());
		}
		for (FakePlayerStoreItem item : items)
		{
			if (item.getCount() > 0)
			{
				lines.add(new Line(item.getItemId(), item.getEnchant(), item.getCount(), item.getPrice(), look.getName(), town, npc.getObjectId()));
			}
		}
	}

	/**
	 * The open player stores in the towns (FPC-597), offline trade stores too, for the Market tab.
	 * @param buying the player stores that buy (a player's buy store) rather than sell
	 * @return their lines, each with its town
	 */
	List<Line> playerLines(boolean buying)
	{
		final List<Line> lines = new ArrayList<>();
		final ZoneCatalog catalog = _host.catalog();
		if (catalog == null)
		{
			return lines;
		}
		for (Player player : World.getInstance().getPlayers())
		{
			final PrivateStoreType type = player.getPrivateStoreType();
			final boolean sells = (type == PrivateStoreType.SELL) || (type == PrivateStoreType.PACKAGE_SELL);
			if (buying ? (type != PrivateStoreType.BUY) : !sells)
			{
				continue;
			}
			final String town = townAt(catalog, player.getX(), player.getY());
			final TradeList list = buying ? player.getBuyList() : player.getSellList();
			if ((town == null) || (list == null))
			{
				continue;
			}
			final String name = player.getName() + ((type == PrivateStoreType.PACKAGE_SELL) ? " (package)" : "");
			for (TradeItem item : new ArrayList<>(list.getItems()))
			{
				if ((item.getItem() != null) && (item.getCount() > 0))
				{
					lines.add(new Line(item.getItem().getId(), item.getEnchant(), item.getCount(), item.getPrice(), name, town, player.getObjectId()));
				}
			}
		}
		return lines;
	}

	/** @return the town a point stands in (its arrival point within the town range), or null outside every town */
	static String townAt(ZoneCatalog catalog, int x, int y)
	{
		String best = null;
		double bestDistance = TOWN_RANGE;
		for (ZoneCatalog.Town town : catalog.towns())
		{
			final double distance = Math.hypot((double) x - town.arrival().x(), (double) y - town.arrival().y());
			if (distance < bestDistance)
			{
				bestDistance = distance;
				best = town.name();
			}
		}
		return best;
	}

	/** @return whether a figure is one of the stalls standing now */
	synchronized boolean isStall(int objectId)
	{
		return _stalls.values().stream().anyMatch(npc -> npc.getObjectId() == objectId) || _traders.values().stream().anyMatch(npc -> npc.getObjectId() == objectId);
	}

	/** @return the stalls for the Market view: the switch and each town's standing stalls */
	synchronized String json()
	{
		final Map<String, int[]> towns = new TreeMap<>();
		_stalls.keySet().forEach(key -> towns.computeIfAbsent(key.town(), t -> new int[3])[key.buy() ? 1 : 0]++);
		_traders.keySet().forEach(key -> towns.computeIfAbsent(key.substring(0, key.lastIndexOf('#')), t -> new int[3])[2]++);
		final StringBuilder sb = new StringBuilder("{\"on\":").append(_on).append(",\"towns\":[");
		boolean first = true;
		for (Map.Entry<String, int[]> town : towns.entrySet())
		{
			final BotStalls.Cap cap = BotStalls.capOf(_caps, town.getKey());
			sb.append(first ? "" : ",").append("{\"town\":\"").append(town.getKey().replace("\\", "\\\\").replace("\"", "\\\"")).append("\",\"sell\":").append(town.getValue()[0]).append(",\"buy\":").append(town.getValue()[1]).append(",\"trader\":").append(town.getValue()[2]);
			sb.append(",\"capSell\":").append(cap.sell()).append(",\"capBuy\":").append(cap.buy()).append(",\"capTrader\":").append(cap.trader()).append('}');
			first = false;
		}
		return sb.append("]}").toString();
	}
}
