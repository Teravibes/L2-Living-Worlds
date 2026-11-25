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

import java.util.Set;

import org.l2jmobius.gameserver.livingpop.MarketPrices;
import org.l2jmobius.gameserver.livingpop.TownStock;

/** Shop economy phase 3 (FPC-538): market prices of the town stock. */
public class MarketPricesTest
{
	private static final long HOUR = 3_600_000L;
	private static final double[] WIDE = { 0.5, 2.0 };

	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		testReview();
		testWalls();
		testPrice();
		testRestart();
		testSaleListener();

		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}

	private static void testReview()
	{
		final MarketPrices market = new MarketPrices();
		truth(!market.due(HOUR, 6 * HOUR), "the first call only starts the clock");
		truth(!market.due(5 * HOUR, 6 * HOUR) && market.due(7 * HOUR, 6 * HOUR), "a review is due after the span");
		// First review: nothing was in stock before, so nothing sat; item 2 sold out, item 3 is wanted and nobody has it.
		market.noteSold(2, 5L);
		market.review(Set.of(1), Set.of(3), 0.05, id -> WIDE, 7 * HOUR);
		eq(1.0, market.factor(1), "an item new in stock does not move on its first review");
		eq(1.05, market.factor(2), "an item that sold out rises a step");
		eq(1.05, market.factor(3), "an item buy orders wait for rises a step");
		eq(MarketPrices.UP, market.moved(2), "and shows it went up");
		// Second review: item 1 sat unsold the whole span, item 4 sold but is still in stock.
		market.noteSold(4, 1L);
		market.review(Set.of(1, 4), Set.of(), 0.05, id -> WIDE, 13 * HOUR);
		eq(0.95, market.factor(1), "an item that sat unsold drops a step");
		eq(MarketPrices.DOWN, market.moved(1), "and shows it went down");
		eq(1.0, market.factor(4), "an item that sells and stays in stock holds its price");
		eq(1.05, market.factor(2), "an item gone and not wanted holds its price");
		market.review(Set.of(), Set.of(), 0.05, id -> (id == 2) ? null : WIDE, 19 * HOUR);
		eq(1.05, market.factor(2), "an item without walls (shots) is left alone");
	}

	private static void testWalls()
	{
		final MarketPrices market = new MarketPrices();
		for (int i = 0; i < 30; i++)
		{
			market.review(Set.of(1), Set.of(2), 0.10, id -> (id == 1) ? new double[] { 0.6, 1.0 } : new double[] { 0.6, 1.5 }, (i + 1) * HOUR);
		}
		eq(0.6, market.factor(1), "a price never drops under its floor");
		eq(1.5, market.factor(2), "a price never rises over its ceiling");
		final MarketPrices back = new MarketPrices();
		back.review(Set.of(), Set.of(5), 0.10, id -> new double[] { 1.2, 1.0 }, HOUR);
		eq(1.0, back.factor(5), "walls that do not hold today's price keep it unchanged");
		truth(back.factors().isEmpty(), "and an item at today's price is not kept");
	}

	private static void testPrice()
	{
		eq(100L, MarketPrices.price(100L, 1.0, 60L, 200L), "factor 1.0 is today's price");
		eq(90L, MarketPrices.price(100L, 0.9, 60L, 200L), "the factor moves it");
		eq(60L, MarketPrices.price(100L, 0.1, 60L, 200L), "never under the trader's price");
		eq(120L, MarketPrices.price(100L, 3.0, 60L, 120L), "never over the shop price");
		eq(50L, MarketPrices.price(50L, 0.5, 60L, 200L), "today's price under the floor stays as it was");
		eq(0L, MarketPrices.price(0L, 2.0, 60L, 200L), "no price stays no price");
	}

	private static void testRestart()
	{
		final MarketPrices market = new MarketPrices();
		market.due(HOUR, HOUR);
		market.noteSold(7, 3L);
		market.review(Set.of(1), Set.of(), 0.05, id -> WIDE, 2 * HOUR);
		market.review(Set.of(1), Set.of(9), 0.05, id -> WIDE, 3 * HOUR);
		market.noteSold(1, 2L);
		final MarketPrices back = new MarketPrices();
		back.decode(market.encode());
		eq(market.factor(1), back.factor(1), "a moved price reads back");
		eq(market.factor(7), back.factor(7), "and another");
		eq(MarketPrices.DOWN, back.moved(1), "with its last move");
		eq(3 * HOUR, back.reviewedAt(), "the review clock reads back");
		back.review(Set.of(1), Set.of(), 0.05, id -> WIDE, 4 * HOUR);
		eq(market.factor(1), back.factor(1), "sales since the review read back (item 1 sold, so it holds)");
		back.decode("F x y\nR 5\nF 3 1.1 1\n");
		eq(1.1, back.factor(3), "a damaged line is skipped");
		market.clear();
		truth(market.factors().isEmpty() && (market.reviewedAt() == 0L), "a reset clears the market");
	}

	private static void testSaleListener()
	{
		final TownStock stock = new TownStock();
		final MarketPrices market = new MarketPrices();
		stock.setSaleListener(market::noteSold);
		stock.add("Giran", TownStock.TRADER, 11, 5L);
		stock.add("Giran", 42L, 11, 5L);
		stock.take("Giran", 11, 2L);
		stock.takeMarket("Giran", 11, 1L);
		stock.take("Giran", 42L, 11, 1L); // an owner taking its own piece back is no sale
		market.review(Set.of(), Set.of(), 0.05, id -> WIDE, HOUR);
		eq(1.05, market.factor(11), "sales through the stock reach the market (sold, then gone from the list)");
	}

	private static void eq(double expected, double actual, String what)
	{
		checks++;
		if (Math.abs(expected - actual) > 1e-9)
		{
			failures++;
			System.out.println("FAIL: " + what + " -> expected [" + expected + "] but got [" + actual + "]");
		}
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
