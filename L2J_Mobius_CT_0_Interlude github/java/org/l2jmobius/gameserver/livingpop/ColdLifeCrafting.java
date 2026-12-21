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

import static org.l2jmobius.gameserver.livingpop.ColdLife.*;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.IntToLongFunction;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Town;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Zone;

/** The crafting half of {@link ColdLife}: crafters' trips and workshops, gear crafting, crystallizing and Mammon's smith. Bodies moved unchanged; state stays in ColdLife. */
final class ColdLifeCrafting
{
	private ColdLifeCrafting()
	{
	}

	/**
	 * A hot crafter idle in town opens a dwarven manufacture store listing a few of the recipes it knows (shot recipes by the
	 * bits it learned, gear recipes by item id), the fee a share of what one craft yields at the town price. Players order
	 * through the stock manufacture flow; the live character takes the fee, and the customer's materials and the product never
	 * touch the crafter, so the capture reads only its purse. A cold crafter needs no such store: it already serves the hunters
	 * through the gear order book ({@link #gearTrip}), shots included, at its materials plus {@link GearCrafting#MARGIN}.
	 */
	static void tendWorkshop(ColdBot bot, long now, Context context, Storage storage, List<DecisionLog.Event> events)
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
		final boolean asked = bot.isShopOpen() && bot.getTown() != null && bot.getTown().equals(bot.getShopTown()); // a shop a player asked for lists every recipe it knows (FPC-660)
		final List<BotStores.Line> craft = BotStores.craftLines(crafts, asked ? SHOP_LINES : BotStores.MAX_LINES);
		if (craft.isEmpty() || !storage.openWorkshop(bot, craft))
		{
			_storeRetryAt.put(bot.getId(), now + STORE_RETRY_MS); // nothing to list: it looks again in a minute, not on every step
			return;
		}
		_storeRetryAt.remove(bot.getId());
		events.add(new DecisionLog.Event(null, "Opened a dwarven manufacture store in " + bot.getTown() + " with " + craft.size() + " recipes"));
	}

	/** How long a craft shop a player asked for stays open (FPC-660). */
	static final long SHOP_MS = 30L * 60_000L;
	/** How long a crafter may take to reach the town of a craft shop a player asked for before it gives up (FPC-660). */
	static final long SHOP_REACH_MS = 30L * 60_000L;
	/** The most recipes a craft shop a player asked for lists (FPC-660). */
	static final int SHOP_LINES = 100;

	/**
	 * A craft shop a player asked for (FPC-660, "open shop" whispered to a gear crafter): the crafter finishes what it cannot
	 * drop (a craft, a buying trip, an errand at an NPC), then takes the gatekeeper to the player's town, sits there for
	 * {@link #SHOP_MS} as a live character in a dwarven manufacture store listing every recipe it knows ({@link #tendWorkshop}),
	 * and goes back to its life. It gives up when it cannot get there in {@link #SHOP_REACH_MS}, or when a party, a raid, a
	 * siege or a festival takes it.
	 */
	static void tendShopRequest(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final long player = bot.getShopFor();
		if (player == 0L)
		{
			return;
		}
		final Workshop shop = context.workshop();
		final Town town = context.catalog().town(bot.getShopTown());
		final String activity = bot.getActivity();
		final boolean open = bot.isShopOpen();
		final boolean sitting = open && (town != null) && town.name().equals(bot.getTown()) && AFK.equals(activity);
		final boolean taken = (bot.getParty() != 0L) || RAIDING.equals(activity) || SIEGING.equals(activity) || CLAN_QUEST.equals(activity) || FESTIVAL.equals(activity);
		if ((town == null) || taken || (now >= bot.getShopUntil()) || (open && !sitting))
		{
			final boolean timeUp = open && (now >= bot.getShopUntil());
			bot.setShop(0L, null, 0L, false);
			if (sitting && (bot.getLeg() != null) && !bot.getLeg().done(now))
			{
				bot.setLeg(TravelLeg.stay(point(bot), now, 0L)); // closed early ('close shop'): its break ends with the shop
			}
			if (shop != null)
			{
				shop.tellPlayer(player, bot.getName(), timeUp ? "I'm closing my craft shop now. Whisper me 'open shop' if you need me again." : open ? "Something came up, so I've closed my craft shop. Sorry." : "I couldn't get to you in time, so I've dropped your craft shop request.");
			}
			events.add(new DecisionLog.Event(null, timeUp ? "Closed the craft shop a player asked for" : "Dropped the craft shop a player asked for"));
			return;
		}
		if (sitting)
		{
			return; // its manufacture store opens and stays open through tendStore while it is live (ColdLifeWorldActivities.tendStore)
		}
		if (town.name().equals(bot.getTown()) && (IN_TOWN.equals(activity) || AFK.equals(activity) || RESTING.equals(activity)))
		{
			final Storage storage = context.storage();
			if ((storage != null) && storage.storeOpen(bot))
			{
				ColdLifeWorldActivities.closeStore(bot, storage, events); // a break store of a few recipes gives way to the full one
			}
			_storeRetryAt.remove(bot.getId());
			bot.setActivity(AFK);
			bot.setLeg(TravelLeg.stay(point(bot), now, SHOP_MS));
			bot.setShop(player, town.name(), now + SHOP_MS, true);
			if (shop != null)
			{
				shop.tellPlayer(player, bot.getName(), "My craft shop is open in " + town.name() + " for the next " + (SHOP_MS / 60_000L) + " minutes. Bring your materials and use my shop. Whisper me 'close shop' when you are done.");
			}
			events.add(new DecisionLog.Event(null, "Opened a craft shop in " + town.name() + " for a player, for " + (SHOP_MS / 60_000L) + " minutes"));
			return;
		}
		if (TO_TOWN.equals(activity) && town.name().equals(bot.getTown()))
		{
			return; // on its way
		}
		if (!(isHunting(activity) || TO_ZONE.equals(activity) || IN_TOWN.equals(activity) || AFK.equals(activity) || RESTING.equals(activity)))
		{
			return; // a craft, a buying trip or an errand at an NPC is finished first
		}
		bot.setTown(town.name());
		bot.setActivity(TO_TOWN);
		bot.setLeg(TravelLeg.stay(town.arrival(), now, context.travel().escapeCastMs()));
		events.add(new DecisionLog.Event(null, "Heads to " + town.name() + " to open a craft shop a player asked for"));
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
		if (bot.isOnSub() && (bot.getMainClass() == bot.getClassId()))
		{
			if (DAMAGED_CLASS_LOGGED.add(bot.getId()))
			{
				java.util.logging.Logger.getLogger(ColdLife.class.getName()).warning("LivingPopulation: " + bot.getName() + " is on its subclass but its main class record is damaged: it does not go live.");
			}
			return true; // its main class record is damaged: its character's base class cannot be told, so it does not go live
		}
		final ColdQuest.Task hunt = (context == null) ? null : questHunt(bot, context);
		if ((hunt != null) && isHunting(bot.getActivity()) && questOnSpot(hunt, context.catalog()) && (ColdLifeQuests.liveHunt(bot, context) == null))
		{
			// shortcut: a quest hunt a live character cannot fight where it hunts is played cold unless it is one HotQuestSpawns plays live (the script's spawns in quest_script_spawns.tsv, or real spawns across the water); upgrade by adding the hunt's script spawns to that table.
			return true;
		}
		if ((context != null) && isHunting(bot.getActivity()) && ColdLifeQuests.starterHuntStalls(bot, context))
		{
			return true; // a starter quest hunt whose monsters have no spawn cannot be fought live: it is played cold
		}
		if (tradeOf(bot, context) == null)
		{
			return false;
		}
		final String activity = bot.getActivity();
		if (bot.getShopFor() != 0L)
		{
			// A craft shop a player asked for (FPC-660): cold on its way there, live while it sits in the shop.
			return !(bot.isShopOpen() && AFK.equals(activity) && (bot.getTown() != null) && bot.getTown().equals(bot.getShopTown()));
		}
		if (isHunting(activity) || TO_ZONE.equals(activity))
		{
			return false;
		}
		// A crafter other than Sateya sitting out a break (AFK or RESTING) on its own, with no craft errand to start, goes hot like any bot, so a player can use its manufacture store; with no store able to open (PrivateStores or ManufactureStores off) it would hold a live slot for nothing, so it stays cold.
		return !(_craftersHot && _privateStores && _manufactureStores) || isMerchant(bot) || !(AFK.equals(activity) || RESTING.equals(activity)) || (bot.getParty() != 0L) || craftErrandPending(bot, context);
	}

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
	static String[] craftErrand(ColdBot bot, Town town, Context context, long now)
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
		final Map<Integer, Long> held = heldShots(bot, shop);
		final MerchantPlanner.Plan plan = MerchantPlanner.decide(bot.getRecipes(), bot.getLevel(), wanted, held, shop.hoursOfStock(), shop.maxCrafts(), bot.getAdena() - reserve, shop.prices(), ownCrystals(bot, context), stockCrystals(town, context), stockCrystalPrices(context), shop.crystalFallback());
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

	/** @return crystal item to how many of it the town's stock holds that a bot may buy (hunters' listings and the trader's stock) */
	private static Map<Integer, Long> stockCrystals(Town town, Context context)
	{
		final Storage storage = context.storage();
		if ((storage == null) || (town == null))
		{
			return Map.of();
		}
		final Map<Integer, Long> stock = new HashMap<>();
		for (int grade = 1; grade <= 5; grade++)
		{
			final int crystal = Crystallizer.Yield.crystalItem(grade);
			final long count = storage.stockFor(town.name(), crystal);
			if (count > 0L)
			{
				stock.put(crystal, count);
			}
		}
		return stock;
	}

	/** @return crystal item to what the town's stock asks a bot for one */
	private static Map<Integer, Long> stockCrystalPrices(Context context)
	{
		final Storage storage = context.storage();
		if (storage == null)
		{
			return Map.of();
		}
		final Map<Integer, Long> prices = new HashMap<>();
		for (int grade = 1; grade <= 5; grade++)
		{
			final int crystal = Crystallizer.Yield.crystalItem(grade);
			prices.put(crystal, storage.stockPrice(crystal));
		}
		return prices;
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

	/**
	 * A crafter learns the recipes it found itself (FPC-638): a gear recipe of its trade it can craft now (grade and craft level, as
	 * {@link GearCrafting#quote} allows), or a shot recipe of its trade its level allows, that it does not know yet. The recipe
	 * leaves its bag (or warehouse) and is learned, as if it had used it; anything else stays loot.
	 * @return how many it learned
	 */
	static int learnOwnRecipes(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final Crafters.Trade trade = tradeOf(bot, context);
		if ((trade == null) || bot.getItems().isEmpty())
		{
			return 0;
		}
		int learned = 0;
		final Set<Integer> held = bot.getItems().held().keySet();
		if (trade.gear())
		{
			for (GearCrafting.Recipe recipe : context.workshop().gearRecipes())
			{
				if (held.contains(recipe.recipeItemId()) && !bot.getGearRecipes().contains(recipe.recipeItemId()) && (recipe.grade() >= 1) && (recipe.grade() <= LivingSupplies.gradeFor(bot.getLevel())) && (recipe.craftLevel() <= GearCrafting.craftLevelFor(bot.getLevel())) && bot.getItems().remove(recipe.recipeItemId(), 1L))
				{
					bot.addGearRecipe(recipe.recipeItemId());
					EconomyLedger.get().move(EconomyLedger.Move.RECIPES_LEARNED, bot.getTown(), recipe.recipeItemId(), 1L, 0L);
					events.add(new DecisionLog.Event(null, "Learned the recipe it found (item " + recipe.recipeItemId() + ") and can now craft item " + recipe.productId()));
					learned++;
				}
			}
		}
		if (trade.shots())
		{
			for (ShotCrafting.Recipe recipe : ShotCrafting.RECIPES)
			{
				if (held.contains(recipe.recipeItemId()) && ((bot.getRecipes() & ShotCrafting.bit(recipe)) == 0) && (bot.getLevel() >= recipe.minLevel()) && bot.getItems().remove(recipe.recipeItemId(), 1L))
				{
					bot.setRecipes(bot.getRecipes() | ShotCrafting.bit(recipe));
					EconomyLedger.get().move(EconomyLedger.Move.RECIPES_LEARNED, bot.getTown(), recipe.recipeItemId(), 1L, 0L);
					events.add(new DecisionLog.Event(null, "Learned the shot recipe it found (item " + recipe.recipeItemId() + ") for shot " + recipe.shotItemId()));
					learned++;
				}
			}
		}
		return learned;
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
	static boolean craftTrip(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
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

		// Shots are crafted in town, at once, as a player crafts where it stands (FPC-555, owner choice 2026-11-20): a big batch is
		// bought and crafted in Giran, where the materials are sold, a small one wherever it shops. Before, a batch of
		// MerchantIsleMinCrafts or more took a gatekeeper to Devil's Isle, sat there MerchantCraftMinutes and read a scroll back.
		final Map<Integer, Long> held = heldShots(bot, shop);
		MerchantPlanner.Plan plan = MerchantPlanner.decide(bot.getRecipes(), bot.getLevel(), wanted, held, shop.hoursOfStock(), shop.maxCrafts(), bot.getAdena() - reserve, shop.prices(), ownCrystals(bot, context), stockCrystals(town, context), stockCrystalPrices(context), shop.crystalFallback());
		if (plan == null)
		{
			return trade.gear() && gearTrip(bot, town, now, context, events, reserve);
		}
		if ((plan.crafts() >= shop.isleMinCrafts()) && !MATERIALS_TOWN.equals(town.name()))
		{
			return hop(bot, town, MATERIALS_TOWN, "the materials for " + DecisionLog.num(plan.shots()) + " shots", now, context, events);
		}
		if (plan.stockCrystals() > 0L)
		{
			// The crystals hunters and the trader listed here are bought first (paid to their owners, into its bag); then the
			// plan is made again with them as its own, so a stock that moved meanwhile only shrinks the crafts or falls back.
			final long bought = context.storage().buyStock(bot, town.name(), plan.crystalItem(), plan.stockCrystals());
			if (bought > 0L)
			{
				events.add(new DecisionLog.Event(null, "Bought " + DecisionLog.num(bought) + " crystals (item " + plan.crystalItem() + ") from " + town.name() + "'s stock for the shots"));
			}
			plan = MerchantPlanner.decide(bot.getRecipes(), bot.getLevel(), wanted, held, shop.hoursOfStock(), shop.maxCrafts(), bot.getAdena() - reserve, shop.prices(), ownCrystals(bot, context), shop.crystalFallback());
			if (plan == null)
			{
				return false; // what it bought waits in its bag for the next batch
			}
		}
		if (!useOwnCrystals(bot, plan, town.name(), events))
		{
			return false;
		}
		bot.setAdena(bot.getAdena() - plan.cost());
		EconomyLedger.get().money(EconomyLedger.Flow.CRAFT_MATERIALS, bot, town.name(), plan.cost());
		return craftInTown(bot, town, now, context, events, plan.recipe().shotItemId(), plan.shots(), plan.recipe().saleTown(), "shots", plan.cost());
	}

	/**
	 * @return whether this crafter may take this wish: never its own, and a real player's request only goes to the crafter the
	 *         player whispered or picked on the Market tab (FPC-636; 0, saved before, is the Merchant)
	 */
	private static boolean mayTake(ColdBot bot, GearOrders.Order wish, Workshop shop)
	{
		if (wish.botId() == bot.getId())
		{
			return false;
		}
		if (shop.gearBot(wish.botId()) != null)
		{
			return true;
		}
		final long asked = shop.gearPlayerCrafter(wish.botId());
		return (asked == 0L) ? isMerchant(bot) : (asked == bot.getId());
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
		final GearCrafting.Recipe single = shop.orderRecipe(wish.productId());
		final GearCrafting.Market market = (single == null) ? null : shop.gearMarket(share, wish.botId(), bot.getId()); // its own held materials count for it (FPC-592)
		if (market == null)
		{
			return null;
		}
		// A player's stack of materials or shots (FPC-659) is one job of as many crafts as it takes, priced as a whole.
		final boolean stack = wish.pieces() > 1;
		final GearCrafting.Recipe recipe = stack ? single.lot((wish.pieces() + Math.max(1, single.perCraft()) - 1) / Math.max(1, single.perCraft())) : single;
		final GearCrafting.Quote quote = stack ? GearCrafting.quoteWhole(recipe, bot.getLevel(), bot.getGearRecipes(), market, budget, surchargeShare) : GearCrafting.quote(recipe, bot.getLevel(), bot.getGearRecipes(), market, budget, surchargeShare);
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
		final SkillPlanner.Lesson lesson = previewLesson(bot, trainingBudget(bot, purse(bot, context), context), context);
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
		final SkillPlanner.Lesson lesson = previewLesson(bot, trainingBudget(bot, purse(bot, context), context), context);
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
	static void beginGearCraft(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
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
	static void finishGearCraft(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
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
	 * The Merchant crafts its shots on the spot (no time, no fee, no scroll; FPC-555), carries them to the town they sell in and
	 * puts them on sale, then goes back to hunting.
	 * @param cost the adena already taken for the materials (for the message only)
	 * @return whether she set off for the sale town (false: she is in it, and the batch is on sale)
	 */
	private static boolean craftInTown(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events, int item, long count, String saleTown, String what, long cost)
	{
		bot.setCarry(item, count, saleTown);
		events.add(new DecisionLog.Event(null, "Crafted " + DecisionLog.num(count) + " " + what + " (item " + item + ") in " + town.name() + " for " + DecisionLog.num(cost) + " adena of materials"));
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
	static String carryNoun(ColdBot bot)
	{
		return (ShotCrafting.byShot(bot.getCarryItem()) != null) ? "shots" : "pieces of gear";
	}

	/** The half hour on the isle is over: the materials are shots now, and the bot reads its Scroll of Escape. */
	static void finishCrafting(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		bot.setEscapes(Math.max(0L, bot.getEscapes() - 1L));
		bot.setActivity(CRAFT_RETURN);
		bot.setLeg(TravelLeg.stay(point(bot), now, context.travel().escapeCastMs()));
		events.add(new DecisionLog.Event(null, "Finished crafting " + DecisionLog.num(bot.getCarryCount()) + " " + carryNoun(bot) + ". Reads a Scroll of Escape"));
	}

	/** Puts the shots a Merchant carries on sale in the town it is in. */
	static void listCarry(ColdBot bot, Context context, List<DecisionLog.Event> events)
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
	 * A crafter breaks down, on its town visit, the gear in its bag and warehouse that is worth more as crystals: drops it
	 * will not wear, and pieces the trader takes no more of (then the piece is only worth the NPC vendor's price). Gear it
	 * keeps for itself, an order's materials and the sets on the protected list are never crystallized.
	 */
	static void crystallize(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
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
	static boolean crystallizeOld(ColdBot bot, int itemId, long sellPrice, Town town, Context context)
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
	static Crystallizer.Yield crystallizes(ColdBot bot, int itemId, long sellPrice, Town town, Context context)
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
	 * @return the Ancient Adena a dual wielder keeps for the Mammon dual (A and S, 1,757,700 Ancient Adena and up) it would have made on a town visit if it
	 *         held the Ancient Adena: the dual planner's own pick ({@link #weaponPick}, as {@link #smithDual} makes it) among the town's shop weapons and
	 *         Mammon's duals, each planned as a wish (its bag, the town, a crafter's ready sword, else a sword a bot crafter
	 *         makes, which the wish orders once it holds the Ancient Adena). The budget is the one its town visit gives the dual ({@link #dualBudget}), or, once its hunting has an income figure, up to
	 *         what it saves for a wished piece ({@link ColdLife#wishCap}) when that is more; with no income figure yet only what it can pay now. A town blacksmith's dual
	 *         never ends the saving before it is made: once worn, Mammon's dual is either still an upgrade over it (kept) or not (sold). Its cost when
	 *         the pick is Mammon's, else 0. Never for a real player's character on autopilot ({@link ColdLife#mammonSpot}).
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
		if ((town == null) || !duals(bot, fit))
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
	 * @return what a bot may spend on a dual on this town visit, as {@link ColdLife#shopGear} gives it to {@link #smithDual}: its whole gear budget when a sword it
	 *         ordered waits in this town, else what is left above its grade reserve
	 */
	static long dualBudget(ColdBot bot, Town town, Context context)
	{
		final Workshop workshop = context.workshop();
		final GearOrders.Order partOrder = (workshop == null) ? null : workshop.gearOrder(bot.getId());
		final boolean partHere = (partOrder != null) && (partOrder.state() == GearOrders.State.READY) && town.name().equals(partOrder.town());
		return partHere ? rawUpgradeBudget(bot, bot.getAdena(), context) : Math.max(0L, upgradeBudget(bot, bot.getAdena(), context) - bot.getGradeReserve());
	}

	/**
	 * The weapon rules' pick among the duals a bot could have made on a town visit: the strongest it can afford and its class may wear that beats the weapon it owns.
	 * {@link #smithDual} has the dual made when this is one; {@link #mammonDualSaving} keeps Ancient Adena only when it would be Mammon's.
	 * @return the dual it would take, or null for none
	 */
	private static LivingGear.Change weaponPick(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, long budget, List<LivingGear.Offer> duals)
	{
		final GearShop shop = context.gear();
		final List<LivingGear.Offer> asked = new ArrayList<>();
		duals.forEach(offer -> asked.add(new LivingGear.Offer(offer.piece(), offer.price(), true))); // (a wish's dual is weighed as one to buy)
		final LivingGear.Offer pick = WeaponRules.upgrade(asked, budget, bestOwned(bot, shop, gear, ColdLife.withEnchants(bot, shop.items())), -1.0, bot.getClassId(), pathOf(bot), mageOf(bot), bot.getPkKills(), bot.getLevel()); // its +N weapon counts at its enchanted stats
		if (pick == null)
		{
			return null;
		}
		for (LivingGear.Offer offer : duals)
		{
			if ((offer.piece().itemId() == pick.piece().itemId()) && (offer.price() == pick.price()))
			{
				return new LivingGear.Change(LivingGear.Slot.WEAPON, offer.piece(), offer.price(), offer.shop(), 1, true, List.of());
			}
		}
		return null;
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

	/** @param ancientAdena the Ancient Adena it counts as held: what its unsealings leave ({@link ColdLife#freeAncientAdena}); {@link #mammonDualSaving} plans as if it held all it needs */
	static SmithPlan smithPlan(ColdBot bot, Town town, Context context, LivingGear.Smithing smithing, boolean now, SmithLook look, long ancientAdena)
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

	static LivingGear.Offer cheapest(List<LivingGear.Offer> offers, int itemId)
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
		return duals(bot, fit) ? smithOffers(bot, town, context, fit, now, freeAncientAdena(bot, context)) : List.of(); // no unseal plan worked out for a bot that wields no duals
	}

	/** @param ancientAdena see {@link #smithPlan(ColdBot, Town, Context, LivingGear.Smithing, boolean, SmithLook, long)} */
	static List<LivingGear.Offer> smithOffers(ColdBot bot, Town town, Context context, LivingGear.Fit fit, boolean now, long ancientAdena)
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
	 *         waited out of stock longer than its {@link ColdLife#gearHorizon} (hunting hours: {@link ColdBot#waitOutOfStock} adds the time between these cold
	 *         looks, at most twice {@link ColdLife#GEAR_WISH_REFRESH_MS} a gap, so downtime and hot spells barely count), every kind drops it
	 *         ({@link ColdBot#dropWishedDual}) and it is no wish again until the stock is back. The wait belongs to the town of its latest look out of
	 *         stock, and only a look in that town that does not find it out (in stock, or no upgrade, as when worn) ends it; a look with no plan for it
	 *         (no shop or crafter offers a sword now) leaves the wait as it is ({@link ColdBot#endDualWaits}): a
	 *         look in another town with stock leaves it, and one there without stock adds to it and takes it over. Mammon's duals stay wishes: the
	 *         wish saves his Ancient Adena first.
	 */
	static List<SmithPlan> smithPlans(ColdBot bot, Town town, Context context, LivingGear.Fit fit, boolean now, long ancientAdena)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || (town == null) || !duals(bot, fit))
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
			if ((piece == null) || !dualUpgrade(bot, shop, gear, piece))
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
	static int partToOrder(ColdBot bot, Town town, Context context, int productId)
	{
		final SmithPlan plan = ((context.gear() == null) || (town == null)) ? null : bestPlan(bot, town, context, productId, false);
		return ((plan == null) || plan.toOrder().isEmpty()) ? 0 : plan.toOrder().get(0);
	}

	/**
	 * A dual wielder has a blacksmith make it a dual sword, as a player does: when the planner takes a dual it can have made on
	 * this visit over what the shops sell, it buys the swords it lacks, takes its crystals from its bag then the town's stock,
	 * pays the exchange and puts the dual on. Else, a sword a bot crafter made for it here goes into its bag for the next one.<br>
	 * shortcut: the blacksmith (and Mammon, for A and S, while he is spawned and open to the bot: {@link ColdLife#mammonOpen}) is taken to be in any town it
	 * shops in, as a stop of its town visit, so whether it could reach Mammon's dungeon ({@link ColdLife#reachable}: entry, level, the way's fee) is not checked
	 * on the dual path as it is for unsealing; walk the bot to them when the blacksmiths' spots are read (to Mammon as {@link ColdLife#startMammon} does).
	 * @param budget what it may spend on gear
	 * @return whether it put a dual on (its weapon slot is then done for this visit)
	 */
	public static boolean smithDual(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, long budget, List<DecisionLog.Event> events)
	{
		final long ancientAdena = duals(bot, fit) ? freeAncientAdena(bot, context) : 0L; // its unsealings' share is not for a dual (none offered without duals)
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
			if (!offer.shop())
			{
				EconomyLedger.get().vanished(EconomyLedger.Vanish.GEAR_TRADE, town.name(), offer.price()); // GearTrade: nobody sold it (FPC-536)
			}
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
		if ((shop == null) || !duals(bot, fit))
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
	static boolean smithable(ColdBot bot, GearShop shop, LivingGear.Fit fit, Map<LivingGear.Slot, Integer> gear, LivingGear.Smithing smithing)
	{
		final LivingGear.Piece dual = shop.items().piece(smithing.productId());
		return (dual != null) && mammonOpen(bot, smithing) && dualUpgrade(bot, shop, gear, dual);
	}

	/** @return whether a bot's class row trains dual swords (the non-shadow duals are pursued by those classes only; the table's fallback is the class's fit) */
	static boolean duals(ColdBot bot, LivingGear.Fit fit)
	{
		return WeaponRules.trainsDual(bot.getClassId(), fit.weapons().contains("DUAL"));
	}

	/** @return whether a dual is a weapon its class may wear at its level and is stronger than the best weapon it owns (a plain C or B dual from level 40 is not wanted: the shadow ones are) */
	static boolean dualUpgrade(ColdBot bot, GearShop shop, Map<LivingGear.Slot, Integer> gear, LivingGear.Piece dual)
	{
		if (!dual.shadow() && (bot.getLevel() >= LivingGear.SHADOW_FROM_LEVEL) && ((dual.grade() == 2) || (dual.grade() == 3)))
		{
			return false;
		}
		return WeaponRules.wearable(bot.getClassId(), pathOf(bot), mageOf(bot), bot.getPkKills(), bot.getLevel(), dual) && WeaponRules.beats(dual, bestOwned(bot, shop, gear, ColdLife.withEnchants(bot, shop.items())));
	}
}
