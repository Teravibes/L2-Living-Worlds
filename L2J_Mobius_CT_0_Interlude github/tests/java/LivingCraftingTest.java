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
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.livingpop.BotItems;
import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.Crafters;
import org.l2jmobius.gameserver.livingpop.Crystallizer;
import org.l2jmobius.gameserver.livingpop.DecisionLog;
import org.l2jmobius.gameserver.livingpop.EconomyLedger;
import org.l2jmobius.gameserver.livingpop.LivingClock;
import org.l2jmobius.gameserver.livingpop.MerchantPlanner;
import org.l2jmobius.gameserver.livingpop.GearCrafting;
import org.l2jmobius.gameserver.livingpop.GearOrders;
import org.l2jmobius.gameserver.livingpop.PlayerRequests;
import org.l2jmobius.gameserver.livingpop.ShotCrafting;
import org.l2jmobius.gameserver.livingpop.ShotDemand;
import org.l2jmobius.gameserver.livingpop.RecipeGoals;
import org.l2jmobius.gameserver.livingpop.LivingGear;
import org.l2jmobius.gameserver.livingpop.ZoneCombat;
import org.l2jmobius.gameserver.livingpop.TravelLeg;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.SevenSignsRules;

/** Standalone Crafting behavior characterizations. */
public class LivingCraftingTest extends LivingTestFixtures
{
	public static void main(String[] args) throws Exception
	{
		testShotDemand();
		testGearCrafting();
		testGearOrders();
		testPlayerRequests();
		testCrafters();
		testCrystallizer();
		testCrystallizePass();
		testRecipeGoals();
		testDualSmithing();
		testMammonDualOrderedSwords();
		testShopRequest();
		System.out.println("LivingCraftingTest: " + (_checks - _failures) + "/" + _checks + " checks passed.");
		if (_failures > 0) { System.exit(1); }
	}

	/** A craft shop a player asked for (FPC-660): the crafter goes cold to the player's town, opens the shop live, and closes it in time. */
	static void testShopRequest() throws Exception
	{
		final List<String> told = new ArrayList<>();
		final ColdLife.Workshop shop = (ColdLife.Workshop) java.lang.reflect.Proxy.newProxyInstance(ColdLife.Workshop.class.getClassLoader(), new Class<?>[] { ColdLife.Workshop.class }, (proxy, method, args) ->
		{
			if (method.getName().equals("tellPlayer"))
			{
				told.add((String) args[2]);
				return null;
			}
			if (method.isDefault())
			{
				return java.lang.reflect.InvocationHandler.invokeDefault(proxy, method, args);
			}
			final Class<?> type = method.getReturnType();
			return (type == boolean.class) ? Boolean.FALSE : (type == long.class) ? Long.valueOf(0L) : (type == int.class) ? Integer.valueOf(0) : (type == double.class) ? Double.valueOf(0.0) : null;
		});
		final ColdLife.Context base = context(0);
		final ColdLife.Context context = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), base.gear(), base.combat(), shop, null);
		final ColdBot smith = bot(30, "Near Woods", 100_000L, 50L, 5L, 2000);
		smith.setName("Smith");
		smith.setClassId(57);
		smith.setTown("Alpha");
		long now = 10_000_000L;
		smith.setShop(9000L, "Beta", now + (30L * 60_000L), false); // the time it has to get there (ColdLifeCrafting.SHOP_REACH_MS)
		check("a crafter asked for a craft shop is cold on its way", ColdLife.staysCold(smith, context));
		final List<DecisionLog.Event> events = new ArrayList<>();
		ColdLife.advance(smith, now, 0L, context, events);
		check("it takes the gatekeeper to the player's town", ColdLife.TO_TOWN.equals(smith.getActivity()) && "Beta".equals(smith.getTown()));
		for (int step = 0; (step < 60) && !smith.isShopOpen(); step++)
		{
			now += 60_000L;
			ColdLife.advance(smith, now, 0L, context, events);
		}
		check("there it opens the shop and tells the player", smith.isShopOpen() && ColdLife.AFK.equals(smith.getActivity()) && "Beta".equals(smith.getTown()) && told.stream().anyMatch(line -> line.startsWith("My craft shop is open in Beta")));
		check("it sits in the shop live", !ColdLife.staysCold(smith, context));
		final ColdBot reread = new ColdBot();
		reread.setStatsJson(smith.getStatsJson());
		check("the shop survives a restart", (reread.getShopFor() == 9000L) && "Beta".equals(reread.getShopTown()) && reread.isShopOpen() && (reread.getShopUntil() == smith.getShopUntil()));
		ColdLife.advance(smith, smith.getShopUntil(), 0L, context, events);
		check("it closes the shop in time and says so", (smith.getShopFor() == 0L) && !smith.isShopOpen() && told.stream().anyMatch(line -> line.startsWith("I'm closing my craft shop now")));
		final ColdBot late = bot(30, "Near Woods", 100_000L, 50L, 5L, 2000);
		late.setClassId(57);
		late.setTown("Alpha");
		late.setActivity(ColdLife.AFK); // idle in Alpha, so no hunt is planned around it
		late.setShop(9001L, "Beta", now, false);
		ColdLife.advance(late, now + 1L, 0L, context, events);
		check("a crafter that cannot get there in time drops the request", (late.getShopFor() == 0L) && told.stream().anyMatch(line -> line.startsWith("I couldn't get to you in time")));
	}

	static void testGearCrafting()
	{
		// A D piece (product 100, recipe 900, Create Item 2) made from 4 of item 1 (reference 100) and 2 of item 2 (reference 500); the piece references 5000.
		final GearCrafting.Recipe d = new GearCrafting.Recipe(900, 100, 1, Map.of(1, 4, 2, 2), 1, 2);
		final GearCrafting.Recipe c = new GearCrafting.Recipe(901, 101, 1, Map.of(1, 1), 2, 4);
		final Map<Integer, Long> reference = Map.of(1, 100L, 2, 500L, 100, 5000L, 101, 9000L, 900, 1000L, 901, 1000L);
		final Map<Integer, Long> stock = Map.of(1, 10L, 2, 10L, 900, 1L, 901, 1L);
		final GearCrafting.Market world = market(stock, reference, Map.of());

		check("her Create Item level follows her level", (GearCrafting.craftLevelFor(4) == 0) && (GearCrafting.craftLevelFor(5) == 1) && (GearCrafting.craftLevelFor(20) == 2) && (GearCrafting.craftLevelFor(27) == 2) && (GearCrafting.craftLevelFor(28) == 3) && (GearCrafting.craftLevelFor(43) == 5) && (GearCrafting.craftLevelFor(80) == 9));
		check("a craft is slow at first and quicker as her level rises, never under a quarter of the base", (GearCrafting.craftMinutes(45.0, 2, 2) > GearCrafting.craftMinutes(45.0, 9, 9)) && (GearCrafting.craftMinutes(45.0, 2, 2) > 30.0) && (GearCrafting.craftMinutes(45.0, 9, 9) >= 11.25 - 1e-9));
		check("a recipe near her limit takes longer than an easy one", GearCrafting.craftMinutes(45.0, 5, 5) > GearCrafting.craftMinutes(45.0, 1, 5));
		check("a bot is paid its share of the reference price for stock", (GearCrafting.stockPrice(1000L) == 600L) && (GearCrafting.stockPrice(1000L, 0.8) == 800L) && (GearCrafting.stockPrice(1L) == 1L));
		check("materials come out of the stock at the rolled share", (GearCrafting.craftCost(d, world) == ((4 * 60L) + (2 * 300L))) && (GearCrafting.craftCost(d, sharedMarket(stock, reference, Map.of(), 0.8)) == ((4 * 80L) + (2 * 400L))));
		final GearCrafting.Cost mixed = GearCrafting.cost(1, 5L, market(Map.of(1, 2L), reference, Map.of(1, 150L)));
		check("what the stock lacks comes from a vendor shop", (mixed != null) && (mixed.fromStock() == 2L) && (mixed.adena() == ((2 * 60L) + (3 * 150L))));
		check("with neither stock nor vendor the material is not to be had", (GearCrafting.cost(1, 5L, market(Map.of(1, 2L), reference, Map.of())) == null) && (GearCrafting.craftCost(d, market(Map.of(1, 10L), reference, Map.of())) == -1L));
		check("a recipe she knows costs nothing, one in the stock its share of the reference, one nobody has cannot be had", (GearCrafting.recipeCost(d, Set.of(900), world) == 0L) && (GearCrafting.recipeCost(d, Set.of(), world) == 600L) && (GearCrafting.recipeCost(d, Set.of(), market(Map.of(1, 10L, 2, 10L), reference, Map.of())) == -1L));

		final GearCrafting.Quote known = GearCrafting.quote(d, 20, Set.of(900), world, Long.MAX_VALUE, 0.25);
		check("with the recipe known the price is the materials plus 10%", (known != null) && (known.price() == Math.round(Math.ceil(840 * 1.1))) && (known.surcharge() == 0L) && (known.outlay() == 840L));
		final GearCrafting.Quote first = GearCrafting.quote(d, 20, Set.of(), world, Long.MAX_VALUE, 0.25);
		check("the recipe's cost goes into the first sale when the hunter can afford it", (first != null) && (first.surcharge() == 600L) && (first.price() == Math.round(Math.ceil(1440 * 1.1))) && (first.outlay() == 1440L));
		final GearCrafting.Quote partial = GearCrafting.quote(d, 20, Set.of(), world, 1200L, 0.25);
		check("else a share of it, so the next crafts bring it back", (partial != null) && (partial.surcharge() == 150L) && (partial.price() == Math.round(Math.ceil(990 * 1.1))));
		check("and nothing when the hunter cannot pay even that", GearCrafting.quote(d, 20, Set.of(), world, 800L, 0.25) == null);
		check("she cannot craft a recipe above her Create Item level", (GearCrafting.quote(c, 40, Set.of(), world, Long.MAX_VALUE, 0.25) != null) && (GearCrafting.quote(new GearCrafting.Recipe(901, 101, 1, Map.of(1, 1), 2, 5), 40, Set.of(), world, Long.MAX_VALUE, 0.25) == null) && (GearCrafting.quote(new GearCrafting.Recipe(901, 101, 1, Map.of(1, 1), 2, 5), 43, Set.of(), world, Long.MAX_VALUE, 0.25) != null));
		check("nor a grade not yet open to her", (GearCrafting.quote(d, 19, Set.of(), world, Long.MAX_VALUE, 0.25) == null) && (GearCrafting.quote(c, 39, Set.of(), world, Long.MAX_VALUE, 0.25) == null));
		check("nor without a material in the towns or the vendors", !GearCrafting.craftable(d, 30, Set.of(), market(Map.of(1, 10L, 900, 1L), reference, Map.of())));
		check("nor without a recipe to be had", !GearCrafting.craftable(d, 30, Set.of(), market(Map.of(1, 10L, 2, 10L), reference, Map.of())) && GearCrafting.craftable(d, 30, Set.of(900), market(Map.of(1, 10L, 2, 10L), reference, Map.of())));
		check("nor a piece that costs more than its reference price", !GearCrafting.craftable(d, 30, Set.of(), market(stock, Map.of(1, 100L, 2, 500L, 100, 800L, 900, 1000L), Map.of())));
		check("nor a piece a vendor shop already sells for less", !GearCrafting.craftable(d, 30, Set.of(), market(stock, reference, Map.of(100, 900L))) && GearCrafting.craftable(d, 30, Set.of(), market(stock, reference, Map.of(100, 4000L))));
		check("D gear sells in Gludio, C and better in Giran", d.saleTown().equals("Gludio") && c.saleTown().equals("Giran"));
	}

	static void testPlayerRequests()
	{
		final PlayerRequests book = new PlayerRequests();
		final long t0 = 1_000_000L;
		book.open(7, "Ann", 40, 100, Map.of(1, 5L, 2, 1L), t0);
		book.open(8, "Bob", 50, 101, Map.of(1, 2L), t0);
		check("requests set stock aside", (book.reserved(-1L).get(1) == 7L) && (book.reserved(7L).get(1) == 2L) && book.reserved(PlayerRequests.ALL_FREE).isEmpty());
		check("a request is not asked before 10 minutes", book.askable(t0 + PlayerRequests.ASK_AFTER_MS - 1).isEmpty() && (book.askable(t0 + PlayerRequests.ASK_AFTER_MS).size() == 2));
		check("one ask, then it waits", book.ask(7, t0 + PlayerRequests.ASK_AFTER_MS) && !book.ask(7, t0 + PlayerRequests.ASK_AFTER_MS + 1) && book.asked(7) && (book.askable(t0 + PlayerRequests.ASK_AFTER_MS).size() == 1));
		check("a yes confirms it", (book.confirm(7, t0 + PlayerRequests.ASK_AFTER_MS + 1000L) != null) && !book.asked(7) && (book.confirm(8, t0) == null));
		book.ask(8, t0 + PlayerRequests.ASK_AFTER_MS);
		final long late = t0 + PlayerRequests.ASK_AFTER_MS + PlayerRequests.ANSWER_MS + 1;
		check("silence is a no and frees the stock", (book.expire(late).size() == 1) && (book.of(8) == null) && (book.of(7) != null) && (book.reserved(-1L).get(1) == 5L));
		check("a confirmed request that is never started lapses", book.expire(t0 + PlayerRequests.ASK_AFTER_MS + 1000L + PlayerRequests.CONFIRMED_LIFE_MS + 1).size() == 1);
		book.deny(31, t0);
		check("a request she cannot make may be tried again in 5 minutes", (book.cooldownLeft(31, t0) == PlayerRequests.DENIED_COOLDOWN_MS) && (book.cooldownLeft(31, t0 + PlayerRequests.DENIED_COOLDOWN_MS) == 0L));
		check("one request an hour, even after it lapsed", (book.cooldownLeft(7, t0 + 1000L) > 0L) && (book.cooldownLeft(7, t0 + PlayerRequests.COOLDOWN_MS) == 0L) && (book.cooldownLeft(99, t0) == 0L));
		book.spend(9, 5000L, Map.of(3, 2L));
		final PlayerRequests copy = new PlayerRequests();
		copy.open(5, "Cy", 20, 102, Map.of(4, 1L), t0);
		copy.spend(9, 5000L, Map.of(3, 2L));
		final PlayerRequests loaded = new PlayerRequests();
		loaded.decode(copy.encode());
		check("requests, what she laid out and the cooldown survive a restart", (loaded.of(5).mats().get(4) == 1L) && (loaded.spent(9).outlay() == 5000L) && (loaded.spent(9).mats().get(3) == 2L) && (loaded.cooldownLeft(5, t0 + 1L) > 0L));
		check("settling returns what she kept", (loaded.settle(9) != null) && (loaded.spent(9) == null));
		// FPC-636: a request remembers the crafter the player asked; one saved before that is the Merchant's (0).
		final PlayerRequests crafted = new PlayerRequests();
		crafted.open(6, "Di", 30, 103, Map.of(4, 1L), t0, 4242L);
		crafted.ask(6, t0 + PlayerRequests.ASK_AFTER_MS);
		crafted.confirm(6, t0 + PlayerRequests.ASK_AFTER_MS + 1L);
		final PlayerRequests reloaded = new PlayerRequests();
		reloaded.decode(crafted.encode());
		check("a request keeps its crafter through ask, yes and a restart", (crafted.of(6).crafter() == 4242L) && (reloaded.of(6).crafter() == 4242L) && (reloaded.of(6).confirmedAt() > 0L));
		final PlayerRequests old = new PlayerRequests();
		old.decode("5|Cy|20|102|" + t0 + "|0|0|4:1\n");
		check("a request saved before crafters were named is the Merchant's", (old.of(5) != null) && (old.of(5).crafter() == 0L) && (old.of(5).mats().get(4) == 1L));
	}

	static void testGearOrders()
	{
		final GearOrders book = new GearOrders();
		book.wish(1L, 30, 100, 5000L, 1000L);
		book.wish(2L, 55, 101, 9000L, 2000L);
		book.wish(3L, 41, 100, 7000L, 1500L);
		book.wish(4L, 55, 102, 9000L, 1000L);
		final List<GearOrders.Order> wishes = book.wishes();
		check("the strongest hunter is served first, the oldest first among equals", (wishes.size() == 4) && (wishes.get(0).botId() == 4L) && (wishes.get(1).botId() == 2L) && (wishes.get(2).botId() == 3L) && (wishes.get(3).botId() == 1L));
		book.wish(1L, 31, 103, 6000L, 3000L);
		check("a hunter has one wish: a new one replaces the old", (book.wishes().size() == 4) && (book.of(1L).productId() == 103) && (book.of(1L).botLevel() == 31));
		final GearOrders.Order taken = book.accept(4L, 9L, 8000L, 1000L, 600_000L, "Aden", 4000L);
		check("she takes a wish: it is crafting, with its price, advance and place", (taken != null) && (taken.state() == GearOrders.State.CRAFTING) && (taken.price() == 8000L) && (taken.advance() == 1000L) && (taken.town().equals("Aden")) && (taken.due() == 7000L));
		check("she crafts one at a time", (book.crafting(9L) != null) && (book.crafting(9L).botId() == 4L) && (book.wishes().size() == 3));
		book.wish(4L, 55, 999, 1L, 5000L);
		book.clearWish(4L);
		check("a wish refreshed or cleared mid craft does not touch the order", (book.of(4L).state() == GearOrders.State.CRAFTING) && (book.of(4L).productId() == 102));
		check("a wish that is not a wish cannot be taken twice", book.accept(4L, 8L, 1L, 0L, 1L, "x", 1L) == null);
		check("it becomes ready, parked in a town", (book.ready(4L, "Giran", 6000L).state() == GearOrders.State.READY) && (book.ready(102) == 1) && (book.crafting(9L) == null));
		book.clearWish(2L);
		check("a hunter that no longer wishes drops its wish", book.of(2L) == null);
		book.wish(5L, 20, 104, 100L, 1000L);
		check("a crafter never takes its own wish", book.accept(5L, 5L, 1L, 0L, 1L, "x", 1L) == null);
		book.clearWish(5L);
		final GearOrders legacy = new GearOrders();
		legacy.decode("12|40|100|5000|CRAFTING|6000|0|Giran|60000|1000\n");
		check("an order saved before orders had a crafter has none", (legacy.of(12L) != null) && (legacy.of(12L).crafter() == 0L) && (legacy.crafting(9L) == null));
		legacy.adopt(9L);
		check("and goes to the Merchant", (legacy.crafting(9L) != null) && (legacy.crafting(9L).botId() == 12L));
		final GearOrders copy = new GearOrders();
		copy.decode(book.encode());
		check("the book is kept across a restart", (copy.of(4L).state() == GearOrders.State.READY) && (copy.of(4L).town().equals("Giran")) && (copy.of(4L).due() == 7000L) && (copy.wishes().size() == 2) && (copy.of(1L).productId() == 103));
		final List<GearOrders.Order> gone = copy.expire(6000L + 7_000_000L, 5_000_000L, 6_000_000L, 24_000_000L);
		check("a wish nobody refreshed and a piece nobody came for go stale", (gone.size() == 3) && (copy.of(4L) == null) && (copy.wishes().isEmpty()));
		check("done is done", (book.remove(4L) != null) && (book.remove(4L) == null));
	}

	static void testShotDemand()
	{
		final ShotDemand demand = new ShotDemand();
		// Giran's hunters: 600 shots fired in the first hour, then 900 fired of 1500 wanted in the second.
		demand.record("Giran", 1463, 600, 600, 0L);
		demand.record("Giran", 1463, 900, 1500, HOUR + (HOUR / 2));
		demand.record("Giran", 1464, 100, 100, HOUR + 10L);
		demand.record("Aden", 1463, 50, 50, HOUR + 10L);
		final ShotDemand.Rate full = demand.perHour("Giran", 1463, 2, 2 * HOUR - 1L);
		check("shots fired per hour over a window", (Math.abs(full.fired() - 750.0) < 1e-3) && (Math.abs(full.wanted() - 1050.0) < 1e-3));
		check("shots wanted but missed are the difference", Math.abs(full.missed() - 300.0) < 1e-3);
		check("the most recent hour alone", Math.abs(demand.perHour("Giran", 1463, 1, 2 * HOUR - 1L).fired() - 900.0) < 1e-3);
		check("a town and an item are kept apart", (Math.abs(demand.perHour("Aden", 1463, 2, 2 * HOUR - 1L).fired() - 25.0) < 1e-3) && (demand.perHour("Aden", 1464, 2, 2 * HOUR - 1L).wanted() == 0.0));
		check("a town lists the shots its hunters use", (demand.town("Giran", 2, 2 * HOUR - 1L).keySet().equals(java.util.Set.of(1463, 1464))) && demand.towns().equals(List.of("Aden", "Giran")));
		// A restart: saved after 2 hours, back 5 hours later; the downtime is cut out so the rate holds.
		final ShotDemand restored = new ShotDemand();
		final int read = restored.decode(demand.encode(2 * HOUR - 1L), 7 * HOUR - 1L);
		check("a saved demand reads back", read == 4);
		final ShotDemand.Rate again = restored.perHour("Giran", 1463, 2, 7 * HOUR - 1L);
		check("downtime does not sag the rate", (Math.abs(again.fired() - 750.0) < 1e-3) && (Math.abs(again.wanted() - 1050.0) < 1e-3));
		check("garbage decodes to nothing", (new ShotDemand().decode("junk", 0L) == 0) && (new ShotDemand().decode(null, 0L) == 0));
		final ShotDemand young = new ShotDemand();
		young.record("Dion", 1463, 300, 300, 0L);
		check("a younger tracker averages over the time it has run", Math.abs(young.perHour("Dion", 1463, 24, HOUR / 2).fired() - 600.0) < 1e-9);
		demand.record("Giran", 1463, 5, 3, 3 * HOUR);
		check("fired never counts above wanted", demand.perHour("Giran", 1463, 1, 3 * HOUR).fired() <= demand.perHour("Giran", 1463, 1, 3 * HOUR).wanted());
		check("no town means nothing is recorded", new ShotDemand().towns().isEmpty());
	}

	static void testCrystallizer()
	{
		check("an Artisan crystallizes D from 20, a Warsmith C at 40, B 52, A 60, S 70", (Crystallizer.grade(56, 19) == 0) && (Crystallizer.grade(56, 20) == 1) && (Crystallizer.grade(56, 60) == 1) && (Crystallizer.grade(57, 40) == 2) && (Crystallizer.grade(57, 52) == 3) && (Crystallizer.grade(118, 60) == 4) && (Crystallizer.grade(118, 70) == 5) && (Crystallizer.grade(53, 70) == 0));
		check("the crystal items by grade", (Crystallizer.Yield.crystalItem(1) == 1458) && (Crystallizer.Yield.crystalItem(5) == 1462) && (Crystallizer.Yield.crystalItem(0) == 0) && (Crystallizer.crystalGrade(1459) == 2) && (Crystallizer.crystalGrade(57) == 0));
		final Crystallizer.Items items = new Crystallizer.Items()
		{
			@Override
			public Crystallizer.Yield yield(int itemId)
			{
				return switch (itemId)
				{
					case 100 -> new Crystallizer.Yield(1, 100); // a D piece of 100 crystals
					case 101 -> new Crystallizer.Yield(1, 100); // a protected D piece
					case 102 -> new Crystallizer.Yield(2, 50); // a C piece
					default -> null;
				};
			}

			@Override
			public boolean isProtected(int itemId)
			{
				return itemId == 101;
			}
		};
		final Map<Integer, Long> held = Map.of(100, 3L, 101, 1L, 102, 1L, 57, 10L);
		final Map<Integer, Long> chosen = Crystallizer.choose(held, Map.of(100, 1L), 2, items, id -> 30_000L, crystal -> 325L);
		check("it breaks down what it does not keep, never a protected piece or junk", chosen.equals(Map.of(100, 2L)));
		check("only above its grade it stops", Crystallizer.choose(held, Map.of(), 1, items, id -> 0L, crystal -> 325L).equals(Map.of(100, 3L)));
		check("never when the piece is worth more as it is", Crystallizer.choose(held, Map.of(), 5, items, id -> 32_500L, crystal -> 325L).isEmpty() && !Crystallizer.worthIt(new Crystallizer.Yield(1, 100), 32_500L, 325L) && Crystallizer.worthIt(new Crystallizer.Yield(1, 100), 32_499L, 325L));
		check("the crystals they make", Crystallizer.crystals(Map.of(100, 2L, 102, 1L), items).equals(Map.of(1458, 200L, 1459, 50L)));

		// Shots from its own crystals: those crafts cost only the ore, and with the fallback off it makes no more than they cover.
		final ShotCrafting.Recipe ssD = ShotCrafting.byShot(1463);
		final ShotCrafting.Prices prices = ShotCrafting.Prices.standard();
		final Map<Integer, Double> wanted = Map.of(1463, 1000.0);
		final MerchantPlanner.Plan mixed = MerchantPlanner.decide(ShotCrafting.bit(ssD), 45, wanted, Map.of(), 2.0, 100L, 10_000_000L, prices, Map.of(1458, 5L), true);
		check("its own crystals go in first and cost nothing", (mixed.crafts() == 13L) && (mixed.ownCrystals() == 5L) && (mixed.cost() == ((5L * 825L) + (8L * 1421L))) && (mixed.crystalItem() == 1458));
		final MerchantPlanner.Plan own = MerchantPlanner.decide(ShotCrafting.bit(ssD), 45, wanted, Map.of(), 2.0, 100L, 10_000_000L, prices, Map.of(1458, 5L), false);
		check("without the fallback it crafts only what its crystals cover", (own.crafts() == 5L) && (own.ownCrystals() == 5L) && (own.cost() == (5L * 825L)));
		check("and nothing without crystals", MerchantPlanner.decide(ShotCrafting.bit(ssD), 45, wanted, Map.of(), 2.0, 100L, 10_000_000L, prices, Map.of(), false) == null);
		// The town's stock between its own crystals and the fixed price: hunters' crystals are bought first, paid to them.
		final MerchantPlanner.Plan stocked = MerchantPlanner.decide(ShotCrafting.bit(ssD), 45, wanted, Map.of(), 2.0, 100L, 10_000_000L, prices, Map.of(1458, 5L), Map.of(1458, 4L), Map.of(1458, 650L), true);
		check("the stock's crystals go in after its own and before the fixed price", (stocked.crafts() == 13L) && (stocked.ownCrystals() == 5L) && (stocked.stockCrystals() == 4L) && (stocked.cost() == ((9L * 825L) + (4L * 1421L))));
		final MerchantPlanner.Plan stockOnly = MerchantPlanner.decide(ShotCrafting.bit(ssD), 45, wanted, Map.of(), 2.0, 100L, 10_000_000L, prices, Map.of(), Map.of(1458, 20L), Map.of(1458, 650L), false);
		check("without the fallback the stock still feeds it", (stockOnly.crafts() == 13L) && (stockOnly.stockCrystals() == 13L) && (stockOnly.cost() == (13L * 825L)));
		check("a stock it cannot pay for is left alone", MerchantPlanner.decide(ShotCrafting.bit(ssD), 45, wanted, Map.of(), 2.0, 100L, 1000L, prices, Map.of(), Map.of(1458, 20L), Map.of(1458, 650L), false) == null);
		check("a stock with no price is left alone", MerchantPlanner.decide(ShotCrafting.bit(ssD), 45, wanted, Map.of(), 2.0, 100L, 10_000_000L, prices, Map.of(), Map.of(1458, 20L), Map.of(), false) == null);
	}

	static void testRecipeGoals()
	{
		final List<RecipeGoals.Goal> goals = RecipeGoals.parse(List.of("# note", "2287\tC\t2\tGiran\t# Samurai Longsword", "1805 C 1 Giran", "1804\tD\t1\tGludio", "bad line", "99 X 1 Giran"));
		check("recipe goals read, tier first then grade", (goals.size() == 3) && (goals.get(0).recipeItemId() == 1804) && (goals.get(1).recipeItemId() == 1805) && (goals.get(2).recipeItemId() == 2287) && (goals.get(1).gradeLevel() == 40) && (goals.get(1).nextGradeLevel() == 52));
		final RecipeGoals.Params params = new RecipeGoals.Params(true, 5, 3);
		// Three bots at 41-43 are in C (40-51): the C goals go up; none is in D's window (15-39), so the D one stays down.
		final int[] levels = { 41, 42, 43, 60 };
		final List<RecipeGoals.Goal> up = RecipeGoals.active(goals, params, levels, id -> false);
		check("a goal goes up once enough bots near its grade", (up.size() == 2) && up.stream().allMatch(g -> g.grade() == 1));
		check("bots past the grade do not count", RecipeGoals.active(goals, params, new int[] { 52, 55, 60 }, id -> false).isEmpty());
		check("bots a few levels short of a grade count toward it", RecipeGoals.active(goals, params, new int[] { 35, 36, 37 }, id -> false).stream().anyMatch(g -> g.recipeItemId() == 1805));
		check("a recipe someone holds is not wanted", RecipeGoals.active(goals, params, levels, id -> id == 1805).stream().noneMatch(g -> g.recipeItemId() == 1805));
		check("goals off: none", RecipeGoals.active(goals, new RecipeGoals.Params(false, 5, 3), levels, id -> false).isEmpty());
		// A weaker weapon of a type is wanted only while nothing better of its group is held.
		final List<RecipeGoals.Goal> swords = RecipeGoals.parse(List.of("2353 C 2 Giran C-SWORD/100", "2327 C 3 Giran C-SWORD/89", "2299 C 3 Giran C-BLUNT/90"));
		check("group and rank read", (swords.get(1).group() != null) && swords.get(1).group().equals("C-SWORD") && (swords.get(1).rank() == 89) && (swords.get(0).rank() == 100));
		check("nothing held: every sword goal is up", RecipeGoals.active(swords, params, levels, id -> false).size() == 3);
		final List<RecipeGoals.Goal> afterTop = RecipeGoals.active(swords, params, levels, id -> id == 2353);
		check("the best sword held: the weaker one goes down, another type stays", (afterTop.size() == 1) && (afterTop.get(0).recipeItemId() == 2299));
		check("a weaker one held keeps the best wanted", RecipeGoals.active(swords, params, levels, id -> id == 2327).stream().anyMatch(g -> g.recipeItemId() == 2353));
	}

	/** A crafter on a town visit breaks down the gear worth more as crystals, keeps the protected piece, and sells the rest. */
	static void testCrystallizePass() throws Exception
	{
		final ColdLife.Context base = storageContext(20, null);
		final ColdLife.Storage plain = base.storage();
		final ColdLife.Storage storage = new ColdLife.Storage()
		{
			@Override
			public BotItems.Catalog catalog()
			{
				return new BotItems.Catalog()
				{
					@Override
					public long vendorPrice(int itemId)
					{
						return (itemId == 1458) ? 325L : plain.catalog().vendorPrice(itemId);
					}

					@Override
					public boolean stackable(int itemId)
					{
						return plain.catalog().stackable(itemId);
					}
				};
			}

			@Override
			public int carryLimit(ColdBot bot)
			{
				return plain.carryLimit(bot);
			}

			@Override
			public int warehouseLimit(ColdBot bot)
			{
				return plain.warehouseLimit(bot);
			}

			@Override
			public String name(int itemId)
			{
				return (itemId == 1458) ? "Crystal: D-Grade" : plain.name(itemId);
			}

			@Override
			public int futureGearLevels()
			{
				return 0;
			}

			@Override
			public Crystallizer.Items crystalItems()
			{
				return new Crystallizer.Items()
				{
					@Override
					public Crystallizer.Yield yield(int itemId)
					{
						return ((itemId == 12) || (itemId == 50)) ? new Crystallizer.Yield(1, 10) : null;
					}

					@Override
					public boolean isProtected(int itemId)
					{
						return itemId == 50;
					}
				};
			}

			@Override
			public long crystalKeep()
			{
				return 4L;
			}
		};
		final ColdLife.Context context = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), base.gear(), base.combat(), null, storage);
		final ZoneCatalog.Town alpha = context.catalog().town("Alpha");

		// The Bow sells for 2,000 but makes 10 crystals worth 3,250: broken down. The Helmet (50) is protected: sold as it is.
		final ColdBot crafter = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
		crafter.setClassId(56);
		crafter.getItems().takeIn(12, 1L);
		crafter.getItems().takeIn(50, 1L);
		final List<DecisionLog.Event> log = new ArrayList<>();
		final long paid = ColdLife.sellItems(crafter, alpha, context, log);
		check("a crafter crystallizes what is worth more as crystals", log.stream().anyMatch(e -> e.text().equals("Crystallized Bow into 10 Crystal: D-Grade: worth more as crystals than sold as they are")));
		check("keeps the crystals it can use and sells the rest, the protected piece as it is", (crafter.getItems().held().getOrDefault(1458, 0L) == 4L) && !crafter.getItems().held().containsKey(12) && !crafter.getItems().held().containsKey(50) && (paid == ((6L * 325L) + 750L)));

		// A hunter of another class never crystallizes.
		final ColdBot hunter = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
		hunter.setClassId(53);
		hunter.getItems().takeIn(12, 1L);
		final long sold = ColdLife.sellItems(hunter, alpha, context, new ArrayList<>());
		check("other classes sell the piece as it is", (sold == 2000L) && hunter.getItems().held().isEmpty());
	}

	static void testCrafters()
	{
		final Crafters.Weights even = Crafters.Weights.defaults();
		check("only the Artisan line crafts", (Crafters.tradeOf(53, 1L, false, even) == null) && (Crafters.tradeOf(56, 1L, false, even) != null) && (Crafters.tradeOf(57, 1L, false, even) != null) && (Crafters.tradeOf(118, 1L, false, even) != null));
		check("Sateya makes both", Crafters.tradeOf(57, 1L, true, Crafters.Weights.parse("shots:1,gear:0,both:0")) == Crafters.Trade.BOTH);
		check("a crafter keeps its trade", Crafters.tradeOf(56, 4242L, false, even) == Crafters.tradeOf(57, 4242L, false, even));
		final Map<Crafters.Trade, Integer> picks = new HashMap<>();
		for (long id = 1; id <= 3000; id++)
		{
			picks.merge(Crafters.tradeOf(56, id, false, even), 1, Integer::sum);
		}
		check("even weights share the trades out", (picks.getOrDefault(Crafters.Trade.SHOTS, 0) > 850) && (picks.getOrDefault(Crafters.Trade.GEAR, 0) > 850) && (picks.getOrDefault(Crafters.Trade.BOTH, 0) > 850));
		boolean onlyGear = true;
		for (long id = 1; id <= 500; id++)
		{
			onlyGear &= Crafters.tradeOf(56, id, false, Crafters.Weights.parse("shots:0, gear:2, both:0")) == Crafters.Trade.GEAR;
		}
		check("a weight of 0 means nobody picks that trade", onlyGear);
		check("an unreadable part keeps its default", Crafters.Weights.parse("shots:x,gear").equals(Crafters.Weights.defaults()));
		check("what each trade makes", Crafters.Trade.SHOTS.shots() && !Crafters.Trade.SHOTS.gear() && Crafters.Trade.GEAR.gear() && !Crafters.Trade.GEAR.shots() && Crafters.Trade.BOTH.shots() && Crafters.Trade.BOTH.gear());
	}

	/** A bot of a class that trains dual swords (a Duelist): only such a class has duals made, by the class table. */
	static ColdBot duelist(int level, String zone, long adena, long potions, long escapes, int x)
	{
		final ColdBot bot = bot(level, zone, adena, potions, escapes, x);
		bot.setClassId(88);
		return bot;
	}

	/** A dual wielder has the blacksmith make its dual: a sword from its bag, one bought, its own crystals then the stock's, and the fee. */
	static void testDualSmithing() throws Exception
	{
		final ColdLife.Context base = storageContext(20, null);
		final LivingGear.Piece dual = weapon(61, "Sword of D*Sword of D", 1, "DUAL", false, true, 90, 40, 30_000);
		final LivingGear.Piece mammonDual = weapon(62, "Mammon Pair", 1, "DUAL", false, true, 95, 40, 30_000);
		final LivingGear.Fit dualFit = new LivingGear.Fit("LIGHT", Set.of("DUAL"), false, false, 0);
		final LivingGear.Smithing smithing = new LivingGear.Smithing(61, List.of(13, 13), Map.of(1458, 10L), 5000L, 0L, 0);
		final LivingGear.Smithing mammon = new LivingGear.Smithing(62, List.of(13, 13), Map.of(), 0L, 1000L, 1);
		final ColdLife.GearShop shop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return id -> (id == 61) ? dual : (id == 62) ? mammonDual : PIECES.get(id);
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return dualFit;
			}

			@Override
			public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
			{
				return List.of(new LivingGear.Offer(PIECES.get(13), 50_000L, true));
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
			public List<LivingGear.Smithing> smithings()
			{
				return List.of(smithing, mammon);
			}
		};
		final ColdLife.Storage plain = base.storage();
		final long[] stock = {6L};
		final long[] betaStock = {-1L}; // Beta's own stock of the crystals, or -1 for the same as every town's
		final ColdLife.Storage storage = new ColdLife.Storage()
		{
			@Override
			public BotItems.Catalog catalog()
			{
				return plain.catalog();
			}

			@Override
			public int carryLimit(ColdBot bot)
			{
				return plain.carryLimit(bot);
			}

			@Override
			public int warehouseLimit(ColdBot bot)
			{
				return plain.warehouseLimit(bot);
			}

			@Override
			public String name(int itemId)
			{
				return plain.name(itemId);
			}

			@Override
			public int futureGearLevels()
			{
				return 0;
			}

			@Override
			public long stockFor(String town, int itemId)
			{
				return (itemId != 1458) ? 0L : ("Beta".equals(town) && (betaStock[0] >= 0L)) ? betaStock[0] : stock[0];
			}

			@Override
			public long stockPrice(int itemId)
			{
				return (itemId == 1458) ? 300L : 0L;
			}

			@Override
			public long buyStock(ColdBot bot, String town, int itemId, long count)
			{
				final long n = Math.min(count, stockFor(town, itemId));
				stock[0] -= n;
				bot.setAdena(bot.getAdena() - (n * 300L));
				bot.getItems().takeIn(itemId, n);
				return n;
			}
		};
		final ColdLife.Context context = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), shop, base.combat(), null, storage);
		final ZoneCatalog.Town alpha = context.catalog().town("Alpha");
		final ColdBot bot = duelist(45, "Hunt", 500_000L, 10L, 2L, 5000);
		bot.setGear("weapon:10,chest:20,legs:21");
		bot.getItems().takeIn(13, 1L);
		bot.getItems().takeIn(1458, 4L);

		final ColdLife.SmithPlan plan = ColdLife.smithPlan(bot, alpha, context, smithing, true);
		check("one sword from its bag, one bought, its 4 crystals then 6 from the stock, and the fee (" + ((plan == null) ? "none" : plan.price()) + ")", (plan != null) && plan.fromBag().equals(List.of(13)) && (plan.bought().size() == 1) && plan.stock().equals(Map.of(1458, 6L)) && (plan.price() == (5000L + 50_000L + (6L * 300L))));
		final boolean[] strictDesk = {false};
		ColdLife.setSevenSigns(() -> signs(SevenSignsRules.PERIOD_COMPETITION, 0, 0, 0));
		ColdLife.setMammonDesk(new ColdLife.MammonDesk()
		{
			@Override
			public ZoneCatalog.Point blacksmith()
			{
				return new ZoneCatalog.Point(52000, 0, -5000);
			}

			@Override
			public ZoneCatalog.Point merchant()
			{
				return null;
			}

			@Override
			public boolean strict()
			{
				return strictDesk[0];
			}
		});
		try
		{
			check("a dual of Mammon's is neither made nor wished for before it holds his Ancient Adena", (ColdLife.smithPlan(bot, alpha, context, mammon, true) == null) && (ColdLife.smithPlan(bot, alpha, context, mammon, false) == null));
			bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 1000L);
			final ColdLife.SmithPlan atMammon = ColdLife.smithPlan(bot, alpha, context, mammon, true);
			check("with the Ancient Adena Mammon's exchange is open, the stamp at its 500,000 adena stand-in", (atMammon != null) && (atMammon.price() == (50_000L + 500_000L)));
			strictDesk[0] = true; // strict rules, no winner: he talks to nobody
			check("with strict rules and the wrong side Mammon's dual is closed to it", (ColdLife.smithPlan(bot, alpha, context, mammon, true) == null) && ColdLife.smithOffers(bot, alpha, context, dualFit, true).stream().noneMatch(o -> o.piece().itemId() == 62));
			strictDesk[0] = false;
			final long id = bot.getId();
			bot.setId(-id);
			check("a player's character on autopilot never has Mammon's dual made", ColdLife.smithPlan(bot, alpha, context, mammon, true) == null);
			bot.setId(id);
			bot.getItems().remove(SevenSignsRules.ANCIENT_ADENA, 1000L);
		}
		finally
		{
			ColdLife.setMammonDesk(null);
			ColdLife.setSevenSigns(null);
		}
		bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 1000L);
		check("with no Blacksmith of Mammon spawned his dual is closed", ColdLife.smithPlan(bot, alpha, context, mammon, true) == null);
		bot.getItems().remove(SevenSignsRules.ANCIENT_ADENA, 1000L);
		check("only the duals it can have made now are offered", ColdLife.smithOffers(bot, alpha, context, dualFit, true).stream().map(o -> o.piece().itemId()).toList().equals(List.of(61)));
		check("it keeps the sword and the crystals for the blacksmith", (ColdLife.keep(bot, context).getOrDefault(13, 0L) == 1L) && (ColdLife.keep(bot, context).getOrDefault(1458, 0L) == 4L));
		check("a bot that does not wield duals is offered none", ColdLife.smithOffers(bot(45, "Hunt", 500_000L, 10L, 2L, 5000), alpha, context, dualFit, true).isEmpty()); // a class whose row trains no DUAL, though the shop's fit lists it

		final List<DecisionLog.Event> events = new ArrayList<>();
		final Map<LivingGear.Slot, Integer> gear = LivingGear.decode(bot.getGear());
		check("it has the dual made", ColdLife.smithDual(bot, alpha, context, gear, dualFit, 1_000_000L, events));
		check("and wears it; the swords and crystals are gone and its old weapon is in its bag", (LivingGear.decode(bot.getGear()).get(LivingGear.Slot.WEAPON) == 61) && (bot.getItems().held().getOrDefault(13, 0L) == 0L) && (bot.getItems().held().getOrDefault(1458, 0L) == 0L) && (bot.getItems().held().getOrDefault(10, 0L) == 1L));
		check("it paid the sword, the stock's crystals and the fee", (bot.getAdena() == (500_000L - 56_800L)) && (stock[0] == 0L));
		check("the log says the blacksmith made it", events.stream().anyMatch(e -> e.text().contains("blacksmith in Alpha make Sword of D*Sword of D")));

		final ColdBot short_ = duelist(45, "Hunt", 500_000L, 10L, 2L, 5000);
		short_.setGear("weapon:10,chest:20,legs:21");
		check("with the stock out of crystals it waits", ColdLife.smithPlan(short_, alpha, context, smithing, true) == null);

		// Mammon open: a dual wielder keeps only the Ancient Adena of the Mammon dual it would have made, sells the rest, has it made, and the ledger shows it.
		final ColdBot rich = duelist(45, "Hunt", 2_000_000L, 10L, 2L, 5000);
		rich.setTown("Alpha");
		rich.setGear("weapon:10,chest:20,legs:21");
		rich.getItems().takeIn(13, 1L);
		rich.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
		check("with no Blacksmith of Mammon spawned it keeps no Ancient Adena for his dual", ColdLife.keep(rich, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
		ColdLife.setSevenSigns(() -> signs(SevenSignsRules.PERIOD_COMPETITION, 0, 0, 0));
		ColdLife.setMammonDesk(new ColdLife.MammonDesk()
		{
			@Override
			public ZoneCatalog.Point blacksmith()
			{
				return new ZoneCatalog.Point(52000, 0, -5000);
			}

			@Override
			public ZoneCatalog.Point merchant()
			{
				return null;
			}

			@Override
			public boolean strict()
			{
				return false;
			}
		});
		try
		{
			check("it keeps the 1,000 Ancient Adena of the Mammon dual it would have made, not all 5,000", ColdLife.keep(rich, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 1000L);
			final ColdBot saving = duelist(45, "Hunt", 2_000_000L, 10L, 2L, 5000);
			saving.setTown("Alpha");
			saving.setGear("weapon:10,chest:20,legs:21");
			saving.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 400L);
			check("short of his price it keeps all it has toward it (400)", ColdLife.keep(saving, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) >= 400L);
			final ColdBot poor = duelist(45, "Hunt", 1_000L, 10L, 2L, 5000);
			poor.setTown("Alpha");
			poor.setGear("weapon:10,chest:20,legs:21");
			poor.setIncomeRate(1.0); // what it saves up for a wish stays far below the 550,000 adena of the swords, fee and stamp
			poor.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
			check("short on adena for the dual's swords, fee and stamp, it keeps no Ancient Adena for it", ColdLife.keep(poor, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
			poor.setIncomeRate(0.0); // no income figure yet (a hot bot that never hunted cold): the wish rule has no limit, the dual saving goes by its adena now
			check("with no income figure and short on adena now, it keeps no Ancient Adena for the dual", ColdLife.keep(poor, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
			poor.setIncomeRate(1_000_000_000.0); // what it saves up for a wished piece covers the dual's adena
			check("with an income figure that saves up for the dual's adena, it keeps the 1,000 Ancient Adena", ColdLife.keep(poor, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 1000L);
			// The town blacksmith's dual to be had now (crystals in stock) and the planner's cheaper pick: the sale comes before the visit makes it, so
			// the Ancient Adena of Mammon's stays kept until it is made. Made and worn, Mammon's dual (95 P.Atk over its 90, now with both swords to buy) is
			// no upgrade any more: no longer needed, they sell. (Both are makeable here, and the weapon rules take the stronger, Mammon's.)
			final ColdBot cheaper = duelist(45, "Hunt", 2_000_000L, 10L, 2L, 5000);
			cheaper.setTown("Alpha");
			cheaper.setGear("weapon:10,chest:20,legs:21");
			cheaper.getItems().takeIn(13, 1L);
			cheaper.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
			stock[0] = 10L;
			final long cheaperKeeps = ColdLife.keep(cheaper, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L);
			final boolean mammonOffered = ColdLife.smithOffers(cheaper, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 62);
			final boolean cheaperMade = ColdLife.smithDual(cheaper, alpha, context, LivingGear.decode(cheaper.getGear()), dualFit, Math.max(0L, 2_000_000L), new ArrayList<>());
			final long cheaperKeepsAfter = ColdLife.keep(cheaper, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L);
			check("the town dual makeable but Mammon's the stronger one (the weapon rules take the strongest it can afford), it keeps the 1,000 Ancient Adena of Mammon's until it is made; made, it sells them (" + cheaperKeeps + ", " + cheaperKeepsAfter + ", made " + cheaper.getGear() + ")", cheaperMade && (LivingGear.decode(cheaper.getGear()).get(LivingGear.Slot.WEAPON) == 62) && (cheaperKeeps == 1000L) && mammonOffered && (cheaperKeepsAfter == 0L));
			stock[0] = 0L;
			// The town dual looks makeable at the sale, but its town visit never reaches the smith (shopGear does not run) and another bot buys the
			// crystals: it still holds Mammon's Ancient Adena, so its next visit has his dual made rather than leaving it with neither.
			final ColdBot skipped = duelist(45, "Hunt", 2_000_000L, 10L, 2L, 5000);
			skipped.setTown("Alpha");
			skipped.setGear("weapon:10,chest:20,legs:21");
			skipped.getItems().takeIn(13, 1L);
			skipped.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
			stock[0] = 10L;
			final boolean skippedMakeable = ColdLife.smithOffers(skipped, alpha, context, dualFit, true).stream().anyMatch(o -> o.piece().itemId() == 61);
			final long skippedKeeps = ColdLife.keep(skipped, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L);
			skipped.getItems().remove(SevenSignsRules.ANCIENT_ADENA, 5000L - skippedKeeps); // the sale; no smithDual this visit
			stock[0] = 0L; // another bot bought the crystals
			final boolean skippedMammon = ColdLife.smithDual(skipped, alpha, context, LivingGear.decode(skipped.getGear()), dualFit, 2_000_000L, new ArrayList<>()) && (LivingGear.decode(skipped.getGear()).get(LivingGear.Slot.WEAPON) == 62);
			check("the town dual makeable at the sale but not made on that visit: it keeps the 1,000 Ancient Adena and has Mammon's made next (" + skippedKeeps + ")", skippedMakeable && (skippedKeeps == 1000L) && skippedMammon);
			// A town dual better than Mammon's: kept for Mammon's while it is not made; once it is made and worn, Mammon's is no upgrade and it sells.
			final LivingGear.Piece betterDual = weapon(63, "Sword of B*Sword of B", 1, "DUAL", false, true, 100, 40, 30_000);
			final LivingGear.Smithing betterSmithing = new LivingGear.Smithing(63, List.of(13, 13), Map.of(1458, 10L), 5000L, 0L, 0);
			final ColdLife.GearShop betterShop = new ColdLife.GearShop()
			{
				@Override
				public LivingGear.Items items()
				{
					return id -> (id == 63) ? betterDual : shop.items().piece(id);
				}

				@Override
				public LivingGear.Fit fit(int classId)
				{
					return dualFit;
				}

				@Override
				public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
				{
					return shop.offers(town);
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
				public List<LivingGear.Smithing> smithings()
				{
					return List.of(betterSmithing, mammon);
				}
			};
			final ColdLife.Context betterContext = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), betterShop, base.combat(), null, storage);
			final ColdBot better = duelist(45, "Hunt", 2_000_000L, 10L, 2L, 5000);
			better.setTown("Alpha");
			better.setGear("weapon:10,chest:20,legs:21");
			better.getItems().takeIn(13, 1L);
			better.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
			stock[0] = 10L;
			final long betterKeeps = ColdLife.keep(better, betterContext).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L);
			final boolean betterMade = ColdLife.smithDual(better, alpha, betterContext, LivingGear.decode(better.getGear()), dualFit, 2_000_000L, new ArrayList<>()) && (LivingGear.decode(better.getGear()).get(LivingGear.Slot.WEAPON) == 63);
			final long betterKeepsAfter = ColdLife.keep(better, betterContext).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L);
			stock[0] = 0L;
			check("a better town dual: Mammon's Ancient Adena kept until it is made, sold once it is worn (" + betterKeeps + ", " + betterKeepsAfter + ")", betterMade && (betterKeeps == 1000L) && (betterKeepsAfter == 0L));
			// The town blacksmith's crystals are out of stock (the stock's price stays, as in production, so it is still a wish): it is not the pick
			// over Mammon's, whose Ancient Adena is kept.
			final ColdBot outOfStock = duelist(45, "Hunt", 2_000_000L, 10L, 2L, 5000);
			outOfStock.setTown("Alpha");
			outOfStock.setGear("weapon:10,chest:20,legs:21");
			outOfStock.getItems().takeIn(13, 1L);
			outOfStock.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
			check("with the town dual's crystals out of stock (still a wish at the stock's price), it keeps the 1,000 Ancient Adena of Mammon's", (ColdLife.smithPlan(outOfStock, alpha, context, smithing, false) != null) && (ColdLife.keep(outOfStock, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 1000L));
			// The wish agrees with the keep: out of stock, the town dual is not wished for, Mammon's is (smithDual could make only his).
			final List<Integer> wishedDuals = ColdLife.smithOffers(outOfStock, alpha, context, dualFit, false).stream().map(o -> o.piece().itemId()).toList();
			check("with the town dual's crystals out of stock, the wish offers Mammon's dual, not the town one (" + wishedDuals + ")", wishedDuals.equals(List.of(62)));
			// A town dual it already wishes for stays its wish while the crystals are out, so its order and reserve do not churn with the stock.
			final ColdBot wisher = duelist(45, "Hunt", 10_000L, 10L, 2L, 5000);
			wisher.setTown("Alpha");
			wisher.setGear("weapon:10,chest:20,legs:21");
			wisher.setIncomeRate(1_000_000_000.0);
			wisher.getItems().takeIn(13, 1L);
			stock[0] = 10L;
			final String inStockKey = ColdLife.needsOf(wisher, alpha, context, 0L).gearErrand()[2];
			stock[0] = 0L;
			final String outOfStockKey = ColdLife.needsOf(wisher, alpha, context, 0L).gearErrand()[2];
			final boolean stillWished = ColdLife.smithOffers(wisher, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			check("a town dual wished while in stock stays wished out of stock (" + inStockKey + ", " + outOfStockKey + ")", "gear-61".equals(inStockKey) && "gear-61".equals(outOfStockKey) && stillWished && wisher.isWishedDual(61) && (wisher.getWishedDual(ColdLife.WISH_SAVE) == 61));
			// The wish is saved with the bot: reloaded while the crystals are still out, it still wishes for the town dual. A row from before the field has
			// no wished dual, so out of stock it is no new wish there.
			final ColdBot reloaded = duelist(45, "Hunt", 10_000L, 10L, 2L, 5000);
			reloaded.setTown("Alpha");
			reloaded.setGear("weapon:10,chest:20,legs:21");
			reloaded.setIncomeRate(1_000_000_000.0);
			reloaded.getItems().takeIn(13, 1L);
			final String savedStats = wisher.getStatsJson();
			reloaded.setStatsJson(savedStats);
			final String reloadedKey = ColdLife.needsOf(reloaded, alpha, context, 0L).gearErrand()[2];
			final boolean reloadedWished = ColdLife.smithOffers(reloaded, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			final ColdBot olderRow = duelist(45, "Hunt", 10_000L, 10L, 2L, 5000);
			olderRow.setTown("Alpha");
			olderRow.setGear("weapon:10,chest:20,legs:21");
			olderRow.getItems().takeIn(13, 1L);
			olderRow.setStatsJson(savedStats.replaceAll(",\"wishedDuals\":\\{[^}]*\\}", ""));
			final boolean olderWished = ColdLife.smithOffers(olderRow, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			check("the wished town dual is saved: reloaded out of stock it stays wished, a row without it does not wish it (" + reloadedKey + ", " + savedStats + ")", savedStats.contains("\"wishedDuals\":{\"save\":61}") && "gear-61".equals(reloadedKey) && reloadedWished && reloaded.isWishedDual(61) && !olderWished && !olderRow.isWishedDual(61));
			// The wish moves on (a better dual worn, so the town one is no upgrade): the note clears, and out of stock the town dual is no wish again.
			reloaded.setGear("weapon:62,chest:20,legs:21");
			final boolean stillNotedOnlyWorn = reloaded.isWishedDual(61); // 62 worn, not 61: only the next look clears it
			final String movedKey = ColdLife.needsOf(reloaded, alpha, context, 0L).gearErrand()[2];
			final boolean movedWished = ColdLife.smithOffers(reloaded, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			check("the wish moved on from the town dual: its note clears and out of stock it is no wish (" + movedKey + ")", stillNotedOnlyWorn && !"gear-61".equals(movedKey) && !reloaded.isWishedDual(61) && !movedWished && !reloaded.getStatsJson().contains("wishedDuals"));
			// The wished dual worn (made, or worn hot): no wish any more.
			wisher.setGear("weapon:61,chest:20,legs:21");
			check("a wished town dual it wears is no wish any more", !wisher.isWishedDual(61) && !wisher.getStatsJson().contains("wishedDuals"));
			// The out-of-stock pass is bounded by its gear horizon (GEAR_HORIZON_MAX here: no combat model), counted in the time between cold looks
			// (each gap at most twice GEAR_WISH_REFRESH_MS), ended when a look in its town finds it in stock, saved with the note, and past the horizon every
			// kind drops the dual until the stock is back.
			final long hourMs = 3_600_000L;
			final long capMs = 2L * ColdLife.GEAR_WISH_REFRESH_MS;
			final long horizonMs = (long) (ColdLife.GEAR_HORIZON_MAX * hourMs);
			final ColdBot waiter = duelist(45, "Hunt", 10_000L, 10L, 2L, 5000);
			waiter.setTown("Alpha");
			waiter.setGear("weapon:10,chest:20,legs:21");
			waiter.setIncomeRate(1_000_000_000.0);
			waiter.getItems().takeIn(13, 1L);
			stock[0] = 10L;
			final boolean waiterWished = "gear-61".equals(ColdLife.needsOf(waiter, alpha, context, 0L).gearErrand()[2]) && (waiter.getDualWait(61) == null);
			waiter.setWishedDual(ColdLife.WISH_ORDER, 61); // as wishFor notes it (the errand look below leaves the order note alone)
			stock[0] = 0L;
			final long firstOut = LivingClock.now();
			ColdLife.smithOffers(waiter, alpha, context, dualFit, false);
			final ColdBot.DualWait firstWait = waiter.getDualWait(61);
			check("the first look out of stock starts the wished dual's wait in its town (" + firstWait + ")", (context.combat() == null) && waiterWished && (firstWait != null) && "Alpha".equals(firstWait.town()) && (firstWait.waitedMs() == 0L) && (firstWait.lastLookMs() >= firstOut));
			// Within the horizon (waited all but a minute of it, last looked just now): the note and its wait stand.
			waiter.setDualWait(61, new ColdBot.DualWait("Alpha", horizonMs - 60_000L, LivingClock.now()));
			final String withinKey = ColdLife.needsOf(waiter, alpha, context, 0L).gearErrand()[2];
			final boolean withinWished = ColdLife.smithOffers(waiter, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			final long withinWaited = (waiter.getDualWait(61) == null) ? -1L : waiter.getDualWait(61).waitedMs();
			check("out of stock within its gear horizon, the dual stays wished (save and order) and keeps its wait (" + withinKey + ", " + withinWaited + ")", "gear-61".equals(withinKey) && withinWished && (withinWaited >= (horizonMs - 60_000L)) && (withinWaited < horizonMs) && (waiter.getWishedDual(ColdLife.WISH_SAVE) == 61) && (waiter.getWishedDual(ColdLife.WISH_ORDER) == 61));
			// A long gap since the last look (a server restart, or a day spent hot, where no cold look runs) adds two refresh gaps at most: with
			// a wall-clock start this wait would be past the horizon and the dual dropped at once.
			final long gapLook = LivingClock.now();
			waiter.setDualWait(61, new ColdBot.DualWait("Alpha", 0L, gapLook - horizonMs - (100L * hourMs)));
			final boolean gapWished = ColdLife.smithOffers(waiter, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			final ColdBot.DualWait gapWait = waiter.getDualWait(61);
			check("a gap of 300 hours since the last cold look adds at most two refresh gaps (" + gapWait + ")", gapWished && waiter.isWishedDual(61) && (gapWait != null) && (gapWait.waitedMs() == capMs) && (gapWait.lastLookMs() >= gapLook));
			// refreshWish looks once 20 minutes or more have passed, so real gaps run just over 20 minutes: gaps of 40 minutes count in full and the
			// horizon is reached in about horizon/40 minutes of looks, not twice as many.
			final long fortyMs = 40L * 60_000L;
			final ColdBot gapper = duelist(45, "Hunt", 10_000L, 10L, 2L, 5000);
			gapper.setTown("Alpha");
			gapper.setGear("weapon:10,chest:20,legs:21");
			gapper.getItems().takeIn(13, 1L);
			gapper.setWishedDual(ColdLife.WISH_SAVE, 61);
			int fortyLooks = 0;
			while (gapper.isWishedDual(61) && (fortyLooks < 5000))
			{
				final ColdBot.DualWait held = gapper.getDualWait(61);
				if (held != null)
				{
					gapper.setDualWait(61, new ColdBot.DualWait(held.town(), held.waitedMs(), LivingClock.now() - fortyMs)); // its last look was 40 minutes ago
				}
				ColdLife.smithOffers(gapper, alpha, context, dualFit, false);
				fortyLooks++;
			}
			final long fortyGaps = horizonMs / fortyMs;
			check("looks 40 minutes apart reach the horizon in about horizon/40 looks (" + fortyLooks + " looks, " + fortyGaps + " gaps)", !gapper.isWishedDual(61) && (fortyLooks >= fortyGaps) && (fortyLooks <= (fortyGaps + 2)));
			// A look where no shop or crafter offers a sword for it (no plan) says nothing of the stock: the wait stands as it is, no time added and
			// not ended, so the next look out of stock adds to it instead of starting it anew.
			final ColdLife.GearShop noSwords = new ColdLife.GearShop()
			{
				@Override
				public LivingGear.Items items()
				{
					return shop.items();
				}

				@Override
				public LivingGear.Fit fit(int classId)
				{
					return dualFit;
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
				public List<LivingGear.Smithing> smithings()
				{
					return shop.smithings();
				}
			};
			final ColdLife.Context noSwordsContext = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), noSwords, base.combat(), null, storage);
			final ColdBot planless = duelist(45, "Hunt", 10_000L, 10L, 2L, 5000);
			planless.setTown("Alpha");
			planless.setGear("weapon:10,chest:20,legs:21");
			planless.getItems().takeIn(13, 1L);
			planless.setWishedDual(ColdLife.WISH_SAVE, 61);
			final ColdBot.DualWait planlessWait = new ColdBot.DualWait("Alpha", 5L * hourMs, LivingClock.now() - (10L * 60_000L));
			planless.setDualWait(61, planlessWait);
			final boolean planlessNone = ColdLife.smithPlan(planless, alpha, noSwordsContext, smithing, false) == null;
			ColdLife.smithOffers(planless, alpha, noSwordsContext, dualFit, false);
			final ColdBot.DualWait afterNoPlan = planless.getDualWait(61);
			ColdLife.smithOffers(planless, alpha, context, dualFit, false);
			final ColdBot.DualWait afterNextOut = planless.getDualWait(61);
			check("a look with no plan leaves the wait as it is, and the next look out of stock adds to it (" + afterNoPlan + ", " + afterNextOut + ")", planlessNone && planlessWait.equals(afterNoPlan) && planless.isWishedDual(61) && (afterNextOut != null) && (afterNextOut.waitedMs() >= ((5L * hourMs) + (10L * 60_000L))));
			// No plan across looks: the dual is no longer on offer, so the next full gear look (gearErrand) names no dual and it drops out of the
			// wish, its wait with it.
			ColdLife.smithOffers(planless, alpha, noSwordsContext, dualFit, false);
			final boolean planlessStillWished = planless.isWishedDual(61) && (planless.getDualWait(61) != null);
			final String planlessKey = ColdLife.needsOf(planless, alpha, noSwordsContext, 0L).gearErrand()[2];
			check("a wished dual with no plan across looks drops out of the wish and its wait at the next full gear look (" + planlessKey + ", " + planless.getStatsJson() + ")", planlessStillWished && !"gear-61".equals(planlessKey) && !planless.isWishedDual(61) && (planless.getDualWait(61) == null) && !planless.getStatsJson().contains("dualWaits"));
			// Steady looks every 10 minutes count in full and reach the horizon: the next look drops it.
			final long steadyStart = LivingClock.now() - horizonMs - (20L * 60_000L);
			waiter.setDualWait(61, null);
			long steadyWaited = -1L;
			for (long t = steadyStart; t <= (steadyStart + horizonMs + (10L * 60_000L)); t += 10L * 60_000L)
			{
				steadyWaited = waiter.waitOutOfStock(61, "Alpha", t, capMs);
			}
			final boolean steadyNoted = waiter.isWishedDual(61);
			final String steadyStats = waiter.getStatsJson();
			final boolean steadyOffered = ColdLife.smithOffers(waiter, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			check("steady looks 10 minutes apart add up to the horizon, and the next look drops the dual (" + steadyWaited + ")", (steadyWaited == (horizonMs + (10L * 60_000L))) && steadyNoted && !steadyOffered && !waiter.isWishedDual(61) && (waiter.getDualWait(61) == null));
			// Saved and reloaded, the wait stands; a row from before it (with the old start time, or nothing) starts the wait again on its next look.
			final ColdBot saver = duelist(45, "Hunt", 10_000L, 10L, 2L, 5000);
			saver.setWishedDual(ColdLife.WISH_SAVE, 61);
			saver.setDualWait(61, new ColdBot.DualWait("Alpha", 5L * hourMs, 1234L));
			final String saverStats = saver.getStatsJson();
			final ColdBot saverReloaded = duelist(45, "Hunt", 10_000L, 10L, 2L, 5000);
			saverReloaded.setStatsJson(saverStats);
			final ColdBot saverOlder = duelist(45, "Hunt", 10_000L, 10L, 2L, 5000);
			saverOlder.setStatsJson(saverStats.replaceAll(",\"dualWaits\":\\{.*?\\}\\}", ",\"dualOutSince\":{\"61\":1234}"));
			check("the wait is saved with the note and reloaded; an older row with only a start time has none (" + saverStats + ")", saverStats.contains("\"dualWaits\":{\"61\":{\"town\":\"Alpha\",\"waited\":" + (5L * hourMs) + ",\"at\":1234}}") && new ColdBot.DualWait("Alpha", 5L * hourMs, 1234L).equals(saverReloaded.getDualWait(61)) && saverReloaded.isWishedDual(61) && saverOlder.isWishedDual(61) && (saverOlder.getDualWait(61) == null) && !steadyStats.contains("dualOutSince"));
			// The stock comes back in its town: the wait ends; out again, it starts from nothing.
			waiter.setWishedDual(ColdLife.WISH_SAVE, 61);
			waiter.setDualWait(61, new ColdBot.DualWait("Alpha", 50L * hourMs, LivingClock.now()));
			stock[0] = 10L;
			ColdLife.smithOffers(waiter, alpha, context, dualFit, false);
			final ColdBot.DualWait restocked = waiter.getDualWait(61);
			stock[0] = 0L;
			ColdLife.smithOffers(waiter, alpha, context, dualFit, false);
			check("back in stock in its town the wait ends, and out again it starts anew (" + restocked + ", " + waiter.getDualWait(61) + ")", (restocked == null) && (waiter.getDualWait(61) != null) && (waiter.getDualWait(61).waitedMs() == 0L));
			// A look that does not find it out of stock in its town for another reason (no upgrade: a better dual worn) ends the wait too, so it does not
			// freeze there and fire on the first look out of stock after.
			waiter.setDualWait(61, new ColdBot.DualWait("Alpha", horizonMs - (5L * 60_000L), LivingClock.now() - (10L * 60_000L)));
			waiter.setGear("weapon:62,chest:20,legs:21");
			ColdLife.smithOffers(waiter, alpha, context, dualFit, false);
			final ColdBot.DualWait noUpgrade = waiter.getDualWait(61);
			waiter.setGear("weapon:10,chest:20,legs:21");
			final boolean backUpgrade = ColdLife.smithOffers(waiter, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			check("a wished dual that is no upgrade on a look ends its wait; an upgrade again, it waits anew (" + noUpgrade + ", " + waiter.getDualWait(61) + ")", (noUpgrade == null) && waiter.isWishedDual(61) && backUpgrade && (waiter.getDualWait(61) != null) && (waiter.getDualWait(61).waitedMs() == 0L));
			// Stock is a town's: a look in another town that has it leaves the wait alone; one there without it adds to it and takes it over, and then a
			// look there with stock ends it.
			final ZoneCatalog.Town beta = context.catalog().town("Beta");
			waiter.setDualWait(61, new ColdBot.DualWait("Alpha", 10L * hourMs, LivingClock.now() - (5L * 60_000L)));
			betaStock[0] = 10L;
			ColdLife.smithOffers(waiter, beta, context, dualFit, false);
			final ColdBot.DualWait afterBetaStocked = waiter.getDualWait(61);
			ColdLife.smithOffers(waiter, alpha, context, dualFit, false);
			final ColdBot.DualWait afterAlpha = waiter.getDualWait(61);
			betaStock[0] = 0L;
			ColdLife.smithOffers(waiter, beta, context, dualFit, false);
			final ColdBot.DualWait afterBetaOut = waiter.getDualWait(61);
			betaStock[0] = 10L;
			ColdLife.smithOffers(waiter, beta, context, dualFit, false);
			final ColdBot.DualWait afterBetaBack = waiter.getDualWait(61);
			betaStock[0] = -1L;
			check("a look in a town with stock leaves another town's wait; out there it adds and takes it over, and back in stock there it ends (" + afterBetaStocked + ", " + afterAlpha + ", " + afterBetaOut + ", " + afterBetaBack + ")", (beta != null) && (afterBetaStocked != null) && "Alpha".equals(afterBetaStocked.town()) && (afterBetaStocked.waitedMs() == (10L * hourMs)) && (afterAlpha != null) && "Alpha".equals(afterAlpha.town()) && (afterAlpha.waitedMs() >= ((10L * hourMs) + (5L * 60_000L))) && (afterBetaOut != null) && "Beta".equals(afterBetaOut.town()) && (afterBetaOut.waitedMs() >= afterAlpha.waitedMs()) && (afterBetaBack == null) && waiter.isWishedDual(61));
			// Past the horizon: every kind drops it (save, order, grade), it is no wish, and the save errand moves on.
			waiter.setWishedDual(ColdLife.WISH_ORDER, 61);
			waiter.setWishedDual(ColdLife.WISH_GRADE, 61); // as nextGradeWish notes it near the next grade
			waiter.setDualWait(61, new ColdBot.DualWait("Alpha", horizonMs - 60_000L, LivingClock.now() - (2L * 60_000L)));
			final boolean pastOffered = ColdLife.smithOffers(waiter, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			check("out of stock past its gear horizon, one look drops the dual from every kind of wish (save, order, grade) and its wait", !pastOffered && (waiter.getWishedDual(ColdLife.WISH_SAVE) == 0) && (waiter.getWishedDual(ColdLife.WISH_ORDER) == 0) && (waiter.getWishedDual(ColdLife.WISH_GRADE) == 0) && (waiter.getDualWait(61) == null));
			final String pastKey = ColdLife.needsOf(waiter, alpha, context, 0L).gearErrand()[2];
			final boolean pastWished = ColdLife.smithOffers(waiter, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			check("dropped and still out of stock, the wish moves on and it is no new wish (" + pastKey + ", " + waiter.getStatsJson() + ")", !"gear-61".equals(pastKey) && !pastWished && !waiter.isWishedDual(61) && (waiter.getWishedDual(ColdLife.WISH_SAVE) == 0) && (waiter.getWishedDual(ColdLife.WISH_ORDER) == 0) && (waiter.getWishedDual(ColdLife.WISH_GRADE) == 0) && (waiter.getDualWait(61) == null) && !waiter.getStatsJson().contains("wishedDuals") && !waiter.getStatsJson().contains("dualWaits"));
			// Back in stock, it can be a wish again.
			stock[0] = 10L;
			final String backKey = ColdLife.needsOf(waiter, alpha, context, 0L).gearErrand()[2];
			stock[0] = 0L;
			check("a dropped dual back in stock can be wished again (" + backKey + ")", "gear-61".equals(backKey) && waiter.isWishedDual(61));
			// A real horizon (the zone model's experience an hour to the next grade, not the 200-hour cap) bounds the wait.
			final ZoneCombat horizonModel = ZoneCombat.parse(new java.io.StringReader(String.join("\n", "CURVE\tpatk_melee\t38\t112\t190\t236\t305\t342", "CURVE\tpatk_bow\t64\t191\t323\t400\t570\t581", "CURVE\tmatk_mage\t31\t79\t122\t145\t167\t193", "CURVE\tpdef_tank\t170\t400\t519\t666\t724\t885", "CURVE\tpdef_melee\t80\t238\t316\t428\t468\t572", "CURVE\tpdef_light\t116\t176\t245\t378\t395\t446", "CURVE\tpdef_robe\t91\t134\t191\t293\t328\t363", "CURVE\tmdef_heavy\t98\t168\t224\t276\t333\t333", "CURVE\tmdef_light\t98\t168\t224\t276\t346\t346", "CURVE\tmdef_robe\t98\t168\t224\t276\t333\t333", "ZONE\tNear Woods\t35\t45\t42\t1200\t180\t120\t400\t250\t30\t4\t100\t3940")), ZoneCombat.Params.defaults());
			final long horizonExp = 1_000_000L; // experience to each next level: the next grade (level 52) is some hours of hunting away
			horizonModel.setExpModel(level -> horizonExp, 1.0);
			final ColdLife.Context horizonContext = new ColdLife.Context(context.catalog(), context.supply(), context.travel(), context.priceBook(), context.occupancy(), context.random(), context.risk(), level -> horizonExp, context.classQuestMs(), context.skills(), context.gear(), horizonModel, null, storage);
			final ColdBot timed = duelist(45, "Near Woods", 10_000L, 10L, 2L, 5000);
			timed.setTown("Alpha");
			timed.setGear("weapon:10,chest:20,legs:21");
			timed.getItems().takeIn(13, 1L);
			timed.setWishedDual(ColdLife.WISH_SAVE, 61);
			final double timedHours = ColdLife.gearHorizon(timed, horizonContext);
			final long timedMs = (long) (timedHours * hourMs);
			timed.setDualWait(61, new ColdBot.DualWait("Alpha", timedMs - (3L * 60_000L), LivingClock.now() - (60_000L)));
			final boolean timedWithin = ColdLife.smithOffers(timed, alpha, horizonContext, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61) && timed.isWishedDual(61);
			timed.setDualWait(61, new ColdBot.DualWait("Alpha", timedMs - 60_000L, LivingClock.now() - (2L * 60_000L)));
			final boolean timedPast = !ColdLife.smithOffers(timed, alpha, horizonContext, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61) && !timed.isWishedDual(61);
			check("a computed gear horizon (" + timedHours + " hours, under the cap) bounds the wait: just under it stays wished, just over it drops", (timedHours > ColdLife.GEAR_HORIZON_MIN) && (timedHours < ColdLife.GEAR_HORIZON_MAX) && timedWithin && timedPast);
			// Crystals in stock, but the town dual is beyond what it can pay on this visit (its income would save up for it): it is not made now, so the
			// Ancient Adena of Mammon's stays kept (by its reach every bot would sell it, and the first to buy the crystals would leave the rest with neither).
			final ColdBot shortNow = duelist(45, "Hunt", 10_000L, 10L, 2L, 5000);
			shortNow.setTown("Alpha");
			shortNow.setGear("weapon:10,chest:20,legs:21");
			shortNow.setIncomeRate(1_000_000_000.0);
			shortNow.getItems().takeIn(13, 1L);
			shortNow.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
			stock[0] = 10L;
			final boolean townWished = ColdLife.smithOffers(shortNow, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			final long shortKeeps = ColdLife.keep(shortNow, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L);
			stock[0] = 0L;
			check("crystals in stock but the town dual beyond its adena now, it keeps the 1,000 Ancient Adena of Mammon's (" + shortKeeps + ")", townWished && (shortKeeps == 1000L));
			// Crystals in stock and adena enough, but no town sells the swords: a bot crafter makes them, to order. The town dual is not made on this
			// visit, so the Ancient Adena of Mammon's stays kept.
			final ColdLife.GearShop orderShop = new ColdLife.GearShop()
			{
				@Override
				public LivingGear.Items items()
				{
					return shop.items();
				}

				@Override
				public LivingGear.Fit fit(int classId)
				{
					return dualFit;
				}

				@Override
				public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
				{
					return List.of(); // no town sells the swords
				}

				@Override
				public List<LivingGear.Offer> wishable(ZoneCatalog.Town town)
				{
					return List.of(new LivingGear.Offer(PIECES.get(13), 50_000L, false)); // a bot crafter makes them, to order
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
				public List<LivingGear.Smithing> smithings()
				{
					return List.of(smithing, mammon);
				}
			};
			final ColdLife.Context orderContext = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), orderShop, base.combat(), null, storage);
			final ColdBot toOrder = duelist(45, "Hunt", 2_000_000L, 10L, 2L, 5000);
			toOrder.setTown("Alpha");
			toOrder.setGear("weapon:10,chest:20,legs:21");
			toOrder.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
			stock[0] = 10L;
			final ColdLife.SmithPlan ordered = ColdLife.smithPlan(toOrder, alpha, orderContext, smithing, false);
			final long orderKeeps = ColdLife.keep(toOrder, orderContext).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L);
			stock[0] = 0L;
			check("crystals in stock and adena enough but a sword to order, it keeps the 1,000 Ancient Adena of Mammon's (" + orderKeeps + ")", (ordered != null) && (ordered.toOrder().size() == 2) && (ordered.price() <= 2_000_000L) && (orderKeeps == 1000L));
			final long[] before = EconomyLedger.get().moves("Mammon", 2L * 3_600_000L, LivingClock.now()).get(EconomyLedger.Move.MAMMON_DUAL);
			final List<DecisionLog.Event> richLog = new ArrayList<>();
			check("it has Mammon make his dual", ColdLife.smithDual(rich, alpha, context, LivingGear.decode(rich.getGear()), dualFit, 2_000_000L, richLog) && (LivingGear.decode(rich.getGear()).get(LivingGear.Slot.WEAPON) == 62));
			final long[] after = EconomyLedger.get().moves("Mammon", 2L * 3_600_000L, LivingClock.now()).get(EconomyLedger.Move.MAMMON_DUAL);
			check("the Mammon dual is in the ledger at Mammon, once, and 1,000 Ancient Adena are spent", (after != null) && (after[0] == (((before == null) ? 0L : before[0]) + 1L)) && (rich.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 4000L) && richLog.stream().anyMatch(e -> e.text().contains("Blacksmith of Mammon in Alpha make Mammon Pair")));
			check("wearing it, it keeps no Ancient Adena for another dual", ColdLife.keep(rich, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
		}
		finally
		{
			ColdLife.setMammonDesk(null);
			ColdLife.setSevenSigns(null);
		}
	}

	/**
	 * A dual wielder whose Mammon dual's swords only a bot crafter makes (no town sells them): it keeps the dual's Ancient Adena through a town visit (no
	 * deadlock: the wish orders the swords only once it holds it) and the wish orders a sword from the crafters.
	 */
	static void testMammonDualOrderedSwords() throws Exception
	{
		final LivingGear.Piece mammonDual = weapon(62, "Mammon Pair", 1, "DUAL", false, true, 95, 40, 30_000);
		final LivingGear.Fit dualFit = new LivingGear.Fit("LIGHT", Set.of("DUAL"), false, false, 0);
		final LivingGear.Smithing mammon = new LivingGear.Smithing(62, List.of(13, 13), Map.of(), 0L, 1000L, 1);
		final ColdLife.Context base = storageContext(20, null);
		final ColdLife.GearShop shop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return id -> (id == 62) ? mammonDual : PIECES.get(id);
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return dualFit;
			}

			@Override
			public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
			{
				return List.of(); // no town sells the swords
			}

			@Override
			public List<LivingGear.Offer> wishable(ZoneCatalog.Town town)
			{
				return List.of(new LivingGear.Offer(PIECES.get(13), 50_000L, false)); // a bot crafter makes them, to order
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
			public List<LivingGear.Smithing> smithings()
			{
				return List.of(mammon);
			}
		};
		final ColdLife.Workshop plain = orderWorkshop(new GearOrders.Order[1], new GearCrafting.Recipe(RECIPE, 13, 1, Map.of(IRON_ORE, 30), 1, 20));
		final List<Integer> wished = new ArrayList<>();
		final ColdLife.Workshop crafters = new ColdLife.Workshop()
		{
			@Override
			public ShotCrafting.Prices prices()
			{
				return plain.prices();
			}

			@Override
			public Map<Integer, Double> wanted()
			{
				return plain.wanted();
			}

			@Override
			public long onSale(String town, int shotItemId)
			{
				return plain.onSale(town, shotItemId);
			}

			@Override
			public String recipeTown(int recipeItemId, String preferred)
			{
				return plain.recipeTown(recipeItemId, preferred);
			}

			@Override
			public long recipePrice(int recipeItemId)
			{
				return plain.recipePrice(recipeItemId);
			}

			@Override
			public boolean buyRecipe(String town, int recipeItemId, long price)
			{
				return plain.buyRecipe(town, recipeItemId, price);
			}

			@Override
			public void list(String town, long owner, int shotItemId, long count)
			{
				plain.list(town, owner, shotItemId, count);
			}

			@Override
			public long craftMs()
			{
				return plain.craftMs();
			}

			@Override
			public double hoursOfStock()
			{
				return plain.hoursOfStock();
			}

			@Override
			public long maxCrafts()
			{
				return plain.maxCrafts();
			}

			@Override
			public int shotFor(ColdBot bot)
			{
				return plain.shotFor(bot);
			}

			@Override
			public long shotPrice(String town, int shotItemId)
			{
				return plain.shotPrice(town, shotItemId);
			}

			@Override
			public long buyBack(int shotItemId, long count)
			{
				return plain.buyBack(shotItemId, count);
			}

			@Override
			public boolean buyShots(String town, int shotItemId, long count, long unitPrice)
			{
				return plain.buyShots(town, shotItemId, count, unitPrice);
			}

			@Override
			public GearCrafting.Params gearParams()
			{
				return new GearCrafting.Params(0L, 0.5, 45.0, 120_000L, 1_200_000L, 0.6, 0.8, 21_600_000L, 86_400_000L);
			}

			@Override
			public void gearWish(long botId, int botLevel, int productId, long budget, long now)
			{
				wished.add(productId);
			}
		};
		final ColdLife.Context context = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), shop, base.combat(), crafters, base.storage());
		final ZoneCatalog.Town alpha = context.catalog().town("Alpha");
		ColdLife.setSevenSigns(() -> signs(SevenSignsRules.PERIOD_COMPETITION, 0, 0, 0));
		ColdLife.setMammonDesk(new ColdLife.MammonDesk()
		{
			@Override
			public ZoneCatalog.Point blacksmith()
			{
				return new ZoneCatalog.Point(52000, 0, -5000);
			}

			@Override
			public ZoneCatalog.Point merchant()
			{
				return null;
			}

			@Override
			public boolean strict()
			{
				return false;
			}
		});
		try
		{
			final ColdBot bot = duelist(45, "Hunt", 2_000_000L, 10L, 2L, 5000);
			bot.setId(401L);
			bot.setTown("Alpha");
			bot.setGear("weapon:10,chest:20,legs:21");
			bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
			check("swords only a crafter makes: no dual can be made on this visit", ColdLife.smithOffers(bot, alpha, context, dualFit, true).isEmpty());
			check("swords only a crafter makes: it keeps the 1,000 Ancient Adena of the Mammon dual", ColdLife.keep(bot, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 1000L);
			bot.setX(0);
			bot.setY(0);
			bot.setZ(0);
			bot.setActivity(ColdLife.IN_TOWN);
			bot.setLeg(TravelLeg.stay(new ZoneCatalog.Point(0, 0, 0), 0L, 0L));
			final List<DecisionLog.Event> log = new ArrayList<>();
			LivingTravelTest.runUntil(bot, 1L, context, log, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
			check("swords only a crafter makes: the visit sold the rest of its Ancient Adena and kept the dual's (" + bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) + ")", bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 1000L);
			check("swords only a crafter makes: the wish ordered a sword of the dual from the crafters (" + wished + ")", wished.contains(13));
		}
		finally
		{
			ColdLife.setMammonDesk(null);
			ColdLife.setSevenSigns(null);
		}
	}

}
