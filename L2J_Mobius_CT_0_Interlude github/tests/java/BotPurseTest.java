import org.l2jmobius.gameserver.livingpop.ColdEconomy;
import org.l2jmobius.gameserver.livingpop.ColdLife;

/** The purse a bot plans with counts only money the town pays at the visit. */
public class BotPurseTest
{
	private static int failures;

	private static void check(boolean ok, String what)
	{
		if (!ok)
		{
			failures++;
			System.out.println("FAIL: " + what);
		}
	}

	public static void main(String[] args)
	{
		final long price = 50_000L;
		// 10,000 cash, 5,000 mixed loot, 60,000 worth of carried items: the piece costs 50,000.
		final long listed = ColdEconomy.cashAtVisit(10_000L, 5_000L, 60_000L, true);
		check(listed == 15_000L, "listed items are not cash, mixed loot is (" + listed + ")");
		check(listed < price, "a bot with only listed worth cannot afford the piece");
		final long toTrader = ColdEconomy.cashAtVisit(10_000L, 5_000L, 60_000L, false);
		check(toTrader == 75_000L, "HuntersOwnLoot off: the trader pays the item worth at once (" + toTrader + ")");
		check(toTrader >= price, "and then it can afford the piece");
		check(ColdEconomy.cashAtVisit(Long.MAX_VALUE / 2, 0L, 0L, false) == ColdEconomy.MAX_ADENA, "capped at the adena limit");
		check(!new ColdLife.Storage()
		{
			public org.l2jmobius.gameserver.livingpop.BotItems.Catalog catalog() { return null; }
			public int carryLimit(org.l2jmobius.gameserver.livingpop.ColdBot bot) { return 0; }
			public int warehouseLimit(org.l2jmobius.gameserver.livingpop.ColdBot bot) { return 0; }
			public String name(int itemId) { return ""; }
			public int futureGearLevels() { return 0; }
		}.huntersOwnLoot(), "no storage wiring: items count as cash (old behaviour)");
		System.out.println("BotPurseTest: " + (failures == 0 ? "ok" : failures + " failed"));
		if (failures > 0)
		{
			System.exit(1);
		}
	}
}
