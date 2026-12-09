/*
 * Copyright (c) 2013 L2jMobius
 *
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Supplier;

import org.l2jmobius.gameserver.livingpop.BotHennas;
import org.l2jmobius.gameserver.livingpop.ClanQuests;
import org.l2jmobius.gameserver.livingpop.BotItems;
import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.ColdQuest;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.ColdRisk;
import org.l2jmobius.gameserver.livingpop.DropYield;
import org.l2jmobius.gameserver.livingpop.EconomyLedger;
import org.l2jmobius.gameserver.livingpop.LivingClock;
import org.l2jmobius.gameserver.livingpop.RaidPlanner;
import org.l2jmobius.gameserver.livingpop.GearCrafting;
import org.l2jmobius.gameserver.livingpop.GearOrders;
import org.l2jmobius.gameserver.livingpop.ShotCrafting;
import org.l2jmobius.gameserver.livingpop.LivingGear;
import org.l2jmobius.gameserver.livingpop.LivingRoute;
import org.l2jmobius.gameserver.livingpop.SkillPlanner;
import org.l2jmobius.gameserver.livingpop.Subclasses;
import org.l2jmobius.gameserver.livingpop.SupplyPlanner;
import org.l2jmobius.gameserver.livingpop.TravelLeg;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.SevenSignsRules;

/** Shared input builders and assertions; scenario advancement stays in LivingTravelTest. */
class LivingTestFixtures
{
	static int _checks = 0;
	static int _failures = 0;

	// Alpha has a grocer, Beta does not. Near Woods is walkable from Alpha, Far Hills needs Alpha's gatekeeper, Beyond is
	// only reachable from Beta (so from Alpha it is a hop through Beta).
	static final String XML = "<zones>" //
		+ "<town name=\"Alpha\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/><master script=\"ElfHumanFighterChange1\" npcId=\"4\" x=\"0\" y=\"300\" z=\"0\"/><route town=\"Beta\" fee=\"1000\"/></town>" //
		+ "<town name=\"Beta\" x=\"100000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"3\" x=\"100100\" y=\"0\" z=\"0\"/><master script=\"ElfHumanFighterChange2\" npcId=\"5\" x=\"100000\" y=\"300\" z=\"0\"/><route town=\"Alpha\" fee=\"1000\"/></town>" //
		+ "<zone name=\"Newbie Field\" minLevel=\"1\" maxLevel=\"10\" starterRace=\"Human\"><spot x=\"2000\" y=\"0\" z=\"0\"/></zone>" //
		+ "<zone name=\"Near Woods\" minLevel=\"10\" maxLevel=\"20\"><spot x=\"5000\" y=\"0\" z=\"0\"/><monster npcId=\"20120\" count=\"3\"/><monster npcId=\"20121\" count=\"1\"/></zone>" //
		+ "<zone name=\"Far Hills\" minLevel=\"15\" maxLevel=\"25\"><teleport town=\"Alpha\" x=\"50000\" y=\"0\" z=\"0\" fee=\"2000\"/><spot x=\"52000\" y=\"0\" z=\"0\"/></zone>" //
		+ "<zone name=\"Beyond\" minLevel=\"20\" maxLevel=\"30\"><teleport town=\"Beta\" x=\"120000\" y=\"0\" z=\"0\" fee=\"500\"/><spot x=\"121000\" y=\"0\" z=\"0\"/></zone>" //
		+ "<zone name=\"Nowhere\" minLevel=\"1\" maxLevel=\"80\"></zone>" //
		+ "</zones>";

	// The Seven Signs: Dark Crypt is a catacomb (an island in x/y and a band in z, entered from Alpha through the priestess list and its gatekeeper for 700).
	static final String SIGNS_XML = "<zones>" //
		+ "<town name=\"Alpha\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/></town>" //
		+ "<island name=\"Dark Crypt\" minX=\"49000\" maxX=\"53000\" minY=\"-1000\" maxY=\"1000\" minZ=\"-5500\" maxZ=\"-4500\"/>" //
		+ "<zone name=\"Near Woods\" minLevel=\"10\" maxLevel=\"20\"><spot x=\"5000\" y=\"0\" z=\"0\"/><monster npcId=\"20120\" count=\"3\"/></zone>" //
		+ "<zone name=\"Dark Crypt\" minLevel=\"15\" maxLevel=\"25\" signs=\"catacomb\"><teleport town=\"Alpha\" x=\"50000\" y=\"0\" z=\"-5000\" fee=\"700\"/><spot x=\"52000\" y=\"0\" z=\"-5000\"/></zone>" //
		+ "<zone name=\"Old Tomb\" minLevel=\"15\" maxLevel=\"25\" signs=\"necropolis\"><teleport town=\"Alpha\" x=\"50000\" y=\"500\" z=\"-5000\" fee=\"900\"/><spot x=\"52000\" y=\"500\" z=\"-5000\"/></zone>" //
		+ "<priest town=\"Alpha\" npcId=\"9\" x=\"50\" y=\"50\" z=\"0\"/><dawnPriest town=\"Alpha\" npcId=\"10\" x=\"60\" y=\"50\" z=\"0\"/>" //
		+ "</zones>";

	static ZoneCatalog catalog() throws Exception
	{
		return ZoneCatalog.parse(XML);
	}

	static SupplyPlanner.Params supply()
	{
		// 10 potions, restock at a quarter (2); 30 minutes of shots at 12 kills x 6 shots; 2 scrolls; reserve max(500, 250/level, 10%).
		return new SupplyPlanner.Params(10, 0.25, 30, 0.2, 2, 500L, 250L, 0.10, 12.0, 6.0, 50_000L, 10, 200L);
	}

	static SupplyPlanner.Prices prices()
	{
		return new SupplyPlanner.Prices(90L, 7L, 400L, 0L);
	}

	static ColdLife.Context context(int afkChance) throws Exception
	{
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, afkChance, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0);
		return new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7));
	}

	static ColdBot bot(int level, String zone, long adena, long potions, long escapes, int x)
	{
		final ColdBot bot = new ColdBot();
		bot.setId(1);
		bot.setName("Tester");
		bot.setRace("Elf");
		bot.setLevel(level);
		bot.setActivity(ColdLife.HUNTING);
		bot.setZone(zone);
		bot.setAdena(adena);
		bot.setPotions(potions);
		bot.setEscapes(escapes);
		bot.setGearTier(level / 10);
		bot.setRewardClaimed(true);
		bot.setSoulshots(5000);
		bot.setX(x);
		return bot;
	}

	/** The weapon's P.Atk (weapon true) or the P.Def of the armor worn, for the made-up valuation in the gear payback test. */
	static double stat(Map<LivingGear.Slot, Integer> worn, boolean weapon)
	{
		double total = 0.0;
		for (Map.Entry<LivingGear.Slot, Integer> entry : worn.entrySet())
		{
			final LivingGear.Piece piece = PIECES.get(entry.getValue());
			if (piece == null)
			{
				continue;
			}
			total += weapon ? ((entry.getKey() == LivingGear.Slot.WEAPON) ? piece.pAtk() : 0.0) : ((entry.getKey() == LivingGear.Slot.WEAPON) ? 0.0 : piece.pDef());
		}
		return total;
	}

	static ColdBot inAlpha(int level, long adena, String target)
	{
		final ColdBot bot = bot(level, "Near Woods", adena, 10L, 2L, 0);
		bot.setActivity(ColdLife.IN_TOWN);
		bot.setTown("Alpha");
		bot.setGearTier(2);
		bot.setMoveTarget(target);
		bot.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		return bot;
	}

	static final DropYield.Items ITEMS = new DropYield.Items()
	{
		@Override
		public long sellPrice(int itemId)
		{
			return (itemId == 900) ? 0L : 100L; // 900 is a quest item
		}

		@Override
		public boolean herb(int itemId)
		{
			return itemId == 8600;
		}
	};

	static boolean near(double value, double expected)
	{
		return Math.abs(value - expected) < 1e-6;
	}

	static final long HOUR = 3_600_000L;

	static final String MERCHANT_XML = "<zones>" //
		+ "<town name=\"Giran\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/><route town=\"Gludio\" fee=\"1000\"/></town>" //
		+ "<town name=\"Gludio\" x=\"100000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"3\" x=\"100100\" y=\"0\" z=\"0\"/><grocer npcId=\"4\" x=\"100000\" y=\"100\" z=\"0\"/><route town=\"Giran\" fee=\"1000\"/></town>" //
		+ "<zone name=\"Hunt\" minLevel=\"15\" maxLevel=\"50\"><teleport town=\"Giran\" x=\"5000\" y=\"0\" z=\"0\" fee=\"500\"/><teleport town=\"Gludio\" x=\"105000\" y=\"0\" z=\"0\" fee=\"500\"/><spot x=\"5200\" y=\"0\" z=\"0\"/></zone>" //
		+ "<zone name=\"Devil's Isle\" minLevel=\"43\" maxLevel=\"48\"><teleport town=\"Giran\" x=\"43408\" y=\"206881\" z=\"-3752\" fee=\"5700\"/><spot x=\"44926\" y=\"206189\" z=\"-3711\"/></zone>" //
		+ "</zones>";

	static GearCrafting.Market market(Map<Integer, Long> stock, Map<Integer, Long> reference, Map<Integer, Long> vendor)
	{
		return new GearCrafting.Market()
		{
			@Override
			public long inStock(int itemId)
			{
				return stock.getOrDefault(itemId, 0L);
			}

			@Override
			public long referencePrice(int itemId)
			{
				return reference.getOrDefault(itemId, 0L);
			}

			@Override
			public long vendorPrice(int itemId)
			{
				return vendor.getOrDefault(itemId, 0L);
			}
		};
	}

	static GearCrafting.Market sharedMarket(Map<Integer, Long> stock, Map<Integer, Long> reference, Map<Integer, Long> vendor, double share)
	{
		return new GearCrafting.Market()
		{
			@Override
			public long inStock(int itemId)
			{
				return stock.getOrDefault(itemId, 0L);
			}

			@Override
			public long referencePrice(int itemId)
			{
				return reference.getOrDefault(itemId, 0L);
			}

			@Override
			public long vendorPrice(int itemId)
			{
				return vendor.getOrDefault(itemId, 0L);
			}

			@Override
			public double stockShare()
			{
				return share;
			}
		};
	}

	static List<RaidPlanner.Member> noBuffer(List<RaidPlanner.Member> pool)
	{
		final List<RaidPlanner.Member> list = new ArrayList<>(pool);
		list.removeIf(m -> m.seat() == RaidPlanner.Seat.BUFFER);
		return list;
	}

	static ColdLife.Context riskyContext(double deathsPerHour, long restEveryMs) throws Exception
	{
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		final ColdRisk.Params risk = new ColdRisk.Params(deathsPerHour, 90_000L, restEveryMs, 60_000L, 3_600_000L);
		return new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), risk, level -> 100_000L);
	}

	static final String GROUNDS_XML = "<zones><town name=\"T\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/></town>"
		+ "<zone name=\"Valley: Area 1\" ground=\"Valley\" minLevel=\"36\" maxLevel=\"40\"><spot x=\"3000\" y=\"0\" z=\"0\"/></zone><zone name=\"Valley: Area 2\" ground=\"Valley\" minLevel=\"36\" maxLevel=\"40\"><spot x=\"3500\" y=\"0\" z=\"0\"/></zone>"
		+ "<zone name=\"Marsh: Area 1\" ground=\"Marsh\" minLevel=\"36\" maxLevel=\"40\"><spot x=\"6000\" y=\"0\" z=\"0\"/></zone><zone name=\"Marsh: Area 2\" ground=\"Marsh\" minLevel=\"36\" maxLevel=\"40\"><spot x=\"6500\" y=\"0\" z=\"0\"/></zone>"
		+ "<zone name=\"Ridge: Area 1\" ground=\"Ridge\" minLevel=\"36\" maxLevel=\"40\"><spot x=\"9000\" y=\"0\" z=\"0\"/></zone><zone name=\"Ridge: Area 2\" ground=\"Ridge\" minLevel=\"36\" maxLevel=\"40\"><spot x=\"9500\" y=\"0\" z=\"0\"/></zone>"
		+ "<zone name=\"Plain\" minLevel=\"36\" maxLevel=\"40\"><spot x=\"12000\" y=\"0\" z=\"0\"/></zone></zones>";

	static ColdBot townBot(String zone, String target)
	{
		final ColdBot bot = bot(37, zone, 100_000L, 10L, 2L, 0);
		bot.setActivity(ColdLife.IN_TOWN);
		bot.setTown("T");
		bot.setGearTier(3);
		bot.setMoveTarget(target);
		bot.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		return bot;
	}

	static ColdLife.Context classContext() throws Exception
	{
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		return new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, new long[]
		{
			600_000L,
			1_200_000L,
			1_800_000L
		});
	}

	/** Advances the bot, a leg or a minute at a time, until {@code done} holds (at most 50 steps). */

	// A dead-end town (Dead) whose gatekeeper reaches no class master, a hub (Hub) and a far town (Far) with the second masters;
	// Pricey also has them but costs far more to reach directly than going through the hub.
	static final String DEAD_END_XML = "<zones>" //
		+ "<town name=\"Dead\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/><route town=\"Hub\" fee=\"500\"/><route town=\"Pricey\" fee=\"9000\"/></town>" //
		+ "<town name=\"Hub\" x=\"100000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"3\" x=\"100100\" y=\"0\" z=\"0\"/><grocer npcId=\"4\" x=\"100000\" y=\"100\" z=\"0\"/><route town=\"Dead\" fee=\"500\"/><route town=\"Far\" fee=\"700\"/></town>" //
		+ "<town name=\"Far\" x=\"200000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"5\" x=\"200100\" y=\"0\" z=\"0\"/><grocer npcId=\"6\" x=\"200000\" y=\"100\" z=\"0\"/><master script=\"ElfHumanFighterChange2\" npcId=\"7\" x=\"200000\" y=\"300\" z=\"0\"/><route town=\"Hub\" fee=\"700\"/></town>" //
		+ "<town name=\"Pricey\" x=\"300000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"8\" x=\"300100\" y=\"0\" z=\"0\"/><grocer npcId=\"9\" x=\"300000\" y=\"100\" z=\"0\"/><master script=\"ElfHumanFighterChange2\" npcId=\"10\" x=\"300000\" y=\"300\" z=\"0\"/><route town=\"Dead\" fee=\"9000\"/></town>" //
		+ "<zone name=\"Dead Hills\" minLevel=\"1\" maxLevel=\"80\"><teleport town=\"Dead\" x=\"5000\" y=\"0\" z=\"0\" fee=\"100\"/><spot x=\"6000\" y=\"0\" z=\"0\"/></zone>" //
		+ "</zones>";

	/** Free for the low levels, the class change before the shopping, a way to every master, and the class change first of all goals. */
	/** One row of a quest_steps.tsv written for a test: the columns ColdQuest reads, the rest blank. */
	static String questRow(String... pairs)
	{
		final String[] columns =
		{
			"quest_id", "quest_name", "quest_run", "quest_timer_reason", "task", "kind", "npc_id", "npc_name", "npc_spawns", "spawn_at", "monster_ids", "item_id", "need_count", "chance", "count_rule", "gives", "takes", "next_step", "reward_items", "reward_exp", "reward_sp", "equip_item", "requires", "ground", "sp_per_item", "adena"
		};
		final Map<String, String> cells = new HashMap<>();
		for (int i = 0; i < pairs.length; i += 2)
		{
			cells.put(pairs[i], pairs[i + 1]);
		}
		final StringBuilder sb = new StringBuilder();
		for (String c : columns)
		{
			sb.append(sb.isEmpty() ? "" : "\t").append(cells.getOrDefault(c, ""));
		}
		return sb.toString();
	}

	static ColdBot stored0(ColdBot like)
	{
		final ColdBot cold = new ColdBot();
		cold.setId(like.getId());
		cold.setLevel(like.getLevel());
		cold.setPetRun(like.getPetRun());
		cold.setPet(like.getPet());
		cold.setItems(BotItems.decode(null, "3500:1"));
		return cold;
	}

	/** The three shortcuts of the quest runner fixed together: quest experience levels the bot, a far NPC costs the walk, Q402's SP follows its coins. */
	/** Subclasses by the village masters' rules, the row's two classes, and the noblesse path (Q234, Q373, Q235, a subclass, the Possessor quests). */
	/** The Monument's weapons as the gear rules read them (type, hands, magic), and the pieces a hero swaps. */
	static final Map<Integer, LivingGear.Piece> HERO_PIECES = new HashMap<>();
	static
	{
		for (Object[] row : new Object[][]
		{
			{ 6611, "Infinity Blade", "SWORD", false, false }, { 6612, "Infinity Cleaver", "SWORD", false, true }, { 6613, "Infinity Axe", "BLUNT", false, false },
			{ 6614, "Infinity Rod", "BLUNT", true, false }, { 6615, "Infinity Crusher", "BLUNT", false, true }, { 6616, "Infinity Scepter", "BLUNT", true, true },
			{ 6617, "Infinity Stinger", "DAGGER", false, false }, { 6618, "Infinity Fang", "DUALFIST", false, true }, { 6619, "Infinity Bow", "BOW", false, true },
			{ 6620, "Infinity Wing", "DUAL", false, true }, { 6621, "Infinity Spear", "POLE", false, true }
		})
		{
			final boolean magic = (Boolean) row[3];
			HERO_PIECES.put((Integer) row[0], weapon((Integer) row[0], (String) row[1], 5, (String) row[2], magic, (Boolean) row[4], magic ? 169 : 379, magic ? 379 : 169, 0L));
		}
		HERO_PIECES.put(50, weapon(50, "Shop Sword", 4, "SWORD", false, false, 300, 100, 5000L));
		HERO_PIECES.put(51, weapon(51, "Shop Great Sword", 4, "SWORD", false, true, 320, 100, 5000L));
		HERO_PIECES.put(52, weapon(52, "Better Sword", 5, "SWORD", false, false, 500, 100, 5000L));
		HERO_PIECES.put(53, armor(53, "Shield", LivingGear.Kind.SHIELD, "NONE", false, 200, 0, 3000L));
	}

	/** A small skill tree: a free skill, two levels of one skill, a spellbook skill, an unsold book, and a level 30 one. */
	static final List<SkillPlanner.Entry> TREE = List.of( //
		new SkillPlanner.Entry(100, 1, 1, 0L, 0, 0L, true), //
		new SkillPlanner.Entry(101, 1, 5, 100L, 0, 0L, false), //
		new SkillPlanner.Entry(101, 2, 10, 200L, 0, 0L, false), //
		new SkillPlanner.Entry(102, 1, 10, 300L, 1049, 500L, false), //
		new SkillPlanner.Entry(103, 1, 10, 50L, 999, 0L, false), //
		new SkillPlanner.Entry(104, 1, 12, 150L, 0, 0L, false), //
		new SkillPlanner.Entry(105, 1, 30, 10L, 0, 0L, false));

	static ColdLife.Context skillContext() throws Exception
	{
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		return new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, null, classId -> TREE);
	}

	static LivingGear.Piece weapon(int id, String name, int grade, String type, boolean magic, boolean twoHanded, int pAtk, int mAtk, long sell)
	{
		return new LivingGear.Piece(id, name, LivingGear.Kind.WEAPON, grade, type, magic, twoHanded, false, pAtk, mAtk, 0, 0, sell);
	}

	static LivingGear.Piece armor(int id, String name, LivingGear.Kind kind, String type, boolean fullBody, int pDef, int mDef, long sell)
	{
		return new LivingGear.Piece(id, name, kind, 0, type, false, false, fullBody, 0, 0, pDef, mDef, sell);
	}

	static final Map<Integer, LivingGear.Piece> PIECES = new HashMap<>();
	static
	{
		for (LivingGear.Piece piece : List.of( //
			weapon(10, "Short Sword", 0, "SWORD", false, false, 20, 10, 100), //
			weapon(11, "Long Sword", 0, "SWORD", false, false, 30, 15, 2500), //
			weapon(12, "Bow", 0, "BOW", false, true, 40, 15, 2000), //
			weapon(13, "Sword of D", 1, "SWORD", false, false, 60, 30, 25000), //
			weapon(14, "Staff", 0, "BLUNT", true, true, 10, 30, 1000), //
			weapon(15, "Two-Hander", 0, "SWORD", false, true, 50, 20, 3000), //
			weapon(16, "Shadow Item: Crimson Sword", 1, "SWORD", false, false, 60, 30, 0), //
			weapon(17, "Sword of C", 2, "SWORD", false, false, 90, 40, 1000), // above the grade of a level 20 to 39 bot
			weapon(18, "Shadow Item: Tallum Blade", 2, "SWORD", false, false, 60, 40, 0), // a C shadow weapon, as strong as the Sword of D
			weapon(7820, "Traveler Sword", 0, "SWORD", false, false, 35, 10, 0), // Miss Queen's, unsellable
			armor(20, "Shirt", LivingGear.Kind.CHEST, "LIGHT", false, 10, 0, 10), //
			armor(21, "Pants", LivingGear.Kind.LEGS, "LIGHT", false, 6, 0, 10), //
			armor(22, "Plate", LivingGear.Kind.CHEST, "HEAVY", false, 30, 0, 4000), //
			armor(23, "Plate Legs", LivingGear.Kind.LEGS, "HEAVY", false, 20, 0, 3000), //
			armor(24, "Full Plate", LivingGear.Kind.CHEST, "HEAVY", true, 55, 0, 10000), //
			armor(30, "Shield", LivingGear.Kind.SHIELD, "SHIELD", false, 15, 0, 1500), //
			armor(40, "Ring", LivingGear.Kind.RING, "NONE", false, 0, 5, 500), //
			armor(41, "Better Ring", LivingGear.Kind.RING, "NONE", false, 0, 8, 1000), //
			armor(50, "Helmet", LivingGear.Kind.HEAD, "NONE", false, 8, 0, 750)))
		{
			PIECES.put(piece.itemId(), piece);
		}
	}

	static final LivingGear.Items GEAR_ITEMS = PIECES::get;

	/**
	 * The real class table, except that the two base fighters the fixture bots default to (0 and 18) wear swords only: the fixture shop
	 * stocks a bow beside its swords, so a bot that may wear anything would pick the bow. A class decides the weapons now, not the shop's fit.
	 */
	static
	{
		try
		{
			final List<String> lines = new java.util.ArrayList<>(java.nio.file.Files.readAllLines(java.nio.file.Path.of("dist/game/modules/living-population/data/class_weapons.tsv")));
			lines.add("0\tFixtureHuman\t0\t-1\tSWORD\t0\t0");
			lines.add("18\tFixtureElf\t0\t-1\tSWORD\t0\t0");
			org.l2jmobius.gameserver.livingpop.WeaponRules.setTable(org.l2jmobius.gameserver.livingpop.WeaponRules.parse(lines));
		}
		catch (java.io.IOException e)
		{
			throw new IllegalStateException(e);
		}
	}

	static final LivingGear.Fit WARRIOR = new LivingGear.Fit("HEAVY", Set.of("SWORD"), false, true, 0);

	static Map<LivingGear.Slot, Integer> gear(String text)
	{
		return LivingGear.decode(text);
	}

	static DropYield.Items plainItems()
	{
		return new DropYield.Items()
		{
			@Override
			public long sellPrice(int itemId)
			{
				return 10L;
			}

			@Override
			public boolean herb(int itemId)
			{
				return false;
			}
		};
	}

	static final List<LivingGear.Offer> OFFERS = List.of( //
		new LivingGear.Offer(PIECES.get(11), 5000L, true), //
		new LivingGear.Offer(PIECES.get(13), 50_000L, false), //
		new LivingGear.Offer(PIECES.get(22), 8000L, true), //
		new LivingGear.Offer(PIECES.get(23), 6000L, false), //
		new LivingGear.Offer(PIECES.get(24), 20_000L, false), //
		new LivingGear.Offer(PIECES.get(30), 3000L, true), //
		new LivingGear.Offer(PIECES.get(40), 1000L, true), //
		new LivingGear.Offer(PIECES.get(41), 2000L, false), //
		new LivingGear.Offer(PIECES.get(50), 1500L, true), //
		new LivingGear.Offer(PIECES.get(14), 4000L, true)); // a retail staff: a mage class has a weapon to buy, now that the class decides the types

	static ColdLife.Context gearContext() throws Exception
	{
		return gearContext(Set.of());
	}

	/** @param notPlayer the weapons the gear filter now knows are not player gear */
	static ColdLife.Context gearContext(Set<Integer> notPlayer) throws Exception
	{
		return gearContext(notPlayer, List.of());
	}

	/** @param extra offers the shops sell besides the usual ones */
	static ColdLife.Context gearContext(Set<Integer> notPlayer, List<LivingGear.Offer> extra) throws Exception
	{
		final List<LivingGear.Offer> sold = new ArrayList<>(OFFERS);
		sold.addAll(extra);
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		final ColdLife.GearShop shop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return GEAR_ITEMS;
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return WARRIOR;
			}

			@Override
			public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
			{
				return sold;
			}

			@Override
			public boolean wearable(int itemId)
			{
				return itemId != 50;
			}

			@Override
			public int tierStep()
			{
				return 10;
			}

			@Override
			public boolean notPlayerWeapon(int itemId)
			{
				return notPlayer.contains(itemId);
			}
		};
		return new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, null, null, shop);
	}

	static final int IRON_ORE = 1864;
	static final int RECIPE = 3000;

	/** The gear context with items kept by id: a bag of the given slots, a warehouse of 100, gear kept for 5 levels. */
	static ColdLife.Context storageContext(int carry, ColdLife.Workshop workshop) throws Exception
	{
		final ColdLife.Context base = gearContext();
		final ColdLife.Storage storage = new ColdLife.Storage()
		{
			@Override
			public BotItems.Catalog catalog()
			{
				return new BotItems.Catalog()
				{
					@Override
					public long vendorPrice(int itemId)
					{
						final LivingGear.Piece piece = PIECES.get(itemId);
						return (piece != null) ? piece.sellPrice() : (itemId == IRON_ORE) ? 10L : 0L;
					}

					@Override
					public boolean stackable(int itemId)
					{
						return itemId >= 1000;
					}
				};
			}

			@Override
			public int carryLimit(ColdBot bot)
			{
				return carry;
			}

			@Override
			public int warehouseLimit(ColdBot bot)
			{
				return 100;
			}

			@Override
			public String name(int itemId)
			{
				final LivingGear.Piece piece = PIECES.get(itemId);
				return (piece != null) ? piece.name() : (itemId == IRON_ORE) ? "Iron Ore" : null;
			}

			@Override
			public int futureGearLevels()
			{
				return 5;
			}
		};
		return new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), base.gear(), base.combat(), workshop, storage);
	}

	/**
	 * {@link #storageContext} with a town trader: it pays 1.2 times the vendor price, buys up to cap of each item a town's
	 * stock holds, and only the vendor takes the Short Sword (no grade junk). Its purchases land in stock.
	 */
	static ColdLife.Context traderContext(int warehouse, Map<String, Map<Integer, Long>> stock, long cap) throws Exception
	{
		final ColdLife.Context base = storageContext(10, null);
		final ColdLife.Storage plain = base.storage();
		final ColdLife.Storage storage = new ColdLife.Storage()
		{
			@Override
			public BotItems.Catalog catalog()
			{
				return plain.catalog();
			}

			@Override
			public int carryLimit(ColdBot bot)
			{
				return plain.carryLimit(bot);
			}

			@Override
			public int warehouseLimit(ColdBot bot)
			{
				return warehouse;
			}

			@Override
			public String name(int itemId)
			{
				return plain.name(itemId);
			}

			@Override
			public int futureGearLevels()
			{
				return plain.futureGearLevels();
			}

			@Override
			public BotItems.Market market(ColdBot bot, String town)
			{
				return new BotItems.Market()
				{
					@Override
					public long room(int itemId)
					{
						return Math.max(0L, cap - stock.getOrDefault(town, Map.of()).getOrDefault(itemId, 0L));
					}

					@Override
					public boolean vendorOnly(int itemId)
					{
						return itemId == 10;
					}
				};
			}

			@Override
			public long traderPrice(int itemId)
			{
				return (plain.catalog().vendorPrice(itemId) * 120L) / 100L;
			}

			@Override
			public void toTrader(ColdBot bot, String town, int itemId, long count)
			{
				stock.computeIfAbsent(town, t -> new HashMap<>()).merge(itemId, count, Long::sum);
				bot.soldToTrader(town, itemId);
			}

			@Override
			public Map<Integer, Long> usedGear(String town)
			{
				final Map<Integer, Long> used = new HashMap<>();
				stock.getOrDefault(town, Map.of()).forEach((itemId, count) ->
				{
					if ((count > 0L) && (PIECES.get(itemId) != null))
					{
						used.put(itemId, count);
					}
				});
				return used;
			}

			@Override
			public long usedPrice(int itemId)
			{
				return (itemId == 11) ? 4000L : (2L * plain.catalog().vendorPrice(itemId));
			}

			@Override
			public boolean buyUsed(ColdBot bot, String town, int itemId, long price)
			{
				final Map<Integer, Long> here = stock.get(town);
				if ((here == null) || (here.getOrDefault(itemId, 0L) <= 0L))
				{
					return false;
				}
				here.merge(itemId, -1L, Long::sum);
				return true;
			}
		};
		return new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), base.gear(), base.combat(), null, storage);
	}

	/** A Merchant who only answers for one hunter's order and its recipe. */
	static ColdLife.Workshop orderWorkshop(GearOrders.Order[] order, GearCrafting.Recipe recipe)
	{
		return new ColdLife.Workshop()
		{
			@Override
			public ShotCrafting.Prices prices()
			{
				return ShotCrafting.Prices.standard();
			}

			@Override
			public Map<Integer, Double> wanted()
			{
				return Map.of();
			}

			@Override
			public long onSale(String town, int shotItemId)
			{
				return 0L;
			}

			@Override
			public String recipeTown(int recipeItemId, String preferred)
			{
				return null;
			}

			@Override
			public long recipePrice(int recipeItemId)
			{
				return 0L;
			}

			@Override
			public boolean buyRecipe(String town, int recipeItemId, long price)
			{
				return false;
			}

			@Override
			public void list(String town, long owner, int shotItemId, long count)
			{
			}

			@Override
			public long craftMs()
			{
				return 60_000L;
			}

			@Override
			public double hoursOfStock()
			{
				return 1.0;
			}

			@Override
			public long maxCrafts()
			{
				return 1L;
			}

			@Override
			public int shotFor(ColdBot bot)
			{
				return 1463;
			}

			@Override
			public long shotPrice(String town, int shotItemId)
			{
				return 14L;
			}

			@Override
			public long buyBack(int shotItemId, long count)
			{
				return -1L;
			}

			@Override
			public boolean buyShots(String town, int shotItemId, long count, long unitPrice)
			{
				return false;
			}

			@Override
			public List<GearCrafting.Recipe> gearRecipes()
			{
				return List.of(recipe);
			}

			@Override
			public GearOrders.Order gearOrder(long botId)
			{
				return ((order[0] != null) && (order[0].botId() == botId)) ? order[0] : null;
			}
		};
	}

	/** The gear context with an exchange NPC in every town that gives the shadow Crimson Sword (16, wears for 60 minutes) for a D coupon, and the sim's rates when {@code model} is set. */
	static ColdLife.Context couponContext(long expToNext)
	{
		return couponContext(expToNext, null);
	}

	/** @param exchangeTown the only town whose exchange swaps coupons, or null for every town */
	static ColdLife.Context couponContext(long expToNext, String exchangeTown)
	{
		try
		{
			final ColdLife.Context base = gearContext();
			final ColdLife.GearShop shop = new ColdLife.GearShop()
			{
				@Override
				public LivingGear.Items items()
				{
					return base.gear().items();
				}

				@Override
				public LivingGear.Fit fit(int classId)
				{
					return WARRIOR;
				}

				@Override
				public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
				{
					return OFFERS;
				}

				@Override
				public boolean wearable(int itemId)
				{
					return itemId != 50;
				}

				@Override
				public int tierStep()
				{
					return 10;
				}

				@Override
				public int shadowMinutes(int itemId)
				{
					return (itemId == 16) ? 60 : 0;
				}

				@Override
				public List<LivingGear.Piece> exchange(ZoneCatalog.Town town, int couponId)
				{
					return ((couponId == ColdLife.COUPON_D) && ((exchangeTown == null) || exchangeTown.equals(town.name()))) ? List.of(PIECES.get(16)) : List.of();
				}
			};
			return new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), null, level -> expToNext, null, null, shop);
		}
		catch (Exception e)
		{
			throw new IllegalStateException(e);
		}
	}

	// FPC-277. Isle sits on an island; Shore is on the mainland but closer to Isle in a straight line than to Main; Rock is
	// an island with no town, reached by Main's gatekeeper.
	static final String ISLAND_XML = "<zones>" //
		+ "<town name=\"Isle\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/><route town=\"Main\" fee=\"500\"/></town>" //
		+ "<town name=\"Main\" x=\"40000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"3\" x=\"40100\" y=\"0\" z=\"0\"/><grocer npcId=\"4\" x=\"40000\" y=\"100\" z=\"0\"/><route town=\"Isle\" fee=\"500\"/></town>" //
		+ "<island name=\"The Isle\" minX=\"-10000\" maxX=\"10000\" minY=\"-10000\" maxY=\"10000\"/>" //
		+ "<island name=\"The Rock\" minX=\"60000\" maxX=\"70000\" minY=\"-5000\" maxY=\"5000\"/>" //
		+ "<zone name=\"Isle Newbies\" minLevel=\"1\" maxLevel=\"10\" starterRace=\"Human\"><spot x=\"2000\" y=\"0\" z=\"0\"/></zone>" //
		+ "<zone name=\"Shore\" minLevel=\"15\" maxLevel=\"25\"><teleport town=\"Main\" x=\"14000\" y=\"0\" z=\"0\" fee=\"100\"/><spot x=\"14000\" y=\"0\" z=\"0\"/></zone>" //
		+ "<zone name=\"Rock\" minLevel=\"30\" maxLevel=\"40\"><teleport town=\"Main\" x=\"65000\" y=\"0\" z=\"0\" fee=\"300\"/><spot x=\"65000\" y=\"0\" z=\"0\"/></zone>" //
		+ "</zones>";

	// FPC-296. One land: Home's newbie grounds lie 20000 out of town (past the walk range), Far is a whole continent away
	// with a gatekeeper route to Home, Lone has no route there.
	static final String STARTER_XML = "<zones>" //
		+ "<town name=\"Home\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/></town>" //
		+ "<town name=\"Far\" x=\"-100000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"3\" x=\"-100100\" y=\"0\" z=\"0\"/><grocer npcId=\"4\" x=\"-100000\" y=\"100\" z=\"0\"/><route town=\"Home\" fee=\"700\"/></town>" //
		+ "<town name=\"Lone\" x=\"0\" y=\"100000\" z=\"0\"><gatekeeper npcId=\"5\" x=\"100\" y=\"100000\" z=\"0\"/><grocer npcId=\"6\" x=\"0\" y=\"100100\" z=\"0\"/></town>" //
		+ "<zone name=\"Home Newbies\" minLevel=\"1\" maxLevel=\"10\" starterRace=\"Elf\"><spot x=\"20000\" y=\"0\" z=\"0\"/></zone>" //
		+ "</zones>";

	/**
	 * A river runs north to south at x 1000 to 1400 (water), with a bridge at y 3000 to 3200 over it. Walking from x 0 to
	 * x 2400 at y 0 must take the bridge, not the water.
	 */
	static final LivingRoute.Terrain RIVER = new LivingRoute.Terrain()
	{
		@Override
		public boolean known(int x, int y)
		{
			return (Math.abs(x) < 20000) && (Math.abs(y) < 20000);
		}

		@Override
		public int height(int x, int y, int z)
		{
			return (river(x) && !bridge(y)) ? -200 : 0;
		}

		@Override
		public boolean water(int x, int y, int z)
		{
			return river(x) && (z < -50);
		}

		@Override
		public boolean canWalk(int x, int y, int z, int tx, int ty, int tz)
		{
			return true; // the river bed is walkable ground, as it is in the geodata
		}

		private boolean river(int x)
		{
			return (x >= 1000) && (x <= 1400);
		}

		private boolean bridge(int y)
		{
			return (y >= 3000) && (y <= 3200);
		}
	};

	/** A stub of the clan quest fights: each span of a hunt kills its monster {@code perSpan} times in {@code spanMs}; the hunts named in {@code dry} kill nothing. */
	static ClanQuests.Fights questFights(long spanMs, int perSpan, java.util.Set<String> dry)
	{
		final Map<String, Integer> monster = Map.ofEntries(Map.entry("harit", 20644), Map.entry("vanor", 20685), Map.entry("oel", 20576), Map.entry("chests", 27173), Map.entry("blitz", 27178), Map.entry("drake", 20285), Map.entry("thunder", 20282), Map.entry("giants", 20656), Map.entry("graveguard", 20668), Map.entry("keymaster", 27179), Map.entry("gravekeeper", 27181));
		return new ClanQuests.Fights()
		{
			@Override
			public ClanQuests.Span span(long bot, String hunt)
			{
				final List<Integer> killed = new ArrayList<>();
				for (int i = 0; (i < perSpan) && !dry.contains(hunt); i++)
				{
					killed.add(monster.get(hunt));
				}
				return new ClanQuests.Span(spanMs, killed, List.of());
			}

			@Override
			public ClanQuests.Span partySpan(List<Long> team, String hunt)
			{
				return span(team.get(0), hunt);
			}

			@Override
			public ZoneCatalog.Point at(String hunt)
			{
				return Set.of("chests", "blitz", "keymaster").contains(hunt) ? null : new ZoneCatalog.Point(100000, 100000, 0);
			}

			@Override
			public long travelMs(ZoneCatalog.Point from, ZoneCatalog.Point to)
			{
				return Math.round(Math.hypot(from.x() - to.x(), from.y() - to.y()) / 120.0 * 1000.0);
			}

			@Override
			public ClanQuests.Span fight(List<Long> team, List<Integer> foes)
			{
				final boolean win = !foes.stream().anyMatch(id -> dry.contains(Map.of(27173, "chests", 27174, "chests", 27175, "chests", 27176, "chests", 27177, "chests", 27178, "blitz", 27179, "keymaster").get(id)));
				return new ClanQuests.Span(spanMs, win ? foes : List.of(), win ? List.of() : team);
			}
		};
	}

	/** @return the fights, each span and fight passed through {@code play} (the record of a run) */
	static ClanQuests.Fights recording(ClanQuests.Fights live, java.util.function.Function<Supplier<ClanQuests.Span>, ClanQuests.Span> play)
	{
		return new ClanQuests.Fights()
		{
			@Override
			public ClanQuests.Span span(long bot, String hunt)
			{
				return play.apply(() -> live.span(bot, hunt));
			}

			@Override
			public ClanQuests.Span partySpan(List<Long> team, String hunt)
			{
				return play.apply(() -> live.partySpan(team, hunt));
			}

			@Override
			public ZoneCatalog.Point at(String hunt)
			{
				return live.at(hunt);
			}

			@Override
			public long travelMs(ZoneCatalog.Point from, ZoneCatalog.Point to)
			{
				return live.travelMs(from, to);
			}

			@Override
			public ClanQuests.Span fight(List<Long> team, List<Integer> foes)
			{
				return play.apply(() -> live.fight(team, foes));
			}
		};
	}

	// Plain has no Newbie Guide; Guide has one. Both are free to hop between at the levels of the Newbie Helper.
	static final String GUIDE_XML = "<zones>" //
		+ "<town name=\"Plain\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/><route town=\"Guide\" fee=\"5000\"/></town>" //
		+ "<town name=\"Guide\" x=\"100000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"3\" x=\"100100\" y=\"0\" z=\"0\"/><grocer npcId=\"4\" x=\"100000\" y=\"100\" z=\"0\"/><newbieGuide npcId=\"5\" x=\"100000\" y=\"300\" z=\"0\"/><route town=\"Plain\" fee=\"5000\"/></town>" //
		+ "<zone name=\"Plain Field\" minLevel=\"1\" maxLevel=\"40\"><spot x=\"3000\" y=\"0\" z=\"0\"/></zone>" //
		+ "</zones>";

	static ColdLife.Context guideContext(int freeLevel) throws Exception
	{
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0, ColdLife.Params.DEFAULT_SPIRITSHOTS_PER_KILL, freeLevel);
		return new ColdLife.Context(ZoneCatalog.parse(GUIDE_XML), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7));
	}

	static final int[] BASE = {40, 40, 40, 40, 40, 40}; // a class's base stats, far from the floor

	static BotHennas.Dye dye(int id, long cost, int... stats)
	{
		return new BotHennas.Dye(id, 4000 + id, stats, 10, cost - 100L, 10L, 50L);
	}

	static void check(String label, boolean condition)
	{
		_checks++;
		if (!condition)
		{
			_failures++;
			System.out.println("  FAIL: " + label);
		}
	}

	static SevenSignsRules.State signs(int period, int winner, int avarice, int gnosis)
	{
		return new SevenSignsRules.State(period, 3, winner, avarice, gnosis, false, false, true);
	}

	static ColdLife.Context signsContext() throws Exception
	{
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0);
		return new ColdLife.Context(ZoneCatalog.parse(SIGNS_XML), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7));
	}

	/** A bot of the first class change standing in Alpha, rested and stocked, ready to pick a zone. */
	static ColdBot signsBot(long id, int level)
	{
		final ColdBot bot = bot(level, "Near Woods", 100_000L, 100L, 2L, 0);
		bot.setId(id);
		bot.setClassId(1);
		bot.setActivity(ColdLife.IN_TOWN);
		bot.setTown("Alpha");
		return bot;
	}

	/** Runs a bot that is out of potions through its town visit until it hunts again (it joins the Seven Signs when it leaves town). */

	// Deep Crypt: the Dungeon Gatekeeper stands {gate} east of Alpha; Beta (40000 east) is the nearer town when he is far east; the priestess in Alpha hops to 500 short of him.
	static String entranceXml(int gateX)
	{
		return "<zones>" //
			+ "<town name=\"Alpha\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/><route town=\"Beta\" fee=\"500\"/></town>" //
			+ "<town name=\"Beta\" x=\"40000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"3\" x=\"40100\" y=\"0\" z=\"0\"/><grocer npcId=\"4\" x=\"40000\" y=\"100\" z=\"0\"/><route town=\"Alpha\" fee=\"500\"/></town>" //
			+ "<priest town=\"Alpha\" npcId=\"9\" x=\"50\" y=\"50\" z=\"0\"/><dawnPriest town=\"Alpha\" npcId=\"10\" x=\"60\" y=\"50\" z=\"0\"/>" //
			+ "<island name=\"Deep Crypt\" minX=\"89000\" maxX=\"93000\" minY=\"-1000\" maxY=\"1000\" minZ=\"-5500\" maxZ=\"-4500\"/>" //
			+ "<zone name=\"Near Woods\" minLevel=\"10\" maxLevel=\"20\"><spot x=\"5000\" y=\"0\" z=\"0\"/><monster npcId=\"20120\" count=\"3\"/></zone>" //
			+ "<zone name=\"Deep Crypt\" minLevel=\"15\" maxLevel=\"25\" signs=\"catacomb\"><entrance npcId=\"7\" x=\"" + gateX + "\" y=\"0\" z=\"-5000\" landX=\"90000\" landY=\"0\" landZ=\"-5000\"/>" //
			+ "<teleport town=\"Alpha\" x=\"41500\" y=\"0\" z=\"-3000\" fee=\"0\" ancient=\"1000\" ancientLow=\"600\"/><spot x=\"92000\" y=\"0\" z=\"-5000\"/></zone>" //
			+ "</zones>";
	}

	static ColdLife.Context entranceContext(int gateX) throws Exception
	{
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0);
		return new ColdLife.Context(ZoneCatalog.parse(entranceXml(gateX)), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7));
	}

	/** A member that has outgrown the woods, leaving town: the activities it passes through and the end state. */

	/** {@link #mammonBot} wearing its sealed piece (900) instead of carrying it. */
	static ColdBot wornSealedBot(long id)
	{
		final ColdBot bot = mammonBot(id);
		bot.getItems().remove(900, 1L);
		bot.setGear("weapon:11,chest:900,legs:21");
		return bot;
	}

	/** @return the unsealings the economy ledger counts at Mammon over the last two hours */
	static long unsealedInLedger()
	{
		final long[] cell = EconomyLedger.get().moves("Mammon", 2L * 3_600_000L, LivingClock.now()).get(EconomyLedger.Move.UNSEALED);
		return (cell == null) ? 0L : cell[0];
	}

	/** A member bot that has just arrived in the Catacomb "Dark Crypt" with a sealed piece (900) and 150 Ancient Adena, wearing a shirt. */
	static ColdBot mammonBot(long id)
	{
		final ColdBot bot = bot(20, "Dark Crypt", 100_000L, 100L, 2L, 50000);
		bot.setId(id);
		bot.setClassId(1);
		bot.setY(0);
		bot.setZ(-5000);
		bot.setTown(null);
		bot.setSigns(SevenSignsRules.SEAL_STRIFE, 3);
		bot.setSignsSide(SevenSignsRules.CABAL_DUSK, 0);
		bot.setGear("weapon:11,chest:20,legs:21");
		bot.getItems().takeIn(900, 1L);
		bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 150L);
		bot.setActivity(ColdLife.TO_ZONE);
		bot.setLeg(new TravelLeg(new ZoneCatalog.Point(50000, 0, -5000), new ZoneCatalog.Point(52000, 0, -5000), 0L, 0L));
		return bot;
	}

}
