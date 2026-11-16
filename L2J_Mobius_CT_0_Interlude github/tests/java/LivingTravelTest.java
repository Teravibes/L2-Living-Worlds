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
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;
import java.util.function.Supplier;

import org.l2jmobius.gameserver.livingpop.ClanCastleRules;
import org.l2jmobius.gameserver.livingpop.ClanGoals;
import org.l2jmobius.gameserver.livingpop.ClanHalls;
import org.l2jmobius.gameserver.livingpop.HallSieges;
import org.l2jmobius.gameserver.livingpop.BotHennas;
import org.l2jmobius.gameserver.livingpop.Augments;
import org.l2jmobius.gameserver.livingpop.FishRewards;
import org.l2jmobius.gameserver.livingpop.ClanQuests;
import org.l2jmobius.gameserver.livingpop.ClanRules;
import org.l2jmobius.gameserver.livingpop.BotItems;
import org.l2jmobius.gameserver.livingpop.BotMounts;
import org.l2jmobius.gameserver.livingpop.ClanHooks;
import org.l2jmobius.gameserver.livingpop.BotTraits;
import org.l2jmobius.gameserver.livingpop.PartyHistory;
import org.l2jmobius.gameserver.livingpop.ClanLife;
import org.l2jmobius.gameserver.livingpop.ColdFishing;
import org.l2jmobius.gameserver.livingpop.ClassPath;
import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.ColdHeroes;
import org.l2jmobius.gameserver.livingpop.ColdOlympiad;
import org.l2jmobius.gameserver.livingpop.HotOlympiad;
import org.l2jmobius.gameserver.livingpop.ColdCursed;
import org.l2jmobius.gameserver.livingpop.ColdQuest;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.ColdRisk;
import org.l2jmobius.gameserver.livingpop.Crafters;
import org.l2jmobius.gameserver.livingpop.CrowdRules;
import org.l2jmobius.gameserver.livingpop.Crystallizer;
import org.l2jmobius.gameserver.livingpop.ColdSeedPlan;
import org.l2jmobius.gameserver.livingpop.DecisionLog;
import org.l2jmobius.gameserver.livingpop.DropYield;
import org.l2jmobius.gameserver.livingpop.EconomyLedger;
import org.l2jmobius.gameserver.livingpop.LivingClock;
import org.l2jmobius.gameserver.livingpop.ManorPlanner;
import org.l2jmobius.gameserver.livingpop.MerchantPlanner;
import org.l2jmobius.gameserver.livingpop.TownCrowd;
import org.l2jmobius.gameserver.livingpop.TownErrands;
import org.l2jmobius.gameserver.livingpop.TownWalks;
import org.l2jmobius.gameserver.livingpop.GearPlanner;
import org.l2jmobius.gameserver.livingpop.GearSources;
import org.l2jmobius.gameserver.livingpop.BeastFeeding;
import org.l2jmobius.gameserver.livingpop.PotionPlanner;
import org.l2jmobius.gameserver.livingpop.BotStores;
import org.l2jmobius.gameserver.livingpop.QuestBook;
import org.l2jmobius.gameserver.livingpop.RaidLoot;
import org.l2jmobius.gameserver.livingpop.GrandBossEntry;
import org.l2jmobius.gameserver.livingpop.RaidPlanner;
import org.l2jmobius.gameserver.livingpop.GearCrafting;
import org.l2jmobius.gameserver.livingpop.GearOrders;
import org.l2jmobius.gameserver.livingpop.PlayerRequests;
import org.l2jmobius.gameserver.livingpop.RaidStats;
import org.l2jmobius.gameserver.livingpop.ShotCrafting;
import org.l2jmobius.gameserver.livingpop.ShotDemand;
import org.l2jmobius.gameserver.livingpop.TownStock;
import org.l2jmobius.gameserver.livingpop.RecipeGoals;
import org.l2jmobius.gameserver.livingpop.WantedList;
import org.l2jmobius.gameserver.livingpop.GearRules;
import org.l2jmobius.gameserver.livingpop.GoalPlanner;
import org.l2jmobius.gameserver.livingpop.GoalRoute;
import org.l2jmobius.gameserver.livingpop.LivingChat;
import org.l2jmobius.gameserver.livingpop.LivingGear;
import org.l2jmobius.gameserver.livingpop.LivingPopulationConfig;
import org.l2jmobius.gameserver.livingpop.LivingRoute;
import org.l2jmobius.gameserver.livingpop.BotParties;
import org.l2jmobius.gameserver.livingpop.LivingSupplies;
import org.l2jmobius.gameserver.livingpop.ZoneCombat;
import org.l2jmobius.gameserver.livingpop.SkillPlanner;
import org.l2jmobius.gameserver.livingpop.Subclasses;
import org.l2jmobius.gameserver.livingpop.SupplyPlanner;
import org.l2jmobius.gameserver.livingpop.TravelConfig;
import org.l2jmobius.gameserver.livingpop.TravelLeg;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.FestivalDirector;
import org.l2jmobius.gameserver.livingpop.FestivalRules;
import org.l2jmobius.gameserver.livingpop.MammonRules;
import org.l2jmobius.gameserver.livingpop.SevenSignsRules;
import org.l2jmobius.gameserver.livingpop.StrifeContest;
import org.l2jmobius.gameserver.livingpop.ZoneChooser;

/**
 * Standalone regression harness for the Living Population Phase 5 travel logic: the zone catalog, supply and goal
 * planning, zone choice, travel legs and a bot's full town trip ({@link ColdLife}). Pure classes only; the hot side is
 * verified by the whole-tree compile. Exit code is 0 when every check passes, 1 otherwise.
 */
public class LivingTravelTest
{
	private static int _checks = 0;
	private static int _failures = 0;

	// Alpha has a grocer, Beta does not. Near Woods is walkable from Alpha, Far Hills needs Alpha's gatekeeper, Beyond is
	// only reachable from Beta (so from Alpha it is a hop through Beta).
	private static final String XML = "<zones>" //
		+ "<town name=\"Alpha\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/><master script=\"ElfHumanFighterChange1\" npcId=\"4\" x=\"0\" y=\"300\" z=\"0\"/><route town=\"Beta\" fee=\"1000\"/></town>" //
		+ "<town name=\"Beta\" x=\"100000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"3\" x=\"100100\" y=\"0\" z=\"0\"/><master script=\"ElfHumanFighterChange2\" npcId=\"5\" x=\"100000\" y=\"300\" z=\"0\"/><route town=\"Alpha\" fee=\"1000\"/></town>" //
		+ "<zone name=\"Newbie Field\" minLevel=\"1\" maxLevel=\"10\" starterRace=\"Human\"><spot x=\"2000\" y=\"0\" z=\"0\"/></zone>" //
		+ "<zone name=\"Near Woods\" minLevel=\"10\" maxLevel=\"20\"><spot x=\"5000\" y=\"0\" z=\"0\"/><monster npcId=\"20120\" count=\"3\"/><monster npcId=\"20121\" count=\"1\"/></zone>" //
		+ "<zone name=\"Far Hills\" minLevel=\"15\" maxLevel=\"25\"><teleport town=\"Alpha\" x=\"50000\" y=\"0\" z=\"0\" fee=\"2000\"/><spot x=\"52000\" y=\"0\" z=\"0\"/></zone>" //
		+ "<zone name=\"Beyond\" minLevel=\"20\" maxLevel=\"30\"><teleport town=\"Beta\" x=\"120000\" y=\"0\" z=\"0\" fee=\"500\"/><spot x=\"121000\" y=\"0\" z=\"0\"/></zone>" //
		+ "<zone name=\"Nowhere\" minLevel=\"1\" maxLevel=\"80\"></zone>" //
		+ "</zones>";

	// The Seven Signs: Dark Crypt is a catacomb (an island in x/y and a band in z, entered from Alpha through the priestess list and its gatekeeper for 700).
	private static final String SIGNS_XML = "<zones>" //
		+ "<town name=\"Alpha\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/></town>" //
		+ "<island name=\"Dark Crypt\" minX=\"49000\" maxX=\"53000\" minY=\"-1000\" maxY=\"1000\" minZ=\"-5500\" maxZ=\"-4500\"/>" //
		+ "<zone name=\"Near Woods\" minLevel=\"10\" maxLevel=\"20\"><spot x=\"5000\" y=\"0\" z=\"0\"/><monster npcId=\"20120\" count=\"3\"/></zone>" //
		+ "<zone name=\"Dark Crypt\" minLevel=\"15\" maxLevel=\"25\" signs=\"catacomb\"><teleport town=\"Alpha\" x=\"50000\" y=\"0\" z=\"-5000\" fee=\"700\"/><spot x=\"52000\" y=\"0\" z=\"-5000\"/></zone>" //
		+ "<zone name=\"Old Tomb\" minLevel=\"15\" maxLevel=\"25\" signs=\"necropolis\"><teleport town=\"Alpha\" x=\"50000\" y=\"500\" z=\"-5000\" fee=\"900\"/><spot x=\"52000\" y=\"500\" z=\"-5000\"/></zone>" //
		+ "<priest town=\"Alpha\" npcId=\"9\" x=\"50\" y=\"50\" z=\"0\"/><dawnPriest town=\"Alpha\" npcId=\"10\" x=\"60\" y=\"50\" z=\"0\"/>" //
		+ "</zones>";


	public static void main(String[] args) throws Exception
	{
		testSaleReservationsAndAmmo();
		testSmoothedHuntRates();
		testClanCastleRules();
		testHallSiegeSave();
		testBotHennas();
		testFishRewards();
		testBotAugmentation();
		testCatalogParse();
		testDungeonsUnderTheSurface();
		testColdCursed();
		testGearSources();
		testSupplies();
		testSuppliesByGrade();
		testBotParties();
		testSupplyReserveAndShop();
		testGoalPlanner();
		testRolesAndPrices();
		testZoneChooser();
		testStarterSpillAndTinyZones();
		testNewbieGroundsEndAndPartySize();
		testTravelLeg();
		testTownTripWithScroll();
		testWalkWithoutScroll();
		testWalkToNearTownEdge();
		testAreaWalks();
		testAfkAndStuck();
		testPlannedMove();
		testErrandPosition();
		testStarterZone();
		testDropYield();
		testTownStock();
		testPopulationWipe();
		testShotDemand();
		testMerchant();
		testRaids();
		testRaidPhases();
		testColdFishing();
		testGrandBossEntry();
		testRaidStats();
		testGearCrafting();
		testGearOrders();
		testPlayerRequests();
		testGearStreak();
		testLootSale();
		testColdRisk();
		testColdDeathAndRest();
		testWaryAfterDeath();
		testLeaveBadZones();
		testGroundAvoidsAndPlannedAreas();
		testPartyDrinksNoPotions();
		testGearPayback();
		testGearFillAfterPayback();
		testGearMilestone();
		testMerchantGearErrand();
		testCrafters();
		testCrystallizer();
		testCrystallizePass();
		testGoalRoute();
		testWantedList();
		testLootSupplies();
		testRecipeGoals();
		testLivingChat();
		testClassPath();
		testClassChange();
		testColdQuest();
		testColdQuestShortcuts();
		testNoblessePath();
		testColdOlympiad();
		testHotOlympiad();
		testColdHeroes();
		testSideQuestPicking();
		testSideQuestReview();
		testPetQuest();
		testStriderRiding();
		testDowntime();
		testGearRulesBasket();
		testSecondHandGear();
		testClassChangeFirst();
		testClassTripSafety();
		testSkillPlanner();
		testTrainerVisit();
		testGearRules();
		testTownCrowd();
		testCrowdRules();
		testGearShopping();
		testGearDrops();
		testRaidGear();
		testBotItems();
		testTownTraders();
		testGearShopSafety();
		testCouponWeapons();
		testDualSmithing();
		testMammonDualOrderedSwords();
		testNotPlayerWeaponSold();
		testHeldGearKept();
		testGearTripBudget();
		testDecisionGuardrails();
		testBotStores();
		testManorPlanner();
		testGearGuardrails();
		testShadowCoupons();
		testBridgeWeapon();
		testDropUnwearable();
		testRateZoneAfterRestart();
		testIslands();
		testGiranOverflow();
		testRouteOverBridge();
		testRouteOntoDeck();
		testTownWalks();
		testTownErrands();
		testFreeTeleports();
		testClans();
		testClanTreasury();
		testClanmateParties();
		testTraitsAndPartners();
		testClanMembership();
		testClanQuests();
		testClanQuestReplay();
		testClanQuestRuns();
		testClanQuestTrips();
		testClanUnits();
		testRaidLastHit();
		testNewbieHelper();

		testSevenSigns();
		testSevenSignsEntrance();
		testSealStones();
		testStrifeContest();
		testFestivalRules();
		testSevenSignsData();
		testMammon();

		System.out.println("LivingTravelTest: " + (_checks - _failures) + "/" + _checks + " checks passed.");
		if (_failures > 0)
		{
			System.exit(1);
		}
	}

	private static void testFreeTeleports() throws Exception
	{
		// FPC-300: gatekeepers teleport bots up to the free teleport level for nothing, as they do players.
		final ZoneCatalog free = catalog().withFreeTeleportLevel(40);
		final ZoneCatalog.Town alpha = free.town("Alpha");
		check("by default every level pays", catalog().fee(2000L, 1) == 2000L);
		check("free up to the free teleport level", (free.fee(2000L, 40) == 0L) && (free.fee(2000L, 41) == 2000L));
		check("a missing route stays missing", free.fee(-1L, 10) == -1L);
		check("a direct gatekeeper trip is free at level 18", ZoneChooser.route(free.zone("Far Hills"), alpha, free, 18).fee() == 0L);
		check("and paid past the free level", ZoneChooser.route(free.zone("Far Hills"), alpha, free, 41).fee() == 2000L);
		check("a hop is free at level 25", ZoneChooser.route(free.zone("Beyond"), alpha, free, 25).fee() == 0L);
		// The level 25 that could not afford any fitting zone's fees (see "cannot pick a zone it cannot afford").
		final ZoneChooser.Choice poor = ZoneChooser.choose(new ZoneChooser.Situation(25, "Elf", free.zone("Near Woods"), alpha, 100L, null, 0, null, true), free, null);
		check("a poor low level bot still moves on by gatekeeper", (poor != null) && "Beyond".equals(poor.zone().name()) && (poor.fee() == 0L));
		// A zone it avoids lowers the level it hunts at, not the level the gatekeeper charges for.
		final ZoneChooser.Choice avoiding = ZoneChooser.choose(new ZoneChooser.Situation(25, "Elf", free.zone("Near Woods"), alpha, 100L, null, 0, null, false), free, null);
		check("the fee follows its real level", avoiding == null);

		// FPC-301: newbie grounds are left as soon as they are outgrown, other zones keep the slack.
		final SupplyPlanner.Params params = supply();
		final GoalPlanner.Plan newbie = GoalPlanner.plan(new GoalPlanner.View(11, 1_000_000L, 10L, 5000L, 2L, 0, true, "Newbie Field", 1, 10, "Near Woods", null, null, null, null, null, null, null, 10), prices(), params);
		check("a level 11 leaves the newbie grounds", newbie.considered().stream().anyMatch(c -> (c.goal() == GoalPlanner.Goal.RELOCATE) && (c.blocker() == null)));
		final GoalPlanner.Plan field = GoalPlanner.plan(new GoalPlanner.View(11, 1_000_000L, 10L, 5000L, 2L, 0, true, "Some Field", 1, 10, "Near Woods", null, null, null, null, null, null, null, 0), prices(), params);
		check("a level 11 keeps hunting an ordinary zone up to four levels past its top", field.considered().stream().noneMatch(c -> c.goal() == GoalPlanner.Goal.RELOCATE));

		// FPC-301: a zone is outgrown more than 5 levels above its average monster.
		final ZoneCatalog mobs = ZoneCatalog.parse("<zones>" //
			+ "<town name=\"Home\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/></town>" //
			+ "<zone name=\"Low Field\" minLevel=\"6\" maxLevel=\"12\" mobLevel=\"8.1\"><spot x=\"3000\" y=\"0\" z=\"0\"/></zone>" //
			+ "<zone name=\"Wide Field\" minLevel=\"10\" maxLevel=\"20\" mobLevel=\"12.0\"><spot x=\"4000\" y=\"0\" z=\"0\"/></zone>" //
			+ "<zone name=\"Next Field\" minLevel=\"12\" maxLevel=\"18\" mobLevel=\"14.5\"><spot x=\"5000\" y=\"0\" z=\"0\"/></zone>" //
			+ "</zones>");
		check("the monster level is read", Math.abs(mobs.zone("Low Field").mobLevel() - 8.1) < 0.001);
		check("hunted up to 5 levels above its monsters", (mobs.zone("Low Field").lastLevel() == 13) && (mobs.zone("Wide Field").lastLevel() == 17));
		check("without a monster level the old margin stays", catalog().zone("Near Woods").lastLevel() == 24);
		check("newbie grounds end at their top", catalog().zone("Newbie Field").lastLevel() == 10);
		check("a wide zone is not picked once outgrown", mobs.zone("Wide Field").fits(18) && !mobs.zone("Wide Field").suits(18));
		final ZoneChooser.Situation stay = new ZoneChooser.Situation(13, "Elf", mobs.zone("Low Field"), mobs.town("Home"), 0L, null, 0);
		check("keeps a zone up to its last level", "Low Field".equals(ZoneChooser.choose(stay, mobs, null).zone().name()));
		final ZoneChooser.Situation outgrown = new ZoneChooser.Situation(14, "Elf", mobs.zone("Low Field"), mobs.town("Home"), 0L, null, 0);
		check("and moves on one level later", !"Low Field".equals(ZoneChooser.choose(outgrown, mobs, null).zone().name()));
		final ZoneChooser.Choice older = ZoneChooser.choose(new ZoneChooser.Situation(18, "Elf", null, mobs.town("Home"), 0L, null, 0), mobs, null);
		check("a level 18 skips the wide zone it has outgrown", (older != null) && "Next Field".equals(older.zone().name()));
		final GoalPlanner.Plan low = GoalPlanner.plan(new GoalPlanner.View(14, 1_000_000L, 10L, 5000L, 2L, 0, true, "Low Field", 6, 12, "Next Field", null, null, null, null, null, null, null, 13), prices(), params);
		check("the planner moves it on at the same level", low.considered().stream().anyMatch(c -> (c.goal() == GoalPlanner.Goal.RELOCATE) && (c.blocker() == null)));
	}

	/** A hunter that moves to another area of its own ground walks there; a different ground, or a town errand, still goes through town. */
	private static void testAreaWalks() throws Exception
	{
		final String town = "<town name=\"Alpha\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/></town>";
		final String one = "<zone name=\"Vale: Area 1\" ground=\"Vale\" minLevel=\"20\" maxLevel=\"24\"><spot x=\"5000\" y=\"0\" z=\"0\"/></zone>";
		final ZoneCatalog sameGround = ZoneCatalog.parse("<zones>" + town + one + "<zone name=\"Vale: Area 2\" ground=\"Vale\" minLevel=\"28\" maxLevel=\"32\"><spot x=\"9000\" y=\"0\" z=\"0\"/></zone></zones>");
		final ZoneCatalog otherGround = ZoneCatalog.parse("<zones>" + town + one + "<zone name=\"Hills\" minLevel=\"28\" maxLevel=\"32\"><teleport town=\"Alpha\" x=\"50000\" y=\"0\" z=\"0\" fee=\"2000\"/><spot x=\"52000\" y=\"0\" z=\"0\"/></zone></zones>");
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0);
		final ColdLife.Context walkContext = new ColdLife.Context(sameGround, supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7));
		final ColdBot walker = bot(30, "Vale: Area 1", 100_000L, 10L, 2L, 5000);
		final List<DecisionLog.Event> events = new ArrayList<>();
		ColdLife.advance(walker, 0L, 0L, walkContext, events);
		check("an outgrown bot walks to the next area of its ground: no town, no fee, the walk on the real distance", ColdLife.TO_ZONE.equals(walker.getActivity()) && "Vale: Area 2".equals(walker.getZone()) && (walker.getTown() == null)
			&& (walker.getAdena() == 100_000L) && (walker.getEscapes() == 2L) && (walker.getTown() == null) && walker.getLeg().from().equals(new Point(5000, 0, 0)) && walker.getLeg().to().equals(new Point(9000, 0, 0)) && (walker.getLeg().durationMs() == TravelLeg.walk(new Point(5000, 0, 0), new Point(9000, 0, 0), 0L, travel.moveSpeed()).durationMs()));
		check("and says so", events.stream().anyMatch(e -> e.text().startsWith("Walks on from Vale: Area 1 to Vale: Area 2") && e.text().contains("no trip to town")));
		ColdLife.advance(walker, walker.getLeg().endAt(), walker.getLeg().endAt(), walkContext, events);
		check("it hunts on arrival", ColdLife.HUNTING.equals(walker.getActivity()) && "Vale: Area 2".equals(walker.getZone()));

		final ColdLife.Context hopContext = new ColdLife.Context(otherGround, supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7));
		final ColdBot hopper = bot(30, "Vale: Area 1", 100_000L, 10L, 2L, 5000);
		ColdLife.advance(hopper, 0L, 0L, hopContext, new ArrayList<>());
		check("another ground still goes through town", ColdLife.ESCAPING.equals(hopper.getActivity()) || ColdLife.WALKING_TO_TOWN.equals(hopper.getActivity()));

		// What keeps a bot off the direct walk: a party, a target beyond a zone walk, across water, on another floor, or an errand in town.
		final ColdBot partied = bot(30, "Vale: Area 1", 100_000L, 10L, 2L, 5000);
		partied.setParty(7L, Long.MAX_VALUE);
		ColdLife.advance(partied, 0L, 0L, walkContext, new ArrayList<>());
		check("a bot in a party does not walk to another area on its own", !ColdLife.TO_ZONE.equals(partied.getActivity()) && "Vale: Area 1".equals(partied.getZone()));
		final String gate = "<teleport town=\"Alpha\" x=\"60000\" y=\"0\" z=\"0\" fee=\"2000\"/>";
		final String[] blocked =
		{
			"<zone name=\"Vale: Area 2\" ground=\"Vale\" minLevel=\"28\" maxLevel=\"32\">" + gate + "<spot x=\"30000\" y=\"0\" z=\"0\"/></zone></zones>", // beyond a zone walk
			"<zone name=\"Vale: Area 2\" ground=\"Vale\" minLevel=\"28\" maxLevel=\"32\">" + gate + "<spot x=\"9000\" y=\"0\" z=\"900\"/></zone></zones>", // another floor
			"<island name=\"Isle\" minX=\"8000\" maxX=\"10000\" minY=\"-1000\" maxY=\"1000\"/><zone name=\"Vale: Area 2\" ground=\"Vale\" minLevel=\"28\" maxLevel=\"32\">" + gate + "<spot x=\"9000\" y=\"0\" z=\"0\"/></zone></zones>" // across water
		};
		for (int i = 0; i < blocked.length; i++)
		{
			final ZoneCatalog blockedCatalog = ZoneCatalog.parse("<zones>" + town + one + blocked[i]);
			final ColdBot stays = bot(30, "Vale: Area 1", 100_000L, 10L, 2L, 5000);
			ColdLife.advance(stays, 0L, 0L, new ColdLife.Context(blockedCatalog, supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7)), new ArrayList<>());
			check("an area it cannot walk to on foot (case " + i + ") is reached through town, not by an area walk", !ColdLife.TO_ZONE.equals(stays.getActivity()) && (stays.getAreaWalkAt() < 0L));
		}

		// A swap back and forth: a bot whose area still fits (it left only for crowding) waits out the cooldown after a walk.
		final ZoneCatalog twins = ZoneCatalog.parse("<zones>" + town + "<zone name=\"Vale: Area 1\" ground=\"Vale\" minLevel=\"28\" maxLevel=\"32\"><spot x=\"5000\" y=\"0\" z=\"0\"/></zone><zone name=\"Vale: Area 2\" ground=\"Vale\" minLevel=\"28\" maxLevel=\"32\"><spot x=\"9000\" y=\"0\" z=\"0\"/></zone></zones>");
		final Map<String, Integer> crowd = new HashMap<>();
		crowd.put("Vale: Area 1", 30);
		final ColdBot crowded = bot(30, "Vale: Area 1", 100_000L, 10L, 2L, 5000);
		ColdLife.advance(crowded, 0L, 0L, new ColdLife.Context(twins, supply(), travel, (level, tier) -> prices(), crowd, new Random(7)), new ArrayList<>());
		check("a bot in a crowded area walks to the other area of its ground", ColdLife.TO_ZONE.equals(crowded.getActivity()) && "Vale: Area 2".equals(crowded.getZone()) && (crowded.getAreaWalkAt() == 0L));
		final Map<String, Integer> back = new HashMap<>();
		back.put("Vale: Area 2", 30);
		final ColdBot swap = bot(30, "Vale: Area 2", 100_000L, 10L, 2L, 9000);
		swap.setAreaWalkAt(0L);
		ColdLife.advance(swap, 60_000L, 60_000L, new ColdLife.Context(twins, supply(), travel, (level, tier) -> prices(), back, new Random(7)), new ArrayList<>());
		check("an over-full area is a hard exit: the cooldown does not hold the bot in it, and it walks on without a trip to town", ColdLife.TO_ZONE.equals(swap.getActivity()) && "Vale: Area 1".equals(swap.getZone()));
		final ColdBot later = bot(30, "Vale: Area 2", 100_000L, 10L, 2L, 9000);
		later.setAreaWalkAt(0L);
		ColdLife.advance(later, ColdLife.AREA_WALK_COOLDOWN_MS + 1L, 60_000L, new ColdLife.Context(twins, supply(), travel, (level, tier) -> prices(), back, new Random(7)), new ArrayList<>());
		check("but may after it", ColdLife.TO_ZONE.equals(later.getActivity()) && "Vale: Area 1".equals(later.getZone()));

		// The hot character stops hunting when its row leaves a hunt for a walk (HotColdHandoff reads this rule before it walks).
		check("a hot bot idles when a hunt becomes a walk to a zone, and not for other changes", ColdLife.walksOnFromHunt(ColdLife.HUNTING, ColdLife.TO_ZONE) && ColdLife.walksOnFromHunt(null, ColdLife.TO_ZONE)
			&& !ColdLife.walksOnFromHunt(ColdLife.IN_TOWN, ColdLife.TO_ZONE) && !ColdLife.walksOnFromHunt(ColdLife.HUNTING, ColdLife.WALKING_TO_TOWN));

		final ColdBot needy = bot(30, "Vale: Area 1", 100_000L, 0L, 2L, 5000);
		ColdLife.advance(needy, 0L, 0L, walkContext, new ArrayList<>());
		check("a bot out of potions goes to town for them, not straight to the next area", (ColdLife.ESCAPING.equals(needy.getActivity()) || ColdLife.WALKING_TO_TOWN.equals(needy.getActivity())) && "Vale: Area 1".equals(needy.getZone()));
	}

	private static ZoneCatalog catalog() throws Exception
	{
		return ZoneCatalog.parse(XML);
	}

	private static SupplyPlanner.Params supply()
	{
		// 10 potions, restock at a quarter (2); 30 minutes of shots at 12 kills x 6 shots; 2 scrolls; reserve max(500, 250/level, 10%).
		return new SupplyPlanner.Params(10, 0.25, 30, 0.2, 2, 500L, 250L, 0.10, 12.0, 6.0, 50_000L, 10, 200L);
	}

	private static SupplyPlanner.Prices prices()
	{
		return new SupplyPlanner.Prices(90L, 7L, 400L, 0L);
	}

	private static void testSmoothedHuntRates() throws Exception
	{
		final ColdBot runner = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		runner.mixPotionRate(180.0, 0.5);
		runner.mixKillRate(6.0, 0.5);
		runner.mixShotsPerKill(3.0, 0.5);
		runner.mixPotionUse(100.0, 0.5);
		check("the first span after a reset or a restart gives the rates as they are", (runner.getPotionRate() == 180.0) && (runner.getKillRate() == 6.0) && (runner.getShotsPerKill() == 3.0) && (runner.getPotionUse() == 100.0));
		runner.mixPotionRate(0.0, 10.0 / 3600.0);
		check("a ten second span of nothing barely moves the potions an hour (180 stays above 179.5)", runner.getPotionRate() > 179.5);
		runner.mixKillRate(0.0, 10.0 / 3600.0);
		check("and the kills a minute (6 stays above 5.98)", runner.getKillRate() > 5.98);
		runner.mixPotionRate(0.0, 5.0);
		check("five hours of nothing takes it nearly all the way down", runner.getPotionRate() < 2.0);
		runner.mixPotionUse(0.0, 1.0);
		check("an hour moves it 63 percent of the way (100 to 36.8)", Math.abs(runner.getPotionUse() - 36.79) < 0.05);
		runner.setPotionRate(0.0);
		runner.setKillRate(0.0);
		runner.setShotsPerKill(0.0);
		runner.mixPotionRate(50.0, 1.0 / 3600.0);
		runner.mixKillRate(2.0, 1.0 / 3600.0);
		runner.mixShotsPerKill(4.0, 1.0 / 3600.0);
		final ColdBot zoned = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		zoned.reseedRatesFor("Near Woods");
		zoned.mixKillRate(4.0, 1.0);
		zoned.mixIncomeRate(4_000.0, 1.0);
		zoned.mixKillRate(2.0, 0.5);
		zoned.mixIncomeRate(2_000.0, 0.5);
		check("income an hour averages with the kills a minute, so adena a kill stays 16.67", Math.abs((zoned.getIncomeRate() / (zoned.getKillRate() * 60.0)) - (1000.0 / 60.0)) < 1e-9);
		zoned.reseedRatesFor("Near Woods");
		check("the same zone keeps its averages", zoned.getKillRate() > 2.0);
		zoned.reseedRatesFor("Far Hills");
		zoned.mixKillRate(7.0, 10.0 / 3600.0);
		zoned.mixPotionUse(5.0, 10.0 / 3600.0);
		check("a new zone starts the averages fresh: a ten second span gives its own value", (zoned.getKillRate() == 7.0) && (zoned.getPotionUse() == 5.0) && (zoned.getIncomeRate() == 0.0));
		check("the plain setters still reset to 0, and the next span then starts fresh", (runner.getPotionRate() == 50.0) && (runner.getKillRate() == 2.0) && (runner.getShotsPerKill() == 4.0));
		ColdBot.setSmoothRates(false);
		try
		{
			final ColdBot plain = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
			plain.mixKillRate(6.0, 1.0);
			plain.mixKillRate(2.0, 10.0 / 3600.0);
			plain.reseedRatesFor("Far Hills");
			check("with SmoothSupplyRates off a span replaces the rate and a new zone reseeds nothing", (plain.getKillRate() == 2.0) && !ColdBot.smoothRates());
		}
		finally
		{
			ColdBot.setSmoothRates(true);
		}
	}

	private static ColdLife.Context context(int afkChance) throws Exception
	{
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, afkChance, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0);
		return new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7));
	}

	private static ColdBot bot(int level, String zone, long adena, long potions, long escapes, int x)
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

	private static void testColdCursed()
	{
		check("no kills, no cursed weapon", ColdCursed.dropChance(1, 0) == 0);
		check("one kill at 1/100000", Math.abs(ColdCursed.dropChance(1, 1) - 0.00001) < 1e-9);
		check("100000 kills at 1/100000 is about 63%", Math.abs(ColdCursed.dropChance(1, 100_000) - 0.632) < 0.001);
		check("nobody around, no fight", ColdCursed.fights(0, 3_600_000L, new java.util.Random(1)) == 0);
		check("a crowded zone caps the fights", ColdCursed.fights(100, 3_600_000L, new java.util.Random(1)) == ColdCursed.MAX_FIGHTS);
		check("never more fights than bots in the zone, however long the span", ColdCursed.fights(1, 3 * 3_600_000L, new java.util.Random(1)) == 1);
		check("the bearer beats its own level most times", ColdCursed.bearerWins(60, 60) == 0.8);
		check("a much higher bot stands a chance", ColdCursed.bearerWins(40, 70) == 0.2);
	}

	private static void testCatalogParse() throws Exception
	{
		final ZoneCatalog catalog = catalog();
		check("parses both towns", catalog.towns().size() == 2);
		check("drops a zone without spots", (catalog.zones().size() == 4) && (catalog.zone("Nowhere") == null));
		check("town routes and grocer", (catalog.town("Alpha").feeTo("Beta") == 1000L) && catalog.town("Alpha").hasGrocer() && !catalog.town("Beta").hasGrocer());
		check("unknown route is negative", catalog.town("Beta").feeTo("Gamma") < 0);
		check("a zone lists its monsters", catalog.zone("Near Woods").monsters().equals(List.of(new ZoneCatalog.Monster(20120, 3), new ZoneCatalog.Monster(20121, 1))) && catalog.zone("Far Hills").monsters().isEmpty());
		check("a starter zone knows its race", catalog.zone("Newbie Field").isStarter() && "Human".equals(catalog.zone("Newbie Field").starterRace()));
		check("zone fits its range", catalog.zone("Near Woods").fits(10) && catalog.zone("Near Woods").fits(20) && !catalog.zone("Near Woods").fits(21));
		check("teleport lookup by town", (catalog.zone("Far Hills").teleportFrom("Alpha") != null) && (catalog.zone("Far Hills").teleportFrom("Beta") == null));
		check("nearest shopping town skips towns without a grocer", "Alpha".equals(catalog.nearestShoppingTown(new Point(99000, 0, 0)).name()));
		check("catalog with a grocer town is usable", catalog.isUsable() && !ZoneCatalog.empty().isUsable());
		check("zoneAt finds the nearest spot", "Near Woods".equals(catalog.zoneAt(new Point(5100, 0, 0), 1000).name()) && (catalog.zoneAt(new Point(30000, 0, 0), 1000) == null));
	}

	// FPC-488: Sunken Hall lies under the sea in the same x/y as the sea floor above it; only Alpha's gatekeeper teleports in.
	// Deep Cellar lies under the land and is walked into from the surface.
	private static final String UNDER_XML = "<zones>" //
		+ "<town name=\"Alpha\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/><route town=\"Beta\" fee=\"1000\"/></town>" //
		+ "<town name=\"Beta\" x=\"20000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"3\" x=\"20100\" y=\"0\" z=\"0\"/><grocer npcId=\"4\" x=\"20000\" y=\"100\" z=\"0\"/><route town=\"Alpha\" fee=\"1000\"/></town>" //
		+ "<island name=\"Sunken Hall\" minX=\"40000\" maxX=\"54000\" minY=\"-5000\" maxY=\"5000\"/>" //
		+ "<underground name=\"Sunken Hall\" minX=\"41000\" maxX=\"50000\" minY=\"-4000\" maxY=\"4000\" minZ=\"-6900\" maxZ=\"-5800\"/>" //
		+ "<underground name=\"Deep Cellar\" minX=\"9000\" maxX=\"12000\" minY=\"-1000\" maxY=\"1000\" minZ=\"-4600\" maxZ=\"-3600\"/>" //
		+ "<zone name=\"Sunken Hall\" minLevel=\"15\" maxLevel=\"20\"><teleport town=\"Alpha\" x=\"48500\" y=\"0\" z=\"-6160\" fee=\"830\"/><spot x=\"47000\" y=\"0\" z=\"-6650\"/></zone>" //
		+ "<zone name=\"Deep Cellar\" minLevel=\"10\" maxLevel=\"14\"><teleport town=\"Beta\" x=\"13000\" y=\"0\" z=\"-3700\" fee=\"820\"/><spot x=\"10000\" y=\"0\" z=\"-4100\"/></zone>" //
		+ "<zone name=\"Near Woods\" minLevel=\"10\" maxLevel=\"20\"><spot x=\"5000\" y=\"0\" z=\"0\"/></zone>" //
		+ "</zones>";

	private static void testDungeonsUnderTheSurface() throws Exception
	{
		final ZoneCatalog catalog = ZoneCatalog.parse(UNDER_XML).withFreeTeleportLevel(20);
		check("parses the dungeons under the surface", catalog.undergrounds().size() == 2);
		final ZoneCatalog.Underground hall = catalog.undergroundAt(47000, 0);
		check("finds the dungeon by x and y alone, on the sea floor over it too", (hall != null) && "Sunken Hall".equals(hall.name()) && (catalog.undergroundAt(47000, 0) == catalog.undergroundAt(47000, 100)));
		check("the band holds the floors and not the sea floor above", hall.holds(new Point(47000, 0, -6650)) && !hall.holds(new Point(47000, 0, -4672)));
		check("nothing covers the land elsewhere", catalog.undergroundAt(5000, 0) == null);
		check("a zone with a spot in the dungeon hunts in it", (catalog.undergroundOf(catalog.zone("Sunken Hall")) == hall) && "Deep Cellar".equals(catalog.undergroundOf(catalog.zone("Deep Cellar")).name()));
		check("a surface zone hunts in none", catalog.undergroundOf(catalog.zone("Near Woods")) == null);
		check("a point on the townless island is only reached by its teleport", "Sunken Hall".equals(catalog.teleportOnlyZoneAt(new Point(47000, 0, -6650)).name()));
		check("the mainland and a walked-in dungeon need no such teleport", (catalog.teleportOnlyZoneAt(new Point(5000, 0, 0)) == null) && (catalog.teleportOnlyZoneAt(new Point(10000, 0, -4100)) == null));
		check("an island with a town of its own is walked on", ZoneCatalog.parse(UNDER_XML.replace("<island name=\"Sunken Hall\" minX=\"40000\"", "<island name=\"Sunken Hall\" minX=\"-1000\"")).teleportOnlyZoneAt(new Point(47000, 0, -6650)) == null);
	}

	private static void testBotParties()
	{
		final BotParties.Params params = BotParties.Params.defaults();
		// Experience as the server shares it: the bonus for the member count, split by level squared.
		check("a bot alone keeps all its experience", BotParties.expShare(30, new int[] { 30 }) == 1.0);
		check("two of one level get 1.10 over two each", Math.abs(BotParties.expShare(30, new int[] { 30, 30 }) - 0.55) < 1e-9);
		final int[] mixed = { 40, 36, 38 };
		final double total = BotParties.expShare(40, mixed) + BotParties.expShare(36, mixed) + BotParties.expShare(38, mixed);
		check("the shares of three add up to the 1.20 bonus", Math.abs(total - 1.20) < 1e-9);
		check("the higher level gets the bigger share", BotParties.expShare(40, mixed) > BotParties.expShare(36, mixed));
		check("kills are the members' damage added up", Math.abs(BotParties.killsPerMinute(new double[] { 2.0, 1.5, 0.5 }) - 4.0) < 1e-9);
		check("deaths spread over the members", Math.abs(BotParties.deathsPerHour(0.6, 3, false, params) - 0.2) < 1e-9);
		check("and a healer covers its share", Math.abs(BotParties.deathsPerHour(0.6, 3, true, params) - 0.05) < 1e-9);
		check("a party's own members are not its rivals for the zone", BotParties.rivals(5, 3) == 2);
		check("a bot alone counts only itself out", BotParties.rivals(5, 0) == 4);
		check("rivals never go below zero", BotParties.rivals(2, 3) == 0);

		// Forming: same zone, within 5 levels, 2 to 4 members, a free bot that wants a group.
		final long[] next = { 100L };
		final List<BotParties.Member> bots = new ArrayList<>(List.of(
			new BotParties.Member(1, 30, "Woods", 0, false, true, true),
			new BotParties.Member(2, 33, "Woods", 0, false, true, true),
			new BotParties.Member(3, 34, "Woods", 0, false, true, true),
			new BotParties.Member(4, 40, "Woods", 0, false, true, true),
			new BotParties.Member(5, 31, "Hills", 0, false, true, true),
			new BotParties.Member(6, 32, "Woods", 0, false, false, true),
			new BotParties.Member(7, 32, "Woods", 0, false, true, false)));
		final List<BotParties.Join> joins = BotParties.form(bots, () -> next[0]++, params);
		check("three bots within 5 levels in one zone form one party", joins.size() == 3 && joins.stream().allMatch(j -> j.party() == 100L) && joins.stream().map(BotParties.Join::id).toList().equals(List.of(1L, 2L, 3L)));
		check("a bot too far in level, alone in its zone, not wanting or not free stays alone", joins.stream().noneMatch(j -> (j.id() == 4L) || (j.id() == 5L) || (j.id() == 6L) || (j.id() == 7L)));
		final List<BotParties.Member> later = List.of(
			new BotParties.Member(1, 30, "Woods", 100, false, false, true),
			new BotParties.Member(2, 33, "Woods", 100, false, false, true),
			new BotParties.Member(8, 35, "Woods", 0, true, true, true),
			new BotParties.Member(9, 34, "Woods", 0, false, true, true));
		final List<BotParties.Join> fill = BotParties.form(later, () -> next[0]++, params);
		check("a seeker joins a party with room before a new one forms", fill.size() == 2 && fill.stream().allMatch(j -> j.party() == 100L));
		// A party with live members (not free, so never seekers) takes cold seekers of its zone and level; the pulls are capped.
		final List<BotParties.Member> liveLed = List.of(
			new BotParties.Member(40, 30, "Woods", 200, false, true, false),
			new BotParties.Member(41, 32, "Woods", 200, true, true, false),
			new BotParties.Member(42, 31, "Woods", 0, false, true, true),
			new BotParties.Member(43, 33, "Woods", 0, false, true, true),
			new BotParties.Member(44, 60, "Woods", 0, false, true, true),
			new BotParties.Member(45, 31, "Hills", 0, false, true, true));
		final List<BotParties.Join> pick = BotParties.form(liveLed, () -> next[0]++, params);
		check("cold bots of the zone and level fill the live party's seats", pick.stream().map(BotParties.Join::id).toList().equals(List.of(42L, 43L)) && pick.stream().allMatch(j -> j.party() == 200L));
		check("the live party's pulls are capped per pass", BotParties.capHotJoins(pick, Set.of(200L), 1).size() == 1);
		check("one free live slot and two joiners: only one is pulled", BotParties.capHotJoins(pick, Set.of(200L), Math.min(BotParties.HOT_PULLS_PER_PASS, 1)).size() == 1);
		check("a bot that cannot go hot takes no seat in a live party", BotParties.form(liveLed, () -> next[0]++, params, Set.of(200L), id -> id != 42L).stream().map(BotParties.Join::id).toList().equals(List.of(43L)));
		check("joins into cold parties are not capped", BotParties.capHotJoins(pick, Set.of(), 0).size() == 2);
		final List<BotParties.Member> full = new ArrayList<>();
		for (int i = 0; i < 6; i++)
		{
			full.add(new BotParties.Member(20 + i, 50, "Cave", 0, false, true, true));
		}
		final List<BotParties.Join> big = BotParties.form(full, () -> next[0]++, params);
		check("six seekers make a party of four and one of two", (big.stream().filter(j -> j.party() == big.get(0).party()).count() == 4L) && (big.stream().filter(j -> j.party() != big.get(0).party()).count() == 2L));
		check("parties off: nobody groups", BotParties.form(full, () -> next[0]++, new BotParties.Params(false, 5, 4, 1L, 2L, 2, 0.75)).isEmpty());
		// FPC-441: healers and buffers do not attack in a party fight, so a party of them alone is not formed or joined.
		final List<BotParties.Join> healers = BotParties.form(List.of(
			new BotParties.Member(30, 25, "Mines", 0, true, true, true),
			new BotParties.Member(31, 26, "Mines", 0, true, true, true),
			new BotParties.Member(32, 22, "Mines", 0, false, true, true, 0L, false)), () -> next[0]++, params); // a buffer
		check("FPC-441: two healers and a buffer form no party", healers.isEmpty());
		final List<BotParties.Join> withDealer = BotParties.form(List.of(
			new BotParties.Member(33, 25, "Mines", 0, true, true, true),
			new BotParties.Member(34, 26, "Mines", 0, true, true, true),
			new BotParties.Member(35, 27, "Mines", 0, false, true, true)), () -> next[0]++, params);
		check("with one member that attacks the three group", (withDealer.size() == 3) && withDealer.stream().map(BotParties.Join::party).distinct().count() == 1L);
		final List<BotParties.Join> intoHealers = BotParties.form(List.of(
			new BotParties.Member(36, 25, "Mines", 900, true, false, true),
			new BotParties.Member(37, 26, "Mines", 900, true, false, true),
			new BotParties.Member(38, 25, "Mines", 0, true, true, true),
			new BotParties.Member(39, 26, "Mines", 0, false, true, true)), () -> next[0]++, params);
		check("a healer does not join a party where nobody attacks, one that attacks does", intoHealers.stream().anyMatch(j -> (j.id() == 39L) && (j.party() == 900L)) && intoHealers.stream().noneMatch(j -> (j.id() == 38L) && (j.party() == 900L)));
		check("the Warcryer line swings, other supports do not", BotParties.swings(52, true) && BotParties.swings(116, true) && !BotParties.swings(30, true) && BotParties.swings(30, false));

		// Leaving: an urgent errand, deaths, level drift, or its rolled time.
		check("an urgent errand makes it leave", "Potions low (0 of 10)".equals(BotParties.leaveReason(0L, 10L, 0, new int[] { 30, 31 }, "Potions low (0 of 10)", params)));
		check("two deaths make it leave", BotParties.leaveReason(0L, 10L, 2, new int[] { 30, 31 }, null, params) != null);
		check("levels 6 apart make it leave", BotParties.leaveReason(0L, 10L, 0, new int[] { 30, 36 }, null, params) != null);
		check("its rolled time makes it leave", BotParties.leaveReason(10L, 10L, 0, new int[] { 30, 31 }, null, params) != null);
		check("otherwise it stays", BotParties.leaveReason(5L, 10L, 1, new int[] { 30, 35 }, null, params) == null);
		final Random dice = new Random(3);
		boolean inRange = true;
		for (int i = 0; i < 50; i++)
		{
			final long stay = BotParties.rollStay(params, dice);
			inRange &= (stay >= params.minStayMs()) && (stay <= params.maxStayMs());
		}
		check("a stay is rolled between one and three hours", inRange);

		// Saved with the row, deaths counted from when it joined.
		final ColdBot member = new ColdBot();
		member.setDeaths(3);
		member.setParty(42L, 9_000L);
		check("a member saves its party, leave time and deaths at join", "42:9000:3".equals(member.encodeParty()));
		final ColdBot reloaded = new ColdBot();
		reloaded.decodeParty(member.encodeParty());
		check("and reads them back", (reloaded.getParty() == 42L) && (reloaded.getPartyLeaveAt() == 9_000L) && (reloaded.getPartyDeathsAtJoin() == 3));
		member.setParty(0L, 9_000L);
		check("leaving clears it", (member.encodeParty() == null) && (member.getPartyLeaveAt() == 0L));
		reloaded.decodeParty("junk");
		check("an unreadable party is none", reloaded.getParty() == 0L);

		// In a party routine errands wait; running out of potions still wins.
		final SupplyPlanner.Params supply = supply();
		final GoalPlanner.Plan gear = GoalPlanner.plan(new GoalPlanner.View(30, 1_000_000L, 10L, 5000L, 2L, 3, true, "Near Woods", 25, 35, null, null, null, "3 new skills at the trainer", null, "Can afford a better weapon", null, "gear-weapon", 0, null, null, null, null), prices(), supply);
		check("alone it goes to town for a gear upgrade", gear.chosen().goal() == GoalPlanner.Goal.TOWN);
		final GoalPlanner.Plan gearInParty = GoalPlanner.inParty(gear);
		check("in a party it keeps hunting and says why", (gearInParty.chosen().goal() == GoalPlanner.Goal.HUNT) && GoalPlanner.describe(gearInParty).contains("it hunts with its party until a break"));
		final GoalPlanner.Plan potions = GoalPlanner.inParty(GoalPlanner.plan(new GoalPlanner.View(30, 1_000_000L, 0L, 5000L, 2L, 3, true, "Near Woods", 25, 35, null), prices(), supply));
		check("out of potions it still goes, leaving the party", (potions.chosen().goal() == GoalPlanner.Goal.TOWN) && "potions".equals(potions.chosen().key()));
		final GoalPlanner.Plan arrowsOut = GoalPlanner.inParty(GoalPlanner.plan(new GoalPlanner.View(45, 1_000_000L, 10L, 5000L, 2L, 4, true, "Near Woods", 40, 50, null, null, null, null, null, null, null, null, 0, null, null, null, null, "Arrows low (0 of 2,000)", null, true), prices(), supply));
		check("and so it does out of arrows", "arrows".equals(arrowsOut.chosen().key()));
	}

	private static void testSuppliesByGrade() throws Exception
	{
		// Potions are held per kind: reaching level 20 changes the unit they are counted in, not what the bot carries.
		final ColdBot young = new ColdBot();
		young.setLevel(15);
		young.setPotions(30L);
		check("a level 15 bot buys Lesser Healing Potions", (young.getPotionCount(1060) == 30L) && (young.getPotions() == 30L));
		young.setLevel(25);
		check("at level 25 its 30 Lesser potions count as 10 units", (young.getPotionCount(1060) == 30L) && (young.getPotions() == 10L));
		young.setPotions(20L);
		check("topping up adds Healing Potions, nothing converts", (young.getPotionCount(1060) == 30L) && (young.getPotionCount(1061) == 10L) && (young.getPotions() == 20L));
		young.drinkPotions(5L);
		check("it drinks its Lesser potions first", (young.getPotionCount(1060) == 15L) && (young.getPotionCount(1061) == 10L));
		check("the kinds encode for the row", "1060:15,1061:10".equals(young.encodePotions()));
		final ColdBot loaded = new ColdBot();
		loaded.setLevel(25);
		loaded.decodePotions(young.encodePotions(), 999L);
		check("and decode back the same", "1060:15,1061:10".equals(loaded.encodePotions()) && (loaded.getPotions() == young.getPotions()));
		final ColdBot legacy = new ColdBot();
		legacy.setLevel(25);
		legacy.decodePotions(null, 7L);
		check("a row from before kinds were kept reads as the kind its level bought", (legacy.getPotionCount(1061) == 7L) && (legacy.getPotions() == 7L));
		legacy.decodePotions("", 7L);
		check("an empty kinds column means none", legacy.getPotions() == 0L);

		// Arrows are a real stock: one item, encoded for the row, fired one an attack.
		final ColdBot archer = new ColdBot();
		archer.setArrows(1341, 500L);
		check("arrows encode for the row", "1341:500".equals(archer.encodeArrows()));
		final ColdBot reread = new ColdBot();
		reread.decodeArrows(archer.encodeArrows());
		check("and decode back the same", (reread.getArrowItem() == 1341) && (reread.getArrows() == 500L));
		reread.setArrows(1341, 0L);
		check("no arrows encode as none", (reread.encodeArrows() == null) && (reread.getArrowItem() == 0));
		ColdLife.useArrows(archer, 100.0, 3.0);
		check("100 kills of 3 attacks fire 300 arrows", archer.getArrows() == 200L);
		ColdLife.useArrows(archer, 1000.0, 3.0);
		check("it never fires more than it has", (archer.getArrows() == 0L) && (archer.encodeArrows() == null));
		check("arrows by grade are the Interlude arrows", (LivingSupplies.arrowIdForGrade(0) == 17) && (LivingSupplies.arrowIdForGrade(1) == 1341) && (LivingSupplies.arrowIdForGrade(5) == 1345) && (LivingSupplies.arrowGrade(1343) == 3) && (LivingSupplies.arrowGrade(1835) == -1));

		// Out of arrows is as urgent as out of potions; a quarter of a batch left sends it ahead of soulshots.
		final SupplyPlanner.Params params = supply();
		final GoalPlanner.Plan out = GoalPlanner.plan(new GoalPlanner.View(45, 1_000_000L, 10L, 5000L, 2L, 4, true, "Near Woods", 40, 50, null, null, null, null, null, null, null, null, 0, null, null, null, null, "Arrows low (0 of 2,000)", null, true), prices(), params);
		check("an archer out of arrows goes to town for them", (out.chosen().goal() == GoalPlanner.Goal.TOWN) && "arrows".equals(out.chosen().key()) && (out.chosen().priority() == 80));
		final GoalPlanner.Plan broke = GoalPlanner.plan(new GoalPlanner.View(45, 1_000_000L, 10L, 5000L, 2L, 4, true, "Near Woods", 40, 50, null, null, null, null, null, null, null, null, 0, null, null, null, null, "Arrows low (0 of 2,000)", "it could only buy 3", true), prices(), params);
		check("one that cannot afford them keeps hunting", broke.chosen().goal() == GoalPlanner.Goal.HUNT);

		// In town an archer buys a batch at the grocer's price for its bow's grade, and sells arrows of an old grade.
		final ColdLife.Context base = context(0);
		final Map<Integer, Long> listed = Map.of(17, 1L, 1341, 2L, 1342, 4L, 1343, 6L, 1344, 10L, 1345, 20L);
		final ColdLife.PriceBook book = new ColdLife.PriceBook()
		{
			@Override
			public SupplyPlanner.Prices prices(int level, int gearTier)
			{
				return LivingTravelTest.prices();
			}

			@Override
			public long listPrice(int itemId)
			{
				return listed.getOrDefault(itemId, 0L);
			}

			@Override
			public long vendorPrice(int itemId)
			{
				return listed.getOrDefault(itemId, 0L) / 2L;
			}
		};
		final ColdLife.Context context = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), book, new HashMap<>(), new Random(7));
		final int arrow = LivingSupplies.arrowIdForGrade(ZoneCombat.gradeOfTier(4, context.supply().gearTierLevelStep()));
		final ColdBot hawkeye = bot(45, "Near Woods", 1_000_000L, 10L, 2L, 0);
		hawkeye.setClassId(9);
		hawkeye.setTown("Alpha");
		hawkeye.setActivity(ColdLife.IN_TOWN);
		hawkeye.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> log = new ArrayList<>();
		runUntil(hawkeye, 1L, context, log, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("an archer with no arrows buys a batch of its grade", (hawkeye.getArrowItem() == arrow) && (hawkeye.getArrows() == LivingSupplies.arrowBatch()));
		check("at the grocer's price", log.stream().anyMatch(e -> e.text().startsWith("Bought 2,000 arrows (item " + arrow + ") in Alpha for " + DecisionLog.num(2000L * listed.get(arrow)) + " adena")));
		final ColdBot outgrown = bot(45, "Near Woods", 1_000_000L, 10L, 2L, 0);
		outgrown.setClassId(9);
		outgrown.setArrows(17, 300L);
		outgrown.setTown("Alpha");
		outgrown.setActivity(ColdLife.IN_TOWN);
		outgrown.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> outLog = new ArrayList<>();
		runUntil(outgrown, 1L, context, outLog, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("arrows its bow cannot fire go to the vendor", outLog.stream().anyMatch(e -> e.text().startsWith("Sold its 300 old arrows (item 17) to the vendor in Alpha")));
		check("and it buys arrows its bow fires", (outgrown.getArrowItem() == arrow) && (outgrown.getArrows() == LivingSupplies.arrowBatch()));
		final ColdBot stocked = bot(45, "Near Woods", 1_000_000L, 10L, 2L, 0);
		stocked.setClassId(9);
		stocked.setArrows(arrow, 1500L);
		stocked.setTown("Alpha");
		stocked.setActivity(ColdLife.IN_TOWN);
		stocked.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		runUntil(stocked, 1L, context, new ArrayList<>(), b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("with over half a batch it buys none", stocked.getArrows() == 1500L);
		final ColdBot fighter = bot(45, "Near Woods", 1_000_000L, 10L, 2L, 0);
		fighter.setClassId(1);
		fighter.setTown("Alpha");
		fighter.setActivity(ColdLife.IN_TOWN);
		fighter.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		runUntil(fighter, 1L, context, new ArrayList<>(), b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("a bot without a bow buys no arrows", (fighter.getArrows() == 0L) && (fighter.getArrowItem() == 0));

		// No buy and resell loop: a trader pays 1.2 times the vendor price, half the reference, so 0.6 of what arrows cost.
		for (int grade = 1; grade <= 5; grade++)
		{
			final int id = LivingSupplies.arrowIdForGrade(grade);
			check("grade " + grade + " arrows sell to a trader for less than they cost", ((book.vendorPrice(id) * 120L) / 100L) < book.listPrice(id));
		}
	}

	private static void testSupplies()
	{
		check("lesser potions below level 20", LivingSupplies.potionIdFor(19) == 1060);
		check("healing potions from level 20", LivingSupplies.potionIdFor(20) == 1061);
		check("no-grade shots for starter gear", LivingSupplies.soulshotIdFor(0) == 1835);
		check("D-grade shots from gear level 20", LivingSupplies.soulshotIdFor(20) == 1463);
		check("S-grade shots from gear level 76", LivingSupplies.soulshotIdFor(76) == 1467);
		check("the scroll is 736", LivingSupplies.SCROLL_OF_ESCAPE == 736);
	}

	private static void testSupplyReserveAndShop()
	{
		final SupplyPlanner.Params params = supply();
		check("reserve floor", SupplyPlanner.reserve(1, 100L, params) == 500L);
		check("reserve per level", SupplyPlanner.reserve(10, 1000L, params) == 2500L);
		check("reserve fraction", SupplyPlanner.reserve(10, 100_000L, params) == 10_000L);
		check("no soulshots before the newbie reward", SupplyPlanner.soulshotTarget(false, params) == 0L);
		check("soulshot stock is minutes of hunting", SupplyPlanner.soulshotTarget(true, params) == 2160L);
		final SupplyPlanner.Params noGrade = params.noGrade(false, 5);
		check("before D grade no soulshots are bought, potions only for emergencies", (SupplyPlanner.soulshotTarget(true, noGrade) == 0L) && (noGrade.potionStock() == 5) && (params.noGrade(false, 50).potionStock() == params.potionStock()) && (SupplyPlanner.soulshotTarget(true, params.noGrade(true, 5)) == 2160L));
		final SupplyPlanner.Purchase ngShop = SupplyPlanner.shop(15, 100_000L, 2L, 0L, 0L, 1, true, prices(), noGrade);
		check("a no-grade shopping trip buys 5 potions and no soulshots", (ngShop.soulshots() == 0L) && (ngShop.potions() == 5L));

		// Tight budget: 2500 reserve out of 3500 leaves 1000: two scrolls (800) first, then potions up to the floor (4 of 10, 360) even
		// though only 200 is left above the reserve, and no more past the floor.
		final SupplyPlanner.Purchase tight = SupplyPlanner.shop(10, 3500L, 0L, 0L, 5000L, 1, true, prices(), params);
		check("scrolls are bought first", tight.escapes() == 2L);
		check("then potions up to the floor, from the reserve if need be", tight.potions() == 4L);
		check("the reserve pays only for the floor", (3500L - tight.cost()) == (2500L - 160L));
		check("the potion floor is a third of the stock", SupplyPlanner.potionFloor(params) == 4L);
		final SupplyPlanner.Purchase roomy = SupplyPlanner.shop(10, 4500L, 2L, 0L, 5000L, 1, true, prices(), params);
		check("above the floor potions come only from above the reserve", (roomy.potions() == 10L) && ((4500L - roomy.cost()) >= 2500L));

		// One Scroll of Escape is always bought, from the reserve if it has to be: 450 adena at level 10 is far under the 2500 reserve.
		final SupplyPlanner.Purchase poorScroll = SupplyPlanner.shop(10, 450L, 0L, 0L, 0L, 1, true, prices(), params);
		check("a bot under its reserve still buys its first scroll", (poorScroll.escapes() == 1L) && (poorScroll.potions() == 0L) && (poorScroll.soulshots() == 0L) && (poorScroll.cost() == 400L));
		check("but only the first one from the reserve", SupplyPlanner.shop(10, 900L, 1L, 0L, 0L, 1, true, prices(), params).escapes() == 0L);
		check("and not what it cannot pay for", SupplyPlanner.shop(10, 300L, 0L, 0L, 0L, 1, true, prices(), params).escapes() == 0L);

		final SupplyPlanner.Purchase rich = SupplyPlanner.shop(20, 500_000L, 2L, 10L, 0L, 1, true, prices(), params);
		check("an unlocked tier is bought when affordable", rich.upgraded());
		check("soulshots are topped up to the stock", rich.soulshots() == 2160L);
		check("nothing needed buys nothing", !SupplyPlanner.shop(10, 500_000L, 2L, 10L, 5000L, 1, true, prices(), params).any());

		// Soulshots come in a batch of at least 200 or not at all (7 adena each, 2500 reserve at level 10).
		check("a nearly full bot does not top up a handful of soulshots", SupplyPlanner.shop(10, 500_000L, 2L, 10L, 2000L, 1, true, prices(), params).soulshots() == 0L);
		check("a bot that can afford only 50 soulshots buys none", !SupplyPlanner.shop(10, 2850L, 2L, 10L, 0L, 1, true, prices(), params).any());
		check("a bot that can afford 200 soulshots buys them", SupplyPlanner.shop(10, 3900L, 2L, 10L, 0L, 1, true, prices(), params).soulshots() == 200L);
		final SupplyPlanner.Params anyAmount = new SupplyPlanner.Params(10, 0.25, 30, 0.2, 2, 500L, 250L, 0.10, 12.0, 6.0, 50_000L, 10, 0L);
		check("no minimum buys any amount", SupplyPlanner.shop(10, 2850L, 2L, 10L, 0L, 1, true, prices(), anyAmount).soulshots() == 50L);
	}

	private static void testGoalPlanner()
	{
		final SupplyPlanner.Params params = supply();
		final GoalPlanner.Plan broke = GoalPlanner.plan(new GoalPlanner.View(10, 200L, 0L, 5000L, 2L, 1, true, "Near Woods", 10, 20, null), prices(), params);
		check("out of potions but broke keeps hunting", broke.chosen().goal() == GoalPlanner.Goal.HUNT);
		check("and says why it put the trip off", GoalPlanner.describe(broke).contains("Put off: Potions low"));
		final GoalPlanner.Plan underReserve = GoalPlanner.plan(new GoalPlanner.View(10, 600L, 0L, 5000L, 2L, 1, true, "Near Woods", 10, 20, null), prices(), params);
		check("out of potions under its reserve still goes for its floor", (underReserve.chosen().goal() == GoalPlanner.Goal.TOWN) && "potions".equals(underReserve.chosen().key()));

		final GoalPlanner.Plan low = GoalPlanner.plan(new GoalPlanner.View(10, 20_000L, 1L, 5000L, 2L, 1, true, "Near Woods", 10, 20, null), prices(), params);
		check("low potions with money goes to town", (low.chosen().goal() == GoalPlanner.Goal.TOWN) && "potions".equals(low.chosen().key()));

		final GoalPlanner.Plan weak = GoalPlanner.plan(new GoalPlanner.View(12, 20_000L, 0L, 5000L, 2L, 1, true, "Far Hills", 15, 25, "Near Woods"), prices(), params);
		check("too weak for the zone outranks potions", (weak.chosen().goal() == GoalPlanner.Goal.RELOCATE) && (weak.chosen().priority() == 85));

		final GoalPlanner.Plan outleveled = GoalPlanner.plan(new GoalPlanner.View(25, 1_000_000L, 10L, 5000L, 2L, 2, true, "Near Woods", 10, 20, "Far Hills"), prices(), params);
		check("outleveled with a better zone moves on", outleveled.chosen().goal() == GoalPlanner.Goal.RELOCATE);

		final GoalPlanner.Plan slack = GoalPlanner.plan(new GoalPlanner.View(24, 1_000_000L, 10L, 5000L, 2L, 2, true, "Near Woods", 10, 20, "Far Hills"), prices(), params);
		check("up to four levels past the top still fits", slack.chosen().goal() == GoalPlanner.Goal.HUNT);

		// Soulshots low (100 of 2,160): 5,600 adena at level 20 keeps 5,000, so only 85 shots: not worth a trip.
		final GoalPlanner.Plan fewShots = GoalPlanner.plan(new GoalPlanner.View(20, 5_600L, 10L, 100L, 2L, 2, true, "Near Woods", 10, 20, null), prices(), params);
		check("no trip for a handful of soulshots", (fewShots.chosen().goal() == GoalPlanner.Goal.HUNT) && GoalPlanner.describe(fewShots).contains("it cannot afford the smallest batch of 200"));
		final GoalPlanner.Plan manyShots = GoalPlanner.plan(new GoalPlanner.View(20, 20_000L, 10L, 100L, 2L, 2, true, "Near Woods", 10, 20, null), prices(), params);
		check("a trip for a proper batch of soulshots", (manyShots.chosen().goal() == GoalPlanner.Goal.TOWN) && "soulshots".equals(manyShots.chosen().key()));

		// Two potions left of ten (floor 4) and money for only one more: put off.
		final GoalPlanner.Plan fewPotions = GoalPlanner.plan(new GoalPlanner.View(10, 100L, 2L, 5000L, 2L, 1, true, "Near Woods", 10, 20, null), prices(), params);
		check("no trip for a single potion", fewPotions.chosen().goal() == GoalPlanner.Goal.HUNT);

		final GoalPlanner.Plan fine = GoalPlanner.plan(new GoalPlanner.View(15, 1_000L, 10L, 5000L, 2L, 1, true, "Near Woods", 10, 20, null), prices(), params);
		check("a stocked bot in a fitting zone hunts", (fine.chosen().goal() == GoalPlanner.Goal.HUNT) && GoalPlanner.describe(fine).equals("Keeps hunting"));
	}

	private static void testRolesAndPrices()
	{
		check("tanks carry half again as many potions", LivingSupplies.potionStockFor(4, 8) == 12);
		check("melee carries the base stock", LivingSupplies.potionStockFor(0, 8) == 8);
		check("mages carry half", LivingSupplies.potionStockFor(10, 8) == 4);
		check("archers carry half", LivingSupplies.potionStockFor(9, 8) == 4);
		check("restock at a quarter of the stock", (supply().withPotionStock(12).potionRestockAt() == 3) && (supply().withPotionStock(4).potionRestockAt() == 1));
		check("no stock, no restock", supply().withPotionStock(0).potionRestockAt() == 0);
		check("grade by level", (LivingSupplies.gradeFor(19) == 0) && (LivingSupplies.gradeFor(20) == 1) && (LivingSupplies.gradeFor(40) == 2) && (LivingSupplies.gradeFor(76) == 5));
		check("a tier costs its real kit price", SupplyPlanner.nextTierPrice(1, new SupplyPlanner.Prices(90L, 7L, 400L, 1_392_060L), supply()) == 1_392_060L);
		check("without item prices the configured cost is the fallback", SupplyPlanner.nextTierPrice(1, prices(), supply()) == 100_000L);
	}

	/** FPC-485 to 487: newbie grounds end where their monsters stop paying, party size follows level, crowded newbie grounds spill instead of grouping. */
	private static void testNewbieGroundsEndAndPartySize() throws Exception
	{
		final ZoneCatalog grounds = ZoneCatalog.parse("<zones>" //
			+ "<town name=\"Alpha\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/></town>" //
			+ "<zone name=\"Home Field\" minLevel=\"1\" maxLevel=\"10\" mobLevel=\"4.3\" starterRace=\"Dwarf\"><spot x=\"2000\" y=\"0\" z=\"0\"/><monster npcId=\"20120\" count=\"40\"/></zone>" //
			+ "<zone name=\"Old Field\" minLevel=\"1\" maxLevel=\"10\" starterRace=\"Human\"><spot x=\"2500\" y=\"0\" z=\"0\"/><monster npcId=\"20120\" count=\"40\"/></zone>" //
			+ "<zone name=\"Brigand Den\" minLevel=\"9\" maxLevel=\"11\" mobLevel=\"10.4\"><spot x=\"4000\" y=\"0\" z=\"0\"/><monster npcId=\"20121\" count=\"10\"/></zone>" //
			+ "</zones>");
		final ZoneCatalog.Town alpha = grounds.town("Alpha");
		final ZoneCatalog.Zone home = grounds.zone("Home Field");
		check("FPC-485: newbie grounds end 5 levels above their monsters", home.lastLevel() == 9);
		check("and never past the top of their range", grounds.zone("Old Field").lastLevel() == 10);
		final ZoneChooser.Choice nine = ZoneChooser.choose(new ZoneChooser.Situation(9, "Dwarf", null, alpha, 100_000L, Map.of(), 40), grounds, null);
		check("a level 9 Dwarf still hunts its newbie grounds", (nine != null) && "Home Field".equals(nine.zone().name()));
		final ZoneChooser.Choice ten = ZoneChooser.choose(new ZoneChooser.Situation(10, "Dwarf", home, alpha, 100_000L, Map.of(), 40), grounds, null);
		check("a level 10 Dwarf leaves them for a field that fits", (ten != null) && "Brigand Den".equals(ten.zone().name()));
		final GoalPlanner.Plan outgrown = GoalPlanner.plan(new GoalPlanner.View(10, 100_000L, 10L, 5000L, 2L, 1, true, "Home Field", 1, 10, "Brigand Den", null, null, null, null, null, null, null, home.lastLevel(), null, null, null, null, null, null, false, null), prices(), supply());
		check("and the planner calls them outleveled", (outgrown.chosen().goal() == GoalPlanner.Goal.RELOCATE) && outgrown.chosen().key().startsWith("outleveled-"));

		// FPC-486: party size by the lowest member's level, never above RealPartyMaxSize.
		final BotParties.Params nine9 = new BotParties.Params(true, 5, 9, 1L, 2L, 2, 0.75);
		check("FPC-486: 3 below level 20, 5 from 20, 7 from 40, 9 from 52", (BotParties.maxSizeFor(1, nine9) == 3) && (BotParties.maxSizeFor(19, nine9) == 3) && (BotParties.maxSizeFor(20, nine9) == 5) && (BotParties.maxSizeFor(40, nine9) == 7) && (BotParties.maxSizeFor(51, nine9) == 7) && (BotParties.maxSizeFor(52, nine9) == 9));
		check("never above RealPartyMaxSize", BotParties.maxSizeFor(60, new BotParties.Params(true, 5, 4, 1L, 2L, 2, 0.75)) == 4);
		final long[] next = { 700L };
		final List<BotParties.Member> young = new ArrayList<>();
		for (int i = 0; i < 9; i++)
		{
			young.add(new BotParties.Member(60 + i, 9, "Field", 0, false, true, true));
		}
		final List<BotParties.Join> small = BotParties.form(young, () -> next[0]++, nine9);
		final Map<Long, Long> sizes = new HashMap<>();
		small.forEach(j -> sizes.merge(j.party(), 1L, Long::sum));
		check("nine level 9 seekers make three parties of three, not one of nine", (small.size() == 9) && (sizes.size() == 3) && sizes.values().stream().allMatch(n -> n == 3L));
		final List<BotParties.Join> noSeat = BotParties.form(List.of(
			new BotParties.Member(70, 9, "Field", 800, false, false, true),
			new BotParties.Member(71, 9, "Field", 800, false, false, true),
			new BotParties.Member(72, 10, "Field", 800, false, false, true),
			new BotParties.Member(73, 9, "Field", 0, false, true, true)), () -> next[0]++, nine9);
		check("a seeker does not join a young party that is already full", noSeat.stream().noneMatch(j -> j.party() == 800L));

		// FPC-487: the spill out of crowded newbie grounds is not held back by a party.
		final ZoneChooser.Situation packed = new ZoneChooser.Situation(6, "Dwarf", home, alpha, 100_000L, Map.of("Home Field", 60), 40);
		final String spillWhy = ZoneChooser.leaveReason(packed, grounds);
		check("FPC-487: crowded newbie grounds give a spill reason", ZoneChooser.isStarterSpill(spillWhy) && spillWhy.startsWith("it is crowded"));
		check("an ordinary crowded zone does not", !ZoneChooser.isStarterSpill("it is crowded (9 bots for 5)"));
		final GoalPlanner.Plan spillMove = GoalPlanner.inParty(GoalPlanner.plan(new GoalPlanner.View(6, 100_000L, 10L, 5000L, 2L, 1, true, "Home Field", 1, 10, "Brigand Den", null, null, null, null, null, null, null, 9, null, null, null, null, null, null, false, spillWhy), prices(), supply()));
		check("a party member leaves crowded newbie grounds without waiting for a break", (spillMove.chosen().goal() == GoalPlanner.Goal.RELOCATE) && spillMove.chosen().key().startsWith("spill-"));
	}

	/** FPC-479 and FPC-480: crowded newbie grounds send bots from level 5 to the fields around; a zone of a stray spawn or two is never picked for hunting. */
	private static void testStarterSpillAndTinyZones() throws Exception
	{
		final ZoneCatalog spill = ZoneCatalog.parse("<zones>" //
			+ "<town name=\"Alpha\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/></town>" //
			+ "<zone name=\"Home Field\" minLevel=\"1\" maxLevel=\"10\" starterRace=\"Human\"><spot x=\"2000\" y=\"0\" z=\"0\"/><monster npcId=\"20120\" count=\"40\"/></zone>" //
			+ "<zone name=\"Imp Hills\" minLevel=\"5\" maxLevel=\"8\"><spot x=\"4000\" y=\"0\" z=\"0\"/><monster npcId=\"20121\" count=\"10\"/></zone>" //
			+ "<zone name=\"Lone Spawn\" minLevel=\"5\" maxLevel=\"8\"><spot x=\"3000\" y=\"0\" z=\"0\"/><monster npcId=\"27068\" count=\"1\"/></zone>" //
			+ "</zones>");
		final ZoneCatalog.Town alpha = spill.town("Alpha");
		final ZoneCatalog.Zone home = spill.zone("Home Field");
		// Capacity 4: the newbie grounds are full at 4 and clearly over their limit at 5.
		final ZoneChooser.Choice young = ZoneChooser.choose(new ZoneChooser.Situation(4, "Human", null, alpha, 100_000L, Map.of("Home Field", 10), 4), spill, null);
		check("a level 4 newbie stays in its crowded newbie grounds", (young != null) && "Home Field".equals(young.zone().name()));
		final ZoneChooser.Choice spilled = ZoneChooser.choose(new ZoneChooser.Situation(6, "Human", null, alpha, 100_000L, Map.of("Home Field", 10), 4), spill, null);
		check("a level 6 newbie hunts the fields around its full newbie grounds", (spilled != null) && "Imp Hills".equals(spilled.zone().name()));
		final ZoneChooser.Choice room = ZoneChooser.choose(new ZoneChooser.Situation(6, "Human", null, alpha, 100_000L, Map.of("Home Field", 3), 4), spill, null);
		check("with room in its newbie grounds it hunts there", (room != null) && "Home Field".equals(room.zone().name()));
		final ZoneChooser.Choice atLimit = ZoneChooser.choose(new ZoneChooser.Situation(6, "Human", home, alpha, 100_000L, Map.of("Home Field", 4), 4), spill, null);
		check("one already in its newbie grounds stays while they are only at their limit", (atLimit != null) && "Home Field".equals(atLimit.zone().name()));
		check("and has no reason to leave", ZoneChooser.leaveReason(new ZoneChooser.Situation(6, "Human", home, alpha, 100_000L, Map.of("Home Field", 4), 4), spill) == null);
		final ZoneChooser.Situation packed = new ZoneChooser.Situation(6, "Human", home, alpha, 100_000L, Map.of("Home Field", 5), 4);
		final ZoneChooser.Choice leaves = ZoneChooser.choose(packed, spill, null);
		check("once they are clearly over their limit it moves to the fields around", (leaves != null) && "Imp Hills".equals(leaves.zone().name()));
		check("and says they are crowded", (ZoneChooser.leaveReason(packed, spill) != null) && ZoneChooser.leaveReason(packed, spill).startsWith("it is crowded"));
		// FPC-480: one quest monster is no hunting ground.
		check("a zone of one monster is not huntable", !ZoneChooser.huntable(spill.zone("Lone Spawn")) && ZoneChooser.huntable(spill.zone("Imp Hills")));
		check("a zone with no monster counts keeps its place", ZoneChooser.huntable(catalog().zone("Far Hills")));
		final ZoneChooser.Choice allFull = ZoneChooser.choose(new ZoneChooser.Situation(6, "Human", null, alpha, 100_000L, Map.of("Home Field", 10, "Imp Hills", 20), 4), spill, null);
		check("with the fields full too it picks the least crowded real field, never the lone spawn", (allFull != null) && "Imp Hills".equals(allFull.zone().name()));
		final ZoneChooser.Choice stayLone = ZoneChooser.choose(new ZoneChooser.Situation(7, "Elf", spill.zone("Lone Spawn"), alpha, 100_000L, null, 4), spill, null);
		check("a bot in the lone spawn's zone moves on", (stayLone != null) && !"Lone Spawn".equals(stayLone.zone().name()));
	}

	private static void testZoneChooser() throws Exception
	{
		final ZoneCatalog catalog = catalog();
		final ZoneCatalog.Town alpha = catalog.town("Alpha");

		check("a nearby zone is walked to", ZoneChooser.route(catalog.zone("Near Woods"), alpha, catalog, 99).way() == ZoneChooser.Way.WALK);
		final ZoneChooser.Choice far = ZoneChooser.route(catalog.zone("Far Hills"), alpha, catalog, 99);
		check("a far zone uses the gatekeeper", (far.way() == ZoneChooser.Way.GATEKEEPER) && (far.fee() == 2000L));
		final ZoneChooser.Choice hop = ZoneChooser.route(catalog.zone("Beyond"), alpha, catalog, 99);
		check("a zone served by another town is a hop", (hop.way() == ZoneChooser.Way.HOP) && "Beta".equals(hop.viaTown()) && (hop.fee() == 1500L));

		final ZoneChooser.Choice keep = ZoneChooser.choose(new ZoneChooser.Situation(16, "Elf", catalog.zone("Near Woods"), alpha, 0L, null, 0), catalog, null);
		check("keeps a zone that still fits", "Near Woods".equals(keep.zone().name()));
		// Level 22: Far Hills (15-25), Beyond (20-30) and Nowhere fit; Near Woods (10-20) is two levels under. A losing band sends it down; a paying band keeps it.
		final ZoneChooser.Choice losing = ZoneChooser.choose(new ZoneChooser.Situation(22, "Elf", null, alpha, 100_000L, null, 0, null, false, true, null, zone -> "Near Woods".equals(zone.name()) ? 50.0 : -100.0), catalog, null);
		check("every zone that fits nets a loss: it retreats to the better zone just below", "Near Woods".equals(losing.zone().name()));
		final ZoneChooser.Choice paying = ZoneChooser.choose(new ZoneChooser.Situation(22, "Elf", null, alpha, 100_000L, null, 0, null, false, true, null, zone -> "Far Hills".equals(zone.name()) ? 500.0 : 10.0), catalog, null);
		check("a zone that fits pays: it stays in the band", "Far Hills".equals(paying.zone().name()));
		// FPC-319: every zone that fits is full but still pays: it goes to the least crowded of them, not to the free one below.
		final Map<String, Integer> packed = new HashMap<>(Map.of("Far Hills", 3, "Beyond", 2, "Nowhere", 2));
		final ZoneChooser.Choice overflow = ZoneChooser.choose(new ZoneChooser.Situation(22, "Elf", null, alpha, 100_000L, packed, 2, null, false, true, null, zone -> "Near Woods".equals(zone.name()) ? 50.0 : 200.0), catalog, null);
		check("all fitting zones full but paying: the least crowded one that fits, not a zone below", (overflow != null) && !"Near Woods".equals(overflow.zone().name()) && overflow.zone().suits(22) && !"Far Hills".equals(overflow.zone().name()));
		// FPC-320: avoiding a zone it picks two levels lower, but newbie grounds go by its own level.
		final ZoneChooser.Choice wary12 = ZoneChooser.choose(new ZoneChooser.Situation(10, "Human", null, alpha, 100_000L, null, 0, "Far Hills"), catalog, null);
		check("a level 12 bot avoiding a zone is not sent back to newbie grounds", (wary12 != null) && !"Newbie Field".equals(wary12.zone().name()));
		final ZoneChooser.Choice wary8 = ZoneChooser.choose(new ZoneChooser.Situation(6, "Human", null, alpha, 100_000L, null, 0, "Far Hills"), catalog, null);
		check("a level 8 bot avoiding a zone still hunts its newbie grounds", (wary8 != null) && "Newbie Field".equals(wary8.zone().name()));
		final ZoneChooser.Choice deep = ZoneChooser.choose(new ZoneChooser.Situation(30, "Elf", null, alpha, 100_000L, null, 0, null, false, true, null, zone -> "Far Hills".equals(zone.name()) ? 100.0 : -100.0), catalog, null);
		check("nothing within the slack pays: it looks up to ten levels down", "Far Hills".equals(deep.zone().name()));
		final ZoneChooser.Choice slack = ZoneChooser.choose(new ZoneChooser.Situation(24, "Elf", catalog.zone("Near Woods"), alpha, 100_000L, null, 0), catalog, null);
		check("keeps it up to four levels past its top", "Near Woods".equals(slack.zone().name()));

		// Fail-safe: a young bot whose race has no newbie grounds of its own still gets somewhere to hunt.
		final ZoneChooser.Choice lost = ZoneChooser.choose(new ZoneChooser.Situation(5, "Dark Elf", null, alpha, 100_000L, null, 0), catalog, null);
		check("a race with no newbie grounds falls back to the nearest ones", (lost != null) && "Newbie Field".equals(lost.zone().name()));
		check("and a high-level bot nothing fits is still left alone", ZoneChooser.choose(new ZoneChooser.Situation(90, "Dark Elf", null, alpha, 100_000L, null, 0), catalog, null) == null);

		// One death is a warning: it moves on to another zone that fits, and stays when nothing else fits.
		final ZoneChooser.Choice wary = ZoneChooser.choose(new ZoneChooser.Situation(18, "Elf", catalog.zone("Near Woods"), alpha, 100_000L, null, 0, null, false, true, "Near Woods"), catalog, null);
		check("after one death in a zone it picks another that fits", (wary != null) && !"Near Woods".equals(wary.zone().name()));
		final ZoneChooser.Choice onlyOne = ZoneChooser.choose(new ZoneChooser.Situation(12, "Elf", catalog.zone("Near Woods"), alpha, 100_000L, null, 0, null, false, true, "Near Woods"), catalog, null);
		check("but stays when no other zone fits", (onlyOne != null) && "Near Woods".equals(onlyOne.zone().name()));
		final ZoneChooser.Choice notWary = ZoneChooser.choose(new ZoneChooser.Situation(18, "Elf", catalog.zone("Near Woods"), alpha, 100_000L, null, 0, null, false, true, "Far Hills"), catalog, null);
		check("a warning about another zone changes nothing", "Near Woods".equals(notWary.zone().name()));

		// With the zone model each zone has a worth to this bot: it goes where it earns most, and stays when its zone is near the best.
		final java.util.function.ToDoubleFunction<ZoneCatalog.Zone> farBest = z -> "Far Hills".equals(z.name()) ? 1000.0 : 100.0;
		final java.util.function.ToDoubleFunction<ZoneCatalog.Zone> nearClose = z -> "Far Hills".equals(z.name()) ? 1000.0 : 900.0;
		final java.util.function.ToDoubleFunction<ZoneCatalog.Zone> unknown = z -> Double.NaN;
		final ZoneChooser.Choice moves = ZoneChooser.choose(new ZoneChooser.Situation(18, "Elf", catalog.zone("Near Woods"), alpha, 100_000L, null, 0, null, false, true, null, farBest), catalog, null);
		check("a bot leaves a zone that earns clearly less than another that fits", "Far Hills".equals(moves.zone().name()));
		final ZoneChooser.Choice stays = ZoneChooser.choose(new ZoneChooser.Situation(18, "Elf", catalog.zone("Near Woods"), alpha, 100_000L, null, 0, null, false, true, null, nearClose), catalog, null);
		check("and stays when its zone is near the best", "Near Woods".equals(stays.zone().name()));
		final ZoneChooser.Choice fresh = ZoneChooser.choose(new ZoneChooser.Situation(18, "Elf", null, alpha, 100_000L, null, 0, null, false, true, null, farBest), catalog, null);
		check("a bot with no zone yet picks the one worth most", "Far Hills".equals(fresh.zone().name()));
		final ZoneChooser.Choice judged = ZoneChooser.choose(new ZoneChooser.Situation(18, "Elf", catalog.zone("Near Woods"), alpha, 100_000L, null, 0, null, false, true, null, unknown), catalog, null);
		check("a zone the model cannot judge keeps the level-fit rule", "Near Woods".equals(judged.zone().name()));

		// Level 18 with no zone: Far Hills is the better fit on levels, but it is far from the human newbie grounds.
		final ZoneChooser.Choice elf = ZoneChooser.choose(new ZoneChooser.Situation(18, "Elf", null, alpha, 100_000L, null, 0), catalog, null);
		check("without a home any zone that fits best", "Far Hills".equals(elf.zone().name()));
		final ZoneChooser.Choice human = ZoneChooser.choose(new ZoneChooser.Situation(18, "Human", null, alpha, 100_000L, null, 0), catalog, null);
		check("a young bot stays near home", "Near Woods".equals(human.zone().name()));
		final ZoneChooser.Choice older = ZoneChooser.choose(new ZoneChooser.Situation(21, "Human", null, alpha, 100_000L, null, 0), catalog, null);
		check("from level 21 it roams", !"Near Woods".equals(older.zone().name()));

		final ZoneChooser.Choice best = ZoneChooser.choose(new ZoneChooser.Situation(25, "Elf", catalog.zone("Near Woods"), alpha, 100_000L, null, 0), catalog, null);
		// Level 25: Beyond (20 to 30) has more room to grow than Far Hills (15 to 25), so it is the better fit.
		check("picks the best fit when outleveled", "Beyond".equals(best.zone().name()) && (best.way() == ZoneChooser.Way.HOP));

		final ZoneChooser.Choice poor = ZoneChooser.choose(new ZoneChooser.Situation(25, "Elf", catalog.zone("Near Woods"), alpha, 100L, null, 0), catalog, null);
		check("cannot pick a zone it cannot afford", poor == null);

		final Map<String, Integer> crowded = new HashMap<>();
		crowded.put("Beyond", 8);
		final ZoneChooser.Choice avoid = ZoneChooser.choose(new ZoneChooser.Situation(21, "Elf", null, alpha, 100_000L, crowded, 8), catalog, null);
		check("skips a full zone", "Far Hills".equals(avoid.zone().name()));
		final Map<String, Integer> allFull = new HashMap<>();
		allFull.put("Near Woods", 20);
		allFull.put("Far Hills", 12);
		allFull.put("Beyond", 9);
		final ZoneChooser.Choice spill = ZoneChooser.choose(new ZoneChooser.Situation(21, "Elf", null, alpha, 100_000L, allFull, 8), catalog, null);
		check("when every zone that fits is full it goes to the least crowded one", (spill != null) && "Beyond".equals(spill.zone().name()));
		check("but still not to one it cannot afford", ZoneChooser.choose(new ZoneChooser.Situation(21, "Elf", null, alpha, 100L, allFull, 8), catalog, null) == null);

		// Gatekeepers teleport free up to the server's MaxFreeTeleportLevel: a bot at or below it pays nothing, even with no adena.
		final ZoneChooser.Choice freeFar = ZoneChooser.route(catalog.zone("Far Hills"), alpha, catalog, true);
		check("a free teleport costs nothing but is still a gatekeeper way", (freeFar.way() == ZoneChooser.Way.GATEKEEPER) && (freeFar.fee() == 0L));
		final ZoneChooser.Choice freeHop = ZoneChooser.route(catalog.zone("Beyond"), alpha, catalog, true);
		check("a free hop costs nothing", (freeHop.way() == ZoneChooser.Way.HOP) && "Beta".equals(freeHop.viaTown()) && (freeHop.fee() == 0L));
		check("not free keeps the fee", ZoneChooser.route(catalog.zone("Far Hills"), alpha, catalog, false).fee() == 2000L);
		check("a walk stays a walk", ZoneChooser.route(catalog.zone("Near Woods"), alpha, catalog, true).way() == ZoneChooser.Way.WALK);
		final ZoneChooser.Choice broke = ZoneChooser.choose(new ZoneChooser.Situation(25, "Elf", catalog.zone("Near Woods"), alpha, 0L, null, 0, null, true), catalog, null);
		check("a free bot with no adena still travels", (broke != null) && (broke.fee() == 0L) && "Beyond".equals(broke.zone().name()));
		check("a paying bot with no adena does not", ZoneChooser.choose(new ZoneChooser.Situation(25, "Elf", catalog.zone("Near Woods"), alpha, 0L, null, 0, null, false), catalog, null) == null);
	}

	private static void testTravelLeg()
	{
		final TravelLeg walk = TravelLeg.walk(new Point(0, 0, 0), new Point(1000, 0, 0), 1000L, 100.0);
		check("walk time follows speed", walk.durationMs() == 10_000L);
		check("halfway along the walk", walk.positionAt(6000L).equals(new Point(500, 0, 0)));
		check("done at the end", walk.done(11_000L) && !walk.done(10_999L) && walk.positionAt(20_000L).equals(new Point(1000, 0, 0)));
		final TravelLeg stay = TravelLeg.stay(new Point(5, 6, 7), 0L, 500L);
		check("a stay does not move", stay.positionAt(250L).equals(new Point(5, 6, 7)));
		check("round trip through the row text", TravelLeg.decode(walk.encode()).equals(walk));
		check("bad text gives no leg", (TravelLeg.decode("1,2,3") == null) && (TravelLeg.decode("a,b,c,d,e,f,g,h") == null) && (TravelLeg.decode(null) == null));
	}

	private static void testGearPayback()
	{
		// What a set of gear earns an hour in this made-up zone: the weapon matters a little, the armor a lot, jewelry not at all.
		final GearPlanner.Valuation armorMatters = worn -> (30.0 * stat(worn, true)) + (200.0 * stat(worn, false));
		final List<LivingGear.Offer> shopWindow = List.of(new LivingGear.Offer(PIECES.get(11), 2500L, true), new LivingGear.Offer(PIECES.get(22), 4000L, true), new LivingGear.Offer(PIECES.get(41), 1000L, true));

		// Money for one piece only: the old rule buys the weapon (first in shop order), the payback rule buys the chest armor that earns far more.
		final Map<LivingGear.Slot, Integer> oldWay = gear("weapon:10,chest:20,legs:21");
		final List<LivingGear.Change> byRule = LivingGear.shop(oldWay, WARRIOR, 25, 4000L, shopWindow, GEAR_ITEMS);
		check("the stat rule buys the weapon first with money for one piece", !byRule.isEmpty() && (byRule.get(0).slot() == LivingGear.Slot.WEAPON));
		final Map<LivingGear.Slot, Integer> newWay = gear("weapon:10,chest:20,legs:21");
		final List<LivingGear.Change> byPayback = GearPlanner.shop(newWay, WARRIOR, 25, 4000L, shopWindow, GEAR_ITEMS, Set.of(), armorMatters, 24.0);
		check("the payback rule buys the armor that earns the most back", (byPayback.size() == 1) && (byPayback.get(0).slot() == LivingGear.Slot.CHEST) && (byPayback.get(0).piece().itemId() == 22));
		check("what it replaces is reported and the gear is updated in place", byPayback.get(0).removed().contains(20) && (newWay.get(LivingGear.Slot.CHEST) == 22));

		// With enough money it buys both, the better payback first, and never the ring that changes nothing.
		final Map<LivingGear.Slot, Integer> rich = gear("weapon:10,chest:20,legs:21");
		final List<LivingGear.Change> all = GearPlanner.shop(rich, WARRIOR, 25, 100_000L, shopWindow, GEAR_ITEMS, Set.of(), armorMatters, 24.0);
		check("with the money it buys the armor, then the weapon", (all.size() == 2) && (all.get(0).slot() == LivingGear.Slot.CHEST) && (all.get(1).slot() == LivingGear.Slot.WEAPON));
		check("it never buys a ring that earns nothing", all.stream().noneMatch(c -> c.slot() == LivingGear.Slot.RING1));
		// The stat rule's wish: the weapon first, unless it costs more than the bot can earn before its next grade; then the chest armor.
		check("the stat rule wishes for the weapon first", LivingGear.wish(gear("weapon:10,chest:20,legs:21"), WARRIOR, 25, shopWindow, GEAR_ITEMS).slot() == LivingGear.Slot.WEAPON);
		final LivingGear.Change capped = LivingGear.wish(gear("weapon:10,chest:20,legs:21"), WARRIOR, 25, shopWindow, GEAR_ITEMS, 2000L);
		check("a weapon and armor out of reach are passed over for the ring it can reach", (capped != null) && (capped.slot() == LivingGear.Slot.RING1) && (capped.piece().itemId() == 41));
		check("nothing within reach wishes for nothing", LivingGear.wish(gear("weapon:10,chest:20,legs:21"), WARRIOR, 25, shopWindow, GEAR_ITEMS, 500L) == null);
		final List<LivingGear.Change> oldRich = LivingGear.shop(gear("weapon:10,chest:20,legs:21"), WARRIOR, 25, 100_000L, shopWindow, GEAR_ITEMS);
		check("the stat rule does buy that ring", oldRich.stream().anyMatch(c -> c.slot() == LivingGear.Slot.RING1));

		// The horizon: a piece that takes longer than that to pay back is not bought.
		final Map<LivingGear.Slot, Integer> shortHorizon = gear("weapon:10,chest:22,legs:23");
		check("a weapon that pays back in about eight hours waits with a four hour horizon", GearPlanner.shop(shortHorizon, WARRIOR, 25, 100_000L, shopWindow, GEAR_ITEMS, Set.of(), armorMatters, 4.0).isEmpty());
		final Map<LivingGear.Slot, Integer> longHorizon = gear("weapon:10,chest:22,legs:23");
		check("and is bought with a twelve hour horizon", GearPlanner.shop(longHorizon, WARRIOR, 25, 100_000L, shopWindow, GEAR_ITEMS, Set.of(), armorMatters, 12.0).stream().anyMatch(c -> c.slot() == LivingGear.Slot.WEAPON));

		// Slots bought earlier on the visit stay as they are.
		final Map<LivingGear.Slot, Integer> locked = gear("weapon:10,chest:20,legs:21");
		check("a locked slot is left alone", GearPlanner.shop(locked, WARRIOR, 25, 100_000L, shopWindow, GEAR_ITEMS, Set.of(LivingGear.Slot.CHEST), armorMatters, 24.0).stream().noneMatch(c -> c.slot() == LivingGear.Slot.CHEST));

		// What it saves up for: the best payback whatever it costs, and nothing when nothing earns its price back.
		final GearPlanner.Pick wish = GearPlanner.wish(gear("weapon:10,chest:20,legs:21"), WARRIOR, 25, shopWindow, GEAR_ITEMS, armorMatters, 24.0);
		check("it saves up for the piece with the best payback", (wish != null) && (wish.change().piece().itemId() == 22) && (wish.paybackHours() < 1.0));
		check("it saves for no ring that would not earn anything", GearPlanner.wish(gear("weapon:10,chest:22,legs:23"), WARRIOR, 25, List.of(new LivingGear.Offer(PIECES.get(41), 1000L, true)), GEAR_ITEMS, armorMatters, 24.0) == null);

		// The sale of the old piece counts toward the cost.
		final GearPlanner.Valuation weaponOnly = worn -> 10.0 * stat(worn, true);
		final Map<LivingGear.Slot, Integer> trade = gear("weapon:11");
		final List<LivingGear.Offer> pricey = List.of(new LivingGear.Offer(PIECES.get(13), 27_500L, true));
		check("an old piece's sale price lowers the cost (25000 net, 300 an hour is 83 hours)", GearPlanner.wish(trade, WARRIOR, 25, pricey, GEAR_ITEMS, weaponOnly, 80.0) == null);
		check("and 90 hours accepts it", GearPlanner.wish(trade, WARRIOR, 25, pricey, GEAR_ITEMS, weaponOnly, 90.0) != null);
		check("with nothing to spend it buys nothing", GearPlanner.shop(gear("weapon:10"), WARRIOR, 25, 0L, shopWindow, GEAR_ITEMS, Set.of(), armorMatters, 24.0).isEmpty());
	}

	/** FPC-354: from level 20 a bot owes itself D grade weapon and armor, weapon first, and saves for a gap it cannot afford. */
	private static void testGearMilestone()
	{
		final LivingGear.Piece chestD = new LivingGear.Piece(60, "Chest of D", LivingGear.Kind.CHEST, 1, "HEAVY", false, false, false, 0, 0, 45, 0, 8000L);
		final Map<Integer, LivingGear.Piece> all = new HashMap<>(PIECES);
		all.put(60, chestD);
		final LivingGear.Piece chestC = new LivingGear.Piece(61, "Chest of C", LivingGear.Kind.CHEST, 2, "HEAVY", false, false, false, 0, 0, 70, 0, 90_000L);
		all.put(61, chestC);
		final LivingGear.Items items = all::get;
		final List<LivingGear.Offer> window = List.of(new LivingGear.Offer(PIECES.get(11), 2500L, true), new LivingGear.Offer(PIECES.get(13), 25_000L, true), new LivingGear.Offer(chestD, 16_000L, true), new LivingGear.Offer(PIECES.get(41), 1000L, true), new LivingGear.Offer(chestC, 400_000L, false));

		// Below 20 nothing is owed.
		check("below level 20 there is no milestone", LivingGear.gapWish(gear("weapon:10,chest:22,legs:23"), WARRIOR, 15, window, items, Set.of()) == null);

		// At 25 with a no-grade sword: the D sword is owed first and saved for; a better no-grade sword is not bought instead.
		final LivingGear.Change wish = LivingGear.gapWish(gear("weapon:10,chest:22,legs:23"), WARRIOR, 25, window, items, Set.of());
		check("at level 25 it owes itself the D sword first", (wish != null) && (wish.slot() == LivingGear.Slot.WEAPON) && (wish.piece().itemId() == 13));
		final Map<LivingGear.Slot, Integer> poor = gear("weapon:10,chest:22,legs:23");
		check("with too little money it closes no gap", LivingGear.fillGaps(poor, WARRIOR, 25, 10_000L, window, items, Set.of()).isEmpty());

		// An unfunded weapon does not hold back armor it can buy.
		final Map<LivingGear.Slot, Integer> armorFirst = gear("weapon:10,chest:22,legs:23");
		final List<LivingGear.Change> armor = LivingGear.fillGaps(armorFirst, WARRIOR, 25, 20_000L, window, items, Set.of());
		check("it buys the D chest it can afford while the sword waits", (armor.size() == 1) && (armor.get(0).piece().itemId() == 60) && (armorFirst.get(LivingGear.Slot.WEAPON) == 10));

		// With the money for both, weapon first.
		final List<LivingGear.Change> both = LivingGear.fillGaps(gear("weapon:10,chest:22,legs:23"), WARRIOR, 25, 50_000L, window, items, Set.of());
		check("with the money it closes the weapon gap first, then the chest", (both.size() == 2) && (both.get(0).slot() == LivingGear.Slot.WEAPON) && (both.get(1).piece().itemId() == 60));
		check("jewelry is never a gap", both.stream().noneMatch(c -> c.slot() == LivingGear.Slot.RING1));

		// At 40 a no-grade chest gets the cheap D bridge when the C chest is out of reach; a D chest then owes the C chest.
		final List<LivingGear.Change> bridge = LivingGear.fillGaps(gear("weapon:13,chest:22"), WARRIOR, 40, 30_000L, window, items, Set.of());
		check("at level 40 the D chest is the bridge it can afford", (bridge.size() == 1) && (bridge.get(0).piece().itemId() == 60));
		final List<LivingGear.Change> full = LivingGear.fillGaps(gear("weapon:13,chest:22"), WARRIOR, 40, 500_000L, window, items, Set.of());
		check("with the money it buys the C chest straight away", (full.size() == 1) && (full.get(0).piece().itemId() == 61));
		final LivingGear.Change next = LivingGear.gapWish(gear("weapon:13,chest:60"), WARRIOR, 40, window, items, Set.of());
		check("a D chest at level 40 saves for the C chest", (next != null) && (next.piece().itemId() == 61));
		check("a locked slot is no gap this visit", LivingGear.gapWish(gear("weapon:13,chest:60"), WARRIOR, 40, window, items, Set.of(LivingGear.Slot.CHEST)) == null);

		// An unarmed bot whose wish (the 25,000 D sword) is out of reach buys the weapon it can afford now, of any grade; the wish replaces it later.
		final Map<LivingGear.Slot, Integer> bare = gear("chest:22,legs:23");
		final LivingGear.Change stopGap = LivingGear.bridgeWeapon(bare, WARRIOR, 25, 0L, 3000L, window, items);
		check("an unarmed bot out of reserve still buys the cheapest usable weapon it can afford", (stopGap != null) && (stopGap.piece().itemId() == 11) && (bare.get(LivingGear.Slot.WEAPON) == 11));
		check("with no money for any weapon it buys none", LivingGear.bridgeWeapon(gear("chest:22"), WARRIOR, 25, 1000L, 1000L, window, items) == null);
		final LivingGear.Change rich = LivingGear.bridgeWeapon(gear("chest:22"), WARRIOR, 25, 30_000L, 30_000L, window, items);
		check("within its reserve it buys the best weapon it can afford (the D sword)", (rich != null) && (rich.piece().itemId() == 13));
		check("an armed bot gets no bridge", LivingGear.bridgeWeapon(gear("weapon:10"), WARRIOR, 25, 30_000L, 30_000L, window, items) == null);
		final List<LivingGear.Change> later = LivingGear.fillGaps(bare, WARRIOR, 25, 30_000L, window, items, Set.of());
		check("the wish replaces the bridge once it is affordable, selling the bridge", later.stream().anyMatch(c -> (c.slot() == LivingGear.Slot.WEAPON) && (c.piece().itemId() == 13) && c.removed().contains(11)));
	}

	/** FPC-351: after the payback picks, the money left buys any other good upgrade it can afford, within its grade. */
	private static void testGearFillAfterPayback()
	{
		final GearPlanner.Valuation armorMatters = worn -> (30.0 * stat(worn, true)) + (200.0 * stat(worn, false));
		final List<LivingGear.Offer> shopWindow = List.of(new LivingGear.Offer(PIECES.get(11), 2500L, true), new LivingGear.Offer(PIECES.get(22), 4000L, true), new LivingGear.Offer(PIECES.get(41), 1000L, true), new LivingGear.Offer(PIECES.get(13), 25_000L, true));

		// The weapon pays back too slowly for a four hour horizon: the payback rule alone leaves it, the fill buys it.
		final Map<LivingGear.Slot, Integer> slow = gear("weapon:10,chest:22,legs:23");
		final List<LivingGear.Change> filled = GearPlanner.shopThenFill(slow, WARRIOR, 15, 100_000L, shopWindow, GEAR_ITEMS, Set.of(), armorMatters, 4.0);
		check("a weapon that pays back slowly is still bought with the money left", filled.stream().anyMatch(c -> (c.slot() == LivingGear.Slot.WEAPON) && (c.piece().itemId() == 11)) && (slow.get(LivingGear.Slot.WEAPON) == 11));
		check("and so is the ring, once the money has no other use", filled.stream().anyMatch(c -> c.slot() == LivingGear.Slot.RING1));
		check("a grade it has not reached is not bought", filled.stream().noneMatch(c -> c.piece().itemId() == 13));

		// The payback pick comes first and its slot is not shopped again in the fill.
		final Map<LivingGear.Slot, Integer> both = gear("weapon:10,chest:20,legs:21");
		final List<LivingGear.Change> order = GearPlanner.shopThenFill(both, WARRIOR, 15, 100_000L, shopWindow, GEAR_ITEMS, Set.of(), armorMatters, 24.0);
		check("the payback pick comes first", !order.isEmpty() && (order.get(0).slot() == LivingGear.Slot.CHEST));
		check("no slot is bought twice", order.stream().map(LivingGear.Change::slot).distinct().count() == order.size());

		// It never spends more than it has: with money for the armor only, the fill buys nothing more.
		final Map<LivingGear.Slot, Integer> tight = gear("weapon:10,chest:20,legs:21");
		final List<LivingGear.Change> tightBuys = GearPlanner.shopThenFill(tight, WARRIOR, 15, 4500L, shopWindow, GEAR_ITEMS, Set.of(), armorMatters, 24.0);
		check("the fill stays within the money left", tightBuys.stream().mapToLong(LivingGear.Change::price).sum() <= 4500L);

		// A locked slot stays locked in both passes.
		final List<LivingGear.Change> lockedBuys = GearPlanner.shopThenFill(gear("weapon:10,chest:22,legs:23"), WARRIOR, 15, 100_000L, shopWindow, GEAR_ITEMS, Set.of(LivingGear.Slot.WEAPON), armorMatters, 4.0);
		check("a locked slot is left alone by the fill", lockedBuys.stream().noneMatch(c -> c.slot() == LivingGear.Slot.WEAPON));
	}

	/** The weapon's P.Atk (weapon true) or the P.Def of the armor worn, for the made-up valuation in the gear payback test. */
	private static double stat(Map<LivingGear.Slot, Integer> worn, boolean weapon)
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

	private static void testPartyDrinksNoPotions() throws Exception
	{
		final ColdLife.Context context = context(0);
		final ColdBot solo = bot(15, "Near Woods", 20_000L, 100L, 2L, 5000);
		ColdLife.advance(solo, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		final ColdBot grouped = bot(15, "Near Woods", 20_000L, 100L, 2L, 5000);
		grouped.setPartyDeaths(1.0, 0.3);
		ColdLife.advance(grouped, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("a bot hunting alone drinks potions", solo.getPotions() < 100L);
		check("one in a party keeps them: its healer keeps it up", grouped.getPotions() == 100L);
	}

	private static void testTownTripWithScroll() throws Exception
	{
		final ColdLife.Context context = context(0);
		final ColdBot bot = bot(15, "Near Woods", 20_000L, 0L, 1L, 5000);
		final List<DecisionLog.Event> events = new ArrayList<>();

		ColdLife.advance(bot, 0L, 0L, context, events);
		check("out of potions: uses a scroll", ColdLife.ESCAPING.equals(bot.getActivity()) && (bot.getEscapes() == 0L) && "Alpha".equals(bot.getTown()));
		check("the scroll use is logged", events.stream().anyMatch(e -> e.text().startsWith("Used a Scroll of Escape to Alpha")));
		ColdLife.advance(bot, 10_000L, 10_000L, context, events);
		check("stands still while casting", (bot.getX() == 5000) && ColdLife.ESCAPING.equals(bot.getActivity()));

		ColdLife.advance(bot, 20_000L, 10_000L, context, events);
		check("arrives in town after the cast", ColdLife.IN_TOWN.equals(bot.getActivity()) && (bot.getX() == 0) && (bot.getY() == 0));
		final long errandsEnd = bot.getLeg().endAt();
		check("errands take the walk to both NPCs plus a stop at each", errandsEnd > (20_000L + 20_000L));

		ColdLife.advance(bot, errandsEnd, errandsEnd - 20_000L, context, events);
		check("shopped in town", (bot.getPotions() == 5L) && (bot.getEscapes() == 2L) && (bot.getAdena() < 20_000L));
		check("heads back to its zone", ColdLife.TO_ZONE.equals(bot.getActivity()) && "Near Woods".equals(bot.getZone()) && (bot.getTown() == null));
		check("the purchase is logged", events.stream().anyMatch(e -> e.text().startsWith("Shopped in Alpha")));

		final long arrive = bot.getLeg().endAt();
		ColdLife.advance(bot, arrive, arrive - errandsEnd, context, events);
		check("hunting again on arrival", ColdLife.HUNTING.equals(bot.getActivity()) && (bot.getLeg() == null) && (bot.getX() == 5000));
	}

	private static void testWalkWithoutScroll() throws Exception
	{
		final ColdLife.Context context = context(0);
		final ColdBot bot = bot(15, "Near Woods", 20_000L, 0L, 0L, 5000);
		final List<DecisionLog.Event> events = new ArrayList<>();
		ColdLife.advance(bot, 0L, 0L, context, events);
		check("no scroll: walks to the grocer", ColdLife.WALKING_TO_TOWN.equals(bot.getActivity()) && bot.getLeg().to().equals(new Point(0, 100, 0)) && (bot.getLeg().durationMs() == 50_010L));
		check("the walk is logged", events.stream().anyMatch(e -> e.text().startsWith("Has no Scroll of Escape, so walks to Alpha")));
		ColdLife.advance(bot, 25_000L, 25_000L, context, events);
		check("moves along the road", (bot.getX() == 2500) && ColdLife.WALKING_TO_TOWN.equals(bot.getActivity()));
		ColdLife.advance(bot, 50_010L, 25_010L, context, events);
		check("reaches town at the grocer", ColdLife.IN_TOWN.equals(bot.getActivity()) && (bot.getX() == 0) && (bot.getY() == 100));

		// 2,000 units from town with a scroll in the bag: walks anyway, like a player.
		final ColdBot near = bot(15, "Near Woods", 20_000L, 0L, 1L, 2000);
		events.clear();
		ColdLife.advance(near, 0L, 0L, context, events);
		check("close to town: walks and keeps the scroll", ColdLife.WALKING_TO_TOWN.equals(near.getActivity()) && (near.getEscapes() == 1L));
		check("the short walk is logged", events.stream().anyMatch(e -> e.text().startsWith("Alpha is close, so walks there")));
	}

	/** FPC-476: the walk or scroll choice measures to the nearest point of the town, not to a grocer at its far side. */
	private static void testWalkToNearTownEdge()
	{
		// Talking Island Village: the grocer stands about 2,900 units south of the arrival point, the Elder Keltirs hunt north east of it.
		final ZoneCatalog.Town island = new ZoneCatalog.Town("Talking Island Village", new Point(-83990, 243336, -3700), new Point(-84108, 244604, -3728), new Point(-84204, 240403, -3720), Map.of(), Map.of(), Map.of(), List.of(), new Point(-84081, 243227, -3728));
		final Point keltirs = new Point(-81400, 246500, -3600);
		check("the Elder Keltir field is over 5,000 from the grocer", keltirs.distance(island.grocer()) > 5000.0);
		check("but within 5,000 of the town, so a bot there walks", ColdLife.distanceToTown(keltirs, island) < 5000.0);
		check("the nearest point is the gatekeeper on that side", Math.abs(ColdLife.distanceToTown(keltirs, island) - keltirs.distance(island.gatekeeper())) < 0.001);
		final ZoneCatalog.Town bare = new ZoneCatalog.Town("Bare", new Point(0, 0, 0), null, null, Map.of(), Map.of());
		check("a town with only an arrival point measures to it", ColdLife.distanceToTown(new Point(3000, 4000, 0), bare) == 5000.0);
		final ZoneCatalog.Town shops = new ZoneCatalog.Town("Shops", new Point(0, 0, 0), null, null, Map.of(), Map.of(), Map.of(), List.of(new Point(9000, 0, 0)));
		check("another shop of the town counts too", ColdLife.distanceToTown(new Point(10000, 0, 0), shops) == 1000.0);
	}

	private static void testAfkAndStuck() throws Exception
	{
		final ColdLife.Context afkContext = context(100);
		final ColdBot bot = bot(15, "Near Woods", 20_000L, 0L, 1L, 5000);
		final List<DecisionLog.Event> events = new ArrayList<>();
		ColdLife.advance(bot, 0L, 0L, afkContext, events);
		ColdLife.advance(bot, 20_000L, 20_000L, afkContext, events);
		check("arrival always starts the errands", ColdLife.IN_TOWN.equals(bot.getActivity()));
		final long errandsEnd = bot.getLeg().endAt();
		ColdLife.advance(bot, errandsEnd, errandsEnd - 20_000L, afkContext, events);
		check("a sure AFK roll goes AFK after shopping, by the gatekeeper", ColdLife.AFK.equals(bot.getActivity()) && (bot.getLeg().durationMs() == 60_000L) && (bot.getPotions() == 5L) && (bot.getX() == 100) && (bot.getY() == 0));
		ColdLife.advance(bot, errandsEnd + 60_000L, 60_000L, afkContext, events);
		check("back from AFK it heads out", ColdLife.TO_ZONE.equals(bot.getActivity()) && events.stream().anyMatch(e -> e.text().equals("Back from AFK")));

		// A bearer of Zariche or Akamanah takes no break in town, and one already on a break cuts it short.
		final ColdBot bearer = bot(15, "Near Woods", 20_000L, 0L, 1L, 5000);
		final ColdBot resting = bot(15, "Near Woods", 20_000L, 0L, 1L, 5000);
		final java.util.Set<ColdBot> bearers = new java.util.HashSet<>();
		ColdLife.setCursedBearer(bearers::contains);
		try
		{
			bearers.add(bearer);
			final List<DecisionLog.Event> bearerEvents = new ArrayList<>();
			ColdLife.advance(bearer, 0L, 0L, afkContext, bearerEvents);
			ColdLife.advance(bearer, 20_000L, 20_000L, afkContext, bearerEvents);
			final long bearerErrandsEnd = bearer.getLeg().endAt();
			ColdLife.advance(bearer, bearerErrandsEnd, bearerErrandsEnd - 20_000L, afkContext, bearerEvents);
			check("a cursed weapon's bearer skips the AFK roll and heads out after its errands", ColdLife.TO_ZONE.equals(bearer.getActivity()));
			ColdLife.advance(resting, 0L, 0L, afkContext, new ArrayList<>());
			ColdLife.advance(resting, 20_000L, 20_000L, afkContext, new ArrayList<>());
			final long restingErrandsEnd = resting.getLeg().endAt();
			ColdLife.advance(resting, restingErrandsEnd, restingErrandsEnd - 20_000L, afkContext, new ArrayList<>());
			check("(the plain bot went AFK)", ColdLife.AFK.equals(resting.getActivity()));
			bearers.add(resting);
			final List<DecisionLog.Event> restingEvents = new ArrayList<>();
			ColdLife.advance(resting, restingErrandsEnd + 1_000L, 1_000L, afkContext, restingEvents);
			check("a bot that takes up a cursed weapon while AFK cuts its break short", ColdLife.TO_ZONE.equals(resting.getActivity()) && restingEvents.stream().anyMatch(e -> e.text().startsWith("Cuts its break short")));
		}
		finally
		{
			ColdLife.setCursedBearer(null);
		}

		// Level 25 in a zone it outleveled, and too poor for any fitting zone's fees.
		final ColdLife.Context context = context(0);
		final ColdBot poor = bot(25, "Near Woods", 600L, 10L, 2L, 0);
		poor.setActivity(ColdLife.IN_TOWN);
		poor.setTown("Alpha");
		poor.setGearTier(2);
		poor.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		events.clear();
		ColdLife.advance(poor, 1L, 1L, context, events);
		check("too poor for a gatekeeper and past its zone, it walks to a zone that fits instead of going back", ColdLife.TO_ZONE.equals(poor.getActivity()) && "Far Hills".equals(poor.getZone()) && events.stream().anyMatch(e -> e.text().contains("on foot")));

		// Too poor for any gatekeeper: it walks, however far, to the nearest zone that fits, instead of waiting in town.
		final ColdBot broke = bot(21, "Far Hills", 600L, 10L, 2L, 0);
		broke.setActivity(ColdLife.IN_TOWN);
		broke.setTown("Alpha");
		broke.setLevel(30);
		broke.setGearTier(2);
		broke.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		events.clear();
		ColdLife.advance(broke, 1L, 1L, context, events);
		check("too poor for a gatekeeper it walks to the nearest fitting zone", ColdLife.TO_ZONE.equals(broke.getActivity()) && "Beyond".equals(broke.getZone()) && (broke.getAdena() == 600L) && (broke.getLeg().to().x() == 121000));
		check("the walk says why", events.stream().anyMatch(e -> e.text().contains("on foot, as it cannot afford a gatekeeper")));
		check("a trip on foot remembers the town it walked out of (only those may turn into fishing)", "Alpha".equals(broke.getWalkedFrom()));

		// The same bot at or below the server's free-teleport level pays no gatekeeper fee, so 600 adena is enough (and stays in its purse).
		final ColdLife.Params freeTravel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0, ColdLife.Params.DEFAULT_SPIRITSHOTS_PER_KILL, 40);
		final ColdLife.Context freeContext = new ColdLife.Context(catalog(), supply(), freeTravel, (level, tier) -> prices(), new HashMap<>(), new Random(7));
		final ColdBot free = bot(21, "Far Hills", 600L, 10L, 2L, 0);
		free.setActivity(ColdLife.IN_TOWN);
		free.setTown("Alpha");
		free.setLevel(30);
		free.setGearTier(2);
		free.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		events.clear();
		ColdLife.advance(free, 1L, 1L, freeContext, events);
		check("a free-teleport bot takes the gatekeeper for nothing", ColdLife.TO_ZONE.equals(free.getActivity()) && "Beyond".equals(free.getZone()) && (free.getAdena() == 600L) && events.stream().noneMatch(e -> e.text().contains("on foot, as it cannot afford a gatekeeper")));
		free.setWalkedFrom("Alpha");
		free.setActivity(ColdLife.IN_TOWN);
		free.setTown("Alpha");
		free.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		events.clear();
		ColdLife.advance(free, 2L, 1L, freeContext, events);
		check("a trip by gatekeeper has no walked-from town", ColdLife.TO_ZONE.equals(free.getActivity()) && (free.getWalkedFrom() == null));
		final ColdBot over = bot(21, "Far Hills", 600L, 10L, 2L, 0);
		over.setActivity(ColdLife.IN_TOWN);
		over.setTown("Alpha");
		over.setLevel(30);
		over.setGearTier(2);
		over.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final ColdLife.Params lowLimit = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0, ColdLife.Params.DEFAULT_SPIRITSHOTS_PER_KILL, 29);
		events.clear();
		ColdLife.advance(over, 1L, 1L, new ColdLife.Context(catalog(), supply(), lowLimit, (level, tier) -> prices(), new HashMap<>(), new Random(7)), events);
		check("one level above the free limit it still pays (here it cannot, so it walks)", events.stream().anyMatch(e -> e.text().contains("on foot, as it cannot afford a gatekeeper")));

		// No zone fits its level at all: it hunts the highest one it has outgrown rather than wait in town (FPC-297).
		final ColdBot stuck = bot(21, "Far Hills", 600L, 10L, 2L, 0);
		stuck.setActivity(ColdLife.IN_TOWN);
		stuck.setTown("Alpha");
		stuck.setLevel(31);
		stuck.setGearTier(2);
		stuck.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		events.clear();
		ColdLife.advance(stuck, 1L, 1L, context, events);
		check("with no fitting zone it walks to the highest one below its level", ColdLife.TO_ZONE.equals(stuck.getActivity()) && "Beyond".equals(stuck.getZone()));
		check("and no longer waits in town", events.stream().noneMatch(e -> "stuck-Alpha".equals(e.key())));
	}

	private static ColdBot inAlpha(int level, long adena, String target)
	{
		final ColdBot bot = bot(level, "Near Woods", adena, 10L, 2L, 0);
		bot.setActivity(ColdLife.IN_TOWN);
		bot.setTown("Alpha");
		bot.setGearTier(2);
		bot.setMoveTarget(target);
		bot.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		return bot;
	}

	/** A move the plan decided is the move it makes from town; one that no longer makes sense falls back to the fresh pick and says so. */
	private static void testPlannedMove() throws Exception
	{
		final ColdLife.Context context = context(0);
		final List<DecisionLog.Event> events = new ArrayList<>();
		final ColdBot control = inAlpha(17, 50_000L, null);
		ColdLife.advance(control, 1L, 1L, context, events);
		check("without a plan the fresh pick keeps its old zone", "Near Woods".equals(control.getZone()));

		final ColdBot planned = inAlpha(17, 50_000L, "Far Hills");
		events.clear();
		ColdLife.advance(planned, 1L, 1L, context, events);
		check("a planned move is made even though the fresh pick would keep the old zone", "Far Hills".equals(planned.getZone()) && (planned.getAdena() == 48_000L));
		check("it is used up on arrival and logs no drop", (planned.getMoveTarget() == null) && events.stream().noneMatch(e -> e.text().startsWith("Its planned move")));

		final ColdBot poor = inAlpha(17, 1_000L, "Far Hills");
		events.clear();
		ColdLife.advance(poor, 1L, 1L, context, events);
		check("a planned move it cannot afford is dropped, said so, and the fresh pick decides", !"Far Hills".equals(poor.getZone()) && (poor.getMoveTarget() == null) && events.stream().anyMatch(e -> e.text().equals("Its planned move to Far Hills is off: it cannot afford the 2,000 adena way")));

		final ColdBot mover = inAlpha(17, 50_000L, "Far Hills");
		mover.setZone("Beyond");
		check("setZone drops a planned move (every other mover goes through it)", mover.getMoveTarget() == null);

		final ColdBot walker = bot(25, "Near Woods", 600L, 10L, 2L, 0);
		walker.setGearTier(2);
		ColdLife.advance(walker, 1L, 1L, context, new ArrayList<>());
		check("a walk-fallback zone picked while too poor is not stored as a plan", walker.getMoveTarget() == null);

		final ColdBot misfit = inAlpha(17, 50_000L, "Beyond");
		events.clear();
		ColdLife.advance(misfit, 1L, 1L, context, events);
		check("a planned zone that does not suit its level is dropped", "Near Woods".equals(misfit.getZone()) && events.stream().anyMatch(e -> e.text().equals("Its planned move to Beyond is off: it no longer suits its level")));
	}

	private static void testErrandPosition() throws Exception
	{
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 0L, 0L, 0.0, 0, 1000L, 2500.0);
		final ZoneCatalog.Town alpha = catalog().town("Alpha");
		final Point start = new Point(0, -1000, 0);
		// 1100 units to the grocer at (0, 100): 11 s walking, then a 10 s stop, then 1.4 s on to the gatekeeper.
		check("starts where it arrived", ColdLife.errandPosition(alpha, start, 0L, 0L, travel).equals(start));
		check("walks toward the grocer", ColdLife.errandPosition(alpha, start, 0L, 5_500L, travel).equals(new Point(0, -450, 0)));
		check("stops at the grocer", ColdLife.errandPosition(alpha, start, 0L, 15_000L, travel).equals(new Point(0, 100, 0)));
		check("ends by the gatekeeper", ColdLife.errandPosition(alpha, start, 0L, 60_000L, travel).equals(new Point(100, 0, 0)));

		final ColdLife.Context context = context(0);
		final ColdBot bot = bot(15, "Near Woods", 20_000L, 0L, 1L, 5000);
		final List<DecisionLog.Event> events = new ArrayList<>();
		ColdLife.advance(bot, 0L, 0L, context, events);
		ColdLife.advance(bot, 20_000L, 20_000L, context, events);
		ColdLife.advance(bot, 25_000L, 5_000L, context, events);
		check("a cold bot in town is at the grocer, not the arrival point", (bot.getX() == 0) && (bot.getY() == 100) && ColdLife.IN_TOWN.equals(bot.getActivity()));
	}

	private static void testStarterZone() throws Exception
	{
		final ColdBot human = new ColdBot();
		human.setRace("Human");
		human.setLevel(1);
		check("a new human starts in its newbie grounds", ColdLife.adoptStartingZone(human, catalog()) && "Newbie Field".equals(human.getZone()));
		final ColdBot elf = new ColdBot();
		elf.setRace("Elf");
		elf.setLevel(1);
		check("no starter zone for a race without one", !ColdLife.adoptStartingZone(elf, catalog()) && (elf.getZone() == null));
		check("hunting counts only while hunting", ColdLife.isHunting(null) && ColdLife.isHunting(ColdLife.HUNTING) && !ColdLife.isHunting(ColdLife.RESTING) && !ColdLife.isHunting(ColdLife.DEAD) && !ColdLife.isHunting(ColdLife.IN_TOWN));
		check("shipped travel defaults", TravelConfig.defaults().enabled() && (TravelConfig.defaults().escapeStock() == 2) && (TravelConfig.defaults().potionStock() == 30));
	}

	private static final DropYield.Items ITEMS = new DropYield.Items()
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

	private static boolean near(double value, double expected)
	{
		return Math.abs(value - expected) < 1e-6;
	}

	private static final long HOUR = 3_600_000L;

	private static final String MERCHANT_XML = "<zones>" //
		+ "<town name=\"Giran\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/><route town=\"Gludio\" fee=\"1000\"/></town>" //
		+ "<town name=\"Gludio\" x=\"100000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"3\" x=\"100100\" y=\"0\" z=\"0\"/><grocer npcId=\"4\" x=\"100000\" y=\"100\" z=\"0\"/><route town=\"Giran\" fee=\"1000\"/></town>" //
		+ "<zone name=\"Hunt\" minLevel=\"15\" maxLevel=\"50\"><teleport town=\"Giran\" x=\"5000\" y=\"0\" z=\"0\" fee=\"500\"/><teleport town=\"Gludio\" x=\"105000\" y=\"0\" z=\"0\" fee=\"500\"/><spot x=\"5200\" y=\"0\" z=\"0\"/></zone>" //
		+ "<zone name=\"Devil's Isle\" minLevel=\"43\" maxLevel=\"48\"><teleport town=\"Giran\" x=\"43408\" y=\"206881\" z=\"-3752\" fee=\"5700\"/><spot x=\"44926\" y=\"206189\" z=\"-3711\"/></zone>" //
		+ "</zones>";

	private static void testMerchant() throws Exception
	{
		final ShotCrafting.Prices prices = ShotCrafting.Prices.standard();
		final ShotCrafting.Recipe ssD = ShotCrafting.byShot(1463);
		final ShotCrafting.Recipe ssC = ShotCrafting.byShot(1464);
		final ShotCrafting.Recipe bspsD = ShotCrafting.byShot(3948);
		final ShotCrafting.Recipe bspsC = ShotCrafting.byShot(3949);
		check("a craft costs its ore plus its crystals", (ShotCrafting.craftCost(ssD, prices) == 1421L) && (ShotCrafting.craftCost(ssC, prices) == 6924L) && (ShotCrafting.craftCost(bspsD, prices) == 4712L) && (ShotCrafting.craftCost(bspsC, prices) == 18798L));
		check("a shot costs 9.1, 14.5, 47.1 and 94.0", Math.abs(ShotCrafting.unitCost(ssD, prices) - 9.109) < 0.01 && Math.abs(ShotCrafting.unitCost(ssC, prices) - 14.546) < 0.01 && Math.abs(ShotCrafting.unitCost(bspsD, prices) - 47.12) < 0.01 && Math.abs(ShotCrafting.unitCost(bspsC, prices) - 93.99) < 0.01);
		check("it never sells below cost plus 1 adena", (ShotCrafting.floorPrice(ssD, prices) == 11L) && (ShotCrafting.floorPrice(ssC, prices) == 16L) && (ShotCrafting.floorPrice(bspsD, prices) == 49L) && (ShotCrafting.floorPrice(bspsC, prices) == 95L));
		check("D shots sell in Gludio, C shots in Giran", "Gludio".equals(ssD.saleTown()) && "Gludio".equals(bspsD.saleTown()) && "Giran".equals(ssC.saleTown()) && "Giran".equals(bspsC.saleTown()));

		final int all = ShotCrafting.bit(ssD) | ShotCrafting.bit(ssC) | ShotCrafting.bit(bspsD) | ShotCrafting.bit(bspsC);
		final Map<Integer, Double> wanted = Map.of(1463, 1000.0, 1464, 500.0, 3948, 100.0, 3949, 50.0);
		final MerchantPlanner.Plan plan = MerchantPlanner.decide(all, 45, wanted, Map.of(), 2.0, 100L, 10_000_000L, prices);
		check("D demand is covered before C", plan.recipe() == ssD);
		check("a batch covers the hours of demand it keeps", (plan.crafts() == 13L) && (plan.shots() == 2028L) && (plan.cost() == 13L * 1421L));
		check("shots already on sale count against the gap", MerchantPlanner.decide(ssD == null ? 0 : ShotCrafting.bit(ssD), 45, wanted, Map.of(1463, 1900L), 2.0, 100L, 10_000_000L, prices).crafts() == 1L);
		check("with D covered it turns to C", MerchantPlanner.decide(all, 45, wanted, Map.of(1463, 5000L, 3948, 5000L), 2.0, 100L, 10_000_000L, prices).recipe() == ssC);
		check("and nothing when all is covered", MerchantPlanner.decide(all, 45, wanted, Map.of(1463, 5000L, 3948, 5000L, 1464, 5000L, 3949, 5000L), 2.0, 100L, 10_000_000L, prices) == null);
		check("below level 40 it makes no C shots", MerchantPlanner.decide(ShotCrafting.bit(ssC), 39, wanted, Map.of(), 2.0, 100L, 10_000_000L, prices) == null);
		check("it crafts what its budget pays for", MerchantPlanner.decide(all, 45, wanted, Map.of(), 2.0, 100L, 3000L, prices).crafts() == 2L);
		check("a trip makes at most its crafts cap", MerchantPlanner.decide(all, 45, Map.of(1463, 1_000_000.0), Map.of(), 2.0, 100L, 100_000_000L, prices).crafts() == 100L);
		check("it learns the recipe hunters want most that its level allows", MerchantPlanner.recipeToLearn(0, 25, wanted) == ssD);
		// B to S: the same plumbing, Giran's shop, and the lowest grade's demand first.
		final ShotCrafting.Recipe ssB = ShotCrafting.byShot(1465);
		final ShotCrafting.Recipe bspsS = ShotCrafting.byShot(3952);
		check("B to S shot recipes are crafted too, sold in Giran", (ssB != null) && (bspsS != null) && (ShotCrafting.byShot(1467) != null) && "Giran".equals(ssB.saleTown()) && (ssB.minLevel() == ShotCrafting.B_LEVEL) && (ShotCrafting.craftCost(ssB, prices) == ((54L * 275L) + 6382L)) && (ShotCrafting.craftCost(bspsS, prices) == ((50L * 440L) + (2L * 22000L))));
		final int upToB = all | ShotCrafting.bit(ssB);
		final Map<Integer, Double> wantedB = Map.of(1464, 500.0, 1465, 500.0);
		check("C demand is covered before B", MerchantPlanner.decide(upToB, 52, wantedB, Map.of(), 2.0, 100L, 10_000_000L, prices).recipe() == ssC);
		final MerchantPlanner.Plan bPlan = MerchantPlanner.decide(upToB, 52, wantedB, Map.of(1464, 5000L), 2.0, 100L, 10_000_000L, prices);
		check("with C covered it makes B shots from B crystals", (bPlan != null) && (bPlan.recipe() == ssB) && (bPlan.crystalItem() == Crystallizer.Yield.crystalItem(3)));
		check("below Create Item 6 it makes no B shots", MerchantPlanner.decide(ShotCrafting.bit(ssB), ShotCrafting.B_LEVEL - 1, wantedB, Map.of(), 2.0, 100L, 10_000_000L, prices) == null);
		check("a recipe it knows is not learned again", MerchantPlanner.recipeToLearn(ShotCrafting.bit(ssD), 25, wanted) == bspsD);
		check("C recipes wait for level 40", MerchantPlanner.recipeToLearn(ShotCrafting.bit(ssD) | ShotCrafting.bit(bspsD), 39, wanted) == null);

		check("an empty shop asks the full markup over the floor", MerchantPlanner.price(11L, 0L, 2000.0, 0.5) == 17L);
		check("the price falls as the shop fills", MerchantPlanner.price(11L, 1000L, 2000.0, 0.5) == 14L);
		check("a shop with enough for the demand sells at the floor", (MerchantPlanner.price(11L, 2000L, 2000.0, 0.5) == 11L) && (MerchantPlanner.price(11L, 9000L, 2000.0, 0.5) == 11L));
		check("with no demand it is the floor too", MerchantPlanner.price(11L, 0L, 0.0, 0.5) == 11L);

		// The trip: buys its materials in Giran, sits on the isle, reads a scroll, sells in Gludio.
		final ZoneCatalog catalog = ZoneCatalog.parse(MERCHANT_XML);
		final List<String> listed = new ArrayList<>();
		final Set<Integer> bought = new HashSet<>();
		final Map<String, Long> shotStock = new HashMap<>();
		final List<String> sold = new ArrayList<>();
		final List<Integer> recipeWants = new ArrayList<>();
		final ColdLife.Workshop workshop = new ColdLife.Workshop()
		{
			@Override
			public ShotCrafting.Prices prices()
			{
				return ShotCrafting.Prices.standard();
			}

			@Override
			public Map<Integer, Double> wanted()
			{
				return Map.of(1463, 1000.0);
			}

			@Override
			public long onSale(String town, int shotItemId)
			{
				return shotStock.getOrDefault(town + ":" + shotItemId, 0L);
			}

			@Override
			public int shotFor(ColdBot bot)
			{
				return (bot.getLevel() >= 50) ? 1464 : 1463;
			}

			@Override
			public long buyBack(int shotItemId, long count)
			{
				if ((shotItemId != 1463) && (shotItemId != 1464))
				{
					return -1L;
				}
				shotStock.merge("Gludio:" + shotItemId, count, Long::sum);
				return count * 14L;
			}

			@Override
			public long shotPrice(String town, int shotItemId)
			{
				return 14L;
			}

			@Override
			public boolean buyShots(String town, int shotItemId, long count, long unitPrice)
			{
				final long held = shotStock.getOrDefault(town + ":" + shotItemId, 0L);
				if (held < count)
				{
					return false;
				}
				shotStock.put(town + ":" + shotItemId, held - count);
				sold.add(town + ":" + shotItemId + ":" + count + ":" + unitPrice);
				return true;
			}

			@Override
			public String recipeTown(int recipeItemId, String preferred)
			{
				return (recipeItemId == 1804) && !bought.contains(1804) ? "Giran" : null;
			}

			@Override
			public boolean wantRecipe(ColdBot crafter, String town, int recipeItemId, long now)
			{
				return recipeWants.add(recipeItemId);
			}

			@Override
			public long recipePrice(int recipeItemId)
			{
				return 5000L;
			}

			@Override
			public boolean buyRecipe(String town, int recipeItemId, long price)
			{
				return bought.add(recipeItemId);
			}

			@Override
			public void list(String town, long owner, int shotItemId, long count)
			{
				listed.add(town + ":" + owner + ":" + shotItemId + ":" + count);
				shotStock.merge(town + ":" + shotItemId, count, Long::sum); // what she lists is on sale, so the demand is covered
			}

			@Override
			public long craftMs()
			{
				return 30 * 60_000L;
			}

			@Override
			public double hoursOfStock()
			{
				return 2.0;
			}

			@Override
			public long maxCrafts()
			{
				return 100L;
			}
		};
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0, 6.0, 40);
		final ColdLife.Context context = new ColdLife.Context(catalog, supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, null, null, null, null, workshop);
		final ColdBot merchant = bot(25, "Hunt", 100_000L, 10L, 2L, 0);
		merchant.setClassId(56);
		merchant.setName("Sateya");
		merchant.setTown("Giran");
		merchant.setActivity(ColdLife.IN_TOWN);
		merchant.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> log = new ArrayList<>();
		long now = runUntil(merchant, 1L, context, log, b -> ColdLife.CRAFTING.equals(b.getActivity()));
		check("Sateya changes class to Artisan, whatever its id", (ClassPath.next(53, 1L, "Sateya") == 56) && (ClassPath.next(53, 1L, "Other") != -1));
		check("it learned the recipe from the town's stock", (merchant.getRecipes() & ShotCrafting.bit(ssD)) != 0);
		check("it carries the shots it will craft to Gludio", (merchant.getCarryItem() == 1463) && (merchant.getCarryCount() == 2028L) && "Gludio".equals(merchant.getCarryTown()));
		check("it sits on Devil's Isle for the half hour", ColdLife.CRAFTING.equals(merchant.getActivity()) && (merchant.getLeg().durationMs() == 30 * 60_000L) && (merchant.getX() == 43408));
		check("the gatekeeper to the isle is free at its level", merchant.getAdena() <= (100_000L - 5000L - 18_473L));
		final long escapes = merchant.getEscapes();
		now = runUntil(merchant, now, context, log, b -> ColdLife.DELIVERING.equals(b.getActivity()));
		check("it read a Scroll of Escape to leave", merchant.getEscapes() == (escapes - 1L));
		check("it heads to Gludio to sell", "Gludio".equals(merchant.getTown()) && listed.isEmpty());
		runUntil(merchant, now, context, log, b -> !ColdLife.DELIVERING.equals(b.getActivity()));
		check("the shots go on sale in Gludio under its id", listed.equals(List.of("Gludio:1:1463:2028")) && (merchant.getCarryCount() == 0L));
		check("then it goes back to hunting", ColdLife.TO_ZONE.equals(merchant.getActivity()));
		check("a recipe in a town's stock is bought, not posted as a want", recipeWants.isEmpty());

		// FPC-444: a shot crafter that lacks a recipe no town's stock holds posts it on the wanted list for the hunters.
		merchant.setRecipes(0);
		merchant.setTown("Giran");
		merchant.setActivity(ColdLife.IN_TOWN);
		merchant.setLeg(TravelLeg.stay(new Point(0, 0, 0), now, 0L));
		runUntil(merchant, now, context, log, b -> !recipeWants.isEmpty());
		check("a recipe no town holds is posted as a want (FPC-444)", recipeWants.contains(1804) && ((merchant.getRecipes() & ShotCrafting.bit(ssD)) == 0));

		// The craft goal: a Merchant who knows her recipes and is well supplied still goes to town when the hunters want
		// shots nobody has on sale. (Before this goal she kept hunting forever: she only crafted when she was in town for
		// something else.)
		shotStock.clear(); // the earlier trip's shots are gone
		listed.clear();
		final ColdBot idle = bot(25, "Hunt", 100_000L, 1_000_000L, 5L, 5200);
		idle.setClassId(56);
		idle.setName("Sateya");
		idle.setRecipes(ShotCrafting.bit(ssD));
		idle.setSoulshots(10_000_000L);
		idle.setGearTier(9);
		final List<DecisionLog.Event> idleLog = new ArrayList<>();
		boolean crafted = false;
		boolean back = false;
		int cycles = 0;
		for (int hour = 1; hour <= 12; hour++)
		{
			ColdLife.advance(idle, hour * 3_600_000L, 3_600_000L, context, idleLog);
			crafted |= ColdLife.CRAFTING.equals(idle.getActivity()) || ColdLife.DELIVERING.equals(idle.getActivity());
			back |= crafted && ColdLife.HUNTING.equals(idle.getActivity());
		}
		for (DecisionLog.Event e : idleLog)
		{
			cycles += e.text().startsWith("Decided to go to town: Hunters want") ? 1 : 0;
		}
		check("an idle, well-supplied Merchant goes to town to craft what the hunters want", crafted && (idle.getRecipes() != 0));
		check("she crafts once: shots on sale cover the demand, so she does not loop", (cycles == 1) && listed.contains("Gludio:" + idle.getId() + ":1463:2028"));
		check("and then she is back hunting", back && ColdLife.HUNTING.equals(idle.getActivity()) && "Hunt".equals(idle.getZone()));

		// Blockers: nothing worth crafting, no money, no scroll for the isle, goods still to sell, or not the Merchant.
		shotStock.clear();
		final ColdBot poor = bot(25, "Hunt", 300L, 1_000_000L, 5L, 5200);
		poor.setClassId(56);
		poor.setName("Sateya");
		poor.setRecipes(ShotCrafting.bit(ssD));
		poor.setSoulshots(10_000_000L);
		poor.setGearTier(9);
		final List<DecisionLog.Event> poorLog = new ArrayList<>();
		ColdLife.advance(poor, 3_600_000L, 3_600_000L, context, poorLog);
		check("with no money to craft with she keeps hunting", ColdLife.HUNTING.equals(poor.getActivity()) && (poor.getTown() == null));

		shotStock.clear();
		final ColdBot noRecipe = bot(25, "Hunt", 100_000L, 1_000_000L, 5L, 5200);
		noRecipe.setClassId(56);
		noRecipe.setName("Sateya");
		noRecipe.setSoulshots(10_000_000L);
		noRecipe.setGearTier(9);
		bought.add(1804); // the town no longer stocks the recipe she lacks
		ColdLife.advance(noRecipe, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("with no recipe and none in stock she keeps hunting", ColdLife.HUNTING.equals(noRecipe.getActivity()) && (noRecipe.getTown() == null));
		bought.remove(1804);

		shotStock.clear();
		final ColdBot noScroll = bot(25, "Hunt", 100_000L, 1_000_000L, 0L, 5200);
		noScroll.setClassId(56);
		noScroll.setName("Sateya");
		noScroll.setRecipes(ShotCrafting.bit(ssD));
		noScroll.setSoulshots(10_000_000L);
		noScroll.setGearTier(9);
		final List<DecisionLog.Event> noScrollLog = new ArrayList<>();
		ColdLife.advance(noScroll, 3_600_000L, 3_600_000L, context, noScrollLog);
		check("without a Scroll of Escape for the isle the craft errand is blocked (and logged as such)", ColdLife.HUNTING.equals(noScroll.getActivity()) && (noScroll.getTown() == null));

		shotStock.clear();
		final ColdBot carrying = bot(25, "Hunt", 100_000L, 1_000_000L, 5L, 5200);
		carrying.setClassId(56);
		carrying.setName("Sateya");
		carrying.setRecipes(ShotCrafting.bit(ssD));
		carrying.setSoulshots(10_000_000L);
		carrying.setGearTier(9);
		carrying.setCarry(1463, 100L, "Gludio");
		ColdLife.advance(carrying, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("with unsold goods in her bag she keeps hunting", ColdLife.HUNTING.equals(carrying.getActivity()) && (carrying.getTown() == null));

		shotStock.clear();
		final ColdBot artisan = bot(25, "Hunt", 100_000L, 1_000_000L, 5L, 5200);
		artisan.setClassId(56);
		artisan.setRecipes(ShotCrafting.bit(ssD));
		artisan.setSoulshots(10_000_000L);
		artisan.setGearTier(9);
		ColdLife.advance(artisan, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("an Artisan that is not Sateya never gets a craft errand", ColdLife.HUNTING.equals(artisan.getActivity()) && (artisan.getTown() == null));

		shotStock.clear();
		final ColdBot control = bot(25, "Hunt", 100_000L, 1_000_000L, 5L, 5200);
		control.setClassId(56);
		control.setName("Sateya");
		control.setRecipes(ShotCrafting.bit(ssD));
		control.setSoulshots(10_000_000L);
		control.setGearTier(9);
		ColdLife.advance(control, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("the control Merchant with the same stock, money and scrolls does set off", ColdLife.CRAFTING.equals(control.getActivity()) || (control.getTown() != null));

		// Priorities: supplies and gear first, then her business, then the trainer.
		final SupplyPlanner.Prices bookPrices = prices();
		final GoalPlanner.View base = new GoalPlanner.View(25, 100_000L, 1_000_000L, 10_000_000L, 5L, 9, true, "Hunt", 15, 50, null, null, null, "new skills", null, null, null, null, "shots", null);
		check("craft beats the trainer", "craft".equals(GoalPlanner.plan(base, bookPrices, supply(), false).chosen().key()));
		final GoalPlanner.View gear = new GoalPlanner.View(25, 100_000L, 1_000_000L, 10_000_000L, 5L, 9, true, "Hunt", 15, 50, null, null, null, "new skills", null, "better gloves", null, "gloves", "shots", null);
		check("gear beats craft", "gloves".equals(GoalPlanner.plan(gear, bookPrices, supply(), false).chosen().key()));
		final GoalPlanner.View dry = new GoalPlanner.View(25, 100_000L, 0L, 10_000_000L, 5L, 9, true, "Hunt", 15, 50, null, null, null, "new skills", null, null, null, null, "shots", null);
		check("no potions beats craft", "potions".equals(GoalPlanner.plan(dry, bookPrices, supply(), false).chosen().key()));
		final GoalPlanner.View blocked = new GoalPlanner.View(25, 100_000L, 1_000_000L, 10_000_000L, 5L, 9, true, "Hunt", 15, 50, null, null, null, "new skills", null, null, null, null, "shots", "no scroll");
		check("a blocked craft errand is passed over for the trainer", "skills".equals(GoalPlanner.plan(blocked, bookPrices, supply(), false).chosen().key()));

		final ColdBot warrior = bot(25, "Hunt", 100_000L, 10L, 2L, 0);
		warrior.setClassId(56); // an Artisan too, but not the Merchant
		warrior.setTown("Giran");
		warrior.setActivity(ColdLife.IN_TOWN);
		warrior.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		runUntil(warrior, 1L, context, new ArrayList<>(), b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("an Artisan that is not Sateya does not craft", !ColdLife.CRAFTING.equals(warrior.getActivity()) && (warrior.getRecipes() == 0));

		// Nobody else takes the Merchant's decisions: a bot named Sateya that is not yet an Artisan does not craft either,
		// and a bot with another name never changes into an Artisan by her rule.
		final ColdBot girl = bot(12, "Hunt", 100_000L, 10L, 2L, 0);
		girl.setName("Sateya");
		girl.setClassId(53);
		girl.setTown("Giran");
		girl.setActivity(ColdLife.IN_TOWN);
		girl.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		runUntil(girl, 1L, context, new ArrayList<>(), b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("Sateya as a young Dwarven Fighter keeps hunting", !ColdLife.CRAFTING.equals(girl.getActivity()) && (girl.getRecipes() == 0));
		int artisans = 0;
		for (long id = 1; id <= 200; id++)
		{
			artisans += (ClassPath.next(53, id, "Dwarf" + id) == 56) ? 1 : 0;
		}
		check("other dwarves still pick their class by id, so not all become Artisans", (artisans > 0) && (artisans < 200));
		check("the Merchant's class path is Artisan then Warsmith", (ClassPath.next(56, 1L, "Sateya") == 57));
		// FPC-469: with a population running, its dwarves split half and half by birth order, the first an Artisan.
		check("by birth order the dwarves take Artisan and Scavenger in turn", (ClassPath.dwarfLineByRank(0) == 56) && (ClassPath.dwarfLineByRank(1) == 54) && (ClassPath.dwarfLineByRank(2) == 56));
		ClassPath.setDwarfLine(id -> (id == 3L) ? 56 : (id == 4L) ? 54 : -1);
		check("the population's split decides a Dwarven Fighter's line and its gear class", (ClassPath.next(53, 3L, "Dwarf3") == 56) && (ClassPath.next(53, 4L, "Dwarf4") == 54) && (ClassPath.gearClass(53, 3L) == ClassPath.gearClass(56, 3L)));
		check("Sateya stays an Artisan, and other classes are untouched", (ClassPath.next(53, 4L, "Sateya") == 56) && (ClassPath.next(0, 4L, "Someone") == ClassPath.next(0, 4L)));
		ClassPath.setDwarfLine(null);
		check("without a population the per-bot pick is back", ClassPath.next(53, 3L, "Dwarf3") == ClassPath.next(53, 3L));

		// The Merchant is a Warsmith between levels 40 and 76 and must still craft there.
		check("Artisan, Warsmith and Maestro all craft", ColdLife.isCrafter(56) && ColdLife.isCrafter(57) && ColdLife.isCrafter(118) && !ColdLife.isCrafter(53) && !ColdLife.isCrafter(58));
		final ColdBot smith = bot(45, "Hunt", 100_000L, 10L, 2L, 0);
		smith.setClassId(57);
		smith.setRecipes(ShotCrafting.bit(ssD));
		smith.setName("Sateya");
		smith.setTown("Giran");
		smith.setActivity(ColdLife.IN_TOWN);
		smith.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		runUntil(smith, 1L, context, new ArrayList<>(), b -> ColdLife.CRAFTING.equals(b.getActivity()));
		check("as a Warsmith the Merchant still goes to craft", ColdLife.CRAFTING.equals(smith.getActivity()) && (smith.getCarryCount() > 0L));

		// A hunter that fires D shots buys them only from the shop in Gludio: it goes there, and the shots leave the stock.
		final ColdBot hunter = bot(25, "Hunt", 100_000L, 10L, 2L, 0);
		hunter.setSoulshots(0L);
		hunter.setTown("Giran");
		hunter.setActivity(ColdLife.IN_TOWN);
		hunter.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> hunterLog = new ArrayList<>();
		runUntil(hunter, 1L, context, hunterLog, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("with the shop empty it does not travel for shots and buys none from the grocer", ColdLife.TO_ZONE.equals(hunter.getActivity()) && (hunter.getSoulshots() == 0L) && sold.isEmpty());
		shotStock.put("Gludio:1463", 5000L);
		hunter.setTown("Giran");
		hunter.setActivity(ColdLife.IN_TOWN);
		hunter.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		runUntil(hunter, 1L, context, hunterLog, b -> "Gludio".equals(b.getTown()) && !ColdLife.TO_TOWN.equals(b.getActivity()) && !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("with shots in the Gludio shop it goes there and buys them", (hunter.getSoulshots() > 0L) && (sold.size() == 1) && sold.get(0).startsWith("Gludio:1463:") && sold.get(0).endsWith(":14"));
		check("the shots left the stock", shotStock.get("Gludio:1463") == (5000L - hunter.getSoulshots()));
		check("and they cost the shop price", hunter.getAdena() <= (100_000L - (hunter.getSoulshots() * 14L)));

		// Old shots are sold to the vendor once the shots a bot fires change.
		final ColdBot upgrader = bot(25, "Hunt", 10_000L, 10L, 2L, 0);
		upgrader.setSoulshots(3000L);
		upgrader.setShotItem(1835);
		upgrader.setTown("Giran");
		upgrader.setActivity(ColdLife.IN_TOWN);
		upgrader.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> upLog = new ArrayList<>();
		runUntil(upgrader, 1L, context, upLog, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("its old shots are sold when the shots it fires change", upLog.stream().anyMatch(e -> e.text().startsWith("Sold its 3,000 old shots (item 1835)")) && (upgrader.getShotItem() == 1463));
		final ColdBot steady = bot(25, "Hunt", 10_000L, 10L, 2L, 0);
		steady.setSoulshots(3000L);
		steady.setShotItem(1463);
		steady.setTown("Giran");
		steady.setActivity(ColdLife.IN_TOWN);
		steady.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> steadyLog = new ArrayList<>();
		runUntil(steady, 1L, context, steadyLog, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("shots of the grade it fires are kept", steadyLog.stream().noneMatch(e -> e.text().startsWith("Sold its")) && (steady.getSoulshots() >= 3000L));

		// Outgrown D shots go back onto the shop's shelf and the bot is paid the shop price.
		shotStock.clear();
		final ColdBot grown = bot(50, "Hunt", 10_000L, 10L, 2L, 0);
		grown.setSoulshots(1000L);
		grown.setShotItem(1463);
		grown.setTown("Giran");
		grown.setActivity(ColdLife.IN_TOWN);
		grown.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> grownLog = new ArrayList<>();
		runUntil(grown, 1L, context, grownLog, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("outgrown D shots go back to the shop", grownLog.stream().anyMatch(e -> e.text().startsWith("Sold its 1,000 old shots (item 1463) back to the shop in Gludio for 14,000 adena")) && (shotStock.getOrDefault("Gludio:1463", 0L) == 1000L) && (grown.getShotItem() == 1464));
		check("the bot is paid what the shop charges", grown.getAdena() >= 10_000L);

		// Above the free-teleport level the Merchant still pays no fee between towns (alt and warehouse), only the isle.
		shotStock.clear();
		final ColdBot rich = bot(45, "Hunt", 100_000L, 10L, 2L, 0);
		rich.setClassId(118);
		rich.setName("Sateya");
		rich.setRecipes(ShotCrafting.bit(ssD));
		bought.clear();
		rich.setTown("Gludio");
		rich.setActivity(ColdLife.IN_TOWN);
		rich.setLeg(TravelLeg.stay(new Point(100_000, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> richLog = new ArrayList<>();
		runUntil(rich, 1L, context, richLog, b -> ColdLife.CRAFTING.equals(b.getActivity()));
		check("it went to Giran for the materials at no gatekeeper cost", richLog.stream().anyMatch(e -> e.text().contains("Goes to Giran") && e.text().contains("gatekeeper 0 adena")));
		check("only the gatekeeper to the isle was paid", ColdLife.CRAFTING.equals(rich.getActivity()) && (rich.getAdena() >= (100_000L - 18_473L - 5_700L - 2_000L)));

		check("Sateriok goes Fighter, Warrior, Gladiator, Duelist", (ClassPath.next(0, 7L, "aiSateriok") == 1) && (ClassPath.next(1, 7L, "aiSateriok") == 2) && (ClassPath.next(2, 7L, "aiSateriok") == 88));
		check("SonOfZion's Mystic goes Cleric, Bishop", (ClassPath.next(10, 5L, "aiSonOfZion") == 15) && (ClassPath.next(15, 5L, "aiSonOfZion") == 16));
		check("and his Orc Fighter goes Raider, Destroyer, Titan's line", (ClassPath.next(44, 5L, "aiSonOfZion") == 45) && (ClassPath.next(45, 5L, "aiSonOfZion") == 46));
		int mystics = 0;
		final Random coin = new Random(11);
		for (int draw = 0; draw < 200; draw++)
		{
			mystics += (ColdSeedPlan.zion(coin).classId() == 10) ? 1 : 0;
		}
		check("SonOfZion is a Mystic about half the time and an Orc Fighter the rest", (mystics > 60) && (mystics < 140));
		check("the named bots earn 30% more while two or more levels below the top", (ColdSeedPlan.expBonus("aiTeras", 30, 40) == 1.3) && (ColdSeedPlan.expBonus("aiSateriok", 37, 40) == 1.3) && (ColdSeedPlan.expBonus("aiSonOfZion", 1, 80) == 1.3));
		check("within a level of the top they earn the plain rate", (ColdSeedPlan.expBonus("aiTeras", 39, 40) == 1.0) && (ColdSeedPlan.expBonus("aiTeras", 40, 40) == 1.0) && (ColdSeedPlan.expBonus("aiSateriok", 41, 40) == 1.0));
		check("nobody else gets it", (ColdSeedPlan.expBonus("Sateya", 10, 60) == 1.0) && (ColdSeedPlan.expBonus("Tester", 10, 60) == 1.0));
		check("the named bots wear their titles", "Dev God".equals(ColdSeedPlan.titleOf("aiSateriok")) && "Bot Torturer".equals(ColdSeedPlan.titleOf("aiSonOfZion")) && "Administrator".equals(ColdSeedPlan.titleOf("aiTeras")) && "The Merchant".equals(ColdSeedPlan.titleOf("Sateya")) && (ColdSeedPlan.titleOf("Tester") == null));
		check("the named bots carry their titles", "The Admin".equals(ColdSeedPlan.title("aiTeras")) && "Bot Torturer".equals(ColdSeedPlan.title("aiSonOfZion")) && "Dev God".equals(ColdSeedPlan.title("aiSateriok")) && "The Merchant".equals(ColdSeedPlan.title("Sateya")) && (ColdSeedPlan.title("Other") == null));
		final ColdSeedPlan.SeedSpec teras = ColdSeedPlan.teras();
		check("Teras is born a Dwarven Fighter", "aiTeras".equals(teras.name()) && "Dwarf".equals(teras.race()) && (teras.classId() == 53));
		check("and grows up to be a spoiler: Scavenger, Bounty Hunter, Fortune Seeker", (ClassPath.next(53, 9L, "aiTeras") == 54) && (ClassPath.next(54, 9L, "aiTeras") == 55) && (ClassPath.next(55, 9L, "aiTeras") == 117) && LivingSupplies.isSpoiler(117));

		final ColdBot saved = new ColdBot();
		saved.setStatsJson(merchant.getStatsJson());
		merchant.setCarry(1463, 500L, "Gludio");
		merchant.setRecipes(5);
		saved.setStatsJson(merchant.getStatsJson());
		check("its recipes and the shots it carries are saved", (saved.getRecipes() == 5) && (saved.getCarryItem() == 1463) && (saved.getCarryCount() == 500L) && "Gludio".equals(saved.getCarryTown()));
	}

	/** Cold sim 4.0 raid parts: burst/steady phases, where a burst ends, self buff uptime, the boss skill cycle, the tank's potions. */
	private static void testRaidPhases()
	{
		final RaidPlanner.Phase phase = new RaidPlanner.Phase(60.0, 100.0, 40.0);
		check("phase: the burst rate until the burst ends", Math.abs(phase.upTo(30.0) - 3000.0) < 1e-9);
		check("phase: the steady rate after it", Math.abs(phase.upTo(100.0) - (6000.0 + 1600.0)) < 1e-9);
		check("phase: time to an amount inside and past the burst", (Math.abs(phase.timeTo(3000.0) - 30.0) < 1e-9) && (Math.abs(phase.timeTo(7600.0) - 100.0) < 1e-9));
		check("phase: a flat rate never changes", Math.abs(RaidPlanner.Phase.flat(5.0).upTo(1000.0) - 5000.0) < 1e-9);
		check("phase: no steady rate never reaches past the burst", Double.isInfinite(new RaidPlanner.Phase(10.0, 1.0, 0.0).timeTo(11.0)));
		// A member whose shots run out at 80 s: shot phase to 80 s, then the plain phase's rate from 80 s on (its burst already spent by the clock).
		final RaidPlanner.Phase shot = new RaidPlanner.Phase(60.0, 200.0, 80.0);
		final RaidPlanner.Phase plain = new RaidPlanner.Phase(60.0, 100.0, 40.0);
		final RaidPlanner.Member member = new RaidPlanner.Member(1, RaidPlanner.Seat.DAMAGE, 150.0, 1000.0, 100.0, 0.0, 1.0, 75.0, 80.0, 0.0, 0.0, shot, plain);
		check("phases: shot burst, shot steady, then plain steady", Math.abs(member.damageIn(100.0) - ((200.0 * 60.0) + (80.0 * 20.0) + (40.0 * 20.0))) < 1e-9);
		check("phases: shots that run out inside the burst hand over to the plain burst", Math.abs(new RaidPlanner.Member(1, RaidPlanner.Seat.DAMAGE, 150.0, 1000.0, 100.0, 0.0, 1.0, 75.0, 30.0, 0.0, 0.0, shot, plain).damageIn(60.0) - ((200.0 * 30.0) + (100.0 * 30.0))) < 1e-9);
		check("phases: the average over a fight is its damage over its time", Math.abs(member.dpsOver(100.0) - (member.damageIn(100.0) / 100.0)) < 1e-9);
		check("phases: a flat member keeps its old damage", Math.abs(new RaidPlanner.Member(1, RaidPlanner.Seat.DAMAGE, 150.0, 1000.0, 100.0, 0.0, 1.0, 75.0, 80.0, 0.0, 0.0).damageIn(100.0) - ((150.0 * 80.0) + (75.0 * 20.0))) < 1e-9);
		// A planned fight with phases ends later than one at the burst rate and sooner than one at the steady rate.
		final RaidPlanner.Params params = RaidPlanner.Params.defaults();
		final RaidPlanner.Boss boss = new RaidPlanner.Boss(1, 100_000.0, 1.0, 0.5);
		final RaidPlanner.Member tank = new RaidPlanner.Member(2, RaidPlanner.Seat.TANK, 0.0, 1_000_000.0, 1_000.0, 0.0, 1.0, 0.0, Double.POSITIVE_INFINITY, 0.0, 0.0);
		final RaidPlanner.Member dealer = new RaidPlanner.Member(3, RaidPlanner.Seat.DAMAGE, 150.0, 1000.0, 100.0, 0.0, 1.0, 150.0, Double.POSITIVE_INFINITY, 0.0, 0.0, plain, plain);
		final double kill = RaidPlanner.fight(boss, List.of(tank, dealer), params).killSeconds();
		check("phases: the planner solves the kill time on the phases (100k HP: 6000 in the burst, the rest at 40/s)", Math.abs(kill - (60.0 + ((100_000.0 - 6_000.0) / 40.0))) < 1e-3);
		// Where the burst ends.
		check("burst end: MP that never gets to the reserve never ran out", RaidPlanner.burstEnd(new double[] { 900, 800, 700, 650 }, 150, 50) == -1);
		check("burst end: the first sample within the band of the lowest MP", RaidPlanner.burstEnd(new double[] { 900, 500, 180, 160, 190, 170 }, 150, 50) == 2);
		check("burst end: no samples, no end", RaidPlanner.burstEnd(new double[0], 150, 50) == -1);
		// Self buff uptime: its reuse starts at the cast's start, so one cast every max(reuse, cast time).
		check("uptime: a buff shorter than its reuse is up its share", Math.abs(RaidPlanner.uptimeShare(30_000, 300_000, 1_500) - 0.1) < 1e-12);
		check("uptime: a buff that outlasts its reuse is kept up", RaidPlanner.uptimeShare(1_200_000, 60_000, 4_000) == 1.0);
		check("uptime: a cast longer than the reuse sets the cycle", Math.abs(RaidPlanner.uptimeShare(1_000, 500, 2_000) - 0.5) < 1e-12);
		check("cycle: max(reuse, cast), not their sum", (RaidPlanner.cycleMs(10_000, 2_000) == 10_000) && (RaidPlanner.cycleMs(1_000, 3_000) == 3_000));
		// The tank's potions: kind by kind, one a reuse, no faster than the heal's power a second.
		final double[] potions = RaidPlanner.potions(new long[] { 0, 10, 5 }, new double[] { 30, 40, 50 }, new double[] { 15, 15, 15 }, new double[] { 10, 10, 10 });
		check("potions: they last a reuse each", Math.abs(potions[1] - 150.0) < 1e-9);
		check("potions: a heal longer than the reuse gives its power a second", Math.abs(potions[0] - (((100.0 * 40.0) + (50.0 * 50.0)) / 150.0)) < 1e-9);
		check("potions: a heal shorter than the reuse is spread over it", Math.abs(RaidPlanner.potions(new long[] { 4 }, new double[] { 30 }, new double[] { 5 }, new double[] { 10 })[0] - 15.0) < 1e-9);
		check("potions drunk: the first kind first, then the next, one a reuse", java.util.Arrays.equals(RaidPlanner.drunk(new long[] { 0, 3, 5 }, new double[] { 10, 10, 10 }, 55.0), new long[] { 0, 3, 3 }));
		check("potions drunk: never more than carried", java.util.Arrays.equals(RaidPlanner.drunk(new long[] { 2 }, new double[] { 10 }, 600.0), new long[] { 2 }));
		// On 4.0 (a measured buff hook) only the planned tank's potions count; the fight names the tank.
		final RaidPlanner.Member drinker = new RaidPlanner.Member(4, RaidPlanner.Seat.TANK, 0.0, 10.0, 1.0, 0.0, 1.0, 0.0, Double.POSITIVE_INFINITY, 1_000.0, 1_000.0);
		final RaidPlanner.Boss area = new RaidPlanner.Boss(1, 100_000.0, 1.0, 0.5, List.of(new RaidPlanner.Strike(1_000.0, 1.0, true)));
		final List<RaidPlanner.Member> two = List.of(tank, drinker, dealer);
		final RaidPlanner.Team fourTeam = RaidPlanner.fight(area, two, params, (party, m) -> RaidPlanner.BuffGain.NONE);
		final RaidPlanner.Team twoTeam = RaidPlanner.fight(area, two, params);
		check("potions: the fight names its tank", fourTeam.tankId() == 2);
		// A siege saves the tank its first wave's fight picked (buffed HP x P.Def on 4.0), not the raw sturdiest tank seat.
		final RaidPlanner.Buffs drinkerBuffed = (party, m) -> (m.id() == 4) ? new RaidPlanner.BuffGain(1.0, 1_000_000.0, 1_000.0) : RaidPlanner.BuffGain.NONE;
		check("siege: the saved tank is the one the first wave's fight picked", (RaidPlanner.fightWaves(List.of(boss), two, params, new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, Map.of(), 0.0, RaidPlanner.State.WHOLE, drinkerBuffed)).tankId() == 4L) && (RaidPlanner.fightWaves(List.of(boss), two, params, -1.0, 2).tankId() == 2L));
		check("potions: on 4.0 a second tank seat's potions do not count, on 2.0 they still do", fourTeam.ratio() < twoTeam.ratio());
	}

	/** RaidPlanner's per-member buff hook (cold sim 4.0 measures each member's gain): the default is the old single multiple, a gain reaches only its own party, and the cap holds. */
	private static void testRaidBuffHook(RaidPlanner.Params params, RaidPlanner.Boss boss, List<RaidPlanner.Member> team, List<RaidPlanner.Member> big)
	{
		final RaidPlanner.Team old = RaidPlanner.fight(boss, team, params);
		final RaidPlanner.Team viaNull = RaidPlanner.fight(boss, team, params, null);
		check("buff hook: no hook gives the old result exactly", (old.killSeconds() == viaNull.killSeconds()) && (old.ratio() == viaNull.ratio()) && (old.winChance() == viaNull.winChance()));
		// A hook that hands every member the old one-party multiple (1 + the buffers' gains) gives the old fight (to rounding: per member, not on the sum).
		final RaidPlanner.Buffs oldWay = (party, member) -> new RaidPlanner.BuffGain(1.0 + party.stream().filter(m -> m.seat() == RaidPlanner.Seat.BUFFER).mapToDouble(m -> Math.max(0.0, m.buff() - 1.0)).sum(), 1.0, 1.0);
		final RaidPlanner.Team same = RaidPlanner.fight(boss, team, params, oldWay);
		check("buff hook: the old multiple through the hook gives the old fight", (Math.abs(same.killSeconds() - old.killSeconds()) < (1e-6 * old.killSeconds())) && ((same.ratio() == old.ratio()) || (Math.abs(same.ratio() - old.ratio()) < (1e-6 * old.ratio()))) && (same.winChance() == old.winChance()));
		// One dealer gets +50%: the boss's HP over the team's damage with that dealer's share raised (no minions, shots last).
		final RaidPlanner.Boss plainBoss = new RaidPlanner.Boss(1, 1_000_000.0, 1.0, 0.5);
		final RaidPlanner.Member dealer = team.stream().filter(m -> m.seat() == RaidPlanner.Seat.DAMAGE).findFirst().orElseThrow();
		final double total = team.stream().mapToDouble(RaidPlanner.Member::dps).sum();
		final double oneDealer = RaidPlanner.fight(plainBoss, team, params, (party, member) -> (member == dealer) ? new RaidPlanner.BuffGain(1.5, 1.0, 1.0) : RaidPlanner.BuffGain.NONE).killSeconds();
		check("buff hook: a per-dealer gain raises the team's damage by that dealer's share", Math.abs(oneDealer - (1_000_000.0 / (total + (0.5 * dealer.dps())))) < 1e-3);
		// 4.0's measured gains are not capped (owner decision); 2.0's buffer multiple still is.
		final RaidPlanner.Team uncapped = RaidPlanner.fight(plainBoss, team, params, (party, member) -> new RaidPlanner.BuffGain(3.0, 1.0, 1.0));
		check("buff hook: a measured damage gain past buffCap is not capped", (params.buffCap() < 3.0) && (Math.abs(uncapped.killSeconds() - (1_000_000.0 / (total * 3.0))) < 1e-3));
		final List<RaidPlanner.Member> bigBuffer = new ArrayList<>(team);
		bigBuffer.replaceAll(m -> (m.seat() == RaidPlanner.Seat.BUFFER) ? new RaidPlanner.Member(m.id(), m.seat(), m.dps(), m.hp(), m.pDef(), m.healPerSecond(), 3.0) : m);
		final double bigTotal = bigBuffer.stream().mapToDouble(RaidPlanner.Member::dps).sum();
		check("buff hook: without the hook (2.0) the buffers' multiple is still capped at buffCap", Math.abs(RaidPlanner.fight(plainBoss, bigBuffer, params).killSeconds() - (1_000_000.0 / (bigTotal * params.buffCap()))) < 1e-3);
		final int dealerAt = team.indexOf(dealer);
		final RaidPlanner.Team oneGain = RaidPlanner.fight(plainBoss, team, params, (party, member) -> (member == dealer) ? new RaidPlanner.BuffGain(1.5, 1.0, 1.0) : RaidPlanner.BuffGain.NONE);
		check("buff hook: the team keeps each member's gain, so exp splits by buffed damage", (Math.abs(oneGain.buffedDps(dealerAt) - (1.5 * dealer.dps())) < 1e-9) && (RaidPlanner.fight(plainBoss, team, params).buffedDps(dealerAt) == dealer.dps()));
		// The tank's P.Def from the hook: it lasts longer under the same boss.
		final RaidPlanner.Boss hitter = new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 6.0, false)));
		final double tankRatio = RaidPlanner.fight(hitter, team, params, (party, member) -> (member.seat() == RaidPlanner.Seat.TANK) ? new RaidPlanner.BuffGain(1.0, 1.0, 2.0) : RaidPlanner.BuffGain.NONE).ratio();
		check("buff hook: a P.Def gain on the tank makes it last longer", tankRatio > RaidPlanner.fight(hitter, team, params).ratio());
		// A command channel of two parties with a buffer only in the first: the second party's members are handed their own party, so they gain nothing.
		final List<RaidPlanner.Member> eighteen = new ArrayList<>(big.subList(0, 3)); // a tank, a healer, a buffer
		eighteen.addAll(big.subList(12, 18)); // six dealers: the first party of 9
		eighteen.add(big.get(4)); // a healer heads the second party
		eighteen.addAll(big.subList(18, 26)); // eight dealers
		final java.util.Set<String> wrongParty = new java.util.HashSet<>();
		final RaidPlanner.Buffs byParty = (party, member) ->
		{
			final int at = eighteen.indexOf(member);
			if ((party.size() != 9) || !party.equals(eighteen.subList((at / 9) * 9, ((at / 9) * 9) + 9)))
			{
				wrongParty.add(String.valueOf(member.id()));
			}
			return party.stream().anyMatch(m -> m.seat() == RaidPlanner.Seat.BUFFER) ? new RaidPlanner.BuffGain(1.5, 1.0, 1.0) : RaidPlanner.BuffGain.NONE;
		};
		final double first = eighteen.subList(0, 9).stream().mapToDouble(RaidPlanner.Member::dps).sum();
		final double second = eighteen.subList(9, 18).stream().mapToDouble(RaidPlanner.Member::dps).sum();
		final double channel = RaidPlanner.fight(plainBoss, eighteen, params, byParty).killSeconds();
		check("buff hook: each member is handed its own party of 9 in the team's order", wrongParty.isEmpty());
		check("buff hook: in a command channel a buffer's gain reaches only its own party", Math.abs(channel - (1_000_000.0 / ((1.5 * first) + second))) < 1e-3);
		final double single = RaidPlanner.fight(plainBoss, eighteen.subList(0, 9), params, byParty).killSeconds();
		check("buff hook: one party gets the whole gain", Math.abs(single - (1_000_000.0 / (1.5 * first))) < 1e-3);
		final RaidPlanner.Team slow = RaidPlanner.assemble(boss, team, params, id -> 0L, (party, member) -> new RaidPlanner.BuffGain(0.5, 1.0, 1.0));
		check("buff hook: assemble plans with the hook (halved damage: a slower fight than the same members without it)", (slow != null) && (slow.killSeconds() > RaidPlanner.fight(boss, slow.members(), params).killSeconds()));
	}

	/** The clan weight only orders the seats: a weak clan tank that cannot clear the win chance does not make the boss wait when a stronger tank can. */
	private static void testRaidClanFallback(RaidPlanner.Params params)
	{
		final RaidPlanner.Boss boss = new RaidPlanner.Boss(1, 400_000.0, 12_000.0, 0.5);
		final RaidPlanner.Member weak = new RaidPlanner.Member(1, RaidPlanner.Seat.TANK, 100.0, 5000.0, 600.0, 0.0, 1.0); // 3 x 5000 x 600 outranks 9000 x 900
		final RaidPlanner.Member strong = new RaidPlanner.Member(2, RaidPlanner.Seat.TANK, 100.0, 9000.0, 900.0, 0.0, 1.0);
		final List<RaidPlanner.Member> rest = new ArrayList<>();
		rest.add(new RaidPlanner.Member(3, RaidPlanner.Seat.HEALER, 10.0, 5000.0, 400.0, 600.0, 1.0));
		rest.add(new RaidPlanner.Member(4, RaidPlanner.Seat.BUFFER, 10.0, 5000.0, 400.0, 0.0, 1.3));
		for (int i = 0; i < 8; i++)
		{
			rest.add(new RaidPlanner.Member(10 + i, RaidPlanner.Seat.DAMAGE, 250.0 - (i * 10), 6000.0, 500.0, 0.0, 1.0));
		}
		final List<RaidPlanner.Member> weakOnly = new ArrayList<>(rest);
		weakOnly.add(weak);
		final List<RaidPlanner.Member> strongOnly = new ArrayList<>(rest);
		strongOnly.add(strong);
		final List<RaidPlanner.Member> both = new ArrayList<>(weakOnly);
		both.add(strong);
		final java.util.function.LongUnaryOperator clan = id -> ((id == 1) || ((id >= 10) && (id < 15))) ? 7L : 0L;
		final RaidPlanner.Params weighted = new RaidPlanner.Params(params.minSize(), params.maxSize(), params.minWinChance(), params.hitScale(), params.burst(), params.buffCap(), params.healSeconds(), params.maxFightSeconds(), params.skillSeconds(), 3.0);
		check("clan fallback: the weak tank alone cannot clear it", RaidPlanner.assemble(boss, weakOnly, weighted, clan) == null);
		check("clan fallback: the strong tank alone can", RaidPlanner.assemble(boss, strongOnly, weighted, clan) != null);
		final RaidPlanner.Team team = RaidPlanner.assemble(boss, both, weighted, clan);
		check("clan fallback: with both, the weighted plan fails and the plan on strength alone finds a team with the strong tank", (team != null) && team.members().contains(strong) && (team.winChance() >= params.minWinChance()));
		// Without a clan among the candidates the weight changes nothing: the plan runs once (the same fights as with no weight), not twice.
		final RaidPlanner.Params unweighted = new RaidPlanner.Params(params.minSize(), params.maxSize(), params.minWinChance(), params.hitScale(), params.burst(), params.buffCap(), params.healSeconds(), params.maxFightSeconds(), params.skillSeconds(), 1.0);
		final int[] calls = new int[1];
		final RaidPlanner.Buffs counting = (party, member) ->
		{
			calls[0]++;
			return RaidPlanner.BuffGain.NONE;
		};
		check("clan fallback: no clan, the weighted pool still fails", RaidPlanner.assemble(boss, weakOnly, weighted, id -> 0L, counting) == null);
		final int weightedCalls = calls[0];
		calls[0] = 0;
		RaidPlanner.assemble(boss, weakOnly, unweighted, id -> 0L, counting);
		check("clan fallback: runs only when some candidate has a clan", (weightedCalls > 0) && (weightedCalls == calls[0]));
	}

	private static void testGrandBossEntry()
	{
		final GrandBossEntry.Rule antharas = GrandBossEntry.of(29019);
		final GrandBossEntry.Rule frintezza = GrandBossEntry.of(29045);
		final GrandBossEntry.Rule zaken = GrandBossEntry.of(29022);
		check("all eight grand bosses have a lair rule and a plain raid boss has none", (GrandBossEntry.of(29001) != null) && (GrandBossEntry.of(29006) != null) && (GrandBossEntry.of(29014) != null) && (zaken != null) && (antharas != null) && (GrandBossEntry.of(29028) != null) && (GrandBossEntry.of(29020) != null) && (frintezza != null) && (GrandBossEntry.of(25202) == null));
		// Eligibility and entry items: every member needs the item (owned, or bought at the price); Frintezza's scroll only the leader.
		check("a bot with no item and too little adena cannot enter Antharas", !GrandBossEntry.qualifies(antharas, 79, false, 0L, GrandBossEntry.ITEM_PRICE - 1L));
		check("a bot with the adena can enter Antharas (it buys the stone)", GrandBossEntry.qualifies(antharas, 79, false, 0L, GrandBossEntry.ITEM_PRICE));
		check("a bot that owns the stone needs no adena", GrandBossEntry.qualifies(antharas, 79, false, 1L, 0L));
		check("Frintezza lets in only level 74 and up", !GrandBossEntry.qualifies(frintezza, 73, true, 1L, 0L) && GrandBossEntry.qualifies(frintezza, 74, true, 1L, 0L));
		check("Frintezza's scroll is the leader's alone: a member needs no item, the tank does", GrandBossEntry.qualifies(frintezza, 80, false, 0L, 0L) && !GrandBossEntry.qualifies(frintezza, 80, true, 0L, 0L) && !GrandBossEntry.needsItem(frintezza, false) && GrandBossEntry.needsItem(frintezza, true));
		check("Zaken and the plain lairs need no item", !GrandBossEntry.needsItem(zaken, true) && !GrandBossEntry.needsItem(GrandBossEntry.of(29006), true) && GrandBossEntry.qualifies(zaken, 1, false, 0L, 0L));
		check("a spare tank that is not the leader needs no scroll for Frintezza, the elected one does", GrandBossEntry.affords(frintezza, false, 0L, 0L) && !GrandBossEntry.affords(frintezza, true, 0L, GrandBossEntry.ITEM_PRICE - 1L) && GrandBossEntry.affords(frintezza, true, 0L, GrandBossEntry.ITEM_PRICE));
		check("the four entry items are never sold", java.util.Arrays.equals(GrandBossEntry.ENTRY_ITEMS, new int[] { 3865, 7267, 4295, 8073 }));
		// Team size.
		final RaidPlanner.Params base = RaidPlanner.Params.defaults();
		check("Antharas takes up to 200, over the module's cap", GrandBossEntry.params(antharas, base).maxSize() == 200);
		check("Frintezza takes a channel of 4 to 5 parties: 28 to 45 bots", (GrandBossEntry.params(frintezza, base).minSize() == 28) && (GrandBossEntry.params(frintezza, base).maxSize() == 45) && (RaidPlanner.parties(28) == 4) && (RaidPlanner.parties(45) == 5));
		check("a plain lair keeps the module's limits", GrandBossEntry.params(zaken, base).minSize() == base.minSize() && GrandBossEntry.params(zaken, base).maxSize() == base.maxSize());
		check("the lair's floor never goes below the module's", GrandBossEntry.params(frintezza, new RaidPlanner.Params(40, 45, 0.8, 70.0, 1.0, 1.8, 240.0, 1800.0, 15.0)).minSize() == 40);
		// When the bots stay away.
		check("an idle boss with nobody near is open", GrandBossEntry.why(true, antharas, 0, false, false) == null);
		check("a player in or near the lair keeps the bots out", GrandBossEntry.why(true, antharas, 0, false, true) != null);
		check("a boss players have started (waiting, fighting) or that is dead is left alone", (GrandBossEntry.why(true, antharas, 1, false, false) != null) && (GrandBossEntry.why(true, antharas, 2, false, false) != null) && (GrandBossEntry.why(true, antharas, 3, false, false) != null));
		check("Zaken is raided at night only", (GrandBossEntry.why(true, zaken, 0, false, false) != null) && (GrandBossEntry.why(true, zaken, 0, true, false) == null));
		check("the others do not care whether it is night", GrandBossEntry.why(true, antharas, 0, true, false) == null);
		// BotGrandBosses off: every grand boss is closed, whatever its state, so no bot gathers for, buys for, enters or kills one.
		boolean anyOpen = false;
		for (int id : new int[] { 29001, 29006, 29014, 29022, 29019, 29028, 29020, 29045 })
		{
			anyOpen |= GrandBossEntry.why(false, GrandBossEntry.of(id), 0, true, false) == null;
		}
		check("the switch off closes all eight grand bosses even when idle, at night and with nobody there", !anyOpen);
		check("the switch on changes nothing else: an idle boss with nobody near is open", GrandBossEntry.why(true, antharas, 0, false, false) == null);
		// The write is asked again right before it, with the real-player check: a player who arrived since the party was picked blocks it, whatever the switch says.
		check("a real player in the lair blocks the status write, and with nobody there it goes through", (GrandBossEntry.why(true, GrandBossEntry.of(29020), GrandBossEntry.IDLE, false, true) != null) && (GrandBossEntry.why(true, GrandBossEntry.of(29020), GrandBossEntry.IDLE, false, false) == null));
	}

	private static void testRaids()
	{
		final RaidPlanner.Params params = RaidPlanner.Params.defaults();
		final RaidPlanner.Boss boss = new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5);
		final List<RaidPlanner.Member> pool = new ArrayList<>();
		pool.add(new RaidPlanner.Member(1, RaidPlanner.Seat.TANK, 100.0, 9000.0, 900.0, 0.0, 1.0));
		pool.add(new RaidPlanner.Member(2, RaidPlanner.Seat.HEALER, 10.0, 5000.0, 400.0, 600.0, 1.0));
		pool.add(new RaidPlanner.Member(3, RaidPlanner.Seat.BUFFER, 10.0, 5000.0, 400.0, 0.0, 1.3));
		for (int i = 0; i < 6; i++)
		{
			pool.add(new RaidPlanner.Member(10 + i, RaidPlanner.Seat.DAMAGE, 250.0 - (i * 10), 6000.0, 500.0, 0.0, 1.0));
		}
		final RaidPlanner.Team team = RaidPlanner.assemble(boss, pool, params);
		check("a strong pool makes a team that can win", (team != null) && (team.winChance() >= params.minWinChance()));
		check("the team is as small as it can be and no smaller than the minimum", (team != null) && (team.members().size() >= params.minSize()) && (team.members().size() <= params.maxSize()));
		check("it takes the sturdiest tank and the best damage dealers first", (team != null) && team.members().get(0).id() == 1 && team.members().stream().anyMatch(m -> m.id() == 10));
		check("a boss too tough for the pool waits", RaidPlanner.assemble(new RaidPlanner.Boss(1, 50_000_000.0, 2400.0, 0.5), pool, params) == null);
		final List<RaidPlanner.Member> noHealer = new ArrayList<>(pool);
		noHealer.removeIf(m -> m.seat() == RaidPlanner.Seat.HEALER);
		check("no healer means no raid", RaidPlanner.assemble(boss, noHealer, params) == null);
		final RaidPlanner.Team weak = RaidPlanner.fight(boss, List.of(pool.get(0), pool.get(1)), params);
		check("two bots cannot kill it in time", weak.winChance() < 0.5);
		check("buffers raise the damage and shorten the fight", RaidPlanner.fight(boss, pool, params).killSeconds() < RaidPlanner.fight(boss, noBuffer(pool), params).killSeconds());
		// The boss's side: minions and skills add damage on the tank, area skills hit everybody.
		final RaidPlanner.Team base = RaidPlanner.fight(boss, team.members(), params);
		final RaidPlanner.Team withMinions = RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, false))), team.members(), params);
		check("minions and skills on the tank shorten how long it lasts", (withMinions.ratio() < base.ratio()) && (withMinions.winChance() < base.winChance()));
		final RaidPlanner.Team withArea = RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, true))), team.members(), params);
		check("area skills hurt more than the same skill on the tank alone", withArea.ratio() < RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, false))), team.members(), params).ratio());
		final RaidPlanner.Team minionsDie = RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, false, 20_000.0))), team.members(), params);
		check("minions that die hit only until they are dead, so they hurt less than a skill of the same power", minionsDie.ratio() > withMinions.ratio());
		check("their HP is part of the work", minionsDie.killSeconds() > base.killSeconds());
		check("a boss whose area skills outrun the healing wipes the team", RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(60_000.0, 1.0, true))), team.members(), params).winChance() == 0.0);
		check("a boss with strikes can leave the pool short of a team", RaidPlanner.assemble(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(60_000.0, 1.0, true))), pool, params) == null);
		check("a lower win chance lets the same pool go for it", RaidPlanner.assemble(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, false))), pool, new RaidPlanner.Params(params.minSize(), params.maxSize(), 0.0, params.hitScale(), params.burst(), params.buffCap(), params.healSeconds(), params.maxFightSeconds(), params.skillSeconds())) != null);
		// Shots and potions last as long as the stock: a member with a few shots does its shot damage for a moment, a tank with a few potions heals itself for a moment.
		final List<RaidPlanner.Member> dry = new ArrayList<>();
		for (RaidPlanner.Member m : team.members())
		{
			dry.add((m.seat() == RaidPlanner.Seat.DAMAGE) ? new RaidPlanner.Member(m.id(), m.seat(), m.dps(), m.hp(), m.pDef(), m.healPerSecond(), m.buff(), m.dps() * 0.5, 5.0, 0.0, 0.0) : m);
		}
		check("damage dealers whose shots run out take longer to kill the boss", RaidPlanner.fight(boss, dry, params).killSeconds() > base.killSeconds());
		final List<RaidPlanner.Member> halfShot = new ArrayList<>();
		for (RaidPlanner.Member m : team.members())
		{
			halfShot.add((m.seat() == RaidPlanner.Seat.DAMAGE) ? new RaidPlanner.Member(m.id(), m.seat(), m.dps(), m.hp(), m.pDef(), m.healPerSecond(), m.buff(), m.dps() * 0.5, base.killSeconds() / 2.0, 0.0, 0.0) : m);
		}
		// Minions that come back and heal (respawn times, Queen Ant's nurses): the fight takes longer, and a boss healed faster than the team hurts it waits.
		final RaidPlanner.Team stayDead = RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, false, 20_000.0))), team.members(), params);
		final RaidPlanner.Team comeBack = RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, false, 20_000.0, 30.0, 0.0))), team.members(), params);
		final RaidPlanner.Team healed = RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, false, 20_000.0, 30.0, 300.0))), team.members(), params);
		check("minions that come back make the fight longer, and healers longer still", (comeBack.killSeconds() > stayDead.killSeconds()) && (healed.killSeconds() > comeBack.killSeconds()));
		check("a boss healed faster than the team can hurt it is never killed", RaidPlanner.fight(new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 4.0, false, 20_000.0, 10.0, 1.0e7))), team.members(), params).winChance() == 0.0);
		// Command channels: past one party of 9, each party takes the next healer and buffer before its damage dealers.
		final List<RaidPlanner.Member> big = new ArrayList<>();
		for (int i = 0; i < 4; i++)
		{
			big.add(new RaidPlanner.Member(100 + i, RaidPlanner.Seat.TANK, 100.0 - i, 9000.0, 900.0 - i, 0.0, 1.0));
			big.add(new RaidPlanner.Member(200 + i, RaidPlanner.Seat.HEALER, 10.0, 5000.0, 400.0, 600.0 - i, 1.0));
			big.add(new RaidPlanner.Member(300 + i, RaidPlanner.Seat.BUFFER, 10.0, 5000.0, 400.0, 0.0, 1.3 - (i * 0.01)));
		}
		for (int i = 0; i < 40; i++)
		{
			big.add(new RaidPlanner.Member(400 + i, RaidPlanner.Seat.DAMAGE, 250.0 - i, 6000.0, 500.0, 0.0, 1.0));
		}
		final RaidPlanner.Params cc = new RaidPlanner.Params(2, 45, 0.8, params.hitScale(), params.burst(), params.buffCap(), params.healSeconds(), params.maxFightSeconds(), params.skillSeconds());
		final RaidPlanner.Team channel = RaidPlanner.assemble(new RaidPlanner.Boss(25202, 6_000_000.0, 2400.0, 0.5), big, cc);
		check("a boss too big for one party gets a command channel", (channel != null) && (channel.members().size() > 9));
		if (channel != null)
		{
			final List<RaidPlanner.Member> second = channel.members().subList(9, Math.min(18, channel.members().size()));
			check("the second party starts with a healer and a buffer", (second.get(0).seat() == RaidPlanner.Seat.HEALER) && (second.size() > 1) && (second.get(1).seat() == RaidPlanner.Seat.BUFFER));
		}
		check("the parties of a raid are of 9", (RaidPlanner.parties(9) == 1) && (RaidPlanner.parties(10) == 2) && (RaidPlanner.parties(45) == 5) && (RaidPlanner.parties(200) == 23));
		final List<RaidPlanner.Member> nine = new ArrayList<>(big.subList(0, 3));
		nine.addAll(big.subList(12, 18));
		final List<RaidPlanner.Member> eighteen = new ArrayList<>(nine);
		eighteen.addAll(big.subList(18, 27));
		final double nineMultiple = RaidPlanner.fight(new RaidPlanner.Boss(1, 1_000_000.0, 1.0, 0.5), nine, params).killSeconds() * (big.subList(12, 18).stream().mapToDouble(RaidPlanner.Member::dps).sum() + 120.0);
		check("one party's buffer buffs only its party: eighteen bots with one buffer gain less a head than nine", RaidPlanner.fight(new RaidPlanner.Boss(1, 1_000_000.0, 1.0, 0.5), eighteen, params).killSeconds() * (eighteen.stream().mapToDouble(RaidPlanner.Member::dps).sum()) > nineMultiple);
		// Siege waves (LivingSieges): one after the other with the same team, attackers coming back from their flag.
		final RaidPlanner.Siege twoWaves = RaidPlanner.fightWaves(List.of(boss, boss), team.members(), params, -1.0, 2);
		final RaidPlanner.Team oneWave = RaidPlanner.fight(boss, team.members(), params);
		check("siege waves: two waves take the time of both, at the chance of both", (Math.abs(twoWaves.killSeconds() - (2.0 * oneWave.killSeconds())) < 1e-6) && (Math.abs(twoWaves.winChance() - (oneWave.winChance() * oneWave.winChance())) < 1e-9));
		final RaidPlanner.Boss swarm = new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 30.0, false, 50_000.0)));
		final RaidPlanner.Team swarmOnce = RaidPlanner.fight(swarm, team.members(), params);
		final RaidPlanner.Siege noComeback = RaidPlanner.fightWaves(List.of(swarm), team.members(), params, -1.0, 2);
		final RaidPlanner.Siege comeback = RaidPlanner.fightWaves(List.of(swarm), team.members(), params, 0.0, 100);
		check("a swarm the tank cannot hold is lost without coming back", (swarmOnce.ratio() < 1.0) && (noComeback.winChance() == swarmOnce.winChance()) && (noComeback.wipes() == 0));
		check("but taken by attackers rising at their flag, every fall counted", (comeback.winChance() == 1.0) && (comeback.wipes() >= 1));
		check("unless it would take more tries than they come back for", RaidPlanner.fightWaves(List.of(swarm), team.members(), params, 0.0, 1).winChance() == 0.0);
		final RaidPlanner.Params short_ = new RaidPlanner.Params(params.minSize(), params.maxSize(), params.minWinChance(), params.hitScale(), params.burst(), params.buffCap(), params.healSeconds(), oneWave.killSeconds() * 1.5, params.skillSeconds());
		check("a siege is lost when the time runs out before the last wave", RaidPlanner.fightWaves(List.of(boss, boss), team.members(), short_, 0.0, 2).winChance() == 0.0);
		check("a gate (no attack) is broken for sure", RaidPlanner.fightWaves(List.of(new RaidPlanner.Boss(1, 600_000.0, 0.0, 0.1)), team.members(), params, 0.0, 2).winChance() == 1.0);
		check("a contested castle goes to the living clan with the best paper chance, then the biggest", (ClanRules.strongest(Map.of(5, 0.8, 6, 0.9), Map.of(5, 40, 6, 20)) == 6) && (ClanRules.strongest(Map.of(5, 0.9, 6, 0.9), Map.of(5, 40, 6, 20)) == 5) && (ClanRules.strongest(Map.of(), Map.of()) == 0));
		final Map<Integer, ClanRules.SiegeProfile> profiles = ClanRules.siegeProfiles(List.of("castle_id\tcastle\tartifact_x\tartifact_y\tartifact_z\twave\tnpc_id\tcount\tdoor_hp\tdoor_pdef\tdoor_mdef", "1\tGludio\t-18113\t107972\t-2480\t3\t35071\t5\t0\t0\t0", "1\tGludio\t-18113\t107972\t-2480\t1\t35080\t8\t0\t0\t0", "1\tGludio\t-18113\t107972\t-2480\t1\t35081\t4\t0\t0\t0", "1\tGludio\t-18113\t107972\t-2480\t2\t19210002\t1\t633000.0\t644.0\t518.0", "broken"));
		final ClanRules.SiegeProfile gludio = profiles.get(1);
		check("a castle's siege profile reads its artifact, its waves in order, and a gate as a wave of its own", (profiles.size() == 1) && (gludio.x() == -18113) && (gludio.z() == -2480) && (gludio.waves().size() == 3) && (gludio.waves().get(0).guards().get(35080) == 8) && (gludio.waves().get(0).guards().get(35081) == 4) && (gludio.waves().get(1).door() == 19210002) && (gludio.waves().get(1).doorHp() == 633000.0) && gludio.waves().get(1).guards().isEmpty() && (gludio.waves().get(2).guards().get(35071) == 5));
		final Map<Integer, ClanRules.SiegeProfile> walked = ClanRules.siegeProfiles(List.of("castle_id\tcastle\tartifact_x\tartifact_y\tartifact_z\twave\tnpc_id\tcount\tdoor_hp\tdoor_pdef\tdoor_mdef\twalk", "1\tGludio\t-18113\t107972\t-2480\t1\t35080\t8\t0\t0\t0\t120", "1\tGludio\t-18113\t107972\t-2480\t2\t19210002\t1\t633000.0\t644.0\t518.0\t837"));
		check("a siege profile reads each wave's walk from the flag", (walked.get(1).waves().get(0).walk() == 120.0) && (walked.get(1).waves().get(1).walk() == 837.0) && (gludio.waves().get(0).walk() == 0.0));
		testSiegeRests(boss, team.members(), params, swarm);
		testSiegeReviewFixes(boss, team.members(), params);
		testSiegeMana(boss, team.members(), params);
		testSiegeShortcutFixes(params);
		final double mid = RaidPlanner.fight(boss, halfShot, params).killSeconds();
		check("shots that last half the fight give half the bonus (between the two extremes)", (mid > base.killSeconds()) && (mid < RaidPlanner.fight(boss, dry, params).killSeconds()));
		final RaidPlanner.Boss heavy = new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 6.0, false)));
		final List<RaidPlanner.Member> potionTeam = new ArrayList<>();
		final List<RaidPlanner.Member> fewPotions = new ArrayList<>();
		for (RaidPlanner.Member m : team.members())
		{
			final boolean tank = m.seat() == RaidPlanner.Seat.TANK;
			potionTeam.add(tank ? new RaidPlanner.Member(m.id(), m.seat(), m.dps(), m.hp(), m.pDef(), m.healPerSecond(), m.buff(), m.plainDps(), m.shotSeconds(), 400.0, 1.0e9) : m);
			fewPotions.add(tank ? new RaidPlanner.Member(m.id(), m.seat(), m.dps(), m.hp(), m.pDef(), m.healPerSecond(), m.buff(), m.plainDps(), m.shotSeconds(), 400.0, 5.0) : m);
		}
		final double none = RaidPlanner.fight(heavy, team.members(), params).ratio();
		check("potions help the tank while they last", RaidPlanner.fight(heavy, potionTeam, params).ratio() > none);
		check("a tank with a few potions gets only a little of that", RaidPlanner.fight(heavy, fewPotions, params).ratio() < RaidPlanner.fight(heavy, potionTeam, params).ratio());
		check("coverage is the share of the span the stock lasts", (LivingSupplies.coverage(30, 60.0, 1.0) == 0.5) && (LivingSupplies.coverage(500, 60.0, 1.0) == 1.0) && (LivingSupplies.coverage(0, 60.0, 1.0) == 0.0) && (LivingSupplies.coverage(0, 0.0, 1.0) == 1.0) && (LivingSupplies.coverage(1, 60.0, 0.0) == 1.0) && (LivingSupplies.coverage(0, 60.0, 0.0) == 0.0));
		testRaidBuffHook(params, boss, team.members(), big);
		testRaidClanFallback(params);
		// Loot: the groups roll, and the items are shared evenly.
		final java.util.Random random = new java.util.Random(7);
		final List<RaidLoot.Group> groups = List.of(new RaidLoot.Group(100.0, List.of(new RaidLoot.Entry(57, 100.0, 1000L, 1000L))), new RaidLoot.Group(100.0, List.of(new RaidLoot.Entry(81, 50.0, 1L, 1L), new RaidLoot.Entry(2500, 50.0, 1L, 1L))), new RaidLoot.Group(0.0, List.of(new RaidLoot.Entry(151, 100.0, 1L, 1L))));
		final List<RaidLoot.Drop> drops = RaidLoot.roll(groups, 1.0, 1.0, 7, random);
		check("a group at 100 percent always drops one of its items and one at 0 never does", (drops.size() == 2) && drops.stream().noneMatch(d -> d.itemId() == 151));
		// Ten sure-to-roll groups of a 50% item each: only the cap's worth of chance-based drops come, the sure adena still does.
		final List<RaidLoot.Group> rich = new ArrayList<>(List.of(new RaidLoot.Group(100.0, List.of(new RaidLoot.Entry(57, 100.0, 5L, 5L)))));
		for (int i = 0; i < 10; i++)
		{
			rich.add(new RaidLoot.Group(50.0, List.of(new RaidLoot.Entry(1000 + i, 100.0, 1L, 1L))));
		}
		int most = 0;
		boolean adenaAlways = true;
		for (int seed = 0; seed < 200; seed++)
		{
			final List<RaidLoot.Drop> capped = RaidLoot.roll(rich, 1.0, 1.0, 3, new java.util.Random(seed));
			most = Math.max(most, capped.size());
			adenaAlways &= capped.stream().anyMatch(d -> d.itemId() == 57);
		}
		check("raid loot keeps the server's cap on chance-based drops", (most == 4) && adenaAlways);
		check("raid loot past a 100 percent rate is not capped", RaidLoot.roll(rich, 2.0, 1.0, 3, new java.util.Random(1)).size() == 11);
		// A sure group whose item only drops by chance counts toward the cap too: past it, the group gives nothing.
		final List<RaidLoot.Group> mixed = new ArrayList<>();
		for (int i = 0; i < 6; i++)
		{
			mixed.add(new RaidLoot.Group(100.0, List.of(new RaidLoot.Entry(2000 + i, 50.0, 1L, 1L))));
		}
		int mixedMost = 0;
		for (int seed = 0; seed < 200; seed++)
		{
			mixedMost = Math.max(mixedMost, RaidLoot.roll(mixed, 1.0, 1.0, 2, new java.util.Random(seed)).size());
		}
		check("raid loot caps a chance item inside a sure group", mixedMost == 2);
		// The server's level gap check: full drops up to 5 levels above (items) or 8 (adena), the minimum chance at 10 and 15.
		check("raid loot level gap chance follows the server's scale", (RaidLoot.levelGapChance(40, 45, 5, 10, 10.0) == 100.0) && (RaidLoot.levelGapChance(40, 50, 5, 10, 10.0) == 10.0) && (Math.abs(RaidLoot.levelGapChance(40, 48, 5, 10, 10.0) - 46.0) < 1e-9) && (RaidLoot.levelGapChance(40, 30, 5, 10, 10.0) == 100.0));
		int gapped = 0;
		for (int seed = 0; seed < 200; seed++)
		{
			gapped += RaidLoot.roll(groups, 1.0, 1.0, 7, 0.0, 100.0, new java.util.Random(seed)).size();
		}
		check("a raid party far above the boss loses the item drops but keeps the adena", gapped == 200);
		// Rates.ini drop rules: an item that never drops is skipped, and a single item drops one copy whatever the amount rate.
		final List<RaidLoot.Group> sure = List.of(new RaidLoot.Group(100.0, List.of(new RaidLoot.Entry(7000, 100.0, 1L, 1L))), new RaidLoot.Group(100.0, List.of(new RaidLoot.Entry(7001, 100.0, 2L, 2L))), new RaidLoot.Group(100.0, List.of(new RaidLoot.Entry(7002, 100.0, 1L, 1L))));
		final List<RaidLoot.Drop> ruled = RaidLoot.roll(sure, 1.0, 10.0, 7, 100.0, 100.0, id -> id == 7002, id -> id == 7000, new java.util.Random(3));
		check("raid loot follows the never drop list and drops one copy of a single item (" + ruled + ")", (ruled.size() == 2) && ruled.contains(new RaidLoot.Drop(7000, 1L)) && ruled.contains(new RaidLoot.Drop(7001, 20L)));
		final DropYield.Items ruledItems = new DropYield.Items()
		{
			@Override
			public long sellPrice(int itemId)
			{
				return 100L;
			}

			@Override
			public boolean herb(int itemId)
			{
				return false;
			}

			@Override
			public boolean neverDrops(int itemId)
			{
				return itemId == 7002;
			}

			@Override
			public boolean single(int itemId)
			{
				return itemId == 7000;
			}
		};
		final List<DropYield.Drop> yieldDrops = List.of(new DropYield.Drop(7000, 100, 50, 1, 1), new DropYield.Drop(7001, 100, 50, 2, 2), new DropYield.Drop(7002, 100, 50, 1, 1));
		final DropYield.Rates tenTimes = new DropYield.Rates(1, 10, 1, 1, Map.of(), Map.of(), 0, DropYield.Gap.NONE, DropYield.Gap.NONE);
		final Map<Integer, Double> expected = DropYield.counts(yieldDrops, List.of(), false, 20, 20, tenTimes, ruledItems);
		check("bot loot estimates follow the drop rules (" + expected + ")", near(expected.get(7000), 0.5) && near(expected.get(7001), 10.0) && !expected.containsKey(7002));
		final List<RaidLoot.Drop> many = List.of(new RaidLoot.Drop(57, 1003L), new RaidLoot.Drop(1, 1L), new RaidLoot.Drop(2, 1L), new RaidLoot.Drop(3, 1L), new RaidLoot.Drop(4, 1L), new RaidLoot.Drop(5, 1L), new RaidLoot.Drop(6, 1L));
		final List<List<RaidLoot.Drop>> shares = RaidLoot.share(many, 3, 57, d -> (d.itemId() == 57) ? d.count() : (d.count() * (d.itemId() == 1 ? 300L : 100L)), 1);
		long total = 0L;
		long adena = 0L;
		long low = Long.MAX_VALUE;
		long high = 0L;
		for (List<RaidLoot.Drop> share : shares)
		{
			long mine = 0L;
			for (RaidLoot.Drop drop : share)
			{
				mine += (drop.itemId() == 57) ? drop.count() : (drop.count() * (drop.itemId() == 1 ? 300L : 100L));
				adena += (drop.itemId() == 57) ? drop.count() : 0L;
			}
			total += mine;
			low = Math.min(low, mine);
			high = Math.max(high, mine);
		}
		check("nothing is lost when the loot is shared", (adena == 1003L) && (total == 1003L + 300L + 500L));
		check("the shares are as even as whole items allow", (high - low) <= 301L);
		check("every member gets an item", shares.stream().allMatch(s -> s.stream().anyMatch(d -> d.itemId() != 57)));
	}

	private static GearCrafting.Market market(Map<Integer, Long> stock, Map<Integer, Long> reference, Map<Integer, Long> vendor)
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

	private static GearCrafting.Market sharedMarket(Map<Integer, Long> stock, Map<Integer, Long> reference, Map<Integer, Long> vendor, double share)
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

	private static void testGearCrafting()
	{
		// A D piece (product 100, recipe 900, Create Item 2) made from 4 of item 1 (reference 100) and 2 of item 2 (reference 500); the piece references 5000.
		final GearCrafting.Recipe d = new GearCrafting.Recipe(900, 100, 1, Map.of(1, 4, 2, 2), 1, 2);
		final GearCrafting.Recipe c = new GearCrafting.Recipe(901, 101, 1, Map.of(1, 1), 2, 4);
		final Map<Integer, Long> reference = Map.of(1, 100L, 2, 500L, 100, 5000L, 101, 9000L, 900, 1000L, 901, 1000L);
		final Map<Integer, Long> stock = Map.of(1, 10L, 2, 10L, 900, 1L, 901, 1L);
		final GearCrafting.Market world = market(stock, reference, Map.of());

		check("her Create Item level follows her level", (GearCrafting.craftLevelFor(4) == 0) && (GearCrafting.craftLevelFor(5) == 1) && (GearCrafting.craftLevelFor(20) == 2) && (GearCrafting.craftLevelFor(27) == 2) && (GearCrafting.craftLevelFor(28) == 3) && (GearCrafting.craftLevelFor(43) == 5) && (GearCrafting.craftLevelFor(80) == 9));
		check("a craft is slow at first and quicker as her level rises, never under a quarter of the base", (GearCrafting.craftMinutes(45.0, 2, 2) > GearCrafting.craftMinutes(45.0, 9, 9)) && (GearCrafting.craftMinutes(45.0, 2, 2) > 30.0) && (GearCrafting.craftMinutes(45.0, 9, 9) >= 11.25 - 1e-9));
		check("a recipe near her limit takes longer than an easy one", GearCrafting.craftMinutes(45.0, 5, 5) > GearCrafting.craftMinutes(45.0, 1, 5));
		check("a bot is paid its share of the reference price for stock", (GearCrafting.stockPrice(1000L) == 600L) && (GearCrafting.stockPrice(1000L, 0.8) == 800L) && (GearCrafting.stockPrice(1L) == 1L));
		check("materials come out of the stock at the rolled share", (GearCrafting.craftCost(d, world) == ((4 * 60L) + (2 * 300L))) && (GearCrafting.craftCost(d, sharedMarket(stock, reference, Map.of(), 0.8)) == ((4 * 80L) + (2 * 400L))));
		final GearCrafting.Cost mixed = GearCrafting.cost(1, 5L, market(Map.of(1, 2L), reference, Map.of(1, 150L)));
		check("what the stock lacks comes from a vendor shop", (mixed != null) && (mixed.fromStock() == 2L) && (mixed.adena() == ((2 * 60L) + (3 * 150L))));
		check("with neither stock nor vendor the material is not to be had", (GearCrafting.cost(1, 5L, market(Map.of(1, 2L), reference, Map.of())) == null) && (GearCrafting.craftCost(d, market(Map.of(1, 10L), reference, Map.of())) == -1L));
		check("a recipe she knows costs nothing, one in the stock its share of the reference, one nobody has cannot be had", (GearCrafting.recipeCost(d, Set.of(900), world) == 0L) && (GearCrafting.recipeCost(d, Set.of(), world) == 600L) && (GearCrafting.recipeCost(d, Set.of(), market(Map.of(1, 10L, 2, 10L), reference, Map.of())) == -1L));

		final GearCrafting.Quote known = GearCrafting.quote(d, 20, Set.of(900), world, Long.MAX_VALUE, 0.25);
		check("with the recipe known the price is the materials plus 10%", (known != null) && (known.price() == Math.round(Math.ceil(840 * 1.1))) && (known.surcharge() == 0L) && (known.outlay() == 840L));
		final GearCrafting.Quote first = GearCrafting.quote(d, 20, Set.of(), world, Long.MAX_VALUE, 0.25);
		check("the recipe's cost goes into the first sale when the hunter can afford it", (first != null) && (first.surcharge() == 600L) && (first.price() == Math.round(Math.ceil(1440 * 1.1))) && (first.outlay() == 1440L));
		final GearCrafting.Quote partial = GearCrafting.quote(d, 20, Set.of(), world, 1200L, 0.25);
		check("else a share of it, so the next crafts bring it back", (partial != null) && (partial.surcharge() == 150L) && (partial.price() == Math.round(Math.ceil(990 * 1.1))));
		check("and nothing when the hunter cannot pay even that", GearCrafting.quote(d, 20, Set.of(), world, 800L, 0.25) == null);
		check("she cannot craft a recipe above her Create Item level", (GearCrafting.quote(c, 40, Set.of(), world, Long.MAX_VALUE, 0.25) != null) && (GearCrafting.quote(new GearCrafting.Recipe(901, 101, 1, Map.of(1, 1), 2, 5), 40, Set.of(), world, Long.MAX_VALUE, 0.25) == null) && (GearCrafting.quote(new GearCrafting.Recipe(901, 101, 1, Map.of(1, 1), 2, 5), 43, Set.of(), world, Long.MAX_VALUE, 0.25) != null));
		check("nor a grade not yet open to her", (GearCrafting.quote(d, 19, Set.of(), world, Long.MAX_VALUE, 0.25) == null) && (GearCrafting.quote(c, 39, Set.of(), world, Long.MAX_VALUE, 0.25) == null));
		check("nor without a material in the towns or the vendors", !GearCrafting.craftable(d, 30, Set.of(), market(Map.of(1, 10L, 900, 1L), reference, Map.of())));
		check("nor without a recipe to be had", !GearCrafting.craftable(d, 30, Set.of(), market(Map.of(1, 10L, 2, 10L), reference, Map.of())) && GearCrafting.craftable(d, 30, Set.of(900), market(Map.of(1, 10L, 2, 10L), reference, Map.of())));
		check("nor a piece that costs more than its reference price", !GearCrafting.craftable(d, 30, Set.of(), market(stock, Map.of(1, 100L, 2, 500L, 100, 800L, 900, 1000L), Map.of())));
		check("nor a piece a vendor shop already sells for less", !GearCrafting.craftable(d, 30, Set.of(), market(stock, reference, Map.of(100, 900L))) && GearCrafting.craftable(d, 30, Set.of(), market(stock, reference, Map.of(100, 4000L))));
		check("D gear sells in Gludio, C and better in Giran", d.saleTown().equals("Gludio") && c.saleTown().equals("Giran"));
	}

	private static void testPlayerRequests()
	{
		final PlayerRequests book = new PlayerRequests();
		final long t0 = 1_000_000L;
		book.open(7, "Ann", 40, 100, Map.of(1, 5L, 2, 1L), t0);
		book.open(8, "Bob", 50, 101, Map.of(1, 2L), t0);
		check("requests set stock aside", (book.reserved(-1L).get(1) == 7L) && (book.reserved(7L).get(1) == 2L) && book.reserved(PlayerRequests.ALL_FREE).isEmpty());
		check("a request is not asked before 10 minutes", book.askable(t0 + PlayerRequests.ASK_AFTER_MS - 1).isEmpty() && (book.askable(t0 + PlayerRequests.ASK_AFTER_MS).size() == 2));
		check("one ask, then it waits", book.ask(7, t0 + PlayerRequests.ASK_AFTER_MS) && !book.ask(7, t0 + PlayerRequests.ASK_AFTER_MS + 1) && book.asked(7) && (book.askable(t0 + PlayerRequests.ASK_AFTER_MS).size() == 1));
		check("a yes confirms it", (book.confirm(7, t0 + PlayerRequests.ASK_AFTER_MS + 1000L) != null) && !book.asked(7) && (book.confirm(8, t0) == null));
		book.ask(8, t0 + PlayerRequests.ASK_AFTER_MS);
		final long late = t0 + PlayerRequests.ASK_AFTER_MS + PlayerRequests.ANSWER_MS + 1;
		check("silence is a no and frees the stock", (book.expire(late).size() == 1) && (book.of(8) == null) && (book.of(7) != null) && (book.reserved(-1L).get(1) == 5L));
		check("a confirmed request that is never started lapses", book.expire(t0 + PlayerRequests.ASK_AFTER_MS + 1000L + PlayerRequests.CONFIRMED_LIFE_MS + 1).size() == 1);
		book.deny(31, t0);
		check("a request she cannot make may be tried again in 5 minutes", (book.cooldownLeft(31, t0) == PlayerRequests.DENIED_COOLDOWN_MS) && (book.cooldownLeft(31, t0 + PlayerRequests.DENIED_COOLDOWN_MS) == 0L));
		check("one request an hour, even after it lapsed", (book.cooldownLeft(7, t0 + 1000L) > 0L) && (book.cooldownLeft(7, t0 + PlayerRequests.COOLDOWN_MS) == 0L) && (book.cooldownLeft(99, t0) == 0L));
		book.spend(9, 5000L, Map.of(3, 2L));
		final PlayerRequests copy = new PlayerRequests();
		copy.open(5, "Cy", 20, 102, Map.of(4, 1L), t0);
		copy.spend(9, 5000L, Map.of(3, 2L));
		final PlayerRequests loaded = new PlayerRequests();
		loaded.decode(copy.encode());
		check("requests, what she laid out and the cooldown survive a restart", (loaded.of(5).mats().get(4) == 1L) && (loaded.spent(9).outlay() == 5000L) && (loaded.spent(9).mats().get(3) == 2L) && (loaded.cooldownLeft(5, t0 + 1L) > 0L));
		check("settling returns what she kept", (loaded.settle(9) != null) && (loaded.spent(9) == null));
	}

	private static void testGearStreak()
	{
		final GearCrafting.Params params = new GearCrafting.Params(0L, 0.5, 45.0, 120_000L, 1_200_000L, 0.6, 0.8, 21_600_000L, 86_400_000L);
		boolean inRange = true;
		for (int i = 0; i <= 100; i++)
		{
			final int streak = params.streakFor(i / 100.0);
			inRange &= (streak >= 4) && (streak <= 10);
		}
		check("a streak is 4 to 10 orders in a row", inRange && (params.streakFor(0.0) == 4) && (params.streakFor(1.0) == 10));
		check("she hunts a guaranteed while after it", params.huntMs() == GearCrafting.HUNT_MS);
	}

	private static void testGearOrders()
	{
		final GearOrders book = new GearOrders();
		book.wish(1L, 30, 100, 5000L, 1000L);
		book.wish(2L, 55, 101, 9000L, 2000L);
		book.wish(3L, 41, 100, 7000L, 1500L);
		book.wish(4L, 55, 102, 9000L, 1000L);
		final List<GearOrders.Order> wishes = book.wishes();
		check("the strongest hunter is served first, the oldest first among equals", (wishes.size() == 4) && (wishes.get(0).botId() == 4L) && (wishes.get(1).botId() == 2L) && (wishes.get(2).botId() == 3L) && (wishes.get(3).botId() == 1L));
		book.wish(1L, 31, 103, 6000L, 3000L);
		check("a hunter has one wish: a new one replaces the old", (book.wishes().size() == 4) && (book.of(1L).productId() == 103) && (book.of(1L).botLevel() == 31));
		final GearOrders.Order taken = book.accept(4L, 9L, 8000L, 1000L, 600_000L, "Aden", 4000L);
		check("she takes a wish: it is crafting, with its price, advance and place", (taken != null) && (taken.state() == GearOrders.State.CRAFTING) && (taken.price() == 8000L) && (taken.advance() == 1000L) && (taken.town().equals("Aden")) && (taken.due() == 7000L));
		check("she crafts one at a time", (book.crafting(9L) != null) && (book.crafting(9L).botId() == 4L) && (book.wishes().size() == 3));
		book.wish(4L, 55, 999, 1L, 5000L);
		book.clearWish(4L);
		check("a wish refreshed or cleared mid craft does not touch the order", (book.of(4L).state() == GearOrders.State.CRAFTING) && (book.of(4L).productId() == 102));
		check("a wish that is not a wish cannot be taken twice", book.accept(4L, 8L, 1L, 0L, 1L, "x", 1L) == null);
		check("it becomes ready, parked in a town", (book.ready(4L, "Giran", 6000L).state() == GearOrders.State.READY) && (book.ready(102) == 1) && (book.crafting(9L) == null));
		book.clearWish(2L);
		check("a hunter that no longer wishes drops its wish", book.of(2L) == null);
		book.wish(5L, 20, 104, 100L, 1000L);
		check("a crafter never takes its own wish", book.accept(5L, 5L, 1L, 0L, 1L, "x", 1L) == null);
		book.clearWish(5L);
		final GearOrders legacy = new GearOrders();
		legacy.decode("12|40|100|5000|CRAFTING|6000|0|Giran|60000|1000\n");
		check("an order saved before orders had a crafter has none", (legacy.of(12L) != null) && (legacy.of(12L).crafter() == 0L) && (legacy.crafting(9L) == null));
		legacy.adopt(9L);
		check("and goes to the Merchant", (legacy.crafting(9L) != null) && (legacy.crafting(9L).botId() == 12L));
		final GearOrders copy = new GearOrders();
		copy.decode(book.encode());
		check("the book is kept across a restart", (copy.of(4L).state() == GearOrders.State.READY) && (copy.of(4L).town().equals("Giran")) && (copy.of(4L).due() == 7000L) && (copy.wishes().size() == 2) && (copy.of(1L).productId() == 103));
		final List<GearOrders.Order> gone = copy.expire(6000L + 7_000_000L, 5_000_000L, 6_000_000L, 24_000_000L);
		check("a wish nobody refreshed and a piece nobody came for go stale", (gone.size() == 3) && (copy.of(4L) == null) && (copy.wishes().isEmpty()));
		check("done is done", (book.remove(4L) != null) && (book.remove(4L) == null));
	}

	/** Siege waves on 4.0: magic against M.Def, the defenders' heals, rests between waves, buff rounds, walks back from the flag, a hurt start, the save. */
	private static void testSiegeShortcutFixes(RaidPlanner.Params params)
	{
		final RaidPlanner.Member tank = new RaidPlanner.Member(1L, RaidPlanner.Seat.TANK, 100.0, 50_000.0, 2000.0, 0.0, 1.0);
		final RaidPlanner.Member healer = new RaidPlanner.Member(2L, RaidPlanner.Seat.HEALER, 0.0, 20_000.0, 800.0, 150.0, 1.0);
		final RaidPlanner.Member mage = new RaidPlanner.Member(3L, RaidPlanner.Seat.DAMAGE, 400.0, 20_000.0, 800.0, 0.0, 1.0).withMagicShare(1.0);
		final List<RaidPlanner.Member> team = List.of(tank, healer, mage);
		final RaidPlanner.Boss plain = new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5);
		final double base = RaidPlanner.fight(plain, team, params).killSeconds();
		// 25: magic damage against the side's M.Def (a side twice as hard to hurt with magic halves the mage's worth).
		final RaidPlanner.Boss warded = new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5, List.of(), 0.0, 0.5, 0.25);
		check("a caster's damage counts against the side's M.Def (magic factor 0.5: 100 + 200 a second, not 500)", Math.abs(RaidPlanner.fight(warded, team, params).killSeconds() - (base * 500.0 / 300.0)) < 1e-3);
		check("a raid boss (factor 1) is fought as before whatever the magic share", RaidPlanner.fight(plain, List.of(tank, healer, mage.withMagicShare(0.0)), params).killSeconds() == base);
		// 22: a group of guards that heal while they stand; the lead's heal the whole wave on its MP terms.
		final RaidPlanner.Boss group = new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5, List.of(new RaidPlanner.Strike(100.0, 1.0, false, 50_000.0)));
		final RaidPlanner.Boss healingGroup = new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5, List.of(new RaidPlanner.Strike(100.0, 1.0, false, 50_000.0, 0.0, 100.0)));
		final double unhealed = RaidPlanner.fight(group, team, params).killSeconds();
		check("minions that heal while they stand (no respawn) make the wave longer", RaidPlanner.fight(healingGroup, team, params).killSeconds() > unhealed);
		final RaidPlanner.Boss outhealed = new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5, List.of(new RaidPlanner.Strike(100.0, 1.0, false, 50_000.0, 0.0, 600.0)), 1e9, 1.0, 0.25);
		check("a heal that outpaces the team's damage: the wave never falls", RaidPlanner.fight(outhealed, team, params).winChance() == 0.0);
		final RaidPlanner.Strike leadHeal = new RaidPlanner.Strike(0.0, 0.0, false, 0.0, 0.0, 200.0);
		final double longTail = RaidPlanner.fight(new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5, List.of(leadHeal), 60.0, 1.0, 1.0), team, params).killSeconds();
		final double shortTail = RaidPlanner.fight(new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5, List.of(leadHeal), 60.0, 1.0, 0.1), team, params).killSeconds();
		check("a side's heal past its MP runs at its tail share (a smaller tail, a shorter wave)", (shortTail < longTail) && (Math.abs(longTail - (300_000.0 / 300.0)) < 1e-3));
		final ClanRules.GuardHeal sorcerers = ClanRules.guardHeal(2, 628.0 / 15.0, 98.0 / 15.0, 1574.0, 1.0);
		check("guard heals: 95 casts in 100, until half MP, then as fast as the regen brings a cast back", (Math.abs(sorcerers.healPerSecond() - (2 * 0.95 * 628.0 / 15.0)) < 1e-9) && (Math.abs(sorcerers.fullSeconds() - (787.0 / (0.95 * 98.0 / 15.0))) < 1e-9) && (Math.abs(sorcerers.tail() - (1.0 / (0.95 * 98.0 / 15.0))) < 1e-9));
		check("a guard with no heal heals nothing", ClanRules.guardHeal(3, 0.0, 0.0, 1000.0, 1.0) == null);
		// Review of f7edb6c8: a heal's cycle is the longer of its reuse and its cast (Creature.beginCast starts the reuse at the cast's start), at least 1 s.
		check("a cast cycle is its reuse when the reuse is longer (not reuse + cast)", ClanRules.castCycleSeconds(15_000.0, 2_000.0) == 15.0);
		check("a cast cycle is its cast time when the cast is longer", ClanRules.castCycleSeconds(1_000.0, 4_000.0) == 4.0);
		check("a cast cycle is at least the AI's 1 s think", ClanRules.castCycleSeconds(300.0, 500.0) == 1.0);
		// Review of f7edb6c8: wave HP and gates are made worth the strongest guard's modded P.Def (Gludio Guard 35072 4229 HP at 462.55 against the
		// Royal Knight 35066's 502.13, as their bodies read in the SiegeWaves run); a P.Def below 1 counts as 1.
		check("a guard's HP worth the strongest guard's P.Def", Math.abs(ClanRules.worthHp(4229.0, 462.55, 502.13) - ((4229.0 * 462.55) / 502.13)) < 1e-9);
		check("the strongest guard's own HP is worth itself", ClanRules.worthHp(4941.0, 502.13, 502.13) == 4941.0);
		check("a P.Def below 1 counts as 1", ClanRules.worthHp(1000.0, 0.0, 0.5) == 1000.0);
		// 26: a minion group's area skills fall on every member while it stands, not on the tank only.
		final RaidPlanner.Boss single = new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5, List.of(new RaidPlanner.Strike(100.0, 1.0, false, 50_000.0)));
		final RaidPlanner.Boss areaGroup = new RaidPlanner.Boss(1, 300_000.0, 100.0, 0.5, List.of(new RaidPlanner.Strike(100.0, 1.0, false, 50_000.0, 0.0, 0.0, 0.0, 0.0, 30_000.0)));
		final RaidPlanner.Team noArea = RaidPlanner.fight(single, team, params);
		final RaidPlanner.Team withArea = RaidPlanner.fight(areaGroup, team, params);
		check("a minion group's area skills hurt the others too", (noArea.othersSpent() == 0.0) && (withArea.othersSpent() > 0.0) && (withArea.killSeconds() == noArea.killSeconds()));
		// 28: the host's measured buffs reach the siege's waves (2.0's whole-team multiple when there are none).
		final RaidPlanner.Buffs doubled = (party, member) -> new RaidPlanner.BuffGain(2.0, 1.0, 1.0);
		final RaidPlanner.Terms measured = new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, Map.of(), 0.0, RaidPlanner.State.WHOLE, doubled);
		check("a siege on 4.0 fights its waves with the measured gains", Math.abs(RaidPlanner.fightWaves(List.of(plain), team, params, measured).killSeconds() - (base / 2.0)) < 1e-3);
		check("its whole time too", Math.abs(RaidPlanner.wholeSeconds(List.of(plain, plain), team, params, doubled) - base) < 1e-3);
		// 25/28: a clan as foes: its casters strike the members' M.Def, the attackers' magic is worth the foes' M.Def, the measured gains count.
		final RaidPlanner.Member caster = new RaidPlanner.Member(5L, RaidPlanner.Seat.DAMAGE, 70.0, 10_000.0, 500.0, 0.0, 1.0, 70.0, Double.POSITIVE_INFINITY, 0.0, 0.0, 1000.0).withMagicShare(1.0);
		final RaidPlanner.Member knight = new RaidPlanner.Member(6L, RaidPlanner.Seat.TANK, 70.0, 40_000.0, 1000.0, 0.0, 1.0, 70.0, Double.POSITIVE_INFINITY, 0.0, 0.0, 500.0);
		final RaidPlanner.Boss foes = ClanRules.asFoes(9, List.of(caster, knight), 1000.0, 500.0, params, 1.0, null);
		final RaidPlanner.Strike casterStrike = foes.strikes().get(0);
		check("a foe caster's damage is magic (against the members' M.Def), a fighter's physical", (casterStrike.power() == 0.0) && (Math.abs(casterStrike.magicPower() - (70.0 * 500.0 / params.hitScale())) < 1e-9) && (Math.abs(foes.pAtk() - (70.0 * 1000.0 / params.hitScale())) < 1e-9));
		check("the attackers' magic is worth the foes' M.Def against their P.Def", Math.abs(foes.magicFactor() - (((40_000.0 * 1000.0 / 1000.0) + (10_000.0 * 500.0 / 1000.0)) / ((40_000.0 * 500.0 / 500.0) + (10_000.0 * 1000.0 / 500.0)))) < 1e-9);
		final RaidPlanner.Boss buffedFoes = ClanRules.asFoes(9, List.of(caster, knight), 1000.0, 500.0, params, 1.0, (party, member) -> new RaidPlanner.BuffGain(2.0, 1.5, 1.0));
		check("a clan as foes takes its measured gains", (Math.abs(buffedFoes.pAtk() - (2.0 * foes.pAtk())) < 1e-9) && (Math.abs(buffedFoes.hp() - (1.5 * foes.hp())) < 1e-9));
		// 24: the defenders' fall chance is saved; a save from before it was kept reads as none.
		final ClanRules.SiegeSave save = new ClanRules.SiegeSave(1, 2, 3, 4L, "Gludio", 0, 0, 0, "Gludio", 0.9, 1.4, 0, 0.05, 1.0, 1.0, 0.0, 1.0, List.of(7L), List.of(9L), Map.of(), 0.3);
		final String line = ClanRules.encodeSieges(new ClanRules.SiegeBook(List.of(save), Map.of()));
		check("the defenders' fall chance is saved and read back", ClanRules.decodeSieges(line).assaults().get(0).defenderFall() == 0.3);
		final String noTank = line.substring(0, line.lastIndexOf('\t')) + "\n";
		final String old = noTank.substring(0, noTank.lastIndexOf('\t')) + "\n";
		check("a save from before the fall chance reads as none", (ClanRules.decodeSieges(old).assaults().size() == 1) && (ClanRules.decodeSieges(old).assaults().get(0).defenderFall() == 0.0));
		final ClanRules.SiegeSave tanked = new ClanRules.SiegeSave(1, 2, 3, 4L, "Gludio", 0, 0, 0, "Gludio", 0.9, 1.4, 0, 0.05, 1.0, 1.0, 0.0, 1.0, List.of(7L), List.of(9L), Map.of(), 0.3, 7L);
		check("the siege's tank is saved and read back; a save from before it reads as none", (ClanRules.decodeSieges(ClanRules.encodeSieges(new ClanRules.SiegeBook(List.of(tanked), Map.of()))).assaults().get(0).tankId() == 7L) && (ClanRules.decodeSieges(noTank).assaults().get(0).tankId() == 0L) && (ClanRules.decodeSieges(noTank).assaults().get(0).defenderFall() == 0.3));
	}

	private static void testSiegeMana(RaidPlanner.Boss boss, List<RaidPlanner.Member> team, RaidPlanner.Params params)
	{
		// A member's MP (cold sim 4.0), off its window's phases: burst while its MP lasts (from the share it has), steady pace after, back in rests, at least
		// the respawn MP at the flag; no extra cut on top of the phases.
		final RaidPlanner.Mana mana = new RaidPlanner.Mana(new RaidPlanner.Phase(85.0, 10.0, 0.5), 1000.0, 0.15); // 850 MP in an 85 s burst: out at 15%
		check("a member's burst lasts as long as its MP share lets it", (Math.abs(mana.outAt() - 0.15) < 1e-12) && (Math.abs(mana.burstFrom(1.0) - 85.0) < 1e-9) && (Math.abs(mana.burstFrom(0.5) - 35.0) < 1e-9) && (mana.burstFrom(0.1) == 0.0) && (Math.abs(mana.lostSeconds(0.5) - 50.0) < 1e-9));
		check("its MP falls at the burst rate, then holds where it ran out", (Math.abs(mana.spent(1.0, 50.0) - 0.5) < 1e-12) && (Math.abs(mana.spent(0.5, 100.0) - 0.15) < 1e-12) && (mana.spent(0.1, 10.0) == 0.1));
		final RaidPlanner.Mana unmeasured = new RaidPlanner.Mana(RaidPlanner.Phase.flat(5.0), 1000.0, 0.15);
		check("a window whose MP never ran out runs out at the reserve; one that spends none never does", (Math.abs(unmeasured.burstFrom(1.0) - 170.0) < 1e-9) && (new RaidPlanner.Mana(RaidPlanner.Phase.flat(0.0), 1000.0, 0.15).burstFrom(0.0) == Double.POSITIVE_INFINITY));
		// The dealers fight in phases (their burst while their MP lasts from full, their steady pace after).
		final List<RaidPlanner.Member> phased = new ArrayList<>();
		final Map<Long, RaidPlanner.Mana> dealers = new HashMap<>();
		long dealerId = -1;
		long healerId = -1;
		for (RaidPlanner.Member m : team)
		{
			if (m.seat() == RaidPlanner.Seat.DAMAGE)
			{
				final RaidPlanner.Phase phase = new RaidPlanner.Phase(85.0, m.dps(), m.dps() * 0.3);
				phased.add(new RaidPlanner.Member(m.id(), m.seat(), m.dps(), m.hp(), m.pDef(), m.healPerSecond(), m.buff(), m.plainDps(), m.shotSeconds(), m.potionHps(), m.potionSeconds(), phase, phase));
				dealers.put(m.id(), mana);
				dealerId = m.id();
				continue;
			}
			if (m.seat() == RaidPlanner.Seat.HEALER)
			{
				healerId = m.id();
				dealers.put(m.id(), mana); // a healer's entry is not used: its MP is the heal time (healerMp)
			}
			phased.add(m);
		}
		final long halfId = dealerId;
		final RaidPlanner.Member cut = RaidPlanner.atMp(phased, new RaidPlanner.State(1.0, 1.0, 1.0, Map.of(dealerId, 0.5)), dealers).stream().filter(m -> m.id() == halfId).findFirst().get();
		check("a dealer at half MP bursts only until its MP is out (35 s of the 85), then fights at its steady pace", (Math.abs(cut.shotPhase().burstSeconds() - 35.0) < 1e-9) && (cut.shotPhase().steadyRate() == cut.plainPhase().steadyRate()));
		final double raid = RaidPlanner.fight(boss, phased, params).killSeconds();
		final RaidPlanner.Siege oneFromFull = RaidPlanner.fightWaves(List.of(boss), phased, params, new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, Map.of(), 0.0, RaidPlanner.State.WHOLE, null, dealers));
		check("a wave from full MP is fought as the raid planner fights it: no extra cut on the phases (" + Math.round(raid) + " s)", (raid > 85.0) && (Math.abs(oneFromFull.killSeconds() - raid) < 1e-6));
		// A wave started at half MP with no MP regen to rest on (sitting regen 0): fought slower than from full.
		final Map<Long, RaidPlanner.Recovery> noMpBack = new HashMap<>();
		final Map<Long, Double> halfMp = new HashMap<>();
		for (RaidPlanner.Member m : phased)
		{
			noMpBack.put(m.id(), new RaidPlanner.Recovery(1e9, 0.0, 1000.0, 1000.0));
			if (m.seat() == RaidPlanner.Seat.DAMAGE)
			{
				halfMp.put(m.id(), 0.5);
			}
		}
		final RaidPlanner.Siege fromFull = RaidPlanner.fightWaves(List.of(boss), phased, params, new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, noMpBack, 0.0, RaidPlanner.State.WHOLE, null, dealers));
		final RaidPlanner.Siege fromHalf = RaidPlanner.fightWaves(List.of(boss), phased, params, new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, noMpBack, 0.0, new RaidPlanner.State(1.0, 1.0, 1.0, halfMp), null, dealers));
		check("dealers that start a wave at half MP (none back in the rest) kill it slower than from full (" + Math.round(fromFull.killSeconds()) + " s, " + Math.round(fromHalf.killSeconds()) + " s)", fromHalf.killSeconds() > fromFull.killSeconds());
		check("the waves' whole time (the rests' budget) is MP-paced: the second wave from where the first left the MP", (RaidPlanner.wholeSeconds(List.of(boss, boss), phased, params, null, dealers) > RaidPlanner.wholeSeconds(List.of(boss, boss), phased, params, null)) && (Math.abs(RaidPlanner.wholeSeconds(List.of(boss), phased, params, null, dealers) - raid) < 1e-6));
		final RaidPlanner.State spent = RaidPlanner.after(RaidPlanner.State.WHOLE, new RaidPlanner.Team(team, 60.0, 2.0, 1.0, 0.0, 0.0), 60.0, 240.0, Map.of(dealerId, mana));
		check("a fight spends each followed member's MP at its burst rate", (Math.abs(spent.mpOf(dealerId) - 0.4) < 1e-12) && (spent.mpOf(healerId) == 1.0) && (Math.abs(spent.healerMp() - 0.75) < 1e-12));
		final Map<Long, RaidPlanner.Recovery> recovery = new HashMap<>();
		for (RaidPlanner.Member m : team)
		{
			recovery.put(m.id(), new RaidPlanner.Recovery(10.0, 5.0, 1000.0, 1000.0));
		}
		final RaidPlanner.Rested sat = RaidPlanner.rest(team, spent, recovery, 1e9);
		check("the team rests until a dealer's MP is back too (600 MP at 5 a second)", (Math.abs(sat.seconds() - 120.0) < 1e-6) && (sat.state().mpOf(dealerId) == 1.0));
		final RaidPlanner.Rested cutShort = RaidPlanner.rest(team, spent, recovery, 60.0);
		check("a rest cut short leaves the dealer's MP part way back", Math.abs(cutShort.state().mpOf(dealerId) - 0.7) < 1e-9);
		final RaidPlanner.Rested unknown = RaidPlanner.rest(team, spent, Map.of(-1L, new RaidPlanner.Recovery(10.0, 5.0, 1000.0, 1000.0)), 1e9);
		check("a dealer with no regen read stands up whole, as the others", (unknown.seconds() == 0.0) && (unknown.state().mpOf(dealerId) == 1.0));
		// Coming back from the flag with the respawn MP floor (Player.ini RespawnRestoreMP) on a dealer that fell dry.
		final RaidPlanner.Boss swarm = new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 30.0, false, 50_000.0)));
		final RaidPlanner.Mana thirsty = new RaidPlanner.Mana(new RaidPlanner.Phase(10.0, 100.0, 0.0), 1000.0, 0.15); // its whole MP in 10 s
		final List<RaidPlanner.Member> mostlySteady = new ArrayList<>(); // dealers that keep 90% of their pace once dry: the swarm is still taken
		for (RaidPlanner.Member m : team)
		{
			mostlySteady.add((m.seat() != RaidPlanner.Seat.DAMAGE) ? m : new RaidPlanner.Member(m.id(), m.seat(), m.dps(), m.hp(), m.pDef(), m.healPerSecond(), m.buff(), m.plainDps(), m.shotSeconds(), m.potionHps(), m.potionSeconds(), new RaidPlanner.Phase(85.0, m.dps(), m.dps() * 0.9), new RaidPlanner.Phase(85.0, m.dps(), m.dps() * 0.9)));
		}
		final RaidPlanner.Siege floor = RaidPlanner.fightWaves(List.of(swarm), mostlySteady, params, new RaidPlanner.Terms(0.0, 100, 0.0, List.of(), 0.65, 0.5, Map.of(), 0.0, RaidPlanner.State.WHOLE, null, Map.of(dealerId, thirsty)));
		final RaidPlanner.Siege noFloor = RaidPlanner.fightWaves(List.of(swarm), mostlySteady, params, new RaidPlanner.Terms(0.0, 100, 0.0, List.of(), 0.65, 0.0, Map.of(), 0.0, RaidPlanner.State.WHOLE, null, Map.of(dealerId, thirsty)));
		check("a dealer that rises at its flag has at least the respawn MP: it falls no more often than one that rises dry (" + floor.winChance() + ", " + floor.wipes() + " / " + noFloor.wipes() + ")", (floor.winChance() == 1.0) && (floor.wipes() <= noFloor.wipes()));
		// Rooted guards (siege_waves.tsv in_reach): a row's guards that land plain hits; all of them when the column is missing.
		final Map<Integer, ClanRules.SiegeProfile> reach = ClanRules.siegeProfiles(List.of("h", "1\tGludio\t-18113\t107972\t-2480\t1\t35080\t8\t0\t0\t0\t120\t0\t0\t0\t1200\t3", "1\tGludio\t-18113\t107972\t-2480\t1\t35081\t4\t0\t0\t0\t120\t0\t0\t0\t1200\t4", "1\tGludio\t-18113\t107972\t-2480\t2\t35082\t2\t0\t0\t0\t150", "1\tGludio\t-18113\t107972\t-2480\t3\t19210002\t1\t633000.0\t644.0\t518.0\t837\t0\t0\t0\t1200\t0"));
		final List<ClanRules.SiegeWave> rows = reach.get(1).waves();
		check("a siege profile reads how many of each kind reach the route, every guard without the column", (rows.get(0).hittingOf(35080) == 3) && (rows.get(0).hittingOf(35081) == 4) && (rows.get(0).guards().get(35080) == 8) && (rows.get(1).hittingOf(35082) == 2) && (rows.get(2).door() == 19210002) && (rows.get(0).hittingOf(1) == 0));
		// Rooted guards' skills (skill_reach): how many of a row's guards can cast each skill; every guard every skill without the column; none for "-".
		final Map<Integer, ClanRules.SiegeProfile> casts = ClanRules.siegeProfiles(List.of("h", "1\tGludio\t-18113\t107972\t-2480\t1\t35080\t8\t0\t0\t0\t120\t0\t0\t0\t1200\t3\t4026:5", "1\tGludio\t-18113\t107972\t-2480\t1\t35081\t4\t0\t0\t0\t120\t0\t0\t0\t1200\t4\t-", "1\tGludio\t-18113\t107972\t-2480\t2\t35080\t2\t0\t0\t0\t150\t0\t0\t0\t1200\t2", "1\tGludio\t-18113\t107972\t-2480\t3\t19210002\t1\t633000.0\t644.0\t518.0\t837\t0\t0\t0\t1200\t0\t-"));
		final List<ClanRules.SiegeWave> castRows = casts.get(1).waves();
		check("a siege profile reads how many of each kind cast each skill", (castRows.get(0).castingOf(35080, 4026) == 5) && (castRows.get(0).castingOf(35080, 4027) == 0) && (castRows.get(0).castingOf(35081, 4027) == 0) && (castRows.get(1).castingOf(35080, 4026) == 2) && (castRows.get(2).door() == 19210002));
		// skill_melee: how many cast each skill in melee; none without the column.
		final List<ClanRules.SiegeWave> meleeRows = ClanRules.siegeProfiles(List.of("h", "1\tGludio\t-18113\t107972\t-2480\t1\t35080\t8\t0\t0\t0\t120\t0\t0\t0\t1200\t3\t4026:2\t4026:9")).get(1).waves();
		check("a siege profile reads how many cast each skill in melee (at most the row's guards), none without the column", (meleeRows.get(0).meleeCastingOf(35080, 4026) == 8) && (meleeRows.get(0).castingOf(35080, 4026) == 2) && (castRows.get(0).meleeCastingOf(35080, 4026) == 0));
	}

	private static void testSiegeReviewFixes(RaidPlanner.Boss boss, List<RaidPlanner.Member> team, RaidPlanner.Params params)
	{
		// A member with no regen never gets back what it lacks: the rest runs to the budget and its share stays, the others still recover.
		final Map<Long, RaidPlanner.Recovery> recovery = new HashMap<>();
		for (RaidPlanner.Member m : team)
		{
			recovery.put(m.id(), new RaidPlanner.Recovery((m.seat() == RaidPlanner.Seat.TANK) ? 0.0 : 10.0, 5.0, 1000.0, 1000.0));
		}
		final RaidPlanner.Rested stuck = RaidPlanner.rest(team, new RaidPlanner.State(0.5, 0.5, 1.0), recovery, 120.0);
		check("a tank with no regen is not whole at once: the rest is cut by the budget and its HP stays", (stuck.seconds() == 120.0) && (stuck.state().tankHp() == 0.5) && (stuck.state().othersHp() == 1.0));
		final Map<Long, RaidPlanner.Recovery> missing = new HashMap<>(recovery);
		missing.remove(team.get(0).id());
		missing.put(-1L, new RaidPlanner.Recovery(10.0, 5.0, 1000.0, 1000.0)); // not empty: bodies are known, the tank's is not
		final RaidPlanner.Rested unread = RaidPlanner.rest(team, new RaidPlanner.State(0.5, 1.0, 1.0), missing, 60.0);
		check("a member missing from the regen is unknown: it stands up whole and holds nobody's rest up", (unread.seconds() == 0.0) && (unread.state().tankHp() == 1.0));
		final Map<Long, RaidPlanner.Recovery> oneMissing = new HashMap<>(recovery);
		oneMissing.remove(team.get(team.size() - 1).id());
		final RaidPlanner.Rested others = RaidPlanner.rest(team, new RaidPlanner.State(1.0, 0.5, 1.0), oneMissing, 1e9);
		check("one member without a regen record does not stop the others resting", (others.seconds() == 50.0) && (others.state().othersHp() == 1.0));
		// A tank with no HP left lasts nothing, even when nothing hits it (was 0 / 0 = NaN).
		final RaidPlanner.Boss gate = new RaidPlanner.Boss(1, 600_000.0, 0.0, 0.1);
		final RaidPlanner.Team dead = RaidPlanner.fight(gate, RaidPlanner.withState(team, new RaidPlanner.State(0.0, 1.0, 1.0)), params);
		check("a tank at 0 HP has ratio 0 and no win chance", (dead.ratio() == 0.0) && (dead.winChance() == 0.0));
		final RaidPlanner.Terms startDead = new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, recovery, 0.0, new RaidPlanner.State(0.0, 1.0, 1.0)); // the tank has no regen: it cannot rest back up
		final RaidPlanner.Siege lostAtGate = RaidPlanner.fightWaves(List.of(gate), team, params, startDead);
		check("a siege that starts with a dead tank is lost, not NaN", (lostAtGate.winChance() == 0.0) && !Double.isNaN(lostAtGate.ratio()));
		// An infinite paper time comes home at the siege's end, not at an overflowed time.
		check("an infinite paper time is clamped to the siege time left", ClanRules.siegeEndAt(1_000L, 7_200_000L, Double.POSITIVE_INFINITY, 180_000L) == 7_201_000L);
		check("a NaN paper time is the siege time left", ClanRules.siegeEndAt(1_000L, 7_200_000L, Double.NaN, 180_000L) == 7_201_000L);
		check("a short paper time plus the engraving", ClanRules.siegeEndAt(1_000L, 7_200_000L, 600.0, 180_000L) == 781_000L);
		// A lost siege pays no guard experience, whatever its paper chance (as a lost raid); a win pays every wave.
		check("a lost siege pays no waves' experience", ClanRules.expWaves(false, 5) == 0);
		check("a won siege pays every wave's experience", ClanRules.expWaves(true, 5) == 5);
	}

	private static void testSiegeRests(RaidPlanner.Boss boss, List<RaidPlanner.Member> team, RaidPlanner.Params params, RaidPlanner.Boss swarm)
	{
		// Magic is counted against M.Def.
		final RaidPlanner.Boss mage = new RaidPlanner.Boss(1, 400_000.0, 0.0, 0.5, List.of(new RaidPlanner.Strike(0.0, 4.0, true, 0.0, 0.0, 0.0, 1500.0)));
		final List<RaidPlanner.Member> warded = new ArrayList<>();
		for (RaidPlanner.Member m : team)
		{
			warded.add(m.withMDef(m.pDef() * 3.0));
		}
		check("a guard's magic hurts less a team with more M.Def", RaidPlanner.fight(mage, warded, params).ratio() > RaidPlanner.fight(mage, team, params).ratio());
		check("a member with no M.Def given takes magic on its P.Def", new RaidPlanner.Member(1, RaidPlanner.Seat.TANK, 1.0, 1.0, 700.0, 0.0, 1.0).mDef() == 700.0);
		// The defending clan's healers heal its side: it takes longer to kill.
		final RaidPlanner.Boss healed = new RaidPlanner.Boss(1, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(0.0, 0.0, false, 0.0, 0.0, 200.0)), params.healSeconds());
		check("a side that heals takes longer to kill", RaidPlanner.fight(healed, team, params).killSeconds() > RaidPlanner.fight(boss, team, params).killSeconds());
		// Rests: the slowest member decides, cut by the time left.
		final Map<Long, RaidPlanner.Recovery> recovery = new HashMap<>();
		for (RaidPlanner.Member m : team)
		{
			recovery.put(m.id(), new RaidPlanner.Recovery(10.0, 5.0, 1000.0, 1000.0));
		}
		final RaidPlanner.Rested full = RaidPlanner.rest(team, new RaidPlanner.State(0.5, 1.0, 1.0), recovery, 1e9);
		check("a tank at half HP sits until it is whole (500 HP at 10 a second)", (Math.abs(full.seconds() - 50.0) < 1e-6) && (full.state().tankHp() == 1.0));
		final RaidPlanner.Rested cut = RaidPlanner.rest(team, new RaidPlanner.State(0.5, 1.0, 0.0), recovery, 20.0);
		check("a rest cut short leaves the team hurt (20 s: 200 HP and 100 MP back)", (cut.seconds() == 20.0) && (Math.abs(cut.state().tankHp() - 0.7) < 1e-9) && (Math.abs(cut.state().healerMp() - 0.1) < 1e-9));
		check("with no bodies to read the team stands up whole at once", RaidPlanner.rest(team, new RaidPlanner.State(0.1, 0.1, 0.1), Map.of(), 1e9).equals(new RaidPlanner.Rested(0.0, RaidPlanner.State.WHOLE)));
		final RaidPlanner.Terms resting = new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, recovery, 0.0, RaidPlanner.State.WHOLE);
		final RaidPlanner.Siege rested = RaidPlanner.fightWaves(List.of(boss, boss), team, params, resting);
		final RaidPlanner.Siege whole = RaidPlanner.fightWaves(List.of(boss, boss), team, params, -1.0, 2);
		check("between waves the team rests, and the rest counts in the siege's time", (rested.restSeconds() > 0.0) && (Math.abs(rested.killSeconds() - whole.killSeconds()) < 1e-6) && (rested.seconds() > whole.seconds()));
		final RaidPlanner.Boss hitter = new RaidPlanner.Boss(25202, 400_000.0, 2400.0, 0.5, List.of(new RaidPlanner.Strike(1500.0, 3.1, false))); // the tank holds, losing HP
		final RaidPlanner.Siege hitWhole = RaidPlanner.fightWaves(List.of(hitter, hitter), team, params, -1.0, 2);
		final RaidPlanner.Siege hurried = RaidPlanner.fightWaves(List.of(hitter, hitter), team, RaidPlanner.withTimes(params, params.healSeconds(), hitWhole.killSeconds() * 1.0001), resting);
		final RaidPlanner.Siege calm = RaidPlanner.fightWaves(List.of(hitter, hitter), team, RaidPlanner.withTimes(params, params.healSeconds(), 1e9), resting);
		check("with no time to rest the next wave starts hurt", (hurried.restSeconds() < 1.0) && (hurried.ratio() < calm.ratio()) && (calm.restSeconds() > 0.0));
		final RaidPlanner.Team second = RaidPlanner.fight(boss, team, params);
		// Comebacks: a buff round before the first wave and after each wipe, the wait at the flag and the walk back.
		final RaidPlanner.Terms comeback = new RaidPlanner.Terms(1.0, 100, 2.0, List.of(3.0), 0.65, 0.0, Map.of(), 0.0, RaidPlanner.State.WHOLE);
		final RaidPlanner.Siege fell = RaidPlanner.fightWaves(List.of(swarm), team, params, comeback);
		check("each wipe costs a buff round, the wait at the flag and the walk back", (fell.wipes() >= 1) && (Math.abs(fell.buffSeconds() - (2.0 * (1 + fell.wipes()))) < 1e-6) && (Math.abs(fell.restSeconds() - ((1.0 + 3.0) * fell.wipes())) < 1e-6) && (fell.winChance() == 1.0));
		check("and a siege that cannot fit them in its time is lost", RaidPlanner.fightWaves(List.of(swarm), team, RaidPlanner.withTimes(params, params.healSeconds(), fell.seconds() - 1.0), comeback).winChance() == 0.0);
		check("a siege that wins took every wave", (rested.wavesCleared() == 2) && (RaidPlanner.fightWaves(List.of(boss, new RaidPlanner.Boss(2, 1e12, 2400.0, 0.5)), team, params, -1.0, 2).wavesCleared() == 1));
		// A clash winner goes on from where the clash left it: hurt, and its time counted.
		final RaidPlanner.Terms afterClash = new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, Map.of(), 300.0, new RaidPlanner.State(0.3, 0.5, 0.2));
		final RaidPlanner.Siege clashed = RaidPlanner.fightWaves(List.of(boss), team, params, afterClash);
		check("a clash's time counts in the siege's", Math.abs(clashed.killSeconds() - (300.0 + second.killSeconds())) < 1e-6);
		final RaidPlanner.Terms hurtNoRest = new RaidPlanner.Terms(-1.0, 2, 0.0, List.of(), 1.0, 1.0, recovery, 0.0, new RaidPlanner.State(0.3, 0.5, 0.2));
		final RaidPlanner.Team hitOnce = RaidPlanner.fight(hitter, team, params);
		check("a team that cannot rest after a clash fights the waves hurt", RaidPlanner.fightWaves(List.of(hitter), team, RaidPlanner.withTimes(params, params.healSeconds(), hitOnce.killSeconds() * 1.0001), hurtNoRest).ratio() < hitOnce.ratio());
		final List<RaidPlanner.Member> lost = new ArrayList<>(team.subList(0, team.size() - 2));
		check("a clash winner that lost members is slower on the waves", RaidPlanner.fightWaves(List.of(boss), lost, params, -1.0, 2).killSeconds() > second.killSeconds());
		final RaidPlanner.State after = RaidPlanner.after(RaidPlanner.State.WHOLE, new RaidPlanner.Team(team, 100.0, 2.0, 1.0, 0.4, 0.1), 60.0, 240.0);
		check("a fight leaves the HP it took and the healers' MP its healing used", (Math.abs(after.tankHp() - 0.6) < 1e-9) && (Math.abs(after.othersHp() - 0.9) < 1e-9) && (Math.abs(after.healerMp() - 0.75) < 1e-9));
		// A siege under way and the paper chances survive a restart.
		final Map<Long, long[]> exp = new HashMap<>();
		exp.put(7L, new long[] { 1000L, 10L, 300L, 3L });
		final ClanRules.SiegeSave save = new ClanRules.SiegeSave(1, 268_435_457, 0, 123_456_789L, "Gludio", -18113, 107972, -2480, "Gludio", 0.9, 1.4, 2, 0.05, 240.0, 900.0, 0.0, 300.0, List.of(7L, 8L), List.of(9L), exp);
		final ClanRules.SiegeBook back = ClanRules.decodeSieges(ClanRules.encodeSieges(new ClanRules.SiegeBook(List.of(save), Map.of((1L << 32) | 5L, 0.85))) + "assault\tbroken\n");
		final ClanRules.SiegeSave read = back.assaults().isEmpty() ? null : back.assaults().get(0);
		check("a siege under way is saved and read back (a broken line is skipped)", (back.assaults().size() == 1) && (read.castleId() == 1) && (read.clanId() == 268_435_457) && (read.endAt() == 123_456_789L) && read.town().equals("Gludio") && (read.z() == -2480) && (read.wipes() == 2) && (read.restSeconds() == 300.0) && read.members().equals(List.of(7L, 8L)) && read.defenders().equals(List.of(9L)) && (read.exp().get(7L)[2] == 300L));
		check("the paper chances are saved and read back", Double.valueOf(0.85).equals(back.strength().get((1L << 32) | 5L)));
	}

	private static void testColdFishing()
	{
		// One fish of each level and group: 20 s to the first bite with a 10 s start, a 30 s fight (45 s a cast).
		final ColdFishing.Table table = (level, group) -> List.of(new ColdFishing.Fish(6400 + level, 10, 30));
		check("Fishing Expertise follows the skill tree (1 at level 1, 14 at 40, 27 at 79 and up)", (ColdFishing.expertise(1) == 1) && (ColdFishing.expertise(40) == 14) && (ColdFishing.expertise(80) == 27));
		final ColdFishing.Trip hour = ColdFishing.trip(40, 3_600_000L, 1000, table, new Random(1));
		check("an hour of fishing is 80 casts of 45 s (" + hour.casts() + "), the last ending past the hour, and lands about three in four that are not a monster (" + hour.catches() + ")", (hour.casts() == 80) && (hour.ms() >= 3_600_000L) && (hour.catches() > 40) && (hour.catches() < 70));
		final ColdFishing.Trip few = ColdFishing.trip(40, 3_600_000L, 5, table, new Random(1));
		check("it stops when the lures run out", few.casts() == 5);
		check("the fish caught are those of its expertise level and the next ones (14 +/- 1 at level 40)", hour.caught().keySet().stream().allMatch(id -> (id >= 6413) && (id <= 6415)));
	}

	private static void testRaidStats()
	{
		final RaidStats stats = new RaidStats(20);
		for (int i = 0; i < 20; i++)
		{
			stats.record(25001, "Greyclaw Kutus", 23, 0.8, false, 6, 300.0, 1.2);
		}
		final RaidStats.Line deadly = stats.line(25001);
		check("it counts the fights, wins and the wins expected", (deadly.attempts() == 20) && (deadly.wins() == 0) && (Math.abs(deadly.expectedWins() - 16.0) < 1e-9));
		check("20 losses at an 80% chance is an outlier, deadlier than modeled", (deadly.z() < -RaidStats.OUTLIER_Z) && (deadly.flag() != null) && deadly.flag().startsWith("Deadlier"));
		check("it raises one alert for it", stats.takeAlerts().size() == 1);
		stats.record(25001, "Greyclaw Kutus", 23, 0.8, false, 6, 300.0, 1.2);
		check("and does not repeat the alert while it stays an outlier", stats.takeAlerts().isEmpty());
		final RaidStats fair = new RaidStats(20);
		for (int i = 0; i < 20; i++)
		{
			fair.record(25002, "Fair", 30, 0.8, i % 5 != 0, 7, 400.0, 1.0); // 16 wins in 20, as predicted
		}
		check("results as predicted are not flagged", (fair.line(25002).flag() == null) && fair.takeAlerts().isEmpty());
		final RaidStats few = new RaidStats(20);
		for (int i = 0; i < 4; i++)
		{
			few.record(25003, "Few", 30, 0.8, false, 7, 400.0, 1.0);
		}
		check("a few fights are not enough to call an outlier", few.line(25003).flag() == null);
		final RaidStats easy = new RaidStats(20);
		for (int i = 0; i < 20; i++)
		{
			easy.record(25004, "Easy", 30, 0.3, true, 7, 400.0, 1.0);
		}
		check("wins where the model said they would lose is an easier boss than modeled", (easy.line(25004).flag() != null) && easy.line(25004).flag().startsWith("Easier"));
		check("only the latest fights count: the window slides", (stats.line(25001).recentAttempts() == 20) && (stats.line(25001).attempts() == 21));
		check("the most out of line boss comes first", stats.lines().get(0).id() == 25001);
		final RaidStats copy = new RaidStats(20);
		copy.decode(stats.encode());
		check("the figures read back from their text", (copy.line(25001) != null) && (copy.line(25001).attempts() == 21) && (copy.line(25001).recentAttempts() == 20) && (copy.line(25001).flag() != null) && "Greyclaw Kutus".equals(copy.line(25001).name()));
		check("a boss that was already an outlier before a restart does not alert again", copy.takeAlerts().isEmpty() && copy.line(25001).flag() != null);
		copy.decode("junk\n25009|Bad|x");
		check("garbage reads as nothing", copy.lines().isEmpty());
		check("the JSON lists the bosses and their flags", stats.toJson().contains("\"id\":25001") && stats.toJson().contains("\"flag\":\"Deadlier"));
	}

	private static List<RaidPlanner.Member> noBuffer(List<RaidPlanner.Member> pool)
	{
		final List<RaidPlanner.Member> list = new ArrayList<>(pool);
		list.removeIf(m -> m.seat() == RaidPlanner.Seat.BUFFER);
		return list;
	}

	private static void testShotDemand()
	{
		final ShotDemand demand = new ShotDemand();
		// Giran's hunters: 600 shots fired in the first hour, then 900 fired of 1500 wanted in the second.
		demand.record("Giran", 1463, 600, 600, 0L);
		demand.record("Giran", 1463, 900, 1500, HOUR + (HOUR / 2));
		demand.record("Giran", 1464, 100, 100, HOUR + 10L);
		demand.record("Aden", 1463, 50, 50, HOUR + 10L);
		final ShotDemand.Rate full = demand.perHour("Giran", 1463, 2, 2 * HOUR - 1L);
		check("shots fired per hour over a window", (Math.abs(full.fired() - 750.0) < 1e-3) && (Math.abs(full.wanted() - 1050.0) < 1e-3));
		check("shots wanted but missed are the difference", Math.abs(full.missed() - 300.0) < 1e-3);
		check("the most recent hour alone", Math.abs(demand.perHour("Giran", 1463, 1, 2 * HOUR - 1L).fired() - 900.0) < 1e-3);
		check("a town and an item are kept apart", (Math.abs(demand.perHour("Aden", 1463, 2, 2 * HOUR - 1L).fired() - 25.0) < 1e-3) && (demand.perHour("Aden", 1464, 2, 2 * HOUR - 1L).wanted() == 0.0));
		check("a town lists the shots its hunters use", (demand.town("Giran", 2, 2 * HOUR - 1L).keySet().equals(java.util.Set.of(1463, 1464))) && demand.towns().equals(List.of("Aden", "Giran")));
		// A restart: saved after 2 hours, back 5 hours later; the downtime is cut out so the rate holds.
		final ShotDemand restored = new ShotDemand();
		final int read = restored.decode(demand.encode(2 * HOUR - 1L), 7 * HOUR - 1L);
		check("a saved demand reads back", read == 4);
		final ShotDemand.Rate again = restored.perHour("Giran", 1463, 2, 7 * HOUR - 1L);
		check("downtime does not sag the rate", (Math.abs(again.fired() - 750.0) < 1e-3) && (Math.abs(again.wanted() - 1050.0) < 1e-3));
		check("garbage decodes to nothing", (new ShotDemand().decode("junk", 0L) == 0) && (new ShotDemand().decode(null, 0L) == 0));
		final ShotDemand young = new ShotDemand();
		young.record("Dion", 1463, 300, 300, 0L);
		check("a younger tracker averages over the time it has run", Math.abs(young.perHour("Dion", 1463, 24, HOUR / 2).fired() - 600.0) < 1e-9);
		demand.record("Giran", 1463, 5, 3, 3 * HOUR);
		check("fired never counts above wanted", demand.perHour("Giran", 1463, 1, 3 * HOUR).fired() <= demand.perHour("Giran", 1463, 1, 3 * HOUR).wanted());
		check("no town means nothing is recorded", new ShotDemand().towns().isEmpty());
	}

	private static void testTownStock()
	{
		final DropYield.Rates plain = DropYield.Rates.plain();
		// A 10% x 50% drop of 1 item (id 1), a sure drop of 3 (id 3): a herb, a quest item and adena are not stocked.
		final List<DropYield.Drop> drops = List.of(new DropYield.Drop(57, 70, 100, 19, 29), new DropYield.Drop(1, 10, 50, 1, 1), new DropYield.Drop(3, 100, 100, 3, 3), new DropYield.Drop(8600, 20, 100, 1, 1), new DropYield.Drop(900, 100, 100, 2, 2));
		final Map<Integer, Double> counts = DropYield.counts(drops, List.of(), false, 20, 20, plain, ITEMS);
		check("item counts per kill are chance times the average amount", near(counts.get(1), 0.05) && near(counts.get(3), 3.0));
		check("adena, herbs and quest items are left out of the counts", counts.size() == 2);
		final DropYield.Yield yield = DropYield.perKill(drops, List.of(), false, 20, 20, plain, ITEMS);
		check("loot value is the counts times their shop prices", near(yield.loot(), (0.05 * 100) + (3.0 * 100)));

		final TownStock stock = new TownStock();
		check("a new stock is empty and clean", (stock.count("Giran", 3) == 0) && !stock.dirty());
		stock.deposit("Giran", 5L, counts, 10, new java.util.Random(1));
		check("a sure drop adds up exactly", stock.count("Giran", 3) == 30);
		check("a deposit marks the stock changed", stock.dirty());
		stock.clean();
		check("clean clears the changed mark", !stock.dirty());
		stock.deposit(null, 5L, counts, 10, new java.util.Random(1));
		stock.deposit("Giran", 5L, counts, 0, new java.util.Random(1));
		check("no town or no kills deposits nothing", !stock.dirty());
		final java.util.Random random = new java.util.Random(7);
		for (int i = 0; i < 2000; i++)
		{
			stock.deposit("Aden", 9L, counts, 1, random);
		}
		final long rare = stock.count("Aden", 1);
		check("a rare drop averages out over many spans", (rare > 70) && (rare < 130));
		check("towns are kept apart", (stock.count("Giran", 3) == 30) && (stock.count("Aden", 3) == 6000) && (stock.totals().size() == 2));
		stock.deposit("Giran", 6L, counts, 10, new java.util.Random(1));
		check("items stay with the bot that hunted them", (stock.count("Giran", 5L, 3) == 30) && (stock.count("Giran", 6L, 3) == 30) && (stock.count("Giran", 3) == 60) && (stock.count("Giran", 7L, 3) == 0));
		final List<TownStock.Listing> taken = stock.take("Giran", 3, 45);
		check("a sale takes from the owners in id order", (taken != null) && (taken.size() == 2) && (taken.get(0).owner() == 5L) && (taken.get(0).count() == 30) && (taken.get(1).owner() == 6L) && (taken.get(1).count() == 15));
		check("what is taken leaves the town", (stock.count("Giran", 3) == 15) && (stock.count("Giran", 5L, 3) == 0) && (stock.count("Giran", 6L, 3) == 15));
		check("a sale of more than the town holds takes nothing", (stock.take("Giran", 3, 16) == null) && (stock.count("Giran", 3) == 15));
		final List<Long> shares = TownStock.shares(taken, 1000);
		check("the buyer's payment is split by units and adds up", (shares.get(0) == 666L) && (shares.get(1) == 334L) && (shares.stream().mapToLong(Long::longValue).sum() == 1000));
		final TownStock clearing = new TownStock();
		clearing.add("Giran", 5L, 3, 100);
		clearing.add("Giran", 6L, 3, 1);
		final List<TownStock.Listing> cleared = clearing.decay(0.5, new java.util.Random(1));
		check("clearing removes a share of each listing", (clearing.count("Giran", 5L, 3) == 50) && (cleared.get(0).owner() == 5L) && (cleared.get(0).count() == 50));
		final long left = clearing.count("Giran", 3);
		final long removed = clearing.decay(1.0, new java.util.Random(1)).stream().mapToLong(TownStock.Listing::count).sum();
		check("clearing all of it empties the town and reports what went", (removed == left) && (clearing.count("Giran", 3) == 0));
		stock.restore(taken);
		check("a sale that falls through puts the items back to their owners", (stock.count("Giran", 3) == 60) && (stock.count("Giran", 5L, 3) == 30) && (stock.count("Giran", 6L, 3) == 30));
		check("the listings list every owner's items", stock.listings().stream().filter(listing -> listing.town().equals("Giran") && (listing.itemId() == 3)).count() == 2);
		// FPC-303: a save writes only what changed, and an emptied listing comes back with 0 so its row is deleted.
		final TownStock saved = new TownStock();
		saved.add("Giran", 5L, 3, 10);
		saved.add("Giran", 6L, 3, 10);
		saved.changes();
		check("changes are taken once", saved.changes().isEmpty() && !saved.dirty());
		saved.take("Giran", 3, 15);
		final List<TownStock.Listing> changes = saved.changes();
		check("a sold-out listing is reported with a count of 0", (changes.size() == 2) && changes.stream().anyMatch(listing -> (listing.owner() == 5L) && (listing.count() == 0)) && changes.stream().anyMatch(listing -> (listing.owner() == 6L) && (listing.count() == 5)));
		saved.unsaved(changes);
		check("a failed save keeps the changes for the next one", saved.dirty() && (saved.changes().size() == 2));
		saved.decay(1.0, new java.util.Random(1));
		check("a cleared listing is reported with a count of 0", saved.changes().stream().allMatch(listing -> listing.count() == 0));
		// Phase 2: what the trader owns sells after the bots' own listings, and a crafter's piece is taken only from her.
		final TownStock shelf = new TownStock();
		shelf.add("Giran", TownStock.TRADER, 3, 5);
		shelf.add("Giran", 7L, 3, 2);
		final List<TownStock.Listing> bought = shelf.take("Giran", 3, 3);
		check("a sale takes a bot's own listing before the trader's", (bought.size() == 2) && (bought.get(0).owner() == 7L) && (bought.get(0).count() == 2) && (bought.get(1).owner() == TownStock.TRADER) && (bought.get(1).count() == 1));
		check("an owner's piece is taken only from that owner", (shelf.take("Giran", 7L, 3, 1) == null) && (shelf.count("Giran", TownStock.TRADER, 3) == 4) && (shelf.take("Giran", TownStock.TRADER, 3, 4).get(0).count() == 4) && (shelf.count("Giran", 3) == 0));
		check("a store asks 70 to 90% of the NPC shop's price for an item a shop sells", (TownStock.shopListPrice(100_000L, 50_000L, 120, 0.7) == 70_000L) && (TownStock.shopListPrice(100_000L, 50_000L, 120, 0.9) == 90_000L));
		check("but never below what the trader paid, so buying it to vendor never pays", (TownStock.shopListPrice(60_000L, 50_000L, 120, 0.7) == 60_000L) && (TownStock.shopListPrice(10L, 9L, 100, 0.7) == 10L));
		final TownStock restarted = new TownStock();
		shelf.add("Giran", TownStock.TRADER, 3, 6);
		shelf.listings().forEach(listing -> restarted.add(listing.town(), listing.owner(), listing.itemId(), listing.count()));
		check("the trader's stock comes back after a restart, owned by the trader", restarted.count("Giran", TownStock.TRADER, 3) == 6);
		saved.add("Giran", 5L, 3, 4);
		saved.clear();
		check("clear empties the stock and its changes, so a reload does not add the saved rows twice", (saved.count("Giran", 3) == 0) && !saved.dirty() && saved.listings().isEmpty());
	}

	private static void testDropYield()
	{
		final DropYield.Rates plain = DropYield.Rates.plain();
		// Adena: a 70% group, 19 to 29 each (24 on average). Loot: 10% x 50% for an item a shop pays 100 for. A herb and a
		// quest item drop too but are worth nothing.
		final List<DropYield.Drop> drops = List.of(new DropYield.Drop(57, 70, 100, 19, 29), new DropYield.Drop(1, 10, 50, 1, 1), new DropYield.Drop(8600, 20, 100, 1, 1), new DropYield.Drop(900, 100, 100, 2, 2));
		final DropYield.Yield yield = DropYield.perKill(drops, List.of(), false, 20, 20, plain, ITEMS);
		check("adena per kill is chance times the average amount", near(yield.adena(), 0.7 * 24));
		check("loot per kill is chance times the shop price, herbs and quest items excluded", near(yield.loot(), 0.05 * 100));

		// Three likely drops but a kill gives at most two: each is scaled down to fit.
		final List<DropYield.Drop> many = List.of(new DropYield.Drop(1, 90, 100, 1, 1), new DropYield.Drop(2, 90, 100, 1, 1), new DropYield.Drop(3, 90, 100, 1, 1));
		check("capped at two chance drops per kill", near(DropYield.perKill(many, List.of(), false, 20, 20, plain, ITEMS).loot(), 200));
		check("a sure drop is never capped", near(DropYield.perKill(List.of(new DropYield.Drop(1, 100, 100, 3, 3)), List.of(), false, 20, 20, plain, ITEMS).loot(), 300));

		final DropYield.Rates rated = new DropYield.Rates(2, 3, 1, 1, Map.of(57, 1f), Map.of(57, 5f), 0, DropYield.Gap.NONE, DropYield.Gap.NONE);
		final DropYield.Yield boosted = DropYield.perKill(drops, List.of(), false, 20, 20, rated, ITEMS);
		check("adena follows its own rates", near(boosted.adena(), 0.7 * 24 * 5));
		check("other drops follow the drop rates", near(boosted.loot(), 0.1 * 3 * 100));

		final DropYield.Gap gap = new DropYield.Gap(5, 10, 10);
		check("no gap penalty close in level", near(gap.chance(0), 100) && near(gap.chance(-5), 100));
		check("full gap penalty far below", near(gap.chance(-10), 10) && near(gap.chance(-30), 10));
		check("the gap penalty scales between", near(gap.chance(-7), 64));

		final List<DropYield.Drop> spoil = List.of(new DropYield.Drop(1, 100, 50, 2, 2));
		check("spoils count only for a spoiler", near(DropYield.perKill(List.of(), spoil, true, 20, 20, plain, ITEMS).loot(), 100) && near(DropYield.perKill(List.of(), spoil, false, 20, 20, plain, ITEMS).loot(), 0));
		check("spoiler classes", LivingSupplies.isSpoiler(53) && LivingSupplies.isSpoiler(54) && LivingSupplies.isSpoiler(55) && LivingSupplies.isSpoiler(117) && !LivingSupplies.isSpoiler(56));

		final DropYield.Yield average = DropYield.average(List.of(new DropYield.Yield(100, 10), new DropYield.Yield(20, 50)), List.of(3, 1));
		check("zone yield is weighted by spawn count", near(average.adena(), 80) && near(average.loot(), 20));
		check("nothing to average", DropYield.average(List.of(), List.of()) == DropYield.Yield.NONE);
	}

	private static void testLootSale() throws Exception
	{
		// 600 adena alone buys nothing, but it carries loot worth 20,000: it plans with what it will have after selling.
		final ColdLife.Context context = context(0);
		final ColdBot bot = bot(15, "Near Woods", 600L, 0L, 1L, 5000);
		bot.setLoot(20_000L);
		final List<DecisionLog.Event> events = new ArrayList<>();
		ColdLife.advance(bot, 0L, 0L, context, events);
		check("loot counts toward a supply trip", ColdLife.ESCAPING.equals(bot.getActivity()));
		ColdLife.advance(bot, 20_000L, 20_000L, context, events);
		final long errandsEnd = bot.getLeg().endAt();
		ColdLife.advance(bot, errandsEnd, errandsEnd - 20_000L, context, events);
		check("the loot is sold in town", (bot.getLoot() == 0L) && events.stream().anyMatch(e -> e.text().equals("Sold its loot in Alpha for 20,000 adena")));
		check("and the proceeds buy supplies", (bot.getPotions() == 5L) && (bot.getAdena() > 600L) && (bot.getAdena() < 20_600L));
	}

	private static void testColdRisk()
	{
		final ColdRisk.Params params = new ColdRisk.Params(0.3, 90_000L, 600_000L, 60_000L, 3_600_000L);
		// Melee (class 0), zone 10 to 20, stocked and geared.
		final ColdRisk.Danger middle = ColdRisk.danger(params, 15, 10, 20, 10, 1, 1, 0);
		check("the base rate in the middle of a zone", near(middle.deathsPerHour(), 0.3) && middle.reasons().isEmpty());
		final ColdRisk.Danger bottom = ColdRisk.danger(params, 10, 10, 20, 10, 1, 1, 0);
		check("twice as risky at the bottom of the zone", near(bottom.deathsPerHour(), 0.6) && bottom.reasons().contains("at the low end of the zone's levels"));
		check("half as risky at the top", near(ColdRisk.danger(params, 20, 10, 20, 10, 2, 2, 0).deathsPerHour(), 0.15));
		final ColdRisk.Danger bare = ColdRisk.danger(params, 15, 10, 20, 0, 0, 1, 0);
		check("no potions and old gear add up", near(bare.deathsPerHour(), 0.3 * 2 * 1.5) && bare.reasons().contains("out of potions") && bare.reasons().contains("gear behind its level"));
		check("tanks survive better, mages worse", near(ColdRisk.danger(params, 15, 10, 20, 10, 1, 1, 4).deathsPerHour(), 0.225) && near(ColdRisk.danger(params, 15, 10, 20, 10, 1, 1, 10).deathsPerHour(), 0.375));
		check("death chance over time", near(ColdRisk.deathChance(1.0, 3_600_000L), 1 - Math.exp(-1)) && near(ColdRisk.deathChance(0.3, 0L), 0));
		check("exp loss by level", near(ColdRisk.expLossPercent(10), 5.8) && near(ColdRisk.expLossPercent(80), 0.9) && near(ColdRisk.expLossPercent(95), 0));
		final double[] serverLoss = new double[81];
		java.util.Arrays.fill(serverLoss, 4.0);
		serverLoss[1] = 12.0;
		serverLoss[76] = 2.5;
		ColdRisk.setExpLossTable(serverLoss);
		check("exp loss reads the server table, capped at 10%", near(ColdRisk.expLossPercent(76), 2.5) && near(ColdRisk.expLossPercent(1), 10.0) && near(ColdRisk.expLossPercent(200), 4.0));
		ColdRisk.setExpLossTable(null);
		check("exp loss falls back to the estimate without a table", near(ColdRisk.expLossPercent(10), 5.8));
		check("mages rest half again as long", (ColdRisk.restMs(params, 10) == 90_000L) && (ColdRisk.restMs(params, 0) == 60_000L));

		final ColdRisk.State once = ColdRisk.died(ColdRisk.State.EMPTY, "Near Woods", 1_000L, params);
		check("one death is remembered, no avoidance yet", "Near Woods".equals(once.deathZone()) && (once.zoneDeaths() == 1) && !once.avoiding(1_000L));
		final ColdRisk.State twice = ColdRisk.died(once, "Near Woods", 2_000_000L, params);
		check("a second death there within the hour avoids the zone", twice.avoids("Near Woods", 2_000_000L) && !twice.avoids("Near Woods", 2_000_000L + 3_600_000L) && !twice.avoids("Far Hills", 2_000_000L));
		final ColdRisk.State apart = ColdRisk.died(once, "Near Woods", 1_000L + 3_600_000L, params);
		check("deaths far apart do not", !apart.avoiding(1_000L + 3_600_000L) && (apart.zoneDeaths() == 1));
		check("elsewhere starts a new count", ColdRisk.died(once, "Far Hills", 2_000L, params).zoneDeaths() == 1);
		check("round trip through the row text", ColdRisk.State.decode(twice.encode()).equals(twice) && ColdRisk.State.decode(once.withHunted(5L).encode()).equals(once.withHunted(5L)));
		check("bad text gives an empty state", (ColdRisk.State.decode("x|y") == ColdRisk.State.EMPTY) && (ColdRisk.State.decode(null) == ColdRisk.State.EMPTY) && (ColdRisk.State.decode("a|b|c|d|e|f") == ColdRisk.State.EMPTY));
	}

	private static ColdLife.Context riskyContext(double deathsPerHour, long restEveryMs) throws Exception
	{
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		final ColdRisk.Params risk = new ColdRisk.Params(deathsPerHour, 90_000L, restEveryMs, 60_000L, 3_600_000L);
		return new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), risk, level -> 100_000L);
	}

	private static void testWaryAfterDeath() throws Exception
	{
		final ColdLife.Context context = riskyContext(0.0, 1_000_000_000L);
		final ColdRisk.Params params = new ColdRisk.Params(0.0, 90_000L, 1_000_000_000L, 60_000L, 3_600_000L);
		// Level 18 died once in Near Woods (10 to 20); Far Hills (15 to 25) also fits. Leaving town it takes Far Hills.
		final ColdBot hurt = bot(18, "Near Woods", 100_000L, 10L, 2L, 0);
		hurt.setRisk(ColdRisk.died(ColdRisk.State.EMPTY, "Near Woods", 0L, params));
		hurt.setTown("Alpha");
		hurt.setActivity(ColdLife.IN_TOWN);
		hurt.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		runUntil(hurt, 1L, context, new ArrayList<>(), b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("a bot that died once in a zone leaves town for another that fits", "Far Hills".equals(hurt.getZone()));
		// The same bot with no death keeps its zone.
		final ColdBot fine = bot(18, "Near Woods", 100_000L, 10L, 2L, 0);
		fine.setTown("Alpha");
		fine.setActivity(ColdLife.IN_TOWN);
		fine.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		runUntil(fine, 1L, context, new ArrayList<>(), b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("and one that did not keeps its zone", "Near Woods".equals(fine.getZone()));
		// Newbie grounds have nothing easier: two deaths there do not drive a level 3 bot out of them.
		final ColdBot newbie = bot(3, "Newbie Field", 100_000L, 10L, 2L, 0);
		newbie.setRisk(ColdRisk.died(ColdRisk.died(ColdRisk.State.EMPTY, "Newbie Field", 0L, params), "Newbie Field", 1_000L, params));
		newbie.setRace("Human");
		newbie.setTown("Alpha");
		newbie.setActivity(ColdLife.IN_TOWN);
		newbie.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		check("two deaths in newbie grounds set the avoid state", newbie.getRisk().avoiding(2_000L));
		final List<DecisionLog.Event> newbieEvents = new ArrayList<>();
		runUntil(newbie, 2_000L, context, newbieEvents, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("but a young bot goes back to its newbie grounds", "Newbie Field".equals(newbie.getZone()));
	}

	private static void testLeaveBadZones() throws Exception
	{
		final ColdRisk.Params params = new ColdRisk.Params(0.0, 90_000L, 1_000_000_000L, 60_000L, 3_600_000L);
		final ZoneCatalog catalog = catalog();
		final ZoneCatalog.Town alpha = catalog.town("Alpha");
		// A dry avoid does not erase an earlier death avoid; the list holds three; each zone keeps its own end.
		ColdRisk.State state = ColdRisk.died(ColdRisk.died(ColdRisk.State.EMPTY, "Devil's Isle", 0L, params), "Devil's Isle", 1_000L, params);
		final ColdBot bot = bot(35, "Tanor Canyon", 100_000L, 10L, 2L, 0);
		bot.setRisk(state);
		ColdLife.avoidZone(bot, "Tanor Canyon", 2_000_000L, 1_800_000L);
		check("a dry avoid keeps the earlier death avoid", bot.getRisk().avoids("Devil's Isle", 2_000_000L) && bot.getRisk().avoids("Tanor Canyon", 2_000_000L));
		check("each zone has its own end", !bot.getRisk().avoids("Tanor Canyon", 3_800_000L) && bot.getRisk().avoids("Devil's Isle", 3_000_000L) && !bot.getRisk().avoids("Devil's Isle", 3_700_000L));
		ColdLife.avoidZone(bot, "Cruma Tower", 2_100_000L, 3_000_000L);
		ColdLife.avoidZone(bot, "Alligator Island", 2_200_000L, 3_000_000L);
		check("the list is capped at three, the soonest to end going first", (bot.getRisk().avoidedZones(2_300_000L).size() == 3) && !bot.getRisk().avoids("Devil's Isle", 2_300_000L) && bot.getRisk().avoids("Tanor Canyon", 2_300_000L));
		ColdLife.avoidZone(bot, "Cruma Tower", 2_400_000L, 100_000L);
		check("an avoid already listed is refreshed, never shortened", bot.getRisk().avoids("Cruma Tower", 5_000_000L) && (bot.getRisk().avoidedZones(2_400_000L).size() == 3));
		final ColdRisk.State round = ColdRisk.State.decode(bot.getRisk().encode());
		check("the list round-trips through the row text", round.equals(bot.getRisk()) && (round.encode().length() < 255));
		final ColdRisk.State old = ColdRisk.State.decode("5|Near Woods|1|10|Far Hills|99");
		check("old six-field text still loads, with one avoid", old.avoids("Far Hills", 50L) && (old.olderAvoids().isEmpty()) && "Near Woods".equals(old.deathZone()));
		check("a damaged list gives an empty state", ColdRisk.State.decode("5||0|0|Far Hills|99|nonsense") == ColdRisk.State.EMPTY);
		// Bug B: a bot at its zone's lowest level, avoiding it, has a reason to leave (its situation level is 2 lower).
		final ZoneChooser.Situation atMin = new ZoneChooser.Situation(8, "Elf", catalog.zone("Near Woods"), alpha, 100_000L, null, 0, "Near Woods");
		check("a bot at the zone's minimum level that avoids it has a reason to leave", ZoneChooser.isAvoidMove(ZoneChooser.leaveReason(atMin, catalog)));
		// Every listed zone counts as avoided, not only the newest.
		final ZoneChooser.Situation two = new ZoneChooser.Situation(18, "Elf", catalog.zone("Near Woods"), alpha, 100_000L, null, 0, "Beyond", false, true, null, null, null, List.of("Beyond", "Near Woods"));
		final ZoneChooser.Choice moved = ZoneChooser.choose(two, catalog, null);
		check("a zone avoided earlier is avoided too", (moved != null) && "Far Hills".equals(moved.zone().name()) && ZoneChooser.isAvoidMove(ZoneChooser.leaveReason(two, catalog)));
		// Bug A: in a party an avoid-move is not held back, an ordinary move is.
		final SupplyPlanner.Params supply = supply();
		final String avoidWhy = ZoneChooser.leaveReason(atMin, catalog);
		final GoalPlanner.Plan avoidMove = GoalPlanner.inParty(GoalPlanner.plan(new GoalPlanner.View(12, 1_000_000L, 10L, 5000L, 2L, 1, true, "Near Woods", 10, 20, "Far Hills", null, null, null, null, null, null, null, 20, null, null, null, null, null, null, false, avoidWhy), prices(), supply));
		check("a party member that avoids its zone leaves at once", (avoidMove.chosen().goal() == GoalPlanner.Goal.RELOCATE) && avoidMove.chosen().key().startsWith("avoid-"));
		final GoalPlanner.Plan crowdedMove = GoalPlanner.inParty(GoalPlanner.plan(new GoalPlanner.View(12, 1_000_000L, 10L, 5000L, 2L, 1, true, "Near Woods", 10, 20, "Far Hills", null, null, null, null, null, null, null, 20, null, null, null, null, null, null, false, "it is crowded (9 bots for 5)"), prices(), supply));
		check("but an ordinary move still waits for a break", crowdedMove.chosen().goal() == GoalPlanner.Goal.HUNT);
		// A bot that avoids the zone it hunts in is not free to group (the manager builds free=false for it), so it neither forms nor joins a party.
		final long[] nextParty = { 1L };
		final List<BotParties.Join> seekers = BotParties.form(List.of(
			new BotParties.Member(1, 30, "Cruma Tower", 0, false, true, false),
			new BotParties.Member(2, 30, "Cruma Tower", 0, false, true, true),
			new BotParties.Member(3, 30, "Cruma Tower", 0, false, true, true)), () -> nextParty[0]++, BotParties.Params.defaults());
		check("a bot that avoids its zone is left out of the party", seekers.stream().noneMatch(j -> j.id() == 1L) && seekers.stream().anyMatch(j -> j.id() == 2L));
		// The manager's own condition (bot.getRisk().avoids(zone, now) in the candidates loop) cannot be run without the whole manager; its input is this:
		final ColdBot avoider = bot(35, "Cruma Tower", 100_000L, 10L, 2L, 0);
		ColdLife.avoidZone(avoider, "Cruma Tower", 0L, 3_600_000L);
		check("and the risk answers that it avoids the zone it is in", avoider.getRisk().avoids(avoider.getZone(), 1_000L));
		// Leaving town with every zone that fits avoided: it does not go back to the avoided zone, it waits and tries again.
		final ColdBot stuck = bot(12, "Near Woods", 100_000L, 10L, 2L, 0);
		ColdLife.avoidZone(stuck, "Near Woods", 0L, 3_600_000L);
		stuck.setTown("Alpha");
		stuck.setActivity(ColdLife.IN_TOWN);
		stuck.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> stuckEvents = new ArrayList<>();
		final ColdLife.Context stuckContext = riskyContext(0.0, 1_000_000_000L);
		ColdLife.advance(stuck, 1L, 1L, stuckContext, stuckEvents);
		check("a bot whose only fitting zone is avoided is not sent back to it", stuckEvents.stream().noneMatch(e -> e.text().startsWith("Back to Near Woods")) && stuckEvents.stream().noneMatch(e -> e.text().startsWith("Moving on to Near Woods")));
		check("it takes the walk to a zone it can hunt instead", !"Near Woods".equals(stuck.getZone()) && ColdLife.TO_ZONE.equals(stuck.getActivity()));
		// The saved text is cut to the column width, dropping the avoid that ends soonest.
		ColdRisk.State longest = ColdRisk.State.EMPTY;
		final String[] names = { "Giran large temple area (gatekeeper and Priest of Dawn area)", "Talking Island, Western Territory (Northern Area)", "Giran western coridor (up to the Dusk Priestess)", "no_bookmark_20_26_basetower_inner_restart_01" };
		for (int i = 0; i < names.length; i++)
		{
			longest = longest.withAvoid(names[i], 9_000_000_000_000L + i, 0L);
		}
		check("the saved risk text fits 255 characters with the longest zone names", longest.encode().length() <= 255);
		final ColdRisk.State loaded = ColdRisk.State.decode(longest.encode());
		check("and what is cut is the avoid ending soonest, the newest stays", loaded.avoids(names[3], 1L) && (loaded.avoidZone() != null) && (loaded.avoidedZones(1L).size() >= 1));
		// One death is a warning even while another zone is avoided, and even when the other zones that fit are only crowded.
		final ZoneChooser.Choice crowdedElse = ZoneChooser.choose(new ZoneChooser.Situation(18, "Elf", catalog.zone("Near Woods"), alpha, 100_000L, new HashMap<>(Map.of("Far Hills", 5)), 2, null, false, true, "Near Woods"), catalog, null);
		check("a warned zone is not returned to while a crowded one fits", (crowdedElse != null) && "Far Hills".equals(crowdedElse.zone().name()));
		final ColdLife.Context context = riskyContext(0.0, 1_000_000_000L);
		final ColdBot hurt = bot(18, "Near Woods", 100_000L, 10L, 2L, 0);
		hurt.setRisk(ColdRisk.died(ColdRisk.State.EMPTY, "Near Woods", 0L, params));
		ColdLife.avoidZone(hurt, "Beyond", 0L, 3_600_000L);
		hurt.setTown("Alpha");
		hurt.setActivity(ColdLife.IN_TOWN);
		hurt.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		runUntil(hurt, 1L, context, new ArrayList<>(), b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
		check("a death warning still counts while another zone is avoided", "Far Hills".equals(hurt.getZone()));
	}

	private static final String GROUNDS_XML = "<zones><town name=\"T\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/></town>"
		+ "<zone name=\"Valley: Area 1\" ground=\"Valley\" minLevel=\"36\" maxLevel=\"40\"><spot x=\"3000\" y=\"0\" z=\"0\"/></zone><zone name=\"Valley: Area 2\" ground=\"Valley\" minLevel=\"36\" maxLevel=\"40\"><spot x=\"3500\" y=\"0\" z=\"0\"/></zone>"
		+ "<zone name=\"Marsh: Area 1\" ground=\"Marsh\" minLevel=\"36\" maxLevel=\"40\"><spot x=\"6000\" y=\"0\" z=\"0\"/></zone><zone name=\"Marsh: Area 2\" ground=\"Marsh\" minLevel=\"36\" maxLevel=\"40\"><spot x=\"6500\" y=\"0\" z=\"0\"/></zone>"
		+ "<zone name=\"Ridge: Area 1\" ground=\"Ridge\" minLevel=\"36\" maxLevel=\"40\"><spot x=\"9000\" y=\"0\" z=\"0\"/></zone><zone name=\"Ridge: Area 2\" ground=\"Ridge\" minLevel=\"36\" maxLevel=\"40\"><spot x=\"9500\" y=\"0\" z=\"0\"/></zone>"
		+ "<zone name=\"Plain\" minLevel=\"36\" maxLevel=\"40\"><spot x=\"12000\" y=\"0\" z=\"0\"/></zone></zones>";

	/** Avoids are per ground (up to three, mixed with an area it was dry in), and a planned move to an area follows the avoids, the old names and the area-walk cooldown. */
	private static void testGroundAvoidsAndPlannedAreas() throws Exception
	{
		final ZoneCatalog grounds = ZoneCatalog.parse(GROUNDS_XML);
		final ColdRisk.Params params = new ColdRisk.Params(0.0, 90_000L, 1_000_000_000L, 60_000L, 3_600_000L);
		// Two deaths in Area 2 avoid Valley, Marsh and Ridge in turn: every area of each is avoided, and all three are kept.
		ColdRisk.State state = ColdRisk.State.EMPTY;
		long at = 1_000L;
		for (String ground : new String[] { "Valley", "Marsh", "Ridge" })
		{
			state = ColdRisk.died(ColdRisk.died(state, ground, at, params), ground, at + 1_000L, params);
			at += 10_000L;
		}
		final long probe = at;
		boolean all = true;
		for (ZoneCatalog.Zone zone : grounds.zones())
		{
			all &= zone.name().equals("Plain") ? !state.avoids(zone.name(), zone.ground(), probe) : state.avoids(zone.name(), zone.ground(), probe);
		}
		check("two deaths in one area avoid every area of its ground, and three grounds are remembered at once", all);
		final ZoneChooser.Situation avoiding = new ZoneChooser.Situation(37, "Elf", null, grounds.town("T"), 100_000L, null, 8, state.avoidZone(), false, true, null, null, null, state.avoidedZones(probe));
		final ZoneChooser.Choice picked = ZoneChooser.choose(avoiding, grounds, null);
		check("a bot avoiding three grounds picks the one area left", (picked != null) && "Plain".equals(picked.zone().name()));
		// A fourth avoid (an area it was dry in) pushes out the one ending soonest, the first ground; the other two still hold for all their areas.
		final ColdBot dry = bot(37, "Plain", 100_000L, 10L, 2L, 0);
		dry.setRisk(state);
		ColdLife.avoidZone(dry, "Plain", at, 3_600_000L);
		final ColdRisk.State four = dry.getRisk();
		check("a fourth avoid drops the soonest ground whole and keeps the rest per ground",
			!four.avoids("Valley: Area 1", "Valley", probe) && !four.avoids("Valley: Area 2", "Valley", probe) && four.avoids("Marsh: Area 1", "Marsh", probe) && four.avoids("Ridge: Area 2", "Ridge", probe) && four.avoids("Plain", "Plain", probe) && (four.avoidedZones(probe).size() == 3));
		check("a ground avoid survives the row text and a restart's zone migration", ColdLife.migrateZones(dry, grounds).equals("Plain") && ColdRisk.State.decode(dry.getRisk().encode()).avoids("Ridge: Area 1", "Ridge", probe) && dry.getRisk().avoids("Marsh: Area 2", "Marsh", probe));

		// A planned move from town: to the area the plan chose; dropped when that area's ground is avoided; an old ground name stands for its fitting area.
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0);
		final ColdLife.Context context = new ColdLife.Context(grounds, supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7));
		final List<DecisionLog.Event> events = new ArrayList<>();
		final ColdBot goes = townBot("Plain", "Marsh: Area 2");
		ColdLife.advance(goes, 1L, 1L, context, events);
		check("a planned move goes to the area the plan chose", "Marsh: Area 2".equals(goes.getZone()) && (goes.getMoveTarget() == null));
		final ColdBot avoided = townBot("Plain", "Marsh: Area 2");
		avoided.setRisk(ColdRisk.died(ColdRisk.died(ColdRisk.State.EMPTY, "Marsh", 0L, params), "Marsh", 1_000L, params));
		events.clear();
		ColdLife.advance(avoided, 2_000L, 1L, context, events);
		check("a planned area is dropped once its ground is avoided, said so, and the fresh pick decides",
			(avoided.getMoveTarget() == null) && !"Marsh: Area 2".equals(avoided.getZone()) && events.stream().anyMatch(e -> e.text().startsWith("Its planned move to Marsh: Area 2 is off")));
		final ColdBot old = townBot("Plain", "Ridge");
		events.clear();
		ColdLife.advance(old, 1L, 1L, context, events);
		check("a planned old ground name goes to an area of that ground", (old.getZone() != null) && old.getZone().startsWith("Ridge: Area"));
		final ColdBot gone = townBot("Plain", "Swamp: Area 9");
		events.clear();
		ColdLife.advance(gone, 1L, 1L, context, events);
		check("a planned area that no longer exists is dropped", (gone.getMoveTarget() == null) && events.stream().anyMatch(e -> e.text().equals("Its planned move to Swamp: Area 9 is off: that zone is gone")));

		// The cooldown wait: the plan is told once, the bot keeps hunting with no planned move (a later town stop cannot skip the cooldown), and it walks when the cooldown ends.
		final ZoneCatalog valley = ZoneCatalog.parse(GROUNDS_XML.substring(0, GROUNDS_XML.indexOf("<zone name=\"Marsh: Area 1")) + "</zones>");
		final ColdLife.Context judged = new ColdLife.Context(valley, supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 1000L);
		ColdLife.setJudge4((b, zone, others, loss) -> new double[] { "Valley: Area 2".equals(zone.name()) ? 1000.0 : 100.0, 60.0 });
		try
		{
			final ColdBot waiting = bot(37, "Valley: Area 1", 100_000L, 10L, 2L, 3000);
			waiting.setAreaWalkAt(50_000L);
			events.clear();
			ColdLife.advance(waiting, 60_000L, 60_000L, judged, events);
			check("a clearly better area of its ground is planned (RELOCATE) and the cooldown holds it: it keeps hunting, nothing is stored",
				events.stream().anyMatch(e -> e.text().contains("Leaves Valley: Area 1 for Valley: Area 2")) && "Valley: Area 1".equals(waiting.getZone()) && ColdLife.HUNTING.equals(waiting.getActivity()) && (waiting.getMoveTarget() == null));
			events.clear();
			ColdLife.advance(waiting, 120_000L, 60_000L, judged, events);
			check("the wait does not repeat the plan line", events.stream().noneMatch(e -> e.text().contains("Leaves ")) && "Valley: Area 1".equals(waiting.getZone()));
			events.clear();
			ColdLife.advance(waiting, 50_000L + ColdLife.AREA_WALK_COOLDOWN_MS + 60_000L, 60_000L, judged, events);
			final ColdBot viaTown = bot(37, "Valley: Area 1", 100_000L, 10L, 2L, 3000);
			viaTown.setAreaWalkAt(50_000L);
			viaTown.setWantsParty(true); // no area walk for a bot that wants a party: it would go through town, where a stored target skips the cooldown
			events.clear();
			ColdLife.advance(viaTown, 60_000L, 60_000L, judged, events);
			check("a move the cooldown holds back is not stored for the town stop either", events.stream().anyMatch(e -> e.text().contains("Leaves Valley: Area 1 for Valley: Area 2")) && (viaTown.getMoveTarget() == null));
			check("once the cooldown is over it walks to the better area", "Valley: Area 2".equals(waiting.getZone()) && ColdLife.TO_ZONE.equals(waiting.getActivity()));
		}
		finally
		{
			ColdLife.setJudge4(null);
		}

		// The death warning counts for the party builder and the hot invite as much as an avoid; the manager passes the bot's ground to this.
		final ColdRisk.State warned = ColdRisk.died(ColdRisk.State.EMPTY, "Valley", 1_000L, params);
		check("a bot with a death warning on its ground is leaving it (any area), until the warning ends",
			warned.leaving("Valley: Area 2", "Valley", 2_000L, 3_600_000L) && !warned.leaving("Marsh: Area 1", "Marsh", 2_000L, 3_600_000L) && !warned.leaving("Valley: Area 2", "Valley", 3_700_000L, 3_600_000L));
		check("a bot avoiding the ground is leaving every area of it, a bot avoiding one dry area only that one",
			state.leaving("Marsh: Area 2", "Marsh", probe, 3_600_000L) && !ColdRisk.State.EMPTY.leaving("Marsh: Area 2", "Marsh", probe, 3_600_000L)
				&& dry.getRisk().leaving("Plain", "Plain", probe, 3_600_000L));

		// Every area that fits is avoided: it waits in town and says why, not that it cannot afford the way.
		final ColdBot shut = townBot("Valley: Area 1", null);
		ColdRisk.State shutState = ColdRisk.State.EMPTY;
		for (String ground : new String[] { "Valley", "Marsh", "Ridge" })
		{
			shutState = ColdRisk.died(ColdRisk.died(shutState, ground, 1_000L, params), ground, 2_000L, params);
		}
		shut.setRisk(shutState);
		final ZoneCatalog threeGrounds = ZoneCatalog.parse(GROUNDS_XML.substring(0, GROUNDS_XML.indexOf("<zone name=\"Plain")) + "</zones>");
		final ColdLife.Context shutContext = new ColdLife.Context(threeGrounds, supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7));
		events.clear();
		ColdLife.advance(shut, 3_000L, 1L, shutContext, events);
		check("with every area avoided it waits in town and says so", ColdLife.IN_TOWN.equals(shut.getActivity()) && events.stream().anyMatch(e -> e.text().contains("every zone that fits is avoided")) && events.stream().noneMatch(e -> e.text().startsWith("Cannot afford")));
	}

	private static ColdBot townBot(String zone, String target)
	{
		final ColdBot bot = bot(37, zone, 100_000L, 10L, 2L, 0);
		bot.setActivity(ColdLife.IN_TOWN);
		bot.setTown("T");
		bot.setGearTier(3);
		bot.setMoveTarget(target);
		bot.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		return bot;
	}

	private static void testMerchantGearErrand() throws Exception
	{
		// A D piece (product 100, recipe 900, Create Item 2) she can quote from the town stock; a player (id 7) wishes for it.
		final GearCrafting.Recipe piece = new GearCrafting.Recipe(900, 100, 1, Map.of(1, 4, 2, 2), 1, 2);
		final Map<Integer, Long> reference = Map.of(1, 100L, 2, 500L, 100, 5000L, 900, 1000L);
		final Map<Integer, Long> stock = Map.of(1, 10L, 2, 10L, 900, 1L);
		final GearOrders book = new GearOrders();
		final long[] funds = {50_000L};
		final ColdLife.Workshop shop = new ColdLife.Workshop()
		{
			@Override
			public ShotCrafting.Prices prices()
			{
				return ShotCrafting.Prices.standard();
			}

			@Override
			public Map<Integer, Double> wanted()
			{
				return Map.of(); // the shots need nothing
			}

			@Override
			public long onSale(String town, int shotItemId)
			{
				return 0L;
			}

			@Override
			public int shotFor(ColdBot bot)
			{
				return 1463;
			}

			@Override
			public long buyBack(int shotItemId, long count)
			{
				return -1L;
			}

			@Override
			public long shotPrice(String town, int shotItemId)
			{
				return 14L;
			}

			@Override
			public boolean buyShots(String town, int shotItemId, long count, long unitPrice)
			{
				return false;
			}

			@Override
			public String recipeTown(int recipeItemId, String preferred)
			{
				return null;
			}

			@Override
			public long recipePrice(int recipeItemId)
			{
				return 5000L;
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
				return 30 * 60_000L;
			}

			@Override
			public double hoursOfStock()
			{
				return 2.0;
			}

			@Override
			public long maxCrafts()
			{
				return 100L;
			}

			@Override
			public GearCrafting.Params gearParams()
			{
				return new GearCrafting.Params(0L, 0.5, 45.0, 120_000L, 1_200_000L, 0.6, 0.8, 21_600_000L, 86_400_000L);
			}

			@Override
			public GearCrafting.Market gearMarket(double share)
			{
				return market(stock, reference, Map.of());
			}

			@Override
			public List<GearCrafting.Recipe> gearRecipes()
			{
				return List.of(piece);
			}

			@Override
			public long gearFunds(long botId)
			{
				return funds[0];
			}

			@Override
			public List<GearOrders.Order> gearWishes()
			{
				return book.wishes();
			}

			@Override
			public ColdBot gearBot(long botId)
			{
				if (botId != 8L)
				{
					return null; // id 7 is a real player
				}
				final ColdBot hunter = bot(40, "Hunt", 50_000L, 100L, 5L, 5200);
				hunter.setId(8);
				return hunter;
			}

			@Override
			public Crafters.Trade trade(ColdBot bot)
			{
				return "Other".equals(bot.getName()) ? Crafters.Trade.GEAR : "Shots".equals(bot.getName()) ? Crafters.Trade.SHOTS : ColdLife.Workshop.super.trade(bot);
			}

			@Override
			public ColdLife.GearAccepted gearAccept(ColdBot crafter, GearOrders.Order wish, GearCrafting.Quote quote, long advance, long craftMs, long now)
			{
				book.accept(wish.botId(), crafter.getId(), quote.price(), advance, craftMs, "Giran", now);
				return new ColdLife.GearAccepted(List.of("Giran"), 0L);
			}
		};
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0, 6.0, 40);
		final ColdLife.Context context = new ColdLife.Context(ZoneCatalog.parse(MERCHANT_XML), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, null, null, null, null, shop);

		final Supplier<ColdBot> merchant = () ->
		{
			final ColdBot sateya = bot(25, "Hunt", 100_000L, 1_000_000L, 5L, 5200);
			sateya.setClassId(56);
			sateya.setName("Sateya");
			sateya.setSoulshots(10_000_000L);
			sateya.setGearTier(9);
			return sateya;
		};
		// Nobody wishes for anything: she keeps hunting.
		final ColdBot idle = merchant.get();
		ColdLife.advance(idle, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("with no wish and nothing to make she keeps hunting", ColdLife.HUNTING.equals(idle.getActivity()) && (idle.getTown() == null));
		// A player wishes for the piece: she goes to town and takes the order.
		book.wish(7L, 40, 100, 50_000L, 1000L);
		final ColdBot taker = merchant.get();
		final List<DecisionLog.Event> takerLog = new ArrayList<>();
		for (int hour = 1; (hour <= 3) && (book.crafting(taker.getId()) == null); hour++)
		{
			ColdLife.advance(taker, hour * 3_600_000L, 3_600_000L, context, takerLog);
		}
		check("a wish she can quote sends her to town, and she takes the order", (book.crafting(taker.getId()) != null) && (book.crafting(taker.getId()).botId() == 7L));
		check("the plan named the gear order as the reason", takerLog.stream().anyMatch(e -> e.text().contains("A hunter's order for a piece of gear is waiting")));
		// The hunter can no longer pay: no errand.
		final GearOrders fresh = new GearOrders();
		fresh.wish(7L, 40, 100, 50_000L, 1000L);
		book.decode(fresh.encode());
		funds[0] = 10L;
		final ColdBot broke = merchant.get();
		ColdLife.advance(broke, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("a wish the hunter cannot pay for sends her nowhere", ColdLife.HUNTING.equals(broke.getActivity()) && (broke.getTown() == null));
		funds[0] = 50_000L;
		// Goods still to sell: blocked.
		final ColdBot carrying = merchant.get();
		carrying.setCarry(1463, 100L, "Gludio");
		ColdLife.advance(carrying, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("with unsold goods in her bag the gear order waits too", ColdLife.HUNTING.equals(carrying.getActivity()) && (carrying.getTown() == null));
		// Not the Merchant: never.
		final ColdBot artisan = merchant.get();
		artisan.setName("Other");
		ColdLife.advance(artisan, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("another Artisan never takes a real player's request (players deal with Sateya)", ColdLife.HUNTING.equals(artisan.getActivity()) && (artisan.getTown() == null));
		// Idle crafters may go hot: a non-Sateya crafter on a break with no order waiting is not pinned cold, one with an order is, Sateya always is.
		final ColdBot idler = merchant.get();
		idler.setName("Other");
		idler.setId(30);
		idler.setTown("Giran");
		idler.setActivity(ColdLife.AFK);
		final boolean idleCold = ColdLife.staysCold(idler, context);
		// A hunter's wish: any gear crafter may take it, and only one does.
		book.wish(8L, 40, 100, 50_000L, 1000L);
		final ColdBot busy = merchant.get();
		busy.setName("Other");
		busy.setId(32);
		busy.setTown("Giran");
		busy.setActivity(ColdLife.AFK);
		final boolean busyCold = ColdLife.staysCold(busy, context);
		busy.setHotLock(true); // already hot on its break: a wish turning up does not cool it
		final boolean busyHot = !ColdLife.staysCold(busy, context);
		final ColdBot partied = merchant.get();
		partied.setName("Other");
		partied.setId(33);
		partied.setTown("Giran");
		partied.setActivity(ColdLife.AFK);
		partied.setParty(5L, 0L);
		final boolean partiedCold = ColdLife.staysCold(partied, context);
		final ColdBot sateyaIdle = merchant.get();
		sateyaIdle.setTown("Giran");
		sateyaIdle.setActivity(ColdLife.AFK);
		final ColdBot walking = merchant.get();
		walking.setName("Other");
		walking.setId(31);
		walking.setTown("Giran");
		walking.setActivity(ColdLife.WALKING_TO_TOWN);
		check("an idle crafter is not pinned cold, one with an order waiting is, a hot one stays hot, a partied one, Sateya and a crafter on a trip are cold", !idleCold && busyCold && busyHot && partiedCold && ColdLife.staysCold(sateyaIdle, context) && ColdLife.staysCold(walking, context));
		ColdLife.setManufactureStores(false);
		final boolean noStoreCold = ColdLife.staysCold(idler, context);
		ColdLife.setManufactureStores(true);
		ColdLife.setPrivateStores(false);
		final boolean noPrivateCold = ColdLife.staysCold(idler, context);
		ColdLife.setPrivateStores(true);
		check("an idle crafter stays cold when no store could open (ManufactureStores or PrivateStores off), so it holds no live slot for nothing", noStoreCold && noPrivateCold && !ColdLife.staysCold(idler, context));
		final ColdBot shotsOnly = merchant.get();
		shotsOnly.setName("Shots");
		shotsOnly.setId(20);
		ColdLife.advance(shotsOnly, 3_600_000L, 3_600_000L, context, new ArrayList<>());
		check("a crafter that only makes shots leaves gear orders alone", (book.of(8L).state() == GearOrders.State.WISH) && ColdLife.HUNTING.equals(shotsOnly.getActivity()));
		final ColdBot other = merchant.get();
		other.setName("Other");
		other.setId(21);
		for (int hour = 1; (hour <= 3) && (book.crafting(21L) == null); hour++)
		{
			ColdLife.advance(other, hour * 3_600_000L, 3_600_000L, context, new ArrayList<>());
		}
		check("another Artisan that makes gear takes a hunter's order", (book.crafting(21L) != null) && (book.crafting(21L).botId() == 8L) && (book.of(8L).crafter() == 21L));
		check("one crafter an order: the wish is gone from the book", book.wishes().stream().noneMatch(w -> w.botId() == 8L) && (book.accept(8L, 22L, 1L, 0L, 1L, "x", 1L) == null));
		check("each crafter crafts its own orders", (book.crafting(22L) == null) && (book.open(21L) == 1) && (book.open(22L) == 0));
	}

	private static void testCrystallizer()
	{
		check("an Artisan crystallizes D from 20, a Warsmith C at 40, B 52, A 60, S 70", (Crystallizer.grade(56, 19) == 0) && (Crystallizer.grade(56, 20) == 1) && (Crystallizer.grade(56, 60) == 1) && (Crystallizer.grade(57, 40) == 2) && (Crystallizer.grade(57, 52) == 3) && (Crystallizer.grade(118, 60) == 4) && (Crystallizer.grade(118, 70) == 5) && (Crystallizer.grade(53, 70) == 0));
		check("the crystal items by grade", (Crystallizer.Yield.crystalItem(1) == 1458) && (Crystallizer.Yield.crystalItem(5) == 1462) && (Crystallizer.Yield.crystalItem(0) == 0) && (Crystallizer.crystalGrade(1459) == 2) && (Crystallizer.crystalGrade(57) == 0));
		final Crystallizer.Items items = new Crystallizer.Items()
		{
			@Override
			public Crystallizer.Yield yield(int itemId)
			{
				return switch (itemId)
				{
					case 100 -> new Crystallizer.Yield(1, 100); // a D piece of 100 crystals
					case 101 -> new Crystallizer.Yield(1, 100); // a protected D piece
					case 102 -> new Crystallizer.Yield(2, 50); // a C piece
					default -> null;
				};
			}

			@Override
			public boolean isProtected(int itemId)
			{
				return itemId == 101;
			}
		};
		final Map<Integer, Long> held = Map.of(100, 3L, 101, 1L, 102, 1L, 57, 10L);
		final Map<Integer, Long> chosen = Crystallizer.choose(held, Map.of(100, 1L), 2, items, id -> 30_000L, crystal -> 325L);
		check("it breaks down what it does not keep, never a protected piece or junk", chosen.equals(Map.of(100, 2L)));
		check("only above its grade it stops", Crystallizer.choose(held, Map.of(), 1, items, id -> 0L, crystal -> 325L).equals(Map.of(100, 3L)));
		check("never when the piece is worth more as it is", Crystallizer.choose(held, Map.of(), 5, items, id -> 32_500L, crystal -> 325L).isEmpty() && !Crystallizer.worthIt(new Crystallizer.Yield(1, 100), 32_500L, 325L) && Crystallizer.worthIt(new Crystallizer.Yield(1, 100), 32_499L, 325L));
		check("the crystals they make", Crystallizer.crystals(Map.of(100, 2L, 102, 1L), items).equals(Map.of(1458, 200L, 1459, 50L)));

		// Shots from its own crystals: those crafts cost only the ore, and with the fallback off it makes no more than they cover.
		final ShotCrafting.Recipe ssD = ShotCrafting.byShot(1463);
		final ShotCrafting.Prices prices = ShotCrafting.Prices.standard();
		final Map<Integer, Double> wanted = Map.of(1463, 1000.0);
		final MerchantPlanner.Plan mixed = MerchantPlanner.decide(ShotCrafting.bit(ssD), 45, wanted, Map.of(), 2.0, 100L, 10_000_000L, prices, Map.of(1458, 5L), true);
		check("its own crystals go in first and cost nothing", (mixed.crafts() == 13L) && (mixed.ownCrystals() == 5L) && (mixed.cost() == ((5L * 825L) + (8L * 1421L))) && (mixed.crystalItem() == 1458));
		final MerchantPlanner.Plan own = MerchantPlanner.decide(ShotCrafting.bit(ssD), 45, wanted, Map.of(), 2.0, 100L, 10_000_000L, prices, Map.of(1458, 5L), false);
		check("without the fallback it crafts only what its crystals cover", (own.crafts() == 5L) && (own.ownCrystals() == 5L) && (own.cost() == (5L * 825L)));
		check("and nothing without crystals", MerchantPlanner.decide(ShotCrafting.bit(ssD), 45, wanted, Map.of(), 2.0, 100L, 10_000_000L, prices, Map.of(), false) == null);
	}

	private static void testRecipeGoals()
	{
		final List<RecipeGoals.Goal> goals = RecipeGoals.parse(List.of("# note", "2287\tC\t2\tGiran\t# Samurai Longsword", "1805 C 1 Giran", "1804\tD\t1\tGludio", "bad line", "99 X 1 Giran"));
		check("recipe goals read, tier first then grade", (goals.size() == 3) && (goals.get(0).recipeItemId() == 1804) && (goals.get(1).recipeItemId() == 1805) && (goals.get(2).recipeItemId() == 2287) && (goals.get(1).gradeLevel() == 40) && (goals.get(1).nextGradeLevel() == 52));
		final RecipeGoals.Params params = new RecipeGoals.Params(true, 5, 3);
		// Three bots at 41-43 are in C (40-51): the C goals go up; none is in D's window (15-39), so the D one stays down.
		final int[] levels = { 41, 42, 43, 60 };
		final List<RecipeGoals.Goal> up = RecipeGoals.active(goals, params, levels, id -> false);
		check("a goal goes up once enough bots near its grade", (up.size() == 2) && up.stream().allMatch(g -> g.grade() == 1));
		check("bots past the grade do not count", RecipeGoals.active(goals, params, new int[] { 52, 55, 60 }, id -> false).isEmpty());
		check("bots a few levels short of a grade count toward it", RecipeGoals.active(goals, params, new int[] { 35, 36, 37 }, id -> false).stream().anyMatch(g -> g.recipeItemId() == 1805));
		check("a recipe someone holds is not wanted", RecipeGoals.active(goals, params, levels, id -> id == 1805).stream().noneMatch(g -> g.recipeItemId() == 1805));
		check("goals off: none", RecipeGoals.active(goals, new RecipeGoals.Params(false, 5, 3), levels, id -> false).isEmpty());
		// A weaker weapon of a type is wanted only while nothing better of its group is held.
		final List<RecipeGoals.Goal> swords = RecipeGoals.parse(List.of("2353 C 2 Giran C-SWORD/100", "2327 C 3 Giran C-SWORD/89", "2299 C 3 Giran C-BLUNT/90"));
		check("group and rank read", (swords.get(1).group() != null) && swords.get(1).group().equals("C-SWORD") && (swords.get(1).rank() == 89) && (swords.get(0).rank() == 100));
		check("nothing held: every sword goal is up", RecipeGoals.active(swords, params, levels, id -> false).size() == 3);
		final List<RecipeGoals.Goal> afterTop = RecipeGoals.active(swords, params, levels, id -> id == 2353);
		check("the best sword held: the weaker one goes down, another type stays", (afterTop.size() == 1) && (afterTop.get(0).recipeItemId() == 2299));
		check("a weaker one held keeps the best wanted", RecipeGoals.active(swords, params, levels, id -> id == 2327).stream().anyMatch(g -> g.recipeItemId() == 2353));
	}

	private static void testLootSupplies()
	{
		// FPC-473: looted healing potions, the bot's own arrows and its own shots join its supplies; the rest stays loot.
		final ColdBot bot = new ColdBot();
		bot.setArrows(17, 100L); // Wooden Arrow
		bot.setShotItem(1835); // Soulshot: No Grade
		bot.setSoulshots(50L);
		final Map<Integer, Long> found = new HashMap<>();
		found.put(1060, 3L); // Lesser Healing Potion
		found.put(17, 40L);
		found.put(5789, 10L); // newbie soulshots fire as the no grade ones
		found.put(1831, 2L); // Antidote: still loot
		found.put(2509, 5L); // spiritshots it does not fire: still loot
		final Map<Integer, Long> rest = ColdLife.toSupplies(bot, found);
		check("loot potions join its potions", bot.getPotionCount(1060) == 3L);
		check("its own arrows join its arrows", bot.getArrows() == 140L);
		check("its own shots join its shots", bot.getSoulshots() == 60L);
		check("the rest stays loot", rest.size() == 2 && rest.get(1831) == 2L && rest.get(2509) == 5L);
		check("the found map is left as it was", found.size() == 5);
		final ColdBot plain = new ColdBot();
		final Map<Integer, Long> antidotes = Map.of(1831, 1L);
		check("nothing to take keeps the same map", ColdLife.toSupplies(plain, antidotes) == antidotes);
	}

	private static void testWantedList()
	{
		{
			// A hunter saving up may take only the server's wants: a crafter's want is skipped, and one it holds that it may no longer take is let go.
			final WantedList only = new WantedList();
			final WantedList.Entry crafterWant = only.want("Giran", 1865, 500, 900L, 10L, 0L);
			final WantedList.Entry serverWant = only.want("Giran", 1805, 1805, 0L, 1L, 0L);
			final java.util.function.IntToDoubleFunction any = item -> 1.0;
			check("a filtered hunter skips what it may not take", only.chase(7L, any, e -> e.wantedBy() == 0L, 0L) == serverWant);
			only.release(7L);
			check("unfiltered, it takes the oldest", only.chase(8L, any, 0L) == crafterWant);
			check("a held want it may no longer take is let go", (only.chase(8L, any, e -> e.wantedBy() == 0L, 0L) == serverWant) && !crafterWant.chasers().contains(8L));
		}
		final int varnish = 1865;
		final int bone = 1872;
		final long hour = 3_600_000L;
		final WantedList list = new WantedList();
		final WantedList.Entry big = list.want("Giran", varnish, 500, 900L, 600L, 0L);
		list.want("Giran", bone, 500, 900L, 3L, 0L);
		check("a crafter posts what it lacks", (big != null) && (list.entries().size() == 2) && (list.remaining(varnish) == 600L));
		check("posting again does not stack it up", (list.want("Giran", varnish, 500, 900L, 600L, 0L) == big) && (list.remaining(varnish) == 600L));
		// One hunter brings in 30 Varnish an hour: 600 in 4 hours takes 5 of them; 3 bones at 2 an hour take one.
		final java.util.function.IntToDoubleFunction pace = item -> (item == varnish) ? 30.0 : (item == bone) ? 2.0 : 0.0;
		final WantedList.Entry first = list.chase(1L, pace, 0L);
		check("the first hunter takes the oldest want it can find", (first == big) && (big.needed() == 5) && big.chasers().equals(Set.of(1L)));
		check("its time is about twice what the chasers should take", big.deadline() == (8L * hour));
		for (long hunter = 2; hunter <= 5; hunter++)
		{
			list.chase(hunter, pace, 0L);
		}
		check("as many chase it as it takes, and no more", (big.chasers().size() == 5) && (list.chase(6L, pace, 0L).itemId() == bone));
		check("the next goes to the small want, one is enough", (list.chase(7L, pace, 0L) == null) && (list.chasing(6L).needed() == 1));
		check("a hunter keeps the want it has", list.chase(1L, pace, 0L) == big);
		check("a hunter that cannot find it takes nothing", list.chase(8L, item -> 0.0, 0L) == null);
		check("the crafter does not chase its own want", list.chase(900L, pace, 0L) == null);

		list.fill(varnish, 550L);
		check("what the traders buy fills it", (big.remaining() == 50L) && list.isWanted(varnish));
		final List<WantedList.Entry> done = list.fill(varnish, 80L);
		check("a filled want is dropped and its hunters are free", done.contains(big) && !list.isWanted(varnish) && (list.chasing(1L) == null));

		final List<WantedList.Entry> gone = list.expire(25L * hour);
		check("a want out of time is dropped", (gone.size() == 1) && list.entries().isEmpty() && (list.chasing(6L) == null));
		check("and not posted again for a while", (list.want("Giran", bone, 500, 900L, 3L, 26L * hour) == null) && (list.want("Giran", bone, 500, 900L, 3L, 50L * hour) != null));
		list.withdraw(500);
		check("a want goes when the piece no longer lacks it", list.entries().isEmpty());
		list.setParams(new WantedList.Params(false, 4.0, 5, 24.0));
		check("switched off, nothing is posted", list.want("Giran", varnish, 500, 900L, 10L, 60L * hour) == null);
		{
			// FPC-468: one recipe wanted for itself gets at least RecipeGoalMinChasers hunters, a material still gets what its pace asks.
			final WantedList recipes = new WantedList();
			final int recipeId = 1804;
			final java.util.function.IntToDoubleFunction quick = item -> 1.0; // one hunter alone would find it in an hour
			final WantedList.Entry goal = recipes.want("Gludio", recipeId, recipeId, 0L, 1L, 0L);
			final WantedList.Entry crafted = recipes.want("Gludio", bone, 500, 900L, 1L, 0L);
			recipes.chase(1L, quick, e -> e == goal, 0L);
			check("a recipe wanted for itself asks for three hunters", goal.recipe() && (goal.needed() == 3) && !crafted.recipe());
			check("the extra hunters do not shorten its time", goal.deadline() == (2L * hour));
			recipes.chase(2L, quick, e -> e == goal, 0L);
			recipes.chase(3L, quick, e -> e == goal, 0L);
			check("three hunters take it, the fourth does not", (goal.chasers().size() == 3) && (recipes.chase(4L, quick, e -> e == goal, 0L) == null));
			recipes.chase(5L, quick, e -> e == crafted, 0L);
			check("a material one hunter can bring in gets one", crafted.needed() == 1);
			final WantedList.Entry found = recipes.fill(recipeId, 1L).get(0);
			check("the first recipe brought in fills it and frees its hunters", (found == goal) && (recipes.chasing(1L) == null) && (recipes.chasing(3L) == null));
			final WantedList old = new WantedList();
			old.setParams(new WantedList.Params(true, 4.0, 5, 24.0, 1));
			final WantedList.Entry single = old.want("Gludio", recipeId, recipeId, 0L, 1L, 0L);
			old.chase(1L, quick, 0L);
			check("RecipeGoalMinChasers 1 keeps the old single hunter", single.needed() == 1);
		}

		// What a crafter lacks: materials no stock or vendor has, and an unknown recipe nobody holds.
		final GearCrafting.Recipe recipe = new GearCrafting.Recipe(2950, 500, 1, Map.of(varnish, 20, bone, 5, 1864, 10), 1, 1);
		final GearCrafting.Market market = new GearCrafting.Market()
		{
			@Override
			public long inStock(int itemId)
			{
				return (itemId == varnish) ? 5L : 0L;
			}

			@Override
			public long referencePrice(int itemId)
			{
				return 100L;
			}

			@Override
			public long vendorPrice(int itemId)
			{
				return (itemId == 1864) ? 50L : 0L;
			}
		};
		final Map<Integer, Long> lacking = GearCrafting.missing(recipe, 30, Set.of(), market);
		check("it lacks the materials short in stock and the recipe", (lacking != null) && lacking.equals(Map.of(2950, 1L, varnish, 15L, bone, 5L)));
		check("below the piece's level or grade it posts nothing", GearCrafting.missing(recipe, 10, Set.of(), market) == null);
	}

	private static void testGoalRoute() throws Exception
	{
		final GoalRoute.Params params = GoalRoute.Params.defaults();
		final GoalRoute.Option level = new GoalRoute.Option("Levels", 1000.0, 1000.0);
		final GoalRoute.Option pays = new GoalRoute.Option("Pays", 200.0, 3000.0);
		final GoalRoute.Route farm = GoalRoute.decide(5000L, List.of(level, pays), params);
		check("a goal far off and a zone that pays three times more: it farms there", farm.farm() && "Pays".equals(farm.farmZone()) && "Levels".equals(farm.levelZone()) && (Math.abs(farm.hoursLeveling() - 5.0) < 1e-9));
		check("a goal under an hour away while leveling: it keeps leveling", !GoalRoute.decide(500L, List.of(level, pays), params).farm());
		check("nothing to save for: it levels", !GoalRoute.decide(0L, List.of(level, pays), params).farm());
		check("never a zone where it loses experience", !GoalRoute.decide(5000L, List.of(level, new GoalRoute.Option("Deadly", -1.0, 9000.0)), params).farm());
		check("a zone only a little better is not worth the move", !GoalRoute.decide(5000L, List.of(level, new GoalRoute.Option("Bit more", 900.0, 1400.0)), params).farm());
		check("switched off, it always levels", !GoalRoute.decide(5000L, List.of(level, pays), new GoalRoute.Params(false, 1.5, 1.0)).farm());

		// Mid-hunt: a zone that still fits but got crowded is left, and the planner says why.
		final ZoneCatalog catalog = catalog();
		final ZoneCatalog.Town alpha = catalog.town("Alpha");
		final Map<String, Integer> busy = new HashMap<>();
		busy.put("Far Hills", 10);
		final ZoneChooser.Situation crowded = new ZoneChooser.Situation(21, "Elf", catalog.zone("Far Hills"), alpha, 100_000L, busy, 8);
		final ZoneChooser.Choice away = ZoneChooser.choose(crowded, catalog, null);
		check("a crowded zone that still fits is left mid-hunt", (away != null) && !"Far Hills".equals(away.zone().name()) && ZoneChooser.leaveReason(crowded, catalog).startsWith("it is crowded"));
		check("a zone at its limit is kept, with no reason to leave", ZoneChooser.leaveReason(new ZoneChooser.Situation(21, "Elf", catalog.zone("Far Hills"), alpha, 100_000L, Map.of("Far Hills", 8), 8), catalog) == null);
		final SupplyPlanner.Params supply = supply();
		final GoalPlanner.Plan move = GoalPlanner.plan(new GoalPlanner.View(21, 1_000_000L, 1000L, 50_000L, 5L, 2, true, "Far Hills", 15, 25, "Beyond", null, null, null, null, null, null, null, 0, null, null, null, null, null, null, false, "it is crowded (10 bots for 8)"), prices(), supply);
		check("the planner moves it on", (move.chosen().goal() == GoalPlanner.Goal.RELOCATE) && move.chosen().reason().equals("Leaves Far Hills for Beyond: it is crowded (10 bots for 8)"));
		check("in a party the move waits for a break", GoalPlanner.inParty(move).chosen().goal() == GoalPlanner.Goal.HUNT);
	}

	/** A crafter on a town visit breaks down the gear worth more as crystals, keeps the protected piece, and sells the rest. */
	private static void testCrystallizePass() throws Exception
	{
		final ColdLife.Context base = storageContext(20, null);
		final ColdLife.Storage plain = base.storage();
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
						return (itemId == 1458) ? 325L : plain.catalog().vendorPrice(itemId);
					}

					@Override
					public boolean stackable(int itemId)
					{
						return plain.catalog().stackable(itemId);
					}
				};
			}

			@Override
			public int carryLimit(ColdBot bot)
			{
				return plain.carryLimit(bot);
			}

			@Override
			public int warehouseLimit(ColdBot bot)
			{
				return plain.warehouseLimit(bot);
			}

			@Override
			public String name(int itemId)
			{
				return (itemId == 1458) ? "Crystal: D-Grade" : plain.name(itemId);
			}

			@Override
			public int futureGearLevels()
			{
				return 0;
			}

			@Override
			public Crystallizer.Items crystalItems()
			{
				return new Crystallizer.Items()
				{
					@Override
					public Crystallizer.Yield yield(int itemId)
					{
						return ((itemId == 12) || (itemId == 50)) ? new Crystallizer.Yield(1, 10) : null;
					}

					@Override
					public boolean isProtected(int itemId)
					{
						return itemId == 50;
					}
				};
			}

			@Override
			public long crystalKeep()
			{
				return 4L;
			}
		};
		final ColdLife.Context context = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), base.gear(), base.combat(), null, storage);
		final ZoneCatalog.Town alpha = context.catalog().town("Alpha");

		// The Bow sells for 2,000 but makes 10 crystals worth 3,250: broken down. The Helmet (50) is protected: sold as it is.
		final ColdBot crafter = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
		crafter.setClassId(56);
		crafter.getItems().takeIn(12, 1L);
		crafter.getItems().takeIn(50, 1L);
		final List<DecisionLog.Event> log = new ArrayList<>();
		final long paid = ColdLife.sellItems(crafter, alpha, context, log);
		check("a crafter crystallizes what is worth more as crystals", log.stream().anyMatch(e -> e.text().equals("Crystallized Bow into 10 Crystal: D-Grade: worth more as crystals than sold as they are")));
		check("keeps the crystals it can use and sells the rest, the protected piece as it is", (crafter.getItems().held().getOrDefault(1458, 0L) == 4L) && !crafter.getItems().held().containsKey(12) && !crafter.getItems().held().containsKey(50) && (paid == ((6L * 325L) + 750L)));

		// A hunter of another class never crystallizes.
		final ColdBot hunter = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
		hunter.setClassId(53);
		hunter.getItems().takeIn(12, 1L);
		final long sold = ColdLife.sellItems(hunter, alpha, context, new ArrayList<>());
		check("other classes sell the piece as it is", (sold == 2000L) && hunter.getItems().held().isEmpty());
	}

	private static void testCrafters()
	{
		final Crafters.Weights even = Crafters.Weights.defaults();
		check("only the Artisan line crafts", (Crafters.tradeOf(53, 1L, false, even) == null) && (Crafters.tradeOf(56, 1L, false, even) != null) && (Crafters.tradeOf(57, 1L, false, even) != null) && (Crafters.tradeOf(118, 1L, false, even) != null));
		check("Sateya makes both", Crafters.tradeOf(57, 1L, true, Crafters.Weights.parse("shots:1,gear:0,both:0")) == Crafters.Trade.BOTH);
		check("a crafter keeps its trade", Crafters.tradeOf(56, 4242L, false, even) == Crafters.tradeOf(57, 4242L, false, even));
		final Map<Crafters.Trade, Integer> picks = new HashMap<>();
		for (long id = 1; id <= 3000; id++)
		{
			picks.merge(Crafters.tradeOf(56, id, false, even), 1, Integer::sum);
		}
		check("even weights share the trades out", (picks.getOrDefault(Crafters.Trade.SHOTS, 0) > 850) && (picks.getOrDefault(Crafters.Trade.GEAR, 0) > 850) && (picks.getOrDefault(Crafters.Trade.BOTH, 0) > 850));
		boolean onlyGear = true;
		for (long id = 1; id <= 500; id++)
		{
			onlyGear &= Crafters.tradeOf(56, id, false, Crafters.Weights.parse("shots:0, gear:2, both:0")) == Crafters.Trade.GEAR;
		}
		check("a weight of 0 means nobody picks that trade", onlyGear);
		check("an unreadable part keeps its default", Crafters.Weights.parse("shots:x,gear").equals(Crafters.Weights.defaults()));
		check("what each trade makes", Crafters.Trade.SHOTS.shots() && !Crafters.Trade.SHOTS.gear() && Crafters.Trade.GEAR.gear() && !Crafters.Trade.GEAR.shots() && Crafters.Trade.BOTH.shots() && Crafters.Trade.BOTH.gear());
	}

	private static void testLivingChat()
	{
		check("a hunting bot says where it hunts", LivingChat.activity(ColdLife.HUNTING, "Ruins of Agony", null).equals("hunting in Ruins of Agony") && LivingChat.activity(null, null, null).equals("hunting"));
		check("a bot heading to town says so", LivingChat.activity(ColdLife.WALKING_TO_TOWN, "Ruins of Agony", "Gludio").equals("on the way to Gludio to sell loot and restock"));
		check("a bot heading out names its zone", LivingChat.activity(ColdLife.TO_ZONE, "Ant Nest", "Dion").equals("on the way to Ant Nest to hunt"));
		check("a bot at the trainer says where", LivingChat.activity(ColdLife.TRAINER, null, "Giran").equals("learning new skills at the trainer in Giran"));
	}

	private static void testColdDeathAndRest() throws Exception
	{
		// A sure death: 1,000 deaths an hour over a minute.
		final ColdLife.Context deadly = riskyContext(1000.0, 0L);
		final ColdBot bot = bot(15, "Near Woods", 20_000L, 10L, 2L, 5000);
		bot.setExpIntoLevel(50_000L);
		final List<DecisionLog.Event> events = new ArrayList<>();
		ColdLife.advance(bot, 60_000L, 60_000L, deadly, events);
		// Level 15 loses 6.5 - 1.05 = 5.45% of 100,000.
		check("a cold death costs experience", ColdLife.DEAD.equals(bot.getActivity()) && (bot.getExpIntoLevel() == 50_000L - 5_450L) && (bot.getDeaths() == 1));
		check("and sends it to the nearest town", "Alpha".equals(bot.getTown()) && (bot.getX() == 0) && (bot.getY() == 0) && (bot.getLeg().durationMs() == 90_000L));
		check("the death is logged", events.stream().anyMatch(e -> e.text().startsWith("Died in Near Woods") && e.text().contains("lost 5,450 exp. Went back to Alpha to recover")));
		ColdLife.advance(bot, 150_000L, 90_000L, deadly, events);
		check("back on its feet it runs its errands", ColdLife.IN_TOWN.equals(bot.getActivity()) && events.stream().anyMatch(e -> e.text().equals("Back on its feet in Alpha. Heading to the shops")));

		final ColdBot poor = bot(15, "Near Woods", 20_000L, 10L, 2L, 5000);
		poor.setExpIntoLevel(1_000L);
		ColdLife.advance(poor, 60_000L, 60_000L, deadly, new ArrayList<>());
		check("it never loses a level", poor.getExpIntoLevel() == 0L);

		// Two deaths in the same zone: it stays away from it.
		final ColdBot twice = bot(15, "Near Woods", 20_000L, 10L, 2L, 5000);
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.advance(twice, 60_000L, 60_000L, deadly, log);
		twice.setActivity(ColdLife.HUNTING);
		twice.setLeg(null);
		twice.setX(5000);
		twice.setY(0);
		ColdLife.advance(twice, 120_000L, 60_000L, deadly, log);
		check("a second death there avoids the zone", twice.getRisk().avoids("Near Woods", 120_000L) && log.stream().anyMatch(e -> e.text().startsWith("Died twice in Near Woods")));

		// With the zone avoided, the chooser skips it even while it still fits.
		final ZoneCatalog catalog = catalog();
		final ZoneChooser.Choice elsewhere = ZoneChooser.choose(new ZoneChooser.Situation(16, "Elf", catalog.zone("Near Woods"), catalog.town("Alpha"), 100_000L, null, 0, "Near Woods"), catalog, null);
		check("the chooser skips an avoided zone", "Far Hills".equals(elsewhere.zone().name()));

		// Rest: after ten minutes of hunting it sits down for a minute, then carries on.
		final ColdLife.Context calm = riskyContext(0.0, 600_000L);
		final ColdBot tired = bot(15, "Near Woods", 1_000L, 10L, 2L, 5000);
		ColdLife.advance(tired, 300_000L, 300_000L, calm, new ArrayList<>());
		check("hunts until it is due a rest", ColdLife.HUNTING.equals(tired.getActivity()) && (tired.getRisk().huntedSinceRestMs() == 300_000L));
		ColdLife.advance(tired, 600_000L, 300_000L, calm, new ArrayList<>());
		check("then sits down to rest", ColdLife.RESTING.equals(tired.getActivity()) && (tired.getLeg().durationMs() == 60_000L) && (tired.getRisk().huntedSinceRestMs() == 0L));
		ColdLife.advance(tired, 660_000L, 60_000L, calm, new ArrayList<>());
		check("and gets back to hunting", ColdLife.HUNTING.equals(tired.getActivity()) && (tired.getLeg() == null));

		// A hot bot is never killed or sat down by the cold rules.
		final ColdBot hot = bot(15, "Near Woods", 20_000L, 10L, 2L, 5000);
		hot.setHotLock(true);
		ColdLife.advance(hot, 60_000L, 60_000L, deadly, new ArrayList<>());
		check("hot bots live and die for real", ColdLife.HUNTING.equals(hot.getActivity()) && (hot.getDeaths() == 0));

		// A hot bot that died for real stands up in a town and recovers there; the game already took the exp.
		final ColdBot fallen = bot(15, "Near Woods", 20_000L, 10L, 2L, 5000);
		fallen.setExpIntoLevel(50_000L);
		final List<DecisionLog.Event> fell = new ArrayList<>();
		final ZoneCatalog.Town where = ColdLife.diedHot(fallen, new ZoneCatalog.Point(100, 0, 0), 60_000L, deadly, fell);
		check("a hot death recovers in the nearest town", (where != null) && "Alpha".equals(where.name()) && ColdLife.DEAD.equals(fallen.getActivity()) && "Alpha".equals(fallen.getTown()));
		check("where it stood up, for the recovery time", (fallen.getX() == 100) && (fallen.getLeg().durationMs() == 90_000L) && (fallen.getDeaths() == 1) && (fallen.getExpIntoLevel() == 50_000L));
		check("a hot death is logged", fell.stream().anyMatch(e -> e.text().equals("Died in Near Woods while hot and went back to Alpha to recover")));
		ColdLife.advance(fallen, 150_000L, 90_000L, deadly, fell);
		check("then runs its errands", ColdLife.IN_TOWN.equals(fallen.getActivity()));
	}

	private static void testClassPath() throws Exception
	{
		check("class tiers", (ClassPath.tier(18) == 0) && (ClassPath.tier(19) == 1) && (ClassPath.tier(20) == 2) && (ClassPath.tier(99) == 3) && (ClassPath.tier(9999) == -1));
		check("due at 20, 40 and 76", ClassPath.due(18, 20) && !ClassPath.due(18, 19) && !ClassPath.due(19, 39) && ClassPath.due(19, 40) && ClassPath.due(20, 76) && !ClassPath.due(99, 80));
		check("the same bot always takes the same branch", ClassPath.next(18, 5L) == ClassPath.next(18, 5L));
		final Set<Integer> branches = new HashSet<>();
		final Set<Integer> wizards = new HashSet<>();
		for (long id = 1; id <= 200; id++)
		{
			branches.add(ClassPath.next(18, id));
			wizards.add(ClassPath.next(11, id));
		}
		check("bots spread over the branches", branches.equals(Set.of(19, 22)));
		check("summoners are included", wizards.equals(Set.of(12, 13, 14)));
		check("no class after the third", ClassPath.next(99, 1L) == -1);
		int end = 18;
		for (int next = ClassPath.next(end, 7L); next >= 0; next = ClassPath.next(end, 7L))
		{
			end = next;
		}
		check("a bot shops for the end of its class path from level 1", (ClassPath.tier(end) == 3) && (ClassPath.gearClass(18, 7L) == end) && (ClassPath.gearClass(ClassPath.next(18, 7L), 7L) == end) && (ClassPath.gearClass(99, 7L) == 99));
		final ColdLife.GearShop fits = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return null;
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return new LivingGear.Fit("HEAVY", Set.of("SWORD"), false, true, 1);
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
		final Set<String> tankWeapons = new HashSet<>();
		for (long id = 1; id <= 200; id++)
		{
			tankWeapons.addAll(ColdLife.fitOf(fits, 19, id, 30).weapons());
		}
		check("a tank rolls a sword or a blunt weapon, always the same for the bot", tankWeapons.equals(Set.of("SWORD", "BLUNT")) && ColdLife.fitOf(fits, 19, 5L, 30).equals(ColdLife.fitOf(fits, 19, 5L, 30)));
		final Set<String> palusWeapons = new HashSet<>();
		for (long id = 1; id <= 200; id++)
		{
			palusWeapons.addAll(ColdLife.fitOf(fits, 32, id, 30).weapons());
			palusWeapons.addAll(ColdLife.fitOf(fits, 106, id, 30).weapons());
		}
		check("the Palus Knight line always keeps the sword for Sting", palusWeapons.equals(Set.of("SWORD")));
		ColdLife.holdGear(7L, true);
		final LivingGear.Piece helmet = new LivingGear.Piece(950, "Helmet", LivingGear.Kind.HEAD, 1, "HEAVY", false, false, false, 0, 0, 20, 0, 100L);
		check("a held bot's gear rules see nothing that fits, not even a helmet", (ColdLife.fitOf(fits, 19, 7L, 30) == LivingGear.HELD) && !LivingGear.fits(helmet, LivingGear.HELD) && LivingGear.fits(helmet, ColdLife.classFit(fits, 19, 7L, 30)));
		ColdLife.holdGear(7L, false);
		check("a released bot fits its class again", ColdLife.fitOf(fits, 19, 7L, 30).equals(ColdLife.classFit(fits, 19, 7L, 30)) && (ColdLife.heldGear() == 0));
		final Set<String> duelistEarly = new HashSet<>();
		final Set<String> dancerEarly = new HashSet<>();
		boolean later = true;
		for (long id = 1; id <= 400; id++)
		{
			if (ClassPath.gearClass(0, id) == ClassPath.DUELIST)
			{
				duelistEarly.addAll(ColdLife.fitOf(fits, 0, id, 25).weapons());
				later &= ColdLife.fitOf(fits, 0, id, 40).equals(fits.fit(ClassPath.DUELIST));
			}
			if (ClassPath.gearClass(31, id) == ClassPath.SPECTRAL_DANCER)
			{
				dancerEarly.addAll(ColdLife.fitOf(fits, 31, id, 25).weapons());
			}
		}
		check("a duelist-bound fighter rolls a one-handed sword or blunt until level 40, then takes duals", duelistEarly.equals(Set.of("SWORD", "BLUNT")) && later);
		check("a Spectral Dancer-bound dark fighter carries a sword until level 40", dancerEarly.equals(Set.of("SWORD")));
		check("class masters by line", "ElfHumanFighterChange1".equals(ClassPath.master(18, 19)) && "ElfHumanFighterChange2".equals(ClassPath.master(19, 20)) && "ElfHumanFighterChange2".equals(ClassPath.master(20, 99)));
		check("mystics and priests", "ElfHumanWizardChange1".equals(ClassPath.master(10, 15)) && "ElfHumanClericChange2".equals(ClassPath.master(15, 16)) && "ElfHumanWizardChange2".equals(ClassPath.master(11, 14)));
		check("dwarves by branch", "DwarfBlacksmithChange1".equals(ClassPath.master(53, 56)) && "DwarfWarehouseChange1".equals(ClassPath.master(53, 54)) && "DwarfWarehouseChange2".equals(ClassPath.master(55, 117)));
		check("class names", "Elven Knight".equals(ClassPath.name(19)) && "Arcana Lord".equals(ClassPath.name(96)));
		final ClassPath.Quest quest = new ClassPath.Quest(ClassPath.Stage.HUNT, 19, 123L);
		check("quest round trip", quest.equals(ClassPath.Quest.decode(quest.encode())) && !quest.needsMaster());
		check("bad quest text", (ClassPath.Quest.decode("x|1|2") == null) && (ClassPath.Quest.decode(null) == null) && (ClassPath.Quest.decode("TAKE|1") == null));

		final ZoneCatalog catalog = catalog();
		final ZoneCatalog.Town alpha = catalog.town("Alpha");
		check("a master in town", catalog.masterTown("ElfHumanFighterChange1", alpha) == alpha);
		check("or the nearest gatekeeper town with one", catalog.masterTown("ElfHumanFighterChange2", alpha) == catalog.town("Beta"));
		check("or none", catalog.masterTown("OrcChange1", alpha) == null);

		// The class errand is a town goal of its own, blocked when it cannot go.
		final GoalPlanner.View ready = new GoalPlanner.View(20, 20_000L, 10L, 5000L, 2L, 2, true, "Near Woods", 10, 20, null, "take the class change quest for Elven Knight", null);
		check("a class errand sends it to town", "class".equals(GoalPlanner.plan(ready, prices(), supply()).chosen().key()));
		final GoalPlanner.View blocked = new GoalPlanner.View(20, 20_000L, 10L, 5000L, 2L, 2, true, "Near Woods", 10, 20, null, "take the class change quest for Elven Knight", "cannot afford the gatekeeper to Beta");
		check("unless it cannot go", GoalPlanner.plan(blocked, prices(), supply()).chosen().goal() == GoalPlanner.Goal.HUNT);
	}

	private static ColdLife.Context classContext() throws Exception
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
	private static long runUntil(ColdBot bot, long now, ColdLife.Context context, List<DecisionLog.Event> events, Predicate<ColdBot> done)
	{
		long time = now;
		for (int i = 0; (i < 50) && !done.test(bot); i++)
		{
			final long next = (bot.getLeg() != null) ? Math.max(time, bot.getLeg().endAt()) : (time + 60_000L);
			ColdLife.advance(bot, next, next - time, context, events);
			time = next;
		}
		return time;
	}

	/** Experimental rotating downtime: about DowntimePercent of the bots are off at a time, and an off bot hangs out in town until its stretch ends. */
	private static void testDowntime() throws Exception
	{
		ColdLife.setDowntime(20, 2);
		int off = 0;
		for (long id = 1; id <= 5000; id++)
		{
			off += (ColdLife.offDutyUntil(id, 123_456_789L) > 0) ? 1 : 0;
		}
		check("about 20% of 5,000 bots are off at a time (" + off + ")", (off > 850) && (off < 1150));
		long id = 1;
		while (ColdLife.offDutyUntil(id, 0L) == 0L)
		{
			id++;
		}
		final long until = ColdLife.offDutyUntil(id, 0L);
		check("an off stretch lasts at most 2 hours and ends on time", (until > 0L) && (until <= 7_200_000L) && (ColdLife.offDutyUntil(id, until) == 0L));
		{
			// FPC-470: a bot born inside its window plays one stretch's length before its first off-hours.
			final ColdBot newborn = bot(1, "Near Woods", 0L, 0L, 0L, 0);
			newborn.setId(id);
			newborn.setCreatedAt(1L);
			check("a newborn takes no off-hours in its first 2 hours", (ColdLife.offDutyUntil(newborn, 0L) == 0L) && (ColdLife.offDutyUntil(id, 0L) > 0L));
			long later = 7_200_002L;
			while (ColdLife.offDutyUntil(id, later) == 0L)
			{
				later += 60_000L;
			}
			check("after that it keeps its id's windows", ColdLife.offDutyUntil(newborn, later) == ColdLife.offDutyUntil(id, later));
		}
		final ColdBot bot = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		bot.setId(id);
		final List<DecisionLog.Event> events = new ArrayList<>();
		final long now = runUntil(bot, 0L, context(0), events, b -> ColdLife.AFK.equals(b.getActivity()));
		check("an off bot leaves its hunt for town and hangs out there until its stretch ends", ColdLife.AFK.equals(bot.getActivity()) && (bot.getLeg().endAt() == until) && events.stream().anyMatch(e -> e.text().startsWith("Its off-hours: stops hunting")) && (now < until));
		runUntil(bot, now, context(0), events, b -> ColdLife.TO_ZONE.equals(b.getActivity()) || ColdLife.isHunting(b.getActivity()));
		check("and goes back to hunting after it", ColdLife.TO_ZONE.equals(bot.getActivity()) || ColdLife.isHunting(bot.getActivity()));
		final ColdBot bearer = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		bearer.setId(id);
		ColdLife.setCursedBearer(b -> b == bearer);
		try
		{
			final List<DecisionLog.Event> bearerEvents = new ArrayList<>();
			ColdLife.advance(bearer, 0L, 0L, context(0), bearerEvents);
			check("a cursed weapon's bearer takes no off-hours trip to town", ColdLife.isHunting(bearer.getActivity()) && bearerEvents.stream().noneMatch(e -> e.text().startsWith("Its off-hours")));
		}
		finally
		{
			ColdLife.setCursedBearer(null);
		}
		ColdLife.setDowntime(0, 0);
		check("off by default: nobody is off", ColdLife.offDutyUntil(id, 0L) == 0L);
	}

	private static void testClassChange() throws Exception
	{
		// Without the class-change tuning a bot keeps its class.
		final ColdBot plain = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		plain.setClassId(18);
		ColdLife.advance(plain, 0L, 0L, context(0), new ArrayList<>());
		check("no class changes when they are off", (plain.getQuest() == null) && (plain.getClassId() == 18));

		// First change: the master is in its own town.
		final ColdLife.Context context = classContext();
		final ColdBot bot = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		bot.setClassId(18);
		final int target = ClassPath.next(18, bot.getId());
		final List<DecisionLog.Event> events = new ArrayList<>();
		ColdLife.advance(bot, 0L, 0L, context, events);
		check("reaching 20 starts the class change", (bot.getQuest() != null) && (bot.getQuest().stage() == ClassPath.Stage.TAKE) && (bot.getQuest().target() == target) && events.stream().anyMatch(e -> e.text().startsWith("Reached level 20: time to become a " + ClassPath.name(target))));
		check("and sends it to town", ColdLife.ESCAPING.equals(bot.getActivity()) && "town".equals(bot.getGoal()));
		long now = runUntil(bot, 0L, context, events, b -> ColdLife.CLASS_MASTER.equals(b.getActivity()));
		check("after its errands it walks to the class master", ColdLife.CLASS_MASTER.equals(bot.getActivity()) && (bot.getLeg().to().y() == 300));
		now = runUntil(bot, now, context, events, b -> !ColdLife.CLASS_MASTER.equals(b.getActivity()));
		check("takes the quest and goes hunting for it", (bot.getQuest().stage() == ClassPath.Stage.HUNT) && (bot.getQuest().endAt() == now + 600_000L) && ColdLife.TO_ZONE.equals(bot.getActivity()) && events.stream().anyMatch(e -> e.text().contains("Hunts for it for about 10 min")));
		check("still in its old class meanwhile", bot.getClassId() == 18);
		now = runUntil(bot, now, context, events, b -> (b.getQuest().stage() == ClassPath.Stage.RETURN));
		check("the quest hunt ends on time", (now >= bot.getQuest().endAt()) && events.stream().anyMatch(e -> e.text().startsWith("Finished the quest hunt for ")));
		now = runUntil(bot, now, context, events, b -> (b.getQuest() == null));
		check("hands it in and changes class", (bot.getClassId() == target) && events.stream().anyMatch(e -> e.text().equals("Became a " + ClassPath.name(target) + " at the class master in Alpha")));
		check("then heads back out", ColdLife.TO_ZONE.equals(bot.getActivity()));

		// Second change: the master is a gatekeeper hop away.
		final ColdBot knight = bot(40, "Near Woods", 20_000L, 10L, 2L, 5000);
		knight.setClassId(19);
		knight.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, 20, 0L));
		final List<DecisionLog.Event> log = new ArrayList<>();
		runUntil(knight, 0L, context, log, b -> ColdLife.TO_TOWN.equals(b.getActivity()));
		check("pays the gatekeeper to the master's town", ColdLife.TO_TOWN.equals(knight.getActivity()) && "Beta".equals(knight.getTown()) && log.stream().anyMatch(e -> e.text().equals("Paid the Alpha gatekeeper 1,000 adena to go to the class master in Beta")));
		runUntil(knight, 0L, context, log, b -> (b.getQuest().stage() == ClassPath.Stage.HUNT));
		check("and takes the quest there", (knight.getQuest().stage() == ClassPath.Stage.HUNT) && log.stream().anyMatch(e -> e.text().startsWith("Took the quest for Temple Knight from the class master in Beta")));

		// A quest length of 0 changes class on the first visit.
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		final ColdLife.Context instant = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, new long[3]);
		final ColdBot quick = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		quick.setClassId(18);
		runUntil(quick, 0L, instant, new ArrayList<>(), b -> (b.getClassId() != 18));
		check("no quest hunt when its length is 0", (quick.getClassId() == ClassPath.next(18, quick.getId())) && (quick.getQuest() == null));
		check("the first class change hands over the 15 D coupons the scripts give", quick.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 15L);
		final ColdBot second = bot(40, "Near Woods", 20_000L, 10L, 2L, 5000);
		second.setClassId(19);
		second.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, 20, 0L));
		runUntil(second, 0L, instant, new ArrayList<>(), b -> (b.getClassId() != 19));
		check("the second class change hands over 15 C coupons and no D ones", (second.getClassId() == 20) && (second.getItems().held().getOrDefault(ColdLife.COUPON_C, 0L) == 15L) && (second.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 0L));

		// A bot with its class change to do is not eligible for a raid until it is done.
		final ColdLife.Context classes = classContext();
		final ColdBot due = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		due.setClassId(18);
		final ColdBot early = bot(19, "Near Woods", 20_000L, 10L, 2L, 5000);
		early.setClassId(18);
		final ColdBot questing = bot(25, "Near Woods", 20_000L, 10L, 2L, 5000);
		questing.setClassId(18);
		questing.setQuest(new ClassPath.Quest(ClassPath.Stage.HUNT, ClassPath.next(18, questing.getId()), 1L));
		final ColdBot done = bot(25, "Near Woods", 20_000L, 10L, 2L, 5000);
		done.setClassId(ClassPath.next(18, done.getId()));
		check("a bot due its class change is not eligible for raids", ColdLife.classChangePending(due, classes) && ColdLife.classChangePending(questing, classes));
		// A bot picked for a raid stocks up first, but buys no gear.
		final ColdBot raider = bot(40, "Near Woods", 50_000L, 0L, 2L, 0);
		raider.setSoulshots(0L);
		raider.setLoot(1_000L);
		final int tier = raider.getGearTier();
		final List<DecisionLog.Event> raidLog = new ArrayList<>();
		ColdLife.prepareForRaid(raider, context(0), raidLog);
		// No Merchant system here (MerchantCrafting off: nobody makes shots), so the grocer sells its graded shots at their price, as before.
		check("a bot picked for a raid sells its loot and buys potions and shots first", (raider.getLoot() == 0L) && (raider.getPotions() > 0L) && (raider.getSoulshots() > 0L) && raidLog.stream().anyMatch(e -> e.text().startsWith("Stopped at the grocer in Alpha to stock up for the raid")));
		// With the Merchant system on and nobody selling its D shots, the grocer sells it none; the test option buys them at cost anyway.
		final GearOrders.Order[] noOrder =
		{
			null
		};
		final ColdLife.Context unsoldShots = storageContext(10, orderWorkshop(noOrder, new GearCrafting.Recipe(RECIPE, 13, 1, Map.of(IRON_ORE, 30), 1, 20)));
		final ColdBot dryRaider = bot(40, "Near Woods", 50_000L, 0L, 2L, 0);
		dryRaider.setSoulshots(0L);
		ColdLife.prepareForRaid(dryRaider, unsoldShots, new ArrayList<>());
		check("with the Merchant system on and no D shots on sale, a bot buys none at the grocer", dryRaider.getSoulshots() == 0L);
		ColdLife.setTestShotsAtCost(true);
		try
		{
			final ColdBot tester = bot(40, "Near Woods", 50_000L, 0L, 2L, 0);
			tester.setSoulshots(0L);
			ColdLife.prepareForRaid(tester, unsoldShots, new ArrayList<>());
			check("with TestShotsAtCost on it buys them in town at their price", tester.getSoulshots() > 0L);
		}
		finally
		{
			ColdLife.setTestShotsAtCost(false);
		}
		// D and better shots are needed only while somebody sells them: with nobody selling, a trip for them is never chosen.
		final GoalPlanner.View shotless = new GoalPlanner.View(40, 500_000L, 50L, 0L, 3L, 0, true, null, 0, 0, null);
		final SupplyPlanner.Prices unsold = new SupplyPlanner.Prices(prices().potion(), SupplyPlanner.NOT_SOLD, prices().escape(), SupplyPlanner.NOT_SOLD);
		final GoalPlanner.Plan noSeller = GoalPlanner.plan(shotless, unsold, supply());
		final SupplyPlanner.Prices sold = new SupplyPlanner.Prices(prices().potion(), 20L, prices().escape(), SupplyPlanner.NOT_SOLD);
		final GoalPlanner.Plan seller = GoalPlanner.plan(shotless, sold, supply());
		check("graded shots nobody sells: no trip for them, it hunts on and looks again later", (noSeller.chosen().goal() == GoalPlanner.Goal.HUNT) && GoalPlanner.describe(noSeller).contains("nobody sells them now"));
		check("graded shots on sale: the trip for them is taken", (seller.chosen().goal() == GoalPlanner.Goal.TOWN) && seller.chosen().reason().startsWith("Soulshots low"));
		check("but no gear", raider.getGearTier() == tier);
		final ColdBot stocked = bot(40, "Near Woods", 50_000L, 15L, 2L, 0);
		final List<DecisionLog.Event> stockedLog = new ArrayList<>();
		ColdLife.prepareForRaid(stocked, context(0), stockedLog);
		check("one that is stocked already buys nothing", stockedLog.isEmpty() && (stocked.getAdena() == 50_000L));
		check("one before its level, or past its class change, is", !ColdLife.classChangePending(early, classes) && !ColdLife.classChangePending(done, classes) && !ColdLife.classChangePending(due, context(0)));
		final ColdBot brokeRaider = bot(40, "Near Woods", 0L, 0L, 2L, 0);
		brokeRaider.setLoot(0L);
		final ColdBot richRaider = bot(40, "Near Woods", 50_000L, 0L, 2L, 0);
		final ColdBot stockedRaider = bot(40, "Near Woods", 0L, 15L, 2L, 0);
		check("a bot with no potions and no money to buy any is not fit for a raid", !ColdLife.canSupplyForRaid(brokeRaider, context(0)));
		check("one that can afford potions, or has them, is", ColdLife.canSupplyForRaid(richRaider, context(0)) && ColdLife.canSupplyForRaid(stockedRaider, context(0)));
		final SupplyPlanner.Params flatSupply = context(0).supply().withSoulshotsPerKill(3.0);
		final long flatTarget = SupplyPlanner.soulshotTarget(true, flatSupply);
		final long fastTarget = SupplyPlanner.soulshotTarget(true, flatSupply.withKillsPerMinute(flatSupply.killsPerMinute() * 2.0));
		check("a bot's own kill rate sets its shot stock: a fast killer carries more, none given keeps the flat rate", (fastTarget > flatTarget) && (SupplyPlanner.soulshotTarget(true, flatSupply.withKillsPerMinute(0.0)) == flatTarget));
		final ColdBot earner = bot(40, "Near Woods", 0L, 0L, 2L, 0);
		check("a bot that has earned nothing yet has no potion figure and keeps the flat habit", (ColdLife.potionCapFor(earner, 330L) < 0.0) && (ColdLife.potionCeiling(earner, 4.0) == 4.0));
		earner.setIncomeRate(100_000.0);
		check("what it can afford to drink is a share of its income over the potion price", Math.abs(ColdLife.potionCapFor(earner, 330L) - ((100_000.0 * ColdLife.POTION_SPEND_SHARE) / 330.0)) < 1e-9);
		earner.setIncomeRate(5_000_000.0);
		check("and never past the potion reuse delay", ColdLife.potionCapFor(earner, 330L) == LivingSupplies.potionThroughput(earner.getLevel()));
		earner.setIncomeRate(1_000.0);
		earner.setPotionCap(ColdLife.potionCapFor(earner, 330L));
		check("a poor earner drinks fewer than the flat habit", ColdLife.potionCeiling(earner, 4.0) < 1.0);
		brokeRaider.setShotsPerKill(-2.0);
		check("a shots-per-kill figure is never negative", brokeRaider.getShotsPerKill() == 0.0);
		brokeRaider.setKillRate(-5.0);
		check("a kill rate is never negative", brokeRaider.getKillRate() == 0.0);
		final ColdLife.Needs owed = ColdLife.needsOf(due, null, classes, 0L);
		check("the needs snapshot reports the pending class change that keeps a bot out of raids", owed.classPending() && !owed.anyOpen());
		check("a bot with no town has no errands", (owed.classErrand()[0] == null) && (owed.craftErrand()[0] == null));
	}

	/** The whole trip worked out before setting out, potions on the way, a class change that cuts a break short, and zones reached through chains of gatekeepers. */
	private static void testClassTripSafety() throws Exception
	{
		final String master = "ElfHumanFighterChange2";
		final ZoneCatalog dead = ZoneCatalog.parse(DEAD_END_XML);
		final ZoneCatalog.Route route = dead.masterRoute(master, dead.town("Dead"));
		check("the route adds up every hop: Dead to Far through the hub", (route != null) && "Hub".equals(route.first().name()) && "Far".equals(route.last().name()) && (route.fee() == 1200L));
		check("a town with the master is a free trip", (dead.masterRoute(master, dead.town("Far")).fee() == 0L) && (dead.masterRoute("NoSuchMaster", dead.town("Dead")) == null));
		check("the fees to every town through any chain", (dead.feesFrom(dead.town("Dead")).get("Far") == 1200L) && (dead.feesFrom(dead.town("Dead")).get("Dead") == 0L) && (dead.feesFrom(dead.town("Dead")).get("Pricey") == 9000L));
		check("the nearest master it can walk to", "Far".equals(dead.walkableMasterTown(master, dead.town("Dead")).name()));

		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		final long[] quest = new long[]
		{
			600_000L,
			1_200_000L,
			1_800_000L
		};
		final ColdLife.Context context = new ColdLife.Context(dead, supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, quest);

		// Enough for the first hop but not for the whole trip: it must not pay the hub and then sit there; it runs instead.
		final ColdBot short1 = bot(45, "Dead Hills", 1_000L, 10L, 2L, 6000);
		short1.setClassId(19);
		short1.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, 20, 0L));
		final List<DecisionLog.Event> shortLog = new ArrayList<>();
		runUntil(short1, 0L, context, shortLog, b -> (b.getQuest().stage() == ClassPath.Stage.HUNT));
		check("it cannot cover the whole trip, so it does not start paying for it", shortLog.stream().noneMatch(e -> e.text().startsWith("Paid the Dead gatekeeper")));
		check("it runs to the master and takes the quest", shortLog.stream().anyMatch(e -> e.text().contains("so runs to the class master in Far")) && (short1.getQuest().stage() == ClassPath.Stage.HUNT));

		// Enough for the trip with money over: the potions are bought first, and the trip is still paid.
		final ColdBot rich = bot(45, "Dead Hills", 20_000L, 0L, 2L, 6000);
		rich.setClassId(19);
		rich.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, 20, 0L));
		final List<DecisionLog.Event> richLog = new ArrayList<>();
		runUntil(rich, 0L, context, richLog, b -> (b.getQuest().stage() == ClassPath.Stage.HUNT));
		check("with money over it shops on the way, holding back the fees", richLog.stream().anyMatch(e -> e.text().startsWith("Shopped in Dead") && e.text().contains("for the way to its class master")) && richLog.stream().anyMatch(e -> e.text().contains("class master in Hub")));
		check("and still reaches the master by gatekeeper, with potions", richLog.stream().noneMatch(e -> e.text().contains("runs to")) && richLog.stream().anyMatch(e -> e.text().startsWith("Took the quest for Temple Knight from the class master in Far")) && (rich.getPotions() > 0L));

		// A class change that falls due ends a break, a rest or a trip to a zone early.
		final ColdLife.Context classes = classContext();
		final ColdBot afk = bot(20, "Near Woods", 20_000L, 10L, 2L, 0);
		afk.setClassId(18);
		afk.setActivity(ColdLife.AFK);
		afk.setTown("Alpha");
		afk.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 600_000L));
		final List<DecisionLog.Event> afkLog = new ArrayList<>();
		ColdLife.advance(afk, 1_000L, 1_000L, classes, afkLog);
		check("a class change due ends a break early", ColdLife.CLASS_MASTER.equals(afk.getActivity()) && (afk.getQuest() != null) && afkLog.stream().anyMatch(e -> e.text().contains("ends its break early")));
		final ColdBot rest = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		rest.setClassId(18);
		rest.setActivity(ColdLife.RESTING);
		rest.setLeg(TravelLeg.stay(new Point(5000, 0, 0), 0L, 600_000L));
		final List<DecisionLog.Event> restLog = new ArrayList<>();
		ColdLife.advance(rest, 1_000L, 1_000L, classes, restLog);
		check("and a rest", ColdLife.HUNTING.equals(rest.getActivity()) && (rest.getQuest() != null) && restLog.stream().anyMatch(e -> e.text().contains("ends its rest early")));
		final ColdBot trip = bot(20, "Near Woods", 20_000L, 10L, 2L, 0);
		trip.setClassId(18);
		trip.setActivity(ColdLife.TO_ZONE);
		trip.setLeg(TravelLeg.walk(new Point(0, 0, 0), new Point(5000, 0, 0), 0L, 10.0));
		final List<DecisionLog.Event> tripLog = new ArrayList<>();
		ColdLife.advance(trip, 1_000L, 1_000L, classes, tripLog);
		check("and a trip to a zone", ColdLife.HUNTING.equals(trip.getActivity()) && (trip.getQuest() != null) && tripLog.stream().anyMatch(e -> e.text().contains("ends its trip to Near Woods early")));
		final ColdBot notDue = bot(19, "Near Woods", 20_000L, 10L, 2L, 0);
		notDue.setClassId(18);
		notDue.setActivity(ColdLife.TO_ZONE);
		notDue.setLeg(TravelLeg.walk(new Point(0, 0, 0), new Point(5000, 0, 0), 0L, 10.0));
		ColdLife.advance(notDue, 1_000L, 1_000L, classes, new ArrayList<>());
		check("a class change that is not due leaves the trip alone", ColdLife.TO_ZONE.equals(notDue.getActivity()) && (notDue.getQuest() == null));

		// Back in town after something other than hunting (a raid, a death) with the level for its class change: it sees it at once.
		final ColdBot returning = bot(20, "Near Woods", 20_000L, 10L, 2L, 0);
		returning.setClassId(18);
		returning.setZone(null);
		returning.setTown("Alpha");
		returning.setActivity(ColdLife.TO_TOWN);
		returning.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		final List<DecisionLog.Event> returningLog = new ArrayList<>();
		runUntil(returning, 1L, classes, returningLog, b -> ColdLife.CLASS_MASTER.equals(b.getActivity()));
		check("a bot back in town with its class change due goes to the master", (returning.getQuest() != null) && ColdLife.CLASS_MASTER.equals(returning.getActivity()) && returningLog.stream().anyMatch(e -> e.text().startsWith("Reached level 20")));

		// Zones through a chain of gatekeepers, the total known before the bot sets out.
		final ZoneCatalog chain = ZoneCatalog.parse(DEAD_END_XML.replace("</zones>", "<zone name=\"Far Plains\" minLevel=\"40\" maxLevel=\"60\"><teleport town=\"Far\" x=\"205000\" y=\"0\" z=\"0\" fee=\"100\"/><spot x=\"206000\" y=\"0\" z=\"0\"/></zone></zones>"));
		final ZoneChooser.Choice far = ZoneChooser.route(chain.zone("Far Plains"), chain.town("Dead"), chain);
		check("a zone two gatekeepers away is reached, with every fee added up", (far != null) && (far.way() == ZoneChooser.Way.HOP) && "Far".equals(far.viaTown()) && (far.fee() == 1300L));
		check("and a bot that cannot cover all of it does not pick it", ZoneChooser.choose(new ZoneChooser.Situation(50, "Elf", null, chain.town("Dead"), 1_000L, null, 8), chain, null).zone().name().equals("Dead Hills"));

		// Outleveled and broke while hunting: it walks off to a zone that fits rather than overhunt the one it outgrew.
		final ColdBot stranded = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
		runUntil(stranded, 0L, context(0), new ArrayList<>(), b -> !"Near Woods".equals(b.getZone()) && ColdLife.HUNTING.equals(b.getActivity()));
		check("an outleveled bot with no money moves to a zone that fits", "Far Hills".equals(stranded.getZone()) || "Beyond".equals(stranded.getZone()));
	}

	// A dead-end town (Dead) whose gatekeeper reaches no class master, a hub (Hub) and a far town (Far) with the second masters;
	// Pricey also has them but costs far more to reach directly than going through the hub.
	private static final String DEAD_END_XML = "<zones>" //
		+ "<town name=\"Dead\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/><route town=\"Hub\" fee=\"500\"/><route town=\"Pricey\" fee=\"9000\"/></town>" //
		+ "<town name=\"Hub\" x=\"100000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"3\" x=\"100100\" y=\"0\" z=\"0\"/><grocer npcId=\"4\" x=\"100000\" y=\"100\" z=\"0\"/><route town=\"Dead\" fee=\"500\"/><route town=\"Far\" fee=\"700\"/></town>" //
		+ "<town name=\"Far\" x=\"200000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"5\" x=\"200100\" y=\"0\" z=\"0\"/><grocer npcId=\"6\" x=\"200000\" y=\"100\" z=\"0\"/><master script=\"ElfHumanFighterChange2\" npcId=\"7\" x=\"200000\" y=\"300\" z=\"0\"/><route town=\"Hub\" fee=\"700\"/></town>" //
		+ "<town name=\"Pricey\" x=\"300000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"8\" x=\"300100\" y=\"0\" z=\"0\"/><grocer npcId=\"9\" x=\"300000\" y=\"100\" z=\"0\"/><master script=\"ElfHumanFighterChange2\" npcId=\"10\" x=\"300000\" y=\"300\" z=\"0\"/><route town=\"Dead\" fee=\"9000\"/></town>" //
		+ "<zone name=\"Dead Hills\" minLevel=\"1\" maxLevel=\"80\"><teleport town=\"Dead\" x=\"5000\" y=\"0\" z=\"0\" fee=\"100\"/><spot x=\"6000\" y=\"0\" z=\"0\"/></zone>" //
		+ "</zones>";

	/** Free for the low levels, the class change before the shopping, a way to every master, and the class change first of all goals. */
	/** One row of a quest_steps.tsv written for a test: the columns ColdQuest reads, the rest blank. */
	private static String questRow(String... pairs)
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

	private static void testColdQuest() throws Exception
	{
		final int target = ClassPath.next(18, 1);
		final String header = "quest_id\tquest_name\tquest_run\tquest_timer_reason\ttask\tkind\tnpc_id\tnpc_name\tnpc_spawns\tspawn_at\tmonster_ids\titem_id\tneed_count\tchance\tcount_rule\tgives\ttakes\tnext_step\treward_items\treward_exp\treward_sp\tequip_item\trequires\tground";
		final String woods = "T:5000,0,0:1000000:20120=3";
		final List<String> rows = new ArrayList<>(List.of(header,
			// 9001: talk, hunt 4 drops of a sure drop, hand in for the reward
			questRow("quest_id", "9001", "quest_name", "Test Quest", "quest_run", "yes", "task", "1", "kind", "talk", "npc_id", "7001", "npc_name", "Quest Giver", "npc_spawns", "7001@0,500,0", "gives", "5001:1"),
			questRow("quest_id", "9001", "quest_name", "Test Quest", "quest_run", "yes", "task", "2", "kind", "hunt", "monster_ids", "20120", "item_id", "5002", "need_count", "4", "chance", "1.0", "count_rule", "1", "ground", woods),
			questRow("quest_id", "9001", "quest_name", "Test Quest", "quest_run", "yes", "task", "3", "kind", "deliver", "npc_id", "7002", "npc_name", "Quest Taker", "npc_spawns", "7002@0,600,0", "takes", "5002:-1", "next_step", "done", "reward_items", "5003:1", "reward_exp", "1000", "reward_sp", "200"),
			// 9002 and 9003: one hunt, to count the drops of a chance and of a count rule
			questRow("quest_id", "9002", "quest_name", "Chance Quest", "quest_run", "yes", "task", "1", "kind", "hunt", "monster_ids", "20120", "item_id", "5100", "need_count", "100000", "chance", "0.3", "count_rule", "1", "next_step", "done", "reward_items", "5300:1", "ground", woods),
			questRow("quest_id", "9003", "quest_name", "Count Quest", "quest_run", "yes", "task", "1", "kind", "hunt", "monster_ids", "20120", "item_id", "5101", "need_count", "100000", "chance", "0.5", "count_rule", "2", "next_step", "done", "reward_items", "5300:1", "ground", woods),
			// 9004: kills count only while the quest item is wielded (held in the bag)
			questRow("quest_id", "9004", "quest_name", "Equip Quest", "quest_run", "yes", "task", "1", "kind", "hunt", "monster_ids", "20120", "item_id", "5200", "need_count", "3", "chance", "1.0", "count_rule", "1", "equip_item", "6001", "next_step", "done", "reward_items", "5300:1", "ground", woods),
			// 9005: a quest the runner leaves on the timer, 9006: its monsters are spawned by the script where the bot stands
			questRow("quest_id", "9005", "quest_name", "Pet Quest", "quest_run", "no", "quest_timer_reason", "shortcut: a pet duel, upgrade with a pet duel model", "task", "", "kind", "hunt"),
			questRow("quest_id", "9006", "quest_name", "Spawn Quest", "quest_run", "yes", "task", "1", "kind", "hunt", "monster_ids", "20120", "item_id", "5400", "need_count", "2", "chance", "1.0", "count_rule", "1", "next_step", "done", "reward_items", "5300:1", "ground", "H:20120=1")));
		final java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("coldquest");
		java.nio.file.Files.write(dir.resolve("quest_steps.tsv"), rows);
		java.nio.file.Files.write(dir.resolve("quest_classes.tsv"), List.of("tier\tclass_id\tclass\tfrom_class_id\tfrom_class\tmark_items\tmaster_script\tquests",
			"1\t" + target + "\tX\t18\tY\t1\tElfHumanFighterChange1\tQ09001",
			"2\t20\tX\t19\tY\t1\tElfHumanFighterChange2\tQ09005",
			"1\t201\tX\t200\tY\t1\tElfHumanFighterChange1\tQ09001;Q09999"));
		final ColdQuest.Data data = ColdQuest.load(dir, id -> id == 20120);
		check("the quests the table runs are walked, the timer one is not", data.planned().containsAll(Set.of(9001, 9002, 9003, 9004, 9006)) && !data.planned().contains(9005) && (data.monsters().equals(Set.of(20120))));
		check("a change whose quests are all walked has no timer reason", data.timerReason(18, target) == null);
		check("a change with a quest on the timer names it, as a shortcut", data.timerReason(19, 20).equals("Q9005: shortcut: a pet duel, upgrade with a pet duel model"));
		check("a change with a quest the table lacks stays on the timer too", data.timerReason(200, 201).startsWith("Q9999: shortcut:") && (data.timerReason(5, 6) != null));

		// The state is text on the row and survives its round trip; damaged text is dropped.
		final ColdQuest.State state = new ColdQuest.State(List.of(9001, 9002), 1, Map.of(5002, 3, 5001, 1));
		check("the quest place round trips", state.equals(ColdQuest.State.decode(state.encode())) && (ColdQuest.State.decode("x|y") == null) && (ColdQuest.State.decode("") == null) && (ColdQuest.State.decode("9001|a|") == null));

		// Each kill rolls the script's chance; a count rule adds its count.
		final Random random = new Random(11);
		final List<Integer> kills = new ArrayList<>();
		for (int i = 0; i < 2000; i++)
		{
			kills.add(20120);
		}
		kills.add(20121);
		final int chanceItems = ColdQuest.kills(data, new ColdQuest.State(List.of(9002), 0, new HashMap<>()), kills, random).state().bag().getOrDefault(5100, 0);
		final int countItems = ColdQuest.kills(data, new ColdQuest.State(List.of(9003), 0, new HashMap<>()), kills, random).state().bag().getOrDefault(5101, 0);
		check("2000 kills at a 0.3 chance drop about 600 (the binomial's three sigmas)", (chanceItems > 540) && (chanceItems < 660));
		check("a count rule of 2 at 0.5 drops about 2000, and a monster the hunt does not list drops nothing", (countItems > 1880) && (countItems < 2120));
		final ColdQuest.Advance sure = ColdQuest.kills(data, new ColdQuest.State(List.of(9001), 1, new HashMap<>(Map.of(5001, 1))), List.of(20121, 20120, 20120, 20120, 20120, 20120), random);
		check("a hunt stops at the count it needs and moves on to the next task", (sure.state().task() == 2) && (sure.state().bag().get(5002) == 4));
		final ColdQuest.State bare = new ColdQuest.State(List.of(9004), 0, new HashMap<>());
		check("a kill needing an equipped quest item counts nothing without it", ColdQuest.kills(data, bare, List.of(20120, 20120), random).state().equals(bare));
		final ColdQuest.Advance armed = ColdQuest.kills(data, new ColdQuest.State(List.of(9004), 0, new HashMap<>(Map.of(6001, 1))), List.of(20120, 20120, 20120), random);
		check("and with it finishes the quest and gives the reward", armed.state().finished() && (armed.done() == 9004) && (armed.state().bag().get(5300) == 1));

		// A whole class change on the runner: the quest taken from the master, its stops, the hunt, the reward, then the class.
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		final ColdLife.Context context = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 100_000L, new long[]
		{
			600_000L,
			1_200_000L,
			1_800_000L
		}, null, null, null, null, null, data);
		final ColdBot bot = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		bot.setClassId(18);
		final List<DecisionLog.Event> events = new ArrayList<>();
		long now = 0L;
		for (int i = 0; (i < 400) && ((bot.getClassId() == 18) || (bot.getQuest() != null)); i++)
		{
			final long next = (bot.getLeg() != null) ? Math.max(now, bot.getLeg().endAt()) : (now + 60_000L);
			ColdLife.advance(bot, next, next - now, context, events);
			now = next;
			final ColdQuest.Task fight = ColdLife.questFight(bot, context);
			if ((fight != null) && ColdLife.isHunting(bot.getActivity()))
			{
				ColdLife.questKills(bot, ColdQuest.sample(fight, 3.0, context.random()), context, events);
			}
		}
		final List<String> texts = events.stream().map(DecisionLog.Event::text).toList();
		final int took = texts.indexOf(texts.stream().filter(t -> t.startsWith("Took the quests for ")).findFirst().orElse(""));
		final int giver = texts.indexOf("Saw Quest Giver for the class change quest Test Quest");
		final int hunted = texts.indexOf("Has what the quest Test Quest asks of the hunt");
		final int taker = texts.indexOf("Saw Quest Taker for the class change quest Test Quest");
		final int rewarded = texts.indexOf("Finished the quest Test Quest: 1,000 experience, 200 SP");
		final int changed = texts.indexOf("Became a " + ClassPath.name(target) + " at the class master in Alpha");
		check("it takes the quest, sees the giver, hunts, hands in, then changes class, in that order", (took >= 0) && (giver > took) && (hunted > giver) && (taker > hunted) && (rewarded > taker) && (changed > rewarded));
		check("it ends as the new class with the script's experience and SP and no quest place left", (bot.getClassId() == target) && (bot.getQuest() == null) && (bot.getQuestRun() == null) && (bot.getExpIntoLevel() == 1000L) && (bot.getSp() == 200L));
		check("and it never ran the flat timer", texts.stream().noneMatch(t -> t.contains("Hunts for it for about")));

		// The place is kept in the stats counters of its row, with no new column.
		final ColdBot mid = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		mid.setClassId(18);
		mid.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, target, 0L));
		mid.setQuestRun(state.encode());
		final ColdBot reloaded = new ColdBot();
		reloaded.setStatsJson(mid.getStatsJson());
		check("the quest place survives a save and a load", state.encode().equals(reloaded.getQuestRun()));

		// A change with a quest on the timer takes the flat quest hunt and says why.
		final ColdBot timer = bot(40, "Near Woods", 20_000L, 10L, 2L, 5000);
		timer.setClassId(19);
		timer.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, 20, 0L));
		final List<DecisionLog.Event> timerLog = new ArrayList<>();
		runUntil(timer, 0L, context, timerLog, b -> (b.getQuest().stage() == ClassPath.Stage.HUNT));
		check("a quest the runner cannot walk falls back to the flat timer and logs why", (timer.getQuest().stage() == ClassPath.Stage.HUNT) && (timer.getQuestRun() == null) && timerLog.stream().anyMatch(e -> e.text().equals("The quest for " + ClassPath.name(20) + " runs on the flat timer: Q9005: shortcut: a pet duel, upgrade with a pet duel model")));

		// Monsters the script spawns where the bot stands cannot be fought by a live character: that hunt is played cold.
		final ColdBot spawner = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		spawner.setClassId(200);
		spawner.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, 201, 0L));
		spawner.setQuestRun(new ColdQuest.State(List.of(9006), 0, new HashMap<>()).encode());
		final ColdBot walker = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		walker.setClassId(200);
		walker.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, 201, 0L));
		walker.setQuestRun(new ColdQuest.State(List.of(9002), 0, new HashMap<>()).encode());
		check("a quest hunt on the spot stays cold, one at the monsters' spawns does not", ColdLife.staysCold(spawner, context) && !ColdLife.staysCold(walker, context) && !ColdLife.staysCold(bot(20, "Near Woods", 0L, 0L, 0L, 0), context));

		// A row whose quest place is gone is not stuck on the runner, and gets no free class change: the flat timer finishes it.
		final ColdBot lost = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		lost.setClassId(200);
		lost.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, 201, 0L));
		lost.setQuestRun(new ColdQuest.State(List.of(9999), 0, new HashMap<>()).encode());
		ColdLife.advance(lost, 60_000L, 60_000L, context, new ArrayList<>());
		check("a quest place no longer walked (gone from the tables, or set False in quests.ini) finishes the change on the flat timer", (lost.getQuest() != null) && (lost.getQuest().stage() == ClassPath.Stage.HUNT) && (lost.getQuest().endAt() == (60_000L + 600_000L)) && (lost.getQuestRun() == null));

		// The real tables: the quests the generator marks run are walked, with the monsters in the fight tables.
		final java.nio.file.Path real = java.nio.file.Path.of("tools/combat_sim");
		final ColdQuest.Data actual = ColdQuest.load(real, id -> true); // the server checks each monster against NpcData
		check("the server's copy of the quest tables matches the generator's", java.util.Arrays.equals(java.nio.file.Files.readAllBytes(real.resolve("quest_steps.tsv")), java.nio.file.Files.readAllBytes(java.nio.file.Path.of("dist/game/modules/living-population/data/fight/quest_steps.tsv"))) && java.util.Arrays.equals(java.nio.file.Files.readAllBytes(real.resolve("quest_classes.tsv")), java.nio.file.Files.readAllBytes(java.nio.file.Path.of("dist/game/modules/living-population/data/fight/quest_classes.tsv"))));
		final ZoneCatalog shipped = ZoneCatalog.parse(java.nio.file.Files.readString(java.nio.file.Path.of("dist/game/modules/living-population/data/zones.xml")));
		long reached = 0;
		long hunts = 0;
		final List<String> unlisted = new ArrayList<>(); // class-quest hunts whose mapped area lists none of the hunt's monsters
		for (int quest : actual.planned())
		{
			for (ColdQuest.Task task : actual.plan(quest).tasks())
			{
				if (task.hunt())
				{
					hunts++;
					reached += ColdLife.questOnSpot(task, shipped) ? 0 : 1;
					final ZoneCatalog.Zone mapped = (task.ground() == null) ? null : ColdQuest.zoneOf(shipped, task.ground());
					// Monsters no zone lists stand apart and are drawn from the ground; where a zone within 30000 does list one, the hunt must map to a zone that does.
					if ((mapped != null) && mapped.monsters().stream().noneMatch(m -> task.ground().counts().containsKey(m.npcId()))
						&& shipped.zones().stream().anyMatch(z -> z.monsters().stream().anyMatch(m -> task.ground().counts().containsKey(m.npcId())) && z.spots().stream().anyMatch(spot -> spot.distance(task.ground().at()) <= 30_000)))
					{
						unlisted.add("quest " + quest + " task " + task.number() + " -> " + mapped.name());
					}
				}
			}
		}
		check("every class-quest hunt maps to an area that lists its monsters when one lies within reach (the unlisted: " + unlisted + ")", unlisted.isEmpty());
		// Q159 "Protect the Water Source" (levels 12 to 19): its monster is added to a zone a bot of those levels may use (ColdLife.questHuntable's gate), never a newbie ground that ends at 10.
		final QuestBook book159 = QuestBook.parse(java.nio.file.Files.readString(java.nio.file.Path.of("dist/game/modules/living-population/data/quests.xml")), java.nio.file.Files.readString(java.nio.file.Path.of("dist/game/modules/living-population/data/quest_places.xml")));
		final int water = 27017;
		final List<ZoneCatalog.Zone> waterZones = shipped.zones().stream().filter(z -> book159.hunts(z.name()).containsKey(water) || z.monsters().stream().anyMatch(m -> m.npcId() == water)).toList();
		boolean everyLevel = !waterZones.isEmpty();
		for (int level = 12; level <= 19; level++)
		{
			final int atLevel = level;
			everyLevel &= waterZones.stream().anyMatch(z -> !z.isStarter() && (atLevel >= (z.questFirst() - 3)) && (atLevel <= z.questLastLevel()));
		}
		check("Q159's Plague Zombie is huntable at every level 12 to 19 in zones the quest gate allows (" + waterZones.stream().map(ZoneCatalog.Zone::name).toList() + ")", everyLevel && waterZones.stream().noneMatch(ZoneCatalog.Zone::isStarter));
		check("some quest hunts are fought on real spawns, the rest are drawn from their ground (" + reached + " of " + hunts + " real)", (reached > 0) && (reached < hunts));
		// FPC-419: a hunt mapped to a zone above the bot's reach (Tanor Canyon, monsters 46 to 51, for a level 40 second-class quest) is drawn where it hunts.
		final ZoneCatalog.Zone tanor = shipped.zone("Tanor Canyon");
		check("Tanor Canyon is out of a level 40 bot's reach for a quest hunt, within a level 43 bot's, and a zone with no monster level never is", (tanor != null) && ColdLife.questOutOfReach(40, tanor) && !ColdLife.questOutOfReach(43, tanor) && !ColdLife.questOutOfReach(1, null));
		// FPC-438: a zone takes one bot per two monsters it spawns at most, and a bot that finds nothing to fight leaves it.
		final ZoneCatalog.Zone plateau = shipped.zone("The Immortal Plateau");
		check("The Immortal Plateau (11 monsters) takes 6 bots, a zone of 32 monsters or more keeps the full ZoneCapacity, and 0 stays unlimited", (plateau != null) && (ZoneChooser.capacityOf(plateau, 16) == 6) && shipped.zones().stream().anyMatch(z -> ZoneChooser.capacityOf(z, 16) == 16) && (ZoneChooser.capacityOf(plateau, 0) == 0));
		// Sub-zones: each part of a ground is a zone of its own that names its ground; the crafting trip resolves its ground, whatever the parts.
		final ZoneCatalog parted = ZoneCatalog.parse("<zones><town name=\"T\" x=\"0\" y=\"0\" z=\"0\"><grocer npcId=\"1\" x=\"0\" y=\"0\" z=\"0\"/></town>"
			+ "<zone name=\"Valley: Area 1\" minLevel=\"36\" maxLevel=\"39\" ground=\"Valley\"><teleport town=\"T\" x=\"1\" y=\"1\" z=\"1\" fee=\"5\"/><spot x=\"1\" y=\"1\" z=\"1\"/></zone>"
			+ "<zone name=\"Valley: Area 2\" minLevel=\"40\" maxLevel=\"42\" ground=\"Valley\" description=\"past the pillars\"><teleport town=\"T\" x=\"1\" y=\"1\" z=\"1\" fee=\"5\"/><spot x=\"9\" y=\"9\" z=\"1\"/></zone>"
			+ "<zone name=\"Plain\" minLevel=\"1\" maxLevel=\"5\"><spot x=\"1\" y=\"1\" z=\"1\"/></zone></zones>");
		check("a part names its ground (its own name when unsplit), a ground lists its parts, and the decision log words a part's description",
			parted.zone("Valley: Area 2").ground().equals("Valley") && parted.zone("Plain").ground().equals("Plain") && (parted.groundOf("Valley").size() == 2) && parted.anyOfGround("Valley").name().equals("Valley: Area 1")
				&& parted.zone("Valley: Area 2").levelsText().equals(" (levels 40 to 42, past the pillars)") && parted.zone("Valley: Area 1").levelsText().equals(" (levels 36 to 39)"));
		// A bot saved before the split names a ground as its zone: it moves to the area of that ground that suits its level, else Area 1; names that are zones stay.
		check("a saved pre-split zone name maps to the ground's area for the bot's level (else Area 1), and a current name, null or unknown name is kept",
			"Valley: Area 2".equals(parted.migrated("Valley", 41)) && "Valley: Area 1".equals(parted.migrated("Valley", 20)) && "Valley: Area 1".equals(parted.migrated("Valley: Area 1", 41))
				&& "Plain".equals(parted.migrated("Plain", 3)) && (parted.migrated(null, 3) == null) && "Nowhere".equals(parted.migrated("Nowhere", 3)));
		final java.util.List<String> unmapped = new ArrayList<>();
		for (String old : java.util.List.of("Abandoned Camp", "Cruma Tower", "Elven Forest", "Plains of Dion", "Ivory Tower", "Swampland", "The Immortal Plateau, Southern Region", "Tower of Insolence", "Windy Hill", "Hot Springs"))
		{
			final String moved = shipped.migrated(old, 40);
			if ((shipped.zone(moved) == null) || !shipped.zone(moved).ground().equals(old))
			{
				unmapped.add(old + " -> " + moved);
			}
		}
		// Deaths count per ground: two deaths in different areas of a ground make the bot avoid every area of it.
		final ColdRisk.Params deathParams = new ColdRisk.Params(0.5, 60_000L, 600_000L, 60_000L, 3_600_000L);
		final ColdRisk.State once = ColdRisk.died(ColdRisk.State.EMPTY, parted.zone("Valley: Area 1").ground(), 1_000L, deathParams);
		final ColdRisk.State twice = ColdRisk.died(once, parted.zone("Valley: Area 2").ground(), 2_000L, deathParams);
		check("two deaths in two areas of one ground avoid the whole ground, and not another ground",
			twice.avoids("Valley: Area 1", "Valley", 3_000L) && twice.avoids("Valley: Area 2", "Valley", 3_000L) && !twice.avoids("Plain", "Plain", 3_000L) && !once.avoids("Valley: Area 1", "Valley", 3_000L));
		final ZoneCatalog avoidCatalog = ZoneCatalog.parse("<zones><town name=\"T\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/></town>"
			+ "<zone name=\"Valley: Area 1\" ground=\"Valley\" minLevel=\"36\" maxLevel=\"40\"><spot x=\"3000\" y=\"0\" z=\"0\"/></zone><zone name=\"Valley: Area 2\" ground=\"Valley\" minLevel=\"36\" maxLevel=\"40\"><spot x=\"6000\" y=\"0\" z=\"0\"/></zone>"
			+ "<zone name=\"Plain\" minLevel=\"36\" maxLevel=\"40\"><spot x=\"9000\" y=\"0\" z=\"0\"/></zone></zones>");
		final ZoneChooser.Choice elsewhere = ZoneChooser.choose(new ZoneChooser.Situation(37, "Elf", null, avoidCatalog.town("T"), 1000L, null, 8, "Valley", false, false, null), avoidCatalog, null);
		check("a bot avoiding a ground picks no area of it", (elsewhere != null) && "Plain".equals(elsewhere.zone().name()));
		check("the catalog finds a zone and a ground's parts from maps built once", (parted.zone("Nowhere") == null) && (parted.zone(null) == null) && parted.groundOf("Nothing").isEmpty() && parted.monsterIds(parted.zone("Plain")).isEmpty());
		// A zone that holds a quest monster serves the quest's levels beyond its band (questMin, questLast), and only for quests: its band and lastLevel stay.
		final ZoneCatalog questy = ZoneCatalog.parse("<zones><zone name=\"Q\" minLevel=\"20\" maxLevel=\"24\" mobLevel=\"21.0\" questMin=\"13\" questLast=\"30\"><spot x=\"1\" y=\"1\" z=\"1\"/></zone><zone name=\"P\" minLevel=\"20\" maxLevel=\"24\" mobLevel=\"21.0\"><spot x=\"1\" y=\"1\" z=\"1\"/></zone></zones>");
		check("questFirst and questLastLevel reach past the band for a quest zone and equal the band's for others",
			(questy.zone("Q").questFirst() == 13) && (questy.zone("Q").questLastLevel() == 30) && (questy.zone("Q").minLevel() == 20) && (questy.zone("Q").lastLevel() == 26)
				&& (questy.zone("P").questFirst() == 20) && (questy.zone("P").questLastLevel() == 26) && !questy.zone("Q").suits(15));
		// A saved row: all five zone names it keeps (zone, farming, dry zone, the death and avoid zones) are moved; names that exist stay.
		final ColdBot saved = bot(40, "Cruma Tower", 0L, 0L, 0L, 0);
		saved.setFarming("Ivory Tower");
		saved.setDry("Elven Forest", 5_000L);
		saved.setRisk(new ColdRisk.State(7L, "Swampland", 1, 99L, "Hot Springs", 123L));
		final String movedTo = ColdLife.migrateZones(saved, shipped);
		final ZoneCatalog.Zone movedZone = shipped.zone(movedTo);
		check("a saved row's zone, farming and dry zones move to areas of their grounds; its death and avoid names stay grounds, which every area of the ground matches, keeping the counters",
			(movedZone != null) && movedZone.ground().equals("Cruma Tower") && shipped.zone(saved.getFarming()).ground().equals("Ivory Tower") && shipped.zone(saved.getDryZone()).ground().equals("Elven Forest") && (saved.getDryMs() == 5_000L)
				&& "Swampland".equals(saved.getRisk().deathZone()) && "Hot Springs".equals(saved.getRisk().avoidZone()) && saved.getRisk().avoids(shipped.groundOf("Hot Springs").get(0).name(), "Hot Springs", 100L)
				&& (saved.getRisk().huntedSinceRestMs() == 7L) && (saved.getRisk().zoneDeaths() == 1) && (saved.getRisk().lastDeathAt() == 99L) && (saved.getRisk().avoidUntil() == 123L));
		final ColdBot clean = bot(40, "Near Woods", 0L, 0L, 0L, 0);
		clean.setRisk(ColdRisk.State.EMPTY);
		check("a row with current names, or none, is left as it was", "Near Woods".equals(ColdLife.migrateZones(clean, catalog())) && (clean.getFarming() == null) && (clean.getDryZone() == null) && (clean.getRisk().avoidZone() == null));
		check("the old zone names bots may have saved all map to an area of the same ground (" + unmapped + ")", unmapped.isEmpty());
		final ZoneCatalog.Zone craft = shipped.anyOfGround(ColdLife.CRAFT_ZONE);
		check("the Merchant's crafting ground resolves in the shipped catalog and has a gatekeeper route from the materials town", (craft != null) && (craft.teleportFrom(ColdLife.MATERIALS_TOWN) != null));
		final ColdBot orc = bot(11, "The Immortal Plateau", 20_000L, 10L, 2L, 5000);
		final List<DecisionLog.Event> dryLog = new ArrayList<>();
		final boolean early = ColdLife.zoneHunted(orc, plateau, 0, 20L * 60_000L, 1_000L, null, dryLog);
		final long dryAfter20 = orc.getDryMs();
		ColdLife.zoneHunted(orc, plateau, 1, 5L * 60_000L, 2_000L, null, dryLog);
		final boolean reset = (orc.getDryZone() == null);
		ColdLife.zoneHunted(orc, plateau, 0, 20L * 60_000L, 3_000L, null, dryLog);
		final boolean left = ColdLife.zoneHunted(orc, plateau, 0, 10L * 60_000L, 4_000L, null, dryLog);
		check("20 minutes without a kill is not yet enough, a kill starts the count again, and 30 minutes makes it stay away from the zone", !early && (dryAfter20 == 20L * 60_000L) && reset && left && orc.getRisk().avoids("The Immortal Plateau", 5_000L) && dryLog.stream().anyMatch(e -> e.text().startsWith("Found nothing it could fight in The Immortal Plateau for 30 min")));
		long tanorHunts = 0;
		for (int quest : actual.planned())
		{
			for (ColdQuest.Task task : actual.plan(quest).tasks())
			{
				final ZoneCatalog.Zone mapped = task.hunt() ? ColdQuest.zoneOf(shipped, task.ground()) : null;
				tanorHunts += ((mapped != null) && ColdLife.questOutOfReach(40, mapped)) ? 1 : 0;
			}
		}
		check("some quest hunts map to a zone above a level 40 bot's reach (Tanor Canyon or another), which it now hunts where it stands (" + tanorHunts + ")", tanorHunts > 0);
		// A level 11 Dwarf that outgrew its newbie grounds hunts on its own land (Abandoned Coal Mines from 11), not across the map at Talking Island.
		final ZoneChooser.Choice dwarf11 = ZoneChooser.choose(new ZoneChooser.Situation(11, "Dwarf", shipped.zone("Dwarven Village newbie grounds"), shipped.town("Dwarven Village"), 0L, null, 0, null, true, false), shipped, null);
		check("a level 11 Dwarf with no adena and no scroll leaves its newbie grounds for a part of the Abandoned Coal Mines (" + ((dwarf11 == null) ? "none" : dwarf11.zone().name()) + ")", (dwarf11 != null) && dwarf11.zone().ground().equals("Abandoned Coal Mines"));
		// FPC-434: a Rogue on Path to a Rogue's Cat's Eye Bandit hunt starts its spans from the Abandoned Camp spot nearest the bandits, not the one nearest where it stands.
		final ColdQuest.Plan rogue = actual.plan(403);
		int bandits = -1;
		for (int i = 0; i < rogue.tasks().size(); i++)
		{
			if (rogue.tasks().get(i).hunt() && rogue.tasks().get(i).ground().counts().containsKey(27038))
			{
				bandits = i;
			}
		}
		final ZoneCatalog.Zone camp = ColdQuest.zoneOf(shipped, rogue.tasks().get(Math.max(0, bandits)).ground()); // the Abandoned Camp part that holds the bandits
		final ColdBot runner = bot(40, camp.name(), 20_000L, 10L, 2L, 5000);
		runner.setClassId(0);
		runner.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, 7, 0L));
		runner.setQuestRun(new ColdQuest.State(List.of(403), Math.max(0, bandits), new HashMap<>(Map.of(1181, 1, 1182, 1))).encode());
		final ZoneCatalog.Point questHome = ColdLife.questHome(runner, camp, actual, shipped);
		final ZoneCatalog.Point bandit = rogue.tasks().get(Math.max(0, bandits)).ground().at();
		// A bot saved under the old unsplit "Abandoned Camp" migrates to the area it stands in (or walks to), not the first that suits its level.
		final ZoneCatalog.Point inArea3 = shipped.zone("Abandoned Camp: Area 3").spots().get(0);
		check("an old Abandoned Camp bot standing in Area 3 migrates to Area 3 (" + shipped.migrated("Abandoned Camp", 19, inArea3) + ")", "Abandoned Camp: Area 3".equals(shipped.migrated("Abandoned Camp", 19, inArea3)));
		check("without a position it migrates by level as before", shipped.zone(shipped.migrated("Abandoned Camp", 19)) != null);
		check("a zone name that still exists is kept", "Abandoned Camp: Area 1".equals(shipped.migrated("Abandoned Camp: Area 1", 19, inArea3)));
		final int campBandits = camp.monsters().stream().filter(m -> m.npcId() == 27038).mapToInt(ZoneCatalog.Monster::count).sum();
		final boolean mostBandits = shipped.groundOf(camp.ground()).stream().allMatch(part -> part.monsters().stream().filter(m -> m.npcId() == 27038).mapToInt(ZoneCatalog.Monster::count).sum() <= campBandits);
		check("the Rogue's bandit hunt maps to the Abandoned Camp area holding the most Cat's Eye Bandits (" + camp.name() + ", " + campBandits + "), not the nearest area listing one", (bandits >= 0) && camp.ground().equals("Abandoned Camp") && mostBandits && (campBandits >= 5));
		check("the Rogue's quest home is that area's spot nearest the bandits' ground", (questHome != null) && camp.spots().stream().allMatch(spot -> spot.distance(bandit) >= questHome.distance(bandit)));
		runner.setQuestSkipAt(1L);
		check("and none while the quest runs on the timer", ColdLife.questHome(runner, camp, actual, shipped) == null);
		check("the 28 quests the generator marks run are all walked", (actual.planned().size() == 28) && actual.planned().containsAll(Set.of(401, 402, 211, 212, 217, 218, 222, 228)));
		check("a first class change on the runner has no timer reason, one on a quest it leaves has", (actual.timerReason(0, 1) == null) && actual.timerReason(44, 45).startsWith("Q414: shortcut: drop chance depends on the items held") && actual.timerReason(53, 54).startsWith("Q417: shortcut:"));
		final ColdQuest.Plan warrior = actual.plan(401);
		final ColdQuest.Task hunt = warrior.tasks().get(2);
		check("Path to a Warrior is Auron, Simplon, 10 drops at 0.4, back to Simplon, Auron, 20 more with item 1142 held, then Auron's reward", (warrior.tasks().size() == 7) && (warrior.tasks().get(0).npc() == 30010) && (warrior.tasks().get(1).npc() == 30253) && hunt.hunt() && (hunt.hunts().get(0).chance() == 0.4) && (hunt.hunts().get(0).need() == 10) && (warrior.tasks().get(5).hunts().get(0).equip().equals(Set.of(1142))) && (warrior.tasks().get(6).reward().equals(Map.of(1145, 1))) && (warrior.tasks().get(6).exp() == 3200L) && (warrior.tasks().get(6).sp() == 1500L));
		check("a quest hunt's ground holds its monsters at the spawn counts the datapack has", hunt.ground().counts().size() == 2);
		check("the sagas stay on the timer for their Halisha mark chain", actual.plan(70) == null);
	}

	/** Pet quests on the quest runner: each bot picks a wolf (Q419) or a hatchling (Q420) once, walks the quest when it has the level, and gets the pet's item. */
	private static void testPetQuest() throws Exception
	{
		try
		{
			testPetQuestBody();
		}
		finally
		{
			ColdLife.setPetQuestChance(7); // a failed check must not leave the globals changed
			ColdLife.setBabyPetShare(25);
		}
	}

	private static void testPetQuestBody() throws Exception
	{
		final String header = String.join("\t", "quest_id", "quest_name", "quest_run", "quest_timer_reason", "task", "kind", "npc_id", "npc_name", "npc_spawns", "spawn_at", "monster_ids", "item_id", "need_count", "chance", "count_rule", "gives", "takes", "next_step", "reward_items", "reward_exp", "reward_sp", "equip_item", "requires", "ground", "sp_per_item", "adena");
		final String woods = "T:5000,0,0:1000000:20120=3";
		final java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("petquest");
		java.nio.file.Files.write(dir.resolve("quest_steps.tsv"), List.of(header));
		java.nio.file.Files.write(dir.resolve("quest_classes.tsv"), List.of("tier\tclass_id\tclass\tfrom_class_id\tfrom_class\tmark_items\tmaster_script\tquests"));
		java.nio.file.Files.write(dir.resolve("pet_quests.tsv"), List.of(header,
			// 41901: the Elf's Get a Pet, cut to a talk, a sure hunt of 2 and a paid hand-in
			questRow("quest_id", "41901", "quest_name", "Get a Pet", "quest_run", "yes", "task", "1", "kind", "talk", "npc_id", "7001", "npc_name", "Pet Giver", "npc_spawns", "7001@0,500,0", "gives", "3419:1"),
			questRow("quest_id", "41901", "quest_name", "Get a Pet", "quest_run", "yes", "task", "2", "kind", "hunt", "monster_ids", "20120", "item_id", "3424", "need_count", "2", "chance", "1.0", "count_rule", "1", "ground", woods),
			questRow("quest_id", "41901", "quest_name", "Get a Pet", "quest_run", "yes", "task", "3", "kind", "talk", "npc_id", "7002", "npc_name", "Pet Taker", "npc_spawns", "7002@0,600,0", "takes", "3419:1;3424:-1", "next_step", "done", "reward_items", "2375:1", "reward_exp", "0", "reward_sp", "0", "adena", "300"),
			questRow("quest_id", "420", "quest_name", "Little Wing", "quest_run", "yes", "task", "1", "kind", "talk", "npc_id", "7003", "npc_name", "Wing Giver", "npc_spawns", "7003@0,500,0", "next_step", "done", "reward_items", "3500:1", "reward_exp", "0", "reward_sp", "0"),
			// 4201: a baby pet quest cut to one hand-in that gives the Baby Buffalo Panpipe
			questRow("quest_id", "4201", "quest_name", "Help the Uncle!", "quest_run", "yes", "task", "1", "kind", "talk", "npc_id", "7003", "npc_name", "Wing Giver", "npc_spawns", "7003@0,500,0", "next_step", "done", "reward_items", "6648:1", "reward_exp", "0", "reward_sp", "0")));
		final ColdQuest.Data data = ColdQuest.load(dir, id -> id == 20120);
		ColdQuest.loadPlans(data, dir.resolve("pet_quests.tsv"), id -> id == 20120);
		check("the pet plans load beside the class quests, with the hand-in's cost on its task", data.planned().equals(Set.of(41901, 420, 4201)) && (data.cost(41901, 2) == 300L) && (data.cost(41901, 1) == 0L));
		// PetQuestChance: about that share of bots want a pet, summoners never; the rest of the test lets every bot want one.
		long wanting = 0;
		for (long id = 1; id <= 10_000; id++)
		{
			wanting += ColdLife.wantsPet(id, 0) ? 1 : 0;
		}
		check("at the default 7%, about 700 of 10,000 bots want a pet (" + wanting + ")", (wanting > 600) && (wanting < 800));
		ColdLife.setPetQuestChance(100);
		ColdLife.setBabyPetShare(0); // the wolf and hatchling walks below are for bots that pick them
		check("a summoner never wants a pet, even at 100%", ColdLife.wantsPet(1, 0) && !ColdLife.wantsPet(1, 14)); // 14: Warlock
		int wolfId = 1;
		while (ColdLife.petIsHatchling(wolfId))
		{
			wolfId++;
		}
		int hatchId = 1;
		while (!ColdLife.petIsHatchling(hatchId))
		{
			hatchId++;
		}
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		final ColdLife.Context context = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 100_000L, null, null, null, null, null, null, data);

		// A wolf bot at level 20 walks Get a Pet: the giver, the hunt, the paid hand-in, then the Wolf Collar in its bag.
		final ColdBot wolf = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		wolf.setId(wolfId);
		final List<DecisionLog.Event> events = new ArrayList<>();
		long now = 0L;
		for (int i = 0; (i < 400) && !ColdLife.PET_DONE.equals(wolf.getPetRun()); i++)
		{
			final long next = (wolf.getLeg() != null) ? Math.max(now, wolf.getLeg().endAt()) : (now + 60_000L);
			ColdLife.advance(wolf, next, next - now, context, events);
			now = next;
			final ColdQuest.Task fight = ColdLife.questFight(wolf, context);
			if ((fight != null) && ColdLife.isHunting(wolf.getActivity()))
			{
				ColdLife.questKills(wolf, ColdQuest.sample(fight, 3.0, context.random()), context, events);
			}
		}
		final List<String> texts = events.stream().map(DecisionLog.Event::text).toList();
		final int took = texts.indexOf("Reached level 20: wants a wolf. Takes the pet quest Get a Pet");
		final int giver = texts.indexOf("Saw Pet Giver for the pet quest Get a Pet");
		final int hunted = texts.indexOf("Has what the quest Get a Pet asks of the hunt");
		final int taker = texts.indexOf("Saw Pet Taker for the pet quest Get a Pet (paid 300 adena for the materials)");
		final int got = texts.indexOf("Finished the pet quest Get a Pet: got a Wolf Collar");
		check("a wolf bot takes Get a Pet, sees the giver, hunts, pays and hands in, then has its collar, in that order", (took >= 0) && (giver > took) && (hunted > giver) && (taker > hunted) && (got > taker));
		check("the collar is in its bag and the quest is done for good", (wolf.getItems().carried().getOrDefault(2375, 0L) == 1L) && ColdLife.PET_DONE.equals(wolf.getPetRun()));
		final ColdBot reloaded = new ColdBot();
		reloaded.setStatsJson(wolf.getStatsJson());
		check("the pet quest place survives a save and a load", ColdLife.PET_DONE.equals(reloaded.getPetRun()));

		// A hatchling bot waits for level 35; a wolf bot below 15 waits too.
		final ColdBot young = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		young.setId(hatchId);
		ColdLife.advance(young, 60_000L, 60_000L, context, new ArrayList<>());
		final ColdBot low = bot(14, "Near Woods", 20_000L, 10L, 2L, 5000);
		low.setId(wolfId);
		ColdLife.advance(low, 60_000L, 60_000L, context, new ArrayList<>());
		long hatchlings = 0;
		for (long id = 1; id <= 1000; id++)
		{
			hatchlings += ColdLife.petIsHatchling(id) ? 1 : 0;
		}
		check("ids 1-1000 split about evenly between wolves and hatchlings (" + hatchlings + " hatchlings)", (hatchlings > 400) && (hatchlings < 600));
		check("a hatchling bot below 35 and a wolf bot below 15 take no pet quest", (young.getPetRun() == null) && (low.getPetRun() == null));

		// A hot bot's pet item is held for its live character, not put in the row's bag (the next capture reads it back).
		final ColdBot hot = bot(35, "Near Woods", 20_000L, 10L, 2L, 5000);
		hot.setId(hatchId);
		hot.setHotLock(true);
		final List<DecisionLog.Event> hotLog = new ArrayList<>();
		runUntil(hot, 0L, context, hotLog, b -> ColdLife.PET_DONE.equals(b.getPetRun()));
		final List<Integer> heldItems = List.copyOf(hot.takeQuestItems().keySet());
		check("a hot hatchling bot gets a Dragonflute held for its character (Wind or Star) and none in the row", (heldItems.size() == 1) && Set.of(3500, 3501).contains(heldItems.get(0)) && (hot.getItems().carried().getOrDefault(heldItems.get(0), 0L) == 0L) && hot.takeQuestItems().isEmpty());

		// Q421: a grown hatchling (pet level 55, owner level 45, one flute) swaps its flute for the matching bugle, keeping the pet's level and experience.
		final java.nio.file.Path stridersDir = java.nio.file.Files.createTempDirectory("striderquest");
		java.nio.file.Files.write(stridersDir.resolve("quest_steps.tsv"), List.of(header));
		java.nio.file.Files.write(stridersDir.resolve("quest_classes.tsv"), List.of("tier\tclass_id\tclass\tfrom_class_id\tfrom_class\tmark_items\tmaster_script\tquests"));
		java.nio.file.Files.write(stridersDir.resolve("pet_quests.tsv"), List.of(header,
			questRow("quest_id", "421", "quest_name", "Little Wing's Big Adventure", "quest_run", "yes", "task", "1", "kind", "talk", "npc_id", "7003", "npc_name", "Mimyu", "npc_spawns", "7003@0,500,0", "next_step", "done", "reward_items", "4422:1", "reward_exp", "0", "reward_sp", "0")));
		final ColdQuest.Data striders = ColdQuest.load(stridersDir, id -> id == 20120);
		ColdQuest.loadPlans(striders, stridersDir.resolve("pet_quests.tsv"), id -> id == 20120);
		final ColdLife.Context striderContext = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 100_000L, null, null, null, null, null, null, striders);
		final ColdBot grown = bot(45, "Near Woods", 20_000L, 10L, 2L, 5000);
		grown.setId(hatchId);
		grown.setPetRun(ColdLife.PET_DONE);
		grown.setPet("55:1234567");
		grown.getItems().takeIn(3501, 1L);
		final ColdBot wolfy = bot(45, "Near Woods", 20_000L, 10L, 2L, 5000);
		wolfy.setId(wolfId);
		wolfy.setPetRun(ColdLife.PET_DONE);
		wolfy.setPet("55:1234567");
		wolfy.getItems().takeIn(3501, 1L);
		final ColdBot smallPet = bot(45, "Near Woods", 20_000L, 10L, 2L, 5000);
		smallPet.setId(hatchId);
		smallPet.setPetRun(ColdLife.PET_DONE);
		smallPet.setPet("54:1");
		smallPet.getItems().takeIn(3500, 1L);
		final ColdBot twoFlutes = bot(45, "Near Woods", 20_000L, 10L, 2L, 5000);
		twoFlutes.setId(hatchId);
		twoFlutes.setPetRun(ColdLife.PET_DONE);
		twoFlutes.setPet("55:1");
		twoFlutes.getItems().takeIn(3500, 1L);
		twoFlutes.getItems().takeIn(3502, 1L);
		final ColdBot lowOwner = bot(44, "Near Woods", 20_000L, 10L, 2L, 5000);
		lowOwner.setId(hatchId);
		lowOwner.setPetRun(ColdLife.PET_DONE);
		lowOwner.setPet("55:1");
		lowOwner.getItems().takeIn(3500, 1L);
		check("Q421 starts only for a hatchling bot at level 45 with one flute and a pet of level 55, never a wolf bot", ColdLife.wantsStrider(grown) && !ColdLife.wantsStrider(wolfy) && !ColdLife.wantsStrider(smallPet) && !ColdLife.wantsStrider(twoFlutes) && !ColdLife.wantsStrider(lowOwner));
		final List<DecisionLog.Event> striderLog = new ArrayList<>();
		runUntil(grown, 0L, striderContext, striderLog, b -> ColdLife.PET_DONE.equals(b.getPetRun()) && b.questDone(421));
		final List<String> striderTexts = striderLog.stream().map(DecisionLog.Event::text).toList();
		check("the Star flute (3501) became the Dragon Bugle of Star (4423) with the pet's level and experience kept, and the log says so", (grown.getItems().carried().getOrDefault(4423, 0L) == 1L) && (grown.getItems().carried().getOrDefault(3501, 0L) == 0L) && "55:1234567".equals(grown.getPet()) && striderTexts.contains("Finished Little Wing's Big Adventure: the hatchling became a Star Strider"));
		check("the finished bot does not take Q421 again, and the bugle calls no fighting pet", !ColdLife.wantsStrider(grown) && !ColdLife.PET_ITEMS.contains(4423) && ColdLife.PET_KEPT.contains(4423));
		final ColdBot stored = bot(45, "Near Woods", 20_000L, 10L, 2L, 5000);
		stored.setId(hatchId);
		stored.setPetRun(ColdLife.PET_DONE);
		stored.setPet("55:9");
		stored.setItems(BotItems.decode(null, "3500:1")); // a town visit put its kept flute in the warehouse
		final boolean startsFromWarehouse = ColdLife.wantsStrider(stored);
		runUntil(stored, 0L, striderContext, new ArrayList<>(), b -> b.questDone(421));
		check("a flute in the warehouse still starts Q421 and the swap takes it from there", startsFromWarehouse && (stored.getItems().held().getOrDefault(4422, 0L) == 1L) && (stored.getItems().held().getOrDefault(3500, 0L) == 0L));
		final ColdBot hotStored = bot(45, "Near Woods", 20_000L, 10L, 2L, 5000);
		hotStored.setId(hatchId);
		hotStored.setPetRun(ColdLife.PET_DONE);
		hotStored.setPet("55:9");
		hotStored.setItems(BotItems.decode(null, "3500:1"));
		hotStored.setHotLock(true);
		check("a hot bot with the flute only in the warehouse starts Q421 like a cold one (the hand-over gives its live character the stored flute)", ColdLife.wantsStrider(hotStored) && ColdLife.wantsStrider(stored0(hotStored)));
		final ColdBot hotGrown = bot(45, "Near Woods", 20_000L, 10L, 2L, 5000);
		hotGrown.setId(hatchId);
		hotGrown.setPetRun(ColdLife.PET_DONE);
		hotGrown.setPet("60:5");
		hotGrown.getItems().takeIn(3502, 1L);
		hotGrown.setHotLock(true);
		final Map<Integer, Long> hotHeld = new HashMap<>();
		runUntil(hotGrown, 0L, striderContext, new ArrayList<>(), b ->
		{
			hotHeld.putAll(b.takeQuestItems());
			return !hotHeld.isEmpty();
		});
		check("a hot bot's Twilight flute becomes a Twilight bugle (4424) held for its character, the quest is not done until the live swap, the row waits for the capture", hotHeld.equals(Map.of(4424, 1L)) && !hotGrown.questDone(421) && ColdLife.PET_DONE.equals(hotGrown.getPetRun()) && (hotGrown.getItems().carried().getOrDefault(4424, 0L) == 1L) && (hotGrown.getItems().carried().getOrDefault(3502, 0L) == 0L));
		final ColdBot warehoused = bot(45, "Near Woods", 20_000L, 10L, 2L, 5000);
		warehoused.setItems(BotItems.decode(null, "3500:1"));
		check("a flute in the warehouse is still the bot's pet item, so its pet keeps fighting and eating", (ColdLife.petItemOf(warehoused) == 3500) && (ColdLife.petItemOf(bot(45, "Near Woods", 20_000L, 10L, 2L, 5000)) == 0));

		// The shipped table: one Get a Pet plan per race and Little Wing, Maria's materials paid.
		final ColdQuest.Data actual = ColdQuest.load(java.nio.file.Path.of("tools/combat_sim"), null);
		final int classPlans = actual.planned().size();
		ColdQuest.loadPlans(actual, java.nio.file.Path.of("dist/game/modules/living-population/data/fight/pet_quests.tsv"), id -> true);
		ColdLife.setPetQuestChance(7);
		// Baby pets: fighters only, about BabyPetShare of them, all three pets picked; the quest ends with the pet's item.
		ColdLife.setBabyPetShare(25);
		long babies = 0;
		final Set<Integer> picked = new java.util.HashSet<>();
		boolean casters = false;
		for (long id = 1; id <= 4000; id++)
		{
			final int quest = ColdLife.babyPetQuest(id, 0); // 0: Human Fighter
			babies += (quest != 0) ? 1 : 0;
			picked.add(quest);
			casters |= (ColdLife.babyPetQuest(id, 10) != 0) || (ColdLife.babyPetQuest(id, 14) != 0); // 10: Human Mystic, 14: Warlock
		}
		check("about 25% of fighters take a baby pet, all three kinds, and no mystic or summoner does (" + babies + ")", (babies > 800) && (babies < 1200) && picked.containsAll(Set.of(4201, 4301, 4401)) && !casters);
		ColdLife.setBabyPetShare(100);
		ColdLife.setPetQuestChance(100);
		long babyId = 1;
		while (ColdLife.babyPetQuest(babyId, 0) != 4201)
		{
			babyId++;
		}
		final ColdBot baby = bot(25, "Near Woods", 20_000L, 10L, 2L, 5000);
		baby.setId(babyId);
		ColdLife.advance(baby, 60_000L, 60_000L, context, new ArrayList<>());
		check("a baby pet bot below 26 takes no pet quest", baby.getPetRun() == null);
		baby.setLevel(26);
		runUntil(baby, 60_000L, context, new ArrayList<>(), b -> ColdLife.PET_DONE.equals(b.getPetRun()));
		check("a baby pet bot at 26 walks the quest and ends with the Baby Buffalo Panpipe", (baby.getItems().carried().getOrDefault(6648, 0L) == 1L) && ColdLife.PET_DONE.equals(baby.getPetRun()));
		ColdLife.setPetQuestChance(7);
		ColdLife.setBabyPetShare(25);
		check("the shipped pet table walks Get a Pet for the five races, Little Wing, its Big Adventure and the three baby pets (Q421, Mimyu takes the flute)", actual.planned().containsAll(Set.of(41900, 41901, 41902, 41903, 41904, 420, 421)) && actual.planned().containsAll(Set.of(4201, 4301, 4401)) && (actual.planned().size() == classPlans + 10) && (actual.plan(421).tasks().size() == 6) && (actual.plan(421).tasks().get(5).reward().equals(Map.of(4422, 1))) && (actual.plan(41900).tasks().size() == 7) && (actual.plan(420).tasks().size() == 11) && (actual.cost(420, 3) > 0L));
	}

	/** A bot with a Dragon Bugle rides its walks outside a fight when that is faster, and the legs are timed at the strider's speed. */
	private static void testStriderRiding() throws Exception
	{
		check("a level 55 strider ridden by a level 60 bot runs at 150, a level 80 one at 170", (BotMounts.speed(55, 60) == 150.0) && (BotMounts.speed(80, 80) == 170.0) && (BotMounts.speed(60, 60) == 152.0));
		check("a strider 10 or more levels over its rider is halved, 9 is not", (BotMounts.speed(55, 45) == 75.0) && (BotMounts.speed(55, 46) == 150.0));
		check("it rides only with a strider that beats its walking speed", BotMounts.rides(120.0, true, 55, 60) && !BotMounts.rides(120.0, false, 55, 60) && !BotMounts.rides(120.0, true, 55, 45) && !BotMounts.rides(150.0, true, 55, 60) && !BotMounts.rides(120.0, true, 0, 60));
		check("the leg speed is the strider's when riding, else the walk", (BotMounts.legSpeed(120.0, true, 55, 60) == 150.0) && (BotMounts.legSpeed(120.0, true, 55, 45) == 120.0) && (BotMounts.legSpeed(120.0, false, 55, 60) == 120.0));
		check("it buys strider food up to the stock, no more than it can pay", (BotMounts.foodToBuy(0L, 10_000L, 200L) == BotMounts.FOOD_STOCK) && (BotMounts.foodToBuy(4L, 10_000L, 200L) == BotMounts.FOOD_STOCK - 4L) && (BotMounts.foodToBuy(0L, 450L, 200L) == 2L) && (BotMounts.foodToBuy(BotMounts.FOOD_STOCK, 10_000L, 200L) == 0L) && (BotMounts.foodToBuy(0L, 10_000L, 0L) == 0L));
		check("a wyvern ride needs a castle lord at an open castle with a level 55 strider and 25 B crystals", BotMounts.canRentWyvern(true, true, true, 55, 25L) && !BotMounts.canRentWyvern(false, true, true, 55, 25L) && !BotMounts.canRentWyvern(true, false, true, 55, 25L) && !BotMounts.canRentWyvern(true, true, false, 55, 25L) && !BotMounts.canRentWyvern(true, true, true, 54, 25L) && !BotMounts.canRentWyvern(true, true, true, 55, 24L));
		check("a lord keeps the crystals of one ride, no more than it holds, and others keep none", (BotMounts.wyvernCrystalsToKeep(true, 40L) == BotMounts.WYVERN_FEE) && (BotMounts.wyvernCrystalsToKeep(true, 10L) == 10L) && (BotMounts.wyvernCrystalsToKeep(false, 40L) == 0L));

		final ColdLife.Context context = context(0);
		final ColdBot foot = bot(46, "Far Hills", 600L, 10L, 2L, 0);
		final ColdBot rider = bot(46, "Far Hills", 600L, 10L, 2L, 0);
		rider.setPet("55:1");
		rider.getItems().takeIn(4422, 1L);
		final List<DecisionLog.Event> footLog = new ArrayList<>();
		final List<DecisionLog.Event> riderLog = new ArrayList<>();
		for (ColdBot b : List.of(foot, rider))
		{
			b.setActivity(ColdLife.IN_TOWN);
			b.setTown("Alpha");
			b.setGearTier(2);
			b.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		}
		ColdLife.advance(foot, 1L, 1L, context, footLog);
		ColdLife.advance(rider, 1L, 1L, context, riderLog);
		check("both walk out to the same zone", ColdLife.TO_ZONE.equals(foot.getActivity()) && ColdLife.TO_ZONE.equals(rider.getActivity()) && foot.getLeg().to().equals(rider.getLeg().to()));
		check("the rider's walk takes two thirds of the time (150 against 100) and the log says it rides", (rider.getLeg().durationMs() < foot.getLeg().durationMs()) && (Math.abs(rider.getLeg().durationMs() - (foot.getLeg().durationMs() * 100.0 / 150.0)) < 2.0) && riderLog.stream().anyMatch(e -> e.text().contains("riding its strider")) && footLog.stream().anyMatch(e -> e.text().contains("on foot")));
		check("the bugle keeps its bag, and strider food is kept like pet food", ColdLife.bugleOf(rider) == 4422 && ColdLife.bugleOf(foot) == 0 && ColdLife.PET_FOODS.contains(BotMounts.FOOD));
		final ColdBot weak = bot(40, "Far Hills", 600L, 10L, 2L, 0);
		weak.setPet("55:1");
		weak.getItems().takeIn(4422, 1L);
		check("a strider too far over its rider is not ridden", !ColdLife.rides(weak, 100.0) && ColdLife.rides(rider, 100.0));
		try
		{
			ClanHooks.set(new ClanHooks.Hooks()
			{
				@Override
				public void clanKeeps(ColdBot b, ColdLife.Context c, Map<Integer, Long> held, Map<Integer, Long> keep)
				{
				}

				@Override
				public boolean giveOutgrown(ColdBot b, int itemId, ColdLife.Context c)
				{
					return false;
				}

				@Override
				public List<GearOrders.Order> clanmatesFirst(ColdBot crafter, List<GearOrders.Order> wishes)
				{
					return wishes;
				}

				@Override
				public String castleTown(ColdBot b)
				{
					return "Alpha";
				}

				@Override
				public boolean wyvernOpen(ColdBot b)
				{
					return b.getId() != 77L; // 77 is a castle in a siege
				}
			});
			final Random always = new Random()
			{
				@Override
				public double nextDouble()
				{
					return 0.0;
				}
			};
			final ColdBot lord = bot(46, "Far Hills", 600L, 10L, 2L, 0);
			lord.setClanId(5L);
			lord.setPet("55:1");
			lord.getItems().takeIn(4422, 1L);
			lord.getItems().takeIn(BotMounts.WYVERN_CRYSTAL, 40L);
			check("a lord with the means rents in its castle town only", ColdLife.wantsWyvern(lord, "Alpha", always, 40L) && !ColdLife.wantsWyvern(lord, "Beta", always, 40L) && !ColdLife.wantsWyvern(lord, "Alpha", new Random()
			{
				@Override
				public double nextDouble()
				{
					return 0.99;
				}
			}, 40L));
			lord.setId(77L);
			check("never in a siege, nor without a strider or the fee", !ColdLife.wantsWyvern(lord, "Alpha", always, 40L) && !ColdLife.wantsWyvern(bot(46, "Far Hills", 600L, 10L, 2L, 0), "Alpha", always, 40L));
			ColdBot flier = null;
			for (int i = 0; (i < 200) && (flier == null); i++)
			{
				final ColdBot candidate = bot(46, "Far Hills", 600L, 10L, 2L, 0);
				candidate.setClanId(5L);
				candidate.setPet("55:1");
				candidate.getItems().takeIn(4422, 1L);
				candidate.getItems().takeIn(BotMounts.WYVERN_CRYSTAL, 40L);
				candidate.setActivity(ColdLife.IN_TOWN);
				candidate.setTown("Alpha");
				candidate.setGearTier(2);
				candidate.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
				final List<DecisionLog.Event> log = new ArrayList<>();
				ColdLife.advance(candidate, 1L, 1L, context, log);
				flier = (candidate.getItems().held().getOrDefault(BotMounts.WYVERN_CRYSTAL, 0L) < 40L) ? candidate : null;
			}
			check("a lord that flies pays 25 crystals up front once and covers the leg faster than a strider", (flier != null) && (flier.getItems().held().getOrDefault(BotMounts.WYVERN_CRYSTAL, 0L) == 15L) && (flier.getLeg().durationMs() < rider.getLeg().durationMs()) && (Math.abs(flier.getLeg().durationMs() - TravelLeg.walk(flier.getLeg().from(), flier.getLeg().to(), flier.getLeg().startAt(), BotMounts.WYVERN_SPEED).durationMs()) < 2L) && (flier.getFlightEnd() == flier.getLeg().endAt()));
			check("a hot-side count of 24 live crystals does not rent though the row says 40", !ColdLife.wantsWyvern(lord, "Alpha", always, 24L));
			flier.setActivity(ColdLife.TO_ZONE);
			check("going hot mid-flight refunds the fee once", ColdLife.refundFlight(flier, flier.getLeg().startAt()) && (flier.getItems().held().getOrDefault(BotMounts.WYVERN_CRYSTAL, 0L) == 40L) && !ColdLife.refundFlight(flier, flier.getLeg().startAt()));
			check("the live count replaces the row after a hand-over, even once the castle is lost and the spare was sold", (BotMounts.wyvernCrystalsReadBack(true, true, 25L, 40L) == 25L) && (BotMounts.wyvernCrystalsReadBack(true, false, 0L, 40L) == 0L) && (BotMounts.wyvernCrystalsReadBack(false, false, 0L, 40L) == 40L) && (BotMounts.wyvernCrystalsReadBack(false, true, 0L, 40L) == 40L) && (BotMounts.wyvernCrystalsReadBack(false, true, 45L, 40L) == 45L));
			check("the hot bag review sells all but one fee for a lord, and all of it after the castle is lost", (BotMounts.wyvernCrystalsToSell(true, 40L) == 15L) && (BotMounts.wyvernCrystalsToSell(true, 10L) == 0L) && (BotMounts.wyvernCrystalsToSell(false, 40L) == 40L));
		}
		finally
		{
			ClanHooks.set(null);
		}
	}

	private static ColdBot stored0(ColdBot like)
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
	private static final Map<Integer, LivingGear.Piece> HERO_PIECES = new HashMap<>();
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

	private static void testColdHeroes()
	{
		final LivingGear.Items items = HERO_PIECES::get;
		check("a sword and shield class takes the Infinity Blade", ColdHeroes.pick(new LivingGear.Fit("HEAVY", Set.of("SWORD", "BLUNT"), false, true, 1), items) == 6611);
		check("a two-handed sword class takes the Cleaver", ColdHeroes.pick(new LivingGear.Fit("HEAVY", Set.of("SWORD"), false, false, 2), items) == 6612);
		check("a blunt one-hander takes the Axe, a mage with a rod the Rod, a mage with a staff the Scepter", (ColdHeroes.pick(new LivingGear.Fit("LIGHT", Set.of("BLUNT"), false, true, 1), items) == 6613) && (ColdHeroes.pick(new LivingGear.Fit("MAGIC", Set.of("BLUNT"), true, true, 1), items) == 6614) && (ColdHeroes.pick(new LivingGear.Fit("MAGIC", Set.of("BLUNT"), true, false, 2), items) == 6616));
		check("dagger, bow, spear, dual fists and dual swords take their own", (ColdHeroes.pick(new LivingGear.Fit("LIGHT", Set.of("DAGGER"), false, false, 1), items) == 6617) && (ColdHeroes.pick(new LivingGear.Fit("LIGHT", Set.of("BOW"), false, false, 2), items) == 6619) && (ColdHeroes.pick(new LivingGear.Fit("HEAVY", Set.of("POLE"), false, false, 2), items) == 6621) && (ColdHeroes.pick(new LivingGear.Fit("LIGHT", Set.of("DUALFIST"), false, false, 2), items) == 6618) && (ColdHeroes.pick(new LivingGear.Fit("LIGHT", Set.of("DUAL"), false, false, 2), items) == 6620));
		check("a class none of them fits takes none", ColdHeroes.pick(new LivingGear.Fit("HEAVY", Set.of("RAPIER"), false, false, 1), items) == 0);
		final LivingGear.Fit knight = new LivingGear.Fit("HEAVY", Set.of("SWORD"), false, true, 1);
		final Map<LivingGear.Slot, Integer> gear = new java.util.EnumMap<>(LivingGear.Slot.class);
		gear.put(LivingGear.Slot.WEAPON, 50);
		gear.put(LivingGear.Slot.SHIELD, 53);
		final List<Integer> removed = new ArrayList<>();
		check("a hero puts the weapon on and the old one comes off", (ColdHeroes.wear(gear, knight, items, removed) != null) && (gear.get(LivingGear.Slot.WEAPON) == 6611) && removed.equals(List.of(50)) && (gear.get(LivingGear.Slot.SHIELD) == 53));
		check("it does not take a second one", ColdHeroes.wear(gear, knight, items, new ArrayList<>()) == null);
		check("a better shop weapon does not replace it", LivingGear.target(gear, HERO_PIECES.get(52), knight, 80, items) == null);
		final Map<LivingGear.Slot, Integer> plain = new java.util.EnumMap<>(LivingGear.Slot.class);
		plain.put(LivingGear.Slot.WEAPON, 50);
		check("without it a better weapon is still taken", LivingGear.target(plain, HERO_PIECES.get(52), knight, 80, items) == LivingGear.Slot.WEAPON);
		final Map<LivingGear.Slot, Integer> great = new java.util.EnumMap<>(LivingGear.Slot.class);
		great.put(LivingGear.Slot.WEAPON, 6612);
		great.put(LivingGear.Slot.SHIELD, 53);
		check("when the period ends the weapon goes and nothing else", ColdHeroes.strip(gear) && !gear.containsKey(LivingGear.Slot.WEAPON) && (gear.get(LivingGear.Slot.SHIELD) == 53) && !ColdHeroes.strip(gear) && ColdHeroes.strip(great));
		final ColdLife.GearShop shop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return items;
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return knight;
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
		final ColdBot hero = bot(80, "Z", 0L, 0L, 0L, 0);
		hero.setGear("weapon:50,shield:53");
		check("an unclaimed hero changes nothing yet", (ColdHeroes.sync(hero, ColdHeroes.UNCLAIMED, shop) == null) && "weapon:50,shield:53".equals(hero.getGear()));
		final String took = ColdHeroes.sync(hero, ColdHeroes.HERO, shop);
		check("a claimed hero wears the weapon and keeps the old one in its bag to sell", (took != null) && took.contains("Infinity Blade") && "weapon:6611,shield:53".equals(hero.getGear()) && (hero.getItems().held().getOrDefault(50, 0L) == 1L));
		check("the weapon's grade raises its gear tier", hero.getGearTier() == LivingGear.tierFor(5, 10));
		check("no second weapon on the next pass", ColdHeroes.sync(hero, ColdHeroes.HERO, shop) == null);
		check("a bot that is no hero any more loses it", (ColdHeroes.sync(hero, ColdHeroes.NONE, shop) != null) && "shield:53".equals(hero.getGear()) && (ColdHeroes.sync(hero, ColdHeroes.NONE, shop) == null));
		final Random dice = new Random(3);
		final long due = ColdHeroes.nextShout(1000L, 120_000L, dice);
		check("the shared beat: the first call only sets it, then one speaker per beat", !ColdHeroes.shoutDue(1000L, 120_000L, new Random(5)) && !ColdHeroes.shoutDue(1500L, 120_000L, new Random(5)) && ColdHeroes.shoutDue(1000L + 200_000L, 120_000L, new Random(5)) && !ColdHeroes.shoutDue(1000L + 200_001L, 120_000L, new Random(5)));
		check("a shout comes 0.6 to 1.4 gaps on, with a line", (due >= (1000L + 72_000L)) && (due <= (1000L + 168_000L)) && !ColdHeroes.shoutLine(dice).isBlank());
	}

	private static void testHotOlympiad()
	{
		check("a sign-up takes the pick when it has the points, a class match only below 5 points, none below 3", (ColdOlympiad.matchKind(9, true) == ColdOlympiad.MatchKind.CLASSED) && (ColdOlympiad.matchKind(9, false) == ColdOlympiad.MatchKind.NON_CLASSED) && (ColdOlympiad.matchKind(4, false) == ColdOlympiad.MatchKind.CLASSED) && (ColdOlympiad.matchKind(2, true) == ColdOlympiad.MatchKind.NONE));
		check("a hot bot signs up only as a free noble hunting on its main class, alive, not already signed up", HotOlympiad.maySignUp(true, false, true, true, false, false, false, false) && !HotOlympiad.maySignUp(false, false, true, true, false, false, false, false) && !HotOlympiad.maySignUp(true, true, true, true, false, false, false, false) && !HotOlympiad.maySignUp(true, false, false, true, false, false, false, false) && !HotOlympiad.maySignUp(true, false, true, false, false, false, false, false) && !HotOlympiad.maySignUp(true, false, true, true, true, false, false, false));
		check("a hot bot in a party, on a player's autopilot, or kept cold by the model (raid, siege, clan quest) does not sign up", !HotOlympiad.maySignUp(true, false, true, true, false, true, false, false) && !HotOlympiad.maySignUp(true, false, true, true, false, false, true, false) && !HotOlympiad.maySignUp(true, false, true, true, false, false, false, true));
		check("a queued bot leaves the queue when dead, at 80% of its bag, or when its wait is over, and otherwise holds", (HotOlympiad.queueAction(true, 10, 100, 0L) == HotOlympiad.QueueAction.LEAVE) && (HotOlympiad.queueAction(false, 80, 100, 0L) == HotOlympiad.QueueAction.LEAVE) && (HotOlympiad.queueAction(false, 79, 100, 0L) == HotOlympiad.QueueAction.HOLD) && (HotOlympiad.queueAction(false, 10, 100, HotOlympiad.MAX_QUEUE_MS) == HotOlympiad.QueueAction.LEAVE) && (HotOlympiad.queueAction(false, 10, 100, 1L) == HotOlympiad.QueueAction.HOLD));
		check("a bot stays hot in a game until the cap and while queued within the wait, and not once idle", HotOlympiad.holdsHot(HotOlympiad.Stage.IN_GAME, 0L, HotOlympiad.MAX_GAME_MS - 1L) && !HotOlympiad.holdsHot(HotOlympiad.Stage.IN_GAME, 0L, HotOlympiad.MAX_GAME_MS) && HotOlympiad.holdsHot(HotOlympiad.Stage.QUEUED, 1L, 0L) && !HotOlympiad.holdsHot(HotOlympiad.Stage.QUEUED, HotOlympiad.MAX_QUEUE_MS, 0L) && !HotOlympiad.holdsHot(HotOlympiad.Stage.IDLE, 0L, 0L));
		check("cooling is refused in a game until the cap, takes a queued bot off the queue first, and goes on otherwise", (HotOlympiad.coolAction(HotOlympiad.Stage.IN_GAME, 0L) == HotOlympiad.CoolAction.REFUSE) && (HotOlympiad.coolAction(HotOlympiad.Stage.IN_GAME, HotOlympiad.MAX_GAME_MS) == HotOlympiad.CoolAction.COOL) && (HotOlympiad.coolAction(HotOlympiad.Stage.QUEUED, 0L) == HotOlympiad.CoolAction.UNREGISTER_FIRST) && (HotOlympiad.coolAction(HotOlympiad.Stage.IDLE, 0L) == HotOlympiad.CoolAction.COOL));
		check("a character out of the world is in the game's teleport for 2 minutes, then gone", HotOlympiad.teleportGrace(119_999L) && !HotOlympiad.teleportGrace(HotOlympiad.TELEPORT_GRACE_MS));
		final ColdBot winner = bot(80, "zone", 1000L, 0L, 0L, 0);
		final long took = HotOlympiad.takeTokens(winner, 13722, 3L) + HotOlympiad.takeTokens(winner, 13722, 0L);
		final ColdBot staged = bot(80, "zone", 1000L, 0L, 0L, 100);
		staged.setY(200);
		staged.setZ(-300);
		staged.setSimHp(55.0);
		staged.setSimMp(66.0);
		final HotOlympiad.Place place = HotOlympiad.Place.of(staged);
		staged.setLevel(81);
		staged.setAdena(5000L);
		staged.setX(-114000);
		staged.setSimHp(-1.0);
		staged.setSimMp(1.0);
		place.restore(staged);
		check("after a shutdown capture in a game the row keeps its place and last known health, and the level and adena captured stay", (staged.getX() == 100) && (staged.getY() == 200) && (staged.getZ() == -300) && (staged.getSimHp() == 55.0) && (staged.getSimMp() == 66.0) && (staged.getLevel() == 81) && (staged.getAdena() == 5000L));
		check("the winner's tokens the live character holds go into the row's bag, none when it holds none", (took == 3L) && (winner.getItems().carried().getOrDefault(13722, 0L) == 3L));
	}

	private static void testColdOlympiad()
	{
		check("a match moves the smaller points over 3 (class) or 5, capped", (ColdOlympiad.pointDiff(18, 30, true, 10) == 6) && (ColdOlympiad.pointDiff(18, 30, false, 10) == 3) && (ColdOlympiad.pointDiff(90, 60, true, 10) == 10) && (ColdOlympiad.pointDiff(2, 50, false, 10) == 0));
		final ColdOlympiad.Duelist strong = new ColdOlympiad.Duelist(200.0, 4000.0, 0.0);
		final ColdOlympiad.Duelist weak = new ColdOlympiad.Duelist(100.0, 4000.0, 0.0);
		check("twice as fast a killer wins four times in five", Math.abs(ColdOlympiad.winChance(strong, weak) - 0.8) < 1e-9);
		check("equal duelists are even", Math.abs(ColdOlympiad.winChance(weak, weak) - 0.5) < 1e-9);
		// The 4.0 duel: both bots' measured numbers on a reference boss, fought both ways as a siege clash.
		{
			final RaidPlanner.Params d = RaidPlanner.Params.defaults();
			final RaidPlanner.Params duel = new RaidPlanner.Params(1, 1, d.minWinChance(), d.hitScale(), d.burst(), d.buffCap(), d.healSeconds(), 360.0, d.skillSeconds(), d.clanWeight());
			final RaidPlanner.Member hard = new RaidPlanner.Member(1, RaidPlanner.Seat.DAMAGE, 3000.0, 1500.0, 800.0, 0.0, 1.0);
			final RaidPlanner.Member soft = new RaidPlanner.Member(2, RaidPlanner.Seat.DAMAGE, 1200.0, 1500.0, 800.0, 0.0, 1.0);
			int hardWins = 0;
			int evenWins = 0;
			final Random dice = new Random(5);
			for (int i = 0; i < 400; i++)
			{
				hardWins += (ColdOlympiad.duel(hard, soft, 800.0, 600.0, duel, dice) > 0) ? 1 : 0;
				evenWins += (ColdOlympiad.duel(hard, new RaidPlanner.Member(3, RaidPlanner.Seat.DAMAGE, 3000.0, 1500.0, 800.0, 0.0, 1.0), 800.0, 600.0, duel, dice) > 0) ? 1 : 0;
			}
			check("on 4.0 the harder hitter wins most duels (" + hardWins + "/400)", hardWins > 320);
			check("on 4.0 equal duelists are about even (" + evenWins + "/400)", (evenWins > 150) && (evenWins < 250));
			final RaidPlanner.Member healer = new RaidPlanner.Member(6, RaidPlanner.Seat.HEALER, 3000.0, 1500.0, 800.0, 200.0, 1.0);
			int healerWins = 0;
			for (int i = 0; i < 400; i++)
			{
				healerWins += (ColdOlympiad.duel(healer, hard, 800.0, 600.0, duel, dice) > 0) ? 1 : 0;
			}
			check("its own heal keeps a duelist up: a healer that hits as hard wins most (" + healerWins + "/400)", healerWins > 220);
			final RaidPlanner.Member idle = new RaidPlanner.Member(4, RaidPlanner.Seat.DAMAGE, 0.0, 4000.0, 800.0, 0.0, 1.0);
			check("two duelists that cannot kill each other in the time draw", ColdOlympiad.duel(idle, new RaidPlanner.Member(5, RaidPlanner.Seat.DAMAGE, 0.0, 4000.0, 800.0, 0.0, 1.0), 800.0, 600.0, duel, dice) == 0);
		}
		final ColdOlympiad.Duelist healer = new ColdOlympiad.Duelist(20.0, 4000.0, 150.0);
		check("one that outheals the other's damage never loses to it", ColdOlympiad.winChance(healer, weak) == 1.0);
		check("neither killing the other in the time: equal damage is a draw, more damage wins", (ColdOlympiad.outcome(new ColdOlympiad.Duelist(5.0, 4000.0, 0.0), new ColdOlympiad.Duelist(5.0, 4000.0, 0.0), 360.0, new java.util.Random(1)) == 0) && (ColdOlympiad.outcome(new ColdOlympiad.Duelist(8.0, 4000.0, 0.0), new ColdOlympiad.Duelist(5.0, 4000.0, 0.0), 360.0, new java.util.Random(1)) == 1));
		check("two healers who outheal each other: the one dealing more damage wins", ColdOlympiad.outcome(new ColdOlympiad.Duelist(30.0, 4000.0, 50.0), new ColdOlympiad.Duelist(20.0, 4000.0, 40.0), 360.0, new java.util.Random(1)) == 1);
		check("only one able to kill in the time wins", ColdOlympiad.outcome(new ColdOlympiad.Duelist(5.0, 4000.0, 0.0), new ColdOlympiad.Duelist(100.0, 4000.0, 0.0), 360.0, new java.util.Random(1)) == -1);
		check("a draw costs each its own points over 5, capped", (ColdOlympiad.drawLoss(18, 10) == 3) && (ColdOlympiad.drawLoss(80, 10) == 10) && (ColdOlympiad.drawLoss(4, 10) == 0));
		boolean interestInRange = true;
		for (long id = 1L; id <= 500L; id++)
		{
			final double i = ColdOlympiad.interest(id);
			interestInRange &= (i >= 0.1) && (i <= 0.4) && (i == ColdOlympiad.interest(id));
		}
		check("a bot's sign-up chance is stable, 0.1 to 0.4", interestInRange);
		final List<ColdOlympiad.Entrant> entrants = new ArrayList<>();
		for (long id = 1L; id <= 40L; id++)
		{
			entrants.add(new ColdOlympiad.Entrant(id, (int) (88 + (id % 4)), (id == 1L) ? 2 : (id == 2L) ? 4 : 18));
		}
		final List<ColdOlympiad.Pairing> pairs = ColdOlympiad.pair(entrants, new java.util.Random(7));
		final Set<Long> seen = new HashSet<>();
		boolean rules = !pairs.isEmpty();
		for (ColdOlympiad.Pairing pair : pairs)
		{
			rules &= seen.add(pair.a().botId()) && seen.add(pair.b().botId());
			rules &= !pair.classed() || (pair.a().classId() == pair.b().classId());
			rules &= pair.classed() ? ((pair.a().points() >= 3) && (pair.b().points() >= 3)) : ((pair.a().points() >= 5) && (pair.b().points() >= 5));
		}
		check("pairs: each bot once, class matches within a class, the stock minimum points", rules && !seen.contains(1L) && (seen.size() >= 32));
	}

	private static void testNoblessePath() throws Exception
	{
		final Set<Integer> gladiator = Subclasses.allowed(2, "Human");
		check("a Gladiator may take a Warcryer or a Prophet, never its own class, an Overlord or a Warsmith", gladiator.contains(52) && gladiator.contains(17) && !gladiator.contains(2) && !gladiator.contains(51) && !gladiator.contains(57));
		final Set<Integer> templeKnight = Subclasses.allowed(99, "Elf");
		check("an Eva's Templar takes no dark elf class and no other knight", !templeKnight.contains(20) && !templeKnight.contains(5) && !templeKnight.contains(34) && !templeKnight.contains(43) && templeKnight.contains(52) && templeKnight.contains(30));
		int warcryers = 0;
		for (long id = 1L; id <= 1000L; id++)
		{
			final int pick = Subclasses.pick(88, "Human", false, false, id);
			check("a pick is allowed and the same every time", gladiator.contains(pick) && (pick == Subclasses.pick(88, "Human", false, false, id)));
			warcryers += (pick == 52) ? 1 : 0;
		}
		check("about half the fighters take a Warcryer (" + warcryers + " of 1000)", (warcryers > 430) && (warcryers < 570));

		final ColdBot bot = bot(76, "Near Woods", 50_000_000L, 10L, 2L, 5000);
		bot.setClassId(88);
		bot.setGear("weapon:13,chest:24");
		bot.setSkills("1:1,2:2");
		bot.setGearTier(5);
		bot.setShotItem(1467);
		bot.setSoulshots(4000L);
		bot.setArrows(1345, 900L);
		check("a subclass starts at 40 with nothing learned and no gear, the main class put aside", bot.addSubClass(52) && bot.isOnSub() && (bot.getClassId() == 52) && (bot.getLevel() == 40) && "".equals(bot.getGear()) && "".equals(bot.getSkills()) && (bot.getMainLevel() == 76) && !bot.addSubClass(17));
		bot.setLevel(55);
		final ColdBot reloaded = bot(1, "Near Woods", 0L, 0L, 0L, 5000);
		reloaded.setStatsJson(bot.getStatsJson());
		check("the subclass and the class put aside survive a restart", (reloaded.getSubClass() == 52) && reloaded.isOnSub() && (reloaded.getMainLevel() == 76));
		check("switching back restores the main class as it was", bot.switchClass() && !bot.isOnSub() && (bot.getClassId() == 88) && (bot.getLevel() == 76) && "weapon:13,chest:24".equals(bot.getGear()) && "1:1,2:2".equals(bot.getSkills()) && (bot.getSubLevel() == 55));
		check("each class keeps its own shots and arrows", (bot.getShotItem() == 1467) && (bot.getSoulshots() == 4000L) && (bot.getArrows() == 900L) && bot.switchClass() && (bot.getSoulshots() == 0L) && (bot.getArrowItem() == 0) && bot.switchClass() && (bot.getSoulshots() == 4000L) && (bot.getArrowItem() == 1345));
		final ColdBot.ClassRecord older = ColdBot.ClassRecord.decode("88/76/0/0/-/weapon:13");
		check("a class record saved before (6 fields) still reads, with no tier, shots or arrows", (older != null) && (older.level() == 76) && (older.gearTier() == 0) && (older.shots() == 0L) && (ColdBot.ClassRecord.decode(older.encode()) != null));
		check("each class keeps its own gear tier", (bot.getGearTier() == 5) && bot.switchClass() && (bot.getGearTier() == 0) && bot.switchClass() && (bot.getGearTier() == 5));
		final ColdBot dyed = bot(76, "Near Woods", 50_000_000L, 10L, 2L, 5000);
		dyed.setClassId(88);
		dyed.setGear("weapon:13,chest:24");
		dyed.setAugment(13, 777);
		dyed.setHennas("1,2");
		check("a new subclass starts with no augmentation and no hennas", dyed.addSubClass(52) && (dyed.getAugWeapon() == 0) && (dyed.getAugId() == 0) && "".equals(dyed.getHennas()));
		dyed.setHennas("5");
		final ColdBot dyedReloaded = bot(1, "Near Woods", 0L, 0L, 0L, 5000);
		dyedReloaded.setStatsJson(dyed.getStatsJson());
		dyedReloaded.setHennas("5");
		check("the main class's augmentation and hennas survive a restart while on the subclass", dyedReloaded.switchClass() && (dyedReloaded.getAugWeapon() == 13) && (dyedReloaded.getAugId() == 777) && "1,2".equals(dyedReloaded.getHennas()));
		check("switching back gives each class its own augmentation and hennas", dyed.switchClass() && (dyed.getAugWeapon() == 13) && (dyed.getAugId() == 777) && "1,2".equals(dyed.getHennas()) && dyed.switchClass() && (dyed.getAugWeapon() == 0) && "5".equals(dyed.getHennas()));

		// The path on the real quest data.
		final ColdQuest.Data data = ColdQuest.load(java.nio.file.Path.of("tools/combat_sim"), null);
		ColdQuest.loadPlans(data, java.nio.file.Path.of("dist/game/modules/living-population/data/fight/side_quests.tsv"), null);
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		final ColdLife.Context context = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 100_000L, new long[] {600_000L, 1_200_000L, 1_800_000L}, null, null, null, null, null, data, 80);
		final ColdBot path = bot(76, "Near Woods", 50_000_000L, 10L, 2L, 5000);
		path.setClassId(88);
		path.setRace("Human");
		path.addQuestDone(ColdLife.Q_FATE);
		final List<DecisionLog.Event> log = new ArrayList<>();
		final long at = 10_000_000L;
		check("after Fate's Whisper it goes to Q373's urn for Pure Silver", ColdLife.noblessePath(path, at, context, log) && path.getSideRun().startsWith(ColdLife.Q_PURE_SILVER + ""));
		path.setSideRun(null);
		path.getItems().takeIn(6320, 1L);
		check("with the Pure Silver it takes Mimir's Elixir", ColdLife.noblessePath(path, at, context, log) && path.getSideRun().startsWith(ColdLife.Q_MIMIR + ""));
		path.setSideRun(null);
		path.addQuestDone(ColdLife.Q_MIMIR);
		check("then Q373's Lunargent and Hellfire Oil, on its main class", ColdLife.noblessePath(path, at, context, log) && path.getSideRun().startsWith(ColdLife.Q_REAGENTS + "") && !path.isOnSub());
		path.setSideRun(null);
		path.getItems().takeIn(6029, 5L);
		path.getItems().takeIn(6033, 1L);
		check("then a subclass", ColdLife.noblessePath(path, at, context, log) && path.isOnSub() && (path.getLevel() == 40) && log.stream().anyMatch(e -> e.text().startsWith("Takes the subclass ")));
		check("it levels the subclass to 50 before Q241", !ColdLife.noblessePath(path, at, context, log) && (path.getSideRun() == null));
		path.setLevel(50);
		check("at 50 it takes Possessor of a Precious Soul 1", ColdLife.noblessePath(path, at, context, log) && path.getSideRun().startsWith("241"));
		check("a subclass takes no class change", !ColdLife.classChangePending(path, context));
		path.setSideRun(null);
		path.setNoble(true);
		check("a noble goes back to its main class", ColdLife.noblessePath(path, at, context, log) && !path.isOnSub() && (path.getLevel() == 76) && (path.getClassId() == 88));
		check("a bot on its subclass stays cold", path.switchClass() && ColdLife.staysCold(path, context) && path.switchClass() && !path.isOnSub());
		final ColdBot early = bot(74, "Near Woods", 50_000_000L, 10L, 2L, 5000);
		early.setClassId(88);
		check("below 75 the path waits", !ColdLife.noblessePath(early, at, context, log) && (early.getSideRun() == null));
		ColdLife.setNoblessePath(true, true);
		final ColdBot quick = bot(76, "Near Woods", 50_000_000L, 10L, 2L, 5000);
		quick.setClassId(88);
		quick.getItems().takeIn(6029, 5L);
		quick.getItems().takeIn(6033, 1L);
		check("with AltSubClassWithoutQuests the subclass needs no Q234 or Q235", ColdLife.noblessePath(quick, at, context, log) && quick.isOnSub());
		ColdLife.setNoblessePath(true, false);

		// Its class changes only in town, and it never stays on its subclass with the way closed.
		check("out of town it does not switch class", quick.switchClass() && !ColdLife.noblessePath(quick, at, context, log, false) && !quick.isOnSub());
		check("on its main class with nothing else to do it goes back to levelling its subclass at once", ColdLife.noblessePath(quick, at + 1L, context, log, true) && quick.isOnSub() && (quick.getClassSince() == (at + 1L)) && log.stream().anyMatch(e -> e.text().contains("nothing needs its main class now")));
		check("on its subclass it stays there", !ColdLife.noblessePath(quick, at + (100 * 3_600_000L), context, log, true) && quick.isOnSub());
		final ColdBot shared = bot(1, "Near Woods", 0L, 0L, 0L, 5000);
		shared.setStatsJson(quick.getStatsJson());
		check("the time it switched survives a restart", shared.getClassSince() == (at + 1L));
		quick.setClanId(7);
		ColdLife.setSiegeSoon(clan -> clan == 7);
		check("away from town its clan's siege does not switch it", !ColdLife.noblessePath(quick, at + 2L, context, log, false) && quick.isOnSub());
		check("in town its clan's siege takes it to its main class", ColdLife.noblessePath(quick, at + 2L, context, log, true) && !quick.isOnSub() && log.stream().anyMatch(e -> e.text().contains("for its clan's siege")));
		check("it stays on its main class while the siege is on", !ColdLife.noblessePath(quick, at + 3L, context, log, true) && !quick.isOnSub());
		ColdLife.setSiegeSoon(null);
		check("and goes back to its subclass after", ColdLife.noblessePath(quick, at + 4L, context, log, true) && quick.isOnSub());
		quick.setClanId(0);
		check("with no siege a bot on its subclass may still be taken to a raid on its main class", ColdLife.mayRaidOnMain(quick, context) && !ColdLife.mayRaidOnMain(early, context));
		ColdLife.setNoblessePath(false, false);
		check("with the path switched off a bot on its subclass goes back to its main class", ColdLife.noblessePath(quick, at, context, log, true) && !quick.isOnSub() && log.stream().anyMatch(e -> e.text().contains("the way to noblesse on its subclass is closed")));
		check("and does not go back to the subclass", !ColdLife.noblessePath(quick, at, context, log, true) && !quick.isOnSub());
		ColdLife.setNoblessePath(true, false);
		// It takes its subclass only when it can buy the subclass's gear: never levels it weaponless.
		final ColdLife.Context geared = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 100_000L, new long[] {600_000L, 1_200_000L, 1_800_000L}, null, gearContext().gear(), null, null, null, data, 80);
		ColdLife.setNoblessePath(true, true);
		final ColdBot poor = bot(76, "Near Woods", 1000L, 10L, 2L, 5000);
		poor.setClassId(88);
		poor.setTown("Alpha");
		poor.setGear("weapon:13,chest:22,legs:23");
		poor.getItems().takeIn(6029, 5L);
		poor.getItems().takeIn(6033, 1L);
		check("too poor for its subclass's gear it stays on its main class", !ColdLife.noblessePath(poor, at, geared, log, true) && (poor.getSubClass() == 0));
		poor.setAdena(50_000_000L);
		check("once it can buy it, it takes the subclass", ColdLife.noblessePath(poor, at, geared, log, true) && poor.isOnSub());
		ColdLife.setNoblessePath(true, false);
		final ColdQuest.Data trimmed = ColdQuest.load(java.nio.file.Path.of("tools/combat_sim"), null);
		ColdQuest.loadPlans(trimmed, java.nio.file.Path.of("dist/game/modules/living-population/data/fight/side_quests.tsv"), null);
		trimmed.disable(Set.of(241, 373));
		check("Q373 off in quests.ini takes the path's Q373 parts out too", (trimmed.plan(ColdLife.Q_PURE_SILVER) == null) && (trimmed.plan(ColdLife.Q_REAGENTS) == null) && (data.plan(ColdLife.Q_PURE_SILVER) != null));
		final ColdLife.Context trimmedContext = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 100_000L, new long[] {600_000L, 1_200_000L, 1_800_000L}, null, null, null, null, null, trimmed, 80);
		check("with a Possessor quest off a bot on its subclass goes back to its main class", quick.switchClass() && quick.isOnSub() && ColdLife.noblessePath(quick, at, trimmedContext, log, true) && !quick.isOnSub());
		quick.switchClass();
		quick.setSideRun(new ColdQuest.State(List.of(241), 0, new HashMap<>()).encode());
		ColdLife.progressSideQuest(quick, 0L, trimmedContext, log, true);
		check("a side quest under way on the subclass does not hold it there once the way is closed", !quick.isOnSub() && (quick.getSideRun() == null));
		Subclasses.setStartLevel(45);
		final ColdBot later = bot(76, "Near Woods", 0L, 10L, 2L, 5000);
		later.setClassId(88);
		check("a subclass starts at the server's BaseSubclassLevel", later.addSubClass(52) && (later.getLevel() == 45));
		Subclasses.setStartLevel(Subclasses.START_LEVEL);
		final ColdBot crafter = bot(76, "Near Woods", 50_000_000L, 10L, 2L, 5000);
		crafter.setClassId(118);
		crafter.getItems().takeIn(6029, 5L);
		crafter.getItems().takeIn(6033, 1L);
		ColdLife.setNoblessePath(true, true);
		check("a crafter never takes a subclass", !ColdLife.noblessePath(crafter, at, context, log, true) && (crafter.getSubClass() == 0));
		ColdLife.setNoblessePath(true, false);
		final ColdQuest.Data noBarakiel = ColdQuest.load(java.nio.file.Path.of("tools/combat_sim"), null);
		ColdQuest.loadPlans(noBarakiel, java.nio.file.Path.of("dist/game/modules/living-population/data/fight/side_quests.tsv"), null);
		noBarakiel.disable(Set.of(246));
		final ColdLife.Context noBarakielContext = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 100_000L, new long[] {600_000L, 1_200_000L, 1_800_000L}, null, null, null, null, null, noBarakiel, 80);
		final ColdBot unspent = bot(76, "Near Woods", 50_000_000L, 10L, 2L, 5000);
		unspent.setClassId(88);
		unspent.setRace("Human");
		check("with a later Possessor quest closed it does not start Fate's Whisper", !ColdLife.noblessePath(unspent, at, noBarakielContext, log, true) && (unspent.getSideRun() == null));
		final ColdBot homeward = bot(76, "Near Woods", 50_000_000L, 10L, 2L, 5000);
		homeward.setClassId(88);
		homeward.addSubClass(52);
		homeward.setNoble(true);
		ColdLife.setNoblessePath(false, false);
		check("a noble on its subclass goes back to its main class with the path switched off", ColdLife.noblessePath(homeward, at, context, log, true) && !homeward.isOnSub());
		ColdLife.setNoblessePath(true, false, false);
		final ColdBot none = bot(76, "Near Woods", 50_000_000L, 10L, 2L, 5000);
		none.setClassId(88);
		none.getItems().takeIn(6029, 5L);
		none.getItems().takeIn(6033, 1L);
		check("with MaxSubclass 0 no bot takes a subclass or its quests", !ColdLife.noblessePath(none, at, context, log) && (none.getSubClass() == 0) && (none.getSideRun() == null));
		ColdLife.setNoblessePath(true, false, true);
	}

	private static void testColdQuestShortcuts() throws Exception
	{
		final int target = ClassPath.next(18, 1);
		final String header = String.join("\t", "quest_id", "quest_name", "quest_run", "quest_timer_reason", "task", "kind", "npc_id", "npc_name", "npc_spawns", "spawn_at", "monster_ids", "item_id", "need_count", "chance", "count_rule", "gives", "takes", "next_step", "reward_items", "reward_exp", "reward_sp", "equip_item", "requires", "ground", "sp_per_item");
		final String woods = "T:5000,0,0:1000000:20120=3";
		final java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("coldquest2");
		java.nio.file.Files.write(dir.resolve("quest_steps.tsv"), List.of(header,
			// 9201: one sure kill, then 250,000 experience (two levels and a half at 100,000 a level)
			questRow("quest_id", "9201", "quest_name", "Big Quest", "quest_run", "yes", "task", "1", "kind", "hunt", "monster_ids", "20120", "item_id", "5100", "need_count", "1", "chance", "1.0", "count_rule", "1", "next_step", "done", "reward_items", "5300:1", "reward_exp", "250000", "ground", woods),
			// 9202: the far seer stands 30,000 units past Beta (no grocer there), the near seer in Alpha
			questRow("quest_id", "9202", "quest_name", "Far Quest", "quest_run", "yes", "task", "1", "kind", "talk", "npc_id", "7101", "npc_name", "Far Seer", "npc_spawns", "7101@130000,0,0", "gives", "5001:1"),
			questRow("quest_id", "9202", "quest_name", "Far Quest", "quest_run", "yes", "task", "2", "kind", "deliver", "npc_id", "7102", "npc_name", "Near Seer", "npc_spawns", "7102@0,500,0", "takes", "5001:-1", "next_step", "done", "reward_items", "5003:1", "reward_exp", "10"),
			// 9203: Q402's hand-in, 1500 + 1920 x (coins - 3), the coins 1162-1167
			questRow("quest_id", "9203", "quest_name", "Coin Quest", "quest_run", "yes", "task", "1", "kind", "deliver", "npc_id", "7103", "npc_name", "Coin Lord", "npc_spawns", "7103@0,500,0", "next_step", "done", "reward_items", "5003:1", "reward_exp", "3200", "sp_per_item", "1500:1920:3:1162;1163;1164;1165;1166;1167"),
			// 9204: a sure kill whose reward has adena (as the Sagas' 5,000,000)
			questRow("quest_id", "9204", "quest_name", "Paid Quest", "quest_run", "yes", "task", "1", "kind", "hunt", "monster_ids", "20120", "item_id", "5100", "need_count", "1", "chance", "1.0", "count_rule", "1", "next_step", "done", "reward_items", "57:5000;5300:1", "reward_exp", "10", "ground", woods),
			// 9205: a fishing stop by Alpha, then the hand-in of the fish
			questRow("quest_id", "9205", "quest_name", "Fish Quest", "quest_run", "yes", "task", "1", "kind", "fish", "npc_id", "0", "npc_name", "the fishing spot", "spawn_at", "0@0,700,0", "item_id", "6482", "need_count", "1", "gives", "6482:1"),
			questRow("quest_id", "9205", "quest_name", "Fish Quest", "quest_run", "yes", "task", "2", "kind", "deliver", "npc_id", "7102", "npc_name", "Near Seer", "npc_spawns", "7102@0,500,0", "takes", "6482:1", "next_step", "done", "reward_items", "5003:1", "reward_exp", "10")));
		java.nio.file.Files.write(dir.resolve("quest_classes.tsv"), List.of("tier\tclass_id\tclass\tfrom_class_id\tfrom_class\tmark_items\tmaster_script\tquests",
			"1\t" + target + "\tX\t18\tY\t1\tElfHumanFighterChange1\tQ09202"));
		final ColdQuest.Data data = ColdQuest.load(dir, id -> id == 20120);
		// 9301 (side_quests.tsv): Alpha's quest giver, a sure kill, back for 300 adena, 5 x 1060 and 100 exp; level 18-28, Humans and Elves, fighters, one-time
		final String sideHeader = header + "\tadena\tside_min\tside_max\tside_races\tside_mage\tside_repeat\tside_after";
		final String sideCells = "\t18\t28\tHuman;Elf\t0\tno\t"; // after questRow's last cell (adena)
		java.nio.file.Files.write(dir.resolve("side_quests.tsv"), List.of(sideHeader,
			questRow("quest_id", "9301", "quest_name", "Side Quest", "quest_run", "yes", "task", "1", "kind", "talk", "npc_id", "7102", "npc_name", "Near Seer", "npc_spawns", "7102@0,500,0") + sideCells,
			questRow("quest_id", "9301", "quest_name", "Side Quest", "quest_run", "yes", "task", "2", "kind", "hunt", "monster_ids", "20120", "item_id", "5100", "need_count", "1", "chance", "1.0", "count_rule", "1", "ground", woods) + sideCells,
			questRow("quest_id", "9301", "quest_name", "Side Quest", "quest_run", "yes", "task", "3", "kind", "deliver", "npc_id", "7102", "npc_name", "Near Seer", "npc_spawns", "7102@0,500,0", "takes", "5100:-1", "next_step", "done", "reward_items", "57:300;1060:5", "reward_exp", "100") + sideCells));
		ColdQuest.loadPlans(data, dir.resolve("side_quests.tsv"), id -> id == 20120);
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		final long[] timers = {600_000L, 1_200_000L, 1_800_000L};
		final ColdLife.Context context = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 100_000L, timers, null, null, null, null, null, data, 80);

		// 1. The quest's experience carries levels, as hunting experience does, and stops at the cap.
		final ColdBot big = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		big.setClassId(200);
		big.setExpIntoLevel(30_000L);
		big.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, 201, 0L));
		big.setQuestRun(new ColdQuest.State(List.of(9201), 0, new HashMap<>()).encode());
		final List<DecisionLog.Event> bigLog = new ArrayList<>();
		ColdLife.questKills(big, List.of(20120), context, bigLog);
		check("quest experience that crosses levels levels the bot (30,000 + 250,000 = 2 levels and 80,000)", (big.getLevel() == 22) && (big.getExpIntoLevel() == 80_000L));
		check("quest experience says so in the log", bigLog.stream().anyMatch(e -> e.text().equals("Reached level 22 (up 2 levels) from the quest")));
		final ColdLife.Context capped = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 100_000L, timers, null, null, null, null, null, data, 21);
		final ColdBot stop = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		stop.setClassId(200);
		stop.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, 201, 0L));
		stop.setQuestRun(new ColdQuest.State(List.of(9201), 0, new HashMap<>()).encode());
		ColdLife.questKills(stop, List.of(20120), capped, new ArrayList<>());
		check("and stops at the level cap", (stop.getLevel() == 21) && (stop.getExpIntoLevel() == 0L));

		// FPC-434: a walked hunt step that does not move for QuestStallMinutes of hunting stops being walked, then finishes on the timer with its reward.
		ColdLife.setQuestStallMinutes(180L);
		final ColdBot stalled = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		stalled.setClassId(200);
		stalled.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, 201, 0L));
		stalled.setQuestRun(new ColdQuest.State(List.of(9201), 0, new HashMap<>()).encode());
		final List<DecisionLog.Event> stallLog = new ArrayList<>();
		ColdLife.questHunted(stalled, 3_600_000L, 0L, context, stallLog); // the first span on the step starts the timing
		ColdLife.questHunted(stalled, 7_200_000L, 0L, context, stallLog);
		check("two hours of hunting on a step that does not move is not yet a stall", (stalled.getQuestSkipAt() == 0L) && (stalled.getQuestStallMs() == 7_200_000L) && (ColdLife.questHunt(stalled, context) != null));
		ColdLife.questHunted(stalled, 3_600_000L, 1_000L, context, stallLog);
		check("three hours is: it stops walking the quest, which finishes on the timer, and says so", (stalled.getQuestSkipAt() > 1_000L) && (ColdLife.questHunt(stalled, context) == null) && stallLog.stream().anyMatch(e -> e.text().startsWith("Gave up walking the class change quest Big Quest at step 1")));
		ColdLife.questHunted(stalled, 600_000L, stalled.getQuestSkipAt(), context, stallLog);
		check("when the timer ends the quest pays its reward as if walked and the class master is next", (stalled.getQuestSkipAt() == 0L) && (stalled.getQuest().stage() == ClassPath.Stage.RETURN) && (stalled.getLevel() == 22) && stallLog.stream().anyMatch(e -> e.text().equals("Finished the class change quest Big Quest on the timer")));
		final ColdBot moving = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		moving.setClassId(200);
		moving.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, 201, 0L));
		moving.setQuestRun(new ColdQuest.State(List.of(9201), 0, new HashMap<>()).encode());
		ColdLife.questHunted(moving, 3_600_000L, 0L, context, new ArrayList<>());
		ColdLife.questHunted(moving, 7_200_000L, 0L, context, new ArrayList<>());
		moving.setQuestRun(new ColdQuest.State(List.of(9201), 0, new HashMap<>(Map.of(5100, 0))).encode()); // its bag moved
		ColdLife.questHunted(moving, 1_800_000L, 0L, context, new ArrayList<>());
		check("FPC-442: a bag that moves keeps the step's timing (a rare drop trickling in is not a reason to sit on for ever)", (moving.getQuestSkipAt() == 0L) && (moving.getQuestStallMs() == 9_000_000L));
		ColdLife.questHunted(moving, 1_800_000L, 1_000L, context, new ArrayList<>());
		check("and three hours on the step is the limit as before", moving.getQuestSkipAt() > 1_000L);
		final ColdBot stepping = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		stepping.setClassId(200);
		stepping.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, 201, 0L));
		stepping.setQuestRun(new ColdQuest.State(List.of(9201, 9204), 0, new HashMap<>()).encode());
		ColdLife.questHunted(stepping, 3_600_000L, 0L, context, new ArrayList<>());
		ColdLife.questHunted(stepping, 7_200_000L, 0L, context, new ArrayList<>());
		stepping.setQuestRun(new ColdQuest.State(List.of(9204), 0, new HashMap<>()).encode()); // the next hunt step, of the run's next quest
		ColdLife.questHunted(stepping, 3_600_000L, 0L, context, new ArrayList<>());
		check("a new step starts its timing again", (stepping.getQuestSkipAt() == 0L) && (stepping.getQuestStallMs() == 0L) && (stepping.getQuestStall() != null));
		final ColdQuest.Advance skipped = ColdQuest.skip(data, new ColdQuest.State(List.of(9201, 9204), 0, new HashMap<>()), null);
		check("skipping a quest gives its last task's reward and moves to the next quest of the run", (skipped.done() == 9201) && (skipped.exp() == 250_000L) && skipped.state().quests().equals(List.of(9204)) && (skipped.state().bag().getOrDefault(5300, 0) == 1));
		ColdLife.setQuestStallMinutes(0L);
		final ColdBot off = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		off.setClassId(200);
		off.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, 201, 0L));
		off.setQuestRun(new ColdQuest.State(List.of(9201), 0, new HashMap<>()).encode());
		for (int i = 0; i < 6; i++)
		{
			ColdLife.questHunted(off, 3_600_000L, 0L, context, new ArrayList<>());
		}
		check("QuestStallMinutes 0 turns the check off", off.getQuestSkipAt() == 0L);
		ColdLife.setQuestStallMinutes(180L);

		// 2. A far NPC: the nearest town to it is Beta (no grocer), so the bot takes the gatekeeper there and walks the rest.
		final ColdBot walker = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		walker.setClassId(18);
		walker.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, target, 0L));
		final List<DecisionLog.Event> log = new ArrayList<>();
		long now = runUntil(walker, 0L, context, log, b -> ColdLife.CLASS_MASTER.equals(b.getActivity()) && (b.getQuest().stage() == ClassPath.Stage.RUN) && (b.getLeg() != null) && "Beta".equals(b.getTown()));
		final TravelLeg out = walker.getLeg();
		final List<String> texts = log.stream().map(DecisionLog.Event::text).toList();
		check("it goes through the gatekeeper to Beta, the town nearest the far NPC, not to the grocer town", "Beta".equals(walker.getTown()) && texts.stream().anyMatch(t -> t.contains("gatekeeper") && t.contains("to go to the quest NPC in Beta")));
		check("and the walk from Beta's gatekeeper (100100,0) to the NPC (130000,0) costs 29,900 units at 100 a second plus the stop", ((out.endAt() - out.startAt()) == (299_000L + 10_000L)) && (out.to().x() == 130_000));
		now = runUntil(walker, now, context, log, b -> log.stream().anyMatch(e -> e.text().startsWith("Walks back to Beta")));
		check("having seen the far NPC it walks back to the town before its next stop (the gatekeeper hop), the time of the walk to Beta's gatekeeper", log.stream().anyMatch(e -> e.text().startsWith("Saw Far Seer")) && log.stream().anyMatch(e -> e.text().equals("Walks back to Beta (about 5 min)")));
		now = runUntil(walker, now, context, log, b -> b.getClassId() != 18);
		final List<String> all = log.stream().map(DecisionLog.Event::text).toList();
		final int back = all.indexOf("Walks back to Beta (about 5 min)");
		final int hop = all.indexOf(all.stream().filter(t -> t.contains("to go to the quest NPC in Alpha")).findFirst().orElse(""));
		check("the hop to the next NPC's town comes after the walk back, then the class change", (back > 0) && (hop > back) && (walker.getClassId() == target));

		// Rates.ini quest reward rates apply to a cold bot's reward as Quest.addExpAndSp applies them to a live one.
		ColdQuest.setRewardRates(2.0, 3.0);
		check("quest reward rates: exp x RateQuestRewardXP, SP x RateQuestRewardSP", (ColdQuest.rewardExp(1000) == 2000) && (ColdQuest.rewardSp(100) == 300));
		ColdQuest.setRewardRates(1.0, 1.0);
		// 3. Q402: 1500 + 1920 x (coins - 3), from the coins held at the hand-in (Q00402_PathOfTheHumanKnight.java:158, 211).
		final ColdQuest.Task coins = data.plan(9203).tasks().get(0);
		check("four coins give 3,420 SP, six give 7,260 (the script's line 211), three give 1,500, two give none", (coins.spPerItem().sp(Map.of(1162, 2, 1165, 1, 1167, 1)) == 3_420L) && (coins.spPerItem().sp(Map.of(1162, 1, 1163, 1, 1164, 1, 1165, 1, 1166, 1, 1167, 1)) == 7_260L) && (coins.spPerItem().sp(Map.of(1162, 3)) == 1_500L) && (coins.spPerItem().sp(Map.of(1162, 2)) == 0L));
		final ColdQuest.Advance handIn = ColdQuest.visit(data, new ColdQuest.State(List.of(9203), 0, new HashMap<>(Map.of(1162, 1, 1163, 1, 1164, 1, 1165, 1))));
		check("the hand-in pays the SP for the coins in the bag", (handIn.sp() == 3_420L) && (handIn.exp() == 3_200L) && (handIn.done() == 9203));
		// 4. A hot bot's quest reward goes to the live character, not the row (the next capture reads the character), and a cold bot's goes to the row only.
		final ColdBot hot = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		hot.setClassId(200);
		hot.setHotLock(true);
		hot.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, 201, 0L));
		hot.setQuestRun(new ColdQuest.State(List.of(9201), 0, new HashMap<>()).encode());
		ColdLife.questKills(hot, List.of(20120), context, new ArrayList<>());
		final long[] held = hot.takeQuestReward();
		check("a hot bot's quest exp is held for the character and not put on the row", (held != null) && (held[0] == 250_000L) && (hot.getLevel() == 20) && (hot.getExpIntoLevel() == 0L) && (hot.takeQuestReward() == null));
		check("a cold bot's is put on the row and nothing is held for a character (no double count)", (big.takeQuestReward() == null) && (big.getExpIntoLevel() == 80_000L));
		// The reward's adena is paid to the bot and is not kept as a quest item.
		final ColdBot paid = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		paid.setClassId(200);
		paid.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, 201, 0L));
		paid.setQuestRun(new ColdQuest.State(List.of(9204, 9201), 0, new HashMap<>()).encode());
		ColdLife.questKills(paid, List.of(20120), context, new ArrayList<>());
		check("a reward's adena (57:5000) goes to the bot's adena, its items stay in the quest bag", (paid.getAdena() == 25_000L) && !ColdQuest.State.decode(paid.getQuestRun()).bag().containsKey(57) && (ColdQuest.State.decode(paid.getQuestRun()).bag().get(5300) == 1));

		// A fishing stop: the bot walks to the spot, fishes with ColdFishing until the fish bites (lures paid, one a cast), and hands it in.
		ColdLife.setFishing((level, group) -> List.of(new ColdFishing.Fish(((level == 24) && (group == 1)) ? 6482 : 7000 + level, 20, 27)), 10L);
		final ColdFishing.Trip trip = ColdLife.fishFor(6482, 1000, new Random(3));
		check("fishing for a level-24 fish casts until it bites, the time of its casts", (trip != null) && trip.caught().equals(Map.of(6482, 1L)) && (trip.casts() >= 1) && (trip.ms() == (trip.casts() * (10_000L + 10_000L + 27_000L))));
		check("an item no fish of the server is cannot be fished, nor any fish with no lures", (ColdLife.fishFor(424242, 1000, new Random(3)) == null) && ColdLife.fishFor(6482, 0, new Random(3)).caught().isEmpty());
		final ColdBot angler = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		angler.setClassId(200);
		angler.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, 201, 0L));
		angler.setQuestRun(new ColdQuest.State(List.of(9205), 0, new HashMap<>()).encode());
		final List<DecisionLog.Event> fishLog = new ArrayList<>();
		runUntil(angler, 0L, context, fishLog, b -> fishLog.stream().anyMatch(e -> e.text().startsWith("Finished the quest Fish Quest")));
		final String went = fishLog.stream().map(DecisionLog.Event::text).filter(t -> t.startsWith("Heads to the fishing spot for the class change quest Fish Quest")).findFirst().orElse("");
		final java.util.regex.Matcher casts = java.util.regex.Pattern.compile("fishes it in (\\d+) casts \\(([\\d,]+) adena of lures").matcher(went);
		check("it heads to the spot and fishes it up, paying a lure a cast: " + went, casts.find() && (Long.parseLong(casts.group(2).replace(",", "")) == (Long.parseLong(casts.group(1)) * 10L)));
		check("then hands the fish in and finishes the quest", fishLog.stream().anyMatch(e -> e.text().equals("Saw Near Seer for the class change quest Fish Quest")) && fishLog.stream().anyMatch(e -> e.text().startsWith("Finished the quest Fish Quest")));
		final ColdBot broke = bot(20, "Near Woods", 9L, 10L, 2L, 5000);
		broke.setClassId(200);
		broke.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, 201, 0L));
		broke.setQuestRun(new ColdQuest.State(List.of(9205), 0, new HashMap<>()).encode());
		final List<DecisionLog.Event> brokeLog = new ArrayList<>();
		runUntil(broke, 0L, context, brokeLog, b -> false);
		check("a bot without the adena for a lure (10) does not set off to fish", brokeLog.stream().noneMatch(e -> e.text().contains("fishes it in")) && (ColdQuest.State.decode(broke.getQuestRun()).task() == 0));
		ColdLife.setFishing(null, 1L);

		// Side quests: who may take 9301 (level 18-28, Human or Elf, fighter, one-time, nothing before it).
		final ColdQuest.Side side = data.sides().get(9301);
		check("a side quest's start conditions are read from its table", (side != null) && side.allows(20, "Human", false, 1, q -> false, 9301) && !side.allows(17, "Human", false, 1, q -> false, 9301) && !side.allows(29, "Elf", false, 1, q -> false, 9301) && !side.allows(20, "Orc", false, 1, q -> false, 9301) && !side.allows(20, "Elf", true, 1, q -> false, 9301) && !side.allows(20, "Elf", false, 1, q -> q == 9301, 9301) && (data.sides().size() == 1));
		ColdLife.setSideQuestChance(100.0);
		final ColdBot free = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		free.setClassId(1); // a Warrior: no class change due at 20
		final List<DecisionLog.Event> sideLog = new ArrayList<>();
		long sideNow = 0L;
		for (int i = 0; (i < 400) && sideLog.stream().noneMatch(e -> e.text().startsWith("Finished the quest Side Quest")); i++)
		{
			final long next = (free.getLeg() != null) ? Math.max(sideNow, free.getLeg().endAt()) : (sideNow + 60_000L);
			ColdLife.advance(free, next, next - sideNow, context, sideLog);
			sideNow = next;
			final ColdQuest.Task fight = ColdLife.questFight(free, context);
			if ((fight != null) && ColdLife.isHunting(free.getActivity()))
			{
				ColdLife.questKills(free, ColdQuest.sample(fight, 3.0, context.random()), context, sideLog);
			}
		}
		check("a free bot takes the side quest in town and walks it to its reward", sideLog.stream().anyMatch(e -> e.text().equals("Takes the quest Side Quest for its reward")) && sideLog.stream().anyMatch(e -> e.text().equals("Finished the quest Side Quest: 100 experience, 0 SP")));
		check("its reward: the potions to its supplies (as a starter quest's, so it drinks them while hunting), the quest marked done and the slot free", free.questDone(9301) && (free.getSideRun() == null) && sideLog.stream().anyMatch(e -> e.text().equals("The quest Side Quest gave 5 potions")));
		final int before = (int) sideLog.stream().filter(e -> e.text().startsWith("Takes the quest Side Quest")).count();
		runUntil(free, sideNow, context, sideLog, b -> false);
		check("a one-time side quest is not taken twice", sideLog.stream().filter(e -> e.text().startsWith("Takes the quest Side Quest")).count() == before);
		final ColdBot orc = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		orc.setClassId(1);
		orc.setRace("Orc");
		final List<DecisionLog.Event> orcLog = new ArrayList<>();
		runUntil(orc, 0L, context, orcLog, b -> false);
		check("a bot the script turns away (an Orc) never takes it", orcLog.stream().noneMatch(e -> e.text().startsWith("Takes the quest Side Quest")));
		final ColdBot coldSide = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		coldSide.setSideRun(new ColdQuest.State(List.of(9204), 0, new HashMap<>()).encode()); // 9204's sure kill ends it: 5,000 adena and 5300
		ColdLife.questKills(coldSide, List.of(20120), context, new ArrayList<>());
		check("a cold bot's side quest adena goes to its purse and the quest is recorded done", (coldSide.getAdena() == 25_000L) && (coldSide.getItems().carried().getOrDefault(5300, 0L) == 1L) && coldSide.questDone(9204) && (coldSide.getSideRun() == null));
		final ColdBot hotSide = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		hotSide.setHotLock(true);
		hotSide.setSideRun(new ColdQuest.State(List.of(9204), 0, new HashMap<>()).encode()); // 9204's sure kill ends it: 5,000 adena and 5300
		ColdLife.questKills(hotSide, List.of(20120), context, new ArrayList<>());
		final Map<Integer, Long> heldSide = hotSide.takeQuestItems();
		check("a hot bot's side quest reward (adena and items) is held for its live character, not put on the row", Long.valueOf(5000L).equals(heldSide.get(57)) && Long.valueOf(1L).equals(heldSide.get(5300)) && (hotSide.getAdena() == 20_000L) && (hotSide.getSideRun() == null));
		data.disable(Set.of(9301));
		final ColdBot dropped = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		dropped.setSideRun(new ColdQuest.State(List.of(9301), 0, new HashMap<>()).encode());
		final List<DecisionLog.Event> dropLog = new ArrayList<>();
		runUntil(dropped, 0L, context, dropLog, b -> b.getSideRun() == null);
		check("a side quest set False is dropped from a bot on it, and offered to none", (dropped.getSideRun() == null) && dropLog.stream().anyMatch(e -> e.text().equals("Drops a quest that is no longer walked")) && data.sides().isEmpty());
		ColdLife.setSideQuestChance(10.0);

		// 5. Every walked quest reaches its reward by its own tasks: the hunts drop what the hand-ins take (Q402: six sub-quests, six coins, then 7,260 SP).
		final ColdQuest.Data actual = ColdQuest.load(java.nio.file.Path.of("tools/combat_sim"), null);
		final int generated = actual.planned().size();
		ColdQuest.loadPlans(actual, java.nio.file.Path.of("dist/game/modules/living-population/data/fight/class_quests.tsv"), null); // the 13 the generator leaves on the timer, folded by hand
		check("the 13 hand-folded class quests are walked too", (actual.planned().size() == generated + 13) && actual.planned().containsAll(Set.of(216, 221, 224, 226, 227, 229, 230, 231, 232, 233, 414, 416, 417)));
		check("Path to an Orc Raider no longer runs on the timer, the sagas still do until their table is read", (actual.timerReason(44, 45) == null) && (actual.timerReason(2, 88) != null));
		final int folded = actual.planned().size();
		ColdQuest.loadPlans(actual, java.nio.file.Path.of("dist/game/modules/living-population/data/fight/saga_quests.tsv"), null); // the Sagas
		final Set<Integer> sagas = new java.util.HashSet<>();
		for (int q = 70; q <= 100; q++)
		{
			sagas.add(q);
		}
		check("all 31 Sagas are walked, so no third class change is left on the timer", (actual.planned().size() == folded + 31) && actual.planned().containsAll(sagas) && (actual.timerReason(5, 90) == null) && (actual.timerReason(2, 88) == null));
		check("Q73 buys 5 Golden Spices at the Feed Seller and fights grown Alpen Cougars for its Top Quality Meat (0.509 or 0.92 a kill)", actual.plan(73).tasks().stream().anyMatch(t -> (t.npc() == 31366) && (actual.cost(73, t.number() - 1) == 250L)) && actual.plan(73).tasks().stream().flatMap(t -> t.hunts().stream()).filter(h -> h.item() == 7546).map(ColdQuest.Hunt::chance).collect(java.util.stream.Collectors.toSet()).equals(Set.of(0.509, 0.92)));
		final ColdQuest.Plan phoenix = actual.plan(70);
		final ColdQuest.Task phoenixEnd = phoenix.tasks().get(phoenix.tasks().size() - 1);
		check("Q70 ends at Sedrick with 2,299,404 exp, 5,000,000 adena and item 6622", (phoenixEnd.npc() == 30849) && (phoenixEnd.exp() == 2_299_404L) && phoenixEnd.reward().equals(Map.of(57, 5_000_000, 6622, 1)));
		check("Q70 fishes its Big White Fat Fish and walks Q624 (Ice Crystal), Q611 and Q615 (Divine Stone) as its own stops", phoenix.tasks().stream().anyMatch(t -> t.fish() == 6482) && phoenix.tasks().stream().anyMatch(t -> t.gives().containsKey(7080)) && phoenix.tasks().stream().anyMatch(t -> t.gives().containsKey(7221)) && phoenix.tasks().stream().anyMatch(t -> t.gives().containsKey(7081)));
		check("Halisha's marks: 700, five at half the kills (the script's 1-4, mean 2.5)", phoenix.tasks().stream().flatMap(t -> t.hunts().stream()).anyMatch(h -> (h.item() == 7485) && (h.need() == 700) && (h.perDrop() == 5) && (h.chance() == 0.5)));
		final int withSagas = actual.planned().size();
		ColdQuest.loadPlans(actual, java.nio.file.Path.of("dist/game/modules/living-population/data/fight/side_quests.tsv"), null); // the side quests
		check("the 248 side quests (Q421 is a pet run) and Q373's two urn quests are walked, each with who may take it", (actual.planned().size() == withSagas + 250) && (actual.sides().size() == 250) && actual.sides().containsKey(1) && (actual.sides().get(343).classes().size() == 10) && actual.sides().get(27).after().equals(Set.of(50)) && (actual.totalCost(42) == 409_000L));
		check("the subclass and noblesse quests carry gates a bot can meet: Q235 the Star and Pure Silver, Q241 a level 50 subclass and Q373's reagents, Q119 Q620's brooch", actual.sides().get(235).gates().equals(Set.of("item:5011", "item:6320")) && actual.sides().get(241).gates().equals(Set.of("subclass>=50", "item:6029x5", "item:6033")) && actual.sides().get(119).gates().equals(Set.of("item:7262")) && actual.sides().get(234).gates().isEmpty() && actual.sides().get(377).after().contains(376));
		check("14 side quests wait on raid bosses, 16 have side gates (Q620 walks its sepulcher shortcut; Q234 buys its B weapon, Q377 follows Q376; the two urn quests are path quests), 16 offer a reward choice (Q234: 12 A-grade weapons)", (actual.sides().keySet().stream().filter(q -> actual.plan(q).tasks().stream().anyMatch(ColdQuest.Task::raid)).count() == 14) && (actual.sides().values().stream().filter(s -> !s.gatesOpen()).count() == 16) && (actual.sides().keySet().stream().filter(q -> !actual.plan(q).tasks().get(actual.plan(q).tasks().size() - 1).choices().isEmpty()).count() == 16) && (actual.plan(234).tasks().get(actual.plan(234).tasks().size() - 1).choices().size() == 12));
		final List<ColdQuest.Task> grim = actual.plan(325).tasks();
		check("Q325 walks every body piece (1350-1357), Varsak's skeleton, and pays the expected 2,633", grim.stream().flatMap(t -> t.hunts().stream()).map(ColdQuest.Hunt::item).collect(java.util.stream.Collectors.toSet()).equals(Set.of(1350, 1351, 1352, 1353, 1354, 1355, 1356, 1357)) && grim.stream().anyMatch(t -> (t.npc() == 30342) && t.gives().equals(Map.of(1358, 1))) && grim.get(grim.size() - 1).reward().equals(Map.of(57, 2633)));
		check("Q384's bingo pays its expected value over 300 medals, not one sure scroll", actual.plan(384).tasks().get(actual.plan(384).tasks().size() - 1).reward().equals(Map.of(1888, 1, 1887, 1, 1894, 1, 952, 2, 1890, 1, 1893, 1)));
		check("the Sagas Q70-Q72 and Q74 and the chest quests Q27-Q30 have a fishing stop", actual.planned().stream().filter(q -> actual.plan(q).tasks().stream().anyMatch(t -> t.fish() > 0)).collect(java.util.stream.Collectors.toSet()).equals(Set.of(70, 71, 72, 74, 27, 28, 29, 30)));
		final Random dice = new Random(5);
		final List<Integer> stuck = new ArrayList<>();
		long q402Sp = 0L;
		int q402Hunts = 0;
		for (int quest : actual.planned())
		{
			ColdQuest.State place = new ColdQuest.State(List.of(quest), 0, new HashMap<>());
			ColdQuest.Advance last = null;
			for (int i = 0; (i < 200_000) && !place.finished(); i++)
			{
				final ColdQuest.Task task = ColdQuest.current(actual, place);
				if (task.raid())
				{
					for (ColdQuest.Hunt boss : task.raids())
					{
						last = ColdQuest.raidKill(actual, place, boss.monsters().iterator().next(), dice, null);
						place = last.state();
					}
					continue;
				}
				last = task.hunt() ? ColdQuest.kills(actual, place, List.copyOf(task.hunts().stream().flatMap(h -> h.monsters().stream()).toList()), dice) : ColdQuest.visit(actual, place);
				place = last.state();
			}
			if (!place.finished())
			{
				stuck.add(quest);
			}
			else if (quest == 402)
			{
				q402Sp = last.sp();
				q402Hunts = (int) actual.plan(402).tasks().stream().filter(ColdQuest.Task::hunt).count();
			}
		}
		check("every walked quest is finished by walking its own tasks " + stuck, stuck.isEmpty());
		// quests.ini: a quest set False is not walked; its change runs on the timer and says why.
		actual.disable(Set.of(70, 419));
		check("a quest set False in quests.ini leaves the runner, its change on the timer", (actual.plan(70) == null) && "Q70: off in quests.ini".equals(actual.timerReason(5, 90)) && (actual.plan(71) != null));
		check("Q402 walks its six sub-quests (a hunt each) and pays 7,260 SP for the six coins", (q402Hunts == 6) && (q402Sp == 7_260L));
		check("Q403's stolen goods are four items of one kill's random pick, all held before the hand-in", actual.plan(403).tasks().stream().filter(ColdQuest.Task::hunt).anyMatch(t -> t.hunts().get(0).pool().equals(List.of(1186, 1187, 1188, 1189))));
		final ColdQuest.SpPerItem q402 = actual.plan(402).tasks().get(actual.plan(402).tasks().size() - 1).spPerItem();
		check("the real table carries Q402's formula from the script (1500, 1920, 3 coins free, items 1162-1167)", (q402 != null) && (q402.base() == 1500L) && (q402.per() == 1920L) && (q402.free() == 3) && q402.items().equals(Set.of(1162, 1163, 1164, 1165, 1166, 1167)));
	}

	/** Side quests: raid stops wait on the raid party, side gates close a quest, the best of a reward choice, and the pick weighed by pay an hour and the quester trait. */
	private static void testSideQuestPicking() throws Exception
	{
		final String header = String.join("\t", "quest_id", "quest_name", "quest_run", "quest_timer_reason", "task", "kind", "npc_id", "npc_name", "npc_spawns", "spawn_at", "monster_ids", "item_id", "need_count", "chance", "count_rule", "gives", "takes", "next_step", "reward_items", "reward_exp", "reward_sp", "equip_item", "requires", "ground", "sp_per_item");
		final String woods = "T:5000,0,0:1000000:20120=3";
		final java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("sidepick");
		java.nio.file.Files.write(dir.resolve("quest_steps.tsv"), List.of(header));
		java.nio.file.Files.write(dir.resolve("quest_classes.tsv"), List.of("tier\tclass_id\tclass\tfrom_class_id\tfrom_class\tmark_items\tmaster_script\tquests"));
		final ColdQuest.Data data = ColdQuest.load(dir, id -> id == 20120);
		// after questRow's last cell (adena): side_min side_max side_races side_mage side_repeat side_after side_classes side_gate reward_choice
		final String any = "\t18\t28\t\t\tyes\t\t\t\t";
		final java.util.function.BiFunction<String, String, String> raid = (min, max) -> "\t" + min + "\t" + max + "\t\t\tno\t\t\t\t";
		java.nio.file.Files.write(dir.resolve("side_quests.tsv"), List.of(header + "\tadena\tside_min\tside_max\tside_races\tside_mage\tside_repeat\tside_after\tside_classes\tside_gate\treward_choice",
			// 9302: see the seer, the raid party kills boss 25999 (item 5200 for sure), hand it in
			questRow("quest_id", "9302", "quest_name", "Raid Quest", "quest_run", "yes", "task", "1", "kind", "talk", "npc_id", "7102", "npc_name", "Near Seer", "npc_spawns", "7102@0,500,0") + raid.apply("40", "50"),
			questRow("quest_id", "9302", "quest_name", "Raid Quest", "quest_run", "yes", "task", "2", "kind", "raid", "npc_id", "0", "npc_name", "Boss", "monster_ids", "25999", "item_id", "5200", "need_count", "1", "chance", "1.0") + raid.apply("40", "50"),
			questRow("quest_id", "9302", "quest_name", "Raid Quest", "quest_run", "yes", "task", "3", "kind", "deliver", "npc_id", "7102", "npc_name", "Near Seer", "npc_spawns", "7102@0,500,0", "takes", "5200:-1", "next_step", "done", "reward_items", "57:1000", "reward_exp", "0") + raid.apply("40", "50"),
			// 9303: a clan leader's quest (side_gate)
			questRow("quest_id", "9303", "quest_name", "Clan Quest", "quest_run", "yes", "task", "1", "kind", "deliver", "npc_id", "7102", "npc_name", "Near Seer", "npc_spawns", "7102@0,500,0", "next_step", "done", "reward_items", "57:1000000", "reward_exp", "0") + "\t18\t28\t\t\tyes\t\t\tclan_leader;clan_level>=5\t",
			// 9304: Humans only, one sure kill, then a choice of 5 x item 1060 (sells for nothing here) or 3,000 adena
			questRow("quest_id", "9304", "quest_name", "Choice Quest", "quest_run", "yes", "task", "1", "kind", "hunt", "monster_ids", "20120", "item_id", "5100", "need_count", "1", "chance", "1.0", "count_rule", "1", "ground", woods) + "\t18\t28\tHuman\t\tyes\t\t\t\t",
			questRow("quest_id", "9304", "quest_name", "Choice Quest", "quest_run", "yes", "task", "2", "kind", "deliver", "npc_id", "7102", "npc_name", "Near Seer", "npc_spawns", "7102@0,500,0", "takes", "5100:-1", "next_step", "done", "reward_items", "1060:5", "reward_exp", "0") + "\t18\t28\tHuman\t\tyes\t\t\t\t1060:5|57:3000",
			// 9305: the same walk for 10 adena
			questRow("quest_id", "9305", "quest_name", "Cheap Quest", "quest_run", "yes", "task", "1", "kind", "hunt", "monster_ids", "20120", "item_id", "5100", "need_count", "1", "chance", "1.0", "count_rule", "1", "ground", woods) + any,
			questRow("quest_id", "9305", "quest_name", "Cheap Quest", "quest_run", "yes", "task", "2", "kind", "deliver", "npc_id", "7102", "npc_name", "Near Seer", "npc_spawns", "7102@0,500,0", "takes", "5100:-1", "next_step", "done", "reward_items", "57:10", "reward_exp", "0") + any));
		ColdQuest.loadPlans(data, dir.resolve("side_quests.tsv"), id -> id == 20120);
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		final ColdLife.Context context = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 100_000L, new long[] {600_000L, 1_200_000L, 1_800_000L}, null, null, null, null, null, data, 80);
		long low = 0L;
		long high = 0L;
		for (long id = 1L; (low == 0L) || (high == 0L); id++)
		{
			low = ((low == 0L) && (ColdLife.questerTrait(id) < 0.9)) ? id : low;
			high = ((high == 0L) && (ColdLife.questerTrait(id) > 1.2)) ? id : high;
		}
		final long lowId = low;
		final long highId = high;
		ColdLife.setSideQuestChance(100.0);

		// The quester trait: fixed per bot, between 0.5 and 2, on both sides of 1.
		double min = 9.0;
		double max = 0.0;
		int above = 0;
		for (long id = 1L; id <= 1000L; id++)
		{
			min = Math.min(min, ColdLife.questerTrait(id));
			max = Math.max(max, ColdLife.questerTrait(id));
			above += (ColdLife.questerTrait(id) >= 1.0) ? 1 : 0;
		}
		check("the quester trait is the same for a bot every time, from 0.5 to 2, about half the bots above 1 (" + above + " of 1000)", (ColdLife.questerTrait(77L) == ColdLife.questerTrait(77L)) && (min >= 0.5) && (max < 2.0) && (above > 400) && (above < 600));

		// side_gate: no bot meets a clan gate on this branch, so the quest is never offered.
		final ColdQuest.Side clan = data.sides().get(9303);
		check("side_gate is read and closes the quest (no clan data on this branch)", (clan != null) && clan.gates().equals(Set.of("clan_leader", "clan_level>=5")) && !clan.gatesOpen() && !clan.allows(20, "Elf", false, 1, q -> false, 9303) && data.sides().get(9305).gatesOpen());
		check("a clan gate opens for a bot that meets it, and only all of them together", clan.allows(20, "Elf", false, 1, q -> false, 9303, g -> true) && !clan.allows(20, "Elf", false, 1, q -> false, 9303, g -> g.equals("clan_leader")));
		// Item and pet gates are read from the bot; an other: gate never opens.
		final ColdBot holder = bot(76, "Near Woods", 0L, 10L, 2L, 5000);
		final ColdQuest.Side mimir = new ColdQuest.Side(75, 85, Set.of(), -1, false, Set.of(234), Set.of(), Set.of("item:5011", "item:6320"));
		final boolean bare = mimir.allows(76, "Human", false, 1, q -> q == 234, 235, g -> ColdLife.questGate(holder, g));
		holder.getItems().takeIn(5011, 1L);
		final boolean starOnly = mimir.allows(76, "Human", false, 1, q -> q == 234, 235, g -> ColdLife.questGate(holder, g));
		holder.getItems().takeIn(6320, 1L);
		check("Q235 opens once the bot holds the Star of Destiny and Pure Silver", !bare && !starOnly && mimir.allows(76, "Human", false, 1, q -> q == 234, 235, g -> ColdLife.questGate(holder, g)));
		holder.getItems().takeIn(6029, 4L);
		final boolean four = ColdLife.questGate(holder, "item:6029x5");
		holder.getItems().takeIn(6029, 1L);
		check("Q241 needs 5 Lunargent: 4 do not open it", !four && ColdLife.questGate(holder, "item:6029x5"));
		holder.setPet("56:1000");
		check("a pet level gate reads the bot's pet, a hatchling gate its kind, an other: gate never opens", ColdLife.questGate(holder, "pet_level>=55") && !ColdLife.questGate(holder, "pet_level>=60") && (ColdLife.questGate(holder, "hatchling_level>=55") == ColdLife.petIsHatchling(holder.getId())) && !new ColdQuest.Side(1, 80, Set.of(), -1, false, Set.of(), Set.of(), Set.of("other:anything")).allows(50, "Human", false, 1, q -> false, 1, g -> true));

		// Raid stops: not taken while the raid director does not fight the boss, taken once it does, done by the party's kill of that boss.
		ColdLife.raidBossesLoading();
		final ColdBot noRaid = bot(45, "Near Woods", 20_000L, 10L, 2L, 5000);
		noRaid.setId(highId);
		final List<DecisionLog.Event> noRaidLog = new ArrayList<>();
		runUntil(noRaid, 0L, context, noRaidLog, b -> false);
		check("a side quest waiting on a boss the raid director does not fight is never taken", noRaidLog.stream().noneMatch(e -> e.text().startsWith("Takes the quest Raid Quest")));
		ColdLife.setRaidBosses(Map.of(25999, 45), Map.of(25999, 3_600_000L), 5);
		final ColdBot raider = bot(45, "Near Woods", 20_000L, 10L, 2L, 5000);
		raider.setId(highId);
		final List<DecisionLog.Event> raidLog = new ArrayList<>();
		runUntil(raider, 0L, context, raidLog, b -> (b.getSideRun() != null) && (ColdQuest.State.decode(b.getSideRun()).task() == 1));
		check("once the director fights the boss the quest is taken and its first visit done", raidLog.stream().anyMatch(e -> e.text().equals("Takes the quest Raid Quest for its reward")) && (ColdQuest.State.decode(raider.getSideRun()).task() == 1));
		runUntil(raider, 10_000_000L, context, raidLog, b -> false);
		check("at the raid stop it walks to no NPC and waits on the raid party", (ColdQuest.State.decode(raider.getSideRun()).task() == 1) && raidLog.stream().noneMatch(e -> e.text().startsWith("Heads to Boss")));
		ColdLife.raidKilled(raider, 25001, context, raidLog);
		check("another boss's kill does nothing for it", ColdQuest.State.decode(raider.getSideRun()).task() == 1);
		ColdLife.raidKilled(raider, 25999, context, raidLog);
		check("its party's kill of the boss gives the item and moves it on to the hand-in", (ColdQuest.State.decode(raider.getSideRun()).task() == 2) && ColdQuest.State.decode(raider.getSideRun()).bag().containsKey(5200) && raidLog.stream().anyMatch(e -> e.text().equals("Has what the quest Raid Quest asks of the raid")));
		final ColdBot outgrown = bot(51, "Near Woods", 20_000L, 10L, 2L, 5000);
		outgrown.setSideRun(new ColdQuest.State(List.of(9302), 1, new HashMap<>()).encode());
		final List<DecisionLog.Event> outLog = new ArrayList<>();
		runUntil(outgrown, 0L, context, outLog, b -> b.getSideRun() == null);
		check("a bot that has outgrown the boss's level window (45 + 5) drops the quest", (outgrown.getSideRun() == null) && outLog.stream().anyMatch(e -> e.text().equals("Drops the quest Raid Quest: no raid party will take it to the boss it needs")));
		ColdLife.raidBossesLoading();

		// A reward choice: the best by what it is worth (here the adena: item 1060 sells for nothing), the first when it cannot be valued.
		final ColdQuest.Task choice = data.plan(9304).tasks().get(1);
		check("a reward choice is read with every option", choice.choices().size() == 2);
		check("the best option is taken by its worth, the first when there is no valuation or one option is NaN", ColdQuest.best(choice, r -> r.items().getOrDefault(57, 0)).items().equals(Map.of(57, 3000)) && ColdQuest.best(choice, null).items().equals(Map.of(1060, 5)) && ColdQuest.best(choice, r -> r.items().containsKey(57) ? Double.NaN : 1.0).items().equals(Map.of(1060, 5)));
		final ColdBot chooser = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		chooser.setRace("Human");
		chooser.setSideRun(new ColdQuest.State(List.of(9304), 1, new HashMap<>(Map.of(5100, 1))).encode());
		final List<DecisionLog.Event> chooseLog = new ArrayList<>();
		chooser.setClassId(1); // a Warrior: no class change due at 20
		runUntil(chooser, 0L, context, chooseLog, b -> chooseLog.stream().anyMatch(e -> e.text().startsWith("Finished the quest Choice Quest")));
		check("a bot at the hand-in takes the 3,000 adena, not the five unsellable items (20,000 + 3,000 less at most a scroll)", (chooser.getAdena() >= 22_600L) && (chooser.getItems().carried().getOrDefault(1060, 0L) == 0L) && chooseLog.stream().noneMatch(e -> e.text().startsWith("The quest Choice Quest gave")) && chooseLog.stream().anyMatch(e -> e.text().startsWith("Finished the quest Choice Quest")));

		// Picking: pay an hour against hunting. 6,000 adena an hour at a kill a minute; each quest is one kill (1/60 h) and one visit (10 s):
		// Choice Quest (3,000 + 100 earned by the kill) / (6,000 x 7/360 h) = 26.57, Cheap Quest (10 + 100) / 116.67 = 0.943.
		final ColdBot judge = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		judge.setIncomeRate(6000.0);
		judge.setKillRate(1.0);
		check("a quest's pay an hour against hunting: 26.57 for 3,000 adena, 0.943 for 10", (Math.abs(ColdLife.sideWorthRatio(judge, 9304, context) - 26.571) < 0.01) && (Math.abs(ColdLife.sideWorthRatio(judge, 9305, context) - 0.9429) < 0.001));
		check("no figures yet (no income): the ratio cannot be told", Double.isNaN(ColdLife.sideWorthRatio(bot(20, "Near Woods", 20_000L, 10L, 2L, 5000), 9305, context)));
		final ColdBot shy = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000); // an Elf: only Cheap Quest is open to it
		shy.setId(lowId);
		shy.setIncomeRate(6000.0);
		shy.setKillRate(1.0);
		final List<DecisionLog.Event> shyLog = new ArrayList<>();
		runUntil(shy, 0L, context, shyLog, b -> false);
		check("a bot with a low quester trait passes on a quest that pays less than hunting, and a pass is not logged", (shy.getSideRun() == null) && shyLog.stream().noneMatch(e -> e.text().startsWith("Passes on") || e.text().startsWith("Takes the quest")));
		final ColdBot keen = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		keen.setId(highId);
		keen.setIncomeRate(6000.0);
		keen.setKillRate(1.0);
		runUntil(keen, 0L, context, new ArrayList<>(), b -> b.getSideRun() != null);
		check("a keen quester takes it all the same", (keen.getSideRun() != null) && (ColdQuest.State.decode(keen.getSideRun()).quests().get(0) == 9305));
		int rich = 0;
		int keenBots = 0;
		for (long id = 1L; keenBots < 30; id++)
		{
			if (ColdLife.questerTrait(id) < 1.1)
			{
				continue;
			}
			keenBots++;
			final ColdBot human = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
			human.setId(id);
			human.setRace("Human");
			human.setIncomeRate(6000.0);
			human.setKillRate(1.0);
			runUntil(human, 0L, context, new ArrayList<>(), b -> b.getSideRun() != null);
			rich += ((human.getSideRun() != null) && (ColdQuest.State.decode(human.getSideRun()).quests().get(0) == 9304)) ? 1 : 0;
		}
		check("with both open, the quest that pays 28 times more an hour is drawn far more often (" + rich + " of 30)", rich >= 25);
		ColdLife.setSideQuestChance(10.0);
	}

	/** The review fixes on side quests: kill goals count to their need, raid stops wait / give up, the hunt length, the exp price, the sepulcher rules. */
	private static void testSideQuestReview() throws Exception
	{
		final String header = String.join("\t", "quest_id", "quest_name", "quest_run", "quest_timer_reason", "task", "kind", "npc_id", "npc_name", "npc_spawns", "spawn_at", "monster_ids", "item_id", "need_count", "chance", "count_rule", "gives", "takes", "next_step", "reward_items", "reward_exp", "reward_sp", "equip_item", "requires", "ground", "sp_per_item");
		final String woods = "T:5000,0,0:1000000:20120=3";
		final java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("sidereview");
		java.nio.file.Files.write(dir.resolve("quest_steps.tsv"), List.of(header));
		java.nio.file.Files.write(dir.resolve("quest_classes.tsv"), List.of("tier\tclass_id\tclass\tfrom_class_id\tfrom_class\tmark_items\tmaster_script\tquests"));
		final ColdQuest.Data data = ColdQuest.load(dir, id -> id == 20120);
		final String any = "\t18\t60\t\t\tyes\t\t\t\t";
		java.nio.file.Files.write(dir.resolve("side_quests.tsv"), List.of(header + "\tadena\tside_min\tside_max\tside_races\tside_mage\tside_repeat\tside_after\tside_classes\tside_gate\treward_choice",
			// 9401: kill three of 20120 (a kill goal, blank item), hand in
			questRow("quest_id", "9401", "quest_name", "Kill Goal", "quest_run", "yes", "task", "1", "kind", "hunt", "monster_ids", "20120", "item_id", "", "need_count", "3", "chance", "1.0", "count_rule", "1", "ground", woods) + any,
			questRow("quest_id", "9401", "quest_name", "Kill Goal", "quest_run", "yes", "task", "2", "kind", "deliver", "npc_id", "7102", "npc_name", "Near Seer", "npc_spawns", "7102@0,500,0", "next_step", "done", "reward_items", "57:10", "reward_exp", "0") + any,
			// 9402: the raid party kills boss 25999
			questRow("quest_id", "9402", "quest_name", "Boss Wait", "quest_run", "yes", "task", "1", "kind", "raid", "npc_id", "0", "npc_name", "Boss", "monster_ids", "25999", "item_id", "5200", "need_count", "1", "chance", "1.0") + any,
			questRow("quest_id", "9402", "quest_name", "Boss Wait", "quest_run", "yes", "task", "2", "kind", "deliver", "npc_id", "7102", "npc_name", "Near Seer", "npc_spawns", "7102@0,500,0", "takes", "5200:-1", "next_step", "done", "reward_items", "57:10", "reward_exp", "0") + any,
			// 9403: hunt 4 Entrance Passes (1 in 2 a kill), then one raid stop for two Halisha shadows (as Q620)
			questRow("quest_id", "9403", "quest_name", "Goblets", "quest_run", "yes", "task", "1", "kind", "hunt", "monster_ids", "20120", "item_id", "7075", "need_count", "4", "chance", "0.5", "count_rule", "1", "ground", woods) + any,
			questRow("quest_id", "9403", "quest_name", "Goblets", "quest_run", "yes", "task", "2", "kind", "raid", "npc_id", "0", "npc_name", "Shadow", "monster_ids", "25346", "item_id", "7256", "need_count", "1", "chance", "1.0") + any,
			questRow("quest_id", "9403", "quest_name", "Goblets", "quest_run", "yes", "task", "2", "kind", "raid", "npc_id", "0", "npc_name", "Shadow", "monster_ids", "25342", "item_id", "7257", "need_count", "1", "chance", "1.0") + any,
			questRow("quest_id", "9403", "quest_name", "Goblets", "quest_run", "yes", "task", "3", "kind", "deliver", "npc_id", "7102", "npc_name", "Near Seer", "npc_spawns", "7102@0,500,0", "takes", "7256:-1;7257:-1", "next_step", "done", "reward_items", "57:10", "reward_exp", "0") + any));
		ColdQuest.loadPlans(data, dir.resolve("side_quests.tsv"), id -> id == 20120);

		// 1. A kill goal (blank item) counts to its need_count; a task's kill count does not carry into the next quest.
		final ColdQuest.State start = new ColdQuest.State(List.of(9401, 9401), 0, new HashMap<>());
		final ColdQuest.Advance one = ColdQuest.kills(data, start, List.of(20120), new Random(1));
		check("a kill goal of 3 is not done by one kill (Q337, Q421, Q276, Q348 finished after one)", (one.state().task() == 0) && (one.state().bag().get(-1) == 1));
		final ColdQuest.Advance three = ColdQuest.kills(data, one.state(), List.of(20120, 20120), new Random(1));
		check("three kills finish it", three.state().task() == 1);
		final ColdQuest.Advance handIn = ColdQuest.visit(data, three.state());
		check("the next quest's kill goal starts from 0 (the old count is cleared with its task)", (handIn.done() == 9401) && !handIn.state().bag().containsKey(-1) && (ColdQuest.kills(data, handIn.state(), List.of(20120), new Random(1)).state().task() == 0));

		// 2. Raid stops: before the director has read its bosses a waiting bot keeps its quest; raids off drop it; the give-up bound drops it.
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		final ColdLife.Context context = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 100_000L, new long[] {600_000L, 1_200_000L, 1_800_000L}, null, null, null, null, null, data, 80);
		ColdLife.setSideQuestChance(0.0);
		ColdLife.raidBossesLoading();
		final ColdBot waiter = bot(45, "Near Woods", 20_000L, 10L, 2L, 5000);
		waiter.setSideRun(new ColdQuest.State(List.of(9402), 0, new HashMap<>()).encode());
		runUntil(waiter, 0L, context, new ArrayList<>(), b -> false);
		check("a bot at a raid stop keeps its quest while the director has not read its bosses (a restart)", waiter.getSideRun() != null);
		ColdLife.raidsOff();
		final List<DecisionLog.Event> offLog = new ArrayList<>();
		runUntil(waiter, 0L, context, offLog, b -> b.getSideRun() == null);
		check("with raids off it drops the quest", waiter.getSideRun() == null);
		ColdLife.setRaidBosses(Map.of(25999, 45), Map.of(25999, 3_600_000L), 5);
		final ColdBot patient = bot(45, "Near Woods", 20_000L, 10L, 2L, 5000);
		patient.setSideRun(new ColdQuest.State(List.of(9402), 0, new HashMap<>()).encode());
		runUntil(patient, 0L, context, new ArrayList<>(), b -> ColdQuest.State.decode(b.getSideRun()).bag().containsKey(ColdQuest.RAID_WAIT_KEY));
		final int since = ColdQuest.State.decode(patient.getSideRun()).bag().get(ColdQuest.RAID_WAIT_KEY);
		check("the wait's start minute is kept in the quest's bag (it survives a restart)", since >= 0);
		final ColdQuest.Advance bossDown = ColdQuest.raidKill(data, ColdQuest.State.decode(patient.getSideRun()), 25999, new Random(1), null);
		check("the raid kill moves it on and the wait mark goes with the stop", (bossDown.state().task() == 1) && !bossDown.state().bag().containsKey(ColdQuest.RAID_WAIT_KEY) && bossDown.state().bag().containsKey(5200));
		final List<DecisionLog.Event> waitLog = new ArrayList<>();
		runUntil(patient, (since * 60_000L) + 7_300_000L, context, waitLog, b -> b.getSideRun() == null);
		check("no party killed the boss within the bound (1 hour): it drops the quest", (patient.getSideRun() == null) && waitLog.stream().anyMatch(e -> e.text().startsWith("Drops the quest Boss Wait: no raid party killed the boss it needs")));
		// Progress on the quest starts the give-up clock again: one of the stop's bosses down (a goblet), or a sepulcher run entered.
		final ColdBot goblets = bot(45, "Near Woods", 20_000L, 10L, 2L, 5000);
		goblets.setSideRun(new ColdQuest.State(List.of(9403), 1, new HashMap<>(Map.of(ColdQuest.RAID_WAIT_KEY, 5, 7075, 2))).encode());
		ColdLife.raidKilled(goblets, 25001, context, new ArrayList<>());
		check("another boss's kill leaves the give-up clock as it is", ColdQuest.State.decode(goblets.getSideRun()).bag().get(ColdQuest.RAID_WAIT_KEY) == 5);
		ColdLife.raidKilled(goblets, 25346, context, new ArrayList<>());
		final ColdQuest.State oneGoblet = ColdQuest.State.decode(goblets.getSideRun());
		check("one goblet of two: still at the stop, and its give-up clock starts again", (oneGoblet.task() == 1) && oneGoblet.bag().containsKey(7256) && !oneGoblet.bag().containsKey(ColdQuest.RAID_WAIT_KEY));
		goblets.setSideRun(new ColdQuest.State(List.of(9403), 1, new HashMap<>(Map.of(ColdQuest.RAID_WAIT_KEY, 5, 7075, 2))).encode());
		ColdLife.sepulcherEntered(goblets);
		check("a sepulcher run entered spends a pass and starts the give-up clock again", ColdQuest.State.decode(goblets.getSideRun()).bag().equals(Map.of(7075, 1, 7261, 1)));
		// The wait at a sepulcher stop: another quester's pass hunt (4 passes at 1 in 2: 8 kills) at the bot's kill rate (2 a minute: 4 minutes), plus an hour.
		final ColdQuest.State atStop = new ColdQuest.State(List.of(9403), 1, new HashMap<>());
		final long unknownRate = ColdLife.sepulcherWaitMs(goblets, atStop, context);
		goblets.setKillRate(2.0);
		final long waitMs = ColdLife.sepulcherWaitMs(goblets, atStop, context);
		check("the sepulcher wait is the pass hunt at its kill rate plus an hour (" + waitMs + "), unknown before it has a kill rate", (unknownRate == -1L) && (Math.abs(waitMs - (240_000L + 3_600_000L)) <= 1L));
		ColdLife.setSepulcherLongestHunt(8.0);
		final long slowWait = ColdLife.sepulcherWaitMs(goblets, atStop, context);
		ColdLife.setSepulcherLongestHunt(2.0);
		final long ownWait = ColdLife.sepulcherWaitMs(goblets, atStop, context);
		ColdLife.raidBossesLoading();
		final long resetWait = ColdLife.sepulcherWaitMs(goblets, atStop, context);
		check("the stop waits for all members: the longest waiting member's pass hunt (8 minutes) plus an hour (" + slowWait + "), its own when longer (" + ownWait + "), and a restarted director forgets the old figure (" + resetWait + ")", (Math.abs(slowWait - (480_000L + 3_600_000L)) <= 1L) && (Math.abs(ownWait - (240_000L + 3_600_000L)) <= 1L) && (resetWait == ownWait));
		goblets.setSideRun(atStop.encode());
		final double waiting = ColdLife.sepulcherWaiterHunt(goblets, context);
		goblets.setSideRun(new ColdQuest.State(List.of(9403), 0, new HashMap<>()).encode());
		final double hunting = ColdLife.sepulcherWaiterHunt(goblets, context);
		check("a bot at the sepulcher stop publishes its pass hunt (" + waiting + " minutes); one still hunting passes does not (" + hunting + ")", (Math.abs(waiting - 4.0) < 1e-6) && Double.isNaN(hunting));
		final ColdBot shortWait = bot(45, "Near Woods", 20_000L, 10L, 2L, 5000);
		shortWait.setSideRun(new ColdQuest.State(List.of(9402), 0, new HashMap<>(Map.of(ColdQuest.RAID_WAIT_KEY, 0))).encode());
		ColdLife.setRaidBosses(Map.of(25999, 45), Map.of(25999, 1_800_000L), 5);
		final List<DecisionLog.Event> shortLog = new ArrayList<>();
		runUntil(shortWait, 2_000_000L, context, shortLog, b -> b.getSideRun() == null);
		check("a give-up bound under an hour is printed in minutes", shortLog.stream().anyMatch(e -> e.text().endsWith("in 30 minutes")));
		ColdLife.raidBossesLoading();
		ColdLife.setSideQuestChance(10.0);

		// 3. A hunt's kills: the drops fill side by side, the task ends at the last one (the expected maximum, not the slowest drop alone).
		final ColdQuest.Ground ground = new ColdQuest.Ground('T', new org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point(0, 0, 0), 1.0, Map.of(1, 1, 2, 1));
		final ColdQuest.Hunt a = new ColdQuest.Hunt(Set.of(1), 501, 1, 1.0, 1, Set.of(), List.of(), List.of());
		final ColdQuest.Hunt b = new ColdQuest.Hunt(Set.of(2), 502, 1, 1.0, 1, Set.of(), List.of(), List.of());
		final java.util.function.Function<List<ColdQuest.Hunt>, ColdQuest.Task> task = hunts -> new ColdQuest.Task(1, 0, "", null, Map.of(), Map.of(), hunts, ground, null, 0, 0, null, 0, List.of(), List.of());
		check("one drop at 1 in 2 a kill: 2 kills", Math.abs(ColdLife.huntKills(task.apply(List.of(a))) - 2.0) < 1e-6);
		check("two drops at 1 in 2 each, from the same kills: 2 + 2 - 4/3 = 2.667 kills (not 2)", Math.abs(ColdLife.huntKills(task.apply(List.of(a, b))) - (8.0 / 3.0)) < 1e-6);
		check("a drop with no monster on the ground never fills", Double.isInfinite(ColdLife.huntKills(task.apply(List.of(new ColdQuest.Hunt(Set.of(3), 503, 1, 1.0, 1, Set.of(), List.of(), List.of()))))));

		// 4. A quest's experience is priced per experience point as the server gives it: the zone's per-kill experience times the XP rate.
		final org.l2jmobius.gameserver.livingpop.ZoneCombat model = org.l2jmobius.gameserver.livingpop.ZoneCombat.parse(new java.io.StringReader(String.join("\n", "CURVE\tpatk_melee\t38\t112\t190\t236\t305\t342", "CURVE\tpatk_bow\t64\t191\t323\t400\t570\t581", "CURVE\tmatk_mage\t31\t79\t122\t145\t167\t193", "CURVE\tpdef_tank\t170\t400\t519\t666\t724\t885", "CURVE\tpdef_melee\t80\t238\t316\t428\t468\t572", "CURVE\tpdef_light\t116\t176\t245\t378\t395\t446", "CURVE\tpdef_robe\t91\t134\t191\t293\t328\t363", "CURVE\tmdef_heavy\t98\t168\t224\t276\t333\t333", "CURVE\tmdef_light\t98\t168\t224\t276\t346\t346", "CURVE\tmdef_robe\t98\t168\t224\t276\t333\t333", "ZONE\tNear Woods\t35\t45\t42\t1200\t180\t120\t400\t250\t30\t4\t100\t3940")), org.l2jmobius.gameserver.livingpop.ZoneCombat.Params.defaults());
		final ColdLife.Context priced = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 100_000L, null, null, null, model);
		final ColdBot earner = bot(40, "Near Woods", 20_000L, 10L, 2L, 5000);
		earner.setIncomeRate(6000.0);
		earner.setKillRate(1.0);
		model.setExpModel(level -> 100_000L, 1.0);
		final double x1 = ColdLife.adenaPerExp(earner, priced);
		model.setExpModel(level -> 100_000L, 3.0);
		final double x3 = ColdLife.adenaPerExp(earner, priced);
		check("experience is priced per point the server gives: x3 XP rate, a point is worth a third (" + x1 + " / " + x3 + ")", (x1 > 0.0) && (Math.abs((x1 / x3) - 3.0) < 1e-9));

		// 5. The Four Sepulchers' entry rules and the Sealed Box (Q620 shortcut).
		final long hour = 10L * 3_600_000L;
		check("entry opens at minute 55 and closes with the hour", !org.l2jmobius.gameserver.livingpop.Sepulchers.entryOpen(hour + (54L * 60_000L)) && org.l2jmobius.gameserver.livingpop.Sepulchers.entryOpen(hour + (55L * 60_000L)) && org.l2jmobius.gameserver.livingpop.Sepulchers.entryOpen(hour + (59L * 60_000L) + 59_000L) && !org.l2jmobius.gameserver.livingpop.Sepulchers.entryOpen(hour + 3_600_000L));
		check("a party arriving at minute 20 enters at 55; one arriving at 57 enters at once", (org.l2jmobius.gameserver.livingpop.Sepulchers.nextEntry(hour + (20L * 60_000L)) == (hour + (55L * 60_000L))) && (org.l2jmobius.gameserver.livingpop.Sepulchers.nextEntry(hour + (57L * 60_000L)) == (hour + (57L * 60_000L))));
		check("entered at 55: the rooms start at the hour and 45 of the 50 minutes are left", (org.l2jmobius.gameserver.livingpop.Sepulchers.roomsStart(hour + (55L * 60_000L)) == (hour + 3_600_000L)) && (org.l2jmobius.gameserver.livingpop.Sepulchers.fightLimitMs(hour + (55L * 60_000L)) == (45L * 60_000L)));
		// The entry window is the wall clock's (the script reads System.currentTimeMillis), whatever the simulation's clock says.
		final long sim = hour + (7L * 3_600_000L) + (33L * 60_000L); // the simulation's clock, 7 hours 33 minutes ahead of the wall clock
		final org.l2jmobius.gameserver.livingpop.Sepulchers.Window at20 = org.l2jmobius.gameserver.livingpop.Sepulchers.window(sim, hour + (20L * 60_000L), sim + (10L * 60_000L));
		check("arriving at wall minute 30 (sim minute 3): entry at wall minute 55, 35 minutes on, rooms at the wall's hour, 45 minutes of hall", (at20.entryAt() == (sim + (35L * 60_000L))) && (at20.roomsAt() == (sim + (40L * 60_000L))) && (at20.limitMs() == (45L * 60_000L)));
		final org.l2jmobius.gameserver.livingpop.Sepulchers.Window at57 = org.l2jmobius.gameserver.livingpop.Sepulchers.window(sim, hour + (50L * 60_000L), sim + (7L * 60_000L));
		check("arriving at wall minute 57: enters on arrival, 3 minutes to the rooms, 47 of the 50 minutes left", (at57.entryAt() == (sim + (7L * 60_000L))) && (at57.roomsAt() == (sim + (10L * 60_000L))) && (at57.limitMs() == (47L * 60_000L)));
		check("a party ready in the wait has the whole hall; one ready 5 minutes after the rooms open has 5 minutes less", (at20.leftMs(at20.roomsAt() - 60_000L) == (45L * 60_000L)) && (at20.leftMs(at20.roomsAt() + (5L * 60_000L)) == (40L * 60_000L)));
		final long late = hour + 3_600_000L + (2L * 60_000L); // the entry tick came at wall minute 2 of the next hour
		final org.l2jmobius.gameserver.livingpop.Sepulchers.Window again = org.l2jmobius.gameserver.livingpop.Sepulchers.window(sim, late, sim);
		check("a late entry tick (wall minute 2) finds the window shut and waits 53 minutes for the next one", !org.l2jmobius.gameserver.livingpop.Sepulchers.entryOpen(late) && (again.entryAt() == (sim + (53L * 60_000L))) && (again.limitMs() == (45L * 60_000L)));
		final Map<Integer, Integer> pass = Map.of(7075, 2, 7260, 1);
		check("a party needs 4 members, each with an Entrance Pass", !org.l2jmobius.gameserver.livingpop.Sepulchers.canEnter(List.of(pass, pass, pass)) && org.l2jmobius.gameserver.livingpop.Sepulchers.canEnter(List.of(pass, pass, pass, pass)) && !org.l2jmobius.gameserver.livingpop.Sepulchers.canEnter(List.of(pass, pass, pass, Map.of(7260, 1))));
		final Map<Integer, Integer> after = org.l2jmobius.gameserver.livingpop.Sepulchers.enter(pass);
		check("entry takes one pass and every Chapel Key and gives a Used Grave Pass", after.equals(Map.of(7075, 1, 7261, 1)) && org.l2jmobius.gameserver.livingpop.Sepulchers.enter(Map.of(7075, 1, 7262, 1)).equals(Map.of(7262, 1)));
		final Map<Integer, Double> box = org.l2jmobius.gameserver.livingpop.Sepulchers.BOX;
		// 1 in 5 for 10,000 adena; Coarse Bone Powder 1884: 1/5 x 84.8% x 43/1000 x 42; Sealed Tateossian Earring Part 6698: 1/5 x 32.9% x 88/1000
		check("a Sealed Box pays 2,000 adena on average and the script's odds per item", (box.get(57) == 2000.0) && (Math.abs(box.get(1884) - (0.2 * 0.848 * 0.043 * 42)) < 1e-12) && (Math.abs(box.get(6698) - (0.2 * 0.329 * 0.088)) < 1e-12));
		long adena = 0L;
		final Random rolls = new Random(3);
		for (int i = 0; i < 2000; i++)
		{
			adena += org.l2jmobius.gameserver.livingpop.Sepulchers.openBoxes(0.75, rolls).getOrDefault(57, 0L);
		}
		check("boxes opened at their expected payout keep the mean (0.75 box = 1,500 adena)", Math.abs((adena / 2000.0) - 1500.0) < 1.0);
		final RaidPlanner.Member tank = new RaidPlanner.Member(1, RaidPlanner.Seat.TANK, 100.0, 5000.0, 500.0, 0.0, 1.0);
		final RaidPlanner.Member dd = new RaidPlanner.Member(2, RaidPlanner.Seat.DAMAGE, 100.0, 3000.0, 300.0, 0.0, 1.0);
		final RaidPlanner.Boss room = new RaidPlanner.Boss(1, 2000.0, 10.0, 1.0);
		final RaidPlanner.Team single = RaidPlanner.fight(room, List.of(tank, dd), RaidPlanner.Params.defaults());
		final RaidPlanner.Team rooms = RaidPlanner.fightWaves(List.of(room, room), List.of(tank, dd), RaidPlanner.Params.defaults());
		check("two rooms take twice the time, at the product of their chances", (Math.abs(rooms.killSeconds() - (2.0 * single.killSeconds())) < 1e-6) && (Math.abs(rooms.winChance() - (single.winChance() * single.winChance())) < 1e-12));
		final RaidPlanner.Params p = RaidPlanner.Params.defaults();
		check("a run past the hall's time is lost", RaidPlanner.fightWaves(List.of(room, room), List.of(tank, dd), new RaidPlanner.Params(p.minSize(), p.maxSize(), p.minWinChance(), p.hitScale(), p.burst(), p.buffCap(), p.healSeconds(), single.killSeconds() * 1.5, p.skillSeconds())).winChance() == 0.0);
	}

	private static void testClassChangeFirst() throws Exception
	{
		// A way to the master through a hub, by the cheapest route.
		final ZoneCatalog dead = ZoneCatalog.parse(DEAD_END_XML);
		check("a town with no master near sends it to the hub", "Hub".equals(dead.masterTown("ElfHumanFighterChange2", dead.town("Dead")).name()));
		check("the hub sends it on", "Far".equals(dead.masterTown("ElfHumanFighterChange2", dead.town("Hub")).name()));
		check("a town with the master is its own", "Far".equals(dead.masterTown("ElfHumanFighterChange2", dead.town("Far")).name()));
		check("no master anywhere is null", (dead.masterTown("NoSuchMaster", dead.town("Dead")) == null) && (dead.masterTown(null, dead.town("Dead")) == null));
		check("a dear direct route loses to a cheap one through the hub", "Hub".equals(dead.masterTown("ElfHumanFighterChange2", dead.town("Dead")).name()));

		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		final long[] quest = new long[]
		{
			600_000L,
			1_200_000L,
			1_800_000L
		};
		final ColdLife.Context deadEnd = new ColdLife.Context(dead, supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, quest);
		final ColdBot stuck = bot(45, "Dead Hills", 100_000L, 10L, 2L, 6000);
		stuck.setClassId(19);
		stuck.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, 20, 0L));
		final List<DecisionLog.Event> deadLog = new ArrayList<>();
		runUntil(stuck, 0L, deadEnd, deadLog, b -> (b.getQuest().stage() == ClassPath.Stage.HUNT));
		check("a bot in a dead-end town still reaches a class master, through the hub", (stuck.getQuest().stage() == ClassPath.Stage.HUNT) && deadLog.stream().anyMatch(e -> e.text().contains("class master in Hub")) && deadLog.stream().anyMatch(e -> e.text().startsWith("Took the quest for Temple Knight from the class master in Far")));

		// Free gatekeepers for the low levels: no money needed for the way to the master.
		final ColdLife.Params freeTravel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0, ColdLife.Params.DEFAULT_SPIRITSHOTS_PER_KILL, 40);
		final ColdLife.Context free = new ColdLife.Context(catalog(), supply(), freeTravel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, quest);
		final ColdBot poor = bot(30, "Near Woods", 300L, 10L, 2L, 5000);
		poor.setClassId(19);
		poor.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, 20, 0L));
		final List<DecisionLog.Event> freeLog = new ArrayList<>();
		runUntil(poor, 0L, free, freeLog, b -> (b.getQuest().stage() == ClassPath.Stage.HUNT));
		check("a low-level bot with almost no adena still goes to the master", (poor.getQuest().stage() == ClassPath.Stage.HUNT) && (poor.getAdena() >= 0L) && freeLog.stream().anyMatch(e -> e.text().contains("(free) to go to the class master in Beta")));
		final ColdBot payer = bot(45, "Near Woods", 300L, 10L, 2L, 5000);
		payer.setClassId(19);
		payer.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, 20, 0L));
		final List<DecisionLog.Event> payerLog = new ArrayList<>();
		runUntil(payer, 0L, free, payerLog, b -> (b.getQuest().stage() == ClassPath.Stage.HUNT));
		check("above the free level the same bot cannot pay the gatekeeper, so it runs to the master", payerLog.stream().noneMatch(e -> e.text().startsWith("Paid the")) && payerLog.stream().anyMatch(e -> e.text().contains("so runs to the class master in Beta")) && (payer.getQuest().stage() == ClassPath.Stage.HUNT));

		// Its class change before its shopping: the gatekeeper's fee is not spent on potions first.
		final ColdLife.Context paid = classContext();
		final ColdBot shopper = bot(40, "Near Woods", 1_500L, 0L, 0L, 5000);
		shopper.setClassId(19);
		shopper.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, 20, 0L));
		runUntil(shopper, 0L, paid, new ArrayList<>(), b -> (b.getQuest().stage() == ClassPath.Stage.HUNT));
		check("it sees the class master before it shops", shopper.getQuest().stage() == ClassPath.Stage.HUNT);

		// The class change outranks every other goal.
		final GoalPlanner.View noPotions = new GoalPlanner.View(20, 20_000L, 0L, 5000L, 2L, 2, true, "Near Woods", 10, 20, null, "take the class change quest for Elven Knight", null);
		check("it outranks a bot with no potions", "class".equals(GoalPlanner.plan(noPotions, prices(), supply()).chosen().key()));
		final GoalPlanner.View tooWeak = new GoalPlanner.View(5, 20_000L, 10L, 5000L, 2L, 2, true, "Near Woods", 10, 20, "Newbie Field", "take the class change quest for Elven Knight", null);
		check("and one too low for its zone", "class".equals(GoalPlanner.plan(tooWeak, prices(), supply()).chosen().key()));

		// Every line gets through all three changes on the real map, whatever it earns.
		final java.nio.file.Path real = java.nio.file.Path.of("dist/game/modules/living-population/data/zones.xml");
		if (java.nio.file.Files.exists(real))
		{
			final ZoneCatalog map = ZoneCatalog.load(real);
			final TravelConfig config = TravelConfig.defaults();
			int finished = 0;
			int runs = 0;
			for (int base : new int[]
			{
				0,
				10,
				18,
				25,
				31,
				38,
				44,
				49,
				53
			})
			{
				for (double wealth : new double[]
				{
					1.0,
					10.0
				})
				{
					for (int seed = 1; seed <= 2; seed++)
					{
						runs++;
						final ColdLife.Context life = new ColdLife.Context(map, config.supplyParams(LivingPopulationConfig.defaults()), config.travelParams(), (level, tier) -> prices(), new HashMap<>(), new Random(base * 31L + seed), null, level -> 0L, config.classQuestParams());
						final ColdBot walker = bot(15, null, 5_000L, 30L, 2L, 0);
						walker.setId(100 + base);
						walker.setRace("Human");
						walker.setClassId(base);
						ColdLife.adoptStartingZone(walker, map);
						final List<DecisionLog.Event> noise = new ArrayList<>();
						long now = 0L;
						for (int step = 0; (step < 1200) && ((ClassPath.tier(walker.getClassId()) < 3) || (walker.getQuest() != null)); step++)
						{
							now += 300_000L;
							if (ColdLife.isHunting(walker.getActivity()))
							{
								walker.setLoot(walker.getLoot() + Math.round(walker.getLevel() * walker.getLevel() * wealth / 12.0));
								if ((walker.getLevel() < 80) && ((step % 8) == 0))
								{
									walker.setLevel(walker.getLevel() + 1);
								}
							}
							ColdLife.advance(walker, now, 300_000L, life, noise);
							noise.clear();
						}
						if ((ClassPath.tier(walker.getClassId()) >= 3) && (walker.getQuest() == null))
						{
							finished++;
						}
					}
				}
			}
			check("every class line finishes its three class changes on the real map (" + finished + " of " + runs + ")", finished == runs);
		}
	}

	/** A small skill tree: a free skill, two levels of one skill, a spellbook skill, an unsold book, and a level 30 one. */
	private static final List<SkillPlanner.Entry> TREE = List.of( //
		new SkillPlanner.Entry(100, 1, 1, 0L, 0, 0L, true), //
		new SkillPlanner.Entry(101, 1, 5, 100L, 0, 0L, false), //
		new SkillPlanner.Entry(101, 2, 10, 200L, 0, 0L, false), //
		new SkillPlanner.Entry(102, 1, 10, 300L, 1049, 500L, false), //
		new SkillPlanner.Entry(103, 1, 10, 50L, 999, 0L, false), //
		new SkillPlanner.Entry(104, 1, 12, 150L, 0, 0L, false), //
		new SkillPlanner.Entry(105, 1, 30, 10L, 0, 0L, false));

	private static void testSkillPlanner()
	{
		final Map<Integer, Integer> rich = new HashMap<>();
		final SkillPlanner.Lesson all = SkillPlanner.learn(TREE, rich, 12, 1000L, 1000L);
		check("learns everything its level allows", (all.learned().size() == 5) && (rich.get(101) == 2) && rich.containsKey(102) && !rich.containsKey(105));
		check("pays SP and buys the book", (all.sp() == 750L) && (all.adena() == 500L) && (all.books() == 1));
		check("a book no shop sells waits", !rich.containsKey(103) && (all.shortSp() == 0) && (all.shortAdena() == 0));

		final Map<Integer, Integer> poor = new HashMap<>();
		final SkillPlanner.Lesson some = SkillPlanner.learn(TREE, poor, 12, 250L, 0L);
		check("learns what it can pay for", (some.sp() == 250L) && poor.containsKey(100) && (poor.get(101) == 1) && poor.containsKey(104) && !poor.containsKey(102));
		check("and counts what waits", (some.shortSp() == 2) && (some.shortAdena() == 0));
		final SkillPlanner.Lesson noBook = SkillPlanner.learn(TREE, new HashMap<>(), 12, 10_000L, 100L);
		check("a book it cannot afford waits for money", (noBook.shortAdena() == 1) && (noBook.adena() == 0L));
		check("free skills cost nothing", SkillPlanner.learn(TREE, new HashMap<>(), 1, 0L, 0L).learned().size() == 1);
		check("SP wanted", SkillPlanner.spWanted(TREE, new HashMap<>(), 12) == 550L);

		// SP priority: a ranked skill goes before a cheaper unranked one; a tier A skill it cannot pay for is saved for; free skills never wait.
		final List<SkillPlanner.Entry> ranked = List.of( //
			new SkillPlanner.Entry(100, 1, 1, 0L, 0, 0L, true), //
			new SkillPlanner.Entry(201, 1, 5, 400L, 0, 0L, false, 0, SkillPlanner.Entry.TIER_A), //
			new SkillPlanner.Entry(202, 1, 5, 100L, 0, 0L, false, 1, 1), //
			new SkillPlanner.Entry(203, 1, 5, 50L, 0, 0L, false, 2, 2), //
			new SkillPlanner.Entry(204, 1, 5, 10L, 0, 0L, false));
		final Map<Integer, Integer> saving = new HashMap<>();
		final SkillPlanner.Lesson saved = SkillPlanner.learn(ranked, saving, 5, 300L, 0L);
		check("saves SP for a tier A skill and buys nothing lower", saving.equals(Map.of(100, 1)) && (saved.sp() == 0L) && (saved.shortSp() == 4));
		final Map<Integer, Integer> enough = new HashMap<>();
		SkillPlanner.learn(ranked, enough, 5, 500L, 0L);
		check("with the SP it buys the tier A first, then the next on the list, before a cheaper unranked skill", enough.equals(Map.of(100, 1, 201, 1, 202, 1)) && !enough.containsKey(204));
		final Map<Integer, Integer> plenty = new HashMap<>();
		SkillPlanner.learn(ranked, plenty, 5, 10_000L, 0L);
		check("an unlisted skill is learned last", plenty.size() == 5);
		final List<SkillPlanner.Entry> lower = List.of( //
			new SkillPlanner.Entry(301, 1, 5, 500L, 0, 0L, false, 0, 1), //
			new SkillPlanner.Entry(302, 1, 5, 20L, 0, 0L, false, 1, 2));
		final Map<Integer, Integer> passOver = new HashMap<>();
		SkillPlanner.learn(lower, passOver, 5, 100L, 0L);
		check("a tier B skill it cannot pay for is passed over, not saved for", passOver.equals(Map.of(302, 1)));

		final Map<Integer, Integer> granted = new HashMap<>();
		SkillPlanner.grantAll(TREE, granted, 12);
		check("an old row keeps its level's skills", granted.equals(Map.of(100, 1, 101, 2, 102, 1, 104, 1)));
		check("row text round trip", SkillPlanner.decode(SkillPlanner.encode(granted)).equals(granted) && "100:1,101:2,102:1,104:1".equals(SkillPlanner.encode(granted)));
		check("untracked and damaged text", (SkillPlanner.decode(null) == null) && SkillPlanner.decode("").isEmpty() && SkillPlanner.decode("1:2,x,3:y").equals(Map.of(1, 2)));

		check("trainers by line", "ElfHumanFighterChange1".equals(ClassPath.trainer(18)) && "ElfHumanFighterChange2".equals(ClassPath.trainer(19)) && "ElfHumanFighterChange2".equals(ClassPath.trainer(99)));
		check("trainers for casters and dwarves", "ElfHumanWizardChange2".equals(ClassPath.trainer(96)) && "DwarfWarehouseChange1".equals(ClassPath.trainer(53)) && "DwarfBlacksmithChange2".equals(ClassPath.trainer(57)) && (ClassPath.trainer(9999) == null));
	}

	private static ColdLife.Context skillContext() throws Exception
	{
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		return new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, null, classId -> TREE);
	}

	private static void testTrainerVisit() throws Exception
	{
		final ColdLife.Context context = skillContext();

		// A row from before skills were tracked keeps the skills of its level.
		final ColdBot old = bot(12, "Near Woods", 20_000L, 10L, 2L, 5000);
		old.setClassId(18);
		final List<DecisionLog.Event> events = new ArrayList<>();
		ColdLife.advance(old, 0L, 0L, context, events);
		check("an old row starts with its level's skills", "100:1,101:2,102:1,104:1".equals(old.getSkills()) && events.stream().anyMatch(e -> e.text().equals("Starts learning at the trainer, knowing the 4 skills of a level 12 Elven Fighter")));

		// Five skill levels waiting and the SP for them: a trip to the trainer.
		final ColdBot bot = bot(12, "Near Woods", 20_000L, 10L, 2L, 5000);
		bot.setClassId(18);
		bot.setSkills("");
		bot.setSp(1000L);
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.advance(bot, 0L, 0L, context, log);
		check("skills waiting send it to town", ColdLife.ESCAPING.equals(bot.getActivity()) && log.stream().anyMatch(e -> e.text().contains("learn 5 skill levels at its trainer (750 SP, 1 spellbook for 500 adena)")));
		long now = runUntil(bot, 0L, context, log, b -> ColdLife.TRAINER.equals(b.getActivity()));
		check("after its errands it walks to its trainer", ColdLife.TRAINER.equals(bot.getActivity()) && (bot.getLeg().to().y() == 300));
		final long adena = bot.getAdena();
		runUntil(bot, now, context, log, b -> !ColdLife.TRAINER.equals(b.getActivity()));
		check("learns and pays", (bot.getSp() == 250L) && (bot.getAdena() == adena - 500L) && "100:1,101:2,102:1,104:1".equals(bot.getSkills()));
		check("the lesson is logged", log.stream().anyMatch(e -> e.text().equals("Learned 5 skill levels from its trainer in Alpha for 750 SP, buying 1 spellbook for 500 adena")));
		check("then heads back out", ColdLife.TO_ZONE.equals(bot.getActivity()));

		// A skill or two is no reason for a trip.
		final ColdBot few = bot(12, "Near Woods", 20_000L, 10L, 2L, 5000);
		few.setClassId(18);
		few.setSkills("100:1,101:2,102:1");
		few.setSp(1000L);
		ColdLife.advance(few, 0L, 0L, context, new ArrayList<>());
		check("one skill waits for the next town visit", ColdLife.HUNTING.equals(few.getActivity()));

		// FPC-335: a guild master in its own town teaches it there; it does not travel to a class master's town for skills.
		final String alphaMaster = "<master script=\"ElfHumanFighterChange1\" npcId=\"4\" x=\"0\" y=\"300\" z=\"0\"/>";
		check("the test town has its class master", XML.contains(alphaMaster));
		final ZoneCatalog guild = ZoneCatalog.parse(XML.replace(alphaMaster, "<trainer npcId=\"6\" x=\"0\" y=\"900\" z=\"0\" classes=\"18,19\"/>"));
		final ZoneCatalog.Town alpha = guild.town("Alpha");
		check("trainers are read by class", alpha.trainer(18).equals(new Point(0, 900, 0)) && (alpha.trainer(31) == null) && alpha.masters().isEmpty());
		final ColdLife.Context home = new ColdLife.Context(guild, supply(), context.travel(), (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, null, classId -> TREE);
		final ColdBot local = bot(12, "Near Woods", 20_000L, 10L, 2L, 5000);
		local.setClassId(18);
		local.setSkills("");
		local.setSp(1000L);
		final List<DecisionLog.Event> localLog = new ArrayList<>();
		ColdLife.advance(local, 0L, 0L, home, localLog);
		check("skills waiting with a trainer at home send it to town", ColdLife.ESCAPING.equals(local.getActivity()));
		now = runUntil(local, 0L, home, localLog, b -> ColdLife.TRAINER.equals(b.getActivity()) || ColdLife.TO_TOWN.equals(b.getActivity()));
		check("it walks to the guild master in its town", ColdLife.TRAINER.equals(local.getActivity()) && (local.getLeg().to().y() == 900) && "Alpha".equals(local.getTown()));
		runUntil(local, now, home, localLog, b -> !ColdLife.TRAINER.equals(b.getActivity()));
		check("and learns there", "100:1,101:2,102:1,104:1".equals(local.getSkills()) && localLog.stream().anyMatch(e -> e.text().startsWith("Learned 5 skill levels from its trainer in Alpha")));
	}

	private static LivingGear.Piece weapon(int id, String name, int grade, String type, boolean magic, boolean twoHanded, int pAtk, int mAtk, long sell)
	{
		return new LivingGear.Piece(id, name, LivingGear.Kind.WEAPON, grade, type, magic, twoHanded, false, pAtk, mAtk, 0, 0, sell);
	}

	private static LivingGear.Piece armor(int id, String name, LivingGear.Kind kind, String type, boolean fullBody, int pDef, int mDef, long sell)
	{
		return new LivingGear.Piece(id, name, kind, 0, type, false, false, fullBody, 0, 0, pDef, mDef, sell);
	}

	private static final Map<Integer, LivingGear.Piece> PIECES = new HashMap<>();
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

	private static final LivingGear.Items GEAR_ITEMS = PIECES::get;
	private static final LivingGear.Fit WARRIOR = new LivingGear.Fit("HEAVY", Set.of("SWORD"), false, true, 0);

	private static Map<LivingGear.Slot, Integer> gear(String text)
	{
		return LivingGear.decode(text);
	}

	/** Learned crowding, share before fighting, stickiness and the busy-hour memory (CrowdRules), and the chooser's stay. */
	private static void testCrowdRules() throws Exception
	{
		// Crowd estimate: a fresh sighting is believed, an old one fades into what it expects, an unknown area is expected at the prior.
		check("an unknown area is expected half full", CrowdRules.prior(16) == 8 && CrowdRules.prior(0) == 0);
		check("an unknown area gets the expectation", CrowdRules.estimate(null, 0L, 8.0) == 8);
		check("a fresh sighting is believed", CrowdRules.estimate(new CrowdRules.Sighting(3, 1000L), 1000L, 8.0) == 3);
		check("half stale it is half the way to the expectation", CrowdRules.estimate(new CrowdRules.Sighting(3, 0L), CrowdRules.STALE_MS / 2, 8.0) == 6);
		check("past the stale time only the expectation is left", CrowdRules.estimate(new CrowdRules.Sighting(3, 0L), CrowdRules.STALE_MS * 2, 8.0) == 8);
		final CrowdRules.Memory crowd = new CrowdRules.Memory(java.time.ZoneOffset.UTC);
		crowd.see(1L, "Low Field", 2, 100L);
		crowd.share(List.of(1L, 2L));
		crowd.see(2L, "Wide Field", 0, 50L);
		crowd.share(List.of(1L, 2L));
		check("a bot hears what its partner saw", (crowd.known(2L, "Low Field") != null) && (crowd.known(2L, "Low Field").count() == 2) && (crowd.known(1L, "Wide Field") != null));
		for (int i = 0; i < 20; i++)
		{
			crowd.see(1L, "Area " + i, 1, 1000L + i);
		}
		int kept = 0;
		for (int i = 0; i < 20; i++)
		{
			kept += (crowd.known(1L, "Area " + i) != null) ? 1 : 0;
		}
		check("a bot remembers only so many areas, the newest", (kept == CrowdRules.MAX_KNOWN) && (crowd.known(1L, "Area 19") != null) && (crowd.known(1L, "Area 0") == null));

		// Share before fighting: a party first, the shared yield after the window, a dispute only for a PvP-minded bot.
		check("an area within its share needs no party", CrowdRules.shareStep(false, false, 0L, true, true) == CrowdRules.Step.NONE);
		check("over its share a new arrival looks for a party first", CrowdRules.shareStep(true, false, 0L, false, true) == CrowdRules.Step.SEEK_PARTY);
		check("a bot in a party has nothing more to do", CrowdRules.shareStep(true, true, 0L, true, true) == CrowdRules.Step.NONE);
		check("no party found in time: it takes the shared yield", CrowdRules.shareStep(true, false, CrowdRules.SHARE_WINDOW_MS, false, true) == CrowdRules.Step.TAKE_SHARED);
		check("only a PvP-minded bot goes on to dispute", CrowdRules.shareStep(true, false, CrowdRules.SHARE_WINDOW_MS, true, true) == CrowdRules.Step.DISPUTE);
		check("a PvP-minded bot still looks for a party before it disputes", CrowdRules.shareStep(true, false, 0L, true, true) == CrowdRules.Step.SEEK_PARTY);
		check("with share-first off it does not wait for a party", CrowdRules.shareStep(true, false, 0L, false, false) == CrowdRules.Step.TAKE_SHARED);
		check("at its share means the bot would fill the last place (the chooser never sends a bot past the capacity)", CrowdRules.overShare(15, 16) && !CrowdRules.overShare(14, 16) && !CrowdRules.overShare(99, 0));
		// The manager's per-tick decision (CrowdRules.stepFor), at the real threshold: 16 bots in an area of 16 counts this one, so 15 others.
		final CrowdRules.Params on = CrowdRules.Params.defaults();
		final CrowdRules.Params shareOff = new CrowdRules.Params(true, false, true, true, 30 * 60_000L);
		check("the 16th bot of 16 looks for a party", CrowdRules.stepFor(on, 16, 16, false, 0L, false) == CrowdRules.Step.SEEK_PARTY);
		check("the 15th of 16 does not", CrowdRules.stepFor(on, 15, 16, false, 0L, false) == CrowdRules.Step.NONE);
		check("a bot already there when the window ends takes the shared yield", CrowdRules.stepFor(on, 16, 16, false, CrowdRules.SHARE_WINDOW_MS, false) == CrowdRules.Step.TAKE_SHARED);
		check("with CrowdShareFirst off it never waits for a party", CrowdRules.stepFor(shareOff, 16, 16, false, 0L, false) == CrowdRules.Step.TAKE_SHARED);
		check("a bot in a party shares by being in it", CrowdRules.stepFor(on, 16, 16, true, 0L, false) == CrowdRules.Step.NONE);
		check("no limit, no crowd", CrowdRules.stepFor(on, 99, 0, false, 0L, false) == CrowdRules.Step.NONE);
		final CrowdRules.Memory clock = new CrowdRules.Memory(java.time.ZoneOffset.UTC);
		clock.arrive(5L, "Low Field", 0L);
		check("the stay counts from when it began hunting", clock.stayed(5L, "Low Field", 100L) == 100L);
		check("one share invite per arrival", clock.claimInvite(5L) && !clock.claimInvite(5L));
		clock.leave(5L);
		check("a town trip stops the clock", clock.stayed(5L, "Low Field", 150L) == 0L && !clock.claimInvite(5L));
		clock.arrive(5L, "Low Field", 200L);
		check("coming back to the same zone starts it again, with a new invite", (clock.stayed(5L, "Low Field", 250L) == 50L) && clock.claimInvite(5L));
		clock.see(5L, "Low Field", 1, 200L);
		clock.retain(Set.of(6L));
		check("a bot that left the world is forgotten", (clock.known(5L, "Low Field") == null) && (clock.stayed(5L, "Low Field", 250L) == 0L));

		// Stickiness: no leaving inside the minimum stay; after it only for an alternative clearly better after the trip.
		final CrowdRules.Stay young = new CrowdRules.Stay(3 * 60_000L, 30 * 60_000L);
		final CrowdRules.Stay settled = new CrowdRules.Stay(40 * 60_000L, 30 * 60_000L);
		check("a trip of 20 minutes eats a third of an hour's yield", Math.abs(CrowdRules.afterTravel(120.0, 20.0) - 80.0) < 1e-9);
		check("the old rule leaves for 120 over 80", CrowdRules.leaves(80.0, 120.0, 0.7, null));
		check("inside the minimum stay it stays however good the other is", !CrowdRules.leaves(80.0, 500.0, 0.7, young));
		check("after the stay, 120 that is 80 after the trip is not clearly better", !CrowdRules.leaves(80.0, CrowdRules.afterTravel(120.0, 20.0), 0.7, settled));
		check("after the stay, 200 that is 133 after the trip is", CrowdRules.leaves(80.0, CrowdRules.afterTravel(200.0, 20.0), 0.7, settled));
		check("a walk takes its length, a gatekeeper a minute a leg", (CrowdRules.travelMinutes(true, 1, 72000.0) == 10.0) && (CrowdRules.travelMinutes(false, 2, 99999.0) == 2.0));
		final ZoneCatalog mobs = ZoneCatalog.parse("<zones>" //
			+ "<town name=\"Home\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/></town>" //
			+ "<zone name=\"Low Field\" minLevel=\"6\" maxLevel=\"12\" mobLevel=\"8.1\"><spot x=\"3000\" y=\"0\" z=\"0\"/></zone>" //
			+ "<zone name=\"Wide Field\" minLevel=\"10\" maxLevel=\"20\" mobLevel=\"12.0\"><spot x=\"4000\" y=\"0\" z=\"0\"/></zone>" //
			+ "</zones>");
		final java.util.function.ToDoubleFunction<ZoneCatalog.Zone> worth = zone -> "Low Field".equals(zone.name()) ? 80.0 : 120.0;
		final ZoneChooser.Situation old = new ZoneChooser.Situation(11, "Elf", mobs.zone("Low Field"), mobs.town("Home"), 0L, null, 0, null, false, true, null, worth);
		final ZoneChooser.Situation fresh = new ZoneChooser.Situation(11, "Elf", mobs.zone("Low Field"), mobs.town("Home"), 0L, null, 0, null, false, true, null, worth, young, List.of());
		check("before: a bot moves on as soon as another zone pays 120 against 80", "Wide Field".equals(ZoneChooser.choose(old, mobs, null).zone().name()));
		check("now: the same bot, three minutes in, stays", "Low Field".equals(ZoneChooser.choose(fresh, mobs, null).zone().name()));
		final ZoneChooser.Situation expired = new ZoneChooser.Situation(11, "Elf", mobs.zone("Low Field"), mobs.town("Home"), 0L, null, 0, null, false, true, null, zone -> "Low Field".equals(zone.name()) ? 80.0 : 200.0, settled, List.of());
		check("after the minimum stay it leaves for a zone clearly better after the trip", "Wide Field".equals(ZoneChooser.choose(expired, mobs, null).zone().name()));
		// Hard exits beat a young stay.
		final Map<String, Integer> overfull = new HashMap<>();
		overfull.put("Low Field", 3);
		check("a young stay does not keep a bot in an overfull area", "Wide Field".equals(ZoneChooser.choose(new ZoneChooser.Situation(11, "Elf", mobs.zone("Low Field"), mobs.town("Home"), 0L, overfull, 2, null, false, true, null, worth, young, List.of()), mobs, null).zone().name()));
		check("nor in one that loses experience", "Wide Field".equals(ZoneChooser.choose(new ZoneChooser.Situation(11, "Elf", mobs.zone("Low Field"), mobs.town("Home"), 0L, null, 0, null, false, true, null, zone -> "Low Field".equals(zone.name()) ? -5.0 : 10.0, young, List.of()), mobs, null).zone().name()));
		check("nor after a death there", "Wide Field".equals(ZoneChooser.choose(new ZoneChooser.Situation(11, "Elf", mobs.zone("Low Field"), mobs.town("Home"), 0L, null, 0, null, false, true, "Low Field", worth, young, List.of()), mobs, null).zone().name()));
		check("nor once outgrown", "Wide Field".equals(ZoneChooser.choose(new ZoneChooser.Situation(14, "Elf", mobs.zone("Low Field"), mobs.town("Home"), 0L, null, 0, null, false, true, null, worth, young, List.of()), mobs, null).zone().name()));
		// The exact count still caps: a zone the scorer loves but that is exactly full is not picked while another fits.
		final Map<String, Integer> fullWide = new HashMap<>();
		fullWide.put("Wide Field", 2);
		check("the exact count keeps a full area out whatever the bot believes of it", "Low Field".equals(ZoneChooser.choose(new ZoneChooser.Situation(11, "Elf", null, mobs.town("Home"), 0L, fullWide, 2, null, false, true, null, worth), mobs, null).zone().name()));

		// Busy-hour memory: an hour is trusted after MIN_DAYS days of samples, the hour of the day is the wall clock's.
		final long day0 = Math.floorDiv(1_700_000_000_000L, 86_400_000L) * 86_400_000L;
		final long evening = 20 * 3_600_000L;
		check("no samples: no busy-hour figure", Double.isNaN(crowd.busyAt("Low Field", day0 + evening)));
		for (int day = 0; day < 3; day++)
		{
			crowd.sample("Low Field", 10, day0 + (day * 86_400_000L) + evening);
			crowd.sample("Low Field", 14, day0 + (day * 86_400_000L) + evening + 60_000L);
		}
		crowd.sample("Low Field", 0, day0 + (3 * 86_400_000L)); // closes the third evening
		check("three evenings of samples average to 12 at 20:00", Math.abs(crowd.busyAt("Low Field", day0 + evening) - 12.0) < 1e-9);
		check("another hour of the day is still unknown", Double.isNaN(crowd.busyAt("Low Field", day0 + (3 * 3_600_000L))));
		check("an unseen area is expected at its usual crowd (read ten minutes ahead)", crowd.estimate(9L, "Low Field", 16, 0L, crowd.hourAt(day0 + evening - 5 * 60_000L, true)) == 12);
		check("with the memory off it is the prior", crowd.estimate(9L, "Low Field", 16, 0L, crowd.hourAt(day0 + evening, false)) == 8);
		check("an hour without enough days is the prior", crowd.estimate(9L, "Low Field", 16, 0L, crowd.hourAt(day0 + (3 * 3_600_000L), true)) == 8);
		check("above sim speed 1 the busy hours are neither read nor written", CrowdRules.useBusyHours(true, 1) && !CrowdRules.useBusyHours(true, 2) && !CrowdRules.useBusyHours(false, 1)
			&& (crowd.hourAt(day0 + evening, CrowdRules.useBusyHours(true, 5)) == -1) && (crowd.estimate(9L, "Low Field", 16, 0L, crowd.hourAt(day0 + evening, CrowdRules.useBusyHours(true, 5))) == 8));
		// The believed crowd (what ColdLife.situation hands the scorer): unknown areas at the prior, a sighting believed, the own area exact until seen.
		check("believed: an unknown area is at the prior", crowd.believed(40L, "Wide Field", false, 99, 16, 0L, -1) == 8);
		check("believed: the exact count of an area it is not in is not used", crowd.believed(41L, "Wide Field", false, 0, 16, 0L, -1) == 8);
		check("believed: its own area, not yet seen, is the exact count", crowd.believed(42L, "Wide Field", true, 3, 16, 0L, -1) == 3);
		crowd.see(42L, "Wide Field", 5, 0L);
		check("believed: its own area, once seen, is the sighting like any other", crowd.believed(42L, "Wide Field", true, 3, 16, 0L, -1) == 5);
		check("an estimate is never negative or past the cap", (CrowdRules.estimate(new CrowdRules.Sighting(-5, 0L), 0L, -3.0) == 0) && (CrowdRules.estimate(null, 0L, Double.POSITIVE_INFINITY) == 0) && (CrowdRules.estimate(null, 0L, 1e18) == 500) && (CrowdRules.estimate(null, 0L, Double.NaN) == 0) && (CrowdRules.estimate(new CrowdRules.Sighting(7, 0L), 0L, 1e18) == 7));
		// A busy-hours file with CRLF lines, a corrupt line, Infinity and an absurd figure.
		final CrowdRules.Memory file = new CrowdRules.Memory(java.time.ZoneOffset.UTC);
		final int readLines = file.decode("Low Field\t20\t12.0\t3\r\nWide Field\t20\tInfinity\t3\r\nWide Field\t21\tNaN\t3\nWide Field\t22\t-4\t3\nbroken\nWide Field\t23\t1e9\t3\r\n");
		check("a CRLF file parses, bad and non-finite lines are skipped, an absurd figure is capped", (readLines == 2) && Math.abs(file.busyAt("Low Field", day0 + evening) - 12.0) < 1e-9 && Double.isNaN(file.busyAt("Wide Field", day0 + evening)) && (file.busyAtHour("Wide Field", 23) == CrowdRules.MAX_CROWD));
		final CrowdRules.Memory restored = new CrowdRules.Memory(java.time.ZoneOffset.UTC);
		check("the busy hours survive a save and load", (restored.decode(crowd.encode()) >= 1) && Math.abs(restored.busyAt("Low Field", day0 + evening) - 12.0) < 1e-9);
		check("a malformed line is skipped", restored.decode("Low Field\t99\t1.0\t3\nnonsense\nLow Field\t5\tx\t3") == 0);
	}

	private static void testTownCrowd()
	{
		final java.util.function.IntUnaryOperator first = n -> 0;
		final java.util.function.IntUnaryOperator last = n -> n - 1;
		check("no living bots: the crowd rolls as before", TownCrowd.pick(List.of(), 1, 76, first) == null);
		final List<TownCrowd.Sample> young = List.of(new TownCrowd.Sample(8, 0, 0), new TownCrowd.Sample(14, 0, 0));
		final TownCrowd.Look giran = TownCrowd.pick(young, 1, 76, first);
		check("a young world fills Giran with low levels", (giran != null) && (giran.level() <= 10) && (giran.armorGrade() == 0) && (giran.weaponGrade() == 0));
		final TownCrowd.Look aden = TownCrowd.pick(young, 40, 76, last);
		check("a crowd above every bot takes its lowest level and no better gear than the bots", (aden != null) && (aden.level() == 40) && (aden.armorGrade() == 0));
		final List<TownCrowd.Sample> grown = List.of(new TownCrowd.Sample(35, 1, 1), new TownCrowd.Sample(45, 2, 1), new TownCrowd.Sample(78, 5, 5));
		final TownCrowd.Look mid = TownCrowd.pick(grown, 30, 50, last);
		check("it copies a bot inside its range, with that bot's grades", (mid != null) && (mid.level() >= 43) && (mid.level() <= 47) && (mid.armorGrade() == 2) && (mid.weaponGrade() == 1));
		final TownCrowd.Look capped = TownCrowd.pick(List.of(new TownCrowd.Sample(21, 5, 5)), 1, 20, first);
		check("never a grade above what its own level allows", (capped != null) && (capped.level() <= 20) && (capped.armorGrade() <= 1));
		check("a level 1 sees the cheapest quarter of the no-grade pieces", TownCrowd.noGradeOpen(20, 1) == 5);
		check("level 19 sees them all", (TownCrowd.noGradeOpen(20, 19) == 20) && (TownCrowd.noGradeOpen(20, 40) == 20));
		final Map<Integer, Long> prices = Map.of(1, 10L, 2, 500L, 3, 90_000L, 4, 40L);
		check("a level 1 fake never picks the dearest no-grade piece", TownCrowd.noGradePick(List.of(3, 2, 1, 4), prices::get, 1, last) == 1);
		check("a level 19 fake may", TownCrowd.noGradePick(List.of(3, 2, 1, 4), prices::get, 19, last) == 3);
	}

	private static void testGearRules()
	{
		check("a bow is not a warrior's weapon", !LivingGear.fits(PIECES.get(12), WARRIOR));
		final LivingGear.Piece normalC = new LivingGear.Piece(900, "Sword of C", LivingGear.Kind.WEAPON, 2, "SWORD", false, false, false, 120, 60, 0, 0, 5000L);
		final LivingGear.Piece shadowC = new LivingGear.Piece(901, "Shadow Item: Sword of C", LivingGear.Kind.WEAPON, 2, "SWORD", false, false, false, 120, 60, 0, 0, 0L);
		final LivingGear.Piece normalA = new LivingGear.Piece(902, "Sword of A", LivingGear.Kind.WEAPON, 4, "SWORD", false, false, false, 200, 80, 0, 0, 5000L);
		final Map<Integer, LivingGear.Piece> shadowItems = Map.of(900, normalC, 901, shadowC, 902, normalA);
		final LivingGear.Items shadowLookup = shadowItems::get;
		final Map<LivingGear.Slot, Integer> bare = new java.util.EnumMap<>(LivingGear.Slot.class);
		check("from level 40 a bot buys the shadow C weapon and not the normal one", (LivingGear.target(bare, shadowC, WARRIOR, 45, shadowLookup) == LivingGear.Slot.WEAPON) && (LivingGear.target(bare, normalC, WARRIOR, 45, shadowLookup) == null) && (LivingGear.target(bare, normalA, WARRIOR, 65, shadowLookup) == LivingGear.Slot.WEAPON));
		check("no C grade weapon is open to a bot before level 40", LivingGear.target(bare, normalC, WARRIOR, 39, shadowLookup) == null);
		check("a shadow weapon wears out with use", !LivingGear.wornOut(7L, 1_000_000L, 0L, 300) && LivingGear.wornOut(7L, 1_000_000L, 301L * 60_000L, 300) && !LivingGear.wornOut(7L, 1_000_000L, 60_000L, 0));
		final Map<LivingGear.Slot, Integer> armed = new java.util.EnumMap<>(LivingGear.Slot.class);
		armed.put(LivingGear.Slot.WEAPON, 10);
		armed.put(LivingGear.Slot.SHIELD, 30);
		final LivingGear.Piece twoHander = PIECES.get(15);
		final List<LivingGear.Change> swapped = LivingGear.shop(armed, new LivingGear.Fit("HEAVY", Set.of("SWORD"), false, true, 0), 5, 100_000L, List.of(new LivingGear.Offer(twoHander, 3000L, true)), PIECES::get);
		check("a two-handed weapon takes the shield off", !swapped.isEmpty() && !armed.containsKey(LivingGear.Slot.SHIELD) && swapped.get(0).removed().contains(30));
		check("a staff is not a fighter's weapon", !LivingGear.fits(PIECES.get(14), WARRIOR) && LivingGear.fits(PIECES.get(14), new LivingGear.Fit("MAGIC", Set.of(), true, true, 0)));
		check("heavy armor fits a heavy class, light armor does not", LivingGear.fits(PIECES.get(22), WARRIOR) && !LivingGear.fits(PIECES.get(20), WARRIOR));
		check("a one-handed class takes no two-hander", !LivingGear.fits(PIECES.get(15), new LivingGear.Fit("HEAVY", Set.of("SWORD"), false, true, 1)));
		final LivingGear.Fit healer = new LivingGear.Fit("MAGIC", Set.of(), true, true, 1);
		final LivingGear.Piece heavyHelmet = armor(970, "Heavy Set Helmet", LivingGear.Kind.HEAD, "HEAVY", false, 90, 0, 5000);
		final LivingGear.Piece robeGloves = armor(971, "Robe Set Gloves", LivingGear.Kind.GLOVES, "MAGIC", false, 40, 0, 5000);
		final LivingGear.Piece sharedBoots = armor(972, "Shared Boots", LivingGear.Kind.FEET, "HEAVY|LIGHT", false, 60, 0, 5000);
		check("a robe class wears no helmet of a heavy set", !LivingGear.fits(heavyHelmet, healer) && LivingGear.fits(heavyHelmet, WARRIOR));
		check("robe set gloves fit a robe class only", LivingGear.fits(robeGloves, healer) && !LivingGear.fits(robeGloves, WARRIOR));
		check("boots shared by a heavy and a light set fit both, not a robe", LivingGear.fits(sharedBoots, WARRIOR) && LivingGear.fits(sharedBoots, new LivingGear.Fit("LIGHT", Set.of("DAGGER"), false, false, 0)) && !LivingGear.fits(sharedBoots, healer));
		check("a helmet of no set fits anyone", LivingGear.fits(PIECES.get(50), healer) && LivingGear.fits(PIECES.get(50), WARRIOR));
		final Map<Integer, LivingGear.Piece> mixed = Map.of(970, heavyHelmet, 971, robeGloves);
		final Map<LivingGear.Slot, Integer> wornMixed = gear("head:970");
		check("a healer in a heavy helmet trades it for a weaker one that fits", LivingGear.target(wornMixed, PIECES.get(50), healer, 20, id -> (mixed.containsKey(id) ? mixed.get(id) : PIECES.get(id))) == LivingGear.Slot.HEAD);
		final LivingGear.Piece robeA = armor(980, "Robe of Set A", LivingGear.Kind.CHEST, "MAGIC", false, 50, 0, 5000);
		final LivingGear.Piece circletA = armor(981, "Circlet of Set A", LivingGear.Kind.HEAD, "MAGIC", false, 30, 0, 5000);
		final LivingGear.Piece circletB = armor(982, "Circlet of Set B", LivingGear.Kind.HEAD, "MAGIC", false, 40, 0, 5000);
		final Map<Integer, LivingGear.Piece> setPieces = Map.of(980, robeA, 981, circletA, 982, circletB);
		final LivingGear.Items setItems = new LivingGear.Items()
		{
			@Override
			public LivingGear.Piece piece(int itemId)
			{
				return setPieces.containsKey(itemId) ? setPieces.get(itemId) : PIECES.get(itemId);
			}

			@Override
			public boolean inSet(int chestId, int pieceId)
			{
				return (chestId == 980) && (pieceId == 981);
			}
		};
		final List<LivingGear.Offer> circlets = List.of(new LivingGear.Offer(circletB, 1000L, true), new LivingGear.Offer(circletA, 1000L, true));
		final Map<LivingGear.Slot, Integer> inRobeA = gear("chest:980");
		final List<LivingGear.Change> setBuy = LivingGear.shop(inRobeA, healer, 10, 10_000L, circlets, setItems);
		check("a bot takes the helmet of its chest's set over a stronger one of another set", (setBuy.size() == 1) && (setBuy.get(0).piece().itemId() == 981));
		check("and swaps another set's helmet for its own set's", LivingGear.target(gear("chest:980,head:982"), circletA, healer, 10, setItems) == LivingGear.Slot.HEAD);
		check("but keeps it when it wears its own set's", LivingGear.target(gear("chest:980,head:981"), circletB, healer, 10, setItems) == null);
		check("with no set piece for sale it takes the best other one", LivingGear.shop(gear("chest:980"), healer, 10, 10_000L, List.of(new LivingGear.Offer(circletB, 1000L, true)), setItems).size() == 1);
		final List<LivingGear.Change> plannerBuy = GearPlanner.shopThenFill(gear("chest:980"), healer, 10, 10_000L, circlets, setItems, Set.of(), g -> g.containsKey(LivingGear.Slot.HEAD) ? 100.0 : 50.0, 100.0);
		check("the payback shopper also takes its own set's helmet", (plannerBuy.size() == 1) && (plannerBuy.get(0).piece().itemId() == 981));

		check("a better sword goes in the weapon slot", LivingGear.target(gear("weapon:10"), PIECES.get(11), WARRIOR, 15, GEAR_ITEMS) == LivingGear.Slot.WEAPON);
		check("a worse sword does not", LivingGear.target(gear("weapon:11"), PIECES.get(10), WARRIOR, 15, GEAR_ITEMS) == null);
		check("a D-grade sword waits for level 20", (LivingGear.target(gear("weapon:11"), PIECES.get(13), WARRIOR, 19, GEAR_ITEMS) == null) && (LivingGear.target(gear("weapon:11"), PIECES.get(13), WARRIOR, 20, GEAR_ITEMS) == LivingGear.Slot.WEAPON));
		check("any fitting armor beats armor the class does not use", LivingGear.target(gear("chest:20"), PIECES.get(22), WARRIOR, 15, GEAR_ITEMS) == LivingGear.Slot.CHEST);

		final Map<LivingGear.Slot, Integer> plate = gear("chest:22,legs:23");
		check("a full plate must beat chest and legs together", LivingGear.target(plate, armor(25, "Weak Full", LivingGear.Kind.CHEST, "HEAVY", true, 45, 0, 1), WARRIOR, 15, GEAR_ITEMS) == null);
		final List<LivingGear.Change> full = LivingGear.wearDrops(plate, List.of(PIECES.get(24)), WARRIOR, 15, GEAR_ITEMS);
		check("a better full plate replaces both", (full.size() == 1) && full.get(0).removed().containsAll(List.of(22, 23)) && "chest:24".equals(LivingGear.encode(plate)));
		check("no legs under a full plate", LivingGear.target(plate, PIECES.get(23), WARRIOR, 15, GEAR_ITEMS) == null);

		final Map<LivingGear.Slot, Integer> sword = gear("weapon:10,shield:30");
		final List<LivingGear.Change> twoHands = LivingGear.wearDrops(sword, List.of(PIECES.get(15)), WARRIOR, 15, GEAR_ITEMS);
		check("a two-hander takes the shield off", (twoHands.size() == 1) && twoHands.get(0).removed().equals(List.of(10, 30)) && "weapon:15".equals(LivingGear.encode(sword)));
		check("no shield with a two-hander", LivingGear.target(sword, PIECES.get(30), WARRIOR, 15, GEAR_ITEMS) == null);

		final Map<LivingGear.Slot, Integer> rings = gear("ring1:40");
		LivingGear.wearDrops(rings, List.of(PIECES.get(41), PIECES.get(40)), WARRIOR, 15, GEAR_ITEMS);
		check("a ring fills the empty ring slot and a same ring is no gain", "ring1:40,ring2:41".equals(LivingGear.encode(rings)));

		final Map<LivingGear.Slot, Integer> kit = gear("weapon:10,chest:20,legs:21");
		final List<LivingGear.Change> bought = LivingGear.shop(kit, WARRIOR, 15, 19_000L, List.of( //
			new LivingGear.Offer(PIECES.get(11), 5000L, true), new LivingGear.Offer(PIECES.get(22), 8000L, true), new LivingGear.Offer(PIECES.get(23), 6000L, false), //
			new LivingGear.Offer(PIECES.get(30), 3000L, true), new LivingGear.Offer(PIECES.get(40), 1000L, true), new LivingGear.Offer(PIECES.get(40), 900L, false)), GEAR_ITEMS);
		check("shops weapon, chest, legs in order within budget", "weapon:11,chest:22,legs:23".equals(LivingGear.encode(kit)) && (bought.size() == 3) && bought.get(2).removed().equals(List.of(21)));
		final List<LivingGear.Change> ring = LivingGear.shop(gear("weapon:11"), WARRIOR, 15, 1000L, List.of(new LivingGear.Offer(PIECES.get(40), 1000L, true), new LivingGear.Offer(PIECES.get(40), 1000L, false)), GEAR_ITEMS);
		check("a shop's offer before a player's at the same price", (ring.size() == 1) && ring.get(0).shop());

		check("a small gain is not worth a trip", !LivingGear.good(gear("weapon:10"), LivingGear.Slot.WEAPON, weapon(16, "Sword+", 0, "SWORD", false, false, 21, 0, 1), WARRIOR, GEAR_ITEMS));
		check("a big gain is", LivingGear.good(gear("weapon:10"), LivingGear.Slot.WEAPON, PIECES.get(11), WARRIOR, GEAR_ITEMS));

		check("row text round trip", "weapon:11,chest:22,ring1:40,ring2:41".equals(LivingGear.encode(gear("ring2:41,weapon:11,chest:22,ring1:40"))));
		check("no row text means not converted yet", LivingGear.decode(null) == null);
		check("a damaged pair is skipped", "weapon:11".equals(LivingGear.encode(gear("weapon:11,hat:x,:5,bogus:3"))));
		check("gear behind its level", (LivingGear.behind(gear("weapon:11,chest:22"), 25, GEAR_ITEMS) == 1) && (LivingGear.behind(gear("weapon:13,chest:22"), 15, GEAR_ITEMS) == 0));
		check("tier follows the weapon grade", (LivingGear.tierFor(0, 10) == 0) && (LivingGear.tierFor(1, 10) == 2) && (LivingGear.tierFor(3, 10) == 6) && (LivingGear.tierFor(5, 10) == 8));
		check("starter items sort into slots", "weapon:10,chest:20,legs:21".equals(LivingGear.encode(LivingGear.assign(List.of(20, 10, 21, 99), GEAR_ITEMS))));

		final Random random = new Random(3);
		check("a sure drop always drops, an impossible one never", LivingGear.roll(Map.of(1, 1.0, 2, 0.0), 5, random).equals(List.of(1)) && LivingGear.roll(Map.of(1, 1.0), 0, random).isEmpty());

		final List<DropYield.Drop> drops = List.of(new DropYield.Drop(DropYield.ADENA, 100, 100, 10, 20), new DropYield.Drop(5, 100, 50, 1, 1), new DropYield.Drop(5, 50, 20, 1, 1));
		final Map<Integer, Double> chances = DropYield.chances(drops, List.of(new DropYield.Drop(6, 100, 30, 1, 1)), true, 10, 10, DropYield.Rates.plain(), plainItems());
		check("drop chances per item, merged and with spoils", (chances.size() == 2) && (Math.abs(chances.get(5) - (1 - (0.5 * 0.9))) < 1e-9) && (Math.abs(chances.get(6) - 0.3) < 1e-9));
	}

	private static DropYield.Items plainItems()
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

	private static final List<LivingGear.Offer> OFFERS = List.of( //
		new LivingGear.Offer(PIECES.get(11), 5000L, true), //
		new LivingGear.Offer(PIECES.get(13), 50_000L, false), //
		new LivingGear.Offer(PIECES.get(22), 8000L, true), //
		new LivingGear.Offer(PIECES.get(23), 6000L, false), //
		new LivingGear.Offer(PIECES.get(24), 20_000L, false), //
		new LivingGear.Offer(PIECES.get(30), 3000L, true), //
		new LivingGear.Offer(PIECES.get(40), 1000L, true), //
		new LivingGear.Offer(PIECES.get(41), 2000L, false), //
		new LivingGear.Offer(PIECES.get(50), 1500L, true));

	private static ColdLife.Context gearContext() throws Exception
	{
		return gearContext(Set.of());
	}

	/** @param notPlayer the weapons the gear filter now knows are not player gear */
	private static ColdLife.Context gearContext(Set<Integer> notPlayer) throws Exception
	{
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
			public boolean notPlayerWeapon(int itemId)
			{
				return notPlayer.contains(itemId);
			}
		};
		return new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, null, null, shop);
	}

	/** A dual wielder has the blacksmith make its dual: a sword from its bag, one bought, its own crystals then the stock's, and the fee. */
	private static void testDualSmithing() throws Exception
	{
		final ColdLife.Context base = storageContext(20, null);
		final LivingGear.Piece dual = weapon(61, "Sword of D*Sword of D", 1, "DUAL", false, true, 90, 40, 30_000);
		final LivingGear.Piece mammonDual = weapon(62, "Mammon Pair", 1, "DUAL", false, true, 95, 40, 30_000);
		final LivingGear.Fit dualFit = new LivingGear.Fit("LIGHT", Set.of("DUAL"), false, false, 0);
		final LivingGear.Smithing smithing = new LivingGear.Smithing(61, List.of(13, 13), Map.of(1458, 10L), 5000L, 0L, 0);
		final LivingGear.Smithing mammon = new LivingGear.Smithing(62, List.of(13, 13), Map.of(), 0L, 1000L, 1);
		final ColdLife.GearShop shop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return id -> (id == 61) ? dual : (id == 62) ? mammonDual : PIECES.get(id);
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return dualFit;
			}

			@Override
			public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
			{
				return List.of(new LivingGear.Offer(PIECES.get(13), 50_000L, true));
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

			@Override
			public List<LivingGear.Smithing> smithings()
			{
				return List.of(smithing, mammon);
			}
		};
		final ColdLife.Storage plain = base.storage();
		final long[] stock = {6L};
		final long[] betaStock = {-1L}; // Beta's own stock of the crystals, or -1 for the same as every town's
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
				return plain.warehouseLimit(bot);
			}

			@Override
			public String name(int itemId)
			{
				return plain.name(itemId);
			}

			@Override
			public int futureGearLevels()
			{
				return 0;
			}

			@Override
			public long stockFor(String town, int itemId)
			{
				return (itemId != 1458) ? 0L : ("Beta".equals(town) && (betaStock[0] >= 0L)) ? betaStock[0] : stock[0];
			}

			@Override
			public long stockPrice(int itemId)
			{
				return (itemId == 1458) ? 300L : 0L;
			}

			@Override
			public long buyStock(ColdBot bot, String town, int itemId, long count)
			{
				final long n = Math.min(count, stockFor(town, itemId));
				stock[0] -= n;
				bot.setAdena(bot.getAdena() - (n * 300L));
				bot.getItems().takeIn(itemId, n);
				return n;
			}
		};
		final ColdLife.Context context = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), shop, base.combat(), null, storage);
		final ZoneCatalog.Town alpha = context.catalog().town("Alpha");
		final ColdBot bot = bot(45, "Hunt", 500_000L, 10L, 2L, 5000);
		bot.setGear("weapon:10,chest:20,legs:21");
		bot.getItems().takeIn(13, 1L);
		bot.getItems().takeIn(1458, 4L);

		final ColdLife.SmithPlan plan = ColdLife.smithPlan(bot, alpha, context, smithing, true);
		check("one sword from its bag, one bought, its 4 crystals then 6 from the stock, and the fee (" + ((plan == null) ? "none" : plan.price()) + ")", (plan != null) && plan.fromBag().equals(List.of(13)) && (plan.bought().size() == 1) && plan.stock().equals(Map.of(1458, 6L)) && (plan.price() == (5000L + 50_000L + (6L * 300L))));
		final boolean[] strictDesk = {false};
		ColdLife.setSevenSigns(() -> signs(SevenSignsRules.PERIOD_COMPETITION, 0, 0, 0));
		ColdLife.setMammonDesk(new ColdLife.MammonDesk()
		{
			@Override
			public ZoneCatalog.Point blacksmith()
			{
				return new ZoneCatalog.Point(52000, 0, -5000);
			}

			@Override
			public ZoneCatalog.Point merchant()
			{
				return null;
			}

			@Override
			public boolean strict()
			{
				return strictDesk[0];
			}
		});
		try
		{
			check("a dual of Mammon's is neither made nor wished for before it holds his Ancient Adena", (ColdLife.smithPlan(bot, alpha, context, mammon, true) == null) && (ColdLife.smithPlan(bot, alpha, context, mammon, false) == null));
			bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 1000L);
			final ColdLife.SmithPlan atMammon = ColdLife.smithPlan(bot, alpha, context, mammon, true);
			check("with the Ancient Adena Mammon's exchange is open, the stamp at its 500,000 adena stand-in", (atMammon != null) && (atMammon.price() == (50_000L + 500_000L)));
			strictDesk[0] = true; // strict rules, no winner: he talks to nobody
			check("with strict rules and the wrong side Mammon's dual is closed to it", (ColdLife.smithPlan(bot, alpha, context, mammon, true) == null) && ColdLife.smithOffers(bot, alpha, context, dualFit, true).stream().noneMatch(o -> o.piece().itemId() == 62));
			strictDesk[0] = false;
			final long id = bot.getId();
			bot.setId(-id);
			check("a player's character on autopilot never has Mammon's dual made", ColdLife.smithPlan(bot, alpha, context, mammon, true) == null);
			bot.setId(id);
			bot.getItems().remove(SevenSignsRules.ANCIENT_ADENA, 1000L);
		}
		finally
		{
			ColdLife.setMammonDesk(null);
			ColdLife.setSevenSigns(null);
		}
		bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 1000L);
		check("with no Blacksmith of Mammon spawned his dual is closed", ColdLife.smithPlan(bot, alpha, context, mammon, true) == null);
		bot.getItems().remove(SevenSignsRules.ANCIENT_ADENA, 1000L);
		check("only the duals it can have made now are offered", ColdLife.smithOffers(bot, alpha, context, dualFit, true).stream().map(o -> o.piece().itemId()).toList().equals(List.of(61)));
		check("it keeps the sword and the crystals for the blacksmith", (ColdLife.keep(bot, context).getOrDefault(13, 0L) == 1L) && (ColdLife.keep(bot, context).getOrDefault(1458, 0L) == 4L));
		check("a bot that does not wield duals is offered none", ColdLife.smithOffers(bot, alpha, context, WARRIOR, true).isEmpty());

		final List<DecisionLog.Event> events = new ArrayList<>();
		final Map<LivingGear.Slot, Integer> gear = LivingGear.decode(bot.getGear());
		check("it has the dual made", ColdLife.smithDual(bot, alpha, context, gear, dualFit, 1_000_000L, events));
		check("and wears it; the swords and crystals are gone and its old weapon is in its bag", (LivingGear.decode(bot.getGear()).get(LivingGear.Slot.WEAPON) == 61) && (bot.getItems().held().getOrDefault(13, 0L) == 0L) && (bot.getItems().held().getOrDefault(1458, 0L) == 0L) && (bot.getItems().held().getOrDefault(10, 0L) == 1L));
		check("it paid the sword, the stock's crystals and the fee", (bot.getAdena() == (500_000L - 56_800L)) && (stock[0] == 0L));
		check("the log says the blacksmith made it", events.stream().anyMatch(e -> e.text().contains("blacksmith in Alpha make Sword of D*Sword of D")));

		final ColdBot short_ = bot(45, "Hunt", 500_000L, 10L, 2L, 5000);
		short_.setGear("weapon:10,chest:20,legs:21");
		check("with the stock out of crystals it waits", ColdLife.smithPlan(short_, alpha, context, smithing, true) == null);

		// Mammon open: a dual wielder keeps only the Ancient Adena of the Mammon dual it would have made, sells the rest, has it made, and the ledger shows it.
		final ColdBot rich = bot(45, "Hunt", 2_000_000L, 10L, 2L, 5000);
		rich.setTown("Alpha");
		rich.setGear("weapon:10,chest:20,legs:21");
		rich.getItems().takeIn(13, 1L);
		rich.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
		check("with no Blacksmith of Mammon spawned it keeps no Ancient Adena for his dual", ColdLife.keep(rich, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
		ColdLife.setSevenSigns(() -> signs(SevenSignsRules.PERIOD_COMPETITION, 0, 0, 0));
		ColdLife.setMammonDesk(new ColdLife.MammonDesk()
		{
			@Override
			public ZoneCatalog.Point blacksmith()
			{
				return new ZoneCatalog.Point(52000, 0, -5000);
			}

			@Override
			public ZoneCatalog.Point merchant()
			{
				return null;
			}

			@Override
			public boolean strict()
			{
				return false;
			}
		});
		try
		{
			check("it keeps the 1,000 Ancient Adena of the Mammon dual it would have made, not all 5,000", ColdLife.keep(rich, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 1000L);
			final ColdBot saving = bot(45, "Hunt", 2_000_000L, 10L, 2L, 5000);
			saving.setTown("Alpha");
			saving.setGear("weapon:10,chest:20,legs:21");
			saving.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 400L);
			check("short of his price it keeps all it has toward it (400)", ColdLife.keep(saving, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) >= 400L);
			final ColdBot poor = bot(45, "Hunt", 1_000L, 10L, 2L, 5000);
			poor.setTown("Alpha");
			poor.setGear("weapon:10,chest:20,legs:21");
			poor.setIncomeRate(1.0); // what it saves up for a wish stays far below the 550,000 adena of the swords, fee and stamp
			poor.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
			check("short on adena for the dual's swords, fee and stamp, it keeps no Ancient Adena for it", ColdLife.keep(poor, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
			poor.setIncomeRate(0.0); // no income figure yet (a hot bot that never hunted cold): the wish rule has no limit, the dual saving goes by its adena now
			check("with no income figure and short on adena now, it keeps no Ancient Adena for the dual", ColdLife.keep(poor, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
			poor.setIncomeRate(1_000_000_000.0); // what it saves up for a wished piece covers the dual's adena
			check("with an income figure that saves up for the dual's adena, it keeps the 1,000 Ancient Adena", ColdLife.keep(poor, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 1000L);
			// The town blacksmith's dual to be had now (crystals in stock) and the planner's cheaper pick: the sale comes before the visit makes it, so
			// the Ancient Adena of Mammon's stays kept until it is made. Made and worn, Mammon's dual (95 P.Atk over its 90, now with both swords to buy) is
			// still offered but no longer the planner's pick over it: no longer needed, they sell.
			final ColdBot cheaper = bot(45, "Hunt", 2_000_000L, 10L, 2L, 5000);
			cheaper.setTown("Alpha");
			cheaper.setGear("weapon:10,chest:20,legs:21");
			cheaper.getItems().takeIn(13, 1L);
			cheaper.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
			stock[0] = 10L;
			final long cheaperKeeps = ColdLife.keep(cheaper, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L);
			final boolean cheaperMade = ColdLife.smithDual(cheaper, alpha, context, LivingGear.decode(cheaper.getGear()), dualFit, Math.max(0L, 2_000_000L), new ArrayList<>());
			final long cheaperKeepsAfter = ColdLife.keep(cheaper, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L);
			final boolean mammonOffered = ColdLife.smithOffers(cheaper, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 62);
			check("the town dual makeable and the pick, it keeps the 1,000 Ancient Adena of Mammon's until it is made; made, it sells them (" + cheaperKeeps + ", " + cheaperKeepsAfter + ", made " + cheaper.getGear() + ")", cheaperMade && (LivingGear.decode(cheaper.getGear()).get(LivingGear.Slot.WEAPON) == 61) && (cheaperKeeps == 1000L) && mammonOffered && (cheaperKeepsAfter == 0L));
			stock[0] = 0L;
			// The town dual looks makeable at the sale, but its town visit never reaches the smith (shopGear does not run) and another bot buys the
			// crystals: it still holds Mammon's Ancient Adena, so its next visit has his dual made rather than leaving it with neither.
			final ColdBot skipped = bot(45, "Hunt", 2_000_000L, 10L, 2L, 5000);
			skipped.setTown("Alpha");
			skipped.setGear("weapon:10,chest:20,legs:21");
			skipped.getItems().takeIn(13, 1L);
			skipped.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
			stock[0] = 10L;
			final boolean skippedMakeable = ColdLife.smithOffers(skipped, alpha, context, dualFit, true).stream().anyMatch(o -> o.piece().itemId() == 61);
			final long skippedKeeps = ColdLife.keep(skipped, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L);
			skipped.getItems().remove(SevenSignsRules.ANCIENT_ADENA, 5000L - skippedKeeps); // the sale; no smithDual this visit
			stock[0] = 0L; // another bot bought the crystals
			final boolean skippedMammon = ColdLife.smithDual(skipped, alpha, context, LivingGear.decode(skipped.getGear()), dualFit, 2_000_000L, new ArrayList<>()) && (LivingGear.decode(skipped.getGear()).get(LivingGear.Slot.WEAPON) == 62);
			check("the town dual makeable at the sale but not made on that visit: it keeps the 1,000 Ancient Adena and has Mammon's made next (" + skippedKeeps + ")", skippedMakeable && (skippedKeeps == 1000L) && skippedMammon);
			// A town dual better than Mammon's: kept for Mammon's while it is not made; once it is made and worn, Mammon's is no upgrade and it sells.
			final LivingGear.Piece betterDual = weapon(63, "Sword of B*Sword of B", 1, "DUAL", false, true, 100, 40, 30_000);
			final LivingGear.Smithing betterSmithing = new LivingGear.Smithing(63, List.of(13, 13), Map.of(1458, 10L), 5000L, 0L, 0);
			final ColdLife.GearShop betterShop = new ColdLife.GearShop()
			{
				@Override
				public LivingGear.Items items()
				{
					return id -> (id == 63) ? betterDual : shop.items().piece(id);
				}

				@Override
				public LivingGear.Fit fit(int classId)
				{
					return dualFit;
				}

				@Override
				public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
				{
					return shop.offers(town);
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

				@Override
				public List<LivingGear.Smithing> smithings()
				{
					return List.of(betterSmithing, mammon);
				}
			};
			final ColdLife.Context betterContext = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), betterShop, base.combat(), null, storage);
			final ColdBot better = bot(45, "Hunt", 2_000_000L, 10L, 2L, 5000);
			better.setTown("Alpha");
			better.setGear("weapon:10,chest:20,legs:21");
			better.getItems().takeIn(13, 1L);
			better.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
			stock[0] = 10L;
			final long betterKeeps = ColdLife.keep(better, betterContext).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L);
			final boolean betterMade = ColdLife.smithDual(better, alpha, betterContext, LivingGear.decode(better.getGear()), dualFit, 2_000_000L, new ArrayList<>()) && (LivingGear.decode(better.getGear()).get(LivingGear.Slot.WEAPON) == 63);
			final long betterKeepsAfter = ColdLife.keep(better, betterContext).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L);
			stock[0] = 0L;
			check("a better town dual: Mammon's Ancient Adena kept until it is made, sold once it is worn (" + betterKeeps + ", " + betterKeepsAfter + ")", betterMade && (betterKeeps == 1000L) && (betterKeepsAfter == 0L));
			// The town blacksmith's crystals are out of stock (the stock's price stays, as in production, so it is still a wish): it is not the pick
			// over Mammon's, whose Ancient Adena is kept.
			final ColdBot outOfStock = bot(45, "Hunt", 2_000_000L, 10L, 2L, 5000);
			outOfStock.setTown("Alpha");
			outOfStock.setGear("weapon:10,chest:20,legs:21");
			outOfStock.getItems().takeIn(13, 1L);
			outOfStock.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
			check("with the town dual's crystals out of stock (still a wish at the stock's price), it keeps the 1,000 Ancient Adena of Mammon's", (ColdLife.smithPlan(outOfStock, alpha, context, smithing, false) != null) && (ColdLife.keep(outOfStock, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 1000L));
			// The wish agrees with the keep: out of stock, the town dual is not wished for, Mammon's is (smithDual could make only his).
			final List<Integer> wishedDuals = ColdLife.smithOffers(outOfStock, alpha, context, dualFit, false).stream().map(o -> o.piece().itemId()).toList();
			check("with the town dual's crystals out of stock, the wish offers Mammon's dual, not the town one (" + wishedDuals + ")", wishedDuals.equals(List.of(62)));
			// A town dual it already wishes for stays its wish while the crystals are out, so its order and reserve do not churn with the stock.
			final ColdBot wisher = bot(45, "Hunt", 10_000L, 10L, 2L, 5000);
			wisher.setTown("Alpha");
			wisher.setGear("weapon:10,chest:20,legs:21");
			wisher.setIncomeRate(1_000_000_000.0);
			wisher.getItems().takeIn(13, 1L);
			stock[0] = 10L;
			final String inStockKey = ColdLife.needsOf(wisher, alpha, context, 0L).gearErrand()[2];
			stock[0] = 0L;
			final String outOfStockKey = ColdLife.needsOf(wisher, alpha, context, 0L).gearErrand()[2];
			final boolean stillWished = ColdLife.smithOffers(wisher, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			check("a town dual wished while in stock stays wished out of stock (" + inStockKey + ", " + outOfStockKey + ")", "gear-61".equals(inStockKey) && "gear-61".equals(outOfStockKey) && stillWished && wisher.isWishedDual(61) && (wisher.getWishedDual(ColdLife.WISH_SAVE) == 61));
			// The wish is saved with the bot: reloaded while the crystals are still out, it still wishes for the town dual. A row from before the field has
			// no wished dual, so out of stock it is no new wish there.
			final ColdBot reloaded = bot(45, "Hunt", 10_000L, 10L, 2L, 5000);
			reloaded.setTown("Alpha");
			reloaded.setGear("weapon:10,chest:20,legs:21");
			reloaded.setIncomeRate(1_000_000_000.0);
			reloaded.getItems().takeIn(13, 1L);
			final String savedStats = wisher.getStatsJson();
			reloaded.setStatsJson(savedStats);
			final String reloadedKey = ColdLife.needsOf(reloaded, alpha, context, 0L).gearErrand()[2];
			final boolean reloadedWished = ColdLife.smithOffers(reloaded, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			final ColdBot olderRow = bot(45, "Hunt", 10_000L, 10L, 2L, 5000);
			olderRow.setTown("Alpha");
			olderRow.setGear("weapon:10,chest:20,legs:21");
			olderRow.getItems().takeIn(13, 1L);
			olderRow.setStatsJson(savedStats.replaceAll(",\"wishedDuals\":\\{[^}]*\\}", ""));
			final boolean olderWished = ColdLife.smithOffers(olderRow, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			check("the wished town dual is saved: reloaded out of stock it stays wished, a row without it does not wish it (" + reloadedKey + ", " + savedStats + ")", savedStats.contains("\"wishedDuals\":{\"save\":61}") && "gear-61".equals(reloadedKey) && reloadedWished && reloaded.isWishedDual(61) && !olderWished && !olderRow.isWishedDual(61));
			// The wish moves on (a better dual worn, so the town one is no upgrade): the note clears, and out of stock the town dual is no wish again.
			reloaded.setGear("weapon:62,chest:20,legs:21");
			final boolean stillNotedOnlyWorn = reloaded.isWishedDual(61); // 62 worn, not 61: only the next look clears it
			final String movedKey = ColdLife.needsOf(reloaded, alpha, context, 0L).gearErrand()[2];
			final boolean movedWished = ColdLife.smithOffers(reloaded, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			check("the wish moved on from the town dual: its note clears and out of stock it is no wish (" + movedKey + ")", stillNotedOnlyWorn && !"gear-61".equals(movedKey) && !reloaded.isWishedDual(61) && !movedWished && !reloaded.getStatsJson().contains("wishedDuals"));
			// The wished dual worn (made, or worn hot): no wish any more.
			wisher.setGear("weapon:61,chest:20,legs:21");
			check("a wished town dual it wears is no wish any more", !wisher.isWishedDual(61) && !wisher.getStatsJson().contains("wishedDuals"));
			// The out-of-stock pass is bounded by its gear horizon (GEAR_HORIZON_MAX here: no combat model), counted in the time between cold looks
			// (each gap at most twice GEAR_WISH_REFRESH_MS), ended when a look in its town finds it in stock, saved with the note, and past the horizon every
			// kind drops the dual until the stock is back.
			final long hourMs = 3_600_000L;
			final long capMs = 2L * ColdLife.GEAR_WISH_REFRESH_MS;
			final long horizonMs = (long) (ColdLife.GEAR_HORIZON_MAX * hourMs);
			final ColdBot waiter = bot(45, "Hunt", 10_000L, 10L, 2L, 5000);
			waiter.setTown("Alpha");
			waiter.setGear("weapon:10,chest:20,legs:21");
			waiter.setIncomeRate(1_000_000_000.0);
			waiter.getItems().takeIn(13, 1L);
			stock[0] = 10L;
			final boolean waiterWished = "gear-61".equals(ColdLife.needsOf(waiter, alpha, context, 0L).gearErrand()[2]) && (waiter.getDualWait(61) == null);
			waiter.setWishedDual(ColdLife.WISH_ORDER, 61); // as wishFor notes it (the errand look below leaves the order note alone)
			stock[0] = 0L;
			final long firstOut = LivingClock.now();
			ColdLife.smithOffers(waiter, alpha, context, dualFit, false);
			final ColdBot.DualWait firstWait = waiter.getDualWait(61);
			check("the first look out of stock starts the wished dual's wait in its town (" + firstWait + ")", (context.combat() == null) && waiterWished && (firstWait != null) && "Alpha".equals(firstWait.town()) && (firstWait.waitedMs() == 0L) && (firstWait.lastLookMs() >= firstOut));
			// Within the horizon (waited all but a minute of it, last looked just now): the note and its wait stand.
			waiter.setDualWait(61, new ColdBot.DualWait("Alpha", horizonMs - 60_000L, LivingClock.now()));
			final String withinKey = ColdLife.needsOf(waiter, alpha, context, 0L).gearErrand()[2];
			final boolean withinWished = ColdLife.smithOffers(waiter, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			final long withinWaited = (waiter.getDualWait(61) == null) ? -1L : waiter.getDualWait(61).waitedMs();
			check("out of stock within its gear horizon, the dual stays wished (save and order) and keeps its wait (" + withinKey + ", " + withinWaited + ")", "gear-61".equals(withinKey) && withinWished && (withinWaited >= (horizonMs - 60_000L)) && (withinWaited < horizonMs) && (waiter.getWishedDual(ColdLife.WISH_SAVE) == 61) && (waiter.getWishedDual(ColdLife.WISH_ORDER) == 61));
			// A long gap since the last look (a server restart, or a day spent hot, where no cold look runs) adds two refresh gaps at most: with
			// a wall-clock start this wait would be past the horizon and the dual dropped at once.
			final long gapLook = LivingClock.now();
			waiter.setDualWait(61, new ColdBot.DualWait("Alpha", 0L, gapLook - horizonMs - (100L * hourMs)));
			final boolean gapWished = ColdLife.smithOffers(waiter, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			final ColdBot.DualWait gapWait = waiter.getDualWait(61);
			check("a gap of 300 hours since the last cold look adds at most two refresh gaps (" + gapWait + ")", gapWished && waiter.isWishedDual(61) && (gapWait != null) && (gapWait.waitedMs() == capMs) && (gapWait.lastLookMs() >= gapLook));
			// refreshWish looks once 20 minutes or more have passed, so real gaps run just over 20 minutes: gaps of 40 minutes count in full and the
			// horizon is reached in about horizon/40 minutes of looks, not twice as many.
			final long fortyMs = 40L * 60_000L;
			final ColdBot gapper = bot(45, "Hunt", 10_000L, 10L, 2L, 5000);
			gapper.setTown("Alpha");
			gapper.setGear("weapon:10,chest:20,legs:21");
			gapper.getItems().takeIn(13, 1L);
			gapper.setWishedDual(ColdLife.WISH_SAVE, 61);
			int fortyLooks = 0;
			while (gapper.isWishedDual(61) && (fortyLooks < 5000))
			{
				final ColdBot.DualWait held = gapper.getDualWait(61);
				if (held != null)
				{
					gapper.setDualWait(61, new ColdBot.DualWait(held.town(), held.waitedMs(), LivingClock.now() - fortyMs)); // its last look was 40 minutes ago
				}
				ColdLife.smithOffers(gapper, alpha, context, dualFit, false);
				fortyLooks++;
			}
			final long fortyGaps = horizonMs / fortyMs;
			check("looks 40 minutes apart reach the horizon in about horizon/40 looks (" + fortyLooks + " looks, " + fortyGaps + " gaps)", !gapper.isWishedDual(61) && (fortyLooks >= fortyGaps) && (fortyLooks <= (fortyGaps + 2)));
			// A look where no shop or crafter offers a sword for it (no plan) says nothing of the stock: the wait stands as it is, no time added and
			// not ended, so the next look out of stock adds to it instead of starting it anew.
			final ColdLife.GearShop noSwords = new ColdLife.GearShop()
			{
				@Override
				public LivingGear.Items items()
				{
					return shop.items();
				}

				@Override
				public LivingGear.Fit fit(int classId)
				{
					return dualFit;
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

				@Override
				public List<LivingGear.Smithing> smithings()
				{
					return shop.smithings();
				}
			};
			final ColdLife.Context noSwordsContext = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), noSwords, base.combat(), null, storage);
			final ColdBot planless = bot(45, "Hunt", 10_000L, 10L, 2L, 5000);
			planless.setTown("Alpha");
			planless.setGear("weapon:10,chest:20,legs:21");
			planless.getItems().takeIn(13, 1L);
			planless.setWishedDual(ColdLife.WISH_SAVE, 61);
			final ColdBot.DualWait planlessWait = new ColdBot.DualWait("Alpha", 5L * hourMs, LivingClock.now() - (10L * 60_000L));
			planless.setDualWait(61, planlessWait);
			final boolean planlessNone = ColdLife.smithPlan(planless, alpha, noSwordsContext, smithing, false) == null;
			ColdLife.smithOffers(planless, alpha, noSwordsContext, dualFit, false);
			final ColdBot.DualWait afterNoPlan = planless.getDualWait(61);
			ColdLife.smithOffers(planless, alpha, context, dualFit, false);
			final ColdBot.DualWait afterNextOut = planless.getDualWait(61);
			check("a look with no plan leaves the wait as it is, and the next look out of stock adds to it (" + afterNoPlan + ", " + afterNextOut + ")", planlessNone && planlessWait.equals(afterNoPlan) && planless.isWishedDual(61) && (afterNextOut != null) && (afterNextOut.waitedMs() >= ((5L * hourMs) + (10L * 60_000L))));
			// No plan across looks: the dual is no longer on offer, so the next full gear look (gearErrand) names no dual and it drops out of the
			// wish, its wait with it.
			ColdLife.smithOffers(planless, alpha, noSwordsContext, dualFit, false);
			final boolean planlessStillWished = planless.isWishedDual(61) && (planless.getDualWait(61) != null);
			final String planlessKey = ColdLife.needsOf(planless, alpha, noSwordsContext, 0L).gearErrand()[2];
			check("a wished dual with no plan across looks drops out of the wish and its wait at the next full gear look (" + planlessKey + ", " + planless.getStatsJson() + ")", planlessStillWished && !"gear-61".equals(planlessKey) && !planless.isWishedDual(61) && (planless.getDualWait(61) == null) && !planless.getStatsJson().contains("dualWaits"));
			// Steady looks every 10 minutes count in full and reach the horizon: the next look drops it.
			final long steadyStart = LivingClock.now() - horizonMs - (20L * 60_000L);
			waiter.setDualWait(61, null);
			long steadyWaited = -1L;
			for (long t = steadyStart; t <= (steadyStart + horizonMs + (10L * 60_000L)); t += 10L * 60_000L)
			{
				steadyWaited = waiter.waitOutOfStock(61, "Alpha", t, capMs);
			}
			final boolean steadyNoted = waiter.isWishedDual(61);
			final String steadyStats = waiter.getStatsJson();
			final boolean steadyOffered = ColdLife.smithOffers(waiter, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			check("steady looks 10 minutes apart add up to the horizon, and the next look drops the dual (" + steadyWaited + ")", (steadyWaited == (horizonMs + (10L * 60_000L))) && steadyNoted && !steadyOffered && !waiter.isWishedDual(61) && (waiter.getDualWait(61) == null));
			// Saved and reloaded, the wait stands; a row from before it (with the old start time, or nothing) starts the wait again on its next look.
			final ColdBot saver = bot(45, "Hunt", 10_000L, 10L, 2L, 5000);
			saver.setWishedDual(ColdLife.WISH_SAVE, 61);
			saver.setDualWait(61, new ColdBot.DualWait("Alpha", 5L * hourMs, 1234L));
			final String saverStats = saver.getStatsJson();
			final ColdBot saverReloaded = bot(45, "Hunt", 10_000L, 10L, 2L, 5000);
			saverReloaded.setStatsJson(saverStats);
			final ColdBot saverOlder = bot(45, "Hunt", 10_000L, 10L, 2L, 5000);
			saverOlder.setStatsJson(saverStats.replaceAll(",\"dualWaits\":\\{.*?\\}\\}", ",\"dualOutSince\":{\"61\":1234}"));
			check("the wait is saved with the note and reloaded; an older row with only a start time has none (" + saverStats + ")", saverStats.contains("\"dualWaits\":{\"61\":{\"town\":\"Alpha\",\"waited\":" + (5L * hourMs) + ",\"at\":1234}}") && new ColdBot.DualWait("Alpha", 5L * hourMs, 1234L).equals(saverReloaded.getDualWait(61)) && saverReloaded.isWishedDual(61) && saverOlder.isWishedDual(61) && (saverOlder.getDualWait(61) == null) && !steadyStats.contains("dualOutSince"));
			// The stock comes back in its town: the wait ends; out again, it starts from nothing.
			waiter.setWishedDual(ColdLife.WISH_SAVE, 61);
			waiter.setDualWait(61, new ColdBot.DualWait("Alpha", 50L * hourMs, LivingClock.now()));
			stock[0] = 10L;
			ColdLife.smithOffers(waiter, alpha, context, dualFit, false);
			final ColdBot.DualWait restocked = waiter.getDualWait(61);
			stock[0] = 0L;
			ColdLife.smithOffers(waiter, alpha, context, dualFit, false);
			check("back in stock in its town the wait ends, and out again it starts anew (" + restocked + ", " + waiter.getDualWait(61) + ")", (restocked == null) && (waiter.getDualWait(61) != null) && (waiter.getDualWait(61).waitedMs() == 0L));
			// A look that does not find it out of stock in its town for another reason (no upgrade: a better dual worn) ends the wait too, so it does not
			// freeze there and fire on the first look out of stock after.
			waiter.setDualWait(61, new ColdBot.DualWait("Alpha", horizonMs - (5L * 60_000L), LivingClock.now() - (10L * 60_000L)));
			waiter.setGear("weapon:62,chest:20,legs:21");
			ColdLife.smithOffers(waiter, alpha, context, dualFit, false);
			final ColdBot.DualWait noUpgrade = waiter.getDualWait(61);
			waiter.setGear("weapon:10,chest:20,legs:21");
			final boolean backUpgrade = ColdLife.smithOffers(waiter, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			check("a wished dual that is no upgrade on a look ends its wait; an upgrade again, it waits anew (" + noUpgrade + ", " + waiter.getDualWait(61) + ")", (noUpgrade == null) && waiter.isWishedDual(61) && backUpgrade && (waiter.getDualWait(61) != null) && (waiter.getDualWait(61).waitedMs() == 0L));
			// Stock is a town's: a look in another town that has it leaves the wait alone; one there without it adds to it and takes it over, and then a
			// look there with stock ends it.
			final ZoneCatalog.Town beta = context.catalog().town("Beta");
			waiter.setDualWait(61, new ColdBot.DualWait("Alpha", 10L * hourMs, LivingClock.now() - (5L * 60_000L)));
			betaStock[0] = 10L;
			ColdLife.smithOffers(waiter, beta, context, dualFit, false);
			final ColdBot.DualWait afterBetaStocked = waiter.getDualWait(61);
			ColdLife.smithOffers(waiter, alpha, context, dualFit, false);
			final ColdBot.DualWait afterAlpha = waiter.getDualWait(61);
			betaStock[0] = 0L;
			ColdLife.smithOffers(waiter, beta, context, dualFit, false);
			final ColdBot.DualWait afterBetaOut = waiter.getDualWait(61);
			betaStock[0] = 10L;
			ColdLife.smithOffers(waiter, beta, context, dualFit, false);
			final ColdBot.DualWait afterBetaBack = waiter.getDualWait(61);
			betaStock[0] = -1L;
			check("a look in a town with stock leaves another town's wait; out there it adds and takes it over, and back in stock there it ends (" + afterBetaStocked + ", " + afterAlpha + ", " + afterBetaOut + ", " + afterBetaBack + ")", (beta != null) && (afterBetaStocked != null) && "Alpha".equals(afterBetaStocked.town()) && (afterBetaStocked.waitedMs() == (10L * hourMs)) && (afterAlpha != null) && "Alpha".equals(afterAlpha.town()) && (afterAlpha.waitedMs() >= ((10L * hourMs) + (5L * 60_000L))) && (afterBetaOut != null) && "Beta".equals(afterBetaOut.town()) && (afterBetaOut.waitedMs() >= afterAlpha.waitedMs()) && (afterBetaBack == null) && waiter.isWishedDual(61));
			// Past the horizon: every kind drops it (save, order, grade), it is no wish, and the save errand moves on.
			waiter.setWishedDual(ColdLife.WISH_ORDER, 61);
			waiter.setWishedDual(ColdLife.WISH_GRADE, 61); // as nextGradeWish notes it near the next grade
			waiter.setDualWait(61, new ColdBot.DualWait("Alpha", horizonMs - 60_000L, LivingClock.now() - (2L * 60_000L)));
			final boolean pastOffered = ColdLife.smithOffers(waiter, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			check("out of stock past its gear horizon, one look drops the dual from every kind of wish (save, order, grade) and its wait", !pastOffered && (waiter.getWishedDual(ColdLife.WISH_SAVE) == 0) && (waiter.getWishedDual(ColdLife.WISH_ORDER) == 0) && (waiter.getWishedDual(ColdLife.WISH_GRADE) == 0) && (waiter.getDualWait(61) == null));
			final String pastKey = ColdLife.needsOf(waiter, alpha, context, 0L).gearErrand()[2];
			final boolean pastWished = ColdLife.smithOffers(waiter, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			check("dropped and still out of stock, the wish moves on and it is no new wish (" + pastKey + ", " + waiter.getStatsJson() + ")", !"gear-61".equals(pastKey) && !pastWished && !waiter.isWishedDual(61) && (waiter.getWishedDual(ColdLife.WISH_SAVE) == 0) && (waiter.getWishedDual(ColdLife.WISH_ORDER) == 0) && (waiter.getWishedDual(ColdLife.WISH_GRADE) == 0) && (waiter.getDualWait(61) == null) && !waiter.getStatsJson().contains("wishedDuals") && !waiter.getStatsJson().contains("dualWaits"));
			// Back in stock, it can be a wish again.
			stock[0] = 10L;
			final String backKey = ColdLife.needsOf(waiter, alpha, context, 0L).gearErrand()[2];
			stock[0] = 0L;
			check("a dropped dual back in stock can be wished again (" + backKey + ")", "gear-61".equals(backKey) && waiter.isWishedDual(61));
			// A real horizon (the zone model's experience an hour to the next grade, not the 200-hour cap) bounds the wait.
			final ZoneCombat horizonModel = ZoneCombat.parse(new java.io.StringReader(String.join("\n", "CURVE\tpatk_melee\t38\t112\t190\t236\t305\t342", "CURVE\tpatk_bow\t64\t191\t323\t400\t570\t581", "CURVE\tmatk_mage\t31\t79\t122\t145\t167\t193", "CURVE\tpdef_tank\t170\t400\t519\t666\t724\t885", "CURVE\tpdef_melee\t80\t238\t316\t428\t468\t572", "CURVE\tpdef_light\t116\t176\t245\t378\t395\t446", "CURVE\tpdef_robe\t91\t134\t191\t293\t328\t363", "CURVE\tmdef_heavy\t98\t168\t224\t276\t333\t333", "CURVE\tmdef_light\t98\t168\t224\t276\t346\t346", "CURVE\tmdef_robe\t98\t168\t224\t276\t333\t333", "ZONE\tNear Woods\t35\t45\t42\t1200\t180\t120\t400\t250\t30\t4\t100\t3940")), ZoneCombat.Params.defaults());
			final long horizonExp = 1_000_000L; // experience to each next level: the next grade (level 52) is some hours of hunting away
			horizonModel.setExpModel(level -> horizonExp, 1.0);
			final ColdLife.Context horizonContext = new ColdLife.Context(context.catalog(), context.supply(), context.travel(), context.priceBook(), context.occupancy(), context.random(), context.risk(), level -> horizonExp, context.classQuestMs(), context.skills(), context.gear(), horizonModel, null, storage);
			final ColdBot timed = bot(45, "Near Woods", 10_000L, 10L, 2L, 5000);
			timed.setTown("Alpha");
			timed.setGear("weapon:10,chest:20,legs:21");
			timed.getItems().takeIn(13, 1L);
			timed.setWishedDual(ColdLife.WISH_SAVE, 61);
			final double timedHours = ColdLife.gearHorizon(timed, horizonContext);
			final long timedMs = (long) (timedHours * hourMs);
			timed.setDualWait(61, new ColdBot.DualWait("Alpha", timedMs - (3L * 60_000L), LivingClock.now() - (60_000L)));
			final boolean timedWithin = ColdLife.smithOffers(timed, alpha, horizonContext, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61) && timed.isWishedDual(61);
			timed.setDualWait(61, new ColdBot.DualWait("Alpha", timedMs - 60_000L, LivingClock.now() - (2L * 60_000L)));
			final boolean timedPast = !ColdLife.smithOffers(timed, alpha, horizonContext, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61) && !timed.isWishedDual(61);
			check("a computed gear horizon (" + timedHours + " hours, under the cap) bounds the wait: just under it stays wished, just over it drops", (timedHours > ColdLife.GEAR_HORIZON_MIN) && (timedHours < ColdLife.GEAR_HORIZON_MAX) && timedWithin && timedPast);
			// Crystals in stock, but the town dual is beyond what it can pay on this visit (its income would save up for it): it is not made now, so the
			// Ancient Adena of Mammon's stays kept (by its reach every bot would sell it, and the first to buy the crystals would leave the rest with neither).
			final ColdBot shortNow = bot(45, "Hunt", 10_000L, 10L, 2L, 5000);
			shortNow.setTown("Alpha");
			shortNow.setGear("weapon:10,chest:20,legs:21");
			shortNow.setIncomeRate(1_000_000_000.0);
			shortNow.getItems().takeIn(13, 1L);
			shortNow.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
			stock[0] = 10L;
			final boolean townWished = ColdLife.smithOffers(shortNow, alpha, context, dualFit, false).stream().anyMatch(o -> o.piece().itemId() == 61);
			final long shortKeeps = ColdLife.keep(shortNow, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L);
			stock[0] = 0L;
			check("crystals in stock but the town dual beyond its adena now, it keeps the 1,000 Ancient Adena of Mammon's (" + shortKeeps + ")", townWished && (shortKeeps == 1000L));
			// Crystals in stock and adena enough, but no town sells the swords: a bot crafter makes them, to order. The town dual is not made on this
			// visit, so the Ancient Adena of Mammon's stays kept.
			final ColdLife.GearShop orderShop = new ColdLife.GearShop()
			{
				@Override
				public LivingGear.Items items()
				{
					return shop.items();
				}

				@Override
				public LivingGear.Fit fit(int classId)
				{
					return dualFit;
				}

				@Override
				public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
				{
					return List.of(); // no town sells the swords
				}

				@Override
				public List<LivingGear.Offer> wishable(ZoneCatalog.Town town)
				{
					return List.of(new LivingGear.Offer(PIECES.get(13), 50_000L, false)); // a bot crafter makes them, to order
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

				@Override
				public List<LivingGear.Smithing> smithings()
				{
					return List.of(smithing, mammon);
				}
			};
			final ColdLife.Context orderContext = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), orderShop, base.combat(), null, storage);
			final ColdBot toOrder = bot(45, "Hunt", 2_000_000L, 10L, 2L, 5000);
			toOrder.setTown("Alpha");
			toOrder.setGear("weapon:10,chest:20,legs:21");
			toOrder.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
			stock[0] = 10L;
			final ColdLife.SmithPlan ordered = ColdLife.smithPlan(toOrder, alpha, orderContext, smithing, false);
			final long orderKeeps = ColdLife.keep(toOrder, orderContext).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L);
			stock[0] = 0L;
			check("crystals in stock and adena enough but a sword to order, it keeps the 1,000 Ancient Adena of Mammon's (" + orderKeeps + ")", (ordered != null) && (ordered.toOrder().size() == 2) && (ordered.price() <= 2_000_000L) && (orderKeeps == 1000L));
			final long[] before = EconomyLedger.get().moves("Mammon", 2L * 3_600_000L, LivingClock.now()).get(EconomyLedger.Move.MAMMON_DUAL);
			final List<DecisionLog.Event> richLog = new ArrayList<>();
			check("it has Mammon make his dual", ColdLife.smithDual(rich, alpha, context, LivingGear.decode(rich.getGear()), dualFit, 2_000_000L, richLog) && (LivingGear.decode(rich.getGear()).get(LivingGear.Slot.WEAPON) == 62));
			final long[] after = EconomyLedger.get().moves("Mammon", 2L * 3_600_000L, LivingClock.now()).get(EconomyLedger.Move.MAMMON_DUAL);
			check("the Mammon dual is in the ledger at Mammon, once, and 1,000 Ancient Adena are spent", (after != null) && (after[0] == (((before == null) ? 0L : before[0]) + 1L)) && (rich.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 4000L) && richLog.stream().anyMatch(e -> e.text().contains("Blacksmith of Mammon in Alpha make Mammon Pair")));
			check("wearing it, it keeps no Ancient Adena for another dual", ColdLife.keep(rich, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
		}
		finally
		{
			ColdLife.setMammonDesk(null);
			ColdLife.setSevenSigns(null);
		}
	}

	/**
	 * A dual wielder whose Mammon dual's swords only a bot crafter makes (no town sells them): it keeps the dual's Ancient Adena through a town visit (no
	 * deadlock: the wish orders the swords only once it holds it) and the wish orders a sword from the crafters.
	 */
	private static void testMammonDualOrderedSwords() throws Exception
	{
		final LivingGear.Piece mammonDual = weapon(62, "Mammon Pair", 1, "DUAL", false, true, 95, 40, 30_000);
		final LivingGear.Fit dualFit = new LivingGear.Fit("LIGHT", Set.of("DUAL"), false, false, 0);
		final LivingGear.Smithing mammon = new LivingGear.Smithing(62, List.of(13, 13), Map.of(), 0L, 1000L, 1);
		final ColdLife.Context base = storageContext(20, null);
		final ColdLife.GearShop shop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return id -> (id == 62) ? mammonDual : PIECES.get(id);
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return dualFit;
			}

			@Override
			public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
			{
				return List.of(); // no town sells the swords
			}

			@Override
			public List<LivingGear.Offer> wishable(ZoneCatalog.Town town)
			{
				return List.of(new LivingGear.Offer(PIECES.get(13), 50_000L, false)); // a bot crafter makes them, to order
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

			@Override
			public List<LivingGear.Smithing> smithings()
			{
				return List.of(mammon);
			}
		};
		final ColdLife.Workshop plain = orderWorkshop(new GearOrders.Order[1], new GearCrafting.Recipe(RECIPE, 13, 1, Map.of(IRON_ORE, 30), 1, 20));
		final List<Integer> wished = new ArrayList<>();
		final ColdLife.Workshop crafters = new ColdLife.Workshop()
		{
			@Override
			public ShotCrafting.Prices prices()
			{
				return plain.prices();
			}

			@Override
			public Map<Integer, Double> wanted()
			{
				return plain.wanted();
			}

			@Override
			public long onSale(String town, int shotItemId)
			{
				return plain.onSale(town, shotItemId);
			}

			@Override
			public String recipeTown(int recipeItemId, String preferred)
			{
				return plain.recipeTown(recipeItemId, preferred);
			}

			@Override
			public long recipePrice(int recipeItemId)
			{
				return plain.recipePrice(recipeItemId);
			}

			@Override
			public boolean buyRecipe(String town, int recipeItemId, long price)
			{
				return plain.buyRecipe(town, recipeItemId, price);
			}

			@Override
			public void list(String town, long owner, int shotItemId, long count)
			{
				plain.list(town, owner, shotItemId, count);
			}

			@Override
			public long craftMs()
			{
				return plain.craftMs();
			}

			@Override
			public double hoursOfStock()
			{
				return plain.hoursOfStock();
			}

			@Override
			public long maxCrafts()
			{
				return plain.maxCrafts();
			}

			@Override
			public int shotFor(ColdBot bot)
			{
				return plain.shotFor(bot);
			}

			@Override
			public long shotPrice(String town, int shotItemId)
			{
				return plain.shotPrice(town, shotItemId);
			}

			@Override
			public long buyBack(int shotItemId, long count)
			{
				return plain.buyBack(shotItemId, count);
			}

			@Override
			public boolean buyShots(String town, int shotItemId, long count, long unitPrice)
			{
				return plain.buyShots(town, shotItemId, count, unitPrice);
			}

			@Override
			public GearCrafting.Params gearParams()
			{
				return new GearCrafting.Params(0L, 0.5, 45.0, 120_000L, 1_200_000L, 0.6, 0.8, 21_600_000L, 86_400_000L);
			}

			@Override
			public void gearWish(long botId, int botLevel, int productId, long budget, long now)
			{
				wished.add(productId);
			}
		};
		final ColdLife.Context context = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), shop, base.combat(), crafters, base.storage());
		final ZoneCatalog.Town alpha = context.catalog().town("Alpha");
		ColdLife.setSevenSigns(() -> signs(SevenSignsRules.PERIOD_COMPETITION, 0, 0, 0));
		ColdLife.setMammonDesk(new ColdLife.MammonDesk()
		{
			@Override
			public ZoneCatalog.Point blacksmith()
			{
				return new ZoneCatalog.Point(52000, 0, -5000);
			}

			@Override
			public ZoneCatalog.Point merchant()
			{
				return null;
			}

			@Override
			public boolean strict()
			{
				return false;
			}
		});
		try
		{
			final ColdBot bot = bot(45, "Hunt", 2_000_000L, 10L, 2L, 5000);
			bot.setId(401L);
			bot.setTown("Alpha");
			bot.setGear("weapon:10,chest:20,legs:21");
			bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
			check("swords only a crafter makes: no dual can be made on this visit", ColdLife.smithOffers(bot, alpha, context, dualFit, true).isEmpty());
			check("swords only a crafter makes: it keeps the 1,000 Ancient Adena of the Mammon dual", ColdLife.keep(bot, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 1000L);
			bot.setX(0);
			bot.setY(0);
			bot.setZ(0);
			bot.setActivity(ColdLife.IN_TOWN);
			bot.setLeg(TravelLeg.stay(new ZoneCatalog.Point(0, 0, 0), 0L, 0L));
			final List<DecisionLog.Event> log = new ArrayList<>();
			runUntil(bot, 1L, context, log, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
			check("swords only a crafter makes: the visit sold the rest of its Ancient Adena and kept the dual's (" + bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) + ")", bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 1000L);
			check("swords only a crafter makes: the wish ordered a sword of the dual from the crafters (" + wished + ")", wished.contains(13));
		}
		finally
		{
			ColdLife.setMammonDesk(null);
			ColdLife.setSevenSigns(null);
		}
	}

	/** The gear rules (gearing design Fix 5 and 6): one shopping list, weapon, armor, jewelry, grade floor, lag cap, resale, horizon, jewelry gate, armor by role. */
	private static void testGearRulesBasket()
	{
		final Map<Integer, LivingGear.Piece> p = new HashMap<>();
		// no grade
		p.put(1, new LivingGear.Piece(1, "Sword 1", LivingGear.Kind.WEAPON, 0, "SWORD", false, false, false, 20, 10, 0, 0, 50L));
		p.put(2, new LivingGear.Piece(2, "Sword 2", LivingGear.Kind.WEAPON, 0, "SWORD", false, false, false, 30, 15, 0, 0, 1000L));
		p.put(3, new LivingGear.Piece(3, "Sword 3", LivingGear.Kind.WEAPON, 0, "SWORD", false, false, false, 40, 20, 0, 0, 3000L));
		p.put(10, new LivingGear.Piece(10, "Tunic 1", LivingGear.Kind.CHEST, 0, "HEAVY", false, false, false, 0, 0, 20, 0, 100L));
		p.put(11, new LivingGear.Piece(11, "Tunic 2", LivingGear.Kind.CHEST, 0, "HEAVY", false, false, false, 0, 0, 30, 0, 1000L));
		p.put(12, new LivingGear.Piece(12, "Tunic 3", LivingGear.Kind.CHEST, 0, "HEAVY", false, false, false, 0, 0, 40, 0, 3000L));
		p.put(20, new LivingGear.Piece(20, "Ring 1", LivingGear.Kind.RING, 0, "NONE", false, false, false, 0, 0, 0, 5, 50L));
		p.put(21, new LivingGear.Piece(21, "Ring 2", LivingGear.Kind.RING, 0, "NONE", false, false, false, 0, 0, 0, 8, 500L));
		// D grade
		p.put(30, new LivingGear.Piece(30, "D Sword", LivingGear.Kind.WEAPON, 1, "SWORD", false, false, false, 60, 30, 0, 0, 10_000L));
		p.put(31, new LivingGear.Piece(31, "D Heavy", LivingGear.Kind.CHEST, 1, "HEAVY", false, false, false, 0, 0, 60, 0, 10_000L));
		p.put(32, new LivingGear.Piece(32, "D Light", LivingGear.Kind.CHEST, 1, "LIGHT", false, false, false, 0, 0, 45, 0, 10_000L));
		p.put(33, new LivingGear.Piece(33, "D Heavy Legs", LivingGear.Kind.LEGS, 1, "HEAVY", false, false, false, 0, 0, 40, 0, 5000L));
		p.put(34, new LivingGear.Piece(34, "D Light Legs", LivingGear.Kind.LEGS, 1, "LIGHT", false, false, false, 0, 0, 30, 0, 5000L));
		p.put(35, new LivingGear.Piece(35, "D Heavy Plain", LivingGear.Kind.CHEST, 1, "HEAVY", false, false, false, 0, 0, 62, 0, 9000L));
		final LivingGear.Items items = p::get;
		final LivingGear.Fit fighter = new LivingGear.Fit("HEAVY", Set.of("SWORD"), false, true, 1);
		final GearRules.Wearer heavy = new GearRules.Wearer(GearRules.Role.HEAVY, false);
		final GearRules.Params rules = GearRules.Params.defaults();
		final GearRules.Resale resale = id -> p.get(id).sellPrice();
		final List<LivingGear.Offer> ng = List.of(new LivingGear.Offer(p.get(1), 100L, true), new LivingGear.Offer(p.get(2), 2000L, true), new LivingGear.Offer(p.get(3), 6000L, true), new LivingGear.Offer(p.get(10), 200L, true), new LivingGear.Offer(p.get(11), 2000L, true), new LivingGear.Offer(p.get(20), 100L, true), new LivingGear.Offer(p.get(21), 1000L, true));

		// Cycle 1: weapon, armor and jewelry in one go, the best it can afford of each, weapon first.
		final Map<LivingGear.Slot, Integer> bare = new java.util.EnumMap<>(LivingGear.Slot.class);
		final List<LivingGear.Change> first = GearRules.basket(bare, fighter, heavy, 8, 2500L, ng, items, Set.of(), rules, GearRules.NO_TABLE, resale);
		check("cycle 1 buys weapon, then armor, then the first ring", (first.size() >= 3) && (first.get(0).piece().itemId() == 2) && (first.get(1).piece().itemId() == 10) && (first.get(2).piece().itemId() == 20));

		// Resale: the step costs its price less what the old piece sells for, so 4,500 buys Sword 3 (6,000) over Sword 2 (sells 1,000)... and the bot skips steps.
		final Map<LivingGear.Slot, Integer> worn = new java.util.EnumMap<>(LivingGear.Slot.class);
		worn.put(LivingGear.Slot.WEAPON, 2);
		final List<LivingGear.Change> step = GearRules.basket(worn, fighter, heavy, 12, 5000L, ng, items, Set.of(), rules, GearRules.NO_TABLE, resale);
		check("a step costs its price less the resale of what it replaces", !step.isEmpty() && (step.get(0).piece().itemId() == 3));

		// Horizon: at 18 (two levels before D) no sword it would replace at 20, unless cheap; an empty slot is still filled.
		final Map<LivingGear.Slot, Integer> late = new java.util.EnumMap<>(LivingGear.Slot.class);
		late.put(LivingGear.Slot.WEAPON, 2);
		late.put(LivingGear.Slot.CHEST, 11);
		check("no weapon bought within the horizon of the next grade", GearRules.basket(new java.util.EnumMap<>(late), fighter, heavy, 18, 20_000L, ng, items, Set.of(), rules, GearRules.NO_TABLE, resale).stream().noneMatch(c -> c.slot() == LivingGear.Slot.WEAPON));
		check("unless it is a small share of the budget", GearRules.basket(new java.util.EnumMap<>(late), fighter, heavy, 18, 60_000L, ng, items, Set.of(), rules, GearRules.NO_TABLE, resale).stream().anyMatch(c -> c.piece().itemId() == 3));

		// Grade floor: at D the no-grade sword is not bought even when cheap; the D sword is.
		final List<LivingGear.Offer> withD = new ArrayList<>(ng);
		withD.add(new LivingGear.Offer(p.get(30), 20_000L, true));
		final Map<LivingGear.Slot, Integer> atD = new java.util.EnumMap<>(LivingGear.Slot.class);
		atD.put(LivingGear.Slot.WEAPON, 1);
		check("no no-grade weapon at D grade", GearRules.basket(new java.util.EnumMap<>(atD), fighter, heavy, 22, 5000L, withD, items, Set.of(), rules, GearRules.NO_TABLE, resale).stream().noneMatch(c -> c.slot() == LivingGear.Slot.WEAPON));
		check("the D weapon is bought once affordable", GearRules.basket(new java.util.EnumMap<>(atD), fighter, heavy, 22, 25_000L, withD, items, Set.of(), rules, GearRules.NO_TABLE, resale).stream().anyMatch(c -> c.piece().itemId() == 30));
		check("jewelry may be a grade lower", GearRules.basket(new java.util.EnumMap<>(atD), fighter, heavy, 22, 150L, withD, items, Set.of(), rules, GearRules.NO_TABLE, resale).stream().anyMatch(c -> c.piece().itemId() == 20));

		// Lag cap: at C (level 45) a no-grade chest is two grades behind and goes first, ahead of the weapon.
		final Map<LivingGear.Slot, Integer> lag = new java.util.EnumMap<>(LivingGear.Slot.class);
		lag.put(LivingGear.Slot.WEAPON, 30);
		lag.put(LivingGear.Slot.CHEST, 10);
		check("a slot two grades behind goes first", GearRules.order(lag, 45, items).get(0) == LivingGear.Slot.CHEST);

		// Coupon cover: a coupon weapon it wears goes to the end of the list; spare shadow coupons take the weapon off it;
		// with no cover the weapon is back at the front.
		final List<LivingGear.Slot> wornOrder = GearRules.order(new java.util.EnumMap<>(atD), 22, items, GearRules.Cover.WORN);
		check("a worn coupon weapon goes last", wornOrder.get(wornOrder.size() - 1) == LivingGear.Slot.WEAPON);
		check("spare coupons take the weapon off the list", !GearRules.order(new java.util.EnumMap<>(atD), 22, items, GearRules.Cover.COUPONS).contains(LivingGear.Slot.WEAPON));
		check("no cover: the usual order, weapon first among the slots that do not lag", GearRules.order(new java.util.EnumMap<>(atD), 22, items, GearRules.Cover.NONE).equals(GearRules.order(new java.util.EnumMap<>(atD), 22, items)) && GearRules.order(lag, 25, items, GearRules.Cover.NONE).indexOf(LivingGear.Slot.WEAPON) < GearRules.order(lag, 25, items, GearRules.Cover.WORN).indexOf(LivingGear.Slot.WEAPON));
		check("spare coupons: no weapon bought for adena", GearRules.basket(new java.util.EnumMap<>(atD), fighter, heavy, 22, 25_000L, withD, items, Set.of(), rules, GearRules.NO_TABLE, resale, null, GearRules.Cover.COUPONS).stream().noneMatch(c -> c.slot() == LivingGear.Slot.WEAPON));
		check("spare coupons: the wish is not the weapon", (GearRules.wish(new java.util.EnumMap<>(atD), fighter, heavy, 22, 25_000L, withD, items, rules, GearRules.NO_TABLE, resale, null, GearRules.Cover.COUPONS) == null) || (GearRules.wish(new java.util.EnumMap<>(atD), fighter, heavy, 22, 25_000L, withD, items, rules, GearRules.NO_TABLE, resale, null, GearRules.Cover.COUPONS).slot() != LivingGear.Slot.WEAPON));
		check("a worn coupon weapon is still upgraded with money left", GearRules.basket(new java.util.EnumMap<>(atD), fighter, heavy, 22, 25_000L, withD, items, Set.of(), rules, GearRules.NO_TABLE, resale, null, GearRules.Cover.WORN).stream().anyMatch(c -> c.piece().itemId() == 30));

		// Jewelry gate: with the first sword and chest, the better ring waits until sword and chest are a step ahead.
		final Map<LivingGear.Slot, Integer> low = new java.util.EnumMap<>(LivingGear.Slot.class);
		low.put(LivingGear.Slot.WEAPON, 1);
		low.put(LivingGear.Slot.CHEST, 10);
		low.put(LivingGear.Slot.RING1, 20);
		low.put(LivingGear.Slot.RING2, 20);
		final List<LivingGear.Offer> rings = List.of(new LivingGear.Offer(p.get(1), 100L, true), new LivingGear.Offer(p.get(2), 2000L, true), new LivingGear.Offer(p.get(3), 6000L, true), new LivingGear.Offer(p.get(10), 200L, true), new LivingGear.Offer(p.get(11), 2000L, true), new LivingGear.Offer(p.get(12), 6000L, true), new LivingGear.Offer(p.get(20), 100L, true), new LivingGear.Offer(p.get(21), 1000L, true));
		check("jewelry step 2 waits for sword and chest step 3", GearRules.basket(new java.util.EnumMap<>(low), fighter, heavy, 10, 600L, rings, items, Set.of(LivingGear.Slot.WEAPON, LivingGear.Slot.CHEST), rules, GearRules.NO_TABLE, resale).isEmpty());
		low.put(LivingGear.Slot.WEAPON, 2);
		low.put(LivingGear.Slot.CHEST, 11);
		check("step 2 sword and chest are not enough", GearRules.basket(new java.util.EnumMap<>(low), fighter, heavy, 10, 60_000L, rings, items, Set.of(LivingGear.Slot.WEAPON, LivingGear.Slot.CHEST), rules, GearRules.NO_TABLE, resale).isEmpty());
		low.put(LivingGear.Slot.WEAPON, 3);
		low.put(LivingGear.Slot.CHEST, 12);
		check("and then costs at most the jewelry share", GearRules.basket(new java.util.EnumMap<>(low), fighter, heavy, 10, 6000L, rings, items, Set.of(), rules, GearRules.NO_TABLE, resale).isEmpty() && GearRules.basket(new java.util.EnumMap<>(low), fighter, heavy, 10, 60_000L, rings, items, Set.of(), rules, GearRules.NO_TABLE, resale).stream().anyMatch(c -> c.piece().itemId() == 21));

		// Armor by role: a heavy fighter takes the light set the table ranks first; a set within the tie loses on the second score; set legs follow the chest.
		final GearRules.Armor table = GearRules.table(List.of("HEAVY D 32 100 50 # light", "HEAVY D 31 98 100", "HEAVY D 35 90 100", "TANK D 31 100 90", "TANK D 32 70 100"), chest -> (chest == 32) ? Set.of(34) : (chest == 31) ? Set.of(33) : Set.of());
		final List<LivingGear.Offer> dArmor = List.of(new LivingGear.Offer(p.get(31), 20_000L, true), new LivingGear.Offer(p.get(32), 20_000L, true), new LivingGear.Offer(p.get(33), 10_000L, true), new LivingGear.Offer(p.get(34), 10_000L, true), new LivingGear.Offer(p.get(35), 18_000L, true));
		final Map<LivingGear.Slot, Integer> dWorn = new java.util.EnumMap<>(LivingGear.Slot.class);
		dWorn.put(LivingGear.Slot.WEAPON, 30);
		final List<LivingGear.Change> tie = GearRules.basket(new java.util.EnumMap<>(dWorn), fighter, heavy, 25, 100_000L, dArmor, items, Set.of(), rules, table, resale);
		check("within the tie the second score decides (98/100 over 100/50)", tie.stream().anyMatch(c -> c.piece().itemId() == 31) && tie.stream().noneMatch(c -> c.piece().itemId() == 32));
		check("the legs follow the chest's set", tie.stream().anyMatch(c -> c.piece().itemId() == 33));
		final GearRules.Armor apart = GearRules.table(List.of("HEAVY D 32 100 50", "HEAVY D 31 90 100"), chest -> (chest == 32) ? Set.of(34) : Set.of(33));
		final Map<LivingGear.Slot, Integer> lightGear = new java.util.EnumMap<>(dWorn);
		final List<LivingGear.Change> light = GearRules.basket(lightGear, fighter, heavy, 25, 100_000L, dArmor, items, Set.of(), rules, apart, resale);
		check("a heavy fighter wears the light set its role ranks first, with its light legs", light.stream().anyMatch(c -> c.piece().itemId() == 32) && light.stream().anyMatch(c -> c.piece().itemId() == 34) && "LIGHT".equals(GearRules.wornFit(lightGear, fighter, heavy, 25, items, apart).armor()));
		check("at the next grade its light D set keeps its armor type until a new chest replaces it", "LIGHT".equals(GearRules.wornFit(lightGear, fighter, heavy, 41, items, apart).armor()));
		final GearRules.Armor loop = GearRules.table(List.of("HEAVY D 31 90 50", "HEAVY D 32 92 40", "HEAVY D 35 94 30"), chest -> Set.of());
		final Map<LivingGear.Slot, Integer> in92 = new java.util.EnumMap<>(Map.of(LivingGear.Slot.WEAPON, 30, LivingGear.Slot.CHEST, 32));
		final Map<LivingGear.Slot, Integer> in94 = new java.util.EnumMap<>(Map.of(LivingGear.Slot.WEAPON, 30, LivingGear.Slot.CHEST, 35));
		final Map<LivingGear.Slot, Integer> in90 = new java.util.EnumMap<>(Map.of(LivingGear.Slot.WEAPON, 30, LivingGear.Slot.CHEST, 31));
		check("the armor order never loops (92/40 over 94/30 over 90/50)", !GearRules.chestAllowed(in92, p.get(35), heavy, 25, rules, loop) && !GearRules.chestAllowed(in92, p.get(31), heavy, 25, rules, loop) && GearRules.chestAllowed(in94, p.get(32), heavy, 25, rules, loop) && !GearRules.chestAllowed(in94, p.get(31), heavy, 25, rules, loop) && GearRules.chestAllowed(in90, p.get(35), heavy, 25, rules, loop));
		check("a dropped chest that ranks lower is not put on", !GearRules.chestAllowed(lightGear, p.get(31), heavy, 25, rules, apart) && GearRules.chestAllowed(new java.util.EnumMap<>(dWorn), p.get(31), heavy, 25, rules, apart));

		// Wish and goal: the next step to save for, and the best piece to have crafted.
		final LivingGear.Change next = GearRules.wish(new java.util.EnumMap<>(Map.of(LivingGear.Slot.WEAPON, 2)), fighter, heavy, 12, 0L, ng, items, rules, GearRules.NO_TABLE, resale);
		final LivingGear.Change goal = GearRules.goal(new java.util.EnumMap<>(Map.of(LivingGear.Slot.WEAPON, 1)), fighter, heavy, 12, 0L, ng, items, rules, GearRules.NO_TABLE, resale);
		check("it saves for the next step and orders the best one", (next != null) && (next.piece().itemId() == 3) && (goal != null) && (goal.piece().itemId() == 3));

		try
		{
			final GearRules.Armor real = GearRules.table(java.nio.file.Files.readAllLines(java.nio.file.Path.of("dist/game/modules/living-population/data/armor_ranks.tsv")), chest -> Set.of());
			check("the shipped armor table reads: Plated Leather tops heavy damage at C, Full Plate tops tanks", (real.scores(GearRules.Role.HEAVY, 2, 398) != null) && (real.scores(GearRules.Role.HEAVY, 2, 398)[0] == 100) && (real.scores(GearRules.Role.TANK, 2, 356) != null) && (real.scores(GearRules.Role.TANK, 2, 356)[0] == 100) && real.ranks(GearRules.Role.HEALER, 5));
		}
		catch (java.io.IOException e)
		{
			check("the shipped armor table reads", false);
		}
		check("a bot whose gear is held for a test buys and wishes for nothing under the gear rules", GearRules.basket(new java.util.EnumMap<>(LivingGear.Slot.class), LivingGear.HELD, heavy, 12, 1_000_000L, ng, items, Set.of(), rules, GearRules.NO_TABLE, resale).isEmpty() && (GearRules.wish(new java.util.EnumMap<>(LivingGear.Slot.class), LivingGear.HELD, heavy, 12, 1_000_000L, ng, items, rules, GearRules.NO_TABLE, resale) == null));
		check("a held bot stays held when a dropped chest of another armor type is weighed", GearRules.withArmor(LivingGear.HELD, "LIGHT") == LivingGear.HELD);
		check("roles: a healer is held back by mana, a summoner by cooldowns, an archer by its bow", (GearRules.wearer(16, new LivingGear.Fit("MAGIC", Set.of(), true, true, 1), false).role() == GearRules.Role.HEALER) && GearRules.wearer(16, new LivingGear.Fit("MAGIC", Set.of(), true, true, 1), false).mpBound() && !GearRules.wearer(96, new LivingGear.Fit("MAGIC", Set.of(), true, true, 1), false).mpBound() && (GearRules.wearer(92, new LivingGear.Fit("LIGHT", Set.of("BOW"), false, false, 0), false).role() == GearRules.Role.BOW) && (GearRules.wearer(91, fighter, true).role() == GearRules.Role.TANK));
		// The payback tiebreak: two swords the rules rank the same (same P.Atk); the one that earns its price back sooner wins, the cheaper without a valuation.
		final Map<Integer, LivingGear.Piece> twin = new HashMap<>();
		twin.put(50, new LivingGear.Piece(50, "Plain Twin", LivingGear.Kind.WEAPON, 0, "SWORD", false, false, false, 30, 15, 0, 0, 100L));
		twin.put(51, new LivingGear.Piece(51, "Keen Twin", LivingGear.Kind.WEAPON, 0, "SWORD", false, false, false, 30, 15, 0, 0, 100L));
		final LivingGear.Items twinItems = twin::get;
		final List<LivingGear.Offer> twins = List.of(new LivingGear.Offer(twin.get(50), 1000L, true), new LivingGear.Offer(twin.get(51), 2000L, true));
		final GearPlanner.Valuation keen = g -> (Integer.valueOf(51).equals(g.get(LivingGear.Slot.WEAPON)) ? 300.0 : (Integer.valueOf(50).equals(g.get(LivingGear.Slot.WEAPON)) ? 100.0 : 0.0));
		final List<LivingGear.Change> byPayback = GearRules.basket(new java.util.EnumMap<>(LivingGear.Slot.class), fighter, heavy, 8, 5000L, twins, twinItems, Set.of(), rules, GearRules.NO_TABLE, id -> 0L, keen);
		final List<LivingGear.Change> byPrice = GearRules.basket(new java.util.EnumMap<>(LivingGear.Slot.class), fighter, heavy, 8, 5000L, twins, twinItems, Set.of(), rules, GearRules.NO_TABLE, id -> 0L);
		check("ranked the same, the piece that earns its price back sooner is bought (2,000 at 300 an hour over 1,000 at 100)", !byPayback.isEmpty() && (byPayback.get(0).piece().itemId() == 51));
		check("without a valuation the cheaper of the two", !byPrice.isEmpty() && (byPrice.get(0).piece().itemId() == 50));
	}

	/** Miss Queen's weapon exchange coupons: once each, the weapon of her list that suits the class, and a swap. */
	private static void testCouponWeapons() throws Exception
	{
		final ColdLife.Context base = gearContext();
		final QuestBook.Coupon trainee = new QuestBook.Coupon(1, "Trainee Coupon", 7832, 0, 6, 25, Set.of("Alpha"), List.of(11, 12, 14));
		final QuestBook.Coupon traveler = new QuestBook.Coupon(2, "Traveler Coupon", 7833, 1, 6, 25, Set.of("Alpha"), List.of(13));
		final QuestBook book = new QuestBook(Map.of(), Map.of(), Map.of(), null, List.of(trainee, traveler));
		final ColdLife.Context context = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), base.gear(), base.combat(), base.workshop(), null, new ColdLife.Quests(book, 3, 0.25));
		final ZoneCatalog.Town giran = context.catalog().town("Alpha");
		final ZoneCatalog.Town gludio = context.catalog().town("Beta");

		final ColdBot bot = bot(15, "Hunt", 1000L, 10L, 2L, 5000);
		bot.setGear("weapon:10,chest:20,legs:21");
		final List<DecisionLog.Event> events = new ArrayList<>();
		ColdLife.couponWeapons(bot, gludio, context, events);
		check("no coupon where Miss Queen does not stand", "weapon:10,chest:20,legs:21".equals(bot.getGear()) && !bot.getQuests().hadCoupon(1));
		ColdLife.couponWeapons(bot, giran, context, events);
		check("a fighter takes the sword of her list, not the bow or the staff", (LivingGear.decode(bot.getGear()).get(LivingGear.Slot.WEAPON) == 11) && bot.getQuests().hadCoupon(1));
		check("its old weapon is loot to sell", bot.getLoot() == PIECES.get(10).sellPrice());
		check("only the trainee coupon before the first class change", !bot.getQuests().hadCoupon(2));
		check("the decision log says where the weapon came from", events.stream().anyMatch(e -> e.text().contains("Miss Queen")));
		check("the coupon is saved with its quests", QuestBook.State.decode(bot.getQuests().encode(), null).hadCoupon(1));
		final long loot = bot.getLoot();
		ColdLife.couponWeapons(bot, giran, context, events);
		check("a second visit gives nothing more", (LivingGear.decode(bot.getGear()).get(LivingGear.Slot.WEAPON) == 11) && (bot.getLoot() == loot));

		final ColdBot archer = bot(15, "Hunt", 1000L, 10L, 2L, 5000);
		archer.setGear("weapon:12,chest:20,legs:21");
		archer.getQuests().takeCoupon(1);
		ColdLife.couponWeapons(archer, giran, context, new ArrayList<>());
		check("a coupon weapon that does not suit it is traded back for one that does", LivingGear.decode(archer.getGear()).get(LivingGear.Slot.WEAPON) == 11);
		check("the returned coupon weapon is not sold", archer.getLoot() == 0L);

		final ColdBot old = bot(30, "Hunt", 1000L, 10L, 2L, 5000);
		old.setGear("weapon:10,chest:20,legs:21");
		ColdLife.couponWeapons(old, giran, context, new ArrayList<>());
		check("no coupon above level 25", !old.getQuests().hadCoupon(1) && "weapon:10,chest:20,legs:21".equals(old.getGear()));

		final ColdBot armed = bot(15, "Hunt", 1000L, 10L, 2L, 5000);
		armed.setGear("weapon:13,chest:20,legs:21");
		ColdLife.couponWeapons(armed, giran, context, new ArrayList<>());
		check("a bot whose weapon is better waits for its coupon", !armed.getQuests().hadCoupon(1) && (LivingGear.decode(armed.getGear()).get(LivingGear.Slot.WEAPON) == 13));
	}

	private static void testGearShopping() throws Exception
	{
		final ColdLife.Context context = gearContext();

		// Starter gear and 30,000 adena: a much better sword it can afford is worth the trip.
		final ColdBot bot = bot(15, "Near Woods", 30_000L, 10L, 2L, 5000);
		bot.setGear("weapon:10,chest:20,legs:21");
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.advance(bot, 0L, 0L, context, log);
		check("a good upgrade it can afford sends it to town", ColdLife.ESCAPING.equals(bot.getActivity()) && log.stream().anyMatch(e -> e.text().contains("Can afford a better weapon: Long Sword for 5,000 adena")));
		runUntil(bot, 0L, context, log, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		// A spare scroll first (400), then gear with 29,600 less a reserve of max(500, 15 x 250, 10%) = 3,750: 25,850. The
		// sword (5,000), then for the chest the best it can afford, the full plate (20,000, better than plate and legs
		// together). 850 is left, too little for anything else.
		check("buys piece by piece in shop order, the best it can afford", "weapon:11,chest:24".equals(bot.getGear()));
		check("sells what it replaced and pays the rest", bot.getAdena() == (30_000L - 400L - 25_000L + 120L));
		check("a town piece and a traded piece are logged", log.stream().anyMatch(e -> e.text().equals("Bought Long Sword (weapon, no grade, P.Atk 30, +10) in Alpha for 5,000 adena")) && log.stream().anyMatch(e -> e.text().equals("Bought Full Plate (chest, no grade, P.Def 55, +55) from another player for 20,000 adena")));
		check("the old pieces are sold", log.stream().anyMatch(e -> e.text().equals("Sold its old Short Sword, Shirt, Pants for 120 adena")));
		check("the visit is remembered", bot.getShoppedAt() > 0L);

		// Right after a visit, an upgrade alone does not send it back: it hunts a while first.
		final ColdBot again = bot(15, "Near Woods", 30_000L, 10L, 2L, 5000);
		again.setGear("weapon:10,chest:20,legs:21");
		again.setShoppedAt(1_000_000L);
		final List<DecisionLog.Event> soon = new ArrayList<>();
		ColdLife.advance(again, 1_000_000L + 300_000L, 0L, context, soon);
		check("no gear trip right after shopping", ColdLife.HUNTING.equals(again.getActivity()) && soon.stream().anyMatch(e -> e.text().contains("between gear trips")));
		ColdLife.advance(again, 1_000_000L + ColdLife.GEAR_TRIP_GAP_MS, 0L, context, soon);
		check("but goes once it has hunted long enough", ColdLife.ESCAPING.equals(again.getActivity()));
		final ColdBot reloaded = bot(15, "Near Woods", 0L, 0L, 0L, 5000);
		reloaded.setStatsJson(again.getStatsJson());
		check("the visit time survives a restart", reloaded.getShoppedAt() == 1_000_000L);

		// Nothing good within reach: it keeps hunting and says what it is saving for.
		final ColdBot poor = bot(15, "Near Woods", 4000L, 10L, 2L, 5000);
		poor.setGear("weapon:10,chest:22,legs:23");
		final List<DecisionLog.Event> wait = new ArrayList<>();
		ColdLife.advance(poor, 0L, 0L, context, wait);
		check("saves up for a better weapon", ColdLife.HUNTING.equals(poor.getActivity()) && wait.stream().anyMatch(e -> e.text().contains("Wants a better weapon: Long Sword but it costs 5,000 and it can spend 250")));
		// With the gear rules, the clan's gear goal for a member is the step its own town visit saves for.
		ColdLife.setGearRules(GearRules.Params.defaults());
		try
		{
			final ColdBot ruled = bot(15, "Near Woods", 4000L, 10L, 2L, 5000);
			ruled.setGear("weapon:10,chest:22,legs:23");
			final List<DecisionLog.Event> ruledLog = new ArrayList<>();
			ColdLife.advance(ruled, 0L, 0L, context, ruledLog);
			final LivingGear.Change clanPick = ColdLife.clanWish(ruled, context);
			check("with the gear rules a clan's gear goal is the piece the member saves for itself", (clanPick != null) && ruledLog.stream().anyMatch(e -> e.text().contains("Wants a better " + clanPick.slot().label() + ": " + clanPick.piece().name() + " ")));
		}
		finally
		{
			ColdLife.setGearRules(null);
		}
	}

	private static void testGearDrops() throws Exception
	{
		final ColdLife.Context context = gearContext();
		final ColdBot bot = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		bot.setGear("weapon:10,chest:22");
		final List<DecisionLog.Event> log = new ArrayList<>();
		final long loot = ColdLife.findDrops(bot, List.of(11, 12, 50, 999), context, log);
		check("wears the better drop that fits its class", "weapon:11,chest:22".equals(bot.getGear()) && log.stream().anyMatch(e -> e.text().equals("Found Long Sword (weapon, no grade, P.Atk 30, +10) while hunting and put it on")));
		check("sells the rest with what it took off", loot == (2000L + 750L + 100L));
		check("lists what it keeps to sell", log.stream().anyMatch(e -> e.text().equals("Picked up Bow, Helmet while hunting, to sell in town")));
		check("a gear tier follows the weapon", bot.getGearTier() == 0);
	}

	/** FPC-353: raid gear goes to the member it fits and is put on, the old piece into the bag. */
	private static void testRaidGear() throws Exception
	{
		final ColdLife.Context context = storageContext(20, null);
		final ColdBot wearsShort = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		wearsShort.setGear("weapon:10,chest:22");
		final ColdBot wearsLong = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		wearsLong.setId(2);
		wearsLong.setGear("weapon:11,chest:22");
		check("a better raid piece has a gain", ColdLife.wearGain(wearsShort, 11, context) > 0);
		check("the piece it already wears has none", ColdLife.wearGain(wearsLong, 11, context) == 0);
		check("a grade above its level has none", ColdLife.wearGain(wearsShort, 13, context) == 0);

		// The even split gave the Long Sword to the member who wears one: it moves to the one who gains from it.
		final List<List<RaidLoot.Drop>> loot = new ArrayList<>();
		loot.add(new ArrayList<>(List.of(new RaidLoot.Drop(11, 1L), new RaidLoot.Drop(DropYield.ADENA, 500L))));
		loot.add(new ArrayList<>(List.of(new RaidLoot.Drop(50, 1L))));
		ColdLife.fitRaidGear(loot, List.of(wearsLong, wearsShort), context);
		check("the piece goes to the member who can use it", loot.get(1).stream().anyMatch(d -> d.itemId() == 11) && loot.get(0).stream().noneMatch(d -> d.itemId() == 11));
		check("adena stays where it was", loot.get(0).stream().anyMatch(d -> d.itemId() == DropYield.ADENA));

		// It puts the piece on and keeps the old one in its bag to sell or keep.
		final List<DecisionLog.Event> log = new ArrayList<>();
		check("it puts the raid piece on", ColdLife.wearRaidPiece(wearsShort, 11, context, log) && "weapon:11,chest:22".equals(wearsShort.getGear()));
		check("the old piece goes into its bag", wearsShort.getItems().held().getOrDefault(10, 0L) == 1L);
		check("the log says so", log.stream().anyMatch(e -> e.text().startsWith("Took Long Sword") && e.text().endsWith("from the raid and put it on")));
		check("a piece it would not wear is left for the trader", !ColdLife.wearRaidPiece(wearsLong, 13, context, new ArrayList<>()) && "weapon:11,chest:22".equals(wearsLong.getGear()));
	}

	private static final int IRON_ORE = 1864;
	private static final int RECIPE = 3000;

	/** The gear context with items kept by id: a bag of the given slots, a warehouse of 100, gear kept for 5 levels. */
	private static ColdLife.Context storageContext(int carry, ColdLife.Workshop workshop) throws Exception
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
	private static ColdLife.Context traderContext(int warehouse, Map<String, Map<Integer, Long>> stock, long cap) throws Exception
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

	private static void testTownTraders() throws Exception
	{
		final Map<String, Map<Integer, Long>> stock = new HashMap<>();
		final ColdLife.Context context = traderContext(100, stock, 20L);
		final ZoneCatalog.Town alpha = context.catalog().town("Alpha");

		// Short Sword is vendor-only junk; the Bow, the Helmet and 20 of the 30 Iron Ore go to the trader at 1.2 times the
		// vendor price; the other 10 ore wait in the warehouse.
		final ColdBot bot = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		bot.setGear("weapon:11,chest:22");
		bot.getItems().takeIn(10, 1L);
		bot.getItems().takeIn(12, 1L);
		bot.getItems().takeIn(50, 1L);
		bot.getItems().takeIn(IRON_ORE, 30L);
		final List<DecisionLog.Event> log = new ArrayList<>();
		final long paid = ColdLife.sellItems(bot, alpha, context, log);
		final long traded = ((2000L * 120L) / 100L) + ((750L * 120L) / 100L) + (20L * 12L);
		check("the trader pays 1.2 times the vendor price, the vendor takes the junk", (paid == (traded + 100L)) && (bot.getAdena() == paid));
		check("the trader's purchases are in the town's stock", stock.get("Alpha").equals(Map.of(12, 1L, 50, 1L, IRON_ORE, 20L)));
		check("the sale is saved with the bot's row", new java.util.HashSet<>(bot.takeSoldToTrader()).equals(java.util.Set.of("12:Alpha", "50:Alpha", IRON_ORE + ":Alpha")) && bot.takeSoldToTrader().isEmpty());
		check("ore over the cap waits in the warehouse and still counts toward its purse", bot.getItems().warehouse().equals(Map.of(IRON_ORE, 10L)) && bot.getItems().carried().isEmpty() && (bot.getItemsWorth() == 100L));
		check("the visit is logged", log.stream().anyMatch(e -> e.text().equals("Sold Bow, Helmet, 20 Iron Ore to the trader in Alpha for 3,540 adena")) && log.stream().anyMatch(e -> e.text().equals("Sold Short Sword to the vendor in Alpha for 100 adena")) && log.stream().anyMatch(e -> e.text().equals("The trader in Alpha buys no more 10 Iron Ore for now: keeps them to offer again")));

		// Paid once: another visit with the cap reached pays nothing and moves nothing.
		final long before = bot.getAdena();
		final List<DecisionLog.Event> again = new ArrayList<>();
		ColdLife.sellItems(bot, alpha, context, again);
		check("a full cap pays nothing more and the ore stays put", (bot.getAdena() == before) && stock.get("Alpha").get(IRON_ORE) == 20L && bot.getItems().warehouse().equals(Map.of(IRON_ORE, 10L)) && again.stream().noneMatch(e -> e.text().startsWith("Put ")));

		// Once players buy the ore, the kept ore is sold on the next visit.
		stock.get("Alpha").put(IRON_ORE, 15L);
		ColdLife.sellItems(bot, alpha, context, new ArrayList<>());
		check("kept ore is offered again once the stock sells", (bot.getAdena() == (before + (5L * 12L))) && (stock.get("Alpha").get(IRON_ORE) == 20L) && bot.getItems().warehouse().equals(Map.of(IRON_ORE, 5L)));

		// No buy and resell loop: what the trader pays is below the reference price a bot pays to buy the same item.
		check("the trader pays less than the item costs to buy", context.storage().traderPrice(12) < (2L * context.storage().catalog().vendorPrice(12)));

		// A one-slot warehouse with a protected sword in it: the ore the trader cannot take is sold to the vendor.
		final Map<String, Map<Integer, Long>> fullStock = new HashMap<>(Map.of("Alpha", new HashMap<>(Map.of(IRON_ORE, 20L))));
		final ColdLife.Context tight = traderContext(1, fullStock, 20L);
		final ColdBot packed = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		packed.setGear("weapon:10,chest:22");
		packed.getItems().takeIn(13, 1L);
		packed.getItems().takeIn(IRON_ORE, 8L);
		final long sold = ColdLife.sellItems(packed, alpha, tight, new ArrayList<>());
		check("with no warehouse room, ore the trader cannot take goes to the vendor", (sold == 80L) && packed.getItems().warehouse().equals(Map.of(13, 1L)) && packed.getItems().carried().isEmpty() && (fullStock.get("Alpha").get(IRON_ORE) == 20L));
	}

	/** Gear rules, Fix 4: outgrown pieces go to the town trader, and the next bot buys them there second-hand. */
	private static void testSecondHandGear() throws Exception
	{
		// Second-hand gear comes with the gear rules (GearRules); off, no bot buys from the trader's stock.
		final Map<String, Map<Integer, Long>> offStock = new HashMap<>();
		offStock.put("Alpha", new HashMap<>(Map.of(11, 1L)));
		final ColdLife.Context offContext = traderContext(100, offStock, 20L);
		final ColdBot offBot = bot(15, "Near Woods", 30_000L, 10L, 2L, 5000);
		offBot.setGear("weapon:10,chest:20,legs:21");
		final List<DecisionLog.Event> offLog = new ArrayList<>();
		ColdLife.advance(offBot, 0L, 0L, offContext, offLog);
		runUntil(offBot, 0L, offContext, offLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("with the gear rules off no bot buys second-hand", offLog.stream().noneMatch(e -> e.text().contains("second-hand")));
		ColdLife.setGearRules(GearRules.Params.defaults());
		try
		{
			testSecondHandGearOn();
		}
		finally
		{
			ColdLife.setGearRules(null);
		}
	}

	private static void testSecondHandGearOn() throws Exception
	{
		final Map<String, Map<Integer, Long>> stock = new HashMap<>();
		stock.put("Alpha", new HashMap<>(Map.of(11, 1L)));
		final ColdLife.Context context = traderContext(100, stock, 20L);
		final ColdBot bot = bot(15, "Near Woods", 30_000L, 10L, 2L, 5000);
		bot.setGear("weapon:10,chest:20,legs:21");
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.advance(bot, 0L, 0L, context, log);
		runUntil(bot, 0L, context, log, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a second-hand piece in the town's stock is bought when it is the cheaper step", bot.getGear().startsWith("weapon:11") && log.stream().anyMatch(e -> e.text().equals("Bought Long Sword (weapon, no grade, P.Atk 30, +10) second-hand in Alpha for 4,000 adena")) && (stock.get("Alpha").get(11) == 0L));
		// One second-hand ring in stock and two empty ring slots: the second pick finds it gone, is refunded and buys nothing.
		final Map<String, Map<Integer, Long>> oneRing = new HashMap<>();
		oneRing.put("Alpha", new HashMap<>(Map.of(40, 1L)));
		final ColdLife.Context ringContext = traderContext(100, oneRing, 20L);
		final ColdBot ringer = bot(15, "Near Woods", 30_000L, 10L, 2L, 5000);
		ringer.setGear("weapon:11,chest:24");
		final long ringerBefore = ringer.getAdena();
		final List<DecisionLog.Event> ringLog = new ArrayList<>();
		ColdLife.advance(ringer, 0L, 0L, ringContext, ringLog);
		runUntil(ringer, 0L, ringContext, ringLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		final long ringsWorn = java.util.Arrays.stream(ringer.getGear().split(",")).filter(pair -> pair.endsWith(":40")).count();
		final long usedBuys = ringLog.stream().filter(e -> e.text().contains("second-hand")).count();
		check("a second-hand piece already taken this visit is not bought from nothing", (oneRing.get("Alpha").get(40) == 0L) && (usedBuys == 1L) && (ringsWorn >= 1L) && (ringer.getAdena() <= ringerBefore)); // shortcut: the refund's amount is not pinned (a shop ring and supplies move the purse too); pin it with a ledger check if this path changes
		check("the pieces it outgrew go to the trader, the vendor-only one to the vendor", (stock.get("Alpha").getOrDefault(20, 0L) == 1L) && (stock.get("Alpha").getOrDefault(21, 0L) == 1L) && !stock.get("Alpha").containsKey(10));
	}

	private static void testBotItems() throws Exception
	{
		final ColdLife.Context context = storageContext(10, null);
		final ZoneCatalog.Town alpha = context.catalog().town("Alpha");

		// Drops become real items: it wears the better sword and keeps the rest, with the sword it took off, in its bag.
		final ColdBot bot = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		bot.setGear("weapon:10,chest:22");
		final List<DecisionLog.Event> log = new ArrayList<>();
		final long loot = ColdLife.findDrops(bot, List.of(11, 12, 50, 13, 999), context, log);
		check("drops are items, not a loot value", (loot == 0L) && (bot.getLoot() == 0L) && "weapon:11,chest:22".equals(bot.getGear()));
		check("the bag holds what it did not wear and what it took off", bot.getItems().carried().equals(Map.of(10, 1L, 12, 1L, 13, 1L, 50, 1L)));
		check("it says what it picked up", log.stream().anyMatch(e -> e.text().equals("Picked up Bow, Helmet, Sword of D while hunting")));
		check("a D sword it can wear at 20 is kept for later", ColdLife.keep(bot, context).equals(Map.of(13, 1L)));
		final ColdBot strider = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		strider.getItems().takeIn(4423, 1L);
		check("a Dragon Bugle is kept, not sold at the next town visit", ColdLife.keep(strider, context).getOrDefault(4423, 0L) == 1L);
		final ColdBot broochHolder = bot(60, "Near Woods", 0L, 10L, 2L, 5000);
		broochHolder.getItems().takeIn(7262, 1L);
		final boolean broochSold = !ColdLife.keep(broochHolder, context).containsKey(7262); // no quest data: Q119 is not walked
		final ColdQuest.Data sideData = ColdQuest.load(java.nio.file.Path.of("tools/combat_sim"), null);
		ColdQuest.loadPlans(sideData, java.nio.file.Path.of("dist/game/modules/living-population/data/fight/side_quests.tsv"), id -> true);
		final ColdLife.Context withQuests = new ColdLife.Context(context.catalog(), context.supply(), context.travel(), context.priceBook(), context.occupancy(), context.random(), context.risk(), context.expToNext(), context.classQuestMs(), context.skills(), context.gear(), context.combat(), context.workshop(), context.storage(), sideData, context.maxLevel());
		final boolean broochKept = ColdLife.keep(broochHolder, withQuests).getOrDefault(7262, 0L) == 1L;
		sideData.disable(Set.of(119));
		final boolean broochOff = !ColdLife.keep(broochHolder, withQuests).containsKey(7262);
		ColdQuest.loadPlans(sideData, java.nio.file.Path.of("dist/game/modules/living-population/data/fight/side_quests.tsv"), id -> true);
		broochHolder.addQuestDone(119);
		check("Q620's Antique Brooch is kept only while Q119 is walked and not done", broochSold && broochKept && broochOff && !ColdLife.keep(broochHolder, withQuests).containsKey(7262));
		check("what it does not keep counts toward its purse", bot.getItemsWorth() == (100L + 2000L + 750L));
		// Clan reputation quests pay the script's reputation; Q234's weapon is one of the script's list the bot owns.
		final Random rep = new Random(5);
		final int themis = ColdLife.questReputation(508, rep);
		check("Q508 gives 65 to 100 clan reputation, Q510 500 (10 claws at 50), Q119 none", (themis >= 65) && (themis <= 100) && (ColdLife.questReputation(510, rep) == 500) && (ColdLife.questReputation(119, rep) == 0));
		final ColdBot fated = bot(75, "Near Woods", 0L, 10L, 2L, 5000);
		check("no weapon of Q234's list held", ColdLife.heldFateWeapon(fated) == 0);
		fated.getItems().takeIn(97, 1L);
		check("a Lance in its bag is one of Q234's weapons", ColdLife.heldFateWeapon(fated) == 97);

		ColdLife.pickUp(bot, Map.of(IRON_ORE, 20L), context, log);
		check("materials join the bag as a stack", (bot.getItems().carried().get(IRON_ORE) == 20L) && (bot.getItemsWorth() == 3050L));

		// In town: everything it does not keep is sold to the vendor, the D sword goes into its warehouse.
		final List<DecisionLog.Event> town = new ArrayList<>();
		final long paid = ColdLife.sellItems(bot, alpha, context, town);
		check("the vendor pays half the reference price for what it does not keep", (paid == 3050L) && (bot.getAdena() == 3050L) && (bot.getItemsWorth() == 0L));
		check("what it keeps is in the warehouse, the bag is empty", bot.getItems().warehouse().equals(Map.of(13, 1L)) && bot.getItems().carried().isEmpty());
		check("the sale and the storing are logged", town.stream().anyMatch(e -> e.text().equals("Sold Short Sword, Bow, Helmet, 20 Iron Ore to the vendor in Alpha for 3,050 adena")) && town.stream().anyMatch(e -> e.text().equals("Put Sword of D in its warehouse to keep")));
		final ColdBot reloaded = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		final String[] saved = bot.getItems().encode();
		reloaded.setItems(BotItems.decode(saved[0], saved[1]));
		check("its warehouse survives a restart", reloaded.getItems().warehouse().equals(Map.of(13, 1L)));

		// Five levels on it can wear the saved sword: it puts it on in town and sells the one it took off.
		bot.setLevel(20);
		final List<DecisionLog.Event> later = new ArrayList<>();
		ColdLife.sellItems(bot, alpha, context, later);
		check("a saved piece is put on once it can wear it", "weapon:13,chest:22".equals(bot.getGear()) && later.stream().anyMatch(e -> e.text().startsWith("Put on Sword of D") && e.text().endsWith("it had saved")));
		check("and the piece it took off is sold", bot.getItems().isEmpty() && (bot.getAdena() == (3050L + 2500L)));

		// The old loot value is paid out on the next visit, with the items.
		final ColdBot old = bot(15, "Near Woods", 100L, 10L, 2L, 5000);
		old.setGear("weapon:10,chest:22");
		old.setLoot(400L);
		old.getItems().takeIn(12, 1L);
		final List<DecisionLog.Event> paidOut = new ArrayList<>();
		check("an old loot value is paid with the items", (ColdLife.sellItems(old, alpha, context, paidOut) == 2400L) && (old.getLoot() == 0L) && (old.getAdena() == 2500L) && old.getItems().isEmpty());

		// A full bag: two slots holding a bow (2,000) and a helmet (750). Ore worth 50 is left where it lies; a D sword it
		// will wear is kept and the helmet makes room for it.
		final ColdLife.Context small = storageContext(2, null);
		final ColdBot full = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		full.setGear("weapon:11,chest:22");
		full.getItems().takeIn(12, 1L);
		full.getItems().takeIn(50, 1L);
		final List<DecisionLog.Event> bag = new ArrayList<>();
		ColdLife.pickUp(full, Map.of(IRON_ORE, 5L), small, bag);
		check("a full bag leaves cheaper loot where it lies", !full.getItems().carried().containsKey(IRON_ORE) && bag.stream().anyMatch(e -> e.text().equals("Its bag is full: left 5 Iron Ore where it lay, worth less than what it carries")));
		ColdLife.pickUp(full, Map.of(13, 1L), small, bag);
		check("something worth more pushes out the cheapest item", full.getItems().carried().equals(Map.of(12, 1L, 13, 1L)) && bag.stream().anyMatch(e -> e.text().equals("Its bag is full: left Helmet behind for better loot")));

		// Only protected items in the bag: it stops picking up loot.
		final ColdBot kept = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		kept.setGear("weapon:11,chest:22");
		kept.getItems().takeIn(13, 1L);
		final List<DecisionLog.Event> stop = new ArrayList<>();
		ColdLife.pickUp(kept, Map.of(12, 1L), storageContext(1, null), stop);
		check("with only protected items it stops picking up loot", kept.getItems().carried().equals(Map.of(13, 1L)) && stop.stream().anyMatch(e -> e.text().startsWith("Its bag is full of things it keeps")));

		// The materials of the piece it asked the Merchant for are kept, and released once the wish is gone.
		final GearOrders.Order[] order =
		{
			new GearOrders.Order(1L, 15, 13, 50_000L, GearOrders.State.WISH, 0L, 0L, null, 0L, 0L)
		};
		final GearCrafting.Recipe recipe = new GearCrafting.Recipe(RECIPE, 13, 1, Map.of(IRON_ORE, 30), 1, 20);
		final ColdLife.Context crafting = storageContext(10, orderWorkshop(order, recipe));
		final ColdBot hunter = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		hunter.setGear("weapon:11,chest:22");
		hunter.getItems().takeIn(IRON_ORE, 50L);
		hunter.getItems().takeIn(RECIPE, 1L);
		check("the order's materials and recipe are protected", ColdLife.keep(hunter, crafting).equals(Map.of(IRON_ORE, 30L, RECIPE, 1L)));
		ColdLife.sellItems(hunter, alpha, crafting, new ArrayList<>());
		check("the spare ore is sold and the rest stored", hunter.getItems().warehouse().equals(Map.of(IRON_ORE, 30L, RECIPE, 1L)) && (hunter.getAdena() == 200L));
		order[0] = null;
		ColdLife.sellItems(hunter, alpha, crafting, new ArrayList<>());
		check("without the wish they are sold on the next visit", hunter.getItems().isEmpty() && (hunter.getAdena() == 500L));

		// Cheap ore its order needs still makes room in a full bag, where the same ore without the order is left behind.
		order[0] = new GearOrders.Order(1L, 15, 13, 50_000L, GearOrders.State.WISH, 0L, 0L, null, 0L, 0L);
		final ColdBot packed = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		packed.setGear("weapon:11,chest:22");
		packed.getItems().takeIn(12, 1L);
		packed.getItems().takeIn(50, 1L);
		final List<DecisionLog.Event> room = new ArrayList<>();
		ColdLife.pickUp(packed, Map.of(IRON_ORE, 5L), storageContext(2, orderWorkshop(order, recipe)), room);
		check("materials its order needs make room", packed.getItems().carried().equals(Map.of(12, 1L, IRON_ORE, 5L)) && room.stream().anyMatch(e -> e.text().equals("Its bag is full: left Helmet behind for better loot")));

		// A bag at 80 percent of its slots sends it to town to empty it, before loot has to be left lying.
		final ColdBot loaded = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		loaded.setGear("weapon:11,chest:22");
		for (int itemId : new int[]
		{
			10,
			12,
			50,
			14,
			15,
			20,
			21,
			23
		})
		{
			loaded.getItems().takeIn(itemId, 1L);
		}
		final List<DecisionLog.Event> trip = new ArrayList<>();
		ColdLife.advance(loaded, 0L, 0L, context, trip);
		check("a nearly full bag sends it to town", ColdLife.ESCAPING.equals(loaded.getActivity()) && trip.stream().anyMatch(e -> e.text().contains("Bag nearly full (8 of 10 slots)")));

		// Its adena is never part of the bag: a full bag, leaving loot and selling never take any.
		final ColdBot purse = bot(15, "Near Woods", 12_345L, 10L, 2L, 5000);
		purse.setGear("weapon:11,chest:22");
		purse.getItems().takeIn(12, 1L);
		purse.getItems().takeIn(50, 1L);
		ColdLife.pickUp(purse, Map.of(IRON_ORE, 5L, 10, 1L), storageContext(2, null), new ArrayList<>());
		check("a full bag never touches its adena", purse.getAdena() == 12_345L);
		ColdLife.sellItems(purse, alpha, context, new ArrayList<>());
		check("selling only adds to its adena", purse.getAdena() == (12_345L + 2000L + 750L));

		// Without item storage the old loot value stays as it was.
		final ColdBot plain = bot(15, "Near Woods", 0L, 10L, 2L, 5000);
		plain.setGear("weapon:10,chest:22");
		check("no storage keeps the loot value", (ColdLife.findDrops(plain, List.of(12), gearContext(), new ArrayList<>()) == 2000L) && plain.getItems().isEmpty());
	}

	/** A Merchant who only answers for one hunter's order and its recipe. */
	private static ColdLife.Workshop orderWorkshop(GearOrders.Order[] order, GearCrafting.Recipe recipe)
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

	private static void testGearShopSafety() throws Exception
	{
		// Plenty of adena and an empty head slot: the Helmet on sale is gear the filter keeps off players, so it is never
		// planned for and never bought, even though everything else it could afford is.
		final ColdLife.Context context = gearContext();
		final ColdBot bot = bot(15, "Near Woods", 60_000L, 10L, 2L, 5000);
		bot.setGear("weapon:10,chest:20,legs:21");
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.advance(bot, 0L, 0L, context, log);
		runUntil(bot, 0L, context, log, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("the rich bot went shopping", bot.getGear().contains("weapon:11"));
		check("gear the filter rejects is never bought from a shop", !bot.getGear().contains("head:") && log.stream().noneMatch(e -> e.text().contains("Helmet") && !e.text().startsWith("Sold")));

		final ColdBot helmetOnly = bot(15, "Near Woods", 60_000L, 10L, 2L, 5000);
		helmetOnly.setGear("weapon:11,chest:24,shield:30,ring1:41,ring2:41");
		final List<DecisionLog.Event> wait = new ArrayList<>();
		ColdLife.advance(helmetOnly, 0L, 0L, context, wait);
		check("nor does it plan a trip for it", ColdLife.HUNTING.equals(helmetOnly.getActivity()) && wait.stream().noneMatch(e -> e.text().contains("Helmet")));
	}

	/** FPC-357: a weapon bought before the filter knew it was an NPC weapon is sold on the next visit and replaced. */
	private static void testNotPlayerWeaponSold() throws Exception
	{
		final ColdLife.Context context = gearContext(Set.of(15));
		final ColdBot bot = bot(15, "Near Woods", 30_000L, 10L, 2L, 5000);
		bot.setGear("weapon:15,chest:20,legs:21");
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.advance(bot, 0L, 0L, context, log);
		runUntil(bot, 0L, context, log, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("the NPC weapon is sold", !bot.getGear().contains("weapon:15") && log.stream().anyMatch(e -> e.text().startsWith("Sold its old Two-Hander")));
		check("and a player weapon bought in its place", bot.getGear().contains("weapon:11"));

		final ColdLife.Context plain = gearContext();
		final ColdBot keeps = bot(15, "Near Woods", 30_000L, 10L, 2L, 5000);
		keeps.setGear("weapon:15,chest:20,legs:21");
		final List<DecisionLog.Event> keepLog = new ArrayList<>();
		ColdLife.advance(keeps, 0L, 0L, plain, keepLog);
		runUntil(keeps, 0L, plain, keepLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a player weapon is kept", keeps.getGear().contains("weapon:15"));
	}

	/** A bot whose gear is held for a test (the test-gear module) changes none of it: no dropped chest, no town visit. */
	private static void testHeldGearKept() throws Exception
	{
		// A dropped D light chest the armor table ranks above its heavy one for its role (the cross-type path of the drops).
		final Map<Integer, LivingGear.Piece> d = new HashMap<>(PIECES);
		d.put(60, new LivingGear.Piece(60, "Heavy D Chest", LivingGear.Kind.CHEST, 1, "HEAVY", false, false, false, 0, 0, 40, 0, 5000L));
		d.put(61, new LivingGear.Piece(61, "Light D Chest", LivingGear.Kind.CHEST, 1, "LIGHT", false, false, false, 0, 0, 35, 0, 5000L));
		final GearRules.Armor table = GearRules.table(List.of("HEAVY D 61 100 100", "HEAVY D 60 80 80", "TANK D 61 100 100", "TANK D 60 80 80"), chest -> Set.of());
		final ColdLife.Context base = gearContext();
		final ColdLife.GearShop shop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return d::get;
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

			@Override
			public GearRules.Armor armor()
			{
				return table;
			}
		};
		final ColdLife.Context drops = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), null, level -> 0L, null, null, shop);
		ColdLife.setGearRules(GearRules.Params.defaults());
		try
		{
			final ColdBot free = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
			free.setGear("weapon:13,chest:60");
			ColdLife.findDrops(free, List.of(61), drops, new ArrayList<>());
			check("a free bot puts on the dropped chest of the other armor type its role ranks higher", free.getGear().contains("chest:61"));
			final ColdBot held = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
			held.setGear("weapon:13,chest:60");
			ColdLife.holdGear(held.getId(), true);
			ColdLife.findDrops(held, List.of(61), drops, new ArrayList<>());
			check("a held bot does not put it on", "weapon:13,chest:60".equals(held.getGear()));
		}
		finally
		{
			ColdLife.holdGear(1L, false);
			ColdLife.setGearRules(null);
		}

		// In town for potions: a free bot sells a weapon now known not to be player gear (FPC-357); a held one keeps it.
		final ColdLife.Context npcWeapon = gearContext(Set.of(15));
		final ColdBot sells = bot(15, "Near Woods", 30_000L, 0L, 2L, 5000);
		sells.setGear("weapon:15,chest:20,legs:21");
		final List<DecisionLog.Event> sellLog = new ArrayList<>();
		ColdLife.advance(sells, 0L, 0L, npcWeapon, sellLog);
		runUntil(sells, 0L, npcWeapon, sellLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a free bot in town for potions sells the NPC weapon", !sells.getGear().contains("weapon:15"));
		final ColdBot keeps = bot(15, "Near Woods", 30_000L, 0L, 2L, 5000);
		keeps.setGear("weapon:15,chest:20,legs:21");
		final ColdBot shadow = bot(20, "Near Woods", 30_000L, 0L, 2L, 5000);
		ColdLife.holdGear(keeps.getId(), true);
		try
		{
			final List<DecisionLog.Event> keepLog = new ArrayList<>();
			ColdLife.advance(keeps, 0L, 0L, npcWeapon, keepLog);
			runUntil(keeps, 0L, npcWeapon, keepLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
			check("a held bot in town keeps it", (keeps.getShoppedAt() > 0L) && "weapon:15,chest:20,legs:21".equals(keeps.getGear()) && keepLog.stream().noneMatch(e -> e.text().startsWith("Sold its old")));

			// A held bot's shadow weapon does not wear out on a town visit (the free one does: testShadowCoupons).
			final ColdLife.Context coupons = couponContext(0L);
			shadow.setGear("weapon:16,chest:20,legs:21");
			shadow.setShoppedAt(1L);
			ColdLife.holdGear(shadow.getId(), true);
			final List<DecisionLog.Event> shadowLog = new ArrayList<>();
			ColdLife.advance(shadow, 7_200_000L, 0L, coupons, shadowLog);
			runUntil(shadow, 7_200_000L, coupons, shadowLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
			check("a held bot's shadow weapon does not wear out in town", (shadow.getShoppedAt() > 1L) && shadow.getGear().contains("weapon:16") && shadowLog.stream().noneMatch(e -> e.text().endsWith("wore out")));
		}
		finally
		{
			ColdLife.holdGear(1L, false);
			ColdLife.holdGear(shadow.getId(), false); // a throw above must not leave the static hold behind
		}
	}

	private static void testGearTripBudget() throws Exception
	{
		// The same bot saving up for a sword, far from town and close to it. Far away the trip costs its one scroll, so
		// the plan sets 400 aside for a new one; close by it walks, keeps the scroll and has those 400 to spend.
		final ColdLife.Context context = gearContext();
		final ColdBot far = bot(15, "Near Woods", 4800L, 10L, 1L, 5000);
		far.setGear("weapon:10,chest:22,legs:23");
		final List<DecisionLog.Event> farLog = new ArrayList<>();
		ColdLife.advance(far, 0L, 0L, context, farLog);
		final ColdBot near = bot(15, "Near Woods", 4800L, 10L, 1L, 2000);
		near.setGear("weapon:10,chest:22,legs:23");
		final List<DecisionLog.Event> nearLog = new ArrayList<>();
		ColdLife.advance(near, 0L, 0L, context, nearLog);
		check("a trip by scroll sets a new scroll aside", farLog.stream().anyMatch(e -> e.text().endsWith("it can spend 250")));
		check("a walk to a close town keeps the scroll and its price", nearLog.stream().anyMatch(e -> e.text().endsWith("it can spend 650")));
	}

	private static void testBotStores() throws Exception
	{
		// Pick and price: surplus beyond what it keeps, priced, listable, dearest lines first, capped.
		final Map<Integer, Long> held = new HashMap<>(Map.of(100, 10L, 101, 3L, 102, 5L, 103, 1L, 104, 50L, 105, 2L));
		final Map<Integer, Long> keep = Map.of(101, 3L, 102, 2L);
		final java.util.function.IntToLongFunction price = id -> (id == 103) ? 0L : id * 2L;
		final List<BotStores.Line> lines = BotStores.sellLines(held, keep, price, id -> id != 105, 3);
		check("a store lists the surplus beyond what the bot keeps, the dearest lines first, within the line limit", (lines.size() == 3) && (lines.get(0).itemId() == 104) && (lines.get(0).count() == 50L) && (lines.get(1).itemId() == 100) && (lines.get(2).itemId() == 102) && (lines.get(2).count() == 3L));
		check("kept, unpriced and junk-only items are never listed", BotStores.sellLines(held, keep, price, id -> id != 105, 10).stream().noneMatch(l -> (l.itemId() == 101) || (l.itemId() == 103) || (l.itemId() == 105)));
		check("a BUY store asks for the shots it lacks within half its spendable adena, only when the shelf cannot serve it", (BotStores.buyLine(1463, 400L, 50L, 0L, 11L, 2000L).count() == 90L) && (BotStores.buyLine(1463, 400L, 50L, 60L, 11L, 2000L) == null) && (BotStores.buyLine(1463, 30L, 50L, 0L, 11L, 2000L) == null) && (BotStores.buyLine(1463, 400L, 50L, 0L, 11L, 300L) == null));

		// Manufacture store: the dearest products first, fee a tenth of one craft's value (at least 1), unpriced recipes and extra lines dropped.
		final List<BotStores.Line> crafts = BotStores.craftLines(Map.of(1804, 1000L, 1805, 5000L, 3953, 0L, 3954, 4L, 3955, 300L), 3);
		check("a manufacture store lists the dearest recipes first at a tenth of the craft's value, at least 1 adena, never an unpriced one, within the line limit", (crafts.size() == 3) && (crafts.get(0).itemId() == 1805) && (crafts.get(0).price() == 500L) && (crafts.get(1).itemId() == 1804) && (crafts.get(1).price() == 100L) && (crafts.get(2).itemId() == 3955) && (crafts.get(2).price() == 30L) && (BotStores.craftLines(Map.of(3954, 4L), 3).get(0).price() == 1L) && BotStores.craftLines(Map.of(3953, 0L), 3).isEmpty());
		check("an idle bot buys the shelf's batch within half its spendable adena", (BotStores.shelfCount(400L, 50L, 120L, 11L, 2000L) == 90L) && (BotStores.shelfCount(400L, 50L, 70L, 11L, 5000L) == 70L) && (BotStores.shelfCount(400L, 50L, 30L, 11L, 5000L) == 0L) && (BotStores.shelfCount(40L, 50L, 300L, 11L, 5000L) == 0L) && (BotStores.shelfCount(400L, 50L, 300L, 0L, 5000L) == 0L));

		// Closing a live store: after a partial sale only the unsold units come back, once; a store that never went live returns all it staged.
		final List<BotStores.Line> staged = List.of(new BotStores.Line(100, 10L, 20L), new BotStores.Line(104, 5L, 8L));
		final Map<Integer, Long> afterSale = BotStores.closeBack(true, staged, Map.of(100, 6L, 104, 5L)); // four of item 100 were bought
		check("a store closed after a partial sale returns exactly the unsold units", (afterSale.get(100) == 6L) && (afterSale.get(104) == 5L) && (afterSale.size() == 2));
		check("a sold-out live store returns nothing, and a store that never went live returns everything staged", BotStores.closeBack(true, staged, Map.of()).isEmpty() && (BotStores.closeBack(false, staged, Map.of()).get(100) == 10L));

		// Cold side: AFK in town lists the surplus out of the bag; leaving town takes back what is unsold, once.
		final Map<Integer, Long> listed = new HashMap<>();
		final ColdLife.Storage storage = new ColdLife.Storage()
		{
			private boolean _open;

			@Override
			public BotItems.Catalog catalog()
			{
				return new BotItems.Catalog()
				{
					@Override
					public long vendorPrice(int itemId)
					{
						return 5L;
					}

					@Override
					public boolean stackable(int itemId)
					{
						return true;
					}
				};
			}

			@Override
			public int carryLimit(ColdBot bot)
			{
				return 20;
			}

			@Override
			public int warehouseLimit(ColdBot bot)
			{
				return 100;
			}

			@Override
			public String name(int itemId)
			{
				return "Item " + itemId;
			}

			@Override
			public int futureGearLevels()
			{
				return 5;
			}

			@Override
			public BotItems.Market market(ColdBot bot, String town)
			{
				return new BotItems.Market()
				{
					@Override
					public long room(int itemId)
					{
						return 100L;
					}

					@Override
					public boolean vendorOnly(int itemId)
					{
						return false;
					}
				};
			}

			@Override
			public long usedPrice(int itemId)
			{
				return 20L;
			}

			@Override
			public boolean storeOpen(ColdBot bot)
			{
				return _open;
			}

			@Override
			public boolean openStore(ColdBot bot, String town, List<BotStores.Line> sell, List<BotStores.Line> buy)
			{
				sell.forEach(l -> listed.merge(l.itemId(), l.count(), Long::sum));
				_open = true;
				return true;
			}

			@Override
			public Map<Integer, Long> closeStore(ColdBot bot)
			{
				_open = false;
				listed.put(IRON_ORE, listed.get(IRON_ORE) - 4L); // four sold meanwhile
				return new HashMap<>(listed);
			}
		};
		final ColdLife.Context base = context(0);
		final ColdLife.Context context = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), base.gear(), base.combat(), null, storage);
		final ColdBot idler = bot(15, "Near Woods", 5000L, 10L, 1L, 0);
		idler.setTown("Alpha");
		idler.setActivity(ColdLife.AFK);
		idler.setLeg(org.l2jmobius.gameserver.livingpop.TravelLeg.stay(new org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point(0, 0, 0), 0L, 600_000L));
		idler.getItems().takeIn(IRON_ORE, 10L);
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.advance(idler, 1000L, 1000L, context, log);
		check("an idle bot in town lists its surplus: it leaves the bag and the log says so", (listed.getOrDefault(IRON_ORE, 0L) == 10L) && (idler.getItems().held().getOrDefault(IRON_ORE, 0L) == 0L) && log.stream().anyMatch(e -> e.text().startsWith("Opened a private store in Alpha")));
		ColdLife.advance(idler, 2000L, 1000L, context, new ArrayList<>());
		check("it lists once while the break lasts", listed.get(IRON_ORE) == 10L);
		idler.setActivity(ColdLife.HUNTING);
		idler.setLeg(null);
		final List<DecisionLog.Event> closed = new ArrayList<>();
		ColdLife.advance(idler, 3000L, 1000L, context, closed);
		check("when the break is over the store closes and only the unsold six are back in the bag", (idler.getItems().held().getOrDefault(IRON_ORE, 0L) == 6L) && closed.stream().anyMatch(e -> e.text().startsWith("Closed its private store")));
	}

	/** The castle manor: the server's sow and harvest chances, whether manor work pays against the kills it costs, and selling crops under the manager's list. */
	private static void testManorPlanner() throws Exception
	{
		check("a plain seed on a monster of its level takes 90 times in 99", ManorPlanner.sowChance(10, false, 10, 10) == (90 / 99.0));
		check("an alternative seed takes 20 in 99, and less 5 for each level the monster is out of the seed's window and the player's reach", (ManorPlanner.sowChance(10, true, 10, 10) == (20 / 99.0)) && (ManorPlanner.sowChance(10, false, 10, 0) == (40 / 99.0)));
		check("a harvest is sure within 5 levels and loses 5 for each level past that", (ManorPlanner.harvestChance(10, 15) == 1.0) && (ManorPlanner.harvestChance(10, 20) == (75 / 99.0)));
		check("a harvest brings the strong type multiplier, one more per level over the seed's plus 5, times the rate", (ManorPlanner.cropsPerHarvest(1, 10, 10, 1) == 1L) && (ManorPlanner.cropsPerHarvest(2, 20, 10, 1) == 7L) && (ManorPlanner.cropsPerHarvest(1, 10, 10, 3) == 3L));

		// Does it pay: the gain a kill brings against the kills the casts cost (g beats f times V).
		check("manor work that gains more than the kill time it costs pays", ManorPlanner.pays(20.0, 3.0, 20.0, 100.0));
		check("the same work does not pay when the kills it costs are worth more", !ManorPlanner.pays(20.0, 3.0, 20.0, 200.0));
		check("nothing gained never pays", !ManorPlanner.pays(0.0, 0.0, 20.0, 100.0));
		final ManorPlanner.Seed seed = new ManorPlanner.Seed(5016, 5073, 10, false, 5L, 8100L);
		final List<ManorPlanner.Mob> ground = List.of(new ManorPlanner.Mob(10, 1, 1.0, true));
		final java.util.function.IntToLongFunction vendor = id -> 25L;
		final ManorPlanner.Plan paying = ManorPlanner.choose(List.of(seed), Map.of(), vendor, ground, 10, 1, 3.0, 100.0);
		check("a seed whose crops sell for 25 and cost 5 is sown by a hunter whose kills are worth 100 each", (paying != null) && (paying.seed() == seed) && (paying.sown() > 0.99) && (paying.cropsPerSow() > 0.9));
		check("and not by one whose kills are worth 150", ManorPlanner.choose(List.of(seed), Map.of(), vendor, ground, 10, 1, 3.0, 150.0) == null);
		check("nor in a zone with no monster a seed can be sown on", ManorPlanner.choose(List.of(seed), Map.of(), vendor, List.of(new ManorPlanner.Mob(10, 1, 1.0, false)), 10, 1, 3.0, 100.0) == null);
		check("the Sowing skill's rest limits sowing to a seed every ten seconds", ManorPlanner.plan(seed, 25.0, ground, 10, 1, 5.0).sown() == 0.5);
		check("it keeps all its kill time without seeds, and gives up some with them", (ManorPlanner.timeShare(paying, 0L, 3.0, 60.0) == 1.0) && (ManorPlanner.timeShare(paying, 1000L, 3.0, 60.0) < 0.9));
		final ManorPlanner.Procure open = new ManorPlanner.Procure(5073, 50L, 50L, 1864, 100L, 50L);
		check("a manager who takes the crop is worth the vendor's price plus what his price adds, as much as his list covers an hour of crops", (ManorPlanner.cropWorth(open, 20L, 100.0) == 22.5) && (ManorPlanner.cropWorth(null, 20L, 100.0) == 20.0));

		// Selling under the manager's list: no more than he still takes, in whole reward items, only the crops they need, and not below the vendor.
		final ManorPlanner.Procure list = new ManorPlanner.Procure(5073, 50L, 100L, 1864, 100L, 50L);
		final ManorPlanner.Sale capped = ManorPlanner.sell(1000L, list, 25L);
		check("a sale stops at what the manager still takes", (capped.crops() == 100L) && (capped.rewards() == 50L) && (capped.adena() == 2500L));
		final ManorPlanner.Sale odd = ManorPlanner.sell(3L, list, 25L);
		check("three crops make one item with two of them: the third is kept", (odd.crops() == 2L) && (odd.rewards() == 1L));
		check("one crop is worth less than one item: no sale", ManorPlanner.sell(1L, list, 25L).crops() == 0L);
		check("a vendor who pays more for the crops than the items fetch gets them", ManorPlanner.sell(100L, new ManorPlanner.Procure(5073, 30L, 100L, 1864, 100L, 50L), 25L).crops() == 0L);
		check("a list with nothing left buys nothing", ManorPlanner.sell(100L, new ManorPlanner.Procure(5073, 50L, 0L, 1864, 100L, 50L), 25L).crops() == 0L);

		// The steward serves only a castle nobody owns: an owner is credited for the lists at every rollover.
		check("the steward stocks an empty ownerless castle and refills a drained one when due", (ManorPlanner.steward(false, true, false, false) == ManorPlanner.Steward.STOCK) && (ManorPlanner.steward(false, false, true, true) == ManorPlanner.Steward.REFILL) && (ManorPlanner.steward(false, false, false, true) == ManorPlanner.Steward.NONE));
		check("the steward never stocks or refills an owned castle, and clears its own lists once an owner appears", (ManorPlanner.steward(true, true, true, false) == ManorPlanner.Steward.NONE) && (ManorPlanner.steward(true, false, true, false) == ManorPlanner.Steward.NONE) && (ManorPlanner.steward(true, false, false, true) == ManorPlanner.Steward.CLEAR));

		// Seeds and the Harvester are kept whatever the manor does (a zone without a castle, maintenance), so the vendor never gets them at half price.
		ColdLife.setManor(new ColdLife.Manor()
		{
			public int castleOfZone(String zone) { return 0; }
			public int castleOfTown(String town) { return 0; }
			public String castleName(int castle) { return "none"; }
			public List<ManorPlanner.Mob> mobs(String zone) { return List.of(); }
			public boolean isSeed(int itemId) { return itemId == 5016; }
			public List<ManorPlanner.Seed> seeds(int castle) { return List.of(); }
			public Map<Integer, ManorPlanner.Procure> procures(int castle) { return Map.of(); }
			public int rate() { return 1; }
			public long vendorPrice(int itemId) { return 0L; }
			public long harvesterPrice() { return 500L; }
			public long buySeeds(int castle, int seedId, long count) { return 0L; }
			public long[] sellCrops(int castle, int cropId, long count) { return new long[] { 0L, 0L, 0L }; }
		});
		final ColdBot farmer = bot(15, "Near Woods", 4800L, 10L, 1L, 2000);
		farmer.getItems().takeIn(5016, 40L);
		farmer.getItems().takeIn(ManorPlanner.HARVESTER, 1L);
		farmer.getItems().takeIn(5017, 7L); // a seed this stub does not know
		final Map<Integer, Long> kept = ColdLife.keep(farmer, storageContext(20, null));
		ColdLife.setManor(null);
		check("a bot keeps its seeds and Harvester even in a zone with no castle, and not what is no seed", (kept.getOrDefault(5016, 0L) == 40L) && (kept.getOrDefault(ManorPlanner.HARVESTER, 0L) == 1L) && !kept.containsKey(5017));
	}

	private static void testDecisionGuardrails() throws Exception
	{
		// Potions: no stock means none for anyone, and light classes drink in step with what they carry.
		check("no potion stock gives light classes none either", (LivingSupplies.potionStockFor(10, 0) == 0) && (LivingSupplies.potionStockFor(9, 1) == 1));
		check("potion use follows the role", (LivingSupplies.potionUseFactor(4) == 1.5) && (LivingSupplies.potionUseFactor(0) == 1.0) && (LivingSupplies.potionUseFactor(10) == 0.5) && (LivingSupplies.potionUseFactor(9) == 0.5));

		// Weighing potions against resting: a bot drinks where the kills it gains pay for the potions, and rests for the rest.
		final java.util.function.DoubleUnaryOperator flatGain = p -> 2.0 + (6.0 * Math.min(1.0, p / 100.0));
		final java.util.function.DoubleUnaryOperator fadingGain = p -> 2.0 + (6.0 * Math.sqrt(Math.min(1.0, p / 100.0)));
		check("potions that pay for themselves are all drunk", PotionPlanner.choose(flatGain, 100.0, 10.0, 20.0) == 100.0);
		check("potions that cost more than the kills they add are not: the bot rests", PotionPlanner.choose(flatGain, 100.0, 10.0, 100.0) == 0.0);
		check("with fading returns it drinks some and rests for the rest", PotionPlanner.choose(fadingGain, 100.0, 10.0, 30.0) == 25.0);
		check("with no value or price known it drinks what it needs, and nothing when it needs none", (PotionPlanner.choose(flatGain, 100.0, 0.0, 30.0) == 100.0) && (PotionPlanner.choose(flatGain, 100.0, 10.0, 0.0) == 100.0) && (PotionPlanner.choose(flatGain, 0.0, 10.0, 30.0) == 0.0));

		// The Beast Farm: the script's growth steps, which spice each beast eats, and when feeding pays or a hot bot may feed.
		check("beast stages follow the script's ids", (BeastFeeding.stage(21451) == 0) && (BeastFeeding.stage(21452) == 1) && (BeastFeeding.stage(21459) == 1) && (BeastFeeding.stage(21460) == 2) && (BeastFeeding.stage(21467) == 2) && (BeastFeeding.stage(21468) == 3) && (BeastFeeding.stage(21470) == 0) && (BeastFeeding.stage(21489) == 0) && (BeastFeeding.stage(21507) == 3) && (BeastFeeding.stage(21826) == 3) && (BeastFeeding.stage(21450) == -1));
		check("a stage-1 or 2 beast eats only the spice it grew on", (BeastFeeding.spiceFor(21452) == BeastFeeding.GOLDEN_SPICE) && (BeastFeeding.spiceFor(21455) == BeastFeeding.GOLDEN_SPICE) && (BeastFeeding.spiceFor(21456) == BeastFeeding.CRYSTAL_SPICE) && (BeastFeeding.spiceFor(21460) == BeastFeeding.GOLDEN_SPICE) && (BeastFeeding.spiceFor(21464) == BeastFeeding.CRYSTAL_SPICE) && (BeastFeeding.spiceFor(21451) == BeastFeeding.GOLDEN_SPICE) && (BeastFeeding.spiceFor(21468) == 0));
		check("raising a beast takes 1 + 2.5 + 4 spices, an hour of a tamed beast 60 + two raisings", (Math.abs(BeastFeeding.spicesToRaise() - 7.5) < 1e-9) && (Math.abs(BeastFeeding.spicesPerBeastHour(30.0) - 90.0) < 1e-9));
		check("a beast that adds kills worth more than its spices is kept; one that adds none is not", (BeastFeeding.spicesPerHour(3.0, 2.0, 100.0, 50.0, 30.0) > 0.0) && (BeastFeeding.spicesPerHour(2.0, 2.0, 100.0, 50.0, 30.0) == 0.0));
		check("a hot bot feeds a stage-0 beast, and a higher one only if it raised it", BeastFeeding.feedNow(21451, 0, false, false, 5L) && !BeastFeeding.feedNow(21460, 0, false, false, 5L) && BeastFeeding.feedNow(21460, 1, true, false, 5L));
		check("a hot bot never feeds past the cap, with a real player by, with no spice or a grown beast", !BeastFeeding.feedNow(21451, BeastFeeding.MAX_FEEDS_PER_BEAST, false, false, 5L) && !BeastFeeding.feedNow(21451, 0, false, true, 5L) && !BeastFeeding.feedNow(21451, 0, false, false, 0L) && !BeastFeeding.feedNow(21468, 0, true, false, 5L));

		// Buying spices: only near the farm, only when the beast's buffs pay, cut to the budget and the purse, less what it holds.
		check("a point in the farm is near it, Valley of Saints is not", BeastFeeding.nearFarm(53663, -83971) && !BeastFeeding.nearFarm(70000, -50000));
		final String farmXml = "<zones><town name=\"Rune\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/></town>" //
			+ "<zone name=\"Wild Beast Pastures: Area 1\" ground=\"Wild Beast Pastures\" minLevel=\"66\" maxLevel=\"68\"><teleport town=\"Rune\" x=\"43805\" y=\"-88010\" z=\"0\" fee=\"4800\"/><spot x=\"45831\" y=\"-88806\" z=\"0\"/></zone>" //
			+ "<zone name=\"Wild Beast Pastures: Area 2\" ground=\"Wild Beast Pastures\" minLevel=\"68\" maxLevel=\"70\"><teleport town=\"Rune\" x=\"43805\" y=\"-88010\" z=\"0\" fee=\"4800\"/><spot x=\"49163\" y=\"-90702\" z=\"0\"/></zone>" //
			+ "<zone name=\"Valley of Saints\" ground=\"Valley of Saints\" minLevel=\"66\" maxLevel=\"70\"><teleport town=\"Rune\" x=\"70000\" y=\"-50000\" z=\"0\" fee=\"900\"/><spot x=\"70000\" y=\"-50000\" z=\"0\"/></zone></zones>";
		final ZoneCatalog farmCatalog = ZoneCatalog.parse(farmXml);
		final ColdLife.Context farmLife = new ColdLife.Context(farmCatalog, supply(), new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0), (level, tier) -> prices(), new HashMap<>(), new Random(7));
		final ColdBot farmer = bot(68, "Wild Beast Pastures: Area 2", 1_000_000L, 0L, 0L, 0);
		farmer.setKillRate(3.0);
		farmer.setIncomeRate(100000.0);
		final ColdBot elsewhere = bot(68, "Valley of Saints", 1_000_000L, 0L, 0L, 0);
		elsewhere.setKillRate(3.0);
		elsewhere.setIncomeRate(100000.0);
		check("a bot in any Beast Farm area wants spices, one in another ground does not", ColdLife.huntsBeastFarm(farmer, farmCatalog) && (ColdLife.spicesToBuy(farmer, farmLife, 50L) > 0L) && !ColdLife.huntsBeastFarm(elsewhere, farmCatalog) && (ColdLife.spicesToBuy(elsewhere, farmLife, 50L) == 0L));
		final ColdBot keeper = bot(68, "Wild Beast Pastures: Area 1", 1_000_000L, 0L, 0L, 0);
		keeper.getItems().takeIn(BeastFeeding.GOLDEN_SPICE, 5);
		final ColdBot spiceless = bot(68, "Wild Beast Pastures: Area 1", 1_000_000L, 0L, 0L, 0);
		final ColdBot strayed = bot(68, "Valley of Saints", 1_000_000L, 0L, 0L, 0);
		strayed.getItems().takeIn(BeastFeeding.GOLDEN_SPICE, 5);
		check("a cold bot has its tamed beast's buffs only with spices on a farm ground", ColdLife.beastFed(keeper, farmCatalog) && !ColdLife.beastFed(spiceless, farmCatalog) && !ColdLife.beastFed(strayed, farmCatalog));
		final ColdBot stored = bot(68, "Wild Beast Pastures: Area 1", 1_000_000L, 0L, 0L, 0);
		stored.setKillRate(3.0);
		stored.setIncomeRate(100000.0);
		stored.setItems(BotItems.decode(null, BeastFeeding.GOLDEN_SPICE + ":100"));
		check("spices kept in the warehouse still feed the beast and count against the buy", ColdLife.beastFed(stored, farmCatalog) && (ColdLife.spicesToBuy(stored, farmLife, 50L) == 0L));
		final ZoneCatalog.Zone pasture = farmCatalog.zone("Wild Beast Pastures: Area 1");
		final ZoneChooser.Situation fine = new ZoneChooser.Situation(68, "Elf", pasture, farmCatalog.town("Rune"), 1_000_000L, null, 0, null, false, true, null, zone -> 1.0);
		final ZoneChooser.Situation losing = new ZoneChooser.Situation(68, "Elf", pasture, farmCatalog.town("Rune"), 1_000_000L, null, 0, null, false, true, null, zone -> -1.0);
		final ZoneChooser.Situation warned = new ZoneChooser.Situation(68, "Elf", pasture, farmCatalog.town("Rune"), 1_000_000L, null, 0, null, false, true, "Wild Beast Pastures", zone -> 1.0);
		check("the area-walk cooldown never holds a bot in a zone it loses experience in, or died in", !ColdLife.mustLeave(fine, pasture) && ColdLife.mustLeave(losing, pasture) && ColdLife.mustLeave(warned, pasture));
		check("it buys nothing away from the farm or with no kills known", (BeastFeeding.toBuy(false, 3.0, 1000.0, 50L, 100.0, 0L, 100000L) == 0L) && (BeastFeeding.toBuy(true, 0.0, 1000.0, 50L, 100.0, 0L, 100000L) == 0L));
		check("it buys an hour of spices when the buffs pay, none when kills are worth too little", (BeastFeeding.toBuy(true, 3.0, 1000.0, 50L, 100.0, 0L, 100000L) == 90L) && (BeastFeeding.toBuy(true, 3.0, 10.0, 50L, 100.0, 0L, 100000L) == 0L));
		check("the budget, the purse and the stock it holds cut the buy", (BeastFeeding.toBuy(true, 3.0, 1000.0, 50L, 40.0, 0L, 100000L) == 40L) && (BeastFeeding.toBuy(true, 3.0, 1000.0, 50L, 100.0, 0L, 1000L) == 20L) && (BeastFeeding.toBuy(true, 3.0, 1000.0, 50L, 100.0, 85L, 100000L) == 5L));

		// Which potion to drink: the cheapest per HP that keeps up with the need (prices as in the item data: 90 / 330 / 900).
		final java.util.function.IntToLongFunction shopPrice = id -> (id == 1060) ? 90L : (id == 1061) ? 330L : (id == 1539) ? 900L : 0L;
		check("a small need takes the potion cheapest for its HP", LivingSupplies.bestPotion(40, 50.0, shopPrice).itemId() == 1060);
		check("a need the small potion cannot keep up with takes the next", LivingSupplies.bestPotion(40, 200.0, shopPrice).itemId() == 1061);
		check("a need only the biggest keeps up with takes the Greater potion", LivingSupplies.bestPotion(40, 500.0, shopPrice).itemId() == 1539);
		check("below level 20 only the Lesser potion", LivingSupplies.bestPotion(12, 500.0, shopPrice).itemId() == 1060);
		check("no price known gives none", LivingSupplies.bestPotion(40, 50.0, id -> 0L) == null);
		check("a unit of potion costs the HP it heals over the potion's", (LivingSupplies.unitPrice(LivingSupplies.bestPotion(40, 200.0, shopPrice), 40, 330L) == 330L) && (LivingSupplies.unitPrice(LivingSupplies.bestPotion(40, 50.0, shopPrice), 40, 90L) == 270L) && (LivingSupplies.unitPrice(LivingSupplies.bestPotion(40, 500.0, shopPrice), 40, 900L) == 432L));
		check("the reuse delay caps the units an hour by the biggest potion", (LivingSupplies.potionThroughput(40) == 750.0) && (LivingSupplies.potionThroughput(12) == 360.0));

		// Mystics fire spiritshots of their grade, at their own rate.
		check("mystics are told apart from archers", LivingSupplies.isMystic(10) && !LivingSupplies.isMystic(9) && LivingSupplies.isLight(9));
		check("a mystic buys spiritshots of its grade", (LivingSupplies.shotIdFor(10, 0) == 2509) && (LivingSupplies.shotIdFor(10, 40) == 2511) && (LivingSupplies.shotIdFor(0, 40) == 1464));
		check("its stock follows its own rate", SupplyPlanner.soulshotTarget(true, supply().withSoulshotsPerKill(2.0)) == 720L);
		final GoalPlanner.Plan spirits = GoalPlanner.plan(new GoalPlanner.View(20, 20_000L, 10L, 10L, 2L, 2, true, "Near Woods", 10, 20, null), prices(), supply().withSoulshotsPerKill(2.0), true);
		check("a mystic's plan says spiritshots", GoalPlanner.describe(spirits).contains("Spiritshots low"));

		// A shot minimum above half the stock shrinks to half, so a small stock still restocks.
		final SupplyPlanner.Params small = new SupplyPlanner.Params(10, 0.25, 1, 0.2, 2, 500L, 250L, 0.10, 12.0, 6.0, 50_000L, 10, 200L);
		check("the shot minimum is at most half the stock", SupplyPlanner.soulshotMinPurchase(true, small) == 36L);
		check("a small stock still buys shots", SupplyPlanner.shop(10, 100_000L, 2L, 10L, 0L, 1, true, prices(), small).soulshots() == 72L);

		// Zones: a bot stays in a zone at its limit, and leaves only once it is clearly over.
		final ZoneCatalog catalog = catalog();
		final ZoneCatalog.Town alpha = catalog.town("Alpha");
		final Map<String, Integer> atLimit = new HashMap<>();
		// Near Woods spawns 4 monsters, so it takes 3 bots however high ZoneCapacity is (FPC-438: one bot per two monsters, at least 3).
		atLimit.put("Near Woods", 3);
		check("keeps a zone at its limit", "Near Woods".equals(ZoneChooser.choose(new ZoneChooser.Situation(16, "Elf", catalog.zone("Near Woods"), alpha, 100_000L, atLimit, 8), catalog, null).zone().name()));
		atLimit.put("Near Woods", 4);
		check("leaves one a quarter over (and at least one) over its limit", "Far Hills".equals(ZoneChooser.choose(new ZoneChooser.Situation(16, "Elf", catalog.zone("Near Woods"), alpha, 100_000L, atLimit, 8), catalog, null).zone().name()));
		final ZoneChooser.Choice walk = ZoneChooser.walkFallback(new ZoneChooser.Situation(25, "Elf", null, alpha, 0L, null, 8), catalog);
		check("the broke walk goes to the nearest fitting zone", (walk != null) && "Far Hills".equals(walk.zone().name()) && (walk.way() == ZoneChooser.Way.WALK) && (walk.fee() == 0L));
		final Map<String, Integer> fullHills = new HashMap<>();
		fullHills.put("Far Hills", 8);
		check("and prefers one that is not full", "Beyond".equals(ZoneChooser.walkFallback(new ZoneChooser.Situation(25, "Elf", null, alpha, 0L, fullHills, 8), catalog).zone().name()));
		// FPC-297: a bot that has outgrown every zone on its land takes the highest one below its level, not none.
		final ZoneChooser.Choice outgrown = ZoneChooser.walkFallback(new ZoneChooser.Situation(31, "Elf", null, alpha, 0L, null, 8), catalog);
		check("outgrown every zone: walks to the highest one below its level", (outgrown != null) && "Beyond".equals(outgrown.zone().name()) && (outgrown.way() == ZoneChooser.Way.WALK));
		final ZoneCatalog isles = ZoneCatalog.parse(ISLAND_XML);
		check("and none on an island with nothing it can hunt", ZoneChooser.walkFallback(new ZoneChooser.Situation(5, "Elf", null, isles.town("Isle"), 0L, null, 8), isles) == null);

		// A bot that picks a zone is counted there at once, so the next one leaving in the same tick sees it.
		final ColdLife.Context context = context(0);
		context.occupancy().put("Near Woods", 3);
		final ColdBot mover = bot(20, "Near Woods", 600L, 10L, 2L, 0);
		mover.setActivity(ColdLife.IN_TOWN);
		mover.setTown("Alpha");
		mover.setGearTier(2);
		mover.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		ColdLife.advance(mover, 1L, 1L, context, new ArrayList<>());
		check("a zone pick moves the head count at once", ColdLife.TO_ZONE.equals(mover.getActivity()) && "Near Woods".equals(mover.getZone()) && (context.occupancy().get("Near Woods") == 3));
		final ColdBot changer = bot(30, "Near Woods", 100_000L, 10L, 2L, 0);
		changer.setActivity(ColdLife.IN_TOWN);
		changer.setTown("Alpha");
		changer.setGearTier(3);
		changer.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		ColdLife.advance(changer, 1L, 1L, context, new ArrayList<>());
		check("moving on counts it out of the old zone and into the new one", !"Near Woods".equals(changer.getZone()) && (context.occupancy().get("Near Woods") == 2) && (context.occupancy().get(changer.getZone()) == 1));

		// A trickle of loot is still credited but not logged.
		final ColdBot crumbs = bot(15, "Near Woods", 20_000L, 0L, 1L, 5000);
		crumbs.setLoot(40L);
		final List<DecisionLog.Event> events = new ArrayList<>();
		ColdLife.advance(crumbs, 0L, 0L, context, events);
		ColdLife.advance(crumbs, 20_000L, 20_000L, context, events);
		final long errandsEnd = crumbs.getLeg().endAt();
		ColdLife.advance(crumbs, errandsEnd, errandsEnd - 20_000L, context, events);
		check("loot worth a few adena is sold without a log line", (crumbs.getLoot() == 0L) && events.stream().noneMatch(e -> e.text().startsWith("Sold its loot")));
	}

	private static void testGearGuardrails() throws Exception
	{
		// Only upgrades worth it are bought, and an offer with no price is never taken.
		final Map<LivingGear.Slot, Integer> kit = gear("weapon:10");
		final LivingGear.Piece slightly = weapon(16, "Sword+", 0, "SWORD", false, false, 21, 0, 1);
		check("a barely better piece is not bought", LivingGear.shop(kit, WARRIOR, 15, 100_000L, List.of(new LivingGear.Offer(slightly, 100L, true)), GEAR_ITEMS).isEmpty() && "weapon:10".equals(LivingGear.encode(kit)));
		check("a free offer is not taken", LivingGear.shop(kit, WARRIOR, 15, 100_000L, List.of(new LivingGear.Offer(PIECES.get(11), 0L, true)), GEAR_ITEMS).isEmpty());
		check("a slot bought this visit is left alone", LivingGear.shop(kit, WARRIOR, 15, 100_000L, List.of(new LivingGear.Offer(PIECES.get(11), 5000L, true)), GEAR_ITEMS, Set.of(LivingGear.Slot.WEAPON)).isEmpty());

		// An empty ring slot and only the cheap ring within reach: by scroll the trip costs more than the ring, so it waits
		// for a visit made for something else; walking to a close town it is worth it.
		final ColdLife.Context context = gearContext();
		final ColdBot far = bot(15, "Near Woods", 5650L, 10L, 2L, 5000);
		far.setGear("weapon:11,chest:24,shield:30,ring1:41");
		final List<DecisionLog.Event> farLog = new ArrayList<>();
		ColdLife.advance(far, 0L, 0L, context, farLog);
		check("no trip of its own for a cheap piece in an empty slot", ColdLife.HUNTING.equals(far.getActivity()) && farLog.stream().noneMatch(e -> e.text().contains("Ring")));
		final ColdBot near = bot(15, "Near Woods", 5650L, 10L, 2L, 2000);
		near.setGear("weapon:11,chest:24,shield:30,ring1:41");
		final List<DecisionLog.Event> nearLog = new ArrayList<>();
		ColdLife.advance(near, 0L, 0L, context, nearLog);
		check("but one worth more than the trip is", nearLog.stream().anyMatch(e -> e.text().contains("Can afford a better")));
	}

	/** The gear context with an exchange NPC in every town that gives the shadow Crimson Sword (16, wears for 60 minutes) for a D coupon, and the sim's rates when {@code model} is set. */
	private static ColdLife.Context couponContext(long expToNext)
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
					return (couponId == ColdLife.COUPON_D) ? List.of(PIECES.get(16)) : List.of();
				}
			};
			return new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), null, level -> expToNext, null, null, shop);
		}
		catch (Exception e)
		{
			throw new IllegalStateException(e);
		}
	}

	/** A saved row that wears gear no player can get loses it once, with a log line and no refund; the gear data not being loaded yet drops nothing. */
	private static void testDropUnwearable() throws Exception
	{
		final ColdLife.Context context = gearContext(); // item 50 (Helmet) is not wearable here, like the GM-list-only gear a row saved before the change may hold
		final ColdBot worn = bot(15, "Near Woods", 5_000L, 10L, 2L, 5000);
		worn.setGear("weapon:11,chest:24,head:50");
		final List<DecisionLog.Event> log = new ArrayList<>();
		check("a decoded row wearing a disallowed piece loses it", ColdLife.dropUnwearable(worn, context.gear(), log) && !worn.getGear().contains("head:50") && worn.getGear().contains("weapon:11") && worn.getGear().contains("chest:24"));
		check("with one log line naming it, and no adena back", (log.size() == 1) && log.get(0).text().contains("Helmet") && (worn.getAdena() == 5_000L));
		worn.setGear("weapon:11,chest:24,head:50");
		check("it is checked once for each run: a piece put on later is not touched", !ColdLife.dropUnwearable(worn, context.gear(), log) && worn.getGear().contains("head:50"));
		final ColdBot clean = bot(15, "Near Woods", 5_000L, 10L, 2L, 5000);
		clean.setGear("weapon:11,chest:24");
		check("a row of allowed gear is left alone and logs nothing", !ColdLife.dropUnwearable(clean, context.gear(), new ArrayList<>()));
		// A Monument of Heroes weapon (6611) stays on a hero and goes, on every load or spawn, from a bot that is not one now (the stock Hero code never touches a cold row).
		final ColdBot hero = bot(15, "Near Woods", 5_000L, 10L, 2L, 5000);
		hero.setCharId(777L);
		hero.setGear("weapon:6611,chest:24");
		ColdLife.setHero(id -> id == 777L);
		try
		{
			check("a bot that is a hero keeps its Monument weapon", !ColdLife.dropUnwearable(hero, context.gear(), new ArrayList<>()) && hero.getGear().contains("weapon:6611"));
			ColdLife.setHero(id -> false); // the period changed: no longer a hero
			final List<DecisionLog.Event> exLog = new ArrayList<>();
			check("once it is not, the next load takes the weapon off (the row was already checked this run), logged", ColdLife.dropUnwearable(hero, context.gear(), exLog) && !hero.getGear().contains("6611") && hero.getGear().contains("chest:24") && (exLog.size() == 1));
			hero.setGear("weapon:11,chest:24");
			check("a row with no Monument weapon is left alone every time", !ColdLife.dropUnwearable(hero, context.gear(), new ArrayList<>()));
		}
		finally
		{
			ColdLife.setHero(null);
		}
		final ColdLife.GearShop open = context.gear();
		final ColdLife.GearShop loading = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return open.items();
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return open.fit(classId);
			}

			@Override
			public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
			{
				return open.offers(town);
			}

			@Override
			public boolean wearable(int itemId)
			{
				return false;
			}

			@Override
			public boolean ready()
			{
				return false;
			}

			@Override
			public int tierStep()
			{
				return open.tierStep();
			}

			@Override
			public int shadowMinutes(int itemId)
			{
				return 0;
			}

			@Override
			public List<LivingGear.Piece> exchange(ZoneCatalog.Town town, int couponId)
			{
				return List.of();
			}
		};
		final ColdBot early = bot(15, "Near Woods", 5_000L, 10L, 2L, 5000);
		early.setGear("weapon:11,chest:24");
		check("before the gear data is loaded nothing is dropped, and the row is checked later", !ColdLife.dropUnwearable(early, loading, new ArrayList<>()) && early.getGear().contains("weapon:11") && !early.isGearChecked());
		final ColdLife.GearShop reloaded = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return open.items();
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return open.fit(classId);
			}

			@Override
			public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
			{
				return open.offers(town);
			}

			@Override
			public boolean wearable(int itemId)
			{
				return open.wearable(itemId);
			}

			@Override
			public int gearVersion()
			{
				return open.gearVersion() + 1; // the allow-list was rebuilt (a data reload)
			}

			@Override
			public int tierStep()
			{
				return open.tierStep();
			}

			@Override
			public int shadowMinutes(int itemId)
			{
				return 0;
			}

			@Override
			public List<LivingGear.Piece> exchange(ZoneCatalog.Town town, int couponId)
			{
				return List.of();
			}
		};
		check("after the allow-list is rebuilt the worn gear is checked again: the piece put on later goes", ColdLife.dropUnwearable(worn, reloaded, new ArrayList<>()) && !worn.getGear().contains("head:50"));
		worn.setGear("weapon:11,chest:24,head:50");
		check("and then once again only, until the next rebuild", !ColdLife.dropUnwearable(worn, reloaded, new ArrayList<>()) && worn.getGear().contains("head:50"));
	}

	/** After a restart the zone of the averaged rates is unknown: the first zone is adopted and blends in, only a different zone reseeds. */
	private static void testRateZoneAfterRestart() throws Exception
	{
		final ColdBot restarted = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		restarted.mixKillRate(6.0, 1.0); // averages held from before (the rates are not saved, so this stands for any earlier span)
		restarted.reseedRatesFor("Near Woods");
		check("a first zone after load keeps the averages it already holds", restarted.getKillRate() == 6.0);
		restarted.mixKillRate(2.0, 10.0 / 3600.0);
		check("and the next span blends into them instead of replacing them", (restarted.getKillRate() > 5.9) && (restarted.getKillRate() < 6.0));
		restarted.reseedRatesFor("Far Hills");
		check("a different zone after that still starts fresh", restarted.getKillRate() == 0.0);
	}

	/** The bridge weapon of an unarmed bot, through the whole town visit (buyBridge, bridgeChange, bridgeHold, shopGear's quest gate). */
	private static void testBridgeWeapon() throws Exception
	{
		final ColdLife.Context context = gearContext(); // no exchange in any town; the shop sells a Long Sword (5,000) and a Sword of D (50,000)
		// Little money: the cheapest usable weapon, even out of its reserve; the grocer does not spend its price on potions.
		final ColdBot stocked = bot(15, "Near Woods", 8_500L, 10L, 2L, 5000);
		stocked.setGear("chest:24,shield:30,ring1:41,ring2:41,neck:41");
		final List<DecisionLog.Event> stockedLog = new ArrayList<>();
		ColdLife.advance(stocked, 0L, 0L, context, stockedLog);
		check("an unarmed bot with potions still goes to town for a weapon it can afford", ColdLife.ESCAPING.equals(stocked.getActivity()) && stockedLog.stream().anyMatch(e -> e.text().contains("Wears no weapon: can afford Long Sword")));
		final ColdBot poor = bot(15, "Near Woods", 5_300L, 0L, 2L, 5000);
		poor.setGear("chest:22,legs:23");
		final List<DecisionLog.Event> poorLog = new ArrayList<>();
		ColdLife.advance(poor, 0L, 0L, context, poorLog);
		runUntil(poor, 0L, context, poorLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("it buys it before the grocer's potions use the money", poor.getGear().contains("weapon:11") && poorLog.stream().anyMatch(e -> e.text().startsWith("Wore no weapon: bought Long Sword") && e.text().contains("out of its reserve")));

		// BridgeWeapon off: the same poor bot buys no weapon at all and waits for its wish.
		ColdLife.setBridgeWeapon(false);
		try
		{
			final ColdBot off = bot(15, "Near Woods", 5_300L, 0L, 2L, 5000);
			off.setGear("chest:22,legs:23");
			final List<DecisionLog.Event> offLog = new ArrayList<>();
			ColdLife.advance(off, 0L, 0L, context, offLog);
			runUntil(off, 0L, context, offLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()) || ColdLife.HUNTING.equals(b.getActivity()));
			check("with BridgeWeapon off an unarmed bot buys no stop-gap weapon", !off.getGear().contains("weapon:") && offLog.stream().noneMatch(e -> e.text().startsWith("Wore no weapon")));
		}
		finally
		{
			ColdLife.setBridgeWeapon(true);
		}

		// Enough money for its wish: the wish, not a bridge.
		final ColdBot rich = bot(25, "Near Woods", 200_000L, 10L, 2L, 5000);
		rich.setGear("chest:22,legs:23");
		final List<DecisionLog.Event> richLog = new ArrayList<>();
		ColdLife.advance(rich, 0L, 0L, context, richLog);
		runUntil(rich, 0L, context, richLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("with the money it buys the weapon it wished for", rich.getGear().contains("weapon:13"));

		// A coupon holder in a town with no exchange buys the cheapest weapon, not the best.
		final ColdBot coupons = bot(25, "Near Woods", 200_000L, 10L, 2L, 5000);
		coupons.setGear("chest:22,legs:23");
		coupons.getItems().takeIn(ColdLife.COUPON_D, 3L);
		final List<DecisionLog.Event> couponLog = new ArrayList<>();
		ColdLife.advance(coupons, 0L, 0L, context, couponLog);
		runUntil(coupons, 0L, context, couponLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a coupon holder in a town that cannot swap bridges with the cheapest weapon", coupons.getGear().contains("weapon:11") && !coupons.getGear().contains("weapon:13") && (coupons.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 3L));

		// Where it can swap a coupon, it swaps and buys no bridge.
		final ColdLife.Context exchange = couponContext(0L);
		final ColdBot swapper = bot(20, "Near Woods", 30_000L, 10L, 2L, 5000);
		swapper.setGear("chest:20,legs:21");
		swapper.getItems().takeIn(ColdLife.COUPON_D, 3L);
		final List<DecisionLog.Event> swapLog = new ArrayList<>();
		ColdLife.advance(swapper, 0L, 0L, exchange, swapLog);
		runUntil(swapper, 0L, exchange, swapLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("where the exchange swaps a coupon it buys no bridge", swapper.getGear().contains("weapon:16") && swapLog.stream().noneMatch(e -> e.text().startsWith("Wore no weapon")));

		// Second-hand stock gone and no shop sells it at that price: nothing bought as a bridge, nothing lost.
		ColdLife.setGearRules(GearRules.Params.defaults());
		try
		{
			final Map<String, Map<Integer, Long>> stock = new HashMap<>();
			stock.put("Alpha", new HashMap<>(Map.of(11, 1L)));
			final ColdLife.Context traded = traderContext(100, stock, 20L);
			final ColdLife.Storage plain = traded.storage();
			final ColdLife.Storage gone = (ColdLife.Storage) java.lang.reflect.Proxy.newProxyInstance(ColdLife.Storage.class.getClassLoader(), new Class<?>[] { ColdLife.Storage.class }, (proxy, method, args) ->
			{
				if (method.getName().equals("buyUsed"))
				{
					return false; // another bot took the last one
				}
				return method.invoke(plain, args);
			});
			final ColdLife.Context goneContext = new ColdLife.Context(traded.catalog(), traded.supply(), traded.travel(), traded.priceBook(), traded.occupancy(), traded.random(), traded.risk(), traded.expToNext(), traded.classQuestMs(), traded.skills(), traded.gear(), traded.combat(), null, gone);
			final ColdBot late = bot(15, "Near Woods", 5_300L, 10L, 2L, 5000);
			late.setGear("chest:22,legs:23");
			final List<DecisionLog.Event> lateLog = new ArrayList<>();
			ColdLife.advance(late, 0L, 0L, goneContext, lateLog);
			runUntil(late, 0L, goneContext, lateLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
			check("a second-hand weapon that is gone is not charged: the shop's one is bought instead", lateLog.stream().noneMatch(e -> e.text().contains("second-hand")) && lateLog.stream().anyMatch(e -> e.text().startsWith("Wore no weapon: bought Long Sword") && e.text().contains("for 5,000 adena")) && late.getGear().contains("weapon:11") && (stock.get("Alpha").get(11) == 1L));
		}
		finally
		{
			ColdLife.setGearRules(null);
		}
	}

	private static void testShadowCoupons() throws Exception
	{
		final ColdLife.Context context = couponContext(0L);
		// With coupons it swaps one for the shadow weapon instead of buying a weapon: it makes the trip for it, buys no sword.
		final ColdBot bot = bot(20, "Near Woods", 30_000L, 10L, 2L, 5000);
		bot.setGear("weapon:10,chest:20,legs:21");
		bot.getItems().takeIn(ColdLife.COUPON_D, 15L);
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.advance(bot, 0L, 0L, context, log);
		check("a coupon and an exchange in town send it to town", ColdLife.ESCAPING.equals(bot.getActivity()) && log.stream().anyMatch(e -> e.text().contains("Can swap a Shadow Item Exchange Coupon for Shadow Item: Crimson Sword")));
		runUntil(bot, 0L, context, log, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("it wears the shadow weapon", bot.getGear().contains("weapon:16") && !bot.getGear().contains("weapon:11"));
		check("and the coupon count drops by one", bot.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 14L);
		check("no weapon was bought with adena", log.stream().noneMatch(e -> e.text().startsWith("Bought Long Sword")));
		check("the weapon it took off is kept in its bag for when the shadow one wears out", bot.getItems().held().getOrDefault(10, 0L) == 1L);

		// When the shadow weapon wears out at the next visit, the next coupon replaces it. It goes to town for potions.
		final ColdBot worn = bot(20, "Near Woods", 30_000L, 0L, 2L, 5000);
		worn.setGear("weapon:16,chest:20,legs:21");
		worn.getItems().takeIn(ColdLife.COUPON_D, 14L);
		worn.setShoppedAt(1L);
		final List<DecisionLog.Event> next = new ArrayList<>();
		final long now = 7_200_000L;
		ColdLife.advance(worn, now, 0L, context, next);
		runUntil(worn, now, context, next, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a worn-out shadow weapon is noticed", next.stream().anyMatch(e -> e.text().endsWith("wore out")));
		check("and replaced from the next coupon", worn.getGear().contains("weapon:16") && (worn.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 13L));

		// Without coupons, or when its weapon is already better, nothing is swapped.
		final ColdBot none = bot(20, "Near Woods", 30_000L, 10L, 2L, 5000);
		none.setGear("weapon:10,chest:20,legs:21");
		final List<DecisionLog.Event> quiet = new ArrayList<>();
		ColdLife.advance(none, 0L, 0L, context, quiet);
		check("no coupons, no swap", quiet.stream().noneMatch(e -> e.text().contains("Exchange Coupon")));
		final ColdBot better = bot(20, "Near Woods", 30_000L, 10L, 2L, 5000);
		better.setGear("weapon:13,chest:20,legs:21");
		better.getItems().takeIn(ColdLife.COUPON_D, 15L);
		final List<DecisionLog.Event> keeps = new ArrayList<>();
		ColdLife.advance(better, 0L, 0L, context, keeps);
		check("a weapon better than the shadow one keeps its coupons", keeps.stream().noneMatch(e -> e.text().contains("Exchange Coupon")) && (better.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 15L));
		final ColdBot past = bot(45, "Near Woods", 30_000L, 10L, 2L, 5000);
		past.setGear("weapon:10,chest:20,legs:21");
		past.getItems().takeIn(ColdLife.COUPON_D, 15L);
		final List<DecisionLog.Event> pastLog = new ArrayList<>();
		ColdLife.advance(past, 0L, 0L, context, pastLog);
		check("a bot past D grade does not spend its coupons on a D weapon", pastLog.stream().noneMatch(e -> e.text().contains("Exchange Coupon")) && (past.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 15L));
	}

	// FPC-277. Isle sits on an island; Shore is on the mainland but closer to Isle in a straight line than to Main; Rock is
	// an island with no town, reached by Main's gatekeeper.
	private static final String ISLAND_XML = "<zones>" //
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
	private static final String STARTER_XML = "<zones>" //
		+ "<town name=\"Home\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/></town>" //
		+ "<town name=\"Far\" x=\"-100000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"3\" x=\"-100100\" y=\"0\" z=\"0\"/><grocer npcId=\"4\" x=\"-100000\" y=\"100\" z=\"0\"/><route town=\"Home\" fee=\"700\"/></town>" //
		+ "<town name=\"Lone\" x=\"0\" y=\"100000\" z=\"0\"><gatekeeper npcId=\"5\" x=\"100\" y=\"100000\" z=\"0\"/><grocer npcId=\"6\" x=\"0\" y=\"100100\" z=\"0\"/></town>" //
		+ "<zone name=\"Home Newbies\" minLevel=\"1\" maxLevel=\"10\" starterRace=\"Elf\"><spot x=\"20000\" y=\"0\" z=\"0\"/></zone>" //
		+ "</zones>";

	private static void testGiranOverflow() throws Exception
	{
		// Phase 3: trader surplus above a town's reserve moves to Giran once, conserved, up to Giran's cap.
		final TownStock stock = new TownStock();
		stock.add("Gludio", TownStock.TRADER, 1, 5); // reserve 2 of the 6 in town: 4 move
		stock.add("Gludio", TownStock.TRADER, 2, 4); // reserve 0 (off-level): all 4 move, but Giran has room for 3
		stock.add("Gludio", 9L, 1, 1); // a bot's own listing never moves, but counts toward the reserve
		stock.add("Dion", TownStock.TRADER, 1, 1); // under its reserve: stays
		stock.add("Giran", TownStock.TRADER, 2, 7);
		stock.add("Giran", TownStock.TRADER, 1, 1);
		stock.clean();
		final long before = stock.listings().stream().mapToLong(TownStock.Listing::count).sum();
		final List<TownStock.Transfer> moved = stock.overflow("Giran", (town, itemId) -> (itemId == 1) ? 2L : 0L, itemId -> 10L);
		final long after = stock.listings().stream().mapToLong(TownStock.Listing::count).sum();
		check("the overflow conserves every piece", before == after);
		check("a town keeps its reserve, counting a bot's own copies", (stock.count("Gludio", 1) == 2) && (stock.count("Gludio", 9L, 1) == 1) && (stock.count("Gludio", TownStock.TRADER, 1) == 1));
		check("a town under its reserve sends nothing", stock.count("Dion", 1) == 1);
		check("Giran's cap holds: off-level gear moves only up to its room", (stock.count("Giran", 2) == 10) && (stock.count("Gludio", 2) == 1));
		check("Giran gains exactly what the towns lost", (stock.count("Giran", 1) == 5) && (moved.stream().mapToLong(TownStock.Transfer::count).sum() == 7L));
		check("the move marks both towns for one save", stock.changes().size() == 4);
		check("a second pass moves nothing more once Giran is full or the towns are at their reserve", stock.overflow("Giran", (town, itemId) -> (itemId == 1) ? 2L : 0L, itemId -> 10L).isEmpty());
		check("nothing moves out of Giran", stock.overflow("Giran", (town, itemId) -> 0L, itemId -> 100L).stream().noneMatch(t -> "Giran".equals(t.from())) && (stock.count("Giran", 2) == 11));

		// Random stock: totals conserved, reserves and caps hold, every move goes to Giran.
		final Random random = new Random(31);
		final String[] towns =
		{
			"Aden",
			"Dion",
			"Giran",
			"Gludio",
			"Oren"
		};
		for (int round = 0; round < 200; round++)
		{
			final TownStock fuzz = new TownStock();
			for (int i = 0; i < 20; i++)
			{
				fuzz.add(towns[random.nextInt(towns.length)], random.nextBoolean() ? TownStock.TRADER : (1 + random.nextInt(3)), 1 + random.nextInt(4), 1 + random.nextInt(30));
			}
			final long reserve = random.nextInt(10);
			final long cap = random.nextInt(60);
			final Map<String, Map<Integer, Long>> start = fuzz.totals();
			final long total = fuzz.listings().stream().mapToLong(TownStock.Listing::count).sum();
			final List<TownStock.Listing> bots = fuzz.listings().stream().filter(l -> l.owner() != TownStock.TRADER).toList();
			fuzz.overflow("Giran", (town, itemId) -> reserve, itemId -> cap);
			boolean ok = fuzz.listings().stream().mapToLong(TownStock.Listing::count).sum() == total;
			for (Map.Entry<String, Map<Integer, Long>> town : start.entrySet())
			{
				for (Map.Entry<Integer, Long> item : town.getValue().entrySet())
				{
					final long now = fuzz.count(town.getKey(), item.getKey());
					if ("Giran".equals(town.getKey()))
					{
						ok &= (now >= item.getValue()) && ((now == item.getValue()) || (now <= Math.max(cap, item.getValue())));
					}
					else
					{
						ok &= (now <= item.getValue()) && ((now == item.getValue()) || (now >= reserve));
					}
				}
			}
			ok &= fuzz.listings().stream().filter(l -> l.owner() != TownStock.TRADER).toList().equals(bots);
			if (!ok)
			{
				check("fuzz round " + round + " conserves stock and keeps reserves and caps", false);
				return;
			}
		}
		check("200 random rounds conserve stock and keep reserves and Giran's cap", true);

		check("gear of a grade fits towns whose hunters reach it", TownStock.gradeFits(1, new int[]
		{
			15,
			40
		}) && TownStock.gradeFits(2, new int[]
		{
			15,
			40
		}) && !TownStock.gradeFits(3, new int[]
		{
			15,
			40
		}));
		check("an item with no grade fits every town, graded gear none without hunters", TownStock.gradeFits(0, null) && !TownStock.gradeFits(1, null) && TownStock.gradeFits(5, new int[]
		{
			70,
			80
		}) && !TownStock.gradeFits(5, new int[]
		{
			1,
			75
		}));
		final Map<String, int[]> levels = ZoneCatalog.parse(ISLAND_XML).levelsNear();
		check("a town's hunter levels come from the zones that sell there", (levels.get("Isle")[0] == 1) && (levels.get("Isle")[1] == 10) && (levels.get("Main")[0] == 15) && (levels.get("Main")[1] == 40));
	}

	private static void testIslands() throws Exception
	{
		final ZoneCatalog catalog = ZoneCatalog.parse(ISLAND_XML);
		check("islands parse", (catalog.islands().size() == 2) && "The Isle".equals(catalog.islandAt(new Point(0, 0, 0)).name()) && (catalog.islandAt(new Point(14000, 0, 0)) == null));
		check("the mainland and an island are different land", !catalog.sameLand(new Point(14000, 0, 0), new Point(0, 0, 0)) && catalog.sameLand(new Point(14000, 0, 0), new Point(40000, 0, 0)));
		check("the nearest town is the one on the same land, not across the water", "Main".equals(catalog.nearestShoppingTown(new Point(14000, 0, 0)).name()));
		check("on an island without a town the nearest town across the water is still given", catalog.nearestShoppingTown(new Point(65000, 0, 0)) != null);
		check("never on foot to newbie grounds across the water", ZoneChooser.route(catalog.zone("Isle Newbies"), catalog.town("Main"), catalog, 99).way() == ZoneChooser.Way.GATEKEEPER);
		check("the newbie grounds trip pays the gatekeeper to the island's town", (ZoneChooser.route(catalog.zone("Isle Newbies"), catalog.town("Main"), catalog, 99).fee() == 500L) && ZoneChooser.route(catalog.zone("Isle Newbies"), catalog.town("Main"), catalog, 99).arrival().equals(new Point(0, 0, 0)));
		check("newbie grounds on the same island are walked to", ZoneChooser.route(catalog.zone("Isle Newbies"), catalog.town("Isle"), catalog, 99).way() == ZoneChooser.Way.WALK);

		// A bot without a Scroll of Escape does not go where there is no way home but the scroll (an island without a town).
		check("a zone on an island without a town needs a scroll to get home", ZoneChooser.needsEscape(catalog.zone("Rock"), catalog));
		check("a mainland zone does not", !ZoneChooser.needsEscape(catalog.zone("Shore"), catalog));
		check("nor do newbie grounds on an island with a town", !ZoneChooser.needsEscape(catalog.zone("Isle Newbies"), catalog));
		final ZoneChooser.Choice withScroll = ZoneChooser.choose(new ZoneChooser.Situation(35, "Elf", null, catalog.town("Main"), 100_000L, null, 0, null, false, true), catalog, null);
		check("with a scroll it goes to the island zone", (withScroll != null) && "Rock".equals(withScroll.zone().name()));
		check("without one it stays away from it", ZoneChooser.choose(new ZoneChooser.Situation(35, "Elf", null, catalog.town("Main"), 100_000L, null, 0, null, false, false), catalog, null) == null);
		check("and does not go back to it either", ZoneChooser.choose(new ZoneChooser.Situation(35, "Elf", catalog.zone("Rock"), catalog.town("Main"), 100_000L, null, 0, null, false, false), catalog, null) == null);
		check("a mainland zone needs no scroll", ZoneChooser.choose(new ZoneChooser.Situation(20, "Elf", null, catalog.town("Main"), 100_000L, null, 0, null, false, false), catalog, null) != null);

		// FPC-296: far newbie grounds on the same land go through the gatekeeper to their town, on foot only without one.
		final ZoneCatalog land = ZoneCatalog.parse(STARTER_XML);
		final ZoneChooser.Choice gate = ZoneChooser.route(land.zone("Home Newbies"), land.town("Far"), land, 99);
		check("far newbie grounds on the same land take the gatekeeper", (gate != null) && (gate.way() == ZoneChooser.Way.GATEKEEPER) && (gate.fee() == 700L) && gate.arrival().equals(new Point(0, 0, 0)));
		check("from their own town they are walked to", ZoneChooser.route(land.zone("Home Newbies"), land.town("Home"), land, 99).way() == ZoneChooser.Way.WALK);
		check("with no gatekeeper going there they are still walked to", ZoneChooser.route(land.zone("Home Newbies"), land.town("Lone"), land, 99).way() == ZoneChooser.Way.WALK);

		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0);
		final ColdLife.Context context = new ColdLife.Context(catalog, supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7));

		final ColdBot shore = bot(20, "Shore", 20_000L, 0L, 0L, 14000);
		final List<DecisionLog.Event> events = new ArrayList<>();
		ColdLife.advance(shore, 0L, 0L, context, events);
		check("no scroll on the shore: walks to the town on its land", ColdLife.WALKING_TO_TOWN.equals(shore.getActivity()) && "Main".equals(shore.getTown()) && shore.getLeg().to().equals(new Point(40000, 100, 0)));

		final ColdBot rock = bot(35, "Rock", 20_000L, 0L, 0L, 65000);
		events.clear();
		ColdLife.advance(rock, 0L, 0L, context, events);
		check("no scroll on a townless island: takes the gatekeeper's way back, no swim", ColdLife.TO_TOWN.equals(rock.getActivity()) && "Main".equals(rock.getTown()) && (rock.getAdena() == 19_700L));
		check("the way back is logged", events.stream().anyMatch(e -> e.text().startsWith("Has no Scroll of Escape and water lies between it and Main")));
		ColdLife.advance(rock, 20_000L, 20_000L, context, events);
		check("it lands in the town and shops", ColdLife.IN_TOWN.equals(rock.getActivity()) && (rock.getX() >= 39000));

		final ColdBot scroll = bot(35, "Rock", 20_000L, 0L, 1L, 65000);
		ColdLife.advance(scroll, 0L, 0L, context, new ArrayList<>());
		check("with a scroll it reads it instead", ColdLife.ESCAPING.equals(scroll.getActivity()) && (scroll.getEscapes() == 0L));
	}

	/**
	 * A river runs north to south at x 1000 to 1400 (water), with a bridge at y 3000 to 3200 over it. Walking from x 0 to
	 * x 2400 at y 0 must take the bridge, not the water.
	 */
	private static final LivingRoute.Terrain RIVER = new LivingRoute.Terrain()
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

	/** FPC-333: live bots follow a town's street walks to the shops. */
	private static void testTownErrands() throws Exception
	{
		// FPC-349: each town visit has its own order of stops, the grocer on most visits and the gatekeeper last.
		final Point grocer = new Point(0, 0, 0);
		final Point gatekeeper = new Point(800, 0, 0);
		final Point weapons = new Point(0, 600, 0);
		final Point warehouse = new Point(-600, 0, 0);
		final Point master = new Point(0, -900, 0);
		final Point far = new Point(9000, 0, 0);
		final ZoneCatalog.Town town = new ZoneCatalog.Town("Town", new Point(0, 0, 0), gatekeeper, grocer, Map.of(), Map.of("master", master), Map.of(), List.of(weapons, warehouse, far, grocer));
		check("the extra stops are the shops and masters near the grocer, without the grocer", new java.util.HashSet<>(TownErrands.extras(town)).equals(java.util.Set.of(weapons, warehouse, master)));
		// A shop far from the grocer but near the gatekeeper counts too (Talking Island's weapon shop and warehouse).
		final Point byGate = new Point(3500, 0, 0);
		final ZoneCatalog.Town spread = new ZoneCatalog.Town("Spread", grocer, gatekeeper, grocer, Map.of(), Map.of(), Map.of(), List.of(byGate, far));
		check("a shop near the gatekeeper is an extra stop", TownErrands.extras(spread).equals(List.of(byGate)));
		final java.util.Random random = new java.util.Random(7);
		final java.util.Set<Point> firsts = new java.util.HashSet<>();
		final int[] sizes = new int[5];
		int grocerVisits = 0;
		boolean valid = true;
		for (int i = 0; i < 2000; i++)
		{
			final List<Point> plan = TownErrands.plan(town, random);
			valid &= (plan.size() >= 2) && plan.get(plan.size() - 1).equals(gatekeeper) && (plan.indexOf(gatekeeper) == (plan.size() - 1)) && !plan.contains(far) && (new java.util.HashSet<>(plan).size() == plan.size());
			grocerVisits += plan.contains(grocer) ? 1 : 0;
			firsts.add(plan.get(0));
			sizes[plan.size()]++;
		}
		check("every plan has a stop before the gatekeeper, no far shop, no stop twice, and the gatekeeper last", valid);
		check("most visits go to the grocer, some skip it (" + grocerVisits + ")", (grocerVisits > 1050) && (grocerVisits < 1350));
		check("bots set off to different first stops", firsts.equals(java.util.Set.of(grocer, weapons, warehouse, master)));
		check("visits have one to three stops before the gatekeeper", (sizes[2] > 200) && (sizes[3] > 600) && (sizes[4] > 300) && ((sizes[2] + sizes[3] + sizes[4]) == 2000));
		boolean always = true;
		for (int i = 0; i < 200; i++)
		{
			always &= TownErrands.plan(new ZoneCatalog.Town("Small", grocer, gatekeeper, grocer, Map.of(), Map.of()), random).equals(List.of(grocer, gatekeeper));
		}
		check("a town with nothing but the grocer always visits the grocer", always);
		check("no town gives no stops", TownErrands.plan(null, random).isEmpty());

		// Two streets of nearly the same length round a block: the plain walk always takes the shorter one, while visit seeds
		// send bots both ways.
		final TownWalks block = TownWalks.parse("<list><town name=\"Block\">" //
			+ "<walk><point x=\"0\" y=\"0\" z=\"0\" /><point x=\"500\" y=\"480\" z=\"0\" /><point x=\"1000\" y=\"0\" z=\"0\" /></walk>" //
			+ "<walk><point x=\"0\" y=\"0\" z=\"0\" /><point x=\"500\" y=\"-500\" z=\"0\" /><point x=\"1000\" y=\"0\" z=\"0\" /></walk>" //
			+ "</town></list>");
		final Point from = new Point(-50, 0, 0);
		final Point to = new Point(1060, 0, 0);
		check("the plain walk takes the shorter street", block.route("Block", from, to).contains(new Point(500, 480, 0)) && block.route("Block", from, to, point -> true, 0L).equals(block.route("Block", from, to)));
		int north = 0;
		int south = 0;
		for (long seed = 1; seed <= 200; seed++)
		{
			final List<Point> walk = block.route("Block", from, to, point -> true, seed);
			north += walk.contains(new Point(500, 480, 0)) ? 1 : 0;
			south += walk.contains(new Point(500, -500, 0)) ? 1 : 0;
		}
		check("visit seeds send bots down both streets", (north > 40) && (south > 40) && ((north + south) == 200));
		check("the same seed takes the same street", block.route("Block", from, to, point -> true, 42L).equals(block.route("Block", from, to, point -> true, 42L)));

		// The shipped catalog: every town with a grocer gets plans with it, and most towns have shops to look in.
		final java.nio.file.Path zones = java.nio.file.Path.of("dist/game/modules/living-population/data/zones.xml");
		if (java.nio.file.Files.exists(zones))
		{
			final ZoneCatalog map = ZoneCatalog.load(zones);
			int withShops = 0;
			boolean stops = true;
			for (ZoneCatalog.Town each : map.towns())
			{
				withShops += TownErrands.extras(each).isEmpty() ? 0 : 1;
				for (int i = 0; i < 50; i++)
				{
					final List<Point> plan = TownErrands.plan(each, random);
					stops &= (each.grocer() == null) || (plan.size() >= ((each.gatekeeper() == null) ? 1 : 2));
				}
			}
			check("every shipped town plan has a shop before the gatekeeper", stops);
			check("most shipped towns have shops near the grocer (" + withShops + ")", withShops >= 14);
			final ZoneCatalog.Town island = map.town("Talking Island Village");
			check("Talking Island's weapon shop and warehouse are extra stops", (island != null) && TownErrands.extras(island).contains(new Point(-86385, 243267, -3717)) && TownErrands.extras(island).contains(new Point(-81512, 243424, -3712)) && (TownErrands.extras(island).size() >= 10));
		}
	}

	private static void testTownWalks() throws Exception
	{
		// Two walks from the town centre: one east then north to a grocer, one west to a gatekeeper. They share the centre.
		final TownWalks walks = TownWalks.parse("<list><town name=\"Town\">" //
			+ "<walk npcs=\"1\"><point x=\"0\" y=\"0\" z=\"0\" /><point x=\"1000\" y=\"0\" z=\"0\" /><point x=\"1000\" y=\"1000\" z=\"0\" /></walk>" //
			+ "<walk npcs=\"2\"><point x=\"50\" y=\"50\" z=\"0\" /><point x=\"-1000\" y=\"0\" z=\"0\" /></walk>" //
			+ "</town></list>");
		check("one town has walks", walks.towns() == 1);
		check("all five points are read", walks.points("Town") == 5);
		// FPC-334: a bot waiting in town strolls to walk points near the gatekeeper.
		check("the walk points near a place are found", walks.pointsNear("Town", new Point(-1000, 0, 0), 1100).equals(List.of(new Point(0, 0, 0), new Point(50, 50, 0), new Point(-1000, 0, 0))));
		check("no walk points near a place far from the walks", walks.pointsNear("Town", new Point(9000, 9000, 0), 1100).isEmpty() && walks.pointsNear("Nowhere", new Point(0, 0, 0), 1100).isEmpty());
		// From the gatekeeper side to the grocer: back to the centre, across to the other walk, round the corner.
		final List<Point> toGrocer = walks.route("Town", new Point(-1000, 0, 0), new Point(1050, 1100, 0));
		check("the walk to the grocer goes through the centre and round the corner", toGrocer.equals(List.of(new Point(-1000, 0, 0), new Point(50, 50, 0), new Point(0, 0, 0), new Point(1000, 0, 0), new Point(1000, 1000, 0))));
		// A bot joining halfway along a walk does not go back to the walk point behind it.
		final List<Point> joined = walks.route("Town", new Point(600, 20, 0), new Point(1050, 1100, 0));
		check("a bot halfway along a walk goes on from there", joined.equals(List.of(new Point(1000, 0, 0), new Point(1000, 1000, 0))));
		check("a bot already by the shop walks straight to it", walks.route("Town", new Point(1040, 1080, 0), new Point(1050, 1100, 0)).isEmpty());
		check("a town without walks walks straight", walks.route("Elsewhere", new Point(0, 0, 0), new Point(1000, 1000, 0)).isEmpty());
		check("a bot far outside the town walks as before", walks.route("Town", new Point(9000, 9000, 0), new Point(1000, 1000, 0)).isEmpty());
		check("a target far from every walk is reached as before", walks.route("Town", new Point(0, 0, 0), new Point(6000, 0, 0)).isEmpty());
		// Points on another level (an upper street) are never joined to the street below.
		final TownWalks levels = TownWalks.parse("<list><town name=\"Up\">" //
			+ "<walk npcs=\"1\"><point x=\"0\" y=\"0\" z=\"0\" /><point x=\"1000\" y=\"0\" z=\"0\" /></walk>" //
			+ "<walk npcs=\"2\"><point x=\"1000\" y=\"100\" z=\"500\" /><point x=\"2000\" y=\"100\" z=\"500\" /></walk>" //
			+ "</town></list>");
		// Streets on two levels are never joined: a bot below heads for the upper walk's nearest point (the engine finds the
		// stairs) instead of following its own street toward a point it cannot reach.
		check("streets on two levels are not joined", levels.route("Up", new Point(0, 0, 0), new Point(2050, 100, 500)).equals(List.of(new Point(1000, 100, 500), new Point(2000, 100, 500))));
		// A walk ends at a walk point with a clear way to the target: here the corner point has a wall to the shop, so the walk
		// ends one point earlier; with no clear way from any point there is no walk at all.
		final Point shop = new Point(1050, 1100, 0);
		final List<Point> clear = walks.route("Town", new Point(-1000, 0, 0), shop, point -> point.equals(new Point(1000, 0, 0)));
		check("a walk ends at the point with a clear way to the shop", clear.get(clear.size() - 1).equals(new Point(1000, 0, 0)));
		check("no clear way from any walk point gives no walk", walks.route("Town", new Point(-1000, 0, 0), shop, point -> false).isEmpty());
		check("no file gives no walks", TownWalks.load(java.nio.file.Path.of("no-such-town-walks.xml")).towns() == 0);

		// The shipped walks: every town with walks has its grocer and gatekeeper within reach of a walk point.
		final java.nio.file.Path real = java.nio.file.Path.of("dist/game/modules/living-population/data/town_walks.xml");
		final java.nio.file.Path zones = java.nio.file.Path.of("dist/game/modules/living-population/data/zones.xml");
		if (java.nio.file.Files.exists(real) && java.nio.file.Files.exists(zones))
		{
			final TownWalks shipped = TownWalks.load(real);
			final ZoneCatalog map = ZoneCatalog.load(zones);
			check("the shipped walks cover the main towns", shipped.towns() >= 15);
			int served = 0;
			int stops = 0;
			for (ZoneCatalog.Town town : map.towns())
			{
				if (shipped.points(town.name()) == 0)
				{
					continue;
				}
				for (Point stop : new Point[]
				{
					town.grocer(),
					town.gatekeeper()
				})
				{
					if (stop == null)
					{
						continue;
					}
					stops++;
					// A bot walks in from the arrival point; one arriving far away has come this close when it plans again.
					final double far = town.arrival().distance(stop);
					final double share = (far > 2500) ? (2500 / far) : 1.0;
					final Point from = new Point((int) (stop.x() + ((town.arrival().x() - stop.x()) * share)), (int) (stop.y() + ((town.arrival().y() - stop.y()) * share)), town.arrival().z());
					if (!shipped.route(town.name(), from, stop).isEmpty())
					{
						served++;
					}
				}
			}
			check("most shops are reached along the streets from the arrival point (" + served + "/" + stops + ")", (stops > 0) && (served >= (stops * 0.8)));
		}
	}

	/**
	 * A village on a deck over a lake, reached by a ramp (the Elven Village): the ground under the ramp and the lake floor
	 * under the deck are other floors of the same cells, and the route must climb the ramp, not end on the lake floor.
	 */
	private static void testRouteOntoDeck()
	{
		final LivingRoute.Terrain deck = new LivingRoute.Terrain()
		{
			private List<Integer> floors(int x, int y)
			{
				final List<Integer> floors = new ArrayList<>();
				floors.add(((x >= 1000) && (x <= 3000)) ? -500 : 0); // the lake floor, or the ground around it
				if ((x >= 600) && (x < 1600) && (Math.abs(y) <= 120))
				{
					floors.add((int) Math.round((x - 600) * 0.8)); // the ramp, from the shore up to the deck
				}
				if ((x >= 1600) && (x <= 2400) && (Math.abs(y) <= 400))
				{
					floors.add(800); // the deck
				}
				return floors;
			}

			@Override
			public boolean known(int x, int y)
			{
				return (Math.abs(x) < 5000) && (Math.abs(y) < 5000);
			}

			@Override
			public int height(int x, int y, int z)
			{
				int best = 0;
				int gap = Integer.MAX_VALUE;
				for (int floor : floors(x, y))
				{
					if (Math.abs(floor - z) < gap)
					{
						gap = Math.abs(floor - z);
						best = floor;
					}
				}
				return best;
			}

			@Override
			public boolean water(int x, int y, int z)
			{
				return z <= -300;
			}

			@Override
			public boolean canWalk(int x, int y, int z, int tx, int ty, int tz)
			{
				return floors(x, y).contains(z) && floors(tx, ty).contains(tz) && (Math.abs(tz - z) <= 120) && (Math.hypot(tx - x, ty - y) <= 200);
			}
		};
		final Point village = new Point(2000, 0, 800);
		final List<Point> route = LivingRoute.plan(deck, new Point(0, 0, 0), village);
		check("a route climbs the ramp onto the village deck (" + route + ")", (route != null) && !route.isEmpty() && route.getLast().equals(village));
		boolean wet = false;
		for (Point point : (route == null) ? List.<Point> of() : route)
		{
			wet |= deck.water(point.x(), point.y(), point.z());
		}
		check("the way onto the deck stays out of the lake", !wet);
	}

	private static void testRouteOverBridge()
	{
		final Point from = new Point(0, 0, 0);
		final Point to = new Point(2400, 0, 0);
		final List<Point> route = LivingRoute.plan(RIVER, from, to);
		check("a route is found", (route != null) && !route.isEmpty() && route.get(route.size() - 1).equals(to));
		boolean wet = false;
		boolean crossed = false;
		Point previous = from;
		for (Point point : (route == null) ? List.<Point> of() : route)
		{
			wet |= RIVER.water(point.x(), point.y(), RIVER.height(point.x(), point.y(), point.z()));
			// Every straight stretch stays dry, and the one that crosses the river does so on the bridge.
			for (int s = 1; s <= 50; s++)
			{
				final int x = previous.x() + (((point.x() - previous.x()) * s) / 50);
				final int y = previous.y() + (((point.y() - previous.y()) * s) / 50);
				wet |= RIVER.water(x, y, RIVER.height(x, y, 0));
				crossed |= (x >= 1000) && (x <= 1400) && (y >= 3000) && (y <= 3200);
			}
			previous = point;
		}
		check("the route never goes into the river", !wet);
		check("the route crosses on the bridge", crossed);

		final List<Point> open = LivingRoute.plan(RIVER, new Point(0, 5000, 0), new Point(0, 9000, 0));
		check("open ground is one straight stretch per leg", (open != null) && (open.size() <= 3));
		check("no terrain data gives no plan", LivingRoute.plan(RIVER, new Point(30000, 0, 0), new Point(31000, 0, 0)) == null);
		final List<Point> out = LivingRoute.plan(RIVER, new Point(1200, 0, -200), new Point(0, 0, 0));
		check("a bot already in the water finds its way out", (out != null) && out.get(out.size() - 1).equals(new Point(0, 0, 0)));

		// FPC-292: a bot going hot appears at its own dry spot around the shared point, the same one every time.
		final Point shared = new Point(800, 0, 0);
		boolean dry = true;
		boolean inRing = true;
		final java.util.Set<Point> spots = new java.util.HashSet<>();
		for (long id = 1; id <= 40; id++)
		{
			final Point spot = LivingRoute.spread(RIVER, id, shared, shared, 80, 320);
			dry &= !RIVER.water(spot.x(), spot.y(), spot.z());
			inRing &= (spot.distance(shared) >= 79) && (spot.distance(shared) <= 321);
			spots.add(spot);
		}
		check("spread spots stay out of the river", dry);
		check("spread spots sit in the ring around the point", inRing);
		check("spread spots are not stacked", spots.size() >= 35);
		check("a bot always gets the same spot", LivingRoute.spread(RIVER, 7, shared, shared, 80, 320).equals(LivingRoute.spread(RIVER, 7, shared, shared, 80, 320)));
		check("no terrain data keeps the point", LivingRoute.spread(RIVER, 7, new Point(30000, 0, 0), new Point(30000, 0, 0), 80, 320).equals(new Point(30000, 0, 0)));
	}

	private static void testGearSources()
	{
		// A 60% craft of 2 x 100 + 1 x 300 makes one piece for 500 / 0.6; an unpriced ingredient leaves it unpriced.
		check("craft cost counts failures", GearSources.craftCost(Map.of(1, 2, 2, 1), 1, 60, id -> (id == 1) ? 100L : 300L) == 833L);
		check("craft cost unpriced", GearSources.craftCost(Map.of(1, 1, 3, 1), 1, 100, id -> (id == 3) ? 0L : 100L) == -1L);
		final List<GearSources.Source> ranked = GearSources.ranked(List.of( //
			new GearSources.Source(GearSources.Kind.DROP, "rare", 50, 0.0001, 0, 0), //
			new GearSources.Source(GearSources.Kind.CRAFT, "unpriced", 7, 1.0, -1, 9), //
			new GearSources.Source(GearSources.Kind.DROP, "common", 50, 0.01, 0, 0), //
			new GearSources.Source(GearSources.Kind.CRAFT, "priced", 7, 0.6, 5000, 8), //
			new GearSources.Source(GearSources.Kind.SHOP, "vendor", 0, 1.0, 900000, 0), //
			new GearSources.Source(GearSources.Kind.EXCHANGE, "pushkin", 0, 1.0, 400000, 0)));
		check("sources ranked", ranked.get(0).kind() == GearSources.Kind.SHOP && ranked.get(1).where().equals("priced") && ranked.get(2).where().equals("unpriced") && ranked.get(3).where().equals("pushkin") && ranked.get(4).where().equals("common") && ranked.get(5).where().equals("rare"));
	}

	private static void testPopulationWipe()
	{
		final TownStock stock = new TownStock();
		stock.add("Giran", 7L, 1060, 40L);
		stock.add("Aden", 8L, 1061, 5L);
		stock.changes(); // as after a save
		stock.wipe();
		check("a wiped stock holds nothing", stock.count("Giran", 1060) == 0L && stock.count("Aden", 1061) == 0L);
		final List<TownStock.Listing> gone = stock.changes();
		check("a wipe marks every listing so the save deletes its rows", (gone.size() == 2) && gone.stream().allMatch(l -> l.count() == 0L));

		final ShotDemand demand = new ShotDemand();
		demand.record("Giran", 1463, 10L, 12L, 1_000_000L);
		demand.clear();
		check("a cleared shot demand has no history", demand.perHour("Giran", 1463, 24, 2_000_000L).wanted() == 0.0);

		final GearOrders orders = new GearOrders();
		orders.wish(5L, 40, 100, 1000L, 1L);
		orders.wish(6L, 52, 101, 1000L, 1L);
		orders.accept(6L, 1L, 900L, 300L, 60_000L, "Giran", 2L);
		check("every order is listed for a reset, a crafting one with its advance included", (orders.all().size() == 2) && orders.all().stream().anyMatch(o -> (o.botId() == 6L) && (o.state() == GearOrders.State.CRAFTING) && (o.advance() == 300L)));
		orders.clear();
		check("cleared gear orders are empty and marked to save", orders.wishes().isEmpty() && (orders.of(5L) == null) && orders.dirty());

		final WantedList wanted = new WantedList();
		wanted.want("Giran", 1864, 100, 1L, 10L, 1L);
		wanted.clear();
		check("a cleared wanted list holds nothing", wanted.entries().isEmpty() && (wanted.remaining(1864) == 0L));

		final PlayerRequests requests = new PlayerRequests();
		requests.open(9L, "Player", 52, 100, Map.of(1, 2L), 1L);
		requests.owe(9L, 500L);
		requests.cancelAll();
		check("a reset cancels player requests and their cooldown but keeps what is owed", requests.all().isEmpty() && (requests.cooldownLeft(9L, 2L) == 0L) && (requests.owed().getOrDefault(9L, 0L) == 500L));
	}

	private static void testSaleReservationsAndAmmo()
	{
		final TownStock stock = new TownStock();
		stock.add("Giran", TownStock.TRADER, 100, 7);
		stock.clean();
		stock.stageSale(1, "Giran", 100, 10);
		stock.stageSale(2, "Giran", 100, 20);
		check("pending sales reserve trader capacity", stock.reservedCount("Giran", 100) == 37);
		check("pending sales are hidden from shops", stock.count("Giran", 100) == 7);
		check("stock-only saves cannot publish pending sales", stock.changes().isEmpty());
		check("pending sales cannot be purchased", stock.take("Giran", 100, 8) == null);
		stock.commitSales(1);
		check("one commit publishes only that seller", stock.count("Giran", 100) == 17);
		check("second seller remains reserved", stock.reservedCount("Giran", 100) == 37);
		stock.commitSales(1);
		check("repeated commit cannot duplicate stock", stock.count("Giran", 100) == 17);
		stock.commitSales(2);
		check("both commits conserve deposits", stock.count("Giran", 100) == 37);
		final ColdBot bot = new ColdBot();
		bot.setArrows(17, 0);
		check("empty archer earns no solo kills", ColdLife.arrowRate(bot, 17, 12, 60_000, 4) == 0);
		bot.setArrows(17, 20);
		check("wrong arrow grade earns no solo kills", ColdLife.arrowRate(bot, 1341, 12, 60_000, 4) == 0);
		check("partial stock limits one minute of bow kills", ColdLife.arrowRate(bot, 17, 12, 60_000, 4) == 5);
		check("partial stock limits longer spans", ColdLife.arrowRate(bot, 17, 12, 120_000, 4) == 2.5);
		check("ammo does not speed up combat", ColdLife.arrowRate(bot, 17, 2, 60_000, 4) == 2);
		check("non-bow combat needs no arrows", ColdLife.arrowRate(bot, 0, 12, 60_000, 4) == 12);
		ColdLife.useArrows(bot, 5, 4);
		check("limited kills consume exactly the available arrows", bot.getArrows() == 0);
		check("unrated party member has its own sentinel", bot.getSoloKillRate() < 0);
		bot.setSoloKillRate(0);
		check("zero party contribution remains a measured rate", bot.getSoloKillRate() == 0);
	}

	private static void testClans()
	{
		final long now = 1_000_000L;
		check("a level 9 bot cannot found a clan", !ClanRules.mayFound(9, 0, 0L, now));
		check("a level 10 bot can", ClanRules.mayFound(10, 0, 0L, now));
		check("not one already in a clan, nor one under the create penalty", !ClanRules.mayFound(40, 7, 0L, now) && !ClanRules.mayFound(40, 0, now + 1, now) && ClanRules.mayFound(40, 0, now, now));
		check("names: 2 to 16 letters and digits", ClanRules.validName("Ab") && ClanRules.validName("Dunael123") && !ClanRules.validName("A") && !ClanRules.validName("Abcdefghijklmnopq") && !ClanRules.validName("Bad Name"));

		check("the clan count set wins; with none, one clan per 100 bots, at least one", (ClanRules.clanCount(500, 15, 100) == 15) && (ClanRules.clanCount(5000, 15, 100) == 15) && (ClanRules.clanCount(500, 0, 100) == 5) && (ClanRules.clanCount(50, 0, 100) == 1) && (ClanRules.clanCount(3100, 0, 100) == 31));
		final Random dice = new Random(11);
		final List<ClanRules.Candidate> pool = new ArrayList<>();
		for (int i = 0; i < 400; i++)
		{
			pool.add(new ClanRules.Candidate(i, 10 + (i % 70), 88 + (i % 31), "z" + (i % 5)));
		}
		final List<ClanRules.Candidate> leaders = ClanRules.chooseLeaders(pool, Set.of(), ClanRules.clanCount(3100, 0, 100));
		final Set<Integer> classes = new HashSet<>();
		for (ClanRules.Candidate leader : leaders)
		{
			classes.add(leader.third());
		}
		check("leaders: 31 of them, one for every third class", (leaders.size() == 31) && (classes.size() == 31));
		check("leaders: never more than the clans wanted, each from a different third class first", (ClanRules.chooseLeaders(pool, Set.of(), 15).size() == 15) && (ClanRules.chooseLeaders(pool, Set.of(), 15).stream().map(ClanRules.Candidate::third).distinct().count() == 15) && ClanRules.chooseLeaders(pool, Set.of(), 0).isEmpty());
		check("a covered class gets no second leader before the others", ClanRules.chooseLeaders(pool, Set.of(88), 30).stream().noneMatch(c -> c.third() == 88));
		check("a class nobody can lead is left out, the rest still get theirs", ClanRules.chooseLeaders(pool.stream().filter(c -> c.third() != 100).toList(), Set.of(), 30).stream().map(ClanRules.Candidate::third).distinct().count() == 30);
		check("past the floor the highest levels lead", ClanRules.chooseLeaders(pool, Set.of(), 33).stream().filter(c -> c.level() >= 79).count() >= 3);

		final int[] sizes = new int[4];
		final int[] ambitions = new int[4];
		final int[] stances = new int[3];
		boolean inBands = true;
		boolean sizeFits = true;
		final int n = 20_000;
		for (int i = 0; i < n; i++)
		{
			final ClanRules.Roll roll = ClanRules.roll(dice, 30, 50, 80);
			sizes[java.util.Arrays.binarySearch(ClanRules.SIZES, roll.size())]++;
			final int a = java.util.Arrays.binarySearch(ClanRules.AMBITIONS, roll.ambition());
			ambitions[a]++;
			stances[roll.stance().ordinal()]++;
			final double[] band = ClanRules.TITHE_BANDS[a];
			inBands &= (roll.tithe() >= band[0]) && (roll.tithe() <= band[1]);
			sizeFits &= (roll.ambition() < 7) || (roll.size() >= ((roll.ambition() >= 8) ? 80 : 50));
		}
		check("rolls: the tithe falls in its ambition's band", inBands);
		check("rolls: the size is raised to fit the ambition (7 needs 50, so 80; 8 needs 80)", sizeFits && (ClanRules.fitSize(15, 7, 30, 50, 80) == 80) && (ClanRules.fitSize(15, 8, 30, 50, 80) == 80) && (ClanRules.fitSize(15, 5, 30, 50, 80) == 15) && (ClanRules.fitSize(15, 6, 30, 50, 80) == 30));
		check("rolls: ambitions 40/30/20/10 and stances 70/25/5 percent", (Math.abs(ambitions[0] / (double) n - 0.40) < 0.02) && (Math.abs(ambitions[1] / (double) n - 0.30) < 0.02) && (Math.abs(ambitions[2] / (double) n - 0.20) < 0.02) && (Math.abs(ambitions[3] / (double) n - 0.10) < 0.02) && (Math.abs(stances[0] / (double) n - 0.70) < 0.02) && (Math.abs(stances[1] / (double) n - 0.25) < 0.02) && (Math.abs(stances[2] / (double) n - 0.05) < 0.02));
		check("rolls: every size comes up", (sizes[0] > 0) && (sizes[1] > 0) && (sizes[2] > 0) && (sizes[3] > 0));

		final List<String> crestSets = new ArrayList<>();
		for (int i = 0; i < 60; i++)
		{
			crestSets.add("clan-" + i);
		}
		final Set<String> used = new HashSet<>(Set.of("clan-0", "clan-1"));
		boolean unique = true;
		for (int i = 0; i < 58; i++)
		{
			final String set = ClanRules.pickCrest(crestSets, used, dice);
			unique &= (set != null) && used.add(set);
		}
		check("crests: no set is worn twice, and none is left when all are used", unique && (ClanRules.pickCrest(crestSets, used, dice) == null));

		final ClanRules.Candidate leader = new ClanRules.Candidate(1, 50, 90, "gludio");
		final List<ClanRules.Candidate> near = ClanRules.nearest(leader, List.of(new ClanRules.Candidate(2, 50, 0, "giran"), new ClanRules.Candidate(3, 20, 0, "gludio"), new ClanRules.Candidate(4, 49, 0, "giran"), new ClanRules.Candidate(5, 80, 0, null)), 3);
		check("recruits: the leader's zone first, then the nearest level", near.stream().map(ClanRules.Candidate::id).toList().equals(List.of(3L, 2L, 4L)));
		check("recruits: up to the target or the server's cap, whichever is lower", (ClanRules.room(30, 10, 4) == 6) && (ClanRules.room(15, 40, 15) == 0) && (ClanRules.room(15, 40, 20) == 0) && (ClanRules.room(80, 40, 3) == 37));

		final ClanRules.Book book = new ClanRules.Book();
		book.put(new ClanRules.Entry(268500001, new ClanRules.Roll(40, 7, 6.35, ClanRules.Stance.AGGRESSIVE), "clan-0123"));
		book.put(new ClanRules.Entry(268500002, new ClanRules.Roll(15, 2, 1.0, ClanRules.Stance.PEACEFUL), ""));
		final ClanRules.Book reloaded = new ClanRules.Book();
		reloaded.decode(book.encode() + "garbage\n");
		check("writing the book out does not mark it saved; only a save that reached the disk does", book.dirty() && !book.encode().isEmpty() && book.dirty());
		book.saved();
		check("after a save that reached the disk the book is clean until the next change", !book.dirty());
		check("the book survives a restart, a damaged line is skipped", reloaded.entries().size() == 2 && reloaded.get(268500001).equals(book.get(268500001)) && reloaded.get(268500002).equals(book.get(268500002)) && !reloaded.dirty());
		boolean snapshot = true;
		try
		{
			for (ClanRules.Entry entry : reloaded.entries())
			{
				reloaded.put(new ClanRules.Entry(entry.clanId() + 10, entry.roll(), entry.crest())); // a hot founding recorded while the pass reads
			}
		}
		catch (java.util.ConcurrentModificationException e)
		{
			snapshot = false;
		}
		check("the book's entries are a snapshot: a founding recorded mid-read does not break the reader", snapshot && (reloaded.entries().size() == 4));

		final ColdBot member = new ColdBot();
		member.setId(7);
		member.setCharId(9001);
		final ColdBot fresh = new ColdBot();
		fresh.setId(8);
		final List<ColdBot> bots = List.of(member, fresh);
		ClanRules.restoreMembership(bots, Map.of(9001L, 268500001));
		check("membership comes back from the server's rows after a restart; a bot with no character has none", (member.getClanId() == 268500001L) && (fresh.getClanId() == 0L));
		check("a bot that goes hot is linked to its clan once, and again if it lost the link", ClanRules.needsAttach(268500001, false, 268500001) && ClanRules.needsAttach(268500001, true, 0) && !ClanRules.needsAttach(268500001, true, 268500001) && !ClanRules.needsAttach(0, false, 0));
		ClanRules.restoreMembership(bots, Map.of(9001L, 268500001));
		check("and a hot-then-cold bot keeps its clan id", member.getClanId() == 268500001L);
	}

	/** A stub of the clan quest fights: each span of a hunt kills its monster {@code perSpan} times in {@code spanMs}; the hunts named in {@code dry} kill nothing. */
	private static ClanQuests.Fights questFights(long spanMs, int perSpan, java.util.Set<String> dry)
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

	/** Owner items 17 and 18: one Scroll of Escape per teleported trip, and the walk when the traveller cannot pay the route's fee. */
	private static void testClanQuestTrips()
	{
		final ClanQuests.Purse purse = new ClanQuests.Purse(10_000L, 3L, false);
		check("a teleported trip needs a scroll beyond the one kept for home and the fee from what is left", ClanQuests.canTeleport(purse, 0, 0L, 5_000L) && ClanQuests.canTeleport(purse, 1, 5_000L, 5_000L) && !ClanQuests.canTeleport(purse, 2, 0L, 0L) && !ClanQuests.canTeleport(purse, 1, 6_000L, 5_000L));
		final ZoneCatalog.Point here = new ZoneCatalog.Point(83000, 148000, -3400);
		final Map<Long, ZoneCatalog.Point> crew = new java.util.LinkedHashMap<>();
		crew.put(2L, here);
		crew.put(3L, here);
		crew.put(4L, here);
		final Map<Long, Long> rich = Map.of(2L, 50_000L, 3L, 50_000L, 4L, 50_000L);
		final java.util.function.BiFunction<ClanQuests.Purse, Map<Long, Long>, ClanQuests.Result> runWith = (p, held) ->
		{
			final ClanQuests.Fights base = questFights(30_000L, 5, Set.of());
			return ClanQuests.alliance(1L, here, crew, new ClanQuests.Fights()
			{
				@Override
				public ClanQuests.Span span(long bot, String hunt)
				{
					return base.span(bot, hunt);
				}

				@Override
				public ClanQuests.Span partySpan(List<Long> team, String hunt)
				{
					return base.partySpan(team, hunt);
				}

				@Override
				public ZoneCatalog.Point at(String hunt)
				{
					return base.at(hunt);
				}

				@Override
				public long travelMs(ZoneCatalog.Point from, ZoneCatalog.Point to)
				{
					return base.travelMs(from, to);
				}

				@Override
				public ClanQuests.Way way(ZoneCatalog.Point from, ZoneCatalog.Point to)
				{
					final long walk = base.travelMs(from, to);
					return new ClanQuests.Way(walk, Math.min(walk, 30_000L) - 1L, 2_000L); // the teleport always a little sooner, 2000 adena
				}

				@Override
				public ClanQuests.Purse purse(long bot)
				{
					return p;
				}

				@Override
				public ClanQuests.Span fight(List<Long> team, List<Integer> foes)
				{
					return base.fight(team, foes);
				}
			}, held, 60_000L, new Random(3));
		};
		final java.util.function.Function<ClanQuests.Purse, ClanQuests.Result> run = p -> runWith.apply(p, rich);
		final ClanQuests.Result paid = run.apply(new ClanQuests.Purse(1_000_000L, 100L, false));
		final int scrolls = paid.escapes().values().stream().mapToInt(Integer::intValue).sum();
		final long fees = paid.fees().values().stream().mapToLong(Long::longValue).sum();
		check("each teleported trip uses one Scroll of Escape and owes its fee", (scrolls > 1) && (fees == (scrolls * 2_000L)) && paid.done());
		final ClanQuests.Result broke = run.apply(new ClanQuests.Purse(0L, 100L, false));
		check("a traveller that cannot pay the fee walks: no scroll, no fee, a longer run", broke.escapes().isEmpty() && broke.fees().isEmpty() && (broke.ms() > paid.ms()));
		final ClanQuests.Result free = run.apply(new ClanQuests.Purse(0L, 100L, true));
		check("a free teleport needs no adena: it teleports and owes nothing", (free.escapes().values().stream().mapToInt(Integer::intValue).sum() == scrolls) && free.fees().isEmpty());
		final ClanQuests.Result one = run.apply(new ClanQuests.Purse(1_000_000L, 1L, false));
		check("with one scroll it walks every trip (the scroll is for home)", one.escapes().isEmpty());
		final ClanQuests.Result three = run.apply(new ClanQuests.Purse(1_000_000L, 3L, false));
		check("with three scrolls each traveller teleports at most twice", !three.escapes().isEmpty() && three.escapes().values().stream().allMatch(n -> n <= 2));
		final Map<Long, Long> justEnough = Map.of(2L, ClanQuests.CHEST_FEE, 3L, ClanQuests.CHEST_FEE, 4L, ClanQuests.CHEST_FEE);
		final ClanQuests.Result payerShort = runWith.apply(new ClanQuests.Purse(1_000_000L, 100L, false), justEnough);
		final ClanQuests.Result payerWalked = runWith.apply(new ClanQuests.Purse(1_000_000L, 1L, false), justEnough);
		check("the trips' fees come out of the adena Athrea is paid from", !payerShort.done() && payerShort.reason().contains("Athrea") && payerWalked.done());
		final long tight = ClanQuests.CHEST_FEE + 2_000L; // Athrea's fee and one trip's fee
		final ClanQuests.Result kept = runWith.apply(new ClanQuests.Purse(tight, 100L, false), Map.of(2L, tight, 3L, tight, 4L, tight));
		check("Q501 herb hunters' teleports keep Athrea's fee: a tight purse still pays her", kept.done() && kept.fees().entrySet().stream().filter(e -> e.getKey() != 1L).allMatch(e -> e.getValue() <= 2_000L));
		check("a teleport keeps a reserve only when it costs a fee", ClanQuests.canTeleport(new ClanQuests.Purse(tight, 3L, false), 0, 0L, 2_000L, ClanQuests.CHEST_FEE) && !ClanQuests.canTeleport(new ClanQuests.Purse(tight, 3L, false), 0, 1L, 2_000L, ClanQuests.CHEST_FEE) && ClanQuests.canTeleport(new ClanQuests.Purse(0L, 3L, true), 0, 0L, 0L, ClanQuests.CHEST_FEE));
		final ClanQuests.Saved saved = new ClanQuests.Saved(5, ClanQuests.ALLIANCE_MANIFESTO, 9L, 60_000L, 1_000L, 1L, here, new java.util.LinkedHashMap<>(crew), new java.util.LinkedHashMap<>(rich), new ArrayList<>(), new java.util.LinkedHashMap<>(Map.of(1L, new ClanQuests.Purse(123L, 4L, true), 2L, new ClanQuests.Purse(5L, 2L, false))));
		final ClanQuests.Saved back = ClanQuests.decode(ClanQuests.encode(new ClanQuests.Book(List.of(saved), Map.of()))).runs().get(0);
		check("the purses are saved with the run", back.purses().equals(saved.purses()));
		final ClanQuests.Saved old = ClanQuests.decode("run|5|3874|9|60000|1000|1|1,2,3\nmember|2|1,2,3|10\n").runs().get(0);
		check("a run saved before purses reads back with none", old.purses().isEmpty() && (old.adena().get(2L) == 10L));
	}

	/** Owner item 1: the academy, royal guards and orders of knights, and the academy's graduation, by the server's rules. */
	private static void testClanUnits()
	{
		check("the academy takes level 40 and below with no 2nd class (Clan.java:2274)", ClanRules.mayJoinAcademy(40, 1) && ClanRules.mayJoinAcademy(1, 0) && !ClanRules.mayJoinAcademy(41, 1) && !ClanRules.mayJoinAcademy(30, 2) && !ClanRules.mayJoinAcademy(30, -1));
		check("a member graduates at its 2nd class change, only with a join level", ClanRules.graduates(20, 2) && ClanRules.graduates(20, 3) && !ClanRules.graduates(20, 1) && !ClanRules.graduates(0, 2));
		check("the graduation pays the server's reputation by join level (650 to 16, 190 from 39, 20 less a level between)", (ClanRules.graduationReputation(10, 190, 650) == 650) && (ClanRules.graduationReputation(16, 190, 650) == 650) && (ClanRules.graduationReputation(20, 190, 650) == 570) && (ClanRules.graduationReputation(38, 190, 650) == 210) && (ClanRules.graduationReputation(39, 190, 650) == 190) && (ClanRules.graduationReputation(40, 190, 650) == 190));
		final java.util.List<ClanRules.SkillOption> skillOptions = java.util.List.of(new ClanRules.SkillOption(370, 1, 500, true), new ClanRules.SkillOption(376, 1, 1000, true), new ClanRules.SkillOption(377, 1, 1000, true), new ClanRules.SkillOption(375, 1, 3900, true), new ClanRules.SkillOption(378, 1, 3900, false));
		final Set<ClanRules.ClanRole> tankDamage = Set.of(ClanRules.ClanRole.TANK, ClanRules.ClanRole.DAMAGE);
		check("a clan skill helping the members' roles beats a cheaper one that helps all", ClanRules.pickSkill(skillOptions, tankDamage, 5_000, 0).skillId() == 376);
		check("a clan skill for a role the clan lacks is not taken (Clarity needs a healer or buffer)", ClanRules.pickSkill(java.util.List.of(new ClanRules.SkillOption(375, 1, 900, true)), tankDamage, 5_000, 0) == null);
		check("the reputation reserve is kept: what leaves it short is skipped, the universal skill is taken", ClanRules.pickSkill(skillOptions, tankDamage, 1_900, 1_000).skillId() == 370);
		check("the clan skill items are not special raid loot: the trader never buys them (they reach the bag, then the warehouse)", ClanRules.isSkillItem(8166) && ClanRules.isSkillItem(8176) && !ClanRules.isSkillItem(1419));
		check("a skill whose item the clan lacks is not taken", ClanRules.pickSkill(java.util.List.of(new ClanRules.SkillOption(378, 1, 900, false)), tankDamage, 9_000, 0) == null);
		check("the reserve is the next level's cost while below the ambition, plus the wanted unit", (ClanRules.skillReserve(5, 8, new int[] {5_000, 10_000, 20_000}, 0) == 5_000) && (ClanRules.skillReserve(8, 8, new int[] {5_000, 10_000, 20_000}, 0) == 0) && (ClanRules.skillReserve(6, 6, new int[] {5_000, 10_000, 20_000}, 3_000) == 3_000));
		final int[] req = { 30, 50, 80 };
		check("no unit while the pledges hold the clan's aim", ClanRules.nextSubUnit(8, 8, 50_000, 40, 40, Set.of(), 5_000, 10_000, req) == ClanRules.MAIN);
		check("no unit below clan level 5", ClanRules.nextSubUnit(4, 8, 50_000, 80, 40, Set.of(), 5_000, 10_000, req) == ClanRules.MAIN);
		check("the academy first, at level 5, for no reputation", ClanRules.nextSubUnit(5, 8, 0, 80, 40, Set.of(), 5_000, 10_000, req) == ClanRules.ACADEMY);
		check("no royal guard at level 5", ClanRules.nextSubUnit(5, 5, 50_000, 80, 60, Set.of(ClanRules.ACADEMY), 5_000, 10_000, req) == ClanRules.MAIN);
		check("no royal guard while the pledges hold the next level's members: the reputation goes to the level (level 6: 60 hold level 7's 50)", ClanRules.nextSubUnit(6, 8, 50_000, 80, 60, Set.of(ClanRules.ACADEMY), 5_000, 10_000, req) == ClanRules.MAIN);
		check("a royal guard at level 7 for its reputation when level 8's 80 do not fit", ClanRules.nextSubUnit(7, 8, 6_000, 80, 60, Set.of(ClanRules.ACADEMY), 5_000, 10_000, req) == 100);
		check("and a clan at its ambition fills to its aim", ClanRules.nextSubUnit(6, 6, 6_000, 80, 60, Set.of(ClanRules.ACADEMY), 5_000, 10_000, req) == 100);
		check("nor below its cost", ClanRules.nextSubUnit(7, 8, 4_999, 80, 60, Set.of(ClanRules.ACADEMY), 5_000, 10_000, req) == ClanRules.MAIN);
		check("the second royal guard after the first", ClanRules.nextSubUnit(7, 8, 6_000, 100, 80 - 1, Set.of(ClanRules.ACADEMY, 100), 5_000, 10_000, req) == 200);
		check("orders of knights from level 7 for their cost, in the server's order", (ClanRules.nextSubUnit(8, 8, 10_000, 120, 100, Set.of(ClanRules.ACADEMY, 100, 200), 5_000, 10_000, req) == 1001) && (ClanRules.nextSubUnit(8, 8, 10_000, 120, 110, Set.of(ClanRules.ACADEMY, 100, 200, 1001, 1002), 5_000, 10_000, req) == 2001) && (ClanRules.nextSubUnit(8, 8, 9_999, 120, 100, Set.of(ClanRules.ACADEMY, 100, 200), 5_000, 10_000, req) == ClanRules.MAIN) && (ClanRules.nextSubUnit(6, 6, 50_000, 120, 100, Set.of(ClanRules.ACADEMY, 100, 200), 5_000, 10_000, req) == ClanRules.MAIN));
		check("a pledge takes up to its cap and the clan up to its aim", (ClanRules.unitRoom(80, 75, 20, 18) == 2) && (ClanRules.unitRoom(80, 70, 20, 5) == 10) && (ClanRules.unitRoom(80, 80, 20, 0) == 0) && (ClanRules.unitRoom(80, 85, 20, 0) == 0) && (ClanRules.unitRoom(80, 40, 20, 25) == 0));
	}

	/** Owner item 19: the raid points go to the party drawn by its share of the damage (the expected last hitter). */
	private static void testRaidLastHit()
	{
		final double[] dps = new double[18];
		for (int i = 0; i < 18; i++)
		{
			dps[i] = (i < 9) ? 1.0 : 3.0;
		}
		final double[] shares = RaidPlanner.partyShares(dps);
		check("each party's share of the damage", (shares.length == 2) && (Math.abs(shares[0] - 0.25) < 1e-9) && (Math.abs(shares[1] - 0.75) < 1e-9));
		check("the last hit is drawn by the shares", (RaidPlanner.lastHitParty(shares, 0.0) == 0) && (RaidPlanner.lastHitParty(shares, 0.2499) == 0) && (RaidPlanner.lastHitParty(shares, 0.25) == 1) && (RaidPlanner.lastHitParty(shares, 0.9999) == 1));
		check("one party always lands it", (RaidPlanner.lastHitParty(RaidPlanner.partyShares(new double[] { 5, 1, 0 }), 0.99) == 0));
		final double[] none = RaidPlanner.partyShares(new double[10]);
		check("with no damage, by members (9 and 1)", (Math.abs(none[0] - 0.9) < 1e-9) && (Math.abs(none[1] - 0.1) < 1e-9));
		final Random dice = new Random(4);
		int second = 0;
		for (int i = 0; i < 4000; i++)
		{
			second += RaidPlanner.lastHitParty(shares, dice.nextDouble());
		}
		check("and over many raids the second party lands about three in four", Math.abs((second / 4000.0) - 0.75) < 0.03);
	}

	private static void testClanQuests()
	{
		final ZoneCatalog.Point here = new ZoneCatalog.Point(83000, 148000, -3400);
		final Map<Long, ZoneCatalog.Point> crew = new java.util.LinkedHashMap<>();
		crew.put(2L, here);
		crew.put(3L, here);
		crew.put(4L, here);
		final Map<Long, Long> rich = Map.of(2L, 50_000L, 3L, 50_000L, 4L, 50_000L);
		boolean allDone = true;
		boolean statueOnly = true;
		for (int seed = 0; seed < 40; seed++)
		{
			final ClanQuests.Result r = ClanQuests.alliance(1L, here, crew, questFights(30_000L, 5, Set.of()), rich, 60_000L, new Random(seed));
			allDone &= r.done() && (r.fee() == ClanQuests.CHEST_FEE) && crew.containsKey(r.payer());
			statueOnly &= r.deaths().values().stream().mapToInt(Integer::intValue).sum() <= 3; // nobody dies hunting in the stub: only the statue kills
		}
		check("Q501 is done with quick hunts, every roll of the dice: the chests always give the fourth bingo by the sixteenth, a member pays Athrea", allDone);
		check("and only the Statue of Offering kills (at most once each member)", statueOnly);
		final ClanQuests.Result slow = ClanQuests.alliance(1L, here, crew, questFights(ClanQuests.POISON_MS, 1, Set.of()), rich, 60_000L, new Random(1));
		check("Q501 is lost when the herbs and the Blood come back after the poison wore off", !slow.done() && slow.reason().contains("poison"));
		final ClanQuests.Result poor = ClanQuests.alliance(1L, here, crew, questFights(30_000L, 5, Set.of()), Map.of(), 60_000L, new Random(1));
		check("and when the member with the first herb cannot pay Athrea", !poor.done() && poor.reason().contains("pay"));
		final ClanQuests.Result dry = ClanQuests.alliance(1L, here, crew, questFights(30_000L, 5, Set.of("vanor")), rich, 60_000L, new Random(1));
		check("a hunt with no kills is given up, not played forever", !dry.done() && dry.reason().contains("vanor"));
		final Map<Long, ZoneCatalog.Point> hunters = new java.util.LinkedHashMap<>(crew);
		final ClanQuests.Result seal = ClanQuests.aspiration(1L, here, hunters, questFights(30_000L, 5, Set.of()), 60_000L, new Random(7));
		check("Q503 is done with quick hunts: eggs, power stones, the six keys and the coffer", seal.done() && (seal.ms() > 0L) && seal.log().contains("Opened the Coffer for the Scepter of Judgement"));
		final ClanQuests.Result noKeys = ClanQuests.aspiration(1L, here, hunters, questFights(30_000L, 5, Set.of("keymaster")), 60_000L, new Random(7));
		check("Q503 stops when the Grave Keymasters cannot be killed", !noKeys.done() && noKeys.reason().contains("Keys"));
		final ClanQuests.Result wyrms = ClanQuests.aspiration(1L, here, hunters, questFights(30_000L, 5, Set.of("blitz")), 60_000L, new Random(7));
		check("Q503 stops when the Blitz Wyrms beat the party, each try costing every fighter a death", !wyrms.done() && wyrms.reason().contains("Blitz") && wyrms.deaths().values().stream().allMatch(d -> d == 5) && (wyrms.deaths().size() == 4));
		// Athrea's fee only when the chests were fought: a chest fight that cannot be played (null) spawns nothing to pay for; a lost one does.
		final ClanQuests.Fights base = questFights(30_000L, 5, Set.of());
		final ClanQuests.Fights noChests = new ClanQuests.Fights()
		{
			@Override
			public ClanQuests.Span span(long bot, String hunt)
			{
				return base.span(bot, hunt);
			}

			@Override
			public ClanQuests.Span partySpan(List<Long> team, String hunt)
			{
				return base.partySpan(team, hunt);
			}

			@Override
			public ZoneCatalog.Point at(String hunt)
			{
				return base.at(hunt);
			}

			@Override
			public long travelMs(ZoneCatalog.Point from, ZoneCatalog.Point to)
			{
				return base.travelMs(from, to);
			}

			@Override
			public ClanQuests.Span fight(List<Long> team, List<Integer> foes)
			{
				return null;
			}
		};
		final ClanQuests.Result unplayed = ClanQuests.alliance(1L, here, crew, noChests, rich, 60_000L, new Random(1));
		check("Q501: chests that could not be fought cost no fee", !unplayed.done() && (unplayed.fee() == 0L) && (unplayed.payer() == 0L));
		final ClanQuests.Result lostChests = ClanQuests.alliance(1L, here, crew, questFights(30_000L, 5, Set.of("chests")), rich, 60_000L, new Random(1));
		check("and chests fought and lost still cost Athrea's fee", !lostChests.done() && (lostChests.fee() == ClanQuests.CHEST_FEE) && crew.containsKey(lostChests.payer()));
		check("the run's spawned foes are measured up front: Q501 all five chests, Q503 the Blitz Wyrm and the Grave Keymaster", ClanQuests.spawnedFoes(ClanQuests.ALLIANCE_MANIFESTO).equals(List.of(27173, 27174, 27175, 27176, 27177)) && ClanQuests.spawnedFoes(ClanQuests.SEAL_OF_ASPIRATION).equals(List.of(27178, 27179)));
		check("only the members who fight them are measured: Q501 the three herb hunters (one pays and fights the chests), Q503 everyone", ClanQuests.spawnedFighters(ClanQuests.ALLIANCE_MANIFESTO, List.of(1L, 2L, 3L, 4L)).equals(List.of(2L, 3L, 4L)) && ClanQuests.spawnedFighters(ClanQuests.SEAL_OF_ASPIRATION, List.of(1L, 2L, 3L)).equals(List.of(1L, 2L, 3L)));
		check("a not-ready quest fight waits until the cap, then is played", ClanQuests.waitForMeasures(1_000L, 1_000L + 59_999L, 60_000L) && !ClanQuests.waitForMeasures(1_000L, 1_000L + 60_000L, 60_000L));
	}


	/** The clan director replays a run's script every tick with the same dice, answering the fights it played before from a record (LivingClans.replay). */
	private static void testClanQuestReplay()
	{
		final ZoneCatalog.Point here = new ZoneCatalog.Point(83000, 148000, -3400);
		final Map<Long, ZoneCatalog.Point> crew = new java.util.LinkedHashMap<>();
		crew.put(2L, here);
		crew.put(3L, here);
		crew.put(4L, here);
		final ClanQuests.Result whole = ClanQuests.aspiration(1L, here, crew, questFights(30_000L, 2, Set.of()), 60_000L, new Random(11));
		// The same run, one new fight a "tick": every replay starts over and stops at the first fight not played yet.
		final List<ClanQuests.Span> played = new ArrayList<>();
		final ClanQuests.Fights live = questFights(30_000L, 2, Set.of());
		ClanQuests.Result replayed = null;
		int ticks = 0;
		while ((replayed == null) && (ticks++ < 10_000))
		{
			final int[] next = { 0 };
			final boolean[] fought = { false };
			final java.util.function.Function<Supplier<ClanQuests.Span>, ClanQuests.Span> play = fight ->
			{
				if (next[0] < played.size())
				{
					return played.get(next[0]++);
				}
				if (fought[0])
				{
					throw new IllegalStateException("wait");
				}
				fought[0] = true;
				played.add(fight.get());
				return played.get(next[0]++);
			};
			try
			{
				replayed = ClanQuests.aspiration(1L, here, crew, new ClanQuests.Fights()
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
				}, 60_000L, new Random(11));
			}
			catch (IllegalStateException e)
			{
				// waits for the next tick
			}
		}
		check("a clan quest replayed one fight a tick ends as the run played at once", (replayed != null) && (replayed.done() == whole.done()) && (replayed.ms() == whole.ms()) && replayed.log().equals(whole.log()) && (played.size() > 1));
	}

	/** Clan quest runs: their trips (time and gatekeeper fees), each fight told when it is due, and a run saved mid-way that goes on after a restart. */
	private static void testClanQuestRuns()
	{
		// Trips: Alpha -> Beta -> Gamma by gatekeeper (5,000 + 3,000), no direct way from Alpha to Gamma.
		final ZoneCatalog.Town alpha = new ZoneCatalog.Town("Alpha", new ZoneCatalog.Point(0, 0, 0), new ZoneCatalog.Point(0, 0, 0), new ZoneCatalog.Point(0, 0, 0), Map.of("Beta", 5_000L), Map.of());
		final ZoneCatalog.Town beta = new ZoneCatalog.Town("Beta", new ZoneCatalog.Point(100_000, 0, 0), new ZoneCatalog.Point(100_000, 0, 0), new ZoneCatalog.Point(100_000, 0, 0), Map.of("Alpha", 5_000L, "Gamma", 3_000L), Map.of());
		final ZoneCatalog.Town gamma = new ZoneCatalog.Town("Gamma", new ZoneCatalog.Point(200_000, 0, 0), new ZoneCatalog.Point(200_000, 0, 0), new ZoneCatalog.Point(200_000, 0, 0), Map.of("Beta", 3_000L), Map.of());
		final ZoneCatalog towns = new ZoneCatalog(List.of(alpha, beta, gamma), List.of());
		final ZoneCatalog.Point start = new ZoneCatalog.Point(1_000, 0, 0);
		final ZoneCatalog.Point far = new ZoneCatalog.Point(200_500, 0, 0);
		final ClanQuests.Way longWay = ClanQuests.ways(start, far, towns, 100.0, 20_000L);
		check("a far stop is reached by a Scroll of Escape and two gatekeeper hops (a scroll's cast each) and a walk, paying both fees",
			(longWay.teleportMs() == ((3 * 20_000L) + TravelLeg.walk(gamma.arrival(), far, 0L, 100.0).durationMs())) && (longWay.fee() == 8_000L) && (longWay.teleportMs() < longWay.walkMs()));
		final ClanQuests.Way shortWay = ClanQuests.ways(start, new ZoneCatalog.Point(3_000, 0, 0), towns, 100.0, 20_000L);
		check("a near stop is sooner on foot", (shortWay.walkMs() == 20_000L) && (shortWay.walkMs() < shortWay.teleportMs()));
		final ZoneCatalog island = new ZoneCatalog(List.of(alpha, new ZoneCatalog.Town("Gamma", gamma.arrival(), gamma.gatekeeper(), gamma.grocer(), Map.of(), Map.of())), List.of());
		check("with no gatekeeper way it walks, however far", ClanQuests.ways(start, far, island, 100.0, 20_000L).teleportMs() == Long.MAX_VALUE);

		// Every fight is told when it starts on the run's clock, in order, before it is asked for; the fees are added up per traveller.
		final ZoneCatalog.Point here = new ZoneCatalog.Point(83000, 148000, -3400);
		final Map<Long, ZoneCatalog.Point> crew = new java.util.LinkedHashMap<>();
		crew.put(2L, here);
		crew.put(3L, here);
		crew.put(4L, here);
		final ClanQuests.Fights stub = questFights(30_000L, 2, Set.of());
		final List<Long> dues = new ArrayList<>();
		final int[] asked = { 0 };
		final int[] trips = { 0 };
		final ClanQuests.Fights timed = new ClanQuests.Fights()
		{
			@Override
			public ClanQuests.Span span(long bot, String hunt)
			{
				asked[0]++;
				return stub.span(bot, hunt);
			}

			@Override
			public ClanQuests.Span partySpan(List<Long> team, String hunt)
			{
				asked[0]++;
				return stub.partySpan(team, hunt);
			}

			@Override
			public ZoneCatalog.Point at(String hunt)
			{
				return stub.at(hunt);
			}

			@Override
			public long travelMs(ZoneCatalog.Point from, ZoneCatalog.Point to)
			{
				return stub.travelMs(from, to);
			}

			@Override
			public ClanQuests.Way way(ZoneCatalog.Point from, ZoneCatalog.Point to)
			{
				trips[0]++;
				final long walk = stub.travelMs(from, to);
				return new ClanQuests.Way(walk, walk - 1L, 10L); // always teleported (no purse: by time), 10 adena
			}

			@Override
			public void due(long ms)
			{
				dues.add(ms);
			}

			@Override
			public ClanQuests.Span fight(List<Long> team, List<Integer> foes)
			{
				asked[0]++;
				return stub.fight(team, foes);
			}
		};
		final ClanQuests.Result seal = ClanQuests.aspiration(1L, here, crew, timed, 60_000L, new Random(11));
		check("each fight is told its start first, the first one after the walks to it (Gustav, Martien, Kurtz, Lutz), none after the run's end",
			seal.done() && (dues.size() == asked[0]) && (dues.get(0) > 0L) && dues.stream().allMatch(t -> t <= seal.ms()));
		check("the gatekeeper fees are added up per traveller, the leader's walks too", (seal.fees().values().stream().mapToLong(Long::longValue).sum() == (10L * trips[0])) && (seal.fees().getOrDefault(1L, 0L) > 0L));

		// A run saved after some fights, read back and replayed with those fights answered from the record, ends as the run played at once.
		final ClanQuests.Result whole = ClanQuests.aspiration(1L, here, crew, questFights(30_000L, 2, Set.of()), 60_000L, new Random(11));
		final List<ClanQuests.Span> played = new ArrayList<>();
		final ClanQuests.Fights live = questFights(30_000L, 2, Set.of());
		final int cut = 7;
		final java.util.function.Function<Supplier<ClanQuests.Span>, ClanQuests.Span> record = fight ->
		{
			if (played.size() >= cut)
			{
				throw new IllegalStateException("restart");
			}
			final ClanQuests.Span span = fight.get();
			played.add(span);
			return span;
		};
		try
		{
			ClanQuests.aspiration(1L, here, crew, recording(live, record), 60_000L, new Random(11));
		}
		catch (IllegalStateException e)
		{
			// the server stops here
		}
		final ClanQuests.Span real = played.get(1);
		played.set(1, null); // a fight that could not be fought is saved too
		final ClanQuests.Saved saved = new ClanQuests.Saved(268_500_001, ClanQuests.SEAL_OF_ASPIRATION, 11L, 60_000L, 5_000L, 1L, here, crew, Map.of(2L, 10L, 3L, 20L, 4L, 30L), played);
		final String text = ClanQuests.encode(new ClanQuests.Book(List.of(saved), Map.of(268_500_002, 99L)));
		final ClanQuests.Book back = ClanQuests.decode(text);
		check("a saved run reads back as it was: the members, where they stood, their adena, the fights played (a null one too), the retry times",
			(back.runs().size() == 1) && back.runs().get(0).equals(saved) && back.retryAt().equals(Map.of(268_500_002, 99L)) && (back.runs().get(0).played().get(1) == null));
		check("a broken saved run is dropped, the others are kept", ClanQuests.decode(text + "run|1|2|x\nmember|9|1,2,3|0\n" + text).runs().equals(List.of(saved, saved)));
		played.set(1, real); // back to what was really fought, for the replay
		final List<ClanQuests.Span> restored = new ArrayList<>(ClanQuests.decode(ClanQuests.encode(new ClanQuests.Book(List.of(new ClanQuests.Saved(1, ClanQuests.SEAL_OF_ASPIRATION, 11L, 60_000L, 0L, 1L, here, crew, Map.of(), played)), Map.of()))).runs().get(0).played());
		final int[] next = { 0 };
		final ClanQuests.Result resumed = ClanQuests.aspiration(1L, here, crew, recording(live, fight -> (next[0] < restored.size()) ? restored.get(next[0]++) : fight.get()), 60_000L, new Random(11));
		check("a run saved mid-way goes on after a restart and ends as the run played at once", (resumed.done() == whole.done()) && (resumed.ms() == whole.ms()) && resumed.log().equals(whole.log()) && (next[0] == cut));

		// Clan levels 6 to 8 take reputation and members (Clan.levelUpClan); the defaults of Feature.ini: 5,000/10,000/20,000 and 30/50/80.
		final int[] costs = { 5_000, 10_000, 20_000 };
		final int[] members = { 30, 50, 80 };
		check("a level 5 clan with 5,000 reputation and 30 members goes to 6 for 5,000", ClanRules.reputationCost(5, 8, 5_000, 30, costs, members) == 5_000);
		check("not one point or one member short", (ClanRules.reputationCost(5, 8, 4_999, 30, costs, members) < 0) && (ClanRules.reputationCost(5, 8, 5_000, 29, costs, members) < 0));
		check("level 7 to 8 costs 20,000 and 80 members; none past 8, none below 5, none past the ambition",
			(ClanRules.reputationCost(7, 8, 20_000, 80, costs, members) == 20_000) && (ClanRules.reputationCost(8, 9, 99_999, 999, costs, members) < 0) && (ClanRules.reputationCost(4, 8, 99_999, 999, costs, members) < 0) && (ClanRules.reputationCost(5, 5, 99_999, 999, costs, members) < 0));
	}

	/** @return the fights, each span and fight passed through {@code play} (the record of a run) */
	private static ClanQuests.Fights recording(ClanQuests.Fights live, java.util.function.Function<Supplier<ClanQuests.Span>, ClanQuests.Span> play)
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

	private static void testClanCastleRules()
	{
		check("castle mercenaries: the cheapest allowed ticket wins (lowest id on a tie), none when nothing is allowed or priced", (ClanCastleRules.cheapestTicket(new int[]{1, 2, 3, 4}, id -> id != 2, id -> (id == 4) ? 0 : (id == 3) ? 10 : 20) == 3) && (ClanCastleRules.cheapestTicket(new int[]{5, 6}, id -> true, id -> 7) == 5) && (ClanCastleRules.cheapestTicket(new int[]{5}, id -> false, id -> 7) == 0));
		check("castle mercenaries: bought up to the cap less those placed, only from the treasury above the reserve", (ClanCastleRules.mercCount(10_000_000L, 50_000, 0, 5) == 5) && (ClanCastleRules.mercCount(10_000_000L, 50_000, 3, 5) == 2) && (ClanCastleRules.mercCount(10_000_000L, 50_000, 5, 5) == 0) && (ClanCastleRules.mercCount(1_100_000L, 50_000, 0, 5) == 2) && (ClanCastleRules.mercCount(900_000L, 50_000, 0, 5) == 0) && (ClanCastleRules.mercCount(10_000_000L, 0, 0, 5) == 0));
		long mercTreasury = 10_000_000L;
		int mercBought = 0;
		while (ClanCastleRules.mercCount(mercTreasury, 50_000, mercBought, ClanCastleRules.MERC_CAP) > 0)
		{
			mercTreasury -= 50_000;
			mercBought++;
		}
		check("castle mercenaries: the buying loop (stop when none more) buys the cap from an empty keep, not fewer", mercBought == ClanCastleRules.MERC_CAP);
		check("castle tax limit follows the Seal of Strife: Dawn 25, Dusk 5, none 15", (ClanCastleRules.taxLimit(true, false) == 25) && (ClanCastleRules.taxLimit(false, true) == 5) && (ClanCastleRules.taxLimit(false, false) == 15));
		final int greedy = ClanCastleRules.taxPick(new BotTraits(0, 100, 50, 100), 15);
		final int kind = ClanCastleRules.taxPick(new BotTraits(100, 0, 50, 0), 15);
		check("castle tax: a driven aggressive lord taxes more than a sociable gentle one, both inside 1 to the limit, no traits is the middle", (greedy > kind) && (kind >= 1) && (greedy <= 15) && (ClanCastleRules.taxPick(null, 15) == ClanCastleRules.taxPick(new BotTraits(50, 50, 50, 50), 15)) && (ClanCastleRules.taxPick(null, 0) == 0));
		check("castle tax changes rarely: not again inside the rest, at once when never set or over the new limit, never to the same rate", (ClanCastleRules.taxChange(9, 12, 15, 1_000L) == -1) && (ClanCastleRules.taxChange(9, 12, 15, ClanCastleRules.TAX_REST_MS) == 12) && (ClanCastleRules.taxChange(0, 9, 15, 0L) == 9) && (ClanCastleRules.taxChange(20, 5, 5, 0L) == 5) && (ClanCastleRules.taxChange(9, 9, 15, Long.MAX_VALUE) == -1));
		// seed 5016 style numbers: limit 8100 seeds at 5 to 10 adena, crops 9000 at 3 to 9
		final ClanCastleRules.Crop busy = new ClanCastleRules.Crop(5016, 5073, 10, 8100, 9000, 5, 10, 6, 3, 9, 4, 40, 0, 0);
		final ClanCastleRules.Crop sold = new ClanCastleRules.Crop(5017, 5068, 13, 8100, 9000, 5, 10, 6, 3, 9, 4, 0, 1000, 200);
		final ClanCastleRules.Crop idle = new ClanCastleRules.Crop(5018, 5065, 16, 8100, 9000, 5, 10, 6, 3, 9, 4, 0, 0, 0);
		final ClanCastleRules.ManorPlan plan = ClanCastleRules.manorPlan(List.of(busy, sold, idle), 100_000_000L);
		check("manor plan: sized from hunters and last sales, a crop nobody wants is left out", (plan.seeds().size() == 2) && (plan.seeds().get(0).id() == 5017) && (plan.seeds().get(0).amount() == 1200) && (plan.seeds().get(1).id() == 5016) && (plan.seeds().get(1).amount() == 400) && (plan.crops().size() == 2));
		boolean sane = true;
		for (ClanCastleRules.Line line : plan.seeds())
		{
			sane &= (line.amount() > 0) && (line.amount() <= 8100) && (line.price() >= 5) && (line.price() <= 10);
		}
		for (ClanCastleRules.Line line : plan.crops())
		{
			sane &= (line.amount() > 0) && (line.amount() <= 9000) && (line.price() >= 3) && (line.price() <= 9);
		}
		check("manor plan stays inside the server's limits and price ranges", sane);
		final ClanCastleRules.ManorPlan poor = ClanCastleRules.manorPlan(List.of(busy, sold), 10_000L);
		check("manor plan costs at most half the treasury, and nothing is planned from an empty treasury or a world with no demand", (poor.cost() <= 5_000L) && (poor.cost() > 0L) && ClanCastleRules.manorPlan(List.of(busy), 0L).isEmpty() && ClanCastleRules.manorPlan(List.of(idle), 100_000_000L).isEmpty());
		check("manor price: the reference inside the range, never 0", (ClanCastleRules.price(2, 5, 10) == 5) && (ClanCastleRules.price(50, 5, 10) == 10) && (ClanCastleRules.price(0, 0, 0) == 1));
		check("door upgrade price follows the Seal of Strife: x3 Dusk, x0.8 Dawn, as the chamberlain's", (ClanCastleRules.sealPrice(3_000_000, false, false) == 3_000_000) && (ClanCastleRules.sealPrice(3_000_000, true, false) == 2_400_000) && (ClanCastleRules.sealPrice(750_000, false, true) == 2_250_000) && (ClanCastleRules.sealPrice(1_600_001, true, false) == 1_280_000));
		final int[] none =
		{
			0,
			0,
			0,
			0
		};
		final java.util.function.IntBinaryOperator prices = (kindId, level) -> (kindId == 1 ? 3_000_000 : kindId == 2 ? 750_000 : 1_600_000) * (level == 2 ? 1 : level == 3 ? 2 : 3);
		check("defence: nothing is spent from a treasury at its reserve, the reserve is the larger of 1M and 40%", ClanCastleRules.defensePlan(1_000_000L, none, prices).isEmpty() && (ClanCastleRules.reserve(10_000_000L) == 4_000_000L) && (ClanCastleRules.reserve(100L) == 1_000_000L));
		final List<ClanCastleRules.Upgrade> bought = ClanCastleRules.defensePlan(10_000_000L, none, prices);
		long total = 0L;
		for (ClanCastleRules.Upgrade upgrade : bought)
		{
			total += upgrade.price();
		}
		check("defence: the cheapest door first, the best level the money above the reserve pays for, the reserve kept", (bought.get(0).kind() == 2) && (bought.get(0).level() == 5) && (total <= (10_000_000L - ClanCastleRules.reserve(10_000_000L))));
		final int[] done =
		{
			0,
			5,
			5,
			3
		};
		check("defence: a door already at the level is not bought again, a better level is", ClanCastleRules.defensePlan(1_000_000_000L, done, prices).stream().allMatch(u -> u.kind() == 3 ? (u.level() == 5) : false) && (ClanCastleRules.defensePlan(1_000_000_000L, done, prices).size() == 1));
	}

	private static void testClanTreasury()
	{
		final java.util.function.IntPredicate none = item -> false;
		final java.util.function.IntPredicate all = item -> true;
		final ClanRules.Cost first = ClanRules.levelUpCost(0, 2, 20_000L, 650_000L, none);
		final ClanRules.Cost second = ClanRules.levelUpCost(1, 2, 120_000L, 2_500_000L, none);
		check("a clan with funds and a qualifying leader levels up and pays exactly the server cost (0 to 1: 20,000 SP and 650,000 adena)", (first != null) && (first.sp() == 20_000L) && (first.adena() == 650_000L) && (first.item() == 0));
		check("1 to 2 costs 100,000 SP and 2,500,000 adena", (second != null) && (second.sp() == 100_000L) && (second.adena() == 2_500_000L));
		check("a poor clan does not (one adena short), nor a leader short of SP", (ClanRules.levelUpCost(0, 2, 20_000L, 649_999L, none) == null) && (ClanRules.levelUpCost(0, 2, 19_999L, 650_000L, none) == null) && (ClanRules.levelUpCost(1, 2, 100_000L, 2_499_999L, none) == null));
		check("level 2 to 3 needs the Blood Mark held, level 3 the Manifesto, level 4 the Seal", (ClanRules.levelUpCost(2, 5, 350_000L, 0L, none) == null) && (ClanRules.levelUpCost(2, 5, 350_000L, 0L, all).item() == 1419) && (ClanRules.levelUpCost(3, 5, 1_000_000L, 0L, all).item() == 3874) && (ClanRules.levelUpCost(4, 5, 2_500_000L, 0L, all).item() == 3870));
		check("the level stops at the ambition", (ClanRules.levelUpCost(2, 2, 9_999_999L, 99_999_999L, all) == null) && (ClanRules.levelUpCost(5, 5, 9_999_999L, 99_999_999L, all) == null) && (ClanRules.levelUpCost(1, 2, 9_999_999L, 99_999_999L, all) != null));
		check("level 5 and up need reputation (Phase C3): no cost here, whatever the ambition", (ClanRules.levelCost(5) == null) && (ClanRules.levelUpCost(5, 8, 9_999_999L, 99_999_999L, all) == null) && (ClanRules.levelUpCost(7, 8, 9_999_999L, 99_999_999L, all) == null));
		boolean inBand = true;
		final Random dice = new Random(3);
		for (int i = 0; i < 2000; i++)
		{
			final ClanRules.Roll roll = ClanRules.roll(dice, 30, 50, 80);
			final long paid = ClanRules.tithe(100_000L, roll.tithe(), Long.MAX_VALUE);
			final double[] band = ClanRules.TITHE_BANDS[java.util.Arrays.binarySearch(ClanRules.AMBITIONS, roll.ambition())];
			inBand &= (paid >= Math.floor(100_000L * band[0] / 100.0)) && (paid <= Math.ceil(100_000L * band[1] / 100.0));
		}
		check("the tithe follows its band: 1-10 percent of income, by ambition", inBand && (ClanRules.tithe(100_000L, 3.5, Long.MAX_VALUE) == 3_500L) && (ClanRules.tithe(0L, 5.0, 10L) == 0L));
		check("a member never pays more than it holds", ClanRules.tithe(100_000L, 10.0, 400L) == 400L);
		final DropYield.Items clanItems = new DropYield.Items()
		{
			@Override
			public long sellPrice(int itemId)
			{
				return (itemId == 1419) || (itemId == 900) ? 0L : 100L; // Blood Mark has no price, 900 is a quest item
			}

			@Override
			public boolean herb(int itemId)
			{
				return itemId == 8600;
			}

			@Override
			public boolean carried(int itemId)
			{
				return itemId == 1419;
			}
		};
		final List<DropYield.Drop> bloodQueen = List.of(new DropYield.Drop(1419, 100, 40, 1, 1), new DropYield.Drop(900, 100, 100, 1, 1), new DropYield.Drop(8600, 100, 100, 1, 1));
		final Map<Integer, Double> found = DropYield.counts(bloodQueen, List.of(), false, 60, 60, DropYield.Rates.plain(), clanItems);
		check("an unpriced real drop (Blood Mark) lands in the bag, a herb and a quest item still do not", (found.size() == 1) && found.containsKey(1419) && (found.get(1419) > 0.0));
		check("it adds no loot value", near(DropYield.perKill(bloodQueen, List.of(), false, 60, 60, DropYield.Rates.plain(), clanItems).loot(), 0.0));
		check("the clan items are Blood Mark, Manifesto and Seal", java.util.Arrays.equals(ClanRules.CLAN_ITEMS, new int[] {1419, 3874, 3870}));
		final ClanRules.Pending pending = new ClanRules.Pending();
		pending.add(7, 100L);
		pending.add(7, 50L);
		pending.add(8, 5L);
		pending.add(9, 0L);
		check("the adena waiting for a clan can be read without draining it", (pending.waiting(7) == 150L) && (pending.waiting(9) == 0L) && (pending.waiting(42) == 0L));
		final Map<Integer, Long> drained = pending.drain();
		check("tithes wait and drain whole at the snapshot, then nothing is left to lose", drained.equals(Map.of(7, 150L, 8, 5L)) && pending.drain().isEmpty());
		check("a real player's clan gets a tithe in the middle band, 3 to 5 percent (MANUAL)", (ClanRules.PLAYER_CLAN_TITHE >= 3.0) && (ClanRules.PLAYER_CLAN_TITHE <= 5.0) && (ClanRules.tithe(100_000L, ClanRules.PLAYER_CLAN_TITHE, Long.MAX_VALUE) == 4_000L));
		check("a hot leader's cost is judged on its live SP like a cold one's", (ClanRules.levelUpCost(0, 2, 20_000L, 650_000L, item -> false) != null) && (ClanRules.levelUpCost(0, 2, 19_999L, 650_000L, item -> false) == null));
		final int[] cap = {10, 15, 20, 30, 40, 40}; // Clan.getMaxNrOfMembers(0) for levels 0 to 5 (Clan.java:617-654)
		check("the cap grows with the level, and recruiting follows it up to the target", (ClanRules.room(30, cap[0], 10) == 0) && (ClanRules.room(30, cap[1], 10) == 5) && (ClanRules.room(30, cap[3], 10) == 20) && (ClanRules.room(80, cap[4], 10) == 30));
	}

	private static void testClanmateParties()
	{
		final BotParties.Params params = BotParties.Params.defaults();
		check("a clanmate in the zone triples the chance to want a group, at most certain", near(BotParties.groupChance(0.25, true), 0.75) && near(BotParties.groupChance(0.25, false), 0.25) && near(BotParties.groupChance(0.5, true), 1.0) && near(BotParties.groupChance(0.0, true), 0.0));
		final long[] next = { 500L };
		// Two parties with room in the zone: the bot is closer in level to party 300, but its clanmate is in party 400.
		final List<BotParties.Join> joins = BotParties.form(List.of(
			new BotParties.Member(1, 30, "Woods", 300, false, false, true, 0L),
			new BotParties.Member(2, 30, "Woods", 300, false, false, true, 0L),
			new BotParties.Member(3, 34, "Woods", 400, false, false, true, 77L),
			new BotParties.Member(4, 34, "Woods", 400, false, false, true, 0L),
			new BotParties.Member(5, 31, "Woods", 0, false, true, true, 77L)), () -> next[0]++, params);
		check("a bot joins the party with its clanmate before a closer one", (joins.size() == 1) && (joins.get(0).id() == 5L) && (joins.get(0).party() == 400L));
		final List<BotParties.Join> noClan = BotParties.form(List.of(
			new BotParties.Member(1, 30, "Woods", 300, false, false, true, 0L),
			new BotParties.Member(3, 34, "Woods", 400, false, false, true, 0L),
			new BotParties.Member(5, 31, "Woods", 0, false, true, true, 0L)), () -> next[0]++, params);
		check("without a clan it still takes the closest in level", (noClan.size() == 1) && (noClan.get(0).party() == 300L));
		// PartyClanWeight: the clanmate's party counts its gap plus one as clanWeight times smaller, so a much closer party still wins, and 1 is no preference.
		final List<BotParties.Member> farMate = List.of(
			new BotParties.Member(1, 30, "Woods", 300, false, false, true, 0L),
			new BotParties.Member(3, 34, "Woods", 400, false, false, true, 77L),
			new BotParties.Member(5, 30, "Woods", 0, false, true, true, 77L));
		final List<BotParties.Join> far = BotParties.form(farMate, () -> next[0]++, params);
		check("a party much closer in level beats a clanmate's (gap 0 against 4 at weight 3)", (far.size() == 1) && (far.get(0).party() == 300L));
		final List<BotParties.Join> unweighted = BotParties.form(List.of(
			new BotParties.Member(1, 30, "Woods", 300, false, false, true, 0L),
			new BotParties.Member(2, 30, "Woods", 300, false, false, true, 0L),
			new BotParties.Member(3, 34, "Woods", 400, false, false, true, 77L),
			new BotParties.Member(4, 34, "Woods", 400, false, false, true, 0L),
			new BotParties.Member(5, 31, "Woods", 0, false, true, true, 77L)), () -> next[0]++, new BotParties.Params(true, 5, 4, 1L, 2L, 2, 0.75, 1.0));
		check("PartyClanWeight 1 gives a clanmate's party no preference", (unweighted.size() == 1) && (unweighted.get(0).party() == 300L));
		// New parties: four seekers by level 40, 41 (clan 9), 42, 43 (clan 9): the clanmates pair up first.
		final List<BotParties.Join> pairs = BotParties.form(List.of(
			new BotParties.Member(11, 40, "Cave", 0, false, true, true, 0L),
			new BotParties.Member(12, 41, "Cave", 0, false, true, true, 9L),
			new BotParties.Member(13, 42, "Cave", 0, false, true, true, 0L),
			new BotParties.Member(14, 43, "Cave", 0, false, true, true, 9L)), () -> next[0]++, new BotParties.Params(true, 5, 2, 1L, 2L, 2, 0.75));
		final Map<Long, Long> partyOf = new HashMap<>();
		for (BotParties.Join join : pairs)
		{
			partyOf.put(join.id(), join.party());
		}
		check("seekers of one clan form their own party first", (pairs.size() == 4) && partyOf.get(12L).equals(partyOf.get(14L)) && partyOf.get(11L).equals(partyOf.get(13L)) && !partyOf.get(11L).equals(partyOf.get(12L)));
		check("a bot without the clan argument is in no clan", new BotParties.Member(1, 30, "Woods", 0, false, true, true).clan() == 0L);
	}

	private static void testTraitsAndPartners()
	{
		final BotTraits first = BotTraits.roll(4242L);
		check("traits are rolled the same for the same bot id", first.equals(BotTraits.roll(4242L)));
		boolean differ = false;
		boolean inRange = true;
		for (long id = 1; id <= 200; id++)
		{
			final BotTraits t = BotTraits.roll(id);
			differ |= !t.equals(first);
			inRange &= (t.sociability() >= 0) && (t.sociability() <= 100) && (t.ambition() >= 0) && (t.ambition() <= 100) && (t.loyalty() >= 0) && (t.loyalty() <= 100) && (t.aggression() >= 0) && (t.aggression() <= 100);
		}
		check("traits differ between bots and stay within 0 to 100", differ && inRange);
		check("traits are clamped to 0 to 100", new BotTraits(-5, 150, 50, 0).equals(new BotTraits(0, 100, 50, 0)));
		// Greed (zone money): rolled after the four, saved, and a save from before greed keeps its four and gets its id's greed.
		final BotTraits greedy = BotTraits.roll(4242L);
		final Map<String, Object> preGreed = new HashMap<>();
		preGreed.put("sociability", 11);
		preGreed.put("ambition", 22);
		preGreed.put("loyalty", 33);
		preGreed.put("aggression", 44);
		final BotTraits oldLoaded = BotTraits.fromJson(preGreed, 4242L);
		check("a save from before greed keeps its four traits and gets the greed its id rolls", oldLoaded.equals(new BotTraits(11, 22, 33, 44, greedy.greed())));
		preGreed.put("greed", 77);
		check("a saved greed is kept", BotTraits.fromJson(preGreed, 4242L).greed() == 77);
		check("greed is saved with the traits", greedy.toJson().contains("\"greed\":" + greedy.greed()));
		check("four traits alone mean middling greed", new BotTraits(1, 2, 3, 4).greed() == 50);
		// The money blend: each measured against the bot's best, mixed by its money weight.
		check("with no money weight the zone's experience score is unchanged", GoalRoute.blend(1234.0, 5000.0, 99.0, 100.0, 0.0) == 1234.0);
		check("a zone where it loses experience keeps the loss, whatever it pays", GoalRoute.blend(-5.0, 100.0, 100.0, 100.0, 0.9) == -5.0);
		check("a zone it cannot judge stays unjudged", Double.isNaN(GoalRoute.blend(Double.NaN, 100.0, 100.0, 100.0, 0.5)));
		final double weightGreedy = 0.6;
		final double weightLevel = 0.1;
		check("a greedy bot picks the zone that pays over the one that levels", GoalRoute.blend(60.0, 100.0, 100.0, 100.0, weightGreedy) > GoalRoute.blend(100.0, 100.0, 10.0, 100.0, weightGreedy));
		check("a bot that cares little for adena picks the zone that levels", GoalRoute.blend(100.0, 100.0, 10.0, 100.0, weightLevel) > GoalRoute.blend(60.0, 100.0, 100.0, 100.0, weightLevel));
		// A member's seal stones are worth the Ancient Adena they trade for, sold at half its price.
		check("a red seal stone brings a member 55 adena at an Ancient Adena price of 11", SevenSignsRules.stoneSalePrice(SevenSignsRules.STONE_RED, 11L) == 55L);
		check("a blue one 16 (3 Ancient Adena)", SevenSignsRules.stoneSalePrice(SevenSignsRules.STONE_BLUE, 11L) == 16L);
		check("an item that is not a seal stone has no stone price", SevenSignsRules.stoneSalePrice(57, 11L) == -1L);

		final PartyHistory history = new PartyHistory();
		history.record(7L, 100L);
		history.record(7L, 200L);
		history.record(8L, 150L);
		check("runs together are counted per partner", (history.runsWith(7L) == 2) && (history.runsWith(8L) == 1) && (history.runsWith(9L) == 0));
		check("partners come most runs first", history.partners().get(0).botId() == 7L);
		for (long id = 100; id < 100 + PartyHistory.MAX_PARTNERS; id++)
		{
			history.record(id, 300L + id);
		}
		check("the history stays capped and forgets the partner with the fewest runs, oldest first", (history.partners().size() == PartyHistory.MAX_PARTNERS) && (history.runsWith(7L) == 2) && (history.runsWith(8L) == 0));

		// Both survive a save and a reload of the bot row (stats_json), as a restart does.
		final ColdBot bot = new ColdBot();
		bot.setId(4242L);
		bot.getPartners().record(5L, 1000L);
		bot.getPartners().record(5L, 2000L);
		bot.getPartners().record(6L, 1500L);
		final BotTraits rolled = bot.getTraits();
		final String saved = bot.getStatsJson();
		check("the bot row saves its traits and party history", saved.contains("\"traits\":") && saved.contains("\"partners\":"));
		final ColdBot reloaded = new ColdBot();
		reloaded.setId(4242L);
		reloaded.setTraits(new BotTraits(1, 2, 3, 4));
		reloaded.setStatsJson(saved);
		check("traits come back after a restart", reloaded.getTraits().equals(rolled));
		check("party history comes back after a restart", (reloaded.getPartners().runsWith(5L) == 2) && (reloaded.getPartners().runsWith(6L) == 1));
		final ColdBot custom = new ColdBot();
		custom.setId(4242L);
		custom.setTraits(new BotTraits(10, 20, 30, 40));
		final ColdBot customReloaded = new ColdBot();
		customReloaded.setId(4242L);
		customReloaded.setStatsJson(custom.getStatsJson());
		check("saved traits win over the roll", customReloaded.getTraits().equals(new BotTraits(10, 20, 30, 40)));
		final ColdBot old = new ColdBot();
		old.setId(4242L);
		old.setStatsJson("{\"decisions\":[]}");
		check("an older row without traits rolls the same ones again", old.getTraits().equals(rolled) && old.getPartners().isEmpty());
		final ColdBot fresh = new ColdBot();
		check("a bot without a row id saves no traits yet", !fresh.getStatsJson().contains("traits"));
	}

	private static void testClanMembership()
	{
		final ClanRules.Settings set = ClanRules.DEFAULTS;
		check("clan settings default to the agreed values (1 day rejoin wait, 5% a day, level 20, 60% yes, 1 hour retry)", (set.rejoinWaitMs() == 86_400_000L) && near(set.leavePercentPerDay(), 5.0) && (set.playerMinLevel() == 20) && near(set.playerBaseChance(), 60.0) && (set.playerRetryMs() == 3_600_000L) && (set.leavesPerPass() == 10) && near(set.playerClanLeaveFactor(), 0.5) && set.playerClanKeepWhileLeaderOnline());

		check("roles come from the class line", (ClanRules.roleOf(90) == ClanRules.ClanRole.TANK) && (ClanRules.roleOf(97) == ClanRules.ClanRole.HEALER) && (ClanRules.roleOf(116) == ClanRules.ClanRole.BUFFER) && (ClanRules.roleOf(118) == ClanRules.ClanRole.CRAFTER) && (ClanRules.roleOf(117) == ClanRules.ClanRole.SPOILER) && (ClanRules.roleOf(93) == ClanRules.ClanRole.DAMAGE));
		final List<ClanRules.ClanRole> roster = List.of(ClanRules.ClanRole.TANK, ClanRules.ClanRole.TANK, ClanRules.ClanRole.TANK, ClanRules.ClanRole.DAMAGE);
		check("a role nobody plays is needed in full, one under its share half, one well covered not at all", near(ClanRules.roleNeed(ClanRules.ClanRole.HEALER, roster), 1.0) && near(ClanRules.roleNeed(ClanRules.ClanRole.DAMAGE, roster), 0.5) && near(ClanRules.roleNeed(ClanRules.ClanRole.TANK, roster), 0.0));

		final BotTraits leaderLike = new BotTraits(90, 95, 50, 50);
		final BotTraits loner = new BotTraits(5, 10, 50, 50);
		check("the leader score favours ambition, sociability and many partners", ClanRules.leaderScore(leaderLike, 20, set) > 0.9 && ClanRules.leaderScore(loner, 0, set) < 0.1);
		final List<ClanRules.Candidate> lead = List.of(new ClanRules.Candidate(1, 70, 90, "z"), new ClanRules.Candidate(2, 20, 90, "z"));
		final Map<Long, Double> scores = Map.of(1L, 0.1, 2L, 0.9);
		check("a class's leader is the best score, not the highest level", ClanRules.chooseLeaders(lead, Set.of(), 1, c -> scores.get(c.id())).get(0).id() == 2L);
		check("without scores the highest level still leads", ClanRules.chooseLeaders(lead, Set.of(), 1).get(0).id() == 1L);

		check("a loner rarely looks for a clan, a sociable bot always does", near(ClanRules.lookChance(0, set), 0.2) && near(ClanRules.lookChance(100, set), 1.0) && near(ClanRules.lookChance(50, set), 0.6));
		final double good = ClanRules.fit(1.0, 5, true, 0, set);
		final double poor = ClanRules.fit(0.0, 0, false, 25, set);
		check("fit: a needed role, partners, the leader's zone and level make a full fit; none of them make none", near(good, 1.0) && near(poor, 0.0) && (ClanRules.fit(1.0, 0, false, 25, set) > ClanRules.fit(0.0, 0, true, 0, set)));

		final ClanRules.Mood content = ClanRules.mood(0.5, false, 30, 80, 0.0, set);
		check("a member with friends in a growing clan is content", (content.unhappiness() < 0.05) && (content.why() == null));
		final ClanRules.Mood lonely = ClanRules.mood(0.0, false, 1, 80, 0.0, set);
		check("a member with no friends in the clan is unhappy for that", (lonely.unhappiness() > 0.3) && "few friends in the clan".equals(lonely.why()));
		check("a slow clan only counts after the patience days, and by the member's ambition", near(ClanRules.mood(0.5, true, 3, 100, 0.0, set).unhappiness(), 0.0) && (ClanRules.mood(0.5, true, 8, 100, 0.0, set).unhappiness() > ClanRules.mood(0.5, true, 8, 20, 0.0, set).unhappiness()));
		check("a much better clan elsewhere counts from a fit 0.25 better", near(ClanRules.mood(0.5, false, 1, 50, 0.2, set).unhappiness(), 0.0) && "another clan suits it better".equals(ClanRules.mood(0.5, false, 1, 50, 0.5, set).why()));

		final long day = 86_400_000L;
		check("leaving: the daily chance is 5% for a fully unhappy bot with no loyalty", near(ClanRules.leaveChance(1.0, 0, false, day, set), 0.05));
		check("leaving: spread over the passes of a day it adds up to the daily chance", Math.abs((1.0 - Math.pow(1.0 - ClanRules.leaveChance(1.0, 0, false, 300_000L, set), 288)) - 0.05) < 1e-9);
		check("leaving: a loyal or content bot never leaves, in a player's clan at half the chance", near(ClanRules.leaveChance(1.0, 100, false, day, set), 0.0) && near(ClanRules.leaveChance(0.0, 0, false, day, set), 0.0) && near(ClanRules.leaveChance(1.0, 0, true, day, set), 0.025) && near(ClanRules.leaveChance(1.0, 50, false, day, set), 0.025));

		final long now = 1_000_000L;
		check("a player in a clan, with a penalty, too low, or a full clan is turned down by the rules", (ClanRules.playerRefusal(40, 7, 0, 5, 10, 0, now, set) != null) && (ClanRules.playerRefusal(40, 0, now + 1, 5, 10, 0, now, set) != null) && (ClanRules.playerRefusal(19, 0, 0, 5, 10, 0, now, set) != null) && (ClanRules.playerRefusal(40, 0, 0, 10, 10, 0, now, set) != null) && (ClanRules.playerRefusal(40, 0, 0, 5, 10, now + 1, now, set) != null));
		check("a player who meets the rules goes to the roll", ClanRules.playerRefusal(20, 0, now, 5, 10, now, now, set) == null);
		check("the yes chance: 60%, +20% for a missing role, the leader's sociability moves it 20% either way", near(ClanRules.playerJoinChance(false, 50, set), 0.6) && near(ClanRules.playerJoinChance(true, 50, set), 0.8) && near(ClanRules.playerJoinChance(true, 100, set), 1.0) && near(ClanRules.playerJoinChance(false, 0, set), 0.4));

		final ClanRules.Book book = new ClanRules.Book();
		book.put(new ClanRules.Entry(268500001, new ClanRules.Roll(30, 5, 4.0, ClanRules.Stance.PEACEFUL), "clan-0001"));
		final long t = System.currentTimeMillis();
		book.refuse(42, 268500001, t + 3_600_000L);
		book.refuse(43, 268500001, t - 1L);
		final ClanRules.Book reloaded = new ClanRules.Book();
		reloaded.decode(book.encode());
		check("a player's wait to ask again survives a restart, a wait that is over is not kept", (reloaded.refusedUntil(42, 268500001, t) == (t + 3_600_000L)) && (reloaded.refusedUntil(43, 268500001, t - 10L) == 0L) && (reloaded.refusedUntil(42, 268500002, t) == 0L) && (reloaded.entries().size() == 1));

		check("officers: 20% of the members, at least one once there is a member", (ClanRules.officerSlots(0, 20) == 0) && (ClanRules.officerSlots(3, 20) == 1) && (ClanRules.officerSlots(10, 20) == 2) && (ClanRules.officerSlots(40, 20) == 8));
		check("officers: 3 days in the clan, and loyalty 60 for a bot; a player needs only the days", ClanRules.officerReady(3.0, 60, set) && !ClanRules.officerReady(2.9, 90, set) && !ClanRules.officerReady(10.0, 59, set) && ClanRules.officerReady(3.0, -1, set));
		final ClanRules.Book members = new ClanRules.Book();
		final long first = members.memberSince(42, 268500001, 1_000L);
		final long later = members.memberSince(42, 268500001, 9_000L);
		members.memberSince(43, 268500001, 2_000L);
		members.keepMembers(Set.of(ClanRules.Book.memberKey(42, 268500001)));
		final ClanRules.Book membersReloaded = new ClanRules.Book();
		membersReloaded.decode(members.encode());
		check("a player's time in a living clan counts from when the book first saw it, survives a restart, and is forgotten once it left", (first == 1_000L) && (later == 1_000L) && (membersReloaded.memberSince(42, 268500001, 50_000L) == 1_000L) && (membersReloaded.memberSince(43, 268500001, 50_000L) == 50_000L));

		final ClanGoals.Settings goalSet = ClanGoals.DEFAULTS;
		check("clan goals: 1 goal at the lowest ambition, 3 at the top, 2 between", (ClanGoals.goalCount(2, goalSet) == 1) && (ClanGoals.goalCount(5, goalSet) == 2) && (ClanGoals.goalCount(7, goalSet) == 2) && (ClanGoals.goalCount(8, goalSet) == 3));
		final long hallEnd = 10L * 86_400_000L;
		final ClanHalls.Offer hallOffer = new ClanHalls.Offer(22, "Gludio", ClanHalls.needed(20_000_000L, 0L), 500_000L, hallEnd);
		check("clan halls: the Auctioneer's rules (clan level 2, no hall, one auction at a time) and the lowest leading bid", ClanHalls.canBid(2, 0, 0, 22) && ClanHalls.canBid(3, 0, 22, 22) && !ClanHalls.canBid(1, 0, 0, 22) && !ClanHalls.canBid(3, 24, 0, 22) && !ClanHalls.canBid(3, 0, 23, 22) && (hallOffer.needed() == 20_000_000L) && (ClanHalls.needed(20_000_000L, 21_000_000L) == 21_000_000L + 1L));
		check("clan halls: bids only in the last day, within twice the starting bid, and with the bid and 3 weeks of rent spare", ClanHalls.bids(hallOffer, 20_000_000L, 21_500_000L, hallEnd - 86_400_000L) && !ClanHalls.bids(hallOffer, 20_000_000L, 21_500_000L, hallEnd - 86_400_001L) && !ClanHalls.bids(hallOffer, 20_000_000L, 21_499_999L, hallEnd) && !ClanHalls.bids(new ClanHalls.Offer(22, "Gludio", 40_000_001L, 1L, hallEnd), 20_000_000L, 900_000_000L, hallEnd));
		final ClanHalls.Offer giranHall = new ClanHalls.Offer(42, "Giran", 50_000_000L, 1_000_000L, hallEnd);
		final ClanHalls.Offer gludioDear = new ClanHalls.Offer(23, "Gludio", 30_000_000L, 500_000L, hallEnd);
		check("clan halls: prefers the home town's hall even when dearer, else the cheapest, ties to the lowest id", (ClanHalls.pick(List.of(giranHall, gludioDear, hallOffer), "Gludio").hallId() == 22) && (ClanHalls.pick(List.of(giranHall, gludioDear), "Gludio").hallId() == 23) && (ClanHalls.pick(List.of(giranHall, gludioDear), "Dion").hallId() == 23) && (ClanHalls.pick(List.of(), "Dion") == null));
		final Map<Integer, List<ClanHalls.Tier>> hallTiers = Map.of(3, List.of(new ClanHalls.Tier(20, 700L), new ClanHalls.Tier(40, 800L), new ClanHalls.Tier(80, 1_000L)), 4, List.of(new ClanHalls.Tier(5, 2_000L), new ClanHalls.Tier(10, 3_750L)), 6, List.of(new ClanHalls.Tier(1, 2_500L), new ClanHalls.Tier(2, 5_000L)), 1, List.of(new ClanHalls.Tier(1, 7_000L)));
		final Map<Integer, Long> hallDay = Map.of(3, 86_400_000L, 4, 86_400_000L, 6, 86_400_000L, 1, 604_800_000L);
		final List<ClanHalls.Pick> hallRich = ClanHalls.pickFunctions(1_000_000L, hallTiers, hallDay);
		final List<ClanHalls.Pick> hallThin = ClanHalls.pickFunctions(25_000L, hallTiers, hallDay);
		check("clan halls: a rich clan buys HP, MP and support at the top level and no teleport; a thin one a lower HP level and nothing else", (hallRich.size() == 3) && (hallRich.get(0).level() == 80) && (hallRich.get(1).level() == 10) && (hallRich.get(2).level() == 2) && (hallThin.size() == 1) && (hallThin.get(0).type() == 3) && (hallThin.get(0).level() == 40));
		final List<ClanHalls.Pick> hallHeld = List.of(new ClanHalls.Pick(3, 80, 1_000L), new ClanHalls.Pick(6, 2, 5_000L));
		check("clan halls: drops the dearest function a day first until 3 days of fees fit the spare money, keeps all when they fit", ClanHalls.drops(hallHeld, hallDay, 18_000L).isEmpty() && ClanHalls.drops(hallHeld, hallDay, 17_999L).equals(List.of(6)) && ClanHalls.drops(hallHeld, hallDay, 2_999L).equals(List.of(6, 3)));
		check("clan halls: the regeneration shortens a recovery stay by half the stay per function, none without a hall's function", (ClanHalls.recoverMs(600_000L, 0, 0) == 600_000L) && (ClanHalls.recoverMs(600_000L, 100, 100) == 300_000L) && (ClanHalls.recoverMs(600_000L, 100, 0) == 450_000L));
		check("hall sieges: the boss-kill halls (Devastated Castle, Fortress of Resistance, Fortress of the Dead) and the flag wars (Bandit Stronghold, Wild Beast Reserve) are played, and Rainbow Springs is", HallSieges.supported(34) && HallSieges.supported(21) && HallSieges.supported(64) && HallSieges.supported(35) && HallSieges.supported(63) && HallSieges.supported(62) && HallSieges.game(62) && !HallSieges.supported(1) && HallSieges.bossHall(64) && !HallSieges.bossHall(35) && HallSieges.flagWar(63) && !HallSieges.flagWar(34));
		check("hall sieges: each boss hall has its boss, a flag war none", (HallSieges.boss(34) == 35410) && (HallSieges.boss(21) == 35375) && (HallSieges.boss(64) == 35629) && (HallSieges.boss(63) == 0) && (HallSieges.boss(35) == 0));
		check("hall sieges: a flag war has five allies of its own, the first nobody holds is picked, none when all are held", (HallSieges.allies(35).length == 5) && (HallSieges.allies(35)[0] == 35428) && (HallSieges.allies(63)[4] == 35622) && (HallSieges.allies(34).length == 0) && (HallSieges.pickAlly(35, List.of(0, 35428, 35430)) == 35429) && (HallSieges.pickAlly(63, List.of()) == 35618) && (HallSieges.pickAlly(35, List.of(35428, 35429, 35430, 35431, 35432)) == 0));
		check("hall sieges: a flag war takes a fifth clan and not a sixth, and only a leader with the 200000 fee", HallSieges.flagRoom(4, 200_000L) && !HallSieges.flagRoom(5, 1_000_000L) && !HallSieges.flagRoom(0, 199_999L));
		check("hall sieges: a flag-war clan fights its rivals' warriors, not its own, and one with no ally has none to be fought", HallSieges.rivals(List.of(35428, 35429, 35430), 1).equals(Map.of(35428, 1, 35430, 1)) && HallSieges.rivals(List.of(35428, 0, 35430), 0).equals(Map.of(35430, 1)) && HallSieges.rivals(List.of(35428), 0).isEmpty());
		check("hall sieges: bots fill one place less than a flag war or Rainbow Springs has, so a real clan always has one, and any number in the boss halls", (HallSieges.maxBots(35) == 4) && (HallSieges.maxBots(63) == 4) && (HallSieges.maxBots(62) == 3) && (HallSieges.maxBots(34) == Integer.MAX_VALUE));
		check("hall sieges: flag numbering: the owner has the royal flag, challengers the first free red one (35423 for the first, not the royal id plus the list size), a sixth has none", (HallSieges.flagNumber(35422, true, List.of()) == 35422) && (HallSieges.flagNumber(35422, false, List.of()) == 35423) && (HallSieges.flagNumber(35422, false, List.of(35422, 35423, 35425)) == 35424) && (HallSieges.flagNumber(35606, false, List.of(35607, 35608, 35609, 35610, 35611)) == 0));
		check("hall sieges: flag places: round one red flags 0 to 4 and the royal flag 5, never -1; the final the owner 5 and the challenger 6", (HallSieges.flagPlace(35422, 35423, true, false) == 0) && (HallSieges.flagPlace(35422, 35427, true, false) == 4) && (HallSieges.flagPlace(35422, 35422, true, true) == 5) && (HallSieges.flagPlace(35422, 35424, false, false) == 6) && (HallSieges.flagPlace(35422, 35422, false, true) == 5));
		check("hall sieges: a two-clan flag war with an owner is the final at once, and the next fallen warrior ends it with the survivor the winner (the server's end then reopens the registration)", !HallSieges.flagFirstRound(true, 2, true) && HallSieges.flagFirstRound(false, 2, false) && HallSieges.flagFirstRound(true, 3, true) && (HallSieges.flagStep(1, false, false) == HallSieges.FlagStep.WIN) && (HallSieges.flagStep(1, true, true) == HallSieges.FlagStep.WIN));
		check("hall sieges: round one goes on until the owner and one challenger are left, then the final; an owner already out means the last clan wins; an empty list does nothing", (HallSieges.flagStep(4, true, true) == HallSieges.FlagStep.NONE) && (HallSieges.flagStep(2, true, true) == HallSieges.FlagStep.FINAL) && (HallSieges.flagStep(2, true, false) == HallSieges.FlagStep.NONE) && (HallSieges.flagStep(2, false, true) == HallSieges.FlagStep.NONE) && (HallSieges.flagStep(0, true, true) == HallSieges.FlagStep.NONE));
		final long hallBegan = 1_000_000L + (4L * 3_600_000L);
		check("hall sieges: a siege that waited for night has its whole length from when it began, not from its date", (HallSieges.siegeLeft(hallBegan, 3_600_000L, hallBegan + 600_000L) == 3_000_000L) && (HallSieges.siegeLeft(1_000_000L, 3_600_000L, hallBegan) == 1L));
		check("hall sieges: Rainbow Springs gives the arenas to the clans with the most decrees, each clan once, the lower id first on a tie, none to a clan with no decree", HallSieges.topClans(new java.util.LinkedHashMap<>(Map.of(7, 3)), 4).equals(List.of(7)) && HallSieges.topClans(Map.of(7, 3, 5, 3, 9, 10, 2, 1, 4, 2, 6, 0), 4).equals(List.of(9, 5, 7, 4)));
		final long[] hallPurse = { 500L };
		final boolean hallRefused = HallSieges.enroll(change -> hallPurse[0] += change, () -> false, 200L);
		boolean hallThrown = false;
		try
		{
			HallSieges.enroll(change -> hallPurse[0] += change, () ->
			{
				throw new IllegalStateException("registration failed");
			}, 200L);
		}
		catch (IllegalStateException e)
		{
			hallThrown = true;
		}
		final boolean hallPaid = HallSieges.enroll(change -> hallPurse[0] += change, () -> true, 200L);
		check("hall sieges: the fee is given back when the registration is refused or throws, and kept when it goes through", !hallRefused && hallThrown && hallPaid && (hallPurse[0] == 300L));
		check("hall sieges: a withdrawing flag-war clan's leader gets the 200000 fee back whatever the list keeps, a Rainbow Springs leader the decrees it handed in, never a negative sum", (HallSieges.refund(35, 0L) == 200_000L) && (HallSieges.refund(63, 99L) == 200_000L) && (HallSieges.refund(62, 7L) == 7L) && (HallSieges.refund(62, -3L) == 0L));
		final int[] hallAllies = HallSieges.allies(35);
		final Map<Integer, Integer> hallAllyHeld = Map.of(11, 35428, 12, 35430, 13, 0); // 11 and 12 may be real or living: the rule does not tell them apart
		check("hall sieges: an ally goes to one clan only, whoever holds it, real or living; a clan may pick its own again, and an id outside the five is refused", (HallSieges.allyChoice(hallAllies, hallAllyHeld, 13, 35428) == HallSieges.ALLY_TAKEN) && (HallSieges.allyChoice(hallAllies, hallAllyHeld, 14, 35430) == HallSieges.ALLY_TAKEN) && (HallSieges.allyChoice(hallAllies, hallAllyHeld, 11, 35428) == HallSieges.ALLY_OK) && (HallSieges.allyChoice(hallAllies, hallAllyHeld, 13, 35429) == HallSieges.ALLY_OK) && (HallSieges.allyChoice(hallAllies, hallAllyHeld, 13, 35618) == HallSieges.ALLY_UNKNOWN) && (HallSieges.allyChoice(hallAllies, Map.of(), 1, 35432) == HallSieges.ALLY_OK));
		check("hall sieges: a clan registers at the hall's clan level, and never where a real clan is registered or owns the hall", HallSieges.mayRegister(4, 4, false, false) && !HallSieges.mayRegister(3, 4, false, false) && !HallSieges.mayRegister(5, 4, true, false) && !HallSieges.mayRegister(5, 4, false, true));
		final List<int[]> hallRows = List.of(new int[] { 35410, 178298, -17624 }, new int[] { 35408, 178306, -17535 }, new int[] { 35409, 178304, -17712 }, new int[] { 35413, 178222, -14944 }, new int[] { 35413, 178255, -14944 });
		check("hall sieges: the boss's room is the boss, his privates and the guards within 1000 of his spawn, not the guards far off, and just the boss and privates when he is not in the rows", HallSieges.room(hallRows, 35410, Map.of()).equals(Map.of(35410, 1, 35408, 1, 35409, 1)) && HallSieges.room(hallRows, 35375, Map.of(35377, 8)).equals(Map.of(35375, 1, 35377, 8)));
		final List<HallSieges.Entry> hallClans = List.of(new HallSieges.Entry(7, 1.0, 600.0), new HallSieges.Entry(5, 1.0, 400.0), new HallSieges.Entry(9, 0.0, 100.0));
		check("hall sieges: of the clans that kill the boss the fastest takes the hall, a clan with no chance never does, and with none killing it is a draw", (HallSieges.winner(hallClans, new Random(1L)) == 5) && (HallSieges.winner(List.of(new HallSieges.Entry(9, 0.0, 100.0)), new Random(1L)) == 0) && (HallSieges.winner(List.of(), new Random(1L)) == 0) && (HallSieges.winner(List.of(new HallSieges.Entry(8, 1.0, 50.0), new HallSieges.Entry(3, 1.0, 50.0)), new Random(1L)) == 3));
		int hallWins = 0;
		final Random hallDice = new Random(42L);
		for (int i = 0; i < 2000; i++)
		{
			hallWins += (HallSieges.winner(List.of(new HallSieges.Entry(1, 0.25, 100.0)), hallDice) == 1) ? 1 : 0;
		}
		check("hall sieges: a clan with a 25% paper chance takes an uncontested hall about a quarter of the time", (hallWins > 400) && (hallWins < 600));
		final ClanGoals.Goal goal = new ClanGoals.Goal(ClanGoals.Kind.GEAR, 2499, 0, 7L, 1_000L, 0, 1);
		check("clan goals: a goal stalls after 3 days", !ClanGoals.stale(goal, 1_000L + (3L * 86_400_000L), goalSet) && ClanGoals.stale(goal, 1_001L + (3L * 86_400_000L), goalSet));
		check("clan goals: a goal spends at most 30% of the treasury and never the next level-up's adena", (ClanGoals.budget(1_000_000L, 0L, goalSet) == 300_000L) && (ClanGoals.budget(1_000_000L, 800_000L, goalSet) == 200_000L) && (ClanGoals.budget(500_000L, 650_000L, goalSet) == 0L));
		check("clan goals: the fair price at a player's store is 1.2x the trader's, none without a trader price", (ClanGoals.fairCap(1_000L, goalSet) == 1_200L) && (ClanGoals.fairCap(0L, goalSet) == 0L));
		final List<ClanGoals.Seller> sellers = List.of(new ClanGoals.Seller(ClanGoals.Source.PLAYER_STORE, 1_100L, 1L, "cheap player"), new ClanGoals.Seller(ClanGoals.Source.PLAYER_STORE, 900L, 1L, "cheapest player"), new ClanGoals.Seller(ClanGoals.Source.PLAYER_STORE, 5_000L, 5L, "too high"), new ClanGoals.Seller(ClanGoals.Source.SHOP, 2_000L, 9L, "shop"));
		final List<ClanGoals.Seller> two = ClanGoals.cheapest(sellers, 2L, 10_000L, 1_200L);
		check("clan goals: buys from the cheapest sellers first and never above the fair price at a player's store", (two.size() == 2) && (two.get(0).unitPrice() == 900L) && (two.get(1).unitPrice() == 1_100L));
		final List<ClanGoals.Seller> four = ClanGoals.cheapest(sellers, 4L, 10_000L, 1_200L);
		check("clan goals: the shop fills what the players' stores lack, and a budget short of the whole count buys nothing", (four.size() == 3) && (four.get(2).source() == ClanGoals.Source.SHOP) && (four.get(2).count() == 2L) && ClanGoals.cheapest(sellers, 4L, 5_000L, 1_200L).isEmpty());
		check("clan goals: a clan raid takes at most half outsiders and at least one member", ClanGoals.raidMix(3, 3, goalSet) && !ClanGoals.raidMix(2, 3, goalSet) && !ClanGoals.raidMix(0, 2, goalSet) && ClanGoals.raidMix(5, 0, goalSet));
		final ClanRules.Book goalBook = new ClanRules.Book();
		goalBook.ledger().setGoals(268500001, List.of(goal, new ClanGoals.Goal(ClanGoals.Kind.CRAFT, 2500, 0, 9L, 2_000L, 4, 10)));
		for (int i = 0; i < 25; i++)
		{
			goalBook.ledger().log(268500001, i, "line " + i + " | with a bar");
		}
		final ClanRules.Book goalReloaded = new ClanRules.Book();
		goalReloaded.decode(goalBook.encode());
		check("clan goals and the clan log survive a restart; the log keeps the last 20 lines", goalReloaded.ledger().goals(268500001).equals(goalBook.ledger().goals(268500001)) && (goalReloaded.ledger().log(268500001).size() == 20) && goalReloaded.ledger().log(268500001).get(0).text().equals("line 5 / with a bar") && !goalReloaded.dirty());
		check("clan goals: a price too large for a purse buys nothing", ClanGoals.cheapest(List.of(new ClanGoals.Seller(ClanGoals.Source.SHOP, Long.MAX_VALUE / 2L, 5L, null)), 3L, Long.MAX_VALUE, 0L).isEmpty() && (ClanGoals.total(Long.MAX_VALUE, 2L) == -1L) && ClanGoals.cheapest(List.of(new ClanGoals.Seller(ClanGoals.Source.SHOP, 3_000_000_000L, 1L, null)), 1L, Long.MAX_VALUE, 0L).isEmpty());
		final long restUntil = System.currentTimeMillis() + 3_600_000L;
		goalBook.ledger().rest(268500001, goal, restUntil);
		final ClanRules.Book restReloaded = new ClanRules.Book();
		restReloaded.decode(goalBook.encode());
		check("clan goals: a goal dropped unreached rests for its target and member, across a restart", restReloaded.ledger().resting(268500001, ClanGoals.Kind.GEAR, 2499, 7L, restUntil - 1L) && !restReloaded.ledger().resting(268500001, ClanGoals.Kind.GEAR, 2499, 8L, restUntil - 1L) && !restReloaded.ledger().resting(268500001, ClanGoals.Kind.GEAR, 2499, 7L, restUntil) && (restReloaded.entries().size() == 0));
		goalReloaded.remove(268500001);
		check("clan goals: a clan that is gone loses its goals and log", goalReloaded.ledger().goals(268500001).isEmpty() && goalReloaded.ledger().log(268500001).isEmpty() && goalReloaded.dirty());
		// Lifetime budget per goal (user decision, 2026-10-29).
		final ClanGoals.Goal fresh = ClanGoals.assess(goal, 1_000_000L, 0L, goalSet);
		check("clan goals: a new goal's allowance is its share of the treasury then", (goal.allowance() == -1L) && (fresh.allowance() == 300_000L) && (fresh.base() == 1_000_000L) && (fresh.spent() == 0L) && (ClanGoals.spendable(goal, 1_000_000L, 0L, goalSet) == 0L));
		// FPC-439: a goal that bought nothing follows its share of the treasury now (Xanuranor's Mage Staff waited at 221,740 while the
		// treasury had grown to 1,163,850 with 650,000 kept for the level-up).
		final ClanGoals.Goal unspent = ClanGoals.assess(ClanGoals.assess(goal, 871_740L, 650_000L, goalSet), 1_163_850L, 650_000L, goalSet);
		check("clan goals: an unspent goal's allowance follows the treasury, never the level-up money", (ClanGoals.assess(goal, 871_740L, 650_000L, goalSet).allowance() == 221_740L) && (unspent.allowance() == 349_155L) && (unspent.base() == 1_163_850L) && (ClanGoals.spendable(unspent, 1_163_850L, 650_000L, goalSet) == 349_155L) && (ClanGoals.assess(unspent, 700_000L, 650_000L, goalSet).allowance() == 50_000L) && ClanGoals.assess(unspent, 1_163_850L, 650_000L, goalSet).equals(unspent));
		final ClanGoals.Goal spentSome = fresh.spending(250_000L);
		check("clan goals: a goal spends what is left of its allowance, never more than its share of the treasury now", (ClanGoals.spendable(spentSome, 750_000L, 0L, goalSet) == 50_000L) && (ClanGoals.spendable(spentSome, 100_000L, 0L, goalSet) == 30_000L) && (ClanGoals.spendable(spentSome, 750_000L, 740_000L, goalSet) == 10_000L) && (ClanGoals.spendable(spentSome.spending(50_000L), 750_000L, 0L, goalSet) == 0L));
		check("clan goals: the allowance is not set again while the treasury has not doubled", ClanGoals.assess(spentSome, 1_900_000L, 0L, goalSet).equals(spentSome) && !ClanGoals.raiseDue(1_000_000L, 1_999_999L, goalSet) && ClanGoals.raiseDue(1_000_000L, 2_000_000L, goalSet) && !ClanGoals.raiseDue(1_000_000L, 5_000_000L, new ClanGoals.Settings(1, 3, 1L, 30.0, 50.0, 120.0, true, 1L, 5, 1L, 0.0)));
		final ClanGoals.Goal raised = ClanGoals.assess(spentSome, 2_000_000L, 0L, goalSet);
		check("clan goals: after substantial income the allowance is what it spent plus its share now", (raised.allowance() == 850_000L) && (raised.spent() == 250_000L) && (raised.base() == 2_000_000L) && (ClanGoals.spendable(raised, 2_000_000L, 0L, goalSet) == 600_000L));
		final ClanRules.Book budgetBook = new ClanRules.Book();
		budgetBook.ledger().setGoals(268500002, List.of(raised));
		final ClanRules.Book budgetReloaded = new ClanRules.Book();
		budgetReloaded.decode(budgetBook.encode());
		final ClanRules.Book oldBook = new ClanRules.Book();
		oldBook.decode("goal|268500003|LEVEL|2|0|0|5000|0|1\n");
		check("clan goals: the allowance and what a goal spent survive a restart; a goal saved before allowances gets one on its next pass", budgetReloaded.ledger().goals(268500002).equals(List.of(raised)) && (oldBook.ledger().goals(268500003).size() == 1) && (oldBook.ledger().goals(268500003).get(0).allowance() == -1L));
		// Only the clan's own pieces are handed out (user decision, 2026-10-29).
		final ClanRules.Book shareBook = new ClanRules.Book();
		shareBook.ledger().share(268500004, 1001);
		shareBook.ledger().share(268500004, 1002);
		final ClanRules.Book shareReloaded = new ClanRules.Book();
		shareReloaded.decode(shareBook.encode());
		check("clan goals: the clan's marked pieces survive a restart; a piece never marked is not the clan's", shareReloaded.ledger().shared(268500004, 1001) && shareReloaded.ledger().shared(268500004, 1002) && !shareReloaded.ledger().shared(268500004, 1003) && !shareReloaded.ledger().shared(268500005, 1001));
		shareReloaded.ledger().keepShared(268500004, java.util.Set.of(1002, 1003));
		shareReloaded.ledger().unshare(268500004, 1002);
		check("clan goals: a marked piece that left the warehouse loses its mark", !shareReloaded.ledger().shared(268500004, 1001) && !shareReloaded.ledger().shared(268500004, 1002) && !shareReloaded.ledger().shared(268500004, 1003) && shareReloaded.dirty());
		// Weighted goal picks from the leader's traits.
		final List<ClanGoals.Kind> allKinds = List.of(ClanGoals.Kind.values());
		final BotTraits schemer = new BotTraits(0, 100, 0, 0);
		final BotTraits brute = new BotTraits(0, 0, 0, 100);
		check("clan goals: an ambitious leader leans toward a level, an aggressive one toward a raid, and every kind keeps some weight", (ClanGoals.weight(ClanGoals.Kind.LEVEL, schemer) == 3.0) && (ClanGoals.weight(ClanGoals.Kind.RAID, brute) == 3.0) && (ClanGoals.weight(ClanGoals.Kind.RAID, schemer) == 0.5) && (ClanGoals.weight(ClanGoals.Kind.GEAR, null) == 2.0));
		final int[] picks = new int[ClanGoals.Kind.values().length];
		final java.util.Random pickDice = new java.util.Random(7L);
		for (int i = 0; i < 10_000; i++)
		{
			picks[ClanGoals.weightedPick(allKinds, schemer, pickDice.nextDouble())]++;
		}
		check("clan goals: picks follow the weights (ambition 100: level about half the time)", (picks[0] > 4_500) && (picks[0] < 5_500) && (picks[3] > 600) && (picks[3] < 1_100) && (ClanGoals.weightedPick(List.of(), schemer, 0.5) == -1) && (ClanGoals.weightedPick(List.of(ClanGoals.Kind.CRAFT), brute, 0.999) == 0));

		final ClanLife life = new ClanLife();
		life.joined(5_000L);
		life.left(268500001, 10_000L);
		check("a bot stays away from the clan it left for the wait, not from others", life.staysAway(268500001, 10_000L + day - 1, day) && !life.staysAway(268500001, 10_000L + day, day) && !life.staysAway(268500002, 10_001L, day));
		final ColdBot bot = new ColdBot();
		bot.setId(77L);
		bot.getClanLife().left(268500001, 10_000L);
		bot.getClanLife().joined(20_000L);
		bot.getClanLife().mood(0.42, "few friends in the clan");
		final ColdBot again = new ColdBot();
		again.setId(77L);
		again.setStatsJson(bot.getStatsJson());
		check("its clan life (joined, last left, mood) survives a restart", (again.getClanLife().joinedAt() == 20_000L) && (again.getClanLife().leftClan() == 268500001) && (again.getClanLife().leftAt() == 10_000L) && (again.getClanLife().mood() == 42) && "few friends in the clan".equals(again.getClanLife().why()));
		final ColdBot old = new ColdBot();
		old.setId(78L);
		old.setStatsJson("{\"decisions\":[]}");
		check("an older row has an empty clan life and saves none", old.getClanLife().isEmpty() && !old.getStatsJson().contains("\"clan\""));

		check("a whisper asking to join the clan is recognised, party talk is not", LivingChat.asksToJoinClan("hey can I join your clan?") && LivingChat.asksToJoinClan("invite me to the guild pls") && !LivingChat.asksToJoinClan("can I join your party?") && !LivingChat.asksToJoinClan("invite me") && !LivingChat.asksToJoinClan("nice clan crest"));
		check("after a recruiting shout a plain join answers it, party talk does not", LivingChat.asksToJoin("hey can I join") && LivingChat.asksToJoin("then invite me") && LivingChat.asksToJoin("can i join ur clan") && !LivingChat.asksToJoin("can I join your party?") && !LivingChat.asksToJoin("invite me to pt") && !LivingChat.asksToJoin("lfp, inv?") && !LivingChat.asksToJoin("hi there") && !LivingChat.asksToJoin(null));
	}

	// Plain has no Newbie Guide; Guide has one. Both are free to hop between at the levels of the Newbie Helper.
	private static final String GUIDE_XML = "<zones>" //
		+ "<town name=\"Plain\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/><route town=\"Guide\" fee=\"5000\"/></town>" //
		+ "<town name=\"Guide\" x=\"100000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"3\" x=\"100100\" y=\"0\" z=\"0\"/><grocer npcId=\"4\" x=\"100000\" y=\"100\" z=\"0\"/><newbieGuide npcId=\"5\" x=\"100000\" y=\"300\" z=\"0\"/><route town=\"Plain\" fee=\"5000\"/></town>" //
		+ "<zone name=\"Plain Field\" minLevel=\"1\" maxLevel=\"40\"><spot x=\"3000\" y=\"0\" z=\"0\"/></zone>" //
		+ "</zones>";

	private static ColdLife.Context guideContext(int freeLevel) throws Exception
	{
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0, ColdLife.Params.DEFAULT_SPIRITSHOTS_PER_KILL, freeLevel);
		return new ColdLife.Context(ZoneCatalog.parse(GUIDE_XML), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7));
	}

	/** The Newbie Helper: the set by level and class, the trip to a guide town at no fee, and the hour. */
	private static void testNewbieHelper() throws Exception
	{
		// The sets (SupportMagic.java): fighter 4322/4323/4324 at 12, mage 4322/4323/4328; nothing at 7, 25, 26 or after the 3rd class.
		check("a level 12 fighter gets the fighter set", java.util.Arrays.equals(ColdLife.newbieBuffs(18, 12), new int[] {4322, 4323, 4324}));
		check("a level 12 mage gets the mage set", java.util.Arrays.equals(ColdLife.newbieBuffs(25, 12), new int[] {4322, 4323, 4328}));
		check("level 16 adds Haste-line buffs and the Life Cubic", java.util.Arrays.equals(ColdLife.newbieBuffs(18, 16), new int[] {4322, 4323, 4324, 4325, 4326, 4327, 4338}));
		check("none below 8, at 25 or above, or after the 3rd class", (ColdLife.newbieBuffs(18, 7).length == 0) && (ColdLife.newbieBuffs(18, 25).length == 0) && (ColdLife.newbieBuffs(18, 26).length == 0) && (ColdLife.newbieBuffs(88, 12).length == 0));

		// The planner candidate: above hunting, below the trainer.
		final GoalPlanner.View wants = new GoalPlanner.View(12, 100_000L, 10L, 5000L, 2L, 1, true, "Near Woods", 10, 20, null, null, null, null, null, null, null, null, 0, null, null, null, null, null, null, false, null, "get the Newbie Helper's buffs at level 12");
		check("a hunter due the buffs goes to town for them", "newbie".equals(GoalPlanner.plan(wants, prices(), supply()).chosen().key()));
		final GoalPlanner.View both = new GoalPlanner.View(12, 100_000L, 10L, 5000L, 2L, 1, true, "Near Woods", 10, 20, null, null, null, "3 new skills at the trainer", null, null, null, null, 0, null, null, null, null, null, null, false, null, "get the Newbie Helper's buffs at level 12");
		check("but its trainer comes first", "skills".equals(GoalPlanner.plan(both, prices(), supply()).chosen().key()));

		// In a guide town: walks to the guide and gets the set; the hour counts from then.
		final ColdLife.Context context = guideContext(40);
		final ColdBot inGuide = bot(12, "Plain Field", 100_000L, 10L, 2L, 100_000);
		inGuide.setClassId(18);
		inGuide.setTown("Guide");
		inGuide.setActivity(ColdLife.IN_TOWN);
		inGuide.setLeg(TravelLeg.stay(new Point(100_000, 0, 0), 0L, 1000L));
		final List<DecisionLog.Event> log = new ArrayList<>();
		final long visit = runUntil(inGuide, 0L, context, log, b -> b.getNewbieBuffUntil() > 0L);
		final long until = inGuide.getNewbieBuffUntil();
		check("it gets the Newbie Helper's buffs in the guide town", log.stream().anyMatch(e -> e.text().equals("Got the Newbie Helper's buffs in Guide")) && (inGuide.getNewbieBuffLevel() == 12));
		check("the fighter set counts for the next 60 minutes only", java.util.Arrays.equals(ColdLife.activeNewbieBuffs(inGuide, until - 1L), new int[] {4322, 4323, 4324}) && (ColdLife.activeNewbieBuffs(inGuide, until).length == 0) && (ColdLife.activeNewbieBuffs(inGuide, until + 1L).length == 0));
		check("the hour is 3600 s from the visit", until == (visit + 3_600_000L));
		check("it is not due again until they end", !ColdLife.newbieDue(inGuide, until - 60_000L) && ColdLife.newbieDue(inGuide, until - 10_000L));
		final ColdBot copy = new ColdBot();
		copy.setStatsJson(inGuide.getStatsJson());
		check("the buffs survive a restart in the existing counters", (copy.getNewbieBuffUntil() == until) && (copy.getNewbieBuffLevel() == 12));

		// In a town without a guide: it hops to the nearest guide town, at no fee at these levels, and gets them there.
		final ColdBot far = bot(12, "Plain Field", 100_000L, 10L, 2L, 3000);
		far.setClassId(18);
		far.setTown("Plain");
		far.setActivity(ColdLife.IN_TOWN);
		far.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 1000L));
		final List<DecisionLog.Event> hopLog = new ArrayList<>();
		runUntil(far, 0L, context, hopLog, b -> b.getNewbieBuffUntil() > 0L);
		check("with no guide in town it takes the gatekeeper to the guide town for free", hopLog.stream().anyMatch(e -> e.text().equals("Took the Plain gatekeeper (free) to go to the Newbie Guide in Guide")) && hopLog.stream().noneMatch(e -> e.text().startsWith("Paid the")) && (far.getNewbieBuffUntil() > 0L));
		final ColdBot payer = bot(12, "Plain Field", 100_000L, 10L, 2L, 3000);
		payer.setClassId(18);
		payer.setTown("Plain");
		payer.setActivity(ColdLife.IN_TOWN);
		payer.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 1000L));
		final List<DecisionLog.Event> payLog = new ArrayList<>();
		runUntil(payer, 0L, guideContext(0), payLog, b -> b.getNewbieBuffUntil() > 0L);
		check("past the free level the same trip pays the listed fee", payLog.stream().anyMatch(e -> e.text().startsWith("Paid the Plain gatekeeper 5,000 adena")));

		// A hunter due the buffs sets off for town on its own, and one that is not due keeps hunting.
		final ColdBot hunter = bot(12, "Plain Field", 100_000L, 10L, 2L, 3000);
		hunter.setClassId(18);
		final List<DecisionLog.Event> huntLog = new ArrayList<>();
		ColdLife.advance(hunter, 0L, 60_000L, context, huntLog);
		check("a hunter without the buffs goes to town for them", huntLog.stream().anyMatch(e -> e.text().startsWith("Decided to go to town: get the Newbie Helper's buffs")));
		final ColdBot buffed = bot(12, "Plain Field", 100_000L, 10L, 2L, 3000);
		buffed.setClassId(18);
		buffed.setNewbieBuff(3_600_000L, 12);
		final List<DecisionLog.Event> buffedLog = new ArrayList<>();
		ColdLife.advance(buffed, 0L, 60_000L, context, buffedLog);
		check("one that has them keeps hunting", ColdLife.HUNTING.equals(buffed.getActivity()));

		// Too high a level: no trip. A death ends the buffs.
		final ColdBot high = bot(26, "Plain Field", 100_000L, 10L, 2L, 3000);
		high.setClassId(18);
		check("level 26 is never due", !ColdLife.newbieDue(high, 0L));
		inGuide.setNewbieBuff(until, 12);
		check("buffs are on before a death", ColdLife.activeNewbieBuffs(inGuide, until - 1L).length == 3);
		inGuide.setNewbieBuff(0L, 0);
		check("and gone after one", ColdLife.activeNewbieBuffs(inGuide, until - 1L).length == 0);
	}

	/** A clan hall paper siege under way is saved with the castle sieges and read back after a restart (HallSieges.encodeRuns / decodeRuns). */
	private static void testHallSiegeSave()
	{
		final Map<Long, long[]> exp = new java.util.LinkedHashMap<>();
		exp.put(501L, new long[]
		{
			10L,
			2L,
			0L,
			0L
		});
		final HallSieges.SavedRun run = new HallSieges.SavedRun(35, "Bandit\tStronghold", 123456L, 268, "Oren", List.of(new HallSieges.SavedHeld(268, List.of(501L, 502L), exp, 30.0, 120.5, 0.0, 0.25, 1, 501L), new HallSieges.SavedHeld(270, List.of(503L), new HashMap<>(), 1.0, 2.0, 3.0, 0.5, 0, 0L)));
		final HallSieges.SavedRun draw = new HallSieges.SavedRun(21, "Fortress of Resistance", 99L, 0, "Dion", List.of());
		final String text = "strength\t5\t0.5\n" + HallSieges.encodeRuns(List.of(run, draw)) + "hallheld\t35\tbroken\nhall\tx\n";
		final List<HallSieges.SavedRun> back = HallSieges.decodeRuns(text);
		check("hall siege save: both sieges read back, damaged lines skipped", back.size() == 2);
		final HallSieges.SavedRun r = back.get(0);
		check("hall siege save: the siege's head", (r.hallId() == 35) && r.hallName().equals("Bandit Stronghold") && (r.endAt() == 123456L) && (r.winnerId() == 268) && r.town().equals("Oren"));
		check("hall siege save: its two clans", (r.held().size() == 2) && r.held().get(0).members().equals(List.of(501L, 502L)) && r.held().get(1).members().equals(List.of(503L)));
		final HallSieges.SavedHeld h = r.held().get(0);
		check("hall siege save: the fight numbers", (h.clanId() == 268) && (h.buffSeconds() == 30.0) && (h.killSeconds() == 120.5) && (h.lostSeconds() == 0.0) && (h.deathChance() == 0.25) && (h.wipes() == 1) && (h.tankId() == 501L));
		check("hall siege save: the experience shares", java.util.Arrays.equals(h.exp().get(501L), new long[] { 10L, 2L, 0L, 0L }) && r.held().get(1).exp().isEmpty());
		check("hall siege save: a draw with no clan line has none", (back.get(1).winnerId() == 0) && back.get(1).held().isEmpty());
		check("hall siege save: the castle sieges do not read the hall lines", ClanRules.decodeSieges(text).assaults().isEmpty() && (ClanRules.decodeSieges(text).strength().size() == 1));
		check("hall siege save: written again the same", HallSieges.encodeRuns(back).equals(HallSieges.encodeRuns(List.of(new HallSieges.SavedRun(35, "Bandit Stronghold", 123456L, 268, "Oren", run.held()), draw))));
	}

	private static final int[] BASE = {40, 40, 40, 40, 40, 40}; // a class's base stats, far from the floor

	private static BotHennas.Dye dye(int id, long cost, int... stats)
	{
		return new BotHennas.Dye(id, 4000 + id, stats, 10, cost - 100L, 10L, 50L);
	}

	/** Slots by class level, the dye a role picks, the +5 cap, and the Symbol Maker errand with a class change. */
	private static void testBotHennas() throws Exception
	{
		check("a base class holds no symbol, the first class two, later classes three", (BotHennas.slots(0) == 0) && (BotHennas.slots(1) == 2) && (BotHennas.slots(2) == 3) && (BotHennas.slots(3) == 3));
		// STR, CON, DEX, INT, MEN, WIT
		final BotHennas.Dye strCon = dye(1, 1000L, 1, -1, 0, 0, 0, 0);
		final BotHennas.Dye strDex = dye(2, 1000L, 1, 0, -3, 0, 0, 0);
		final BotHennas.Dye intMen = dye(3, 1000L, 0, 0, 0, 1, -1, 0);
		final BotHennas.Dye conStr = dye(4, 1000L, -3, 2, 0, 0, 0, 0);
		final BotHennas.Dye intBig = dye(5, 5000L, 0, 0, 0, 3, -1, 0);
		final List<BotHennas.Dye> all = List.of(strCon, strDex, intMen, conStr, intBig);
		check("a fighter takes the dye that adds the most power", BotHennas.pick(GearRules.Role.HEAVY, List.of(), all, 2, 10_000L, BASE).get(0).id() == 1);
		check("a mage takes the INT dye, the dearer one that adds more when it can pay", (BotHennas.pick(GearRules.Role.MAGE, List.of(), all, 2, 10_000L, BASE).get(0).id() == 5) && (BotHennas.pick(GearRules.Role.MAGE, List.of(), all, 2, 2000L, BASE).get(0).id() == 3));
		check("no dye that adds less than the minimum is drawn", BotHennas.pick(GearRules.Role.HEAVY, List.of(), List.of(strDex, conStr), 2, 10_000L, BASE).isEmpty());
		check("it fills only the free slots and never past its budget", (BotHennas.pick(GearRules.Role.HEAVY, List.of(strCon), List.of(strCon), 2, 10_000L, BASE).size() == 1) && BotHennas.pick(GearRules.Role.HEAVY, List.of(), all, 2, 999L, BASE).isEmpty());
		check("a stat's gain stops at +5", BotHennas.total(List.of(intBig, intBig), BASE)[3] == 5);
		check("the +5 cap is on the sum, whatever the slot order", (BotHennas.total(List.of(dye(6, 1L, 0, 0, 0, 4, 0, 0), dye(7, 1L, 0, 0, 0, 4, 0, 0), dye(8, 1L, 0, 0, 0, -3, 0, 0)), BASE)[3] == 5) && (BotHennas.total(List.of(dye(8, 1L, 0, 0, 0, -3, 0, 0), dye(6, 1L, 0, 0, 0, 4, 0, 0), dye(7, 1L, 0, 0, 0, 4, 0, 0)), BASE)[3] == 5));
		// Owner decision R11: no stat is reduced to 0 (base + dyes >= 1): the total is floored and a dye that would do it is not drawn.
		final int[] low = {40, 40, 40, 40, 5, 40};
		final BotHennas.Dye menBig = dye(9, 1000L, 0, 0, 0, 3, -5, 0);
		check("a dye may not reduce a stat to zero, a bot does not draw it and the total is floored at base 1", !BotHennas.fits(List.of(), menBig, low) && BotHennas.fits(List.of(), dye(10, 1000L, 0, 0, 0, 3, -3, 0), low) && !BotHennas.fits(List.of(dye(10, 1000L, 0, 0, 0, 3, -3, 0)), dye(11, 1000L, 0, 0, 0, 0, -2, 0), low) && (BotHennas.total(List.of(menBig), low)[4] == -4) && (BotHennas.total(List.of(menBig, menBig), low)[4] == -4) && BotHennas.pick(GearRules.Role.MAGE, List.of(), List.of(menBig), 2, 10_000L, low).isEmpty());
		check("a dye is described by its stats", "STR+1 CON-1".equals(BotHennas.describe(strCon)) && "1,3".equals(BotHennas.encode(List.of(strCon, intMen))));

		// The errand: a knight (class 19, first class) in a Symbol Maker town draws one dye; its second class cannot keep it.
		final Map<Integer, BotHennas.Dye> byId = new HashMap<>();
		all.forEach(d -> byId.put(d.id(), d));
		final BotHennas.Book book = new BotHennas.Book()
		{
			@Override
			public List<BotHennas.Dye> allowed(int classId)
			{
				return (classId == 19) ? List.of(strCon) : List.of(conStr);
			}

			@Override
			public int tier(int classId)
			{
				return (classId == 19) ? 1 : 2;
			}

			@Override
			public BotHennas.Dye dye(int dyeId)
			{
				return byId.get(dyeId);
			}

			@Override
			public boolean symbolMaker(String town)
			{
				return "Alpha".equals(town);
			}

			@Override
			public int[] base(int classId)
			{
				return BASE;
			}
		};
		final ColdLife.Context base = context(0);
		final ColdLife.Context life = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), base.gear(), base.combat(), null, null, null, Integer.MAX_VALUE, null, book);
		final ColdBot knight = bot(25, "Near Woods", 500_000L, 0L, 2L, 5000);
		knight.setClassId(19);
		final List<DecisionLog.Event> events = new ArrayList<>();
		runUntil(knight, 0L, life, events, b -> ColdLife.TO_ZONE.equals(b.getActivity()) || ColdLife.HUNTING.equals(b.getActivity()) && !events.isEmpty() && "Alpha".equals(b.getTown()));
		check("a knight in town fills both slots and the log says where and for how much", "1,1".equals(knight.getHennas()) && (events.stream().filter(e -> e.text().equals("Got the dye STR+1 CON-1 at Alpha's symbol maker for 1,000 adena")).count() == 2));
		// A second class that cannot keep the dye takes it off and pays the cancel fee (50 each), then finds nothing worth drawing.
		knight.setClassId(20);
		knight.setPotions(0L);
		knight.setActivity(ColdLife.HUNTING);
		knight.setZone("Near Woods");
		knight.setLeg(null);
		final long purse = knight.getAdena();
		final List<DecisionLog.Event> again = new ArrayList<>();
		runUntil(knight, 10_000_000L, life, again, b -> again.stream().anyMatch(e -> e.text().startsWith("Moving on")) || again.stream().anyMatch(e -> e.text().startsWith("Heading back")));
		check("a new class takes off the dye it can not keep", knight.getHennas().isEmpty() && again.stream().anyMatch(e -> e.text().equals("Its new class can not keep the dye STR+1 CON-1: the symbol came off")) && (knight.getAdena() < purse));
		check("a bot without hennas in the context draws nothing", base.hennas() == null);
	}

	private static void testFishRewards() throws Exception
	{
		// The data as the files have it: a green fish opens into 6 oil (27.6) or a gem (16.56); oil exchanges 1 to 1; Expand Inventory 1 costs 4000 proofs at level 10.
		final String skills = "<list><skill id=\"2190\" levels=\"2\"><table name=\"#itemConsumeId\">6411 6412</table><effects><effect name=\"RestorationRandom\"><items>"
			+ "<value level=\"1\"><item chance=\"27.6\"><item id=\"6908\" count=\"6\"/></item><item chance=\"16.56\"><item id=\"6913\" count=\"1\"/></item></value>"
			+ "<value level=\"2\"><item chance=\"30\"><item id=\"6908\" count=\"6\"/></item></value></items></effect></effects></skill></list>";
		final String sell = "<list><item><ingredient count=\"1\" id=\"6908\"/><production count=\"1\" id=\"7609\"/></item><item><ingredient count=\"1\" id=\"6913\"/><production count=\"10\" id=\"7609\"/></item>"
			+ "<item><ingredient count=\"150\" id=\"8356\"/><ingredient count=\"15000\" id=\"57\"/><production count=\"1\" id=\"6924\"/></item></list>";
		final Map<Integer, List<FishRewards.Group>> opens = FishRewards.parseOpens(new java.io.ByteArrayInputStream(skills.getBytes()));
		final Map<Integer, Long> proofs = FishRewards.parseExchange(new java.io.ByteArrayInputStream(sell.getBytes()));
		check("the fish openings and the guild's one for one exchanges are read (a recipe that costs adena is not an exchange)", (opens.get(6411).size() == 2) && (opens.get(6412).get(0).chance() == 30.0) && (proofs.size() == 2) && (proofs.get(6913) == 10L));
		final Map<Integer, List<FishRewards.Step>> steps = Map.of(FishRewards.INVENTORY_SKILL, List.of(new FishRewards.Step(1372, 1, 10, 4000L), new FishRewards.Step(1372, 2, 20, 8000L)));
		final FishRewards.Data data = new FishRewards.Data(opens, proofs, steps);
		final Map<Integer, Integer> known = new java.util.TreeMap<>();
		final FishRewards.Step first = FishRewards.target(data, known, 12);
		check("a proof is worth the slots of the expansion it saves for (6 slots at 100000 over 4000 proofs: 150 adena)", (first.level() == 1) && (FishRewards.proofValue(first) == 150L) && (FishRewards.target(data, known, 9) == null));
		check("the exchange rule: oil (1 proof, sells for 25) goes to the guild at 150 a proof, and is sold when the proof is worth 20", FishRewards.exchanges(1, 25, 150) && !FishRewards.exchanges(1, 25, 20) && !FishRewards.exchanges(0, 0, 150));
		final java.util.function.IntToLongFunction price = id -> (id == 6411) ? 69L : (id == 6908) ? 25L : (id == 6913) ? 120L : 0L;
		check("a fish is opened when its oil and gems are worth more, as proofs, than the fish sold (not at a proof worth 2)", FishRewards.opens(data, 6411, price, 150L) && !FishRewards.opens(data, 6411, price, 2L));
		final FishRewards.Data chest = new FishRewards.Data(Map.of(6492, List.of(new FishRewards.Group(50.0, Map.of(7609, 8L)))), Map.of(), Map.of());
		check("a treasure chest that gives proofs is opened when the proofs are worth more than the chest sold", FishRewards.opens(chest, 6492, id -> 153L, 150L) && !FishRewards.opens(chest, 6492, id -> 153L, 0L));
		final Map<Integer, Long> held = new java.util.TreeMap<>(Map.of(6411, 4000L, 6908, 10L));
		final FishRewards.Bag bag = new FishRewards.Bag()
		{
			@Override
			public long held(int id)
			{
				return held.getOrDefault(id, 0L);
			}
			
			@Override
			public void take(int id, long n)
			{
				held.merge(id, -n, Long::sum);
			}
			
			@Override
			public void give(int id, long n)
			{
				held.merge(id, n, Long::sum);
			}
		};
		final FishRewards.Result done = FishRewards.visit(data, bag, price, known, 12, true, List.of(6411, 6908), new Random(3));
		check("a visit opens the fish, exchanges what they gave and learns Expand Inventory 1 when the proofs reach 4000 (" + done + ")", (done.opened().get(6411) == 4000L) && (done.proofs() > 4000L) && (known.get(1372) == 1) && (done.learned().size() == 1) && (held.get(7609) >= 0L) && (FishRewards.slots(known, 1372) == 6));
		final Map<Integer, Integer> none = new java.util.TreeMap<>();
		final Map<Integer, Long> small = new java.util.TreeMap<>(Map.of(6908, 10L));
		final FishRewards.Result sold = FishRewards.visit(data, new FishRewards.Bag()
		{
			@Override
			public long held(int id)
			{
				return small.getOrDefault(id, 0L);
			}
			
			@Override
			public void take(int id, long n)
			{
				small.merge(id, -n, Long::sum);
			}
			
			@Override
			public void give(int id, long n)
			{
				small.merge(id, n, Long::sum);
			}
		}, price, none, 12, false, List.of(6908), new Random(3));
		check("a bot whose bag is not crowded and holds no proofs only sells its oil", !sold.any() && (small.get(6908) == 10L) && none.isEmpty());
	}

	/** Bots augment their weapon: the decision rule, the stones kept, the fee bought from stock, the saved augmentation. */
	private static void testBotAugmentation() throws Exception
	{
		// The server's rules as a stand-in: ids 100 (C) and 101 (S) can be augmented, 102 is a shadow weapon; Life Stones 8723 to 8762 need 46 to 76.
		final int[] needs = {46, 49, 52, 55, 58, 61, 64, 67, 70, 76};
		final Augments.Rules rules = new Augments.Rules()
		{
			@Override
			public boolean augmentable(int weaponId)
			{
				return (weaponId == 100) || (weaponId == 101);
			}

			@Override
			public int stoneLevel(int itemId)
			{
				return ((itemId >= 8723) && (itemId <= 8762)) ? needs[(itemId - 8723) % 10] : 0;
			}

			@Override
			public int minStoneLevel(int weaponId)
			{
				return (weaponId == 101) ? 76 : 0; // the S weapon takes the level 76 stone only
			}

			@Override
			public int gemstoneId(int weaponId)
			{
				return (weaponId == 101) ? 2131 : 2130;
			}

			@Override
			public int gemstones(int weaponId)
			{
				return (weaponId == 101) ? 25 : 20;
			}

			@Override
			public int roll(int stoneId, int weaponId)
			{
				return (stoneId * 7) + weaponId;
			}

			@Override
			public double[] bonus(int augmentId)
			{
				return new double[]
				{
					10.0,
					0.0,
					2.0,
					0.0
				};
			}

			@Override
			public String effect(int augmentId)
			{
				return "pAtk +10.0";
			}
		};
		check("the best usable Life Stone is the highest id its level can use", Augments.usableStone(Map.of(8723, 1L, 8733, 1L, 8762, 1L), 60, 100, rules) == 8733);
		check("no stone it can use gives none", (Augments.usableStone(Map.of(8762, 1L), 60, 100, rules) == 0) && (Augments.usableStone(Map.of(8733, 0L), 60, 100, rules) == 0));
		// Owner decision R12: the stone must fit the weapon's grade.
		check("life stone level by weapon grade: C and below any, B 52, A 61, S 76", (Augments.minStonePlayerLevel("NONE") == 0) && (Augments.minStonePlayerLevel("D") == 0) && (Augments.minStonePlayerLevel("C") == 0) && (Augments.minStonePlayerLevel("B") == 52) && (Augments.minStonePlayerLevel("A") == 61) && (Augments.minStonePlayerLevel("S") == 76));
		check("an S weapon takes only the level 76 stone, never a lower one", (Augments.usableStone(Map.of(8723, 1L, 8733, 1L), 80, 101, rules) == 0) && (Augments.usableStone(Map.of(8723, 1L, 8762, 1L), 80, 101, rules) == 8762) && (Augments.plan(101, false, Map.of(8723, 1L), 80, rules) == null));
		check("a weapon of its grade with a far grade is kept, one a grade behind or about to be replaced is not", Augments.keeps(2, 2, 46, 52, 5, false) && !Augments.keeps(1, 2, 46, 52, 5, false) && !Augments.keeps(2, 2, 50, 52, 5, false) && !Augments.keeps(2, 2, 46, 52, 5, true) && Augments.keeps(5, 5, 80, 0, 5, false));
		check("it plans the stone and the fee, none for a weapon that cannot be augmented or already is", (Augments.plan(100, false, Map.of(8723, 1L), 46, rules).equals(new Augments.Plan(8723, 2130, 20))) && (Augments.plan(102, false, Map.of(8723, 1L), 46, rules) == null) && (Augments.plan(100, true, Map.of(8723, 1L), 46, rules) == null) && (Augments.plan(100, false, Map.of(), 46, rules) == null));
		check("it keeps one stone and the fee's gemstones (no more), nothing for a weapon that cannot take them or has one", Augments.keep(100, false, Map.of(8723, 3L, 8762, 1L, 2130, 27L), 46, rules, 50L, 0L).equals(Map.of(8723, 1L, 2130, 20L)) && Augments.keep(102, false, Map.of(8723, 1L), 46, rules, 50L, 9999L).isEmpty() && Augments.keep(100, true, Map.of(8723, 1L), 46, rules, 50L, 9999L).isEmpty());
		check("a plan it cannot pay the fee for keeps nothing", Augments.keep(100, false, Map.of(8723, 1L, 2130, 5L), 46, rules, 50L, 700L).isEmpty() && Augments.keep(100, false, Map.of(8723, 1L), 46, rules, 0L, 9999L).isEmpty() && Augments.keep(100, false, Map.of(2130, 20L), 46, rules, 50L, 9999L).isEmpty());
		check("the augmentation counts for the weapon it was made on only", (Augments.bonus(100, 100, 5, rules)[0] == 10.0) && (Augments.bonus(101, 100, 5, rules)[0] == 0.0) && (Augments.bonus(100, 100, 0, rules)[0] == 0.0));

		// The errand, with the town trader's gemstones in stock.
		final ColdLife.Context base = storageContext(10, null);
		final ColdLife.Storage plain = base.storage();
		final Map<Integer, Long> stock = new HashMap<>();
		final LivingGear.Items items = id -> (id == 100) ? new LivingGear.Piece(100, "C Sword", LivingGear.Kind.WEAPON, 2, "SWORD", false, false, false, 100, 50, 0, 0, 5000L) : (id == 101) ? new LivingGear.Piece(101, "S Sword", LivingGear.Kind.WEAPON, 5, "SWORD", false, false, false, 300, 90, 0, 0, 50_000L) : (id == 102) ? new LivingGear.Piece(102, "Shadow Item: C Sword", LivingGear.Kind.WEAPON, 2, "SWORD", false, false, false, 100, 50, 0, 0, 0L) : PIECES.get(id);
		final ColdLife.GearShop shop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return items;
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

			@Override
			public Augments.Rules augments()
			{
				return rules;
			}
		};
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
				return 50;
			}

			@Override
			public int warehouseLimit(ColdBot bot)
			{
				return 50;
			}

			@Override
			public String name(int itemId)
			{
				return (itemId == 8723) ? "Life Stone: level 46" : (itemId == 8762) ? "Top-Grade Life Stone: level 76" : plain.name(itemId);
			}

			@Override
			public int futureGearLevels()
			{
				return 5;
			}

			@Override
			public long stocked(String town, int itemId)
			{
				return stock.getOrDefault(itemId, 0L);
			}

			@Override
			public long usedPrice(int itemId)
			{
				return 50L;
			}

			@Override
			public boolean buyUsed(ColdBot bot, String town, int itemId, long price)
			{
				if (stock.getOrDefault(itemId, 0L) <= 0L)
				{
					return false;
				}
				stock.merge(itemId, -1L, Long::sum);
				return true;
			}
		};
		final ColdLife.Context context = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), shop, base.combat(), null, storage);
		final ZoneCatalog.Point spot = new ZoneCatalog.Point(0, 0, 0);
		final ZoneCatalog.Town smithy = new ZoneCatalog.Town("Alpha", spot, spot, spot, Map.of(), Map.of(), Map.of(), List.of(), null, null, null, spot);
		final ZoneCatalog.Town noSmith = new ZoneCatalog.Town("Alpha", spot, spot, spot, Map.of(), Map.of());

		// It holds the stone and the whole fee: augmented at once, and both are used up.
		final ColdBot rich = bot(46, "Near Woods", 100_000L, 10L, 2L, 5000);
		rich.setGear("weapon:100,chest:20");
		rich.getItems().takeIn(8723, 1L);
		rich.getItems().takeIn(2130, 20L);
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.augmentWeapon(rich, noSmith, context, log);
		check("a town without a Blacksmith augments nothing", (rich.getAugId() == 0) && log.isEmpty());
		ColdLife.augmentWeapon(rich, smithy, context, log);
		check("a bot with the stone and the fee augments its weapon", (rich.getAugWeapon() == 100) && (rich.getAugId() == (8723 * 7) + 100) && rich.getItems().held().isEmpty());
		check("and says so with the stone and the effect", log.stream().anyMatch(e -> e.text().equals("Augmented C Sword with a Life Stone of level 46: pAtk +10.0")));
		ColdLife.augmentWeapon(rich, smithy, context, log);
		check("one augment, no re-roll", rich.getAugId() == (8723 * 7) + 100);

		// The augmentation is saved with the bot, and goes with the weapon.
		final ColdBot reloaded = bot(46, "Near Woods", 0L, 10L, 2L, 5000);
		reloaded.setStatsJson(rich.getStatsJson());
		check("the augmentation survives a save and load (and so a hand-off)", (reloaded.getAugWeapon() == 100) && (reloaded.getAugId() == rich.getAugId()));
		reloaded.setGear("weapon:100,chest:22");
		check("the same weapon keeps it", reloaded.getAugId() != 0);
		reloaded.setGear("weapon:101,chest:22");
		check("another weapon leaves it behind", (reloaded.getAugWeapon() == 0) && (reloaded.getAugId() == 0));

		// Missing gemstones come from the trader's stock and are paid for; with none in stock it waits.
		final ColdBot buyer = bot(46, "Near Woods", 100_000L, 10L, 2L, 5000);
		buyer.setGear("weapon:100,chest:20");
		buyer.getItems().takeIn(8723, 1L);
		buyer.getItems().takeIn(2130, 5L);
		final List<DecisionLog.Event> buyLog = new ArrayList<>();
		ColdLife.augmentWeapon(buyer, smithy, context, buyLog);
		check("no gemstones in stock: it waits and keeps its stone", (buyer.getAugId() == 0) && (buyer.getItems().held().getOrDefault(8723, 0L) == 1L) && (buyer.getAdena() == 100_000L));
		check("what it holds is kept, not sold", ColdLife.keep(buyer, context).equals(Map.of(8723, 1L, 2130, 5L)));
		// One planned augment keeps exactly that many stones and gems; the rest is sold. No plan keeps none.
		final ColdBot planned = bot(46, "Near Woods", 100_000L, 10L, 2L, 5000);
		planned.setGear("weapon:100,chest:20");
		planned.getItems().takeIn(8723, 4L);
		planned.getItems().takeIn(8733, 2L);
		planned.getItems().takeIn(2130, 27L);
		check("one planned augment keeps one stone and the fee's 20 gemstones, the rest is sold", ColdLife.keep(planned, context).equals(Map.of(8733, 1L, 2130, 20L)));
		final ColdBot unplanned = bot(46, "Near Woods", 100_000L, 10L, 2L, 5000);
		unplanned.setGear("weapon:100,chest:20");
		unplanned.getItems().takeIn(2130, 27L);
		unplanned.getItems().takeIn(8762, 3L);
		check("no usable stone, no plan: it keeps none of the gemstones or stones", ColdLife.keep(unplanned, context).isEmpty());
		stock.put(2130, 30L);
		ColdLife.augmentWeapon(buyer, smithy, context, buyLog);
		check("it buys the 15 gemstones it lacks (50 each) and augments", (buyer.getAugWeapon() == 100) && (buyer.getAdena() == (100_000L - 750L)) && (stock.get(2130) == 15L) && buyer.getItems().held().isEmpty());

		// A bot that cannot pay for the missing gemstones does not buy them.
		final ColdBot poor = bot(46, "Near Woods", 400L, 10L, 2L, 5000);
		poor.setGear("weapon:100,chest:20");
		poor.getItems().takeIn(8723, 1L);
		ColdLife.augmentWeapon(poor, smithy, context, new ArrayList<>());
		check("without the adena for the fee it buys nothing", (poor.getAugId() == 0) && (poor.getAdena() == 400L) && (stock.get(2130) == 15L));

		// A weapon about to be replaced (the next grade opens in 2 levels) is not augmented; a shadow weapon never is.
		final ColdBot soon = bot(50, "Near Woods", 100_000L, 10L, 2L, 5000);
		soon.setGear("weapon:100,chest:20");
		soon.getItems().takeIn(8723, 1L);
		soon.getItems().takeIn(2130, 20L);
		ColdLife.augmentWeapon(soon, smithy, context, new ArrayList<>());
		check("a weapon it is about to outgrow is left alone", soon.getAugId() == 0);
		final ColdBot shadow = bot(46, "Near Woods", 100_000L, 10L, 2L, 5000);
		shadow.setGear("weapon:102,chest:20");
		shadow.getItems().takeIn(8723, 1L);
		shadow.getItems().takeIn(2130, 20L);
		ColdLife.augmentWeapon(shadow, smithy, context, new ArrayList<>());
		check("a shadow weapon is never augmented, and its stone is not kept", (shadow.getAugId() == 0) && !ColdLife.keep(shadow, context).containsKey(8723));

		// A stone above its level goes to the trader like other loot; a top weapon at the top grade is kept for good.
		final ColdBot low = bot(46, "Near Woods", 100_000L, 10L, 2L, 5000);
		low.setGear("weapon:100,chest:20");
		low.getItems().takeIn(8762, 1L);
		check("a stone its level cannot use is not kept", !ColdLife.keep(low, context).containsKey(8762));
		final ColdBot top = bot(80, "Near Woods", 100_000L, 10L, 2L, 5000);
		top.setGear("weapon:101,chest:20");
		top.getItems().takeIn(8762, 1L);
		top.getItems().takeIn(2131, 25L);
		ColdLife.augmentWeapon(top, smithy, context, new ArrayList<>());
		check("an S weapon takes the S fee in C gemstones", (top.getAugWeapon() == 101) && top.getItems().held().isEmpty());
	}

	private static void check(String label, boolean condition)
	{
		_checks++;
		if (!condition)
		{
			_failures++;
			System.out.println("  FAIL: " + label);
		}
	}

	private static SevenSignsRules.State signs(int period, int winner, int avarice, int gnosis)
	{
		return new SevenSignsRules.State(period, 3, winner, avarice, gnosis, false, false, true);
	}

	private static ColdLife.Context signsContext() throws Exception
	{
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0);
		return new ColdLife.Context(ZoneCatalog.parse(SIGNS_XML), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7));
	}

	/** A bot of the first class change standing in Alpha, rested and stocked, ready to pick a zone. */
	private static ColdBot signsBot(long id, int level)
	{
		final ColdBot bot = bot(level, "Near Woods", 100_000L, 100L, 2L, 0);
		bot.setId(id);
		bot.setClassId(1);
		bot.setActivity(ColdLife.IN_TOWN);
		bot.setTown("Alpha");
		return bot;
	}

	/** Runs a bot that is out of potions through its town visit until it hunts again (it joins the Seven Signs when it leaves town). */
	private static void throughTown(ColdBot bot, ColdLife.Context context, List<DecisionLog.Event> events)
	{
		final boolean[] visited = new boolean[1];
		runUntil(bot, 0L, context, events, b ->
		{
			visited[0] |= ColdLife.IN_TOWN.equals(b.getActivity());
			return visited[0] && ColdLife.HUNTING.equals(b.getActivity());
		});
	}

	/** The Seven Signs rules as the server reads them (SignsPriest, DungeonGatekeeper, SevenSigns), a bot's Dusk registration, and the zone choice and trip that follow. */
	private static void testSevenSigns() throws Exception
	{
		final SevenSignsRules.State competition = signs(SevenSignsRules.PERIOD_COMPETITION, 0, 0, 0);
		check("joining Dusk: a member of the first class change in the competition period", SevenSignsRules.mayJoinDusk(competition, 1, false, false));
		check("not with a base class (SignsPriest case 4)", !SevenSignsRules.mayJoinDusk(competition, 0, false, false));
		check("not before or after the competition", !SevenSignsRules.mayJoinDusk(signs(SevenSignsRules.PERIOD_COMP_RECRUITING, 0, 0, 0), 1, false, false) && !SevenSignsRules.mayJoinDusk(signs(SevenSignsRules.PERIOD_COMP_RESULTS, 0, 0, 0), 1, false, false) && !SevenSignsRules.mayJoinDusk(signs(SevenSignsRules.PERIOD_SEAL_VALIDATION, 0, 0, 0), 1, false, false));
		check("not twice", !SevenSignsRules.mayJoinDusk(competition, 1, true, false));
		check("a clan with a castle may not (AltCastleForDusk) unless the setting is off", !SevenSignsRules.mayJoinDusk(competition, 1, false, true) && SevenSignsRules.mayJoinDusk(new SevenSignsRules.State(1, 3, 0, 0, 0, false, false, false), 1, false, true));
		// Living bots' sides (user decisions): a castle in the clan or its alliance means Dawn, else Dusk; the stock join and fee rules hold.
		check("a castle in its clan or its alliance takes Dawn, none Dusk", (SevenSignsRules.sideFor(SevenSignsRules.CLAN_CASTLE) == SevenSignsRules.CABAL_DAWN) && (SevenSignsRules.sideFor(SevenSignsRules.ALLY_CASTLE) == SevenSignsRules.CABAL_DAWN) && (SevenSignsRules.sideFor(SevenSignsRules.NO_CASTLE) == SevenSignsRules.CABAL_DUSK));
		check("Dawn takes a first class change and a castle clan; Dusk refuses its own clan's castle (SignsPriest case 4)", SevenSignsRules.mayJoin(competition, SevenSignsRules.CABAL_DAWN, 1, false, true) && !SevenSignsRules.mayJoin(competition, SevenSignsRules.CABAL_DUSK, 1, false, true) && !SevenSignsRules.mayJoin(competition, SevenSignsRules.CABAL_DAWN, 0, false, false));
		check("the Dawn fee: from the second class change, unless its own clan holds a castle (50,000 by default)", (SevenSignsRules.dawnFee(competition, 2, false) == 50000L) && (SevenSignsRules.dawnFee(competition, 1, false) == 0L) && (SevenSignsRules.dawnFee(competition, 2, true) == 0L));

		final int dusk = SevenSignsRules.CABAL_DUSK;
		final int dawn = SevenSignsRules.CABAL_DAWN;
		final String cata = SevenSignsRules.CATACOMB;
		final String necro = SevenSignsRules.NECROPOLIS;
		check("before the validation a member may enter both, a stranger neither", SevenSignsRules.mayBeIn(competition, cata, dusk) && SevenSignsRules.mayBeIn(competition, necro, dusk) && !SevenSignsRules.mayBeIn(competition, cata, 0) && SevenSignsRules.mayBeIn(signs(0, 0, 0, 0), necro, dusk));
		check("an ordinary zone is always open", SevenSignsRules.mayBeIn(competition, null, 0));
		check("the results period keeps only the winning side", SevenSignsRules.mayBeIn(signs(2, dusk, 0, 0), cata, dusk) && !SevenSignsRules.mayBeIn(signs(2, dawn, 0, 0), cata, dusk));
		check("validation: the winner enters the dungeon of a seal it owns (Gnosis for a Catacomb, Avarice for a Necropolis), not the other", SevenSignsRules.mayBeIn(signs(3, dusk, dawn, dusk), cata, dusk) && !SevenSignsRules.mayBeIn(signs(3, dusk, dawn, dusk), necro, dusk) && SevenSignsRules.mayBeIn(signs(3, dusk, dusk, dawn), necro, dusk) && !SevenSignsRules.mayBeIn(signs(3, dusk, dusk, dawn), cata, dusk));
		check("validation: the losing side is shut out", !SevenSignsRules.mayBeIn(signs(3, dawn, dawn, dawn), cata, dusk));
		check("a tie lets any member in, as the gatekeeper does (DungeonGatekeeper.java:80), a stranger still not", SevenSignsRules.mayBeIn(signs(3, 0, 0, 0), cata, dusk) && SevenSignsRules.mayBeIn(signs(3, 0, 0, 0), necro, dawn) && SevenSignsRules.mayBeIn(signs(2, 0, 0, 0), cata, dusk) && !SevenSignsRules.mayBeIn(signs(3, 0, 0, 0), cata, 0));
		check("the open-dungeon settings let everyone in", SevenSignsRules.mayBeIn(new SevenSignsRules.State(3, 3, dawn, dawn, dawn, true, true, true), cata, 0));

		// Registration: a bot of the first class change joins Dusk with one of the three seals when it reaches town while the server takes members, and only then.
		final java.util.concurrent.atomic.AtomicReference<SevenSignsRules.State> now = new java.util.concurrent.atomic.AtomicReference<>(competition);
		ColdLife.setSevenSigns(now::get);
		check("the first class change tier is 1 in the class table", ClassPath.tier(1) == 1);
		final ColdLife.Context context = signsContext();
		final java.util.Set<Integer> chosen = new java.util.HashSet<>();
		for (int i = 0; i < 60; i++)
		{
			final ColdBot joiner = signsBot(100 + i, 20);
			joiner.setActivity(ColdLife.HUNTING);
			joiner.setPotions(0L);
			final List<DecisionLog.Event> events = new ArrayList<>();
			throughTown(joiner, context, events);
			chosen.add(joiner.getSignsSeal());
			if (i == 0)
			{
				check("it joins at the priestess with a seal and the cycle it joined in, and says so", (joiner.getSignsSeal() >= 1) && (joiner.getSignsSeal() <= 3) && (joiner.getSignsCycle() == 3) && ColdLife.isMember(joiner, now.get()) && events.stream().anyMatch(e -> e.text().startsWith("Joined the Revolutionaries of Dusk")));
				final ColdBot loaded = new ColdBot();
				loaded.setStatsJson(joiner.getStatsJson());
				check("the registration is kept with the counters (no schema change) and survives a reload", (loaded.getSignsSeal() == joiner.getSignsSeal()) && (loaded.getSignsCycle() == 3));
			}
		}
		check("every bot votes the Seal of Strife, the one seal the sides contest (" + chosen + ")", chosen.equals(java.util.Set.of(SevenSignsRules.SEAL_STRIFE)));
		final ColdBot base = signsBot(200, 20);
		base.setClassId(0);
		base.setActivity(ColdLife.HUNTING);
		base.setPotions(0L);
		throughTown(base, context, new ArrayList<>());
		check("a base class bot does not join", base.getSignsSeal() == 0);
		now.set(signs(SevenSignsRules.PERIOD_SEAL_VALIDATION, dusk, dusk, dusk));
		final ColdBot late = signsBot(201, 20);
		late.setActivity(ColdLife.HUNTING);
		late.setPotions(0L);
		throughTown(late, context, new ArrayList<>());
		check("nor when the server takes no members", late.getSignsSeal() == 0);
		now.set(competition);

		// A new cycle forgets the members, as the server does.
		final ColdBot old = signsBot(202, 20);
		old.setSigns(2, 2);
		check("a registration of an earlier cycle is no registration", !ColdLife.isMember(old, now.get()));

		// Zone choice: a dungeon is picked only when the bot may be in it now.
		final ZoneCatalog catalog = ZoneCatalog.parse(SIGNS_XML);
		final ZoneCatalog.Town alpha = catalog.town("Alpha");
		final ColdBot member = signsBot(203, 20);
		member.setSigns(1, 3);
		final java.util.function.ToDoubleFunction<ZoneCatalog.Zone> crypts = zone -> zone.isSevenSigns() ? 100.0 : 10.0;
		int inCompetition = 0;
		for (int i = 0; i < 30; i++)
		{
			final ZoneChooser.Choice pick = ZoneChooser.choose(new ZoneChooser.Situation(20, "Elf", null, alpha, 100_000L, null, 0, null, false, true, null, crypts, z -> ColdLife.mayEnter(member, z)), catalog, new Random(i));
			inCompetition += ((pick != null) && pick.zone().isSevenSigns()) ? 1 : 0;
		}
		check("a member picks a dungeon that pays most in the competition period (" + inCompetition + " of 30)", inCompetition > 0);
		for (SevenSignsRules.State shut : new SevenSignsRules.State[] { signs(3, dawn, dawn, dawn), signs(2, dawn, 0, 0) })
		{
			now.set(shut);
			int picked = 0;
			for (int i = 0; i < 30; i++)
			{
				final ZoneChooser.Choice pick = ZoneChooser.choose(new ZoneChooser.Situation(20, "Elf", null, alpha, 100_000L, null, 0, null, false, true, null, crypts, z -> ColdLife.mayEnter(member, z)), catalog, new Random(i));
				picked += ((pick != null) && pick.zone().isSevenSigns()) ? 1 : 0;
			}
			check("and none once the period shuts its side out (period " + shut.period() + ", winner " + shut.winner() + ")", picked == 0);
		}
		now.set(competition);
		final ColdBot stranger = signsBot(204, 20);
		int strangerPicks = 0;
		for (int i = 0; i < 30; i++)
		{
			final ZoneChooser.Choice pick = ZoneChooser.choose(new ZoneChooser.Situation(20, "Elf", null, alpha, 100_000L, null, 0, null, false, true, null, crypts, z -> ColdLife.mayEnter(stranger, z)), catalog, new Random(i));
			strangerPicks += ((pick != null) && pick.zone().isSevenSigns()) ? 1 : 0;
		}
		check("a bot that is no member never picks one", strangerPicks == 0);

		// The route: not on foot (a dungeon lies under the surface), through the priestess list's gatekeeper hop, and the fee is paid.
		final ZoneChooser.Choice route = ZoneChooser.route(catalog.zone("Dark Crypt"), alpha, catalog, 99);
		check("the way in is the entrance hop with its fee (" + ((route == null) ? "none" : route.fee()) + ")", (route != null) && (route.way() == ZoneChooser.Way.GATEKEEPER) && (route.fee() == 700L) && route.arrival().equals(new Point(50000, 0, -5000)));
		check("a dungeon is its own land: nobody walks to it or off it", !catalog.sameLand(catalog.zone("Dark Crypt").center(), alpha.arrival()) && catalog.sameLand(catalog.zone("Near Woods").center(), alpha.arrival()));
		final ColdBot trip = signsBot(205, 25);
		trip.setSigns(3, 3);
		trip.setZone("Near Woods");
		final long purse = trip.getAdena();
		final List<DecisionLog.Event> events = new ArrayList<>();
		runUntil(trip, 0L, context, events, b -> ColdLife.HUNTING.equals(b.getActivity()) && !"Near Woods".equals(b.getZone()));
		check("a member that has outgrown the woods travels to a dungeon and pays the entrance fee (" + trip.getZone() + ", " + (purse - trip.getAdena()) + " adena)", trip.getZone().equals("Dark Crypt") || trip.getZone().equals("Old Tomb"));
		check("the fee left its purse", (purse - trip.getAdena()) >= (trip.getZone().equals("Dark Crypt") ? 700L : 900L));

		// A period change that shuts its side out: the server teleports it to town, so it leaves.
		now.set(signs(SevenSignsRules.PERIOD_SEAL_VALIDATION, dawn, dawn, dawn));
		final List<DecisionLog.Event> thrown = new ArrayList<>();
		final String where = trip.getZone();
		ColdLife.advance(trip, 3_600_000L, 60_000L, context, thrown);
		check("the bot in " + where + " is thrown out when the period shuts its side out, and says so", ColdLife.IN_TOWN.equals(trip.getActivity()) && thrown.stream().anyMatch(e -> e.text().startsWith("The Seven Signs shut its side out of " + where)));
		// A member's seal stones are never sold (the priestess takes them); Ancient Adena is priced (AncientAdenaPrice) and sells like loot.
		final ColdLife.Context stored = storageContext(100, null);
		now.set(signs(SevenSignsRules.PERIOD_COMPETITION, SevenSignsRules.CABAL_NULL, 0, 0));
		final ColdBot holder = signsBot(300, 20);
		holder.setSigns(SevenSignsRules.SEAL_GNOSIS, 3);
		holder.getItems().takeIn(SevenSignsRules.STONE_RED, 7L);
		holder.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 50L);
		final Map<Integer, Long> kept = ColdLife.keep(holder, stored);
		check("a member keeps its seal stones from the vendor but sells its Ancient Adena", (kept.getOrDefault(SevenSignsRules.STONE_RED, 0L) == 7L) && (kept.getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L));
		// From A grade a member saves its Ancient Adena for Mammon's unsealing; a crafter does not save for A/S duals (never quotable).
		final ColdBot saver = signsBot(301, 65);
		saver.setSigns(SevenSignsRules.SEAL_GNOSIS, 3);
		saver.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 40L);
		check("a member at A grade sells its Ancient Adena while no Blacksmith of Mammon is open to it", ColdLife.keep(saver, stored).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
		final ColdBot smith = signsBot(302, 65);
		smith.setClassId(57);
		smith.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 40L);
		check("a crafter that is no member sells it (it does not save for Mammon's dual swords)", ColdLife.keep(smith, stored).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
		ColdLife.setSevenSigns(null);
	}

	// Deep Crypt: the Dungeon Gatekeeper stands {gate} east of Alpha; Beta (40000 east) is the nearer town when he is far east; the priestess in Alpha hops to 500 short of him.
	private static String entranceXml(int gateX)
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

	private static ColdLife.Context entranceContext(int gateX) throws Exception
	{
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 4.0, 8, 300_000L, 2500.0);
		return new ColdLife.Context(ZoneCatalog.parse(entranceXml(gateX)), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7));
	}

	/** A member that has outgrown the woods, leaving town: the activities it passes through and the end state. */
	private static List<String> toDungeon(ColdBot bot, ColdLife.Context context, List<DecisionLog.Event> events)
	{
		final List<String> seen = new ArrayList<>();
		runUntil(bot, 0L, context, events, b ->
		{
			if (!seen.contains(b.getActivity()))
			{
				seen.add(b.getActivity());
			}
			return ColdLife.HUNTING.equals(b.getActivity()) && !"Near Woods".equals(b.getZone());
		});
		return seen;
	}

	/** Entering a Catacomb: on foot to the real Dungeon Gatekeeper, the priestess' hop only with the Ancient Adena and when it is quicker. */
	private static void testSevenSignsEntrance() throws Exception
	{
		final java.util.concurrent.atomic.AtomicReference<SevenSignsRules.State> now = new java.util.concurrent.atomic.AtomicReference<>(signs(SevenSignsRules.PERIOD_COMPETITION, 0, 0, 0));
		ColdLife.setSevenSigns(now::get);
		final ColdLife.Context context = entranceContext(42000);
		final ZoneCatalog catalog = context.catalog();
		final ZoneChooser.Choice way = ZoneChooser.route(catalog.zone("Deep Crypt"), catalog.town("Alpha"), catalog, false);
		check("the way in is the gatekeepers to the town nearest the Dungeon Gatekeeper (Beta, 500), then on foot", (way != null) && (way.way() == ZoneChooser.Way.ENTRANCE) && "Beta".equals(way.viaTown()) && (way.fee() == 500L));

		final ColdBot walker = signsBot(300, 25);
		walker.setSigns(3, 3);
		walker.setZone("Near Woods");
		final long purse = walker.getAdena();
		final List<DecisionLog.Event> events = new ArrayList<>();
		final List<String> seen = toDungeon(walker, context, events);
		check("a member walks to the Dungeon Gatekeeper first (" + seen + ") and pays only the gatekeepers (" + (purse - walker.getAdena()) + ")", seen.contains(ColdLife.TO_ENTRANCE) && "Deep Crypt".equals(walker.getZone()) && ((purse - walker.getAdena()) >= 500L) && (walker.getItems().carried().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L));
		check("it comes out inside the dungeon", events.stream().anyMatch(e -> e.text().startsWith("The Dungeon Gatekeeper let it into Deep Crypt")) && (walker.getZ() <= -4500));

		final ColdBot rich = signsBot(301, 25);
		rich.setSigns(3, 3);
		rich.setZone("Near Woods");
		rich.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 1000L);
		final long richPurse = rich.getAdena();
		final List<DecisionLog.Event> richEvents = new ArrayList<>();
		toDungeon(rich, context, richEvents);
		check("with the Ancient Adena it takes the priestess' hop, quicker than the walk from Beta, and pays no gatekeeper", richEvents.stream().anyMatch(e -> e.text().contains("hunting-grounds hop in Alpha for 1,000 Ancient Adena")) && (rich.getItems().carried().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L) && (rich.getAdena() >= (richPurse - 1000L)));

		final ColdBot poor = signsBot(302, 25);
		poor.setSigns(3, 3);
		poor.setZone("Near Woods");
		poor.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 999L);
		final List<DecisionLog.Event> poorEvents = new ArrayList<>();
		toDungeon(poor, context, poorEvents);
		check("one Ancient Adena short it walks the gatekeeper's way", poorEvents.stream().noneMatch(e -> e.text().contains("hunting-grounds hop")) && (poor.getItems().carried().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 999L));

		final ColdLife.Context near = entranceContext(300); // the gatekeeper is by Alpha: the walk beats the hop's landing
		final ColdBot close = signsBot(303, 25);
		close.setSigns(3, 3);
		close.setZone("Near Woods");
		close.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 5000L);
		final List<DecisionLog.Event> closeEvents = new ArrayList<>();
		toDungeon(close, near, closeEvents);
		check("when the walk is quicker than the hop the Ancient Adena stays in the bag", closeEvents.stream().noneMatch(e -> e.text().contains("hunting-grounds hop")) && (close.getItems().carried().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 5000L) && "Deep Crypt".equals(close.getZone()));

		final ColdBot turned = signsBot(304, 25);
		turned.setSigns(3, 3);
		turned.setZone("Near Woods");
		final List<DecisionLog.Event> turnedEvents = new ArrayList<>();
		runUntil(turned, 0L, context, turnedEvents, b ->
		{
			if (ColdLife.TO_ENTRANCE.equals(b.getActivity()))
			{
				now.set(signs(SevenSignsRules.PERIOD_SEAL_VALIDATION, SevenSignsRules.CABAL_DAWN, SevenSignsRules.CABAL_DAWN, SevenSignsRules.CABAL_DAWN)); // the period turns while it walks
			}
			return ColdLife.IN_TOWN.equals(b.getActivity()) && turnedEvents.stream().anyMatch(e -> e.text().contains("turned it away"));
		});
		check("a period that shuts its side out while it walks: the gatekeeper turns it away and it goes back to town", turnedEvents.stream().anyMatch(e -> e.text().contains("Dungeon Gatekeeper turned it away")));
		ColdLife.setSevenSigns(null);
	}

	/** The Dusk priestess takes seal stones as the server does: score and Ancient Adena owed in the competition, collected and exchanged in the validation. */
	private static void testSealStones() throws Exception
	{
		check("a stone is worth 3, 5 and 10 (SevenSigns.java:110-112)", SevenSignsRules.stoneValue(1, 1, 1) == 18);
		check("a huge stack of red stones is worth its full value, never a negative wrap", SevenSignsRules.stoneValue(0, 0, 214_748_365L) == 2_147_483_650L);
		check("with no schedule a festival cycle starts only when the day timer leaves room for it", !FestivalRules.cycleFits(false, 60_000L, 2_160_000L) && FestivalRules.cycleFits(false, Long.MAX_VALUE, 2_160_000L));
		check("the cap takes red first, then green, then blue, only what fits (SignsPriest.java:513)", java.util.Arrays.equals(SevenSignsRules.contribute(0, 40, 10, 4, 2), new long[] { 0, 4, 2 }) && java.util.Arrays.equals(SevenSignsRules.contribute(0, 1_000_000, 10, 4, 2), new long[] { 10, 4, 2 }) && java.util.Arrays.equals(SevenSignsRules.contribute(40, 40, 10, 4, 2), new long[3]));
		final java.util.concurrent.atomic.AtomicReference<SevenSignsRules.State> now = new java.util.concurrent.atomic.AtomicReference<>(signs(SevenSignsRules.PERIOD_COMPETITION, 0, 0, 0));
		ColdLife.setSevenSigns(now::get);
		final List<String> desk = new ArrayList<>();
		ColdLife.setSignsDesk(new ColdLife.SignsDesk()
		{
			@Override
			public void contributed(ColdBot bot, long blue, long green, long red)
			{
				desk.add("give " + blue + "," + green + "," + red);
			}

			@Override
			public void claimed(ColdBot bot)
			{
				desk.add("claim");
			}
		});
		final ColdLife.Context context = entranceContext(42000);
		final ColdBot giver = signsBot(310, 25);
		giver.setLeg(new TravelLeg(new Point(0, 0, 0), new Point(0, 0, 0), 0L, 0L));
		giver.setSigns(3, 3);
		giver.getItems().takeIn(SevenSignsRules.STONE_BLUE, 10L);
		giver.getItems().takeIn(SevenSignsRules.STONE_GREEN, 4L);
		giver.getItems().takeIn(SevenSignsRules.STONE_RED, 2L);
		final List<DecisionLog.Event> events = new ArrayList<>();
		throughTown(giver, context, events);
		check("a member with stones hands them to the Dusk priestess in the competition: score and Ancient Adena owed 70, the server told (" + desk + ")", (giver.getSignsScore() == 70) && (giver.getSignsOwed() == 70L) && desk.equals(List.of("give 10,4,2")) && (giver.getItems().carried().getOrDefault(SevenSignsRules.STONE_RED, 0L) == 0L) && (giver.getItems().carried().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L));
		check("it walked to her (an errand) and says so", events.stream().anyMatch(e -> e.text().startsWith("Handed the Dusk priestess 16 seal stones")));
		check("the account is kept with the row", giver.getStatsJson().contains("\"signsScore\":70") && giver.getStatsJson().contains("\"signsOwed\":70"));

		now.set(new SevenSignsRules.State(SevenSignsRules.PERIOD_COMPETITION, 3, 0, 0, 0, false, false, true, 40));
		final ColdBot capped = signsBot(311, 25);
		capped.setLeg(new TravelLeg(new Point(0, 0, 0), new Point(0, 0, 0), 0L, 0L));
		capped.setSigns(3, 3);
		capped.getItems().takeIn(SevenSignsRules.STONE_BLUE, 10L);
		capped.getItems().takeIn(SevenSignsRules.STONE_RED, 2L);
		throughTown(capped, context, new ArrayList<>());
		check("under a cap of 40 the red go first (20) and only 6 of the 10 blue fit (18): score 38, 4 stay in the bag", (capped.getSignsScore() == 38) && (capped.getItems().carried().getOrDefault(SevenSignsRules.STONE_BLUE, 0L) == 4L));

		desk.clear();
		now.set(signs(SevenSignsRules.PERIOD_SEAL_VALIDATION, SevenSignsRules.CABAL_DUSK, SevenSignsRules.CABAL_DUSK, SevenSignsRules.CABAL_DUSK));
		final ColdBot winner = signsBot(312, 25);
		winner.setLeg(new TravelLeg(new Point(0, 0, 0), new Point(0, 0, 0), 0L, 0L));
		winner.setSigns(3, 3);
		winner.setSignsAccount(70, 70L);
		winner.getItems().takeIn(SevenSignsRules.STONE_BLUE, 3L);
		throughTown(winner, context, new ArrayList<>());
		check("the winning side collects what it is owed and exchanges the stones left: 70 + 9 Ancient Adena (" + winner.getItems().carried().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) + ")", (winner.getItems().carried().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 79L) && (winner.getSignsOwed() == 0L) && desk.equals(List.of("claim")) && (winner.getItems().carried().getOrDefault(SevenSignsRules.STONE_BLUE, 0L) == 0L));

		now.set(signs(SevenSignsRules.PERIOD_SEAL_VALIDATION, 0, 0, 0));
		final ColdBot tied = signsBot(313, 25);
		tied.setLeg(new TravelLeg(new Point(0, 0, 0), new Point(0, 0, 0), 0L, 0L));
		tied.setSigns(3, 3);
		tied.setSignsAccount(70, 70L);
		tied.getItems().takeIn(SevenSignsRules.STONE_BLUE, 3L);
		throughTown(tied, context, new ArrayList<>());
		check("on a tie the priestess has nothing for it (dusk_priest_2d.htm)", (tied.getSignsOwed() == 70L) && (tied.getItems().carried().getOrDefault(SevenSignsRules.STONE_BLUE, 0L) == 3L));
		ColdLife.setSignsDesk(null);
		ColdLife.setSevenSigns(null);
	}

	private static void testFestivalRules() throws Exception
	{
		final int dusk = SevenSignsRules.CABAL_DUSK;
		final int dawn = SevenSignsRules.CABAL_DAWN;
		// Brackets: the lowest one whose cap takes the party's highest level (31, 42, 53, 64, none).
		check("festival: level 31 is the first bracket, 32 the second", (FestivalRules.bracketFor(31) == 0) && (FestivalRules.bracketFor(32) == 1) && (FestivalRules.bracketFor(64) == 3) && (FestivalRules.bracketFor(65) == 4) && (FestivalRules.bracketFor(80) == 4));
		check("festival: the fee is the guide's (900 blue, 540 green, 270 red for the first)", java.util.Arrays.equals(FestivalRules.fee(0), new long[] { 900, 540, 270 }) && java.util.Arrays.equals(FestivalRules.fee(4), new long[] { 6000, 3600, 1800 }));
		// Splitting a fee: equal shares, a short member pays what it has and the rest share the remainder; nothing when the party holds too little.
		final long[] split = FestivalRules.split(new long[] { 10, 500, 500 }, 900);
		check("festival: a short member pays all it has, the others share the rest", (split != null) && (split[0] == 10) && (split[1] == 445) && (split[2] == 445));
		check("festival: a party that holds too few stones pays nothing", FestivalRules.split(new long[] { 100, 100 }, 201) == null);
		check("festival: the shares add up to the fee", java.util.Arrays.stream(FestivalRules.split(new long[] { 7, 300, 1, 300, 300 }, 541)).sum() == 541);
		// Entry: five members of one side, the stones between them cover a kind.
		final long[] rich = { 0, 0, 100 };
		final java.util.List<FestivalRules.Member> party = new java.util.ArrayList<>();
		for (int i = 0; i < 5; i++)
		{
			party.add(new FestivalRules.Member(i + 1, 28 + i, dusk, rich.clone()));
		}
		final FestivalRules.Entry entry = FestivalRules.entry(party, 5);
		check("festival: five Dusk members with 500 red stones between them enter the second bracket (highest level 32) for 450 red", (entry != null) && (entry.oracle() == dusk) && (entry.bracket() == 1) && (entry.stone() == SevenSignsRules.STONE_RED) && (entry.count() == 450));
		check("festival: the fee comes out of the members' stones in full", (entry != null) && (java.util.Arrays.stream(entry.pay()).sum() == 450));
		final java.util.List<FestivalRules.Member> poor = new java.util.ArrayList<>();
		for (int i = 0; i < 5; i++)
		{
			poor.add(new FestivalRules.Member(i + 1, 20, dusk, new long[] { 0, 0, 10 }));
		}
		check("festival: fifty red stones do not cover the first bracket's 270", FestivalRules.entry(poor, 5) == null);
		check("festival: fewer members than the minimum do not enter", FestivalRules.entry(party.subList(0, 4), 5) == null);
		final java.util.List<FestivalRules.Member> mixed = new java.util.ArrayList<>(party);
		mixed.set(2, new FestivalRules.Member(3, 30, dawn, rich.clone()));
		check("festival: a party with a member of the other side does not enter", FestivalRules.entry(mixed, 5) == null);
		mixed.set(2, new FestivalRules.Member(3, 30, SevenSignsRules.CABAL_NULL, rich.clone()));
		check("festival: a party with an unregistered member does not enter", FestivalRules.entry(mixed, 5) == null);
		// Offerings: kills at the party's pace, scaled by level against the monsters, capped by the monsters the arena spawns.
		final long min = 60_000L;
		final long strong = FestivalRules.offerings(10.0, 31, 0, 30, 20, 18 * min, 2 * min, 9 * min);
		final long weak = FestivalRules.offerings(10.0, 20, 0, 30, 20, 18 * min, 2 * min, 9 * min);
		check("festival: a party at the monsters' level collects 10 kills a minute for the 16 minutes (160)", strong == 160);
		check("festival: a party under the monsters' level collects fewer", (weak > 0) && (weak < strong));
		check("festival: the arena's monsters cap the kills (2 first-spawn spots, 17 monsters each; none from the second)", FestivalRules.offerings(1000.0, 31, 0, 2, 0, 18 * min, 2 * min, 9 * min) == 34);
		check("festival: a party that kills nothing collects nothing", FestivalRules.offerings(0.0, 31, 0, 30, 20, 18 * min, 2 * min, 9 * min) == 0);
		check("festival: an offering is worth 5 points", FestivalRules.score(160) == 800);
		check("festival: the saved party matches whole names only", FestivalRules.lists("Kaito,Mira", "Kaito") && !FestivalRules.lists("Kaito,Mira", "Kai") && !FestivalRules.lists("Kaito,Mira", "ira") && !FestivalRules.lists("", "Kai"));
		check("festival: a cycle needs the next period change to be a cycle away on a schedule", FestivalRules.cycleFits(false, 2_280_000L, 2_280_000L) && !FestivalRules.cycleFits(false, 2_279_999L, 2_280_000L) && !FestivalRules.cycleFits(false, -5L, 2_280_000L));
		check("festival: without a schedule the cycle always fits", FestivalRules.cycleFits(true, -5L, 2_280_000L) && FestivalRules.cycleFits(true, 0L, 2_280_000L));
		// Pay on completion: the pool times the score over the bracket's best, shared by the members, and what is paid leaves the pool.
		final long[] best = FestivalRules.completion(1000, 400, 400, 5, 5);
		check("festival payout: the best score takes the whole pool, shared by five (200 each, 1000 out)", (best[0] == 200) && (best[1] == 1000));
		final long[] half = FestivalRules.completion(1000, 200, 400, 5, 5);
		check("festival payout: half the best score takes half the pool (100 each, 500 out)", (half[0] == 100) && (half[1] == 500));
		check("festival payout: a score above the best does not take more than the pool", FestivalRules.completion(1000, 900, 400, 5, 5)[1] == 1000);
		final long[] absent = FestivalRules.completion(1000, 400, 400, 5, 3);
		check("festival payout: the share of a member who is not there stays in the pool (3 of 5 paid: 600 out)", (absent[0] == 200) && (absent[1] == 600));
		check("festival payout: a run with no offerings is paid nothing, nor an empty pool", (FestivalRules.completion(1000, 0, 400, 5, 5)[1] == 0) && (FestivalRules.completion(0, 400, 400, 5, 5)[0] == 0) && (FestivalRules.completion(1000, 400, 400, 5, 0)[1] == 0));
		check("festival payout: the paid shares never pass the pool", FestivalRules.completion(7, 400, 400, 5, 5)[1] <= 7);
		testFestivalDirector();
	}

	private static void testFestivalDirector() throws Exception
	{
		final SevenSignsRules.State state = signs(SevenSignsRules.PERIOD_COMPETITION, 0, 0, 0);
		ColdLife.setSevenSigns(() -> state);
		final int[] paid = new int[1];
		final FestivalDirector.Host host = new FestivalDirector.Host()
		{
			@Override
			public boolean open()
			{
				return true;
			}

			@Override
			public boolean running()
			{
				return false;
			}

			@Override
			public boolean scoring()
			{
				return true;
			}

			@Override
			public int minSize()
			{
				return 5;
			}

			@Override
			public long[] timing()
			{
				return new long[] { 18 * 60_000L, 2 * 60_000L, 9 * 60_000L };
			}

			@Override
			public int[] spawns(int oracle, int bracket)
			{
				return new int[] { 30, 20 };
			}

			@Override
			public long msToPeriodChange()
			{
				return Long.MAX_VALUE;
			}

			@Override
			public boolean cold(ColdBot bot)
			{
				return true;
			}

			@Override
			public void paid(int bracket, int stone, long count)
			{
				paid[0]++;
			}

			@Override
			public long payout(int oracle, int bracket, long score, int members)
			{
				return 0;
			}

			@Override
			public boolean submit(int oracle, int bracket, long score, List<String> names)
			{
				return true;
			}

			@Override
			public void save(ColdBot bot)
			{
			}
		};
		for (long each : new long[] { 50L, 60L }) // 250 red between five members cannot pay the 270 of the first bracket, 300 can
		{
			final List<ColdBot> party = new ArrayList<>();
			for (int i = 0; i < 5; i++)
			{
				final ColdBot member = signsBot(300 + i, 28);
				member.setActivity(ColdLife.HUNTING);
				member.setSigns(SevenSignsRules.SEAL_STRIFE, 3);
				member.setSignsSide(SevenSignsRules.CABAL_DUSK, 0);
				member.setSoloKillRate(3.0);
				member.getItems().takeIn(SevenSignsRules.STONE_RED, each);
				party.add(member);
			}
			final FestivalDirector director = new FestivalDirector(true);
			director.tick(1_000L, 1_000L, party, java.util.Map.of(1L, party), signsContext(), host);
			long left = 0;
			for (ColdBot member : party)
			{
				left += member.getItems().held().getOrDefault(SevenSignsRules.STONE_RED, 0L);
			}
			if (each == 50L)
			{
				check("festival: a party short of the fee loses no stones, enters nothing and is told nothing to the server", (left == 250) && (paid[0] == 0) && ColdLife.HUNTING.equals(party.get(0).getActivity()));
			}
			else
			{
				check("festival: a party that can pay gives the fee (270 of 300) up front and is in the festival", (left == 30) && (paid[0] == 1) && ColdLife.FESTIVAL.equals(party.get(4).getActivity()));
			}
		}
	}

	/** The Seal of Strife contest of the no-schedule mode, the sides bots take by their clan's castle, and the instant stone exchange. */
	private static void testStrifeContest() throws Exception
	{
		final int dawn = SevenSignsRules.CABAL_DAWN;
		final int dusk = SevenSignsRules.CABAL_DUSK;
		final long day = 86_400_000L;
		// Average: two Dawn bots at 30 beat ten Dusk bots at 10 (100 in all); Total: Dusk's 100 beats Dawn's 60.
		final StrifeContest average = new StrifeContest(7, StrifeContest.Scoring.AVERAGE);
		final StrifeContest total = new StrifeContest(7, StrifeContest.Scoring.TOTAL);
		for (StrifeContest contest : new StrifeContest[] { average, total })
		{
			contest.roll(1_000L);
			contest.add(dawn, 1, 30);
			contest.add(dawn, 2, 30);
			for (int i = 0; i < 10; i++)
			{
				contest.add(dusk, 100 + i, 10);
			}
		}
		check("average: the few busy Dawn members lead", average.leader() == dawn);
		check("total: the bigger Dusk side leads", total.leader() == dusk);
		check("nothing changes before the contest is over", !average.roll(1_000L + (6 * day)) && (average.holder() == SevenSignsRules.CABAL_NULL) && (average.round() == 0));
		check("after 7 days the leader holds Strife, the tally starts again and the round moves on", average.roll(1_000L + (7 * day)) && (average.holder() == dawn) && (average.round() == 1) && (average.leader() == SevenSignsRules.CABAL_NULL));
		check("an empty contest (a tie) keeps the holder", average.roll(1_000L + (14 * day)) && (average.holder() == dawn) && (average.round() == 2));
		average.add(dusk, 7, 12);
		final StrifeContest reloaded = StrifeContest.decode(average.encode(), 7, StrifeContest.Scoring.AVERAGE);
		check("it is saved and reloaded with its holder, round, start and tally", (reloaded.holder() == dawn) && (reloaded.round() == 2) && (reloaded.leader() == dusk) && reloaded.encode().equals(average.encode()));
		check("a blank file starts a fresh contest, the scoring setting reads Total or anything else as Average", (StrifeContest.decode("", 7, null).holder() == SevenSignsRules.CABAL_NULL) && (StrifeContest.Scoring.parse("total") == StrifeContest.Scoring.TOTAL) && (StrifeContest.Scoring.parse("x") == StrifeContest.Scoring.AVERAGE));

		// The no-schedule mode: the competition never closes, so a member trades its stones for Ancient Adena at once and their value counts for its side.
		final java.util.concurrent.atomic.AtomicReference<SevenSignsRules.State> now = new java.util.concurrent.atomic.AtomicReference<>(new SevenSignsRules.State(SevenSignsRules.PERIOD_COMPETITION, 3, 0, 0, 0, false, false, true, 1000000, true, 50000, true));
		ColdLife.setSevenSigns(now::get);
		final StrifeContest contest = new StrifeContest(7, StrifeContest.Scoring.AVERAGE);
		contest.roll(1_000L);
		ColdLife.setStrifeContest(contest);
		final ColdLife.Context context = entranceContext(42000);
		final ColdBot trader = signsBot(320, 25);
		trader.setLeg(new TravelLeg(new Point(0, 0, 0), new Point(0, 0, 0), 0L, 0L));
		trader.setSigns(SevenSignsRules.SEAL_STRIFE, 3);
		trader.getItems().takeIn(SevenSignsRules.STONE_BLUE, 10L);
		trader.getItems().takeIn(SevenSignsRules.STONE_RED, 2L);
		final List<DecisionLog.Event> events = new ArrayList<>();
		throughTown(trader, context, events);
		check("no schedule: all its stones become Ancient Adena at once (50), no score is kept", (trader.getItems().carried().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 50L) && (trader.getItems().carried().getOrDefault(SevenSignsRules.STONE_BLUE, 0L) == 0L) && (trader.getSignsScore() == 0));
		check("and their value counts for its side, Dusk (" + contest.summary(1_000L) + ")", (contest.leader() == dusk) && events.stream().anyMatch(e -> e.text().startsWith("Traded 12 seal stones for 50 Ancient Adena at the Dusk priestess")));

		// Sides by castle: a castle clan's bot joins Dawn free; an alliance bot of its second class change pays the fee or waits for it.
		final java.util.Map<Long, Integer> castles = new java.util.HashMap<>();
		ColdLife.setCastleOf(b -> castles.getOrDefault(b.getId(), SevenSignsRules.NO_CASTLE));
		final ColdBot lord = signsBot(330, 45);
		lord.setClassId(2); // second class change
		lord.setActivity(ColdLife.HUNTING);
		lord.setPotions(0L);
		castles.put(330L, SevenSignsRules.CLAN_CASTLE);
		final long lordAdena = lord.getAdena();
		throughTown(lord, context, new ArrayList<>());
		check("a castle clan's bot joins Dawn free, for Strife", (lord.getSignsCabal() == dawn) && (lord.getSignsSeal() == SevenSignsRules.SEAL_STRIFE) && (lord.getAdena() >= (lordAdena - 50000L)));
		final ColdBot poorAlly = signsBot(331, 45);
		poorAlly.setClassId(2);
		poorAlly.setActivity(ColdLife.HUNTING);
		poorAlly.setPotions(0L);
		poorAlly.setAdena(1_000L);
		castles.put(331L, SevenSignsRules.ALLY_CASTLE);
		throughTown(poorAlly, context, new ArrayList<>());
		check("an alliance bot short of the 50,000 fee does not join yet (it waits rather than take Dusk)", poorAlly.getSignsCabal() == SevenSignsRules.CABAL_NULL);

		// Changing sides (no schedule only): once a new contest has begun since it joined, a member whose castle changed moves over.
		final ColdBot turncoat = signsBot(332, 25);
		turncoat.setActivity(ColdLife.HUNTING);
		turncoat.setPotions(0L);
		turncoat.setSigns(SevenSignsRules.SEAL_STRIFE, 3);
		turncoat.setSignsSide(dusk, 0);
		castles.put(332L, SevenSignsRules.CLAN_CASTLE);
		throughTown(turncoat, context, new ArrayList<>());
		check("its clan took a castle, but within the contest it joined in it stays Dusk", turncoat.getSignsCabal() == dusk);
		contest.roll(1_000L + (7 * day));
		turncoat.setActivity(ColdLife.HUNTING);
		turncoat.setPotions(0L);
		final List<DecisionLog.Event> turned = new ArrayList<>();
		throughTown(turncoat, context, turned);
		check("a new contest: it changes to Dawn and says why", (turncoat.getSignsCabal() == dawn) && (turncoat.getSignsRound() == 1) && turned.stream().anyMatch(e -> e.text().startsWith("Changed sides to the Lords of Dawn")));
		final ColdBot reload = new ColdBot();
		reload.setStatsJson(turncoat.getStatsJson());
		check("the side and round are kept with the counters", (reload.getSignsCabal() == dawn) && (reload.getSignsRound() == 1));
		final ColdBot pilot = signsBot(-333, 25); // a real player's character on autopilot has the negative object id as its row id
		pilot.setActivity(ColdLife.HUNTING);
		pilot.setPotions(0L);
		throughTown(pilot, context, new ArrayList<>());
		check("a real player's character on autopilot never joins a side: that registration is the player's own", pilot.getSignsCabal() == SevenSignsRules.CABAL_NULL);
		ColdLife.setCastleOf(null);
		ColdLife.setStrifeContest(null);
		ColdLife.setSevenSigns(null);
	}

	/** The Mammon rules: who may use them, whether the bot can pay, whether unsealing pays, and what the Merchant sells to the bots. */
	private static void testMammon() throws Exception
	{
		final int dusk = SevenSignsRules.CABAL_DUSK;
		final int dawn = SevenSignsRules.CABAL_DAWN;
		check("Mammon: anybody uses him when the server is not strict", MammonRules.mayUse(false, dawn, dusk, SevenSignsRules.CABAL_NULL));
		check("Mammon, strict: the winning side that owns the seal uses him", MammonRules.mayUse(true, dawn, dawn, dawn));
		check("Mammon, strict: not the losing side, not a seal owned by the other, not on a tie", !MammonRules.mayUse(true, dawn, dawn, dusk) && !MammonRules.mayUse(true, dawn, dusk, dawn) && !MammonRules.mayUse(true, SevenSignsRules.CABAL_NULL, SevenSignsRules.CABAL_NULL, SevenSignsRules.CABAL_NULL));
		check("Mammon: it can pay with exactly the cost, not with one less", MammonRules.canAfford(87000L, 87000L) && !MammonRules.canAfford(86999L, 87000L));
		// Dark Crystal Gloves: 87,000 Ancient Adena (multisell 311262506), reference price 1,160,000, sells at half; Ancient Adena 11 adena each.
		final long aaValue = 87000L * 11L;
		check("Mammon: an upgrade within the gear budget pays", MammonRules.pays(40L, 87000L, 11L, 580000L, 580000L, aaValue + 580000L));
		check("Mammon: an upgrade past the gear budget does not", !MammonRules.pays(40L, 87000L, 11L, 580000L, 580000L, aaValue + 579999L));
		check("Mammon: no upgrade and no gain on sale (same price sealed and unsealed) does not", !MammonRules.pays(0L, 87000L, 11L, 580000L, 580000L, Long.MAX_VALUE));
		check("Mammon: no upgrade but worth more sold than it costs would pay", MammonRules.pays(0L, 100L, 11L, 1000L, 5000L, 0L));
		check("Mammon: a worn piece's sale price is part of the cost", !MammonRules.pays(1L, 100L, 11L, 1000L, 1000L, 2099L) && MammonRules.pays(1L, 100L, 11L, 1000L, 1000L, 2100L));
		check("Merchant: a wanted good below its market price is bought", MammonRules.merchantBuys(true, 1000L, 11L, 0L, 11000L));
		check("Merchant: not above its market price (a Blessed Scroll of Escape is 150,000 Ancient Adena)", !MammonRules.merchantBuys(true, 150000L, 11L, 0L, 1000L));
		check("Merchant: not something the bot economy does not want, however cheap", !MammonRules.merchantBuys(false, 1L, 11L, 0L, 1000000L));
		check("Merchant: the Blank Scrolls it takes count toward the cost", !MammonRules.merchantBuys(true, 1000L, 11L, 1L, 11000L));
		testMammonMultisells();
		testMammonExchange();
	}

	/** The Blacksmith's four unseal lists, as GearCatalog reads them: the sealed piece is ingredient 0, Ancient Adena ingredient 1, one product. */
	private static void testMammonMultisells() throws Exception
	{
		final Map<String, Integer> sizes = Map.of("311262504", 14, "311262505", 3, "311262506", 55, "311262507", 6);
		for (Map.Entry<String, Integer> list : sizes.entrySet())
		{
			final org.w3c.dom.NodeList items = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new java.io.File("dist/game/data/multisell/" + list.getKey() + ".xml")).getElementsByTagName("item");
			boolean shape = items.getLength() == list.getValue();
			for (int i = 0; i < items.getLength(); i++)
			{
				final org.w3c.dom.Element item = (org.w3c.dom.Element) items.item(i);
				final org.w3c.dom.NodeList in = item.getElementsByTagName("ingredient");
				shape &= (in.getLength() == 2) && (item.getElementsByTagName("production").getLength() == 1) && !"5575".equals(((org.w3c.dom.Element) in.item(0)).getAttribute("id")) && "5575".equals(((org.w3c.dom.Element) in.item(1)).getAttribute("id")) && (Long.parseLong(((org.w3c.dom.Element) in.item(1)).getAttribute("count")) >= 87000L);
			}
			check("Mammon multisell " + list.getKey() + ": sealed piece first, Ancient Adena (87,000 or more) second, one product, " + list.getValue() + " entries", shape);
		}
	}

	/** A bot in the Catacomb with a sealed piece and the Ancient Adena for it: the exchange takes both and gives the piece (worn), once, and nothing when he is gone or moved. */
	private static void testMammonExchange() throws Exception
	{
		PIECES.put(900, armor(900, "Sealed Plate", LivingGear.Kind.CHEST, "HEAVY", false, 0, 0, 3000));
		PIECES.put(901, armor(901, "Dark Plate", LivingGear.Kind.CHEST, "HEAVY", false, 80, 0, 3000));
		PIECES.put(902, armor(902, "Rank Plate", LivingGear.Kind.CHEST, "HEAVY", false, 90, 0, 3000)); // better, but needs a clan rank the body never has
		PIECES.put(903, armor(903, "Sealed Rank Plate", LivingGear.Kind.CHEST, "HEAVY", false, 0, 0, 3000));
		PIECES.put(907, armor(907, "Sealed Gauntlets", LivingGear.Kind.GLOVES, "HEAVY", false, 5, 0, 0));
		PIECES.put(908, armor(908, "Leather Gloves", LivingGear.Kind.GLOVES, "LIGHT", false, 9, 0, 3000)); // sells for more than it costs, but a heavy fighter does not wear it
		PIECES.put(909, armor(909, "Sealed Dark Plate", LivingGear.Kind.CHEST, "HEAVY", false, 80, 0, 3000)); // the same stats as Dark Plate (901), which heads no set
		PIECES.put(910, armor(910, "Sealed Set Plate", LivingGear.Kind.CHEST, "HEAVY", false, 80, 0, 3000)); // the same stats as Set Plate (911), the chest of a set
		PIECES.put(911, armor(911, "Set Plate", LivingGear.Kind.CHEST, "HEAVY", false, 80, 0, 3000));
		PIECES.put(912, armor(912, "Sealed Set Gauntlets", LivingGear.Kind.GLOVES, "HEAVY", false, 5, 0, 0)); // the same stats as Set Gauntlets (913), of 911's set
		PIECES.put(913, armor(913, "Set Gauntlets", LivingGear.Kind.GLOVES, "HEAVY", false, 5, 0, 0));
		PIECES.put(914, weapon(914, "Mammon Pair", 1, "DUAL", false, true, 95, 40, 30_000));
		final LivingGear.Fit dualHeavy = new LivingGear.Fit("HEAVY", Set.of("DUAL"), false, false, 0);
		final LivingGear.Smithing mammonPair = new LivingGear.Smithing(914, List.of(10, 10), Map.of(), 1000L, 100L, 0);
		final boolean[] dualOn = {false};
		final long[] chestAa = {100L}; // the Ancient Adena the set chest's (910) unsealing takes
		final ColdLife.Context base = storageContext(10, null);
		final ColdLife.GearShop plain = base.gear();
		final LivingGear.Items setItems = new LivingGear.Items()
		{
			@Override
			public LivingGear.Piece piece(int itemId)
			{
				return plain.items().piece(itemId);
			}

			@Override
			public boolean inSet(int chestId, int pieceId)
			{
				return (chestId == 911) && (pieceId == 913);
			}

			@Override
			public boolean setChest(int chestId)
			{
				return chestId == 911;
			}
		};
		final ColdLife.GearShop shop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return setItems;
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return dualOn[0] ? dualHeavy : plain.fit(classId);
			}

			@Override
			public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
			{
				return plain.offers(town);
			}

			@Override
			public boolean wearable(int itemId)
			{
				return plain.wearable(itemId);
			}

			@Override
			public int tierStep()
			{
				return plain.tierStep();
			}

			@Override
			public List<LivingGear.Smithing> smithings()
			{
				return dualOn[0] ? List.of(mammonPair) : List.of();
			}

			@Override
			public List<MammonRules.Unseal> unseals()
			{
				return List.of(new MammonRules.Unseal(900, 901, 100L), new MammonRules.Unseal(900, 902, 100L), new MammonRules.Unseal(903, 902, 100L), new MammonRules.Unseal(907, 908, 100L), new MammonRules.Unseal(909, 901, 100L), new MammonRules.Unseal(910, 911, chestAa[0]), new MammonRules.Unseal(912, 913, 100L));
			}

			@Override
			public boolean bodyCanEquip(int itemId)
			{
				return itemId != 902;
			}

			@Override
			public long ancientAdenaPrice()
			{
				return 1L;
			}
		};
		final ColdLife.Context context = new ColdLife.Context(ZoneCatalog.parse(SIGNS_XML), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), shop, base.combat(), base.workshop(), base.storage(), base.quests(), base.maxLevel(), base.starterQuests());
		final java.util.concurrent.atomic.AtomicReference<ZoneCatalog.Point> spot = new java.util.concurrent.atomic.AtomicReference<>(new ZoneCatalog.Point(52000, 0, -5000));
		final boolean[] strict = {false};
		ColdLife.setSevenSigns(() -> signs(SevenSignsRules.PERIOD_COMPETITION, 0, 0, 0));
		ColdLife.setMammonDesk(new ColdLife.MammonDesk()
		{
			@Override
			public ZoneCatalog.Point blacksmith()
			{
				return spot.get();
			}

			@Override
			public ZoneCatalog.Point merchant()
			{
				return null;
			}

			@Override
			public boolean strict()
			{
				return strict[0];
			}
		});
		try
		{
			// He is there: the bot arrives in the Catacomb, walks to him, and the exchange is done once.
			final ColdBot bot = mammonBot(300L);
			final List<DecisionLog.Event> events = new ArrayList<>();
			runUntil(bot, 0L, context, events, b -> events.stream().anyMatch(e -> e.text().contains("unseal")) && ColdLife.HUNTING.equals(b.getActivity()));
			check("Mammon: it set off for him and had the piece unsealed", events.stream().anyMatch(e -> e.text().startsWith("Sets off for the Blacksmith of Mammon")) && events.stream().anyMatch(e -> e.text().startsWith("Had the Blacksmith of Mammon unseal Dark Plate for 100")));
			check("Mammon: the Ancient Adena and the sealed piece are gone, 50 Ancient Adena left", (bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 50L) && (bot.getItems().held().getOrDefault(900, 0L) == 0L));
			check("Mammon: the unsealed piece is worn (the shirt it took off is in the bag), not held twice", bot.getGear().contains("chest:901") && (bot.getItems().held().getOrDefault(901, 0L) == 0L) && (bot.getItems().held().getOrDefault(20, 0L) == 1L));
			final long adena = bot.getAdena();
			ColdLife.advance(bot, 10_000_000L, 0L, context, new ArrayList<>());
			check("Mammon: a second step does not charge again", bot.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 50L);

			// A piece the body cannot equip is no upgrade: with only that one to unseal nothing is spent; with a choice the wearable one is taken.
			final ColdBot ranked = mammonBot(303L);
			ranked.getItems().remove(900, 1L);
			ranked.getItems().takeIn(903, 1L);
			final List<DecisionLog.Event> rankedLog = new ArrayList<>();
			runUntil(ranked, 0L, context, rankedLog, b -> ColdLife.HUNTING.equals(b.getActivity()));
			check("Mammon: a piece the body cannot put on is never unsealed, the Ancient Adena is kept", (ranked.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && (ranked.getItems().held().getOrDefault(903, 0L) == 1L) && !ranked.getGear().contains("902") && rankedLog.stream().noneMatch(e -> e.text().contains("unseal")));
			check("Mammon: with a choice it unsealed the one the body can wear, not the better one it cannot", bot.getGear().contains("chest:901") && !bot.getGear().contains("chest:902"));

			// He moved to a spot farther than the reach while it walked: nothing is taken and it hunts.
			final ColdBot late = mammonBot(301L);
			final List<DecisionLog.Event> lateLog = new ArrayList<>();
			ColdLife.advance(late, 0L, 0L, context, lateLog);
			check("Mammon: it is on its way to him", ColdLife.MAMMON.equals(late.getActivity()));
			spot.set(new ZoneCatalog.Point(52000, 900, -5000)); // the old spot is 900 units off: still within reach
			check("Mammon: a small shift is within reach", !ColdLife.mammonGone(late, context));
			spot.set(new ZoneCatalog.Point(50000, 900, -5000)); // 2,000 units from where it walks
			check("Mammon: a spot too far from where it walks counts as gone", ColdLife.mammonGone(late, context));
			ColdLife.advance(late, 1L, 1L, context, lateLog);
			check("Mammon: the walker stops and hunts, keeping its gear and Ancient Adena", ColdLife.HUNTING.equals(late.getActivity()) && (late.getItems().held().getOrDefault(900, 0L) == 1L) && (late.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && lateLog.stream().anyMatch(e -> e.text().contains("not where it went")));

			// He despawned: the same.
			spot.set(new ZoneCatalog.Point(52000, 0, -5000));
			final ColdBot gone = mammonBot(302L);
			ColdLife.advance(gone, 0L, 0L, context, new ArrayList<>());
			spot.set(null);
			ColdLife.advance(gone, 1L, 1L, context, new ArrayList<>());
			check("Mammon: a walker whose Blacksmith despawned hunts", ColdLife.HUNTING.equals(gone.getActivity()) && (gone.getItems().held().getOrDefault(900, 0L) == 1L));

			// A sealed piece it wears: with strict rules and the wrong side it is not unsealed and its Ancient Adena is not hoarded.
			spot.set(new ZoneCatalog.Point(52000, 0, -5000));
			strict[0] = true;
			final ColdBot shut = wornSealedBot(304L);
			final List<DecisionLog.Event> shutLog = new ArrayList<>();
			ColdLife.advance(shut, 0L, 0L, context, shutLog);
			check("Mammon: strict rules, wrong side: a worn sealed piece is not taken to him nor unsealed", !ColdLife.MAMMON.equals(shut.getActivity()) && shut.getGear().contains("chest:900") && (shut.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && shutLog.stream().noneMatch(e -> e.text().contains("unseal")));
			check("Mammon: strict rules, wrong side: its Ancient Adena is not kept for him", ColdLife.keep(shut, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
			strict[0] = false;

			// With access: it keeps the Ancient Adena, walks to him, the piece is taken off, unsealed and the unsealed one worn, and the ledger shows it.
			final ColdBot wears = wornSealedBot(305L);
			check("Mammon: with access it keeps the 100 Ancient Adena the worn piece's unsealing costs, not all 150", ColdLife.keep(wears, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 100L);
			final long ledgerBefore = unsealedInLedger();
			final List<DecisionLog.Event> wearsLog = new ArrayList<>();
			runUntil(wears, 0L, context, wearsLog, b -> wearsLog.stream().anyMatch(e -> e.text().contains("unseal")) && ColdLife.HUNTING.equals(b.getActivity()));
			check("Mammon: the worn sealed piece was unsealed and the unsealed one is worn, neither left in the bag", wears.getGear().contains("chest:901") && !wears.getGear().contains("chest:900") && (wears.getItems().held().getOrDefault(900, 0L) == 0L) && (wears.getItems().held().getOrDefault(901, 0L) == 0L) && (wears.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 50L));
			check("Mammon: the worn unsealing is in the economy ledger", unsealedInLedger() == (ledgerBefore + 1L));

			// A worn piece whose unsealing gives a piece it would not wear (light gloves for a heavy fighter) is left alone, though the product sells for more:
			// no Ancient Adena kept for it, no trip, and the slot never goes empty.
			final ColdBot gloved = mammonBot(307L);
			gloved.getItems().remove(900, 1L);
			gloved.setGear("weapon:11,chest:20,legs:21,gloves:907");
			check("Mammon: no Ancient Adena is kept to swap worn gloves for ones it cannot wear", ColdLife.keep(gloved, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
			final List<DecisionLog.Event> glovedLog = new ArrayList<>();
			runUntil(gloved, 0L, context, glovedLog, b -> ColdLife.HUNTING.equals(b.getActivity()));
			check("Mammon: worn gloves are not unsealed into gloves it cannot wear; they stay on", gloved.getGear().contains("gloves:907") && (gloved.getItems().held().getOrDefault(908, 0L) == 0L) && (gloved.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && glovedLog.stream().noneMatch(e -> e.text().contains("unseal")));

			// A worn sealed piece with the product's own stats (a gain of 0 as the slot stands) that is of no set adds nothing: it stays sealed and no
			// Ancient Adena is kept or spent for it (sealed Majestic gauntlets under a Dark Crystal chest).
			final ColdBot same = mammonBot(309L);
			same.getItems().remove(900, 1L);
			same.setGear("weapon:11,chest:909,legs:21");
			check("Mammon: no Ancient Adena is kept for a same-stats worn piece of no set", ColdLife.keep(same, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
			final List<DecisionLog.Event> sameLog = new ArrayList<>();
			runUntil(same, 0L, context, sameLog, b -> ColdLife.HUNTING.equals(b.getActivity()));
			check("Mammon: a same-stats worn piece of no set is not unsealed, its Ancient Adena untouched", same.getGear().contains("chest:909") && (same.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && sameLog.stream().noneMatch(e -> e.text().contains("unseal")));
			final ColdBot offSet = mammonBot(312L);
			offSet.getItems().remove(900, 1L);
			offSet.setGear("weapon:11,chest:20,legs:21,gloves:912");
			check("Mammon: no Ancient Adena is kept for same-stats worn gloves of a set it does not wear", ColdLife.keep(offSet, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);

			// A fully sealed set it wears is unsealed piece by piece though each piece has the same stats: the chest and its gloves (the set bonus).
			final ColdBot sealedSet = mammonBot(313L);
			sealedSet.getItems().remove(900, 1L);
			sealedSet.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 100L);
			sealedSet.setGear("weapon:11,chest:910,legs:21,gloves:912");
			check("Mammon: a worn sealed set keeps the Ancient Adena of both unsealings (200 of 250)", ColdLife.keep(sealedSet, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 200L);
			final List<DecisionLog.Event> setLog = new ArrayList<>();
			runUntil(sealedSet, 0L, context, setLog, b -> (setLog.stream().filter(e -> e.text().contains("unseal")).count() >= 2) && ColdLife.HUNTING.equals(b.getActivity()));
			check("Mammon: the worn sealed set is unsealed piece by piece and worn (" + sealedSet.getGear() + ")", sealedSet.getGear().contains("chest:911") && sealedSet.getGear().contains("gloves:913") && (sealedSet.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 50L));

			// A worn sealed set whose chest's unsealing never passes the budget: the chest stays sealed, so its gloves are not unsealed for the set bonus
			// either (the Ancient Adena would buy nothing): none is kept for them and a trip to him leaves them sealed.
			chestAa[0] = 100_000_000L;
			final ColdBot sealedChest = mammonBot(314L);
			sealedChest.getItems().remove(900, 1L);
			sealedChest.setGear("weapon:11,chest:910,legs:21,gloves:912");
			check("Mammon: no Ancient Adena is kept for the gloves of a sealed chest that stays sealed", ColdLife.keep(sealedChest, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L);
			final List<DecisionLog.Event> chestLog = new ArrayList<>();
			runUntil(sealedChest, 0L, context, chestLog, b -> ColdLife.HUNTING.equals(b.getActivity()));
			check("Mammon: the gloves of a sealed chest that stays sealed are not unsealed (" + sealedChest.getGear() + ")", sealedChest.getGear().contains("chest:910") && sealedChest.getGear().contains("gloves:912") && (sealedChest.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && chestLog.stream().noneMatch(e -> e.text().contains("unseal")));
			chestAa[0] = 100L;

			// A town visit (where unsealing used to happen) never unseals a worn piece: with the Blacksmith open it leaves town still wearing it sealed, the
			// Ancient Adena for it kept; with him despawned it makes no trip and the piece stays sealed.
			for (boolean open : new boolean[] {true, false})
			{
				spot.set(open ? new ZoneCatalog.Point(52000, 0, -5000) : null);
				final ColdBot visitor = mammonBot(open ? 310L : 311L);
				visitor.getItems().remove(900, 1L);
				visitor.setGear("weapon:11,chest:910,legs:21"); // 80 P.Def: no shop piece beats it; the chest of a set, so Mammon would unseal it
				visitor.setTown("Alpha");
				visitor.setX(0);
				visitor.setY(0);
				visitor.setZ(0);
				visitor.setActivity(ColdLife.IN_TOWN);
				visitor.setLeg(TravelLeg.stay(new ZoneCatalog.Point(0, 0, 0), 0L, 0L));
				final List<DecisionLog.Event> visitLog = new ArrayList<>();
				runUntil(visitor, 1L, context, visitLog, b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
				check("Mammon (" + (open ? "open" : "despawned") + "): a town visit leaves the worn sealed piece sealed (" + visitor.getActivity() + ", " + visitor.getGear() + ")", !ColdLife.IN_TOWN.equals(visitor.getActivity()) && visitor.getGear().contains("chest:910") && visitLog.stream().noneMatch(e -> e.text().contains("unseal")));
				if (!open)
				{
					runUntil(visitor, 2L * 3_600_000L, context, visitLog, b -> false);
					check("Mammon (despawned): no trip to him and the piece is still sealed", !ColdLife.MAMMON.equals(visitor.getActivity()) && visitor.getGear().contains("chest:910") && visitLog.stream().noneMatch(e -> e.text().contains("Blacksmith of Mammon")));
				}
			}
			spot.set(new ZoneCatalog.Point(52000, 0, -5000));

			// A Mammon dual and an unsealing never claim the same Ancient Adena: the unsealing comes first (it is worked out at Mammon, after the town
			// visit where the dual is made), so the dual takes only what is above the unsealing's share.
			dualOn[0] = true;
			try
			{
				final ColdBot both = mammonBot(314L); // a sealed piece (900, 100 Ancient Adena to unseal) and 150 Ancient Adena
				both.setClassId(3); // a class whose gear is the shop's fit (no dual wielder's early sword, no tank roll)
				both.getItems().takeIn(10, 2L); // the two swords of Mammon's dual (100 Ancient Adena)
				final ZoneCatalog.Town alpha = context.catalog().town("Alpha");
				check("Mammon: it keeps the Ancient Adena of the unsealing and of the dual (200)", ColdLife.keep(both, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 200L);
				final List<DecisionLog.Event> bothLog = new ArrayList<>();
				check("Mammon: with 150 Ancient Adena the dual is not made from the unsealing's 100", !ColdLife.smithDual(both, alpha, context, LivingGear.decode(both.getGear()), dualHeavy, 1_000_000L, bothLog) && (both.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && !both.getGear().contains("914"));
				both.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, 100L);
				check("Mammon: with 250 the dual is made and the unsealing's 100 are left for it", ColdLife.smithDual(both, alpha, context, LivingGear.decode(both.getGear()), dualHeavy, 1_000_000L, bothLog) && both.getGear().contains("weapon:914") && (both.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && (both.getItems().held().getOrDefault(900, 0L) == 1L));
			}
			finally
			{
				dualOn[0] = false;
			}

			// A real player's character on autopilot: nothing is touched.
			final ColdBot auto = wornSealedBot(-306L);
			final List<DecisionLog.Event> autoLog = new ArrayList<>();
			ColdLife.advance(auto, 0L, 0L, context, autoLog);
			check("Mammon: an autopilot character's sealed gear and Ancient Adena are untouched", !ColdLife.MAMMON.equals(auto.getActivity()) && auto.getGear().contains("chest:900") && (auto.getItems().held().getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 150L) && (ColdLife.keep(auto, context).getOrDefault(SevenSignsRules.ANCIENT_ADENA, 0L) == 0L));
		}
		finally
		{
			ColdLife.setMammonDesk(null);
			ColdLife.setSevenSigns(null);
		}
	}

	/** {@link #mammonBot} wearing its sealed piece (900) instead of carrying it. */
	private static ColdBot wornSealedBot(long id)
	{
		final ColdBot bot = mammonBot(id);
		bot.getItems().remove(900, 1L);
		bot.setGear("weapon:11,chest:900,legs:21");
		return bot;
	}

	/** @return the unsealings the economy ledger counts at Mammon over the last two hours */
	private static long unsealedInLedger()
	{
		final long[] cell = EconomyLedger.get().moves("Mammon", 2L * 3_600_000L, LivingClock.now()).get(EconomyLedger.Move.UNSEALED);
		return (cell == null) ? 0L : cell[0];
	}

	/** A member bot that has just arrived in the Catacomb "Dark Crypt" with a sealed piece (900) and 150 Ancient Adena, wearing a shirt. */
	private static ColdBot mammonBot(long id)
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

	/** The shipped catalog and fight tables: the dungeons are in them, apart from the surface, and read from the datapack. */
	private static void testSevenSignsData() throws Exception
	{
		final java.nio.file.Path module = java.nio.file.Path.of("dist/game/modules/living-population/data");
		final ZoneCatalog catalog = ZoneCatalog.parse(java.nio.file.Files.readString(module.resolve("zones.xml")));
		final java.util.List<ZoneCatalog.Zone> dungeons = catalog.zones().stream().filter(ZoneCatalog.Zone::isSevenSigns).toList();
		check("the catalog holds the 14 Catacombs and Necropolises (" + dungeons.size() + ")", dungeons.size() == 14);
		check("six Catacombs and eight Necropolises", dungeons.stream().filter(z -> SevenSignsRules.CATACOMB.equals(z.signs())).count() == 6 && dungeons.stream().filter(z -> SevenSignsRules.NECROPOLIS.equals(z.signs())).count() == 8);
		boolean reachable = true;
		boolean apart = true;
		boolean spotsInside = true;
		for (ZoneCatalog.Zone zone : dungeons)
		{
			reachable &= zone.teleports().size() >= 2; // the towns whose Dusk priestess lists it
			apart &= !catalog.sameLand(zone.center(), catalog.town(zone.teleports().get(0).town()).arrival());
			spotsInside &= zone.spots().stream().allMatch(p -> catalog.islandAt(p) != null);
		}
		check("each dungeon is entered from two towns or more", reachable);
		final ZoneCatalog.Town giran = catalog.town("Giran");
		check("each has its Dungeon Gatekeeper, reached from Giran by the gatekeepers and on foot", dungeons.stream().allMatch(z -> (z.entrance() != null) && (ZoneChooser.route(z, giran, catalog, false) != null) && (ZoneChooser.route(z, giran, catalog, false).way() == ZoneChooser.Way.ENTRANCE)));
		check("each priestess hop lands within a short walk of its gatekeeper and costs Ancient Adena", dungeons.stream().allMatch(z -> z.teleports().stream().allMatch(t -> (t.ancient() > t.ancientLow()) && (t.ancientLow() > 0) && (t.arrival().distance(z.entrance().gate()) < 5000))));
		check("eleven towns have a Dusk priestess", catalog.towns().stream().filter(t -> t.priest() != null).count() == 11);
		check("each lies on an island of its own, away from the surface town, and holds all its spots", apart && spotsInside);
		final List<ZoneCatalog.Zone> shared = catalog.zones().stream().filter(z -> "Forest of Mirrors".equals(z.ground()) || "Fields of Massacre".equals(z.ground())).toList();
		check("the surface zones that shared the dungeons' x and y no longer hold their spots (every area of Forest of Mirrors and Fields of Massacre)", !shared.isEmpty() && shared.stream().allMatch(z -> z.spots().stream().allMatch(p -> catalog.islandAt(p) == null)));
		final String combat = java.nio.file.Files.readString(module.resolve("zone_combat.tsv"));
		boolean rows = true;
		for (ZoneCatalog.Zone zone : dungeons)
		{
			rows &= combat.contains("ZONE\t" + zone.name() + "\t");
		}
		check("every dungeon has a zone combat row", rows);
	}

}
