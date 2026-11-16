package org.l2jmobius.gameserver.livingpop;

import static org.l2jmobius.gameserver.livingpop.LivingPopulationFixture.*;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** Lifecycle characterizations executed unchanged against original and extracted cores. */
public class LivingPopulationLifecycleTest
{
	private static LivingPopulationConfig config(LivingPopulationConfig source, Map<String, Object> changes) throws Exception
	{
		var components = LivingPopulationConfig.class.getRecordComponents();
		Class<?>[] types = new Class<?>[components.length]; Object[] values = new Object[components.length];
		for (int i = 0; i < components.length; i++)
		{
			types[i] = components[i].getType(); values[i] = changes.getOrDefault(components[i].getName(), components[i].getAccessor().invoke(source));
		}
		return LivingPopulationConfig.class.getDeclaredConstructor(types).newInstance(values);
	}
	public static void main(String[] args) throws Exception
	{
		Manager manager = manager(Path.of(System.getProperty("lw.test.root")));
		LivingPopulationConfig original = (LivingPopulationConfig) get(manager, "_config");
		manager.start(null);
		check(get(manager, "_config") == original, "null start preserves config");
		check(get(manager, "_executor") == null, "null start creates no executor");
		LivingPopulationConfig disabled = config(original, Map.of("enabled", false));
		manager.start(disabled, null);
		check(get(manager, "_config") == disabled, "disabled start installs config before guard");
		TravelConfig defaultTravel = (TravelConfig) get(manager, "_travelConfig");
		check(defaultTravel.enabled() == TravelConfig.defaults().enabled() && defaultTravel.zonesFile().equals(TravelConfig.defaults().zonesFile()), "null travel uses defaults");
		check(!((AtomicBoolean) get(manager, "_started")).get(), "disabled start leaves started false");
		check(get(manager, "_executor") == null, "disabled start creates no executor");
		LivingPopulationConfig enabled = config(original, Map.of("enabled", true));
		((AtomicBoolean) get(manager, "_started")).set(true);
		manager.start(enabled, TravelConfig.defaults());
		check(get(manager, "_config") == enabled, "repeated start still updates config before guard");
		check(get(manager, "_executor") == null, "repeated start does not schedule");
		((AtomicBoolean) get(manager, "_started")).set(false);
		Object handoff = get(manager, "_handoff"); set(manager, "_handoff", null);
		try { manager.start(enabled); throw new AssertionError("missing handoff should fail assembly"); }
		catch (NullPointerException expected) { check(true, "partial assembly failure propagates"); }
		finally { set(manager, "_handoff", handoff); }
		check(((AtomicBoolean) get(manager, "_started")).get(), "baseline partial failure retains started guard");
		check(get(manager, "_executor") == null, "partial failure precedes executor creation");
		((AtomicBoolean) get(manager, "_started")).set(false);
		var executor = Executors.newSingleThreadScheduledExecutor();
		set(manager, "_executor", executor);
		CountDownLatch entered = new CountDownLatch(1), release = new CountDownLatch(1);
		executor.execute(() -> { entered.countDown(); try { release.await(); } catch (InterruptedException e) { Thread.currentThread().interrupt(); } });
		check(entered.await(5, TimeUnit.SECONDS), "pending resolver entered");
		Thread closer = new Thread(manager::closeForShutdown); closer.start();
		long until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
		while (!(boolean) get(manager, "_closing") && System.nanoTime() < until) { Thread.onSpinWait(); }
		check((boolean) get(manager, "_closing"), "close publishes closing before resolver wait");
		check(closer.isAlive(), "close waits for pending resolver");
		release.countDown(); closer.join(10_000);
		check(!closer.isAlive() && executor.isTerminated(), "close drains resolver and ends executor");
		check(get(manager, "_executor") == executor, "close retains executor identity as baseline");
		check(java.nio.file.Files.isRegularFile(Path.of(enabled.snapshotFile())), "close writes final snapshot");
		manager.stop();
		check(get(manager, "_executor") == null, "stop clears executor");
		check(!((AtomicBoolean) get(manager, "_started")).get(), "stop resets started guard");
		check((boolean) get(manager, "_closing"), "stop retains baseline closing flag");
		manager.start(disabled);
		check(get(manager, "_executor") == null && !((AtomicBoolean) get(manager, "_started")).get(), "disabled restart stays unscheduled");
		System.out.println("OBS:lifecycle:null,disabled,repeated,partial-failure,pending-close,stop,disabled-restart");
		System.out.println("Lifecycle: " + checks + " checks passed");
	}
}
