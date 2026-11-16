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
import java.util.Collections;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntToLongFunction;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Town;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Zone;

/**
 * Phase 5: a cold bot's day, beyond leveling. While hunting it weighs its needs ({@link GoalPlanner}); when it decides to
 * go to town it uses a Scroll of Escape, or walks when it has none; in town it spends as long as its errands take (and now
 * and then goes AFK), shops ({@link SupplyPlanner}), then picks its next zone ({@link ZoneChooser}) and pays the gatekeeper
 * or walks there. Every step is logged in plain words.
 *
 * <p>Pure: it mutates only the {@link ColdBot} it is given and reads the world through {@link Context}. The manager calls
 * {@link #advance} for cold bots only; experience, adena and soulshot use accrue only while the bot is hunting.
 */
public final class ColdLife
{
	/** Activity labels stored on the row. */
	public static final String HUNTING = "hunting";
	public static final String ESCAPING = "escaping";
	public static final String WALKING_TO_TOWN = "walking_to_town";
	public static final String IN_TOWN = "in_town";
	public static final String AFK = "afk";
	public static final String TO_ZONE = "to_zone";
	public static final String RESTING = "resting";
	public static final String DEAD = "dead";
	public static final String CLASS_MASTER = "class_master";
	public static final String TO_TOWN = "to_town";
	public static final String TRAINER = "trainer";
	/** A bot at the Newbie Guide, getting the Newbie Helper's buffs. */
	public static final String NEWBIE_GUIDE = "newbie_guide";
	/** A bot on foot to a Catacomb's or Necropolis' Dungeon Gatekeeper, from the nearest town or from the Dusk priestess' landing. */
	public static final String TO_ENTRANCE = "to_entrance";
	/** A bot at its Dusk priestess, handing in its seal stones. */
	public static final String SIGNS_PRIEST = "signs_priest";
	/** A bot walking inside a Catacomb to the Blacksmith of Mammon, to unseal a piece of gear. */
	public static final String MAMMON = "mammon";
	/** A Merchant sitting on Devil's Isle while its materials turn into shots. */
	public static final String CRAFTING = "crafting";
	/** A Merchant reading a Scroll of Escape to leave the isle. */
	public static final String CRAFT_RETURN = "craft_return";
	/** A Merchant on her buying trip for a gear order, town by town. */
	public static final String GEAR_SHOP = "gear_shop";
	/** A Merchant crafting a gear order, slowly. */
	public static final String GEAR_CRAFT = "gear_craft";
	/** A Merchant waiting in a town for the hunter that ordered a piece. */
	public static final String GEAR_MEET = "gear_meet";
	/** A Merchant paying the gatekeeper to the town it sells its shots in. */
	public static final String DELIVERING = "delivering";
	/** A member of a raid party, away from hunting until the raid director ends the raid. */
	public static final String RAIDING = "raiding";
	/** Away on its clan's quest (ClanQuests, run by LivingClans): held like a raid until the clan director sends it home. */
	public static final String CLAN_QUEST = "clan quest";
	/** Away at a castle siege with its clan (LivingSieges): held like a raid until the siege director sends it home. */
	public static final String SIEGING = "sieging";
	/** In a Festival of Darkness party on paper (FestivalDirector): held like a raid until the festival director sends it home. */
	public static final String FESTIVAL = "festival";
	/** Fishing by its town for a while instead of going hunting (LivingPopulationManager.fishingTick plays the trip and sends it back to town). */
	public static final String FISHING = "fishing";
	/** Where the materials are bought. */
	public static final String MATERIALS_TOWN = "Giran";
	/** The zone a Merchant crafts in. */
	public static final String CRAFT_ZONE = "Devil's Isle"; // a ground: split into parts in the catalog, all with the same gatekeeper route

	/** Skill levels waiting at the trainer that make a trip of their own worthwhile. */
	public static final int SKILL_TRIP_MIN = 3;
	/** Loot sold for less than this is still credited, but not written to the decision log. */
	public static final long LOOT_LOG_MIN = 100L;

	private ColdLife()
	{
	}

	/**
	 * Travel tuning, from the module config.
	 * @param moveSpeed walking speed in game units per second
	 * @param escapeCastMs how long a Scroll of Escape cast takes
	 * @param errandStopMs time spent at each shop or NPC
	 * @param afkChancePercent chance, per town visit, of an AFK break
	 * @param afkMinMs shortest AFK break
	 * @param afkMaxMs longest AFK break
	 * @param potionsPerHour potions drunk per hour of hunting while cold
	 * @param zoneCapacity bots per zone before it counts as full (0 = no limit)
	 * @param retryMs how long a bot that could not find an affordable way on waits before trying again
	 * @param escapeMinDistance a town closer than this is walked to even with a Scroll of Escape in the bag
	 * @param spiritshotsPerKill spiritshots a mystic fires per kill (fighters use the soulshot rate of the supply tuning)
	 * @param freeTeleportLevel the highest level the gatekeepers teleport for free; a bot at or below it pays no gatekeeper fee (0 or less: every bot pays)
	 */
	public record Params(double moveSpeed, long escapeCastMs, long errandStopMs, int afkChancePercent, long afkMinMs, long afkMaxMs, double potionsPerHour, int zoneCapacity, long retryMs, double escapeMinDistance, double spiritshotsPerKill, int freeTeleportLevel)
	{
		/** The default spiritshot use: a caster fires one per spell, about two spells a kill. */
		public static final double DEFAULT_SPIRITSHOTS_PER_KILL = 2.0;

		public Params(double moveSpeed, long escapeCastMs, long errandStopMs, int afkChancePercent, long afkMinMs, long afkMaxMs, double potionsPerHour, int zoneCapacity, long retryMs, double escapeMinDistance)
		{
			this(moveSpeed, escapeCastMs, errandStopMs, afkChancePercent, afkMinMs, afkMaxMs, potionsPerHour, zoneCapacity, retryMs, escapeMinDistance, DEFAULT_SPIRITSHOTS_PER_KILL, 0);
		}

		public Params(double moveSpeed, long escapeCastMs, long errandStopMs, int afkChancePercent, long afkMinMs, long afkMaxMs, double potionsPerHour, int zoneCapacity, long retryMs, double escapeMinDistance, double spiritshotsPerKill)
		{
			this(moveSpeed, escapeCastMs, errandStopMs, afkChancePercent, afkMinMs, afkMaxMs, potionsPerHour, zoneCapacity, retryMs, escapeMinDistance, spiritshotsPerKill, 0);
		}
	}

	/** Unit prices for a bot's level and gear, read from the real item data by the manager. */
	public interface PriceBook
	{
		/**
		 * @param level bot level
		 * @param gearTier bot gear tier (fixes the soulshot grade)
		 * @return the prices
		 */
		SupplyPlanner.Prices prices(int level, int gearTier);

		/**
		 * @param level bot level
		 * @param gearTier bot gear tier (fixes the shot grade)
		 * @param classId bot class (a mystic buys spiritshots instead of soulshots)
		 * @return the prices
		 */
		default SupplyPlanner.Prices prices(int level, int gearTier, int classId)
		{
			return prices(level, gearTier);
		}

		/** @return what a shop charges for one of an item, 0 when unknown */
		default long listPrice(int itemId)
		{
			return 0L;
		}

		/** @return what a vendor pays for one of an item (half its reference price), 0 when unknown */
		default long vendorPrice(int itemId)
		{
			return 0L;
		}
	}

	/** Each class's skill tree, read from the real skill data by the manager. */
	public interface SkillBook
	{
		/**
		 * @param classId a class
		 * @return its complete skill tree (its own, its parents' and the common skills), trainer-taught and free ones
		 */
		List<SkillPlanner.Entry> tree(int classId);
	}

	/** Gear kept per slot: the item data, what each class wears and what each town sells, read by the manager. */
	public interface GearShop
	{
		/** @return item facts */
		LivingGear.Items items();

		/**
		 * @param classId a class
		 * @return what it wears
		 */
		LivingGear.Fit fit(int classId);

		/**
		 * @param town a town
		 * @return what a bot can buy there
		 */
		List<LivingGear.Offer> offers(Town town);

		/**
		 * @param town a town
		 * @param buyer the bot buying
		 * @return what this bot can buy there (a piece held back for the crafters stays open to a crafter that makes it)
		 */
		default List<LivingGear.Offer> offers(Town town, long buyer)
		{
			return offers(town);
		}

		/**
		 * @param town a town
		 * @return what a bot may wish for there: what it can buy, and the pieces held back for the crafters to make (it orders those)
		 */
		default List<LivingGear.Offer> wishable(Town town)
		{
			return offers(town);
		}

		/**
		 * @param town a town
		 * @param buyer the bot wishing
		 * @return what this bot may wish for there (a piece it orders is one some other crafter can make)
		 */
		default List<LivingGear.Offer> wishable(Town town, long buyer)
		{
			return wishable(town);
		}

		/** @return the blacksmiths' exchanges of two swords for a dual sword */
		default List<LivingGear.Smithing> smithings()
		{
			return List.of();
		}

		/**
		 * @param itemId an item
		 * @return whether a bot may wear it when it drops
		 */
		boolean wearable(int itemId);

		/** @return whether the gear data {@link #wearable} reads is loaded (before it, nothing is wearable and nothing may be dropped for it) */
		default boolean ready()
		{
			return true;
		}

		/** @return the version of the gear data {@link #wearable} reads; it changes when that data is reloaded, and worn gear is checked again */
		default int gearVersion()
		{
			return 0;
		}

		/** @return levels per gear tier (the tier then follows the weapon's grade) */
		int tierStep();

		/**
		 * @param itemId an item
		 * @return how many minutes of wear a shadow item lasts, or 0 for any other item
		 */
		default int shadowMinutes(int itemId)
		{
			return 0;
		}

		/**
		 * @param town a town
		 * @param couponId a Shadow Item Exchange Coupon
		 * @return the shadow weapons an exchange NPC in the town gives for one of that coupon (the ShadowWeapons multisells)
		 */
		default List<LivingGear.Piece> exchange(Town town, int couponId)
		{
			return List.of();
		}

		/** @return the Blacksmith of Mammon's unsealings (a sealed piece and Ancient Adena for the piece unsealed) */
		default List<MammonRules.Unseal> unseals()
		{
			return List.of();
		}

		/**
		 * @param itemId a piece of gear
		 * @return whether a live body can put it on, by the rule behind the body's own canEquip (a piece with a clan rank gate it never meets is not)
		 */
		default boolean bodyCanEquip(int itemId)
		{
			return true;
		}

		/** @return what the Merchant of Mammon sells */
		default List<MammonRules.Good> merchantGoods()
		{
			return List.of();
		}

		/** @return what one Ancient Adena is worth in adena (Feature.ini AncientAdenaPrice) */
		default long ancientAdenaPrice()
		{
			return 0L;
		}

		/**
		 * @param itemId an item
		 * @return whether the bot economy already buys it (a shot, a potion, a recipe)
		 */
		default boolean mammonWanted(int itemId)
		{
			return false;
		}

		/**
		 * @param itemId an item
		 * @return whether it is a weapon no bot may wear (an NPC weapon, or one no player can get), so a bot that bought
		 *         one before the gear filter caught it sells it on its next town visit
		 */
		default boolean notPlayerWeapon(int itemId)
		{
			return false;
		}

		/** @return the armor table by role, and the armor sets (none: chests are weighed by P.Def) */
		default GearRules.Armor armor()
		{
			return GearRules.NO_TABLE;
		}

		/** @return the server's augmentation rules, or null when bots do not augment (no item data) */
		default Augments.Rules augments()
		{
			return null;
		}
	}

	/**
	 * Shadow Item Exchange Coupons, as the class change scripts hand them out: 15 D grade coupons at the first class change
	 * (village_master/*Change1) and 15 C grade at the second (*Change2). The weapon merchants' exchange (multisells 306893001
	 * to 306893003) takes one for one shadow weapon of that grade, which lasts its duration (90 minutes) of wear; a bot swaps
	 * the next coupon for a new one when it wears out, until the coupons are gone.
	 */
	public static final int COUPON_D = 8869;
	public static final int COUPON_C = 8870;
	public static final long COUPONS_PER_CLASS_CHANGE = 15L;

	/**
	 * The quests bots take (module.ini Quest*).
	 * @param book the quests and where they are
	 * @param maxActive how many a bot works on at once
	 * @param zoneBonus how much more a zone is worth to a bot whose quest monsters live there (0.25 = a quarter more)
	 */
	public record Quests(QuestBook book, int maxActive, double zoneBonus)
	{
	}

	/**
	 * What the life step reads.
	 * @param catalog towns and zones
	 * @param supply supply tuning
	 * @param travel travel tuning
	 * @param priceBook prices
	 * @param occupancy bots per zone (the manager counts them once per tick)
	 * @param random randomness
	 * @param risk death and rest tuning, or null for bots that never die or rest
	 * @param expToNext experience from a level to the next (for the death penalty)
	 * @param classQuestMs how long the quest hunt of the first, second and third class change takes, or null for bots
	 *            that never change class
	 * @param skills the skill trees, or null for bots that do not track their skills (a hot one then learns everything)
	 * @param gear gear kept per slot, or null for bots that buy whole gear tiers
	 * @param combat the zone combat model for kill and death rates, or null for the flat rates
	 * @param workshop the Merchant's world, or null when she does not craft
	 * @param storage how bots keep their items by id, or null for the old loot value sold in town
	 * @param quests the class quests the quest runner walks (ColdQuest), or null for the flat quest timer only
	 * @param maxLevel the highest level a bot reaches (a quest's experience stops there; the shorter constructors leave it open)
	 * @param starterQuests the starter quests bots take (QuestBook), or null when they take none
	 * @param hennas the henna list for the Symbol Maker errand, or null when bots wear no hennas
	 */
	public record Context(ZoneCatalog catalog, SupplyPlanner.Params supply, Params travel, PriceBook priceBook, Map<String, Integer> occupancy, Random random, ColdRisk.Params risk, IntToLongFunction expToNext, long[] classQuestMs, SkillBook skills, GearShop gear, ZoneCombat combat, Workshop workshop, Storage storage, ColdQuest.Data quests, int maxLevel, Quests starterQuests, BotHennas.Book hennas)
	{
		public Context(ZoneCatalog catalog, SupplyPlanner.Params supply, Params travel, PriceBook priceBook, Map<String, Integer> occupancy, Random random, ColdRisk.Params risk, IntToLongFunction expToNext, long[] classQuestMs, SkillBook skills, GearShop gear, ZoneCombat combat, Workshop workshop, Storage storage, ColdQuest.Data quests, int maxLevel, Quests starterQuests)
		{
			this(catalog, supply, travel, priceBook, occupancy, random, risk, expToNext, classQuestMs, skills, gear, combat, workshop, storage, quests, maxLevel, starterQuests, null);
		}


		public Context(ZoneCatalog catalog, SupplyPlanner.Params supply, Params travel, PriceBook priceBook, Map<String, Integer> occupancy, Random random, ColdRisk.Params risk, IntToLongFunction expToNext, long[] classQuestMs, SkillBook skills, GearShop gear, ZoneCombat combat, Workshop workshop, Storage storage, ColdQuest.Data quests, int maxLevel)
		{
			this(catalog, supply, travel, priceBook, occupancy, random, risk, expToNext, classQuestMs, skills, gear, combat, workshop, storage, quests, maxLevel, null);
		}

		public Context(ZoneCatalog catalog, SupplyPlanner.Params supply, Params travel, PriceBook priceBook, Map<String, Integer> occupancy, Random random, ColdRisk.Params risk, IntToLongFunction expToNext, long[] classQuestMs, SkillBook skills, GearShop gear, ZoneCombat combat, Workshop workshop, Storage storage, ColdQuest.Data quests)
		{
			this(catalog, supply, travel, priceBook, occupancy, random, risk, expToNext, classQuestMs, skills, gear, combat, workshop, storage, quests, Integer.MAX_VALUE, null);
		}

		public Context(ZoneCatalog catalog, SupplyPlanner.Params supply, Params travel, PriceBook priceBook, Map<String, Integer> occupancy, Random random, ColdRisk.Params risk, IntToLongFunction expToNext, long[] classQuestMs, SkillBook skills, GearShop gear, ZoneCombat combat, Workshop workshop, Storage storage, Quests starterQuests)
		{
			this(catalog, supply, travel, priceBook, occupancy, random, risk, expToNext, classQuestMs, skills, gear, combat, workshop, storage, null, Integer.MAX_VALUE, starterQuests);
		}

		public Context(ZoneCatalog catalog, SupplyPlanner.Params supply, Params travel, PriceBook priceBook, Map<String, Integer> occupancy, Random random, ColdRisk.Params risk, IntToLongFunction expToNext, long[] classQuestMs, SkillBook skills, GearShop gear, ZoneCombat combat, Workshop workshop, Storage storage)
		{
			this(catalog, supply, travel, priceBook, occupancy, random, risk, expToNext, classQuestMs, skills, gear, combat, workshop, storage, (ColdQuest.Data) null);
		}

		public Context(ZoneCatalog catalog, SupplyPlanner.Params supply, Params travel, PriceBook priceBook, Map<String, Integer> occupancy, Random random, ColdRisk.Params risk, IntToLongFunction expToNext, long[] classQuestMs, SkillBook skills, GearShop gear, ZoneCombat combat, Workshop workshop)
		{
			this(catalog, supply, travel, priceBook, occupancy, random, risk, expToNext, classQuestMs, skills, gear, combat, workshop, null);
		}

		public Context(ZoneCatalog catalog, SupplyPlanner.Params supply, Params travel, PriceBook priceBook, Map<String, Integer> occupancy, Random random, ColdRisk.Params risk, IntToLongFunction expToNext, long[] classQuestMs, SkillBook skills, GearShop gear, ZoneCombat combat)
		{
			this(catalog, supply, travel, priceBook, occupancy, random, risk, expToNext, classQuestMs, skills, gear, combat, null);
		}

		public Context(ZoneCatalog catalog, SupplyPlanner.Params supply, Params travel, PriceBook priceBook, Map<String, Integer> occupancy, Random random, ColdRisk.Params risk, IntToLongFunction expToNext, long[] classQuestMs, SkillBook skills, GearShop gear)
		{
			this(catalog, supply, travel, priceBook, occupancy, random, risk, expToNext, classQuestMs, skills, gear, null);
		}

		public Context(ZoneCatalog catalog, SupplyPlanner.Params supply, Params travel, PriceBook priceBook, Map<String, Integer> occupancy, Random random, ColdRisk.Params risk, IntToLongFunction expToNext, long[] classQuestMs, SkillBook skills)
		{
			this(catalog, supply, travel, priceBook, occupancy, random, risk, expToNext, classQuestMs, skills, null);
		}

		public Context(ZoneCatalog catalog, SupplyPlanner.Params supply, Params travel, PriceBook priceBook, Map<String, Integer> occupancy, Random random, ColdRisk.Params risk, IntToLongFunction expToNext, long[] classQuestMs)
		{
			this(catalog, supply, travel, priceBook, occupancy, random, risk, expToNext, classQuestMs, null);
		}

		public Context(ZoneCatalog catalog, SupplyPlanner.Params supply, Params travel, PriceBook priceBook, Map<String, Integer> occupancy, Random random, ColdRisk.Params risk, IntToLongFunction expToNext)
		{
			this(catalog, supply, travel, priceBook, occupancy, random, risk, expToNext, null);
		}

		public Context(ZoneCatalog catalog, SupplyPlanner.Params supply, Params travel, PriceBook priceBook, Map<String, Integer> occupancy, Random random)
		{
			this(catalog, supply, travel, priceBook, occupancy, random, null, level -> 0L);
		}
	}

	/**
	 * The castle manor as the manager reads it from the server (CastleManorManager): the seeds a castle sells, the crops it buys and what is left of
	 * each, and the monsters of a zone. Null (no manor) keeps bots off manor work; a test stubs it.
	 */
	public interface Manor
	{
		/** @return the castle whose land the zone lies on, 0 for none */
		int castleOfZone(String zone);

		/** @return the castle whose land the town stands on, 0 for none */
		int castleOfTown(String town);

		/** @return the castle's name, for the decision log */
		String castleName(int castle);

		/** @return the zone's monsters */
		List<ManorPlanner.Mob> mobs(String zone);

		/** @return whether the item is a seed of any castle */
		boolean isSeed(int itemId);

		/** @return every seed the castle grows, with the price and amount the manager has now (amount 0 when he has none) */
		List<ManorPlanner.Seed> seeds(int castle);

		/** @return what the castle's manager buys now, by crop */
		Map<Integer, ManorPlanner.Procure> procures(int castle);

		/** @return the server's manor drop rate */
		int rate();

		/** @return what a vendor pays for one of an item */
		long vendorPrice(int itemId);

		/** @return what a Harvester costs */
		long harvesterPrice();

		/** @return seeds bought from the manager's stock for the listed price (the castle's treasury is paid), fewer or none when he has fewer */
		long buySeeds(int castle, int seedId, long count);

		/** @return {reward item, how many, crops taken} the manager paid for the crops, taking them off his list ({0, 0, 0} when he took none) */
		long[] sellCrops(int castle, int cropId, long count);
	}

	private static volatile Manor _manor; // null: bots do no manor work

	/** @param manor the manor bots sow for, or null for none */
	public static void setManor(Manor manor)
	{
		_manor = manor;
	}

	/** How bots keep their items by id: the item facts and the slots of their bag and warehouse. */
	public interface Storage
	{
		/** @return vendor prices and stacking */
		BotItems.Catalog catalog();

		/** @return the bag slots a bot has for loot: its inventory slots less what its worn gear and supplies take */
		int carryLimit(ColdBot bot);

		/** @return a bot's warehouse slots */
		int warehouseLimit(ColdBot bot);

		/** @return an item's name, for the decision log */
		String name(int itemId);

		/** @return how many levels ahead a piece of gear it cannot wear yet is kept for */
		int futureGearLevels();

		/** @return the weight a bot can carry in loot: its weight limit, less what its worn gear and supplies weigh */
		default long loadLimit(ColdBot bot)
		{
			return Long.MAX_VALUE;
		}

		/** @return what fishing gives on this server (openings, the guild's exchange, its expansion skills), or null when not loaded */
		default FishRewards.Data fishRewards()
		{
			return null;
		}

		/** @return the share of its bag's slots or weight (0 to 1) at which a bot heads to town to empty it */
		default double townAt()
		{
			return 0.8;
		}

		/**
		 * @param bot the bot selling
		 * @param town the town it sells in
		 * @return the town's trader, or null when there is none (everything goes to the NPC vendor)
		 */
		default BotItems.Market market(ColdBot bot, String town)
		{
			return null;
		}

		/** @return what the town trader pays for one of an item */
		default long traderPrice(int itemId)
		{
			return 0L;
		}

		/**
		 * Puts what a bot sold to a town's trader into that town's stock, owned by the trader. The caller has already taken
		 * the items out of the bot and pays it; the bot's next row save writes the listing with it.
		 * @param bot the seller
		 * @param town the town
		 * @param itemId the item
		 * @param count how many
		 */
		default void toTrader(ColdBot bot, String town, int itemId, long count)
		{
		}

		/** @return how many of an item the town's stock holds that a bot may buy (what players' requests set aside is not) */
		default long stockFor(String town, int itemId)
		{
			return 0L;
		}

		/** @return what a bot pays the town's stock for one, 0 when it has no price */
		default long stockPrice(int itemId)
		{
			return 0L;
		}

		/**
		 * A bot buys items out of the town's stock at {@link #stockPrice}, paid from its adena to whoever listed them.
		 * @return how many it bought (fewer when the stock ran short or it could not pay)
		 */
		default long buyStock(ColdBot bot, String town, int itemId, long count)
		{
			return 0L;
		}

		/**
		 * A bot buys a piece other bots sold the town's trader, the first of these it finds there, at the stores' price (paid out of
		 * the economy: the trader paid for it once).
		 * @return the item it bought, 0 when none was there or it could not pay
		 */
		default int buyFromTrader(ColdBot bot, String town, List<Integer> itemIds)
		{
			return 0;
		}

		/**
		 * @param town a town
		 * @return the gear in the town's stock a bot can buy second-hand (item id to count), what other bots sold its trader
		 */
		default Map<Integer, Long> usedGear(String town)
		{
			return Map.of();
		}

		/** @return whether the bot has a private store open now (a cold listing in the town stock, or a hot character sitting in one) */
		default boolean storeOpen(ColdBot bot)
		{
			return false;
		}

		/**
		 * Opens the bot's store. The caller has already taken the SELL lines out of the bot's bag. A cold bot's lines go into the
		 * town stock under its own id (the crowd vendors show them); a hot bot's go to its live character, which sits in a real store.
		 * @param bot the bot
		 * @param town the town
		 * @param sell the lines to sell
		 * @param buy the line it wants to buy when it sells nothing (hot bots only: a cold bot has no one to trade with)
		 * @return whether the store is open (when not, the caller gives the lines back)
		 */
		default boolean openStore(ColdBot bot, String town, List<BotStores.Line> sell, List<BotStores.Line> buy)
		{
			return false;
		}

		/**
		 * Opens a dwarven manufacture store on a hot crafter's live character: the server's own manufacture code takes the order,
		 * the customer's materials and the fee. A cold crafter has no customer, so nothing is opened for it.
		 * @param bot the crafter
		 * @param craft lines of (recipe item id, 1, fee)
		 * @return whether the store is staged
		 */
		default boolean openWorkshop(ColdBot bot, List<BotStores.Line> craft)
		{
			return false;
		}

		/**
		 * Closes the bot's store.
		 * @param bot the bot
		 * @return what is left unsold, to go back into its bag (item id to count)
		 */
		default Map<Integer, Long> closeStore(ColdBot bot)
		{
			return Map.of();
		}

		/** @return whether the open store is of the wrong kind now (a cold listing of a bot that has since gone hot) */
		default boolean storeStale(ColdBot bot)
		{
			return false;
		}

		/** @return what a second-hand piece costs in the town's stores (0 when it is not sold there) */
		default long usedPrice(int itemId)
		{
			return 0L;
		}

		/**
		 * A bot buys a second-hand piece out of the town's stock; its owners are paid.
		 * @return whether one was there
		 */
		default boolean buyUsed(ColdBot bot, String town, int itemId, long price)
		{
			return false;
		}

		/** @return how many of an item the town's trader holds that no player's request has set aside (what a bot can buy of it) */
		default long stocked(String town, int itemId)
		{
			return 0L;
		}

		/**
		 * @param zone a zone
		 * @param level the hunter's level
		 * @param spoiler whether it spoils its kills
		 * @return the adena a kill there brings in, its adena and its other drops (and spoils) at their sale value, or NaN when
		 *         the zone has no drop data
		 */
		default double incomePerKill(String zone, int level, boolean spoiler)
		{
			return Double.NaN;
		}

		/** @return how many of an item a kill in a zone brings in (drops and, for a spoiler, spoils), or NaN without drop data */
		default double itemsPerKill(String zone, int level, boolean spoiler, int itemId)
		{
			return Double.NaN;
		}

		/** @return the item it hunts for a crafter's wanted list, or 0 when it chases nothing */
		default int chasing(ColdBot bot)
		{
			return 0;
		}

		/** @return what a crafter knows about breaking gear down (yields, the protected list), or null when nobody crystallizes */
		default Crystallizer.Items crystalItems()
		{
			return null;
		}

		/** @return how many crystals of each grade it can use a crafter keeps for its own crafts (the rest sells) */
		default long crystalKeep()
		{
			return 0L;
		}
	}

	/**
	 * What a Merchant needs from the world around it: the recipes in the towns' stock, the shots the hunters want, its
	 * shop. The crafting itself is bypassed: the materials it buys leave its inventory and the shots replace them.
	 */
	public interface Workshop
	{
		/** @return what the materials cost */
		ShotCrafting.Prices prices();

		/**
		 * @return whether a crafter buys the crystals it does not hold at the fixed production price (CrystalFallback); when
		 *         off, crafts use only crystals made by crystallizing gear
		 */
		default boolean crystalFallback()
		{
			return true;
		}

		/** @return shot item id to the shots hunters want an hour, in every town together */
		Map<Integer, Double> wanted();

		/** @return how many of a shot a town's shops hold now */
		long onSale(String town, int shotItemId);

		/** @return the town that holds this recipe in its stock (the preferred one first), or null */
		String recipeTown(int recipeItemId, String preferred);

		/** @return what a recipe costs (its reference price) */
		long recipePrice(int recipeItemId);

		/**
		 * A shot crafter that wants a recipe no town's stock holds posts it on the wanted list (FPC-444), so hunters farm it and sell
		 * it to a trader, where the crafter buys it.
		 * @return whether it posted a new want (false when one is up already, wants are off, or the same want ran out lately)
		 */
		default boolean wantRecipe(ColdBot crafter, String town, int recipeItemId, long now)
		{
			return false;
		}

		/** Takes the recipe out of the town's stock and pays its owner. @return whether it was still there */
		boolean buyRecipe(String town, int recipeItemId, long price);

		/** Puts shots in a town's stock for the shops to sell, owned by the Merchant. */
		void list(String town, long owner, int shotItemId, long count);

		/** @return how long the Merchant sits on the isle */
		long craftMs();

		/** @return how many hours of demand a batch covers */
		double hoursOfStock();

		/** @return the most crafts one trip makes */
		long maxCrafts();

		/** @return the shot item this bot fires (by its class and weapon grade) */
		int shotFor(ColdBot bot);

		/** @return what a shot costs in the shops of a town now */
		long shotPrice(String town, int shotItemId);

		/**
		 * @return whether the Merchant supplies this shot: she is in the population and knows its recipe, or her shops hold
		 *         some. While she does not, hunters buy it from the grocer as before.
		 */
		default boolean suppliesShot(int shotItemId)
		{
			return true;
		}

		/**
		 * Takes D and better shots a bot has outgrown back into the shop that sells them: the shots go onto the shop's shelf and the
		 * Merchant pays for them at the price the shop sells at now.
		 * @return the adena the bot is paid, or -1 when these are not the Merchant's shots
		 */
		long buyBack(int shotItemId, long count);

		/** Takes shots out of a town's shops for a buyer and pays their owner what the buyer pays. @return whether that many were there */
		boolean buyShots(String town, int shotItemId, long count, long unitPrice);

		/** @return how she runs the gear trade, or null when she does not craft gear */
		default GearCrafting.Params gearParams()
		{
			return null;
		}

		/** @return the world the gear crafting reads (stock, reference and vendor prices) with the share she pays the owners of stock in one purchase */
		default GearCrafting.Market gearMarket(double share)
		{
			return null;
		}

		/** @return the gear recipes she could use */
		default List<GearCrafting.Recipe> gearRecipes()
		{
			return List.of();
		}

		/** Puts a hunter's wish in the book of orders; counted only when the Merchant can craft the piece now, else dropped. */
		default void gearWish(long botId, int botLevel, int productId, long budget, long now)
		{
		}

		/** @return the world as {@link #gearMarket(double)} but for one order: the stock set aside for a player's request counts for that player's own order only */
		default GearCrafting.Market gearMarket(double share, long forBot)
		{
			return gearMarket(share);
		}

		/** @return whether a real player has a request or an order going with her (the hunters' wishes wait meanwhile) */
		default boolean gearPlayerBusy()
		{
			return false;
		}

		/** @return the hunter (cold row) with this id, or null */
		default ColdBot gearBot(long botId)
		{
			return null;
		}

		/** @return the adena the hunter holds right now (its live character's when it is hot), or -1 when unknown */
		default long gearFunds(long botId)
		{
			return -1L;
		}

		/** Drops a hunter's wish (an order she is crafting or has ready stays). */
		default void gearClear(long botId)
		{
		}

		/** @return a hunter's order, or null */
		default GearOrders.Order gearOrder(long botId)
		{
			return null;
		}

		/** @return the wishes in the book, the strongest hunter first */
		default List<GearOrders.Order> gearWishes()
		{
			return List.of();
		}

		/** @return the order a crafter is crafting now, or null (each crafts one at a time) */
		default GearOrders.Order gearCrafting(long crafter)
		{
			return null;
		}

		/**
		 * @return what this bot chooses to craft, or null when it does not craft. Every Artisan line bot crafts; the default
		 *         reads the trade from its id with even weights (the manager reads the weights from the settings)
		 */
		default Crafters.Trade trade(ColdBot bot)
		{
			return Crafters.tradeOf(bot.getClassId(), bot.getId(), ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName()), Crafters.Weights.defaults());
		}

		/** @return the shots of this kind other crafters are making or carrying to sell now (not yet on sale), so two crafters do not fill the same demand */
		default long inFlight(int shotItemId, long exceptBot)
		{
			return 0L;
		}

		/** @return the name of the crafter with this id, for the decision log */
		default String crafterName(long crafterId)
		{
			return ShotCrafting.MERCHANT;
		}

		/**
		 * A crafter takes a wish: the crystals it made itself go in first, the rest of the materials and the recipe leave the
		 * towns' stock and the vendors (the owners are paid), and the hunter pays its advance.
		 * @return the towns the buying took her to and what its own crystals saved, or null when the stock moved and nothing was bought
		 */
		default GearAccepted gearAccept(ColdBot crafter, GearOrders.Order wish, GearCrafting.Quote quote, long advance, long craftMs, long now)
		{
			return null;
		}

		/** The piece is crafted: it is parked in a town's stock for its hunter. */
		default void gearReady(long botId, String town, long now)
		{
		}

		/** @return the offers a hunter has in a town: its finished piece, parked there, at what it still owes */
		default List<LivingGear.Offer> gearOffers(long botId, String town, LivingGear.Items items)
		{
			return List.of();
		}

		/** The hunter meets her and the trade is made: the piece leaves the stock for the hunter and she is paid what it owes. @return whether it went through */
		default boolean gearTrade(long botId, String town, int productId, long paid)
		{
			return false;
		}

		/** @return the fewest crafts that are worth the trip to Devil's Isle for shots; a smaller batch is crafted on the spot and delivered */
		default long isleMinCrafts()
		{
			return 0L;
		}
	}

	/** The price of something nobody sells to the bot: too high to buy (no NPC sells D and better shots; they come only from the shops). */
	private static final long NO_GROCER_SHOTS = SupplyPlanner.NOT_SOLD;

	/**
	 * @param activity an activity label
	 * @return whether the bot is hunting (so experience, adena and soulshot use accrue)
	 */
	public static boolean isHunting(String activity)
	{
		return (activity == null) || HUNTING.equals(activity);
	}

	/**
	 * Gives a bot without a zone its starting zone when that needs no travel: newbies hunt in their race's newbie grounds
	 * where they were born. Used for new bots and for bots created before Phase 5.
	 * @param bot the bot
	 * @param catalog the catalog
	 * @return whether a zone was assigned
	 */
	public static boolean adoptStartingZone(ColdBot bot, ZoneCatalog catalog)
	{
		if (bot.getZone() != null)
		{
			return false;
		}
		for (Zone zone : catalog.zones())
		{
			if (zone.isStarter() && zone.starterRace().equals(bot.getRace()) && (bot.getLevel() <= zone.maxLevel()))
			{
				bot.setZone(zone.name());
				return true;
			}
		}
		return false;
	}

	/** Experimental bot downtime: the share of the population off hunting at any time, and how long each bot's off-hours last (0: off). */
	private static volatile double _downtimeShare = 0;
	private static volatile long _downtimeMs = 0;
	/** A hunter goes to town for its off-hours only with at least this long of them left. */
	private static final long DOWNTIME_TRIP_MIN_MS = 15 * 60_000L;

	/**
	 * Turns on the rotating bot downtime (module.ini DowntimePercent and DowntimeHours): each bot spends that share of its time off hunting, in one stretch
	 * of the given length a cycle, at a point of the cycle set by its id, so the share of the population off at any time stays about the same and rotates.
	 * @param percent the share off hunting at a time, in percent (0 turns it off)
	 * @param hours how long one stretch lasts
	 */
	public static void setDowntime(double percent, double hours)
	{
		_downtimeShare = Math.max(0, Math.min(95, percent)) / 100.0;
		_downtimeMs = Math.max(0L, Math.round(hours * 3_600_000L));
	}

	/** FPC-389: the share in 100 of off-hours windows a bot spends logged off (out of the world, as a player who logged out) instead of hanging out in town. */
	private static volatile int _downtimeLogoutPercent = 50;

	/** @param percent module.ini DowntimeLogoutPercent: the chance in 100 that a bot's off-hours are spent logged off rather than in town (0: all hang out) */
	public static void setDowntimeLogout(int percent)
	{
		_downtimeLogoutPercent = Math.max(0, Math.min(100, percent));
	}

	/**
	 * Whether a bot spends this off-hours window logged off: rolled once a window, from its id and the window, so it stays the same for the whole window and
	 * across restarts.
	 * @param botId the bot
	 * @param now the time (LivingClock)
	 * @return whether its current off-hours (if any) are spent logged off
	 */
	static boolean logsOff(long botId, long now)
	{
		if ((_downtimeShare <= 0) || (_downtimeMs <= 0L) || (_downtimeLogoutPercent <= 0))
		{
			return false;
		}
		final long cycle = Math.max(_downtimeMs + 1, Math.round(_downtimeMs / _downtimeShare));
		final long phase = Math.floorMod((botId + 7) * 0x9E3779B97F4A7C15L, cycle);
		final long window = Math.floorDiv(now + phase, cycle);
		final long roll = Math.floorMod(((botId * 31L) + window) * 0xBF58476D1CE4E5B9L >>> 17, 100L);
		return roll < _downtimeLogoutPercent;
	}

	/**
	 * FPC-389: a bot sitting out its off-hours logged off (AFK in town in a window {@link #logsOff} picked): it is out of the world, so no player sees it go
	 * live and the clan window shows it offline.
	 * @param bot the bot
	 * @param now the time (LivingClock)
	 * @return whether it is logged off now
	 */
	public static boolean loggedOff(ColdBot bot, long now)
	{
		return AFK.equals(bot.getActivity()) && (bot.getParty() == 0L) && (offDutyUntil(bot, now) > now) && logsOff(bot.getId(), now);
	}

	/**
	 * As {@link #offDutyUntil(long, long)}, but a bot takes no off-hours until it has played as long as one stretch of them since
	 * it was born (FPC-470): off-hours are set by the bot's id, so a bot born inside its window otherwise went to town and logged
	 * off at level 1 for about DowntimeHours before its first kill.
	 * @param bot the bot
	 * @param now the time (LivingClock)
	 * @return when its current off-hours end, or 0 when it is on duty
	 */
	public static long offDutyUntil(ColdBot bot, long now)
	{
		if ((bot.getCreatedAt() > 0L) && ((now - bot.getCreatedAt()) < _downtimeMs))
		{
			return 0L;
		}
		return offDutyUntil(bot.getId(), now);
	}

	/**
	 * @param botId the bot
	 * @param now the time (LivingClock)
	 * @return when its current off-hours end, or 0 when it is on duty
	 */
	public static long offDutyUntil(long botId, long now)
	{
		if ((_downtimeShare <= 0) || (_downtimeMs <= 0L))
		{
			return 0L;
		}
		final long cycle = Math.max(_downtimeMs + 1, Math.round(_downtimeMs / _downtimeShare));
		final long phase = Math.floorMod((botId + 7) * 0x9E3779B97F4A7C15L, cycle); // spread over the cycle by id
		final long into = Math.floorMod(now + phase, cycle);
		return (into < _downtimeMs) ? (now + (_downtimeMs - into)) : 0L;
	}

	/**
	 * Advances a cold bot's travel, town visit, or hunting decisions.
	 * @param bot the bot (cold, not hot-locked)
	 * @param now the time
	 * @param elapsedMs time since its last resolve
	 * @param context the world
	 * @param events receives the decisions made, for the decision log
	 */
	public static void advance(ColdBot bot, long now, long elapsedMs, Context context, List<DecisionLog.Event> events)
	{
		tendStore(bot, now, context, events);
		advanceLife(bot, now, elapsedMs, context, events);
		tendStore(bot, now, context, events); // the step may have ended the break
	}

	/** When an idle bot with nothing to list looks again (bot id to LivingClock time). */
	private static final java.util.concurrent.ConcurrentHashMap<Long, Long> _storeRetryAt = new java.util.concurrent.ConcurrentHashMap<>();
	private static final long STORE_RETRY_MS = 60_000L;

	/** Whether bots open private stores while they sit in town (module.ini PrivateStores). */
	private static volatile boolean _privateStores = true;

	/** Whether a bot's character bears Zariche or Akamanah (set by the manager; nobody does in a test unless it says so). */
	private static volatile java.util.function.Predicate<ColdBot> _cursedBearer = bot -> false;

	/** @param bearer tells whether a bot's character bears a cursed weapon (LivingPopulationManager.holdsCursed) */
	public static void setCursedBearer(java.util.function.Predicate<ColdBot> bearer)
	{
		_cursedBearer = (bearer == null) ? (bot -> false) : bearer;
	}

	/**
	 * A bearer of Zariche or Akamanah lives in the field: it goes to town only for an errand it needs (supplies, gear, its class), takes no
	 * off-hours or AFK break there and leaves as soon as its errands are done (Nick, 2026-11-12). It hunts players and bots while hot (PhantomManager).
	 * @param bot the bot
	 * @return whether it bears one
	 */
	static boolean bearsCursed(ColdBot bot)
	{
		return _cursedBearer.test(bot);
	}

	/** Whether an idle live crafter opens a dwarven manufacture store (module.ini ManufactureStores; PrivateStores must be on too). */
	private static volatile boolean _manufactureStores = true;

	/** @param on module.ini ManufactureStores */
	public static void setManufactureStores(boolean on)
	{
		_manufactureStores = on;
	}

	/** @param on module.ini PrivateStores */
	public static void setPrivateStores(boolean on)
	{
		_privateStores = on;
	}

	/**
	 * A bot AFK or resting in town opens a private store: it SELLS the surplus its bag holds (what the trader would not take at
	 * its visit), or, with nothing to sell and its shots short while the shot shelf is empty, BUYS shots. The store closes, with
	 * the unsold items back in its bag, as soon as it is no longer idle in town, so no item is listed twice or lost.
	 */
	static void tendStore(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final Storage storage = context.storage();
		if ((storage == null) || !_privateStores)
		{
			return;
		}
		final String activity = bot.getActivity();
		final Town town = context.catalog().town(bot.getTown());
		final boolean crafter = isCrafter(bot.getClassId());
		final boolean idle = (town != null) && (bot.getParty() == 0L) && (!crafter || (bot.isHotLock() && !isMerchant(bot))) && (AFK.equals(activity) || RESTING.equals(activity)); // a crafter's stock under its id is its own trade: it opens a manufacture store instead (hot only; Sateya has her own trade)
		if (storage.storeOpen(bot))
		{
			if (idle && !storage.storeStale(bot))
			{
				return;
			}
			closeStore(bot, storage, events);
		}
		if (!idle)
		{
			return;
		}
		if (now < _storeRetryAt.getOrDefault(bot.getId(), 0L))
		{
			return;
		}
		if (crafter)
		{
			if (_manufactureStores)
			{
				tendWorkshop(bot, now, context, storage, events);
			}
			return;
		}
		final boolean bought = buyIdleShots(bot, town, context, events);
		final Map<Integer, Long> keep = keep(bot, context);
		final BotItems.Market market = storage.market(bot, town.name());
		final List<BotStores.Line> sell = BotStores.sellLines(bot.getItems().held(), keep, storage::usedPrice, itemId -> (market != null) && !market.vendorOnly(itemId), BotStores.MAX_LINES);
		final List<BotStores.Line> buy = (!sell.isEmpty() || !bot.isHotLock()) ? List.of() : shotBuyLine(bot, context);
		if (sell.isEmpty() && buy.isEmpty())
		{
			if (!bought)
			{
				_storeRetryAt.put(bot.getId(), now + STORE_RETRY_MS); // nothing to list or buy: it looks again in a minute, not on every step
			}
			return;
		}
		for (BotStores.Line line : sell)
		{
			bot.getItems().remove(line.itemId(), line.count());
		}
		_storeRetryAt.remove(bot.getId());
		if (!storage.openStore(bot, town.name(), sell, buy))
		{
			sell.forEach(line -> bot.getItems().takeIn(line.itemId(), line.count()));
			return;
		}
		events.add(new DecisionLog.Event(null, sell.isEmpty() ? ("Opened a private store in " + town.name() + " to buy " + DecisionLog.num(buy.get(0).count()) + " shots at " + DecisionLog.num(buy.get(0).price()) + " each")
			: ("Opened a private store in " + town.name() + " selling " + describe(sell.stream().collect(java.util.stream.Collectors.toMap(BotStores.Line::itemId, BotStores.Line::count)), storage))));
	}

	/**
	 * A hot crafter idle in town opens a dwarven manufacture store listing a few of the recipes it knows (shot recipes by the
	 * bits it learned, gear recipes by item id), the fee a share of what one craft yields at the town price. Players order
	 * through the stock manufacture flow; the live character takes the fee, and the customer's materials and the product never
	 * touch the crafter, so the capture reads only its purse. A cold crafter needs no such store: it already serves the hunters
	 * through the gear order book ({@link #gearTrip}), shots included, at its materials plus {@link GearCrafting#MARGIN}.
	 */
	private static void tendWorkshop(ColdBot bot, long now, Context context, Storage storage, List<DecisionLog.Event> events)
	{
		final Workshop shop = context.workshop();
		final Map<Integer, Long> crafts = new HashMap<>();
		for (ShotCrafting.Recipe recipe : ShotCrafting.RECIPES)
		{
			if ((bot.getRecipes() & ShotCrafting.bit(recipe)) != 0)
			{
				crafts.put(recipe.recipeItemId(), storage.usedPrice(recipe.shotItemId()) * recipe.perCraft());
			}
		}
		if (shop != null)
		{
			for (GearCrafting.Recipe recipe : shop.gearRecipes())
			{
				if (bot.getGearRecipes().contains(recipe.recipeItemId()))
				{
					crafts.put(recipe.recipeItemId(), storage.usedPrice(recipe.productId()) * recipe.perCraft());
				}
			}
		}
		final List<BotStores.Line> craft = BotStores.craftLines(crafts, BotStores.MAX_LINES);
		if (craft.isEmpty() || !storage.openWorkshop(bot, craft))
		{
			_storeRetryAt.put(bot.getId(), now + STORE_RETRY_MS); // nothing to list: it looks again in a minute, not on every step
			return;
		}
		_storeRetryAt.remove(bot.getId());
		events.add(new DecisionLog.Event(null, "Opened a dwarven manufacture store in " + bot.getTown() + " with " + craft.size() + " recipes"));
	}

	/** Holds a bot's next store attempt back by the retry delay (a hot store that could not open, so it is not restaged every step). */
	static void deferStore(ColdBot bot, long now)
	{
		_storeRetryAt.put(bot.getId(), now + STORE_RETRY_MS);
	}

	/** Closes a bot's store and puts what is left of its goods back in its bag. */
	private static void closeStore(ColdBot bot, Storage storage, List<DecisionLog.Event> events)
	{
		final Map<Integer, Long> back = storage.closeStore(bot);
		back.forEach((itemId, count) -> bot.getItems().takeIn(itemId, count));
		events.add(new DecisionLog.Event(null, back.isEmpty() ? "Closed its private store" : ("Closed its private store with " + describe(back, storage) + " unsold, back in its bag")));
	}

	/**
	 * Called when a cold bot goes hot, before the live character takes over: a cold listing in the town stock comes back to its
	 * bag, so the items are not offered twice.
	 */
	static void recallStore(ColdBot bot, Context context)
	{
		final Storage storage = context.storage();
		if ((storage != null) && storage.storeOpen(bot) && storage.storeStale(bot))
		{
			closeStore(bot, storage, new ArrayList<>());
		}
	}

	/**
	 * The cold side of the shots BUY store: an idle bot short of shots, in the town that sells them, buys what the shelf holds as soon as it
	 * holds a worthwhile batch, through the Merchant's own shelf ({@code Workshop.buyShots}: the shots leave her stock and she is paid once).
	 * The want is not posted again: a bot that hunts without the shots already records them as wanted in {@code ShotDemand}, which is what
	 * the Merchant reads to restock. Same budget rule as the hot BUY line ({@link BotStores#shelfCount}).
	 * @return whether it bought any
	 */
	private static boolean buyIdleShots(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final Workshop shop = context.workshop();
		final int shot = (shop == null) ? 0 : shop.shotFor(bot);
		final ShotCrafting.Recipe recipe = ShotCrafting.byShot(shot);
		if ((recipe == null) || !recipe.saleTown().equals(town.name()))
		{
			return false; // the shelf stands in the sale town only; an idle bot does not travel for it
		}
		final SupplyPlanner.Params supply = supplyFor(bot, context);
		final long spendable = SupplyPlanner.spendable(bot.getAdena(), SupplyPlanner.reserve(bot.getLevel(), bot.getAdena(), supply));
		final long price = Math.max(1L, shop.shotPrice(town.name(), shot));
		final long count = BotStores.shelfCount(SupplyPlanner.soulshotTarget(bot.isRewardClaimed(), supply) - bot.getSoulshots(), Math.max(1L, SupplyPlanner.soulshotMinPurchase(bot.isRewardClaimed(), supply)), shop.onSale(town.name(), shot), price, spendable);
		if ((count <= 0L) || !shop.buyShots(town.name(), shot, count, price))
		{
			return false;
		}
		bot.setAdena(bot.getAdena() - (count * price));
		EconomyLedger.get().money(EconomyLedger.Flow.SHOP_SHOTS, bot, town.name(), count * price);
		bot.setSoulshots(bot.getSoulshots() + count);
		events.add(new DecisionLog.Event(null, "Bought " + DecisionLog.num(count) + " shots from the shop in " + town.name() + " for " + DecisionLog.num(count * price) + " adena (" + DecisionLog.num(price) + " each) while it sat in town"));
		return true;
	}

	/** @return the shots a hot bot asks for in a BUY store: what it lacks, when the shot shelf holds too few to serve it */
	private static List<BotStores.Line> shotBuyLine(ColdBot bot, Context context) // shortcut: the BUY store holds one shots line (potions come from the grocer), see MODULE.md
	{
		final Workshop shop = context.workshop();
		final int shot = (shop == null) ? 0 : shop.shotFor(bot);
		final ShotCrafting.Recipe recipe = ShotCrafting.byShot(shot);
		if (recipe == null)
		{
			return List.of();
		}
		final SupplyPlanner.Params supply = supplyFor(bot, context);
		final long spendable = SupplyPlanner.spendable(bot.getAdena(), SupplyPlanner.reserve(bot.getLevel(), bot.getAdena(), supply));
		final BotStores.Line line = BotStores.buyLine(shot, SupplyPlanner.soulshotTarget(bot.isRewardClaimed(), supply) - bot.getSoulshots(), Math.max(1L, SupplyPlanner.soulshotMinPurchase(bot.isRewardClaimed(), supply)), shop.onSale(recipe.saleTown(), shot), shop.shotPrice(recipe.saleTown(), shot), spendable);
		return (line == null) ? List.of() : List.of(line);
	}

	private static void advanceLife(ColdBot bot, long now, long elapsedMs, Context context, List<DecisionLog.Event> events)
	{
		trackSkills(bot, context, events);
		final String activity = bot.getActivity();
		if (isHunting(activity))
		{
			hunt(bot, now, elapsedMs, context, events);
			return;
		}

		final TravelLeg leg = bot.getLeg();
		if (leg == null)
		{
			// A step without its timing (for example a hand-edited row): resume hunting rather than freeze.
			bot.setActivity(HUNTING);
			return;
		}
		final Town errandTown = ColdLife.IN_TOWN.equals(activity) ? context.catalog().town(bot.getTown()) : null;
		moveTo(bot, (errandTown != null) ? errandPosition(errandTown, leg.from(), leg.startAt(), now, context.travel()) : leg.positionAt(now));
		if (cutShortForClassChange(bot, activity, leg, now, context, events))
		{
			return;
		}
		if (MAMMON.equals(activity) && mammonGone(bot, context))
		{
			finishMammon(bot, context, events); // he despawned or moved on while it walked: it stops and hunts
			return;
		}
		if (AFK.equals(activity) && !leg.done(now) && bearsCursed(bot))
		{
			// It took up a cursed weapon (or was AFK when this rule came in): no more break in town, back to the field.
			events.add(new DecisionLog.Event(null, "Cuts its break short: it bears a cursed weapon and heads back to the field"));
			leaveTown(bot, now, context, events);
			return;
		}
		if (!leg.done(now))
		{
			return;
		}

		switch (activity)
		{
			case ESCAPING:
			{
				arriveInTown(bot, now, context, events, true);
				break;
			}
			case WALKING_TO_TOWN:
			{
				arriveInTown(bot, now, context, events, false);
				break;
			}
			case AFK:
			{
				events.add(new DecisionLog.Event(null, "Back from AFK"));
				leaveTown(bot, now, context, events);
				break;
			}
			case IN_TOWN:
			{
				finishErrands(bot, now, context, events);
				break;
			}
			case TO_ZONE:
			{
				if (startMammon(bot, now, context, events))
				{
					break;
				}
				bot.setLeg(null);
				bot.setActivity(HUNTING);
				events.add(new DecisionLog.Event(null, "Arrived at " + bot.getZone() + " and started hunting"));
				break;
			}
			case MAMMON:
			{
				finishMammon(bot, context, events);
				break;
			}
			case RESTING:
			{
				bot.setLeg(null);
				bot.setActivity(HUNTING); // rested: back to the fight, no need to log every break
				break;
			}
			case DEAD:
			{
				final Town town = context.catalog().town(bot.getTown());
				if (town == null)
				{
					bot.setLeg(null);
					bot.setActivity(HUNTING);
					break;
				}
				ClanHooks.recovered(bot, town.name(), now); // in its clan's hall it leaves with the hall's support buffs
				events.add(new DecisionLog.Event(null, "Back on its feet in " + town.name() + ". Heading to the shops"));
				startErrands(bot, now, context);
				break;
			}
			case TO_TOWN:
			{
				arriveInTown(bot, now, context, events, true);
				break;
			}
			case CLASS_MASTER:
			{
				if (finishQuestVisit(bot, context, events))
				{
					// On to the quest's next stop at once; a hunt or the hand-in goes through the town errands.
					final Town stop = context.catalog().town(bot.getTown());
					if ((stop != null) && walksBack(bot, stop, context))
					{
						events.add(new DecisionLog.Event(null, "Walks back to " + stop.name() + " (about " + minutes(TravelLeg.walk(point(bot), shopsOf(stop), 0L, context.travel().moveSpeed()).durationMs()) + ")"));
						startErrands(bot, now, context); // the walk to the shops and the gatekeeper, from where it stands
						break;
					}
					if ((stop == null) || !visitClassMaster(bot, stop, now, context, events))
					{
						finishErrands(bot, now, context, events);
					}
					break;
				}
				finishClassMaster(bot, now, context, events);
				// Class masters also teach skills: learn what the (new) class can, when this one is its trainer.
				final Town town = context.catalog().town(bot.getTown());
				if ((town != null) && ((town.trainer(bot.getClassId()) != null) || (town.master(ClassPath.trainer(bot.getClassId())) != null)))
				{
					learnSkills(bot, town, context, events);
				}
				finishErrands(bot, now, context, events); // the shopping it put off to see the master first
				break;
			}
			case TRAINER:
			{
				learnSkills(bot, context.catalog().town(bot.getTown()), context, events);
				leaveTown(bot, now, context, events);
				break;
			}
			case NEWBIE_GUIDE:
			{
				finishNewbieGuide(bot, now, context, events);
				finishErrands(bot, now, context, events); // the shopping it put off to see the guide first
				break;
			}
			case SIGNS_PRIEST:
			{
				finishPriest(bot, context, events);
				finishErrands(bot, now, context, events); // the shopping it put off to see the priestess first
				break;
			}
			case TO_ENTRANCE:
			{
				enterDungeon(bot, now, context, events);
				break;
			}
			case RAIDING:
			{
				break; // the raid director ends the raid and sends the party home
			}
			case CLAN_QUEST:
			{
				break; // the clan director ends the quest and sends its members home
			}
			case SIEGING:
			{
				break; // the siege director ends the siege and sends the clan home
			}
			case FESTIVAL:
			{
				break; // the festival director ends the festival and sends the party home
			}
			case FISHING:
			{
				break; // the fishing tick ends the trip and sends it back to town
			}
			case CRAFTING:
			{
				finishCrafting(bot, now, context, events);
				break;
			}
			case CRAFT_RETURN:
			{
				arriveFromIsle(bot, now, context, events);
				break;
			}
			case DELIVERING:
			{
				listCarry(bot, context, events);
				// Crafting trips come before the trainer in the town errands, so the skills it has waiting are learned now.
				if (!visitTrainer(bot, context.catalog().town(bot.getTown()), now, context, events))
				{
					leaveTown(bot, now, context, events);
				}
				break;
			}
			case GEAR_SHOP:
			{
				beginGearCraft(bot, now, context, events);
				break;
			}
			case GEAR_CRAFT:
			{
				finishGearCraft(bot, now, context, events);
				break;
			}
			case GEAR_MEET:
			{
				leaveTown(bot, now, context, events);
				break;
			}
			default:
			{
				bot.setLeg(null);
				bot.setActivity(HUNTING);
				break;
			}
		}
	}

	/**
	 * What a bot needs from town, read in one place: the planner's errands (class change, skills, gear, the Merchant's craft)
	 * and whether a class change is pending (which also keeps it out of raids). Each errand is the reason (null when there is
	 * none), then the blocker (null when it can go now). The planner and the raid director both read this, so they can not
	 * disagree about what a bot owes itself.
	 * @param classErrand the class change errand
	 * @param skillErrand the skills errand
	 * @param gearErrand the gear errand
	 * @param craftErrand the Merchant's craft errand
	 * @param classPending whether its class change is still to do
	 */
	public record Needs(String[] classErrand, String[] skillErrand, String[] gearErrand, String[] craftErrand, boolean classPending)
	{
		/** @return whether any errand is open and not blocked */
		public boolean anyOpen()
		{
			for (String[] errand : new String[][] {classErrand, skillErrand, gearErrand, craftErrand})
			{
				if ((errand[0] != null) && (errand[1] == null))
				{
					return true;
				}
			}
			return false;
		}
	}

	/**
	 * @param bot the bot
	 * @param town the town it would go to (null when it has none; errands then read as none)
	 * @param context the shared context
	 * @param now the time
	 * @return its needs
	 */
	public static Needs needsOf(ColdBot bot, Town town, Context context, long now)
	{
		return new Needs(classErrand(bot, town, context), skillErrand(bot, town, context), gearErrand(bot, town, context, now), craftErrand(bot, town, context, now), classChangePending(bot, context));
	}

	/**
	 * A bot with a class change to do (its quest under way, or its level due for the next one) is not asked to raid: the class
	 * change comes first.
	 * @param bot the bot
	 * @param life the shared context (class changes are off when it has no quest lengths)
	 * @return whether the bot still has its class change to finish
	 */
	public static boolean classChangePending(ColdBot bot, Context life)
	{
		return (life.classQuestMs() != null) && ((bot.getQuest() != null) || (!bot.isOnSub() && ClassPath.due(bot.getClassId(), bot.getLevel())));
	}

	/**
	 * A class change that falls due while the bot is on its way to a zone, resting or on a break ends that early: the bot
	 * does not wait for the next hunting tick to notice. Only when it can set out for the master (it can afford the way or run).
	 * @return whether the bot's trip was cut short and the step is handled
	 */
	private static boolean cutShortForClassChange(ColdBot bot, String activity, TravelLeg leg, long now, Context context, List<DecisionLog.Event> events)
	{
		if ((context.classQuestMs() == null) || !(AFK.equals(activity) || RESTING.equals(activity) || TO_ZONE.equals(activity)))
		{
			return false;
		}
		progressClassQuest(bot, now, context, events);
		progressPetQuest(bot, context, events);
		progressSideQuest(bot, now, context, events);
		final ClassPath.Quest quest = bot.getQuest();
		if ((quest == null) || !quest.needsMaster())
		{
			return false;
		}
		final boolean onBreak = AFK.equals(activity);
		final Town town = onBreak ? context.catalog().town(bot.getTown()) : townFor(bot, context.catalog().zone(bot.getZone()), context.catalog());
		if ((town == null) || (classErrand(bot, town, context)[1] != null))
		{
			return false;
		}
		if (onBreak)
		{
			events.add(new DecisionLog.Event(null, "Its class change is due: ends its break early"));
			return visitClassMaster(bot, town, now, context, events);
		}
		// On the way to a zone, or resting in one: it stops where it is and hunts, which lets the planner send it to the master.
		events.add(new DecisionLog.Event(null, "Its class change is due: ends " + (TO_ZONE.equals(activity) ? ("its trip to " + bot.getZone()) : "its rest") + " early"));
		if (TO_ZONE.equals(activity))
		{
			moveTo(bot, leg.to());
		}
		bot.setLeg(null);
		bot.setActivity(HUNTING);
		return true;
	}

	/** @return whether a cold bot has a tamed beast's buffs now: it holds Golden Spice and hunts a Beast Farm ground (a hot bot has its real beast) */
	public static boolean beastFed(ColdBot bot, ZoneCatalog catalog)
	{
		return BeastFeeding.enabled() && !bot.isHotLock() && (bot.getItems().held().getOrDefault(BeastFeeding.GOLDEN_SPICE, 0L) > 0L) && huntsBeastFarm(bot, catalog);
	}

	/**
	 * A cold bot hunting a Beast Farm ground feeds its tamed beast the spices it bought: an hour of a beast eats {@link BeastFeeding#spicesPerBeastHour}. A hot bot's
	 * spices are eaten by the real beasts (PhantomManager.tendBeastFeed), so only a cold one is charged here.
	 * The beast's buffs reach its 4.0 body through LivingPopulationManager.withBeastBuffs.
	 */
	private static void feedColdBeast(ColdBot bot, long elapsedMs, Context context)
	{
		final long held = bot.getItems().held().getOrDefault(BeastFeeding.GOLDEN_SPICE, 0L);
		if (!BeastFeeding.enabled() || bot.isHotLock() || (held <= 0L) || (elapsedMs <= 0L) || !huntsBeastFarm(bot, context.catalog()))
		{
			return;
		}
		final double expected = (elapsedMs / 3_600_000.0) * BeastFeeding.spicesPerBeastHour(BeastFeeding.TAMED_MINUTES);
		long eaten = (long) Math.floor(expected);
		if (context.random().nextDouble() < (expected - eaten))
		{
			eaten++;
		}
		bot.getItems().remove(BeastFeeding.GOLDEN_SPICE, Math.min(held, eaten));
	}

	private static void hunt(ColdBot bot, long now, long elapsedMs, Context context, List<DecisionLog.Event> events)
	{
		final Zone inside = context.catalog().zone(bot.getZone());
		if ((inside != null) && inside.isSevenSigns() && !mayEnter(bot, inside))
		{
			thrownOut(bot, inside, now, context, events);
			return;
		}
		feedColdBeast(bot, elapsedMs, context);
		// Cold sim 4.0: the fight loop drank its potions, rested and rolled its deaths fight by fight; only the planning below runs.
		if (bot.getColdModel() == 4)
		{
			plan(bot, now, context, events);
			return;
		}
		// Drink potions as if taking real damage while hunting. Fractional rates are rolled so the average is right.
		double perHour = potionCeiling(bot, context.travel().potionsPerHour() * LivingSupplies.potionUseFactor(bot.getClassId()));
		if (bot.getPartyDeathsPerHour() >= 0.0)
		{
			// In a party with a healer it drinks none; in a party of living bots with none, its share of what it drinks alone
			// (the monsters hit one member at a time).
			perHour = (bot.getPartyPotionShare() > 0.0) ? (bot.getPartyPotionShare() * ((bot.getPotionUse() >= 0.0) ? bot.getPotionUse() : perHour)) : 0.0;
		}
		else if (bot.getPotionUse() >= 0.0)
		{
			perHour = bot.getPotionUse(); // weighed against resting by the hunting span
		}
		final ZoneCombat model = context.combat();
		if ((model != null) && model.knows(bot.getZone()) && (bot.getPotions() > 0) && (bot.getPartyDeathsPerHour() < 0.0) && (bot.getPotionUse() < 0.0))
		{
			perHour = model.potionsPerHour(bot.getZone(), bot.getClassId(), bot.getLevel(), statsOf(bot, context.gear(), model), 1.0, perHour); // only what its hunting gives a use for
		}
		final double expected = (Math.max(0L, elapsedMs) / 3_600_000.0) * perHour;
		long drunk = (long) Math.floor(expected);
		if (context.random().nextDouble() < (expected - drunk))
		{
			drunk++;
		}
		if (drunk > 0)
		{
			bot.setPotions(Math.max(0L, bot.getPotions() - drunk));
		}

		final ZoneCatalog catalog = context.catalog();
		final Zone zone = catalog.zone(bot.getZone());

		// Only a cold bot's hunt is imagined: a hot one fights, rests and dies for real.
		if ((context.risk() != null) && !bot.isHotLock() && (zone != null) && (elapsedMs > 0))
		{
			if (dies(bot, zone, now, elapsedMs, context, events) || rests(bot, now, elapsedMs, context))
			{
				return;
			}
		}
		plan(bot, now, context, events);
	}

	/** @return whether a bot that was in the activity {@code before} and is now in {@code after} has set off from its hunt on an area walk (the hot bot must stop hunting first) */
	public static boolean walksOnFromHunt(String before, String after)
	{
		return isHunting(before) && TO_ZONE.equals(after);
	}

	/**
	 * Points the zone names a saved bot holds (its zone, farming zone and dry zone) at a zone that exists now. The death and avoid names of its
	 * risk stay as they are: they are grounds, and an old saved zone name is the ground it became, which the avoid checks match for every area of it
	 * (moving one to a single area would shrink the avoid to that area on every restart).
	 * @param bot the loaded bot
	 * @param catalog the zones
	 * @return the zone name it holds after the move
	 */
	public static String migrateZones(ColdBot bot, ZoneCatalog catalog)
	{
		final int level = bot.getLevel();
		// Where it stands while it hunts, or where its walk ends while on the way: the area it is told it hunts is the one it is in or heads for.
		final TravelLeg leg = bot.getLeg();
		final Point near = (TO_ZONE.equals(bot.getActivity()) && (leg != null)) ? leg.to() : (isHunting(bot.getActivity()) ? point(bot) : null);
		bot.setZone(catalog.migrated(bot.getZone(), level, near));
		bot.setFarming(catalog.migrated(bot.getFarming(), level));
		bot.setDry(catalog.migrated(bot.getDryZone(), level), bot.getDryMs());
		return bot.getZone();
	}

	/** A hunting bot's planning: its wish list, class quest, zone choice and errands (after the span's hunting is settled). */
	private static void plan(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final ZoneCatalog catalog = context.catalog();
		final Zone zone = catalog.zone(bot.getZone());
		final Town town = townFor(bot, zone, catalog);
		refreshWish(bot, town, now, context);
		progressClassQuest(bot, now, context, events);
		progressPetQuest(bot, context, events);
		progressSideQuest(bot, now, context, events);
		String betterZone = null;
		String moveReason = null;
		boolean lastResort = false; // betterZone is a walk-fallback pick made while too poor: not worth holding the bot to later
		if (town != null)
		{
			final long budget = SupplyPlanner.spendable(purse(bot), context.supply().reserveFloor());
			final String farmedBefore = bot.getFarming();
			final ZoneChooser.Situation here = situation(bot, zone, town, budget, now, context);
			final ZoneChooser.Choice choice = ZoneChooser.choose(here, catalog, null);
			if ((choice != null) && ((zone == null) || !choice.zone().name().equals(zone.name())))
			{
				betterZone = choice.zone().name();
				moveReason = ZoneChooser.leaveReason(here, catalog);
				final String leaveWhy = moveReason; // an avoided zone stays the reason: the party planner sends such a bot at once
				final int wanted = (context.storage() == null) ? 0 : context.storage().chasing(bot);
				if ((moveReason != null) && (wanted > 0) && (bot.getFarming() == null))
				{
					final String name = context.storage().name(wanted);
					moveReason = "it hunts " + ((name == null) ? ("item " + wanted) : name) + " there for a crafter's wanted list";
				}
				else if ((moveReason != null) && (bot.getFarming() != null))
				{
					moveReason = "it farms adena there for " + bot.getSaving() + " (" + DecisionLog.num(bot.getSavingGap()) + " adena short), faster than leveling would earn it";
				}
				else if ((moveReason != null) && (farmedBefore != null) && (zone != null) && farmedBefore.equals(zone.name()))
				{
					moveReason = "it is done farming adena for its goal and goes back to leveling";
				}
				if (ZoneChooser.isAvoidMove(leaveWhy))
				{
					moveReason = leaveWhy;
				}
			}
			else if ((choice == null) && (zone != null) && (bot.getLevel() > zone.lastLevel()))
			{
				// Outleveled and too poor for any gatekeeper: a zone that fits on its own land is still a walk away.
				final ZoneChooser.Choice walk = ZoneChooser.walkFallback(situation(bot, zone, town, budget, now, context), catalog);
				if ((walk != null) && walk.zone().suits(bot.getLevel()) && !walk.zone().name().equals(zone.name()))
				{
					betterZone = walk.zone().name();
					lastResort = true;
				}
			}
		}

		final ZoneChooser.Choice questWay = (town == null) ? null : questWay(bot, town, now, context);
		if (questWay != null)
		{
			lastResort = false;
			betterZone = ((zone == null) || !questWay.zone().name().equals(zone.name())) ? questWay.zone().name() : null; // the quest's monsters are where it hunts them
		}

		final SupplyPlanner.Prices prices = plannedPrices(bot, context);
		// It plans with what it will have once its loot is sold, which it does first thing in town.
		final Needs needs = needsOf(bot, town, context, now);
		final String[] classErrand = needs.classErrand();
		final String[] skillErrand = needs.skillErrand();
		final String[] gearErrand = needs.gearErrand();
		final String[] craftErrand = needs.craftErrand();
		final String[] bagErrand = bagErrand(bot, context);
		final String[] arrowErrand = arrowErrand(bot, context);
		final String newbieErrand = newbieErrand(bot, town, now, context);
		final GoalPlanner.View view = new GoalPlanner.View(bot.getLevel(), purse(bot), bot.getPotions(), bot.getSoulshots(), bot.getEscapes(), bot.getGearTier(), bot.isRewardClaimed(), (zone == null) ? null : zone.name(), (zone == null) ? 0 : zone.minLevel(), (zone == null) ? 0 : zone.maxLevel(), betterZone, classErrand[0], classErrand[1], skillErrand[0], skillErrand[1], gearErrand[0], gearErrand[1], gearErrand[2], (zone == null) ? 0 : zone.lastLevel(), craftErrand[0], craftErrand[1], bagErrand[0], bagErrand[1], arrowErrand[0], arrowErrand[1], (arrowErrand[0] != null) && ((bot.getArrows() == 0L) || (bot.getArrowItem() != arrowFor(bot, context))), moveReason, newbieErrand);
		final GoalPlanner.Plan alone = GoalPlanner.plan(view, prices, supplyFor(bot, context), LivingSupplies.isMystic(bot.getClassId()));
		final GoalPlanner.Plan plan = (bot.getParty() != 0L) ? GoalPlanner.inParty(alone) : alone; // routine errands wait while it hunts with a party
		final boolean relocating = plan.chosen().goal() == GoalPlanner.Goal.RELOCATE;
		final boolean waits = relocating && (zone != null) && areaWalkWaits(bot, zone, (betterZone == null) ? null : catalog.zone(betterZone), now, context);
		final boolean told = waits && goalLabel(GoalPlanner.Goal.RELOCATE).equals(bot.getGoal()); // the wait already said so
		bot.setGoal(goalLabel(plan.chosen().goal()));
		if (!told)
		{
			events.add(new DecisionLog.Event(planKey(plan), GoalPlanner.describe(plan)));
		}
		if (relocating)
		{
			bot.setMoveTarget((lastResort || waits) ? null : betterZone); // the town stop goes where the plan decided (leaveTown), not where a fresh pick lands; never an area the cooldown holds back
		}
		else if (plan.chosen().goal() == GoalPlanner.Goal.HUNT)
		{
			bot.setMoveTarget(null);
		}

		if (waits && plan.considered().stream().noneMatch(c -> (c.goal() == GoalPlanner.Goal.TOWN) && c.available()))
		{
			// The cooldown between two areas of one ground holds whichever way the move would go: an area it cannot walk to (too far, another
			// floor, water) must not send it through town instead, with a scroll and a fee, to the move it was meant to wait out. A town
			// errand of its own still takes it to town (with no planned move, as above).
			bot.setMoveTarget(null);
			return;
		}
		if (areaWalk(bot, zone, betterZone, plan, now, context, events, moveReason))
		{
			bot.setMoveTarget(null); // walked on, or waiting out the cooldown: a wait must not turn into a town trip to the same area that skips it
			return;
		}

		// Its off-hours (DowntimePercent): a hunter that has nothing else in town goes there anyway and hangs out (see finishErrands).
		final long offUntil = ((bot.getParty() == 0L) && !bearsCursed(bot)) ? offDutyUntil(bot, now) : 0L; // a cursed weapon's bearer takes no off-hours
		final boolean offTrip = (offUntil - now) >= DOWNTIME_TRIP_MIN_MS; // a window nearly over is not worth a scroll or a fee
		if (((plan.chosen().goal() == GoalPlanner.Goal.HUNT) && !offTrip) || (town == null))
		{
			return;
		}
		if (plan.chosen().goal() == GoalPlanner.Goal.HUNT)
		{
			events.add(new DecisionLog.Event(null, "Its off-hours: stops hunting and heads to " + town.name() + " to hang out for about " + minutes(offUntil - now)));
		}

		final Point from = point(bot);
		bot.setTown(town.name());
		// On foot a bot heads straight for the shops; a scroll lands it at the town's arrival point.
		final Point shops = shopsOf(town);
		if (usesEscape(bot, town, context))
		{
			bot.setEscapes(bot.getEscapes() - 1);
			bot.setActivity(ESCAPING);
			// The bot stands still while the scroll is cast, then appears at the town's arrival point (arriveInTown).
			bot.setLeg(TravelLeg.stay(from, now, context.travel().escapeCastMs()));
			events.add(new DecisionLog.Event(null, "Used a Scroll of Escape to " + town.name() + " (" + DecisionLog.num(bot.getEscapes()) + " left)"));
		}
		else if (!catalog.sameLand(from, shops))
		{
			// No scroll, and water between it and the town (an island without a town): it cannot walk, so it goes back
			// the way it came, paying what the gatekeeper's way here cost (FPC-277).
			final ZoneCatalog.Teleport link = (zone == null) ? null : zone.teleportFrom(town.name());
			final long fee = ((link == null) || freeTeleport(bot, context)) ? 0L : Math.min(Math.max(0L, bot.getAdena()), link.fee());
			bot.setAdena(bot.getAdena() - fee);
			EconomyLedger.get().money(EconomyLedger.Flow.TELEPORTS, bot, town.name(), fee);
			bot.setActivity(TO_TOWN);
			bot.setLeg(TravelLeg.stay(from, now, context.travel().escapeCastMs()));
			events.add(new DecisionLog.Event(null, "Has no Scroll of Escape and water lies between it and " + town.name() + ", so takes the gatekeeper's way back" + ((fee > 0) ? (" for " + DecisionLog.num(fee) + " adena") : "")));
		}
		else
		{
			final TravelLeg walk = TravelLeg.walk(from, shops, now, travelSpeed(bot, context.travel().moveSpeed()));
			bot.setActivity(WALKING_TO_TOWN);
			bot.setLeg(walk);
			events.add(new DecisionLog.Event(null, ((bot.getEscapes() > 0) ? (town.name() + " is close, so " + (rides(bot, context.travel().moveSpeed()) ? "rides its strider there" : "walks there")) : ("Has no Scroll of Escape, so walks to " + town.name())) + " (about " + minutes(walk.durationMs()) + ")"));
		}
	}

	/**
	 * A bot whose only reason to leave its area is a better area of the same ground walks there on foot, on the real distance, without
	 * the trip to town and the gatekeeper's fee (the same walking leg a trip from town ends in, so a hot bot walks it as it walks any zone leg).
	 * A bot with a town errand, a party, water or more than a zone walk between the areas goes through town as before.
	 * // shortcut: only the planner's relocate goal walks (a town visit still picks its area through the gatekeeper), and the chooser still prices the area as a gatekeeper trip, upgrade if poor bots miss moves.
	 * @return whether it set off, or stays where it hunts for now (the cooldown, or the other area not clearly better); false when the move goes through town
	 */
	private static boolean areaWalk(ColdBot bot, Zone zone, String betterZone, GoalPlanner.Plan plan, long now, Context context, List<DecisionLog.Event> events, String moveReason)
	{
		final ZoneCatalog catalog = context.catalog();
		final Zone target = (betterZone == null) ? null : catalog.zone(betterZone);
		if ((zone == null) || (target == null) || (plan.chosen().goal() != GoalPlanner.Goal.RELOCATE) || !plan.chosen().available() || (bot.getParty() != 0L) || bot.wantsParty()
			|| target.name().equals(zone.name()) || !target.ground().equals(zone.ground()) || plan.considered().stream().anyMatch(c -> (c.goal() == GoalPlanner.Goal.TOWN) && c.available()))
		{
			return false;
		}
		final Point from = point(bot);
		Point spot = null;
		double reach = Double.MAX_VALUE;
		for (Point candidate : target.spots())
		{
			final double d = walkDistance(from, candidate);
			if (d < reach)
			{
				spot = candidate;
				reach = d;
			}
		}
		// No ramp data: another floor (a height gap over AREA_WALK_Z_GAP) is not walked to, and the height counts toward the distance.
		if ((spot == null) || (reach > ZoneChooser.WALK_RANGE) || (Math.abs(spot.z() - from.z()) > AREA_WALK_Z_GAP) || !catalog.sameLand(from, spot))
		{
			return false;
		}
		// Waiting means it keeps hunting (returns true): falling through would send it to town for the same move, with a scroll and a fee, and the swap would happen anyway.
		if (areaWalkWaits(bot, zone, target, now, context))
		{
			return true;
		}
		countMove(context.occupancy(), zone.name(), target.name());
		bot.setWalkedFrom(null);
		bot.setTown(null);
		bot.setAreaWalkAt(now);
		bot.setZone(target.name());
		bot.setActivity(TO_ZONE);
		bot.setLeg(TravelLeg.walk(from, spot, now, context.travel().moveSpeed()));
		events.add(new DecisionLog.Event(null, "Walks on from " + zone.name() + " to " + target.name() + target.levelsText() + ", the same ground, no trip to town" + ((moveReason == null) ? "" : (": " + moveReason))));
		return true;
	}

	/**
	 * A swap A to B to A: while the area it is in still fits it, it waits out a cooldown after the last walk and moves only for an area clearly better.
	 * A hard exit (mustLeave) is not waited out. Both the area walk and the planned move through town ask this, so neither skips the cooldown.
	 * @return whether a move from the zone to another area of its ground is held back for now
	 */
	private static boolean areaWalkWaits(ColdBot bot, Zone zone, Zone target, long now, Context context)
	{
		if ((target == null) || target.name().equals(zone.name()) || !target.ground().equals(zone.ground()) || !zone.suits(bot.getLevel()))
		{
			return false;
		}
		final ZoneCatalog catalog = context.catalog();
		final ZoneChooser.Situation here = situation(bot, zone, townFor(bot, zone, catalog), SupplyPlanner.spendable(purse(bot), context.supply().reserveFloor()), now, context);
		if (mustLeave(here, zone))
		{
			return false;
		}
		if ((now - bot.getAreaWalkAt()) < AREA_WALK_COOLDOWN_MS)
		{
			return true;
		}
		final double now0 = here.worth(zone);
		final double there = here.worth(target);
		return !Double.isNaN(now0) && !Double.isNaN(there) && (now0 > 0.0) && (there < (now0 / ZoneChooser.POOL_SHARE));
	}

	/** @return whether a hard exit holds in the zone, which no cooldown waits out: a death warning, an avoided area, a zone over its limit, or a loss of more experience than it earns (ZoneChooser.leaveReason) */
	public static boolean mustLeave(ZoneChooser.Situation here, Zone zone)
	{
		return here.warns(zone) || here.avoids(zone) || ZoneChooser.overFull(zone, here) || (here.worth(zone) < 0.0);
	}

	/** How long after an area walk a bot whose area still fits waits before it walks to another. */
	public static final long AREA_WALK_COOLDOWN_MS = 30 * 60_000L;
	/** The height gap (z) between two areas of a ground over which no walk is made without ramp data. */
	public static final int AREA_WALK_Z_GAP = 500;

	/** @return the planar distance and the height gap together: a cliff or another floor is a longer walk */
	private static double walkDistance(Point from, Point to)
	{
		return Math.hypot(from.distance(to), from.z() - to.z());
	}

	private static void arriveInTown(ColdBot bot, long now, Context context, List<DecisionLog.Event> events, boolean escaped)
	{
		final Town town = context.catalog().town(bot.getTown());
		if (town == null)
		{
			bot.setLeg(null);
			bot.setActivity(HUNTING);
			return;
		}
		if (escaped)
		{
			moveTo(bot, town.arrival()); // a walker is already where its walk ended, at the shops
		}
		events.add(new DecisionLog.Event(null, "Arrived in " + town.name() + ". Heading to the shops"));
		startErrands(bot, now, context);
	}

	/**
	 * Where a bot running its errands is: walking from where it started to the grocer, stopping there, walking on to the
	 * gatekeeper and stopping there, the same timing {@link #startErrands} gives the whole visit. Keeps a cold bot in the
	 * middle of town where players see it, rather than parked at the town's arrival point.
	 * @param town the town
	 * @param from where the errands started
	 * @param startAt when they started
	 * @param now the time
	 * @param travel travel tuning
	 * @return the position
	 */
	public static Point errandPosition(Town town, Point from, long startAt, long now, Params travel)
	{
		long elapsed = Math.max(0L, now - startAt);
		Point cursor = from;
		for (Point stop : new Point[]
		{
			town.grocer(),
			town.gatekeeper()
		})
		{
			if (stop == null)
			{
				continue;
			}
			final TravelLeg walk = TravelLeg.walk(cursor, stop, 0L, travel.moveSpeed());
			if (elapsed < walk.durationMs())
			{
				return walk.positionAt(elapsed);
			}
			elapsed -= walk.durationMs();
			if (elapsed < travel.errandStopMs())
			{
				return stop;
			}
			elapsed -= travel.errandStopMs();
			cursor = stop;
		}
		return cursor;
	}

	/** Starts the town errands: walk to the grocer, shop, walk to the gatekeeper. */
	private static void startErrands(ColdBot bot, long now, Context context)
	{
		final Town town = context.catalog().town(bot.getTown());
		final Point at = point(bot);
		long duration = 0L;
		if (town != null)
		{
			final Params travel = context.travel();
			Point cursor = at;
			if (town.grocer() != null)
			{
				duration += TravelLeg.walk(cursor, town.grocer(), 0L, travel.moveSpeed()).durationMs() + travel.errandStopMs();
				cursor = town.grocer();
			}
			if (town.gatekeeper() != null)
			{
				duration += TravelLeg.walk(cursor, town.gatekeeper(), 0L, travel.moveSpeed()).durationMs() + travel.errandStopMs();
			}
		}
		bot.setActivity(IN_TOWN);
		bot.setLeg(TravelLeg.stay(at, now, duration));
	}

	/** Adena plus what its loot and the items it does not keep will sell for: its purse once it has sold up in town. */
	static long purse(ColdBot bot)
	{
		return Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + Math.max(0L, bot.getLoot()) + bot.getItemsWorth());
	}

	/**
	 * Rolls whether this span of hunting went wrong. A dead bot loses experience, goes back to the nearest town to recover
	 * and then runs its errands like any visit (selling loot and restocking), and after its second death in a zone within
	 * the avoidance window it stays away from that zone for a while.
	 * @return whether it died
	 */
	private static boolean dies(ColdBot bot, Zone zone, long now, long elapsedMs, Context context, List<DecisionLog.Event> events)
	{
		final ColdRisk.Params risk = context.risk();
		final GearShop shop = context.gear();
		// Gear behind its level: tiers not bought yet, or with gear kept per slot, grades its weapon or chest armor lag.
		final int gearHave = (shop == null) ? bot.getGearTier() : 0;
		final int gearWant = (shop == null) ? SupplyPlanner.tierCeiling(bot.getLevel(), context.supply()) : LivingGear.behind(gearOf(bot), bot.getLevel(), shop.items());
		final ZoneCombat combat = context.combat();
		// The HP model's deaths an hour, in the party or alone, are the answer as they are; without rest data for the zone the old factor times the base rate applies.
		final boolean zoned = (combat != null) && combat.knows(zone.name());
		final double modelRate = (bot.getPartyDeathsPerHour() >= 0.0) ? bot.getPartyDeathsPerHour() : ((bot.getPartyDeathFactor() <= 0.0) && zoned) ? combat.deathsPerHour(zone.name(), bot.getClassId(), bot.getLevel(), statsOf(bot, shop, combat)) : -1.0;
		final double zoneFactor = (bot.getPartyDeathFactor() > 0.0) ? bot.getPartyDeathFactor() : zoned ? combat.deathFactor(zone.name(), bot.getClassId(), bot.getLevel(), statsOf(bot, shop, combat)) : 0.0;
		final ColdRisk.Danger danger = (modelRate >= 0.0) ? ColdRisk.fromRate(modelRate, bot.getPotions()) : ColdRisk.danger(risk, bot.getLevel(), zone.minLevel(), zone.maxLevel(), bot.getPotions(), gearHave, gearWant, bot.getClassId(), zoneFactor);
		if (context.random().nextDouble() >= ColdRisk.deathChance(danger.deathsPerHour(), elapsedMs))
		{
			return false;
		}
		return died(bot, zone, now, context, events, danger.reasons().isEmpty() ? "" : (" (" + String.join(", ", danger.reasons()) + ")"));
	}

	/**
	 * A bot died hunting (2.0's roll above, or cold sim 4.0's fight loop): it loses experience, goes back to the nearest town to
	 * recover and then runs its errands like any visit, and after its second death in a zone within the avoidance window it
	 * stays away from that zone for a while.
	 * @param why the reason shown in its decision log ("" for none)
	 * @return whether the death was carried out (false only without a town to go back to)
	 */
	public static boolean died(ColdBot bot, Zone zone, long now, Context context, List<DecisionLog.Event> events, String why)
	{
		final ColdRisk.Params risk = context.risk();
		final Town town = townFor(bot, zone, context.catalog());
		if (town == null)
		{
			return false;
		}

		final long lost = deathExpLoss(bot, context);
		bot.setExpIntoLevel(bot.getExpIntoLevel() - lost);
		bot.setDeaths(bot.getDeaths() + 1);
		bot.setMoveTarget(null);
		bot.setNewbieBuff(0L, 0); // buffs do not survive a death
		final ColdRisk.State after = ColdRisk.died(bot.getRisk(), zone.ground(), now, risk);
		final boolean avoidsNow = after.avoids(zone.name(), zone.ground(), now) && !bot.getRisk().avoids(zone.name(), zone.ground(), now);
		bot.setRisk(after);

		events.add(new DecisionLog.Event(null, "Died in " + zone.name() + why + " and lost " + DecisionLog.num(lost) + " exp. Went back to " + town.name() + " to recover" + ((avoidsNow || newbieGrounds(bot, zone.name(), context)) ? "" : (". Wary of " + zone.name() + " now: picks another zone that fits if there is one"))));
		if (avoidsNow)
		{
			events.add(new DecisionLog.Event(null, "Died twice in " + zone.ground() + ": stays away from it for " + minutes(risk.avoidMs()) + " and picks easier zones meanwhile"));
		}
		moveTo(bot, town.arrival());
		bot.setTown(town.name());
		bot.setActivity(DEAD);
		bot.setLeg(TravelLeg.stay(town.arrival(), now, ClanHooks.recoverMs(bot, town.name(), risk.recoverMs())));
		return true;
	}

	/**
	 * A raid party wiped and tries again: the bot dies and loses experience as for any death, but stays with the party (it runs back to the boss).
	 */
	/**
	 * Whether a bot would go into a raid with potions: it has them, or a stop at the grocer (with its loot sold first) would
	 * leave it with enough. A bot that is out of potions and too poor to buy any would only die in the fight, so the raid
	 * director leaves it hunting. (Its other needs, such as gear, do not matter for a raid.)
	 * @param bot the bot
	 * @param context the shared context
	 * @return whether it can be ready for a raid
	 */
	public static boolean canSupplyForRaid(ColdBot bot, Context context)
	{
		final SupplyPlanner.Params supply = supplyFor(bot, context);
		if (!SupplyPlanner.potionsLow(bot.getPotions(), supply))
		{
			return true;
		}
		final SupplyPlanner.Prices listed = pricesFor(bot, context);
		final SupplyPlanner.Prices prices = new SupplyPlanner.Prices(listed.potion(), gradedShots(bot, context) ? NO_GROCER_SHOTS : listed.soulshot(), listed.escape(), NO_GROCER_SHOTS);
		final long adena = purse(bot);
		final SupplyPlanner.Purchase bought = SupplyPlanner.shop(bot.getLevel(), adena, bot.getEscapes(), bot.getPotions(), bot.getSoulshots(), bot.getGearTier(), bot.isRewardClaimed(), prices, supply);
		return !SupplyPlanner.potionsLow(bot.getPotions() + bought.potions(), supply);
	}

	/**
	 * A bot picked for a raid stops at the nearest grocer first and stocks up on what the fight uses: it sells its loot, then
	 * buys potions, soulshots and scrolls up to its usual stock with what it can spend. It buys no gear (that waits for its
	 * next town visit) and no D or better shots (those come only from the Merchant's shops).
	 * @param bot the bot
	 * @param context the world
	 * @param events receives what it did
	 */
	public static void prepareForRaid(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final Town town = context.catalog().nearestShoppingTown(point(bot));
		if ((town == null) || !town.hasGrocer())
		{
			return;
		}
		sellItems(bot, town, context, events);
		final SupplyPlanner.Prices listed = pricesFor(bot, context);
		final SupplyPlanner.Prices prices = new SupplyPlanner.Prices(listed.potion(), gradedShots(bot, context) ? NO_GROCER_SHOTS : listed.soulshot(), listed.escape(), NO_GROCER_SHOTS);
		final SupplyPlanner.Params supply = supplyFor(bot, context);
		final SupplyPlanner.Purchase bought = SupplyPlanner.shop(bot.getLevel(), bot.getAdena(), bot.getEscapes(), bot.getPotions(), bot.getSoulshots(), bot.getGearTier(), bot.isRewardClaimed(), prices, supply);
		if (!bought.any())
		{
			return;
		}
		bot.setAdena(Math.max(0L, bot.getAdena() - bought.cost()));
		EconomyLedger.get().money(EconomyLedger.Flow.SUPPLIES, bot, town.name(), bought.cost());
		bot.setEscapes(bot.getEscapes() + bought.escapes());
		addBoughtPotions(bot, context, bought.potions());
		bot.setSoulshots(bot.getSoulshots() + bought.soulshots());
		events.add(new DecisionLog.Event(null, "Stopped at the grocer in " + town.name() + " to stock up for the raid: " + describe(bought, bot.getGearTier(), LivingSupplies.isMystic(bot.getClassId())) + " for " + DecisionLog.num(bought.cost()) + " adena"));
	}

	/** The experience a death costs this bot: the real death rate for its level, never more than it has into the level. */
	private static long deathExpLoss(ColdBot bot, Context context)
	{
		return Math.min(bot.getExpIntoLevel(), Math.round(context.expToNext().applyAsLong(bot.getLevel()) * (ColdRisk.expLossPercent(bot.getLevel()) / 100.0)));
	}

	/**
	 * A bot whose clan lost a fight against another clan at a castle (contested siege or defence, on paper): it pays a death, the experience it costs, where it stands.
	 * @param bot the bot
	 * @param against what beat it
	 * @param context the shared context
	 * @param events where the decision is logged
	 */
	static void lostClash(ColdBot bot, String against, Context context, List<DecisionLog.Event> events)
	{
		final long lost = deathExpLoss(bot, context);
		bot.setExpIntoLevel(bot.getExpIntoLevel() - lost);
		bot.setDeaths(bot.getDeaths() + 1);
		events.add(new DecisionLog.Event(null, "Fell to " + against + " and lost " + DecisionLog.num(lost) + " exp"));
	}

	/** Fell to an enemy clan's member in a clan war skirmish (Phase 6): a clan war death costs a quarter of the usual experience (the server's rule). */
	static void lostWarSkirmish(ColdBot bot, String against, Context context, List<DecisionLog.Event> events)
	{
		final long lost = deathExpLoss(bot, context) / 4L;
		bot.setExpIntoLevel(bot.getExpIntoLevel() - lost);
		bot.setDeaths(bot.getDeaths() + 1);
		events.add(new DecisionLog.Event(null, "Fell to " + against + " and lost " + DecisionLog.num(lost) + " exp"));
	}

	/**
	 * A party member that fell and was raised on the spot by a member's resurrection: the death counts, and the experience it costs minus the share the
	 * raise gave back (Player.restoreExp).
	 * @param bot the bot
	 * @param restorePercent the experience percent the raise gave back
	 * @param context the shared context
	 * @param events where the decision is logged
	 */
	static void raisedInParty(ColdBot bot, double restorePercent, Context context, List<DecisionLog.Event> events)
	{
		final long lost = Math.round(deathExpLoss(bot, context) * (1.0 - (Math.max(0.0, Math.min(100.0, restorePercent)) / 100.0)));
		bot.setExpIntoLevel(bot.getExpIntoLevel() - lost);
		bot.setDeaths(bot.getDeaths() + 1);
		events.add(new DecisionLog.Event(null, "Fell in its party's fight and was raised (" + Math.round(restorePercent) + "% of the experience back), lost " + DecisionLog.num(lost) + " exp"));
	}

	static void wipedInRaid(ColdBot bot, String bossName, Context context, List<DecisionLog.Event> events)
	{
		final long lost = deathExpLoss(bot, context);
		bot.setExpIntoLevel(bot.getExpIntoLevel() - lost);
		bot.setDeaths(bot.getDeaths() + 1);
		bot.setNewbieBuff(0L, 0);
		events.add(new DecisionLog.Event(null, "The party wiped on " + bossName + " and it lost " + DecisionLog.num(lost) + " exp. It runs back with the party for another try"));
	}

	/**
	 * A member of a raid party died in the fight: the experience a death costs, then it recovers in the town the party came back to.
	 * @param bot the bot
	 * @param town the town it recovers in
	 * @param bossName the boss
	 * @param now when
	 * @param context the shared context
	 * @param events where the decision is logged
	 */
	static void diedInRaid(ColdBot bot, Town town, String bossName, long now, Context context, List<DecisionLog.Event> events)
	{
		final long lost = deathExpLoss(bot, context);
		bot.setExpIntoLevel(bot.getExpIntoLevel() - lost);
		bot.setDeaths(bot.getDeaths() + 1);
		bot.setNewbieBuff(0L, 0);
		events.add(new DecisionLog.Event(null, "Died fighting " + bossName + " and lost " + DecisionLog.num(lost) + " exp. Recovers in " + town.name()));
		moveTo(bot, town.arrival());
		bot.setTown(town.name());
		bot.setActivity(DEAD);
		bot.setLeg(TravelLeg.stay(town.arrival(), now, ClanHooks.recoverMs(bot, town.name(), context.risk().recoverMs())));
	}

	/**
	 * A hot bot died for real and its character went back to a town, the way a player does (the experience loss was the
	 * game's own). The row follows: it recovers in the nearest town with shops, then runs its errands like any visit, and
	 * a second death in the same zone keeps it away from that zone for a while, as for a cold death.
	 * @param bot the row
	 * @param where where the character stands up again
	 * @param now when
	 * @param context the shared context
	 * @param events where the decision is logged
	 * @return the town it recovers in, or {@code null} if no town is known (the row is left as it was)
	 */
	public static Town diedHot(ColdBot bot, Point where, long now, Context context, List<DecisionLog.Event> events)
	{
		final Town town = context.catalog().nearestShoppingTown(where);
		if (town == null)
		{
			return null;
		}
		final ColdRisk.Params risk = context.risk();
		final String zone = bot.getZone();
		final Zone died = (zone == null) ? null : context.catalog().zone(zone);
		final String ground = (died == null) ? zone : died.ground();
		bot.setDeaths(bot.getDeaths() + 1);
		bot.setMoveTarget(null);
		bot.setNewbieBuff(0L, 0);
		final ColdRisk.State after = ColdRisk.died(bot.getRisk(), ground, now, risk);
		final boolean avoidsNow = (zone != null) && after.avoids(zone, ground, now) && !bot.getRisk().avoids(zone, ground, now);
		bot.setRisk(after);
		events.add(new DecisionLog.Event(null, "Died" + ((zone == null) ? "" : (" in " + zone)) + " while hot and went back to " + town.name() + " to recover"));
		if (avoidsNow)
		{
			events.add(new DecisionLog.Event(null, "Died twice in " + ground + ": stays away from it for " + minutes(risk.avoidMs()) + " and picks easier zones meanwhile"));
		}
		moveTo(bot, where);
		bot.setTown(town.name());
		bot.setActivity(DEAD);
		bot.setLeg(TravelLeg.stay(where, now, ClanHooks.recoverMs(bot, town.name(), risk.recoverMs())));
		return town;
	}

	/**
	 * Sits down for a rest once it has hunted long enough since the last one, as a player recovers HP and MP between
	 * fights. Casters and archers rest longer. Only without the zone model's rest estimate, which replaces it.
	 * @return whether it sat down
	 */
	private static boolean rests(ColdBot bot, long now, long elapsedMs, Context context)
	{
		final ColdRisk.Params risk = context.risk();
		if ((context.combat() != null) && context.combat().restModeled(bot.getZone()))
		{
			// The zone model already takes the sitting out of the kill rate; a fixed rest on top would count it twice.
			bot.setRisk(bot.getRisk().withHunted(0L));
			return false;
		}
		final long hunted = bot.getRisk().huntedSinceRestMs() + elapsedMs;
		if ((risk.restEveryMs() <= 0) || (risk.restMs() <= 0) || (hunted < risk.restEveryMs()))
		{
			bot.setRisk(bot.getRisk().withHunted(hunted));
			return false;
		}
		bot.setRisk(bot.getRisk().withHunted(0L));
		bot.setActivity(RESTING);
		bot.setLeg(TravelLeg.stay(point(bot), now, ColdRisk.restMs(risk, bot.getClassId())));
		return true;
	}

	private static void finishErrands(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final ZoneCatalog catalog = context.catalog();
		final Town town = catalog.town(bot.getTown());
		if (town == null)
		{
			bot.setLeg(null);
			bot.setActivity(HUNTING);
			return;
		}

		// Whatever brought it to town (a hunting trip, a death, a raid whose experience made levels), it looks at its class
		// change again before anything else: the quest may have fallen due while it was away from hunting.
		progressClassQuest(bot, now, context, events);
		progressPetQuest(bot, context, events);
		progressSideQuest(bot, now, context, events, true);

		// Quests given here: hand in what is ready and take new ones, before the shopping (a reward may be potions or shots).
		townQuests(bot, town, context, events);
		couponWeapons(bot, town, context, events);
		lookAtMerchantOfMammon(bot, context, events);

		// Sell the loot gathered while hunting, then shop at the grocer with the proceeds.
		sellItems(bot, town, context, events);
		sellOldShots(bot, town, context, events);
		sellOldArrows(bot, town, context, events);

		// Its class change comes before any shopping, and what it buys cannot eat the money for the way to the class master:
		// the fees of the whole route stay in the purse and only the rest buys supplies, potions on the way.
		final long hold = classTripHold(bot, town, context) + questCost(bot, context); // and a pet quest's paid stop (Maria's materials) is saved for
		final long weaponHold = bridgeHold(bot, town, context); // an unarmed bot's weapon money is not spent on shots
		if (hold > 0L)
		{
			shopAtGrocer(bot, town, context, events, hold + weaponHold);
		}
		if (visitClassMaster(bot, town, now, context, events) || visitPriest(bot, town, now, context))
		{
			return;
		}
		if ((town.newbieGuide() != null) && visitGuide(bot, town, now, context, events))
		{
			return;
		}
		if (hold <= 0L)
		{
			shopAtGrocer(bot, town, context, events, weaponHold);
		}
		// No guide here: it shops first, then takes the gatekeeper to a town with one.
		if ((town.newbieGuide() == null) && visitGuide(bot, town, now, context, events))
		{
			return;
		}

		// D and better shots come from the Merchant's shops, in Gludio (D) and Giran (C to S).
		if (shopForShots(bot, town, now, context, events))
		{
			bot.setShoppedAt(now);
			return;
		}

		// A Merchant puts its adena into shots for the hunters' unmet demand before it spends any on its own gear.
		if (craftTrip(bot, town, now, context, events))
		{
			bot.setShoppedAt(now);
			return;
		}

		// Gear, piece by piece, with what is left after supplies (while it saves for a paid quest stop, only a stop-gap weapon, or none with BridgeWeapon off).
		final boolean saving = questCost(bot, context) > 0L;
		if (_bridgeWeapon || !saving)
		{
			shopGear(bot, town, context, events, now, saving);
			if (!saving) // the quest's adena and its stop-gap weapon come first: no dyes, and no augment on a weapon it means to replace
			{
				shopHennas(bot, town, context, events); // with what the gear left
				augmentWeapon(bot, town, context, events);
			}
		}
		sellOldShots(bot, town, context, events); // a weapon bought just now may have made its shots useless
		sellOldArrows(bot, town, context, events); // and a new bow its arrows
		// Arrows for the bow it wears now, also its first bow: with none to sell before, the grocer run above still saw it
		// without a bow and bought none, so it left town unable to shoot (FPC-385).
		buyArrows(bot, town, context, events, 0L);
		bot.setShoppedAt(now);

		// Gear the Merchant has crafted is on sale in Gludio and Giran: a hunter that can still afford a better piece of hers goes there.
		if (shopForCraftedGear(bot, town, now, context, events))
		{
			return;
		}

		// Business with a class master or its trainer comes before any break.
		if (visitClassMaster(bot, town, now, context, events) || visitTrainer(bot, town, now, context, events))
		{
			return;
		}

		// Now and then a break before heading out, like a player stepping away from the keyboard. Not every visit.
		final Params travel = context.travel();
		if ((travel.afkChancePercent() > 0) && !bearsCursed(bot) && (context.random().nextInt(100) < travel.afkChancePercent()))
		{
			final long span = Math.max(0L, travel.afkMaxMs() - travel.afkMinMs());
			final long afk = travel.afkMinMs() + ((span > 0) ? (long) (context.random().nextDouble() * span) : 0L);
			bot.setActivity(AFK);
			bot.setLeg(TravelLeg.stay(point(bot), now, afk));
			events.add(new DecisionLog.Event(null, "Went AFK in " + town.name() + " for " + minutes(afk)));
			return;
		}
		leaveTown(bot, now, context, events);
	}

	/**
	 * Adena a bot keeps out of the shops for its class master: the fees of the whole gatekeeper route and the reserve floor.
	 * Nothing when the master is in this town, the gatekeepers are free for it, or it cannot cover the route anyway (it runs).
	 */
	private static long classTripHold(ColdBot bot, Town town, Context context)
	{
		final ClassPath.Quest quest = bot.getQuest();
		if ((context.classQuestMs() == null) || (quest == null) || !quest.needsMaster() || freeTeleport(bot, context))
		{
			return 0L;
		}
		final String script = ClassPath.master(bot.getClassId(), quest.target());
		if ((script == null) || (town.master(script) != null))
		{
			return 0L;
		}
		final ZoneCatalog.Route route = context.catalog().masterRoute(script, town);
		if ((route == null) || (route.fee() <= 0L))
		{
			return 0L;
		}
		final long hold = route.fee() + context.supply().reserveFloor();
		return (hold <= bot.getAdena()) ? hold : 0L;
	}

	/** Buys supplies at the grocer with what is left after {@code hold}, which stays in the purse. */
	private static void shopAtGrocer(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events, long hold)
	{
		if (!town.hasGrocer())
		{
			return;
		}
		final long spendable = Math.max(0L, bot.getAdena() - hold);
		final SupplyPlanner.Prices listed = pricesFor(bot, context);
		// The grocer sells no grade shots only: D and better come from the shops, or from nobody yet.
		final SupplyPlanner.Prices prices = gradedShots(bot, context) ? new SupplyPlanner.Prices(listed.potion(), NO_GROCER_SHOTS, listed.escape(), listed.nextTier()) : listed;
		final SupplyPlanner.Params supply = supplyFor(bot, context);
		final SupplyPlanner.Purchase bought = SupplyPlanner.shop(bot.getLevel(), spendable, bot.getEscapes(), bot.getPotions(), bot.getSoulshots(), bot.getGearTier(), bot.isRewardClaimed(), prices, supply);
		if (bought.any())
		{
			bot.setAdena(Math.max(0L, bot.getAdena() - bought.cost()));
			EconomyLedger.get().money(EconomyLedger.Flow.SUPPLIES, bot, town.name(), bought.cost());
			bot.setEscapes(bot.getEscapes() + bought.escapes());
			addBoughtPotions(bot, context, bought.potions());
			bot.setSoulshots(bot.getSoulshots() + bought.soulshots());
			if (bought.upgraded())
			{
				bot.setGearTier(bot.getGearTier() + 1);
			}
			events.add(new DecisionLog.Event(null, "Shopped in " + town.name() + ": " + describe(bought, bot.getGearTier(), LivingSupplies.isMystic(bot.getClassId())) + " for " + DecisionLog.num(bought.cost()) + " adena (keeps " + DecisionLog.num(SupplyPlanner.reserve(bot.getLevel(), spendable, supply)) + " in reserve" + ((hold > 0L) ? (" and " + DecisionLog.num(hold) + " held back for the way to its class master or a weapon") : "") + ")"));
		}
		else
		{
			events.add(new DecisionLog.Event(null, "Nothing it can afford in " + town.name() + " right now"));
		}
		buyArrows(bot, town, context, events, hold);
		buyCrystals(bot, town, context, events, hold);
		shopAtManor(bot, town, context, events, hold);
		readRecovery(bot, town, context, events, hold);
	}

	/**
	 * A bot with a death penalty buys a Scroll: Recovery for its level at the grocer, at its price, and reads it, as the hot
	 * bot does on a town visit (PhantomManager.livingBuyRecoveryScroll and livingRecoverDeathPenalty): one a visit, each a
	 * level off the penalty.
	 */
	private static void readRecovery(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events, long hold)
	{
		final int penalty = bot.getCarriedState().penalty();
		if ((penalty <= 0) || !town.hasGrocer())
		{
			return;
		}
		final int scroll = LivingSupplies.recoveryScrollFor(bot.getLevel());
		final long price = context.priceBook().listPrice(scroll);
		// Bought only with what is left above its operating reserve after the potions (shopAtGrocer runs first): a lighter death penalty waits, potions do not.
		if ((price <= 0) || ((SupplyPlanner.spendable(bot.getAdena(), SupplyPlanner.reserve(bot.getLevel(), bot.getAdena(), context.supply())) - hold) < price))
		{
			return;
		}
		bot.setAdena(bot.getAdena() - price);
		bot.setCarriedState(bot.getCarriedState().withPenalty(penalty - 1));
		EconomyLedger.get().money(EconomyLedger.Flow.SUPPLIES, bot, town.name(), price);
		events.add(new DecisionLog.Event(null, "Read a Scroll: Recovery bought in " + town.name() + " for " + DecisionLog.num(price) + " adena (death penalty now " + (penalty - 1) + ")"));
	}

	/**
	 * A summoner restocks the crystals its summons and its servitor's upkeep take, for the same minutes of stock as its shots,
	 * at the grocer, once it is down to half of that (3.0's buyCrystals). Its needs an hour come from the cold sim 4.0 fight
	 * loop (what its servitor really used). Knights' cubic crystals and every class's skill reagents (Spirit Ore, Cursed Bone
	 * ...) are bought the same way, from what its fights used (or would use, for a reagent it has none of), as the design's
	 * new hot work asks: bots buy reagents like shots.
	 * shortcut: a reagent is bought with the town's other supplies, wherever the town sells supplies, not at the magic shop
	 * that sells it.
	 * shortcut: crystals are bought at their list price (no NPC sells them; players crystallize gear or trade for them), as 3.0,
	 * until the market or dwarf crystallizing supplies them.
	 */
	private static void buyCrystals(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events, long hold)
	{
		if (bot.getCrystalNeeds().isEmpty() || !town.hasGrocer() || (context.storage() == null))
		{
			return;
		}
		for (Map.Entry<Integer, Double> need : new TreeMap<>(bot.getCrystalNeeds()).entrySet())
		{
			final int crystal = need.getKey();
			if (need.getValue() <= 0)
			{
				continue;
			}
			final long want = Math.round(Math.ceil((need.getValue() * context.supply().soulshotStockMinutes()) / 60.0));
			final long have = bot.getItems().carried().getOrDefault(crystal, 0L);
			if (have >= ((want + 1) / 2))
			{
				continue;
			}
			final long price = Math.max(1L, context.priceBook().listPrice(crystal));
			final long spendable = Math.max(0L, SupplyPlanner.spendable(bot.getAdena(), SupplyPlanner.reserve(bot.getLevel(), bot.getAdena(), context.supply())) - hold);
			final long count = Math.min(want - have, spendable / price);
			if (count <= 0L)
			{
				events.add(new DecisionLog.Event("wait-crystals", "Crystals or reagents (item " + crystal + ") low (" + DecisionLog.num(have) + ") but it cannot afford more at " + DecisionLog.num(price) + " each"));
				continue;
			}
			final long cost = count * price;
			bot.setAdena(Math.max(0L, bot.getAdena() - cost));
			bot.getItems().takeIn(crystal, count);
			EconomyLedger.get().money(EconomyLedger.Flow.SUPPLIES, bot, town.name(), cost);
			events.add(new DecisionLog.Event(null, "Bought " + DecisionLog.num(count) + " " + (org.l2jmobius.gameserver.managers.PhantomServitorRules.isCrystal(crystal) ? "crystals" : "skill reagents") + " (item " + crystal + ") in " + town.name() + " for " + DecisionLog.num(cost) + " adena"));
		}
	}

	/**
	 * The manor work that pays this bot in the zone it hunts, weighed against the kills its casts cost (the potion planner's rule, {@link ManorPlanner}).
	 * @param buying true: among the seeds the castle's manager has in stock, to buy; false: among the seeds it holds, to sow
	 * @return the plan, or null when it does no manor work (no manor, in a party, no zone or no earnings to weigh against yet, nothing pays)
	 */
	static ManorPlanner.Plan manorPlan(ColdBot bot, boolean buying)
	{
		final Manor manor = _manor;
		if ((manor == null) || (bot.getZone() == null) || (bot.getParty() != 0L) || (bot.getKillRate() <= 0.0) || (bot.getIncomeRate() <= 0.0))
		{
			return null;
		}
		final int castle = manor.castleOfZone(bot.getZone());
		if (castle <= 0)
		{
			return null;
		}
		final List<ManorPlanner.Seed> offered = new ArrayList<>();
		for (ManorPlanner.Seed seed : manor.seeds(castle))
		{
			if (buying ? (seed.amount() > 0L) : (bot.getItems().carried().getOrDefault(seed.seedId(), 0L) > 0L))
			{
				offered.add(seed);
			}
		}
		if (offered.isEmpty())
		{
			return null;
		}
		final double valuePerKill = (bot.getIncomeRate() / (bot.getKillRate() * 60.0)) * (1.0 + POTION_EXP_WEIGHT); // income and kills both come from the same (sowing) span, so the ratio is per kill
		return ManorPlanner.choose(offered, manor.procures(castle), manor::vendorPrice, manor.mobs(bot.getZone()), bot.getLevel(), manor.rate(), unsownRate(bot), valuePerKill);
	}

	/** @return the bot's kills a minute without the time sowing takes: its stored rate (measured while sowing) over its manor share */
	public static double unsownRate(ColdBot bot)
	{
		return bot.getKillRate() / Math.max(1e-9, bot.getManorShare());
	}

	/**
	 * @param killsPerMinute the bot's kills a minute without manor work (never a rate already cut by sowing)
	 * @param minutes the span's length
	 * @return the share of its hunting time it keeps while it sows and harvests, 1 when it does no manor work or holds no seeds; also kept on the bot
	 *         so the rate stored from the span can be put back without it
	 */
	public static double manorTimeShare(ColdBot bot, double killsPerMinute, double minutes)
	{
		final ManorPlanner.Plan plan = manorPlan(bot, false);
		final double share = ManorPlanner.timeShare(plan, (plan == null) ? 0L : bot.getItems().carried().getOrDefault(plan.seed().seedId(), 0L), killsPerMinute, minutes);
		bot.setManorShare(share);
		return share;
	}

	/**
	 * A cold bot's kills in a span: it sows its seeds on the monsters where that pays, harvests them, and puts the crops in its bag. The seeds it
	 * holds limit the sows; the expected crops are rounded by chance. A bot that does no manor work (see {@link #manorPlan}) does nothing.
	 * @param kills the kills of its span
	 */
	public static void sowAndHarvest(ColdBot bot, double kills, Context context, List<DecisionLog.Event> events)
	{
		final ManorPlanner.Plan plan = (kills > 0.0) ? manorPlan(bot, false) : null;
		final Storage storage = context.storage();
		if ((plan == null) || (storage == null))
		{
			return;
		}
		final int seedId = plan.seed().seedId();
		final long sows = Math.min(bot.getItems().carried().getOrDefault(seedId, 0L), roundBy(kills * plan.sown(), context.random()));
		if (sows <= 0L)
		{
			return;
		}
		final long crops = roundBy(sows * plan.cropsPerSow(), context.random());
		bot.getItems().remove(seedId, sows);
		if (crops > 0L)
		{
			pickUp(bot, Map.of(plan.seed().cropId(), crops), context, events);
		}
		events.add(new DecisionLog.Event(null, "Sowed " + DecisionLog.num(sows) + " seeds of " + describe(Map.of(seedId, 1L), storage) + " on its kills in " + bot.getZone() + " and harvested " + DecisionLog.num(crops) + " crops"));
	}

	/** @return the count rounded down or up by chance, so the expected value is kept */
	private static long roundBy(double value, Random random)
	{
		final long whole = (long) Math.floor(Math.max(0.0, value));
		return whole + ((random.nextDouble() < (value - whole)) ? 1L : 0L);
	}

	/**
	 * In a town of the castle whose land it hunts, a bot that manor work pays buys the seeds of the zone's monsters from the castle's manager (the real
	 * stock and price, taken off his list and paid to the castle's treasury) for the same minutes of stock as its shots, and a Harvester once. It buys
	 * nothing it cannot pay above its reserve.
	 * shortcut: it plans for the zone it hunts now; if it moves to another castle's land the seeds wait or are not used.
	 */
	private static void shopAtManor(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events, long hold)
	{
		final Manor manor = _manor;
		final Storage storage = context.storage();
		if ((manor == null) || (storage == null) || (bot.getZone() == null))
		{
			return;
		}
		final int castle = manor.castleOfTown(town.name());
		if ((castle <= 0) || (castle != manor.castleOfZone(bot.getZone())))
		{
			return;
		}
		final ManorPlanner.Plan plan = manorPlan(bot, true);
		if (plan == null)
		{
			return;
		}
		final int seedId = plan.seed().seedId();
		final long price = Math.max(1L, plan.seed().price());
		final long wanted = (long) Math.ceil(plan.sown() * bot.getKillRate() * context.supply().soulshotStockMinutes()) - bot.getItems().carried().getOrDefault(seedId, 0L);
		final long harvester = (bot.getItems().carried().getOrDefault(ManorPlanner.HARVESTER, 0L) > 0L) ? 0L : Math.max(1L, manor.harvesterPrice());
		final long spendable = Math.max(0L, SupplyPlanner.spendable(bot.getAdena(), SupplyPlanner.reserve(bot.getLevel(), bot.getAdena(), context.supply())) - hold);
		final long count = Math.min(wanted, (spendable - harvester) / price);
		if (count <= 0L)
		{
			return;
		}
		final long bought = manor.buySeeds(castle, seedId, count);
		if (bought <= 0L)
		{
			return;
		}
		final long cost = bought * price;
		bot.setAdena(Math.max(0L, bot.getAdena() - cost - harvester));
		bot.getItems().takeIn(seedId, bought);
		if (harvester > 0L)
		{
			bot.getItems().takeIn(ManorPlanner.HARVESTER, 1L);
		}
		EconomyLedger.get().money(EconomyLedger.Flow.SUPPLIES, bot, town.name(), cost + harvester);
		events.add(new DecisionLog.Event(null, "Bought " + DecisionLog.num(bought) + " seeds of " + describe(Map.of(seedId, 1L), storage) + " for zone " + bot.getZone() + " from the " + manor.castleName(castle) + " manor for " + DecisionLog.num(cost) + " adena" + ((harvester > 0L) ? (" and a Harvester for " + DecisionLog.num(harvester)) : "")));
	}

	/**
	 * In a town, a bot sells the crops it holds to the castle manager under his list: what he still takes, at his price, in his reward items (which
	 * the vendor sale after this turns into adena). The rest of the crops go to the vendor with its other loot.
	 */
	private static void sellCrops(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final Manor manor = _manor;
		final Storage storage = context.storage();
		final int castle = (manor == null) ? 0 : manor.castleOfTown(town.name());
		if ((castle <= 0) || (storage == null) || bot.getItems().isEmpty())
		{
			return;
		}
		final Map<Integer, ManorPlanner.Procure> procures = manor.procures(castle);
		for (Map.Entry<Integer, Long> held : new TreeMap<>(bot.getItems().carried()).entrySet())
		{
			final ManorPlanner.Sale sale = ManorPlanner.sell(held.getValue(), procures.get(held.getKey()), manor.vendorPrice(held.getKey()));
			if (sale.crops() <= 0L)
			{
				continue;
			}
			if (!bot.getItems().remove(held.getKey(), sale.crops()))
			{
				continue; // the crops leave the bag first: nothing is paid for crops it no longer holds
			}
			final long[] paid = manor.sellCrops(castle, held.getKey(), sale.crops());
			if (paid[2] < sale.crops())
			{
				bot.getItems().takeIn(held.getKey(), sale.crops() - paid[2]); // what the manager did not take comes back
			}
			if (paid[1] <= 0L)
			{
				continue;
			}
			bot.getItems().takeIn((int) paid[0], paid[1]);
			events.add(new DecisionLog.Event(null, "Sold " + DecisionLog.num(paid[2]) + " crops (" + describe(Map.of(held.getKey(), 1L), storage) + ") to the " + manor.castleName(castle) + " manor for " + describe(Map.of((int) paid[0], paid[1]), storage) + ", about " + DecisionLog.num(paid[1] * manor.vendorPrice((int) paid[0])) + " adena"));
		}
	}

	/**
	 * When the shots a bot fires change (it upgraded its weapon, or changed class), the ones it still holds are of no use.
	 * With town traders, D grade and better shots go to the town's trader at its price while it has room; no grade shots,
	 * and what the trader has no room for, go to the NPC vendor at half their reference price. Without traders a Merchant
	 * buys them back for her shelf, as before.
	 */
	private static void sellOldShots(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final Workshop shop = context.workshop();
		final int current = shotOf(bot, context);
		final int old = bot.getShotItem();
		bot.setShotItem(current);
		if ((old == 0) || (old == current) || (bot.getSoulshots() <= 0L))
		{
			return;
		}
		final long sold = bot.getSoulshots();
		bot.setSoulshots(0L);
		final Storage storage = context.storage();
		final BotItems.Market market = (storage == null) ? null : storage.market(bot, town.name());
		if (market != null)
		{
			final long traded = LivingSupplies.noGradeShot(old) ? 0L : Math.min(sold, market.room(old));
			if (traded > 0L)
			{
				final long adena = Math.min(ColdEconomy.MAX_ADENA, traded * Math.max(0L, storage.traderPrice(old)));
				storage.toTrader(bot, town.name(), old, traded);
				bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + adena));
				EconomyLedger.get().money(EconomyLedger.Flow.TRADER_SALES, bot, town.name(), adena);
				EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_TRADER, town.name(), old, traded, adena);
				events.add(new DecisionLog.Event(null, "Sold its " + DecisionLog.num(traded) + " old shots (item " + old + ") to the trader in " + town.name() + " for " + DecisionLog.num(adena) + " adena, now that it fires item " + current));
			}
			vendorShots(bot, town, context, old, sold - traded, current, events);
			return;
		}
		final long back = (shop != null) ? shop.buyBack(old, sold) : -1L;
		if (back < 0L)
		{
			vendorShots(bot, town, context, old, sold, current, events);
			return;
		}
		final ShotCrafting.Recipe recipe = ShotCrafting.byShot(old);
		bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + back));
		EconomyLedger.get().money(EconomyLedger.Flow.BOT_TRADE_IN, bot, recipe.saleTown(), back);
		events.add(new DecisionLog.Event(null, "Sold its " + DecisionLog.num(sold) + " old shots (item " + old + ") back to the shop in " + recipe.saleTown() + " for " + DecisionLog.num(back) + " adena, now that it fires item " + current));
	}

	/** Sells old shots to the NPC vendor at half their reference price. */
	private static void vendorShots(ColdBot bot, Town town, Context context, int old, long count, int current, List<DecisionLog.Event> events)
	{
		if (count <= 0L)
		{
			return;
		}
		final long proceeds = Math.min(ColdEconomy.MAX_ADENA, count * Math.max(0L, context.priceBook().vendorPrice(old)));
		bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + proceeds));
		EconomyLedger.get().money(EconomyLedger.Flow.VENDOR_SALES, bot, town.name(), proceeds);
		EconomyLedger.get().move(EconomyLedger.Move.VENDORED, town.name(), old, count, proceeds);
		events.add(new DecisionLog.Event(null, "Sold its " + DecisionLog.num(count) + " old shots (item " + old + ") to the vendor in " + town.name() + " for " + DecisionLog.num(proceeds) + " adena, now that it fires item " + current));
	}

	/**
	 * @return the arrows this bot fires: those of its bow's grade, or 0 when it fights without a bow (with gear kept per
	 *         slot, the bow it wears; otherwise an archer class with the grade of its gear tier)
	 */
	static int arrowFor(ColdBot bot, Context context)
	{
		return arrowFor(bot, context.gear(), context.supply().gearTierLevelStep());
	}

	/** Limits bow hunting to matching arrows actually carried over this span. */
	public static double arrowRate(ColdBot bot, int requiredArrow, double rate, long huntedMs, double attacksPerKill)
	{
		if (requiredArrow == 0)
		{
			return rate;
		}
		if ((bot.getArrowItem() != requiredArrow) || (bot.getArrows() <= 0))
		{
			return 0.0;
		}
		return (huntedMs <= 0) ? rate : Math.min(rate, bot.getArrows() / Math.max(1.0, attacksPerKill) / (huntedMs / 60_000.0));
	}

	static int arrowFor(ColdBot bot, GearShop shop, int tierStep)
	{
		if ((shop != null) && (bot.getGear() != null))
		{
			final Integer weapon = gearOf(bot).get(LivingGear.Slot.WEAPON);
			final LivingGear.Piece piece = (weapon == null) ? null : shop.items().piece(weapon);
			return ((piece != null) && "BOW".equals(piece.type())) ? LivingSupplies.arrowIdForGrade(piece.grade()) : 0;
		}
		return (ZoneCombat.roleOf(bot.getClassId()) == ZoneCombat.Role.BOW) ? LivingSupplies.arrowIdForGrade(gradesOf(bot, null, tierStep)[0]) : 0;
	}

	/**
	 * Arrows its bow cannot fire (a new bow of another grade, or no bow at all) are sold like old shots: D grade and better
	 * to the town trader while it has room, no grade arrows and the rest to the NPC vendor.
	 * @return whether it now fires other arrows than it carried
	 */
	private static boolean sellOldArrows(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final int old = bot.getArrowItem();
		final int current = arrowFor(bot, context);
		if ((old == 0) || (old == current))
		{
			return false;
		}
		final long count = bot.getArrows();
		bot.setArrows(0, 0L);
		final Storage storage = context.storage();
		final BotItems.Market market = (storage == null) ? null : storage.market(bot, town.name());
		final long traded = ((market == null) || (LivingSupplies.arrowGrade(old) <= 0)) ? 0L : Math.min(count, market.room(old));
		if (traded > 0L)
		{
			final long adena = Math.min(ColdEconomy.MAX_ADENA, traded * Math.max(0L, storage.traderPrice(old)));
			storage.toTrader(bot, town.name(), old, traded);
			bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + adena));
			EconomyLedger.get().money(EconomyLedger.Flow.TRADER_SALES, bot, town.name(), adena);
			EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_TRADER, town.name(), old, traded, adena);
			events.add(new DecisionLog.Event(null, "Sold its " + DecisionLog.num(traded) + " old arrows (item " + old + ") to the trader in " + town.name() + " for " + DecisionLog.num(adena) + " adena"));
		}
		final long vendored = count - traded;
		if (vendored > 0L)
		{
			final long proceeds = Math.min(ColdEconomy.MAX_ADENA, vendored * Math.max(0L, context.priceBook().vendorPrice(old)));
			bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + proceeds));
			EconomyLedger.get().money(EconomyLedger.Flow.VENDOR_SALES, bot, town.name(), proceeds);
			EconomyLedger.get().move(EconomyLedger.Move.VENDORED, town.name(), old, vendored, proceeds);
			events.add(new DecisionLog.Event(null, "Sold its " + DecisionLog.num(vendored) + " old arrows (item " + old + ") to the vendor in " + town.name() + " for " + DecisionLog.num(proceeds) + " adena"));
		}
		return true;
	}

	/**
	 * An archer tops its arrows up to a batch ({@link LivingSupplies#arrowBatch}) at the grocer's price once it is down to
	 * half of one, with what is left after {@code hold}. Arrows are a real stock now: no live character gets free ones.
	 */
	private static void buyArrows(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events, long hold)
	{
		final int arrow = arrowFor(bot, context);
		final long batch = LivingSupplies.arrowBatch();
		if ((arrow == 0) || !town.hasGrocer() || (bot.getArrows() >= (batch / 2)))
		{
			return;
		}
		final long price = Math.max(1L, context.priceBook().listPrice(arrow));
		final long want = batch - bot.getArrows();
		final long spendable = Math.max(0L, SupplyPlanner.spendable(bot.getAdena(), SupplyPlanner.reserve(bot.getLevel(), bot.getAdena(), context.supply())) - hold);
		// Arrows are an archer's weapon: up to half a batch comes out of the reserve if it has to, as potions up to their floor do.
		final long floor = Math.max(0L, (batch / 2) - bot.getArrows());
		final long count = Math.min(want, Math.max(spendable / price, Math.min(floor, Math.max(0L, bot.getAdena() - hold) / price)));
		if (count <= 0L)
		{
			events.add(new DecisionLog.Event("wait-arrows", "Arrows low (" + DecisionLog.num(bot.getArrows()) + ") but it cannot afford more at " + DecisionLog.num(price) + " each"));
			return;
		}
		final long cost = count * price;
		bot.setAdena(Math.max(0L, bot.getAdena() - cost));
		bot.setArrows(arrow, bot.getArrows() + count);
		EconomyLedger.get().money(EconomyLedger.Flow.SUPPLIES, bot, town.name(), cost);
		events.add(new DecisionLog.Event(null, "Bought " + DecisionLog.num(count) + " arrows (item " + arrow + ") in " + town.name() + " for " + DecisionLog.num(cost) + " adena"));
	}

	/**
	 * Fires arrows while hunting: one an attack, as many as the shots its kills take.
	 * @param bot the bot
	 * @param kills how many kills the stretch had
	 * @param attacksPerKill the attacks a kill takes it
	 */
	public static void useArrows(ColdBot bot, double kills, double attacksPerKill)
	{
		if ((bot.getArrows() > 0L) && (kills > 0.0))
		{
			bot.setArrows(bot.getArrowItem(), Math.max(0L, bot.getArrows() - Math.round(kills * Math.max(1.0, attacksPerKill))));
		}
	}

	/**
	 * Whether an archer must go to town for arrows: none its bow can fire, or fewer than a quarter of a batch.
	 * @return {errand, blocker}: the reason (null when it has enough or fires none) and why a trip would not help (it
	 *         cannot afford a quarter of a batch, with up to half a batch out of its reserve; with none left, not even one), or null
	 */
	static String[] arrowErrand(ColdBot bot, Context context)
	{
		final int arrow = arrowFor(bot, context);
		final long held = (bot.getArrowItem() == arrow) ? bot.getArrows() : 0L;
		final long batch = LivingSupplies.arrowBatch();
		if ((arrow == 0) || (held >= (batch / 4)))
		{
			return new String[2];
		}
		final long price = Math.max(1L, context.priceBook().listPrice(arrow));
		final long spendable = SupplyPlanner.spendable(purse(bot), SupplyPlanner.reserve(bot.getLevel(), purse(bot), context.supply()));
		final long affordable = Math.max(spendable / price, Math.min(batch / 2, purse(bot) / price)); // up to half a batch out of the reserve (buyArrows)
		// With no arrows at all any it can buy beats the bow it cannot fire (FPC-478); low but not out, a trip is worth a quarter of a batch.
		final long worthATrip = (held <= 0L) ? 1L : (batch / 4);
		final String blocker = (affordable >= worthATrip) ? null : "it could only buy " + DecisionLog.num(affordable) + " (" + DecisionLog.num(price) + " each, it can spend " + DecisionLog.num(spendable) + ")";
		return new String[]
		{
			"Arrows low (" + DecisionLog.num(held) + " of " + DecisionLog.num(batch) + ")",
			blocker
		};
	}

	/** @return the shots the bot fires now (by its class and weapon grade) */
	private static int shotOf(ColdBot bot, Context context)
	{
		final Workshop shop = context.workshop();
		return (shop != null) ? shop.shotFor(bot) : LivingSupplies.shotIdForGrade(bot.getClassId(), gradesOf(bot, context.gear(), context.supply().gearTierLevelStep())[0], false);
	}

	/**
	 * @return whether the bot fires D or better shots, which no grocer sells: they come only from the shops' stock. Not while the
	 *         Merchant system is off (MerchantCrafting: nobody makes them, so the grocer sells them at their price, as before), nor
	 *         with the TestShotsAtCost test option on.
	 */
	private static boolean gradedShots(ColdBot bot, Context context)
	{
		return !_testShotsAtCost && (context.workshop() != null) && !LivingSupplies.noGradeShot(shotOf(bot, context));
	}

	private static volatile java.util.function.LongPredicate _hero = id -> false;

	/** @param hero whether a character (by id) is a hero now; the Monument of Heroes' weapons stay only on one (the stock Hero list, set by the manager) */
	public static void setHero(java.util.function.LongPredicate hero)
	{
		_hero = (hero == null) ? (id -> false) : hero;
	}

	private static boolean wearsHeroWeapon(String gear)
	{
		for (int weapon : org.l2jmobius.gameserver.managers.PlayerGearRules.HERO_WEAPONS)
		{
			final int at = gear.indexOf(":" + weapon);
			if ((at >= 0) && (((at + 5) >= gear.length()) || (gear.charAt(at + 5) == ',')))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Takes off the worn pieces that are no longer gear a player can get, once for each bot row and again after each rebuild of the
	 * gear allow-list (a row saved when the GM shop lists allowed them, or gear a reload took off the list): they go without a refund, and the normal shopping fills the slot. Waits until the gear data is loaded.
	 * A Monument of Heroes weapon is taken off whenever this runs and the bot is not a hero now (it lost the status at the period
	 * change; the stock Hero code does not touch a cold row).
	 * @param bot the bot
	 * @param shop the gear shop, or null when gear is not kept per slot
	 * @param events the bot's log; one line is added when something is dropped
	 * @return whether it dropped anything
	 */
	public static boolean dropUnwearable(ColdBot bot, GearShop shop, List<DecisionLog.Event> events)
	{
		if ((shop == null) || (bot.getGear() == null) || !shop.ready())
		{
			return false;
		}
		final int version = shop.gearVersion();
		final boolean first = bot.getGearCheckedVersion() != version; // never checked, or the allow-list was rebuilt since (a data reload)
		final boolean exHero = wearsHeroWeapon(bot.getGear()) && !_hero.test(bot.getCharId());
		if (!first && !exHero)
		{
			return false;
		}
		bot.setGearCheckedVersion(version);
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		final List<String> dropped = new ArrayList<>();
		for (java.util.Iterator<Map.Entry<LivingGear.Slot, Integer>> it = gear.entrySet().iterator(); it.hasNext();)
		{
			final int itemId = it.next().getValue();
			if ((first && !shop.wearable(itemId)) || (exHero && org.l2jmobius.gameserver.managers.PlayerGearRules.HERO_WEAPONS.contains(itemId)))
			{
				final LivingGear.Piece piece = shop.items().piece(itemId);
				dropped.add((piece == null) ? ("item " + itemId) : piece.name());
				it.remove();
			}
		}
		if (dropped.isEmpty())
		{
			return false;
		}
		setGear(bot, gear, shop);
		events.add(new DecisionLog.Event(null, "Dropped gear the bot may not wear (no player can get it, or a hero weapon without the status): " + String.join(", ", dropped)));
		return true;
	}

	private static volatile boolean _bridgeWeapon = true; // BridgeWeapon: a bot with no weapon buys a stop-gap one it can afford

	/** @param on BridgeWeapon: an unarmed bot buys a stop-gap weapon before armor and jewelry, even out of its reserve; off = it waits for its wished weapon */
	public static void setBridgeWeapon(boolean on)
	{
		_bridgeWeapon = on;
	}

	private static volatile boolean _testShotsAtCost; // TestShotsAtCost: every bot buys its shots in town at their price (testing)

	/** @param on TestShotsAtCost: for testing, every bot buys whatever shots it fires in town at their price, as before the shot supply rules */
	public static void setTestShotsAtCost(boolean on)
	{
		_testShotsAtCost = on;
	}

	/**
	 * What the bot plans to pay for its shots. No grade shots cost the grocer's price. D and better shots are needed only
	 * while somebody sells them: the shop's price while the town that sells them holds at least a batch, and otherwise
	 * none at all, so the bot neither goes to town for them nor holds adena back for them. It hunts on without and looks
	 * again on its next town visit.
	 * @param listed the grocer's prices
	 * @return the shot price to plan with
	 */
	private static long plannedShotPrice(ColdBot bot, Context context, SupplyPlanner.Prices listed)
	{
		if (!gradedShots(bot, context))
		{
			return listed.soulshot();
		}
		final int shot = shotOf(bot, context);
		final Workshop shop = context.workshop();
		final ShotCrafting.Recipe recipe = ShotCrafting.byShot(shot);
		if ((shop == null) || (recipe == null))
		{
			return NO_GROCER_SHOTS;
		}
		final long batch = Math.max(1L, SupplyPlanner.soulshotMinPurchase(bot.isRewardClaimed(), supplyFor(bot, context)));
		return (shop.onSale(recipe.saleTown(), shot) >= batch) ? Math.max(1L, shop.shotPrice(recipe.saleTown(), shot)) : NO_GROCER_SHOTS;
	}

	/** @return the grocer's prices with the shot price the bot plans with ({@link #plannedShotPrice}) */
	private static SupplyPlanner.Prices plannedPrices(ColdBot bot, Context context)
	{
		final SupplyPlanner.Prices listed = pricesFor(bot, context);
		return new SupplyPlanner.Prices(listed.potion(), plannedShotPrice(bot, context, listed), listed.escape(), listed.nextTier());
	}

	/**
	 * Buys the shots a bot fires from the Merchant's shop when it stands in the town that sells them, and goes to that town
	 * by gatekeeper when it is somewhere else and the shop holds enough to be worth the trip. No shots are made from
	 * nothing: they leave the shop's stock and the adena goes to the Merchant.
	 * @return whether it set off for the shop's town
	 */
	private static boolean shopForShots(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		final Workshop shop = context.workshop();
		if (shop == null)
		{
			return false;
		}
		final int shot = shop.shotFor(bot);
		final ShotCrafting.Recipe recipe = ShotCrafting.byShot(shot);
		if (recipe == null)
		{
			return false;
		}
		final SupplyPlanner.Params supply = supplyFor(bot, context);
		final long wanted = SupplyPlanner.soulshotTarget(bot.isRewardClaimed(), supply) - bot.getSoulshots();
		final long minimum = Math.max(1L, SupplyPlanner.soulshotMinPurchase(bot.isRewardClaimed(), supply));
		if (wanted < minimum)
		{
			return false;
		}
		final long budget = SupplyPlanner.spendable(bot.getAdena(), SupplyPlanner.reserve(bot.getLevel(), bot.getAdena(), supply));
		final String saleTown = recipe.saleTown();
		final long price = Math.max(1L, shop.shotPrice(saleTown, shot));
		final long available = shop.onSale(saleTown, shot);
		if (saleTown.equals(town.name()))
		{
			final long count = Math.min(wanted, Math.min(available, budget / price));
			if ((count < minimum) || !shop.buyShots(saleTown, shot, count, price))
			{
				if (available < minimum)
				{
					events.add(new DecisionLog.Event("noshots-" + saleTown, "The shot shop in " + saleTown + " has none to sell. Hunts without shots"));
				}
				return false;
			}
			bot.setAdena(bot.getAdena() - (count * price));
			EconomyLedger.get().money(EconomyLedger.Flow.SHOP_SHOTS, bot, saleTown, count * price);
			bot.setSoulshots(bot.getSoulshots() + count);
			events.add(new DecisionLog.Event(null, "Bought " + DecisionLog.num(count) + " shots from the shop in " + saleTown + " for " + DecisionLog.num(count * price) + " adena (" + DecisionLog.num(price) + " each)"));
			return false;
		}
		final Town dest = context.catalog().town(saleTown);
		final long listedFee = (dest == null) ? -1L : town.feeTo(saleTown);
		if (listedFee < 0L)
		{
			return false;
		}
		final long fee = freeTeleport(bot, context) ? 0L : listedFee;
		final long count = Math.min(wanted, Math.min(available, Math.max(0L, budget - fee) / price));
		if (count < minimum)
		{
			return false;
		}
		bot.setAdena(bot.getAdena() - fee);
		EconomyLedger.get().money(EconomyLedger.Flow.TELEPORTS, bot, town.name(), fee);
		bot.setTown(dest.name());
		bot.setActivity(TO_TOWN);
		bot.setLeg(TravelLeg.stay(dest.arrival(), now, context.travel().escapeCastMs()));
		events.add(new DecisionLog.Event(null, "Goes to " + dest.name() + " for shots (gatekeeper " + DecisionLog.num(fee) + " adena)"));
		return true;
	}

	/** Whether an idle crafter may be a live character on its break (module.ini CraftersStayHot); false keeps every crafter cold off the hunt, as before. */
	private static volatile boolean _craftersHot = true;

	/** @param on module.ini CraftersStayHot */
	public static void setCraftersHot(boolean on)
	{
		_craftersHot = on;
	}

	/**
	 * A crafter does its town business and crafting trips cold, so a player walking up to it cannot break a trip in the
	 * middle. It is a live character while it hunts or walks to its hunting zone, and (Sateya apart) while it sits out a break
	 * with no craft errand waiting, which is when it keeps a manufacture store.
	 * @param bot a bot
	 * @param context the life context
	 * @return whether the bot has to be cold now
	 */
	public static boolean staysCold(ColdBot bot, Context context)
	{
		if (loggedOff(bot, LivingClock.now()))
		{
			return true; // logged off for its off-hours (FPC-389): out of the world until they end
		}
		if (RAIDING.equals(bot.getActivity()) || SIEGING.equals(bot.getActivity()) || CLAN_QUEST.equals(bot.getActivity()) || FESTIVAL.equals(bot.getActivity()))
		{
			return true; // a raid party, a sieging clan, a clan on its quest or a festival party is cold from start to end
		}
		if (bot.isOnSub())
		{
			return true; // shortcut: a bot playing its subclass stays cold (the live character has no subclass set up); upgrade with Player subclass sync
		}
		final ColdQuest.Task hunt = (context == null) ? null : questHunt(bot, context);
		if ((hunt != null) && isHunting(bot.getActivity()) && questOnSpot(hunt, context.catalog()))
		{
			// shortcut: a quest hunt a live character cannot fight where it hunts (monsters the script spawns at its feet, or spawns out of its zone's reach) is played cold, upgrade by spawning or walking to them for the live character.
			return true;
		}
		if (tradeOf(bot, context) == null)
		{
			return false;
		}
		final String activity = bot.getActivity();
		if (isHunting(activity) || TO_ZONE.equals(activity))
		{
			return false;
		}
		// A crafter other than Sateya sitting out a break (AFK or RESTING) on its own, with no craft errand to start, goes hot like any bot, so a player can use its manufacture store; with no store able to open (PrivateStores or ManufactureStores off) it would hold a live slot for nothing, so it stays cold.
		return !(_craftersHot && _privateStores && _manufactureStores) || isMerchant(bot) || !(AFK.equals(activity) || RESTING.equals(activity)) || (bot.getParty() != 0L) || craftErrandPending(bot, context);
	}

	/** When a crafter's errand answer was last worked out (bot id to {valid until, 1 when an errand waits}), so the scan does not plan for every idle crafter every pass. */
	private static final java.util.concurrent.ConcurrentHashMap<Long, long[]> _errandSeen = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * @return whether a craft errand (or a gear order) is waiting for this crafter; also true when its town or the world is unknown, so it stays cold.
	 *         A crafter that is already hot on its break stays hot until the break ends (a wish turning up must not close a store a player is using),
	 *         and a cold one is asked once a minute, not on every scan.
	 */
	private static boolean craftErrandPending(ColdBot bot, Context context)
	{
		if (context == null)
		{
			return true;
		}
		if (bot.isHotLock())
		{
			return false;
		}
		final long now = LivingClock.now();
		final long[] seen = _errandSeen.get(bot.getId());
		if ((seen != null) && (now < seen[0]))
		{
			return seen[1] == 1L;
		}
		final Town town = (bot.getTown() == null) ? null : context.catalog().town(bot.getTown());
		final boolean pending = (town == null) || (craftErrand(bot, town, context, now)[0] != null);
		_errandSeen.put(bot.getId(), new long[] {now + STORE_RETRY_MS, pending ? 1L : 0L});
		return pending;
	}

	/**
	 * The Merchant's craft errand for the planner: a recipe she can learn in this town's stock, or shots the hunters want that
	 * she can afford to make. Nothing for anyone else, and nothing when there is nothing worth making (the stock on sale
	 * already covers the demand, no recipe is in reach, no money). It reads the same numbers as {@link #craftTrip}, so an
	 * errand only shows when the trip would actually go.
	 * @return the reason, then the blocker (each null when absent)
	 */
	private static String[] craftErrand(ColdBot bot, Town town, Context context, long now)
	{
		final String[] errand = new String[2];
		final Workshop shop = context.workshop();
		final Crafters.Trade trade = tradeOf(bot, context);
		if ((shop == null) || (town == null) || (trade == null))
		{
			return errand;
		}
		final long reserve = context.supply().reserveFloor();
		final Map<Integer, Double> wanted = trade.shots() ? shop.wanted() : Map.of();
		final ShotCrafting.Recipe learn = MerchantPlanner.recipeToLearn(bot.getRecipes(), bot.getLevel(), wanted);
		final boolean learnable = (learn != null) && (bot.getAdena() >= (shop.recipePrice(learn.recipeItemId()) + reserve)) && (shop.recipeTown(learn.recipeItemId(), town.name()) != null);
		final Zone isle = context.catalog().anyOfGround(CRAFT_ZONE);
		final ZoneCatalog.Teleport way = (isle == null) ? null : isle.teleportFrom(MATERIALS_TOWN);
		final boolean canIsle = (way != null) && (bot.getEscapes() >= SupplyPlanner.MIN_ESCAPES);
		final long fee = (!canIsle || freeTeleport(bot, context)) ? 0L : way.fee();
		final Map<Integer, Long> held = heldShots(bot, shop);
		final MerchantPlanner.Plan plan = MerchantPlanner.decide(bot.getRecipes(), bot.getLevel(), wanted, held, shop.hoursOfStock(), shop.maxCrafts(), bot.getAdena() - reserve - fee, shop.prices(), ownCrystals(bot, context), shop.crystalFallback());
		final boolean gearWork = !learnable && (plan == null) && trade.gear() && gearWorkPending(bot, shop, now, reserve, context);
		if (!learnable && (plan == null) && !gearWork)
		{
			return errand; // nothing worth crafting: no errand, it keeps hunting
		}
		errand[0] = gearWork ? "A hunter's order for a piece of gear is waiting" : (plan != null) ? ("Hunters want shot " + plan.recipe().shotItemId() + " and she can make " + DecisionLog.num(plan.shots()) + " of it") : ("The recipe for shot " + learn.shotItemId() + " is in stock");
		if (bot.getCarryCount() > 0L)
		{
			errand[1] = "she is still carrying goods to sell";
		}
		else if (!learnable && (plan != null) && (plan.crafts() >= shop.isleMinCrafts()) && !canIsle)
		{
			errand[1] = "she has no way to the isle and back (a Scroll of Escape is needed)";
		}
		return errand;
	}

	/** @return whether this class can craft (Artisan, Warsmith and Maestro: the Merchant's whole class path) */
	public static boolean isCrafter(int classId)
	{
		return Crafters.isCrafter(classId);
	}

	/** @return the D to S crystals in its bag it may put into shots (it made them by crystallizing gear) */
	private static Map<Integer, Long> ownCrystals(ColdBot bot, Context context)
	{
		if ((context.storage() == null) || bot.getItems().isEmpty())
		{
			return Map.of();
		}
		final Map<Integer, Long> held = bot.getItems().held();
		final Map<Integer, Long> own = new HashMap<>();
		for (int grade = 1; grade <= 5; grade++)
		{
			final int crystal = Crystallizer.Yield.crystalItem(grade);
			final long count = held.getOrDefault(crystal, 0L);
			if (count > 0L)
			{
				own.put(crystal, count);
			}
		}
		return own;
	}

	/** @return whether it took the plan's own crystals out of its bag (always true when the plan uses none) */
	private static boolean useOwnCrystals(ColdBot bot, MerchantPlanner.Plan plan, String town, List<DecisionLog.Event> events)
	{
		if (plan.ownCrystals() <= 0L)
		{
			return true;
		}
		if (!bot.getItems().remove(plan.crystalItem(), plan.ownCrystals()))
		{
			return false; // not held after all: craft nothing rather than make crystals out of thin air
		}
		EconomyLedger.get().move(EconomyLedger.Move.CRYSTALS_USED, town, plan.crystalItem(), plan.ownCrystals(), 0L);
		events.add(new DecisionLog.Event(null, "Used " + DecisionLog.num(plan.ownCrystals()) + " of its own crystals (item " + plan.crystalItem() + ") for the shots"));
		return true;
	}

	/** @return what this bot crafts, or null when it does not (not of the Artisan line, or no workshop) */
	private static Crafters.Trade tradeOf(ColdBot bot, Context context)
	{
		final Workshop shop = (context == null) ? null : context.workshop();
		return (shop == null) ? null : shop.trade(bot);
	}

	/**
	 * @return the shots of each kind already on their way to the shops: on sale in their sale town, plus what other crafters
	 *         are making or carrying, so crafters share out the hunters' demand instead of all making the same shots
	 */
	private static Map<Integer, Long> heldShots(ColdBot bot, Workshop shop)
	{
		final Map<Integer, Long> held = new HashMap<>();
		for (ShotCrafting.Recipe recipe : ShotCrafting.RECIPES)
		{
			held.put(recipe.shotItemId(), shop.onSale(recipe.saleTown(), recipe.shotItemId()) + Math.max(0L, shop.inFlight(recipe.shotItemId(), bot.getId())));
		}
		return held;
	}

	/**
	 * A Merchant's business, after its errands: learns a shot recipe that is in a town's stock, buys materials in Giran for
	 * the shots the hunters want, and goes to Devil's Isle to craft them.
	 * @return whether it set off
	 */
	private static boolean craftTrip(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		final Workshop shop = context.workshop();
		final Crafters.Trade trade = tradeOf(bot, context);
		if ((shop == null) || (trade == null) || (bot.getCarryCount() > 0L))
		{
			return false;
		}
		final long reserve = context.supply().reserveFloor();
		final Map<Integer, Double> wanted = trade.shots() ? shop.wanted() : Map.of();
		final ShotCrafting.Recipe learn = MerchantPlanner.recipeToLearn(bot.getRecipes(), bot.getLevel(), wanted);
		if (learn != null)
		{
			final long price = shop.recipePrice(learn.recipeItemId());
			final String inStock = shop.recipeTown(learn.recipeItemId(), town.name());
			if (inStock == null)
			{
				shop.wantRecipe(bot, town.name(), learn.recipeItemId(), now); // no town holds it: the hunters farm it (FPC-444)
			}
			final String holder = (bot.getAdena() >= (price + reserve)) ? inStock : null;
			if (holder != null)
			{
				if (!holder.equals(town.name()))
				{
					return hop(bot, town, holder, "the " + learn.shotItemId() + " recipe in its stock", now, context, events);
				}
				if (shop.buyRecipe(holder, learn.recipeItemId(), price))
				{
					bot.setAdena(bot.getAdena() - price);
					EconomyLedger.get().money(EconomyLedger.Flow.RECIPES, bot, holder, price);
					bot.setRecipes(bot.getRecipes() | ShotCrafting.bit(learn));
					events.add(new DecisionLog.Event(null, "Bought and learned the recipe for shot " + learn.shotItemId() + " in " + town.name() + " for " + DecisionLog.num(price) + " adena"));
				}
			}
		}

		final Zone isle = context.catalog().anyOfGround(CRAFT_ZONE);
		final ZoneCatalog.Teleport way = (isle == null) ? null : isle.teleportFrom(MATERIALS_TOWN);
		// Without a way to the isle or a scroll to leave it, only a small batch (crafted on the spot) is possible.
		final boolean canIsle = (way != null) && (bot.getEscapes() >= SupplyPlanner.MIN_ESCAPES);
		final long fee = (!canIsle || freeTeleport(bot, context)) ? 0L : way.fee();
		final Map<Integer, Long> held = heldShots(bot, shop);
		final MerchantPlanner.Plan plan = MerchantPlanner.decide(bot.getRecipes(), bot.getLevel(), wanted, held, shop.hoursOfStock(), shop.maxCrafts(), bot.getAdena() - reserve - fee, shop.prices(), ownCrystals(bot, context), shop.crystalFallback());
		if (plan == null)
		{
			return trade.gear() && gearTrip(bot, town, now, context, events, reserve);
		}
		if (plan.crafts() < shop.isleMinCrafts())
		{
			if (!useOwnCrystals(bot, plan, town.name(), events))
			{
				return false;
			}
			bot.setAdena(bot.getAdena() - plan.cost());
			EconomyLedger.get().money(EconomyLedger.Flow.CRAFT_MATERIALS, bot, town.name(), plan.cost());
			return craftInTown(bot, town, now, context, events, plan.recipe().shotItemId(), plan.shots(), plan.recipe().saleTown(), "shots", plan.cost());
		}
		if (!canIsle)
		{
			return false;
		}
		if (!MATERIALS_TOWN.equals(town.name()))
		{
			return hop(bot, town, MATERIALS_TOWN, "the materials for " + DecisionLog.num(plan.shots()) + " shots", now, context, events);
		}
		if (!useOwnCrystals(bot, plan, town.name(), events))
		{
			return false;
		}
		bot.setAdena(bot.getAdena() - plan.cost() - fee);
		EconomyLedger.get().money(EconomyLedger.Flow.CRAFT_MATERIALS, bot, town.name(), plan.cost());
		EconomyLedger.get().money(EconomyLedger.Flow.TELEPORTS, bot, town.name(), fee);
		bot.setCarry(plan.recipe().shotItemId(), plan.shots(), plan.recipe().saleTown());
		moveTo(bot, way.arrival());
		bot.setTown(null);
		bot.setActivity(CRAFTING);
		bot.setLeg(TravelLeg.stay(way.arrival(), now, shop.craftMs()));
		events.add(new DecisionLog.Event(null, "Bought the materials for " + DecisionLog.num(plan.shots()) + " shots (shot " + plan.recipe().shotItemId() + ") in " + town.name() + " for " + DecisionLog.num(plan.cost()) + " adena. Off to " + CRAFT_ZONE + " to craft them"));
		return true;
	}

	/**
	 * @return whether this crafter may take this wish: never its own, and a real player's request only goes to the Merchant,
	 *         who is the one players whisper
	 */
	private static boolean mayTake(ColdBot bot, GearOrders.Order wish, Workshop shop)
	{
		return (wish.botId() != bot.getId()) && (isMerchant(bot) || (shop.gearBot(wish.botId()) != null));
	}

	/**
	 * What taking a wish came to.
	 * @param towns the towns the buying took the crafter to (the last is where it crafts)
	 * @param saved the adena its own crystals saved on the materials (they cost it nothing)
	 */
	public record GearAccepted(List<String> towns, long saved)
	{
	}

	/** A gear wish she can quote now: the recipe, the quote and the advance the hunter has to put up. */
	private record GearOffer(GearCrafting.Recipe recipe, GearCrafting.Quote quote, long advance)
	{
	}

	/**
	 * Quotes one wish with the given stock and surcharge shares: the hunter's means are read now, the stock is looked up, and
	 * she lays out only what she can afford (the hunter advances the rest, if it can).
	 * @return the offer, or null when the hunter cannot pay, the piece is not craftable now, or the stock is short
	 */
	private static GearOffer gearOffer(ColdBot bot, Workshop shop, GearCrafting.Params params, GearOrders.Order wish, long reserve, long levelFund, double share, double surchargeShare, Context context)
	{
		final ColdBot wisher = shop.gearBot(wish.botId());
		final long funds = shop.gearFunds(wish.botId());
		if (funds < 0L)
		{
			return null;
		}
		// A player asking for a piece pays from its purse; a hunter from what it may spend on gear.
		final long budget = (wisher == null) ? funds : upgradeBudget(wisher, funds, context);
		if (budget <= 0L)
		{
			return null;
		}
		GearCrafting.Recipe recipe = null;
		for (GearCrafting.Recipe candidate : shop.gearRecipes())
		{
			if (candidate.productId() == wish.productId())
			{
				recipe = candidate;
				break;
			}
		}
		final GearCrafting.Market market = (recipe == null) ? null : shop.gearMarket(share, wish.botId());
		if (market == null)
		{
			return null;
		}
		final GearCrafting.Quote quote = GearCrafting.quote(recipe, bot.getLevel(), bot.getGearRecipes(), market, budget, surchargeShare);
		if (quote == null)
		{
			return null;
		}
		final long advance = Math.max(0L, quote.outlay() - Math.max(0L, bot.getAdena() - reserve - levelFund));
		if ((advance > 0L) && ((advance > quote.price()) || (advance > budget)))
		{
			return null;
		}
		return new GearOffer(recipe, quote, advance);
	}

	/**
	 * @return whether she has gear work to do on a town visit: an order of hers to resume, or a hunter's wish she could quote
	 *         now (judged at the middle of her stock and surcharge shares). It follows the same rest rule as {@link #gearTrip}.
	 */
	private static boolean gearWorkPending(ColdBot bot, Workshop shop, long now, long reserve, Context context)
	{
		final GearCrafting.Params params = shop.gearParams();
		if (params == null)
		{
			return false;
		}
		if (shop.gearCrafting(bot.getId()) != null)
		{
			return true;
		}
		final boolean resting = now < bot.getGearRestUntil();
		final SkillPlanner.Lesson lesson = previewLesson(bot, trainingBudget(bot, purse(bot), context), context);
		final long levelFund = (lesson == null) ? 0L : Math.max(0L, lesson.adena());
		final double share = (params.shareMin() + params.shareMax()) / 2.0;
		final double surchargeShare = (GearCrafting.SURCHARGE_MIN + GearCrafting.SURCHARGE_MAX) / 2.0;
		for (GearOrders.Order wish : shop.gearWishes())
		{
			if ((resting && (shop.gearBot(wish.botId()) != null)) || !mayTake(bot, wish, shop))
			{
				continue;
			}
			if (gearOffer(bot, shop, params, wish, reserve, levelFund, share, surchargeShare, context) != null)
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * The Merchant's gear business, when the shots need nothing: she works the book of orders, the strongest hunter first, one
	 * craft at a time. For the first wish she can fill she rolls the share she pays for stock (60 to 80% of the reference
	 * price), works out the cost and her price (the cost plus 10%, with the recipe's cost added), and checks that the hunter can
	 * pay it. She only lays out what she can afford; if the hunter can pay and she cannot cover the craft, the hunter pays the
	 * rest as an advance. The materials leave the stock, and she walks the towns to fetch them.
	 * @return whether she set off
	 */
	private static boolean gearTrip(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events, long reserve)
	{
		final Workshop shop = context.workshop();
		final GearCrafting.Params params = shop.gearParams();
		if (params == null)
		{
			return false;
		}
		final GearOrders.Order active = shop.gearCrafting(bot.getId());
		if (active != null)
		{
			// An order of hers is in the book as crafting but she is idle (a restart or a lost trip): the materials are bought, so she takes the craft up where it stood.
			resumeGearCraft(bot, active, now, context, events);
			return true;
		}
		final boolean resting = now < bot.getGearRestUntil(); // the safety control: after a streak she hunts and takes no hunter's order (a player's request skips it)
		final Random random = context.random();
		if (bot.getGearCap() <= 0)
		{
			bot.setGearStreak(0, params.streakFor(random.nextDouble())); // a new streak: this many orders in a row
		}
		// Her own leveling comes first: what the next lessons cost (books) stays out of what she lays out on a craft.
		final SkillPlanner.Lesson lesson = previewLesson(bot, trainingBudget(bot, purse(bot), context), context);
		final long levelFund = (lesson == null) ? 0L : Math.max(0L, lesson.adena());
		for (GearOrders.Order wish : ClanHooks.clanmatesFirst(bot, shop.gearWishes()))
		{
			if ((resting && (shop.gearBot(wish.botId()) != null)) || !mayTake(bot, wish, shop))
			{
				continue;
			}
			final double share = params.shareMin() + (random.nextDouble() * Math.max(0.0, params.shareMax() - params.shareMin()));
			final double surchargeShare = GearCrafting.SURCHARGE_MIN + (random.nextDouble() * (GearCrafting.SURCHARGE_MAX - GearCrafting.SURCHARGE_MIN));
			final GearOffer offer = gearOffer(bot, shop, params, wish, reserve, levelFund, share, surchargeShare, context);
			if (offer == null)
			{
				continue; // the hunter cannot pay, it is not craftable now, or the stock is short: next order
			}
			final GearCrafting.Recipe recipe = offer.recipe();
			final GearCrafting.Quote quote = offer.quote();
			final long advance = offer.advance();
			final long craftMs = Math.round(GearCrafting.craftMinutes(params.craftBaseMinutes(), recipe.craftLevel(), GearCrafting.craftLevelFor(bot.getLevel())) * 60_000.0);
			final GearAccepted accepted = shop.gearAccept(bot, wish, quote, advance, craftMs, now);
			if ((accepted == null) || accepted.towns().isEmpty())
			{
				continue; // the stock moved or the hunter could no longer pay: next order
			}
			final List<String> towns = accepted.towns();
			final long spent = Math.max(0L, quote.outlay() - accepted.saved());
			bot.setAdena(Math.max(0L, bot.getAdena() - spent + advance));
			EconomyLedger.get().money(EconomyLedger.Flow.CRAFT_MATERIALS, bot, town.name(), spent);
			if (accepted.saved() > 0L)
			{
				events.add(new DecisionLog.Event(null, "Put its own crystals into the piece, saving " + DecisionLog.num(accepted.saved()) + " adena on materials"));
			}
			EconomyLedger.get().money(EconomyLedger.Flow.BOT_TRADE_IN, bot, town.name(), advance);
			if (quote.recipeCost() > 0L)
			{
				bot.addGearRecipe(recipe.recipeItemId());
			}
			bot.setActivity(GEAR_SHOP);
			bot.setLeg(TravelLeg.stay(point(bot), now, Math.max(1, towns.size()) * params.shopLegMs()));
			events.add(new DecisionLog.Event(null, "Took an order for item " + recipe.productId() + " from a level " + wish.botLevel() + " hunter at " + DecisionLog.num(quote.price()) + " adena (materials " + DecisionLog.num(quote.materials()) + ((quote.recipeCost() > 0L) ? (", recipe " + DecisionLog.num(quote.recipeCost()) + ", " + DecisionLog.num(quote.surcharge()) + " of it in the price") : "") + ((advance > 0L) ? (", advance " + DecisionLog.num(advance) + " from the hunter") : "") + "). Walks " + String.join(", ", towns) + " for the stock"));
			return true;
		}
		return false;
	}

	/** She takes up a craft whose materials are bought, for what is left of its time (after a restart, say). */
	private static void resumeGearCraft(ColdBot bot, GearOrders.Order order, long now, Context context, List<DecisionLog.Event> events)
	{
		final Town where = (order.town() == null) ? null : context.catalog().town(order.town());
		if (where != null)
		{
			moveTo(bot, where.arrival());
			bot.setTown(where.name());
		}
		final long left = Math.max(60_000L, order.craftMs() - Math.max(0L, now - order.at()));
		bot.setActivity(GEAR_CRAFT);
		bot.setLeg(TravelLeg.stay(point(bot), now, left));
		events.add(new DecisionLog.Event(null, "Took up the craft of item " + order.productId() + " again (about " + minutes(left) + " left)"));
	}

	/** The buying trip is over: she is in the last town and starts the craft, which takes her a while. */
	private static void beginGearCraft(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final Workshop shop = context.workshop();
		final GearOrders.Order order = (shop == null) ? null : shop.gearCrafting(bot.getId());
		if (order == null)
		{
			leaveTown(bot, now, context, events); // the order is gone (cancelled or lost): back to hunting
			return;
		}
		final Town where = (order.town() == null) ? null : context.catalog().town(order.town());
		if (where != null)
		{
			moveTo(bot, where.arrival());
			bot.setTown(where.name());
		}
		bot.setActivity(GEAR_CRAFT);
		bot.setLeg(TravelLeg.stay(point(bot), now, Math.max(60_000L, order.craftMs())));
		events.add(new DecisionLog.Event(null, "Began crafting item " + order.productId() + " in " + bot.getTown() + " (about " + minutes(order.craftMs()) + ")"));
	}

	/** The craft is done: the piece is parked in its sale town for the hunter, and she waits there a while for it. */
	private static void finishGearCraft(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final Workshop shop = context.workshop();
		final GearOrders.Order order = (shop == null) ? null : shop.gearCrafting(bot.getId());
		if (order == null)
		{
			leaveTown(bot, now, context, events);
			return;
		}
		String saleTown = GearCrafting.C_TOWN;
		for (GearCrafting.Recipe recipe : shop.gearRecipes())
		{
			if (recipe.productId() == order.productId())
			{
				saleTown = recipe.saleTown();
			}
		}
		final Town dest = context.catalog().town(saleTown);
		shop.gearReady(order.botId(), saleTown, now);
		// The safety control: after her streak of orders (4 to 10, rolled when it started) she hunts for a guaranteed time before the next.
		final boolean forPlayer = shop.gearBot(order.botId()) == null; // a player's order does not count toward her streak
		final int streak = forPlayer ? bot.getGearStreak() : (bot.getGearStreak() + 1);
		if (forPlayer)
		{
			// no change
		}
		else if (streak >= Math.max(1, bot.getGearCap()))
		{
			bot.setGearStreak(0, 0);
			bot.setGearRestUntil(now + shop.gearParams().huntMs() + shop.gearParams().meetMs());
		}
		else
		{
			bot.setGearStreak(streak, bot.getGearCap());
		}
		long wait = shop.gearParams().meetMs();
		if ((dest != null) && !dest.name().equals(bot.getTown()))
		{
			moveTo(bot, dest.arrival());
			bot.setTown(dest.name()); // she walks to the gatekeeper and takes it: no fee, but not instant
			wait += shop.gearParams().shopLegMs();
		}
		bot.setActivity(GEAR_MEET);
		bot.setLeg(TravelLeg.stay(point(bot), now, wait));
		events.add(new DecisionLog.Event(null, "Finished item " + order.productId() + " and left it in " + saleTown + " for its hunter. Waits there " + minutes(shop.gearParams().meetMs())));
	}

	/**
	 * A handful of crafts is not worth the trip to Devil's Isle: the Merchant crafts it on the spot (no time, no fee, no scroll),
	 * carries it to the town it sells in and puts it on sale, then goes back to hunting.
	 * @param cost the adena already taken for the materials (for the message only)
	 * @return whether she set off for the sale town (false: she is in it, and the batch is on sale)
	 */
	private static boolean craftInTown(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events, int item, long count, String saleTown, String what, long cost)
	{
		bot.setCarry(item, count, saleTown);
		events.add(new DecisionLog.Event(null, "A small batch: crafted " + DecisionLog.num(count) + " " + what + " (item " + item + ") in " + town.name() + " without going to " + CRAFT_ZONE));
		final Town dest = context.catalog().town(saleTown);
		if ((dest == null) || (dest == town))
		{
			listCarry(bot, context, events);
			return false;
		}
		bot.setTown(dest.name());
		bot.setActivity(DELIVERING);
		bot.setLeg(TravelLeg.stay(dest.arrival(), now, context.travel().escapeCastMs()));
		events.add(new DecisionLog.Event(null, "Heads to " + dest.name() + " to put them on sale (gatekeeper 0 adena)"));
		return true;
	}

	/** @return what a Merchant's batch is: shots, or pieces of gear */
	private static String carryNoun(ColdBot bot)
	{
		return (ShotCrafting.byShot(bot.getCarryItem()) != null) ? "shots" : "pieces of gear";
	}

	/** Pays the gatekeeper to another town for a Merchant's business there; its errands run again on arrival. */
	private static boolean hop(ColdBot bot, Town from, String to, String why, long now, Context context, List<DecisionLog.Event> events)
	{
		final Town dest = context.catalog().town(to);
		final long fee = (dest == null) ? -1L : from.feeTo(to);
		if ((fee < 0L) || (dest == from))
		{
			return false;
		}
		final long pay = 0L; // a true merchant moves its money and goods by alt and warehouse: no gatekeeper fee between towns
		bot.setTown(dest.name());
		bot.setActivity(TO_TOWN);
		bot.setLeg(TravelLeg.stay(dest.arrival(), now, context.travel().escapeCastMs()));
		events.add(new DecisionLog.Event(null, "Goes to " + dest.name() + " for " + why + " (gatekeeper " + DecisionLog.num(pay) + " adena)"));
		return true;
	}

	/** The half hour on the isle is over: the materials are shots now, and the bot reads its Scroll of Escape. */
	private static void finishCrafting(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		bot.setEscapes(Math.max(0L, bot.getEscapes() - 1L));
		bot.setActivity(CRAFT_RETURN);
		bot.setLeg(TravelLeg.stay(point(bot), now, context.travel().escapeCastMs()));
		events.add(new DecisionLog.Event(null, "Finished crafting " + DecisionLog.num(bot.getCarryCount()) + " " + carryNoun(bot) + ". Reads a Scroll of Escape"));
	}

	/** Back from the isle in Giran: sells there, or pays the gatekeeper to the town it meant to sell in. */
	private static void arriveFromIsle(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final Town giran = context.catalog().town(MATERIALS_TOWN);
		if (giran == null)
		{
			bot.setCarry(0, 0L, null);
			bot.setLeg(null);
			bot.setActivity(HUNTING);
			return;
		}
		moveTo(bot, giran.arrival());
		bot.setTown(giran.name());
		final String sale = (bot.getCarryTown() == null) ? giran.name() : bot.getCarryTown();
		final Town dest = context.catalog().town(sale);
		final long fee = (dest == null) ? -1L : giran.feeTo(sale);
		final long pay = 0L; // the Merchant's trips between towns cost no gatekeeper fee
		if (sale.equals(giran.name()) || (fee < 0L))
		{
			listCarry(bot, context, events);
			if (!visitTrainer(bot, giran, now, context, events))
			{
				leaveTown(bot, now, context, events);
			}
			return;
		}
		bot.setTown(dest.name());
		bot.setActivity(DELIVERING);
		bot.setLeg(TravelLeg.stay(dest.arrival(), now, context.travel().escapeCastMs()));
		events.add(new DecisionLog.Event(null, "Back in Giran. Heads to " + dest.name() + " to sell its " + carryNoun(bot) + " (gatekeeper " + DecisionLog.num(pay) + " adena)"));
	}

	/** Puts the shots a Merchant carries on sale in the town it is in. */
	private static void listCarry(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final Workshop shop = context.workshop();
		final long count = bot.getCarryCount();
		if ((shop != null) && (count > 0L) && (bot.getTown() != null))
		{
			shop.list(bot.getTown(), bot.getId(), bot.getCarryItem(), count);
			final ShotCrafting.Recipe recipe = ShotCrafting.byShot(bot.getCarryItem());
			events.add(new DecisionLog.Event(null, "Put " + DecisionLog.num(count) + " " + carryNoun(bot) + " (item " + bot.getCarryItem() + ") on sale in " + bot.getTown() + ((recipe == null) ? "" : (", never below " + DecisionLog.num(ShotCrafting.floorPrice(recipe, shop.prices())) + " adena each"))));
		}
		bot.setCarry(0, 0L, null);
	}

	/**
	 * Moves the class-change quest along while hunting: a bot that reaches the level of its next class change sets out to
	 * take the quest, and one whose quest hunt is over heads back to hand it in.
	 */
	private static void progressClassQuest(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		if (context.classQuestMs() == null)
		{
			return;
		}
		final ClassPath.Quest quest = bot.getQuest();
		if (quest == null)
		{
			// On its way to a pet quest NPC it finishes that stop first: a class change set now would be taken at that NPC's town.
			if (bot.isOnSub() || !ClassPath.due(bot.getClassId(), bot.getLevel()) || CLASS_MASTER.equals(bot.getActivity())) // a subclass takes no class change
			{
				return;
			}
			final int target = ClassPath.next(bot.getClassId(), bot.getId(), bot.getName());
			if ((target < 0) || (ClassPath.master(bot.getClassId(), target) == null))
			{
				return;
			}
			bot.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, target, 0L));
			events.add(new DecisionLog.Event(null, "Reached level " + bot.getLevel() + ": time to become a " + ClassPath.name(target) + ". Needs the quest from a class master"));
		}
		else if ((quest.stage() == ClassPath.Stage.HUNT) && (now >= quest.endAt()))
		{
			bot.setQuest(new ClassPath.Quest(ClassPath.Stage.RETURN, quest.target(), 0L));
			events.add(new DecisionLog.Event(null, "Finished the quest hunt for " + ClassPath.name(quest.target()) + ". Needs to hand it in to a class master"));
		}
		else if (quest.runs() && (questState(bot, context) != null) && !questState(bot, context).finished() && (context.quests().plan(questState(bot, context).quests().get(0)) == null) && (context.classQuestMs() != null))
		{
			// Its quest is no longer walked (set False in quests.ini): the change finishes on the flat quest timer instead.
			final long[] questMs = context.classQuestMs();
			final int off = questState(bot, context).quests().get(0);
			bot.setQuest(new ClassPath.Quest(ClassPath.Stage.HUNT, quest.target(), now + questMs[Math.max(0, Math.min(questMs.length - 1, ClassPath.tier(bot.getClassId())))]));
			bot.setQuestRun(null);
			events.add(new DecisionLog.Event(null, "The quest Q" + off + " for " + ClassPath.name(quest.target()) + " is no longer walked: finishes it on the flat quest timer"));
		}
		else if (quest.runs() && ((questState(bot, context) == null) || questState(bot, context).finished() || (ColdQuest.current(context.quests(), questState(bot, context)) == null)))
		{
			// Done with its quests, or a row whose quest place is lost: the class master is next.
			bot.setQuest(new ClassPath.Quest(ClassPath.Stage.RETURN, quest.target(), 0L));
			events.add(new DecisionLog.Event(null, "Finished the quests for " + ClassPath.name(quest.target()) + ". Needs to hand them in to a class master"));
		}
	}

	/**
	 * Quests in town: hands in what is ready and was given here (a quest paid per item also hands in what it has when the
	 * bot has outgrown it), gives up what it has outgrown, then takes the best quests this town offers up to its limit.
	 * Called on every town visit, before the shopping, so a reward of potions or shots means less to buy.
	 */
	static void townQuests(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final Quests quests = context.starterQuests();
		if ((quests == null) || (quests.book() == null) || (town == null))
		{
			return;
		}
		final QuestBook book = quests.book();
		final QuestBook.State state = bot.getQuests();
		for (int id : state.active().keySet())
		{
			final QuestBook.Quest quest = book.quest(id);
			if (quest == null)
			{
				state.drop(id);
				continue;
			}
			final int[] progress = state.progress(id);
			final boolean here = town.name().equals(book.town(id));
			final boolean ready = QuestBook.ready(quest, progress);
			final boolean outgrown = bot.getLevel() > quest.maxLevel();
			if (here && (ready || (outgrown && quest.paidPerItem() && (QuestBook.collected(progress) > 0))))
			{
				handInQuest(bot, town, quest, progress, context, events);
			}
			else if (outgrown && (!ready || (bot.getLevel() > (quest.maxLevel() + Zone.OUTGROWN_GAP))))
			{
				state.finish(quest, false, false);
				events.add(new DecisionLog.Event(null, "Gave up " + quest.name() + ": at level " + bot.getLevel() + " it has outgrown it"));
			}
		}
		if (state.count() >= quests.maxActive())
		{
			return;
		}
		for (QuestBook.Quest quest : book.offered(town.name(), bot.getLevel(), bot.getRace(), state, q -> questHuntable(bot, q, context), itemId -> (context.gear() != null) && (context.gear().items().piece(itemId) != null)))
		{
			if (state.count() >= quests.maxActive())
			{
				break;
			}
			state.take(quest);
			events.add(new DecisionLog.Event(null, "Took the quest " + quest.name() + " in " + town.name() + (quest.repeat() ? "" : " (done once)")));
		}
	}

	/**
	 * Miss Queen, the Adventurers' Guide, in the towns her script spawns her in: once per character she gives a bot of
	 * levels 6 to 25 a weapon exchange coupon for trainees before its first class change and one for travelers after it,
	 * and it takes the weapon of her list that suits its class, when that beats what it wears (else it comes back later).
	 * A bot that wears a weapon of her list trades it back for a new coupon and takes another one of the list when that
	 * suits it better (after a class change, say). A coupon weapon cannot be sold, so a returned one is simply gone.
	 */
	public static void couponWeapons(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final Quests quests = context.starterQuests();
		final GearShop shop = context.gear();
		if ((quests == null) || (quests.book() == null) || (shop == null) || (town == null))
		{
			return;
		}
		final QuestBook book = quests.book();
		final QuestBook.State state = bot.getQuests();
		final int tier = ClassPath.tier(bot.getClassId());
		for (QuestBook.Coupon coupon : book.coupons())
		{
			if (!coupon.towns().contains(town.name()))
			{
				continue;
			}
			final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
			final Integer worn = gear.get(LivingGear.Slot.WEAPON);
			final boolean swap = (worn != null) && coupon.weapons().contains(worn);
			final boolean fresh = !state.hadCoupon(coupon.id()) && coupon.gives(tier, bot.getLevel());
			if (!fresh && !swap)
			{
				continue;
			}
			final List<LivingGear.Piece> choices = new ArrayList<>();
			for (int itemId : coupon.weapons())
			{
				final LivingGear.Piece piece = shop.items().piece(itemId);
				if ((piece != null) && ((worn == null) || (itemId != worn)) && shop.wearable(itemId))
				{
					choices.add(piece);
				}
			}
			final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
			// Only the best weapon of the list, and only into the weapon slot: work it out on a copy first.
			final List<LivingGear.Change> trial = LivingGear.wearDrops(new EnumMap<>(gear), choices, fit, bot.getLevel(), shop.items());
			if (trial.isEmpty() || (trial.get(0).slot() != LivingGear.Slot.WEAPON))
			{
				continue;
			}
			final LivingGear.Piece chosen = trial.get(0).piece();
			final List<LivingGear.Change> changes = LivingGear.wearDrops(gear, List.of(chosen), fit, bot.getLevel(), shop.items());
			if (changes.isEmpty())
			{
				continue;
			}
			final Map<Integer, Long> takenOff = new TreeMap<>();
			for (int itemId : changes.get(0).removed())
			{
				if (book.couponOf(itemId) == null)
				{
					takenOff.merge(itemId, 1L, Long::sum); // its own weapon goes into its bag; a coupon weapon goes back to her
				}
			}
			setGear(bot, gear, shop);
			if (fresh)
			{
				state.takeCoupon(coupon.id());
				events.add(new DecisionLog.Event(null, "Got the " + coupon.name() + " from Miss Queen in " + town.name() + " and took " + LivingGear.describe(changes.get(0), fit) + " from the Adventurers' Guild"));
			}
			else
			{
				final LivingGear.Piece old = shop.items().piece(worn);
				events.add(new DecisionLog.Event(null, "Traded " + ((old == null) ? "its coupon weapon" : old.name()) + " back to Miss Queen in " + town.name() + " for a new coupon and took " + LivingGear.describe(changes.get(0), fit)));
			}
			if (!takenOff.isEmpty())
			{
				if (context.storage() != null)
				{
					pickUp(bot, takenOff, context, events);
				}
				else
				{
					long value = 0L;
					for (int itemId : takenOff.keySet())
					{
						final LivingGear.Piece piece = shop.items().piece(itemId);
						value += (piece == null) ? 0L : piece.sellPrice();
					}
					bot.setLoot(Math.min(ColdEconomy.MAX_ADENA, bot.getLoot() + value));
				}
			}
		}
	}

	/** Hands a quest in: the reward goes into its purse, its supplies, its gear or its bag. */
	private static void handInQuest(ColdBot bot, Town town, QuestBook.Quest quest, int[] progress, Context context, List<DecisionLog.Event> events)
	{
		final QuestBook book = context.starterQuests().book();
		final QuestBook.HandIn handIn = book.handIn(quest, progress, LivingSupplies.isMystic(bot.getClassId()), bot.getQuests().newbie(), context.random());
		bot.getQuests().finish(quest, true, handIn.newbiePaid());
		final Map<Integer, Long> items = new TreeMap<>(handIn.items());
		final long adena = items.getOrDefault(DropYield.ADENA, 0L);
		items.remove(DropYield.ADENA);
		if (adena > 0L)
		{
			bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + adena));
			EconomyLedger.get().money(EconomyLedger.Flow.QUEST_REWARDS, bot, town.name(), adena);
		}
		final RewardItems sorted = sortReward(bot, items, context);
		final List<String> used = sorted.used();
		final List<Integer> pieces = sorted.pieces();
		final Map<Integer, Long> bag = sorted.bag();
		final Storage storage = context.storage();
		final String gift = ((adena > 0L) ? (DecisionLog.num(adena) + " adena") : "") + (used.isEmpty() ? "" : (((adena > 0L) ? ", " : "") + String.join(", ", used)));
		final String things = bag.isEmpty() && pieces.isEmpty() ? "" : ((gift.isEmpty() ? "" : " and ") + ((storage == null) ? (bag.size() + pieces.size()) + " items" : describe(merge(bag, pieces), storage)));
		events.add(new DecisionLog.Event(null, "Handed in " + quest.name() + " in " + town.name() + ": " + (gift.isEmpty() ? "" : gift) + things + ((handIn.exp() > 0L) ? (", " + DecisionLog.num(handIn.exp()) + " exp") : "")));
		takeReward(bot, sorted, context, events);
		addQuestExp(bot, handIn.exp(), context, events);
		if (handIn.sp() > 0L)
		{
			bot.setSp(Math.min(ColdEconomy.MAX_ADENA, bot.getSp() + handIn.sp()));
		}
	}

	/**
	 * A quest reward's items sorted the way the bot uses them.
	 * @param used what went straight into its supplies, as text (potions, Scrolls of Escape, shots, arrows)
	 * @param pieces gear pieces, one entry a piece (at most ten of a kind), worn when better (takeReward)
	 * @param bag the rest, picked up into its bag
	 */
	private record RewardItems(List<String> used, List<Integer> pieces, Map<Integer, Long> bag)
	{
	}

	/** Puts a reward's supplies on the bot (potions, Scrolls of Escape, shots it fires, its arrows) and sorts the rest into gear and bag items. */
	private static RewardItems sortReward(ColdBot bot, Map<Integer, Long> items, Context context)
	{
		final List<String> used = new ArrayList<>();
		final List<Integer> pieces = new ArrayList<>();
		final Map<Integer, Long> bag = new TreeMap<>();
		final GearShop shop = context.gear();
		final int soulshot = LivingSupplies.shotIdForGrade(bot.getClassId(), 0, false);
		for (Map.Entry<Integer, Long> entry : items.entrySet())
		{
			final int itemId = entry.getKey();
			final long count = entry.getValue();
			if (LivingSupplies.healOf(itemId) > 0.0)
			{
				bot.addPotions(itemId, count);
				used.add(DecisionLog.num(count) + " potions");
			}
			else if (itemId == LivingSupplies.SCROLL_OF_ESCAPE)
			{
				bot.setEscapes(bot.getEscapes() + count);
				used.add(DecisionLog.num(count) + " Scroll of Escape");
			}
			else if (noGradeShot(itemId) != 0)
			{
				// Newbie shots fire like the no grade ones: they join its stock while it fires no grade shots of that kind.
				final int kind = noGradeShot(itemId);
				final int current = (bot.getShotItem() == 0) ? soulshot : bot.getShotItem();
				if (current == kind)
				{
					bot.setShotItem(kind);
					bot.setSoulshots(bot.getSoulshots() + count);
					used.add(DecisionLog.num(count) + " shots");
				}
				else
				{
					bag.merge(itemId, count, Long::sum);
				}
			}
			else if ((bot.getArrowItem() == itemId) && (itemId != 0))
			{
				bot.setArrows(itemId, bot.getArrows() + count);
				used.add(DecisionLog.num(count) + " arrows");
			}
			else if ((shop != null) && (shop.items().piece(itemId) != null))
			{
				for (long i = 0; i < Math.min(count, 10L); i++)
				{
					pieces.add(itemId);
				}
			}
			else
			{
				bag.merge(itemId, count, Long::sum);
			}
		}
		return new RewardItems(used, pieces, bag);
	}

	/** Wears the reward's gear when it is better (the rest is loot it sells) and picks up its other items; with no item model (no storage) they go into its bag as they are. */
	private static void takeReward(ColdBot bot, RewardItems sorted, Context context, List<DecisionLog.Event> events)
	{
		if (context.storage() == null)
		{
			merge(sorted.bag(), sorted.pieces()).forEach((itemId, count) -> bot.getItems().takeIn(itemId, count));
			return;
		}
		if (!sorted.pieces().isEmpty())
		{
			bot.setLoot(Math.min(ColdEconomy.MAX_ADENA, bot.getLoot() + findDrops(bot, sorted.pieces(), context, events)));
		}
		if (!sorted.bag().isEmpty())
		{
			pickUp(bot, sorted.bag(), context, events);
		}
	}

	private static Map<Integer, Long> merge(Map<Integer, Long> bag, List<Integer> pieces)
	{
		final Map<Integer, Long> all = new TreeMap<>(bag);
		for (int piece : pieces)
		{
			all.merge(piece, 1L, Long::sum);
		}
		return all;
	}

	/** Newbie soulshots and spiritshots fire as the no grade ones: @return the no grade shot an item counts as, or 0 */
	static int noGradeShot(int itemId)
	{
		switch (itemId)
		{
			case 1835: // Soulshot: No Grade
			case 5789: // Soulshot: No Grade for Beginners
			{
				return 1835;
			}
			case 2509: // Spiritshot: No Grade
			case 5790: // Spiritshot: No Grade for Beginners
			{
				return 2509;
			}
			default:
			{
				return 0;
			}
		}
	}

	/** Quest experience, with the levels it makes. */
	private static void addQuestExp(ColdBot bot, long exp, Context context, List<DecisionLog.Event> events)
	{
		if ((exp <= 0L) || (context.expToNext() == null))
		{
			return;
		}
		int level = bot.getLevel();
		long into = Math.max(0L, bot.getExpIntoLevel()) + exp;
		for (long need = context.expToNext().applyAsLong(level); (need > 0L) && (into >= need); need = context.expToNext().applyAsLong(level))
		{
			into -= need;
			level++;
		}
		if (level > bot.getLevel())
		{
			events.add(new DecisionLog.Event(null, "Reached level " + level + " from its quest reward"));
		}
		bot.setLevel(level);
		bot.setExpIntoLevel(into);
	}

	/**
	 * @return whether a bot can hunt for a quest now: one of the monsters its first open step needs lives in a zone it may
	 *         use at its level (its own race's newbie grounds while it is young, or a zone that fits it)
	 */
	static boolean questHuntable(ColdBot bot, QuestBook.Quest quest, Context context)
	{
		final int[] progress = bot.getQuests().active(quest.id()) ? bot.getQuests().progress(quest.id()) : new int[quest.steps().size()];
		final java.util.Set<Integer> targets = QuestBook.targets(quest, progress);
		for (Zone zone : context.catalog().zones())
		{
			if (zone.isStarter() ? (!zone.starterRace().equals(bot.getRace()) || (bot.getLevel() > zone.maxLevel())) : ((bot.getLevel() < (zone.questFirst() - 3)) || (bot.getLevel() > zone.questLastLevel())))
			{
				continue;
			}
			if (questMeets(zone, targets, context.starterQuests().book()))
			{
				return true;
			}
		}
		return false;
	}

	private static boolean questMeets(Zone zone, java.util.Set<Integer> targets, QuestBook book)
	{
		for (ZoneCatalog.Monster monster : zone.monsters())
		{
			if (targets.contains(monster.npcId()))
			{
				return true;
			}
		}
		for (int npcId : book.hunts(zone.name()).keySet())
		{
			if (targets.contains(npcId))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Moves a hunting bot's quests along by the kills of a stretch: each monster of its zone is killed as often as it spawns
	 * there, the quest monsters the quest tool added to the zone with them, and every kill of one its quests needs rolls
	 * the item. Called by the resolver for cold bots only, so a hot bot's quests wait while it plays live.
	 * @param bot the bot
	 * @param kills the stretch's kills (its share, in a party)
	 * @param context the world
	 * @param events receives a quest that has everything it needs
	 */
	public static void huntQuests(ColdBot bot, double kills, Context context, List<DecisionLog.Event> events)
	{
		final Quests quests = context.starterQuests();
		if ((quests == null) || (quests.book() == null) || (kills <= 0.0) || (bot.getQuests().count() == 0))
		{
			return;
		}
		final Zone zone = context.catalog().zone(bot.getZone());
		if (zone == null)
		{
			return;
		}
		final QuestBook book = quests.book();
		final Map<Integer, Double> perMonster = questKills(zone, kills, book);
		for (Map.Entry<Integer, int[]> entry : bot.getQuests().active().entrySet())
		{
			final QuestBook.Quest quest = book.quest(entry.getKey());
			if ((quest == null) || (bot.getLevel() > quest.maxLevel()))
			{
				continue;
			}
			final int[] progress = bot.getQuests().progress(quest.id());
			final boolean before = QuestBook.ready(quest, progress);
			if ((QuestBook.progress(quest, progress, perMonster, context.random()) > 0) && !before && QuestBook.ready(quest, progress))
			{
				final String town = book.town(quest.id());
				events.add(new DecisionLog.Event("quest-ready-" + quest.id(), "Has what it needs for " + quest.name() + ((town == null) ? "" : (": hands it in on its next visit to " + town))));
			}
		}
	}

	/** @return how many of each monster a stretch of kills in a zone met, its own monsters and the quest monsters added to it */
	static Map<Integer, Double> questKills(Zone zone, double kills, QuestBook book)
	{
		final Map<Integer, Integer> counts = new java.util.HashMap<>();
		for (ZoneCatalog.Monster monster : zone.monsters())
		{
			counts.merge(monster.npcId(), monster.count(), Integer::sum);
		}
		book.hunts(zone.name()).forEach((npcId, count) -> counts.merge(npcId, count, Integer::sum));
		long total = 0L;
		for (int count : counts.values())
		{
			total += count;
		}
		final Map<Integer, Double> out = new java.util.HashMap<>();
		if (total <= 0L)
		{
			return out;
		}
		for (Map.Entry<Integer, Integer> entry : counts.entrySet())
		{
			out.put(entry.getKey(), (kills * entry.getValue()) / total);
		}
		return out;
	}

	/** @return whether a zone holds a monster one of the bot's quests needs now */
	static boolean questZone(ColdBot bot, Zone zone, Context context)
	{
		final Quests quests = context.starterQuests();
		if ((quests == null) || (quests.book() == null) || (bot.getQuests().count() == 0))
		{
			return false;
		}
		for (Map.Entry<Integer, int[]> entry : bot.getQuests().active().entrySet())
		{
			final QuestBook.Quest quest = quests.book().quest(entry.getKey());
			if ((quest != null) && !QuestBook.ready(quest, entry.getValue()) && questMeets(zone, QuestBook.targets(quest, entry.getValue()), quests.book()))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Why this bot needs a class master, for the planner, and what stops it going.
	 * @return the reason (null when it has no business with one) and the blocker (null when it can go)
	 */
	private static String[] classErrand(ColdBot bot, Town town, Context context)
	{
		final ClassPath.Quest quest = bot.getQuest();
		final ColdQuest.Task step = questVisit(bot, context);
		if (step != null)
		{
			return new String[]
			{
				"see " + step.npcName() + " for the " + questKind(bot) + " " + ColdQuest.name(context.quests(), questState(bot, context)),
				questBlocker(step, bot, town, context)
			};
		}
		if ((context.classQuestMs() == null) || (quest == null) || !quest.needsMaster())
		{
			return new String[2];
		}
		final String name = ClassPath.name(quest.target());
		final String reason = (quest.stage() == ClassPath.Stage.TAKE) ? ("take the class change quest for " + name) : ("hand in its quest and become a " + name);
		return new String[]
		{
			reason,
			masterBlocker(ClassPath.master(bot.getClassId(), quest.target()), "class master", bot, town, context)
		};
	}

	/**
	 * Why this bot wants to see its trainer, for the planner, and what stops it going: a batch of skills it can pay for.
	 * @return the reason (null when too few skills wait) and the blocker (null when it can go)
	 */
	private static String[] skillErrand(ColdBot bot, Town town, Context context)
	{
		final SkillPlanner.Lesson lesson = previewLesson(bot, trainingBudget(bot, purse(bot), context), context);
		if ((lesson == null) || (lesson.learned().size() < SKILL_TRIP_MIN))
		{
			return new String[2];
		}
		final String reason = "learn " + lesson.learned().size() + " skill levels at its trainer (" + DecisionLog.num(lesson.sp()) + " SP" + ((lesson.books() > 0) ? (", " + lesson.books() + ((lesson.books() == 1) ? " spellbook" : " spellbooks") + " for " + DecisionLog.num(lesson.adena()) + " adena") : "") + ")";
		return new String[]
		{
			reason,
			((town != null) && (town.trainer(bot.getClassId()) != null)) ? null : masterBlocker(ClassPath.trainer(bot.getClassId()), "trainer", bot, town, context)
		};
	}

	/** @return whether a bot too poor for the gatekeepers runs to this master: its class change is worth the walk, a few skills are not */
	private static boolean mayRun(String what)
	{
		return "class master".equals(what);
	}

	/**
	 * Works out the whole trip to a master before the bot sets out.
	 * @return why the bot cannot reach this master from its town, or null when it can: by gatekeeper (free, or the fees of
	 *         every hop and the reserve floor are in its purse) or, failing that, on foot to a master on its land
	 */
	private static String masterBlocker(String script, String what, ColdBot bot, Town town, Context context)
	{
		if (town == null)
		{
			return "no " + what + " it can reach";
		}
		return routeBlocker(context.catalog().masterRoute(script, town), mayRun(what) && (context.catalog().walkableMasterTown(script, town) != null), what, bot, town, context);
	}

	/** @return why the bot cannot make a trip by this gatekeeper route (or on foot when {@code canRun}), or null when it can */
	private static String routeBlocker(ZoneCatalog.Route route, boolean canRun, String what, ColdBot bot, Town town, Context context)
	{
		if ((route != null) && (route.last() == town))
		{
			return null;
		}
		// A bot the gatekeepers teleport for free needs no money for the way. Otherwise the fees of the whole route leave at
		// least the reserve floor, the money it leaves the master's town with for the way back out.
		if ((route != null) && (freeTeleport(bot, context) || ((route.fee() + context.supply().reserveFloor()) <= purse(bot))))
		{
			return null;
		}
		if (canRun)
		{
			return null; // too poor for the gatekeepers: it can still run there
		}
		return (route == null) ? ("no " + what + " it can reach") : ("cannot afford the gatekeepers (" + DecisionLog.num(route.fee()) + " adena to " + route.last().name() + ") and cannot walk there");
	}

	/** @return what a trainer visit would teach it now, on a copy of its skills, or null when skills are not tracked */
	private static SkillPlanner.Lesson previewLesson(ColdBot bot, long budget, Context context)
	{
		if ((context.skills() == null) || (bot.getSkills() == null))
		{
			return null;
		}
		return SkillPlanner.learn(context.skills().tree(bot.getClassId()), SkillPlanner.decode(bot.getSkills()), bot.getLevel(), trainableSp(bot), budget);
	}

	/** @return the SP it may spend at its trainer: a living clan leader keeps what its clan's next level takes (FPC-439) */
	private static long trainableSp(ColdBot bot)
	{
		return Math.max(0L, bot.getSp() - ClanHooks.leaderSpToKeep(bot));
	}

	/**
	 * A row from before skills were tracked starts with every skill its level allows, as the character it was given, so
	 * nothing is taken away; from then on it learns at the trainer.
	 */
	private static void trackSkills(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		if ((context.skills() == null) || (bot.getSkills() != null))
		{
			return;
		}
		final Map<Integer, Integer> known = new TreeMap<>();
		SkillPlanner.grantAll(context.skills().tree(bot.getClassId()), known, bot.getLevel());
		bot.setSkills(SkillPlanner.encode(known));
		if (bot.getLevel() > 1)
		{
			events.add(new DecisionLog.Event(null, "Starts learning at the trainer, knowing the " + known.size() + " skills of a level " + bot.getLevel() + " " + ClassPath.name(bot.getClassId())));
		}
	}

	/** At its trainer: learns every skill it can pay for in SP and spellbooks, keeping its adena reserve. */
	private static void learnSkills(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		if ((town == null) || (context.skills() == null) || (bot.getSkills() == null))
		{
			return;
		}
		final Map<Integer, Integer> known = SkillPlanner.decode(bot.getSkills());
		final SkillPlanner.Lesson lesson = SkillPlanner.learn(context.skills().tree(bot.getClassId()), known, bot.getLevel(), trainableSp(bot), trainingBudget(bot, bot.getAdena(), context));
		if (!lesson.any())
		{
			return;
		}
		bot.setSp(Math.max(0L, bot.getSp() - lesson.sp()));
		bot.setAdena(Math.max(0L, bot.getAdena() - lesson.adena()));
		EconomyLedger.get().money(EconomyLedger.Flow.SKILLS, bot, null, lesson.adena());
		bot.setSkills(SkillPlanner.encode(known));
		final StringBuilder text = new StringBuilder("Learned ").append(lesson.learned().size()).append(" skill levels from its trainer in ").append(town.name()).append(" for ").append(DecisionLog.num(lesson.sp())).append(" SP");
		if (lesson.books() > 0)
		{
			text.append(", buying ").append(lesson.books()).append((lesson.books() == 1) ? " spellbook" : " spellbooks").append(" for ").append(DecisionLog.num(lesson.adena())).append(" adena");
		}
		if (lesson.shortSp() > 0)
		{
			text.append(". ").append(lesson.shortSp()).append(" more wait for SP");
		}
		if (lesson.shortAdena() > 0)
		{
			text.append((lesson.shortSp() > 0) ? ", " : ". ").append(lesson.shortAdena()).append(" wait for spellbook money");
		}
		events.add(new DecisionLog.Event(null, text.toString()));
	}

	/**
	 * After its errands, a bot with business at a class master walks to one in this town, or pays the gatekeeper to the
	 * nearest town that has one and runs its errands there.
	 * @return whether it set off
	 */
	private static boolean visitClassMaster(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		final ColdQuest.Task step = questVisit(bot, context);
		if (step != null)
		{
			if (waitsForFateWeapon(bot, town, context, events))
			{
				return false; // no trip to Reorin without the weapon: it hunts, its crafter order is posted (wishFor) and picked up (takeFateWeapon)
			}
			return (questCost(bot, context) <= bot.getAdena()) && visitQuestNpc(bot, town, step, now, context, events); // it waits until it can pay what the NPC is handed
		}
		final ClassPath.Quest quest = bot.getQuest();
		if ((context.classQuestMs() == null) || (quest == null) || !quest.needsMaster())
		{
			return false;
		}
		return visitMaster(bot, town, ClassPath.master(bot.getClassId(), quest.target()), CLASS_MASTER, "class master", now, context, events);
	}

	/**
	 * After its errands, a bot with skills waiting walks to its trainer in this town; for a batch worth a trip of its own
	 * it also pays the gatekeeper to the nearest town that has one.
	 * @return whether it set off
	 */
	private static boolean visitTrainer(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		if (town == null)
		{
			return false;
		}
		final SkillPlanner.Lesson lesson = previewLesson(bot, trainingBudget(bot, bot.getAdena(), context), context);
		if ((lesson == null) || !lesson.any())
		{
			return false;
		}
		// A guild master in this town that teaches its class (every village has them for its races): it learns here.
		final Point local = town.trainer(bot.getClassId());
		if (local != null)
		{
			walkToMaster(bot, local, TRAINER, now, context);
			return true;
		}
		final String trainer = ClassPath.trainer(bot.getClassId());
		if ((town.master(trainer) == null) && (lesson.learned().size() < SKILL_TRIP_MIN))
		{
			return false; // a skill or two can wait for a visit to a town with its trainer
		}
		return visitMaster(bot, town, trainer, TRAINER, "trainer", now, context, events);
	}

	/** Sets the bot walking to a master or trainer in its town, as {@code activity}, with the stop there. */
	private static void walkToMaster(ColdBot bot, Point master, String activity, long now, Context context)
	{
		final Point from = point(bot);
		final long walk = TravelLeg.walk(from, master, 0L, context.travel().moveSpeed()).durationMs();
		bot.setActivity(activity);
		bot.setLeg(new TravelLeg(from, master, now, now + walk + context.travel().errandStopMs()));
	}

	/**
	 * Walks to a class master in this town (as {@code activity}), or pays the gatekeeper to the nearest town that has one
	 * and runs its errands there first.
	 * @return whether it set off
	 */
	private static boolean visitMaster(ColdBot bot, Town town, String script, String activity, String what, long now, Context context, List<DecisionLog.Event> events)
	{
		final Point master = town.master(script);
		if (master != null)
		{
			walkToMaster(bot, master, activity, now, context);
			return true;
		}
		// The whole trip is worked out first: what every hop costs, whether the purse covers it, and if not whether it can run.
		final ZoneCatalog.Route route = context.catalog().masterRoute(script, town);
		if (gatekeeperHop(bot, town, route, what, now, context, events))
		{
			return true;
		}
		final Town walkTo = mayRun(what) ? context.catalog().walkableMasterTown(script, town) : null;
		if ((walkTo != null) && (walkTo != town))
		{
			// Too poor for the way (or no gatekeeper goes there): it runs, as a player with no money would.
			final Point from = point(bot);
			final TravelLeg walk = TravelLeg.walk(from, shopsOf(walkTo), now, travelSpeed(bot, context.travel().moveSpeed()));
			bot.setTown(walkTo.name());
			bot.setActivity(WALKING_TO_TOWN);
			bot.setLeg(walk);
			events.add(new DecisionLog.Event(null, ((route == null) ? ("No gatekeeper reaches a " + what) : ("Cannot afford the gatekeepers (" + DecisionLog.num(route.fee()) + " adena)")) + ", so runs to the " + what + " in " + walkTo.name() + " (about " + minutes(walk.durationMs()) + ")"));
			return true;
		}
		events.add(new DecisionLog.Event((route == null) ? ("nomaster-" + script) : ("masterfee-" + route.last().name()), (route == null) ? ("No " + what + " it can reach from " + town.name()) : ("Cannot afford the gatekeepers to the " + what + " in " + route.last().name() + " yet")));
		return false;
	}

	/**
	 * Pays the first gatekeeper hop of a route to a town with the {@code what} it wants, when the whole route is covered
	 * (free, or every hop and the reserve floor are in the purse). Its errands run again on arrival.
	 * @return whether it set off
	 */
	private static boolean gatekeeperHop(ColdBot bot, Town town, ZoneCatalog.Route route, String what, long now, Context context, List<DecisionLog.Event> events)
	{
		final boolean free = freeTeleport(bot, context);
		if ((route == null) || (route.first() == town) || !(free || ((route.fee() + context.supply().reserveFloor()) <= bot.getAdena())))
		{
			return false;
		}
		final Town other = route.first();
		final long listed = town.feeTo(other.name());
		final long fee = free ? 0L : Math.max(0L, listed);
		bot.setAdena(bot.getAdena() - fee);
		EconomyLedger.get().money(EconomyLedger.Flow.TELEPORTS, bot, town.name(), fee);
		bot.setTown(other.name());
		bot.setActivity(TO_TOWN);
		bot.setLeg(TravelLeg.stay(other.arrival(), now, context.travel().escapeCastMs()));
		final String hops = (other == route.last()) ? "" : (" on its way to " + route.last().name());
		events.add(new DecisionLog.Event(null, (fee > 0L) ? ("Paid the " + town.name() + " gatekeeper " + DecisionLog.num(fee) + " adena to go to the " + what + " in " + other.name() + hops) : ("Took the " + town.name() + " gatekeeper (free) to go to the " + what + " in " + other.name() + hops)));
		return true;
	}

	// ----------------------------------------------------------------------------- the class quest runner (ColdQuest, item 17B)

	/**
	 * @return where the bot is in the quests it walks: its class quests while it changes class, else its pet quest (paused while a class change is due), or
	 *         null when it is not on the quest runner
	 */
	private static ColdQuest.State questState(ColdBot bot, Context context)
	{
		return questState(bot, context.quests());
	}

	/** @return questState(bot, context) for the tables alone */
	public static ColdQuest.State questState(ColdBot bot, ColdQuest.Data quests)
	{
		final ClassPath.Quest quest = bot.getQuest();
		if ((quests == null) || ((quest != null) && !quest.runs()))
		{
			return null;
		}
		return (quest != null) ? ColdQuest.State.decode(bot.getQuestRun()) : petInProgress(bot) ? ColdQuest.State.decode(bot.getPetRun()) : ColdQuest.State.decode(bot.getSideRun()); // class change first, then its pet, then a side quest
	}

	/** @return what the quest the bot walks is for, in the decision log */
	private static String questKind(ColdBot bot)
	{
		return (bot.getQuest() != null) ? "class change quest" : petInProgress(bot) ? "pet quest" : "quest";
	}

	/** @return whether the bot is on its pet quest (taken and not done) */
	private static boolean petInProgress(ColdBot bot)
	{
		return (bot.getPetRun() != null) && !PET_DONE.equals(bot.getPetRun());
	}

	/** The noblesse path's quests: Fate's Whisper and Mimir's Elixir open subclasses, the four Possessor quests make a noble. */
	public static final int Q_FATE = 234;
	public static final int Q_MIMIR = 235;
	/** Q373 Supplier of Reagents as two path quests: the Pure Silver Q235 needs, and the Lunargent and Hellfire Oil Q241 needs. */
	public static final int Q_PURE_SILVER = 37301;
	public static final int Q_REAGENTS = 37302;
	public static final int Q_NOBLESSE = 247;
	/** The Possessor quests and the subclass level each starts at. */
	private static final int[][] POSSESSOR =
	{
		{
			241,
			50
		},
		{
			242,
			60
		},
		{
			246,
			65
		},
		{
			247,
			75
		}
	};
	private static final int PURE_SILVER = 6320;
	private static final int LUNARGENT = 6029;
	private static final int HELLFIRE_OIL = 6033;

	private static volatile boolean _noblessePath = true;
	private static volatile boolean _subclassWithoutQuests;
	private static volatile boolean _subclassesAllowed = true;
	private static volatile java.util.function.IntPredicate _siegeSoon = clanId -> false;

	/** @param soon clan id to whether its castle siege (attacking or defending) is on or starts soon: its members on a subclass play their main class for it */
	public static void setSiegeSoon(java.util.function.IntPredicate soon)
	{
		_siegeSoon = (soon == null) ? (clanId -> false) : soon;
	}

	/** @return whether something more valuable than levelling its subclass wants its main class now: its clan's siege (a raid takes it on its own, RaidDirector) */
	private static boolean mainWanted(ColdBot bot)
	{
		return (bot.getClanId() != 0) && _siegeSoon.test((int) bot.getClanId());
	}

	/**
	 * What the gear its subclass lacks costs: the C grade pieces (and D bridges) the gear milestone fills from the town's shops at the subclass's level
	 * ({@link LivingGear#fillGaps}), so a bot never takes or plays a subclass it would level weaponless.
	 * @param subClass the subclass
	 * @param level its level
	 * @param gear what it wears (LivingGear text), null or empty for nothing
	 * @return the adena, 0 without gear kept per slot, {@link Long#MAX_VALUE} when no shop in the town sells it a weapon
	 */
	static long subGearCost(ColdBot bot, int subClass, int level, String gear, Context context)
	{
		final GearShop shop = context.gear();
		final Town town = context.catalog().town(bot.getTown());
		if ((shop == null) || (town == null) || (bot.getGear() == null))
		{
			return 0L;
		}
		final Map<LivingGear.Slot, Integer> worn = ((gear == null) || gear.isEmpty()) ? new EnumMap<>(LivingGear.Slot.class) : LivingGear.decode(gear);
		final Map<LivingGear.Slot, Integer> filled = (worn == null) ? new EnumMap<>(LivingGear.Slot.class) : worn;
		long cost = 0L;
		for (LivingGear.Change change : LivingGear.fillGaps(filled, fitOf(shop, subClass, bot.getId(), level), level, Long.MAX_VALUE, offersIn(shop, town, bot.getId()), shop.items(), Set.of()))
		{
			cost += change.price();
		}
		return filled.containsKey(LivingGear.Slot.WEAPON) ? cost : Long.MAX_VALUE;
	}

	/**
	 * @return whether its subclass has a weapon to go back to (its own, or one it can buy now): the gear it bought for its subclass is kept with it, so
	 *         only a weapon lost meanwhile (a shadow weapon worn out) holds it on its main class
	 */
	private static boolean subArmed(ColdBot bot, ColdBot.ClassRecord sub, Context context)
	{
		final Map<LivingGear.Slot, Integer> worn = (sub.gear() == null) ? null : LivingGear.decode(sub.gear());
		return ((worn != null) && worn.containsKey(LivingGear.Slot.WEAPON)) || subGearAffordable(bot, sub.classId(), sub.level(), sub.gear(), context);
	}

	/** @return whether it can buy the gear its subclass lacks (see {@link #subGearCost}) */
	private static boolean subGearAffordable(ColdBot bot, int subClass, int level, String gear, Context context)
	{
		final long cost = subGearCost(bot, subClass, level, gear, context);
		return (cost == 0L) || ((cost != Long.MAX_VALUE) && (cost <= upgradeBudget(bot, bot.getAdena(), context)));
	}

	/**
	 * @return whether a bot on its subclass may be taken to a raid on its main class instead (RaidDirector): not a noble (it plays its main class
	 *         anyway), not live, and with no piece being made for it (it fetches that first)
	 */
	public static boolean mayRaidOnMain(ColdBot bot, Context context)
	{
		return bot.isOnSub() && !bot.isNoble() && !bot.isHotLock() && noGearOrder(bot, context);
	}

	/**
	 * A bot on its subclass was taken to a raid on its main class (RaidDirector switched its row): the switch's bookkeeping. It goes back to its subclass
	 * at its first town visit after the raid.<br>
	 * shortcut: it switches where it is, not at a village master (the raid gathers it in town); walk it to one when raids gather at a spot in town.
	 */
	public static void onMainForRaid(ColdBot bot, long now, Context context)
	{
		afterSwitch(bot, now, context);
	}

	/** @return whether the bot has no gear order a crafter took: a piece being made for one class is fetched before it plays the other (a mere wish is dropped at the switch) */
	private static boolean noGearOrder(ColdBot bot, Context context)
	{
		final GearOrders.Order order = (context.workshop() == null) ? null : context.workshop().gearOrder(bot.getId());
		return (order == null) || (order.state() == GearOrders.State.WISH);
	}

	/**
	 * Switches the bot's class (not while a crafter makes or holds a piece it ordered: it fetches that first), notes when, reads its gear tier from what the class wears (a row saved before the tier was kept per class), leaves its
	 * party (made for the other class's level) and forgets the other class's hunting rates.
	 */
	private static boolean switchClass(ColdBot bot, long now, Context context)
	{
		if (!noGearOrder(bot, context) || !bot.switchClass())
		{
			return false;
		}
		afterSwitch(bot, now, context);
		return true;
	}

	private static void afterSwitch(ColdBot bot, long now, Context context)
	{
		bot.setClassSince(now);
		if (context.workshop() != null)
		{
			context.workshop().gearClear(bot.getId()); // a wish for the other class's piece (an order a crafter took is never left behind: noGearOrder)
		}
		if ((context.gear() != null) && (bot.getGear() != null))
		{
			setGear(bot, gearOf(bot), context.gear());
		}
		bot.setParty(0L, 0L);
		bot.setKillRate(0.0);
		bot.setSoloKillRate(0.0);
		bot.setShotsPerKill(0.0);
		bot.setPotionRate(0.0);
	}

	/**
	 * @param on whether bots take a subclass and work toward noblesse (NoblessePath)
	 * @param withoutQuests whether the server lets a subclass be added without Q234 and Q235 (AltSubClassWithoutQuests)
	 */
	public static void setNoblessePath(boolean on, boolean withoutQuests)
	{
		setNoblessePath(on, withoutQuests, true);
	}

	/** @param subclassesAllowed whether the server allows a subclass at all (MaxSubclass above 0) */
	public static void setNoblessePath(boolean on, boolean withoutQuests, boolean subclassesAllowed)
	{
		_noblessePath = on;
		_subclassWithoutQuests = withoutQuests;
		_subclassesAllowed = subclassesAllowed;
	}

	/**
	 * @return whether the bot's way on its subclass is closed: the path is switched off, the server allows no subclass, or the next Possessor quest is not
	 *         walked (off in quests.ini) or waits on a raid boss it cannot be sent against; a bot then goes back to (or stays on) its main class
	 */
	private static boolean subPathClosed(ColdBot bot, Context context)
	{
		if (!_noblessePath || !_subclassesAllowed || (context.quests() == null))
		{
			return true;
		}
		final boolean raidsUnread = _raidBosses.on() && _raidBosses.levels().isEmpty(); // a start: the raid director has not read its bosses yet, so raids wait
		for (int[] step : POSSESSOR) // every quest still ahead, so a raid stop no party goes for closes the way before the bot spends on it
		{
			if (!bot.questDone(step[0]))
			{
				final ColdQuest.Plan plan = context.quests().plan(step[0]);
				if ((plan == null) || (!raidsUnread && !raidsReachable(plan, Math.max(step[1], bot.isOnSub() ? bot.getLevel() : bot.getSubLevel()))))
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * The noblesse path, as players walked it (a bot with nothing else under way, in town). On its main class from level 75:
	 * Fate's Whisper (Q234), the Pure Silver from Q373's urn, Mimir's Elixir (Q235) (all three skipped when the server adds
	 * subclasses without quests), then Q373's Lunargent and Hellfire Oil for later; then it takes a subclass (Subclasses.pick)
	 * and plays it. On the subclass, each Possessor quest once the subclass reaches its level (Q241 at 50, Q242 at 60, Q246 at
	 * 65, Q247 at 75); the last makes it a noble. A noble goes back to its main class and stays there.
	 * @return whether it did something (took a quest or switched class): no side quest is drawn then
	 */
	public static boolean noblessePath(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		return noblessePath(bot, now, context, events, true);
	}

	/**
	 * @param inTown whether it is in town (its class changes there only, at the village master: never in the middle of a trip to a zone of its other level)
	 */
	public static boolean noblessePath(ColdBot bot, long now, Context context, List<DecisionLog.Event> events, boolean inTown)
	{
		if (bot.isHotLock())
		{
			return false; // a live bot changes class only cold, so its character never disagrees with its row
		}
		if (bot.isOnSub() && !bot.isNoble() && subPathClosed(bot, context))
		{
			// The way to noblesse is closed (switched off, a quest taken out, a boss no party goes for): back to its main class, so it is not left on its
			// subclass (and cold) for good.
			if (inTown && switchClass(bot, now, context))
			{
				events.add(new DecisionLog.Event(null, "Goes back to its main class " + ClassPath.name(bot.getClassId()) + ": the way to noblesse on its subclass is closed"));
				return true;
			}
			return false;
		}
		if (bot.isNoble())
		{
			if (inTown && bot.isOnSub() && switchClass(bot, now, context))
			{
				events.add(new DecisionLog.Event(null, "Goes back to its main class " + ClassPath.name(bot.getClassId()) + " now that it is a noble"));
				return true;
			}
			return false;
		}
		if (!_noblessePath)
		{
			return false;
		}
		if (bot.getSubClass() == 0)
		{
			if (!_subclassesAllowed || (bot.getLevel() < Subclasses.MAIN_LEVEL) || (Subclasses.second(bot.getClassId()) < 0) || isCrafter(bot.getClassId()) || subPathClosed(bot, context))
			{
				return false; // (no quests toward a subclass the server does not allow, nor one whose way is closed; a crafter stays a crafter)
			}
			if (!_subclassWithoutQuests)
			{
				if (!bot.questDone(Q_FATE))
				{
					return startPathQuest(bot, Q_FATE, context, events);
				}
				if (!bot.questDone(Q_MIMIR))
				{
					return startPathQuest(bot, held(bot, PURE_SILVER, 1) ? Q_MIMIR : Q_PURE_SILVER, context, events);
				}
			}
			if (!(held(bot, LUNARGENT, 5) && held(bot, HELLFIRE_OIL, 1)) && !bot.questDone(POSSESSOR[0][0]))
			{
				return startPathQuest(bot, Q_REAGENTS, context, events); // on the main class, where the reagent grounds suit it
			}
			if (!inTown || subPathClosed(bot, context))
			{
				return false;
			}
			final int sub = Subclasses.pick(bot.getClassId(), bot.getRace(), LivingSupplies.isMystic(bot.getClassId()), Subclasses.healer(ClassPath.gearClass(bot.getClassId(), bot.getId())), bot.getId());
			if ((sub <= 0) || !subGearAffordable(bot, sub, Subclasses.startLevel(), null, context))
			{
				return false; // it farms on its main class until it can buy its subclass's C grade gear: it never levels a class weaponless
			}
			if (!bot.addSubClass(sub))
			{
				return false;
			}
			bot.setClassSince(now);
			events.add(new DecisionLog.Event(null, "Takes the subclass " + ClassPath.name(sub) + " at the village master and plays it from level " + Subclasses.startLevel()));
			return true;
		}
		if (!bot.isOnSub())
		{
			// Back on its main class (for a raid, a siege, or after a restart): it levels its subclass again once nothing more valuable wants its main class.
			final ColdBot.ClassRecord other = bot.otherClass();
			if (inTown && !mainWanted(bot) && !subPathClosed(bot, context) && (other != null) && subArmed(bot, other, context) && switchClass(bot, now, context))
			{
				events.add(new DecisionLog.Event(null, "Switches to its subclass " + ClassPath.name(bot.getClassId()) + " to level it toward noblesse: nothing needs its main class now"));
				return true;
			}
			return false;
		}
		if (mainWanted(bot))
		{
			// Its clan's siege needs it on its main class: no new Possessor quest, it switches at its next town visit and comes back after.
			if (inTown && switchClass(bot, now, context))
			{
				events.add(new DecisionLog.Event(null, "Switches to its main class " + ClassPath.name(bot.getClassId()) + " for its clan's siege, then back to its subclass"));
				return true;
			}
			return false;
		}
		for (int[] step : POSSESSOR)
		{
			if (bot.questDone(step[0]))
			{
				continue;
			}
			if (bot.getLevel() < step[1])
			{
				return false; // it levels its subclass first
			}
			if ((step[0] == POSSESSOR[0][0]) && !(held(bot, LUNARGENT, 5) && held(bot, HELLFIRE_OIL, 1)))
			{
				return startPathQuest(bot, Q_REAGENTS, context, events);
			}
			return startPathQuest(bot, step[0], context, events);
		}
		return false;
	}

	private static final int STAR_OF_DESTINY = 5011;

	/** @return the items the noblesse path keeps for a quest still ahead (item id to how many) */
	private static Map<Integer, Long> pathItems(ColdBot bot)
	{
		if (!_noblessePath || bot.isNoble())
		{
			return Map.of();
		}
		final Map<Integer, Long> items = new HashMap<>();
		if (!bot.questDone(Q_MIMIR))
		{
			items.put(PURE_SILVER, 1L);
			items.put(STAR_OF_DESTINY, 1L);
		}
		if (!bot.questDone(POSSESSOR[0][0]))
		{
			items.put(LUNARGENT, 5L);
			items.put(HELLFIRE_OIL, 1L);
		}
		return items;
	}

	/** @return whether the bot holds that many of an item */
	private static boolean held(ColdBot bot, int itemId, long count)
	{
		return bot.getItems().held().getOrDefault(itemId, 0L) >= count;
	}

	/** Starts a quest of the noblesse path when it is walked, the bot can pay for it and reach its raids. @return whether it did */
	private static boolean startPathQuest(ColdBot bot, int quest, Context context, List<DecisionLog.Event> events)
	{
		final ColdQuest.Plan plan = context.quests().plan(quest);
		final long sink = ((quest == Q_FATE) && _fateWeaponSink) ? FATE_WEAPON_PRICE : 0L; // Q234WeaponSink: the weapon's price at the last stop
		if ((plan == null) || ((context.quests().totalCost(quest) + sink) > bot.getAdena()) || !raidsReachable(plan, bot.getLevel()))
		{
			return false; // it hunts and comes back to it
		}
		final ColdQuest.State state = new ColdQuest.State(List.of(quest), 0, new HashMap<>());
		bot.setSideRun(state.encode());
		events.add(new DecisionLog.Event(null, "Takes the quest " + ColdQuest.name(context.quests(), state) + " on its way to noblesse"));
		return true;
	}

	/** A side gate the cold step cannot read itself (a clan's level, its leader): the manager answers it from the game. */
	@FunctionalInterface
	public interface QuestGates
	{
		boolean meets(ColdBot bot, String gate);
	}

	private static volatile QuestGates _questGates = (bot, gate) -> false;

	/** Q234 Fate's Whisper: its last stop takes one B-grade weapon of this list (the script's WEAPONS, its first choice first). */
	public static final List<Integer> FATE_WEAPONS = List.of(79, 97, 171, 175, 210, 234, 268, 287, 2626, 7883, 7889, 7893, 7901);
	/** What Q234's weapon costs with Q234WeaponSink on: the Sword of Damascus's reference price, paid at the stop (no weapon is made). */
	static final long FATE_WEAPON_PRICE = 13_100_000L;
	private static volatile boolean _fateWeaponSink;
	/** The grade of Q234's weapons (B). */
	private static final int FATE_WEAPON_GRADE = 3;

	/** @param sink Q234WeaponSink: true pays the weapon's price at Q234's last stop instead of handing over a weapon the bot owns */
	public static void setFateWeaponSink(boolean sink)
	{
		_fateWeaponSink = sink;
	}

	/** @return whether this is Q234's last stop, the one that takes the B-grade weapon */
	static boolean fateWeaponStep(ColdQuest.State state, ColdQuest.Task step)
	{
		return (state != null) && !state.quests().isEmpty() && (state.quests().get(0) == 234) && (step != null) && step.takes().containsKey(FATE_WEAPONS.get(0));
	}

	/** @return a weapon of Q234's list in its bag or warehouse, 0 for none */
	public static int heldFateWeapon(ColdBot bot)
	{
		final Map<Integer, Long> held = bot.getItems().held();
		for (int weapon : FATE_WEAPONS)
		{
			if (held.getOrDefault(weapon, 0L) > 0L)
			{
				return weapon;
			}
		}
		return 0;
	}

	/** @return whether the bot stands at Q234's last stop without a weapon of the list (it orders one from a crafter) */
	private static boolean needsFateWeapon(ColdBot bot, Context context)
	{
		final ColdQuest.State state = (context.quests() == null) ? null : questState(bot, context);
		return !_fateWeaponSink && (state != null) && !state.finished() && fateWeaponStep(state, ColdQuest.current(context.quests(), state)) && (heldFateWeapon(bot) == 0);
	}

	/**
	 * Before it walks to Q234's last stop without a weapon: one bought second-hand from this town's trader when there is one.
	 * @return whether it still has none (it does not go to Reorin then)
	 */
	private static boolean waitsForFateWeapon(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		if (!needsFateWeapon(bot, context))
		{
			return false;
		}
		final int bought = ((context.storage() == null) || (town == null)) ? 0 : context.storage().buyFromTrader(bot, town.name(), FATE_WEAPONS);
		if (bought != 0)
		{
			events.add(new DecisionLog.Event(null, "Bought item " + bought + " second-hand in " + town.name() + " for Fate's Whisper"));
			return false;
		}
		return true;
	}

	/** The clan reputation a clan quest's end gives (the script's range): Q508 for Palibati Queen Themis, Q509 for Daimon the White-Eyed, Q510 for 10 claws at 50 each. */
	private static final Map<Integer, int[]> QUEST_REPUTATION = Map.of(508, new int[] { 65, 100 }, 509, new int[] { 180, 215 }, 510, new int[] { 500, 500 });
	private static volatile java.util.function.ObjIntConsumer<ColdBot> _clanReputation = (bot, points) -> {};

	/** @return the clan reputation the end of this quest gives (the script's range, rolled), 0 for a quest that gives none */
	public static int questReputation(int quest, Random random)
	{
		final int[] range = QUEST_REPUTATION.get(quest);
		return (range == null) ? 0 : (range[0] + random.nextInt((range[1] - range[0]) + 1));
	}

	/** @param reputation how the game adds clan reputation to a bot's clan (LivingClans.addQuestReputation), or null for none */
	public static void setClanReputation(java.util.function.ObjIntConsumer<ColdBot> reputation)
	{
		_clanReputation = (reputation == null) ? ((bot, points) -> {}) : reputation;
	}

	/** @param gates how the game answers the gates the cold step cannot read (null: none is met) */
	public static void setQuestGates(QuestGates gates)
	{
		_questGates = (gates == null) ? ((bot, gate) -> false) : gates;
	}

	/**
	 * @return whether a bot meets one side gate of a quest: {@code item:ID} or {@code item:IDxN} when it holds that many,
	 *         {@code pet_level>=N} from its pet, {@code hatchling_level>=N} only when that pet is a hatchling, anything else as the game says ({@link #setQuestGates}); a PK count, an
	 *         academy pair or a Seven Signs side is never met by a bot here
	 */
	public static boolean questGate(ColdBot bot, String gate)
	{
		try
		{
			if (gate.startsWith("item:"))
			{
				final String spec = gate.substring(5);
				final int x = spec.indexOf('x');
				final int itemId = Integer.parseInt((x < 0) ? spec : spec.substring(0, x));
				final long count = (x < 0) ? 1L : Long.parseLong(spec.substring(x + 1));
				return bot.getItems().held().getOrDefault(itemId, 0L) >= count;
			}
			if (gate.startsWith("subclass>="))
			{
				return bot.isOnSub() && (bot.getLevel() >= Integer.parseInt(gate.substring(10))); // the script reads the active subclass
			}
			if (gate.equals("noble"))
			{
				return bot.isNoble();
			}
			if (gate.equals("path"))
			{
				return false; // a path quest is started by its path, never drawn
			}
			if (gate.startsWith("hatchling_level>="))
			{
				final String pet = bot.getPet();
				final int colon = (pet == null) ? -1 : pet.indexOf(':');
				return petIsHatchling(bot.getId()) && (colon > 0) && (Integer.parseInt(pet.substring(0, colon)) >= Integer.parseInt(gate.substring(17)));
			}
			if (gate.startsWith("pet_level>="))
			{
				final String pet = bot.getPet();
				final int colon = (pet == null) ? -1 : pet.indexOf(':');
				return (colon > 0) && (Integer.parseInt(pet.substring(0, colon)) >= Integer.parseInt(gate.substring(11)));
			}
		}
		catch (NumberFormatException e)
		{
			return false; // a gate that does not read is not met
		}
		return _questGates.meets(bot, gate);
	}

	/** The chance a free bot takes a side quest at a town visit (module.ini SideQuestChance, a percent). */
	private static volatile double _sideQuestChance = 0.10;

	/** @param percent the chance in 100 that a bot with no quest takes a side quest when it comes to town */
	public static void setSideQuestChance(double percent)
	{
		_sideQuestChance = Math.max(0, Math.min(100, percent)) / 100.0;
	}

	/** How long a bot hunts on one walked quest step that does not move before it stops walking that quest (FPC-434); 0 never. */
	private static volatile long _questStallMs = 3L * 60 * 60 * 1000;

	/** @param minutes hunting minutes on a step that does not move before the quest finishes on the timer instead (0: never) */
	public static void setQuestStallMinutes(long minutes)
	{
		_questStallMs = Math.max(0L, minutes) * 60_000L;
	}

	/**
	 * Side quests: a bot with no class change, pet quest or side quest under way takes, at {@link #_sideQuestChance} a town visit, one of the side quests it may
	 * start (ColdQuest.Side: its level window, race, class, fighter or mystic, the quests it needs done, a one-time quest not done yet) and can pay for (the adena
	 * its visits cost), picked at random. A repeatable quest may be drawn again on a later visit, as a player repeats it, while the bot is in its level window.
	 * A side quest no longer walked (set False in quests.ini, gone from the tables) is dropped, and so is one waiting on a raid boss the bot can no longer be
	 * sent against (raidReachable), one waiting while raids are off, and one whose boss no raid party has killed within the director's give-up bound
	 * (RaidBosses.giveUpMs). Before the director has read its bosses (just after a start) a raid stop waits.
	 * The pick is weighed: each quest it may take by its reward an hour against what hunting earns it an hour (sideWorthRatio), drawn with that weight, and
	 * taken when that ratio times the bot's quester trait (questerTrait: 0.5 to 2, fixed per bot) is at least 1; SideQuestChance stays the overall scale.
	 */
	private static void progressSideQuest(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		progressSideQuest(bot, now, context, events, false);
	}

	/** @param inTown whether it is in town (the noblesse path changes its class only there) */
	public static void progressSideQuest(ColdBot bot, long now, Context context, List<DecisionLog.Event> events, boolean inTown)
	{
		if (inTown && !bot.isHotLock() && bot.isOnSub() && !bot.isNoble() && (bot.getQuest() == null) && subPathClosed(bot, context))
		{
			// The way to noblesse closed: back to its main class at once, whatever side quest or pet quest it has under way on the subclass.
			if (bot.getSideRun() != null)
			{
				bot.setSideRun(null);
				events.add(new DecisionLog.Event(null, "Drops the quest it walked on its subclass"));
			}
			noblessePath(bot, now, context, events, true);
			return;
		}
		if ((context.quests() == null) || (bot.getQuest() != null) || petInProgress(bot))
		{
			return;
		}
		if (bot.getSideRun() != null)
		{
			final ColdQuest.State run = ColdQuest.State.decode(bot.getSideRun());
			final ColdQuest.Task task = (run == null) ? null : ColdQuest.current(context.quests(), run);
			if (task == null)
			{
				bot.setSideRun(null);
				events.add(new DecisionLog.Event(null, "Drops a quest that is no longer walked"));
			}
			else if (task.raid())
			{
				waitOnRaid(bot, run, task, now, context, events);
			}
			return;
		}
		if (noblessePath(bot, now, context, events, inTown))
		{
			return;
		}
		if (context.random().nextDouble() >= _sideQuestChance)
		{
			return;
		}
		final boolean mystic = LivingSupplies.isMystic(bot.getClassId());
		// Q234 and Q235 are walked by the noblesse path only (it starts them in order, and not at all with the path off or no subclasses).
		// A real player's character on autopilot (negative row id) never takes Q234: its last stop spends the player's own weapon or adena, the player's call.
		final List<Integer> open = new ArrayList<>();
		final List<Double> weights = new ArrayList<>();
		double total = 0.0;
		for (Map.Entry<Integer, ColdQuest.Side> side : context.quests().sides().entrySet())
		{
			if ((side.getKey() != Q_FATE) && (side.getKey() != Q_MIMIR) && side.getValue().allows(bot.getLevel(), bot.getRace(), mystic, bot.getClassId(), bot::questDone, side.getKey(), gate -> questGate(bot, gate)) && (context.quests().totalCost(side.getKey()) <= bot.getAdena()) && raidsReachable(context.quests().plan(side.getKey()), bot.getLevel()))
			{
				final double ratio = sideWorthRatio(bot, side.getKey(), context);
				final double weight = Double.isNaN(ratio) ? 1.0 : ratio; // no figures yet (a fresh bot): every quest weighs the same
				if (weight > 0.0)
				{
					open.add(side.getKey());
					weights.add(weight);
					total += weight;
				}
			}
		}
		if (open.isEmpty())
		{
			return;
		}
		double pick = context.random().nextDouble() * total;
		int chosen = 0;
		while ((chosen < (open.size() - 1)) && ((pick -= weights.get(chosen)) >= 0.0))
		{
			chosen++;
		}
		final ColdQuest.State state = new ColdQuest.State(List.of(open.get(chosen)), 0, new HashMap<>());
		if ((weights.get(chosen) * questerTrait(bot.getId())) < 1.0)
		{
			return; // passes on it; not logged, as it would be at every town visit
		}
		bot.setSideRun(state.encode());
		events.add(new DecisionLog.Event(null, "Takes the quest " + ColdQuest.name(context.quests(), state) + " for its reward"));
	}

	/** The lowest and highest quester trait (questerTrait): how much less (or more) than hunting a side quest may pay a bot an hour and still be taken. */
	public static final double QUESTER_MIN = 0.5;
	public static final double QUESTER_MAX = 2.0;

	/**
	 * A bot's quester trait: fixed for its id (its id mixed into a number from 0 to 1, bits apart from the pet picks), spread evenly on a log scale from
	 * {@link #QUESTER_MIN} to {@link #QUESTER_MAX}, so half the bots take quests that pay less than hunting and half want more. Not saved: it comes back the same.
	 * shortcut: the range 0.5 to 2 is a design choice, not a number from the game; upgrade by tuning it against the live population.
	 */
	public static double questerTrait(long botId)
	{
		final double u = (((botId + 1) * 0xD1B54A32D192ED03L) >>> 11) * 0x1.0p-53;
		return QUESTER_MIN * Math.pow(QUESTER_MAX / QUESTER_MIN, u);
	}

	/**
	 * What a side quest pays this bot an hour against what hunting pays it: (its reward, the best of a choice, less what its visits cost, plus what its kills
	 * earn as hunting does) over (its hours x hunting's pay an hour). Hunting pays the bot's adena an hour (ColdBot.getIncomeRate) and, when the zone model
	 * prices experience, its experience weighed as the gear and potion planners weigh it ({@link #POTION_EXP_WEIGHT}); the reward's items are worth their sale
	 * price (saleWorth). Hours: the kills its hunts need at the bot's kill rate (each drop's need over its chance, its count and its monsters' share of the
	 * ground; the slowest drop of a hunt), plus one errand stop a visit.
	 * shortcut: the walks between its NPCs, a fishing stop's casts and the wait for a raid party are not timed (a visit is one errand stop, a raid stop
	 * nothing), and the quest's kills earn what the bot's own zone does; upgrade by pricing the routes.
	 * @return the ratio (1: as good as hunting), 0 for a quest whose hunt has none of its monsters on its ground, NaN when the bot has no figures yet
	 */
	public static double sideWorthRatio(ColdBot bot, int quest, Context context)
	{
		final ColdQuest.Plan plan = context.quests().plan(quest);
		if ((plan == null) || (bot.getIncomeRate() <= 0.0) || (bot.getKillRate() <= 0.0))
		{
			return Double.NaN;
		}
		final double perExp = adenaPerExp(bot, context);
		final double hunt = bot.getIncomeRate() * (Double.isNaN(perExp) ? 1.0 : (1.0 + POTION_EXP_WEIGHT));
		final ColdQuest.Task last = plan.tasks().get(plan.tasks().size() - 1);
		final double reward = rewardWorth(bot, context).applyAsDouble(ColdQuest.best(last, rewardWorth(bot, context)));
		if (Double.isNaN(reward))
		{
			return Double.NaN;
		}
		double kills = 0.0;
		int visits = 0;
		for (ColdQuest.Task task : plan.tasks())
		{
			if (task.hunt())
			{
				kills += huntKills(task);
			}
			else if (!task.raid())
			{
				visits++;
			}
		}
		if (Double.isInfinite(kills))
		{
			return 0.0;
		}
		final double killHours = kills / (bot.getKillRate() * 60.0);
		final double hours = killHours + ((visits * context.travel().errandStopMs()) / 3_600_000.0);
		return (hours <= 0.0) ? Double.NaN : ((reward - context.quests().totalCost(quest)) + (hunt * killHours)) / (hunt * hours);
	}

	/**
	 * The kills a quest hunt takes on average, as the runner plays it (ColdQuest.kills): every kill is one monster of the ground, drawn by its share, and
	 * rolls every drop of the task at once, so the drops fill side by side and the task ends when the last one is full. That is the expected maximum of
	 * their finishing kills (sum over k of 1 - P(every drop full after k kills)), worked out exactly from each drop's chain of steps: a drop needing n
	 * rolls (its need over its count) moves on a step with its chance per kill (its chance x its monsters' share); a pool (Q403) of n pieces moves on from
	 * j held with share x (n - j) / n. Drops are taken as independent (one kill gives several at most as often as their chances say).
	 * @return the kills, infinite when one drop has no monster on the ground
	 */
	public static double huntKills(ColdQuest.Task task)
	{
		return HUNT_KILLS.computeIfAbsent(task, ColdLife::playHuntKills); // the tasks never change once loaded
	}

	private static final Map<ColdQuest.Task, Double> HUNT_KILLS = new java.util.concurrent.ConcurrentHashMap<>();

	private static double playHuntKills(ColdQuest.Task task)
	{
		final Map<Integer, Integer> counts = (task.ground() == null) ? Map.of() : task.ground().counts();
		final double all = counts.values().stream().mapToInt(Integer::intValue).sum();
		final Map<Integer, Double> perKill = new HashMap<>();
		final Map<Integer, Integer> steps = new HashMap<>();
		final Map<Integer, Integer> pools = new HashMap<>();
		for (ColdQuest.Hunt hunt : task.hunts())
		{
			final double share = (all <= 0.0) ? 0.0 : (hunt.monsters().stream().mapToInt(m -> counts.getOrDefault(m, 0)).sum() / all);
			perKill.merge(hunt.item(), share * (hunt.pool().isEmpty() ? hunt.chance() : 1.0), Double::sum);
			steps.merge(hunt.item(), hunt.pool().isEmpty() ? (int) Math.ceil((double) hunt.need() / Math.max(1, hunt.perDrop())) : hunt.pool().size(), Math::max);
			if (!hunt.pool().isEmpty())
			{
				pools.put(hunt.item(), hunt.pool().size());
			}
		}
		final List<double[]> chains = new ArrayList<>(); // per drop: the chance of each step, then the walk is played kill by kill
		for (Map.Entry<Integer, Integer> drop : steps.entrySet())
		{
			final double rate = Math.min(1.0, perKill.get(drop.getKey()));
			if (rate <= 0.0)
			{
				return Double.POSITIVE_INFINITY;
			}
			final int n = Math.max(1, drop.getValue());
			final double[] step = new double[n];
			for (int j = 0; j < n; j++)
			{
				step[j] = pools.containsKey(drop.getKey()) ? ((rate * (n - j)) / n) : rate;
			}
			chains.add(step);
		}
		final List<double[]> where = new ArrayList<>(); // per drop: the chance it stands at each step (the last cell: full)
		for (double[] step : chains)
		{
			final double[] at = new double[step.length + 1];
			at[0] = 1.0;
			where.add(at);
		}
		double kills = 0.0;
		for (int k = 0; k < HUNT_KILLS_MAX; k++)
		{
			double allFull = 1.0;
			for (double[] at : where)
			{
				allFull *= at[at.length - 1];
			}
			if ((1.0 - allFull) < 1e-9)
			{
				return kills;
			}
			kills += 1.0 - allFull;
			for (int d = 0; d < chains.size(); d++)
			{
				final double[] step = chains.get(d);
				final double[] at = where.get(d);
				for (int j = step.length - 1; j >= 0; j--)
				{
					final double move = at[j] * step[j];
					at[j] -= move;
					at[j + 1] += move;
				}
			}
		}
		return kills; // shortcut: cut at HUNT_KILLS_MAX kills (a drop rarer than that is priced as that many), upgrade with a closed form if such hunts matter
	}

	/** The most kills huntKills plays out. */
	private static final int HUNT_KILLS_MAX = 200_000;

	/** @return what one experience point is worth to the bot in adena where it hunts (as gearValue weighs it), NaN when the zone model cannot say */
	public static double adenaPerExp(ColdBot bot, Context context)
	{
		final ZoneCombat combat = context.combat();
		if ((combat == null) || !combat.enabled() || (bot.getZone() == null) || !combat.knows(bot.getZone()) || (bot.getKillRate() <= 0.0) || (bot.getIncomeRate() <= 0.0))
		{
			return Double.NaN;
		}
		final double expPerKill = combat.expPerKill(bot.getZone()) * ZoneCombat.expShare(bot.getLevel(), combat.mobLevel(bot.getZone())) * combat.expRate(); // the experience a kill gives at the server's XP rate and level gap, the same units as a reward after RateQuestRewardXP
		return (expPerKill <= 0.0) ? Double.NaN : (((bot.getIncomeRate() / (bot.getKillRate() * 60.0)) * POTION_EXP_WEIGHT) / expPerKill);
	}

	/** @return what an item sells for: the town trader's price or the vendor's, whichever is more (adena 1 each), 0 when unknown */
	static long saleWorth(int itemId, Context context)
	{
		if (itemId == 57)
		{
			return 1L;
		}
		final Storage storage = context.storage();
		return (storage != null) ? Math.max(storage.traderPrice(itemId), storage.catalog().vendorPrice(itemId)) : ((context.priceBook() == null) ? 0L : context.priceBook().vendorPrice(itemId));
	}

	/**
	 * What a quest reward is worth to the bot in adena: its items at their sale price (saleWorth) and its experience at adenaPerExp.
	 * shortcut: a reward's SP is not valued and gear is valued at its sale price, not by whether the bot's class wears it; upgrade by valuing the piece with
	 * gearValue when it fits.
	 * @return the valuation (NaN for a reward with experience when the zone model cannot price it)
	 */
	static java.util.function.ToDoubleFunction<ColdQuest.Reward> rewardWorth(ColdBot bot, Context context)
	{
		final double perExp = adenaPerExp(bot, context);
		return reward ->
		{
			double worth = (reward.exp() <= 0L) ? 0.0 : (ColdQuest.rewardExp(reward.exp()) * perExp);
			for (Map.Entry<Integer, Integer> item : reward.items().entrySet())
			{
				worth += (double) saleWorth(item.getKey(), context) * ColdQuest.rewardItem(item.getKey(), Math.max(0, item.getValue())); // at the server's quest reward rates
			}
			return worth;
		};
	}

	/**
	 * The raid bosses the raid director sends parties against, published as one record (a reader never sees one field new and another old).
	 * @param levels boss id to level; empty while the director has not read its bosses yet (a raid stop then waits)
	 * @param giveUpMs boss id to how long a bot waits at a raid stop for it before it drops the quest (RaidDirector.giveUpMs)
	 * @param above how many levels over a boss a bot may still join its party (RaidLevelsAbove)
	 * @param on false while raids are off (RaidParties False, or no zone model): a raid stop is dropped
	 */
	public record RaidBosses(Map<Integer, Integer> levels, Map<Integer, Long> giveUpMs, int above, boolean on)
	{
	}

	private static volatile RaidBosses _raidBosses = new RaidBosses(Map.of(), Map.of(), 0, true);

	/**
	 * @param levels the bosses the raid director fights (id to level)
	 * @param giveUpMs how long a bot waits on each before it drops its quest
	 * @param above how many levels over a boss a bot may still join its party (RaidLevelsAbove)
	 */
	public static void setRaidBosses(Map<Integer, Integer> levels, Map<Integer, Long> giveUpMs, int above)
	{
		_raidBosses = new RaidBosses(Map.copyOf(levels), Map.copyOf(giveUpMs), above, true);
	}

	/** Raids are on but the director has not read its bosses yet (a start or a reload): raid stops wait. */
	public static void raidBossesLoading()
	{
		_raidBosses = new RaidBosses(Map.of(), Map.of(), 0, true);
		_sepulcherLongestHunt = 0.0; // a new or restarted director publishes it again at its first check
	}

	/** Raids are off: no side quest with a raid stop is taken, and a bot waiting at one drops it. */
	public static void raidsOff()
	{
		_raidBosses = new RaidBosses(Map.of(), Map.of(), 0, false);
		_sepulcherLongestHunt = 0.0;
	}

	/** @return whether a raid party may still take a bot of this level to the boss: the director fights it and the bot has not outgrown its level window */
	static boolean raidReachable(int boss, int level)
	{
		if (STRIKE_ONLY.contains(boss))
		{
			return true;
		}
		final RaidBosses raids = _raidBosses;
		final Integer bossLevel = raids.levels().get(boss);
		return raids.on() && (bossLevel != null) && (level <= (bossLevel + raids.above()));
	}

	/** Baium, whose quest stop (Q234) needs one strike with the Pipette Knife, not a kill. */
	private static final int BAIUM = 29020;
	/** Grand bosses a quest only needs to strike, never to kill: the stop is done without a raid party (see {@link #waitOnRaid}). */
	private static final Set<Integer> STRIKE_ONLY = Set.of(BAIUM);

	/**
	 * A bot at a raid stop: waits while the director has not read its bosses; drops the quest when raids are off, when a boss is out of its reach
	 * (raidReachable), or when no raid party has killed the boss within the longest giveUpMs of the stop's bosses since it began to wait (that minute is kept
	 * in its bag under ColdQuest.RAID_WAIT_KEY, so a restart does not reset it).
	 */
	private static void waitOnRaid(ColdBot bot, ColdQuest.State run, ColdQuest.Task task, long now, Context context, List<DecisionLog.Event> events)
	{
		final RaidBosses raids = _raidBosses;
		final String name = ColdQuest.name(context.quests(), run);
		if (!task.raids().isEmpty() && task.raids().stream().allMatch(r -> STRIKE_ONLY.contains(r.monsters().iterator().next())))
		{
			// shortcut: a stop that only needs a strike on a grand boss (Q234's Pipette Knife on Baium) is taken as done when the bot gets to it:
			// no Blooded Fabric, no fight and no change to the world's boss. Upgrade with a grand boss director.
			final int boss = task.raids().get(0).monsters().iterator().next();
			events.add(new DecisionLog.Event(null, "Strikes " + ((boss == BAIUM) ? "Baium" : ("boss " + boss)) + " for the quest " + name + " while it sleeps"));
			raidKilled(bot, boss, context, events);
			return;
		}
		if (raids.on() && raids.levels().isEmpty())
		{
			return; // not loaded yet: wait
		}
		if (!raids.on() || !task.raids().stream().allMatch(r -> raidReachable(r.monsters().iterator().next(), bot.getLevel())))
		{
			bot.setSideRun(null);
			events.add(new DecisionLog.Event(null, "Drops the quest " + name + ": no raid party will take it to the boss it needs"));
			return;
		}
		if (task.raids().stream().anyMatch(r -> (Sepulchers.sepulcherOf(r.monsters().iterator().next()) > 0) && !run.bag().containsKey(r.item())) && (run.bag().getOrDefault(Sepulchers.ENTRANCE_PASS, 0) <= 0))
		{
			// A failed sepulcher run spent its pass: back to the latest earlier task that hunts passes (Q619's kills), as a player would go.
			final List<ColdQuest.Task> tasks = context.quests().plan(run.quests().get(0)).tasks();
			for (int back = run.task() - 1; back >= 0; back--)
			{
				if (tasks.get(back).hunts().stream().anyMatch(h -> h.item() == Sepulchers.ENTRANCE_PASS))
				{
					final Map<Integer, Integer> bag = new HashMap<>(run.bag());
					bag.remove(ColdQuest.RAID_WAIT_KEY);
					bot.setSideRun(new ColdQuest.State(run.quests(), back, bag).encode());
					events.add(new DecisionLog.Event(null, "Has no Entrance Pass left for the quest " + name + ": goes back to hunt for passes"));
					return;
				}
			}
		}
		final Integer since = run.bag().get(ColdQuest.RAID_WAIT_KEY);
		final int minute = (int) (now / 60_000L);
		if (since == null)
		{
			final Map<Integer, Integer> bag = new HashMap<>(run.bag());
			bag.put(ColdQuest.RAID_WAIT_KEY, minute);
			bot.setSideRun(new ColdQuest.State(run.quests(), run.task(), bag).encode());
			return;
		}
		long bound = task.raids().stream().mapToLong(r -> raids.giveUpMs().getOrDefault(r.monsters().iterator().next(), Long.MAX_VALUE)).max().orElse(Long.MAX_VALUE);
		if (task.raids().stream().anyMatch(r -> Sepulchers.sepulcherOf(r.monsters().iterator().next()) > 0))
		{
			final long extra = sepulcherWaitMs(bot, run, context);
			if (extra < 0L)
			{
				return; // its kill rate is not known yet (a restart): the bound is judged after its next hunting span
			}
			bound = ((Long.MAX_VALUE - bound) < extra) ? Long.MAX_VALUE : (bound + extra);
		}
		if (((minute - since) * 60_000L) > bound)
		{
			bot.setSideRun(null);
			final String span = (bound < 3_600_000L) ? (Math.round(bound / 60_000.0) + " minutes") : (Math.round(bound / 3_600_000.0) + " hours");
			events.add(new DecisionLog.Event(null, "Drops the quest " + name + ": no raid party killed the boss it needs in " + span));
		}
	}

	/** @return the quest items of the bot's side quest (empty without one) */
	public static Map<Integer, Integer> sideBag(ColdBot bot)
	{
		final ColdQuest.State state = ColdQuest.State.decode(bot.getSideRun());
		return (state == null) ? Map.of() : state.bag();
	}

	private static volatile double _sepulcherLongestHunt; // minutes of the longest pass hunt among the bots waiting at a sepulcher stop (RaidDirector, each check); 0 = none known

	/** @param minutes the longest pass hunt (need at its own kill rate) among the bots waiting at a sepulcher stop (0 = none known) */
	public static void setSepulcherLongestHunt(double minutes)
	{
		_sepulcherLongestHunt = minutes;
	}

	/**
	 * @return the minutes of the bot's pass hunt at its own kill rate when it waits at a sepulcher stop of its side quest (Q620), what RaidDirector publishes
	 *         the longest of; NaN when it does not wait at one or its rate is not known
	 */
	public static double sepulcherWaiterHunt(ColdBot bot, Context context)
	{
		final ColdQuest.State state = ((context.quests() == null) || (bot.getQuest() != null) || petInProgress(bot)) ? null : ColdQuest.State.decode(bot.getSideRun()); // as waitsOnRaid
		final ColdQuest.Task task = (state == null) ? null : ColdQuest.current(context.quests(), state);
		if ((task == null) || task.raids().stream().noneMatch(r -> (Sepulchers.sepulcherOf(r.monsters().iterator().next()) > 0) && !state.bag().containsKey(r.item())))
		{
			return Double.NaN;
		}
		final double minutes = passHuntMinutes(bot, state, context);
		return (minutes > 0.0) && Double.isFinite(minutes) ? minutes : Double.NaN;
	}

	/**
	 * The bot's pass hunt: the latest task before the run's stop that hunts Entrance Passes (huntKills: the need at the pass chance from the ground's monsters).
	 * @return its minutes at the bot's own kill rate; NaN when the plan hunts no passes or no monster of the ground drops them; -1 while the rate is unknown
	 */
	private static double passHuntMinutes(ColdBot bot, ColdQuest.State run, Context context)
	{
		final List<ColdQuest.Task> tasks = context.quests().plan(run.quests().get(0)).tasks();
		for (int back = run.task() - 1; back >= 0; back--)
		{
			if (tasks.get(back).hunts().stream().anyMatch(h -> h.item() == Sepulchers.ENTRANCE_PASS))
			{
				final double kills = huntKills(tasks.get(back));
				if (Double.isInfinite(kills))
				{
					return Double.NaN;
				}
				return (bot.getKillRate() <= 0.0) ? -1.0 : (kills / bot.getKillRate());
			}
		}
		return Double.NaN;
	}

	/**
	 * How much longer than the director's bound (its checks) a bot waits at a Q620 sepulcher stop: the run needs Sepulchers.PARTY_MEMBER_COUNT members at the
	 * stop and waits for all of them, each after the plan's pass hunt. That hunt is taken as the LONGEST known among the bots waiting at a sepulcher stop
	 * (each one's need at its own kill rate), or this bot's own when longer or alone, plus one hour: the halls open once an hour (Sepulchers.ENTRY_TIME,
	 * minute 55 to the end of the hour), so a member that arrives just after a window waits up to an hour for the next.
	 * @return the ms; 0 when the plan hunts no passes or no monster of the ground drops them (no quester can come); -1 while the bot's kill rate is unknown
	 */
	public static long sepulcherWaitMs(ColdBot bot, ColdQuest.State run, Context context)
	{
		final double own = passHuntMinutes(bot, run, context);
		if (Double.isNaN(own))
		{
			return 0L;
		}
		if (own < 0.0)
		{
			return -1L;
		}
		return Math.round(Math.max(own, _sepulcherLongestHunt) * 60_000.0) + 3_600_000L;
	}

	/**
	 * A member of a sepulcher run entered (Sepulchers.enter): its pass is spent and its Chapel Keys taken, win or lose. The run is progress on the quest:
	 * its give-up clock (ColdQuest.RAID_WAIT_KEY) starts again.
	 */
	public static void sepulcherEntered(ColdBot bot)
	{
		synchronized (bot)
		{
			final ColdQuest.State state = ColdQuest.State.decode(bot.getSideRun());
			if (state != null)
			{
				final Map<Integer, Integer> bag = new HashMap<>(Sepulchers.enter(state.bag()));
				bag.remove(ColdQuest.RAID_WAIT_KEY);
				bot.setSideRun(new ColdQuest.State(state.quests(), state.task(), bag).encode());
			}
		}
	}

	/** @return whether the bot's side quest is at a raid stop that still wants this boss (RaidDirector forms quest bosses' parties only for such bots) */
	public static boolean waitsOnRaid(ColdBot bot, int boss, Context context)
	{
		final ColdQuest.State state = ((context.quests() == null) || (bot.getQuest() != null) || petInProgress(bot)) ? null : ColdQuest.State.decode(bot.getSideRun());
		final ColdQuest.Task task = (state == null) ? null : ColdQuest.current(context.quests(), state);
		return (task != null) && task.raids().stream().anyMatch(r -> r.monsters().contains(boss) && !state.bag().containsKey(r.item()));
	}

	/**
	 * @return whether every raid stop of a plan can be done by a bot of this level: the director fights each boss and the bot has not outgrown one (it may still
	 *         be below one's window and grow into it). A quest whose boss the director leaves alone (a grand boss, a quest boss on RaidDirector.QUEST_BOSSES, a
	 *         boss only its script spawns) is never taken.
	 */
	static boolean raidsReachable(ColdQuest.Plan plan, int level)
	{
		return (plan == null) || plan.tasks().stream().flatMap(t -> t.raids().stream()).allMatch(r -> raidReachable(r.monsters().iterator().next(), level));
	}

	/**
	 * The bot's raid party killed a boss (RaidDirector.finish, on a win, for each member): a side quest waiting on that boss rolls its item and goes on, and
	 * pays its reward when that was its last stop.
	 * @param bot a member of the party
	 * @param boss the boss killed
	 * @param context the world
	 * @param events receives the decisions made
	 */
	public static void raidKilled(ColdBot bot, int boss, Context context, List<DecisionLog.Event> events)
	{
		final ColdQuest.State state = (context.quests() == null) ? null : ColdQuest.State.decode(bot.getSideRun());
		final ColdQuest.Task task = (state == null) ? null : ColdQuest.current(context.quests(), state);
		if ((task == null) || task.raids().stream().noneMatch(r -> r.monsters().contains(boss)))
		{
			return;
		}
		ColdQuest.Advance step = ColdQuest.raidKill(context.quests(), state, boss, context.random(), rewardWorth(bot, context));
		final boolean on = step.state().finished() || (step.state().task() != state.task());
		if (!on && step.state().bag().containsKey(ColdQuest.RAID_WAIT_KEY))
		{
			// progress at the same stop (one of several bosses down, e.g. a Q620 goblet): the give-up clock starts again
			final Map<Integer, Integer> bag = new HashMap<>(step.state().bag());
			bag.remove(ColdQuest.RAID_WAIT_KEY);
			step = new ColdQuest.Advance(new ColdQuest.State(step.state().quests(), step.state().task(), bag), step.exp(), step.sp(), step.done(), step.reward());
		}
		events.add(new DecisionLog.Event(null, on ? ("Has what the quest " + ColdQuest.name(context.quests(), state) + " asks of the raid") : ("The raid kill gave nothing for the quest " + ColdQuest.name(context.quests(), state) + " yet")));
		sideAdvanced(bot, state, step, context, events);
	}

	/** The share of bots that pursue a pet (module.ini PetQuestChance, a percent; 7% by default). */
	private static volatile double _petQuestChance = 0.07;
	/** The server's fish (FishData), for a quest's fishing stop; null until the manager sets it (a fishing stop then waits). */
	private static volatile ColdFishing.Table _fishTable;
	private static volatile long _lurePrice = 1L;
	/** The most lures a quest's fishing stop casts for its fish in one trip. */
	public static final int QUEST_FISH_MAX_CASTS = 1000;

	/**
	 * @param table the server's fish
	 * @param lurePrice the adena a lure costs (ColdFishing.LURE_ID)
	 */
	public static void setFishing(ColdFishing.Table table, long lurePrice)
	{
		_fishTable = table;
		_lurePrice = Math.max(1L, lurePrice);
	}

	/**
	 * A quest's fishing stop (the Saga fish of Q70-Q74), played cast by cast with ColdFishing until the fish is caught.
	 * shortcut: the bot fishes at the Fishing Expertise of the fish's level (24 for the Saga fish), as a player who stopped learning it there or drank the
	 * matching Fisherman's Potion does; a bot that learned more is not held back; upgrade by modelling the potion.
	 * @param lures the most casts it can pay for
	 * @return the trip (its catch holds the fish, or is empty when that many casts (at most QUEST_FISH_MAX_CASTS) were cast without it), or null when the fish
	 *         table is not set or no fish of the server is that item
	 */
	public static ColdFishing.Trip fishFor(int item, int lures, Random random)
	{
		final ColdFishing.Table table = _fishTable;
		if (table == null)
		{
			return null;
		}
		int level = 0;
		for (int l = 1; (l <= 27) && (level == 0); l++)
		{
			for (int g = 0; g <= 3; g++)
			{
				final List<ColdFishing.Fish> fish = table.fish(l, g);
				if ((fish != null) && fish.stream().anyMatch(f -> f.itemId() == item))
				{
					level = l;
				}
			}
		}
		if (level == 0)
		{
			return null;
		}
		long ms = 0L;
		int casts = 0;
		while (casts < Math.min(lures, QUEST_FISH_MAX_CASTS))
		{
			final ColdFishing.Trip cast = ColdFishing.trip((3 * level) - 2, Long.MAX_VALUE, 1, table, random); // the bot level whose expertise is the fish's level
			if (cast.casts() == 0)
			{
				break;
			}
			casts++;
			ms += cast.ms();
			if (cast.caught().containsKey(item))
			{
				return new ColdFishing.Trip(Map.of(item, 1L), casts, ms);
			}
		}
		return new ColdFishing.Trip(Map.of(), casts, ms);
	}

	/** @param percent the share of bots, in percent, that pursue a pet (module.ini PetQuestChance) */
	public static void setPetQuestChance(double percent)
	{
		_petQuestChance = Math.max(0, Math.min(100, percent)) / 100.0;
	}

	/**
	 * @return whether a bot pursues a pet at all: its id mixed into a number from 0 to 1 (bits apart from the wolf-or-hatchling pick), under PetQuestChance.
	 *         Summoners never do (they keep to their servitors, as the hot side does).
	 */
	public static boolean wantsPet(long botId, int classId)
	{
		return !LivingSupplies.isSummoner(classId) && (((((botId + 1) * 0xBF58476D1CE4E5B9L) >>> 11) * 0x1.0p-53) < _petQuestChance);
	}

	/** @return whether a bot picks a hatchling (else a wolf): the top bit of its id mixed by the golden ratio, so neighbouring ids pick apart */
	public static boolean petIsHatchling(long botId)
	{
		return ((botId * 0x9E3779B97F4A7C15L) >>> 63) == 1L;
	}

	/** The petRun of a bot that has its pet. */
	public static final String PET_DONE = "done";
	/** The items that call a pet (SummonItems): the Wolf Collar from Q419, the three Dragonflutes from Q420, and the baby pets' Panpipe, Chime and Ocarina. */
	public static final List<Integer> PET_ITEMS = List.of(2375, 3500, 3501, 3502, 6648, 6649, 6650);
	/** The Dragon Bugles of Wind, Star and Twilight (Q421 turns a Dragonflute into the bugle of its id + 922): a bot's strider, kept in its bag. */
	public static final List<Integer> STRIDER_ITEMS = List.of(4422, 4423, 4424);
	/** Every item a bot keeps for its pet: PET_ITEMS and STRIDER_ITEMS. A strider is no fighting pet in the cold model, so only PET_ITEMS call a pet to a fight. */
	public static final List<Integer> PET_KEPT = java.util.stream.Stream.concat(PET_ITEMS.stream(), STRIDER_ITEMS.stream()).toList();
	/** Pet foods a bot keeps for its pet: Food For Wolves, Food For Hatchling, the baby pets' Baby Spice and Food for Strider (the pet XMLs' food). */
	public static final List<Integer> PET_FOODS = List.of(2515, 4038, 7582, BotMounts.FOOD);
	/** The baby pet quests of pet_quests.tsv (Q42 Help the Uncle, Q43 Help the Sister, Q44 Help the Son, each cut to its pet manager's exchange) and the item each ends with. */
	private static final Map<Integer, Integer> BABY_QUESTS = Map.of(4201, 6648, 4301, 6649, 4401, 6650);
	/** The share of the fighters that want a pet who take a baby pet instead of a wolf or hatchling (module.ini BabyPetShare, a percent; 25% by default). */
	private static volatile double _babyPetShare = 0.25;

	/** @param percent the share, in percent, of the pet-wanting fighters that take a baby pet (module.ini BabyPetShare) */
	public static void setBabyPetShare(double percent)
	{
		_babyPetShare = Math.max(0, Math.min(100, percent)) / 100.0;
	}

	/**
	 * @return the baby pet quest this bot takes in place of a wolf or hatchling (4201 Buffalo, 4301 Cougar, 4401 Kookaburra), or 0. Only fighters take one:
	 *         a mystic has its own heals and a summoner its servitors, and the baby pet is a heal for a class that has none. Fixed per bot, from its id.
	 */
	public static int babyPetQuest(long botId, int classId)
	{
		if (LivingSupplies.isMystic(classId) || LivingSupplies.isSummoner(classId) || (((((botId + 1) * 0x94D049BB133111EBL) >>> 11) * 0x1.0p-53) >= _babyPetShare))
		{
			return 0;
		}
		return List.of(4201, 4301, 4401).get((int) Long.remainderUnsigned((botId * 0xD6E8FEB86659FD93L) >>> 3, 3));
	}

	/** @return the first collar or flute the bot holds, in its bag or its warehouse (a town visit stores kept items), or 0 */
	public static int petItemOf(ColdBot bot)
	{
		for (int id : PET_ITEMS)
		{
			if (bot.getItems().held().getOrDefault(id, 0L) > 0)
			{
				return id;
			}
		}
		return 0;
	}

	/** What revives a dead pet, first found first used: Blessed Scroll of Resurrection: Pet (skill 2179) and Scroll of Resurrection (skill 2014). */
	public static final List<Integer> PET_REVIVE_ITEMS = List.of(6387, 737);
	/** The level a bot takes a baby pet quest: the highest of Q42 (25), Q43 (26) and Q44 (24). */
	private static final int BABY_PET_LEVEL = 26;
	/** The race order of Q419's slayer lists (3418 + this index) and of its pet quest ids in pet_quests.tsv (41900 + this index). */
	private static final List<String> PET_RACES = List.of("Human", "Elf", "DarkElf", "Orc", "Dwarf");

	/** @return the flute the bot holds (bag and warehouse: a town visit stores kept items) when it holds exactly one flute (Q00421: flutes of any kind in total), else 0 */
	public static int fluteOf(ColdBot bot)
	{
		int flute = 0;
		long count = 0;
		for (int id : List.of(3500, 3501, 3502))
		{
			final long have = bot.getItems().held().getOrDefault(id, 0L); // bag and warehouse, cold or hot: the hand-over gives the live character both (petItemsOf)
			flute = (have > 0) ? id : flute;
			count += have;
		}
		return (count == 1L) ? flute : 0;
	}

	private static volatile boolean _mounts = true; // module.ini BotMounts

	/** @param on module.ini BotMounts: whether a bot with a Dragon Bugle rides its strider on walks outside a fight */
	public static void setMounts(boolean on)
	{
		_mounts = on;
	}

	private static volatile boolean _wyverns = true; // module.ini BotWyvern

	/** @param on module.ini BotWyvern: whether a castle lord with a strider rents a wyvern for a trip on foot from its castle town */
	public static void setWyverns(boolean on)
	{
		_wyverns = on;
	}

	/** @return whether bots ride their striders (module.ini BotMounts) */
	public static boolean mountsOn()
	{
		return _mounts;
	}

	/** @return the Dragon Bugle the bot holds (bag and warehouse as {@link #fluteOf}), or 0 */
	public static int bugleOf(ColdBot bot)
	{
		final Map<Integer, Long> items = bot.getItems().held();
		for (int id : STRIDER_ITEMS)
		{
			if (items.getOrDefault(id, 0L) > 0L)
			{
				return id;
			}
		}
		return 0;
	}

	/**
	 * @param bot the bot
	 * @param walkSpeed its speed on foot
	 * @return whether it rides its strider on a walk outside a fight (see {@link BotMounts#rides})
	 */
	public static boolean rides(ColdBot bot, double walkSpeed)
	{
		return BotMounts.rides(walkSpeed, _mounts && (bugleOf(bot) != 0), bot.getPetLevel(), bot.getLevel());
	}

	/**
	 * @param bot the bot, leaving {@code town} on foot
	 * @param town the town it leaves
	 * @param random the dice
	 * @param crystals the B-grade crystals it holds: the row's count for a cold bot, the live bag's for a hot one
	 * @return whether this lord rents a wyvern for the trip: it leads the clan that owns this town's castle, the castle is open, it owns a strider of level 55 and holds the fee, and the dice say so
	 */
	public static boolean wantsWyvern(ColdBot bot, String town, Random random, long crystals)
	{
		final String castle = _wyverns ? ClanHooks.castleTown(bot) : null;
		return (castle != null) && castle.equals(town) && BotMounts.canRentWyvern(true, ClanHooks.wyvernOpen(bot), bugleOf(bot) != 0, bot.getPetLevel(), crystals) && (random.nextDouble() < BotMounts.WYVERN_CHANCE);
	}

	/** @return the speed the bot walks a leg outside a fight at: its strider's when it rides it, else {@code walkSpeed} */
	// shortcut: the other TravelLeg.walk estimates (route and teleport choices, town errands) still use the walking speed, and a hungry strider's halved speed is not modeled cold (hot checks hunger at mount time only), upgrade by passing travelSpeed to them.
	public static double travelSpeed(ColdBot bot, double walkSpeed)
	{
		return BotMounts.legSpeed(walkSpeed, _mounts && (bugleOf(bot) != 0), bot.getPetLevel(), bot.getLevel());
	}

	private static volatile boolean _striders = true; // module.ini BotStriders

	/** @param on module.ini BotStriders: whether a bot with a grown hatchling takes Q421 and gets its strider */
	public static void setStriders(boolean on)
	{
		_striders = on;
	}

	/**
	 * @param bot the bot
	 * @return whether it starts Q421 now: it chose a hatchling (never a wolf), earned its flute (pet quest done), is level 45, its pet is level 55 and it
	 *         holds that one flute (Q00421_LittleWingsBigAdventure.java), and has not done the quest
	 */
	public static boolean wantsStrider(ColdBot bot)
	{
		return _striders && PET_DONE.equals(bot.getPetRun()) && petIsHatchling(bot.getId()) && (bot.getLevel() >= 45) && (bot.getPetLevel() >= 55) && (fluteOf(bot) != 0) && !bot.questDone(421);
	}

	/**
	 * Starts the pet quest of a bot without one and without a class change due: each bot picks a wolf (Q419, from level 15) or a hatchling (Q420, from level
	 * 35) at random once (seeded by its id, the same pick every time) and takes the quest when it has the level. Martin's quiz is always answered right.
	 */
	private static void progressPetQuest(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		if ((context.quests() == null) || (bot.getQuest() != null))
		{
			return;
		}
		if (wantsStrider(bot)) // its hatchling is grown: Q421 in the same pet slot, after a class change due (bot.getQuest() above)
		{
			if (context.quests().plan(421) != null)
			{
				bot.setPetRun(new ColdQuest.State(List.of(421), 0, new HashMap<>()).encode());
				events.add(new DecisionLog.Event(null, "Its hatchling is level " + bot.getPetLevel() + ": takes the pet quest " + ColdQuest.name(context.quests(), new ColdQuest.State(List.of(421), 0, new HashMap<>()))));
			}
			return;
		}
		if ((bot.getPetRun() != null) || !wantsPet(bot.getId(), bot.getClassId()))
		{
			return;
		}
		final int baby = babyPetQuest(bot.getId(), bot.getClassId());
		final boolean hatchling = (baby == 0) && petIsHatchling(bot.getId());
		final int quest = (baby != 0) ? baby : hatchling ? 420 : (41900 + PET_RACES.indexOf(bot.getRace()));
		if ((bot.getLevel() < ((baby != 0) ? BABY_PET_LEVEL : hatchling ? 35 : 15)) || (context.quests().plan(quest) == null))
		{
			return;
		}
		final ColdQuest.State state = new ColdQuest.State(List.of(quest), 0, new HashMap<>());
		bot.setPetRun(state.encode());
		events.add(new DecisionLog.Event(null, "Reached level " + bot.getLevel() + ": wants a " + ((baby != 0) ? "baby pet" : hatchling ? "hatchling" : "wolf") + ". Takes the pet quest " + ColdQuest.name(context.quests(), state)));
	}

	/** @return the stop the bot is on when it is a visit (talk, hand in), else null */
	private static ColdQuest.Task questVisit(ColdBot bot, Context context)
	{
		final ColdQuest.Task task = ColdQuest.current(context.quests(), questState(bot, context));
		return ((task != null) && !task.hunt() && !task.raid()) ? task : null; // a raid stop waits on the raid party (raidKilled), it is no visit
	}

	/**
	 * @param bot the bot
	 * @param context the world
	 * @return the quest hunt the bot is on, or null
	 */
	public static ColdQuest.Task questHunt(ColdBot bot, Context context)
	{
		if (bot.getQuestSkipAt() > 0L)
		{
			return null; // a stalled quest it no longer walks: it hunts where it fits until the timer ends it (FPC-434)
		}
		final ColdQuest.Task task = ColdQuest.current(context.quests(), questState(bot, context));
		return ((task != null) && task.hunt()) ? task : null;
	}

	/**
	 * @param bot the bot
	 * @param context the world
	 * @return the quest hunt the bot fights now (it is hunting in the zone nearest the monsters' spawns, or the monsters are spawned on the spot), or null
	 */
	public static ColdQuest.Task questFight(ColdBot bot, Context context)
	{
		final ColdQuest.Task task = questHunt(bot, context);
		if (task == null)
		{
			return null;
		}
		final Zone zone = ColdQuest.zoneOf(context.catalog(), task.ground());
		return ((zone == null) || zone.name().equals(bot.getZone()) || questOutOfReach(bot.getLevel(), zone)) ? task : null;
	}

	/**
	 * Whether the zone a quest hunt maps to is too strong for the bot to fight in (FPC-419): its monsters stand on average above the
	 * levels a living bot takes on (PhantomFightRules.LIVING_LEVELS_ABOVE), so going there earns no kill and the quest never moves.
	 * Tanor Canyon (monsters 46 to 51) is the nearest zone to eleven second-class quests' hunting grounds, open to a level 40 bot.
	 * shortcut: such a hunt is not walked to; its kills are drawn from the ground's mix by the kills the bot makes where it hunts,
	 * as for a ground no zone reaches (questOnSpot), upgrade by giving those grounds a spot of their own at the spawns.
	 * @param level the bot's level
	 * @param zone the zone the hunt maps to
	 * @return whether the bot cannot hunt there yet
	 */
	public static boolean questOutOfReach(int level, Zone zone)
	{
		return (zone != null) && (zone.mobLevel() > (level + org.l2jmobius.gameserver.managers.PhantomFightRules.LIVING_LEVELS_ABOVE));
	}

	/**
	 * @param bot the bot
	 * @param task its quest hunt
	 * @param catalog the zones
	 * @return whether the hunt's kills are drawn from its ground's mix: on the spot (questOnSpot) or out of the bot's reach (questOutOfReach)
	 */
	public static boolean questDrawn(ColdBot bot, ColdQuest.Task task, ZoneCatalog catalog)
	{
		return questOnSpot(task, catalog) || questOutOfReach(bot.getLevel(), ColdQuest.zoneOf(catalog, task.ground()));
	}

	/**
	 * The spot a cold bot hunts its quest from (FPC-434): its zone's spot nearest the quest monsters' spawns, so they stand within its hunt radius
	 * (a bot that hunted from the spot nearest where it stood could hunt for hours beside them and never meet one).
	 * @param bot the bot
	 * @param zone the zone it hunts
	 * @param quests the quest tables
	 * @param catalog the zones
	 * @return that spot, or null when it hunts no walked quest there or its quest's kills are drawn
	 */
	public static ZoneCatalog.Point questHome(ColdBot bot, Zone zone, ColdQuest.Data quests, ZoneCatalog catalog)
	{
		if ((zone == null) || (quests == null) || (bot.getQuestSkipAt() > 0L))
		{
			return null;
		}
		final ColdQuest.Task task = ColdQuest.current(quests, questState(bot, quests));
		if ((task == null) || !task.hunt() || (task.ground() == null) || (task.ground().at() == null) || questOnSpot(task, catalog))
		{
			return null;
		}
		final Zone mapped = ColdQuest.zoneOf(catalog, task.ground());
		if ((mapped == null) || !mapped.name().equals(zone.name()))
		{
			return null;
		}
		ZoneCatalog.Point best = null;
		for (ZoneCatalog.Point spot : zone.spots())
		{
			if ((best == null) || (spot.distance(task.ground().at()) < best.distance(task.ground().at())))
			{
				best = spot;
			}
		}
		return best;
	}

	/** How long a bot hunts a zone without a single kill before it leaves it (FPC-438). */
	public static final long DRY_ZONE_MS = 30L * 60 * 1000;

	/**
	 * A zone where the bot finds nothing it can fight (FPC-438): its hunting time there since its last kill adds up, and past
	 * {@link #DRY_ZONE_MS} it stays away from the zone for the risk's avoid time (ColdRisk avoidZone), so the planner moves it to
	 * another zone that fits. A kill, or another zone, starts the count again.
	 * @param bot the bot
	 * @param zone the zone it hunted
	 * @param kills its kills in the span
	 * @param huntedMs the span's hunting time
	 * @param now the sim time
	 * @param context the world
	 * @param events its decisions
	 * @return whether it gave up on the zone
	 */
	public static boolean zoneHunted(ColdBot bot, Zone zone, double kills, long huntedMs, long now, Context context, List<DecisionLog.Event> events)
	{
		if ((zone == null) || zone.isStarter() || (kills > 0))
		{
			if (bot.getDryZone() != null)
			{
				bot.setDry(null, 0L);
			}
			return false;
		}
		final long dry = (zone.name().equals(bot.getDryZone()) ? bot.getDryMs() : 0L) + Math.max(0L, huntedMs);
		if (dry < DRY_ZONE_MS)
		{
			bot.setDry(zone.name(), dry);
			return false;
		}
		bot.setDry(null, 0L);
		final long avoidMs = ((context != null) && (context.risk() != null)) ? context.risk().avoidMs() : 3_600_000L;
		avoidZone(bot, zone.name(), zone.ground(), now, avoidMs);
		events.add(new DecisionLog.Event(null, "Found nothing it could fight in " + zone.name() + " for " + minutes(dry) + " of hunting: stays away from it for " + minutes(avoidMs) + " and hunts another zone"));
		return true;
	}

	/**
	 * Adds a zone to the ones the bot stays away from (up to {@link ColdRisk#MAX_AVOIDS}, each with its own end), without erasing the others.
	 * @param bot the bot
	 * @param zoneName the zone
	 * @param now the sim time
	 * @param avoidMs how long
	 */
	public static void avoidZone(ColdBot bot, String zoneName, long now, long avoidMs)
	{
		avoidZone(bot, zoneName, null, now, avoidMs);
	}

	/**
	 * As {@link #avoidZone(ColdBot, String, long, long)}, but does nothing when the bot already avoids that zone or its ground: a second entry for it would only push an older avoid out of the slots.
	 * @param ground the zone's ground, or null
	 */
	public static void avoidZone(ColdBot bot, String zoneName, String ground, long now, long avoidMs)
	{
		if (!bot.getRisk().avoids(zoneName, ground, now))
		{
			bot.setRisk(bot.getRisk().withAvoid(zoneName, now + avoidMs, now));
		}
	}

	/**
	 * The stall check for every walked quest (class change, pet, side), FPC-434: hunting time on one hunt step adds up, and past the limit the bot
	 * stops walking it. Items trickling in do not start the count again (FPC-442): a step whose drop is rare (Path to a Scavenger's Honey Jars, 4%
	 * from three Hunter Bears) moved now and then and so never stalled, while the bot outlevelled the zone. A class or pet quest then finishes on the flat quest timer (the bot hunts where it fits meanwhile) and pays its
	 * reward as if walked; a side quest is dropped. Called after each hunting span, after its kills were counted.
	 * @param bot the bot
	 * @param huntedMs the span's hunting time
	 * @param now the sim time
	 * @param context the world
	 * @param events its decisions
	 */
	public static void questHunted(ColdBot bot, long huntedMs, long now, Context context, List<DecisionLog.Event> events)
	{
		if ((context == null) || (context.quests() == null))
		{
			return;
		}
		final ColdQuest.State state = questState(bot, context);
		if (bot.getQuestSkipAt() > 0L)
		{
			if ((state == null) || state.finished())
			{
				bot.setQuestSkipAt(0L); // its quest ended some other way meanwhile
			}
			else if (now >= bot.getQuestSkipAt())
			{
				bot.setQuestSkipAt(0L);
				bot.setQuestStall(null, 0L);
				events.add(new DecisionLog.Event(null, "Finished the " + questKind(bot) + " " + ColdQuest.name(context.quests(), state) + " on the timer"));
				questAdvanced(bot, state, ColdQuest.skip(context.quests(), state, rewardWorth(bot, context)), context, events);
			}
			return;
		}
		final ColdQuest.Task task = ColdQuest.current(context.quests(), state);
		if ((task == null) || !task.hunt() || (_questStallMs <= 0L))
		{
			if (bot.getQuestStall() != null)
			{
				bot.setQuestStall(null, 0L);
			}
			return;
		}
		final String step = questKind(bot) + ":" + state.quests() + ":" + state.task(); // the step, not its bag (FPC-442)
		if (!step.equals(bot.getQuestStall()))
		{
			bot.setQuestStall(step, 0L); // a new step: it starts timing again
			return;
		}
		final long stalled = bot.getQuestStallMs() + Math.max(0L, huntedMs);
		if (stalled < _questStallMs)
		{
			bot.setQuestStall(step, stalled);
			return;
		}
		bot.setQuestStall(null, 0L);
		final String name = ColdQuest.name(context.quests(), state);
		if ((bot.getQuest() == null) && !petInProgress(bot))
		{
			bot.setSideRun(null);
			events.add(new DecisionLog.Event(null, "Gave up the quest " + name + " at step " + (state.task() + 1) + ": still not done after " + minutes(stalled) + " of hunting on it"));
			return;
		}
		final long[] questMs = context.classQuestMs();
		final int tier = (bot.getQuest() == null) ? 0 : ClassPath.tier(bot.getClassId());
		final long timerMs = ((questMs == null) || (questMs.length == 0)) ? 3_600_000L : Math.max(60_000L, questMs[Math.max(0, Math.min(questMs.length - 1, tier))]);
		bot.setQuestSkipAt(now + timerMs);
		events.add(new DecisionLog.Event(null, "Gave up walking the " + questKind(bot) + " " + name + " at step " + (state.task() + 1) + " (still not done after " + minutes(stalled) + " of hunting on it): finishes it on the timer in about " + minutes(timerMs) + ", hunting where it fits meanwhile"));
	}

	/**
	 * Whether a quest hunt's kills are drawn from its ground's mix instead of counted from real kills: the script spawns the monsters at the bot's feet ('H'),
	 * or the zone nearest their spawns does not reach them (none of them live there, or it holds under half of their spawns and its nearest spot is beyond the hunt
	 * radius from the ground's point, which is one of the spawns).
	 * shortcut: the walk out to spawns away from every zone is not modelled, upgrade by giving such hunts a spot of their own at the spawns.
	 * @param task a quest hunt
	 * @param catalog the zones
	 * @return whether its kills are drawn
	 */
	public static boolean questOnSpot(ColdQuest.Task task, ZoneCatalog catalog)
	{
		final ColdQuest.Ground ground = task.ground();
		if ((ground == null) || (ground.kind() == 'H') || (ground.at() == null))
		{
			return true;
		}
		final Zone zone = ColdQuest.zoneOf(catalog, ground);
		if ((zone == null) || zone.monsters().stream().noneMatch(m -> ground.counts().containsKey(m.npcId())))
		{
			return true;
		}
		// The ground's point is one of its spawns, not their middle: an area holding at least half of the spawns reaches them however far that one lies.
		final int total = ground.counts().values().stream().mapToInt(Integer::intValue).sum();
		final int held = zone.monsters().stream().filter(m -> ground.counts().containsKey(m.npcId())).mapToInt(m -> Math.max(1, m.count())).sum();
		if ((total > 0) && ((held * 2) >= total))
		{
			return false;
		}
		return zone.spots().stream().mapToDouble(spot -> spot.distance(ground.at())).min().orElse(Double.MAX_VALUE) > org.l2jmobius.gameserver.managers.PhantomFightRules.LIVING_HUNT_RADIUS;
	}

	/** @return the way to the zone of the bot's quest hunt when it can pay it and does not avoid it after its deaths there, else null (it then hunts where the zone chooser puts it) */
	private static ZoneChooser.Choice questWay(ColdBot bot, Town town, long now, Context context)
	{
		final ColdQuest.Task task = questHunt(bot, context);
		final Zone zone = (task == null) ? null : ColdQuest.zoneOf(context.catalog(), task.ground());
		if ((zone == null) || bot.getRisk().avoids(zone.name(), zone.ground(), now) || questOutOfReach(bot.getLevel(), zone))
		{
			return null;
		}
		final ZoneChooser.Choice way = ZoneChooser.route(zone, town, context.catalog(), freeTeleport(bot, context));
		return ((way != null) && (way.fee() <= bot.getAdena())) ? way : null;
	}

	/** @return the town nearest the NPC of a stop, which the bot walks from to the NPC (this one for an NPC the script spawns on the spot) */
	private static Town questTown(ColdQuest.Task step, Town town, Context context)
	{
		return (step.at() == null) ? town : context.catalog().nearestTown(step.at());
	}

	/**
	 * @return whether a bot that has just seen a quest NPC walks back to the town before its next stop: it stands farther from the town's shops than a bot walks
	 *         (escapeMinDistance), and the next stop is not an NPC of the same town, which it walks on to from where it stands
	 */
	private static boolean walksBack(ColdBot bot, Town town, Context context)
	{
		final ColdQuest.Task next = questVisit(bot, context);
		return (point(bot).distance(shopsOf(town)) > context.travel().escapeMinDistance()) && ((next == null) || !questTown(next, town, context).name().equals(town.name()));
	}

	private static String questBlocker(ColdQuest.Task step, ColdBot bot, Town town, Context context)
	{
		final long cost = questCost(bot, context);
		if (cost > bot.getAdena())
		{
			return "needs " + DecisionLog.num(cost) + " adena for what " + step.npcName() + " is handed";
		}
		if (needsFateWeapon(bot, context))
		{
			return "waits for a B-grade weapon of Fate's Whisper's list (bought second-hand or ordered from a crafter)";
		}
		final Town target = (town == null) ? null : questTown(step, town, context);
		if (target == null)
		{
			return "no quest NPC it can reach";
		}
		return routeBlocker(context.catalog().townRoute(target, town), context.catalog().sameLand(town.arrival(), target.arrival()), "quest NPC", bot, town, context);
	}

	/**
	 * Walks to the NPC of the quest's next stop: in this town on foot, or through the gatekeepers (on foot when too poor) to the town nearest it, then on foot
	 * from there (a bot far from its town walked back first, see walksBack).
	 * @return whether it set off
	 */
	private static boolean visitQuestNpc(ColdBot bot, Town town, ColdQuest.Task step, long now, Context context, List<DecisionLog.Event> events)
	{
		final Town target = questTown(step, town, context);
		if (target == null)
		{
			return false;
		}
		final Point from = point(bot);
		if (target.name().equals(town.name()))
		{
			final Point to = (step.at() == null) ? from : new Point(step.at().x(), step.at().y(), step.at().z());
			final long walk = TravelLeg.walk(from, to, 0L, context.travel().moveSpeed()).durationMs();
			long stay = context.travel().errandStopMs();
			String fished = "";
			if (step.fish() > 0)
			{
				// The trip is played now and its time is the stay; the fish is the stop's gift on arrival. Lures are paid now, one a cast.
				// shortcut: a bot whose purse runs out of lures before the fish bites does not set off (it tries again on a later visit) instead of fishing
				// and coming back empty; upgrade by letting a stop end without its gift.
				final ColdFishing.Trip trip = fishFor(step.fish(), (int) Math.min(Integer.MAX_VALUE, bot.getAdena() / _lurePrice), context.random());
				if ((trip == null) || trip.caught().isEmpty())
				{
					events.add(new DecisionLog.Event(null, "Cannot fish up item " + step.fish() + " for the " + questKind(bot) + " " + ColdQuest.name(context.quests(), questState(bot, context)) + ((trip == null) ? " (no fish table, or no fish of the server is that item)" : (": " + trip.casts() + " lures, all it can pay for, were not enough"))));
					return false;
				}
				final long paid = trip.casts() * _lurePrice;
				bot.setAdena(bot.getAdena() - paid);
				EconomyLedger.get().money(EconomyLedger.Flow.SUPPLIES, bot, town.name(), paid);
				stay = trip.ms();
				fished = ": fishes it in " + trip.casts() + " casts (" + DecisionLog.num(paid) + " adena of lures, about " + minutes(trip.ms()) + ")";
			}
			bot.setActivity(CLASS_MASTER);
			bot.setLeg(new TravelLeg(from, to, now, now + walk + stay));
			events.add(new DecisionLog.Event(null, "Heads to " + step.npcName() + " for the " + questKind(bot) + " " + ColdQuest.name(context.quests(), questState(bot, context)) + (((walk > 0L) ? (" (about " + minutes(walk) + ")") : "")) + fished));
			return true;
		}
		final ZoneCatalog.Route route = context.catalog().townRoute(target, town);
		if (gatekeeperHop(bot, town, route, "quest NPC", now, context, events))
		{
			return true;
		}
		if (context.catalog().sameLand(town.arrival(), target.arrival()))
		{
			final TravelLeg walk = TravelLeg.walk(from, shopsOf(target), now, travelSpeed(bot, context.travel().moveSpeed()));
			bot.setTown(target.name());
			bot.setActivity(WALKING_TO_TOWN);
			bot.setLeg(walk);
			events.add(new DecisionLog.Event(null, ((route == null) ? "No gatekeeper reaches " : ("Cannot afford the gatekeepers (" + DecisionLog.num(route.fee()) + " adena) to ")) + target.name() + ", so runs to " + step.npcName() + " there (about " + minutes(walk.durationMs()) + ")"));
			return true;
		}
		return false;
	}

	/**
	 * At the class master with the quest taken: the runner walks the quest script's steps when every quest of the change is modelled, otherwise the flat timer
	 * runs and the decision log says why.
	 * @return whether the runner took the quest
	 */
	private static boolean startQuestRun(ColdBot bot, ClassPath.Quest quest, String where, Context context, List<DecisionLog.Event> events)
	{
		if (context.quests() == null)
		{
			return false;
		}
		final String timer = context.quests().timerReason(bot.getClassId(), quest.target());
		final ColdQuest.State state = (timer == null) ? ColdQuest.begin(context.quests(), bot.getClassId(), quest.target()) : null;
		if (state == null)
		{
			events.add(new DecisionLog.Event(null, "The quest for " + ClassPath.name(quest.target()) + " runs on the flat timer: " + timer));
			return false;
		}
		bot.setQuestRun(state.encode());
		bot.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, quest.target(), 0L));
		events.add(new DecisionLog.Event(null, "Took the quests for " + ClassPath.name(quest.target()) + " from the class master in " + where + ": " + ColdQuest.name(context.quests(), state) + " and " + (state.quests().size() - 1) + " more"));
		return true;
	}

	/** @return the adena the bot pays at its quest stop for bought materials (pet_quests.tsv's adena column), 0 for none */
	private static long questCost(ColdBot bot, Context context)
	{
		final ColdQuest.State state = questState(bot, context);
		if ((state == null) || state.finished())
		{
			return 0L;
		}
		final ColdQuest.Task task = ColdQuest.current(context.quests(), state);
		final long fate = (_fateWeaponSink && fateWeaponStep(state, task)) ? FATE_WEAPON_PRICE : 0L; // Q234WeaponSink: the weapon's price, held for and paid like any stop's cost
		return ((task != null) && (task.fish() > 0)) ? 0L : (context.quests().cost(state.quests().get(0), state.task()) + fate); // a fishing stop pays its lures as it casts (visitQuestNpc), nothing is held for it
	}

	/** At a quest NPC: does the stop (items handed over and taken, the reward on the last one). @return whether it was a quest stop */
	private static boolean finishQuestVisit(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final ColdQuest.State state = questState(bot, context);
		final ColdQuest.Task step = questVisit(bot, context);
		if (step == null)
		{
			return false;
		}
		final boolean fateWeapon = fateWeaponStep(state, step);
		final long cost = (step.fish() > 0) ? 0L : questCost(bot, context); // a fishing stop paid its lures when it set off (with Q234WeaponSink, Q234's weapon price is in it)
		if (fateWeapon && !_fateWeaponSink)
		{
			// Q234's last stop takes a B-grade weapon of the script's list: one the bot owns, else one bought second-hand here; else it orders one from a gear crafter (wishFor) and comes back.
			int weapon = heldFateWeapon(bot);
			if ((weapon == 0) && (context.storage() != null) && (bot.getTown() != null))
			{
				weapon = context.storage().buyFromTrader(bot, bot.getTown(), FATE_WEAPONS);
				if (weapon != 0)
				{
					events.add(new DecisionLog.Event(null, "Bought item " + weapon + " second-hand in " + bot.getTown() + " to hand to " + step.npcName()));
				}
			}
			if (weapon == 0)
			{
				events.add(new DecisionLog.Event(null, "Saw " + step.npcName() + " for Fate's Whisper but has no B-grade weapon of the quest's list to hand over: it orders one from a crafter"));
				return true;
			}
			bot.getItems().remove(weapon, 1L);
		}
		if (cost > bot.getAdena())
		{
			events.add(new DecisionLog.Event(null, "Saw " + step.npcName() + " for the " + questKind(bot) + " " + ColdQuest.name(context.quests(), state) + " but cannot pay the " + DecisionLog.num(cost) + " adena of what it is handed"));
			return true;
		}
		if (cost > 0L)
		{
			bot.setAdena(bot.getAdena() - cost); // shortcut: the materials are paid at their shop price on the spot, not bought on a grocer trip
			EconomyLedger.get().money(EconomyLedger.Flow.CRAFT_MATERIALS, bot, (bot.getTown() == null) ? "" : bot.getTown(), cost);
		}
		events.add(new DecisionLog.Event(null, "Saw " + step.npcName() + " for the " + questKind(bot) + " " + ColdQuest.name(context.quests(), state) + ((cost > 0L) ? (" (paid " + DecisionLog.num(cost) + " adena for the materials)") : "")));
		questAdvanced(bot, state, ColdQuest.visit(context.quests(), state, rewardWorth(bot, context)), context, events);
		return true;
	}

	/**
	 * The kills of a span of the quest's hunt: each rolls the script's drop chance (ColdQuest.kills).
	 * @param bot the bot (hunting the quest's monsters)
	 * @param killed the npc ids it killed
	 * @param context the world
	 * @param events receives the decisions made
	 */
	public static void questKills(ColdBot bot, List<Integer> killed, Context context, List<DecisionLog.Event> events)
	{
		final ColdQuest.State state = questState(bot, context);
		if ((state != null) && !killed.isEmpty())
		{
			final ColdQuest.Advance step = ColdQuest.kills(context.quests(), state, killed, context.random(), rewardWorth(bot, context));
			if (step.state().finished() || (step.state().task() != state.task()))
			{
				events.add(new DecisionLog.Event(null, "Has what the quest " + ColdQuest.name(context.quests(), state) + " asks of the hunt"));
			}
			questAdvanced(bot, state, step, context, events);
		}
	}

	/**
	 * Keeps the place the runner reached and gives what a finished quest gives. The experience levels the bot like the raid's does (ColdProgression.resolve,
	 * several levels at once); its skills and next class change are found by the errands that read its level.
	 */
	private static void questAdvanced(ColdBot bot, ColdQuest.State before, ColdQuest.Advance step, Context context, List<DecisionLog.Event> events)
	{
		if (bot.getQuest() == null)
		{
			if (petInProgress(bot))
			{
				petAdvanced(bot, before, step, context, events);
			}
			else
			{
				sideAdvanced(bot, before, step, context, events);
			}
			return;
		}
		bot.setQuestRun(paidAdena(bot, step).state().encode());
		rewardExp(bot, before, step, context, events);
		if (step.state().finished())
		{
			bot.setQuest(new ClassPath.Quest(ClassPath.Stage.RETURN, bot.getQuest().target(), 0L));
			events.add(new DecisionLog.Event(null, "Finished the quests for " + ClassPath.name(bot.getQuest().target()) + ". Needs to hand them in to a class master"));
		}
	}

	/**
	 * The reward's adena (57 in reward_items, as the Sagas' 5,000,000, at RateQuestRewardAdena) is money, not a quest item: paid to the bot (a hot bot's live character is given it).
	 * @return the step with the adena out of its bag
	 */
	private static ColdQuest.Advance paidAdena(ColdBot bot, ColdQuest.Advance step)
	{
		final long adena = (step.done() != 0) ? ColdQuest.rewardItem(57, step.state().bag().getOrDefault(57, 0)) : 0L; // giveAdena(..., true): RateQuestRewardAdena
		if (adena <= 0L)
		{
			return step;
		}
		final Map<Integer, Integer> bag = new HashMap<>(step.state().bag());
		bag.remove(57);
		if (bot.isHotLock())
		{
			bot.holdQuestItem(57, adena); // the live character takes it (HotColdHandoff) and the next capture reads it back
		}
		else
		{
			bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + adena));
			EconomyLedger.get().money(EconomyLedger.Flow.QUEST_REWARDS, bot, (bot.getTown() == null) ? "" : bot.getTown(), adena);
		}
		return new ColdQuest.Advance(new ColdQuest.State(step.state().quests(), step.state().task(), bag), step.exp(), step.sp(), step.done());
	}

	/**
	 * A side quest's place; its last task pays the reward: experience, SP, adena and the reward items at the server's quest reward rates, used the way a
	 * starter quest's are (potions, shots and arrows to its supplies, better gear worn, the rest into its bag), and a one-time quest is marked done.
	 */
	private static void sideAdvanced(ColdBot bot, ColdQuest.State before, ColdQuest.Advance step, Context context, List<DecisionLog.Event> events)
	{
		if (step.done() == 0)
		{
			bot.setSideRun(step.state().encode());
			return;
		}
		paidAdena(bot, step);
		rewardExp(bot, before, step, context, events);
		if (step.done() == Q_NOBLESSE)
		{
			bot.setNoble(true);
			events.add(new DecisionLog.Event(null, "Becomes a noble"));
		}
		// The bag items the script takes at its hand-in (the runner only takes from the quest's own bag).
		final Map<Integer, Long> handedIn = (step.done() == Q_MIMIR) ? Map.of(PURE_SILVER, 1L, STAR_OF_DESTINY, 1L) : (step.done() == POSSESSOR[0][0]) ? Map.of(LUNARGENT, 5L, HELLFIRE_OIL, 1L) : Map.of();
		handedIn.forEach((itemId, count) -> bot.getItems().remove(itemId, Math.min(count, bot.getItems().held().getOrDefault(itemId, 0L))));
		final int points = (bot.getClanId() == 0L) ? 0 : questReputation(step.done(), context.random());
		if (points > 0)
		{
			// The clan reputation quests' real reward (Q508 to Q510: the script's addReputationScore), which the reward columns do not hold.
			_clanReputation.accept(bot, points);
			events.add(new DecisionLog.Event(null, "Earned its clan " + points + " reputation"));
		}
		final Map<Integer, Long> items = new TreeMap<>();
		for (Map.Entry<Integer, Integer> item : step.reward().entrySet()) // the reward it got (the best of a choice)
		{
			if ((item.getKey() == 57) || (item.getValue() <= 0))
			{
				continue;
			}
			final long count = ColdQuest.rewardItem(item.getKey(), item.getValue());
			if (count > 0L)
			{
				items.put(item.getKey(), count);
			}
		}
		bot.addQuestDone(step.done()); // a repeatable one too: a later quest may need it done (Side.after); Side.allows still lets a repeatable be taken again
		bot.setSideRun(null);
		if (items.isEmpty())
		{
			return;
		}
		if (bot.isHotLock())
		{
			items.forEach((itemId, count) -> bot.holdQuestItem(itemId, count)); // the live character takes them (HotColdHandoff)
			events.add(new DecisionLog.Event(null, "The quest " + ColdQuest.name(context.quests(), before) + " gave " + items.size() + " kinds of items"));
			return;
		}
		final RewardItems sorted = sortReward(bot, items, context);
		final String used = String.join(", ", sorted.used());
		final Map<Integer, Long> kept = merge(sorted.bag(), sorted.pieces());
		final List<String> listed = new ArrayList<>();
		kept.forEach((itemId, count) -> listed.add(count + " x item " + itemId));
		final String things = kept.isEmpty() ? "" : ((used.isEmpty() ? "" : " and ") + ((context.storage() == null) ? String.join(", ", listed) : describe(kept, context.storage())));
		events.add(new DecisionLog.Event(null, "The quest " + ColdQuest.name(context.quests(), before) + " gave " + used + things));
		takeReward(bot, sorted, context, events);
	}

	/** Gives a finished quest's experience and SP: levels the bot like the raid's does (several levels at once), or holds them for a hot bot's live character. */
	private static void rewardExp(ColdBot bot, ColdQuest.State before, ColdQuest.Advance step, Context context, List<DecisionLog.Event> events)
	{
		if (step.done() != 0)
		{
			if (bot.isHotLock())
			{
				bot.holdQuestReward(step.exp(), step.sp()); // the live character takes it (HotColdHandoff) and the next capture reads it back: the row is not given it too
			}
			else
			{
				final int level = bot.getLevel();
				final ColdProgression.Progress progress = (context.expToNext() == null) ? new ColdProgression.Progress(level, bot.getExpIntoLevel() + ColdQuest.rewardExp(step.exp())) : ColdProgression.resolve(level, bot.getExpIntoLevel() + ColdQuest.rewardExp(step.exp()), 1L, context.maxLevel(), context.expToNext(), l -> 0L);
				bot.setLevel(progress.level());
				bot.setExpIntoLevel(progress.expIntoLevel());
				if (progress.level() > level)
				{
					events.add(new DecisionLog.Event(null, "Reached level " + progress.level() + ((progress.level() - level > 1) ? (" (up " + (progress.level() - level) + " levels)") : "") + " from the quest"));
				}
				bot.setSp(Math.min(ColdEconomy.MAX_ADENA, bot.getSp() + ColdQuest.rewardSp(step.sp()))); // the server gives quest SP whatever the bot's skill training
			}
			events.add(new DecisionLog.Event(null, "Finished the quest " + ColdQuest.name(context.quests(), before) + ": " + DecisionLog.num(ColdQuest.rewardExp(step.exp())) + " experience, " + DecisionLog.num(ColdQuest.rewardSp(step.sp())) + " SP"));
		}
	}

	/**
	 * The pet quest's place; the last stop gives the pet's item: the Wolf Collar, or a Dragonflute rolled as Mimyu does for Shamhai's egg without Fairy Dust
	 * (Q00420_LittleWing.java: Wind 85%, Star 15%). A hot bot's live character takes it (HotColdHandoff) and the next capture reads it back.
	 */
	private static void petAdvanced(ColdBot bot, ColdQuest.State before, ColdQuest.Advance step, Context context, List<DecisionLog.Event> events)
	{
		if (step.done() == 0)
		{
			bot.setPetRun(step.state().encode());
			return;
		}
		if (step.done() == 421)
		{
			striderSwap(bot, events);
			bot.setPetRun(PET_DONE);
			return;
		}
		final int item = BABY_QUESTS.containsKey(step.done()) ? BABY_QUESTS.get(step.done()) : (step.done() != 420) ? 2375 : (context.random().nextInt(100) < 85) ? 3500 : 3501;
		bot.setPetRun(PET_DONE);
		if (bot.isHotLock())
		{
			bot.holdQuestItem(item);
		}
		else
		{
			bot.getItems().takeIn(item, 1L);
		}
		events.add(new DecisionLog.Event(null, "Finished the pet quest " + ColdQuest.name(context.quests(), before) + ": got " + ((item == 2375) ? "a Wolf Collar" : (item == 3500) ? "a Dragonflute of Wind" : (item == 6648) ? "a Baby Buffalo Panpipe" : (item == 6649) ? "a Baby Cougar Chime" : (item == 6650) ? "a Baby Kookaburra Ocarina" : "a Dragonflute of Star")));
	}

	/**
	 * Q421's last stop: Mimyu takes the Dragonflute and gives the Dragon Bugle of its id + 922 (Q00421: giveItems(i + 922) at the flute's enchant level, the pet's
	 * level), and the pet keeps its level and experience (the row's pet text is untouched). A hot bot's live character is swapped by HotColdHandoff
	 * (the bugle is held for it; it takes the flute out); the next capture reads both back.
	 * Hot: the quest is marked done only when the live swap succeeds (giveQuestReward, right after advance); a missing live flute leaves it undone, so it may start again.
	 * shortcut: the strider is no fighting pet in the model (it is a mount, it earns nothing more), its level and experience stay as they were, upgrade if mounts ever matter.
	 */
	private static void striderSwap(ColdBot bot, List<DecisionLog.Event> events)
	{
		final int flute = fluteOf(bot);
		if (flute == 0)
		{
			return; // the flute is gone (the script curses a bot that changed flutes): nothing to swap
		}
		final int bugle = flute + 922;
		bot.getItems().remove(flute, 1L); // the row is swapped at once either way, so the quest cannot start again in this same advance
		bot.getItems().takeIn(bugle, 1L);
		if (bot.isHotLock())
		{
			bot.holdQuestItem(bugle); // HotColdHandoff.giveQuestReward does the live swap, marks Q421 done and logs it only when it really happens; if the live flute is missing the next capture drops the bugle again
			return;
		}
		bot.addQuestDone(421);
		events.add(striderEvent(bugle));
	}

	/** @return the decision log line for the swap to this bugle */
	public static DecisionLog.Event striderEvent(int bugle)
	{
		return new DecisionLog.Event(null, "Finished Little Wing's Big Adventure: the hatchling became a " + ((bugle == 4422) ? "Wind" : (bugle == 4423) ? "Star" : "Twilight") + " Strider");
	}

	/** At the class master: takes the quest, or hands it in and changes class. */
	private static void finishClassMaster(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final ClassPath.Quest quest = bot.getQuest();
		if ((quest == null) || !quest.needsMaster())
		{
			return;
		}
		final String where = (bot.getTown() == null) ? "town" : bot.getTown();
		if (quest.stage() == ClassPath.Stage.TAKE)
		{
			if (startQuestRun(bot, quest, where, context, events))
			{
				return;
			}
			final long[] questMs = context.classQuestMs();
			final int tier = Math.max(0, Math.min(questMs.length - 1, ClassPath.tier(bot.getClassId())));
			final long huntMs = questMs[tier];
			if (huntMs > 0)
			{
				bot.setQuest(new ClassPath.Quest(ClassPath.Stage.HUNT, quest.target(), now + huntMs));
				events.add(new DecisionLog.Event(null, "Took the quest for " + ClassPath.name(quest.target()) + " from the class master in " + where + ". Hunts for it for about " + minutes(huntMs)));
				return;
			}
		}
		final int tierBefore = ClassPath.tier(bot.getClassId());
		bot.setClassId(quest.target());
		dropHennas(bot, context, events);
		bot.setQuest(null);
		bot.setQuestRun(null);
		events.add(new DecisionLog.Event(null, "Became a " + ClassPath.name(quest.target()) + " at the class master in " + where));
		// What the class master's script hands over with the change: shadow weapon coupons, D at the first and C at the second.
		final int coupon = (tierBefore == 0) ? COUPON_D : ((tierBefore == 1) ? COUPON_C : 0);
		if (coupon != 0)
		{
			bot.getItems().takeIn(coupon, COUPONS_PER_CLASS_CHANGE);
			events.add(new DecisionLog.Event(null, "Got " + COUPONS_PER_CLASS_CHANGE + " Shadow Item Exchange Coupons: " + ((coupon == COUPON_D) ? "D" : "C") + " Grade from the class master"));
		}
	}

	/**
	 * Whether the Newbie Guide buffs bots at all: SupportMagic refuses a character that is not a newbie, and every character counts as
	 * one only with AltNewCharAlwaysIsNewbie (Player.ini). Set by the manager from that config.
	 * shortcut: with the config off, no bot uses the guide, even one whose own newbie flag is set; upgrade if bots carry that flag.
	 */
	private static volatile boolean newbieGuideOpen = true;

	/**
	 * @param open whether the Newbie Guide buffs bots (AltNewCharAlwaysIsNewbie)
	 */
	public static void setNewbieGuideOpen(boolean open)
	{
		newbieGuideOpen = open;
	}

	/** How long the Newbie Helper's buffs last (SupportMagic casts 4322-4338, all 3600 s). */
	public static final long NEWBIE_BUFF_MS = 3_600_000L;
	/** The Newbie Helper's level window (SupportMagic.java LOWEST_LEVEL, HIGHEST_LEVEL). */
	private static final int NEWBIE_FROM_LEVEL = 8;
	private static final int NEWBIE_TO_LEVEL = 25;
	/**
	 * A bot whose buffs end within this is due for new ones.
	 * shortcut: the cold span's default (ColdResolveIntervalSeconds 30), not read from the config; upgrade if the span becomes a context value.
	 */
	private static final long NEWBIE_SPAN_MS = 30_000L;
	/** Buffs by level window, in SupportMagic.java order: {skill, lowest level, highest level}; the fighter set. */
	private static final int[][] NEWBIE_FIGHTER = {{4322, 8, 24}, {4323, 11, 23}, {4324, 12, 22}, {4325, 13, 21}, {4326, 14, 20}, {4327, 15, 19}, {4338, 16, 19}};
	/** The same for BEGINNER_MAGE (CategoryData.xml): Blessed Soul, Acumen, Concentration and Empower in place of the body buffs. */
	private static final int[][] NEWBIE_MAGE = {{4322, 8, 24}, {4323, 11, 23}, {4328, 12, 22}, {4329, 13, 21}, {4330, 14, 20}, {4331, 15, 19}, {4338, 16, 19}};

	/**
	 * @param classId a class id
	 * @return whether the class is in the server's BEGINNER_MAGE category (CategoryData.xml ids 10-17, 25-30, 38-43)
	 */
	static boolean isBeginnerMage(int classId)
	{
		return ((classId >= 10) && (classId <= 17)) || ((classId >= 25) && (classId <= 30)) || ((classId >= 38) && (classId <= 43));
	}

	private static int[] newbieSet(int classId, int level)
	{
		final List<Integer> ids = new ArrayList<>();
		for (int[] buff : isBeginnerMage(classId) ? NEWBIE_MAGE : NEWBIE_FIGHTER)
		{
			if ((level >= buff[1]) && (level <= buff[2]))
			{
				ids.add(buff[0]);
			}
		}
		return ids.stream().mapToInt(Integer::intValue).toArray();
	}

	/**
	 * What the Newbie Guide's support magic gives (the server's SupportMagic bypass).
	 * @param classId the bot's class
	 * @param level the bot's level
	 * @return the skill ids it would be given, none outside levels 8-25 or after the 3rd class transfer (and none at level 25 itself)
	 */
	public static int[] newbieBuffs(int classId, int level)
	{
		return (level < NEWBIE_FROM_LEVEL) || (level > NEWBIE_TO_LEVEL) || (ClassPath.tier(classId) >= 3) ? new int[0] : newbieSet(classId, level);
	}

	/**
	 * @param bot the bot
	 * @param now the time
	 * @return the Newbie Helper's buffs it has on now: the set for the level it was buffed at, until they end (none after that)
	 */
	public static int[] activeNewbieBuffs(ColdBot bot, long now)
	{
		return (now < bot.getNewbieBuffUntil()) ? newbieSet(bot.getClassId(), bot.getNewbieBuffLevel()) : new int[0];
	}

	/**
	 * @param bot the bot
	 * @param now the time
	 * @return whether the Newbie Guide has buffs for it and its last ones end within the next span
	 */
	public static boolean newbieDue(ColdBot bot, long now)
	{
		return newbieGuideOpen && (newbieBuffs(bot.getClassId(), bot.getLevel()).length > 0) && (bot.getNewbieBuffUntil() <= (now + NEWBIE_SPAN_MS));
	}

	/**
	 * Why this bot wants the Newbie Helper's buffs, for the planner: it is due and a guide is within reach (a free way, or the
	 * gatekeepers' fees and the reserve in its purse). A bot that cannot get there has no errand and keeps hunting.
	 * @return the reason, or null
	 */
	private static String newbieErrand(ColdBot bot, Town town, long now, Context context)
	{
		if (!newbieDue(bot, now) || (town == null))
		{
			return null;
		}
		final ZoneCatalog.Route route = context.catalog().guideRoute(town);
		final boolean reachable = (route != null) && (freeTeleport(bot, context) || ((route.fee() + context.supply().reserveFloor()) <= purse(bot)));
		return reachable ? ("get the Newbie Helper's buffs at level " + bot.getLevel()) : null;
	}

	/**
	 * Walks to the Newbie Guide in this town, or takes the gatekeeper to the nearest town with one (its errands run again there).
	 * @return whether it set off
	 */
	private static boolean visitGuide(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		if (!newbieDue(bot, now))
		{
			return false;
		}
		final Point guide = town.newbieGuide();
		if (guide == null)
		{
			return gatekeeperHop(bot, town, context.catalog().guideRoute(town), "Newbie Guide", now, context, events);
		}
		final Point from = point(bot);
		final long walk = TravelLeg.walk(from, guide, 0L, context.travel().moveSpeed()).durationMs();
		bot.setActivity(NEWBIE_GUIDE);
		bot.setLeg(new TravelLeg(from, guide, now, now + walk + context.travel().errandStopMs()));
		return true;
	}

	/** At the Newbie Guide: the buffs last an hour, for the level it has now. */
	static void finishNewbieGuide(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		if (newbieBuffs(bot.getClassId(), bot.getLevel()).length > 0)
		{
			bot.setNewbieBuff(now + NEWBIE_BUFF_MS, bot.getLevel());
			events.add(new DecisionLog.Event(null, "Got the Newbie Helper's buffs in " + bot.getTown()));
		}
	}

	/**
	 * The zone its plan decided to move to, when going there still makes sense from this town (reachable, affordable, fits its
	 * level, not avoided, warned, full or one it could not come back from); otherwise null and it logs why the move is off.
	 */
	private static ZoneChooser.Choice plannedMove(ColdBot bot, Town town, ZoneChooser.Situation situation, ZoneCatalog catalog, List<DecisionLog.Event> events)
	{
		final String planned = bot.getMoveTarget();
		if (planned == null)
		{
			return null;
		}
		final String name = catalog.migrated(planned, situation.level()); // a ground's old name stands for the area of it that suits the bot
		final Zone target = catalog.zone(name);
		final ZoneChooser.Choice way = (target == null) ? null : ZoneChooser.route(target, town, catalog, situation.freeTeleport());
		final String why;
		if (target == null)
		{
			why = "that zone is gone";
		}
		else if (way == null)
		{
			why = "there is no way there from " + town.name();
		}
		else if (way.fee() > situation.budget())
		{
			why = "it cannot afford the " + DecisionLog.num(way.fee()) + " adena way";
		}
		else if (!target.suits(situation.level()))
		{
			why = "it no longer suits its level";
		}
		else if (situation.avoids(target) || situation.warns(target))
		{
			why = "it is staying away from it after dying there";
		}
		else if (situation.shut(target))
		{
			why = "the Seven Signs shut its side out of it";
		}
		else if (situation.cannotReturnFrom(target, catalog))
		{
			why = "it has no scroll to get back from it";
		}
		else if (ZoneChooser.full(target, situation))
		{
			why = "it is full";
		}
		else
		{
			return way;
		}
		bot.setMoveTarget(null);
		events.add(new DecisionLog.Event(null, "Its planned move to " + name + " is off: " + why));
		return null;
	}

	private static volatile java.util.function.Supplier<SevenSignsRules.State> _signs;

	/** @param signs the Seven Signs as the server has them now (the manager reads them); null shuts every Catacomb and Necropolis */
	public static void setSevenSigns(java.util.function.Supplier<SevenSignsRules.State> signs)
	{
		_signs = signs;
	}

	/** @return the Seven Signs as the server has them now, null when not wired */
	public static SevenSignsRules.State signsState()
	{
		final java.util.function.Supplier<SevenSignsRules.State> signs = _signs;
		return (signs == null) ? null : signs.get();
	}

	/** What castle a bot's clan has to do with (SevenSignsRules.NO_CASTLE, ALLY_CASTLE or CLAN_CASTLE), as the manager reads the server's clans. */
	private static volatile java.util.function.ToIntFunction<ColdBot> _castleOf = bot -> SevenSignsRules.NO_CASTLE;
	/** The Seal of Strife contest of the no-schedule mode, null when not wired. */
	private static volatile StrifeContest _contest;

	/** @param castleOf what castle a bot's clan has to do with ({@link SevenSignsRules#sideFor}'s input); null for none ever */
	public static void setCastleOf(java.util.function.ToIntFunction<ColdBot> castleOf)
	{
		_castleOf = (castleOf == null) ? (bot -> SevenSignsRules.NO_CASTLE) : castleOf;
	}

	/** @param contest the Seal of Strife contest bots' stones count toward, null for none */
	public static void setStrifeContest(StrifeContest contest)
	{
		_contest = contest;
	}

	/**
	 * @param bot a bot
	 * @param state the Seven Signs
	 * @return whether it is a member of either side in this cycle ({@link ColdBot#getSignsCabal} says which)
	 */
	public static boolean isMember(ColdBot bot, SevenSignsRules.State state)
	{
		return (state != null) && (bot.getSignsSeal() > 0) && (bot.getSignsCycle() == state.cycle());
	}

	/** @return whether the bot is a Seven Signs member in the cycle the server is in now */
	public static boolean isMemberNow(ColdBot bot)
	{
		final java.util.function.Supplier<SevenSignsRules.State> signs = _signs;
		return (signs != null) && isMember(bot, signs.get());
	}

	/**
	 * @param bot a bot
	 * @param zone a zone
	 * @return whether the bot may be in it now: always for an ordinary zone, for a Catacomb or Necropolis what {@link SevenSignsRules#mayBeIn} says
	 *         for the Seven Signs of the moment and the bot's side
	 */
	public static boolean mayEnter(ColdBot bot, Zone zone)
	{
		if (!zone.isSevenSigns())
		{
			return true;
		}
		final java.util.function.Supplier<SevenSignsRules.State> signs = _signs;
		final SevenSignsRules.State state = (signs == null) ? null : signs.get();
		return SevenSignsRules.mayBeIn(state, zone.signs(), isMember(bot, state) ? bot.getSignsCabal() : SevenSignsRules.CABAL_NULL);
	}

	/**
	 * In town, a bot of its first class change or later joins a side at that side's priest (the visit takes no time):
	 * <ul>
	 * <li>the side ({@link SevenSignsRules#sideFor}, user decision): Dawn when its clan or its clan's alliance holds a castle, else Dusk, since Dusk
	 * wears castles down and Dawn shores them up;</li>
	 * <li>the seal: always Strife, the one seal the sides contest ({@link StrifeContest}); Avarice and Gnosis only matter in a validation week, which this
	 * server's no-schedule mode never reaches on its own;</li>
	 * <li>the stock rules hold ({@link SevenSignsRules#mayJoin}, {@link SevenSignsRules#dawnFee}): the competition period, its own clan's castle bars Dusk,
	 * Dawn costs the fee from the second class change on unless its own clan holds the castle. A bot that cannot pay waits for a later visit.</li>
	 * <li>changing sides (no-schedule mode with both day timers off only): the cycle never ends there, so a member whose side no longer fits (its clan took or lost a castle) may
	 * change once a new Strife contest has begun since it joined, as a new cycle would let it. The stock rules never let a member change within a cycle.</li>
	 * </ul>
	 */
	private static void joinSide(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final SevenSignsRules.State state = signsState();
		final int tier = ClassPath.tier(bot.getClassId());
		if ((state == null) || (bot.getId() < 0) || (tier < SevenSignsRules.JOIN_CLASS_TIER))
		{
			return; // a negative id is a real player's character on autopilot: its side is the player's own choice
		}
		final StrifeContest contest = _contest;
		final int round = (contest == null) ? 0 : contest.round();
		final boolean member = isMember(bot, state);
		if (member && (!state.manualCycle() || (bot.getSignsRound() == round)))
		{
			return; // a member reconsiders its side once per Strife contest, and only while the server's cycle never moves on its own (no day timers); else at a new cycle, as players
		}
		final int castle = _castleOf.applyAsInt(bot);
		final int side = SevenSignsRules.sideFor(castle);
		final boolean clanCastle = castle == SevenSignsRules.CLAN_CASTLE;
		if (member && (bot.getSignsCabal() == side))
		{
			bot.setSignsSide(side, round); // still the right side: looked at for this contest
			return;
		}
		// Only where that side's priest stands, and not again this cycle once the server refused it (its clan owns a castle, HotColdHandoff.mirrorSigns).
		final Integer refused = DUSK_REFUSED.get(bot.getId());
		if ((town.priestFor(side) == null) || ((side == SevenSignsRules.CABAL_DUSK) && (refused != null) && (refused == state.cycle())) || !SevenSignsRules.mayJoin(state, side, tier, false, clanCastle))
		{
			return;
		}
		final long fee = (side == SevenSignsRules.CABAL_DAWN) ? SevenSignsRules.dawnFee(state, tier, clanCastle) : 0L;
		if (fee > SupplyPlanner.spendable(bot.getAdena(), context.supply().reserveFloor()))
		{
			return; // the Dawn fee: it joins on a later visit, once it can pay and keep its reserve
		}
		if (fee > 0L)
		{
			bot.setAdena(bot.getAdena() - fee);
			EconomyLedger.get().money(EconomyLedger.Flow.SIGNS_FEES, bot, town.name(), fee);
		}
		final String sideName = (side == SevenSignsRules.CABAL_DAWN) ? "the Lords of Dawn" : "the Revolutionaries of Dusk";
		final String why = (castle == SevenSignsRules.CLAN_CASTLE) ? "its clan holds a castle" : ((castle == SevenSignsRules.ALLY_CASTLE) ? "its alliance holds a castle" : "its clan holds no castle");
		bot.setSigns(SevenSignsRules.SEAL_STRIFE, state.cycle());
		bot.setSignsSide(side, round);
		if (!member)
		{
			bot.setSignsAccount(0, bot.getSignsOwed()); // a new cycle starts the score again, what it is owed stays (SevenSigns.java:1013 resets the score only)
		}
		events.add(new DecisionLog.Event(null, (member ? "Changed sides to " : "Joined ") + sideName + " at the priest in " + town.name() + " (" + why + "), for the Seal of Strife" + ((fee > 0L) ? (". Paid the " + DecisionLog.num(fee) + " adena fee") : "")));
	}

	/** Bots the server refused as Dusk members, by the cycle it refused them in (not saved: a restart lets one try again, and it is refused again). */
	private static final Map<Long, Integer> DUSK_REFUSED = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * @param bot a bot the server refused as a Dusk member this cycle (its clan owns a castle)
	 * @param cycle the cycle
	 */
	public static void duskRefused(ColdBot bot, int cycle)
	{
		DUSK_REFUSED.put(bot.getId(), cycle);
	}

	/** Ancient Adena a bot got from its priest enters the ledger at its price (the stones it came from are not ledgered). */
	private static void ledgerAncientAdena(ColdBot bot, Context context, long count)
	{
		final GearShop shop = context.gear();
		EconomyLedger.get().move(EconomyLedger.Move.ANCIENT_ADENA_IN, (bot.getTown() == null) ? MAMMON_LEDGER : bot.getTown(), SevenSignsRules.ANCIENT_ADENA, count, (shop == null) ? 0L : (count * shop.ancientAdenaPrice()));
	}

	/** What the server must learn of a bot's visit to its Dusk priestess (the manager writes it into the Seven Signs). */
	public interface SignsDesk
	{
		/**
		 * @param bot the bot
		 * @param blue blue stones it handed in
		 * @param green green stones
		 * @param red red stones
		 */
		void contributed(ColdBot bot, long blue, long green, long red);

		/** @param bot a bot that collected the Ancient Adena it was owed */
		void claimed(ColdBot bot);
	}

	/** The server's festival bonus for a member of a winning festival party (the bonus is the server's own, FestivalDirector submits the scores). */
	public interface FestivalDesk
	{
		/** @return the Ancient Adena the server would pay this bot's festival party share now, 0 when none (not taken out of the pool) */
		long pending(ColdBot bot);

		/** @return the share the server pays out and takes out of its pool ({@code SevenSignsFestival.distribAccumulatedBonus}) */
		long collect(ColdBot bot);

		/** Writes the bot's row now (a cold bot's; a live one is saved by the handoff). */
		void saved(ColdBot bot);
	}

	private static volatile SignsDesk _desk;
	private static volatile FestivalDesk _festivalDesk;

	/** @param desk the server's festival bonus, or null for none */
	public static void setFestivalDesk(FestivalDesk desk)
	{
		_festivalDesk = desk;
	}

	/** @return whether the validation period's festival bonus waits for this winning-side bot (once a cycle: a second claim would take another share) */
	private static boolean festivalPending(ColdBot bot, SevenSignsRules.State state)
	{
		final FestivalDesk desk = _festivalDesk;
		return (desk != null) && (state.period() == SevenSignsRules.PERIOD_SEAL_VALIDATION) && (state.winner() == bot.getSignsCabal()) && (bot.getFestivalPaid() != Math.max(1, state.cycle())) && (desk.pending(bot) > 0L);
	}

	/** @param desk where the priestess visits are written to the server's Seven Signs, or null for none */
	public static void setSignsDesk(SignsDesk desk)
	{
		_desk = desk;
	}

	private static long[] stonesOf(ColdBot bot)
	{
		final Map<Integer, Long> held = bot.getItems().held(); // bag and warehouse: the stones it keeps may have been stored
		return new long[] { held.getOrDefault(SevenSignsRules.STONE_BLUE, 0L), held.getOrDefault(SevenSignsRules.STONE_GREEN, 0L), held.getOrDefault(SevenSignsRules.STONE_RED, 0L) };
	}

	/**
	 * @return whether its priest has something for this member now: in the no-schedule mode any stones, traded for Ancient Adena at once (case 18 has no
	 *         period check on this server); on the weekly schedule stones it takes for score, or Ancient Adena to pay (the menus of DuskPriest.java:57-105)
	 */
	private static boolean priestWants(ColdBot bot, SevenSignsRules.State state)
	{
		final long[] have = stonesOf(bot);
		if (state.noSchedule())
		{
			return ((have[0] + have[1] + have[2]) > 0) || festivalPending(bot, state); // the day timers reach seal validation: a winner collects its festival bonus too
		}
		if (state.period() == SevenSignsRules.PERIOD_COMPETITION)
		{
			final long[] take = SevenSignsRules.contribute(bot.getSignsScore(), state.maxContribution(), have[0], have[1], have[2]);
			return (take[0] + take[1] + take[2]) > 0;
		}
		return (state.period() == SevenSignsRules.PERIOD_SEAL_VALIDATION) && (state.winner() == bot.getSignsCabal()) && (((have[0] + have[1] + have[2]) > 0) || (bot.getSignsOwed() >= SevenSignsRules.MIN_CLAIM) || festivalPending(bot, state));
	}

	/**
	 * A Dusk member with stones to hand in (or Ancient Adena to collect) walks to its priestess when this town has one, an errand like the grocer's.
	 * shortcut: a town without a priestess sends it nowhere (the stones wait for a visit to a town that has one), upgrade by a gatekeeper hop when the haul pays the fee.
	 * @return whether it set off
	 */
	private static boolean visitPriest(ColdBot bot, Town town, long now, Context context)
	{
		final SevenSignsRules.State state = signsState();
		final Point priest = (town == null) ? null : town.priestFor(bot.getSignsCabal());
		if ((priest == null) || (bot.getId() < 0) || !isMember(bot, state) || !priestWants(bot, state)) // a real player on autopilot trades its own stones
		{
			return false;
		}
		final Point from = point(bot);
		final long walk = TravelLeg.walk(from, priest, 0L, context.travel().moveSpeed()).durationMs();
		bot.setActivity(SIGNS_PRIEST);
		bot.setLeg(new TravelLeg(from, priest, now, now + walk + context.travel().errandStopMs()));
		return true;
	}

	/**
	 * At the priestess, as the server does it: in the competition period it takes every stone that fits under the contribution cap for score and puts the
	 * Ancient Adena they are worth on the member's account; in the validation period, for the winning side, it pays out that account (case 9) and exchanges
	 * the stones left for Ancient Adena at once (case 18). The Ancient Adena is a plain item in the bot's bag, the server's record is told through the {@link SignsDesk}.
	 */
	static void finishPriest(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final SevenSignsRules.State state = signsState();
		if (!isMember(bot, state) || !priestWants(bot, state))
		{
			return;
		}
		final long[] have = stonesOf(bot);
		final int[] ids = { SevenSignsRules.STONE_BLUE, SevenSignsRules.STONE_GREEN, SevenSignsRules.STONE_RED };
		final SignsDesk desk = _desk;
		final String priestName = (bot.getSignsCabal() == SevenSignsRules.CABAL_DAWN) ? "the Priest of Dawn" : "the Dusk priestess";
		if (state.noSchedule())
		{
			// No schedule: it trades its stones for Ancient Adena at once (case 18); handed in for score they would pay the same only if its side won, and add
			// bot score to the real competition. Without day timers their value counts for its side in the bots' Strife contest.
			collectFestival(bot, state, events);
			final long value = SevenSignsRules.stoneValue(have[0], have[1], have[2]);
			if (value > 0L)
			{
				for (int i = 0; i < ids.length; i++)
				{
					bot.getItems().remove(ids[i], have[i]);
				}
				bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, value);
				ledgerAncientAdena(bot, context, value);
				final StrifeContest contest = _contest;
				final boolean counts = state.manualCycle() && (contest != null);
				if (counts)
				{
					contest.add(bot.getSignsCabal(), bot.getId(), value);
				}
				events.add(new DecisionLog.Event(null, "Traded " + DecisionLog.num(have[0] + have[1] + have[2]) + " seal stones for " + DecisionLog.num(value) + " Ancient Adena at " + priestName + (counts ? (", " + value + " toward its side's Seal of Strife") : "")));
			}
		}
		else if (state.period() == SevenSignsRules.PERIOD_COMPETITION)
		{
			final long[] take = SevenSignsRules.contribute(bot.getSignsScore(), state.maxContribution(), have[0], have[1], have[2]);
			for (int i = 0; i < ids.length; i++)
			{
				bot.getItems().remove(ids[i], take[i]);
			}
			final int value = (int) Math.min(Integer.MAX_VALUE, SevenSignsRules.stoneValue(take[0], take[1], take[2])); // capped by the contribution limit
			bot.setSignsAccount(bot.getSignsScore() + value, bot.getSignsOwed() + value);
			if (desk != null)
			{
				desk.contributed(bot, take[0], take[1], take[2]);
			}
			events.add(new DecisionLog.Event(null, "Handed " + priestName + " " + DecisionLog.num(take[0] + take[1] + take[2]) + " seal stones: " + value + " score for its side, " + value + " Ancient Adena owed"));
		}
		else
		{
			final long owed = bot.getSignsOwed();
			if (owed >= SevenSignsRules.MIN_CLAIM)
			{
				bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, owed);
				ledgerAncientAdena(bot, context, owed);
				bot.setSignsAccount(bot.getSignsScore(), 0L);
				if (desk != null)
				{
					desk.claimed(bot);
				}
				events.add(new DecisionLog.Event(null, "Collected " + DecisionLog.num(owed) + " Ancient Adena for its seal stones from " + priestName));
			}
			collectFestival(bot, state, events);
			final long value = SevenSignsRules.stoneValue(have[0], have[1], have[2]);
			if (value > 0)
			{
				for (int i = 0; i < ids.length; i++)
				{
					bot.getItems().remove(ids[i], have[i]);
				}
				bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, value);
				ledgerAncientAdena(bot, context, value);
				events.add(new DecisionLog.Event(null, "Exchanged " + DecisionLog.num(have[0] + have[1] + have[2]) + " seal stones for " + DecisionLog.num(value) + " Ancient Adena at " + priestName));
			}
		}
		refreshWorth(bot, context);
	}

	/** A winning member's share of the period-end festival bonus (FestivalPayOnCompletion off), once a cycle, at its priest in seal validation. */
	private static void collectFestival(ColdBot bot, SevenSignsRules.State state, List<DecisionLog.Event> events)
	{
		if (!festivalPending(bot, state))
		{
			return;
		}
		final long bonus = _festivalDesk.collect(bot);
		bot.setFestivalPaid(state.cycle()); // once a cycle, whatever the server paid
		if (bonus > 0L)
		{
			bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, bonus);
			events.add(new DecisionLog.Event(null, "Collected " + DecisionLog.num(bonus) + " Ancient Adena, its share of the Festival of Darkness bonus"));
		}
		_festivalDesk.saved(bot); // the server's pool is down: the row says so now (with the Ancient Adena), or a restart would claim again
	}

	/** Where the Blacksmith and the Merchant of Mammon stand now, as the server spawned them. */
	public interface MammonDesk
	{
		/** @return where the Blacksmith of Mammon stands now, or null when he is not spawned */
		Point blacksmith();

		/** @return where the Merchant of Mammon stands now, or null when he is not spawned */
		Point merchant();

		/** @return the {@code StrictSevenSigns} setting */
		boolean strict();
	}

	private static volatile MammonDesk _mammon;

	/** @param desk where Mammon's two NPCs stand, or null when bots do not visit them (module.ini MammonVisits) */
	public static void setMammonDesk(MammonDesk desk)
	{
		_mammon = desk;
	}

	/**
	 * @param bot a bot
	 * @return where the Blacksmith of Mammon stands now when he is spawned and the server lets this bot talk to him ({@link MammonRules#mayUse}), else null;
	 *         never for a real player's character on autopilot, whose Ancient Adena and sealed gear are the player's own
	 */
	private static Point mammonSpot(ColdBot bot)
	{
		final MammonDesk desk = _mammon;
		final SevenSignsRules.State state = signsState();
		if ((desk == null) || (state == null) || (bot.getId() < 0))
		{
			return null;
		}
		final Point at = desk.blacksmith();
		return ((at != null) && MammonRules.mayUse(desk.strict(), state.winner(), state.gnosisOwner(), bot.getSignsCabal())) ? at : null;
	}

	/**
	 * The unsealing this bot would do next with {@code aaLeft} Ancient Adena: of the sealed pieces it holds (in its bag or worn: crafted A and S armor comes
	 * sealed) that the Blacksmith's multisell takes, those it can pay for and that pay ({@link MammonRules#pays}: wearing the unsealed piece gains by the gear
	 * valuation and the cost is within its gear budget), the one that gains the most (the cheaper on a tie). A worn piece is unsealed only into a piece it
	 * would put on in its place (never into gloves of another armor type, which would leave the slot empty); it is ranked by what the product adds to the slot
	 * as it stands ({@link #wornUnsealRank}); one that adds nothing is left sealed, unless it is of the worn chest's set ({@link #ofWornSet}), which counts as
	 * an upgrade for the budget test once that chest is unsealed or its own unsealing comes first ({@link #chestUnsealing}).
	 */
	private static MammonRules.Unseal nextUnseal(ColdBot bot, Context context, long aaLeft)
	{
		return nextUnseal(bot, context, aaLeft, Map.of());
	}

	/**
	 * @return the unsealings the Blacksmith would do for it, in order, worked out as if it could already pay ({@link #nextUnseal}), while it could reach him
	 *         ({@link #reachable}), else none: what {@link #keep} holds back for them
	 */
	private static List<MammonRules.Unseal> plannedUnseals(ColdBot bot, Context context)
	{
		final List<MammonRules.Unseal> plan = new ArrayList<>();
		if (!reachable(bot, context, LivingClock.now()))
		{
			return plan;
		}
		final Map<Integer, Integer> planned = new HashMap<>();
		for (MammonRules.Unseal unseal = nextUnseal(bot, context, Long.MAX_VALUE, planned); unseal != null; unseal = nextUnseal(bot, context, Long.MAX_VALUE, planned))
		{
			plan.add(unseal);
			planned.merge(unseal.sealedId(), 1, Integer::sum);
		}
		return plan;
	}

	/**
	 * @return the Ancient Adena it holds above what its planned unsealings take ({@link #plannedUnseals}): the unsealings come first, so a Mammon dual made in
	 *         town before the trip to him only ever spends this
	 */
	private static long freeAncientAdena(ColdBot bot, Context context)
	{
		final long reserve = plannedUnseals(bot, context).stream().mapToLong(MammonRules.Unseal::ancientAdena).sum();
		return Math.max(0L, bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) - reserve);
	}

	/** @param planned sealed pieces (item id to how many) already set aside by the plan, which are not offered again */
	private static MammonRules.Unseal nextUnseal(ColdBot bot, Context context, long aaLeft, Map<Integer, Integer> planned)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || (context.storage() == null))
		{
			return null;
		}
		final Map<Integer, Long> held = bot.getItems().held();
		final Map<LivingGear.Slot, Integer> worn = gearOf(bot);
		final long aaPrice = shop.ancientAdenaPrice();
		MammonRules.Unseal best = null;
		int bestGain = 0;
		for (MammonRules.Unseal unseal : shop.unseals())
		{
			final long inBag = held.getOrDefault(unseal.sealedId(), 0L);
			final int set = planned.getOrDefault(unseal.sealedId(), 0);
			final boolean fromBag = inBag > set; // the bag's copies go first, then the worn ones
			if ((!fromBag && ((inBag + Collections.frequency(worn.values(), unseal.sealedId())) <= set)) || !MammonRules.canAfford(aaLeft, unseal.ancientAdena()))
			{
				continue;
			}
			final LivingGear.Piece product = shop.items().piece(unseal.productId());
			if ((product == null) || !shop.bodyCanEquip(unseal.productId()))
			{
				continue; // a piece the body cannot put on is no upgrade: the Ancient Adena is not spent on it, cold or hot
			}
			final LivingGear.Piece sealed = shop.items().piece(unseal.sealedId());
			final long sealedSell = (sealed == null) ? 0L : sealed.sellPrice();
			if (!fromBag && (wornUnsealGain(bot, unseal, context) <= 0))
			{
				continue; // it would not put the product on in the sealed piece's place (gloves for another armor type): its slot would go empty
			}
			// A worn piece is ranked by what the product adds to the slot as it stands (0 for the same stats, more when it completes the chest's set),
			// so a bag piece that gains more goes first. A worn piece of the worn chest's set (or that chest), as when a sealed set is unsealed piece by
			// piece, counts as an upgrade for the budget test though the slot gains nothing yet (the set bonus); any other worn piece that adds nothing
			// is left sealed, so no Ancient Adena is spent or kept for it.
			final int gain = fromBag ? wearGain(bot, unseal.productId(), context) : wornUnsealRank(bot, unseal, context);
			final int worth = (fromBag || !ofWornSet(bot, unseal, context) || !chestUnsealing(bot, unseal, context, planned)) ? gain : Math.max(1, gain);
			if (!fromBag && (worth <= 0))
			{
				continue;
			}
			final long budget = rawUpgradeBudget(bot, bot.getAdena() + (unseal.ancientAdena() * aaPrice) + sealedSell, context);
			if (!MammonRules.pays(worth, unseal.ancientAdena(), aaPrice, sealedSell, product.sellPrice(), budget))
			{
				continue;
			}
			if ((best == null) || (gain > bestGain) || ((gain == bestGain) && (unseal.ancientAdena() < best.ancientAdena())))
			{
				best = unseal;
				bestGain = gain;
			}
		}
		return best;
	}

	/** @return how much the unsealed piece beats the gear a bot wears with the sealed one taken off (the unsealed one goes in its place), 0 when it would not put it on */
	private static int wornUnsealGain(ColdBot bot, MammonRules.Unseal unseal, Context context)
	{
		final GearShop shop = context.gear();
		final LivingGear.Piece product = shop.items().piece(unseal.productId());
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		if ((product == null) || (bot.getGear() == null) || !shop.wearable(unseal.productId()) || !gear.values().remove(Integer.valueOf(unseal.sealedId())))
		{
			return 0;
		}
		final List<LivingGear.Change> worn = wearDrops(bot, shop, gear, List.of(product));
		return worn.isEmpty() ? 0 : Math.max(0, worn.get(0).gain());
	}

	/**
	 * @return whether the unsealed piece is the chest of an armor set the bot wears, or a piece of it: the worn chest's set, or, for a sealed chest, the set
	 *         of the chest Mammon unseals it into (a sealed set worn and unsealed piece by piece)
	 */
	private static boolean ofWornSet(ColdBot bot, MammonRules.Unseal unseal, Context context)
	{
		final GearShop shop = context.gear();
		final Integer chest = gearOf(bot).get(LivingGear.Slot.CHEST);
		if (chest == null)
		{
			return false;
		}
		final List<Integer> heads = new ArrayList<>(List.of(chest));
		for (MammonRules.Unseal other : shop.unseals())
		{
			if (other.sealedId() == chest)
			{
				heads.add(other.productId());
			}
		}
		for (int head : heads)
		{
			if (shop.items().setChest(head) && ((head == unseal.productId()) || shop.items().inSet(head, unseal.productId())))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * @return whether a worn piece of the worn set may count the set bonus ({@link #ofWornSet}): it is the worn chest itself, or that chest is already
	 *         unsealed, or its unsealing is planned; else a sealed chest that stays sealed would have its pieces unsealed for nothing
	 */
	private static boolean chestUnsealing(ColdBot bot, MammonRules.Unseal unseal, Context context, Map<Integer, Integer> planned)
	{
		final Integer chest = gearOf(bot).get(LivingGear.Slot.CHEST);
		if ((chest == null) || (unseal.sealedId() == chest) || (planned.getOrDefault(chest, 0) > 0))
		{
			return true;
		}
		for (MammonRules.Unseal other : context.gear().unseals())
		{
			if (other.sealedId() == chest)
			{
				return false; // the chest is sealed and not (yet) planned
			}
		}
		return true;
	}

	/** @return how much the unsealed piece adds to the slot the sealed one fills, as the slot stands (0 or more; the stats are the same, a completed set counts) */
	private static int wornUnsealRank(ColdBot bot, MammonRules.Unseal unseal, Context context)
	{
		final GearShop shop = context.gear();
		final LivingGear.Piece product = shop.items().piece(unseal.productId());
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		for (Map.Entry<LivingGear.Slot, Integer> worn : gear.entrySet())
		{
			if ((product != null) && (worn.getValue() == unseal.sealedId()))
			{
				return Math.max(0, LivingGear.gain(gear, worn.getKey(), product, fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel()), shop.items()));
			}
		}
		return 0;
	}

	/** @return whether it took a worn copy of the piece off into its bag (the unsealing takes it from there; the unsealed piece is put on after) */
	private static boolean takeOff(ColdBot bot, int itemId, GearShop shop)
	{
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		if ((bot.getGear() == null) || !gear.values().remove(Integer.valueOf(itemId)))
		{
			return false;
		}
		setGear(bot, gear, shop);
		bot.getItems().takeIn(itemId, 1L);
		return true;
	}

	/** Where to go to use the Blacksmith: his spot and the dungeon it lies in. */
	private record MammonTrip(Point at, Zone zone)
	{
	}

	/** @return the trip this bot would make to the Blacksmith now (he is spawned, the bot may use him and has a piece to unseal and the Ancient Adena for it), else null */
	private static MammonTrip mammonTrip(ColdBot bot, Context context)
	{
		final Point at = mammonSpot(bot);
		if (at == null)
		{
			return null;
		}
		final ZoneCatalog.Island island = context.catalog().islandAt(at);
		final Zone zone = (island == null) ? null : context.catalog().zone(island.name());
		if ((zone == null) || !zone.isSevenSigns() || (nextUnseal(bot, context, bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L)) == null))
		{
			return null;
		}
		return new MammonTrip(at, zone);
	}

	/** @return the way from this town to the dungeon where the Blacksmith stands, when the bot has a trip, may enter, suits the dungeon and can pay the gatekeeper, else null */
	private static ZoneChooser.Choice mammonWay(ColdBot bot, Town town, long now, Context context)
	{
		final MammonTrip trip = mammonTrip(bot, context);
		return (trip == null) ? null : mammonRoute(bot, trip, town, now, context);
	}

	/** @return the way to the trip's dungeon from a town, or null when the bot may not enter it, does not suit it, avoids it, or cannot pay the gatekeeper */
	private static ZoneChooser.Choice mammonRoute(ColdBot bot, MammonTrip trip, Town town, long now, Context context)
	{
		if ((town == null) || !mayEnter(bot, trip.zone()) || !trip.zone().suits(bot.getLevel()) || bot.getRisk().avoids(trip.zone().name(), now))
		{
			return null;
		}
		final ZoneChooser.Choice way = ZoneChooser.route(trip.zone(), town, context.catalog(), freeTeleport(bot, context));
		return ((way != null) && (way.fee() <= bot.getAdena())) ? way : null;
	}

	/**
	 * @return whether the bot could go to the Blacksmith now if it held the Ancient Adena: he is spawned and it may use him, and from its town (or the one nearest
	 *         where it stands) it may enter his dungeon, suits it and can pay the way. What the bot keeps for an unsealing it could not make is sold instead.
	 */
	private static boolean reachable(ColdBot bot, Context context, long now)
	{
		final Point at = mammonSpot(bot);
		if (at == null)
		{
			return false;
		}
		final ZoneCatalog.Island island = context.catalog().islandAt(at);
		final Zone zone = (island == null) ? null : context.catalog().zone(island.name());
		if ((zone == null) || !zone.isSevenSigns())
		{
			return false;
		}
		final Town town = (bot.getTown() != null) ? context.catalog().town(bot.getTown()) : context.catalog().nearestTown(point(bot));
		return mammonRoute(bot, new MammonTrip(at, zone), town, now, context) != null;
	}

	/** The ledger's place for what happens at Mammon (the bot is in a dungeon, not a town). */
	private static final String MAMMON_LEDGER = "Mammon";

	/** How near his real spot (units) a bot must stand for the exchange: the walk ends on it, a live body within {@code ARRIVE_RANGE} of it. */
	private static final double MAMMON_REACH = 1000.0;

	/**
	 * @return whether a bot on its way to the Blacksmith has lost him: he despawned, moved to another dungeon or spot, or the bot can no longer pay or use him
	 * @param bot a bot with the {@link #MAMMON} activity
	 */
	public static boolean mammonGone(ColdBot bot, Context context)
	{
		final MammonTrip trip = mammonTrip(bot, context);
		return (trip == null) || !trip.zone().name().equals(bot.getZone()) || (bot.getLeg() == null) || (bot.getLeg().to().distance(trip.at()) > MAMMON_REACH);
	}

	/**
	 * A bot that has just reached the dungeon where the Blacksmith stands, with a piece to unseal, walks to him from where it arrived (the walk is timed from his real spot).
	 * shortcut: a bot already hunting in a dungeon when he moves in does not notice until its next arrival there, upgrade by looking each hunting hour.
	 * @return whether it set off
	 */
	private static boolean startMammon(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final MammonTrip trip = mammonTrip(bot, context);
		if ((trip == null) || !trip.zone().name().equals(bot.getZone()))
		{
			return false;
		}
		final TravelLeg walk = TravelLeg.walk(point(bot), trip.at(), now, context.travel().moveSpeed());
		bot.setActivity(MAMMON);
		bot.setLeg(walk);
		events.add(new DecisionLog.Event(null, "Sets off for the Blacksmith of Mammon in " + trip.zone().name() + " (about " + minutes(walk.durationMs()) + ") with " + DecisionLog.num(bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L)) + " Ancient Adena to unseal gear"));
		return true;
	}

	/**
	 * At the Blacksmith: the server's multisell entry takes the sealed piece and its Ancient Adena and gives the unsealed piece, for as many as it can pay and
	 * that pay. A worn sealed piece is taken off into the bag just before its exchange and the unsealed piece put on after it ({@link #wearSaved}): a live body
	 * swaps the one for the other when the row's gear changes, so nothing is made twice. The costs are taken first; the one exchange is done in the row, for a live bot as well (a hot bot's bag is its row, as at the priest), so a handoff
	 * cannot do it twice. If he has moved on in the hour it took to get there, it keeps its Ancient Adena and the sealed gear and goes on hunting.
	 */
	private static void finishMammon(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		bot.setLeg(null);
		bot.setActivity(HUNTING);
		final MammonTrip trip = mammonTrip(bot, context);
		if ((trip == null) || !trip.zone().name().equals(bot.getZone()) || (point(bot).distance(trip.at()) > MAMMON_REACH))
		{
			events.add(new DecisionLog.Event(null, "The Blacksmith of Mammon was not where it went in " + bot.getZone() + " any more (he moves every hour); keeps its Ancient Adena and sealed gear"));
			return;
		}
		final GearShop shop = context.gear();
		final long aaPrice = shop.ancientAdenaPrice();
		boolean any = false;
		for (MammonRules.Unseal unseal = nextUnseal(bot, context, bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L)); unseal != null; unseal = nextUnseal(bot, context, bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L)))
		{
			if (!bot.getItems().remove(SevenSignsRules.ANCIENT_ADENA, unseal.ancientAdena()))
			{
				break;
			}
			if (((bot.getItems().held().getOrDefault(unseal.sealedId(), 0L) <= 0L) && !takeOff(bot, unseal.sealedId(), shop)) || !bot.getItems().remove(unseal.sealedId(), 1L))
			{
				bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, unseal.ancientAdena()); // not held after all: nothing is taken
				break;
			}
			bot.getItems().takeIn(unseal.productId(), 1L);
			EconomyLedger.get().move(EconomyLedger.Move.UNSEALED, MAMMON_LEDGER, unseal.sealedId(), 1L, unseal.ancientAdena() * aaPrice);
			final LivingGear.Piece product = shop.items().piece(unseal.productId());
			events.add(new DecisionLog.Event(null, "Had the Blacksmith of Mammon unseal " + ((product == null) ? ("item " + unseal.productId()) : product.name()) + " for " + DecisionLog.num(unseal.ancientAdena()) + " Ancient Adena"));
			wearSaved(bot, context, events);
			any = true;
		}
		if (any)
		{
			refreshWorth(bot, context);
		}
	}

	/**
	 * The Merchant of Mammon, seen from a town visit (before the loot is sold): a bot with the Ancient Adena for his cheapest good looks at what he sells. It buys
	 * only what the bot economy already wants, below the market price ({@link MammonRules#merchantBuys}); nothing he sells qualifies at this server's prices, and the
	 * log says so.
	 * shortcut: the trip to the Merchant is not built; if a good ever qualifies the log says it would buy it, and nothing is bought, upgrade by a Necropolis trip like the Blacksmith's.
	 */
	private static void lookAtMerchantOfMammon(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final MammonDesk desk = _mammon;
		final GearShop shop = context.gear();
		final SevenSignsRules.State state = signsState();
		if ((desk == null) || (shop == null) || (state == null) || (bot.getId() < 0) || (desk.merchant() == null) || !MammonRules.mayUse(desk.strict(), state.winner(), state.avariceOwner(), bot.getSignsCabal()))
		{
			return;
		}
		final long aa = bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L);
		final long aaPrice = shop.ancientAdenaPrice();
		boolean affordable = false;
		for (MammonRules.Good good : shop.merchantGoods())
		{
			if (!MammonRules.canAfford(aa, good.ancientAdena()))
			{
				continue;
			}
			affordable = true;
			final LivingGear.Piece piece = shop.items().piece(good.productId());
			final boolean wanted = shop.mammonWanted(good.productId()) || ((piece != null) && (wearGain(bot, good.productId(), context) > 0));
			if (MammonRules.merchantBuys(wanted, good.ancientAdena(), aaPrice, good.extra(), good.market()))
			{
				events.add(new DecisionLog.Event("mammon-merchant", "Could buy " + good.name() + " from the Merchant of Mammon for " + DecisionLog.num(good.ancientAdena()) + " Ancient Adena, but the trip to him is not built"));
				return;
			}
		}
		if (affordable)
		{
			events.add(new DecisionLog.Event("mammon-merchant", "Skips the Merchant of Mammon: nothing he sells that it can pay for in Ancient Adena is something the bot economy buys at under its market price"));
		}
	}

	/**
	 * The server put a live bot's body out of its dungeon (its own ejection at a period change, a tie at the results included): the row goes to
	 * the nearest town as the body did.
	 */
	public static void ejected(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final Zone zone = context.catalog().zone(bot.getZone());
		if ((zone != null) && zone.isSevenSigns())
		{
			thrownOut(bot, zone, now, context, events);
		}
	}

	/** The server threw the bot out of its dungeon (a period began that shuts its side out): it stands in the nearest town. */
	private static void thrownOut(ColdBot bot, Zone zone, long now, Context context, List<DecisionLog.Event> events)
	{
		sentBack(bot, zone, "the server teleported it to ", now, context, events);
	}

	private static void sentBack(ColdBot bot, Zone zone, String how, long now, Context context, List<DecisionLog.Event> events)
	{
		final Town town = townFor(bot, zone, context.catalog());
		if (town == null)
		{
			return;
		}
		events.add(new DecisionLog.Event(null, "The Seven Signs shut its side out of " + zone.name() + ": " + how + town.name()));
		bot.setTown(town.name());
		moveTo(bot, town.arrival());
		arriveInTown(bot, now, context, events, false);
	}

	/** Picks the next zone and the way there, pays for it and sets off; or waits in town when it cannot afford one. */
	private static void leaveTown(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final ZoneCatalog catalog = context.catalog();
		final Town town = catalog.town(bot.getTown());
		if (town == null)
		{
			bot.setLeg(null);
			bot.setActivity(HUNTING);
			return;
		}
		// Its off-hours (DowntimePercent): every way out of town comes through here, so it stays and hangs out until they end.
		// A cursed weapon's bearer takes none.
		final long offUntil = ((bot.getParty() == 0L) && !bearsCursed(bot)) ? offDutyUntil(bot, now) : 0L;
		if (offUntil > now)
		{
			bot.setActivity(AFK);
			bot.setLeg(TravelLeg.stay(point(bot), now, offUntil - now));
			events.add(new DecisionLog.Event(null, (logsOff(bot.getId(), now) ? ("Logs off in " + town.name() + " for its off-hours (about ") : ("Hangs out in " + town.name() + " for its off-hours (about ")) + minutes(offUntil - now) + ")"));
			return;
		}
		final Zone current = catalog.zone(bot.getZone());
		joinSide(bot, town, context, events);
		final long budget = SupplyPlanner.spendable(bot.getAdena(), context.supply().reserveFloor());
		final ZoneChooser.Situation situation = situation(bot, current, town, budget, now, context);
		final ZoneChooser.Choice questWay = questWay(bot, town, now, context);
		final ZoneChooser.Choice mammonWay = (questWay != null) ? null : mammonWay(bot, town, now, context);
		ZoneChooser.Choice choice = (questWay != null) ? questWay : ((mammonWay != null) ? mammonWay : ZoneChooser.choose(situation, catalog, context.random()));
		if ((questWay == null) && (mammonWay == null))
		{
			final ZoneChooser.Choice planned = plannedMove(bot, town, situation, catalog, events);
			if (planned != null)
			{
				choice = planned;
			}
		}
		if ((choice == null) && (current != null))
		{
			// Nothing better it can afford: go back to where it was, even if it no longer fits perfectly.
			final ZoneChooser.Choice back = ZoneChooser.route(current, town, catalog, situation.freeTeleport());
			// Not to a zone it has outgrown: a fitting zone on foot comes first (below), and the old one is the last resort.
			final boolean outgrown = bot.getLevel() > current.lastLevel();
			if ((back != null) && !outgrown && (back.fee() <= bot.getAdena()) && !situation.cannotReturnFrom(current, catalog) && !situation.avoids(current) && !situation.shut(current))
			{
				choice = back;
			}
		}
		boolean broke = false;
		if (choice == null)
		{
			// Too poor for any gatekeeper: it walks to the nearest zone that fits, however far, as a broke player does,
			// rather than wait in a town where it earns nothing.
			choice = ZoneChooser.walkFallback(situation, catalog);
			broke = choice != null;
		}
		if ((choice == null) && (current != null))
		{
			// Nothing on foot either: the zone it has outgrown beats waiting in town where it earns nothing.
			final ZoneChooser.Choice back = ZoneChooser.route(current, town, catalog, situation.freeTeleport());
			if ((back != null) && (back.fee() <= bot.getAdena()) && !situation.cannotReturnFrom(current, catalog) && !situation.avoids(current) && !situation.shut(current))
			{
				choice = back;
			}
		}
		if (choice == null)
		{
			bot.setActivity(IN_TOWN);
			bot.setLeg(TravelLeg.stay(point(bot), now, context.travel().retryMs()));
			final boolean allAvoided = catalog.zones().stream().anyMatch(z -> !z.isStarter() && z.suits(bot.getLevel())) && catalog.zones().stream().noneMatch(z -> !z.isStarter() && z.suits(bot.getLevel()) && !situation.avoids(z));
			events.add(new DecisionLog.Event("stuck-" + town.name(), allAvoided ? ("Waits in " + town.name() + ": every zone that fits is avoided for now") : ("Cannot afford the way to a zone that fits from " + town.name() + " yet. Waits in town")));
			return;
		}

		choice = priestHop(bot, choice, town, context);
		bot.setAdena(Math.max(0L, bot.getAdena() - choice.fee()));
		EconomyLedger.get().money(EconomyLedger.Flow.TELEPORTS, bot, town.name(), choice.fee());
		final Zone zone = choice.zone();
		final Point spot = zone.spots().get(context.random().nextInt(zone.spots().size()));
		final String change = ((current == null) || !current.name().equals(zone.name())) ? "Moving on to " : "Back to ";
		final Point start;
		boolean flies = false;
		switch (choice.way())
		{
			case GATEKEEPER:
			{
				start = choice.arrival();
				events.add(new DecisionLog.Event(null, change + zone.name() + zone.levelsText() + ((choice.fee() > 0) ? (". Paid the " + town.name() + " gatekeeper " + DecisionLog.num(choice.fee()) + " adena") : (" by the " + town.name() + " gatekeeper, free at its level"))));
				break;
			}
			case ENTRANCE:
			{
				final boolean here = town.name().equals(choice.viaTown());
				start = here ? point(bot) : choice.arrival();
				events.add(new DecisionLog.Event(null, change + zone.name() + " (levels " + zone.minLevel() + " to " + zone.maxLevel() + "), on foot to its Dungeon Gatekeeper" + (here ? "" : (" from " + choice.viaTown() + " by gatekeeper" + ((choice.fee() > 0) ? (", " + DecisionLog.num(choice.fee()) + " adena") : "")))));
				break;
			}
			case PRIEST:
			{
				start = choice.arrival();
				final long cost = priestPrice(bot, zone.teleportFrom(town.name()));
				bot.getItems().remove(SevenSignsRules.ANCIENT_ADENA, cost);
				events.add(new DecisionLog.Event(null, change + zone.name() + " (levels " + zone.minLevel() + " to " + zone.maxLevel() + "), by the Dusk priestess' hunting-grounds hop in " + town.name() + " for " + DecisionLog.num(cost) + " Ancient Adena, then on foot to its Dungeon Gatekeeper"));
				break;
			}
			case HOP:
			{
				start = choice.arrival();
				events.add(new DecisionLog.Event(null, change + zone.name() + zone.levelsText() + " by gatekeeper through " + choice.viaTown() + ((choice.fee() > 0) ? (", " + DecisionLog.num(choice.fee()) + " adena in fees") : ", free at its level")));
				break;
			}
			default:
			{
				start = point(bot); // sets off on foot from where it finished its errands
				// A castle lord sometimes rents a wyvern for a trip on foot from its castle town. A hot lord rents it at the Wyvern Manager itself (HotColdHandoff.step, the same way out), the script takes the crystals and the capture reads them back.
				flies = !bot.isHotLock() && wantsWyvern(bot, town.name(), context.random(), bot.getItems().held().getOrDefault(BotMounts.WYVERN_CRYSTAL, 0L));
				if (flies)
				{
					bot.getItems().remove(BotMounts.WYVERN_CRYSTAL, BotMounts.WYVERN_FEE); // paid up front
					EconomyLedger.get().move(EconomyLedger.Move.WYVERN_RIDES, town.name(), BotMounts.WYVERN_CRYSTAL, BotMounts.WYVERN_FEE, 0L);
				}
				events.add(new DecisionLog.Event(null, change + zone.name() + zone.levelsText() + " " + (flies ? ("on a wyvern from the " + town.name() + " castle (paid " + BotMounts.WYVERN_FEE + " B-grade crystals)") : (rides(bot, context.travel().moveSpeed()) ? "riding its strider" : "on foot")) + (broke ? ", as it cannot afford a gatekeeper" : "")));
				break;
			}
		}
		moveTo(bot, start);
		countMove(context.occupancy(), bot.getZone(), zone.name());
		bot.setWalkedFrom((choice.way() == ZoneChooser.Way.WALK) ? town.name() : null); // only a trip on foot can be turned into fishing by the town
		bot.setZone(zone.name()); // also drops its planned move
		bot.setTown(null);
		final boolean toGate = (choice.way() == ZoneChooser.Way.ENTRANCE) || (choice.way() == ZoneChooser.Way.PRIEST);
		bot.setActivity(toGate ? TO_ENTRANCE : TO_ZONE);
		bot.setLeg(TravelLeg.walk(start, toGate ? zone.entrance().gate() : spot, now, flies ? BotMounts.WYVERN_SPEED : travelSpeed(bot, context.travel().moveSpeed())));
		bot.setFlightEnd(flies ? bot.getLeg().endAt() : 0L);
	}

	/**
	 * @return the Ancient Adena the priestess' hunting-grounds hop costs this bot: the cheaper price for a Gnosis member of the winning side in the
	 *         validation period (HuntingGroundsTeleport.java, the {@code check} that picks low_ or hg_), else the ordinary one
	 */
	private static long priestPrice(ColdBot bot, ZoneCatalog.Teleport hop)
	{
		final SevenSignsRules.State state = signsState();
		final boolean low = (state != null) && (state.period() == SevenSignsRules.PERIOD_SEAL_VALIDATION) && (state.gnosisOwner() == bot.getSignsCabal()) && (bot.getSignsSeal() == SevenSignsRules.SEAL_GNOSIS);
		return low ? hop.ancientLow() : hop.ancient();
	}

	/**
	 * A member holding the Ancient Adena takes its priest's hop in this town (SignsPriest.java:696, case 11; the Priest of Dawn and the Dusk priestess of a
	 * town share one list in HuntingGroundsTeleport) instead of the gatekeeper's way
	 * when it lands it nearer the Dungeon Gatekeeper than the walk from where the gatekeeper's way leaves it.
	 * shortcut: the walk to its priest inside the town takes no time, like the other priest visit; upgrade by walking to {@code town.priestFor(side)} first.
	 */
	private static ZoneChooser.Choice priestHop(ColdBot bot, ZoneChooser.Choice choice, Town town, Context context)
	{
		final Zone zone = choice.zone();
		final ZoneCatalog.Teleport hop = (choice.way() == ZoneChooser.Way.ENTRANCE) ? zone.teleportFrom(town.name()) : null;
		if ((hop == null) || (town.priestFor(bot.getSignsCabal()) == null) || !isMember(bot, signsState()) || (bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) < priestPrice(bot, hop)))
		{
			return choice;
		}
		final Point gate = zone.entrance().gate();
		final Point gatekeeperStart = town.name().equals(choice.viaTown()) ? point(bot) : choice.arrival();
		return (hop.arrival().distance(gate) < gatekeeperStart.distance(gate)) ? new ZoneChooser.Choice(zone, ZoneChooser.Way.PRIEST, null, 0L, hop.arrival()) : choice;
	}

	/**
	 * At the Dungeon Gatekeeper: his teleport is free (DungeonGatekeeper.java doTeleport) when the Seven Signs let the bot in
	 * ({@link SevenSignsRules#mayBeIn}), and it lands inside the dungeon and walks to its spot; else he turns it away (cata_no and necro_no) and it
	 * goes back to the nearest town.
	 */
	private static void enterDungeon(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final Zone zone = context.catalog().zone(bot.getZone());
		if ((zone == null) || (zone.entrance() == null))
		{
			bot.setLeg(null);
			bot.setActivity(HUNTING);
			return;
		}
		if (!mayEnter(bot, zone))
		{
			sentBack(bot, zone, "the Dungeon Gatekeeper turned it away and it went back to ", now, context, events);
			return;
		}
		final Point spot = zone.spots().get(context.random().nextInt(zone.spots().size()));
		moveTo(bot, zone.entrance().landing());
		bot.setActivity(TO_ZONE);
		bot.setLeg(TravelLeg.walk(zone.entrance().landing(), spot, now, context.travel().moveSpeed()));
		events.add(new DecisionLog.Event(null, "The Dungeon Gatekeeper let it into " + zone.name()));
	}

	/**
	 * A cold lord that paid for a flight goes hot before it lands: the live character rides its strider on from where it stands, so the fee goes back to its bag.
	 * @return whether it was refunded
	 */
	public static boolean refundFlight(ColdBot bot, long now)
	{
		if ((bot.getFlightEnd() <= now) || !TO_ZONE.equals(bot.getActivity()))
		{
			bot.setFlightEnd(0L);
			return false;
		}
		bot.setFlightEnd(0L);
		bot.getItems().takeIn(BotMounts.WYVERN_CRYSTAL, BotMounts.WYVERN_FEE);
		EconomyLedger.get().move(EconomyLedger.Move.WYVERN_REFUNDS, bot.getTown(), BotMounts.WYVERN_CRYSTAL, BotMounts.WYVERN_FEE, 0L);
		return true;
	}

	/**
	 * Moves a bot from one zone to another in this tick's head counts at once, so bots leaving town in the same tick see
	 * it and do not all pick the same zone past its limit.
	 */
	private static void countMove(Map<String, Integer> occupancy, String from, String to)
	{
		if ((occupancy == null) || to.equals(from))
		{
			return;
		}
		if (from != null)
		{
			occupancy.computeIfPresent(from, (name, count) -> (count > 1) ? (count - 1) : null);
		}
		occupancy.merge(to, 1, Integer::sum);
	}

	// After a visit, an upgrade alone does not send it back to town before it has hunted this long.
	public static final long GEAR_TRIP_GAP_MS = 20 * 60_000L;
	// A piece for an empty slot is worth a trip of its own only when it costs at least this much more than the trip.
	public static final long EMPTY_SLOT_TRIP_MIN = 1000L;
	// Shopping rounds per visit: each spends what the pieces it replaced sold for in the round before.
	private static final int GEAR_SHOP_PASSES = 4;

	/**
	 * Why this bot wants to go to town for gear, for the planner: a good upgrade it can afford there (the first in shop
	 * order), or, when it cannot afford one yet, what it is saving up for.
	 * @return the reason (null when there is nothing good to buy), the blocker (null when it can go) and a key
	 */
	private static String[] gearErrand(ColdBot bot, Town town, Context context, long now)
	{
		final String[] errand = gearErrand(bot, town, context);
		// Gear alone is not worth a trip right after one: it hunts a while first, like a player who just shopped. (Any
		// other errand still takes it to town, and it buys the gear then.)
		final long since = now - bot.getShoppedAt();
		if ((errand[0] != null) && (errand[1] == null) && (bot.getShoppedAt() > 0) && (since >= 0) && (since < GEAR_TRIP_GAP_MS))
		{
			errand[1] = "it shopped " + minutes(since) + " ago and hunts " + minutes(GEAR_TRIP_GAP_MS) + " between gear trips";
		}
		return errand;
	}

	/**
	 * @return whether the gatekeepers teleport this bot for free: its own level (not the lower one it hunts at while avoiding a
	 *         zone) is at or below the server's MaxFreeTeleportLevel, as for a player
	 */
	static boolean freeTeleport(ColdBot bot, Context context)
	{
		final int limit = context.travel().freeTeleportLevel();
		return (limit > 0) && (bot.getLevel() <= limit);
	}

	/** @return the gatekeeper fee from this town back to the bot's zone (0 on foot or when it has no zone) */
	private static long feeBack(ColdBot bot, Town town, Context context)
	{
		final Zone zone = context.catalog().zone(bot.getZone());
		final ZoneChooser.Choice back = (zone == null) ? null : ZoneChooser.route(zone, town, context.catalog(), freeTeleport(bot, context));
		return (back == null) ? 0L : Math.max(0L, back.fee());
	}

	/** The level a fighter learns Dual Weapon Mastery (the second class change), and C grade dual swords open up. */
	private static final int DUAL_WEAPON_LEVEL = 40;

	/**
	 * What a bot shops for: the gear of the class its path ends in, and for a tank a stable 50/50 roll between a
	 * one-handed sword and a one-handed blunt weapon (the Palus Knight line always takes the sword). A bot bound for dual
	 * swords has none to buy before it learns Dual Weapon Mastery at the second class change, so until then it carries a
	 * one-handed weapon and a shield: a Human fighter rolls sword or blunt like a tank, a dark elf takes the sword.
	 * @param shop the shop
	 * @param classId the bot's class
	 * @param botId the bot's id
	 * @param level the bot's level
	 * @return what it wears
	 */
	public static LivingGear.Fit fitOf(GearShop shop, int classId, long botId, int level)
	{
		return HELD_GEAR.contains(botId) ? LivingGear.HELD : classFit(shop, classId, botId, level);
	}

	/** Bots whose gear is held for a test (the test-gear module): they keep what they wear until released. Not saved. */
	private static final Set<Long> HELD_GEAR = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/**
	 * Holds or releases a bot's gear for a test: while held, every gear rule sees {@link LivingGear#HELD}, so the bot buys,
	 * puts on and wishes for nothing; drops still go to its bag to be sold.
	 * @param botId the bot
	 * @param hold true to hold, false to release
	 */
	public static void holdGear(long botId, boolean hold)
	{
		if (hold)
		{
			HELD_GEAR.add(botId);
		}
		else
		{
			HELD_GEAR.remove(botId);
		}
	}

	/** @return how many bots have their gear held */
	public static int heldGear()
	{
		return HELD_GEAR.size();
	}

	/**
	 * What the class wears, ignoring a test hold (see {@link #fitOf}).
	 * @param shop the shop
	 * @param classId the bot's class
	 * @param botId the bot's id
	 * @param level the bot's level
	 * @return what it wears
	 */
	public static LivingGear.Fit classFit(GearShop shop, int classId, long botId, int level)
	{
		final int gearClass = ClassPath.gearClass(classId, botId);
		LivingGear.Fit fit = shop.fit(gearClass);
		final boolean early = ClassPath.dualWielder(gearClass) && (level < DUAL_WEAPON_LEVEL);
		if (early)
		{
			fit = new LivingGear.Fit(fit.armor(), Set.of("SWORD"), false, true, 1);
		}
		final boolean rolls = ClassPath.tank(gearClass) || (early && (gearClass == ClassPath.DUELIST));
		if (!rolls || ((Long.hashCode(botId * 0x9E3779B97F4A7C15L >>> 17) & 1) == 0))
		{
			return fit;
		}
		return new LivingGear.Fit(fit.armor(), Set.of("BLUNT"), fit.mage(), fit.shield(), fit.hands());
	}

	/**
	 * What a bot wears now: its class's gear ({@link #fitOf(GearShop, int, long, int)}), with the armor type of its chest
	 * when the gear rules' armor table lets its role wear that set (a heavy fighter in a light set wears light legs).
	 * @param bot the bot
	 * @param shop the gear
	 * @return what it wears
	 */
	public static LivingGear.Fit fitOf(ColdBot bot, GearShop shop)
	{
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		if ((_gearRules == null) || (bot.getGear() == null))
		{
			return fit;
		}
		return GearRules.wornFit(gearOf(bot), fit, wearerOf(bot, fit), bot.getLevel(), shop.items(), shop.armor());
	}

	/** @return the bot's role for armor, from the class its path ends in */
	static GearRules.Wearer wearerOf(ColdBot bot, LivingGear.Fit classFit)
	{
		final int gearClass = ClassPath.gearClass(bot.getClassId(), bot.getId());
		return GearRules.wearer(gearClass, classFit, ClassPath.tank(gearClass));
	}

	/**
	 * Gear rules: what the bot's coupons do for its weapon this visit, so the shopping list does not spend adena on a weapon
	 * the coupons supply. Worked out fresh each time, so the weapon goes back to the front of the list once the coupons
	 * are gone, the coupon weapon wears out or falls a grade behind, or the exchange has nothing better for it.
	 * @param town the town it is in or heads for (null: none known)
	 * @return {@link GearRules.Cover#COUPONS} while it holds Shadow Item Exchange Coupons of its grade and the town either has
	 *         no exchange (the next one swaps them) or its exchange gives a better weapon; else {@link GearRules.Cover#WORN}
	 *         while it wears a Miss Queen coupon weapon or a shadow weapon of its grade; else {@link GearRules.Cover#NONE}
	 */
	static GearRules.Cover weaponCover(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit)
	{
		final GearShop shop = context.gear();
		if (shop == null)
		{
			return GearRules.Cover.NONE;
		}
		final int allowed = LivingGear.allowedGrade(bot.getLevel());
		final int coupon = (allowed == 1) ? COUPON_D : ((allowed == 2) ? COUPON_C : 0);
		if ((coupon != 0) && (bot.getItems().held().getOrDefault(coupon, 0L) > 0L) && ((town == null) || shop.exchange(town, coupon).isEmpty() || (couponPick(bot, town, context, gear, fit) != null)))
		{
			return GearRules.Cover.COUPONS;
		}
		final Integer worn = gear.get(LivingGear.Slot.WEAPON);
		final LivingGear.Piece piece = (worn == null) ? null : shop.items().piece(worn);
		if ((piece == null) || (piece.grade() != allowed))
		{
			return GearRules.Cover.NONE;
		}
		final Quests quests = context.starterQuests();
		final boolean couponWeapon = piece.shadow() || ((quests != null) && (quests.book() != null) && (quests.book().couponOf(worn) != null));
		return couponWeapon ? GearRules.Cover.WORN : GearRules.Cover.NONE;
	}

	/** @return what a bot gets in this town for a piece it takes off: the trader's price while the trader has room, else the vendor's (a shadow piece sells for nothing) */
	private static GearRules.Resale resaleIn(ColdBot bot, Town town, Context context, GearShop shop)
	{
		final Storage storage = context.storage();
		final BotItems.Market market = ((storage == null) || (town == null) || (_gearRules == null)) ? null : storage.market(bot, town.name());
		return itemId ->
		{
			final LivingGear.Piece piece = shop.items().piece(itemId);
			if ((piece == null) || piece.shadow())
			{
				return 0L;
			}
			// A piece that will not be sold brings no adena to count on: a clan member's may go to the clan warehouse (shortcut: any
			// clan member's, as whether a clanmate takes it is only known at the hand-down; ask the clan hook if that proves too strict),
			// and one it breaks down gives crystals, not adena.
			if ((bot.getClanId() != 0L) || (crystallizes(bot, itemId, piece.sellPrice(), town, context) != null))
			{
				return 0L;
			}
			return ((market != null) && !market.vendorOnly(itemId) && (market.room(itemId) > 0L)) ? storage.traderPrice(itemId) : piece.sellPrice();
		};
	}

	/**
	 * The town's offers with the second-hand gear in its stock (what other bots sold its trader), at the stores' price, so
	 * an outgrown piece is a cheaper step for the next bot (gear rules only).
	 */
	private static List<LivingGear.Offer> withUsed(List<LivingGear.Offer> base, Town town, Context context, GearShop shop)
	{
		final Storage storage = context.storage();
		if ((_gearRules == null) || (storage == null) || (town == null))
		{
			return base;
		}
		final Map<Integer, Long> used = storage.usedGear(town.name());
		if (used.isEmpty())
		{
			return base;
		}
		final List<LivingGear.Offer> offers = new ArrayList<>(base);
		for (Map.Entry<Integer, Long> entry : used.entrySet())
		{
			final LivingGear.Piece piece = shop.items().piece(entry.getKey());
			final long price = storage.usedPrice(entry.getKey());
			if ((entry.getValue() > 0L) && (piece != null) && (price > 0L) && shop.wearable(entry.getKey()))
			{
				offers.add(new LivingGear.Offer(piece, price, true));
			}
		}
		return offers;
	}

	private static String[] gearErrand(ColdBot bot, Town town, Context context)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || (town == null) || HELD_GEAR.contains(bot.getId()))
		{
			return new String[3]; // (its gear held for a test: no gear errand, a crafted piece included)
		}
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		final Workshop made = context.workshop();
		final GearOrders.Order order = ((made == null) || (made.gearParams() == null) || isMerchant(bot)) ? null : made.gearOrder(bot.getId());
		if ((order != null) && (order.state() == GearOrders.State.READY) && (order.due() <= rawUpgradeBudget(bot, purse(bot), context)))
		{
			// Early exit: the save and grade wish notes stay from the last look on purpose; the next full pass below refreshes them.
			final LivingGear.Piece piece = shop.items().piece(order.productId());
			return new String[]
			{
				"Its " + ((piece == null) ? ("item " + order.productId()) : piece.name()) + " is ready: meets " + made.crafterName(order.crafter()) + " in " + order.town() + " for " + DecisionLog.num(order.due()) + " adena",
				null,
				"gear-" + order.productId()
			};
		}
		final CouponSwap swap = couponPick(bot, town, context, gearOf(bot), fit);
		if (swap != null)
		{
			// Early exit: the save and grade wish notes stay from the last look on purpose; the next full pass below refreshes them.
			return new String[]
			{
				"Can swap a Shadow Item Exchange Coupon for " + swap.piece().name(),
				null,
				"gear-" + swap.piece().itemId()
			};
		}
		final List<LivingGear.Offer> offers = withSmithing(withUsed(offersIn(shop, town, bot.getId()), town, context, shop), bot, town, context, fit, true);
		// What it saves up for may be a piece it orders from a crafter; the Merchant never orders, so she saves only for what she can buy.
		final List<LivingGear.Offer> wishes = isMerchant(bot) ? offers : withSmithing(withUsed(wearable(shop, shop.wishable(town, bot.getId())), town, context, shop), bot, town, context, fit, false);
		// What it will have for gear in town: its purse once the loot is sold, less the supplies it buys first (counting
		// the Scroll of Escape the trip itself uses, when it uses one rather than walking).
		final SupplyPlanner.Params supply = supplyFor(bot, context);
		final SupplyPlanner.Prices prices = plannedPrices(bot, context);
		final long escapesLeft = usesEscape(bot, town, context) ? (bot.getEscapes() - 1) : bot.getEscapes();
		final SupplyPlanner.Purchase supplies = SupplyPlanner.shop(bot.getLevel(), purse(bot), Math.max(0L, escapesLeft), bot.getPotions(), bot.getSoulshots(), bot.getGearTier(), bot.isRewardClaimed(), prices, supply);
		final long adena = Math.max(0L, purse(bot) - supplies.cost());
		final long full = upgradeBudget(bot, adena, context);
		// A few levels before its next grade it holds back the price of that grade's piece: no gear bought now eats it.
		final LivingGear.Change ahead = nextGradeWish(bot, shop, wishes);
		bot.setGradeReserve((ahead == null) ? 0L : ahead.price());
		final long budget = Math.max(0L, full - bot.getGradeReserve());
		final GearPlanner.Valuation value = gearValue(bot, context);
		final List<LivingGear.Change> affordable = shopPieces(bot, town, context, gearOf(bot), fit, budget, offers, shop.items(), Set.of());
		// Filling an empty slot is always an upgrade, so on its own it is only worth the trip for a piece that costs more
		// than the trip itself (a cheap no-grade ring waits for a visit made for something else).
		final long tripCost = EMPTY_SLOT_TRIP_MIN + (usesEscape(bot, town, context) ? prices.escape() : 0L) + feeBack(bot, town, context);
		for (LivingGear.Change change : affordable)
		{
			if (!change.removed().isEmpty() || (change.price() >= tripCost))
			{
				noteDualWish(bot, shop, WISH_SAVE, change);
				bot.setSaving(null, 0L);
				return new String[]
				{
					"Can afford a better " + change.slot().label() + ": " + change.piece().name() + " for " + DecisionLog.num(change.price()) + " adena",
					null,
					"gear-" + change.piece().itemId()
				};
			}
		}
		final LivingGear.Change bridge = bridgeChange(bot, town, context, fit, gearOf(bot), adena);
		if (bridge != null)
		{
			return new String[]
			{
				"Wears no weapon: can afford " + bridge.piece().name() + " for " + DecisionLog.num(bridge.price()) + " adena until its wished weapon is within reach",
				null,
				"gear-" + bridge.piece().itemId()
			};
		}
		if (!affordable.isEmpty())
		{
			noteDualWish(bot, shop, WISH_SAVE, null);
			saveForGrade(bot, ahead, full);
			return new String[3]; // only small pieces it can afford: it buys them on its next visit, no trip of their own
		}
		final GearRules.Params rules = _gearRules;
		final LivingGear.Change wish = (rules != null) ? GearRules.wish(gearOf(bot), fit, wearerOf(bot, fit), bot.getLevel(), budget, wishes, shop.items(), rules, shop.armor(), resaleIn(bot, town, context, shop), value, weaponCover(bot, town, context, gearOf(bot), fit)) : coveredWish(weaponCover(bot, town, context, gearOf(bot), fit), gearOf(bot), fit, bot.getLevel(), wishes, shop.items(), value, (value == null) ? 0.0 : gearHorizon(bot, context), wishCap(bot, context));
		noteDualWish(bot, shop, WISH_SAVE, wish);
		if (wish == null)
		{
			saveForGrade(bot, ahead, full);
			return new String[3];
		}
		bot.setSaving(wish.piece().name(), wish.price() - budget);
		return new String[]
		{
			"Wants a better " + wish.slot().label() + ": " + wish.piece().name(),
			"it costs " + DecisionLog.num(wish.price()) + " and it can spend " + DecisionLog.num(budget),
			"gear-" + wish.piece().itemId()
		};
	}

	/**
	 * @return the piece it will want first at its next grade, when that grade is at most {@link #_gradeSaveLevels} levels
	 *         away and the piece is of that grade, or null
	 */
	private static LivingGear.Change nextGradeWish(ColdBot bot, GearShop shop, List<LivingGear.Offer> offers)
	{
		final int next = LivingGear.nextGradeLevel(bot.getLevel());
		if ((_gradeSaveLevels <= 0) || (next <= 0) || (bot.getLevel() < (next - _gradeSaveLevels)))
		{
			return noteDualWish(bot, shop, WISH_GRADE, null);
		}
		final LivingGear.Change wish = LivingGear.wish(gearOf(bot), fitOf(shop, bot.getClassId(), bot.getId(), next), next, offers, shop.items());
		return noteDualWish(bot, shop, WISH_GRADE, ((wish == null) || (wish.piece().grade() < LivingGear.allowedGrade(next))) ? null : wish);
	}

	/** The kinds of wish that each note the town blacksmith's dual they name ({@link #noteDualWish}): they differ, so each keeps its own. */
	public static final String WISH_SAVE = "save"; // what it saves up for (gearErrand)
	public static final String WISH_ORDER = "order"; // what it orders from a crafter (wishFor)
	public static final String WISH_GRADE = "grade"; // its next grade's piece, for the grade reserve (nextGradeWish)

	/**
	 * Notes on the bot the town blacksmith's dual a wish of this kind names, or that it names none (another piece, or no wish), so a dual it already wishes
	 * for stays a wish while its crystals are out of stock, up to its gear horizon ({@link #smithPlans}), and one it no longer wishes for is a new wish again. Saved with the bot;
	 * a dual it wears drops out ({@link ColdBot#setGear}).
	 * @return the wish
	 */
	private static LivingGear.Change noteDualWish(ColdBot bot, GearShop shop, String kind, LivingGear.Change wish)
	{
		final boolean dual = (wish != null) && shop.smithings().stream().anyMatch(smithing -> (smithing.productId() == wish.piece().itemId()) && (smithing.ancientAdena() == 0L));
		bot.setWishedDual(kind, dual ? wish.piece().itemId() : 0);
		return wish;
	}

	/** It saves up for its next grade's piece, or for nothing when that is not near. */
	private static void saveForGrade(ColdBot bot, LivingGear.Change ahead, long budget)
	{
		if (ahead == null)
		{
			bot.setSaving(null, 0L);
			return;
		}
		bot.setSaving(ahead.piece().name() + " at level " + LivingGear.nextGradeLevel(bot.getLevel()), ahead.price() - budget);
	}

	/** @return the offers with the duals a blacksmith could make this bot ({@link #smithOffers}) */
	private static List<LivingGear.Offer> withSmithing(List<LivingGear.Offer> base, ColdBot bot, Town town, Context context, LivingGear.Fit fit, boolean now)
	{
		final List<LivingGear.Offer> duals = smithOffers(bot, town, context, fit, now);
		if (duals.isEmpty())
		{
			return base;
		}
		final List<LivingGear.Offer> offers = new ArrayList<>(base);
		offers.addAll(duals);
		return offers;
	}

	/** @return the town's offers with the piece the Merchant has made for this hunter, when it is parked here (at what it still owes) */
	private static List<LivingGear.Offer> withCrafted(List<LivingGear.Offer> base, ColdBot bot, Workshop workshop, Town town, GearShop shop)
	{
		if (workshop == null)
		{
			return base;
		}
		final List<LivingGear.Offer> hers = workshop.gearOffers(bot.getId(), town.name(), shop.items());
		if (hers.isEmpty())
		{
			return base;
		}
		final List<LivingGear.Offer> offers = new ArrayList<>(base);
		for (LivingGear.Offer offer : hers)
		{
			if (shop.wearable(offer.piece().itemId()))
			{
				offers.removeIf(other -> other.piece().itemId() == offer.piece().itemId());
				offers.add(offer);
			}
		}
		return offers;
	}

	/**
	 * What a hunter still wishes for after its shopping goes in the book of orders, with what it can spend on it now. The
	 * Merchant only keeps the wishes she can craft; a hunter whose order is already being crafted or is ready keeps it.
	 */
	/** How often a hunting bot looks at the shops of its town for a piece it would wish for (it does not wait for its next visit). */
	public static final long GEAR_WISH_REFRESH_MS = 20 * 60_000L;
	private static final Map<Long, Long> WISH_CHECKED = new java.util.concurrent.ConcurrentHashMap<>();

	/** A hunter on its hunt posts its wish for a piece of gear from its town's shops, so the Merchant hears of it sooner than at its next visit. */
	private static void refreshWish(ColdBot bot, Town town, long now, Context context)
	{
		final GearShop shop = context.gear();
		final Workshop workshop = context.workshop();
		if ((shop == null) || (workshop == null) || (workshop.gearParams() == null) || (town == null) || isMerchant(bot))
		{
			return;
		}
		final GearOrders.Order order = workshop.gearOrder(bot.getId());
		if ((order != null) && (order.state() != GearOrders.State.WISH))
		{
			return; // its piece is on the way
		}
		final Long last = WISH_CHECKED.get(bot.getId());
		if ((last != null) && ((now - last) < GEAR_WISH_REFRESH_MS))
		{
			return;
		}
		if (WISH_CHECKED.size() > 5000)
		{
			WISH_CHECKED.values().removeIf(at -> (now - at) >= GEAR_WISH_REFRESH_MS); // an expired entry is the same as none
		}
		WISH_CHECKED.put(bot.getId(), now);
		wishFor(bot, town, context, gearOf(bot), fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel()), now);
	}

	/**
	 * What a bot buys with this money. With the gear rules on, their shopping list ({@link GearRules#basket}). Otherwise first the gear milestone (FPC-354): a weapon or armor slot below the grade its level
	 * allows is filled with the cheapest piece of that grade, or a D bridge, it can afford ({@link LivingGear#fillGaps}). While
	 * a gap is left that it cannot afford yet, it buys nothing else and saves for it. Once the milestone is met, the pieces that
	 * earn their price back soonest ({@link GearPlanner}), then, with what is left, any other good upgrade it can afford by the
	 * stat rule (FPC-351). Without a valuation, the stat rule after the milestone.
	 * @param gear what it wears; updated in place
	 * @return what it bought, in order
	 */
	private static List<LivingGear.Change> shopPieces(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, long budget, List<LivingGear.Offer> offers, LivingGear.Items items, Set<LivingGear.Slot> locked)
	{
		final GearRules.Params rules = _gearRules;
		final GearShop shop = context.gear();
		if ((rules != null) && (shop != null))
		{
			return GearRules.basket(gear, fit, wearerOf(bot, fit), bot.getLevel(), budget, offers, items, locked, rules, shop.armor(), resaleIn(bot, town, context, shop), gearValue(bot, context), weaponCover(bot, town, context, gear, fit));
		}
		// The weapon's coupon cover (as the gear rules have it): spare shadow coupons of its grade buy no weapon for adena, and
		// a coupon weapon of its grade it wears is upgraded only with what armor and jewelry leave. Worked out each visit.
		final GearRules.Cover cover = (shop == null) ? GearRules.Cover.NONE : weaponCover(bot, town, context, gear, fit);
		if ((cover == GearRules.Cover.NONE) || locked.contains(LivingGear.Slot.WEAPON))
		{
			return plannerPieces(bot, context, gear, fit, budget, offers, items, locked);
		}
		final List<LivingGear.Change> bought = plannerPieces(bot, context, gear, fit, budget, weapons(offers, false), items, locked);
		if (cover == GearRules.Cover.WORN)
		{
			long left = budget;
			final Set<LivingGear.Slot> done = EnumSet.noneOf(LivingGear.Slot.class);
			done.addAll(locked);
			for (LivingGear.Change change : bought)
			{
				left -= change.price();
				done.add(change.slot());
			}
			if (left > 0L)
			{
				bought.addAll(plannerPieces(bot, context, gear, fit, left, weapons(offers, true), items, done));
			}
		}
		return bought;
	}

	/** @return the weapon offers only ({@code weapons} true), or every offer but the weapons */
	private static List<LivingGear.Offer> weapons(List<LivingGear.Offer> offers, boolean weapons)
	{
		final List<LivingGear.Offer> kept = new ArrayList<>();
		for (LivingGear.Offer offer : offers)
		{
			if ((offer.piece().kind() == LivingGear.Kind.WEAPON) == weapons)
			{
				kept.add(offer);
			}
		}
		return kept;
	}

	/** The planner without the gear rules: the gear milestone, then payback, then the stat rule ({@link #shopPieces}). */
	private static List<LivingGear.Change> plannerPieces(ColdBot bot, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, long budget, List<LivingGear.Offer> offers, LivingGear.Items items, Set<LivingGear.Slot> locked)
	{
		final List<LivingGear.Change> bought = new ArrayList<>(LivingGear.fillGaps(gear, fit, bot.getLevel(), budget, offers, items, locked));
		long left = budget;
		final Set<LivingGear.Slot> filled = EnumSet.noneOf(LivingGear.Slot.class);
		filled.addAll(locked);
		for (LivingGear.Change change : bought)
		{
			left -= change.price();
			filled.add(change.slot());
		}
		left = Math.max(0L, left);
		if (LivingGear.gapWish(gear, fit, bot.getLevel(), offers, items, filled) != null)
		{
			return bought; // it saves for the gap it cannot close yet
		}
		final GearPlanner.Valuation value = gearValue(bot, context);
		if (value == null)
		{
			bought.addAll(LivingGear.shop(gear, fit, bot.getLevel(), left, offers, items, filled));
			return bought;
		}
		bought.addAll(GearPlanner.shopThenFill(gear, fit, bot.getLevel(), left, offers, items, filled, value, gearHorizon(bot, context)));
		return bought;
	}

	/** The piece a bot saves up for: the cheapest piece closing its first milestone gap; else the one that earns its price back soonest when the model can value gear; when none does (or without a valuation), the first good upgrade by the stat rule. */
	/**
	 * The dearest piece a bot sets its sights on by the stat rule: what its hunting earns before its next grade (its adena an hour times
	 * {@link #gearHorizon}). A 244,000 Mage Staff at level 7 is out of reach until D grade replaces it, so it saves for armor and jewelry instead.
	 * No limit before its hunting has an income figure.
	 */
	static long wishCap(ColdBot bot, Context context)
	{
		final double income = bot.getIncomeRate();
		if (income <= 0.0)
		{
			return Long.MAX_VALUE;
		}
		final double cap = income * gearHorizon(bot, context);
		return (cap >= Long.MAX_VALUE) ? Long.MAX_VALUE : Math.max(0L, (long) cap);
	}

	/**
	 * {@link #wishOf} with the weapon's coupon cover: spare shadow coupons of its grade wish for no weapon; a coupon weapon of its
	 * grade it wears is wished for only when nothing else is.
	 */
	private static LivingGear.Change coveredWish(GearRules.Cover cover, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, int level, List<LivingGear.Offer> offers, LivingGear.Items items, GearPlanner.Valuation value, double horizon, long maxPrice)
	{
		if (cover == GearRules.Cover.NONE)
		{
			return wishOf(gear, fit, level, offers, items, value, horizon, maxPrice);
		}
		final LivingGear.Change wish = wishOf(gear, fit, level, weapons(offers, false), items, value, horizon, maxPrice);
		return ((wish == null) && (cover == GearRules.Cover.WORN)) ? wishOf(gear, fit, level, offers, items, value, horizon, maxPrice) : wish;
	}

	private static LivingGear.Change wishOf(Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, int level, List<LivingGear.Offer> offers, LivingGear.Items items, GearPlanner.Valuation value, double horizon, long maxPrice)
	{
		final LivingGear.Change gap = LivingGear.gapWish(gear, fit, level, offers, items, Set.of());
		if (gap != null)
		{
			return gap; // the gear milestone comes first (FPC-354)
		}
		if (value == null)
		{
			return LivingGear.wish(gear, fit, level, offers, items, maxPrice);
		}
		final GearPlanner.Pick pick = GearPlanner.wish(gear, fit, level, offers, items, value, horizon);
		return (pick == null) ? LivingGear.wish(gear, fit, level, offers, items, maxPrice) : pick.change(); // nothing pays back: the first good upgrade by the stat rule within its reach (wishCap), as it buys then
	}

	private static void wishFor(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, long now)
	{
		final Workshop workshop = context.workshop();
		final GearShop shop = context.gear();
		if ((workshop == null) || (shop == null) || (workshop.gearParams() == null) || isMerchant(bot))
		{
			return;
		}
		if (workshop.gearPlayerBusy())
		{
			return; // a player's request is going: the hunters' wishes wait until it is done
		}
		if (needsFateWeapon(bot, context))
		{
			// Q234 waits on a B-grade weapon of its list: that is its order, not gear to wear (it goes into the bag at the pickup, takeFateWeapon).
			final GearOrders.Order placed = workshop.gearOrder(bot.getId());
			if ((placed != null) && FATE_WEAPONS.contains(placed.productId()))
			{
				return; // already asked for (or being made)
			}
			for (int weapon : FATE_WEAPONS)
			{
				if (workshop.gearRecipes().stream().anyMatch(r -> r.productId() == weapon))
				{
					workshop.gearWish(bot.getId(), bot.getLevel(), weapon, upgradeBudget(bot, bot.getAdena(), context), now);
					final GearOrders.Order taken = workshop.gearOrder(bot.getId());
					if ((taken != null) && (taken.productId() == weapon))
					{
						return; // a crafter can make this one now: its wish is in the book
					}
				}
			}
			return; // shortcut: no crafter can make any of the 13 now: it hunts on and asks again at its next wish check (no log line for the wait)
		}
		final GearRules.Params rules = _gearRules;
		final List<LivingGear.Offer> wishable = withSmithing(wearable(shop, shop.wishable(town, bot.getId())), bot, town, context, fit, false);
		// With the gear rules, the order is the goal piece of its first open slot: the best one, to have crafted.
		final LivingGear.Change wish = (rules != null) ? GearRules.goal(gear, fit, wearerOf(bot, fit), bot.getLevel(), upgradeBudget(bot, bot.getAdena(), context), wishable, shop.items(), rules, shop.armor(), resaleIn(bot, town, context, shop), gearValue(bot, context), weaponCover(bot, town, context, gear, fit)) : coveredWish(weaponCover(bot, town, context, gear, fit), gear, fit, bot.getLevel(), wishable, shop.items(), gearValue(bot, context), gearHorizon(bot, context), wishCap(bot, context));
		noteDualWish(bot, shop, WISH_ORDER, wish);
		final boolean smithed = (wish != null) && shop.smithings().stream().anyMatch(smithing -> smithing.productId() == wish.piece().itemId());
		final int part = smithed ? partToOrder(bot, town, context, wish.piece().itemId()) : 0;
		if ((wish == null) || (smithed && (part == 0)))
		{
			workshop.gearClear(bot.getId()); // a dual it makes at the blacksmith from swords it can buy: nothing to order
			return;
		}
		workshop.gearWish(bot.getId(), bot.getLevel(), smithed ? part : wish.piece().itemId(), upgradeBudget(bot, bot.getAdena(), context), now); // for a dual, a sword of it only a bot crafter makes
	}

	/**
	 * The Merchant has made a hunter's piece and parked it in Gludio (D) or Giran (C and better): the hunter goes there to
	 * meet her and trade, paying the gatekeeper as for any trip, if it can still pay what it owes.
	 * @return whether it set off
	 */
	private static boolean shopForCraftedGear(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		final Workshop workshop = context.workshop();
		if ((workshop == null) || (workshop.gearParams() == null) || isMerchant(bot) || HELD_GEAR.contains(bot.getId()))
		{
			return false; // (a bot whose gear is held for a test takes no trip for a piece it could not wear)
		}
		final GearOrders.Order order = workshop.gearOrder(bot.getId());
		if ((order == null) || (order.state() != GearOrders.State.READY) || (order.town() == null) || order.town().equals(town.name()))
		{
			return false;
		}
		final Town dest = context.catalog().town(order.town());
		final long listed = (dest == null) ? -1L : town.feeTo(order.town());
		if (listed < 0L)
		{
			return false;
		}
		final long fee = freeTeleport(bot, context) ? 0L : listed;
		if ((rawUpgradeBudget(bot, bot.getAdena(), context) - fee) < order.due())
		{
			return false;
		}
		bot.setAdena(bot.getAdena() - fee);
		EconomyLedger.get().money(EconomyLedger.Flow.TELEPORTS, bot, town.name(), fee);
		bot.setTown(dest.name());
		bot.setActivity(TO_TOWN);
		bot.setLeg(TravelLeg.stay(dest.arrival(), now, context.travel().escapeCastMs()));
		events.add(new DecisionLog.Event(null, "Goes to " + dest.name() + " to meet " + workshop.crafterName(order.crafter()) + " for its item " + order.productId() + " (gatekeeper " + DecisionLog.num(fee) + " adena)"));
		return true;
	}

	/** A coupon and the shadow weapon it is swapped for. */
	private record CouponSwap(LivingGear.Piece piece, int coupon)
	{
	}

	/**
	 * The shadow weapon a bot swaps one of its coupons for in this town: of those the exchange gives for a coupon it holds (C before D),
	 * at the grade its level allows, the ones its class wears and that beat what it wears, the one that makes the most by the gear
	 * valuation (the stat rule without one).
	 * @return the weapon and the coupon, or null when it has no coupon, the town has no exchange or nothing is better
	 */
	private static CouponSwap couponPick(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || (town == null))
		{
			return null;
		}
		final GearPlanner.Valuation value = gearValue(bot, context);
		final double now = (value == null) ? 0.0 : value.perHour(gear);
		for (int coupon : new int[]
		{
			COUPON_C,
			COUPON_D
		})
		{
			if (bot.getItems().held().getOrDefault(coupon, 0L) <= 0L)
			{
				continue;
			}
			LivingGear.Piece best = null;
			double bestScore = 0.0;
			for (LivingGear.Piece piece : shop.exchange(town, coupon))
			{
				// Only at the grade its level allows (a bot past D grade buys its own grade instead), and only a weapon that beats its own.
				if ((piece.grade() < LivingGear.allowedGrade(bot.getLevel())) || (LivingGear.target(gear, piece, fit, bot.getLevel(), shop.items()) != LivingGear.Slot.WEAPON))
				{
					continue;
				}
				final Map<LivingGear.Slot, Integer> trial = new EnumMap<>(LivingGear.Slot.class);
				trial.putAll(gear);
				LivingGear.put(trial, LivingGear.Slot.WEAPON, piece, shop.items());
				final double score = (value == null) ? LivingGear.gain(gear, LivingGear.Slot.WEAPON, piece, fit, shop.items()) : value.perHour(trial);
				if ((value != null) && (score <= now))
				{
					continue; // the valuation says it earns no more than what it wears
				}
				if ((best == null) || (score > bestScore))
				{
					best = piece;
					bestScore = score;
				}
			}
			if (best != null)
			{
				return new CouponSwap(best, coupon);
			}
		}
		return null;
	}

	/**
	 * Buys gear piece by piece on a town visit (see {@link LivingGear#shop}) and sells what it replaces.
	 * @param bridgeOnly money is held for a paid quest stop: only the stop-gap weapon of an unarmed bot is bought
	 */
	/** Picks up a Q234 weapon a crafter made for the bot (its order is ready in this town): it pays what it owes and puts the weapon in its bag, not on. */
	private static void takeFateWeapon(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final Workshop workshop = context.workshop();
		// A B-grade weapon ordered by a bot past B grade is Q234's (gear is never ordered below its grade): taken even when the quest got its weapon
		// another way meanwhile or is done, so the order never strands (the spare is sold like loot once Q234 is over).
		final GearOrders.Order order = ((workshop == null) || (LivingGear.allowedGrade(bot.getLevel()) <= FATE_WEAPON_GRADE)) ? null : workshop.gearOrder(bot.getId());
		if ((order == null) || (order.state() != GearOrders.State.READY) || !town.name().equals(order.town()) || !FATE_WEAPONS.contains(order.productId()) || (bot.getAdena() < order.due()))
		{
			return;
		}
		if (workshop.gearTrade(bot.getId(), town.name(), order.productId(), order.due()))
		{
			bot.setAdena(bot.getAdena() - order.due());
			EconomyLedger.get().money(EconomyLedger.Flow.GEAR, bot, town.name(), order.due());
			bot.getItems().takeIn(order.productId(), 1L);
			events.add(new DecisionLog.Event(null, "Took item " + order.productId() + " from " + workshop.crafterName(order.crafter()) + " in " + town.name() + " for Fate's Whisper (" + DecisionLog.num(order.due()) + " adena)"));
		}
	}

	private static void shopGear(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events, long now, boolean bridgeOnly)
	{
		final GearShop shop = context.gear();
		if (shop == null)
		{
			return;
		}
		takeFateWeapon(bot, town, context, events);
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		final Integer weapon = gear.get(LivingGear.Slot.WEAPON);
		// Its gear held for a test: the test kit's weapon neither wears out nor is sold (the rest of the visit already sees HELD).
		final int minutes = ((weapon == null) || (fit == LivingGear.HELD)) ? 0 : shop.shadowMinutes(weapon);
		if ((minutes > 0) && (bot.getShoppedAt() > 0) && LivingGear.wornOut(bot.getId(), now, now - bot.getShoppedAt(), minutes))
		{
			final LivingGear.Piece worn = shop.items().piece(weapon);
			gear.remove(LivingGear.Slot.WEAPON);
			setGear(bot, gear, shop);
			events.add(new DecisionLog.Event(null, "Its " + ((worn == null) ? "shadow weapon" : worn.name()) + " wore out"));
		}
		final Workshop workshop = context.workshop();
		final boolean smithed = smithDual(bot, town, context, gear, fit, dualBudget(bot, town, context), events); // also before its adena is read
		long adena = bot.getAdena();
		final List<String> old = new ArrayList<>();
		final List<String> broke = new ArrayList<>();
		final List<String> shared = new ArrayList<>();
		long sold = 0;
		long traded = 0; // of what it sold, what the town trader paid
		final Integer held = gear.get(LivingGear.Slot.WEAPON);
		if ((held != null) && (fit != LivingGear.HELD) && shop.notPlayerWeapon(held))
		{
			// Bought before the gear filter knew it was not player gear (FPC-357): sold, and the empty slot is shopped now.
			gear.remove(LivingGear.Slot.WEAPON);
			final LivingGear.Piece piece = shop.items().piece(held);
			if (piece != null)
			{
				old.add(piece.name());
				sold += piece.sellPrice();
				EconomyLedger.get().move(EconomyLedger.Move.VENDORED, town.name(), held, 1L, piece.sellPrice());
			}
			setGear(bot, gear, shop);
		}
		// A slot filled on this visit is not shopped again, so it never buys a piece and sells it a round later.
		final Set<LivingGear.Slot> locked = EnumSet.noneOf(LivingGear.Slot.class);
		if (smithed)
		{
			locked.add(LivingGear.Slot.WEAPON); // its new dual: the weapon slot is done for this visit
		}
		// A shadow weapon for a coupon comes before any weapon for adena, and the weapon slot is then left alone this visit; not while
		// a piece it ordered waits for it here (it came for that one).
		final GearOrders.Order waiting = (workshop == null) ? null : workshop.gearOrder(bot.getId());
		final boolean orderHere = (waiting != null) && (waiting.state() == GearOrders.State.READY) && town.name().equals(waiting.town());
		final CouponSwap swap = (orderHere || smithed) ? null : couponPick(bot, town, context, gear, fit);
		if (swap != null)
		{
			bot.getItems().remove(swap.coupon(), 1L);
			for (int itemId : LivingGear.put(gear, LivingGear.Slot.WEAPON, swap.piece(), shop.items()))
			{
				final LivingGear.Piece piece = shop.items().piece(itemId);
				if ((piece != null) && (piece.sellPrice() > 0))
				{
					bot.getItems().takeIn(itemId, 1L); // a bought weapon goes to its bag, to wear again when the shadow one wears out
				}
			}
			locked.add(LivingGear.Slot.WEAPON);
			events.add(new DecisionLog.Event(null, "Swapped a Shadow Item Exchange Coupon for " + swap.piece().name() + " in " + town.name() + " (" + bot.getItems().held().getOrDefault(swap.coupon(), 0L) + " coupons left)"));
		}
		// An unarmed bot gets a weapon before armor and jewelry spend the money.
		final long[] bridge = buyBridge(bot, town, context, gear, fit, Math.min(ColdEconomy.MAX_ADENA, adena + sold), locked, events, old);
		adena -= bridge[0];
		sold += bridge[1];
		traded += bridge[2];
		// The old pieces are sold in the same visit, so their money can buy the next piece now rather than pull it back to
		// town a minute later: shop again with it until nothing more is affordable.
		for (int pass = 0; pass < (bridgeOnly ? 0 : GEAR_SHOP_PASSES); pass++)
		{
			final long cash = Math.min(ColdEconomy.MAX_ADENA, adena + sold);
			// In the town where its piece waits, its own money for the piece is free to spend; anywhere else it stays spoken for.
			final GearOrders.Order mine = (workshop == null) ? null : workshop.gearOrder(bot.getId());
			final boolean paying = (mine != null) && (mine.state() == GearOrders.State.READY) && town.name().equals(mine.town());
			final List<LivingGear.Offer> inShops = offersIn(shop, town, bot.getId());
			final List<LivingGear.Offer> withSecondHand = withUsed(inShops, town, context, shop);
			// Where each second-hand offer came from, fixed now: a piece bought at one of these prices comes out of the trader's stock or not at all.
			final Map<Integer, Long> secondHand = usedOffers(inShops, withSecondHand);
			final List<LivingGear.Offer> offers = withCrafted(withSecondHand, bot, workshop, town, shop);
			// Worked out again here, at the level it has now: on reaching the grade the reserve is free to spend on it.
			final LivingGear.Change ahead = nextGradeWish(bot, shop, isMerchant(bot) ? offers : withSmithing(withCrafted(withUsed(wearable(shop, shop.wishable(town, bot.getId())), town, context, shop), bot, workshop, town, shop), bot, town, context, fit, false));
			bot.setGradeReserve((ahead == null) ? 0L : ahead.price());
			final long budget = Math.max(0L, (paying ? rawUpgradeBudget(bot, cash, context) : upgradeBudget(bot, cash, context)) - bot.getGradeReserve());
			final List<LivingGear.Change> bought = shopPieces(bot, town, context, gear, fit, budget, offers, shop.items(), locked);
			if (bought.isEmpty())
			{
				break;
			}
			for (LivingGear.Change change : bought)
			{
				adena -= change.price();
				locked.add(change.slot());
				boolean secondHandBuy = false;
				if (usedHere(secondHand, change))
				{
					if (context.storage().buyUsed(bot, town.name(), change.piece().itemId(), change.price()))
					{
						secondHandBuy = true;
					}
					else if (!alsoSold(inShops, change))
					{
						// Gone from the stock (another slot of this list, or another bot, took the last one) and no shop sells it at that
						// price: not bought, its old piece goes back on.
						adena += change.price();
						locked.remove(change.slot());
						undo(gear, change, shop.items());
						continue;
					}
				}
				if (secondHandBuy)
				{
					events.add(new DecisionLog.Event(null, "Bought " + LivingGear.describe(change, fit) + " second-hand in " + town.name() + " for " + DecisionLog.num(change.price()) + " adena"));
				}
				else
				{
					if (workshop != null)
					{
						workshop.gearTrade(bot.getId(), town.name(), change.piece().itemId(), change.price()); // her piece for this hunter: it changes hands and she is paid what it owed
					}
					events.add(new DecisionLog.Event(null, "Bought " + LivingGear.describe(change, fit) + (change.shop() ? (" in " + town.name()) : " from another player") + " for " + DecisionLog.num(change.price()) + " adena"));
				}
				for (int itemId : change.removed())
				{
					final LivingGear.Piece piece = shop.items().piece(itemId);
					if ((piece != null) && ClanHooks.giveOutgrown(bot, itemId, context))
					{
						shared.add(piece.name()); // a clanmate would wear it: it goes to the clan warehouse instead of the vendor
					}
					else if ((piece != null) && crystallizeOld(bot, itemId, piece.sellPrice(), town, context))
					{
						broke.add(piece.name()); // a crafter breaks its outgrown piece down when the crystals are worth more
					}
					else if (piece != null)
					{
						final long[] paid = sellOldPiece(bot, itemId, piece, town, context);
						if (paid[0] > 0L)
						{
							old.add(piece.name()); // a starter piece worth nothing is left behind, not "sold for 0 adena"
						}
						sold += paid[0];
						traded += paid[1];
					}
				}
			}
		}
		if (!bridgeOnly)
		{
			wishFor(bot, town, context, gear, fit, now);
		}
		if (!broke.isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Crystallized its old " + String.join(", ", broke) + ": worth more as crystals than sold to the vendor"));
		}
		if (!shared.isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Put its old " + String.join(", ", shared) + " in the clan warehouse for a clanmate"));
		}
		if ((swap == null) && old.isEmpty() && (adena == bot.getAdena()))
		{
			return;
		}
		if (!old.isEmpty())
		{
			events.add(new DecisionLog.Event(null, (sold > 0L) ? ("Sold its old " + String.join(", ", old) + " for " + DecisionLog.num(sold) + " adena") : ("Threw away its old " + String.join(", ", old) + ": no vendor pays for it"))); // starter pieces sell for nothing (FPC-470)
		}
		EconomyLedger.get().money(EconomyLedger.Flow.GEAR, bot, town.name(), bot.getAdena() - adena);
		EconomyLedger.get().money(EconomyLedger.Flow.VENDOR_SALES, bot, town.name(), sold - traded);
		EconomyLedger.get().money(EconomyLedger.Flow.TRADER_SALES, bot, town.name(), traded);
		bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, Math.max(0L, adena + sold)));
		setGear(bot, gear, shop);
	}

	/** @return what the bridge weapon is bought from in this town: the shops and the second-hand stock (the one list the errand and the purchase both use) */
	private static List<LivingGear.Offer> bridgeOffers(ColdBot bot, GearShop shop, Town town, Context context)
	{
		return withUsed(offersIn(shop, town, bot.getId()), town, context, shop);
	}

	/** @return the money a bot can put toward a bridge weapon: its cash less what it owes the Merchant for a gear order and what is held for a paid quest stop */
	private static long bridgeCash(ColdBot bot, long cash, Context context)
	{
		long owed = 0L;
		final Workshop workshop = context.workshop();
		if ((workshop != null) && (workshop.gearParams() != null) && !isMerchant(bot))
		{
			final GearOrders.Order order = workshop.gearOrder(bot.getId());
			if ((order != null) && (order.state() != GearOrders.State.WISH))
			{
				owed = order.due(); // as upgradeBudget: spoken for
			}
		}
		return Math.max(0L, cash - owed - questCost(bot, context));
	}

	/**
	 * The stop-gap weapon an unarmed bot (its shadow weapon wore out) can buy in this town, or null: the best it can afford above its
	 * reserve, else the cheapest it can afford out of its reserve (a player never hunts without a weapon). Not where it can swap a coupon
	 * for one. A coupon holder in a town that cannot swap buys the cheapest only, so it spends no real money before it reaches an exchange.
	 * shortcut: a coupon holder is not routed to an exchange town; it bridges with the cheapest weapon until it happens to shop in one
	 * @param gear what it wears; the bridge is put on in it
	 * @param cash what it has (the errand: its purse less the supplies it buys first)
	 */
	private static LivingGear.Change bridgeChange(ColdBot bot, Town town, Context context, LivingGear.Fit fit, Map<LivingGear.Slot, Integer> gear, long cash)
	{
		final GearShop shop = context.gear();
		return (shop == null) ? null : bridgeChange(bot, town, context, fit, gear, cash, bridgeOffers(bot, shop, town, context));
	}

	/** {@link #bridgeChange} from these offers. */
	private static LivingGear.Change bridgeChange(ColdBot bot, Town town, Context context, LivingGear.Fit fit, Map<LivingGear.Slot, Integer> gear, long cash, List<LivingGear.Offer> offers)
	{
		final GearShop shop = context.gear();
		if (!_bridgeWeapon || (shop == null) || (town == null) || isMerchant(bot) || (gear.get(LivingGear.Slot.WEAPON) != null) || (couponPick(bot, town, context, gear, fit) != null))
		{
			return null;
		}
		final boolean coupons = weaponCover(bot, town, context, gear, fit) == GearRules.Cover.COUPONS; // it holds coupons and this town cannot swap them
		final long budget = coupons ? 0L : Math.max(0L, upgradeBudget(bot, cash, context) - bot.getGradeReserve() - questCost(bot, context));
		return LivingGear.bridgeWeapon(gear, fit, bot.getLevel(), budget, bridgeCash(bot, cash, context), offers, shop.items());
	}

	/** @return the price of the cheapest weapon an unarmed bot could bridge with here, to hold back from the grocer; 0 when it wears one or can afford none */
	private static long bridgeHold(ColdBot bot, Town town, Context context)
	{
		final GearShop shop = context.gear();
		if (!_bridgeWeapon || (shop == null) || isMerchant(bot))
		{
			return 0L;
		}
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		if ((gear.get(LivingGear.Slot.WEAPON) != null) || (couponPick(bot, town, context, gear, fit) != null))
		{
			return 0L;
		}
		final LivingGear.Offer cheapest = LivingGear.cheapestWeapon(gear, fit, bot.getLevel(), bridgeCash(bot, bot.getAdena(), context), bridgeOffers(bot, shop, town, context), shop.items());
		if (cheapest == null)
		{
			return 0L;
		}
		// Survival first: its first Scroll of Escape and its potion floor are still bought; only what is left above them is held for the weapon.
		final SupplyPlanner.Prices prices = pricesFor(bot, context);
		final long floor = (Math.max(0L, SupplyPlanner.MIN_ESCAPES - bot.getEscapes()) * prices.escape()) + (Math.max(0L, SupplyPlanner.potionFloor(supplyFor(bot, context)) - bot.getPotions()) * prices.potion());
		return Math.min(cheapest.price(), Math.max(0L, bot.getAdena() - floor));
	}

	/**
	 * Buys the stop-gap weapon of {@link #bridgeChange} on a town visit, before armor and jewelry spend the money. The wish stays and replaces it
	 * later through the normal upgrade path (the bridge is sold like any replaced piece). The weapon slot is locked for the visit.
	 * shortcut: a piece the bridge displaces (a two-hander over a shield) goes to the vendor or trader, not the clan warehouse or a crystallizer; a class with a shield wears one-handers, so it does not occur, upgrade if it does.
	 * @param cash its adena once the sales are counted
	 * @return what it paid, what the displaced pieces sold for, and of that what the trader paid (all 0 when it bought nothing)
	 */
	private static long[] buyBridge(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, long cash, Set<LivingGear.Slot> locked, List<DecisionLog.Event> events, List<String> old)
	{
		final long[] none = new long[3];
		final GearShop shop = context.gear();
		if ((shop == null) || locked.contains(LivingGear.Slot.WEAPON))
		{
			return none;
		}
		final List<LivingGear.Offer> inShops = offersIn(shop, town, bot.getId());
		LivingGear.Change change = bridgeChange(bot, town, context, fit, gear, cash);
		if (change == null)
		{
			return none;
		}
		boolean usedStock = false;
		if (usedHere(usedOffers(inShops, bridgeOffers(bot, shop, town, context)), change))
		{
			usedStock = context.storage().buyUsed(bot, town.name(), change.piece().itemId(), change.price());
			if (!usedStock && !alsoSold(inShops, change))
			{
				// Gone from the stock and no shop sells it at that price: its old state back, and the best the shops sell instead.
				undo(gear, change, shop.items());
				change = bridgeChange(bot, town, context, fit, gear, cash, inShops);
				if (change == null)
				{
					return none;
				}
			}
		}
		locked.add(LivingGear.Slot.WEAPON);
		final boolean outOfReserve = change.price() > Math.max(0L, upgradeBudget(bot, cash, context) - bot.getGradeReserve() - questCost(bot, context));
		events.add(new DecisionLog.Event(null, "Wore no weapon: bought " + LivingGear.describe(change, fit) + (usedStock ? " second-hand" : "") + " in " + town.name() + " for " + DecisionLog.num(change.price()) + " adena as a stop-gap" + (outOfReserve ? " (out of its reserve: a bot never hunts unarmed)" : "")));
		final long[] result = { change.price(), 0L, 0L };
		for (int itemId : change.removed())
		{
			final LivingGear.Piece piece = shop.items().piece(itemId);
			if (piece != null)
			{
				old.add(piece.name());
				final long[] paid = sellOldPiece(bot, itemId, piece, town, context);
				result[1] += paid[0];
				result[2] += paid[1];
			}
		}
		return result;
	}

	/**
	 * Takes off the hennas its class can not keep, as the server does at a class change (Player.setPlayerClass): the symbol
	 * goes and the Symbol Maker's cancel fee is paid as far as the purse reaches.
	 * shortcut: the dye items the server hands back are not kept (the row tracks no dyes); upgrade when bots sell or reuse dyes.
	 */
	private static void dropHennas(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final BotHennas.Book book = context.hennas();
		if ((book == null) || (bot.getId() < 0)) // on autopilot the server itself takes the symbols off at the class change
		{
			return;
		}
		final List<BotHennas.Dye> worn = BotHennas.decode(bot.getHennas(), book);
		final List<BotHennas.Dye> allowed = book.allowed(bot.getClassId());
		final List<BotHennas.Dye> kept = new ArrayList<>();
		long fee = 0L;
		for (BotHennas.Dye dye : worn)
		{
			if (allowed.stream().anyMatch(option -> option.id() == dye.id()))
			{
				kept.add(dye);
			}
			else
			{
				fee += dye.cancelFee();
				events.add(new DecisionLog.Event(null, "Its new class can not keep the dye " + BotHennas.describe(dye) + ": the symbol came off"));
			}
		}
		if (kept.size() != worn.size())
		{
			final long paid = Math.min(bot.getAdena(), fee);
			bot.setAdena(bot.getAdena() - paid);
			EconomyLedger.get().money(EconomyLedger.Flow.HENNAS, bot, null, paid);
			bot.setHennas(BotHennas.encode(kept));
		}
	}

	/**
	 * Fills the free henna slots at the town's Symbol Maker with what is left above the bot's reserve after its gear: the dye
	 * its role scores best among those its class may wear ({@link BotHennas#pick}), the dye items and the fee paid in adena.
	 * shortcut: the dye is bought at its list price in the same stop, with no walk to the Symbol Maker and no dye stock in the grocers; upgrade with a Symbol Maker point in the town data.
	 */
	private static void shopHennas(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final BotHennas.Book book = context.hennas();
		if ((book == null) || (town == null) || (bot.getId() < 0) || !book.symbolMaker(town.name())) // a real player's character on autopilot: its symbols are the player's choice
		{
			return;
		}
		dropHennas(bot, context, events);
		final List<BotHennas.Dye> worn = BotHennas.decode(bot.getHennas(), book);
		final int slots = BotHennas.slots(book.tier(bot.getClassId()));
		if (worn.size() >= slots)
		{
			return;
		}
		final long budget = Math.max(0L, upgradeBudget(bot, bot.getAdena(), context) - bot.getGradeReserve());
		for (BotHennas.Dye dye : BotHennas.pick(hennaRole(bot, context), worn, book.allowed(bot.getClassId()), slots, budget))
		{
			worn.add(dye);
			bot.setAdena(Math.max(0L, bot.getAdena() - dye.cost()));
			EconomyLedger.get().money(EconomyLedger.Flow.HENNAS, bot, town.name(), dye.cost());
			events.add(new DecisionLog.Event(null, "Got the dye " + BotHennas.describe(dye) + " at " + town.name() + "'s symbol maker for " + DecisionLog.num(dye.cost()) + " adena"));
		}
		bot.setHennas(BotHennas.encode(worn));
	}

	/** @return the role a bot picks its dyes for: its gear role (the class its path ends in), else mage or fighter by class */
	private static GearRules.Role hennaRole(ColdBot bot, Context context)
	{
		final GearShop shop = context.gear();
		if (shop != null)
		{
			return wearerOf(bot, fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel())).role();
		}
		return LivingSupplies.isMystic(bot.getClassId()) ? GearRules.Role.MAGE : GearRules.Role.HEAVY;
	}

	/**
	 * In a town with a Blacksmith that augments, a bot augments the weapon it wears, once: when the weapon can be augmented, is
	 * not yet, it holds a Life Stone it can use and the gemstones of the fee (what is missing it buys from the town trader's
	 * stock, or it waits), and it expects to keep the weapon (it is of the grade its level allows, that grade lasts, and it is
	 * not saving for another weapon). The augmentation is rolled by the server's own code and belongs to that weapon. A live
	 * bot's character gets it on its real weapon from the row (HotColdHandoff).
	 * shortcut: the Blacksmith is not walked to (the town visit is the errand), and gemstones come from the trader's stock only
	 * (never the grocer), until bots should buy them at a shop.
	 */
	public static void augmentWeapon(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final GearShop shop = context.gear();
		final Storage storage = context.storage();
		final Augments.Rules rules = (!_augments || (bot.getId() < 0) || (shop == null) || (storage == null) || (town.smith() == null) || (bot.getGear() == null)) ? null : shop.augments();
		if (rules == null)
		{
			return;
		}
		final int weapon = gearOf(bot).getOrDefault(LivingGear.Slot.WEAPON, 0);
		final Augments.Plan plan = Augments.plan(weapon, bot.getAugWeapon() == weapon, bot.getItems().held(), bot.getLevel(), rules);
		if ((plan == null) || !keepsWeapon(bot, weapon, shop, context, storage))
		{
			return;
		}
		final long missing = plan.gemstones() - bot.getItems().held().getOrDefault(plan.gemstoneId(), 0L);
		if (missing > 0L)
		{
			final long price = storage.usedPrice(plan.gemstoneId());
			if ((price <= 0L) || (storage.stocked(town.name(), plan.gemstoneId()) < missing) || ((price * missing) > upgradeBudget(bot, bot.getAdena(), context)))
			{
				return; // no gemstones to buy here, or no money for them: it waits (what it holds stays in its bag)
			}
			long paid = 0L;
			for (long i = 0L; i < missing; i++)
			{
				if (!storage.buyUsed(bot, town.name(), plan.gemstoneId(), price))
				{
					break;
				}
				paid += price;
				bot.getItems().takeIn(plan.gemstoneId(), 1L);
			}
			bot.setAdena(Math.max(0L, bot.getAdena() - paid));
			EconomyLedger.get().money(EconomyLedger.Flow.GEAR, bot, town.name(), paid);
		}
		final int augment = rules.roll(plan.stoneId(), weapon);
		if ((augment == 0) || (bot.getItems().held().getOrDefault(plan.gemstoneId(), 0L) < plan.gemstones()) || !bot.getItems().remove(plan.stoneId(), 1L))
		{
			return;
		}
		bot.getItems().remove(plan.gemstoneId(), plan.gemstones());
		bot.setAugment(weapon, augment);
		final LivingGear.Piece piece = shop.items().piece(weapon);
		final String stone = storage.name(plan.stoneId());
		events.add(new DecisionLog.Event(null, "Augmented " + ((piece == null) ? "its weapon" : piece.name()) + " with a " + ((stone == null) ? "Life Stone" : stone.replace(": level ", " of level ")) + ": " + rules.effect(augment)));
	}

	/**
	 * @return whether the bot expects to keep this weapon, so augmenting it is not wasted: {@link Augments#keeps} with the gear
	 *         grade of its level, the levels it looks ahead for gear, and its own wish for a weapon
	 */
	private static boolean keepsWeapon(ColdBot bot, int weapon, GearShop shop, Context context, Storage storage)
	{
		final LivingGear.Change wish = clanWish(bot, context);
		return Augments.keeps(LivingGear.weaponGrade(gearOf(bot), shop.items()), LivingGear.allowedGrade(bot.getLevel()), bot.getLevel(), LivingGear.nextGradeLevel(bot.getLevel()), storage.futureGearLevels(), (wish != null) && (wish.slot() == LivingGear.Slot.WEAPON));
	}

	/** Takes a piece back off and puts on again what it replaced (in its own slot, a full-body chest's legs, a two-hander's shield). */
	private static void undo(Map<LivingGear.Slot, Integer> gear, LivingGear.Change change, LivingGear.Items items)
	{
		gear.remove(change.slot());
		for (int itemId : change.removed())
		{
			final LivingGear.Piece piece = items.piece(itemId);
			if (piece == null)
			{
				continue;
			}
			final LivingGear.Slot slot = (piece.kind() == change.slot().kind()) ? change.slot() : (piece.kind() == LivingGear.Kind.LEGS) ? LivingGear.Slot.LEGS : (piece.kind() == LivingGear.Kind.SHIELD) ? LivingGear.Slot.SHIELD : null;
			if (slot != null)
			{
				gear.put(slot, itemId);
			}
		}
	}

	/** @return whether a piece bought on this visit came from the town's second-hand stock (at the stock's price) */
	/** @return whether the bot chose this piece from the town's second-hand stock (the stock's price when the list was made) */
	private static boolean usedHere(Map<Integer, Long> secondHand, LivingGear.Change change)
	{
		final Long price = secondHand.get(change.piece().itemId());
		return (price != null) && (price == change.price());
	}

	/** @return whether a town shop also sells this piece at this price, so it can be bought there when the second-hand one is gone */
	private static boolean alsoSold(List<LivingGear.Offer> shops, LivingGear.Change change)
	{
		for (LivingGear.Offer offer : shops)
		{
			if ((offer.piece().itemId() == change.piece().itemId()) && (offer.price() == change.price()))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * @param base the town's shop offers
	 * @param withUsed the same with the second-hand offers added ({@link #withUsed})
	 * @return the second-hand offers, item id to price, as they were when the bot chose
	 */
	private static Map<Integer, Long> usedOffers(List<LivingGear.Offer> base, List<LivingGear.Offer> withUsed)
	{
		if (withUsed == base)
		{
			return Map.of();
		}
		final Map<Integer, Long> used = new HashMap<>();
		for (LivingGear.Offer offer : withUsed.subList(base.size(), withUsed.size()))
		{
			used.put(offer.piece().itemId(), offer.price());
		}
		return used;
	}

	/**
	 * Sells a piece a bot took off: with the gear rules, to the town's trader while it has room (the piece goes into the
	 * town's stock, where the next bot can buy it second-hand), else to the NPC vendor.
	 * @return the adena it is paid, and of that what the trader paid
	 */
	private static long[] sellOldPiece(ColdBot bot, int itemId, LivingGear.Piece piece, Town town, Context context)
	{
		final Storage storage = context.storage();
		final BotItems.Market market = ((_gearRules == null) || (storage == null)) ? null : storage.market(bot, town.name());
		if ((market != null) && !piece.shadow() && !market.vendorOnly(itemId) && (market.room(itemId) > 0L))
		{
			final long paid = Math.max(0L, storage.traderPrice(itemId));
			storage.toTrader(bot, town.name(), itemId, 1L);
			EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_TRADER, town.name(), itemId, 1L, paid);
			return new long[] { paid, paid };
		}
		EconomyLedger.get().move(EconomyLedger.Move.VENDORED, town.name(), itemId, 1L, piece.sellPrice());
		return new long[] { piece.sellPrice(), 0L };
	}

	/**
	 * Puts on the pieces that are better than what it wears ({@link LivingGear#wearDrops}), in what it wears now. With the
	 * gear rules a chest the armor table ranks lower than the worn one is left off.
	 */
	private static List<LivingGear.Change> wearDrops(ColdBot bot, GearShop shop, Map<LivingGear.Slot, Integer> gear, List<LivingGear.Piece> pieces)
	{
		final GearRules.Params rules = _gearRules;
		final LivingGear.Fit classFit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		List<LivingGear.Piece> allowed = pieces;
		if (rules != null)
		{
			final GearRules.Wearer wearer = wearerOf(bot, classFit);
			allowed = new ArrayList<>();
			for (LivingGear.Piece piece : pieces)
			{
				if ((piece != null) && GearRules.chestAllowed(gear, piece, wearer, bot.getLevel(), rules, shop.armor()))
				{
					allowed.add(piece);
				}
			}
		}
		if (rules == null)
		{
			return LivingGear.wearDrops(gear, allowed, classFit, bot.getLevel(), shop.items());
		}
		// A chest of another armor type the table ranks higher for its role (a heavy fighter's light set) is weighed in its own
		// armor type, as the shopping list weighs it; the rest are then weighed in the armor type it wears after that.
		final GearRules.Wearer wearer = wearerOf(bot, classFit);
		final List<LivingGear.Change> worn = new ArrayList<>();
		final List<LivingGear.Piece> rest = new ArrayList<>();
		for (LivingGear.Piece piece : allowed)
		{
			final LivingGear.Fit now = GearRules.wornFit(gear, classFit, wearer, bot.getLevel(), shop.items(), shop.armor());
			final boolean crossType = (piece.kind() == LivingGear.Kind.CHEST) && !piece.type().equals(now.armor()) && (shop.armor().scores(wearer.role(), LivingGear.allowedGrade(bot.getLevel()), piece.itemId()) != null);
			if (!crossType)
			{
				rest.add(piece);
			}
			else if (GearRules.chestAllowed(gear, piece, wearer, bot.getLevel(), rules, shop.armor()))
			{
				worn.addAll(LivingGear.wearDrops(gear, List.of(piece), GearRules.withArmor(classFit, piece.type()), bot.getLevel(), shop.items()));
			}
		}
		worn.addAll(LivingGear.wearDrops(gear, rest, GearRules.wornFit(gear, classFit, wearer, bot.getLevel(), shop.items(), shop.armor()), bot.getLevel(), shop.items()));
		return worn;
	}

	/**
	 * A cold bot looks at the gear that dropped while it hunted: it puts on what is better and fits its class, and keeps
	 * the rest, with the pieces it took off, as loot to sell in town.
	 * @param bot the bot
	 * @param dropped the items that dropped
	 * @param context the world (does nothing without gear kept per slot)
	 * @param events receives what it put on
	 * @return what the loot it keeps sells for
	 */
	public static long findDrops(ColdBot bot, List<Integer> dropped, Context context, List<DecisionLog.Event> events)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || dropped.isEmpty())
		{
			return 0L;
		}
		final LivingGear.Items items = shop.items();
		final LivingGear.Fit fit = fitOf(bot, shop);
		final List<LivingGear.Piece> pieces = new ArrayList<>();
		final List<String> kept = new ArrayList<>();
		long loot = 0;
		for (int itemId : dropped)
		{
			final LivingGear.Piece piece = items.piece(itemId);
			if (piece == null)
			{
				continue;
			}
			if (shop.wearable(itemId))
			{
				pieces.add(piece);
			}
			kept.add(piece.name());
			loot += piece.sellPrice();
		}
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		final List<LivingGear.Change> worn = wearDrops(bot, shop, gear, pieces);
		for (LivingGear.Change change : worn)
		{
			loot -= change.piece().sellPrice(); // worn, not sold
			kept.remove(change.piece().name());
			for (int itemId : change.removed())
			{
				final LivingGear.Piece old = items.piece(itemId);
				if (old != null)
				{
					loot += old.sellPrice();
				}
			}
			events.add(new DecisionLog.Event(null, "Found " + LivingGear.describe(change, fit) + " while hunting and put it on"));
		}
		if (!worn.isEmpty())
		{
			setGear(bot, gear, shop);
		}
		if (context.storage() != null)
		{
			// The pieces it did not put on, and the ones it took off, go into its bag as real items.
			final Map<Integer, Long> found = new TreeMap<>();
			final List<Integer> left = new ArrayList<>(dropped);
			for (LivingGear.Change change : worn)
			{
				left.remove(Integer.valueOf(change.piece().itemId()));
				change.removed().forEach(itemId -> found.merge(itemId, 1L, Long::sum));
			}
			for (int itemId : left)
			{
				if (items.piece(itemId) != null)
				{
					found.merge(itemId, 1L, Long::sum);
				}
			}
			if (!kept.isEmpty())
			{
				events.add(new DecisionLog.Event(null, "Picked up " + String.join(", ", kept) + " while hunting"));
			}
			pickUp(bot, found, context, events);
			return 0L;
		}
		if (!kept.isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Picked up " + String.join(", ", kept) + " while hunting, to sell in town"));
		}
		return Math.max(0L, loot);
	}

	/**
	 * The items a bot keeps whatever it is offered for them: the gear it will wear within a few levels that beats what it
	 * wears (the best for each slot), and the materials and recipe of the piece it has asked the Merchant to craft.
	 * Worked out again each time, so an item is released as soon as its reason is gone.
	 * @param bot the bot
	 * @param context the world
	 * @return item id to how many it keeps (empty without item storage)
	 */
	public static Map<Integer, Long> keep(ColdBot bot, Context context)
	{
		return keep(bot, context, Map.of(), true);
	}

	/** @return what {@link #keep} keeps for the bot's own sake, leaving out what it keeps for its clan (Phase 3) */
	public static Map<Integer, Long> ownKeep(ColdBot bot, Context context)
	{
		return keep(bot, context, Map.of(), false);
	}

	/** @param found items it is about to pick up, weighed as if it held them already */
	private static Map<Integer, Long> keep(ColdBot bot, Context context, Map<Integer, Long> found, boolean forClan)
	{
		final Map<Integer, Long> keep = new HashMap<>();
		final Storage storage = context.storage();
		if (storage == null)
		{
			return keep;
		}
		final Map<Integer, Long> held = bot.getItems().held();
		found.forEach((itemId, count) -> held.merge(itemId, count, Long::sum));
		if (held.isEmpty())
		{
			return keep;
		}
		// The noblesse path's items wait in the bag for the quest that hands them over.
		for (Map.Entry<Integer, Long> pathItem : pathItems(bot).entrySet())
		{
			final long have = held.getOrDefault(pathItem.getKey(), 0L);
			if (have > 0L)
			{
				keep.merge(pathItem.getKey(), Math.min(have, pathItem.getValue()), Math::max);
			}
		}
		// Q620's Antique Brooch waits for Q119, which it opens (side gate item:7262).
		final long brooch = held.getOrDefault(Sepulchers.ANTIQUE_BROOCH, 0L);
		if ((brooch > 0L) && !bot.questDone(119) && (context.quests() != null) && (context.quests().plan(119) != null)) // (sold when Q119 is not walked)
		{
			keep.put(Sepulchers.ANTIQUE_BROOCH, brooch);
		}
		// A B-grade weapon of Q234's list waits for Fate's Whisper's last stop while the bot walks it.
		final ColdQuest.State fate = (context.quests() == null) ? null : questState(bot, context);
		if ((fate != null) && !fate.finished() && fate.quests().contains(234))
		{
			for (int weapon : FATE_WEAPONS)
			{
				final long count = held.getOrDefault(weapon, 0L);
				if (count > 0L)
				{
					keep.put(weapon, count);
				}
			}
		}
		if (held.containsKey(FishRewards.PROOF))
		{
			keep.put(FishRewards.PROOF, held.get(FishRewards.PROOF)); // no shop buys a Proof of Catching a Fish: kept for the guild's skills
		}
		for (int coupon : new int[]
		{
			COUPON_D,
			COUPON_C
		})
		{
			final long coupons = held.getOrDefault(coupon, 0L);
			if (coupons > 0L)
			{
				keep.put(coupon, coupons); // never sold: they are swapped for shadow weapons
			}
		}
		if (bot.getClanId() != 0L)
		{
			for (int clanItem : ClanRules.HANDED_IN)
			{
				final long held1 = held.getOrDefault(clanItem, 0L);
				if (held1 > 0L)
				{
					keep.put(clanItem, held1); // never sold: the clan's director hands it to the clan warehouse for a level-up
				}
			}
		}
		final GearShop shop = context.gear();
		final Augments.Rules augments = ((shop != null) && _augments) ? shop.augments() : null;
		if ((augments != null) && (bot.getGear() != null))
		{
			// The one Life Stone of its next augmentation, and the gemstones of the fee it holds, are not sold, when it can complete it (it holds or can pay the whole fee): the weapon is augmented in a town with a Blacksmith.
			// Only while it expects to keep that weapon by its grade and the grade horizon (the shopping wish is left out here: keep() runs on every pickup). Otherwise they sell like loot.
			// shortcut: a stone is not held back for a later weapon of its band, upgrade by keeping it once the next grade's weapon is bought
			final int weapon = gearOf(bot).getOrDefault(LivingGear.Slot.WEAPON, 0);
			final boolean stays = Augments.keeps(LivingGear.weaponGrade(gearOf(bot), shop.items()), LivingGear.allowedGrade(bot.getLevel()), bot.getLevel(), LivingGear.nextGradeLevel(bot.getLevel()), storage.futureGearLevels(), false);
			(stays ? Augments.keep(weapon, bot.getAugWeapon() == weapon, held, bot.getLevel(), augments, storage.usedPrice(augments.gemstoneId(weapon)), upgradeBudget(bot, bot.getAdena(), context)) : Map.<Integer, Long> of()).forEach((itemId, count) -> keep.merge(itemId, count, Long::sum));
		}
		if ((shop != null) && (bot.getGear() != null))
		{
			final LivingGear.Items items = shop.items();
			final List<LivingGear.Piece> pieces = new ArrayList<>();
			for (Map.Entry<Integer, Long> entry : held.entrySet())
			{
				final LivingGear.Piece piece = shop.wearable(entry.getKey()) ? items.piece(entry.getKey()) : null;
				for (long copy = 0; (piece != null) && (copy < Math.min(2L, entry.getValue())); copy++)
				{
					pieces.add(piece); // two of a ring or an earring can both be worn
				}
			}
			if (!pieces.isEmpty())
			{
				final Map<LivingGear.Slot, Integer> now = gearOf(bot);
				final Map<LivingGear.Slot, Integer> later = new EnumMap<>(LivingGear.Slot.class);
				later.putAll(now);
				final int level = bot.getLevel() + Math.max(0, storage.futureGearLevels());
				LivingGear.wearDrops(later, pieces, fitOf(shop, bot.getClassId(), bot.getId(), level), level, items);
				for (Map.Entry<LivingGear.Slot, Integer> entry : later.entrySet())
				{
					if ((entry.getValue() != null) && !entry.getValue().equals(now.get(entry.getKey())))
					{
						keep.merge(entry.getValue(), 1L, Long::sum);
					}
				}
			}
		}
		final Workshop workshop = context.workshop();
		final GearOrders.Order order = (workshop == null) ? null : workshop.gearOrder(bot.getId());
		if ((order != null) && (order.state() == GearOrders.State.WISH))
		{
			for (GearCrafting.Recipe recipe : workshop.gearRecipes())
			{
				if (recipe.productId() == order.productId())
				{
					recipe.ingredients().forEach((itemId, count) -> keep.merge(itemId, (long) count, Long::sum));
					keep.merge(recipe.recipeItemId(), 1L, Long::sum);
					break;
				}
			}
		}
		// Its pet's items stay with it: the collar or flute, and the food and revive scrolls of a bot that has one.
		final boolean hasPet = PET_KEPT.stream().anyMatch(held::containsKey);
		for (Map.Entry<Integer, Long> entry : held.entrySet())
		{
			if (PET_KEPT.contains(entry.getKey()) || (hasPet && (PET_FOODS.contains(entry.getKey()) || PET_REVIVE_ITEMS.contains(entry.getKey()))))
			{
				keep.merge(entry.getKey(), entry.getValue(), Long::sum);
			}
		}
		// Its Harvester and every seed stay with it, whatever the manor is doing now (in maintenance, or in a zone without a castle): the vendor pays half for them.
		final Manor manor = _manor;
		if (manor != null)
		{
			for (Map.Entry<Integer, Long> entry : held.entrySet())
			{
				if ((entry.getKey() == ManorPlanner.HARVESTER) || manor.isSeed(entry.getKey()))
				{
					keep.put(entry.getKey(), entry.getValue());
				}
			}
		}
		// A castle lord keeps the crystals of one wyvern ride.
		final long wyvernKeep = BotMounts.wyvernCrystalsToKeep(_wyverns && (ClanHooks.castleTown(bot) != null), held.getOrDefault(BotMounts.WYVERN_CRYSTAL, 0L));
		if (wyvernKeep > 0L)
		{
			keep.merge(BotMounts.WYVERN_CRYSTAL, wyvernKeep, Long::sum);
		}
		// The Beast Farm spices it carries are never sold (BeastFeeding): it feeds beasts and a tamed beast with them.
		for (int spice : BeastFeeding.SPICES)
		{
			final long spices = held.getOrDefault(spice, 0L);
			if (spices > 0L)
			{
				keep.merge(spice, spices, Long::sum);
			}
		}
		// Every piece the Blacksmith of Mammon (spawned now, and the bot could reach him) would unseal for it is kept, and the Ancient Adena it saves up to pay for
		// them (so what it picks up before the trip is not sold on the way: the plan is worked out as if it could already pay). Else both are sold as before.
		final Map<Integer, Integer> planned = new HashMap<>();
		for (MammonRules.Unseal unseal : plannedUnseals(bot, context))
		{
			if (bot.getItems().held().getOrDefault(unseal.sealedId(), 0L) > planned.getOrDefault(unseal.sealedId(), 0))
			{
				keep.merge(unseal.sealedId(), 1L, Long::sum); // a copy in its bag (a worn one is not for sale anyway)
			}
			planned.merge(unseal.sealedId(), 1, Integer::sum);
			keep.merge(SevenSignsRules.ANCIENT_ADENA, unseal.ancientAdena(), Long::sum);
		}
		// A member keeps its seal stones for its priest, and so does a bot that may join (it joins when it leaves town, after the sale): the vendor never
		// sees them. Ancient Adena is kept only for what Mammon would do for it (an unsealing above, a dual below), at most its cost; the rest sells to the town trader like loot, at its price (Feature.ini AncientAdenaPrice).
		if ((signsState() != null) && (isMember(bot, signsState()) || ((bot.getId() > 0) && (ClassPath.tier(bot.getClassId()) >= SevenSignsRules.JOIN_CLASS_TIER))))
		{
			for (int itemId : new int[] {SevenSignsRules.STONE_BLUE, SevenSignsRules.STONE_GREEN, SevenSignsRules.STONE_RED})
			{
				final long count = held.getOrDefault(itemId, 0L);
				if (count > 0L)
				{
					keep.merge(itemId, count, Long::sum);
				}
			}
		}
		// The swords of a dual it can have made are kept for the blacksmith, and once it holds one, the exchange's crystals too.
		final GearShop smiths = context.gear();
		final LivingGear.Fit smithFit = ((smiths == null) || (bot.getGear() == null)) ? null : fitOf(smiths, bot.getClassId(), bot.getId(), bot.getLevel());
		if ((smithFit != null) && smithFit.weapons().contains("DUAL"))
		{
			final Map<LivingGear.Slot, Integer> smithGear = gearOf(bot);
			for (LivingGear.Smithing smithing : smiths.smithings())
			{
				if (smithing.parts().stream().noneMatch(held::containsKey) || !smithable(bot, smiths, smithFit, smithGear, smithing))
				{
					continue;
				}
				for (int part : new HashSet<>(smithing.parts()))
				{
					final long need = smithing.parts().stream().filter(id -> id == part).count(); // a pair takes two
					keep.merge(part, Math.min(need, held.getOrDefault(part, 0L)), Long::max);
				}
				smithing.items().forEach((item, count) -> keep.merge(item, Math.min(count, held.getOrDefault(item, 0L)), Long::max));
			}
		}
		// A dual wielder keeps the Ancient Adena of the Mammon dual it would have made (at most its cost) on top of the unsealings' share kept above:
		// the unsealings come first, so the dual only ever takes what is above their share (freeAncientAdena).
		final long forDual = mammonDualSaving(bot, context);
		if (forDual > 0L)
		{
			keep.merge(SevenSignsRules.ANCIENT_ADENA, forDual, Long::sum);
		}
		// A crafter keeps the crystals it can use in its own crafts, up to its reserve: only the spare ones sell.
		final int grade = Crystallizer.grade(bot.getClassId(), bot.getLevel());
		if ((grade > 0) && (storage.crystalKeep() > 0L))
		{
			for (Map.Entry<Integer, Long> entry : held.entrySet())
			{
				final int crystal = Crystallizer.crystalGrade(entry.getKey());
				if ((crystal > 0) && (crystal <= grade))
				{
					keep.merge(entry.getKey(), Math.min(entry.getValue(), storage.crystalKeep()), Long::sum);
				}
			}
		}
		// A grand boss lair's entry items (Portal Stone, Floating Stone, Blooded Fabric, the Frintezza scroll) are never sold: the raid needs them.
		for (int item : GrandBossEntry.ENTRY_ITEMS)
		{
			final long count = held.getOrDefault(item, 0L);
			if (count > 0L)
			{
				keep.merge(item, count, Long::sum);
			}
		}
		if (forClan)
		{
			ClanHooks.clanKeeps(bot, context, held, keep);
		} // a living clan's member keeps a piece a clanmate would wear and the materials its clan's craft needs
		return keep;
	}

	/**
	 * Living clans (Phase 3): the piece a bot would wish for now in the shops of its nearest town, as it would save up for it: with
	 * the gear rules, their next step (as its own town visit picks it); without, the gear milestone first.
	 * @return the piece, or null when it wants none (or gear is not kept per slot)
	 */
	public static LivingGear.Change clanWish(ColdBot bot, Context context)
	{
		final GearShop shop = context.gear();
		final Town town = ((shop == null) || (bot.getGear() == null)) ? null : context.catalog().nearestShoppingTown(point(bot));
		if (town == null)
		{
			return null;
		}
		final GearRules.Params rules = _gearRules;
		// Only what is for sale: the clan buys it outright, so a piece only a crafter makes is left to the clan's craft goal (with GearTrade off nothing comes from nothing).
		if (rules != null)
		{
			final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
			// Shop offers only: the director prices the goal as a shop sale, and a second-hand piece already reaches it as the town stock's own seller.
			return GearRules.wish(gearOf(bot), fit, wearerOf(bot, fit), bot.getLevel(), upgradeBudget(bot, bot.getAdena(), context), offersIn(shop, town, bot.getId()), shop.items(), rules, shop.armor(), resaleIn(bot, town, context, shop), gearValue(bot, context), weaponCover(bot, town, context, gearOf(bot), fit));
		}
		final LivingGear.Fit classFit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		return coveredWish(weaponCover(bot, town, context, gearOf(bot), classFit), gearOf(bot), classFit, bot.getLevel(), offersIn(shop, town, bot.getId()), shop.items(), gearValue(bot, context), gearHorizon(bot, context), wishCap(bot, context));
	}

	/** @return how far its gear is behind what its level allows (higher is weaker; 0 without gear kept per slot) */
	public static int gearBehind(ColdBot bot, Context context)
	{
		final GearShop shop = context.gear();
		return ((shop == null) || (bot.getGear() == null)) ? 0 : LivingGear.behind(gearOf(bot), bot.getLevel(), shop.items());
	}

	/** @return whether the bot wears this item */
	public static boolean wears(ColdBot bot, int itemId)
	{
		return (bot.getGear() != null) && gearOf(bot).containsValue(itemId);
	}

	/**
	 * Looted supplies the bot uses join its stocks instead of its bag, as a quest reward's do (FPC-473): healing potions to
	 * its potions, the arrows its bow fires to its arrows, and the shots it fires (a newbie shot counts as the no grade one
	 * of its kind) to its shots. Before this they were sold as loot while it bought the same supplies at the grocer.
	 * @return what is left for the bag
	 */
	public static Map<Integer, Long> toSupplies(ColdBot bot, Map<Integer, Long> found)
	{
		Map<Integer, Long> rest = null;
		for (Map.Entry<Integer, Long> entry : found.entrySet())
		{
			final int itemId = entry.getKey();
			final long count = entry.getValue();
			final int shot = (noGradeShot(itemId) != 0) ? noGradeShot(itemId) : itemId;
			boolean used = true;
			if (count <= 0L)
			{
				used = false;
			}
			else if (LivingSupplies.healOf(itemId) > 0.0)
			{
				bot.addPotions(itemId, count);
			}
			else if ((itemId != 0) && (bot.getArrowItem() == itemId))
			{
				bot.setArrows(itemId, bot.getArrows() + count);
			}
			else if ((bot.getShotItem() != 0) && (bot.getShotItem() == shot))
			{
				bot.setSoulshots(bot.getSoulshots() + count);
			}
			else
			{
				used = false;
			}
			if (used && (rest == null))
			{
				rest = new TreeMap<>(found);
			}
			if (used)
			{
				rest.remove(itemId);
			}
		}
		return (rest == null) ? found : rest;
	}

	/**
	 * A bot picks up what a stretch of hunting dropped, as real items in its bag. A full bag leaves the least valuable
	 * unprotected item behind for something better, and with only protected items left it stops picking up loot.
	 * @param bot the bot
	 * @param found item id to how many dropped
	 * @param context the world (does nothing without item storage)
	 * @param events receives what it left behind
	 */
	public static void pickUp(ColdBot bot, Map<Integer, Long> found, Context context, List<DecisionLog.Event> events)
	{
		final Storage storage = context.storage();
		if ((storage == null) || found.isEmpty())
		{
			return;
		}
		found = toSupplies(bot, found);
		if (found.isEmpty())
		{
			return;
		}
		final BotItems.Catalog catalog = storage.catalog();
		final int limit = storage.carryLimit(bot);
		final long loadLimit = storage.loadLimit(bot);
		final Map<Integer, Long> keep = keep(bot, context, found, true);
		final Map<Integer, Long> dropped = new TreeMap<>();
		final Map<Integer, Long> missed = new TreeMap<>();
		for (Map.Entry<Integer, Long> entry : found.entrySet())
		{
			final BotItems.Pickup pickup = bot.getItems().pickUp(entry.getKey(), entry.getValue(), limit, loadLimit, keep, catalog);
			pickup.dropped().forEach((itemId, count) -> dropped.merge(itemId, count, Long::sum));
			if (pickup.taken() < entry.getValue())
			{
				missed.merge(entry.getKey(), entry.getValue() - pickup.taken(), Long::sum);
			}
		}
		if (!dropped.isEmpty())
		{
			events.add(new DecisionLog.Event("bag-full-drop", "Its bag is full: left " + describe(dropped, storage) + " behind for better loot"));
		}
		if (!missed.isEmpty())
		{
			if (bot.getItems().onlyKept(keep, catalog))
			{
				events.add(new DecisionLog.Event("bag-full-kept", "Its bag is full of things it keeps: stops picking up loot until it frees space in town"));
			}
			else
			{
				events.add(new DecisionLog.Event("bag-full", "Its bag is full: left " + describe(missed, storage) + " where it lay, worth less than what it carries"));
			}
		}
		refreshWorth(bot, context);
	}

	/**
	 * Whether its bag is nearly full, so a town visit is due before it has to leave loot lying: its slots against the
	 * share of the bag {@link Storage#townAt()} names. A trip that would free nothing (only kept items in the bag, and no
	 * room for them in the warehouse) is blocked, so it does not walk to town and back for nothing.
	 * @return the reason and the blocker, each null when there is none
	 */
	static String[] bagErrand(ColdBot bot, Context context)
	{
		final Storage storage = context.storage();
		final String[] none =
		{
			null,
			null
		};
		if ((storage == null) || bot.getItems().isEmpty())
		{
			return none;
		}
		final BotItems.Catalog catalog = storage.catalog();
		final int limit = storage.carryLimit(bot);
		final int used = bot.getItems().carriedSlots(catalog);
		final long loadLimit = storage.loadLimit(bot);
		final long load = bot.getItems().carriedWeight(catalog);
		final boolean bySlots = used >= Math.max(1.0, Math.ceil(limit * storage.townAt()));
		final boolean byWeight = (loadLimit < Long.MAX_VALUE) && (load > 0) && (load >= Math.ceil(Math.max(0L, loadLimit) * storage.townAt()));
		if (!bySlots && !byWeight)
		{
			return none;
		}
		final String reason = bySlots ? ("Bag nearly full (" + used + " of " + Math.max(0, limit) + " slots)") : ("Bag nearly too heavy (" + DecisionLog.num(load) + " of " + DecisionLog.num(Math.max(0L, loadLimit)) + " weight for loot)");
		final boolean frees = bot.getItems().visitFrees(keep(bot, context), storage.warehouseLimit(bot), catalog, storage.market(bot, bot.getTown()));
		return new String[]
		{
			reason,
			frees ? null : "it holds only things it keeps and its warehouse has no room for them"
		};
	}

	/** Works out again what its unprotected items fetch at the vendor (part of the purse it plans with). */
	public static void refreshWorth(ColdBot bot, Context context)
	{
		final Storage storage = context.storage();
		bot.setItemsWorth((storage == null) ? 0L : bot.getItems().worth(keep(bot, context), storage.catalog()));
	}

	/** @return items in plain words, such as "3 Iron Ore, Short Sword" */
	private static String describe(Map<Integer, Long> items, Storage storage)
	{
		final List<String> parts = new ArrayList<>();
		for (Map.Entry<Integer, Long> entry : items.entrySet())
		{
			final String name = storage.name(entry.getKey());
			parts.add(((entry.getValue() > 1) ? (DecisionLog.num(entry.getValue()) + " ") : "") + ((name == null) ? ("item " + entry.getKey()) : name));
		}
		return String.join(", ", parts);
	}

	/**
	 * In town, a bot sorts its items. It first puts on any piece it saved that it can wear now, then sells every item it
	 * no longer keeps: vendor-only items to the NPC vendor, the rest to the town trader at the trader's price while the
	 * trader has room for them. It puts the items it keeps into its warehouse while there is room, then what the trader
	 * could not take, to offer again on a later visit. Any old loot value it still has is paid out too.
	 * @param bot the bot
	 * @param town the town it is in
	 * @param context the world
	 * @param events receives what it did
	 * @return the adena it got
	 */
	public static long sellItems(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		long paid = 0;
		if (bot.getLoot() > 0)
		{
			// The loot value from before items were kept by id: sold as one lot, as it always was.
			final long sold = bot.getLoot();
			EconomyLedger.get().money(EconomyLedger.Flow.LOOT_SALES, bot, town.name(), sold);
			EconomyLedger.get().move(EconomyLedger.Move.VENDORED, town.name(), EconomyLedger.MIXED_LOOT, 0L, sold);
			bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + sold));
			bot.setLoot(0L);
			paid += sold;
		}
		sellCrops(bot, town, context, events);
		final Storage storage = context.storage();
		if ((storage == null) || bot.getItems().isEmpty())
		{
			if (paid >= LOOT_LOG_MIN)
			{
				events.add(new DecisionLog.Event(null, "Sold its loot in " + town.name() + " for " + DecisionLog.num(paid) + " adena"));
			}
			bot.setItemsWorth(0L);
			return paid;
		}
		wearSaved(bot, context, events);
		crystallize(bot, town, context, events);
		fishingGuild(bot, town, context, events);
		final BotItems.Catalog catalog = storage.catalog();
		final BotItems.Visit visit = bot.getItems().visit(keep(bot, context), storage.warehouseLimit(bot), catalog, storage.market(bot, town.name()));
		long traded = 0;
		for (Map.Entry<Integer, Long> entry : visit.traded().entrySet())
		{
			// Paid once: the items are the trader's from here on, and what a buyer pays for them later goes to no bot.
			final long unit = Math.max(0L, storage.traderPrice(entry.getKey()));
			final long adena = ((unit > 0L) && (entry.getValue() > (ColdEconomy.MAX_ADENA / unit))) ? ColdEconomy.MAX_ADENA : (unit * entry.getValue());
			traded = Math.min(ColdEconomy.MAX_ADENA, traded + adena);
			storage.toTrader(bot, town.name(), entry.getKey(), entry.getValue());
			EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_TRADER, town.name(), entry.getKey(), entry.getValue(), adena);
		}
		if (traded > 0)
		{
			EconomyLedger.get().money(EconomyLedger.Flow.TRADER_SALES, bot, town.name(), traded);
			bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + traded));
		}
		if (!visit.traded().isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Sold " + describe(visit.traded(), storage) + " to the trader in " + town.name() + " for " + DecisionLog.num(traded) + " adena"));
		}
		paid += traded;
		long vendored = 0;
		final Map<Integer, Long> priced = new TreeMap<>(); // what the vendor paid for; a starter piece worth nothing is left behind unlogged
		for (Map.Entry<Integer, Long> entry : visit.sold().entrySet())
		{
			final long unit = Math.max(0L, catalog.vendorPrice(entry.getKey()));
			final long adena = Math.min(ColdEconomy.MAX_ADENA, unit * entry.getValue());
			vendored = Math.min(ColdEconomy.MAX_ADENA, vendored + adena);
			EconomyLedger.get().move(EconomyLedger.Move.VENDORED, town.name(), entry.getKey(), entry.getValue(), adena);
			if (unit > 0L)
			{
				priced.put(entry.getKey(), entry.getValue());
			}
		}
		if (vendored > 0)
		{
			EconomyLedger.get().money(EconomyLedger.Flow.LOOT_SALES, bot, town.name(), vendored);
			bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + vendored));
		}
		paid += vendored;
		if (!priced.isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Sold " + describe(priced, storage) + " to the vendor in " + town.name() + " for " + DecisionLog.num(paid - traded) + " adena"));
		}
		else if ((paid - traded) >= LOOT_LOG_MIN)
		{
			events.add(new DecisionLog.Event(null, "Sold its loot in " + town.name() + " for " + DecisionLog.num(paid - traded) + " adena"));
		}
		if (!visit.stored().isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Put " + describe(visit.stored(), storage) + " in its warehouse to keep"));
		}
		if (!visit.unsold().isEmpty())
		{
			events.add(new DecisionLog.Event(null, "The trader in " + town.name() + " buys no more " + describe(visit.unsold(), storage) + " for now: keeps them to offer again"));
		}
		if (visit.full())
		{
			events.add(new DecisionLog.Event("warehouse-full", "Its warehouse is full: carries the rest of what it keeps"));
		}
		refreshWorth(bot, context); // what it kept for the trader still counts
		return paid;
	}

	private static volatile boolean _fishRewards = true; // module.ini BotFishingRewards

	/** @param on module.ini BotFishingRewards: whether bots open catches and use the Fishing Guild at a town visit */
	public static void setFishRewards(boolean on)
	{
		_fishRewards = on;
	}

	/**
	 * At the Fishing Guild member of the town a bot opens the fish and chests that are worth opening, exchanges the oil, scales, gems and bones that
	 * are worth more as proofs than sold, and learns the Expand Inventory / Expand Storage level its proofs pay for ({@link FishRewards}). It exchanges only when its bag is crowded
	 * (nearly as full as the share that sends it to town) or it already holds proofs; skills not tracked: nothing but a sale.
	 */
	// shortcut: every town counts as having a Fishing Guild member and a hot bot does not walk to him (the row settles it in place), upgrade when guild NPC locations are in the catalog
	// shortcut: proofs are kept forever by a bot below level 10 or with every level learned, upgrade to selling them if that piles up
	private static void fishingGuild(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final Storage storage = context.storage();
		final FishRewards.Data data = ((storage == null) || !_fishRewards) ? null : storage.fishRewards();
		if ((data == null) || bot.getItems().isEmpty())
		{
			return;
		}
		final BotItems.Catalog catalog = storage.catalog();
		final Map<Integer, Integer> known = SkillPlanner.decode(bot.getSkills());
		final boolean pressed = bot.getItems().held().getOrDefault(FishRewards.PROOF, 0L) > 0L || (bot.getItems().carriedSlots(catalog) >= Math.max(1.0, Math.ceil(storage.carryLimit(bot) * storage.townAt())));
		final FishRewards.Bag bag = new FishRewards.Bag()
		{
			@Override
			public long held(int itemId)
			{
				return bot.getItems().held().getOrDefault(itemId, 0L);
			}
			
			@Override
			public void take(int itemId, long count)
			{
				bot.getItems().remove(itemId, count);
			}
			
			@Override
			public void give(int itemId, long count)
			{
				bot.getItems().takeIn(itemId, count);
			}
		};
		final FishRewards.Result done = FishRewards.visit(data, bag, itemId -> Math.max(0L, catalog.vendorPrice(itemId)), known, bot.getLevel(), pressed, bot.getItems().held().keySet(), context.random());
		if (!done.any())
		{
			return;
		}
		if (!done.opened().isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Opened " + describe(done.opened(), storage) + " in " + town.name() + " into " + (done.got().isEmpty() ? "nothing" : describe(done.got(), storage)) + ": worth more than selling them"));
		}
		if (!done.exchanged().isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Exchanged " + describe(done.exchanged(), storage) + " at the Fisherman in " + town.name() + " for " + DecisionLog.num(done.proofs()) + " Proof of Catching a Fish: worth more than selling them"));
		}
		for (FishRewards.Step step : done.learned())
		{
			final boolean bag1 = step.skillId() == FishRewards.INVENTORY_SKILL;
			events.add(new DecisionLog.Event(null, "Used " + DecisionLog.num(step.proofs()) + " Proof of Catching a Fish for " + (bag1 ? "Expand Inventory " : "Expand Storage ") + step.level() + ": " + (bag1 ? "bag" : "warehouse") + " +" + FishRewards.SLOTS_PER_LEVEL + " slots (" + (step.level() * FishRewards.SLOTS_PER_LEVEL) + " in all)"));
		}
		if (!done.learned().isEmpty())
		{
			bot.setSkills(SkillPlanner.encode(known));
		}
		refreshWorth(bot, context);
	}

	/**
	 * A crafter breaks down, on its town visit, the gear in its bag and warehouse that is worth more as crystals: drops it
	 * will not wear, and pieces the trader takes no more of (then the piece is only worth the NPC vendor's price). Gear it
	 * keeps for itself, an order's materials and the sets on the protected list are never crystallized.
	 */
	private static void crystallize(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final Storage storage = context.storage();
		final Crystallizer.Items items = (storage == null) ? null : storage.crystalItems();
		final int grade = Crystallizer.grade(bot.getClassId(), bot.getLevel());
		if ((items == null) || (grade < 1) || bot.getItems().isEmpty())
		{
			return;
		}
		final BotItems.Catalog catalog = storage.catalog();
		final BotItems.Market market = storage.market(bot, town.name());
		final IntToLongFunction value = itemId -> ((market != null) && !market.vendorOnly(itemId) && (market.room(itemId) > 0L)) ? storage.traderPrice(itemId) : catalog.vendorPrice(itemId);
		final Map<Integer, Long> chosen = Crystallizer.choose(bot.getItems().held(), keep(bot, context), grade, items, value, value);
		if (chosen.isEmpty())
		{
			return;
		}
		final Map<Integer, Long> broken = new TreeMap<>();
		for (Map.Entry<Integer, Long> entry : chosen.entrySet())
		{
			if (bot.getItems().remove(entry.getKey(), entry.getValue()))
			{
				broken.put(entry.getKey(), entry.getValue());
				EconomyLedger.get().move(EconomyLedger.Move.CRYSTALLIZED, town.name(), entry.getKey(), entry.getValue(), 0L);
			}
		}
		final Map<Integer, Long> crystals = Crystallizer.crystals(broken, items);
		crystals.forEach((crystal, count) ->
		{
			bot.getItems().takeIn(crystal, count);
			EconomyLedger.get().move(EconomyLedger.Move.CRYSTALS_MADE, town.name(), crystal, count, 0L);
		});
		if (!crystals.isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Crystallized " + describe(broken, storage) + " into " + describe(crystals, storage) + ": worth more as crystals than sold as they are"));
		}
	}

	/**
	 * A crafter's outgrown piece, taken off for a better one: broken down into crystals (which go into its bag) when that is
	 * worth more than the vendor pays for it. It bought the piece to wear, not to break down, so only its sale value counts.
	 * @return whether it was crystallized
	 */
	private static boolean crystallizeOld(ColdBot bot, int itemId, long sellPrice, Town town, Context context)
	{
		final Crystallizer.Yield yield = crystallizes(bot, itemId, sellPrice, town, context);
		if (yield == null)
		{
			return false;
		}
		final int crystal = yield.crystalItem();
		bot.getItems().takeIn(crystal, yield.crystals());
		EconomyLedger.get().move(EconomyLedger.Move.CRYSTALLIZED, town.name(), itemId, 1L, 0L);
		EconomyLedger.get().move(EconomyLedger.Move.CRYSTALS_MADE, town.name(), crystal, yield.crystals(), 0L);
		return true;
	}

	/** @return what breaking the piece down gives when the bot would (it can and the crystals are worth more than the sale), else null */
	private static Crystallizer.Yield crystallizes(ColdBot bot, int itemId, long sellPrice, Town town, Context context)
	{
		final Storage storage = context.storage();
		final Crystallizer.Items items = (storage == null) ? null : storage.crystalItems();
		final int grade = Crystallizer.grade(bot.getClassId(), bot.getLevel());
		final Crystallizer.Yield yield = (items == null) ? null : items.yield(itemId);
		if ((yield == null) || (grade < yield.grade()) || items.isProtected(itemId) || (town == null))
		{
			return null;
		}
		final BotItems.Market market = storage.market(bot, town.name());
		final int crystal = yield.crystalItem();
		final long value = ((market != null) && (market.room(crystal) > 0L)) ? storage.traderPrice(crystal) : storage.catalog().vendorPrice(crystal);
		return Crystallizer.worthIt(yield, sellPrice, value) ? yield : null;
	}

	/**
	 * @param bot a bot
	 * @param itemId a piece of gear
	 * @param context the world
	 * @return how much the piece beats what the bot wears in the slot it would go to, when it would put it on now; 0 when
	 *         it would not (not its class, above its grade, no better, or no gear kept per slot)
	 */
	public static int wearGain(ColdBot bot, int itemId, Context context)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || (bot.getGear() == null) || !shop.wearable(itemId))
		{
			return 0;
		}
		final LivingGear.Piece piece = shop.items().piece(itemId);
		if (piece == null)
		{
			return 0;
		}
		final List<LivingGear.Change> worn = wearDrops(bot, shop, gearOf(bot), List.of(piece));
		return worn.isEmpty() ? 0 : Math.max(0, worn.get(0).gain());
	}

	/**
	 * Hands each piece of gear in the loot to the member who would put it on and gains the most from it, as players roll for
	 * a piece they need (FPC-353). A piece its owner already wants stays with it; a piece nobody can use stays where the
	 * even split put it, to be sold.
	 * @param loot per member, the drops (moved in place)
	 * @param members the members, in the same order
	 * @param life the world
	 */
	public static void fitRaidGear(List<List<RaidLoot.Drop>> loot, List<ColdBot> members, ColdLife.Context life)
	{
		for (int owner = 0; owner < loot.size(); owner++)
		{
			final List<RaidLoot.Drop> mine = loot.get(owner);
			for (int k = mine.size() - 1; k >= 0; k--)
			{
				final RaidLoot.Drop drop = mine.get(k);
				if ((drop.itemId() == DropYield.ADENA) || (ColdLife.wearGain(members.get(owner), drop.itemId(), life) > 0))
				{
					continue;
				}
				int best = -1;
				int bestGain = 0;
				for (int i = 0; i < members.size(); i++)
				{
					final int gain = (i == owner) ? 0 : ColdLife.wearGain(members.get(i), drop.itemId(), life);
					if (gain > bestGain)
					{
						best = i;
						bestGain = gain;
					}
				}
				if (best >= 0)
				{
					mine.remove(k);
					loot.get(best).add(drop);
				}
			}
		}
	}

	/**
	 * Puts on a piece of raid loot when it beats what the bot wears (FPC-353): the piece it takes off goes into its bag (or,
	 * without item storage, to its loot value) to sell or keep on its town visit like any find.
	 * @return whether it put the piece on
	 */
	public static boolean wearRaidPiece(ColdBot bot, int itemId, Context context, List<DecisionLog.Event> events)
	{
		if (wearGain(bot, itemId, context) <= 0)
		{
			return false;
		}
		final GearShop shop = context.gear();
		final LivingGear.Items items = shop.items();
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		final List<LivingGear.Change> worn = wearDrops(bot, shop, gear, List.of(items.piece(itemId)));
		if (worn.isEmpty())
		{
			return false;
		}
		for (int removed : worn.get(0).removed())
		{
			if (context.storage() != null)
			{
				bot.getItems().takeIn(removed, 1L);
			}
			else
			{
				final LivingGear.Piece old = items.piece(removed);
				bot.setLoot(Math.min(ColdEconomy.MAX_ADENA, bot.getLoot() + ((old == null) ? 0L : old.sellPrice())));
			}
		}
		setGear(bot, gear, shop);
		events.add(new DecisionLog.Event(null, "Took " + LivingGear.describe(worn.get(0), fit) + " from the raid and put it on"));
		return true;
	}

	/** Puts on the saved pieces it can wear now and that beat what it wears; what it takes off goes into its bag. */
	private static void wearSaved(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || (bot.getGear() == null))
		{
			return;
		}
		final LivingGear.Items items = shop.items();
		final List<LivingGear.Piece> pieces = new ArrayList<>();
		final ColdQuest.State fate = (context.quests() == null) ? null : questState(bot, context);
		final boolean onFate = (fate != null) && !fate.finished() && fate.quests().contains(234); // Q234's weapon waits in the bag for Reorin, never put on
		for (Map.Entry<Integer, Long> entry : bot.getItems().held().entrySet())
		{
			final LivingGear.Piece piece = (shop.wearable(entry.getKey()) && !(onFate && FATE_WEAPONS.contains(entry.getKey()))) ? items.piece(entry.getKey()) : null;
			for (long copy = 0; (piece != null) && (copy < Math.min(2L, entry.getValue())); copy++)
			{
				pieces.add(piece);
			}
		}
		if (pieces.isEmpty())
		{
			return;
		}
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		final List<LivingGear.Change> worn = wearDrops(bot, shop, gear, pieces);
		if (worn.isEmpty())
		{
			return;
		}
		final Map<Integer, Long> used = new TreeMap<>();
		worn.forEach(change -> used.merge(change.piece().itemId(), 1L, Long::sum));
		final Map<Integer, Long> held = bot.getItems().held();
		for (Map.Entry<Integer, Long> entry : used.entrySet())
		{
			if (held.getOrDefault(entry.getKey(), 0L) < entry.getValue())
			{
				return; // not held after all: wear nothing rather than make a piece out of thin air
			}
		}
		used.forEach((itemId, count) -> bot.getItems().remove(itemId, count));
		for (LivingGear.Change change : worn)
		{
			change.removed().forEach(itemId -> bot.getItems().takeIn(itemId, 1L));
			events.add(new DecisionLog.Event(null, "Put on " + LivingGear.describe(change, fit) + " it had saved"));
		}
		setGear(bot, gear, shop);
	}

	/**
	 * @param bot a bot
	 * @param shop the gear shop, or null for bots that buy whole tiers
	 * @param tierStep levels per whole gear tier
	 * @return its weapon grade and its armor grade (0 no grade to 5 S)
	 */
	static int[] gradesOf(ColdBot bot, GearShop shop, int tierStep)
	{
		if ((shop != null) && (bot.getGear() != null))
		{
			final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
			final int weapon = LivingGear.weaponGrade(gear, shop.items());
			final int armor = Math.max(0, LivingGear.allowedGrade(bot.getLevel()) - LivingGear.behind(gear, bot.getLevel(), shop.items())); // the lower of weapon and chest
			return new int[] { weapon, armor };
		}
		final int grade = ZoneCombat.gradeOfTier(bot.getGearTier(), tierStep);
		return new int[] { grade, grade };
	}

	/**
	 * What the bot's worn gear gives: the weapon's P.Atk (M.Atk for a mage), the P.Def of its armor and shield, the M.Def of its jewelry.
	 * Empty slots count at their naked values (underwear 4; fighter chest 31, legs 18, head 12, gloves 8, feet 7; mystic chest 15, legs 8; jewelry 13, 9, 9, 5, 5);
	 * a full-body chest covers the legs. Set bonuses and enchants are not counted. A bot without a gear record gets the curves of its grade.
	 */
	/**
	 * @param skills the share of its skills it has learned
	 * @param blessed whether it fires blessed spiritshots
	 * @return the shots a kill of its zone takes it at its level, from its hits per kill; negative when the zone model does not give it
	 */
	static double shotsPerKill(ColdBot bot, GearShop shop, ZoneCombat combat, double skills, boolean blessed)
	{
		if ((combat == null) || !combat.shotModel() || !combat.knows(bot.getZone()))
		{
			return -1.0;
		}
		return combat.shotsPerKill(bot.getZone(), bot.getClassId(), bot.getLevel(), statsOf(bot, shop, combat), skills, blessed);
	}

	static ZoneCombat.Stats statsOf(ColdBot bot, GearShop shop, ZoneCombat combat)
	{
		if ((shop == null) || (bot.getGear() == null))
		{
			final int[] grades = gradesOf(bot, shop, combat.tierStep());
			return combat.curveStats(ZoneCombat.roleOf(bot.getClassId()), grades[0], grades[1]);
		}
		return statsOf(bot, gearOf(bot), shop, combat);
	}

	/** As {@link #statsOf(ColdBot, GearShop, ZoneCombat)} for gear it might wear: the same sums over the given set. */
	static ZoneCombat.Stats statsOf(ColdBot bot, Map<LivingGear.Slot, Integer> gear, GearShop shop, ZoneCombat combat)
	{
		final LivingGear.Items items = shop.items();
		final boolean mystic = LivingSupplies.isMystic(bot.getClassId());
		final boolean mage = ZoneCombat.roleOf(bot.getClassId()) == ZoneCombat.Role.MAGE;
		final LivingGear.Piece weapon = piece(gear, LivingGear.Slot.WEAPON, items);
		final Augments.Rules augments = _augments ? shop.augments() : null;
		// The augmentation's flat P.Atk, M.Atk, P.Def and M.Def count with the weapon it was made on; its other stats and skills are not modeled.
		// shortcut: this 2.0 zone-model path reads only the augmentation's flat P.Atk, M.Atk, P.Def and M.Def; the 4.0 cold body carries the real augmentation with every stat and skill (ColdBody), so this goes when the 2.0 path does
		final double[] augment = (augments == null) ? new double[4] : Augments.bonus(gear.getOrDefault(LivingGear.Slot.WEAPON, 0), bot.getAugWeapon(), bot.getAugId(), augments);
		final double attack = ((weapon == null) ? 4.0 : (mage ? weapon.mAtk() : weapon.pAtk())) + (mage ? augment[1] : augment[0]);
		final LivingGear.Piece chest = piece(gear, LivingGear.Slot.CHEST, items);
		double pDef = 4.0 + augment[2];
		pDef += (chest != null) ? chest.pDef() : (mystic ? 15 : 31);
		final boolean fullBody = (chest != null) && chest.fullBody();
		final LivingGear.Piece legs = piece(gear, LivingGear.Slot.LEGS, items);
		pDef += fullBody ? 0.0 : ((legs != null) ? legs.pDef() : (mystic ? 8 : 18));
		pDef += slotDef(gear, LivingGear.Slot.HEAD, items, 12);
		pDef += slotDef(gear, LivingGear.Slot.GLOVES, items, 8);
		pDef += slotDef(gear, LivingGear.Slot.FEET, items, 7);
		final LivingGear.Piece shield = piece(gear, LivingGear.Slot.SHIELD, items);
		pDef += (shield != null) ? shield.pDef() : 0.0;
		double mDef = augment[3];
		mDef += jewel(gear, LivingGear.Slot.NECK, items, 13);
		mDef += jewel(gear, LivingGear.Slot.EAR1, items, 9);
		mDef += jewel(gear, LivingGear.Slot.EAR2, items, 9);
		mDef += jewel(gear, LivingGear.Slot.RING1, items, 5);
		mDef += jewel(gear, LivingGear.Slot.RING2, items, 5);
		return new ZoneCombat.Stats(attack, pDef, mDef, selfBuffShare(bot, combat));
	}

	/** The share of the class's damage and defence self buffs the bot has bought, or -1 when its skills are not tracked or the class has none to compare. */
	private static double selfBuffShare(ColdBot bot, ZoneCombat combat)
	{
		final int[] ids = combat.selfBuffIds(bot.getClassId(), bot.getLevel());
		if ((ids.length == 0) || (bot.getSkills() == null))
		{
			return -1.0;
		}
		final Map<Integer, Integer> known = SkillPlanner.decode(bot.getSkills());
		int have = 0;
		for (int id : ids)
		{
			if (known.containsKey(id))
			{
				have++;
			}
		}
		return (double) have / ids.length;
	}

	private static LivingGear.Piece piece(Map<LivingGear.Slot, Integer> gear, LivingGear.Slot slot, LivingGear.Items items)
	{
		final Integer id = gear.get(slot);
		return ((id == null) || (id <= 0)) ? null : items.piece(id);
	}

	private static double slotDef(Map<LivingGear.Slot, Integer> gear, LivingGear.Slot slot, LivingGear.Items items, double naked)
	{
		final LivingGear.Piece piece = piece(gear, slot, items);
		return (piece != null) ? piece.pDef() : naked;
	}

	private static double jewel(Map<LivingGear.Slot, Integer> gear, LivingGear.Slot slot, LivingGear.Items items, double naked)
	{
		final LivingGear.Piece piece = piece(gear, slot, items);
		return (piece != null) ? piece.mDef() : naked;
	}

	/**
	 * @param bot a bot
	 * @return the gear it wears (empty when not recorded)
	 */
	static Map<LivingGear.Slot, Integer> gearOf(ColdBot bot)
	{
		final Map<LivingGear.Slot, Integer> gear = LivingGear.decode(bot.getGear());
		return (gear == null) ? new EnumMap<>(LivingGear.Slot.class) : gear;
	}

	/**
	 * Records the gear a bot wears, and the gear tier that matches its weapon (for its soulshot grade and the monitor).
	 * @param bot the bot
	 * @param gear its gear
	 * @param shop the gear shop
	 */
	public static void setGear(ColdBot bot, Map<LivingGear.Slot, Integer> gear, GearShop shop)
	{
		bot.setGear(LivingGear.encode(gear));
		bot.setGearTier(LivingGear.tierFor(LivingGear.weaponGrade(gear, shop.items()), shop.tierStep()));
	}

	/** @return the potions it likes to carry: the class's flat stock, or enough for the stock minutes of the potions it needs in its zone (at most {@link #POTION_STOCK_MAX}) when that is more */
	private static int potionStockOf(ColdBot bot, SupplyPlanner.Params supply)
	{
		final int flat = LivingSupplies.potionStockFor(bot.getClassId(), supply.potionStock());
		if (bot.getPotionRate() <= 0.0)
		{
			return flat;
		}
		final long wanted = Math.min(POTION_STOCK_MAX, Math.round(Math.ceil((bot.getPotionRate() * supply.soulshotStockMinutes()) / 60.0)));
		return (int) Math.max(flat, wanted);
	}

	private static SupplyPlanner.Params supplyFor(ColdBot bot, Context context)
	{
		SupplyPlanner.Params supply = context.supply().withPotionStock(potionStockOf(bot, context.supply())).withKillsPerMinute(bot.getKillRate()); // its own kill rate, as the zone model last gave it
		if (LivingGear.allowedGrade(bot.getLevel()) == 0)
		{
			supply = supply.noGrade(_noGradeSoulshots, _noGradePotions); // before D grade: no shots bought, potions for emergencies
		}
		// Its hits per kill with the skills it has learned and the shots it fires, as the hunting span last worked them out; before that, the zone model at full skills.
		final double hits = (bot.getShotsPerKill() > 0.0) ? bot.getShotsPerKill() : shotsPerKill(bot, context.gear(), context.combat(), 1.0, false);
		if (hits > 0.0)
		{
			return supply.withSoulshotsPerKill(hits);
		}
		return LivingSupplies.isMystic(bot.getClassId()) ? supply.withSoulshotsPerKill(context.travel().spiritshotsPerKill()) : supply;
	}

	/**
	 * @return what it may spend at its trainer: what is left above its full operating reserve, as for supplies and gear,
	 *         so spellbooks never leave it too poor to travel back out to a zone
	 */
	private static long trainingBudget(ColdBot bot, long adena, Context context)
	{
		return upgradeBudget(bot, adena, context);
	}

	/** @return whether this bot is the Merchant, Sateya */
	private static boolean isMerchant(ColdBot bot)
	{
		return isCrafter(bot.getClassId()) && ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName());
	}

	/**
	 * @return what a bot may spend on itself (gear, skills): what is left above its full operating reserve. The Merchant is a
	 *         trader first: she also keeps her working capital for crafting and shots, and spends only a share of what is above that
	 */
	private static long upgradeBudget(ColdBot bot, long adena, Context context)
	{
		long budget = rawUpgradeBudget(bot, adena, context);
		// What a hunter owes the Merchant for an order she is crafting or has ready is spoken for: it cannot spend it on anything else.
		final Workshop workshop = context.workshop();
		if ((workshop != null) && (workshop.gearParams() != null) && !isMerchant(bot))
		{
			final GearOrders.Order order = workshop.gearOrder(bot.getId());
			if ((order != null) && (order.state() != GearOrders.State.WISH))
			{
				budget = Math.max(0L, budget - order.due());
			}
		}
		return budget;
	}

	/** @return {@link #upgradeBudget} before the part spoken for by a gear order is taken out (what the order itself is paid from) */
	private static long rawUpgradeBudget(ColdBot bot, long adena, Context context)
	{
		final long budget = SupplyPlanner.spendable(adena, SupplyPlanner.reserve(bot.getLevel(), adena, supplyFor(bot, context)));
		final Workshop shop = context.workshop();
		if ((shop == null) || !isMerchant(bot))
		{
			return budget;
		}
		final GearCrafting.Params params = shop.gearParams();
		return (params == null) ? budget : (long) (Math.max(0L, budget - params.workingCapital()) * Math.max(0.0, Math.min(1.0, params.upgradeShare())));
	}

	/**
	 * Newbie grounds have nothing easier to retreat to, so a bot still in their level range never avoids them or turns wary
	 * of them: an Orc Mystic has no attack spell before level 7 and dies in them, but there is nowhere gentler to go.
	 */
	private static boolean newbieGrounds(ColdBot bot, String zoneName, Context context)
	{
		final Zone zone = (zoneName == null) ? null : context.catalog().zone(zoneName);
		return (zone != null) && zone.isStarter() && zone.starterRace().equals(bot.getRace()) && (bot.getLevel() <= zone.lastLevel()); // not once outgrown (FPC-485)
	}

	private static ZoneChooser.Situation situation(ColdBot bot, Zone current, Town town, long budget, long now, Context context)
	{
		// The occupancy counts every bot, this one included; take it out of its own zone so it never crowds itself out.
		Map<String, Integer> occupancy = context.occupancy();
		if ((occupancy != null) && (bot.getZone() != null) && occupancy.containsKey(bot.getZone()))
		{
			occupancy = new HashMap<>(occupancy);
			occupancy.merge(bot.getZone(), -1, Integer::sum);
		}
		// After dying twice in a zone it stays away from it, and hunts a little below its level meanwhile.
		final ColdRisk.State risk = bot.getRisk();
		final List<String> avoided = new ArrayList<>(risk.avoidedZones(now));
		avoided.removeIf(name -> newbieGrounds(bot, name, context));
		final boolean avoiding = !avoided.isEmpty();
		final int level = avoiding ? Math.max(1, bot.getLevel() - ColdRisk.AVOID_LEVEL_PENALTY) : bot.getLevel();
		final ColdRisk.Params riskParams = context.risk();
		final String wary = ((riskParams != null) && (risk.deathZone() != null) && !avoided.contains(risk.deathZone()) && (risk.zoneDeaths() > 0) && ((now - risk.lastDeathAt()) < riskParams.avoidMs()) && !newbieGrounds(bot, risk.deathZone(), context)) ? risk.deathZone() : null;
		final CrowdRules.Memory crowd = _crowd;
		final CrowdRules.Params crowdParams = _crowdParams;
		final Map<String, Integer> exact = occupancy;
		final int capacity = context.travel().zoneCapacity();
		// Learned crowding: what it believes of each area, its own included, the same measure for all (the exact count still decides which areas are full, in the chooser).
		// The busy hours are the wall clock's, read once for this choice; above sim speed 1 they are not used.
		final int hour = (crowd == null) ? -1 : crowd.hourAt(System.currentTimeMillis(), CrowdRules.useBusyHours(crowdParams.busyHours(), LivingClock.speed()));
		final java.util.function.ToIntFunction<String> believed = (crowd == null || !crowdParams.learn()) ? (name -> (exact == null) ? 0 : exact.getOrDefault(name, 0)) : (name ->
		{
			final Zone area = context.catalog().zone(name);
			return (area == null) ? 0 : crowd.believed(bot.getId(), name, name.equals(bot.getZone()) && isHunting(bot.getActivity()), (exact == null) ? 0 : exact.getOrDefault(name, 0), ZoneChooser.capacityOf(area, capacity), now, hour);
		});
		// The stay counts from when it began hunting there; on a trip or in town it is not locked (it is deciding where to go) but the trip still counts against a move.
		final long minStay = crowdParams.minStayMs();
		final CrowdRules.Stay stay = ((crowd == null) || !crowdParams.sticky() || (bot.getZone() == null)) ? null : new CrowdRules.Stay(isHunting(bot.getActivity()) ? crowd.stayed(bot.getId(), bot.getZone(), now) : minStay, minStay);
		return new ZoneChooser.Situation(level, bot.getRace(), current, town, budget, occupancy, capacity, avoiding ? avoided.get(0) : null, freeTeleport(bot, context), bot.getEscapes() > 0, wary, zoneWorth(bot, believed, context), stay, avoided, z -> mayEnter(bot, z));
	}

	private static volatile CrowdRules.Memory _crowd; // null: bots read the exact live count of every area, as before
	private static volatile CrowdRules.Params _crowdParams = CrowdRules.Params.defaults();

	/**
	 * @param memory what the bots know about crowds (shared by cold and hot bots, keyed by bot id), or null for the exact live count of every area
	 * @param params the crowding settings
	 */
	public static void setCrowd(CrowdRules.Memory memory, CrowdRules.Params params)
	{
		_crowd = memory;
		_crowdParams = (params == null) ? CrowdRules.Params.defaults() : params;
	}

	/**
	 * Adds potions bought in units ({@link ColdBot#getPotions}) as the kind they were priced for ({@link #pricesFor}): the
	 * HP paid for, in whole potions of that kind. The kinds stay apart, so a level 20 bot keeps the Lesser potions it had.
	 */
	private static void addBoughtPotions(ColdBot bot, Context context, long units)
	{
		if (units <= 0L)
		{
			return;
		}
		final LivingSupplies.PotionKind kind = LivingSupplies.bestPotion(bot.getLevel(), Math.max(0.0, bot.getPotionRate()), context.priceBook()::listPrice);
		final int itemId = (kind == null) ? LivingSupplies.potionIdFor(bot.getLevel()) : kind.itemId();
		bot.addPotions(itemId, Math.max(1L, Math.round((units * LivingSupplies.unitHeal(bot.getLevel())) / LivingSupplies.healOf(itemId))));
	}

	/** The share of what it earns that a bot will spend on healing potions. */
	public static final double POTION_SPEND_SHARE = 0.25;
	/** The most potions a bot carries (they weigh 5 each). */
	public static final long POTION_STOCK_MAX = 300L;

	/**
	 * The shop prices for this bot, with the potion priced for the kind it would drink: the cheapest per HP that keeps up with the
	 * potions it needs an hour (a Lesser, Healing or Greater potion), counted per unit of the model's potion.
	 */
	public static SupplyPlanner.Prices pricesFor(ColdBot bot, Context context)
	{
		final SupplyPlanner.Prices listed = context.priceBook().prices(bot.getLevel(), bot.getGearTier(), bot.getClassId());
		final PriceBook book = context.priceBook();
		final LivingSupplies.PotionKind kind = LivingSupplies.bestPotion(bot.getLevel(), Math.max(0.0, bot.getPotionRate()), book::listPrice);
		if (kind == null)
		{
			return listed;
		}
		return new SupplyPlanner.Prices(LivingSupplies.unitPrice(kind, bot.getLevel(), book.listPrice(kind.itemId())), listed.soulshot(), listed.escape(), listed.nextTier());
	}

	/**
	 * Works out how many potions an hour a bot can afford to drink: a share of what it earns, over what a potion costs, and
	 * never more than the reuse delay allows. Before it has earned anything (a fresh bot) the flat habit applies.
	 * @param bot the bot
	 * @param price adena a unit of potion costs
	 * @return potions an hour, or -1 for no figure yet
	 */
	public static double potionCapFor(ColdBot bot, long price)
	{
		if ((bot.getIncomeRate() <= 0.0) || (price <= 0L))
		{
			return -1.0;
		}
		return Math.min(LivingSupplies.potionThroughput(bot.getLevel()), (bot.getIncomeRate() * POTION_SPEND_SHARE) / price);
	}

	/** What the experience a kill gives is worth next to its adena, when a bot weighs potions against resting (1 = as much). */
	public static final double POTION_EXP_WEIGHT = 1.0;

	/**
	 * How many potions an hour this bot drinks in a zone, weighed against resting: what its fights cost it, cut to what it can afford, then
	 * the amount whose extra kills are worth more than the potions cost ({@link PotionPlanner}). With no income figure yet, all it needs.
	 * @param ceiling the most it can afford an hour
	 * @param skills the share of its skills learned
	 * @param blessed whether a mage fires blessed spiritshots
	 * @param killCap the most kills a minute the zone's respawns allow this bot (potions buy no kills past it), or
	 *            {@link Double#POSITIVE_INFINITY}
	 */
	public static double weighedPotions(ZoneCombat combat, ColdBot bot, String zone, int level, ZoneCombat.Stats stats, double skills, boolean blessed, double ceiling, double killCap)
	{
		if (ceiling <= 0.0)
		{
			return 0.0;
		}
		final double need = combat.potionsPerHour(zone, bot.getClassId(), level, stats, skills, Math.min(ceiling, LivingSupplies.potionThroughput(level)));
		if ((need <= 0.0) || (bot.getIncomeRate() <= 0.0) || (bot.getKillRate() <= 0.0))
		{
			return need;
		}
		final double perKill = bot.getIncomeRate() / (bot.getKillRate() * 60.0);
		return PotionPlanner.choose(p -> Math.min(killCap, combat.killsPerMinute(zone, bot.getClassId(), level, stats, skills, 1.0, blessed, p)), need, perKill * (1.0 + POTION_EXP_WEIGHT), bot.getPotionPrice());
	}

	/**
	 * @param bot a bot
	 * @param catalog the zones
	 * @return whether the ground its zone belongs to has a hunting spot within reach of the Beast Farm's beasts (any area of the ground counts, as areas share the ground)
	 */
	public static boolean huntsBeastFarm(ColdBot bot, ZoneCatalog catalog)
	{
		final ZoneCatalog.Zone zone = (bot.getZone() == null) ? null : catalog.zone(bot.getZone());
		if (zone == null)
		{
			return false;
		}
		for (ZoneCatalog.Zone part : catalog.groundOf(zone.ground()))
		{
			for (ZoneCatalog.Point spot : part.spots())
			{
				if (BeastFeeding.nearFarm(spot.x(), spot.y()))
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * The Golden Spices a bot buys on a town visit (cold and hot alike): see {@link BeastFeeding#toBuy}. The spice is the one every stage-0 beast takes.
	 * shortcut: bought with the rest of its town shopping wherever it is, not walked to the Feed Seller (31366, Rune); upgrade with a stop on its errand route.
	 * @param bot the bot
	 * @param context the world
	 * @param price adena a spice costs
	 * @return the spices to buy, 0 for none (not near the farm, no income figure yet, or it does not pay)
	 */
	public static long spicesToBuy(ColdBot bot, Context context, long price)
	{
		if (!huntsBeastFarm(bot, context.catalog()))
		{
			return 0L;
		}
		if ((bot.getKillRate() <= 0.0) || (bot.getIncomeRate() <= 0.0) || (price <= 0L))
		{
			return 0L;
		}
		final double perKill = bot.getIncomeRate() / (bot.getKillRate() * 60.0);
		return BeastFeeding.toBuy(true, bot.getKillRate(), perKill * (1.0 + POTION_EXP_WEIGHT), price, (bot.getIncomeRate() * POTION_SPEND_SHARE) / price, bot.getItems().held().getOrDefault(BeastFeeding.GOLDEN_SPICE, 0L), bot.getAdena());
	}

	/** @return the most potions an hour this bot drinks: what it can afford once it has earned, else the flat habit for its class */
	public static double potionCeiling(ColdBot bot, double flatHabit)
	{
		return (bot.getPotionCap() >= 0.0) ? bot.getPotionCap() : flatHabit;
	}

	/** The shortest and longest a piece of gear is given to earn its price back, in hours of hunting. */
	public static final double GEAR_HORIZON_MIN = 4.0;
	public static final double GEAR_HORIZON_MAX = 200.0;

	/**
	 * How long a piece of gear is worth planning for: the time until the next grade opens up for the bot and this one is outgrown,
	 * at the net experience an hour its zone gives it now. A piece has to earn its price back before then, so a bot far from the next
	 * grade can afford to wait for a piece to pay off and one about to outgrow it cannot. Between {@link #GEAR_HORIZON_MIN} and
	 * {@link #GEAR_HORIZON_MAX} hours; the longest at the top grade, where nothing is outgrown.
	 */
	public static double gearHorizon(ColdBot bot, Context context)
	{
		final ZoneCombat combat = context.combat();
		final GearShop shop = context.gear();
		final int next = LivingGear.nextGradeLevel(bot.getLevel());
		if ((next <= 0) || (combat == null) || !combat.enabled() || (shop == null) || (context.expToNext() == null) || (bot.getZone() == null) || !combat.knows(bot.getZone()))
		{
			return GEAR_HORIZON_MAX;
		}
		final ZoneCombat.Stats stats = statsOf(bot, shop, combat);
		final int level = bot.getLevel();
		final double kills = Math.min(combat.killsPerMinute(bot.getZone(), bot.getClassId(), level, stats, 1.0, 1.0, false, Math.max(0.0, bot.getPotionRate())), combat.respawnCap(bot.getZone(), 1, ZONE_SHARE));
		final double rate = combat.deathsPerHour(bot.getZone(), bot.getClassId(), level, stats);
		final double deaths = (rate >= 0.0) ? ColdRisk.fromRate(rate, bot.getPotions()).deathsPerHour() : 0.0;
		final double lossPerDeath = (ColdRisk.expLossPercent(level) / 100.0) * context.expToNext().applyAsLong(level);
		final double perHour = (kills * 60.0 * combat.expPerKill(bot.getZone()) * ZoneCombat.expShare(level, combat.mobLevel(bot.getZone()))) - (deaths * lossPerDeath);
		if (perHour <= 0.0)
		{
			return GEAR_HORIZON_MAX;
		}
		double needed = -bot.getExpIntoLevel();
		for (int l = level; l < next; l++)
		{
			needed += context.expToNext().applyAsLong(l);
		}
		return Math.max(GEAR_HORIZON_MIN, Math.min(GEAR_HORIZON_MAX, needed / perHour));
	}

	/**
	 * What hunting its zone earns this bot an hour with a set of gear, from the zone model: the kills it makes with that gear, each
	 * worth what the zone pays in adena and loot plus its experience (weighed as for potions, {@link #POTION_EXP_WEIGHT}), less the
	 * experience its deaths cost at that gear's defence. The same zone, skills and potions for every set, so only the gear differs.
	 * @return the valuation, or null when the model does not know the zone or the bot has no income figure yet (it then buys by the
	 *         old stat rule)
	 */
	static GearPlanner.Valuation gearValue(ColdBot bot, Context context)
	{
		final ZoneCombat combat = context.combat();
		final GearShop shop = context.gear();
		if ((combat == null) || !combat.enabled() || (shop == null) || (bot.getGear() == null) || (context.expToNext() == null) || (bot.getZone() == null) || !combat.knows(bot.getZone()))
		{
			return null;
		}
		final double expPerKill = combat.expPerKill(bot.getZone()) * ZoneCombat.expShare(bot.getLevel(), combat.mobLevel(bot.getZone())); // as the server pays it at the bot's level gap
		if ((expPerKill <= 0.0) || (bot.getKillRate() <= 0.0) || (bot.getIncomeRate() <= 0.0))
		{
			return null;
		}
		final String zone = bot.getZone();
		final int level = bot.getLevel();
		final double adenaPerKill = bot.getIncomeRate() / (bot.getKillRate() * 60.0);
		final double perExp = (adenaPerKill * POTION_EXP_WEIGHT) / (expPerKill * combat.expRate()); // what one experience point (as the server gives it, the units of a death's loss) is worth in adena
		final double lossPerDeath = (ColdRisk.expLossPercent(level) / 100.0) * context.expToNext().applyAsLong(level);
		final double potions = Math.max(0.0, bot.getPotionRate());
		final Map<String, Integer> occupancy = context.occupancy();
		final double cap = combat.respawnCap(zone, Math.max(1, (occupancy == null) ? 0 : occupancy.getOrDefault(zone, 0)), ZONE_SHARE); // the count already holds the bot itself
		return gear ->
		{
			final ZoneCombat.Stats stats = statsOf(bot, gear, shop, combat);
			final double kills = Math.min(combat.killsPerMinute(zone, bot.getClassId(), level, stats, 1.0, 1.0, false, potions), cap);
			final double rate = combat.deathsPerHour(zone, bot.getClassId(), level, stats);
			final double deaths = (rate >= 0.0) ? ColdRisk.fromRate(rate, bot.getPotions()).deathsPerHour() : 0.0;
			return (kills * 60.0 * adenaPerKill * (1.0 + POTION_EXP_WEIGHT)) - (deaths * lossPerDeath * perExp);
		};
	}

	/** The share of a zone's spawns a bot can practically reach, as the hunting model uses it (RespawnShare). */
	private static final double ZONE_SHARE = 0.5;

	/**
	 * @return what hunting a zone is worth this bot in net experience an hour, from the zone model: its kills a minute with the
	 *         gear it wears and the potions it has, the zone's experience per kill, less the experience its deaths cost (twice
	 *         the deaths without potions); NaN where the model does not know the zone, so the chooser falls back to level fit. Null
	 *         without a zone model
	 */
	private static volatile GoalRoute.Params _goalRoute = GoalRoute.Params.defaults();
	private static volatile int _gradeSaveLevels = 0;
	private static volatile GearRules.Params _gearRules; // GearRules: null (the default) keeps the planner as before
	private static volatile boolean _augments = true; // BotAugmentation: bots augment their weapon with a Life Stone

	/** @return whether bots augment their weapon (BotAugmentation), for the live character to agree with the cold model */
	public static boolean augmenting()
	{
		return _augments;
	}

	/** @param on whether bots augment their weapon (BotAugmentation) */
	public static void setAugments(boolean on)
	{
		_augments = on;
	}

	/**
	 * @param rules how bots choose gear (GearRules and its tuning), or null for the older planner (payback and the stat rule)
	 */
	public static void setGearRules(GearRules.Params rules)
	{
		_gearRules = rules;
	}

	/**
	 * @param route when a hunter farms adena for what it saves up for instead of leveling (FarmForGoals and its tuning)
	 * @param gradeSaveLevels how many levels before its next grade a hunter holds back the price of that grade's piece from
	 *            other gear (GradeSaveLevels, 0 = never)
	 */
	private static volatile boolean _noGradeSoulshots;
	private static volatile int _noGradePotions = 5;

	/**
	 * @param soulshots whether a bot in no grade still buys soulshots (NoGradeSoulshots)
	 * @param potions the most potions a bot in no grade carries (NoGradePotionStock)
	 */
	public static void setNoGradeSupplies(boolean soulshots, int potions)
	{
		_noGradeSoulshots = soulshots;
		_noGradePotions = Math.max(0, potions);
	}

	public static void setGoals(GoalRoute.Params route, int gradeSaveLevels)
	{
		_goalRoute = (route == null) ? GoalRoute.Params.defaults() : route;
		_gradeSaveLevels = Math.max(0, gradeSaveLevels);
	}

	/** The server's limit on the level gap between a bot and its monsters, past which a kill pays no experience (0 = the gap rule is off). */
	public static void setExpGap(int levels)
	{
		ZoneCombat.setExpGap(levels);
	}

	/** Cold sim 4.0's judge of a zone for a bot (set by the manager with ColdModel 4): its averaged-model score, NaN when the zone gives it nothing. */
	public interface ZoneJudge
	{
		/**
		 * @param bot the bot
		 * @param zone a zone
		 * @param others the other bots hunting there
		 * @param lossPerDeath the experience a death costs it
		 * @return [the zone's score (ColdJudge.Worth.score), kills an hour, adena an hour (ColdJudge.Worth.moneyScore)]; the score is NaN when it has no monster in the bot's level window
		 */
		double[] judge(ColdBot bot, Zone zone, int others, double lossPerDeath);
	}

	private static volatile ZoneJudge _judge4;
	private static volatile double _zoneMoneyWeight; // ZoneMoneyWeight: the share adena weighs for the greediest bot (0: experience only)

	/** @param weight ZoneMoneyWeight, clamped to 0..1 */
	public static void setZoneMoneyWeight(double weight)
	{
		_zoneMoneyWeight = Double.isNaN(weight) ? 0 : Math.max(0, Math.min(1, weight));
	}

	/** @param judge cold sim 4.0's zone judge, or null for 2.0's zone worth */
	public static void setJudge4(ZoneJudge judge)
	{
		_judge4 = judge;
	}

	private static java.util.function.ToDoubleFunction<Zone> zoneWorth(ColdBot bot, java.util.function.ToIntFunction<String> crowd, Context context)
	{
		final ZoneJudge judge = _judge4;
		final ZoneCombat combat = context.combat();
		if (((judge == null) && ((combat == null) || !combat.enabled())) || (context.expToNext() == null))
		{
			return null;
		}
		final int level = bot.getLevel();
		final java.util.function.ToDoubleFunction<Zone> kills;
		final java.util.function.ToDoubleFunction<Zone> exp;
		java.util.function.ToDoubleFunction<Zone> mixed = null; // 4.0 with ZoneMoneyWeight: experience and adena by its greed
		java.util.function.ToDoubleFunction<Zone> money = null; // 4.0: the judge's adena an hour; null: the zone's average loot times kills
		if (judge != null)
		{
			// Cold sim 4.0: the averaged model judges the zone (section 8); the loop hunts it. Kills a minute and the scored
			// experience an hour come from it; the goal farming and wanted-item hunting below read them as they read 2.0's.
			final double loss = (ColdRisk.expLossPercent(level) / 100.0) * context.expToNext().applyAsLong(level);
			final Map<String, double[]> seen = new HashMap<>();
			final java.util.function.Function<Zone, double[]> judged = zone -> seen.computeIfAbsent(zone.name(), name -> judge.judge(bot, zone, crowd.applyAsInt(name), loss));
			kills = zone -> judged.apply(zone)[1] / 60.0;
			exp = zone -> judged.apply(zone)[0];
			money = zone ->
			{
				final double[] value = judged.apply(zone);
				return Double.isNaN(value[0]) ? Double.NaN : ((value.length > 2) ? value[2] : 0);
			};
			final double weight = (bot.getTraits().greed() / 100.0) * _zoneMoneyWeight;
			if (weight > 0)
			{
				// The bests it measures against, worked out once on first use: the zones it could hunt (as the goal route counts
				// them) that it may enter. With no zone that gains it experience there is nothing to measure against: experience alone.
				final double[][] best = new double[1][];
				mixed = zone ->
				{
					if (best[0] == null)
					{
						double bestExp = 0;
						double bestMoney = 0;
						for (Zone other : context.catalog().zones())
						{
							if (!other.isStarter() && ZoneChooser.huntable(other) && other.suits(level) && mayEnter(bot, other))
							{
								final double[] value = judged.apply(other);
								if (!Double.isNaN(value[0]) && (value[0] >= 0))
								{
									bestExp = Math.max(bestExp, value[0]);
									bestMoney = Math.max(bestMoney, (value.length > 2) ? value[2] : 0);
								}
							}
						}
						best[0] = new double[]
						{
							bestExp,
							bestMoney
						};
					}
					final double[] value = judged.apply(zone);
					return (best[0][0] <= 0) ? value[0] : GoalRoute.blend(value[0], best[0][0], (value.length > 2) ? value[2] : 0, best[0][1], weight);
				};
			}
		}
		else
		{
			final ZoneCombat.Stats stats = statsOf(bot, context.gear(), combat);
			final double habit = potionCeiling(bot, context.travel().potionsPerHour() * LivingSupplies.potionUseFactor(bot.getClassId()));
			final double lossPerDeath = (ColdRisk.expLossPercent(level) / 100.0) * context.expToNext().applyAsLong(level);
			kills = zone ->
			{
				final double cap = combat.respawnCap(zone.name(), crowd.applyAsInt(zone.name()) + 1, ZONE_SHARE);
				final double perHour = (bot.getPotions() > 0) ? weighedPotions(combat, bot, zone.name(), level, stats, 1.0, false, habit, cap) : 0.0;
				return Math.min(combat.killsPerMinute(zone.name(), bot.getClassId(), level, stats, 1.0, 1.0, false, perHour), cap);
			};
				exp = zone ->
			{
				final double share = ZoneCombat.expShare(level, combat.mobLevel(zone.name())); // the server pays less, then none, as the bot outlevels the zone
				if (!combat.knows(zone.name()) || (combat.expPerKill(zone.name()) <= 0.0) || (share <= 0.0))
				{
					return Double.NaN;
				}
				final double rate = combat.deathsPerHour(zone.name(), bot.getClassId(), level, stats);
				final double deaths = (rate >= 0.0) ? ColdRisk.fromRate(rate, bot.getPotions()).deathsPerHour() : 0.0;
				return (kills.applyAsDouble(zone) * 60.0 * combat.expPerKill(zone.name()) * share) - (deaths * lossPerDeath);
			};
		}
		// Saving up for something it cannot afford: when a zone that pays more adena gets it there clearly sooner, it farms there.
		final GoalRoute.Route route = goalRoute(bot, context, exp, kills, money);
		bot.setFarming(route.farm() ? route.farmZone() : null);
		final Storage storage = context.storage();
		final boolean spoiler = LivingSupplies.isSpoiler(bot.getClassId());
		final int wanted = (route.farm() || (storage == null)) ? 0 : storage.chasing(bot);
		if (wanted > 0)
		{
			// It hunts an item a crafter wanted-listed: the zone that drops the most of it an hour, never one it loses experience in.
			return zone ->
			{
				final double gain = exp.applyAsDouble(zone);
				if (Double.isNaN(gain) || (gain < 0.0))
				{
					return gain;
				}
				final double found = storage.itemsPerKill(zone.name(), level, spoiler, wanted);
				return Double.isNaN(found) ? Double.NaN : (kills.applyAsDouble(zone) * 60.0 * found);
			};
		}
		if (!route.farm())
		{
			final Quests quests = context.starterQuests();
			final java.util.function.ToDoubleFunction<Zone> worth = (mixed != null) ? mixed : exp;
			if ((quests == null) || (quests.zoneBonus() <= 0.0) || (bot.getQuests().count() == 0))
			{
				return worth;
			}
			// A zone where its quest monsters live is worth more to it, as a player hunts where the quest sends it.
			return zone ->
			{
				final double gain = worth.applyAsDouble(zone);
				return (Double.isNaN(gain) || (gain <= 0.0) || !questZone(bot, zone, context)) ? gain : (gain * (1.0 + quests.zoneBonus()));
			};
		}
		final java.util.function.ToDoubleFunction<Zone> paid = money;
		return zone ->
		{
			final double gain = exp.applyAsDouble(zone);
			if (Double.isNaN(gain) || (gain < 0.0))
			{
				return gain; // a zone it cannot judge, or one where it loses experience, is never farmed
			}
			if (paid != null)
			{
				return paid.applyAsDouble(zone);
			}
			final double income = storage.incomePerKill(zone.name(), level, spoiler);
			return Double.isNaN(income) ? Double.NaN : (kills.applyAsDouble(zone) * 60.0 * income);
		};
	}

	/** @return how it gets to what it saves up for: leveling, or farming the zone that pays the most adena an hour */
	private static GoalRoute.Route goalRoute(ColdBot bot, Context context, java.util.function.ToDoubleFunction<Zone> exp, java.util.function.ToDoubleFunction<Zone> kills, java.util.function.ToDoubleFunction<Zone> money)
	{
		final GoalRoute.Params params = _goalRoute;
		final Storage storage = context.storage();
		if (!params.enabled() || (storage == null) || (bot.getSavingGap() <= 0L) || isMerchant(bot))
		{
			return GoalRoute.Route.LEVEL;
		}
		final boolean spoiler = LivingSupplies.isSpoiler(bot.getClassId());
		final List<GoalRoute.Option> options = new ArrayList<>();
		for (Zone zone : context.catalog().zones())
		{
			if (zone.isStarter() || !ZoneChooser.huntable(zone) || !zone.suits(bot.getLevel()))
			{
				continue;
			}
			final double gain = exp.applyAsDouble(zone);
			final double income = (money != null) ? money.applyAsDouble(zone) : (kills.applyAsDouble(zone) * 60.0 * storage.incomePerKill(zone.name(), bot.getLevel(), spoiler));
			if (!Double.isNaN(gain) && !Double.isNaN(income))
			{
				options.add(new GoalRoute.Option(zone.name(), gain, income));
			}
		}
		return GoalRoute.decide(bot.getSavingGap(), options, params);
	}

	private static String planKey(GoalPlanner.Plan plan)
	{
		final StringBuilder key = new StringBuilder("plan:").append(plan.chosen().key());
		for (GoalPlanner.Candidate candidate : plan.considered())
		{
			if (!candidate.available())
			{
				key.append('|').append(candidate.key());
			}
		}
		return key.toString();
	}

	private static String goalLabel(GoalPlanner.Goal goal)
	{
		switch (goal)
		{
			case TOWN:
			{
				return "town";
			}
			case RELOCATE:
			{
				return "relocate";
			}
			default:
			{
				return "hunting";
			}
		}
	}

	private static String describe(SupplyPlanner.Purchase bought, int tierAfter, boolean spiritshots)
	{
		final StringBuilder sb = new StringBuilder();
		if (bought.escapes() > 0)
		{
			sb.append(DecisionLog.num(bought.escapes())).append(bought.escapes() == 1 ? " Scroll of Escape" : " Scrolls of Escape");
		}
		if (bought.potions() > 0)
		{
			sb.append((sb.length() > 0) ? ", " : "").append(DecisionLog.num(bought.potions())).append(bought.potions() == 1 ? " potion" : " potions");
		}
		if (bought.soulshots() > 0)
		{
			sb.append((sb.length() > 0) ? ", " : "").append(DecisionLog.num(bought.soulshots())).append(spiritshots ? " spiritshots" : " soulshots");
		}
		if (bought.upgraded())
		{
			sb.append((sb.length() > 0) ? ", " : "").append("gear tier ").append(tierAfter);
		}
		return sb.toString();
	}

	private static String minutes(long ms)
	{
		final long seconds = Math.max(0L, ms) / 1000L;
		if (seconds < 90)
		{
			return seconds + " s";
		}
		return Math.round(seconds / 60.0) + " min";
	}

	/**
	 * @return where a bot walking into this town heads: the grocer, else the arrival point
	 */
	private static Point shopsOf(Town town)
	{
		return (town.grocer() != null) ? town.grocer() : town.arrival();
	}

	/**
	 * How far a bot stands from the edge of a town, for the walk or scroll choice: the nearest of the town's arrival point and its NPCs (gatekeeper,
	 * grocer, Newbie Guide, other shops), not its grocer alone, which in some towns stands at the far side (Talking Island Village, Rune) and
	 * made a bot hunting just outside the near side read a Scroll of Escape (FPC-476).
	 * @return the planar distance from here to the nearest point of the town
	 */
	public static double distanceToTown(Point here, Town town)
	{
		double nearest = here.distance(town.arrival());
		for (Point point : new Point[]
		{
			town.gatekeeper(),
			town.grocer(),
			town.newbieGuide()
		})
		{
			if (point != null)
			{
				nearest = Math.min(nearest, here.distance(point));
			}
		}
		if (town.shops() != null)
		{
			for (Point point : town.shops())
			{
				nearest = Math.min(nearest, here.distance(point));
			}
		}
		return nearest;
	}

	/**
	 * @return whether a trip to this town uses a Scroll of Escape: the bot has one and the town is not close enough to
	 *         walk (its nearest point, {@link #distanceToTown}), or is across the water (the same rule the trip itself follows)
	 */
	private static boolean usesEscape(ColdBot bot, Town town, Context context)
	{
		final Point here = point(bot);
		return (bot.getEscapes() > 0) && ((distanceToTown(here, town) > context.travel().escapeMinDistance()) || !context.catalog().sameLand(here, shopsOf(town)));
	}

	/**
	 * @return the Ancient Adena a dual wielder keeps for the Mammon dual (A and S, 1,757,700 Ancient Adena and up) it would have made on a town visit if it
	 *         held the Ancient Adena: the dual planner's own pick ({@link #weaponPick}, as {@link #smithDual} makes it) among the town's shop weapons and
	 *         Mammon's duals, each planned as a wish (its bag, the town, a crafter's ready sword, else a sword a bot crafter
	 *         makes, which the wish orders once it holds the Ancient Adena). The budget is the one its town visit gives the dual ({@link #dualBudget}), or, once its hunting has an income figure, up to
	 *         what it saves for a wished piece ({@link #wishCap}) when that is more; with no income figure yet only what it can pay now. A town blacksmith's dual
	 *         never ends the saving before it is made: once worn, Mammon's dual is either still an upgrade over it (kept) or not (sold). Its cost when
	 *         the pick is Mammon's, else 0. Never for a real player's character on autopilot ({@link #mammonSpot}).
	 */
	static long mammonDualSaving(ColdBot bot, Context context)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || (bot.getGear() == null) || (context.catalog() == null))
		{
			return 0L;
		}
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		final Town town = (bot.getTown() != null) ? context.catalog().town(bot.getTown()) : context.catalog().nearestTown(point(bot));
		if ((town == null) || !fit.weapons().contains("DUAL"))
		{
			return 0L;
		}
		final long budget = dualBudget(bot, town, context);
		final long reach = (bot.getIncomeRate() > 0.0) ? Math.max(budget, wishCap(bot, context)) : budget; // the wish rule has no limit without an income figure: this is never looser
		// Planned as a wish (swords a bot crafter makes count, at their price): the wish orders a Mammon dual's swords only once it holds his Ancient
		// Adena, so counting only swords to be had now would never let it save for one whose swords are crafted. A town blacksmith's dual is left out:
		// that it could be made is no reason to sell, as the sale comes before the town visit makes it (which may not reach the smith, or find the
		// stock's crystals bought by another bot) and either way it would be left with neither dual.
		final Map<Integer, SmithPlan> plans = new HashMap<>();
		final List<LivingGear.Offer> duals = new ArrayList<>();
		for (SmithPlan plan : smithPlans(bot, town, context, fit, false, Long.MAX_VALUE))
		{
			if (plan.smithing().ancientAdena() > 0L)
			{
				plans.put(plan.piece().itemId(), plan);
				duals.add(new LivingGear.Offer(plan.piece(), plan.price(), false));
			}
		}
		final LivingGear.Change pick = weaponPick(bot, town, context, gearOf(bot), fit, reach, duals);
		final SmithPlan plan = (pick == null) ? null : plans.get(pick.piece().itemId()); // a shop weapon has no plan
		return (plan == null) ? 0L : plan.smithing().ancientAdena();
	}

	/**
	 * @return what a bot may spend on a dual on this town visit, as {@link #shopGear} gives it to {@link #smithDual}: its whole gear budget when a sword it
	 *         ordered waits in this town, else what is left above its grade reserve
	 */
	private static long dualBudget(ColdBot bot, Town town, Context context)
	{
		final Workshop workshop = context.workshop();
		final GearOrders.Order partOrder = (workshop == null) ? null : workshop.gearOrder(bot.getId());
		final boolean partHere = (partOrder != null) && (partOrder.state() == GearOrders.State.READY) && town.name().equals(partOrder.town());
		return partHere ? rawUpgradeBudget(bot, bot.getAdena(), context) : Math.max(0L, upgradeBudget(bot, bot.getAdena(), context) - bot.getGradeReserve());
	}

	/**
	 * The gear planner's pick for the weapon slot on a town visit: {@link #shopPieces} over the town's shop offers and these duals, the other slots locked.
	 * {@link #smithDual} has the dual made when this is one; {@link #mammonDualSaving} keeps Ancient Adena only when it would be Mammon's.
	 * @return the weapon it would take, or null for none
	 */
	private static LivingGear.Change weaponPick(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, long budget, List<LivingGear.Offer> duals)
	{
		final GearShop shop = context.gear();
		final List<LivingGear.Offer> offers = new ArrayList<>(offersIn(shop, town, bot.getId()));
		offers.addAll(duals);
		final Set<LivingGear.Slot> others = EnumSet.allOf(LivingGear.Slot.class);
		others.remove(LivingGear.Slot.WEAPON);
		for (LivingGear.Change change : shopPieces(bot, town, context, new HashMap<>(gear), fit, budget, offers, shop.items(), others))
		{
			if (change.slot() == LivingGear.Slot.WEAPON)
			{
				return change;
			}
		}
		return null;
	}

	/** shortcut: the castle-only Dualsword Craft Stamp costs this in adena until castle-holding bots sell it; upgrade when they do. */
	static final long DUAL_STAMP_FEE = 500_000L;

	/**
	 * How a bot gets a dual sword made at a blacksmith (its own exchange of two swords, as a player does).
	 * @param piece the dual
	 * @param price the adena it pays in all: swords bought, crystals from the stock, the exchange's adena and stamps
	 * @param fromBag the swords it holds
	 * @param bought the swords it buys in town (or, for a wish, orders), at their price
	 * @param toOrder the swords only a bot crafter makes for it (a wish only)
	 * @param crafted a sword a bot crafter has ready for it in this town, 0 for none
	 * @param craftedDue what it still owes for that sword
	 * @param stock the exchange's items it buys from the town's stock (what its bag lacks)
	 */
	public record SmithPlan(LivingGear.Smithing smithing, LivingGear.Piece piece, long price, List<Integer> fromBag, List<LivingGear.Offer> bought, List<Integer> toOrder, int crafted, long craftedDue, Map<Integer, Long> stock)
	{
	}

	/**
	 * @param now true: everything is to be had on this visit (else null); false: a wish, valued with the swords a crafter would make
	 *            at their reference price and the exchange's items at the stock's price
	 * @return how the bot gets this dual by this exchange, or null
	 */
	public static SmithPlan smithPlan(ColdBot bot, Town town, Context context, LivingGear.Smithing smithing, boolean now)
	{
		return smithPlan(bot, town, context, smithing, now, new SmithLook(bot, town, context, now), freeAncientAdena(bot, context));
	}

	/** What a bot's town has for its blacksmith plans, looked up once per pass over the exchanges. */
	private record SmithLook(List<LivingGear.Offer> sold, List<LivingGear.Offer> hers, List<LivingGear.Offer> orderable)
	{
		SmithLook(ColdBot bot, Town town, Context context, boolean now)
		{
			this(((context.gear() == null) || (town == null)) ? List.of() : context.gear().offers(town, bot.getId()), // the town's shops, and other players with GearTrade on
				((context.workshop() == null) || (context.gear() == null) || (town == null)) ? List.of() : context.workshop().gearOffers(bot.getId(), town.name(), context.gear().items()),
				(now || (context.gear() == null) || (town == null)) ? List.of() : context.gear().wishable(town, bot.getId()));
		}
	}

	/** @param ancientAdena the Ancient Adena it counts as held: what its unsealings leave ({@link #freeAncientAdena}); {@link #mammonDualSaving} plans as if it held all it needs */
	private static SmithPlan smithPlan(ColdBot bot, Town town, Context context, LivingGear.Smithing smithing, boolean now, SmithLook look, long ancientAdena)
	{
		final GearShop shop = context.gear();
		final Storage storage = context.storage();
		final LivingGear.Piece piece = (shop == null) ? null : shop.items().piece(smithing.productId());
		if ((piece == null) || (town == null) || (storage == null) || !mammonOpen(bot, smithing) || (ancientAdena < smithing.ancientAdena()))
		{
			return null; // Mammon's dual is not even wished for before it holds his Ancient Adena: it saves that first, then the adena
		}
		final Map<Integer, Long> bag = new HashMap<>(bot.getItems().held());
		final List<LivingGear.Offer> sold = look.sold();
		final List<LivingGear.Offer> hers = look.hers();
		long price = smithing.adena() + (smithing.stamps() * DUAL_STAMP_FEE);
		final List<Integer> fromBag = new ArrayList<>();
		final List<LivingGear.Offer> bought = new ArrayList<>();
		final List<Integer> toOrder = new ArrayList<>();
		int crafted = 0;
		long due = 0L;
		for (int part : smithing.parts())
		{
			if (bag.getOrDefault(part, 0L) > 0L)
			{
				bag.merge(part, -1L, Long::sum);
				fromBag.add(part);
				continue;
			}
			LivingGear.Offer offer = (crafted == 0) ? cheapest(hers, part) : null;
			if (offer != null)
			{
				crafted = part;
				due = offer.price();
				price += due;
				continue;
			}
			offer = cheapest(sold, part);
			if ((offer == null) && !now)
			{
				offer = cheapest(look.orderable(), part); // a sword a bot crafter makes: it orders it
				if (offer != null)
				{
					toOrder.add(part);
				}
			}
			if (offer == null)
			{
				return null;
			}
			bought.add(offer);
			price += offer.price();
		}
		final Map<Integer, Long> stock = new HashMap<>();
		for (Map.Entry<Integer, Long> item : smithing.items().entrySet())
		{
			final long rest = item.getValue() - Math.min(item.getValue(), bag.getOrDefault(item.getKey(), 0L)); // its own crystals go in first
			if (rest <= 0L)
			{
				continue;
			}
			final long unit = storage.stockPrice(item.getKey());
			if ((unit <= 0L) || (now && (storage.stockFor(town.name(), item.getKey()) < rest)))
			{
				return null; // nowhere to get them: it waits
			}
			stock.put(item.getKey(), rest);
			price += rest * unit;
		}
		return new SmithPlan(smithing, piece, price, fromBag, bought, toOrder, crafted, due, stock);
	}

	private static LivingGear.Offer cheapest(List<LivingGear.Offer> offers, int itemId)
	{
		LivingGear.Offer best = null;
		for (LivingGear.Offer offer : offers)
		{
			if ((offer.piece().itemId() == itemId) && ((best == null) || (offer.price() < best.price())))
			{
				best = offer;
			}
		}
		return best;
	}

	/** @return the cheapest way to have this dual made, or null */
	private static SmithPlan bestPlan(ColdBot bot, Town town, Context context, int productId, boolean now)
	{
		return bestPlan(bot, town, context, productId, now, freeAncientAdena(bot, context));
	}

	/** @param ancientAdena see {@link #smithPlan(ColdBot, Town, Context, LivingGear.Smithing, boolean, SmithLook, long)} */
	private static SmithPlan bestPlan(ColdBot bot, Town town, Context context, int productId, boolean now, long ancientAdena)
	{
		SmithPlan best = null;
		final SmithLook look = new SmithLook(bot, town, context, now);
		for (LivingGear.Smithing smithing : context.gear().smithings())
		{
			final SmithPlan plan = (smithing.productId() == productId) ? smithPlan(bot, town, context, smithing, now, look, ancientAdena) : null;
			if ((plan != null) && ((best == null) || (plan.price() < best.price())))
			{
				best = plan;
			}
		}
		return best;
	}

	/**
	 * @param now see {@link #smithPlan}
	 * @return the duals a bot of this fit could have made, each at its cheapest exchange: buyable on this visit (shop) or wished for
	 */
	public static List<LivingGear.Offer> smithOffers(ColdBot bot, Town town, Context context, LivingGear.Fit fit, boolean now)
	{
		return fit.weapons().contains("DUAL") ? smithOffers(bot, town, context, fit, now, freeAncientAdena(bot, context)) : List.of(); // no unseal plan worked out for a bot that wields no duals
	}

	/** @param ancientAdena see {@link #smithPlan(ColdBot, Town, Context, LivingGear.Smithing, boolean, SmithLook, long)} */
	private static List<LivingGear.Offer> smithOffers(ColdBot bot, Town town, Context context, LivingGear.Fit fit, boolean now, long ancientAdena)
	{
		final List<LivingGear.Offer> offers = new ArrayList<>();
		for (SmithPlan plan : smithPlans(bot, town, context, fit, now, ancientAdena))
		{
			offers.add(new LivingGear.Offer(plan.piece(), plan.price(), now));
		}
		return offers;
	}

	/**
	 * @return the cheapest plan of each dual {@link #smithOffers} offers. A wish skips a town blacksmith's exchange whose stock items the town does not
	 *         hold now, unless that dual is already its wish ({@link ColdBot#isWishedDual}): the stock's price never drops to 0 when it runs out, so a new
	 *         wish would save and order swords for a dual {@link #smithDual} cannot make (it buys crystals only as the stock has them), while dropping a
	 *         wish it has until the stock comes back would churn its crafter order and grade reserve. That pass is bounded: once a wished dual has
	 *         waited out of stock longer than its {@link #gearHorizon} (hunting hours: {@link ColdBot#waitOutOfStock} adds the time between these cold
	 *         looks, at most twice {@link #GEAR_WISH_REFRESH_MS} a gap, so downtime and hot spells barely count), every kind drops it
	 *         ({@link ColdBot#dropWishedDual}) and it is no wish again until the stock is back. The wait belongs to the town of its latest look out of
	 *         stock, and only a look in that town that does not find it out (in stock, or no upgrade, as when worn) ends it; a look with no plan for it
	 *         (no shop or crafter offers a sword now) leaves the wait as it is ({@link ColdBot#endDualWaits}): a
	 *         look in another town with stock leaves it, and one there without stock adds to it and takes it over. Mammon's duals stay wishes: the
	 *         wish saves his Ancient Adena first.
	 */
	private static List<SmithPlan> smithPlans(ColdBot bot, Town town, Context context, LivingGear.Fit fit, boolean now, long ancientAdena)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || (town == null) || !fit.weapons().contains("DUAL"))
		{
			return List.of();
		}
		final Map<Integer, SmithPlan> best = new HashMap<>();
		final Set<Integer> makeable = new HashSet<>(); // duals with a town exchange in stock, or one of Mammon's
		final Set<Integer> outOfStock = new HashSet<>(); // wished town duals with an exchange out of stock: out only when they are not makeable
		final Set<Integer> noPlan = new HashSet<>(); // wished duals no shop or crafter offers a sword for now: this look says nothing of their stock
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		SmithLook look = null;
		for (LivingGear.Smithing smithing : shop.smithings())
		{
			final LivingGear.Piece piece = shop.items().piece(smithing.productId());
			if ((piece == null) || (LivingGear.target(gear, piece, fit, bot.getLevel(), shop.items()) == null))
			{
				continue; // not an upgrade it may wear (a plain C or B dual from level 40 is not: the shadow ones are)
			}
			look = (look != null) ? look : new SmithLook(bot, town, context, now);
			final SmithPlan plan = smithPlan(bot, town, context, smithing, now, look, ancientAdena);
			if (plan == null)
			{
				if (!now && bot.isWishedDual(piece.itemId()))
				{
					noPlan.add(piece.itemId());
				}
				continue;
			}
			if (!now)
			{
				if ((smithing.ancientAdena() > 0L) || plan.stock().entrySet().stream().noneMatch(item -> context.storage().stockFor(town.name(), item.getKey()) < item.getValue()))
				{
					makeable.add(piece.itemId());
				}
				else if (bot.isWishedDual(piece.itemId()))
				{
					outOfStock.add(piece.itemId());
				}
				else
				{
					continue; // a town dual out of stock is no new wish: smithDual could not make it (a plan always has a storage)
				}
			}
			final SmithPlan held = best.get(piece.itemId());
			if ((held == null) || (plan.price() < held.price()))
			{
				best.put(piece.itemId(), plan);
			}
		}
		if (now)
		{
			return new ArrayList<>(best.values()); // a visit's look plans only what it can have made now: it says nothing of a wish's wait
		}
		outOfStock.removeAll(makeable);
		noPlan.removeAll(makeable);
		noPlan.removeAll(outOfStock); // another exchange of it planned out of stock: that look counts
		final Set<Integer> kept = new HashSet<>(outOfStock);
		kept.addAll(noPlan); // no plan leaves the wait as it is: no time added, not ended
		bot.endDualWaits(town.name(), kept);
		if (!outOfStock.isEmpty())
		{
			final long at = LivingClock.now();
			final double horizonMs = gearHorizon(bot, context) * 3_600_000.0; // the hours a piece is worth planning for; it does not wait longer than that for the stock
			for (int dual : outOfStock)
			{
				if (bot.waitOutOfStock(dual, town.name(), at, 2L * GEAR_WISH_REFRESH_MS) > horizonMs) // refreshWish looks once 20 minutes or more have passed, so real gaps run just over that: twice it counts them in full
				{
					bot.dropWishedDual(dual); // every kind moves on; out of stock it is no new wish until the stock is back
					best.remove(dual); // only town exchanges out of stock plan it here (a makeable dual is not in outOfStock)
				}
			}
		}
		return new ArrayList<>(best.values());
	}

	/** @return the sword of its wished dual it should order from a bot crafter, or 0 when it orders none (the dual is not one, or every sword is to be had otherwise) */
	private static int partToOrder(ColdBot bot, Town town, Context context, int productId)
	{
		final SmithPlan plan = ((context.gear() == null) || (town == null)) ? null : bestPlan(bot, town, context, productId, false);
		return ((plan == null) || plan.toOrder().isEmpty()) ? 0 : plan.toOrder().get(0);
	}

	/**
	 * A dual wielder has a blacksmith make it a dual sword, as a player does: when the planner takes a dual it can have made on
	 * this visit over what the shops sell, it buys the swords it lacks, takes its crystals from its bag then the town's stock,
	 * pays the exchange and puts the dual on. Else, a sword a bot crafter made for it here goes into its bag for the next one.<br>
	 * shortcut: the blacksmith (and Mammon, for A and S, while he is spawned and open to the bot: {@link #mammonOpen}) is taken to be in any town it
	 * shops in, as a stop of its town visit, so whether it could reach Mammon's dungeon ({@link #reachable}: entry, level, the way's fee) is not checked
	 * on the dual path as it is for unsealing; walk the bot to them when the blacksmiths' spots are read (to Mammon as {@link #startMammon} does).
	 * @param budget what it may spend on gear
	 * @return whether it put a dual on (its weapon slot is then done for this visit)
	 */
	public static boolean smithDual(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, long budget, List<DecisionLog.Event> events)
	{
		final long ancientAdena = fit.weapons().contains("DUAL") ? freeAncientAdena(bot, context) : 0L; // its unsealings' share is not for a dual (none offered without duals)
		final List<LivingGear.Offer> duals = smithOffers(bot, town, context, fit, true, ancientAdena);
		if (!duals.isEmpty())
		{
			final LivingGear.Change pick = weaponPick(bot, town, context, gear, fit, budget, duals);
			final SmithPlan plan = ((pick != null) && pick.shop()) ? bestPlan(bot, town, context, pick.piece().itemId(), true, ancientAdena) : null;
			if ((plan != null) && (plan.price() <= budget) && smith(bot, town, context, gear, plan, ancientAdena, events))
			{
				return true;
			}
		}
		collectPart(bot, town, context, fit, budget, events);
		return false;
	}

	/**
	 * The exchange itself.
	 * @param ancientAdena the Ancient Adena it may spend on it (what its unsealings leave)
	 * @return whether the dual was made (when the stock ran short, what it bought stays in its bag)
	 */
	private static boolean smith(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, SmithPlan plan, long ancientAdena, List<DecisionLog.Event> events)
	{
		final GearShop shop = context.gear();
		final Workshop workshop = context.workshop();
		final LivingGear.Smithing smithing = plan.smithing();
		if (plan.crafted() != 0)
		{
			if ((workshop == null) || !workshop.gearTrade(bot.getId(), town.name(), plan.crafted(), plan.craftedDue()))
			{
				return false;
			}
			bot.setAdena(bot.getAdena() - plan.craftedDue());
			EconomyLedger.get().money(EconomyLedger.Flow.GEAR, bot, town.name(), plan.craftedDue());
			bot.getItems().takeIn(plan.crafted(), 1L);
		}
		for (LivingGear.Offer offer : plan.bought())
		{
			bot.setAdena(bot.getAdena() - offer.price());
			EconomyLedger.get().money(EconomyLedger.Flow.GEAR, bot, town.name(), offer.price());
			bot.getItems().takeIn(offer.piece().itemId(), 1L);
		}
		for (Map.Entry<Integer, Long> item : plan.stock().entrySet())
		{
			if (context.storage().buyStock(bot, town.name(), item.getKey(), item.getValue()) < item.getValue())
			{
				events.add(new DecisionLog.Event("wait-smith", "The town's stock ran short of item " + item.getKey() + " for its " + plan.piece().name() + ": it keeps the swords for its next visit"));
				return false; // the stock moved meanwhile; what it bought waits in its bag
			}
		}
		final Map<Integer, Long> needs = new HashMap<>(smithing.items());
		smithing.parts().forEach(part -> needs.merge(part, 1L, Long::sum));
		final Map<Integer, Long> held = bot.getItems().held();
		final long fee = smithing.adena() + (smithing.stamps() * DUAL_STAMP_FEE);
		if ((bot.getAdena() < fee) || (Math.min(ancientAdena, held.getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L)) < smithing.ancientAdena()) || needs.entrySet().stream().anyMatch(need -> held.getOrDefault(need.getKey(), 0L) < need.getValue()))
		{
			return false; // something it planned with is gone: what it bought waits in its bag
		}
		for (int part : smithing.parts())
		{
			bot.getItems().remove(part, 1L);
		}
		smithing.items().forEach((item, count) -> bot.getItems().remove(item, count));
		if (smithing.ancientAdena() > 0L)
		{
			bot.getItems().remove(SevenSignsRules.ANCIENT_ADENA, smithing.ancientAdena());
			EconomyLedger.get().move(EconomyLedger.Move.MAMMON_DUAL, MAMMON_LEDGER, smithing.productId(), 1L, smithing.ancientAdena() * shop.ancientAdenaPrice());
		}
		bot.setAdena(bot.getAdena() - fee);
		EconomyLedger.get().money(EconomyLedger.Flow.GEAR, bot, town.name(), fee);
		for (int itemId : LivingGear.put(gear, LivingGear.Slot.WEAPON, plan.piece(), shop.items()))
		{
			final LivingGear.Piece old = shop.items().piece(itemId);
			if ((old != null) && (old.sellPrice() > 0))
			{
				bot.getItems().takeIn(itemId, 1L); // its old weapon goes to its bag, sold as loot
			}
		}
		setGear(bot, gear, shop);
		final StringBuilder parts = new StringBuilder();
		for (int part : smithing.parts())
		{
			final LivingGear.Piece sword = shop.items().piece(part);
			parts.append((parts.length() == 0) ? "" : " and ").append((sword == null) ? ("item " + part) : sword.name());
		}
		events.add(new DecisionLog.Event(null, "Had " + ((smithing.ancientAdena() > 0L) ? "the Blacksmith of Mammon" : "the blacksmith") + " in " + town.name() + " make " + plan.piece().name() + " from its " + parts + " (" + DecisionLog.num(plan.price()) + " adena in all" + ((smithing.ancientAdena() > 0L) ? (", " + DecisionLog.num(smithing.ancientAdena()) + " Ancient Adena") : "") + ")"));
		return true;
	}

	/** A sword a bot crafter made for its dual waits in this town: it takes it into its bag, paying what it owes. */
	private static void collectPart(ColdBot bot, Town town, Context context, LivingGear.Fit fit, long budget, List<DecisionLog.Event> events)
	{
		final Workshop workshop = context.workshop();
		final GearOrders.Order order = (workshop == null) ? null : workshop.gearOrder(bot.getId());
		if ((order == null) || (order.state() != GearOrders.State.READY) || !town.name().equals(order.town()) || !smithPart(bot, context, fit, order.productId()))
		{
			return;
		}
		final LivingGear.Offer hers = cheapest(workshop.gearOffers(bot.getId(), town.name(), context.gear().items()), order.productId());
		if ((hers == null) || (hers.price() > budget) || !workshop.gearTrade(bot.getId(), town.name(), order.productId(), hers.price()))
		{
			return;
		}
		bot.setAdena(bot.getAdena() - hers.price());
		EconomyLedger.get().money(EconomyLedger.Flow.GEAR, bot, town.name(), hers.price());
		bot.getItems().takeIn(order.productId(), 1L);
		events.add(new DecisionLog.Event(null, "Took the " + hers.piece().name() + " " + workshop.crafterName(order.crafter()) + " made for its dual sword (" + DecisionLog.num(hers.price()) + " adena)"));
	}

	/** @return whether an item is a sword of a dual this bot could have made (it keeps it for the blacksmith) */
	static boolean smithPart(ColdBot bot, Context context, LivingGear.Fit fit, int itemId)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || !fit.weapons().contains("DUAL"))
		{
			return false;
		}
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		for (LivingGear.Smithing smithing : shop.smithings())
		{
			if (smithing.parts().contains(itemId) && smithable(bot, shop, fit, gear, smithing))
			{
				return true;
			}
		}
		return false;
	}

	/** @return whether a dual is one it may make: an upgrade it may wear (the planner's own rule: no plain C or B dual from level 40), at a smith open to it */
	private static boolean smithable(ColdBot bot, GearShop shop, LivingGear.Fit fit, Map<LivingGear.Slot, Integer> gear, LivingGear.Smithing smithing)
	{
		final LivingGear.Piece dual = shop.items().piece(smithing.productId());
		return (dual != null) && mammonOpen(bot, smithing) && (LivingGear.target(gear, dual, fit, bot.getLevel(), shop.items()) != null);
	}

	/** @return whether the exchange is a town blacksmith's, or Mammon's (it takes Ancient Adena) while he is spawned and talks to the bot, never for a player's own character ({@link #mammonSpot}) */
	private static boolean mammonOpen(ColdBot bot, LivingGear.Smithing smithing)
	{
		return (smithing.ancientAdena() <= 0L) || (mammonSpot(bot) != null);
	}

	/**
	 * @return what a bot may buy in this town: only pieces it is allowed to wear, so a shop list can never put gear on a
	 *         bot that the gear filter keeps off players
	 */
	private static List<LivingGear.Offer> offersIn(GearShop shop, Town town, long buyer)
	{
		return wearable(shop, shop.offers(town, buyer));
	}

	private static List<LivingGear.Offer> wearable(GearShop shop, List<LivingGear.Offer> all)
	{
		final List<LivingGear.Offer> offers = new ArrayList<>();
		for (LivingGear.Offer offer : all)
		{
			if (shop.wearable(offer.piece().itemId()))
			{
				offers.add(offer);
			}
		}
		return offers;
	}

	/**
	 * The town a bot hunting in a zone goes to: the nearest one with shops on its own land. On an island without such a
	 * town, the cheapest town whose gatekeeper goes to the zone, as the way it came (FPC-277).
	 */
	private static Town townFor(ColdBot bot, Zone zone, ZoneCatalog catalog)
	{
		final Point here = point(bot);
		final Town town = catalog.nearestShoppingTown(here);
		if ((town == null) || (zone == null) || catalog.sameLand(here, town.arrival()))
		{
			return town;
		}
		Town best = null;
		long bestFee = Long.MAX_VALUE;
		for (ZoneCatalog.Teleport teleport : zone.teleports())
		{
			final Town candidate = catalog.town(teleport.town());
			if ((candidate != null) && candidate.hasGrocer() && (teleport.fee() < bestFee))
			{
				best = candidate;
				bestFee = teleport.fee();
			}
		}
		return (best != null) ? best : town;
	}

	static Point point(ColdBot bot)
	{
		return new Point(bot.getX(), bot.getY(), bot.getZ());
	}

	static void moveTo(ColdBot bot, Point point)
	{
		bot.setX(point.x());
		bot.setY(point.y());
		bot.setZ(point.z());
	}
}
