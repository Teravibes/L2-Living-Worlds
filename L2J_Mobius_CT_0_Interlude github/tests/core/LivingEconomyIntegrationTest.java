import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.gameserver.livingpop.*;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.item.type.EtcItemType;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.type.CrystalType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.item.type.WeaponType;
import org.l2jmobius.gameserver.model.itemcontainer.PlayerInventory;

/** Real DAO transactions and live weapon changes; only JDBC and inventory storage are isolated. */
public class LivingEconomyIntegrationTest
{
	private static int checks;
	private static long persistedStock;
	private static long persistedBot;
	private static String failure;
	private static CountDownLatch saving;
	private static CountDownLatch release;

	private static void check(boolean ok, String message)
	{
		checks++;
		if (!ok) { throw new AssertionError(message); }
	}

	private static Connection connection()
	{
		final long[] pending = {persistedStock, persistedBot};
		return (Connection) Proxy.newProxyInstance(LivingEconomyIntegrationTest.class.getClassLoader(), new Class<?>[] {Connection.class}, (p, m, a) ->
		{
			switch (m.getName())
			{
				case "prepareStatement": return statement((String) a[0], pending);
				case "getAutoCommit": return true;
				case "commit":
					if ("commit".equals(failure)) { throw new SQLException("Injected commit failure"); }
					persistedStock = pending[0]; persistedBot = pending[1]; return null;
				default: return defaultValue(m.getReturnType());
			}
		});
	}

	private static Object defaultValue(Class<?> type)
	{
		if (type == boolean.class) { return false; }
		if (type == int.class) { return 0; }
		return null;
	}

	private static PreparedStatement statement(String sql, long[] pending)
	{
		final Map<Integer, Object> params = new HashMap<>();
		final List<Map<Integer, Object>> batch = new ArrayList<>();
		return (PreparedStatement) Proxy.newProxyInstance(LivingEconomyIntegrationTest.class.getClassLoader(), new Class<?>[] {PreparedStatement.class}, (p, m, a) ->
		{
			final String name = m.getName();
			if (name.startsWith("set") && (a != null) && (a.length >= 2)) { params.put((Integer) a[0], a[1]); return null; }
			if (name.equals("executeUpdate"))
			{
				if ("row".equals(failure)) { throw new SQLException("Injected bot-row failure"); }
				pending[1] = ((Number) params.get(5)).longValue(); return 1;
			}
			if (name.equals("addBatch")) { batch.add(new HashMap<>(params)); return null; }
			if (name.equals("executeBatch"))
			{
				if (sql.startsWith("REPLACE"))
				{
					if ("stock".equals(failure)) { throw new SQLException("Injected listing failure"); }
					if ((saving != null) && !batch.isEmpty())
					{
						saving.countDown();
						if (!release.await(5, TimeUnit.SECONDS)) { throw new AssertionError("snapshot release timed out"); }
					}
					for (Map<Integer, Object> row : batch) { pending[0] = ((Number) row.get(4)).longValue(); }
				}
				return new int[batch.size()];
			}
			return defaultValue(m.getReturnType());
		});
	}

	private static void persistence() throws Exception
	{
		DatabaseFactory.connection = LivingEconomyIntegrationTest::connection;
		for (String point : List.of("row", "stock", "commit"))
		{
			persistedStock = 7; persistedBot = 0;
			final TownStock stock = new TownStock(); stock.add("Giran", TownStock.TRADER, 100, 7); stock.clean();
			final ColdBot bot = new ColdBot(); bot.setId(1); bot.setAdena(500);
			stock.stageSale(1, "Giran", 100, 10); bot.soldToTrader("Giran", 100);
			final ColdBotDao dao = new ColdBotDao(); dao.setTownStock(stock);
			failure = point;
			check(!dao.update(bot), point + " failure is reported");
			new TownStockDao().save(stock);
			check((persistedStock == 7) && (persistedBot == 0), point + " failure leaves restart state unchanged");
			check(stock.count("Giran", 100) == 7, "failed deposit stays invisible");
			failure = null;
			check(dao.update(bot), "sale retry succeeds");
			check((persistedStock == 17) && (persistedBot == 500), "retry persists both sides once");
			check(stock.count("Giran", 100) == 17, "commit publishes sale");
			check(dao.update(bot), "ordinary later save succeeds");
			new TownStockDao().save(stock);
			check(persistedStock == 17, "later saves cannot duplicate sale");
		}
		final TownStock stock = new TownStock(); stock.add("Giran", TownStock.TRADER, 100, 7);
		final ColdBot bot = new ColdBot(); bot.setId(2); bot.setAdena(600);
		stock.stageSale(2, "Giran", 100, 10); bot.soldToTrader("Giran", 100);
		final ColdBotDao dao = new ColdBotDao(); dao.setTownStock(stock);
		saving = new CountDownLatch(1); release = new CountDownLatch(1);
		final AtomicReference<Throwable> error = new AtomicReference<>();
		final Thread snapshot = new Thread(() -> { try { new TownStockDao().save(stock); } catch (Throwable e) { error.set(e); } });
		snapshot.start(); check(saving.await(5, TimeUnit.SECONDS), "snapshot reached JDBC");
		final Thread sale = new Thread(() -> { try { if (!dao.update(bot)) { throw new AssertionError("sale failed"); } } catch (Throwable e) { error.set(e); } });
		sale.start(); release.countDown(); snapshot.join(5000); sale.join(5000);
		check(!snapshot.isAlive() && !sale.isAlive() && (error.get() == null), "concurrent saves finish");
		check(persistedStock == 17, "older stock snapshot cannot overwrite committed sale");
		saving = null;
	}

	private static <T> T allocate(Class<T> type) throws Exception
	{
		final Class<?> unsafe = Class.forName("sun.misc.Unsafe");
		final Field field = unsafe.getDeclaredField("theUnsafe"); field.setAccessible(true);
		return type.cast(unsafe.getMethod("allocateInstance", Class.class).invoke(field.get(null), type));
	}
	private static void set(Object object, Class<?> type, String name, Object value) throws Exception
	{
		final Field field = type.getDeclaredField(name); field.setAccessible(true); field.set(object, value);
	}
	private static class Supplies extends PlayerInventory
	{
		Map<Integer, Integer> counts = new HashMap<>();
		List<Item> items = new ArrayList<>();
		Supplies(Player player) { super(player); }
		@Override public int getInventoryItemCount(int id, int enchant) { return counts.getOrDefault(id, 0); }
		@Override public Collection<Item> getItems() { return items; }
		@Override public Item getPaperdollItem(int slot) { return null; }
	}
	private static void liveSupplies() throws Exception
	{
		final Player player = allocate(Player.class);
		final Supplies inventory = new Supplies(player);
		inventory.counts.put(1835, 90); inventory.counts.put(1463, 12);
		set(player, Player.class, "_inventory", inventory);
		set(player, Player.class, "_activeSoulShots", new HashSet<>(List.of(1835)));
		final Weapon weapon = allocate(Weapon.class);
		set(weapon, ItemTemplate.class, "_crystalType", CrystalType.D);
		set(weapon, Weapon.class, "_type", WeaponType.SWORD);
		set(player, Player.class, "_fistsWeaponItem", weapon);
		final PhantomManager manager = allocate(PhantomManager.class);
		final Method changed = PhantomManager.class.getDeclaredMethod("livingWeaponChanged", Player.class, Weapon.class); changed.setAccessible(true);
		changed.invoke(manager, player, null);
		check(inventory.counts.equals(Map.of(1835, 90, 1463, 12)), "weapon upgrade preserves supply IDs and quantities");
		check(!player.getAutoSoulShot().contains(1835) && player.getAutoSoulShot().contains(1463), "auto-use switches only to existing matching shots");
		final long[] captured = manager.captureLivingConsumables(player);
		check(captured[0] == 12, "capture excludes old-grade shots");
		check(captured[captured.length - 1] == 1463, "capture labels matching shots with their actual item ID");
		final EtcItem smallArrow = allocate(EtcItem.class);
		set(smallArrow, EtcItem.class, "_type", EtcItemType.ARROW);
		set(smallArrow, ItemTemplate.class, "_itemId", 17);
		set(smallArrow, ItemTemplate.class, "_crystalType", CrystalType.NONE);
		final EtcItem gradeArrow = allocate(EtcItem.class);
		set(gradeArrow, EtcItem.class, "_type", EtcItemType.ARROW);
		set(gradeArrow, ItemTemplate.class, "_itemId", 1341);
		set(gradeArrow, ItemTemplate.class, "_crystalType", CrystalType.D);
		ItemData.items = new ItemTemplate[] {smallArrow, gradeArrow};
		for (ItemTemplate template : ItemData.items)
		{
			final Item item = allocate(Item.class);
			set(item, Item.class, "_itemTemplate", template);
			set(item, Item.class, "_itemId", template.getId());
			set(item, Item.class, "_count", template.getId() == 17 ? 900 : 20);
			inventory.items.add(item);
		}
		set(weapon, Weapon.class, "_type", WeaponType.BOW);
		changed.invoke(manager, player, null);
		check(inventory.items.get(0).getCount() == 900 && inventory.items.get(1).getCount() == 20, "bow upgrade preserves both arrow grades");
		final long[] bow = manager.captureLivingConsumables(player);
		check(bow[bow.length - 3] == 1341 && bow[bow.length - 2] == 20, "bow capture selects matching arrows even when old stack is larger");
		final Method kept = PhantomManager.class.getDeclaredMethod("isLivingSupply", Player.class, Item.class); kept.setAccessible(true);
		check(!(boolean) kept.invoke(null, player, inventory.items.get(0)), "old arrows are eligible for the carried bag and town sale");
		check((boolean) kept.invoke(null, player, inventory.items.get(1)), "usable arrows stay as combat supplies");
	}
	private static void coldRates() throws Exception
	{
		final var constructor = LivingPopulationManager.class.getDeclaredConstructor(); constructor.setAccessible(true);
		final LivingPopulationManager manager = constructor.newInstance();
		set(manager, LivingPopulationManager.class, "_travel", true);
		set(manager, LivingPopulationManager.class, "_config", LivingPopulationConfig.defaults());
		set(manager, LivingPopulationManager.class, "_travelConfig", TravelConfig.defaults());
		final Method rate = LivingPopulationManager.class.getDeclaredMethod("ratePerMinute", ZoneCombat.class, ColdBot.class, int.class, double.class, long.class, ColdEconomy.Params.class, Map.class);
		rate.setAccessible(true);
		final ColdBot bot = new ColdBot(); bot.setId(3); bot.setClassId(9); bot.setLevel(30); bot.setZone("Test");
		final ColdEconomy.Params economy = LivingPopulationConfig.defaults().economyParams();
		bot.setArrows(17, 0);
		check((double) rate.invoke(manager, ZoneCombat.off(), bot, 30, 12.0, 60_000L, economy, null) == 0, "actual flat-model rate stops an empty archer");
		bot.setArrows(17, 12);
		check((double) rate.invoke(manager, ZoneCombat.off(), bot, 30, 12.0, 60_000L, economy, null) == 2, "actual flat-model rate limits partially stocked archer");
		final var modelConstructor = ZoneCombat.class.getDeclaredConstructor(ZoneCombat.Params.class, Map.class, List.class, Map.class); modelConstructor.setAccessible(true);
		final var zone = new ZoneCombat.ZoneStats("Test", 20, 40, 30, 100, 100, 100, 100, 0, 80, 4, 0, 100, 0, 0, 0, 0);
		final ZoneCombat model = modelConstructor.newInstance(ZoneCombat.Params.defaults(), Map.of(), List.of(zone), Map.of());
		bot.setArrows(17, 0);
		check((double) rate.invoke(manager, model, bot, 30, 12.0, 60_000L, economy, Map.of("Test", 1)) == 0, "actual zone-model rate stops an empty archer");
		final Method cap = LivingPopulationManager.class.getDeclaredMethod("capToZone", ZoneCombat.class, ColdBot.class, double.class, Map.class); cap.setAccessible(true);
		check((double) cap.invoke(manager, model, bot, 1000.0, Map.of("Test", 4)) == 10, "deferred party respawn allocation is unchanged");
		set(manager, LivingPopulationManager.class, "_travel", false);
		check((double) rate.invoke(manager, ZoneCombat.off(), bot, 30, 12.0, 60_000L, null, null) == 12, "legacy mode without tracked supplies still works");
	}

	public static void main(String[] args) throws Exception
	{
		persistence(); liveSupplies(); coldRates();
		System.out.println("LivingEconomyIntegrationTest: " + checks + " checks passed");
	}
}
