import java.lang.reflect.Field;
import java.util.List;
import java.util.Map;
import org.l2jmobius.gameserver.livingpop.*;

/** Same facade and state assertions run against the baseline and extracted core. */
public class LivingPopulationStorageTest
{
	private static int checks;
	private static void check(boolean value) { checks++; if (!value) { throw new AssertionError("check " + checks); } }
	private static Object get(Object owner, String name) throws Exception
	{
		try { Field f = owner.getClass().getDeclaredField(name); f.setAccessible(true); return f.get(owner); }
		catch (NoSuchFieldException moved)
		{
			Field f = owner.getClass().getDeclaredField("_orders"); f.setAccessible(true);
			Object orders = f.get(owner); f = orders.getClass().getDeclaredField(name); f.setAccessible(true);
			return f.get(orders);
		}
	}
	public static void main(String[] args) throws Exception
	{
		var constructor = LivingPopulationManager.class.getDeclaredConstructor(); constructor.setAccessible(true);
		LivingPopulationManager manager = constructor.newInstance();
		ColdLife.Storage storage = (ColdLife.Storage) get(manager, "_storage");
		ColdBot bot = new ColdBot(); bot.setId(42); bot.setName("StorageFixture");
		TownStock stock = (TownStock) get(manager, "_townStock");
		check(storage.futureGearLevels() == 5); check(storage.townAt() == 0.8);
		check(!storage.storeOpen(bot)); check(!storage.storeStale(bot));
		check(!storage.openStore(bot, "Test", List.of(), List.of()));
		check(storage.openStore(bot, "Test", List.of(new BotStores.Line(100, 7, 10)), List.of()));
		check(storage.storeOpen(bot)); check(stock.count("Test", 42, 100) == 7);
		stock.take("Test", 42, 100, 3);
		check(storage.closeStore(bot).equals(Map.of(100, 4L)));
		check(!storage.storeOpen(bot)); check(storage.closeStore(bot).isEmpty());
		stock.add("Test", TownStock.TRADER, 100, 9);
		check(storage.stocked("Test", 100) == 9); check(storage.stocked(null, 100) == 0);
		check(storage.stockFor("Test", 100) == 9);
		PlayerRequests requests = (PlayerRequests) get(manager, "_requests");
		requests.open(7, "Buyer", 20, 200, Map.of(100, 4L), 1L);
		check(storage.stocked("Test", 100) == 5);
		check(storage.stockFor("Test", 100) == 5);
		Field shops = manager.getClass().getDeclaredField("_townStockShops"); shops.setAccessible(true);
		shops.setBoolean(manager, false); check(storage.stocked("Test", 100) == 0);
		check(storage.market(bot, "Test") == null);
		shops.setBoolean(manager, true); check(storage.stocked("Test", 100) == 5);
		org.l2jmobius.gameserver.config.PlayerConfig.INVENTORY_MAXIMUM_NO_DWARF = 80;
		org.l2jmobius.gameserver.config.PlayerConfig.INVENTORY_MAXIMUM_DWARF = 100;
		org.l2jmobius.gameserver.config.PlayerConfig.WAREHOUSE_SLOTS_NO_DWARF = 100;
		org.l2jmobius.gameserver.config.PlayerConfig.WAREHOUSE_SLOTS_DWARF = 120;
		bot.setRace("Human"); check(storage.carryLimit(bot) == 75); check(storage.warehouseLimit(bot) == 100);
		bot.setRace("Dwarf"); check(storage.carryLimit(bot) == 95); check(storage.warehouseLimit(bot) == 120);
		manager.setBotItems(false, 0, 0, 0); check(get(manager, "_storage") == null);
		manager.setBotItems(true, -4, 0, 150);
		ColdLife.Storage replacement = (ColdLife.Storage) get(manager, "_storage");
		check(replacement.futureGearLevels() == 0); check(replacement.townAt() == 1.0);
		check(replacement != storage); check(!replacement.storeOpen(bot));
		System.out.println("Storage: " + checks + " behavior checks passed");
	}
}
