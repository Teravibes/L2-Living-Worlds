/*
 * Copyright (c) 2013 L2jMobius
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */


import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

import org.l2jmobius.gameserver.livingpop.BotStalls;
import org.l2jmobius.gameserver.livingpop.BuyOrders;
import org.l2jmobius.gameserver.livingpop.TownStock;

/** Bot stalls (FPC-593): which bots stand a stall, a stall's goods, and a player's sale into one buy order. */
public class BotStallsTest
{
	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		testCaps();
		testPick();
		testRotation();
		testTraderStalls();
		testStallGoods();
		testFillOrder();
		testPlayerOrders();

		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}

	private static void testCaps()
	{
		final Map<String, BotStalls.Cap> caps = BotStalls.parseCaps("Giran:80:40:30, Gludio:15:8:6, bad, Dion:x:1:1, *:10:5:3");
		eq(80L, BotStalls.capOf(caps, "Giran").sell(), "Giran's own cap");
		eq(30L, BotStalls.capOf(caps, "giran").trader(), "town names ignore case");
		eq(5L, BotStalls.capOf(caps, "Oren").buy(), "a town not named takes the * entry");
		eq(10L, BotStalls.capOf(caps, "Dion").sell(), "a bad entry is skipped (Dion falls back to *)");
		eq(0L, BotStalls.capOf(BotStalls.parseCaps("Giran:1:1:1"), "Oren").sell(), "no * entry: no stalls elsewhere");
	}

	private static void testPick()
	{
		final List<BotStalls.Candidate> all = new ArrayList<>();
		for (int i = 1; i <= 10; i++)
		{
			all.add(new BotStalls.Candidate("Giran", i, false, i * 100L));
		}
		all.add(new BotStalls.Candidate("Giran", 1, true, 50L));
		all.add(new BotStalls.Candidate("Giran", 2, true, 0L));
		all.add(new BotStalls.Candidate("Oren", 3, false, 999L));
		final Map<String, BotStalls.Cap> caps = BotStalls.parseCaps("Giran:3:5:0");
		final List<BotStalls.Candidate> picked = BotStalls.pick(all, caps, Set.of(), false, 0.2, new Random(1));
		final Set<Long> sellers = new HashSet<>();
		int buyers = 0;
		for (BotStalls.Candidate candidate : picked)
		{
			if (candidate.buy())
			{
				buyers++;
			}
			else
			{
				sellers.add(candidate.bot());
			}
			truth(!candidate.town().equals("Oren"), "a town with no cap gets no stall");
		}
		eq(3L, sellers.size(), "a town's sell cap holds");
		truth(sellers.containsAll(Set.of(10L, 9L, 8L)), "free spots go to the most goods");
		eq(1L, buyers, "a buyer with nothing to pay for gets no stall");
		// A standing stall keeps its spot between rotations, even with less than others.
		final List<BotStalls.Candidate> again = BotStalls.pick(all, caps, Set.of(new BotStalls.Key("Giran", 2, false)), false, 0.2, new Random(1));
		truth(again.stream().anyMatch(c -> !c.buy() && (c.bot() == 2L)), "a standing stall keeps its spot");
		eq(3L, again.stream().filter(c -> !c.buy()).count(), "and the cap still holds");
	}

	private static void testRotation()
	{
		final List<BotStalls.Candidate> all = new ArrayList<>();
		for (int i = 1; i <= 20; i++)
		{
			all.add(new BotStalls.Candidate("Giran", i, false, i * 100L));
		}
		final Map<String, BotStalls.Cap> caps = BotStalls.parseCaps("Giran:10:0:0");
		final Set<Long> seen = new HashSet<>();
		for (int r = 0; r < 30; r++)
		{
			final List<BotStalls.Candidate> picked = BotStalls.pick(all, caps, Set.of(new BotStalls.Key("Giran", 1, false)), true, 0.2, new Random(r));
			eq(10L, picked.size(), "a rotation fills the cap");
			for (long bot = 20; bot > 12; bot--)
			{
				final long b = bot;
				truth(picked.stream().anyMatch(c -> c.bot() == b), "the eight richest always stand (" + bot + ")");
			}
			picked.forEach(c -> seen.add(c.bot()));
		}
		truth(seen.size() > 12, "the chance spots go round the others");
	}

	private static void testTraderStalls()
	{
		eq(0L, BotStalls.traderStalls(0, 30, 5), "no goods, no trader stall");
		eq(1L, BotStalls.traderStalls(3, 30, 5), "a few goods fill one");
		eq(3L, BotStalls.traderStalls(11, 30, 5), "rounded up");
		eq(30L, BotStalls.traderStalls(1000, 30, 5), "never over the cap");
	}

	private static void testStallGoods()
	{
		final TownStock stock = new TownStock();
		stock.add("Giran", TownStock.hunter(7L), 1864, 40L);
		stock.add("Giran", 7L, 1865, 2L);
		stock.add("Giran", TownStock.held(7L), 1866, 9L);
		stock.add("Giran", TownStock.TRADER, 1867, 5L);
		stock.add("Dion", TownStock.hunter(8L), 1864, 1L);
		eq(40L, stock.ownerItems("Giran", TownStock.hunter(7L)).get(1864), "a hunter's listing in its town");
		truth(stock.ownerItems("Dion", TownStock.hunter(7L)).isEmpty(), "never another town's");
		final Map<String, Set<Long>> owners = stock.owners();
		truth(owners.get("Giran").containsAll(Set.of(TownStock.hunter(7L), 7L, TownStock.TRADER)), "every owner with goods for sale");
		truth(!owners.get("Giran").contains(TownStock.held(7L)), "held stock stands on no stall");
		eq(1L, owners.get("Dion").size(), "per town");
	}

	private static void testFillOrder()
	{
		final BuyOrders orders = new BuyOrders();
		final BuyOrders.Order order = orders.post(5L, "Giran", 1864, 0, 10L, 30L, 0L, 3_600_000L);
		truth(orders.fillOrder(order.id(), 11L) == null, "no more than the order wants");
		truth(orders.fillOrder(order.id() + 99, 1L) == null, "an order that is gone takes nothing");
		final BuyOrders.Fill fill = orders.fillOrder(order.id(), 4L);
		eq(4L, fill.count(), "a player's sale fills the order");
		eq(120L, fill.paid(), "paid at the order's price");
		eq(6L, orders.order(order.id()).count(), "the order wants the rest");
		eq(180L, orders.locked(5L), "and holds the adena for the rest");
		orders.fillOrder(order.id(), 6L);
		truth(orders.order(order.id()) == null, "a filled order closes");
		eq(0L, orders.locked(5L), "holding nothing more");
	}

	private static void testPlayerOrders()
	{
		final long buyer = BuyOrders.playerBuyer(268_435_456);
		truth(BuyOrders.isPlayer(buyer), "a player's buyer id is known as a player's");
		eq(268_435_456L, BuyOrders.playerOf(buyer), "and gives back its character");
		truth(!BuyOrders.isPlayer(5L) && !BuyOrders.isPlayer(TownStock.held(5L)), "never a bot or held stock");
		truth(TownStock.isHeld(TownStock.held(buyer)) && (TownStock.payee(TownStock.held(buyer)) == buyer), "a player's goods are held stock under its buyer id");
		final BuyOrders orders = new BuyOrders();
		final BuyOrders.Order low = orders.post(buyer, "Giran", 1864, 0, 10L, 5L, 0L, 3_600_000L);
		final BuyOrders.Order bot = orders.post(7L, "Giran", 1864, 0, 10L, 30L, 0L, 3_600_000L);
		eq(1L, orders.ordersOf(buyer).size(), "a player sees its own orders");
		final List<BuyOrders.Fill> fills = orders.fill(1864, 15L, 9L, order -> !BuyOrders.isPlayer(order.buyer()) || (order.price() >= 20L));
		eq(1L, fills.size(), "a player's order under the trader's price is passed by");
		eq(bot.id(), fills.get(0).order().id(), "the bot's order takes the sale");
		eq(10L, orders.order(low.id()).count(), "the player's order still wants all of it");
		final BuyOrders.Order gone = orders.withdraw(low.id());
		eq(50L, gone.locked(), "a cancelled order gives back what it held");
		truth(orders.order(low.id()) == null && orders.withdraw(low.id()) == null, "and is gone");
	}

	private static void eq(long expected, long actual, String what)
	{
		checks++;
		if (expected != actual)
		{
			failures++;
			System.out.println("FAIL: " + what + " -> expected [" + expected + "] but got [" + actual + "]");
		}
	}

	private static void truth(boolean condition, String what)
	{
		checks++;
		if (!condition)
		{
			failures++;
			System.out.println("FAIL: " + what);
		}
	}
}
