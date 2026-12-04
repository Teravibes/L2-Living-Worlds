package org.l2jmobius.gameserver.livingpop;

import static org.l2jmobius.gameserver.livingpop.LivingPopulationFixture.*;
import java.lang.reflect.InvocationTargetException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.stat.PlayerStat;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.itemcontainer.PlayerInventory;

/** Real request/order orchestration with native player identity and isolated inventory funds. */
public class LivingPopulationOrdersTest
{
	private static final long NOW = 1_800_000_000_000L;
	private static final class Funds extends PlayerInventory
	{
		int funds = 10000;
		Funds(Player player) { super(player); }
		@Override public int getAdena() { return funds; }
	}
	private static Object invoke(Manager manager, String name, Class<?>[] types, Object... args) throws Exception
	{
		var method = LivingPopulationManager.class.getDeclaredMethod(name, types); method.setAccessible(true);
		try { return method.invoke(manager, args); }
		catch (InvocationTargetException failure) { if (failure.getCause() instanceof Exception cause) { throw cause; } throw failure; }
	}
	private static String answer(Manager manager, Player player, ColdBot merchant, String text) throws Exception
	{
		return (String) invoke(manager, "requestAnswer", new Class<?>[] { Player.class, ColdBot.class, String.class, String.class }, player, merchant, text, text.toLowerCase(java.util.Locale.ROOT));
	}
	private static void item(int id, String name, long price) throws Exception
	{
		EtcItem item = allocate(EtcItem.class); set(item, "_itemId", id); set(item, "_name", name); set(item, "_referencePrice", (int) price); ItemData.items.put(id, item);
	}
	public static void main(String[] args) throws Exception
	{
		Path root = Path.of(System.getProperty("lw.test.root")); Manager manager = manager(root); freezeTime(NOW); EconomyLedger.get().clear(); ItemData.items.clear();
		var params = new GearCrafting.Params(10000, 0.5, 1, 1, 1, 0.5, 0.7, 1000, 1000);
		set(manager, "_merchant", new LivingPopulationManager.MerchantConfig(ShotCrafting.Prices.standard(), 100, 1, 10, 1, 1, params, 0));
		ColdBot merchant = bot(1); merchant.setName(ShotCrafting.MERCHANT); merchant.setClassId(57); merchant.setLevel(40); merchant.addGearRecipe(900); bots(manager).add(merchant); // a Warsmith: only gear crafters take jobs (FPC-636)
		var recipe = new GearCrafting.Recipe(900, 501, 1, Map.of(100, 2), 1, 1); set(manager, "_gearRecipeList", List.of(recipe));
		item(100, "Material", 100); item(501, "Test Blade", 1000);
		TownStock stock = (TownStock) get(manager, "_townStock"); stock.add("Test", 1, 100, 2);
		Player player = allocate(Player.class); set(player, "_objectId", 9000); set(player, "_name", "RequestPlayer");
		Funds funds = new Funds(player); set(player, "_inventory", funds); PlayerStat stats = new PlayerStat(player); set(stats, "_level", (byte) 20); set(player, "_stat", stats);
		PlayerRequests requests = (PlayerRequests) get(manager, "_requests"); GearOrders orders = (GearOrders) get(manager, "_gearOrders");
		check(answer(manager, player, merchant, "status").equals("You have nothing with me."), "empty status wording");
		check(answer(manager, player, merchant, "trade").equals("Nothing of yours is ready."), "empty trade wording");
		check(answer(manager, player, merchant, "cancel").equals("You have no request with me."), "empty cancel wording");
		check(answer(manager, player, merchant, "craft").startsWith("I craft to order: gear, and materials and shots too."), "help wording");
		check(answer(manager, player, merchant, "craft unknown").contains("I don't know a piece called that."), "exact name required");
		String opened = answer(manager, player, merchant, "craft 501"); check(opened.startsWith("I can make that for about "), "request creation succeeds");
		check(requests.reserved(-1).equals(Map.of(100, 2L)) && orders.of(9000).state() == GearOrders.State.WISH, "player materials reserved and wish queued");
		check(orders.of(9000).botLevel() == 998 && requests.of(9000).name().equals("RequestPlayer"), "player priority and identity");
		check(answer(manager, player, merchant, "craft 501").equals("You already have an order with me. Whisper 'status'."), "duplicate request refused");
		check(answer(manager, player, merchant, "status").equals("Your request is in my queue."), "wish status wording");
		check(answer(manager, player, merchant, "cancel").equals("Done, I've released the materials.") && requests.reserved(-1).isEmpty() && orders.of(9000) == null, "cancel releases reservation");
		check(answer(manager, player, merchant, "craft 501").startsWith("I can only take one request from you an hour."), "cancel preserves cooldown");
		freezeTime(NOW + 3_600_001L); funds.funds = 0;
		check(answer(manager, player, merchant, "craft 501").startsWith("That would cost more than you have on you."), "insufficient player funds");
		freezeTime(NOW + 7_200_002L); funds.funds = 10000;
		check(answer(manager, player, merchant, "craft Test Blade").startsWith("I can make that for about "), "exact name accepted after cooldown");
		check(requests.ask(9000, LivingClock.now()), "reservation asks for confirmation");
		check(answer(manager, player, merchant, "yes").equals("Good, I'll start on it as soon as I'm free.") && requests.of(9000) != null, "yes retains request");
		orders.accept(9000, 1, 500, 100, 100, "Test", LivingClock.now());
		check(answer(manager, player, merchant, "cancel").startsWith("I've already started yours"), "started order cannot cancel");
		check(answer(manager, player, merchant, "status").equals("I'm making it now."), "crafting status wording");
		requests.spend(9000, 200, Map.of(100, 2L)); requests.remove(9000); orders.ready(9000, "Test", LivingClock.now()); stock.add("Test", 1, 501, 1);
		check(answer(manager, player, merchant, "status").equals("It's ready in Test: whisper 'trade' when you are there with 400 adena."), "ready status wording");
		check(answer(manager, player, merchant, "trade").equals("Come to Test first, then whisper 'trade'."), "trade without handoff context refused");
		call(manager, "saveRequests"); call(manager, "saveGearOrders");
		Manager restart = manager(root); call(restart, "loadRequests"); call(restart, "loadGearOrders");
		check(((PlayerRequests) get(restart, "_requests")).encode().equals(requests.encode()) && ((GearOrders) get(restart, "_gearOrders")).encode().equals(orders.encode()), "restart preserves request expenditure and ready order bytes");
		freezeTime(LivingClock.now() + PlayerRequests.HOLD_MS + 1); call(manager, "expireGearOrders");
		check(orders.of(9000) == null && requests.owed().get(9000L) == 100L, "offline expired order owes advance");
		check(stock.count("Test", 1, 501) == 0 && stock.count("Test", 1, 100) == 4, "expired piece returns recorded materials");
		call(manager, "expireGearOrders"); call(manager, "payOwed"); check(requests.owed().get(9000L) == 100L, "offline retry never duplicates refund");
		orders.wish(9000, 998, 501, 500, LivingClock.now()); orders.accept(9000, 1, 500, 70, 100, "Test", LivingClock.now());
		Files.delete(root.resolve("LivingPopulation-gearorders.txt")); Files.createDirectory(root.resolve("LivingPopulation-gearorders.txt"));
		final boolean[] owedBeforeOrdersFailure = { false };
		Logger logger = Logger.getLogger(LivingPopulationManager.class.getName()); Handler observer = new Handler()
		{
			@Override public void publish(LogRecord record) { if (record.getMessage().contains("could not save the gear orders")) { try { PlayerRequests saved = new PlayerRequests(); saved.decode(Files.readString(root.resolve("LivingPopulation-gearrequests.txt"))); owedBeforeOrdersFailure[0] = saved.owed().get(9000L) == 170L; } catch (Exception failure) { throw new AssertionError(failure); } } }
			@Override public void flush() { }
			@Override public void close() { }
		}; logger.addHandler(observer);
		try { call(manager, "wipeMarket"); } finally { logger.removeHandler(observer); }
		check(owedBeforeOrdersFailure[0], "reset saves owed requests before failed order write");
		check(orders.all().isEmpty() && requests.owed().get(9000L) == 170L && requests.all().isEmpty(), "reset keeps offline debt but clears requests and orders");
		// Materials and shots (FPC-659): ordered by number, whole crafts, never gear by number.
		var steel = new GearCrafting.Recipe(901, 600, 1, Map.of(100, 1), 1, 1); item(600, "Test Steel", 500); merchant.addGearRecipe(901);
		var cord = new GearCrafting.Recipe(902, 601, 20, Map.of(100, 1), 1, 1); item(601, "Test Cord", 50); merchant.addGearRecipe(902);
		set(manager, "_materialRecipeList", List.of(steel, cord)); set(manager, "_materialRecipeVersion", org.l2jmobius.gameserver.data.xml.RecipeData.getInstance().getVersion());
		stock.add("Test", 1, 100, 10);
		Player crafterBuyer = allocate(Player.class); set(crafterBuyer, "_objectId", 9001); set(crafterBuyer, "_name", "StackPlayer");
		Funds stackFunds = new Funds(crafterBuyer); stackFunds.funds = 100000; set(crafterBuyer, "_inventory", stackFunds); PlayerStat stackStats = new PlayerStat(crafterBuyer); set(stackStats, "_level", (byte) 20); set(crafterBuyer, "_stat", stackStats);
		check(answer(manager, crafterBuyer, merchant, "craft 2 Test Blade").equals("I make gear one piece at a time. Ask me for one, without a number."), "gear is not ordered by number");
		String stack = answer(manager, crafterBuyer, merchant, "craft 3 Test Steel");
		check(stack.startsWith("I can make 3 Test Steel for about ") && stack.contains(" adena in all."), "material stack quoted as a whole");
		check(orders.of(9001).pieces() == 3 && requests.of(9001).mats().equals(Map.of(100, 3L)), "stack wish holds its pieces and sets aside every craft's materials");
		check(orders.encode().contains("|3\n"), "stack pieces are saved");
		GearOrders reread = new GearOrders(); reread.decode(orders.encode()); check(reread.of(9001).pieces() == 3, "stack pieces survive a restart");
		reread.decode("1|2|3|4|WISH|0|0||0|0|0\n"); check(reread.of(1).pieces() == 1, "orders saved before stacks read as one piece");
		check(answer(manager, crafterBuyer, merchant, "cancel").equals("Done, I've released the materials."), "stack request cancels");
		Player cordBuyer = allocate(Player.class); set(cordBuyer, "_objectId", 9002); set(cordBuyer, "_name", "CordPlayer");
		Funds cordFunds = new Funds(cordBuyer); cordFunds.funds = 100000; set(cordBuyer, "_inventory", cordFunds); PlayerStat cordStats = new PlayerStat(cordBuyer); set(cordStats, "_level", (byte) 20); set(cordBuyer, "_stat", cordStats);
		String cords = answer(manager, cordBuyer, merchant, "craft 30 Test Cord");
		check(cords.startsWith("I can make 40 Test Cord (2 crafts, each makes 20) for about "), "a number rounds up to whole crafts");
		check(orders.of(9002).pieces() == 40 && requests.of(9002).mats().equals(Map.of(100, 2L)), "two crafts of cord set aside two crafts of materials");
		orders.accept(9002, 1, 1000, 0, 100, "Test", LivingClock.now()); orders.ready(9002, "Test", LivingClock.now());
		check(orders.ready(601, 1L) == 40, "ready stack counts all its pieces");
		// Craft shops on request (FPC-660): who may open one, and closing it.
		check(answer(manager, cordBuyer, merchant, "open shop").startsWith("I can't leave my shot business"), "the Merchant keeps to her shot business");
		ColdBot smith = bot(2); smith.setName("Smith"); smith.setClassId(57); smith.setLevel(40); bots(manager).add(smith);
		check(answer(manager, cordBuyer, smith, "open shop").startsWith("I don't know any recipes yet"), "a crafter with no recipes opens no shop");
		smith.addGearRecipe(902);
		check(answer(manager, cordBuyer, smith, "close shop").equals("I'm not keeping a craft shop for you."), "nothing to close");
		smith.setShop(9002, "Test", LivingClock.now() + 60_000L, true);
		check(answer(manager, cordBuyer, smith, "open shop").startsWith("My craft shop is open in Test."), "asking again reads the open shop");
		check(answer(manager, crafterBuyer, smith, "open shop").startsWith("I'm already keeping a craft shop for someone else."), "one player's shop at a time");
		check(answer(manager, cordBuyer, smith, "close shop").startsWith("Alright, I'm closing up.") && smith.getShopFor() == 0L, "the player closes the shop");
		System.out.println("OBS:orders:" + opened + ":owed=" + requests.owed().get(9000L) + ":reserved=" + requests.reserved(-1));
		System.out.println("Orders: " + checks + " checks passed");
	}
}

