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
import java.util.Comparator;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Town;

/** The shopping half of {@link ColdLife}: supplies, shots, arrows, gear wishes and purchases, loot kept or sold. Bodies moved unchanged; state stays in ColdLife. */
final class ColdLifeShopping
{
	private ColdLifeShopping()
	{
	}

	/**
	 * The cold side of the shots BUY store: an idle bot short of shots, in the town that sells them, buys what the shelf holds as soon as it
	 * holds a worthwhile batch, through the Merchant's own shelf ({@code Workshop.buyShots}: the shots leave her stock and she is paid once).
	 * The want is not posted again: a bot that hunts without the shots already records them as wanted in {@code ShotDemand}, which is what
	 * the Merchant reads to restock. Same budget rule as the hot BUY line ({@link BotStores#shelfCount}).
	 * @return whether it bought any
	 */
	static boolean buyIdleShots(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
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
	static List<BotStores.Line> shotBuyLine(ColdBot bot, Context context) // shortcut: the BUY store holds one shots line (potions come from the grocer), see MODULE.md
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

	/**
	 * Adena plus what the town pays at the visit: the mixed loot lot, and the items it does not keep only when they go to
	 * the trader. With hunters owning their loot those items are listed and paid when they sell, so they are not cash.
	 */
	static long purse(ColdBot bot, Context context)
	{
		final boolean listed = (context.storage() != null) && context.storage().huntersOwnLoot();
		return ColdEconomy.cashAtVisit(bot.getAdena(), bot.getLoot(), bot.getItemsWorth(), listed);
	}

	/** Buys supplies at the grocer with what is left after {@code hold}, which stays in the purse. */
	static void shopAtGrocer(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events, long hold)
	{
		if (!town.hasGrocer())
		{
			return;
		}
		final long spendable = Math.max(0L, bot.getAdena() - hold);
		final SupplyPlanner.Prices listed = pricesFor(bot, context);
		// The grocer sells no grade shots only: D and better come from the shops, or from nobody yet.
		// No shots either for a weapon it swaps for a coupon one on this visit (FPC-549): they were sold back at a loss minutes later.
		final SupplyPlanner.Prices prices = (gradedShots(bot, context) || couponWeaponComing(bot, town, context)) ? new SupplyPlanner.Prices(listed.potion(), NO_GROCER_SHOTS, listed.escape(), listed.nextTier()) : listed;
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
	 * Shots of the kind it fires that sit in its bag or warehouse go to its shot supply (FPC-570). Shots it picked up or was given while
	 * it wore another weapon went to the bag as loot (a live bot keeps only the shots of its weapon as supply), and stayed there, stored
	 * or sold, after it changed to the weapon that fires them, while it hunted on without shots. Only when its supply is that kind or
	 * empty: old shots of another kind are sold first ({@link #sellOldShots}), and it is called again after that.
	 */
	static void loadHeldShots(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final int current = shotOf(bot, context);
		if (current == 0)
		{
			return;
		}
		if ((bot.getShotItem() != current) && (bot.getSoulshots() > 0L))
		{
			return;
		}
		final long held = bot.getItems().held(current);
		if ((held <= 0L) || !bot.getItems().remove(current, held))
		{
			return;
		}
		bot.setShotItem(current);
		bot.setSoulshots(bot.getSoulshots() + held);
		events.add(new DecisionLog.Event(null, "Loaded " + DecisionLog.num(held) + " shots (item " + current + ") from its bag and warehouse, the kind its weapon fires"));
	}

	/**
	 * When the shots a bot fires change (it upgraded its weapon, or changed class), the ones it still holds are of no use.
	 * With town traders, D grade and better shots go to the town's trader at its price while it has room; no grade shots,
	 * and what the trader has no room for, go to the NPC vendor at half their reference price. Without traders a Merchant
	 * buys them back for her shelf, as before.
	 */
	static void sellOldShots(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
	{
		final Workshop shop = context.workshop();
		final int current = shotOf(bot, context);
		final int old = bot.getShotItem();
		if ((old != 0) && (old != current) && (bot.getSoulshots() > 0L) && (context.gear() != null) && !gearOf(bot).containsKey(LivingGear.Slot.WEAPON))
		{
			return; // no weapon (a shadow one wore out): it keeps the shots for the weapon it gets next, most often the same grade (FPC-549)
		}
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
	static boolean sellOldArrows(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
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
	static void buyArrows(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events, long hold)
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
		final long spendable = SupplyPlanner.spendable(purse(bot, context), SupplyPlanner.reserve(bot.getLevel(), purse(bot, context), context.supply()));
		final long affordable = Math.max(spendable / price, Math.min(batch / 2, purse(bot, context) / price)); // up to half a batch out of the reserve (buyArrows)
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
	static boolean gradedShots(ColdBot bot, Context context)
	{
		return !_testShotsAtCost && (context.workshop() != null) && !LivingSupplies.noGradeShot(shotOf(bot, context));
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
		if (shop.onSale(recipe.saleTown(), shot) >= batch)
		{
			return Math.max(1L, shop.shotPrice(recipe.saleTown(), shot));
		}
		// FPC-541: with the shot stalls on, a short shelf no longer means no shots, only dearer ones.
		final long stall = shop.stallTowns(shot).isEmpty() ? -1L : shop.stallPrice(shot);
		return (stall > 0L) ? stall : NO_GROCER_SHOTS;
	}

	/** What one town sells a bot of a shot (FPC-541): the crafters' shelf (in the sale town only) at its price, then a shot stall for the rest. */
	private record ShotOffer(String town, long shelf, long shelfPrice, long stallPrice)
	{
		boolean sells()
		{
			return (shelf > 0L) || (stallPrice > 0L);
		}

		/** @return how many it takes from the shelf and from the stall for {@code wanted} shots with {@code budget} adena */
		long[] split(long wanted, long budget)
		{
			final long fromShelf = Math.max(0L, Math.min(wanted, Math.min(shelf, budget / shelfPrice)));
			final long fromStall = (stallPrice > 0L) ? Math.max(0L, Math.min(wanted - fromShelf, (budget - (fromShelf * shelfPrice)) / stallPrice)) : 0L;
			return new long[]
			{
				fromShelf,
				fromStall
			};
		}
	}

	private static ShotOffer offerIn(Workshop shop, ShotCrafting.Recipe recipe, int shot, String town)
	{
		final long shelf = recipe.saleTown().equals(town) ? shop.onSale(town, shot) : 0L;
		final long stall = shop.stallTowns(shot).contains(town) ? shop.stallPrice(shot) : -1L;
		return new ShotOffer(town, shelf, Math.max(1L, shop.shotPrice(recipe.saleTown(), shot)), stall);
	}

	/** @return the grocer's prices with the shot price the bot plans with ({@link #plannedShotPrice}) */
	static SupplyPlanner.Prices plannedPrices(ColdBot bot, Context context)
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
	static boolean shopForShots(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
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
		final ShotOffer here = offerIn(shop, recipe, shot, town.name());
		if (here.sells() || saleTown.equals(town.name()))
		{
			final long[] split = here.split(wanted, budget);
			if (((split[0] + split[1]) < minimum) || ((split[0] > 0L) && !shop.buyShots(saleTown, shot, split[0], here.shelfPrice())))
			{
				if ((here.shelf() < minimum) && (here.stallPrice() <= 0L))
				{
					events.add(new DecisionLog.Event("noshots-" + saleTown, "The shot shop in " + saleTown + " has none to sell. Hunts without shots"));
				}
				return false;
			}
			if (split[0] > 0L)
			{
				final long paid = split[0] * here.shelfPrice();
				bot.setAdena(bot.getAdena() - paid);
				EconomyLedger.get().money(EconomyLedger.Flow.SHOP_SHOTS, bot, saleTown, paid);
				bot.setSoulshots(bot.getSoulshots() + split[0]);
				events.add(new DecisionLog.Event(null, "Bought " + DecisionLog.num(split[0]) + " shots from the shop in " + saleTown + " for " + DecisionLog.num(paid) + " adena (" + DecisionLog.num(here.shelfPrice()) + " each)"));
			}
			if (split[1] > 0L)
			{
				final long paid = split[1] * here.stallPrice();
				bot.setAdena(bot.getAdena() - paid);
				EconomyLedger.get().money(EconomyLedger.Flow.SHOT_STALLS, bot, town.name(), paid);
				bot.setSoulshots(bot.getSoulshots() + split[1]);
				events.add(new DecisionLog.Event(null, "Bought " + DecisionLog.num(split[1]) + " shots from the shot stall in " + town.name() + " for " + DecisionLog.num(paid) + " adena (" + DecisionLog.num(here.stallPrice()) + " each), as the crafters' shelf was short"));
			}
			return false;
		}
		// It travels to the town that serves it: one whose crafters' shelf covers its batch first, so the crafters sell before the stalls;
		// else the cheapest stall to reach (FPC-541). Without stalls that is the sale town alone, as before.
		final List<String> towns = new ArrayList<>();
		towns.add(saleTown);
		for (String stallTown : shop.stallTowns(shot))
		{
			if (!towns.contains(stallTown))
			{
				towns.add(stallTown);
			}
		}
		Town dest = null;
		long fee = 0L;
		boolean destShelf = false;
		for (String name : towns)
		{
			final Town candidate = context.catalog().town(name);
			final long listedFee = (candidate == null) ? -1L : town.feeTo(name);
			if (listedFee < 0L)
			{
				continue;
			}
			final long cost = freeTeleport(bot, context) ? 0L : listedFee;
			final ShotOffer there = offerIn(shop, recipe, shot, name);
			final long[] split = there.split(wanted, Math.max(0L, budget - cost));
			if ((split[0] + split[1]) < minimum)
			{
				continue;
			}
			final boolean shelf = split[0] >= minimum;
			if ((dest == null) || (shelf && !destShelf) || ((shelf == destShelf) && (cost < fee)))
			{
				dest = candidate;
				fee = cost;
				destShelf = shelf;
			}
		}
		if (dest == null)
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
	 * Why this bot wants to go to town for gear, for the planner: a good upgrade it can afford there (the first in shop
	 * order), or, when it cannot afford one yet, what it is saving up for.
	 * @return the reason (null when there is nothing good to buy), the blocker (null when it can go) and a key
	 */
	static String[] gearErrand(ColdBot bot, Town town, Context context, long now)
	{
		final String[] errand = gearErrand(bot, town, context);
		// Gear alone is not worth a trip right after one: it hunts a while first, like a player who just shopped. (Any
		// other errand still takes it to town, and it buys the gear then.)
		final long since = now - bot.getShoppedAt();
		// A bot wearing no weapon (a shadow weapon wore out) does not wait: it cannot hunt well without one (FPC-509).
		if ((errand[0] != null) && (errand[1] == null) && ((errand[2] == null) || !errand[2].startsWith(GoalPlanner.WEAPON_KEY)) && (bot.getShoppedAt() > 0) && (since >= 0) && (since < GEAR_TRIP_GAP_MS))
		{
			errand[1] = "it shopped " + minutes(since) + " ago and hunts " + minutes(GEAR_TRIP_GAP_MS) + " between gear trips";
		}
		return errand;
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
	 * Picks up the gear its filled gear wish orders brought (FPC-540) into its bag, before the bag is looked at: a better piece
	 * goes on there (wearSaved), one it outgrew meanwhile is sold like any loot.
	 */
	static void collectGear(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final Storage storage = context.storage();
		final GearShop shop = context.gear();
		if (storage == null)
		{
			return;
		}
		final Map<Integer, Long> got = storage.collectGear(bot);
		if (got.isEmpty())
		{
			return;
		}
		final List<String> names = new ArrayList<>();
		got.forEach((itemId, count) ->
		{
			final LivingGear.Piece piece = (shop == null) ? null : shop.items().piece(itemId);
			names.add(((count > 1L) ? (DecisionLog.num(count) + " ") : "") + ((piece == null) ? ("item " + itemId) : piece.name()));
		});
		events.add(new DecisionLog.Event(null, "Picked up " + String.join(", ", names) + " that its buy orders brought"));
	}

	/**
	 * The town's offers with the second-hand gear in its stock (what other bots sold its trader), at the stores' price, so
	 * an outgrown piece is a cheaper step for the next bot (gear rules only).
	 */
	static List<LivingGear.Offer> withUsed(List<LivingGear.Offer> base, Town town, Context context, GearShop shop)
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

	static String[] gearErrand(ColdBot bot, Town town, Context context)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || (town == null) || HELD_GEAR.contains(bot.getId()))
		{
			return new String[3]; // (its gear held for a test: no gear errand, a crafted piece included)
		}
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		final Workshop made = context.workshop();
		final GearOrders.Order order = ((made == null) || (made.gearParams() == null) || isMerchant(bot)) ? null : made.gearOrder(bot.getId());
		if ((order != null) && (order.state() == GearOrders.State.READY) && (order.due() <= rawUpgradeBudget(bot, purse(bot, context), context)))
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
				(belowGradeWeapon(bot, shop, gearOf(bot)) ? GoalPlanner.GRADE_WEAPON_KEY : "gear-") + swap.piece().itemId()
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
		final SupplyPlanner.Purchase supplies = SupplyPlanner.shop(bot.getLevel(), purse(bot, context), Math.max(0L, escapesLeft), bot.getPotions(), bot.getSoulshots(), bot.getGearTier(), bot.isRewardClaimed(), prices, supply);
		final long adena = Math.max(0L, purse(bot, context) - supplies.cost());
		final long full = upgradeBudget(bot, adena, context);
		// A few levels before its next grade it holds back the price of that grade's piece: no gear bought now eats it.
		final LivingGear.Change ahead = nextGradeWish(bot, shop, wishes);
		bot.setGradeReserve((ahead == null) ? 0L : ahead.price());
		// Below its grade's weapon, armor and jewelry wait until it can buy that weapon (FPC-512).
		final long budget = Math.max(0L, full - bot.getGradeReserve());
		final GearPlanner.Valuation value = gearValue(bot, context);
		final List<LivingGear.Change> affordable = shopPieces(bot, town, context, gearOf(bot), fit, afterWeaponReserve(budget, weaponReserve(bot, town, context, gearOf(bot), fit, wishes)), offers, withEnchants(bot, shop.items()), Set.of());
		// Filling an empty slot is always an upgrade, so on its own it is only worth the trip for a piece that costs more
		// than the trip itself (a cheap no-grade ring waits for a visit made for something else).
		final long tripCost = EMPTY_SLOT_TRIP_MIN + (usesEscape(bot, town, context) ? prices.escape() : 0L) + feeBack(bot, town, context);
		for (LivingGear.Change change : affordable)
		{
			if (!change.shop() && (context.storage() != null) && context.storage().waitsOnGear(bot, change.slot().ordinal()))
			{
				continue; // FPC-540: it waits on its gear wish order for this slot, no trip for it
			}
			if (!change.removed().isEmpty() || (change.price() >= tripCost))
			{
				noteDualWish(bot, shop, WISH_SAVE, change);
				bot.setSaving(null, 0L);
				return new String[]
				{
					"Can afford a better " + change.slot().label() + ": " + change.piece().name() + " for " + DecisionLog.num(change.price()) + " adena",
					null,
					(((change.slot() == LivingGear.Slot.WEAPON) && belowGradeWeapon(bot, shop, gearOf(bot))) ? GoalPlanner.GRADE_WEAPON_KEY : "gear-") + change.piece().itemId()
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
				GoalPlanner.WEAPON_KEY + bridge.piece().itemId()
			};
		}
		if (!affordable.isEmpty())
		{
			noteDualWish(bot, shop, WISH_SAVE, null);
			saveForGrade(bot, ahead, full);
			return new String[3]; // only small pieces it can afford: it buys them on its next visit, no trip of their own
		}
		final GearRules.Params rules = _gearRules;
		final LivingGear.Change wish = (rules != null) ? GearRules.wish(gearOf(bot), fit, wearerOf(bot, fit), bot.getLevel(), budget, wishes, withEnchants(bot, shop.items()), rules, shop.armor(), resaleIn(bot, town, context, shop), value, weaponCover(bot, town, context, gearOf(bot), fit)) : coveredWish(weaponCover(bot, town, context, gearOf(bot), fit), gearOf(bot), fit, bot.getLevel(), wishes, withEnchants(bot, shop.items()), value, (value == null) ? 0.0 : gearHorizon(bot, context), wishCap(bot, context));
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
	 * What it holds back from armor and jewelry for a weapon of its grade (FPC-512): when it wears a weapon below the grade its level
	 * allows, and its coupons do not cover the weapon, the price of the cheapest weapon of its
	 * grade that is a good upgrade. Without it every visit spent the money on cheaper armor and rings, and a level 30 mystic wore D armor
	 * with its starter rod, saving for a 409,000 staff it never reached.
	 * @param offers what it can buy (or wish for)
	 * @return the adena to hold back, or 0
	 */
	static long weaponReserve(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, List<LivingGear.Offer> offers)
	{
		final GearShop shop = context.gear();
		final int allowed = LivingGear.allowedGrade(bot.getLevel());
		// It holds this back even while it saves for its next grade (FPC-535): the grade reserve alone left the rest free for armor
		// and jewelry, and a level 59 Cleric with a no-grade rod spent 3.4 million on B and C jewelry.
		if ((shop == null) || (allowed <= 0) || (fit == LivingGear.HELD) || isMerchant(bot))
		{
			return 0L;
		}
		final Integer worn = gear.get(LivingGear.Slot.WEAPON);
		final LivingGear.Piece wornPiece = (worn == null) ? null : shop.items().piece(worn);
		if (((wornPiece != null) && (wornPiece.grade() >= allowed)) || (weaponCover(bot, town, context, gear, fit) != GearRules.Cover.NONE))
		{
			return 0L;
		}
		final LivingGear.Items items = withEnchants(bot, shop.items());
		final Set<LivingGear.Slot> others = EnumSet.complementOf(EnumSet.of(LivingGear.Slot.WEAPON));
		final List<LivingGear.Offer> weapons = new ArrayList<>();
		for (LivingGear.Offer offer : offers)
		{
			if ((offer.piece().kind() == LivingGear.Kind.WEAPON) && (offer.piece().grade() >= allowed) && !offer.piece().shadow() && (offer.price() > 0L))
			{
				weapons.add(offer);
			}
		}
		weapons.sort(Comparator.comparingLong(LivingGear.Offer::price));
		for (LivingGear.Offer offer : weapons)
		{
			if (!LivingGear.shop(new HashMap<>(gear), fit, bot.getLevel(), offer.price(), List.of(offer), items, others).isEmpty())
			{
				return offer.price();
			}
		}
		return 0L;
	}

	/** @return the budget left for armor and jewelry when a weapon reserve is held: the whole budget once the weapon itself is affordable */
	static long afterWeaponReserve(long budget, long reserve)
	{
		return ((reserve <= 0L) || (budget >= reserve)) ? budget : 0L;
	}

	/**
	 * @return the piece it will want first at its next grade, when that grade is at most {@link ColdLife#_gradeSaveLevels} levels
	 *         away and the piece is of that grade, or null
	 */
	static LivingGear.Change nextGradeWish(ColdBot bot, GearShop shop, List<LivingGear.Offer> offers)
	{
		final int next = LivingGear.nextGradeLevel(bot.getLevel());
		if ((_gradeSaveLevels <= 0) || (next <= 0) || (bot.getLevel() < (next - _gradeSaveLevels)))
		{
			return noteDualWish(bot, shop, WISH_GRADE, null);
		}
		final LivingGear.Change wish = LivingGear.wish(gearOf(bot), fitOf(shop, bot.getClassId(), bot.getId(), next), next, offers, withEnchants(bot, shop.items()));
		return noteDualWish(bot, shop, WISH_GRADE, ((wish == null) || (wish.piece().grade() < LivingGear.allowedGrade(next)) || !withinSaving(bot, wish.price())) ? null : wish);
	}

	/**
	 * FPC-667: whether a price is close enough to save for before its next grade: what it lacks is at most GradeSaveHours of what its hunting
	 * earns (ColdBot income rate). A level 58 bot held back a 27 million A grade piece from every purchase and wore D armor on 1.4 million
	 * adena, with 530 of 532 gear wishes at levels 58 to 60 reading "it can spend 0".
	 * @param bot the bot
	 * @param price the next grade's piece
	 * @return true when it can reach the price within that time (always with GradeSaveHours 0)
	 */
	static boolean withinSaving(ColdBot bot, long price)
	{
		final double hours = ColdLife._gradeSaveHours;
		if (hours <= 0.0)
		{
			return true;
		}
		final long shortBy = price - bot.getAdena();
		return (shortBy <= 0L) || (shortBy <= (bot.getIncomeRate() * hours));
	}

	/**
	 * Notes on the bot the town blacksmith's dual a wish of this kind names, or that it names none (another piece, or no wish), so a dual it already wishes
	 * for stays a wish while its crystals are out of stock, up to its gear horizon ({@link ColdLife#smithPlans}), and one it no longer wishes for is a new wish again. Saved with the bot;
	 * a dual it wears drops out ({@link ColdBot#setGear}).
	 * @return the wish
	 */
	static LivingGear.Change noteDualWish(ColdBot bot, GearShop shop, String kind, LivingGear.Change wish)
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

	/** @return the offers with the duals a blacksmith could make this bot ({@link ColdLife#smithOffers}) */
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

	/** A hunter on its hunt posts its wish for a piece of gear from its town's shops, so the Merchant hears of it sooner than at its next visit. */
	static void refreshWish(ColdBot bot, Town town, long now, Context context)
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
	static List<LivingGear.Change> shopPieces(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, long budget, List<LivingGear.Offer> offers, LivingGear.Items items, Set<LivingGear.Slot> locked)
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
	static List<LivingGear.Offer> weapons(List<LivingGear.Offer> offers, boolean weapons)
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
	 * {@link ColdLife#gearHorizon}). A 244,000 Mage Staff at level 7 is out of reach until D grade replaces it, so it saves for armor and jewelry instead.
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

	static void wishFor(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, long now)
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
		final LivingGear.Change wish = (rules != null) ? GearRules.goal(gear, fit, wearerOf(bot, fit), bot.getLevel(), upgradeBudget(bot, bot.getAdena(), context), wishable, withEnchants(bot, shop.items()), rules, shop.armor(), resaleIn(bot, town, context, shop), gearValue(bot, context), weaponCover(bot, town, context, gear, fit)) : coveredWish(weaponCover(bot, town, context, gear, fit), gear, fit, bot.getLevel(), wishable, withEnchants(bot, shop.items()), gearValue(bot, context), gearHorizon(bot, context), wishCap(bot, context));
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
	static boolean shopForCraftedGear(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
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

	/**
	 * A bot holding Shadow Item Exchange Coupons of its grade (or lower ones it would swap, see tripCoupon) in a town that cannot swap them (the race villages have no exchange)
	 * takes the gatekeeper to the cheapest town whose exchange gives it a better weapon. Its weapon cover holds back adena for a
	 * weapon while it holds the coupons, so without this trip a bot that only ever shops in its home village kept its no-grade
	 * weapon for good (FPC-529). Only when it can pay the fee out of what it may spend on gear.
	 * @return whether it set off
	 */
	static boolean swapCouponsElsewhere(ColdBot bot, Town town, long now, Context context, List<DecisionLog.Event> events)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || isMerchant(bot) || HELD_GEAR.contains(bot.getId()))
		{
			return false;
		}
		final Town best = couponTripTown(bot, town, context);
		if (best == null)
		{
			return false;
		}
		final long fee = freeTeleport(bot, context) ? 0L : town.feeTo(best.name());
		bot.setAdena(bot.getAdena() - fee);
		EconomyLedger.get().money(EconomyLedger.Flow.TELEPORTS, bot, town.name(), fee);
		bot.setTown(best.name());
		bot.setActivity(TO_TOWN);
		bot.setLeg(TravelLeg.stay(best.arrival(), now, context.travel().escapeCastMs()));
		events.add(new DecisionLog.Event(null, "Goes to " + best.name() + " to swap its Shadow Item Exchange Coupons for a weapon: " + town.name() + " has no exchange (gatekeeper " + DecisionLog.num(fee) + " adena)"));
		return true;
	}

	/**
	 * @return the cheapest town whose exchange swaps a coupon the bot would travel for into a weapon better than its own, when this
	 *         town cannot and it can pay the gatekeeper out of its gear money; null otherwise ({@link #swapCouponsElsewhere})
	 */
	static Town couponTripTown(ColdBot bot, Town town, Context context)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || (town == null) || isMerchant(bot) || HELD_GEAR.contains(bot.getId()))
		{
			return null;
		}
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		final int coupon = tripCoupon(bot, shop, gear);
		if ((coupon == 0) || !shop.exchange(town, coupon).isEmpty())
		{
			return null; // no coupon it would swap, or this town swaps them (its shopping did, or nothing there beats its weapon)
		}
		Town best = null;
		long bestFee = Long.MAX_VALUE;
		for (Town candidate : context.catalog().towns())
		{
			final long listed = town.feeTo(candidate.name());
			if ((listed < 0L) || (listed >= bestFee) || candidate.name().equals(town.name()) || shop.exchange(candidate, coupon).isEmpty() || (couponPick(bot, candidate, context, gear, fit) == null))
			{
				continue;
			}
			best = candidate;
			bestFee = listed;
		}
		if (best == null)
		{
			return null;
		}
		final long fee = freeTeleport(bot, context) ? 0L : bestFee;
		return (rawUpgradeBudget(bot, bot.getAdena(), context) < fee) ? null : best;
	}

	/**
	 * @return whether this visit ends with a coupon weapon, swapped here or in the town it then travels to (FPC-549): the shots and the
	 *         stop-gap it would buy for the weapon it has now are wasted, sold back at a loss right after
	 */
	static boolean couponWeaponComing(ColdBot bot, Town town, Context context)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || (town == null) || isMerchant(bot))
		{
			return false;
		}
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		if (tripCoupon(bot, shop, gear) == 0)
		{
			return false;
		}
		return (couponPick(bot, town, context, gear, fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel())) != null) || (couponTripTown(bot, town, context) != null);
	}

	/**
	 * The coupon a bot travels to swap: one of its grade, else (FPC-533) a lower grade one while it wears a weapon below that coupon's grade.
	 * @return the coupon's item id, or 0
	 */
	static int tripCoupon(ColdBot bot, GearShop shop, Map<LivingGear.Slot, Integer> gear)
	{
		final int allowed = LivingGear.allowedGrade(bot.getLevel());
		final int worn = wornWeaponGrade(shop, gear);
		for (int coupon : new int[]
		{
			COUPON_C,
			COUPON_D
		})
		{
			final int grade = (coupon == COUPON_C) ? 2 : 1;
			if ((bot.getItems().held().getOrDefault(coupon, 0L) > 0L) && ((grade == allowed) || ((grade < allowed) && (worn < grade))))
			{
				return coupon;
			}
		}
		return 0;
	}

	/**
	 * The shadow weapon a bot swaps one of its coupons for in this town: of those the exchange gives for a coupon it holds (C before D),
	 * at the grade its level allows, the ones its class wears and that beat what it wears, the one that makes the most by the gear
	 * valuation (the stat rule without one). A weapon below that grade is taken too while the bot wears a weapon below the weapon's own
	 * grade (FPC-533): a level 45 bot with only D coupons wore a no-grade stop-gap until it could pay for a C weapon, and 513 bots of
	 * level 40 and above hunted that way in one tester world.
	 * @return the weapon and the coupon, or null when it has no coupon, the town has no exchange or nothing is better
	 */
	static CouponSwap couponPick(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || (town == null))
		{
			return null;
		}
		final GearPlanner.Valuation value = gearValue(bot, context);
		final double now = (value == null) ? 0.0 : value.perHour(gear);
		final int allowed = LivingGear.allowedGrade(bot.getLevel());
		final int worn = wornWeaponGrade(shop, gear);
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
			double bestGain = 0.0;
			for (LivingGear.Piece piece : shop.exchange(town, coupon))
			{
				// At the grade its level allows, or below it while what it wears is lower still (a bot past D grade saves for its own grade
				// meanwhile, see weaponReserve), and only a weapon that beats its own.
				if (((piece.grade() < allowed) && (piece.grade() <= worn)) || (LivingGear.target(gear, piece, fit, bot.getLevel(), withEnchants(bot, shop.items())) != LivingGear.Slot.WEAPON))
				{
					continue;
				}
				final Map<LivingGear.Slot, Integer> trial = new EnumMap<>(LivingGear.Slot.class);
				trial.putAll(gear);
				LivingGear.put(trial, LivingGear.Slot.WEAPON, piece, withEnchants(bot, shop.items()));
				final double gain = LivingGear.gain(gear, LivingGear.Slot.WEAPON, piece, fit, withEnchants(bot, shop.items()));
				final double score = (value == null) ? gain : value.perHour(trial);
				// A weapon of a higher grade than the one it wears (or none) is taken on its stats alone (FPC-548): the valuation caps kills
				// at the zone's respawn share, so armed and unarmed both hit the cap and it saw no gain, and the bot bought a no-grade
				// stop-gap while holding coupons. Mages rated unarmed near the cap made it worse.
				if ((value != null) && valuationVetoes(score, now, piece.grade(), worn))
				{
					continue; // the valuation says it earns no more than what it wears
				}
				if ((best == null) || (score > bestScore) || ((score == bestScore) && (gain > bestGain)))
				{
					best = piece;
					bestScore = score;
					bestGain = gain;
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
	 * @param score what the coupon weapon earns by the gear valuation
	 * @param now what the bot's own gear earns by it
	 * @param pieceGrade the coupon weapon's grade
	 * @param wornGrade the grade of the weapon it wears, -1 for none
	 * @return whether the valuation keeps the bot from swapping: only for a weapon no higher in grade than its own (FPC-548)
	 */
	static boolean valuationVetoes(double score, double now, int pieceGrade, int wornGrade)
	{
		return (score <= now) && (pieceGrade <= wornGrade);
	}

	/** @return the grade of the weapon it wears, or -1 when it wears none */
	static int wornWeaponGrade(GearShop shop, Map<LivingGear.Slot, Integer> gear)
	{
		final Integer worn = gear.get(LivingGear.Slot.WEAPON);
		final LivingGear.Piece piece = (worn == null) ? null : shop.items().piece(worn);
		return (piece == null) ? -1 : piece.grade();
	}

	/** @return whether it wears a weapon below the grade its level allows, or none, once it is past no-grade (FPC-534) */
	static boolean belowGradeWeapon(ColdBot bot, GearShop shop, Map<LivingGear.Slot, Integer> gear)
	{
		final int allowed = LivingGear.allowedGrade(bot.getLevel());
		return (allowed > 0) && (wornWeaponGrade(shop, gear) < allowed);
	}

	/**
	 * Buys gear piece by piece on a town visit (see {@link LivingGear#shop}) and sells what it replaces.
	 * @param bridgeOnly money is held for a paid quest stop: only the stop-gap weapon of an unarmed bot is bought
	 */
	/**
	 * Whether its shadow weapon ran out since the last check. Only the time it hunted or fought with it counts (a player takes a shadow
	 * weapon off between hunts: its mana runs only while it is worn), so the road and the town do not wear it (FPC-562). Checked as a town
	 * visit begins, before the coupon trip and the stop-gap weapon are weighed, so an unarmed bot gets a weapon in the same visit (FPC-561).
	 * A spare weapon in its bag goes on at once (FPC-563). Each check takes the time counted so far, so a visit that is put off rolls nothing twice.
	 */
	static void wearShadowWeapon(ColdBot bot, long now, Context context, List<DecisionLog.Event> events)
	{
		final long used = bot.getShadowMs();
		bot.setShadowMs(0L);
		final GearShop shop = context.gear();
		if ((shop == null) || (bot.getGear() == null))
		{
			return;
		}
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		final Integer weapon = gear.get(LivingGear.Slot.WEAPON);
		// Its gear held for a test: the test kit's weapon neither wears out nor is sold (the rest of the visit already sees HELD).
		final int minutes = ((weapon == null) || (fit == LivingGear.HELD)) ? 0 : shop.shadowMinutes(weapon);
		if ((minutes <= 0) || !LivingGear.wornOut(bot.getId(), now, used, minutes))
		{
			return;
		}
		final LivingGear.Piece worn = shop.items().piece(weapon);
		gear.remove(LivingGear.Slot.WEAPON);
		setGear(bot, gear, shop);
		events.add(new DecisionLog.Event(null, "Its " + ((worn == null) ? "shadow weapon" : worn.name()) + " wore out"));
		wearSaved(bot, context, events); // the spare weapon it kept in its bag (FPC-563)
	}

	/**
	 * @return the best weapon in its bag it can wear (no shadow piece), kept as a spare while it wears a shadow weapon, or 0: a shadow weapon wears
	 *         out, and with no coupon left or no exchange in town it would otherwise hunt unarmed (FPC-563)
	 */
	static int spareWeapon(ColdBot bot, GearShop shop, Map<Integer, Long> held)
	{
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		final Integer worn = gear.get(LivingGear.Slot.WEAPON);
		final LivingGear.Piece wornPiece = (worn == null) ? null : shop.items().piece(worn);
		if ((wornPiece == null) || !wornPiece.shadow())
		{
			return 0;
		}
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		if (fit == LivingGear.HELD)
		{
			return 0;
		}
		final Map<LivingGear.Slot, Integer> bare = new EnumMap<>(LivingGear.Slot.class);
		bare.putAll(gear);
		bare.remove(LivingGear.Slot.WEAPON);
		LivingGear.Piece best = null;
		for (Map.Entry<Integer, Long> entry : held.entrySet())
		{
			final LivingGear.Piece piece = ((entry.getValue() > 0L) && shop.wearable(entry.getKey())) ? shop.items().piece(entry.getKey()) : null;
			if ((piece == null) || (piece.kind() != LivingGear.Kind.WEAPON) || piece.shadow() || (LivingGear.target(bare, piece, fit, bot.getLevel(), shop.items()) != LivingGear.Slot.WEAPON))
			{
				continue;
			}
			final int power = fit.mage() ? piece.mAtk() : piece.pAtk();
			final int bestPower = (best == null) ? -1 : (fit.mage() ? best.mAtk() : best.pAtk());
			if ((power > bestPower) || ((power == bestPower) && (piece.itemId() < best.itemId())))
			{
				best = piece;
			}
		}
		return (best == null) ? 0 : best.itemId();
	}

	/** Picks up a Q234 weapon a crafter made for the bot (its order is ready in this town): it pays what it owes and puts the weapon in its bag, not on. */
	static void takeFateWeapon(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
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

	/**
	 * A weapon a crafter made for the bot that waits in this town is taken when the bot wears no weapon or only a shadow one, even one it swapped
	 * a coupon for on an earlier visit: a shadow weapon wears out, the ordered one does not (FPC-580, Nick). It pays what it owes and wears the
	 * weapon; the shadow weapon it wore is given up. A weapon it cannot pay for yet waits, and a coupon still rearms it meanwhile (FPC-578).
	 * @return whether it took its weapon
	 */
	static boolean takeWeaponOrder(ColdBot bot, Town town, Context context, Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, List<DecisionLog.Event> events)
	{
		final GearShop shop = context.gear();
		final Workshop workshop = context.workshop();
		final GearOrders.Order order = ((workshop == null) || (shop == null) || (fit == LivingGear.HELD)) ? null : workshop.gearOrder(bot.getId());
		if ((order == null) || (order.state() != GearOrders.State.READY) || !town.name().equals(order.town()) || (bot.getAdena() < order.due()) || !shop.wearable(order.productId()))
		{
			return false;
		}
		final LivingGear.Piece piece = shop.items().piece(order.productId());
		final Integer worn = gear.get(LivingGear.Slot.WEAPON);
		final LivingGear.Piece wornPiece = (worn == null) ? null : shop.items().piece(worn);
		if ((piece == null) || (piece.kind() != LivingGear.Kind.WEAPON) || piece.shadow() || ((worn != null) && ((wornPiece == null) || !wornPiece.shadow())))
		{
			return false; // not a weapon, or it wears a real weapon: its shopping weighs the order as any offer
		}
		final Map<LivingGear.Slot, Integer> bare = new EnumMap<>(LivingGear.Slot.class);
		bare.putAll(gear);
		bare.remove(LivingGear.Slot.WEAPON);
		if ((LivingGear.target(bare, piece, fit, bot.getLevel(), shop.items()) != LivingGear.Slot.WEAPON) || !workshop.gearTrade(bot.getId(), town.name(), order.productId(), order.due()))
		{
			return false;
		}
		bot.setAdena(bot.getAdena() - order.due());
		EconomyLedger.get().money(EconomyLedger.Flow.GEAR, bot, town.name(), order.due());
		EconomyLedger.get().vanished(EconomyLedger.Vanish.GEAR_FROM_BOTS, town.name(), order.due()); // counted, not vanished (FPC-540)
		for (int itemId : LivingGear.put(gear, LivingGear.Slot.WEAPON, piece, shop.items()))
		{
			final LivingGear.Piece off = shop.items().piece(itemId);
			if ((off != null) && !off.shadow() && (off.sellPrice() > 0))
			{
				bot.getItems().takeIn(itemId, 1L); // a real weapon it took off (a two-hander's shield, say) goes to its bag
			}
		}
		setGear(bot, gear, shop);
		events.add(new DecisionLog.Event(null, "Took the " + piece.name() + " " + workshop.crafterName(order.crafter()) + " made for it in " + town.name() + " for " + DecisionLog.num(order.due()) + " adena" + ((wornPiece != null) ? (" and put away its " + wornPiece.name()) : "")));
		return true;
	}

	static void shopGear(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events, long now, boolean bridgeOnly)
	{
		final GearShop shop = context.gear();
		if (shop == null)
		{
			return;
		}
		takeFateWeapon(bot, town, context, events);
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot); // (its shadow weapon's wear was checked as the visit began: wearShadowWeapon)
		final Workshop workshop = context.workshop();
		final boolean smithed = smithDual(bot, town, context, gear, fit, dualBudget(bot, town, context), events); // also before its adena is read
		final boolean collected = !smithed && takeWeaponOrder(bot, town, context, gear, fit, events); // its ordered weapon before any coupon (FPC-580)
		long adena = bot.getAdena();
		final List<String> old = new ArrayList<>();
		final List<String> broke = new ArrayList<>();
		final List<String> shared = new ArrayList<>();
		final List<String> gifts = new ArrayList<>();
		long sold = 0;
		long traded = 0; // of what it sold, what the town trader paid
		long ordered = 0; // FPC-540: what its new gear wish orders hold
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
		locked.addAll(LivingGear.giftLocked(bot.getGifts(), gear, bot.getLevel(), shop.items())); // a gift a real player gave it is not replaced before a higher grade opens (FPC-520)
		if (smithed || collected)
		{
			locked.add(LivingGear.Slot.WEAPON); // its new dual, or the weapon it ordered: the weapon slot is done for this visit
		}
		// A shadow weapon for a coupon comes before any weapon for adena, and the weapon slot is then left alone this visit. A piece it
		// ordered that waits here does not hold the swap back (FPC-578, Nick): Morlin's Leather Boots order in Gludio kept it from swapping a
		// coupon after its shadow weapon wore out, and it hunted and raided unarmed. A weapon it ordered and can pay for was taken above instead.
		final CouponSwap swap = (smithed || collected) ? null : couponPick(bot, town, context, gear, fit);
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
			// A shadow weapon below its grade is a stop-gap: a weapon of its grade it can pay for on this visit still replaces it (FPC-533).
			if (swap.piece().grade() >= LivingGear.allowedGrade(bot.getLevel()))
			{
				locked.add(LivingGear.Slot.WEAPON);
			}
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
			// Below its grade's weapon, armor and jewelry wait until it can buy that weapon (FPC-512); a piece it ordered and pays for here is not held up.
			final long open = Math.max(0L, (paying ? rawUpgradeBudget(bot, cash, context) : upgradeBudget(bot, cash, context)) - bot.getGradeReserve());
			final long budget = paying ? open : afterWeaponReserve(open, weaponReserve(bot, town, context, gear, fit, offers));
			final List<LivingGear.Change> bought = shopPieces(bot, town, context, gear, fit, budget, offers, withEnchants(bot, shop.items()), locked);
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
				if (!secondHandBuy && !change.shop() && (change.piece().grade() > 0) && (context.storage() != null))
				{
					// FPC-540: nobody sells it here; it asks the other bots for it first, with a gear wish order (or waits on the one it has).
					// Graded gear only: no grade gear goes to the NPC vendor, never into a bot's order, so such an order could never fill.
					final long orderHeld = context.storage().orderGear(bot, town.name(), change.piece().itemId(), change.slot().ordinal(), adena + change.price());
					if (orderHeld >= 0L)
					{
						adena += change.price() - orderHeld;
						ordered += orderHeld;
						undo(gear, change, shop.items()); // its old piece stays on, and the slot waits for the order this visit
						if (orderHeld > 0L)
						{
							events.add(new DecisionLog.Event(null, "Posted a buy order in " + town.name() + " for " + change.piece().name() + " at " + DecisionLog.num(orderHeld) + " adena (held): asks the other bots before buying it from nowhere"));
						}
						continue;
					}
				}
				if (secondHandBuy)
				{
					EconomyLedger.get().vanished(EconomyLedger.Vanish.GEAR_FROM_BOTS, town.name(), change.price()); // counted, not vanished (FPC-540)
					events.add(new DecisionLog.Event(null, "Bought " + LivingGear.describe(change, fit) + " second-hand in " + town.name() + " for " + DecisionLog.num(change.price()) + " adena"));
				}
				else
				{
					if ((workshop != null) && workshop.gearTrade(bot.getId(), town.name(), change.piece().itemId(), change.price())) // her piece for this hunter: it changes hands and she is paid what it owed
					{
						EconomyLedger.get().vanished(EconomyLedger.Vanish.GEAR_FROM_BOTS, town.name(), change.price()); // counted, not vanished (FPC-540)
					}
					if (!change.shop())
					{
						EconomyLedger.get().vanished(EconomyLedger.Vanish.GEAR_TRADE, town.name(), change.price()); // GearTrade: nobody sold it (FPC-536)
					}
					events.add(new DecisionLog.Event(null, "Bought " + LivingGear.describe(change, fit) + (change.shop() ? (" in " + town.name()) : " from another player") + " for " + DecisionLog.num(change.price()) + " adena"));
				}
				for (int itemId : change.removed())
				{
					final LivingGear.Piece piece = shop.items().piece(itemId);
					if ((piece != null) && bot.isGift(itemId) && (context.storage() != null))
					{
						bot.getItems().takeIn(itemId, 1L); // a gift is never sold: it goes to its bag (FPC-520)
						gifts.add(piece.name());
					}
					else if ((piece != null) && ClanHooks.giveOutgrown(bot, itemId, context))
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
		if (!gifts.isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Put its old " + String.join(", ", gifts) + " in its bag: a gift from a player, never sold"));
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
		EconomyLedger.get().money(EconomyLedger.Flow.GEAR, bot, town.name(), bot.getAdena() - adena - ordered); // what its gear wish orders hold is booked as BUY_ORDERS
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

	/**
	 * @return the money a bot can put toward a bridge weapon: its cash less what it owes the Merchant for a gear order. What it holds for a
	 *         paid quest stop is not kept from it: it never hunts unarmed to save for a quest (FPC-511)
	 */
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
		return Math.max(0L, cash - owed);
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
		if (!_bridgeWeapon || (shop == null) || (town == null) || (gear.get(LivingGear.Slot.WEAPON) != null) || (couponPick(bot, town, context, gear, fit) != null))
		{
			return null; // (the Merchant gets one too since FPC-574: she hunts between her craft trips, and lost her worn-out shadow weapon for good)
		}
		final boolean coupons = weaponCover(bot, town, context, gear, fit) == GearRules.Cover.COUPONS; // it holds coupons and this town cannot swap them
		if (coupons && (couponTripTown(bot, town, context) != null))
		{
			return null; // it goes on to swap them in another town right after this visit: no stop-gap for the way (FPC-549)
		}
		final long budget = coupons ? 0L : Math.max(0L, upgradeBudget(bot, cash, context) - bot.getGradeReserve() - questCost(bot, context));
		return LivingGear.bridgeWeapon(gear, fit, bot.getLevel(), budget, bridgeCash(bot, cash, context), offers, shop.items());
	}

	/** @return the price of the cheapest weapon an unarmed bot could bridge with here, to hold back from the grocer; 0 when it wears one or can afford none */
	static long bridgeHold(ColdBot bot, Town town, Context context)
	{
		final GearShop shop = context.gear();
		if (!_bridgeWeapon || (shop == null))
		{
			return 0L; // (the Merchant too holds its weapon money from the grocer since FPC-574: it hunts as well)
		}
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		if ((gear.get(LivingGear.Slot.WEAPON) != null) || (couponPick(bot, town, context, gear, fit) != null) || ((weaponCover(bot, town, context, gear, fit) == GearRules.Cover.COUPONS) && (couponTripTown(bot, town, context) != null)))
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
		if (usedStock)
		{
			EconomyLedger.get().vanished(EconomyLedger.Vanish.GEAR_FROM_BOTS, town.name(), change.price()); // counted, not vanished (FPC-540)
		}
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
	static void dropHennas(ColdBot bot, Context context, List<DecisionLog.Event> events)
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
	static void shopHennas(ColdBot bot, Town town, Context context, List<DecisionLog.Event> events)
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
		for (BotHennas.Dye dye : BotHennas.pick(hennaRole(bot, context), worn, book.allowed(bot.getClassId()), slots, budget, book.base(bot.getClassId())))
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
	 * gear rules a chest the armor table ranks lower than the worn one is left off. A live bot's pick-up (PhantomManager.livingReviewBag) uses it too.
	 * @param items the enchanted view of what it wears (its +N pieces count, as findDrops weighs them): withEnchants(bot, shop.items()) cold, its
	 *            live levels hot
	 */
	static List<LivingGear.Change> wearDrops(ColdBot bot, GearShop shop, Map<LivingGear.Slot, Integer> gear, List<LivingGear.Piece> pieces, LivingGear.Items items)
	{
		final GearRules.Params rules = _gearRules;
		final LivingGear.Fit classFit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		final Map<LivingGear.Slot, Integer> wornGifts = LivingGear.wornGifts(bot.getGifts(), gear, shop.items());
		if (!wornGifts.isEmpty())
		{
			// A gift a real player gave it stays on until a piece of a higher grade comes along (FPC-520).
			final List<LivingGear.Piece> open = new ArrayList<>();
			for (LivingGear.Piece piece : pieces)
			{
				if ((piece != null) && !LivingGear.giftBlocks(piece, wornGifts))
				{
					open.add(piece);
				}
			}
			pieces = open;
		}
		List<LivingGear.Piece> allowed = pieces;
		if (rules != null)
		{
			final GearRules.Wearer wearer = wearerOf(bot, classFit);
			allowed = new ArrayList<>();
			for (LivingGear.Piece piece : pieces)
			{
				if ((piece != null) && GearRules.chestAllowed(gear, piece, wearer, bot.getLevel(), rules, shop.armor(), items))
				{
					allowed.add(piece);
				}
			}
		}
		if (rules == null)
		{
			return LivingGear.wearDrops(gear, allowed, classFit, bot.getLevel(), items);
		}
		// A chest of another armor type the table ranks higher for its role (a heavy fighter's light set) is weighed in its own
		// armor type, as the shopping list weighs it; the rest are then weighed in the armor type it wears after that.
		final GearRules.Wearer wearer = wearerOf(bot, classFit);
		final List<LivingGear.Change> worn = new ArrayList<>();
		final List<LivingGear.Piece> rest = new ArrayList<>();
		for (LivingGear.Piece piece : allowed)
		{
			final LivingGear.Fit now = GearRules.wornFit(gear, classFit, wearer, bot.getLevel(), items, shop.armor());
			final boolean crossType = (piece.kind() == LivingGear.Kind.CHEST) && !piece.type().equals(now.armor()) && (shop.armor().scores(wearer.role(), LivingGear.allowedGrade(bot.getLevel()), piece.itemId()) != null);
			if (!crossType)
			{
				rest.add(piece);
			}
			else if (GearRules.chestAllowed(gear, piece, wearer, bot.getLevel(), rules, shop.armor(), items))
			{
				worn.addAll(LivingGear.wearDrops(gear, List.of(piece), GearRules.withArmor(classFit, piece.type()), bot.getLevel(), items));
			}
		}
		worn.addAll(LivingGear.wearDrops(gear, rest, GearRules.wornFit(gear, classFit, wearer, bot.getLevel(), items, shop.armor()), bot.getLevel(), items));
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
		final LivingGear.Items items = withEnchants(bot, shop.items()); // a dropped piece is weighed against its enchanted gear
		final LivingGear.Fit fit = fitOf(bot, shop);
		final List<LivingGear.Piece> pieces = new ArrayList<>();
		final List<String> kept = new ArrayList<>();
		long loot = 0;
		for (int itemId : dropped)
		{
			final LivingGear.Piece piece = shop.items().piece(itemId); // a found copy is +0, whatever the worn one of its id is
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
		final List<LivingGear.Change> worn = wearDrops(bot, shop, gear, pieces, withEnchants(bot, shop.items()));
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
	 * Its chest keys go with it in the bag, as a player carries them: the hunt opens chests only with what it carries, and the town visit had put
	 * the kept keys in its warehouse, where they were never used again (FPC-564). Old rows bring theirs out on the next visit.
	 * @param kept what it keeps (the keys of its level and its Thief Keys for Unlock are among them)
	 * @param stored what the visit put in the warehouse; the keys taken back out are taken off it
	 * @return the keys it took out that were stored on earlier visits
	 */
	private static Map<Integer, Long> carryChestKeys(ColdBot bot, Map<Integer, Long> kept, Map<Integer, Long> stored)
	{
		final Map<Integer, Long> fetched = new TreeMap<>();
		for (int keyItem : ChestRules.CARRIED)
		{
			final long moved = bot.getItems().carryOut(keyItem, kept.getOrDefault(keyItem, 0L));
			if (moved <= 0L)
			{
				continue;
			}
			final long justStored = Math.min(moved, stored.getOrDefault(keyItem, 0L));
			if (justStored > 0L)
			{
				stored.merge(keyItem, -justStored, Long::sum);
				stored.remove(keyItem, 0L);
			}
			if (moved > justStored)
			{
				fetched.put(keyItem, moved - justStored);
			}
		}
		return fetched;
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
	static Map<Integer, Long> keep(ColdBot bot, Context context, Map<Integer, Long> found, boolean forClan)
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
		// A real player's character on autopilot (negative row id) holds back no soul crystals, gemstones or enchant scrolls: it never uses them
		// here, so it sells them as on main. The quest items below it keeps, as on main.
		final boolean pilot = bot.getId() < 0;
		// Its soul crystal is never sold (specialAbility), nor the gemstones its weapon's recipe of that crystal takes.
		for (Map.Entry<Integer, Long> entry : held.entrySet())
		{
			final int[] crystal = pilot ? null : SoulCrystals.of(entry.getKey());
			if (crystal != null)
			{
				keep.put(entry.getKey(), entry.getValue());
				final Integer weapon = (bot.getGear() == null) ? null : gearOf(bot).get(LivingGear.Slot.WEAPON);
				final SoulCrystals.Recipe recipe = (weapon == null) ? null : SoulCrystals.best(SoulCrystals.recipes(weapon), ZoneCombat.roleOf(bot.getClassId()) == ZoneCombat.Role.MAGE, crystal[0]);
				if ((recipe != null) && (recipe.gems() > 0L))
				{
					keep.merge(recipe.gemId(), Math.min(recipe.gems(), held.getOrDefault(recipe.gemId(), 0L)), Math::max);
				}
			}
		}
		// Enchant scrolls of its grade (or the next, soon) wait for its gear (enchantGear).
		if (_enchanting && !pilot)
		{
			for (Map.Entry<Integer, Long> entry : held.entrySet())
			{
				final Enchanting.Scroll scroll = Enchanting.scroll(entry.getKey());
				if ((scroll != null) && usableScroll(bot, scroll, context))
				{
					final long kept = Math.min(entry.getValue(), ColdLife.scrollsKept(bot, scroll, context)); // as many as its gear takes; the rest is listed (FPC-605)
					if (kept > 0L)
					{
						keep.put(entry.getKey(), kept);
					}
				}
			}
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
		for (int gift : bot.getGifts())
		{
			final long count = held.getOrDefault(gift, 0L);
			if (count > 0L)
			{
				keep.put(gift, count); // gear a real player gave it is never sold (FPC-520)
			}
		}
		if (held.containsKey(FishRewards.PROOF))
		{
			keep.put(FishRewards.PROOF, held.get(FishRewards.PROOF)); // no shop buys a Proof of Catching a Fish: kept for the guild's skills
		}
		final long fragments = held.getOrDefault(DimensionalRifts.FRAGMENT, 0L);
		if ((fragments > 0L) && DimensionalRifts.runs() && DimensionalRifts.keepsFragments(bot.getLevel()))
		{
			keep.put(DimensionalRifts.FRAGMENT, fragments); // never sold: they pay the Dimensional Rift entry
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
			final LivingGear.Items items = withEnchants(bot, shop.items()); // as wearing weighs them (findDrops): a drop that loses to its +N piece is not kept
			final List<LivingGear.Piece> pieces = new ArrayList<>();
			for (Map.Entry<Integer, Long> entry : held.entrySet())
			{
				final LivingGear.Piece piece = shop.wearable(entry.getKey()) ? shop.items().piece(entry.getKey()) : null; // a bag copy is +0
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
		if ((shop != null) && (bot.getGear() != null))
		{
			final int spare = spareWeapon(bot, shop, held);
			if (spare != 0)
			{
				keep.merge(spare, 1L, Math::max); // one spare weapon while it wears a shadow one (FPC-563)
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
		// Its chest keys stay with it while it uses them (a key that fits the chests of its level, and Thief Keys for Unlock): only the others sell.
		final Map<Integer, Integer> known = SkillPlanner.decode(bot.getSkills());
		final int unlock = (known == null) ? 0 : known.getOrDefault(ChestRules.UNLOCK_SKILL, 0);
		for (int keyItem : ChestRules.CARRIED)
		{
			final long keys = held.getOrDefault(keyItem, 0L);
			if ((keys > 0L) && ChestRules.keeps(keyItem, bot.getLevel(), unlock))
			{
				keep.merge(keyItem, keys, Long::sum);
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
			return GearRules.wish(gearOf(bot), fit, wearerOf(bot, fit), bot.getLevel(), upgradeBudget(bot, bot.getAdena(), context), offersIn(shop, town, bot.getId()), withEnchants(bot, shop.items()), rules, shop.armor(), resaleIn(bot, town, context, shop), gearValue(bot, context), weaponCover(bot, town, context, gearOf(bot), fit));
		}
		final LivingGear.Fit classFit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		return coveredWish(weaponCover(bot, town, context, gearOf(bot), classFit), gearOf(bot), classFit, bot.getLevel(), offersIn(shop, town, bot.getId()), withEnchants(bot, shop.items()), gearValue(bot, context), gearHorizon(bot, context), wishCap(bot, context));
	}

	/** @return how far its gear is behind what its level allows (higher is weaker; 0 without gear kept per slot) */
	public static int gearBehind(ColdBot bot, Context context)
	{
		final GearShop shop = context.gear();
		return ((shop == null) || (bot.getGear() == null)) ? 0 : LivingGear.behind(gearOf(bot), bot.getLevel(), shop.items());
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
		collectGear(bot, context, events);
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
		ColdLifeCrafting.learnOwnRecipes(bot, context, events); // before anything is sold: a recipe it found and can use is learned, not listed (FPC-638)
		crystallize(bot, town, context, events);
		fishingGuild(bot, town, context, events);
		final BotItems.Catalog catalog = storage.catalog();
		final Map<Integer, Long> kept = keep(bot, context);
		final BotItems.Visit visit = bot.getItems().visit(kept, storage.warehouseLimit(bot), catalog, storage.market(bot, town.name()));
		final Map<Integer, Long> stored = new TreeMap<>(visit.stored());
		final Map<Integer, Long> fetched = carryChestKeys(bot, kept, stored);
		long traded = 0;
		final Map<Integer, Long> listed = new TreeMap<>();
		final Map<Integer, Long> ordered = new TreeMap<>();
		long orderPay = 0L;
		final Map<Integer, Long> toTrader = new TreeMap<>();
		for (Map.Entry<Integer, Long> entry : visit.traded().entrySet())
		{
			// FPC-539: other bots' buy orders for it come first, paid from the adena they hold.
			final long[] intoOrders = storage.sellToOrders(bot, town.name(), entry.getKey(), entry.getValue());
			final long left = entry.getValue() - intoOrders[0];
			if (intoOrders[0] > 0L)
			{
				ordered.put(entry.getKey(), intoOrders[0]);
				orderPay = Math.min(ColdEconomy.MAX_ADENA, orderPay + intoOrders[1]);
			}
			if (left < 1L)
			{
				continue;
			}
			if (storage.listLoot(bot, town.name(), entry.getKey(), left))
			{
				// FPC-537: the hunter's own listing, paid when it sells (or by the trader once it waited long enough).
				listed.put(entry.getKey(), left);
				EconomyLedger.get().move(EconomyLedger.Move.HUNTED, town.name(), entry.getKey(), left, 0L);
				continue;
			}
			// Paid once: the items are the trader's from here on, and what a buyer pays for them later goes to no bot.
			toTrader.put(entry.getKey(), left);
			final long unit = Math.max(0L, storage.traderPrice(entry.getKey()));
			final long adena = ((unit > 0L) && (left > (ColdEconomy.MAX_ADENA / unit))) ? ColdEconomy.MAX_ADENA : (unit * left);
			traded = Math.min(ColdEconomy.MAX_ADENA, traded + adena);
			storage.toTrader(bot, town.name(), entry.getKey(), left);
			EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_TRADER, town.name(), entry.getKey(), left, adena);
		}
		if (orderPay > 0L)
		{
			EconomyLedger.get().money(EconomyLedger.Flow.BOT_TRADE_IN, bot, town.name(), orderPay);
			bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + orderPay));
			paid += orderPay;
		}
		if (!ordered.isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Sold " + describe(ordered, storage) + " into other bots' buy orders in " + town.name() + " for " + DecisionLog.num(orderPay) + " adena"));
		}
		if (traded > 0)
		{
			EconomyLedger.get().money(EconomyLedger.Flow.TRADER_SALES, bot, town.name(), traded);
			bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + traded));
		}
		if (!listed.isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Put " + describe(listed, storage) + " up for sale in " + town.name() + " (paid when it sells)"));
		}
		if (!toTrader.isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Sold " + describe(toTrader, storage) + " to the trader in " + town.name() + " for " + DecisionLog.num(traded) + " adena"));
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
		if (!stored.isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Put " + describe(stored, storage) + " in its warehouse to keep"));
		}
		if (!fetched.isEmpty())
		{
			events.add(new DecisionLog.Event(null, "Took " + describe(fetched, storage) + " out of its warehouse to carry for the chests"));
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
		final List<LivingGear.Change> worn = wearDrops(bot, shop, gearOf(bot), List.of(piece), withEnchants(bot, shop.items()));
		return worn.isEmpty() ? 0 : Math.max(0, worn.get(0).gain());
	}

	/** Puts on the saved pieces it can wear now and that beat what it wears; what it takes off goes into its bag. */
	static void wearSaved(ColdBot bot, Context context, List<DecisionLog.Event> events)
	{
		final GearShop shop = context.gear();
		if ((shop == null) || (bot.getGear() == null))
		{
			return;
		}
		final LivingGear.Items items = withEnchants(bot, shop.items()); // its +N pieces count, as findDrops weighs them
		final List<LivingGear.Piece> pieces = new ArrayList<>();
		final ColdQuest.State fate = (context.quests() == null) ? null : questState(bot, context);
		final boolean onFate = (fate != null) && !fate.finished() && fate.quests().contains(234); // Q234's weapon waits in the bag for Reorin, never put on
		for (Map.Entry<Integer, Long> entry : bot.getItems().held().entrySet())
		{
			final LivingGear.Piece piece = (shop.wearable(entry.getKey()) && !(onFate && FATE_WEAPONS.contains(entry.getKey()))) ? shop.items().piece(entry.getKey()) : null; // a plain bag copy is +0
			final List<BotSpares.Spare> spares = (piece == null) ? List.of() : bot.getSpares().of(entry.getKey()); // a copy it took off keeps its +N (FPC-484), the best first
			for (int copy = 0; (piece != null) && (copy < Math.min(2L, entry.getValue())); copy++)
			{
				pieces.add((copy < spares.size()) ? Enchanting.boost(piece, spares.get(copy).enchant()) : piece);
			}
		}
		if (pieces.isEmpty())
		{
			return;
		}
		final LivingGear.Fit fit = fitOf(shop, bot.getClassId(), bot.getId(), bot.getLevel());
		final Map<LivingGear.Slot, Integer> gear = gearOf(bot);
		final List<LivingGear.Change> worn = wearDrops(bot, shop, gear, pieces, withEnchants(bot, shop.items()));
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

	/** @return the potions it likes to carry: the class's flat stock, or enough for the stock minutes of the potions it needs in its zone (at most {@link ColdLife#POTION_STOCK_MAX}) when that is more */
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

	static SupplyPlanner.Params supplyFor(ColdBot bot, Context context)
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
	static long trainingBudget(ColdBot bot, long adena, Context context)
	{
		return upgradeBudget(bot, adena, context);
	}

	/**
	 * @return what a bot may spend on itself (gear, skills): what is left above its full operating reserve. The Merchant is a
	 *         trader first: she also keeps her working capital for crafting and shots, and spends only a share of what is above that
	 */
	static long upgradeBudget(ColdBot bot, long adena, Context context)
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
	static long rawUpgradeBudget(ColdBot bot, long adena, Context context)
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
	 * Adds potions bought in units ({@link ColdBot#getPotions}) as the kind they were priced for ({@link #pricesFor}): the
	 * HP paid for, in whole potions of that kind. The kinds stay apart, so a level 20 bot keeps the Lesser potions it had.
	 */
	static void addBoughtPotions(ColdBot bot, Context context, long units)
	{
		if (units <= 0L)
		{
			return;
		}
		final LivingSupplies.PotionKind kind = LivingSupplies.bestPotion(bot.getLevel(), Math.max(0.0, bot.getPotionRate()), context.priceBook()::listPrice);
		final int itemId = (kind == null) ? LivingSupplies.potionIdFor(bot.getLevel()) : kind.itemId();
		bot.addPotions(itemId, Math.max(1L, Math.round((units * LivingSupplies.unitHeal(bot.getLevel())) / LivingSupplies.healOf(itemId))));
	}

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

	/**
	 * @return where a bot walking into this town heads: the grocer, else the arrival point
	 */
	static Point shopsOf(Town town)
	{
		return (town.grocer() != null) ? town.grocer() : town.arrival();
	}
}
