package org.l2jmobius.gameserver.livingpop;

import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Logger;

/** Ordered snapshot effects and exception boundaries, without a server or database. */
public class LivingPopulationSnapshotTest
{
	public static void main(String[] args)
	{
		List<String> normal = run(null);
		if (!normal.equals(List.of("saveClock", "render", "writeStatus", "sweepTownStock", "overflowTownStock", "checkRequests", "expireGearOrders", "timedWork", "syncShopkeepers", "saveTownStock", "saveMarket", "saveShotDemand", "saveBusyHours", "saveWorldState"))) { throw new AssertionError(normal); }
		if (!run("writeStatus").equals(normal)) { throw new AssertionError("status IOException skipped saves"); }
		List<String> failed = run("saveMarket");
		if (!failed.equals(normal.subList(0, normal.indexOf("saveMarket") + 1))) { throw new AssertionError(failed); }
		if (!run("render").equals(List.of("saveClock", "render"))) { throw new AssertionError("render failure boundary"); }
		try { run("saveClock"); throw new AssertionError("clock failure swallowed"); } catch (IllegalStateException expected) { }
		System.out.println("Snapshot: 5 behavior checks passed");
	}

	private static List<String> run(String failure)
	{
		List<String> calls = new ArrayList<>();
		LivingPopulationSnapshot.Host host = (LivingPopulationSnapshot.Host) Proxy.newProxyInstance(LivingPopulationSnapshotTest.class.getClassLoader(), new Class<?>[] {LivingPopulationSnapshot.Host.class}, (p, m, a) ->
		{
			calls.add(m.getName());
			if (m.getName().equals(failure))
			{
				if (failure.equals("writeStatus")) { throw new IOException("injected locked file"); }
				throw new IllegalStateException("injected " + failure);
			}
			if (m.getName().equals("render")) { return "{\"bots\":[]}"; }
			if (m.getName().equals("writeStatus") && !a[0].equals("{\"bots\":[]}")) { throw new AssertionError("status bytes changed"); }
			return null;
		});
		new LivingPopulationSnapshot(host, Logger.getLogger("snapshot-test")).writeSnapshot();
		return calls;
	}
}
