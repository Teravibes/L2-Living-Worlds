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

import java.util.List;
import java.util.Map;

import org.l2jmobius.gameserver.livingpop.LivingTrade;
import org.l2jmobius.gameserver.livingpop.LivingTrade.Promise;
import org.l2jmobius.gameserver.livingpop.ShoutLog;
import org.l2jmobius.gameserver.modules.Json;

/**
 * Living bots in trade chat ({@link LivingTrade}, FPC-634): prices are said exactly, a brain line that changes the item or the
 * price is refused, deals lapse and give way, and what a bot offered survives a save. Pure classes.
 */
public class LivingTradeTest
{
	private static final long MINUTE = 60_000L;
	private static final long T0 = 1_000_000L * MINUTE;

	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args) throws Exception
	{
		check("a quote rounds down to three digits", (LivingTrade.quote(15_432L) == 15_400L) && (LivingTrade.quote(1_234_567L) == 1_230_000L) && (LivingTrade.quote(300L) == 300L) && (LivingTrade.quote(999L) == 999L) && (LivingTrade.quote(1_000L) == 1_000L));
		check("prices are said the way players write them", "15.4k".equals(LivingTrade.say(15_400L)) && "1.23kk".equals(LivingTrade.say(1_230_000L)) && "300".equals(LivingTrade.say(300L)) && "450k".equals(LivingTrade.say(450_000L)) && "2kk".equals(LivingTrade.say(2_000_000L)));
		check("every quote is said exactly", sayRoundTrips());
		check("prices are read from a line", LivingTrade.prices("wts sword 450k or 1.2kk, ssd 300 each").equals(List.of(450_000L, 1_200_000L, 300L)));
		check("a line without the item is refused", LivingTrade.fits("got it, 450k, my stall in Giran", "Sword of Revolution", 450_000L) == false);
		check("a line naming the item and the price fits", LivingTrade.fits("sword of revolution for 450k, on my stall in giran", "Sword of Revolution", 450_000L));
		check("one word of the item is enough", LivingTrade.fits("revolution 450k at my stall", "Sword of Revolution", 450_000L));
		check("another price is refused", !LivingTrade.fits("revolution 450k, or 400k for you", "Sword of Revolution", 450_000L) && !LivingTrade.fits("revolution 400k", "Sword of Revolution", 450_000L));
		check("a missing price is refused", !LivingTrade.fits("revolution, cheap", "Sword of Revolution", 450_000L));
		check("a plain number price fits", LivingTrade.fits("coarse bone powder 300 each", "Coarse Bone Powder", 300L));
		check("an ad must be on its side", LivingTrade.fitsAd("WTS Sword of Revolution 450k Giran", false, "Sword of Revolution", 450_000L) && !LivingTrade.fitsAd("WTB Sword of Revolution 450k", false, "Sword of Revolution", 450_000L) && !LivingTrade.fitsAd("WTS/WTB revolution 450k", false, "Sword of Revolution", 450_000L) && LivingTrade.fitsAd("wtb coarse bone powder 300 each", true, "Coarse Bone Powder", 300L));
		check("the plain ad", "WTS Sword of Revolution 450k, stall in Giran, pm".equals(LivingTrade.plainAd(false, "Sword of Revolution", 1, 450_000L, false, "Giran")) && "WTB Coarse Bone Powder x200 300 each, buy stall in Dion, pm".equals(LivingTrade.plainAd(true, "Coarse Bone Powder", 200, 300L, true, "Dion")));
		check("the plain ad fits its own check", LivingTrade.fitsAd(LivingTrade.plainAd(false, "Sword of Revolution", 1, 450_000L, false, "Giran"), false, "Sword of Revolution", 450_000L) && LivingTrade.fitsAd(LivingTrade.plainAd(true, "Coarse Bone Powder", 200, 300L, true, "Dion"), true, "Coarse Bone Powder", 300L));
		final Promise stall = new Promise("Nick", "Giran", false, 129, 1, 450_000L, T0 + (30 * MINUTE), false, 0L);
		final Promise comes = new Promise("Nick", "Giran", false, 129, 1, 450_000L, T0 + (30 * MINUTE), true, 0L);
		final Promise buys = new Promise("Nick", "Dion", true, 1864, 200, 300L, T0 + (30 * MINUTE), true, 7L);
		check("the plain offers fit their own check", LivingTrade.fits(LivingTrade.plainOffer(stall, "Sword of Revolution", false, "Dravyn"), "Sword of Revolution", 450_000L) && LivingTrade.fits(LivingTrade.plainOffer(comes, "Sword of Revolution", false, "Dravyn"), "Sword of Revolution", 450_000L) && LivingTrade.fits(LivingTrade.plainOffer(buys, "Coarse Bone Powder", true, "Dravyn"), "Coarse Bone Powder", 300L));
		check("the plain offers say where", LivingTrade.plainOffer(stall, "Sword of Revolution", false, "Dravyn").contains("stall in Giran") && LivingTrade.plainOffer(comes, "Sword of Revolution", false, "Dravyn").contains("coming to you") && LivingTrade.plainOffer(buys, "Coarse Bone Powder", true, "Dravyn").contains("sell shop"));
		check("the facts carry the fixed price", LivingTrade.facts(stall, "Sword of Revolution", false, "Dravyn", 30).contains("price: 450k (fixed"));
		check("calling off and haggling are read", LivingTrade.cancels("nvm found one") && LivingTrade.cancels("no thanks") && !LivingTrade.cancels("ok deal") && LivingTrade.haggles("400k?") && LivingTrade.haggles("can u do cheaper") && !LivingTrade.haggles("ok where"));
		check("talk about the deal is read", LivingTrade.tradeTalk("still selling?", "Sword of Revolution") && LivingTrade.tradeTalk("revolution", "Sword of Revolution") && !LivingTrade.tradeTalk("lol gg", "Sword of Revolution"));
		check("a pick follows the weights", (LivingTrade.pick(new double[] { 1.0, 3.0 }, 0.0) == 0) && (LivingTrade.pick(new double[] { 1.0, 3.0 }, 0.5) == 1) && (LivingTrade.pick(new double[] { 0.0, 0.0 }, 0.5) == -1));

		final Promise ad = new Promise(LivingTrade.ANYONE, "Giran", false, 129, 1, 450_000L, T0 + (30 * MINUTE), false, 0L);
		check("an ad is open to anyone", ad.isAd() && !ad.isFor("Nick") && stall.isFor("nick"));
		List<Promise> open = LivingTrade.add(List.of(ad), stall, T0);
		check("a deal stands beside its ad", open.size() == 2);
		open = LivingTrade.add(open, comes, T0);
		check("a new deal for the same player and item replaces the old", (open.size() == 2) && open.get(1).comes());
		open = LivingTrade.add(open, buys, T0);
		open = LivingTrade.add(open, new Promise("Ann", "Giran", false, 130, 1, 9_000L, T0 + MINUTE, false, 0L), T0);
		check("at most three deals, the oldest goes", (open.size() == LivingTrade.MAX_PROMISES) && !open.contains(ad));
		check("a lapsed deal is gone", LivingTrade.live(open, T0 + (2 * MINUTE)).size() == 2);

		final ShoutLog log = new ShoutLog();
		log.traded(T0);
		log.offer(ad, T0);
		log.offer(stall, T0);
		final ShoutLog back = new ShoutLog();
		back.loadJson(Json.parse(log.toJson()));
		check("the last ad and the deals survive a save", (back.tradeAt() == T0) && back.deals(T0).equals(log.deals(T0)));
		back.drop("Nick", 129);
		check("a dropped deal is gone, the ad stays", (back.deals(T0).size() == 1) && back.deals(T0).get(0).isAd());
		check("lapsed deals are not kept", back.deals(T0 + (31 * MINUTE)).isEmpty());
		final ShoutLog old = new ShoutLog();
		old.loadJson(Json.parse("{\"level\":20,\"class\":0,\"at\":5,\"lfp\":0,\"recruit\":0}"));
		check("an old save has no deals", (old.tradeAt() == 0L) && old.deals(T0).isEmpty());
		check("broken entries are skipped", LivingTrade.fromJson(List.of(Map.of("t", "Giran"), Map.of("t", "Giran", "i", 5L, "n", 1L, "a", 10L, "u", T0))).size() == 1);

		System.out.println("LivingTradeTest: " + (checks - failures) + "/" + checks + " checks passed");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	private static boolean sayRoundTrips()
	{
		for (long price : new long[] { 1L, 99L, 999L, 1_000L, 1_234L, 15_432L, 99_999L, 123_456L, 999_999L, 1_000_000L, 1_234_567L, 45_678_901L })
		{
			final long quoted = LivingTrade.quote(price);
			if ((quoted > price) || !LivingTrade.prices(LivingTrade.say(quoted) + " each").equals(List.of(quoted)))
			{
				System.out.println("  " + price + " quoted " + quoted + " said " + LivingTrade.say(quoted));
				return false;
			}
		}
		return true;
	}

	private static void check(String name, boolean ok)
	{
		checks++;
		if (!ok)
		{
			failures++;
			System.out.println("FAIL: " + name);
		}
	}
}
