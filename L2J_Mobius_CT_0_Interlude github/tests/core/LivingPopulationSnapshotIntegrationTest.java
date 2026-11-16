package org.l2jmobius.gameserver.livingpop;

import static org.l2jmobius.gameserver.livingpop.LivingPopulationFixture.*;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.modules.Json;

/** Actual manager snapshots, state files and shutdown on both original and extracted cores. */
public class LivingPopulationSnapshotIntegrationTest
{
	private static Path root;
	private static Path path(String name) { return root.resolve("LivingPopulation-" + name); }
	private static void snapshot(Manager manager) throws Exception { call(manager, "writeSnapshot"); }
	private static Manager fresh(String name) throws Exception
	{
		root = Path.of(System.getProperty("lw.test.root")).resolve(name);
		freezeTime(1_800_000_000_000L);
		EconomyLedger.get().clear();
		return manager(root);
	}
	private static void rendering() throws Exception
	{
		Manager manager = fresh("render");
		ColdBot bot = bot(11); bot.setName("A\"B\\C"); bot.setX(17); bot.setY(-9); bot.setAdena(12345);
		bots(manager).add(bot);
		TownStock stock = (TownStock) get(manager, "_townStock"); stock.add("Test", 11, 999, 7);
		manager.atSync = () ->
		{
			check(Files.exists(path("clock.txt")), "clock before shop sync");
			check(Files.exists(root.resolve("LivingPopulation.json")), "status before shop sync");
			check(!Files.exists(path("townstock.json")), "shop sync before town stock save");
		};
		snapshot(manager);
		String status = Files.readString(root.resolve("LivingPopulation.json"));
		Map<?, ?> parsed = (Map<?, ?>) Json.parse(status);
		check(((Number) parsed.get("generatedAt")).longValue() == LivingClock.now(), "native renderer uses sim clock");
		check(status.contains("A\\\"B\\\\C"), "native escaping preserved");
		check(status.contains("12345"), "native balance rendered");
		check(Files.readString(path("townstock.json")).contains("\"count\":7"), "native stock format");
		check(Files.exists(path("market.json")) && Files.exists(path("shotdemand.txt")), "economy saves follow status");
		check(!stock.dirty(), "successful stock save marks clean");
		System.out.println("OBS:status:" + java.util.Base64.getEncoder().encodeToString(status.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
		System.out.println("OBS:stock:" + Files.readString(path("townstock.json")));
		System.out.println("OBS:market:" + Files.readString(path("market.json")));
	}
	private static void failures() throws Exception
	{
		Manager manager = fresh("blocked-clock");
		Files.createDirectory(path("clock.txt")); snapshot(manager);
		check(Files.isRegularFile(root.resolve("LivingPopulation.json")) && Files.exists(path("gearorders.txt")), "native clock write catches its IO failure and permits snapshot saves");
		Files.delete(path("clock.txt")); snapshot(manager);
		check(Files.isRegularFile(path("clock.txt")), "native clock write retries");
		manager = fresh("blocked-status");
		Files.createDirectory(root.resolve("LivingPopulation.json"));
		snapshot(manager);
		check(Files.exists(path("clock.txt")) && Files.exists(path("gearorders.txt")), "unwritable status does not skip later saves");
		Files.delete(root.resolve("LivingPopulation.json")); snapshot(manager);
		check(Files.isRegularFile(root.resolve("LivingPopulation.json")), "status recovers on next snapshot");
		manager = fresh("locked-status");
		Path status = root.resolve("LivingPopulation.json"); Files.writeString(status, "unchanged");
		try (FileChannel channel = FileChannel.open(status, StandardOpenOption.WRITE); var lock = channel.lock())
		{
			snapshot(manager);
			check(Files.exists(path("gearorders.txt")), "locked status preserves later saves");
		}
		// FPC-491: only Windows locks are mandatory; elsewhere the lock is advisory and the write goes through.
		if (System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).startsWith("windows"))
		{
			check(Files.readString(status).isEmpty(), "baseline Windows write truncates before locked write fails");
		}
		else
		{
			check(Files.readString(status).contains("generatedAt"), "an advisory lock does not stop the status write");
		}
		System.out.println("OBS:locked-status-bytes:" + Files.size(status));
		snapshot(manager); check(Files.readString(status).contains("generatedAt"), "released lock recovers");
		manager = fresh("render-fails"); ExperienceData.fail = true;
		try { snapshot(manager); } finally { ExperienceData.fail = false; }
		check(Files.exists(path("clock.txt")), "clock persists despite render failure");
		check(!Files.exists(path("gearorders.txt")), "render failure aborts later operations");
		snapshot(manager); check(Files.exists(path("gearorders.txt")), "render failure recovers next pass");
		manager = fresh("stock-fails");
		((TownStock) get(manager, "_townStock")).add("Test", 11, 999, 7);
		Files.createDirectory(path("townstock.json")); snapshot(manager);
		check(!Files.exists(path("market.json")), "stock write failure aborts market");
		check(((TownStock) get(manager, "_townStock")).dirty(), "failed stock write stays dirty");
		Files.delete(path("townstock.json")); snapshot(manager);
		check(Files.exists(path("market.json")), "stock failure retries");
	}
	private static void market() throws Exception
	{
		Manager manager = fresh("market"); call(manager, "saveMarket");
		Files.writeString(path("market.json"), "sentinel");
		freezeTime(LivingClock.now() + 59_999L); call(manager, "saveMarket");
		check(Files.readString(path("market.json")).equals("sentinel"), "market throttles before 60 seconds");
		freezeTime(LivingClock.now() + 1L); call(manager, "saveMarket");
		check(!Files.readString(path("market.json")).equals("sentinel"), "market saves at exact boundary");
		manager = fresh("market-failure"); Files.createDirectory(path("market.json"));
		try { call(manager, "saveMarket"); throw new AssertionError("market IO failure swallowed"); }
		catch (java.io.IOException expected) { check(true, "market propagates IO failure"); }
		check(((Long) get(manager, "_marketSavedAt")) == LivingClock.now(), "failed write still advances throttle as baseline does");
		Files.delete(path("market.json")); call(manager, "saveMarket");
		check(!Files.exists(path("market.json")), "failed write is throttled until next window");
		freezeTime(LivingClock.now() + 60_000L); call(manager, "saveMarket");
		check(Files.exists(path("market.json")), "market recovers at next window");
		manager = fresh("snapshot-market-failure"); Files.createDirectory(path("market.json"));
		snapshot(manager);
		check(!Files.exists(path("gearorders.txt")), "market failure aborts subsequent snapshot saves");
		Files.delete(path("market.json")); snapshot(manager);
		check(!Files.exists(path("market.json")) && Files.exists(path("gearorders.txt")), "throttled failed market permits later saves next pass");
	}
	private static void world() throws Exception
	{
		Manager manager = fresh("world");
		RaidDirector raids = new RaidDirector(new Random(1), null);
		LivingClans clans = new LivingClans(new Random(2), new ColdBotDao());
		LivingSieges sieges = new LivingSieges(new Random(3), Map.of());
		set(manager, "_raids", raids); set(manager, "_clans", clans); set(manager, "_sieges", sieges);
		snapshot(manager);
		for (String file : List.of("raids.txt", "raidstats.txt", "clans.txt", "clanquests.txt", "sieges.txt"))
		{
			check(!Files.exists(path(file)), "clean world is not saved: " + file);
		}
		set(raids, "_dirty", true); set(raids.stats(), "_dirty", true);
		set(clans.book(), "_dirty", true); set(clans, "_questsDirty", true); set(sieges, "_dirty", true);
		snapshot(manager);
		for (String file : List.of("raids.txt", "raidstats.txt", "clans.txt", "clanquests.txt", "sieges.txt"))
		{
			check(Files.isRegularFile(path(file)), "dirty world saved: " + file);
			System.out.println("OBS:world:" + file + ":" + java.util.Base64.getEncoder().encodeToString(Files.readAllBytes(path(file))));
		}
		check(!clans.book().dirty() && !clans.questsDirty(), "successful clan saves mark clean");
		Files.delete(path("clans.txt")); Files.createDirectory(path("clans.txt"));
		set(clans.book(), "_dirty", true); snapshot(manager);
		check(clans.book().dirty(), "failed atomic clan save retains dirty state");
		Files.delete(path("clans.txt")); snapshot(manager);
		check(!clans.book().dirty(), "clan save retries successfully");
	}
	private static void shutdown() throws Exception
	{
		Manager manager = fresh("shutdown"); set(manager, "_closing", true);
		call(manager, "safeSnapshotTick"); check(!Files.exists(root.resolve("LivingPopulation.json")), "periodic snapshot stops when closing");
		set(manager, "_closing", false);
		CountDownLatch finalQueued = new CountDownLatch(1);
		var executor = new java.util.concurrent.ScheduledThreadPoolExecutor(1, r -> new Thread(r, "fixture-resolver"))
		{
			@Override public java.util.concurrent.Future<?> submit(Runnable work)
			{
				var result = super.submit(work); finalQueued.countDown(); return result;
			}
		};
		set(manager, "_executor", executor);
		CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
		executor.execute(() -> { entered.countDown(); try { release.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } });
		check(entered.await(5, TimeUnit.SECONDS), "in-progress resolver work entered");
		AtomicReference<Throwable> error = new AtomicReference<>();
		AtomicReference<String> thread = new AtomicReference<>();
		manager.atSync = () -> thread.set(Thread.currentThread().getName());
		Thread closer = new Thread(() -> { try { manager.closeForShutdown(); } catch (Throwable e) { error.set(e); } });
		try
		{
			closer.start();
			check(finalQueued.await(5, TimeUnit.SECONDS), "shutdown queued its final snapshot behind in-progress work");
			check((Boolean) get(manager, "_closing") && closer.isAlive(), "shutdown entered and still waits for resolver");
			check(!Files.exists(root.resolve("LivingPopulation.json")) && thread.get() == null, "final snapshot cannot overtake blocked resolver work");
			release.countDown(); closer.join(10_000);
			check(!closer.isAlive() && error.get() == null, "native shutdown finishes");
			check(executor.isTerminated(), "resolver terminated");
			check("fixture-resolver".equals(thread.get()), "final snapshot executed on resolver thread");
			check(Files.exists(root.resolve("LivingPopulation.json")) && Files.exists(path("gearorders.txt")), "final native snapshot persisted while closing");
		}
		finally { release.countDown(); executor.shutdownNow(); closer.join(10_000); }
	}
	public static void main(String[] args) throws Exception
	{
		List<String> logs = new java.util.ArrayList<>();
		java.util.logging.Handler capture = new java.util.logging.Handler()
		{
			@Override public void publish(java.util.logging.LogRecord record)
			{
				// writeAtomic uses a fresh UUID in its temporary filename. Normalize only that filename token and the fixture root.
				String message = record.getMessage().replace(System.getProperty("lw.test.root"), "<fixture>").replaceAll("\\.[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.tmp", ".<temp-id>.tmp");
				logs.add(record.getLoggerName() + "|" + record.getLevel() + "|" + message + "|" + (record.getThrown() == null ? "none" : record.getThrown().getClass().getName()));
			}
			@Override public void flush() { }
			@Override public void close() { }
		};
		java.util.logging.Logger logger = java.util.logging.Logger.getLogger(""); logger.addHandler(capture);
		rendering(); failures(); market(); world(); shutdown();
		logger.removeHandler(capture);
		for (String log : logs) { System.out.println("OBS:log:" + log); }
		System.out.println("Native snapshot: " + checks + " checks passed");
	}
}
