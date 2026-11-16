package org.l2jmobius.gameserver.livingpop;

import static org.l2jmobius.gameserver.livingpop.LivingPopulationFixture.*;
import java.nio.file.Files;
import java.nio.file.Path;

/** Exact formats, absent/corrupt input and retry behavior on disposable paths. */
public class LivingPopulationStateFilesTest
{
	public static void main(String[] args) throws Exception
	{
		Path root = Path.of(System.getProperty("lw.test.root"));
		Manager manager = manager(root.resolve("clock"));
		Path file = root.resolve("clock/LivingPopulation-clock.txt");
		field(LivingClock.class, "_speed").setInt(null, 1);
		field(LivingClock.class, "_offset").setLong(null, 0L);
		check(call(manager, "clockFile").equals(file), "clock sibling path");
		call(manager, "loadClock"); check(LivingClock.offset() == 0L, "missing input preserves real-time clock");
		call(manager, "saveClock"); check(!Files.exists(file), "unused clock creates no file");
		Files.writeString(file, " \n"); call(manager, "loadClock"); check(LivingClock.offset() == 0L, "empty input preserves clock");
		Files.writeString(file, "broken"); call(manager, "loadClock"); check(LivingClock.offset() == 0L, "malformed input caught");
		Files.writeString(file, " 123456 \n"); call(manager, "loadClock"); check(LivingClock.offset() == 123456L, "trimmed offset restored");
		Files.writeString(file, "-1"); call(manager, "loadClock"); check(LivingClock.offset() == 123456L, "clock never goes backwards");
		call(manager, "saveClock"); check(Files.readString(file).equals("123456"), "exact clock bytes");
		System.out.println("OBS:clock:" + Files.readString(file));
		Manager restarted = manager(root.resolve("clock"));
		field(LivingClock.class, "_offset").setLong(null, 0L);
		call(restarted, "loadClock"); check(LivingClock.offset() == 123456L, "restart restores offset");
		Files.delete(file); Files.createDirectory(file);
		call(manager, "loadClock"); check(LivingClock.offset() == 123456L, "read failure retains clock");
		call(manager, "saveClock"); check(Files.isDirectory(file), "write failure caught without replacement");
		Files.delete(file); call(manager, "saveClock"); check(Files.readString(file).equals("123456"), "next write retries");
		field(LivingClock.class, "_offset").setLong(null, 0L);
		call(manager, "saveClock"); check(Files.readString(file).equals("0"), "existing offset file cleared at real time");
		demandAndLedger(root.resolve("economy"));
		busy(root.resolve("busy"));
		orders(root.resolve("orders"));
		world(root.resolve("world"));
		reset(root.resolve("reset"));
		administration(root.resolve("administration"));
		System.out.println("State files: " + checks + " checks passed");
	}
	@SuppressWarnings("unchecked")
	private static void administration(Path root) throws Exception
	{
		Manager manager=manager(root); freezeTime(1_800_000_000_000L);
		ColdBot first=bot(11),second=bot(22); bots(manager).add(first);bots(manager).add(second);
		Path requests=root.resolve("LivingPopulation-requests.json"),marker=root.resolve("LivingPopulation-reset.txt");
		set(manager,"_populationTarget",9);call(manager,"readRequests");
		check((Integer)get(manager,"_populationTarget")==9,"missing monitor input preserves target");
		Files.writeString(requests,"broken");call(manager,"readRequests");
		check(!Files.exists(requests) && (Integer)get(manager,"_populationTarget")==9,"malformed monitor input consumed before parse");
		Files.writeString(requests,"[]");call(manager,"readRequests");check(!Files.exists(requests),"non-object input consumed");
		Files.writeString(requests,"{\"populationSize\":-3,\"remove\":[{\"id\":11,\"name\":\"stale\"},{\"id\":22,\"name\":\"Fixture22\"},{\"id\":22,\"name\":\"Fixture22\"}]}");call(manager,"readRequests");
		var removals=(java.util.Set<Long>)get(manager,"_removals");
		check((Integer)get(manager,"_populationTarget")==0,"negative monitor target clamps to zero");
		check(removals.equals(java.util.Set.of(22L)),"stale names rejected and duplicate removals deduplicated");
		check(first.getDecisions().size()==0 && second.getDecisions().size()==1,"only first valid removal records a decision");
		Files.writeString(requests,"{\"resetPopulation\":true}");call(manager,"readRequests");
		check((boolean)get(manager,"_resetPending") && removals.equals(java.util.Set.of(11L,22L)),"reset marks current population and pending state");
		check(Files.readAllLines(marker).stream().sorted().toList().equals(java.util.List.of("11","22")),"reset persists exact current ids");
		Manager resumed=manager(root.resolve("resumed"));bots(resumed).add(bot(33));Path resumedMarker=root.resolve("resumed/LivingPopulation-reset.txt");
		call(resumed,"resumeReset");check(!(boolean)get(resumed,"_resetPending"),"missing reset marker stays inert");
		Files.writeString(resumedMarker,"11\nbroken\n22\n");call(resumed,"resumeReset");
		check((boolean)get(resumed,"_resetPending"),"malformed reset marker still resumes reset");
		check(((java.util.Set<Long>)get(resumed,"_resetBotIds")).equals(java.util.Set.of(11L,33L)),"resume keeps parsed prefix and current population");
		check(((java.util.Set<Long>)get(resumed,"_removals")).equals(java.util.Set.of(33L)),"resume queues only current population for removal");
		check(Files.readAllLines(resumedMarker).stream().sorted().toList().equals(java.util.List.of("11","33")),"resume rewrites marker with recovered ids");
		System.out.println("OBS:monitor-input:stale-rejected,duplicate-deduplicated,reset-current,resume-prefix");
	}
	@SuppressWarnings("unchecked")
	private static void reset(Path root) throws Exception
	{
		Manager manager = manager(root); Path file = root.resolve("LivingPopulation-reset.txt");
		check(call(manager, "resetFile").equals(file), "reset sibling path");
		check(call(manager, "requestFile").equals(root.resolve("LivingPopulation-requests.json")), "monitor request sibling path");
		java.util.Set<Long> ids = (java.util.Set<Long>) get(manager, "_resetBotIds"); ids.add(11L); ids.add(22L);
		call(manager, "saveResetMarker"); String saved = Files.readString(file);
		check(saved.lines().sorted().toList().equals(java.util.List.of("11", "22")), "reset exact id lines");
		Path temp = file.resolveSibling(file.getFileName() + ".tmp"); Files.createDirectory(temp); ids.add(33L);
		call(manager, "saveResetMarker"); check(Files.readString(file).equals(saved), "blocked reset temp preserves last marker");
		check(ids.size() == 3, "failed reset save keeps pending ids");
		Files.delete(temp); call(manager, "saveResetMarker");
		check(Files.readString(file).lines().count() == 3 && !Files.exists(temp), "reset retries through original atomic move");
		ids.clear(); call(manager, "saveResetMarker"); check(Files.readString(file).isEmpty(), "empty reset marker format");
		TownStock stock = (TownStock) get(manager, "_townStock"); Path stockFile = root.resolve("LivingPopulation-townstock.json");
		call(manager, "saveTownStock"); check(!Files.exists(stockFile), "clean stock skips file");
		stock.add("Test", 11L, 999, 7L); call(manager, "saveTownStock");
		check(Files.readString(stockFile).equals("{\"Test\":[{\"id\":999,\"name\":\"999\",\"count\":7}]}") && !stock.dirty(), "stock exact bytes and clean transition");
		stock.add("Test", 11L, 999, 1L); Files.delete(stockFile); Files.createDirectory(stockFile);
		try { call(manager, "saveTownStock"); throw new AssertionError("stock IO failure swallowed"); } catch (java.io.IOException expected) { check(stock.dirty(), "stock IO failure preserves dirty state"); }
		Files.delete(stockFile); call(manager, "saveTownStock"); check(Files.readString(stockFile).contains("\"count\":8") && !stock.dirty(), "stock retries without duplicate quantity");
		System.out.println("OBS:reset-stock:" + Files.readString(stockFile));
	}
	private static void world(Path root) throws Exception
	{
		Manager manager = manager(root); freezeTime(1_800_000_000_000L);
		for (String name : java.util.List.of("RaidTimers", "RaidStats", "Clans", "ClanQuests", "Sieges")) { call(manager, "save" + name); }
		check(Files.list(root).findAny().isEmpty(), "disabled world writers create no files");
		RaidDirector raids = new RaidDirector(new java.util.Random(1), null);
		LivingClans clans = new LivingClans(new java.util.Random(2), new ColdBotDao());
		LivingSieges sieges = new LivingSieges(new java.util.Random(3), java.util.Map.of());
		set(manager, "_raids", raids); set(manager, "_clans", clans); set(manager, "_sieges", sieges);
		call(manager, "loadRaidTimers"); call(manager, "loadRaidStats");
		check(raids.stats().lines().isEmpty(), "missing raid inputs preserve empty state");
		raids.stats().record(123, "Fixture", 20, 0.5, true, 4, 12.0, 0.9);
		String stats = raids.stats().encode(); call(manager, "saveRaidStats");
		Path statsFile = root.resolve("LivingPopulation-raidstats.txt");
		check(Files.readString(statsFile).equals(stats), "exact raid statistics bytes");
		check(Files.readString(root.resolve("LivingPopulation-raidstats.json")).equals(raids.stats().toJson()), "exact raid monitor bytes");
		RaidDirector restarted = new RaidDirector(new java.util.Random(1), null); set(manager, "_raids", restarted);
		call(manager, "loadRaidStats"); check(restarted.stats().encode().equals(stats), "raid statistics restore");
		Files.writeString(statsFile, stats + "bad\n"); call(manager, "loadRaidStats");
		check(restarted.stats().encode().equals(stats), "bad raid record skipped");
		Files.delete(statsFile); Files.createDirectory(statsFile); call(manager, "loadRaidStats"); call(manager, "saveRaidStats");
		check(restarted.stats().encode().equals(stats), "raid read/write failure retains statistics");
		Files.delete(statsFile); call(manager, "saveRaidStats"); check(Files.readString(statsFile).equals(stats), "raid statistics retry");
		System.out.println("OBS:raid-stats:" + java.util.Base64.getEncoder().encodeToString(Files.readAllBytes(statsFile)));
		call(manager, "saveRaidTimers"); Path timer = root.resolve("LivingPopulation-raids.txt");
		String timers = restarted.encode(LivingClock.now()); check(Files.readString(timer).equals(timers), "exact raid timer bytes");
		Files.writeString(timer, timers + "bad\n"); call(manager, "loadRaidTimers"); check(restarted.encode(LivingClock.now()).equals(timers), "malformed raid timer line skipped");
		for (String[] domain : new String[][] {{"Clans", "clans", "_dirty"}, {"ClanQuests", "clanquests", "_questsDirty"}, {"Sieges", "sieges", "_dirty"}})
		{
			Object owner = domain[0].equals("Clans") ? clans.book() : domain[0].equals("ClanQuests") ? clans : sieges;
			Path target = root.resolve("LivingPopulation-" + domain[1] + ".txt"), temp = target.resolveSibling(target.getFileName() + ".tmp");
			set(owner, domain[2], true); call(manager, "save" + domain[0]);
			String expected = Files.readString(target); check(!Files.exists(temp), domain[0] + " atomic save completes");
			if (!domain[0].equals("Sieges")) { check(!(Boolean) get(owner, domain[2]), domain[0] + " marks saved after success"); }
			set(owner, domain[2], true); Files.delete(target); Files.createDirectory(target); Files.writeString(target.resolve("sentinel"), "preserved"); call(manager, "save" + domain[0]);
			check(Files.readString(target.resolve("sentinel")).equals("preserved") && ((Boolean) get(owner, domain[2]) == !domain[0].equals("Sieges")), domain[0] + " preserves baseline dirty result after failed atomic move (FPC-494)");
			try (var files = Files.list(root)) { check(files.noneMatch(p -> p.getFileName().toString().endsWith(".tmp")), domain[0] + " failed atomic move cleans unique temporary file"); }
			Files.delete(target.resolve("sentinel")); Files.delete(target); call(manager, "save" + domain[0]); check(Files.readString(target).equals(expected), domain[0] + " retry preserves format");
			System.out.println("OBS:world-file:" + domain[0] + ":" + java.util.Base64.getEncoder().encodeToString(Files.readAllBytes(target)));
		}
		call(manager, "loadStrife"); StrifeContest strife = (StrifeContest) get(manager, "_strife"); strife.add(1, 99L, 123L);
		String strifeText = strife.encode(); call(manager, "saveStrife"); Path strifeFile = root.resolve("LivingPopulation-strife.txt");
		check(Files.readString(strifeFile).equals(strifeText), "exact strife bytes");
		Manager after = manager(root); call(after, "loadStrife"); check(((StrifeContest) get(after, "_strife")).encode().equals(strifeText), "strife restored with same settings");
		Files.delete(strifeFile); Files.createDirectory(strifeFile); Object before = get(after, "_strife"); call(after, "loadStrife");
		check(get(after, "_strife") == before, "strife read failure preserves object");
		call(after, "saveStrife"); check(Files.isDirectory(strifeFile), "strife write failure caught");
		Files.delete(strifeFile); call(after, "saveStrife"); check(Files.readString(strifeFile).equals(strifeText), "strife save retries");
		System.out.println("OBS:strife-file:" + java.util.Base64.getEncoder().encodeToString(Files.readAllBytes(strifeFile)));
	}
	private static void orders(Path root) throws Exception
	{
		Manager manager = manager(root);
		PlayerRequests requests = (PlayerRequests) get(manager, "_requests"); GearOrders orders = (GearOrders) get(manager, "_gearOrders");
		Path requestFile = root.resolve("LivingPopulation-gearrequests.txt"), orderFile = root.resolve("LivingPopulation-gearorders.txt");
		check(call(manager, "requestsFile").equals(requestFile) && call(manager, "gearOrdersFile").equals(orderFile), "order sibling paths");
		call(manager, "loadRequests"); call(manager, "loadGearOrders");
		check(requests.all().isEmpty() && orders.all().isEmpty(), "absent order inputs");
		requests.open(99L, "Buyer", 20, 501, java.util.Map.of(100, 2L), LivingClock.now()); requests.ask(99L, LivingClock.now()); requests.confirm(99L, LivingClock.now());
		requests.spend(99L, 200L, java.util.Map.of(100, 2L)); requests.owe(98L, 70L);
		orders.wish(99L, 20, 501, 500L, LivingClock.now()); orders.accept(99L, 1L, 500L, 100L, 3000L, "Test", LivingClock.now());
		String requestText = requests.encode(), orderText = orders.encode();
		call(manager, "saveRequests"); call(manager, "saveGearOrders");
		check(Files.readString(requestFile).equals(requestText) && Files.readString(orderFile).equals(orderText), "exact request and order bytes");
		Manager restarted = manager(root); call(restarted, "loadRequests"); call(restarted, "loadGearOrders");
		PlayerRequests restored = (PlayerRequests) get(restarted, "_requests");
		check(restored.encode().equals(requestText) && ((GearOrders) get(restarted, "_gearOrders")).encode().equals(orderText), "restore reservations, confirmation, spent money, debt and accepted order");
		check(restored.owed().get(98L) == 70L && restored.spent(99L).outlay() == 200L && restored.reserved(-1L).get(100) == 2L, "restored financial invariants");
		Files.writeString(requestFile, requestText + "bad\n"); Files.writeString(orderFile, orderText + "bad\n");
		call(restarted, "loadRequests"); call(restarted, "loadGearOrders");
		check(restored.encode().equals(requestText) && ((GearOrders) get(restarted, "_gearOrders")).encode().equals(orderText), "malformed request/order lines skipped");
		for (String domain : java.util.List.of("Requests", "GearOrders"))
		{
			Path file = domain.equals("Requests") ? requestFile : orderFile; String expected = domain.equals("Requests") ? requestText : orderText;
			Files.delete(file); Files.createDirectory(file); call(manager, "load" + domain); call(manager, "save" + domain);
			check(Files.isDirectory(file), domain + " catches read/write failure");
			Files.delete(file); call(manager, "save" + domain); check(Files.readString(file).equals(expected), domain + " retries unchanged state");
		}
		check(java.lang.reflect.Modifier.isSynchronized(LivingPopulationManager.class.getDeclaredMethod("saveTestGear").getModifiers()), "held-test-gear save keeps facade monitor");
		System.out.println("OBS:request-file:" + java.util.Base64.getEncoder().encodeToString(Files.readAllBytes(requestFile)));
		System.out.println("OBS:order-file:" + java.util.Base64.getEncoder().encodeToString(Files.readAllBytes(orderFile)));
	}

	private static void demandAndLedger(Path root) throws Exception
	{
		Manager manager = manager(root); freezeTime(1_800_000_000_000L);
		Path shots = root.resolve("LivingPopulation-shotdemand.txt"), ledger = root.resolve("LivingPopulation-ledger.txt");
		check(call(manager, "shotDemandFile").equals(shots) && call(manager, "ledgerFile").equals(ledger), "economy sibling paths");
		call(manager, "loadShotDemand"); call(manager, "loadLedger");
		ShotDemand demand = (ShotDemand) get(manager, "_shotDemand");
		check(demand.towns().isEmpty(), "missing demand remains empty");
		demand.record("Test", 1835, 7L, 11L, LivingClock.now());
		String expected = demand.encode(LivingClock.now()); call(manager, "saveShotDemand");
		check(Files.readString(shots).equals(expected), "exact demand bytes");
		demand.clear(); call(manager, "loadShotDemand");
		check(demand.encode(LivingClock.now()).equals(expected), "demand restores exactly at fixed clock");
		Files.writeString(shots, expected + "bad|line\n"); call(manager, "loadShotDemand");
		check(demand.encode(LivingClock.now()).equals(expected), "bad demand line skipped");
		Files.delete(shots); Files.createDirectory(shots); call(manager, "loadShotDemand");
		check(demand.encode(LivingClock.now()).equals(expected), "unreadable demand preserves state");
		call(manager, "saveShotDemand"); check(Files.isDirectory(shots), "demand write failure caught");
		Files.delete(shots); call(manager, "saveShotDemand"); check(Files.readString(shots).equals(expected), "demand retry");
		System.out.println("OBS:demand:" + java.util.Base64.getEncoder().encodeToString(Files.readAllBytes(shots)));
		EconomyLedger.get().clear();
		EconomyLedger.get().money(EconomyLedger.Flow.ADENA_DROPS, 20, "Test", 123L, LivingClock.now());
		expected = EconomyLedger.get().encode(); call(manager, "saveLedger");
		check(Files.readString(ledger).equals(expected), "exact ledger bytes");
		EconomyLedger.get().clear(); call(manager, "loadLedger");
		check(EconomyLedger.get().encode().equals(expected), "ledger restores exactly");
		Files.writeString(ledger, expected + "bad\n"); call(manager, "loadLedger");
		check(EconomyLedger.get().encode().equals(expected), "bad ledger line skipped");
		Path temp = ledger.resolveSibling(ledger.getFileName() + ".tmp"); Files.createDirectory(temp);
		call(manager, "saveLedger"); check(Files.readString(ledger).equals(expected + "bad\n"), "interrupted ledger temp write preserves last good target");
		Files.delete(temp); call(manager, "saveLedger"); check(Files.readString(ledger).equals(expected), "ledger retries temp failure");
		Files.writeString(temp, "interrupted"); EconomyLedger.get().clear(); call(manager, "loadLedger");
		check(EconomyLedger.get().encode().equals(expected), "restart ignores incomplete temp");
		call(manager, "saveLedger"); check(!Files.exists(temp), "successful save replaces temp and moves it");
		System.out.println("OBS:ledger:" + java.util.Base64.getEncoder().encodeToString(Files.readAllBytes(ledger)));
		Manager restarted = manager(root); call(restarted, "loadShotDemand");
		check(((ShotDemand) get(restarted, "_shotDemand")).encode(LivingClock.now()).equals(demand.encode(LivingClock.now())), "new manager demand restore");
	}

	private static void busy(Path root) throws Exception
	{
		Manager manager = manager(root); Path file = root.resolve("LivingPopulation-busyhours.txt");
		check(call(manager, "busyHoursFile").equals(file), "busy sibling path");
		call(manager, "saveBusyHours"); check(!Files.exists(file), "not loaded busy state never saved");
		call(manager, "loadBusyHours"); check((Boolean) get(manager, "_busyLoaded"), "missing busy input authorizes empty state");
		call(manager, "saveBusyHours"); check(!Files.exists(file), "empty busy history creates no file");
		String expected = "Zone\t2\t3.5\t4\n";
		Files.writeString(file, expected + "broken\nZone\t99\t1.0\t1\n"); call(manager, "loadBusyHours");
		CrowdRules.Memory crowd = (CrowdRules.Memory) get(manager, "_crowd");
		check(crowd.encode().equals(expected), "malformed busy records skipped");
		call(manager, "saveBusyHours"); check(Files.readString(file).equals(expected), "exact busy bytes");
		Path temp = file.resolveSibling(file.getFileName() + ".tmp"); Files.createDirectory(temp);
		call(manager, "saveBusyHours"); check(Files.readString(file).equals(expected), "busy temp failure preserves target");
		Files.delete(temp); call(manager, "saveBusyHours"); check(!Files.exists(temp), "busy write retries");
		Manager restarted = manager(root); call(restarted, "loadBusyHours");
		check(((CrowdRules.Memory) get(restarted, "_crowd")).encode().equals(expected), "new manager busy history restored");
		Files.delete(file); Files.createDirectory(file); call(restarted, "loadBusyHours");
		check(!(Boolean) get(restarted, "_busyLoaded"), "failed busy read prevents destructive saves");
		Files.delete(file); Files.writeString(file, "preserved"); call(restarted, "saveBusyHours");
		check(Files.readString(file).equals("preserved"), "read failure keeps target untouched");
		Files.writeString(file, expected); call(restarted, "loadBusyHours"); call(restarted, "saveBusyHours");
		check(Files.readString(file).equals(expected), "busy read/write recovers");
		System.out.println("OBS:busy:" + java.util.Base64.getEncoder().encodeToString(Files.readAllBytes(file)));
	}
}
