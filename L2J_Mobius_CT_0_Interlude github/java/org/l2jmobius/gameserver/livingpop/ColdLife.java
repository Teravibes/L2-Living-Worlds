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
	/** A live bot walking to a village master to change between its main class and its subclass (ColdLife.switchClass). */
	public static final String VILLAGE_MASTER = "village_master";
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
	/** A gambler bot at the Monster Race Track, walking to the Race Manager to bet or claim (BotRace). */
	public static final String RACE_TRACK = "race_track";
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
	/** FPC-628: a batch this big is worth a trainer trip of its own at once */
	public static final int SKILL_TRIP_BIG = 10;
	/** FPC-628: a smaller batch gets a trip of its own once its oldest skill has waited this many levels */
	public static final int SKILL_TRIP_LAG = 3;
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

		/**
		 * @param town a town
		 * @param weapons true for the merchants that sell weapons, false for armor, shields and jewelry
		 * @return where those merchants of the town stand
		 */
		default List<Point> merchantsSelling(Town town, boolean weapons)
		{
			return List.of();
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

		/** @return the D grade armor and jewelry targets (gear_targets.tsv), or null when none is loaded */
		default ArmorRules.Targets armorTargets()
		{
			return null;
		}

		/**
		 * @param town a town, or null for every town together
		 * @return the no grade armor and jewelry exchange chains of the town's exchange merchants (multisell 3)
		 */
		default ArmorRules.Graph exchangeGraph(Town town)
		{
			return new ArmorRules.Graph(List.of(), id -> 0L);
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

	static volatile Manor _manor; // null: bots do no manor work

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

		/** @return what an NPC vendor pays for one of an item (FPC-542: the unsold listings price is set against it) */
		default long vendorPrice(int itemId)
		{
			return 0L;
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

		/**
		 * Puts what a hunter brought to town into that town's stock as its own listing, when hunters own their loot
		 * (FPC-537): it is paid when a player or a bot buys it, or by the trader once it waited long enough unsold. The
		 * caller has already taken the items out of the bot; the bot's next row save writes the listing with it.
		 * @param bot the hunter
		 * @param town the town
		 * @param itemId the item
		 * @param count how many
		 * @return false when hunters sell to the trader instead (nothing was listed)
		 */
		default boolean listLoot(ColdBot bot, String town, int itemId, long count)
		{
			return false;
		}

		/** @return true when {@link #listLoot} lists what hunters bring (paid when it sells), so their items are not cash at the visit */
		default boolean huntersOwnLoot()
		{
			return false;
		}

		/**
		 * Sells what a hunter brought to town into other bots' buy orders for it, the oldest first (FPC-539). The items go
		 * into the town stock of each order, under its buyer's name, written with the hunter's next row save; the hunter's
		 * pay comes out of the adena the orders hold. The caller has already taken the items out of the bot and pays it.
		 * @param bot the hunter
		 * @param town the town it is in
		 * @param itemId the item
		 * @param count how many it offers
		 * @return {how many sold, the adena they bring}; nothing when buy orders are off
		 */
		default long[] sellToOrders(ColdBot bot, String town, int itemId, long count)
		{
			return new long[2];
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
			return buyFromTrader(bot, town, itemIds, Long.MAX_VALUE);
		}

		/** @return what the town trader asks a bot for one (buyFromTrader's price), 0 when it has no price */
		default long traderSellPrice(int itemId)
		{
			return 0L;
		}

		/**
		 * Buys up to {@code count} of one item from the town trader at most {@code maxPrice} each, in one go.
		 * @return how many it bought
		 */
		default long buyFromTrader(ColdBot bot, String town, int itemId, long count, long maxPrice)
		{
			return 0L;
		}

		/** As above, only at a price of at most {@code maxPrice}. */
		default int buyFromTrader(ColdBot bot, String town, List<Integer> itemIds, long maxPrice)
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

		/**
		 * Gear from bots first (FPC-540): a bot about to buy a piece "from another player" (nobody sells it) orders it from
		 * the other bots instead, one order per gear slot. The order's adena is held in the order book.
		 * @param slot the gear slot's number
		 * @param cash what it may spend
		 * @return the adena now held for a new order (the caller takes it from the purse), 0 when an order for the slot is
		 *         already open (it buys nothing for the slot now), or -1 when it buys the piece the old way (off, its order
		 *         for this piece ran out unfilled not long ago, or it cannot pay the order)
		 */
		default long orderGear(ColdBot bot, String town, int itemId, int slot, long cash)
		{
			return -1L;
		}

		/** @return whether a bot waits on a gear wish order for a gear slot (FPC-540) */
		default boolean waitsOnGear(ColdBot bot, int slot)
		{
			return false;
		}

		/**
		 * Picks up the gear the bot's filled gear wish orders brought (FPC-540), from every town it waits in, into its bag.
		 * @return item id to how many
		 */
		default Map<Integer, Long> collectGear(ColdBot bot)
		{
			return Map.of();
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

		/**
		 * The shot stalls (ShotShops, FPC-541): when the crafters' shelf runs short, a bot buys the rest of its batch here. They never run
		 * out, and the adena paid leaves the world.
		 * @return the towns with a stall for this shot (empty when the stalls are off)
		 */
		default List<String> stallTowns(int shotItemId)
		{
			return List.of();
		}

		/** @return what one shot costs at a shot stall, or -1 when there is none */
		default long stallPrice(int shotItemId)
		{
			return -1L;
		}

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

		/** Whispers a real player as this crafter (FPC-660; nothing for a bot or a player offline). */
		default void tellPlayer(long playerId, String crafter, String text)
		{
		}

		/** @return the gear recipes she could use */
		default List<GearCrafting.Recipe> gearRecipes()
		{
			return List.of();
		}

		/**
		 * @return the recipe an order is crafted from: the gear recipes, and for a player's order also the materials and shots a
		 *         gear crafter can make (FPC-659); null when there is none
		 */
		default GearCrafting.Recipe orderRecipe(int productId)
		{
			for (GearCrafting.Recipe recipe : gearRecipes())
			{
				if (recipe.productId() == productId)
				{
					return recipe;
				}
			}
			return null;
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

		/** @return as {@link #gearMarket(double, long)} for one crafter: what is held for it alone counts too (FPC-592) */
		default GearCrafting.Market gearMarket(double share, long forBot, long crafter)
		{
			return gearMarket(share, forBot);
		}

		/** @return whether a real player has a request or an order going with her (the hunters' wishes wait meanwhile) */
		default boolean gearPlayerBusy()
		{
			return false;
		}

		/** @return the crafter a real player's request asked, by id (0: the Merchant; FPC-636) */
		default long gearPlayerCrafter(long playerId)
		{
			return 0L;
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

		/** @return the fewest crafts of shots it buys the materials for in Giran (FPC-555: crafted there at once); a smaller batch is crafted wherever it shops */
		default long isleMinCrafts()
		{
			return 0L;
		}
	}

	/** The price of something nobody sells to the bot: too high to buy (no NPC sells D and better shots; they come only from the shops). */
	static final long NO_GROCER_SHOTS = SupplyPlanner.NOT_SOLD;

	/**
	 * @param activity an activity label
	 * @return whether the bot is hunting (so experience, adena and soulshot use accrue)
	 */
	public static boolean isHunting(String activity)
	{
		return (activity == null) || HUNTING.equals(activity);
	}

	/** See {@link ColdLifeTravel#adoptStartingZone}. */
	public static boolean adoptStartingZone(ColdBot bot, ZoneCatalog catalog)
	{
		return ColdLifeTravel.adoptStartingZone(bot, catalog);
	}

	/** Experimental bot downtime: the share of the population off hunting at any time, and how long each bot's off-hours last (0: off). */
	static volatile double _downtimeShare = 0;
	static volatile long _downtimeMs = 0;
	/** A hunter goes to town for its off-hours only with at least this long of them left. */
	static final long DOWNTIME_TRIP_MIN_MS = 15 * 60_000L;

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
	static volatile int _downtimeLogoutPercent = 50;

	/** @param percent module.ini DowntimeLogoutPercent: the chance in 100 that a bot's off-hours are spent logged off rather than in town (0: all hang out) */
	public static void setDowntimeLogout(int percent)
	{
		_downtimeLogoutPercent = Math.max(0, Math.min(100, percent));
	}

	/** See {@link ColdLifeWorldActivities#logsOff}. */
	static boolean logsOff(long botId, long now)
	{
		return ColdLifeWorldActivities.logsOff(botId, now);
	}

	/** See {@link ColdLifeWorldActivities#loggedOff}. */
	public static boolean loggedOff(ColdBot bot, long now)
	{
		return ColdLifeWorldActivities.loggedOff(bot, now);
	}

	/** See {@link ColdLifeWorldActivities#offDutyUntil}. */
	public static long offDutyUntil(ColdBot bot, long now)
	{
		return ColdLifeWorldActivities.offDutyUntil(bot, now);
	}

	/** See {@link ColdLifeWorldActivities#offDutyUntil}. */
	public static long offDutyUntil(long botId, long now)
	{
		return ColdLifeWorldActivities.offDutyUntil(botId, now);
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
		ColdLifeCrafting.tendShopRequest(bot, now, context, events); // a craft shop a player asked for (FPC-660) comes before its own store
		tendStore(bot, now, context, events);
		if (questErrands(bot, now, context))
		{
			// FPC-530: a bot on its quest's NPC stops walks them back to back. Each step is played at the time its leg ended, so the next
			// leg starts there and not at this turn's time: a turn spaced minutes from the last (3,300 bots at 128 a 30 s tick is ~13 min)
			// covers every stop that fits into it, as a hunting turn fills its span with kills, instead of one stop and the rest idle.
			for (int step = 0; (step < QUEST_CHAIN_STEPS) && questErrands(bot, now, context); step++)
			{
				final long endAt = bot.getLeg().endAt();
				advanceLife(bot, endAt, 0L, context, events);
				if ((bot.getLeg() == null) || (bot.getLeg().endAt() <= endAt))
				{
					break; // no new leg, or one that does not move the clock: the next turn goes on from here
				}
			}
		}
		else
		{
			advanceLife(bot, now, elapsedMs, context, events);
		}
		tendStore(bot, now, context, events); // the step may have ended the break
	}

	/** At most this many quest stops are walked in one turn (a guard; a 13 minute turn holds about ten). */
	static final int QUEST_CHAIN_STEPS = 24;

	/** The town and travel steps a quest's NPC stops are made of (FPC-530); hunting, breaks and the rest keep one step a turn. */
	private static final Set<String> QUEST_CHAIN_ACTIVITIES = Set.of(CLASS_MASTER, TO_TOWN, IN_TOWN, ESCAPING, WALKING_TO_TOWN);

	/**
	 * @return whether the bot is between two stops of a walked quest (an NPC to see or a class master to hand in to) and the leg it is on ended before
	 *         {@code now}: such a step is played at the leg's end (FPC-530)
	 */
	static boolean questErrands(ColdBot bot, long now, Context context)
	{
		final TravelLeg leg = bot.getLeg();
		if ((leg == null) || !leg.done(now) || (context == null) || !QUEST_CHAIN_ACTIVITIES.contains(bot.getActivity()))
		{
			return false;
		}
		final ClassPath.Quest quest = bot.getQuest();
		return ColdLifeQuests.onQuestStop(bot, context) || ((quest != null) && quest.needsMaster() && (context.classQuestMs() != null));
	}

	/** When an idle bot with nothing to list looks again (bot id to LivingClock time). */
	static final java.util.concurrent.ConcurrentHashMap<Long, Long> _storeRetryAt = new java.util.concurrent.ConcurrentHashMap<>();
	static final long STORE_RETRY_MS = 60_000L;

	/** Whether bots open private stores while they sit in town (module.ini PrivateStores). */
	static volatile boolean _privateStores = true;

	/** Whether a bot's character bears Zariche or Akamanah (set by the manager; nobody does in a test unless it says so). */
	static volatile java.util.function.Predicate<ColdBot> _cursedBearer = bot -> false;

	/** @param bearer tells whether a bot's character bears a cursed weapon (LivingPopulationManager.holdsCursed) */
	public static void setCursedBearer(java.util.function.Predicate<ColdBot> bearer)
	{
		_cursedBearer = (bearer == null) ? (bot -> false) : bearer;
	}

	/** See {@link ColdLifeWorldActivities#bearsCursed}. */
	static boolean bearsCursed(ColdBot bot)
	{
		return ColdLifeWorldActivities.bearsCursed(bot);
	}

	/**
	 * A bot on its class change quest (taking it, walking its steps, or heading back to hand it in) takes no off-hours and no
	 * AFK break in town: it keeps at the quest until the class change is done.
	 * @param bot the bot
	 * @return whether its class change quest is running
	 */
	static boolean onClassQuest(ColdBot bot)
	{
		return bot.getQuest() != null;
	}

	/** Whether an idle live crafter opens a dwarven manufacture store (module.ini ManufactureStores; PrivateStores must be on too). */
	static volatile boolean _manufactureStores = true;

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

	/** See {@link ColdLifeWorldActivities#tendStore}. */
	static void tendStore(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.tendStore(bot, now, context, events);
	}

	/** See {@link ColdLifeCrafting#tendWorkshop}. */
	static void tendWorkshop(ColdBot bot, long now, Context context, Storage storage, List<DecisionLog.Event> events)
	{
		ColdLifeCrafting.tendWorkshop(bot, now, context, storage, events);
	}

	/** See {@link ColdLifeWorldActivities#deferStore}. */
	static void deferStore(ColdBot bot, long now)
	{
		ColdLifeWorldActivities.deferStore(bot, now);
	}

	/** See {@link ColdLifeWorldActivities#closeStore}. */
	private static void closeStore(ColdBot bot, Storage storage, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.closeStore(bot, storage, events);
	}

	/** See {@link ColdLifeWorldActivities#recallStore}. */
	static void recallStore(ColdBot bot, Context context)
	{
		ColdLifeWorldActivities.recallStore(bot, context);
	}

	/** See {@link ColdLifeShopping#buyIdleShots}. */
	static boolean buyIdleShots(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeShopping.buyIdleShots(bot, town, context, events);
	}

	/** See {@link ColdLifeShopping#shotBuyLine}. */
	static List<BotStores.Line> shotBuyLine(ColdBot bot, Context context) // shortcut: the BUY store holds one shots line (potions come from the grocer), see MODULE.md
	{
		return ColdLifeShopping.shotBuyLine(bot, context);
	}

	private static void advanceLife(ColdBot bot, long now, long elapsedMs, Context context, List<DecisionLog.Event> events)
	{
		trackSkills(bot, context, events);
		learnInPlace(bot, context, events); // the skill window option: learns wherever it is, after the hunt's SP and levels are on the row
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
		if (AFK.equals(activity) && !leg.done(now) && onClassQuest(bot))
		{
			// It is on its class change quest (or was AFK when this rule came in): no break in town, back to the quest.
			events.add(new DecisionLog.Event(null, "Cuts its break short: it is on its class change quest and heads back out"));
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
				if ((town != null) && !ColdLifeQuests.windowLearns(bot) && ((town.trainer(bot.getClassId()) != null) || (town.master(ClassPath.trainer(bot.getClassId())) != null))) // with the skill window option it learns in place on the next step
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
			case VILLAGE_MASTER:
			{
				noblessePath(bot, now, context, events, true); // at the village master: the class switch it walked here for
				bot.setActivity(IN_TOWN);
				finishErrands(bot, now, context, events); // the shopping it put off to see the master first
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
			case RACE_TRACK:
			{
				finishRaceTrack(bot, now, context, events);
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

	/** See {@link ColdLifeQuests#classChangePending}. */
	public static boolean classChangePending(ColdBot bot, Context life)
	{
		return ColdLifeQuests.classChangePending(bot, life);
	}

	/** See {@link ColdLifeQuests#cutShortForClassChange}. */
	private static boolean cutShortForClassChange(ColdBot bot, String activity, TravelLeg leg, long now, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeQuests.cutShortForClassChange(bot, activity, leg, now, context, events);
	}

	/** See {@link ColdLifeWorldActivities#beastFed}. */
	public static boolean beastFed(ColdBot bot, ZoneCatalog catalog)
	{
		return ColdLifeWorldActivities.beastFed(bot, catalog);
	}

	/** See {@link ColdLifeWorldActivities#feedColdBeast}. */
	private static void feedColdBeast(ColdBot bot, long elapsedMs, Context context)
	{
		ColdLifeWorldActivities.feedColdBeast(bot, elapsedMs, context);
	}

	static void hunt(ColdBot bot, long now, long elapsedMs, Context context, List<DecisionLog.Event> events)
	{
		// A train another bot towed onto this one (either cold model): rolled with its own death odds for the span the setting names. Taken first, so a
		// bot thrown out of the zone below leaves the train behind instead of carrying it to its next zone.
		final long trained = bot.takeTrained();
		final Zone inside = context.catalog().zone(bot.getZone());
		if ((inside != null) && inside.isSevenSigns() && !mayEnter(bot, inside))
		{
			thrownOut(bot, inside, now, context, events);
			return;
		}
		final Zone trainZone = (trained > 0L) ? context.catalog().zone(bot.getZone()) : null;
		if ((trainZone != null) && (context.risk() != null) && !bot.isHotLock())
		{
			events.add(new DecisionLog.Event(null, "Monsters that another bot ran from came for it in " + trainZone.name()));
			if (dies(bot, trainZone, now, trained, context, events))
			{
				return;
			}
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

	/** See {@link ColdLifeTravel#walksOnFromHunt}. */
	public static boolean walksOnFromHunt(String before, String after)
	{
		return ColdLifeTravel.walksOnFromHunt(before, after);
	}

	/** See {@link ColdLifeTravel#migrateZones}. */
	public static String migrateZones(ColdBot bot, ZoneCatalog catalog)
	{
		return ColdLifeTravel.migrateZones(bot, catalog);
	}

	/** See {@link ColdLifeTravel#setHomeTowns}. */
	public static void setHomeTowns(java.util.function.LongFunction<String> homes)
	{
		ColdLifeTravel.setHomeTowns(homes);
	}

	/** See {@link ColdLifeTravel#homeVisit}. */
	public static ZoneCatalog.Route homeVisit(ColdBot bot, Town near, Context context)
	{
		return ColdLifeTravel.homeVisit(bot, near, context);
	}

	/** See {@link ColdLifeTravel#plan}. */
	static void plan(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeTravel.plan(bot, now, context, events);
	}

	/** See {@link ColdLifeTravel#mustLeave}. */
	public static boolean mustLeave(ZoneChooser.Situation here, Zone zone)
	{
		return ColdLifeTravel.mustLeave(here, zone);
	}

	/** How long after an area walk a bot whose area still fits waits before it walks to another. */
	public static final long AREA_WALK_COOLDOWN_MS = 30 * 60_000L;
	/** The height gap (z) between two areas of a ground over which no walk is made without ramp data. */
	public static final int AREA_WALK_Z_GAP = 500;

	/** See {@link ColdLifeTravel#arriveInTown}. */
	static void arriveInTown(ColdBot bot, long now, Context context, List<DecisionLog.Event> events, boolean escaped)
	{
		ColdLifeTravel.arriveInTown(bot, now, context, events, escaped);
	}

	/** See {@link ColdLifeTravel#errandPosition}. */
	public static Point errandPosition(Town town, Point from, long startAt, long now, Params travel)
	{
		return ColdLifeTravel.errandPosition(town, from, startAt, now, travel);
	}

	/** Starts the town errands: walk to the grocer, shop, walk to the gatekeeper. */
	static void startErrands(ColdBot bot, long now, Context context)
	{
		// FPC-627: the HP and MP it carried from its last hunt were never restored in town, so after most town stops it
		// sat out its next hunt (a third of those hunts were spent only resting in a x100 run). The way to town and the
		// round of the shops give it the time a player uses to regenerate: it leaves town rested.
		bot.setSimHp(-1);
		bot.setSimMp(-1);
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

	/** See {@link ColdLifeShopping#visitStops}. */
	public static List<Point> visitStops(ColdBot bot, Town town, Context context)
	{
		return ColdLifeShopping.visitStops(bot, town, context);
	}

	/** See {@link ColdLifeShopping#purse}. */
	static long purse(ColdBot bot, Context context)
	{
		return ColdLifeShopping.purse(bot, context);
	}

	/** See {@link ColdLifeWorldActivities#dies}. */
	static boolean dies(ColdBot bot, Zone zone, long now, long elapsedMs, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeWorldActivities.dies(bot, zone, now, elapsedMs, context, events);
	}

	/** See {@link ColdLifeWorldActivities#died}. */
	public static boolean died(ColdBot bot, Zone zone, long now, Context context, List<DecisionLog.Event> events, String why)
	{
		return ColdLifeWorldActivities.died(bot, zone, now, context, events, why);
	}

	/** See {@link ColdLifeWorldActivities#canSupplyForRaid}. */
	public static boolean canSupplyForRaid(ColdBot bot, Context context)
	{
		return ColdLifeWorldActivities.canSupplyForRaid(bot, context);
	}

	/** See {@link ColdLifeWorldActivities#prepareForRaid}. */
	public static void prepareForRaid(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.prepareForRaid(bot, context, events);
	}

	/** See {@link ColdLifeWorldActivities#lostClash}. */
	static void lostClash(ColdBot bot, String against, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.lostClash(bot, against, context, events);
	}

	/** See {@link ColdLifeWorldActivities#lostWarSkirmish}. */
	static void lostWarSkirmish(ColdBot bot, String against, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.lostWarSkirmish(bot, against, context, events);
	}

	/** See {@link ColdLifeWorldActivities#raisedInParty}. */
	static void raisedInParty(ColdBot bot, double restorePercent, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.raisedInParty(bot, restorePercent, context, events);
	}

	/** See {@link ColdLifeWorldActivities#wipedInRaid}. */
	static void wipedInRaid(ColdBot bot, String bossName, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.wipedInRaid(bot, bossName, context, events);
	}

	/** See {@link ColdLifeWorldActivities#diedInRaid}. */
	static void diedInRaid(ColdBot bot, Town town, String bossName, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.diedInRaid(bot, town, bossName, now, context, events);
	}

	/** See {@link ColdLifeWorldActivities#diedHot}. */
	public static Town diedHot(ColdBot bot, Point where, boolean inTown, long now, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeWorldActivities.diedHot(bot, where, inTown, now, context, events);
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

	static volatile boolean _enchanting = true;
	private static volatile boolean _specialAbilities = true;

	/** @param on whether bots level soul crystals and have special abilities put into their weapons (BotSpecialAbilities) */
	public static void setSpecialAbilities(boolean on)
	{
		_specialAbilities = on;
	}

	/** @return whether bots level soul crystals (BotSpecialAbilities) */
	public static boolean specialAbilities()
	{
		return _specialAbilities;
	}

	/** @return the soul crystal it holds ({colour, stage, item id}), or null */
	public static int[] heldCrystal(ColdBot bot)
	{
		for (int itemId : bot.getItems().held().keySet())
		{
			final int[] crystal = SoulCrystals.of(itemId);
			if (crystal != null)
			{
				return new int[] { crystal[0], crystal[1], itemId };
			}
		}
		return null;
	}

	/**
	 * Kills raise the soul crystal it holds (SoulCrystals.levelUp) up to the stage its weapon's recipe takes: a cold hunting span's kills at its zone's
	 * chances, or one live kill at that monster's chance. The crystal is in the row's bag, hot or cold.
	 * @param chanceAt the chance one kill raises a crystal of a stage
	 */
	public static void levelCrystal(ColdBot bot, double kills, java.util.function.IntToDoubleFunction chanceAt, Random random, List<DecisionLog.Event> events)
	{
		if (!_specialAbilities || (kills <= 0.0) || (bot.getId() < 0)) // never a real player's character on autopilot (a party or raid soul included)
		{
			return;
		}
		final int[] crystal = heldCrystal(bot);
		if (crystal == null)
		{
			return;
		}
		final int target = crystalTarget(bot, crystal);
		if (target <= crystal[1])
		{
			return;
		}
		final int stage = SoulCrystals.levelUp(crystal[1], target, kills, chanceAt, random);
		if ((stage > crystal[1]) && bot.getItems().remove(crystal[2], 1L))
		{
			bot.getItems().takeIn(SoulCrystals.item(crystal[0], stage), 1L);
			events.add(new DecisionLog.Event(null, "Its soul crystal absorbed souls while hunting: now stage " + stage + ((stage >= target) ? ", ready for its weapon" : "")));
		}
	}

	/** @return the stage its crystal levels to: the stage its weapon's recipe of the crystal's colour takes (its own stage when none: it stays) */
	public static int crystalTarget(ColdBot bot, int[] crystal)
	{
		final Integer weapon = gearOf(bot).get(LivingGear.Slot.WEAPON);
		final SoulCrystals.Recipe recipe = (weapon == null) ? null : SoulCrystals.best(SoulCrystals.recipes(weapon), ZoneCombat.roleOf(bot.getClassId()) == ZoneCombat.Role.MAGE, crystal[0]);
		return ((recipe == null) || (recipe.stage() < crystal[1])) ? crystal[1] : recipe.stage();
	}

	/** A crystal above this stage (raid boss souls) is never thrown away when its weapon changes: it waits for a weapon that takes it. */
	static final int KEEP_CRYSTAL_STAGE = 10;

	/** A bot whose crystal is ready saves for the fee (and buys no shop gear) only while its hunting earns the rest within this many hours. */
	static final double ABILITY_SAVE_HOURS = 4.0;
	/** When each bot began saving for the blacksmith (LivingClock): after twice ABILITY_SAVE_HOURS it shops for gear again (its income fell short). */
	private static final Map<Long, Long> ABILITY_SAVING_SINCE = new java.util.concurrent.ConcurrentHashMap<>();

	/** @return false, and the bot is not saving for the blacksmith (its saving clock, if any, is cleared) */
	private static boolean notSaving(ColdBot bot)
	{
		ABILITY_SAVING_SINCE.remove(bot.getId());
		return false;
	}

	/**
	 * Weapon special abilities (SoulCrystals), on a town visit. A bot of level 40 or more whose weapon takes an ability and that holds no soul crystal
	 * takes Q350 and gets a stage 0 crystal of the colour of the ability its role wants most on that weapon; it levels while it hunts (the manager's span,
	 * LevelUpCrystalData). Once the crystal has the exact stage its weapon's recipe takes, the blacksmith puts it in, with the recipe's gemstones (those it
	 * lacks bought at their list price) and adena: its weapon becomes the ability version, at the same enchant. Live bots too (their character is re-equipped); never autopilot.
	 * A crystal its weapon cannot use (the weapon changed) is thrown away for a new one.
	 * @return whether its crystal is ready and it saves for the blacksmith (it buys no shop gear meanwhile): only while the fee is within
	 *         ABILITY_SAVE_HOURS of its hunting income, so a bot far from the fee keeps upgrading its gear
	 * Missing gemstones are bought from the town trader's stock (no NPC sells them), or it waits.
	 * shortcut: Q350's crystal and the blacksmith are had in any town (no trip to Q350's three NPCs or a blacksmith); the Blacksmith of Mammon's A and S
	 * abilities (stages 11 to 13) are had in any town too.
	 */
	public static boolean specialAbility(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		if (!_specialAbilities || (bot.getId() < 0) || (context.gear() == null) || (bot.getGear() == null) || (bot.getLevel() < SoulCrystals.QUEST_LEVEL)) // live bots too; never a real player's character on autopilot (its row id is negative)
		{
			return notSaving(bot);
		}
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		final Integer weapon = gear.get(LivingGear.Slot.WEAPON);
		final List<SoulCrystals.Recipe> recipes = (weapon == null) ? List.of() : SoulCrystals.recipes(weapon);
		if (recipes.isEmpty())
		{
			return notSaving(bot);
		}
		final boolean mage = ZoneCombat.roleOf(bot.getClassId()) == ZoneCombat.Role.MAGE;
		int[] crystal = heldCrystal(bot);
		final SoulCrystals.Recipe fits = (crystal == null) ? null : SoulCrystals.best(recipes, mage, crystal[0]);
		if ((crystal != null) && ((fits == null) || (fits.stage() < crystal[1])) && (crystal[1] > KEEP_CRYSTAL_STAGE))
		{
			return false; // a crystal past stage 10 took raid souls: kept for an A or S weapon that takes it, no ability on this one meanwhile
		}
		if ((crystal != null) && ((fits == null) || (fits.stage() < crystal[1])))
		{
			// Its weapon changed and the crystal is of no use on it (no recipe of its colour, or past the stage it takes): thrown away for a new one.
			bot.getItems().remove(crystal[2], 1L);
			events.add(new DecisionLog.Event(null, "Throws away a soul crystal its weapon cannot use"));
			crystal = null;
		}
		if (crystal == null)
		{
			final SoulCrystals.Recipe wanted = SoulCrystals.best(recipes, mage, -1);
			bot.getItems().takeIn(SoulCrystals.item(wanted.color(), 0), 1L);
			EconomyLedger.get().move(EconomyLedger.Move.QUEST_ITEMS, town.name(), SoulCrystals.item(wanted.color(), 0), 1L, 0L); // Q350's crystal
			events.add(new DecisionLog.Event(null, "Takes Enhance Your Weapon (Q350) and gets a soul crystal for " + wanted.effect() + " on its weapon"));
			return notSaving(bot);
		}
		final SoulCrystals.Recipe recipe = fits;
		if (recipe.stage() != crystal[1])
		{
			return notSaving(bot); // still levelling
		}
		final long haveGems = bot.getItems().held().getOrDefault(recipe.gemId(), 0L);
		final long buyGems = Math.max(0L, recipe.gems() - haveGems);
		final Storage storage = context.storage();
		final long gemPrice = ((buyGems <= 0L) || (storage == null)) ? 0L : storage.traderSellPrice(recipe.gemId());
		if ((buyGems > 0L) && ((gemPrice <= 0L) || (storage.stocked(town.name(), recipe.gemId()) < buyGems)))
		{
			// No NPC sells gemstones: only what players and bots sold the town trader. It waits until it finds them or the trader has enough.
			events.add(new DecisionLog.Event("wait-gems", "Its soul crystal is ready for " + recipe.effect() + " but it lacks " + buyGems + " gemstones and the trader in " + town.name() + " has too few"));
			return notSaving(bot);
		}
		final long gemCost = buyGems * gemPrice;
		final long cost = recipe.adena() + gemCost;
		// Paid out of what it may spend on gear: never its reserve, the money held for its next grade, a class trip or a quest stop.
		final long budget = Math.max(0L, upgradeBudget(bot, bot.getAdena(), context) - bot.getGradeReserve() - classTripHold(bot, town, context) - questCost(bot, context));
		if (budget < cost)
		{
			final long now = LivingClock.now();
			if ((cost - budget) > (bot.getIncomeRate() * ABILITY_SAVE_HOURS))
			{
				ABILITY_SAVING_SINCE.remove(bot.getId());
				return false; // out of reach for now: it keeps upgrading its gear
			}
			final Long started = ABILITY_SAVING_SINCE.putIfAbsent(bot.getId(), now);
			if (started == null)
			{
				events.add(new DecisionLog.Event("wait-ability", "Its soul crystal is ready for " + recipe.effect() + " and it saves for the blacksmith (" + DecisionLog.num(cost) + " adena)"));
			}
			return (started == null) || ((now - started) <= (long) (2 * ABILITY_SAVE_HOURS * 3_600_000L)); // it buys no gear meanwhile, unless it has saved too long (its income fell short)
		}
		ABILITY_SAVING_SINCE.remove(bot.getId());
		if (buyGems > 0L)
		{
			if (storage.buyFromTrader(bot, town.name(), recipe.gemId(), buyGems, gemPrice) < buyGems)
			{
				return false; // the trader ran short after all: the gemstones bought wait in its bag (keep) for the next visit
			}
		}
		// The gemstones first: they are never lost; the crystal last, once everything else is taken.
		if (((recipe.gems() > 0L) && !bot.getItems().remove(recipe.gemId(), recipe.gems())) || !bot.getItems().remove(crystal[2], 1L))
		{
			return false;
		}
		EconomyLedger.get().move(EconomyLedger.Move.BLACKSMITH_USED, town.name(), recipe.gemId(), recipe.gems(), 0L);
		EconomyLedger.get().move(EconomyLedger.Move.BLACKSMITH_USED, town.name(), crystal[2], 1L, 0L);
		bot.setAdena(bot.getAdena() - recipe.adena()); // the gemstones were paid to the trader
		EconomyLedger.get().money(EconomyLedger.Flow.GEAR, bot, town.name(), recipe.adena());
		final int enchant = bot.getEnchant(weapon);
		gear.put(LivingGear.Slot.WEAPON, recipe.productId());
		setGear(bot, gear, context.gear());
		bot.setEnchant(recipe.productId(), enchant); // the blacksmith keeps the enchant (maintainEnchantment)
		final LivingGear.Piece made = context.gear().items().piece(recipe.productId());
		events.add(new DecisionLog.Event(null, "Had " + recipe.effect() + " put into its weapon" + ((made == null) ? "" : (": now " + made.name())) + " in " + town.name() + " for " + DecisionLog.num(cost) + " adena"));
		return false;
	}

	/** @param on whether bots read the enchant scrolls they find on their gear (BotEnchanting) */
	public static void setEnchanting(boolean on)
	{
		_enchanting = on;
	}

	/** @return whether the scroll is one the bot reads on what it wears, or on the gear of its next grade soon (it keeps it rather than sell it) */
	/**
	 * How many of a scroll the bot keeps (FPC-605): what its pieces of the scroll's grade still take to their target (the safe
	 * level, or +6 with a blessed scroll). For the grade it reaches soon it counts the pieces it wears now as that many pieces
	 * to come; a bot saving up for something and short of adena keeps none for that coming grade (it lists them instead).
	 * @return how many to keep, 0 for none
	 */
	static long scrollsKept(ColdBot bot, Enchanting.Scroll scroll, Context context)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || (bot.getGear() == null))
		{
			return 0L;
		}
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		final int allowed = LivingGear.allowedGrade(bot.getLevel());
		final int next = LivingGear.nextGradeLevel(bot.getLevel());
		final int ahead = (context.storage() == null) ? 0 : context.storage().futureGearLevels();
		if ((scroll.grade() == (allowed + 1)) && (next > 0) && ((next - bot.getLevel()) <= ahead))
		{
			if (bot.getSavingGap() > bot.getAdena())
			{
				return 0L; // short of adena for what it saves for: money first, the scrolls are listed
			}
			long pieces = 0L;
			for (LivingGear.Slot slot : gear.keySet())
			{
				if ((slot != LivingGear.Slot.SHIELD) && ((slot == LivingGear.Slot.WEAPON) == scroll.weapon()) && !LivingGear.secondCopy(gear, slot))
				{
					pieces++;
				}
			}
			return Math.max(scroll.weapon() ? 1L : 0L, pieces) * Enchanting.target(scroll, scroll.weapon(), false, false, false);
		}
		long need = 0L;
		for (Map.Entry<LivingGear.Slot, Integer> entry : gear.entrySet())
		{
			final LivingGear.Piece piece = shop.items().piece(entry.getValue());
			final boolean onWeapon = entry.getKey() == LivingGear.Slot.WEAPON;
			if ((piece == null) || (piece.grade() != scroll.grade()) || (onWeapon != scroll.weapon()) || piece.shadow() || (entry.getKey() == LivingGear.Slot.SHIELD) || LivingGear.secondCopy(gear, entry.getKey()))
			{
				continue; // the pieces enchantTarget would take
			}
			final boolean gambler = onWeapon && !scroll.blessed() && Enchanting.gambler(bot.getId());
			need += Math.max(0, Enchanting.target(scroll, onWeapon, piece.fullBody(), gambler, gambler && gambleBackup(bot, piece, context)) - bot.getEnchant(piece.itemId()));
		}
		return need;
	}

	static boolean usableScroll(ColdBot bot, Enchanting.Scroll scroll, Context context)
	{
		final int allowed = LivingGear.allowedGrade(bot.getLevel());
		final int next = LivingGear.nextGradeLevel(bot.getLevel());
		final int ahead = (context.storage() == null) ? 0 : context.storage().futureGearLevels();
		if ((scroll.grade() == (allowed + 1)) && (next > 0) && ((next - bot.getLevel()) <= ahead))
		{
			return true; // for the gear of the grade it reaches soon
		}
		final GearShop shop = context.gear();
		return (shop != null) && (bot.getGear() != null) && (enchantTarget(bot, gearOf(bot), scroll, shop.items(), context) != null); // a piece it wears still wants it (of any grade: it may still wear lower-grade gear)
	}

	/**
	 * A bot reads the enchant scrolls it holds on the gear it wears, by the stock odds (Enchanting): every piece of the scroll's grade to the safe
	 * level (+3, +4 for a full-body armor), past it with blessed scrolls up to Enchanting.BLESSED_TARGET, and with normal scrolls only a gambler, only
	 * on its weapon, and only while it could buy the weapon again. A weapon scroll goes on the weapon, an armor scroll on the least enchanted armor
	 * or jewelry piece of its grade. A normal scroll that fails breaks the piece into crystals; a blessed one sets it back to +0. Hot or cold: a
	 * live bot's character wears the result (HotColdHandoff re-equips the piece at its new enchant, or destroys a broken one).
	 * shortcut: a live bot reads its scrolls on its town step, which is not held back by a fight (town steps run in town anyway).
	 * A broken piece leaves the crystals the stock failure leaves. Normal scrolls to the safe level may be bought from the town trader (buyScrolls).
	 * shortcut: of a piece worn twice (two of one ring) only one copy is enchanted (enchants are kept per item id, on one copy), upgrade when a second
	 * enchanted copy matters; blessed scrolls come only from drops and spoils.
	 */
	public static void enchantGear(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final GearShop shop = context.gear();
		if (!_enchanting || (bot.getId() < 0) || (shop == null) || (bot.getGear() == null)) // hot or cold, never a real player's character on autopilot (its row id is negative): its scrolls and gear are the player's
		{
			return;
		}
		final LivingGear.Items items = shop.items();
		for (Map.Entry<Integer, Long> held : new TreeMap<>(bot.getItems().held()).entrySet())
		{
			final Enchanting.Scroll scroll = Enchanting.scroll(held.getKey());
			long left = (scroll == null) ? 0L : held.getValue();
			while (left > 0L)
			{
				final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
				final LivingGear.Slot slot = enchantTarget(bot, gear, scroll, items, context);
				if ((slot == null) || !bot.getItems().remove(scroll.itemId(), 1L))
				{
					break;
				}
				left--;
				final LivingGear.Piece piece = items.piece(gear.get(slot));
				final int level = bot.getEnchant(piece.itemId());
				if (context.random().nextDouble() < Enchanting.chance(level, piece.fullBody()))
				{
					bot.setEnchant(piece.itemId(), level + 1);
					events.add(new DecisionLog.Event(null, "Enchanted its " + piece.name() + " to +" + (level + 1)));
				}
				else if (scroll.blessed())
				{
					bot.setEnchant(piece.itemId(), 0);
					events.add(new DecisionLog.Event(null, "Its " + piece.name() + " failed at +" + (level + 1) + " with a blessed scroll and went back to +0"));
				}
				else
				{
					gear.remove(slot);
					setGear(bot, gear, shop);
					bot.setEnchant(piece.itemId(), 0); // the enchant record goes with it, also when a second (+0) copy is still worn
					final Crystallizer.Items crystals = (context.storage() == null) ? null : context.storage().crystalItems();
					final Crystallizer.Yield yield = (crystals == null) ? null : crystals.failedEnchant(piece.itemId(), level);
					if ((yield != null) && (yield.crystals() > 0L))
					{
						bot.getItems().takeIn(yield.crystalItem(), yield.crystals());
						EconomyLedger.get().move(EconomyLedger.Move.CRYSTALLIZED, (bot.getTown() == null) ? "" : bot.getTown(), piece.itemId(), 1L, 0L);
						EconomyLedger.get().move(EconomyLedger.Move.CRYSTALS_MADE, (bot.getTown() == null) ? "" : bot.getTown(), yield.crystalItem(), yield.crystals(), 0L);
					}
					events.add(new DecisionLog.Event("enchant-broke", "Its " + piece.name() + " broke trying for +" + (level + 1) + ((yield == null) ? "" : (" and left " + DecisionLog.num(yield.crystals()) + " crystals"))));
				}
			}
		}
	}

	/**
	 * A bot buys from the town trader's stock (what players and bots sold it) the normal scrolls that take a piece it wears to the safe level, where a
	 * scroll cannot fail. A scroll's price is high for what one level adds, so gear comes first: it buys them only with nothing else to save for (no
	 * gear wish, no money held back for its next grade, worked out after this visit's shopping), only out of what it may spend on gear, and only all the
	 * scrolls its pieces of that scroll take to their safe level at once (a piece is never bought up to +1 or +2 alone). Past the safe level it reads only
	 * the scrolls it finds.
	 */
	public static void buyScrolls(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final GearShop shop = context.gear();
		final Storage storage = context.storage();
		if (!_enchanting || (bot.getId() < 0) || (shop == null) || (storage == null) || (bot.getGear() == null)) // never for a real player's character on autopilot
		{
			return;
		}
		gearErrand(bot, town, context); // what it saves for after this visit's shopping (its wish and the money held for its next grade), worked out now
		if ((bot.getSaving() != null) || (bot.getGradeReserve() > 0L))
		{
			return;
		}
		// Per scroll, what its gear takes to the safe level: a scroll goes on the least enchanted piece of its grade (enchantTarget), so the pieces that share
		// a scroll are bought for together.
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		final Map<Integer, Long> wanted = new TreeMap<>();
		final Map<Integer, String> forWhat = new HashMap<>();
		for (Map.Entry<LivingGear.Slot, Integer> entry : gear.entrySet())
		{
			final LivingGear.Piece piece = shop.items().piece(entry.getValue());
			if ((piece == null) || (piece.grade() < 1) || piece.shadow() || (entry.getKey() == LivingGear.Slot.SHIELD) || LivingGear.secondCopy(gear, entry.getKey()))
			{
				continue; // as enchantTarget: no shield, one copy of a pair
			}
			final int missing = Enchanting.safe(piece.fullBody()) - bot.getEnchant(piece.itemId());
			final int scroll = Enchanting.normalScroll(piece.grade(), entry.getKey() == LivingGear.Slot.WEAPON);
			if ((missing > 0) && (scroll > 0))
			{
				wanted.merge(scroll, (long) missing, Long::sum);
				forWhat.merge(scroll, piece.name(), (a, b) -> a + ", " + b);
			}
		}
		for (Map.Entry<Integer, Long> want : wanted.entrySet())
		{
			final int scroll = want.getKey();
			final long buy = want.getValue() - bot.getItems().held().getOrDefault(scroll, 0L);
			final long price = storage.traderSellPrice(scroll);
			if ((buy <= 0L) || (price <= 0L) || (storage.stocked(town.name(), scroll) < buy) || ((buy * price) > upgradeBudget(bot, bot.getAdena(), context)))
			{
				continue; // all of them at once, or none: a level or two alone is not worth its price
			}
			final long spentBefore = bot.getAdena();
			long bought = 0L;
			while ((bought < buy) && (storage.buyFromTrader(bot, town.name(), List.of(scroll), price) != 0))
			{
				bought++;
			}
			if (bought > 0L)
			{
				events.add(new DecisionLog.Event(null, "Bought " + bought + ((bought < buy) ? (" of the " + buy + " (the trader ran short)") : "") + " enchant scroll(s) (item " + scroll + ") from the trader in " + town.name() + " to take its " + forWhat.get(scroll) + " to the safe level, for " + DecisionLog.num(spentBefore - bot.getAdena()) + " adena"));
			}
		}
	}

	/**
	 * @return whether a gambler has a weapon to fall back on if its weapon breaks: the same weapon on sale in this town now within what its gear
	 *         shopping may spend (not while saving for a quest stop, nor out of its reserve or the money held for its next grade)
	 */
	static boolean gambleBackup(ColdBot bot, LivingGear.Piece weapon, Context context)
	{
		final GearShop shop = context.gear();
		final Town town = (bot.getTown() == null) ? null : context.catalog().town(bot.getTown());
		if ((town == null) || (questCost(bot, context) > 0L))
		{
			return false;
		}
		final long budget = upgradeBudget(bot, bot.getAdena(), context) - bot.getGradeReserve(); // what its gear shopping may spend (shopGear)
		for (LivingGear.Offer offer : withUsed(bot, offersIn(shop, town, bot.getId()), town, context, shop))
		{
			if ((offer.piece().itemId() == weapon.itemId()) && (offer.price() > 0L) && (offer.price() <= budget))
			{
				return true;
			}
		}
		return false;
	}

	/** @return the worn slot a scroll goes on, or null when no piece wants it */
	static LivingGear.Slot enchantTarget(ColdBot bot, Map<LivingGear.Slot, Integer> gear, Enchanting.Scroll scroll, LivingGear.Items items, Context context)
	{
		LivingGear.Slot best = null;
		int bestLevel = Integer.MAX_VALUE;
		for (Map.Entry<LivingGear.Slot, Integer> entry : gear.entrySet())
		{
			final LivingGear.Piece piece = items.piece(entry.getValue());
			final boolean onWeapon = entry.getKey() == LivingGear.Slot.WEAPON;
			if ((piece == null) || (piece.grade() != scroll.grade()) || (onWeapon != scroll.weapon()) || piece.shadow() || (entry.getKey() == LivingGear.Slot.SHIELD) || LivingGear.secondCopy(gear, entry.getKey()))
			{
				continue; // a bot does not enchant its shield (kept from when FuncEnchant had no shield case; it now adds shield defence, so a shield enchanted hot still counts: Enchanting.boost); of two of one ring only the copy that carries the enchant
			}
			final int level = bot.getEnchant(piece.itemId());
			final boolean gambler = onWeapon && !scroll.blessed() && Enchanting.gambler(bot.getId());
			final int target = Enchanting.target(scroll, onWeapon, piece.fullBody(), gambler, gambler && gambleBackup(bot, piece, context));
			if ((level < target) && (level < bestLevel))
			{
				best = entry.getKey();
				bestLevel = level;
			}
		}
		return best;
	}

	static void finishErrands(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final ZoneCatalog catalog = context.catalog();
		final Town town = catalog.town(bot.getTown());
		if (town == null)
		{
			bot.setLeg(null);
			bot.setActivity(HUNTING);
			return;
		}

		final boolean justBack = bot.takeRaceBack();
		// Whatever brought it to town (a hunting trip, a death, a raid whose experience made levels), it looks at its class
		// change again before anything else: the quest may have fallen due while it was away from hunting.
		progressClassQuest(bot, now, context, events);
		progressPetQuest(bot, context, events);
		progressSideQuest(bot, now, context, events, true);
		if (VILLAGE_MASTER.equals(bot.getActivity()))
		{
			return; // a live bot walks to the village master for its class switch first; the errands go on there (advance)
		}

		// Its shadow weapon's wear first: a weapon that ran out is weighed by the coupon trip and the stop-gap below, in this visit (FPC-561).
		ColdLifeShopping.wearShadowWeapon(bot, now, context, events);
		ColdLifeShopping.shedAboveGrade(bot, context, events); // a level lost to a death took its Expertise: nothing above its grade stays on (FPC-727)

		// Quests given here: hand in what is ready and take new ones, before the shopping (a reward may be potions or shots).
		townQuests(bot, town, context, events);
		couponWeapons(bot, town, context, events);
		lookAtMerchantOfMammon(bot, context, events);

		// Sell the loot gathered while hunting, then shop at the grocer with the proceeds. Shots of its kind in the bag are its supply, not loot (FPC-570).
		ColdLifeShopping.loadHeldShots(bot, context, events);
		sellItems(bot, town, context, events);
		sellOldShots(bot, town, context, events);
		ColdLifeShopping.loadHeldShots(bot, context, events);
		sellOldArrows(bot, town, context, events);

		// Its class change comes before any shopping, and what it buys cannot eat the money for the way to the class master:
		// the fees of the whole route stay in the purse and only the rest buys supplies, potions on the way.
		// A paid quest stop (a pet quest's weapon for Waters, Maria's materials) is saved for out of the gear money, not out of its supplies: a
		// 409,000 hold left a bot with 100,000 buying no Scroll of Escape, potion or shot until it had it all (FPC-511).
		final long hold = classTripHold(bot, town, context);
		final long weaponHold = weaponHold(bot, town, context); // an unarmed bot's weapon money is not spent on shots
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

		// A crafter with no weapon (its shadow weapon just wore out) buys its stop-gap weapon first: its craft trip below spends the visit's
		// adena on materials and returns before the gear shopping, so Sateya left town unarmed after crafting 6,100 shots (FPC-574).
		if (gearOf(bot).get(LivingGear.Slot.WEAPON) == null)
		{
			shopGear(bot, town, context, events, now, true);
		}
		// A Merchant puts its adena into shots for the hunters' unmet demand before it spends any on its own gear.
		if (craftTrip(bot, town, now, context, events))
		{
			bot.setShoppedAt(now);
			return;
		}

		// Shadow Item Exchange Coupons of its grade and no exchange here: it goes to a town that swaps them (FPC-529), before it spends
		// its gear money here on armor or a stop-gap weapon it would replace minutes later (FPC-549).
		if (ColdLifeShopping.swapCouponsElsewhere(bot, town, now, context, events))
		{
			return;
		}

		// Its soul crystal goes into its weapon when it is ready; while it saves for the blacksmith (a fee within reach) it buys no gear from the shops.
		final boolean savingForAbility = specialAbility(bot, town, context, events);
		// Gear, piece by piece, with what is left after supplies (while it saves for a paid quest stop, only a weapon for an unarmed bot).
		final boolean saving = questCost(bot, context) > 0L;
		final boolean buysGear = !saving && !savingForAbility; // (its scrolls and its second shopping wait for the gear money the quest's stop or the blacksmith's fee leaves)
		if (!savingForAbility)
		{
			shopGear(bot, town, context, events, now, saving);
			if (!saving) // the quest's adena and its stop-gap weapon come first: no dyes, and no augment on a weapon it means to replace
			{
				shopHennas(bot, town, context, events); // with what the gear left
				augmentWeapon(bot, town, context, events);
			}
		}
		// Then it reads the enchant scrolls it found or buys on the gear it wears now (not on a piece it was about to replace); a piece that breaks is bought again.
		final String worn = bot.getGear();
		if (buysGear && !saving) // never with the adena held for a paid quest stop
		{
			buyScrolls(bot, town, context, events);
		}
		enchantGear(bot, context, events);
		if (!java.util.Objects.equals(worn, bot.getGear()))
		{
			wearSaved(bot, context, events); // a broken weapon: a better piece in its bag goes on first
			final boolean stillSaving = questCost(bot, context) > 0L;
			shopGear(bot, town, context, events, now, stillSaving); // (even while it saves for the blacksmith: it does not hunt without the piece; while it saves for a quest stop, a weapon for an unarmed bot)
		}
		sellOldShots(bot, town, context, events); // a weapon bought just now may have made its shots useless
		ColdLifeShopping.loadHeldShots(bot, context, events); // and shots it holds of the new kind its supply
		sellOldArrows(bot, town, context, events); // and a new bow its arrows
		// Arrows for the bow it wears now, also its first bow: with none to sell before, the grocer run above still saw it
		// without a bow and bought none, so it left town unable to shoot (FPC-385).
		buyArrows(bot, town, context, events, 0L);
		bot.setShoppedAt(now);
		// A bot with a gambling streak buys a lottery ticket now and then, and claims a drawn one, with what is spare after its shopping.
		// Not on the visit that follows a ride back from the track: that one is the same visit run again.
		if (!justBack)
		{
			BotLottery.visit(bot, town.name(), gamblingSpare(bot, context), now, context.random(), events);
			// The same gamblers ride to the Monster Race Track now and then to bet or to claim a finished race's ticket.
			if (raceTrip(bot, town, now, context, events))
			{
				return;
			}
		}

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
		if ((travel.afkChancePercent() > 0) && !bearsCursed(bot) && !onClassQuest(bot) && (context.random().nextInt(100) < travel.afkChancePercent()))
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

	/** See {@link ColdLifeQuests#classTripHold}. */
	private static long classTripHold(ColdBot bot, Town town, Context context)
	{
		return ColdLifeQuests.classTripHold(bot, town, context);
	}

	/** See {@link ColdLifeShopping#shopAtGrocer}. */
	private static void shopAtGrocer(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events, long hold)
	{
		ColdLifeShopping.shopAtGrocer(bot, town, context, events, hold);
	}

	/** See {@link ColdLifeWorldActivities#manorPlan}. */
	static ManorPlanner.Plan manorPlan(ColdBot bot, boolean buying)
	{
		return ColdLifeWorldActivities.manorPlan(bot, buying);
	}

	/** See {@link ColdLifeWorldActivities#unsownRate}. */
	public static double unsownRate(ColdBot bot)
	{
		return ColdLifeWorldActivities.unsownRate(bot);
	}

	/** See {@link ColdLifeWorldActivities#manorTimeShare}. */
	public static double manorTimeShare(ColdBot bot, double killsPerMinute, double minutes)
	{
		return ColdLifeWorldActivities.manorTimeShare(bot, killsPerMinute, minutes);
	}

	/** See {@link ColdLifeWorldActivities#sowAndHarvest}. */
	public static void sowAndHarvest(ColdBot bot, double kills, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.sowAndHarvest(bot, kills, context, events);
	}

	/** @return the count rounded down or up by chance, so the expected value is kept */
	static long roundBy(double value, Random random)
	{
		final long whole = (long) Math.floor(Math.max(0.0, value));
		return whole + ((random.nextDouble() < (value - whole)) ? 1L : 0L);
	}

	/** See {@link ColdLifeWorldActivities#shopAtManor}. */
	static void shopAtManor(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events, long hold)
	{
		ColdLifeWorldActivities.shopAtManor(bot, town, context, events, hold);
	}

	/** See {@link ColdLifeWorldActivities#sellCrops}. */
	static void sellCrops(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.sellCrops(bot, town, context, events);
	}

	/** See {@link ColdLifeShopping#sellOldShots}. */
	private static void sellOldShots(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeShopping.sellOldShots(bot, town, context, events);
	}

	/** See {@link ColdLifeShopping#arrowFor}. */
	static int arrowFor(ColdBot bot, Context context)
	{
		return ColdLifeShopping.arrowFor(bot, context);
	}

	/** See {@link ColdLifeShopping#arrowRate}. */
	public static double arrowRate(ColdBot bot, int requiredArrow, double rate, long huntedMs, double attacksPerKill)
	{
		return ColdLifeShopping.arrowRate(bot, requiredArrow, rate, huntedMs, attacksPerKill);
	}

	/** See {@link ColdLifeShopping#arrowFor}. */
	static int arrowFor(ColdBot bot, GearShop shop, int tierStep)
	{
		return ColdLifeShopping.arrowFor(bot, shop, tierStep);
	}

	/** See {@link ColdLifeShopping#sellOldArrows}. */
	private static boolean sellOldArrows(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeShopping.sellOldArrows(bot, town, context, events);
	}

	/** See {@link ColdLifeShopping#buyArrows}. */
	private static void buyArrows(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events, long hold)
	{
		ColdLifeShopping.buyArrows(bot, town, context, events, hold);
	}

	/** See {@link ColdLifeShopping#useArrows}. */
	public static void useArrows(ColdBot bot, double kills, double attacksPerKill)
	{
		ColdLifeShopping.useArrows(bot, kills, attacksPerKill);
	}

	/** See {@link ColdLifeShopping#arrowErrand}. */
	static String[] arrowErrand(ColdBot bot, Context context)
	{
		return ColdLifeShopping.arrowErrand(bot, context);
	}

	/** See {@link ColdLifeShopping#gradedShots}. */
	static boolean gradedShots(ColdBot bot, Context context)
	{
		return ColdLifeShopping.gradedShots(bot, context);
	}

	static volatile java.util.function.LongPredicate _hero = id -> false;

	/** @param hero whether a character (by id) is a hero now; the Monument of Heroes' weapons stay only on one (the stock Hero list, set by the manager) */
	public static void setHero(java.util.function.LongPredicate hero)
	{
		_hero = (hero == null) ? (id -> false) : hero;
	}

	/** See {@link ColdLifeShopping#shedAboveGrade}. */
	public static boolean shedAboveGrade(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeShopping.shedAboveGrade(bot, context, events);
	}

	/** See {@link ColdLifeShopping#dropUnwearable}. */
	public static boolean dropUnwearable(ColdBot bot, GearShop shop, List<DecisionLog.Event> events)
	{
		return ColdLifeShopping.dropUnwearable(bot, shop, events);
	}

	static volatile boolean _testShotsAtCost; // TestShotsAtCost: every bot buys its shots in town at their price (testing)

	/** @param on TestShotsAtCost: for testing, every bot buys whatever shots it fires in town at their price, as before the shot supply rules */
	public static void setTestShotsAtCost(boolean on)
	{
		_testShotsAtCost = on;
	}

	/** See {@link ColdLifeShopping#plannedPrices}. */
	static SupplyPlanner.Prices plannedPrices(ColdBot bot, Context context)
	{
		return ColdLifeShopping.plannedPrices(bot, context);
	}

	/** See {@link ColdLifeShopping#shopForShots}. */
	private static boolean shopForShots(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeShopping.shopForShots(bot, town, now, context, events);
	}

	/** Whether an idle crafter may be a live character on its break (module.ini CraftersStayHot); false keeps every crafter cold off the hunt, as before. */
	static volatile boolean _craftersHot = true;

	/** @param on module.ini CraftersStayHot */
	public static void setCraftersHot(boolean on)
	{
		_craftersHot = on;
	}

	/** See {@link ColdLifeCrafting#staysCold}. */
	public static boolean staysCold(ColdBot bot, Context context)
	{
		return ColdLifeCrafting.staysCold(bot, context);
	}

	/** When a crafter's errand answer was last worked out (bot id to {valid until, 1 when an errand waits}), so the scan does not plan for every idle crafter every pass. */
	static final java.util.concurrent.ConcurrentHashMap<Long, long[]> _errandSeen = new java.util.concurrent.ConcurrentHashMap<>();

	/** See {@link ColdLifeCrafting#craftErrand}. */
	static String[] craftErrand(ColdBot bot, Town town, Context context, long now)
	{
		return ColdLifeCrafting.craftErrand(bot, town, context, now);
	}

	/** See {@link ColdLifeCrafting#isCrafter}. */
	public static boolean isCrafter(int classId)
	{
		return ColdLifeCrafting.isCrafter(classId);
	}

	/** See {@link ColdLifeCrafting#craftTrip}. */
	private static boolean craftTrip(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeCrafting.craftTrip(bot, town, now, context, events);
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
	record GearOffer(GearCrafting.Recipe recipe, GearCrafting.Quote quote, long advance)
	{
	}

	/** See {@link ColdLifeCrafting#beginGearCraft}. */
	private static void beginGearCraft(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeCrafting.beginGearCraft(bot, now, context, events);
	}

	/** See {@link ColdLifeCrafting#finishGearCraft}. */
	private static void finishGearCraft(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeCrafting.finishGearCraft(bot, now, context, events);
	}

	/** See {@link ColdLifeCrafting#carryNoun}. */
	static String carryNoun(ColdBot bot)
	{
		return ColdLifeCrafting.carryNoun(bot);
	}

	/** See {@link ColdLifeTravel#hop}. */
	static boolean hop(ColdBot bot, Town from, String to, String why, long now, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeTravel.hop(bot, from, to, why, now, context, events);
	}

	/** See {@link ColdLifeCrafting#finishCrafting}. */
	private static void finishCrafting(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeCrafting.finishCrafting(bot, now, context, events);
	}

	/** See {@link ColdLifeTravel#arriveFromIsle}. */
	private static void arriveFromIsle(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeTravel.arriveFromIsle(bot, now, context, events);
	}

	/** See {@link ColdLifeCrafting#listCarry}. */
	static void listCarry(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeCrafting.listCarry(bot, context, events);
	}

	/** See {@link ColdLifeQuests#progressClassQuest}. */
	static void progressClassQuest(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.progressClassQuest(bot, now, context, events);
	}

	/** See {@link ColdLifeQuests#townQuests}. */
	static void townQuests(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.townQuests(bot, town, context, events);
	}

	/** See {@link ColdLifeQuests#couponWeapons}. */
	public static void couponWeapons(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.couponWeapons(bot, town, context, events);
	}

	/**
	 * A quest reward's items sorted the way the bot uses them.
	 * @param used what went straight into its supplies, as text (potions, Scrolls of Escape, shots, arrows)
	 * @param pieces gear pieces, one entry a piece (at most ten of a kind), worn when better (takeReward)
	 * @param bag the rest, picked up into its bag
	 */
	record RewardItems(List<String> used, List<Integer> pieces, Map<Integer, Long> bag)
	{
	}

	/** See {@link ColdLifeQuests#takeReward}. */
	private static void takeReward(ColdBot bot, RewardItems sorted, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.takeReward(bot, sorted, context, events);
	}

	static Map<Integer, Long> merge(Map<Integer, Long> bag, List<Integer> pieces)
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

	/** See {@link ColdLifeQuests#questHuntable}. */
	static boolean questHuntable(ColdBot bot, QuestBook.Quest quest, Context context)
	{
		return ColdLifeQuests.questHuntable(bot, quest, context);
	}

	/** See {@link ColdLifeQuests#huntQuests}. */
	public static void huntQuests(ColdBot bot, double kills, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.huntQuests(bot, kills, context, events);
	}

	/** See {@link ColdLifeQuests#bookMonsters}. */
	public static Set<Integer> bookMonsters(QuestBook book)
	{
		return ColdLifeQuests.bookMonsters(book);
	}

	/** See {@link ColdLifeQuests#killQuests}. */
	public static void killQuests(ColdBot bot, int npcId, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.killQuests(bot, npcId, context, events);
	}

	/** See {@link ColdLifeQuests#questKills}. */
	static Map<Integer, Double> questKills(Zone zone, double kills, QuestBook book)
	{
		return ColdLifeQuests.questKills(zone, kills, book);
	}

	/** See {@link ColdLifeQuests#questZone}. */
	static boolean questZone(ColdBot bot, Zone zone, Context context)
	{
		return ColdLifeQuests.questZone(bot, zone, context);
	}

	/** See {@link ColdLifeQuests#skillTripDue}. */
	public static boolean skillTripDue(ColdBot bot, SkillPlanner.Lesson lesson)
	{
		return ColdLifeQuests.skillTripDue(bot, lesson);
	}

	/** See {@link ColdLifeQuests#classErrand}. */
	static String[] classErrand(ColdBot bot, Town town, Context context)
	{
		return ColdLifeQuests.classErrand(bot, town, context);
	}

	/** See {@link ColdLifeQuests#skillErrand}. */
	static String[] skillErrand(ColdBot bot, Town town, Context context)
	{
		return ColdLifeQuests.skillErrand(bot, town, context);
	}

	/** See {@link ColdLifeQuests#previewLesson}. */
	static SkillPlanner.Lesson previewLesson(ColdBot bot, long budget, Context context)
	{
		return ColdLifeQuests.previewLesson(bot, budget, context);
	}

	/** See {@link ColdLifeQuests#trackSkills}. */
	private static void trackSkills(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.trackSkills(bot, context, events);
	}

	/** See {@link ColdLifeQuests#learnInPlace}. */
	private static void learnInPlace(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.learnInPlace(bot, context, events);
	}

	/** @param on module.ini HotQuestSpawns: live bots play the quest hunts whose monsters a quest script spawns, instead of going cold for them */
	public static void setHotQuestSpawns(boolean on)
	{
		ColdLifeQuests.hotQuestSpawns = on;
	}

	/** @param window module.ini SkillWindowLearning: bots learn their skills where they stand instead of at a trainer */
	public static void setSkillWindow(boolean window)
	{
		ColdLifeQuests.skillWindow = window;
	}

	/** See {@link ColdLifeQuests#learnSkills}. */
	private static void learnSkills(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.learnSkills(bot, town, context, events);
	}

	/** See {@link ColdLifeQuests#visitClassMaster}. */
	private static boolean visitClassMaster(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeQuests.visitClassMaster(bot, town, now, context, events);
	}

	/** See {@link ColdLifeQuests#visitTrainer}. */
	static boolean visitTrainer(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeQuests.visitTrainer(bot, town, now, context, events);
	}

	/** See {@link ColdLifeTravel#gatekeeperHop}. */
	static boolean gatekeeperHop(ColdBot bot, Town town, ZoneCatalog.Route route, String what, long now, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeTravel.gatekeeperHop(bot, town, route, what, now, context, events);
	}

	// ----------------------------------------------------------------------------- the class quest runner (ColdQuest, item 17B)

	/** See {@link ColdLifeQuests#questState}. */
	static ColdQuest.State questState(ColdBot bot, Context context)
	{
		return ColdLifeQuests.questState(bot, context);
	}

	/** See {@link ColdLifeQuests#questState}. */
	public static ColdQuest.State questState(ColdBot bot, ColdQuest.Data quests)
	{
		return ColdLifeQuests.questState(bot, quests);
	}

	/** See {@link ColdLifeQuests#petInProgress}. */
	static boolean petInProgress(ColdBot bot)
	{
		return ColdLifeQuests.petInProgress(bot);
	}

	/** The noblesse path's quests: Fate's Whisper and Mimir's Elixir open subclasses, the four Possessor quests make a noble. */
	public static final int Q_FATE = 234;
	public static final int Q_MIMIR = 235;
	/** Q373 Supplier of Reagents as two path quests: the Pure Silver Q235 needs, and the Lunargent and Hellfire Oil Q241 needs. */
	public static final int Q_PURE_SILVER = 37301;
	public static final int Q_REAGENTS = 37302;
	public static final int Q_NOBLESSE = 247;
	/** The Possessor quests and the subclass level each starts at. */
	static final int[][] POSSESSOR =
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
	static final int PURE_SILVER = 6320;
	static final int LUNARGENT = 6029;
	static final int HELLFIRE_OIL = 6033;

	static volatile boolean _noblessePath = true;
	static volatile boolean _subclassWithoutQuests;
	static volatile boolean _subclassesAllowed = true;
	static volatile java.util.function.IntPredicate _siegeSoon = clanId -> false;

	/** @param soon clan id to whether its castle siege (attacking or defending) is on or starts soon: its members on a subclass play their main class for it */
	public static void setSiegeSoon(java.util.function.IntPredicate soon)
	{
		_siegeSoon = (soon == null) ? (clanId -> false) : soon;
	}

	static volatile java.util.function.LongPredicate _classLocked = id -> false;
	/** Bots on their subclass with a damaged main class record, logged once (staysCold). */
	static final Set<Long> DAMAGED_CLASS_LOGGED = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/** @param locked the bots whose class the noblesse path never changes (HotColdHandoff: a real player's character the autopilot drives) */
	public static void setClassLocked(java.util.function.LongPredicate locked)
	{
		_classLocked = locked;
	}

	/** See {@link ColdLifeQuests#subGearCost}. */
	static long subGearCost(ColdBot bot, int subClass, int level, String gear, Context context)
	{
		return ColdLifeQuests.subGearCost(bot, subClass, level, gear, context);
	}

	/** See {@link ColdLifeQuests#mayRaidOnMain}. */
	public static boolean mayRaidOnMain(ColdBot bot, Context context)
	{
		return ColdLifeQuests.mayRaidOnMain(bot, context);
	}

	/** See {@link ColdLifeQuests#onMainForRaid}. */
	public static void onMainForRaid(ColdBot bot, long now, Context context)
	{
		ColdLifeQuests.onMainForRaid(bot, now, context);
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

	/** See {@link ColdLifeQuests#noblessePath}. */
	public static boolean noblessePath(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeQuests.noblessePath(bot, now, context, events);
	}

	/** See {@link ColdLifeQuests#noblessePath}. */
	public static boolean noblessePath(ColdBot bot, long now, Context context, List<DecisionLog.Event> events, boolean inTown)
	{
		return ColdLifeQuests.noblessePath(bot, now, context, events, inTown);
	}

	static final int STAR_OF_DESTINY = 5011;

	/** See {@link ColdLifeQuests#pathItems}. */
	static Map<Integer, Long> pathItems(ColdBot bot)
	{
		return ColdLifeQuests.pathItems(bot);
	}

	/** See {@link ColdLifeQuests#held}. */
	static boolean held(ColdBot bot, int itemId, long count)
	{
		return ColdLifeQuests.held(bot, itemId, count);
	}

	/** A side gate the cold step cannot read itself (a clan's level, its leader): the manager answers it from the game. */
	@FunctionalInterface
	public interface QuestGates
	{
		boolean meets(ColdBot bot, String gate);
	}

	static volatile QuestGates _questGates = (bot, gate) -> false;

	/** Q234 Fate's Whisper: its last stop takes one B-grade weapon of this list (the script's WEAPONS, its first choice first). */
	public static final List<Integer> FATE_WEAPONS = List.of(79, 97, 171, 175, 210, 234, 268, 287, 2626, 7883, 7889, 7893, 7901);
	/** What Q234's weapon costs with Q234WeaponSink on: the Sword of Damascus's reference price, paid at the stop (no weapon is made). */
	static final long FATE_WEAPON_PRICE = 13_100_000L;
	static volatile boolean _fateWeaponSink;
	/** The grade of Q234's weapons (B). */
	static final int FATE_WEAPON_GRADE = 3;

	/** @param sink Q234WeaponSink: true pays the weapon's price at Q234's last stop instead of handing over a weapon the bot owns */
	public static void setFateWeaponSink(boolean sink)
	{
		_fateWeaponSink = sink;
	}

	/** See {@link ColdLifeQuests#fateWeaponStep}. */
	static boolean fateWeaponStep(ColdQuest.State state, ColdQuest.Task step)
	{
		return ColdLifeQuests.fateWeaponStep(state, step);
	}

	/** See {@link ColdLifeQuests#heldFateWeapon}. */
	public static int heldFateWeapon(ColdBot bot)
	{
		return ColdLifeQuests.heldFateWeapon(bot);
	}

	/** See {@link ColdLifeQuests#needsFateWeapon}. */
	static boolean needsFateWeapon(ColdBot bot, Context context)
	{
		return ColdLifeQuests.needsFateWeapon(bot, context);
	}

	/** The clan reputation a clan quest's end gives (the script's range): Q508 for Palibati Queen Themis, Q509 for Daimon the White-Eyed, Q510 for 10 claws at 50 each. */
	static final Map<Integer, int[]> QUEST_REPUTATION = Map.of(508, new int[] { 65, 100 }, 509, new int[] { 180, 215 }, 510, new int[] { 500, 500 });
	static volatile java.util.function.ObjIntConsumer<ColdBot> _clanReputation = (bot, points) -> {};

	/** See {@link ColdLifeQuests#questReputation}. */
	public static int questReputation(int quest, Random random)
	{
		return ColdLifeQuests.questReputation(quest, random);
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

	/** See {@link ColdLifeQuests#questGate}. */
	public static boolean questGate(ColdBot bot, String gate)
	{
		return ColdLifeQuests.questGate(bot, gate);
	}

	/** The chance a free bot takes a side quest at a town visit (module.ini SideQuestChance, a percent). */
	static volatile double _sideQuestChance = 0.10;

	/** @param percent the chance in 100 that a bot with no quest takes a side quest when it comes to town */
	public static void setSideQuestChance(double percent)
	{
		_sideQuestChance = Math.max(0, Math.min(100, percent)) / 100.0;
	}

	/** How long a bot hunts on one walked quest step that does not move before it stops walking that quest (FPC-434); 0 never. */
	static volatile long _questStallMs = 3L * 60 * 60 * 1000;

	/** @param minutes hunting minutes on a step that does not move before the quest finishes on the timer instead (0: never) */
	public static void setQuestStallMinutes(long minutes)
	{
		_questStallMs = Math.max(0L, minutes) * 60_000L;
	}

	/** See {@link ColdLifeQuests#progressSideQuest}. */
	static void progressSideQuest(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.progressSideQuest(bot, now, context, events);
	}

	/** See {@link ColdLifeQuests#setNewbieRewards}. */
	public static void setNewbieRewards(QuestBook book, Set<Integer> walked)
	{
		ColdLifeQuests.setNewbieRewards(book, walked);
	}

	/** See {@link ColdLifeQuests#progressSideQuest}. */
	public static void progressSideQuest(ColdBot bot, long now, Context context, List<DecisionLog.Event> events, boolean inTown)
	{
		ColdLifeQuests.progressSideQuest(bot, now, context, events, inTown);
	}

	/** Q634 In Search of Fragments of Dimension: the side quest whose fragments pay the Dimensional Rift entry (DimensionalRifts.FRAGMENT). */
	public static final int FRAGMENT_QUEST = 634;
	/** How long a bot that gave up Q634 (stalled) is not drawn to it again: it would burn the stall time (3 h) on every cycle. */
	public static final long FRAGMENT_REST_MS = 6L * 60 * 60 * 1000;
	/** The share of clan members, and of the others, that go for rift fragments (a stable pick per bot). */
	public static final double RIFT_SHARE_CLAN = 0.30;
	public static final double RIFT_SHARE_ALONE = 0.10;
	private static volatile DimensionalRifts.Rules _riftRules; // null: no rift runs, so no bot wants fragments

	/** @param rules the server's rift settings, as the raid director runs them (null: bots collect no fragments) */
	public static void setRiftRules(DimensionalRifts.Rules rules)
	{
		_riftRules = rules;
	}

	/**
	 * Whether a bot is one of those who go for rift fragments: a stable pick per bot (its id mixed into a number from 0 to 1, bits apart from the quester
	 * trait), {@link #RIFT_SHARE_CLAN} of clan members and {@link #RIFT_SHARE_ALONE} of the rest.
	 * shortcut: bots have no party-minded trait, so the pick stands in for it; upgrade by reading one once it exists.
	 */
	public static boolean riftMinded(ColdBot bot)
	{
		final double u = (((bot.getId() + 1) * 0x9E3779B97F4A7C15L) >>> 11) * 0x1.0p-53;
		return u < ((bot.getClanId() != 0L) ? RIFT_SHARE_CLAN : RIFT_SHARE_ALONE);
	}

	/** @return whether the bot should take Q634 now: it is rift minded, in a rift level band and holds fewer fragments than DimensionalRifts.KEEP_RUNS runs of its area cost */
	public static boolean wantsFragments(ColdBot bot, long now)
	{
		final DimensionalRifts.Rules rules = _riftRules;
		return (rules != null) && DimensionalRifts.runs() && (now >= bot.getFragmentRestUntil()) && riftMinded(bot) && DimensionalRifts.wantsFragments(rules, bot.getLevel(), bot.getItems().held(DimensionalRifts.FRAGMENT));
	}

	/** The lowest and highest quester trait (questerTrait): how much less (or more) than hunting a side quest may pay a bot an hour and still be taken. */
	public static final double QUESTER_MIN = 0.5;
	public static final double QUESTER_MAX = 2.0;

	/** See {@link ColdLifeQuests#questerTrait}. */
	public static double questerTrait(long botId)
	{
		return ColdLifeQuests.questerTrait(botId);
	}

	/** See {@link ColdLifeQuests#sideWorthRatio}. */
	public static double sideWorthRatio(ColdBot bot, int quest, Context context)
	{
		return ColdLifeQuests.sideWorthRatio(bot, quest, context);
	}

	/** See {@link ColdLifeQuests#huntKills}. */
	public static double huntKills(ColdQuest.Task task)
	{
		return ColdLifeQuests.huntKills(task);
	}

	static final Map<ColdQuest.Task, Double> HUNT_KILLS = new java.util.concurrent.ConcurrentHashMap<>();

	/** See {@link ColdLifeQuests#playHuntKills}. */
	static double playHuntKills(ColdQuest.Task task)
	{
		return ColdLifeQuests.playHuntKills(task);
	}

	/** The most kills huntKills plays out. */
	static final int HUNT_KILLS_MAX = 200_000;

	/** See {@link ColdLifeQuests#adenaPerExp}. */
	public static double adenaPerExp(ColdBot bot, Context context)
	{
		return ColdLifeQuests.adenaPerExp(bot, context);
	}

	/** See {@link ColdLifeQuests#saleWorth}. */
	static long saleWorth(int itemId, Context context)
	{
		return ColdLifeQuests.saleWorth(itemId, context);
	}

	/** See {@link ColdLifeQuests#rewardWorth}. */
	static java.util.function.ToDoubleFunction<ColdQuest.Reward> rewardWorth(ColdBot bot, Context context)
	{
		return ColdLifeQuests.rewardWorth(bot, context);
	}

	/**
	 * The raid bosses the raid director sends parties against, published as one record (a reader never sees one field new and another old).
	 * @param levels boss id to level; empty while the director has not read its bosses yet (a raid stop then waits)
	 * @param giveUpMs boss id to how long a bot waits at a raid stop for it before it drops the quest (RaidDirector.giveUpMs)
	 * @param above how many levels over a boss a bot may still join its party (RaidLevelsAbove)
	 * @param on false while raids are off (RaidParties False, or no zone model): a raid stop is dropped
	 */
	/**
	 * @param rideAlong the quest bosses (RaidDirector Kind.QUEST) a quest holder too far above to fight still goes to with a party, without fighting (FPC-877)
	 */
	public record RaidBosses(Map<Integer, Integer> levels, Map<Integer, Long> giveUpMs, int above, boolean on, Set<Integer> rideAlong)
	{
		public RaidBosses(Map<Integer, Integer> levels, Map<Integer, Long> giveUpMs, int above, boolean on)
		{
			this(levels, giveUpMs, above, on, Set.of());
		}
	}

	static volatile RaidBosses _raidBosses = new RaidBosses(Map.of(), Map.of(), 0, true);

	/**
	 * @param levels the bosses the raid director fights (id to level)
	 * @param giveUpMs how long a bot waits on each before it drops its quest
	 * @param above how many levels over a boss a bot may still join its party (RaidLevelsAbove)
	 */
	public static void setRaidBosses(Map<Integer, Integer> levels, Map<Integer, Long> giveUpMs, int above)
	{
		setRaidBosses(levels, giveUpMs, above, Set.of());
	}

	/** @param rideAlong the quest bosses a quest holder of any level above them goes to without fighting (FPC-877) */
	public static void setRaidBosses(Map<Integer, Integer> levels, Map<Integer, Long> giveUpMs, int above, Set<Integer> rideAlong)
	{
		_raidBosses = new RaidBosses(Map.copyOf(levels), Map.copyOf(giveUpMs), above, true, Set.copyOf(rideAlong));
	}

	/** See {@link ColdLifeWorldActivities#raidBossesLoading}. */
	public static void raidBossesLoading()
	{
		ColdLifeWorldActivities.raidBossesLoading();
	}

	/** See {@link ColdLifeWorldActivities#raidsOff}. */
	public static void raidsOff()
	{
		ColdLifeWorldActivities.raidsOff();
	}

	/** See {@link ColdLifeWorldActivities#raidReachable}. */
	static boolean raidReachable(int boss, int level)
	{
		return ColdLifeWorldActivities.raidReachable(boss, level);
	}

	/** Baium, whose quest stop (Q234) needs one strike with the Pipette Knife, not a kill. */
	static final int BAIUM = 29020;
	/** Grand bosses a quest only needs to strike, never to kill: the stop is done without a raid party (see {@link #waitOnRaid}). */
	static final Set<Integer> STRIKE_ONLY = Set.of(BAIUM);

	/** See {@link ColdLifeWorldActivities#waitOnRaid}. */
	static void waitOnRaid(ColdBot bot, ColdQuest.State run, ColdQuest.Task task, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.waitOnRaid(bot, run, task, now, context, events);
	}

	/** See {@link ColdLifeQuests#sideBag}. */
	public static Map<Integer, Integer> sideBag(ColdBot bot)
	{
		return ColdLifeQuests.sideBag(bot);
	}

	static volatile double _sepulcherLongestHunt; // minutes of the longest pass hunt among the bots waiting at a sepulcher stop (RaidDirector, each check); 0 = none known

	/** @param minutes the longest pass hunt (need at its own kill rate) among the bots waiting at a sepulcher stop (0 = none known) */
	public static void setSepulcherLongestHunt(double minutes)
	{
		_sepulcherLongestHunt = minutes;
	}

	/** See {@link ColdLifeWorldActivities#sepulcherWaiterHunt}. */
	public static double sepulcherWaiterHunt(ColdBot bot, Context context)
	{
		return ColdLifeWorldActivities.sepulcherWaiterHunt(bot, context);
	}

	/** See {@link ColdLifeWorldActivities#sepulcherWaitMs}. */
	public static long sepulcherWaitMs(ColdBot bot, ColdQuest.State run, Context context)
	{
		return ColdLifeWorldActivities.sepulcherWaitMs(bot, run, context);
	}

	/** See {@link ColdLifeWorldActivities#sepulcherEntered}. */
	public static void sepulcherEntered(ColdBot bot)
	{
		ColdLifeWorldActivities.sepulcherEntered(bot);
	}

	/** See {@link ColdLifeWorldActivities#waitsOnRaid}. */
	public static boolean waitsOnRaid(ColdBot bot, int boss, Context context)
	{
		return ColdLifeWorldActivities.waitsOnRaid(bot, boss, context);
	}

	/** See {@link ColdLifeWorldActivities#raidsReachable}. */
	static boolean raidsReachable(ColdQuest.Plan plan, int level)
	{
		return ColdLifeWorldActivities.raidsReachable(plan, level);
	}

	/** See {@link ColdLifeWorldActivities#raidKilled}. */
	public static void raidKilled(ColdBot bot, int boss, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.raidKilled(bot, boss, context, events);
	}

	/** The share of bots that pursue a pet (module.ini PetQuestChance, a percent; 7% by default). */
	static volatile double _petQuestChance = 0.07;
	/** The server's fish (FishData), for a quest's fishing stop; null until the manager sets it (a fishing stop then waits). */
	static volatile ColdFishing.Table _fishTable;
	static volatile long _lurePrice = 1L;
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

	/** See {@link ColdLifeWorldActivities#fishFor}. */
	public static ColdFishing.Trip fishFor(int item, int lures, Random random)
	{
		return ColdLifeWorldActivities.fishFor(item, lures, random);
	}

	/** @param atMaster module.ini ClassChangeAtMaster: bots change class at the class master with no class change quest (FPC-683) */
	public static void setClassChangeAtMaster(boolean atMaster)
	{
		ColdLifeQuests.classChangeAtMaster = atMaster;
	}

	/**
	 * @param first module.ini ClassChangeFee1: adena for the first class change at the master
	 * @param second ClassChangeFee2: for the second
	 * @param third ClassChangeFee3: for the third (FPC-850)
	 */
	public static void setClassChangeFees(long first, long second, long third)
	{
		ColdLifeQuests.classChangeFees = new long[]
		{
			Math.max(0L, first),
			Math.max(0L, second),
			Math.max(0L, third)
		};
	}

	/** @return whether bots change class at the class master with no class change quest (module.ini ClassChangeAtMaster) */
	public static boolean classChangeAtMaster()
	{
		return ColdLifeQuests.classChangeAtMaster;
	}

	/** @param percent the share of bots, in percent, that pursue a pet (module.ini PetQuestChance) */
	public static void setPetQuestChance(double percent)
	{
		_petQuestChance = Math.max(0, Math.min(100, percent)) / 100.0;
	}

	/** See {@link ColdLifeQuests#wantsPet}. */
	public static boolean wantsPet(long botId, int classId)
	{
		return ColdLifeQuests.wantsPet(botId, classId);
	}

	/** See {@link ColdLifeQuests#petIsHatchling}. */
	public static boolean petIsHatchling(long botId)
	{
		return ColdLifeQuests.petIsHatchling(botId);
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
	static final Map<Integer, Integer> BABY_QUESTS = Map.of(4201, 6648, 4301, 6649, 4401, 6650);
	/** The share of the fighters that want a pet who take a baby pet instead of a wolf or hatchling (module.ini BabyPetShare, a percent; 25% by default). */
	static volatile double _babyPetShare = 0.25;

	/** @param percent the share, in percent, of the pet-wanting fighters that take a baby pet (module.ini BabyPetShare) */
	public static void setBabyPetShare(double percent)
	{
		_babyPetShare = Math.max(0, Math.min(100, percent)) / 100.0;
	}

	/** See {@link ColdLifeQuests#babyPetQuest}. */
	public static int babyPetQuest(long botId, int classId)
	{
		return ColdLifeQuests.babyPetQuest(botId, classId);
	}

	/** See {@link ColdLifeQuests#petItemOf}. */
	public static int petItemOf(ColdBot bot)
	{
		return ColdLifeQuests.petItemOf(bot);
	}

	/** What revives a dead pet, first found first used: Blessed Scroll of Resurrection: Pet (skill 2179) and Scroll of Resurrection (skill 2014). */
	public static final List<Integer> PET_REVIVE_ITEMS = List.of(6387, 737);
	/** The level a bot takes a baby pet quest: the highest of Q42 (25), Q43 (26) and Q44 (24). */
	static final int BABY_PET_LEVEL = 26;
	/** The race order of Q419's slayer lists (3418 + this index) and of its pet quest ids in pet_quests.tsv (41900 + this index). */
	static final List<String> PET_RACES = List.of("Human", "Elf", "DarkElf", "Orc", "Dwarf");

	/** See {@link ColdLifeQuests#fluteOf}. */
	public static int fluteOf(ColdBot bot)
	{
		return ColdLifeQuests.fluteOf(bot);
	}

	static volatile boolean _mounts = true; // module.ini BotMounts

	/** @param on module.ini BotMounts: whether a bot with a Dragon Bugle rides its strider on walks outside a fight */
	public static void setMounts(boolean on)
	{
		_mounts = on;
	}

	static volatile boolean _wyverns = true; // module.ini BotWyvern

	/** @param on module.ini BotWyvern: whether a castle lord with a strider rents a wyvern for a trip on foot from its castle town */
	public static void setWyverns(boolean on)
	{
		_wyverns = on;
	}

	/** See {@link ColdLifeTravel#mountsOn}. */
	public static boolean mountsOn()
	{
		return ColdLifeTravel.mountsOn();
	}

	/** See {@link ColdLifeTravel#bugleOf}. */
	public static int bugleOf(ColdBot bot)
	{
		return ColdLifeTravel.bugleOf(bot);
	}

	/** See {@link ColdLifeTravel#rides}. */
	public static boolean rides(ColdBot bot, double walkSpeed)
	{
		return ColdLifeTravel.rides(bot, walkSpeed);
	}

	/** See {@link ColdLifeTravel#wantsWyvern}. */
	public static boolean wantsWyvern(ColdBot bot, String town, Random random, long crystals)
	{
		return ColdLifeTravel.wantsWyvern(bot, town, random, crystals);
	}

	/** See {@link ColdLifeTravel#travelSpeed}. */
	public static double travelSpeed(ColdBot bot, double walkSpeed)
	{
		return ColdLifeTravel.travelSpeed(bot, walkSpeed);
	}

	static volatile boolean _striders = true; // module.ini BotStriders

	/** @param on module.ini BotStriders: whether a bot with a grown hatchling takes Q421 and gets its strider */
	public static void setStriders(boolean on)
	{
		_striders = on;
	}

	/** See {@link ColdLifeTravel#wantsStrider}. */
	public static boolean wantsStrider(ColdBot bot)
	{
		return ColdLifeTravel.wantsStrider(bot);
	}

	/** See {@link ColdLifeQuests#progressPetQuest}. */
	static void progressPetQuest(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.progressPetQuest(bot, context, events);
	}

	/** See {@link ColdLifeQuests#questHunt}. */
	public static ColdQuest.Task questHunt(ColdBot bot, Context context)
	{
		return ColdLifeQuests.questHunt(bot, context);
	}

	/** See {@link ColdLifeQuests#questFight}. */
	public static ColdQuest.Task questFight(ColdBot bot, Context context)
	{
		return ColdLifeQuests.questFight(bot, context);
	}

	/** See {@link ColdLifeQuests#classQuestLevel}. */
	public static int classQuestLevel(int quest)
	{
		return ColdLifeQuests.classQuestLevel(quest);
	}

	/** See {@link ColdLifeQuests#classQuestsOpen}. */
	public static boolean classQuestsOpen(int classId, int level, int target, ColdQuest.Data quests)
	{
		return ColdLifeQuests.classQuestsOpen(classId, level, target, quests);
	}

	/** See {@link ColdLifeQuests#classQuestWaits}. */
	public static boolean classQuestWaits(ColdBot bot, ColdQuest.Data quests)
	{
		return ColdLifeQuests.classQuestWaits(bot, quests);
	}

	/** See {@link ColdLifeShopping#weaponReserve}, with the bot's own gear and fit. */
	public static long weaponReserve(ColdBot bot, Town town, Context context, List<LivingGear.Offer> offers)
	{
		final GearShop shop = context.gear();
		return (shop == null) ? 0L : ColdLifeShopping.weaponReserve(bot, town, context, gearOf(bot), fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel()), offers);
	}

	/** See {@link ColdLifeQuests#changeWaits}. */
	public static boolean changeWaits(ColdBot bot, ClassPath.Quest quest)
	{
		return ColdLifeQuests.changeWaits(bot, quest);
	}

	/** See {@link ColdLifeQuests#questOutOfReach}. */
	public static boolean questOutOfReach(int level, Zone zone)
	{
		return ColdLifeQuests.questOutOfReach(level, zone);
	}

	/** See {@link ColdLifeQuests#questDrawn}. */
	public static boolean questDrawn(ColdBot bot, ColdQuest.Task task, ZoneCatalog catalog)
	{
		return ColdLifeQuests.questDrawn(bot, task, catalog);
	}

	/** See {@link ColdLifeQuests#questHome}. */
	public static ZoneCatalog.Point questHome(ColdBot bot, Zone zone, ColdQuest.Data quests, ZoneCatalog catalog)
	{
		return ColdLifeQuests.questHome(bot, zone, quests, catalog);
	}

	/** How long a bot hunts a zone without a single kill before it leaves it (FPC-438). */
	public static final long DRY_ZONE_MS = 30L * 60 * 1000;

	/** See {@link ColdLifeQuests#zoneHunted}. */
	public static boolean zoneHunted(ColdBot bot, Zone zone, double kills, long huntedMs, long now, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeQuests.zoneHunted(bot, zone, kills, huntedMs, now, context, events);
	}

	/** See {@link ColdLifeQuests#avoidZone}. */
	public static void avoidZone(ColdBot bot, String zoneName, long now, long avoidMs)
	{
		ColdLifeQuests.avoidZone(bot, zoneName, now, avoidMs);
	}

	/** See {@link ColdLifeQuests#avoidZone}. */
	public static void avoidZone(ColdBot bot, String zoneName, String ground, long now, long avoidMs)
	{
		ColdLifeQuests.avoidZone(bot, zoneName, ground, now, avoidMs);
	}

	/** See {@link ColdLifeQuests#questHunted}. */
	public static void questHunted(ColdBot bot, long huntedMs, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.questHunted(bot, huntedMs, now, context, events);
	}

	/** See {@link ColdLifeQuests#setScriptSpawns}. */
	public static void setScriptSpawns(QuestScriptSpawns.Table table)
	{
		ColdLifeQuests.setScriptSpawns(table);
	}

	/** See {@link ColdLifeQuests#liveHunt}. */
	public static ColdLifeQuests.LiveHunt liveHunt(ColdBot bot, Context context)
	{
		return ColdLifeQuests.liveHunt(bot, context);
	}

	/** See {@link ColdLifeQuests#setSpawnedMonsters}. */
	public static void setSpawnedMonsters(java.util.function.IntPredicate spawned)
	{
		ColdLifeQuests.setSpawnedMonsters(spawned);
	}

	/** See {@link ColdLifeQuests#setMonsterLevels}. */
	public static void setMonsterLevels(java.util.function.IntUnaryOperator monsterLevel)
	{
		ColdLifeQuests.setMonsterLevels(monsterLevel);
	}

	/** See {@link ColdLifeQuests#questTooStrong}. */
	public static boolean questTooStrong(int level, ColdQuest.Task task)
	{
		return ColdLifeQuests.questTooStrong(level, task);
	}

	/** See {@link ColdLifeQuests#questOnSpot}. */
	public static boolean questOnSpot(ColdQuest.Task task, ZoneCatalog catalog)
	{
		return ColdLifeQuests.questOnSpot(task, catalog);
	}

	/** See {@link ColdLifeQuests#questWay}. */
	static ZoneChooser.Choice questWay(ColdBot bot, Town town, long now, Context context)
	{
		return ColdLifeQuests.questWay(bot, town, now, context);
	}

	/** See {@link ColdLifeQuests#walksBack}. */
	private static boolean walksBack(ColdBot bot, Town town, Context context)
	{
		return ColdLifeQuests.walksBack(bot, town, context);
	}

	/** See {@link ColdLifeQuests#questCost}. */
	static long questCost(ColdBot bot, Context context)
	{
		return ColdLifeQuests.questCost(bot, context);
	}

	/** See {@link ColdLifeQuests#finishQuestVisit}. */
	private static boolean finishQuestVisit(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeQuests.finishQuestVisit(bot, context, events);
	}

	/** See {@link ColdLifeQuests#questKills}. */
	public static void questKills(ColdBot bot, List<Integer> killed, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.questKills(bot, killed, context, events);
	}

	/** See {@link ColdLifeQuests#sideAdvanced}. */
	static void sideAdvanced(ColdBot bot, ColdQuest.State before, ColdQuest.Advance step, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.sideAdvanced(bot, before, step, context, events);
	}

	/** See {@link ColdLifeQuests#striderEvent}. */
	public static DecisionLog.Event striderEvent(int bugle)
	{
		return ColdLifeQuests.striderEvent(bugle);
	}

	/** See {@link ColdLifeQuests#finishClassMaster}. */
	private static void finishClassMaster(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.finishClassMaster(bot, now, context, events);
	}

	/**
	 * Whether the Newbie Guide buffs bots at all: SupportMagic refuses a character that is not a newbie, and every character counts as
	 * one only with AltNewCharAlwaysIsNewbie (Player.ini). Set by the manager from that config.
	 * shortcut: with the config off, no bot uses the guide, even one whose own newbie flag is set; upgrade if bots carry that flag.
	 */
	static volatile boolean newbieGuideOpen = true;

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
	static final int NEWBIE_FROM_LEVEL = 8;
	static final int NEWBIE_TO_LEVEL = 25;
	/**
	 * A bot whose buffs end within this is due for new ones.
	 * shortcut: the cold span's default (ColdResolveIntervalSeconds 30), not read from the config; upgrade if the span becomes a context value.
	 */
	static final long NEWBIE_SPAN_MS = 30_000L;
	/** Buffs by level window, in SupportMagic.java order: {skill, lowest level, highest level}; the fighter set. */
	static final int[][] NEWBIE_FIGHTER = {{4322, 8, 24}, {4323, 11, 23}, {4324, 12, 22}, {4325, 13, 21}, {4326, 14, 20}, {4327, 15, 19}, {4338, 16, 19}};
	/** The same for BEGINNER_MAGE (CategoryData.xml): Blessed Soul, Acumen, Concentration and Empower in place of the body buffs. */
	static final int[][] NEWBIE_MAGE = {{4322, 8, 24}, {4323, 11, 23}, {4328, 12, 22}, {4329, 13, 21}, {4330, 14, 20}, {4331, 15, 19}, {4338, 16, 19}};

	/** See {@link ColdLifeQuests#isBeginnerMage}. */
	static boolean isBeginnerMage(int classId)
	{
		return ColdLifeQuests.isBeginnerMage(classId);
	}

	/** See {@link ColdLifeQuests#newbieBuffs}. */
	public static int[] newbieBuffs(int classId, int level)
	{
		return ColdLifeQuests.newbieBuffs(classId, level);
	}

	/** See {@link ColdLifeQuests#activeNewbieBuffs}. */
	public static int[] activeNewbieBuffs(ColdBot bot, long now)
	{
		return ColdLifeQuests.activeNewbieBuffs(bot, now);
	}

	/** See {@link ColdLifeQuests#newbieDue}. */
	public static boolean newbieDue(ColdBot bot, long now)
	{
		return ColdLifeQuests.newbieDue(bot, now);
	}

	/** See {@link ColdLifeQuests#newbieErrand}. */
	static String newbieErrand(ColdBot bot, Town town, long now, Context context)
	{
		return ColdLifeQuests.newbieErrand(bot, town, now, context);
	}

	/** See {@link ColdLifeQuests#visitGuide}. */
	private static boolean visitGuide(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeQuests.visitGuide(bot, town, now, context, events);
	}

	/** See {@link ColdLifeQuests#newbieBuffsForRaid}. */
	public static void newbieBuffsForRaid(ColdBot bot, long now, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.newbieBuffsForRaid(bot, now, events);
	}

	/** See {@link ColdLifeQuests#finishNewbieGuide}. */
	static void finishNewbieGuide(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.finishNewbieGuide(bot, now, context, events);
	}

	/** See {@link ColdLifeQuests#gamblingSpare}. */
	private static long gamblingSpare(ColdBot bot, Context context)
	{
		return ColdLifeQuests.gamblingSpare(bot, context);
	}

	/** See {@link ColdLifeQuests#raceTrip}. */
	private static boolean raceTrip(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeQuests.raceTrip(bot, town, now, context, events);
	}

	/** See {@link ColdLifeQuests#finishRaceTrack}. */
	private static void finishRaceTrack(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeQuests.finishRaceTrack(bot, now, context, events);
	}

	static volatile java.util.function.Supplier<SevenSignsRules.State> _signs;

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
	static volatile java.util.function.ToIntFunction<ColdBot> _castleOf = bot -> SevenSignsRules.NO_CASTLE;
	/** The Seal of Strife contest of the no-schedule mode, null when not wired. */
	static volatile StrifeContest _contest;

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

	/** See {@link ColdLifeWorldActivities#isMember}. */
	public static boolean isMember(ColdBot bot, SevenSignsRules.State state)
	{
		return ColdLifeWorldActivities.isMember(bot, state);
	}

	/** See {@link ColdLifeWorldActivities#isMemberNow}. */
	public static boolean isMemberNow(ColdBot bot)
	{
		return ColdLifeWorldActivities.isMemberNow(bot);
	}

	/** See {@link ColdLifeWorldActivities#mayEnter}. */
	public static boolean mayEnter(ColdBot bot, Zone zone)
	{
		return ColdLifeWorldActivities.mayEnter(bot, zone);
	}

	/** See {@link ColdLifeWorldActivities#joinSide}. */
	static void joinSide(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.joinSide(bot, town, context, events);
	}

	/** Bots the server refused as Dusk members, by the cycle it refused them in (not saved: a restart lets one try again, and it is refused again). */
	static final Map<Long, Integer> DUSK_REFUSED = new java.util.concurrent.ConcurrentHashMap<>();

	/** See {@link ColdLifeWorldActivities#duskRefused}. */
	public static void duskRefused(ColdBot bot, int cycle)
	{
		ColdLifeWorldActivities.duskRefused(bot, cycle);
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

	static volatile SignsDesk _desk;
	static volatile FestivalDesk _festivalDesk;

	/** @param desk the server's festival bonus, or null for none */
	public static void setFestivalDesk(FestivalDesk desk)
	{
		_festivalDesk = desk;
	}

	/** @param desk where the priestess visits are written to the server's Seven Signs, or null for none */
	public static void setSignsDesk(SignsDesk desk)
	{
		_desk = desk;
	}

	/** See {@link ColdLifeWorldActivities#visitPriest}. */
	private static boolean visitPriest(ColdBot bot, Town town, long now, Context context)
	{
		return ColdLifeWorldActivities.visitPriest(bot, town, now, context);
	}

	/** See {@link ColdLifeWorldActivities#finishPriest}. */
	static void finishPriest(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.finishPriest(bot, context, events);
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

	static volatile MammonDesk _mammon;

	/** @param desk where Mammon's two NPCs stand, or null when bots do not visit them (module.ini MammonVisits) */
	public static void setMammonDesk(MammonDesk desk)
	{
		_mammon = desk;
	}

	/** See {@link ColdLifeWorldActivities#mammonSpot}. */
	static Point mammonSpot(ColdBot bot)
	{
		return ColdLifeWorldActivities.mammonSpot(bot);
	}

	/** See {@link ColdLifeWorldActivities#plannedUnseals}. */
	static List<MammonRules.Unseal> plannedUnseals(ColdBot bot, Context context)
	{
		return ColdLifeWorldActivities.plannedUnseals(bot, context);
	}

	/** See {@link ColdLifeWorldActivities#freeAncientAdena}. */
	static long freeAncientAdena(ColdBot bot, Context context)
	{
		return ColdLifeWorldActivities.freeAncientAdena(bot, context);
	}

	/** Where to go to use the Blacksmith: his spot and the dungeon it lies in. */
	record MammonTrip(Point at, Zone zone)
	{
	}

	/** See {@link ColdLifeWorldActivities#mammonWay}. */
	static ZoneChooser.Choice mammonWay(ColdBot bot, Town town, long now, Context context)
	{
		return ColdLifeWorldActivities.mammonWay(bot, town, now, context);
	}

	/** See {@link ColdLifeWorldActivities#reachable}. */
	static boolean reachable(ColdBot bot, Context context, long now)
	{
		return ColdLifeWorldActivities.reachable(bot, context, now);
	}

	/** The ledger's place for what happens at Mammon (the bot is in a dungeon, not a town). */
	static final String MAMMON_LEDGER = "Mammon";

	/** How near his real spot (units) a bot must stand for the exchange: the walk ends on it, a live body within {@code ARRIVE_RANGE} of it. */
	static final double MAMMON_REACH = 1000.0;

	/** See {@link ColdLifeWorldActivities#mammonGone}. */
	public static boolean mammonGone(ColdBot bot, Context context)
	{
		return ColdLifeWorldActivities.mammonGone(bot, context);
	}

	/** See {@link ColdLifeWorldActivities#startMammon}. */
	static boolean startMammon(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeWorldActivities.startMammon(bot, now, context, events);
	}

	/** See {@link ColdLifeWorldActivities#finishMammon}. */
	private static void finishMammon(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.finishMammon(bot, context, events);
	}

	/** See {@link ColdLifeWorldActivities#lookAtMerchantOfMammon}. */
	private static void lookAtMerchantOfMammon(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.lookAtMerchantOfMammon(bot, context, events);
	}

	/** See {@link ColdLifeWorldActivities#ejected}. */
	public static void ejected(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.ejected(bot, now, context, events);
	}

	/** See {@link ColdLifeWorldActivities#thrownOut}. */
	private static void thrownOut(ColdBot bot, Zone zone, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.thrownOut(bot, zone, now, context, events);
	}

	/** See {@link ColdLifeTravel#leaveTown}. */
	static void leaveTown(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeTravel.leaveTown(bot, now, context, events);
	}

	/** See {@link ColdLifeWorldActivities#priestPrice}. */
	static long priestPrice(ColdBot bot, ZoneCatalog.Teleport hop)
	{
		return ColdLifeWorldActivities.priestPrice(bot, hop);
	}

	/** See {@link ColdLifeWorldActivities#priestHop}. */
	static ZoneChooser.Choice priestHop(ColdBot bot, ZoneChooser.Choice choice, Town town, Context context)
	{
		return ColdLifeWorldActivities.priestHop(bot, choice, town, context);
	}

	/** See {@link ColdLifeWorldActivities#enterDungeon}. */
	private static void enterDungeon(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.enterDungeon(bot, now, context, events);
	}

	/** See {@link ColdLifeTravel#refundFlight}. */
	public static boolean refundFlight(ColdBot bot, long now)
	{
		return ColdLifeTravel.refundFlight(bot, now);
	}

	// After a visit, an upgrade alone does not send it back to town before it has hunted this long.
	public static final long GEAR_TRIP_GAP_MS = 20 * 60_000L;
	// A piece for an empty slot is worth a trip of its own only when it costs at least this much more than the trip.
	public static final long EMPTY_SLOT_TRIP_MIN = 1000L;
	// Shopping rounds per visit: each spends what the pieces it replaced sold for in the round before.
	static final int GEAR_SHOP_PASSES = 4;

	/** See {@link ColdLifeShopping#gearErrand}. */
	static String[] gearErrand(ColdBot bot, Town town, Context context, long now)
	{
		return ColdLifeShopping.gearErrand(bot, town, context, now);
	}

	/** See {@link ColdLifeTravel#freeTeleport}. */
	static boolean freeTeleport(ColdBot bot, Context context)
	{
		return ColdLifeTravel.freeTeleport(bot, context);
	}

	/** See {@link ColdLifeTravel#feeBack}. */
	static long feeBack(ColdBot bot, Town town, Context context)
	{
		return ColdLifeTravel.feeBack(bot, town, context);
	}

	/** The level a fighter learns Dual Weapon Mastery (the second class change), and C grade dual swords open up. */
	private static final int DUAL_WEAPON_LEVEL = 40;

	/**
	 * What a bot shops for: the gear of the class its path ends in, and for a tank a stable 50/50 roll between a
	 * one-handed sword and a one-handed blunt weapon (the Palus Knight line always takes the sword). A bot bound for dual
	 * swords has none to buy before it learns Dual Weapon Mastery at the second class change, so until then it carries a
	 * one-handed weapon and a shield: a Human fighter rolls sword or blunt like a tank, a dark elf takes the sword. A nuker
	 * rolls the same stable 50/50 between a two-handed caster weapon and a one-handed one with a shield, as phantom nukers
	 * pick an Arcana Mace or an Imperial Staff (FPC-585): scored by M.Atk alone the two-handed one always won.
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
	static final Set<Long> HELD_GEAR = java.util.concurrent.ConcurrentHashMap.newKeySet();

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
		final boolean nuker = fit.mage() && (fit.hands() == 2);
		// The Palus Knight line keeps the sword its Sting needs (it counts as a tank for the shield since FPC-847, not for the blunt roll).
		final boolean rolls = nuker || (ClassPath.tank(gearClass) && !ClassPath.palusLine(gearClass)) || (early && (gearClass == ClassPath.DUELIST));
		if (!rolls || ((Long.hashCode(botId * 0x9E3779B97F4A7C15L >>> 17) & 1) == 0))
		{
			return fit;
		}
		if (nuker)
		{
			return new LivingGear.Fit(fit.armor(), fit.weapons(), true, true, 1);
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
		return GearRules.wornFit(gearOf(bot), fit, wearerOf(bot, fit), bot.getLevel(), withEnchants(bot, shop.items()), shop.armor());
	}

	/**
	 * A live character's pick-up (PhantomManager.livingReviewBag). A living bot puts on what cold {@link #wearDrops} would. A real player's
	 * character on autopilot (HotColdHandoff pilots) picks up exactly as on main (owner, Nov 9 2026): LivingGear.wearDrops in its class fit at
	 * its live level, every piece weighed at +0 (livingReviewBag passes the +0 facts for a pilot), no gear rules' chest filter and no
	 * special-ability weapon keep.
	 * @param pilot whether a real player's character on autopilot
	 * @param level the live character's level (the pilot's weighing)
	 * @param items its live levels (for a pilot, the +0 facts)
	 */
	public static List<LivingGear.Change> hotDrops(ColdBot bot, GearShop shop, boolean pilot, int level, Map<LivingGear.Slot, Integer> gear, List<LivingGear.Piece> pieces, LivingGear.Items items)
	{
		if (!pilot)
		{
			return wearDrops(bot, shop, gear, pieces, items);
		}
		return LivingGear.wearDrops(gear, pieces, fitOf(bot, shop), level, mainView(items)); // main's look-ups and set rules, no special-ability weapon keep (Items.ability)
	}

	/** @return the bot's role for armor, from the class its path ends in */
	static GearRules.Wearer wearerOf(ColdBot bot, LivingGear.Fit classFit)
	{
		final int gearClass = ClassPath.gearClass(bot.getClassId(), bot.getId());
		return GearRules.wearer(gearClass, classFit, ClassPath.tank(gearClass));
	}

	/** See {@link ColdLifeShopping#gearErrand}. */
	static String[] gearErrand(ColdBot bot, Town town, Context context)
	{
		return ColdLifeShopping.gearErrand(bot, town, context);
	}

	/** See {@link ColdLifeShopping#weaponRules}. */
	static boolean weaponRules(ColdBot bot)
	{
		return ColdLifeShopping.weaponRules(bot);
	}

	/** See {@link ColdLifeShopping#mageOf}. */
	static boolean mageOf(ColdBot bot)
	{
		return ColdLifeShopping.mageOf(bot);
	}

	/** See {@link ColdLifeShopping#pathOf}. */
	static int pathOf(ColdBot bot)
	{
		return ColdLifeShopping.pathOf(bot);
	}

	/** See {@link ColdLifeShopping#bestOwned}. */
	static LivingGear.Piece bestOwned(ColdBot bot, GearShop shop, Map<LivingGear.Slot, Integer> gear, LivingGear.Items items)
	{
		return ColdLifeShopping.bestOwned(bot, shop, gear, items);
	}

	/** See {@link ColdLifeCrafting#duals}. */
	static boolean duals(ColdBot bot, LivingGear.Fit fit)
	{
		return ColdLifeCrafting.duals(bot, fit);
	}

	/** See {@link ColdLifeShopping#nextGradeWish}. */
	private static LivingGear.Change nextGradeWish(ColdBot bot, GearShop shop, List<LivingGear.Offer> offers)
	{
		return ColdLifeShopping.nextGradeWish(bot, shop, offers);
	}

	/** The kinds of wish that each note the town blacksmith's dual they name ({@link #noteDualWish}): they differ, so each keeps its own. */
	public static final String WISH_SAVE = "save"; // what it saves up for (gearErrand)
	public static final String WISH_ORDER = "order"; // what it orders from a crafter (wishFor)
	public static final String WISH_GRADE = "grade"; // its next grade's piece, for the grade reserve (nextGradeWish)

	/** See {@link ColdLifeShopping#noteDualWish}. */
	private static LivingGear.Change noteDualWish(ColdBot bot, GearShop shop, String kind, LivingGear.Change wish)
	{
		return ColdLifeShopping.noteDualWish(bot, shop, kind, wish);
	}

	/**
	 * What a hunter still wishes for after its shopping goes in the book of orders, with what it can spend on it now. The
	 * Merchant only keeps the wishes she can craft; a hunter whose order is already being crafted or is ready keeps it.
	 */
	/** How often a hunting bot looks at the shops of its town for a piece it would wish for (it does not wait for its next visit). */
	public static final long GEAR_WISH_REFRESH_MS = 20 * 60_000L;
	static final Map<Long, Long> WISH_CHECKED = new java.util.concurrent.ConcurrentHashMap<>();

	/** See {@link ColdLifeShopping#refreshWish}. */
	static void refreshWish(ColdBot bot, Town town, long now, Context context)
	{
		ColdLifeShopping.refreshWish(bot, town, now, context);
	}

	/** See {@link ColdLifeShopping#shopPieces}. */
	static List<LivingGear.Change> shopPieces(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, long budget, List<LivingGear.Offer> offers, LivingGear.Items items, Set<LivingGear.Slot> locked)
	{
		return ColdLifeShopping.shopPieces(bot, town, context, gear, fit, budget, offers, items, locked);
	}

	/** See {@link ColdLifeShopping#weapons}. */
	static List<LivingGear.Offer> weapons(List<LivingGear.Offer> offers, boolean weapons)
	{
		return ColdLifeShopping.weapons(offers, weapons);
	}

	/** See {@link ColdLifeShopping#wishCap}. */
	static long wishCap(ColdBot bot, Context context)
	{
		return ColdLifeShopping.wishCap(bot, context);
	}

	/** See {@link ColdLifeShopping#wishFor}. */
	static void wishFor(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, long now)
	{
		ColdLifeShopping.wishFor(bot, town, context, gear, fit, now);
	}

	/** See {@link ColdLifeShopping#shopForCraftedGear}. */
	private static boolean shopForCraftedGear(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeShopping.shopForCraftedGear(bot, town, now, context, events);
	}

	/** A coupon and the shadow weapon it is swapped for. */
	record CouponSwap(LivingGear.Piece piece, int coupon)
	{
	}

	/** See {@link ColdLifeShopping#couponPick}. */
	private static CouponSwap couponPick(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit)
	{
		return ColdLifeShopping.couponPick(bot, town, context, gear, fit);
	}

	/** See {@link ColdLifeShopping#takeFateWeapon}. */
	static void takeFateWeapon(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeShopping.takeFateWeapon(bot, town, context, events);
	}

	/** See {@link ColdLifeShopping#wearShadowWeapon}. */
	public static void wearShadowWeapon(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeShopping.wearShadowWeapon(bot, now, context, events);
	}

	/** See {@link ColdLifeShopping#shopGear}. */
	static void shopGear(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events, long now, boolean bridgeOnly)
	{
		ColdLifeShopping.shopGear(bot, town, context, events, now, bridgeOnly);
	}

	/** See {@link ColdLifeShopping#weaponHold}. */
	private static long weaponHold(ColdBot bot, Town town, Context context)
	{
		return ColdLifeShopping.weaponHold(bot, town, context);
	}

	/** See {@link ColdLifeShopping#dropHennas}. */
	static void dropHennas(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeShopping.dropHennas(bot, context, events);
	}

	/** See {@link ColdLifeShopping#shopHennas}. */
	private static void shopHennas(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeShopping.shopHennas(bot, town, context, events);
	}

	/** See {@link ColdLifeShopping#augmentWeapon}. */
	public static void augmentWeapon(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeShopping.augmentWeapon(bot, town, context, events);
	}

	/** See {@link ColdLifeShopping#withUsed}. */
	static List<LivingGear.Offer> withUsed(ColdBot bot, List<LivingGear.Offer> base, Town town, Context context, GearShop shop)
	{
		return ColdLifeShopping.withUsed(bot, base, town, context, shop);
	}

	/** See {@link ColdLifeShopping#wearDrops}. */
	public static List<LivingGear.Change> wearDrops(ColdBot bot, GearShop shop, Map<LivingGear.Slot, Integer> gear, List<LivingGear.Piece> pieces, LivingGear.Items items)
	{
		return ColdLifeShopping.wearDrops(bot, shop, gear, pieces, items);
	}

	/** See {@link ColdLifeShopping#findDrops}. */
	public static long findDrops(ColdBot bot, List<Integer> dropped, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeShopping.findDrops(bot, dropped, context, events);
	}

	/** See {@link ColdLifeShopping#keep}. */
	public static Map<Integer, Long> keep(ColdBot bot, Context context)
	{
		return ColdLifeShopping.keep(bot, context);
	}

	/** See {@link ColdLifeShopping#ownKeep}. */
	public static Map<Integer, Long> ownKeep(ColdBot bot, Context context)
	{
		return ColdLifeShopping.ownKeep(bot, context);
	}

	/** See {@link ColdLifeShopping#keep}. */
	static Map<Integer, Long> keep(ColdBot bot, Context context, Map<Integer, Long> found, boolean forClan)
	{
		return ColdLifeShopping.keep(bot, context, found, forClan);
	}

	/** See {@link ColdLifeShopping#clanWish}. */
	public static LivingGear.Change clanWish(ColdBot bot, Context context)
	{
		return ColdLifeShopping.clanWish(bot, context);
	}

	/** See {@link ColdLifeShopping#gearBehind}. */
	public static int gearBehind(ColdBot bot, Context context)
	{
		return ColdLifeShopping.gearBehind(bot, context);
	}

	/** @return whether the bot wears this item */
	public static boolean wears(ColdBot bot, int itemId)
	{
		return (bot.getGear() != null) && gearOf(bot).containsValue(itemId);
	}

	/** See {@link ColdLifeShopping#toSupplies}. */
	public static Map<Integer, Long> toSupplies(ColdBot bot, Map<Integer, Long> found)
	{
		return ColdLifeShopping.toSupplies(bot, found);
	}

	/** See {@link ColdLifeShopping#pickUp}. */
	public static void pickUp(ColdBot bot, Map<Integer, Long> found, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeShopping.pickUp(bot, found, context, events);
	}

	/** See {@link ColdLifeShopping#bagErrand}. */
	static String[] bagErrand(ColdBot bot, Context context)
	{
		return ColdLifeShopping.bagErrand(bot, context);
	}

	/** See {@link ColdLifeShopping#refreshWorth}. */
	public static void refreshWorth(ColdBot bot, Context context)
	{
		ColdLifeShopping.refreshWorth(bot, context);
	}

	/** @return items in plain words, such as "3 Iron Ore, Short Sword" */
	static String describe(Map<Integer, Long> items, Storage storage)
	{
		final List<String> parts = new ArrayList<>();
		for (Map.Entry<Integer, Long> entry : items.entrySet())
		{
			final String name = storage.name(entry.getKey());
			parts.add(((entry.getValue() > 1) ? (DecisionLog.num(entry.getValue()) + " ") : "") + ((name == null) ? ("item " + entry.getKey()) : name));
		}
		return String.join(", ", parts);
	}

	/** See {@link ColdLifeShopping#sellItems}. */
	public static long sellItems(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeShopping.sellItems(bot, town, context, events);
	}

	static volatile boolean _fishRewards = true; // module.ini BotFishingRewards

	/** @param on module.ini BotFishingRewards: whether bots open catches and use the Fishing Guild at a town visit */
	public static void setFishRewards(boolean on)
	{
		_fishRewards = on;
	}

	/** See {@link ColdLifeWorldActivities#fishingGuild}. */
	static void fishingGuild(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeWorldActivities.fishingGuild(bot, town, context, events);
	}

	/** See {@link ColdLifeCrafting#crystallize}. */
	static void crystallize(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeCrafting.crystallize(bot, town, context, events);
	}

	/** See {@link ColdLifeCrafting#crystallizeOld}. */
	static boolean crystallizeOld(ColdBot bot, int itemId, long sellPrice, Town town, Context context)
	{
		return ColdLifeCrafting.crystallizeOld(bot, itemId, sellPrice, town, context);
	}

	/** See {@link ColdLifeCrafting#crystallizes}. */
	static Crystallizer.Yield crystallizes(ColdBot bot, int itemId, long sellPrice, Town town, Context context)
	{
		return ColdLifeCrafting.crystallizes(bot, itemId, sellPrice, town, context);
	}

	/** See {@link ColdLifeShopping#wearGain}. */
	public static int wearGain(ColdBot bot, int itemId, Context context)
	{
		return ColdLifeShopping.wearGain(bot, itemId, context);
	}

	/** See {@link ColdLifeWorldActivities#fitRaidGear}. */
	public static void fitRaidGear(List<List<RaidLoot.Drop>> loot, List<ColdBot> members, ColdLife.Context life)
	{
		ColdLifeWorldActivities.fitRaidGear(loot, members, life);
	}

	/** See {@link ColdLifeWorldActivities#wearRaidPiece}. */
	public static boolean wearRaidPiece(ColdBot bot, int itemId, Context context, List<DecisionLog.Event> events)
	{
		return ColdLifeWorldActivities.wearRaidPiece(bot, itemId, context, events);
	}

	/** See {@link ColdLifeShopping#wearSaved}. */
	static void wearSaved(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		ColdLifeShopping.wearSaved(bot, context, events);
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
	 * a full-body chest covers the legs. Enchants count (withEnchants); set bonuses do not. A bot without a gear record gets the curves of its grade.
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
		final LivingGear.Items items = withEnchants(bot, shop.items()); // its enchanted pieces count with FuncEnchant's bonuses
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

	/**
	 * @return the gear as the bot's enchants make it: a piece it has enchanted counts at its enchanted stats (Enchanting.boost), so its stats count
	 *         the enchant and the gear planner weighs a new piece against what it really wears
	 */
	public static LivingGear.Items withEnchants(ColdBot bot, LivingGear.Items items)
	{
		if (bot.getId() < 0)
		{
			return mainView(items); // a real player's character on autopilot weighs its gear as on main: +0, no special-ability weapon keep (keep, shopping, pick-ups)
		}
		return withEnchants(bot.getEnchants(), items);
	}

	/**
	 * @return the item facts as main weighs them, for a real player's character on autopilot: every look-up and set rule of the view, but no weapon
	 *         counts as having a special ability (main had no special-ability weapon keep in LivingGear.gain)
	 */
	static LivingGear.Items mainView(LivingGear.Items items)
	{
		return new LivingGear.Items()
		{
			@Override
			public LivingGear.Piece piece(int itemId)
			{
				return items.piece(itemId);
			}

			@Override
			public boolean inSet(int chestId, int pieceId)
			{
				return items.inSet(chestId, pieceId);
			}

			@Override
			public boolean setChest(int chestId)
			{
				return items.setChest(chestId);
			}

			@Override
			public LivingGear.Piece worn(Map<LivingGear.Slot, Integer> gear, LivingGear.Slot slot)
			{
				return items.worn(gear, slot);
			}

			@Override
			public int enchant(int itemId)
			{
				return items.enchant(itemId);
			}
		};
	}

	/** @return the gear at these enchants (item id to level), as above: a hot bot's live levels (PhantomManager.livingReviewBag) */
	public static LivingGear.Items withEnchants(Map<Integer, Integer> enchants, LivingGear.Items items)
	{
		if (enchants.isEmpty())
		{
			return items;
		}
		return new LivingGear.Items()
		{
			@Override
			public LivingGear.Piece piece(int itemId)
			{
				return Enchanting.boost(items.piece(itemId), enchants.getOrDefault(itemId, 0));
			}

			@Override
			public boolean inSet(int chestId, int pieceId)
			{
				return items.inSet(chestId, pieceId); // the set rules stay with the enchanted view
			}

			@Override
			public boolean setChest(int chestId)
			{
				return items.setChest(chestId);
			}

			@Override
			public boolean ability(int itemId)
			{
				return items.ability(itemId);
			}

			@Override
			public LivingGear.Piece worn(Map<LivingGear.Slot, Integer> gear, LivingGear.Slot slot)
			{
				final Integer id = gear.get(slot);
				if ((id == null) || (id <= 0))
				{
					return null;
				}
				return LivingGear.secondCopy(gear, slot) ? items.piece(id) : piece(id); // two of one ring: one copy is +N, the other +0 (ColdBot.keepEnchants)
			}

			@Override
			public int enchant(int itemId)
			{
				return enchants.getOrDefault(itemId, 0);
			}
		};
	}

	static LivingGear.Piece piece(Map<LivingGear.Slot, Integer> gear, LivingGear.Slot slot, LivingGear.Items items)
	{
		return items.worn(gear, slot);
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

	/**
	 * As {@link #setGear}, for the gear a live character wears, read back: its pieces carry their own enchant and augmentation (read with it),
	 * and the pieces it took off reach the row's bag with theirs (ColdBot.takeSpares), so no spare is moved here (FPC-484).
	 */
	public static void setLiveGear(ColdBot bot, Map<LivingGear.Slot, Integer> gear, GearShop shop)
	{
		bot.setGear(LivingGear.encode(gear), false);
		bot.setGearTier(LivingGear.tierFor(LivingGear.weaponGrade(gear, shop.items()), shop.tierStep()));
	}

	/** See {@link ColdLifeShopping#supplyFor}. */
	static SupplyPlanner.Params supplyFor(ColdBot bot, Context context)
	{
		return ColdLifeShopping.supplyFor(bot, context);
	}

	/** See {@link ColdLifeShopping#trainingBudget}. */
	static long trainingBudget(ColdBot bot, long adena, Context context)
	{
		return ColdLifeShopping.trainingBudget(bot, adena, context);
	}

	/** @return whether this bot is the Merchant, Sateya */
	static boolean isMerchant(ColdBot bot)
	{
		return isCrafter(bot.getClassId()) && ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName());
	}

	/** See {@link ColdLifeShopping#upgradeBudget}. */
	static long upgradeBudget(ColdBot bot, long adena, Context context)
	{
		return ColdLifeShopping.upgradeBudget(bot, adena, context);
	}

	/** See {@link ColdLifeShopping#rawUpgradeBudget}. */
	static long rawUpgradeBudget(ColdBot bot, long adena, Context context)
	{
		return ColdLifeShopping.rawUpgradeBudget(bot, adena, context);
	}

	/** See {@link ColdLifeTravel#newbieGrounds}. */
	static boolean newbieGrounds(ColdBot bot, String zoneName, Context context)
	{
		return ColdLifeTravel.newbieGrounds(bot, zoneName, context);
	}

	/**
	 * @param activity a bot's activity
	 * @return whether the bot counts on its hunting ground when parties form: hunting, or resting in the field, which keeps its party
	 *         seat (FPC-528). A resting member left out let a seeker join a full party, and the size check put the seeker out about
	 *         35 seconds later: 1,980 of 4,701 joins in one night (FPC-551)
	 */
	public static boolean holdsPartySeat(String activity)
	{
		return isHunting(activity) || RESTING.equals(activity);
	}

	private static final ZoneYield ZONE_YIELD = new ZoneYield(); // what bots lately got out of each zone, shared by all (FPC-546)

	/** @return what the bots have lately got out of each hunting zone (FPC-546) */
	public static ZoneYield zoneYield()
	{
		return ZONE_YIELD;
	}

	static volatile CrowdRules.Memory _crowd; // null: bots read the exact live count of every area, as before
	static volatile CrowdRules.Params _crowdParams = CrowdRules.Params.defaults();

	/**
	 * @param memory what the bots know about crowds (shared by cold and hot bots, keyed by bot id), or null for the exact live count of every area
	 * @param params the crowding settings
	 */
	public static void setCrowd(CrowdRules.Memory memory, CrowdRules.Params params)
	{
		_crowd = memory;
		_crowdParams = (params == null) ? CrowdRules.Params.defaults() : params;
	}

	/** See {@link ColdLifeShopping#addBoughtPotions}. */
	static void addBoughtPotions(ColdBot bot, Context context, long units)
	{
		ColdLifeShopping.addBoughtPotions(bot, context, units);
	}

	/** The share of what it earns that a bot will spend on healing potions. */
	public static final double POTION_SPEND_SHARE = 0.25;
	/** The most potions a bot carries (they weigh 5 each). */
	public static final long POTION_STOCK_MAX = 300L;

	/** See {@link ColdLifeShopping#pricesFor}. */
	public static SupplyPlanner.Prices pricesFor(ColdBot bot, Context context)
	{
		return ColdLifeShopping.pricesFor(bot, context);
	}

	/** See {@link ColdLifeShopping#potionCapFor}. */
	public static double potionCapFor(ColdBot bot, long price)
	{
		return ColdLifeShopping.potionCapFor(bot, price);
	}

	/** What the experience a kill gives is worth next to its adena, when a bot weighs potions against resting (1 = as much). */
	public static final double POTION_EXP_WEIGHT = 1.0;

	/** See {@link ColdLifeShopping#weighedPotions}. */
	public static double weighedPotions(ZoneCombat combat, ColdBot bot, String zone, int level, ZoneCombat.Stats stats, double skills, boolean blessed, double ceiling, double killCap)
	{
		return ColdLifeShopping.weighedPotions(combat, bot, zone, level, stats, skills, blessed, ceiling, killCap);
	}

	/** See {@link ColdLifeWorldActivities#huntsBeastFarm}. */
	public static boolean huntsBeastFarm(ColdBot bot, ZoneCatalog catalog)
	{
		return ColdLifeWorldActivities.huntsBeastFarm(bot, catalog);
	}

	/** See {@link ColdLifeWorldActivities#spicesToBuy}. */
	public static long spicesToBuy(ColdBot bot, Context context, long price)
	{
		return ColdLifeWorldActivities.spicesToBuy(bot, context, price);
	}

	/** See {@link ColdLifeShopping#potionCeiling}. */
	public static double potionCeiling(ColdBot bot, double flatHabit)
	{
		return ColdLifeShopping.potionCeiling(bot, flatHabit);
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
	static final double ZONE_SHARE = 0.5;

	/**
	 * @return what hunting a zone is worth this bot in net experience an hour, from the zone model: its kills a minute with the
	 *         gear it wears and the potions it has, the zone's experience per kill, less the experience its deaths cost (twice
	 *         the deaths without potions); NaN where the model does not know the zone, so the chooser falls back to level fit. Null
	 *         without a zone model
	 */
	static volatile GoalRoute.Params _goalRoute = GoalRoute.Params.defaults();
	static volatile int _gradeSaveLevels = 0;
	static volatile double _gradeSaveHours = 0.0; // GradeSaveHours: it saves for its next grade only what that much hunting earns (0 = any price, FPC-667)
	static volatile GearRules.Params _gearRules; // GearRules: null (the default) keeps the planner as before
	static volatile boolean _augments = true; // BotAugmentation: bots augment their weapon with a Life Stone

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
	static volatile boolean _noGradeSoulshots;
	static volatile int _noGradePotions = 5;

	/**
	 * @param soulshots whether a bot in no grade still buys soulshots (NoGradeSoulshots)
	 * @param potions the most potions a bot in no grade carries (NoGradePotionStock)
	 */
	public static void setNoGradeSupplies(boolean soulshots, int potions)
	{
		_noGradeSoulshots = soulshots;
		_noGradePotions = Math.max(0, potions);
	}

	/** @param hours GradeSaveHours: it holds back its next grade's piece only when its hunting earns what it lacks within this many hours (0 = any price) */
	public static void setGradeSaveHours(double hours)
	{
		_gradeSaveHours = Math.max(0.0, hours);
	}

	public static void setGoals(GoalRoute.Params route, int gradeSaveLevels)
	{
		_goalRoute = (route == null) ? GoalRoute.Params.defaults() : route;
		_gradeSaveLevels = Math.max(0, gradeSaveLevels);
	}

	/** Whether a kill pays less as the bot outlevels its monsters, as on the server (module.ini ExpLevelGap). */
	public static void setExpGap(boolean on)
	{
		ZoneCombat.setExpGap(on);
	}

	/** Cold sim 4.0's judge of a zone for a bot (set by the manager with ColdModel 4): its averaged-model score, NaN when the zone gives it nothing. */
	public interface ZoneJudge
	{
		/**
		 * @param bot the bot
		 * @param zone a zone
		 * @param others the other bots hunting there
		 * @param lossPerDeath the experience a death costs it
		 * @return [the zone's score (ColdJudge.Worth.score), kills an hour, adena an hour (ColdJudge.Worth.moneyScore)]; the score is 0 when the zone has monsters but none the bot can fight, NaN when it cannot be judged (no spawn data or no matchup table)
		 */
		double[] judge(ColdBot bot, Zone zone, int others, double lossPerDeath);
	}

	static volatile ZoneJudge _judge4;
	static volatile double _zoneMoneyWeight; // ZoneMoneyWeight: the share adena weighs for the greediest bot (0: experience only)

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

	static String describe(SupplyPlanner.Purchase bought, int tierAfter, boolean spiritshots)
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

	/** See {@link ColdLifeTravel#minutes}. */
	static String minutes(long ms)
	{
		return ColdLifeTravel.minutes(ms);
	}

	/** See {@link ColdLifeShopping#shopsOf}. */
	static Point shopsOf(Town town)
	{
		return ColdLifeShopping.shopsOf(town);
	}

	/** See {@link ColdLifeTravel#distanceToTown}. */
	public static double distanceToTown(Point here, Town town)
	{
		return ColdLifeTravel.distanceToTown(here, town);
	}

	/** See {@link ColdLifeTravel#usesEscape}. */
	static boolean usesEscape(ColdBot bot, Town town, Context context)
	{
		return ColdLifeTravel.usesEscape(bot, town, context);
	}

	/** See {@link ColdLifeCrafting#mammonDualSaving}. */
	static long mammonDualSaving(ColdBot bot, Context context)
	{
		return ColdLifeCrafting.mammonDualSaving(bot, context);
	}

	/** See {@link ColdLifeCrafting#dualBudget}. */
	static long dualBudget(ColdBot bot, Town town, Context context)
	{
		return ColdLifeCrafting.dualBudget(bot, town, context);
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

	/** See {@link ColdLifeCrafting#smithPlan}. */
	public static SmithPlan smithPlan(ColdBot bot, Town town, Context context, LivingGear.Smithing smithing, boolean now)
	{
		return ColdLifeCrafting.smithPlan(bot, town, context, smithing, now);
	}

	/** What a bot's town has for its blacksmith plans, looked up once per pass over the exchanges. */
	record SmithLook(List<LivingGear.Offer> sold, List<LivingGear.Offer> hers, List<LivingGear.Offer> orderable)
	{
		SmithLook(ColdBot bot, Town town, Context context, boolean now)
		{
			this(((context.gear() == null) || (town == null)) ? List.of() : context.gear().offers(town, bot.getId()), // the town's shops, and other players with GearTrade on
				((context.workshop() == null) || (context.gear() == null) || (town == null)) ? List.of() : context.workshop().gearOffers(bot.getId(), town.name(), context.gear().items()),
				(now || (context.gear() == null) || (town == null)) ? List.of() : context.gear().wishable(town, bot.getId()));
		}
	}

	/** See {@link ColdLifeCrafting#smithPlan}. */
	private static SmithPlan smithPlan(ColdBot bot, Town town, Context context, LivingGear.Smithing smithing, boolean now, SmithLook look, long ancientAdena)
	{
		return ColdLifeCrafting.smithPlan(bot, town, context, smithing, now, look, ancientAdena);
	}

	/** See {@link ColdLifeCrafting#cheapest}. */
	static LivingGear.Offer cheapest(List<LivingGear.Offer> offers, int itemId)
	{
		return ColdLifeCrafting.cheapest(offers, itemId);
	}

	/** See {@link ColdLifeCrafting#smithOffers}. */
	public static List<LivingGear.Offer> smithOffers(ColdBot bot, Town town, Context context, LivingGear.Fit fit, boolean now)
	{
		return ColdLifeCrafting.smithOffers(bot, town, context, fit, now);
	}

	/** See {@link ColdLifeCrafting#smithOffers}. */
	static List<LivingGear.Offer> smithOffers(ColdBot bot, Town town, Context context, LivingGear.Fit fit, boolean now, long ancientAdena)
	{
		return ColdLifeCrafting.smithOffers(bot, town, context, fit, now, ancientAdena);
	}

	/** See {@link ColdLifeCrafting#smithPlans}. */
	static List<SmithPlan> smithPlans(ColdBot bot, Town town, Context context, LivingGear.Fit fit, boolean now, long ancientAdena)
	{
		return ColdLifeCrafting.smithPlans(bot, town, context, fit, now, ancientAdena);
	}

	/** See {@link ColdLifeCrafting#partToOrder}. */
	static int partToOrder(ColdBot bot, Town town, Context context, int productId)
	{
		return ColdLifeCrafting.partToOrder(bot, town, context, productId);
	}

	/** See {@link ColdLifeCrafting#smithDual}. */
	public static boolean smithDual(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, long budget, List<DecisionLog.Event> events)
	{
		return ColdLifeCrafting.smithDual(bot, town, context, gear, fit, budget, events);
	}

	/** See {@link ColdLifeCrafting#smithPart}. */
	static boolean smithPart(ColdBot bot, Context context, LivingGear.Fit fit, int itemId)
	{
		return ColdLifeCrafting.smithPart(bot, context, fit, itemId);
	}

	/** See {@link ColdLifeCrafting#smithable}. */
	static boolean smithable(ColdBot bot, GearShop shop, LivingGear.Fit fit, Map<LivingGear.Slot, Integer> gear, LivingGear.Smithing smithing)
	{
		return ColdLifeCrafting.smithable(bot, shop, fit, gear, smithing);
	}

	/** See {@link ColdLifeWorldActivities#mammonOpen}. */
	static boolean mammonOpen(ColdBot bot, LivingGear.Smithing smithing)
	{
		return ColdLifeWorldActivities.mammonOpen(bot, smithing);
	}

	/**
	 * @return what a bot may buy in this town: only pieces it is allowed to wear, so a shop list can never put gear on a
	 *         bot that the gear filter keeps off players
	 */
	static List<LivingGear.Offer> offersIn(GearShop shop, Town town, long buyer)
	{
		return wearable(shop, shop.offers(town, buyer));
	}

	static List<LivingGear.Offer> wearable(GearShop shop, List<LivingGear.Offer> all)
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

	/** See {@link ColdLifeTravel#townFor}. */
	static Town townFor(ColdBot bot, Zone zone, ZoneCatalog catalog)
	{
		return ColdLifeTravel.townFor(bot, zone, catalog);
	}

	/** See {@link ColdLifeTravel#point}. */
	static Point point(ColdBot bot)
	{
		return ColdLifeTravel.point(bot);
	}

	/** See {@link ColdLifeTravel#moveTo}. */
	static void moveTo(ColdBot bot, Point point)
	{
		ColdLifeTravel.moveTo(bot, point);
	}
}
