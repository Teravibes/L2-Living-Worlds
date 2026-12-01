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

import java.util.HashMap;
import java.util.Map;

import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.EconomyLedger;
import org.l2jmobius.gameserver.livingpop.EconomyLedger.Flow;
import org.l2jmobius.gameserver.livingpop.EconomyLedger.Move;

/**
 * Standalone regression harness for {@link EconomyLedger}, the money and market counters behind the monitor's Market view:
 * the last hour and last day windows, the split by town and level band, the live play correction and the JSON it writes.
 * Exit code is 0 when every check passes, 1 otherwise.
 */
public class EconomyLedgerTest
{
	private static final long HOUR = 3_600_000L;
	private static final long NOW = 100L * 24L * HOUR; // a round day, far from zero

	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		testBands();
		testWindows();
		testTowns();
		testIgnoresNothing();
		testLivePlay();
		testRender();
		testRestart();
		testBaseline();
		testAdminGifts();

		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}

	private static void testBands()
	{
		eq(0, EconomyLedger.band(1), "level 1 is no grade");
		eq(0, EconomyLedger.band(19), "level 19 is no grade");
		eq(1, EconomyLedger.band(20), "level 20 is D");
		eq(2, EconomyLedger.band(40), "level 40 is C");
		eq(3, EconomyLedger.band(52), "level 52 is B");
		eq(4, EconomyLedger.band(61), "level 61 is A");
		eq(5, EconomyLedger.band(80), "level 80 is S");
	}

	private static void testWindows()
	{
		final EconomyLedger ledger = new EconomyLedger();
		ledger.money(Flow.ADENA_DROPS, 25, null, 1000L, NOW - (30L * 60_000L)); // half an hour ago
		ledger.money(Flow.ADENA_DROPS, 25, null, 500L, NOW - (5L * HOUR)); // five hours ago
		ledger.money(Flow.ADENA_DROPS, 25, null, 700L, NOW - (30L * HOUR)); // more than a day ago: dropped
		ledger.money(Flow.TELEPORTS, 25, "Gludio", 200L, NOW - 60_000L);
		eq(1000L, ledger.money(null, HOUR, NOW).getOrDefault(Flow.ADENA_DROPS, 0L), "the last hour holds only the recent drops");
		eq(1500L, ledger.money(null, 24L * HOUR, NOW).getOrDefault(Flow.ADENA_DROPS, 0L), "the day holds both, not the old one");
		eq(200L, ledger.money(null, HOUR, NOW).getOrDefault(Flow.TELEPORTS, 0L), "spending is kept apart from income");

		// Recorded in time order: the older count is rolled into an hourly bucket once it is more than an hour old.
		final EconomyLedger rolled = new EconomyLedger();
		rolled.money(Flow.GEAR, 30, "Dion", 300L, NOW - (2L * HOUR));
		rolled.money(Flow.GEAR, 30, "Dion", 40L, NOW - (90L * 60_000L));
		rolled.money(Flow.GEAR, 30, "Dion", 5L, NOW);
		eq(5L, rolled.money("Dion", HOUR, NOW).getOrDefault(Flow.GEAR, 0L), "rolled counts leave the last hour");
		eq(345L, rolled.money("Dion", 24L * HOUR, NOW).getOrDefault(Flow.GEAR, 0L), "and stay in the day");
		truth(rolled.render(Map.of(), Map.of(), itemId -> 0L, itemId -> "", NOW).contains("\"day\":{\"flows\":{\"GEAR\":345}"), "the market file sums the day once");
	}

	private static void testTowns()
	{
		final EconomyLedger ledger = new EconomyLedger();
		ledger.money(Flow.LOOT_SALES, 30, "Gludio", 300L, NOW);
		ledger.money(Flow.LOOT_SALES, 30, "Dion", 100L, NOW);
		ledger.move(Move.SOLD_TO_PLAYER, "Gludio", 1463, 50L, 2500L, NOW);
		ledger.move(Move.SOLD_TO_PLAYER, "Gludio", 1463, 20L, 1000L, NOW);
		ledger.move(Move.HUNTED, "Dion", 1864, 7L, 0L, NOW);
		eq(300L, ledger.money("Gludio", HOUR, NOW).getOrDefault(Flow.LOOT_SALES, 0L), "a town sees only its own money");
		eq(400L, ledger.money(null, HOUR, NOW).getOrDefault(Flow.LOOT_SALES, 0L), "the server sees every town");
		final long[] sold = ledger.moves("Gludio", HOUR, NOW).get(Move.SOLD_TO_PLAYER);
		eq(70L, (sold == null) ? -1L : sold[0], "two sales of one item add up");
		eq(3500L, (sold == null) ? -1L : sold[1], "and so does their adena");
		truth(ledger.moves("Gludio", HOUR, NOW).get(Move.HUNTED) == null, "Dion's loot is not Gludio's");
		ledger.move(Move.FISHED, "Dion", 6411, 3L, 0L, NOW);
		final long[] hunted = ledger.moves("Dion", HOUR, NOW).get(Move.HUNTED);
		final long[] fished = ledger.moves("Dion", HOUR, NOW).get(Move.FISHED);
		eq(7L, (hunted == null) ? -1L : hunted[0], "fish are not counted as hunted loot");
		eq(3L, (fished == null) ? -1L : fished[0], "fish have their own move");
	}

	private static void testIgnoresNothing()
	{
		final EconomyLedger ledger = new EconomyLedger();
		ledger.money(Flow.GEAR, 30, "Giran", 0L, NOW);
		ledger.money(Flow.GEAR, 30, "Giran", -5L, NOW);
		ledger.money(Flow.GEAR, (ColdBot) null, "Giran", 100L);
		ledger.move(Move.VENDORED, "Giran", 1, 0L, 0L, NOW);
		truth(ledger.money(null, HOUR, NOW).isEmpty(), "zero, negative and bot-less amounts are not recorded");
		truth(ledger.moves(null, HOUR, NOW).isEmpty(), "an empty move is not recorded");
	}

	private static void testLivePlay()
	{
		final EconomyLedger ledger = new EconomyLedger();
		final ColdBot bot = new ColdBot();
		bot.setId(7L);
		bot.setLevel(45);
		// While live it was paid 300 for a store sale (recorded by the payer) and earned 500 hunting for real.
		ledger.hotAdjust(7L, 300L);
		ledger.livePlay(bot, 1000L, 1800L, NOW);
		eq(500L, ledger.money(null, HOUR, NOW).getOrDefault(Flow.LIVE_PLAY_IN, 0L), "live play leaves out what the payer recorded");
		// The next capture starts fresh: a charge of 200 the charger recorded, and 100 spent on its own.
		ledger.hotAdjust(7L, -200L);
		ledger.livePlay(bot, 1800L, 1500L, NOW);
		eq(100L, ledger.money(null, HOUR, NOW).getOrDefault(Flow.LIVE_PLAY_OUT, 0L), "a net spend while live is spending");
		eq(500L, ledger.money(null, HOUR, NOW).getOrDefault(Flow.LIVE_PLAY_IN, 0L), "the earlier gain is not counted again");
	}

	private static void testRestart()
	{
		// The counters survive a restart: what is written and read back renders the same.
		final EconomyLedger before = new EconomyLedger();
		before.money(Flow.GEAR, 30, "Dion", 300L, NOW - (5L * HOUR)); // rolled into an hour
		before.money(Flow.ADENA_DROPS, 25, null, 1000L, NOW - (20L * 60_000L)); // no town
		before.money(Flow.TELEPORTS, 45, "Hunters Village", 200L, NOW - 60_000L); // a town with a space
		before.move(Move.SOLD_TO_PLAYER, "Gludio", 1463, 10L, 80L, NOW - 60_000L);
		final Map<String, Map<Integer, Long>> stock = Map.of("Gludio", Map.of(1463, 120L));
		final String first = before.render(stock, Map.of(), itemId -> 4L, itemId -> "x", NOW);
		final EconomyLedger after = new EconomyLedger();
		final int read = after.decode(before.encode(), NOW);
		truth(read >= 5, "every counter line reads back: " + read);
		truth(first.equals(after.render(stock, Map.of(), itemId -> 4L, itemId -> "x", NOW)), "the market file is the same after a restart");
		eq(1000L, after.money(null, HOUR, NOW).getOrDefault(Flow.ADENA_DROPS, 0L), "the last hour is kept");
		eq(200L, after.money("Hunters Village", HOUR, NOW).getOrDefault(Flow.TELEPORTS, 0L), "a town name with a space reads back whole");
		eq(300L, after.money("Dion", 24L * HOUR, NOW).getOrDefault(Flow.GEAR, 0L), "the day is kept");

		// The server was down for two hours: real time ran on, so the last hour no longer holds the old counts.
		final EconomyLedger later = new EconomyLedger();
		later.decode(before.encode(), NOW + (2L * HOUR));
		eq(0L, later.money(null, HOUR, NOW + (2L * HOUR)).getOrDefault(Flow.ADENA_DROPS, 0L), "the downtime moves counts out of the last hour");
		eq(1000L, later.money(null, 24L * HOUR, NOW + (2L * HOUR)).getOrDefault(Flow.ADENA_DROPS, 0L), "but they stay in the day");
		final EconomyLedger stale = new EconomyLedger();
		stale.decode(before.encode(), NOW + (30L * HOUR));
		eq(0L, stale.money("Dion", 24L * HOUR, NOW + (30L * HOUR)).getOrDefault(Flow.GEAR, 0L), "after more than a day down nothing old is left");
		truth(new EconomyLedger().decode("M m x GEAR 1 2 3 Dion\nM m 5 NO_SUCH_FLOW 1 2 3 Dion\ngarbage\n", NOW) == 0, "unreadable lines are skipped");
	}

	private static void testBaseline()
	{
		// FPC-536: adena that left with nobody receiving it, and the hourly trend, survive a restart and reach the view.
		final EconomyLedger ledger = new EconomyLedger();
		ledger.vanished(EconomyLedger.Vanish.TRADER_STOCK, "Gludio", 500L, NOW - 60_000L);
		ledger.vanished(EconomyLedger.Vanish.GEAR_TRADE, "Dion", 7000L, NOW - (3L * HOUR)); // rolled into an hour
		ledger.vanished(EconomyLedger.Vanish.GEAR_TRADE, "Dion", 0L, NOW); // nothing: ignored
		eq(500L, ledger.vanished(null, HOUR, NOW).getOrDefault(EconomyLedger.Vanish.TRADER_STOCK, 0L), "trader stock in the last hour");
		eq(0L, ledger.vanished(null, HOUR, NOW).getOrDefault(EconomyLedger.Vanish.GEAR_TRADE, 0L), "older gear trade is not in the last hour");
		eq(7000L, ledger.vanished("Dion", 24L * HOUR, NOW).getOrDefault(EconomyLedger.Vanish.GEAR_TRADE, 0L), "but it is in the day, by town");
		ledger.trend(10, 1000L, 3, 4, NOW - (2L * HOUR));
		ledger.trend(11, 1100L, 2, 4, NOW);
		ledger.trend(12, 1200L, 1, 2, NOW + 60_000L); // the same hour as the one before: replaces it
		eq(2L, (long) ledger.trend().size(), "one point per hour");
		eq(1200L, ledger.trend().get(1).adena(), "the hour keeps its last point");
		ledger.trend(13, 1300L, 0, 0, NOW + (8L * 24L * HOUR));
		eq(1L, (long) ledger.trend().size(), "points older than a week are dropped");

		final EconomyLedger before = new EconomyLedger();
		before.vanished(EconomyLedger.Vanish.TRADER_STOCK, "Hunters Village", 250L, NOW - 60_000L);
		before.trend(5, 900L, 1, 2, NOW);
		final Map<Integer, EconomyLedger.Holding> holdings = Map.of(1, new EconomyLedger.Holding(5, 900L, 1, 2));
		final String json = before.render(Map.of(), holdings, itemId -> 4L, itemId -> "x", NOW);
		truth(json.contains("\"vanished\":{\"hour\":{\"TRADER_STOCK\":250}"), "the view has the vanished adena");
		truth(json.contains("\"trend\":[{\"at\":"), "the view has the trend");
		truth(json.contains("\"weaponBehind\":1,\"armorBehind\":2"), "the bands carry the gear counts");
		truth(json.contains("\"vanishKinds\":[{\"key\":\"TRADER_STOCK\""), "the view names the vanish kinds");
		final EconomyLedger after = new EconomyLedger();
		after.decode(before.encode(), NOW);
		eq(250L, after.vanished("Hunters Village", HOUR, NOW).getOrDefault(EconomyLedger.Vanish.TRADER_STOCK, 0L), "vanished adena reads back, town with a space");
		eq(1L, (long) after.trend().size(), "the trend reads back");
		eq(900L, after.trend().get(0).adena(), "with its adena");
		truth(json.equals(after.render(Map.of(), holdings, itemId -> 4L, itemId -> "x", NOW)), "the view is the same after a restart");
		eq(3, new EconomyLedger.Holding(1, 2L, 1, 0).plus(new EconomyLedger.Holding(2, 3L, 0, 1)).bots(), "holdings add up");
		// FPC-542: the trend keeps each level band's bots and adena, and reads back; old lines without bands still read.
		final EconomyLedger banded = new EconomyLedger();
		banded.trend(7, 1_700L, 0, 0, Map.of(1, new EconomyLedger.Holding(4, 1_200L), 0, new EconomyLedger.Holding(3, 500L)), NOW);
		final EconomyLedger.Point point = banded.trend().get(0);
		truth((point.bandBots().length == EconomyLedger.BAND_STARTS.length) && (point.bandBots()[1] == 4) && (point.bandAdena()[1] == 1_200L) && (point.bandAdena()[0] == 500L) && (point.bandBots()[5] == 0), "the point keeps every band");
		truth(banded.render(Map.of(), Map.of(), itemId -> 4L, itemId -> "x", NOW).contains("\"bands\":[{\"bots\":3,\"adena\":500},{\"bots\":4,\"adena\":1200}"), "the view has the bands of the trend");
		final EconomyLedger reread = new EconomyLedger();
		reread.decode(banded.encode(), NOW);
		final EconomyLedger.Point back = reread.trend().get(0);
		truth((back.bandBots().length == EconomyLedger.BAND_STARTS.length) && (back.bandBots()[1] == 4) && (back.bandAdena()[1] == 1_200L) && (back.bandBots()[0] == 3), "the bands read back after a restart");
		final EconomyLedger old = new EconomyLedger();
		old.decode("T " + NOW + " 5 900 1 2\n", NOW);
		truth((old.trend().size() == 1) && (old.trend().get(0).bandBots().length == 0) && (old.trend().get(0).armorBehind() == 2), "a point saved before the bands still reads");
	}

	private static void testAdminGifts()
	{
		// A ledger.txt written before the admin flows existed still loads whole.
		final long index = Math.floorDiv(NOW - 60_000L, 5L * 60_000L);
		final EconomyLedger old = new EconomyLedger();
		final int read = old.decode("S " + (NOW - HOUR) + "\nM m " + index + " GEAR 1 300 1 Dion\nV m " + index + " SOLD_TO_PLAYER 1463 10 80 Gludio\n", NOW);
		eq(3L, read, "an old ledger file reads every line");
		eq(300L, old.money("Dion", HOUR, NOW).getOrDefault(Flow.GEAR, 0L), "its counts are kept");
		// Gifts from the admin tools: adena is income from outside the bot economy, items come in at their value; both survive a restart and show in the Market file.
		old.money(Flow.ADMIN_GRANTS, 30, "Dion", 5000L, NOW);
		old.move(Move.ADMIN_ITEMS, "Dion", 1463, 100L, 700L, NOW);
		truth(Flow.ADMIN_GRANTS.income() && Flow.ADMIN_GRANTS.external() && Move.ADMIN_ITEMS.in(), "admin gifts are external income and items coming in");
		final EconomyLedger after = new EconomyLedger();
		after.decode(old.encode(), NOW);
		eq(5000L, after.money("Dion", HOUR, NOW).getOrDefault(Flow.ADMIN_GRANTS, 0L), "an adena gift reads back after a restart");
		final String market = after.render(Map.of(), Map.of(), itemId -> 7L, itemId -> "x", NOW);
		truth(market.contains("\"ADMIN_GRANTS\"") && market.contains("\"ADMIN_ITEMS\"") && market.contains("Given by admin tools"), "the Market view lists both with their labels");
	}

	private static void testRender()
	{
		final EconomyLedger ledger = new EconomyLedger();
		ledger.money(Flow.ADENA_DROPS, 22, null, 900L, NOW);
		ledger.money(Flow.BOT_TRADE_IN, 22, "Gludio", 50L, NOW);
		ledger.money(Flow.SUPPLIES, 22, "Gludio", 400L, NOW);
		ledger.move(Move.SOLD_TO_PLAYER, "Gludio", 1463, 10L, 80L, NOW);
		final Map<String, Map<Integer, Long>> stock = new HashMap<>();
		stock.put("Gludio", Map.of(1463, 120L, 57, 0L));
		final Map<Integer, EconomyLedger.Holding> holdings = Map.of(1, new EconomyLedger.Holding(3, 12345L));
		final String json = ledger.render(stock, holdings, itemId -> 4L, itemId -> "Item \"" + itemId + "\"", NOW);
		truth(json.startsWith("{\"generatedAt\":" + NOW), "the document starts with its time");
		truth(json.contains("\"in\":950,\"out\":400,\"externalIn\":900,\"externalOut\":400"), "bot to bot money is income but not external: " + json);
		truth(json.contains("{\"band\":\"20-39 (D)\",\"bots\":3,\"adena\":12345"), "a band shows its bots and their adena");
		truth(json.contains("\"name\":\"Gludio\""), "the town is listed");
		truth(json.contains("\"stock\":{\"items\":1,\"count\":120,\"value\":480}"), "stock counts only items on hand, at their vendor value");
		truth(json.contains("\"name\":\"Item \\\"1463\\\"\""), "item names are escaped");
		truth(json.contains("\"since\":" + NOW), "an item seen for the first time has waited since now");
		truth(!json.contains("\"id\":57,"), "an item with none on hand is not offered");
		truth(!json.contains("\"cap\":"), "without caps an offer has none");
		truth(ledger.render(stock, holdings, itemId -> 4L, itemId -> "x", (town, itemId) -> "Gludio".equals(town) ? 100L : 0L, NOW).contains("\"since\":" + NOW + ",\"cap\":100}"), "an offer shows its town's trader cap");
		final String later = ledger.render(stock, holdings, itemId -> 4L, itemId -> "x", NOW + HOUR);
		truth(later.contains("\"since\":" + NOW), "the wait keeps its start while stock stays on hand");
		stock.put("Gludio", Map.of(1463, 0L));
		ledger.render(stock, holdings, itemId -> 4L, itemId -> "x", NOW + (2L * HOUR));
		stock.put("Gludio", Map.of(1463, 5L));
		final String again = ledger.render(stock, holdings, itemId -> 4L, itemId -> "x", NOW + (3L * HOUR));
		truth(again.contains("\"since\":" + (NOW + (3L * HOUR))), "a sold out item starts a new wait when it comes back");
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
