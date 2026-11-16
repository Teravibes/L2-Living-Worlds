package org.l2jmobius.gameserver.livingpop;

import static org.l2jmobius.gameserver.livingpop.LivingPopulationFixture.*;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;
import org.l2jmobius.gameserver.managers.IdManager;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.creature.EffectList;
import org.l2jmobius.gameserver.model.actor.status.PlayerStatus;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.PlayerInventory;

/** Native cache, queue and detached cleanup behavior with controlled measurements and no player database. */
public class LivingPopulationRaidRuntimeTest
{
	private static Object invoke(Object owner,String name,Class<?>[] types,Object...args) throws Exception
	{
		Class<?> type=owner instanceof LivingPopulationManager ? LivingPopulationManager.class : owner.getClass();
		try { var method=type.getDeclaredMethod(name,types); method.setAccessible(true); return method.invoke(owner,args); }
		catch(NoSuchMethodException moved) { Object runtime=get(owner,"_raidRuntime"); var method=runtime.getClass().getDeclaredMethod(name,types); method.setAccessible(true); return method.invoke(runtime,args); }
	}
	private static Class<?> nested(String name) throws Exception
	{
		try { return Class.forName(LivingPopulationManager.class.getName()+"$"+name); }
		catch(ClassNotFoundException moved) { return Class.forName("org.l2jmobius.gameserver.livingpop.LivingPopulationRaidRuntime$"+name); }
	}
	private static Object holder() throws Exception { var constructor=nested("RaidMeasures").getDeclaredConstructor(); constructor.setAccessible(true); return constructor.newInstance(); }
	private static Object raidHost(Manager manager) throws Exception
	{
		Class<?> type=nested("RaidHost"),outer=type.getEnclosingClass(); Object owner=outer==LivingPopulationManager.class ? manager : get(manager,"_raidRuntime");
		var constructor=type.getDeclaredConstructor(outer,ZoneCombat.class); constructor.setAccessible(true); return constructor.newInstance(owner,ZoneCombat.off());
	}
	private static Manager fresh(String name) throws Exception
	{
		Manager manager=manager(Path.of(System.getProperty("lw.test.root")).resolve(name)); freezeTime(1_800_000_000_000L);
		set(manager,"_raidConfig",new RaidDirector.Config(1,80,5,5,60_000,60_000,120_000,1,RaidPlanner.Params.defaults(),false,Set.of(),false,false));
		return manager;
	}
	private static Player body(int id) throws Exception
	{
		Player body=allocate(Player.class); set(body,"_objectId",id); set(body,"_effectList",new EffectList(body)); set(body,"_inventory",new PlayerInventory(body)); set(body,"_status",new PlayerStatus(body)); return body;
	}
	@SuppressWarnings("unchecked")
	private static void disposal() throws Exception
	{
		Manager manager=fresh("disposal"); Player body=body(101); Object holder=holder(); ((Map<Player,Object>)get(manager,"_raidMeasures")).put(body,holder);
		Item item=allocate(Item.class); set(item,"_objectId",102); ((Set<Item>)get(body.getInventory(),"_items")).add(item);
		org.l2jmobius.gameserver.model.actor.instance.Pet pet=allocate(org.l2jmobius.gameserver.model.actor.instance.Pet.class); set(pet,"_objectId",103); set(pet,"_controlObjectId",104); set(pet,"_status",new org.l2jmobius.gameserver.model.actor.status.PetStatus(pet));
		((Map<Player,Object>)field(ColdBody.class,"PETS").get(null)).put(body,pet); IdManager.released.clear();
		synchronized(ColdBody.class) { invoke(manager,"disposeColdBody",new Class<?>[]{Player.class},body); }
		check(!((Map<?,?>)get(manager,"_raidMeasures")).containsKey(body) && ColdBody.petOf(body)==null,"body disposal removes measurements and owned pet");
		check(IdManager.released.containsAll(List.of(101,102,103,104)) && IdManager.released.size()==4,"native body/item/pet/control ids released once");
		check(!body.isSpawned() && org.l2jmobius.gameserver.model.World.getInstance().findObject(101)==null,"detached body never enters world");
		check(((TownStock)get(manager,"_townStock")).totals().isEmpty(),"detached resource cleanup changes no economy stock");
		System.out.println("OBS:raid-disposal:"+IdManager.released);
	}
	@SuppressWarnings("unchecked")
	private static void caches() throws Exception
	{
		Manager manager=fresh("cache"); IdManager.released.clear();
		Map<String,Player> cold=(Map<String,Player>)get(manager,"_coldBodies");
		synchronized(ColdBody.class) { for(int i=0;i<513;i++) { cold.put("body"+i,body(1000+i)); } }
		check(cold.size()==512 && !cold.containsKey("body0") && IdManager.released.equals(List.of(1000)),"native cold cache evicts/disposes eldest at exact bound");
		Map<String,Player> buffed=(Map<String,Player>)get(manager,"_raidBuffedBodies"),siege=(Map<String,Player>)get(manager,"_siegeRunBodies");
		int bound=((RaidDirector.Config)get(manager,"_raidConfig")).planner().maxSize();
		synchronized(ColdBody.class) { for(int i=0;i<=bound;i++) { buffed.put("buff"+i,body(2000+i)); siege.put("siege"+i,body(3000+i)); } }
		check(buffed.size()==bound && siege.size()==bound && cold.size()==512,"buff/siege bounds do not evict hunting bodies");
		check(IdManager.released.contains(2000) && IdManager.released.contains(3000),"buff and siege eviction dispose resources");
		Object holder=holder(); Map<String,Object> done=(Map<String,Object>)get(holder,"done"),gains=(Map<String,Object>)get(holder,"gains");
		for(int i=0;i<129;i++) { done.put("k"+i,i); gains.put("k"+i,i); }
		check(done.size()==129 && gains.size()==128 && !gains.containsKey("k0"),"buff gain LRU cannot push out plain measurements");
		Player dropped=cold.get("body1"); ((Map<Player,Object>)get(manager,"_raidMeasures")).put(dropped,holder);
		synchronized(ColdBody.class) { invoke(manager,"dropColdBody",new Class<?>[]{Player.class},dropped); }
		check(!cold.containsValue(dropped) && !((Map<?,?>)get(manager,"_raidMeasures")).containsKey(dropped),"failed hunting body removes cached body and measures");
		Map<String,long[]> failures=(Map<String,long[]>)get(manager,"_raidFails"); long now=LivingClock.now(); failures.put("pair",new long[]{2,now});
		check(!(Boolean)invoke(manager,"raidFailed",new Class<?>[]{String.class},"pair"),"two failures below original bound"); failures.put("pair",new long[]{3,now});
		check((Boolean)invoke(manager,"raidFailed",new Class<?>[]{String.class},"pair"),"three failures block pair"); failures.put("pair",new long[]{3,now-180_000});
		check(!(Boolean)invoke(manager,"raidFailed",new Class<?>[]{String.class},"pair") && !failures.containsKey("pair"),"failure record expires at original bound");
		System.out.println("OBS:raid-caches:"+cold.size()+":"+buffed.size()+":"+siege.size()+":"+done.size()+":"+gains.size());
		((Set<String>)get(holder,"pending")).add("dropped"); ((Map<Player,Object>)get(manager,"_raidMeasures")).put(cold.values().iterator().next(),holder); set(manager,"_raidPendingCount",2); set(manager,"_raidGainsQueued",1); ((Map<Integer,Long>)get(manager,"_raidGainWaiting")).put(1,now);
		manager.stop();
		check(cold.isEmpty() && buffed.isEmpty() && siege.isEmpty() && ((Map<?,?>)get(manager,"_coldRows")).isEmpty(),"stop clears every per-run native body/row cache");
		check(((Set<?>)get(holder,"pending")).isEmpty() && ((Map<?,?>)get(manager,"_raidMeasures")).isEmpty() && (Integer)get(manager,"_raidPendingCount")==0 && (Integer)get(manager,"_raidGainsQueued")==0,"stop drops pending keys and resets measurement counters");
		check(IdManager.released.size()==533 && new java.util.HashSet<>(IdManager.released).size()==533,"eviction and stop release all 533 detached body ids exactly once");
	}
	@SuppressWarnings("unchecked")
	private static void failedMeasurements() throws Exception
	{
		Manager manager=fresh("failed-measurements"); Object host=raidHost(manager); Map<Player,Object> owners=(Map<Player,Object>)get(manager,"_raidMeasures");
		Class<?>[] signature={nested("RaidMeasures"),Map.class,Player.class,Player.class,String.class,String.class,Supplier.class};
		for(int attempt=1;attempt<=3;attempt++)
		{
			Player body=body(5000+attempt); Object holder=holder(); Map<String,Object> done=(Map<String,Object>)get(holder,"done"); owners.put(body,holder); ((Map<String,Player>)get(manager,"_coldBodies")).put("bad"+attempt,body); ((Set<String>)get(holder,"pending")).add("key"); set(manager,"_raidPendingCount",1);
			invoke(host,"measureJob",signature,holder,done,body,body,"key","same-pair",(Supplier<Object>)()->{throw new IllegalStateException("injected measurement failure");});
			check(!owners.containsKey(body) && !((Map<?,?>)get(manager,"_coldBodies")).containsValue(body) && IdManager.released.contains(5000+attempt),"failed measurement drops and disposes played body");
			check(((Map<String,long[]>)get(manager,"_raidFails")).get("same-pair")[0]==attempt && done.isEmpty() && (Integer)get(manager,"_raidPendingCount")==0,"failed measurement counts once and drains pending");
		}
		Player body=body(5010); Object holder=holder(); Map<String,Object> done=(Map<String,Object>)get(holder,"done"); owners.put(body,holder); AtomicInteger played=new AtomicInteger();
		invoke(host,"measureJob",signature,holder,done,body,body,"key","same-pair",(Supplier<Object>)()->{played.incrementAndGet();return "unexpected";});
		check(played.get()==0 && done.isEmpty(),"failure-threshold pair is skipped without replaying timeline");
		ExecutorService rejected=java.util.concurrent.Executors.newSingleThreadExecutor(); rejected.shutdown();
		java.lang.reflect.Field worker;
		try { worker=field(LivingPopulationManager.class,"_raidMeasurer"); } catch(NoSuchFieldException moved) { worker=field(Class.forName("org.l2jmobius.gameserver.livingpop.LivingPopulationRaidRuntime"),"_raidMeasurer"); }
		worker.set(null,rejected); Map<String,Object> gains=(Map<String,Object>)get(holder,"gains");
		try
		{
			synchronized(ColdBody.class) { invoke(host,"enqueueRaid",signature,holder,gains,body,body,"rejected","rejected-pair",(Supplier<Object>)()->"unexpected"); }
			check(((Set<?>)get(holder,"pending")).isEmpty() && (Integer)get(manager,"_raidPendingCount")==0 && (Integer)get(manager,"_raidGainsQueued")==0,"rejected queue restores pending and gain counters");
		}
		finally { invoke(manager,"stopRaidMeasurer",new Class<?>[0]); }
		System.out.println("OBS:raid-failed:failures=3;played="+played.get()+";pending="+get(manager,"_raidPendingCount"));
	}
	@SuppressWarnings("unchecked")
	private static void measurements() throws Exception
	{
		Manager manager=fresh("measure"); Object host=raidHost(manager),holder=holder(); Player body=body(4001);
		Map<Player,Object> owners=(Map<Player,Object>)get(manager,"_raidMeasures"); owners.put(body,holder); Map<String,Object> done=(Map<String,Object>)get(holder,"done");
		Class<?>[] signature={nested("RaidMeasures"),Map.class,Player.class,Player.class,String.class,String.class,Supplier.class};
		ExecutorService worker=(ExecutorService)invoke(manager,"raidMeasurer",new Class<?>[0]); CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1); AtomicInteger calls=new AtomicInteger();
		try
		{
			worker.submit(()->{entered.countDown();try {release.await();}catch(InterruptedException e){Thread.currentThread().interrupt();}}); check(entered.await(5,TimeUnit.SECONDS),"actual measurement worker blocked deterministically");
			Supplier<Object> measurement=()->{check(Thread.holdsLock(ColdBody.class),"measurement retains original class monitor");calls.incrementAndGet();return "window";};
			invoke(host,"enqueueRaid",signature,holder,done,body,body,"key","pair",measurement); invoke(host,"enqueueRaid",signature,holder,done,body,body,"key","pair",measurement);
			check(((Integer)get(manager,"_raidPendingCount"))==1 && ((Set<?>)get(holder,"pending")).size()==1,"same queued key deduped");
			release.countDown(); worker.submit(()->{}).get(5,TimeUnit.SECONDS);
			check(done.get("key").equals("window") && calls.get()==1 && (Integer)get(manager,"_raidPendingCount")==0,"successful queued result stored once and pending drained");
			invoke(host,"enqueueRaid",signature,holder,done,body,body,"key","pair",measurement); worker.submit(()->{}).get(5,TimeUnit.SECONDS); check(calls.get()==2,"direct requeue after pending drain preserves existing caller-controlled remeasurement");
			Set<String> pending=(Set<String>)get(holder,"pending"); pending.add("late"); set(manager,"_raidPendingCount",1); owners.put(body,holder());
			invoke(host,"measureJob",signature,holder,done,body,body,"late","late-pair",measurement);
			check(!done.containsKey("late") && calls.get()==2 && pending.isEmpty() && (Integer)get(manager,"_raidPendingCount")==0,"late job cannot apply to replacement holder/run");
			owners.put(body,holder); set(manager,"_raidPendingCount",2048); invoke(host,"enqueueRaid",signature,holder,done,body,body,"full","full-pair",measurement);
			check(pending.isEmpty() && !done.containsKey("full"),"original queue bound defers excess work"); set(manager,"_raidPendingCount",0);
			worker.submit(()->{check(Thread.currentThread().isDaemon() && Thread.currentThread().getPriority()==Thread.MIN_PRIORITY && Thread.currentThread().getName().equals("LivingPopulation-RaidMeasure"),"worker identity priority and daemon policy");}).get(5,TimeUnit.SECONDS);
		}
		finally { release.countDown(); invoke(manager,"stopRaidMeasurer",new Class<?>[0]); check(worker.awaitTermination(5,TimeUnit.SECONDS),"measurement worker terminates on stop"); }
		ExecutorService restarted=(ExecutorService)invoke(manager,"raidMeasurer",new Class<?>[0]); check(restarted!=worker && !restarted.isShutdown(),"restart owns new executor"); invoke(manager,"stopRaidMeasurer",new Class<?>[0]);
		System.out.println("OBS:raid-measures:"+done+":calls="+calls.get()+":pending="+get(manager,"_raidPendingCount"));
	}
	private static void droppedQueue() throws Exception
	{
		Manager manager=fresh("dropped-queue"); ExecutorService worker=(ExecutorService)invoke(manager,"raidMeasurer",new Class<?>[0]); CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1); AtomicInteger queued=new AtomicInteger();
		try
		{
			worker.submit(()->{entered.countDown();try {release.await();}catch(InterruptedException e){Thread.currentThread().interrupt();}});
			check(entered.await(5,TimeUnit.SECONDS),"in-progress measurement entered before stop"); worker.submit(queued::incrementAndGet);
			invoke(manager,"stopRaidMeasurer",new Class<?>[0]); check(worker.awaitTermination(5,TimeUnit.SECONDS) && queued.get()==0,"stop interrupts active worker and drops queued work");
			ExecutorService restarted=(ExecutorService)invoke(manager,"raidMeasurer",new Class<?>[0]); restarted.submit(()->{}).get(5,TimeUnit.SECONDS);
			check(restarted!=worker && queued.get()==0,"new worker does not replay dropped old-run work");
		}
		finally { release.countDown(); invoke(manager,"stopRaidMeasurer",new Class<?>[0]); }
		System.out.println("OBS:raid-dropped:oldQueued="+queued.get());
	}
	public static void main(String[] args) throws Exception
	{
		disposal(); caches(); measurements(); failedMeasurements(); droppedQueue();
		System.out.println("Raid runtime: "+checks+" checks passed");
	}
}
