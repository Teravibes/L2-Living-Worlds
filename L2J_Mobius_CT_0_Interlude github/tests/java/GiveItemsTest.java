import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.livingpop.BotSpares;
import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.Crafters;
import org.l2jmobius.gameserver.livingpop.EconomyLedger;
import org.l2jmobius.gameserver.livingpop.GearCrafting;
import org.l2jmobius.gameserver.livingpop.GiveItems;
import org.l2jmobius.gameserver.livingpop.LivingGear;
import org.l2jmobius.gameserver.livingpop.LivingSupplies;
import org.l2jmobius.gameserver.livingpop.ShotCrafting;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog;
import org.l2jmobius.gameserver.modules.Json;

/** The Give item tool: request parsing and validation, and what a cold bot's model takes (gear, supplies, adena, recipes). */
public class GiveItemsTest
{
	private static int checks = 0;
	private static int failures = 0;

	private static final LivingGear.Piece SWORD = new LivingGear.Piece(10, "Sword", LivingGear.Kind.WEAPON, 1, "SWORD", false, false, false, 100, 0, 0, 0, 0);
	private static final LivingGear.Piece S_SWORD = new LivingGear.Piece(11, "S Sword", LivingGear.Kind.WEAPON, 5, "SWORD", false, false, false, 400, 0, 0, 0, 0);
	private static final LivingGear.Piece STAFF = new LivingGear.Piece(12, "Staff", LivingGear.Kind.WEAPON, 1, "BLUNT", true, false, false, 0, 90, 0, 0, 0);
	private static final LivingGear.Piece TWO_HANDER = new LivingGear.Piece(13, "Big Sword", LivingGear.Kind.WEAPON, 1, "SWORD", false, true, false, 150, 0, 0, 0, 0);
	private static final LivingGear.Piece SHIELD = new LivingGear.Piece(20, "Shield", LivingGear.Kind.SHIELD, 1, "SHIELD", false, false, false, 0, 0, 50, 0, 0);
	private static final LivingGear.Piece CHEST = new LivingGear.Piece(30, "Heavy Chest", LivingGear.Kind.CHEST, 1, "HEAVY", false, false, false, 0, 0, 100, 0, 0);
	private static final LivingGear.Piece FULL = new LivingGear.Piece(31, "Full Armor", LivingGear.Kind.CHEST, 1, "HEAVY", false, false, true, 0, 0, 150, 0, 0);
	private static final LivingGear.Piece LEGS = new LivingGear.Piece(32, "Heavy Legs", LivingGear.Kind.LEGS, 1, "HEAVY", false, false, false, 0, 0, 60, 0, 0);
	private static final LivingGear.Piece ROBE = new LivingGear.Piece(33, "Robe Chest", LivingGear.Kind.CHEST, 1, "MAGIC", false, false, false, 0, 0, 40, 0, 0);
	private static final Map<Integer, LivingGear.Piece> PIECES = Map.of(10, SWORD, 11, S_SWORD, 12, STAFF, 13, TWO_HANDER, 20, SHIELD, 30, CHEST, 31, FULL, 32, LEGS, 33, ROBE);
	private static final LivingGear.Items ITEMS = PIECES::get;
	private static final LivingGear.Fit WARRIOR = new LivingGear.Fit("HEAVY", Set.of("SWORD", "BLUNT"), false, true, 0);
	private static final ColdLife.GearShop SHOP = new ColdLife.GearShop()
	{
		@Override
		public LivingGear.Items items()
		{
			return ITEMS;
		}

		@Override
		public LivingGear.Fit fit(int classId)
		{
			return WARRIOR;
		}

		@Override
		public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
		{
			return List.of();
		}

		@Override
		public boolean wearable(int itemId)
		{
			return true;
		}

		@Override
		public int tierStep()
		{
			return 10;
		}
	};

	public static void main(String[] args) throws Exception
	{
		parsing();
		enchantGifts();
		gear();
		replacedToBag();
		bagSupplies();
		serverFacts();
		legalLists();
		described();
		crossCheck();
		supplies();
		recipes();
		results();
		hotAdena();
		System.out.println();
		System.out.println("Ran " + checks + " checks, " + failures + " failure(s).");
		if (failures > 0)
		{
			System.exit(1);
		}
		System.out.println("OK");
	}

	private static GiveItems.Parsed parse(String json) throws Exception
	{
		return GiveItems.parse(Json.parse(json));
	}

	private static void parsing() throws Exception
	{
		final GiveItems.Parsed ok = parse("{\"id\":\"g-1\",\"bot\":12,\"name\":\"Ann\",\"kind\":\"EQUIP\",\"slot\":\"weapon\",\"item\":10,\"count\":1,\"force\":true}");
		truth((ok.request() != null) && (ok.request().slot() == LivingGear.Slot.WEAPON) && ok.request().force() && (ok.request().botId() == 12L), "a whole equip request reads");
		truth(parse("{\"id\":\"a\",\"bot\":1,\"name\":\"Ann\",\"kind\":\"adena\",\"count\":500}").request().count() == 500L, "adena needs no item and reads its count");
		truth(parse("{\"id\":\"a\",\"bot\":1,\"name\":\"Ann\",\"kind\":\"supply\",\"item\":1060}").request().count() == 1L, "the count defaults to 1");
		truth(parse("{\"bot\":1,\"name\":\"Ann\",\"kind\":\"ADENA\"}").id() == null, "no id: refused and cannot be answered");
		truth(parse("{\"id\":\"../x\",\"bot\":1,\"name\":\"Ann\",\"kind\":\"ADENA\"}").request() == null, "an id with a path in it is refused");
		truth(parse("{\"id\":\"a\",\"bot\":0,\"name\":\"Ann\",\"kind\":\"ADENA\"}").request() == null, "bot id must be positive");
		truth(parse("{\"id\":\"a\",\"bot\":1,\"name\":\"Ann\",\"kind\":\"STEAL\"}").error() != null, "unknown kind is refused");
		truth(parse("{\"id\":\"a\",\"bot\":1,\"name\":\"Ann\",\"kind\":\"EQUIP\",\"slot\":\"HAT\",\"item\":5}").error() != null, "unknown slot is refused");
		truth(parse("{\"id\":\"a\",\"bot\":1,\"name\":\"Ann\",\"kind\":\"BAG\",\"item\":0}").request() == null, "a bag item needs an item id");
		truth(parse("{\"id\":\"a\",\"bot\":1,\"name\":\"Ann\",\"kind\":\"EQUIP\",\"slot\":\"WEAPON\",\"item\":5,\"count\":2}").request() == null, "gear is one at a time");
		truth(parse("{\"id\":\"a\",\"bot\":1,\"name\":\"Ann\",\"kind\":\"RECIPE\",\"item\":1804,\"count\":3}").request() == null, "a recipe is taught once");
		truth(parse("{\"id\":\"a\",\"bot\":1,\"name\":\"Ann\",\"kind\":\"ADENA\",\"count\":2000000001}").request() == null, "adena above the purse limit is refused");
		truth(parse("{\"id\":\"a\",\"bot\":1,\"name\":\"Ann\",\"kind\":\"BAG\",\"item\":5,\"count\":-4}").request() == null, "a negative count is refused");
		truth(parse("{\"id\":\"a\",\"bot\":1,\"name\":\"Ann\",\"kind\":\"BAG\",\"item\":5,\"count\":1.5}").request() == null, "a fractional count is refused");
		truth(GiveItems.parse("not an object").error() != null, "a non-object entry is refused");
		truth(GiveItems.bagCount(21, false, true, 0) != null && GiveItems.bagCount(21, true, true, 0) == null, "an unstackable item is capped, a stackable one is not");
		truth(GiveItems.bagCount(2, false, false, 0) != null && GiveItems.bagCount(1, false, false, 0) == null && GiveItems.bagCount(2, false, true, 0) == null, "with MultipleItemDrop off the server makes one unstackable item, so only 1 is taken");
		truth(GiveItems.bagRefusal("Zariche", true, false, true, true) != null, "the bag never takes a cursed weapon, not even with show everything for a hero");
		truth(GiveItems.bagRefusal("Infinity Blade", false, true, false, true) != null, "nor a hero weapon for a bot that is not a hero, show everything or not");
		truth(GiveItems.bagRefusal("Infinity Blade", false, true, true, false) != null, "a hero takes one only with show everything, as on the equip path");
		truth(GiveItems.bagRefusal("Infinity Blade", false, true, true, true) == null && GiveItems.bagRefusal("Sword", false, false, false, false) == null, "a forced hero weapon for a hero, and plain items, go in");
		truth(GiveItems.bagCount(10, true, true, Integer.MAX_VALUE - 5L) != null && GiveItems.bagCount(5, true, true, Integer.MAX_VALUE - 5L) == null, "a stack never grows past what an int holds");
		truth(GiveItems.RESULTS_KEPT >= GiveItems.MAX_PER_FILE, "the results file keeps at least a full request file's answers");
	}

	private static Map<LivingGear.Slot, Integer> worn(Object... pairs)
	{
		final Map<LivingGear.Slot, Integer> gear = new EnumMap<>(LivingGear.Slot.class);
		for (int i = 0; i < pairs.length; i += 2)
		{
			gear.put((LivingGear.Slot) pairs[i], (Integer) pairs[i + 1]);
		}
		return gear;
	}

	private static void gear()
	{
		final Map<LivingGear.Slot, Integer> have = worn(LivingGear.Slot.WEAPON, 10, LivingGear.Slot.SHIELD, 20, LivingGear.Slot.CHEST, 30, LivingGear.Slot.LEGS, 32);
		GiveItems.Equip equip = GiveItems.equipCold(S_SWORD, LivingGear.Slot.WEAPON, WARRIOR, 80, false, have, ITEMS, GiveItems.Facts.PLAIN);
		truth((equip.refusal() == null) && (equip.after().get(LivingGear.Slot.WEAPON) == 11) && equip.replaced().equals(List.of(10)), "a legal weapon replaces the old one and names it");
		eq(10L, have.get(LivingGear.Slot.WEAPON), "the bot's own gear map is not touched");
		truth(GiveItems.equipCold(S_SWORD, LivingGear.Slot.WEAPON, WARRIOR, 30, false, have, ITEMS, GiveItems.Facts.PLAIN).refusal() != null, "a grade the level may not wear is refused");
		truth(GiveItems.equipCold(S_SWORD, LivingGear.Slot.WEAPON, WARRIOR, 30, true, have, ITEMS, GiveItems.Facts.PLAIN).refusal() == null, "show everything lifts the grade limit");
		truth(GiveItems.equipCold(STAFF, LivingGear.Slot.WEAPON, WARRIOR, 80, false, have, ITEMS, GiveItems.Facts.PLAIN).refusal() != null, "a caster's weapon is refused for a fighter class");
		truth(GiveItems.equipCold(STAFF, LivingGear.Slot.WEAPON, WARRIOR, 80, true, have, ITEMS, GiveItems.Facts.PLAIN).refusal() == null, "show everything lifts the class limit");
		truth(GiveItems.equipCold(ROBE, LivingGear.Slot.CHEST, WARRIOR, 80, false, have, ITEMS, GiveItems.Facts.PLAIN).refusal() != null, "a robe is refused for a heavy class");
		truth(GiveItems.equipCold(SWORD, LivingGear.Slot.CHEST, WARRIOR, 80, true, have, ITEMS, GiveItems.Facts.PLAIN).refusal() != null, "a weapon into the chest slot is refused even when forced");
		truth(GiveItems.equipCold(null, LivingGear.Slot.WEAPON, WARRIOR, 80, true, have, ITEMS, GiveItems.Facts.PLAIN).refusal() != null, "an item that is not gear is refused");
		equip = GiveItems.equipCold(TWO_HANDER, LivingGear.Slot.WEAPON, WARRIOR, 80, false, have, ITEMS, GiveItems.Facts.PLAIN);
		truth((equip.refusal() == null) && !equip.after().containsKey(LivingGear.Slot.SHIELD) && equip.replaced().contains(20), "a two-handed weapon takes the shield off");
		final Map<LivingGear.Slot, Integer> twoHanded = worn(LivingGear.Slot.WEAPON, 13);
		truth(GiveItems.equipCold(SHIELD, LivingGear.Slot.SHIELD, WARRIOR, 80, true, twoHanded, ITEMS, GiveItems.Facts.PLAIN).refusal() != null, "no shield under a two-handed weapon, even forced");
		equip = GiveItems.equipCold(FULL, LivingGear.Slot.CHEST, WARRIOR, 80, false, have, ITEMS, GiveItems.Facts.PLAIN);
		truth((equip.refusal() == null) && !equip.after().containsKey(LivingGear.Slot.LEGS), "a full-body chest takes the legs off");
		truth(GiveItems.equipCold(LEGS, LivingGear.Slot.LEGS, WARRIOR, 80, true, worn(LivingGear.Slot.CHEST, 31), ITEMS, GiveItems.Facts.PLAIN).refusal() != null, "no legs under a full-body chest");
		equip = GiveItems.equipCold(CHEST, LivingGear.Slot.CHEST, WARRIOR, 80, false, worn(), ITEMS, GiveItems.Facts.PLAIN);
		truth((equip.refusal() == null) && equip.replaced().isEmpty(), "an empty slot replaces nothing");
		final LivingGear.Piece ring = new LivingGear.Piece(40, "Ring", LivingGear.Kind.RING, 1, "NONE", false, false, false, 0, 0, 0, 10, 0);
		equip = GiveItems.equipCold(ring, LivingGear.Slot.RING1, WARRIOR, 80, true, worn(LivingGear.Slot.RING1, 39), ITEMS, GiveItems.Facts.PLAIN);
		truth((equip.refusal() == null) && (equip.after().get(LivingGear.Slot.RING1) == 39) && (equip.after().get(LivingGear.Slot.RING2) == 40) && equip.replaced().isEmpty(), "a ring for a worn slot goes on the free side of the pair and the worn one stays");
		equip = GiveItems.equipCold(ring, LivingGear.Slot.RING1, WARRIOR, 80, true, worn(LivingGear.Slot.RING1, 39, LivingGear.Slot.RING2, 38), ITEMS, GiveItems.Facts.PLAIN);
		truth((equip.refusal() == null) && (equip.after().get(LivingGear.Slot.RING1) == 40) && (equip.after().get(LivingGear.Slot.RING2) == 38) && equip.replaced().equals(List.of(39)), "with both sides worn it replaces the chosen one");
	}

	private static void enchantGifts() throws Exception
	{
		final String head = "{\"id\":\"a\",\"bot\":1,\"name\":\"Ann\",";
		truth(parse(head + "\"kind\":\"EQUIP\",\"slot\":\"WEAPON\",\"item\":10}").request().enchant() == 0, "enchant defaults to 0");
		truth(parse(head + "\"kind\":\"EQUIP\",\"slot\":\"WEAPON\",\"item\":10,\"enchant\":6}").request().enchant() == 6, "enchant is read");
		truth(parse(head + "\"kind\":\"BAG\",\"item\":10,\"enchant\":4}").request().enchant() == 4, "a bag gift may carry one");
		truth(parse(head + "\"kind\":\"EQUIP\",\"slot\":\"WEAPON\",\"item\":10,\"enchant\":-1}").request() == null, "a negative enchant is refused");
		truth(parse(head + "\"kind\":\"EQUIP\",\"slot\":\"WEAPON\",\"item\":10,\"enchant\":2.5}").request() == null, "a fractional enchant is refused");
		truth(parse(head + "\"kind\":\"SUPPLY\",\"item\":1060,\"enchant\":1}").request() == null, "a supply cannot be enchanted");
		truth(parse(head + "\"kind\":\"ADENA\",\"count\":5,\"enchant\":1}").request() == null, "adena cannot be enchanted");
		truth(parse(head + "\"kind\":\"BAG\",\"item\":10,\"count\":2,\"enchant\":1}").request() == null, "an enchanted bag gift is one item");
		truth(GiveItems.enchantRefusal(0, 16, false, "Rock") == null, "+0 is always fine");
		truth(GiveItems.enchantRefusal(16, 16, true, "Sword") == null, "the server's highest enchant is allowed");
		truth(GiveItems.enchantRefusal(17, 16, true, "Sword").contains("+16"), "above the server's highest is refused, saying the limit");
		truth(GiveItems.enchantRefusal(3, 16, false, "Rock").contains("cannot be enchanted"), "an item the game cannot enchant is refused");
		truth("+6 Sword".equals(GiveItems.enchanted(6, "Sword")) && "Sword".equals(GiveItems.enchanted(0, "Sword")), "+N shows in the text only when N > 0");
		// A +4 sword worn; a +6 gift of another sword: the gift is +6 on the record, the replaced sword keeps +4 in the bag.
		ColdBot bot = new ColdBot();
		bot.setGear(LivingGear.encode(worn(LivingGear.Slot.WEAPON, 10)));
		bot.setEnchant(10, 4);
		GiveItems.wearCold(bot, GiveItems.equipCold(S_SWORD, LivingGear.Slot.WEAPON, WARRIOR, 80, true, LivingGear.decode(bot.getGear()), ITEMS, GiveItems.Facts.PLAIN), SHOP, 11, 6);
		truth((bot.getEnchant(11) == 6) && (bot.getEnchant(10) == 0) && (bot.getItems().held(10) == 1L) && bot.getSpares().of(10).equals(List.of(new BotSpares.Spare(10, 4, 0))), "a cold bot wears the gift at +6 and the replaced +4 sword keeps +4 in its bag (got " + bot.getSpares().all() + ")");
		// The same item replaced: the old copy keeps its +4, the new one is +6.
		bot = new ColdBot();
		bot.setGear(LivingGear.encode(worn(LivingGear.Slot.WEAPON, 10)));
		bot.setEnchant(10, 4);
		GiveItems.wearCold(bot, GiveItems.equipCold(SWORD, LivingGear.Slot.WEAPON, WARRIOR, 80, true, LivingGear.decode(bot.getGear()), ITEMS, GiveItems.Facts.PLAIN), SHOP, 10, 6);
		truth((bot.getEnchant(10) == 6) && bot.getSpares().of(10).equals(List.of(new BotSpares.Spare(10, 4, 0))), "the same sword given again: new +6, the old copy +4 in the bag");
		// Another copy worn in a slot the gift does not replace: one record per item id, so an enchant that differs is refused.
		final LivingGear.Piece ear = new LivingGear.Piece(50, "Earring", LivingGear.Kind.EAR, 1, "NONE", false, false, false, 0, 0, 0, 10, 0);
		bot = new ColdBot();
		bot.setGear(LivingGear.encode(worn(LivingGear.Slot.EAR1, 51, LivingGear.Slot.EAR2, 50)));
		bot.setEnchant(50, 2);
		final GiveItems.Equip twin = GiveItems.equipCold(ear, LivingGear.Slot.EAR1, WARRIOR, 80, true, LivingGear.decode(bot.getGear()), ITEMS, GiveItems.Facts.PLAIN);
		truth((twin.refusal() == null) && GiveItems.otherCopyRefusal(twin, 50, 6, bot.getEnchant(50), "Ann", "Earring").contains("+2"), "a +6 gift of an item it wears elsewhere at +2 is refused, naming the +2");
		truth((GiveItems.otherCopyRefusal(twin, 50, 2, 2, "Ann", "Earring") == null) && (GiveItems.otherCopyRefusal(twin, 50, 0, 2, "Ann", "Earring") == null), "the same level, or no enchant, is fine");
		truth(GiveItems.otherCopyRefusal(GiveItems.equipCold(ear, LivingGear.Slot.EAR1, WARRIOR, 80, true, worn(LivingGear.Slot.EAR1, 51), ITEMS, GiveItems.Facts.PLAIN), 50, 6, 0, "Ann", "Earring") == null, "no other copy: fine");
		// A +6 gift into a simulated bot's bag leaves a +6 spare, and the bot's later wear of that item takes it.
		bot = new ColdBot();
		bot.setGear(LivingGear.encode(worn(LivingGear.Slot.WEAPON, 10)));
		truth(GiveItems.bagCold(bot, 11, 1L, false, true, null, new ArrayList<>(), 6) == 1L, "the bag takes the gift");
		truth((bot.getItems().held(11) == 1L) && bot.getSpares().of(11).equals(List.of(new BotSpares.Spare(11, 6, 0))), "one copy held with a +6 spare");
		ColdLife.setGear(bot, worn(LivingGear.Slot.WEAPON, 11), SHOP);
		truth(bot.getEnchant(11) == 6, "wearing it puts it on at +6 (got +" + bot.getEnchant(11) + ")");
		truth(GiveItems.bagCold(bot, 10, 1L, false, false, null, new ArrayList<>(), 0) == 1L && bot.getSpares().of(10).isEmpty(), "a +0 bag gift adds no spare");
		// +0 behaves as before: the worn piece's record is left alone.
		bot = new ColdBot();
		bot.setGear(LivingGear.encode(worn(LivingGear.Slot.WEAPON, 10)));
		GiveItems.wearCold(bot, GiveItems.equipCold(S_SWORD, LivingGear.Slot.WEAPON, WARRIOR, 80, true, LivingGear.decode(bot.getGear()), ITEMS, GiveItems.Facts.PLAIN), SHOP, 11, 0);
		truth((bot.getEnchant(11) == 0) && bot.getSpares().isEmpty(), "enchant 0 changes no record");
	}

	private static void replacedToBag()
	{
		// A +5 augmented sword and a +3 shield, replaced by a two-handed gift on a simulated bot: both go to its bag with their state (BotSpares).
		final ColdBot bot = new ColdBot();
		bot.setGear(LivingGear.encode(worn(LivingGear.Slot.WEAPON, 10, LivingGear.Slot.SHIELD, 20, LivingGear.Slot.CHEST, 30)));
		bot.setEnchant(10, 5);
		bot.setEnchant(20, 3);
		bot.setAugment(10, 4242);
		final GiveItems.Equip equip = GiveItems.equipCold(TWO_HANDER, LivingGear.Slot.WEAPON, WARRIOR, 80, false, LivingGear.decode(bot.getGear()), ITEMS, GiveItems.Facts.PLAIN);
		GiveItems.wearCold(bot, equip, SHOP, 13, 0);
		truth(Integer.valueOf(13).equals(LivingGear.decode(bot.getGear()).get(LivingGear.Slot.WEAPON)) && !LivingGear.decode(bot.getGear()).containsKey(LivingGear.Slot.SHIELD), "the two-handed gift is worn, the shield is off");
		truth((bot.getItems().held(10) == 1L) && (bot.getItems().held(20) == 1L), "the replaced sword and shield are in its bag, nothing destroyed");
		truth(bot.getSpares().of(10).equals(List.of(new BotSpares.Spare(10, 5, 4242))) && bot.getSpares().of(20).equals(List.of(new BotSpares.Spare(20, 3, 0))), "they keep their enchant and augmentation there (got " + bot.getSpares().all() + ")");
		truth((bot.getAugWeapon() == 0) && (bot.getItems().held(13) == 0L), "the augmentation went with the old sword; the gift itself is worn, not in the bag");
	}

	private static void bagSupplies()
	{
		// Owner's call (Nov 17): a potion, shot, arrow or Scroll of Escape given through a simulated bot's Bag slot goes to its supply
		// counts exactly as the supply slots do (same one-stack cap), not into its bag; other items stay bag items.
		final int potion = LivingSupplies.POTION_IDS[0];
		truth(GiveItems.coldKind(GiveItems.Kind.BAG, potion) == GiveItems.Kind.SUPPLY, "a potion in the Bag slot is applied as a supply");
		truth(GiveItems.coldKind(GiveItems.Kind.BAG, LivingSupplies.SCROLL_OF_ESCAPE) == GiveItems.Kind.SUPPLY, "a Scroll of Escape too");
		truth(GiveItems.coldKind(GiveItems.Kind.BAG, 1463) == GiveItems.Kind.SUPPLY, "and a soulshot");
		truth(GiveItems.coldKind(GiveItems.Kind.BAG, 1864) == GiveItems.Kind.BAG, "a material stays a bag item");
		truth(GiveItems.coldKind(GiveItems.Kind.EQUIP, potion) == GiveItems.Kind.EQUIP, "other slots keep their kind");
		final ColdBot bot = new ColdBot();
		bot.setLevel(20);
		final long before = bot.getPotionCount(potion);
		truth((GiveItems.supplyCold(bot, potion, GiveItems.Supply.POTION, 50L) == 50L) && (bot.getPotionCount(potion) == (before + 50L)) && (bot.getItems().held(potion) == 0L), "the potions go to its potion count, not its bag");
		truth((GiveItems.supplyCold(bot, LivingSupplies.SCROLL_OF_ESCAPE, GiveItems.Supply.ESCAPE, 3L) == 3L) && (bot.getEscapes() == 3L), "the scrolls to its escape count");
		truth((GiveItems.supplyCold(bot, potion, GiveItems.Supply.POTION, Integer.MAX_VALUE) == (Integer.MAX_VALUE - before - 50L)) && (GiveItems.supplyCold(bot, potion, GiveItems.Supply.POTION, 1L) == 0L), "the one-stack cap holds");
	}

	private static void serverFacts()
	{
		final Map<LivingGear.Slot, Integer> have = worn(LivingGear.Slot.WEAPON, 10);
		truth(GiveItems.equipCold(S_SWORD, LivingGear.Slot.WEAPON, WARRIOR, 80, true, have, ITEMS, new GiveItems.Facts(true, true, false)).refusal() != null, "a cursed weapon is refused even with show everything");
		truth(GiveItems.equipCold(CHEST, LivingGear.Slot.CHEST, WARRIOR, 80, true, have, ITEMS, new GiveItems.Facts(false, false, false)).refusal() != null, "gear that does not show right on every race is refused even with show everything");
		truth(GiveItems.equipCold(S_SWORD, LivingGear.Slot.WEAPON, WARRIOR, 80, true, have, ITEMS, new GiveItems.Facts(true, false, true)).refusal() != null, "a bot bearing a cursed weapon takes no other weapon");
		truth(GiveItems.equipCold(CHEST, LivingGear.Slot.CHEST, WARRIOR, 80, false, have, ITEMS, new GiveItems.Facts(true, false, true)).refusal() == null, "but it still takes armor");
		final LivingGear.Piece hero = new LivingGear.Piece(6611, "Infinity Blade", LivingGear.Kind.WEAPON, 5, "SWORD", false, false, false, 500, 0, 0, 0, 0);
		final LivingGear.Items withHero = id -> (id == 6611) ? hero : PIECES.get(id);
		truth(GiveItems.equipCold(hero, LivingGear.Slot.WEAPON, WARRIOR, 80, false, have, withHero, GiveItems.Facts.PLAIN).refusal() != null, "a hero weapon is refused without show everything (a hero takes it at the Monument)");
		truth(GiveItems.equipCold(hero, LivingGear.Slot.WEAPON, WARRIOR, 80, true, have, withHero, GiveItems.Facts.PLAIN).refusal() == null, "show everything lifts the hero weapon rule");
		truth(GiveItems.equipCold(S_SWORD, LivingGear.Slot.WEAPON, WARRIOR, 80, false, worn(LivingGear.Slot.WEAPON, 6611), withHero, GiveItems.Facts.PLAIN).refusal() != null, "a hero keeps its hero weapon without show everything");
	}

	private static void legalLists()
	{
		final LivingGear.Piece ring = new LivingGear.Piece(40, "Ring", LivingGear.Kind.RING, 1, "NONE", false, false, false, 0, 0, 0, 10, 0);
		final LivingGear.Piece earring = new LivingGear.Piece(41, "Earring", LivingGear.Kind.EAR, 5, "NONE", false, false, false, 0, 0, 0, 30, 0);
		final List<LivingGear.Piece> all = new ArrayList<>(PIECES.values());
		all.add(ring);
		all.add(earring);
		final Map<LivingGear.Kind, List<Integer>> legal = GiveItems.legalGear(all, WARRIOR, 30, worn(LivingGear.Slot.WEAPON, 10), id -> (id == 40) ? ring : (id == 41) ? earring : PIECES.get(id), piece -> (piece.itemId() == 32) ? new GiveItems.Facts(false, false, false) : GiveItems.Facts.PLAIN);
		truth(legal.get(LivingGear.Kind.WEAPON).equals(List.of(10, 13)), "the legal weapons are the class's at its grade, sorted: " + legal.get(LivingGear.Kind.WEAPON));
		truth(legal.get(LivingGear.Kind.CHEST).equals(List.of(30, 31)) && legal.get(LivingGear.Kind.LEGS).isEmpty(), "a robe is not legal for a heavy class, nor gear the server's facts refuse");
		truth(legal.get(LivingGear.Kind.RING).equals(List.of(40)) && legal.get(LivingGear.Kind.EAR).isEmpty(), "jewelry is listed per kind (both slots of a pair), at the level's grade");
		final int fighter = 0;
		truth(!GiveItems.legalColdSupplies(fighter, 30, 1835, 500, 0, 0, 1, false).contains(1463), "a simulated bot holding other shots is not offered a second shot item");
		truth(GiveItems.legalColdSupplies(fighter, 30, 1463, 500, 0, 0, 1, false).contains(1463), "more of the shots it holds is offered");
		final List<GearCrafting.Recipe> gearList = List.of(new GearCrafting.Recipe(9000, 100, 1, Map.of(1, 1), 1, 2));
		truth(GiveItems.legalColdRecipes(gearList, 30, Crafters.Trade.GEAR, 0, Set.of()).equals(List.of(9000)), "a gear crafter is offered the gear recipes it can use");
		truth(GiveItems.legalColdRecipes(gearList, 30, Crafters.Trade.GEAR, 0, Set.of(9000)).isEmpty(), "not one it knows");
		truth(GiveItems.legalColdRecipes(gearList, 30, null, 0, Set.of()).isEmpty(), "a bot that does not craft is offered none");
	}

	private static void described()
	{
		final GiveItems.Described described = new GiveItems.Described();
		final long t = 1_000_000L;
		truth(!described.wanted(1L, t), "no bot is described before the monitor asks");
		described.ask(1L, t);
		truth(described.wanted(1L, t + GiveItems.DESCRIBE_MS - 1L) && !described.wanted(1L, t + GiveItems.DESCRIBE_MS), "an asked bot is described for a while, then no more");
		for (long id = 2; id <= GiveItems.MAX_DESCRIBED + 1; id++)
		{
			described.ask(id, t + id);
		}
		truth(!described.wanted(1L, t + 100L) && described.wanted(GiveItems.MAX_DESCRIBED + 1L, t + 100L), "at most " + GiveItems.MAX_DESCRIBED + " bots: the oldest ask goes first");
		described.ask(2L, t + 200L);
		described.ask(999L, t + 201L);
		truth(described.wanted(2L, t + 300L) && !described.wanted(3L, t + 300L), "asking again keeps a bot in");
	}

	/**
	 * The picker lists exactly the server's legal ids: tests/js/fixtures/give_legal.json holds a catalog, a bot and the legal lists. This test
	 * checks GiveItems.legalGear gives those lists; tests/js/living_give_item_test.js checks the picker shows exactly them for that catalog.
	 */
	private static void crossCheck() throws Exception
	{
		final Map<?, ?> fixture = (Map<?, ?>) Json.parse(Files.readString(Path.of("tests", "js", "fixtures", "give_legal.json"), StandardCharsets.UTF_8));
		final Map<Integer, LivingGear.Piece> pieces = new HashMap<>();
		final Map<Integer, GiveItems.Facts> facts = new HashMap<>();
		for (Object entry : (List<?>) fixture.get("pieces"))
		{
			final Map<?, ?> p = (Map<?, ?>) entry;
			final int id = ((Long) p.get("i")).intValue();
			pieces.put(id, new LivingGear.Piece(id, (String) p.get("n"), LivingGear.Kind.valueOf((String) p.get("k")), ((Long) p.get("g")).intValue(), (String) p.get("t"), p.containsKey("m"), p.containsKey("h"), p.containsKey("f"), 1, 1, 1, 1, 0));
			facts.put(id, new GiveItems.Facts(!p.containsKey("nowear"), p.containsKey("cursed"), false));
		}
		final Map<?, ?> fit = (Map<?, ?>) fixture.get("fit");
		final List<String> weapons = new ArrayList<>();
		((List<?>) fit.get("weapons")).forEach(w -> weapons.add((String) w));
		final LivingGear.Fit botFit = new LivingGear.Fit((String) fit.get("armor"), Set.copyOf(weapons), Boolean.TRUE.equals(fit.get("mage")), Boolean.TRUE.equals(fit.get("shield")), ((Long) fit.get("hands")).intValue());
		final Map<LivingGear.Slot, Integer> gear = new EnumMap<>(LivingGear.Slot.class);
		((Map<?, ?>) fixture.get("worn")).forEach((slot, id) -> gear.put(LivingGear.Slot.valueOf((String) slot), ((Long) id).intValue()));
		final Map<LivingGear.Kind, List<Integer>> legal = GiveItems.legalGear(pieces.values(), botFit, ((Long) fixture.get("level")).intValue(), gear, pieces::get, piece -> facts.get(piece.itemId()));
		final Map<?, ?> expected = (Map<?, ?>) fixture.get("legal");
		for (LivingGear.Kind kind : LivingGear.Kind.values())
		{
			final List<Integer> want = new ArrayList<>();
			if (expected.get(kind.name()) instanceof List<?> ids)
			{
				ids.forEach(id -> want.add(((Long) id).intValue()));
			}
			truth(legal.get(kind).equals(want), "cross-check fixture: the server's legal " + kind + " list is " + want + " (got " + legal.get(kind) + ")");
		}
	}

	private static void supplies()
	{
		final int fighter = 0;
		final int mystic = 10;
		truth(GiveItems.coldSupply(1060, fighter, 30, false, 0, 0, 0, 0, 0, false).refusal() == null, "potions go in");
		truth(GiveItems.coldSupply(736, fighter, 30, false, 0, 0, 0, 0, 0, false).kind() == GiveItems.Supply.ESCAPE, "a Scroll of Escape is escapes");
		final int dSoulshot = 1463;
		final int dSpirit = 2510;
		truth(GiveItems.coldSupply(dSoulshot, fighter, 30, false, 0, 0, 0, 0, 0, false).refusal() == null, "a fighter takes soulshots of its grade");
		truth(GiveItems.coldSupply(dSpirit, fighter, 30, false, 0, 0, 0, 0, 0, false).refusal() != null, "a fighter does not take spiritshots");
		truth(GiveItems.coldSupply(dSpirit, mystic, 30, false, 0, 0, 0, 0, 0, false).refusal() == null, "a mystic takes spiritshots");
		truth(GiveItems.coldSupply(1467, fighter, 30, false, 0, 0, 0, 0, 0, false).refusal() != null, "S grade shots are too much for level 30");
		truth(GiveItems.coldSupply(1467, fighter, 30, true, 0, 0, 0, 0, 0, false).refusal() == null, "show everything lifts that");
		truth(GiveItems.coldSupply(dSoulshot, fighter, 30, false, 1835, 500, 0, 0, 0, false).refusal() != null, "other shots in stock block a different shot item");
		truth(GiveItems.coldSupply(dSoulshot, fighter, 30, true, 1835, 500, 0, 0, 0, false).replace(), "show everything replaces them");
		truth(GiveItems.coldSupply(dSoulshot, fighter, 30, false, 1835, 0, 0, 0, 0, false).refusal() == null, "an empty stock of another shot is fine");
		truth(GiveItems.coldSupply(1341, fighter, 30, false, 0, 0, 0, 0, 1, false).refusal() != null, "arrows need a bow");
		truth(GiveItems.coldSupply(1341, fighter, 30, false, 0, 0, 0, 0, 1, true).refusal() == null, "arrows of the bow's grade go in");
		truth(GiveItems.coldSupply(1342, fighter, 30, false, 0, 0, 0, 0, 1, true).refusal() != null, "arrows of another grade do not");
		truth(GiveItems.coldSupply(6577, fighter, 80, true, 0, 0, 0, 0, 0, false).refusal() != null, "a bag item is refused for a simulated bot even when forced");
		eq(1_000_000L, GiveItems.stackRoom(5L, 1_000_000L), "a supply gift with room goes in whole");
		eq(5L, GiveItems.stackRoom(Integer.MAX_VALUE - 5L, 1_000_000L), "near a full stack only what fits goes in (the real amount is reported)");
		eq(0L, GiveItems.stackRoom(Integer.MAX_VALUE, 10L), "a full stack takes none (refused)");
		eq(0L, GiveItems.stackRoom(Long.MAX_VALUE - 1L, 1_000_000L), "a row above one stack takes none and never overflows");
		truth(GiveItems.shotGrade(1463) == 1 && GiveItems.shotGrade(3952) == 5 && GiveItems.shotGrade(57) == -1, "shot grades are read from the supply tables");
		truth(GiveItems.legalSupplies(fighter, 30, 1, true).contains(1341) && !GiveItems.legalSupplies(fighter, 30, 1, false).contains(1341), "legal supplies list arrows only for a bow");
		truth(GiveItems.legalSupplies(mystic, 30, 1, false).contains(dSpirit) && !GiveItems.legalSupplies(mystic, 30, 1, false).contains(dSoulshot), "a mystic's legal shots are spiritshots");
	}

	private static void recipes()
	{
		final List<GearCrafting.Recipe> gearList = List.of(new GearCrafting.Recipe(9000, 100, 1, Map.of(1, 1), 1, 2));
		final int soulshotD = 1804;
		GiveItems.RecipePlan plan = GiveItems.coldRecipe(soulshotD, gearList, 25, Crafters.Trade.BOTH, 0, Set.of(), false);
		truth((plan.refusal() == null) && (plan.shot() != null) && (plan.gear() == null) && (plan.note() == null), "a shot recipe goes to a crafter of the right level");
		truth(GiveItems.coldRecipe(soulshotD, gearList, 10, Crafters.Trade.BOTH, 0, Set.of(), false).refusal() != null, "too low a level for the shot recipe is refused");
		plan = GiveItems.coldRecipe(soulshotD, gearList, 10, Crafters.Trade.BOTH, 0, Set.of(), true);
		truth((plan.refusal() == null) && (plan.note() != null), "show everything stores it and says it will not be used yet");
		truth(GiveItems.coldRecipe(soulshotD, gearList, 25, Crafters.Trade.GEAR, 0, Set.of(), false).refusal() != null, "a gear-only crafter refuses a shot recipe");
		truth(GiveItems.coldRecipe(soulshotD, gearList, 25, null, 0, Set.of(), false).refusal() != null, "a bot that is not a crafter refuses it");
		truth(GiveItems.coldRecipe(soulshotD, gearList, 25, null, 0, Set.of(), true).refusal() == null, "show everything stores it anyway");
		truth(GiveItems.coldRecipe(soulshotD, gearList, 25, Crafters.Trade.BOTH, ShotCrafting.bit(ShotCrafting.RECIPES.get(0)), Set.of(), false).refusal() != null, "a known shot recipe is refused");
		plan = GiveItems.coldRecipe(9000, gearList, 30, Crafters.Trade.GEAR, 0, Set.of(), false);
		truth((plan.refusal() == null) && (plan.gear() != null), "a gear recipe goes to a gear crafter with the craft level");
		truth(GiveItems.coldRecipe(9000, gearList, 10, Crafters.Trade.GEAR, 0, Set.of(), false).refusal() != null, "a Create Item level that is too low is refused");
		truth(GiveItems.coldRecipe(9000, gearList, 30, Crafters.Trade.SHOTS, 0, Set.of(), false).refusal() != null, "a shots-only crafter refuses a gear recipe");
		truth(GiveItems.coldRecipe(9000, gearList, 30, Crafters.Trade.GEAR, 0, Set.of(9000), true).refusal() != null, "a known gear recipe is refused even when forced");
		truth(GiveItems.coldRecipe(12345, gearList, 80, Crafters.Trade.BOTH, 0, Set.of(), true).refusal() != null, "a recipe the cold crafters have no model for is refused even when forced");
		truth(GiveItems.hotRecipeRefusal(false, true, 3, 2, 10, 20, true) == null, "a live bot with the skill, the level and room learns it");
		truth(GiveItems.hotRecipeRefusal(true, true, 3, 2, 10, 20, true) != null, "a recipe it has is refused");
		truth(GiveItems.hotRecipeRefusal(false, true, 0, 2, 0, 20, true) != null, "no Create Item skill is refused");
		truth(GiveItems.hotRecipeRefusal(false, false, 1, 2, 0, 20, true) != null, "a Create Item level below the recipe's is refused");
		truth(GiveItems.hotRecipeRefusal(false, true, 3, 2, 20, 20, true) != null, "a full book is refused");
		truth(GiveItems.hotRecipeRefusal(false, true, 3, 2, 0, 20, false) != null, "crafting off on the server is refused");
	}

	private static void results() throws Exception
	{
		final String json = GiveItems.resultJson("g-1", GiveItems.Verdict.no("it said \"no\"\n"), 5L);
		final Map<?, ?> map = (Map<?, ?>) Json.parse(json);
		truth("refused".equals(map.get("status")) && "g-1".equals(map.get("id")) && "it said \"no\"\n".equals(map.get("message")), "a result is valid JSON with the reason, quotes and line breaks escaped");
		truth("ok".equals(((Map<?, ?>) Json.parse(GiveItems.resultJson("g-2", GiveItems.Verdict.yes("fine"), 5L))).get("status")), "an ok result says ok");
	}

	private static void hotAdena()
	{
		// A live clan member of 1,000 adena is given 500: its character holds 1,500. The next capture (LivingStateCapture.captureLive and the
		// purse refresh) tithes player adena above the row's as a deposit, then books the purse change as live play.
		final EconomyLedger ledger = new EconomyLedger();
		final ColdBot bot = new ColdBot();
		bot.setId(7L);
		bot.setLevel(40);
		bot.setAdena(1000L);
		final long character = 1500L;
		GiveItems.hotAdena(bot, 500L, ledger, 0L);
		eq(0L, character - bot.getAdena(), "a live adena gift leaves no surplus for the next capture to tithe as a clan deposit");
		ledger.livePlay(bot, bot.getAdena(), character, 0L);
		final Map<EconomyLedger.Flow, Long> money = ledger.money(null, 3_600_000L, 0L);
		eq(500L, money.getOrDefault(EconomyLedger.Flow.ADMIN_GRANTS, 0L), "it is booked once as given by admin tools");
		truth(!money.containsKey(EconomyLedger.Flow.LIVE_PLAY_IN) && !money.containsKey(EconomyLedger.Flow.LIVE_PLAY_OUT), "and never as live play (got " + money + ")");
	}

	private static void eq(long expected, long actual, String what)
	{
		truth(expected == actual, what + " (expected " + expected + ", got " + actual + ")");
	}

	private static void truth(boolean condition, String what)
	{
		checks++;
		if (condition)
		{
			System.out.println("  ok   " + what);
		}
		else
		{
			failures++;
			System.out.println("  FAIL " + what);
		}
	}
}
