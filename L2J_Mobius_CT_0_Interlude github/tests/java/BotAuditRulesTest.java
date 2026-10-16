import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.livingpop.HandoffPolicy;
import org.l2jmobius.gameserver.livingpop.SupplyPlanner;
import org.l2jmobius.gameserver.managers.CrestRules;

/** Regressions for the fixed bot-clan crest ids, the repeat-request window, the hot-spawn plan delay and the shot cap. */
public class BotAuditRulesTest
{
	private static int checks;

	private static void check(boolean result, String message)
	{
		checks++;
		if (!result)
		{
			throw new AssertionError(message);
		}
	}

	public static void main(String[] args)
	{
		// Every bot clan and alliance crest key gets its own id inside the fixed range, and the same id on a second boot.
		final String[] keys = {"PLEDGE:Azure_Dragon", "PLEDGE:Emerald_Serpent", "PLEDGE:Frost_Moon", "PLEDGE:Silver_Wolf", "PLEDGE:Crimson_Phoenix", "PLEDGE:Golden_Lion", "PLEDGE:Sun_Spear", "PLEDGE:Ivory_Crown", "PLEDGE:Blood_Raven", "PLEDGE:Obsidian_Eye", "PLEDGE:Iron_Hammer", "PLEDGE:Violet_Spider", "ALLY:DragonPact", "ALLY:PhoenixOrder", "ALLY:RavenCovenant"};
		final Map<Integer, String> firstBoot = register(keys);
		final Map<Integer, String> secondBoot = register(keys);
		check(firstBoot.size() == keys.length, "every key has its own id");
		check(firstBoot.equals(secondBoot), "ids are the same on every boot");
		for (int id : firstBoot.keySet())
		{
			check((id >= CrestRules.FIXED_CREST_BASE) && (id < (CrestRules.FIXED_CREST_BASE + CrestRules.FIXED_CREST_SPAN)), "id " + id + " is inside the fixed range");
		}
		// A key whose slot is taken by another key probes to the next free slot, and asking again returns the same one.
		final Map<Integer, String> owners = new HashMap<>();
		final int slot = CrestRules.fixedId("PLEDGE:Azure_Dragon", owners);
		owners.put(slot, "someone else");
		final int probed = CrestRules.fixedId("PLEDGE:Azure_Dragon", owners);
		check(probed == (slot + 1), "a taken slot probes to the next one");
		owners.put(probed, "PLEDGE:Azure_Dragon");
		check(CrestRules.fixedId("PLEDGE:Azure_Dragon", owners) == probed, "the owner keeps its probed slot");

		// A repeat request is answered once per window, per kind and per crest, and again after the window.
		final Map<Long, Long> sent = new HashMap<>();
		check(CrestRules.resendDue(sent, 1, 40001, 1_000L), "first request is answered");
		check(!CrestRules.resendDue(sent, 1, 40001, 1_000L + 59_000L), "a repeat inside the window is ignored");
		check(CrestRules.resendDue(sent, 3, 40001, 1_000L + 59_000L), "the ally crest with the same id is its own entry");
		check(CrestRules.resendDue(sent, 1, 40002, 1_000L + 59_000L), "another crest is its own entry");
		check(CrestRules.resendDue(sent, 1, 40001, 1_000L + 61_000L), "after the window it is answered again");

		// A bot that just went hot may not plan a trip before its delay ends (measured from the same moment it went hot).
		final long born = 1_760_000_000_000L;
		check(HandoffPolicy.planAfter(born, 30_000L) == (born + 30_000L), "the plan delay counts from the moment it went hot");
		check(HandoffPolicy.planAfter(born, 120_000L) > born, "a delay never lands in the past");

		// A fast zone no longer asks for tens of thousands of shots.
		final SupplyPlanner.Params fast = new SupplyPlanner.Params(10, 0.25, 30, 0.2, 2, 500L, 250L, 0.10, 100.0, 6.0, 50_000L, 10, 200L);
		check(SupplyPlanner.soulshotTarget(true, fast) == SupplyPlanner.SOULSHOT_MAX_STOCK, "the shot stock is capped");
		check(SupplyPlanner.soulshotTarget(false, fast) == 0L, "no shots before the newbie reward");

		System.out.println("BotAuditRulesTest: " + checks + " checks passed");
	}

	private static Map<Integer, String> register(String[] keys)
	{
		final Map<Integer, String> owners = new HashMap<>();
		final Set<Integer> seen = new HashSet<>();
		for (String key : keys)
		{
			final int id = CrestRules.fixedId(key, owners);
			check(seen.add(id), "no two keys share id " + id);
			owners.put(id, key);
		}
		return owners;
	}
}
