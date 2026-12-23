package org.l2jmobius.gameserver.livingpop;

import static org.l2jmobius.gameserver.livingpop.LivingPopulationFixture.*;
import java.nio.file.Path;
import java.util.Map;
import java.util.Random;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.item.EtcItem;

/** Existing world adapters on native bot/economy state with isolated service inputs. */
public class LivingPopulationWorldActivitiesTest
{
	private static ClanGoalDirector.Host clanHost(Manager manager, ColdLife.Context life) throws Exception
	{
		try
		{
			Class<?> type = Class.forName(LivingPopulationManager.class.getName() + "$ClanHost");
			var constructor = type.getDeclaredConstructor(LivingPopulationManager.class, ColdLife.Context.class); constructor.setAccessible(true);
			return (ClanGoalDirector.Host) constructor.newInstance(manager, life);
		}
		catch (ClassNotFoundException moved)
		{
			Object owner = get(manager, "_worldActivities"); var method = owner.getClass().getDeclaredMethod("clanHost", ColdLife.Context.class); method.setAccessible(true);
			return (ClanGoalDirector.Host) method.invoke(owner, life);
		}
	}
	private static void clans(Path root) throws Exception
	{
		Manager manager = manager(root); freezeTime(1_800_000_000_000L); EconomyLedger.get().clear();
		set(manager, "_storage", null); set(manager, "_gear", null);
		ClanGoalDirector.Host host = clanHost(manager, null);
		check(host.life() == null && host.raids() == null, "clan adapter disabled life/raid guard");
		check(host.traderPrice(999) == 0 && host.shopPrice(999) == 0, "disabled storage and shop price");
		check(host.stockSellers(999).isEmpty(), "unknown stock item ignored");
		ColdLife.Context life = new ColdLife.Context(null, null, null, null, Map.of(), new Random(1));
		host = clanHost(manager, life); check(host.life() == life, "captures same per-pass context reference");
		RaidDirector raids = new RaidDirector(new Random(2), null); set(manager, "_raids", raids);
		check(host.raids() == null, "raids unavailable without gear");
		set(manager, "_gear", new GearCatalog(false, 5)); check(host.raids() == raids, "live gear gate enables same raid director");
		set(manager, "_gear", null); check(host.raids() == null, "live gear disable observed");
		ColdLife.Storage storage = (ColdLife.Storage) java.lang.reflect.Proxy.newProxyInstance(ColdLife.Storage.class.getClassLoader(), new Class<?>[] {ColdLife.Storage.class}, (p,m,a) -> m.getName().equals("traderPrice") ? 79L : null);
		set(manager, "_storage", storage); check(host.traderPrice(999) == 79, "reads current storage collaborator");
		set(manager, "_storage", null); check(host.traderPrice(999) == 0, "does not retain replaced storage");
		EtcItem item = allocate(EtcItem.class); set(item, "_itemId", 999); set(item, "_referencePrice", 100); ItemData.items.put(999, item);
		TownStock stock = (TownStock) get(manager, "_townStock"); stock.add("Town", TownStock.TRADER, 999, 10); stock.add("Town", 22, 999, 4);
		PlayerRequests requests = (PlayerRequests) get(manager, "_requests"); requests.open(99, "Buyer", 20, 777, Map.of(999, 3L), LivingClock.now());
		var sellers = host.stockSellers(999); check(sellers.size() == 1 && sellers.getFirst().count() == 7, "player reservation excluded from trader-only sellers");
		check(sellers.getFirst().unitPrice() == GearCrafting.stockPrice(100L) && sellers.getFirst().source() == ClanGoals.Source.TOWN_STOCK, "seller source and price unchanged");
		Object receipt = host.takeStock("Town", 999, 2); check(stock.count("Town", TownStock.TRADER, 999) == 8 && stock.count("Town", 22, 999) == 4, "clan purchase takes only trader inventory");
		host.restoreStock(receipt); check(stock.count("Town", TownStock.TRADER, 999) == 10, "receipt restores failed delivery");
		host.restoreStock(new Object()); check(stock.count("Town", TownStock.TRADER, 999) == 10, "unknown receipt ignored");
		host.stockSold("Town", 999, 2); check(EconomyLedger.get().moves("Town", 3_600_000L, LivingClock.now()).get(EconomyLedger.Move.SOLD_TO_BOT)[0] == 2, "successful delivery ledger movement");
		requests.open(98, "Second", 20, 777, Map.of(999, 8L), LivingClock.now()); check(host.stockSellers(999).isEmpty(), "fully reserved stock unavailable");
		set(item, "_referencePrice", 0); check(host.stockSellers(999).isEmpty(), "unpriced item unavailable");
		System.out.println("OBS:clan-host:trader=" + stock.count("Town", TownStock.TRADER, 999) + ":other=" + stock.count("Town", 22, 999) + ":sold=2");
	}
	public static void main(String[] args) throws Exception
	{
		clans(Path.of(System.getProperty("lw.test.root")));
		quests(Path.of(System.getProperty("lw.test.root")).resolve("quests"));
		festivals(Path.of(System.getProperty("lw.test.root")).resolve("festivals"));
		fishing(Path.of(System.getProperty("lw.test.root")).resolve("fishing"));
		olympiad(Path.of(System.getProperty("lw.test.root")).resolve("olympiad"));
		signsAndRelease(Path.of(System.getProperty("lw.test.root")).resolve("signs"));
		System.out.println("World activities: " + checks + " checks passed");
	}
	@SuppressWarnings("unchecked")
	private static void signsAndRelease(Path root) throws Exception
	{
		Manager manager = manager(root); freezeTime(1_800_000_000_000L);
		org.l2jmobius.gameserver.model.sevensigns.SevenSignsAutoClose.manual = false;
		check(manager.strifeHolder() == 2, "scheduled Strife owner comes from stock service");
		org.l2jmobius.gameserver.model.sevensigns.SevenSignsAutoClose.manual = true;
		StrifeContest strife = (StrifeContest) get(manager, "_strife"); check(manager.strifeHolder() == strife.holder(), "manual Strife owner comes from same contest");
		org.l2jmobius.gameserver.model.actor.Player player = allocate(org.l2jmobius.gameserver.model.actor.Player.class); set(player, "_objectId", 99);
		String before = strife.encode(); manager.onStonesExchanged(player, 100);
		check(strife.encode().equals(before), "unstarted population ignores exchanged stones");
		((java.util.concurrent.atomic.AtomicBoolean) get(manager, "_started")).set(true);
		manager.onStonesExchanged(null, 100); manager.onStonesExchanged(player, 0); manager.onStonesExchanged(player, -1);
		check(strife.encode().equals(before), "invalid exchange inputs ignored");
		org.l2jmobius.gameserver.model.sevensigns.SevenSignsAutoClose.manual = false; manager.onStonesExchanged(player, 100);
		check(strife.encode().equals(before), "scheduled cycle does not alter manual contest");
		org.l2jmobius.gameserver.model.sevensigns.SevenSignsAutoClose.manual = true; int reads = org.l2jmobius.gameserver.model.sevensigns.SevenSigns.cabalReads;
		manager.onStonesExchanged(player, 100); check(strife.leader() == 1 && org.l2jmobius.gameserver.model.sevensigns.SevenSigns.cabalReads == reads + 1, "manual exchange uses native cabal exactly once");
		check(strife.encode().contains("-99"), "player contributor keeps negative character identity");
		ColdBot ordinary = bot(1), active = bot(2), orphan = bot(3);
		ZoneCatalog.Point at = new ZoneCatalog.Point(0, 0, 0); active.setActivity(ColdLife.CLAN_QUEST); active.setLeg(TravelLeg.stay(at, LivingClock.now(), 1000)); orphan.setActivity(ColdLife.CLAN_QUEST); orphan.setLeg(TravelLeg.stay(at, LivingClock.now(), 1000));
		bots(manager).addAll(java.util.List.of(ordinary, active, orphan));
		check((Integer) managerCall(manager, "castleOf", new Class<?>[] {ColdBot.class}, ordinary) == SevenSignsRules.NO_CASTLE, "clanless castle lookup avoids clan service");
		LivingClans clans = new LivingClans(new Random(1), new ColdBotDao(), null);
		Class<?> runType = Class.forName(LivingClans.class.getName() + "$QuestRun"); Object run = allocate(runType); set(run, "members", java.util.List.of(active));
		((Map<Integer, Object>) get(clans, "_runs")).put(1, run);
		managerCall(manager, "releaseClanQuests", new Class<?>[] {LivingClans.class}, clans);
		check(active.getActivity().equals(ColdLife.CLAN_QUEST) && active.getLeg() != null, "active clan quest keeps its hold");
		check(orphan.getActivity().equals(ColdLife.HUNTING) && orphan.getLeg() == null, "orphan clan quest releases to hunting");
		check(ordinary.getActivity().equals(ColdLife.HUNTING), "ordinary bot not changed by quest release");
		managerCall(manager, "releaseClanQuests", new Class<?>[] {LivingClans.class}, new Object[] {null});
		check(active.getActivity().equals(ColdLife.HUNTING) && active.getLeg() == null, "disabling clans releases remaining quest hold");
		org.l2jmobius.gameserver.model.clan.Clan clan = allocate(org.l2jmobius.gameserver.model.clan.Clan.class); ordinary.setClanId(7);
		check((Integer) managerCall(manager, "castleOf", new Class<?>[] {ColdBot.class}, ordinary) == SevenSignsRules.NO_CASTLE, "missing stock clan has no castle");
		org.l2jmobius.gameserver.data.sql.ClanTable.clans.put(7, clan); set(clan, "_castleId", 1);
		check((Integer) managerCall(manager, "castleOf", new Class<?>[] {ColdBot.class}, ordinary) == SevenSignsRules.CLAN_CASTLE, "native clan castle takes precedence");
		set(clan, "_castleId", 0); set(clan, "_allyId", 9);
		org.l2jmobius.gameserver.model.clan.Clan ally = allocate(org.l2jmobius.gameserver.model.clan.Clan.class); set(ally, "_castleId", 2); org.l2jmobius.gameserver.data.sql.ClanTable.allies = java.util.List.of(ally);
		check((Integer) managerCall(manager, "castleOf", new Class<?>[] {ColdBot.class}, ordinary) == SevenSignsRules.ALLY_CASTLE, "native allied castle recognized");
		set(ally, "_castleId", 0); check((Integer) managerCall(manager, "castleOf", new Class<?>[] {ColdBot.class}, ordinary) == SevenSignsRules.NO_CASTLE, "alliance without castle grants no ownership");
		check(managerCall(manager, "mammonAt", new Class<?>[] {int.class}, 1) == null, "unspawned Mammon absent");
		var spawn = new org.l2jmobius.gameserver.model.spawns.AutoSpawnHandler.AutoSpawnInstance();
		org.l2jmobius.gameserver.model.actor.Npc gone = allocate(org.l2jmobius.gameserver.model.actor.Npc.class), decayed = allocate(org.l2jmobius.gameserver.model.actor.Npc.class), present = allocate(org.l2jmobius.gameserver.model.actor.Npc.class);
		set(decayed, "_isSpawned", true); set(decayed, "_isDecayed", true); set(present, "_isSpawned", true); set(present, "_location", new org.l2jmobius.gameserver.model.Location(11, 22, 33));
		spawn.npcs.addAll(java.util.List.of(gone, decayed, present)); org.l2jmobius.gameserver.model.spawns.AutoSpawnHandler.spawns = java.util.List.of(spawn);
		check(managerCall(manager, "mammonAt", new Class<?>[] {int.class}, 1).equals(new ZoneCatalog.Point(11, 22, 33)), "Mammon lookup skips unspawned/decayed native actors and uses first present coordinates");
		set(present, "_isDecayed", true); check(managerCall(manager, "mammonAt", new Class<?>[] {int.class}, 1) == null, "decayed Mammon absent");
		System.out.println("OBS:signs:" + strife.encode().replace('\n', '|') + ":released=" + active.getActivity() + ":" + orphan.getActivity());
	}
	@SuppressWarnings("unchecked")
	private static void olympiad(Path root) throws Exception
	{
		Manager manager = manager(root); freezeTime(1_800_000_000_000L);
		var calls = org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.calls; calls.clear();
		ColdBot bot = bot(1); bot.setNoble(true); bot.setCharId(101); bots(manager).add(bot);
		ColdBot hot = bot(2); hot.setNoble(true); hot.setCharId(102); hot.setHotLock(true); bots(manager).add(hot);
		ColdBot plain = bot(3); plain.setCharId(103); bots(manager).add(plain);
		final int[] saves = {0}; set(manager, "_dao", new ColdBotDao() { @Override public boolean update(ColdBot value) { saves[0]++; return true; } });
		org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.passes.put(101, new int[] {6651, 7});
		org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.passes.put(102, new int[] {6651, 9});
		call(manager, "olympiadClaims");
		check(bot.getItems().carried().get(6651) == 7 && saves[0] == 1, "cold noble receives pass reward and saves once");
		check(!calls.contains("passes:102") && !calls.contains("passes:103"), "hot/non-noble skip pass claims");
		int before = calls.size(); call(manager, "olympiadClaims"); check(calls.size() == before, "pass claims obey hourly throttle");
		set(manager, "_olympiadClaimAt", 0L); call(manager, "olympiadClaims"); check(bot.getItems().carried().get(6651) == 7 && saves[0] == 1, "claim retry does not duplicate item or save");
		hot.setHotLock(false); set(manager, "_olympiadClaimAt", 0L); call(manager, "olympiadClaims");
		check(hot.getItems().carried().get(6651) == 9 && saves[0] == 2, "deferred hot claim succeeds once cold");
		Class<?> raidType; Object raidOwner;
		try { raidType = Class.forName(LivingPopulationManager.class.getName() + "$RaidHost"); raidOwner = manager; }
		catch (ClassNotFoundException moved) { raidType = Class.forName("org.l2jmobius.gameserver.livingpop.LivingPopulationRaidRuntime$RaidHost"); raidOwner = get(manager, "_raidRuntime"); }
		var constructor = raidType.getDeclaredConstructor(raidType.getEnclosingClass(), ZoneCombat.class); constructor.setAccessible(true); Object raidHost = constructor.newInstance(raidOwner, ZoneCombat.off());
		ColdLife.Context life = new ColdLife.Context(null, null, null, null, Map.of(), new Random(1));
		org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.competition = false;
		managerCall(manager, "olympiadTick", new Class<?>[] {ColdLife.Context.class, raidType}, life, raidHost); call(manager, "olympiadHotTick");
		check((Long) get(manager, "_olympiadRoundAt") == 0 && (Long) get(manager, "_olympiadHotAt") == 0, "closed competition does not consume round clocks");
		org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.competition = true;
		set(manager, "_olympiadRoundAt", System.currentTimeMillis()); set(manager, "_olympiadHotAt", System.currentTimeMillis()); before = calls.size();
		managerCall(manager, "olympiadTick", new Class<?>[] {ColdLife.Context.class, raidType}, life, raidHost); call(manager, "olympiadHotTick");
		check(calls.size() == before, "hot and paper rounds throttle before touching entrants");
		check(!manager.isOlympiadHeld(bot.getId()), "unclaimed bot not held for Olympiad");
		set(manager, "_olympiadHotAt", 0L); bots(manager).clear(); call(manager, "olympiadHotTick");
		check((Long) get(manager, "_olympiadHotAt") > 0 && ((java.util.Set<Long>) get(manager, "_olympiadHotIds")).isEmpty(), "empty hot cycle advances original clock");
		bots(manager).add(bot); ColdHeroes.setEnabled(true); org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.heroes.put(101, ColdHeroes.UNCLAIMED);
		managerCall(manager, "olympiadHero", new Class<?>[] {ColdBot.class, ColdLife.Context.class}, bot, life);
		check(((java.util.Set<ColdBot>) get(manager, "_coldHeroes")).contains(bot) && calls.contains("claimHero:101:0"), "unclaimed hero claimed and retained in cold hero set");
		long claims = calls.stream().filter(c -> c.startsWith("claimHero:")).count(); managerCall(manager, "olympiadHero", new Class<?>[] {ColdBot.class, ColdLife.Context.class}, bot, life);
		check(calls.stream().filter(c -> c.startsWith("claimHero:")).count() == claims, "hero claim replay not duplicated");
		org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.heroes.put(101, ColdHeroes.NONE); managerCall(manager, "olympiadHero", new Class<?>[] {ColdBot.class, ColdLife.Context.class}, bot, life);
		check(!((java.util.Set<ColdBot>) get(manager, "_coldHeroes")).contains(bot), "hero expiry removes cold hero membership");
		ColdHeroes.setEnabled(false); before = calls.size(); managerCall(manager, "olympiadHero", new Class<?>[] {ColdBot.class, ColdLife.Context.class}, bot, life); call(manager, "coldHeroShout"); check(calls.size() == before, "heroes disabled produces no service work or shout");
		System.out.println("OBS:olympiad:passes=" + bot.getItems().carried().get(6651) + ":deferred=" + hot.getItems().carried().get(6651) + ":saves=" + saves[0] + ":claims=" + claims);
	}
	private static Object managerCall(Manager manager, String name, Class<?>[] types, Object... args) throws Exception
	{
		var method = LivingPopulationManager.class.getDeclaredMethod(name, types); method.setAccessible(true); return method.invoke(manager, args);
	}
	@SuppressWarnings("unchecked")
	private static void fishing(Path root) throws Exception
	{
		Manager manager = manager(root); long now = 1_800_000_000_000L; freezeTime(now); EconomyLedger.get().clear();
		manager.setFishing(-1, 0, -1); check((Integer) get(manager, "_fishPercent") == 0 && (Long) get(manager, "_fishMs") == 60_000L && (Integer) get(manager, "_fishChampionCatches") == 0, "fishing tuning clamps unchanged");
		manager.setFishing(101, 1, 2); check((Integer) get(manager, "_fishPercent") == 100, "fishing chance upper clamp");
		org.l2jmobius.gameserver.model.fishing.Fish fish = allocate(org.l2jmobius.gameserver.model.fishing.Fish.class); set(fish, "_itemId", 9000); set(fish, "_startCombatTime", 0); set(fish, "_combatDuration", 1);
		org.l2jmobius.gameserver.data.xml.FishData.fish = java.util.List.of(fish);
		check((Boolean) managerCall(manager, "isFish", new Class<?>[] {int.class}, 9000), "fish catalog includes catches");
		int reads = org.l2jmobius.gameserver.data.xml.FishData.calls;
		check(!(Boolean) managerCall(manager, "isFish", new Class<?>[] {int.class}, 9001) && org.l2jmobius.gameserver.data.xml.FishData.calls == reads, "fish catalog cache reused");
		ZoneCatalog.Point at = new ZoneCatalog.Point(0, 0, 0);
		ZoneCatalog catalog = new ZoneCatalog(java.util.List.of(new ZoneCatalog.Town("Town", at, at, at, Map.of(), Map.of())), java.util.List.of());
		set(manager, "_catalog", catalog); set(manager, "_townStockShops", true); set(manager, "_random", new Random(23));
		ColdLife.Context life = new ColdLife.Context(catalog, null, null, null, Map.of(), new Random(2));
		ColdBot bot = bot(1); bot.setTown("Town"); bot.setActivity(ColdLife.TO_ZONE); bot.setWalkedFrom("Town"); bot.setLeg(TravelLeg.walk(at, new ZoneCatalog.Point(100, 100, 0), now, 40)); bots(manager).add(bot);
		final int[] saves = {0}; set(manager, "_dao", new ColdBotDao() { @Override public boolean update(ColdBot value) { check(Thread.holdsLock(value), "fishing saves under original bot monitor"); saves[0]++; return true; } });
		Class<?>[] tickTypes = {long.class, ColdLife.Context.class};
		field(FishingSpots.class, "_spots").set(null, java.util.List.of());
		managerCall(manager, "fishingTick", tickTypes, now, life);
		check(bot.getActivity().equals(ColdLife.TO_ZONE) && saves[0] == 0, "no water near the town: no fishing trip (FPC-799)");
		((Map<Long, Long>) get(manager, "_fishRolled")).clear();
		field(FishingSpots.class, "_spots").set(null, java.util.List.of(new FishingSpots.Spot(25, 25, 0, 30, 30, 0)));
		managerCall(manager, "fishingTick", tickTypes, now, life);
		check(bot.getActivity().equals(ColdLife.FISHING) && bot.getX() == 25 && bot.getY() == 25 && bot.getLeg().endAt() == now + 60_000L, "departure becomes timed trip at nearest spot");
		check(((Map<Long, Long>) get(manager, "_fishRolled")).get(1L) == now && saves[0] == 1, "departure roll and initial save occur once");
		managerCall(manager, "fishingTick", tickTypes, now + 59_999, life); check(saves[0] == 1 && bot.getActivity().equals(ColdLife.FISHING), "fishing does not finish early");
		managerCall(manager, "fishingTick", tickTypes, now + 60_000, life);
		check(bot.getActivity().equals(ColdLife.WALKING_TO_TOWN) && bot.getLeg() != null && bot.getUpdatedAt() == now + 60_000 && saves[0] == 2, "completed trip walks home and saves after timestamp");
		long catches = ((TownStock) get(manager, "_townStock")).count("Town", bot.getId(), 9000);
		check(catches > 0 && bot.getAdena() < 1000 && org.l2jmobius.gameserver.managers.FishingChampionshipManager.entered.size() <= 2, "catches stored, lures paid and championship cap retained");
		int entered = org.l2jmobius.gameserver.managers.FishingChampionshipManager.entered.size();
		managerCall(manager, "endFishing", new Class<?>[] {ColdBot.class, long.class, ColdLife.Context.class, long.class}, bot, now + 120_000, life, 1L);
		check(org.l2jmobius.gameserver.managers.FishingChampionshipManager.entered.size() == entered, "later trip does not exceed weekly entry cap");
		set(manager, "_catalog", null); managerCall(manager, "walkBackFromFishing", new Class<?>[] {ColdBot.class, long.class}, bot, now); check(bot.getActivity().equals(ColdLife.HUNTING) && bot.getLeg() == null, "missing return town releases bot to hunting");
		org.l2jmobius.gameserver.config.GeneralConfig.ALT_FISH_CHAMPIONSHIP_REWARD_ITEM = 57;
		bot.setHotLock(true); org.l2jmobius.gameserver.managers.FishingChampionshipManager.rewards.put(bot.getName(), 77); long balance = bot.getAdena();
		managerCall(manager, "fishingTick", tickTypes, now, life); check(bot.getAdena() == balance && org.l2jmobius.gameserver.managers.FishingChampionshipManager.rewards.size() == 1, "hot winner defers claim");
		bot.setHotLock(false); managerCall(manager, "fishingTick", tickTypes, now, life); check(bot.getAdena() == balance + 77 && org.l2jmobius.gameserver.managers.FishingChampionshipManager.rewards.isEmpty(), "cold winner claims once");
		managerCall(manager, "fishingTick", tickTypes, now, life); check(bot.getAdena() == balance + 77, "claim replay cannot duplicate reward");
		fishingScan();
		System.out.println("OBS:fishing:" + catches + ":" + bot.getAdena() + ":" + saves[0] + ":" + entered);
	}
	private static void fishingScan()
	{
		// FPC-799: a zone the size of a region, water (surface 0, floor -100) only where x >= 3000, land at 20 west of it and a 400 high hill at x < 1000.
		FishingSpots.Area area = new FishingSpots.Area()
		{
			@Override public int minX() { return 0; }
			@Override public int maxX() { return 6000; }
			@Override public int minY() { return 0; }
			@Override public int maxY() { return 6000; }
			@Override public boolean inside(int x, int y) { return (x >= 0) && (x <= 6000) && (y >= 0) && (y <= 6000); }
		};
		FishingSpots.Ground ground = new FishingSpots.Ground()
		{
			@Override public boolean known(int x, int y) { return true; }
			@Override public int height(int x, int y, int z) { return (x >= 3000) ? -100 : ((x < 1000) ? 400 : 20); }
			@Override public int waterTop(int x, int y) { return 0; }
		};
		java.util.List<FishingSpots.Spot> spots = FishingSpots.scan(area, ground);
		check(!spots.isEmpty(), "a region-sized zone still finds its shore");
		for (FishingSpots.Spot spot : spots)
		{
			check((spot.x() < 3000) && (spot.x() >= 2750) && (spot.z() == 20), "spot stands on the bank a cast from the water, not on the hill: " + spot);
			check((spot.baitX() >= 3000) && (spot.baitZ() == 0), "bobber lands on the water: " + spot);
		}
		java.util.Set<Long> squares = new java.util.HashSet<>();
		for (FishingSpots.Spot spot : spots)
		{
			check(squares.add(((long) Math.floorDiv(spot.baitX(), 1500) << 32) ^ (Math.floorDiv(spot.baitY(), 1500) & 0xFFFFFFFFL)), "one spot per square");
		}
		FishingSpots.Ground dry = new FishingSpots.Ground()
		{
			@Override public boolean known(int x, int y) { return true; }
			@Override public int height(int x, int y, int z) { return 50; }
			@Override public int waterTop(int x, int y) { return 0; }
		};
		// FPC-861: the nearest spot lies under a cliff no way leads down (x >= 3000 and y < 3500): the next one it can walk to is taken.
		LivingRoute.Terrain cliff = new LivingRoute.Terrain()
		{
			private boolean under(int x, int y) { return (x >= 3000) && (y < 3500); }
			@Override public boolean known(int x, int y) { return (x >= 0) && (x <= 8000) && (y >= 0) && (y <= 8000); }
			@Override public int height(int x, int y, int z) { return 0; }
			@Override public boolean water(int x, int y, int z) { return false; }
			@Override public boolean canWalk(int x, int y, int z, int tx, int ty, int tz) { return under(x, y) == under(tx, ty); }
		};
		FishingSpots.Spot under = new FishingSpots.Spot(3400, 1000, 0, 3500, 1000, 0);
		FishingSpots.Spot open = new FishingSpots.Spot(5000, 6000, 0, 5100, 6000, 0);
		ZoneCatalog.Point townAt = new ZoneCatalog.Point(2000, 1000, 0);
		check(FishingSpots.walkable(java.util.List.of(under, open), cliff, townAt, 20_000) == open, "a spot under a cliff is passed over for one the bot can walk to");
		check(FishingSpots.walkable(java.util.List.of(under), cliff, townAt, 20_000) == null, "no spot it can walk to: none");
		check(FishingSpots.walkable(java.util.List.of(open), cliff, townAt, 1000) == null, "a spot out of range is not taken");
		check(FishingSpots.scan(area, dry).isEmpty(), "a zone with no water under its surface has no spots (the old corner spots were hillsides)");
	}
	private static void festivals(Path root) throws Exception
	{
		Manager manager = manager(root); FestivalDirector.Host host;
		try
		{
			Class<?> type = Class.forName(LivingPopulationManager.class.getName() + "$FestivalHost"); var constructor = type.getDeclaredConstructor(LivingPopulationManager.class); constructor.setAccessible(true); host = (FestivalDirector.Host) constructor.newInstance(manager);
		}
		catch (ClassNotFoundException moved) { host = (FestivalDirector.Host) invoke(get(manager, "_worldActivities"), "festivalHost", new Class<?>[0]); }
		org.l2jmobius.gameserver.config.FeatureConfig.ALT_FESTIVAL_CYCLE_LENGTH = 10_000;
		org.l2jmobius.gameserver.config.FeatureConfig.ALT_FESTIVAL_MIN_PLAYER = 3;
		org.l2jmobius.gameserver.config.FeatureConfig.ALT_FESTIVAL_LENGTH = 8000;
		org.l2jmobius.gameserver.config.FeatureConfig.ALT_FESTIVAL_FIRST_SPAWN = 1000;
		org.l2jmobius.gameserver.config.FeatureConfig.ALT_FESTIVAL_SECOND_SPAWN = 2000;
		org.l2jmobius.gameserver.model.sevensigns.SevenSigns.periodMs = 10_000;
		check(host.open(), "festival opens at exact cycle boundary");
		org.l2jmobius.gameserver.model.sevensigns.SevenSigns.periodMs = 9999; check(!host.open(), "festival blocked when period too short");
		org.l2jmobius.gameserver.model.sevensigns.SevenSigns.periodMs = 10_000;
		org.l2jmobius.gameserver.model.sevensigns.SevenSigns.validation = true; check(!host.open() && !host.scoring(), "validation blocks festival entry and scoring");
		org.l2jmobius.gameserver.model.sevensigns.SevenSigns.validation = false;
		org.l2jmobius.gameserver.model.sevensigns.SevenSignsFestival.initialized = true; check(!host.open(), "initialized festival blocks new entry");
		org.l2jmobius.gameserver.model.sevensigns.SevenSignsFestival.initialized = false;
		org.l2jmobius.gameserver.model.sevensigns.SevenSignsFestival.running = true; check(host.running() && host.scoring(), "running/scoring read native service state");
		check(host.minSize() == 3 && java.util.Arrays.equals(host.timing(), new long[] {8000, 1000, 2000}), "festival setting values and timing order");
		check(host.msToPeriodChange() == 10_000, "festival live period time");
		ColdBot bot = bot(1); check(host.cold(bot), "free bot festival eligibility"); bot.setHotLock(true); check(!host.cold(bot), "hot lock blocks festival"); bot.setHotLock(false);
		var calls = org.l2jmobius.gameserver.model.sevensigns.SevenSignsFestival.calls; calls.clear();
		check(java.util.Arrays.equals(host.spawns(1, 2), new int[] {1, 2}), "festival spawn arguments");
		host.paid(2, 6360, 5); check(calls.subList(1, 3).equals(java.util.List.of("fee:2:6360:5", "save:true")), "fee credited before immediate persistent save");
		check(host.payout(1, 2, 123, 4) == 73 && calls.getLast().equals("pay:1:2:123:4:4"), "payout counts all members present");
		set(manager, "_festivalCountsForScore", false); int before = calls.size(); check(!host.submit(1, 2, 123, java.util.List.of("Bot")) && calls.size() == before, "score disabled does not call service");
		set(manager, "_festivalCountsForScore", true); org.l2jmobius.gameserver.model.sevensigns.SevenSignsFestival.accepted = true;
		check(host.submit(1, 2, 123, java.util.List.of("Bot")) && calls.getLast().equals("score:1:2:123:[Bot]"), "score enabled forwards exact values");
		org.l2jmobius.gameserver.model.sevensigns.SevenSignsFestival.accepted = false; check(!host.submit(1, 2, 123, java.util.List.of("Bot")), "score service refusal preserved");
		final int[] saves = {0}; set(manager, "_dao", new ColdBotDao() { @Override public boolean update(ColdBot value) { check(value == bot, "festival saves same bot row"); saves[0]++; return true; } });
		host.save(bot); check(saves[0] == 1, "festival saves once");
		System.out.println("OBS:festival:" + calls);
	}
	private static Object invoke(Object owner, String name, Class<?>[] types, Object... args) throws Exception
	{
		var method = owner.getClass().getDeclaredMethod(name, types); method.setAccessible(true); return method.invoke(owner, args);
	}
	private static ColdLoop.Result result(Map<Integer, Integer> kills, long fight, long rest, long walk, long search)
	{
		return new ColdLoop.Result(kills, 0, 0, Map.of(), false, 0, 0, 1, 1, 0, 0, 0, fight, rest, walk, search, false, 0, 0, 0, Map.of(), CarriedState.NONE);
	}
	private static void quests(Path root) throws Exception
	{
		Manager manager = manager(root); long now = 1_800_000_000_000L; freezeTime(now);
		ColdLife.Context life = new ColdLife.Context(null, null, null, null, Map.of(), new Random(3));
		Class<?>[] types = {ZoneCombat.class, ColdLife.Context.class, long.class, ColdEconomy.Params.class, java.util.function.IntToLongFunction.class, int.class, int.class, PopulationDirector.Params.class};
		Object[] values = {ZoneCombat.off(), life, now, null, (java.util.function.IntToLongFunction) level -> 100L, 20, 20, null};
		LivingClans.QuestHost host;
		try
		{
			Class<?> type = Class.forName(LivingPopulationManager.class.getName() + "$ClanQuestHost");
			Class<?>[] signature = new Class<?>[types.length + 1]; signature[0] = LivingPopulationManager.class; System.arraycopy(types, 0, signature, 1, types.length);
			Object[] args = new Object[values.length + 1]; args[0] = manager; System.arraycopy(values, 0, args, 1, values.length);
			var constructor = type.getDeclaredConstructor(signature); constructor.setAccessible(true); host = (LivingClans.QuestHost) constructor.newInstance(args);
		}
		catch (ClassNotFoundException moved) { host = (LivingClans.QuestHost) invoke(get(manager, "_worldActivities"), "clanQuestHost", types, values); }
		check(get(host, "_life") == life && (Long) get(host, "_now") == now, "quest host captures original per-pass context and time");
		set(manager, "_raidConfig", null); check(host.measureWaitMs() == 1_800_000L, "disabled raid measurements retain default quest wait");
		RaidDirector.Config config = new RaidDirector.Config(1, 80, 5, 5, 60_000L, 60_000L, 120_000L, 1, RaidPlanner.Params.defaults(), false, java.util.Set.of(), false, false); set(manager, "_raidConfig", config);
		check(host.measureWaitMs() == Math.max(config.cooldownMs(), 3L * config.checkMs()), "quest wait uses live existing raid failure bound");
		ColdQuest.Ground ground = new ColdQuest.Ground('S', null, 0, Map.of()); ColdBot bot = bot(1);
		check(host.span(bot, ground) == null && host.partySpan(java.util.List.of(bot), ground) == null, "script-spawned ground has no world span");
		check(host.fight(java.util.List.of(bot), java.util.List.of(), false) == null && host.fight(java.util.List.of(bot), java.util.List.of(), true) == null, "empty spawned fight stays unavailable in normal and settled modes");
		set(manager, "_coldModel", 2); host.prepare(java.util.List.of(bot), java.util.List.of(999)); check(bot.getUpdatedAt() == 0, "model 2 preparation creates no measurement or mutation");
		set(manager, "_coldModel", 4); host.prepare(java.util.List.of(bot), java.util.List.of()); check(bot.getUpdatedAt() == 0, "empty model 4 preparation creates no work");
		ColdLoop.Result first = result(Map.of(11, 2, 12, 1), 1000, 2000, 3000, 4000), second = result(Map.of(11, 1, 13, 3), 0, 0, 0, 0);
		check((Long) invoke(host, "spentMs", new Class<?>[] {ColdLoop.Result.class}, first) == 10_000L, "quest span sums fight/rest/walk/search in original order");
		set(manager, "_random", new Random(23));
		Object kills = invoke(host, "killList", new Class<?>[] {java.util.List.class}, java.util.List.of(first, second));
		check(java.util.Collections.frequency((java.util.List<?>) kills, 11) == 2 && ((java.util.List<?>) kills).size() == 6, "party kill counts use per-monster maximum rather than sum");
		Object empty = invoke(host, "killList", new Class<?>[] {java.util.List.class}, java.util.List.of(result(Map.of(), 0, 0, 0, 0)));
		check(((java.util.List<?>) empty).isEmpty(), "empty kill list");
		invoke(host, "cursedRoll", new Class<?>[] {java.util.List.class, ColdLoop.Result[].class, double.class, String.class}, java.util.List.of(bot), new ColdLoop.Result[] {null}, 1.0, "it");
		check(bot.getUpdatedAt() == 0, "no standing result produces no cursed award/save");
		set(host, "_economy", LivingPopulationConfig.defaults().economyParams()); set(manager, "_gear", null);
		final int[] saves = {0}; final long[] saved = new long[3];
		set(manager, "_dao", new ColdBotDao()
		{
			@Override public boolean update(ColdBot value)
			{
				check(Thread.holdsLock(value), "quest save retains bot monitor"); saves[0]++; saved[0] = value.getAdena(); saved[1] = value.getSoulshots(); saved[2] = value.getUpdatedAt(); return true;
			}
		});
		Class<?> side = Class.forName(LivingPopulationManager.class.getName() + "$ColdSide");
		Class<?>[] creditTypes = {ColdBot.class, ColdLoop.Result.class, side, org.l2jmobius.gameserver.model.actor.Player.class};
		invoke(host, "credit", creditTypes, bot, null, null, null); check(saves[0] == 0 && bot.getUpdatedAt() == 0, "absent result never credits/saves");
		bot.setRewardClaimed(true); bot.setSoulshots(100);
		ColdLoop.Result earned = new ColdLoop.Result(Map.of(11, 2), 100, 0, Map.of(57, 70L), false, 0, 2, 1, 1, 1, 2, 3, 1000, 2000, 3000, 4000, false, 0, 0, 0, Map.of(), CarriedState.NONE);
		invoke(host, "credit", creditTypes, bot, earned, null, null);
		check(saves[0] == 1 && saved[0] == 1070 && saved[1] == 98 && saved[2] == now, "quest applies rewards/supplies/timestamp before one DAO update");
		System.out.println("OBS:clan-quest-credit:" + bot.getAdena() + ":" + bot.getSoulshots() + ":" + bot.getLevel() + ":" + saves[0]);
		System.out.println("OBS:clan-quest:kills=" + kills + ":span=10000:updated=" + bot.getUpdatedAt());
	}
}
