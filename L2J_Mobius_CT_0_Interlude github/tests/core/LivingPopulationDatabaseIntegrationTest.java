package org.l2jmobius.gameserver.livingpop;

import static org.l2jmobius.gameserver.livingpop.LivingPopulationFixture.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;
import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.type.CrystalType;
import org.l2jmobius.gameserver.model.item.type.EtcItemType;

/** Real MariaDB and real pool/DAO; catalogs and the world are isolated test boundaries. */
public class LivingPopulationDatabaseIntegrationTest
{
	private static Path state;
	private static void sql(String command) throws Exception
	{
		try (Connection connection = DatabaseFactory.getConnection(); var statement = connection.createStatement()) { statement.execute(command); }
	}
	private static Manager loaded() throws Exception
	{
		Manager manager = manager(state); freezeTime(1_800_000_000_000L);
		set(manager, "_stockSaving", true);
		ColdBotDao dao = (ColdBotDao) get(manager, "_dao");
		TownStock stock = (TownStock) get(manager, "_townStock"); dao.setTownStock(stock);
		check(new TownStockDao().load(stock), "real town stock loads");
		bots(manager).addAll(dao.loadAll());
		call(manager, "loadRequests"); call(manager, "loadGearOrders");
		return manager;
	}
	private static void catalog() throws Exception
	{
		EtcItem item = allocate(EtcItem.class);
		set(item, "_itemId", 100); set(item, "_name", "RuntimeMaterial"); set(item, "_referencePrice", 100);
		set(item, "_stackable", true); set(item, "_sellable", true); set(item, "_tradeable", true);
		set(item, "_crystalType", CrystalType.NONE); set(item, "_bodyPart", BodyPart.NONE); set(item, "_type", EtcItemType.MATERIAL);
		ItemData.items.put(100, item);
	}
	private static void seed() throws Exception
	{
		Manager manager = loaded(); check(bots(manager).isEmpty(), "seed schema is fresh");
		ColdBotDao dao = (ColdBotDao) get(manager, "_dao");
		ColdBot seller = bot(0); seller.setName("RuntimeSeller");
		ColdBot buyer = bot(0); buyer.setName("RuntimeBuyer");
		check(dao.insert(seller) && dao.insert(buyer), "real generated-key inserts");
		bots(manager).addAll(List.of(seller, buyer));
		TownStock stock = (TownStock) get(manager, "_townStock"); stock.add("Test", seller.getId(), 100, 10);
		ColdLife.Storage storage = (ColdLife.Storage) get(manager, "_storage");
		check(storage.buyStock(buyer, "Test", 100, 2) == 2, "native storage purchase on database-backed bots");
		check(dao.update(buyer) && dao.update(seller), "purchase rows persist");
		PlayerRequests requests = (PlayerRequests) get(manager, "_requests");
		requests.open(9000, "RuntimeRequester", 20, 200, Map.of(100, 3L), LivingClock.now());
		GearOrders orders = (GearOrders) get(manager, "_gearOrders");
		orders.wish(buyer.getId(), 20, 200, 300, LivingClock.now());
		orders.accept(buyer.getId(), seller.getId(), 300, 100, 1000, "Test", LivingClock.now());
		orders.ready(buyer.getId(), "Test", LivingClock.now());
		call(manager, "writeSnapshot");
		check(!stock.dirty(), "snapshot commits real town stock");
		check(Files.exists(state.resolve("LivingPopulation-gearrequests.txt")), "request state written");
		check(Files.exists(state.resolve("LivingPopulation-gearorders.txt")), "order state written");
		observe(manager);
	}
	private static void observe(Manager manager) throws Exception
	{
		check(bots(manager).size() == 2, "no duplicate bot rows after restart");
		ColdBot seller = bots(manager).stream().filter(b -> b.getName().equals("RuntimeSeller")).findFirst().orElseThrow();
		ColdBot buyer = bots(manager).stream().filter(b -> b.getName().equals("RuntimeBuyer")).findFirst().orElseThrow();
		check(seller.getAdena() == 1200 && buyer.getAdena() == 800, "balances survive without duplicate payment");
		check(buyer.getItems().held(100) == 2, "inventory survives without duplicate delivery");
		TownStock stock = (TownStock) get(manager, "_townStock");
		check(stock.count("Test", 100) == 8, "town stock survives without duplicate removal");
		PlayerRequests requests = (PlayerRequests) get(manager, "_requests");
		GearOrders orders = (GearOrders) get(manager, "_gearOrders");
		check(requests.reserved(-1L).equals(Map.of(100, 3L)), "request reservation restored");
		check(orders.of(buyer.getId()).state() == GearOrders.State.READY && orders.of(buyer.getId()).due() == 200, "ready gear order restored");
		System.out.println("OBS:runtime:" + seller.getId() + ":" + seller.getAdena() + ":" + buyer.getId() + ":" + buyer.getAdena() + ":" + buyer.getItems().held(100) + ":" + stock.count("Test", 100));
		System.out.println("OBS:requests:" + java.util.Base64.getEncoder().encodeToString(requests.encode().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
		System.out.println("OBS:orders:" + java.util.Base64.getEncoder().encodeToString(orders.encode().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
	}
	private static void rollback() throws Exception
	{
		for (String point : List.of("row", "stock"))
		{
			Manager manager = loaded(); ColdBot buyer = bots(manager).get(1);
			ColdBotDao dao = (ColdBotDao) get(manager, "_dao");
			TownStock stock = (TownStock) get(manager, "_townStock");
			buyer.setAdena(801);
			((ColdLife.Storage) get(manager, "_storage")).toTrader(buyer, "Rollback", 100, 10);
			String table = point.equals("row") ? "living_population_bots" : "living_town_listings";
			String event = point.equals("row") ? "UPDATE" : "INSERT";
			sql("CREATE TRIGGER acceptance_reject BEFORE " + event + " ON " + table + " FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='acceptance injected " + point + " failure'");
			try
			{
				check(!dao.update(buyer), "real MariaDB rejects " + point + " write");
				ColdBot persisted = dao.loadAll().stream().filter(b -> b.getId() == buyer.getId()).findFirst().orElseThrow();
				TownStock persistedStock = new TownStock(); check(new TownStockDao().load(persistedStock), "rollback stock reload");
				check(persisted.getAdena() == 800 && persistedStock.count("Rollback", 100) == 0, "InnoDB rollback keeps both durable sides unchanged");
			}
			finally { sql("DROP TRIGGER acceptance_reject"); }
			check(dao.update(buyer), "real transaction retries after trigger removal");
			check(dao.update(buyer), "later retry cannot duplicate staged deposit");
			TownStock saved = new TownStock(); check(new TownStockDao().load(saved), "saved stock loads");
			check(saved.count("Rollback", 100) == 10, "one durable deposit after retries");
			// Restore the deliberately changed fixture before the next failure case.
			buyer.setAdena(800); check(dao.update(buyer), "restore fixture balance");
			sql("DELETE FROM living_town_listings WHERE town='Rollback'");
		}
		observe(loaded());
	}
	private static void interrupted() throws Exception
	{
		Manager manager = loaded();
		manager.atSync = () -> Runtime.getRuntime().halt(91);
		call(manager, "writeSnapshot");
		throw new AssertionError("snapshot interruption was not reached");
	}
	private static void verify() throws Exception
	{
		Manager manager = loaded(); observe(manager);
		// Reproduce a torn monitor write and orphan temporary file in the isolated state copy.
		Files.writeString(state.resolve("LivingPopulation.json"), "{\"generatedAt\":");
		Files.writeString(state.resolve("LivingPopulation-clans.txt.orphan.tmp"), "interrupted temporary write");
		set(manager, "_executor", Executors.newSingleThreadScheduledExecutor());
		manager.closeForShutdown();
		check(Files.readString(state.resolve("LivingPopulation.json")).endsWith("}"), "final snapshot repairs torn monitor output");
		observe(loaded());
	}
	public static void main(String[] args) throws Exception
	{
		state = Path.of(args[1]).toAbsolutePath();
		DatabaseFactory.init("config");
		try
		{
			try (Connection connection = DatabaseFactory.getConnection(); var statement = connection.createStatement(); var result = statement.executeQuery("SELECT @@hostname,VERSION(),DATABASE()"))
			{
				check(result.next() && result.getString(1).equals(args[2]) && result.getString(2).contains("MariaDB") && result.getString(3).startsWith("lw_acceptance_"), "connection belongs to the explicitly created disposable MariaDB container/schema");
			}
			catalog();
			switch (args[0])
			{
				case "seed": seed(); break;
				case "rollback": rollback(); break;
				case "interrupt": interrupted(); break;
				case "verify": verify(); break;
				default: throw new IllegalArgumentException("Unknown database phase");
			}
			System.out.println("MariaDB " + args[0] + ": " + checks + " checks passed");
		}
		finally { DatabaseFactory.close(); }
	}
}
