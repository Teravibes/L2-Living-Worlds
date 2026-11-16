package org.l2jmobius.gameserver.livingpop;

import static org.l2jmobius.gameserver.livingpop.LivingPopulationFixture.*;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.item.EtcItem;

/** Same native Workshop contract exercised before and after extraction. */
public class LivingPopulationWorkshopTest
{
	private static ColdLife.Workshop workshop(Manager manager, LivingPopulationManager.MerchantConfig config) throws Exception
	{
		try
		{
			var method = LivingPopulationManager.class.getDeclaredMethod("newWorkshop", LivingPopulationManager.MerchantConfig.class, int.class);
			method.setAccessible(true);
			return (ColdLife.Workshop) method.invoke(manager, config, 20);
		}
		catch (NoSuchMethodException original)
		{
			Class<?> type = Class.forName(LivingPopulationManager.class.getName() + "$MerchantWorkshop");
			var constructor = type.getDeclaredConstructor(LivingPopulationManager.class, LivingPopulationManager.MerchantConfig.class, int.class);
			constructor.setAccessible(true);
			return (ColdLife.Workshop) constructor.newInstance(manager, config, 20);
		}
	}
	public static void main(String[] args) throws Exception
	{
		freezeTime(1_800_000_000_000L); EconomyLedger.get().clear(); ItemData.items.clear();
		Manager manager = manager(Path.of(System.getProperty("lw.test.root")));
		var config = new LivingPopulationManager.MerchantConfig(ShotCrafting.Prices.standard(), 1234L, 2.5, 37L, 3, 2.0);
		set(manager, "_merchant", config);
		ColdLife.Workshop view = workshop(manager, config);
		check(view != workshop(manager, config), "each context constructs its own workshop");
		check(view.prices() == config.prices() && view.craftMs() == 1234L && view.maxCrafts() == 37L && view.hoursOfStock() == 2.5, "captured context tuning");
		check(view.isleMinCrafts() == 0 && view.gearParams() == null, "optional gear disabled");
		check(view.gearMarket(0.5) == null && view.gearMarket(0.5, 1) == null && view.gearRecipes().isEmpty(), "disabled gear uses no market");
		check(view.gearBot(99) == null && view.gearOrder(99) == null && view.gearCrafting(99) == null && view.gearWishes().isEmpty(), "missing gear identities");
		check(!view.suppliesShot(-123) && view.buyBack(-123, 1) == -1, "invalid recipe");
		ColdBot seller = bot(1); seller.setName(ShotCrafting.MERCHANT); seller.setAdena(100_000);
		ColdBot hunter = bot(2); hunter.setCarry(1463, 7, "Test");
		bots(manager).addAll(List.of(seller, hunter));
		check(view.gearBot(1) == seller && view.crafterName(1).equals(seller.getName()), "live population references");
		check(view.crafterName(99).equals(ShotCrafting.MERCHANT), "missing crafter name fallback");
		check(view.gearFunds(1) == 100_000 && view.inFlight(1463, 1) == 7 && view.inFlight(1463, 2) == 0, "funds and excluded carrier");
		TownStock stock = (TownStock) get(manager, "_townStock");
		ShotCrafting.Recipe recipe = ShotCrafting.RECIPES.get(0); int shot = recipe.shotItemId(); String town = recipe.saleTown();
		check(!view.suppliesShot(shot), "no supply without stock or known crafter recipe");
		view.list(town, 1, shot, 10);
		check(stock.count(town, shot) == 10 && view.onSale(town, shot) == 10 && view.suppliesShot(shot) && manager.syncs == 1, "listed shots and shop refresh");
		check(!view.buyShots(town, shot, 11, 10) && stock.count(town, shot) == 10, "insufficient stock purchase is unchanged");
		check(view.buyShots(town, shot, 2, 10) && stock.count(town, shot) == 8 && seller.getAdena() == 100_020, "shot owner payment");
		long expected = 2 * ShotCrafting.floorPrice(recipe, config.prices());
		check(view.buyBack(shot, 2) == expected && seller.getAdena() == 100_020 - expected && stock.count(town, shot) == 10, "cold merchant buyback");
		check(view.buyBack(shot, 0) == -1, "empty buyback");
		seller.setAdena(0);
		check(view.buyBack(shot, 2) == -1 && stock.count(town, shot) == 10, "refused buyback leaves stock unchanged");
		var changed = new LivingPopulationManager.MerchantConfig(new ShotCrafting.Prices(1, 1, 1, 1, 1, 1, 1), 999L, 8, 1, 1, 1);
		set(manager, "_merchant", changed); seller.setAdena(100_000);
		long changedTotal = 3 * ShotCrafting.floorPrice(recipe, changed.prices());
		check(view.buyBack(shot, 3) == changedTotal, "buyback reads current manager prices");
		check(view.prices() == config.prices() && view.craftMs() == 1234, "context prices remain captured");
		set(manager, "_merchant", null);
		check(view.buyBack(shot, 1) == -1, "disabled merchant blocks existing context buyback");
		set(manager, "_crystalFallback", false); check(!view.crystalFallback(), "fallback reads live flag");
		set(manager, "_crystalFallback", true); check(view.crystalFallback(), "fallback changes live");
		check(view.recipePrice(999999) == Long.MAX_VALUE && view.recipeTown(999999, town) == null, "missing recipe catalog and town");
		stock.add("Other", 1, 999999, 2);
		check(view.recipeTown(999999, "Other").equals("Other") && view.recipeTown(999999, town).equals("Other"), "preferred and alternate recipe town");
		check(view.buyRecipe("Other", 999999, 100) && seller.getAdena() == 100_100 - changedTotal, "recipe owner paid once");
		check(!view.buyRecipe("Absent", 999999, 100), "missing recipe stock refused");
		check(view.wantRecipe(hunter, town, 987654, LivingClock.now()), "first want is posted");
		check(!view.wantRecipe(hunter, town, 987654, LivingClock.now()), "duplicate want not posted");
		GearOrders orders = (GearOrders) get(manager, "_gearOrders");
		orders.wish(2, 20, 501, 1000, LivingClock.now());
		check(view.gearWishes().size() == 1 && view.gearOrder(2).productId() == 501, "wish visible through same state");
		view.gearClear(2); check(view.gearOrder(2) == null, "clear wish");
		orders.wish(2, 20, 501, 1000, LivingClock.now()); orders.accept(2, 1, 1000, 100, 10, town, LivingClock.now());
		check(view.gearCrafting(1) != null, "accepted order visible");
		view.gearReady(2, town, LivingClock.now());
		check(view.gearOrder(2).state() == GearOrders.State.READY && stock.count(town, 1, 501) == 1, "ready adds crafted product");
		check(!view.gearTrade(2, "Wrong", 501, 900) && !view.gearTrade(2, town, 502, 900), "trade mismatches refused");
		check(view.gearTrade(2, town, 501, 900) && view.gearOrder(2) == null && stock.count(town, 1, 501) == 0, "ready trade settles once");
		check(!view.gearTrade(2, town, 501, 900), "settlement replay refused");
		check(!view.gearPlayerBusy(), "no player request blocks bot work");
		EtcItem material = allocate(EtcItem.class); set(material, "_itemId", 100); set(material, "_referencePrice", 100); ItemData.items.put(100, material);
		var gearRecipe = new GearCrafting.Recipe(900, 501, 1, Map.of(100, 2), 1, 1);
		var quote = new GearCrafting.Quote(gearRecipe, 100, 0, 500, 0, 0.5);
		orders.wish(2, 20, 501, 1000, LivingClock.now()); hunter.setAdena(0);
		check(view.gearAccept(seller, orders.of(2), quote, 100, 10, LivingClock.now()) == null && orders.of(2).state() == GearOrders.State.WISH, "advance refusal precedes material collection");
		hunter.setAdena(1000); long fundsBefore = seller.getAdena();
		check(view.gearAccept(seller, orders.of(2), quote, 100, 10, LivingClock.now()) == null && hunter.getAdena() == 1000 && seller.getAdena() == fundsBefore, "missing stock refunds advance");
		stock.add(town, 1, 100, 2);
		check(view.gearAccept(seller, orders.of(2), quote, 100, 10, LivingClock.now()) != null, "stock-backed acceptance");
		check(hunter.getAdena() == 900 && stock.count(town, 100) == 0 && seller.getAdena() == fundsBefore + 100, "one advance and exact material payment");
		check(orders.of(2).state() == GearOrders.State.CRAFTING, "accepted order state");
		view.gearReady(2, town, LivingClock.now());
		check(view.gearTrade(2, town, 501, 400) && !view.gearTrade(2, town, 501, 400), "crafted settlement cannot replay");
		long before = stock.count(town, shot); manager.atSync = () -> { throw new IllegalStateException("workshop sync injected"); };
		try { view.list(town, 1, shot, 4); throw new AssertionError("sync exception swallowed"); }
		catch (IllegalStateException expectedFailure) { check(stock.count(town, shot) == before + 4, "list mutation precedes sync failure"); }
		System.out.println("OBS:workshop:" + stock.count(town, shot) + ":" + seller.getAdena() + ":" + view.craftMs() + ":" + manager.syncs);
		System.out.println("Workshop: " + checks + " checks passed");
	}
}
