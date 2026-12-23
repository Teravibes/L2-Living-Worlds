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

import org.l2jmobius.gameserver.livingpop.ClanGrudges;
import org.l2jmobius.gameserver.livingpop.ClassPath;
import org.l2jmobius.gameserver.livingpop.SkillPlanner;
import org.l2jmobius.gameserver.livingpop.BotTraits;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.livingpop.Revenge;
import org.l2jmobius.gameserver.livingpop.ColdRevenge;
import org.l2jmobius.gameserver.livingpop.PvpReferee;
import org.l2jmobius.gameserver.livingpop.SpotDisputeRules;
import org.l2jmobius.gameserver.livingpop.SpotDisputes;
import org.l2jmobius.gameserver.livingpop.ChestRules;
import org.l2jmobius.gameserver.livingpop.BotItems;
import org.l2jmobius.gameserver.livingpop.BotMounts;
import org.l2jmobius.gameserver.livingpop.ClanHooks;
import org.l2jmobius.gameserver.livingpop.ColdBot;
import org.l2jmobius.gameserver.livingpop.ColdLife;
import org.l2jmobius.gameserver.livingpop.ColdRisk;
import org.l2jmobius.gameserver.livingpop.CrowdRules;
import org.l2jmobius.gameserver.livingpop.ZoneYield;
import org.l2jmobius.gameserver.livingpop.DecisionLog;
import org.l2jmobius.gameserver.livingpop.TownCrowd;
import org.l2jmobius.gameserver.livingpop.HandoffPolicy;
import org.l2jmobius.gameserver.livingpop.TownErrands;
import org.l2jmobius.gameserver.livingpop.TownWalks;
import org.l2jmobius.gameserver.livingpop.TownWays;
import org.l2jmobius.gameserver.livingpop.TownLanes;
import org.l2jmobius.gameserver.livingpop.CounterSpots;
import org.l2jmobius.gameserver.livingpop.BeastFeeding;
import org.l2jmobius.gameserver.livingpop.PotionPlanner;
import org.l2jmobius.gameserver.livingpop.GrandBossEntry;
import org.l2jmobius.gameserver.livingpop.RaidPlanner;
import org.l2jmobius.gameserver.livingpop.GearOrders;
import org.l2jmobius.gameserver.livingpop.PlayerRequests;
import org.l2jmobius.gameserver.livingpop.ShotDemand;
import org.l2jmobius.gameserver.livingpop.TownStock;
import org.l2jmobius.gameserver.livingpop.WantedList;
import org.l2jmobius.gameserver.livingpop.GearRules;
import org.l2jmobius.gameserver.livingpop.GoalPlanner;
import org.l2jmobius.gameserver.livingpop.GoalRoute;
import org.l2jmobius.gameserver.livingpop.LivingChat;
import org.l2jmobius.gameserver.livingpop.LivingRoute;
import org.l2jmobius.gameserver.livingpop.BotParties;
import org.l2jmobius.gameserver.livingpop.LivingSupplies;
import org.l2jmobius.gameserver.livingpop.SupplyPlanner;
import org.l2jmobius.gameserver.livingpop.TravelConfig;
import org.l2jmobius.gameserver.livingpop.TravelLeg;
import org.l2jmobius.gameserver.livingpop.ForgeAreas;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneChooser;

/** Standalone Travel behavior characterizations. */
public class LivingTravelTest extends LivingTestFixtures
{
	/** The environment of a spot dispute pass: nobody busy, clans at war when asked, a war fight counted. */
	private static final class DisputeEnv implements SpotDisputes.Env
	{
		boolean war;
		double skirmish = 100.0;
		final Set<Long> busy = new HashSet<>();
		int warFights;
		int saves;

		@Override
		public boolean atWar(long clanA, long clanB)
		{
			return war;
		}

		@Override
		public boolean allied(long clanA, long clanB)
		{
			return false;
		}

		@Override
		public boolean onQuest(long botId)
		{
			return false;
		}

		@Override
		public boolean busy(long botId)
		{
			return busy.contains(botId);
		}

		@Override
		public double skirmishPercent()
		{
			return skirmish;
		}

		@Override
		public boolean warFight(ColdBot winner, ColdBot loser, String zone, long now)
		{
			warFights++;
			return true;
		}

		@Override
		public void save(ColdBot bot)
		{
			saves++;
		}
	}

	private static ColdBot disputer(long id, int level, long clan)
	{
		final ColdBot bot = bot(level, "Near Woods", 600L, 10L, 2L, 0);
		bot.setId(id);
		bot.setName("Disputer" + id);
		bot.setClanId(clan);
		bot.setTraits(new BotTraits(50, 50, 50, 10)); // calm: only a war makes it fight
		return bot;
	}

	private static ColdLife.Context crowdedContext() throws Exception
	{
		final ColdLife.Context base = context(0);
		base.occupancy().put("Near Woods", 99);
		return new ColdLife.Context(base.catalog(), base.supply(), base.travel(), base.priceBook(), base.occupancy(), base.random(), new ColdRisk.Params(0.3, 90_000L, 600_000L, 60_000L, 3_600_000L), base.expToNext(), base.classQuestMs(), base.skills(), base.gear(), base.combat(), null, null);
	}

	private static boolean avoids(ColdBot bot)
	{
		return "Near Woods".equals(bot.getRisk().avoidZone());
	}

	/** The bot-vs-bot dispute passes: the hot answer by the live zone, a hot unit left alone, and a loss applied once. */
	static void testSpotDisputes() throws Exception
	{
		final long now = 1_000_000L;
		final PvpReferee held = new PvpReferee(id -> id == 7L);
		check("a bot held in the real Olympiad queue is never free for a fight", !held.free(7L, now) && !held.tryMark(now, 7L, 8L) && held.free(8L, now));
		final PvpReferee ref = new PvpReferee();
		// Hot answer: the row zone is null (stale), the zone comes from the live body.
		final ColdBot owner = disputer(11, 40, 0L);
		final ColdBot intruder = disputer(12, 40, 0L);
		owner.setZone(null);
		intruder.setZone(null);
		owner.setHotLock(true);
		intruder.setHotLock(true);
		check("a hot answer to another zone is no dispute", SpotDisputes.answer(ref, owner, intruder, "Near Woods", "Far Hills", false, now, 3_600_000L) == null);
		check("and neither is one with no live zone", SpotDisputes.answer(ref, owner, intruder, null, null, false, now, 3_600_000L) == null);
		final SpotDisputeRules.Outcome answer = SpotDisputes.answer(ref, owner, intruder, "Near Woods", "Near Woods", false, now, 3_600_000L);
		final ColdRisk.State risk = intruder.getRisk();
		check("a hot intruder on the live zone leaves: it avoids the zone for the hour, with no fake death", (answer == SpotDisputeRules.Outcome.INTRUDER_YIELDS) && avoids(intruder) && (risk.avoidUntil() == (now + 3_600_000L)) && (risk.zoneDeaths() == 0) && (risk.deathZone() == null) && !avoids(owner));

		// A pass skips a unit that is hot (or busy in the handoff) and leaves the other alone with no rival.
		final ColdLife.Context life = crowdedContext();
		final ColdBot cold = disputer(21, 40, 0L);
		final ColdBot hot = disputer(22, 40, 0L);
		hot.setHotLock(true);
		final DisputeEnv env = new DisputeEnv();
		for (int seed = 0; seed < 20; seed++)
		{
			new SpotDisputes(new Random(seed), ref).pass(now + (seed * PvpReferee.FIGHT_PAUSE_MS), List.of(cold, hot), life, env);
		}
		check("a hot unit is never disputed, and its rival is not alone against it", !avoids(cold) && !avoids(hot) && (env.saves == 0));
		hot.setHotLock(false);
		env.busy.add(22L);
		new SpotDisputes(new Random(1), ref).pass(now, List.of(cold, hot), life, env);
		check("a bot the handoff holds (hot, going hot, in a player's party) is skipped too", !avoids(cold) && !avoids(hot));
		env.busy.clear();
		boolean marked = false;
		for (int seed = 0; (seed < 40) && !marked; seed++)
		{
			new SpotDisputes(new Random(seed), ref).pass(now + ((seed + 100) * PvpReferee.FIGHT_PAUSE_MS), List.of(cold, hot), life, env);
			marked = avoids(cold) || avoids(hot);
		}
		check("two cold solos in a full zone do dispute it: the weaker one avoids the zone, no fake death", marked && (avoids(hot) ? hot : cold).getRisk().zoneDeaths() == 0);

		// A war loss is applied once: a pair that already fought (the war skirmish pass) is not disputed again, and a dispute is not repeated.
		final ColdBot a = disputer(31, 40, 5L);
		final ColdBot b = disputer(32, 40, 6L);
		final DisputeEnv war = new DisputeEnv();
		war.war = true;
		final long later = now + (10_000L * PvpReferee.FIGHT_PAUSE_MS);
		ref.mark(31, later); // ClanWars.skirmishes fought it this pass
		for (int seed = 0; seed < 20; seed++)
		{
			new SpotDisputes(new Random(seed), ref).pass(later, List.of(a, b), life, war);
		}
		check("a pair that just skirmished is not put through a second loss", (war.warFights == 0) && !avoids(a) && !avoids(b));
		final long evenLater = later + (2 * PvpReferee.FIGHT_PAUSE_MS);
		for (int seed = 0; seed < 40; seed++)
		{
			new SpotDisputes(new Random(seed), ref).pass(evenLater, List.of(a, b), life, war);
		}
		check("a war fight in a dispute happens once, however many passes follow", war.warFights == 1);
		war.skirmish = 0.0;
		final ColdBot c = disputer(41, 40, 5L);
		final ColdBot d = disputer(42, 40, 6L);
		for (int seed = 0; seed < 40; seed++)
		{
			new SpotDisputes(new Random(seed), ref).pass(evenLater + (10_000L * PvpReferee.FIGHT_PAUSE_MS) + (seed * PvpReferee.FIGHT_PAUSE_MS), List.of(c, d), life, war);
		}
		check("with the skirmishes off, a war pair duels: no war fight", war.warFights == 1);
	}

	/** The cold PvP referee: one fight and one penalty per bot, whichever feature asks, and one odds function. */
	static void testPvpReferee() throws Exception
	{
		final long now = 1_000_000L;
		final Random dice = new Random(1);
		final PvpReferee ref = new PvpReferee();
		final ColdBot a = disputer(51, 40, 5L);
		final ColdBot b = disputer(52, 40, 6L);
		final ColdBot c = disputer(53, 40, 7L);
		check("the first source gets the fight", ref.fight(dice, now, List.of(a), List.of(b), 40, 0, 40, 0) != null);
		check("two sources asking for the same bot in one pass give one fight", (ref.fight(dice, now, List.of(c), List.of(a), 40, 0, 40, 0) == null) && (ref.fight(dice, now, List.of(b), List.of(c), 40, 0, 40, 0) == null));
		check("a failed ask claims nothing, and a penalty needs a free bot too", ref.free(53, now) && !ref.claim(now, List.of(b)) && ref.claim(now, List.of(c)) && !ref.claim(now, List.of(c)));
		check("the claim runs out after the pause", ref.free(51, now + PvpReferee.FIGHT_PAUSE_MS) && !ref.free(51, now + PvpReferee.FIGHT_PAUSE_MS - 1L));
		check("one odds function: the skirmish odds, a helper worth its levels", (PvpReferee.winChance(40, 0, 41, 0) == ClanGrudges.skirmishWinChance(40, 41)) && (PvpReferee.winChance(40, 1, 41, 0) == ClanGrudges.skirmishWinChance(40 + Revenge.HELPER_LEVELS, 41)) && (Revenge.winChance(40, 1, 41, 0) == PvpReferee.winChance(40, 1, 41, 0)));

		// War, dispute and revenge on one pair: one penalty. Revenge first (cold revenge needs PvP on), then a dispute and a "war skirmish" ask for the same two.
		final boolean pvpWas = FakePlayersConfig.PHANTOM_PVP_ENABLED;
		final boolean betweenWas = FakePlayersConfig.PHANTOM_PVP_BETWEEN_PHANTOMS;
		FakePlayersConfig.PHANTOM_PVP_ENABLED = true;
		FakePlayersConfig.PHANTOM_PVP_BETWEEN_PHANTOMS = true;
		final Random zero = new Random()
		{
			@Override
			protected int next(int bits)
			{
				return 0;
			}
		};
		final PvpReferee one = new PvpReferee();
		final ColdBot x = disputer(61, 40, 5L);
		final ColdBot y = disputer(62, 40, 6L);
		x.setExpIntoLevel(50_000L);
		y.setExpIntoLevel(50_000L);
		final long wall = 10_000_000L;
		x.getRevenge().killedBy(false, 62L, "Disputer62", wall - 1_000L, Revenge.DEFAULTS.ttlMs());
		final int revenge = new ColdRevenge(zero, row -> { }, (p, q) -> { }, (p, q) -> false, one).pass(now, wall, List.of(x, y), riskyContext(0.0, 0L));
		final DisputeEnv war = new DisputeEnv();
		war.war = true;
		for (int seed = 0; seed < 40; seed++)
		{
			new SpotDisputes(new Random(seed), one).pass(now, List.of(x, y), crowdedContext(), war);
		}
		check("revenge played the pair, so the dispute and the war fight leave it alone", (revenge == 1) && (war.warFights == 0) && !avoids(x) && !avoids(y) && (one.fight(dice, now, List.of(x), List.of(y), 40, 0, 40, 0) == null));
		check("the loser took exactly one death", (x.getDeaths() + y.getDeaths()) == 1);
		final PvpReferee two = new PvpReferee();
		final ColdBot p = disputer(71, 40, 5L);
		final ColdBot q = disputer(72, 40, 6L);
		p.setExpIntoLevel(50_000L);
		q.setExpIntoLevel(50_000L);
		p.getRevenge().killedBy(false, 72L, "Disputer72", wall - 1_000L, Revenge.DEFAULTS.ttlMs());
		int disputed = 0;
		for (int seed = 0; (seed < 40) && (war.warFights == 0); seed++)
		{
			new SpotDisputes(new Random(seed), two).pass(now, List.of(p, q), crowdedContext(), war);
		}
		disputed = war.warFights;
		check("a dispute that fought first leaves nothing for the revenge pass", (disputed == 1) && (new ColdRevenge(zero, row -> { }, (m, n) -> { }, (m, n) -> false, two).pass(now, wall, List.of(p, q), riskyContext(0.0, 0L)) == 0) && (p.getDeaths() + q.getDeaths() == 0));
		FakePlayersConfig.PHANTOM_PVP_ENABLED = pvpWas;
		FakePlayersConfig.PHANTOM_PVP_BETWEEN_PHANTOMS = betweenWas;

		// Hot PK strikes and hot revenge mark both bots when they begin; then every cold feature and the other hot one is refused.
		final PvpReferee hot = new PvpReferee();
		hot.mark(81, now);
		hot.mark(82, now);
		hot.mark(0, now); // a real player victim has no bot id: nothing is claimed
		check("a hot strike claims the striker and a bot victim for everyone", !hot.free(81, now) && !hot.free(82, now) && hot.free(0, now) && !hot.tryMark(now, 83, 82) && hot.free(83, now) && (hot.fight(dice, now, List.of(disputer(81, 40, 0L)), List.of(disputer(84, 40, 0L)), 40, 0, 40, 0) == null));
		// A hot war fight keeps its own 120 s gap, not the cold window.
		hot.mark(85, now, 120_000L);
		check("a hot war claim lasts its own gap", !hot.free(85, now + 119_999L) && hot.free(85, now + 120_000L));
		// A fight that did not happen gives its claim back.
		final ColdBot r1 = disputer(86, 40, 0L);
		final ColdBot r2 = disputer(87, 40, 0L);
		check("a skipped fight releases its bots", (hot.fight(dice, now, List.of(r1), List.of(r2), 40, 0, 40, 0) != null) && !hot.free(86, now));
		hot.release(List.of(r1, r2));
		check("and they are free again", hot.free(86, now) && hot.free(87, now));
		// tryMark is atomic: of many threads asking for one bot, one gets it.
		for (int round = 0; round < 50; round++)
		{
			final PvpReferee race = new PvpReferee();
			final java.util.concurrent.atomic.AtomicInteger winners = new java.util.concurrent.atomic.AtomicInteger();
			final List<Thread> threads = new ArrayList<>();
			for (int i = 0; i < 8; i++)
			{
				final Thread t = new Thread(() ->
				{
					if (race.tryMark(now, 90L, 91L))
					{
						winners.incrementAndGet();
					}
				});
				threads.add(t);
			}
			threads.forEach(Thread::start);
			for (Thread t : threads)
			{
				t.join();
			}
			if (winners.get() != 1)
			{
				check("tryMark gave one winner (round " + round + ", got " + winners.get() + ")", false);
			}
		}
		check("tryMark is atomic across 50 rounds of 8 threads", true);
		// The window is never shorter than a clan pass.
		PvpReferee.setPassMs(30 * 60_000L);
		check("a claim lasts at least a clan pass", PvpReferee.window() >= (30 * 60_000L));
		PvpReferee.setPassMs(300_000L);
		check("and at least the pause when passes are shorter", PvpReferee.window() == PvpReferee.FIGHT_PAUSE_MS);
	}

	/** Bot-vs-bot spot disputes: who yields and who fights. */
	static void testSpotDisputeRules()
	{
		final SpotDisputeRules.Outcome calm = SpotDisputeRules.decide(20, 40, 20, 40, false, false);
		check("two calm bots of one strength: the newcomer yields", calm == SpotDisputeRules.Outcome.INTRUDER_YIELDS);
		check("a PvP-minded owner fights for the spot", SpotDisputeRules.decide(80, 40, 20, 40, false, false) == SpotDisputeRules.Outcome.FIGHT);
		check("a PvP-minded intruder fights for it", SpotDisputeRules.decide(20, 40, 80, 40, false, false) == SpotDisputeRules.Outcome.FIGHT);
		check("clans at war fight even when both are calm", SpotDisputeRules.decide(10, 40, 10, 40, true, false) == SpotDisputeRules.Outcome.FIGHT);
		check("a much stronger intruder makes a calm owner give the spot up", SpotDisputeRules.decide(20, 40, 20, 44, false, false) == SpotDisputeRules.Outcome.OWNER_YIELDS);
		check("a stronger intruder fights back once the owner committed to attack", SpotDisputeRules.decide(20, 40, 20, 44, false, true) == SpotDisputeRules.Outcome.FIGHT);
		check("a slightly stronger intruder still yields to a committed owner", SpotDisputeRules.decide(20, 40, 20, 42, false, true) == SpotDisputeRules.Outcome.INTRUDER_YIELDS);
		check("the higher level wins a fight on the skirmish math", (PvpReferee.winChance(45, 0, 40, 0) > 0.5) && (PvpReferee.winChance(40, 0, 45, 0) < 0.5));
	}


	public static void main(String[] args) throws Exception
	{
		testSmoothedHuntRates();
		testCatalogParse();
		testDungeonsUnderTheSurface();
		testForgeHuntingArea();
		testSpotsFollowMovedMonsters();
		testGoalPlanner();
		testRolesAndPrices();
		testZoneChooser();
		testStarterSpillAndTinyZones();
		testSpotDisputeRules();
		testSpotDisputes();
		testPvpReferee();
		testTravelLeg();
		testTownTripWithScroll();
		testWalkWithoutScroll();
		testWalkToNearTownEdge();
		testAreaWalks();
		testAfkAndStuck();
		testPlannedMove();
		testErrandPosition();
		testStarterZone();
		testPopulationWipe();
		testGrandBossEntry();
		testColdRisk();
		testColdDeathAndRest();
		testWaryAfterDeath();
		testDryZonesShared();
		testLeaveBadZones();
		testLeaveAvoidedZoneWhenBroke();
		testRestedInTownAndSkillTrips();
		testGroundAvoidsAndPlannedAreas();
		testGoalRoute();
		testLivingChat();
		testStriderRiding();
		testDowntime();
		testTownCrowd();
		testCrowdRules();
		testDecisionGuardrails();
		testUnarmedWeaponVisit();
		testRateZoneAfterRestart();
		testIslands();
		testGiranOverflow();
		testRouteOverBridge();
		testRouteOntoDeck();
		testTownWalks();
		testTownErrands();
		testFreeTeleports();
		testWalkFrom();
		testStuckLadder();
		testNearestSpot();
		testPaidGatekeeperHop();
		testOlympiadStop();
		testOlympiadTrip();
		System.out.println("LivingTravelTest: " + (_checks - _failures) + "/" + _checks + " checks passed.");
		if (_failures > 0) { System.exit(1); }
	}

	static void testWalkFrom() throws Exception
	{
		// FPC-768: a zone with a walkFrom town is walked in from that town, never from its teleport's landing; another town's bot takes the gatekeeper to it.
		final ZoneCatalog walk = ZoneCatalog.parse(XML.replace("<zone name=\"Far Hills\" minLevel=\"15\" maxLevel=\"25\">", "<zone name=\"Far Hills\" minLevel=\"15\" maxLevel=\"25\" walkFrom=\"Alpha\">"));
		check("walkFrom is read", "Alpha".equals(walk.zone("Far Hills").walkFrom()) && (walk.zone("Near Woods").walkFrom() == null));
		final ZoneChooser.Choice fromAlpha = ZoneChooser.route(walk.zone("Far Hills"), walk.town("Alpha"), walk, 30);
		check("from its walkFrom town it walks, for nothing", (fromAlpha != null) && (fromAlpha.way() == ZoneChooser.Way.WALK) && (fromAlpha.fee() == 0L) && fromAlpha.arrival().equals(walk.town("Alpha").arrival()));
		final ZoneChooser.Choice fromBeta = ZoneChooser.route(walk.zone("Far Hills"), walk.town("Beta"), walk, 30);
		check("from another town the gatekeeper to its walkFrom town, then on foot", (fromBeta != null) && (fromBeta.way() == ZoneChooser.Way.GATEKEEPER) && (fromBeta.fee() == 1000L) && fromBeta.arrival().equals(walk.town("Alpha").arrival()));
		final ZoneChooser.Choice usual = ZoneChooser.route(catalog().zone("Far Hills"), catalog().town("Alpha"), catalog(), 30);
		check("without walkFrom its landing as before", (usual != null) && (usual.fee() == 2000L) && (usual.arrival().x() == 50000));
	}

	static void testFreeTeleports() throws Exception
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
	static void testAreaWalks() throws Exception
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

	static void testSmoothedHuntRates() throws Exception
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

	static void testCatalogParse() throws Exception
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

	// A Content Forge area becomes a zone as tools/build_living_zones.py makes one, and its ZONE row is the one
	// tools/combat_sim/build_zone_monsters.py + build_zone_combat.py --update-zones write for it (expected rows from that code run on this fixture).
	private static void testForgeHuntingArea() throws Exception
	{
		final ZoneCatalog catalog = ZoneCatalog.parse("<zones>" //
			+ "<town name=\"Alpha\" x=\"0\" y=\"0\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"0\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"100\" z=\"0\"/><route town=\"Beta\" fee=\"1000\"/></town>" //
			+ "<town name=\"Beta\" x=\"20000\" y=\"0\" z=\"0\"><gatekeeper npcId=\"3\" x=\"20100\" y=\"0\" z=\"0\"/><grocer npcId=\"4\" x=\"20000\" y=\"100\" z=\"0\"/><route town=\"Alpha\" fee=\"1000\"/></town>" //
			+ "<zone name=\"Near Woods\" minLevel=\"10\" maxLevel=\"20\"><teleport town=\"Beta\" x=\"6000\" y=\"0\" z=\"0\" fee=\"900\"/><teleport town=\"Alpha\" x=\"6000\" y=\"0\" z=\"0\" fee=\"500\"/><spot x=\"5000\" y=\"0\" z=\"0\"/></zone>" //
			+ "</zones>");
		final List<String> warnings = new ArrayList<>();
		final List<ForgeAreas.Area> areas = ForgeAreas.parse("{\"version\": 1, \"areas\": [" //
			+ "{\"id\": \"forge_area_9000_0\", \"name\": \"Goblin Hollow\", \"points\": [[8000, -1000], [10000, -1000], [10000, 1000], [8000, 1000]], \"zmin\": -300, \"zmax\": 100," //
			+ " \"npcs\": [{\"id\": 20001, \"count\": 3, \"respawn\": 60}, {\"id\": 20002, \"count\": 2, \"respawn\": 45}, {\"id\": 20003, \"count\": 1, \"respawn\": 0}, {\"id\": 30001, \"count\": 1, \"respawn\": 60}]}," //
			+ "{\"id\": \"forge_area_bad\", \"name\": \"No floor\", \"points\": [[0, 0], [10, 0], [10, 10]], \"npcs\": [{\"id\": 20001, \"count\": 1, \"respawn\": 60}]}]}", warnings::add);
		check("a forge file entry without its floor band is skipped with one warning", (areas.size() == 1) && (warnings.size() == 1) && warnings.get(0).contains("entry 2"));
		check("an unknown version adds nothing, with one warning", ForgeAreas.parse("{\"version\": 2, \"areas\": []}", warnings::add).isEmpty() && (warnings.size() == 2));
		final Map<Integer, ForgeAreas.Monster> stats = new HashMap<>(); // npc 30001 is not a monster, so it has no stats
		stats.put(20001, new ForgeAreas.Monster(40, 2000.0, 300.25, 200.05, 500.15, 250.35, 278.5, 3.995, 0.0125, 4.75, 1000.0, true, false));
		stats.put(20002, new ForgeAreas.Monster(41, 3000.0, 310.75, 210.45, 520.65, 260.25, 253.0, 4.4, 0.0, 5.0, 2001.0, false, true));
		stats.put(20003, new ForgeAreas.Monster(41, 1503.0, 100.0, 90.0, 200.0, 100.0, 300.0, 2.0, 0.5, -3.75, 1000.0, true, true));
		final List<Point> standing = List.of(new Point(9000, 0, -100), new Point(9100, 0, -100), new Point(9800, 500, -100));
		final ZoneCatalog.Zone zone = ForgeAreas.zone(areas.get(0), stats, standing, (x, y) -> 0, "Goblin Hollow", catalog, warnings::add);
		check("the area is a zone of its monsters only, by npc id", (zone != null) && zone.monsters().equals(List.of(new ZoneCatalog.Monster(20001, 3), new ZoneCatalog.Monster(20002, 2), new ZoneCatalog.Monster(20003, 1))));
		check("its band is its monsters' levels, three wide at least, and its own ground", (zone.minLevel() == 39) && (zone.maxLevel() == 41) && (zone.mobLevel() == 40.5) && "Goblin Hollow".equals(zone.ground()) && !zone.isStarter());
		check("its spots are where its monsters stand, 400 apart, the middle one first", zone.spots().equals(List.of(new Point(9000, 0, -100), new Point(9800, 500, -100))));
		check("it is entered from the nearest gatekeeper landing on its land, cheapest route first", (zone.teleports().size() == 2) && "Alpha".equals(zone.teleports().get(0).town()) && (zone.teleports().get(0).fee() == 500L) && zone.teleports().get(0).arrival().equals(new Point(6000, 0, 0)));
		final ZoneCatalog.Zone sampled = ForgeAreas.zone(areas.get(0), stats, List.of(), (x, y) -> -100, "Goblin Hollow", catalog, warnings::add);
		check("with no monster up its spots are sampled inside the outline at its floor band", (sampled != null) && !sampled.spots().isEmpty() && sampled.spots().stream().allMatch(p -> areas.get(0).inside(p.x(), p.y()) && (p.z() == -100)));
		check("ground outside its floor band gives no spots", ForgeAreas.zone(areas.get(0), stats, List.of(), (x, y) -> 900, "Goblin Hollow", catalog, warnings::add) == null);
		final Map<Integer, List<long[]>> respawns = new HashMap<>();
		respawns.put(20001, List.of(new long[] { 1, 30 }, new long[] { 2, 60 }));
		respawns.put(20002, List.of(new long[] { 2, 45 }));
		check("its zone model rows are the tool's, rounding half to even", ForgeAreas.combatRows(zone, stats, respawns).equals(List.of("ZONE\tGoblin Hollow\t39\t41\t40.5\t2250\t270.4\t185.2\t457.0\t228.6\t6.3\t2\t67\t1334\t3.4\t274\t3.8\t0.09", "ZUNDEAD\tGoblin Hollow\t0.500")));
	}

	// A tool moved or deleted a zone's monsters: spots still held stay, a spot whose monsters moved follows them on its ground, one with
	// nowhere to go is dropped, and a zone with no spot left is out for the run. A fixed spawn holds a spot within 3000 (and 800 in height),
	// a territory one within 3000 of its edge, as ColdGround.holds counts them.
	private static void testSpotsFollowMovedMonsters() throws Exception
	{
		final ZoneCatalog catalog = ZoneCatalog.parse("<zones>" //
			+ "<town name=\"Alpha\" x=\"0\" y=\"-20000\" z=\"0\"><gatekeeper npcId=\"1\" x=\"100\" y=\"-20000\" z=\"0\"/><grocer npcId=\"2\" x=\"0\" y=\"-19900\" z=\"0\"/></town>" //
			+ "<zone name=\"Old Wood\" minLevel=\"10\" maxLevel=\"20\"><spot x=\"1000\" y=\"0\" z=\"0\"/><spot x=\"5000\" y=\"0\" z=\"0\"/><spot x=\"1000\" y=\"4000\" z=\"0\"/><monster npcId=\"20100\" count=\"5\"/></zone>" //
			+ "<zone name=\"Empty Den\" minLevel=\"10\" maxLevel=\"20\"><spot x=\"30000\" y=\"0\" z=\"0\"/><monster npcId=\"20200\" count=\"5\"/></zone>" //
			+ "<zone name=\"Legacy\" minLevel=\"10\" maxLevel=\"20\"><spot x=\"50000\" y=\"0\" z=\"0\"/></zone>" //
			+ "</zones>");
		final ForgeAreas.Site fixed = new ForgeAreas.Site() // a stock spawn left where it was
		{
			@Override
			public boolean holds(Point spot)
			{
				return (spot.distance(new Point(1200, 0, 0)) <= 3000) && (Math.abs(spot.z()) <= 800);
			}

			@Override
			public List<Point> places()
			{
				return List.of(new Point(1200, 0, 0));
			}
		};
		final ForgeAreas.Site territory = new ForgeAreas.Site() // a group moved into the box 9000..10000 x 0..1000, one monster up in it
		{
			@Override
			public boolean holds(Point spot)
			{
				return Math.hypot(Math.max(0, Math.max(9000 - spot.x(), spot.x() - 10000)), Math.max(0, Math.max(0 - spot.y(), spot.y() - 1000))) <= 3000;
			}

			@Override
			public List<Point> places()
			{
				return List.of(new Point(9500, 500, 0));
			}
		};
		final List<String> log = new ArrayList<>();
		final ForgeAreas.Reconciled result = ForgeAreas.reconcile(catalog, zone -> "Old Wood".equals(zone.name()) ? List.of(fixed, territory) : List.of(), log::add);
		final ZoneCatalog.Zone wood = result.zones().stream().filter(z -> z.name().equals("Old Wood")).findFirst().orElse(null);
		check("a held spot stays, a moved one follows its monsters, one with nowhere to go 400 from the others is dropped", (wood != null) && wood.spots().equals(List.of(new Point(1000, 0, 0), new Point(9500, 500, 0))) && (result.movedSpots() == 1) && (result.droppedSpots() == 2));
		check("the moves are kept by zone, a dropped spot as null", result.moved().get("Old Wood").get(new Point(5000, 0, 0)).equals(new Point(9500, 500, 0)) && result.moved().get("Old Wood").containsKey(new Point(1000, 4000, 0)) && (result.moved().get("Old Wood").get(new Point(1000, 4000, 0)) == null) && !result.moved().get("Old Wood").containsKey(new Point(1000, 0, 0)));
		check("a zone with no spot left is out for the run, with one log line", result.zones().stream().noneMatch(z -> z.name().equals("Empty Den")) && (log.size() == 1) && log.get(0).contains("Empty Den"));
		check("a zone listing no monsters is left as it is, and only the zones that lost a spot are named", result.zones().stream().anyMatch(z -> z.name().equals("Legacy") && z.spots().equals(List.of(new Point(50000, 0, 0)))) && result.touched().equals(List.of("Old Wood", "Empty Den")));
		final List<String> warnings = new ArrayList<>();
		final List<ForgeAreas.Area> named = ForgeAreas.parse("{\"version\": 1, \"areas\": [" //
			+ "{\"id\": \"forge_area_1_1\", \"name\": \"Bad\\tname\", \"points\": [[0, 0], [10, 0], [10, 10]], \"zmin\": 0, \"zmax\": 1, \"npcs\": [{\"id\": 1, \"count\": 1, \"respawn\": 1}]}," //
			+ "{\"id\": \"forge\\narea\", \"name\": \"x\", \"points\": [[0, 0], [10, 0], [10, 10]], \"zmin\": 0, \"zmax\": 1, \"npcs\": [{\"id\": 1, \"count\": 1, \"respawn\": 1}]}," //
			+ "{\"id\": \"forge_area_2_2\", \"name\": \"Bell\\u0007 Hollow\", \"points\": [[0, 0], [10, 0], [10, 10]], \"zmin\": 0, \"zmax\": 1, \"npcs\": [{\"id\": 1, \"count\": 1, \"respawn\": 1}]}]}", warnings::add);
		check("a name with a tab falls back to the id, an id with a line break is skipped, other control characters are stripped", (named.size() == 2) && named.get(0).name().equals("forge_area_1_1") && named.get(1).name().equals("Bell Hollow") && (warnings.size() == 2));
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

	static void testGoalPlanner()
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

	static void testRolesAndPrices()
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

	/** FPC-479 and FPC-480: crowded newbie grounds send bots from level 5 to the fields around; a zone of a stray spawn or two is never picked for hunting. */
	static void testStarterSpillAndTinyZones() throws Exception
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
		// FPC-543: a zone of quest monsters only (Plague Zombie Grounds, nine Plague Zombies) is no hunting ground; mixed with enough others it still is.
		final ZoneCatalog plague = ZoneCatalog.parse("<zones>" //
			+ "<zone name=\"Zombie Field\" minLevel=\"13\" maxLevel=\"15\"><spot x=\"0\" y=\"0\" z=\"0\"/><monster npcId=\"27017\" count=\"9\"/></zone>" //
			+ "<zone name=\"Mixed Field\" minLevel=\"13\" maxLevel=\"15\"><spot x=\"0\" y=\"0\" z=\"0\"/><monster npcId=\"27017\" count=\"5\"/><monster npcId=\"20120\" count=\"3\"/></zone>" //
			+ "</zones>");
		check("without npc data quest monsters count like any other", ZoneChooser.huntable(plague.zone("Zombie Field")));
		ZoneChooser.setQuestMonsters(id -> id == 27017);
		try
		{
			check("a zone of quest monsters only is not huntable", !ZoneChooser.huntable(plague.zone("Zombie Field")));
			check("a zone with three huntable monsters beside its quest ones still is", ZoneChooser.huntable(plague.zone("Mixed Field")));
		}
		finally
		{
			ZoneChooser.setQuestMonsters(null);
		}
		final ZoneChooser.Choice allFull = ZoneChooser.choose(new ZoneChooser.Situation(6, "Human", null, alpha, 100_000L, Map.of("Home Field", 10, "Imp Hills", 20), 4), spill, null);
		check("with the fields full too it picks the least crowded real field, never the lone spawn", (allFull != null) && "Imp Hills".equals(allFull.zone().name()));
		final ZoneChooser.Choice stayLone = ZoneChooser.choose(new ZoneChooser.Situation(7, "Elf", spill.zone("Lone Spawn"), alpha, 100_000L, null, 4), spill, null);
		check("a bot in the lone spawn's zone moves on", (stayLone != null) && !"Lone Spawn".equals(stayLone.zone().name()));
	}

	static void testZoneChooser() throws Exception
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
		// A zone it can fight nothing in is worth 0 (not NaN): the band pays nothing, so it retreats to the zone below where it can fight.
		final ZoneChooser.Choice nothingToFight = ZoneChooser.choose(new ZoneChooser.Situation(22, "Elf", null, alpha, 100_000L, null, 0, null, false, true, null, zone -> "Near Woods".equals(zone.name()) ? 50.0 : 0.0), catalog, null);
		check("no zone that fits has anything it can fight (worth 0): it retreats to the zone below", "Near Woods".equals(nothingToFight.zone().name()));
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

	static void testTravelLeg()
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

	static void testTownTripWithScroll() throws Exception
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

	static void testWalkWithoutScroll() throws Exception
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
	static void testWalkToNearTownEdge()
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

	static void testAfkAndStuck() throws Exception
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

		// FPC-582: a bot on its class change quest takes no break in town either, and one already on a break cuts it short.
		final ColdBot quester = bot(15, "Near Woods", 20_000L, 0L, 1L, 5000);
		quester.setQuest(new ClassPath.Quest(ClassPath.Stage.HUNT, 0, Long.MAX_VALUE));
		ColdLife.advance(quester, 0L, 0L, afkContext, new ArrayList<>());
		ColdLife.advance(quester, 20_000L, 20_000L, afkContext, new ArrayList<>());
		final long questerErrandsEnd = quester.getLeg().endAt();
		ColdLife.advance(quester, questerErrandsEnd, questerErrandsEnd - 20_000L, afkContext, new ArrayList<>());
		check("a bot on its class change quest skips the AFK roll and heads out after its errands", ColdLife.TO_ZONE.equals(quester.getActivity()));
		final ColdBot breaker = bot(15, "Near Woods", 20_000L, 0L, 1L, 5000);
		ColdLife.advance(breaker, 0L, 0L, afkContext, new ArrayList<>());
		ColdLife.advance(breaker, 20_000L, 20_000L, afkContext, new ArrayList<>());
		final long breakerErrandsEnd = breaker.getLeg().endAt();
		ColdLife.advance(breaker, breakerErrandsEnd, breakerErrandsEnd - 20_000L, afkContext, new ArrayList<>());
		check("(the bot without a quest went AFK)", ColdLife.AFK.equals(breaker.getActivity()));
		breaker.setQuest(new ClassPath.Quest(ClassPath.Stage.HUNT, 0, Long.MAX_VALUE));
		final List<DecisionLog.Event> breakerEvents = new ArrayList<>();
		ColdLife.advance(breaker, breakerErrandsEnd + 1_000L, 1_000L, afkContext, breakerEvents);
		check("a bot on its class change quest cuts its AFK break short", ColdLife.TO_ZONE.equals(breaker.getActivity()) && breakerEvents.stream().anyMatch(e -> e.text().equals("Cuts its break short: it is on its class change quest and heads back out")));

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

	/** A move the plan decided is the move it makes from town; one that no longer makes sense falls back to the fresh pick and says so. */
	static void testPlannedMove() throws Exception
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

	static void testErrandPosition() throws Exception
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

	static void testStarterZone() throws Exception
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

	static void testGrandBossEntry()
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

	static void testColdRisk()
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

	static void testDryZonesShared() throws Exception
	{
		// FPC-546: the yield record on its own.
		final ZoneYield yield = new ZoneYield();
		yield.setParams(new ZoneYield.Params(true, 0.35, 60.0, 3_600_000L));
		yield.record("Far Hills", 0, 40L * 60_000L, 0L);
		check("too little hunting on record is no verdict yet", !yield.dry("Far Hills", 0L) && Double.isNaN(yield.killsPerMinute("Far Hills", 0L)));
		yield.record("Far Hills", 5, 40L * 60_000L, 0L);
		check("80 minutes for 5 kills is a dry zone", yield.dry("Far Hills", 0L));
		yield.record("Near Woods", 160, 80L * 60_000L, 0L);
		check("2 kills a minute is not", !yield.dry("Near Woods", 0L));
		check("an unknown zone is not", !yield.dry("Nowhere", 0L));
		yield.record("Far Hills", 0, 600L * 60_000L, 0L);
		check("the record holds at most four times the evidence", Math.abs(yield.minutes("Far Hills", 0L) - 240.0) < 0.01);
		check("and fades: after two half-lives of nobody hunting it opens again", yield.dry("Far Hills", 7_000_000L) && !yield.dry("Far Hills", 7_300_000L));
		yield.record("Far Hills", 200, 60L * 60_000L, 7_300_000L);
		check("and good hunting there keeps it open", !yield.dry("Far Hills", 7_300_000L));
		final ZoneYield copy = new ZoneYield();
		copy.setParams(yield.params());
		copy.decode(yield.encode() + "broken line\n");
		check("the record survives a restart", Math.abs(copy.minutes("Near Woods", 7_300_000L) - yield.minutes("Near Woods", 7_300_000L)) < 0.01);
		yield.setParams(new ZoneYield.Params(false, 0.35, 60.0, 3_600_000L));
		yield.record("Near Woods", 0, 600L * 60_000L, 7_300_000L);
		check("with the learning off no zone is dry", !yield.dry("Near Woods", 7_300_000L));

		// In the zone chooser: level 18 fits Near Woods (10 to 20) and Far Hills (15 to 25). With Near Woods dry, a bot leaving town takes Far Hills.
		final ColdLife.Context context = riskyContext(0.0, 1_000_000_000L);
		final ZoneYield shared = ColdLife.zoneYield();
		shared.clear();
		shared.setParams(ZoneYield.Params.defaults());
		try
		{
			for (int span = 0; span < 4; span++)
			{
				ColdLife.zoneHunted(bot(18, "Near Woods", 100_000L, 10L, 2L, 0), context.catalog().zone("Near Woods"), 0, 20L * 60_000L, 0L, context, new ArrayList<>());
			}
			check("bots that hunted Near Woods for 80 minutes with no kill make it dry for all", shared.dry("Near Woods", 1L));
			final ColdBot other = bot(18, "Near Woods", 100_000L, 10L, 2L, 0);
			other.setTown("Alpha");
			other.setActivity(ColdLife.IN_TOWN);
			other.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
			runUntil(other, 1L, context, new ArrayList<>(), b -> !ColdLife.IN_TOWN.equals(b.getActivity()));
			check("another bot leaving town goes to a zone that fits and is not dry", "Far Hills".equals(other.getZone()));
		}
		finally
		{
			shared.clear();
		}
	}

	static void testWaryAfterDeath() throws Exception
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

	/** FPC-624: a bot that avoids its zone but can pay for no other still leaves it, on foot to the nearest zone that fits. */
	static void testLeaveAvoidedZoneWhenBroke() throws Exception
	{
		final ColdLife.Context context = riskyContext(0.0, 1_000_000_000L);
		// Level 18, no adena, avoiding Near Woods (walkable, 10 to 20); the only other zone that fits, Far Hills (15 to 25), needs a 2,000 gatekeeper.
		final ColdBot broke = bot(18, "Near Woods", 0L, 10L, 0L, 5000);
		broke.setTown("Alpha");
		ColdLife.avoidZone(broke, "Near Woods", 0L, 3_600_000L);
		final List<DecisionLog.Event> events = new ArrayList<>();
		runUntil(broke, 1L, context, events, b -> !"Near Woods".equals(b.getZone()) || events.stream().anyMatch(e -> e.text().contains("Leaves Near Woods for")));
		check("FPC-624: a broke bot avoiding its zone leaves it for Far Hills on foot instead of hunting on there (" + events.stream().map(DecisionLog.Event::text).filter(t -> t.contains("zone") || t.contains("Moving")).limit(4).toList() + ")",
			events.stream().anyMatch(e -> e.text().contains("Leaves Near Woods for Far Hills")) || "Far Hills".equals(broke.getZone()));
	}

	/** FPC-627 and FPC-628: a bot leaves town rested, and a few waiting skills wait for a town visit made for anything else. */
	static void testRestedInTownAndSkillTrips() throws Exception
	{
		final ColdLife.Context context = riskyContext(0.0, 1_000_000_000L);
		final ColdBot tired = bot(18, "Near Woods", 100_000L, 10L, 2L, 0);
		tired.setTown("Alpha");
		tired.setSimHp(5);
		tired.setSimMp(3);
		tired.setActivity(ColdLife.TO_TOWN);
		tired.setLeg(TravelLeg.stay(new Point(0, 0, 0), 0L, 0L));
		runUntil(tired, 1L, context, new ArrayList<>(), b -> ColdLife.IN_TOWN.equals(b.getActivity()) || ColdLife.HUNTING.equals(b.getActivity()));
		check("FPC-627: a bot that reached town with 5 HP and 3 MP leaves it rested (" + tired.getSimHp() + ", " + tired.getSimMp() + ")", (tired.getSimHp() < 0) && (tired.getSimMp() < 0));
		final ColdBot learner = bot(30, "Near Woods", 100_000L, 10L, 2L, 0);
		final java.util.function.IntFunction<SkillPlanner.Entry> at = level -> new SkillPlanner.Entry(100 + level, 1, level, 100L, 0, 0L, false, 0, 1);
		check("FPC-628: three skills of its own level are not a trip of their own", !ColdLife.skillTripDue(learner, new SkillPlanner.Lesson(List.of(at.apply(30), at.apply(30), at.apply(29)), 300L, 0L, 0, 0, 0)));
		check("FPC-628: a skill that has waited three levels is", ColdLife.skillTripDue(learner, new SkillPlanner.Lesson(List.of(at.apply(30), at.apply(29), at.apply(27)), 300L, 0L, 0, 0, 0)));
		final List<SkillPlanner.Entry> big = new ArrayList<>();
		for (int i = 0; i < ColdLife.SKILL_TRIP_BIG; i++)
		{
			big.add(new SkillPlanner.Entry(200 + i, 1, 30, 100L, 0, 0L, false, 0, 1));
		}
		check("FPC-628: so is a batch of " + ColdLife.SKILL_TRIP_BIG + " skills", ColdLife.skillTripDue(learner, new SkillPlanner.Lesson(big, 1000L, 0L, 0, 0, 0)));
	}

	static void testLeaveBadZones() throws Exception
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

	/** Avoids are per ground (up to three, mixed with an area it was dry in), and a planned move to an area follows the avoids, the old names and the area-walk cooldown. */
	static void testGroundAvoidsAndPlannedAreas() throws Exception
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

	static void testGoalRoute() throws Exception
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

	static void testLivingChat()
	{
		check("a hunting bot says where it hunts", LivingChat.activity(ColdLife.HUNTING, "Ruins of Agony", null).equals("hunting in Ruins of Agony") && LivingChat.activity(null, null, null).equals("hunting"));
		check("a bot heading to town says so", LivingChat.activity(ColdLife.WALKING_TO_TOWN, "Ruins of Agony", "Gludio").equals("on the way to Gludio to sell loot and restock"));
		check("a bot heading out names its zone", LivingChat.activity(ColdLife.TO_ZONE, "Ant Nest", "Dion").equals("on the way to Ant Nest to hunt"));
		check("a bot at the trainer says where", LivingChat.activity(ColdLife.TRAINER, null, "Giran").equals("learning new skills at the trainer in Giran"));
	}

	static void testColdDeathAndRest() throws Exception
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
		final ZoneCatalog.Town where = ColdLife.diedHot(fallen, new ZoneCatalog.Point(100, 0, 0), false, 60_000L, deadly, fell);
		check("a hot death recovers in the nearest town", (where != null) && "Alpha".equals(where.name()) && ColdLife.DEAD.equals(fallen.getActivity()) && "Alpha".equals(fallen.getTown()));
		check("where it stood up, for the recovery time", (fallen.getX() == 100) && (fallen.getLeg().durationMs() == 90_000L) && (fallen.getDeaths() == 1) && (fallen.getExpIntoLevel() == 50_000L));
		check("a hot death is logged", fell.stream().anyMatch(e -> e.text().equals("Died in Near Woods while hot and went back to Alpha to recover")));
		ColdLife.advance(fallen, 150_000L, 90_000L, deadly, fell);
		check("then runs its errands", ColdLife.IN_TOWN.equals(fallen.getActivity()));

		// A hot bot that died inside a town names the town, and its hunting zone is not blamed for the death.
		final ColdBot townDeath = bot(15, "Near Woods", 20_000L, 10L, 2L, 5000);
		final List<DecisionLog.Event> townFell = new ArrayList<>();
		ColdLife.diedHot(townDeath, new ZoneCatalog.Point(100, 0, 0), true, 60_000L, deadly, townFell);
		check("a death in town is logged in the town", townFell.stream().anyMatch(e -> e.text().equals("Died in Alpha while hot and went back to Alpha to recover")));
		check("and does not count against its hunting zone", townDeath.getRisk().deathZone() == null);
	}

	/** Experimental rotating downtime: about DowntimePercent of the bots are off at a time, and an off bot hangs out in town until its stretch ends. */
	static void testDowntime() throws Exception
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

	/** A bot with a Dragon Bugle rides its walks outside a fight when that is faster, and the legs are timed at the strider's speed. */
	static void testStriderRiding() throws Exception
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

	/** Learned crowding, share before fighting, stickiness and the busy-hour memory (CrowdRules), and the chooser's stay. */
	static void testCrowdRules() throws Exception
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
		check("the busy hours are read and written at any speed (by the sim's hour), and off only with CrowdBusyHours off", CrowdRules.useBusyHours(true) && !CrowdRules.useBusyHours(false)
			&& (crowd.hourAt(day0 + evening, CrowdRules.useBusyHours(true)) >= 0) && (crowd.estimate(9L, "Low Field", 16, 0L, crowd.hourAt(day0 + evening, CrowdRules.useBusyHours(false))) == 8));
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

	static void testTownCrowd()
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

	static void testDecisionGuardrails() throws Exception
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

		// Treasure chests: the server's open chance, what Unlock costs, and whether a key pays.
		check("only the box ids are boxes, a mimic is not", ChestRules.isBox(18265) && ChestRules.isBox(18298) && !ChestRules.isBox(21801) && !ChestRules.isBox(18299));
		check("a deluxe key opens its own grade at 100% and loses 40 a grade off", (ChestRules.openChance(2229, 3, 35) == 100) && (ChestRules.openChance(2229, 3, 25) == 60) && (ChestRules.openChance(2229, 3, 15) == 20) && (ChestRules.openChance(2229, 3, 5) == 0));
		check("a box key opens its own grade at 60% and never goes below 0", (ChestRules.openChance(2065, 3, 35) == 60) && (ChestRules.openChance(2065, 3, 25) == 20) && (ChestRules.openChance(2065, 3, 15) == 0));
		check("Unlock always opens a box; the key items give their skill and level", (ChestRules.openChance(27, 5, 80) == 100) && (ChestRules.openChanceOf(6667, 35) == 100) && (ChestRules.openChanceOf(5199, 25) == 20) && (ChestRules.openChanceOf(1060, 35) == 0));
		check("Unlock spends the Thief Keys of its level", (ChestRules.unlockKeys(1) == 2) && (ChestRules.unlockKeys(14) == 17) && (ChestRules.unlockKeys(0) == 0) && (ChestRules.unlockKeys(15) == 0));
		check("a key pays when its chance of the loot beats its price, not when equal", ChestRules.pays(100, 500.0, 400L) && !ChestRules.pays(60, 500.0, 400L) && !ChestRules.pays(100, 400.0, 400L));
		final java.util.function.IntToLongFunction keyPrice = id -> (id == ChestRules.THIEF_KEY) ? 1000L : 100L;
		check("a bot with a fitting key opens with it", (ChestRules.best(Map.of(6667, 1L), 35, 0, 1000.0, keyPrice) != null) && (ChestRules.best(Map.of(6667, 1L), 35, 0, 1000.0, keyPrice).itemId() == 6667));
		check("a key too many grades off gives no way in", ChestRules.best(Map.of(6665, 1L), 55, 0, 1000.0, keyPrice) == null);
		check("Unlock opens when its Thief Keys are paid by the loot and held, not otherwise", (ChestRules.best(Map.of(ChestRules.THIEF_KEY, 5L), 35, 1, 5000.0, keyPrice).count() == 2) && (ChestRules.best(Map.of(ChestRules.THIEF_KEY, 5L), 35, 1, 1500.0, keyPrice) == null) && (ChestRules.best(Map.of(ChestRules.THIEF_KEY, 1L), 35, 1, 5000.0, keyPrice) == null));
		check("a bot keeps the keys of its level and Thief Keys only with Unlock", ChestRules.keeps(6667, 35, 0) && !ChestRules.keeps(6667, 65, 0) && ChestRules.keeps(ChestRules.THIEF_KEY, 50, 3) && !ChestRules.keeps(ChestRules.THIEF_KEY, 50, 0));
		check("a chest is met once a respawn, at most 6 an hour", (ChestRules.met(1, 3600L, 1.0) == 1.0) && (ChestRules.met(2, 7200L, 2.0) == 2.0) && (ChestRules.met(100, 3600L, 1.0) == 6.0) && (ChestRules.met(0, 3600L, 1.0) == 0.0));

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

	/** After a restart the zone of the averaged rates is unknown: the first zone is adopted and blends in, only a different zone reseeds. */
	static void testRateZoneAfterRestart() throws Exception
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

	/** The weapon an unarmed bot buys, through the whole town visit (weaponOffer, weaponHold, the paid quest stop). */
	static void testUnarmedWeaponVisit() throws Exception
	{
		final ColdLife.Context context = gearContext(); // no exchange in any town; the shop sells a Long Sword (5,000) and a Sword of D (50,000)
		// Little money: the cheapest usable weapon, even out of its reserve; the grocer does not spend its price on potions.
		final ColdBot stocked = bot(15, "Near Woods", 8_500L, 10L, 2L, 5000);
		stocked.setGear("chest:24,shield:30,ring1:41,ring2:41,neck:41");
		final List<DecisionLog.Event> stockedLog = new ArrayList<>();
		ColdLife.advance(stocked, 0L, 0L, context, stockedLog);
		check("an unarmed bot with potions still goes to town for a weapon it can afford", ColdLife.ESCAPING.equals(stocked.getActivity()) && stockedLog.stream().anyMatch(e -> e.text().contains("Can afford a better weapon: Long Sword")));
		final ColdBot poor = bot(15, "Near Woods", 5_300L, 0L, 2L, 5000);
		poor.setGear("chest:22,legs:23");
		final List<DecisionLog.Event> poorLog = new ArrayList<>();
		ColdLife.advance(poor, 0L, 0L, context, poorLog);
		runUntil(poor, 0L, context, poorLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("it buys it before the grocer's potions use the money, retail", poor.getGear().contains("weapon:11") && poorLog.stream().anyMatch(e -> e.text().startsWith("Bought Long Sword") && e.text().contains("for 5,000 adena")));

		// Plenty of money: the strongest weapon on sale, the Sword of D from another player, not the shop's Long Sword.
		final ColdBot rich = bot(40, "Near Woods", 200_000L, 10L, 2L, 5000);
		rich.setGear("chest:22,legs:23");
		final List<DecisionLog.Event> richLog = new ArrayList<>();
		ColdLife.advance(rich, 0L, 0L, context, richLog);
		runUntil(rich, 0L, context, richLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("with the money it buys the strongest weapon on sale, the player's Sword of D", rich.getGear().contains("weapon:13"));

		// A coupon holder in a town with no exchange (and no coupon weapon to compare) buys the strongest weapon on sale.
		final ColdBot coupons = bot(25, "Near Woods", 200_000L, 10L, 2L, 5000);
		coupons.setGear("chest:22,legs:23");
		coupons.getItems().takeIn(ColdLife.COUPON_D, 3L);
		final List<DecisionLog.Event> couponLog = new ArrayList<>();
		ColdLife.advance(coupons, 0L, 0L, context, couponLog);
		runUntil(coupons, 0L, context, couponLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("a coupon holder in a town that cannot swap buys the strongest weapon on sale", coupons.getGear().contains("weapon:13") && (coupons.getItems().held().getOrDefault(ColdLife.COUPON_D, 0L) == 3L));

		// Where it can swap a coupon, it swaps and buys no bridge.
		final ColdLife.Context exchange = couponContext(0L);
		final ColdBot swapper = bot(20, "Near Woods", 30_000L, 10L, 2L, 5000);
		swapper.setGear("chest:20,legs:21");
		swapper.getItems().takeIn(ColdLife.COUPON_D, 3L);
		final List<DecisionLog.Event> swapLog = new ArrayList<>();
		ColdLife.advance(swapper, 0L, 0L, exchange, swapLog);
		runUntil(swapper, 0L, exchange, swapLog, b -> ColdLife.TO_ZONE.equals(b.getActivity()));
		check("where the exchange swaps a coupon it buys no bridge", swapper.getGear().contains("weapon:16") && swapLog.stream().noneMatch(e -> e.text().startsWith("Bought Long Sword")));

		// Second-hand stock gone and no shop sells it at that price: nothing is charged for it, and the visit plans again without it.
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
			check("a second-hand weapon that is gone is not charged: the visit re-plans without it and buys the shop's one at once", lateLog.stream().noneMatch(e -> e.text().contains("second-hand")) && late.getGear().contains("weapon:11") && lateLog.stream().anyMatch(e -> e.text().equals("Bought Long Sword (weapon, no grade, P.Atk 30, +30) in Alpha for 5,000 adena")) && (late.getAdena() == 300L));
		}
		finally
		{
			ColdLife.setGearRules(null);
		}
	}

	static void testGiranOverflow() throws Exception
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

	static void testIslands() throws Exception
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

	/** FPC-333: live bots follow a town's street walks to the shops. */
	static void testStuckLadder() throws Exception
	{
		// The stuck watchdog: a hop at the first threshold, the escape one threshold later, nothing before.
		final long t = 180_000L;
		check("a live fishing trip keeps the spot it walks to (FPC-859)", HandoffPolicy.keepsLegWhileLive(ColdLife.FISHING));
		check("other legs still follow the live bot", !HandoffPolicy.keepsLegWhileLive(ColdLife.TO_ZONE) && !HandoffPolicy.keepsLegWhileLive(ColdLife.AFK) && !HandoffPolicy.keepsLegWhileLive(null));
		check("a departure not rolled yet rolls for fishing", !HandoffPolicy.fishingRolled(null, 5_000L, true) && !HandoffPolicy.fishingRolled(null, 5_000L, false));
		check("a live walker rolls once though its leg starts again every scan (FPC-860)", HandoffPolicy.fishingRolled(5_000L, 10_000L, true));
		check("a cold bot rolls again only for a new departure", HandoffPolicy.fishingRolled(5_000L, 5_000L, false) && !HandoffPolicy.fishingRolled(5_000L, 10_000L, false));
		check("not stuck long enough does nothing", HandoffPolicy.stuckAction(0, t - 1, t) == HandoffPolicy.StuckAction.NONE);
		check("the first threshold hops", HandoffPolicy.stuckAction(0, t, t) == HandoffPolicy.StuckAction.HOP);
		check("still stuck after the hop does nothing before a second threshold", HandoffPolicy.stuckAction(1, t - 1, t) == HandoffPolicy.StuckAction.NONE);
		check("a second threshold after the hop escapes", HandoffPolicy.stuckAction(1, t, t) == HandoffPolicy.StuckAction.ESCAPE);
		check("a watchdog that is off never acts", HandoffPolicy.stuckAction(1, 10 * t, 0) == HandoffPolicy.StuckAction.NONE);
		testHotMovementV2();
	}

	/** Hot hunting 2.0 phase 3 (FPC-734 to FPC-737): walking ways, stuck recovery, town lanes and counter spots. */
	static void testHotMovementV2() throws Exception
	{
		// FPC-735: recover first (twice per walk), then the hop, then the escape.
		final long t = 180_000L;
		check("V2: not stuck long enough does nothing", HandoffPolicy.stuckActionV2(0, t - 1, t, 0) == HandoffPolicy.StuckAction.NONE);
		check("V2: the first threshold recovers", HandoffPolicy.stuckActionV2(0, t, t, 0) == HandoffPolicy.StuckAction.RECOVER);
		check("V2: stuck after a recovery hops (out of sight) or escapes", HandoffPolicy.stuckActionV2(1, t, t, 1) == HandoffPolicy.StuckAction.HOP);
		check("V2: recoveries used up on this walk go straight to the hop", HandoffPolicy.stuckActionV2(0, t, t, HandoffPolicy.STUCK_RECOVERIES) == HandoffPolicy.StuckAction.HOP);
		check("V2: stuck after the hop escapes", HandoffPolicy.stuckActionV2(2, t, t, 2) == HandoffPolicy.StuckAction.ESCAPE);
		check("V2: a watchdog that is off never acts", HandoffPolicy.stuckActionV2(0, 10 * t, 0, 0) == HandoffPolicy.StuckAction.NONE);

		// FPC-734: a way from a landing (0,0) round a hill to a spot (10000,0).
		final String xml = "<ways><way zone=\"Hill: Area 1\" from=\"landing\" points=\"0,0,0 0,4000,100 5000,6000,200 10000,4000,300 10000,0,400\"/></ways>";
		final TownWays ways = TownWays.parse(xml);
		check("V2: a way is read", (ways.size() == 1) && (ways.ways().get(0).points().size() == 5));
		final List<Point> out = ways.wayFor(new Point(100, 100, 0), new Point(10200, 300, 400));
		check("V2: from the landing the way is walked from its start", (out != null) && out.get(0).equals(new Point(0, 0, 0)) && out.getLast().equals(new Point(10000, 0, 400)));
		final List<Point> back = ways.wayFor(new Point(9900, 100, 400), new Point(0, 0, 0));
		check("V2: the walk back follows the same way backward", (back != null) && back.get(0).equals(new Point(10000, 0, 400)) && back.getLast().equals(new Point(0, 0, 0)));
		final List<Point> joined = ways.wayFor(new Point(4900, 5700, 200), new Point(10000, 0, 400));
		check("V2: a bot halfway joins at the point beside it", (joined != null) && (joined.size() == 3) && joined.get(0).equals(new Point(5000, 6000, 200)));
		check("V2: a target far from the way's ends gets no way", ways.wayFor(new Point(100, 100, 0), new Point(30000, 30000, 0)) == null);
		check("V2: a bot far from the way gets no way", ways.wayFor(new Point(-8000, -8000, 0), new Point(10000, 0, 400)) == null);
		check("V2: a bot on another floor gets no way", ways.wayFor(new Point(100, 100, -2000), new Point(10000, 0, 400)) == null);
		check("V2: a bot nearly there gets no way", ways.wayFor(new Point(10000, 1500, 400), new Point(10000, 0, 400)) == null);
		check("V2: ways write and read back", TownWays.parse(TownWays.write(ways.ways(), "test")).ways().equals(ways.ways()));

		// FPC-736: lanes and giving way.
		for (long seed = 1; seed < 200; seed++)
		{
			final double side = TownLanes.side(seed);
			if ((Math.abs(side) > TownLanes.LANE_SPREAD) || (Math.abs(side) < TownLanes.LANE_MIN))
			{
				check("V2: lane side within 15 to 60 for seed " + seed, false);
			}
		}
		check("V2: a bot keeps one lane side", TownLanes.side(42) == TownLanes.side(42));
		final Point shifted = TownLanes.shift(new Point(0, 0, 0), new Point(100, 0, 0), new Point(200, 0, 0), 50.0);
		check("V2: a lane point moves sideways off an east walk", (shifted.x() == 100) && (Math.abs(shifted.y()) == 50));
		final double[] ahead = TownLanes.relative(0, 0, 1000, 0, 100, 10);
		check("V2: a bot 100 ahead and 10 to the side is in the way", TownLanes.inTheWay(ahead));
		check("V2: a bot behind is not in the way", !TownLanes.inTheWay(TownLanes.relative(0, 0, 1000, 0, -100, 0)));
		check("V2: a bot well to the side is not in the way", !TownLanes.inTheWay(TownLanes.relative(0, 0, 1000, 0, 100, 120)));
		check("V2: same way", TownLanes.sameWay(0.1, -0.1) && !TownLanes.sameWay(0.0, Math.PI));
		final Point aside = TownLanes.stepAside(0, 0, 0, 1000, 0, ahead[1]);
		check("V2: a step aside goes to the other side of the one in the way", (aside.x() > 0) && (Math.signum(aside.y()) == -Math.signum(TownLanes.shift(new Point(-1, 0, 0), new Point(0, 0, 0), new Point(1, 0, 0), ahead[1]).y())));

		// FPC-737: counter spots held one bot each.
		final CounterSpots counters = new CounterSpots();
		final Point grocer = new Point(1, 2, 3);
		final int a = counters.reserve(grocer, 3, 11L, 0L, 1000L);
		final int b = counters.reserve(grocer, 3, 12L, 0L, 1000L);
		final int c = counters.reserve(grocer, 3, 13L, 0L, 1000L);
		check("V2: three bots get three different spots", (a != b) && (b != c) && (a != c) && (a >= 0) && (b >= 0) && (c >= 0));
		check("V2: a fourth bot finds every spot held", counters.reserve(grocer, 3, 14L, 0L, 1000L) == -1);
		check("V2: a bot keeps its own spot", counters.reserve(grocer, 3, 12L, 99L, 2000L) == b);
		counters.release(grocer, 11L);
		check("V2: a spot let go is free again", counters.reserve(grocer, 3, 14L, 0L, 2000L) == a);
		check("V2: a hold not renewed runs out", counters.reserve(grocer, 3, 15L, 0L, 2000L + CounterSpots.HOLD_MS + 1) >= 0);
	}

	static void testNearestSpot() throws Exception
	{
		// A bot joining a party goes live beside the calm member nearest its own cold position, not the first in the list.
		final List<Point> calm = List.of(new Point(10_000, 0, 0), new Point(1_000, 500, 0), new Point(-3_000, 0, 0));
		check("the nearest calm member to the bot's cold spot is chosen", HandoffPolicy.nearestSpot(0, 0, calm) == 1);
		check("from the other side it is a different one", HandoffPolicy.nearestSpot(-5_000, 0, calm) == 2);
		check("no calm member gives none", HandoffPolicy.nearestSpot(0, 0, List.of()) == -1);
		// An unreachable fishing spot: the next nearest one not yet tried.
		final Point lakeA = new Point(100, 0, 0);
		final Point lakeB = new Point(900, 0, 0);
		final Point lakeC = new Point(5_000, 0, 0);
		final List<Point> lakes = List.of(lakeC, lakeB, lakeA);
		check("with none tried the nearest spot is picked", HandoffPolicy.nearestUntried(0, 0, lakes, List.of(), 9_000.0, p -> true).equals(lakeA));
		check("a tried spot is skipped for the next nearest", HandoffPolicy.nearestUntried(0, 0, lakes, List.of(lakeA), 9_000.0, p -> true).equals(lakeB));
		check("two tried leave the far one", HandoffPolicy.nearestUntried(0, 0, lakes, List.of(lakeA, lakeB), 9_000.0, p -> true).equals(lakeC));
		check("a spot beyond the walk distance is not taken", HandoffPolicy.nearestUntried(0, 0, lakes, List.of(lakeA, lakeB), 3_000.0, p -> true) == null);
		check("a spot across the water (not on its land) is not taken", HandoffPolicy.nearestUntried(0, 0, lakes, List.of(lakeA), 9_000.0, p -> !p.equals(lakeB)).equals(lakeC));
		check("every spot tried gives none", HandoffPolicy.nearestUntried(0, 0, lakes, List.of(lakeA, lakeB, lakeC), 9_000.0, p -> true) == null);
	}

	static void testPaidGatekeeperHop() throws Exception
	{
		// A TO_TOWN decision walks to the gatekeeper only when it is a paid teleport from a town to another one.
		check("a bot in a town that pays the gatekeeper to another town walks to the gatekeeper", HandoffPolicy.paidGatekeeperHop(ColdLife.IN_TOWN, "Alpha", "Beta"));
		check("so does one on a break or at a master", HandoffPolicy.paidGatekeeperHop(ColdLife.AFK, "Alpha", "Beta") && HandoffPolicy.paidGatekeeperHop(ColdLife.CLASS_MASTER, "Alpha", "Beta"));
		check("the free ride back from the race track does not", !HandoffPolicy.paidGatekeeperHop(ColdLife.RACE_TRACK, "Alpha", "Alpha"));
		check("a bot in the field with no scroll does not (it has no town to walk in)", !HandoffPolicy.paidGatekeeperHop(ColdLife.HUNTING, "Alpha", "Alpha") && !HandoffPolicy.paidGatekeeperHop(ColdLife.HUNTING, "Alpha", "Beta"));
		check("a trip that stays in the same town is not a gatekeeper hop", !HandoffPolicy.paidGatekeeperHop(ColdLife.IN_TOWN, "Alpha", "Alpha"));
		check("a scroll's cast is not one", !HandoffPolicy.paidGatekeeperHop(ColdLife.ESCAPING, "Alpha", "Beta") && !HandoffPolicy.paidGatekeeperHop(null, "Alpha", "Beta"));
	}

	static void testOlympiadStop() throws Exception
	{
		// The Grand Olympiad Manager of the town is a stop before the gatekeeper; a manager of another town is not.
		final Point grocer = new Point(0, 0, 0);
		final Point gatekeeper = new Point(800, 0, 0);
		final Point mine = new Point(1_500, 0, 0);
		final Point other = new Point(60_000, 0, 0);
		final ZoneCatalog.Town town = new ZoneCatalog.Town("Town", grocer, gatekeeper, grocer, Map.of(), Map.of());
		check("the manager standing in the town is found", mine.equals(TownErrands.managerNear(town, List.of(other, mine))));
		check("a manager of another town is not", TownErrands.managerNear(town, List.of(other)) == null);
		check("a town with no manager keeps the old behaviour (none)", TownErrands.managerNear(town, List.of()) == null);
		final List<Point> plan = TownErrands.withStop(List.of(grocer, gatekeeper), mine, gatekeeper);
		check("the manager comes before the gatekeeper", plan.equals(List.of(grocer, mine, gatekeeper)));
		check("it is not added twice", TownErrands.withStop(plan, mine, gatekeeper).equals(plan));
		check("with no gatekeeper stop it goes last", TownErrands.withStop(List.of(grocer), mine, null).equals(List.of(grocer, mine)));
	}

	static void testOlympiadTrip() throws Exception
	{
		// A pick makes the next out-of-fight plan a town visit; without one nothing changes.
		check("a hunter with nothing asked keeps hunting", HandoffPolicy.huntsOn(true, false, false, false));
		check("a pick for the Olympiad sends it to town", !HandoffPolicy.huntsOn(true, false, false, true));
		check("off-hours and emergencies still send it", !HandoffPolicy.huntsOn(true, true, false, false) && !HandoffPolicy.huntsOn(true, false, true, false));
		check("a plan that is not a hunt is not changed by it", !HandoffPolicy.huntsOn(false, false, false, false));
	}

	static void testTownErrands() throws Exception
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
		// A visit that buys from known shops goes to them, browses at most one other place, and ends at the gatekeeper.
		boolean buysFirst = true;
		boolean browsesOne = true;
		int browsed = 0;
		for (int i = 0; i < 500; i++)
		{
			final List<Point> plan = TownErrands.plan(town, List.of(weapons, grocer), random);
			buysFirst &= plan.contains(weapons) && plan.contains(grocer) && plan.get(plan.size() - 1).equals(gatekeeper) && !plan.contains(far) && (new java.util.HashSet<>(plan).size() == plan.size());
			browsesOne &= (plan.size() >= 3) && (plan.size() <= 4);
			browsed += (plan.size() == 4) ? 1 : 0;
		}
		check("a visit that buys at the weapon shop and grocer goes to both, no far shop, gatekeeper last", buysFirst);
		check("and browses at most one other place (" + browsed + " of 500 did)", browsesOne && (browsed > 250) && (browsed < 450));
		check("a visit with no known purchase is the usual random one", TownErrands.plan(town, List.of(), random).size() >= 2);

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

	static void testTownWalks() throws Exception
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
	static void testRouteOntoDeck()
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

	static void testRouteOverBridge()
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

	static void testPopulationWipe()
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

	static long runUntil(ColdBot bot, long now, ColdLife.Context context, List<DecisionLog.Event> events, Predicate<ColdBot> done)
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

	static void throughTown(ColdBot bot, ColdLife.Context context, List<DecisionLog.Event> events)
	{
		final boolean[] visited = new boolean[1];
		runUntil(bot, 0L, context, events, b ->
		{
			visited[0] |= ColdLife.IN_TOWN.equals(b.getActivity());
			return visited[0] && ColdLife.HUNTING.equals(b.getActivity());
		});
	}

	static List<String> toDungeon(ColdBot bot, ColdLife.Context context, List<DecisionLog.Event> events)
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
}
