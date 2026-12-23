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
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.data.AugmentationData;
import org.l2jmobius.gameserver.data.SpawnTable;
import org.l2jmobius.gameserver.data.holders.ArmorSet;
import org.l2jmobius.gameserver.data.xml.ArmorSetData;
import org.l2jmobius.gameserver.data.xml.BuyListData;
import org.l2jmobius.gameserver.data.xml.InitialEquipmentData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.MultisellData;
import org.l2jmobius.gameserver.data.xml.OptionData;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Town;
import org.l2jmobius.gameserver.managers.FakePlayerGearFilter;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.managers.PlayerGearRules;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.buylist.BuyListHolder;
import org.l2jmobius.gameserver.model.buylist.Product;
import org.l2jmobius.gameserver.model.item.Armor;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.holders.InitialEquipment;
import org.l2jmobius.gameserver.model.item.type.ArmorType;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.multisell.Entry;
import org.l2jmobius.gameserver.model.multisell.ListContainer;
import org.l2jmobius.gameserver.model.options.Options;
import org.l2jmobius.gameserver.model.item.type.WeaponType;
import org.l2jmobius.gameserver.model.spawns.Spawn;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.model.stats.functions.AbstractFunction;
import org.l2jmobius.gameserver.model.stats.functions.FuncTemplate;
import org.l2jmobius.gameserver.network.clientpackets.AbstractRefinePacket;

/**
 * The gear side of the item data for {@link LivingGear}: each item as a piece with its real stats, what each town's
 * shops sell and at what price, what else can be bought from other players, and the starter gear of each class. Built
 * lazily from the loaded item, buylist and spawn data, and cached.
 */
public class GearCatalog implements LivingGear.Items, ColdLife.GearShop
{
	private static final Logger LOGGER = Logger.getLogger(GearCatalog.class.getName());

	/** See {@link #setTypes()}. */
	private static volatile Map<Integer, String> _setTypes;

	/** A shop NPC this close to a town's arrival point or grocer counts as that town's shop. */
	private static final double TOWN_RADIUS = 10_000.0;

	private final Map<Integer, Optional<LivingGear.Piece>> _pieces = new ConcurrentHashMap<>();
	private final Map<String, List<LivingGear.Offer>> _offers = new ConcurrentHashMap<>();
	private volatile TradeBlock _tradeBlocked = (id, buyer) -> false;
	private volatile TradeBlock _orderable = (id, buyer) -> false;
	private volatile java.util.function.Function<String, Set<Integer>> _stockFirst = town -> Set.of(); // FPC-540: the gear other bots sell in a town
	private volatile int _tradePercent = 100; // FPC-540: GearTradePricePercent
	private final Map<String, List<LivingGear.Offer>> _wishOffers = new ConcurrentHashMap<>(); // per town, with GearTrade off
	private final Map<Integer, LivingGear.Fit> _fits = new ConcurrentHashMap<>();
	private volatile List<LivingGear.Piece> _tradePool;
	private volatile List<ShopList> _shopLists;
	private volatile int _filterVersion = Integer.MIN_VALUE; // the FakePlayerGearFilter version the caches below were built from
	private final boolean _trade;
	private final int _tierStep;
	private volatile Set<Integer> _couponWeapons = Set.of(); // Miss Queen's weapons: worn although some (the Traveler's Wand) are of the ETC type the gear filter leaves out

	/** A buylist with gear on it and where its merchants stand. */
	private record ShopList(List<Point> merchants, Map<Integer, Long> prices)
	{
	}

	/**
	 * @param trade whether gear no shop in a town sells can be bought as if from another player (see {@link #tradePrice})
	 * @param tierStep levels per gear tier
	 */
	public GearCatalog(boolean trade, int tierStep)
	{
		_trade = trade;
		_tierStep = tierStep;
	}

	/**
	 * Lets bots wear Miss Queen's coupon weapons, as players can: the Traveler's Wand is a weapon of the "ETC" type, which
	 * other gear never is.
	 * @param itemIds her weapons
	 */
	public void allowCouponWeapons(Set<Integer> itemIds)
	{
		_couponWeapons = (itemIds == null) ? Set.of() : Set.copyOf(itemIds);
		_couponWeapons.forEach(_pieces::remove); // built again with the exception
	}

	@Override
	public LivingGear.Items items()
	{
		return this;
	}

	@Override
	public Augments.Rules augments()
	{
		return AUGMENT_RULES;
	}

	/** The server's own augmentation rules and roll (RequestRefine, AbstractRefinePacket, AugmentationData), for a bot's weapon by item id. */
	private static final Augments.Rules AUGMENT_RULES = new Augments.Rules()
	{
		@Override
		public boolean augmentable(int weaponId)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(weaponId);
			return (item instanceof Weapon) && (item.getDuration() < 0) && AbstractRefinePacket.augmentable(item); // a shadow weapon has a duration (isValid checks the item's mana for real players)
		}

		@Override
		public int stoneLevel(int itemId)
		{
			return AbstractRefinePacket.lifeStonePlayerLevel(itemId);
		}

		@Override
		public int minStoneLevel(int weaponId)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(weaponId);
			return (item == null) ? 0 : AbstractRefinePacket.minLifeStonePlayerLevel(item.getCrystalType());
		}

		@Override
		public int gemstoneId(int weaponId)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(weaponId);
			return (item == null) ? 0 : AbstractRefinePacket.getGemStoneId(item.getCrystalType());
		}

		@Override
		public int gemstones(int weaponId)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(weaponId);
			return (item == null) ? 0 : AbstractRefinePacket.getGemStoneCount(item.getCrystalType(), 0); // the fee does not depend on the stone's grade
		}

		@Override
		public int roll(int stoneId, int weaponId)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(weaponId);
			return (item == null) ? 0 : AugmentationData.getInstance().generateRandomAugmentation(AbstractRefinePacket.lifeStoneLevel(stoneId), AbstractRefinePacket.lifeStoneGrade(stoneId), item.isMagicWeapon(), stoneId).getAugmentationId();
		}

		@Override
		public double[] bonus(int augmentId)
		{
			// shortcut: every augmentation option adds (the option data has no other function), and only these four stats are read by the cold fight model
			final double[] bonus = new double[4];
			for (Options option : options(augmentId))
			{
				for (FuncTemplate func : option.getFuncTemplates())
				{
					switch (func.getStat())
					{
						case POWER_ATTACK:
						{
							bonus[0] += func.getValue();
							break;
						}
						case MAGIC_ATTACK:
						{
							bonus[1] += func.getValue();
							break;
						}
						case POWER_DEFENCE:
						{
							bonus[2] += func.getValue();
							break;
						}
						case MAGIC_DEFENCE:
						{
							bonus[3] += func.getValue();
							break;
						}
						default:
						{
							break;
						}
					}
				}
			}
			return bonus;
		}

		@Override
		public String effect(int augmentId)
		{
			final List<String> parts = new ArrayList<>();
			for (Options option : options(augmentId))
			{
				for (FuncTemplate func : option.getFuncTemplates())
				{
					parts.add(func.getStat().getValue() + " +" + String.format(java.util.Locale.US, "%.1f", func.getValue()));
				}
				if (option.hasActiveSkill())
				{
					parts.add("active skill " + option.getActiveSkill().getName());
				}
				if (option.hasPassiveSkill())
				{
					parts.add("passive skill " + option.getPassiveSkill().getName());
				}
				option.getActivationSkills().forEach(holder -> parts.add("chance skill " + holder.getSkill().getName()));
			}
			return parts.isEmpty() ? "no effect found" : String.join(", ", parts);
		}

		/** The two options an augmentation id is made of (stat12 in the low 16 bits, stat34 above). */
		private List<Options> options(int augmentId)
		{
			final List<Options> options = new ArrayList<>(2);
			for (int id : new int[]
			{
				augmentId & 0xFFFF,
				augmentId >> 16
			})
			{
				final Options option = OptionData.getInstance().getOptions(id);
				if (option != null)
				{
					options.add(option);
				}
			}
			return options;
		}
	};

	@Override
	public int tierStep()
	{
		return _tierStep;
	}

	@Override
	public LivingGear.Piece piece(int itemId)
	{
		return _pieces.computeIfAbsent(itemId, id -> Optional.ofNullable(build(ItemData.getInstance().getTemplate(id)))).orElse(null);
	}

	@Override
	public boolean ability(int itemId)
	{
		return SoulCrystals.hasAbility(itemId);
	}

	@Override
	public boolean inSet(int chestId, int pieceId)
	{
		final ArmorSet set = ArmorSetData.getInstance().isArmorSet(chestId) ? ArmorSetData.getInstance().getSet(chestId) : null;
		return (set != null) && (set.getHead().contains(pieceId) || set.getGloves().contains(pieceId) || set.getFeet().contains(pieceId));
	}

	@Override
	public boolean setChest(int chestId)
	{
		return ArmorSetData.getInstance().isArmorSet(chestId);
	}

	/**
	 * The grand boss jewels (Earring of Antharas, Necklace of Valakas, Ring of Baium, Earring of Zaken, Ring of Queen Ant, Earring of Orfen, Ring of Core,
	 * Necklace of Frintezza). The gear allow-list leaves them out because they carry an item skill (no phantom pool may hand one to everybody), but a
	 * living bot that wins one in a raid, buys one from another bot or is given one wears it like a player would (FPC-694).
	 */
	public static final Set<Integer> BOSS_JEWELS = Set.of(6656, 6657, 6658, 6659, 6660, 6661, 6662, 8191);

	/**
	 * @param itemId an item
	 * @return whether a living bot may wear it when it drops or is for sale: gear the phantoms render safely on every race, and the grand boss jewels
	 */
	@Override
	public boolean wearable(int itemId)
	{
		final LivingGear.Piece piece = piece(itemId);
		return (piece != null) && (FakePlayerGearFilter.isPlayerGear(itemId) || BOSS_JEWELS.contains(itemId) || _couponWeapons.contains(itemId) || magicBook(ItemData.getInstance().getTemplate(itemId)) || (piece.shadow() && (shadowOriginal(piece) != null)));
	}

	/**
	 * The one-handed magic weapons of the "ETC" type a player buys at a magic shop (Tome of Blood, Divine Tome, Crucifix of
	 * Blessing and the like), which the gear filter leaves out as ETC weapons: an item a player can trade and get from a
	 * shop, a drop or an exchange, not an NPC's or an event's.
	 * @param item an item
	 * @return whether it is one
	 */
	private static boolean magicBook(ItemTemplate item)
	{
		return (item instanceof Weapon weapon) && (weapon.getItemType() == WeaponType.ETC) && item.isMagicWeapon() && (item.getBodyPart() == BodyPart.R_HAND) && item.isTradeable() && !item.isForNpc() && !item.getName().contains("(Event)") && !FakePlayerGearFilter.isNotPlayerWeapon(item) && FakePlayerGearFilter.isObtainable(item.getId());
	}

	private static volatile GearRules.Armor ARMOR = GearRules.NO_TABLE;

	/**
	 * Reads the armor table the gear rules rank chests by (armor_ranks.tsv); the sets come from the server's armor sets.
	 * @param file the table, or null or blank for none (chests are then weighed by their P.Def)
	 */
	public static void loadArmorTable(String file)
	{
		GearRules.Armor table = GearRules.NO_TABLE;
		if ((file != null) && !file.isBlank())
		{
			try
			{
				table = GearRules.table(java.nio.file.Files.readAllLines(java.nio.file.Path.of(file), java.nio.charset.StandardCharsets.UTF_8), GearCatalog::setParts);
			}
			catch (Exception e)
			{
				LOGGER.warning("LivingPopulation: could not read the armor table " + file + ": " + e.getMessage());
			}
		}
		ARMOR = table;
	}

	private static final Map<Integer, Set<Integer>> SET_PARTS = new ConcurrentHashMap<>();

	/** @return the legs, head, gloves and feet of the armor set this chest starts (empty when it starts none) */
	private static Set<Integer> setParts(int chestId)
	{
		return SET_PARTS.computeIfAbsent(chestId, GearCatalog::readSet);
	}

	private static Set<Integer> readSet(int chestId)
	{
		final org.l2jmobius.gameserver.data.holders.ArmorSet set = org.l2jmobius.gameserver.data.xml.ArmorSetData.getInstance().getSet(chestId);
		if (set == null)
		{
			return Set.of();
		}
		final Set<Integer> parts = new HashSet<>();
		parts.addAll(set.getLegs());
		parts.addAll(set.getHead());
		parts.addAll(set.getGloves());
		parts.addAll(set.getFeet());
		return Set.copyOf(parts);
	}

	@Override
	public GearRules.Armor armor()
	{
		return ARMOR;
	}

	@Override
	public boolean ready()
	{
		return FakePlayerGearFilter.isReady();
	}

	@Override
	public int gearVersion()
	{
		return FakePlayerGearFilter.getVersion();
	}

	@Override
	public boolean notPlayerWeapon(int itemId)
	{
		return FakePlayerGearFilter.isNotPlayerWeapon(ItemData.getInstance().getTemplate(itemId));
	}

	@Override
	public int shadowMinutes(int itemId)
	{
		final LivingGear.Piece piece = piece(itemId);
		return ((piece != null) && piece.shadow()) ? ItemData.getInstance().getTemplate(itemId).getDuration() : 0;
	}

	/**
	 * @param itemId a normal weapon
	 * @return the shadow copy of it a weapon merchant sells, or 0 when none does
	 */
	public int shadowCopy(int itemId)
	{
		for (ShopList list : shopLists())
		{
			for (int id : list.prices().keySet())
			{
				final LivingGear.Piece piece = piece(id);
				final ItemTemplate original = ((piece == null) || !piece.shadow()) ? null : shadowOriginal(piece);
				if ((original != null) && (original.getId() == itemId))
				{
					return id;
				}
			}
		}
		return 0;
	}

	private volatile List<MammonRules.Unseal> _unseals;
	private volatile List<MammonRules.Good> _goods;

	/** @return the Blacksmith of Mammon's unsealings, read from his multisell lists once (a sealed piece and Ancient Adena for the same piece unsealed) */
	@Override
	public List<MammonRules.Unseal> unseals()
	{
		List<MammonRules.Unseal> out = _unseals;
		if (out == null)
		{
			final List<MammonRules.Unseal> read = new ArrayList<>();
			for (ListContainer list : MultisellData.getInstance().getLists())
			{
				if ((list.getNpcsAllowed() == null) || !list.getNpcsAllowed().contains(MammonRules.BLACKSMITH))
				{
					continue;
				}
				for (Entry entry : list.getEntries())
				{
					// A sealed piece and Ancient Adena for the piece unsealed; the list that puts a seal back (its product is a sealed piece) is left out.
					if ((entry.getIngredients().size() != 2) || (entry.getProducts().size() != 1) || (entry.getIngredients().get(1).getItemId() != SevenSignsRules.ANCIENT_ADENA) || !sealed(entry.getIngredients().get(0).getItemId()) || sealed(entry.getProducts().get(0).getItemId()))
					{
						continue;
					}
					read.add(new MammonRules.Unseal(entry.getIngredients().get(0).getItemId(), entry.getProducts().get(0).getItemId(), entry.getIngredients().get(1).getItemCount()));
				}
			}
			out = List.copyOf(read);
			_unseals = out;
		}
		return out;
	}

	private static boolean sealed(int itemId)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		return (item != null) && item.getName().startsWith("Sealed ");
	}

	/** @return what the Merchant of Mammon sells, read from his multisell once (Ancient Adena, and Blank Scrolls for the scrolls) */
	@Override
	public List<MammonRules.Good> merchantGoods()
	{
		List<MammonRules.Good> out = _goods;
		if (out == null)
		{
			final List<MammonRules.Good> read = new ArrayList<>();
			for (ListContainer list : MultisellData.getInstance().getLists())
			{
				if ((list.getNpcsAllowed() == null) || !list.getNpcsAllowed().contains(MammonRules.MERCHANT))
				{
					continue;
				}
				for (Entry entry : list.getEntries())
				{
					if (entry.getProducts().size() != 1)
					{
						continue;
					}
					long aa = 0L;
					long extra = 0L;
					for (org.l2jmobius.gameserver.model.multisell.Ingredient part : entry.getIngredients())
					{
						final ItemTemplate item = ItemData.getInstance().getTemplate(part.getItemId());
						if (part.getItemId() == SevenSignsRules.ANCIENT_ADENA)
						{
							aa += part.getItemCount();
						}
						else
						{
							extra += (long) part.getItemCount() * ((item == null) ? 0L : item.getReferencePrice());
						}
					}
					final ItemTemplate product = ItemData.getInstance().getTemplate(entry.getProducts().get(0).getItemId());
					if (product != null)
					{
						read.add(new MammonRules.Good(product.getId(), product.getName(), aa, extra, product.getReferencePrice()));
					}
				}
			}
			out = List.copyOf(read);
			_goods = out;
		}
		return out;
	}

	@Override
	public long ancientAdenaPrice()
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(SevenSignsRules.ANCIENT_ADENA);
		return (item == null) ? 0L : Math.max(0L, item.getReferencePrice());
	}

	/**
	 * The rule behind the live body's {@code canEquip} (PhantomManager): the item is equipable and its own equip conditions pass. Every condition on the Blacksmith's
	 * products but a clan rank is all five races, which any living body meets, so a piece with no clan rank gate is worn by the body, and one with a gate (PlayerGearRules.CLAN_RANK_GEAR, the Clan Oath and Apella pieces) is not.
	 */
	@Override
	public boolean bodyCanEquip(int itemId)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		return (item != null) && item.isEquipable() && !org.l2jmobius.gameserver.managers.PlayerGearRules.CLAN_RANK_GEAR.contains(itemId);
	}

	/** @return whether the bot economy already buys this item: a shot, a potion or a recipe (gear is judged by what wearing it gains) */
	@Override
	public boolean mammonWanted(int itemId)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		if (item == null)
		{
			return false;
		}
		final org.l2jmobius.gameserver.model.item.type.ActionType action = item.getDefaultAction();
		return (item.getItemType() == org.l2jmobius.gameserver.model.item.type.EtcItemType.POTION) || (item.getItemType() == org.l2jmobius.gameserver.model.item.type.EtcItemType.RECIPE) || (action == org.l2jmobius.gameserver.model.item.type.ActionType.SOULSHOT) || (action == org.l2jmobius.gameserver.model.item.type.ActionType.SPIRITSHOT);
	}

	/** The shadow weapons each town's exchange gives, by town and coupon. */
	private final Map<String, List<LivingGear.Piece>> _exchanges = new ConcurrentHashMap<>();
	private final Map<String, ArmorRules.Graph> _graphs = new ConcurrentHashMap<>(); // the no grade armor exchange chains: per town name, "" for every town's together

	/**
	 * Drops every cache built from the gear allow-list, the shop lists or the spawns when FakePlayerGearFilter has been invalidated
	 * since (a reload of npcs, buylists, multisells, recipes or spawns), so offers are rebuilt from the current data.
	 */
	private void syncFilter()
	{
		final int version = FakePlayerGearFilter.getVersion();
		if (version == _filterVersion)
		{
			return;
		}
		synchronized (this)
		{
			if (version != _filterVersion)
			{
				_pieces.clear(); // built from item templates, which an item reload replaces
				_fits.clear();
				_offers.clear();
				_wishOffers.clear();
				_exchanges.clear();
				_graphs.clear();
				_tradePool = null;
				_smithings = null;
				_unseals = null;
				_goods = null;
				_shopLists = null;
				_vendorPrices = null;
				_filterVersion = version;
			}
		}
	}

	/** The multisell of the weapon, armor and accessory merchants that exchanges a no grade piece and adena for the next one. */
	private static final int NG_EXCHANGE_LIST = 3;

	private static volatile ArmorRules.Targets TARGETS;

	/**
	 * Reads the D grade armor and jewelry targets (gear_targets.tsv).
	 * @param file the table, or null or blank for none (a D grade bot then buys no armor by them)
	 */
	public static void loadTargets(String file)
	{
		ArmorRules.Targets table = null;
		if ((file != null) && !file.isBlank())
		{
			try
			{
				table = ArmorRules.Targets.parse(java.nio.file.Files.readAllLines(java.nio.file.Path.of(file), java.nio.charset.StandardCharsets.UTF_8));
			}
			catch (Exception e)
			{
				LOGGER.severe("LivingPopulation: could not read the gear targets " + file + " (" + e.getMessage() + "); D grade bots shop by the older rule until it is fixed.");
			}
		}
		TARGETS = table;
	}

	@Override
	public ArmorRules.Targets armorTargets()
	{
		return TARGETS;
	}

	/**
	 * The no grade armor and jewelry exchange chains (multisell 3), read once per town: a piece and adena for the next piece up. Weapons are left out
	 * (the weapon rules decide them).
	 * @param town the town whose exchange merchants are meant, or null for every town's (the price caps use that one)
	 * @return the chains, with the lowest NPC shop price behind each piece
	 */
	@Override
	public ArmorRules.Graph exchangeGraph(Town town)
	{
		syncFilter();
		return ready() ? _graphs.computeIfAbsent((town == null) ? "" : town.name(), name -> buildGraph(town)) : buildGraph(town); // not kept while the allow-list is still loading
	}

	private ArmorRules.Graph buildGraph(Town town)
	{
		final List<ArmorRules.Exchange> found = new ArrayList<>();
		for (ListContainer list : MultisellData.getInstance().getLists())
		{
			if ((list.getListId() != NG_EXCHANGE_LIST) || (list.getNpcsAllowed() == null) || ((town != null) && !near(merchantSpots(list.getNpcsAllowed()), town)))
			{
				continue;
			}
			for (Entry entry : list.getEntries())
			{
				if ((entry.getIngredients().size() != 2) || (entry.getProducts().size() != 1))
				{
					continue;
				}
				final int first = entry.getIngredients().get(0).getItemId();
				final int second = entry.getIngredients().get(1).getItemId();
				final int from = (second == 57) ? first : second;
				final long adena = entry.getIngredients().get((second == 57) ? 1 : 0).getItemCount();
				final int to = entry.getProducts().get(0).getItemId();
				final LivingGear.Piece piece = piece(from);
				if (((first != 57) && (second != 57)) || (piece == null) || (piece.kind() == LivingGear.Kind.WEAPON) || (piece.grade() != 0) || !wearable(to) || (piece(to).kind() == LivingGear.Kind.WEAPON))
				{
					continue;
				}
				found.add(new ArmorRules.Exchange(from, to, adena));
			}
		}
		return new ArmorRules.Graph(found, this::vendorPrice);
	}

	/** @return what a no grade armor or jewelry piece costs through the NPC shops and the exchange (the dearest a second-hand one may be priced), 0 for any other piece */
	public long exchangeCost(int itemId)
	{
		final ArmorRules.Graph graph = exchangeGraph(null);
		return graph.has(itemId) ? graph.cost(itemId) : 0L;
	}

	/** @return what a second-hand price of a piece comes to once held to the NPC route's cost (no grade armor and jewelry in the exchange chains; anything else unchanged) */
	public long capSecondHand(int itemId, long price)
	{
		return exchangeGraph(null).cap(itemId, price);
	}

	@Override
	public List<LivingGear.Piece> exchange(Town town, int couponId)
	{
		syncFilter();
		if (town == null)
		{
			return List.of();
		}
		return _exchanges.computeIfAbsent(town.name() + ":" + couponId, key ->
		{
			final List<LivingGear.Piece> weapons = new ArrayList<>();
			for (ListContainer list : MultisellData.getInstance().getLists())
			{
				if ((list.getNpcsAllowed() == null) || !near(merchantSpots(list.getNpcsAllowed()), town))
				{
					continue;
				}
				for (Entry entry : list.getEntries())
				{
					// One coupon for one piece (the ShadowWeapons multisells, 306893001 to 306893003).
					if ((entry.getIngredients().size() != 1) || (entry.getProducts().size() != 1) || (entry.getIngredients().get(0).getItemId() != couponId) || (entry.getIngredients().get(0).getItemCount() != 1))
					{
						continue;
					}
					final int itemId = entry.getProducts().get(0).getItemId();
					final LivingGear.Piece piece = wearable(itemId) ? piece(itemId) : null;
					if ((piece != null) && !weapons.contains(piece))
					{
						weapons.add(piece);
					}
				}
			}
			return List.copyOf(weapons);
		});
	}

	/**
	 * @param shadow a shadow item
	 * @return the normal item it copies (same name and grade, gear the phantoms render safely), or null when there is none
	 */
	private ItemTemplate shadowOriginal(LivingGear.Piece shadow)
	{
		final String name = shadow.name().substring("Shadow Item:".length()).trim();
		for (ItemTemplate item : ItemData.getInstance().getAllItems())
		{
			if ((item != null) && item.getName().equals(name) && (item.getCrystalType().ordinal() == shadow.grade()) && item.isTradeable() && (FakePlayerGearFilter.isPlayerGear(item) || magicBook(item)))
			{
				return item;
			}
		}
		return null;
	}

	/**
	 * @param blocked the pieces not sold "from another player" (those a bot crafter can make, with GearTradeCraftable off):
	 *            a hunter orders them from the crafters instead
	 */
	public void setTradeBlocked(TradeBlock blocked)
	{
		_tradeBlocked = (blocked == null) ? ((id, buyer) -> false) : blocked;
	}

	/**
	 * Stock first (FPC-540): a piece that other bots sell in a town (their listings, the trader's stock) is not offered there
	 * "from another player" as well, so the bot buys theirs and pays them.
	 * @param stock town name to the pieces on sale in its stock (an empty set when the switch is off)
	 */
	public void setStockFirst(java.util.function.Function<String, Set<Integer>> stock)
	{
		_stockFirst = (stock == null) ? (town -> Set.of()) : stock;
	}

	/**
	 * @param percent GearTradePricePercent: what a piece bought "from another player" costs, in percent of its reference
	 *            price (100 = the reference price, as before FPC-540)
	 */
	public void setTradePricePercent(int percent)
	{
		final int clamped = Math.max(1, percent);
		if (clamped != _tradePercent)
		{
			_tradePercent = clamped;
			_offers.clear(); // built again at the new price
		}
	}

	/** Whether a piece is held back from GearTrade for a buyer. */
	@FunctionalInterface
	public interface TradeBlock
	{
		/**
		 * @param itemId the piece
		 * @param buyer the bot buying, or {@link GearCatalog#NO_BUYER}
		 * @return whether it may not buy it "from another player"
		 */
		boolean blocked(int itemId, long buyer);
	}

	/** No particular buyer: whatever is held back for anyone is held back. */
	public static final long NO_BUYER = Long.MIN_VALUE;

	/**
	 * What a bot pays for a piece of gear no shop in its town sells, as if it bought it from another player: the item's
	 * reference price. This is a stand-in for a real market until bots trade with each other; change it here (or turn it
	 * off with GearTrade) when the player and bot economy is reworked.
	 * @param item the item
	 * @return the price
	 */
	public static long tradePrice(ItemTemplate item)
	{
		return Math.max(0L, item.getReferencePrice());
	}

	/**
	 * @param classId a class
	 * @return what it wears
	 */
	@Override
	public LivingGear.Fit fit(int classId)
	{
		return _fits.computeIfAbsent(classId, id -> PhantomManager.livingFit(PlayerClass.getPlayerClass(id)));
	}

	/**
	 * What a bot can buy in a town: what that town's merchants sell at their price, and, with trade on, every other piece
	 * of player gear at its {@link #tradePrice}. Cached per town.
	 * @param town the town
	 * @return the offers
	 */
	@Override
	public List<LivingGear.Offer> offers(Town town)
	{
		return offers(town, NO_BUYER);
	}

	@Override
	public List<LivingGear.Offer> offers(Town town, long buyer)
	{
		syncFilter();
		final List<LivingGear.Offer> all = (town == null) ? tradeOffers(Map.of()) : townOffers(town);
		final TradeBlock blocked = _tradeBlocked;
		final boolean autopilot = (buyer < 0L) && (buyer != NO_BUYER) && (ColdLife._gearRules == null); // an autopilot row has no second-hand offers without GearRules, so the stock hides nothing from it
		final Set<Integer> stocked = ((town == null) || autopilot) ? Set.of() : _stockFirst.apply(town.name());
		final List<LivingGear.Offer> open = new ArrayList<>(all.size());
		for (LivingGear.Offer offer : all)
		{
			if (offer.shop() || (!blocked.blocked(offer.piece().itemId(), buyer) && !stocked.contains(offer.piece().itemId())))
			{
				open.add(offer);
			}
		}
		return open;
	}

	/**
	 * Everything {@link #offers} would sell with nothing held back: a hunter may still wish for a piece the crafters make,
	 * and orders it from them.
	 */
	@Override
	public List<LivingGear.Offer> wishable(Town town)
	{
		return wishable(town, NO_BUYER);
	}

	/**
	 * With GearTrade off nothing is bought "from another player", but a piece a bot crafter other than this buyer could take
	 * an order for now is still wished for (and ordered), valued at its reference price. A piece nobody can make for it is
	 * not, so no bot holds money back or farms for it.
	 */
	@Override
	public List<LivingGear.Offer> wishable(Town town, long buyer)
	{
		final List<LivingGear.Offer> base = (town == null) ? tradeOffers(Map.of()) : townOffers(town);
		if (_trade)
		{
			return base;
		}
		final TradeBlock orderable = _orderable;
		final List<LivingGear.Offer> offers = new ArrayList<>(base);
		for (LivingGear.Offer offer : unsold(town, base))
		{
			if (orderable.blocked(offer.piece().itemId(), buyer)) // here: true = some other crafter can make it
			{
				offers.add(offer);
			}
		}
		return offers;
	}

	/** @return the pieces of player gear the town's shops do not sell, at their reference price (cached per town) */
	private List<LivingGear.Offer> unsold(Town town, List<LivingGear.Offer> base)
	{
		if (!ready())
		{
			return unsoldIn(base); // the allow-list is still loading: offers built now are not kept
		}
		return _wishOffers.computeIfAbsent((town == null) ? "" : town.name(), name -> unsoldIn(base));
	}

	private List<LivingGear.Offer> unsoldIn(List<LivingGear.Offer> base)
	{
		final Set<Integer> listed = new HashSet<>();
		base.forEach(offer -> listed.add(offer.piece().itemId()));
		final List<LivingGear.Offer> offers = new ArrayList<>();
		for (LivingGear.Piece piece : tradePool())
		{
			if (!listed.contains(piece.itemId()))
			{
				final long price = tradePrice(ItemData.getInstance().getTemplate(piece.itemId()));
				offers.add(new LivingGear.Offer(piece, (price <= 0L) ? price : capSecondHand(piece.itemId(), price), false));
			}
		}
		return List.copyOf(offers);
	}

	private static final int DUAL_STAMP = 5126;
	private volatile List<LivingGear.Smithing> _smithings; // built on first use

	/**
	 * @return every blacksmith exchange of two swords for a dual sword the bots may wear, from the multisells (the town
	 *         blacksmiths' D to B lists and the Blacksmith of Mammon's A and S ones); an exchange of a dual for a dual is left out
	 */
	@Override
	public List<LivingGear.Smithing> smithings()
	{
		List<LivingGear.Smithing> all = _smithings;
		if (all != null)
		{
			return all;
		}
		final Set<LivingGear.Smithing> found = new java.util.LinkedHashSet<>();
		for (org.l2jmobius.gameserver.model.multisell.ListContainer list : org.l2jmobius.gameserver.data.xml.MultisellData.getInstance().getLists())
		{
			for (org.l2jmobius.gameserver.model.multisell.Entry exchange : list.getEntries())
			{
				if (exchange.getProducts().size() != 1)
				{
					continue;
				}
				final int productId = exchange.getProducts().get(0).getItemId();
				final LivingGear.Piece piece = piece(productId);
				if ((piece == null) || piece.shadow() || !wearable(productId) || !(ItemData.getInstance().getTemplate(productId) instanceof Weapon dual) || (dual.getItemType() != WeaponType.DUAL))
				{
					continue;
				}
				final List<Integer> parts = new ArrayList<>();
				final Map<Integer, Long> items = new HashMap<>();
				long adena = 0L;
				long ancient = 0L;
				int stamps = 0;
				boolean ok = true;
				for (org.l2jmobius.gameserver.model.multisell.Ingredient part : exchange.getIngredients())
				{
					final int id = part.getItemId();
					final ItemTemplate item = ItemData.getInstance().getTemplate(id);
					if (id == 57)
					{
						adena += part.getItemCount();
					}
					else if (id == SevenSignsRules.ANCIENT_ADENA)
					{
						ancient += part.getItemCount();
					}
					else if (id == DUAL_STAMP)
					{
						stamps += (int) part.getItemCount();
					}
					else if ((item instanceof Weapon sword) && (sword.getItemType() != WeaponType.DUAL))
					{
						for (long n = 0; n < part.getItemCount(); n++)
						{
							parts.add(id);
						}
					}
					else if ((item != null) && !(item instanceof Weapon) && (item.getReferencePrice() > 0))
					{
						items.merge(id, (long) part.getItemCount(), Long::sum);
					}
					else
					{
						ok = false; // a dual given for a dual, or an item with no price
						break;
					}
				}
				if (ok && (parts.size() == 2))
				{
					found.add(new LivingGear.Smithing(productId, List.copyOf(parts), Map.copyOf(items), adena, ancient, stamps));
				}
			}
		}
		all = List.copyOf(found);
		if (!all.isEmpty())
		{
			_smithings = all; // not cached while the multisells are not loaded yet
		}
		return all;
	}

	/** @param orderable (piece, buyer) -> whether a bot crafter other than the buyer could take an order for it now */
	public void setOrderable(TradeBlock orderable)
	{
		_orderable = (orderable == null) ? ((id, buyer) -> false) : orderable;
	}

	private List<LivingGear.Offer> townOffers(Town town)
	{
		syncFilter();
		if (!ready())
		{
			return offersIn(town); // the allow-list is still loading: offers built now are not kept
		}
		return _offers.computeIfAbsent(town.name(), name -> offersIn(town));
	}

	private List<LivingGear.Offer> offersIn(Town town)
	{
		final String name = town.name();
		final Map<Integer, Long> sold = new HashMap<>();
		for (ShopList list : shopLists())
		{
			if (near(list.merchants(), town))
			{
				for (Map.Entry<Integer, Long> entry : list.prices().entrySet())
				{
					sold.merge(entry.getKey(), entry.getValue(), Math::min);
				}
			}
		}
		final List<LivingGear.Offer> offers = new ArrayList<>();
		for (Map.Entry<Integer, Long> entry : sold.entrySet())
		{
			final LivingGear.Piece piece = piece(entry.getKey());
			if (piece != null)
			{
				offers.add(new LivingGear.Offer(piece, entry.getValue(), true));
			}
		}
		final List<LivingGear.Offer> traded = tradeOffers(sold);
		offers.addAll(traded);
		if (ready())
		{
			LOGGER.info("LivingPopulation: " + name + " sells " + (offers.size() - traded.size()) + " gear pieces" + (_trade ? (", and " + traded.size() + " more can be bought from players") : ""));
		}
		return List.copyOf(offers);
	}

	/**
	 * The gear a new character of this class starts with (its base class's, for a class that has changed).
	 * @param classId the class
	 * @return the gear
	 */
	public Map<LivingGear.Slot, Integer> starter(int classId)
	{
		PlayerClass playerClass = PlayerClass.getPlayerClass(classId);
		while (playerClass != null)
		{
			final Collection<InitialEquipment> equipment = InitialEquipmentData.getInstance().getClassEquipment(playerClass);
			if ((equipment != null) && !equipment.isEmpty())
			{
				final List<Integer> ids = new ArrayList<>();
				for (InitialEquipment item : equipment)
				{
					if (item.isEquipped())
					{
						ids.add(item.getId());
					}
				}
				return LivingGear.assign(ids, this);
			}
			playerClass = playerClass.getParent();
		}
		return new EnumMap<>(LivingGear.Slot.class);
	}

	/**
	 * A full set of one grade for a class, the best of that grade in every slot, as a bot from before gear was kept per
	 * slot is given for the gear tier it had bought.
	 * @param classId the class
	 * @param grade the grade (0 to 5)
	 * @return the gear
	 */
	public Map<LivingGear.Slot, Integer> kit(int classId, int grade)
	{
		final LivingGear.Fit fit = fit(classId);
		return kit(fit, grade, GearRules.wearer(classId, fit, ClassPath.tank(classId)));
	}

	/**
	 * A full set of one grade for what a class wears: the best weapon of that grade, the armor the gear rules would pick
	 * with an open purse (the chest the armor table ranks first for its role, the rest of that chest's set, the best
	 * shield), and the best jewelry. Without the table, or at no grade, the armor is the best P.Def in every slot.
	 * @param fit what it wears
	 * @param grade the grade (0 to 5)
	 * @param wearer its role for the armor table, or null for the best P.Def in every slot
	 * @return the gear, empty while the item data is not ready
	 */
	public Map<LivingGear.Slot, Integer> kit(LivingGear.Fit fit, int grade, GearRules.Wearer wearer)
	{
		final List<LivingGear.Offer> pool = new ArrayList<>();
		LivingGear.Piece weapon = null;
		for (LivingGear.Piece piece : tradePool())
		{
			if (piece.grade() != grade)
			{
				continue;
			}
			pool.add(new LivingGear.Offer(piece, 1L, true)); // a price above 0: the shopping rule skips free offers
			if ((piece.kind() == LivingGear.Kind.WEAPON) && LivingGear.fits(piece, fit) && ((weapon == null) || (LivingGear.score(piece, fit) > LivingGear.score(weapon, fit))))
			{
				weapon = piece;
			}
		}
		final Map<LivingGear.Slot, Integer> gear = new EnumMap<>(LivingGear.Slot.class);
		// The weapon is picked here: the shopping rule leaves normal C and B weapons to shadow ones from level 40, and
		// shadow weapons are not in the trade pool, so a C or B set would come without one.
		if (weapon != null)
		{
			gear.put(LivingGear.Slot.WEAPON, weapon.itemId());
		}
		if (wearer != null)
		{
			// The armor by the gear rules at the grade's first level, with the weapon and jewelry left alone; then the jewelry.
			final java.util.EnumSet<LivingGear.Slot> notArmor = java.util.EnumSet.of(LivingGear.Slot.WEAPON, LivingGear.Slot.NECK, LivingGear.Slot.EAR1, LivingGear.Slot.EAR2, LivingGear.Slot.RING1, LivingGear.Slot.RING2);
			GearRules.basket(gear, fit, wearer, LivingGear.gradeLevel(grade), Long.MAX_VALUE / 4L, pool, this, notArmor, new GearRules.Params(1.0, 0, 1.0, 3), ARMOR, id -> 0L);
			final java.util.EnumSet<LivingGear.Slot> armorDone = java.util.EnumSet.complementOf(java.util.EnumSet.of(LivingGear.Slot.NECK, LivingGear.Slot.EAR1, LivingGear.Slot.EAR2, LivingGear.Slot.RING1, LivingGear.Slot.RING2));
			LivingGear.shop(gear, GearRules.wornFit(gear, fit, wearer, LivingGear.gradeLevel(grade), this, ARMOR), 80, Long.MAX_VALUE, pool, this, armorDone);
			return gear;
		}
		LivingGear.shop(gear, fit, 80, Long.MAX_VALUE, pool, this, java.util.EnumSet.of(LivingGear.Slot.WEAPON));
		return gear;
	}

	private List<LivingGear.Offer> tradeOffers(Map<Integer, Long> sold)
	{
		final List<LivingGear.Offer> offers = new ArrayList<>();
		if (!_trade)
		{
			return offers;
		}
		for (LivingGear.Piece piece : tradePool())
		{
			if (!sold.containsKey(piece.itemId()))
			{
				final long price = tradePrice(ItemData.getInstance().getTemplate(piece.itemId()));
				final long asked = ((_tradePercent == 100) || (price <= 0L)) ? price : Math.max(1L, (price / 100L) * _tradePercent + ((price % 100L) * _tradePercent) / 100L); // GearTradePricePercent (FPC-540)
				offers.add(new LivingGear.Offer(piece, (asked <= 0L) ? asked : capSecondHand(piece.itemId(), asked), false)); // a no grade piece costs no more than the exchange route
			}
		}
		return offers;
	}

	/** Every piece of player gear that has a price. */
	private List<LivingGear.Piece> tradePool()
	{
		syncFilter();
		List<LivingGear.Piece> pool = _tradePool;
		if (pool != null)
		{
			return pool;
		}
		pool = new ArrayList<>();
		for (ItemTemplate item : ItemData.getInstance().getAllItems())
		{
			if ((item == null) || !item.isTradeable() || (item.getReferencePrice() <= 0) || !FakePlayerGearFilter.isPlayerGear(item))
			{
				continue;
			}
			final LivingGear.Piece piece = piece(item.getId());
			if (piece != null)
			{
				pool.add(piece);
			}
		}
		pool = List.copyOf(pool);
		if (!pool.isEmpty())
		{
			_tradePool = pool; // only cached once the gear allow-list is loaded
		}
		return pool;
	}

	private volatile Map<Integer, Long> _vendorPrices;

	/** @return the buylists bots may use: every list except those whose xml says bots="false" */
	static List<BuyListHolder> botLists(Collection<BuyListHolder> all)
	{
		final List<BuyListHolder> out = new ArrayList<>();
		for (BuyListHolder holder : all)
		{
			if (holder.isBotsAllowed())
			{
				out.add(holder);
			}
		}
		return out;
	}

	/**
	 * @param itemId any item
	 * @return the lowest price a town vendor sells it at (the buylists whose merchants stand in the world), or 0 when none does
	 */
	public long vendorPrice(int itemId)
	{
		syncFilter();
		Map<Integer, Long> prices = _vendorPrices;
		if (prices == null)
		{
			prices = new HashMap<>();
			for (BuyListHolder holder : botLists(BuyListData.getInstance().getBuyLists()))
			{
				if ((holder.getNpcsAllowed() == null) || merchantSpots(holder.getNpcsAllowed()).isEmpty())
				{
					continue;
				}
				for (Product product : holder.getProducts())
				{
					if (product.getPrice() > 0)
					{
						prices.merge(product.getItemId(), (long) product.getPrice(), Math::min);
					}
				}
			}
			_vendorPrices = prices = Map.copyOf(prices);
		}
		return prices.getOrDefault(itemId, 0L);
	}

	/**
	 * @param town a town
	 * @param weapons true for the merchants that sell weapons, false for those that sell armor, shields and jewelry
	 * @return where those merchants of the town stand (their spawn spots)
	 */
	@Override
	public List<Point> merchantsSelling(Town town, boolean weapons)
	{
		final List<Point> out = new ArrayList<>();
		for (ShopList list : shopLists())
		{
			if (!near(list.merchants(), town))
			{
				continue;
			}
			boolean sells = false;
			for (int itemId : list.prices().keySet())
			{
				final LivingGear.Piece piece = piece(itemId);
				sells |= (piece != null) && ((piece.kind() == LivingGear.Kind.WEAPON) == weapons);
			}
			if (sells)
			{
				for (Point merchant : list.merchants())
				{
					if (!out.contains(merchant) && (close(merchant, town.arrival()) || close(merchant, town.grocer())))
					{
						out.add(merchant);
					}
				}
			}
		}
		return out;
	}

	/** The buylists that sell gear (as loaded: stock, custom and module lists), with the spots their merchants stand at. */
	private List<ShopList> shopLists()
	{
		syncFilter();
		List<ShopList> lists = _shopLists;
		if (lists != null)
		{
			return lists;
		}
		lists = new ArrayList<>();
		for (BuyListHolder holder : botLists(BuyListData.getInstance().getBuyLists()))
		{
			if (holder.getNpcsAllowed() == null)
			{
				continue;
			}
			final Map<Integer, Long> prices = new HashMap<>();
			for (Product product : holder.getProducts())
			{
				if (wearable(product.getItemId())) // the render-safety filter applies to shop gear as well as drops
				{
					prices.put(product.getItemId(), (long) product.getPrice());
				}
			}
			if (prices.isEmpty())
			{
				continue;
			}
			final List<Point> merchants = merchantSpots(holder.getNpcsAllowed());
			if (!merchants.isEmpty())
			{
				lists.add(new ShopList(merchants, prices));
			}
		}
		// Multisell lists that trade adena for a single piece of gear: the shadow weapons the weapon merchants sell.
		for (ListContainer list : MultisellData.getInstance().getLists())
		{
			if (list.getNpcsAllowed() == null)
			{
				continue;
			}
			final Map<Integer, Long> prices = new HashMap<>();
			for (Entry entry : list.getEntries())
			{
				if ((entry.getIngredients().size() != 1) || (entry.getProducts().size() != 1) || (entry.getIngredients().get(0).getItemId() != Inventory.ADENA_ID))
				{
					continue;
				}
				final int itemId = entry.getProducts().get(0).getItemId();
				if (wearable(itemId))
				{
					prices.put(itemId, (long) entry.getIngredients().get(0).getItemCount());
				}
			}
			final List<Point> merchants = merchantSpots(list.getNpcsAllowed());
			if (!prices.isEmpty() && !merchants.isEmpty())
			{
				lists.add(new ShopList(merchants, prices));
			}
		}
		lists = List.copyOf(lists);
		if (ready())
		{
			_shopLists = lists; // kept only once the spawns and the allow-list are loaded
		}
		return lists;
	}

	/** Where these shop NPCs stand (castle, fortress and clan hall NPCs are left out: not a town shop anyone can use). */
	private static List<Point> merchantSpots(Collection<Integer> npcIds)
	{
		final List<Point> merchants = new ArrayList<>();
		for (int npcId : npcIds)
		{
			if (!PlayerGearRules.merchantInWorld(npcId, true) || !FakePlayerGearFilter.isBaseGameNpc(npcId))
			{
				continue; // a castle, fortress or clan hall npc, or a module's merchant such as GM Shop Full (FPC-477)
			}
			for (Spawn spawn : SpawnTable.getInstance().getSpawns(npcId))
			{
				merchants.add(new Point(spawn.getX(), spawn.getY(), spawn.getZ()));
			}
		}
		return merchants;
	}

	private static boolean near(List<Point> merchants, Town town)
	{
		for (Point merchant : merchants)
		{
			if (close(merchant, town.arrival()) || close(merchant, town.grocer()))
			{
				return true;
			}
		}
		return false;
	}

	private static boolean close(Point a, Point b)
	{
		return (b != null) && (Math.hypot(a.x() - b.x(), a.y() - b.y()) <= TOWN_RADIUS);
	}

	/**
	 * The armor type a helmet, gloves or boots belongs to, taken from the chest of each armor set it is part of (several
	 * types joined by '|' when sets of different types share it). Items in no set are missing. Built once.
	 * @return item id to set types
	 */
	private static Map<Integer, String> setTypes()
	{
		Map<Integer, String> types = _setTypes;
		if (types != null)
		{
			return types;
		}
		final Map<Integer, java.util.Set<String>> found = new HashMap<>();
		final ArmorSetData sets = ArmorSetData.getInstance();
		final int size = ItemData.getInstance().getArraySize();
		for (int chestId = 0; chestId < size; chestId++)
		{
			final ArmorSet set = sets.isArmorSet(chestId) ? sets.getSet(chestId) : null;
			if ((set == null) || !(ItemData.getInstance().getTemplate(chestId) instanceof Armor chest))
			{
				continue;
			}
			final String chestType = chest.getItemType().name();
			for (List<Integer> pieces : List.of(set.getHead(), set.getGloves(), set.getFeet()))
			{
				for (int pieceId : pieces)
				{
					found.computeIfAbsent(pieceId, id -> new java.util.TreeSet<>()).add(chestType);
				}
			}
		}
		types = new HashMap<>();
		for (Map.Entry<Integer, java.util.Set<String>> entry : found.entrySet())
		{
			types.put(entry.getKey(), String.join("|", entry.getValue()));
		}
		_setTypes = types = Map.copyOf(types);
		return types;
	}

	/** An item as a piece of gear, or null when it is not something a player wears in a gear slot. */
	private LivingGear.Piece build(ItemTemplate item)
	{
		if ((item == null) || !item.isEquipable() || item.isForNpc())
		{
			return null;
		}
		final LivingGear.Kind kind;
		String type;
		boolean magic = false;
		boolean twoHanded = false;
		boolean fullBody = false;
		final BodyPart part = item.getBodyPart();
		if (item instanceof Weapon weapon)
		{
			final WeaponType weaponType = weapon.getItemType();
			if ((weaponType == WeaponType.FISHINGROD) || (weaponType == WeaponType.FLAG) || (weaponType == WeaponType.OWNTHING) || ((weaponType == WeaponType.ETC) && !_couponWeapons.contains(item.getId()) && !(item.isMagicWeapon() && (part == BodyPart.R_HAND))) || (weaponType == WeaponType.NONE))
			{
				return null;
			}
			if ((part != BodyPart.R_HAND) && (part != BodyPart.LR_HAND))
			{
				return null;
			}
			kind = LivingGear.Kind.WEAPON;
			type = weaponType.name();
			magic = item.isMagicWeapon();
			twoHanded = part == BodyPart.LR_HAND;
		}
		else if (item instanceof Armor armor)
		{
			final ArmorType armorType = armor.getItemType();
			type = armorType.name();
			if ((armorType == ArmorType.SHIELD) || (part == BodyPart.L_HAND))
			{
				if (armorType == ArmorType.SIGIL)
				{
					return null;
				}
				kind = LivingGear.Kind.SHIELD;
			}
			else
			{
				switch (part)
				{
					case CHEST:
					{
						kind = LivingGear.Kind.CHEST;
						break;
					}
					case FULL_ARMOR:
					{
						kind = LivingGear.Kind.CHEST;
						fullBody = true;
						break;
					}
					case LEGS:
					{
						kind = LivingGear.Kind.LEGS;
						break;
					}
					case HEAD:
					{
						kind = LivingGear.Kind.HEAD;
						break;
					}
					case GLOVES:
					{
						kind = LivingGear.Kind.GLOVES;
						break;
					}
					case FEET:
					{
						kind = LivingGear.Kind.FEET;
						break;
					}
					case NECK:
					{
						kind = LivingGear.Kind.NECK;
						break;
					}
					case R_EAR:
					case L_EAR:
					case LR_EAR:
					{
						kind = LivingGear.Kind.EAR;
						break;
					}
					case R_FINGER:
					case L_FINGER:
					case LR_FINGER:
					{
						kind = LivingGear.Kind.RING;
						break;
					}
					default:
					{
						return null;
					}
				}
			}
		}
		else
		{
			return null;
		}

		int pAtk = 0;
		int mAtk = 0;
		int pDef = 0;
		int mDef = 0;
		for (AbstractFunction function : item.getStatFuncs(null, null))
		{
			final int value = (int) Math.round(function.getValue());
			if (function.getStat() == Stat.POWER_ATTACK)
			{
				pAtk = Math.max(pAtk, value);
			}
			else if ((function.getStat() == Stat.POWER_ATTACK_SPEED) && (kind == LivingGear.Kind.WEAPON))
			{
				WeaponRules.setSpeed(item.getId(), value); // a weapon's strength is its P.Atk times this over 330 (WeaponRules.strength)
			}
			else if (function.getStat() == Stat.MAGIC_ATTACK)
			{
				mAtk = Math.max(mAtk, value);
			}
			else if ((function.getStat() == Stat.POWER_DEFENCE) || (function.getStat() == Stat.SHIELD_DEFENCE))
			{
				// A shield's defense is its shield defense (sDef), counted like armor's P.Def.
				pDef = Math.max(pDef, value);
			}
			else if (function.getStat() == Stat.MAGIC_DEFENCE)
			{
				mDef = Math.max(mDef, value);
			}
		}
		if ((kind == LivingGear.Kind.HEAD) || (kind == LivingGear.Kind.GLOVES) || (kind == LivingGear.Kind.FEET))
		{
			type = setTypes().getOrDefault(item.getId(), type);
		}
		final int grade = Math.max(0, Math.min(5, item.getCrystalType().ordinal()));
		final long sellPrice = (item.isSellable() && !item.isQuestItem()) ? Math.max(0L, item.getReferencePrice() / 2L) : 0L;
		return new LivingGear.Piece(item.getId(), item.getName(), kind, grade, type, magic, twoHanded, fullBody, pAtk, mAtk, pDef, mDef, sellPrice);
	}
}
