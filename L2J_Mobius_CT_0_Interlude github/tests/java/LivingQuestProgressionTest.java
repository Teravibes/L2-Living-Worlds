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

import org.l2jmobius.gameserver.livingpop.BotItems;
import org.l2jmobius.gameserver.livingpop.BotSpares;
import org.l2jmobius.gameserver.livingpop.ColdFishing;
import org.l2jmobius.gameserver.livingpop.ClassPath;
import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.ColdQuest;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.ColdRisk;
import org.l2jmobius.gameserver.livingpop.Enchanting;
import org.l2jmobius.gameserver.livingpop.Crystallizer;
import org.l2jmobius.gameserver.livingpop.DecisionLog;
import org.l2jmobius.gameserver.livingpop.QuestBook;
import org.l2jmobius.gameserver.livingpop.RaidPlanner;
import org.l2jmobius.gameserver.livingpop.GearCrafting;
import org.l2jmobius.gameserver.livingpop.GearOrders;
import org.l2jmobius.gameserver.livingpop.GearRules;
import org.l2jmobius.gameserver.livingpop.SoulCrystals;
import org.l2jmobius.gameserver.livingpop.GoalPlanner;
import org.l2jmobius.gameserver.livingpop.LivingGear;
import org.l2jmobius.gameserver.livingpop.LivingPopulationConfig;
import org.l2jmobius.gameserver.livingpop.LivingSupplies;
import org.l2jmobius.gameserver.livingpop.ZoneCombat;
import org.l2jmobius.gameserver.livingpop.SkillPlanner;
import org.l2jmobius.gameserver.livingpop.Subclasses;
import org.l2jmobius.gameserver.livingpop.SupplyPlanner;
import org.l2jmobius.gameserver.livingpop.TravelConfig;
import org.l2jmobius.gameserver.livingpop.TravelLeg;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneChooser;

/** Standalone QuestProgression behavior characterizations. */
public class LivingQuestProgressionTest extends LivingTestFixtures
{
	public static void main(String[] args) throws Exception
	{
		testClassPath();
		testClassChange();
		testClassChangeAtMaster();
		testColdQuest();
		testColdQuestShortcuts();
		testNoblessePath();
		testBotEnchanting();
		testSparePieces();
		testSpecialAbilities();
		testEnchantedPairsAndChests();
		testSideQuestPicking();
		testNoobShotQuests();
		testRewardRatesAndShotPlans();
		testSideQuestReview();
		testPetQuest();
		testClassChangeFirst();
		testClassTripSafety();
		testSkillPlanner();
		testTrainerVisit();
		testCouponWeapons();
		testStarterLiveKills();
		testVisitStops();
		testShadowCoupons();
		testNewbieHelper();
		System.out.println("LivingQuestProgressionTest: " + (_checks - _failures) + "/" + _checks + " checks passed.");
		if (_failures > 0) { System.exit(1); }
	}

	static void testClassPath() throws Exception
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
				return ((classId >= 94) && (classId <= 96)) ? new LivingGear.Fit("MAGIC", Set.of(), true, false, 2) : new LivingGear.Fit("HEAVY", Set.of("SWORD"), false, true, 1);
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
		final Set<Integer> nukerHands = new HashSet<>();
		boolean nukerShield = true;
		for (long id = 1; id <= 200; id++)
		{
			final LivingGear.Fit nuker = ColdLife.fitOf(fits, 94, id, 30);
			nukerHands.add(nuker.hands());
			nukerShield &= nuker.mage() && (nuker.shield() == (nuker.hands() == 1)) && nuker.equals(ColdLife.fitOf(fits, 94, id, 30));
		}
		final LivingGear.Piece arcanaMace = new LivingGear.Piece(6579, "Arcana Mace", LivingGear.Kind.WEAPON, 5, "BLUNT", true, false, false, 225, 175, 0, 0, 48800000L);
		final LivingGear.Piece imperialStaff = new LivingGear.Piece(6366, "Imperial Staff", LivingGear.Kind.WEAPON, 5, "BLUNT", true, true, false, 274, 193, 0, 0, 48800000L);
		final LivingGear.Fit oneHandNuker = new LivingGear.Fit("MAGIC", Set.of(), true, true, 1);
		check("a nuker rolls a two-handed caster weapon or a one-handed one with a shield, always the same for the bot (FPC-585)", nukerHands.equals(Set.of(1, 2)) && nukerShield);
		check("a one-handed nuker wears the Arcana Mace and not the Imperial Staff (FPC-585)", LivingGear.fits(arcanaMace, oneHandNuker) && !LivingGear.fits(imperialStaff, oneHandNuker) && LivingGear.fits(imperialStaff, fits.fit(94)) && !LivingGear.fits(arcanaMace, fits.fit(94)));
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

	static void testClassChange() throws Exception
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
		long now = LivingTravelTest.runUntil(bot, 0L, context, events, b -> ColdLife.CLASS_MASTER.equals(b.getActivity()));
		check("after its errands it walks to the class master", ColdLife.CLASS_MASTER.equals(bot.getActivity()) && (bot.getLeg().to().y() == 300));
		now = LivingTravelTest.runUntil(bot, now, context, events, b -> !ColdLife.CLASS_MASTER.equals(b.getActivity()));
		check("takes the quest and goes hunting for it", (bot.getQuest().stage() == ClassPath.Stage.HUNT) && (bot.getQuest().endAt() == now + 600_000L) && ColdLife.TO_ZONE.equals(bot.getActivity()) && events.stream().anyMatch(e -> e.text().contains("Hunts for it for about 10 min")));
		check("still in its old class meanwhile", bot.getClassId() == 18);
		now = LivingTravelTest.runUntil(bot, now, context, events, b -> (b.getQuest().stage() == ClassPath.Stage.RETURN));
		check("the quest hunt ends on time", (now >= bot.getQuest().endAt()) && events.stream().anyMatch(e -> e.text().startsWith("Finished the quest hunt for ")));
		now = LivingTravelTest.runUntil(bot, now, context, events, b -> (b.getQuest() == null));
		check("hands it in and changes class", (bot.getClassId() == target) && events.stream().anyMatch(e -> e.text().equals("Became a " + ClassPath.name(target) + " at the class master in Alpha")));
		check("then heads back out", ColdLife.TO_ZONE.equals(bot.getActivity()));

		// Second change: the master is a gatekeeper hop away.
		final ColdBot knight = bot(40, "Near Woods", 20_000L, 10L, 2L, 5000);
		knight.setClassId(19);
		knight.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, 20, 0L));
		final List<DecisionLog.Event> log = new ArrayList<>();
		LivingTravelTest.runUntil(knight, 0L, context, log, b -> ColdLife.TO_TOWN.equals(b.getActivity()));
		check("pays the gatekeeper to the master's town", ColdLife.TO_TOWN.equals(knight.getActivity()) && "Beta".equals(knight.getTown()) && log.stream().anyMatch(e -> e.text().equals("Paid the Alpha gatekeeper 1,000 adena to go to the class master in Beta")));
		LivingTravelTest.runUntil(knight, 0L, context, log, b -> (b.getQuest().stage() == ClassPath.Stage.HUNT));
		check("and takes the quest there", (knight.getQuest().stage() == ClassPath.Stage.HUNT) && log.stream().anyMatch(e -> e.text().startsWith("Took the quest for Temple Knight from the class master in Beta")));

		// A quest length of 0 changes class on the first visit.
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		final ColdLife.Context instant = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, new long[3]);
		final ColdBot quick = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		quick.setClassId(18);
		LivingTravelTest.runUntil(quick, 0L, instant, new ArrayList<>(), b -> (b.getClassId() != 18));
		check("no quest hunt when its length is 0", (quick.getClassId() == ClassPath.next(18, quick.getId())) && (quick.getQuest() == null));
		check("the first class change hands over the 15 D coupons the scripts give", quick.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 15L);
		final ColdBot second = bot(40, "Near Woods", 20_000L, 10L, 2L, 5000);
		second.setClassId(19);
		second.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, 20, 0L));
		LivingTravelTest.runUntil(second, 0L, instant, new ArrayList<>(), b -> (b.getClassId() != 19));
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
	static void testClassChangeAtMaster() throws Exception
	{
		// module.ini ClassChangeAtMaster (FPC-683): the change happens on the first visit, no quest.
		ColdLife.setClassChangeAtMaster(true);
		try
		{
			final ColdLife.Context context = classContext();
			final ColdBot bot = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
			bot.setClassId(18);
			final int target = ClassPath.next(18, bot.getId());
			final List<DecisionLog.Event> events = new ArrayList<>();
			ColdLife.advance(bot, 0L, 0L, context, events);
			check("at master: reaching 20 still sends it to a class master", (bot.getQuest() != null) && (bot.getQuest().stage() == ClassPath.Stage.TAKE));
			long now = LivingTravelTest.runUntil(bot, 0L, context, events, b -> ColdLife.CLASS_MASTER.equals(b.getActivity()));
			now = LivingTravelTest.runUntil(bot, now, context, events, b -> !ColdLife.CLASS_MASTER.equals(b.getActivity()));
			check("at master: changes class on the first visit with no quest", (bot.getClassId() == target) && (bot.getQuest() == null) && (bot.getQuestRun() == null) && events.stream().noneMatch(e -> e.text().startsWith("Took the quest")) && events.stream().anyMatch(e -> e.text().equals("Became a " + ClassPath.name(target) + " at the class master in Alpha")));

			// No early second class quests at 36.
			final ColdBot early = bot(36, "Near Woods", 20_000L, 10L, 2L, 5000);
			early.setClassId(target);
			ColdLife.advance(early, 0L, 0L, context, new ArrayList<>());
			check("at master: a first class bot of 36 does not set out early", early.getQuest() == null);

			// A bot on its quests when the switch goes on: below the level it stops them, with the level it goes to the master.
			final ColdBot below = bot(38, "Near Woods", 20_000L, 10L, 2L, 5000);
			below.setClassId(target);
			below.setQuest(new ClassPath.Quest(ClassPath.Stage.HUNT, ClassPath.next(target, below.getId()), Long.MAX_VALUE));
			ColdLife.advance(below, 0L, 0L, context, new ArrayList<>());
			check("at master: a quest under way below the level stops", below.getQuest() == null);
			final ColdBot due = bot(40, "Near Woods", 20_000L, 10L, 2L, 5000);
			due.setClassId(target);
			final int second = ClassPath.next(target, due.getId());
			due.setQuest(new ClassPath.Quest(ClassPath.Stage.HUNT, second, Long.MAX_VALUE));
			final List<DecisionLog.Event> dueLog = new ArrayList<>();
			now = LivingTravelTest.runUntil(due, 0L, context, dueLog, b -> (b.getQuest() == null));
			check("at master: a quest under way at the level ends at the master with the change", (due.getClassId() == second) && dueLog.stream().anyMatch(e -> e.text().startsWith("Class changes at the master are on: stops its quests")));
		}
		finally
		{
			ColdLife.setClassChangeAtMaster(false);
		}
	}

	static void testClassTripSafety() throws Exception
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
		LivingTravelTest.runUntil(short1, 0L, context, shortLog, b -> (b.getQuest().stage() == ClassPath.Stage.HUNT));
		check("it cannot cover the whole trip, so it does not start paying for it", shortLog.stream().noneMatch(e -> e.text().startsWith("Paid the Dead gatekeeper")));
		check("it runs to the master and takes the quest", shortLog.stream().anyMatch(e -> e.text().contains("so runs to the class master in Far")) && (short1.getQuest().stage() == ClassPath.Stage.HUNT));

		// Enough for the trip with money over: the potions are bought first, and the trip is still paid.
		final ColdBot rich = bot(45, "Dead Hills", 20_000L, 0L, 2L, 6000);
		rich.setClassId(19);
		rich.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, 20, 0L));
		final List<DecisionLog.Event> richLog = new ArrayList<>();
		LivingTravelTest.runUntil(rich, 0L, context, richLog, b -> (b.getQuest().stage() == ClassPath.Stage.HUNT));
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
		LivingTravelTest.runUntil(returning, 1L, classes, returningLog, b -> ColdLife.CLASS_MASTER.equals(b.getActivity()));
		check("a bot back in town with its class change due goes to the master", (returning.getQuest() != null) && ColdLife.CLASS_MASTER.equals(returning.getActivity()) && returningLog.stream().anyMatch(e -> e.text().startsWith("Reached level 20")));

		// Zones through a chain of gatekeepers, the total known before the bot sets out.
		final ZoneCatalog chain = ZoneCatalog.parse(DEAD_END_XML.replace("</zones>", "<zone name=\"Far Plains\" minLevel=\"40\" maxLevel=\"60\"><teleport town=\"Far\" x=\"205000\" y=\"0\" z=\"0\" fee=\"100\"/><spot x=\"206000\" y=\"0\" z=\"0\"/></zone></zones>"));
		final ZoneChooser.Choice far = ZoneChooser.route(chain.zone("Far Plains"), chain.town("Dead"), chain);
		check("a zone two gatekeepers away is reached, with every fee added up", (far != null) && (far.way() == ZoneChooser.Way.HOP) && "Far".equals(far.viaTown()) && (far.fee() == 1300L));
		check("and a bot that cannot cover all of it does not pick it", ZoneChooser.choose(new ZoneChooser.Situation(50, "Elf", null, chain.town("Dead"), 1_000L, null, 8), chain, null).zone().name().equals("Dead Hills"));

		// Outleveled and broke while hunting: it walks off to a zone that fits rather than overhunt the one it outgrew.
		final ColdBot stranded = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
		LivingTravelTest.runUntil(stranded, 0L, context(0), new ArrayList<>(), b -> !"Near Woods".equals(b.getZone()) && ColdLife.HUNTING.equals(b.getActivity()));
		check("an outleveled bot with no money moves to a zone that fits", "Far Hills".equals(stranded.getZone()) || "Beyond".equals(stranded.getZone()));
	}

	static void testColdQuest() throws Exception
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

		// FPC-530: a turn that comes long after its leg ended walks every quest stop that fits, not one (3,300 bots: a turn every ~13 minutes).
		final ColdBot chained = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		chained.setClassId(18);
		chained.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, target, 0L));
		chained.setQuestRun(new ColdQuest.State(List.of(9001), 0, new HashMap<>()).encode());
		chained.setTown("Alpha");
		chained.setActivity(ColdLife.IN_TOWN);
		chained.setLeg(new TravelLeg(new Point(0, 0, 0), new Point(0, 0, 0), 0L, 1_000L));
		final List<DecisionLog.Event> chainLog = new ArrayList<>();
		ColdLife.advance(chained, 900_000L, 900_000L, context, chainLog);
		check("a late turn sets off for the quest NPC and sees it in the same turn", chainLog.stream().anyMatch(e -> e.text().startsWith("Heads to Quest Giver")) && chainLog.stream().anyMatch(e -> e.text().equals("Saw Quest Giver for the class change quest Test Quest")));
		final ColdBot onTime = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		onTime.setClassId(18);
		onTime.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, target, 0L));
		onTime.setQuestRun(new ColdQuest.State(List.of(9001), 0, new HashMap<>()).encode());
		onTime.setTown("Alpha");
		onTime.setActivity(ColdLife.IN_TOWN);
		onTime.setLeg(new TravelLeg(new Point(0, 0, 0), new Point(0, 0, 0), 0L, 1_000L));
		final List<DecisionLog.Event> onTimeLog = new ArrayList<>();
		ColdLife.advance(onTime, 1_000L, 1_000L, context, onTimeLog);
		check("a turn right at its leg's end still takes one step (the walk to the NPC is not over yet)", onTimeLog.stream().anyMatch(e -> e.text().startsWith("Heads to Quest Giver")) && onTimeLog.stream().noneMatch(e -> e.text().startsWith("Saw Quest Giver")));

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
		LivingTravelTest.runUntil(timer, 0L, context, timerLog, b -> (b.getQuest().stage() == ClassPath.Stage.HUNT));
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

		// Once the script's spawn is known (quest_script_spawns.tsv) the live character plays that hunt: it is not forced cold, the walker unchanged.
		final java.nio.file.Path spawnTable = java.nio.file.Files.createTempFile("quest_script_spawns", ".tsv");
		java.nio.file.Files.writeString(spawnTable, "quest\ttask\tmonster\tx\ty\tz\tdespawn_ms\n9006\t1\t20120\t0\t0\t0\t120000\n");
		ColdLife.setScriptSpawns(org.l2jmobius.gameserver.livingpop.QuestScriptSpawns.load(spawnTable));
		check("a hunt whose script spawn is known is played live, not cold", !ColdLife.staysCold(spawner, context) && (ColdLife.liveHunt(spawner, context) != null) && (ColdLife.liveHunt(spawner, context).spawns().get(0).despawnMs() == 120000L) && (ColdLife.liveHunt(walker, context) == null));
		spawner.setParty(77L, 0L);
		check("a party member on an H hunt is still played live (the party fights the spawn)", !ColdLife.staysCold(spawner, context) && (ColdLife.liveHunt(spawner, context) != null));
		spawner.setParty(0L, 0L);
		ColdLife.setScriptSpawns(null);
		java.nio.file.Files.delete(spawnTable);
		check("without the table it stays cold again", ColdLife.staysCold(spawner, context) && (ColdLife.liveHunt(spawner, context) == null));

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
		// FPC-532: the second class quests open at their scripts' levels and are taken in doses.
		check("the Trials open at 36, the Testimonies at 38, the Tests at 39, other quests have no gate", (ColdLife.classQuestLevel(211) == 36) && (ColdLife.classQuestLevel(216) == 36) && (ColdLife.classQuestLevel(217) == 38) && (ColdLife.classQuestLevel(222) == 39) && (ColdLife.classQuestLevel(233) == 39) && (ColdLife.classQuestLevel(401) == 0));
		check("a Warrior takes the Gladiator quests at 36, not at 35; a Human Fighter still waits for 20", !ColdLife.classQuestsOpen(1, 35, 2, actual) && ColdLife.classQuestsOpen(1, 36, 2, actual) && !ColdLife.classQuestsOpen(0, 19, 1, actual) && ColdLife.classQuestsOpen(0, 20, 1, actual));
		final ColdBot dosed = bot(37, "Near Woods", 20_000L, 10L, 2L, 5000);
		dosed.setClassId(1);
		dosed.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, 2, 0L));
		dosed.setQuestRun(new ColdQuest.State(List.of(217, 222), 0, new HashMap<>(Map.of(2627, 1))).encode());
		final boolean waitsAt37 = ColdLife.classQuestWaits(dosed, actual);
		dosed.setLevel(38);
		final boolean waitsAt38 = ColdLife.classQuestWaits(dosed, actual);
		dosed.setQuestRun(new ColdQuest.State(List.of(217, 222), 1, new HashMap<>()).encode());
		dosed.setLevel(37);
		check("Testimony of Trust waits for level 38 before it starts, and a quest under way is never held back", waitsAt37 && !waitsAt38 && !ColdLife.classQuestWaits(dosed, actual));
		dosed.setQuest(new ClassPath.Quest(ClassPath.Stage.RETURN, 2, 0L));
		dosed.setLevel(39);
		final boolean changeAt39 = ColdLife.changeWaits(dosed, dosed.getQuest());
		dosed.setLevel(40);
		check("with its quests done at 39 it changes class only at 40", changeAt39 && !ColdLife.changeWaits(dosed, dosed.getQuest()));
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
		// FPC-583: the Trial of the Pilgrim's Black Willows stand 14,000 from the nearest zone, which lists none of them: the hunt is walked out to, at their spawns.
		final ColdQuest.Plan pilgrim = actual.plan(215);
		int willows = -1;
		for (int i = 0; (pilgrim != null) && (i < pilgrim.tasks().size()); i++)
		{
			if (pilgrim.tasks().get(i).hunt() && (pilgrim.tasks().get(i).ground() != null) && pilgrim.tasks().get(i).ground().counts().containsKey(27118))
			{
				willows = i;
			}
		}
		check("the Pilgrim's Black Willow hunt is found", willows >= 0);
		if (willows >= 0)
		{
			final ColdQuest.Task willowHunt = pilgrim.tasks().get(willows);
			final ZoneCatalog.Zone neutral = ColdQuest.zoneOf(shipped, willowHunt.ground());
			check("the Black Willow hunt is walked, not drawn", !ColdLife.questOnSpot(willowHunt, shipped));
			final ColdBot elder = bot(38, neutral.name(), 20_000L, 10L, 2L, 5000);
			elder.setClassId(29);
			elder.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, 30, 0L));
			elder.setQuestRun(new ColdQuest.State(List.of(215), willows, new HashMap<>()).encode());
			final ZoneCatalog.Point willowHome = ColdLife.questHome(elder, neutral, actual, shipped);
			final ZoneCatalog.Point willowAt = willowHunt.ground().at();
			check("a Pilgrim bot hunts at the Black Willows' spawn, not at " + neutral.name() + "'s spot (" + willowHome + ")", (willowHome != null) && (willowHome.distance(willowAt) < 1.0) && neutral.spots().stream().allMatch(spot -> spot.distance(willowAt) > 3000));
			check("and still at the area's spot nearest the bandits for the Rogue, whose area reaches them", (questHome != null) && camp.spots().contains(questHome));
			// FPC-586: a dry spell in the zone of its walked quest hunt does not send it away; the same spell elsewhere does.
			final ColdLife.Context questWorld = new ColdLife.Context(shipped, supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 100_000L, null, null, null, null, null, null, actual);
			final List<DecisionLog.Event> questDry = new ArrayList<>();
			final org.l2jmobius.gameserver.livingpop.ZoneYield sharedYield = ColdLife.zoneYield();
			final ZoneCatalog.Zone otherZone = shipped.zones().stream().filter(z -> !z.isStarter() && !z.name().equals(neutral.name())).findFirst().orElse(null);
			final double questZoneBefore = sharedYield.minutes(neutral.name(), 1_000L);
			final double otherZoneBefore = sharedYield.minutes(otherZone.name(), 2_000L);
			final boolean leftQuestZone = ColdLife.zoneHunted(elder, neutral, 0, 40L * 60_000L, 1_000L, questWorld, questDry);
			final double questZoneAfter = sharedYield.minutes(neutral.name(), 1_000L);
			final boolean leftOther = ColdLife.zoneHunted(elder, otherZone, 0, 40L * 60_000L, 2_000L, questWorld, questDry);
			check("FPC-625: its quest wait adds nothing to the shared record of " + neutral.name() + ", while the same hunt in another zone counts", (Math.abs(questZoneAfter - questZoneBefore) < 0.001) && ((sharedYield.minutes(otherZone.name(), 2_000L) - otherZoneBefore) > 39.0));
			check("a bot on its Black Willow hunt keeps to Neutral Zone Area 4 through a dry spell, but leaves another dry zone", !leftQuestZone && !elder.getRisk().avoids(neutral.name(), 3_000L) && leftOther);
		}
		// FPC-586: the Trial of the Scholar's Shackle (level 45) is too strong for a level 37 bot whatever its zone's level: the hunt is drawn where it hunts.
		final ColdQuest.Plan scholar = actual.plan(214);
		ColdQuest.Task shackles = null;
		for (int i = 0; (scholar != null) && (i < scholar.tasks().size()); i++)
		{
			if (scholar.tasks().get(i).hunt() && (scholar.tasks().get(i).ground() != null) && scholar.tasks().get(i).ground().counts().containsKey(20235))
			{
				shackles = scholar.tasks().get(i);
			}
		}
		check("the Scholar's Shackle hunt is found", shackles != null);
		check("with no monster levels known, no quest hunt is too strong", !ColdLife.questTooStrong(37, shackles));
		ColdLife.setMonsterLevels(id -> (id == 20235) ? 45 : 30);
		try
		{
			final ColdBot scholarBot = bot(37, "Near Woods", 20_000L, 10L, 2L, 5000);
			check("a level 45 Shackle is too strong for a level 37 bot, not for a level 40 one", ColdLife.questTooStrong(37, shackles) && !ColdLife.questTooStrong(40, shackles));
			check("so a level 37 bot's Shackle hunt is drawn", ColdLife.questDrawn(scholarBot, shackles, shipped));
			check("the Pilgrim's Black Willow hunt (level 30 here) is not", (willows < 0) || !ColdLife.questTooStrong(38, pilgrim.tasks().get(willows)));
		}
		finally
		{
			ColdLife.setMonsterLevels(null);
		}
		// FPC-601: the Elven Oracle's lizardmen (27032 to 27035) only come from the quest script; walking to their point found none for three hours.
		final ColdQuest.Plan oracle = actual.plan(409);
		ColdQuest.Task lizards = null;
		for (int i = 0; (oracle != null) && (i < oracle.tasks().size()); i++)
		{
			if (oracle.tasks().get(i).hunt() && (oracle.tasks().get(i).ground() != null) && oracle.tasks().get(i).ground().counts().containsKey(27032))
			{
				lizards = oracle.tasks().get(i);
			}
		}
		// FPC-722: bots on one quest hunt spread over the areas that list its monsters, each bot always to the same one.
		final ColdQuest.Plan duty = actual.plan(212);
		ColdQuest.Task leto = null;
		for (int i = 0; (duty != null) && (i < duty.tasks().size()); i++)
		{
			if (duty.tasks().get(i).hunt() && (duty.tasks().get(i).ground() != null) && duty.tasks().get(i).ground().counts().containsKey(20578))
			{
				leto = duty.tasks().get(i);
			}
		}
		check("the Trial of Duty's Leto Lizardman hunt is found", leto != null);
		if (leto != null)
		{
			final String most = ColdQuest.zoneOf(shipped, leto.ground()).name();
			final java.util.Map<String, Integer> spread = new java.util.HashMap<>();
			boolean same = true;
			for (long id = 1; id <= 1000; id++)
			{
				final String zone = ColdQuest.zoneOf(shipped, leto.ground(), id).name();
				spread.merge(zone, 1, Integer::sum);
				same &= zone.equals(ColdQuest.zoneOf(shipped, leto.ground(), id).name());
			}
			check("without a bot, the area listing the most (" + most + ")", most.startsWith("Plains of the Lizardmen"));
			check("1000 bots spread over the plains' areas " + spread, spread.size() >= 3);
			check("the area listing the most takes no more than its share", spread.getOrDefault(most, 0) < 800);
			check("each bot always gets the same area", same);
		}
		check("the Elven Oracle's lizardmen hunt is found", lizards != null);
		if (lizards != null)
		{
			check("with every monster spawned, the lizardmen hunt is walked as the zone map says", !ColdLife.questOnSpot(lizards, shipped) || (ColdQuest.zoneOf(shipped, lizards.ground()) == null));
			ColdLife.setSpawnedMonsters(id -> (id < 27032) || (id > 27035));
			try
			{
				check("with the lizardmen spawned only by the script, their hunt is drawn where the bot hunts", ColdLife.questOnSpot(lizards, shipped) && ColdLife.questDrawn(bot(20, "Near Woods", 20_000L, 10L, 2L, 5000), lizards, shipped));
			}
			finally
			{
				ColdLife.setSpawnedMonsters(null);
			}
		}
		check("the 28 quests the generator marks run are all walked", (actual.planned().size() == 28) && actual.planned().containsAll(Set.of(401, 402, 211, 212, 217, 218, 222, 228)));
		check("a first class change on the runner has no timer reason, one on a quest it leaves has", (actual.timerReason(0, 1) == null) && actual.timerReason(44, 45).startsWith("Q414: shortcut: drop chance depends on the items held") && actual.timerReason(53, 54).startsWith("Q417: shortcut:"));
		final ColdQuest.Plan warrior = actual.plan(401);
		final ColdQuest.Task hunt = warrior.tasks().get(2);
		check("Path to a Warrior is Auron, Simplon, 10 drops at 0.4, back to Simplon, Auron, 20 more with item 1142 held, then Auron's reward", (warrior.tasks().size() == 7) && (warrior.tasks().get(0).npc() == 30010) && (warrior.tasks().get(1).npc() == 30253) && hunt.hunt() && (hunt.hunts().get(0).chance() == 0.4) && (hunt.hunts().get(0).need() == 10) && (warrior.tasks().get(5).hunts().get(0).equip().equals(Set.of(1142))) && (warrior.tasks().get(6).reward().equals(Map.of(1145, 1))) && (warrior.tasks().get(6).exp() == 3200L) && (warrior.tasks().get(6).sp() == 1500L));
		check("a quest hunt's ground holds its monsters at the spawn counts the datapack has", hunt.ground().counts().size() == 2);
		check("the sagas stay on the timer for their Halisha mark chain", actual.plan(70) == null);
	}

	/** Pet quests on the quest runner: each bot picks a wolf (Q419) or a hatchling (Q420) once, walks the quest when it has the level, and gets the pet's item. */
	static void testPetQuest() throws Exception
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

	static void testPetQuestBody() throws Exception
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
		LivingTravelTest.runUntil(hot, 0L, context, hotLog, b -> ColdLife.PET_DONE.equals(b.getPetRun()));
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
		LivingTravelTest.runUntil(grown, 0L, striderContext, striderLog, b -> ColdLife.PET_DONE.equals(b.getPetRun()) && b.questDone(421));
		final List<String> striderTexts = striderLog.stream().map(DecisionLog.Event::text).toList();
		check("the Star flute (3501) became the Dragon Bugle of Star (4423) with the pet's level and experience kept, and the log says so", (grown.getItems().carried().getOrDefault(4423, 0L) == 1L) && (grown.getItems().carried().getOrDefault(3501, 0L) == 0L) && "55:1234567".equals(grown.getPet()) && striderTexts.contains("Finished Little Wing's Big Adventure: the hatchling became a Star Strider"));
		check("the finished bot does not take Q421 again, and the bugle calls no fighting pet", !ColdLife.wantsStrider(grown) && !ColdLife.PET_ITEMS.contains(4423) && ColdLife.PET_KEPT.contains(4423));
		final ColdBot stored = bot(45, "Near Woods", 20_000L, 10L, 2L, 5000);
		stored.setId(hatchId);
		stored.setPetRun(ColdLife.PET_DONE);
		stored.setPet("55:9");
		stored.setItems(BotItems.decode(null, "3500:1")); // a town visit put its kept flute in the warehouse
		final boolean startsFromWarehouse = ColdLife.wantsStrider(stored);
		LivingTravelTest.runUntil(stored, 0L, striderContext, new ArrayList<>(), b -> b.questDone(421));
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
		LivingTravelTest.runUntil(hotGrown, 0L, striderContext, new ArrayList<>(), b ->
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
		LivingTravelTest.runUntil(baby, 60_000L, context, new ArrayList<>(), b -> ColdLife.PET_DONE.equals(b.getPetRun()));
		check("a baby pet bot at 26 walks the quest and ends with the Baby Buffalo Panpipe", (baby.getItems().carried().getOrDefault(6648, 0L) == 1L) && ColdLife.PET_DONE.equals(baby.getPetRun()));
		ColdLife.setPetQuestChance(7);
		ColdLife.setBabyPetShare(25);
		check("the shipped pet table walks Get a Pet for the five races, Little Wing, its Big Adventure and the three baby pets (Q421, Mimyu takes the flute)", actual.planned().containsAll(Set.of(41900, 41901, 41902, 41903, 41904, 420, 421)) && actual.planned().containsAll(Set.of(4201, 4301, 4401)) && (actual.planned().size() == classPlans + 10) && (actual.plan(421).tasks().size() == 6) && (actual.plan(421).tasks().get(5).reward().equals(Map.of(4422, 1))) && (actual.plan(41900).tasks().size() == 7) && (actual.plan(420).tasks().size() == 11) && (actual.cost(420, 3) > 0L));
	}

	static void testNoblessePath() throws Exception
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
		check("on its subclass its main class is still known (the live character's base class)", (bot.getMainClass() == 88) && (bot.getSubClass() == 52));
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
		check("a bot on its subclass may go live (its character gets the subclass)", path.switchClass() && !ColdLife.staysCold(path, context) && path.switchClass() && !path.isOnSub());
		final ColdBot early = bot(74, "Near Woods", 50_000_000L, 10L, 2L, 5000);
		early.setClassId(88);
		final ColdBot pilot = bot(76, "Near Woods", 50_000_000L, 10L, 2L, 5000);
		pilot.setClassId(88);
		pilot.setHotLock(true);
		ColdLife.setClassLocked(id -> id == pilot.getId());
		check("a real player's character the autopilot drives never walks the noblesse path", !ColdLife.noblessePath(pilot, at, context, new ArrayList<>()) && (pilot.getSideRun() == null) && !pilot.isOnSub());
		ColdLife.setClassLocked(id -> false);
		check("below 75 the path waits", !ColdLife.noblessePath(early, at, context, log) && (early.getSideRun() == null));
		// FPC-877: Fate's Whisper's raid stops (Cabrio 70, Kernon 75, Golkonda 79, Hallate 73) with the curse cap of 8: a bot past 78 used to never start it.
		ColdLife.setRaidBosses(Map.of(25035, 70, 25054, 75, 25126, 79, 25220, 73, 25325, 70), Map.of(25035, 3_600_000L, 25054, 3_600_000L, 25126, 3_600_000L, 25220, 3_600_000L, 25325, 3_600_000L), 8);
		final ColdBot high = bot(80, "Near Woods", 50_000_000L, 10L, 2L, 5000);
		high.setClassId(88);
		check("without ride-along quest bosses a level 80 bot cannot start Fate's Whisper (Cabrio 70 + 8)", !ColdLife.noblessePath(high, at, context, new ArrayList<>()) && (high.getSideRun() == null));
		ColdLife.setRaidBosses(Map.of(25035, 70, 25054, 75, 25126, 79, 25220, 73, 25325, 70), Map.of(25035, 3_600_000L, 25054, 3_600_000L, 25126, 3_600_000L, 25220, 3_600_000L, 25325, 3_600_000L), 8, Set.of(25035, 25054, 25126, 25220, 25325));
		check("with the quest bosses as ride-along a level 80 bot takes Fate's Whisper (it goes with the party without fighting)", ColdLife.noblessePath(high, at, context, new ArrayList<>()) && (high.getSideRun() != null) && high.getSideRun().startsWith(ColdLife.Q_FATE + ""));
		final ColdBot level78 = bot(78, "Near Woods", 50_000_000L, 10L, 2L, 5000);
		level78.setClassId(88);
		check("a level 78 bot still takes Fate's Whisper and fights", ColdLife.noblessePath(level78, at, context, new ArrayList<>()) && level78.getSideRun().startsWith(ColdLife.Q_FATE + ""));
		ColdLife.raidBossesLoading(); // back to the start state the rest of the test reads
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
		quick.setClanId(7);
		ColdLife.setSiegeSoon(clan -> clan == 7);
		quick.setHotLock(true); // live: it changes class in front of a village master, never in the street
		quick.setTown("Alpha");
		check("a live bot walks to a village master before it switches", !ColdLife.noblessePath(quick, at + 5L, context, log, true) && quick.isOnSub() && ColdLife.VILLAGE_MASTER.equals(quick.getActivity()));
		ColdLife.advance(quick, quick.getLeg().endAt(), 0L, context, log);
		check("and switches there", !quick.isOnSub() && !ColdLife.VILLAGE_MASTER.equals(quick.getActivity()));
		quick.setHotLock(false);
		ColdLife.setSiegeSoon(null);
		quick.setClanId(0);
		quick.switchClass();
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

	/**
	 * Main's gear paths with an enchanted bot: a +N piece is not swapped for a +0 copy of itself or for a +0 piece that only beats it at +0, by
	 * the drops it puts on (wearDrops), the wish it saves for (coveredWish, through clanWish without gear rules) or the shopping list (basket).
	 */
	private static void testEnchantedGearPaths(Map<Integer, LivingGear.Piece> pieces) throws Exception
	{
		pieces.put(806, new LivingGear.Piece(806, "Plate of D", LivingGear.Kind.CHEST, 1, "HEAVY", false, false, false, 0, 0, 70, 0, 8000L)); // 17% over the +0 chest, under its +6
		pieces.put(808, new LivingGear.Piece(808, "Edge of D", LivingGear.Kind.WEAPON, 1, "SWORD", false, false, false, 116, 50, 0, 0, 10_000L)); // 16% over the +0 sword, under its +6
		final List<LivingGear.Offer> offers = List.of(new LivingGear.Offer(pieces.get(800), 10_000L, true), new LivingGear.Offer(pieces.get(801), 8000L, true), new LivingGear.Offer(pieces.get(806), 9000L, true), new LivingGear.Offer(pieces.get(808), 11_000L, true));
		final ColdLife.GearShop shop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return pieces::get;
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return WARRIOR;
			}

			@Override
			public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
			{
				return offers;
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
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		final ColdLife.Context context = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(3), null, level -> 0L, null, null, shop, null, null, storageContext(10, null).storage());
		final ColdBot plus = bot(25, "Near Woods", 1_000_000L, 10L, 2L, 5000);
		plus.setGear("weapon:800,chest:801");
		plus.setEnchants(Map.of(800, 6, 801, 6));
		final ColdBot plain = bot(25, "Near Woods", 1_000_000L, 10L, 2L, 5000);
		plain.setGear("weapon:800,chest:801");

		// wearDrops (findDrops): a +0 copy and the +0 pieces that only beat it at +0 stay in the bag.
		final List<Integer> drops = List.of(800, 801, 806, 808);
		ColdLife.findDrops(plus, drops, context, new ArrayList<>());
		ColdLife.findDrops(plain, drops, context, new ArrayList<>());
		check("wearDrops: a +6 sword and chest are not swapped for +0 copies or the +0 pieces that beat them only at +0", "weapon:800,chest:801".equals(plus.getGear()) && (plus.getEnchant(800) == 6) && (plus.getEnchant(801) == 6));
		check("wearDrops: (the same drops upgrade a +0 bot)", plain.getGear().contains("808") && plain.getGear().contains("806"));

		// coveredWish (clanWish without gear rules) and the shopping list.
		final ColdBot wisher = bot(25, "Near Woods", 1_000_000L, 10L, 2L, 5000);
		wisher.setGear("weapon:800,chest:801");
		wisher.setEnchants(Map.of(800, 6, 801, 6));
		final ColdBot plainWisher = bot(25, "Near Woods", 1_000_000L, 10L, 2L, 5000);
		plainWisher.setGear("weapon:800,chest:801");
		final LivingGear.Change wish = ColdLife.clanWish(wisher, context);
		check("coveredWish: a +6 bot wishes for no +0 copy or piece that loses to its +6", (wish == null) || ((wish.piece().itemId() != 800) && (wish.piece().itemId() != 801) && (wish.piece().itemId() != 806) && (wish.piece().itemId() != 808)));
		final LivingGear.Change plainWish = ColdLife.clanWish(plainWisher, context);
		check("coveredWish: (a +0 bot wishes for one of them)", (plainWish != null) && ((plainWish.piece().itemId() == 806) || (plainWish.piece().itemId() == 808)));
		final GearRules.Wearer heavy = new GearRules.Wearer(GearRules.Role.HEAVY, false);
		final GearRules.Resale resale = id -> pieces.get(id).sellPrice();
		final List<LivingGear.Change> basket = GearRules.basket(LivingGear.decode(wisher.getGear()), WARRIOR, heavy, 25, 1_000_000L, offers, ColdLife.withEnchants(wisher, pieces::get), Set.of(), GearRules.Params.defaults(), GearRules.NO_TABLE, resale);
		check("basket: a +6 bot buys no +0 copy or piece that loses to its +6", basket.isEmpty());
		final List<LivingGear.Change> plainBasket = GearRules.basket(LivingGear.decode(plainWisher.getGear()), WARRIOR, heavy, 25, 1_000_000L, offers, ColdLife.withEnchants(plainWisher, pieces::get), Set.of(), GearRules.Params.defaults(), GearRules.NO_TABLE, resale);
		check("basket: (a +0 bot buys them)", plainBasket.stream().anyMatch(c -> c.piece().itemId() == 806) && plainBasket.stream().anyMatch(c -> c.piece().itemId() == 808));

		// A cross-type chest the armor table ranks no higher than the worn +6 chest is not put on or bought.
		final GearRules.Armor table = GearRules.table(List.of("HEAVY D 801 100 100", "HEAVY D 805 90 50"), chest -> Set.of());
		pieces.put(805, new LivingGear.Piece(805, "Leather of D", LivingGear.Kind.CHEST, 1, "LIGHT", false, false, false, 0, 0, 70, 0, 8000L));
		final Map<LivingGear.Slot, Integer> worn = LivingGear.decode(wisher.getGear());
		check("cross-type: a lower-ranked +0 light chest is not allowed over the +6 heavy one", !GearRules.chestAllowed(worn, pieces.get(805), heavy, 25, GearRules.Params.defaults(), table));
		check("cross-type: nor bought", GearRules.basket(new java.util.EnumMap<>(worn), WARRIOR, heavy, 25, 1_000_000L, List.of(new LivingGear.Offer(pieces.get(805), 9000L, true)), ColdLife.withEnchants(wisher, pieces::get), Set.of(), GearRules.Params.defaults(), table, resale).isEmpty());
	}

	/** FPC-484: a piece taken off keeps its enchant and augmentation in the bag and the warehouse, and has them again when put back on. */
	private static void testSparePieces()
	{
		final BotSpares list = new BotSpares();
		list.add(new BotSpares.Spare(800, 0, 0));
		check("spares: a plain +0 copy is not listed", list.isEmpty());
		list.add(new BotSpares.Spare(800, 2, 0));
		list.add(new BotSpares.Spare(800, 5, 0));
		list.add(new BotSpares.Spare(801, 0, 1234));
		check("spares: the best copy is taken first", (list.take(800).enchant() == 5) && (list.of(800).size() == 1) && (list.bestEnchant(800) == 2));
		list.add(new BotSpares.Spare(800, 7, 0));
		final List<BotSpares.Spare> dropped = list.prune(Map.of(800, 1L));
		check("spares: of an item only as many copies as it holds stay, the best; one it no longer holds goes", (list.of(800).size() == 1) && (list.bestEnchant(800) == 7) && list.of(801).isEmpty() && (dropped.size() == 2) && (dropped.get(0).enchant() == 0));
		list.add(new BotSpares.Spare(800, 3, 0));
		check("spares: a save writes only the copies it holds, and leaves the list as it is", "800:7:0".equals(list.encode(Map.of(800, 1L))) && (list.of(800).size() == 2));
		final BotSpares read = new BotSpares();
		read.decode(list.encode(null) + ";bad;9:x:1");
		check("spares: read back, a damaged entry dropped", (read.all().size() == 2) && (read.bestEnchant(800) == 7));
		final List<BotSpares.Spare> gone = list.release(800, 1L);
		check("spares: an item that leaves takes the plainest special copy with it", (gone.size() == 1) && (gone.get(0).enchant() == 3) && (list.bestEnchant(800) == 7));

		// A +5 augmented sword is taken off into the bag for another sword, then put back on.
		final ColdBot bot = new ColdBot();
		bot.setGear("weapon:800,chest:801");
		bot.setEnchant(800, 5);
		bot.setEnchant(801, 4);
		bot.setAugment(800, 4242);
		bot.getItems().takeIn(800, 1L);
		bot.setGear("weapon:900,chest:801");
		check("a sword taken off into the bag keeps its +5 and augmentation as a spare", (bot.getEnchant(800) == 0) && (bot.getAugWeapon() == 0) && bot.getSpares().of(800).equals(List.of(new BotSpares.Spare(800, 5, 4242))));
		final ColdBot saved = new ColdBot();
		saved.setStatsJson(bot.getStatsJson());
		saved.setGear(bot.getGear());
		saved.setItems(bot.getItems());
		check("the spare survives a save", saved.getSpares().of(800).equals(List.of(new BotSpares.Spare(800, 5, 4242))) && (saved.getEnchant(801) == 4));
		saved.getItems().remove(800, 1L);
		saved.getItems().takeIn(900, 1L);
		saved.setGear("weapon:800,chest:801");
		check("put back on, the sword is +5 and augmented again", (saved.getEnchant(800) == 5) && (saved.getAugWeapon() == 800) && (saved.getAugId() == 4242) && saved.getSpares().isEmpty() && (saved.getEnchant(801) == 4));

		// A piece taken off and sold (not in the bag) goes with its enchant.
		saved.setGear("weapon:800");
		check("a chest taken off and not kept leaves no spare", saved.getSpares().isEmpty() && (saved.getEnchant(801) == 0));

		// The blacksmith gives the new weapon the old one's enchant before it is put on: no spare is taken for it.
		final ColdBot smith = new ColdBot();
		smith.setGear("weapon:700");
		smith.getItems().takeIn(710, 1L);
		smith.getSpares().add(new BotSpares.Spare(710, 2, 0));
		smith.setEnchant(710, 6);
		smith.getItems().remove(710, 1L);
		smith.setGear("weapon:710");
		check("a piece given an enchant before it is put on keeps that one", (smith.getEnchant(710) == 6));

		// A live character's gear read back moves no spare: its pieces carry their own.
		final ColdBot live = new ColdBot();
		live.setGear("weapon:800");
		live.getItems().takeIn(900, 1L);
		live.getSpares().add(new BotSpares.Spare(900, 4, 0));
		live.setGear("weapon:900", false);
		check("live gear read back takes no spare", (live.getEnchant(900) == 0) && (live.getSpares().bestEnchant(900) == 4));
		live.takeSpares(List.of(new BotSpares.Spare(800, 3, 0), new BotSpares.Spare(950, 9, 0)));
		check("live pieces that reached the bag keep their state, those that did not fit are dropped", live.getSpares().of(950).isEmpty() && live.getSpares().of(800).isEmpty());
		live.getItems().takeIn(800, 1L);
		live.takeSpares(List.of(new BotSpares.Spare(800, 3, 0)));
		check("a live piece in the bag keeps its +3", live.getSpares().bestEnchant(800) == 3);
	}

	private static void testBotEnchanting() throws Exception
	{
		// The stock bonuses (FuncEnchant) and odds (EnchantItemGroups.xml).
		check("weapon P.Atk per level: D 2, C/B 3 (two-handed 4, bow 6), A 4, S 5; double past +3", (Enchanting.pAtkBonus(1, false, false, 3) == 6) && (Enchanting.pAtkBonus(1, true, true, 4) == 20) && (Enchanting.pAtkBonus(3, false, false, 5) == 21) && (Enchanting.pAtkBonus(2, true, false, 3) == 12) && (Enchanting.pAtkBonus(4, false, false, 4) == 20) && (Enchanting.pAtkBonus(5, true, true, 3) == 30));
		check("weapon M.Atk per level: D 2, C to A 3, S 4; double past +3", (Enchanting.mAtkBonus(1, 4) == 10) && (Enchanting.mAtkBonus(4, 3) == 9) && (Enchanting.mAtkBonus(5, 5) == 28));
		check("armor and jewelry: 1 a level, 3 past +3", (Enchanting.defBonus(3) == 3) && (Enchanting.defBonus(6) == 12) && (Enchanting.defBonus(0) == 0));
		check("sure to +3 (+4 full body), then 66%, none from +16", (Enchanting.chance(2, false) == 1.0) && (Enchanting.chance(3, false) == 0.66) && (Enchanting.chance(3, true) == 1.0) && (Enchanting.chance(15, false) == 0.66) && (Enchanting.chance(16, false) == 0.0));
		check("scroll table: EWD, blessed EAS", (Enchanting.scroll(955).grade() == 1) && Enchanting.scroll(955).weapon() && !Enchanting.scroll(955).blessed() && (Enchanting.scroll(6578).grade() == 5) && !Enchanting.scroll(6578).weapon() && Enchanting.scroll(6578).blessed() && (Enchanting.scroll(57) == null));
		int gamblers = 0;
		long calm = -1L;
		long bold = -1L;
		for (long id = 1L; id <= 1000L; id++)
		{
			final boolean g = Enchanting.gambler(id);
			gamblers += g ? 1 : 0;
			calm = ((calm < 0L) && !g) ? id : calm;
			bold = ((bold < 0L) && g) ? id : bold;
		}
		check("about one bot in twenty gambles", (gamblers > 25) && (gamblers < 80));

		// A D sword and a D chest; scrolls in the bag.
		final Map<Integer, LivingGear.Piece> pieces = new HashMap<>();
		pieces.put(800, new LivingGear.Piece(800, "Sword of D", LivingGear.Kind.WEAPON, 1, "SWORD", false, false, false, 100, 50, 0, 0, 10_000L));
		pieces.put(801, new LivingGear.Piece(801, "Chest of D", LivingGear.Kind.CHEST, 1, "HEAVY", false, false, false, 0, 0, 60, 0, 8000L));
		pieces.put(802, new LivingGear.Piece(802, "Ring of D", LivingGear.Kind.RING, 1, "NONE", false, false, false, 0, 0, 0, 20, 2000L));
		final ColdLife.GearShop shop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return pieces::get;
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return WARRIOR;
			}

			@Override
			public List<LivingGear.Offer> offers(ZoneCatalog.Town town)
			{
				return "Alpha".equals(town.name()) ? List.of(new LivingGear.Offer(pieces.get(800), 10_000L, true)) : List.of(); // the Sword of D on sale in Alpha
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
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		final ColdLife.Context context = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(3), null, level -> 0L, null, null, shop);
		// Scrolls bought from the trader: only with nothing else to save for, and all a piece takes to its safe level at once.
		{
			final ColdLife.Storage plain = storageContext(20, null).storage();
			final long[] stock = {3L};
			final ColdLife.Storage trader = new ColdLife.Storage()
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
				public long stocked(String town, int itemId)
				{
					return (itemId == 955) ? stock[0] : 0L;
				}

				@Override
				public long traderSellPrice(int itemId)
				{
					return (itemId == 955) ? 50_000L : 0L;
				}

				@Override
				public int buyFromTrader(ColdBot bot, String town, List<Integer> itemIds, long maxPrice)
				{
					if ((stock[0] <= 0L) || (bot.getAdena() < 50_000L))
					{
						return 0;
					}
					stock[0]--;
					bot.setAdena(bot.getAdena() - 50_000L);
					bot.getItems().takeIn(955, 1L);
					return 955;
				}
			};
			final ColdLife.Context buying = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(3), null, level -> 0L, null, null, shop, null, null, trader);
			final ZoneCatalog.Town alpha = buying.catalog().town("Alpha");
			final ColdBot buyer = bot(25, "Near Woods", 10_000_000L, 10L, 2L, 5000);
			buyer.setGear("weapon:800");
			buyer.getItems().takeIn(955, 1L);
			stock[0] = 1L;
			ColdLife.buyScrolls(buyer, alpha, buying, new ArrayList<>());
			check("it buys none when the trader cannot sell all it lacks for +3", (buyer.getItems().held().getOrDefault(955, 0L) == 1L) && (stock[0] == 1L));
			stock[0] = 3L;
			ColdLife.buyScrolls(buyer, alpha, buying, new ArrayList<>());
			check("with nothing else to save for it buys the two it lacks for +3 at once", (buyer.getItems().held().getOrDefault(955, 0L) == 3L) && (stock[0] == 1L) && (buyer.getAdena() == (10_000_000L - 100_000L)));
		}
		final ColdBot careful = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
		careful.setId(calm);
		careful.setGear("weapon:800,chest:801,ring1:802,ring2:802");
		careful.getItems().takeIn(955, 5L);
		careful.getItems().takeIn(956, 5L);
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.enchantGear(careful, context, log);
		check("a careful bot takes its weapon and armor to the safe +3 and keeps the rest", (careful.getEnchant(800) == 3) && (careful.getEnchant(801) == 3) && (careful.getItems().held().getOrDefault(955, 0L) == 2L));
		check("of two of one ring one copy takes the armor scrolls left (the least enchanted piece first)", (careful.getEnchant(802) == 2) && (careful.getItems().held().getOrDefault(956, 0L) == 0L));
		check("the enchant counts in its stats", (ColdLife.withEnchants(careful, pieces::get).piece(800).pAtk() == 106) && (ColdLife.withEnchants(careful, pieces::get).piece(801).pDef() == 63));
		final ColdBot reloaded = new ColdBot();
		reloaded.setGear(careful.getGear());
		reloaded.setStatsJson(careful.getStatsJson());
		check("enchants survive a save", (reloaded.getEnchant(800) == 3) && (reloaded.getEnchant(801) == 3));
		careful.setGear("weapon:800,ring1:802,ring2:802");
		check("a piece it no longer wears loses its enchant record", (careful.getEnchant(801) == 0) && (careful.getEnchant(800) == 3) && (careful.getEnchant(802) == 2));

		final ColdBot blessed = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
		blessed.setId(calm);
		blessed.setGear("weapon:800");
		blessed.getItems().takeIn(6575, 40L);
		ColdLife.enchantGear(blessed, context, log);
		check("blessed scrolls take it to +6 and a failure only sets it back", (blessed.getEnchant(800) == 6) && "weapon:800".equals(blessed.getGear()));

		final ColdBot poor = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
		poor.setId(bold);
		poor.setGear("weapon:800");
		poor.getItems().takeIn(955, 10L);
		ColdLife.enchantGear(poor, context, log);
		check("a gambler that could not buy the weapon again stops at +3", (poor.getEnchant(800) == 3) && (poor.getItems().held().getOrDefault(955, 0L) == 7L));

		int broke = 0;
		int reached = 0;
		for (int i = 0; i < 40; i++)
		{
			final ColdBot gambler = bot(25, "Near Woods", 1_000_000L, 10L, 2L, 5000);
			gambler.setId(bold);
			gambler.setGear("weapon:800");
			gambler.getItems().takeIn(955, 10L);
			gambler.setTown("Alpha"); // where the same sword is on sale
			ColdLife.enchantGear(gambler, context, log);
			if (gambler.getGear().contains("weapon:800"))
			{
				reached += (gambler.getEnchant(800) == 5) ? 1 : 0;
			}
			else
			{
				broke += (gambler.getEnchant(800) == 0) ? 1 : 0;
			}
		}
		check("a gambler with the same sword on sale in town goes for +5: some reach it, some break the weapon", (broke > 0) && (reached > 0) && ((broke + reached) == 40));
		final ColdBot unbacked = bot(25, "Near Woods", 1_000_000L, 10L, 2L, 5000);
		unbacked.setId(bold);
		unbacked.setGear("weapon:800");
		unbacked.getItems().takeIn(955, 10L);
		ColdLife.enchantGear(unbacked, context, log);
		check("a gambler with the money but nowhere to buy the sword again stops at +3", (unbacked.getEnchant(800) == 3) && unbacked.getGear().contains("weapon:800"));
		check("a broken weapon is logged", log.stream().anyMatch(e -> e.text().startsWith("Its Sword of D broke trying for +")));

		// Review fixes: lower-grade scrolls it still uses are kept, a drop is weighed against its +N piece, a subclass keeps the main class's enchants.
		pieces.put(803, new LivingGear.Piece(803, "Blade of D", LivingGear.Kind.WEAPON, 1, "SWORD", false, false, false, 104, 50, 0, 0, 10_000L));
		final ColdLife.Context kept = new ColdLife.Context(catalog(), supply(), travel, (level, tier) -> prices(), new HashMap<>(), new Random(3), null, level -> 0L, null, null, shop, null, null, storageContext(10, null).storage());
		final ColdBot lagging = bot(45, "Near Woods", 0L, 10L, 2L, 5000);
		lagging.setId(calm);
		lagging.setGear("weapon:800");
		lagging.getItems().takeIn(955, 2L);
		check("a C-level bot still on its D sword keeps the D weapon scrolls for it", ColdLife.keep(lagging, kept).getOrDefault(955, 0L) == 2L);
		final ColdBot pilotScrolls = bot(45, "Near Woods", 0L, 10L, 2L, 5000);
		pilotScrolls.setId(-calm); // a real player's character on autopilot: negative row id
		pilotScrolls.setGear("weapon:800");
		pilotScrolls.getItems().takeIn(955, 2L);
		check("a real player's character on autopilot keeps no enchant scrolls: they sell as on main", !ColdLife.keep(pilotScrolls, kept).containsKey(955));
		lagging.setEnchant(800, 3);
		lagging.getItems().takeIn(803, 1L);
		check("a drop that loses to its +3 sword is not kept as an upgrade", !ColdLife.keep(lagging, kept).containsKey(803));
		final ColdBot twoClass = bot(76, "Near Woods", 0L, 10L, 2L, 5000);
		twoClass.setClassId(88);
		twoClass.setGear("weapon:800");
		twoClass.setEnchant(800, 4);
		twoClass.addSubClass(52);
		twoClass.setGear("chest:801");
		twoClass.setEnchants(Map.of(801, 2));
		check("each class keeps its own enchants", (twoClass.getEnchant(801) == 2) && (twoClass.getEnchant(800) == 0) && twoClass.switchClass() && (twoClass.getEnchant(800) == 4) && (twoClass.getEnchant(801) == 0) && twoClass.switchClass() && (twoClass.getEnchant(801) == 2));
		final ColdBot pair = bot(40, "Near Woods", 0L, 10L, 2L, 5000);
		pair.setGear("ring1:802");
		pair.setEnchant(802, 3);
		pair.setGear("ring1:802,ring2:802");
		check("a +3 ring keeps its enchant when a second copy is worn", pair.getEnchant(802) == 3);
		final LivingGear.Items pairView = ColdLife.withEnchants(pair, pieces::get);
		final Map<LivingGear.Slot, Integer> pairGear = LivingGear.decode(pair.getGear());
		check("the enchant counts on one copy: a +3 and a +0 ring", (pairView.worn(pairGear, LivingGear.Slot.RING1).mDef() == 23) && (pairView.worn(pairGear, LivingGear.Slot.RING2).mDef() == 20));
		final ColdBot pairLoaded = new ColdBot();
		pairLoaded.setGear(pair.getGear());
		pairLoaded.setStatsJson(pair.getStatsJson());
		check("the pair's enchant survives a save", pairLoaded.getEnchant(802) == 3);
		pieces.put(809, new LivingGear.Piece(809, "Band of D", LivingGear.Kind.RING, 1, "NONE", false, false, false, 0, 0, 0, 22, 2000L));
		check("a better ring replaces the +0 copy, not the +3 one", LivingGear.target(pairGear, pieces.get(809), WARRIOR, 40, pairView) == LivingGear.Slot.RING2);
		pair.setGear("ring1:802,ring2:809");
		check("the +3 copy stays +3 when the other copy goes", pair.getEnchant(802) == 3);
		pair.setGear("ring1:802,ring2:802");
		pair.setEnchants(Map.of(802, 4)); // a live character's pair: its higher copy (PhantomManager.livingEnchantsOf)
		check("a live pair's enchant is kept on one copy", pair.getEnchant(802) == 4);
		final ColdBot pairScrolls = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
		pairScrolls.setId(calm);
		pairScrolls.setGear("ring1:802,ring2:802");
		pairScrolls.setEnchant(802, 1);
		pairScrolls.getItems().takeIn(956, 5L);
		ColdLife.enchantGear(pairScrolls, context, log);
		check("enchanting a pair later raises the enchanted copy only (to +3) and keeps the other scrolls", (pairScrolls.getEnchant(802) == 3) && (pairScrolls.getItems().held().getOrDefault(956, 0L) == 3L));
		final LivingGear.Items setItems = new LivingGear.Items()
		{
			@Override
			public LivingGear.Piece piece(int itemId)
			{
				return pieces.get(itemId);
			}

			@Override
			public boolean inSet(int chestId, int pieceId)
			{
				return true;
			}
		};
		final ColdBot setBot = bot(40, "Near Woods", 0L, 10L, 2L, 5000);
		setBot.setGear("weapon:800");
		setBot.setEnchant(800, 2);
		check("the enchanted gear view keeps the armor set rules", ColdLife.withEnchants(setBot, setItems).inSet(801, 802));
		final ColdBot live = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
		live.setId(calm);
		live.setGear("weapon:800");
		live.setHotLock(true);
		live.getItems().takeIn(955, 3L);
		ColdLife.enchantGear(live, context, log);
		check("a live bot reads its scrolls too (its character is re-equipped at the new level)", live.getEnchant(800) == 3);
		final ColdBot pilot = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
		pilot.setId(-5L);
		pilot.setGear("weapon:800");
		pilot.setHotLock(true);
		pilot.getItems().takeIn(955, 3L);
		ColdLife.enchantGear(pilot, context, log);
		check("a real player's character on autopilot never reads its scrolls", (pilot.getEnchant(800) == 0) && (pilot.getItems().held().getOrDefault(955, 0L) == 3L));
		final LivingGear.Piece dShield = new LivingGear.Piece(804, "Shield of D", LivingGear.Kind.SHIELD, 1, "SHIELD", false, false, false, 0, 0, 50, 0, 2000L);
		check("a shield's enchant adds its shield defence, as armor's (FuncEnchant SHIELD_DEFENCE)", Enchanting.boost(dShield, 4).pDef() == 56);
		pieces.put(804, dShield);
		pieces.put(810, new LivingGear.Piece(810, "Buckler of D", LivingGear.Kind.SHIELD, 1, "SHIELD", false, false, false, 0, 0, 54, 0, 2000L));
		final ColdBot shielded = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
		shielded.setGear("weapon:800,shield:804");
		shielded.setEnchants(Map.of(804, 4)); // enchanted on a live character (PhantomManager.equipArmorSet)
		final Map<LivingGear.Slot, Integer> shieldGear = LivingGear.decode(shielded.getGear());
		check("a +4 shield is not swapped for a worse +0 one once cold", LivingGear.wearDrops(new java.util.EnumMap<>(shieldGear), List.of(pieces.get(810)), WARRIOR, 25, ColdLife.withEnchants(shielded, pieces::get)).isEmpty() && !LivingGear.wearDrops(new java.util.EnumMap<>(shieldGear), List.of(pieces.get(810)), WARRIOR, 25, pieces::get).isEmpty());
		final ColdBot shieldScrolls = bot(25, "Near Woods", 0L, 10L, 2L, 5000);
		shieldScrolls.setId(calm);
		shieldScrolls.setGear("weapon:800,shield:804");
		shieldScrolls.getItems().takeIn(956, 3L);
		ColdLife.enchantGear(shieldScrolls, context, log);
		check("a bot still does not read armor scrolls on its shield", (shieldScrolls.getEnchant(804) == 0) && (shieldScrolls.getItems().held().getOrDefault(956, 0L) == 3L));
		testEnchantedGearPaths(pieces);
		check("the normal scrolls by grade: C weapon 951, B armor 948", (Enchanting.normalScroll(2, true) == 951) && (Enchanting.normalScroll(3, false) == 948) && (Enchanting.normalScroll(9, true) == 0));
		final Crystallizer.Items crystalItems = new Crystallizer.Items()
		{
			@Override
			public Crystallizer.Yield yield(int itemId)
			{
				return new Crystallizer.Yield(1, 101L);
			}

			@Override
			public boolean isProtected(int itemId)
			{
				return false;
			}
		};
		check("a failed scroll leaves its crystals less half the base, as RequestEnchantItem", crystalItems.failedEnchant(800, 3).crystals() == 50L);
	}

	private static void testSpecialAbilities() throws Exception
	{
		check("crystal chain: red 0 is 4629, blue 13 is 5914", (SoulCrystals.item(SoulCrystals.RED, 0) == 4629) && (SoulCrystals.item(SoulCrystals.BLUE, 13) == 5914) && java.util.Arrays.equals(SoulCrystals.of(4634), new int[] { SoulCrystals.RED, 5 }) && (SoulCrystals.of(57) == null));
		check("a sure absorb levels one stage a kill up to the target, a zone with no souls does nothing", (SoulCrystals.levelUp(0, 5, 3.0, st -> 1.0, new Random(1)) == 3) && (SoulCrystals.levelUp(0, 5, 50.0, st -> 1.0, new Random(1)) == 5) && (SoulCrystals.levelUp(2, 5, 1000.0, st -> 0.0, new Random(1)) == 2));
		long kills = 0;
		final Random dice = new Random(5);
		for (int i = 0; i < 2000; i++)
		{
			kills += (SoulCrystals.levelUp(0, 1, 100.0, st -> 0.1, dice) == 1) ? 1 : 0;
		}
		check("at 10% a kill, 100 kills nearly always level it (1 - 0.9^100)", kills > 1990);

		final Map<Integer, LivingGear.Piece> pieces = new HashMap<>();
		pieces.put(810, new LivingGear.Piece(810, "Sword of C", LivingGear.Kind.WEAPON, 2, "SWORD", false, false, false, 120, 60, 0, 0, 50_000L));
		pieces.put(811, new LivingGear.Piece(811, "Sword of C - Haste", LivingGear.Kind.WEAPON, 2, "SWORD", false, false, false, 120, 60, 0, 0, 60_000L));
		SoulCrystals.setRecipes(List.of(new SoulCrystals.Recipe(810, SoulCrystals.GREEN, 5, 2131, 97L, 291_000L, 812, "Health"), new SoulCrystals.Recipe(810, SoulCrystals.RED, 5, 2131, 97L, 291_000L, 811, "Haste"), new SoulCrystals.Recipe(810, SoulCrystals.BLUE, 5, 2131, 97L, 291_000L, 813, "Focus")));
		final ColdLife.GearShop shop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return pieces::get;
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
				return (itemId == 2131) ? 1000L : 0L;
			}
		};
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		final ColdLife.Context context = new ColdLife.Context(catalog(), supply(), travel, book, new HashMap<>(), new Random(3), null, level -> 0L, null, null, shop);
		final ZoneCatalog.Town alpha = context.catalog().town("Alpha");
		final ColdBot fighter = bot(45, "Near Woods", 1_000_000L, 10L, 2L, 5000);
		fighter.setGear("weapon:810");
		fighter.setEnchant(810, 3);
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.specialAbility(fighter, alpha, context, log);
		check("a fighter takes Q350's crystal of the colour of Haste", fighter.getItems().held().getOrDefault(SoulCrystals.item(SoulCrystals.RED, 0), 0L) == 1L);
		check("its crystal levels to the stage its weapon takes", ColdLife.crystalTarget(fighter, ColdLife.heldCrystal(fighter)) == 5);
		check("its crystal is never sold", ColdLife.keep(fighter, storageContext(10, null)).containsKey(SoulCrystals.item(SoulCrystals.RED, 0)));
		final ColdBot pilotCrystal = bot(45, "Near Woods", 1_000_000L, 10L, 2L, 5000);
		pilotCrystal.setId(-fighter.getId() - 1L); // a real player's character on autopilot: negative row id
		pilotCrystal.setGear("weapon:810");
		pilotCrystal.getItems().takeIn(SoulCrystals.item(SoulCrystals.RED, 0), 1L);
		check("a real player's character on autopilot keeps no soul crystal: it sells as on main", !ColdLife.keep(pilotCrystal, storageContext(10, null)).containsKey(SoulCrystals.item(SoulCrystals.RED, 0)));
		fighter.getItems().remove(SoulCrystals.item(SoulCrystals.RED, 0), 1L);
		fighter.getItems().takeIn(SoulCrystals.item(SoulCrystals.RED, 5), 1L);
		fighter.getItems().takeIn(2131, 10L);
		ColdLife.specialAbility(fighter, alpha, context, log);
		check("short of gemstones with no trader stock, it waits (no NPC sells gemstones)", "weapon:810".equals(fighter.getGear()) && (ColdLife.heldCrystal(fighter) != null) && log.stream().anyMatch(e -> e.text().contains("lacks 87 gemstones")));
		{
			// With the trader holding enough, it buys the 87 it lacks in one go, out of its gear budget.
			final ColdLife.Storage plain = storageContext(10, null).storage();
			final long[] gems = {100L};
			final ColdLife.Storage trader = new ColdLife.Storage()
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
				public long stocked(String town, int itemId)
				{
					return (itemId == 2131) ? gems[0] : 0L;
				}

				@Override
				public long traderSellPrice(int itemId)
				{
					return (itemId == 2131) ? 1000L : 0L;
				}

				@Override
				public long buyFromTrader(ColdBot bot, String town, int itemId, long count, long maxPrice)
				{
					final long n = Math.min(count, gems[0]);
					gems[0] -= n;
					bot.setAdena(bot.getAdena() - (n * 1000L));
					bot.getItems().takeIn(itemId, n);
					return n;
				}
			};
			final ColdLife.Context stocked = new ColdLife.Context(catalog(), supply(), travel, book, new HashMap<>(), new Random(3), null, level -> 0L, null, null, shop, null, null, trader);
			final ColdBot buyer = bot(45, "Near Woods", 1_000_000L, 10L, 2L, 5000);
			buyer.setGear("weapon:810");
			buyer.getItems().takeIn(SoulCrystals.item(SoulCrystals.RED, 5), 1L);
			buyer.getItems().takeIn(2131, 10L);
			ColdLife.specialAbility(buyer, alpha, stocked, new ArrayList<>());
			check("with the trader's stock it buys the gemstones it lacks in one go and has the ability put in", "weapon:811".equals(buyer.getGear()) && (gems[0] == 13L) && !buyer.getItems().held().containsKey(2131));
		}
		check("the gemstones it found wait for the blacksmith", ColdLife.keep(fighter, storageContext(10, null)).getOrDefault(2131, 0L) == 10L);
		fighter.getItems().takeIn(2131, 87L); // found the rest
		ColdLife.specialAbility(fighter, alpha, context, log);
		check("at the stage, the blacksmith makes the Haste version and the enchant stays", "weapon:811".equals(fighter.getGear()) && (fighter.getEnchant(811) == 3) && (fighter.getEnchant(810) == 0));
		check("it pays the blacksmith's adena and uses its gemstones", (fighter.getAdena() == (1_000_000L - 291_000L)) && !fighter.getItems().held().containsKey(2131) && (ColdLife.heldCrystal(fighter) == null));
		ColdLife.specialAbility(fighter, alpha, context, log);
		check("an ability weapon takes no new crystal", ColdLife.heldCrystal(fighter) == null);
		{
			final ColdBot live = bot(45, "Near Woods", 1_000_000L, 10L, 2L, 5000);
			live.setGear("weapon:810");
			live.setHotLock(true);
			live.getItems().takeIn(SoulCrystals.item(SoulCrystals.RED, 0), 1L);
			ColdLife.levelCrystal(live, 1.0, stage -> 1.0, new Random(1), new ArrayList<>()); // one live last hit on a monster that surely levels it
			check("a live bot's last hit raises its crystal one stage", live.getItems().held().getOrDefault(SoulCrystals.item(SoulCrystals.RED, 1), 0L) == 1L);
			ColdLife.levelCrystal(live, 50.0, stage -> 1.0, new Random(1), new ArrayList<>());
			check("never past the stage its weapon takes", live.getItems().held().getOrDefault(SoulCrystals.item(SoulCrystals.RED, 5), 0L) == 1L);
			live.getItems().takeIn(2131, 97L);
			ColdLife.specialAbility(live, alpha, context, new ArrayList<>());
			check("a live bot has the blacksmith put the ability in too", "weapon:811".equals(live.getGear()));
			final ColdBot pilot = bot(45, "Near Woods", 1_000_000L, 10L, 2L, 5000);
			pilot.setId(-78L); // a real player's character on autopilot
			pilot.setHotLock(true);
			pilot.setGear("weapon:810");
			ColdLife.specialAbility(pilot, alpha, context, new ArrayList<>());
			check("a real player's character on autopilot takes no crystal", ColdLife.heldCrystal(pilot) == null);
		}
		final ColdBot poor = bot(45, "Near Woods", 1000L, 10L, 2L, 5000);
		poor.setGear("weapon:810");
		poor.getItems().takeIn(SoulCrystals.item(SoulCrystals.RED, 5), 1L);
		poor.getItems().takeIn(2131, 97L);
		final boolean farOff = ColdLife.specialAbility(poor, alpha, context, log); // earns nothing yet: the fee is out of reach
		poor.setIncomeRate(200_000.0); // the rest within a few hours of hunting
		final boolean saving = ColdLife.specialAbility(poor, alpha, context, log);
		check("without the money it keeps its crystal; it saves (buys no shop gear) only while its hunting earns the fee within hours", !farOff && saving && "weapon:810".equals(poor.getGear()) && (ColdLife.heldCrystal(poor) != null) && log.stream().anyMatch(e -> e.text().contains("saves for the blacksmith")));
		final ColdBot changed = bot(45, "Near Woods", 1_000_000L, 10L, 2L, 5000);
		changed.setGear("weapon:810");
		changed.getItems().takeIn(SoulCrystals.item(SoulCrystals.RED, 7), 1L); // levelled for a weapon it no longer wears
		final boolean changedSaving = ColdLife.specialAbility(changed, alpha, context, log);
		check("a crystal past the stage its new weapon takes is thrown away for a new one", !changedSaving && (changed.getItems().held().getOrDefault(SoulCrystals.item(SoulCrystals.RED, 7), 0L) == 0L) && (changed.getItems().held().getOrDefault(SoulCrystals.item(SoulCrystals.RED, 0), 0L) == 1L));
		final ColdBot young = bot(39, "Near Woods", 1_000_000L, 10L, 2L, 5000);
		young.setGear("weapon:810");
		ColdLife.specialAbility(young, alpha, context, log);
		check("below 40 no crystal", ColdLife.heldCrystal(young) == null);
		final Map<Integer, LivingGear.Piece> saPieces = Map.of(811, new LivingGear.Piece(811, "Sword - Haste", LivingGear.Kind.WEAPON, 2, "SWORD", false, false, false, 120, 60, 0, 0, 10_000L), 812, new LivingGear.Piece(812, "Better C Sword", LivingGear.Kind.WEAPON, 2, "SWORD", false, false, false, 130, 60, 0, 0, 10_000L), 813, new LivingGear.Piece(813, "B Sword", LivingGear.Kind.WEAPON, 3, "SWORD", false, false, false, 150, 70, 0, 0, 10_000L));
		final LivingGear.Items saItems = new LivingGear.Items()
		{
			@Override
			public LivingGear.Piece piece(int itemId)
			{
				return saPieces.get(itemId);
			}

			@Override
			public boolean ability(int itemId)
			{
				return itemId == 811;
			}
		};
		final LivingGear.Fit swordFit = new LivingGear.Fit("HEAVY", Set.of("SWORD"), false, true, 1);
		final Map<LivingGear.Slot, Integer> saGear = new java.util.EnumMap<>(Map.of(LivingGear.Slot.WEAPON, 811));
		check("a better weapon of the same grade does not replace one with a special ability", LivingGear.gain(saGear, LivingGear.Slot.WEAPON, saPieces.get(812), swordFit, saItems) <= 0);
		check("a higher grade weapon still does", LivingGear.gain(saGear, LivingGear.Slot.WEAPON, saPieces.get(813), swordFit, saItems) > 0);
		{
			// A real player's character on autopilot picks up as on main: a better same-grade weapon replaces its special-ability one (A grade:
			// at C and B a bot of that level takes shadow weapons only).
			// It wears a full set too (chest 840, set gloves 841): main keeps set gloves over better same-grade gloves of no set (842).
			final Map<Integer, LivingGear.Piece> aPieces = Map.of(831, new LivingGear.Piece(831, "A Sword - Haste", LivingGear.Kind.WEAPON, 4, "SWORD", false, false, false, 200, 100, 0, 0, 50_000L), 832, new LivingGear.Piece(832, "Better A Sword", LivingGear.Kind.WEAPON, 4, "SWORD", false, false, false, 210, 100, 0, 0, 50_000L), 840, new LivingGear.Piece(840, "A Set Breastplate", LivingGear.Kind.CHEST, 4, "HEAVY", false, false, true, 0, 0, 300, 0, 50_000L), 841, new LivingGear.Piece(841, "A Set Gloves", LivingGear.Kind.GLOVES, 4, "HEAVY", false, false, false, 0, 0, 50, 0, 50_000L), 842, new LivingGear.Piece(842, "Better A Gloves", LivingGear.Kind.GLOVES, 4, "HEAVY", false, false, false, 0, 0, 80, 0, 50_000L));
			final LivingGear.Items aItems = new LivingGear.Items()
			{
				@Override
				public LivingGear.Piece piece(int itemId)
				{
					return aPieces.get(itemId);
				}

				@Override
				public boolean inSet(int chestId, int pieceId)
				{
					return (chestId == 840) && (pieceId == 841);
				}

				@Override
				public boolean ability(int itemId)
				{
					return itemId == 831;
				}
			};
			final LivingGear.Items mainItems = new LivingGear.Items() // main's view: look-ups and set rules, no special abilities
			{
				@Override
				public LivingGear.Piece piece(int itemId)
				{
					return aPieces.get(itemId);
				}

				@Override
				public boolean inSet(int chestId, int pieceId)
				{
					return aItems.inSet(chestId, pieceId);
				}
			};
			final Map<LivingGear.Slot, Integer> aGear = LivingGear.decode("weapon:831,chest:840,gloves:841");
			final ColdLife.GearShop saShop = new ColdLife.GearShop()
			{
				@Override
				public LivingGear.Items items()
				{
					return aItems;
				}

				@Override
				public LivingGear.Fit fit(int classId)
				{
					return swordFit;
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
			final ColdBot saPilot = bot(65, "Near Woods", 1_000_000L, 10L, 2L, 5000);
			saPilot.setGear("weapon:831,chest:840,gloves:841");
			final List<LivingGear.Piece> aFound = List.of(aPieces.get(832), aPieces.get(842));
			final List<LivingGear.Change> saPick = ColdLife.hotDrops(saPilot, saShop, true, 65, new java.util.EnumMap<>(aGear), aFound, aItems);
			check("an autopilot pilot swaps its special-ability weapon for a better one of the same grade and keeps its set gloves, as on main", (saPick.size() == 1) && (saPick.get(0).piece().itemId() == 832));
			check("(the pilot's pick-up is main's: the same changes)", saPick.equals(LivingGear.wearDrops(new java.util.EnumMap<>(aGear), aFound, ColdLife.fitOf(saPilot, saShop), 65, mainItems)));
			check("(a living bot keeps the weapon)", ColdLife.hotDrops(saPilot, saShop, false, 65, new java.util.EnumMap<>(aGear), List.of(aPieces.get(832)), aItems).isEmpty());
			// keep(): a pilot's bag weighs as main's does, so it keeps the better same-grade weapon main keeps; a living bot sells it.
			final ColdLife.Context k = storageContext(10, null);
			final ColdLife.Context saKeep = new ColdLife.Context(k.catalog(), k.supply(), k.travel(), k.priceBook(), k.occupancy(), k.random(), k.risk(), k.expToNext(), k.classQuestMs(), k.skills(), saShop, k.combat(), null, k.storage());
			final ColdBot keepPilot = bot(65, "Near Woods", 1_000_000L, 10L, 2L, 5000);
			keepPilot.setId(-79L); // a real player's character on autopilot
			keepPilot.setGear("weapon:831,chest:840,gloves:841");
			keepPilot.getItems().takeIn(832, 1L);
			check("an autopilot pilot keeps a better same-grade weapon over its special-ability one, as on main", ColdLife.keep(keepPilot, saKeep).containsKey(832));
			final ColdBot keepLiving = bot(65, "Near Woods", 1_000_000L, 10L, 2L, 5000);
			keepLiving.setGear("weapon:831,chest:840,gloves:841");
			keepLiving.getItems().takeIn(832, 1L);
			check("(a living bot sells it: it keeps its special-ability weapon)", !ColdLife.keep(keepLiving, saKeep).containsKey(832));
		}
		SoulCrystals.setRecipes(List.of(new SoulCrystals.Recipe(820, SoulCrystals.RED, 11, 2133, 10L, 1_000_000L, 821, "Haste"), new SoulCrystals.Recipe(810, SoulCrystals.RED, 5, 2131, 97L, 291_000L, 811, "Haste")));
		check("Mammon's stage 11-13 recipes are read too (A and S abilities)", (SoulCrystals.recipes(820).size() == 1) && (SoulCrystals.recipes(820).get(0).stage() == 11));
		pieces.put(820, new LivingGear.Piece(820, "Sword of A", LivingGear.Kind.WEAPON, 4, "SWORD", false, false, false, 200, 100, 0, 0, 5_000_000L));
		final ColdBot aGrade = bot(65, "Near Woods", 0L, 10L, 2L, 5000);
		aGrade.setGear("weapon:820");
		aGrade.getItems().takeIn(SoulCrystals.item(SoulCrystals.RED, 10), 1L);
		ColdLife.levelCrystal(aGrade, 1.0, stage -> (stage == 10) ? 1.0 : 0.0, new Random(1), log); // a raid boss's souls for stage 10
		check("a raid boss's souls take a stage 10 crystal to the A weapon's stage 11", (ColdLife.heldCrystal(aGrade)[1] == 11) && (ColdLife.crystalTarget(aGrade, ColdLife.heldCrystal(aGrade)) == 11));
		aGrade.setGear("weapon:810"); // back to a C sword (stage 5 recipes)
		ColdLife.specialAbility(aGrade, alpha, context, log);
		check("a raid-souled crystal is kept when its weapon changes (no stage 0 crystal instead)", (ColdLife.heldCrystal(aGrade) != null) && (ColdLife.heldCrystal(aGrade)[1] == 11));
		SoulCrystals.setRecipes(List.of());
	}

	private static void testEnchantedPairsAndChests() throws Exception
	{
		// A hot bot's pair of one ring: the +0 copy is the one taken off, whichever slot stock equip put the +3 copy in.
		check("of a +3 and a +0 copy of one ring the +0 one goes, in either slot", LivingGear.takeTwinOff(true, 50, 3, 50, 0) && !LivingGear.takeTwinOff(true, 50, 0, 50, 3) && !LivingGear.takeTwinOff(true, 50, 3, 51, 0) && !LivingGear.takeTwinOff(true, 50, 2, 50, 2));
		check("an autopilot pilot takes off the copy in the slot the pick chose, as on main", !LivingGear.takeTwinOff(false, 50, 3, 50, 0));
		// A bagged copy is weighed at the level it would keep: ring 50 +5 and ring 60 +0 worn, ring 50 +3 picked up. The record keeps one level per
		// id, so the new copy would be +0 after the next sync: it is weighed at +0 and does not push ring 60 off for a level it loses.
		check("a bagged +3 copy of a ring worn at +5 is weighed at +0", LivingGear.bagLevel(true, 3, 5) == 0);
		check("(as is one at the worn copy's own level)", LivingGear.bagLevel(true, 5, 5) == 0);
		check("(a copy of an item not worn, or above the worn copy, keeps its level)", (LivingGear.bagLevel(true, 3, 0) == 3) && (LivingGear.bagLevel(true, 7, 5) == 7));
		check("an autopilot pilot weighs every bagged copy at +0, as on main", (LivingGear.bagLevel(false, 3, 0) == 0) && (LivingGear.bagLevel(false, 7, 5) == 0));
		{
			final LivingGear.Piece ring50 = new LivingGear.Piece(50, "Ring 50", LivingGear.Kind.RING, 1, "", false, false, false, 0, 0, 0, 10, 1000L);
			final LivingGear.Piece ring60 = new LivingGear.Piece(60, "Ring 60", LivingGear.Kind.RING, 1, "", false, false, false, 0, 0, 0, 11, 1000L);
			final LivingGear.Items ringsRaw = id -> (id == 50) ? ring50 : ((id == 60) ? ring60 : null);
			final Map<LivingGear.Slot, Integer> rings = LivingGear.decode("ring1:50,ring2:60");
			final LivingGear.Items ringsLive = ColdLife.withEnchants(Map.of(50, 5), ringsRaw);
			final LivingGear.Fit ringFit = GearRules.withArmor(WARRIOR, "LIGHT");
			check("(at its own +3 the copy would replace ring 60)", !LivingGear.wearDrops(new java.util.EnumMap<>(rings), List.of(Enchanting.boost(ring50, 3)), ringFit, 25, ringsLive).isEmpty());
			check("at the level it would keep the copy stays in the bag and ring 60 stays on", LivingGear.wearDrops(new java.util.EnumMap<>(rings), List.of(Enchanting.boost(ring50, LivingGear.bagLevel(true, 3, 5))), ringFit, 25, ringsLive).isEmpty());
		}
		// A bagged copy is weighed at its own level (Enchanting.boost), not at the worn copy's (the live view counts the worn one's).
		final LivingGear.Piece ring = new LivingGear.Piece(50, "Ring of D", LivingGear.Kind.RING, 1, "", false, false, false, 0, 0, 0, 10, 1000L);
		final LivingGear.Items raw = id -> (id == 50) ? ring : null;
		final LivingGear.Items live = ColdLife.withEnchants(Map.of(50, 3), raw);
		check("the live view counts the worn +3 and a bagged +0 copy stays +0", (live.piece(50).mDef() == 13) && (live.enchant(50) == 3) && (Enchanting.boost(raw.piece(50), 0).mDef() == 10));

		// His decision: an enchanted chest stays until a higher grade comes; within a grade the table only orders +0 chests.
		final Map<Integer, LivingGear.Piece> p = new HashMap<>();
		p.put(70, new LivingGear.Piece(70, "Light D Chest", LivingGear.Kind.CHEST, 1, "LIGHT", false, false, false, 0, 0, 35, 0, 5000L));
		p.put(71, new LivingGear.Piece(71, "Heavy D Chest", LivingGear.Kind.CHEST, 1, "HEAVY", false, false, false, 0, 0, 40, 0, 5000L));
		p.put(72, new LivingGear.Piece(72, "Heavy C Chest", LivingGear.Kind.CHEST, 2, "HEAVY", false, false, false, 0, 0, 60, 0, 20000L));
		final GearRules.Armor table = GearRules.table(List.of("LIGHT D 71 100 100", "LIGHT D 70 80 80", "LIGHT C 72 100 100"), chest -> Set.of());
		final GearRules.Wearer light = new GearRules.Wearer(GearRules.Role.LIGHT, false);
		final LivingGear.Fit fit = GearRules.withArmor(WARRIOR, "LIGHT");
		final GearRules.Params rules = GearRules.Params.defaults();
		final GearRules.Resale resale = id -> p.get(id).sellPrice();
		final ColdBot plus = bot(25, "Near Woods", 1_000_000L, 10L, 2L, 5000);
		plus.setGear("chest:70");
		plus.setEnchants(Map.of(70, 6));
		final ColdBot plain = bot(25, "Near Woods", 1_000_000L, 10L, 2L, 5000);
		plain.setGear("chest:70");
		final LivingGear.Items plusItems = ColdLife.withEnchants(plus, p::get);
		final LivingGear.Items plainItems = ColdLife.withEnchants(plain, p::get);
		final List<LivingGear.Offer> heavyD = List.of(new LivingGear.Offer(p.get(71), 6000L, true));
		check("a +6 light chest is kept over a same-grade +0 heavy one the table ranks higher (drop)", !GearRules.chestAllowed(LivingGear.decode(plus.getGear()), p.get(71), light, 25, rules, table, plusItems));
		check("nor bought", GearRules.basket(LivingGear.decode(plus.getGear()), fit, light, 25, 1_000_000L, heavyD, plusItems, Set.of(), rules, table, resale).isEmpty());
		check("(a +0 light chest is swapped for it, dropped or bought)", GearRules.chestAllowed(LivingGear.decode(plain.getGear()), p.get(71), light, 25, rules, table, plainItems) && GearRules.basket(LivingGear.decode(plain.getGear()), fit, light, 25, 1_000_000L, heavyD, plainItems, Set.of(), rules, table, resale).stream().anyMatch(c -> c.piece().itemId() == 71));
		check("a higher-grade heavy chest replaces the +6 light one (drop)", GearRules.chestAllowed(LivingGear.decode(plus.getGear()), p.get(72), light, 45, rules, table, plusItems));
		check("and is bought", GearRules.basket(LivingGear.decode(plus.getGear()), fit, light, 45, 1_000_000L, List.of(new LivingGear.Offer(p.get(72), 25000L, true)), plusItems, Set.of(), rules, table, resale).stream().anyMatch(c -> c.piece().itemId() == 72));

		// A live bot's pick-up uses the same chest rule (ColdLife.chestAllowed in PhantomManager.livingReviewBag), only with the gear rules on.
		final ColdLife.GearShop chestShop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return p::get;
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return fit;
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
		// A live bot's pick-up puts on what cold wearDrops would (HotColdHandoff passes ColdLife.wearDrops as the PhantomManager.livingReviewBag
		// picker, with the live view and each bagged copy at its own level); every change keeps the piece object it was given (the hot loop finds
		// the bagged item by it).
		final Map<LivingGear.Slot, Integer> chestGear = LivingGear.decode(plus.getGear());
		ColdLife.setGearRules(rules);
		try
		{
			check("a live pick-up keeps the +6 light chest over a same-grade heavy one the table ranks higher", ColdLife.wearDrops(plus, chestShop, new java.util.EnumMap<>(chestGear), List.of(p.get(71)), plusItems).isEmpty());
			final LivingGear.Piece found71 = Enchanting.boost(p.get(71), 0);
			final List<LivingGear.Change> plainPick = ColdLife.wearDrops(plain, chestShop, new java.util.EnumMap<>(chestGear), List.of(found71), plainItems);
			check("(a +0 light chest takes it live, and the change keeps the bagged piece)", (plainPick.size() == 1) && (plainPick.get(0).piece() == found71));
			check("a live pick-up leaves off a chest the table ranks lower for its role", ColdLife.wearDrops(plain, chestShop, LivingGear.decode("chest:71"), List.of(p.get(70)), ColdLife.withEnchants(plain, p::get)).isEmpty());
		}
		finally
		{
			ColdLife.setGearRules(null);
		}

		// Cross-type: a heavy fighter on a +0 heavy chest picks up a light chest the table ranks higher for its role. The class fit is heavy, so only
		// the cold rule (weighed in the chest's own armor type) puts it on; the old hot pick-up weighed it in the heavy fit and left it in the bag.
		final LivingGear.Fit heavyFit = GearRules.withArmor(WARRIOR, "HEAVY");
		final GearRules.Armor heavyTable = GearRules.table(List.of("HEAVY D 70 100 100", "HEAVY D 71 80 80"), chest -> Set.of());
		final ColdLife.GearShop heavyShop = new ColdLife.GearShop()
		{
			@Override
			public LivingGear.Items items()
			{
				return p::get;
			}

			@Override
			public LivingGear.Fit fit(int classId)
			{
				return heavyFit;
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
				return heavyTable;
			}
		};
		final ColdBot heavyBot = bot(25, "Near Woods", 1_000_000L, 10L, 2L, 5000);
		heavyBot.setGear("chest:71");
		final LivingGear.Items heavyLive = ColdLife.withEnchants(Map.of(), p::get); // the live view: the heavy chest is +0
		ColdLife.setGearRules(rules);
		try
		{
			final LivingGear.Piece lightFound = Enchanting.boost(p.get(70), 0);
			final List<LivingGear.Change> heavyPick = ColdLife.wearDrops(heavyBot, heavyShop, LivingGear.decode("chest:71"), List.of(lightFound), heavyLive);
			check("a heavy fighter on a +0 heavy chest picks up a light chest the table ranks higher (the change is the light chest)", (heavyPick.size() == 1) && (heavyPick.get(0).piece().itemId() == 70) && (heavyPick.get(0).piece() == lightFound));
			check("(the heavy class fit alone leaves the light chest in the bag: what the hot pick-up did before)", LivingGear.wearDrops(LivingGear.decode("chest:71"), List.of(lightFound), heavyFit, 25, heavyLive).isEmpty());
			// Owner decision (Nov 9 2026): a real player's character on autopilot picks up exactly as on main (class fit, all at +0, no chest
			// filter); a living bot gets cold wearDrops.
			check("a living bot's hot pick-up takes the higher-ranked light chest", ColdLife.hotDrops(heavyBot, heavyShop, false, 25, LivingGear.decode("chest:71"), List.of(lightFound), heavyLive).size() == 1);
			check("an autopilot pilot's hot pick-up never switches armor type: the light chest stays in the bag", ColdLife.hotDrops(heavyBot, heavyShop, true, 25, LivingGear.decode("chest:71"), List.of(lightFound), heavyLive).isEmpty());
			final LivingGear.Piece heavyFound = p.get(71); // a pilot's bagged copy, at +0 (LivingGear.bagLevel)
			final List<LivingGear.Change> pilotPick = ColdLife.hotDrops(heavyBot, heavyShop, true, 25, LivingGear.decode("chest:70"), List.of(heavyFound), p::get);
			final List<LivingGear.Change> mainPick = LivingGear.wearDrops(LivingGear.decode("chest:70"), List.of(heavyFound), heavyFit, 25, p::get); // main's livingReviewBag rule
			check("an autopilot pilot wears a same-grade heavy chest with a better base that the table ranks lower, as on main (no chest filter)", (pilotPick.size() == 1) && (pilotPick.get(0).piece() == heavyFound) && (pilotPick.get(0).slot() == LivingGear.Slot.CHEST));
			check("(the pilot's pick-up is main's: the same changes)", pilotPick.equals(mainPick));
			check("(the gear rules alone would leave it off: the filter a pilot no longer gets)", !GearRules.chestAllowed(LivingGear.decode("chest:70"), heavyFound, new GearRules.Wearer(GearRules.Role.HEAVY, false), 25, rules, heavyTable, heavyLive));
		}
		finally
		{
			ColdLife.setGearRules(null);
		}

		testOldPairKeysIgnored();
	}

	/** Loads a row as ColdBotDao does: the stats first, then the gear. */
	private static ColdBot loadRow(String statsJson, String gear)
	{
		final ColdBot bot = new ColdBot();
		bot.setStatsJson(statsJson);
		bot.setGear(gear);
		return bot;
	}

	/** Rows saved by the dropped pair-enchant migration still load: its keys are ignored and never written again. */
	private static void testOldPairKeysIgnored()
	{
		final ColdBot old = loadRow("{\"decisions\":[],\"counters\":{\"kills\":3.0,\"adena\":7,\"enchants\":\"13:4\",\"pairAdopt\":[50],\"pairAdoptOther\":[60],\"pairMarks\":[50],\"pairsNew\":true,\"pairEnchants\":true}}", "weapon:13,ring1:50,ring2:50");
		check("a row with the old pair keys loads: its counters and record read, no pair gains a level", (old.getAdenaEarned() == 7L) && (old.getEnchant(13) == 4) && (old.getEnchant(50) == 0));
		final String json = old.getStatsJson();
		check("(its save writes none of the old pair keys)", json.contains("\"enchants\":\"13:4\"") && !json.contains("pairAdopt") && !json.contains("pairMarks") && !json.contains("pairsNew") && !json.contains("pairEnchants"));
	}

	static void testColdQuestShortcuts() throws Exception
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
		check("three hours is: it stops walking the quest and says so", (ColdLife.questHunt(stalled, context) == null) && stallLog.stream().anyMatch(e -> e.text().startsWith("Gave up walking the class change quest Big Quest at step 1") && e.text().endsWith("finishes it now as if walked")));
		check("FPC-586: no timer on top of the hours hunted: the quest pays its reward as if walked at once and the class master is next", (stalled.getQuestSkipAt() == 0L) && (stalled.getQuest().stage() == ClassPath.Stage.RETURN) && (stalled.getLevel() == 22));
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
		check("and three hours on the step is the limit as before", (moving.getQuestStall() == null) && (moving.getQuest().stage() == ClassPath.Stage.RETURN));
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
		check("QuestStallMinutes 0 turns the check off", (off.getQuest().stage() == ClassPath.Stage.RUN) && (off.getQuestStall() == null));
		ColdLife.setQuestStallMinutes(180L);

		// 2. A far NPC: the nearest town to it is Beta (no grocer), so the bot takes the gatekeeper there and walks the rest.
		final ColdBot walker = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		walker.setClassId(18);
		walker.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, target, 0L));
		final List<DecisionLog.Event> log = new ArrayList<>();
		long now = LivingTravelTest.runUntil(walker, 0L, context, log, b -> ColdLife.CLASS_MASTER.equals(b.getActivity()) && (b.getQuest().stage() == ClassPath.Stage.RUN) && (b.getLeg() != null) && "Beta".equals(b.getTown()));
		final TravelLeg out = walker.getLeg();
		final List<String> texts = log.stream().map(DecisionLog.Event::text).toList();
		check("it goes through the gatekeeper to Beta, the town nearest the far NPC, not to the grocer town", "Beta".equals(walker.getTown()) && texts.stream().anyMatch(t -> t.contains("gatekeeper") && t.contains("to go to the quest NPC in Beta")));
		check("and the walk from Beta's gatekeeper (100100,0) to the NPC (130000,0) costs 29,900 units at 100 a second plus the stop", ((out.endAt() - out.startAt()) == (299_000L + 10_000L)) && (out.to().x() == 130_000));
		now = LivingTravelTest.runUntil(walker, now, context, log, b -> log.stream().anyMatch(e -> e.text().startsWith("Walks back to Beta")));
		check("having seen the far NPC it walks back to the town before its next stop (the gatekeeper hop), the time of the walk to Beta's gatekeeper", log.stream().anyMatch(e -> e.text().startsWith("Saw Far Seer")) && log.stream().anyMatch(e -> e.text().equals("Walks back to Beta (about 5 min)")));
		now = LivingTravelTest.runUntil(walker, now, context, log, b -> b.getClassId() != 18);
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
		LivingTravelTest.runUntil(angler, 0L, context, fishLog, b -> fishLog.stream().anyMatch(e -> e.text().startsWith("Finished the quest Fish Quest")));
		final String went = fishLog.stream().map(DecisionLog.Event::text).filter(t -> t.startsWith("Heads to the fishing spot for the class change quest Fish Quest")).findFirst().orElse("");
		final java.util.regex.Matcher casts = java.util.regex.Pattern.compile("fishes it in (\\d+) casts \\(([\\d,]+) adena of lures").matcher(went);
		check("it heads to the spot and fishes it up, paying a lure a cast: " + went, casts.find() && (Long.parseLong(casts.group(2).replace(",", "")) == (Long.parseLong(casts.group(1)) * 10L)));
		check("then hands the fish in and finishes the quest", fishLog.stream().anyMatch(e -> e.text().equals("Saw Near Seer for the class change quest Fish Quest")) && fishLog.stream().anyMatch(e -> e.text().startsWith("Finished the quest Fish Quest")));
		final ColdBot broke = bot(20, "Near Woods", 9L, 10L, 2L, 5000);
		broke.setClassId(200);
		broke.setQuest(new ClassPath.Quest(ClassPath.Stage.RUN, 201, 0L));
		broke.setQuestRun(new ColdQuest.State(List.of(9205), 0, new HashMap<>()).encode());
		final List<DecisionLog.Event> brokeLog = new ArrayList<>();
		LivingTravelTest.runUntil(broke, 0L, context, brokeLog, b -> false);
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
		LivingTravelTest.runUntil(free, sideNow, context, sideLog, b -> false);
		check("a one-time side quest is not taken twice", sideLog.stream().filter(e -> e.text().startsWith("Takes the quest Side Quest")).count() == before);
		final ColdBot orc = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		orc.setClassId(1);
		orc.setRace("Orc");
		final List<DecisionLog.Event> orcLog = new ArrayList<>();
		LivingTravelTest.runUntil(orc, 0L, context, orcLog, b -> false);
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
		LivingTravelTest.runUntil(dropped, 0L, context, dropLog, b -> b.getSideRun() == null);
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
		check("the 249 side quests (Q421 is a pet run) and Q373's two urn quests are walked, each with who may take it", (actual.planned().size() == withSagas + 251) && (actual.sides().size() == 251) && actual.sides().containsKey(1) && (actual.sides().get(343).classes().size() == 10) && actual.sides().get(27).after().equals(Set.of(50)) && (actual.totalCost(42) == 409_000L) && actual.sides().get(634).repeat() && (actual.sides().get(634).minLevel() == 45) && (actual.plan(634).tasks().size() == 3) && (actual.plan(634).tasks().get(2).reward().get(7079) == 40));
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
	/** A reward the script gives with giveItems is not scaled by the quest reward rate (reward_unrated), one it gives with rewardItems is; Q333 pays its D shots by class. */
	static void testRewardRatesAndShotPlans() throws Exception
	{
		final ColdLife.PriceBook shop = new ColdLife.PriceBook()
		{
			@Override
			public SupplyPlanner.Prices prices(int level, int gearTier)
			{
				return LivingTestFixtures.prices();
			}

			@Override
			public long listPrice(int itemId)
			{
				return (itemId == 1835) ? 2L : 0L;
			}
		};
		ColdQuest.setRewardItemRate((itemId, count) -> count * 3L); // the server pays 3x on rated rewards
		try
		{
			final ColdLife.Context context = noobContext(Set.of(9501, 9503), shop);
			final long[] adena = new long[2];
			final String[] gave = new String[2];
			final int[] quests = {9501, 9503};
			for (int k = 0; k < 2; k++)
			{
				final ColdBot b = bot(8, "Near Woods", 20_000L, 10L, 2L, 5000);
				b.setClassId(0);
				b.setSideRun(new ColdQuest.State(List.of(quests[k]), 0, new HashMap<>()).encode());
				final List<DecisionLog.Event> log = new ArrayList<>();
				final int quest = quests[k];
				LivingTravelTest.runUntil(b, 0L, context, log, x -> log.stream().anyMatch(e -> e.text().startsWith("Finished the quest Noob Quest " + quest)));
				adena[k] = b.getAdena();
				gave[k] = log.stream().filter(e -> e.text().startsWith("The quest Noob Quest " + quest + " gave")).map(DecisionLog.Event::text).findFirst().orElse("");
			}
			check("a rewardItems reward takes the quest reward rate (3 x 1,000 soulshots), a giveItems one does not (1,000): " + gave[0] + " / " + gave[1], gave[0].contains("3,000") && gave[1].contains("1,000") && !gave[1].contains("3,000"));
			check("giveItems adena is not scaled either: 100 against 300 (" + adena[0] + ", " + adena[1] + ")", adena[0] - adena[1] == 200L);
			final ColdBot judge = bot(8, "Near Woods", 20_000L, 10L, 2L, 5000);
			judge.setIncomeRate(6000.0);
			judge.setKillRate(1.0);
			check("the worth weighing uses the same counts: (300 + 3,000 x 2) / 16.67 against (100 + 1,000 x 2) / 16.67", Math.abs(ColdLife.sideWorthRatio(judge, 9501, noobContext(Set.of(9501), shop)) - ((300.0 + 6000.0) / 16.6667)) < 0.5 && Math.abs(ColdLife.sideWorthRatio(judge, 9503, noobContext(Set.of(9503), shop)) - ((100.0 + 2000.0) / 16.6667)) < 0.5);
		}
		finally
		{
			ColdQuest.setRewardItemRate(null);
		}

		// Q333 Hunt of the Black Lion pays D shots by class (the table's reward_mystic), as its script's isMageClass branches do.
		final ColdQuest.Data real = noobContext(Set.of(), shop).quests();
		ColdQuest.loadPlans(real, java.nio.file.Path.of("dist/game/modules/living-population/data/fight/side_quests.tsv"), id -> true);
		final ColdQuest.Task last = (real.plan(333) == null) ? null : real.plan(333).tasks().get(real.plan(333).tasks().size() - 1);
		check("Q333's last stop pays a fighter 1463 D soulshots and a mystic 2510 D spiritshots, unrated", (last != null) && (real.forClass(333, ColdQuest.best(last, null), false).items().getOrDefault(1463, 0) > 0) && (real.forClass(333, ColdQuest.best(last, null), true).items().getOrDefault(2510, 0) > 0) && !real.forClass(333, ColdQuest.best(last, null), true).items().containsKey(1463) && (real.rewarded(333, 1463, 3L) == 3L));
	}

	/** Quests 257 (beginner shots, village), 101 (beginner shots, weapon) and 9501 (made-up quests 9501 (soulshots for fighters, spiritshots for mystics) and 9502 (soulshots only), no beginner shots) as one-visit side quests for levels 6 to 25, plus a plain adena quest 9500. */
	private static ColdLife.Context noobContext(Set<Integer> ids, ColdLife.PriceBook prices) throws Exception
	{
		final String header = String.join("\t", "quest_id", "quest_name", "quest_run", "quest_timer_reason", "task", "kind", "npc_id", "npc_name", "npc_spawns", "spawn_at", "monster_ids", "item_id", "need_count", "chance", "count_rule", "gives", "takes", "next_step", "reward_items", "reward_exp", "reward_sp", "equip_item", "requires", "ground", "sp_per_item");
		final java.nio.file.Path dir = java.nio.file.Files.createTempDirectory("noobpick");
		java.nio.file.Files.write(dir.resolve("quest_steps.tsv"), List.of(header));
		java.nio.file.Files.write(dir.resolve("quest_classes.tsv"), List.of("tier\tclass_id\tclass\tfrom_class_id\tfrom_class\tmark_items\tmaster_script\tquests"));
		final ColdQuest.Data data = ColdQuest.load(dir, id -> false);
		final String levels = "\t6\t25\t\t\tyes\t\t\t\t";
		final Map<Integer, String> rewards = Map.of(257, "57:100", 101, "57:100", 9501, "57:100;1835:1000", 9502, "57:100;1835:1000", 9503, "57:100;1835:1000", 9500, "57:100");
		final Map<Integer, String> unrated = Map.of(9503, "57;1835"); // the script gives these with giveItems: the quest reward rate does not scale them
		final Map<Integer, String> mystics = Map.of(9501, "1835:0;2509:500"); // the script's isMageClass branch: spiritshots instead of soulshots
		final List<String> rows = new ArrayList<>(List.of(header + "\tadena\tside_min\tside_max\tside_races\tside_mage\tside_repeat\tside_after\tside_classes\tside_gate\treward_choice\treward_mystic\treward_unrated"));
		for (int id : new java.util.TreeSet<>(ids))
		{
			rows.add(questRow("quest_id", String.valueOf(id), "quest_name", "Noob Quest " + id, "quest_run", "yes", "task", "1", "kind", "deliver", "npc_id", "79501", "npc_name", "Near Seer", "npc_spawns", "79501@0,500,0", "next_step", "done", "reward_items", rewards.get(id), "reward_exp", "0") + levels + "\t" + mystics.getOrDefault(id, "") + "\t" + unrated.getOrDefault(id, ""));
		}
		java.nio.file.Files.write(dir.resolve("side_quests.tsv"), rows);
		ColdQuest.loadPlans(data, dir.resolve("side_quests.tsv"), id -> false);
		ColdLife.setNewbieRewards(QuestBook.load(java.nio.file.Path.of("dist/game/modules/living-population/data/quests.xml"), java.nio.file.Path.of("dist/game/modules/living-population/data/quest_places.xml")), ids);
		final ColdLife.Params travel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0);
		return new ColdLife.Context(catalog(), supply(), travel, prices, new HashMap<>(), new Random(7), null, level -> 100_000L, new long[] {600_000L, 1_200_000L, 1_800_000L}, null, null, null, null, null, data, 80);
	}

	/** Noob shot quests: a bot below level 20 takes them first (beginner shots, then no grade shots), and they are priced at what the shots cost to buy. */
	static void testNoobShotQuests() throws Exception
	{
		final ColdLife.PriceBook shop = new ColdLife.PriceBook()
		{
			@Override
			public SupplyPlanner.Prices prices(int level, int gearTier)
			{
				return LivingTestFixtures.prices();
			}

			@Override
			public long listPrice(int itemId)
			{
				return (itemId == 1835) ? 2L : ((itemId == 2509) ? 3L : 0L);
			}
		};
		ColdLife.setSideQuestChance(0.0);
		final java.util.function.Function<Integer, ColdBot> young = level ->
		{
			final ColdBot b = bot(level, "Near Woods", 20_000L, 10L, 2L, 5000);
			b.setClassId(0); // a Human Fighter
			return b;
		};
		// A level 8 bot takes a beginner shot quest on its first visit, with no chance roll.
		ColdLife.Context context = noobContext(Set.of(257, 9500), shop);
		ColdBot eight = young.apply(8);
		List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.progressSideQuest(eight, 0L, context, log, true);
		check("a level 8 bot takes the open shot quest at once with SideQuestChance 0", (eight.getSideRun() != null) && (ColdQuest.State.decode(eight.getSideRun()).quests().get(0) == 257) && log.stream().anyMatch(e -> e.text().equals("Takes the quest Noob Quest 257 for its shots")));
		// The quest with beginner shots it has not had comes before one paying no grade shots.
		context = noobContext(Set.of(101, 9501, 9500), shop);
		boolean always = true;
		for (long id = 1L; id <= 12L; id++)
		{
			final ColdBot b = young.apply(8);
			b.setId(id);
			ColdLife.progressSideQuest(b, 0L, context, new ArrayList<>(), true);
			always &= (b.getSideRun() != null) && (ColdQuest.State.decode(b.getSideRun()).quests().get(0) == 101);
		}
		check("beginner shots it has not had come before no grade shots (12 bots all take 101, not 9501)", always);
		final ColdBot had = young.apply(8);
		had.getQuests().newbiePaid();
		had.getQuests().newbiePaid();
		ColdLife.progressSideQuest(had, 0L, context, new ArrayList<>(), true);
		check("a bot that had its beginner shots takes the quest paying no grade shots instead", (had.getSideRun() != null) && (ColdQuest.State.decode(had.getSideRun()).quests().get(0) == 9501));
		// No priority at level 20, none with a class change under way, none for a quest without shots.
		final ColdBot twenty = young.apply(20);
		ColdLife.progressSideQuest(twenty, 0L, context, new ArrayList<>(), true);
		check("a level 20 bot gets no priority (chance 0: nothing taken)", twenty.getSideRun() == null);
		final ColdBot changing = young.apply(8);
		changing.setQuest(new ClassPath.Quest(ClassPath.Stage.RETURN, 2, 0L));
		ColdLife.progressSideQuest(changing, 0L, context, new ArrayList<>(), true);
		check("a bot with a class change under way takes no side quest", changing.getSideRun() == null);
		final ColdBot autopilot = young.apply(8);
		autopilot.setId(-5L);
		ColdLife.progressSideQuest(autopilot, 0L, noobContext(Set.of(257), shop), new ArrayList<>(), true);
		check("an autopilot row keeps the old rules (no priority)", autopilot.getSideRun() == null);
		ColdLife.progressSideQuest(young.apply(8), 0L, noobContext(Set.of(9500), shop), log = new ArrayList<>(), true);
		check("no quest pays shots: nothing is taken", log.stream().noneMatch(e -> e.text().startsWith("Takes the quest")));
		// The hand-in pays the beginner shots once, counted on the bot.
		context = noobContext(Set.of(257), shop);
		final ColdBot payee = young.apply(8);
		payee.setSideRun(new ColdQuest.State(List.of(257), 0, new HashMap<>()).encode());
		final List<DecisionLog.Event> payLog = new ArrayList<>();
		LivingTravelTest.runUntil(payee, 0L, context, payLog, b -> payLog.stream().anyMatch(e -> e.text().startsWith("Finished the quest Noob Quest 257")));
		check("the hand-in of a shot quest pays the beginner shots and counts the payout", (payee.getQuests().newbie() == 1) && payLog.stream().anyMatch(e -> e.text().startsWith("The quest Noob Quest 257 gave")));
		// Worth: the beginner shots are priced as the no grade shot of their kind (3,000 at most x 2 adena), not 0.
		context = noobContext(Set.of(257, 9500), shop);
		final ColdBot judge = young.apply(8);
		judge.setIncomeRate(6000.0);
		judge.setKillRate(1.0);
		final double shots = ColdLife.sideWorthRatio(judge, 257, context);
		final double plain = ColdLife.sideWorthRatio(judge, 9500, context);
		check("a beginner shot quest is worth the capped shots at their price: (100 + 6,000) / 16.67 = 366, a plain quest 100 adena 6 (" + shots + ", " + plain + ")", (Math.abs(shots - 366.0) < 0.01) && (Math.abs(plain - 6.0) < 0.01));
		final ColdBot caster = young.apply(8);
		caster.setClassId(10);
		caster.setIncomeRate(6000.0);
		caster.setKillRate(1.0);
		check("a mystic's beginner spiritshots are priced as spiritshots: (100 + 3,000 x 3) / 16.67 = 546", Math.abs(ColdLife.sideWorthRatio(caster, 257, context) - 546.0) < 0.01);
		final double ngPlan = ColdLife.sideWorthRatio(judge, 9501, noobContext(Set.of(9501), shop));
		check("no grade shots in a plan are priced at the shop too: (100 + 1,000 x 2) / 16.67 = 126 (" + ngPlan + ")", Math.abs(ngPlan - 126.0) < 0.01);
	
		// A mystic fires spiritshots: it gets the priority only for a quest that pays it some, and is paid them in place of the soulshots.
		final ColdBot mage = young.apply(8);
		mage.setClassId(10);
		ColdLife.progressSideQuest(mage, 0L, noobContext(Set.of(9502), shop), new ArrayList<>(), true);
		check("a mystic gets no priority for a quest that pays only soulshots", mage.getSideRun() == null);
		final ColdBot mage2 = young.apply(8);
		mage2.setClassId(10);
		ColdLife.progressSideQuest(mage2, 0L, noobContext(Set.of(9501, 9502), shop), new ArrayList<>(), true);
		check("a mystic takes the quest whose mystic branch pays spiritshots", (mage2.getSideRun() != null) && (ColdQuest.State.decode(mage2.getSideRun()).quests().get(0) == 9501));
		final ColdLife.Context shotContext = noobContext(Set.of(9501), shop);
		final ColdBot mageJudge = young.apply(8);
		mageJudge.setClassId(10);
		mageJudge.setIncomeRate(6000.0);
		mageJudge.setKillRate(1.0);
		check("a mystic's quest pays 500 spiritshots at 3 adena: (100 + 1,500) / 16.67 = 96 (not 126 for the fighter's 1,000 soulshots)", Math.abs(ColdLife.sideWorthRatio(mageJudge, 9501, shotContext) - 96.0) < 0.01);
		for (int classId : new int[] {0, 10})
		{
			final ColdBot got = young.apply(8);
			got.setClassId(classId);
			got.setSideRun(new ColdQuest.State(List.of(9501), 0, new HashMap<>()).encode());
			final List<DecisionLog.Event> gotLog = new ArrayList<>();
			LivingTravelTest.runUntil(got, 0L, shotContext, gotLog, b -> gotLog.stream().anyMatch(e -> e.text().startsWith("Finished the quest Noob Quest 9501")));
			final String gave = gotLog.stream().filter(e -> e.text().startsWith("The quest Noob Quest 9501 gave")).map(DecisionLog.Event::text).findFirst().orElse("");
			check("the hand-in pays " + ((classId == 0) ? "a fighter 1,000 soulshots" : "a mystic 500 spiritshots") + " (" + gave + ")", gave.contains(((classId == 0) ? "1,000" : "500")) && !gave.contains((classId == 0) ? "500 " : "1,000"));
		}
	}

	static void testSideQuestPicking() throws Exception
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
		LivingTravelTest.runUntil(noRaid, 0L, context, noRaidLog, b -> false);
		check("a side quest waiting on a boss the raid director does not fight is never taken", noRaidLog.stream().noneMatch(e -> e.text().startsWith("Takes the quest Raid Quest")));
		ColdLife.setRaidBosses(Map.of(25999, 45), Map.of(25999, 3_600_000L), 5);
		final ColdBot raider = bot(45, "Near Woods", 20_000L, 10L, 2L, 5000);
		raider.setId(highId);
		final List<DecisionLog.Event> raidLog = new ArrayList<>();
		LivingTravelTest.runUntil(raider, 0L, context, raidLog, b -> (b.getSideRun() != null) && (ColdQuest.State.decode(b.getSideRun()).task() == 1));
		check("once the director fights the boss the quest is taken and its first visit done", raidLog.stream().anyMatch(e -> e.text().equals("Takes the quest Raid Quest for its reward")) && (ColdQuest.State.decode(raider.getSideRun()).task() == 1));
		LivingTravelTest.runUntil(raider, 10_000_000L, context, raidLog, b -> false);
		check("at the raid stop it walks to no NPC and waits on the raid party", (ColdQuest.State.decode(raider.getSideRun()).task() == 1) && raidLog.stream().noneMatch(e -> e.text().startsWith("Heads to Boss")));
		ColdLife.raidKilled(raider, 25001, context, raidLog);
		check("another boss's kill does nothing for it", ColdQuest.State.decode(raider.getSideRun()).task() == 1);
		ColdLife.raidKilled(raider, 25999, context, raidLog);
		check("its party's kill of the boss gives the item and moves it on to the hand-in", (ColdQuest.State.decode(raider.getSideRun()).task() == 2) && ColdQuest.State.decode(raider.getSideRun()).bag().containsKey(5200) && raidLog.stream().anyMatch(e -> e.text().equals("Has what the quest Raid Quest asks of the raid")));
		final ColdBot outgrown = bot(51, "Near Woods", 20_000L, 10L, 2L, 5000);
		outgrown.setSideRun(new ColdQuest.State(List.of(9302), 1, new HashMap<>()).encode());
		final List<DecisionLog.Event> outLog = new ArrayList<>();
		LivingTravelTest.runUntil(outgrown, 0L, context, outLog, b -> b.getSideRun() == null);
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
		LivingTravelTest.runUntil(chooser, 0L, context, chooseLog, b -> chooseLog.stream().anyMatch(e -> e.text().startsWith("Finished the quest Choice Quest")));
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
		LivingTravelTest.runUntil(shy, 0L, context, shyLog, b -> false);
		check("a bot with a low quester trait passes on a quest that pays less than hunting, and a pass is not logged", (shy.getSideRun() == null) && shyLog.stream().noneMatch(e -> e.text().startsWith("Passes on") || e.text().startsWith("Takes the quest")));
		final ColdBot keen = bot(20, "Near Woods", 20_000L, 10L, 2L, 5000);
		keen.setId(highId);
		keen.setIncomeRate(6000.0);
		keen.setKillRate(1.0);
		LivingTravelTest.runUntil(keen, 0L, context, new ArrayList<>(), b -> b.getSideRun() != null);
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
			LivingTravelTest.runUntil(human, 0L, context, new ArrayList<>(), b -> b.getSideRun() != null);
			rich += ((human.getSideRun() != null) && (ColdQuest.State.decode(human.getSideRun()).quests().get(0) == 9304)) ? 1 : 0;
		}
		check("with both open, the quest that pays 28 times more an hour is drawn far more often (" + rich + " of 30)", rich >= 25);
		ColdLife.setSideQuestChance(10.0);
	}

	/** The review fixes on side quests: kill goals count to their need, raid stops wait / give up, the hunt length, the exp price, the sepulcher rules. */
	static void testSideQuestReview() throws Exception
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
		LivingTravelTest.runUntil(waiter, 0L, context, new ArrayList<>(), b -> false);
		check("a bot at a raid stop keeps its quest while the director has not read its bosses (a restart)", waiter.getSideRun() != null);
		ColdLife.raidsOff();
		final List<DecisionLog.Event> offLog = new ArrayList<>();
		LivingTravelTest.runUntil(waiter, 0L, context, offLog, b -> b.getSideRun() == null);
		check("with raids off it drops the quest", waiter.getSideRun() == null);
		ColdLife.setRaidBosses(Map.of(25999, 45), Map.of(25999, 3_600_000L), 5);
		final ColdBot patient = bot(45, "Near Woods", 20_000L, 10L, 2L, 5000);
		patient.setSideRun(new ColdQuest.State(List.of(9402), 0, new HashMap<>()).encode());
		LivingTravelTest.runUntil(patient, 0L, context, new ArrayList<>(), b -> ColdQuest.State.decode(b.getSideRun()).bag().containsKey(ColdQuest.RAID_WAIT_KEY));
		final int since = ColdQuest.State.decode(patient.getSideRun()).bag().get(ColdQuest.RAID_WAIT_KEY);
		check("the wait's start minute is kept in the quest's bag (it survives a restart)", since >= 0);
		final ColdQuest.Advance bossDown = ColdQuest.raidKill(data, ColdQuest.State.decode(patient.getSideRun()), 25999, new Random(1), null);
		check("the raid kill moves it on and the wait mark goes with the stop", (bossDown.state().task() == 1) && !bossDown.state().bag().containsKey(ColdQuest.RAID_WAIT_KEY) && bossDown.state().bag().containsKey(5200));
		final List<DecisionLog.Event> waitLog = new ArrayList<>();
		LivingTravelTest.runUntil(patient, (since * 60_000L) + 7_300_000L, context, waitLog, b -> b.getSideRun() == null);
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
		LivingTravelTest.runUntil(shortWait, 2_000_000L, context, shortLog, b -> b.getSideRun() == null);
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
		// Above speed 1 the halls follow the stock schedule on the sim clock itself: the entry minute is the sim hour's minute (RaidDirector.hallClock passes the sim now as the wall).
		final org.l2jmobius.gameserver.livingpop.Sepulchers.Window onSim = org.l2jmobius.gameserver.livingpop.Sepulchers.window(sim, sim, sim + (10L * 60_000L));
		check("on the sim clock: ready at sim minute 43, entry at sim minute 55, rooms at the sim hour, 45 minutes of hall", (onSim.entryAt() == (sim + (22L * 60_000L))) && (onSim.roomsAt() == (sim + (27L * 60_000L))) && (onSim.limitMs() == (45L * 60_000L)) && org.l2jmobius.gameserver.livingpop.Sepulchers.entryOpen(onSim.entryAt()));
		final Map<Integer, Integer> pass = Map.of(7075, 2, 7260, 1);
		check("a party needs 4 members, each with an Entrance Pass", !org.l2jmobius.gameserver.livingpop.Sepulchers.canEnter(List.of(pass, pass, pass)) && org.l2jmobius.gameserver.livingpop.Sepulchers.canEnter(List.of(pass, pass, pass, pass)) && !org.l2jmobius.gameserver.livingpop.Sepulchers.canEnter(List.of(pass, pass, pass, Map.of(7260, 1))));
		final Map<Integer, Integer> after = org.l2jmobius.gameserver.livingpop.Sepulchers.enter(pass);
		check("entry takes one pass and every Chapel Key and gives a Used Grave Pass", after.equals(Map.of(7075, 1, 7261, 1)) && org.l2jmobius.gameserver.livingpop.Sepulchers.enter(Map.of(7075, 1, 7262, 1)).equals(Map.of(7262, 1)));
		// 5b. The Dimensional Rift's entry rules, cost, rooms and times (cold bot rift runs).
		final org.l2jmobius.gameserver.livingpop.DimensionalRifts.Rules rift = new org.l2jmobius.gameserver.livingpop.DimensionalRifts.Rules(2, 4, List.of(18, 21, 24, 27, 30, 33), 10_000L, 480, 600, 1.5);
		check("a rift area costs what its setting says and Anakazel names the area", (org.l2jmobius.gameserver.livingpop.DimensionalRifts.cost(rift, 1) == 18) && (org.l2jmobius.gameserver.livingpop.DimensionalRifts.cost(rift, 6) == 33) && (org.l2jmobius.gameserver.livingpop.DimensionalRifts.typeOf(25335) == 3) && (org.l2jmobius.gameserver.livingpop.DimensionalRifts.typeOf(25001) == 0));
		check("the level bands meet without a gap or an overlap (28-37 recruit, 38-47 soldier)", org.l2jmobius.gameserver.livingpop.DimensionalRifts.inBand(1, 28) && org.l2jmobius.gameserver.livingpop.DimensionalRifts.inBand(1, 37) && !org.l2jmobius.gameserver.livingpop.DimensionalRifts.inBand(1, 38) && org.l2jmobius.gameserver.livingpop.DimensionalRifts.inBand(2, 38) && !org.l2jmobius.gameserver.livingpop.DimensionalRifts.inBand(1, 27));
		final int[] riftLevels = { 33, 34 };
		check("a party enters with the minimum size, its levels in the band and every member holding the cost", org.l2jmobius.gameserver.livingpop.DimensionalRifts.canEnter(rift, 1, riftLevels, new long[] { 18, 40 }));
		check("a member one fragment short, a level out of the band or a party below the minimum may not enter", !org.l2jmobius.gameserver.livingpop.DimensionalRifts.canEnter(rift, 1, riftLevels, new long[] { 17, 40 }) && !org.l2jmobius.gameserver.livingpop.DimensionalRifts.canEnter(rift, 1, new int[] { 33, 40 }, new long[] { 18, 18 }) && !org.l2jmobius.gameserver.livingpop.DimensionalRifts.canEnter(rift, 1, new int[] { 33 }, new long[] { 18 }) && !org.l2jmobius.gameserver.livingpop.DimensionalRifts.canEnter(rift, 1, riftLevels, new long[] { 0, 0 }));
		final org.l2jmobius.gameserver.livingpop.DimensionalRifts.Rules riftBig = new org.l2jmobius.gameserver.livingpop.DimensionalRifts.Rules(5, 9, rift.costs(), 10_000L, 480, 600, 1.5);
		check("a run has MaxRiftJumps rooms (4), 4 when the setting is outside 1 to 8, and distinct rooms", (org.l2jmobius.gameserver.livingpop.DimensionalRifts.roomCount(rift) == 4) && (org.l2jmobius.gameserver.livingpop.DimensionalRifts.roomCount(riftBig) == 4) && (new java.util.HashSet<>(org.l2jmobius.gameserver.livingpop.DimensionalRifts.pickRooms(rift, new Random(5))).size() == 4) && (org.l2jmobius.gameserver.livingpop.DimensionalRifts.minParty(riftBig) == 5));
		check("a room lasts 540 s (the middle of the jump timer) and the boss room x1.5; a run holds the party for all of them", (org.l2jmobius.gameserver.livingpop.DimensionalRifts.windowMs(rift, 3) == 540_000L) && (org.l2jmobius.gameserver.livingpop.DimensionalRifts.windowMs(rift, 9) == 810_000L) && (org.l2jmobius.gameserver.livingpop.DimensionalRifts.holdMs(rift, List.of(1, 2, 9)) == 1_890_000L) && (org.l2jmobius.gameserver.livingpop.DimensionalRifts.fightMs(rift, List.of(1, 2, 9)) == 1_860_000L));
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

	static void testClassChangeFirst() throws Exception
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
		LivingTravelTest.runUntil(stuck, 0L, deadEnd, deadLog, b -> (b.getQuest().stage() == ClassPath.Stage.HUNT));
		check("a bot in a dead-end town still reaches a class master, through the hub", (stuck.getQuest().stage() == ClassPath.Stage.HUNT) && deadLog.stream().anyMatch(e -> e.text().contains("class master in Hub")) && deadLog.stream().anyMatch(e -> e.text().startsWith("Took the quest for Temple Knight from the class master in Far")));

		// Free gatekeepers for the low levels: no money needed for the way to the master.
		final ColdLife.Params freeTravel = new ColdLife.Params(100.0, 20_000L, 10_000L, 0, 60_000L, 60_000L, 0.0, 8, 300_000L, 2500.0, ColdLife.Params.DEFAULT_SPIRITSHOTS_PER_KILL, 40);
		final ColdLife.Context free = new ColdLife.Context(catalog(), supply(), freeTravel, (level, tier) -> prices(), new HashMap<>(), new Random(7), null, level -> 0L, quest);
		final ColdBot poor = bot(30, "Near Woods", 300L, 10L, 2L, 5000);
		poor.setClassId(19);
		poor.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, 20, 0L));
		final List<DecisionLog.Event> freeLog = new ArrayList<>();
		LivingTravelTest.runUntil(poor, 0L, free, freeLog, b -> (b.getQuest().stage() == ClassPath.Stage.HUNT));
		check("a low-level bot with almost no adena still goes to the master", (poor.getQuest().stage() == ClassPath.Stage.HUNT) && (poor.getAdena() >= 0L) && freeLog.stream().anyMatch(e -> e.text().contains("(free) to go to the class master in Beta")));
		final ColdBot payer = bot(45, "Near Woods", 300L, 10L, 2L, 5000);
		payer.setClassId(19);
		payer.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, 20, 0L));
		final List<DecisionLog.Event> payerLog = new ArrayList<>();
		LivingTravelTest.runUntil(payer, 0L, free, payerLog, b -> (b.getQuest().stage() == ClassPath.Stage.HUNT));
		check("above the free level the same bot cannot pay the gatekeeper, so it runs to the master", payerLog.stream().noneMatch(e -> e.text().startsWith("Paid the")) && payerLog.stream().anyMatch(e -> e.text().contains("so runs to the class master in Beta")) && (payer.getQuest().stage() == ClassPath.Stage.HUNT));

		// Its class change before its shopping: the gatekeeper's fee is not spent on potions first.
		final ColdLife.Context paid = classContext();
		final ColdBot shopper = bot(40, "Near Woods", 1_500L, 0L, 0L, 5000);
		shopper.setClassId(19);
		shopper.setQuest(new ClassPath.Quest(ClassPath.Stage.TAKE, 20, 0L));
		LivingTravelTest.runUntil(shopper, 0L, paid, new ArrayList<>(), b -> (b.getQuest().stage() == ClassPath.Stage.HUNT));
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

	static void testSkillPlanner()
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

	static void testTrainerVisit() throws Exception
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
		long now = LivingTravelTest.runUntil(bot, 0L, context, log, b -> ColdLife.TRAINER.equals(b.getActivity()));
		check("after its errands it walks to its trainer", ColdLife.TRAINER.equals(bot.getActivity()) && (bot.getLeg().to().y() == 300));
		final long adena = bot.getAdena();
		LivingTravelTest.runUntil(bot, now, context, log, b -> !ColdLife.TRAINER.equals(b.getActivity()));
		check("learns and pays", (bot.getSp() == 250L) && (bot.getAdena() == adena - 500L) && "100:1,101:2,102:1,104:1".equals(bot.getSkills()));
		check("the lesson is logged", log.stream().anyMatch(e -> e.text().equals("Learned 5 skill levels from its trainer in Alpha for 750 SP, buying 1 spellbook for 500 adena")));
		check("then heads back out", ColdLife.TO_ZONE.equals(bot.getActivity()));

		// SkillWindowLearning off: nothing is learned in the field (the bot above kept its SP until it reached the trainer).
		// On: the same bot learns where it stands, paying SP and the book once, and plans no trip; autopilot (negative id) keeps main's behaviour.
		final ColdBot window = bot(12, "Near Woods", 20_000L, 10L, 2L, 5000);
		window.setClassId(18);
		window.setSkills("");
		window.setSp(1000L);
		final ColdBot pilot = bot(12, "Near Woods", 20_000L, 10L, 2L, 5000);
		pilot.setId(-1);
		pilot.setClassId(18);
		pilot.setSkills("");
		pilot.setSp(1000L);
		ColdLife.setSkillWindow(true);
		try
		{
			final List<DecisionLog.Event> windowLog = new ArrayList<>();
			ColdLife.advance(window, 0L, 0L, context, windowLog);
			ColdLife.advance(window, 0L, 0L, context, windowLog);
			check("skill window: learns in the field, SP and the book charged once", "100:1,101:2,102:1,104:1".equals(window.getSkills()) && (window.getSp() == 250L) && (window.getAdena() == 20_000L - 500L));
			check("skill window: no trainer trip, no town", ColdLife.HUNTING.equals(window.getActivity()) && windowLog.stream().anyMatch(e -> e.text().equals("Learned 5 skill levels from its skill window for 750 SP, buying 1 spellbook for 500 adena")));
			final ColdBot dead = bot(12, "Near Woods", 20_000L, 10L, 2L, 5000);
			dead.setClassId(18);
			dead.setSkills("");
			dead.setSp(1000L);
			dead.setActivity(ColdLife.DEAD);
			ColdLife.advance(dead, 0L, 0L, context, new ArrayList<>());
			check("skill window: a dead bot learns nothing and is not charged", (dead.getSp() == 1000L) && "".equals(dead.getSkills()) && (dead.getAdena() == 20_000L));
			ColdLife.advance(pilot, 0L, 0L, context, new ArrayList<>());
			check("skill window: autopilot behaves as on main (trip, nothing learned in the field)", ColdLife.ESCAPING.equals(pilot.getActivity()) && (pilot.getSp() == 1000L) && "".equals(pilot.getSkills()));
		}
		finally
		{
			ColdLife.setSkillWindow(false);
		}
		final ColdBot off = bot(12, "Near Woods", 20_000L, 10L, 2L, 5000);
		off.setClassId(18);
		off.setSkills("");
		off.setSp(1000L);
		ColdLife.advance(off, 0L, 0L, context, new ArrayList<>());
		check("skill window off: nothing learned in the field", (off.getSp() == 1000L) && "".equals(off.getSkills()) && (off.getAdena() == 20_000L));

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
		now = LivingTravelTest.runUntil(local, 0L, home, localLog, b -> ColdLife.TRAINER.equals(b.getActivity()) || ColdLife.TO_TOWN.equals(b.getActivity()));
		check("it walks to the guild master in its town", ColdLife.TRAINER.equals(local.getActivity()) && (local.getLeg().to().y() == 900) && "Alpha".equals(local.getTown()));
		LivingTravelTest.runUntil(local, now, home, localLog, b -> !ColdLife.TRAINER.equals(b.getActivity()));
		check("and learns there", "100:1,101:2,102:1,104:1".equals(local.getSkills()) && localLog.stream().anyMatch(e -> e.text().startsWith("Learned 5 skill levels from its trainer in Alpha")));
	}

	/** A live bot's kill of a monster its starter quest needs moves that quest along, and a hunt whose monsters have no spawn stays cold. */
	static void testStarterLiveKills() throws Exception
	{
		final ColdLife.Context base = gearContext();
		final QuestBook book = QuestBook.load(java.nio.file.Path.of("dist/game/modules/living-population/data/quests.xml"), java.nio.file.Path.of("dist/game/modules/living-population/data/quest_places.xml"));
		final ColdLife.Context context = new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), base.risk(), base.expToNext(), base.classQuestMs(), base.skills(), base.gear(), base.combat(), base.workshop(), null, new ColdLife.Quests(book, 3, 0.25));
		final ColdBot bot = bot(10, "Hunt", 1000L, 10L, 2L, 5000);
		bot.getQuests().take(book.quest(260)); // Orc Hunting: hand in at 10 items
		final List<DecisionLog.Event> events = new ArrayList<>();
		ColdLife.killQuests(bot, 99999, context, events);
		check("a kill of a monster no quest needs changes nothing", (QuestBook.collected(bot.getQuests().progress(260)) == 0) && events.isEmpty());
		for (int i = 0; i < 80; i++)
		{
			ColdLife.killQuests(bot, 20468, context, events);
		}
		check("kills of its monster roll the quest item", QuestBook.collected(bot.getQuests().progress(260)) >= 10);
		check("it says once that the quest is ready", events.stream().filter(e -> "quest-ready-260".equals(e.key())).count() == 1);
		check("the book's monsters are what the live kill listens on", ColdLife.bookMonsters(book).contains(20468) && !ColdLife.bookMonsters(book).contains(99999));
		final ColdBot open = bot(10, "Open", 1000L, 10L, 2L, 5000);
		open.getQuests().take(book.quest(260));
		check("an open quest whose monsters are spawned does not keep it cold", !ColdLife.staysCold(open, context));
		ColdLife.setSpawnedMonsters(id -> false);
		try
		{
			check("an open quest whose monsters have no spawn is played cold", ColdLife.staysCold(open, context));
			check("a bot with no quest open is not held cold by it", !ColdLife.staysCold(bot(10, "Free", 1000L, 10L, 2L, 5000), context));
		}
		finally
		{
			ColdLife.setSpawnedMonsters(null);
		}
	}

	/** The shops a town visit goes to because it buys there: the grocer for supplies. */
	static void testVisitStops() throws Exception
	{
		final ColdLife.Context context = gearContext();
		final ZoneCatalog.Town alpha = context.catalog().town("Alpha");
		final ColdBot needy = bot(15, "Needy", 50_000L, 0L, 0L, 5000); // no potions, no shots, money to buy them
		check("a bot short of supplies with money visits the grocer", ColdLife.visitStops(needy, alpha, context).contains(alpha.grocer()));
		final ColdBot broke = bot(15, "Broke", 0L, 0L, 0L, 5000);
		check("a bot with nothing to spend visits no shop for supplies", !ColdLife.visitStops(broke, alpha, context).contains(alpha.grocer()));
		check("no town gives no stops", ColdLife.visitStops(needy, null, context).isEmpty());
	}

	/** Miss Queen's weapon exchange coupons: once each, the weapon of her list that suits the class, and a swap. */
	static void testCouponWeapons() throws Exception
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
		check("its old weapon is in its bag, weaker than the new one, and the sale does not keep it (rule 4)", (bot.getItems().held().getOrDefault(10, 0L) == 1L) && !ColdLife.keep(bot, storageContext(10, null)).containsKey(10));
		check("only the trainee coupon before the first class change", !bot.getQuests().hadCoupon(2));
		check("the decision log says where the weapon came from", events.stream().anyMatch(e -> e.text().contains("Miss Queen")));
		check("the coupon is saved with its quests", QuestBook.State.decode(bot.getQuests().encode(), null).hadCoupon(1));
		final long loot = bot.getLoot();
		ColdLife.couponWeapons(bot, giran, context, events);
		check("a second visit gives nothing more", (LivingGear.decode(bot.getGear()).get(LivingGear.Slot.WEAPON) == 11) && (bot.getLoot() == loot));

		final ColdBot old = bot(30, "Hunt", 1000L, 10L, 2L, 5000);
		old.setGear("weapon:10,chest:20,legs:21");
		ColdLife.couponWeapons(old, giran, context, new ArrayList<>());
		check("no coupon above level 25", !old.getQuests().hadCoupon(1) && "weapon:10,chest:20,legs:21".equals(old.getGear()));

		final ColdBot armed = bot(15, "Hunt", 1000L, 10L, 2L, 5000);
		armed.setGear("weapon:15,chest:20,legs:21");
		ColdLife.couponWeapons(armed, giran, context, new ArrayList<>());
		check("a bot whose weapon is stronger takes the free coupon weapon (rule 2) and keeps wearing its own (rule 1), then sells the weaker one", armed.getQuests().hadCoupon(1) && (LivingGear.decode(armed.getGear()).get(LivingGear.Slot.WEAPON) == 15) && (armed.getItems().held().getOrDefault(11, 0L) == 1L) && !ColdLife.keep(armed, storageContext(10, null)).containsKey(11));
	}

	static void testShadowCoupons() throws Exception
	{
		final ColdLife.Context context = couponContext(0L);
		// With coupons it swaps one for the shadow weapon instead of buying a weapon: it makes the trip for it, buys no sword.
		final ColdBot bot = bot(20, "Near Woods", 30_000L, 10L, 2L, 5000);
		bot.setGear("weapon:10,chest:20,legs:21");
		bot.getItems().takeIn(ColdLife.COUPON_D, 15L);
		final List<DecisionLog.Event> log = new ArrayList<>();
		ColdLife.advance(bot, 0L, 0L, context, log);
		check("a coupon and an exchange in town send it to town", ColdLife.ESCAPING.equals(bot.getActivity()) && log.stream().anyMatch(e -> e.text().contains("Can swap a Shadow Item Exchange Coupon for Shadow Item: Crimson Sword")));
		LivingTravelTest.runUntil(bot, 0L, context, log, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("it wears the shadow weapon", bot.getGear().contains("weapon:16") && !bot.getGear().contains("weapon:11"));
		check("and the coupon count drops by one", bot.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 14L);
		check("no weapon was bought with adena", log.stream().noneMatch(e -> e.text().startsWith("Bought Long Sword")));
		check("the weapon it took off is kept in its bag for when the shadow one wears out", bot.getItems().held().getOrDefault(10, 0L) == 1L);
		// FPC-549: a bot out of shots buys none at the grocer for the weapon it swaps away on the same visit, so none are sold back at a loss.
		final ColdBot dry = bot(20, "Near Woods", 30_000L, 0L, 2L, 5000);
		dry.setGear("weapon:10,chest:20,legs:21");
		dry.setSoulshots(0L);
		dry.getItems().takeIn(ColdLife.COUPON_D, 15L);
		final List<DecisionLog.Event> dryLog = new ArrayList<>();
		ColdLife.advance(dry, 0L, 0L, context, dryLog);
		LivingTravelTest.runUntil(dry, 0L, context, dryLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a bot out of shots that swaps a coupon buys no shots for its old weapon", dry.getGear().contains("weapon:16") && dryLog.stream().noneMatch(e -> e.text().startsWith("Shopped in") && e.text().contains("shots")));
		final ColdBot plain = bot(20, "Near Woods", 30_000L, 0L, 2L, 5000);
		plain.setGear("weapon:10,chest:20,legs:21");
		plain.setSoulshots(0L);
		final List<DecisionLog.Event> plainLog = new ArrayList<>();
		ColdLife.advance(plain, 0L, 0L, context, plainLog);
		LivingTravelTest.runUntil(plain, 0L, context, plainLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("one with no coupons buys its shots as before", plainLog.stream().anyMatch(e -> e.text().startsWith("Shopped in") && e.text().contains("soulshots")));
		// FPC-549: a coupon holder whose shadow weapon wore out, in a town with no exchange, buys no stop-gap for the way to the town that
		// swaps it, and keeps the shots it fired instead of selling them to the vendor.
		final ColdLife.Context betaOnly = couponContext(0L, "Beta");
		final ColdBot unarmed = bot(20, "Near Woods", 30_000L, 0L, 2L, 5000);
		unarmed.setGear("chest:20,legs:21");
		unarmed.setShotItem(1463);
		unarmed.setSoulshots(800L);
		unarmed.getItems().takeIn(ColdLife.COUPON_D, 5L);
		final List<DecisionLog.Event> unarmedLog = new ArrayList<>();
		ColdLife.advance(unarmed, 0L, 0L, betaOnly, unarmedLog);
		LivingTravelTest.runUntil(unarmed, 0L, betaOnly, unarmedLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("an unarmed coupon holder goes on to the town that swaps", unarmedLog.stream().anyMatch(e -> e.text().startsWith("Goes to Beta to swap")));
		check("with no stop-gap bought on the way", unarmedLog.stream().noneMatch(e -> e.text().startsWith("Wore no weapon")));
		check("and swaps there", unarmed.getGear().contains("weapon:16"));
		check("keeping the shots it fired", unarmedLog.stream().noneMatch(e -> e.text().contains("old shots")) && (unarmed.getShotItem() == 1463) && (unarmed.getSoulshots() == 800L));

		// When the shadow weapon wears out at the next visit, the next coupon replaces it. It goes to town for potions.
		final ColdBot worn = bot(20, "Near Woods", 30_000L, 0L, 2L, 5000);
		worn.setGear("weapon:16,chest:20,legs:21");
		worn.getItems().takeIn(ColdLife.COUPON_D, 14L);
		worn.setShadowMs(7_200_000L); // two hours hunted with it, past its 60 minutes
		final List<DecisionLog.Event> next = new ArrayList<>();
		final long now = 7_200_000L;
		ColdLife.advance(worn, now, 0L, context, next);
		LivingTravelTest.runUntil(worn, now, context, next, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a worn-out shadow weapon is noticed", next.stream().anyMatch(e -> e.text().endsWith("wore out")));
		check("and replaced from the next coupon", worn.getGear().contains("weapon:16") && (worn.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 13L));
		check("the wear counter starts again", worn.getShadowMs() == 0L);

		// FPC-562: only hunting wears it. Time on the road and in town adds nothing, so the same two hours not hunted leave it on.
		final ColdBot idle = bot(20, "Near Woods", 30_000L, 0L, 2L, 5000);
		idle.setGear("weapon:16,chest:20,legs:21");
		idle.getItems().takeIn(ColdLife.COUPON_D, 14L);
		idle.setShoppedAt(1L);
		final List<DecisionLog.Event> idleLog = new ArrayList<>();
		ColdLife.advance(idle, now, 0L, context, idleLog);
		LivingTravelTest.runUntil(idle, now, context, idleLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a shadow weapon not hunted with does not wear out", idleLog.stream().noneMatch(e -> e.text().endsWith("wore out")) && (idle.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 14L));
		idle.addShadowMs(90_000L);
		final ColdBot idleReloaded = bot(20, "Near Woods", 0L, 0L, 0L, 5000);
		idleReloaded.setStatsJson(idle.getStatsJson());
		check("the hunted time survives a restart", idleReloaded.getShadowMs() == 90_000L);

		// FPC-561: the wear is checked as the visit begins, so in a town with no exchange it goes on to swap in the same visit, not unarmed to its zone.
		final ColdBot midVisit = bot(20, "Near Woods", 30_000L, 0L, 2L, 5000);
		midVisit.setGear("weapon:16,chest:20,legs:21");
		midVisit.setShotItem(1463);
		midVisit.setSoulshots(800L);
		midVisit.getItems().takeIn(ColdLife.COUPON_D, 5L);
		midVisit.setShadowMs(7_200_000L);
		final List<DecisionLog.Event> midLog = new ArrayList<>();
		ColdLife.advance(midVisit, now, 0L, betaOnly, midLog);
		LivingTravelTest.runUntil(midVisit, now, betaOnly, midLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a shadow weapon that wears out in a town with no exchange", midLog.stream().anyMatch(e -> e.text().endsWith("wore out")));
		check("sends it on to swap in the same visit", midLog.stream().anyMatch(e -> e.text().startsWith("Goes to Beta to swap")) && midVisit.getGear().contains("weapon:16") && (midVisit.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 4L));

		// FPC-563: its old weapon stays in the bag as a spare while it wears a shadow one, and goes on when the shadow one wears out.
		final ColdBot spare = bot(20, "Near Woods", 30_000L, 0L, 2L, 5000);
		spare.setGear("weapon:16,chest:20,legs:21");
		spare.getItems().takeIn(11, 1L); // Long Sword
		spare.getItems().takeIn(10, 1L); // Short Sword, the weaker one
		final ColdLife.Context stored = storageContext(10, null); // what it keeps is weighed where it can store
		final Map<Integer, Long> kept = ColdLife.keep(spare, stored);
		check("a weaker spare weapon is sold while it wears a shadow one (rule 4)", !kept.containsKey(11) && !kept.containsKey(10));
		final ColdBot noShadow = bot(20, "Near Woods", 30_000L, 0L, 2L, 5000);
		noShadow.setGear("weapon:13,chest:20,legs:21");
		noShadow.getItems().takeIn(11, 1L);
		check("no spare is kept next to a normal weapon", !ColdLife.keep(noShadow, stored).containsKey(11));
		final List<DecisionLog.Event> spareLog = new ArrayList<>();
		spare.setShadowMs(7_200_000L);
		ColdLife.wearShadowWeapon(spare, now, context, spareLog);
		check("the spare goes on when the shadow weapon wears out", spare.getGear().contains("weapon:11") && spareLog.stream().anyMatch(e -> e.text().startsWith("Put on Long Sword")));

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
		LivingTravelTest.runUntil(better, 0L, context, keeps, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a weapon as strong as the shadow one keeps all its coupons and wears on", (better.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 15L) && (better.getItems().held().getOrDefault(16, 0L) == 0L) && better.getGear().contains("weapon:13"));
		// Its permanent weapon is lost (a shadow weapon worn out is the same): the next coupon is then used, once.
		final ColdBot lost = bot(20, "Near Woods", 30_000L, 10L, 2L, 5000);
		lost.setGear("weapon:10,chest:20,legs:21");
		lost.getItems().takeIn(ColdLife.COUPON_D, 15L);
		final List<DecisionLog.Event> lostLog = new ArrayList<>();
		ColdLife.advance(lost, 0L, 0L, context, lostLog);
		LivingTravelTest.runUntil(lost, 0L, context, lostLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a weaker weapon is replaced by one coupon", lost.getGear().contains("weapon:16") && (lost.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 14L));
		final ColdBot past = bot(45, "Near Woods", 30_000L, 10L, 2L, 5000);
		past.setGear("weapon:10,chest:20,legs:21");
		past.getItems().takeIn(ColdLife.COUPON_D, 15L);
		final List<DecisionLog.Event> pastLog = new ArrayList<>();
		ColdLife.advance(past, 0L, 0L, context, pastLog);
		// FPC-535: a bot below its grade's weapon holds back that weapon's price even while it saves for its next grade.
		final ZoneCatalog.Town alpha = context.catalog().town("Alpha");
		final ColdBot saver = bot(38, "Near Woods", 30_000L, 10L, 2L, 5000);
		saver.setGear("weapon:10,chest:20,legs:21");
		final List<LivingGear.Offer> dSword = List.of(new LivingGear.Offer(LivingTestFixtures.PIECES.get(13), 20_000L, true));
		check("below D grade nothing is held back (rule 6 holds the shadow weapon's price from C grade on)", ColdLife.weaponReserve(saver, alpha, context, dSword) == 0L);

		// FPC-533: a bot past D grade still swaps a D coupon while it wears a no-grade weapon, and keeps them once it wears a D one.
		LivingTravelTest.runUntil(past, 0L, context, pastLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a bot past D grade with a no-grade weapon swaps a D coupon", pastLog.stream().anyMatch(e -> e.text().startsWith("Swapped a Shadow Item Exchange Coupon for Shadow Item: Crimson Sword")) && past.getGear().contains("weapon:16") && (past.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 14L));
		final ColdBot pastD = bot(45, "Near Woods", 30_000L, 10L, 2L, 5000);
		pastD.setGear("weapon:13,chest:20,legs:21");
		pastD.getItems().takeIn(ColdLife.COUPON_D, 15L);
		final List<DecisionLog.Event> pastDLog = new ArrayList<>();
		ColdLife.advance(pastD, 0L, 0L, context, pastDLog);
		LivingTravelTest.runUntil(pastD, 0L, context, pastDLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a bot past D grade wearing a D weapon keeps all its D coupons", (pastD.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 15L) && pastD.getGear().contains("weapon:13"));
	}

	/** The Newbie Helper: the set by level and class, the trip to a guide town at no fee, and the hour. */
	static void testNewbieHelper() throws Exception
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
		final long visit = LivingTravelTest.runUntil(inGuide, 0L, context, log, b -> b.getNewbieBuffUntil() > 0L);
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
		LivingTravelTest.runUntil(far, 0L, context, hopLog, b -> b.getNewbieBuffUntil() > 0L);
		check("with no guide in town it takes the gatekeeper to the guide town for free", hopLog.stream().anyMatch(e -> e.text().equals("Took the Plain gatekeeper (free) to go to the Newbie Guide in Guide")) && hopLog.stream().noneMatch(e -> e.text().startsWith("Paid the")) && (far.getNewbieBuffUntil() > 0L));
		final ColdBot payer = bot(12, "Plain Field", 100_000L, 10L, 2L, 3000);
		payer.setClassId(18);
		payer.setTown("Plain");
		payer.setActivity(ColdLife.IN_TOWN);
		payer.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 1000L));
		final List<DecisionLog.Event> payLog = new ArrayList<>();
		LivingTravelTest.runUntil(payer, 0L, guideContext(0), payLog, b -> b.getNewbieBuffUntil() > 0L);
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

		// FPC-571: a raid member fetches the buffs before it sets off, when its level gets them and none are on.
		final ColdBot raider = bot(20, "Plain Field", 100_000L, 10L, 2L, 3000);
		raider.setClassId(18);
		final List<DecisionLog.Event> raidLog = new ArrayList<>();
		ColdLife.newbieBuffsForRaid(raider, 1_000L, raidLog);
		check("a raid member gets the buffs before the raid", (ColdLife.activeNewbieBuffs(raider, 2_000L).length > 0) && raidLog.stream().anyMatch(e -> e.text().equals("Got the Newbie Helper's buffs before the raid")));
		final List<DecisionLog.Event> againLog = new ArrayList<>();
		ColdLife.newbieBuffsForRaid(raider, 2_000L, againLog);
		ColdLife.newbieBuffsForRaid(high, 2_000L, againLog);
		check("not again while on, and none past the guide's levels", againLog.isEmpty() && (ColdLife.activeNewbieBuffs(high, 3_000L).length == 0));
	}

}
