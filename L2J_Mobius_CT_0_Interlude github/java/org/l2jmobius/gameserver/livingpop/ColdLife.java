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
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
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
	/** Where the materials are bought. */
	public static final String MATERIALS_TOWN = "Giran";
	/** The zone a Merchant crafts in. */
	public static final String CRAFT_ZONE = "Devil's Isle";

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
		 * @param itemId an item
		 * @return whether a bot may wear it when it drops
		 */
		boolean wearable(int itemId);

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
		 * @param itemId an item
		 * @return whether it is a weapon no bot may wear (an NPC weapon, or one no player can get), so a bot that bought
		 *         one before the gear filter caught it sells it on its next town visit
		 */
		default boolean notPlayerWeapon(int itemId)
		{
			return false;
		}
	}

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
	 * @param quests the quests bots take, or null when they take none
	 */
	public record Context(ZoneCatalog catalog, SupplyPlanner.Params supply, Params travel, PriceBook priceBook, Map<String, Integer> occupancy, Random random, ColdRisk.Params risk, IntToLongFunction expToNext, long[] classQuestMs, SkillBook skills, GearShop gear, ZoneCombat combat, Workshop workshop, Storage storage, Quests quests)
	{
		public Context(ZoneCatalog catalog, SupplyPlanner.Params supply, Params travel, PriceBook priceBook, Map<String, Integer> occupancy, Random random, ColdRisk.Params risk, IntToLongFunction expToNext, long[] classQuestMs, SkillBook skills, GearShop gear, ZoneCombat combat, Workshop workshop, Storage storage)
		{
			this(catalog, supply, travel, priceBook, occupancy, random, risk, expToNext, classQuestMs, skills, gear, combat, workshop, storage, null);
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
		 * Takes D or C shots a bot has outgrown back into the shop that sells them: the shots go onto the shop's shelf and the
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

	/** The price of a shot at the grocer when the shop sells it instead: too high to buy (a bot buys D and better shots only from the Merchant's shops). */
	private static final long NO_GROCER_SHOTS = Long.MAX_VALUE / 4L;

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
				bot.setLeg(null);
				bot.setActivity(HUNTING);
				events.add(new DecisionLog.Event(null, "Arrived at " + bot.getZone() + " and started hunting"));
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
			case RAIDING:
			{
				break; // the raid director ends the raid and sends the party home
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
		return (life.classQuestMs() != null) && ((bot.getQuest() != null) || ClassPath.due(bot.getClassId(), bot.getLevel()));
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

	private static void hunt(ColdBot bot, long now, long elapsedMs, Context context, List<DecisionLog.Event> events)
	{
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

		final Town town = townFor(bot, zone, catalog);
		refreshWish(bot, town, now, context);
		progressClassQuest(bot, now, context, events);
		String betterZone = null;
		String moveReason = null;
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
			}
			else if ((choice == null) && (zone != null) && (bot.getLevel() > zone.lastLevel()))
			{
				// Outleveled and too poor for any gatekeeper: a zone that fits on its own land is still a walk away.
				final ZoneChooser.Choice walk = ZoneChooser.walkFallback(situation(bot, zone, town, budget, now, context), catalog);
				if ((walk != null) && walk.zone().suits(bot.getLevel()) && !walk.zone().name().equals(zone.name()))
				{
					betterZone = walk.zone().name();
				}
			}
		}

		final SupplyPlanner.Prices prices = pricesFor(bot, context);
		// It plans with what it will have once its loot is sold, which it does first thing in town.
		final Needs needs = needsOf(bot, town, context, now);
		final String[] classErrand = needs.classErrand();
		final String[] skillErrand = needs.skillErrand();
		final String[] gearErrand = needs.gearErrand();
		final String[] craftErrand = needs.craftErrand();
		final String[] bagErrand = bagErrand(bot, context);
		final String[] arrowErrand = arrowErrand(bot, context);
		final GoalPlanner.View view = new GoalPlanner.View(bot.getLevel(), purse(bot), bot.getPotions(), bot.getSoulshots(), bot.getEscapes(), bot.getGearTier(), bot.isRewardClaimed(), (zone == null) ? null : zone.name(), (zone == null) ? 0 : zone.minLevel(), (zone == null) ? 0 : zone.maxLevel(), betterZone, classErrand[0], classErrand[1], skillErrand[0], skillErrand[1], gearErrand[0], gearErrand[1], gearErrand[2], (zone == null) ? 0 : zone.lastLevel(), craftErrand[0], craftErrand[1], bagErrand[0], bagErrand[1], arrowErrand[0], arrowErrand[1], (arrowErrand[0] != null) && ((bot.getArrows() == 0L) || (bot.getArrowItem() != arrowFor(bot, context))), moveReason);
		final GoalPlanner.Plan alone = GoalPlanner.plan(view, prices, supplyFor(bot, context), LivingSupplies.isMystic(bot.getClassId()));
		final GoalPlanner.Plan plan = (bot.getParty() != 0L) ? GoalPlanner.inParty(alone) : alone; // routine errands wait while it hunts with a party
		bot.setGoal(goalLabel(plan.chosen().goal()));
		events.add(new DecisionLog.Event(planKey(plan), GoalPlanner.describe(plan)));

		if ((plan.chosen().goal() == GoalPlanner.Goal.HUNT) || (town == null))
		{
			return;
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
			final TravelLeg walk = TravelLeg.walk(from, shops, now, context.travel().moveSpeed());
			bot.setActivity(WALKING_TO_TOWN);
			bot.setLeg(walk);
			events.add(new DecisionLog.Event(null, ((bot.getEscapes() > 0) ? (town.name() + " is close, so walks there") : ("Has no Scroll of Escape, so walks to " + town.name())) + " (about " + minutes(walk.durationMs()) + ")"));
		}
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
		final Town town = townFor(bot, zone, context.catalog());
		if (town == null)
		{
			return false;
		}

		final long lost = deathExpLoss(bot, context);
		bot.setExpIntoLevel(bot.getExpIntoLevel() - lost);
		bot.setDeaths(bot.getDeaths() + 1);
		final ColdRisk.State after = ColdRisk.died(bot.getRisk(), zone.name(), now, risk);
		final boolean avoidsNow = after.avoids(zone.name(), now) && !bot.getRisk().avoids(zone.name(), now);
		bot.setRisk(after);

		final String why = danger.reasons().isEmpty() ? "" : (" (" + String.join(", ", danger.reasons()) + ")");
		events.add(new DecisionLog.Event(null, "Died in " + zone.name() + why + " and lost " + DecisionLog.num(lost) + " exp. Went back to " + town.name() + " to recover" + (avoidsNow ? "" : (". Wary of " + zone.name() + " now: picks another zone that fits if there is one"))));
		if (avoidsNow)
		{
			events.add(new DecisionLog.Event(null, "Died twice in " + zone.name() + ": stays away from it for " + minutes(risk.avoidMs()) + " and picks easier zones meanwhile"));
		}
		moveTo(bot, town.arrival());
		bot.setTown(town.name());
		bot.setActivity(DEAD);
		bot.setLeg(TravelLeg.stay(town.arrival(), now, risk.recoverMs()));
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
		final SupplyPlanner.Prices prices = new SupplyPlanner.Prices(listed.potion(), buysShotsInShops(bot, context) ? NO_GROCER_SHOTS : listed.soulshot(), listed.escape(), NO_GROCER_SHOTS);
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
		final SupplyPlanner.Prices prices = new SupplyPlanner.Prices(listed.potion(), buysShotsInShops(bot, context) ? NO_GROCER_SHOTS : listed.soulshot(), listed.escape(), NO_GROCER_SHOTS);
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

	static void wipedInRaid(ColdBot bot, String bossName, Context context, List<DecisionLog.Event> events)
	{
		final long lost = deathExpLoss(bot, context);
		bot.setExpIntoLevel(bot.getExpIntoLevel() - lost);
		bot.setDeaths(bot.getDeaths() + 1);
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
		events.add(new DecisionLog.Event(null, "Died fighting " + bossName + " and lost " + DecisionLog.num(lost) + " exp. Recovers in " + town.name()));
		moveTo(bot, town.arrival());
		bot.setTown(town.name());
		bot.setActivity(DEAD);
		bot.setLeg(TravelLeg.stay(town.arrival(), now, context.risk().recoverMs()));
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
		bot.setDeaths(bot.getDeaths() + 1);
		final ColdRisk.State after = ColdRisk.died(bot.getRisk(), zone, now, risk);
		final boolean avoidsNow = (zone != null) && after.avoids(zone, now) && !bot.getRisk().avoids(zone, now);
		bot.setRisk(after);
		events.add(new DecisionLog.Event(null, "Died" + ((zone == null) ? "" : (" in " + zone)) + " while hot and went back to " + town.name() + " to recover"));
		if (avoidsNow)
		{
			events.add(new DecisionLog.Event(null, "Died twice in " + zone + ": stays away from it for " + minutes(risk.avoidMs()) + " and picks easier zones meanwhile"));
		}
		moveTo(bot, where);
		bot.setTown(town.name());
		bot.setActivity(DEAD);
		bot.setLeg(TravelLeg.stay(where, now, risk.recoverMs()));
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

		// Quests given here: hand in what is ready and take new ones, before the shopping (a reward may be potions or shots).
		townQuests(bot, town, context, events);
		couponWeapons(bot, town, context, events);

		// Sell the loot gathered while hunting, then shop at the grocer with the proceeds.
		sellItems(bot, town, context, events);
		sellOldShots(bot, town, context, events);
		sellOldArrows(bot, town, context, events);

		// Its class change comes before any shopping, and what it buys cannot eat the money for the way to the class master:
		// the fees of the whole route stay in the purse and only the rest buys supplies, potions on the way.
		final long hold = classTripHold(bot, town, context);
		if (hold > 0L)
		{
			shopAtGrocer(bot, town, context, events, hold);
		}
		if (visitClassMaster(bot, town, now, context, events))
		{
			return;
		}
		if (hold <= 0L)
		{
			shopAtGrocer(bot, town, context, events, 0L);
		}

		// D and better shots come from the Merchant's shops, in Gludio (D) and Giran (C).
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

		// Gear, piece by piece, with what is left after supplies.
		shopGear(bot, town, context, events, now);
		sellOldShots(bot, town, context, events); // a weapon bought just now may have made its shots useless
		if (sellOldArrows(bot, town, context, events)) // and a new bow its arrows
		{
			buyArrows(bot, town, context, events, 0L);
		}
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
		if ((travel.afkChancePercent() > 0) && (context.random().nextInt(100) < travel.afkChancePercent()))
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
		// The grocer does not sell D and better shots: those come from the Merchant's shops.
		final SupplyPlanner.Prices prices = buysShotsInShops(bot, context) ? new SupplyPlanner.Prices(listed.potion(), NO_GROCER_SHOTS, listed.escape(), listed.nextTier()) : listed;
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
			events.add(new DecisionLog.Event(null, "Shopped in " + town.name() + ": " + describe(bought, bot.getGearTier(), LivingSupplies.isMystic(bot.getClassId())) + " for " + DecisionLog.num(bought.cost()) + " adena (keeps " + DecisionLog.num(SupplyPlanner.reserve(bot.getLevel(), spendable, supply)) + " in reserve" + ((hold > 0L) ? (" and " + DecisionLog.num(hold) + " for the way to its class master") : "") + ")"));
		}
		else
		{
			events.add(new DecisionLog.Event(null, "Nothing it can afford in " + town.name() + " right now"));
		}
		buyArrows(bot, town, context, events, hold);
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
		final int current = (shop != null) ? shop.shotFor(bot) : LivingSupplies.shotIdForGrade(bot.getClassId(), gradesOf(bot, context.gear(), context.supply().gearTierLevelStep())[0], false);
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
		final long count = Math.min(want, spendable / price);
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
	 *         cannot afford a quarter of a batch after its reserve), or null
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
		final long affordable = spendable / price;
		final String blocker = (affordable >= (batch / 4)) ? null : "it could only buy " + DecisionLog.num(affordable) + " (" + DecisionLog.num(price) + " each, it can spend " + DecisionLog.num(spendable) + ")";
		return new String[]
		{
			"Arrows low (" + DecisionLog.num(held) + " of " + DecisionLog.num(batch) + ")",
			blocker
		};
	}

	/** @return whether this bot fires shots only the Merchant makes (D grade and better) */
	private static boolean buysShotsInShops(ColdBot bot, Context context)
	{
		final Workshop shop = context.workshop();
		if (shop == null)
		{
			return false;
		}
		final int shot = shop.shotFor(bot);
		return (ShotCrafting.byShot(shot) != null) && shop.suppliesShot(shot);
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

	/**
	 * A crafter does its town business and crafting trips cold, so a player walking up to it cannot break a trip in the
	 * middle. It is only a live character while it hunts or walks to its hunting zone.
	 * @param bot a bot
	 * @param context the life context
	 * @return whether the bot has to be cold now
	 */
	public static boolean staysCold(ColdBot bot, Context context)
	{
		if (RAIDING.equals(bot.getActivity()))
		{
			return true; // a raid party is cold from gathering to the last drop
		}
		if (tradeOf(bot, context) == null)
		{
			return false;
		}
		final String activity = bot.getActivity();
		return !isHunting(activity) && !TO_ZONE.equals(activity);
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
		final Zone isle = context.catalog().zone(CRAFT_ZONE);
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

	/** @return the D and C crystals in its bag it may put into shots (it made them by crystallizing gear) */
	private static Map<Integer, Long> ownCrystals(ColdBot bot, Context context)
	{
		if ((context.storage() == null) || bot.getItems().isEmpty())
		{
			return Map.of();
		}
		final Map<Integer, Long> held = bot.getItems().held();
		final Map<Integer, Long> own = new HashMap<>();
		for (int grade = 1; grade <= 2; grade++)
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
			final String holder = (bot.getAdena() >= (price + reserve)) ? shop.recipeTown(learn.recipeItemId(), town.name()) : null;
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

		final Zone isle = context.catalog().zone(CRAFT_ZONE);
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
			if (!ClassPath.due(bot.getClassId(), bot.getLevel()))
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
	}

	/**
	 * Quests in town: hands in what is ready and was given here (a quest paid per item also hands in what it has when the
	 * bot has outgrown it), gives up what it has outgrown, then takes the best quests this town offers up to its limit.
	 * Called on every town visit, before the shopping, so a reward of potions or shots means less to buy.
	 */
	static void townQuests(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final Quests quests = context.quests();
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
		final Quests quests = context.quests();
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
		final QuestBook book = context.quests().book();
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
		final Storage storage = context.storage();
		final String gift = ((adena > 0L) ? (DecisionLog.num(adena) + " adena") : "") + (used.isEmpty() ? "" : (((adena > 0L) ? ", " : "") + String.join(", ", used)));
		final String things = bag.isEmpty() && pieces.isEmpty() ? "" : (" and " + ((storage == null) ? (bag.size() + pieces.size()) + " items" : describe(merge(bag, pieces), storage)));
		events.add(new DecisionLog.Event(null, "Handed in " + quest.name() + " in " + town.name() + ": " + (gift.isEmpty() ? "" : gift) + things + ((handIn.exp() > 0L) ? (", " + DecisionLog.num(handIn.exp()) + " exp") : "")));
		if (!pieces.isEmpty())
		{
			bot.setLoot(Math.min(ColdEconomy.MAX_ADENA, bot.getLoot() + findDrops(bot, pieces, context, events)));
		}
		if (!bag.isEmpty())
		{
			pickUp(bot, bag, context, events);
		}
		addQuestExp(bot, handIn.exp(), context, events);
		if (handIn.sp() > 0L)
		{
			bot.setSp(Math.min(ColdEconomy.MAX_ADENA, bot.getSp() + handIn.sp()));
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
			if (zone.isStarter() ? (!zone.starterRace().equals(bot.getRace()) || (bot.getLevel() > zone.maxLevel())) : ((bot.getLevel() < (zone.minLevel() - 3)) || (bot.getLevel() > zone.lastLevel())))
			{
				continue;
			}
			if (questMeets(zone, targets, context.quests().book()))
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
		final Quests quests = context.quests();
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
		final Quests quests = context.quests();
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
		final ZoneCatalog.Route route = context.catalog().masterRoute(script, town);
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
		if (mayRun(what) && (context.catalog().walkableMasterTown(script, town) != null))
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
		return SkillPlanner.learn(context.skills().tree(bot.getClassId()), SkillPlanner.decode(bot.getSkills()), bot.getLevel(), bot.getSp(), budget);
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
		final SkillPlanner.Lesson lesson = SkillPlanner.learn(context.skills().tree(bot.getClassId()), known, bot.getLevel(), bot.getSp(), trainingBudget(bot, bot.getAdena(), context));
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
		final boolean free = freeTeleport(bot, context);
		if ((route != null) && (route.first() != town) && (free || ((route.fee() + context.supply().reserveFloor()) <= bot.getAdena())))
		{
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
		final Town walkTo = mayRun(what) ? context.catalog().walkableMasterTown(script, town) : null;
		if ((walkTo != null) && (walkTo != town))
		{
			// Too poor for the way (or no gatekeeper goes there): it runs, as a player with no money would.
			final Point from = point(bot);
			final TravelLeg walk = TravelLeg.walk(from, shopsOf(walkTo), now, context.travel().moveSpeed());
			bot.setTown(walkTo.name());
			bot.setActivity(WALKING_TO_TOWN);
			bot.setLeg(walk);
			events.add(new DecisionLog.Event(null, ((route == null) ? ("No gatekeeper reaches a " + what) : ("Cannot afford the gatekeepers (" + DecisionLog.num(route.fee()) + " adena)")) + ", so runs to the " + what + " in " + walkTo.name() + " (about " + minutes(walk.durationMs()) + ")"));
			return true;
		}
		events.add(new DecisionLog.Event((route == null) ? ("nomaster-" + script) : ("masterfee-" + route.last().name()), (route == null) ? ("No " + what + " it can reach from " + town.name()) : ("Cannot afford the gatekeepers to the " + what + " in " + route.last().name() + " yet")));
		return false;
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
		bot.setClassId(quest.target());
		bot.setQuest(null);
		events.add(new DecisionLog.Event(null, "Became a " + ClassPath.name(quest.target()) + " at the class master in " + where));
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
		final Zone current = catalog.zone(bot.getZone());
		final long budget = SupplyPlanner.spendable(bot.getAdena(), context.supply().reserveFloor());
		final ZoneChooser.Situation situation = situation(bot, current, town, budget, now, context);
		ZoneChooser.Choice choice = ZoneChooser.choose(situation, catalog, context.random());
		if ((choice == null) && (current != null))
		{
			// Nothing better it can afford: go back to where it was, even if it no longer fits perfectly.
			final ZoneChooser.Choice back = ZoneChooser.route(current, town, catalog, situation.freeTeleport());
			// Not to a zone it has outgrown: a fitting zone on foot comes first (below), and the old one is the last resort.
			final boolean outgrown = bot.getLevel() > current.lastLevel();
			if ((back != null) && !outgrown && (back.fee() <= bot.getAdena()) && !situation.cannotReturnFrom(current, catalog))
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
			if ((back != null) && (back.fee() <= bot.getAdena()) && !situation.cannotReturnFrom(current, catalog))
			{
				choice = back;
			}
		}
		if (choice == null)
		{
			bot.setActivity(IN_TOWN);
			bot.setLeg(TravelLeg.stay(point(bot), now, context.travel().retryMs()));
			events.add(new DecisionLog.Event("stuck-" + town.name(), "Cannot afford the way to a zone that fits from " + town.name() + " yet. Waits in town"));
			return;
		}

		bot.setAdena(Math.max(0L, bot.getAdena() - choice.fee()));
		EconomyLedger.get().money(EconomyLedger.Flow.TELEPORTS, bot, town.name(), choice.fee());
		final Zone zone = choice.zone();
		final Point spot = zone.spots().get(context.random().nextInt(zone.spots().size()));
		final String change = ((current == null) || !current.name().equals(zone.name())) ? "Moving on to " : "Back to ";
		final Point start;
		switch (choice.way())
		{
			case GATEKEEPER:
			{
				start = choice.arrival();
				events.add(new DecisionLog.Event(null, change + zone.name() + " (levels " + zone.minLevel() + " to " + zone.maxLevel() + ")" + ((choice.fee() > 0) ? (". Paid the " + town.name() + " gatekeeper " + DecisionLog.num(choice.fee()) + " adena") : (" by the " + town.name() + " gatekeeper, free at its level"))));
				break;
			}
			case HOP:
			{
				start = choice.arrival();
				events.add(new DecisionLog.Event(null, change + zone.name() + " (levels " + zone.minLevel() + " to " + zone.maxLevel() + ") by gatekeeper through " + choice.viaTown() + ((choice.fee() > 0) ? (", " + DecisionLog.num(choice.fee()) + " adena in fees") : ", free at its level")));
				break;
			}
			default:
			{
				start = point(bot); // sets off on foot from where it finished its errands
				events.add(new DecisionLog.Event(null, change + zone.name() + " (levels " + zone.minLevel() + " to " + zone.maxLevel() + ") on foot" + (broke ? ", as it cannot afford a gatekeeper" : "")));
				break;
			}
		}
		moveTo(bot, start);
		countMove(context.occupancy(), bot.getZone(), zone.name());
		bot.setZone(zone.name());
		bot.setTown(null);
		bot.setActivity(TO_ZONE);
		bot.setLeg(TravelLeg.walk(start, spot, now, context.travel().moveSpeed()));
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
	private static boolean freeTeleport(ColdBot bot, Context context)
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

	private static String[] gearErrand(ColdBot bot, Town town, Context context)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || (town == null))
		{
			return new String[3];
		}
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		final Workshop made = context.workshop();
		final GearOrders.Order order = ((made == null) || (made.gearParams() == null) || isMerchant(bot)) ? null : made.gearOrder(bot.getId());
		if ((order != null) && (order.state() == GearOrders.State.READY) && (order.due() <= rawUpgradeBudget(bot, purse(bot), context)))
		{
			final LivingGear.Piece piece = shop.items().piece(order.productId());
			return new String[]
			{
				"Its " + ((piece == null) ? ("item " + order.productId()) : piece.name()) + " is ready: meets " + made.crafterName(order.crafter()) + " in " + order.town() + " for " + DecisionLog.num(order.due()) + " adena",
				null,
				"gear-" + order.productId()
			};
		}
		final List<LivingGear.Offer> offers = offersIn(shop, town);
		// What it will have for gear in town: its purse once the loot is sold, less the supplies it buys first (counting
		// the Scroll of Escape the trip itself uses, when it uses one rather than walking).
		final SupplyPlanner.Params supply = supplyFor(bot, context);
		final SupplyPlanner.Prices prices = pricesFor(bot, context);
		final long escapesLeft = usesEscape(bot, town, context) ? (bot.getEscapes() - 1) : bot.getEscapes();
		final SupplyPlanner.Purchase supplies = SupplyPlanner.shop(bot.getLevel(), purse(bot), Math.max(0L, escapesLeft), bot.getPotions(), bot.getSoulshots(), bot.getGearTier(), bot.isRewardClaimed(), prices, supply);
		final long adena = Math.max(0L, purse(bot) - supplies.cost());
		final long full = upgradeBudget(bot, adena, context);
		// A few levels before its next grade it holds back the price of that grade's piece: no gear bought now eats it.
		final LivingGear.Change ahead = nextGradeWish(bot, shop, offers);
		bot.setGradeReserve((ahead == null) ? 0L : ahead.price());
		final long budget = Math.max(0L, full - bot.getGradeReserve());
		final GearPlanner.Valuation value = gearValue(bot, context);
		final List<LivingGear.Change> affordable = shopPieces(bot, context, gearOf(bot), fit, budget, offers, shop.items(), Set.of());
		// Filling an empty slot is always an upgrade, so on its own it is only worth the trip for a piece that costs more
		// than the trip itself (a cheap no-grade ring waits for a visit made for something else).
		final long tripCost = EMPTY_SLOT_TRIP_MIN + (usesEscape(bot, town, context) ? prices.escape() : 0L) + feeBack(bot, town, context);
		for (LivingGear.Change change : affordable)
		{
			if (!change.removed().isEmpty() || (change.price() >= tripCost))
			{
				bot.setSaving(null, 0L);
				return new String[]
				{
					"Can afford a better " + change.slot().label() + ": " + change.piece().name() + " for " + DecisionLog.num(change.price()) + " adena",
					null,
					"gear-" + change.piece().itemId()
				};
			}
		}
		if (!affordable.isEmpty())
		{
			saveForGrade(bot, ahead, full);
			return new String[3]; // only small pieces it can afford: it buys them on its next visit, no trip of their own
		}
		final LivingGear.Change wish = wishOf(gearOf(bot), fit, bot.getLevel(), offers, shop.items(), value, (value == null) ? 0.0 : gearHorizon(bot, context));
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
			return null;
		}
		final LivingGear.Change wish = LivingGear.wish(gearOf(bot), fitOf(shop, bot.getClassId(), bot.getId(), next), next, offers, shop.items());
		return ((wish == null) || (wish.piece().grade() < LivingGear.allowedGrade(next))) ? null : wish;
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
	 * What a bot buys with this money. First the gear milestone (FPC-354): a weapon or armor slot below the grade its level
	 * allows is filled with the cheapest piece of that grade, or a D bridge, it can afford ({@link LivingGear#fillGaps}). While
	 * a gap is left that it cannot afford yet, it buys nothing else and saves for it. Once the milestone is met, the pieces that
	 * earn their price back soonest ({@link GearPlanner}), then, with what is left, any other good upgrade it can afford by the
	 * stat rule (FPC-351). Without a valuation, the stat rule after the milestone.
	 * @param gear what it wears; updated in place
	 * @return what it bought, in order
	 */
	private static List<LivingGear.Change> shopPieces(ColdBot bot, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, long budget, List<LivingGear.Offer> offers, LivingGear.Items items, Set<LivingGear.Slot> locked)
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
	private static LivingGear.Change wishOf(Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, int level, List<LivingGear.Offer> offers, LivingGear.Items items, GearPlanner.Valuation value, double horizon)
	{
		final LivingGear.Change gap = LivingGear.gapWish(gear, fit, level, offers, items, Set.of());
		if (gap != null)
		{
			return gap; // the gear milestone comes first (FPC-354)
		}
		if (value == null)
		{
			return LivingGear.wish(gear, fit, level, offers, items);
		}
		final GearPlanner.Pick pick = GearPlanner.wish(gear, fit, level, offers, items, value, horizon);
		return (pick == null) ? LivingGear.wish(gear, fit, level, offers, items) : pick.change(); // nothing pays back: the first good upgrade by the stat rule, as it buys then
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
		final LivingGear.Change wish = wishOf(gear, fit, bot.getLevel(), offersIn(shop, town), shop.items(), gearValue(bot, context), gearHorizon(bot, context));
		if (wish == null)
		{
			workshop.gearClear(bot.getId());
			return;
		}
		workshop.gearWish(bot.getId(), bot.getLevel(), wish.piece().itemId(), upgradeBudget(bot, bot.getAdena(), context), now);
	}

	/**
	 * The Merchant has made a hunter's piece and parked it in Gludio (D) or Giran (C and better): the hunter goes there to
	 * meet her and trade, paying the gatekeeper as for any trip, if it can still pay what it owes.
	 * @return whether it set off
	 */
	private static boolean shopForCraftedGear(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		final Workshop workshop = context.workshop();
		if ((workshop == null) || (workshop.gearParams() == null) || isMerchant(bot))
		{
			return false;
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

	/**
	 * Buys gear piece by piece on a town visit (see {@link LivingGear#shop}) and sells what it replaces.
	 */
	private static void shopGear(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events, long now)
	{
		final GearShop shop = context.gear();
		if (shop == null)
		{
			return;
		}
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		final Integer weapon = gear.get(LivingGear.Slot.WEAPON);
		final int minutes = (weapon == null) ? 0 : shop.shadowMinutes(weapon);
		if ((minutes > 0) && (bot.getShoppedAt() > 0) && LivingGear.wornOut(bot.getId(), now, now - bot.getShoppedAt(), minutes))
		{
			final LivingGear.Piece worn = shop.items().piece(weapon);
			gear.remove(LivingGear.Slot.WEAPON);
			setGear(bot, gear, shop);
			events.add(new DecisionLog.Event(null, "Its " + ((worn == null) ? "shadow weapon" : worn.name()) + " wore out"));
		}
		long adena = bot.getAdena();
		final Workshop workshop = context.workshop();
		final List<String> old = new ArrayList<>();
		final List<String> broke = new ArrayList<>();
		final List<String> shared = new ArrayList<>();
		long sold = 0;
		final Integer held = gear.get(LivingGear.Slot.WEAPON);
		if ((held != null) && shop.notPlayerWeapon(held))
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
		// The old pieces are sold in the same visit, so their money can buy the next piece now rather than pull it back to
		// town a minute later: shop again with it until nothing more is affordable.
		for (int pass = 0; pass < GEAR_SHOP_PASSES; pass++)
		{
			final long cash = Math.min(ColdEconomy.MAX_ADENA, adena + sold);
			// In the town where its piece waits, its own money for the piece is free to spend; anywhere else it stays spoken for.
			final GearOrders.Order mine = (workshop == null) ? null : workshop.gearOrder(bot.getId());
			final boolean paying = (mine != null) && (mine.state() == GearOrders.State.READY) && town.name().equals(mine.town());
			final List<LivingGear.Offer> offers = withCrafted(offersIn(shop, town), bot, workshop, town, shop);
			// Worked out again here, at the level it has now: on reaching the grade the reserve is free to spend on it.
			final LivingGear.Change ahead = nextGradeWish(bot, shop, offers);
			bot.setGradeReserve((ahead == null) ? 0L : ahead.price());
			final long budget = Math.max(0L, (paying ? rawUpgradeBudget(bot, cash, context) : upgradeBudget(bot, cash, context)) - bot.getGradeReserve());
			final List<LivingGear.Change> bought = shopPieces(bot, context, gear, fit, budget, offers, shop.items(), locked);
			if (bought.isEmpty())
			{
				break;
			}
			for (LivingGear.Change change : bought)
			{
				adena -= change.price();
				locked.add(change.slot());
				if (workshop != null)
				{
					workshop.gearTrade(bot.getId(), town.name(), change.piece().itemId(), change.price()); // her piece for this hunter: it changes hands and she is paid what it owed
				}
				events.add(new DecisionLog.Event(null, "Bought " + LivingGear.describe(change, fit) + (change.shop() ? (" in " + town.name()) : " from another player") + " for " + DecisionLog.num(change.price()) + " adena"));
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
						old.add(piece.name());
						sold += piece.sellPrice();
						EconomyLedger.get().move(EconomyLedger.Move.VENDORED, town.name(), itemId, 1L, piece.sellPrice());
					}
				}
			}
		}
		wishFor(bot, town, context, gear, fit, now);
		if (!broke.isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Crystallized its old " + String.join(", ", broke) + ": worth more as crystals than sold to the vendor"));
		}
		if (!shared.isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Put its old " + String.join(", ", shared) + " in the clan warehouse for a clanmate"));
		}
		if (old.isEmpty() && (adena == bot.getAdena()))
		{
			return;
		}
		if (!old.isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Sold its old " + String.join(", ", old) + " for " + DecisionLog.num(sold) + " adena"));
		}
		EconomyLedger.get().money(EconomyLedger.Flow.GEAR, bot, town.name(), bot.getAdena() - adena);
		EconomyLedger.get().money(EconomyLedger.Flow.VENDOR_SALES, bot, town.name(), sold);
		bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, Math.max(0L, adena + sold)));
		setGear(bot, gear, shop);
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
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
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
		final List<LivingGear.Change> worn = LivingGear.wearDrops(gear, pieces, fit, bot.getLevel(), items);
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
		if (bot.getClanId() != 0L)
		{
			for (int clanItem : ClanRules.CLAN_ITEMS)
			{
				final long held1 = held.getOrDefault(clanItem, 0L);
				if (held1 > 0L)
				{
					keep.put(clanItem, held1); // never sold: the clan's director hands it to the clan warehouse for a level-up
				}
			}
		}
		final GearShop shop = context.gear();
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
		if (forClan)
		{
			ClanHooks.clanKeeps(bot, context, held, keep);
		} // a living clan's member keeps a piece a clanmate would wear and the materials its clan's craft needs
		return keep;
	}

	/**
	 * Living clans (Phase 3): the piece a bot would wish for now in the shops of its nearest town, the gear milestone first, as it
	 * would save up for it.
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
		return wishOf(gearOf(bot), fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel()), bot.getLevel(), offersIn(shop, town), shop.items(), gearValue(bot, context), gearHorizon(bot, context));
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
		for (Map.Entry<Integer, Long> entry : visit.sold().entrySet())
		{
			final long unit = Math.max(0L, catalog.vendorPrice(entry.getKey()));
			final long adena = Math.min(ColdEconomy.MAX_ADENA, unit * entry.getValue());
			vendored = Math.min(ColdEconomy.MAX_ADENA, vendored + adena);
			EconomyLedger.get().move(EconomyLedger.Move.VENDORED, town.name(), entry.getKey(), entry.getValue(), adena);
		}
		if (vendored > 0)
		{
			EconomyLedger.get().money(EconomyLedger.Flow.LOOT_SALES, bot, town.name(), vendored);
			bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + vendored));
		}
		paid += vendored;
		if (!visit.sold().isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Sold " + describe(visit.sold(), storage) + " to the vendor in " + town.name() + " for " + DecisionLog.num(paid - traded) + " adena"));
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
		final Storage storage = context.storage();
		final Crystallizer.Items items = (storage == null) ? null : storage.crystalItems();
		final int grade = Crystallizer.grade(bot.getClassId(), bot.getLevel());
		final Crystallizer.Yield yield = (items == null) ? null : items.yield(itemId);
		if ((yield == null) || (grade < yield.grade()) || items.isProtected(itemId))
		{
			return false;
		}
		final BotItems.Market market = storage.market(bot, town.name());
		final int crystal = yield.crystalItem();
		final long value = ((market != null) && (market.room(crystal) > 0L)) ? storage.traderPrice(crystal) : storage.catalog().vendorPrice(crystal);
		if (!Crystallizer.worthIt(yield, sellPrice, value))
		{
			return false;
		}
		bot.getItems().takeIn(crystal, yield.crystals());
		EconomyLedger.get().move(EconomyLedger.Move.CRYSTALLIZED, town.name(), itemId, 1L, 0L);
		EconomyLedger.get().move(EconomyLedger.Move.CRYSTALS_MADE, town.name(), crystal, yield.crystals(), 0L);
		return true;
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
		final List<LivingGear.Change> worn = LivingGear.wearDrops(gearOf(bot), List.of(piece), fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel()), bot.getLevel(), shop.items());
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
		final List<LivingGear.Change> worn = LivingGear.wearDrops(gear, List.of(items.piece(itemId)), fit, bot.getLevel(), items);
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
		for (Map.Entry<Integer, Long> entry : bot.getItems().held().entrySet())
		{
			final LivingGear.Piece piece = shop.wearable(entry.getKey()) ? items.piece(entry.getKey()) : null;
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
		final List<LivingGear.Change> worn = LivingGear.wearDrops(gear, pieces, fit, bot.getLevel(), items);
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
		final double attack = (weapon == null) ? 4.0 : (mage ? weapon.mAtk() : weapon.pAtk());
		final LivingGear.Piece chest = piece(gear, LivingGear.Slot.CHEST, items);
		double pDef = 4.0;
		pDef += (chest != null) ? chest.pDef() : (mystic ? 15 : 31);
		final boolean fullBody = (chest != null) && chest.fullBody();
		final LivingGear.Piece legs = piece(gear, LivingGear.Slot.LEGS, items);
		pDef += fullBody ? 0.0 : ((legs != null) ? legs.pDef() : (mystic ? 8 : 18));
		pDef += slotDef(gear, LivingGear.Slot.HEAD, items, 12);
		pDef += slotDef(gear, LivingGear.Slot.GLOVES, items, 8);
		pDef += slotDef(gear, LivingGear.Slot.FEET, items, 7);
		final LivingGear.Piece shield = piece(gear, LivingGear.Slot.SHIELD, items);
		pDef += (shield != null) ? shield.pDef() : 0.0;
		double mDef = 0.0;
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
		final SupplyPlanner.Params supply = context.supply().withPotionStock(potionStockOf(bot, context.supply())).withKillsPerMinute(bot.getKillRate()); // its own kill rate, as the zone model last gave it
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
		final boolean avoiding = risk.avoiding(now);
		final int level = avoiding ? Math.max(1, bot.getLevel() - ColdRisk.AVOID_LEVEL_PENALTY) : bot.getLevel();
		final ColdRisk.Params riskParams = context.risk();
		final String wary = (!avoiding && (riskParams != null) && (risk.deathZone() != null) && (risk.zoneDeaths() > 0) && ((now - risk.lastDeathAt()) < riskParams.avoidMs())) ? risk.deathZone() : null;
		return new ZoneChooser.Situation(level, bot.getRace(), current, town, budget, occupancy, context.travel().zoneCapacity(), avoiding ? risk.avoidZone() : null, freeTeleport(bot, context), bot.getEscapes() > 0, wary, zoneWorth(bot, occupancy, context));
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
	static double gearHorizon(ColdBot bot, Context context)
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
		final double kills = Math.max(0.3, Math.min(combat.killsPerMinute(bot.getZone(), bot.getClassId(), level, stats, 1.0, 1.0, false, Math.max(0.0, bot.getPotionRate())), combat.respawnCap(bot.getZone(), 1, ZONE_SHARE)));
		final double rate = combat.deathsPerHour(bot.getZone(), bot.getClassId(), level, stats);
		final double deaths = (rate >= 0.0) ? ColdRisk.fromRate(rate, bot.getPotions()).deathsPerHour() : 0.0;
		final double lossPerDeath = (ColdRisk.expLossPercent(level) / 100.0) * context.expToNext().applyAsLong(level);
		final double perHour = (kills * 60.0 * combat.expPerKill(bot.getZone())) - (deaths * lossPerDeath);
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
		final double expPerKill = combat.expPerKill(bot.getZone());
		if ((expPerKill <= 0.0) || (bot.getKillRate() <= 0.0) || (bot.getIncomeRate() <= 0.0))
		{
			return null;
		}
		final String zone = bot.getZone();
		final int level = bot.getLevel();
		final double adenaPerKill = bot.getIncomeRate() / (bot.getKillRate() * 60.0);
		final double perExp = (adenaPerKill * POTION_EXP_WEIGHT) / expPerKill; // what one experience point is worth in adena
		final double lossPerDeath = (ColdRisk.expLossPercent(level) / 100.0) * context.expToNext().applyAsLong(level);
		final double potions = Math.max(0.0, bot.getPotionRate());
		final Map<String, Integer> occupancy = context.occupancy();
		final double cap = combat.respawnCap(zone, Math.max(1, (occupancy == null) ? 0 : occupancy.getOrDefault(zone, 0)), ZONE_SHARE); // the count already holds the bot itself
		return gear ->
		{
			final ZoneCombat.Stats stats = statsOf(bot, gear, shop, combat);
			final double kills = Math.max(0.3, Math.min(combat.killsPerMinute(zone, bot.getClassId(), level, stats, 1.0, 1.0, false, potions), cap));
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
	private static volatile int _expGap;
	private static volatile GoalRoute.Params _goalRoute = GoalRoute.Params.defaults();
	private static volatile int _gradeSaveLevels = 0;

	/**
	 * @param route when a hunter farms adena for what it saves up for instead of leveling (FarmForGoals and its tuning)
	 * @param gradeSaveLevels how many levels before its next grade a hunter holds back the price of that grade's piece from
	 *            other gear (GradeSaveLevels, 0 = never)
	 */
	public static void setGoals(GoalRoute.Params route, int gradeSaveLevels)
	{
		_goalRoute = (route == null) ? GoalRoute.Params.defaults() : route;
		_gradeSaveLevels = Math.max(0, gradeSaveLevels);
	}

	/** The server's limit on the level gap between a bot and its monsters, past which a kill pays no experience (0 = none). */
	public static void setExpGap(int levels)
	{
		_expGap = levels;
	}

	private static java.util.function.ToDoubleFunction<Zone> zoneWorth(ColdBot bot, Map<String, Integer> occupancy, Context context)
	{
		final ZoneCombat combat = context.combat();
		if ((combat == null) || !combat.enabled() || (context.expToNext() == null))
		{
			return null;
		}
		final int level = bot.getLevel();
		final ZoneCombat.Stats stats = statsOf(bot, context.gear(), combat);
		final double habit = potionCeiling(bot, context.travel().potionsPerHour() * LivingSupplies.potionUseFactor(bot.getClassId()));
		final double lossPerDeath = (ColdRisk.expLossPercent(level) / 100.0) * context.expToNext().applyAsLong(level);
		final java.util.function.ToDoubleFunction<Zone> kills = zone ->
		{
			final double cap = combat.respawnCap(zone.name(), (occupancy == null ? 0 : occupancy.getOrDefault(zone.name(), 0)) + 1, ZONE_SHARE);
			final double perHour = (bot.getPotions() > 0) ? weighedPotions(combat, bot, zone.name(), level, stats, 1.0, false, habit, cap) : 0.0;
			return Math.max(0.3, Math.min(combat.killsPerMinute(zone.name(), bot.getClassId(), level, stats, 1.0, 1.0, false, perHour), cap));
		};
		final java.util.function.ToDoubleFunction<Zone> exp = zone ->
		{
			if (!combat.knows(zone.name()) || (combat.expPerKill(zone.name()) <= 0.0) || ZoneCombat.outleveled(level, combat.mobLevel(zone.name()), _expGap))
			{
				return Double.NaN;
			}
			final double rate = combat.deathsPerHour(zone.name(), bot.getClassId(), level, stats);
			final double deaths = (rate >= 0.0) ? ColdRisk.fromRate(rate, bot.getPotions()).deathsPerHour() : 0.0;
			return (kills.applyAsDouble(zone) * 60.0 * combat.expPerKill(zone.name())) - (deaths * lossPerDeath);
		};
		// Saving up for something it cannot afford: when a zone that pays more adena gets it there clearly sooner, it farms there.
		final GoalRoute.Route route = goalRoute(bot, context, exp, kills);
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
			final Quests quests = context.quests();
			if ((quests == null) || (quests.zoneBonus() <= 0.0) || (bot.getQuests().count() == 0))
			{
				return exp;
			}
			// A zone where its quest monsters live is worth more to it, as a player hunts where the quest sends it.
			return zone ->
			{
				final double gain = exp.applyAsDouble(zone);
				return (Double.isNaN(gain) || (gain <= 0.0) || !questZone(bot, zone, context)) ? gain : (gain * (1.0 + quests.zoneBonus()));
			};
		}
		return zone ->
		{
			final double gain = exp.applyAsDouble(zone);
			if (Double.isNaN(gain) || (gain < 0.0))
			{
				return gain; // a zone it cannot judge, or one where it loses experience, is never farmed
			}
			final double income = storage.incomePerKill(zone.name(), level, spoiler);
			return Double.isNaN(income) ? Double.NaN : (kills.applyAsDouble(zone) * 60.0 * income);
		};
	}

	/** @return how it gets to what it saves up for: leveling, or farming the zone that pays the most adena an hour */
	private static GoalRoute.Route goalRoute(ColdBot bot, Context context, java.util.function.ToDoubleFunction<Zone> exp, java.util.function.ToDoubleFunction<Zone> kills)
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
			if (zone.isStarter() || !zone.suits(bot.getLevel()))
			{
				continue;
			}
			final double gain = exp.applyAsDouble(zone);
			final double income = storage.incomePerKill(zone.name(), bot.getLevel(), spoiler);
			if (!Double.isNaN(gain) && !Double.isNaN(income))
			{
				options.add(new GoalRoute.Option(zone.name(), gain, kills.applyAsDouble(zone) * 60.0 * income));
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
	 * @return whether a trip to this town uses a Scroll of Escape: the bot has one and the town is not close enough to
	 *         walk, or is across the water (the same rule the trip itself follows)
	 */
	private static boolean usesEscape(ColdBot bot, Town town, Context context)
	{
		final Point here = point(bot);
		return (bot.getEscapes() > 0) && ((here.distance(shopsOf(town)) > context.travel().escapeMinDistance()) || !context.catalog().sameLand(here, shopsOf(town)));
	}

	/**
	 * @return what a bot may buy in this town: only pieces it is allowed to wear, so a shop list can never put gear on a
	 *         bot that the gear filter keeps off players
	 */
	private static List<LivingGear.Offer> offersIn(GearShop shop, Town town)
	{
		final List<LivingGear.Offer> offers = new ArrayList<>();
		for (LivingGear.Offer offer : shop.offers(town))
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
