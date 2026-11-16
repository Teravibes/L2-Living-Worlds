package org.l2jmobius.gameserver.livingpop;

import static org.l2jmobius.gameserver.livingpop.LivingPopulationFixture.*;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.type.CrystalType;
import org.l2jmobius.gameserver.model.item.type.EtcItemType;
import org.l2jmobius.gameserver.model.item.type.WeaponType;

/** Real storage and manager payments on identical isolated catalogs for both revisions. */
public class LivingPopulationStorageIntegrationTest
{
	private static Manager fresh(String name) throws Exception
	{
		ItemData.items.clear(); ItemData.lookup = id -> { }; PlayerTemplateData.templates.clear();
		EconomyLedger.get().clear(); freezeTime(1_800_000_000_000L);
		return manager(Path.of(System.getProperty("lw.test.root")).resolve(name));
	}
	private static ColdLife.Storage storage(Manager manager) throws Exception { return (ColdLife.Storage) get(manager, "_storage"); }
	private static ItemTemplate item(int id, int price, int weight) throws Exception
	{
		EtcItem item = allocate(EtcItem.class);
		set(item, "_itemId", id); set(item, "_name", "Item" + id); set(item, "_referencePrice", price);
		set(item, "_weight", weight); set(item, "_stackable", true); set(item, "_sellable", true);
		set(item, "_tradeable", true); set(item, "_crystalType", CrystalType.NONE);
		set(item, "_bodyPart", BodyPart.NONE); set(item, "_type", EtcItemType.MATERIAL);
		ItemData.items.put(id, item); return item;
	}
	private static void limits() throws Exception
	{
		Manager manager = fresh("limits"); ColdLife.Storage storage = storage(manager); ColdBot bot = bot(1);
		PlayerConfig.INVENTORY_MAXIMUM_NO_DWARF = 80; PlayerConfig.INVENTORY_MAXIMUM_DWARF = 100;
		PlayerConfig.WAREHOUSE_SLOTS_NO_DWARF = 100; PlayerConfig.WAREHOUSE_SLOTS_DWARF = 120;
		bot.setSkills(SkillPlanner.encode(Map.of(1372, 2, 1371, 3)));
		check(storage.carryLimit(bot) == 87, "fishing inventory bonus uses actual learned rank");
		check(storage.warehouseLimit(bot) == 118, "fishing warehouse bonus uses actual learned rank");
		bot.setRace("Dwarf"); check(storage.carryLimit(bot) == 107, "dwarf inventory with fishing");
		check(storage.warehouseLimit(bot) == 138, "dwarf warehouse with fishing");
		bot.setGear(LivingGear.encode(Map.of(LivingGear.Slot.WEAPON, 100)));
		bot.addPotions(LivingSupplies.POTION_IDS[0], 2); bot.addPotions(LivingSupplies.POTION_IDS[1], 3);
		check(storage.carryLimit(bot) == 105, "worn gear and extra potion kind consume slots");
		PlayerConfig.INVENTORY_MAXIMUM_DWARF = 0; bot.setSkills("");
		check(storage.carryLimit(bot) == 0, "capacity never negative");
		Path data = Path.of(org.l2jmobius.gameserver.config.ServerConfig.DATAPACK_ROOT.toString(), "data/stats");
		Files.createDirectories(data); Files.writeString(data.resolve("statBonus.xml"), "<list><CON><stat value=\"1\" bonus=\"1.5\"/></CON></list>");
		PlayerTemplate template = allocate(PlayerTemplate.class); set(template, "_baseCON", 1);
		PlayerTemplateData.templates.put(0, template);
		field(storage.getClass(), "_conBonus").set(null, null);
		PlayerConfig.ALT_WEIGHT_LIMIT = 2;
		item(100, 100, 40);
		item(LivingSupplies.POTION_IDS[0], 10, 5); item(LivingSupplies.POTION_IDS[1], 10, 7);
		item(17, 10, 2); item(736, 10, 3); item(1835, 10, 1);
		bot.setArrows(17, 4); bot.setEscapes(2); bot.setShotItem(1835); bot.setSoulshots(9);
		long expected = (long) Math.floor(1.5 * 69000 * 2) * 50 / 100 - 40 - 2 * 5 - 3 * 7 - 4 * 2 - 2 * 3 - 9;
		check(storage.loadLimit(bot) == expected, "native CON budget subtracts gear and every supply");
		PlayerConfig.ALT_WEIGHT_LIMIT = 1;
		check(storage.loadLimit(bot) == expected - 51_750, "live weight config read without reconstructing storage");
		bot.setSoulshots(1_000_000); check(storage.loadLimit(bot) == 0, "overweight budget clamped");
		PlayerTemplateData.templates.clear(); check(storage.loadLimit(bot) == Long.MAX_VALUE, "missing template disables weight cap");
		PlayerTemplateData.templates.put(0, template); field(storage.getClass(), "_conBonus").set(null, null);
		Files.delete(data.resolve("statBonus.xml"));
		check(storage.loadLimit(bot) == Long.MAX_VALUE, "missing weight table uses slot-only fallback");
		Files.writeString(data.resolve("statBonus.xml"), "broken");
		check(storage.loadLimit(bot) == Long.MAX_VALUE, "failed table remains cached as empty");
		System.out.println("OBS:weight:" + expected + ":slots=105:fallback=" + Long.MAX_VALUE);
	}
	private static void catalog() throws Exception
	{
		Manager manager = fresh("catalog"); ColdLife.Storage storage = storage(manager); var catalog = storage.catalog();
		check(catalog.vendorPrice(999) == 0 && catalog.weight(999) == 0 && !catalog.stackable(999), "missing item catalog fallbacks");
		check(storage.name(999) == null && storage.crystalItems().yield(999) == null, "missing name and crystal fallback");
		check(storage.usedPrice(999) == 0 && storage.stockPrice(999) == 0, "missing prices default zero");
		ItemTemplate entry = item(100, 101, -4);
		check(catalog.vendorPrice(100) == 50 && catalog.weight(100) == 0 && catalog.stackable(100), "rounding and invalid weight");
		set(entry, "_questItem", true); check(catalog.vendorPrice(100) == 0, "quest item cannot be sold");
		set(entry, "_questItem", false); set(entry, "_sellable", false);
		check(catalog.vendorPrice(100) == 0, "unsellable item cannot be sold");
		check(storage.market(bot(1), null) == null, "missing town has no market");
		check(storage.market(bot(1), "Test").vendorOnly(999), "missing item is vendor-only");
		check(storage.buyStock(bot(1), "Test", 999, 10) == 0, "unpriced stock cannot be purchased");
	}
	private static void purchases() throws Exception
	{
		Manager manager = fresh("purchases"); ColdLife.Storage storage = storage(manager); item(100, 100, 1);
		TownStock stock = (TownStock) get(manager, "_townStock");
		ColdBot buyer = bot(1), sellerA = bot(2), sellerB = bot(3); buyer.setAdena(250);
		bots(manager).addAll(List.of(buyer, sellerA, sellerB));
		stock.add("Test", 2, 100, 1); stock.add("Test", 3, 100, 3);
		check(storage.buyStock(buyer, "Test", 100, 10) == 2, "partial purchase bounded by funds");
		check(buyer.getAdena() == 50 && buyer.getItems().held(100) == 2, "buyer money and bag updated");
		check(sellerA.getAdena() == 1100 && sellerB.getAdena() == 1100, "actual manager splits owner payments");
		check(stock.count("Test", 100) == 2 && manager.syncs == 1, "stock removed and shops refreshed once");
		check(storage.buyStock(buyer, "Test", 100, 1) == 0, "insufficient funds has no effects");
		buyer.setAdena(10_000); check(storage.buyStock(buyer, "Test", 100, 10) == 2, "partial purchase bounded by availability");
		stock.add("Test", TownStock.TRADER, 100, 5);
		PlayerRequests requests = (PlayerRequests) get(manager, "_requests");
		requests.open(7, "Buyer", 20, 200, Map.of(100, 4L), LivingClock.now());
		check(storage.buyStock(buyer, "Test", 100, 10) == 1, "player reservations retained");
		check(stock.count("Test", 100) == 4, "reserved stock remains");
		check(!storage.buyUsed(buyer, "Test", 100, 100), "used purchase cannot consume reserved trader stock");
		set(manager, "_requests", new PlayerRequests());
		long before = buyer.getAdena();
		check(storage.buyUsed(buyer, "Test", 100, 100), "used gear purchase consumes a free trader item");
		check(buyer.getAdena() == before, "buyUsed leaves deduction to its caller, as baseline does");
		check(stock.count("Test", TownStock.TRADER, 100) == 3, "used purchase takes one only");
		check(storage.buyFromTrader(buyer, "Test", List.of(999, 100)) == 100, "catalog miss skipped before valid trader purchase");
		check(buyer.getAdena() == before - 100, "trader purchase deducts reference-price floor");
		set(manager, "_traders", new LivingPopulationManager.TraderConfig(400, 5, 250, Map.of()));
		check(storage.traderPrice(100) == 200 && storage.stockPrice(100) == 200, "live trader pricing read by existing storage");
		TownStock replacement = new TownStock(); replacement.add("Other", TownStock.TRADER, 100, 8);
		set(manager, "_townStock", replacement); check(storage.stocked("Other", 100) == 8, "live stock replacement read");
		manager.setBotItems(false, 1, 1, 1); check(get(manager, "_storage") == null, "disabled storage is null");
		manager.setBotItems(true, 2, 75, 90); ColdLife.Storage next = storage(manager);
		check(next != storage && next.futureGearLevels() == 2 && next.townAt() == 0.9, "re-enabled storage gets fresh configuration");
		check(next.stocked("Other", 100) == 8, "world stock survives storage replacement");
		System.out.println("OBS:payments:" + sellerA.getAdena() + ":" + sellerB.getAdena() + ":bag=" + buyer.getItems().held(100));
	}
	private static void equipment() throws Exception
	{
		Manager manager = fresh("equipment"); ColdLife.Storage storage = storage(manager); ColdBot buyer = bot(1);
		Weapon sword = allocate(Weapon.class);
		set(sword, "_itemId", 200); set(sword, "_name", "Fixture Sword"); set(sword, "_referencePrice", 1000);
		set(sword, "_weight", 50); set(sword, "_tradeable", true); set(sword, "_sellable", true);
		set(sword, "_crystalType", CrystalType.D); set(sword, "_bodyPart", BodyPart.R_HAND);
		set(sword, "_type", WeaponType.SWORD); ItemData.items.put(200, sword);
		GearCatalog gear = new GearCatalog(true, 10); set(manager, "_gear", gear);
		check(gear.piece(200) != null, "native gear catalog recognizes fixture sword");
		TownStock stock = (TownStock) get(manager, "_townStock"); stock.add("Test", TownStock.TRADER, 200, 2);
		stock.add("Test", 99, 200, 1);
		check(storage.usedGear("Test").equals(Map.of(200, 2L)), "only trader-owned equipment is offered as used");
		((PlayerRequests) get(manager, "_requests")).open(7, "Buyer", 20, 300, Map.of(200, 1L), LivingClock.now());
		check(storage.usedGear("Test").equals(Map.of(200, 1L)), "reserved equipment excluded from offered quantity");
		check(storage.buyUsed(buyer, "Test", 200, storage.usedPrice(200)), "actual equipment bought through production storage");
		check(stock.count("Test", TownStock.TRADER, 200) == 1 && stock.count("Test", 99, 200) == 1, "equipment purchase preserves reserved and private stock");
		check(!storage.buyUsed(buyer, "Test", 200, 1000), "equipment reservation blocks another purchase");
	}
	private static final class FailingPayment extends HotColdHandoff
	{
		FailingPayment() { super(new ColdBotDao()); }
		@Override public boolean payHot(long id, long adena)
		{
			if (id == 3) { throw new IllegalStateException("injected second payment failure"); }
			return false;
		}
	}
	private static void partialFailures() throws Exception
	{
		Manager manager = fresh("failure"); ColdLife.Storage storage = storage(manager); item(100, 100, 1);
		ColdBot buyer = bot(1), sellerA = bot(2), sellerB = bot(3);
		bots(manager).addAll(List.of(buyer, sellerA, sellerB));
		TownStock stock = (TownStock) get(manager, "_townStock");
		stock.add("Test", 2, 100, 1); stock.add("Test", 3, 100, 1);
		set(manager, "_handoff", new FailingPayment());
		try { storage.buyStock(buyer, "Test", 100, 2); throw new AssertionError("payment failure swallowed"); }
		catch (IllegalStateException expected) { check(true, "payment failure propagates"); }
		check(buyer.getAdena() == 800 && stock.count("Test", 100) == 0, "baseline partial mutation before payment failure retained");
		check(sellerA.getAdena() == 1100 && sellerB.getAdena() == 1000, "first owner paid before second fails");
		check(buyer.getItems().held(100) == 0 && manager.syncs == 0, "bag and shop sync occur after payments");
		System.out.println("OBS:payment-failure:" + buyer.getAdena() + ":" + sellerA.getAdena() + ":" + sellerB.getAdena() + ":" + buyer.getItems().held(100));
		set(manager, "_handoff", new HotColdHandoff(new ColdBotDao()));
		stock.add("Test", 2, 100, 1);
		manager.atSync = () -> { throw new IllegalStateException("injected sync failure"); };
		try { storage.buyStock(buyer, "Test", 100, 1); throw new AssertionError("sync failure swallowed"); }
		catch (IllegalStateException expected) { check(true, "sync failure propagates"); }
		check(buyer.getAdena() == 700 && buyer.getItems().held(100) == 1 && sellerA.getAdena() == 1200, "sync failure preserves already applied purchase");
		ItemData.lookup = id -> { throw new IllegalArgumentException("injected catalog failure"); };
		try { storage.buyStock(buyer, "Test", 100, 1); throw new AssertionError("catalog failure swallowed"); }
		catch (IllegalArgumentException expected) { check(true, "catalog failure propagates"); }
		finally { ItemData.lookup = id -> { }; }
		check(buyer.getAdena() == 700 && buyer.getItems().held(100) == 1, "catalog failure before mutation");
	}
	public static void main(String[] args) throws Exception
	{
		limits(); catalog(); purchases(); equipment(); partialFailures();
		System.out.println("Native storage: " + checks + " checks passed");
	}
}
