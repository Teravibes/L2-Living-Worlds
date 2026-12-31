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
package org.l2jmobius.gameserver.livingpop;

import org.l2jmobius.gameserver.livingpop.LivingPopulationRaidRuntime.Altar;
import org.l2jmobius.gameserver.livingpop.LivingPopulationRaidRuntime.SiegeBodies;
import org.l2jmobius.gameserver.livingpop.LivingPopulationRaidRuntime.RaidHost;
import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.IntPredicate;
import java.util.function.IntToLongFunction;
import java.util.stream.Collectors;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.managers.PhantomPartyManager;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
import org.l2jmobius.gameserver.config.FeatureConfig;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.RatesConfig;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.FakePlayerData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.data.xml.SkillTreeData;
import org.l2jmobius.gameserver.model.events.EventType;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDamageReceived;
import org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDeath;
import org.l2jmobius.gameserver.model.events.holders.actor.npc.attackable.OnAttackableKill;
import org.l2jmobius.gameserver.model.events.listeners.AbstractEventListener;
import org.l2jmobius.gameserver.model.events.listeners.ConsumerEventListener;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.managers.FakePlayerBehaviorManager;
import org.l2jmobius.gameserver.managers.FakePlayerChatManager;
import org.l2jmobius.gameserver.managers.FakePlayerChatParsing;
import org.l2jmobius.gameserver.managers.FakePlayerStoreFactory;
import org.l2jmobius.gameserver.managers.CursedWeaponsManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.modules.Json;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.groups.PartyDistributionType;
import org.l2jmobius.gameserver.network.serverpackets.AskJoinParty;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerStoreItem;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.player.CursedWeapon;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.holders.npc.DropGroupHolder;
import org.l2jmobius.gameserver.model.actor.holders.npc.DropHolder;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.drops.DropRules;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.item.Armor;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
import org.l2jmobius.gameserver.model.sevensigns.SevenSigns;
import org.l2jmobius.gameserver.model.sevensigns.SevenSignsFestival;
import org.l2jmobius.gameserver.model.item.type.CrystalType;
import org.l2jmobius.gameserver.model.item.type.EtcItemType;
import org.l2jmobius.gameserver.model.item.type.MaterialType;
import org.l2jmobius.gameserver.model.skill.holders.SkillLearn;

/**
 * The Living Population core: the persistent cold population and the resolver that advances it. This is the Phase 1
 * (cold foundation) manager. It has no actors, no packets, and no combat; it keeps durable per-bot rows and advances
 * their level and experience cheaply over time, mirroring what a player would earn by hunting. The hot/cold handoff,
 * goals, travel, and town errands are later phases.
 *
 * <p>It is dormant unless the opt-in module turns it on: the module entry point reads {@code config/module.ini} and, only
 * when the switch is on, calls {@link #start(LivingPopulationConfig)}. Nothing here runs on the game thread pool; the
 * resolver and the monitoring snapshot run on a dedicated daemon executor so simulation latency can never affect
 * gameplay.
 */
public class LivingPopulationManager
{
	private static final Logger LOGGER = Logger.getLogger(LivingPopulationManager.class.getName());

	private final CopyOnWriteArrayList<ColdBot> _bots = new CopyOnWriteArrayList<>();
	/** See {@link #townCrowdSamples()}. */
	private volatile List<TownCrowd.Sample> _townCrowd;
	private volatile long _townCrowdAt;
	private final AtomicBoolean _started = new AtomicBoolean(false);
	private final ColdBotDao _dao = new ColdBotDao();
	private final HotColdHandoff _handoff = new HotColdHandoff(_dao);
	{
		_handoff.setBotLookup(id -> botById(id)); // set once: a hot bot's cold-partner path needs it before the first party pass
		_handoff.setFightTables(bot -> coldTable(bot)); // hot hunting 2.0's fight books use the cold bots' bodies and rows
		_handoff.setFightKeys(bot -> LivingPopulationRaidRuntime.coldBodyKey(bot, LivingPopulationRaidRuntime.coldReagents(bot), List.of())); // a book is made again when this key changes (FPC-714)
	}

	private LivingPopulationConfig _config = LivingPopulationConfig.defaults();
	private TravelConfig _travelConfig = TravelConfig.defaults();
	private volatile String _phaseFile = ""; // module.ini PhaseFile
	private volatile long _customStartAdena = CustomBots.DEFAULT_START_ADENA; // module.ini CustomBotStartAdena
	private volatile boolean _phaseBorn; // this population began empty in this run and has not reached its target yet: its newborns get a phase (cleared at the target, so later replacements are level 1)
	private volatile PhaseSnapshot.Plan _phasePlan; // the phase file as read for this seeding; null when off or wrong
	private volatile boolean _phaseLoaded; // _phasePlan was read (a null plan is not read again until the next seeding)
	private volatile ZoneCatalog _catalog = ZoneCatalog.empty();
	private volatile ZoneCombat _combat = ZoneCombat.off(); // zone-based kill and death rates, or off for the flat ones
	private volatile ZoneCombat.Params _combatParams = new ZoneCombat.Params(false, 12.0, 0.5, 0.5, 24.0, 0.25, 4.0, 10);
	private volatile boolean _zoneExp; // experience per kill from the zone's real monsters, not level x ColdExpPerMobLevel
	private volatile boolean _respawnLimit = true; // zone combat: a zone's respawns cap what its bots can kill
	private volatile double _respawnShare = 0.5; // share of a zone's spawns a bot can practically reach
	private volatile double _aggroRisk = 1.0; // zone combat: extra death multiple where every monster is aggressive
	private volatile double _soulshotDamage = 2.0; // zone combat: damage with soulshots over without
	private volatile double _spiritshotDamage = Math.sqrt(2.0);
	private volatile double _blessedDamage = 2.0; // zone combat: damage with blessed spiritshots over without
	private boolean _lossTableLoaded; // the server's death experience loss table was handed to ColdRisk
	private volatile boolean _partyOn = true; // zone combat: bots may hunt in a virtual party (tank, damage dealer, buffer, healer)
	private volatile boolean _partyHealers = true; // healers always hunt in the party
	private volatile ZoneCombat.PartyParams _partyParams = ZoneCombat.PartyParams.defaults();
	private volatile BotParties.Params _realParties = BotParties.Params.defaults();
	private final CrowdRules.Memory _crowd = new CrowdRules.Memory(java.time.ZoneId.systemDefault()); // what bots know of area crowds, and each area's busy hours (wall clock)
	private volatile CrowdRules.Params _crowdParams = CrowdRules.Params.defaults();
	private volatile Map<Long, List<ColdBot>> _partyMembers = Map.of(); // real parties of living bots, rebuilt each tick
	private volatile Map<String, Map<Long, Integer>> _clansByZone = Map.of(); // zone -> clan id -> clan members hunting it, rebuilt each party tick
	private static final long PARTY_WINDOW_MS = 4L * 3_600_000L; // a bot keeps its roll (party or alone, who is in it) for this long in a zone
	private static final long FLOOR_GUARD_MS = 5000L; // how often monsters of a dungeon under the surface are checked for being above it (FPC-488)
	private static final long MOVE_TICK_MS = 500L; // how often live bots that walk are moved on between the handoff scans (FPC-348)
	private volatile boolean _zoneRest = true; // zone combat: sitting to refill HP and MP lowers kills (potions cover some HP)
	private volatile boolean _zoneEvasion = true; // zone combat: monsters miss a bot with evasion
	private volatile boolean _rotationTtk = true; // zone combat: time to kill from the sim rotations (real seconds)
	private volatile double _blessedShare; // share of mages that fire blessed spiritshots (until buying decides it per bot)
	private volatile double[] _buffShares = new double[4]; // buffed leveling: share of the full buffer party, per role
	private volatile boolean _combatRates = true; // kill and death rates from the zone model
	private static final String QUEST_DIR = "modules/living-population/data/fight"; // quest_steps.tsv and quest_classes.tsv
	/** Which quests bots run: "Q<number> = True|False" lines (tools/combat_sim/build_quest_config.py lists every quest the runner walks); a missing line is True. */
	private static final String QUESTS_INI = "modules/living-population/config/quests.ini";

	/** @return the quests set False in quests.ini (none when the file is missing) */
	private static java.util.Set<Integer> questsOff(Path file)
	{
		final java.util.Set<Integer> off = new java.util.HashSet<>();
		if (!Files.exists(file))
		{
			return off;
		}
		try
		{
			for (String line : Files.readAllLines(file, StandardCharsets.UTF_8))
			{
				final String text = line.replaceFirst("#.*", "").trim();
				final java.util.regex.Matcher m = java.util.regex.Pattern.compile("(?i)^Q0*(\\d+)\\s*=\\s*(true|false)$").matcher(text);
				if (m.matches() && m.group(2).equalsIgnoreCase("false"))
				{
					off.add(Integer.parseInt(m.group(1)));
				}
				else if (!m.matches() && !text.isEmpty())
				{
					LOGGER.warning("LivingPopulation: " + file + " line not understood (expected \"Q<number> = True|False\"), ignored: " + line);
				}
			}
		}
		catch (IOException e)
		{
			LOGGER.warning("LivingPopulation: " + file + " could not be read, bots run every quest: " + e.getMessage());
		}
		return off;
	}
	private final List<AbstractEventListener> _crystalKillListeners = new ArrayList<>(); // on the soul-crystal monsters' templates: a live bot's last hit levels its crystal
	private final List<AbstractEventListener> _questKillListeners = new ArrayList<>(); // on the quest monsters' templates, so a live bot's kill of one rolls its quest drop (item 17C)
	private volatile ColdQuest.Data _quests; // the class quests the cold quest runner walks (quest_steps.tsv), loaded with the fight tables
	private volatile boolean _expGap = true; // hunting pays x 5/6 a level past 5 levels above the zone's monsters, like the server
	private volatile String _combatFile = "modules/living-population/data/zone_combat.tsv";
	private volatile long[] _kitPrices; // gear kit price by grade, from the item data (see kitPrices)
	private final Map<String, DropYield.Yield> _zoneYields = new ConcurrentHashMap<>(); // zone|level|spoiler|gear -> per kill
	private final Map<String, Double> _killMoney = new ConcurrentHashMap<>(); // npc|level|spoiler|member -> adena a kill brings (zone choice)
	private final Map<String, Map<Integer, Double>> _zoneItems = new ConcurrentHashMap<>(); // zone|level|spoiler -> sellable items per kill
	private final TownStock _townStock = new TownStock(); // the items each town holds (what cold bots hunted and sold there)
	private final TownStockDao _townStockDao = new TownStockDao();
	private static final Set<Integer> SHOT_ITEMS = ShotCrafting.RECIPES.stream().map(ShotCrafting.Recipe::shotItemId).collect(java.util.stream.Collectors.toUnmodifiableSet()); // a Merchant's shots stay on sale until they sell
	private volatile MerchantConfig _merchant; // null = Merchants do not craft
	private volatile Crafters.Weights _crafterWeights = Crafters.Weights.defaults(); // CrafterTrades: how the Artisan line bots share out shots and gear
	private volatile int _strifeDays = 7; // StrifeContestDays
	private volatile StrifeContest.Scoring _strifeScoring = StrifeContest.Scoring.AVERAGE; // StrifeContestScoring
	private volatile StrifeContest _strife = new StrifeContest(7, StrifeContest.Scoring.AVERAGE); // the Seal of Strife contest of the no-schedule mode (loaded at start)
	private final ShotDemand _shotDemand = new ShotDemand(); // shots fired per hour by each town's hunters (what a Merchant produces for)
	private volatile double _stockHalfLifeHours = 1.0; // unsold town stock: half of it is cleared (paid at the vendor price) in this long
	private volatile long _lastStockSweep; // when the town stock last cleared, 0 until the first tick
	private volatile boolean _townStockShops = true; // TownStockShops: hunted loot goes into town stock and the SELL vendors sell it
	private volatile ColdLife.Storage _storage = newStorage(5, 50, 0.8); // BotItems: bots keep their loot as real items by id (null: the old loot value)
	private volatile boolean _stockSaving; // false when the saved stock could not be read, so a save never overwrites it
	private volatile boolean _huntersOwnLoot; // FPC-537: hunters list their loot as their own in town stock, paid when it sells
	private volatile double _hunterListingHours = 24.0; // and the trader buys what waited this long unsold
	private final BuyOrders _buyOrders = new BuyOrders(); // FPC-539: bots' buy orders, with the adena they hold
	private volatile long _traderMinItemPrice = 1000L; // FPC-603: cheap loot nobody wants goes to the NPC vendor
	private final StoreVisits _storeVisits = new StoreVisits(new StoreVisits.Host()
	{
		@Override public BuyOrders book() { return _buyOrders; }
		@Override public TownStock townStock() { return _townStock; }
		@Override public ZoneCatalog catalog() { return _catalog; }
		@Override public HotColdHandoff handoff() { return _handoff; }
		@Override public List<ColdBot> bots() { return _bots; }
		@Override public long traderPrice(int itemId) { final ColdLife.Storage storage = _storage; return (storage == null) ? 0L : storage.traderPrice(itemId); }
		@Override public long vendorPrice(int itemId) { final ColdLife.Storage storage = _storage; return (storage == null) ? 0L : storage.vendorPrice(itemId); } // FPC-884
		@Override public long listingMs() { return Math.round(_hunterListingHours * 3_600_000.0); } // FPC-884
		@Override public void delivered(BuyOrders.Fill fill) { storeVisitDelivered(fill); }
		@Override public void dealNews(long bot, String player, int itemId, StoreVisits.DealNews news) { _tradeDesk.dealNews(bot, player, itemId, news); }
	}); // FPC-599: bots trade at players' stores
	/** Living bots in trade chat (FPC-634): their WTS/WTB ads and the deals they offer players. */
	private final LivingTradeDesk _tradeDesk = new LivingTradeDesk(new LivingTradeDesk.Host()
	{
		@Override public List<ColdBot> bots() { return _bots; }
		@Override public ColdBot botById(long id) { return LivingPopulationManager.this.botById(id); }
		@Override public TownStock townStock() { return _townStock; }
		@Override public BuyOrders buyOrders() { return _buyOrders; }
		@Override public ZoneCatalog catalog() { return _catalog; }
		@Override public HotColdHandoff handoff() { return _handoff; }
		@Override public StoreVisits storeVisits() { return _storeVisits; }
		@Override public Set<Integer> shopkeeperItems() { return LivingPopulationManager.this.shopkeeperItems(); }
		@Override public Set<Integer> stallSkip(long owner) { return LivingPopulationManager.this.stallSkip(owner); }
		@Override public Random random() { return _random; }
		@Override public boolean closing() { return _closing; }
		@Override public boolean stallsOn() { return _stalls.isOn(); }
		@Override public void syncStalls() { ThreadPool.execute(() -> _stalls.sync(true)); }
		@Override public String ground(String zone) { return LivingPopulationManager.this.ground(zone); }
	});

	/**
	 * @param settings living bots in trade chat (FPC-634)
	 */
	public void setLivingTrade(LivingTrade.Settings settings)
	{
		_tradeDesk.setSettings(settings);
		_storeVisits.setMeetStoreMs(_tradeDesk.settings().meetStoreMs());
	}

	/** @return the trade chat desk of the living bots (FPC-634) */
	LivingTradeDesk tradeDesk()
	{
		return _tradeDesk;
	}
	private final MarketPrices _market = new MarketPrices(); // FPC-538: market prices of the town stock
	private volatile boolean _marketPrices; // MarketPrices
	private volatile double _marketReviewHours = 6.0; // MarketReviewHours
	private volatile double _marketStep = 0.05; // MarketStepPercent / 100
	private volatile int _marketMaxPercent = 200; // MarketMaxPercent
	private volatile boolean _buyOrdersOn;
	private volatile double _buyOrderHours = 24.0; // what is left of an order after this long goes back to its buyer
	private volatile int _buyOrderPricePercent = 100; // of the reference price, paid per piece
	private volatile int _buyOrderBudgetPercent = 50; // the most of its adena a crafter puts into new orders at once
	private volatile boolean _gearFromBots; // FPC-540: GearFromBotsFirst, bots buy gear from other bots before "from another player"
	private volatile int _gearTradePercent = 100; // FPC-540: GearTradePricePercent, the price of gear bought "from another player"
	private volatile int _unsoldListingPercent; // FPC-542: UnsoldListingPricePercent, 0 = the trader's usual price
	private volatile boolean _shotShops; // FPC-541: ShotShops, stalls that sell what the crafters' shelf lacks
	private volatile int _shotShopPercent = 150; // FPC-541: ShotShopPricePercent
	private static final String SHOT_STALL_D_TOWN = "Dion";
	private volatile double _gearOrderHours = 6.0; // FPC-540: GearOrderHours, how long a gear wish order stays up
	private final Map<String, Map<Integer, Double>> _zoneGear = new ConcurrentHashMap<>(); // zone|level|spoiler -> gear drop chances
	private volatile GearCatalog _gear; // gear kept per slot (travel and GearSlots on), else null
	private final Map<Integer, List<SkillPlanner.Entry>> _skillTrees = new ConcurrentHashMap<>(); // class id -> skill tree
	private final Map<String, Double> _spRatios = new ConcurrentHashMap<>(); // zone -> SP earned per experience point
	private volatile boolean _travel = false; // Phase 5 travel active (switch on and a usable catalog loaded)
	private volatile boolean _forgeAreas = true; // module.ini ForgeHuntingAreas: read the content tool's hunting areas at server start
	private volatile boolean _huntingPending; // the resolver waits until the hunting areas are set up (server start: every spawn is in place)
	private static volatile boolean _serverUp; // the server has started (ON_SERVER_START was heard)
	private static final long HUNTING_BACKSTOP_MS = 10 * 60_000L; // the hunting areas are set up by then even without the server start event
	private static final String HUNTING_AREAS_FILE = "content-forge-state/hunting_areas.json"; // Content Forge writes it in the game folder
	private final Random _random = new Random();
	private final PvpReferee _referee = new PvpReferee(id -> _handoff.olympiadHeld(id)); // every cold PvP feature goes through it; a bot in the real Olympiad queue is never free
	private final LivingPk _pk = new LivingPk(_dao, _random, _referee); // player killing, karma and repenting among the bots
	private final BotDuels _duels = new BotDuels(_random, _dao::update, _referee);
	private final ColdRevenge _coldRevenge = new ColdRevenge(_random, _dao::update, (victimClan, killerClan) -> LivingClans.clanHit(victimClan, killerClan, ClanGrudges.Hit.MEMBER_KILLED), (clanA, clanB) ->
	{
		final Clan clan = ClanTable.getInstance().getClan(clanA);
		return (clan != null) && clan.isAtWarWith(clanB);
	}, _referee);
	private final Map<String, Long> _botStartedAt = new ConcurrentHashMap<>(); // bot id and real player's object id -> when the bot last attacked that player (wall clock)

	/** @return the Living Population's random (seeded by SimSeed), for static helpers that roll for the cold sim */
	static Random seededRandom()
	{
		return getInstance()._random;
	}
	private volatile long _simSeed; // SimSeed: 0 = unseeded; else the Random above is reseeded with it at every start
	private volatile ScheduledExecutorService _executor; // read by game threads (GM command, invites)
	/** Set once the server shuts down (closeForShutdown): every resolver task that starts after it returns at once and a tick in progress stops after its current bot, so none writes a row once the database is closed. */
	private volatile boolean _closing;
	/** How long the shutdown waits for the resolver's tick in progress and the last snapshot, then for its thread to end, then for the handoff's game-thread work (together well inside the 120 s the launcher allows the whole save). */
	private static final long SHUTDOWN_WAIT_MS = 30_000L;
	private static final long SHUTDOWN_TERMINATE_MS = 10_000L;
	private static final long SHUTDOWN_HANDOFF_MS = 10_000L;
	private volatile Thread _resolverThread; // the executor's one thread
	private Map<String, Integer> _tickOccupancy; // the bots in each zone this resolve tick (resolver thread)
	private volatile int _targetLevel = 0;
	private volatile int _topLevel = 0; // the highest bot level at the last tick (the named bots' exp bonus reads it)
	private volatile int _coldModel = 4; // ColdModel: 4 (cold sim 4.0's fight loop, the default) or 2 (ZoneCombat)
	/** Cold sim 4.0's matchup rows, by class, level, skills, gear and shots (shared by the bots that match; resolver thread only). */
	private long _nextBirthAt; // when the next wave of new bots is born (resolver thread)
	private long _lastArrivalAt; // ArrivalMode Natural: the sim time of the last arrival roll (resolver thread, not saved: a restart counts one tick)
	private long _arrivalOpening; // ArrivalMode Natural: the world's opening, the birth of its oldest bot (resolver thread)
	private boolean _arrivalHadBots; // ArrivalMode Natural: the population had bots when the opening was last read, so an empty one is a new world
	private volatile int _populationTarget; // PopulationSize, until the monitor lowers it while running
	// Bots the monitor asked to remove, by id. Each is cooled first if hot, then its row and character are deleted.
	private final Set<Long> _removals = ConcurrentHashMap.newKeySet();
	private volatile boolean _resetPending; // a population reset from the monitor: wipe the market once every bot is gone
	// The bots that existed when the reset was asked for: once they are deleted their ids no longer tell a hunter's gear
	// order from a player's, so the market wipe reads them from here.
	private final Set<Long> _resetBotIds = ConcurrentHashMap.newKeySet();
	// Most bots deleted per resolver tick (a reset of a large population is spread over several ticks rather than holding
	// the resolver thread on thousands of character deletions at once).
	private static final int REMOVALS_PER_TICK = 100;

	private final LivingPopulationLifecycle _lifecycle = new LivingPopulationLifecycle(new LivingPopulationLifecycle.Host()
	{
		@Override public LivingClans clans() { return _clans; }
		@Override public void setClans(LivingClans value) { _clans = value; if (value == null) { stopClanDesk(); } }
		@Override public boolean closing() { return _closing; }
		@Override public void setClosing(boolean value) { _closing = value; }
		@Override public LivingPopulationColdResolver coldResolver() { return _coldResolver; }
		@Override public ScheduledExecutorService executor() { return _executor; }
		@Override public void setExecutor(ScheduledExecutorService value) { _executor = value; }
		@Override public long nextBirthAt() { return _nextBirthAt; }
		@Override public void setNextBirthAt(long value) { _nextBirthAt = value; }
		@Override public Set<Long> removals() { return _removals; }
		@Override public Thread resolverThread() { return _resolverThread; }
		@Override public void setResolverThread(Thread value) { _resolverThread = value; }
		@Override public LivingPopulationSocial social() { return _social; }
		@Override public LivingTradeDesk tradeDesk() { return _tradeDesk; }
		@Override public long speedWindowAt() { return _speedWindowAt; }
		@Override public void setSpeedWindowAt(long value) { _speedWindowAt = value; }
		@Override public long speedWindowSim() { return _speedWindowSim; }
		@Override public void setSpeedWindowSim(long value) { _speedWindowSim = value; }
		@Override public int speedWindowSpeed() { return _speedWindowSpeed; }
		@Override public void setSpeedWindowSpeed(int value) { _speedWindowSpeed = value; }
		@Override public int targetLevel() { return _targetLevel; }
		@Override public void setTargetLevel(int value) { _targetLevel = value; }
		@Override public LivingPopulationTestGear testGear() { return _testGear; }
		@Override public void safeTestGearTick() { LivingPopulationManager.this.safeTestGearTick(); }
		@Override public void simTickWork() { LivingPopulationManager.this.simTickWork(); }
		@Override public void calendarsTick() { LivingPopulationManager.this.calendarsTick(); }
		@Override public void releaseCalendars() { LivingPopulationManager.this.releaseCalendars(); }
		@Override public void closeForShutdown() { LivingPopulationManager.this.closeForShutdown(); }
		@Override public void stop() { LivingPopulationManager.this.stop(); }
		@Override public void scheduleResolve(ScheduledExecutorService executor, long delayMs) { LivingPopulationManager.this.scheduleResolve(executor, delayMs); }
		@Override public void resolveLoop(ScheduledExecutorService executor) { LivingPopulationManager.this.resolveLoop(executor); }
		@Override public void safeResolveTick() { LivingPopulationManager.this.safeResolveTick(); }
		@Override public void resolveTick() { LivingPopulationManager.this.resolveTick(); }
		@Override public void safeMoveTick() { LivingPopulationManager.this.safeMoveTick(); }
		@Override public void safeFloorGuardTick(DungeonFloorGuard floors) { LivingPopulationManager.this.safeFloorGuardTick(floors); }
		@Override public void safeHandoffTick() { LivingPopulationManager.this.safeHandoffTick(); }
		@Override public void rememberWhisper(Player player, String botName, String playerLine, String botLine) { LivingPopulationManager.this.rememberWhisper(player, botName, playerLine, botLine); }
		@Override public FakePlayerChatManager.LivingTalk livingTalk(Player player, String botName, boolean allowOpener) { return LivingPopulationManager.this.livingTalk(player, botName, allowOpener); }
		@Override public void safeRelationTick() { LivingPopulationManager.this.safeRelationTick(); }
		@Override public void endPartyMemories(long now) { LivingPopulationManager.this.endPartyMemories(now); }
		@Override public void safeShoutTick() { LivingPopulationManager.this.safeShoutTick(); }
		@Override public boolean shoutReply(String speakerName, String text, boolean human, int depth) { return LivingPopulationManager.this.shoutReply(speakerName, text, human, depth); }
		@Override public void safeSnapshotTick() { LivingPopulationManager.this.safeSnapshotTick(); }
		@Override public void writeSnapshot() { LivingPopulationManager.this.writeSnapshot(); }
		@Override public void saveBusyHours() { LivingPopulationManager.this.saveBusyHours(); }
		@Override public void saveRaidStats() { LivingPopulationManager.this.saveRaidStats(); }
		@Override public void saveRaidTimers() { LivingPopulationManager.this.saveRaidTimers(); }
		@Override public void saveClock() { LivingPopulationManager.this.saveClock(); }
		@Override public void saveRequests() { LivingPopulationManager.this.saveRequests(); }
		@Override public void saveGearOrders() { LivingPopulationManager.this.saveGearOrders(); }
		@Override public void saveClanQuests() { LivingPopulationManager.this.saveClanQuests(); }
		@Override public void saveSieges() { LivingPopulationManager.this.saveSieges(); }
		@Override public void saveClans() { LivingPopulationManager.this.saveClans(); }
		@Override public void saveStrife() { LivingPopulationManager.this.saveStrife(); }
		@Override public void saveShotDemand() { LivingPopulationManager.this.saveShotDemand(); }
		@Override public void saveLedger() { LivingPopulationManager.this.saveLedger(); }
		@Override public void onPartyAgreed(Player player, String botName, boolean comeToBot) { LivingPopulationManager.this.onPartyAgreed(player, botName, comeToBot); }
		@Override public String partyRefusal(ColdBot bot, Player player) { return LivingPopulationManager.this.partyRefusal(bot, player); }
		@Override public boolean takeShoutYes(String speakerName, String text) { return LivingPopulationManager.this.takeShoutYes(speakerName, text); }
		@Override public PartySeekers partySeekers() { return _partySeekers; }
		@Override public ColdBot botNamed(String name) { return LivingPopulationManager.this.botNamed(name); }
		@Override public long SHUTDOWN_WAIT_MS() { return SHUTDOWN_WAIT_MS; }
		@Override public long SHUTDOWN_TERMINATE_MS() { return SHUTDOWN_TERMINATE_MS; }
		@Override public long SHUTDOWN_HANDOFF_MS() { return SHUTDOWN_HANDOFF_MS; }
		@Override public long TEST_GEAR_EVERY_MS() { return TEST_GEAR_EVERY_MS; }
		@Override public long RELATION_TICK_MS() { return RELATION_TICK_MS; }
		@Override public long MOVE_TICK_MS() { return MOVE_TICK_MS; }
		@Override public long FLOOR_GUARD_MS() { return FLOOR_GUARD_MS; }
		@Override public long SPEED_LOG_MS() { return SPEED_LOG_MS; }
		@Override public Object owner() { return LivingPopulationManager.this; }

		@Override public double aggroRisk() { return _aggroRisk; }
		@Override public double blessedDamage() { return _blessedDamage; }
		@Override public CopyOnWriteArrayList<ColdBot> bots() { return _bots; }
		@Override public double[] buffShares() { return _buffShares; }
		@Override public ZoneCatalog catalog() { return _catalog; }
		@Override public void setCatalog(ZoneCatalog value) { _catalog = value; }
		@Override public ZoneCombat combat() { return _combat; }
		@Override public void setCombat(ZoneCombat value) { _combat = value; }
		@Override public String combatFile() { return _combatFile; }
		@Override public ZoneCombat.Params combatParams() { return _combatParams; }
		@Override public boolean combatRates() { return _combatRates; }
		@Override public LivingPopulationConfig config() { return _config; }
		@Override public void setConfig(LivingPopulationConfig value) { _config = value; }
		@Override public ColdBotDao dao() { return _dao; }
		@Override public boolean expGap() { return _expGap; }
		@Override public SimExport export() { return _export; }
		@Override public void setExport(SimExport value) { _export = value; }
		@Override public long exportMaxBytes() { return _exportMaxBytes; }
		@Override public boolean exportOn() { return _exportOn; }
		@Override public long exportSampleMs() { return _exportSampleMs; }
		@Override public double[] extraMonsters() { return _extraMonsters; }
		@Override public FestivalDirector festival() { return _festival; }
		@Override public GearCatalog gear() { return _gear; }
		@Override public void setGear(GearCatalog value) { _gear = value; }
		@Override public boolean gearTradeCraftable() { return _gearTradeCraftable; }
		@Override public Set<Integer> stockFirstGear(String town) { return LivingPopulationManager.this.stockFirstGear(town); }
		@Override public int gearTradePercent() { return _gearTradePercent; }
		@Override public HotColdHandoff handoff() { return _handoff; }
		@Override public double[] hpDeaths() { return _hpDeaths; }
		@Override public long lastStockSweep() { return _lastStockSweep; }
		@Override public void setLastStockSweep(long value) { _lastStockSweep = value; }
		@Override public boolean mammonVisits() { return _mammonVisits; }
		@Override public boolean partyOn() { return _partyOn; }
		@Override public ZoneCombat.PartyParams partyParams() { return _partyParams; }
		@Override public int populationTarget() { return _populationTarget; }
		@Override public void setPopulationTarget(int value) { _populationTarget = value; }
		@Override public QuestBook questBook() { return _questBook; }
		@Override public void setQuestBook(QuestBook value) { _questBook = value; }
		@Override public Set<Integer> questExclude() { return _questExclude; }
		@Override public ColdQuest.Data quests() { return _quests; }
		@Override public void setQuests(ColdQuest.Data value) { _quests = value; }
		@Override public boolean questsOn() { return _questsOn; }
		@Override public RaidDirector.Config raidConfig() { return _raidConfig; }
		@Override public LivingPopulationRaidRuntime raidRuntime() { return _raidRuntime; }
		@Override public RaidDirector raids() { return _raids; }
		@Override public void setRaids(RaidDirector value) { _raids = value; }
		@Override public boolean raidsIdle() { return _raidsIdle; }
		@Override public void setRaidsIdle(boolean value) { _raidsIdle = value; }
		@Override public Random random() { return _random; }
		@Override public double rangedWalk() { return _rangedWalk; }
		@Override public boolean resetPending() { return _resetPending; }
		@Override public boolean rotationTtk() { return _rotationTtk; }
		@Override public int rotationWindow() { return _rotationWindow; }
		@Override public boolean selfHeal() { return _selfHeal; }
		@Override public double[] shotModel() { return _shotModel; }
		@Override public double soulshotDamage() { return _soulshotDamage; }
		@Override public double spiritshotDamage() { return _spiritshotDamage; }
		@Override public AtomicBoolean started() { return _started; }
		@Override public boolean startingBuffs() { return _startingBuffs; }
		@Override public boolean stockSaving() { return _stockSaving; }
		@Override public void setStockSaving(boolean value) { _stockSaving = value; }
		@Override public StrifeContest strife() { return _strife; }
		@Override public TownStock townStock() { return _townStock; }
		@Override public TownStockDao townStockDao() { return _townStockDao; }
		@Override public boolean townStockShops() { return _townStockShops; }
		@Override public boolean travel() { return _travel; }
		@Override public void setTravel(boolean value) { _travel = value; }
		@Override public TravelConfig travelConfig() { return _travelConfig; }
		@Override public void setTravelConfig(TravelConfig value) { _travelConfig = value; }
		@Override public boolean zoneEvasion() { return _zoneEvasion; }
		@Override public boolean zoneExp() { return _zoneExp; }
		@Override public boolean zoneRest() { return _zoneRest; }
		@Override public java.util.Set<Integer> questsOff(Path file) { return LivingPopulationManager.this.questsOff(file); }
		@Override public void onDecision(ColdBot bot, long at, String key, String text, String detail) { LivingPopulationManager.this.onDecision(bot, at, key, text, detail); }
		@Override public SimExport.Position exportPosition(ColdBot bot) { return LivingPopulationManager.this.exportPosition(bot); }
		@Override public String exportEconomy(long now) { return LivingPopulationManager.this.exportEconomy(now); }
		@Override public void loadTestGear() { LivingPopulationManager.this.loadTestGear(); }
		@Override public String className(int classId) { return LivingPopulationManager.this.className(classId); }
		@Override public void newAnalysisRun() { LivingPopulationManager.this.newAnalysisRun(); }
		@Override public long storePrice(int itemId) { return LivingPopulationManager.this.storePrice(itemId); }
		@Override public double marketFactor(int itemId) { return LivingPopulationManager.this.marketFactor(itemId); }
		@Override public TownShops.OrderDesk stallDesk() { return _stalls; }
		@Override public boolean orderableBy(int itemId, long buyer) { return LivingPopulationManager.this.orderableBy(itemId, buyer); }
		@Override public boolean craftedByOther(int itemId, long buyer) { return LivingPopulationManager.this.craftedByOther(itemId, buyer); }
		@Override public long shotFloor(int itemId) { return LivingPopulationManager.this.shotFloor(itemId); }
		@Override public void listenForQuestKills(ColdQuest.Data quests) { LivingPopulationManager.this.listenForQuestKills(quests); }
		@Override public void dropQuestKillListeners() { LivingPopulationManager.this.dropQuestKillListeners(); }
		@Override public void listenForCrystalKills() { LivingPopulationManager.this.listenForCrystalKills(); }
		@Override public void seed(long now) { LivingPopulationManager.this.seed(now); }
		@Override public void renamePlaceholders(List<ColdBot> bots) { LivingPopulationManager.this.renamePlaceholders(bots); }
		@Override public int dwarfLine(long botId) { return LivingPopulationManager.this.dwarfLine(botId); }
		@Override public boolean holdsCursed(ColdBot bot) { return LivingPopulationManager.this.holdsCursed(bot); }
		@Override public void migrateZones(List<ColdBot> bots) { LivingPopulationManager.this.migrateZones(bots); }
		@Override public void walkBackFromFishing(ColdBot bot, long now) { LivingPopulationManager.this.walkBackFromFishing(bot, now); }
		@Override public boolean isFish(int itemId) { return LivingPopulationManager.this.isFish(itemId); }
		@Override public void endFishing(ColdBot bot, long now, ColdLife.Context life, long lurePrice) { LivingPopulationManager.this.endFishing(bot, now, life, lurePrice); }
		@Override public long price(int itemId) { return LivingPopulationManager.this.price(itemId); }
		@Override public void payOwner(long id, long adena, EconomyLedger.Flow flow, String town) { LivingPopulationManager.this.payOwner(id, adena, flow, town); }
		@Override public void stopRaidMeasurer() { LivingPopulationManager.this.stopRaidMeasurer(); }
		@Override public void payOwner(long id, long adena) { LivingPopulationManager.this.payOwner(id, adena); }
		@Override public void loadBusyHours() { LivingPopulationManager.this.loadBusyHours(); }
		@Override public void loadRaidStats() { LivingPopulationManager.this.loadRaidStats(); }
		@Override public void loadRaidTimers() { LivingPopulationManager.this.loadRaidTimers(); }
		@Override public void removeSummons() { LivingPopulationManager.this.removeSummons(); }
		@Override public void loadShotDemand() { LivingPopulationManager.this.loadShotDemand(); }
		@Override public void loadClock() { LivingPopulationManager.this.loadClock(); }
		@Override public void loadGearOrders() { LivingPopulationManager.this.loadGearOrders(); }
		@Override public void loadRequests() { LivingPopulationManager.this.loadRequests(); }
		@Override public void startClans() { LivingPopulationManager.this.startClans(); }
		@Override public void loadStrife() { LivingPopulationManager.this.loadStrife(); }
		@Override public ZoneCatalog.Point mammonAt(int npcId) { return LivingPopulationManager.this.mammonAt(npcId); }
		@Override public int castleOf(ColdBot bot) { return LivingPopulationManager.this.castleOf(bot); }
		@Override public void loadLedger() { LivingPopulationManager.this.loadLedger(); }
		@Override public void resumeReset() { LivingPopulationManager.this.resumeReset(); }
		@Override public void readRequests() { LivingPopulationManager.this.readRequests(); }
		@Override public void removeRequested() { LivingPopulationManager.this.removeRequested(); }
		@Override public String QUEST_DIR() { return QUEST_DIR; }
		@Override public String QUESTS_INI() { return QUESTS_INI; }
		@Override public QuestBook.Rates SERVER_QUEST_RATES() { return SERVER_QUEST_RATES; }
	});

	protected LivingPopulationManager()
	{
	}

	/**
	 * Starts the cold simulation from the supplied configuration. Idempotent: a second call while running is ignored.
	 * When the config is disabled this returns without touching anything. Loads existing bots, seeds the initial
	 * population when the table is empty, and schedules the resolver and the monitoring snapshot.
	 * @param config the module configuration
	 */
	public void start(LivingPopulationConfig config)
	{
		start(config, TravelConfig.defaults());
	}

	/**
	 * Sets the zone combat model's tuning and data file. Call before {@link #start(LivingPopulationConfig, TravelConfig)}.
	 * @param params the tuning ({@code enabled} false keeps the flat kill and death rates)
	 * @param dataFile the generated zone_combat.tsv
	 * @param buffShares per role (tank, melee, bow, mage) the share of the buffer party's buffs the bots have while leveling, 0 to 1 (null or zeros = unbuffed)
	 * @param expLevelGap whether hunting pays x 5/6 a level past 5 levels above the zone's monsters, as the server does (uses the same data file)
	 */
	public void setZoneLimits(boolean respawnLimit, double respawnShare, double aggroRisk, boolean zoneExp)
	{
		_zoneExp = zoneExp;
		_respawnLimit = respawnLimit;
		_respawnShare = respawnShare;
		_aggroRisk = aggroRisk;
	}

	private volatile boolean _startingBuffs = true;
	private volatile double _rangedWalk = 0.5;
	private volatile int _rotationWindow = 60;
	private volatile double[] _hpDeaths = { 0.0, 0.002 };
	private volatile double[] _extraMonsters = { 0.15, 0.075, 0.04, 0.02, 0.01 };
	private volatile double[] _shotModel = { 0.0, 1.4, 2.4, 2.2 };
	private volatile boolean _selfHeal = true;

	private volatile boolean _questsOn = true; // Quests: bots take the starter quests of quests.xml
	private volatile int _questMax = 3; // MaxActiveQuests
	private volatile double _questBonus = 0.25; // QuestZoneBonusPercent, as a share
	private volatile Set<Integer> _questExclude = Set.of(); // QuestExclude
	private volatile QuestBook _questBook; // read at start next to the zones file, null when off or missing

	/**
	 * @param on whether bots take quests
	 * @param maxActive how many quests a bot has under way at most
	 * @param zoneBonusPercent how much more a zone where its quest monsters live is worth to it
	 * @param exclude quest ids never taken
	 */
	public void setQuests(boolean on, int maxActive, int zoneBonusPercent, Set<Integer> exclude)
	{
		_questsOn = on;
		_questMax = Math.max(1, Math.min(10, maxActive));
		_questBonus = Math.max(0, Math.min(500, zoneBonusPercent)) / 100.0;
		_questExclude = (exclude == null) ? Set.of() : Set.copyOf(exclude);
	}

	/** The quest reward rates of Rates.ini, applied the way the quest scripts apply them, so bots get what a player gets. */
	private static final QuestBook.Rates SERVER_QUEST_RATES = new QuestBook.Rates()
	{
		@Override
		public long rate(int itemId, long count)
		{
			if (itemId == DropYield.ADENA)
			{
				return (long) (count * RatesConfig.RATE_QUEST_REWARD_ADENA);
			}
			if (!RatesConfig.RATE_QUEST_REWARD_USE_MULTIPLIERS)
			{
				return (long) (count * RatesConfig.RATE_QUEST_REWARD);
			}
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			if (!(item instanceof EtcItem))
			{
				return count;
			}
			switch (((EtcItem) item).getItemType())
			{
				case POTION:
				{
					return (long) (count * RatesConfig.RATE_QUEST_REWARD_POTION);
				}
				case SCRL_ENCHANT_WP:
				case SCRL_ENCHANT_AM:
				case SCROLL:
				{
					return (long) (count * RatesConfig.RATE_QUEST_REWARD_SCROLL);
				}
				case RECIPE:
				{
					return (long) (count * RatesConfig.RATE_QUEST_REWARD_RECIPE);
				}
				case MATERIAL:
				{
					return (long) (count * RatesConfig.RATE_QUEST_REWARD_MATERIAL);
				}
				default:
				{
					return (long) (count * RatesConfig.RATE_QUEST_REWARD);
				}
			}
		}

		@Override
		public long exp(long exp)
		{
			return (long) (exp * RatesConfig.RATE_QUEST_REWARD_XP);
		}

		@Override
		public long sp(long sp)
		{
			return (long) (sp * RatesConfig.RATE_QUEST_REWARD_SP);
		}
	};

	private volatile boolean _hotPartyPulls = true;
	private volatile Map<String, Integer> _raceShares; // module.ini RaceShare*: each race's share of new bots, null for an even split over the starting classes

	/** @param on whether bot parties play the Festival of Darkness on paper (BotFestival) */
	/** @param seed SimSeed: 0 leaves the manager's random unseeded; any other value seeds it at every start */
	public void setSimSeed(long seed)
	{
		_simSeed = seed;
	}

	public void setBotFestival(boolean on)
	{
		_festival.setEnabled(on);
	}

	private volatile boolean _festivalCountsForScore; // BotFestivalCountsForScore: off, a bot party's win never moves the real competition score

	/** @param on whether a bot party's festival win also gives its side the real competition's festival points (BotFestivalCountsForScore) */
	public void setBotFestivalCountsForScore(boolean on)
	{
		_festivalCountsForScore = on;
	}

	/** @param params real parties between living bots (phase 5): who groups, for how long, and when they split */
	public void setRealParties(BotParties.Params params)
	{
		_realParties = (params == null) ? BotParties.Params.defaults() : params;
	}

	/** @param shares module.ini RaceShareHuman to RaceShareDwarf: each race's share of new bots by race label (all 0 or null: an even split over the nine starting classes) */
	public void setRaceShares(Map<String, Integer> shares)
	{
		_raceShares = (shares == null) ? null : Map.copyOf(shares);
	}

	/** @param fileName module.ini PhaseFile: the phase file in the module's config folder (empty: off). Read when a fresh population is born, never for bots that already exist */
	public void setPhaseFile(String fileName)
	{
		_phaseFile = (fileName == null) ? "" : fileName.trim();
	}

	/** @param adena module.ini CustomBotStartAdena: the adena a custom bot born above level 1 starts with (the same at every starting level) */
	public void setCustomStartAdena(long adena)
	{
		_customStartAdena = Math.max(0L, adena);
	}

	/** @param on module.ini HotPartyPulls: whether the party pass calls cold bots into parties with a live member (off: such a party is closed to them) */
	public void setHotPartyPulls(boolean on)
	{
		_hotPartyPulls = on;
	}

	/**
	 * @param params the crowding settings: learned crowding, share before fighting, stickiness, busy hours (CrowdRules). All off keeps the exact live count
	 */
	public void setCrowd(CrowdRules.Params params)
	{
		_crowdParams = (params == null) ? CrowdRules.Params.defaults() : params;
		ColdLife.setCrowd((_crowdParams.learn() || _crowdParams.sticky()) ? _crowd : null, _crowdParams);
	}

	public void setParty(boolean on, boolean healers, ZoneCombat.PartyParams params)
	{
		_partyOn = on;
		_partyHealers = healers;
		_partyParams = params;
	}

	public void setRestAndEvasion(boolean rest, boolean evasion)
	{
		_zoneRest = rest;
		_zoneEvasion = evasion;
	}

	public void setRotationTtk(boolean on)
	{
		_rotationTtk = on;
	}

	public void setStartingBuffs(boolean on)
	{
		_startingBuffs = on;
	}

	public void setRangedWalk(double factor)
	{
		_rangedWalk = factor;
	}

	/** @param on whether a kill's shots follow its hits; the seconds between attacks of melee, archers and mage casts */
	/** @param on whether cold deaths come from the HP model; how many standard deviations above an average fight's damage a bot keeps in HP before it sits */
	public void setExtraMonsters(double[] chances)
	{
		_extraMonsters = chances.clone();
	}

	public void setHpDeaths(boolean on, double fightRisk)
	{
		_hpDeaths = new double[] { on ? 1.0 : 0.0, fightRisk };
	}

	/** @param seconds the rotation window cold fights read (60 = the one-minute average; 0 = nearest the fight) */
	public void setRotationWindow(int seconds)
	{
		_rotationWindow = seconds;
	}

	public void setShotModel(boolean on, double meleeInterval, double bowInterval, double castInterval)
	{
		_shotModel = new double[] { on ? 1.0 : 0.0, meleeInterval, bowInterval, castInterval };
	}

	/** @param on whether mages, healers and summoners heal themselves (and summoners their servitor) with the heals they have learned */
	public void setSelfHeal(boolean on)
	{
		_selfHeal = on;
	}

	/**
	 * @param hours how long until half of the unsold town stock is cleared out and its owners are paid the vendor price
	 */
	public void setTownStockHalfLife(double hours)
	{
		_stockHalfLifeHours = Math.max(0.1, hours);
	}

	/**
	 * @param on whether hunters keep their loot as their own listings in town stock (paid when a player or a bot buys it)
	 *            instead of selling it to the trader on the spot (FPC-537)
	 * @param hours how long a listing waits unsold before the trader buys it at its usual price
	 */
	public void setHunterListings(boolean on, double hours)
	{
		_huntersOwnLoot = on;
		_hunterListingHours = Math.max(0.1, hours);
	}

	/**
	 * @param percent UnsoldListingPricePercent (FPC-542): what the trader pays for a hunter listing nobody bought in HunterListingHours,
	 *            in percent of the NPC vendor price; 0 = the trader's usual price (TraderPricePercent), as before
	 */
	public void setUnsoldListingPrice(int percent)
	{
		_unsoldListingPercent = Math.max(0, percent);
	}

	/**
	 * @param on whether crafters turn their wants into buy orders with the adena held, and hunters sell into them (FPC-539)
	 * @param hours how long an order stays up before what is left of it goes back to its buyer
	 * @param pricePercent what an order pays per piece, in percent of the reference price
	 * @param budgetPercent the most of its adena a crafter puts into new orders at once
	 */
	public void setBuyOrders(boolean on, double hours, int pricePercent, int budgetPercent)
	{
		_buyOrdersOn = on;
		_buyOrderHours = Math.max(0.1, hours);
		_buyOrderPricePercent = Math.max(1, pricePercent);
		_buyOrderBudgetPercent = Math.max(0, Math.min(100, budgetPercent));
	}

	/**
	 * Gear from bots first (FPC-540, shop economy phase 5).
	 * @param on whether a bot buys gear that other bots sell in its town before buying it "from another player", and orders
	 *            a piece nobody sells from the other bots first (a gear wish order; needs BuyOrders)
	 * @param tradePercent GearTradePricePercent: what gear bought "from another player" costs, in percent of the reference
	 *            price (100 = as before)
	 * @param orderHours how long a gear wish order stays up before its adena goes back and the bot buys the piece the old way
	 */
	public void setGearFromBots(boolean on, int tradePercent, double orderHours)
	{
		_gearFromBots = on;
		_gearTradePercent = Math.max(1, tradePercent);
		_gearOrderHours = Math.max(0.1, orderHours);
		final GearCatalog gear = _gear;
		if (gear != null)
		{
			gear.setTradePricePercent(_gearTradePercent);
		}
	}

	/** @return the pieces of gear other bots sell in a town, with gear from bots first on (FPC-540); else none */
	Set<Integer> stockFirstGear(String town)
	{
		final ColdLife.Storage storage = _storage;
		return (_gearFromBots && (storage != null)) ? storage.usedGear(town).keySet() : Set.of(); // as the second-hand offers that replace them
	}

	/** @return GearTradePricePercent */
	int gearTradePercent()
	{
		return _gearTradePercent;
	}

	/**
	 * @param on true: hunted loot goes into the town stock and the fake-player SELL vendors sell it; false: bots are paid
	 *            for their loot at once and the vendors roll their own stock, as before the town stock (read at start)
	 */
	public void setTownStockShops(boolean on)
	{
		_townStockShops = on;
	}

	private volatile boolean _botDyes = true;

	/** @param on module.ini BotDyes: whether bots draw and drop hennas at a Symbol Maker (off: the Context has no henna list, so cold and hot do none; worn symbols stay) */
	public void setBotDyes(boolean on)
	{
		_botDyes = on;
	}

	private boolean _exportOn;
	private long _exportSampleMs;
	private long _exportMaxBytes;
	private volatile SimExport _export; // written by start and stop, read by the resolver thread

	// GMs watching a bot (".livingpop watch"): bot id -> GM object ids. Read by whatever thread logs a decision.
	private final ConcurrentHashMap<Long, Set<Integer>> _watchers = new ConcurrentHashMap<>();

	/** Shot demand is averaged over this many hours in the economy snapshot (the Merchant's default MerchantDemandHours). */
	private static final int EXPORT_DEMAND_HOURS = 6;

	/**
	 * Where a bot is for the analysis samples: its live character's position when it is hot; otherwise (cold) where it last
	 * fought (its row's hunting spot, while it hunts), a point of its zone, or its town's arrival point.
	 */
	private SimExport.Position exportPosition(ColdBot bot)
	{
		ZoneCatalog.Point live = null;
		if (_handoff.isHot(bot.getId()))
		{
			final Player player = World.getInstance().getPlayer((int) bot.getCharId());
			if (player == null)
			{
				return SimExport.Position.NONE; // its character is not found: the cold row is stale while it is hot
			}
			live = new ZoneCatalog.Point(player.getX(), player.getY(), player.getZ());
		}
		final ZoneCatalog catalog = _catalog;
		final boolean hunting = ColdLife.HUNTING.equals(bot.getActivity());
		final ZoneCatalog.Point fight = (hunting && ((bot.getX() != 0) || (bot.getY() != 0))) ? new ZoneCatalog.Point(bot.getX(), bot.getY(), bot.getZ()) : null; // the hunt span's result is where it stands
		final ZoneCatalog.Zone zone = catalog.zone(bot.getZone());
		final ZoneCatalog.Point zonePoint = (hunting && (zone != null) && !zone.spots().isEmpty()) ? zone.spots().get(0) : null;
		final ZoneCatalog.Town town = catalog.town(bot.getTown());
		final ZoneCatalog.Point townPoint = (town == null) ? null : town.arrival();
		final SimExport.Position chosen = SimExport.choosePosition(live, fight, zonePoint, townPoint);
		if (chosen.known() || ((bot.getX() == 0) && (bot.getY() == 0)))
		{
			return chosen;
		}
		return new SimExport.Position(bot.getX(), bot.getY(), bot.getZ(), SimExport.POS_TRAVEL); // not hunting and no town known: where its legs and activities last left it
	}

	/** The economy snapshot line for the analysis export (see {@link SimExport#economyLineFor}). */
	private String exportEconomy(long now)
	{
		int coldBots = 0;
		long coldAdena = 0L;
		for (ColdBot bot : _bots)
		{
			if (!_handoff.isHot(bot.getId()))
			{
				coldBots++;
				coldAdena += bot.getAdena();
			}
		}
		return SimExport.economyLineFor(now, coldBots, coldAdena, EconomyLedger.get(), _exportSampleMs, _townStock.totals(), itemId ->
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			return (item == null) ? 0L : Math.max(0L, item.getReferencePrice() / 2L); // the market view's price
		}, _shotDemand, EXPORT_DEMAND_HOURS);
	}

	/** Every bot decision: to the analysis export when on, and to the GMs watching that bot. Keep it quick (no IO). */
	private void onDecision(ColdBot bot, long at, String key, String text, String detail)
	{
		final SimExport export = _export;
		if (export != null)
		{
			export.decision(bot, at, key, text, detail);
		}
		if (_watchers.isEmpty())
		{
			return;
		}
		final Set<Integer> gms = _watchers.get(bot.getId());
		if (gms == null)
		{
			return;
		}
		for (Integer id : gms)
		{
			final Player gm = World.getInstance().getPlayer(id);
			if ((gm == null) || !gm.isOnline())
			{
				gms.remove(id); // logged out: stop watching for them
				continue;
			}
			gm.sendMessage("[" + bot.getName() + "] " + text);
		}
	}

	/**
	 * GM tool: shows this bot's decisions to the GM as they are made.
	 * @param gm the GM
	 * @param name the bot's name
	 * @return the lines to show
	 */
	public List<String> watchBot(Player gm, String name)
	{
		final ColdBot bot = botNamed(name);
		if (bot == null)
		{
			return List.of("No bot named " + name + ".");
		}
		_watchers.computeIfAbsent(bot.getId(), id -> ConcurrentHashMap.newKeySet()).add(gm.getObjectId());
		final List<String> lines = new ArrayList<>();
		lines.add("Watching " + bot.getName() + ": its decisions appear here as it makes them. \".livingpop watch off\" stops.");
		lines.addAll(botDetailLines(bot.getName(), 5));
		return lines;
	}

	/**
	 * GM tool: stops every watch of this GM.
	 * @param gm the GM
	 * @return the answer
	 */
	public String unwatch(Player gm)
	{
		int stopped = 0;
		for (Map.Entry<Long, Set<Integer>> entry : _watchers.entrySet())
		{
			if (entry.getValue().remove(gm.getObjectId()))
			{
				stopped++;
			}
		}
		_watchers.values().removeIf(Set::isEmpty);
		return (stopped == 0) ? "You are not watching any bot." : ("Stopped watching " + stopped + " bot(s).");
	}

	/**
	 * GM tool: teleports the GM to a bot (its live character when hot, else where its row says it is). Near it, the
	 * handoff makes a cold bot hot as usual.
	 * @param gm the GM
	 * @param name the bot's name
	 * @return the answer
	 */
	public String gotoBot(Player gm, String name)
	{
		final ColdBot bot = botNamed(name);
		if (bot == null)
		{
			return "No bot named " + name + ".";
		}
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		final int x = (live != null) ? live.getX() : bot.getX();
		final int y = (live != null) ? live.getY() : bot.getY();
		final int z = (live != null) ? live.getZ() : org.l2jmobius.gameserver.geoengine.GeoEngine.getInstance().getHeight(bot.getX(), bot.getY(), bot.getZ());
		if ((x == 0) && (y == 0))
		{
			return bot.getName() + " has no position yet.";
		}
		gm.teleToLocation(new Location(x, y, z));
		return "Teleported to " + bot.getName() + " (" + ((live != null) ? "live" : "cold, " + bot.getActivity()) + ").";
	}

	/**
	 * GM tool: keeps a bot live (hot) wherever you are, or lets it go and cools it.
	 * @param gm the GM, told the result
	 * @param name the bot's name
	 * @param hot true to keep it live, false to cool it
	 * @return the answer now (the result follows when the resolver has done it)
	 */
	public String setBotHot(Player gm, String name, boolean hot)
	{
		return setBotHot(name, hot, gm::sendMessage);
	}

	/**
	 * Keeps a bot live (hot) wherever players are, or lets it go and cools it (the GM command and the scenario tests).
	 * @param name the bot's name
	 * @param hot true to keep it live, false to cool it
	 * @param reply told the result once the resolver has done it
	 * @return the answer now
	 */
	public String setBotHot(String name, boolean hot, java.util.function.Consumer<String> reply)
	{
		final ColdBot bot = botNamed(name);
		if (bot == null)
		{
			return "No bot named " + name + ".";
		}
		if (hot && (LivingClock.speed() > 1))
		{
			return "Bots do not go hot while the cold simulation runs at " + LivingClock.speed() + "x.";
		}
		final ScheduledExecutorService executor = _executor;
		if (executor == null)
		{
			return "The simulation is not running.";
		}
		try
		{
			executor.execute(() ->
			{
				try
				{
					final String why = hot ? _handoff.pin(bot, LivingClock.now()) : _handoff.unpin(bot);
					reply.accept((why == null) ? (bot.getName() + (hot ? " is kept live until \".livingpop cold " + bot.getName() + "\"." : " is let go and cools (it goes live again while a player is near).")) : (bot.getName() + ": " + why + "."));
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: " + (hot ? "hot" : "cold") + " " + bot.getName() + " failed: " + e.getMessage(), e);
					reply.accept(bot.getName() + ": that failed, see the server log.");
				}
			});
		}
		catch (RejectedExecutionException e)
		{
			return "The simulation is stopping.";
		}
		return hot ? ("Making " + bot.getName() + " live...") : ("Cooling " + bot.getName() + "...");
	}

	/**
	 * Drafts live bots for a module's PvP event ({@code ModuleTeams.draft}): the pick, the going live and the holding run on the resolver thread exactly
	 * as {@link #setBotHot} pins a bot for a GM. {@code ready} is called once, on a game thread, with the live characters that arrived (an empty list when
	 * nobody could be drafted: the simulation is off or sped up, or no bot fits).
	 * @param level the level the event centres on
	 * @param spread the levels either side that count
	 * @param count how many bots at most
	 * @param classOk whether the event takes a class (by id)
	 * @param ready told which bots came
	 */
	public void draftBots(int level, int spread, int count, IntPredicate classOk, Consumer<List<Player>> ready)
	{
		final AtomicBoolean told = new AtomicBoolean();
		final Consumer<List<Player>> once = bots ->
		{
			if (told.compareAndSet(false, true))
			{
				ready.accept(bots);
			}
		};
		final ScheduledExecutorService executor = _executor;
		if ((executor == null) || _closing || (LivingClock.speed() > 1)) // no bot goes hot while the cold simulation runs sped up
		{
			ThreadPool.execute(() -> once.accept(List.of()));
			return;
		}
		try
		{
			executor.execute(() ->
			{
				try
				{
					_handoff.draft(_bots, level, spread, count, classOk, once, LivingClock.now());
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: drafting bots for a PvP event failed: " + e.getMessage(), e);
					ThreadPool.execute(() -> once.accept(List.of()));
				}
			});
		}
		catch (RejectedExecutionException e)
		{
			ThreadPool.execute(() -> once.accept(List.of())); // the simulation is stopping
		}
	}

	/** Gives a drafted bot back from a PvP event (see {@link HotColdHandoff#releaseDraft}). Game thread. */
	public void releaseDrafted(Player bot)
	{
		_handoff.releaseDraft(bot);
	}

	/** Adds a line to a living bot's decision log (a war battle's entry and exit). Any thread. */
	public void logBotDecision(long botId, String text)
	{
		final ColdBot bot = botById(botId);
		if (bot != null)
		{
			bot.getDecisions().add(LivingClock.now(), null, text);
		}
	}

	/** Holds a hot living bot for a war battle (see {@link HotColdHandoff#holdForWar}). Game thread. */
	public boolean holdForWar(Player bot)
	{
		return _handoff.holdForWar(bot);
	}

	/** Lets a war-held bot go (see {@link HotColdHandoff#releaseWar}). Game thread. */
	public void releaseWar(Player bot)
	{
		_handoff.releaseWar(bot);
	}

	/** The gear each bot wore before a test set was put on it (the test-gear module), by bot id; saved so a release after a restart restores it. */
	/** Whether each held bot had claimed its newbie reward before its test set (the set's stock marks it claimed); given back on a release, saved with the gear. */

	private final LivingPopulationTestGear _testGear = new LivingPopulationTestGear(new LivingPopulationTestGear.Host()
	{
		@Override public List<ColdBot> bots() { return _bots; }
		@Override public GearCatalog gear() { return _gear; }
		@Override public ColdBotDao dao() { return _dao; }
		@Override public HotColdHandoff handoff() { return _handoff; }
		@Override public ScheduledExecutorService executor() { return _executor; }
		@Override public void saveTestGear() { LivingPopulationManager.this.saveTestGear(); }
		@Override public ColdBot botById(long id) { return LivingPopulationManager.this.botById(id); }
		@Override public int shotOf(ColdBot bot, int tierStep) { return LivingPopulationManager.this.shotOf(bot, tierStep); }
		@Override public String gearNames(Map<LivingGear.Slot, Integer> gear) { return LivingPopulationManager.this.gearNames(gear); }
		@Override public int dressPlayer(Player player, int grade) { return LivingPopulationManager.this.dressPlayer(player, grade); }
		@Override public void stockTestConsumables(Player player, int grade) { LivingPopulationManager.this.stockTestConsumables(player, grade); }
	});

	/**
	 * @param objectId a character's object id
	 * @return whether it is a living bot's character
	 */
	public boolean isLivingBot(int objectId)
	{
		return botOfCharacter(objectId) != null;
	}

	/**
	 * @param objectId a character's object id
	 * @return the living bot that character belongs to, or null
	 */
	public ColdBot botOfCharacter(int objectId)
	{
		for (ColdBot bot : _bots)
		{
			if (bot.getCharId() == objectId)
			{
				return bot;
			}
		}
		return null;
	}

	/**
	 * Where a living bot's character is in the world while no live character stands for it (a cold bot): its last known spot.
	 * The cursed weapon map asks this for a sword a cold bot took up (CursedWeapon.getWorldPosition).
	 * @param objectId a character's object id
	 * @return its living bot's last known spot, or null when it is no living bot or has no spot yet
	 */
	public Location coldPosition(int objectId)
	{
		for (ColdBot bot : _bots)
		{
			if (bot.getCharId() == objectId)
			{
				return ((bot.getX() == 0) && (bot.getY() == 0)) ? null : new Location(bot.getX(), bot.getY(), bot.getZ());
			}
		}
		return null;
	}

	/**
	 * Puts a full test set on living bots and holds it: each wears the best piece of the grade in every slot for its class
	 * and buys, puts on and wishes for no other gear until {@link #testGearRelease}. Runs on the population thread.
	 * @param grade the grade (0 no grade to 5 S), or -1 for the grade each bot's level allows
	 * @param charIds the characters of the bots to dress, or null for every living bot
	 * @param reply told the result once done
	 * @return the answer now
	 */
	public String testGear(int grade, Set<Integer> charIds, java.util.function.Consumer<String> reply)
	{
		return _testGear.testGear(grade, charIds, reply);
	}

	/**
	 * Gives every held bot back the gear it wore before its test set, and lets it shop for gear again. Runs on the population thread.
	 * @param reply told the result once done
	 * @return the answer now
	 */
	public String testGearRelease(java.util.function.Consumer<String> reply)
	{
		return _testGear.testGearRelease(reply);
	}

	/** Ends a bot's test hold once its own gear is back: drops the backup, gives back its newbie reward flag, lets it shop for gear and saves the file. */
	private void endTestHold(long id, ColdBot bot)
	{
		_testGear.endTestHold(id, bot);
	}

	/** TestGearBots: OFF (none), AUTO (the grade each bot's level allows) or a grade 0 (no grade) to 5 (S). */
	public static final int TEST_GEAR_OFF = -2;
	private static final long TEST_GEAR_EVERY_MS = 60_000L;

	/**
	 * Every living bot wears a held test set without a GM command (TestGearBots): {@link #TEST_GEAR_OFF}, -1 for the grade
	 * each bot's level allows (it is dressed again when it reaches a new grade), or a grade. Turning it off later does not
	 * undress anyone: {@code .testgear release} does.
	 * @param grade the setting
	 */
	public void setTestGearAll(int grade)
	{
		_testGear.setTestGearAll(grade);
	}

	/** Once a minute with TestGearBots on: dresses each bot not in its test set yet (new bots, a new grade with AUTO). */
	private long _simTestGearAt; // resolver thread: sim time of the last test-gear pass above speed 1

	/**
	 * Above speed 1, once per resolver tick (resolver thread): the passes the snapshot tick (every SnapshotIntervalSeconds of REAL time)
	 * and the test-gear tick (every minute of real time) make by sim time at speed 1, so they keep pace with the sim clock. The snapshot
	 * and test-gear ticks skip them meanwhile; at speed 1 nothing changes.
	 */
	private boolean _manorOnSim; // resolver thread: the stock manor's periods are held and run on the sim calendar
	private boolean _fishOnSim; // resolver thread: the same for the Fishing Championship week
	private boolean _pointsOnSim; // resolver thread: and the raid points' daily reset and Monday pay-out

	/**
	 * Every resolver tick, at any speed (the module runs, whatever else is switched on): moves the manor's periods and the Fishing Championship week to the sim calendar above
	 * speed 1 and back at 1x. The stock real schedules are held only while this has taken them over (the flags), and handed back by {@link #releaseCalendars} at stop.
	 */
	private void calendarsTick()
	{
		final boolean fast = LivingClock.speed() > 1;
		final long now = LivingClock.now();
		try // one try for each calendar, and its flag is set only after its switch worked, so a throw is tried again and never skips the others
		{
			final org.l2jmobius.gameserver.managers.CastleManorManager manor = org.l2jmobius.gameserver.managers.CastleManorManager.getInstance();
			if (org.l2jmobius.gameserver.config.GeneralConfig.ALLOW_MANOR && (fast != _manorOnSim))
			{
				manor.setSimCalendar(fast, now);
				_manorOnSim = fast;
				LOGGER.info(fast ? ("LivingPopulation: the manor periods run on the sim calendar at " + LivingClock.speed() + "x (the stock real schedule is held).") : "LivingPopulation: the manor periods are back on the real schedule.");
			}
			if (_manorOnSim)
			{
				manor.simTick(now);
			}
		}
		catch (RuntimeException e)
		{
			calendarFailed("manor", e);
		}
		try
		{
			final org.l2jmobius.gameserver.managers.FishingChampionshipManager fishing = org.l2jmobius.gameserver.managers.FishingChampionshipManager.getInstance();
			if (org.l2jmobius.gameserver.config.GeneralConfig.ALT_FISH_CHAMPIONSHIP_ENABLED && (fast != _fishOnSim))
			{
				fishing.setSimCalendar(fast, now);
				_fishOnSim = fast;
			}
			if (_fishOnSim)
			{
				fishing.simTick(now);
			}
		}
		catch (RuntimeException e)
		{
			calendarFailed("championship", e);
		}
		try
		{
			final org.l2jmobius.gameserver.managers.RaidBossPointsManager points = org.l2jmobius.gameserver.managers.RaidBossPointsManager.getInstance();
			if (fast != _pointsOnSim)
			{
				points.setSimCalendar(fast, now);
				_pointsOnSim = fast;
				LOGGER.info(fast ? ("LivingPopulation: the raid points' daily reset and Monday clan pay-out run on the sim calendar at " + LivingClock.speed() + "x (the stock real timer does nothing meanwhile).") : "LivingPopulation: the raid points' reset is back on the real timer.");
			}
			if (_pointsOnSim)
			{
				points.simTick(now);
			}
		}
		catch (RuntimeException e)
		{
			calendarFailed("raid points", e);
		}
	}

	private final java.util.Set<String> _calendarFailed = new java.util.HashSet<>();

	/** Logs a sim calendar's failure once (it is tried again every tick). */
	private void calendarFailed(String calendar, RuntimeException e)
	{
		if (_calendarFailed.add(calendar))
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: the " + calendar + " sim calendar failed: " + e.getMessage() + "; tried again next tick.", e);
		}
	}

	/**
	 * At stop and shutdown (after the resolver has stopped, before the held rows are flushed): every stock real schedule a sim calendar holds runs
	 * again (the manor, the championship, the raid points, the boss respawns and altar waits, the Olympiad and Seven Signs, the castle, hall and
	 * cursed weapon clocks). The one place for it: a sim calendar adds its release here. Each release does nothing when its calendar was not held.
	 */
	void releaseCalendars()
	{
		try
		{
			if (_manorOnSim)
			{
				_manorOnSim = false;
				org.l2jmobius.gameserver.managers.CastleManorManager.getInstance().setSimCalendar(false, LivingClock.now());
			}
			if (_fishOnSim)
			{
				_fishOnSim = false;
				org.l2jmobius.gameserver.managers.FishingChampionshipManager.getInstance().setSimCalendar(false, LivingClock.now());
			}
			if (_pointsOnSim)
			{
				_pointsOnSim = false;
				org.l2jmobius.gameserver.managers.RaidBossPointsManager.getInstance().setSimCalendar(false, LivingClock.now());
			}
			_raidRuntime.releaseCalendars();
			LivingSieges.releaseClocks(); // the castle and hall sieges, the cursed weapons and the clan halls' timers go back to real time with real dates
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not hand a sim calendar back: " + e.getMessage(), e);
		}
		org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.release(); // the stock Olympiad and Seven Signs timers run again if the sim calendars held them
		org.l2jmobius.gameserver.model.sevensigns.LivingSevenSignsBridge.release();
	}

	/** Resolver thread: the time of the last {@link #timedWork(long)} pass at speed 1. */
	private long _timedWorkAt;

	/**
	 * The buy orders (their expiry pays the held adena back), the market review and the Seal of Strife. Above speed 1 they run from
	 * {@link #simTickWork()}; at speed 1 from the snapshot, at most once per resolve interval (FPC-696: before this they never ran at 1x, so expired
	 * buy orders kept their adena for good).
	 */
	private void timedWork()
	{
		final long now = LivingClock.now();
		if (_closing || ((now - _timedWorkAt) < _config.resolveIntervalMs()))
		{
			return; // not in the last snapshot of a shutdown
		}
		_timedWorkAt = now;
		timedWork(now);
	}

	private void timedWork(long now)
	{
		runBuyOrders(now);
		reviewMarket(now);
		if (_strife.roll(now))
		{
			LOGGER.info("LivingPopulation: a Seal of Strife contest ended. " + _strife.summary(now));
		}
	}

	private void simTickWork()
	{
		// shortcut: these run once per resolve interval (30 s of sim time by default) instead of every SnapshotIntervalSeconds (5 s) at speed 1; lower ColdResolveIntervalSeconds if a threshold shorter than that matters.
		final long now = LivingClock.now();
		try
		{
			sweepTownStock();
			overflowTownStock();
			checkRequests();
			expireGearOrders();
			timedWork(now);
			if ((now - _simTestGearAt) >= TEST_GEAR_EVERY_MS)
			{
				_simTestGearAt = now;
				_testGear.safeTestGearTick();
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: sim-time pass failed: " + e.getMessage(), e);
		}
	}

	private void safeTestGearTick()
	{
		_lifecycle.safeTestGearTick();
	}

	/**
	 * Gives a real character the test set of its class and grade (into its bag) and puts it on.
	 * @param player the character
	 * @param grade 0 (no grade) to 5 (S), or -1 for the grade its level allows
	 * @return how many pieces it was given, 0 when there is no set
	 */
	public int dressPlayer(Player player, int grade)
	{
		return _testGear.dressPlayer(player, grade);
	}

	/**
	 * Tops a character up with what a test with this grade of gear needs, so each class can use all it has learned:
	 * soulshots and blessed spiritshots of the grade, arrows of the grade, Greater Healing potions, a few
	 * Scrolls of Escape, and the item every skill it knows consumes (Spirit Ore, summoning crystals and the like) for
	 * {@link #TEST_REAGENT_CASTS} casts. Only what it lacks of each amount is given, so dressing it again adds no pile.
	 * @param player the character
	 * @param grade the grade of its test set
	 */
	public void stockTestConsumables(Player player, int grade)
	{
		_testGear.stockTestConsumables(player, grade);
	}

	/**
	 * A held bot carries the shots and arrows of its test set's grade, topped up (cold: the counts on its row; live: the
	 * items too, see {@link #stockTestConsumables}), so it never hunts without them because nobody sells them.
	 */
	private void stockTestBot(ColdBot bot, GearCatalog gear)
	{
		_testGear.stockTestBot(bot, gear);
	}

	/**
	 * TestGearAll on AUTO: a real character that levels into a new grade gets that grade's test set, as the bots do.
	 * @param player the character
	 * @param oldLevel its level before
	 * @param newLevel its level now
	 */
	public void onPlayerLevel(Player player, int oldLevel, int newLevel)
	{
		_testGear.onPlayerLevel(player, oldLevel, newLevel);
	}

	/** @return how many living bots wear a held test set */
	public int testGearHeld()
	{
		return _testGear.testGearHeld();
	}

	/** Runs a GM command's work on the population thread and tells the result. */
	private String onPopulationThread(java.util.function.Consumer<String> reply, java.util.function.Supplier<String> work)
	{
		return _testGear.onPopulationThread(reply, work);
	}

	/**
	 * Puts the test set of the grade on one bot and holds it (population thread).
	 * @return 1 when dressed, 0 when there is no set (no set of that grade for its class, or its row has no per-slot gear
	 *         yet), -1 when it is between cold and live (its character is not there to dress)
	 */
	private int dressTestGear(ColdBot bot, int grade, GearCatalog gear)
	{
		return _testGear.dressTestGear(bot, grade, gear);
	}

	/** Puts a set on a bot's row, and on its character when it is live (population thread). */
	/**
	 * @param dressing whether this puts a test set on (a live bot also gets the test loadout), else its own gear back
	 * @param after runs once the gear is on the row and, for a live bot, on its character (on the thread that did it)
	 */
	private void wearTestGear(ColdBot bot, Map<LivingGear.Slot, Integer> set, GearCatalog gear, String note, java.util.function.Consumer<Boolean> after)
	{
		_testGear.wearTestGear(bot, set, gear, note, after);
	}

	private Path testGearFile()
	{
		return _stateFiles.testGearFile();
	}

	/** Writes the held bots' own gear (and whether they had claimed their newbie reward) through a temporary file, so a crash mid-write never leaves a cut file. */
	private synchronized void saveTestGear()
	{
		_stateFiles.saveTestGear();
	}

	/** A hold survives a restart: the bots go on wearing their test set until released. */
	private void loadTestGear()
	{
		_stateFiles.loadTestGear();
	}

	/** @return the stuck watchdog's threshold in seconds; 0 = off */
	public int hotStuckSeconds()
	{
		return _handoff.stuckSeconds();
	}

	/** @return the hot bots the stuck watchdog holds stuck now, as {name, seconds still, activity} */
	public List<String[]> stuckBots()
	{
		return _handoff.stuckBots();
	}

	/**
	 * The live (hot) living bots for the GM panel, by name.
	 * @return {name, level, what it does, "kept" when a GM keeps it live else ""}
	 */
	public List<String[]> hotBots()
	{
		final List<String[]> result = new ArrayList<>();
		for (Map.Entry<Long, Player> entry : PhantomManager.getInstance().livingPopulationPhantoms().entrySet())
		{
			final Player live = entry.getValue();
			final ColdBot bot = botNamed(live.getName());
			result.add(new String[]
			{
				live.getName(),
				String.valueOf(live.getLevel()),
				(bot == null) ? "" : LivingChat.activity(bot.getActivity(), ground(bot.getZone()), bot.getTown()),
				_handoff.isPinned(entry.getKey()) ? "kept" : ""
			});
		}
		result.sort(Comparator.comparing((String[] row) -> row[0], String.CASE_INSENSITIVE_ORDER));
		return result;
	}

	/**
	 * The cold living bots (simulated, no character in the world) for the GM online list, by name. Live bots are left
	 * out: they are already in the world as players.
	 * @return {name, class id, level}
	 */
	public List<String[]> coldBots()
	{
		final Map<Long, Player> live = PhantomManager.getInstance().livingPopulationPhantoms();
		final List<String[]> result = new ArrayList<>();
		for (ColdBot bot : _bots)
		{
			if (live.containsKey(bot.getId()) || (World.getInstance().getPlayer(bot.getName()) != null))
			{
				continue;
			}
			result.add(new String[]
			{
				bot.getName(),
				String.valueOf(bot.getClassId()),
				String.valueOf(bot.getLevel())
			});
		}
		result.sort(Comparator.comparing((String[] row) -> row[0], String.CASE_INSENSITIVE_ORDER));
		return result;
	}

	/**
	 * The living bots as the town crowd copies them (see {@link TownCrowd}): level and the grades of the chest and weapon
	 * each one wears. Refreshed at most once a minute, so a whole crowd deployed at once reads the bots once.
	 * @return the bots, or an empty list when the simulation is not running
	 */
	public List<TownCrowd.Sample> townCrowdSamples()
	{
		if (!_started.get())
		{
			return List.of();
		}
		final long now = System.currentTimeMillis();
		final List<TownCrowd.Sample> cached = _townCrowd;
		if ((cached != null) && ((now - _townCrowdAt) < 60_000L))
		{
			return cached;
		}
		final List<TownCrowd.Sample> samples = new ArrayList<>();
		for (ColdBot bot : _bots)
		{
			final Map<LivingGear.Slot, Integer> decoded = (bot.getGear() == null) ? null : LivingGear.decode(bot.getGear());
			final Map<LivingGear.Slot, Integer> gear = (decoded == null) ? Map.of() : decoded;
			samples.add(new TownCrowd.Sample(bot.getLevel(), crowdGrade(gear.get(LivingGear.Slot.CHEST)), crowdGrade(gear.get(LivingGear.Slot.WEAPON))));
		}
		final List<TownCrowd.Sample> result = List.copyOf(samples);
		_townCrowd = result;
		_townCrowdAt = now;
		return result;
	}

	private static int crowdGrade(Integer itemId)
	{
		final ItemTemplate item = (itemId == null) ? null : ItemData.getInstance().getTemplate(itemId);
		return (item == null) ? 0 : Math.max(0, Math.min(5, item.getCrystalType().ordinal()));
	}

	/** @return whether the analysis export is writing this run */
	public boolean analysisExportOn()
	{
		return _export != null;
	}

	/** @return whether the simulation is running */
	public boolean isRunning()
	{
		return _started.get();
	}

	/**
	 * @param seconds how long a hot bot may stand without progress before the stuck watchdog logs it (0 = off)
	 */
	public void setHotStuckSeconds(int seconds)
	{
		_handoff.setStuckSeconds(seconds);
	}

	/**
	 * Hot raid parties (experimental): a raid party the director sends after a world raid boss fights the real boss live instead of on paper.
	 * @param on module.ini HotRaids (default False)
	 * @param maxMinutes HotRaidMaxMinutes: the longest a live fight may last before the party gives up
	 * @param maxParties HotRaidMaxParties: how many live raids may run at once
	 * @param areaLevelGap HotRaidAreaLevelGap: no live raid when an aggressive monster around the boss is more levels than this above the party (0 = off)
	 */
	public void setHotRaids(boolean on, int maxMinutes, int maxParties, int areaLevelGap)
	{
		_handoff.setHotRaids(on, maxMinutes, maxParties, areaLevelGap);
	}

	/**
	 * @param on whether bots get the optional free buff suite, what an NPC buffer would cast (off by default: only the buffs they cast or are given)
	 */
	public void setFreeBuffSuite(boolean on)
	{
		_handoff.setFreeBuffSuite(on);
	}

	/**
	 * Records one finished fight of a live bot in the analysis export (the module's FightLog). Any thread; quick.
	 * @param bot the bot's live character
	 * @param target the monster
	 * @param seconds from the first hit either way to the kill
	 * @param dealt damage the bot dealt
	 * @param taken damage the monster dealt the bot
	 * @param hits the bot's hits
	 * @param crits critical hits among them
	 * @param skills skill name to uses
	 */
	public void recordFight(Player bot, org.l2jmobius.gameserver.model.actor.Npc target, double seconds, long dealt, long taken, int hits, int crits, Map<String, Integer> skills)
	{
		final SimExport export = _export;
		if ((export == null) || (bot == null) || (target == null))
		{
			return;
		}
		final ColdBot row = botNamed(bot.getName());
		final String className = className(bot.getPlayerClass().getId());
		export.fight(SimExport.fightLine(LivingClock.now(), bot.getName(), (className != null) ? className : String.valueOf(bot.getPlayerClass().getId()), bot.getLevel(), (row != null) ? row.getZone() : null, target.getId(), target.getName(), target.getLevel(), seconds, dealt, taken, hits, crits, skills, bot.getCurrentHp() / Math.max(1.0, bot.getMaxHp())));
	}

	/**
	 * @param botId a bot id
	 * @return whether a GM keeps this bot live (".livingpop hot")
	 */
	public boolean isPinned(long botId)
	{
		return _handoff.isPinned(botId);
	}

	/**
	 * Whether a hot bot keeps hunting with no player near: one a GM pinned, or every bot when HandoffAllHot is on (FPC-724: they went hot far
	 * from any player, the phantom proximity sleep parked their hunt, and monsters killed them while they only healed).
	 * @param botId a bot's row id
	 * @return whether it never sleeps for want of a player near
	 */
	public boolean staysAwake(long botId)
	{
		return _config.handoffAllHot() || isPinned(botId) || _handoff.isRaiding(botId); // a live raid party fights wherever the players are
	}

	/**
	 * @param botId a bot's row id
	 * @return its personality, or null when no such bot is loaded
	 */
	public BotTraits traitsOf(long botId)
	{
		for (ColdBot bot : _bots)
		{
			if (bot.getId() == botId)
			{
				return bot.getTraits();
			}
		}
		return null;
	}

	/** @return a class id's display name, or null when it is not a known class */
	private static String className(int classId)
	{
		final org.l2jmobius.gameserver.model.actor.holders.player.ClassInfoHolder info = org.l2jmobius.gameserver.data.xml.ClassListData.getInstance().getClass(classId);
		return (info == null) ? null : info.getClassName();
	}

	/** Moves the analysis files of the last run aside (fresh or reset population). Resolver thread or start. */
	private void newAnalysisRun()
	{
		final SimExport export = _export;
		if (export != null)
		{
			final Path moved = export.newRun(LivingClock.now());
			if (moved != null)
			{
				LOGGER.info("LivingPopulation: analysis export starts a new run; the last run's files are in " + moved + ".");
			}
		}
	}

	/**
	 * GM command: starts a new analysis run now (the last run's files move to LivingPopulation-runs).
	 * @return the answer for the GM
	 */
	public String startAnalysisRun()
	{
		final ScheduledExecutorService executor = _executor;
		if (executor == null)
		{
			return "The simulation is not running.";
		}
		if (_export == null)
		{
			return "The analysis export is off (AnalysisExport in module.ini).";
		}
		try
		{
			executor.execute(this::newAnalysisRun);
		}
		catch (RejectedExecutionException e)
		{
			return "The simulation is stopping.";
		}
		return "New analysis run started: the last run's files move to LivingPopulation-runs next to the snapshot file (the server log says where, or why not).";
	}

	/**
	 * The analysis export (decisions and state samples to files next to the snapshot file).
	 * @param on whether to export
	 * @param sampleMinutes sim minutes between two state samples
	 * @param maxMb the size in MB at which a file is moved to its .1 copy
	 */
	public void setAnalysisExport(boolean on, int sampleMinutes, int maxMb)
	{
		_exportOn = on;
		_exportSampleMs = Math.max(1, sampleMinutes) * 60_000L;
		_exportMaxBytes = Math.max(1, maxMb) * 1_000_000L;
	}

	/** How far from its town a bot goes to fish at a fishing zone (else it fishes by the town, unseen). */
	private volatile LivingManor _manor; // the castle manor the bots sow for (null: no manor work)

	/**
	 * Bots use the castle manor: they buy seeds and a Harvester from the Manor Manager, sow and harvest on their kills where that pays more than the
	 * kills it costs, and sell the crops to the manager under his list.
	 * @param on whether bots do manor work
	 * @param steward whether a castle nobody has set the manor of gets a default stock
	 * @param stewardHours hours between the steward's refills
	 */
	public void setManor(boolean on, boolean steward, int stewardHours)
	{
		_manor = on ? new LivingManor(() -> _catalog, steward, stewardHours) : null;
		ColdLife.setManor(_manor);
	}

	/**
	 * Bots fishing (user 2026-10-20).
	 * @param percent the chance in 100 that a cold bot setting off to hunt goes fishing by its town instead
	 * @param minutes how long it fishes
	 * @param championCatches how many of its catches a week enter the Fishing Championship (user: capped, so bots do not fill the ranking)
	 */
	public void setFishing(int percent, int minutes, int championCatches)
	{
		_worldActivities.setFishing(percent, minutes, championCatches);
	}

	/**
	 * @param on true: bots keep what they find as real items, in a bag and a warehouse each; false: the old loot value,
	 *            sold in one lot on the next town visit (read at start)
	 * @param futureGearLevels how many levels ahead a bot keeps a piece of gear it cannot wear yet
	 * @param loadPercent the share of its weight limit (percent) a bot carries at most, gear and supplies included
	 * @param townAtPercent how full its bag is (percent of its slots or weight for loot) when it heads to town to empty it
	 */
	/**
	 * How the town traders buy hunters' loot (module.ini).
	 * @param pricePercent what a trader pays, in percent of the NPC vendor price
	 * @param cap how many pieces of an item that does not stack a town's stock holds before its trader stops buying it
	 * @param stackCap the same for an item that stacks
	 * @param caps caps for single items (item id to count), over the two above
	 */
	public record TraderConfig(int pricePercent, long cap, long stackCap, Map<Integer, Long> caps)
	{
		/** @return how many of an item a town's stock may hold before its trader stops buying it */
		public long capOf(int itemId, boolean stackable)
		{
			final Long own = caps.get(itemId);
			return Math.max(0L, (own != null) ? own : (stackable ? stackCap : cap));
		}

		/**
		 * @param text caps as "itemId:cap,itemId:cap" (blank for none); a malformed entry is skipped
		 * @return item id to cap
		 */
		public static Map<Integer, Long> parseCaps(String text)
		{
			final Map<Integer, Long> caps = new HashMap<>();
			for (String part : (text == null) ? new String[0] : text.split(","))
			{
				final String[] pair = part.trim().split(":");
				if (pair.length == 2)
				{
					try
					{
						caps.put(Integer.parseInt(pair[0].trim()), Math.max(0L, Long.parseLong(pair[1].trim())));
					}
					catch (NumberFormatException e)
					{
						LOGGER.warning("LivingPopulation: TraderCaps entry '" + part.trim() + "' is not itemId:cap, skipped.");
					}
				}
			}
			return Map.copyOf(caps);
		}
	}

	/**
	 * How the traders' surplus moves to the overflow town (module.ini).
	 * @param hub the overflow town (Giran), or null for no moves
	 * @param minutes how often the surplus moves
	 * @param reservePercent the share of its trader cap (percent) a town keeps of an item its hunters can use
	 * @param cap how many pieces of an item that does not stack the overflow town holds before it takes no more
	 * @param stackCap the same for an item that stacks
	 * @param caps caps for single items (item id to count), over the two above
	 */
	public record OverflowConfig(String hub, int minutes, int reservePercent, long cap, long stackCap, Map<Integer, Long> caps)
	{
		/** @return how many of an item the overflow town may hold */
		public long capOf(int itemId, boolean stackable)
		{
			final Long own = caps.get(itemId);
			return Math.max(0L, (own != null) ? own : (stackable ? stackCap : cap));
		}
	}

	private volatile TraderConfig _traders = new TraderConfig(120, 5, 250, Map.of());
	private volatile OverflowConfig _overflow = new OverflowConfig("Giran", 60, 50, 20, 400, Map.of());
	private volatile long _lastOverflow; // when the traders' surplus last moved to the overflow town, 0 until the first tick
	private volatile boolean _raidLootToTrader; // RaidLootToTrader: the old way, rare raid loot sold to the trader at once (FPC-605)
	private volatile int _raidLootPercent = 80; // RaidLootPricePercent: what the trader pays for special raid loot, in percent of its reference price
	private volatile int _shopPriceMin = 70; // TraderShopPriceMin: a store line of an item an NPC shop sells asks this share of the shop's price at least
	private volatile int _shopPriceMax = 90; // TraderShopPriceMax: and this share at most

	/**
	 * @param min the lowest share (percent) of the NPC shop price a store asks for an item a shop sells
	 * @param max the highest share
	 */
	public void setShopPrices(int min, int max)
	{
		_shopPriceMin = Math.max(1, Math.min(min, max));
		_shopPriceMax = Math.max(_shopPriceMin, max);
	}

	/** @param percent what the town trader pays for special raid loot, in percent of its reference price */
	public void setRaidLootPrice(int percent)
	{
		_raidLootPercent = Math.max(1, percent);
	}

	/** @param toTrader RaidLootToTrader: True = rare raid loot is sold to the town trader at once, the old way; False = into the raider's bag */
	public void setRaidLootToTrader(boolean toTrader)
	{
		_raidLootToTrader = toTrader;
	}

	/**
	 * Raid loot the trader buys at the raid loot price: what no NPC shop sells, and that is D grade or better gear or a
	 * recipe, scroll or book. Materials and gear a shop sells go through the trader like hunting loot.
	 */
	private boolean specialRaidLoot(ItemTemplate item)
	{
		if ((item == null) || !item.isTradeable() || (item.getReferencePrice() <= 0) || ClanRules.isSkillItem(item.getId()))
		{
			return false; // the clan skill items go to the member's bag and then the clan warehouse (LivingClans.handIn)
		}
		final GearCatalog gear = _gear;
		if ((gear != null) && (gear.vendorPrice(item.getId()) > 0L))
		{
			return false; // an NPC shop sells it
		}
		if (item.isEquipable() && !(item instanceof EtcItem))
		{
			return item.getCrystalType() != CrystalType.NONE;
		}
		if (item instanceof EtcItem etc)
		{
			switch (etc.getItemType())
			{
				case SCROLL:
				case RECIPE:
				case SCRL_ENCHANT_WP:
				case SCRL_ENCHANT_AM:
				case BLESS_SCRL_ENCHANT_WP:
				case BLESS_SCRL_ENCHANT_AM:
				{
					return true;
				}
				default:
				{
					return (etc.getItemType() == EtcItemType.NONE) && (item.getMaterialType() == MaterialType.PAPER); // spellbooks and amulets
				}
			}
		}
		return false;
	}

	/**
	 * What a SELL store asks for an item of the town stock that an NPC shop also sells: between TraderShopPriceMin and
	 * TraderShopPriceMax of the shop's price, so players have a reason to buy it there, and never below what the trader
	 * paid (which is above the NPC vendor's price), so no one profits by buying it and selling it to a vendor.
	 * @return the unit price, or 0 when no NPC shop sells it (the store prices it as before)
	 */
	private long storePrice(int itemId)
	{
		final GearCatalog gear = _gear;
		final long shop = (gear == null) ? 0L : gear.vendorPrice(itemId);
		if (shop <= 0L)
		{
			return (gear == null) ? 0L : marketPrice(itemId, gear.exchangeCost(itemId)); // a no grade piece only the exchange gives: asked at what that route costs (0: the store prices it as before)
		}
		final double share = (_shopPriceMin + (_random.nextDouble() * (_shopPriceMax - _shopPriceMin))) / 100.0;
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		return marketPrice(itemId, TownStock.shopListPrice(shop, (item == null) ? 0L : Math.max(0L, item.getReferencePrice() / 2L), _traders.pricePercent(), share)); // moved by the market (FPC-538)
	}

	/**
	 * @param traders how the town traders buy loot
	 */
	public void setTraders(TraderConfig traders)
	{
		_traders = traders;
	}

	/**
	 * @param overflow how the traders' surplus moves to the overflow town
	 */
	public void setOverflow(OverflowConfig overflow)
	{
		_overflow = overflow;
	}

	/** @return how many of an item a town's stock may hold before its trader stops buying it (the overflow town has its own, higher caps) */
	private long traderCap(String town, int itemId, boolean stackable)
	{
		final OverflowConfig overflow = _overflow;
		return ((overflow.hub() != null) && overflow.hub().equals(town)) ? overflow.capOf(itemId, stackable) : _traders.capOf(itemId, stackable);
	}

	private volatile Set<Integer> _crystalProtectedChests = Set.of(); // CrystallizeProtectedSets: the chest item of every set never crystallized
	private volatile Set<Integer> _crystalProtected; // every piece of those sets, worked out on first use
	private volatile long _crystalKeep = 500L; // CrafterCrystalKeep: crystals of each grade a crafter keeps for its own crafts
	private volatile boolean _crystalFallback = true; // CrystalFallback: crystals a crafter lacks are bought at the fixed production price

	/**
	 * @param protectedChests the chest item of each armor set that is never crystallized (all its pieces are protected)
	 * @param keep how many crystals of each grade it can use a crafter keeps
	 * @param fallback whether crystals a crafter lacks for shots are bought at the fixed production price
	 */
	public void setCrystallize(Set<Integer> protectedChests, long keep, boolean fallback)
	{
		_crystalFallback = fallback;
		_crystalProtectedChests = (protectedChests == null) ? Set.of() : Set.copyOf(protectedChests);
		_crystalProtected = null;
		_crystalKeep = Math.max(0L, keep);
	}

	/** @param params how crafters post what they lack and how many hunters chase it (Wanted* in module.ini) */
	public void setWanted(WantedList.Params params)
	{
		_wanted.setParams(params);
	}

	/** @param on whether GearTrade still sells, "from another player", the gear a bot crafter can make (GearTradeCraftable) */
	public void setGearTradeCraftable(boolean on)
	{
		_gearTradeCraftable = on;
	}

	/**
	 * @param file the recipe goals file (recipe_goals.tsv); missing or unreadable: no goals
	 * @param params when a goal is posted (RecipeGoal* in module.ini)
	 */
	public void setRecipeGoals(String file, RecipeGoals.Params params)
	{
		List<RecipeGoals.Goal> goals = List.of();
		if ((file != null) && !file.isBlank() && params.enabled())
		{
			try
			{
				goals = RecipeGoals.parse(Files.readAllLines(Path.of(file), StandardCharsets.UTF_8));
			}
			catch (Exception e)
			{
				LOGGER.warning("LivingPopulation: could not read the recipe goals " + file + ": " + e.getMessage());
			}
		}
		_recipeGoals = goals;
		_recipeGoalParams = params;
		_recipeGoalsAt = Long.MIN_VALUE;
	}

	/**
	 * Every RECIPE_GOALS_EVERY_MS: the recipe goals whose grade bots are reaching, and that nobody on the server has yet,
	 * are posted to the wanted list (by nobody: the server wants them); a goal whose recipe a crafter now knows or a town's
	 * stock holds is taken down. Hunters chase them as any want, and a recipe brought in sells into the town's stock, where
	 * the crafters buy their recipes.
	 */
	private void refreshRecipeGoals(long now)
	{
		synchronized (_recipeGoalLock)
		{
			if ((_recipeGoalsAt != Long.MIN_VALUE) && ((now - _recipeGoalsAt) < RECIPE_GOALS_EVERY_MS))
			{
				return;
			}
			_recipeGoalsAt = now;
			refreshCrafted();
			final List<RecipeGoals.Goal> goals = _recipeGoals;
			if (goals.isEmpty() || !_townStockShops)
			{
				return;
			}
			final Set<Integer> held = new HashSet<>();
			_townStock.totals().values().forEach(items -> items.forEach((itemId, count) ->
			{
				if (count > 0L)
				{
					held.add(itemId);
				}
			}));
			final int[] levels = new int[_bots.size()];
			int n = 0;
			for (ColdBot bot : _bots)
			{
				if (n < levels.length)
				{
					levels[n++] = bot.getLevel();
				}
				if (tradeOf(bot) != null)
				{
					held.addAll(bot.getGearRecipes());
					for (ShotCrafting.Recipe recipe : ShotCrafting.RECIPES)
					{
						if ((bot.getRecipes() & ShotCrafting.bit(recipe)) != 0)
						{
							held.add(recipe.recipeItemId());
						}
					}
				}
			}
			final Set<Integer> active = new HashSet<>();
			for (RecipeGoals.Goal goal : RecipeGoals.active(goals, _recipeGoalParams, java.util.Arrays.copyOf(levels, n), held::contains))
			{
				active.add(goal.recipeItemId());
				_wanted.want(goal.town(), goal.recipeItemId(), goal.recipeItemId(), SERVER_WANT, 1L, now);
			}
			for (RecipeGoals.Goal goal : goals)
			{
				if (!active.contains(goal.recipeItemId()))
				{
					_wanted.withdraw(goal.recipeItemId(), SERVER_WANT); // held now, or too few bots near its grade; a shot crafter's own want of it stays (FPC-444)
				}
			}
		}
	}

	/**
	 * The gear some bot crafter can make now: a recipe it knows at a craft level it has. With GearTradeCraftable off, the
	 * gear catalog stops selling those pieces "from another player": a hunter orders them from the crafters instead.
	 */
	private void refreshCrafted()
	{
		final Map<Integer, GearCrafting.Recipe> byRecipe = new HashMap<>();
		for (GearCrafting.Recipe recipe : gearRecipeList())
		{
			byRecipe.put(recipe.recipeItemId(), recipe);
		}
		final Map<Integer, Set<Long>> made = new HashMap<>();
		final Map<Integer, Set<Long>> orderable = new HashMap<>();
		final MerchantConfig merchant = _merchant;
		final boolean gearCrafting = (_gear != null) && (merchant != null) && (merchant.gear() != null);
		final GearCrafting.Market market = gearCrafting ? snapshotMarket(GearCrafting.STOCK_SHARE) : null; // vendor-sold recipes count as to be had
		final Set<Integer> stocked = new HashSet<>();
		_townStock.totals().values().forEach(items -> items.forEach((itemId, count) ->
		{
			if (count > 0L)
			{
				stocked.add(itemId);
			}
		}));
		for (ColdBot bot : _bots)
		{
			final Crafters.Trade trade = tradeOf(bot);
			if ((trade == null) || !trade.gear())
			{
				continue;
			}
			final int craftLevel = GearCrafting.craftLevelFor(bot.getLevel());
			for (GearCrafting.Recipe recipe : byRecipe.values())
			{
				if ((craftLevel < recipe.craftLevel()) || (recipe.grade() > LivingSupplies.gradeFor(bot.getLevel())))
				{
					continue;
				}
				final boolean knows = bot.getGearRecipes().contains(recipe.recipeItemId());
				if (knows)
				{
					made.computeIfAbsent(recipe.productId(), k -> new HashSet<>()).add(bot.getId());
				}
				if (gearCrafting && (knows || stocked.contains(recipe.recipeItemId()) || (market.vendorPrice(recipe.recipeItemId()) > 0L)))
				{
					orderable.computeIfAbsent(recipe.productId(), k -> new HashSet<>()).add(bot.getId()); // it knows the recipe or can buy it
				}
			}
		}
		_crafted = freeze(made);
		_orderable = freeze(orderable);
	}

	private static Map<Integer, Set<Long>> freeze(Map<Integer, Set<Long>> map)
	{
		final Map<Integer, Set<Long>> frozen = new HashMap<>();
		map.forEach((piece, makers) -> frozen.put(piece, Set.copyOf(makers)));
		return Map.copyOf(frozen);
	}

	/**
	 * @return whether a bot crafter other than this buyer could take an order for the piece now (as of the last check): it
	 *         has the craft level and the grade, and knows the recipe or can buy it (a town's stock or a vendor). Materials
	 *         are not checked: the wish is what makes a crafter post the ones it lacks to the wanted list.
	 */
	private boolean orderableBy(int itemId, long buyer)
	{
		final Set<Long> makers = _orderable.get(itemId);
		return (makers != null) && ((makers.size() > 1) || !makers.contains(buyer));
	}

	/** @return whether a bot crafter other than this buyer can make the piece now (as of the last recipe goals check): the buyer orders it from them */
	private boolean craftedByOther(int itemId, long buyer)
	{
		final Set<Long> makers = _crafted.get(itemId);
		if ((makers == null) || ((makers.size() == 1) && makers.contains(buyer)))
		{
			return false;
		}
		final ColdBot who = (buyer == GearCatalog.NO_BUYER) ? null : botById(buyer);
		return (who == null) || !ShotCrafting.MERCHANT.equalsIgnoreCase(who.getName()); // the Merchant never wishes, so she is never held back
	}

	/** @return the open wants, oldest first, for the monitor */
	public List<WantedList.Entry> wanted()
	{
		return _wanted.entries();
	}

	/**
	 * A hunter takes up a crafter's want, keeps chasing the one it has, or lets it go. Only a hunter on its own with no goal
	 * of its own to save for chases, and only an item a zone that fits its level drops.
	 */
	private void assignWanted(ColdBot bot, int level, long now, List<DecisionLog.Event> events)
	{
		refreshRecipeGoals(now);
		// A hunter saving up for something may still chase the server's recipe goals (one recipe, on its way), unless it farms adena.
		final boolean saving = bot.getSavingGap() > 0L;
		final boolean free = (_storage != null) && _townStockShops && ColdLife.isHunting(bot.getActivity()) && (bot.getParty() == 0L) && !(saving && (bot.getFarming() != null)) && (tradeOf(bot) == null);
		if (!free)
		{
			_wanted.release(bot.getId());
			return;
		}
		final WantedList.Entry before = _wanted.chasing(bot.getId());
		final boolean spoiler = LivingSupplies.isSpoiler(bot.getClassId());
		final double killsPerHour = Math.max(0.0, bot.getKillRate()) * 60.0;
		final WantedList.Entry entry = _wanted.chase(bot.getId(), itemId ->
		{
			double best = 0.0;
			for (ZoneCatalog.Zone zone : _catalog.zones())
			{
				if (!zone.isStarter() && zone.suits(level))
				{
					best = Math.max(best, zoneItems(zone.name(), level, spoiler).getOrDefault(itemId, 0.0));
				}
			}
			return best * killsPerHour;
		}, want ->
		{
			// A clan goal's farm want is only for its clan's bots (FPC-758); the rest as before.
			final Boolean clanGoal = LivingClanDesk.clanWant(bot, want);
			return (clanGoal != null) ? clanGoal.booleanValue() : (!saving || (want.wantedBy() == SERVER_WANT));
		}, now);
		if ((entry != null) && (entry != before))
		{
			final ColdBot crafter = botById(entry.wantedBy());
			final ItemTemplate item = ItemData.getInstance().getTemplate(entry.itemId());
			events.add(new DecisionLog.Event(null, "Took up a want posted in " + entry.town() + ": " + DecisionLog.num(entry.remaining()) + " " + ((item == null) ? ("item " + entry.itemId()) : item.getName()) + " for " + ((entry.wantedBy() == SERVER_WANT) ? "the server's recipe goals" : LivingClanDesk.isClanWant(entry.wantedBy()) ? "its clan's goal" : (crafter == null) ? "a crafter" : crafter.getName()) + " (" + entry.chasers().size() + " of " + entry.needed() + " hunters on it)"));
		}
	}

	/** A crafter posts what keeps it from crafting a piece a hunter wishes for, so hunters bring it in. */
	private void postWants(GearCrafting.Recipe recipe, long wisher, GearCrafting.Market market, long now)
	{
		for (ColdBot crafter : _bots)
		{
			final Crafters.Trade trade = tradeOf(crafter);
			if ((trade == null) || !trade.gear() || (crafter.getId() == wisher) || (!isBotId(wisher) && !_orders.isPlayersCrafter(wisher, crafter)))
			{
				continue;
			}
			final Map<Integer, Long> lacking = GearCrafting.missing(recipe, crafter.getLevel(), crafter.getGearRecipes(), market);
			if ((lacking == null) || lacking.isEmpty())
			{
				continue;
			}
			final String town = (crafter.getTown() != null) ? crafter.getTown() : GearCrafting.C_TOWN;
			final List<String> posted = new ArrayList<>();
			lacking.forEach((itemId, count) ->
			{
				final boolean fresh = _wanted.entries().stream().noneMatch(e -> (e.productId() == recipe.productId()) && (e.itemId() == itemId));
				if ((_wanted.want(town, itemId, recipe.productId(), crafter.getId(), count, now) != null) && fresh)
				{
					final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
					posted.add(DecisionLog.num(count) + " " + ((item == null) ? ("item " + itemId) : item.getName()));
				}
			});
			if (!posted.isEmpty())
			{
				crafter.getDecisions().add(now, null, "Posted a want in " + town + " for " + String.join(", ", posted) + ": what it lacks to craft item " + recipe.productId() + " for a hunter");
			}
			return; // one crafter posts it, not every one of them
		}
	}

	/** @return every piece of the protected sets: chest, legs, head, gloves, feet and shield, from the server's armor sets */
	private Set<Integer> crystalProtected()
	{
		Set<Integer> pieces = _crystalProtected;
		if (pieces != null)
		{
			return pieces;
		}
		final Set<Integer> all = new HashSet<>();
		for (int chest : _crystalProtectedChests)
		{
			all.add(chest);
			final org.l2jmobius.gameserver.data.holders.ArmorSet set = org.l2jmobius.gameserver.data.xml.ArmorSetData.getInstance().getSet(chest);
			if (set != null)
			{
				all.addAll(set.getLegs());
				all.addAll(set.getHead());
				all.addAll(set.getGloves());
				all.addAll(set.getFeet());
				all.addAll(set.getShieldIds());
			}
		}
		all.remove(0);
		pieces = Set.copyOf(all);
		_crystalProtected = pieces;
		return pieces;
	}

	public void setBotItems(boolean on, int futureGearLevels, int loadPercent, int townAtPercent)
	{
		_storage = on ? newStorage(Math.max(0, futureGearLevels), Math.max(1, Math.min(100, loadPercent)), Math.max(1, Math.min(100, townAtPercent)) / 100.0) : null;
	}

	/**
	 * How bots keep their items: the vendor price is half the reference price, as in the game; a bag has the inventory
	 * slots of Player.ini less the slots its worn gear and supplies take, and a share of the class's weight limit (the
	 * game's own: its base CON bonus times 69,000 times AltWeightLimit) less what its gear and supplies weigh; a
	 * warehouse has the warehouse slots of Player.ini (dwarves get more of both) and no weight limit, as in the game.
	 */
	private ColdLife.Storage newStorage(int futureGearLevels, int loadPercent, double townAt)
	{
		return new LivingPopulationStorage(new LivingPopulationStorage.Host()
		{
			@Override
			public boolean townStockShops() { return _townStockShops; }
			@Override
			public TownStock townStock() { return _townStock; }
			@Override
			public WantedList wanted() { return _wanted; }
			@Override
			public LivingPopulationManager.TraderConfig traders() { return _traders; }

			@Override
			public long traderMinItemPrice() { return _traderMinItemPrice; }
			@Override
			public PlayerRequests requests() { return _orders.requests(); }
			@Override
			public GearCatalog gear() { return _gear; }
			@Override
			public HotColdHandoff handoff() { return _handoff; }
			@Override
			public int shopPriceMin() { return _shopPriceMin; }
			@Override
			public int shopPriceMax() { return _shopPriceMax; }
			@Override
			public long crystalKeep() { return _crystalKeep; }
			@Override
			public TravelConfig travelConfig() { return _travelConfig; }
			@Override
			public boolean stockSaving() { return _stockSaving; }
			@Override
			public boolean huntersOwnLoot() { return _huntersOwnLoot && _townStockShops; }
			@Override
			public BuyOrders buyOrders() { return (_buyOrdersOn && _townStockShops && _stockSaving) ? _buyOrders : null; }
			@Override
			public BuyOrders orderBook() { return _buyOrders; }
			@Override
			public boolean gearFromBots() { return _gearFromBots; }
			@Override
			public long gearOrderMs() { return Math.round(_gearOrderHours * 3_600_000.0); }
			@Override
			public long orderPrice(int itemId) { return LivingPopulationManager.this.orderPrice(itemId); }
			@Override
			public long marketPrice(int itemId, long base) { return LivingPopulationManager.this.marketPrice(itemId, base); }
			@Override
			public long traderCap(String town, int itemId, boolean stackable) { return LivingPopulationManager.this.traderCap(town, itemId, stackable); }
			@Override
			public boolean isFish(int itemId) { return LivingPopulationManager.this.isFish(itemId); }
			@Override
			public void syncShopkeepers() { LivingPopulationManager.this.syncShopkeepers(); }
			@Override
			public Set<Integer> crystalProtected() { return LivingPopulationManager.this.crystalProtected(); }
			@Override
			public DropYield.Yield zoneYield(String zone, int level, boolean spoiler) { return LivingPopulationManager.this.zoneYield(zone, level, spoiler); }
			@Override
			public Map<Integer, Double> zoneItems(String zone, int level, boolean spoiler) { return LivingPopulationManager.this.zoneItems(zone, level, spoiler); }
			@Override
			public void payOwner(long id, long adena, EconomyLedger.Flow flow, String town) { LivingPopulationManager.this.payOwner(id, adena, flow, town); }
			@Override
			public ColdBot botById(long id) { return LivingPopulationManager.this.botById(id); }
		}, futureGearLevels, loadPercent, townAt);
	}

	/**
	 * What the Merchant crafts and sells.
	 * @param prices what the materials cost
	 * @param craftMs how long it sits on Devil's Isle
	 * @param hoursOfStock how many hours of demand a batch covers
	 * @param maxCrafts the most crafts one trip makes
	 * @param demandHours how many hours of shot demand it averages over
	 * @param maxMarkup how far above its floor price a shot sells while the shop holds none (0.5 = 50% more)
	 * @param gear how she runs the gear trade, or null for none
	 * @param isleMinCrafts the fewest crafts of shots that are worth the trip to Devil's Isle
	 */
	public record MerchantConfig(ShotCrafting.Prices prices, long craftMs, double hoursOfStock, long maxCrafts, int demandHours, double maxMarkup, GearCrafting.Params gear, long isleMinCrafts)
	{
		public MerchantConfig(ShotCrafting.Prices prices, long craftMs, double hoursOfStock, long maxCrafts, int demandHours, double maxMarkup)
		{
			this(prices, craftMs, hoursOfStock, maxCrafts, demandHours, maxMarkup, null, 0L);
		}
	}

	/** @param weights how the Artisan line bots share out the trades (shots only, gear only, both) */
	public void setCrafterTrades(Crafters.Weights weights)
	{
		_crafterWeights = (weights == null) ? Crafters.Weights.defaults() : weights;
	}

	/** @return what this bot crafts, or null when it does not craft (crafting off, or not of the Artisan line) */
	Crafters.Trade tradeOf(ColdBot bot)
	{
		return (_merchant == null) ? null : Crafters.tradeOf(bot.getClassId(), bot.getId(), ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName()), _crafterWeights);
	}

	/** @param merchant the Merchant's settings, or null for no crafting trips */
	public void setMerchant(MerchantConfig merchant)
	{
		_merchant = merchant;
		FakePlayerStoreFactory.setShopkeeperItems(shopkeeperItems()); // only her shops sell the Merchant's shots; gear is traded between her and the hunter, never from a shop
	}

	private volatile RaidDirector.Config _raidConfig; // null = no raid parties
	private volatile RaidDirector _raids;
	private final FestivalDirector _festival = new FestivalDirector(true); // cold parties in the Festival of Darkness (BotFestival)
	private volatile boolean _clansOn; // real clans for the bots (LivingClans)
	private volatile LivingClans _clans;
	private volatile LivingSieges _sieges; // living clans take castles from the NPCs (on with the clans; fought on the raid planner and settings)

	/** @param on whether the bots found and join real clans */
	public void setClans(boolean on)
	{
		_clansOn = on;
	}

	/** Living bot shouts (module.ini LivingShouts and the LivingShout* keys); set before {@link #start}. */
	private final LivingPopulationSocial _social = new LivingPopulationSocial(new LivingPopulationSocial.Host()
	{
		@Override public List<ColdBot> bots() { return _bots; }
		@Override public LivingClans clans() { return _clans; }
		@Override public boolean closing() { return _closing; }
		@Override public ScheduledExecutorService executor() { return _executor; }
		@Override public HotColdHandoff handoff() { return _handoff; }
		@Override public RaidDirector raids() { return _raids; }
		@Override public Random random() { return _random; }
		@Override public long worldLfpAt() { return _worldLfpAt; }
		@Override public long worldLfpBot() { return _worldLfpBot; }
		@Override public void worldLfpAt(long value) { _worldLfpAt = value; }
		@Override public void worldLfpBot(long value) { _worldLfpBot = value; }
		@Override public Object listenerOwner() { return LivingPopulationManager.this; }
		@Override public ColdBot botById(long id) { return LivingPopulationManager.this.botById(id); }
		@Override public ColdBot botNamed(String name) { return LivingPopulationManager.this.botNamed(name); }
		@Override public String ground(String zone) { return LivingPopulationManager.this.ground(zone); }
		@Override public boolean handleRequestCommand(Player sender, ColdBot bot, String text) { return LivingPopulationManager.this.handleRequestCommand(sender, bot, text); }
		@Override public int[] humanPlayerLevels() { return LivingPopulationManager.this.humanPlayerLevels(); }
		@Override public void offeredInShout(ColdBot bot, String speakerName, boolean human) { LivingPopulationManager.this.offeredInShout(bot, speakerName, human); }
		@Override public FakePlayerChatManager.PartyOffer partyOfferFor(Player player, ColdBot bot) { return LivingPopulationManager.this.partyOfferFor(player, bot); }
		@Override public boolean seatOnWhisper(Player player, ColdBot bot, String text) { return _partySeekers.seatOnWhisper(player, bot, text); }
		@Override public void requestClanJoin(Player player, String clanName) { LivingPopulationManager.this.requestClanJoin(player, clanName); }
		@Override public boolean shoutReply(String speakerName, String text, boolean human, int depth) { return LivingPopulationManager.this.shoutReply(speakerName, text, human, depth); }
		@Override public void rememberKiller(long botId, Player character, Player acting, Player blamedHuman, long wall) { LivingPopulationManager.this.rememberKiller(botId, character, acting, blamedHuman, wall); }
		@Override public boolean tradeWhisper(Player sender, ColdBot bot, String text) { return _tradeDesk.whisper(sender, bot, text); }
	});
	private volatile long _worldLfpAt; // the last looking-for-party shout of any bot (not saved: only spaces lines out)
	private volatile long _worldLfpBot; // the bot that shouted it: a player's "me" or "inv me" in shout answers it (FPC-436)

	/** @param settings free living chat in shout (FPC-415), or null for off */
	/** Town conversations between idle hot bots (hot hunting 2.0 phase 4, FPC-718), from module.ini. */
	public void setTownTalk(TownTalk.Settings settings)
	{
		_social.townTalk().setSettings(settings);
	}

	/** Living clan mates answer a real player in clan chat (FPC-761). */
	private final LivingClanChat _clanChat = new LivingClanChat(new LivingClanChat.Host()
	{
		@Override public List<ColdBot> bots() { return _bots; }
		@Override public Random random() { return _random; }
		@Override public String ground(String zone) { return LivingPopulationManager.this.ground(zone); }
		@Override public String partyRefusal(ColdBot bot, Player player) { return _playerParties.partyRefusal(bot, player); }
		@Override public boolean onPartyInvite(Player owner, String name) { return LivingPopulationManager.this.onPartyInvite(owner, name); }
		@Override public void sayInClan(ColdBot bot, Player live, String text) { _social.answerInClan(bot, live, text); }
		@Override public TownTalk.News news(long botId) { return _social.townTalk().news(botId); }
		@Override public Map<String, String> blanks(ColdBot bot, int level, PlayerClass playerClass) { return _social.chatBlanks(bot, level, playerClass); }
	});

	/**
	 * Clan chat answers from module.ini (FPC-761).
	 * @param on ClanChatReplies
	 * @param maxAnswers ClanChatMaxAnswers
	 */
	public void setClanChat(boolean on, int maxAnswers)
	{
		_clanChat.set(on, maxAnswers);
	}

	/**
	 * Clan mates talking among themselves in clan chat, from module.ini (FPC-762).
	 * @param talk ClanChatTalk
	 * @param chancePercent ClanChatTalkChancePercent
	 * @param gapMinutes ClanChatTalkGapMinutes
	 */
	public void setClanTalk(boolean talk, double chancePercent, long gapMinutes)
	{
		_clanChat.setTalk(talk, chancePercent, gapMinutes * 60_000L);
	}

	/** A hot living bot picked up something worth telling another bot about in town (FPC-718). */
	public void noteTownTalkDrop(long botId, String item)
	{
		_social.townTalk().noteDrop(botId, item, System.currentTimeMillis());
	}

	public void setChatter(LivingChatter.Settings settings)
	{
		_social.setChatter(settings);
	}

	public void setShouts(LivingShouts.Settings settings)
	{
		_social.setShouts(settings);
	}

	/** Whether the raid director is idle though raids are on (no zone model, no gear data, no travel): raid stops are then dropped as with raids off. */
	private volatile boolean _raidsIdle; // written in start(), read on the tick

	/** @param config the raid party settings, or null for no raids */
	public void setRaids(RaidDirector.Config config)
	{
		_raidConfig = config;
	}

	private final Map<String, Npc> _shopkeepers = new java.util.concurrent.ConcurrentHashMap<>(); // shop name to its phantom, while it stands in the world
	private final Map<String, String> _shopkeeperTowns = new java.util.concurrent.ConcurrentHashMap<>(); // shop name to its town, for the Market tab (FPC-640)
	private final LivingPopulationOrders _orders = new LivingPopulationOrders(new LivingPopulationOrders.Host()
	{
		@Override public List<ColdBot> bots() { return _bots; }
		@Override public LivingPopulationManager.MerchantConfig merchant() { return _merchant; }
		@Override public HotColdHandoff handoff() { return _handoff; }
		@Override public TownStock townStock() { return _townStock; }
		@Override public ScheduledExecutorService executor() { return _executor; }
		@Override public ColdBot botById(long id) { return LivingPopulationManager.this.botById(id); }
		@Override public ColdBot merchantBot() { return LivingPopulationManager.this.merchantBot(); }
		@Override public boolean isBotId(long id) { return LivingPopulationManager.this.isBotId(id); }
		@Override public void payOwner(long id, long adena, EconomyLedger.Flow flow, String town) { LivingPopulationManager.this.payOwner(id, adena, flow, town); }
		@Override public void tell(long playerId, String text) { LivingPopulationManager.this.tell(playerId, text); }
		@Override public void tellAs(long playerId, String crafter, String text) { LivingPopulationManager.this.tellAs(playerId, crafter, text); }
		@Override public void whisper(Player player, String name, String text) { LivingPopulationManager.this.whisper(player, name, text); }
		@Override public GearCrafting.Market snapshotMarket(double share, long forPlayer) { return LivingPopulationManager.this.snapshotMarket(share, forPlayer); }
		@Override public GearCrafting.Market snapshotMarket(double share, long forPlayer, long crafter) { return LivingPopulationManager.this.snapshotMarket(share, forPlayer, crafter); }
		@Override public Crafters.Trade tradeOf(ColdBot bot) { return LivingPopulationManager.this.tradeOf(bot); }
		@Override public GearCrafting.Recipe gearRecipeOf(int productId) { return LivingPopulationManager.this.gearRecipeOf(productId); }
		@Override public List<GearCrafting.Recipe> gearRecipeList() { return LivingPopulationManager.this.gearRecipeList(); }
		@Override public List<GearCrafting.Recipe> craftRecipeList() { return LivingPopulationManager.this.craftRecipeList(); }
		@Override public GearCrafting.Recipe craftRecipeOf(int productId) { return LivingPopulationManager.this.craftRecipeOf(productId); }
	});
	private final WantedList _wanted = new WantedList(); // what the crafters lack, for the hunters to find (in memory)
	/** Who a recipe goal's want is posted by: nobody, the server wants it. */
	private static final long SERVER_WANT = 0L;
	private static final long RECIPE_GOALS_EVERY_MS = 10L * 60_000L;
	private final Object _recipeGoalLock = new Object();
	private volatile List<RecipeGoals.Goal> _recipeGoals = List.of();
	private volatile RecipeGoals.Params _recipeGoalParams = RecipeGoals.Params.defaults();
	private volatile long _recipeGoalsAt = Long.MIN_VALUE;
	private volatile Map<Integer, Set<Long>> _crafted = Map.of(); // the gear bot crafters can make now, and who (refreshCrafted)
	private volatile Map<Integer, Set<Long>> _orderable = Map.of(); // the gear bot crafters could take an order for now, and who (refreshCrafted)
	private volatile boolean _gearTradeCraftable = true; // GearTradeCraftable: GearTrade still sells what a bot crafter makes

	private volatile List<GearCrafting.Recipe> _gearRecipeList;
	private volatile int _gearRecipeVersion; // RecipeData.getVersion() the list was built at: modules add recipes later

	/**
	 * Keeps the Merchant's two phantom shops in step with the town stock: SatDShots in Gludio sells the D shots and
	 * SatCShots in Giran the C shots. A shop opens when its town holds shots, takes in what was added, and closes when
	 * they are gone.
	 */
	synchronized void syncShopkeepers()
	{
		_stalls.sync(false); // the bot stalls follow the same stock, at most once a minute (FPC-593)
		final ZoneCatalog catalog = _catalog;
		if ((catalog == null) || (FakePlayerStoreFactory.supply() == null))
		{
			return;
		}
		FakePlayerStoreFactory.setShopkeeperItems(shopkeeperItems());
		for (String[] shop : new String[][]
		{
			{
				ShotCrafting.D_SHOP,
				"Gludio",
				"shots",
				"150"
			},
			{
				ShotCrafting.C_SHOP,
				"Giran",
				"shots",
				"150"
			}
		})
		{
			final ZoneCatalog.Town town = catalog.town(shop[1]);
			if (town == null)
			{
				continue;
			}
			_shopkeeperTowns.put(shop[0], town.name());
			final Set<Integer> items = new HashSet<>();
			for (ShotCrafting.Recipe recipe : ShotCrafting.RECIPES)
			{
				if (recipe.shopName().equals(shop[0]))
				{
					items.add(recipe.shotItemId());
				}
			}
			final int offset = Integer.parseInt(shop[3]);
			final Location where = new Location(town.arrival().x() + offset, town.arrival().y() + offset, town.arrival().z());
			final List<FakePlayerStoreItem> stock = FakePlayerStoreFactory.generateShopkeeper(new Location(town.arrival().x(), town.arrival().y(), town.arrival().z()), items);
			final Npc standing = _shopkeepers.get(shop[0]);
			if ((standing != null) && (!standing.isSpawned() || standing.isDead()))
			{
				_shopkeepers.remove(shop[0]);
			}
			final Npc npc = _shopkeepers.get(shop[0]);
			if (npc != null)
			{
				FakePlayerBehaviorManager.getInstance().restockShopkeeper(npc, stock);
			}
			else if (!stock.isEmpty())
			{
				final Npc placed = FakePlayerBehaviorManager.getInstance().placeShopkeeper(where, shop[0], stock);
				if (placed != null)
				{
					_shopkeepers.put(shop[0], placed);
				}
			}
		}
	}

	/** The Merchant's view of the world: the town stock, the shot demand and its shop. */
	private ColdLife.Workshop newWorkshop(MerchantConfig config, int tierStep)
	{
		return new LivingPopulationWorkshop(new LivingPopulationWorkshop.Host()
		{
			@Override public List<ColdBot> bots() { return _bots; }
			@Override public TownStock townStock() { return _townStock; }
			@Override public LivingPopulationManager.MerchantConfig merchant() { return _merchant; }
			@Override public HotColdHandoff handoff() { return _handoff; }
			@Override public boolean crystalFallback() { return _crystalFallback; }
			@Override public ShotDemand shotDemand() { return _shotDemand; }
			@Override public WantedList wanted() { return _wanted; }
			@Override public GearCatalog gear() { return _gear; }
			@Override public GearOrders gearOrders() { return _orders.gearOrders(); }
			@Override public Map<Long, long[]> blocked() { return _orders.blocked(); }
			@Override public PlayerRequests requests() { return _orders.requests(); }
			@Override public ColdLife.Storage storage() { return _storage; }
			@Override public int shotOf(ColdBot bot, int tierStep) { return LivingPopulationManager.this.shotOf(bot, tierStep); }
			@Override public long shotFloor(int itemId) { return LivingPopulationManager.this.shotFloor(itemId); }
			@Override public List<String> stallTowns(int itemId) { return LivingPopulationManager.this.stallTowns(itemId); }
			@Override public long stallPrice(int itemId) { return LivingPopulationManager.this.stallPrice(itemId); }
			@Override public Crafters.Trade tradeOf(ColdBot bot) { return LivingPopulationManager.this.tradeOf(bot); }
			@Override public ColdBot botById(long id) { return LivingPopulationManager.this.botById(id); }
			@Override public void syncShopkeepers() { LivingPopulationManager.this.syncShopkeepers(); }
			@Override public void payOwner(long id, long adena, EconomyLedger.Flow flow, String town) { LivingPopulationManager.this.payOwner(id, adena, flow, town); }
			@Override public GearCrafting.Market snapshotMarket(double share) { return LivingPopulationManager.this.snapshotMarket(share); }
			@Override public GearCrafting.Market snapshotMarket(double share, long forPlayer) { return LivingPopulationManager.this.snapshotMarket(share, forPlayer); }
			@Override public GearCrafting.Market snapshotMarket(double share, long forPlayer, long crafter) { return LivingPopulationManager.this.snapshotMarket(share, forPlayer, crafter); }
			@Override public List<GearCrafting.Recipe> gearRecipeList() { return LivingPopulationManager.this.gearRecipeList(); }
			@Override public GearCrafting.Recipe gearRecipeOf(int productId) { return LivingPopulationManager.this.gearRecipeOf(productId); }
			@Override public GearCrafting.Recipe craftRecipeOf(int productId) { return LivingPopulationManager.this.craftRecipeOf(productId); }
			@Override public void tellAs(long playerId, String crafter, String text) { LivingPopulationManager.this.tellAs(playerId, crafter, text); }
			@Override public boolean anyCrafterCan(GearCrafting.Recipe recipe, long wisher, GearCrafting.Market market) { return LivingPopulationManager.this.anyCrafterCan(recipe, wisher, market); }
			@Override public void postWants(GearCrafting.Recipe recipe, long wisher, GearCrafting.Market market, long now) { LivingPopulationManager.this.postWants(recipe, wisher, market, now); }
			@Override public boolean isBotId(long id) { return LivingPopulationManager.this.isBotId(id); }
			@Override public boolean chargeBot(long id, long adena) { return LivingPopulationManager.this.chargeBot(id, adena); }
			@Override public Map<Integer, Long> toLongs(Map<Integer, Integer> ingredients) { return LivingPopulationManager.this.toLongs(ingredients); }
			@Override public void tell(long playerId, String text) { LivingPopulationManager.this.tell(playerId, text); }
			@Override public boolean completeTrade(long botId, String town, int productId, long paid) { return LivingPopulationManager.this.completeTrade(botId, town, productId, paid); }
		}, config, tierStep);
	}

	/** The one transfer of a trade with Sateya: the piece leaves the stock, she is paid what it owed, the order closes, and what the craft left over is sold. */
	private boolean completeTrade(long botId, String town, int productId, long paid)
	{
		return _orders.completeTrade(botId, town, productId, paid);
	}

	/**
	 * @param recipe a gear recipe
	 * @param wisher the hunter that wants the piece (it never crafts its own order)
	 * @return whether a gear crafter in the population can craft it now, at its own craft level and with the recipes it knows
	 */
	private boolean anyCrafterCan(GearCrafting.Recipe recipe, long wisher, GearCrafting.Market market)
	{
		for (ColdBot crafter : _bots)
		{
			final Crafters.Trade trade = tradeOf(crafter);
			if ((trade != null) && trade.gear() && (crafter.getId() != wisher) && (isBotId(wisher) || _orders.isPlayersCrafter(wisher, crafter)) && GearCrafting.craftable(recipe, crafter.getLevel(), crafter.getGearRecipes(), withHeld(market, crafter.getId())))
			{
				return true; // a player's request is only for the crafter it asked (FPC-636)
			}
		}
		return false;
	}

	/** @return the Merchant, Sateya, or null while she is not in the population */
	private ColdBot merchantBot()
	{
		for (ColdBot present : _bots)
		{
			if (ShotCrafting.MERCHANT.equalsIgnoreCase(present.getName()))
			{
				return present;
			}
		}
		return null;
	}

	/** @return what the towns hold and charge now, read once so a decision sees one consistent world */
	/** @return the market as one crafter sees it: what is held for it alone counts as in stock as well (FPC-592) */
	private GearCrafting.Market withHeld(GearCrafting.Market market, long crafter)
	{
		final Map<Integer, Long> own = (market == null) ? Map.of() : _townStock.heldBy(crafter);
		if (own.isEmpty())
		{
			return market;
		}
		return new GearCrafting.Market()
		{
			@Override
			public double stockShare()
			{
				return market.stockShare();
			}

			@Override
			public long inStock(int itemId)
			{
				return market.inStock(itemId) + own.getOrDefault(itemId, 0L);
			}

			@Override
			public long referencePrice(int itemId)
			{
				return market.referencePrice(itemId);
			}

			@Override
			public long vendorPrice(int itemId)
			{
				return market.vendorPrice(itemId);
			}
		};
	}

	private GearCrafting.Market snapshotMarket(double share)
	{
		return snapshotMarket(share, -1L);
	}

	/**
	 * @param forPlayer a player whose request's set-aside stock counts as free for this look (its own order), {@link PlayerRequests#ALL_FREE} to count all as free, or -1 to take every request's stock out
	 * @return what the towns hold and charge now
	 */
	private GearCrafting.Market snapshotMarket(double share, long forPlayer)
	{
		return snapshotMarket(share, forPlayer, 0L);
	}

	/**
	 * @param crafter the crafter this look is for: what is held for it alone counts too (FPC-592); 0 for no crafter
	 * @return as {@link #snapshotMarket(double, long)}
	 */
	private GearCrafting.Market snapshotMarket(double share, long forPlayer, long crafter)
	{
		final Map<Integer, Long> held = new HashMap<>();
		for (Map<Integer, Long> town : _townStock.forSale().values()) // never what is held for one bot (FPC-592)
		{
			town.forEach((item, count) -> held.merge(item, count, Long::sum));
		}
		_orders.requests().reserved(forPlayer).forEach((item, count) -> held.computeIfPresent(item, (k, v) -> Math.max(0L, v - count))); // set aside for a player's request
		if (crafter > 0L)
		{
			_townStock.heldBy(crafter).forEach((item, count) -> held.merge(item, count, Long::sum)); // its own, after the requests: never set aside for one
		}
		final GearCatalog gear = _gear;
		return new GearCrafting.Market()
		{
			@Override
			public double stockShare()
			{
				return share;
			}

			@Override
			public long inStock(int itemId)
			{
				return held.getOrDefault(itemId, 0L);
			}

			@Override
			public long referencePrice(int itemId)
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				return (item == null) ? 0L : Math.max(0L, item.getReferencePrice());
			}

			@Override
			public long vendorPrice(int itemId)
			{
				return (gear == null) ? 0L : gear.vendorPrice(itemId);
			}
		};
	}

	/**
	 * @return every piece of gear the Merchant could craft, from Recipes.xml: wearable by the bots, a D grade or better, with a
	 *         recipe item, a reference price and ingredients that all have a reference price
	 */
	private List<GearCrafting.Recipe> gearRecipeList()
	{
		List<GearCrafting.Recipe> list = _gearRecipeList;
		final GearCatalog gear = _gear;
		final int version = org.l2jmobius.gameserver.data.xml.RecipeData.getInstance().getVersion();
		if (((list != null) && (_gearRecipeVersion == version)) || (gear == null))
		{
			return (list == null) ? List.of() : list;
		}
		list = new ArrayList<>();
		for (org.l2jmobius.gameserver.model.item.recipe.RecipeList recipe : org.l2jmobius.gameserver.data.xml.RecipeData.getInstance().getAllRecipes())
		{
			if (org.l2jmobius.gameserver.data.xml.RecipeData.getInstance().isBotExcluded(recipe.getId()))
			{
				continue;
			}
			final ItemTemplate product = ItemData.getInstance().getTemplate(recipe.getItemId());
			final ItemTemplate scroll = ItemData.getInstance().getTemplate(recipe.getRecipeId());
			if ((product == null) || (scroll == null) || (scroll.getReferencePrice() <= 0) || (product.getReferencePrice() <= 0) || !product.isTradeable() || (product.getCrystalType().ordinal() < 1) || !gear.wearable(product.getId()) || (gear.piece(product.getId()) == null) || gear.piece(product.getId()).shadow())
			{
				continue;
			}
			final Map<Integer, Integer> ingredients = new java.util.LinkedHashMap<>();
			boolean priced = true;
			for (org.l2jmobius.gameserver.data.holders.RecipeHolder part : recipe.getRecipes())
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(part.getItemId());
				priced &= (item != null) && (item.getReferencePrice() > 0);
				ingredients.merge(part.getItemId(), part.getQuantity(), Integer::sum);
			}
			if (priced && !ingredients.isEmpty())
			{
				list.add(new GearCrafting.Recipe(recipe.getRecipeId(), product.getId(), Math.max(1, recipe.getCount()), Map.copyOf(ingredients), product.getCrystalType().ordinal(), recipe.getLevel()));
			}
		}
		list = List.copyOf(list);
		if (!list.isEmpty())
		{
			_gearRecipeVersion = version;
			_gearRecipeList = list;
		}
		return list;
	}

	private volatile Map<Integer, GearSources.Entry> _gearSources;
	private volatile int _gearSourcesVersion; // RecipeData.getVersion() the plan was built at
	private final AtomicBoolean _gearSourcesBuilding = new AtomicBoolean();

	/**
	 * The gear plan if it is built; else starts building it in the background (it reads every item and npc, too long for a
	 * player's packet thread) and returns null, so the board can say it is coming.
	 * @return the plan, or null while it is being built
	 */
	public Map<Integer, GearSources.Entry> gearSourcesOrBuild()
	{
		final Map<Integer, GearSources.Entry> table = (_gearSourcesVersion == org.l2jmobius.gameserver.data.xml.RecipeData.getInstance().getVersion()) ? _gearSources : null;
		if ((table == null) && _gearSourcesBuilding.compareAndSet(false, true))
		{
			ThreadPool.execute(() ->
			{
				try
				{
					gearSources();
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: could not build the Work Orders gear plan: " + e.getMessage(), e);
				}
				finally
				{
					_gearSourcesBuilding.set(false);
				}
			});
		}
		return table;
	}

	/**
	 * The server gear plan for the Work Orders board: every tradeable B grade or better weapon and armor piece that can be
	 * had, and the recipes for them, each with its sources (town vendors, crafts, monster drops and spoils, raid bosses).
	 * Built once on first use from the item, recipe, npc and buylist data. Quests are not read.
	 * @return item id to its entry; items with no source are left out
	 */
	public Map<Integer, GearSources.Entry> gearSources()
	{
		Map<Integer, GearSources.Entry> table = _gearSources;
		final int version = org.l2jmobius.gameserver.data.xml.RecipeData.getInstance().getVersion();
		if ((table != null) && (_gearSourcesVersion == version))
		{
			return table;
		}
		// Without gear slots there is no catalog; one made here gives the vendor prices and the shadow check all the same.
		final GearCatalog gear = (_gear != null) ? _gear : new GearCatalog(false, 0);
		final Map<Integer, Integer> grades = new HashMap<>(); // item -> grade, 0 for a recipe
		for (ItemTemplate item : ItemData.getInstance().getAllItems())
		{
			if ((item != null) && (item.isWeapon() || item.isArmor()) && (item.getCrystalType().ordinal() >= 3) && item.isTradeable() && ((gear.piece(item.getId()) == null) || !gear.piece(item.getId()).shadow()))
			{
				grades.put(item.getId(), item.getCrystalType().ordinal());
			}
		}
		final Map<Integer, List<GearSources.Source>> sources = new HashMap<>();
		final Map<Integer, Integer> recipes = new HashMap<>();
		// shortcut: ingredients at reference price; the price book (phase 2) replaces this, and items priced 0 show as "no price".
		final IntToLongFunction referencePrice = id ->
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(id);
			return (item == null) ? 0L : item.getReferencePrice();
		};
		for (org.l2jmobius.gameserver.model.item.recipe.RecipeList recipe : org.l2jmobius.gameserver.data.xml.RecipeData.getInstance().getAllRecipes())
		{
			final ItemTemplate scroll = ItemData.getInstance().getTemplate(recipe.getRecipeId());
			if ((scroll == null) || !grades.containsKey(recipe.getItemId()))
			{
				continue;
			}
			final Map<Integer, Integer> ingredients = new HashMap<>();
			for (org.l2jmobius.gameserver.data.holders.RecipeHolder part : recipe.getRecipes())
			{
				ingredients.merge(part.getItemId(), part.getQuantity(), Integer::sum);
			}
			final long cost = GearSources.craftCost(ingredients, recipe.getCount(), recipe.getSuccessRate(), referencePrice);
			sources.computeIfAbsent(recipe.getItemId(), k -> new ArrayList<>()).add(new GearSources.Source(GearSources.Kind.CRAFT, scroll.getName(), recipe.getLevel(), recipe.getSuccessRate() / 100.0, cost, recipe.getRecipeId()));
			recipes.put(recipe.getRecipeId(), 0);
		}
		grades.putAll(recipes);
		for (int itemId : grades.keySet())
		{
			final long price = gear.vendorPrice(itemId);
			if (price > 0)
			{
				sources.computeIfAbsent(itemId, k -> new ArrayList<>()).add(new GearSources.Source(GearSources.Kind.SHOP, "Town vendor", 0, 1.0, price, 0));
			}
		}
		// Exchanges (multisell): Pushkin's dual swords, Mammon's unsealing and the like. Adena counts at 1 each.
		for (org.l2jmobius.gameserver.model.multisell.ListContainer list : org.l2jmobius.gameserver.data.xml.MultisellData.getInstance().getLists())
		{
			final NpcTemplate npc = ((list.getNpcsAllowed() == null) || list.getNpcsAllowed().isEmpty()) ? null : NpcData.getInstance().getTemplate(list.getNpcsAllowed().iterator().next()); // lists open to any npc have no set
			for (org.l2jmobius.gameserver.model.multisell.Entry exchange : list.getEntries())
			{
				final Map<Integer, Integer> takes = new java.util.LinkedHashMap<>();
				for (org.l2jmobius.gameserver.model.multisell.Ingredient part : exchange.getIngredients())
				{
					takes.merge(part.getItemId(), part.getItemCount(), Integer::sum);
				}
				final StringBuilder where = new StringBuilder((npc == null) ? "Exchange" : npc.getName()).append(':');
				for (Map.Entry<Integer, Integer> part : takes.entrySet())
				{
					final ItemTemplate item = ItemData.getInstance().getTemplate(part.getKey());
					where.append(' ').append(part.getValue()).append(" x ").append((item == null) ? ("item " + part.getKey()) : item.getName()).append(',');
				}
				where.setLength(where.length() - 1);
				final long cost = GearSources.craftCost(takes, 1, 100, id -> (id == DropYield.ADENA) ? 1L : referencePrice.applyAsLong(id));
				for (org.l2jmobius.gameserver.model.multisell.Ingredient product : exchange.getProducts())
				{
					if (grades.containsKey(product.getItemId()))
					{
						sources.computeIfAbsent(product.getItemId(), k -> new ArrayList<>()).add(new GearSources.Source(GearSources.Kind.EXCHANGE, where.toString(), 0, 1.0, cost, 0));
					}
				}
			}
		}
		final Map<Integer, String> zoneOf = new HashMap<>(); // monster -> its ground (a label, so the area does not matter)
		for (ZoneCatalog.Zone zone : _catalog.zones())
		{
			for (ZoneCatalog.Monster monster : zone.monsters())
			{
				zoneOf.putIfAbsent(monster.npcId(), zone.ground());
			}
		}
		final DropYield.Rates rates = dropRates();
		final DropYield.Rates raidRates = raidDropRates();
		final DropYield.Items items = dropItems(null);
		for (NpcTemplate npc : NpcData.getInstance().getTemplates(t -> (t.getDropGroups() != null) || (t.getDropList() != null) || (t.getSpoilList() != null)))
		{
			final int level = npc.getLevel();
			final boolean raid = npc.isType("RaidBoss") || npc.isType("GrandBoss");
			final String zone = zoneOf.get(npc.getId());
			// Monsters nobody hunts the usual way are marked: chests need a key, rift invaders the Dimensional Rift, beasts feeding.
			final String kind = npc.isType("Chest") ? " [chest]" : (npc.isType("RiftInvader") ? " [rift]" : (npc.isType("FeedableBeast") ? " [fed beast]" : ""));
			final String where = ((zone == null) ? npc.getName() : (npc.getName() + " (" + zone + ")")) + kind;
			for (Map.Entry<Integer, Double> drop : DropYield.chances(deathDrops(npc), List.of(), false, level, level, raid ? raidRates : rates, items).entrySet())
			{
				if (grades.containsKey(drop.getKey()))
				{
					sources.computeIfAbsent(drop.getKey(), k -> new ArrayList<>()).add(new GearSources.Source(raid ? GearSources.Kind.RAID : GearSources.Kind.DROP, where, level, drop.getValue(), 0L, 0));
				}
			}
			for (Map.Entry<Integer, Double> spoil : DropYield.chances(List.of(), spoilDrops(npc), true, level, level, rates, items).entrySet())
			{
				if (grades.containsKey(spoil.getKey()))
				{
					sources.computeIfAbsent(spoil.getKey(), k -> new ArrayList<>()).add(new GearSources.Source(GearSources.Kind.SPOIL, where, level, spoil.getValue(), 0L, 0));
				}
			}
		}
		table = new HashMap<>();
		for (Map.Entry<Integer, List<GearSources.Source>> entry : sources.entrySet())
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(entry.getKey());
			table.put(entry.getKey(), new GearSources.Entry(entry.getKey(), item.getName(), grades.get(entry.getKey()), GearSources.ranked(entry.getValue())));
		}
		table = Map.copyOf(table);
		_gearSourcesVersion = version;
		_gearSources = table;
		return table;
	}

	private GearCrafting.Recipe gearRecipeOf(int productId)
	{
		for (GearCrafting.Recipe recipe : gearRecipeList())
		{
			if (recipe.productId() == productId)
			{
				return recipe;
			}
		}
		return null;
	}

	private volatile List<GearCrafting.Recipe> _materialRecipeList;
	private volatile int _materialRecipeVersion; // RecipeData.getVersion() the list was built at

	/**
	 * @return what a player can order from a gear crafter (FPC-659): the gear of {@link #gearRecipeList()}, then the materials,
	 *         shots, arrows and other goods Recipes.xml makes (anything that is not worn), each with a recipe item, a reference
	 *         price, and ingredients that all have one. The bots' own wishes and wants stay on the gear list.
	 */
	private List<GearCrafting.Recipe> craftRecipeList()
	{
		final List<GearCrafting.Recipe> gear = gearRecipeList();
		final List<GearCrafting.Recipe> goods = materialRecipeList();
		if (goods.isEmpty())
		{
			return gear;
		}
		final List<GearCrafting.Recipe> all = new ArrayList<>(gear.size() + goods.size());
		all.addAll(gear);
		all.addAll(goods);
		return all;
	}

	/** @return the recipe of the gear, materials or shots a player can order (FPC-659), or null */
	private GearCrafting.Recipe craftRecipeOf(int productId)
	{
		final GearCrafting.Recipe piece = gearRecipeOf(productId);
		if (piece != null)
		{
			return piece;
		}
		for (GearCrafting.Recipe recipe : materialRecipeList())
		{
			if (recipe.productId() == productId)
			{
				return recipe;
			}
		}
		return null;
	}

	/**
	 * @return the recipes of everything Recipes.xml makes that is not worn (materials, shots, arrows and the like, FPC-659). Their
	 *         grade is the product's crystal grade, D for the no-grade goods, so the crafter needs the level for D grade work.
	 */
	private List<GearCrafting.Recipe> materialRecipeList()
	{
		final List<GearCrafting.Recipe> list = _materialRecipeList;
		final int version = org.l2jmobius.gameserver.data.xml.RecipeData.getInstance().getVersion();
		if ((list != null) && (_materialRecipeVersion == version))
		{
			return list;
		}
		final List<GearCrafting.Recipe> built = new ArrayList<>();
		for (org.l2jmobius.gameserver.model.item.recipe.RecipeList recipe : org.l2jmobius.gameserver.data.xml.RecipeData.getInstance().getAllRecipes())
		{
			if (org.l2jmobius.gameserver.data.xml.RecipeData.getInstance().isBotExcluded(recipe.getId()))
			{
				continue;
			}
			final ItemTemplate product = ItemData.getInstance().getTemplate(recipe.getItemId());
			final ItemTemplate scroll = ItemData.getInstance().getTemplate(recipe.getRecipeId());
			if ((product == null) || (scroll == null) || (scroll.getReferencePrice() <= 0) || (product.getReferencePrice() <= 0) || !product.isTradeable() || (product instanceof Weapon) || (product instanceof Armor))
			{
				continue; // worn gear is the gear list's, or no gear at all (no grade, shadow)
			}
			final Map<Integer, Integer> ingredients = new java.util.LinkedHashMap<>();
			boolean priced = true;
			for (org.l2jmobius.gameserver.data.holders.RecipeHolder part : recipe.getRecipes())
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(part.getItemId());
				priced &= (item != null) && (item.getReferencePrice() > 0);
				ingredients.merge(part.getItemId(), part.getQuantity(), Integer::sum);
			}
			if (priced && !ingredients.isEmpty())
			{
				built.add(new GearCrafting.Recipe(recipe.getRecipeId(), product.getId(), Math.max(1, recipe.getCount()), Map.copyOf(ingredients), Math.max(1, Math.min(5, product.getCrystalType().ordinal())), recipe.getLevel()));
			}
		}
		final List<GearCrafting.Recipe> done = List.copyOf(built);
		_materialRecipeVersion = version;
		_materialRecipeList = done;
		return done;
	}

	/**
	 * What a bot stall or a town trader's store leaves out (FPC-639): the crafters' shots, sold at the shot shops, everywhere; the gear the crafters
	 * make only on a gear crafter's own stall, where its finished order pieces are parked. Before, every stall left that gear out, so a hunter's or the
	 * trader's copy of a craftable piece never reached a store a player could buy from.
	 * @param owner the stall's owner: a bot id, or TownStock.TRADER
	 */
	private Set<Integer> stallSkip(long owner)
	{
		if (_merchant == null)
		{
			return Set.of();
		}
		final ColdBot bot = (owner == TownStock.TRADER) ? null : botById(owner);
		return (bot != null) && _orders.takesPlayerCrafts(bot) ? shopkeeperItems() : SHOT_ITEMS;
	}

	/** @return the items no crowd vendor sells: the Merchant's shots, and the gear she parks for a hunter */
	private Set<Integer> shopkeeperItems()
	{
		if (_merchant == null)
		{
			return Set.of();
		}
		final Set<Integer> items = new HashSet<>(SHOT_ITEMS);
		if (_merchant.gear() != null)
		{
			for (GearCrafting.Recipe recipe : gearRecipeList())
			{
				items.add(recipe.productId());
			}
		}
		return items;
	}

	/** @return the items the town clearing leaves alone: the Merchant's shots and parked gear, and every crafting reagent and recipe (they are never vendored, for now) */
	private static Map<Integer, Long> toLongs(Map<Integer, Integer> counts)
	{
		final Map<Integer, Long> longs = new HashMap<>();
		counts.forEach((item, count) -> longs.put(item, (long) count));
		return longs;
	}

	private boolean isBotId(long id)
	{
		if ((id < 0) && (_handoff.pilotRow(id) != null))
		{
			return true; // an autopilot lives as a bot: its orders and refunds go the bots' way
		}
		for (ColdBot bot : _bots)
		{
			if (bot.getId() == id)
			{
				return true;
			}
		}
		return false;
	}

	/** The crafter of the player's craft job (FPC-636), else the Merchant, whispers a real player (nothing when it is a bot or offline). */
	private void tell(long playerId, String text)
	{
		tellAs(playerId, _orders.crafterName(playerId), text);
	}

	/** This crafter whispers a real player (nothing when it is a bot or offline). */
	private void tellAs(long playerId, String crafter, String text)
	{
		for (ColdBot bot : _bots)
		{
			if (bot.getId() == playerId)
			{
				return; // a hunter, not a player
			}
		}
		whisper(World.getInstance().getPlayer((int) playerId), (crafter == null) ? ShotCrafting.MERCHANT : crafter, text);
	}

	private Set<Integer> keepItems()
	{
		final Set<Integer> items = new HashSet<>(shopkeeperItems());
		if ((_merchant != null) && (_merchant.gear() != null))
		{
			for (GearCrafting.Recipe recipe : gearRecipeList())
			{
				items.add(recipe.recipeItemId());
				items.addAll(recipe.ingredients().keySet());
			}
		}
		return items;
	}

	/** Takes adena from a bot, whether it has a live character or is on its row. @return false when it does not have that much */
	private boolean chargeBot(long id, long adena)
	{
		return _orders.chargeBot(id, adena);
	}

	/**
	 * Drops the orders that went stale: a wish nobody refreshed, a craft whose trip was lost, and a finished piece nobody came
	 * for. A player has an hour from the moment its piece is ready.
	 */
	private void expireGearOrders()
	{
		_orders.expireGearOrders();
	}

	/**
	 * An order ended without the hunter or player paying for it. The hunter or player gets its advance back (a player who is
	 * offline is paid when next online). If the materials are on record, the piece goes back into them and Sateya keeps them
	 * for other crafts (she paid for them, so nothing more is refunded); otherwise a piece nobody came for goes to a vendor at
	 * half its reference price, paid to her.
	 */
	private void lapse(GearOrders.Order gone, ColdBot merchant)
	{
		_orders.lapse(gone, merchant);
	}

	/**
	 * Gives a hunter or player adena back. A real player who is offline is owed it: the amount is saved with the requests and
	 * paid when the player is next online.
	 */
	private void refund(long id, long adena)
	{
		_orders.refund(id, adena);
	}

	/** Pays the refunds owed to players who are online again. */
	private void payOwed()
	{
		_orders.payOwed();
	}

	/** Runs out the players' requests and asks a player whether to go ahead when a hunter is held up by what its request set aside. */
	private void checkRequests()
	{
		_orders.checkRequests();
	}

	/**
	 * A real player's whisper to Sateya that is a command for her gear trade.
	 * @return whether it was one (she answered it)
	 */
	private boolean handleRequestCommand(Player sender, ColdBot bot, String text)
	{
		return _orders.handleRequestCommand(sender, bot, text);
	}

	/** @return the crafter's answer to a gear trade command (population thread) */
	private String requestAnswer(Player sender, ColdBot bot, String line, String lower)
	{
		return _orders.requestAnswer(sender, bot, line, lower);
	}

	/** Makes a player's request: sets aside the stock its piece needs and queues it. @return what she says */
	private String playerRequest(Player sender, ColdBot crafter, String what, long now)
	{
		return _orders.playerRequest(sender, crafter, what, now);
	}

	/** The player is with Sateya in the sale town: it pays and takes its piece. @return what she says */
	private String playerTrade(Player sender, ColdBot bot)
	{
		return _orders.playerTrade(sender, bot);
	}

	// How close a player must be to Sateya (or the town's arrival point when she has left it) to trade with her.
	// A player's request goes first in her queue.
	// How long a player's request keeps the hunters' wishes waiting.
	private static final long REQUEST_BUSY_MS = 60 * 60_000L;

	/**
	 * @return the unit price a shot sells at in a shop: its production cost plus 1 once the shop holds enough shots for
	 *         the demand, and up to {@code maxMarkup} higher while it holds fewer; 0 for any other item
	 */
	private long shotFloor(int itemId)
	{
		final MerchantConfig merchant = _merchant;
		final ShotCrafting.Recipe recipe = ShotCrafting.byShot(itemId);
		if ((merchant == null) || (recipe == null))
		{
			return 0L;
		}
		final double wanted = _shotDemand.perHour(recipe.saleTown(), itemId, merchant.demandHours(), LivingClock.now()).wanted();
		final long price = MerchantPlanner.price(ShotCrafting.floorPrice(recipe, merchant.prices()), _townStock.count(recipe.saleTown(), itemId), wanted * merchant.hoursOfStock(), merchant.maxMarkup());
		final long stall = stallPrice(itemId);
		return (stall > 0L) ? Math.min(price, stall) : price; // the stall's price is the ceiling: the crafters' shots never cost more (FPC-541)
	}

	/** @return the towns with a shot stall for this shot (FPC-541): its sale town, and Dion too for D shots; empty while ShotShops is off */
	private List<String> stallTowns(int itemId)
	{
		final ShotCrafting.Recipe recipe = ShotCrafting.byShot(itemId);
		if (!_shotShops || (recipe == null) || (_merchant == null))
		{
			return List.of();
		}
		return (recipe.grade() == 1) ? List.of(recipe.saleTown(), SHOT_STALL_D_TOWN) : List.of(recipe.saleTown());
	}

	/** @return what one shot costs at a shot stall: ShotShopPricePercent of the crafters' plain price, never below it; -1 while the stalls are off */
	private long stallPrice(int itemId)
	{
		final MerchantConfig merchant = _merchant;
		final ShotCrafting.Recipe recipe = ShotCrafting.byShot(itemId);
		if (!_shotShops || (merchant == null) || (recipe == null))
		{
			return -1L;
		}
		final long floor = ShotCrafting.floorPrice(recipe, merchant.prices());
		return Math.max(floor, (long) Math.ceil((floor * _shotShopPercent) / 100.0));
	}

	/**
	 * Shot stalls (FPC-541): when the crafters' shelf cannot cover a bot's batch, it buys the rest at a stall in the same town (and D shots in
	 * Dion too). Stalls never run out; what they cost caps the crafters' price.
	 * @param on ShotShops
	 * @param pricePercent ShotShopPricePercent: the stall price in percent of the crafters' plain price
	 */
	/** The bot stalls (FPC-593): living bots keep a store in town, titled [Offline], while they hunt. */
	private final LivingPopulationStalls _stalls = new LivingPopulationStalls(new LivingPopulationStalls.Host()
	{
		@Override public TownStock townStock() { return _townStock; }
		@Override public BuyOrders buyOrders() { return _buyOrders; }
		@Override public ColdBot botById(long id) { return LivingPopulationManager.this.botById(id); }
		@Override public ColdBotDao dao() { return _dao; }
		@Override public ZoneCatalog catalog() { return _catalog; }
		@Override public WantedList wanted() { return _wanted; }
		@Override public Set<Integer> shopkeeperItems() { return LivingPopulationManager.this.shopkeeperItems(); }
		@Override public Set<Integer> stallSkip(long owner) { return LivingPopulationManager.this.stallSkip(owner); }
		@Override public boolean isBotId(long id) { return LivingPopulationManager.this.isBotId(id); }
		@Override public Map<BotStalls.Key, Map<Integer, Long>> holds() { return _tradeDesk.holds(); }
	});

	/**
	 * @param on BotStalls
	 * @param towns BotStallTowns: town:sell:buy:trader caps
	 * @param rotateHours BotStallRotateHours
	 */
	public void setBotStalls(boolean on, String towns, double rotateHours)
	{
		_stalls.configure(on, towns, rotateHours);
	}

	/** @return the bot stalls for the Market view (FPC-593) */
	String stallsJson()
	{
		return _stalls.json();
	}

	/** The Community Board market page (FPC-594): reads the stalls and what the gear crafters can craft (FPC-636). */
	private final MarketBoard.Host _marketBoard = new MarketBoard.Host()
	{
		@Override
		public boolean stallsOn()
		{
			return _stalls.isOn();
		}

		@Override
		public List<LivingPopulationStalls.Line> lines(boolean buying)
		{
			final List<LivingPopulationStalls.Line> lines = new ArrayList<>(_stalls.lines(buying));
			lines.addAll(_stalls.playerLines(buying)); // the players' own stores too (FPC-597)
			if (!buying)
			{
				for (Map.Entry<String, Npc> shop : _shopkeepers.entrySet())
				{
					LivingPopulationStalls.addLines(lines, shop.getValue(), _shopkeeperTowns.getOrDefault(shop.getKey(), "")); // the crafters' shot shops (FPC-640)
				}
			}
			return lines;
		}

		@Override
		public List<String> towns()
		{
			final List<String> towns = new ArrayList<>();
			if (_catalog != null)
			{
				for (ZoneCatalog.Town town : _catalog.towns())
				{
					towns.add(town.name());
				}
			}
			towns.sort(null);
			return towns;
		}

		@Override
		public List<MarketBoard.Quote> craftQuotes(long playerId)
		{
			if ((_merchant == null) || (_merchant.gear() == null))
			{
				return List.of();
			}
			// Every crafter of the gear trade takes players' jobs (FPC-636): each piece is offered by the crafter that quotes it lowest, with the same look
			// as that crafter's answer to the order, so the page never offers what it then turns down.
			final Map<Integer, MarketBoard.Quote> best = new HashMap<>();
			for (ColdBot crafter : _bots)
			{
				if (!_orders.takesPlayerCrafts(crafter))
				{
					continue;
				}
				final GearCrafting.Market market = snapshotMarket(0.7, playerId, crafter.getId());
				// Gear by the piece; materials and shots (FPC-659) by the craft, priced for all one craft makes.
				final List<List<GearCrafting.Recipe>> lists = List.of(gearRecipeList(), materialRecipeList());
				for (int kind = 0; kind < lists.size(); kind++)
				{
					final boolean goods = kind > 0;
					for (GearCrafting.Recipe recipe : lists.get(kind))
					{
						final int pieces = goods ? Math.max(1, recipe.perCraft()) : 1;
						final GearCrafting.Quote quote = (pieces > 1) ? GearCrafting.quoteWhole(recipe, crafter.getLevel(), crafter.getGearRecipes(), market, Long.MAX_VALUE, GearCrafting.SURCHARGE_MAX) : GearCrafting.quote(recipe, crafter.getLevel(), crafter.getGearRecipes(), market, Long.MAX_VALUE, GearCrafting.SURCHARGE_MAX);
						final MarketBoard.Quote held = best.get(recipe.productId());
						if ((quote != null) && ((held == null) || (quote.price() < held.price())))
						{
							best.put(recipe.productId(), new MarketBoard.Quote(recipe.productId(), quote.price(), crafter.getId(), crafter.getName(), (crafter.getTown() == null) ? "" : crafter.getTown(), pieces));
						}
					}
				}
			}
			return new ArrayList<>(best.values());
		}

		@Override
		public boolean playerOrdersOn()
		{
			return _playerOrders.isOn();
		}

		@Override
		public int playerOrderMax()
		{
			return _playerOrders.max();
		}

		@Override
		public List<BuyOrders.Order> playerOrders(long playerId)
		{
			final Player player = World.getInstance().getPlayer((int) playerId);
			return (player == null) ? List.of() : _playerOrders.orders(player);
		}

		@Override
		public Map<String, Map<Integer, Long>> waiting(long playerId)
		{
			final Player player = World.getInstance().getPlayer((int) playerId);
			return (player == null) ? Map.of() : _playerOrders.waiting(player);
		}

		@Override
		public MarketBoard.CraftJob craftJob(long playerId)
		{
			return _orders.craftJob(playerId);
		}

		@Override
		public StoreVisits.StoreInfo storeInfo(long playerId)
		{
			return _storeVisits.info((int) playerId); // FPC-885
		}

		@Override
		public String townOf(long playerId)
		{
			final Player player = World.getInstance().getPlayer((int) playerId);
			return (player == null) ? null : _playerOrders.townOf(player);
		}
	};

	/**
	 * The Community Board market page (FPC-594).
	 * @param player the player looking
	 * @param args what follows the board command: "show objectId view", "order productId view", or a view
	 * @return the page to show
	 */
	public String marketBoard(Player player, String args)
	{
		final String[] parts = (args == null) ? new String[0] : args.trim().split(" ", 3);
		String notice = null;
		String rest = (args == null) ? "" : args;
		if ((parts.length >= 2) && parts[0].equals("show"))
		{
			rest = (parts.length > 2) ? parts[2] : "";
			notice = showStall(player, parts[1]);
		}
		else if ((parts.length >= 1) && parts[0].equals("filter"))
		{
			// The filter bar's Search (FPC-606): "filter tab|town|grade|sort|search" with the drop-downs' labels.
			return MarketBoard.page(_marketBoard, player.getObjectId(), MarketBoard.parseFilter(args.trim().substring(Math.min(args.trim().length(), 7)), _marketBoard.towns()), null);
		}
		else if ((parts.length >= 2) && parts[0].equals("order"))
		{
			rest = (parts.length > 2) ? parts[2] : "";
			// "order productId_crafterId amount | view" (FPC-659): the amount box may come back blank; a page drawn before has no "|".
			String amount = "";
			final int bar = rest.indexOf('|');
			if (bar >= 0)
			{
				amount = rest.substring(0, bar).trim();
				rest = rest.substring(bar + 1).trim();
			}
			notice = boardOrder(player, parts[1], amount);
		}
		else if ((parts.length >= 1) && (parts[0].equals("post") || parts[0].equals("cancel") || parts[0].equals("collect")))
		{
			// A player's own buy orders (FPC-598): "post count price item", "cancel id", "collect"; the page stays on My orders.
			final String[] post = (args.trim().length() > parts[0].length()) ? args.trim().substring(parts[0].length() + 1).split(" ", 3) : new String[0];
			notice = parts[0].equals("collect") ? _playerOrders.collect(player) : parts[0].equals("cancel") ? _playerOrders.cancel(player, (post.length > 0) ? post[0] : "") : _playerOrders.post(player, (post.length > 2) ? post[2] : "", (post.length > 0) ? post[0] : "", (post.length > 1) ? post[1] : "", LivingClock.now());
			rest = "3";
		}
		return MarketBoard.page(_marketBoard, player.getObjectId(), MarketBoard.parse(rest), notice);
	}

	/** @return the shot shops standing in the world now */
	private List<Npc> shotShops()
	{
		return new ArrayList<>(_shopkeepers.values());
	}

	/** Marks a bot stall on the player's radar. @return the line the page shows */
	private String showStall(Player player, String objectId)
	{
		final int id;
		try
		{
			id = Integer.parseInt(objectId);
		}
		catch (NumberFormatException e)
		{
			return null;
		}
		final Player owner = World.getInstance().getPlayer(id);
		final boolean shotShop = shotShops().stream().anyMatch(shop -> shop.getObjectId() == id); // a shot shop (FPC-640)
		final WorldObject stall = (_stalls.isStall(id) || shotShop || ((owner != null) && owner.isInStoreMode())) ? World.getInstance().findObject(id) : null; // a bot stall or a player's store (FPC-597)
		if (stall == null)
		{
			return "That stall has closed.";
		}
		player.getRadar().removeAllMarkers();
		player.getRadar().addMarker(stall.getX(), stall.getY(), stall.getZ());
		return "The stall is marked on your radar.";
	}

	/**
	 * Sends a player's craft order to the crafter the Craft tab offered it from (FPC-636), answered as a whisper on the population thread like one made
	 * in chat.
	 * @param token "productId_crafterId" (a bare product id, from a page drawn before FPC-636, goes to the Merchant)
	 * @param amount how many of a material or shot the player typed (FPC-659), blank for one craft
	 * @return the line the page shows
	 */
	private String boardOrder(Player player, String token, String amount)
	{
		final String[] bits = token.split("_", 2);
		final String productId = bits[0];
		ColdBot crafter = merchantBot();
		if (bits.length > 1)
		{
			crafter = bits[1].matches("\\d{1,18}") ? botById(Long.parseLong(bits[1])) : null;
		}
		final ScheduledExecutorService executor = _executor;
		if ((crafter == null) || !_orders.takesPlayerCrafts(crafter) || (executor == null) || !productId.matches("\\d{1,9}"))
		{
			return "That crafter is not taking orders right now.";
		}
		final ColdBot asked = crafter;
		final String name = asked.getName();
		final String what = amount.matches("\\d{1,9}") ? (amount + " " + productId) : productId;
		executor.execute(() ->
		{
			try
			{
				whisper(player, name, playerRequest(player, asked, what, LivingClock.now()));
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: board order from " + player.getName() + " failed: " + e.getMessage(), e);
			}
		});
		return "Your order went to " + name + ". The answer comes as a whisper.";
	}

	public void setShotShops(boolean on, int pricePercent)
	{
		_shotShops = on;
		_shotShopPercent = Math.max(100, pricePercent);
	}

	public void setBlessedSpiritshots(double damage, double share)
	{
		_blessedDamage = damage;
		_blessedShare = Math.max(0.0, Math.min(1.0, share));
	}

	/** @return whether this bot fires blessed spiritshots: a fixed share of the mages by bot id (a stand-in until a bot's purchases decide it) */
	/**
	 * Adds what a bot fired in a span of hunting to its town's shot demand: the shots it had and the shots it needed, of
	 * the kind its weapon grade and class fire. Nothing before the bot uses shots at all (the newbie reward).
	 */
	private void recordShotDemand(ColdBot bot, ZoneCombat combat, ColdEconomy.State before, ColdEconomy.State after, ColdEconomy.Params params, long huntedMs, long now)
	{
		_coldResolver.recordShotDemand(bot, combat, before, after, params, huntedMs, now);
	}

	/** @return what each town's hunters fire per hour, for the Merchant's production decisions */
	public ShotDemand shotDemand()
	{
		return _shotDemand;
	}

	/** @return the shot item a bot fires, by its class and the grade of its weapon */
	private int shotOf(ColdBot bot, int tierStep)
	{
		return LivingSupplies.shotIdForGrade(bot.getClassId(), ColdLife.gradesOf(bot, _gear, tierStep)[0], usesBlessed(bot));
	}

	private boolean usesBlessed(ColdBot bot)
	{
		// The Merchant makes blessed spiritshots and soulshots only, so a mage fires blessed ones from D grade on.
		if ((_merchant != null) && LivingSupplies.isMystic(bot.getClassId()) && (ColdLife.gradesOf(bot, _gear, _config.gearTierLevelStep())[0] >= 1))
		{
			return true;
		}
		return (_blessedShare > 0.0) && (Math.floorMod(bot.getId() * 2654435761L, 100L) < Math.round(_blessedShare * 100.0));
	}

	public void setShotDamage(double soulshot, double spiritshot)
	{
		_soulshotDamage = soulshot;
		_spiritshotDamage = spiritshot;
	}

	public void setZoneCombat(ZoneCombat.Params params, String dataFile, boolean expLevelGap, double[] buffShares)
	{
		_buffShares = (buffShares == null) ? new double[4] : buffShares.clone();
		_expGap = expLevelGap;
		_combatRates = (params != null) && params.enabled();
		_combatParams = (params == null) ? _combatParams : params;
		_combatFile = (dataFile == null) ? _combatFile : dataFile;
	}

	/**
	 * Starts the module (see {@link #setZoneCombat} for the zone combat model's tuning, set before this).
	 * @param config the module configuration
	 * @param travel the travel, town and supply configuration
	 */
	public void start(LivingPopulationConfig config, TravelConfig travel)
	{
		if (_simSeed != 0L)
		{
			_random.setSeed(_simSeed); // before anything is assembled: a run with the same seed and settings starts from the same random stream
			LOGGER.info("LivingPopulation: SimSeed " + _simSeed + ": the manager's random is seeded (code that uses the server's Rnd or ThreadLocalRandom is not covered).");
		}
		if (!_lifecycle.assemble(config, travel))
		{
			return;
		}

		_huntingPending = _travel; // before the resolver runs: bots wait for the hunting areas
		if (_serverUp)
		{
			setUpHuntingAreas();
		}
		_lifecycle.schedule(config);
		_give.writeCatalogAsync(); // the monitor's Give item picker reads it; written once, from the item data the server loaded
		if (_huntingPending && (_executor != null))
		{
			// Backstop: should the server start event never reach this module, bots must not wait for ever.
			_executor.schedule(() ->
			{
				if (_huntingPending)
				{
					LOGGER.warning("LivingPopulation: no server start event " + (HUNTING_BACKSTOP_MS / 60_000L) + " minutes after start; the hunting areas are set up now and bots start moving.");
					setUpHuntingAreas();
				}
			}, HUNTING_BACKSTOP_MS, TimeUnit.MILLISECONDS);
		}
	}

	/** Content Forge hunting areas on or off (module.ini ForgeHuntingAreas), read at server start. */
	public void setForgeAreas(boolean enabled)
	{
		_forgeAreas = enabled;
	}

	/** The server has started (ON_SERVER_START): every spawn is in place, so the hunting areas are set up now. */
	public void serverStarted()
	{
		_serverUp = true;
		setUpHuntingAreas();
	}

	/**
	 * Adds the content tool's hunting areas as zones and moves (or drops) the spots of every zone whose monsters a tool moved or deleted
	 * ({@link HuntingAreaSetup}), with the added zones' model rows. Cold and hot bots read this catalog. Runs once, while the resolver waits.
	 */
	private void setUpHuntingAreas()
	{
		synchronized (HuntingAreaSetup.class) // start and the server start event may both ask
		{
			if (_huntingPending)
			{
				huntingAreas();
			}
		}
	}

	private void huntingAreas()
	{
		try
		{
			final HuntingAreaSetup.Result result = HuntingAreaSetup.apply(_catalog, Path.of(HUNTING_AREAS_FILE), _forgeAreas, line -> LOGGER.warning("LivingPopulation: " + line), line -> LOGGER.info("LivingPopulation: " + line));
			_catalog = result.catalog();
			ColdGround.forget(); // shapes made before the spawns were in place, or around spots that moved
			final long now = LivingClock.now();
			for (ColdBot bot : _bots)
			{
				// A bot standing on, or walking to, a spot of its zone that moved goes with it; to a dropped one, to the zone's nearest spot left
				// (with none left the zone is out of the catalog, and the chooser moves the bot on).
				final Map<ZoneCatalog.Point, ZoneCatalog.Point> moves = (bot.getZone() == null) ? null : result.moved().get(bot.getZone());
				if (moves != null)
				{
					final ZoneCatalog.Zone zone = _catalog.zone(bot.getZone());
					final ZoneCatalog.Point at = movedSpot(moves, zone, new ZoneCatalog.Point(bot.getX(), bot.getY(), bot.getZ()));
					if (at != null)
					{
						bot.setX(at.x());
						bot.setY(at.y());
						bot.setZ(at.z());
					}
					final TravelLeg leg = bot.getLeg();
					final ZoneCatalog.Point to = (leg == null) ? null : movedSpot(moves, zone, leg.to());
					if (to != null)
					{
						bot.setLeg(new TravelLeg(leg.from(), to, leg.startAt(), leg.endAt()));
					}
				}
				bot.setLastResolvedAt(now); // as at load: no progress for the time the world took to come up
				bot.setNextResolveAt(now + _config.resolveIntervalMs());
			}
			if (!result.combatRows().isEmpty())
			{
				_lifecycle.loadCombat(_config, result.combatRows());
			}
			LOGGER.info("LivingPopulation: Hunting areas: " + result.added() + " added from Content Forge, " + result.movedSpots() + " spots moved, " + result.droppedSpots() + " dropped");
		}
		catch (RuntimeException | StackOverflowError e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: the hunting areas could not be set up (" + e.getMessage() + "); bots hunt the zones of " + _travelConfig.zonesFile() + " as they are.", e);
		}
		finally
		{
			_huntingPending = false;
		}
	}

	/** @return where a point on a spot that moved goes: the spot's new place, or for a dropped spot the zone's nearest spot left; null when it stays */
	private static ZoneCatalog.Point movedSpot(Map<ZoneCatalog.Point, ZoneCatalog.Point> moves, ZoneCatalog.Zone zone, ZoneCatalog.Point at)
	{
		if ((at == null) || !moves.containsKey(at))
		{
			return null;
		}
		final ZoneCatalog.Point to = moves.get(at);
		return ((to != null) || (zone == null)) ? to : zone.spots().stream().min(java.util.Comparator.comparingDouble(spot -> spot.distance(at))).orElse(null);
	}

	/** The monitor's Give item tool: requests in the requests file, answers beside it, what the picker reads in the snapshot and a catalog (module setting GiveItems). */
	private final LivingGiveItems _give = new LivingGiveItems(new LivingGiveItems.Host()
	{
		@Override public List<ColdBot> bots() { return _bots; }
		@Override public GearCatalog gear() { return _gear; }
		@Override public ColdBotDao dao() { return _dao; }
		@Override public HotColdHandoff handoff() { return _handoff; }
		@Override public ScheduledExecutorService executor() { return _executor; }
		@Override public Crafters.Trade tradeOf(ColdBot bot) { return LivingPopulationManager.this.tradeOf(bot); }
		@Override public List<GearCrafting.Recipe> gearRecipeList() { return LivingPopulationManager.this.gearRecipeList(); }
		@Override public LivingPopulationConfig config() { return _config; }
		@Override public ColdLife.Storage storage() { return _storage; }
	});

	/** @param enabled whether the Give item tool answers (module.ini GiveItems) */
	public void setGiveItems(boolean enabled)
	{
		_give.setEnabled(enabled);
	}

	/**
	 * Listens on the templates of the quest monsters, as a quest script's addKillId does, so the game reports their kills without listening to every kill:
	 * the class quest runner's monsters and those the starter quest book's quests hunt. One listener per template, one entry point ({@link HotColdHandoff#questKill}),
	 * so a monster both cover is not counted twice.
	 */
	private void listenForQuestKills(ColdQuest.Data quests)
	{
		final java.util.Set<Integer> ids = new java.util.TreeSet<>(ColdLifeQuests.bookMonsters(_questBook));
		if (quests != null)
		{
			ids.addAll(quests.monsters());
		}
		for (int id : ids)
		{
			final NpcTemplate template = NpcData.getInstance().getTemplate(id);
			if (template != null)
			{
				final Consumer<OnAttackableKill> kill = event -> _handoff.questKill(event.getAttacker(), id, event.getTarget());
				_questKillListeners.add(template.addListener(new ConsumerEventListener(template, EventType.ON_ATTACKABLE_KILL, kill, this)));
			}
		}
	}

	/** Listens on the templates of the monsters that level soul crystals, so a live bot's last hit on one levels the crystal in its row (once: a reload drops the old set first). */
	private void listenForCrystalKills()
	{
		synchronized (_crystalKillListeners)
		{
			dropCrystalKillListenersLocked();
			for (NpcTemplate template : NpcData.getInstance().getTemplates(t -> org.l2jmobius.gameserver.data.xml.LevelUpCrystalData.getInstance().getNpcSoulInfo(t.getId()) != null))
			{
				final int id = template.getId();
				final Consumer<OnAttackableKill> kill = event -> _handoff.crystalKill(event.getAttacker(), id);
				_crystalKillListeners.add(template.addListener(new ConsumerEventListener(template, EventType.ON_ATTACKABLE_KILL, kill, this)));
			}
		}
	}

	private void dropCrystalKillListenersLocked()
	{
		_crystalKillListeners.forEach(listener -> listener.getContainer().removeListener(listener));
		_crystalKillListeners.clear();
	}

	private void dropQuestKillListeners()
	{
		synchronized (_crystalKillListeners)
		{
			dropCrystalKillListenersLocked(); // dropped with the quest listeners: at a reload and at stop
		}
		_questKillListeners.forEach(listener -> listener.getContainer().removeListener(listener));
		_questKillListeners.clear();
	}

	/**
	 * Called by the server's shutdown before players are saved and the database is closed (FPC-402). The resolver has a thread of its own, which the
	 * server's thread pools do not stop, so a tick still running would go on writing bot rows after the connection pool closed and those saves were
	 * lost. In order: every resolver task that starts from now returns at once and the tick in progress stops after the bot it is on; one last
	 * snapshot (clock, market, stock, clans) is saved on the resolver thread; the resolver is stopped and its end awaited; then the hot/cold handoff is
	 * quiesced (no new activation, the game-thread work it dispatched finished) and every hot bot's progress is written to its row. The characters
	 * themselves are saved by the shutdown right after this, as before.
	 */
	public void closeForShutdown()
	{
		_lifecycle.closeForShutdown();
	}

	/**
	 * Stops the resolver executor. Reserved for a future hot-unload path; V1 applies enable and disable on restart.
	 */
	public void stop()
	{
		_lifecycle.stop();
	}

	private void seed(long now)
	{
		// Grow toward the target in waves, like new players arriving: BirthBatch bots now (more for a large population
		// when BirthSpreadHours is set, so all arrive within that time), the next wave after BirthIntervalMinutes. Every bot starts
		// at level 1, so the waves spread the population's levels out over time.
		// New bots take the starting classes the population has least of and a random name no character uses.
		final int wanted = Math.max(0, _populationTarget);
		// Custom bots take the place of random bots: random newborns fill only the room the switched-on designs leave.
		final int randomPresent = (int) _bots.stream().filter(present -> !fixedBot(present) && (customBots().ofBot(present.getId()) == null)).count();
		final int missing = Math.min(wanted - _bots.size(), customPlan().randomRoom() - randomPresent);
		final boolean needMerchant = (_merchant != null) && (wanted > 0) && _bots.stream().noneMatch(present -> ShotCrafting.MERCHANT.equalsIgnoreCase(present.getName()));
		final boolean needOwner = (wanted > 0) && ColdSeedPlan.namedBots() && _bots.stream().noneMatch(present -> ColdSeedPlan.OWNER.equalsIgnoreCase(present.getName()));
		final boolean needFriend = (wanted > 0) && ColdSeedPlan.namedBots() && _bots.stream().noneMatch(present -> ColdSeedPlan.FRIEND.equalsIgnoreCase(present.getName()));
		final boolean needZion = (wanted > 0) && ColdSeedPlan.namedBots() && _bots.stream().noneMatch(present -> ColdSeedPlan.ZION.equalsIgnoreCase(present.getName()));
		if ((missing <= 0) && !needMerchant && !needOwner && !needFriend && !needZion)
		{
			endPhase();
			return;
		}
		// ArrivalMode Natural (FPC-697): this tick's arrivals are rolled from the arrival rate, alone or in groups of friends; Fixed: one BirthBatch wave.
		final boolean natural = LivingArrivals.settings().natural();
		final List<Integer> arrivals = ((missing <= 0) || !natural) ? List.of() : LivingArrivals.roll(LivingArrivals.settings(), wanted, missing, arrivalOpening(now), now, arrivalStep(now), java.time.ZoneId.systemDefault(), _random);
		final int needed = (missing <= 0) ? 0 : (natural ? arrivals.stream().mapToInt(Integer::intValue).sum() : LivingPopulationConfig.birthWave(_config.birthBatch(), _config.birthIntervalMs(), _config.birthSpreadMs(), wanted, missing));
		_nextBirthAt = natural ? now : (now + _config.birthIntervalMs()); // Natural rolls again every tick
		if ((needed <= 0) && !needMerchant && !needOwner && !needFriend && !needZion)
		{
			return; // nobody arrived this tick
		}
		final Set<String> existing = new HashSet<>();
		final Map<Integer, Integer> classes = new HashMap<>();
		for (ColdBot present : _bots)
		{
			existing.add(present.getName().toLowerCase());
			classes.merge(startingClassOf(present.getClassId()), 1, Integer::sum);
		}
		customBots().designs().forEach(design -> existing.add(design.name().toLowerCase())); // a random newborn never takes a custom bot design's name
		// A phase snapshot only for a population that began empty in this run: never a bot that already exists.
		_phaseBorn |= _bots.isEmpty();
		if (_phaseBorn && !_phaseLoaded)
		{
			_phasePlan = _phaseFile.isEmpty() ? null : PhaseSnapshots.load(_phaseFile, Math.min(_config.maxLevel(), ExperienceData.getInstance().getMaxLevel() - 1)); // once per seeding, not every wave
			_phaseLoaded = true;
		}
		final PhaseSnapshot.Plan phase = _phaseBorn ? _phasePlan : null;
		final Map<String, Integer> phaseZones = (phase == null) ? null : new HashMap<>(zoneOccupancy());
		loadUserNames();
		final Map<ColdSeedPlan.SeedSpec, Integer> groupOf = new java.util.IdentityHashMap<>(); // friends who arrive together, by group number
		final List<ColdSeedPlan.SeedSpec> specs = natural ? planArrivals(arrivals, classes, existing, groupOf) : new ArrayList<>(ColdSeedPlan.plan(needed, classes, _random, name -> nameTaken(name, existing), _raceShares));
		// Named bots in the first wave: Sateya the Merchant (a dwarf), aiSateriok (a human Fighter who becomes a Duelist), aiSonOfZion (a man, a Mystic who becomes a Bishop or an Orc Fighter who becomes a Titan) and aiTeras (a dwarf, man or woman by a coin toss, who becomes a spoiler).
		final List<ColdSeedPlan.SeedSpec> named = new ArrayList<>();
		if (needMerchant)
		{
			named.add(new ColdSeedPlan.SeedSpec("Dwarf", 53, ShotCrafting.MERCHANT));
		}
		if (needOwner)
		{
			named.add(new ColdSeedPlan.SeedSpec("Human", 0, ColdSeedPlan.OWNER));
		}
		if (needZion)
		{
			named.add(ColdSeedPlan.zion(_random));
		}
		if (needFriend)
		{
			named.add(ColdSeedPlan.teras());
		}
		for (ColdSeedPlan.SeedSpec spec : named)
		{
			if (nameTaken(spec.name(), existing))
			{
				LOGGER.warning("LivingPopulation: a character is already named " + spec.name() + ", so that bot cannot be born. Rename the character to let it be.");
			}
			else
			{
				specs.add(spec);
			}
		}

		int created = 0;
		final Map<Integer, List<ColdBot>> friends = new HashMap<>();
		for (ColdSeedPlan.SeedSpec spec : specs)
		{
			final Location start = creationPoint(spec.classId());
			final ColdBot bot = new ColdBot();
			bot.setName(spec.name());
			bot.setRace(spec.race());
			bot.setClassId(spec.classId());
			bot.setLevel(1);
			bot.setExpIntoLevel(0L);
			bot.setSp(0L);
			bot.setAdena(0L);
			bot.setRegion(spec.race());
			if (start != null)
			{
				bot.setX(start.getX());
				bot.setY(start.getY());
				bot.setZ(start.getZ());
			}
			bot.setActivity("hunting");
			bot.setPhase("cold");
			bot.setGoal("hunting");
			bot.setSoulshots(0L);
			bot.setPotions(0L);
			bot.setGearTier(0);
			bot.setRewardClaimed(false);
			bot.setCreatedAt(now);
			bot.setUpdatedAt(now);
			bot.setLastResolvedAt(now);
			bot.setNextResolveAt(now + _config.resolveIntervalMs());
			bot.setHotLock(false);
			bot.getDecisions().add(now, null, "Born a level 1 " + ClassPath.name(spec.classId()) + " at the " + spec.race() + " starting point" + ((start != null) ? (" (" + start.getX() + ", " + start.getY() + ")") : "") + ". Goal: hunt to level up");
			if (_travel)
			{
				ColdLife.adoptStartingZone(bot, _catalog);
			}
			if (_dao.insert(bot))
			{
				_bots.add(bot); // before its phase: a dwarf's class line (dwarfLine) counts the dwarves in the list
				if ((phase != null) && !ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName())) // Sateya keeps her own start: her recipes and crafting trips are level-gated
				{
					phaseSnapshot(bot, phase, phaseZones, now);
				}
				existing.add(bot.getName().toLowerCase());
				created++;
				final Integer group = groupOf.get(spec);
				if (group != null)
				{
					friends.computeIfAbsent(group, g -> new ArrayList<>()).add(bot);
				}
			}
		}
		for (List<ColdBot> group : friends.values())
		{
			befriend(group, now);
		}
		if (_bots.size() >= wanted)
		{
			endPhase(); // the first fill is done: replacements after retirements are ordinary level 1 newborns
		}
		if (created > 0)
		{
			LOGGER.info("LivingPopulation: " + created + " new bot(s) born" + (friends.isEmpty() ? "" : (" (" + friends.size() + " group(s) of friends)")) + " (total " + _bots.size() + " of " + wanted + ((_bots.size() < wanted) ? (natural ? "; more arrive at random (ArrivalMode Natural)" : ("; the next wave in " + (_config.birthIntervalMs() / 60_000L) + " min")) : "") + ").");
		}
	}

	/**
	 * ArrivalMode Natural: the world's opening, the birth of its oldest bot (saved with every bot, so a restart finds it again). An
	 * empty population that had bots before is a new world (a population reset): it opens now.
	 * @param now the sim time
	 * @return the opening (sim time)
	 */
	private long arrivalOpening(long now)
	{
		if (_bots.isEmpty())
		{
			if ((_arrivalOpening == 0L) || _arrivalHadBots)
			{
				_arrivalOpening = now;
			}
			_arrivalHadBots = false;
			return _arrivalOpening;
		}
		long oldest = Long.MAX_VALUE;
		for (ColdBot bot : _bots)
		{
			if (bot.getCreatedAt() > 0L)
			{
				oldest = Math.min(oldest, bot.getCreatedAt());
			}
		}
		if (oldest == Long.MAX_VALUE)
		{
			oldest = (_arrivalOpening > 0L) ? _arrivalOpening : now;
		}
		_arrivalOpening = ((_arrivalOpening > 0L) && !_arrivalHadBots) ? Math.min(_arrivalOpening, oldest) : oldest; // the first births of a new world come a little after its opening
		_arrivalHadBots = true;
		return _arrivalOpening;
	}

	/**
	 * ArrivalMode Natural: how much sim time this roll stands for, since the last one. At most two resolver ticks, so the time the
	 * server was off (or the population was full) brings nobody: no one joins a closed server.
	 */
	private long arrivalStep(long now)
	{
		final long tick = _config.resolveIntervalMs();
		final long step = ((_lastArrivalAt <= 0L) || (now <= _lastArrivalAt)) ? tick : Math.min(now - _lastArrivalAt, 2L * tick);
		_lastArrivalAt = now;
		return step;
	}

	/**
	 * Plans this tick's Natural arrivals: a bot alone takes the class furthest below its share as always; a group of friends takes
	 * one race (the first friend's, by the shares) so all start in the same village.
	 * @param arrivals the group sizes
	 * @param classes the bots per starting class, counted up here as bots are planned
	 * @param existing the names in use
	 * @param groupOf filled with each friend's group number
	 * @return the specs, in creation order
	 */
	private List<ColdSeedPlan.SeedSpec> planArrivals(List<Integer> arrivals, Map<Integer, Integer> classes, Set<String> existing, Map<ColdSeedPlan.SeedSpec, Integer> groupOf)
	{
		final List<ColdSeedPlan.SeedSpec> specs = new ArrayList<>();
		final Set<String> planned = new HashSet<>();
		int group = 0;
		for (int size : arrivals)
		{
			final List<ColdSeedPlan.SeedSpec> first = ColdSeedPlan.plan(1, classes, _random, name -> planned.contains(name.toLowerCase()) || nameTaken(name, existing), _raceShares);
			final List<ColdSeedPlan.SeedSpec> members = new ArrayList<>(first);
			countPlanned(first, classes, planned);
			if ((size > 1) && !first.isEmpty())
			{
				final List<ColdSeedPlan.SeedSpec> rest = ColdSeedPlan.plan(size - 1, classes, _random, name -> planned.contains(name.toLowerCase()) || nameTaken(name, existing), Map.of(first.get(0).race(), 1));
				countPlanned(rest, classes, planned);
				members.addAll(rest);
				for (ColdSeedPlan.SeedSpec member : members)
				{
					groupOf.put(member, group);
				}
				group++;
			}
			specs.addAll(members);
		}
		return specs;
	}

	private void countPlanned(List<ColdSeedPlan.SeedSpec> specs, Map<Integer, Integer> classes, Set<String> planned)
	{
		for (ColdSeedPlan.SeedSpec spec : specs)
		{
			classes.merge(startingClassOf(spec.classId()), 1, Integer::sum);
			planned.add(spec.name().toLowerCase());
		}
	}

	/**
	 * Friends who arrived together: each knows the others as a party partner (saved with the bot, read by party and clan choices) and
	 * looks for a party at once.
	 */
	private void befriend(List<ColdBot> group, long now)
	{
		if (group.size() < 2)
		{
			return;
		}
		for (ColdBot bot : group)
		{
			for (ColdBot mate : group)
			{
				if (mate != bot)
				{
					bot.getPartners().record(mate.getId(), now);
				}
			}
			bot.setWantsParty(true);
			bot.getDecisions().add(now, null, "Arrived with friends: " + group.stream().filter(m -> m != bot).map(ColdBot::getName).collect(Collectors.joining(", ")));
			_dao.update(bot);
		}
	}

	/** Ends the phase seeding: later newborns are level 1, and the file is read again only if the population ever starts empty again. */
	private void endPhase()
	{
		_phaseBorn = false;
		_phaseLoaded = false;
		_phasePlan = null;
	}

	/** Moves a newborn bot to its phase (see {@link PhaseSnapshots}) and saves it; the bot keeps its level 1 row when this fails. */
	private void phaseSnapshot(ColdBot bot, PhaseSnapshot.Plan plan, Map<String, Integer> zones, long now)
	{
		try
		{
			final PhaseSnapshot.Result result = PhaseSnapshot.assign(plan, bot.getId(), bot.getName(), bot.getClassId(), _simSeed); // SimSeed (0 when off, as before it existed)
			if (result == null)
			{
				return; // the share the file leaves out stays an ordinary level 1 newborn
			}
			final int tierStep = _config.gearTierLevelStep();
			final String bornIn = bot.getTown(); // apply ends with the bot placed out of town
			PhaseSnapshots.apply(bot, result, new PhaseSnapshots.Env(_travel ? _catalog : null, _gear, _travelConfig.skillTraining() ? this::skillTree : null, _travelConfig.supplyParams(_config), _travelConfig.spiritshotsPerKill(), tierStep, b -> shotOf(b, tierStep), zones, _travelConfig.zoneCapacity(), _quests), now);
			bookGrants(bot, result.adena(), bornIn);
			_dao.update(bot);
		}
		catch (Exception e)
		{
			PhaseSnapshots.failed(bot, e);
		}
	}

	// ---- Custom bots (designs made by a GM, the control panel or a player on the board; see CustomBots) ----
	// Locks: the store (CustomBots, its own monitor) is held only for in-memory reads and writes, never across database or file work.
	// CharacterCreate holds CharInfoTable and then asks yieldName, which reads the store: nothing may take CharInfoTable (a name check)
	// while it holds the store. The file is written under _customSaveLock alone, which only orders the writes.

	private final CustomBots _customBots = new CustomBots();
	private final Object _customSaveLock = new Object();
	private volatile boolean _customLoaded;
	/** Switched-on designs that cannot be born now (a character has the name), by id, with why: they wait without holding a slot. */
	private final Map<Integer, String> _customBlocked = new ConcurrentHashMap<>();

	/** @return the custom bot designs, read from their file the first time (the file is read outside the store's lock) */
	private CustomBots customBots()
	{
		if (!_customLoaded)
		{
			final Path file = customBotsFile();
			String text = "";
			try
			{
				if (Files.exists(file))
				{
					text = Files.readString(file, StandardCharsets.UTF_8);
				}
			}
			catch (Exception e)
			{
				// Not marked loaded: nothing is saved over the file (saveCustomBots) and the next call tries again.
				LOGGER.log(Level.WARNING, "LivingPopulation: could not read the custom bots file " + file + "; designs are not changed or saved until it can be read: " + e.getMessage(), e);
				return _customBots;
			}
			int skipped = 0;
			synchronized (_customBots)
			{
				if (!_customLoaded)
				{
					skipped = _customBots.decode(text);
					ClassPath.setCustomPath(_customBots::finalClassOf); // a custom bot's class changes follow its design's path, cold and hot
					ColdLife.setHomeTowns(_customBots::homeOf); // and its town visits go home when it can afford the way, cold and hot
					_customLoaded = true;
				}
			}
			if (skipped > 0)
			{
				final Path bad = file.resolveSibling(file.getFileName() + ".bad");
				try
				{
					Files.copy(file, bad, java.nio.file.StandardCopyOption.REPLACE_EXISTING); // the next save drops the lines it could not read: keep them
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: could not keep a copy of " + file + ": " + e.getMessage(), e);
				}
				LOGGER.warning("LivingPopulation: " + skipped + " line(s) of " + file + " could not be read and were skipped; the file as it was is kept as " + bad + ".");
			}
		}
		return _customBots;
	}

	/** @return the file the designs are kept in, next to the snapshot file (game/log/ by default) */
	private Path customBotsFile()
	{
		return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-custombots.txt");
	}

	/** Writes the designs through a temporary file. Holds only the save lock (the store's lock just while the text is made). */
	private void saveCustomBots()
	{
		if (!_customLoaded)
		{
			LOGGER.warning("LivingPopulation: the custom bots file was not read, so it is not saved over.");
			return;
		}
		synchronized (_customSaveLock)
		{
			final Path file = customBotsFile();
			try
			{
				if (file.getParent() != null)
				{
					Files.createDirectories(file.getParent());
				}
				final Path temp = file.resolveSibling(file.getFileName() + ".tmp");
				Files.writeString(temp, _customBots.encode(), StandardCharsets.UTF_8);
				Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not save the custom bots file " + file + ": " + e.getMessage(), e);
			}
		}
	}

	/** @return whether a bot is one of the server's own named bots (the Merchant and, with NamedBots on, the three named bots) */
	private static boolean fixedBot(ColdBot bot)
	{
		final String name = bot.getName();
		return ShotCrafting.MERCHANT.equalsIgnoreCase(name) || ColdSeedPlan.is(ColdSeedPlan.OWNER, name) || ColdSeedPlan.is(ColdSeedPlan.ZION, name) || ColdSeedPlan.is(ColdSeedPlan.FRIEND, name);
	}

	/** @return the slot plan of the custom bots now (no side effects) */
	private CustomBots.Plan customPlan()
	{
		final List<CustomBots.Design> designs = customBots().designs();
		final Set<Long> designBots = new HashSet<>();
		designs.forEach(design -> designBots.add(design.botId()));
		final Set<Long> alive = new HashSet<>();
		int fixed = 0;
		int random = 0;
		for (ColdBot bot : _bots)
		{
			alive.add(bot.getId());
			if (designBots.contains(bot.getId()))
			{
				continue;
			}
			if (fixedBot(bot))
			{
				fixed++;
			}
			else
			{
				random++;
			}
		}
		return CustomBots.plan(designs, alive, Math.max(0, _populationTarget), fixed, random, Set.copyOf(_customBlocked.keySet()));
	}

	/** @return whether a bot is cold now: not live, not on its way in or out (the handoff's lock), no character of it in the world */
	private boolean customCold(ColdBot bot)
	{
		return !_handoff.isHot(bot.getId()) && !bot.isHotLock() && !PhantomManager.getInstance().livingPopulationPhantoms().containsKey(bot.getId());
	}

	/**
	 * Every resolver tick (not during a population reset): the bots of switched-off designs are removed, random bots are removed to make
	 * room for switched-on designs, designs are born into free slots, and edits made after birth (name, look, playstyle, home town) reach
	 * their bots once they are cold.
	 */
	private void customTick(long now)
	{
		final CustomBots store = customBots();
		if (!_customLoaded || store.designs().isEmpty())
		{
			return;
		}
		boolean changed = adoptCustomBots(now);
		recheckBlocked();
		final CustomBots.Plan plan = customPlan();
		for (long id : plan.removals())
		{
			final ColdBot bot = botById(id);
			if ((bot != null) && _removals.add(id))
			{
				bot.getDecisions().add(now, null, "Marked for removal: its custom bot design was switched off or deleted");
			}
		}
		evictForCustom(plan.evict(), now);
		for (CustomBots.Design design : plan.births())
		{
			changed |= bornCustom(design, now);
		}
		for (CustomBots.Design design : store.designs())
		{
			final ColdBot bot = (design.botId() == 0L) ? null : botById(design.botId());
			final boolean cold = (bot != null) && customCold(bot);
			switch (CustomBots.step(design, bot != null, cold))
			{
				case DROP:
				{
					changed |= store.removeSame(design); // its bot is gone: the deleted design's marker goes
					_customBlocked.remove(design.id());
					break;
				}
				case FORGET:
				{
					final long gone = design.botId();
					store.update(design.id(), d -> (!d.enabled() && (d.botId() == gone)) ? d.withBot(0L).withPending(false).withRehome(false) : d); // unborn again: race, sex and class free to edit
					changed = true;
					break;
				}
				case EDIT:
				{
					if (applyCustomEdit(design, bot, now))
					{
						store.update(design.id(), d -> ((d.botId() == design.botId()) && !CustomBots.changesBot(d, design)) ? d.withPending(false) : d); // an edit made meanwhile stays pending
						changed = true;
					}
					break;
				}
				default:
				{
					break;
				}
			}
			if (CustomBots.movesHome(design, bot != null, cold) && moveHome(design, bot, now))
			{
				store.update(design.id(), d -> ((d.botId() == design.botId()) && d.town().equals(design.town())) ? d.withRehome(false) : d); // a newer home town edit still waits
				changed = true;
			}
		}
		if (changed)
		{
			saveCustomBots();
		}
	}

	/**
	 * A design that lost track of its bot (the server stopped after the bot was born and before the file was saved) takes back the bot
	 * of its name, race and base class that no other design has. A bot that does not match is left alone and the design waits.
	 * @return whether a design took its bot back
	 */
	private boolean adoptCustomBots(long now)
	{
		final CustomBots store = customBots();
		final Set<Long> owned = new HashSet<>();
		store.designs().forEach(design -> owned.add(design.botId()));
		boolean changed = false;
		for (CustomBots.Design design : store.designs())
		{
			if (design.deleted() || ((design.botId() != 0L) && (botById(design.botId()) != null)))
			{
				continue;
			}
			final ColdBot bot = botNamed(design.name());
			if ((bot == null) || owned.contains(bot.getId()) || !design.race().equals(bot.getRace()) || (CustomBots.rootOf(bot.getClassId()) != design.baseClass()))
			{
				continue;
			}
			final long id = bot.getId();
			store.update(design.id(), d -> d.equals(design) ? d.withBot(id) : d);
			owned.add(id);
			bot.getDecisions().add(now, null, "Belongs to the custom bot design " + design.name() + " again");
			LOGGER.info("LivingPopulation: custom bot design " + design.name() + " takes back its bot (id " + id + ").");
			changed = true;
		}
		return changed;
	}

	/** A design that could not be born because a character had its name is tried again once the name is free (or the design changed). */
	private void recheckBlocked()
	{
		for (Integer id : List.copyOf(_customBlocked.keySet()))
		{
			final CustomBots.Design design = customBots().byId(id);
			if ((design == null) || !design.enabled() || design.deleted() || ((design.botId() != 0L) && (botById(design.botId()) != null)) || !customNameHeld(design.name()))
			{
				_customBlocked.remove(id);
			}
		}
	}

	/** @return whether a character or a living bot has this name now (a design waiting for its birth cannot take it) */
	private boolean customNameHeld(String name)
	{
		return (botNamed(name) != null) || CharInfoTable.getInstance().doesCharNameExist(name);
	}

	/** Removes random bots so the switched-on designs fit in the population size: the lowest level first, cold ones outside clans and raids. */
	private void evictForCustom(int wanted, long now)
	{
		final Set<Long> designBots = new HashSet<>();
		customBots().designs().forEach(design -> designBots.add(design.botId()));
		final List<ColdBot> random = new ArrayList<>();
		int marked = 0;
		for (ColdBot bot : _bots)
		{
			if (designBots.contains(bot.getId()) || fixedBot(bot))
			{
				continue;
			}
			if (_removals.contains(bot.getId()))
			{
				marked++; // already on its way out
			}
			else if (!_handoff.isHot(bot.getId()) && !bot.isHotLock() && (bot.getClanId() == 0L) && !ColdLife.RAIDING.equals(bot.getActivity()))
			{
				random.add(bot);
			}
		}
		random.sort(java.util.Comparator.comparingInt(ColdBot::getLevel).thenComparing(java.util.Comparator.comparingLong(ColdBot::getId).reversed()));
		for (int i = 0; (i < (wanted - marked)) && (i < random.size()); i++)
		{
			final ColdBot bot = random.get(i);
			_removals.add(bot.getId());
			bot.getDecisions().add(now, null, "Marked for removal: its place goes to a custom bot");
			LOGGER.info("LivingPopulation: random bot " + bot.getName() + " (level " + bot.getLevel() + ") makes room for a custom bot.");
		}
	}

	/** @return the highest level a bot may have now (the module's MaxLevel and the server's experience table) */
	private int customMaxLevel()
	{
		return Math.min(_config.maxLevel(), ExperienceData.getInstance().getMaxLevel() - 1);
	}

	/** Gives birth to a design's bot: its race, base class, name, look (on its character when it first goes hot) and home town; above level 1 it is phased to its starting level. */
	private boolean bornCustom(CustomBots.Design planned, long now)
	{
		final CustomBots store = customBots();
		final CustomBots.Design design = store.byId(planned.id()); // as it is now: a GM or the board may have changed it since the plan
		if ((design == null) || !design.enabled() || design.deleted() || ((design.botId() != 0L) && (botById(design.botId()) != null)))
		{
			return false;
		}
		if (customNameHeld(design.name()))
		{
			_customBlocked.put(design.id(), "a character has the name " + design.name() + "; rename the design"); // it waits without its slot: the next design in line is born instead
			store.log(design.name() + " cannot be born: a character has the name. Rename the design.");
			return false;
		}
		final int baseClass = design.baseClass();
		final ZoneCatalog.Town town = (design.town().isEmpty() || (_catalog == null)) ? null : _catalog.town(design.town());
		final Location start = (town != null) ? new Location(town.arrival().x(), town.arrival().y(), town.arrival().z()) : creationPoint(baseClass);
		final ColdBot bot = new ColdBot();
		bot.setName(design.name());
		bot.setRace(design.race());
		bot.setClassId(baseClass);
		bot.setLevel(1);
		bot.setExpIntoLevel(0L);
		bot.setSp(0L);
		bot.setAdena(0L);
		bot.setRegion(design.race());
		if (start != null)
		{
			bot.setX(start.getX());
			bot.setY(start.getY());
			bot.setZ(start.getZ());
		}
		bot.setActivity("hunting");
		bot.setPhase("cold");
		bot.setGoal("hunting");
		bot.setSoulshots(0L);
		bot.setPotions(0L);
		bot.setGearTier(0);
		bot.setRewardClaimed(false);
		bot.setCreatedAt(now);
		bot.setUpdatedAt(now);
		bot.setLastResolvedAt(now);
		bot.setNextResolveAt(now + _config.resolveIntervalMs());
		bot.setHotLock(false);
		bot.getDecisions().add(now, null, "Born a level 1 " + ClassPath.name(baseClass) + " (custom bot, path to " + ClassPath.name(design.classId()) + ") " + ((town != null) ? ("in " + town.name()) : ("at the " + design.race() + " starting point")) + ". Goal: hunt to level up");
		final PhaseSnapshot.Result result = CustomBots.startOf(design, customMaxLevel(), _customStartAdena);
		if (_travel && (result == null) && (town != null))
		{
			// A level 1 bot born in a home town arrives there and picks its first zone from that town after its errands, as after a home
			// town move (moveHome); its race's newbie grounds would be a walk across the map from the town.
			bot.setTown(town.name());
			bot.setActivity(ColdLife.TO_TOWN);
			bot.setLeg(TravelLeg.stay(ColdLife.point(bot), now, 0L));
		}
		else if (_travel && (result == null))
		{
			ColdLife.adoptStartingZone(bot, _catalog);
		}
		if (!_dao.insert(bot))
		{
			store.log(design.name() + " could not be born (the bot table refused the row).");
			return false;
		}
		bot.setTraits(new BotTraits(bot.getTraits().sociability(), bot.getTraits().ambition(), bot.getTraits().loyalty(), bot.getTraits().aggression(), design.greed()));
		final long botId = bot.getId();
		store.update(design.id(), d -> (d.botId() == design.botId()) ? d.withBot(botId).withPending(false).withRehome(false) : d); // before its start: its class path is the design's from here
		_customBlocked.remove(design.id());
		_bots.add(bot);
		if (result != null)
		{
			try
			{
				final int tierStep = _config.gearTierLevelStep();
				final String bornIn = design.town().isEmpty() ? bot.getTown() : design.town(); // apply ends with the bot placed out of town
				PhaseSnapshots.apply(bot, result, new PhaseSnapshots.Env(_travel ? _catalog : null, _gear, _travelConfig.skillTraining() ? this::skillTree : null, _travelConfig.supplyParams(_config), _travelConfig.spiritshotsPerKill(), tierStep, b -> shotOf(b, tierStep), new HashMap<>(zoneOccupancy()), _travelConfig.zoneCapacity(), _quests), now);
				bookGrants(bot, result.adena(), bornIn);
			}
			catch (Exception e)
			{
				PhaseSnapshots.failed(bot, e); // it stays the level 1 row it was born as
				if (_travel)
				{
					ColdLife.adoptStartingZone(bot, _catalog);
				}
			}
		}
		_dao.update(bot);
		store.log(design.name() + " was born" + ((bot.getLevel() > 1) ? (" at level " + bot.getLevel() + " as a " + ClassPath.name(bot.getClassId())) : "") + ".");
		LOGGER.info("LivingPopulation: custom bot " + design.name() + " born (level " + bot.getLevel() + ", " + ClassPath.name(bot.getClassId()) + ").");
		return true;
	}

	/**
	 * Books what admin tools gave a newborn bot (a phase snapshot or a custom bot's starting level) in the economy ledger: the adena as
	 * {@code ADMIN_GRANTS}, and its gear, shots, arrows, potions and Scrolls of Escape as {@code ADMIN_ITEMS} at the Market view's value
	 * (half the reference price, what an NPC vendor pays), as the give-items tool books its gifts.
	 */
	private void bookGrants(ColdBot bot, long adena, String town)
	{
		final EconomyLedger ledger = EconomyLedger.get();
		ledger.money(EconomyLedger.Flow.ADMIN_GRANTS, bot, town, adena);
		final Map<Integer, Long> items = new HashMap<>();
		ColdLife.gearOf(bot).values().forEach(itemId -> items.merge(itemId, 1L, Long::sum));
		items.merge(bot.getShotItem(), bot.getSoulshots(), Long::sum);
		items.merge(bot.getArrowItem(), bot.getArrows(), Long::sum);
		items.merge(LivingSupplies.SCROLL_OF_ESCAPE, bot.getEscapes(), Long::sum);
		final long[] potions = bot.getPotionKinds();
		for (int i = 0; i < potions.length; i++)
		{
			items.merge(LivingSupplies.POTION_IDS[i], potions[i], Long::sum);
		}
		items.forEach((itemId, count) ->
		{
			final ItemTemplate item = (itemId <= 0) ? null : ItemData.getInstance().getTemplate(itemId);
			if ((item != null) && (count > 0))
			{
				ledger.move(EconomyLedger.Move.ADMIN_ITEMS, town, itemId, count, Math.max(0L, item.getReferencePrice() / 2L) * count);
			}
		});
	}

	/**
	 * Applies a design's edit (name, look, playstyle) to its cold bot. Runs on the resolver thread, where the handoff also makes bots live,
	 * so the bot stays cold meanwhile; the database work runs outside the bot's lock.
	 * @return true when applied (false: it waits for a later tick)
	 */
	private boolean applyCustomEdit(CustomBots.Design design, ColdBot bot, long now)
	{
		synchronized (bot)
		{
			if (bot.isHotLock())
			{
				return false;
			}
		}
		final String old = bot.getName();
		if (!old.equals(design.name()))
		{
			if (!old.equalsIgnoreCase(design.name()) && customNameHeld(design.name()))
			{
				// A player (or a bot) took the new name while the edit waited: the design keeps the bot's name.
				customBots().update(design.id(), d -> d.name().equals(design.name()) ? d.withName(old) : d);
				customBots().log(design.name() + " was taken before " + old + " could be renamed; the design keeps the name " + old + ".");
				return false;
			}
			if (!_dao.rename(bot, design.name()))
			{
				return false;
			}
			if (bot.getCharId() > 0)
			{
				CharInfoTable.getInstance().removeName((int) bot.getCharId()); // the cache reloads the new name on demand
			}
			synchronized (bot)
			{
				bot.setName(design.name());
				bot.getDecisions().add(now, null, "Renamed from " + old + " to " + design.name() + " (custom bot design)");
			}
		}
		if ((bot.getCharId() > 0) && !_dao.setLook(bot.getCharId(), design.face(), design.hairStyle(), design.hairColor()))
		{
			return false;
		}
		synchronized (bot)
		{
			final BotTraits traits = bot.getTraits();
			bot.setTraits(new BotTraits(traits.sociability(), traits.ambition(), traits.loyalty(), traits.aggression(), design.greed()));
		}
		_dao.update(bot);
		return true;
	}

	/**
	 * A home town edit after birth: the cold bot goes there the gatekeeper's way, at no cost, does its errands and picks its next zone
	 * from there, as after any town visit. It leaves only from a solo hunt or a rest (never a raid, siege, party, quest walk or trip). A
	 * live bot keeps the move waiting until it is cold again, so it happens cold and the bot comes back live in its new town.
	 * @return true when the move is handed to the bot or there is nothing to move to; false while it waits
	 */
	private boolean moveHome(CustomBots.Design design, ColdBot bot, long now)
	{
		if (!_travel || (_catalog == null))
		{
			return true; // no towns to move between (Travel off)
		}
		final Location village = design.town().isEmpty() ? creationPoint(design.baseClass()) : null;
		final ZoneCatalog.Town town = design.town().isEmpty() ? ((village == null) ? null : _catalog.nearestTown(new ZoneCatalog.Point(village.getX(), village.getY(), village.getZ()))) : _catalog.town(design.town());
		if (town == null)
		{
			customBots().log(design.name() + " has no town " + (design.town().isEmpty() ? "near its race's starting point" : design.town()) + " to move to.");
			return true;
		}
		synchronized (bot)
		{
			if (bot.isHotLock() || (bot.getParty() != 0L) || !(ColdLife.HUNTING.equals(bot.getActivity()) || ColdLife.RESTING.equals(bot.getActivity())))
			{
				return false;
			}
			bot.setTown(town.name());
			bot.setActivity(ColdLife.TO_TOWN);
			bot.setLeg(TravelLeg.stay(ColdLife.point(bot), now, _travelConfig.travelParams().escapeCastMs())); // arrives at the town's arrival point (ColdLife.arriveInTown)
			bot.getDecisions().add(now, null, "Moves to its new home town " + town.name() + " (custom bot design)");
		}
		_dao.update(bot);
		return true;
	}

	/**
	 * The look a custom bot's character is made with when it first goes live (or a clan needs its character).
	 * @param name the bot's name
	 * @return {female (1/0), face, hair style, hair color}, or null for a bot that is not a custom one
	 */
	public int[] customLook(String name)
	{
		final ColdBot bot = (name == null) ? null : botNamed(name);
		final CustomBots.Design design = (bot == null) ? null : customBots().ofBot(bot.getId());
		return (design == null) ? null : new int[]
		{
			design.female() ? 1 : 0,
			design.face(),
			design.hairStyle(),
			design.hairColor()
		};
	}

	/**
	 * Makes, edits, switches or deletes a design, or lists them. The GM command, the control panel's requests and the Community Board all
	 * come here, so the same rules hold for each.
	 * @param account the board player's account, or {@link CustomBots#ADMIN} for a GM and the control panel (who may touch every design and have no limit)
	 * @param action create, edit, on, off, delete or list
	 * @param name the design's name (edit, on, off, delete)
	 * @param values the design's fields for create and edit ({@link CustomBots#fromArgs} keys)
	 * @param limit the most designs one board account may have, or below 0 for no limit
	 * @return the answer in plain words
	 */
	public String customAction(String account, String action, String name, Map<String, String> values, int limit)
	{
		final String answer = customActionOf(account, action, name, values, limit);
		if (!"list".equals(action))
		{
			// Failures too, so the control panel shows why a request was refused; named, so a line of an import says which bot it is about (FPC-749).
			final String who = (name != null) ? name : ((values == null) ? null : values.get("name"));
			customBots().log(((who == null) || who.isEmpty() || answer.contains(who)) ? answer : (who + ": " + answer));
		}
		return answer;
	}

	private String customActionOf(String account, String action, String name, Map<String, String> values, int limit)
	{
		final CustomBots store = customBots();
		if (!_customLoaded)
		{
			return "The custom bots file could not be read (see the server log); nothing was changed.";
		}
		final boolean admin = CustomBots.ADMIN.equals(account);
		final long now = LivingClock.now();
		final CustomBots.Design found = (name == null) ? null : store.named(name);
		final CustomBots.Design old = ((found == null) || found.deleted()) ? null : found; // a deleted design waiting for its bot to go is gone for every action
		if ((old != null) && !admin && !old.account().equalsIgnoreCase(account))
		{
			return "That design is not yours.";
		}
		final String answer;
		switch (action)
		{
			case "list":
			{
				final StringBuilder sb = new StringBuilder();
				for (CustomBots.Design design : store.designs())
				{
					if (!design.deleted() && (admin || design.account().equalsIgnoreCase(account)))
					{
						sb.append(design.name()).append(": ").append(design.race()).append(design.female() ? " female " : " male ").append(ClassPath.name(design.classId())).append(", start level ").append(design.startLevel()).append(", ").append(design.enabled() ? "on" : "off").append((design.botId() != 0L) ? ", born" : "").append(design.pending() ? ", edit waiting" : "").append(design.rehome() ? ", moving home" : "").append('\n');
					}
				}
				return (sb.length() == 0) ? "No custom bots yet." : sb.toString().trim();
			}
			case "create":
			case "edit":
			{
				final boolean edit = "edit".equals(action);
				if (edit && (old == null))
				{
					return "No design named " + name + ".";
				}
				if (!edit && !admin && (limit >= 0) && (store.countOf(account) >= limit))
				{
					return "You already have " + limit + " custom bot design(s), the most an account may have.";
				}
				final CustomBots.Design made;
				try
				{
					made = CustomBots.fromArgs(values, edit ? old : null, edit ? 0 : store.nextId(), account);
				}
				catch (IllegalArgumentException e)
				{
					return e.getMessage();
				}
				// The name checks read the database: outside the store's lock (see the lock note above).
				final String error = CustomBots.validate(made, edit ? old : null, this::customNameTaken, LivingPopulationManager::customNameRefused, town -> (_catalog != null) && (_catalog.town(town) != null), customMaxLevel());
				if (error != null)
				{
					return error;
				}
				final boolean waits = edit && CustomBots.changesBot(old, made);
				final boolean moves = edit && (old.botId() != 0L) && !old.town().equals(made.town());
				final CustomBots.Design design = made.withPending(made.pending() || waits).withRehome(made.rehome() || moves);
				synchronized (store)
				{
					if (edit && !old.equals(store.byId(old.id())))
					{
						return old.name() + " was changed meanwhile (by another GM, the board or its bot's birth). Look at it again and repeat the edit.";
					}
					final CustomBots.Design other = store.named(design.name());
					if ((other != null) && (other.id() != design.id()))
					{
						return "The name " + design.name() + " is already taken.";
					}
					if (!edit && !admin && (limit >= 0) && (store.countOf(account) >= limit))
					{
						return "You already have " + limit + " custom bot design(s), the most an account may have.";
					}
					store.put(design);
				}
				if (edit)
				{
					_customBlocked.remove(design.id()); // a new name is tried again at once
				}
				answer = !edit ? ("Design " + design.name() + " saved, switched off: switch it on to have it born.") : ("Design " + design.name() + " saved." + (waits ? " The bot takes the change the next time it is cold." : "") + (moves ? " The bot moves to its new home town the next time it is cold and between fights." : "") + (((old.botId() != 0L) && (old.startLevel() != design.startLevel())) ? " The starting level only counts at birth: the bot that lives keeps its level." : ""));
				break;
			}
			case "on":
			case "off":
			{
				if (old == null)
				{
					return "No design named " + name + ".";
				}
				final boolean on = "on".equals(action);
				synchronized (store)
				{
					final CustomBots.Design current = store.byId(old.id());
					if ((current == null) || current.deleted())
					{
						return "No design named " + name + ".";
					}
					if (current.enabled() == on)
					{
						return current.name() + " is already " + action + ".";
					}
					final boolean lives = (current.botId() != 0L) && (botById(current.botId()) != null);
					store.put(on ? CustomBots.switchedOn(current, lives, now) : current.withEnabled(false, now));
					if (on && lives)
					{
						_removals.remove(current.botId()); // switched back on before its bot was gone: it keeps that bot
					}
					answer = on ? (current.name() + " switched on: " + (lives ? "it keeps its bot." : ("it is born as a new level " + current.startLevel() + " bot when a slot is free."))) : (current.name() + " switched off: its bot, if it lives, is removed.");
				}
				_customBlocked.remove(old.id());
				break;
			}
			case "delete":
			{
				if (old == null)
				{
					return "No design named " + name + ".";
				}
				final ColdBot bot;
				synchronized (store)
				{
					final CustomBots.Design current = store.byId(old.id());
					if ((current == null) || current.deleted())
					{
						return "No design named " + name + ".";
					}
					bot = (current.botId() == 0L) ? null : botById(current.botId());
					final CustomBots.Design marker = CustomBots.deletedOf(current, bot != null);
					if (marker == null)
					{
						store.remove(current.id());
					}
					else
					{
						store.put(marker); // kept until its bot is gone, so a restart in between still removes the bot
					}
					answer = "Design " + current.name() + " deleted" + ((bot != null) ? "; its bot is removed." : ".");
				}
				if ((bot != null) && _removals.add(bot.getId()))
				{
					bot.getDecisions().add(now, null, "Marked for removal: its custom bot design was deleted");
				}
				_customBlocked.remove(old.id());
				break;
			}
			default:
			{
				return "Unknown custom bot action " + action + ". Use create, edit, list, on, off or delete.";
			}
		}
		saveCustomBots();
		return answer;
	}

	/** @return the towns a custom bot design may have as its home town (none while travel data is not loaded) */
	public List<String> customTowns()
	{
		final List<String> towns = new ArrayList<>();
		if (_catalog != null)
		{
			_catalog.towns().forEach(town -> towns.add(town.name()));
		}
		return towns;
	}

	/** @return the designs (a copy, without deleted ones waiting for their bot to go), for the Community Board */
	public List<CustomBots.Design> customDesigns()
	{
		return customBots().designs().stream().filter(design -> !design.deleted()).toList();
	}

	/** @return whether a character, a bot or a custom bot design already has this name (any case) */
	private boolean customNameTaken(String name)
	{
		return (customBots().named(name) != null) || customNameHeld(name);
	}

	/** The names file's names the server refused, as last logged (so the same refusal is logged once). */
	private volatile String _refusedUserNames = "";

	/** Hands the planner the names file's names that a player could take as a character name (LivingLists, names.txt). */
	private void loadUserNames()
	{
		final List<String> usable = new ArrayList<>();
		final List<String> refused = new ArrayList<>();
		for (String name : LivingLists.names().entries())
		{
			(LivingLists.nameShape(name) && !customNameRefused(name) ? usable : refused).add(name);
		}
		ColdSeedPlan.setUserNames(usable);
		final String text = String.join(", ", refused);
		if (!text.equals(_refusedUserNames))
		{
			_refusedUserNames = text;
			if (!refused.isEmpty())
			{
				LOGGER.info("LivingPopulation: names.txt names the character name rules refuse (skipped): " + text);
			}
		}
	}

	/** @return whether the server's character name rules refuse the name, as CharacterCreate checks them for a player */
	private static boolean customNameRefused(String name)
	{
		return CustomBots.refusedName(name, PlayerConfig.FORBIDDEN_NAMES, ServerConfig.CHARNAME_TEMPLATE_PATTERN, candidate -> FakePlayerData.getInstance().getProperName(candidate) != null);
	}

	/** One request from the control panel's Custom bots page, by the same rules as the GM command. */
	private void customRequest(Map<?, ?> op)
	{
		final String action = String.valueOf(op.get("op"));
		final String name = (op.get("name") == null) ? null : String.valueOf(op.get("name"));
		final Map<String, String> values = new HashMap<>();
		if (op.get("design") instanceof Map<?, ?> design)
		{
			design.forEach((key, value) ->
			{
				if (value != null)
				{
					values.put(String.valueOf(key).toLowerCase(java.util.Locale.ROOT), (value instanceof Number number) ? String.valueOf(number.longValue()) : String.valueOf(value));
				}
			});
		}
		final String answer = customAction(CustomBots.ADMIN, "save".equals(action) ? ((name == null) ? "create" : "edit") : action, name, values, -1);
		LOGGER.info("LivingPopulation: custom bots (control panel): " + answer);
	}

	/** @return the designs as JSON for the snapshot (the control panel's Custom bots page) */
	private String customBotsJson()
	{
		final Set<Long> alive = new HashSet<>();
		_bots.forEach(bot -> alive.add(bot.getId()));
		final Map<Integer, String> waiting = new HashMap<>();
		customPlan().waiting().forEach(design -> waiting.put(design.id(), _customBlocked.getOrDefault(design.id(), "")));
		return customBots().statusJson(alive::contains, _removals::contains, waiting, customTowns());
	}

	/**
	 * @return the starting class a class descends from (itself for a starting class)
	 */
	private static int startingClassOf(int classId)
	{
		final PlayerClass playerClass = PlayerClass.getPlayerClass(classId);
		return ((playerClass == null) || (playerClass.getRootClass() == null)) ? classId : playerClass.getRootClass().getId();
	}

	/**
	 * @param name a candidate name
	 * @param bots the lower-case names of the bots
	 * @return whether a bot or any character already has it
	 */
	private static boolean nameTaken(String name, Set<String> bots)
	{
		return bots.contains(name.toLowerCase()) || CharInfoTable.getInstance().doesCharNameExist(name);
	}

	/**
	 * Renames the bots that still carry a numbered placeholder name (Human000 and so on), their characters too. A bot
	 * whose character is still tracked live (left over from a run in this server) keeps its name until a later start.
	 */
	private void renamePlaceholders(List<ColdBot> bots)
	{
		// shortcut: a placeholder renamed at start loses its name in a festival party's saved member list (the bonus is paid by name), upgrade by renaming the entry; real names are never renamed and festivals start after this.
		final Set<String> names = new HashSet<>();
		for (ColdBot bot : bots)
		{
			names.add(bot.getName().toLowerCase());
		}
		final Set<Long> live = PhantomManager.getInstance().livingPopulationPhantoms().keySet();
		loadUserNames();
		int renamed = 0;
		for (ColdBot bot : bots)
		{
			if (!ColdSeedPlan.placeholder(bot.getName()) || live.contains(bot.getId()))
			{
				continue;
			}
			final String old = bot.getName();
			final String name = ColdSeedPlan.botName(_random, candidate -> nameTaken(candidate, names));
			if (!_dao.rename(bot, name))
			{
				continue;
			}
			names.add(name.toLowerCase());
			if (bot.getCharId() > 0)
			{
				CharInfoTable.getInstance().removeName((int) bot.getCharId()); // the cache reloads the new name on demand
			}
			bot.setName(name);
			bot.getDecisions().add(LivingClock.now(), null, "Renamed from " + old + " to " + name);
			_dao.update(bot);
			renamed++;
		}
		if (renamed > 0)
		{
			LOGGER.info("LivingPopulation: gave " + renamed + " bot(s) a real name in place of their numbered one.");
		}
	}

	private Location creationPoint(int classId)
	{
		try
		{
			final PlayerTemplate template = PlayerTemplateData.getInstance().getTemplate(classId);
			if (template != null)
			{
				return template.getCreationPoint();
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: no creation point for class " + classId + ": " + e.getMessage(), e);
		}
		return null;
	}

	/**
	 * The GM command's speed change. Raising it above 1 is refused while bots are live: above speed 1 nothing cools them.
	 * @param speed the wanted speed
	 * @return the answer for the GM
	 */
	public String setSimSpeed(int speed)
	{
		final int hot = _handoff.hotCount();
		if ((speed > 1) && (LivingClock.speed() == 1) && (hot > 0))
		{
			return hot + " bot(s) are live (hot). Move away so they cool back to cold, then try again. Speed stays 1x.";
		}
		final int now = LivingClock.setSpeed(speed);
		_dao.flush(); // rows held back at the old speed are written now
		saveClock();
		return "Cold simulation speed: " + now + "x" + ((now > 1) ? " (bots do not go hot; it starts with the next resolver tick)." : ".");
	}

	/** Real time and sim time at the start of the current achieved-speed window (resolver thread). */
	private long _speedWindowAt;
	private long _speedWindowSim;
	private int _speedWindowSpeed;
	private static final long SPEED_LOG_MS = 60_000L;

	/** Schedules the next tick on the executor this loop was started on (never one a later start made). */
	private void scheduleResolve(ScheduledExecutorService executor, long delayMs)
	{
		_lifecycle.scheduleResolve(executor, delayMs);
	}

	/**
	 * One resolver tick, then the next is scheduled. At speed 1 it waits one resolve interval between ticks (as before).
	 * Faster, each tick first moves the sim clock by exactly one interval and the next starts an interval / speed later,
	 * so every bot's span stays as long as at speed 1; a server that cannot keep up just runs slower than asked.
	 */
	private void resolveLoop(ScheduledExecutorService executor)
	{
		_lifecycle.resolveLoop(executor);
	}

	private void safeResolveTick()
	{
		_lifecycle.safeResolveTick();
	}

	private final LivingPopulationColdResolver _coldResolver = new LivingPopulationColdResolver(new LivingPopulationColdResolver.Host()
	{
		@Override public Map<String, Map<Long, Integer>> clansByZone() { return _clansByZone; }
		@Override public CrowdRules.Memory crowd() { return _crowd; }
		@Override public CrowdRules.Params crowdParams() { return _crowdParams; }
		@Override public HotColdHandoff handoff() { return _handoff; }
		@Override public boolean hotPartyPulls() { return _hotPartyPulls; }
		@Override public Map<Long, Long> inviteRollAt() { return _inviteRollAt; }
		@Override public Map<String, Double> killMoney() { return _killMoney; }
		@Override public ColdLife.Storage storage() { return _storage; }
		@Override public boolean partyHealers() { return _partyHealers; }
		@Override public Map<Long, List<ColdBot>> partyMembers() { return _partyMembers; }
		@Override public boolean partyOn() { return _partyOn; }
		@Override public ZoneCombat.PartyParams partyParams() { return _partyParams; }
		@Override public boolean respawnLimit() { return _respawnLimit; }
		@Override public double respawnShare() { return _respawnShare; }
		@Override public Map<Long, String> shareNoted() { return _shareNoted; }
		@Override public Map<String, Double> spRatios() { return _spRatios; }
		@Override public int targetLevel() { return _targetLevel; }
		@Override public int topLevel() { return _topLevel; }
		@Override public Map<String, Map<Integer, Double>> zoneGear() { return _zoneGear; }
		@Override public Map<String, Map<Integer, Double>> zoneItems() { return _zoneItems; }
		@Override public Map<String, DropYield.Yield> zoneYields() { return _zoneYields; }
		@Override public double ammoRate(ColdBot bot, double rate, long huntedMs, double attacksPerKill) { return LivingPopulationManager.this.ammoRate(bot, rate, huntedMs, attacksPerKill); }
		@Override public boolean avoidsOwnZone(ColdBot bot, long now) { return LivingPopulationManager.this.avoidsOwnZone(bot, now); }
		@Override public ColdBot botById(long id) { return LivingPopulationManager.this.botById(id); }
		@Override public int characterOf(ColdBot bot) { return LivingPopulationManager.this.characterOf(bot); }
		@Override public String gearNames(Map<LivingGear.Slot, Integer> gear) { return LivingPopulationManager.this.gearNames(gear); }
		@Override public String ground(String zone) { return LivingPopulationManager.this.ground(zone); }
		@Override public void offerPartyToNearbyPlayer(ColdBot bot) { LivingPopulationManager.this.offerPartyToNearbyPlayer(bot); }
		@Override public void answerPartySeekers() { _partySeekers.pass(); }
		@Override public double potionCeilingOf(ColdBot bot) { return LivingPopulationManager.this.potionCeilingOf(bot); }
		@Override public double potionFractionOf(ZoneCombat combat, ColdBot bot, int level, long huntedMs) { return LivingPopulationManager.this.potionFractionOf(combat, bot, level, huntedMs); }
		@Override public List<SkillPlanner.Entry> skillTree(int classId) { return LivingPopulationManager.this.skillTree(classId); }
		@Override public boolean usesBlessed(ColdBot bot) { return LivingPopulationManager.this.usesBlessed(bot); }
		@Override public void setClansByZone(Map<String, Map<Long, Integer>> value) { _clansByZone = value; }
		@Override public void setPartyMembers(Map<Long, List<ColdBot>> value) { _partyMembers = value; }

		@Override public int coldModel() { return _coldModel; }
		@Override public ZoneCombat combat() { return _combat; }
		@Override public ColdQuest.Data quests() { return _quests; }
		@Override public ShotDemand shotDemand() { return _shotDemand; }
		@Override public Map<String, Integer> tickOccupancy() { return _tickOccupancy; }
		@Override public ColdMatchup coldHerbTable(ColdBot bot, ColdMatchup base, List<org.l2jmobius.gameserver.model.skill.Skill> herbs) { return LivingPopulationManager.this.coldHerbTable(bot, base, herbs); }
		@Override public List<ColdParty.Member> coldPartyGoing(List<ColdBot> members, PartyStart starts, ColdSide[] sides, Player[] bodies) { return LivingPopulationManager.this.coldPartyGoing(members, starts, sides, bodies); }
		@Override public ColdMatchup coldTable(ColdBot bot) { return LivingPopulationManager.this.coldTable(bot); }
		@Override public ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents) { return LivingPopulationManager.this.coldTable(bot, reagents); }
		@Override public ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> given) { return LivingPopulationManager.this.coldTable(bot, reagents, given); }
		@Override public ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> partyGiven, Map<String, Player> bodies) { return LivingPopulationManager.this.coldTable(bot, reagents, partyGiven, bodies); }
		@Override public void cursedDrop(ColdBot taker, double kills, int x, int y, int z, String by, List<DecisionLog.Event> events) { LivingPopulationManager.this.cursedDrop(taker, kills, x, y, z, by, events); }
		@Override public void towTrain(ColdBot fallen, ZoneCatalog.Zone zone, long now, List<DecisionLog.Event> events) { LivingPopulationManager.this.towTrain(fallen, zone, now, events); }
		@Override public java.util.Set<Integer> questPrefer(ColdBot bot) { return LivingPopulationManager.this.questPrefer(bot); }
		@Override public Map<Integer, Double> reagentProbe(ColdBot bot, ZoneCatalog.Zone zone, double kills, long huntedMs, java.util.Set<Integer> have) { return LivingPopulationManager.this.reagentProbe(bot, zone, kills, huntedMs, have); }
		@Override public int shotOf(ColdBot bot, int tierStep) { return LivingPopulationManager.this.shotOf(bot, tierStep); }
		@Override public void tendColdPet(ColdBot bot, int[] pet, double ownerShare, double expScale, ColdLoop.Result result, List<DecisionLog.Event> events) { LivingPopulationManager.this.tendColdPet(bot, pet, ownerShare, expScale, result, events); }
		@Override public void clearBeastRoll(long id) { _raidRuntime.clearBeastRoll(id); }

		@Override public List<ColdBot> bots() { return _bots; }
		@Override public boolean closing() { return _closing; }
		@Override public void topLevel(int value) { _topLevel = value; }
		@Override public java.util.logging.Logger logger() { return LOGGER; }

		@Override public ZoneCatalog catalog() { return _catalog; }
		@Override public LivingClans clans() { return _clans; }
		@Override public LivingPopulationConfig config() { return _config; }
		@Override public ColdBotDao dao() { return _dao; }
		@Override public boolean expGap() { return _expGap; }
		@Override public GearCatalog gear() { return _gear; }
		@Override public Random random() { return _random; }
		@Override public BotParties.Params realParties() { return _realParties; }
		@Override public TownStock townStock() { return _townStock; }
		@Override public boolean townStockShops() { return _townStockShops; }
		@Override public TravelConfig travelConfig() { return _travelConfig; }
		@Override public boolean zoneExp() { return _zoneExp; }
		@Override public void assignWanted(ColdBot bot, int level, long now, List<DecisionLog.Event> events) { LivingPopulationManager.this.assignWanted(bot, level, now, events); }
		@Override public double capToZone(ZoneCombat combat, ColdBot bot, double rate, Map<String, Integer> occupancy) { return LivingPopulationManager.this.capToZone(combat, bot, rate, occupancy); }
		@Override public List<ColdBot> coldParty(ColdBot bot) { return LivingPopulationManager.this.coldParty(bot); }
		@Override public void convertGear(ColdBot bot, List<DecisionLog.Event> events) { LivingPopulationManager.this.convertGear(bot, events); }
		@Override public void soulCrystalSpan(ColdBot bot, double kills, List<DecisionLog.Event> events) { LivingPopulationManager.this.soulCrystalSpan(bot, kills, events); }
		@Override public void soulCrystalKills(ColdBot bot, Map<Integer, Integer> kills, double share, List<DecisionLog.Event> events) { LivingPopulationManager.this.soulCrystalKills(bot, kills, share, events); }
		@Override public void cursedSpan(ColdBot bot, double kills, long huntedMs, boolean died, ColdLife.Context life, long now, List<DecisionLog.Event> events) { LivingPopulationManager.this.cursedSpan(bot, kills, huntedMs, died, life, now, events); }
		@Override public boolean fourHunts() { return LivingPopulationManager.this.fourHunts(); }
		@Override public ZoneCombat.PartyOutcome partyChoice(ZoneCombat combat, ColdBot bot, int level, double perKill, double soloKills, long now, IntToLongFunction expToNextLevel) { return LivingPopulationManager.this.partyChoice(combat, bot, level, perKill, soloKills, now, expToNextLevel); }
		@Override public double ratePerMinute(ZoneCombat combat, ColdBot bot, int level, double flat, long huntedMs, ColdEconomy.Params economyParams, Map<String, Integer> occupancy) { return LivingPopulationManager.this.ratePerMinute(combat, bot, level, flat, huntedMs, economyParams, occupancy); }
		@Override public void recordShotDemand(ColdBot bot, ZoneCombat combat, ColdEconomy.State before, ColdEconomy.State after, ColdEconomy.Params params, long huntedMs, long now) { LivingPopulationManager.this.recordShotDemand(bot, combat, before, after, params, huntedMs, now); }
		@Override public void resolveFour(ColdBot bot, long now, long elapsed, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel) { LivingPopulationManager.this.resolveFour(bot, now, elapsed, huntedMs, life, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams, topLevel); }
		@Override public void resolveFourParty(ColdBot bot, List<ColdBot> members, long now, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel) { LivingPopulationManager.this.resolveFourParty(bot, members, now, huntedMs, life, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams, topLevel); }
		@Override public double shotsPerKillOf(ZoneCombat combat, ColdBot bot, int level, ColdEconomy.Params economyParams) { return LivingPopulationManager.this.shotsPerKillOf(combat, bot, level, economyParams); }
		@Override public double spRatio(String zoneName) { return LivingPopulationManager.this.spRatio(zoneName); }
		@Override public Map<Integer, Double> zoneGear(String zoneName, int level, boolean spoiler) { return LivingPopulationManager.this.zoneGear(zoneName, level, spoiler); }
		@Override public Map<Integer, Double> zoneItems(String zoneName, int level, boolean spoiler) { return LivingPopulationManager.this.zoneItems(zoneName, level, spoiler); }
		@Override public DropYield.Yield zoneYield(String zoneName, int level, boolean spoiler) { return LivingPopulationManager.this.zoneYield(zoneName, level, spoiler); }
	});

	private void resolveTick()
	{
		_handoff.drainCompletions(); // bots the game thread finished cooling are unlocked here, before any is resolved
		final long now = LivingClock.now();
		// First in the tick, so nothing later in it (a feature switched off, a step that throws) can leave the stock timers held with no sim calendar running.
		org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.calendarTick(now, LivingClock.speed()); // above speed 1 the Olympiad's and the Seven Signs' calendars run on sim time
		org.l2jmobius.gameserver.model.sevensigns.LivingSevenSignsBridge.calendarTick(now, LivingClock.speed());
		try
		{
			LivingSieges.stockClocks(now); // the switch of the stock calendars to and from sim time (castle and hall sieges, cursed weapons, clan hall auctions, rent and fees) and their sim step, before anything below can throw, whether or not clans, raids or combat run
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: the stock calendars' sim step failed: " + e.getMessage(), e);
		}
		customBots(); // read before anything resolves: custom bots' class changes follow their designs
		if (_huntingPending)
		{
			return; // the hunting areas are set up at server start (setUpHuntingAreas): until then no bot moves
		}
		readRequests();
		removeRequested();
		if ((_nextBirthAt == 0L) && !_bots.isEmpty() && !LivingArrivals.settings().natural())
		{
			// After a restart the next Fixed wave follows the newest bot's birth (saved with every bot), not at once (FPC-697).
			_nextBirthAt = _bots.stream().mapToLong(ColdBot::getCreatedAt).max().orElse(0L) + _config.birthIntervalMs();
		}
		if ((now >= _nextBirthAt) && !_resetPending)
		{
			seed(now); // the next wave of new bots, while the population is below its target (not during a reset)
		}
		if (!_resetPending)
		{
			try
			{
				customTick(now); // custom bots: born into free slots, switched off, edits reaching cold bots
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: the custom bots step failed: " + e.getMessage(), e);
			}
		}

		// Follow the server and model real hunting: honor its XP rate, use its real experience table for the per-level
		// requirement, and earn experience per kill. A cold bot is assumed to clear level-appropriate mobs, so its
		// experience per minute is (level * expPerMobLevel) * killsPerMinute * server XP rate. Read once per tick.
		if (!_lossTableLoaded)
		{
			_lossTableLoaded = true;
			try
			{
				final org.l2jmobius.gameserver.data.xml.ExperienceLossData loss = org.l2jmobius.gameserver.data.xml.ExperienceLossData.getInstance();
				final double[] table = new double[ExperienceData.getInstance().getMaxLevel() + 1];
				for (int level = 1; level < table.length; level++)
				{
					// the loss table ends below the maximum level (it is the config's level plus one): the levels past it lose what the last one does
					table[level] = (level < PlayerConfig.PLAYER_MAXIMUM_LEVEL) ? loss.getPercentLost(level) : table[level - 1];
				}
				ColdRisk.setExpLossTable(table); // cold deaths cost what a real death costs
			}
			catch (RuntimeException e)
			{
				// keep the estimate
			}
		}
		final ExperienceData experience = ExperienceData.getInstance();
		final double rate = Math.max(0.01, RatesConfig.RATE_XP);
		final int maxLevel = Math.min(_config.maxLevel(), experience.getMaxLevel());
		final IntToLongFunction expToNextLevel = level -> Math.max(1L, experience.getExpForLevel(level + 1) - experience.getExpForLevel(level));
		_combat.setExpModel(expToNextLevel, rate);

		// Population director: bias leveling toward the online players' level so the world stays peered to them. With
		// the director off or no players online the target is 0 (neutral). It is folded per level into the experience
		// rate, so a catching-up bot naturally eases off as it approaches the band.
		// A configured level goal replaces the players' level.
		final int targetLevel = !_config.directorEnabled() ? 0 : (_config.levelGoal() > 0) ? Math.min(_config.levelGoal(), maxLevel) : PopulationDirector.targetLevel(humanPlayerLevels());
		_targetLevel = targetLevel;
		final PopulationDirector.Params directorParams = _config.directorParams();
		final ZoneCombat combat = _combatRates ? _combat : ZoneCombat.off(); // rates
		final ZoneCombat gapData = (_expGap || _zoneExp) ? _combat : ZoneCombat.off(); // zone monster levels and exp
		ColdLife.setHero(charId -> (charId > 0) && org.l2jmobius.gameserver.model.olympiad.Hero.getInstance().isHero((int) charId)); // hero weapons stay only on a hero
		ColdLife.setNewbieGuideOpen(PlayerConfig.ALT_GAME_NEW_CHAR_ALWAYS_IS_NEWBIE); // SupportMagic only buffs newbies
		ColdLife.setExpGap(_expGap); // a kill pays less as the bot outlevels its zone, as on the server
		final double flatKillsPerMinute = Math.max(0.0, _config.killsPerMinute());
		final double expPerKillUnitPerRate = Math.max(0.0, _config.expPerMobLevel()) * rate; // times a kill rate: experience per mob level per minute

		// Phase 4: the cold goal/needs economy (adena, soulshots, gear tier, goal). Read the tuning once per tick.
		final boolean economy = _config.economyEnabled();
		final ColdEconomy.Params economyParams = economy ? _config.economyParams() : null;

		// Phase 5: travel, town visits and player-like supplies. Occupancy is counted once per tick for zone capacity, and
		// each bot that picks a zone moves itself in the count at once.
		final boolean travel = _travel && economy;
		final ColdLife.PriceBook priceBook = new ColdLife.PriceBook()
		{
			@Override
			public SupplyPlanner.Prices prices(int level, int gearTier)
			{
				return LivingPopulationManager.this.prices(level, gearTier);
			}

			@Override
			public SupplyPlanner.Prices prices(int level, int gearTier, int classId)
			{
				return LivingPopulationManager.this.prices(level, gearTier, classId);
			}

			@Override
			public long vendorPrice(int itemId)
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				return (item == null) ? 0L : Math.max(0L, item.getReferencePrice() / 2L);
			}

			@Override
			public long listPrice(int itemId)
			{
				return price(itemId);
			}
		};
		final Map<String, Integer> occupancy = (travel || (_respawnLimit && combat.enabled())) ? zoneOccupancy() : null;
		_tickOccupancy = occupancy;
		final ColdLife.Context life = travel ? new ColdLife.Context(_catalog, _travelConfig.supplyParams(_config), _travelConfig.travelParams(), priceBook, occupancy, _random, _travelConfig.riskParams(), expToNextLevel, _travelConfig.classQuestParams(), _travelConfig.skillTraining() ? this::skillTree : null, _gear, combat.enabled() ? combat : null, (_merchant == null) ? null : newWorkshop(_merchant, combat.enabled() ? combat.tierStep() : _config.gearTierLevelStep()), _storage, _quests, maxLevel, (_questBook == null) ? null : new ColdLife.Quests(_questBook, _questMax, _questBonus), _botDyes ? HennaBook.INSTANCE : null) : null;
		_handoff.setLife(life); // hot bots make the same decisions, acted out by their live characters
		if ((life != null) && ColdLife.specialAbilities())
		{
			ensureSoulRecipes();
		}
		final boolean directing = (_raids != null) && (life != null) && (_gear != null) && combat.enabled();
		if ((_raids != null) && (directing == _raidsIdle))
		{
			// The director stops or starts with the zone model or the gear data: while it is idle a raid stop is dropped (as with raids off), and when it runs
			// again its bosses are read again (raid stops wait meanwhile).
			_raidsIdle = !directing;
			_raidRuntime.raidBossesLoaded(false);
			if (_raidsIdle)
			{
				ColdLife.raidsOff();
			}
			else
			{
				ColdLife.raidBossesLoading();
			}
		}
		if (directing)
		{
			ensureRaidBosses();
			final RaidHost raidHost = _raidRuntime.raidHost(combat);
			_raids.tick(now, _bots, life, raidHost);
			final LivingClans siegeClans = _clans;
			final LivingSieges sieges = _sieges;
			if ((siegeClans != null) && (sieges != null) && (_raidConfig != null))
			{
				sieges.tick(now, _bots, siegeClans.book(), life, raidHost, _raidConfig, _raidRuntime.siegeBodies(combat));
			}
			final int pending;
			synchronized (ColdBody.class)
			{
				pending = _raidRuntime.raidPendingCount();
			}
			if (pending != _raidPendingLogged)
			{
				// With how many bodies' measures were kept as they fell out of the body cache, and reused when built again, since the last line (FPC-568).
				LOGGER.info((pending > 0) ? ("LivingPopulation: " + pending + " raid measurements (4.0 damage windows and buff gains) queued; those bots wait for a later raid pass (measures " + _raidRuntime.takeMeasureReuse() + ").") : "LivingPopulation: raid measurement backlog cleared.");
			}
			_raidPendingLogged = pending;
			for (String alert : _raids.stats().takeAlerts())
			{
				LOGGER.warning("LivingPopulation: raid outlier: " + alert);
			}
		}

		if (life != null)
		{
			_festival.tick(now, _bots, _partyMembers, life, _worldActivities.festivalHost());
		}

		final LivingManor stewardOf = _manor;
		if (stewardOf != null)
		{
			stewardOf.tick(now);
		}

		try
		{
			LivingSieges.siegeClocks(now); // after the sieges' paper results above: a paper siege that is up this tick finishes before the siege's own end
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: the siege calendars' sim step failed: " + e.getMessage(), e);
		}
		if (_coldOlympiad && (life != null) && combat.enabled())
		{
			olympiadTick(life, _raidRuntime.raidHost(combat));
			olympiadClaims();
		}
		if (_hotOlympiad)
		{
			olympiadHotTick();
		}
		if ((life != null) && combat.enabled())
		{
			coldHeroShout();
			olympiadHeroes(life); // also with the cold Olympiad off: a hero weapon still goes when the status does
		}

		if ((life != null) && !_closing)
		{
			_duels.pass(now, _bots);
		}

		final LivingClans clans = _clans;
		if (clans != null)
		{
			clans.tick(now, _bots, _worldActivities.clanHost(life, () -> combat.enabled() ? _raidRuntime.raidHost(combat) : null));
			if (((life == null) || !combat.enabled()) && clans.dropQuests()) // switched off (not the gear table still loading)
			{
				releaseClanQuests(clans); // clan quests are off now: a run held over a restart lets its members go
				saveClanQuests();
			}
			if ((life != null) && combat.enabled() && (_gear != null))
			{
				clans.questTick(now, _bots, life, _worldActivities.clanQuestHost(combat, life, now, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams));
				if (clans.questsDirty())
				{
					saveClanQuests(); // every fight played is on disk with the rows it credited, so a restart neither replays nor loses it
				}
			}
		}

		spotDisputePass(now, life);

		if (travel && combat.enabled())
		{
			crowdTick(now);
			partyTick(now);
			fishingTick(now, life);
			_pk.tick(now, _bots, life);
			_coldRevenge.pass(now, System.currentTimeMillis(), _bots, life); // cold bots settle scores with the killers they hunt beside (on paper)
		}

		_coldResolver.resolveBatch(now, experience, rate, maxLevel, expToNextLevel, targetLevel, directorParams, combat, gapData, flatKillsPerMinute, expPerKillUnitPerRate, economy, economyParams, travel, occupancy, life);
	}

	/**
	 * Zariche and Akamanah for a cold bot's hunting span (a rough 1.0, {@link ColdCursed}): its kills roll the drop as live
	 * kills do and it picks the weapon up at once; a bearer meets the other cold bots hunting its zone and fights them. A
	 * loser pays a death; a bearer that dies loses the weapon (it vanishes at the weapon's chance, else the bot that killed
	 * it, or another of the zone, takes it up). Resolver thread; the weapon's database writes are rare enough to make here.
	 */
	private void cursedSpan(ColdBot bot, double kills, long huntedMs, boolean died, ColdLife.Context life, long now, List<DecisionLog.Event> events)
	{
		_coldResolver.cursedSpan(bot, kills, huntedMs, died, life, now, events);
	}

	private void bearerSpan(ColdBot bot, CursedWeapon cw, long huntedMs, boolean died, ColdLife.Context life, long now, List<DecisionLog.Event> events)
	{
		_coldResolver.bearerSpan(bot, cw, huntedMs, died, life, now, events);
	}

	/** The bearer fell: the weapon vanishes at its chance, else the given bot takes it up (it vanishes when there is none). */
	private void loseCursed(ColdBot bearer, CursedWeapon cw, ColdBot taker, List<DecisionLog.Event> takerEvents)
	{
		_coldResolver.loseCursed(bearer, cw, taker, takerEvents);
	}

	/** A cursed weapon's bearer cannot be in a party (stock CursedWeapon kicks the holder out): the bot leaves its bot party. */
	private static void leavePartyForCursed(ColdBot bot, List<DecisionLog.Event> events)
	{
		LivingPopulationColdResolver.leavePartyForCursed(bot, events);
	}

	/** FPC-469: the dwarves' places by id (bot id to rank), rebuilt when the population changes; see {@link #dwarfLine}. */
	private volatile Map<Long, Integer> _dwarfRanks = Map.of();
	private volatile long _dwarfRankKey = -1L;

	/**
	 * FPC-469: the line a Dwarven Fighter takes: the population's dwarves sorted by id take the Artisan and the Scavenger line in
	 * turn ({@link ClassPath#dwarfLineByRank}), so every world has both crafters and spoilers. A bot not counted yet (being born)
	 * is the newest, so it takes the next place. A dwarf that changed class or is partway through its class quest keeps its line:
	 * the quest holds its target.
	 * @param botId the bot
	 * @return 56 (Artisan) or 54 (Scavenger)
	 */
	private int dwarfLine(long botId)
	{
		Map<Long, Integer> ranks = _dwarfRanks;
		long key = -2L; // a bot born or removed changes it
		try
		{
			final int size = _bots.size();
			key = (size == 0) ? 0L : ((size * 1_000_003L) ^ _bots.get(size - 1).getId());
		}
		catch (IndexOutOfBoundsException e)
		{
			// removed while looking: rebuild
		}
		if (_dwarfRankKey != key)
		{
			final List<Long> ids = new ArrayList<>();
			for (ColdBot bot : _bots)
			{
				if ("Dwarf".equalsIgnoreCase(bot.getRace()))
				{
					ids.add(bot.getId());
				}
			}
			Collections.sort(ids);
			final Map<Long, Integer> built = new HashMap<>();
			for (int i = 0; i < ids.size(); i++)
			{
				built.put(ids.get(i), i);
			}
			ranks = Map.copyOf(built);
			_dwarfRanks = ranks;
			_dwarfRankKey = key;
		}
		final Integer rank = ranks.get(botId);
		return ClassPath.dwarfLineByRank((rank != null) ? rank : ranks.size());
	}

	/** @return whether the bot's character holds an activated cursed weapon (online or not); also LivingClans' clan quest member check */
	static boolean holdsCursed(ColdBot bot)
	{
		return LivingPopulationColdResolver.holdsCursed(bot);
	}

	private static void diedToCursed(ColdBot bot, CursedWeapon cw, ColdLife.Context life, long now, List<DecisionLog.Event> events)
	{
		LivingPopulationColdResolver.diedToCursed(bot, cw, life, now, events);
	}

	/** Whether cold noble bots play the Grand Olympiad (ColdOlympiad setting). */
	private volatile boolean _coldOlympiad = true;

	/** @param on whether cold noble bots play the Grand Olympiad (ColdOlympiad) */
	public void setColdOlympiad(boolean on)
	{
		_coldOlympiad = on;
	}

	/** Whether live noble bots sign up in the server's real Olympiad queue (HotOlympiad setting). */
	private volatile boolean _hotOlympiad = true;
	/** When the last round of real sign-ups was rolled (real time, as the cold round's). */

	/** @param on whether live noble bots sign up in the real Olympiad queue (HotOlympiad) */
	public void setHotOlympiad(boolean on)
	{
		_hotOlympiad = on;
	}

	/** @return whether the bot is signed up in the real Olympiad (a live bot only); the cold paper Olympiad never counts it, and it stays live while it is */
	public boolean isOlympiadHeld(long botId)
	{
		return _worldActivities.isOlympiadHeld(botId);
	}

	/**
	 * The hot side of the Grand Olympiad: on the cold round's beat ({@link ColdOlympiad#ROUND_MS}), while the stock competition period runs, each live
	 * noble bot the cold plan would sign up (same stable chance, same pick of match) signs up in the server's REAL queue through the stock registration
	 * ({@link HotColdHandoff#olympiadSignUp}); the server matches it with players and other queued nobles, the live character fights the game and the
	 * server writes the points. A bot is in the real queue or the paper round, never both: a signed-up bot stays live until its game ends and the paper round
	 * skips a bot that is signed up; and a bot either round rolled in is left out of the other round for that cycle (one round length).<br>
	 * shortcut: a bot is rolled only if it is live when the beat comes, so a bot live a short while signs up less often than a cold one; upgrade by rolling a bot when it goes hot.
	 */
	private void olympiadHotTick()
	{
		_worldActivities.olympiadHotTick();
	}

	/**
	 * A round of the Grand Olympiad for the cold noble bots (ColdOlympiad), every ColdOlympiad.ROUND_MS of real time while the stock Olympiad is in
	 * its competition period: the nobles hunting on their main class sign up at their own chance, are paired, and each match is written into the
	 * stock nobles records (LivingOlympiadBridge), so the stock save, the rankings and the month's heroes count them. On cold sim 4.0 a duel is
	 * {@link ColdOlympiad#duel}: both bots measured on their 4.0 bodies against the world raid boss nearest their level, fought both ways as a siege's
	 * clash; a pair whose numbers are still being measured waits for the next round. On 2.0, each bot's raid numbers against the other as the boss.
	 * shortcut: bots meet only bots (a player or a phantom noble never meets one).
	 */
	private void olympiadTick(ColdLife.Context life, RaidHost host)
	{
		_worldActivities.olympiadTick(life, host);
	}

	/**
	 * @return the world raid boss nearest this level that the raid director knows, the reference a 4.0 duel's numbers are measured on (as a siege's
	 *         strongest guard is for a clash), or null without one (raids off: the duel takes 2.0's numbers)
	 */
	private RaidDirector.BossInfo duelReference(int level)
	{
		return _worldActivities.duelReference(level);
	}

	/**
	 * @return a bot's side in a 4.0 duel: measured on its own body against the reference boss (as a raid member that also fights when it heals), with
	 *         the potions it carries whatever its seat, its own M.Def and its magic share (as a siege's member), or null while it is being measured. The
	 *         raid bookkeeping the measure writes (its shot rate and pet upkeep for the next raid) is left as it was.
	 */
	private RaidPlanner.Member duelist4(ColdBot bot, RaidDirector.BossInfo reference, ColdLife.Context life, RaidHost host, SiegeBodies bodies)
	{
		return _raidRuntime.duelist4(bot, reference, life, host, bodies);
	}

	/**
	 * After a period the stock Olympiad turns each ranked noble's points into a Noblesse Gate Pass reward (Olympiad, OlympiadGPPerPoint) that a player
	 * takes at the Olympiad Manager. A noble bot takes its own the same way, into its bag, hourly.<br>
	 * shortcut: it is taken wherever the bot is, not at an Olympiad Manager; walk it to one when bots visit the Olympiad Manager.
	 */
	private void olympiadClaims()
	{
		_worldActivities.olympiadClaims();
	}

	/**
	 * A cold hero now and then speaks in the hero channel, on the same beat as the live ones ({@link ColdHeroes#shoutDue}): one shout a beat for
	 * all heroes, from a random cold hero that is still cold.
	 */
	private void coldHeroShout()
	{
		_worldActivities.coldHeroShout();
	}

	/** Hourly: every cold bot with a character gets its hero claim, weapon or loss (see {@link #olympiadHero}). */
	private void olympiadHeroes(ColdLife.Context life)
	{
		_worldActivities.olympiadHeroes(life);
	}

	/**
	 * A cold noble bot is a hero when the stock Hero list says so (the month's top of its class in the nobles records the cold Olympiad writes):
	 * it claims the status as a player does at the Monument of Heroes, takes the weapon of its class, and loses both when its period ends
	 * ({@link ColdHeroes}). A hot bot's character is looked after in the handoff step.<br>
	 * shortcut: claimed wherever the bot is, at the next hourly pass, not at a Monument; a period's end shows here up to an hour late (a pass less
	 * often, or one at the period roll, closes that); walk it to a Monument when bots visit one. Hero skills are not used by the cold model.
	 */
	private void olympiadHero(ColdBot bot, ColdLife.Context life)
	{
		_worldActivities.olympiadHero(bot, life);
	}

	/** @return the bot's side in an Olympiad duel against {@code foe} (its raid numbers with the foe as the boss), or null when it has no template */
	private ColdOlympiad.Duelist duelist(ColdBot bot, ColdBot foe, ColdLife.Context life, RaidHost host, SiegeBodies bodies)
	{
		return _raidRuntime.duelist(bot, foe, life, host, bodies);
	}

	private volatile boolean _soulRecipesLoaded;
	/** Zone and crystal stage to the chance a kill there raises the stage (soulCrystalSpan). */
	private final Map<String, Double> _zoneCrystalChance = new ConcurrentHashMap<>();

	/**
	 * Reads the blacksmiths' special ability recipes (SoulCrystals) from the server's multisell lists once: every entry that takes one weapon, one soul
	 * crystal, gemstones and adena and makes one weapon.
	 */
	private void ensureSoulRecipes()
	{
		if (_soulRecipesLoaded)
		{
			return;
		}
		final java.util.Collection<org.l2jmobius.gameserver.model.multisell.ListContainer> lists = org.l2jmobius.gameserver.data.xml.MultisellData.getInstance().getLists();
		if (lists.isEmpty())
		{
			return; // multisells not read yet: tried again next pass
		}
		final List<SoulCrystals.Recipe> recipes = new ArrayList<>();
		for (org.l2jmobius.gameserver.model.multisell.ListContainer list : lists)
		{
			for (org.l2jmobius.gameserver.model.multisell.Entry entry : list.getEntries())
			{
				if (entry.getProducts().size() != 1)
				{
					continue;
				}
				final ItemTemplate product = ItemData.getInstance().getTemplate(entry.getProducts().get(0).getItemId());
				int weapon = 0;
				int[] crystal = null;
				int gemId = 0;
				long gems = 0L;
				long adena = 0L;
				boolean other = false;
				for (org.l2jmobius.gameserver.model.multisell.Ingredient ingredient : entry.getIngredients())
				{
					final int id = ingredient.getItemId();
					final ItemTemplate template = ItemData.getInstance().getTemplate(id);
					if (id == 57)
					{
						adena += ingredient.getItemCount();
					}
					else if (SoulCrystals.of(id) != null)
					{
						crystal = SoulCrystals.of(id);
					}
					else if ((id >= 2130) && (id <= 2134)) // Gemstone D to S
					{
						gemId = id;
						gems += ingredient.getItemCount();
					}
					else if ((template instanceof Weapon) && (weapon == 0))
					{
						weapon = id;
					}
					else
					{
						other = true;
					}
				}
				if (!other && (crystal != null) && (weapon != 0) && (product instanceof Weapon) && ((_gear == null) || _gear.wearable(product.getId()))) // a product the gear list keeps off players is not made
				{
					final String name = product.getName();
					final int dash = name.lastIndexOf(" - ");
					recipes.add(new SoulCrystals.Recipe(weapon, crystal[0], crystal[1], gemId, gems, adena, product.getId(), (dash < 0) ? name : name.substring(dash + 3)));
				}
			}
		}
		SoulCrystals.setRecipes(recipes); // the regular blacksmiths' C and B abilities and the Blacksmith of Mammon's A and S ones
		_soulRecipesLoaded = true;
		LOGGER.info("LivingPopulation: " + recipes.size() + " weapon special ability recipe entries read for the bots.");
	}

	/**
	 * @return the chance a kill in a zone raises a soul crystal of this stage: its monsters' LevelUpCrystalData chances (the stock roll is
	 *         {@code getRandom(100) <= chance}: chance + 1 in 100), by their share of the zone's spawns, every absorb type counted for
	 *         a bot hunting alone (it is the killer and its own party).
	 */
	private double zoneCrystalChance(String zoneName, int stage)
	{
		final ZoneCatalog.Zone zone = (zoneName == null) ? null : _catalog.zone(zoneName);
		if ((zone == null) || zone.monsters().isEmpty())
		{
			return 0.0;
		}
		return _zoneCrystalChance.computeIfAbsent(zone.name() + '|' + stage, key ->
		{
			double total = 0.0;
			double chance = 0.0;
			for (ZoneCatalog.Monster monster : zone.monsters())
			{
				final int weight = Math.max(0, monster.count());
				total += weight;
				chance += weight * soulChance(monster.npcId(), stage, 1.0, 1.0); // a bot hunting alone is the killer, its party's random member and its whole party
			}
			return (total > 0.0) ? (chance / total) : 0.0;
		});
	}

	/**
	 * @return the chance one kill of this monster raises a soul crystal of a stage for one member (LevelUpCrystalData; the stock roll is chance + 1 in 100):
	 *         the last hit souls go to the killer, the random-member ones to the member drawn, the whole-party ones to every member of the killer's party
	 * @param killer the member's share of the last hits (1 for the killer, 0 for the others; a cold party member its share of the party's kills)
	 * @param chosen its share of the draws for the random-member souls (likewise)
	 */
	static double soulChance(int npcId, int stage, double killer, double chosen)
	{
		final Map<Integer, org.l2jmobius.gameserver.data.holders.LevelingSoulCrystalInfo> info = org.l2jmobius.gameserver.data.xml.LevelUpCrystalData.getInstance().getNpcSoulInfo(npcId);
		final org.l2jmobius.gameserver.data.holders.LevelingSoulCrystalInfo at = (info == null) ? null : info.get(stage);
		if (at == null)
		{
			return 0.0;
		}
		final double share = switch (at.getAbsorbCrystalType())
		{
			case LAST_HIT -> killer;
			case PARTY_ONE_RANDOM -> chosen;
			case PARTY_RANDOM -> 0.33; // each member about a third of the time (Q350: draws while getRandom(100) < 33)
			case FULL_PARTY -> 1.0;
		};
		return share * Math.min(1.0, (at.getChance() + 1) / 100.0);
	}

	/**
	 * A Cold Sim 4.0 span's real kills raise the soul crystal the bot holds, at each monster's own chance by its absorb type (soulChance): a party member
	 * gets its share of the last-hit and random-member souls and every whole-party soul.
	 * shortcut: the absorb is taken as used on every kill (players cast it on the monster at half HP).
	 */
	void soulCrystalKills(ColdBot bot, Map<Integer, Integer> kills, double share, List<DecisionLog.Event> events)
	{
		final int total = kills.values().stream().mapToInt(Integer::intValue).sum();
		if (total > 0)
		{
			levelCrystal(bot, total, stage -> kills.entrySet().stream().mapToDouble(e -> e.getValue() * soulChance(e.getKey(), stage, share, share)).sum() / total, events); // a party member last-hits (and is drawn for) its share of the party's kills; whole-party souls go to each
		}
	}

	/**
	 * A hunting span's kills raise the soul crystal the bot holds (SoulCrystals.levelUp, at its zone's chances) up to the stage its weapon's recipe takes.
	 * shortcut: the absorb is taken as used on every kill (players cast it on the monster at half HP); alone it takes every absorb type. A live bot's own kills
	 * level it through crystalKill.
	 */
	void soulCrystalSpan(ColdBot bot, double kills, List<DecisionLog.Event> events)
	{
		if (!ColdLife.specialAbilities() || (kills <= 0.0))
		{
			return;
		}
		final String zone = bot.getZone();
		levelCrystal(bot, kills, st -> zoneCrystalChance(zone, st), events);
	}

	/** Raises the bot's soul crystal over {@code kills} kills at these chances by stage (ColdLife.levelCrystal). */
	private void levelCrystal(ColdBot bot, double kills, java.util.function.IntToDoubleFunction chanceAt, List<DecisionLog.Event> events)
	{
		ColdLife.levelCrystal(bot, kills, chanceAt, _random, events);
	}

	/** @return the bot's character id, making the character (not spawned) when it has none yet; 0 when it cannot be made */
	private int characterOf(ColdBot bot)
	{
		if (bot.getCharId() <= 0)
		{
			bot.setCharId(PhantomManager.getInstance().livingCharacterId(bot.getName(), bot.getMainClass()));
		}
		return (int) bot.getCharId();
	}

	/** @return the hunting ground a zone belongs to: what chat names, never "Ground: Area 2" */
	private String ground(String zone)
	{
		final ZoneCatalog.Zone found = (zone == null) ? null : _catalog.zone(zone);
		return (found == null) ? zone : found.ground();
	}

	/**
	 * @param bot the bot
	 * @param now the sim time
	 * @return whether the bot is leaving the ground it hunts in (it avoids it, or died there not long ago): no party takes it in, and it invites no one
	 */
	boolean avoidsOwnZone(ColdBot bot, long now)
	{
		return (bot.getZone() != null) && bot.getRisk().leaving(bot.getZone(), ground(bot.getZone()), now, (_travelConfig == null) ? 3_600_000L : _travelConfig.avoidZoneMs());
	}

	/** A saved bot may name a zone from before the grounds were split into areas; point it at the area that exists now (cold and hot bots both load here). */
	private void migrateZones(List<ColdBot> bots)
	{
		final Map<String, String> moved = new TreeMap<>();
		for (ColdBot bot : bots)
		{
			final String before = bot.getZone();
			final String after = ColdLife.migrateZones(bot, _catalog);
			if (!Objects.equals(before, after))
			{
				moved.put(before, after);
			}
		}
		if (!moved.isEmpty())
		{
			LOGGER.info("LivingPopulation: saved bots moved off zones that are now grounds of several areas: " + moved);
		}
	}

	/** The zone's respawns cap what a bot (or a party) kills; the same cap as for a bot alone. */
	private double capToZone(ZoneCombat combat, ColdBot bot, double rate, Map<String, Integer> occupancy)
	{
		if (_respawnLimit && (occupancy != null))
		{
			return Math.min(rate, combat.respawnCap(bot.getZone(), occupancy.getOrDefault(bot.getZone(), 1), _respawnShare));
		}
		return rate;
	}

	/**
	 * Whether the bot hunts in its virtual party now: healers always (option), others always once alone is a loss (kills minus the experience each death costs), else by a level-based chance
	 * rolled for a few hours in a zone (`ZoneCombat.partyChance`). Loot and shots are not touched (still at the solo rate).
	 * @param perKill experience a kill pays (0 to use only the death-free comparison: then healers only and rolled bots take the party)
	 * @return the party's outcome, or null for hunting alone
	 */
	private ZoneCombat.PartyOutcome partyChoice(ZoneCombat combat, ColdBot bot, int level, double perKill, double soloKills, long now, IntToLongFunction expToNextLevel)
	{
		return _coldResolver.partyChoice(combat, bot, level, perKill, soloKills, now, expToNextLevel);
	}

	/** @return whether another member of the bot's clan hunts its zone (as of the last party tick) */
	private boolean clanmateHunting(ColdBot bot)
	{
		return _coldResolver.clanmateHunting(bot);
	}

	/**
	 * The bot's real party of living bots, as the party rules give it: the members' kill rates added up, the bot's share of
	 * the experience by the server's party rules, a drop shared by the member count, and its deaths spread over the members.
	 * @return the outcome, or null when it is in no real party of two or more
	 */
	private ZoneCombat.PartyOutcome realParty(ZoneCombat combat, ColdBot bot, int level, double soloKills)
	{
		return _coldResolver.realParty(combat, bot, level, soloKills);
	}

	/**
	 * Bots fishing: a cold bot that sets off from a town to hunt goes fishing by that town instead at {@link #_fishPercent} in 100, once per departure, if it can buy the lures. When the
	 * time is up the trip is played on paper ({@link ColdFishing}): it pays a lure per cast, the fish go into its bag (sold, stored or kept like loot), the first catches of the week
	 * enter the Fishing Championship under its name ({@link #_fishChampionCatches}), and it is back in town. A bot among the week's winners takes its prize.
	 * shortcut: it fishes in town, not at the water's edge; no rod is bought; the lure is the cheapest green one at its reference price.
	 */
	private void fishingTick(long now, ColdLife.Context life)
	{
		_worldActivities.fishingTick(now, life);
	}

	/** The fishing trip is over: played on paper, paid for, and the bot is back in town. */
	/** A bot done fishing walks back to the town it set off from; arriving there runs the town visit (the fish are sold or stored, errands done). */
	private void walkBackFromFishing(ColdBot bot, long now)
	{
		_worldActivities.walkBackFromFishing(bot, now);
	}

	/**
	 * The fish go where a hunting span's loot goes: real items in its bag through {@link ColdLife#pickUp} (carry and weight
	 * limits), else into the town's stock under its id when town stock shops are on, else their sell value is added to its loot.
	 */
	private void stowCatch(ColdBot bot, Map<Integer, Long> caught, long now, ColdLife.Context life, List<DecisionLog.Event> events)
	{
		_worldActivities.stowCatch(bot, caught, now, life, events);
	}

	/**
	 * @param itemId an item
	 * @return whether it is a fish (or fishing chest) a bot can catch: the town trader never stocks these and a vendor's store shows at most one
	 */
	boolean isFish(int itemId)
	{
		return _worldActivities.isFish(itemId);
	}

	private void endFishing(ColdBot bot, long now, ColdLife.Context life, long lurePrice)
	{
		_worldActivities.endFishing(bot, now, life, lurePrice);
	}

	/** @return whether the bot attacks in a party fight: healers and buffers do not, the Warcryer line does (BotParties.swings) */
	private static boolean swingsInParty(ColdBot bot)
	{
		return LivingPopulationColdResolver.swingsInParty(bot);
	}

	/**
	 * Once a tick on the resolver thread, after the head counts: every bot notes where it hunts and sees the crowd there, bots that hunt together
	 * (a party, a clan, one area) tell each other what they saw, and each area's head count goes into its busy-hour record. Cold and hot bots alike
	 * (a hot bot is in the same list); the memory is keyed by bot id, so a handoff either way loses nothing.
	 */
	private void crowdTick(long now)
	{
		_coldResolver.crowdTick(now);
	}

	private final Map<Long, String> _shareNoted = new ConcurrentHashMap<>(); // bot id -> the area whose crowded-area decision was logged (pruned with the bots)

	/**
	 * Real parties of living bots, once a tick on the resolver thread: members that have a reason leave (an urgent errand
	 * took them away, a player's party, deaths, level drift or their rolled time), a party of one breaks up, then the bots
	 * that want a group are matched in their zones. Changed cold rows are saved; hot ones are saved by the handoff.
	 */
	private void partyTick(long now)
	{
		_coldResolver.partyTick(now);
	}

	/**
	 * @param combat the zone combat model
	 * @param bot a bot (its zone, class, gear and skills)
	 * @param level the level to rate it at
	 * @param flat the flat rate to fall back on
	 * @param shotFraction the share of the time it has its soulshots (spiritshots for a mystic)
	 * @return the bot's kills per minute in its zone
	 */
	private double ratePerMinute(ZoneCombat combat, ColdBot bot, int level, double flat, long huntedMs, ColdEconomy.Params economyParams, Map<String, Integer> occupancy)
	{
		return _coldResolver.ratePerMinute(combat, bot, level, flat, huntedMs, economyParams, occupancy);
	}

	private double unsownRate(ZoneCombat combat, ColdBot bot, int level, double flat, long huntedMs, ColdEconomy.Params economyParams, Map<String, Integer> occupancy)
	{
		return _coldResolver.unsownRate(combat, bot, level, flat, huntedMs, economyParams, occupancy);
	}

	private double ammoRate(ColdBot bot, double rate, long huntedMs, double attacksPerKill)
	{
		return (!_travel || !_config.economyEnabled()) ? rate : ColdLife.arrowRate(bot, ColdLife.arrowFor(bot, _gear, _config.gearTierLevelStep()), rate, huntedMs, attacksPerKill);
	}

	/** @return the shots a kill takes this bot: its hits per kill in the zone model, or the flat setting (mystics have their own) when that is off or the zone unknown */
	private double shotsPerKillOf(ZoneCombat combat, ColdBot bot, int level, ColdEconomy.Params economyParams)
	{
		return _coldResolver.shotsPerKillOf(combat, bot, level, economyParams);
	}

	/** How much of the span the bot's potions cover: its stock over what it drinks (the weighed rate), so a bot that runs dry partway through gets the potion help for part of the span only. */
	private double potionFractionOf(ZoneCombat combat, ColdBot bot, int level, long huntedMs)
	{
		final double needed = potionUseOf(combat, bot, level);
		return (needed <= 0.0) ? 1.0 : LivingSupplies.coverage(bot.getPotions(), needed, huntedMs / 3_600_000.0);
	}

	/**
	 * Potions an hour the bot drinks in its zone, weighed against resting: what its fights cost it, cut to what it can afford, and then the amount whose extra kills
	 * pay for the potions. None in a party (its healer keeps it up). Kept on the bot for its stock and for the span's drinking.
	 */
	private double potionUseOf(ZoneCombat combat, ColdBot bot, int level)
	{
		return _coldResolver.potionUseOf(combat, bot, level);
	}

	/** @return the most potions an hour this bot drinks: what it can afford from what it earns, or the flat habit before it has earned */
	private double potionCeilingOf(ColdBot bot)
	{
		return ColdLife.potionCeiling(bot, _travelConfig.potionsPerHour() * LivingSupplies.potionUseFactor(bot.getClassId()));
	}

	private double killsPerMinuteOf(ZoneCombat combat, ColdBot bot, int level, double flat, double shotFraction, long huntedMs)
	{
		return _coldResolver.killsPerMinuteOf(combat, bot, level, flat, shotFraction, huntedMs);
	}

	/**
	 * Whether the bot has the shots for the damage bonus. Its stock lasts as long as its kills use them up; a span longer
	 * than that is part shot, part not. Below the level shots are first handed out, or with the economy off, nothing is tracked
	 * and it counts as shot (what the calibration assumes).
	 * @param bot the bot
	 * @param level its level
	 * @param fullKillsPerMinute its kill rate with shots
	 * @param huntedMs the hunting time of the span
	 * @param economyParams the economy tuning, or null when it is off
	 * @return the share of the span it fires shots, 0 to 1
	 */
	private double shotFractionOf(ColdBot bot, int level, double fullKillsPerMinute, long huntedMs, ColdEconomy.Params economyParams)
	{
		return _coldResolver.shotFractionOf(bot, level, fullKillsPerMinute, huntedMs, economyParams);
	}

	/** Bots in or heading to each zone, counted once per resolver tick for zone capacity. */
	private Map<String, Integer> zoneOccupancy()
	{
		return _coldResolver.zoneOccupancy();
	}

	/**
	 * Unit prices a bot pays at the grocer, from the real item data: the healing potion a player of its level buys, the
	 * soulshot grade its gear tier fires, and a Scroll of Escape.
	 * @param level bot level
	 * @param gearTier bot gear tier
	 * @return the prices
	 */
	private SupplyPlanner.Prices prices(int level, int gearTier)
	{
		return prices(level, gearTier, -1);
	}

	/**
	 * As {@link #prices(int, int)}, with the spiritshot price for a mystic.
	 * @param classId bot class id (-1 for a fighter's soulshots)
	 * @return the prices
	 */
	private SupplyPlanner.Prices prices(int level, int gearTier, int classId)
	{
		final int step = _config.gearTierLevelStep();
		final int gearLevel = ((gearTier <= 0) || (step <= 0)) ? 0 : Math.min(level, gearTier * step);
		final long nextTier = (step <= 0) ? 0L : kitPrices()[LivingSupplies.gradeFor((gearTier + 1) * step)];
		return new SupplyPlanner.Prices(price(LivingSupplies.potionIdFor(level)), price(LivingSupplies.shotIdFor(classId, gearLevel)), price(LivingSupplies.SCROLL_OF_ESCAPE), nextTier);
	}

	/**
	 * What a set of gear costs at each grade, from the real item data: the median shop price of a weapon plus the median
	 * price of each armor piece (chest, legs, helmet, gloves, boots) of that grade. A gear tier upgrade costs the kit of
	 * the grade that tier reaches, so a C-grade upgrade costs millions as it does for a player. Computed once.
	 * @return prices indexed by {@link LivingSupplies#gradeFor(int)}
	 */
	private long[] kitPrices()
	{
		long[] prices = _kitPrices;
		if (prices != null)
		{
			return prices;
		}
		final String[] grades =
		{
			"NONE",
			"D",
			"C",
			"B",
			"A",
			"S"
		};
		final BodyPart[] pieces =
		{
			BodyPart.CHEST,
			BodyPart.LEGS,
			BodyPart.HEAD,
			BodyPart.GLOVES,
			BodyPart.FEET
		};
		prices = new long[grades.length];
		for (int index = 0; index < grades.length; index++)
		{
			final CrystalType grade = CrystalType.valueOf(grades[index]);
			final List<Long> weapons = new ArrayList<>();
			final Map<BodyPart, List<Long>> armor = new HashMap<>();
			for (ItemTemplate item : ItemData.getInstance().getAllItems())
			{
				if ((item == null) || (item.getCrystalType() != grade) || (item.getReferencePrice() <= 0))
				{
					continue;
				}
				if (item instanceof Weapon)
				{
					weapons.add((long) item.getReferencePrice());
				}
				else
				{
					for (BodyPart piece : pieces)
					{
						if (item.getBodyPart() == piece)
						{
							armor.computeIfAbsent(piece, key -> new ArrayList<>()).add((long) item.getReferencePrice());
						}
					}
				}
			}
			long total = median(weapons);
			for (BodyPart piece : pieces)
			{
				total += median(armor.getOrDefault(piece, List.of()));
			}
			prices[index] = total;
		}
		_kitPrices = prices;
		LOGGER.info("LivingPopulation: gear kit prices by grade (none, D, C, B, A, S): " + java.util.Arrays.toString(prices));
		return prices;
	}

	/**
	 * What one kill in a zone brings in at a level, from the real drop lists of the monsters that live there, weighted by
	 * how many of each spawn. Cached per zone, level and spoiler, since drop data and rates do not change while running.
	 * @param zoneName the bot's zone
	 * @param level the bot's level (drops fall off against monsters far below it)
	 * @param spoiler whether it also spoils its kills
	 * @return the yield per kill, or null when the zone lists no monsters (the flat formula applies)
	 */
	private DropYield.Yield zoneYield(String zoneName, int level, boolean spoiler)
	{
		return _coldResolver.zoneYield(zoneName, level, spoiler);
	}

	/**
	 * The items a kill in a zone drops that a shop buys, each with its average count per kill, from the real drop lists of
	 * the monsters there weighted by how many of each spawn. Cached per zone, level and spoiler.
	 * @param zoneName the bot's zone
	 * @param level the bot's level
	 * @param spoiler whether it also spoils its kills
	 * @return item id to count per kill, empty when the zone lists no monsters
	 */
	private Map<Integer, Double> zoneItems(String zoneName, int level, boolean spoiler)
	{
		return _coldResolver.zoneItems(zoneName, level, spoiler);
	}

	/**
	 * The weapons and armor a kill in a zone can drop, each with its chance per kill, from the real drop lists of the
	 * monsters there weighted by how many of each spawn. Cached per zone, level and spoiler.
	 * @param zoneName the bot's zone
	 * @param level the bot's level
	 * @param spoiler whether it also spoils its kills
	 * @return item id to chance per kill, empty when the zone lists no monsters
	 */
	private Map<Integer, Double> zoneGear(String zoneName, int level, boolean spoiler)
	{
		return _coldResolver.zoneGear(zoneName, level, spoiler);
	}

	/** A monster's death drop list, each entry with its group's chance (100 for an ungrouped entry). */
	private static List<DropYield.Drop> deathDrops(NpcTemplate template)
	{
		return LivingPopulationColdResolver.deathDrops(template);
	}

	/** A monster's spoil list. */
	private static List<DropYield.Drop> spoilDrops(NpcTemplate template)
	{
		return LivingPopulationColdResolver.spoilDrops(template);
	}

	/**
	 * Gives a bot from before gear was kept per slot the gear it had: the starter gear of its class at gear tier 0, else
	 * a full set of the grade its tier reached. Runs once per bot, on the resolver thread.
	 */
	private void convertGear(ColdBot bot, List<DecisionLog.Event> events)
	{
		_coldResolver.convertGear(bot, events);
	}

	/** The names of the items a bot wears, in slot order. */
	private String gearNames(Map<LivingGear.Slot, Integer> gear)
	{
		final List<String> names = new ArrayList<>();
		for (int itemId : LivingGear.items(gear))
		{
			final LivingGear.Piece piece = (_gear == null) ? null : _gear.piece(itemId);
			names.add((piece == null) ? ("item " + itemId) : piece.name());
		}
		return names.isEmpty() ? "nothing" : String.join(", ", names);
	}

	/**
	 * A class's complete skill tree from the server's skill data, as a living bot learns it (in the class's SP priority order, from the zone data file): the skills a trainer teaches
	 * and the ones given for free, with their SP cost and the price of the spellbook they need. Forgotten Scroll skills
	 * and skills of another race are left out. Cached per class.
	 * @param classId the class
	 * @return the tree, empty for an unknown class
	 */
	private List<SkillPlanner.Entry> skillTree(int classId)
	{
		return _skillTrees.computeIfAbsent(classId, id ->
		{
			final PlayerClass playerClass = PlayerClass.getPlayerClass(id);
			if (playerClass == null)
			{
				return List.of();
			}
			final List<SkillPlanner.Entry> tree = new ArrayList<>();
			for (SkillLearn learn : SkillTreeData.getInstance().getCompleteClassSkillTree(playerClass).values())
			{
				if ((!learn.isLearnedByNpc() && !learn.isAutoGet()) || learn.isLearnedByFS() || SkillTreeData.isTrainerOnly(learn.getSkillId()))
				{
					continue;
				}
				if (!learn.getRaces().isEmpty() && !learn.getRaces().contains(playerClass.getRace()))
				{
					continue;
				}
				int bookId = 0;
				long bookPrice = 0L;
				boolean unsold = false;
				for (ItemHolder item : learn.getRequiredItems())
				{
					final ItemTemplate template = ItemData.getInstance().getTemplate(item.getId());
					final long price = (template == null) ? 0L : template.getReferencePrice();
					if (price <= 0)
					{
						unsold = true;
					}
					if (bookId == 0)
					{
						bookId = item.getId();
					}
					bookPrice += price * Math.max(1, item.getCount());
				}
				final int[] rank = _combat.skillRank(id, learn.getSkillId(), learn.getSkillLevel());
				tree.add(new SkillPlanner.Entry(learn.getSkillId(), learn.getSkillLevel(), learn.getGetLevel(), learn.getLevelUpSp(), bookId, unsold ? 0L : bookPrice, learn.isAutoGet(), (rank == null) ? SkillPlanner.Entry.UNRANKED : rank[0], (rank == null) ? SkillPlanner.Entry.UNRANKED_TIER : rank[1]));
			}
			return List.copyOf(tree);
		});
	}

	/**
	 * SP a cold bot earns per point of experience in a zone: its monsters' SP over their experience, weighted by how
	 * many of each spawn there, times the server's SP rate over its XP rate. A zone without a monster list uses the
	 * average of all zones.
	 */
	private double spRatio(String zoneName)
	{
		return _coldResolver.spRatio(zoneName);
	}

	/** The server's drop rates and rules from Rates.ini, as the cold income reads them (independent group rolls: no death drop cap, as on the server). */
	private static DropYield.Rates dropRates()
	{
		return LivingPopulationColdResolver.dropRates();
	}

	/** The server's drop rates for raid and grand bosses: their own chance multiplier, drop cap per kill and level gap (DropRaid*, items and adena alike). */
	private static DropYield.Rates raidDropRates()
	{
		final DropYield.Rates rates = dropRates();
		final DropYield.Gap raidGap = new DropYield.Gap(RatesConfig.DROP_RAID_MIN_LEVEL_DIFFERENCE, RatesConfig.DROP_RAID_MAX_LEVEL_DIFFERENCE, RatesConfig.DROP_RAID_MIN_LEVEL_GAP_CHANCE);
		return new DropYield.Rates(RatesConfig.RATE_RAID_DROP_CHANCE_MULTIPLIER, RatesConfig.RATE_RAID_DROP_AMOUNT_MULTIPLIER, rates.spoilChance(), rates.spoilAmount(), rates.chanceById(), rates.amountById(), RatesConfig.DROP_GROUP_INDEPENDENT_ROLLS ? 0 : RatesConfig.DROP_MAX_OCCURRENCES_RAIDBOSS, raidGap, raidGap, rates.spoilAmountById());
	}

	/**
	 * Shop prices as a player gets them: half the item's reference price, nothing for quest or unsellable items.
	 * @param gear when set, weapons and armor are worth nothing here (they are rolled one by one instead)
	 */
	private static DropYield.Items dropItems(GearCatalog gear)
	{
		return LivingPopulationColdResolver.dropItems(gear);
	}

	private static long median(List<Long> values)
	{
		if (values.isEmpty())
		{
			return 0L;
		}
		final List<Long> sorted = new ArrayList<>(values);
		sorted.sort(null);
		return sorted.get(sorted.size() / 2);
	}

	private static long price(int itemId)
	{
		final ItemTemplate template = ItemData.getInstance().getTemplate(itemId);
		return (template == null) ? 0L : Math.max(0L, template.getReferencePrice());
	}

	private int[] humanPlayerLevels()
	{
		final List<Integer> levels = new ArrayList<>();
		for (Player player : World.getInstance().getPlayers())
		{
			// Real human players only: online, with a network client, and not a phantom (phantoms are buddy bots with
			// no client attached). FakePlayers are NPCs and never appear in the player list.
			if ((player != null) && player.isOnline() && (player.getClient() != null) && !player.isBuddyBot())
			{
				levels.add(player.getLevel());
			}
		}

		final int[] out = new int[levels.size()];
		for (int index = 0; index < out.length; index++)
		{
			out[index] = levels.get(index);
		}
		return out;
	}

	private void safeFloorGuardTick(DungeonFloorGuard floors)
	{
		if (_closing)
		{
			return;
		}
		ThreadPool.execute(() ->
		{
			try
			{
				final int sent = floors.tick();
				if (sent > 0)
				{
					LOGGER.fine("LivingPopulation: " + sent + " dungeon monster(s) above their dungeon sent back to their spawn.");
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: dungeon floor check failed: " + e.getMessage(), e);
			}
		});
	}

	private void safeMoveTick()
	{
		_lifecycle.safeMoveTick();
	}

	private void safeHandoffTick()
	{
		_lifecycle.safeHandoffTick();
	}

	/** How often the pass over the live bots looks at their parties and puts its listeners on new characters (FPC-407). */
	private static final long RELATION_TICK_MS = 10_000L;

	/** @return whether the referee has the bot free of a fight or penalty (hot PvP asks before it starts one) */
	public boolean pvpFree(long botId)
	{
		return _referee.free(botId, LivingClock.now());
	}

	/** Claims the bots at once if all are free (ids of zero or less are skipped). @return whether it did */
	public boolean pvpTryMark(long... botIds)
	{
		return _referee.tryMark(LivingClock.now(), botIds);
	}

	/** @return whether this is a real player at a game client (not a bot of any kind): PhantomManager.isRealPlayer, the one test, and a live client */
	private static boolean isHuman(Player player)
	{
		return LivingPopulationSocial.isHuman(player);
	}

	/** A whisper exchange with a living bot (FakePlayerChatManager.LivingWhisperLog): the bot remembers the player and the lines. */
	private void rememberWhisper(Player player, String botName, String playerLine, String botLine)
	{
		_social.rememberWhisper(player, botName, playerLine, botLine);
	}

	/** @param full whether living whispers send the brain every fact and all saved lines (cloud models) instead of one fact and the last few (module.ini LivingMemoryPrompt) */
	public void setMemoryPrompt(boolean full)
	{
		_social.setMemoryPrompt(full);
	}

	/**
	 * What a living bot brings to a whisper with a real player (FPC-413): its mood, style and memory for the brain, a fixed
	 * line for a big moment it has not talked about yet, and a line in its mood for when the brain gives nothing.
	 */
	private FakePlayerChatManager.LivingTalk livingTalk(Player player, String botName, boolean allowOpener)
	{
		return _social.livingTalk(player, botName, allowOpener);
	}

	private void safeRelationTick()
	{
		_lifecycle.safeRelationTick();
	}

	/** Every party a bot shares with a real player ends now (the server stops): the time together is remembered. */
	private void endPartyMemories(long now)
	{
		_social.endPartyMemories(now);
	}

	/**
	 * Revenge (hot side): a live bot that a real player or another living bot killed remembers the killer in its own list, which is on its row, so
	 * the cold side reads the same list. A real player is remembered only when it was the aggressor ({@code blamedHuman} is set only then: the
	 * bot was not flagged and not a player killer). The killer's clan earns the victim's clan a grudge (ClanGrudges, reused), and the killer's
	 * own list notes that the score is settled when the killer was the one it hunted. With corpse camping on, a bot that keeps killing the same
	 * bot waits where it will come back, and the victim gives up the zone after enough deaths.
	 */
	private void rememberKiller(long botId, Player character, Player acting, Player blamedHuman, long wall)
	{
		final Revenge.Settings settings = Revenge.settings();
		if (!settings.revenge() || (acting == null) || (acting == character) || acting.isInOlympiadMode() || acting.isInDuel() || character.isInDuel())
		{
			return;
		}
		final long killerBot = PhantomManager.getInstance().livingBotIdOf(acting);
		final boolean human = isHuman(acting);
		if (!Revenge.recordable(human, (blamedHuman != null) && !botStartedIt(botId, acting)) || (!human && (killerBot <= 0L)))
		{
			return; // a real player that did not start it, or neither a real player nor a living bot (a plain phantom): nothing to remember
		}
		if ((character.getParty() != null) && (character.getParty() == acting.getParty()))
		{
			return;
		}
		final ColdBot bot = botById(botId);
		if (bot == null)
		{
			return;
		}
		final long id = human ? acting.getObjectId() : killerBot;
		// No bot lock here: this runs on the game thread, the bot is hot (the resolver skips it), and the list and the log take their own monitors.
		// A hot victim reads the avoid state when it stands up in town and picks its next zone (ColdLife.diedHot keeps it), so it does leave the zone.
		final int deaths = bot.getRevenge().killedBy(human, id, acting.getName(), wall, settings.ttlMs());
		bot.getDecisions().add(LivingClock.now(), null, "Was killed by " + acting.getName() + (human ? "" : " (a bot)") + " (" + deaths + "x): remembers it");
		if (!human && (bot.getZone() != null) && Revenge.shouldGiveUp(settings, deaths, true))
		{
			bot.getRevenge().forget(false, id);
			ColdLife.avoidZone(bot, bot.getZone(), LivingClock.now(), _travelConfig.riskParams().avoidMs());
			bot.getDecisions().add(LivingClock.now(), null, "Gave up on " + acting.getName() + " after dying to it " + deaths + " times and leaves " + bot.getZone());
		}
		if (human)
		{
			return;
		}
		final ColdBot killer = botById(killerBot);
		if (killer == null)
		{
			return;
		}
		killer.getRevenge().forget(false, botId); // the score is settled if it was the one it hunted
		final Revenge.Entry hunted = bot.getRevenge().find(false, killerBot, wall, settings.ttlMs());
		if ((hunted != null) && Revenge.shouldCamp(settings, hunted.deaths(), true))
		{
			killer.getRevenge().startCamp(botId, wall + settings.campMs());
			killer.getDecisions().add(LivingClock.now(), null, "Waits here for " + bot.getName() + " to come back (killed it " + hunted.deaths() + "x)");
		}
		if ((bot.getClanId() > 0L) && (killer.getClanId() > 0L) && (bot.getClanId() != killer.getClanId()))
		{
			LivingClans.clanHit((int) bot.getClanId(), (int) killer.getClanId(), ClanGrudges.Hit.MEMBER_KILLED);
		}
	}

	/**
	 * FPC-740: a live bot's real kill counts toward its lifetime kills and adena earned, as a cold kill does (the panel showed 0 kills for a bot
	 * that levelled live from 1 to 12). Game thread.
	 * @param botId the bot
	 * @param adena the adena it picked up since its last kill
	 */
	public void hotKill(long botId, long adena)
	{
		final ColdBot bot = botById(botId);
		if (bot != null)
		{
			synchronized (bot)
			{
				bot.addHunting(1.0, Math.max(0L, adena));
			}
		}
	}

	/** A live bot started a fight with a real player (revenge or reacting to a flagged player): the player hitting back is not the aggressor. */
	public void botAttacked(long botId, Player target)
	{
		_botStartedAt.put(botId + ":" + target.getObjectId(), System.currentTimeMillis());
		if (_botStartedAt.size() > 2000)
		{
			final long now = System.currentTimeMillis();
			_botStartedAt.values().removeIf(at -> (now - at) > Revenge.STARTED_MS);
		}
	}

	/** @return whether this live bot attacked that real player lately (so the player did not start the fight) */
	public boolean botStartedIt(long botId, Player human)
	{
		final Long at = _botStartedAt.get(botId + ":" + human.getObjectId());
		return (at != null) && ((System.currentTimeMillis() - at) <= Revenge.STARTED_MS);
	}

	/** @return the bot a live camper waits for (0 when it is not camping) */
	public long campVictim(long botId)
	{
		final ColdBot bot = botById(botId);
		return (bot == null) ? 0L : bot.getRevenge().campVictim(System.currentTimeMillis());
	}

	/** @return who the live bot remembers killing it (still within the time they are held against), for the hot revenge scan */
	public java.util.List<Revenge.Entry> revengeEntries(long botId)
	{
		final ColdBot bot = botById(botId);
		return (bot == null) ? java.util.List.of() : bot.getRevenge().entries(System.currentTimeMillis(), Revenge.settings().ttlMs());
	}

	/** Notes a hot bot's revenge or help given in its decision log. */
	public void noteDecision(long botId, String text)
	{
		final ColdBot bot = botById(botId);
		if (bot != null)
		{
			bot.getDecisions().add(LivingClock.now(), null, text);
		}
	}

	/**
	 * A live bot that is losing a fight shouts for help: in its party chat when it is in a party, else in its clan chat (real clanmates read it;
	 * the clan's bots come through the server's clanmate defense, PhantomManager.withinDefendRange).
	 * @return whether there was a party or clan to call
	 */
	public boolean callForHelp(long botId, Player live, String attackerName)
	{
		final ColdBot bot = botById(botId);
		if (bot == null)
		{
			return false;
		}
		final org.l2jmobius.gameserver.model.groups.Party party = live.getParty();
		final Clan clan = (bot.getClanId() > 0L) ? ClanTable.getInstance().getClan((int) bot.getClanId()) : null;
		if ((party == null) && (clan == null))
		{
			return false;
		}
		final String line = LivingLines.get().pick("help.call", bot.getTraits(), Map.of("player", attackerName, "zone", (bot.getZone() == null) ? "here" : bot.getZone()), _random, System.currentTimeMillis());
		if (line != null)
		{
			if (party != null)
			{
				party.broadcastCreatureSay(new CreatureSay(live, ChatType.PARTY, bot.getName(), line), live);
			}
			else
			{
				final CreatureSay packet = new CreatureSay(live, ChatType.CLAN, bot.getName(), line);
				clan.getOnlineMembers(0).stream().filter(LivingPopulationManager::isHuman).forEach(human -> human.sendPacket(packet));
			}
		}
		bot.getDecisions().add(LivingClock.now(), null, "Called for help against " + attackerName + ((party != null) ? " in party chat" : " in clan chat"));
		return true;
	}

	/**
	 * Someone offered to resurrect a live bot (stock hook in Player.reviveRequest, FPC-407). A bot has no client to answer the
	 * confirm box, so it accepts here; when a real player raised it, the bot remembers that (once per death: the request is
	 * answered right away, so a second offer for the same death never reaches this point).
	 * @param character the dead live bot
	 * @param reviver who cast the resurrection
	 */
	public void resurrectionOffered(Player character, Player reviver)
	{
		_social.resurrectionOffered(character, reviver);
	}

	private void safeShoutTick()
	{
		_lifecycle.safeShoutTick();
	}

	/**
	 * Living bots answer shout (FPC-415, with free chat on): a real player's shout always gets one living bot's answer,
	 * picked by sociability (quiet bots rarely), and a living bot's line may get another bot's answer, each sociable bot
	 * rolling FakePlayerBotChatReplyChance, up to FakePlayerBotChatChainDepth hops, like the town fakes.
	 * @param speakerName who shouted
	 * @param text what they shouted
	 * @param human whether a real player shouted
	 * @param depth the hops so far (0 for a player's shout, 1 for the answer to a bot's own line)
	 * @return whether a living bot will answer (the town fakes then stay quiet for this shout)
	 */
	public boolean shoutReply(String speakerName, String text, boolean human, int depth)
	{
		return _social.shoutReply(speakerName, text, human, depth);
	}

	/** Shouts the bot's line to everyone, unless it died or logged off meanwhile, and lets other living bots answer it. */

	private void safeSnapshotTick()
	{
		_lifecycle.safeSnapshotTick();
	}

	/** The snapshot itself: the periodic tick, and once more at shutdown (closeForShutdown) after the resolver's last tick. */
	private final LivingPopulationSnapshot _snapshot = new LivingPopulationSnapshot(new LivingPopulationSnapshot.Host()
	{
		@Override
		public void saveClock() { LivingPopulationManager.this.saveClock(); }
		@Override
		public void sweepTownStock() throws Exception { LivingPopulationManager.this.sweepTownStock(); }
		@Override
		public void overflowTownStock() throws Exception { LivingPopulationManager.this.overflowTownStock(); }
		@Override
		public void checkRequests() throws Exception { LivingPopulationManager.this.checkRequests(); }
		@Override
		public void expireGearOrders() throws Exception { LivingPopulationManager.this.expireGearOrders(); }
		@Override
		public void timedWork() { LivingPopulationManager.this.timedWork(); }
		@Override
		public void syncShopkeepers() throws Exception { LivingPopulationManager.this.syncShopkeepers(); }
		@Override
		public void saveTownStock() throws Exception { LivingPopulationManager.this.saveTownStock(); }
		@Override
		public void saveMarket() throws Exception { LivingPopulationManager.this.saveMarket(); }
		@Override
		public void saveShotDemand() throws Exception { LivingPopulationManager.this.saveShotDemand(); }
		@Override
		public void saveBusyHours() throws Exception { LivingPopulationManager.this.saveBusyHours(); }
		@Override
		public String render()
		{
			final ExperienceData experience = ExperienceData.getInstance();
			for (ColdBot bot : _bots)
			{
				final Crafters.Trade trade = tradeOf(bot);
				bot.setCraftTrade((trade == null) ? null : trade.name().toLowerCase());
				bot.setGiveJson(_give.described(bot) ? _give.describe(bot) : null); // only the bots the monitor asked about: the snapshot stays small
			}
			String json = ColdBotStatus.render(_bots, _targetLevel, LivingClock.now(), _config.gearTierLevelStep(), equipment(), level -> Math.max(1L, experience.getExpForLevel(level + 1) - experience.getExpForLevel(level)), _config.maxLevel(), itemId ->
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				return (item == null) ? null : item.getName();
			}, clanId ->
			{
				final org.l2jmobius.gameserver.model.clan.Clan clan = org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClan((int) clanId);
				return (clan == null) ? null : clan.getName();
			});
			final LivingClans clans = _clans;
			if ((clans != null) && json.endsWith("}"))
			{
				json = json.substring(0, json.length() - 1) + ",\"clans\":" + clans.statusJson(_bots) + "}"; // the l2admin monitor's Clans tab
			}
			if (json.endsWith("}"))
			{
				json = json.substring(0, json.length() - 1) + ",\"customBots\":" + customBotsJson() + "}"; // the l2admin monitor's Custom bots page
			}
			return json;
		}
		@Override
		public void writeStatus(String json) throws IOException
		{
			final Path path = Path.of(_config.snapshotFile());
			if (path.getParent() != null)
			{
				Files.createDirectories(path.getParent());
			}
			Files.write(path, json.getBytes(StandardCharsets.UTF_8));
		}
		@Override
		public void saveWorldState()
		{
			if (_strife.roll(LivingClock.now()))
			{
				LOGGER.info("LivingPopulation: a Seal of Strife contest ended. " + _strife.summary(LivingClock.now()));
			}
			saveStrife();
			saveGearOrders();
			saveRequests();
			if ((_raids != null) && _raids.dirty())
			{
				saveRaidTimers();
			}
			if ((_raids != null) && _raids.stats().dirty())
			{
				saveRaidStats();
			}
			if (_clans != null)
			{
				_clans.flush(); // the tithes waiting for the warehouse are saved with every snapshot
				if (_clans.book().dirty())
				{
					saveClans();
				}
				if (_clans.questsDirty())
				{
					saveClanQuests();
				}
			}
			if ((_sieges != null) && _sieges.dirty())
			{
				saveSieges();
			}
		}
	}, LOGGER);

	private void writeSnapshot()
	{
		_dao.flush(); // rows held back above speed 1 (ColdBotDao.update) are written with every snapshot
		_snapshot.writeSnapshot();
	}

	/**
	 * Pays a bot or player, and records it in the economy ledger when a bot is paid.
	 * @param id who is paid
	 * @param adena how much
	 * @param flow what the payment is, for the ledger
	 * @param town where it happened, or null for the bot's own town
	 */
	private void payOwner(long owner, long adena, EconomyLedger.Flow flow, String town)
	{
		final long id = TownStock.payee(owner); // a hunter's own listing pays its hunter (FPC-537)
		if ((owner < 0L) && (adena > 0L))
		{
			// What hunters' own loot brought them, by who bought it (FPC-539).
			final EconomyLedger.Vanish sale = (flow == EconomyLedger.Flow.STORE_SALES) ? EconomyLedger.Vanish.HUNTER_TO_PLAYER : (flow == EconomyLedger.Flow.TRADER_SALES) ? EconomyLedger.Vanish.HUNTER_TO_TRADER : (flow == EconomyLedger.Flow.BOT_TRADE_IN) ? EconomyLedger.Vanish.HUNTER_TO_BOT : null;
			EconomyLedger.get().vanished(sale, town, adena);
		}
		if ((adena <= 0L) || (id == TownStock.TRADER))
		{
			if ((id == TownStock.TRADER) && (flow == EconomyLedger.Flow.BOT_TRADE_IN))
			{
				EconomyLedger.get().vanished(EconomyLedger.Vanish.TRADER_STOCK, town, adena); // a bot bought trader stock: counted for the baseline (FPC-536)
			}
			return; // the trader paid for its stock once: what a buyer pays for it leaves the bot economy
		}
		EconomyLedger.get().money(flow, botById(id), town, adena);
		payOwner(id, adena);
	}

	/**
	 * @return whether hunting spans run on 4.0 now: ColdModel 4, at any sim speed (above 1 the kills go in ColdWorld's sim-time monster ledger, not into the real monsters)
	 */
	private boolean fourHunts()
	{
		return _coldResolver.fourHunts();
	}

	/**
	 * @param model which cold model settles solo hunting: 2 (ZoneCombat, the default) or 4 (cold sim 4.0's fight loop on real monsters)
	 */
	public void setColdModel(int model)
	{
		_coldModel = (model == 4) ? 4 : 2;
		_handoff.setCarryHpMp(_coldModel == 4);
		PhantomManager.setLivingBuysCrystals(_coldModel == 4);
		ColdLife.setJudge4((_coldModel == 4) ? this::judgeFour : null);
		PhantomManager.setLivingRestPoint((_coldModel == 4) ? this::restPointOf : null);
		PhantomManager.setLivingPrefer(player ->
		{
			final long id = PhantomManager.getInstance().livingBotIdOf(player);
			final ColdBot bot = (id > 0) ? botById(id) : null;
			return (bot == null) ? java.util.Set.of() : questPrefer(bot);
		});
	}

	/** @return where a live hunting bot rests: its zone's rest point for the spot nearest it (ColdGround), or null to rest where it stands */
	private org.l2jmobius.gameserver.model.Location restPointOf(Player player)
	{
		final ColdBot bot = botById(PhantomManager.getInstance().livingBotIdOf(player));
		final ZoneCatalog.Zone zone = ((bot == null) || (bot.getZone() == null)) ? null : _catalog.zone(bot.getZone());
		if ((zone == null) || zone.spots().isEmpty())
		{
			return null;
		}
		final ZoneCatalog.Point here = new ZoneCatalog.Point(player.getX(), player.getY(), player.getZ());
		ZoneCatalog.Point spot = zone.spots().get(0);
		for (ZoneCatalog.Point candidate : zone.spots())
		{
			if (candidate.distance(here) < spot.distance(here))
			{
				spot = candidate;
			}
		}
		// Called from the hot supervise task: never build a zone's shape there (it walks the spawn table and paths); it is made
		// on a pool thread and this rest is taken where the bot stands.
		final ColdGround.Shape shape = ColdGround.peek(zone);
		if (shape == null)
		{
			org.l2jmobius.commons.threads.ThreadPool.execute(() -> ColdGround.of(zone));
			return null;
		}
		final ZoneCatalog.Point rest = shape.restOf(zone, spot);
		return (rest == null) ? null : new org.l2jmobius.gameserver.model.Location(rest.x(), rest.y(), rest.z());
	}

	/** Raid measures by cold body (its entry goes when the body falls out of _coldBodies). Guarded by ColdBody.class. */
	/** The bosses' unspawned bodies by npc id, one each for the server's life. Guarded by ColdBody.class. */
	/** Failed measures by body key and boss: {failures, last failure ms}. Guarded by ColdBody.class. */
	/** Failures of one (body key, boss) before it is left out of raids (one bad run, such as a body caught in an odd state, is not enough). */
	/** Measurements queued. Guarded by ColdBody.class. */
	/** Buff gain measurements queued, and the boss whose team they are for: one boss's gains at a time (_raidBuffedBodies). Guarded by ColdBody.class. */
	/**
	 * Bosses whose team waited on another boss's gains, oldest first, with the last time each asked: once the queue drains the oldest goes next, so a top
	 * boss whose team keeps changing cannot hold the queue forever. One that stops asking for two checks (gone, killed, no team) loses its place.
	 * Guarded by ColdBody.class.
	 */
	/** Whether a buff gain on a window that dealt nothing was logged (once). */
	/** The 4.0 shots a second a raid member's plan used, by bot (what the fight takes). */
	/** 4.0 raids: per bot whose plan has its servitor out, {crystal item, crystals a millisecond} (ColdRotation.summoned), charged by RaidHost.supplies. */
	// Static: one measuring thread per server, whichever manager started it (start() and stop() shut an old one down).
	private int _raidPendingLogged;

	/** @return the one low-priority daemon thread that plays the raid windows, off the resolver */
	private final LivingPopulationRaidRuntime _raidRuntime = new LivingPopulationRaidRuntime(new LivingPopulationRaidRuntime.Host()
	{
		@Override public ZoneCatalog catalog() { return _catalog; }
		@Override public int coldModel() { return _coldModel; }
		@Override public LivingPopulationConfig config() { return _config; }
		@Override public ColdBotDao dao() { return _dao; }
		@Override public HotColdHandoff handoff() { return _handoff; }
		@Override public RaidDirector.Config raidConfig() { return _raidConfig; }
		@Override public int raidLootPercent() { return _raidLootPercent; }
		@Override public boolean raidLootToTrader() { return _raidLootToTrader; }
		@Override public RaidDirector raids() { return _raids; }
		@Override public Random random() { return _random; }
		@Override public ShotDemand shotDemand() { return _shotDemand; }
		@Override public boolean stockSaving() { return _stockSaving; }
		@Override public ColdLife.Storage storage() { return _storage; }
		@Override public TownStock townStock() { return _townStock; }
		@Override public boolean townStockShops() { return _townStockShops; }
		@Override public TravelConfig travelConfig() { return _travelConfig; }
		@Override public WantedList wanted() { return _wanted; }
		@Override public List<org.l2jmobius.gameserver.model.skill.Skill> partyBuffsOn(ColdBot bot, List<ColdBot> party, Map<Long, List<org.l2jmobius.gameserver.model.skill.Skill>> gives) { return LivingPopulationManager.this.partyBuffsOn(bot, party, gives); }
		@Override public int shotOf(ColdBot bot, int tierStep) { return LivingPopulationManager.this.shotOf(bot, tierStep); }
		@Override public List<SkillPlanner.Entry> skillTree(int classId) { return LivingPopulationManager.this.skillTree(classId); }
		@Override public boolean specialRaidLoot(ItemTemplate item) { return LivingPopulationManager.this.specialRaidLoot(item); }
		@Override public boolean usesBlessed(ColdBot bot) { return LivingPopulationManager.this.usesBlessed(bot); }
	});

	private static java.util.concurrent.ExecutorService raidMeasurer()
	{
		return LivingPopulationRaidRuntime.raidMeasurer();
	}

	/** Stops the measuring thread (its queued jobs are dropped; a job playing now ends at its next interrupt check or when it finishes). */
	private static void stopRaidMeasurer()
	{
		LivingPopulationRaidRuntime.stopRaidMeasurer();
	}

	/** Lets a cold body go: its raid measures, pet and detached character. Hold ColdBody.class. */
	private void disposeColdBody(Player body)
	{
		_raidRuntime.disposeColdBody(body);
	}

	/**
	 * Drops a body a raid measure threw on from whichever cache holds it, so no hunt or later measure plays a body left mid-timeline (effects, MP,
	 * cooldowns as the throw left them); the next use builds it fresh. Hold ColdBody.class.
	 */
	private void dropColdBody(Player body)
	{
		_raidRuntime.dropColdBody(body);
	}

	/** @return whether this (body key, boss) failed {@link #RAID_FAIL_LIMIT} times within the bound; an expired record is forgotten. Hold ColdBody.class. */
	private boolean raidFailed(String failKey)
	{
		return _raidRuntime.raidFailed(failKey);
	}

	/**
	 * How long failures are remembered: RaidCooldownMinutes, the time the director already keeps a disbanded party's members out of raids, so a pair
	 * that keeps failing sits out as long as a party that wiped twice. A changed body (level, skills, gear, shots) has a new key and is tried at once.
	 * Never less than RAID_FAIL_LIMIT check intervals (RaidCheckMinutes): the record expires from the last failure and a pair fails at most once a
	 * pass, so a shorter bound (RaidCooldownMinutes 0, or one interval) could forget it before the strikes add up and the rule would never hold.
	 */
	private long raidFailBoundMs()
	{
		return _raidRuntime.raidFailBoundMs();
	}

	/** @return the key a bot's body and matchup rows are shared under */
	private static String coldKey(ColdBot bot, List<Integer> gear, ColdRotation.Shots shots, Map<Integer, Long> reagents, int[] newbie, int[] pet)
	{
		return LivingPopulationRaidRuntime.coldKey(bot, gear, shots, reagents, newbie, pet);
	}

	/**
	 * @return the Newbie Helper's buffs a bot has on now, for its cold body, in order
	 * shortcut: the Life Cubic for Beginners (4338) is left off the cold body (its effect summons a cubic, which a detached body does not keep), upgrade with ColdCubics reading it.
	 */
	private static int[] newbieBuffsOn(ColdBot bot)
	{
		return LivingPopulationRaidRuntime.newbieBuffsOn(bot);
	}

	/**
	 * The pet a cold bot hunts with: the first collar or flute in its bag, at the level its row keeps (started at the pet's own level the first time), while
	 * it carries the pet's food. Summoners keep to their servitors.
	 * @return {collar, level}, or null when it hunts without one
	 */
	private static int[] coldPet(ColdBot bot)
	{
		return LivingPopulationRaidRuntime.coldPet(bot);
	}

	/** @return a bot's pet as {level, total exp} from its row, or null before it has one */
	static long[] petState(ColdBot bot)
	{
		return LivingPopulationColdResolver.petState(bot);
	}

	/**
	 * What a hunting span did to a cold bot's pet: its share of the kills' experience (the owner kept ownerShare, PlayerStat.addExpAndSp) and the levels it
	 * makes (PetStat), and the food it ate, at its battle feed while fighting and its normal feed the rest of the hunt (Pet.FeedTask, one tick in 10 s).
	 */
	private void tendColdPet(ColdBot bot, int[] pet, double ownerShare, double expScale, ColdLoop.Result result, List<DecisionLog.Event> events)
	{
		_coldResolver.tendColdPet(bot, pet, ownerShare, expScale, result, events);
	}

	/** @return what opening a box is worth to a hunter of the level, in adena (see {@link LivingPopulationColdResolver#chestValue}) */
	public double chestValue(int npcId, int level)
	{
		return _coldResolver.chestValue(npcId, level);
	}

	/** @return what a chest key is worth to a bot that holds it (see {@link LivingPopulationColdResolver#chestKeyPrice}) */
	public static long chestKeyPrice(int itemId)
	{
		return LivingPopulationColdResolver.chestKeyPrice(itemId);
	}

	/** @return the Thief Keys a bot that knows Unlock wants to carry for the boxes of its zone (see {@link LivingPopulationColdResolver#chestKeysWanted}) */
	public long chestKeysWanted(ColdBot bot)
	{
		return _coldResolver.chestKeysWanted(bot);
	}

	/** In town after its shopping, a cold bot with a pet buys what its pet eats in an hour of fighting, less what it carries (PhantomManager.livingBuyPetFood's rule). */
	private static void buyColdPetFood(ColdBot bot, List<DecisionLog.Event> events)
	{
		LivingPopulationColdResolver.buyColdPetFood(bot, events);
	}

	/** In town after its shopping, a cold bot with a Dragon Bugle tops its Food for Strider up to {@link BotMounts#FOOD_STOCK}: its live character's mount eats it by itself when hungry. */
	private static void buyColdStriderFood(ColdBot bot, List<DecisionLog.Event> events)
	{
		LivingPopulationColdResolver.buyColdStriderFood(bot, events);
	}

	/** In town after its shopping, a cold bot that hunts near the Beast Farm buys the Golden Spices a tamed beast takes in an hour, when its buffs pay for them (ColdLife.spicesToBuy). */
	private static void buyColdSpices(ColdBot bot, ColdLife.Context life, List<DecisionLog.Event> events)
	{
		LivingPopulationColdResolver.buyColdSpices(bot, life, events);
	}

	/** The server's death penalty debuff and its highest level (Player.increaseDeathPenaltyBuffLevel). */
	private static final int DEATH_PENALTY_SKILL = LivingPopulationRaidRuntime.DEATH_PENALTY_SKILL;
	private static final int DEATH_PENALTY_MAX = LivingPopulationRaidRuntime.DEATH_PENALTY_MAX;

	/** @return the skill reagents a bot carries enough of (Spirit Ore, Cursed Bone ...), by item id: its body carries them, so their skills are cast */
	private static Map<Integer, Long> coldReagents(ColdBot bot)
	{
		return LivingPopulationColdResolver.coldReagents(bot);
	}

	/** @return the shots a bot has charged: soulshots or spiritshots (blessed when its row buys them), while it carries any */

	/**
	 * Builds a table as if the bot had no shots charged: the table a 4.0 hunter switches to once its shots run out mid-span (ColdLoop.Unshot). Hold
	 * ColdBody.class.
	 */
	private static <T> T unshot(java.util.function.Supplier<T> build)
	{
		return LivingPopulationColdResolver.unshot(build);
	}

	private static ColdRotation.Shots coldShots(ColdBot bot)
	{
		return LivingPopulationRaidRuntime.coldShots(bot);
	}

	/** @return the bot's matchup table on its shared body and rows (not owning the body), or null when its class has no template. Hold ColdBody.class. */
	private ColdMatchup coldTable(ColdBot bot)
	{
		return _raidRuntime.coldTable(bot);
	}

	/**
	 * The buff herbs that change how a bot fights, from those on it: a fighter's P.Atk, Atk. Spd. and critical herbs, a
	 * mystic's M.Atk and Casting Spd. ones, and Speed for both. The others make no table of their own.<br>
	 * shortcut: a fighter's Casting Spd./M.Atk herb and a mystic's physical ones are left off (one table per herb mix that
	 * matters, to keep tables few at thousands of bots); add them if a class's rotation leans on the other side.
	 * @return its table with those herbs on, or the base table when none of them matter to it. Hold ColdBody.class.
	 */
	private ColdMatchup coldHerbTable(ColdBot bot, ColdMatchup base, List<org.l2jmobius.gameserver.model.skill.Skill> herbs)
	{
		return _raidRuntime.coldHerbTable(bot, base, herbs);
	}

	/** @return the bot's matchup table with these reagents in its body's bag (its own, or a probe's). Hold ColdBody.class. */
	private ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents)
	{
		return _raidRuntime.coldTable(bot, reagents);
	}

	/**
	 * @param given the buffs its party's members keep on it (empty alone): its body and rows are kept apart under them, and they are put back on the body
	 *            whenever one has run out (a body's buffs run on the server clock)
	 * @return the bot's matchup table with these reagents in its body's bag and these buffs on it. Hold ColdBody.class.
	 */
	private ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> given)
	{
		return _raidRuntime.coldTable(bot, reagents, given);
	}

	/**
	 * @param given the buffs its party gives it
	 * @param catalog the zones
	 * @return those buffs plus its tamed beast's ({@link ColdBody#beastBuffs}) while a cold bot holds Golden Spice and hunts a Beast Farm ground (ColdLife.beastFed); a hot bot has its real beast
	 */
	List<org.l2jmobius.gameserver.model.skill.Skill> withBeastBuffs(ColdBot bot, List<org.l2jmobius.gameserver.model.skill.Skill> given, ZoneCatalog catalog)
	{
		return _raidRuntime.withBeastBuffs(bot, given, catalog);
	}

	/** @return the key its body is kept under in a body cache */
	private static String coldBodyKey(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> given)
	{
		return LivingPopulationRaidRuntime.coldBodyKey(bot, reagents, given);
	}

	/** @return the buffs given to a bot and those it took in its clan's hall (one skill id once, the party's first), for its cold body */
	private static List<org.l2jmobius.gameserver.model.skill.Skill> withHall(ColdBot bot, List<org.l2jmobius.gameserver.model.skill.Skill> given)
	{
		return LivingPopulationRaidRuntime.withHall(bot, given);
	}

	/** As above, with the Newbie Helper buffs and pet already read (the key and the body must use the same set). */
	private static String coldBodyKey(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> given, int[] newbie, int[] pet)
	{
		return LivingPopulationRaidRuntime.coldBodyKey(bot, reagents, given, newbie, pet);
	}

	/**
	 * @param bodies the body cache: _coldBodies (hunting, with rows shared in _coldRows), or _raidBuffedBodies (raid gain measuring: rows of its own,
	 *            so it pushes no hunting rows out either), or _siegeRunBodies (siege walk speeds)
	 */
	private ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> partyGiven, Map<String, Player> bodies)
	{
		return _raidRuntime.coldTable(bot, reagents, partyGiven, bodies);
	}

	/**
	 * The reagents a bot's skills would use an hour on this hunt had it any (3.0's crystals rule, for reagents): for each
	 * reagent its known active skills consume that it carries none of, a probe table with them in the bag, its casts per kill
	 * over the zone's live spawn mix, times the kills an hour this span made. Hold nothing; takes ColdBody.class.
	 * @param have the items it already has a need figure for
	 * @return item id to the count an hour (empty when it uses none, or made no kills)
	 */
	private Map<Integer, Double> reagentProbe(ColdBot bot, ZoneCatalog.Zone zone, double kills, long huntedMs, java.util.Set<Integer> have)
	{
		return _coldResolver.reagentProbe(bot, zone, kills, huntedMs, have);
	}

	/** Cold sim 4.0's judge of a zone for a bot (section 8), for ColdLife's zone choice: [score, kills an hour, adena an hour (same safety rule)], NaN score for nothing to hunt. */
	private double[] judgeFour(ColdBot bot, ZoneCatalog.Zone zone, int others, double lossPerDeath)
	{
		return _coldResolver.judgeFour(bot, zone, others, lossPerDeath);
	}

	/**
	 * What one kill of a monster brings the bot in adena: its adena and the sale value of its drops (and spoils, for a spoiler), by
	 * the server's rates and the level gap rules, valued as the hunting income values them (with gear kept per slot, weapon and
	 * armor drops are left out, as there). A Seven Signs member's seal stones count as the Ancient Adena they trade for, sold.
	 * Nothing (0) with {@code DropIncome} off, as the goal route's income. Cached per monster, level, spoiler and membership.
	 */
	private java.util.function.IntToDoubleFunction killMoney(ColdBot bot)
	{
		return _coldResolver.killMoney(bot);
	}

	/**
	 * Cold sim 4.0, one solo hunting span: the bot's body is built from its row, its matchup rows are made (or shared), and
	 * the fight loop spends the span on real monsters at its spot ({@link ColdLoop}). What it earned goes where 2.0's span
	 * sends it (the purse, the bag or the town's stock, the gear it wears), its deaths are its own, and the planning of the
	 * life step runs as before. A fight that runs past the span is paid from the next one.
	 */
	private void resolveFour(ColdBot bot, long now, long elapsed, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel)
	{
		_coldResolver.resolveFour(bot, now, elapsed, huntedMs, life, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams, topLevel);
	}

	/** What a cold bot brings to a 4.0 span besides its table: its pet, its servitor's crystals, or a knight's cubics. */
	record ColdSide(int[] pet, double petOwnerShare, int summonCrystal, double summonUpkeepPerHour, int crystalItem, long crystals)
	{
	}

	/** @return its pet, servitor and crystals on this body. Hold ColdBody.class. */
	private static ColdSide coldSide(ColdBot bot, Player body)
	{
		return LivingPopulationColdResolver.coldSide(bot, body);
	}

	/** @return where and how it starts its span: home is its zone's spot nearest to where it stands; the first potion kind it carries, in id order, as the hot bot drinks them */
	private ColdLoop.Start coldStart(ColdBot bot, Player body, ZoneCatalog.Zone zone, ColdSide side, int pack)
	{
		return _coldResolver.coldStart(bot, body, zone, side, pack);
	}

	/** @return where and how it starts a span at this spot (rest: its rest point, or null to rest where it stands; prefer: the monsters it takes first) */
	private static ColdLoop.Start coldStart(ColdBot bot, Player body, ZoneCatalog.Point here, ZoneCatalog.Point home, ZoneCatalog.Point rest, ColdSide side, int pack, java.util.Set<Integer> prefer)
	{
		return LivingPopulationColdResolver.coldStart(bot, body, here, home, rest, side, pack, prefer);
	}

	/**
	 * @return the bot's real party when 4.0 can spend its span together: two or more members, every one cold (not hot, not handed off), hunting in the
	 *         bot's zone; the bot first. Null otherwise (the party stays on 2.0).
	 */
	private List<ColdBot> coldParty(ColdBot bot)
	{
		return _coldResolver.coldParty(bot);
	}

	/**
	 * Cold sim 4.0, section 10: one span of a party of cold bots, spent together on real monsters ({@link ColdParty}), on the due bot's budget. Each member's
	 * table is on its body with the buffs the others give it (their buffs for another member or the party, {@link ColdParty#buffsOf}), the giver paying
	 * their MP. What each earned goes through {@link #applyFour} as a solo span's does, and every member is resolved at once.
	 */
	private void resolveFourParty(ColdBot bot, List<ColdBot> members, long now, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel)
	{
		_coldResolver.resolveFourParty(bot, members, now, huntedMs, life, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams, topLevel);
	}

	/** Where and how a member starts a party span, on its body. */
	interface PartyStart
	{
		ColdLoop.Start of(ColdBot member, ColdMatchup table, ColdSide side);
	}

	/**
	 * The members going into a 4.0 party span: each on its body with the buffs the others give it ({@link ColdParty#buffsOf}), with what one round of
	 * its own buffs costs. Hold ColdBody.class.
	 * @param members the members, the leader first
	 * @param starts where and how each starts
	 * @param sides filled with each member's side
	 * @param bodies filled with each member's body
	 * @return the members going, or an empty list when one of them has no table
	 */
	private List<ColdParty.Member> coldPartyGoing(List<ColdBot> members, PartyStart starts, ColdSide[] sides, Player[] bodies)
	{
		return _coldResolver.coldPartyGoing(members, starts, sides, bodies);
	}

	/**
	 * FPC-481: a hunting span that killed nothing says in the decision log why its searches came back empty (no live monster
	 * near it, all taken or fighting, out of level, too strong), so a zone where bots kill nothing can be told from a crowded one.
	 */
	private static void noKillsWhy(ColdLoop.PickTally tally, ColdLoop.Result result, ZoneCatalog.Zone zone, List<DecisionLog.Event> events)
	{
		LivingPopulationColdResolver.noKillsWhy(tally, result, zone, events);
	}

	/**
	 * A span's one roll for a cursed weapon: the first inactive one that drops goes to the given member, who leaves its party (a solo hunting span,
	 * {@link #cursedSpan}; a party span, resolveFourParty; a clan quest span, ClanQuestHost).
	 * @param by who killed: "it" or "its party"
	 */
	private void cursedDrop(ColdBot taker, double kills, int x, int y, int z, String by, List<DecisionLog.Event> events)
	{
		for (CursedWeapon cw : CursedWeaponsManager.getInstance().getCursedWeapons())
		{
			if (!cw.isActive() && (_random.nextDouble() < ColdCursed.dropChance(cw.dropRate(), kills)))
			{
				final int charId = taker.isHotLock() ? 0 : characterOf(taker); // only a cold taker: a hot one's live character would save over the rows
				if ((charId > 0) && cw.activateOffline(charId, x, y, z))
				{
					events.add(new DecisionLog.Event(null, "A monster " + by + " killed dropped " + cw.getName() + " and it took it up"));
					leavePartyForCursed(taker, events);
				}
				return;
			}
		}
	}

	/**
	 * A cold bot lost its fight on a spot: the monsters that killed it can go on to another solo cold bot hunting the same zone (setting
	 * ColdTrains, default off). That bot is rolled at its next step for a span of danger with its own death odds, so a train costs what the
	 * zone's model says a bad span costs, never more.
	 * shortcut: the trigger is a death (the cold model has no flight), and the other bot cannot flee or lose time, only die; upgrade if the model gains a flight.
	 */
	private void towTrain(ColdBot fallen, ZoneCatalog.Zone zone, long now, List<DecisionLog.Event> events)
	{
		final FlagTrainRules.Settings settings = FlagTrainRules.settings();
		if (!settings.coldTrains() || (_random.nextInt(100) >= settings.coldTrainPercent()))
		{
			return;
		}
		final List<ColdBot> mates = new ArrayList<>();
		for (ColdBot other : _bots)
		{
			if ((other != fallen) && !other.isHotLock() && (other.getParty() == 0L) && ColdLife.isHunting(other.getActivity()) && zone.name().equals(other.getZone()) && _referee.free(other.getId(), now))
			{
				mates.add(other);
			}
		}
		if (mates.isEmpty())
		{
			return;
		}
		final ColdBot victim = mates.get(_random.nextInt(mates.size()));
		if (!_referee.claim(now, List.of(victim))) // a train is a penalty: one per bot with the fights
		{
			return;
		}
		victim.addTrained(settings.coldTrainWindowMs());
		events.add(new DecisionLog.Event(null, "The monsters that killed it went on to " + victim.getName() + " in the same zone"));
	}

	/**
	 * What a 4.0 span earned goes where 2.0's span sends it (the purse, the bag or the town's stock, the gear it wears), its deaths are its own, and the
	 * planning of the life step runs as before. Solo ({@link #resolveFour}) and party ({@link #resolveFourParty}) spans alike.
	 */
	private void applyFour(ColdBot bot, ColdLoop.Result result, long now, long elapsed, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel, List<DecisionLog.Event> events, ZoneCatalog.Zone zone, Player deathBody, int[] petOut, double petOwnerShare, int summonCrystal, double summonUpkeepPerHour, Map<Integer, Integer> questShare, boolean party, int partySize)
	{
		_coldResolver.applyFour(bot, result, now, elapsed, huntedMs, life, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams, topLevel, events, zone, deathBody, petOut, petOwnerShare, summonCrystal, summonUpkeepPerHour, questShare, party, partySize);
	}

	/** Its clan's share of what a 4.0 span earned (a hunting span, applyFour, or a clan quest's span, ClanQuestHost), as on 2.0. */
	private void titheHunting(ColdBot bot, long huntAdena)
	{
		_coldResolver.titheHunting(bot, huntAdena);
	}

	/**
	 * A death's chance to raise its death penalty (Player.calculateDeathPenaltyBuffLevel: DeathPenaltyChance, scaled by its REDUCE_DEATH_PENALTY_BY_MOB, never
	 * while it has Lucky).
	 * @param body its body (null: no roll)
	 */
	private void deathPenalty(ColdBot bot, Player body, List<DecisionLog.Event> events)
	{
		_coldResolver.deathPenalty(bot, body, events);
	}

	/**
	 * What a 4.0 span earned and used goes on the bot's row as hunting puts it (applyFour, and a clan quest's spans: ClanQuestHost): experience with the
	 * director's pressure, SP, the newbie reward, adena drops, shots fired (and their demand), potions, pet, crystals and reagents used, items found (gear it
	 * may wear, the rest to its bag or the town's stock), where it stands, HP, MP and carried buffs.
	 * @param zone the hunting zone, or null for a span that is not its hunting (a clan quest's ground): its zone rates (kill, income, shots and potions an
	 *        hour, reagent needs) are then left as its hunting set them
	 * @return the adena it earned (drops, and the worth of what it found)
	 */
	private long creditFour(ColdBot bot, ColdLoop.Result result, long now, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel, List<DecisionLog.Event> events, ZoneCatalog.Zone zone, int[] petOut, double petOwnerShare, int summonCrystal, double summonUpkeepPerHour, double crystalShare)
	{
		return _coldResolver.creditFour(bot, result, now, huntedMs, life, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams, topLevel, events, zone, petOut, petOwnerShare, summonCrystal, summonUpkeepPerHour, crystalShare);
	}

	/** Adds experience to a bot's row, through its level-ups, never past the max level. */
	private static void addExp(ColdBot bot, long exp, IntToLongFunction expToNextLevel, int maxLevel)
	{
		LivingPopulationColdResolver.addExp(bot, exp, expToNextLevel, maxLevel);
	}

	/**
	 * The experience multiplier a cold bot's hunting gets (the population director's pressure and the named bots' bonus), for the same bot's kill experience
	 * while it is live, so hot and cold stay matched with them on. Read by the server's kill reward (solo and the bot's own party share).
	 * @param player the character that earns the experience
	 * @return the multiplier, 1 for anyone but a live Living Population bot (a real player or an autopilot character)
	 */
	public double hotExpMultiplier(Player player)
	{
		return _coldResolver.hotExpMultiplier(player);
	}

	/** @return the monster types a bot's class quest hunt wants (none when it is not on one) */
	private java.util.Set<Integer> questPrefer(ColdBot bot)
	{
		return _coldResolver.questPrefer(bot);
	}

	/** Bot-vs-bot spot disputes on or off (module.ini SpotDisputes), cold and hot. */
	public void setSpotDisputes(boolean enabled)
	{
		SpotDisputes.setEnabled(enabled);
	}

	/** @return whether bots dispute hunting spots with other bots (module.ini SpotDisputes) */
	public boolean spotDisputesOn()
	{
		return SpotDisputes.enabled();
	}

	private final SpotDisputes _spotDisputes = new SpotDisputes(_random, _referee);
	private long _nextSpotDisputeAt;

	/** Bots against bots over a crowded zone (cold), once per clan pass, also with clans off so clanless solos dispute too. */
	private void spotDisputePass(long now, ColdLife.Context life)
	{
		if ((life == null) || (now < _nextSpotDisputeAt))
		{
			return;
		}
		_nextSpotDisputeAt = now + LivingClans.PASS_INTERVAL_MS;
		try
		{
			_spotDisputes.pass(now, _bots, life, new SpotDisputes.Env()
			{
				@Override
				public boolean atWar(long clanA, long clanB)
				{
					return spotAtWar(clanA, clanB);
				}

				@Override
				public boolean allied(long clanA, long clanB)
				{
					final Clan a = ClanTable.getInstance().getClan((int) clanA);
					final Clan b = ClanTable.getInstance().getClan((int) clanB);
					return (a != null) && (b != null) && (a.getAllyId() != 0) && (a.getAllyId() == b.getAllyId());
				}

				@Override
				public boolean onQuest(long botId)
				{
					final LivingClans clans = _clans;
					return (clans != null) && clans.onQuest(botId);
				}

				@Override
				public boolean busy(long botId)
				{
					return _handoff.isHot(botId) || _handoff.isPartied(botId);
				}

				@Override
				public double skirmishPercent()
				{
					final ClanGrudges.Settings settings = ClanGrudges.settings();
					return settings.wars() ? settings.skirmishPercent() : 0.0;
				}

				@Override
				public boolean warFight(ColdBot winner, ColdBot loser, String zone, long fightAt)
				{
					final LivingClans clans = _clans;
					return (clans != null) && clans.warSkirmished(winner, loser, zone, fightAt, life);
				}

				@Override
				public void save(ColdBot bot)
				{
					_dao.update(bot);
				}
			});
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: the spot dispute pass failed: " + e.getMessage(), e);
		}
	}

	private static boolean spotAtWar(long clanA, long clanB)
	{
		if ((clanA <= 0) || (clanB <= 0) || (clanA == clanB))
		{
			return false;
		}
		final Clan a = ClanTable.getInstance().getClan((int) clanA);
		final Clan b = ClanTable.getInstance().getClan((int) clanB);
		return (a != null) && (b != null) && a.isAtWarWith((int) clanB) && b.isAtWarWith((int) clanA);
	}

	/**
	 * Hot: a hot living bot's ultimatum to another hot living bot over its hunting spot ran out. The other bot answers: it leaves (it avoids the zone and plans
	 * at once, so it moves to another spot through the hot life step) or fights back.
	 * @param ownerBotId the bot that defends the spot
	 * @param intruderBotId the bot on it
	 * @return {@code true} if the intruder stands and fights, {@code false} if it left, {@code null} if there is no dispute (off, not both hot living bots
	 *         outside a player's party, not in one zone by their live positions)
	 */
	public Boolean answerSpotDispute(long ownerBotId, long intruderBotId)
	{
		final ColdBot owner = botById(ownerBotId);
		final ColdBot intruder = botById(intruderBotId);
		final ColdLife.Context life = _handoff.life();
		final Map<Long, Player> live = PhantomManager.getInstance().livingPopulationPhantoms();
		final Player ownerBody = live.get(ownerBotId);
		final Player intruderBody = live.get(intruderBotId);
		if ((owner == null) || (intruder == null) || (life == null) || (life.risk() == null) || (ownerBody == null) || (intruderBody == null) || _handoff.isPartied(ownerBotId) || _handoff.isPartied(intruderBotId))
		{
			return null;
		}
		// The row's zone is null or stale for a hot bot: the zone is that of the live body.
		final ZoneCatalog.Zone ownerZone = _catalog.zoneAt(new ZoneCatalog.Point(ownerBody.getX(), ownerBody.getY(), ownerBody.getZ()), 3000);
		final ZoneCatalog.Zone intruderZone = _catalog.zoneAt(new ZoneCatalog.Point(intruderBody.getX(), intruderBody.getY(), intruderBody.getZ()), 3000);
		final SpotDisputeRules.Outcome outcome = SpotDisputes.answer(_referee, owner, intruder, (ownerZone == null) ? null : ownerZone.name(), (intruderZone == null) ? null : intruderZone.name(), spotAtWar(owner.getClanId(), intruder.getClanId()), LivingClock.now(), life.risk().avoidMs());
		if (outcome == SpotDisputeRules.Outcome.INTRUDER_YIELDS)
		{
			_handoff.planNow(intruderBotId); // a hunter in a fight does not plan on its own: it plans now and moves on
		}
		return (outcome == null) ? null : (outcome == SpotDisputeRules.Outcome.FIGHT);
	}

	/**
	 * Hot hunting 2.0: a hot living bot leaves a spot that keeps going badly (it ran from fights there, or found only fights it would lose).
	 * It stays away from the zone of its live body for an hour and plans at once, so the hot life step moves it to another spot. A zone it
	 * walked to for its class quest's monsters is kept (FPC-586), as are the newbie grounds and a bot in a party.
	 * @param botId the bot
	 * @param why what went wrong there, for its decision log
	 * @return the zone it left, or {@code null} when it stays
	 */
	public String leaveHotSpot(long botId, String why)
	{
		final ColdBot bot = botById(botId);
		final Player body = PhantomManager.getInstance().livingPopulationPhantoms().get(botId);
		if ((bot == null) || (body == null) || !bot.isHotLock() || _handoff.isPartied(botId))
		{
			return null;
		}
		// FPC-769: the zone it hunts in, as its plan names it. The zone nearest its body can be another one (Cruma Tower: Area 5 hunted from the
		// floor below, nearest Cruma Tower (Lower Floors): Area 4): avoiding only that one left its plan where it was, and two bots
		// "left" the same spot every two minutes all night. The nearest zone is avoided too when it is another one.
		final ZoneCatalog.Zone hunted = (bot.getZone() == null) ? null : _catalog.zone(bot.getZone());
		final ZoneCatalog.Zone near = _catalog.zoneAt(new ZoneCatalog.Point(body.getX(), body.getY(), body.getZ()), 3000);
		final ZoneCatalog.Zone zone = (hunted != null) ? hunted : near;
		if ((zone == null) || zone.isStarter() || (ColdLife.questHome(bot, zone, _quests, _catalog) != null))
		{
			return null;
		}
		final long now = LivingClock.now();
		// No ColdBot lock, as answerSpotDispute: a hot bot's row is not resolved while it is hot, and planNow hands the plan to the resolver.
		ColdLife.avoidZone(bot, zone.name(), now, HotFightRules.SPOT_AVOID_MS);
		if ((near != null) && (near != zone) && !near.isStarter() && (ColdLife.questHome(bot, near, _quests, _catalog) == null))
		{
			ColdLife.avoidZone(bot, near.name(), now, HotFightRules.SPOT_AVOID_MS);
		}
		bot.getDecisions().add(now, null, "Left its hunting spot in " + zone.name() + ": it " + why + ". Stays away for an hour");
		bot.setUpdatedAt(now);
		_handoff.planNow(botId);
		return zone.name();
	}

	/**
	 * @param botId a living bot
	 * @return the zone it hunts in (the hot hunting log names it), or null
	 */
	public String huntingZoneOf(long botId)
	{
		final ColdBot bot = botById(botId);
		return (bot == null) ? null : bot.getZone();
	}

	/** @return the bot with this id, or null when it is not in the population (a real player, say) */
	private ColdBot botById(long id)
	{
		for (ColdBot bot : _bots)
		{
			if (bot.getId() == id)
			{
				return bot;
			}
		}
		return null;
	}

	/** Pays a bot the adena for items of its that sold in a town shop: on its character when it is in the world, else on its row. */
	private void payOwner(long owner, long adena)
	{
		final long id = TownStock.payee(owner); // a hunter's own listing pays its hunter (FPC-537)
		if (id == TownStock.TRADER)
		{
			return;
		}
		if (_handoff.payHot(id, adena))
		{
			return;
		}
		for (ColdBot bot : _bots)
		{
			if (bot.getId() == id)
			{
				// A cold bot's adena is read and written by its resolve on the population thread without a lock, so a payment
				// from another thread (a player buying from a shop) is handed to that thread instead of racing it.
				final ScheduledExecutorService executor = _executor;
				if ((executor != null) && (Thread.currentThread() != _resolverThread))
				{
					try
					{
						executor.execute(() -> payOwner(id, adena));
						return;
					}
					catch (RejectedExecutionException e)
					{
						// stopping: pay it here
					}
				}
				synchronized (bot)
				{
					bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + adena));
				}
				return;
			}
		}
		final Player player = World.getInstance().getPlayer((int) id); // a real player (a refund, say)
		if (player != null)
		{
			player.addAdena(ItemProcessType.REWARD, (int) Math.min(Integer.MAX_VALUE, Math.max(0L, adena)), null, true);
		}
	}

	/**
	 * Clears out a share of the unsold town stock for the time since the last sweep and pays the owners the vendor price
	 * for it. Only while bots keep their loot as a value (BotItems off): with real items, stock stays until it is bought.
	 */
	private void sweepTownStock()
	{
		final long now = LivingClock.now();
		final long last = _lastStockSweep;
		_lastStockSweep = now;
		if ((last == 0) || (now <= last))
		{
			return;
		}
		if (_storage != null)
		{
			matureHunterListings(now);
			return; // bots keep real items: town stock stays until someone buys it
		}
		final double hours = (now - last) / 3_600_000.0;
		for (TownStock.Listing gone : _townStock.decay(1.0 - Math.pow(0.5, hours / _stockHalfLifeHours), _random, keepItems()))
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(gone.itemId());
			final long value = gone.count() * ((item == null) ? 0L : Math.max(0L, item.getReferencePrice() / 2L));
			payOwner(gone.owner(), value, EconomyLedger.Flow.STOCK_CLEARED, gone.town());
			EconomyLedger.get().move(EconomyLedger.Move.CLEARED, gone.town(), gone.itemId(), gone.count(), value);
		}
	}

	/**
	 * One raw-material recipe a crafter can refine with (Coke from Coal and Charcoal, Steel from Iron Ore and Varnish).
	 * @param productId the intermediate material
	 * @param perCraft how many one craft makes
	 * @param ingredients item id to how many one craft takes
	 * @param craftLevel the Create Item level it needs
	 */
	private record RefineRecipe(int productId, int perCraft, Map<Integer, Integer> ingredients, int craftLevel)
	{
	}

	private volatile Map<Integer, RefineRecipe> _refineRecipes;

	/** @return the dwarven recipe that makes a material (not gear) from priced ingredients, the lowest craft level first; null when none does */
	private RefineRecipe refineRecipe(int productId)
	{
		Map<Integer, RefineRecipe> recipes = _refineRecipes;
		if (recipes == null)
		{
			recipes = new HashMap<>();
			for (org.l2jmobius.gameserver.model.item.recipe.RecipeList recipe : org.l2jmobius.gameserver.data.xml.RecipeData.getInstance().getAllRecipes())
			{
				final ItemTemplate product = ItemData.getInstance().getTemplate(recipe.getItemId());
				if (!recipe.isDwarvenRecipe() || (product == null) || product.isEquipable() || (product.getReferencePrice() <= 0))
				{
					continue;
				}
				final Map<Integer, Integer> ingredients = new java.util.LinkedHashMap<>();
				boolean priced = true;
				for (org.l2jmobius.gameserver.data.holders.RecipeHolder part : recipe.getRecipes())
				{
					final ItemTemplate item = ItemData.getInstance().getTemplate(part.getItemId());
					priced &= (item != null) && (item.getReferencePrice() > 0) && (part.getItemId() != product.getId());
					ingredients.merge(part.getItemId(), part.getQuantity(), Integer::sum);
				}
				final RefineRecipe old = recipes.get(product.getId());
				if (priced && !ingredients.isEmpty() && ((old == null) || (recipe.getLevel() < old.craftLevel())))
				{
					recipes.put(product.getId(), new RefineRecipe(product.getId(), Math.max(1, recipe.getCount()), Map.copyOf(ingredients), recipe.getLevel()));
				}
			}
			if (!recipes.isEmpty())
			{
				_refineRecipes = recipes;
			}
		}
		return recipes.get(productId);
	}

	/**
	 * The bots' buy orders, once per sim tick (FPC-539): orders that ran out give their adena back, crafters turn their
	 * wants into orders (the raw materials, with a refining plan, when they can make the wanted material themselves), open
	 * orders buy what the open town stock holds, and refining plans whose materials all arrived are crafted. Runs on the
	 * population thread, which owns the cold bots' adena.
	 * @param now the living time
	 */
	private void runBuyOrders(long now)
	{
		final ScheduledExecutorService executor = _executor;
		if ((executor != null) && (_resolverThread != null) && (Thread.currentThread() != _resolverThread))
		{
			try
			{
				executor.execute(() -> runBuyOrders(now));
			}
			catch (RejectedExecutionException e)
			{
				// stopping: the next start runs it
			}
			return;
		}
		try
		{
			_storeVisits.plan(now); // FPC-599
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: store visit planning failed: " + e.getMessage(), e);
		}
		final Set<Long> present = new HashSet<>();
		_bots.forEach(bot -> present.add(bot.getId()));
		for (long buyer : _buyOrders.buyers())
		{
			if (!present.contains(buyer) && !BuyOrders.isPlayer(buyer)) // a player's orders stay while it is offline (FPC-598)
			{
				_buyOrders.cancel(buyer); // a bot no longer in the world (removed, or a reset before this was saved): nothing is paid back to it
			}
		}
		final List<TownStock.Listing> released = _townStock.releaseHeld(id -> !present.contains(id) && !BuyOrders.isPlayer(id)); // a player's goods wait for it (FPC-598) // what was held for them goes to the trader (FPC-592)
		if (!released.isEmpty())
		{
			LOGGER.info("LivingPopulation: " + released.size() + " stock line(s) held for bots that are gone went to the town traders.");
		}
		for (BuyOrders.Order gone : _buyOrders.expire(now))
		{
			if (BuyOrders.isPlayer(gone.buyer()))
			{
				// A player's order ran out (FPC-598): what is left goes back, on its next login when it is offline.
				_orders.refund(BuyOrders.playerOf(gone.buyer()), gone.locked());
				tell(BuyOrders.playerOf(gone.buyer()), "Your buy order for " + DecisionLog.num(gone.count()) + " " + itemName(gone.itemId()) + " in " + gone.town() + " ran out: " + DecisionLog.num(gone.locked()) + " adena came back.");
				continue;
			}
			payOwner(gone.buyer(), gone.locked(), EconomyLedger.Flow.ORDER_REFUNDS, gone.town());
			final ColdBot buyer = botById(gone.buyer());
			if (buyer != null)
			{
				buyer.getDecisions().add(now, null, "Its buy order for " + DecisionLog.num(gone.count()) + " " + itemName(gone.itemId()) + " in " + gone.town() + " ran out unfilled: " + DecisionLog.num(gone.locked()) + " adena came back" + (BuyOrders.isGear(gone) ? ". Buys it the old way for now" : ""));
			}
		}
		for (BuyOrders.Refine plan : _buyOrders.refines())
		{
			// A plan whose orders all ran out and whose materials are not all here is dropped (what did arrive stays the crafter's).
			final boolean ordering = _buyOrders.orders().stream().anyMatch(order -> (order.buyer() == plan.crafter()) && plan.ingredients().containsKey(order.itemId()));
			if (!ordering && (BuyOrders.craftable(plan.ingredients(), ownStock(plan.town(), TownStock.held(plan.crafter()), plan.ingredients()), plan.crafts()) < 1L)) // what its orders brought is held for it (FPC-592)
			{
				_buyOrders.refined(plan, plan.crafts());
			}
		}
		if (!_buyOrdersOn || (_storage == null) || !_townStockShops || !_stockSaving)
		{
			return; // off: what is open still runs out and pays back above
		}
		postBuyOrders(now);
		fillOrdersFromStock(now);
		refineMaterials(now);
	}

	/** @return whether a seller sells into an order: a player's order only when it pays at least what the trader would (FPC-598) */
	private boolean sellsIntoOrder(BuyOrders.Order order)
	{
		final ColdLife.Storage storage = _storage;
		return !BuyOrders.isPlayer(order.buyer()) || (storage == null) || (order.price() >= storage.traderPrice(order.itemId()));
	}

	/** Players' buy orders (FPC-598). */
	private final PlayerBuyOrders _playerOrders = new PlayerBuyOrders(new PlayerBuyOrders.Host()
	{
		@Override
		public BuyOrders book()
		{
			return _buyOrders;
		}

		@Override
		public TownStock townStock()
		{
			return _townStock;
		}

		@Override
		public ZoneCatalog catalog()
		{
			return _catalog;
		}

		@Override
		public boolean ordersRun()
		{
			return _buyOrdersOn && (_storage != null) && _townStockShops && _stockSaving;
		}

		@Override
		public long vendorPrice(int itemId)
		{
			final GearCatalog gear = _gear;
			return (gear == null) ? 0L : gear.vendorPrice(itemId);
		}

		@Override
		public void refund(int objectId, long adena)
		{
			_orders.refund(objectId, adena);
		}
	});

	/**
	 * @param on PlayerBuyOrders
	 * @param max PlayerBuyOrderMax
	 * @param hours PlayerBuyOrderHours
	 */
	/** @param price TraderMinItemPrice: cheap loot nobody wants goes to the NPC vendor instead of the town's stalls */
	public void setTraderMinItemPrice(long price)
	{
		_traderMinItemPrice = Math.max(0L, price);
	}

	public void setPlayerBuyOrders(boolean on, int max, double hours)
	{
		_playerOrders.configure(on, max, hours);
	}

	/**
	 * FPC-599: bots staying in a town go live to buy at players' sell stores for their buy orders, and to sell into
	 * players' buy stores from their own listings there.
	 * @param on BotsAtPlayerStores
	 */
	public void setBotsAtPlayerStores(boolean on)
	{
		_storeVisits.configure(on);
		_handoff.setStoreVisitor(on ? _storeVisits : null);
	}

	/**
	 * FPC-883 to FPC-887: how bots pace their visits to players' stores.
	 * @param targetHours StoreTargetHours: about how long a store whose goods bots want takes to clear (1 to 48)
	 * @param atOnce StoreVisitsAtOnce: the most bot visits under way at once
	 * @param haggleMin StoreHaggleMinPercent: how far over its order's price a bot buys on a fresh order
	 * @param haggleMax StoreHaggleMaxPercent: and on an order that waited a day
	 * @param discountMax StoreSellDiscountPercent: how far under the trader's price a bot sells loot that waited its whole listing time
	 * @param allTowns StoreVisitsAllTowns: bots in other towns take the gatekeeper over when the deal pays
	 * @param supplies StoreSupplyBuyers: bots buy the shots and arrows they fire at players' stores
	 * @param warehouse StoreWarehouseSellers: bots sell spare loot from their warehouse into players' buy stores
	 */
	public void setStorePacing(double targetHours, int atOnce, int haggleMin, int haggleMax, int discountMax, boolean allTowns, boolean supplies, boolean warehouse)
	{
		_storeVisits.configure(new StorePacing.Params(Math.round(Math.max(1.0, Math.min(48.0, targetHours)) * 3_600_000.0), haggleMin, haggleMax, discountMax), atOnce, allTowns, supplies, warehouse);
	}

	/** FPC-885: what bots make of a player's store, for the Market tab (null when it keeps none they trade at). */
	StoreVisits.StoreInfo storeInfo(int objectId)
	{
		return _storeVisits.info(objectId);
	}

	/** @return the file that keeps each player store's pace and the bots on their way (FPC-889), next to the snapshot */
	private Path storeVisitsFile()
	{
		return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-storevisits.txt");
	}

	/** FPC-889: reads each player store's pace back; a missing file is no store seen yet. */
	private void loadStoreVisits()
	{
		try
		{
			final Path file = storeVisitsFile();
			_storeVisits.decode(Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : "");
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the store visits file: " + e.getMessage(), e);
		}
	}

	/** FPC-889: writes each player store's pace through a temporary file, when it changed. */
	private void saveStoreVisits()
	{
		if (!_storeVisits.dirty())
		{
			return;
		}
		try
		{
			final Path file = storeVisitsFile();
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			final Path temp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.write(temp, _storeVisits.encode().getBytes(StandardCharsets.UTF_8));
			Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the store visits: " + e.getMessage(), e);
		}
	}

	/** Books goods a bot's order bought at a player's store, as an order filled from stock is booked. Resolver thread. */
	private void storeVisitDelivered(BuyOrders.Fill fill)
	{
		final ScheduledExecutorService executor = _executor;
		if ((executor != null) && (_resolverThread != null) && (Thread.currentThread() != _resolverThread))
		{
			try
			{
				executor.execute(() -> storeVisitDelivered(fill));
			}
			catch (RejectedExecutionException e)
			{
				LOGGER.warning("LivingPopulation: goods a bot bought at a player's store were lost while stopping: " + fill.count() + " of item " + fill.order().itemId());
			}
			return;
		}
		final BuyOrders.Order order = fill.order();
		_townStock.add(order.town(), TownStock.held(order.buyer()), order.itemId(), fill.count()); // held for the buyer alone, as an order fill (FPC-588)
		EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_ORDERS, order.town(), order.itemId(), fill.count(), fill.paid());
		if (!BuyOrders.isGear(order))
		{
			_wanted.fillFor(order.buyer(), order.itemId(), fill.count());
		}
	}

	/** @return an item's name, or "item id" when it has none */
	private static String itemName(int itemId)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		return (item == null) ? ("item " + itemId) : item.getName();
	}

	/** @return how many of each item an owner holds in a town */
	private Map<Integer, Long> ownStock(String town, long owner, Map<Integer, Integer> items)
	{
		final Map<Integer, Long> have = new HashMap<>();
		items.keySet().forEach(itemId -> have.put(itemId, _townStock.count(town, owner, itemId)));
		return have;
	}

	/** Crafters turn what they want into buy orders, paying the held adena out of their purse now. */
	private void postBuyOrders(long now)
	{
		for (WantedList.Entry want : _wanted.entries())
		{
			if (want.recipe() || (want.wantedBy() == SERVER_WANT) || (want.remaining() < 1L))
			{
				continue;
			}
			final ColdBot crafter = botById(want.wantedBy());
			if ((crafter == null) || crafter.isHotLock() || (tradeOf(crafter) == null))
			{
				continue; // a live crafter's purse is its character's: it orders once it is cold again
			}
			final String town = want.town();
			final Map<Integer, Long> needs = new java.util.LinkedHashMap<>();
			final long held = _buyOrders.locked(crafter.getId()); // what its orders hold counts against the share it may put in
			long budget = Math.max(0L, (((crafter.getAdena() + held) * _buyOrderBudgetPercent) / 100L) - held);
			final RefineRecipe refine = refineRecipe(want.itemId());
			if ((refine != null) && (refine.craftLevel() <= GearCrafting.craftLevelFor(crafter.getLevel())))
			{
				// It can make the wanted material itself: it orders the raw materials for the crafts not planned yet, as many as it can pay for.
				long crafts = ((want.remaining() + refine.perCraft()) - 1L) / refine.perCraft();
				crafts -= _buyOrders.planned(crafter.getId(), want.itemId());
				long perCraft = 0L;
				for (Map.Entry<Integer, Integer> part : refine.ingredients().entrySet())
				{
					perCraft += part.getValue() * orderPrice(part.getKey());
				}
				crafts = (perCraft <= 0L) ? 0L : Math.min(crafts, budget / perCraft);
				if (crafts < 1L)
				{
					continue;
				}
				for (Map.Entry<Integer, Integer> part : refine.ingredients().entrySet())
				{
					needs.merge(part.getKey(), part.getValue() * crafts, Long::sum);
				}
				_buyOrders.plan(new BuyOrders.Refine(crafter.getId(), town, refine.productId(), refine.perCraft(), refine.ingredients(), crafts));
				crafter.getDecisions().add(now, null, "Plans to make " + DecisionLog.num(crafts * refine.perCraft()) + " " + itemName(refine.productId()) + " in " + town + " from raw materials it orders");
			}
			else
			{
				needs.put(want.itemId(), want.remaining() - _buyOrders.open(crafter.getId(), want.itemId()));
			}
			for (Map.Entry<Integer, Long> need : needs.entrySet())
			{
				final long price = orderPrice(need.getKey());
				final long count = (price <= 0L) ? 0L : Math.min(need.getValue(), budget / price);
				if (count < 1L)
				{
					continue;
				}
				final long cost = count * price;
				synchronized (crafter)
				{
					if (crafter.getAdena() < cost)
					{
						continue;
					}
					crafter.setAdena(crafter.getAdena() - cost);
				}
				budget -= cost;
				_buyOrders.post(crafter.getId(), town, need.getKey(), want.productId(), count, price, now, Math.round(_buyOrderHours * 3_600_000.0));
				EconomyLedger.get().money(EconomyLedger.Flow.BUY_ORDERS, crafter, town, cost);
				crafter.getDecisions().add(now, null, "Posted a buy order in " + town + " for " + DecisionLog.num(count) + " " + itemName(need.getKey()) + " at " + DecisionLog.num(price) + " each (" + DecisionLog.num(cost) + " adena held)");
			}
		}
	}

	/** @return what a buy order pays for one of an item: OrderPricePercent of its reference price (moved by the market, FPC-538), 0 when it has none */
	private long orderPrice(int itemId)
	{
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		return ((item == null) || (item.getReferencePrice() <= 0)) ? 0L : marketPrice(itemId, Math.max(1L, (item.getReferencePrice() * (long) _buyOrderPricePercent) / 100L));
	}

	/**
	 * Market prices (FPC-538): moves the price of town stock with what sells and what sits.
	 * @param on MarketPrices
	 * @param reviewHours MarketReviewHours: how often prices are reviewed (living clock)
	 * @param stepPercent MarketStepPercent: how far a price moves in one review
	 * @param maxPercent MarketMaxPercent: the highest price of an item no NPC shop sells, in percent of today's price
	 */
	public void setMarketPrices(boolean on, double reviewHours, int stepPercent, int maxPercent)
	{
		_marketPrices = on;
		_marketReviewHours = Math.max(0.1, reviewHours);
		_marketStep = Math.max(0, Math.min(50, stepPercent)) / 100.0;
		_marketMaxPercent = Math.max(100, maxPercent);
	}

	/**
	 * @param base what one of the item costs without the market (today's price at this sale)
	 * @return the price the market asks: base moved by the item's factor, never under what the trader pays and never over the NPC
	 *         shop price (or MarketMaxPercent of base for an item no shop sells); base itself while the market is off, and for shots
	 */
	long marketPrice(int itemId, long base)
	{
		final long price = movedPrice(itemId, base);
		final GearCatalog gear = _gear;
		return ((gear == null) || (price <= 0L)) ? price : gear.capSecondHand(itemId, price); // no grade armor and jewelry never cost more than the NPC exchange route (ArmorRules.Graph.cap)
	}

	private long movedPrice(int itemId, long base)
	{
		if (!_marketPrices || (base <= 0L) || (ShotCrafting.byShot(itemId) != null))
		{
			return base;
		}
		final double factor = _market.factor(itemId);
		if (factor == 1.0)
		{
			return base;
		}
		final ColdLife.Storage storage = _storage;
		final GearCatalog gear = _gear;
		final long shop = (gear == null) ? 0L : gear.vendorPrice(itemId);
		return MarketPrices.price(base, factor, (storage == null) ? 0L : storage.traderPrice(itemId), (shop > 0L) ? shop : ((base * _marketMaxPercent) / 100L));
	}

	/** @return the market factor of an item for the player stores' own pricing (1.0 while the market is off, and for shots) */
	double marketFactor(int itemId)
	{
		return (!_marketPrices || (ShotCrafting.byShot(itemId) != null)) ? 1.0 : _market.factor(itemId);
	}

	/** Reviews the market prices every MarketReviewHours (FPC-538): what sat unsold gets cheaper, what sold out or is wanted dearer. */
	private void reviewMarket(long now)
	{
		if (!_marketPrices || !_market.due(now, Math.round(_marketReviewHours * 3_600_000.0)))
		{
			return;
		}
		final ColdLife.Storage storage = _storage;
		final GearCatalog gear = _gear;
		if (storage == null)
		{
			return;
		}
		// Supply is what every bot may buy (the trader's stock and the hunters' listings), never a crafter's own or a held piece (FPC-589).
		final Set<Integer> stocked = new HashSet<>();
		_townStock.marketItems().forEach((itemId, count) ->
		{
			if (count > 0L)
			{
				stocked.add(itemId);
			}
		});
		final Set<Integer> wanted = new HashSet<>();
		_buyOrders.orders().forEach(order -> wanted.add(order.itemId()));
		final int moves = _market.review(stocked, wanted, _marketStep, itemId ->
		{
			if (ShotCrafting.byShot(itemId) != null)
			{
				return null; // shots keep the Merchant's own pricing and the shot stalls
			}
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			final long base = Math.max(storage.traderPrice(itemId), (item == null) ? 0L : item.getReferencePrice());
			if (base <= 0L)
			{
				return null;
			}
			final long shop = (gear == null) ? 0L : gear.vendorPrice(itemId);
			final long ceiling = (shop > 0L) ? shop : ((base * _marketMaxPercent) / 100L);
			return new double[]
			{
				storage.traderPrice(itemId) / (double) base,
				ceiling / (double) base
			};
		}, now);
		_stateFiles.saveMarketPrices();
		if (moves > 0)
		{
			_killMoney.clear(); // swept items are valued at the market price: zone income is worked out again at the new prices
		}
		LOGGER.info("LivingPopulation: market review moved " + moves + " price(s); " + _market.factors().size() + " item(s) off today's price.");
	}

	/**
	 * Open orders buy what the open town stock holds (the hunters' listings first, then the trader's), in every town. The
	 * owners are paid from the held adena and the items go into the buyer's town under its name.
	 */
	private void fillOrdersFromStock(long now)
	{
		final Map<Integer, Long> reserved = _orders.requests().reserved(-1L); // what players' requests set aside is never sold to a bot
		final Set<Integer> items = new java.util.TreeSet<>();
		_buyOrders.orders().forEach(order -> items.add(order.itemId()));
		final Set<String> towns = _townStock.totals().keySet(); // FPC-701: read once, not once per ordered item (each read walks every listing)
		for (int itemId : items)
		{
			for (String town : towns)
			{
				final long free = _townStock.marketCount(town, itemId) - reserved.getOrDefault(itemId, 0L);
				if (free < 1L)
				{
					continue;
				}
				for (BuyOrders.Fill fill : _buyOrders.fill(itemId, free, 0L, this::sellsIntoOrder))
				{
					final List<TownStock.Listing> taken = _townStock.takeMarket(town, itemId, fill.count());
					if (taken == null)
					{
						_buyOrders.undo(List.of(fill));
						continue;
					}
					final List<Long> shares = TownStock.shares(taken, fill.paid());
					for (int i = 0; i < taken.size(); i++)
					{
						final long owner = taken.get(i).owner();
						if ((owner < 0L) && (shares.get(i) > 0L))
						{
							// A hunter's listing sold into an order: paid as other bots pay, counted as an order sale.
							EconomyLedger.get().vanished(EconomyLedger.Vanish.HUNTER_TO_ORDER, town, shares.get(i));
							EconomyLedger.get().money(EconomyLedger.Flow.BOT_TRADE_IN, botById(TownStock.payee(owner)), town, shares.get(i));
							payOwner(owner, shares.get(i));
						}
						else
						{
							payOwner(owner, shares.get(i), EconomyLedger.Flow.BOT_TRADE_IN, town);
						}
					}
					_townStock.add(fill.order().town(), TownStock.held(fill.order().buyer()), itemId, fill.count()); // held for the buyer alone (FPC-588)
					EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, town, itemId, fill.count(), fill.paid());
					EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_ORDERS, fill.order().town(), itemId, fill.count(), fill.paid());
					if (!BuyOrders.isGear(fill.order()))
					{
						_wanted.fillFor(fill.order().buyer(), itemId, fill.count()); // the buyer's own want, not a gear wish order (FPC-540, FPC-590)
					}
					else
					{
						EconomyLedger.get().vanished(EconomyLedger.Vanish.GEAR_FROM_BOTS, fill.order().town(), fill.paid()); // a gear wish order filled (FPC-540)
					}
					final ColdBot buyer = botById(fill.order().buyer());
					if (buyer != null)
					{
						buyer.getDecisions().add(now, null, "Its buy order took " + DecisionLog.num(fill.count()) + " " + itemName(itemId) + " from the " + town + " stock for " + DecisionLog.num(fill.paid()) + " adena (delivered to " + fill.order().town() + ")");
					}
				}
			}
		}
		if (!items.isEmpty())
		{
			syncShopkeepers();
		}
	}

	/** Crafts the refining plans whose raw materials have all arrived in the crafter's town. */
	private void refineMaterials(long now)
	{
		for (BuyOrders.Refine plan : _buyOrders.refines())
		{
			final long crafts = BuyOrders.craftable(plan.ingredients(), ownStock(plan.town(), TownStock.held(plan.crafter()), plan.ingredients()), plan.crafts());
			if (crafts < 1L)
			{
				continue;
			}
			final List<TownStock.Listing> used = new ArrayList<>();
			boolean ok = true;
			for (Map.Entry<Integer, Integer> part : plan.ingredients().entrySet())
			{
				final List<TownStock.Listing> taken = _townStock.take(plan.town(), TownStock.held(plan.crafter()), part.getKey(), part.getValue() * crafts);
				if (taken == null)
				{
					ok = false;
					break;
				}
				used.addAll(taken);
			}
			if (!ok)
			{
				_townStock.restore(used);
				continue;
			}
			final long made = crafts * plan.perCraft();
			_townStock.add(plan.town(), TownStock.held(plan.crafter()), plan.productId(), made); // held for the crafter, like what its orders brought (FPC-588)
			_buyOrders.refined(plan, crafts);
			_wanted.fillFor(plan.crafter(), plan.productId(), made); // FPC-590
			used.forEach(part -> EconomyLedger.get().move(EconomyLedger.Move.REFINE_USED, part.town(), part.itemId(), part.count(), 0L));
			EconomyLedger.get().move(EconomyLedger.Move.REFINED, plan.town(), plan.productId(), made, 0L);
			final ColdBot crafter = botById(plan.crafter());
			if (crafter != null)
			{
				crafter.getDecisions().add(now, null, "Refined " + DecisionLog.num(made) + " " + itemName(plan.productId()) + " in " + plan.town() + " from the raw materials its buy orders brought");
			}
		}
	}

	/** @return the open buy orders for the Market view: how many, the adena they hold, the biggest of them and the refining plans */
	String buyOrdersJson()
	{
		final List<BuyOrders.Order> open = _buyOrders.orders();
		final StringBuilder sb = new StringBuilder();
		sb.append("{\"on\":").append(_buyOrdersOn).append(",\"open\":").append(open.size()).append(",\"locked\":").append(_buyOrders.locked()).append(",\"orders\":[");
		open.sort(java.util.Comparator.comparingLong(BuyOrders.Order::locked).reversed());
		for (int i = 0; i < Math.min(500, open.size()); i++) // up to 500, the most adena first: the Market view lists them in a scrolling box
		{
			final BuyOrders.Order order = open.get(i);
			final ColdBot buyer = botById(order.buyer());
			sb.append((i == 0) ? "" : ",").append("{\"item\":").append(order.itemId()).append(",\"name\":\"").append(jsonText(itemName(order.itemId()))).append("\",\"count\":").append(order.count()).append(",\"price\":").append(order.price()).append(",\"town\":\"").append(jsonText(order.town())).append("\",\"buyer\":\"").append(jsonText((buyer == null) ? String.valueOf(order.buyer()) : buyer.getName())).append("\",\"expires\":").append(order.expires()).append('}');
		}
		sb.append("],\"refines\":[");
		final List<BuyOrders.Refine> refines = _buyOrders.refines();
		for (int i = 0; i < refines.size(); i++)
		{
			final BuyOrders.Refine plan = refines.get(i);
			final ColdBot crafter = botById(plan.crafter());
			sb.append((i == 0) ? "" : ",").append("{\"item\":").append(plan.productId()).append(",\"name\":\"").append(jsonText(itemName(plan.productId()))).append("\",\"count\":").append(plan.crafts() * plan.perCraft()).append(",\"town\":\"").append(jsonText(plan.town())).append("\",\"crafter\":\"").append(jsonText((crafter == null) ? String.valueOf(plan.crafter()) : crafter.getName())).append("\"}");
		}
		sb.append("]}");
		return sb.toString();
	}

	/** @return the market prices for the Market view (FPC-538): the switch, the last review and up to 300 items off today's price, the furthest first */
	String marketPricesJson()
	{
		final ColdLife.Storage storage = _storage;
		final List<Map.Entry<Integer, Double>> moved = new ArrayList<>(_market.factors().entrySet());
		moved.sort(java.util.Comparator.comparingDouble((Map.Entry<Integer, Double> entry) -> Math.abs(Math.log(entry.getValue()))).reversed());
		final StringBuilder sb = new StringBuilder();
		sb.append("{\"on\":").append(_marketPrices).append(",\"reviewHours\":").append(_marketReviewHours).append(",\"stepPercent\":").append(Math.round(_marketStep * 100.0)).append(",\"reviewedAt\":").append(_market.reviewedAt()).append(",\"moved\":").append(moved.size()).append(",\"items\":[");
		for (int i = 0; i < Math.min(300, moved.size()); i++)
		{
			final int itemId = moved.get(i).getKey();
			final long now = (storage == null) ? 0L : storage.stockPrice(itemId);
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			final long base = Math.max((storage == null) ? 0L : storage.traderPrice(itemId), (item == null) ? 0L : item.getReferencePrice());
			sb.append((i == 0) ? "" : ",").append("{\"item\":").append(itemId).append(",\"name\":\"").append(jsonText(itemName(itemId))).append("\",\"factor\":").append(Math.round(moved.get(i).getValue() * 1000.0) / 1000.0).append(",\"moved\":").append(_market.moved(itemId)).append(",\"base\":").append(base).append(",\"price\":").append(now).append('}');
		}
		sb.append("]}");
		return sb.toString();
	}

	private static String jsonText(String text)
	{
		return text.replace("\\", "\\\\").replace("\"", "\\\"");
	}

	/** @return the bots' buy orders (saved and loaded with the gear orders) */
	BuyOrders buyOrderBook()
	{
		return _buyOrders;
	}

	/**
	 * Hands the hunter listings that waited HunterListingHours unsold to the trader, which pays each hunter its usual price
	 * for them (FPC-537). Runs while there are hunter listings, so turning the switch off still settles the ones left.
	 * @param now the living time
	 */
	private void matureHunterListings(long now)
	{
		final ColdLife.Storage storage = _storage;
		if ((storage == null) || !_stockSaving)
		{
			return;
		}
		final Map<Long, Long> paid = new HashMap<>();
		for (TownStock.Listing listing : _townStock.mature(now, Math.round(_hunterListingHours * 3_600_000.0)))
		{
			// Only the owner changes: the items were counted into the stock when the hunter listed them, so no move is booked here.
			final int unsold = _unsoldListingPercent;
			final long unit = Math.max(0L, (unsold > 0) ? ((storage.vendorPrice(listing.itemId()) * unsold) / 100L) : storage.traderPrice(listing.itemId()));
			final long adena = ((unit > 0L) && (listing.count() > (ColdEconomy.MAX_ADENA / unit))) ? ColdEconomy.MAX_ADENA : (unit * listing.count());
			payOwner(listing.owner(), adena, EconomyLedger.Flow.TRADER_SALES, listing.town());
			final long boost = (listing.owner() < 0L) ? AdenaBoost.extra(adena) : 0L; // a hunter's own loot (FPC-688)
			if ((boost > 0L) && (TownStock.payee(listing.owner()) != TownStock.TRADER))
			{
				payOwner(TownStock.payee(listing.owner()), boost, EconomyLedger.Flow.ADENA_BOOST, listing.town());
			}
			paid.merge(TownStock.payee(listing.owner()), adena, Long::sum);
		}
		if (!paid.isEmpty())
		{
			LOGGER.info("LivingPopulation: the town traders bought " + paid.size() + " hunter(s)' unsold listings for " + paid.values().stream().mapToLong(Long::longValue).sum() + " adena.");
		}
	}

	/**
	 * Every OverflowMinutes, moves the traders' surplus to the overflow town (Giran), only while bots keep real items and
	 * town stock reaches the shops. A town keeps ReservePercent of its trader cap of an item its hunters can use: every
	 * material, and gear and shots whose grade fits the levels of the zones that sell there. The rest of the trader's
	 * stock moves, up to the overflow town's cap. The move is one change to the stock, saved in one step right after.
	 */
	private void overflowTownStock()
	{
		final OverflowConfig overflow = _overflow;
		final long now = LivingClock.now();
		if ((overflow.hub() == null) || (_catalog.town(overflow.hub()) == null) || (_storage == null) || !_townStockShops || !_stockSaving)
		{
			return;
		}
		if (_lastOverflow == 0)
		{
			_lastOverflow = now; // the first move waits a full interval after the start
			return;
		}
		if ((now - _lastOverflow) < (overflow.minutes() * 60_000L))
		{
			return;
		}
		_lastOverflow = now;
		final Map<String, int[]> levels = _catalog.levelsNear();
		final ItemData items = ItemData.getInstance();
		final List<TownStock.Transfer> moved = _townStock.overflow(overflow.hub(), (town, itemId) ->
		{
			final ItemTemplate item = items.getTemplate(itemId);
			if ((item == null) || !usefulIn(item, levels.get(town)))
			{
				return 0L;
			}
			return (_traders.capOf(itemId, item.isStackable()) * overflow.reservePercent()) / 100L;
		}, itemId ->
		{
			final ItemTemplate item = items.getTemplate(itemId);
			return (item == null) ? 0L : overflow.capOf(itemId, item.isStackable());
		});
		for (TownStock.Transfer transfer : moved)
		{
			EconomyLedger.get().move(EconomyLedger.Move.SENT_TO_HUB, transfer.from(), transfer.itemId(), transfer.count(), 0L);
			EconomyLedger.get().move(EconomyLedger.Move.FROM_TOWNS, overflow.hub(), transfer.itemId(), transfer.count(), 0L);
		}
		if (!moved.isEmpty())
		{
			LOGGER.info("LivingPopulation: moved " + moved.size() + " lots of trader surplus to " + overflow.hub() + ".");
		}
	}

	/**
	 * Whether a town's hunters can use an item: an item with no grade (materials, recipes) always; graded gear and shots
	 * when the grade's levels overlap the levels of the zones that sell there.
	 * @param item the item
	 * @param levels the town's {lowest, highest} hunter level, or null when no zone sells there
	 */
	private static boolean usefulIn(ItemTemplate item, int[] levels)
	{
		return TownStock.gradeFits(item.getCrystalType().getLevel(), levels);
	}

	/** @return the file that keeps the shot demand across restarts, next to the snapshot */
	private Path shotDemandFile()
	{
		return _stateFiles.shotDemandFile();
	}

	/** @return the file that keeps each area's busy hours across restarts, next to the snapshot */
	private Path busyHoursFile()
	{
		return _stateFiles.busyHoursFile();
	}

	private final Object _busyLock = new Object(); // one load or save at a time
	private boolean _busyLoaded; // false after a load that threw: the file on disk may be good, so a save must not replace it with an empty record

	private void loadBusyHours()
	{
		_stateFiles.loadBusyHours();
	}

	/** Saves the busy hours (only the finished days; the hour being collected is lost on a restart): to a temp file, then moved into place. Nothing is written while there are none. */
	private void saveBusyHours()
	{
		_stateFiles.saveBusyHours();
	}

	private Path raidTimersFile()
	{
		return _stateFiles.raidTimersFile();
	}

	private Path raidStatsFile()
	{
		return _stateFiles.raidStatsFile();
	}

	private void loadRaidStats()
	{
		_stateFiles.loadRaidStats();
	}

	/** Saves how each boss has gone, and writes it as JSON next to the snapshot for the monitor (most out-of-line bosses first). */
	private void saveRaidStats()
	{
		_stateFiles.saveRaidStats();
	}

	private void loadRaidTimers()
	{
		_stateFiles.loadRaidTimers();
	}

	private void saveRaidTimers()
	{
		_stateFiles.saveRaidTimers();
	}

	/** Reads the raid bosses of the configured levels from the game data, once: their stats, drops and spawn. */
	private void ensureRaidBosses()
	{
		_raidRuntime.ensureRaidBosses();
	}

	private RaidDirector.BossInfo bossInfo(NpcTemplate template, ZoneCatalog.Point at, long delayMs, long randomMs, RaidDirector.Kind kind, long limitMs, List<RaidPlanner.Boss> waves, double waveExp, int boxKills, RaidDirector.Config config)
	{
		return _raidRuntime.bossInfo(template, at, delayMs, randomMs, kind, limitMs, waves, waveExp, boxKills, config);
	}

	/** @return the level of the npc a boss is fought as (Frintezza: the strong Scarlet van Halisha) */
	private static int foughtLevel(NpcTemplate template)
	{
		return LivingPopulationRaidRuntime.foughtLevel(template);
	}

	/**
	 * @return {@link #raidStrikes} with the boss's body on cold sim 4.0 (its skills' cycle as the server times it), 2.0's template timing otherwise. On 4.0 the
	 *         list is built on first read (when the boss is first planned or measured), so the first director tick does not build every boss's body at once.
	 */
	private List<RaidPlanner.Strike> strikes(NpcTemplate template, double skillSeconds)
	{
		return _raidRuntime.strikes(template, skillSeconds);
	}

	/**
	 * The four Halisha shadows as SEPULCHER bosses: each sepulcher's rooms (FourSepulchers.xml waves 1-6, in order) as waves, the shadow (wave 7) last.
	 * Each wave is fought as one raid boss: its sturdiest monster the boss, the others as its minions (held by the tank, killed first), as RaidPlanner fights a
	 * boss with minions.
	 * shortcut: Q620 sepulcher runs are a temporary shortcut; the Four Sepulchers dungeon runner needs to be built later to replace it. The rooms are plain
	 * fights: the key chests, doors and Chapel Keys, the room 3 victim (not protected), the room 4 charms (fought as monsters), the poison and regeneration
	 * EffectZones (not applied), the room 5 statue guards (a plain wave) and the room monsters' skills are not modeled; the after-fight reward chests (wave 8,
	 * 18256: their drops, the script's 300-1300 adena and their boxes) are not fought; room monsters have no item drops (checked in the npc data); a cold
	 * party only (the run is on paper, nothing walks the halls).
	 */
	private List<RaidDirector.BossInfo> sepulcherBosses(RaidDirector.Config config)
	{
		return _raidRuntime.sepulcherBosses(config);
	}

	/** Takes every boss the director summoned out of the world (a stop or a reload), as a failed summon: the altar's totem comes back. */
	private void removeSummons()
	{
		_raidRuntime.removeSummons();
	}

	private static boolean standing(int npcId)
	{
		return LivingPopulationRaidRuntime.standing(npcId);
	}

	private boolean summonable(RaidDirector.BossInfo boss)
	{
		return _raidRuntime.summonable(boss);
	}

	/**
	 * Spawns the boss first and takes the altar's totem away only once it stands; the director holds it only when all of that went through. A failure
	 * (the spawn, or a player who took the altar between the check and the spawn) leaves the totem standing and nothing registered.
	 */
	private boolean summon(RaidDirector.BossInfo boss)
	{
		return _raidRuntime.summon(boss);
	}

	/** Takes a boss the director just spawned out again before it was registered: the script's timer on it is cancelled, the totem is left as it is. */
	private static void dropSpawn(Altar altar, Npc npc)
	{
		LivingPopulationRaidRuntime.dropSpawn(altar, npc);
	}

	private void unsummon(int bossId, boolean killed)
	{
		_raidRuntime.unsummon(bossId, killed);
	}

	/**
	 * @return the HP a second one minion heals its boss by the boss's script: Queen Ant's nurses cast Heal Queen Ant (skill 4020, its Heal effect's power)
	 *         at her whenever she is hurt, one cast per hit time (QueenAnt.java EVENT_HEAL, every second, skipped while casting); 0 for any other minion
	 */
	private static double scriptHealPerSecond(int bossId, int minionId)
	{
		return LivingPopulationRaidRuntime.scriptHealPerSecond(bossId, minionId);
	}

	/**
	 * @return a heal skill's Heal effect power. It lives in the effect handler (scripts, handlers.skill.effects.Heal), which has no getter: it is read from
	 *         its field (0 when it cannot be read, logged)
	 */
	public static double healPower(org.l2jmobius.gameserver.model.skill.Skill heal)
	{
		return LivingPopulationRaidRuntime.healPower(heal);
	}

	/**
	 * What hits the party besides the boss's plain attacks: its minions' hits and its damage skills, in attack power (see {@link RaidPlanner.Strike}).
	 * A minion group counts every minion at its own P.Atk and attack speed; a skill is used once every {@code skillSeconds} (or its cycle, if longer): with the
	 * boss's body (4.0) the cycle is max(reuse, cast time) as the server times them (Creature.beginCast starts the reuse when the cast begins: reuse x 333 over
	 * the boss's speed, cast time by Formulas.calcAtkSpd; ColdRotation.reuseMs/castMs), without it (2.0, kept as it was) reuse plus hit time;
	 * a physical skill adds its power to the boss's P.Atk and a magic one is turned to the same scale with the magic damage formula (91 x sqrt(M.Atk) x power against 70 x P.Atk).
	 * The minions are taken to be held by the tank and killed first (their HP is part of the work); their own skills are not modeled.
	 */
	private static List<RaidPlanner.Strike> raidStrikes(NpcTemplate template, double skillSeconds, org.l2jmobius.gameserver.model.actor.instance.Monster body)
	{
		return LivingPopulationRaidRuntime.raidStrikes(template, skillSeconds, body);
	}

	/** @return a skill's cycle off its template alone (cold sim 2.0, kept as it was): reuse plus hit time, in seconds */
	static double templateCycleSeconds(org.l2jmobius.gameserver.model.skill.Skill skill)
	{
		return (skill.getReuseDelay() + skill.getHitTime()) / 1000.0;
	}

	/**
	 * An npc's damage skills as strikes (as a raid boss's): each used once every {@code skillSeconds} (or its cycle, if longer) by each of the npcs that use it;
	 * a physical skill adds its power to the npc's P.Atk and a magic one is turned to the same scale with the magic damage formula (Formulas.calcMagicDam,
	 * 91 x sqrt(M.Atk) x power against the plain hit's 70 x P.Atk), on the npc's P.Atk and M.Atk as given (a raid boss's template values; a castle guard's off
	 * its body, with the npc stat mods: LivingSieges.guardStats).
	 * @param againstMDef true: the magic is counted against the members' M.Def ({@link RaidPlanner.Strike#magicPower}); false: against their P.Def (raids)
	 * @param count how many of the npcs use each skill (a rooted castle guard only casts at attackers within the skill's cast range: LivingSieges)
	 * @param cycleSeconds the time between two uses of a skill: on a body, max(reuse, cast time) as the server times them (Creature.beginCast starts the reuse
	 *            when the cast begins; {@link RaidPlanner#cycleMs}), else {@link #templateCycleSeconds}
	 */
	static List<RaidPlanner.Strike> skillStrikes(NpcTemplate template, double pAtk, double mAtk, double skillSeconds, java.util.function.ToIntFunction<org.l2jmobius.gameserver.model.skill.Skill> count, boolean againstMDef, java.util.function.ToDoubleFunction<org.l2jmobius.gameserver.model.skill.Skill> cycleSeconds)
	{
		return LivingPopulationRaidRuntime.skillStrikes(template, pAtk, mAtk, skillSeconds, count, againstMDef, cycleSeconds);
	}

	/** What the clan goals read and change in the world (Phase 3). */
	private final LivingPopulationWorldActivities _worldActivities = new LivingPopulationWorldActivities(new LivingPopulationWorldActivities.Host()
	{
		@Override public StrifeContest strife() { return _strife; }
		@Override public AtomicBoolean started() { return _started; }

		@Override public SiegeBodies siegeBodies(RaidHost host) { return _raidRuntime.siegeBodies(host); }
		@Override public boolean pvpFree(long botId) { return LivingPopulationManager.this.pvpFree(botId); }
		@Override public boolean pvpTryMark(long... botIds) { return LivingPopulationManager.this.pvpTryMark(botIds); }

		@Override public int characterOf(ColdBot bot) { return LivingPopulationManager.this.characterOf(bot); }
		@Override public ColdOlympiad.Duelist duelist(ColdBot bot, ColdBot foe, ColdLife.Context life, RaidHost host, SiegeBodies bodies) { return LivingPopulationManager.this.duelist(bot, foe, life, host, bodies); }
		@Override public RaidPlanner.Member duelist4(ColdBot bot, RaidDirector.BossInfo reference, ColdLife.Context life, RaidHost host, SiegeBodies bodies) { return LivingPopulationManager.this.duelist4(bot, reference, life, host, bodies); }

		@Override public List<ColdBot> bots() { return _bots; }
		@Override public ZoneCatalog catalog() { return _catalog; }
		@Override public TravelConfig travelConfig() { return _travelConfig; }
		@Override public boolean townStockShops() { return _townStockShops; }
		@Override public DropYield.Items dropItems(GearCatalog gear) { return LivingPopulationManager.this.dropItems(gear); }
		@Override public long price(int itemId) { return LivingPopulationManager.this.price(itemId); }

		@Override public boolean festivalCountsForScore() { return _festivalCountsForScore; }
		@Override public HotColdHandoff handoff() { return _handoff; }

		@Override public int coldModel() { return _coldModel; }
		@Override public ColdBotDao dao() { return _dao; }
		@Override public RaidDirector.Config raidConfig() { return _raidConfig; }
		@Override public Map<Long, RaidPlanner.Phase> raidShotRate() { return _raidRuntime.raidShotRate(); }
		@Override public Random random() { return _random; }
		@Override public int topLevel() { return _topLevel; }
		@Override public List<ColdParty.Member> coldPartyGoing(List<ColdBot> members, PartyStart starts, ColdSide[] sides, Player[] bodies) { return LivingPopulationManager.this.coldPartyGoing(members, starts, sides, bodies); }
		@Override public ColdSide coldSide(ColdBot bot, Player body) { return LivingPopulationManager.this.coldSide(bot, body); }
		@Override public ColdLoop.Start coldStart(ColdBot bot, Player body, ZoneCatalog.Zone zone, ColdSide side, int pack) { return LivingPopulationManager.this.coldStart(bot, body, zone, side, pack); }
		@Override public ColdLoop.Start coldStart(ColdBot bot, Player body, ZoneCatalog.Point here, ZoneCatalog.Point home, ZoneCatalog.Point rest, ColdSide side, int pack, java.util.Set<Integer> prefer) { return LivingPopulationManager.this.coldStart(bot, body, here, home, rest, side, pack, prefer); }
		@Override public ColdMatchup coldTable(ColdBot bot) { return LivingPopulationManager.this.coldTable(bot); }
		@Override public ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents) { return LivingPopulationManager.this.coldTable(bot, reagents); }
		@Override public ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> given) { return LivingPopulationManager.this.coldTable(bot, reagents, given); }
		@Override public ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> partyGiven, Map<String, Player> bodies) { return LivingPopulationManager.this.coldTable(bot, reagents, partyGiven, bodies); }
		@Override public long creditFour(ColdBot bot, ColdLoop.Result result, long now, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel, List<DecisionLog.Event> events, ZoneCatalog.Zone zone, int[] petOut, double petOwnerShare, int summonCrystal, double summonUpkeepPerHour, double crystalShare) { return LivingPopulationManager.this.creditFour(bot, result, now, huntedMs, life, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams, topLevel, events, zone, petOut, petOwnerShare, summonCrystal, summonUpkeepPerHour, crystalShare); }
		@Override public void cursedDrop(ColdBot taker, double kills, int x, int y, int z, String by, List<DecisionLog.Event> events) { LivingPopulationManager.this.cursedDrop(taker, kills, x, y, z, by, events); }
		@Override public void deathPenalty(ColdBot bot, Player body, List<DecisionLog.Event> events) { LivingPopulationManager.this.deathPenalty(bot, body, events); }
		@Override public boolean holdsCursed(ColdBot bot) { return LivingPopulationManager.this.holdsCursed(bot); }
		@Override public long raidFailBoundMs() { return LivingPopulationManager.this.raidFailBoundMs(); }
		@Override public List<RaidPlanner.Strike> strikes(NpcTemplate template, double skillSeconds) { return LivingPopulationManager.this.strikes(template, skillSeconds); }
		@Override public void titheHunting(ColdBot bot, long huntAdena) { LivingPopulationManager.this.titheHunting(bot, huntAdena); }
		@Override public <T> T unshot(java.util.function.Supplier<T> build) { return LivingPopulationManager.this.unshot(build); }
		@Override public Object coldBodyMonitor() { return ColdBody.class; }
		@Override public Logger logger() { return LOGGER; }
		@Override public LivingPopulationWorldActivities.QuestRaid questRaid(ZoneCombat model)
		{
			return new LivingPopulationWorldActivities.QuestRaid()
			{
				private final RaidHost raid = _raidRuntime.raidHost(model);
				@Override public void supplies(ColdBot bot, double seconds, boolean tank, List<DecisionLog.Event> events) { raid.supplies(bot, seconds, tank, events); }
				@Override public RaidPlanner.Member build(ColdBot bot, RaidDirector.BossInfo boss, ColdLife.Context life, boolean everyone, boolean measured) { return raid.build(bot, boss, life, everyone, measured); }
				@Override public void fourRaid(ColdBot bot, RaidDirector.BossInfo boss, boolean everyone) { _raidRuntime.prepareRaid(raid, bot, boss, everyone); }
				@Override public RaidPlanner.Buffs buffs(RaidDirector.BossInfo boss, Map<Long, ColdBot> byId, boolean everyone) { return raid.buffs(boss, byId, everyone); }
				@Override public boolean settled(RaidPlanner.Buffs buffs, RaidPlanner.Team team) { return raid.settled(buffs, team); }
				@Override public double[] tankPotions(ColdBot bot, boolean measured) { return raid.tankPotions(bot, measured); }
			};
		}

		@Override public GearCatalog gear() { return _gear; }
		@Override public RaidDirector raids() { return _raids; }
		@Override public ColdLife.Storage storage() { return _storage; }
		@Override public LivingPopulationOrders orders() { return _orders; }
		@Override public TownStock townStock() { return _townStock; }
	});

	/**
	 * @return the buffs a party's members give the bot ({@link ColdParty#buffsOf}: a buff for one member on the others, a party buff on everyone, its giver too;
	 *         the best per abnormal type). Hold ColdBody.class.
	 * @param gives a cache of each giver's buffs (by bot id) for one pass
	 */
	private List<org.l2jmobius.gameserver.model.skill.Skill> partyBuffsOn(ColdBot bot, List<ColdBot> party, Map<Long, List<org.l2jmobius.gameserver.model.skill.Skill>> gives)
	{
		final Map<Object, org.l2jmobius.gameserver.model.skill.Skill> given = new HashMap<>();
		for (ColdBot giver : party)
		{
			final List<org.l2jmobius.gameserver.model.skill.Skill> skills = gives.computeIfAbsent(giver.getId(), id ->
			{
				final ColdMatchup plain = coldTable(giver);
				return (plain == null) ? List.of() : ColdParty.buffsOf(plain.body());
			});
			for (org.l2jmobius.gameserver.model.skill.Skill skill : skills)
			{
				if ((giver != bot) || (skill.getTargetType() == org.l2jmobius.gameserver.model.skill.targets.TargetType.PARTY))
				{
					given.merge(skill.getAbnormalType(), skill, (a, b) -> (b.getAbnormalLevel() > a.getAbnormalLevel()) ? b : a);
				}
			}
		}
		return new ArrayList<>(given.values());
	}

	/** What the raid director needs from the manager. */

	private void loadShotDemand()
	{
		_stateFiles.loadShotDemand();
	}

	private final LivingPopulationStateFiles _stateFiles = new LivingPopulationStateFiles(new LivingPopulationStateFiles.Host()
	{
		@Override public int populationTarget() { return _populationTarget; }
		@Override public void setPopulationTarget(int value) { _populationTarget = value; }
		@Override public GearCatalog gear() { return _gear; }
		@Override public BuyOrders buyOrderBook() { return _buyOrders; }
		@Override public MarketPrices marketPrices() { return _market; }
		@Override public String buyOrdersJson() { return LivingPopulationManager.this.buyOrdersJson(); }
		@Override public String marketPricesJson() { return LivingPopulationManager.this.marketPricesJson(); }
		@Override public String stallsJson() { return LivingPopulationManager.this.stallsJson(); }
		@Override public Set<Long> removals() { return _removals; }
		@Override public boolean resetPending() { return _resetPending; }
		@Override public void setResetPending(boolean value)
		{
			_resetPending = value;
			if (value)
			{
				endPhase(); // the emptied population is seeded afresh: phasing re-arms and the phase file is read again
			}
		}
		@Override public boolean isCustomBot(long botId) { return customBots().ofBot(botId) != null; }
		@Override public void resetCustomBots()
		{
			final int was = customBots().resetAll();
			_customBlocked.clear();
			customBots().log("Population reset: every custom bot design is switched off (" + was + " were on). Switch each back on to have it born again.");
			saveCustomBots();
		}
		@Override public void customRequest(Map<?, ?> op) { LivingPopulationManager.this.customRequest(op); }

		@Override public boolean stockSaving() { return _stockSaving; }
		@Override public TownStockDao townStockDao() { return _townStockDao; }
		@Override public Set<Long> resetBotIds() { return _resetBotIds; }

		@Override public RaidDirector raids() { return _raids; }
		@Override public LivingClans clans() { return _clans; }
		@Override public LivingSieges sieges() { return _sieges; }
		@Override public StrifeContest strife() { return _strife; }
		@Override public void strife(StrifeContest value) { _strife = value; }
		@Override public int strifeDays() { return _strifeDays; }
		@Override public StrifeContest.Scoring strifeScoring() { return _strifeScoring; }

		@Override public void give(Map<?, ?> root) { _give.accept(root); }
		@Override public LivingPopulationOrders orders() { return _orders; }
		@Override public LivingPopulationTestGear testGear() { return _testGear; }

		@Override public ShotDemand shotDemand() { return _shotDemand; }
		@Override public CrowdRules.Memory crowd() { return _crowd; }
		@Override public Object busyLock() { return _busyLock; }
		@Override public boolean busyLoaded() { return _busyLoaded; }
		@Override public void busyLoaded(boolean value) { _busyLoaded = value; }
		@Override public List<ColdBot> bots() { return _bots; }
		@Override public HotColdHandoff handoff() { return _handoff; }
		@Override public TownStock townStock() { return _townStock; }
		@Override public ColdLife.Storage storage() { return _storage; }
		@Override public long traderCap(String town, int itemId, boolean stackable) { return LivingPopulationManager.this.traderCap(town, itemId, stackable); }

		@Override public LivingPopulationConfig config() { return _config; }
	}, LOGGER);

	private Path clockFile()
	{
		return _stateFiles.clockFile();
	}

	/** Restores the sim clock's offset from real time (left by a faster run), so the clock never goes backwards. */
	private void loadClock()
	{
		_stateFiles.loadClock();
	}

	/** Saves the sim clock's offset. Nothing is written while the clock has never left real time. */
	private void saveClock()
	{
		_stateFiles.saveClock();
	}

	private Path gearOrdersFile()
	{
		return _stateFiles.gearOrdersFile();
	}

	private void loadGearOrders()
	{
		_stateFiles.loadGearOrders();
		_stateFiles.loadBuyOrders();
		_stateFiles.loadMarketPrices();
		loadStoreVisits(); // FPC-889
		_townStock.setSaleListener(_market::noteSold); // sales are counted on or off, so turning the market on starts from real numbers
	}

	private Path requestsFile()
	{
		return _stateFiles.requestsFile();
	}

	private void loadRequests()
	{
		_stateFiles.loadRequests();
	}

	private void saveRequests()
	{
		_stateFiles.saveRequests();
	}

	private void saveGearOrders()
	{
		_stateFiles.saveGearOrders();
		_stateFiles.saveBuyOrders(); // FPC-539: the buy orders and the adena they hold go with them
		_stateFiles.saveMarketPrices(); // FPC-538
		saveStoreVisits(); // FPC-889
	}

	private Path clansFile()
	{
		return _stateFiles.clansFile();
	}

	/** @return each castle's siege waves (siege_waves.tsv), or none when the file cannot be read (no castle is sieged) */
	private Map<Integer, ClanRules.SiegeProfile> siegeProfiles()
	{
		try
		{
			return ClanRules.siegeProfiles(Files.readAllLines(Path.of(QUEST_DIR, "siege_waves.tsv"), StandardCharsets.UTF_8));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the siege waves; living clans siege no castle: " + e.getMessage(), e);
			return Map.of();
		}
	}

	/** How long before its clan's siege a member on its subclass switches to its main class. */
	private static final long SIEGE_LEAD_MS = 2L * 3_600_000L;

	/** @return whether the clan is in a castle siege (attacking or defending) that is on or starts within {@link #SIEGE_LEAD_MS} */
	private static boolean siegeSoon(int clanId)
	{
		final long now = org.l2jmobius.gameserver.model.siege.Siege.stockNow(); // the siege dates' clock: real time at speed 1, the sim calendar above it
		for (org.l2jmobius.gameserver.model.siege.Castle castle : org.l2jmobius.gameserver.managers.CastleManager.getInstance().getCastles())
		{
			final org.l2jmobius.gameserver.model.siege.Siege siege = castle.getSiege();
			if ((siege == null) || ((siege.getAttackerClan(clanId) == null) && (siege.getDefenderClan(clanId) == null) && (castle.getOwnerId() != clanId)))
			{
				continue;
			}
			final long start = siege.getSiegeDate().getTimeInMillis();
			if (siege.isInProgress() || ((start > now) && ((start - now) <= SIEGE_LEAD_MS)))
			{
				return true;
			}
		}
		return false;
	}

	private void startClans()
	{
		// The clan quests under way are saved and put back below; a member held on a run that is not put back goes back to hunting (releaseClanQuests).
		saveClanQuests();
		final LivingSieges sieges = _clansOn ? new LivingSieges(_random, siegeProfiles()) : null;
		ColdLife.setSiegeSoon(_clansOn ? LivingPopulationManager::siegeSoon : null); // a member on its subclass plays its main class for its clan's siege
		final Set<Long> held = new HashSet<>();
		if ((sieges != null) && (_raids != null) && (_raidConfig != null)) // the siege director runs with the raid director (resolve tick)
		{
			// The sieges under way and the paper chances, saved over the restart: their members stay sieging until the siege ends.
			try
			{
				if (Files.exists(siegesFile()))
				{
					final String text = Files.readString(siegesFile(), StandardCharsets.UTF_8);
					held.addAll(sieges.restore(ClanRules.decodeSieges(text), _bots));
					held.addAll(sieges.restoreHalls(text, _bots)); // the clan hall sieges under way (LivingHallSieges), in the same file
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not read the sieges under way: " + e.getMessage(), e);
			}
		}
		// A siege that was not saved (or clans are off): its members go back to hunting.
		for (ColdBot bot : _bots)
		{
			if (ColdLife.SIEGING.equals(bot.getActivity()) && !held.contains(bot.getId()))
			{
				bot.setLeg(null);
				bot.setActivity(ColdLife.HUNTING);
			}
		}
		if (!_clansOn)
		{
			releaseClanQuests(null);
			_clans = null; // off: the clans stay in the server, the book stays in its file
			_sieges = null;
			return;
		}
		final LivingClans clans = new LivingClans(_random, _dao, _referee);
		clans.setGround(this::ground);
		_sieges = sieges;
		try
		{
			clans.setQuestGrounds(Files.readAllLines(Path.of(QUEST_DIR, "clan_quest_hunts.tsv"), StandardCharsets.UTF_8));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the clan quest grounds; clans run no clan quests: " + e.getMessage(), e);
		}
		try
		{
			if (Files.exists(clansFile()))
			{
				clans.book().decode(Files.readString(clansFile(), StandardCharsets.UTF_8));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the clan book: " + e.getMessage(), e);
		}
		clans.start(_bots);
		try
		{
			if (Files.exists(clanQuestsFile()))
			{
				clans.restoreQuests(Files.readString(clanQuestsFile(), StandardCharsets.UTF_8), _bots);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the clan quests under way: " + e.getMessage(), e);
		}
		releaseClanQuests(clans);
		_clans = clans;
		_handoff.setClans(clans);
		startClanDesk();
		watchPvpKills();
	}

	// ===== The clan desk: the "My Clan" Community Board tab for real players' clans with living bots (FPC-753 to FPC-758) =====

	private volatile LivingClanDesk _desk;

	private final LivingClanDesk.Host _deskHost = new LivingClanDesk.Host()
	{
		@Override public List<ColdBot> bots() { return _bots; }
		@Override public ColdBot botById(long id) { return LivingPopulationManager.this.botById(id); }
		@Override public ColdLife.Context life() { return _handoff.life(); }
		@Override public ScheduledExecutorService executor() { return _executor; }
		@Override public LivingClans clans() { return _clans; }
		@Override public LivingPopulationPlayerParties parties() { return _playerParties; }
		@Override public boolean onPartyInvite(Player owner, String name) { return LivingPopulationManager.this.onPartyInvite(owner, name); }
		@Override public boolean resents(ColdBot bot, Player player) { return LivingPopulationManager.resents(bot, player); }
		@Override public void whisper(Player player, String botName, String text) { LivingPopulationManager.whisper(player, botName, text); }
		@Override public WantedList wanted() { return _wanted; }
		@Override public Path file() { return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-player-clans.txt"); }
	};

	/** Puts the clan desk up with the living clans (PlayerClanDesk in clans.ini). */
	private void startClanDesk()
	{
		stopClanDesk();
		if (!LivingClanDesk.SETTINGS.on())
		{
			return;
		}
		final LivingClanDesk desk = new LivingClanDesk(_deskHost);
		desk.start();
		_desk = desk;
	}

	/** Saves the clan desk and takes it down (with the living clans). */
	private void stopClanDesk()
	{
		final LivingClanDesk desk = _desk;
		_desk = null;
		if (desk != null)
		{
			desk.stop();
		}
	}

	/** @return whether the clan desk runs (living clans and PlayerClanDesk on): the My Clan tab shows only then (FPC-869) */
	public boolean clanDeskOn()
	{
		return _desk != null;
	}

	/**
	 * The Community Board "My Clan" page (FPC-753).
	 * @param player the player looking
	 * @param args what follows the board command
	 * @return the page
	 */
	public String clanDeskBoard(Player player, String args)
	{
		final LivingClanDesk desk = _desk;
		if (desk == null)
		{
			return "<html><body><br><center>The clan desk is off on this server (living clans or PlayerClanDesk in clans.ini).</center></body></html>";
		}
		return desk.board(player, args);
	}

	/**
	 * Phase 6: a living bot in a living clan that kills a real player is remembered by its clan, so a player who says that clan killed them is believed
	 * (one listener for the whole server, on the server's own PvP kill event).
	 */
	private void watchPvpKills()
	{
		if (!org.l2jmobius.gameserver.model.events.Containers.Global().getListeners(EventType.ON_PLAYER_PVP_KILL).stream().anyMatch(listener -> listener.getOwner() == this))
		{
			org.l2jmobius.gameserver.model.events.Containers.Global().addListener(new ConsumerEventListener(org.l2jmobius.gameserver.model.events.Containers.Global(), EventType.ON_PLAYER_PVP_KILL, (org.l2jmobius.gameserver.model.events.holders.actor.player.OnPlayerPvPKill event) -> onPlayerKilledByBot(event.getPlayer(), event.getTarget()), this));
		}
	}

	private void onPlayerKilledByBot(Player killer, Player victim)
	{
		try
		{
			if (!isHuman(victim) || (killer == null))
			{
				return;
			}
			final long botId = PhantomManager.getInstance().livingBotIdOf(killer);
			final ColdBot bot = (botId > 0) ? botById(botId) : null;
			if (bot != null)
			{
				bot.getRevenge().forget(true, victim.getObjectId()); // a bot that killed the player it hunted has settled that score
			}
			if ((_clans != null) && (bot != null))
			{
				LivingClans.playerDeed((int) bot.getClanId(), victim.getObjectId(), victim.getClanId(), null, ClanGrudges.Deed.KILLED_PLAYER);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: remembering a player kill failed: " + e.getMessage(), e);
		}
	}

	private Path clanQuestsFile()
	{
		return _stateFiles.clanQuestsFile();
	}

	/** Sends the bots held on a clan quest that is not under way (not put back after a restart) back to hunting. */
	private void releaseClanQuests(LivingClans clans)
	{
		_worldActivities.releaseClanQuests(clans);
	}

	/** Saves the clan quests under way (LivingClans.encodeQuests), so a restart goes on with them. */
	private void saveClanQuests()
	{
		_stateFiles.saveClanQuests();
	}

	private Path siegesFile()
	{
		return _stateFiles.siegesFile();
	}

	/** Saves the sieges under way and the clans' paper chances (LivingSieges), so a restart resumes them. */
	private void saveSieges()
	{
		_stateFiles.saveSieges();
	}

	private void saveClans()
	{
		_stateFiles.saveClans();
		final LivingClanDesk desk = _desk;
		if (desk != null)
		{
			desk.save();
		}
	}

	/**
	 * Party chat that asks to join the clan of a living bot in the party ("can I join your clan?"): the request goes to that bot's clan, or
	 * to the clan named in the line when the party holds bots of several living clans (with none named, the player is asked which). Called by the party chat handler.
	 * @param sender who spoke
	 * @param text the line
	 */
	public void handlePartyChat(Player sender, String text)
	{
		_social.handlePartyChat(sender, text);
	}

	/**
	 * GM test tool: {@code .livingpop officer|member <name>} makes a member of a living clan an officer or a plain member at once.
	 * @param name the character's name
	 * @param officer true for officer
	 * @return what happened
	 */
	public String setClanOfficer(String name, boolean officer)
	{
		final LivingClans clans = _clans;
		return (clans == null) ? "Living clans are off." : clans.setOfficer(name, officer);
	}

	/**
	 * GM test tool: {@code .livingpop clan <name>} shows a living clan with its treasury.
	 * @param name the clan's name
	 * @return the lines to show
	 */
	public List<String> clanLines(String name)
	{
		final LivingClans clans = _clans;
		return (clans == null) ? List.of("Living clans are off.") : clans.clanLines(name);
	}

	/**
	 * A real player asks to join a living clan by name ({@code .clanjoin <clan>}, or a whisper to one of its members); with no name it lists
	 * the living clans that have room. The clan's leader answers ({@link LivingClans#requestJoin}).
	 * @param player the player
	 * @param clanName the clan's name, empty to list
	 */
	public void requestClanJoin(Player player, String clanName)
	{
		final LivingClans clans = _clans;
		if (clans == null)
		{
			player.sendMessage("The living clans are not running.");
			return;
		}
		final String name = (clanName == null) ? "" : clanName.trim();
		if (name.isEmpty())
		{
			final List<String> open = clans.openClans(15);
			player.sendMessage("Usage: .clanjoin <clan name>. " + (open.isEmpty() ? "No living clan has room right now." : ("Living clans with room: " + String.join(", ", open))));
			return;
		}
		final org.l2jmobius.gameserver.model.clan.Clan clan = org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClanByName(name);
		if ((clan == null) || !clans.isLivingClan(clan.getId()))
		{
			player.sendMessage("There is no living clan called " + name + ". Type .clanjoin to see the ones with room.");
			return;
		}
		ColdBot leader = null;
		for (ColdBot bot : _bots)
		{
			if (bot.getCharId() == clan.getLeaderId())
			{
				leader = bot;
				break;
			}
		}
		if (leader == null)
		{
			player.sendMessage("The leader of " + clan.getName() + " can't be reached right now.");
			return;
		}
		clans.requestJoin(player, clan, leader);
	}

	/** Writes the text to a .tmp beside the file and moves it over the file in one step (a crash mid-write leaves the old file whole), as saveResetMarker does. */
	private static void writeAtomic(Path file, String text) throws java.io.IOException
	{
		LivingPopulationStateFiles.writeAtomic(file, text);
	}

	/** Sends the living clans' crests to a player entering the world (called by EnterWorld next to the bot clan crests). */
	public void sendClanCrests(Player player)
	{
		final LivingClans clans = _clans;
		if (clans != null)
		{
			clans.sendCrests(player);
		}
	}

	/**
	 * A real clan invited a character: when it is a living bot it answers like a player would, after a moment, with the party invite's
	 * chance of saying yes (clans.ini ClanInviteAcceptPercent); the Merchant keeps her shop and never joins. Called by the invite
	 * packet after the server's own join checks.
	 * @param pledgeType the unit the invite is for (the main clan, the academy, a royal guard or an order of knights), as the invite packet sent it
	 * @return whether the target is a living bot (the stock invite is skipped)
	 */
	public boolean onClanInvite(Player inviter, Player target, int pledgeType)
	{
		final LivingClans clans = _clans;
		if (clans == null)
		{
			return false;
		}
		for (Map.Entry<Long, Player> hot : PhantomManager.getInstance().livingPopulationPhantoms().entrySet())
		{
			if (hot.getValue() == target)
			{
				final ColdBot bot = botById(hot.getKey());
				if (bot == null)
				{
					return false;
				}
				// What it remembers of the inviter counts (FPC-414): it never joins a player it resents, and trust adds to the yes.
				final Relationships.Memory memory = bot.getRelationships().memory(inviter.getObjectId(), System.currentTimeMillis());
				final boolean resented = isHuman(inviter) && RelationRules.refuses(memory, RelationRules.settings());
				final double chance = RelationRules.withTrust(LivingClans.settings().inviteAcceptPercent() / 100.0, memory, RelationRules.settings());
				final boolean accept = !ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName()) && !resented && (Rnd.nextDouble() < chance);
				final int clanId = inviter.getClanId(); // the clan that invited, checked again at the answer
				ThreadPool.schedule(() -> clans.answerInvite(bot, inviter, target, clanId, pledgeType, accept), Rnd.get(PARTY_ANSWER_MIN_MS, PARTY_ANSWER_MAX_MS));
				return true;
			}
		}
		return false;
	}

	private Path strifeFile()
	{
		return _stateFiles.strifeFile();
	}

	/** Restores the Seal of Strife contest (its tally, holder and round) with the settings as they are now. */
	private void loadStrife()
	{
		_stateFiles.loadStrife();
	}

	private void saveStrife()
	{
		_stateFiles.saveStrife();
	}

	private volatile boolean _mammonVisits = true; // MammonVisits

	/** @param on MammonVisits: whether bots unseal gear at the Blacksmith of Mammon (read at server start) */
	public void setMammonVisits(boolean on)
	{
		_mammonVisits = on;
	}

	/**
	 * Read-only look at the server's random spawn of a Mammon NPC (the cold loop reads it, as it reads the clans' castles).
	 * @param npcId the Blacksmith or the Merchant
	 * @return where his spawned NPC stands, or null when he is not spawned
	 */
	private static ZoneCatalog.Point mammonAt(int npcId)
	{
		return LivingPopulationWorldActivities.mammonAt(npcId);
	}

	/**
	 * @param days StrifeContestDays: the length of one Seal of Strife contest (at least 1)
	 * @param scoring StrifeContestScoring: "Average" (stones per contributing member) or "Total"
	 */
	public void setStrifeContest(int days, String scoring)
	{
		_strifeDays = Math.max(1, days);
		_strifeScoring = StrifeContest.Scoring.parse(scoring);
	}

	/**
	 * @return who the Seal of Strife favours in the bots' sieges (its effects apply only in the Seal Validation period): in the no-schedule mode the winner of the last contest (the server's own owner never
	 *         changes there), else the server's own owner. {@link SevenSignsRules#CABAL_NULL} for nobody.
	 */
	public int strifeHolder()
	{
		return _worldActivities.strifeHolder();
	}

	/**
	 * A player traded seal stones for Ancient Adena at a priest ({@code SignsPriest} case 18): in the no-schedule mode their value counts for the player's
	 * side in the Seal of Strife contest, as a bot's do (user decision). Any thread.
	 * @param player the player
	 * @param value the stones' value (the Ancient Adena they paid)
	 */
	public void onStonesExchanged(Player player, int value)
	{
		_worldActivities.onStonesExchanged(player, value);
	}

	/** @return what castle the bot's clan has to do with, read from the server's clans: SevenSignsRules.CLAN_CASTLE, ALLY_CASTLE or NO_CASTLE */
	private int castleOf(ColdBot bot)
	{
		return _worldActivities.castleOf(bot);
	}

	private void saveShotDemand()
	{
		_stateFiles.saveShotDemand();
	}

	/** Writes the money and market counters next to the snapshot, for the monitor's Market view, at most once a minute. */
	private void saveMarket() throws java.io.IOException
	{
		_stateFiles.saveMarket();
	}

	/** @return the file that keeps the money and market counters across restarts, next to the snapshot */
	private Path ledgerFile()
	{
		return _stateFiles.ledgerFile();
	}

	/** Brings back the money and market counters, so the last hour and day are not lost to a restart. */
	private void loadLedger()
	{
		_stateFiles.loadLedger();
	}

	private void saveLedger()
	{
		_stateFiles.saveLedger();
	}

	/** Saves the town stock when it changed, and writes it next to the snapshot for the monitor. */
	private void saveTownStock() throws java.io.IOException
	{
		_stateFiles.saveTownStock();
	}

	/** @return the file that marks a population reset under way (the ids of the bots it removes), next to the snapshot */
	private Path resetFile()
	{
		return _stateFiles.resetFile();
	}

	/** Records a reset under way, so a restart before it is done carries on with it instead of skipping the market wipe. */
	private void saveResetMarker()
	{
		_stateFiles.saveResetMarker();
	}

	/**
	 * At start, carries on with a reset the server stopped in the middle of: the bots of the reset already deleted are read
	 * back from the marker (so their gear orders are still told apart from the players'), and every bot still here is
	 * marked again. No bot was born during the reset, so every bot still here belongs to it.
	 */
	private void resumeReset()
	{
		_stateFiles.resumeReset();
	}

	/** @return the monitor's request file, next to the snapshot */
	private Path requestFile()
	{
		return _stateFiles.requestFile();
	}

	/**
	 * Reads the monitor's request file, if there is one, and deletes it: bots to remove (by id, checked against the
	 * name the monitor showed, so a stale request never hits another bot) and optionally a new population size, which
	 * applies right away so the removed bots are not born again. Runs on the resolver thread, or at start.
	 */
	private void readRequests()
	{
		_stateFiles.readRequests();
	}

	/**
	 * Removes the bots marked for removal: a hot one is cooled first (its character leaves the world), and once it is
	 * cold and no character of it is live, its row and its character (only one on the Living Population account) are
	 * deleted for good. A bot not ready yet is retried on the next tick.
	 */
	/** A raid under way with bots that are leaving would end after the reset: loot to the new world's traders, the boss dead for the new bots (FPC-600). */
	private void callOffRaids(Set<Long> leaving)
	{
		final RaidDirector raids = _raids;
		if ((raids == null) || leaving.isEmpty())
		{
			return;
		}
		try
		{
			final int called = raids.callOff(leaving::contains, _raidRuntime.raidHost(null));
			if (called > 0)
			{
				LOGGER.info("LivingPopulation: population reset called off " + called + " raid(s) under way.");
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not call off the raids on the population reset: " + e.getMessage(), e);
		}
	}

	private void removeRequested()
	{
		if (_removals.isEmpty() && !_resetPending)
		{
			return;
		}
		if (_resetPending && !_removals.isEmpty())
		{
			callOffRaids(_removals);
		}
		final Set<Long> live = PhantomManager.getInstance().livingPopulationPhantoms().keySet();
		int removed = 0;
		for (ColdBot bot : new ArrayList<>(_bots))
		{
			if (removed >= REMOVALS_PER_TICK)
			{
				break; // the rest go on the next ticks
			}
			final long id = bot.getId();
			if (!_removals.contains(id))
			{
				continue;
			}
			if (_handoff.isHot(id))
			{
				_handoff.release(id); // cooled on the game thread; deleted on a later tick
				continue;
			}
			if (bot.isHotLock() || live.contains(id))
			{
				continue; // a transition is finishing, or its character is still in the world
			}
			if (!_dao.delete(bot))
			{
				continue;
			}
			if ((bot.getCharId() > 0) && _dao.isLivingCharacter(bot.getCharId()))
			{
				for (CursedWeapon cw : CursedWeaponsManager.getInstance().getCursedWeapons())
				{
					if (cw.isActivated() && (cw.getPlayerId() == bot.getCharId()))
					{
						try
						{
							cw.endOfLife(); // else the weapon stays held by a character that no longer exists until its timer runs out
						}
						catch (Exception e)
						{
							LOGGER.log(Level.WARNING, "LivingPopulation: could not end " + cw.getName() + " held by removed bot " + bot.getName() + ": " + e.getMessage(), e);
						}
					}
				}
				leaveClanBeforeDelete(bot);
				GameClient.deleteCharByObjId((int) bot.getCharId());
			}
			_bots.remove(bot);
			_removals.remove(id);
			_buyOrders.cancel(id); // its buy orders, plans and waiting pieces go with it (the held adena with the bot)
			_townStock.releaseHeld(gone -> gone == id); // what was held for it goes to the town's trader (FPC-592)
			removed++;
			LOGGER.info("LivingPopulation: removed bot '" + bot.getName() + "' (level " + bot.getLevel() + ") and its character.");
		}
		// Ids of bots that no longer exist are dropped.
		final Set<Long> present = new HashSet<>();
		for (ColdBot bot : _bots)
		{
			present.add(bot.getId());
		}
		_removals.removeIf(id -> !present.contains(id));
		if (removed > 0)
		{
			LOGGER.info("LivingPopulation: " + removed + " bot(s) removed; " + _bots.size() + " left (target " + _populationTarget + ").");
		}
		if (_resetPending && _removals.isEmpty())
		{
			wipeMarket();
		}
	}

	/**
	 * A removed bot leaves its clan before its character is deleted: the stock delete does not touch the clan, so the clan would keep a
	 * member that no longer exists until the next restart. A leader stays: a living clan's leader goes when the reset dissolves the clan.
	 */
	private void leaveClanBeforeDelete(ColdBot bot)
	{
		final int charId = (int) bot.getCharId();
		final Clan clan = (bot.getClanId() == 0L) ? null : ClanTable.getInstance().getClan((int) bot.getClanId());
		if ((clan == null) || !clan.isMember(charId) || (clan.getLeaderId() == charId))
		{
			return;
		}
		try
		{
			clan.removeClanMember(charId, 0); // no join penalty: the character is deleted right after
			bot.setClanId(0L);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not take removed bot " + bot.getName() + " out of clan " + clan.getName() + ": " + e.getMessage(), e);
		}
	}

	/**
	 * The living clans end with the reset population ({@link LivingClans#dissolveAll}). With clans off, the book is read from its file,
	 * so the clans the director made are dissolved all the same.
	 */
	private void dissolveClans()
	{
		try
		{
			final LivingClans clans = _clans;
			final int dissolved;
			if (clans != null)
			{
				dissolved = clans.dissolveAll();
				saveClans();
				saveClanQuests();
			}
			else
			{
				if (!Files.exists(clansFile()))
				{
					return;
				}
				final ClanRules.Book book = new ClanRules.Book();
				book.decode(Files.readString(clansFile(), StandardCharsets.UTF_8));
				dissolved = LivingClans.dissolveAll(book);
				writeAtomic(clansFile(), book.encode());
			}
			LOGGER.info("LivingPopulation: population reset dissolved " + dissolved + " living clan(s).");
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not dissolve the living clans on the population reset: " + e.getMessage(), e);
		}
	}

	/**
	 * The second half of a population reset, once every bot is gone: the money and market counters, the town stock (its
	 * rows are deleted on the save), the shot demand, the gear orders and the players' craft requests start from nothing
	 * (an advance a player paid is refunded), and the living clans are dissolved (their castles freed). Money owed to real
	 * players, real players' own clans and the raid timers are kept. Births then refill the population.
	 */
	private void wipeMarket()
	{
		callOffRaids(_resetBotIds); // any raid still holding a reset bot (FPC-600)
		dissolveClans(); // first: a stop after it finds the clans gone, and the book entries of gone clans are dropped at the next start
		_orders.cancelForReset(_resetBotIds);
		EconomyLedger.get().clear();
		PartyMoves.clear(); // the shared party moves of the old bots (FPC-699)
		_townStock.wipe();
		_shotDemand.clear();
		_crowd.clear();
		_shareNoted.clear();
		synchronized (_busyLock)
		{
			_busyLoaded = true; // the record is empty on purpose now: the file is replaced by it
		}
		_orders.gearOrders().clear();
		_buyOrders.clear(); // the bots' buy orders and the adena they held go with their bots
		_storeVisits.clearTrips(); // FPC-887: the bots on their way to players' stores are gone too
		_market.clear(); // FPC-538: a new market starts from today's prices
		_wanted.clear(); // the crafters that posted these are gone
		_recipeGoalsAt = Long.MIN_VALUE; // the recipe goals are posted again on the next tick
		saveLedger();
		saveShotDemand();
		saveBusyHours();
		saveRequests(); // before the orders: what is owed to players is on disk before their orders are gone
		saveGearOrders();
		_stateFiles.saveBuyOrders();
		_stateFiles.saveMarketPrices();
		try
		{
			saveTownStock();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the emptied town stock: " + e.getMessage(), e);
		}
		// Done only once everything is saved: a stop before this point carries the reset on at the next start.
		_resetBotIds.clear();
		_resetPending = false;
		newAnalysisRun(); // the reset population is a new run
		try
		{
			Files.deleteIfExists(resetFile());
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not delete the reset marker " + resetFile() + "; delete it by hand or the next start wipes the market again: " + e.getMessage(), e);
		}
		payOwed(); // the advances of the players online now; the others are paid at their next login
		LOGGER.info("LivingPopulation: population reset done; the market data starts fresh and births refill the population to " + _populationTarget + ".");
	}

	/** What each bot wears, for the monitor: a hot bot's live paperdoll, a cold bot's gear kept per slot. */
	private Map<Long, List<String[]>> equipment()
	{
		final Map<Long, List<String[]>> equipment = new HashMap<>(_handoff.hotEquipment());
		final GearCatalog gear = _gear;
		if (gear == null)
		{
			return equipment;
		}
		for (ColdBot bot : _bots)
		{
			final Map<LivingGear.Slot, Integer> worn = LivingGear.decode(bot.getGear());
			if ((worn == null) || equipment.containsKey(bot.getId()))
			{
				continue;
			}
			final List<String[]> items = new ArrayList<>();
			final Map<Integer, Integer> enchants = bot.getEnchants(); // the saved enchants it wears again when it goes hot; the list showed every cold piece at +0
			for (Map.Entry<LivingGear.Slot, Integer> entry : worn.entrySet())
			{
				final LivingGear.Piece piece = gear.piece(entry.getValue());
				final int enchant = LivingGear.secondCopy(worn, entry.getKey()) ? 0 : enchants.getOrDefault(entry.getValue(), 0); // of two of one ring one copy carries the enchant (ColdBot.keepEnchants)
				items.add(new String[]
				{
					entry.getKey().label(),
					(piece == null) ? ("item " + entry.getValue()) : piece.name(),
					(piece == null) ? "" : ColdBotStatus.gradeName(piece.grade()),
					String.valueOf(entry.getValue()),
					String.valueOf(enchant)
				});
			}
			equipment.put(bot.getId(), items);
		}
		return equipment;
	}

	/**
	 * A short human-readable status line for a GM command: total, per-race counts, and the level range.
	 * @return the status text
	 */
	public String statusText()
	{
		if (!_started.get())
		{
			return "Living Population: not running.";
		}

		final Map<String, Integer> byRace = new TreeMap<>();
		int minLevel = Integer.MAX_VALUE;
		int maxLevel = 0;
		for (ColdBot bot : _bots)
		{
			byRace.merge(bot.getRace() == null ? "unknown" : bot.getRace(), 1, Integer::sum);
			minLevel = Math.min(minLevel, bot.getLevel());
			maxLevel = Math.max(maxLevel, bot.getLevel());
		}

		final StringBuilder sb = new StringBuilder();
		sb.append("Living Population: ").append(_bots.size()).append(" cold bot(s)");
		if (!_bots.isEmpty())
		{
			sb.append(", levels ").append(minLevel).append('-').append(maxLevel).append(", ");
			boolean first = true;
			for (Map.Entry<String, Integer> entry : byRace.entrySet())
			{
				if (!first)
				{
					sb.append(", ");
				}
				first = false;
				sb.append(entry.getKey()).append(':').append(entry.getValue().intValue());
			}
		}
		sb.append(" | director target: ").append(_targetLevel > 0 ? _targetLevel : "none");
		sb.append(" | hot: ").append(_handoff.hotCount());
		return sb.toString();
	}

	/**
	 * A GM view of one bot: its state and its most recent decisions, newest first, one chat line each.
	 * @param name the bot's name (case-insensitive)
	 * @param maxDecisions how many decisions to include
	 * @return the lines to show; a single explanatory line when the bot is unknown or the simulation is not running
	 */
	public List<String> botDetailLines(String name, int maxDecisions)
	{
		final List<String> lines = new ArrayList<>();
		if (!_started.get())
		{
			lines.add("Living Population: not running.");
			return lines;
		}

		ColdBot found = null;
		for (ColdBot bot : _bots)
		{
			if ((bot.getName() != null) && bot.getName().equalsIgnoreCase(name))
			{
				found = bot;
				break;
			}
		}
		if (found == null)
		{
			lines.add("Living Population: no bot named " + name + ".");
			return lines;
		}

		lines.add(found.getName() + " (" + found.getRace() + ") level " + found.getLevel() + ", " + found.getPhase() + ", goal " + found.getGoal() + ", gear tier " + found.getGearTier());
		lines.add(DecisionLog.num(found.getAdena()) + " adena, " + DecisionLog.num(found.getSoulshots()) + " soulshots, " + DecisionLog.num(found.getPotions()) + " potions, " + DecisionLog.num(found.getEscapes()) + " Scrolls of Escape" + ((found.getDeaths() > 0) ? (", died " + found.getDeaths() + ((found.getDeaths() == 1) ? " time" : " times")) : "") + ((found.getLoot() > 0) ? (", loot worth " + DecisionLog.num(found.getLoot()) + " adena") : ""));
		final Map<Integer, Long> carried = found.getItems().carried();
		final Map<Integer, Long> stored = found.getItems().warehouse();
		if (!carried.isEmpty() || !stored.isEmpty())
		{
			lines.add("Bag: " + carried.size() + " kinds of items, warehouse: " + stored.size() + ((found.getItemsWorth() > 0) ? (", what it does not keep sells for about " + DecisionLog.num(found.getItemsWorth()) + " adena") : ""));
		}
		if ((_gear != null) && (found.getGear() != null))
		{
			lines.add("Wears " + gearNames(LivingGear.decode(found.getGear())));
		}
		final String where = (found.getTown() != null) ? ("town " + found.getTown()) : ((found.getZone() != null) ? ("zone " + found.getZone()) : "no zone yet");
		lines.add("Now " + found.getActivity() + ", " + where + ", at " + found.getX() + ", " + found.getY() + ", " + found.getZ());
		final QuestBook questBook = _questBook;
		if ((questBook != null) && (found.getQuests().count() > 0))
		{
			final List<String> quests = new ArrayList<>();
			found.getQuests().active().forEach((id, progress) ->
			{
				final QuestBook.Quest quest = questBook.quest(id);
				if (quest != null)
				{
					quests.add(quest.name() + " " + questProgress(quest, progress) + " (" + questBook.town(id) + ")");
				}
			});
			lines.add("Quests: " + String.join(", ", quests));
		}
		final org.l2jmobius.gameserver.model.clan.Clan clan = (found.getClanId() == 0L) ? null : org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClan((int) found.getClanId());
		lines.add("Traits: " + found.getTraits().describe() + ((clan != null) ? (", clan " + clan.getName()) : ", no clan"));
		final ClanLife life = found.getClanLife();
		if ((clan != null) && (life.mood() >= 0))
		{
			lines.add("Clan mood: " + ((life.why() == null) ? "content" : ("unhappy " + life.mood() + "/100, " + life.why())));
		}
		if (life.leftClan() != 0)
		{
			final org.l2jmobius.gameserver.model.clan.Clan left = org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClan(life.leftClan());
			lines.add("Last left the clan " + ((left != null) ? left.getName() : ("#" + life.leftClan())) + " on " + new SimpleDateFormat("MM-dd HH:mm").format(new java.util.Date(life.leftAt())));
		}
		final List<String> partners = new ArrayList<>();
		for (PartyHistory.Partner partner : found.getPartners().partners())
		{
			final ColdBot mate = botById(partner.botId());
			if ((mate != null) && (partners.size() < 5))
			{
				partners.add(mate.getName() + " x" + partner.runs());
			}
		}
		if (!partners.isEmpty())
		{
			lines.add("Partied most with " + String.join(", ", partners));
		}
		final SimpleDateFormat clock = new SimpleDateFormat("MM-dd HH:mm");
		int shown = 0;
		for (DecisionLog.Entry entry : found.getDecisions().newestFirst())
		{
			if (shown++ >= maxDecisions)
			{
				break;
			}
			lines.add(clock.format(new Date(entry.at())) + " " + entry.text());
		}
		return lines;
	}

	/** @return how far a quest is: items paid each "12 items", else what it has of what it needs "3/8", or "ready" */
	private static String questProgress(QuestBook.Quest quest, int[] progress)
	{
		if (QuestBook.ready(quest, progress) && !quest.paidPerItem())
		{
			return "ready";
		}
		if (quest.paidPerItem())
		{
			return QuestBook.collected(progress) + " items";
		}
		int need = 0;
		for (QuestBook.Step step : quest.steps())
		{
			need += step.count();
		}
		return QuestBook.collected(progress) + "/" + need;
	}

	/** @return the population, read only (it changes as bots are born and removed) */
	public List<ColdBot> bots()
	{
		return java.util.Collections.unmodifiableList(_bots);
	}

	/** @return the zones and towns the bots use (read by the measuring run, which compares each bot's hunting in its starting zone) */
	public ZoneCatalog catalog()
	{
		return _catalog;
	}

	/**
	 * @return the number of cold bots currently held in memory
	 */
	public int botCount()
	{
		return _bots.size();
	}

	/**
	 * A whisper to a Living Population bot, live or only a row: it answers like any player, from what it is really doing.
	 * Called by the whisper handler before the "not online" checks.
	 * @param sender who whispered
	 * @param name the name whispered to
	 * @param text the message
	 * @return whether the name is one of this population's bots (the whisper was taken)
	 */
	public boolean handleWhisper(Player sender, String name, String text)
	{
		return _social.handleWhisper(sender, name, text);
	}

	/**
	 * A living bot said yes to party in a whisper (FPC-412; read by Java since FPC-435, not only from the brain's PARTY
	 * tag). The party now really forms ({@link #formParty}).
	 * @param player who asked
	 * @param botName the bot
	 * @param comeToBot whether the player said they come to the bot (it waits instead of travelling, FPC-436)
	 */
	private void onPartyAgreed(Player player, String botName, boolean comeToBot)
	{
		_playerParties.onPartyAgreed(player, botName, comeToBot);
	}

	/**
	 * Why the server would not put this bot in this player's party now, as the bot says it (FPC-435), so a yes in chat is
	 * never left hanging. Read before the bot's yes is said, and again when the party forms.
	 * @param bot the bot
	 * @param player who wants it
	 * @return the bot's whisper, an empty line when it is already answering an invite (nothing to say), or null when
	 *         nothing stands in the way
	 */
	String partyRefusal(ColdBot bot, Player player)
	{
		return _playerParties.partyRefusal(bot, player);
	}

	/** Bot id to the player object id that said it comes to the bot: on joining, the bot waits instead of travelling (FPC-436). */
	private static final int PARTY_ANSWER_MIN_MS = 1000;
	private static final int PARTY_ANSWER_MAX_MS = 2500;

	private final LivingPopulationPlayerParties _playerParties = new LivingPopulationPlayerParties(new LivingPopulationPlayerParties.Host()
	{
		@Override public List<ColdBot> bots() { return _bots; }
		@Override public boolean closing() { return _closing; }
		@Override public ScheduledExecutorService executor() { return _executor; }
		@Override public HotColdHandoff handoff() { return _handoff; }
		@Override public long worldLfpAt() { return _worldLfpAt; }
		@Override public long worldLfpBot() { return _worldLfpBot; }
		@Override public void worldLfpBot(long value) { _worldLfpBot = value; }
		@Override public ColdBot botById(long id) { return LivingPopulationManager.this.botById(id); }
		@Override public ColdBot botNamed(String name) { return LivingPopulationManager.this.botNamed(name); }
		@Override public String displayName(Object value) { return LivingPopulationManager.this.displayName(value); }
		@Override public String ground(String zone) { return LivingPopulationManager.this.ground(zone); }
		@Override public void handleWhisperQuietly(Player player, ColdBot bot, String text) { LivingPopulationManager.this.handleWhisperQuietly(player, bot, text); }
		@Override public boolean holdsCursed(ColdBot bot) { return LivingPopulationManager.this.holdsCursed(bot); }
		@Override public boolean isOlympiadHeld(long id) { return LivingPopulationManager.this.isOlympiadHeld(id); }
		@Override public boolean resents(ColdBot bot, Player player) { return LivingPopulationManager.this.resents(bot, player); }
		@Override public void whisper(Player player, String name, String text) { LivingPopulationManager.this.whisper(player, name, text); }
		@Override public String partyRefusal(ColdBot bot, Player player) { return LivingPopulationManager.this.partyRefusal(bot, player); }
		@Override public boolean onPartyInvite(Player player, String name) { return LivingPopulationManager.this.onPartyInvite(player, name); }
	});
	/** Bots that answer real players looking for a group or for members (FPC-774 to 776); its offers wait in {@link #_playerParties}. */
	private final PartySeekers _partySeekers = new PartySeekers(_playerParties);

	/**
	 * module.ini switches of the bots that answer players looking for a group or for members (FPC-774 to 776).
	 * @param rooms PlayerRoomAnswers
	 * @param shouts ShoutPartySeekAnswers
	 * @param seats PartySeatOffers
	 */
	public static void configurePartySeekers(boolean rooms, boolean shouts, boolean seats)
	{
		PartySeekers.configure(rooms, shouts, seats);
	}

	/**
	 * A living bot offered itself in shout to a player looking for a group (FPC-436): the player's yes, in shout or a
	 * whisper, has the bot send the invite, as after its own whisper offer.
	 */
	private void offeredInShout(ColdBot bot, String speakerName, boolean human)
	{
		_playerParties.offeredInShout(bot, speakerName, human);
	}

	/**
	 * A player's shout that answers a living bot's group offer (FPC-436): the bot that offered itself to this player in
	 * shout, or the bot whose looking-for-party shout this answers ("me", "inv me", or a line naming the bot). A yes
	 * ("yes", "inv me", "im at Dion wh", "ill come to u") has the bot send the invite; a no drops the offer.
	 * @param speakerName who shouted
	 * @param text what they shouted
	 * @return whether the shout was a yes the bot now acts on (nobody else answers it)
	 */
	private boolean takeShoutYes(String speakerName, String text)
	{
		return _playerParties.takeShoutYes(speakerName, text);
	}

	// Party invites: a bot answers like a player clicking accept, after a moment.
	// Fighters decline a party this many levels away from the inviter; buffers and healers go anyway.
	static final int PARTY_LEVEL_GAP = 10;
	// How long the invite waits for the bot's character to come into the world before it gives up.
	private final Map<Long, Long> _inviteRollAt = new ConcurrentHashMap<>(); // bot id to when it may next ask a player (not saved)
	/** How long a live bot waits before asking a player again (3.0's party roll window). */
	private static final long INVITE_WINDOW_MS = 4L * 3_600_000L;
	/** How long a bot's party offer waits for the player's answer (real time). */
	/** A player is asked by at most one bot this often (real time), so a crowd of bots does not keep whispering one player. */

	/**
	 * A player answered yes to a bot's invite ({@link #invitePlayer}): the bot joins the player's party, as it does when the player invites it.
	 * Called by the answer packet before the stock handling.
	 * @param botCharacter the character that asked
	 * @param answerer the player who accepted
	 * @return whether it was one of this population's invites (the stock handling is skipped)
	 */
	public boolean onBotInviteAccepted(Player botCharacter, Player answerer)
	{
		return _playerParties.onBotInviteAccepted(botCharacter, answerer);
	}

	/**
	 * A live bot that wants a group asks a real player next to it, like a player would: it whispers first ("Hey, want to
	 * party? I am <class> lvl <level>", or the brain's line) and only sends the invite when the player says yes
	 * ({@link #invitePlayer}). It asks only a player in no party and within {@link #PARTY_LEVEL_GAP} levels (healers and
	 * buffers too), and a player is asked by at most one bot every {@link #PARTY_OFFER_PLAYER_GAP_MS}.
	 * shortcut: "next to it" is what the game shows the bot (its visible players); upgrade to a distance when an offer across a town is a problem.
	 */
	private void offerPartyToNearbyPlayer(ColdBot bot)
	{
		_playerParties.offerPartyToNearbyPlayer(bot);
	}

	/**
	 * @param player who whispered a bot
	 * @param bot the bot
	 * @return the bot's waiting party offer to this player (what to do on a yes or a no), or null when there is none
	 */
	private FakePlayerChatManager.PartyOffer partyOfferFor(Player player, ColdBot bot)
	{
		return _playerParties.partyOfferFor(player, bot);
	}

	/**
	 * @param botLevel the bot's level
	 * @param inviterLevel the inviter's level
	 * @param support whether the bot is a buffer or healer
	 * @return why it declines for the level gap, or null when the gap is fine
	 */
	static String levelGapRefusal(int botLevel, int inviterLevel, boolean support)
	{
		return LivingPopulationPlayerParties.levelGapRefusal(botLevel, inviterLevel, support);
	}

	/**
	 * A party invite to a Living Population bot, live or only a row, from anywhere. Like a town bot it accepts only after
	 * it agreed in a whisper; otherwise it declines and asks what the player wants. A fighter far from the inviter's level
	 * declines; buffers and healers do not mind. On accept it becomes a live character where it is, joins at once and
	 * travels to the inviter on the clock (see {@link LivingPartyTravel}). Called by the invite packet before the "no
	 * such player" check.
	 * @return whether the name is one of this population's bots (the invite was taken)
	 */
	public boolean onPartyInvite(Player owner, String name)
	{
		return _playerParties.onPartyInvite(owner, name);
	}

	/**
	 * Brings an allied party of living bots into the player's command channel ("raid party living", FPC-475): a tank, a
	 * healer, a buffer and damage dealers among the free bots within {@link #PARTY_LEVEL_GAP} levels of the player,
	 * nearest levels first. Each becomes a live character where it is, joins the allied party at once and travels to
	 * the player like a bot that took a party invite. Game thread (the player's chat order).
	 * @param owner the player
	 * @return what to tell the player
	 */
	public String formAlliedParty(Player owner)
	{
		return _playerParties.formAlliedParty(owner);
	}

	/** @return whether the bot resents this real player enough to refuse a party or a clan with them (FPC-414) */
	private static boolean resents(ColdBot bot, Player player)
	{
		return LivingPopulationSocial.resents(bot, player);
	}

	/** A whisper from the bot to the player, by name (the bot needs no live character). */
	private static void whisper(Player player, String botName, String text)
	{
		LivingPopulationSocial.whisper(player, botName, text);
	}

	/** The bot answers through the brain without the player's line echoed (an invite is not something they typed). */
	private void handleWhisperQuietly(Player sender, ColdBot bot, String text)
	{
		_social.handleWhisperQuietly(sender, bot, text);
	}

	/** @return {@code true} if a living bot, hot or only a row, already uses this name (case-insensitive). */
	public boolean hasBotNamed(String name)
	{
		return (name != null) && (botNamed(name) != null);
	}

	/**
	 * A player creating a character has priority over a bot for its name: the bot holding the name gets a new one and keeps
	 * its progress. Not a bot with a custom identity (the Merchant and the named three, whose name is how the code finds
	 * them), and not one whose character is in the world: those return false and the name stays taken.
	 * shortcut: a hot bot is only asked to cool, so that one attempt fails; fine while only a solo player creates characters.
	 * @param name the name the player wants
	 * @return {@code true} when no bot holds the name any more
	 */
	public boolean yieldName(String name)
	{
		final ColdBot bot = (name == null) ? null : botNamed(name);
		if (bot == null)
		{
			return true;
		}
		if ((ColdSeedPlan.titleOf(bot.getName()) != null) || ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName()) || (customBots().ofBot(bot.getId()) != null))
		{
			return false; // a custom bot's name is its design's
		}
		if (_handoff.isHot(bot.getId()))
		{
			_handoff.release(bot.getId());
			return false;
		}
		synchronized (bot)
		{
			if (bot.isHotLock() || PhantomManager.getInstance().livingPopulationPhantoms().containsKey(bot.getId()))
			{
				return false;
			}
			final Set<String> names = new HashSet<>();
			for (ColdBot other : _bots)
			{
				names.add(other.getName().toLowerCase());
			}
			final String old = bot.getName();
			loadUserNames();
			final String fresh = ColdSeedPlan.botName(_random, candidate -> nameTaken(candidate, names) || candidate.equalsIgnoreCase(name));
			if (!_dao.rename(bot, fresh))
			{
				return false;
			}
			if (bot.getCharId() > 0)
			{
				CharInfoTable.getInstance().removeName((int) bot.getCharId()); // the cache reloads the new name on demand
			}
			bot.setName(fresh);
			bot.getDecisions().add(LivingClock.now(), null, "Renamed from " + old + " to " + fresh + ": a player created a character with that name");
			_dao.update(bot);
			LOGGER.info("LivingPopulation: renamed bot " + old + " to " + fresh + " for a new player character.");
		}
		return true;
	}

	/**
	 * Autopilot (testing tool): a real player's own character lives as a hot living bot from where it stands. It gets an
	 * in-memory row built from the character (never saved, never in the population list) and the hot life step drives it
	 * as it drives any hot bot: hunting, leaving a zone it has outgrown, town trips, shopping, the trainer, the class master.
	 * The character must already be on autopilot. Game thread.
	 * @param player the character
	 * @return null when it started, else why not
	 */
	public String pilot(Player player)
	{
		if (!_started.get() || !_travel || (_handoff.life() == null))
		{
			return "Living Population is not running with travel on.";
		}
		if (LivingClock.speed() > 1)
		{
			return "the cold simulation runs at " + LivingClock.speed() + "x (SimSpeed), where no living bot goes hot; set it back to 1 first";
		}
		if (Crafters.isCrafter(player.getPlayerClass().getId()))
		{
			return "an Artisan, Warsmith or Maestro would run the Merchant's crafting trade, which is not made for a real character";
		}
		if (player.getTotalSubClasses() > 0)
		{
			return "a character with subclasses would have its base class changed at the class master";
		}
		final ColdLife.Context life = _handoff.life();
		final long now = LivingClock.now();
		final ColdBot bot = new ColdBot();
		bot.setId(-player.getObjectId());
		bot.setCharId(player.getObjectId());
		bot.setName(player.getName());
		final String race = raceLabel(player);
		bot.setRace(race);
		bot.setRegion(race);
		bot.setClassId(player.getPlayerClass().getId());
		bot.setLevel(player.getLevel());
		bot.setExpIntoLevel(Math.max(0L, player.getExp() - ExperienceData.getInstance().getExpForLevel(player.getLevel())));
		bot.setSp(player.getSp());
		bot.setAdena(player.getAdena());
		bot.setX(player.getX());
		bot.setY(player.getY());
		bot.setZ(player.getZ());
		bot.setActivity(ColdLife.HUNTING);
		bot.setPhase("hot");
		bot.setGoal("hunting");
		bot.setCreatedAt(now);
		bot.setUpdatedAt(now);
		bot.setLastResolvedAt(now);
		bot.setNextResolveAt(Long.MAX_VALUE);
		bot.setHotLock(true);
		final ZoneCatalog.Zone zone = _catalog.zoneAt(new ZoneCatalog.Point(player.getX(), player.getY(), player.getZ()), 3000);
		if (zone != null)
		{
			bot.setZone(zone.name());
		}
		else
		{
			ColdLife.adoptStartingZone(bot, _catalog);
		}
		if (life.skills() != null)
		{
			// Its class skills as it knows them now; the trainer adds to them from here.
			final Set<Integer> tree = new HashSet<>();
			for (SkillLearn learn : SkillTreeData.getInstance().getCompleteClassSkillTree(player.getPlayerClass()).values())
			{
				tree.add(learn.getSkillId());
			}
			final Map<Integer, Integer> known = new TreeMap<>();
			player.getAllSkills().stream().filter(skill -> tree.contains(skill.getId())).forEach(skill -> known.put(skill.getId(), skill.getLevel()));
			bot.setSkills(SkillPlanner.encode(known));
		}
		if (life.gear() != null)
		{
			ColdLife.setLiveGear(bot, PhantomManager.getInstance().livingGearOf(player), life.gear());
			// No enchants recorded: a pilot's row weighs everything at +0 and never sets the player's enchants, as on main (HotColdHandoff.recordEnchants).
		}
		// What it carries now, so its first decision is not a restock trip it does not need (and the first supply sync
		// does not overwrite the character's real stacks with an empty row).
		HotColdHandoff.captureSupplies(bot, player);
		bot.getDecisions().add(now, null, "Autopilot: " + player.getName() + " lives as a hot living bot from here" + ((bot.getZone() != null) ? (", in " + bot.getZone()) : ""));
		if (!PhantomManager.getInstance().setAutopilotLiving(player, bot.getId()) || !_handoff.attachPilot(bot, player))
		{
			PhantomManager.getInstance().setAutopilotLiving(player, 0L);
			return "the living-bot hand-off is not running.";
		}
		return null;
	}

	/**
	 * Autopilot (testing tool): stops living a player's character as a bot and gives back what its row's bag holds.
	 * @param player the character
	 */
	public void unpilot(Player player)
	{
		final long id = -player.getObjectId();
		if (_handoff.pilotRow(id) != null)
		{
			// Its gear order and wish end with it (the row is gone after this); the order lapses the normal way while the
			// character is still hot, so an advance is refunded to it.
			_orders.gearOrders().clearWish(id);
			final GearOrders.Order gone = _orders.gearOrders().remove(id);
			if (gone != null)
			{
				lapse(gone, botById(gone.crafter()));
			}
		}
		if (_handoff.detachPilot(id) != null)
		{
			PhantomManager.getInstance().setAutopilotLiving(player, 0L);
		}
	}

	/** @return what an autopilot living as a bot is doing, in plain words, or null when it is not one */
	public String pilotStatus(Player player)
	{
		final ColdBot bot = _handoff.pilotRow(-player.getObjectId());
		return (bot == null) ? null : LivingChat.activity(bot.getActivity(), ground(bot.getZone()), bot.getTown());
	}

	/** What a living bot is doing and where, for the watch test command. */
	public record Watched(String name, int x, int y, int z, int level, String doing)
	{
	}

	/** @return the living bot with this name (hot or only a row), or null */
	public Watched watched(String name)
	{
		final ColdBot bot = (name == null) ? null : botNamed(name);
		if (bot == null)
		{
			return null;
		}
		return new Watched(bot.getName(), bot.getX(), bot.getY(), bot.getZ(), bot.getLevel(), LivingChat.activity(bot.getActivity(), ground(bot.getZone()), bot.getTown()));
	}

	/** "Human", "Elf", "DarkElf", "Orc" or "Dwarf", as the rows name races. */
	private static String raceLabel(Player player)
	{
		switch (player.getRace())
		{
			case ELF:
				return "Elf";
			case DARK_ELF:
				return "DarkElf";
			case ORC:
				return "Orc";
			case DWARF:
				return "Dwarf";
			default:
				return "Human";
		}
	}

	private ColdBot botNamed(String name)
	{
		for (ColdBot candidate : _bots)
		{
			if (name.equalsIgnoreCase(candidate.getName()))
			{
				return candidate;
			}
		}
		return null;
	}

	/** "ELVEN_MYSTIC" or "DarkElf" as "Elven Mystic" or "Dark Elf". */
	private static String displayName(Object value)
	{
		return LivingPopulationSocial.displayName(value);
	}

	public static LivingPopulationManager getInstance()
	{
		return SingletonHolder.INSTANCE;
	}

	private static class SingletonHolder
	{
		protected static final LivingPopulationManager INSTANCE = new LivingPopulationManager();
	}
}
