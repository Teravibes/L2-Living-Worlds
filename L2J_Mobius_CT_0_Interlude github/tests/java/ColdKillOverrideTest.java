import java.util.ArrayList;
import java.util.Map;
import java.util.Random;
import java.util.TreeMap;

import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.ColdEconomy;
import org.l2jmobius.gameserver.livingpop.ColdKillOverride;

/**
 * ColdKillsPerMinuteOverride (test tool): on, a cold bot's kill rate is the set value and a 4.0 span's kills, experience and
 * drops are stretched to it in the model's mix; off, everything is the model's.
 */
public class ColdKillOverrideTest
{
	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args)
	{
		final ColdBot bot = new ColdBot();
		bot.setKillRate(3.0); // what the model gave it
		final Map<Integer, Integer> kills = new TreeMap<>(Map.of(20001, 3, 20002, 1)); // a 4.0 span: 4 kills in one minute
		final ColdEconomy.Params economy = new ColdEconomy.Params(5.0, 3.0, 6, 1000L, 6.0, 500L, 1000L, 12, 100L, 500L, 60, 10, 50000L);
		final ColdEconomy.State start = new ColdEconomy.State(0L, 0L, 0L, 0, true, null);

		// Off: the model's own rate.
		ColdKillOverride.set(0);
		check(!ColdKillOverride.on(), "0 is off");
		check(bot.getKillRate() == 3.0, "off: the model's kill rate");
		final long adenaOff = ColdEconomy.accrue(start, 20, 60_000L, economy.withKillsPerMinute(ColdKillOverride.or(bot.getKillRate())), new ArrayList<>()).adena();
		check(adenaOff == Math.round(20 * 5.0 * 3.0), "off: adena at the model's rate (" + adenaOff + ")");

		// On: 12 a minute.
		ColdKillOverride.set(12);
		check(bot.getKillRate() == 12.0, "on: the kill rate is the override (" + bot.getKillRate() + ")");
		final long adenaOn = ColdEconomy.accrue(start, 20, 60_000L, economy.withKillsPerMinute(ColdKillOverride.or(bot.getKillRate())), new ArrayList<>()).adena();
		check(adenaOn == (adenaOff * 4), "on: 2.0 adena scales with the kill rate (" + adenaOn + ")");
		final Random rng = new Random(1);
		final int total = ColdKillOverride.kills(60_000L, rng);
		check(total == 12, "on: a minute's span gets 12 kills (" + total + ")");
		final Map<Integer, Integer> spread = ColdKillOverride.spread(kills, total);
		check((spread.get(20001) == 9) && (spread.get(20002) == 3), "on: kills keep the model's monster mix " + spread);
		final double f = total / 4.0; // the resolver scales experience, SP and shots by this
		final Map<Integer, Long> drops = ColdKillOverride.scale(Map.of(57, 400L, 1864, 2L), f, rng);
		check((drops.get(57) == 1200L) && (drops.get(1864) == 6L), "on: drops (adena too) scale with the kills " + drops);
		int sum = 0;
		for (int i = 0; i < 1000; i++)
		{
			sum += ColdKillOverride.kills(30_000L / 7, rng); // 0.857 kills a span: the fraction rounds by chance
		}
		check(Math.abs(sum - 857) < 60, "on: short spans keep the rate on average (" + sum + " of ~857)");
		ColdKillOverride.set(Double.NaN);
		check(!ColdKillOverride.on() && (bot.getKillRate() == 3.0), "not a number is off again");

		System.out.println("ColdKillOverrideTest: " + (checks - failures) + "/" + checks + " checks passed");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	private static void check(boolean ok, String what)
	{
		checks++;
		if (!ok)
		{
			failures++;
			System.out.println("FAIL " + what);
		}
	}
}
