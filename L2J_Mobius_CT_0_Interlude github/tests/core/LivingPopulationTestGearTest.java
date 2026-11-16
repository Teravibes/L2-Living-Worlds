package org.l2jmobius.gameserver.livingpop;

import static org.l2jmobius.gameserver.livingpop.LivingPopulationFixture.*;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.util.ArrayDeque;
import java.util.Map;
import java.util.Queue;
import java.util.Set;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.PlayerInventory;
import org.l2jmobius.gameserver.data.xml.ItemData;

/** Actual administrative paths; captured game dispatch permits deterministic late-callback tests. */
public class LivingPopulationTestGearTest
{
	private static int writes;
	private static final class Supplies extends PlayerInventory
	{
		final Map<Integer, Integer> given = new java.util.HashMap<>();
		Supplies(Player player) { super(player); }
		@Override public int getInventoryItemCount(int id, int enchant) { return given.getOrDefault(id, 0); }
		@Override public Item addItem(ItemProcessType process, int id, int count, Player actor, Object reference) { given.merge(id, count, Integer::sum); return null; }
	}
	private static final class Gear extends GearCatalog
	{
		boolean empty;
		Gear() { super(false, 20); }
		@Override public LivingGear.Fit fit(int classId) { return new LivingGear.Fit("LIGHT", Set.of("SWORD"), false, false, 1); }
		@Override public Map<LivingGear.Slot, Integer> kit(LivingGear.Fit fit, int grade, GearRules.Wearer wearer) { return empty ? Map.of() : Map.of(LivingGear.Slot.WEAPON, 200 + grade); }
		@Override public LivingGear.Piece piece(int id) { return new LivingGear.Piece(id, "Kit" + id, LivingGear.Kind.WEAPON, id >= 200 ? id - 200 : 0, "SWORD", false, false, false, 20, 0, 0, 0, 10); }
	}
	private static final class GameQueue extends ThreadPoolExecutor
	{
		final Queue<Runnable> captured = new ArrayDeque<>();
		GameQueue() { super(1, 1, 1, TimeUnit.SECONDS, new LinkedBlockingQueue<>()); }
		@Override public void execute(Runnable task) { captured.add(task); }
		void runOne() { Runnable task = captured.remove(); task.run(); }
	}
	private static Connection connection()
	{
		return (Connection) Proxy.newProxyInstance(LivingPopulationTestGearTest.class.getClassLoader(), new Class<?>[] {Connection.class}, (proxy, method, args) ->
		{
			if (method.getName().equals("prepareStatement"))
			{
				return Proxy.newProxyInstance(LivingPopulationTestGearTest.class.getClassLoader(), new Class<?>[] {PreparedStatement.class}, (p, m, a) ->
				{
					if (m.getName().equals("executeUpdate")) { writes++; return 1; }
					if (m.getName().startsWith("set") || m.getName().equals("close")) { return null; }
					throw new AssertionError("Unexpected test-gear statement operation " + m.getName());
				});
			}
			if (method.getName().equals("close")) { return null; }
			throw new AssertionError("Unexpected test-gear connection operation " + method.getName());
		});
	}
	private static String command(Manager manager, int grade, boolean release) throws Exception
	{
		LinkedBlockingQueue<String> replies = new LinkedBlockingQueue<>();
		var reply = (java.util.function.Consumer<String>) text -> replies.add(Thread.currentThread().getName() + ":" + text);
		String immediate = release ? manager.testGearRelease(reply) : manager.testGear(grade, null, reply);
		check(immediate.equals("Working on it..."), "command queues on population executor");
		String response = replies.poll(5, TimeUnit.SECONDS);
		check(response != null && response.startsWith("FixturePopulation:"), "reply uses original population execution path");
		return response.substring(response.indexOf(':') + 1);
	}
	private static void drain(ScheduledThreadPoolExecutor executor) throws Exception { executor.submit(() -> { }).get(5, TimeUnit.SECONDS); }
	@SuppressWarnings("unchecked")
	public static void main(String[] args) throws Exception
	{
		Path root = Path.of(System.getProperty("lw.test.root")); Manager manager = manager(root); freezeTime(1_800_000_000_000L);
		DatabaseFactory.connection = LivingPopulationTestGearTest::connection;
		check(manager.testGear(1, null, text -> { throw new AssertionError("unexpected reply"); }).equals("The simulation is not running."), "disabled dispatcher");
		check(manager.testGearRelease(text -> { }).equals("The simulation is not running."), "disabled release");
		ScheduledThreadPoolExecutor executor = new ScheduledThreadPoolExecutor(1, task -> new Thread(task, "FixturePopulation")); set(manager, "_executor", executor);
		GameQueue game = new GameQueue(); var poolField = field(ThreadPool.class, "INSTANT_POOL"); Object previousPool = poolField.get(null); poolField.set(null, game);
		Map<Integer, Player> players = (Map<Integer, Player>) field(World.class, "_allPlayers").get(null);
		ColdBot bot = bot(51); bot.setCharId(9901); bot.setGear(LivingGear.encode(Map.of(LivingGear.Slot.WEAPON, 100))); bot.setRewardClaimed(false); bots(manager).add(bot);
		Gear gear = new Gear();
		try
		{
			Player human = allocate(Player.class); PlayerTemplate template = allocate(PlayerTemplate.class); set(template, "_playerClass", PlayerClass.FIGHTER); set(human, "_template", template); set(human, "_skills", new java.util.concurrent.ConcurrentHashMap<>());
			Supplies supplies = new Supplies(human); set(human, "_inventory", supplies);
			int mageShot = LivingSupplies.shotIdForGrade(10, 1, true);
			for (int id : new int[] {1463, mageShot, 1539, 736}) { EtcItem item = allocate(EtcItem.class); set(item, "_itemId", id); ItemData.items.put(id, item); }
			manager.stockTestConsumables(human, 1); check(supplies.given.equals(Map.of(1463, 10000, 1539, 200, 736, 5)), "real player fighter supply amounts");
			manager.stockTestConsumables(human, 1); check(supplies.given.get(1463) == 10000 && supplies.given.get(1539) == 200, "repeated player supplies only top up deficits");
			set(template, "_playerClass", PlayerClass.MAGE); manager.stockTestConsumables(human, 1); check(supplies.given.get(mageShot) == 5000, "mage blessed spiritshot amount");
			manager.onPlayerLevel(human, 1, 80); check(supplies.given.get(mageShot) == 5000, "clientless level event skipped");
			check(command(manager, 1, false).startsWith("Bots do not keep gear per slot"), "gear-disabled command wording");
			manager.onPlayerLevel(null, 1, 80); manager.setTestGearAll(-1); manager.onPlayerLevel(null, 1, 80);
			set(manager, "_gear", gear); String own = bot.getGear();
			bot.setHotLock(true); check(command(manager, 1, false).contains("1 skipped while going live or cooling"), "handoff gap is busy"); bot.setHotLock(false);
			gear.empty = true; check(command(manager, 1, false).contains("1 skipped (no set"), "missing kit skipped"); gear.empty = false;
			check(command(manager, 1, false).startsWith("1 bot(s) now wear a held D test set"), "cold bot dresses");
			check(manager.testGearHeld() == 1 && ColdLife.heldGear() == 1 && bot.isRewardClaimed(), "hold and reward suppression active");
			check(LivingGear.decode(bot.getGear()).get(LivingGear.Slot.WEAPON) == 201 && bot.getSoulshots() == 10000 && bot.getShotItem() == 1463, "test kit and fighter supply quantities");
			Path saved = root.resolve("LivingPopulation-testgear.txt"); String expected = "51\t" + own + "\treward=0\n";
			check(Files.readString(saved).equals(expected), "saved original gear and reward bytes");
			command(manager, 2, false); check(Files.readString(saved).equals(expected), "repeated dress keeps first backup");
			Path temporary = saved.resolveSibling(saved.getFileName() + ".tmp"); Files.createDirectory(temporary);
			command(manager, 2, false); check(Files.readString(saved).equals(expected) && manager.testGearHeld() == 1, "failed atomic temporary write keeps prior backup and hold");
			Files.delete(temporary); call(manager, "saveTestGear"); check(Files.readString(saved).equals(expected), "later atomic save recovers");
			manager.setTestGearAll(1); call(manager, "safeTestGearTick"); check(LivingGear.decode(bot.getGear()).get(LivingGear.Slot.WEAPON) == 202, "automatic pass leaves manually dressed bot alone");
			check(command(manager, 0, true).startsWith("1 bot(s) are given their own gear back"), "cold release wording");
			check(bot.getGear().equals(own) && !bot.isRewardClaimed() && manager.testGearHeld() == 0 && ColdLife.heldGear() == 0 && !Files.exists(saved), "cold release restores original state and deletes backup");
			manager.setTestGearAll(LivingPopulationManager.TEST_GEAR_OFF); call(manager, "safeTestGearTick"); check(bot.getGear().equals(own), "disabled timed pass");
			manager.setTestGearAll(-1); bot.setLevel(20); call(manager, "safeTestGearTick"); check(LivingGear.decode(bot.getGear()).get(LivingGear.Slot.WEAPON) == 201, "automatic level-fit kit");
			int before = writes; call(manager, "safeTestGearTick"); check(writes == before, "unchanged auto kit not dressed twice");
			bot.setSoulshots(1); call(manager, "safeTestGearTick"); check(bot.getSoulshots() == 10000, "low test supplies topped up");
			bot.setLevel(40); call(manager, "safeTestGearTick"); check(LivingGear.decode(bot.getGear()).get(LivingGear.Slot.WEAPON) == 202 && Files.readString(saved).equals(expected), "automatic grade update retains original backup");
			Files.writeString(saved, Files.readString(saved) + "not-an-id\tbad\n");
			Manager restart = manager(root); bots(restart).add(bot); call(restart, "loadTestGear"); check(restart.testGearHeld() == 1, "hold restored while malformed line is skipped");
			set(restart, "_gear", gear); set(restart, "_executor", executor); command(restart, 0, true); check(!bot.isRewardClaimed() && bot.getGear().equals(own), "restored hold releases original reward and gear");
			command(manager, 1, false);
			Player player = allocate(Player.class); set(player, "_objectId", 9901); players.put(9901, player); bot.setHotLock(true);
			Set<Long> pending = (Set<Long>) get(get(manager, "_handoff"), "_pending"); pending.add(51L);
			check(command(manager, 0, true).contains("backup is kept"), "live release keeps hold while game callback is pending");
			check(game.captured.size() == 1 && manager.testGearHeld() == 1, "live gear dispatch remains separate from population executor");
			command(manager, 2, false); check(game.captured.size() == 2, "new dressing queued after pending release");
			bot.setHotLock(false); pending.remove(51L); players.remove(9901);
			game.runOne(); drain(executor); check(manager.testGearHeld() == 1, "stale release callback cannot lift newer hold");
			game.runOne(); drain(executor); check(LivingGear.decode(bot.getGear()).get(LivingGear.Slot.WEAPON) == 202 && manager.testGearHeld() == 1, "cooled dressing returns through population executor");
			command(manager, 0, true); check(manager.testGearHeld() == 0 && !bot.isRewardClaimed(), "later release completes normally");
			command(manager, 1, false); players.put(9901, player); bot.setHotLock(true); pending.add(51L); command(manager, 0, true);
			set(manager, "_executor", null); bot.setHotLock(false); pending.remove(51L); players.remove(9901); game.runOne();
			check(manager.testGearHeld() == 1 && Files.exists(saved), "stopping before fallback preserves hold and backup");
			set(manager, "_executor", executor); command(manager, 0, true); check(manager.testGearHeld() == 0 && !Files.exists(saved), "restart retry releases retained hold");
			executor.shutdown(); check(manager.testGear(1, null, text -> { }).equals("The simulation is stopping."), "rejected population dispatch wording");
			System.out.println("OBS:test-gear:" + bot.getGear() + ":reward=" + bot.isRewardClaimed() + ":holds=" + manager.testGearHeld() + ":writes=" + writes);
			System.out.println("Test gear: " + checks + " checks passed");
		}
		finally { set(manager, "_executor", null); executor.shutdownNow(); game.shutdownNow(); poolField.set(null, previousPool); players.remove(9901); ColdLife.holdGear(51, false); }
	}
}
