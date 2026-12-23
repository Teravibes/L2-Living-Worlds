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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;

import org.l2jmobius.gameserver.livingpop.BotItems;
import org.l2jmobius.gameserver.livingpop.ClassPath;
import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.ColdQuest;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.Crafters;
import org.l2jmobius.gameserver.livingpop.Crystallizer;
import org.l2jmobius.gameserver.livingpop.ColdSeedPlan;
import org.l2jmobius.gameserver.livingpop.DecisionLog;
import org.l2jmobius.gameserver.livingpop.DropYield;
import org.l2jmobius.gameserver.livingpop.ManorPlanner;
import org.l2jmobius.gameserver.livingpop.MerchantPlanner;
import org.l2jmobius.gameserver.livingpop.GearPlanner;
import org.l2jmobius.gameserver.livingpop.GearSources;
import org.l2jmobius.gameserver.livingpop.BotStores;
import org.l2jmobius.gameserver.livingpop.GearCrafting;
import org.l2jmobius.gameserver.livingpop.GearOrders;
import org.l2jmobius.gameserver.livingpop.ShotCrafting;
import org.l2jmobius.gameserver.livingpop.BuyOrders;
import org.l2jmobius.gameserver.livingpop.TownStock;
import org.l2jmobius.gameserver.livingpop.WantedList;
import org.l2jmobius.gameserver.livingpop.GearRules;
import org.l2jmobius.gameserver.livingpop.GiveItems;
import org.l2jmobius.gameserver.livingpop.GoalPlanner;
import org.l2jmobius.gameserver.livingpop.LivingGear;
import org.l2jmobius.gameserver.livingpop.LivingSupplies;
import org.l2jmobius.gameserver.livingpop.ZoneCombat;
import org.l2jmobius.gameserver.livingpop.SupplyPlanner;
import org.l2jmobius.gameserver.livingpop.TravelLeg;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;

/** Standalone Shopping behavior characterizations. */
public class LivingShoppingTest extends LivingTestFixtures
{
	public static void main(String[] args) throws Exception
	{
		testSaleReservationsAndAmmo();
		testGearSources();
		testSupplies();
		testSuppliesByGrade();
		testSupplyReserveAndShop();
		testDropYield();
		testTownStock();
		testHunterListings();
		testTownStockTotals();
		testBuyOrders();
		testGearWishOrders();
		testShotStalls();
		testMerchant();
		testGearStreak();
		testLootSale();
		testGearPayback();
		testGearFillAfterPayback();
		testGearMilestone();
		testMerchantGearErrand();
		testWantedList();
		testLootSupplies();
		testGearRulesBasket();
		testSecondHandGear();
		testGearRules();
		testGearShopping();
		testGearDrops();
		testBotItems();
		testTownTraders();
		testGearShopSafety();
		testNotPlayerWeaponSold();
		testWeaponRules();
		testHeldGearKept();
		testGearTripBudget();
		testBotStores();
		testManorPlanner();
		testGearGuardrails();
		testDropUnwearable();
		testGifts();
		testGiveBagGifts();
		testGiveBagGearCheck();
		testShedAboveGrade();
		System.out.println("LivingShoppingTest: " + (_checks - _failures) + "/" + _checks + " checks passed.");
		if (_failures > 0) { System.exit(1); }
	}

	static void testSuppliesByGrade() throws Exception
	{
		// Potions are held per kind: reaching level 20 changes the unit they are counted in, not what the bot carries.
		final ColdBot young = new ColdBot();
		young.setLevel(15);
		young.setPotions(30L);
		check("a level 15 bot buys Lesser Healing Potions", (young.getPotionCount(1060) == 30L) && (young.getPotions() == 30L));
		young.setLevel(25);
		check("at level 25 its 30 Lesser potions count as 10 units", (young.getPotionCount(1060) == 30L) && (young.getPotions() == 10L));
		young.setPotions(20L);
		check("topping up adds Healing Potions, nothing converts", (young.getPotionCount(1060) == 30L) && (young.getPotionCount(1061) == 10L) && (young.getPotions() == 20L));
		young.drinkPotions(5L);
		check("it drinks its Lesser potions first", (young.getPotionCount(1060) == 15L) && (young.getPotionCount(1061) == 10L));
		check("the kinds encode for the row", "1060:15,1061:10".equals(young.encodePotions()));
		final ColdBot loaded = new ColdBot();
		loaded.setLevel(25);
		loaded.decodePotions(young.encodePotions(), 999L);
		check("and decode back the same", "1060:15,1061:10".equals(loaded.encodePotions()) && (loaded.getPotions() == young.getPotions()));
		final ColdBot legacy = new ColdBot();
		legacy.setLevel(25);
		legacy.decodePotions(null, 7L);
		check("a row from before kinds were kept reads as the kind its level bought", (legacy.getPotionCount(1061) == 7L) && (legacy.getPotions() == 7L));
		legacy.decodePotions("", 7L);
		check("an empty kinds column means none", legacy.getPotions() == 0L);

		// Arrows are a real stock: one item, encoded for the row, fired one an attack.
		final ColdBot archer = new ColdBot();
		archer.setArrows(1341, 500L);
		check("arrows encode for the row", "1341:500".equals(archer.encodeArrows()));
		final ColdBot reread = new ColdBot();
		reread.decodeArrows(archer.encodeArrows());
		check("and decode back the same", (reread.getArrowItem() == 1341) && (reread.getArrows() == 500L));
		reread.setArrows(1341, 0L);
		check("no arrows encode as none", (reread.encodeArrows() == null) && (reread.getArrowItem() == 0));
		ColdLife.useArrows(archer, 100.0, 3.0);
		check("100 kills of 3 attacks fire 300 arrows", archer.getArrows() == 200L);
		ColdLife.useArrows(archer, 1000.0, 3.0);
		check("it never fires more than it has", (archer.getArrows() == 0L) && (archer.encodeArrows() == null));
		check("arrows by grade are the Interlude arrows", (LivingSupplies.arrowIdForGrade(0) == 17) && (LivingSupplies.arrowIdForGrade(1) == 1341) && (LivingSupplies.arrowIdForGrade(5) == 1345) && (LivingSupplies.arrowGrade(1343) == 3) && (LivingSupplies.arrowGrade(1835) == -1));

		// Out of arrows is as urgent as out of potions; a quarter of a batch left sends it ahead of soulshots.
		final SupplyPlanner.Params params = supply();
		final GoalPlanner.Plan out = GoalPlanner.plan(new GoalPlanner.View(45, 1_000_000L, 10L, 5000L, 2L, 4, true, "Near Woods", 40, 50, null, null, null, null, null, null, null, null, 0, null, null, null, null, "Arrows low (0 of 2,000)", null, true), prices(), params);
		check("an archer out of arrows goes to town for them", (out.chosen().goal() == GoalPlanner.Goal.TOWN) && "arrows".equals(out.chosen().key()) && (out.chosen().priority() == 80));
		final GoalPlanner.Plan broke = GoalPlanner.plan(new GoalPlanner.View(45, 1_000_000L, 10L, 5000L, 2L, 4, true, "Near Woods", 40, 50, null, null, null, null, null, null, null, null, 0, null, null, null, null, "Arrows low (0 of 2,000)", "it could only buy 3", true), prices(), params);
		check("one that cannot afford them keeps hunting", broke.chosen().goal() == GoalPlanner.Goal.HUNT);

		// In town an archer buys a batch at the grocer's price for its bow's grade, and sells arrows of an old grade.
		final ColdLife.Context base = context(0);
		final Map<Integer, Long> listed = Map.of(17, 1L, 1341, 2L, 1342, 4L, 1343, 6L, 1344, 10L, 1345, 20L);
		final ColdLife.PriceBook book = new ColdLife.PriceBook()
		{
			@Override
			public SupplyPlanner.Prices prices(int level, int gearTier)
			{
				return LivingTravelTest.prices();
			}

			@Override
			public long listPrice(int itemId)
			{
				return listed.getOrDefault(itemId, 0L);
			}

			@Override
			public long vendorPrice(int itemId)
			{
				return listed.getOrDefault(itemId, 0L) / 2L;
			}
		};
		final ColdLife.Context context = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), book, new HashMap<>(), new Random(7));
		final int arrow = LivingSupplies.arrowIdForGrade(ZoneCombat.gradeOfTier(4, context.supply().gearTierLevelStep()));
		final ColdBot hawkeye = bot(45, "Near Woods", 1_000_000L, 10L, 2L, 0);
		hawkeye.setClassId(9);
		hawkeye.setTown("Alpha");
		hawkeye.setActivity(ColdLife.IN_TOWN);
		hawkeye.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> log = new ArrayList<>();
		LivingTravelTest.runUntil(hawkeye, 1L, context, log, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("an archer with no arrows buys a batch of its grade", (hawkeye.getArrowItem() == arrow) && (hawkeye.getArrows() == LivingSupplies.arrowBatch()));
		check("at the grocer's price", log.stream().anyMatch(e -> e.text().startsWith("Bought 2,000 arrows (item " + arrow + ") in Alpha for " + DecisionLog.num(2000L * listed.get(arrow)) + " adena")));
		final ColdBot outgrown = bot(45, "Near Woods", 1_000_000L, 10L, 2L, 0);
		outgrown.setClassId(9);
		outgrown.setArrows(17, 300L);
		outgrown.setTown("Alpha");
		outgrown.setActivity(ColdLife.IN_TOWN);
		outgrown.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> outLog = new ArrayList<>();
		LivingTravelTest.runUntil(outgrown, 1L, context, outLog, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("arrows its bow cannot fire go to the vendor", outLog.stream().anyMatch(e -> e.text().startsWith("Sold its 300 old arrows (item 17) to the vendor in Alpha")));
		check("and it buys arrows its bow fires", (outgrown.getArrowItem() == arrow) && (outgrown.getArrows() == LivingSupplies.arrowBatch()));
		final ColdBot stocked = bot(45, "Near Woods", 1_000_000L, 10L, 2L, 0);
		stocked.setClassId(9);
		stocked.setArrows(arrow, 1500L);
		stocked.setTown("Alpha");
		stocked.setActivity(ColdLife.IN_TOWN);
		stocked.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		LivingTravelTest.runUntil(stocked, 1L, context, new ArrayList<>(), b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("with over half a batch it buys none", stocked.getArrows() == 1500L);
		final ColdBot fighter = bot(45, "Near Woods", 1_000_000L, 10L, 2L, 0);
		fighter.setClassId(1);
		fighter.setTown("Alpha");
		fighter.setActivity(ColdLife.IN_TOWN);
		fighter.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		LivingTravelTest.runUntil(fighter, 1L, context, new ArrayList<>(), b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("a bot without a bow buys no arrows", (fighter.getArrows() == 0L) && (fighter.getArrowItem() == 0));

		// No buy and resell loop: a trader pays 1.2 times the vendor price, half the reference, so 0.6 of what arrows cost.
		for (int grade = 1; grade <= 5; grade++)
		{
			final int id = LivingSupplies.arrowIdForGrade(grade);
			check("grade " + grade + " arrows sell to a trader for less than they cost", ((book.vendorPrice(id) * 120L) / 100L) < book.listPrice(id));
		}
	}

	static void testSupplies()
	{
		check("lesser potions below level 20", LivingSupplies.potionIdFor(19) == 1060);
		check("healing potions from level 20", LivingSupplies.potionIdFor(20) == 1061);
		check("no-grade shots for starter gear", LivingSupplies.soulshotIdFor(0) == 1835);
		check("D-grade shots from gear level 20", LivingSupplies.soulshotIdFor(20) == 1463);
		check("S-grade shots from gear level 76", LivingSupplies.soulshotIdFor(76) == 1467);
		check("the scroll is 736", LivingSupplies.SCROLL_OF_ESCAPE == 736);
	}

	static void testSupplyReserveAndShop()
	{
		final SupplyPlanner.Params params = supply();
		check("reserve floor", SupplyPlanner.reserve(1, 100L, params) == 500L);
		check("reserve per level", SupplyPlanner.reserve(10, 1000L, params) == 2500L);
		check("reserve fraction", SupplyPlanner.reserve(10, 100_000L, params) == 10_000L);
		check("no soulshots before the newbie reward", SupplyPlanner.soulshotTarget(false, params) == 0L);
		check("soulshot stock is minutes of hunting", SupplyPlanner.soulshotTarget(true, params) == 2160L);
		final SupplyPlanner.Params noGrade = params.noGrade(false, 5);
		check("before D grade no soulshots are bought, potions only for emergencies", (SupplyPlanner.soulshotTarget(true, noGrade) == 0L) && (noGrade.potionStock() == 5) && (params.noGrade(false, 50).potionStock() == params.potionStock()) && (SupplyPlanner.soulshotTarget(true, params.noGrade(true, 5)) == 2160L));
		final SupplyPlanner.Purchase ngShop = SupplyPlanner.shop(15, 100_000L, 2L, 0L, 0L, 1, true, prices(), noGrade);
		check("a no-grade shopping trip buys 5 potions and no soulshots", (ngShop.soulshots() == 0L) && (ngShop.potions() == 5L));

		// Tight budget: 2500 reserve out of 3500 leaves 1000: two scrolls (800) first, then potions up to the floor (4 of 10, 360) even
		// though only 200 is left above the reserve, and no more past the floor.
		final SupplyPlanner.Purchase tight = SupplyPlanner.shop(10, 3500L, 0L, 0L, 5000L, 1, true, prices(), params);
		check("scrolls are bought first", tight.escapes() == 2L);
		check("then potions up to the floor, from the reserve if need be", tight.potions() == 4L);
		check("the reserve pays only for the floor", (3500L - tight.cost()) == (2500L - 160L));
		check("the potion floor is a third of the stock", SupplyPlanner.potionFloor(params) == 4L);
		final SupplyPlanner.Purchase roomy = SupplyPlanner.shop(10, 4500L, 2L, 0L, 5000L, 1, true, prices(), params);
		check("above the floor potions come only from above the reserve", (roomy.potions() == 10L) && ((4500L - roomy.cost()) >= 2500L));

		// One Scroll of Escape is always bought, from the reserve if it has to be: 450 adena at level 10 is far under the 2500 reserve.
		final SupplyPlanner.Purchase poorScroll = SupplyPlanner.shop(10, 450L, 0L, 0L, 0L, 1, true, prices(), params);
		check("a bot under its reserve still buys its first scroll", (poorScroll.escapes() == 1L) && (poorScroll.potions() == 0L) && (poorScroll.soulshots() == 0L) && (poorScroll.cost() == 400L));
		check("but only the first one from the reserve", SupplyPlanner.shop(10, 900L, 1L, 0L, 0L, 1, true, prices(), params).escapes() == 0L);
		check("and not what it cannot pay for", SupplyPlanner.shop(10, 300L, 0L, 0L, 0L, 1, true, prices(), params).escapes() == 0L);

		final SupplyPlanner.Purchase rich = SupplyPlanner.shop(20, 500_000L, 2L, 10L, 0L, 1, true, prices(), params);
		check("an unlocked tier is bought when affordable", rich.upgraded());
		check("soulshots are topped up to the stock", rich.soulshots() == 2160L);
		check("nothing needed buys nothing", !SupplyPlanner.shop(10, 500_000L, 2L, 10L, 5000L, 1, true, prices(), params).any());

		// Soulshots come in a batch of at least 200 or not at all (7 adena each, 2500 reserve at level 10).
		check("a nearly full bot does not top up a handful of soulshots", SupplyPlanner.shop(10, 500_000L, 2L, 10L, 2000L, 1, true, prices(), params).soulshots() == 0L);
		check("a bot that can afford only 50 soulshots buys none", !SupplyPlanner.shop(10, 2850L, 2L, 10L, 0L, 1, true, prices(), params).any());
		check("a bot that can afford 200 soulshots buys them", SupplyPlanner.shop(10, 3900L, 2L, 10L, 0L, 1, true, prices(), params).soulshots() == 200L);
		final SupplyPlanner.Params anyAmount = new SupplyPlanner.Params(10, 0.25, 30, 0.2, 2, 500L, 250L, 0.10, 12.0, 6.0, 50_000L, 10, 0L);
		check("no minimum buys any amount", SupplyPlanner.shop(10, 2850L, 2L, 10L, 0L, 1, true, prices(), anyAmount).soulshots() == 50L);
	}

	static void testGearPayback()
	{
		// What a set of gear earns an hour in this made-up zone: the weapon matters a little, the armor a lot, jewelry not at all.
		final GearPlanner.Valuation armorMatters = worn -> (30.0 * stat(worn, true)) + (200.0 * stat(worn, false));
		final List<LivingGear.Offer> shopWindow = List.of(new LivingGear.Offer(PIECES.get(11), 2500L, true), new LivingGear.Offer(PIECES.get(22), 4000L, true), new LivingGear.Offer(PIECES.get(41), 1000L, true));

		// Money for one piece only: the old rule buys the weapon (first in shop order), the payback rule buys the chest armor that earns far more.
		final Map<LivingGear.Slot, Integer> oldWay = gear("weapon:10,chest:20,legs:21");
		final List<LivingGear.Change> byRule = LivingGear.shop(oldWay, WARRIOR, 25, 4000L, shopWindow, GEAR_ITEMS);
		check("the stat rule buys the weapon first with money for one piece", !byRule.isEmpty() && (byRule.get(0).slot() == LivingGear.Slot.WEAPON));
		final Map<LivingGear.Slot, Integer> newWay = gear("weapon:10,chest:20,legs:21");
		final List<LivingGear.Change> byPayback = GearPlanner.shop(newWay, WARRIOR, 25, 4000L, shopWindow, GEAR_ITEMS, Set.of(), armorMatters, 24.0);
		check("the payback rule buys the armor that earns the most back", (byPayback.size() == 1) && (byPayback.get(0).slot() == LivingGear.Slot.CHEST) && (byPayback.get(0).piece().itemId() == 22));
		check("what it replaces is reported and the gear is updated in place", byPayback.get(0).removed().contains(20) && (newWay.get(LivingGear.Slot.CHEST) == 22));

		// With enough money it buys both, the better payback first, and never the ring that changes nothing.
		final Map<LivingGear.Slot, Integer> rich = gear("weapon:10,chest:20,legs:21");
		final List<LivingGear.Change> all = GearPlanner.shop(rich, WARRIOR, 25, 100_000L, shopWindow, GEAR_ITEMS, Set.of(), armorMatters, 24.0);
		check("with the money it buys the armor, then the weapon", (all.size() == 2) && (all.get(0).slot() == LivingGear.Slot.CHEST) && (all.get(1).slot() == LivingGear.Slot.WEAPON));
		check("it never buys a ring that earns nothing", all.stream().noneMatch(c -> c.slot() == LivingGear.Slot.RING1));
		// The stat rule's wish: the weapon first, unless it costs more than the bot can earn before its next grade; then the chest armor.
		check("the stat rule wishes for the weapon first", LivingGear.wish(gear("weapon:10,chest:20,legs:21"), WARRIOR, 25, shopWindow, GEAR_ITEMS).slot() == LivingGear.Slot.WEAPON);
		final LivingGear.Change capped = LivingGear.wish(gear("weapon:10,chest:20,legs:21"), WARRIOR, 25, shopWindow, GEAR_ITEMS, 2000L);
		check("a weapon and armor out of reach are passed over for the ring it can reach", (capped != null) && (capped.slot() == LivingGear.Slot.RING1) && (capped.piece().itemId() == 41));
		check("nothing within reach wishes for nothing", LivingGear.wish(gear("weapon:10,chest:20,legs:21"), WARRIOR, 25, shopWindow, GEAR_ITEMS, 500L) == null);
		final List<LivingGear.Change> oldRich = LivingGear.shop(gear("weapon:10,chest:20,legs:21"), WARRIOR, 25, 100_000L, shopWindow, GEAR_ITEMS);
		check("the stat rule does buy that ring", oldRich.stream().anyMatch(c -> c.slot() == LivingGear.Slot.RING1));

		// The horizon: a piece that takes longer than that to pay back is not bought.
		final Map<LivingGear.Slot, Integer> shortHorizon = gear("weapon:10,chest:22,legs:23");
		check("a weapon that pays back in about eight hours waits with a four hour horizon", GearPlanner.shop(shortHorizon, WARRIOR, 25, 100_000L, shopWindow, GEAR_ITEMS, Set.of(), armorMatters, 4.0).isEmpty());
		final Map<LivingGear.Slot, Integer> longHorizon = gear("weapon:10,chest:22,legs:23");
		check("and is bought with a twelve hour horizon", GearPlanner.shop(longHorizon, WARRIOR, 25, 100_000L, shopWindow, GEAR_ITEMS, Set.of(), armorMatters, 12.0).stream().anyMatch(c -> c.slot() == LivingGear.Slot.WEAPON));

		// Slots bought earlier on the visit stay as they are.
		final Map<LivingGear.Slot, Integer> locked = gear("weapon:10,chest:20,legs:21");
		check("a locked slot is left alone", GearPlanner.shop(locked, WARRIOR, 25, 100_000L, shopWindow, GEAR_ITEMS, Set.of(LivingGear.Slot.CHEST), armorMatters, 24.0).stream().noneMatch(c -> c.slot() == LivingGear.Slot.CHEST));

		// What it saves up for: the best payback whatever it costs, and nothing when nothing earns its price back.
		final GearPlanner.Pick wish = GearPlanner.wish(gear("weapon:10,chest:20,legs:21"), WARRIOR, 25, shopWindow, GEAR_ITEMS, armorMatters, 24.0);
		check("it saves up for the piece with the best payback", (wish != null) && (wish.change().piece().itemId() == 22) && (wish.paybackHours() < 1.0));
		check("it saves for no ring that would not earn anything", GearPlanner.wish(gear("weapon:10,chest:22,legs:23"), WARRIOR, 25, List.of(new LivingGear.Offer(PIECES.get(41), 1000L, true)), GEAR_ITEMS, armorMatters, 24.0) == null);

		// The sale of the old piece counts toward the cost.
		final GearPlanner.Valuation weaponOnly = worn -> 10.0 * stat(worn, true);
		final Map<LivingGear.Slot, Integer> trade = gear("weapon:11");
		final List<LivingGear.Offer> pricey = List.of(new LivingGear.Offer(PIECES.get(13), 27_500L, true));
		check("an old piece's sale price lowers the cost (25000 net, 300 an hour is 83 hours)", GearPlanner.wish(trade, WARRIOR, 25, pricey, GEAR_ITEMS, weaponOnly, 80.0) == null);
		check("and 90 hours accepts it", GearPlanner.wish(trade, WARRIOR, 25, pricey, GEAR_ITEMS, weaponOnly, 90.0) != null);
		check("with nothing to spend it buys nothing", GearPlanner.shop(gear("weapon:10"), WARRIOR, 25, 0L, shopWindow, GEAR_ITEMS, Set.of(), armorMatters, 24.0).isEmpty());
	}

	/** FPC-354: from level 20 a bot owes itself D grade weapon and armor, weapon first, and saves for a gap it cannot afford. */
	static void testGearMilestone()
	{
		final LivingGear.Piece chestD = new LivingGear.Piece(60, "Chest of D", LivingGear.Kind.CHEST, 1, "HEAVY", false, false, false, 0, 0, 45, 0, 8000L);
		final Map<Integer, LivingGear.Piece> all = new HashMap<>(PIECES);
		all.put(60, chestD);
		final LivingGear.Piece chestC = new LivingGear.Piece(61, "Chest of C", LivingGear.Kind.CHEST, 2, "HEAVY", false, false, false, 0, 0, 70, 0, 90_000L);
		all.put(61, chestC);
		final LivingGear.Items items = all::get;
		final List<LivingGear.Offer> window = List.of(new LivingGear.Offer(PIECES.get(11), 2500L, true), new LivingGear.Offer(PIECES.get(13), 25_000L, true), new LivingGear.Offer(chestD, 16_000L, true), new LivingGear.Offer(PIECES.get(41), 1000L, true), new LivingGear.Offer(chestC, 400_000L, false));

		// Below 20 nothing is owed.
		check("below level 20 there is no milestone", LivingGear.gapWish(gear("weapon:10,chest:22,legs:23"), WARRIOR, 15, window, items, Set.of()) == null);

		// At 25 with a no-grade sword: the D sword is owed first and saved for; a better no-grade sword is not bought instead.
		final LivingGear.Change wish = LivingGear.gapWish(gear("weapon:10,chest:22,legs:23"), WARRIOR, 25, window, items, Set.of());
		check("at level 25 it owes itself the D sword first", (wish != null) && (wish.slot() == LivingGear.Slot.WEAPON) && (wish.piece().itemId() == 13));
		final Map<LivingGear.Slot, Integer> poor = gear("weapon:10,chest:22,legs:23");
		check("with too little money it closes no gap", LivingGear.fillGaps(poor, WARRIOR, 25, 10_000L, window, items, Set.of()).isEmpty());

		// An unfunded weapon does not hold back armor it can buy.
		final Map<LivingGear.Slot, Integer> armorFirst = gear("weapon:10,chest:22,legs:23");
		final List<LivingGear.Change> armor = LivingGear.fillGaps(armorFirst, WARRIOR, 25, 20_000L, window, items, Set.of());
		check("it buys the D chest it can afford while the sword waits", (armor.size() == 1) && (armor.get(0).piece().itemId() == 60) && (armorFirst.get(LivingGear.Slot.WEAPON) == 10));

		// With the money for both, weapon first.
		final List<LivingGear.Change> both = LivingGear.fillGaps(gear("weapon:10,chest:22,legs:23"), WARRIOR, 25, 50_000L, window, items, Set.of());
		check("with the money it closes the weapon gap first, then the chest", (both.size() == 2) && (both.get(0).slot() == LivingGear.Slot.WEAPON) && (both.get(1).piece().itemId() == 60));
		check("jewelry is never a gap", both.stream().noneMatch(c -> c.slot() == LivingGear.Slot.RING1));

		// At 40 a no-grade chest gets the cheap D bridge when the C chest is out of reach; a D chest then owes the C chest.
		final List<LivingGear.Change> bridge = LivingGear.fillGaps(gear("weapon:13,chest:22"), WARRIOR, 40, 30_000L, window, items, Set.of());
		check("at level 40 the D chest is the bridge it can afford", (bridge.size() == 1) && (bridge.get(0).piece().itemId() == 60));
		final List<LivingGear.Change> full = LivingGear.fillGaps(gear("weapon:13,chest:22"), WARRIOR, 40, 500_000L, window, items, Set.of());
		check("with the money it buys the C chest straight away", (full.size() == 1) && (full.get(0).piece().itemId() == 61));
		final LivingGear.Change next = LivingGear.gapWish(gear("weapon:13,chest:60"), WARRIOR, 40, window, items, Set.of());
		check("a D chest at level 40 saves for the C chest", (next != null) && (next.piece().itemId() == 61));
		check("a locked slot is no gap this visit", LivingGear.gapWish(gear("weapon:13,chest:60"), WARRIOR, 40, window, items, Set.of(LivingGear.Slot.CHEST)) == null);
	}

	/** FPC-351: after the payback picks, the money left buys any other good upgrade it can afford, within its grade. */
	static void testGearFillAfterPayback()
	{
		final GearPlanner.Valuation armorMatters = worn -> (30.0 * stat(worn, true)) + (200.0 * stat(worn, false));
		final List<LivingGear.Offer> shopWindow = List.of(new LivingGear.Offer(PIECES.get(11), 2500L, true), new LivingGear.Offer(PIECES.get(22), 4000L, true), new LivingGear.Offer(PIECES.get(41), 1000L, true), new LivingGear.Offer(PIECES.get(13), 25_000L, true));

		// The weapon pays back too slowly for a four hour horizon: the payback rule alone leaves it, the fill buys it.
		final Map<LivingGear.Slot, Integer> slow = gear("weapon:10,chest:22,legs:23");
		final List<LivingGear.Change> filled = GearPlanner.shopThenFill(slow, WARRIOR, 15, 100_000L, shopWindow, GEAR_ITEMS, Set.of(), armorMatters, 4.0);
		check("a weapon that pays back slowly is still bought with the money left", filled.stream().anyMatch(c -> (c.slot() == LivingGear.Slot.WEAPON) && (c.piece().itemId() == 11)) && (slow.get(LivingGear.Slot.WEAPON) == 11));
		check("and so is the ring, once the money has no other use", filled.stream().anyMatch(c -> c.slot() == LivingGear.Slot.RING1));
		check("a grade it has not reached is not bought", filled.stream().noneMatch(c -> c.piece().itemId() == 13));

		// The payback pick comes first and its slot is not shopped again in the fill.
		final Map<LivingGear.Slot, Integer> both = gear("weapon:10,chest:20,legs:21");
		final List<LivingGear.Change> order = GearPlanner.shopThenFill(both, WARRIOR, 15, 100_000L, shopWindow, GEAR_ITEMS, Set.of(), armorMatters, 24.0);
		check("the payback pick comes first", !order.isEmpty() && (order.get(0).slot() == LivingGear.Slot.CHEST));
		check("no slot is bought twice", order.stream().map(LivingGear.Change::slot).distinct().count() == order.size());

		// It never spends more than it has: with money for the armor only, the fill buys nothing more.
		final Map<LivingGear.Slot, Integer> tight = gear("weapon:10,chest:20,legs:21");
		final List<LivingGear.Change> tightBuys = GearPlanner.shopThenFill(tight, WARRIOR, 15, 4500L, shopWindow, GEAR_ITEMS, Set.of(), armorMatters, 24.0);
		check("the fill stays within the money left", tightBuys.stream().mapToLong(LivingGear.Change::price).sum() <= 4500L);

		// A locked slot stays locked in both passes.
		final List<LivingGear.Change> lockedBuys = GearPlanner.shopThenFill(gear("weapon:10,chest:22,legs:23"), WARRIOR, 15, 100_000L, shopWindow, GEAR_ITEMS, Set.of(LivingGear.Slot.WEAPON), armorMatters, 4.0);
		check("a locked slot is left alone by the fill", lockedBuys.stream().noneMatch(c -> c.slot() == LivingGear.Slot.WEAPON));
	}

	static void testMerchant() throws Exception
	{
		final ShotCrafting.Prices prices = ShotCrafting.Prices.standard();
		final ShotCrafting.Recipe ssD = ShotCrafting.byShot(1463);
		final ShotCrafting.Recipe ssC = ShotCrafting.byShot(1464);
		final ShotCrafting.Recipe bspsD = ShotCrafting.byShot(3948);
		final ShotCrafting.Recipe bspsC = ShotCrafting.byShot(3949);
		check("a craft costs its ore plus its crystals", (ShotCrafting.craftCost(ssD, prices) == 1421L) && (ShotCrafting.craftCost(ssC, prices) == 6924L) && (ShotCrafting.craftCost(bspsD, prices) == 4712L) && (ShotCrafting.craftCost(bspsC, prices) == 18798L));
		check("a shot costs 9.1, 14.5, 47.1 and 94.0", Math.abs(ShotCrafting.unitCost(ssD, prices) - 9.109) < 0.01 && Math.abs(ShotCrafting.unitCost(ssC, prices) - 14.546) < 0.01 && Math.abs(ShotCrafting.unitCost(bspsD, prices) - 47.12) < 0.01 && Math.abs(ShotCrafting.unitCost(bspsC, prices) - 93.99) < 0.01);
		check("it never sells below cost plus 1 adena", (ShotCrafting.floorPrice(ssD, prices) == 11L) && (ShotCrafting.floorPrice(ssC, prices) == 16L) && (ShotCrafting.floorPrice(bspsD, prices) == 49L) && (ShotCrafting.floorPrice(bspsC, prices) == 95L));
		check("D shots sell in Gludio, C shots in Giran", "Gludio".equals(ssD.saleTown()) && "Gludio".equals(bspsD.saleTown()) && "Giran".equals(ssC.saleTown()) && "Giran".equals(bspsC.saleTown()));

		final int all = ShotCrafting.bit(ssD) | ShotCrafting.bit(ssC) | ShotCrafting.bit(bspsD) | ShotCrafting.bit(bspsC);
		final Map<Integer, Double> wanted = Map.of(1463, 1000.0, 1464, 500.0, 3948, 100.0, 3949, 50.0);
		final MerchantPlanner.Plan plan = MerchantPlanner.decide(all, 45, wanted, Map.of(), 2.0, 100L, 10_000_000L, prices);
		check("D demand is covered before C", plan.recipe() == ssD);
		check("a batch covers the hours of demand it keeps", (plan.crafts() == 13L) && (plan.shots() == 2028L) && (plan.cost() == 13L * 1421L));
		check("shots already on sale count against the gap", MerchantPlanner.decide(ssD == null ? 0 : ShotCrafting.bit(ssD), 45, wanted, Map.of(1463, 1900L), 2.0, 100L, 10_000_000L, prices).crafts() == 1L);
		check("with D covered it turns to C", MerchantPlanner.decide(all, 45, wanted, Map.of(1463, 5000L, 3948, 5000L), 2.0, 100L, 10_000_000L, prices).recipe() == ssC);
		check("and nothing when all is covered", MerchantPlanner.decide(all, 45, wanted, Map.of(1463, 5000L, 3948, 5000L, 1464, 5000L, 3949, 5000L), 2.0, 100L, 10_000_000L, prices) == null);
		check("below level 40 it makes no C shots", MerchantPlanner.decide(ShotCrafting.bit(ssC), 39, wanted, Map.of(), 2.0, 100L, 10_000_000L, prices) == null);
		check("it crafts what its budget pays for", MerchantPlanner.decide(all, 45, wanted, Map.of(), 2.0, 100L, 3000L, prices).crafts() == 2L);
		check("a trip makes at most its crafts cap", MerchantPlanner.decide(all, 45, Map.of(1463, 1_000_000.0), Map.of(), 2.0, 100L, 100_000_000L, prices).crafts() == 100L);
		check("it learns the recipe hunters want most that its level allows", MerchantPlanner.recipeToLearn(0, 25, wanted) == ssD);
		// B to S: the same plumbing, Giran's shop, and the lowest grade's demand first.
		final ShotCrafting.Recipe ssB = ShotCrafting.byShot(1465);
		final ShotCrafting.Recipe bspsS = ShotCrafting.byShot(3952);
		check("B to S shot recipes are crafted too, sold in Giran", (ssB != null) && (bspsS != null) && (ShotCrafting.byShot(1467) != null) && "Giran".equals(ssB.saleTown()) && (ssB.minLevel() == ShotCrafting.B_LEVEL) && (ShotCrafting.craftCost(ssB, prices) == ((54L * 275L) + 6382L)) && (ShotCrafting.craftCost(bspsS, prices) == ((50L * 440L) + (2L * 22000L))));
		final int upToB = all | ShotCrafting.bit(ssB);
		final Map<Integer, Double> wantedB = Map.of(1464, 500.0, 1465, 500.0);
		check("C demand is covered before B", MerchantPlanner.decide(upToB, 52, wantedB, Map.of(), 2.0, 100L, 10_000_000L, prices).recipe() == ssC);
		final MerchantPlanner.Plan bPlan = MerchantPlanner.decide(upToB, 52, wantedB, Map.of(1464, 5000L), 2.0, 100L, 10_000_000L, prices);
		check("with C covered it makes B shots from B crystals", (bPlan != null) && (bPlan.recipe() == ssB) && (bPlan.crystalItem() == Crystallizer.Yield.crystalItem(3)));
		check("below Create Item 6 it makes no B shots", MerchantPlanner.decide(ShotCrafting.bit(ssB), ShotCrafting.B_LEVEL - 1, wantedB, Map.of(), 2.0, 100L, 10_000_000L, prices) == null);
		check("a recipe it knows is not learned again", MerchantPlanner.recipeToLearn(ShotCrafting.bit(ssD), 25, wanted) == bspsD);
		check("C recipes wait for level 40", MerchantPlanner.recipeToLearn(ShotCrafting.bit(ssD) | ShotCrafting.bit(bspsD), 39, wanted) == null);

		check("an empty shop asks the full markup over the floor", MerchantPlanner.price(11L, 0L, 2000.0, 0.5) == 17L);
		check("the price falls as the shop fills", MerchantPlanner.price(11L, 1000L, 2000.0, 0.5) == 14L);
		check("a shop with enough for the demand sells at the floor", (MerchantPlanner.price(11L, 2000L, 2000.0, 0.5) == 11L) && (MerchantPlanner.price(11L, 9000L, 2000.0, 0.5) == 11L));
		check("with no demand it is the floor too", MerchantPlanner.price(11L, 0L, 0.0, 0.5) == 11L);

		// The trip: buys its materials in Giran, sits on the isle, reads a scroll, sells in Gludio.
		final ZoneCatalog catalog = ZoneCatalog.parse(MERCHANT_XML);
		final List<String> listed = new ArrayList<>();
		final Set<Integer> bought = new HashSet<>();
		final Map<String, Long> shotStock = new HashMap<>();
		final List<String> sold = new ArrayList<>();
		final List<Integer> recipeWants = new ArrayList<>();
		final ColdLife.Workshop workshop = new ColdLife.Workshop()
		{
			@Override
			public ShotCrafting.Prices prices()
			{
				return ShotCrafting.Prices.standard();
			}

			@Override
			public Map<Integer, Double> wanted()
			{
				return Map.of(1463, 1000.0);
			}

			@Override
			public long onSale(String town, int shotItemId)
			{
				return shotStock.getOrDefault(town + ":" + shotItemId, 0L);
			}

			@Override
			public int shotFor(ColdBot bot)
			{
				return (bot.getLevel() >= 50) ? 1464 : 1463;
			}

			@Override
			public long buyBack(int shotItemId, long count)
			{
				if ((shotItemId != 1463) && (shotItemId != 1464))
				{
					return -1L;
				}
				shotStock.merge("Gludio:" + shotItemId, count, Long::sum);
				return count * 14L;
			}

			@Override
			public long shotPrice(String town, int shotItemId)
			{
				return 14L;
			}

			@Override
			public boolean buyShots(String town, int shotItemId, long count, long unitPrice)
			{
				final long held = shotStock.getOrDefault(town + ":" + shotItemId, 0L);
				if (held < count)
				{
					return false;
				}
				shotStock.put(town + ":" + shotItemId, held - count);
				sold.add(town + ":" + shotItemId + ":" + count + ":" + unitPrice);
				return true;
			}

			@Override
			public String recipeTown(int recipeItemId, String preferred)
			{
				return (recipeItemId == 1804) && !bought.contains(1804) ? "Giran" : null;
			}

			@Override
			public boolean wantRecipe(ColdBot crafter, String town, int recipeItemId, long now)
			{
				return recipeWants.add(recipeItemId);
			}

			@Override
			public long recipePrice(int recipeItemId)
			{
				return 5000L;
			}

			@Override
			public boolean buyRecipe(String town, int recipeItemId, long price)
			{
				return bought.add(recipeItemId);
			}

			@Override
			public void list(String town, long owner, int shotItemId, long count)
			{
				listed.add(town + ":" + owner + ":" + shotItemId + ":" + count);
				shotStock.merge(town + ":" + shotItemId, count, Long::sum); // what she lists is on sale, so the demand is covered
			}

			@Override
			public long craftMs()
			{
				return 30 * 60_000L;
			}

			@Override
			public double hoursOfStock()
			{
				return 2.0;
			}

			@Override
			public long maxCrafts()
			{
				return 100L;
			}
		};
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0, 6.0, 40);
		final ColdLife.Context context = new ColdLife.Context(catalog, supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, null, null, null, null, workshop);
		final ColdBot merchant = bot(25, "Hunt", 100_000L, 10L, 2L, 0);
		merchant.setClassId(56);
		merchant.setName("Sateya");
		merchant.setTown("Giran");
		merchant.setActivity(ColdLife.IN_TOWN);
		merchant.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> log = new ArrayList<>();
		final long escapesBefore = merchant.getEscapes();
		long now = LivingTravelTest.runUntil(merchant, 1L, context, log, b -> ColdLife.DELIVERING.equals(b.getActivity()));
		check("Sateya changes class to Artisan, whatever its id", (ClassPath.next(53, 1L, "Sateya") == 56) && (ClassPath.next(53, 1L, "Other") != -1));
		check("it learned the recipe from the town's stock", (merchant.getRecipes() & ShotCrafting.bit(ssD)) != 0);
		check("it carries the shots it will craft to Gludio", (merchant.getCarryItem() == 1463) && (merchant.getCarryCount() == 2028L) && "Gludio".equals(merchant.getCarryTown()));
		// FPC-555: it crafts in Giran at once, as a player crafts where it stands; no trip to Devil's Isle, no scroll back.
		check("it crafts the batch in Giran at once", log.stream().anyMatch(e -> e.text().startsWith("Crafted 2,028 shots (item 1463) in Giran")) && log.stream().noneMatch(e -> e.text().contains("Devil's Isle")));
		check("it reads no Scroll of Escape", merchant.getEscapes() == escapesBefore);
		check("it heads to Gludio to sell", "Gludio".equals(merchant.getTown()) && listed.isEmpty());
		LivingTravelTest.runUntil(merchant, now, context, log, b -> !ColdLife.DELIVERING.equals(b.getActivity()));
		check("the shots go on sale in Gludio under its id", listed.equals(List.of("Gludio:1:1463:2028")) && (merchant.getCarryCount() == 0L));
		check("then it goes back to hunting", ColdLife.TO_ZONE.equals(merchant.getActivity()));
		check("a recipe in a town's stock is bought, not posted as a want", recipeWants.isEmpty());

		// FPC-574: an unarmed crafter (its shadow weapon wore out) buys its stop-gap weapon before the craft trip spends its adena on materials.
		shotStock.clear(); // the hunters want shots again
		final ColdLife.Context armory = new ColdLife.Context(catalog, supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, null, null, gearContext().gear(), null, workshop);
		final ColdBot unarmed = bot(25, "Hunt", 100_000L, 10L, 2L, 0);
		unarmed.setClassId(118); // a crafter whose class row trains swords: the class table decides the weapon types, and an Artisan's blunt and pole weapons are not in this shop
		unarmed.setName("Sateya");
		unarmed.setRecipes(ShotCrafting.bit(ssD));
		unarmed.setTown("Giran");
		unarmed.setGear("chest:22,legs:23");
		unarmed.setActivity(ColdLife.IN_TOWN);
		unarmed.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> unarmedLog = new ArrayList<>();
		LivingTravelTest.runUntil(unarmed, 1L, armory, unarmedLog, b -> ColdLife.DELIVERING.equals(b.getActivity()));
		final int boughtAt = indexOf(unarmedLog, "Bought ");
		final int craftedAt = indexOf(unarmedLog, "Crafted ");
		check("an unarmed crafter buys a stop-gap weapon first", unarmed.getGear().contains("weapon:") && (boughtAt >= 0));
		check("and still crafts with the rest", (craftedAt > boughtAt) && (unarmed.getCarryCount() > 0L));

		// FPC-444: a shot crafter that lacks a recipe no town's stock holds posts it on the wanted list for the hunters.
		merchant.setRecipes(0);
		merchant.setTown("Giran");
		merchant.setActivity(ColdLife.IN_TOWN);
		merchant.setLeg(TravelLeg.stay(new Point(0, 0, 0), now, 0L));
		LivingTravelTest.runUntil(merchant, now, context, log, b -> !recipeWants.isEmpty());
		check("a recipe no town holds is posted as a want (FPC-444)", recipeWants.contains(1804) && ((merchant.getRecipes() & ShotCrafting.bit(ssD)) == 0));

		// The craft goal: a Merchant who knows her recipes and is well supplied still goes to town when the hunters want
		// shots nobody has on sale. (Before this goal she kept hunting forever: she only crafted when she was in town for
		// something else.)
		shotStock.clear(); // the earlier trip's shots are gone
		listed.clear();
		final ColdBot idle = bot(25, "Hunt", 100_000L, 1_000_000L, 5L, 5200);
		idle.setClassId(56);
		idle.setName("Sateya");
		idle.setRecipes(ShotCrafting.bit(ssD));
		idle.setSoulshots(10_000_000L);
		idle.setGearTier(9);
		final List<DecisionLog.Event> idleLog = new ArrayList<>();
		boolean crafted = false;
		boolean back = false;
		int cycles = 0;
		for (int hour = 1; hour <= 12; hour++)
		{
			ColdLife.advance(idle, hour * 3_600_000L, 3_600_000L, context, idleLog);
			crafted |= ColdLife.CRAFTING.equals(idle.getActivity()) || ColdLife.DELIVERING.equals(idle.getActivity());
			back |= crafted && ColdLife.HUNTING.equals(idle.getActivity());
		}
		for (DecisionLog.Event e : idleLog)
		{
			cycles += e.text().startsWith("Decided to go to town: Hunters want") ? 1 : 0;
		}
		check("an idle, well-supplied Merchant goes to town to craft what the hunters want", crafted && (idle.getRecipes() != 0));
		check("she crafts once: shots on sale cover the demand, so she does not loop", (cycles == 1) && listed.contains("Gludio:" + idle.getId() + ":1463:2028"));
		check("and then she is back hunting", back && ColdLife.HUNTING.equals(idle.getActivity()) && "Hunt".equals(idle.getZone()));

		// Blockers: nothing worth crafting, no money, no scroll for the isle, goods still to sell, or not the Merchant.
		shotStock.clear();
		final ColdBot poor = bot(25, "Hunt", 300L, 1_000_000L, 5L, 5200);
		poor.setClassId(56);
		poor.setName("Sateya");
		poor.setRecipes(ShotCrafting.bit(ssD));
		poor.setSoulshots(10_000_000L);
		poor.setGearTier(9);
		final List<DecisionLog.Event> poorLog = new ArrayList<>();
		ColdLife.advance(poor, 3_600_000L, 3_600_000L, context, poorLog);
		check("with no money to craft with she keeps hunting", ColdLife.HUNTING.equals(poor.getActivity()) && (poor.getTown() == null));

		shotStock.clear();
		final ColdBot noRecipe = bot(25, "Hunt", 100_000L, 1_000_000L, 5L, 5200);
		noRecipe.setClassId(56);
		noRecipe.setName("Sateya");
		noRecipe.setSoulshots(10_000_000L);
		noRecipe.setGearTier(9);
		bought.add(1804); // the town no longer stocks the recipe she lacks
		ColdLife.advance(noRecipe, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("with no recipe and none in stock she keeps hunting", ColdLife.HUNTING.equals(noRecipe.getActivity()) && (noRecipe.getTown() == null));
		bought.remove(1804);

		shotStock.clear();
		final ColdBot noScroll = bot(25, "Hunt", 100_000L, 1_000_000L, 0L, 5200);
		noScroll.setClassId(56);
		noScroll.setName("Sateya");
		noScroll.setRecipes(ShotCrafting.bit(ssD));
		noScroll.setSoulshots(10_000_000L);
		noScroll.setGearTier(9);
		final List<DecisionLog.Event> noScrollLog = new ArrayList<>();
		ColdLife.advance(noScroll, 3_600_000L, 3_600_000L, context, noScrollLog);
		check("without a Scroll of Escape she still goes to craft: there is no isle to leave (FPC-555)", noScrollLog.stream().noneMatch(e -> e.text().contains("no way to the isle")) && (noScroll.getTown() != null));

		shotStock.clear();
		final ColdBot carrying = bot(25, "Hunt", 100_000L, 1_000_000L, 5L, 5200);
		carrying.setClassId(56);
		carrying.setName("Sateya");
		carrying.setRecipes(ShotCrafting.bit(ssD));
		carrying.setSoulshots(10_000_000L);
		carrying.setGearTier(9);
		carrying.setCarry(1463, 100L, "Gludio");
		ColdLife.advance(carrying, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("with unsold goods in her bag she keeps hunting", ColdLife.HUNTING.equals(carrying.getActivity()) && (carrying.getTown() == null));

		shotStock.clear();
		final ColdBot artisan = bot(25, "Hunt", 100_000L, 1_000_000L, 5L, 5200);
		artisan.setClassId(56);
		artisan.setRecipes(ShotCrafting.bit(ssD));
		artisan.setSoulshots(10_000_000L);
		artisan.setGearTier(9);
		ColdLife.advance(artisan, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("an Artisan that is not Sateya never gets a craft errand", ColdLife.HUNTING.equals(artisan.getActivity()) && (artisan.getTown() == null));

		shotStock.clear();
		final ColdBot control = bot(25, "Hunt", 100_000L, 1_000_000L, 5L, 5200);
		control.setClassId(56);
		control.setName("Sateya");
		control.setRecipes(ShotCrafting.bit(ssD));
		control.setSoulshots(10_000_000L);
		control.setGearTier(9);
		ColdLife.advance(control, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("the control Merchant with the same stock, money and scrolls does set off", ColdLife.CRAFTING.equals(control.getActivity()) || (control.getTown() != null));

		// Priorities: supplies and gear first, then her business, then the trainer.
		final SupplyPlanner.Prices bookPrices = prices();
		final GoalPlanner.View base = new GoalPlanner.View(25, 100_000L, 1_000_000L, 10_000_000L, 5L, 9, true, "Hunt", 15, 50, null, null, null, "new skills", null, null, null, null, "shots", null);
		check("craft beats the trainer", "craft".equals(GoalPlanner.plan(base, bookPrices, supply(), false).chosen().key()));
		final GoalPlanner.View gear = new GoalPlanner.View(25, 100_000L, 1_000_000L, 10_000_000L, 5L, 9, true, "Hunt", 15, 50, null, null, null, "new skills", null, "better gloves", null, "gloves", "shots", null);
		check("gear beats craft", "gloves".equals(GoalPlanner.plan(gear, bookPrices, supply(), false).chosen().key()));
		final GoalPlanner.View dry = new GoalPlanner.View(25, 100_000L, 0L, 10_000_000L, 5L, 9, true, "Hunt", 15, 50, null, null, null, "new skills", null, null, null, null, "shots", null);
		check("no potions beats craft", "potions".equals(GoalPlanner.plan(dry, bookPrices, supply(), false).chosen().key()));
		final GoalPlanner.View blocked = new GoalPlanner.View(25, 100_000L, 1_000_000L, 10_000_000L, 5L, 9, true, "Hunt", 15, 50, null, null, null, "new skills", null, null, null, null, "shots", "no scroll");
		check("a blocked craft errand is passed over for the trainer", "skills".equals(GoalPlanner.plan(blocked, bookPrices, supply(), false).chosen().key()));

		final ColdBot warrior = bot(25, "Hunt", 100_000L, 10L, 2L, 0);
		warrior.setClassId(56); // an Artisan too, but not the Merchant
		warrior.setTown("Giran");
		warrior.setActivity(ColdLife.IN_TOWN);
		warrior.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		LivingTravelTest.runUntil(warrior, 1L, context, new ArrayList<>(), b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("an Artisan that is not Sateya does not craft", !ColdLife.CRAFTING.equals(warrior.getActivity()) && (warrior.getRecipes() == 0));

		// Nobody else takes the Merchant's decisions: a bot named Sateya that is not yet an Artisan does not craft either,
		// and a bot with another name never changes into an Artisan by her rule.
		final ColdBot girl = bot(12, "Hunt", 100_000L, 10L, 2L, 0);
		girl.setName("Sateya");
		girl.setClassId(53);
		girl.setTown("Giran");
		girl.setActivity(ColdLife.IN_TOWN);
		girl.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		LivingTravelTest.runUntil(girl, 1L, context, new ArrayList<>(), b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("Sateya as a young Dwarven Fighter keeps hunting", !ColdLife.CRAFTING.equals(girl.getActivity()) && (girl.getRecipes() == 0));
		int artisans = 0;
		for (long id = 1; id <= 200; id++)
		{
			artisans += (ClassPath.next(53, id, "Dwarf" + id) == 56) ? 1 : 0;
		}
		check("other dwarves still pick their class by id, so not all become Artisans", (artisans > 0) && (artisans < 200));
		check("the Merchant's class path is Artisan then Warsmith", (ClassPath.next(56, 1L, "Sateya") == 57));
		// FPC-469: with a population running, its dwarves split half and half by birth order, the first an Artisan.
		check("by birth order the dwarves take Artisan and Scavenger in turn", (ClassPath.dwarfLineByRank(0) == 56) && (ClassPath.dwarfLineByRank(1) == 54) && (ClassPath.dwarfLineByRank(2) == 56));
		ClassPath.setDwarfLine(id -> (id == 3L) ? 56 : (id == 4L) ? 54 : -1);
		check("the population's split decides a Dwarven Fighter's line and its gear class", (ClassPath.next(53, 3L, "Dwarf3") == 56) && (ClassPath.next(53, 4L, "Dwarf4") == 54) && (ClassPath.gearClass(53, 3L) == ClassPath.gearClass(56, 3L)));
		check("Sateya stays an Artisan, and other classes are untouched", (ClassPath.next(53, 4L, "Sateya") == 56) && (ClassPath.next(0, 4L, "Someone") == ClassPath.next(0, 4L)));
		ClassPath.setDwarfLine(null);
		check("without a population the per-bot pick is back", ClassPath.next(53, 3L, "Dwarf3") == ClassPath.next(53, 3L));

		// The Merchant is a Warsmith between levels 40 and 76 and must still craft there.
		check("Artisan, Warsmith and Maestro all craft", ColdLife.isCrafter(56) && ColdLife.isCrafter(57) && ColdLife.isCrafter(118) && !ColdLife.isCrafter(53) && !ColdLife.isCrafter(58));
		final ColdBot smith = bot(45, "Hunt", 100_000L, 10L, 2L, 0);
		smith.setClassId(57);
		smith.setRecipes(ShotCrafting.bit(ssD));
		smith.setName("Sateya");
		smith.setTown("Giran");
		smith.setActivity(ColdLife.IN_TOWN);
		smith.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		LivingTravelTest.runUntil(smith, 1L, context, new ArrayList<>(), b -> ColdLife.DELIVERING.equals(b.getActivity()));
		check("as a Warsmith the Merchant still crafts", ColdLife.DELIVERING.equals(smith.getActivity()) && (smith.getCarryCount() > 0L));

		// A hunter that fires D shots buys them only from the shop in Gludio: it goes there, and the shots leave the stock.
		final ColdBot hunter = bot(25, "Hunt", 100_000L, 10L, 2L, 0);
		hunter.setSoulshots(0L);
		hunter.setTown("Giran");
		hunter.setActivity(ColdLife.IN_TOWN);
		hunter.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> hunterLog = new ArrayList<>();
		LivingTravelTest.runUntil(hunter, 1L, context, hunterLog, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("with the shop empty it does not travel for shots and buys none from the grocer", ColdLife.TO_ZONE.equals(hunter.getActivity()) && (hunter.getSoulshots() == 0L) && sold.isEmpty());
		shotStock.put("Gludio:1463", 5000L);
		hunter.setTown("Giran");
		hunter.setActivity(ColdLife.IN_TOWN);
		hunter.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		LivingTravelTest.runUntil(hunter, 1L, context, hunterLog, b -> "Gludio".equals(b.getTown()) && !ColdLife.TO_TOWN.equals(b.getActivity()) && !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("with shots in the Gludio shop it goes there and buys them", (hunter.getSoulshots() > 0L) && (sold.size() == 1) && sold.get(0).startsWith("Gludio:1463:") && sold.get(0).endsWith(":14"));
		check("the shots left the stock", shotStock.get("Gludio:1463") == (5000L - hunter.getSoulshots()));
		check("and they cost the shop price", hunter.getAdena() <= (100_000L - (hunter.getSoulshots() * 14L)));

		// Old shots are sold to the vendor once the shots a bot fires change.
		final ColdBot upgrader = bot(25, "Hunt", 10_000L, 10L, 2L, 0);
		upgrader.setSoulshots(3000L);
		upgrader.setShotItem(1835);
		upgrader.setTown("Giran");
		upgrader.setActivity(ColdLife.IN_TOWN);
		upgrader.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> upLog = new ArrayList<>();
		LivingTravelTest.runUntil(upgrader, 1L, context, upLog, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("its old shots are sold when the shots it fires change", upLog.stream().anyMatch(e -> e.text().startsWith("Sold its 3,000 old shots (item 1835)")) && (upgrader.getShotItem() == 1463));
		final ColdBot steady = bot(25, "Hunt", 10_000L, 10L, 2L, 0);
		steady.setSoulshots(3000L);
		steady.setShotItem(1463);
		steady.setTown("Giran");
		steady.setActivity(ColdLife.IN_TOWN);
		steady.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> steadyLog = new ArrayList<>();
		LivingTravelTest.runUntil(steady, 1L, context, steadyLog, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("shots of the grade it fires are kept", steadyLog.stream().noneMatch(e -> e.text().startsWith("Sold its")) && (steady.getSoulshots() >= 3000L));
		// FPC-570: shots of the kind it fires that sit in its bag and warehouse (picked up or given while it wore another weapon) become its supply.
		final ColdBot holder = bot(25, "Hunt", 10_000L, 10L, 2L, 0);
		holder.setSoulshots(0L);
		holder.setShotItem(1835);
		holder.getItems().takeIn(1463, 3000L);
		holder.setTown("Giran");
		holder.setActivity(ColdLife.IN_TOWN);
		holder.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> holderLog = new ArrayList<>();
		LivingTravelTest.runUntil(holder, 1L, context, holderLog, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("held shots of its kind are loaded, not sold or stored", holderLog.stream().anyMatch(e -> e.text().startsWith("Loaded 3,000 shots (item 1463)")) && (holder.getShotItem() == 1463) && (holder.getSoulshots() >= 3000L) && (holder.getItems().held(1463) == 0L));

		// Outgrown D shots go back onto the shop's shelf and the bot is paid the shop price.
		shotStock.clear();
		final ColdBot grown = bot(50, "Hunt", 10_000L, 10L, 2L, 0);
		grown.setSoulshots(1000L);
		grown.setShotItem(1463);
		grown.setTown("Giran");
		grown.setActivity(ColdLife.IN_TOWN);
		grown.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> grownLog = new ArrayList<>();
		LivingTravelTest.runUntil(grown, 1L, context, grownLog, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("outgrown D shots go back to the shop", grownLog.stream().anyMatch(e -> e.text().startsWith("Sold its 1,000 old shots (item 1463) back to the shop in Gludio for 14,000 adena")) && (shotStock.getOrDefault("Gludio:1463", 0L) == 1000L) && (grown.getShotItem() == 1464));
		check("the bot is paid what the shop charges", grown.getAdena() >= 10_000L);

		// Above the free-teleport level the Merchant still pays no fee between towns (alt and warehouse), and no isle since FPC-555.
		shotStock.clear();
		final ColdBot rich = bot(45, "Hunt", 100_000L, 10L, 2L, 0);
		rich.setClassId(118);
		rich.setName("Sateya");
		rich.setRecipes(ShotCrafting.bit(ssD));
		bought.clear();
		rich.setTown("Gludio");
		rich.setActivity(ColdLife.IN_TOWN);
		rich.setLeg(TravelLeg.stay(new Point(100_000, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> richLog = new ArrayList<>();
		LivingTravelTest.runUntil(rich, 1L, context, richLog, b -> ColdLife.DELIVERING.equals(b.getActivity()));
		check("it went to Giran for the materials at no gatekeeper cost", richLog.stream().anyMatch(e -> e.text().contains("Goes to Giran") && e.text().contains("gatekeeper 0 adena")));
		check("and no gatekeeper to an isle was paid", ColdLife.DELIVERING.equals(rich.getActivity()) && richLog.stream().noneMatch(e -> e.text().contains("Devil's Isle")) && (rich.getAdena() >= (100_000L - 18_473L - 2_000L)));

		check("Sateriok goes Fighter, Warrior, Gladiator, Duelist", (ClassPath.next(0, 7L, "aiSateriok") == 1) && (ClassPath.next(1, 7L, "aiSateriok") == 2) && (ClassPath.next(2, 7L, "aiSateriok") == 88));
		check("SonOfZion's Mystic goes Cleric, Bishop", (ClassPath.next(10, 5L, "aiSonOfZion") == 15) && (ClassPath.next(15, 5L, "aiSonOfZion") == 16));
		check("and his Orc Fighter goes Raider, Destroyer, Titan's line", (ClassPath.next(44, 5L, "aiSonOfZion") == 45) && (ClassPath.next(45, 5L, "aiSonOfZion") == 46));
		int mystics = 0;
		final Random coin = new Random(11);
		for (int draw = 0; draw < 200; draw++)
		{
			mystics += (ColdSeedPlan.zion(coin).classId() == 10) ? 1 : 0;
		}
		check("SonOfZion is a Mystic about half the time and an Orc Fighter the rest", (mystics > 60) && (mystics < 140));
		check("the named bots earn 30% more while two or more levels below the top", (ColdSeedPlan.expBonus("aiTeras", 30, 40) == 1.3) && (ColdSeedPlan.expBonus("aiSateriok", 37, 40) == 1.3) && (ColdSeedPlan.expBonus("aiSonOfZion", 1, 80) == 1.3));
		check("within a level of the top they earn the plain rate", (ColdSeedPlan.expBonus("aiTeras", 39, 40) == 1.0) && (ColdSeedPlan.expBonus("aiTeras", 40, 40) == 1.0) && (ColdSeedPlan.expBonus("aiSateriok", 41, 40) == 1.0));
		check("nobody else gets it", (ColdSeedPlan.expBonus("Sateya", 10, 60) == 1.0) && (ColdSeedPlan.expBonus("Tester", 10, 60) == 1.0));
		check("the named bots wear their titles", "Dev God".equals(ColdSeedPlan.titleOf("aiSateriok")) && "Bot Torturer".equals(ColdSeedPlan.titleOf("aiSonOfZion")) && "Administrator".equals(ColdSeedPlan.titleOf("aiTeras")) && "The Merchant".equals(ColdSeedPlan.titleOf("Sateya")) && (ColdSeedPlan.titleOf("Tester") == null));
		check("the named bots carry their titles", "The Admin".equals(ColdSeedPlan.title("aiTeras")) && "Bot Torturer".equals(ColdSeedPlan.title("aiSonOfZion")) && "Dev God".equals(ColdSeedPlan.title("aiSateriok")) && "The Merchant".equals(ColdSeedPlan.title("Sateya")) && (ColdSeedPlan.title("Other") == null));
		final ColdSeedPlan.SeedSpec teras = ColdSeedPlan.teras();
		check("Teras is born a Dwarven Fighter", "aiTeras".equals(teras.name()) && "Dwarf".equals(teras.race()) && (teras.classId() == 53));
		check("and grows up to be a spoiler: Scavenger, Bounty Hunter, Fortune Seeker", (ClassPath.next(53, 9L, "aiTeras") == 54) && (ClassPath.next(54, 9L, "aiTeras") == 55) && (ClassPath.next(55, 9L, "aiTeras") == 117) && LivingSupplies.isSpoiler(117));

		final ColdBot saved = new ColdBot();
		saved.setStatsJson(merchant.getStatsJson());
		merchant.setCarry(1463, 500L, "Gludio");
		merchant.setRecipes(5);
		saved.setStatsJson(merchant.getStatsJson());
		check("its recipes and the shots it carries are saved", (saved.getRecipes() == 5) && (saved.getCarryItem() == 1463) && (saved.getCarryCount() == 500L) && "Gludio".equals(saved.getCarryTown()));
	}

	static void testGearStreak()
	{
		final GearCrafting.Params params = new GearCrafting.Params(0L, 0.5, 45.0, 120_000L, 1_200_000L, 0.6, 0.8, 21_600_000L, 86_400_000L);
		boolean inRange = true;
		for (int i = 0; i <= 100; i++)
		{
			final int streak = params.streakFor(i / 100.0);
			inRange &= (streak >= 4) && (streak <= 10);
		}
		check("a streak is 4 to 10 orders in a row", inRange && (params.streakFor(0.0) == 4) && (params.streakFor(1.0) == 10));
		check("she hunts a guaranteed while after it", params.huntMs() == GearCrafting.HUNT_MS);
	}

	static void testTownStock()
	{
		final DropYield.Rates plain = DropYield.Rates.plain();
		// A 10% x 50% drop of 1 item (id 1), a sure drop of 3 (id 3): a herb, a quest item and adena are not stocked.
		final List<DropYield.Drop> drops = List.of(new DropYield.Drop(57, 70, 100, 19, 29), new DropYield.Drop(1, 10, 50, 1, 1), new DropYield.Drop(3, 100, 100, 3, 3), new DropYield.Drop(8600, 20, 100, 1, 1), new DropYield.Drop(900, 100, 100, 2, 2));
		final Map<Integer, Double> counts = DropYield.counts(drops, List.of(), false, 20, 20, plain, ITEMS);
		check("item counts per kill are chance times the average amount", near(counts.get(1), 0.05) && near(counts.get(3), 3.0));
		check("adena, herbs and quest items are left out of the counts", counts.size() == 2);
		final DropYield.Yield yield = DropYield.perKill(drops, List.of(), false, 20, 20, plain, ITEMS);
		check("loot value is the counts times their shop prices", near(yield.loot(), (0.05 * 100) + (3.0 * 100)));

		final TownStock stock = new TownStock();
		check("a new stock is empty and clean", (stock.count("Giran", 3) == 0) && !stock.dirty());
		stock.deposit("Giran", 5L, counts, 10, new java.util.Random(1));
		check("a sure drop adds up exactly", stock.count("Giran", 3) == 30);
		check("a deposit marks the stock changed", stock.dirty());
		stock.clean();
		check("clean clears the changed mark", !stock.dirty());
		stock.deposit(null, 5L, counts, 10, new java.util.Random(1));
		stock.deposit("Giran", 5L, counts, 0, new java.util.Random(1));
		check("no town or no kills deposits nothing", !stock.dirty());
		final java.util.Random random = new java.util.Random(7);
		for (int i = 0; i < 2000; i++)
		{
			stock.deposit("Aden", 9L, counts, 1, random);
		}
		final long rare = stock.count("Aden", 1);
		check("a rare drop averages out over many spans", (rare > 70) && (rare < 130));
		check("towns are kept apart", (stock.count("Giran", 3) == 30) && (stock.count("Aden", 3) == 6000) && (stock.totals().size() == 2));
		stock.deposit("Giran", 6L, counts, 10, new java.util.Random(1));
		check("items stay with the bot that hunted them", (stock.count("Giran", 5L, 3) == 30) && (stock.count("Giran", 6L, 3) == 30) && (stock.count("Giran", 3) == 60) && (stock.count("Giran", 7L, 3) == 0));
		final List<TownStock.Listing> taken = stock.take("Giran", 3, 45);
		check("a sale takes from the owners in id order", (taken != null) && (taken.size() == 2) && (taken.get(0).owner() == 5L) && (taken.get(0).count() == 30) && (taken.get(1).owner() == 6L) && (taken.get(1).count() == 15));
		check("what is taken leaves the town", (stock.count("Giran", 3) == 15) && (stock.count("Giran", 5L, 3) == 0) && (stock.count("Giran", 6L, 3) == 15));
		check("a sale of more than the town holds takes nothing", (stock.take("Giran", 3, 16) == null) && (stock.count("Giran", 3) == 15));
		final List<Long> shares = TownStock.shares(taken, 1000);
		check("the buyer's payment is split by units and adds up", (shares.get(0) == 666L) && (shares.get(1) == 334L) && (shares.stream().mapToLong(Long::longValue).sum() == 1000));
		final TownStock clearing = new TownStock();
		clearing.add("Giran", 5L, 3, 100);
		clearing.add("Giran", 6L, 3, 1);
		final List<TownStock.Listing> cleared = clearing.decay(0.5, new java.util.Random(1));
		check("clearing removes a share of each listing", (clearing.count("Giran", 5L, 3) == 50) && (cleared.get(0).owner() == 5L) && (cleared.get(0).count() == 50));
		final long left = clearing.count("Giran", 3);
		final long removed = clearing.decay(1.0, new java.util.Random(1)).stream().mapToLong(TownStock.Listing::count).sum();
		check("clearing all of it empties the town and reports what went", (removed == left) && (clearing.count("Giran", 3) == 0));
		stock.restore(taken);
		check("a sale that falls through puts the items back to their owners", (stock.count("Giran", 3) == 60) && (stock.count("Giran", 5L, 3) == 30) && (stock.count("Giran", 6L, 3) == 30));
		check("the listings list every owner's items", stock.listings().stream().filter(listing -> listing.town().equals("Giran") && (listing.itemId() == 3)).count() == 2);
		// FPC-303: a save writes only what changed, and an emptied listing comes back with 0 so its row is deleted.
		final TownStock saved = new TownStock();
		saved.add("Giran", 5L, 3, 10);
		saved.add("Giran", 6L, 3, 10);
		saved.changes();
		check("changes are taken once", saved.changes().isEmpty() && !saved.dirty());
		saved.take("Giran", 3, 15);
		final List<TownStock.Listing> changes = saved.changes();
		check("a sold-out listing is reported with a count of 0", (changes.size() == 2) && changes.stream().anyMatch(listing -> (listing.owner() == 5L) && (listing.count() == 0)) && changes.stream().anyMatch(listing -> (listing.owner() == 6L) && (listing.count() == 5)));
		saved.unsaved(changes);
		check("a failed save keeps the changes for the next one", saved.dirty() && (saved.changes().size() == 2));
		saved.decay(1.0, new java.util.Random(1));
		check("a cleared listing is reported with a count of 0", saved.changes().stream().allMatch(listing -> listing.count() == 0));
		// Phase 2: what the trader owns sells after the bots' own listings, and a crafter's piece is taken only from her.
		final TownStock shelf = new TownStock();
		shelf.add("Giran", TownStock.TRADER, 3, 5);
		shelf.add("Giran", 7L, 3, 2);
		final List<TownStock.Listing> bought = shelf.take("Giran", 3, 3);
		check("a sale takes a bot's own listing before the trader's", (bought.size() == 2) && (bought.get(0).owner() == 7L) && (bought.get(0).count() == 2) && (bought.get(1).owner() == TownStock.TRADER) && (bought.get(1).count() == 1));
		check("an owner's piece is taken only from that owner", (shelf.take("Giran", 7L, 3, 1) == null) && (shelf.count("Giran", TownStock.TRADER, 3) == 4) && (shelf.take("Giran", TownStock.TRADER, 3, 4).get(0).count() == 4) && (shelf.count("Giran", 3) == 0));
		check("a store asks 70 to 90% of the NPC shop's price for an item a shop sells", (TownStock.shopListPrice(100_000L, 50_000L, 120, 0.7) == 70_000L) && (TownStock.shopListPrice(100_000L, 50_000L, 120, 0.9) == 90_000L));
		check("but never below what the trader paid, so buying it to vendor never pays", (TownStock.shopListPrice(60_000L, 50_000L, 120, 0.7) == 60_000L) && (TownStock.shopListPrice(10L, 9L, 100, 0.7) == 10L));
		final TownStock restarted = new TownStock();
		shelf.add("Giran", TownStock.TRADER, 3, 6);
		shelf.listings().forEach(listing -> restarted.add(listing.town(), listing.owner(), listing.itemId(), listing.count()));
		check("the trader's stock comes back after a restart, owned by the trader", restarted.count("Giran", TownStock.TRADER, 3) == 6);
		saved.add("Giran", 5L, 3, 4);
		saved.clear();
		check("clear empties the stock and its changes, so a reload does not add the saved rows twice", (saved.count("Giran", 3) == 0) && !saved.dirty() && saved.listings().isEmpty());
	}

	static void testHunterListings()
	{
		// FPC-537: a hunter's own loot listing, bought by bots before the trader's stock, aged by a count-weighted time and
		// handed to the trader once it waited long enough.
		final long[] clock = { 1_000_000L };
		final TownStock stock = new TownStock();
		stock.setClock(() -> clock[0]);
		final long hunter = TownStock.hunter(42L);
		check("a hunter listing owner is the bot made negative, and pays that bot", (hunter == -42L) && (TownStock.payee(hunter) == 42L) && (TownStock.payee(TownStock.TRADER) == TownStock.TRADER) && (TownStock.payee(7L) == 7L));
		check("the trader's and the hunters' listings are open to every bot, a crafter's is not", TownStock.market(TownStock.TRADER) && TownStock.market(hunter) && !TownStock.market(7L));
		stock.add("Giran", TownStock.TRADER, 3, 5);
		stock.add("Giran", 7L, 3, 4); // a crafter's piece parked for its buyer
		stock.add("Giran", hunter, 3, 10);
		clock[0] += 1000L;
		stock.add("Giran", TownStock.hunter(43L), 3, 2);
		check("market count is the trader's and the hunters' stock, not a crafter's", stock.marketCount("Giran", 3) == 17);
		final List<TownStock.Listing> bought = stock.takeMarket("Giran", 3, 13);
		check("a bot buys the longest waiting hunter listing first, then the next, then the trader's", (bought.size() == 3) && (bought.get(0).owner() == hunter) && (bought.get(0).count() == 10) && (bought.get(1).owner() == -43L) && (bought.get(1).count() == 2) && (bought.get(2).owner() == TownStock.TRADER) && (bought.get(2).count() == 1));
		check("the crafter's piece stays", (stock.count("Giran", 7L, 3) == 4) && (stock.count("Giran", TownStock.TRADER, 3) == 4));
		check("more than the open stock holds takes nothing", stock.takeMarket("Giran", 3, 5) == null);

		// A listing that grows ages as the average of what it holds.
		clock[0] = 0L;
		final TownStock aging = new TownStock();
		aging.setClock(() -> clock[0]);
		clock[0] = 10_000L;
		aging.add("Dion", hunter, 5, 10);
		clock[0] = 20_000L;
		aging.add("Dion", hunter, 5, 10);
		check("a listing that grows is dated at the average of its items", aging.listedAt("Dion", hunter, 5) == 15_000L);
		check("only hunter listings carry a date", (aging.listedAt("Dion", TownStock.TRADER, 5) == 0L) && (aging.listedAt("Dion", 7L, 5) == 0L));
		aging.add("Dion", hunter, 6, 1, 1_000L);
		check("a loaded listing keeps the time it went up", aging.listedAt("Dion", hunter, 6) == 1_000L);
		aging.changes();
		final List<TownStock.Listing> matured = aging.mature(16_000L, 10_000L);
		check("a listing that waited long enough moves whole to the trader", (matured.size() == 1) && (matured.get(0).itemId() == 6) && (aging.count("Dion", hunter, 6) == 0L) && (aging.count("Dion", TownStock.TRADER, 6) == 1L));
		check("a younger listing stays the hunter's", (aging.count("Dion", hunter, 5) == 20L) && (aging.count("Dion", TownStock.TRADER, 5) == 0L));
		check("the move is saved: the hunter's row deleted, the trader's written", aging.changes().stream().anyMatch(l -> (l.owner() == hunter) && (l.itemId() == 6) && (l.count() == 0L)) && aging.changes().isEmpty());
		check("all of it matures in time", (aging.mature(25_000L, 10_000L).size() == 1) && (aging.count("Dion", TownStock.TRADER, 5) == 20L) && aging.listings().stream().noneMatch(l -> l.owner() < 0L));

		// A sale staged with the hunter's row save: counted against the caps, not for sale until the row is written.
		final TownStock staged = new TownStock();
		staged.stageSale(42L, "Giran", hunter, 3, 4);
		staged.stageSale(42L, "Giran", 3, 1);
		check("staged listings count against the trader's caps but are not for sale yet", (staged.reservedCount("Giran", 3) == 5) && (staged.marketCount("Giran", 3) == 0) && (staged.pendingSale(42L, "Giran", hunter, 3) == 4) && (staged.pendingSale(42L, "Giran", 3) == 1));
		staged.commitSales(42L);
		check("the commit puts each part up under its owner", (staged.count("Giran", hunter, 3) == 4) && (staged.count("Giran", TownStock.TRADER, 3) == 1) && (staged.pendingSale(42L, "Giran", hunter, 3) == 0));
	}

	static void testTownStockTotals()
	{
		// FPC-701: marketCount and count read running totals; after any mix of changes they match a full count of the listings.
		final Random random = new Random(701L);
		final long[] clock = { 1_000L };
		final TownStock stock = new TownStock();
		stock.setClock(() -> clock[0]);
		final String[] towns = { "Giran", "Dion", "Aden" };
		final long[] owners = { TownStock.TRADER, TownStock.hunter(5L), TownStock.hunter(6L), 9L, TownStock.held(11L) };
		boolean match = true;
		for (int step = 0; step < 4000; step++)
		{
			clock[0] += 10L;
			final String town = towns[random.nextInt(towns.length)];
			final long owner = owners[random.nextInt(owners.length)];
			final int itemId = 1 + random.nextInt(6);
			switch (random.nextInt(9))
			{
				case 0, 1, 2 -> stock.add(town, owner, itemId, 1 + random.nextInt(20));
				case 3 -> stock.takeMarket(town, itemId, 1 + random.nextInt(15));
				case 4 -> stock.take(town, itemId, 1 + random.nextInt(15));
				case 5 -> stock.take(town, owner, itemId, 1 + random.nextInt(10));
				case 6 ->
				{
					final List<TownStock.Listing> taken = stock.takeMarket(town, itemId, 1 + random.nextInt(5));
					if ((taken != null) && random.nextBoolean())
					{
						stock.restore(taken);
					}
				}
				case 7 -> stock.decay(0.3, random);
				default ->
				{
					stock.mature(clock[0], 200L);
					stock.releaseHeld(id -> random.nextInt(4) == 0);
					stock.overflow("Giran", (t, i) -> 5L, i -> 100L);
				}
			}
			for (String t : towns)
			{
				for (int i = 1; i <= 6; i++)
				{
					long market = 0;
					long open = 0;
					for (TownStock.Listing listing : stock.listings())
					{
						if (listing.town().equals(t) && (listing.itemId() == i))
						{
							market += TownStock.market(listing.owner()) ? listing.count() : 0L;
							open += TownStock.isHeld(listing.owner()) ? 0L : listing.count();
						}
					}
					final long mk = market;
					match &= (stock.marketCount(t, i) == market) && (stock.count(t, i) == open) && (stock.marketItems(t).getOrDefault(i, 0L) == mk);
				}
			}
		}
		check("market and town totals match a full count after adds, sales, restores, decay, maturing, releases and overflow", match);
		stock.wipe();
		check("a wipe empties the totals", (stock.marketCount("Giran", 1) == 0L) && (stock.count("Giran", 1) == 0L) && stock.marketItems("Giran").isEmpty());
	}

	static void testBuyOrders()
	{
		// FPC-539: orders hold their adena, fill the oldest first and never from the buyer itself, run out with what is left,
		// and read back whole after a restart.
		final BuyOrders book = new BuyOrders();
		check("a zero order is refused", (book.post(5L, "Giran", 1871, 0, 0L, 10L, 0L, 1000L) == null) && (book.post(5L, "Giran", 1871, 0, 3L, 0L, 0L, 1000L) == null));
		final BuyOrders.Order first = book.post(5L, "Giran", 1871, 1879, 6L, 10L, 0L, 1000L);
		book.post(6L, "Dion", 1871, 0, 4L, 12L, 10L, 1000L);
		check("the book holds what its orders want, at their prices", (book.locked() == ((6L * 10L) + (4L * 12L))) && (book.locked(5L) == 60L) && (book.open(5L, 1871) == 6L) && (book.wanted(1871, 0L) == 10L));
		check("a buyer's own orders are not counted for it as a seller", book.wanted(1871, 5L) == 4L);
		final List<BuyOrders.Fill> fills = book.fill(1871, 8L, 0L);
		check("a sale fills the oldest order first, then the next", (fills.size() == 2) && (fills.get(0).order().id() == first.id()) && (fills.get(0).count() == 6L) && (fills.get(0).paid() == 60L) && (fills.get(1).count() == 2L) && (fills.get(1).paid() == 24L));
		check("a filled order goes, a part filled one keeps the rest", (book.orders().size() == 1) && (book.open(6L, 1871) == 2L) && (book.locked() == 24L));
		check("a buyer never sells into its own order", book.fill(1871, 5L, 6L).isEmpty() && (book.open(6L, 1871) == 2L));
		book.undo(fills);
		check("a sale that could not be delivered puts the orders back", (book.open(5L, 1871) == 6L) && (book.open(6L, 1871) == 4L) && (book.orders().get(0).id() == first.id()));
		final List<BuyOrders.Order> gone = book.expire(1000L);
		check("orders run out whole, with the adena they still hold", (gone.size() == 1) && (gone.get(0).buyer() == 5L) && (gone.get(0).locked() == 60L) && (book.orders().size() == 1));

		book.plan(new BuyOrders.Refine(5L, "Giran", 1879, 1, Map.of(1870, 3, 1871, 3), 2L));
		book.plan(new BuyOrders.Refine(5L, "Giran", 1879, 1, Map.of(1870, 3, 1871, 3), 1L));
		check("plans for the same product add up", (book.refines().size() == 1) && (book.planned(5L, 1879) == 3L));
		check("crafts are what the scarcest material allows", (BuyOrders.craftable(Map.of(1870, 3, 1871, 3), Map.of(1870, 10L, 1871, 7L), 5L) == 2L) && (BuyOrders.craftable(Map.of(1870, 3), Map.of(), 5L) == 0L) && (BuyOrders.craftable(Map.of(1870, 3), Map.of(1870, 99L), 2L) == 2L));
		book.refined(book.refines().get(0), 2L);
		check("crafts done come off the plan", book.planned(5L, 1879) == 1L);

		final BuyOrders restored = new BuyOrders();
		check("the book reads back after a restart", restored.decode(book.encode()) == 2);
		check("orders and plans read back whole", (restored.locked() == book.locked()) && (restored.open(6L, 1871) == 4L) && (restored.planned(5L, 1879) == 1L) && restored.refines().get(0).ingredients().equals(Map.of(1870, 3, 1871, 3)));
		final BuyOrders.Order next = restored.post(7L, "Hunters Village", 1870, 0, 1L, 5L, 0L, 1L);
		check("new orders never reuse a number, and a town with a space reads back", (next.id() > book.orders().get(0).id()) && new BuyOrders().decode(restored.encode()) == 3);
		final List<BuyOrders.Order> cancelled = restored.cancel(5L);
		check("a buyer that leaves takes its orders and plans with it", cancelled.isEmpty() && restored.refines().isEmpty());
	}

	/** FPC-541: shot stalls sell what the crafters' shelf lacks, the shelf sells first, and D shots are sold in Dion too. */
	static void testShotStalls() throws Exception
	{
		final String xml = "<zones>" //
			+ "<town name=\"Giran\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/><route town=\"Gludio\" fee=\"1000\"/><route town=\"Dion\" fee=\"500\"/></town>" //
			+ "<town name=\"Gludio\" x=\"100000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"3\" x=\"100100\" y=\"0\" z=\"0\"/><grocer npcId=\"4\" x=\"100000\" y=\"100\" z=\"0\"/><route town=\"Giran\" fee=\"1000\"/></town>" //
			+ "<town name=\"Dion\" x=\"50000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"5\" x=\"50100\" y=\"0\" z=\"0\"/><grocer npcId=\"6\" x=\"50000\" y=\"100\" z=\"0\"/><route town=\"Giran\" fee=\"500\"/></town>" //
			+ "<zone name=\"Hunt\" minLevel=\"15\" maxLevel=\"50\"><teleport town=\"Giran\" x=\"5000\" y=\"0\" z=\"0\" fee=\"500\"/><teleport town=\"Gludio\" x=\"105000\" y=\"0\" z=\"0\" fee=\"500\"/><teleport town=\"Dion\" x=\"55000\" y=\"0\" z=\"0\" fee=\"500\"/><spot x=\"5200\" y=\"0\" z=\"0\"/></zone>" //
			+ "</zones>";
		final Map<String, Long> shelf = new HashMap<>();
		final List<String> sold = new ArrayList<>();
		final boolean[] stalls = {true};
		final ColdLife.Workshop workshop = new ColdLife.Workshop()
		{
			@Override
			public ShotCrafting.Prices prices()
			{
				return ShotCrafting.Prices.standard();
			}

			@Override
			public Map<Integer, Double> wanted()
			{
				return Map.of();
			}

			@Override
			public long onSale(String town, int shotItemId)
			{
				return shelf.getOrDefault(town + ":" + shotItemId, 0L);
			}

			@Override
			public int shotFor(ColdBot bot)
			{
				return 1463;
			}

			@Override
			public long buyBack(int shotItemId, long count)
			{
				return -1L;
			}

			@Override
			public long shotPrice(String town, int shotItemId)
			{
				return 14L;
			}

			@Override
			public boolean buyShots(String town, int shotItemId, long count, long unitPrice)
			{
				final long held = shelf.getOrDefault(town + ":" + shotItemId, 0L);
				if (held < count)
				{
					return false;
				}
				shelf.put(town + ":" + shotItemId, held - count);
				sold.add(town + ":" + count + ":" + unitPrice);
				return true;
			}

			@Override
			public List<String> stallTowns(int shotItemId)
			{
				return stalls[0] ? List.of("Gludio", "Dion") : List.of();
			}

			@Override
			public long stallPrice(int shotItemId)
			{
				return stalls[0] ? 21L : -1L;
			}

			@Override
			public String recipeTown(int recipeItemId, String preferred)
			{
				return null;
			}

			@Override
			public long recipePrice(int recipeItemId)
			{
				return 5000L;
			}

			@Override
			public boolean buyRecipe(String town, int recipeItemId, long price)
			{
				return false;
			}

			@Override
			public void list(String town, long owner, int shotItemId, long count)
			{
			}

			@Override
			public long craftMs()
			{
				return 30 * 60_000L;
			}

			@Override
			public double hoursOfStock()
			{
				return 2.0;
			}

			@Override
			public long maxCrafts()
			{
				return 100L;
			}
		};
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0, 6.0, 40);
		final ColdLife.Context context = new ColdLife.Context(ZoneCatalog.parse(xml), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, null, null, null, null, workshop);

		// The shelf is empty: the bot in Giran goes to the nearest stall (Dion, 500 adena) and buys there at the stall price. (Level 45: past
		// the free teleports, so the fees count.)
		final ColdBot hunter = bot(45, "Hunt", 100_000L, 10L, 2L, 0);
		hunter.setSoulshots(0L);
		hunter.setTown("Giran");
		hunter.setActivity(ColdLife.IN_TOWN);
		hunter.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> log = new ArrayList<>();
		LivingTravelTest.runUntil(hunter, 1L, context, log, b -> b.getSoulshots() > 0L);
		check("with an empty shelf it goes to the stall in Dion and buys its shots there", log.stream().anyMatch(e -> e.text().startsWith("Goes to Dion for shots")) && (hunter.getSoulshots() > 0L) && sold.isEmpty() && log.stream().anyMatch(e -> e.text().startsWith("Bought ") && e.text().contains("shot stall in Dion") && e.text().contains("(21 each)")));

		// The Gludio shelf covers its batch: it goes there although Dion is cheaper to reach, and buys the crafters' shots.
		shelf.put("Gludio:1463", 50_000L);
		final ColdBot buyer = bot(45, "Hunt", 100_000L, 10L, 2L, 0);
		buyer.setSoulshots(0L);
		buyer.setTown("Giran");
		buyer.setActivity(ColdLife.IN_TOWN);
		buyer.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> buyerLog = new ArrayList<>();
		LivingTravelTest.runUntil(buyer, 1L, context, buyerLog, b -> b.getSoulshots() > 0L);
		check("a shelf that covers the batch wins over a nearer stall", buyerLog.stream().anyMatch(e -> e.text().startsWith("Goes to Gludio for shots")) && (sold.size() == 1) && sold.get(0).endsWith(":14") && buyerLog.stream().noneMatch(e -> e.text().contains("shot stall")));

		// A short shelf in Gludio: it buys what the shelf holds first, the rest from the stall.
		shelf.put("Gludio:1463", 50L);
		sold.clear();
		final ColdBot mixed = bot(25, "Hunt", 100_000L, 10L, 2L, 0);
		mixed.setSoulshots(0L);
		mixed.setTown("Gludio");
		mixed.setActivity(ColdLife.IN_TOWN);
		mixed.setLeg(TravelLeg.stay(new Point(100000, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> mixedLog = new ArrayList<>();
		LivingTravelTest.runUntil(mixed, 1L, context, mixedLog, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("a short shelf sells out first and the stall sells the rest", (sold.size() == 1) && sold.get(0).equals("Gludio:50:14") && (shelf.get("Gludio:1463") == 0L) && (mixed.getSoulshots() > 50L) && mixedLog.stream().anyMatch(e -> e.text().contains("shot stall in Gludio")));

		// With the stalls off an empty shelf means no shots and no trip, as before.
		stalls[0] = false;
		sold.clear();
		final ColdBot plain = bot(25, "Hunt", 100_000L, 10L, 2L, 0);
		plain.setSoulshots(0L);
		plain.setTown("Giran");
		plain.setActivity(ColdLife.IN_TOWN);
		plain.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		LivingTravelTest.runUntil(plain, 1L, context, new ArrayList<>(), b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("with the stalls off an empty shelf means no trip and no shots", ColdLife.TO_ZONE.equals(plain.getActivity()) && (plain.getSoulshots() == 0L) && sold.isEmpty());
	}

	static void testGearWishOrders()
	{
		// FPC-540: a gear wish order names its slot, a fill leaves the piece to pick up, an order that runs out leaves a miss for
		// as long again, and pickups and misses read back after a restart.
		final BuyOrders book = new BuyOrders();
		final int weapon = BuyOrders.gearProduct(0);
		check("gear products are negative and differ per slot", (weapon < 0) && (BuyOrders.gearProduct(3) != weapon) && (BuyOrders.gearProduct(3) < 0));
		final BuyOrders.Order sword = book.post(9L, "Gludio", 128, weapon, 1L, 900L, 0L, 1000L);
		book.post(9L, "Gludio", 2400, BuyOrders.gearProduct(5), 1L, 500L, 0L, 1000L);
		check("a gear order is a gear order, a crafter's is not", BuyOrders.isGear(sword) && !BuyOrders.isGear(book.post(4L, "Giran", 1871, 1879, 1L, 10L, 0L, 1000L)));
		check("the buyer waits on its slot's order", (book.gearOpen(9L, weapon) == 1L) && (book.gearOpen(9L, BuyOrders.gearProduct(1)) == 0L));
		final List<BuyOrders.Fill> fills = book.fill(128, 1L, 3L);
		check("a hunter fills it and the piece waits for the buyer", (fills.size() == 1) && (fills.get(0).paid() == 900L) && (book.gearOpen(9L, weapon) == 0L) && book.pickups(9L).equals(Map.of(new BuyOrders.Pickup(9L, "Gludio", 128), 1L)));
		book.undo(fills);
		check("an undone fill takes the pickup back and the order returns", book.pickups(9L).isEmpty() && (book.gearOpen(9L, weapon) == 1L));
		book.fill(128, 1L, 3L);
		final BuyOrders.Pickup pickup = new BuyOrders.Pickup(9L, "Gludio", 128);
		book.pickedUp(pickup, 1L);
		check("a picked up piece leaves the book", book.pickups(9L).isEmpty());
		check("no miss before an order runs out", !book.missed(9L, 2400, 500L));
		final List<BuyOrders.Order> gone = book.expire(1000L);
		check("an unfilled gear order runs out and leaves a miss for as long again", (gone.size() == 2) && book.missed(9L, 2400, 1500L) && !book.missed(9L, 2400, 2000L) && !book.missed(9L, 1871, 1500L) && !book.missed(4L, 1871, 1500L));
		book.post(9L, "Hunters Village", 129, weapon, 1L, 700L, 1000L, 1000L);
		book.fill(129, 1L, 3L);
		final BuyOrders restored = new BuyOrders();
		restored.decode(book.encode());
		check("pickups and misses read back after a restart", restored.pickups(9L).equals(Map.of(new BuyOrders.Pickup(9L, "Hunters Village", 129), 1L)) && restored.missed(9L, 2400, 1500L));
		restored.expire(2000L);
		check("a miss runs out", !restored.missed(9L, 2400, 2000L) && !restored.encode().contains("M 9 2400"));
		restored.forgetMiss(9L, 2400);
		check("the book names every bot it holds something for", restored.buyers().contains(9L));
		restored.cancel(9L);
		check("a cancelled buyer is gone from the book", !restored.buyers().contains(9L));
		check("a buyer that leaves takes its pickups with it", restored.pickups(9L).isEmpty());
	}

	static void testDropYield()
	{
		final DropYield.Rates plain = DropYield.Rates.plain();
		// Adena: a 70% group, 19 to 29 each (24 on average). Loot: 10% x 50% for an item a shop pays 100 for. A herb and a
		// quest item drop too but are worth nothing.
		final List<DropYield.Drop> drops = List.of(new DropYield.Drop(57, 70, 100, 19, 29), new DropYield.Drop(1, 10, 50, 1, 1), new DropYield.Drop(8600, 20, 100, 1, 1), new DropYield.Drop(900, 100, 100, 2, 2));
		final DropYield.Yield yield = DropYield.perKill(drops, List.of(), false, 20, 20, plain, ITEMS);
		check("adena per kill is chance times the average amount", near(yield.adena(), 0.7 * 24));
		check("loot per kill is chance times the shop price, herbs and quest items excluded", near(yield.loot(), 0.05 * 100));

		// Three likely drops but a kill gives at most two: each is scaled down to fit.
		final List<DropYield.Drop> many = List.of(new DropYield.Drop(1, 90, 100, 1, 1), new DropYield.Drop(2, 90, 100, 1, 1), new DropYield.Drop(3, 90, 100, 1, 1));
		check("capped at two chance drops per kill", near(DropYield.perKill(many, List.of(), false, 20, 20, plain, ITEMS).loot(), 200));
		check("a sure drop is never capped", near(DropYield.perKill(List.of(new DropYield.Drop(1, 100, 100, 3, 3)), List.of(), false, 20, 20, plain, ITEMS).loot(), 300));

		final DropYield.Rates rated = new DropYield.Rates(2, 3, 1, 1, Map.of(57, 1f), Map.of(57, 5f), 0, DropYield.Gap.NONE, DropYield.Gap.NONE);
		final DropYield.Yield boosted = DropYield.perKill(drops, List.of(), false, 20, 20, rated, ITEMS);
		check("adena follows its own rates", near(boosted.adena(), 0.7 * 24 * 5));
		check("other drops follow the drop rates", near(boosted.loot(), 0.1 * 3 * 100));
		final List<DropYield.Drop> sweep = List.of(new DropYield.Drop(1, 100, 50, 2, 2));
		final DropYield.Rates spoilThree = new DropYield.Rates(1, 1, 1, 3, Map.of(), Map.of(), 0, DropYield.Gap.NONE, DropYield.Gap.NONE);
		final DropYield.Rates spoilOwn = new DropYield.Rates(1, 1, 1, 3, Map.of(), Map.of(), 0, DropYield.Gap.NONE, DropYield.Gap.NONE, Map.of(1, 1f));
		check("a sweep follows the spoil amount rate", near(DropYield.perKill(List.of(), sweep, true, 20, 20, spoilThree, ITEMS).loot(), 0.5 * 2 * 3 * 100));
		check("a SpoilAmountMultiplierByItemId entry replaces the spoil amount rate for its item", near(DropYield.perKill(List.of(), sweep, true, 20, 20, spoilOwn, ITEMS).loot(), 0.5 * 2 * 100));

		final DropYield.Gap gap = new DropYield.Gap(5, 10, 10);
		check("no gap penalty close in level", near(gap.chance(0), 100) && near(gap.chance(-5), 100));
		check("full gap penalty far below", near(gap.chance(-10), 10) && near(gap.chance(-30), 10));
		check("the gap penalty scales between", near(gap.chance(-7), 64));

		final List<DropYield.Drop> spoil = List.of(new DropYield.Drop(1, 100, 50, 2, 2));
		check("spoils count only for a spoiler", near(DropYield.perKill(List.of(), spoil, true, 20, 20, plain, ITEMS).loot(), 100) && near(DropYield.perKill(List.of(), spoil, false, 20, 20, plain, ITEMS).loot(), 0));
		final DropYield.Items market = new DropYield.Items()
		{
			@Override
			public long sellPrice(int itemId)
			{
				return ITEMS.sellPrice(itemId);
			}

			@Override
			public long spoilPrice(int itemId)
			{
				return ITEMS.sellPrice(itemId) * 3L;
			}

			@Override
			public boolean herb(int itemId)
			{
				return ITEMS.herb(itemId);
			}
		};
		check("swept items are valued at their spoil price", near(DropYield.perKill(List.of(), spoil, true, 20, 20, plain, market).loot(), 300));
		check("the same item dropped keeps the shop price", near(DropYield.perKill(List.of(new DropYield.Drop(1, 100, 100, 1, 1)), spoil, true, 20, 20, plain, market).loot(), 100 + 300));
		check("spoiler classes", LivingSupplies.isSpoiler(53) && LivingSupplies.isSpoiler(54) && LivingSupplies.isSpoiler(55) && LivingSupplies.isSpoiler(117) && !LivingSupplies.isSpoiler(56));

		final DropYield.Yield average = DropYield.average(List.of(new DropYield.Yield(100, 10), new DropYield.Yield(20, 50)), List.of(3, 1));
		check("zone yield is weighted by spawn count", near(average.adena(), 80) && near(average.loot(), 20));
		check("nothing to average", DropYield.average(List.of(), List.of()) == DropYield.Yield.NONE);
	}

	static void testLootSale() throws Exception
	{
		// 600 adena alone buys nothing, but it carries loot worth 20,000: it plans with what it will have after selling.
		final ColdLife.Context context = context(0);
		final ColdBot bot = bot(15, "Near Woods", 600L, 0L, 1L, 5000);
		bot.setLoot(20_000L);
		final List<DecisionLog.Event> events = new ArrayList<>();
		ColdLife.advance(bot, 0L, 0L, context, events);
		check("loot counts toward a supply trip", ColdLife.ESCAPING.equals(bot.getActivity()));
		ColdLife.advance(bot, 20_000L, 20_000L, context, events);
		final long errandsEnd = bot.getLeg().endAt();
		ColdLife.advance(bot, errandsEnd, errandsEnd - 20_000L, context, events);
		check("the loot is sold in town", (bot.getLoot() == 0L) && events.stream().anyMatch(e -> e.text().equals("Sold its loot in Alpha for 20,000 adena")));
		check("and the proceeds buy supplies", (bot.getPotions() == 5L) && (bot.getAdena() > 600L) && (bot.getAdena() < 20_600L));
	}

	static void testMerchantGearErrand() throws Exception
	{
		// A D piece (product 100, recipe 900, Create Item 2) she can quote from the town stock; a player (id 7) wishes for it.
		final GearCrafting.Recipe piece = new GearCrafting.Recipe(900, 100, 1, Map.of(1, 4, 2, 2), 1, 2);
		final Map<Integer, Long> reference = Map.of(1, 100L, 2, 500L, 100, 5000L, 900, 1000L);
		final Map<Integer, Long> stock = Map.of(1, 10L, 2, 10L, 900, 1L);
		final GearOrders book = new GearOrders();
		final long[] funds = {50_000L};
		final ColdLife.Workshop shop = new ColdLife.Workshop()
		{
			@Override
			public ShotCrafting.Prices prices()
			{
				return ShotCrafting.Prices.standard();
			}

			@Override
			public Map<Integer, Double> wanted()
			{
				return Map.of(); // the shots need nothing
			}

			@Override
			public long onSale(String town, int shotItemId)
			{
				return 0L;
			}

			@Override
			public int shotFor(ColdBot bot)
			{
				return 1463;
			}

			@Override
			public long buyBack(int shotItemId, long count)
			{
				return -1L;
			}

			@Override
			public long shotPrice(String town, int shotItemId)
			{
				return 14L;
			}

			@Override
			public boolean buyShots(String town, int shotItemId, long count, long unitPrice)
			{
				return false;
			}

			@Override
			public String recipeTown(int recipeItemId, String preferred)
			{
				return null;
			}

			@Override
			public long recipePrice(int recipeItemId)
			{
				return 5000L;
			}

			@Override
			public boolean buyRecipe(String town, int recipeItemId, long price)
			{
				return false;
			}

			@Override
			public void list(String town, long owner, int shotItemId, long count)
			{
			}

			@Override
			public long craftMs()
			{
				return 30 * 60_000L;
			}

			@Override
			public double hoursOfStock()
			{
				return 2.0;
			}

			@Override
			public long maxCrafts()
			{
				return 100L;
			}

			@Override
			public GearCrafting.Params gearParams()
			{
				return new GearCrafting.Params(0L, 0.5, 45.0, 120_000L, 1_200_000L, 0.6, 0.8, 21_600_000L, 86_400_000L);
			}

			@Override
			public GearCrafting.Market gearMarket(double share)
			{
				return market(stock, reference, Map.of());
			}

			@Override
			public List<GearCrafting.Recipe> gearRecipes()
			{
				return List.of(piece);
			}

			@Override
			public long gearFunds(long botId)
			{
				return funds[0];
			}

			@Override
			public List<GearOrders.Order> gearWishes()
			{
				return book.wishes();
			}

			@Override
			public ColdBot gearBot(long botId)
			{
				if (botId != 8L)
				{
					return null; // id 7 is a real player
				}
				final ColdBot hunter = bot(40, "Hunt", 50_000L, 100L, 5L, 5200);
				hunter.setId(8);
				return hunter;
			}

			@Override
			public Crafters.Trade trade(ColdBot bot)
			{
				return "Other".equals(bot.getName()) ? Crafters.Trade.GEAR : "Shots".equals(bot.getName()) ? Crafters.Trade.SHOTS : ColdLife.Workshop.super.trade(bot);
			}

			@Override
			public ColdLife.GearAccepted gearAccept(ColdBot crafter, GearOrders.Order wish, GearCrafting.Quote quote, long advance, long craftMs, long now)
			{
				book.accept(wish.botId(), crafter.getId(), quote.price(), advance, craftMs, "Giran", now);
				return new ColdLife.GearAccepted(List.of("Giran"), 0L);
			}
		};
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0, 6.0, 40);
		final ColdLife.Context context = new ColdLife.Context(ZoneCatalog.parse(MERCHANT_XML), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, null, null, null, null, shop);

		final Supplier<ColdBot> merchant = () ->
		{
			final ColdBot sateya = bot(25, "Hunt", 100_000L, 1_000_000L, 5L, 5200);
			sateya.setClassId(56);
			sateya.setName("Sateya");
			sateya.setSoulshots(10_000_000L);
			sateya.setGearTier(9);
			return sateya;
		};
		// Nobody wishes for anything: she keeps hunting.
		final ColdBot idle = merchant.get();
		ColdLife.advance(idle, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("with no wish and nothing to make she keeps hunting", ColdLife.HUNTING.equals(idle.getActivity()) && (idle.getTown() == null));
		// A player wishes for the piece: she goes to town and takes the order.
		book.wish(7L, 40, 100, 50_000L, 1000L);
		final ColdBot taker = merchant.get();
		final List<DecisionLog.Event> takerLog = new ArrayList<>();
		for (int hour = 1; (hour <= 3) && (book.crafting(taker.getId()) == null); hour++)
		{
			ColdLife.advance(taker, hour * 3_600_000L, 3_600_000L, context, takerLog);
		}
		check("a wish she can quote sends her to town, and she takes the order", (book.crafting(taker.getId()) != null) && (book.crafting(taker.getId()).botId() == 7L));
		check("the plan named the gear order as the reason", takerLog.stream().anyMatch(e -> e.text().contains("A hunter's order for a piece of gear is waiting")));
		// The hunter can no longer pay: no errand.
		final GearOrders fresh = new GearOrders();
		fresh.wish(7L, 40, 100, 50_000L, 1000L);
		book.decode(fresh.encode());
		funds[0] = 10L;
		final ColdBot broke = merchant.get();
		ColdLife.advance(broke, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("a wish the hunter cannot pay for sends her nowhere", ColdLife.HUNTING.equals(broke.getActivity()) && (broke.getTown() == null));
		funds[0] = 50_000L;
		// Goods still to sell: blocked.
		final ColdBot carrying = merchant.get();
		carrying.setCarry(1463, 100L, "Gludio");
		ColdLife.advance(carrying, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("with unsold goods in her bag the gear order waits too", ColdLife.HUNTING.equals(carrying.getActivity()) && (carrying.getTown() == null));
		// Not the Merchant: never.
		final ColdBot artisan = merchant.get();
		artisan.setName("Other");
		ColdLife.advance(artisan, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("another Artisan never takes a real player's request (players deal with Sateya)", ColdLife.HUNTING.equals(artisan.getActivity()) && (artisan.getTown() == null));
		// Idle crafters may go hot: a non-Sateya crafter on a break with no order waiting is not pinned cold, one with an order is, Sateya always is.
		final ColdBot idler = merchant.get();
		idler.setName("Other");
		idler.setId(30);
		idler.setTown("Giran");
		idler.setActivity(ColdLife.AFK);
		final boolean idleCold = ColdLife.staysCold(idler, context);
		// A hunter's wish: any gear crafter may take it, and only one does.
		book.wish(8L, 40, 100, 50_000L, 1000L);
		final ColdBot busy = merchant.get();
		busy.setName("Other");
		busy.setId(32);
		busy.setTown("Giran");
		busy.setActivity(ColdLife.AFK);
		final boolean busyCold = ColdLife.staysCold(busy, context);
		busy.setHotLock(true); // already hot on its break: a wish turning up does not cool it
		final boolean busyHot = !ColdLife.staysCold(busy, context);
		final ColdBot partied = merchant.get();
		partied.setName("Other");
		partied.setId(33);
		partied.setTown("Giran");
		partied.setActivity(ColdLife.AFK);
		partied.setParty(5L, 0L);
		final boolean partiedCold = ColdLife.staysCold(partied, context);
		final ColdBot sateyaIdle = merchant.get();
		sateyaIdle.setTown("Giran");
		sateyaIdle.setActivity(ColdLife.AFK);
		final ColdBot walking = merchant.get();
		walking.setName("Other");
		walking.setId(31);
		walking.setTown("Giran");
		walking.setActivity(ColdLife.WALKING_TO_TOWN);
		check("an idle crafter is not pinned cold, one with an order waiting is, a hot one stays hot, a partied one, Sateya and a crafter on a trip are cold", !idleCold && busyCold && busyHot && partiedCold && ColdLife.staysCold(sateyaIdle, context) && ColdLife.staysCold(walking, context));
		ColdLife.setManufactureStores(false);
		final boolean noStoreCold = ColdLife.staysCold(idler, context);
		ColdLife.setManufactureStores(true);
		ColdLife.setPrivateStores(false);
		final boolean noPrivateCold = ColdLife.staysCold(idler, context);
		ColdLife.setPrivateStores(true);
		check("an idle crafter stays cold when no store could open (ManufactureStores or PrivateStores off), so it holds no live slot for nothing", noStoreCold && noPrivateCold && !ColdLife.staysCold(idler, context));
		final ColdBot shotsOnly = merchant.get();
		shotsOnly.setName("Shots");
		shotsOnly.setId(20);
		ColdLife.advance(shotsOnly, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("a crafter that only makes shots leaves gear orders alone", (book.of(8L).state() == GearOrders.State.WISH) && ColdLife.HUNTING.equals(shotsOnly.getActivity()));
		final ColdBot other = merchant.get();
		other.setName("Other");
		other.setId(21);
		for (int hour = 1; (hour <= 3) && (book.crafting(21L) == null); hour++)
		{
			ColdLife.advance(other, hour * 3_600_000L, 3_600_000L, context, new ArrayList<>());
		}
		check("another Artisan that makes gear takes a hunter's order", (book.crafting(21L) != null) && (book.crafting(21L).botId() == 8L) && (book.of(8L).crafter() == 21L));
		check("one crafter an order: the wish is gone from the book", book.wishes().stream().noneMatch(w -> w.botId() == 8L) && (book.accept(8L, 22L, 1L, 0L, 1L, "x", 1L) == null));
		check("each crafter crafts its own orders", (book.crafting(22L) == null) && (book.open(21L) == 1) && (book.open(22L) == 0));
	}

	static void testLootSupplies()
	{
		// FPC-473: looted healing potions, the bot's own arrows and its own shots join its supplies; the rest stays loot.
		final ColdBot bot = new ColdBot();
		bot.setArrows(17, 100L); // Wooden Arrow
		bot.setShotItem(1835); // Soulshot: No Grade
		bot.setSoulshots(50L);
		final Map<Integer, Long> found = new HashMap<>();
		found.put(1060, 3L); // Lesser Healing Potion
		found.put(17, 40L);
		found.put(5789, 10L); // newbie soulshots fire as the no grade ones
		found.put(1831, 2L); // Antidote: still loot
		found.put(2509, 5L); // spiritshots it does not fire: still loot
		final Map<Integer, Long> rest = ColdLife.toSupplies(bot, found);
		check("loot potions join its potions", bot.getPotionCount(1060) == 3L);
		check("its own arrows join its arrows", bot.getArrows() == 140L);
		check("its own shots join its shots", bot.getSoulshots() == 60L);
		check("the rest stays loot", rest.size() == 2 && rest.get(1831) == 2L && rest.get(2509) == 5L);
		check("the found map is left as it was", found.size() == 5);
		final ColdBot plain = new ColdBot();
		final Map<Integer, Long> antidotes = Map.of(1831, 1L);
		check("nothing to take keeps the same map", ColdLife.toSupplies(plain, antidotes) == antidotes);
	}

	static void testWantedList()
	{
		{
			// A hunter saving up may take only the server's wants: a crafter's want is skipped, and one it holds that it may no longer take is let go.
			final WantedList only = new WantedList();
			final WantedList.Entry crafterWant = only.want("Giran", 1865, 500, 900L, 10L, 0L);
			final WantedList.Entry serverWant = only.want("Giran", 1805, 1805, 0L, 1L, 0L);
			final java.util.function.IntToDoubleFunction any = item -> 1.0;
			check("a filtered hunter skips what it may not take", only.chase(7L, any, e -> e.wantedBy() == 0L, 0L) == serverWant);
			only.release(7L);
			check("unfiltered, it takes the oldest", only.chase(8L, any, 0L) == crafterWant);
			check("a held want it may no longer take is let go", (only.chase(8L, any, e -> e.wantedBy() == 0L, 0L) == serverWant) && !crafterWant.chasers().contains(8L));
		}
		final int varnish = 1865;
		final int bone = 1872;
		final long hour = 3_600_000L;
		final WantedList list = new WantedList();
		final WantedList.Entry big = list.want("Giran", varnish, 500, 900L, 600L, 0L);
		list.want("Giran", bone, 500, 900L, 3L, 0L);
		check("a crafter posts what it lacks", (big != null) && (list.entries().size() == 2) && (list.remaining(varnish) == 600L));
		check("posting again does not stack it up", (list.want("Giran", varnish, 500, 900L, 600L, 0L) == big) && (list.remaining(varnish) == 600L));
		// One hunter brings in 30 Varnish an hour: 600 in 4 hours takes 5 of them; 3 bones at 2 an hour take one.
		final java.util.function.IntToDoubleFunction pace = item -> (item == varnish) ? 30.0 : (item == bone) ? 2.0 : 0.0;
		final WantedList.Entry first = list.chase(1L, pace, 0L);
		check("the first hunter takes the oldest want it can find", (first == big) && (big.needed() == 5) && big.chasers().equals(Set.of(1L)));
		check("its time is about twice what the chasers should take", big.deadline() == (8L * hour));
		for (long hunter = 2; hunter <= 5; hunter++)
		{
			list.chase(hunter, pace, 0L);
		}
		check("as many chase it as it takes, and no more", (big.chasers().size() == 5) && (list.chase(6L, pace, 0L).itemId() == bone));
		check("the next goes to the small want, one is enough", (list.chase(7L, pace, 0L) == null) && (list.chasing(6L).needed() == 1));
		check("a hunter keeps the want it has", list.chase(1L, pace, 0L) == big);
		check("a hunter that cannot find it takes nothing", list.chase(8L, item -> 0.0, 0L) == null);
		check("the crafter does not chase its own want", list.chase(900L, pace, 0L) == null);

		list.fill(varnish, 550L);
		check("what the traders buy fills it", (big.remaining() == 50L) && list.isWanted(varnish));
		final List<WantedList.Entry> done = list.fill(varnish, 80L);
		check("a filled want is dropped and its hunters are free", done.contains(big) && !list.isWanted(varnish) && (list.chasing(1L) == null));

		final List<WantedList.Entry> gone = list.expire(25L * hour);
		check("a want out of time is dropped", (gone.size() == 1) && list.entries().isEmpty() && (list.chasing(6L) == null));
		check("and not posted again for a while", (list.want("Giran", bone, 500, 900L, 3L, 26L * hour) == null) && (list.want("Giran", bone, 500, 900L, 3L, 50L * hour) != null));
		list.withdraw(500);
		check("a want goes when the piece no longer lacks it", list.entries().isEmpty());
		list.setParams(new WantedList.Params(false, 4.0, 5, 24.0));
		check("switched off, nothing is posted", list.want("Giran", varnish, 500, 900L, 10L, 60L * hour) == null);
		{
			// FPC-468: one recipe wanted for itself gets at least RecipeGoalMinChasers hunters, a material still gets what its pace asks.
			final WantedList recipes = new WantedList();
			final int recipeId = 1804;
			final java.util.function.IntToDoubleFunction quick = item -> 1.0; // one hunter alone would find it in an hour
			final WantedList.Entry goal = recipes.want("Gludio", recipeId, recipeId, 0L, 1L, 0L);
			final WantedList.Entry crafted = recipes.want("Gludio", bone, 500, 900L, 1L, 0L);
			recipes.chase(1L, quick, e -> e == goal, 0L);
			check("a recipe wanted for itself asks for three hunters", goal.recipe() && (goal.needed() == 3) && !crafted.recipe());
			check("the extra hunters do not shorten its time", goal.deadline() == (2L * hour));
			recipes.chase(2L, quick, e -> e == goal, 0L);
			recipes.chase(3L, quick, e -> e == goal, 0L);
			check("three hunters take it, the fourth does not", (goal.chasers().size() == 3) && (recipes.chase(4L, quick, e -> e == goal, 0L) == null));
			recipes.chase(5L, quick, e -> e == crafted, 0L);
			check("a material one hunter can bring in gets one", crafted.needed() == 1);
			final WantedList.Entry found = recipes.fill(recipeId, 1L).get(0);
			check("the first recipe brought in fills it and frees its hunters", (found == goal) && (recipes.chasing(1L) == null) && (recipes.chasing(3L) == null));
			final WantedList old = new WantedList();
			old.setParams(new WantedList.Params(true, 4.0, 5, 24.0, 1));
			final WantedList.Entry single = old.want("Gludio", recipeId, recipeId, 0L, 1L, 0L);
			old.chase(1L, quick, 0L);
			check("RecipeGoalMinChasers 1 keeps the old single hunter", single.needed() == 1);
		}

		// What a crafter lacks: materials no stock or vendor has, and an unknown recipe nobody holds.
		final GearCrafting.Recipe recipe = new GearCrafting.Recipe(2950, 500, 1, Map.of(varnish, 20, bone, 5, 1864, 10), 1, 1);
		final GearCrafting.Market market = new GearCrafting.Market()
		{
			@Override
			public long inStock(int itemId)
			{
				return (itemId == varnish) ? 5L : 0L;
			}

			@Override
			public long referencePrice(int itemId)
			{
				return 100L;
			}

			@Override
			public long vendorPrice(int itemId)
			{
				return (itemId == 1864) ? 50L : 0L;
			}
		};
		final Map<Integer, Long> lacking = GearCrafting.missing(recipe, 30, Set.of(), market);
		check("it lacks the materials short in stock and the recipe", (lacking != null) && lacking.equals(Map.of(2950, 1L, varnish, 15L, bone, 5L)));
		check("below the piece's level or grade it posts nothing", GearCrafting.missing(recipe, 10, Set.of(), market) == null);
	}

	static void testGearRules()
	{
		check("a bow is not a warrior's weapon", !LivingGear.fits(PIECES.get(12), WARRIOR));
		final LivingGear.Piece normalC = new LivingGear.Piece(900, "Sword of C", LivingGear.Kind.WEAPON, 2, "SWORD", false, false, false, 120, 60, 0, 0, 5000L);
		final LivingGear.Piece shadowC = new LivingGear.Piece(901, "Shadow Item: Sword of C", LivingGear.Kind.WEAPON, 2, "SWORD", false, false, false, 120, 60, 0, 0, 0L);
		final LivingGear.Piece normalA = new LivingGear.Piece(902, "Sword of A", LivingGear.Kind.WEAPON, 4, "SWORD", false, false, false, 200, 80, 0, 0, 5000L);
		final Map<Integer, LivingGear.Piece> shadowItems = Map.of(900, normalC, 901, shadowC, 902, normalA);
		final LivingGear.Items shadowLookup = shadowItems::get;
		final Map<LivingGear.Slot, Integer> bare = new java.util.EnumMap<>(LivingGear.Slot.class);
		check("from level 40 a bot buys the shadow C weapon and not the normal one", (LivingGear.target(bare, shadowC, WARRIOR, 45, shadowLookup) == LivingGear.Slot.WEAPON) && (LivingGear.target(bare, normalC, WARRIOR, 45, shadowLookup) == null) && (LivingGear.target(bare, normalA, WARRIOR, 65, shadowLookup) == LivingGear.Slot.WEAPON));
		check("no C grade weapon is open to a bot before level 40", LivingGear.target(bare, normalC, WARRIOR, 39, shadowLookup) == null);
		check("a shadow weapon wears out with use", !LivingGear.wornOut(7L, 1_000_000L, 0L, 300) && LivingGear.wornOut(7L, 1_000_000L, 301L * 60_000L, 300) && !LivingGear.wornOut(7L, 1_000_000L, 60_000L, 0));
		final Map<LivingGear.Slot, Integer> armed = new java.util.EnumMap<>(LivingGear.Slot.class);
		armed.put(LivingGear.Slot.WEAPON, 10);
		armed.put(LivingGear.Slot.SHIELD, 30);
		final LivingGear.Piece twoHander = PIECES.get(15);
		final List<LivingGear.Change> swapped = LivingGear.shop(armed, new LivingGear.Fit("HEAVY", Set.of("SWORD"), false, true, 0), 5, 100_000L, List.of(new LivingGear.Offer(twoHander, 3000L, true)), PIECES::get);
		check("a two-handed weapon takes the shield off", !swapped.isEmpty() && !armed.containsKey(LivingGear.Slot.SHIELD) && swapped.get(0).removed().contains(30));
		check("a staff is not a fighter's weapon", !LivingGear.fits(PIECES.get(14), WARRIOR) && LivingGear.fits(PIECES.get(14), new LivingGear.Fit("MAGIC", Set.of(), true, true, 0)));
		check("heavy armor fits a heavy class, light armor does not", LivingGear.fits(PIECES.get(22), WARRIOR) && !LivingGear.fits(PIECES.get(20), WARRIOR));
		check("a one-handed class takes no two-hander", !LivingGear.fits(PIECES.get(15), new LivingGear.Fit("HEAVY", Set.of("SWORD"), false, true, 1)));
		final LivingGear.Fit healer = new LivingGear.Fit("MAGIC", Set.of(), true, true, 1);
		final LivingGear.Piece heavyHelmet = armor(970, "Heavy Set Helmet", LivingGear.Kind.HEAD, "HEAVY", false, 90, 0, 5000);
		final LivingGear.Piece robeGloves = armor(971, "Robe Set Gloves", LivingGear.Kind.GLOVES, "MAGIC", false, 40, 0, 5000);
		final LivingGear.Piece sharedBoots = armor(972, "Shared Boots", LivingGear.Kind.FEET, "HEAVY|LIGHT", false, 60, 0, 5000);
		check("a robe class wears no helmet of a heavy set", !LivingGear.fits(heavyHelmet, healer) && LivingGear.fits(heavyHelmet, WARRIOR));
		check("robe set gloves fit a robe class only", LivingGear.fits(robeGloves, healer) && !LivingGear.fits(robeGloves, WARRIOR));
		check("boots shared by a heavy and a light set fit both, not a robe", LivingGear.fits(sharedBoots, WARRIOR) && LivingGear.fits(sharedBoots, new LivingGear.Fit("LIGHT", Set.of("DAGGER"), false, false, 0)) && !LivingGear.fits(sharedBoots, healer));
		check("a helmet of no set fits anyone", LivingGear.fits(PIECES.get(50), healer) && LivingGear.fits(PIECES.get(50), WARRIOR));
		final Map<Integer, LivingGear.Piece> mixed = Map.of(970, heavyHelmet, 971, robeGloves);
		final Map<LivingGear.Slot, Integer> wornMixed = gear("head:970");
		check("a healer in a heavy helmet trades it for a weaker one that fits", LivingGear.target(wornMixed, PIECES.get(50), healer, 20, id -> (mixed.containsKey(id) ? mixed.get(id) : PIECES.get(id))) == LivingGear.Slot.HEAD);
		final LivingGear.Piece robeA = armor(980, "Robe of Set A", LivingGear.Kind.CHEST, "MAGIC", false, 50, 0, 5000);
		final LivingGear.Piece circletA = armor(981, "Circlet of Set A", LivingGear.Kind.HEAD, "MAGIC", false, 30, 0, 5000);
		final LivingGear.Piece circletB = armor(982, "Circlet of Set B", LivingGear.Kind.HEAD, "MAGIC", false, 40, 0, 5000);
		final Map<Integer, LivingGear.Piece> setPieces = Map.of(980, robeA, 981, circletA, 982, circletB);
		final LivingGear.Items setItems = new LivingGear.Items()
		{
			@Override
			public LivingGear.Piece piece(int itemId)
			{
				return setPieces.containsKey(itemId) ? setPieces.get(itemId) : PIECES.get(itemId);
			}

			@Override
			public boolean inSet(int chestId, int pieceId)
			{
				return (chestId == 980) && (pieceId == 981);
			}
		};
		final List<LivingGear.Offer> circlets = List.of(new LivingGear.Offer(circletB, 1000L, true), new LivingGear.Offer(circletA, 1000L, true));
		final Map<LivingGear.Slot, Integer> inRobeA = gear("chest:980");
		final List<LivingGear.Change> setBuy = LivingGear.shop(inRobeA, healer, 10, 10_000L, circlets, setItems);
		check("a bot takes the helmet of its chest's set over a stronger one of another set", (setBuy.size() == 1) && (setBuy.get(0).piece().itemId() == 981));
		check("and swaps another set's helmet for its own set's", LivingGear.target(gear("chest:980,head:982"), circletA, healer, 10, setItems) == LivingGear.Slot.HEAD);
		check("but keeps it when it wears its own set's", LivingGear.target(gear("chest:980,head:981"), circletB, healer, 10, setItems) == null);
		check("with no set piece for sale it takes the best other one", LivingGear.shop(gear("chest:980"), healer, 10, 10_000L, List.of(new LivingGear.Offer(circletB, 1000L, true)), setItems).size() == 1);
		final List<LivingGear.Change> plannerBuy = GearPlanner.shopThenFill(gear("chest:980"), healer, 10, 10_000L, circlets, setItems, Set.of(), g -> g.containsKey(LivingGear.Slot.HEAD) ? 100.0 : 50.0, 100.0);
		check("the payback shopper also takes its own set's helmet", (plannerBuy.size() == 1) && (plannerBuy.get(0).piece().itemId() == 981));

		check("a better sword goes in the weapon slot", LivingGear.target(gear("weapon:10"), PIECES.get(11), WARRIOR, 15, GEAR_ITEMS) == LivingGear.Slot.WEAPON);
		check("a worse sword does not", LivingGear.target(gear("weapon:11"), PIECES.get(10), WARRIOR, 15, GEAR_ITEMS) == null);
		check("a D-grade sword waits for level 20", (LivingGear.target(gear("weapon:11"), PIECES.get(13), WARRIOR, 19, GEAR_ITEMS) == null) && (LivingGear.target(gear("weapon:11"), PIECES.get(13), WARRIOR, 20, GEAR_ITEMS) == LivingGear.Slot.WEAPON));
		check("any fitting armor beats armor the class does not use", LivingGear.target(gear("chest:20"), PIECES.get(22), WARRIOR, 15, GEAR_ITEMS) == LivingGear.Slot.CHEST);

		final Map<LivingGear.Slot, Integer> plate = gear("chest:22,legs:23");
		check("a full plate must beat chest and legs together", LivingGear.target(plate, armor(25, "Weak Full", LivingGear.Kind.CHEST, "HEAVY", true, 45, 0, 1), WARRIOR, 15, GEAR_ITEMS) == null);
		final List<LivingGear.Change> full = LivingGear.wearDrops(plate, List.of(PIECES.get(24)), WARRIOR, 15, GEAR_ITEMS);
		check("a better full plate replaces both", (full.size() == 1) && full.get(0).removed().containsAll(List.of(22, 23)) && "chest:24".equals(LivingGear.encode(plate)));
		check("no legs under a full plate", LivingGear.target(plate, PIECES.get(23), WARRIOR, 15, GEAR_ITEMS) == null);

		final Map<LivingGear.Slot, Integer> sword = gear("weapon:10,shield:30");
		final List<LivingGear.Change> twoHands = LivingGear.wearDrops(sword, List.of(PIECES.get(15)), WARRIOR, 15, GEAR_ITEMS);
		check("a two-hander takes the shield off", (twoHands.size() == 1) && twoHands.get(0).removed().equals(List.of(10, 30)) && "weapon:15".equals(LivingGear.encode(sword)));
		check("no shield with a two-hander", LivingGear.target(sword, PIECES.get(30), WARRIOR, 15, GEAR_ITEMS) == null);

		final Map<LivingGear.Slot, Integer> rings = gear("ring1:40");
		LivingGear.wearDrops(rings, List.of(PIECES.get(41), PIECES.get(40)), WARRIOR, 15, GEAR_ITEMS);
		check("a ring fills the empty ring slot and a same ring is no gain", "ring1:40,ring2:41".equals(LivingGear.encode(rings)));

		final Map<LivingGear.Slot, Integer> kit = gear("weapon:10,chest:20,legs:21");
		final List<LivingGear.Change> bought = LivingGear.shop(kit, WARRIOR, 15, 19_000L, List.of( //
			new LivingGear.Offer(PIECES.get(11), 5000L, true), new LivingGear.Offer(PIECES.get(22), 8000L, true), new LivingGear.Offer(PIECES.get(23), 6000L, false), //
			new LivingGear.Offer(PIECES.get(30), 3000L, true), new LivingGear.Offer(PIECES.get(40), 1000L, true), new LivingGear.Offer(PIECES.get(40), 900L, false)), GEAR_ITEMS);
		check("shops weapon, chest, legs in order within budget", "weapon:11,chest:22,legs:23".equals(LivingGear.encode(kit)) && (bought.size() == 3) && bought.get(2).removed().equals(List.of(21)));
		final List<LivingGear.Change> ring = LivingGear.shop(gear("weapon:11"), WARRIOR, 15, 1000L, List.of(new LivingGear.Offer(PIECES.get(40), 1000L, true), new LivingGear.Offer(PIECES.get(40), 1000L, false)), GEAR_ITEMS);
		check("a shop's offer before a player's at the same price", (ring.size() == 1) && ring.get(0).shop());

		check("a small gain is not worth a trip", !LivingGear.good(gear("weapon:10"), LivingGear.Slot.WEAPON, weapon(16, "Sword+", 0, "SWORD", false, false, 21, 0, 1), WARRIOR, GEAR_ITEMS));
		check("a big gain is", LivingGear.good(gear("weapon:10"), LivingGear.Slot.WEAPON, PIECES.get(11), WARRIOR, GEAR_ITEMS));

		check("row text round trip", "weapon:11,chest:22,ring1:40,ring2:41".equals(LivingGear.encode(gear("ring2:41,weapon:11,chest:22,ring1:40"))));
		check("no row text means not converted yet", LivingGear.decode(null) == null);
		check("a damaged pair is skipped", "weapon:11".equals(LivingGear.encode(gear("weapon:11,hat:x,:5,bogus:3"))));
		check("gear behind its level", (LivingGear.behind(gear("weapon:11,chest:22"), 25, GEAR_ITEMS) == 1) && (LivingGear.behind(gear("weapon:13,chest:22"), 15, GEAR_ITEMS) == 0));
		check("tier follows the weapon grade", (LivingGear.tierFor(0, 10) == 0) && (LivingGear.tierFor(1, 10) == 2) && (LivingGear.tierFor(3, 10) == 6) && (LivingGear.tierFor(5, 10) == 8));
		check("starter items sort into slots", "weapon:10,chest:20,legs:21".equals(LivingGear.encode(LivingGear.assign(List.of(20, 10, 21, 99), GEAR_ITEMS))));

		final Random random = new Random(3);
		check("a sure drop always drops, an impossible one never", LivingGear.roll(Map.of(1, 1.0, 2, 0.0), 5, random).equals(List.of(1)) && LivingGear.roll(Map.of(1, 1.0), 0, random).isEmpty());

		final List<DropYield.Drop> drops = List.of(new DropYield.Drop(DropYield.ADENA, 100, 100, 10, 20), new DropYield.Drop(5, 100, 50, 1, 1), new DropYield.Drop(5, 50, 20, 1, 1));
		final Map<Integer, Double> chances = DropYield.chances(drops, List.of(new DropYield.Drop(6, 100, 30, 1, 1)), true, 10, 10, DropYield.Rates.plain(), plainItems());
		check("drop chances per item, merged and with spoils", (chances.size() == 2) && (Math.abs(chances.get(5) - (1 - (0.5 * 0.9))) < 1e-9) && (Math.abs(chances.get(6) - 0.3) < 1e-9));
	}

	/** The gear rules (gearing design Fix 5 and 6): one shopping list, weapon, armor, jewelry, grade floor, lag cap, resale, horizon, jewelry gate, armor by role. */
	static void testGearRulesBasket()
	{
		final Map<Integer, LivingGear.Piece> p = new HashMap<>();
		// no grade
		p.put(1, new LivingGear.Piece(1, "Sword 1", LivingGear.Kind.WEAPON, 0, "SWORD", false, false, false, 20, 10, 0, 0, 50L));
		p.put(2, new LivingGear.Piece(2, "Sword 2", LivingGear.Kind.WEAPON, 0, "SWORD", false, false, false, 30, 15, 0, 0, 1000L));
		p.put(3, new LivingGear.Piece(3, "Sword 3", LivingGear.Kind.WEAPON, 0, "SWORD", false, false, false, 40, 20, 0, 0, 3000L));
		p.put(10, new LivingGear.Piece(10, "Tunic 1", LivingGear.Kind.CHEST, 0, "HEAVY", false, false, false, 0, 0, 20, 0, 100L));
		p.put(11, new LivingGear.Piece(11, "Tunic 2", LivingGear.Kind.CHEST, 0, "HEAVY", false, false, false, 0, 0, 30, 0, 1000L));
		p.put(12, new LivingGear.Piece(12, "Tunic 3", LivingGear.Kind.CHEST, 0, "HEAVY", false, false, false, 0, 0, 40, 0, 3000L));
		p.put(20, new LivingGear.Piece(20, "Ring 1", LivingGear.Kind.RING, 0, "NONE", false, false, false, 0, 0, 0, 5, 50L));
		p.put(21, new LivingGear.Piece(21, "Ring 2", LivingGear.Kind.RING, 0, "NONE", false, false, false, 0, 0, 0, 8, 500L));
		// D grade
		p.put(30, new LivingGear.Piece(30, "D Sword", LivingGear.Kind.WEAPON, 1, "SWORD", false, false, false, 60, 30, 0, 0, 10_000L));
		p.put(31, new LivingGear.Piece(31, "D Heavy", LivingGear.Kind.CHEST, 1, "HEAVY", false, false, false, 0, 0, 60, 0, 10_000L));
		p.put(32, new LivingGear.Piece(32, "D Light", LivingGear.Kind.CHEST, 1, "LIGHT", false, false, false, 0, 0, 45, 0, 10_000L));
		p.put(33, new LivingGear.Piece(33, "D Heavy Legs", LivingGear.Kind.LEGS, 1, "HEAVY", false, false, false, 0, 0, 40, 0, 5000L));
		p.put(34, new LivingGear.Piece(34, "D Light Legs", LivingGear.Kind.LEGS, 1, "LIGHT", false, false, false, 0, 0, 30, 0, 5000L));
		p.put(35, new LivingGear.Piece(35, "D Heavy Plain", LivingGear.Kind.CHEST, 1, "HEAVY", false, false, false, 0, 0, 62, 0, 9000L));
		final LivingGear.Items items = p::get;
		final LivingGear.Fit fighter = new LivingGear.Fit("HEAVY", Set.of("SWORD"), false, true, 1);
		final GearRules.Wearer heavy = new GearRules.Wearer(GearRules.Role.HEAVY, false);
		final GearRules.Params rules = GearRules.Params.defaults();
		final GearRules.Resale resale = id -> p.get(id).sellPrice();
		final List<LivingGear.Offer> ng = List.of(new LivingGear.Offer(p.get(1), 100L, true), new LivingGear.Offer(p.get(2), 2000L, true), new LivingGear.Offer(p.get(3), 6000L, true), new LivingGear.Offer(p.get(10), 200L, true), new LivingGear.Offer(p.get(11), 2000L, true), new LivingGear.Offer(p.get(20), 100L, true), new LivingGear.Offer(p.get(21), 1000L, true));

		// Cycle 1: weapon, armor and jewelry in one go, the best it can afford of each, weapon first.
		final Map<LivingGear.Slot, Integer> bare = new java.util.EnumMap<>(LivingGear.Slot.class);
		final List<LivingGear.Change> first = GearRules.basket(bare, fighter, heavy, 8, 2500L, ng, items, Set.of(), rules, GearRules.NO_TABLE, resale);
		check("cycle 1 buys weapon, then armor, then the first ring", (first.size() >= 3) && (first.get(0).piece().itemId() == 2) && (first.get(1).piece().itemId() == 10) && (first.get(2).piece().itemId() == 20));

		// Resale: the step costs its price less what the old piece sells for, so 4,500 buys Sword 3 (6,000) over Sword 2 (sells 1,000)... and the bot skips steps.
		final Map<LivingGear.Slot, Integer> worn = new java.util.EnumMap<>(LivingGear.Slot.class);
		worn.put(LivingGear.Slot.WEAPON, 2);
		final List<LivingGear.Change> step = GearRules.basket(worn, fighter, heavy, 12, 5000L, ng, items, Set.of(), rules, GearRules.NO_TABLE, resale);
		check("a step costs its price less the resale of what it replaces", !step.isEmpty() && (step.get(0).piece().itemId() == 3));

		// Horizon: at 18 (two levels before D) no sword it would replace at 20, unless cheap; an empty slot is still filled.
		final Map<LivingGear.Slot, Integer> late = new java.util.EnumMap<>(LivingGear.Slot.class);
		late.put(LivingGear.Slot.WEAPON, 2);
		late.put(LivingGear.Slot.CHEST, 11);
		check("no weapon bought within the horizon of the next grade", GearRules.basket(new java.util.EnumMap<>(late), fighter, heavy, 18, 20_000L, ng, items, Set.of(), rules, GearRules.NO_TABLE, resale).stream().noneMatch(c -> c.slot() == LivingGear.Slot.WEAPON));
		check("unless it is a small share of the budget", GearRules.basket(new java.util.EnumMap<>(late), fighter, heavy, 18, 60_000L, ng, items, Set.of(), rules, GearRules.NO_TABLE, resale).stream().anyMatch(c -> c.piece().itemId() == 3));

		// Grade floor: at D the no-grade sword is not bought even when cheap; the D sword is.
		final List<LivingGear.Offer> withD = new ArrayList<>(ng);
		withD.add(new LivingGear.Offer(p.get(30), 20_000L, true));
		final Map<LivingGear.Slot, Integer> atD = new java.util.EnumMap<>(LivingGear.Slot.class);
		atD.put(LivingGear.Slot.WEAPON, 1);
		check("no no-grade weapon at D grade", GearRules.basket(new java.util.EnumMap<>(atD), fighter, heavy, 22, 5000L, withD, items, Set.of(), rules, GearRules.NO_TABLE, resale).stream().noneMatch(c -> c.slot() == LivingGear.Slot.WEAPON));
		check("the D weapon is bought once affordable", GearRules.basket(new java.util.EnumMap<>(atD), fighter, heavy, 22, 25_000L, withD, items, Set.of(), rules, GearRules.NO_TABLE, resale).stream().anyMatch(c -> c.piece().itemId() == 30));
		check("jewelry may be a grade lower", GearRules.basket(new java.util.EnumMap<>(atD), fighter, heavy, 22, 150L, withD, items, Set.of(), rules, GearRules.NO_TABLE, resale).stream().anyMatch(c -> c.piece().itemId() == 20));

		// Lag cap: at C (level 45) a no-grade chest is two grades behind and goes first, ahead of the weapon.
		final Map<LivingGear.Slot, Integer> lag = new java.util.EnumMap<>(LivingGear.Slot.class);
		lag.put(LivingGear.Slot.WEAPON, 30);
		lag.put(LivingGear.Slot.CHEST, 10);
		check("a slot two grades behind goes first", GearRules.order(lag, 45, items).get(0) == LivingGear.Slot.CHEST);

		// Jewelry gate: with the first sword and chest, the better ring waits until sword and chest are a step ahead.
		final Map<LivingGear.Slot, Integer> low = new java.util.EnumMap<>(LivingGear.Slot.class);
		low.put(LivingGear.Slot.WEAPON, 1);
		low.put(LivingGear.Slot.CHEST, 10);
		low.put(LivingGear.Slot.RING1, 20);
		low.put(LivingGear.Slot.RING2, 20);
		final List<LivingGear.Offer> rings = List.of(new LivingGear.Offer(p.get(1), 100L, true), new LivingGear.Offer(p.get(2), 2000L, true), new LivingGear.Offer(p.get(3), 6000L, true), new LivingGear.Offer(p.get(10), 200L, true), new LivingGear.Offer(p.get(11), 2000L, true), new LivingGear.Offer(p.get(12), 6000L, true), new LivingGear.Offer(p.get(20), 100L, true), new LivingGear.Offer(p.get(21), 1000L, true));
		check("jewelry step 2 waits for sword and chest step 3", GearRules.basket(new java.util.EnumMap<>(low), fighter, heavy, 10, 600L, rings, items, Set.of(LivingGear.Slot.WEAPON, LivingGear.Slot.CHEST), rules, GearRules.NO_TABLE, resale).isEmpty());
		low.put(LivingGear.Slot.WEAPON, 2);
		low.put(LivingGear.Slot.CHEST, 11);
		check("step 2 sword and chest are not enough", GearRules.basket(new java.util.EnumMap<>(low), fighter, heavy, 10, 60_000L, rings, items, Set.of(LivingGear.Slot.WEAPON, LivingGear.Slot.CHEST), rules, GearRules.NO_TABLE, resale).isEmpty());
		low.put(LivingGear.Slot.WEAPON, 3);
		low.put(LivingGear.Slot.CHEST, 12);
		check("and then costs at most the jewelry share", GearRules.basket(new java.util.EnumMap<>(low), fighter, heavy, 10, 6000L, rings, items, Set.of(), rules, GearRules.NO_TABLE, resale).isEmpty() && GearRules.basket(new java.util.EnumMap<>(low), fighter, heavy, 10, 60_000L, rings, items, Set.of(), rules, GearRules.NO_TABLE, resale).stream().anyMatch(c -> c.piece().itemId() == 21));

		// Armor by role: a heavy fighter takes the light set the table ranks first; a set within the tie loses on the second score; set legs follow the chest.
		final GearRules.Armor table = GearRules.table(List.of("HEAVY D 32 100 50 # light", "HEAVY D 31 98 100", "HEAVY D 35 90 100", "TANK D 31 100 90", "TANK D 32 70 100"), chest -> (chest == 32) ? Set.of(34) : (chest == 31) ? Set.of(33) : Set.of());
		final List<LivingGear.Offer> dArmor = List.of(new LivingGear.Offer(p.get(31), 20_000L, true), new LivingGear.Offer(p.get(32), 20_000L, true), new LivingGear.Offer(p.get(33), 10_000L, true), new LivingGear.Offer(p.get(34), 10_000L, true), new LivingGear.Offer(p.get(35), 18_000L, true));
		final Map<LivingGear.Slot, Integer> dWorn = new java.util.EnumMap<>(LivingGear.Slot.class);
		dWorn.put(LivingGear.Slot.WEAPON, 30);
		final List<LivingGear.Change> tie = GearRules.basket(new java.util.EnumMap<>(dWorn), fighter, heavy, 25, 100_000L, dArmor, items, Set.of(), rules, table, resale);
		check("within the tie the second score decides (98/100 over 100/50)", tie.stream().anyMatch(c -> c.piece().itemId() == 31) && tie.stream().noneMatch(c -> c.piece().itemId() == 32));
		check("the legs follow the chest's set", tie.stream().anyMatch(c -> c.piece().itemId() == 33));
		final GearRules.Armor apart = GearRules.table(List.of("HEAVY D 32 100 50", "HEAVY D 31 90 100"), chest -> (chest == 32) ? Set.of(34) : Set.of(33));
		final Map<LivingGear.Slot, Integer> lightGear = new java.util.EnumMap<>(dWorn);
		final List<LivingGear.Change> light = GearRules.basket(lightGear, fighter, heavy, 25, 100_000L, dArmor, items, Set.of(), rules, apart, resale);
		check("a heavy fighter wears the light set its role ranks first, with its light legs", light.stream().anyMatch(c -> c.piece().itemId() == 32) && light.stream().anyMatch(c -> c.piece().itemId() == 34) && "LIGHT".equals(GearRules.wornFit(lightGear, fighter, heavy, 25, items, apart).armor()));
		check("at the next grade its light D set keeps its armor type until a new chest replaces it", "LIGHT".equals(GearRules.wornFit(lightGear, fighter, heavy, 41, items, apart).armor()));
		final GearRules.Armor loop = GearRules.table(List.of("HEAVY D 31 90 50", "HEAVY D 32 92 40", "HEAVY D 35 94 30"), chest -> Set.of());
		final Map<LivingGear.Slot, Integer> in92 = new java.util.EnumMap<>(Map.of(LivingGear.Slot.WEAPON, 30, LivingGear.Slot.CHEST, 32));
		final Map<LivingGear.Slot, Integer> in94 = new java.util.EnumMap<>(Map.of(LivingGear.Slot.WEAPON, 30, LivingGear.Slot.CHEST, 35));
		final Map<LivingGear.Slot, Integer> in90 = new java.util.EnumMap<>(Map.of(LivingGear.Slot.WEAPON, 30, LivingGear.Slot.CHEST, 31));
		check("the armor order never loops (92/40 over 94/30 over 90/50)", !GearRules.chestAllowed(in92, p.get(35), heavy, 25, rules, loop) && !GearRules.chestAllowed(in92, p.get(31), heavy, 25, rules, loop) && GearRules.chestAllowed(in94, p.get(32), heavy, 25, rules, loop) && !GearRules.chestAllowed(in94, p.get(31), heavy, 25, rules, loop) && GearRules.chestAllowed(in90, p.get(35), heavy, 25, rules, loop));
		check("a dropped chest that ranks lower is not put on", !GearRules.chestAllowed(lightGear, p.get(31), heavy, 25, rules, apart) && GearRules.chestAllowed(new java.util.EnumMap<>(dWorn), p.get(31), heavy, 25, rules, apart));

		// Wish and goal: the next step to save for, and the best piece to have crafted.
		final LivingGear.Change next = GearRules.wish(new java.util.EnumMap<>(Map.of(LivingGear.Slot.WEAPON, 2)), fighter, heavy, 12, 0L, ng, items, rules, GearRules.NO_TABLE, resale);
		final LivingGear.Change goal = GearRules.goal(new java.util.EnumMap<>(Map.of(LivingGear.Slot.WEAPON, 1)), fighter, heavy, 12, 0L, ng, items, rules, GearRules.NO_TABLE, resale);
		check("it saves for the next step and orders the best one", (next != null) && (next.piece().itemId() == 3) && (goal != null) && (goal.piece().itemId() == 3));

		try
		{
			final GearRules.Armor real = GearRules.table(java.nio.file.Files.readAllLines(java.nio.file.Path.of("dist/game/modules/living-population/data/armor_ranks.tsv")), chest -> Set.of());
			check("the shipped armor table reads: Plated Leather tops heavy damage at C, Full Plate tops tanks", (real.scores(GearRules.Role.HEAVY, 2, 398) != null) && (real.scores(GearRules.Role.HEAVY, 2, 398)[0] == 100) && (real.scores(GearRules.Role.TANK, 2, 356) != null) && (real.scores(GearRules.Role.TANK, 2, 356)[0] == 100) && real.ranks(GearRules.Role.HEALER, 5));
		}
		catch (java.io.IOException e)
		{
			check("the shipped armor table reads", false);
		}
		check("a bot whose gear is held for a test buys and wishes for nothing under the gear rules", GearRules.basket(new java.util.EnumMap<>(LivingGear.Slot.class), LivingGear.HELD, heavy, 12, 1_000_000L, ng, items, Set.of(), rules, GearRules.NO_TABLE, resale).isEmpty() && (GearRules.wish(new java.util.EnumMap<>(LivingGear.Slot.class), LivingGear.HELD, heavy, 12, 1_000_000L, ng, items, rules, GearRules.NO_TABLE, resale) == null));
		check("a held bot stays held when a dropped chest of another armor type is weighed", GearRules.withArmor(LivingGear.HELD, "LIGHT") == LivingGear.HELD);
		check("roles: a healer is held back by mana, a summoner by cooldowns, an archer by its bow", (GearRules.wearer(16, new LivingGear.Fit("MAGIC", Set.of(), true, true, 1), false).role() == GearRules.Role.HEALER) && GearRules.wearer(16, new LivingGear.Fit("MAGIC", Set.of(), true, true, 1), false).mpBound() && !GearRules.wearer(96, new LivingGear.Fit("MAGIC", Set.of(), true, true, 1), false).mpBound() && (GearRules.wearer(92, new LivingGear.Fit("LIGHT", Set.of("BOW"), false, false, 0), false).role() == GearRules.Role.BOW) && (GearRules.wearer(91, fighter, true).role() == GearRules.Role.TANK));
		// The payback tiebreak: two swords the rules rank the same (same P.Atk); the one that earns its price back sooner wins, the cheaper without a valuation.
		final Map<Integer, LivingGear.Piece> twin = new HashMap<>();
		twin.put(50, new LivingGear.Piece(50, "Plain Twin", LivingGear.Kind.WEAPON, 0, "SWORD", false, false, false, 30, 15, 0, 0, 100L));
		twin.put(51, new LivingGear.Piece(51, "Keen Twin", LivingGear.Kind.WEAPON, 0, "SWORD", false, false, false, 30, 15, 0, 0, 100L));
		final LivingGear.Items twinItems = twin::get;
		final List<LivingGear.Offer> twins = List.of(new LivingGear.Offer(twin.get(50), 1000L, true), new LivingGear.Offer(twin.get(51), 2000L, true));
		final GearPlanner.Valuation keen = g -> (Integer.valueOf(51).equals(g.get(LivingGear.Slot.WEAPON)) ? 300.0 : (Integer.valueOf(50).equals(g.get(LivingGear.Slot.WEAPON)) ? 100.0 : 0.0));
		final List<LivingGear.Change> byPayback = GearRules.basket(new java.util.EnumMap<>(LivingGear.Slot.class), fighter, heavy, 8, 5000L, twins, twinItems, Set.of(), rules, GearRules.NO_TABLE, id -> 0L, keen);
		final List<LivingGear.Change> byPrice = GearRules.basket(new java.util.EnumMap<>(LivingGear.Slot.class), fighter, heavy, 8, 5000L, twins, twinItems, Set.of(), rules, GearRules.NO_TABLE, id -> 0L);
		check("ranked the same, the piece that earns its price back sooner is bought (2,000 at 300 an hour over 1,000 at 100)", !byPayback.isEmpty() && (byPayback.get(0).piece().itemId() == 51));
		check("without a valuation the cheaper of the two", !byPrice.isEmpty() && (byPrice.get(0).piece().itemId() == 50));
	}

	static void testGearShopping() throws Exception
	{
		final ColdLife.Context context = gearContext();

		// Starter gear and 30,000 adena: a much better sword it can afford is worth the trip.
		final ColdBot bot = bot(15, "Near Woods", 30_000L, 10L, 2L, 5000);
		bot.setGear("weapon:10,chest:20,legs:21");
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.advance(bot, 0L, 0L, context, log);
		check("a good upgrade it can afford sends it to town", ColdLife.ESCAPING.equals(bot.getActivity()) && log.stream().anyMatch(e -> e.text().contains("Can afford a better weapon: Long Sword for 5,000 adena")));
		LivingTravelTest.runUntil(bot, 0L, context, log, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		// A spare scroll first (400), then gear with 29,600 less a reserve of max(500, 15 x 250, 10%) = 3,750: 25,850. The
		// sword (5,000), then for the chest the best it can afford, the full plate (20,000, better than plate and legs
		// together). 850 is left, too little for anything else.
		check("buys piece by piece in shop order, the best it can afford", "weapon:11,chest:24".equals(bot.getGear()));
		check("sells what it replaced and pays the rest", bot.getAdena() == (30_000L - 400L - 25_000L + 120L));
		check("a town piece and a traded piece are logged", log.stream().anyMatch(e -> e.text().equals("Bought Long Sword (weapon, no grade, P.Atk 30, +10) in Alpha for 5,000 adena")) && log.stream().anyMatch(e -> e.text().equals("Bought Full Plate (chest, no grade, P.Def 55, +55) from another player for 20,000 adena")));
		check("the old pieces are sold", log.stream().anyMatch(e -> e.text().equals("Sold its old Short Sword, Shirt, Pants for 120 adena")));
		check("the visit is remembered", bot.getShoppedAt() > 0L);

		// Right after a visit, an upgrade alone does not send it back: it hunts a while first.
		final ColdBot again = bot(15, "Near Woods", 30_000L, 10L, 2L, 5000);
		again.setGear("weapon:10,chest:20,legs:21");
		again.setShoppedAt(1_000_000L);
		final List<DecisionLog.Event> soon = new ArrayList<>();
		ColdLife.advance(again, 1_000_000L + 300_000L, 0L, context, soon);
		check("no gear trip right after shopping", ColdLife.HUNTING.equals(again.getActivity()) && soon.stream().anyMatch(e -> e.text().contains("between gear trips")));
		ColdLife.advance(again, 1_000_000L + ColdLife.GEAR_TRIP_GAP_MS, 0L, context, soon);
		check("but goes once it has hunted long enough", ColdLife.ESCAPING.equals(again.getActivity()));
		final ColdBot reloaded = bot(15, "Near Woods", 0L, 0L, 0L, 5000);
		reloaded.setStatsJson(again.getStatsJson());
		check("the visit time survives a restart", reloaded.getShoppedAt() == 1_000_000L);

		// Nothing good within reach: it keeps hunting and says what it is saving for.
		final ColdBot poor = bot(15, "Near Woods", 4000L, 10L, 2L, 5000);
		poor.setGear("weapon:10,chest:22,legs:23");
		final List<DecisionLog.Event> wait = new ArrayList<>();
		ColdLife.advance(poor, 0L, 0L, context, wait);
		check("it does not save up for a weapon it cannot afford (rule 3 buys only what it can pay now)", ColdLife.HUNTING.equals(poor.getActivity()) && wait.stream().noneMatch(e -> e.text().contains("Wants a better weapon")));
		// With the gear rules, the clan's gear goal for a member is the step its own town visit saves for.
		ColdLife.setGearRules(GearRules.Params.defaults());
		try
		{
			final ColdBot ruled = bot(15, "Near Woods", 4000L, 10L, 2L, 5000);
			ruled.setGear("weapon:10,chest:22,legs:23");
			final List<DecisionLog.Event> ruledLog = new ArrayList<>();
			ColdLife.advance(ruled, 0L, 0L, context, ruledLog);
			final LivingGear.Change clanPick = ColdLife.clanWish(ruled, context);
			check("with the gear rules a clan's gear goal is the piece the member saves for itself", (clanPick != null) && ruledLog.stream().anyMatch(e -> e.text().contains("Wants a better " + clanPick.slot().label() + ": " + clanPick.piece().name() + " ")));
		}
		finally
		{
			ColdLife.setGearRules(null);
		}
	}

	static void testGearDrops() throws Exception
	{
		final ColdLife.Context context = gearContext();
		final ColdBot bot = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		bot.setGear("weapon:10,chest:22");
		final List<DecisionLog.Event> log = new ArrayList<>();
		final long loot = ColdLife.findDrops(bot, List.of(11, 12, 50, 999), context, log);
		check("wears the better drop that fits its class", "weapon:11,chest:22".equals(bot.getGear()) && log.stream().anyMatch(e -> e.text().equals("Found Long Sword (weapon, no grade, P.Atk 30, +10) while hunting and put it on")));
		check("sells the rest with what it took off", loot == (2000L + 750L + 100L));
		check("lists what it keeps to sell", log.stream().anyMatch(e -> e.text().equals("Picked up Bow, Helmet while hunting, to sell in town")));
		check("a gear tier follows the weapon", bot.getGearTier() == 0);
	}

	static void testTownTraders() throws Exception
	{
		final Map<String, Map<Integer, Long>> stock = new HashMap<>();
		final ColdLife.Context context = traderContext(100, stock, 20L);
		final ZoneCatalog.Town alpha = context.catalog().town("Alpha");

		// Short Sword is vendor-only junk; the Bow, the Helmet and 20 of the 30 Iron Ore go to the trader at 1.2 times the
		// vendor price; the other 10 ore wait in the warehouse.
		final ColdBot bot = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		bot.setGear("weapon:11,chest:22");
		bot.getItems().takeIn(10, 1L);
		bot.getItems().takeIn(12, 1L);
		bot.getItems().takeIn(50, 1L);
		bot.getItems().takeIn(IRON_ORE, 30L);
		final List<DecisionLog.Event> log = new ArrayList<>();
		final long paid = ColdLife.sellItems(bot, alpha, context, log);
		final long traded = ((2000L * 120L) / 100L) + ((750L * 120L) / 100L) + (20L * 12L);
		check("the trader pays 1.2 times the vendor price, the vendor takes the junk", (paid == (traded + 100L)) && (bot.getAdena() == paid));
		check("the trader's purchases are in the town's stock", stock.get("Alpha").equals(Map.of(12, 1L, 50, 1L, IRON_ORE, 20L)));
		check("the sale is saved with the bot's row", new java.util.HashSet<>(bot.takeSoldToTrader()).equals(java.util.Set.of("12:Alpha", "50:Alpha", IRON_ORE + ":Alpha")) && bot.takeSoldToTrader().isEmpty());
		check("ore over the cap waits in the warehouse and still counts toward its purse", bot.getItems().warehouse().equals(Map.of(IRON_ORE, 10L)) && bot.getItems().carried().isEmpty() && (bot.getItemsWorth() == 100L));
		check("the visit is logged", log.stream().anyMatch(e -> e.text().equals("Sold Bow, Helmet, 20 Iron Ore to the trader in Alpha for 3,540 adena")) && log.stream().anyMatch(e -> e.text().equals("Sold Short Sword to the vendor in Alpha for 100 adena")) && log.stream().anyMatch(e -> e.text().equals("The trader in Alpha buys no more 10 Iron Ore for now: keeps them to offer again")));

		// Paid once: another visit with the cap reached pays nothing and moves nothing.
		final long before = bot.getAdena();
		final List<DecisionLog.Event> again = new ArrayList<>();
		ColdLife.sellItems(bot, alpha, context, again);
		check("a full cap pays nothing more and the ore stays put", (bot.getAdena() == before) && stock.get("Alpha").get(IRON_ORE) == 20L && bot.getItems().warehouse().equals(Map.of(IRON_ORE, 10L)) && again.stream().noneMatch(e -> e.text().startsWith("Put ")));

		// FPC-564: chest keys it keeps stay in its bag, where the hunt looks for them, and the ones stored on earlier visits come back out.
		final ColdBot keys = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
		keys.setGear("weapon:11,chest:22");
		keys.getItems().takeIn(6666, 3L); // Deluxe Chest Key - Grade 2, fits level 25
		keys.getItems().visit(Map.of(6666, 3L), 100, context.storage().catalog()); // stored on an older visit
		keys.getItems().takeIn(6666, 2L); // found since
		check("an old visit had stored the keys", keys.getItems().warehouse().getOrDefault(6666, 0L) == 3L);
		final List<DecisionLog.Event> keyLog = new ArrayList<>();
		ColdLife.sellItems(keys, alpha, context, keyLog);
		check("its chest keys are carried, none left in the warehouse", (keys.getItems().carried().getOrDefault(6666, 0L) == 5L) && !keys.getItems().warehouse().containsKey(6666));
		check("the keys taken out are logged, none logged as stored", keyLog.stream().anyMatch(e -> e.text().startsWith("Took 3 ") && e.text().endsWith("out of its warehouse to carry for the chests")) && keyLog.stream().noneMatch(e -> e.text().startsWith("Put ")));

		// Once players buy the ore, the kept ore is sold on the next visit.
		stock.get("Alpha").put(IRON_ORE, 15L);
		ColdLife.sellItems(bot, alpha, context, new ArrayList<>());
		check("kept ore is offered again once the stock sells", (bot.getAdena() == (before + (5L * 12L))) && (stock.get("Alpha").get(IRON_ORE) == 20L) && bot.getItems().warehouse().equals(Map.of(IRON_ORE, 5L)));

		// No buy and resell loop: what the trader pays is below the reference price a bot pays to buy the same item.
		check("the trader pays less than the item costs to buy", context.storage().traderPrice(12) < (2L * context.storage().catalog().vendorPrice(12)));

		// A one-slot warehouse with a protected sword in it: the ore the trader cannot take is sold to the vendor.
		final Map<String, Map<Integer, Long>> fullStock = new HashMap<>(Map.of("Alpha", new HashMap<>(Map.of(IRON_ORE, 20L))));
		final ColdLife.Context tight = traderContext(1, fullStock, 20L);
		final ColdBot packed = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		packed.setGear("weapon:10,chest:22");
		packed.getItems().takeIn(13, 1L);
		packed.getItems().takeIn(IRON_ORE, 8L);
		final long sold = ColdLife.sellItems(packed, alpha, tight, new ArrayList<>());
		check("with no warehouse room, ore the trader cannot take goes to the vendor", (sold == 80L) && packed.getItems().warehouse().equals(Map.of(13, 1L)) && packed.getItems().carried().isEmpty() && (fullStock.get("Alpha").get(IRON_ORE) == 20L));
	}

	/** The weapon rules through a town visit and a sale: what it keeps, what it sells, what it buys, what it holds back. */
	static void testWeaponRules() throws Exception
	{
		final ColdLife.Context stored = storageContext(10, null);

		// An unsellable Traveler weapon (Miss Queen's, no sell price) stays in the bag when a shadow D weapon is swapped in over it.
		final ColdLife.Context coupons = couponContext(0L);
		final ColdBot traveler = bot(20, "Near Woods", 30_000L, 10L, 2L, 5000);
		traveler.setGear("weapon:7820,chest:20,legs:21");
		traveler.getItems().takeIn(ColdLife.COUPON_D, 3L);
		final List<DecisionLog.Event> travelerLog = new ArrayList<>();
		ColdLife.advance(traveler, 0L, 0L, coupons, travelerLog);
		LivingTravelTest.runUntil(traveler, 0L, coupons, travelerLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("it swaps a coupon for the shadow weapon and wears it, the stronger one", traveler.getGear().contains("weapon:16") && (traveler.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 2L));
		check("the Traveler weapon it took off stays in its bag", traveler.getItems().held().getOrDefault(7820, 0L) == 1L);
		check("and the sale keeps it, though it is weaker and sells for nothing", ColdLife.keep(traveler, stored).getOrDefault(7820, 0L) == 1L);

		// A weapon above the grade of its level is no match for what it owns: it does not block a coupon swap, and it is kept for later.
		final ColdBot above = bot(20, "Near Woods", 30_000L, 10L, 2L, 5000);
		above.setGear("weapon:10,chest:20,legs:21");
		above.getItems().takeIn(17, 1L); // a C weapon, stronger than the shadow D one, at level 20
		above.getItems().takeIn(ColdLife.COUPON_D, 3L);
		final List<DecisionLog.Event> aboveLog = new ArrayList<>();
		ColdLife.advance(above, 0L, 0L, coupons, aboveLog);
		LivingTravelTest.runUntil(above, 0L, coupons, aboveLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("an above-grade weapon in its bag does not block the coupon swap", above.getGear().contains("weapon:16") && (above.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 2L));
		check("and the sale keeps it for when its grade comes", ColdLife.keep(above, stored).getOrDefault(17, 0L) == 1L);

		// A weaker weapon it found or took off is sold, a stronger one it wears is not.
		final ColdBot found = bot(20, "Near Woods", 30_000L, 10L, 2L, 5000);
		found.setGear("weapon:13,chest:20,legs:21");
		found.getItems().takeIn(10, 1L);
		found.getItems().takeIn(11, 1L);
		final Map<Integer, Long> kept = ColdLife.keep(found, stored);
		check("the weaker weapons in its bag are sold", !kept.containsKey(10) && !kept.containsKey(11));
		check("a stronger weapon it wears is of course not sold", ColdLife.keep(found, stored).getOrDefault(13, 0L) == 0L); // worn: not in the bag at all
		final ColdBot stronger = bot(20, "Near Woods", 30_000L, 10L, 2L, 5000);
		stronger.setGear("weapon:10,chest:20,legs:21");
		stronger.getItems().takeIn(13, 1L);
		check("a stronger weapon in its bag is kept to be worn, the one it wears is the weaker", ColdLife.keep(stronger, stored).getOrDefault(13, 0L) == 1L);

		// A PK bot may not wear Miss Queen's weapon: with adena and no other weapon it buys one, as a bot without a PK count would not.
		final ColdLife.Context shop = gearContext();
		final ColdBot clean = bot(15, "Near Woods", 30_000L, 10L, 2L, 5000);
		clean.setGear("chest:22,legs:23");
		clean.getItems().takeIn(7820, 1L);
		final List<DecisionLog.Event> cleanLog = new ArrayList<>();
		ColdLife.advance(clean, 0L, 0L, shop, cleanLog);
		LivingTravelTest.runUntil(clean, 0L, shop, cleanLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a bot with no PK count wears the Traveler weapon and buys no weapon", clean.getGear().contains("weapon:7820") && cleanLog.stream().noneMatch(e -> e.text().startsWith("Bought Long Sword")));
		final ColdBot pk = bot(15, "Near Woods", 30_000L, 10L, 2L, 5000);
		pk.setPkKills(3);
		pk.setGear("chest:22,legs:23");
		pk.getItems().takeIn(7820, 1L);
		final List<DecisionLog.Event> pkLog = new ArrayList<>();
		ColdLife.advance(pk, 0L, 0L, shop, pkLog);
		LivingTravelTest.runUntil(pk, 0L, shop, pkLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a PK bot with adena and no usable weapon buys one", pk.getGear().contains("weapon:11") && pkLog.stream().anyMatch(e -> e.text().startsWith("Bought Long Sword")));
		check("and keeps the Traveler weapon it may not wear", pk.getItems().held().getOrDefault(7820, 0L) == 1L);

		// The supply counts: a second-hand weapon (here another player's Sword of D) stronger than the one it wears is bought; from C grade on a
		// permanent C weapon from the supply is bought over a shadow C that is no stronger, with the adena above its shadow reserve not needed.
		final ColdBot supplyD = bot(20, "Near Woods", 100_000L, 10L, 2L, 5000);
		supplyD.setGear("weapon:11,chest:20,legs:21");
		final List<DecisionLog.Event> supplyLog = new ArrayList<>();
		ColdLife.advance(supplyD, 0L, 0L, shop, supplyLog);
		LivingTravelTest.runUntil(supplyD, 0L, shop, supplyLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a stronger weapon from another player is bought", supplyD.getGear().contains("weapon:13") && supplyLog.stream().anyMatch(e -> e.text().startsWith("Bought Sword of D") && e.text().contains("from another player")));
		final ColdLife.Context supplyC = gearContext(Set.of(), List.of(new LivingGear.Offer(PIECES.get(18), 40_000L, true), new LivingGear.Offer(PIECES.get(17), 30_000L, false)));
		final ColdBot permanent = bot(45, "Near Woods", 45_000L, 10L, 2L, 5000);
		permanent.setGear("weapon:13,chest:20,legs:21");
		final List<DecisionLog.Event> permanentLog = new ArrayList<>();
		ColdLife.advance(permanent, 0L, 0L, supplyC, permanentLog);
		LivingTravelTest.runUntil(permanent, 0L, supplyC, permanentLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a C bot buys the stronger permanent C weapon from the supply, its reserve not applying to it", permanent.getGear().contains("weapon:17") && permanentLog.stream().anyMatch(e -> e.text().startsWith("Bought Sword of C")));
		final ColdBot noSupply = bot(45, "Near Woods", 45_000L, 10L, 2L, 5000);
		noSupply.setGear("weapon:13,chest:20,legs:21");
		final ColdLife.Context shadowOnly = gearContext(Set.of(), List.of(new LivingGear.Offer(PIECES.get(18), 40_000L, true)));
		ColdLife.advance(noSupply, 0L, 0L, shadowOnly, new ArrayList<>());
		LivingTravelTest.runUntil(noSupply, 0L, shadowOnly, new ArrayList<>(), b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a shadow C weapon that is no stronger than the one it wears is not rebought", noSupply.getGear().contains("weapon:13"));

		// From C grade on it holds back the price of the cheapest shadow weapon of its grade: armor and jewelry spend only what is above it,
		// the supplies for the next hunt are not limited by it.
		final List<LivingGear.Offer> shadowC = List.of(new LivingGear.Offer(PIECES.get(18), 40_000L, true));
		final ColdLife.Context withShadow = gearContext(Set.of(), shadowC);
		final ColdBot held = bot(45, "Near Woods", 45_000L, 0L, 2L, 5000);
		held.setGear("weapon:13,chest:20,legs:21");
		final List<DecisionLog.Event> heldLog = new ArrayList<>();
		ColdLife.advance(held, 0L, 0L, withShadow, heldLog);
		LivingTravelTest.runUntil(held, 0L, withShadow, heldLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		final ColdBot free = bot(45, "Near Woods", 45_000L, 0L, 2L, 5000);
		free.setGear("weapon:13,chest:20,legs:21");
		final ColdLife.Context noShadow = gearContext();
		final List<DecisionLog.Event> freeLog = new ArrayList<>();
		ColdLife.advance(free, 0L, 0L, noShadow, freeLog);
		LivingTravelTest.runUntil(free, 0L, noShadow, freeLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("with no shadow weapon to hold back for, it buys the Full Plate", free.getGear().contains("chest:24"));
		check("the C grade bot keeps the shadow weapon's price: the Full Plate waits", !held.getGear().contains("chest:24") && (held.getAdena() >= 40_000L));
		check("the potions are bought all the same", held.getPotions() > 0L);
		final ColdBot low = bot(35, "Near Woods", 45_000L, 0L, 2L, 5000);
		low.setGear("weapon:13,chest:20,legs:21");
		final List<DecisionLog.Event> lowLog = new ArrayList<>();
		ColdLife.advance(low, 0L, 0L, withShadow, lowLog);
		LivingTravelTest.runUntil(low, 0L, withShadow, lowLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a D grade bot holds nothing back", low.getGear().contains("chest:24"));
	}

	/** Gear rules, Fix 4: outgrown pieces go to the town trader, and the next bot buys them there second-hand. */
	static void testSecondHandGear() throws Exception
	{
		// Second-hand gear comes with the gear rules (GearRules); off, no bot buys from the trader's stock.
		final Map<String, Map<Integer, Long>> offStock = new HashMap<>();
		offStock.put("Alpha", new HashMap<>(Map.of(11, 1L)));
		final ColdLife.Context offContext = traderContext(100, offStock, 20L);
		final ColdBot offBot = bot(15, "Near Woods", 30_000L, 10L, 2L, 5000);
		offBot.setId(-1L); // an autopilot row: a living bot always has the second-hand market, only an autopilot row follows the GearRules switch
		offBot.setGear("weapon:10,chest:20,legs:21");
		final List<DecisionLog.Event> offLog = new ArrayList<>();
		ColdLife.advance(offBot, 0L, 0L, offContext, offLog);
		LivingTravelTest.runUntil(offBot, 0L, offContext, offLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("with the gear rules off no autopilot row buys second-hand", offLog.stream().noneMatch(e -> e.text().contains("second-hand")));
		ColdLife.setGearRules(GearRules.Params.defaults());
		try
		{
			testSecondHandGearOn();
		}
		finally
		{
			ColdLife.setGearRules(null);
		}
	}

	static void testSecondHandGearOn() throws Exception
	{
		final Map<String, Map<Integer, Long>> stock = new HashMap<>();
		stock.put("Alpha", new HashMap<>(Map.of(11, 1L)));
		final ColdLife.Context context = traderContext(100, stock, 20L);
		final ColdBot bot = bot(15, "Near Woods", 30_000L, 10L, 2L, 5000);
		bot.setGear("weapon:10,chest:20,legs:21");
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.advance(bot, 0L, 0L, context, log);
		LivingTravelTest.runUntil(bot, 0L, context, log, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
				check("a second-hand weapon in the town's stock, cheaper than the shop's equal one, is bought", bot.getGear().startsWith("weapon:11") && log.stream().anyMatch(e -> e.text().equals("Bought Long Sword (weapon, no grade, P.Atk 30, +10) second-hand in Alpha for 4,000 adena")) && (stock.get("Alpha").get(11) == 0L));
		// One second-hand ring in stock and two empty ring slots: the second pick finds it gone, is refunded and buys nothing.
		final Map<String, Map<Integer, Long>> oneRing = new HashMap<>();
		oneRing.put("Alpha", new HashMap<>(Map.of(41, 1L))); // the better ring: a living bot picks the best M.Def it can afford, so the stocked ring must be the one both slots want
		final ColdLife.Context ringContext = traderContext(100, oneRing, 20L);
		final ColdBot ringer = bot(15, "Near Woods", 30_000L, 10L, 2L, 5000);
		ringer.setGear("weapon:11,chest:24");
		final long ringerBefore = ringer.getAdena();
		final List<DecisionLog.Event> ringLog = new ArrayList<>();
		ColdLife.advance(ringer, 0L, 0L, ringContext, ringLog);
		LivingTravelTest.runUntil(ringer, 0L, ringContext, ringLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		final long ringsWorn = java.util.Arrays.stream(ringer.getGear().split(",")).filter(pair -> pair.endsWith(":41")).count();
		final long usedBuys = ringLog.stream().filter(e -> e.text().contains("second-hand")).count();
		check("a second-hand piece already taken this visit is not bought from nothing", (oneRing.get("Alpha").get(41) == 0L) && (usedBuys == 1L) && (ringsWorn >= 1L) && (ringer.getAdena() <= ringerBefore)); // shortcut: the refund's amount is not pinned (a shop ring and supplies move the purse too); pin it with a ledger check if this path changes
		check("the pieces it outgrew go to the trader, the vendor-only one to the vendor", (stock.get("Alpha").getOrDefault(20, 0L) == 1L) && (stock.get("Alpha").getOrDefault(21, 0L) == 1L) && !stock.get("Alpha").containsKey(10));
	}

	static void testBotItems() throws Exception
	{
		final ColdLife.Context context = storageContext(10, null);
		final ZoneCatalog.Town alpha = context.catalog().town("Alpha");

		// Drops become real items: it wears the better sword and keeps the rest, with the sword it took off, in its bag.
		final ColdBot bot = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		bot.setGear("weapon:10,chest:22");
		final List<DecisionLog.Event> log = new ArrayList<>();
		final long loot = ColdLife.findDrops(bot, List.of(11, 12, 50, 13, 999), context, log);
		check("drops are items, not a loot value", (loot == 0L) && (bot.getLoot() == 0L) && "weapon:11,chest:22".equals(bot.getGear()));
		check("the bag holds what it did not wear and what it took off", bot.getItems().carried().equals(Map.of(10, 1L, 12, 1L, 13, 1L, 50, 1L)));
		check("it says what it picked up", log.stream().anyMatch(e -> e.text().equals("Picked up Bow, Helmet, Sword of D while hunting")));
		check("a D sword it can wear at 20 is kept for later", ColdLife.keep(bot, context).equals(Map.of(13, 1L)));
		final ColdBot strider = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		strider.getItems().takeIn(4423, 1L);
		check("a Dragon Bugle is kept, not sold at the next town visit", ColdLife.keep(strider, context).getOrDefault(4423, 0L) == 1L);
		final ColdBot broochHolder = bot(60, "Near Woods", 0L, 10L, 2L, 5000);
		broochHolder.getItems().takeIn(7262, 1L);
		final boolean broochSold = !ColdLife.keep(broochHolder, context).containsKey(7262); // no quest data: Q119 is not walked
		final ColdQuest.Data sideData = ColdQuest.load(java.nio.file.Path.of("tools/combat_sim"), null);
		ColdQuest.loadPlans(sideData, java.nio.file.Path.of("dist/game/modules/living-population/data/fight/side_quests.tsv"), id -> true);
		final ColdLife.Context withQuests = new ColdLife.Context(context.catalog(), context.supply(), context.travel(), context.priceBook(), context.occupancy(), context.random(), context.risk(), context.expToNext(), context.classQuestMs(), context.skills(), context.gear(), context.combat(), context.workshop(), context.storage(), sideData, context.maxLevel());
		final boolean broochKept = ColdLife.keep(broochHolder, withQuests).getOrDefault(7262, 0L) == 1L;
		final ColdBot pilotBrooch = bot(60, "Near Woods", 0L, 10L, 2L, 5000);
		pilotBrooch.setId(-broochHolder.getId() - 1L); // a real player's character on autopilot: negative row id
		pilotBrooch.getItems().takeIn(7262, 1L);
		check("a real player's character on autopilot keeps the Antique Brooch as on main", broochKept && (ColdLife.keep(pilotBrooch, withQuests).getOrDefault(7262, 0L) == 1L));
		sideData.disable(Set.of(119));
		final boolean broochOff = !ColdLife.keep(broochHolder, withQuests).containsKey(7262);
		ColdQuest.loadPlans(sideData, java.nio.file.Path.of("dist/game/modules/living-population/data/fight/side_quests.tsv"), id -> true);
		broochHolder.addQuestDone(119);
		check("Q620's Antique Brooch is kept only while Q119 is walked and not done", broochSold && broochKept && broochOff && !ColdLife.keep(broochHolder, withQuests).containsKey(7262));
		// Q634 fragments: kept (never sold) in a rift band, sold below it; wanted below two runs of the area's cost, by the minded only
		final ColdBot fragments = bot(50, "Near Woods", 0L, 10L, 2L, 5000);
		fragments.getItems().takeIn(7079, 30L);
		final ColdBot lowFragments = bot(20, "Near Woods", 0L, 10L, 2L, 5000);
		lowFragments.getItems().takeIn(7079, 30L);
		check("fragments are kept in a rift band and not below it", (ColdLife.keep(fragments, context).get(7079) == 30L) && !ColdLife.keep(lowFragments, context).containsKey(7079));
		final org.l2jmobius.gameserver.livingpop.DimensionalRifts.Rules fragRules = new org.l2jmobius.gameserver.livingpop.DimensionalRifts.Rules(2, 4, List.of(18, 21, 24, 27, 30, 33), 10_000L, 480, 600, 1.5);
		check("a bot wants fragments in a band below two runs of its area's cost (level 50: area 3, 24 each)", org.l2jmobius.gameserver.livingpop.DimensionalRifts.wantsFragments(fragRules, 50, 47) && !org.l2jmobius.gameserver.livingpop.DimensionalRifts.wantsFragments(fragRules, 50, 48) && !org.l2jmobius.gameserver.livingpop.DimensionalRifts.wantsFragments(fragRules, 20, 0) && !org.l2jmobius.gameserver.livingpop.DimensionalRifts.wantsFragments(fragRules, 90, 0));
		ColdLife.setRiftRules(new org.l2jmobius.gameserver.livingpop.DimensionalRifts.Rules(2, 4, List.of(18, 21, 24, 27, 30, 33), 10_000L, 480, 600, 1.5));
		final ColdBot rested = bot(50, "Near Woods", 0L, 10L, 2L, 5000);
		long mindedId = 1;
		rested.setId(mindedId);
		while (!ColdLife.riftMinded(rested))
		{
			rested.setId(++mindedId);
		}
		final boolean wantsNow = ColdLife.wantsFragments(rested, 0L);
		rested.setFragmentRestUntil(ColdLife.FRAGMENT_REST_MS);
		final ColdBot restLoaded = bot(50, "Near Woods", 0L, 10L, 2L, 5000);
		restLoaded.setId(mindedId);
		restLoaded.setStatsJson(rested.getStatsJson());
		check("a rift-minded bot in a band wants fragments, and not during the 6 h rest after it gave up Q634 (kept in the saved counters)", wantsNow && !ColdLife.wantsFragments(rested, ColdLife.FRAGMENT_REST_MS - 1L) && ColdLife.wantsFragments(rested, ColdLife.FRAGMENT_REST_MS) && (restLoaded.getFragmentRestUntil() == ColdLife.FRAGMENT_REST_MS));
		int minded = 0;
		int mindedClan = 0;
		final ColdBot pick = new ColdBot();
		for (long id = 1; id <= 4000; id++)
		{
			pick.setId(id);
			pick.setClanId(0L);
			minded += ColdLife.riftMinded(pick) ? 1 : 0;
			pick.setClanId(7L);
			mindedClan += ColdLife.riftMinded(pick) ? 1 : 0;
		}
		check("about 10% of clanless bots and 30% of clan members go for fragments", (minded > 320) && (minded < 480) && (mindedClan > 1100) && (mindedClan < 1300));
		ColdLife.setRiftRules(null);
		check("with no rift rules no bot wants fragments", !ColdLife.wantsFragments(fragments, 0L));
		check("what it does not keep counts toward its purse", bot.getItemsWorth() == (100L + 2000L + 750L));
		// Clan reputation quests pay the script's reputation; Q234's weapon is one of the script's list the bot owns.
		final Random rep = new Random(5);
		final int themis = ColdLife.questReputation(508, rep);
		check("Q508 gives 65 to 100 clan reputation, Q510 500 (10 claws at 50), Q119 none", (themis >= 65) && (themis <= 100) && (ColdLife.questReputation(510, rep) == 500) && (ColdLife.questReputation(119, rep) == 0));
		final ColdBot fated = bot(75, "Near Woods", 0L, 10L, 2L, 5000);
		check("no weapon of Q234's list held", ColdLife.heldFateWeapon(fated) == 0);
		fated.getItems().takeIn(97, 1L);
		check("a Lance in its bag is one of Q234's weapons", ColdLife.heldFateWeapon(fated) == 97);

		ColdLife.pickUp(bot, Map.of(IRON_ORE, 20L), context, log);
		check("materials join the bag as a stack", (bot.getItems().carried().get(IRON_ORE) == 20L) && (bot.getItemsWorth() == 3050L));

		// In town: everything it does not keep is sold to the vendor, the D sword goes into its warehouse.
		final List<DecisionLog.Event> town = new ArrayList<>();
		final long paid = ColdLife.sellItems(bot, alpha, context, town);
		check("the vendor pays half the reference price for what it does not keep", (paid == 3050L) && (bot.getAdena() == 3050L) && (bot.getItemsWorth() == 0L));
		check("what it keeps is in the warehouse, the bag is empty", bot.getItems().warehouse().equals(Map.of(13, 1L)) && bot.getItems().carried().isEmpty());
		check("the sale and the storing are logged", town.stream().anyMatch(e -> e.text().equals("Sold Short Sword, Bow, Helmet, 20 Iron Ore to the vendor in Alpha for 3,050 adena")) && town.stream().anyMatch(e -> e.text().equals("Put Sword of D in its warehouse to keep")));
		final ColdBot reloaded = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		final String[] saved = bot.getItems().encode();
		reloaded.setItems(BotItems.decode(saved[0], saved[1]));
		check("its warehouse survives a restart", reloaded.getItems().warehouse().equals(Map.of(13, 1L)));

		// Five levels on it can wear the saved sword: it puts it on in town and sells the one it took off.
		bot.setLevel(20);
		final List<DecisionLog.Event> later = new ArrayList<>();
		ColdLife.sellItems(bot, alpha, context, later);
		check("a saved piece is put on once it can wear it", "weapon:13,chest:22".equals(bot.getGear()) && later.stream().anyMatch(e -> e.text().startsWith("Put on Sword of D") && e.text().endsWith("it had saved")));
		check("and the piece it took off is sold", bot.getItems().isEmpty() && (bot.getAdena() == (3050L + 2500L)));

		// The old loot value is paid out on the next visit, with the items.
		final ColdBot old = bot(15, "Near Woods", 100L, 10L, 2L, 5000);
		old.setGear("weapon:10,chest:22");
		old.setLoot(400L);
		old.getItems().takeIn(12, 1L);
		final List<DecisionLog.Event> paidOut = new ArrayList<>();
		check("an old loot value is paid with the items", (ColdLife.sellItems(old, alpha, context, paidOut) == 2400L) && (old.getLoot() == 0L) && (old.getAdena() == 2500L) && old.getItems().isEmpty());

		// A full bag: two slots holding a bow (2,000) and a helmet (750). Ore worth 50 is left where it lies; a D sword it
		// will wear is kept and the helmet makes room for it.
		final ColdLife.Context small = storageContext(2, null);
		final ColdBot full = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		full.setGear("weapon:11,chest:22");
		full.getItems().takeIn(12, 1L);
		full.getItems().takeIn(50, 1L);
		final List<DecisionLog.Event> bag = new ArrayList<>();
		ColdLife.pickUp(full, Map.of(IRON_ORE, 5L), small, bag);
		check("a full bag leaves cheaper loot where it lies", !full.getItems().carried().containsKey(IRON_ORE) && bag.stream().anyMatch(e -> e.text().equals("Its bag is full: left 5 Iron Ore where it lay, worth less than what it carries")));
		ColdLife.pickUp(full, Map.of(13, 1L), small, bag);
		check("something worth more pushes out the cheapest item", full.getItems().carried().equals(Map.of(12, 1L, 13, 1L)) && bag.stream().anyMatch(e -> e.text().equals("Its bag is full: left Helmet behind for better loot")));

		// Only protected items in the bag: it stops picking up loot.
		final ColdBot kept = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		kept.setGear("weapon:11,chest:22");
		kept.getItems().takeIn(13, 1L);
		final List<DecisionLog.Event> stop = new ArrayList<>();
		ColdLife.pickUp(kept, Map.of(12, 1L), storageContext(1, null), stop);
		check("with only protected items it stops picking up loot", kept.getItems().carried().equals(Map.of(13, 1L)) && stop.stream().anyMatch(e -> e.text().startsWith("Its bag is full of things it keeps")));

		// The materials of the piece it asked the Merchant for are kept, and released once the wish is gone.
		final GearOrders.Order[] order =
		{
			new GearOrders.Order(1L, 15, 13, 50_000L, GearOrders.State.WISH, 0L, 0L, null, 0L, 0L)
		};
		final GearCrafting.Recipe recipe = new GearCrafting.Recipe(RECIPE, 13, 1, Map.of(IRON_ORE, 30), 1, 20);
		final ColdLife.Context crafting = storageContext(10, orderWorkshop(order, recipe));
		final ColdBot hunter = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		hunter.setGear("weapon:11,chest:22");
		hunter.getItems().takeIn(IRON_ORE, 50L);
		hunter.getItems().takeIn(RECIPE, 1L);
		check("the order's materials and recipe are protected", ColdLife.keep(hunter, crafting).equals(Map.of(IRON_ORE, 30L, RECIPE, 1L)));
		ColdLife.sellItems(hunter, alpha, crafting, new ArrayList<>());
		check("the spare ore is sold and the rest stored", hunter.getItems().warehouse().equals(Map.of(IRON_ORE, 30L, RECIPE, 1L)) && (hunter.getAdena() == 200L));
		order[0] = null;
		ColdLife.sellItems(hunter, alpha, crafting, new ArrayList<>());
		check("without the wish they are sold on the next visit", hunter.getItems().isEmpty() && (hunter.getAdena() == 500L));

		// Cheap ore its order needs still makes room in a full bag, where the same ore without the order is left behind.
		order[0] = new GearOrders.Order(1L, 15, 13, 50_000L, GearOrders.State.WISH, 0L, 0L, null, 0L, 0L);
		final ColdBot packed = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		packed.setGear("weapon:11,chest:22");
		packed.getItems().takeIn(12, 1L);
		packed.getItems().takeIn(50, 1L);
		final List<DecisionLog.Event> room = new ArrayList<>();
		ColdLife.pickUp(packed, Map.of(IRON_ORE, 5L), storageContext(2, orderWorkshop(order, recipe)), room);
		check("materials its order needs make room", packed.getItems().carried().equals(Map.of(12, 1L, IRON_ORE, 5L)) && room.stream().anyMatch(e -> e.text().equals("Its bag is full: left Helmet behind for better loot")));

		// A bag at 80 percent of its slots sends it to town to empty it, before loot has to be left lying.
		final ColdBot loaded = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		loaded.setGear("weapon:11,chest:22");
		for (int itemId : new int[]
		{
			10,
			12,
			50,
			14,
			15,
			20,
			21,
			23
		})
		{
			loaded.getItems().takeIn(itemId, 1L);
		}
		final List<DecisionLog.Event> trip = new ArrayList<>();
		ColdLife.advance(loaded, 0L, 0L, context, trip);
		check("a nearly full bag sends it to town", ColdLife.ESCAPING.equals(loaded.getActivity()) && trip.stream().anyMatch(e -> e.text().contains("Bag nearly full (8 of 10 slots)")));

		// Its adena is never part of the bag: a full bag, leaving loot and selling never take any.
		final ColdBot purse = bot(15, "Near Woods", 12_345L, 10L, 2L, 5000);
		purse.setGear("weapon:11,chest:22");
		purse.getItems().takeIn(12, 1L);
		purse.getItems().takeIn(50, 1L);
		ColdLife.pickUp(purse, Map.of(IRON_ORE, 5L, 10, 1L), storageContext(2, null), new ArrayList<>());
		check("a full bag never touches its adena", purse.getAdena() == 12_345L);
		ColdLife.sellItems(purse, alpha, context, new ArrayList<>());
		check("selling only adds to its adena", purse.getAdena() == (12_345L + 2000L + 750L));

		// Without item storage the old loot value stays as it was.
		final ColdBot plain = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		plain.setGear("weapon:10,chest:22");
		check("no storage keeps the loot value", (ColdLife.findDrops(plain, List.of(12), gearContext(), new ArrayList<>()) == 2000L) && plain.getItems().isEmpty());
	}

	static void testGearShopSafety() throws Exception
	{
		// Plenty of adena and an empty head slot: the Helmet on sale is gear the filter keeps off players, so it is never
		// planned for and never bought, even though everything else it could afford is.
		final ColdLife.Context context = gearContext();
		final ColdBot bot = bot(15, "Near Woods", 60_000L, 10L, 2L, 5000);
		bot.setGear("weapon:10,chest:20,legs:21");
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.advance(bot, 0L, 0L, context, log);
		LivingTravelTest.runUntil(bot, 0L, context, log, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("the rich bot went shopping", bot.getGear().contains("weapon:11"));
		check("gear the filter rejects is never bought from a shop", !bot.getGear().contains("head:") && log.stream().noneMatch(e -> e.text().contains("Helmet") && !e.text().startsWith("Sold")));

		final ColdBot helmetOnly = bot(15, "Near Woods", 60_000L, 10L, 2L, 5000);
		helmetOnly.setGear("weapon:11,chest:24,shield:30,ring1:41,ring2:41");
		final List<DecisionLog.Event> wait = new ArrayList<>();
		ColdLife.advance(helmetOnly, 0L, 0L, context, wait);
		check("nor does it plan a trip for it", ColdLife.HUNTING.equals(helmetOnly.getActivity()) && wait.stream().noneMatch(e -> e.text().contains("Helmet")));
	}

	/** FPC-357: a weapon bought before the filter knew it was an NPC weapon is sold on the next visit and replaced. */
	static void testNotPlayerWeaponSold() throws Exception
	{
		final ColdLife.Context context = gearContext(Set.of(15));
		final ColdBot bot = bot(15, "Near Woods", 30_000L, 10L, 2L, 5000);
		bot.setGear("weapon:15,chest:20,legs:21");
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.advance(bot, 0L, 0L, context, log);
		LivingTravelTest.runUntil(bot, 0L, context, log, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("the NPC weapon is sold", !bot.getGear().contains("weapon:15") && log.stream().anyMatch(e -> e.text().startsWith("Sold its old Two-Hander")));
		check("and a player weapon bought in its place", bot.getGear().contains("weapon:11"));

		final ColdLife.Context plain = gearContext();
		final ColdBot keeps = bot(15, "Near Woods", 30_000L, 10L, 2L, 5000);
		keeps.setGear("weapon:15,chest:20,legs:21");
		final List<DecisionLog.Event> keepLog = new ArrayList<>();
		ColdLife.advance(keeps, 0L, 0L, plain, keepLog);
		LivingTravelTest.runUntil(keeps, 0L, plain, keepLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a player weapon is kept", keeps.getGear().contains("weapon:15"));
	}

	/** A bot whose gear is held for a test (the test-gear module) changes none of it: no dropped chest, no town visit. */
	static void testGifts()
	{
		// Gear a real player gives a bot (FPC-520): what its class uses goes on, set rules left out; the rest stays in its bag with a reason.
		final Map<Integer, LivingGear.Piece> g = new HashMap<>();
		g.put(1, new LivingGear.Piece(1, "Brigandine", LivingGear.Kind.CHEST, 1, "HEAVY", false, false, false, 0, 0, 100, 0, 5000L));
		g.put(2, new LivingGear.Piece(2, "Brigandine Boots", LivingGear.Kind.FEET, 1, "HEAVY", false, false, false, 0, 0, 20, 0, 1000L));
		g.put(3, new LivingGear.Piece(3, "Manticore Skin Boots", LivingGear.Kind.FEET, 1, "LIGHT", false, false, false, 0, 0, 19, 0, 1000L));
		g.put(4, new LivingGear.Piece(4, "Mithril Gloves", LivingGear.Kind.GLOVES, 1, "MAGIC", false, false, false, 0, 0, 12, 0, 1000L));
		g.put(5, new LivingGear.Piece(5, "Winged Spear", LivingGear.Kind.WEAPON, 1, "POLE", false, true, false, 120, 60, 0, 0, 5000L));
		g.put(6, new LivingGear.Piece(6, "Sword", LivingGear.Kind.WEAPON, 1, "SWORD", false, false, false, 100, 50, 0, 0, 5000L));
		g.put(7, new LivingGear.Piece(7, "Old Sword", LivingGear.Kind.WEAPON, 0, "SWORD", false, false, false, 20, 10, 0, 0, 50L));
		g.put(8, new LivingGear.Piece(8, "Two-hander", LivingGear.Kind.WEAPON, 1, "SWORD", false, true, false, 130, 60, 0, 0, 5000L));
		g.put(9, new LivingGear.Piece(9, "Shield", LivingGear.Kind.SHIELD, 1, "SHIELD", false, false, false, 0, 0, 80, 0, 1000L));
		g.put(10, new LivingGear.Piece(10, "Tunic", LivingGear.Kind.CHEST, 1, "MAGIC", false, false, false, 0, 0, 60, 0, 1000L));
		g.put(11, new LivingGear.Piece(11, "C Sword", LivingGear.Kind.WEAPON, 2, "SWORD", false, false, false, 150, 70, 0, 0, 9000L));
		g.put(12, new LivingGear.Piece(12, "Plain Boots", LivingGear.Kind.FEET, 0, "NONE", false, false, false, 0, 0, 5, 0, 100L));
		final LivingGear.Items items = new LivingGear.Items()
		{
			@Override
			public LivingGear.Piece piece(int itemId)
			{
				return g.get(itemId);
			}

			@Override
			public boolean inSet(int chestId, int pieceId)
			{
				return (chestId == 1) && (pieceId == 2);
			}
		};
		final Map<LivingGear.Slot, Integer> gear = new HashMap<>();
		gear.put(LivingGear.Slot.WEAPON, 6);
		gear.put(LivingGear.Slot.CHEST, 1);
		gear.put(LivingGear.Slot.FEET, 2);
		check("boots of a light set replace its heavy set boots (set rules left out)", LivingGear.giftTarget(gear, g.get(3), WARRIOR, 25, items).slot() == LivingGear.Slot.FEET);
		check("as do gloves of a robe set", LivingGear.giftTarget(gear, g.get(4), WARRIOR, 25, items).slot() == LivingGear.Slot.GLOVES);
		final LivingGear.GiftFit spear = LivingGear.giftTarget(gear, g.get(5), WARRIOR, 25, items);
		check("a polearm stays in the bag of a sword fighter, and it says why", (spear.slot() == null) && spear.why().contains("polearms"));
		final LivingGear.GiftFit tunic = LivingGear.giftTarget(gear, g.get(10), WARRIOR, 25, items);
		check("a robe stays in the bag of a heavy armor wearer", (tunic.slot() == null) && tunic.why().contains("robes"));
		final LivingGear.GiftFit old = LivingGear.giftTarget(gear, g.get(7), WARRIOR, 25, items);
		check("a weapon far weaker than its own stays in the bag", (old.slot() == null) && old.why().contains("weaker"));
		final LivingGear.GiftFit high = LivingGear.giftTarget(gear, g.get(11), WARRIOR, 25, items);
		check("a grade above its level stays in the bag", (high.slot() == null) && high.why().contains("C grade"));
		check("a slightly weaker piece still goes on", LivingGear.giftTarget(gear, g.get(12), WARRIOR, 25, Map.<Integer, LivingGear.Piece> of(12, g.get(12), 2, new LivingGear.Piece(2, "Boots", LivingGear.Kind.FEET, 0, "NONE", false, false, false, 0, 0, 6, 0, 100L))::get).slot() == LivingGear.Slot.FEET);
		final Map<LivingGear.Slot, Integer> twoHanded = new HashMap<>(gear);
		twoHanded.put(LivingGear.Slot.WEAPON, 8);
		final LivingGear.GiftFit shield = LivingGear.giftTarget(twoHanded, g.get(9), WARRIOR, 25, items);
		check("a shield waits while it holds a two-handed weapon", (shield.slot() == null) && shield.why().contains("both hands"));
		check("a shield goes on next to a one-handed weapon", LivingGear.giftTarget(gear, g.get(9), WARRIOR, 25, items).slot() == LivingGear.Slot.SHIELD);

		// A worn gift is kept on: only a piece of a higher grade replaces it, and shopping leaves the slot alone until that grade opens.
		final Map<LivingGear.Slot, Integer> wearing = new HashMap<>(gear);
		wearing.put(LivingGear.Slot.FEET, 3);
		final Map<LivingGear.Slot, Integer> gifts = LivingGear.wornGifts(List.of(3), wearing, items);
		check("the worn gift is found with its grade", Integer.valueOf(1).equals(gifts.get(LivingGear.Slot.FEET)) && (gifts.size() == 1));
		check("its own set boots do not replace the gift", LivingGear.giftBlocks(g.get(2), gifts));
		check("a weapon is not held up by it", !LivingGear.giftBlocks(g.get(6), gifts));
		check("shopping leaves the slot alone at D grade", LivingGear.giftLocked(List.of(3), wearing, 25, items).contains(LivingGear.Slot.FEET));
		check("and shops for it again once C grade opens", LivingGear.giftLocked(List.of(3), wearing, 45, items).isEmpty());

		// The gifts are saved with the row, so they are never sold after a restart either.
		final ColdBot bot = new ColdBot();
		bot.addGift(3);
		bot.addGift(4);
		bot.addGift(3);
		check("a gift is remembered once, newest last", List.of(4, 3).equals(bot.getGifts()) && bot.isGift(4) && !bot.isGift(5));
		final ColdBot reloaded = new ColdBot();
		reloaded.setStatsJson(bot.getStatsJson());
		check("the gifts survive a save and load", List.of(4, 3).equals(reloaded.getGifts()));
		for (int i = 100; i < (100 + ColdBot.MAX_GIFTS + 2); i++)
		{
			bot.addGift(i);
		}
		check("past the cap the oldest gift is forgotten", (bot.getGifts().size() == ColdBot.MAX_GIFTS) && !bot.isGift(4));
	}

	static void testGiveBagGifts() throws Exception
	{
		// The l2admin Give item tool's Bag slot, simulated bots too: what it puts in a bag is a plain bag item, sold or used as a found copy is.
		final ColdLife.Context context = storageContext(20, null);
		final ColdBot given = bot(15, "Near Woods", 4800L, 10L, 1L, 2000);
		final ColdBot found = bot(15, "Near Woods", 4800L, 10L, 1L, 2000);
		check("the Bag slot puts a simulated bot's material in its bag (BotItems)", (GiveItems.bagCold(given, IRON_ORE, 30L, true, false, context, new ArrayList<>(), 0) == 30L) && (given.getItems().held(IRON_ORE) == 30L));
		found.getItems().takeIn(IRON_ORE, 30L);
		check("a given material is kept no more than a found one", ColdLife.keep(given, context).getOrDefault(IRON_ORE, 0L).equals(ColdLife.keep(found, context).getOrDefault(IRON_ORE, 0L)));
		final BotItems.Visit sold = given.getItems().visit(ColdLife.keep(given, context), 10, context.storage().catalog());
		check("a town visit sells the given ore as it would a found one", (sold.sold().getOrDefault(IRON_ORE, 0L) == 30L) && (given.getItems().held(IRON_ORE) == 0L));
		check("a stack stops at one stack, as its live character holds it", (GiveItems.bagCold(given, IRON_ORE, Integer.MAX_VALUE, true, false, context, new ArrayList<>(), 0) == Integer.MAX_VALUE) && (GiveItems.bagCold(given, IRON_ORE, 5L, true, false, context, new ArrayList<>(), 0) == 0L));
	}

	static void testShedAboveGrade() throws Exception
	{
		// FPC-727: a death took a level and its Expertise (19 after a Sword of D at 20): the D sword comes off into its bag, the Long Sword it kept goes on.
		final ColdLife.Context context = storageContext(20, null);
		final ColdBot bot = bot(19, "Near Woods", 0L, 10L, 2L, 5000);
		bot.setGear("weapon:13,chest:22");
		bot.getItems().takeIn(11, 1L);
		final List<DecisionLog.Event> events = new ArrayList<>();
		check("gear above its grade comes off", ColdLife.shedAboveGrade(bot, context, events));
		check("the Long Sword it kept goes on, the Sword of D waits in its bag (now " + bot.getGear() + ")", Integer.valueOf(11).equals(LivingGear.decode(bot.getGear()).get(LivingGear.Slot.WEAPON)) && (bot.getItems().held(13) == 1L) && (bot.getItems().held(11) == 0L));
		check("the no grade chest stays on", Integer.valueOf(22).equals(LivingGear.decode(bot.getGear()).get(LivingGear.Slot.CHEST)));
		check("it says why", events.stream().anyMatch(e -> e.text().equals("Took off Sword of D: above its grade at level 19 (keeps it for later)")));
		check("nothing more to take off the next time", !ColdLife.shedAboveGrade(bot, context, new ArrayList<>()));
		final ColdBot fit = bot(20, "Near Woods", 0L, 10L, 2L, 5000);
		fit.setGear("weapon:13");
		check("at level 20 the Sword of D stays on", !ColdLife.shedAboveGrade(fit, context, new ArrayList<>()) && "weapon:13".equals(fit.getGear()));
	}

	static void testGiveBagGearCheck() throws Exception
	{
		// Owner's call (Nov 17): gear given through a simulated bot's Bag slot is weighed at once by its own town-visit gear check
		// (ColdLife.wearSaved), as a live bot weighs a Bag gift at once: a better sword goes on now, not at the next town visit.
		final ColdLife.Context context = storageContext(20, null);
		final ColdBot bot = bot(20, "Near Woods", 0L, 10L, 2L, 5000);
		bot.setGear("weapon:11,chest:22");
		final String before = bot.getGear();
		final List<DecisionLog.Event> events = new ArrayList<>();
		GiveItems.bagCold(bot, 13, 1L, false, true, context, events, 0);
		check("the given D sword is worn at once (was " + before + ", now " + bot.getGear() + ")", Integer.valueOf(13).equals(LivingGear.decode(bot.getGear()).get(LivingGear.Slot.WEAPON)) && (bot.getItems().held(13) == 0L));
		check("the sword it wore goes to its bag, and the change is logged", (bot.getItems().held(11) == 1L) && events.stream().anyMatch(e -> e.text().startsWith("Put on Sword of D")));
		final ColdBot plain = bot(20, "Near Woods", 0L, 10L, 2L, 5000);
		plain.setGear(before);
		GiveItems.bagCold(plain, IRON_ORE, 5L, true, false, context, new ArrayList<>(), 0);
		check("a material changes nothing it wears", before.equals(plain.getGear()));
	}

	static void testHeldGearKept() throws Exception
	{
		// A dropped D light chest the armor table ranks above its heavy one for its role (the cross-type path of the drops).
		final Map<Integer, LivingGear.Piece> d = new HashMap<>(PIECES);
		d.put(60, new LivingGear.Piece(60, "Heavy D Chest", LivingGear.Kind.CHEST, 1, "HEAVY", false, false, false, 0, 0, 40, 0, 5000L));
		d.put(61, new LivingGear.Piece(61, "Light D Chest", LivingGear.Kind.CHEST, 1, "LIGHT", false, false, false, 0, 0, 35, 0, 5000L));
		final GearRules.Armor table = GearRules.table(List.of("HEAVY D 61 100 100", "HEAVY D 60 80 80", "TANK D 61 100 100", "TANK D 60 80 80"), chest -> Set.of());
		final ColdLife.Context base = gearContext();
		final ColdLife.GearShop shop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return d::get;
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return WARRIOR;
			}

			@Override
			public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
			{
				return List.of();
			}

			@Override
			public boolean wearable(int itemId)
			{
				return true;
			}

			@Override
			public int tierStep()
			{
				return 10;
			}

			@Override
			public GearRules.Armor armor()
			{
				return table;
			}
		};
		final ColdLife.Context drops = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), null, level -> 0L, null, null, shop);
		ColdLife.setGearRules(GearRules.Params.defaults());
		try
		{
			final ColdBot free = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
			free.setGear("weapon:13,chest:60");
			ColdLife.findDrops(free, List.of(61), drops, new ArrayList<>());
			check("a free bot puts on the dropped chest of the other armor type its role ranks higher", free.getGear().contains("chest:61"));
			final ColdBot held = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
			held.setGear("weapon:13,chest:60");
			ColdLife.holdGear(held.getId(), true);
			ColdLife.findDrops(held, List.of(61), drops, new ArrayList<>());
			check("a held bot does not put it on", "weapon:13,chest:60".equals(held.getGear()));
		}
		finally
		{
			ColdLife.holdGear(1L, false);
			ColdLife.setGearRules(null);
		}

		// In town for potions: a free bot sells a weapon now known not to be player gear (FPC-357); a held one keeps it.
		final ColdLife.Context npcWeapon = gearContext(Set.of(15));
		final ColdBot sells = bot(15, "Near Woods", 30_000L, 0L, 2L, 5000);
		sells.setGear("weapon:15,chest:20,legs:21");
		final List<DecisionLog.Event> sellLog = new ArrayList<>();
		ColdLife.advance(sells, 0L, 0L, npcWeapon, sellLog);
		LivingTravelTest.runUntil(sells, 0L, npcWeapon, sellLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a free bot in town for potions sells the NPC weapon", !sells.getGear().contains("weapon:15"));
		final ColdBot keeps = bot(15, "Near Woods", 30_000L, 0L, 2L, 5000);
		keeps.setGear("weapon:15,chest:20,legs:21");
		final ColdBot shadow = bot(20, "Near Woods", 30_000L, 0L, 2L, 5000);
		ColdLife.holdGear(keeps.getId(), true);
		try
		{
			final List<DecisionLog.Event> keepLog = new ArrayList<>();
			ColdLife.advance(keeps, 0L, 0L, npcWeapon, keepLog);
			LivingTravelTest.runUntil(keeps, 0L, npcWeapon, keepLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
			check("a held bot in town keeps it", (keeps.getShoppedAt() > 0L) && "weapon:15,chest:20,legs:21".equals(keeps.getGear()) && keepLog.stream().noneMatch(e -> e.text().startsWith("Sold its old")));

			// A held bot's shadow weapon does not wear out on a town visit (the free one does: testShadowCoupons).
			final ColdLife.Context coupons = couponContext(0L);
			shadow.setGear("weapon:16,chest:20,legs:21");
			shadow.setShoppedAt(1L);
			shadow.setShadowMs(7_200_000L);
			ColdLife.holdGear(shadow.getId(), true);
			final List<DecisionLog.Event> shadowLog = new ArrayList<>();
			ColdLife.advance(shadow, 7_200_000L, 0L, coupons, shadowLog);
			LivingTravelTest.runUntil(shadow, 7_200_000L, coupons, shadowLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
			check("a held bot's shadow weapon does not wear out in town", (shadow.getShoppedAt() > 1L) && shadow.getGear().contains("weapon:16") && shadowLog.stream().noneMatch(e -> e.text().endsWith("wore out")));
		}
		finally
		{
			ColdLife.holdGear(1L, false);
			ColdLife.holdGear(shadow.getId(), false); // a throw above must not leave the static hold behind
		}
	}

	static void testGearTripBudget() throws Exception
	{
		// The same bot saving up for a sword, far from town and close to it. Far away the trip costs its one scroll, so
		// the plan sets 400 aside for a new one; close by it walks, keeps the scroll and has those 400 to spend.
		final ColdLife.Context context = gearContext();
		final ColdBot far = bot(15, "Near Woods", 4800L, 10L, 1L, 5000);
		far.setGear("weapon:10,chest:22,legs:23");
		final List<DecisionLog.Event> farLog = new ArrayList<>();
		ColdLife.advance(far, 0L, 0L, context, farLog);
		final ColdBot near = bot(15, "Near Woods", 4800L, 10L, 1L, 2000);
		near.setGear("weapon:10,chest:22,legs:23");
		final List<DecisionLog.Event> nearLog = new ArrayList<>();
		ColdLife.advance(near, 0L, 0L, context, nearLog);
		check("a trip by scroll sets a new scroll aside", farLog.stream().anyMatch(e -> e.text().endsWith("it can spend 250")));
		check("a walk to a close town keeps the scroll and its price", nearLog.stream().anyMatch(e -> e.text().endsWith("it can spend 650")));
	}

	static void testBotStores() throws Exception
	{
		// Pick and price: surplus beyond what it keeps, priced, listable, dearest lines first, capped.
		final Map<Integer, Long> held = new HashMap<>(Map.of(100, 10L, 101, 3L, 102, 5L, 103, 1L, 104, 50L, 105, 2L));
		final Map<Integer, Long> keep = Map.of(101, 3L, 102, 2L);
		final java.util.function.IntToLongFunction price = id -> (id == 103) ? 0L : id * 2L;
		final List<BotStores.Line> lines = BotStores.sellLines(held, keep, price, id -> id != 105, 3);
		check("a store lists the surplus beyond what the bot keeps, the dearest lines first, within the line limit", (lines.size() == 3) && (lines.get(0).itemId() == 104) && (lines.get(0).count() == 50L) && (lines.get(1).itemId() == 100) && (lines.get(2).itemId() == 102) && (lines.get(2).count() == 3L));
		check("kept, unpriced and junk-only items are never listed", BotStores.sellLines(held, keep, price, id -> id != 105, 10).stream().noneMatch(l -> (l.itemId() == 101) || (l.itemId() == 103) || (l.itemId() == 105)));
		check("a BUY store asks for the shots it lacks within half its spendable adena, only when the shelf cannot serve it", (BotStores.buyLine(1463, 400L, 50L, 0L, 11L, 2000L).count() == 90L) && (BotStores.buyLine(1463, 400L, 50L, 60L, 11L, 2000L) == null) && (BotStores.buyLine(1463, 30L, 50L, 0L, 11L, 2000L) == null) && (BotStores.buyLine(1463, 400L, 50L, 0L, 11L, 300L) == null));

		// Manufacture store: the dearest products first, fee a tenth of one craft's value (at least 1), unpriced recipes and extra lines dropped.
		final List<BotStores.Line> crafts = BotStores.craftLines(Map.of(1804, 1000L, 1805, 5000L, 3953, 0L, 3954, 4L, 3955, 300L), 3);
		check("a manufacture store lists the dearest recipes first at a tenth of the craft's value, at least 1 adena, never an unpriced one, within the line limit", (crafts.size() == 3) && (crafts.get(0).itemId() == 1805) && (crafts.get(0).price() == 500L) && (crafts.get(1).itemId() == 1804) && (crafts.get(1).price() == 100L) && (crafts.get(2).itemId() == 3955) && (crafts.get(2).price() == 30L) && (BotStores.craftLines(Map.of(3954, 4L), 3).get(0).price() == 1L) && BotStores.craftLines(Map.of(3953, 0L), 3).isEmpty());
		check("an idle bot buys the shelf's batch within half its spendable adena", (BotStores.shelfCount(400L, 50L, 120L, 11L, 2000L) == 90L) && (BotStores.shelfCount(400L, 50L, 70L, 11L, 5000L) == 70L) && (BotStores.shelfCount(400L, 50L, 30L, 11L, 5000L) == 0L) && (BotStores.shelfCount(40L, 50L, 300L, 11L, 5000L) == 0L) && (BotStores.shelfCount(400L, 50L, 300L, 0L, 5000L) == 0L));

		// Closing a live store: after a partial sale only the unsold units come back, once; a store that never went live returns all it staged.
		final List<BotStores.Line> staged = List.of(new BotStores.Line(100, 10L, 20L), new BotStores.Line(104, 5L, 8L));
		final Map<Integer, Long> afterSale = BotStores.closeBack(true, staged, Map.of(100, 6L, 104, 5L)); // four of item 100 were bought
		check("a store closed after a partial sale returns exactly the unsold units", (afterSale.get(100) == 6L) && (afterSale.get(104) == 5L) && (afterSale.size() == 2));
		check("a sold-out live store returns nothing, and a store that never went live returns everything staged", BotStores.closeBack(true, staged, Map.of()).isEmpty() && (BotStores.closeBack(false, staged, Map.of()).get(100) == 10L));

		// Cold side: AFK in town lists the surplus out of the bag; leaving town takes back what is unsold, once.
		final Map<Integer, Long> listed = new HashMap<>();
		final ColdLife.Storage storage = new ColdLife.Storage()
		{
			private boolean _open;

			@Override
			public BotItems.Catalog catalog()
			{
				return new BotItems.Catalog()
				{
					@Override
					public long vendorPrice(int itemId)
					{
						return 5L;
					}

					@Override
					public boolean stackable(int itemId)
					{
						return true;
					}
				};
			}

			@Override
			public int carryLimit(ColdBot bot)
			{
				return 20;
			}

			@Override
			public int warehouseLimit(ColdBot bot)
			{
				return 100;
			}

			@Override
			public String name(int itemId)
			{
				return "Item " + itemId;
			}

			@Override
			public int futureGearLevels()
			{
				return 5;
			}

			@Override
			public BotItems.Market market(ColdBot bot, String town)
			{
				return new BotItems.Market()
				{
					@Override
					public long room(int itemId)
					{
						return 100L;
					}

					@Override
					public boolean vendorOnly(int itemId)
					{
						return false;
					}
				};
			}

			@Override
			public long usedPrice(int itemId)
			{
				return 20L;
			}

			@Override
			public boolean storeOpen(ColdBot bot)
			{
				return _open;
			}

			@Override
			public boolean openStore(ColdBot bot, String town, List<BotStores.Line> sell, List<BotStores.Line> buy)
			{
				sell.forEach(l -> listed.merge(l.itemId(), l.count(), Long::sum));
				_open = true;
				return true;
			}

			@Override
			public Map<Integer, Long> closeStore(ColdBot bot)
			{
				_open = false;
				listed.put(IRON_ORE, listed.get(IRON_ORE) - 4L); // four sold meanwhile
				return new HashMap<>(listed);
			}
		};
		final ColdLife.Context base = context(0);
		final ColdLife.Context context = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), base.gear(), base.combat(), null, storage);
		final ColdBot idler = bot(15, "Near Woods", 5000L, 10L, 1L, 0);
		idler.setTown("Alpha");
		idler.setActivity(ColdLife.AFK);
		idler.setLeg(org.l2jmobius.gameserver.livingpop.TravelLeg.stay(new org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point(0, 0, 0), 0L, 600_000L));
		idler.getItems().takeIn(IRON_ORE, 10L);
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.advance(idler, 1000L, 1000L, context, log);
		check("an idle bot in town lists its surplus: it leaves the bag and the log says so", (listed.getOrDefault(IRON_ORE, 0L) == 10L) && (idler.getItems().held().getOrDefault(IRON_ORE, 0L) == 0L) && log.stream().anyMatch(e -> e.text().startsWith("Opened a private store in Alpha")));
		ColdLife.advance(idler, 2000L, 1000L, context, new ArrayList<>());
		check("it lists once while the break lasts", listed.get(IRON_ORE) == 10L);
		idler.setActivity(ColdLife.HUNTING);
		idler.setLeg(null);
		final List<DecisionLog.Event> closed = new ArrayList<>();
		ColdLife.advance(idler, 3000L, 1000L, context, closed);
		check("when the break is over the store closes and only the unsold six are back in the bag", (idler.getItems().held().getOrDefault(IRON_ORE, 0L) == 6L) && closed.stream().anyMatch(e -> e.text().startsWith("Closed its private store")));
	}

	/** The castle manor: the server's sow and harvest chances, whether manor work pays against the kills it costs, and selling crops under the manager's list. */
	static void testManorPlanner() throws Exception
	{
		check("a plain seed on a monster of its level takes 90 times in 99", ManorPlanner.sowChance(10, false, 10, 10) == (90 / 99.0));
		check("an alternative seed takes 20 in 99, and less 5 for each level the monster is out of the seed's window and the player's reach", (ManorPlanner.sowChance(10, true, 10, 10) == (20 / 99.0)) && (ManorPlanner.sowChance(10, false, 10, 0) == (40 / 99.0)));
		check("a harvest is sure within 5 levels and loses 5 for each level past that", (ManorPlanner.harvestChance(10, 15) == 1.0) && (ManorPlanner.harvestChance(10, 20) == (75 / 99.0)));
		check("a harvest brings the strong type multiplier, one more per level over the seed's plus 5, times the rate", (ManorPlanner.cropsPerHarvest(1, 10, 10, 1) == 1L) && (ManorPlanner.cropsPerHarvest(2, 20, 10, 1) == 7L) && (ManorPlanner.cropsPerHarvest(1, 10, 10, 3) == 3L));

		// Does it pay: the gain a kill brings against the kills the casts cost (g beats f times V).
		check("manor work that gains more than the kill time it costs pays", ManorPlanner.pays(20.0, 3.0, 20.0, 100.0));
		check("the same work does not pay when the kills it costs are worth more", !ManorPlanner.pays(20.0, 3.0, 20.0, 200.0));
		check("nothing gained never pays", !ManorPlanner.pays(0.0, 0.0, 20.0, 100.0));
		final ManorPlanner.Seed seed = new ManorPlanner.Seed(5016, 5073, 10, false, 5L, 8100L);
		final List<ManorPlanner.Mob> ground = List.of(new ManorPlanner.Mob(10, 1, 1.0, true));
		final java.util.function.IntToLongFunction vendor = id -> 25L;
		final ManorPlanner.Plan paying = ManorPlanner.choose(List.of(seed), Map.of(), vendor, ground, 10, 1, 3.0, 100.0);
		check("a seed whose crops sell for 25 and cost 5 is sown by a hunter whose kills are worth 100 each", (paying != null) && (paying.seed() == seed) && (paying.sown() > 0.99) && (paying.cropsPerSow() > 0.9));
		check("and not by one whose kills are worth 150", ManorPlanner.choose(List.of(seed), Map.of(), vendor, ground, 10, 1, 3.0, 150.0) == null);
		check("nor in a zone with no monster a seed can be sown on", ManorPlanner.choose(List.of(seed), Map.of(), vendor, List.of(new ManorPlanner.Mob(10, 1, 1.0, false)), 10, 1, 3.0, 100.0) == null);
		check("the Sowing skill's rest limits sowing to a seed every ten seconds", ManorPlanner.plan(seed, 25.0, ground, 10, 1, 5.0).sown() == 0.5);
		check("it keeps all its kill time without seeds, and gives up some with them", (ManorPlanner.timeShare(paying, 0L, 3.0, 60.0) == 1.0) && (ManorPlanner.timeShare(paying, 1000L, 3.0, 60.0) < 0.9));
		final ManorPlanner.Procure open = new ManorPlanner.Procure(5073, 50L, 50L, 1864, 100L, 50L);
		check("a manager who takes the crop is worth the vendor's price plus what his price adds, as much as his list covers an hour of crops", (ManorPlanner.cropWorth(open, 20L, 100.0) == 22.5) && (ManorPlanner.cropWorth(null, 20L, 100.0) == 20.0));

		// Selling under the manager's list: no more than he still takes, in whole reward items, only the crops they need, and not below the vendor.
		final ManorPlanner.Procure list = new ManorPlanner.Procure(5073, 50L, 100L, 1864, 100L, 50L);
		final ManorPlanner.Sale capped = ManorPlanner.sell(1000L, list, 25L);
		check("a sale stops at what the manager still takes", (capped.crops() == 100L) && (capped.rewards() == 50L) && (capped.adena() == 2500L));
		final ManorPlanner.Sale odd = ManorPlanner.sell(3L, list, 25L);
		check("three crops make one item with two of them: the third is kept", (odd.crops() == 2L) && (odd.rewards() == 1L));
		check("one crop is worth less than one item: no sale", ManorPlanner.sell(1L, list, 25L).crops() == 0L);
		check("a vendor who pays more for the crops than the items fetch gets them", ManorPlanner.sell(100L, new ManorPlanner.Procure(5073, 30L, 100L, 1864, 100L, 50L), 25L).crops() == 0L);
		check("a list with nothing left buys nothing", ManorPlanner.sell(100L, new ManorPlanner.Procure(5073, 50L, 0L, 1864, 100L, 50L), 25L).crops() == 0L);

		// The steward serves only a castle nobody owns: an owner is credited for the lists at every rollover.
		check("the steward stocks an empty ownerless castle and refills a drained one when due", (ManorPlanner.steward(false, true, false, false) == ManorPlanner.Steward.STOCK) && (ManorPlanner.steward(false, false, true, true) == ManorPlanner.Steward.REFILL) && (ManorPlanner.steward(false, false, false, true) == ManorPlanner.Steward.NONE));
		check("the steward never stocks or refills an owned castle, and clears its own lists once an owner appears", (ManorPlanner.steward(true, true, true, false) == ManorPlanner.Steward.NONE) && (ManorPlanner.steward(true, false, true, false) == ManorPlanner.Steward.NONE) && (ManorPlanner.steward(true, false, false, true) == ManorPlanner.Steward.CLEAR));

		// Seeds and the Harvester are kept whatever the manor does (a zone without a castle, maintenance), so the vendor never gets them at half price.
		ColdLife.setManor(new ColdLife.Manor()
		{
			public int castleOfZone(String zone) { return 0; }
			public int castleOfTown(String town) { return 0; }
			public String castleName(int castle) { return "none"; }
			public List<ManorPlanner.Mob> mobs(String zone) { return List.of(); }
			public boolean isSeed(int itemId) { return itemId == 5016; }
			public List<ManorPlanner.Seed> seeds(int castle) { return List.of(); }
			public Map<Integer, ManorPlanner.Procure> procures(int castle) { return Map.of(); }
			public int rate() { return 1; }
			public long vendorPrice(int itemId) { return 0L; }
			public long harvesterPrice() { return 500L; }
			public long buySeeds(int castle, int seedId, long count) { return 0L; }
			public long[] sellCrops(int castle, int cropId, long count) { return new long[] { 0L, 0L, 0L }; }
		});
		final ColdBot farmer = bot(15, "Near Woods", 4800L, 10L, 1L, 2000);
		farmer.getItems().takeIn(5016, 40L);
		farmer.getItems().takeIn(ManorPlanner.HARVESTER, 1L);
		farmer.getItems().takeIn(5017, 7L); // a seed this stub does not know
		final Map<Integer, Long> kept = ColdLife.keep(farmer, storageContext(20, null));
		ColdLife.setManor(null);
		check("a bot keeps its seeds and Harvester even in a zone with no castle, and not what is no seed", (kept.getOrDefault(5016, 0L) == 40L) && (kept.getOrDefault(ManorPlanner.HARVESTER, 0L) == 1L) && !kept.containsKey(5017));
	}

	static void testGearGuardrails() throws Exception
	{
		// Only upgrades worth it are bought, and an offer with no price is never taken.
		final Map<LivingGear.Slot, Integer> kit = gear("weapon:10");
		final LivingGear.Piece slightly = weapon(16, "Sword+", 0, "SWORD", false, false, 21, 0, 1);
		check("a barely better piece is not bought", LivingGear.shop(kit, WARRIOR, 15, 100_000L, List.of(new LivingGear.Offer(slightly, 100L, true)), GEAR_ITEMS).isEmpty() && "weapon:10".equals(LivingGear.encode(kit)));
		check("a free offer is not taken", LivingGear.shop(kit, WARRIOR, 15, 100_000L, List.of(new LivingGear.Offer(PIECES.get(11), 0L, true)), GEAR_ITEMS).isEmpty());
		check("a slot bought this visit is left alone", LivingGear.shop(kit, WARRIOR, 15, 100_000L, List.of(new LivingGear.Offer(PIECES.get(11), 5000L, true)), GEAR_ITEMS, Set.of(LivingGear.Slot.WEAPON)).isEmpty());

		// An empty ring slot and only the cheap ring within reach: by scroll the trip costs more than the ring, so it waits
		// for a visit made for something else; walking to a close town it is worth it.
		final ColdLife.Context context = gearContext();
		final ColdBot far = bot(15, "Near Woods", 5650L, 10L, 2L, 5000);
		far.setGear("weapon:11,chest:24,shield:30,ring1:41");
		final List<DecisionLog.Event> farLog = new ArrayList<>();
		ColdLife.advance(far, 0L, 0L, context, farLog);
		check("no trip of its own for a cheap piece in an empty slot", ColdLife.HUNTING.equals(far.getActivity()) && farLog.stream().noneMatch(e -> e.text().contains("Ring")));
		final ColdBot near = bot(15, "Near Woods", 5650L, 10L, 2L, 2000);
		near.setGear("weapon:11,chest:24,shield:30,ring1:41");
		final List<DecisionLog.Event> nearLog = new ArrayList<>();
		ColdLife.advance(near, 0L, 0L, context, nearLog);
		check("but one worth more than the trip is", nearLog.stream().anyMatch(e -> e.text().contains("Can afford a better")));
	}

	/** A saved row that wears gear no player can get loses it once, with a log line and no refund; the gear data not being loaded yet drops nothing. */
	static void testDropUnwearable() throws Exception
	{
		final ColdLife.Context context = gearContext(); // item 50 (Helmet) is not wearable here, like the GM-list-only gear a row saved before the change may hold
		final ColdBot worn = bot(15, "Near Woods", 5_000L, 10L, 2L, 5000);
		worn.setGear("weapon:11,chest:24,head:50");
		final List<DecisionLog.Event> log = new ArrayList<>();
		check("a decoded row wearing a disallowed piece loses it", ColdLife.dropUnwearable(worn, context.gear(), log) && !worn.getGear().contains("head:50") && worn.getGear().contains("weapon:11") && worn.getGear().contains("chest:24"));
		check("with one log line naming it, and no adena back", (log.size() == 1) && log.get(0).text().contains("Helmet") && (worn.getAdena() == 5_000L));
		worn.setGear("weapon:11,chest:24,head:50");
		check("it is checked once for each run: a piece put on later is not touched", !ColdLife.dropUnwearable(worn, context.gear(), log) && worn.getGear().contains("head:50"));
		final ColdBot clean = bot(15, "Near Woods", 5_000L, 10L, 2L, 5000);
		clean.setGear("weapon:11,chest:24");
		check("a row of allowed gear is left alone and logs nothing", !ColdLife.dropUnwearable(clean, context.gear(), new ArrayList<>()));
		// A Monument of Heroes weapon (6611) stays on a hero and goes, on every load or spawn, from a bot that is not one now (the stock Hero code never touches a cold row).
		final ColdBot hero = bot(15, "Near Woods", 5_000L, 10L, 2L, 5000);
		hero.setCharId(777L);
		hero.setGear("weapon:6611,chest:24");
		ColdLife.setHero(id -> id == 777L);
		try
		{
			check("a bot that is a hero keeps its Monument weapon", !ColdLife.dropUnwearable(hero, context.gear(), new ArrayList<>()) && hero.getGear().contains("weapon:6611"));
			ColdLife.setHero(id -> false); // the period changed: no longer a hero
			final List<DecisionLog.Event> exLog = new ArrayList<>();
			check("once it is not, the next load takes the weapon off (the row was already checked this run), logged", ColdLife.dropUnwearable(hero, context.gear(), exLog) && !hero.getGear().contains("6611") && hero.getGear().contains("chest:24") && (exLog.size() == 1));
			hero.setGear("weapon:11,chest:24");
			check("a row with no Monument weapon is left alone every time", !ColdLife.dropUnwearable(hero, context.gear(), new ArrayList<>()));
		}
		finally
		{
			ColdLife.setHero(null);
		}
		final ColdLife.GearShop open = context.gear();
		final ColdLife.GearShop loading = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return open.items();
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return open.fit(classId);
			}

			@Override
			public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
			{
				return open.offers(town);
			}

			@Override
			public boolean wearable(int itemId)
			{
				return false;
			}

			@Override
			public boolean ready()
			{
				return false;
			}

			@Override
			public int tierStep()
			{
				return open.tierStep();
			}

			@Override
			public int shadowMinutes(int itemId)
			{
				return 0;
			}

			@Override
			public List<LivingGear.Piece> exchange(ZoneCatalog.Town town, int couponId)
			{
				return List.of();
			}
		};
		final ColdBot early = bot(15, "Near Woods", 5_000L, 10L, 2L, 5000);
		early.setGear("weapon:11,chest:24");
		check("before the gear data is loaded nothing is dropped, and the row is checked later", !ColdLife.dropUnwearable(early, loading, new ArrayList<>()) && early.getGear().contains("weapon:11") && !early.isGearChecked());
		final ColdLife.GearShop reloaded = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return open.items();
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return open.fit(classId);
			}

			@Override
			public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
			{
				return open.offers(town);
			}

			@Override
			public boolean wearable(int itemId)
			{
				return open.wearable(itemId);
			}

			@Override
			public int gearVersion()
			{
				return open.gearVersion() + 1; // the allow-list was rebuilt (a data reload)
			}

			@Override
			public int tierStep()
			{
				return open.tierStep();
			}

			@Override
			public int shadowMinutes(int itemId)
			{
				return 0;
			}

			@Override
			public List<LivingGear.Piece> exchange(ZoneCatalog.Town town, int couponId)
			{
				return List.of();
			}
		};
		check("after the allow-list is rebuilt the worn gear is checked again: the piece put on later goes", ColdLife.dropUnwearable(worn, reloaded, new ArrayList<>()) && !worn.getGear().contains("head:50"));
		worn.setGear("weapon:11,chest:24,head:50");
		check("and then once again only, until the next rebuild", !ColdLife.dropUnwearable(worn, reloaded, new ArrayList<>()) && worn.getGear().contains("head:50"));
	}

	static void testGearSources()
	{
		// A 60% craft of 2 x 100 + 1 x 300 makes one piece for 500 / 0.6; an unpriced ingredient leaves it unpriced.
		check("craft cost counts failures", GearSources.craftCost(Map.of(1, 2, 2, 1), 1, 60, id -> (id == 1) ? 100L : 300L) == 833L);
		check("craft cost unpriced", GearSources.craftCost(Map.of(1, 1, 3, 1), 1, 100, id -> (id == 3) ? 0L : 100L) == -1L);
		final List<GearSources.Source> ranked = GearSources.ranked(List.of( //
			new GearSources.Source(GearSources.Kind.DROP, "rare", 50, 0.0001, 0, 0), //
			new GearSources.Source(GearSources.Kind.CRAFT, "unpriced", 7, 1.0, -1, 9), //
			new GearSources.Source(GearSources.Kind.DROP, "common", 50, 0.01, 0, 0), //
			new GearSources.Source(GearSources.Kind.CRAFT, "priced", 7, 0.6, 5000, 8), //
			new GearSources.Source(GearSources.Kind.SHOP, "vendor", 0, 1.0, 900000, 0), //
			new GearSources.Source(GearSources.Kind.EXCHANGE, "pushkin", 0, 1.0, 400000, 0)));
		check("sources ranked", ranked.get(0).kind() == GearSources.Kind.SHOP && ranked.get(1).where().equals("priced") && ranked.get(2).where().equals("unpriced") && ranked.get(3).where().equals("pushkin") && ranked.get(4).where().equals("common") && ranked.get(5).where().equals("rare"));
	}

	static void testSaleReservationsAndAmmo()
	{
		final TownStock stock = new TownStock();
		stock.add("Giran", TownStock.TRADER, 100, 7);
		stock.clean();
		stock.stageSale(1, "Giran", 100, 10);
		stock.stageSale(2, "Giran", 100, 20);
		check("pending sales reserve trader capacity", stock.reservedCount("Giran", 100) == 37);
		check("pending sales are hidden from shops", stock.count("Giran", 100) == 7);
		check("stock-only saves cannot publish pending sales", stock.changes().isEmpty());
		check("pending sales cannot be purchased", stock.take("Giran", 100, 8) == null);
		stock.commitSales(1);
		check("one commit publishes only that seller", stock.count("Giran", 100) == 17);
		check("second seller remains reserved", stock.reservedCount("Giran", 100) == 37);
		stock.commitSales(1);
		check("repeated commit cannot duplicate stock", stock.count("Giran", 100) == 17);
		stock.commitSales(2);
		check("both commits conserve deposits", stock.count("Giran", 100) == 37);
		final ColdBot bot = new ColdBot();
		bot.setArrows(17, 0);
		check("empty archer earns no solo kills", ColdLife.arrowRate(bot, 17, 12, 60_000, 4) == 0);
		bot.setArrows(17, 20);
		check("wrong arrow grade earns no solo kills", ColdLife.arrowRate(bot, 1341, 12, 60_000, 4) == 0);
		check("partial stock limits one minute of bow kills", ColdLife.arrowRate(bot, 17, 12, 60_000, 4) == 5);
		check("partial stock limits longer spans", ColdLife.arrowRate(bot, 17, 12, 120_000, 4) == 2.5);
		check("ammo does not speed up combat", ColdLife.arrowRate(bot, 17, 2, 60_000, 4) == 2);
		check("non-bow combat needs no arrows", ColdLife.arrowRate(bot, 0, 12, 60_000, 4) == 12);
		ColdLife.useArrows(bot, 5, 4);
		check("limited kills consume exactly the available arrows", bot.getArrows() == 0);
		check("unrated party member has its own sentinel", bot.getSoloKillRate() < 0);
		bot.setSoloKillRate(0);
		check("zero party contribution remains a measured rate", bot.getSoloKillRate() == 0);
	}

	/** @return the index of the first event whose text starts with the prefix, -1 when none */
	static int indexOf(List<DecisionLog.Event> log, String prefix)
	{
		for (int i = 0; i < log.size(); i++)
		{
			if (log.get(i).text().startsWith(prefix))
			{
				return i;
			}
		}
		return -1;
	}
}
