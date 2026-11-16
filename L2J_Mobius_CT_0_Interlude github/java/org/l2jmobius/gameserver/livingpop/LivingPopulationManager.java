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
	}

	private LivingPopulationConfig _config = LivingPopulationConfig.defaults();
	private TravelConfig _travelConfig = TravelConfig.defaults();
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
	private long _nextParty; // the next real party id (resolver thread)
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
	private final List<AbstractEventListener> _questKillListeners = new ArrayList<>(); // on the quest monsters' templates, so a live bot's kill of one rolls its quest drop (item 17C)
	private volatile ColdQuest.Data _quests; // the class quests the cold quest runner walks (quest_steps.tsv), loaded with the fight tables
	private volatile boolean _expGap = true; // no hunting experience when outleveled for the zone, like the server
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
	private volatile ColdLife.Storage _storage = new ItemStorage(5, 50, 0.8); // BotItems: bots keep their loot as real items by id (null: the old loot value)
	private volatile boolean _stockSaving; // false when the saved stock could not be read, so a save never overwrites it
	private final Map<String, Map<Integer, Double>> _zoneGear = new ConcurrentHashMap<>(); // zone|level|spoiler -> gear drop chances
	private volatile GearCatalog _gear; // gear kept per slot (travel and GearSlots on), else null
	private final Map<Integer, List<SkillPlanner.Entry>> _skillTrees = new ConcurrentHashMap<>(); // class id -> skill tree
	private final Map<String, Double> _spRatios = new ConcurrentHashMap<>(); // zone -> SP earned per experience point
	private volatile boolean _travel = false; // Phase 5 travel active (switch on and a usable catalog loaded)
	private final Random _random = new Random();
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
	private final Map<String, Map<Integer, ColdMatchup.Row>> _coldRows = new LinkedHashMap<>(256, 0.75f, true)
	{
		private static final long serialVersionUID = 1L;

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Map<Integer, ColdMatchup.Row>> eldest)
		{
			return size() > 4096;
		}
	};
	private long _nextBirthAt; // when the next wave of new bots is born (resolver thread)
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
	private final Set<Long> _failedBots = ConcurrentHashMap.newKeySet(); // bots whose resolve failed, logged with the stack once each (FPC-459)
	private int _resolveCursor = 0; // round-robin start index for the resolver, so a large population is advanced fairly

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
	 * @param expLevelGap whether hunting gives no experience when the bot is {@code MonsterExpMaxLevelDifference} or more levels away from the zone's monsters (uses the same data file)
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

	/** Every bot decision: to the analysis export when on, and to the GMs watching that bot. Keep it quick (no IO). */
	private void onDecision(ColdBot bot, long at, String key, String text)
	{
		final SimExport export = _export;
		if (export != null)
		{
			export.decision(bot, at, key, text);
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

	/** The gear each bot wore before a test set was put on it (the test-gear module), by bot id; saved so a release after a restart restores it. */
	private final Map<Long, String> _testGearBefore = new ConcurrentHashMap<>();
	/** Whether each held bot had claimed its newbie reward before its test set (the set's stock marks it claimed); given back on a release, saved with the gear. */
	private final Map<Long, Boolean> _testGearReward = new ConcurrentHashMap<>();
	/** The dressing each held bot is in: a release's late callback lifts the hold only while no newer dressing came since (not saved). */
	private final Map<Long, Long> _testGearGen = new ConcurrentHashMap<>();
	private final java.util.concurrent.atomic.AtomicLong _testGearGens = new java.util.concurrent.atomic.AtomicLong();

	/**
	 * @param objectId a character's object id
	 * @return whether it is a living bot's character
	 */
	public boolean isLivingBot(int objectId)
	{
		for (ColdBot bot : _bots)
		{
			if (bot.getCharId() == objectId)
			{
				return true;
			}
		}
		return false;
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
		return onPopulationThread(reply, () ->
		{
			final GearCatalog gear = _gear;
			if (gear == null)
			{
				return "Bots do not keep gear per slot here (GearSlots off), so there is nothing to dress.";
			}
			int dressed = 0;
			int skipped = 0;
			int busy = 0;
			for (ColdBot bot : _bots)
			{
				if ((charIds != null) && !charIds.contains((int) bot.getCharId()))
				{
					continue;
				}
				final int result = dressTestGear(bot, grade, gear);
				if (result > 0)
				{
					dressed++;
					_testGearManual.add(bot.getId()); // dressed by the command: TestGearAll leaves it alone until a release
				}
				else if (result < 0)
				{
					busy++;
				}
				else
				{
					skipped++;
				}
			}
			saveTestGear();
			return dressed + " bot(s) now wear a held " + ((grade < 0) ? "level-fit" : LivingGear.gradeName(grade)) + " test set" + ((skipped > 0) ? (", " + skipped + " skipped (no set of that grade for the class, or gear not set up yet)") : "") + ((busy > 0) ? (", " + busy + " skipped while going live or cooling (run it again)") : "") + ". Release with .testgear release.";
		});
	}

	/**
	 * Gives every held bot back the gear it wore before its test set, and lets it shop for gear again. Runs on the population thread.
	 * @param reply told the result once done
	 * @return the answer now
	 */
	public String testGearRelease(java.util.function.Consumer<String> reply)
	{
		return onPopulationThread(reply, () ->
		{
			final GearCatalog gear = _gear;
			int restored = 0;
			for (Map.Entry<Long, String> entry : new ArrayList<>(_testGearBefore.entrySet()))
			{
				final long id = entry.getKey();
				final ColdBot bot = botById(id);
				if (bot == null)
				{
					endTestHold(id, null); // the bot is gone: nothing to give back
					continue;
				}
				if (gear == null)
				{
					continue; // kept, with its hold: a later release once gear is set up gives it back
				}
				final Map<LivingGear.Slot, Integer> own = LivingGear.decode(entry.getValue());
				final long gen = _testGearGens.incrementAndGet();
				_testGearGen.put(id, gen);
				// The backup and the hold end only once its own gear is back on (for a live bot, after the game thread put it on): a restart or
				// a failure before that keeps the backup on file, and the next release tries again. A newer dressing makes this callback stale.
				wearTestGear(bot, own, gear, "Test set taken off: wears its own gear again", worn ->
				{
					if (!_testGearGen.remove(id, gen))
					{
						return;
					}
					if (worn)
					{
						endTestHold(id, bot);
					}
					else
					{
						LOGGER.warning("LivingPopulation: " + bot.getName() + " could not put all of its own gear back on; its test hold and backup stay (run .testgear release again).");
					}
				});
				restored++;
			}
			_testGearGrade.clear();
			_testGearManual.clear();
			saveTestGear();
			return restored + " bot(s) are given their own gear back and shop for gear as before" + (_testGearBefore.isEmpty() ? "." : " (a live bot's backup is kept until its gear is on).");
		});
	}

	/** Ends a bot's test hold once its own gear is back: drops the backup, gives back its newbie reward flag, lets it shop for gear and saves the file. */
	private void endTestHold(long id, ColdBot bot)
	{
		final Boolean reward = _testGearReward.remove(id);
		if ((bot != null) && (reward != null))
		{
			synchronized (bot)
			{
				bot.setRewardClaimed(reward);
				if (!bot.isHotLock())
				{
					_dao.update(bot);
				}
			}
		}
		_testGearBefore.remove(id);
		ColdLife.holdGear(id, false);
		saveTestGear();
	}

	/** TestGearBots: OFF (none), AUTO (the grade each bot's level allows) or a grade 0 (no grade) to 5 (S). */
	public static final int TEST_GEAR_OFF = -2;
	private static final long TEST_GEAR_EVERY_MS = 60_000L;
	private volatile int _testGearAll = TEST_GEAR_OFF;
	private final Map<Long, Integer> _testGearGrade = new ConcurrentHashMap<>(); // the grade the timed pass last dressed (or tried to dress) a bot in
	private final Set<Long> _testGearManual = ConcurrentHashMap.newKeySet(); // bots the .testgear command dressed: the timed pass does not redress them (not saved)

	/**
	 * Every living bot wears a held test set without a GM command (TestGearBots): {@link #TEST_GEAR_OFF}, -1 for the grade
	 * each bot's level allows (it is dressed again when it reaches a new grade), or a grade. Turning it off later does not
	 * undress anyone: {@code .testgear release} does.
	 * @param grade the setting
	 */
	public void setTestGearAll(int grade)
	{
		_testGearAll = grade;
	}

	/** Once a minute with TestGearBots on: dresses each bot not in its test set yet (new bots, a new grade with AUTO). */
	private void safeTestGearTick()
	{
		final int setting = _testGearAll;
		final GearCatalog gear = _gear;
		if ((setting == TEST_GEAR_OFF) || (gear == null))
		{
			return;
		}
		try
		{
			boolean changed = false;
			for (ColdBot bot : _bots)
			{
				final int wanted = (setting < 0) ? LivingGear.allowedGrade(bot.getLevel()) : setting;
				final Integer done = _testGearGrade.get(bot.getId());
				if ((bot.getGear() == null) || _testGearManual.contains(bot.getId()))
				{
					continue; // not converted to per-slot gear yet, or wearing the set the .testgear command gave it
				}
				if ((done != null) && (done == wanted) && _testGearBefore.containsKey(bot.getId()))
				{
					if (!bot.isHotLock() && (bot.getSoulshots() < (TEST_SPIRITSHOTS / 5L)))
					{
						stockTestBot(bot, gear); // in its set already: its shots topped up
					}
					continue;
				}
				final int result = dressTestGear(bot, wanted, gear);
				if (result >= 0)
				{
					_testGearGrade.put(bot.getId(), wanted); // dressed, or no set of that grade for it: not tried again until its grade changes
				}
				changed |= result > 0;
			}
			if (changed)
			{
				saveTestGear();
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: test gear for every bot failed: " + e.getMessage(), e);
		}
	}

	private volatile GearCatalog _kitCatalog; // item data only, for test sets when bots do not keep gear per slot

	/**
	 * Gives a real character the test set of its class and grade (into its bag) and puts it on.
	 * @param player the character
	 * @param grade 0 (no grade) to 5 (S), or -1 for the grade its level allows
	 * @return how many pieces it was given, 0 when there is no set
	 */
	public int dressPlayer(Player player, int grade)
	{
		GearCatalog catalog = _gear;
		if (catalog == null)
		{
			catalog = _kitCatalog;
			if (catalog == null)
			{
				catalog = new GearCatalog(false, 0);
				_kitCatalog = catalog;
			}
		}
		if (PhantomManager.getInstance().livingBotIdOf(player) < 0)
		{
			player.sendSysMessage("Test gear: not while the autopilot drives this character (its bag review would sell the gear taken off).");
			return 0;
		}
		final int wanted = (grade < 0) ? LivingGear.allowedGrade(player.getLevel()) : grade;
		final Map<LivingGear.Slot, Integer> set = catalog.kit(player.getPlayerClass().getId(), wanted);
		int worn = 0;
		for (int itemId : LivingGear.items(set))
		{
			// A piece it already holds (an earlier test set) is put on again rather than given twice.
			final org.l2jmobius.gameserver.model.item.instance.Item held = player.getInventory().getItemByItemId(itemId);
			final org.l2jmobius.gameserver.model.item.instance.Item item = (held != null) ? held : player.getInventory().addItem(org.l2jmobius.gameserver.model.item.enums.ItemProcessType.REWARD, itemId, 1, player, null);
			if (item != null)
			{
				player.getInventory().equipItem(item);
				if (item.isEquipped())
				{
					worn++;
				}
			}
		}
		if (!set.isEmpty())
		{
			stockTestConsumables(player, wanted);
			player.broadcastUserInfo();
			if (worn < set.size())
			{
				player.sendSysMessage("Test gear: " + (set.size() - worn) + " piece(s) could not be put on and are in your bag.");
			}
		}
		return worn; // the pieces it wears, not the pieces of the set: a set it could not put on is no success
	}

	/** Test loadout amounts: shots, arrows, potions, and casts of each skill's reagent. */
	private static final long TEST_SOULSHOTS = 10_000L;
	private static final long TEST_SPIRITSHOTS = 5_000L;
	private static final long TEST_ARROWS = 10_000L;
	private static final long TEST_POTIONS = 200L;
	private static final long TEST_ESCAPES = 5L;
	private static final long TEST_REAGENT_CASTS = 1_000L;
	private static final int GREATER_HEALING_POTION = 1539;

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
		final Map<Integer, Long> wanted = new java.util.LinkedHashMap<>();
		// The shots its class fires only: the other kind would be sold as loot when the bot cools, adena from nothing.
		if (player.isMageClass())
		{
			wanted.put(LivingSupplies.shotIdForGrade(10, grade, true), TEST_SPIRITSHOTS); // class 10 (a mage): blessed spiritshots
		}
		else
		{
			wanted.put(LivingSupplies.shotIdForGrade(0, grade, false), TEST_SOULSHOTS); // class 0 (a fighter): soulshots
		}
		final org.l2jmobius.gameserver.model.item.instance.Item weapon = player.getActiveWeaponInstance();
		if ((weapon != null) && (weapon.getItemType() == org.l2jmobius.gameserver.model.item.type.WeaponType.BOW))
		{
			wanted.put(LivingSupplies.arrowIdForGrade(grade), TEST_ARROWS);
		}
		wanted.put(GREATER_HEALING_POTION, TEST_POTIONS);
		wanted.put(LivingSupplies.SCROLL_OF_ESCAPE, TEST_ESCAPES);
		for (org.l2jmobius.gameserver.model.skill.Skill skill : player.getAllSkills())
		{
			if ((skill != null) && !skill.isPassive() && (skill.getItemConsumeId() > 0) && (skill.getItemConsumeCount() > 0))
			{
				wanted.merge(skill.getItemConsumeId(), skill.getItemConsumeCount() * TEST_REAGENT_CASTS, Math::max);
			}
		}
		for (Map.Entry<Integer, Long> entry : wanted.entrySet())
		{
			final long lack = entry.getValue() - player.getInventory().getInventoryItemCount(entry.getKey(), -1);
			if ((entry.getKey() > 0) && (lack > 0L) && (ItemData.getInstance().getTemplate(entry.getKey()) != null))
			{
				player.getInventory().addItem(org.l2jmobius.gameserver.model.item.enums.ItemProcessType.REWARD, entry.getKey(), (int) Math.min(Integer.MAX_VALUE, lack), player, null);
			}
		}
	}

	/**
	 * A held bot carries the shots and arrows of its test set's grade, topped up (cold: the counts on its row; live: the
	 * items too, see {@link #stockTestConsumables}), so it never hunts without them because nobody sells them.
	 */
	private void stockTestBot(ColdBot bot, GearCatalog gear)
	{
		synchronized (bot)
		{
			final int shot = shotOf(bot, gear.tierStep());
			if (bot.getShotItem() != shot)
			{
				bot.setShotItem(shot);
				bot.setSoulshots(0L);
			}
			bot.setSoulshots(Math.max(bot.getSoulshots(), LivingSupplies.isMystic(bot.getClassId()) ? TEST_SPIRITSHOTS : TEST_SOULSHOTS));
			final int arrow = ColdLife.arrowFor(bot, gear, gear.tierStep());
			if (arrow != 0)
			{
				bot.setArrows(arrow, Math.max((bot.getArrowItem() == arrow) ? bot.getArrows() : 0L, TEST_ARROWS));
			}
			bot.setRewardClaimed(true);
		}
	}

	/**
	 * TestGearAll on AUTO: a real character that levels into a new grade gets that grade's test set, as the bots do.
	 * @param player the character
	 * @param oldLevel its level before
	 * @param newLevel its level now
	 */
	public void onPlayerLevel(Player player, int oldLevel, int newLevel)
	{
		if ((_testGearAll != -1) || (player == null) || (player.getClient() == null) || player.isBuddyBot() || (LivingGear.allowedGrade(newLevel) <= LivingGear.allowedGrade(oldLevel)))
		{
			return;
		}
		if (dressPlayer(player, LivingGear.allowedGrade(newLevel)) > 0) // (the event fires before the level is raised: the grade comes from the new level)
		{
			player.sendSysMessage("Test gear: you reached " + LivingGear.gradeName(LivingGear.allowedGrade(newLevel)) + " grade and got its test set.");
		}
	}

	/** @return how many living bots wear a held test set */
	public int testGearHeld()
	{
		int held = 0;
		for (ColdBot bot : _bots)
		{
			if (_testGearBefore.containsKey(bot.getId()))
			{
				held++;
			}
		}
		return held;
	}

	/** Runs a GM command's work on the population thread and tells the result. */
	private String onPopulationThread(java.util.function.Consumer<String> reply, java.util.function.Supplier<String> work)
	{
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
					reply.accept(work.get());
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: test gear failed: " + e.getMessage(), e);
					reply.accept("That failed, see the server log.");
				}
			});
		}
		catch (RejectedExecutionException e)
		{
			return "The simulation is stopping.";
		}
		return "Working on it...";
	}

	/**
	 * Puts the test set of the grade on one bot and holds it (population thread).
	 * @return 1 when dressed, 0 when there is no set (no set of that grade for its class, or its row has no per-slot gear
	 *         yet), -1 when it is between cold and live (its character is not there to dress)
	 */
	private int dressTestGear(ColdBot bot, int grade, GearCatalog gear)
	{
		final int wanted;
		final Map<LivingGear.Slot, Integer> set;
		synchronized (bot)
		{
			if (bot.getGear() == null)
			{
				return 0; // a row from before gear was kept per slot: the resolver converts it first
			}
			if (bot.isHotLock() && ((World.getInstance().getPlayer((int) bot.getCharId()) == null) || !_handoff.isHot(bot.getId())))
			{
				return -1;
			}
			wanted = (grade < 0) ? LivingGear.allowedGrade(bot.getLevel()) : grade;
			final LivingGear.Fit fit = ColdLife.classFit(gear, bot.getClassId(), bot.getId(), bot.getLevel());
			set = gear.kit(fit, wanted, ColdLife.wearerOf(bot, fit));
			if (set.isEmpty())
			{
				return 0;
			}
			if (_testGearBefore.putIfAbsent(bot.getId(), bot.getGear()) == null) // its own gear, not an earlier test set
			{
				_testGearReward.put(bot.getId(), bot.isRewardClaimed()); // stockTestBot marks it claimed for the hold; a release gives this back
			}
			_testGearGen.put(bot.getId(), _testGearGens.incrementAndGet()); // a pending release's callback is stale now
			ColdLife.holdGear(bot.getId(), true);
		}
		wearTestGear(bot, set, gear, "Wears a held " + LivingGear.gradeName(wanted) + " test set: " + gearNames(set), worn ->
		{
		});
		stockTestBot(bot, gear);
		return 1;
	}

	/** Puts a set on a bot's row, and on its character when it is live (population thread). */
	/**
	 * @param dressing whether this puts a test set on (a live bot also gets the test loadout), else its own gear back
	 * @param after runs once the gear is on the row and, for a live bot, on its character (on the thread that did it)
	 */
	private void wearTestGear(ColdBot bot, Map<LivingGear.Slot, Integer> set, GearCatalog gear, String note, java.util.function.Consumer<Boolean> after)
	{
		final boolean live;
		synchronized (bot)
		{
			ColdLife.setGear(bot, set, gear);
			bot.getDecisions().add(LivingClock.now(), null, note);
			live = bot.isHotLock();
			if (!live)
			{
				_dao.update(bot);
			}
		}
		final Player player = live ? World.getInstance().getPlayer((int) bot.getCharId()) : null;
		if (player == null)
		{
			after.accept(true);
			return;
		}
		// The live character changes on a game thread, under the bot's monitor like the handoff's own steps.
		ThreadPool.execute(() ->
		{
			synchronized (bot)
			{
				if (bot.isHotLock() && _handoff.isHot(bot.getId()) && (World.getInstance().getPlayer((int) bot.getCharId()) == player))
				{
					boolean worn = false;
					try
					{
						PhantomManager.getInstance().livingWearGear(player, LivingGear.items(set)); // (its test shots and arrows come from the row: stockTestBot, then the supply sync)
						final Map<LivingGear.Slot, Integer> on = PhantomManager.getInstance().livingGearOf(player);
						ColdLife.setGear(bot, on, gear); // what it could put on
						worn = LivingGear.items(on).containsAll(LivingGear.items(set));
					}
					catch (Exception e)
					{
						LOGGER.log(Level.WARNING, "LivingPopulation: putting gear on " + bot.getName() + " failed: " + e.getMessage(), e);
					}
					after.accept(worn); // a release lifts the hold and drops the backup only when its own gear is all on
					return;
				}
			}
			// It cooled in between and the handoff wrote its live gear back: set the row again on the population thread.
			final ScheduledExecutorService executor = _executor;
			if (executor != null)
			{
				executor.execute(() ->
				{
					synchronized (bot)
					{
						if (!bot.isHotLock())
						{
							ColdLife.setGear(bot, set, gear);
							_dao.update(bot);
						}
					}
					after.accept(true);
				});
			}
			else
			{
				after.accept(false); // stopping: the backup stays for the next start
			}
		});
	}

	private Path testGearFile()
	{
		return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-testgear.txt");
	}

	/** Writes the held bots' own gear (and whether they had claimed their newbie reward) through a temporary file, so a crash mid-write never leaves a cut file. */
	private synchronized void saveTestGear()
	{
		try
		{
			final Path file = testGearFile();
			if (_testGearBefore.isEmpty())
			{
				Files.deleteIfExists(file);
				return;
			}
			final StringBuilder sb = new StringBuilder();
			for (Map.Entry<Long, String> entry : _testGearBefore.entrySet())
			{
				final Boolean reward = _testGearReward.get(entry.getKey());
				sb.append(entry.getKey()).append('\t').append(entry.getValue());
				if (reward != null)
				{
					sb.append('\t').append(reward ? "reward=1" : "reward=0");
				}
				sb.append('\n');
			}
			final Path temp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(temp, sb.toString(), StandardCharsets.UTF_8);
			try
			{
				Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
			}
			catch (java.nio.file.AtomicMoveNotSupportedException e)
			{
				Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not write the test gear file: " + e.getMessage(), e);
		}
	}

	/** A hold survives a restart: the bots go on wearing their test set until released. */
	private void loadTestGear()
	{
		try
		{
			final Path file = testGearFile();
			if (!Files.exists(file))
			{
				return;
			}
			for (String line : Files.readAllLines(file, StandardCharsets.UTF_8))
			{
				final int tab = line.indexOf('\t');
				try
				{
					if (tab > 0)
					{
						final long id = Long.parseLong(line.substring(0, tab).trim());
						String rest = line.substring(tab + 1);
						final int flag = rest.lastIndexOf("\treward=");
						if (flag >= 0)
						{
							_testGearReward.put(id, rest.substring(flag + 8).trim().equals("1"));
							rest = rest.substring(0, flag);
						}
						_testGearBefore.put(id, rest);
						ColdLife.holdGear(id, true);
					}
				}
				catch (NumberFormatException e)
				{
					LOGGER.warning("LivingPopulation: skipped a damaged line of the test gear file: " + line);
				}
			}
			LOGGER.info("LivingPopulation: " + _testGearBefore.size() + " bot(s) still wear a held test set (.testgear release to end it).");
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the test gear file: " + e.getMessage(), e);
		}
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

	private volatile int _fishPercent; // share of departures to hunt that go fishing instead (0 off)
	private volatile long _fishMs;
	private volatile int _fishChampionCatches;
	private final Map<Long, Long> _fishRolled = new ConcurrentHashMap<>(); // bot -> the departure it was rolled for (its leg's start)
	/** How far from its town a bot goes to fish at a fishing zone (else it fishes by the town, unseen). */
	private static final int FISH_SPOT_RANGE = 20_000;
	private final Map<Long, Integer> _fishEntered = new ConcurrentHashMap<>(); // bot -> catches entered in this week's Fishing Championship
	private volatile long _fishWeek; // the championship's end the counts are for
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
		_fishPercent = Math.max(0, Math.min(100, percent));
		_fishMs = Math.max(1, minutes) * 60_000L;
		_fishChampionCatches = Math.max(0, championCatches);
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
			return 0L;
		}
		final double share = (_shopPriceMin + (_random.nextDouble() * (_shopPriceMax - _shopPriceMin))) / 100.0;
		final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
		return TownStock.shopListPrice(shop, (item == null) ? 0L : Math.max(0L, item.getReferencePrice() / 2L), _traders.pricePercent(), share);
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
		}, want -> !saving || (want.wantedBy() == SERVER_WANT), now);
		if ((entry != null) && (entry != before))
		{
			final ColdBot crafter = botById(entry.wantedBy());
			final ItemTemplate item = ItemData.getInstance().getTemplate(entry.itemId());
			events.add(new DecisionLog.Event(null, "Took up a want posted in " + entry.town() + ": " + DecisionLog.num(entry.remaining()) + " " + ((item == null) ? ("item " + entry.itemId()) : item.getName()) + " for " + ((entry.wantedBy() == SERVER_WANT) ? "the server's recipe goals" : (crafter == null) ? "a crafter" : crafter.getName()) + " (" + entry.chasers().size() + " of " + entry.needed() + " hunters on it)"));
		}
	}

	/** A crafter posts what keeps it from crafting a piece a hunter wishes for, so hunters bring it in. */
	private void postWants(GearCrafting.Recipe recipe, long wisher, GearCrafting.Market market, long now)
	{
		for (ColdBot crafter : _bots)
		{
			final Crafters.Trade trade = tradeOf(crafter);
			if ((trade == null) || !trade.gear() || (crafter.getId() == wisher) || (!isBotId(wisher) && !ShotCrafting.MERCHANT.equalsIgnoreCase(crafter.getName())))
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
		_storage = on ? new ItemStorage(Math.max(0, futureGearLevels), Math.max(1, Math.min(100, loadPercent)), Math.max(1, Math.min(100, townAtPercent)) / 100.0) : null;
	}

	/**
	 * How bots keep their items: the vendor price is half the reference price, as in the game; a bag has the inventory
	 * slots of Player.ini less the slots its worn gear and supplies take, and a share of the class's weight limit (the
	 * game's own: its base CON bonus times 69,000 times AltWeightLimit) less what its gear and supplies weigh; a
	 * warehouse has the warehouse slots of Player.ini (dwarves get more of both) and no weight limit, as in the game.
	 */
	private final class ItemStorage implements ColdLife.Storage
	{
		// Adena, soulshots or spiritshots, potions, Scrolls of Escape and arrows each take a bag slot of a live bot.
		private static final int SUPPLY_SLOTS = 5;
		private static final int ESCAPE_ID = 736;
		private static volatile double[] _conBonus; // CON value to weight limit bonus, from data/stats/statBonus.xml

		private final int _futureGearLevels;
		private final int _loadPercent;
		private final double _townAt;
		private final BotItems.Catalog _catalog = new BotItems.Catalog()
		{
			@Override
			public long vendorPrice(int itemId)
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				return ((item == null) || !item.isSellable() || item.isQuestItem()) ? 0L : Math.max(0L, item.getReferencePrice() / 2L);
			}

			@Override
			public boolean stackable(int itemId)
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				return (item != null) && item.isStackable();
			}

			@Override
			public long weight(int itemId)
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				return (item == null) ? 0L : Math.max(0, item.getWeight());
			}
		};

		ItemStorage(int futureGearLevels, int loadPercent, double townAt)
		{
			_futureGearLevels = futureGearLevels;
			_loadPercent = loadPercent;
			_townAt = townAt;
		}

		@Override
		public long loadLimit(ColdBot bot)
		{
			final PlayerTemplate template = PlayerTemplateData.getInstance().getTemplate(bot.getClassId());
			final double[] bonus = conBonus();
			if ((template == null) || (bonus == null))
			{
				return Long.MAX_VALUE; // no weight data: slots alone
			}
			final int con = Math.max(0, Math.min(bonus.length - 1, template.getBaseCON()));
			final long maxLoad = (long) Math.floor(bonus[con] * 69000 * PlayerConfig.ALT_WEIGHT_LIMIT);
			long fixed = 0;
			for (int itemId : ColdLife.gearOf(bot).values())
			{
				fixed += _catalog.weight(itemId);
			}
			for (int potion : LivingSupplies.POTION_IDS)
			{
				fixed += bot.getPotionCount(potion) * _catalog.weight(potion);
			}
			fixed += bot.getArrows() * _catalog.weight(bot.getArrowItem());
			fixed += bot.getEscapes() * _catalog.weight(ESCAPE_ID);
			if (bot.getShotItem() > 0)
			{
				fixed += bot.getSoulshots() * _catalog.weight(bot.getShotItem());
			}
			return Math.max(0L, ((maxLoad * _loadPercent) / 100L) - fixed);
		}

		@Override
		public double townAt()
		{
			return _townAt;
		}

		/** @return the game's CON bonus table (index = CON), read once from the same file the server uses, or null */
		private static double[] conBonus()
		{
			double[] bonus = _conBonus;
			if (bonus != null)
			{
				return (bonus.length == 0) ? null : bonus;
			}
			bonus = new double[0];
			try
			{
				final java.io.File file = new java.io.File(org.l2jmobius.gameserver.config.ServerConfig.DATAPACK_ROOT, "data/stats/statBonus.xml");
				final javax.xml.parsers.DocumentBuilderFactory factory = javax.xml.parsers.DocumentBuilderFactory.newInstance();
				factory.setIgnoringComments(true);
				final org.w3c.dom.NodeList stats = factory.newDocumentBuilder().parse(file).getElementsByTagName("CON");
				final Map<Integer, Double> values = new HashMap<>();
				int max = -1;
				for (int i = 0; i < stats.getLength(); i++)
				{
					for (org.w3c.dom.Node node = stats.item(i).getFirstChild(); node != null; node = node.getNextSibling())
					{
						if ("stat".equalsIgnoreCase(node.getNodeName()))
						{
							final int value = Integer.parseInt(node.getAttributes().getNamedItem("value").getNodeValue());
							values.put(value, Double.parseDouble(node.getAttributes().getNamedItem("bonus").getNodeValue()));
							max = Math.max(max, value);
						}
					}
				}
				if (max >= 0)
				{
					bonus = new double[max + 1];
					for (Map.Entry<Integer, Double> entry : values.entrySet())
					{
						bonus[entry.getKey()] = entry.getValue();
					}
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not read the CON bonus table, bots count bag slots only: " + e.getMessage(), e);
			}
			_conBonus = bonus;
			return (bonus.length == 0) ? null : bonus;
		}

		@Override
		public BotItems.Catalog catalog()
		{
			return _catalog;
		}

		@Override
		public int carryLimit(ColdBot bot)
		{
			final int slots = dwarf(bot) ? PlayerConfig.INVENTORY_MAXIMUM_DWARF : PlayerConfig.INVENTORY_MAXIMUM_NO_DWARF;
			int kinds = 0; // each kind of potion it carries takes a slot of its own
			for (int potion : LivingSupplies.POTION_IDS)
			{
				kinds += (bot.getPotionCount(potion) > 0) ? 1 : 0;
			}
			final int guild = FishRewards.slots(SkillPlanner.decode(bot.getSkills()), FishRewards.INVENTORY_SKILL); // Expand Inventory from the Fishing Guild
			return Math.max(0, slots + guild - ColdLife.gearOf(bot).size() - SUPPLY_SLOTS - Math.max(0, kinds - 1));
		}

		private volatile FishRewards.Data _fishRewards;

		@Override
		public FishRewards.Data fishRewards()
		{
			FishRewards.Data data = _fishRewards;
			if (data == null)
			{
				try
				{
					final java.io.File root = new java.io.File(org.l2jmobius.gameserver.config.ServerConfig.DATAPACK_ROOT, "data");
					final Map<Integer, List<FishRewards.Group>> opens = new HashMap<>();
					for (String file : new String[]
					{
						"02100-02199.xml",
						"02200-02299.xml"
					})
					{
						try (java.io.InputStream in = new java.io.FileInputStream(new java.io.File(root, "stats/skills/" + file)))
						{
							opens.putAll(FishRewards.parseOpens(in));
						}
					}
					final Map<Integer, Long> proofs;
					try (java.io.InputStream in = new java.io.FileInputStream(new java.io.File(root, "multisell/009.xml")))
					{
						proofs = FishRewards.parseExchange(in);
					}
					final Map<Integer, List<FishRewards.Step>> steps = new HashMap<>();
					for (org.l2jmobius.gameserver.model.skill.holders.SkillLearn learn : org.l2jmobius.gameserver.data.xml.SkillTreeData.getInstance().getFishingSkillTree().values())
					{
						if ((learn.getSkillId() == FishRewards.INVENTORY_SKILL) || (learn.getSkillId() == FishRewards.STORAGE_SKILL))
						{
							for (org.l2jmobius.gameserver.model.item.holders.ItemHolder cost : learn.getRequiredItems())
							{
								if (cost.getId() == FishRewards.PROOF)
								{
									steps.computeIfAbsent(learn.getSkillId(), k -> new ArrayList<>()).add(new FishRewards.Step(learn.getSkillId(), learn.getSkillLevel(), learn.getGetLevel(), cost.getCount()));
								}
							}
						}
					}
					steps.values().forEach(list -> list.sort(java.util.Comparator.comparingInt(FishRewards.Step::level)));
					data = new FishRewards.Data(Map.copyOf(opens), Map.copyOf(proofs), Map.copyOf(steps));
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: could not read what fishing gives, bots sell their catch: " + e.getMessage(), e);
					data = new FishRewards.Data(Map.of(), Map.of(), Map.of()); // shortcut: a failed read caches empty data until restart, upgrade to a retry if the files can change live
				}
				_fishRewards = data;
			}
			return data;
		}

		@Override
		public int warehouseLimit(ColdBot bot)
		{
			return Math.max(0, (dwarf(bot) ? PlayerConfig.WAREHOUSE_SLOTS_DWARF : PlayerConfig.WAREHOUSE_SLOTS_NO_DWARF) + FishRewards.slots(SkillPlanner.decode(bot.getSkills()), FishRewards.STORAGE_SKILL)); // Expand Storage from the Fishing Guild
		}

		@Override
		public String name(int itemId)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			return (item == null) ? null : item.getName();
		}

		@Override
		public int futureGearLevels()
		{
			return _futureGearLevels;
		}

		/**
		 * The town trader, while town stock reaches the shops. It buys an item until the town's stock holds its cap of it.
		 * Only the NPC vendor takes no grade gear, no grade shots, arrows and potions (FPC-473), fish, and items players
		 * cannot trade.
		 */
		@Override
		public BotItems.Market market(ColdBot bot, String town)
		{
			if ((town == null) || !_townStockShops)
			{
				return null;
			}
			return new BotItems.Market()
			{
				@Override
				public long room(int itemId)
				{
					// A wanted item is taken past the usual cap, as many as the crafters still want.
					return Math.max(Math.max(0L, traderCap(town, itemId, _catalog.stackable(itemId)) - _townStock.reservedCount(town, itemId)), _wanted.remaining(itemId));
				}

				@Override
				public boolean vendorOnly(int itemId)
				{
					final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
					if ((item == null) || !item.isTradeable() || (_catalog.vendorPrice(itemId) <= 0L))
					{
						return true;
					}
					if (isFish(itemId))
					{
						return true; // FPC-388: the trader does not stock fish (nobody buys them, so they filled the town stores); the vendor takes them
					}
					if (item.getCrystalType() != CrystalType.NONE)
					{
						return false;
					}
					if ((item instanceof EtcItem etc) && ((etc.getItemType() == EtcItemType.SHOT) || (etc.getItemType() == EtcItemType.ARROW) || (etc.getItemType() == EtcItemType.POTION)))
					{
						return true; // FPC-473 (Nick): no grade shots, arrows and potions (antidotes, healing and haste potions) go to the grocer, never to the town shops
					}
					return item.isEquipable(); // no grade gear
				}
			};
		}

		@Override
		public long traderPrice(int itemId)
		{
			return (_catalog.vendorPrice(itemId) * _traders.pricePercent()) / 100L;
		}

		@Override
		public int buyFromTrader(ColdBot bot, String town, List<Integer> itemIds)
		{
			final Map<Integer, Long> reserved = _requests.reserved(-1L); // what players' requests set aside is never sold to a bot
			for (int itemId : itemIds)
			{
				if ((_townStock.count(town, TownStock.TRADER, itemId) - reserved.getOrDefault(itemId, 0L)) <= 0L)
				{
					continue;
				}
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				final long price = Math.max(traderPrice(itemId), (item == null) ? 0L : item.getReferencePrice()); // no NPC shop sells it: the stores' lowest price
				if ((price <= 0L) || (bot.getAdena() < price) || (_townStock.take(town, TownStock.TRADER, itemId, 1) == null))
				{
					continue;
				}
				bot.setAdena(bot.getAdena() - price);
				EconomyLedger.get().money(EconomyLedger.Flow.GEAR, bot, town, price);
				EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, town, itemId, 1L, price);
				bot.getItems().takeIn(itemId, 1L);
				syncShopkeepers();
				return itemId;
			}
			return 0;
		}

		@Override
		public Map<Integer, Long> usedGear(String town)
		{
			final GearCatalog gear = _gear;
			if ((town == null) || !_townStockShops || (gear == null))
			{
				return Map.of();
			}
			final Map<Integer, Long> used = new HashMap<>();
			final Map<Integer, Long> reserved = _requests.reserved(-1L); // what players' requests set aside is never sold to a bot
			// Only what the trader holds: a crafter's parked piece belongs to the hunter it was made for.
			_townStock.totals().getOrDefault(town, Map.of()).forEach((itemId, count) ->
			{
				final long free = _townStock.count(town, TownStock.TRADER, itemId) - reserved.getOrDefault(itemId, 0L);
				if ((free > 0L) && (gear.piece(itemId) != null))
				{
					used.put(itemId, free);
				}
			});
			return used;
		}

		private final Map<Long, String> _storeTown = new java.util.concurrent.ConcurrentHashMap<>(); // cold bots' open listings: bot id to the town
		private final Map<Long, Map<Integer, Long>> _storeItems = new java.util.concurrent.ConcurrentHashMap<>(); // and what they listed (shortcut: not saved, a restart leaves the listing to sell or decay to its owner)

		@Override
		public boolean storeOpen(ColdBot bot)
		{
			return _storeTown.containsKey(bot.getId()) || _handoff.hasStore(bot.getId());
		}

		@Override
		public boolean storeStale(ColdBot bot)
		{
			return bot.isHotLock() && _storeTown.containsKey(bot.getId());
		}

		@Override
		public boolean openStore(ColdBot bot, String town, List<BotStores.Line> sell, List<BotStores.Line> buy)
		{
			if (bot.isHotLock())
			{
				return _handoff.stageStore(bot, sell, buy); // a real store on the live character, opened when it sits
			}
			if (!_townStockShops || sell.isEmpty())
			{
				return false; // shortcut: a cold listing only when the town stock shops are on. A cold bot's BUY is not a store: it buys off the Merchant's shelf while idle (ColdLife.buyIdleShots) has no one to buy from: only its listing in the town stock is seen
			}
			final Map<Integer, Long> items = new HashMap<>();
			for (BotStores.Line line : sell)
			{
				_townStock.add(town, bot.getId(), line.itemId(), line.count()); // the crowd vendors show it and pay the bot when it sells
				items.merge(line.itemId(), line.count(), Long::sum);
			}
			_storeTown.put(bot.getId(), town);
			_storeItems.put(bot.getId(), items);
			LOGGER.info("LivingPopulation: " + bot.getName() + " listed " + items + " in the " + town + " stock (private store)");
			return true;
		}

		@Override
		public boolean openWorkshop(ColdBot bot, List<BotStores.Line> craft)
		{
			return bot.isHotLock() && _handoff.stageStore(bot, List.of(), List.of(), craft); // hot only: a cold crafter has no customer
		}

		@Override
		public Map<Integer, Long> closeStore(ColdBot bot)
		{
			if (_handoff.hasStore(bot.getId()))
			{
				return _handoff.unstageStore(bot, null);
			}
			final String town = _storeTown.remove(bot.getId());
			final Map<Integer, Long> items = _storeItems.remove(bot.getId());
			final Map<Integer, Long> back = new HashMap<>();
			if ((town != null) && (items != null))
			{
				items.forEach((itemId, count) ->
				{
					final long here = Math.min(count, _townStock.count(town, bot.getId(), itemId)); // the rest sold, and its price was paid to the bot
					if ((here > 0L) && (_townStock.take(town, bot.getId(), itemId, here) != null))
					{
						back.put(itemId, here);
					}
				});
				LOGGER.info("LivingPopulation: " + bot.getName() + " closed its " + town + " listing, takes back " + back);
			}
			return back;
		}

		@Override
		public long stocked(String town, int itemId)
		{
			return ((town == null) || !_townStockShops) ? 0L : Math.max(0L, _townStock.count(town, TownStock.TRADER, itemId) - _requests.reserved(-1L).getOrDefault(itemId, 0L));
		}

		@Override
		public long usedPrice(int itemId)
		{
			// What the town's SELL stores ask, at the middle of their range, never below what the trader paid.
			final GearCatalog gear = _gear;
			final long shop = (gear == null) ? 0L : gear.vendorPrice(itemId);
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			final long vendor = (item == null) ? 0L : Math.max(0L, item.getReferencePrice() / 2L);
			if (shop <= 0L)
			{
				return Math.max(traderPrice(itemId), (item == null) ? 0L : item.getReferencePrice()); // no shop sells it: the stores' lowest price
			}
			return TownStock.shopListPrice(shop, vendor, _traders.pricePercent(), (_shopPriceMin + _shopPriceMax) / 200.0);
		}

		@Override
		public boolean buyUsed(ColdBot bot, String town, int itemId, long price)
		{
			// From the trader's own stock only (it paid for it once: the price leaves the bot economy, as for a player buyer), never what a player's request set aside.
			if (((_townStock.count(town, TownStock.TRADER, itemId) - _requests.reserved(-1L).getOrDefault(itemId, 0L)) <= 0L) || (_townStock.take(town, TownStock.TRADER, itemId, 1) == null))
			{
				return false;
			}
			EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, town, itemId, 1L, price);
			syncShopkeepers();
			return true;
		}

		@Override
		public Crystallizer.Items crystalItems()
		{
			return new Crystallizer.Items()
			{
				@Override
				public Crystallizer.Yield yield(int itemId)
				{
					final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
					if ((item == null) || !item.isEquipable() || item.isQuestItem() || (item.getCrystalType() == CrystalType.NONE) || (item.getCrystalCount() <= 0))
					{
						return null;
					}
					final int grade = item.getCrystalType().ordinal(); // D 1 to S 5
					return ((grade < 1) || (grade > 5)) ? null : new Crystallizer.Yield(grade, item.getCrystalCount());
				}

				@Override
				public boolean isProtected(int itemId)
				{
					return crystalProtected().contains(itemId) || _wanted.isWanted(itemId); // a crafter wants it as it is
				}
			};
		}

		@Override
		public long crystalKeep()
		{
			return _crystalKeep;
		}

		@Override
		public double incomePerKill(String zone, int level, boolean spoiler)
		{
			final DropYield.Yield yield = _travelConfig.dropIncome() ? zoneYield(zone, level, spoiler) : null;
			return (yield == null) ? Double.NaN : (yield.adena() + yield.loot());
		}

		@Override
		public long stockFor(String town, int itemId)
		{
			return Math.max(0L, _townStock.count(town, itemId) - _requests.reserved(-1L).getOrDefault(itemId, 0L)); // a player's request's set-aside is never sold to a bot
		}

		@Override
		public long stockPrice(int itemId)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			return Math.max(traderPrice(itemId), (item == null) ? 0L : item.getReferencePrice()); // no NPC shop sells it: the stores' lowest price
		}

		@Override
		public long buyStock(ColdBot bot, String town, int itemId, long count)
		{
			final long price = stockPrice(itemId);
			final long n = (price <= 0L) ? 0L : Math.min(Math.min(count, stockFor(town, itemId)), bot.getAdena() / price);
			final List<TownStock.Listing> taken = (n <= 0L) ? null : _townStock.take(town, itemId, n);
			if (taken == null)
			{
				return 0L;
			}
			final long paid = n * price;
			bot.setAdena(bot.getAdena() - paid);
			EconomyLedger.get().money(EconomyLedger.Flow.GEAR, bot, town, paid);
			final List<Long> shares = TownStock.shares(taken, paid);
			for (int i = 0; i < taken.size(); i++)
			{
				payOwner(taken.get(i).owner(), shares.get(i), EconomyLedger.Flow.BOT_TRADE_IN, town);
			}
			EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, town, itemId, n, paid);
			bot.getItems().takeIn(itemId, n);
			syncShopkeepers();
			return n;
		}

		@Override
		public void toTrader(ColdBot bot, String town, int itemId, long count)
		{
			if (_stockSaving)
			{
				_townStock.stageSale(bot.getId(), town, itemId, count);
			}
			else
			{
				_townStock.add(town, TownStock.TRADER, itemId, count);
			}
			bot.soldToTrader(town, itemId); // its row save writes this listing in the same step
			for (WantedList.Entry filled : _wanted.fill(itemId, count))
			{
				final ColdBot crafter = botById(filled.wantedBy());
				if (crafter != null)
				{
					crafter.getDecisions().add(LivingClock.now(), null, "Its want for " + DecisionLog.num(filled.filled()) + " of item " + filled.itemId() + " is filled: the hunters brought them to the traders");
				}
			}
		}

		@Override
		public double itemsPerKill(String zone, int level, boolean spoiler, int itemId)
		{
			final Map<Integer, Double> items = zoneItems(zone, level, spoiler);
			return items.isEmpty() ? Double.NaN : items.getOrDefault(itemId, 0.0);
		}

		@Override
		public int chasing(ColdBot bot)
		{
			final WantedList.Entry entry = _wanted.chasing(bot.getId());
			return (entry == null) ? 0 : entry.itemId();
		}

		private static boolean dwarf(ColdBot bot)
		{
			return "Dwarf".equalsIgnoreCase(bot.getRace());
		}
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
	private boolean _raidBossesLoaded;
	private volatile boolean _clansOn; // real clans for the bots (LivingClans)
	private volatile LivingClans _clans;
	private volatile LivingSieges _sieges; // living clans take castles from the NPCs (on with the clans; fought on the raid planner and settings)

	/** @param on whether the bots found and join real clans */
	public void setClans(boolean on)
	{
		_clansOn = on;
	}

	/** Living bot shouts (module.ini LivingShouts and the LivingShout* keys); set before {@link #start}. */
	private volatile LivingShouts.Settings _shoutSettings = LivingShouts.Settings.defaults();
	private volatile long _worldLfpAt; // the last looking-for-party shout of any bot (not saved: only spaces lines out)
	private volatile long _worldLfpBot; // the bot that shouted it: a player's "me" or "inv me" in shout answers it (FPC-436)
	private volatile long _worldRecruitAt; // the last clan recruiting shout of any bot (not saved, the same)

	/** @param settings the living bot shout tuning */
	private volatile LivingChatter.Settings _chatter = LivingChatter.OFF;
	private volatile long _worldChatAt; // the last free chat shout of any bot (not saved: a restart waits one interval at most)

	/** @param settings free living chat in shout (FPC-415), or null for off */
	public void setChatter(LivingChatter.Settings settings)
	{
		_chatter = (settings == null) ? LivingChatter.OFF : settings;
	}

	public void setShouts(LivingShouts.Settings settings)
	{
		_shoutSettings = (settings == null) ? LivingShouts.Settings.defaults() : settings;
	}

	/** Whether the raid director is idle though raids are on (no zone model, no gear data, no travel): raid stops are then dropped as with raids off. */
	private volatile boolean _raidsIdle; // written in start(), read on the tick

	/** @param config the raid party settings, or null for no raids */
	public void setRaids(RaidDirector.Config config)
	{
		_raidConfig = config;
	}

	private final Map<String, Npc> _shopkeepers = new HashMap<>(); // shop name to its phantom, while it stands in the world
	private final PlayerRequests _requests = new PlayerRequests(); // what real players asked Sateya for, and what she laid out on their orders (saved)
	private final Map<Long, long[]> _blocked = new ConcurrentHashMap<>(); // hunters held up by stock a player's request set aside: bot id to {product, time}
	private final GearOrders _gearOrders = new GearOrders(); // the book of gear orders the hunters and the Merchant share (saved)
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

	/**
	 * Keeps the Merchant's two phantom shops in step with the town stock: SatDShots in Gludio sells the D shots and
	 * SatCShots in Giran the C shots. A shop opens when its town holds shots, takes in what was added, and closes when
	 * they are gone.
	 */
	synchronized void syncShopkeepers()
	{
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
	private final class MerchantWorkshop implements ColdLife.Workshop
	{
		private final MerchantConfig _config;
		private final int _tierStep;

		MerchantWorkshop(MerchantConfig config, int tierStep)
		{
			_config = config;
			_tierStep = tierStep;
		}

		@Override
		public int shotFor(ColdBot bot)
		{
			return shotOf(bot, _tierStep);
		}

		@Override
		public long shotPrice(String town, int shotItemId)
		{
			return shotFloor(shotItemId);
		}

		@Override
		public boolean suppliesShot(int shotItemId)
		{
			final ShotCrafting.Recipe recipe = ShotCrafting.byShot(shotItemId);
			if (recipe == null)
			{
				return false;
			}
			if (_townStock.count(recipe.saleTown(), shotItemId) > 0L)
			{
				return true;
			}
			for (ColdBot crafter : _bots)
			{
				final Crafters.Trade trade = tradeOf(crafter);
				if ((trade != null) && trade.shots() && ((crafter.getRecipes() & ShotCrafting.bit(recipe)) != 0))
				{
					return true; // a crafter that knows the recipe supplies it
				}
			}
			return false;
		}

		@Override
		public Crafters.Trade trade(ColdBot bot)
		{
			return tradeOf(bot);
		}

		@Override
		public long inFlight(int shotItemId, long exceptBot)
		{
			long count = 0L;
			for (ColdBot crafter : _bots)
			{
				if ((crafter.getId() != exceptBot) && (crafter.getCarryItem() == shotItemId) && (crafter.getCarryCount() > 0L))
				{
					count += crafter.getCarryCount();
				}
			}
			return count;
		}

		@Override
		public String crafterName(long crafterId)
		{
			final ColdBot crafter = botById(crafterId);
			return (crafter == null) ? ShotCrafting.MERCHANT : crafter.getName();
		}

		@Override
		public long buyBack(int shotItemId, long count)
		{
			final ShotCrafting.Recipe recipe = ShotCrafting.byShot(shotItemId);
			ColdBot merchant = null;
			for (ColdBot present : _bots)
			{
				if (ShotCrafting.MERCHANT.equalsIgnoreCase(present.getName()))
				{
					merchant = present;
					break;
				}
			}
			final MerchantConfig config = _merchant;
			if ((recipe == null) || (merchant == null) || (config == null) || (count <= 0L))
			{
				return -1L;
			}
			// She buys back at her plain production price, without the shortage markup, and only what she can pay in full:
			// otherwise the hunter sells to a vendor, so no adena comes from nowhere.
			final long total = count * ShotCrafting.floorPrice(recipe, config.prices());
			final long hot = _handoff.hotAdena(merchant.getId());
			if (hot >= 0L)
			{
				if ((hot < total) || !_handoff.chargeHot(merchant.getId(), total))
				{
					return -1L;
				}
			}
			else
			{
				synchronized (merchant)
				{
					if (merchant.getAdena() < total)
					{
						return -1L;
					}
					merchant.setAdena(merchant.getAdena() - total);
				}
			}
			EconomyLedger.get().money(EconomyLedger.Flow.BOT_TRADE_OUT, merchant, recipe.saleTown(), total);
			EconomyLedger.get().move(EconomyLedger.Move.BOUGHT_BACK, recipe.saleTown(), shotItemId, count, total);
			_townStock.add(recipe.saleTown(), merchant.getId(), shotItemId, count); // onto the shelf, owned by Sateya, whose sales pay her
			syncShopkeepers();
			return total;
		}

		@Override
		public boolean buyShots(String town, int shotItemId, long count, long unitPrice)
		{
			final List<TownStock.Listing> taken = _townStock.take(town, shotItemId, count);
			if (taken == null)
			{
				return false;
			}
			final List<Long> shares = TownStock.shares(taken, count * unitPrice);
			for (int i = 0; i < taken.size(); i++)
			{
				payOwner(taken.get(i).owner(), shares.get(i), EconomyLedger.Flow.BOT_TRADE_IN, town);
			}
			EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, town, shotItemId, count, count * unitPrice);
			return true;
		}

		@Override
		public ShotCrafting.Prices prices()
		{
			return _config.prices();
		}

		@Override
		public boolean crystalFallback()
		{
			return _crystalFallback;
		}

		@Override
		public Map<Integer, Double> wanted()
		{
			final long now = LivingClock.now();
			final Map<Integer, Double> wanted = new HashMap<>();
			for (ShotCrafting.Recipe recipe : ShotCrafting.RECIPES)
			{
				wanted.put(recipe.shotItemId(), _shotDemand.perHour(recipe.saleTown(), recipe.shotItemId(), _config.demandHours(), now).wanted());
			}
			return wanted;
		}

		@Override
		public long onSale(String town, int shotItemId)
		{
			return _townStock.count(town, shotItemId);
		}

		@Override
		public String recipeTown(int recipeItemId, String preferred)
		{
			if (_townStock.count(preferred, recipeItemId) > 0)
			{
				return preferred;
			}
			for (Map.Entry<String, Map<Integer, Long>> town : _townStock.totals().entrySet())
			{
				if (town.getValue().getOrDefault(recipeItemId, 0L) > 0)
				{
					return town.getKey();
				}
			}
			return null;
		}

		@Override
		public boolean wantRecipe(ColdBot crafter, String town, int recipeItemId, long now)
		{
			// Its product is the recipe itself: one want for each recipe, whichever shot crafter posts it first.
			final boolean fresh = _wanted.entries().stream().noneMatch(e -> (e.productId() == recipeItemId) && (e.itemId() == recipeItemId));
			if ((_wanted.want(town, recipeItemId, recipeItemId, crafter.getId(), 1L, now) == null) || !fresh)
			{
				return false;
			}
			final ItemTemplate item = ItemData.getInstance().getTemplate(recipeItemId);
			crafter.getDecisions().add(now, null, "Posted a want in " + town + " for 1 " + ((item == null) ? ("item " + recipeItemId) : item.getName()) + ": no town's traders have it, and it needs it to craft the shots hunters want");
			return true;
		}

		@Override
		public long recipePrice(int recipeItemId)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(recipeItemId);
			return (item == null) ? Long.MAX_VALUE : Math.max(1L, item.getReferencePrice());
		}

		@Override
		public boolean buyRecipe(String town, int recipeItemId, long price)
		{
			final List<TownStock.Listing> taken = _townStock.take(town, recipeItemId, 1);
			if (taken == null)
			{
				return false;
			}
			final List<Long> shares = TownStock.shares(taken, price);
			for (int i = 0; i < taken.size(); i++)
			{
				payOwner(taken.get(i).owner(), shares.get(i), EconomyLedger.Flow.BOT_TRADE_IN, town);
			}
			EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, town, recipeItemId, 1L, price);
			return true;
		}

		@Override
		public void list(String town, long owner, int shotItemId, long count)
		{
			_townStock.add(town, owner, shotItemId, count);
			EconomyLedger.get().move(EconomyLedger.Move.CRAFTED, town, shotItemId, count, 0L);
			syncShopkeepers();
		}

		@Override
		public long craftMs()
		{
			return _config.craftMs();
		}

		@Override
		public double hoursOfStock()
		{
			return _config.hoursOfStock();
		}

		@Override
		public long maxCrafts()
		{
			return _config.maxCrafts();
		}

		@Override
		public GearCrafting.Params gearParams()
		{
			return (_gear == null) ? null : _config.gear();
		}

		@Override
		public GearCrafting.Market gearMarket(double share)
		{
			return (gearParams() == null) ? null : snapshotMarket(share);
		}

		@Override
		public GearCrafting.Market gearMarket(double share, long forBot)
		{
			return (gearParams() == null) ? null : snapshotMarket(share, forBot);
		}

		@Override
		public List<GearCrafting.Recipe> gearRecipes()
		{
			return (gearParams() == null) ? List.of() : gearRecipeList();
		}

		@Override
		public void gearWish(long botId, int botLevel, int productId, long budget, long now)
		{
			final GearCrafting.Recipe recipe = (gearParams() == null) ? null : gearRecipeOf(productId);
			// Only what a gear crafter (not the wisher itself) can craft now is asked for: a wish nobody can fill is no demand.
			final GearCrafting.Market market = (recipe == null) ? null : snapshotMarket(GearCrafting.STOCK_SHARE);
			if ((recipe != null) && anyCrafterCan(recipe, botId, market))
			{
				_gearOrders.wish(botId, botLevel, productId, budget, now);
				_blocked.remove(botId);
				_wanted.withdraw(productId); // nothing is lacking for it any more
			}
			else
			{
				_gearOrders.clearWish(botId);
				if (recipe != null)
				{
					postWants(recipe, botId, market, now); // lacking materials or the recipe: a crafter asks the hunters for them
				}
				// Held up only by stock a player's request has set aside? Remembered, so the player can be asked.
				if ((recipe != null) && anyCrafterCan(recipe, botId, snapshotMarket(GearCrafting.STOCK_SHARE, PlayerRequests.ALL_FREE)))
				{
					_blocked.put(botId, new long[]
					{
						productId,
						now
					});
				}
			}
		}

		@Override
		public boolean gearPlayerBusy()
		{
			// A request holds the hunters back only while its player is online and for its first hour: an absent or slow
			// player cannot stall everyone's gear, and once the hunters wish again the player can be asked to go ahead.
			final long now = LivingClock.now();
			for (PlayerRequests.Request request : _requests.all())
			{
				if (((now - request.since()) < REQUEST_BUSY_MS) && (World.getInstance().getPlayer((int) request.playerId()) != null))
				{
					return true;
				}
			}
			for (GearOrders.Order order : _gearOrders.orders(GearOrders.State.CRAFTING))
			{
				if (!isBotId(order.botId()))
				{
					return true;
				}
			}
			for (GearOrders.Order order : _gearOrders.orders(GearOrders.State.READY))
			{
				if (!isBotId(order.botId()))
				{
					return true;
				}
			}
			return false;
		}

		@Override
		public ColdBot gearBot(long botId)
		{
			for (ColdBot bot : _bots)
			{
				if (bot.getId() == botId)
				{
					return bot;
				}
			}
			return null;
		}

		@Override
		public long gearFunds(long botId)
		{
			final long hot = _handoff.hotAdena(botId);
			if (hot >= 0L)
			{
				return hot;
			}
			final ColdBot bot = gearBot(botId);
			if (bot != null)
			{
				return bot.getAdena();
			}
			final Player player = World.getInstance().getPlayer((int) botId); // a real player asking for a piece
			return ((player == null) || (_requests.of(botId) == null)) ? -1L : player.getAdena();
		}

		@Override
		public void gearClear(long botId)
		{
			_gearOrders.clearWish(botId);
		}

		@Override
		public GearOrders.Order gearOrder(long botId)
		{
			return _gearOrders.of(botId);
		}

		@Override
		public List<GearOrders.Order> gearWishes()
		{
			return _gearOrders.wishes();
		}

		@Override
		public GearOrders.Order gearCrafting(long crafter)
		{
			return _gearOrders.crafting(crafter);
		}

		@Override
		public ColdLife.GearAccepted gearAccept(ColdBot crafter, GearOrders.Order wish, GearCrafting.Quote quote, long advance, long craftMs, long now)
		{
			final GearCrafting.Recipe recipe = quote.recipe();
			// The hunter pays its advance first; if it cannot, nothing happens.
			if ((advance > 0L) && !chargeBot(wish.botId(), advance))
			{
				return null;
			}
			final List<String> towns = new ArrayList<>();
			final GearCrafting.Market market = snapshotMarket(quote.share(), wish.botId()); // the same look the quote had: a player's own set-aside stock counts as free
			final Map<Integer, Long> needs = new HashMap<>();
			recipe.ingredients().forEach((item, count) -> needs.merge(item, (long) count, Long::sum));
			if (quote.recipeCost() > 0L)
			{
				needs.merge(recipe.recipeItemId(), 1L, Long::sum);
			}
			// Living clans (Phase 3): for a clanmate's order the clan warehouse's materials go in first, and the hunter pays that much less.
			final int clanId = LivingClans.sharedClan(crafter.getId(), wish.botId());
			final Map<Integer, Long> fromClan = new HashMap<>();
			long clanSaved = 0L;
			for (Map.Entry<Integer, Long> need : (clanId == 0) ? Map.<Integer, Long>of().entrySet() : needs.entrySet())
			{
				final GearCrafting.Cost whole = GearCrafting.cost(need.getKey(), need.getValue(), market);
				final long took = (whole == null) ? 0L : LivingClans.takeMaterials(clanId, need.getKey(), need.getValue());
				final GearCrafting.Cost rest = (took <= 0L) ? null : GearCrafting.cost(need.getKey(), need.getValue() - took, market);
				if (took > 0L)
				{
					fromClan.put(need.getKey(), took);
					clanSaved += (rest == null) ? 0L : Math.max(0L, whole.adena() - rest.adena());
					need.setValue(need.getValue() - took);
				}
			}
			// The crystals it made by crystallizing go in first: taken out of its bag now, put back if the order falls through. For a
			// clanmate it puts in any material of its own.
			final Map<Integer, Long> ownCrystals = new HashMap<>();
			long saved = 0L;
			if (_storage != null)
			{
				final Map<Integer, Long> bag = crafter.getItems().held();
				for (Map.Entry<Integer, Long> need : needs.entrySet())
				{
					final long own = ((Crystallizer.crystalGrade(need.getKey()) > 0) || (clanId != 0)) ? Math.min(need.getValue(), bag.getOrDefault(need.getKey(), 0L)) : 0L;
					final GearCrafting.Cost whole = (own > 0L) ? GearCrafting.cost(need.getKey(), need.getValue(), market) : null;
					final GearCrafting.Cost rest = (whole == null) ? null : GearCrafting.cost(need.getKey(), need.getValue() - own, market);
					if ((rest != null) && crafter.getItems().remove(need.getKey(), own))
					{
						ownCrystals.put(need.getKey(), own);
						saved += Math.max(0L, whole.adena() - rest.adena());
						need.setValue(need.getValue() - own);
					}
				}
			}
			final List<TownStock.Listing> receipts = new ArrayList<>();
			for (Map.Entry<Integer, Long> need : needs.entrySet())
			{
				if (need.getValue() <= 0L)
				{
					continue; // all of it from its own crystals
				}
				final GearCrafting.Cost cost = GearCrafting.cost(need.getKey(), need.getValue(), market);
				boolean ok = cost != null;
				long left = ok ? cost.fromStock() : 0L;
				for (Map.Entry<String, Map<Integer, Long>> town : ok ? _townStock.totals().entrySet() : Map.<String, Map<Integer, Long>>of().entrySet())
				{
					final long here = Math.min(left, town.getValue().getOrDefault(need.getKey(), 0L));
					if (here < 1L)
					{
						continue;
					}
					final List<TownStock.Listing> taken = _townStock.take(town.getKey(), need.getKey(), here);
					if (taken != null)
					{
						receipts.addAll(taken);
						left -= here;
						if (!towns.contains(town.getKey()))
						{
							towns.add(town.getKey());
						}
					}
				}
				ok &= (left <= 0L) || (market.vendorPrice(need.getKey()) > 0L);
				if (!ok)
				{
					_townStock.restore(receipts); // the stock moved since she planned: nothing is bought
					ownCrystals.forEach((item, count) -> crafter.getItems().takeIn(item, count));
					fromClan.forEach((item, count) -> LivingClans.returnMaterials(clanId, item, count));
					if (advance > 0L)
					{
						payOwner(wish.botId(), advance, EconomyLedger.Flow.REFUNDS, null);
					}
					return null;
				}
			}
			if (towns.isEmpty())
			{
				towns.add(GearCrafting.C_TOWN); // everything came from the vendors: one stop at the shops in Giran
			}
			final long price = (clanId == 0) ? quote.price() : Math.max(Math.max(1L, advance), quote.price() - clanSaved - saved); // a clanmate pays only what the craft cost the crafter
			if (_gearOrders.accept(wish.botId(), crafter.getId(), price, advance, craftMs, towns.get(towns.size() - 1), now) == null)
			{
				_townStock.restore(receipts); // the wish was dropped meanwhile (cancelled): nothing is bought
				ownCrystals.forEach((item, count) -> crafter.getItems().takeIn(item, count));
				fromClan.forEach((item, count) -> LivingClans.returnMaterials(clanId, item, count));
				if (advance > 0L)
				{
					payOwner(wish.botId(), advance, EconomyLedger.Flow.REFUNDS, null);
				}
				return null;
			}
			// Everything is in hand: the owners of what came out of the stock are paid their share of the reference price.
			for (TownStock.Listing taken : receipts)
			{
				final long paid = taken.count() * GearCrafting.stockPrice(market.referencePrice(taken.itemId()), quote.share());
				payOwner(taken.owner(), paid, EconomyLedger.Flow.BOT_TRADE_IN, taken.town());
				EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, taken.town(), taken.itemId(), taken.count(), paid);
			}
			ownCrystals.forEach((item, count) -> EconomyLedger.get().move(EconomyLedger.Move.CRYSTALS_USED, towns.get(towns.size() - 1), item, count, 0L));
			// What she laid out stays on record until the order is paid: if nobody pays, she keeps the materials.
			_requests.spend(wish.botId(), quote.outlay(), toLongs(recipe.ingredients()));
			if (_requests.remove(wish.botId()) != null)
			{
				tell(wish.botId(), "I'm done with my last job. I have the materials and I'm starting on yours now: it takes about " + Math.max(1L, craftMs / 60_000L) + " minutes. I'll whisper you when it's ready.");
			}
			if (!fromClan.isEmpty())
			{
				LivingClans.logClan(clanId, crafter.getName() + " took " + fromClan.values().stream().mapToLong(Long::longValue).sum() + " materials from the clan warehouse for item " + recipe.productId() + " (" + DecisionLog.num(clanSaved) + " adena off for a clanmate)");
			}
			return new ColdLife.GearAccepted(towns, saved + clanSaved);
		}

		@Override
		public void gearReady(long botId, String town, long now)
		{
			final GearOrders.Order order = _gearOrders.ready(botId, town, now);
			if ((order != null) && (order.crafter() != 0L))
			{
				final GearCrafting.Recipe recipe = gearRecipeOf(order.productId());
				// The piece is parked in the town's stock under its crafter's name; extra pieces of a craft stay for later orders.
				_townStock.add(town, order.crafter(), order.productId(), (recipe == null) ? 1L : recipe.perCraft());
				EconomyLedger.get().move(EconomyLedger.Move.CRAFTED, town, order.productId(), (recipe == null) ? 1L : recipe.perCraft(), 0L);
				if (!isBotId(botId))
				{
					final ItemTemplate item = ItemData.getInstance().getTemplate(order.productId());
					tell(botId, "Your " + ((item == null) ? "piece" : item.getName()) + " is ready in " + town + ". Come to me there within " + (PlayerRequests.HOLD_MS / 60_000L) + " minutes, whisper me 'trade', and bring " + order.due() + " adena.");
				}
			}
		}

		@Override
		public List<LivingGear.Offer> gearOffers(long botId, String town, LivingGear.Items items)
		{
			final GearOrders.Order order = _gearOrders.of(botId);
			if ((order == null) || (order.state() != GearOrders.State.READY) || !town.equals(order.town()) || (_townStock.count(town, order.crafter(), order.productId()) < 1L))
			{
				return List.of();
			}
			final LivingGear.Piece piece = items.piece(order.productId());
			return (piece == null) ? List.of() : List.of(new LivingGear.Offer(piece, Math.max(1L, order.due()), true));
		}

		@Override
		public boolean gearTrade(long botId, String town, int productId, long paid)
		{
			return completeTrade(botId, town, productId, paid);
		}

		@Override
		public long isleMinCrafts()
		{
			return _config.isleMinCrafts();
		}
	}

	/** The one transfer of a trade with Sateya: the piece leaves the stock, she is paid what it owed, the order closes, and what the craft left over is sold. */
	private boolean completeTrade(long botId, String town, int productId, long paid)
	{
		final GearOrders.Order order = _gearOrders.of(botId);
		if ((order == null) || (order.state() != GearOrders.State.READY) || (order.productId() != productId) || !town.equals(order.town()))
		{
			return false;
		}
		final long crafter = order.crafter();
		final List<TownStock.Listing> taken = (crafter == 0L) ? null : _townStock.take(town, crafter, productId, 1); // the crafter's own piece, never a hunter's or the trader's copy of it
		if (taken == null)
		{
			return false;
		}
		final List<Long> shares = TownStock.shares(taken, Math.max(0L, paid));
		for (int i = 0; i < taken.size(); i++)
		{
			payOwner(taken.get(i).owner(), shares.get(i), EconomyLedger.Flow.BOT_TRADE_IN, town);
		}
		EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, town, productId, 1L, Math.max(0L, paid));
		_gearOrders.remove(botId);
		_requests.settle(botId);
		// The pieces of the craft beyond the ones its other orders hold are excess once this trade is done: the crafter sells them to a vendor at half their reference price.
		final long spare = _townStock.count(town, crafter, productId) - _gearOrders.ready(productId, crafter);
		if ((spare > 0L) && (_townStock.take(town, crafter, productId, spare) != null))
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(productId);
			final long value = spare * ((item == null) ? 0L : Math.max(0L, item.getReferencePrice() / 2L));
			payOwner(crafter, value, EconomyLedger.Flow.VENDOR_SALES, town);
			EconomyLedger.get().move(EconomyLedger.Move.VENDORED, town, productId, spare, value);
		}
		return true;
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
			if ((trade != null) && trade.gear() && (crafter.getId() != wisher) && (isBotId(wisher) || ShotCrafting.MERCHANT.equalsIgnoreCase(crafter.getName())) && GearCrafting.craftable(recipe, crafter.getLevel(), crafter.getGearRecipes(), market))
			{
				return true; // a player's request is only for the Merchant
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
		final Map<Integer, Long> held = new HashMap<>();
		for (Map<Integer, Long> town : _townStock.totals().values())
		{
			town.forEach((item, count) -> held.merge(item, count, Long::sum));
		}
		_requests.reserved(forPlayer).forEach((item, count) -> held.computeIfPresent(item, (k, v) -> Math.max(0L, v - count))); // set aside for a player's request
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
		if ((list != null) || (gear == null))
		{
			return (list == null) ? List.of() : list;
		}
		list = new ArrayList<>();
		for (org.l2jmobius.gameserver.model.item.recipe.RecipeList recipe : org.l2jmobius.gameserver.data.xml.RecipeData.getInstance().getAllRecipes())
		{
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
			_gearRecipeList = list;
		}
		return list;
	}

	private volatile Map<Integer, GearSources.Entry> _gearSources;
	private final AtomicBoolean _gearSourcesBuilding = new AtomicBoolean();

	/**
	 * The gear plan if it is built; else starts building it in the background (it reads every item and npc, too long for a
	 * player's packet thread) and returns null, so the board can say it is coming.
	 * @return the plan, or null while it is being built
	 */
	public Map<Integer, GearSources.Entry> gearSourcesOrBuild()
	{
		final Map<Integer, GearSources.Entry> table = _gearSources;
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
		if (table != null)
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

	/** Sateya whispers a real player (nothing when it is a bot or offline). */
	private void tell(long playerId, String text)
	{
		for (ColdBot bot : _bots)
		{
			if (bot.getId() == playerId)
			{
				return; // a hunter, not a player
			}
		}
		whisper(World.getInstance().getPlayer((int) playerId), ShotCrafting.MERCHANT, text);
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
		final long held = _handoff.hotAdena(id);
		if (held >= 0L)
		{
			final boolean charged = (held >= adena) && _handoff.chargeHot(id, adena); // a live character is charged only what it holds
			if (charged)
			{
				EconomyLedger.get().money(EconomyLedger.Flow.BOT_TRADE_OUT, botById(id), null, adena);
			}
			return charged;
		}
		for (ColdBot bot : _bots)
		{
			if (bot.getId() == id)
			{
				synchronized (bot)
				{
					if (bot.getAdena() < adena)
					{
						return false;
					}
					bot.setAdena(bot.getAdena() - adena);
				}
				EconomyLedger.get().money(EconomyLedger.Flow.BOT_TRADE_OUT, bot, null, adena);
				return true;
			}
		}
		final Player player = World.getInstance().getPlayer((int) id); // a real player
		if ((player != null) && (adena <= Integer.MAX_VALUE) && (player.getAdena() >= adena))
		{
			return player.reduceAdena(ItemProcessType.REWARD, (int) adena, null, true);
		}
		return false;
	}

	/**
	 * Drops the orders that went stale: a wish nobody refreshed, a craft whose trip was lost, and a finished piece nobody came
	 * for. A player has an hour from the moment its piece is ready.
	 */
	private void expireGearOrders()
	{
		final GearCrafting.Params params = (_merchant == null) ? null : _merchant.gear();
		if (params == null)
		{
			return;
		}
		final long now = LivingClock.now();
		final ColdBot merchant = merchantBot();
		if (merchant != null)
		{
			_gearOrders.adopt(merchant.getId()); // orders saved before orders had a crafter were all hers
		}
		// A player that has not come for its piece in an hour: she is refunded and keeps the materials.
		for (GearOrders.Order late : _gearOrders.orders(GearOrders.State.READY))
		{
			if ((_requests.spent(late.botId()) != null) && ((now - late.at()) > PlayerRequests.HOLD_MS) && !isBotId(late.botId()) && (_gearOrders.remove(late.botId()) != null))
			{
				lapse(late, botById(late.crafter()));
			}
		}
		for (GearOrders.Order gone : _gearOrders.expire(now, params.wishMs(), params.readyMs(), 24L * 3_600_000L))
		{
			if (gone.state() == GearOrders.State.WISH)
			{
				if (_requests.remove(gone.botId()) != null)
				{
					tell(gone.botId(), "Your request has waited too long, so I've let it go and released the materials I set aside.");
				}
				continue;
			}
			lapse(gone, botById(gone.crafter()));
		}
	}

	/**
	 * An order ended without the hunter or player paying for it. The hunter or player gets its advance back (a player who is
	 * offline is paid when next online). If the materials are on record, the piece goes back into them and Sateya keeps them
	 * for other crafts (she paid for them, so nothing more is refunded); otherwise a piece nobody came for goes to a vendor at
	 * half its reference price, paid to her.
	 */
	private void lapse(GearOrders.Order gone, ColdBot merchant)
	{
		if (gone.advance() > 0L)
		{
			refund(gone.botId(), gone.advance());
			if (merchant != null)
			{
				synchronized (merchant)
				{
					merchant.setAdena(Math.max(0L, merchant.getAdena() - gone.advance()));
				}
				EconomyLedger.get().money(EconomyLedger.Flow.ADVANCES_RETURNED, merchant, gone.town(), gone.advance());
			}
		}
		final boolean piece = (gone.state() == GearOrders.State.READY) && (gone.town() != null) && (merchant != null) && (_townStock.take(gone.town(), merchant.getId(), gone.productId(), 1) != null);
		final PlayerRequests.Spent spent = _requests.settle(gone.botId());
		if ((spent != null) && (merchant != null))
		{
			final String town = (gone.town() != null) ? gone.town() : GearCrafting.C_TOWN;
			spent.mats().forEach((item, count) ->
			{
				_townStock.add(town, merchant.getId(), item, count);
				EconomyLedger.get().move(EconomyLedger.Move.RETURNED, town, item, count, 0L);
			});
			tell(gone.botId(), "You didn't come for your order in time, so I've cancelled it" + ((gone.advance() > 0L) ? " and returned your advance." : "."));
		}
		else if (piece && (merchant != null))
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(gone.productId());
			final long value = (item == null) ? 0L : Math.max(0L, item.getReferencePrice() / 2L);
			payOwner(merchant.getId(), value, EconomyLedger.Flow.VENDOR_SALES, gone.town());
			EconomyLedger.get().move(EconomyLedger.Move.VENDORED, gone.town(), gone.productId(), 1L, value);
		}
	}

	/**
	 * Gives a hunter or player adena back. A real player who is offline is owed it: the amount is saved with the requests and
	 * paid when the player is next online.
	 */
	private void refund(long id, long adena)
	{
		if ((adena <= 0L) || isBotId(id) || (World.getInstance().getPlayer((int) id) != null))
		{
			payOwner(id, adena, EconomyLedger.Flow.REFUNDS, null);
			return;
		}
		_requests.owe(id, adena);
	}

	/** Pays the refunds owed to players who are online again. */
	private void payOwed()
	{
		for (Map.Entry<Long, Long> owed : _requests.owed().entrySet())
		{
			final Player player = World.getInstance().getPlayer((int) owed.getKey().longValue());
			if ((player != null) && player.isOnline())
			{
				final long adena = _requests.clearOwed(owed.getKey());
				if (adena > 0L)
				{
					payOwner(owed.getKey(), adena, EconomyLedger.Flow.REFUNDS, null);
					tell(owed.getKey(), "You weren't around when your order was cancelled, so here are the " + adena + " adena of your advance.");
				}
			}
		}
	}

	/** Runs out the players' requests and asks a player whether to go ahead when a hunter is held up by what its request set aside. */
	private void checkRequests()
	{
		final long now = LivingClock.now();
		payOwed();
		for (PlayerRequests.Request gone : _requests.expire(now))
		{
			_gearOrders.clearWish(gone.playerId());
			tell(gone.playerId(), "Your request has lapsed, so I've released the materials I set aside.");
		}
		_blocked.values().removeIf(entry -> (now - entry[1]) > 30 * 60_000L);
		final ColdBot merchant = merchantBot();
		if ((merchant == null) || _blocked.isEmpty())
		{
			return;
		}
		for (PlayerRequests.Request request : _requests.askable(now))
		{
			final GearOrders.Order order = _gearOrders.of(request.playerId());
			if ((order == null) || (order.state() != GearOrders.State.WISH))
			{
				continue;
			}
			// A hunter that could be served if this request's stock were free?
			final GearCrafting.Market free = snapshotMarket(GearCrafting.STOCK_SHARE, request.playerId());
			for (long[] entry : _blocked.values())
			{
				final GearCrafting.Recipe recipe = gearRecipeOf((int) entry[0]);
				if ((recipe == null) || !GearCrafting.craftable(recipe, merchant.getLevel(), merchant.getGearRecipes(), free))
				{
					continue;
				}
				final boolean uses = request.mats().containsKey(recipe.recipeItemId()) || recipe.ingredients().keySet().stream().anyMatch(request.mats()::containsKey);
				if (uses && _requests.ask(request.playerId(), now))
				{
					final ItemTemplate item = ItemData.getInstance().getTemplate(request.productId());
					tell(request.playerId(), "Another buyer wants materials I set aside for your " + ((item == null) ? "order" : item.getName()) + ". Do you want to go ahead with the exchange now? Whisper me 'yes' to continue, or 'no' and I'll release them (I'll take silence as a no in " + (PlayerRequests.ANSWER_MS / 60_000L) + " minutes).");
					return;
				}
			}
		}
	}

	private static final String HELP = "I craft gear to order. Whisper me: craft <exact item name or item id> (it has to be the exact name, I can't guess; use the item id if the name has odd characters) (the materials are set aside for you), cancel, status, trade (when I tell you it is ready). One request an hour.";

	/**
	 * A real player's whisper to Sateya that is a command for her gear trade.
	 * @return whether it was one (she answered it)
	 */
	private boolean handleRequestCommand(Player sender, ColdBot bot, String text)
	{
		final GearCrafting.Params params = (_merchant == null) ? null : _merchant.gear();
		if (params == null)
		{
			return false;
		}
		final String line = text.trim();
		final String lower = line.toLowerCase(java.util.Locale.ROOT);
		final long id = sender.getObjectId();
		final boolean command = _requests.asked(id) ? (lower.equals("yes") || lower.equals("no") || lower.equals("y") || lower.equals("n")) : (lower.startsWith("craft ") || lower.startsWith("order ") || lower.equals("craft") || lower.equals("cancel") || lower.equals("status") || lower.equals("trade") || lower.equals("pay"));
		if (!command)
		{
			return false;
		}
		sender.sendPacket(new CreatureSay(sender, ChatType.WHISPER, "->" + bot.getName(), text));
		// Answered on the population's own thread, the one that accepts, finishes and lapses orders, so a cancel or a trade
		// never lands halfway through one of those.
		final ScheduledExecutorService executor = _executor;
		if (executor != null)
		{
			executor.execute(() ->
			{
				try
				{
					whisper(sender, bot.getName(), requestAnswer(sender, bot, line, lower));
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: gear request from " + sender.getName() + " failed: " + e.getMessage(), e);
				}
			});
		}
		return true;
	}

	/** @return Sateya's answer to a gear trade command (population thread) */
	private String requestAnswer(Player sender, ColdBot bot, String line, String lower)
	{
		final long id = sender.getObjectId();
		final long now = LivingClock.now();
		String answer;
		if (_requests.asked(id))
		{
			if (lower.startsWith("y"))
			{
				_requests.confirm(id, now);
				final PlayerRequests.Request request = _requests.of(id);
				if (request != null)
				{
					_gearOrders.wish(id, PLAYER_PRIORITY, request.productId(), sender.getAdena(), now); // first in line now
				}
				answer = "Good, I'll start on it as soon as I'm free.";
			}
			else
			{
				_requests.remove(id);
				_gearOrders.clearWish(id);
				answer = "Alright, I've released the materials.";
			}
		}
		else if (lower.equals("cancel"))
		{
			final GearOrders.Order order = _gearOrders.of(id);
			if ((order != null) && (order.state() != GearOrders.State.WISH))
			{
				answer = "I've already started yours, so I can't drop it now. Whisper 'status' to see where it is.";
			}
			else
			{
				_requests.remove(id);
				_gearOrders.clearWish(id);
				answer = (order == null) ? "You have no request with me." : "Done, I've released the materials.";
			}
		}
		else if (lower.equals("status"))
		{
			final GearOrders.Order order = _gearOrders.of(id);
			final long wait = _requests.cooldownLeft(id, now);
			answer = (order == null) ? ("You have nothing with me." + ((wait > 0L) ? (" You can ask for something new in " + (wait / 60_000L + 1L) + " minutes.") : "")) : switch (order.state())
			{
				case WISH -> "Your request is in my queue.";
				case CRAFTING -> "I'm making it now.";
				case READY -> "It's ready in " + order.town() + ": whisper 'trade' when you are there with " + order.due() + " adena.";
			};
		}
		else if (lower.equals("trade") || lower.equals("pay"))
		{
			answer = playerTrade(sender, bot);
		}
		else
		{
			answer = playerRequest(sender, line.length() > 6 ? line.substring(6).trim() : "", now);
		}
		return answer;
	}

	/** Makes a player's request: sets aside the stock its piece needs and queues it. @return what she says */
	private String playerRequest(Player sender, String what, long now)
	{
		final long id = sender.getObjectId();
		final ColdBot merchant = merchantBot();
		if ((merchant == null) || what.isEmpty())
		{
			return HELP;
		}
		if ((_requests.of(id) != null) || (_gearOrders.of(id) != null))
		{
			return "You already have an order with me. Whisper 'status'.";
		}
		final long wait = _requests.cooldownLeft(id, now);
		if (wait > 0L)
		{
			return "I can only take one request from you an hour. Ask me again in " + (wait / 60_000L + 1L) + " minutes.";
		}
		GearCrafting.Recipe recipe = null;
		for (GearCrafting.Recipe candidate : gearRecipeList())
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(candidate.productId());
			if ((item != null) && (what.equals(String.valueOf(candidate.productId())) || item.getName().equalsIgnoreCase(what)))
			{
				recipe = candidate;
				break;
			}
		}
		if (recipe == null)
		{
			return "I can only work from the exact item name, spelled exactly as the game shows it, or its item id; I can't guess. If the name has unusual characters or several items share it, give me the item id instead. I don't know a piece called that.";
		}
		final GearCrafting.Market market = snapshotMarket(0.7, id);
		final GearCrafting.Quote quote = GearCrafting.quote(recipe, merchant.getLevel(), merchant.getGearRecipes(), market, sender.getAdena(), GearCrafting.SURCHARGE_MAX);
		if (quote == null)
		{
			final boolean possible = GearCrafting.quote(recipe, merchant.getLevel(), merchant.getGearRecipes(), market, Long.MAX_VALUE, GearCrafting.SURCHARGE_MAX) != null;
			_requests.deny(id, now);
			return (possible ? "That would cost more than you have on you." : "I can't make that right now.") + " You can ask me again in " + (PlayerRequests.DENIED_COOLDOWN_MS / 60_000L) + " minutes.";
		}
		final Map<Integer, Long> mats = new HashMap<>();
		recipe.ingredients().forEach((item, count) -> {
			final GearCrafting.Cost cost = GearCrafting.cost(item, count, market);
			if ((cost != null) && (cost.fromStock() > 0L))
			{
				mats.put(item, cost.fromStock());
			}
		});
		if (quote.recipeCost() > 0L)
		{
			final GearCrafting.Cost cost = GearCrafting.cost(recipe.recipeItemId(), 1L, market);
			if ((cost != null) && (cost.fromStock() > 0L))
			{
				mats.put(recipe.recipeItemId(), cost.fromStock());
			}
		}
		_requests.open(id, sender.getName(), sender.getLevel(), recipe.productId(), mats, now);
		_gearOrders.wish(id, PLAYER_PRIORITY, recipe.productId(), sender.getAdena(), now); // a player's own request goes ahead of the hunters' queue
		final boolean busy = (_gearOrders.crafting(merchant.getId()) != null) || (merchant.getActivity() != null && merchant.getActivity().startsWith("gear_"));
		return "I can make that for about " + quote.price() + " adena. I've set the materials aside for you. "
			+ (busy ? "I'm busy with another job right now; I'll message you when I'm done with it and start yours. " : "I'll start as soon as I'm next free and whisper you. ")
			+ "When it's ready, come to me and whisper 'trade'. Keep the adena on you: I check that you can pay when I start and again when you trade. If you haven't paid within " + (PlayerRequests.HOLD_MS / 60_000L) + " minutes of it being ready, I cancel the order (any advance goes back to you) and keep the materials. Whisper 'cancel' to drop it before I start.";
	}

	/** The player is with Sateya in the sale town: it pays and takes its piece. @return what she says */
	private String playerTrade(Player sender, ColdBot bot)
	{
		final long id = sender.getObjectId();
		final GearOrders.Order order = _gearOrders.of(id);
		if ((order == null) || (order.state() != GearOrders.State.READY) || (_requests.spent(id) == null))
		{
			return "Nothing of yours is ready.";
		}
		final ColdLife.Context life = _handoff.life();
		final ZoneCatalog.Town town = (life == null) ? null : life.catalog().town(order.town());
		if (town == null)
		{
			return "Come to " + order.town() + " first, then whisper 'trade'.";
		}
		// Within 3000 units of her while she is in the town (her live character if she has one), else of the town's arrival point.
		ZoneCatalog.Point meet = town.arrival();
		if (order.town().equals(bot.getTown()))
		{
			final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
			meet = (live != null) ? new ZoneCatalog.Point(live.getX(), live.getY(), live.getZ()) : new ZoneCatalog.Point(bot.getX(), bot.getY(), bot.getZ());
		}
		if (meet.distance(new ZoneCatalog.Point(sender.getX(), sender.getY(), sender.getZ())) > TRADE_RANGE)
		{
			return "Come to " + order.town() + " first (within " + (int) TRADE_RANGE + " of me), then whisper 'trade'.";
		}
		if (sender.getAdena() < order.due())
		{
			return "You need " + order.due() + " adena for it.";
		}
		if (!chargeBot(id, order.due()))
		{
			return "I couldn't take the adena. Try again.";
		}
		if (!completeTrade(id, order.town(), order.productId(), order.due()))
		{
			payOwner(id, order.due(), EconomyLedger.Flow.REFUNDS, order.town());
			return "I couldn't find your piece. Try again in a moment.";
		}
		sender.addItem(ItemProcessType.REWARD, order.productId(), 1, null, true);
		return "Pleasure doing business. Take care of it.";
	}

	// How close a player must be to Sateya (or the town's arrival point when she has left it) to trade with her.
	private static final double TRADE_RANGE = 3000.0;
	// A player's request goes first in her queue.
	private static final int PLAYER_PRIORITY = 998;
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
		return MerchantPlanner.price(ShotCrafting.floorPrice(recipe, merchant.prices()), _townStock.count(recipe.saleTown(), itemId), wanted * merchant.hoursOfStock(), merchant.maxMarkup());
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
		if ((huntedMs <= 0) || !after.rewardClaimed())
		{
			return;
		}
		final long wanted = Math.round(Math.max(0.0, params.killsPerMinute() * params.soulshotsPerKill() * (huntedMs / 60_000.0)));
		if (wanted <= 0)
		{
			return;
		}
		// The newbie reward lands before the span's shots are fired, so a bot that just claimed it fires from that stock.
		final long available = before.soulshots() + (before.rewardClaimed() ? 0L : params.soulshotMilestoneGrant());
		final int shot = shotOf(bot, combat.tierStep());
		// Every hunter buys D shots in Gludio and C shots in Giran, so the demand the Merchant reads is funnelled to the town it sells in.
		final ShotCrafting.Recipe recipe = ShotCrafting.byShot(shot);
		_shotDemand.record((recipe == null) ? bot.getTown() : recipe.saleTown(), shot, Math.min(wanted, available), wanted, now);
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
		if (config == null)
		{
			return;
		}

		_config = config;
		_travelConfig = (travel == null) ? TravelConfig.defaults() : travel;
		ColdLife.setCursedBearer(LivingPopulationManager::holdsCursed); // a bearer of Zariche or Akamanah lives in the field
		ClassPath.setDwarfLine(this::dwarfLine); // FPC-469: dwarves split half and half between Scavenger and Artisan
		if (!config.enabled())
		{
			return;
		}
		// The Catacombs and Necropolises read the server's Seven Signs each time a bot looks (the period changes by the clock or by an admin).
		ColdLife.setSevenSigns(() ->
		{
			final SevenSigns signs = SevenSigns.getInstance();
			return new SevenSignsRules.State(signs.getCurrentPeriod(), signs.getCurrentCycle(), signs.getCabalHighestScore(), signs.getSealOwner(SevenSigns.SEAL_AVARICE), signs.getSealOwner(SevenSigns.SEAL_GNOSIS), FeatureConfig.ALT_SEVENSIGNS_OPEN_CATACUMBS, FeatureConfig.ALT_SEVENSIGNS_OPEN_NECROPOLIS, FeatureConfig.ALT_GAME_CASTLE_DUSK, FeatureConfig.ALT_MAXIMUM_PLAYER_CONTRIB, FeatureConfig.ALT_GAME_CASTLE_DAWN, FeatureConfig.SSQ_JOIN_DAWN_ADENA_FEE, FeatureConfig.ALT_SEVENSIGNS_NO_SCHEDULE, org.l2jmobius.gameserver.model.sevensigns.SevenSignsAutoClose.manualCycle());
		});
		// The side a bot takes follows its clan's castle, read from the server's clans: its own clan's, else its alliance's.
		ColdLife.setCastleOf(this::castleOf);
		ColdLife.setStrifeContest(_strife);
		// A bot's visit to its priest goes into the server's Seven Signs: its own record when the server has one (it has been hot), else the cabal's total.
		ColdLife.setSignsDesk(new ColdLife.SignsDesk()
		{
			@Override
			public void contributed(ColdBot bot, long blue, long green, long red)
			{
				final SevenSigns signs = SevenSigns.getInstance();
				final int id = (int) bot.getCharId();
				if ((id > 0) && (signs.getPlayerCabal(id) == bot.getSignsCabal()))
				{
					signs.addPlayerStoneContrib(id, (int) blue, (int) green, (int) red);
				}
				else
				{
					signs.addLivingStoneScore(bot.getSignsCabal(), SevenSigns.calcContributionScore((int) blue, (int) green, (int) red));
				}
			}

			@Override
			public void claimed(ColdBot bot)
			{
				final int id = (int) bot.getCharId();
				if ((id > 0) && (SevenSigns.getInstance().getPlayerCabal(id) == bot.getSignsCabal()))
				{
					SevenSigns.getInstance().getAncientAdenaReward(id, true);
				}
			}
		});

		// The Festival of Darkness bonus the server pays a winning party's member is collected at the priest (the server's own share of its pool).
		ColdLife.setFestivalDesk(new ColdLife.FestivalDesk()
		{
			@Override
			public long pending(ColdBot bot)
			{
				return SevenSignsFestival.getInstance().pendingBonus(bot.getName(), bot.getSignsCabal());
			}

			@Override
			public long collect(ColdBot bot)
			{
				return SevenSignsFestival.getInstance().distribAccumulatedBonus(bot.getName(), bot.getSignsCabal());
			}

			@Override
			public void saved(ColdBot bot)
			{
				if (!bot.isHotLock() && !_handoff.isHot(bot.getId()))
				{
					_dao.update(bot);
				}
			}
		});

		// Where Mammon's two NPCs stand now, read from the server's random spawns (they only exist in the seal validation and results periods).
		ColdLife.setMammonDesk(_mammonVisits ? new ColdLife.MammonDesk()
		{
			@Override
			public ZoneCatalog.Point blacksmith()
			{
				return mammonAt(MammonRules.BLACKSMITH);
			}

			@Override
			public ZoneCatalog.Point merchant()
			{
				return mammonAt(MammonRules.MERCHANT);
			}

			@Override
			public boolean strict()
			{
				return FeatureConfig.ALT_STRICT_SEVENSIGNS;
			}
		} : null);

		if (!_started.compareAndSet(false, true))
		{
			return;
		}

		// Establish the new handoff generation before reading or repairing rows. Old async cooldown/activation callbacks
		// may still be finishing after a same-JVM stop; from this point on they must not write their stale ColdBot copies
		// over rows this start is about to load.
		_handoff.beginRun();
		stopRaidMeasurer(); // a measuring thread left by an earlier run (a reload without stop) must not play bodies this run builds

		// Phase 5: the travel catalog. Travel needs the economy (it is the shopping half of it) and a usable catalog; without
		// either the bots keep the Phase 4 behavior (restock in place, no movement).
		_travel = false;
		if (_travelConfig.enabled() && config.economyEnabled())
		{
			try
			{
				_catalog = ZoneCatalog.load(Path.of(_travelConfig.zonesFile())).withFreeTeleportLevel(_travelConfig.freeTeleportLevel()); // gatekeepers charge bots what they charge players (FPC-300); the module's FreeTeleportLevel, by default the server's MaxFreeTeleportLevel
				_travel = _catalog.isUsable();
				if (!_travel)
				{
					LOGGER.warning("LivingPopulation: travel is on but " + _travelConfig.zonesFile() + " is missing or has no towns with a grocer; bots keep restocking in place.");
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not read " + _travelConfig.zonesFile() + ": " + e.getMessage() + "; bots keep restocking in place.", e);
			}
			// The street walks through the towns, next to the catalog (FPC-333). Without them live bots walk straight to the shops.
			final Path walksFile = Path.of(_travelConfig.zonesFile()).resolveSibling("town_walks.xml");
			if (!Files.isRegularFile(walksFile))
			{
				_handoff.setTownWalks(null); // an optional file: no street walks shipped yet
				LOGGER.info("LivingPopulation: no street walks (" + walksFile.getFileName() + "); live bots walk straight to the shops.");
			}
			else
			{
				try
				{
					final TownWalks walks = TownWalks.load(walksFile);
					_handoff.setTownWalks(walks);
					LOGGER.info("LivingPopulation: loaded street walks for " + walks.towns() + " towns.");
				}
				catch (Exception e)
				{
					_handoff.setTownWalks(null);
					LOGGER.log(Level.WARNING, "LivingPopulation: could not read " + walksFile + ": " + e.getMessage() + "; live bots walk straight to the shops.", e);
				}
			}
		}

		_gear = (_travel && _travelConfig.gearSlots()) ? new GearCatalog(_travelConfig.gearTrade(), config.gearTierLevelStep()) : null;
		if (_gear != null)
		{
			_gear.setTradeBlocked((id, buyer) -> !_gearTradeCraftable && craftedByOther(id, buyer));
			_gear.setOrderable(this::orderableBy);
		}

		// Quests: the starter quests bots take (quests.xml) and where they are (quest_places.xml), next to the zones file.
		_questBook = null;
		if (_travel && _questsOn)
		{
			final Path questsFile = Path.of(_travelConfig.zonesFile()).resolveSibling("quests.xml");
			try
			{
				final QuestBook book = QuestBook.load(questsFile, questsFile.resolveSibling("quest_places.xml"));
				if (book == null)
				{
					LOGGER.info("LivingPopulation: no quests (" + questsFile.getFileName() + "); bots take no quests.");
				}
				else
				{
					_questBook = book.without(_questExclude).withRates(SERVER_QUEST_RATES);
					if (_gear != null)
					{
						final Set<Integer> couponWeapons = new java.util.HashSet<>();
						_questBook.coupons().forEach(coupon -> couponWeapons.addAll(coupon.weapons()));
						_gear.allowCouponWeapons(couponWeapons);
					}
					LOGGER.info("LivingPopulation: loaded " + _questBook.quests().size() + " quests for living bots.");
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not read " + questsFile + ": " + e.getMessage() + "; bots take no quests.", e);
			}
		}

		// The class quest runner (item 17B): the quests it walks step by step, and the live kills that roll their drops (item 17C).
		dropQuestKillListeners();
		_quests = null;
		try
		{
			_quests = ColdQuest.load(Path.of(QUEST_DIR), id -> NpcData.getInstance().getTemplate(id) != null);
			ColdQuest.setRewardRates(RatesConfig.RATE_QUEST_REWARD_XP, RatesConfig.RATE_QUEST_REWARD_SP);
			ColdQuest.setRewardItemRate((itemId, count) -> SERVER_QUEST_RATES.rate((int) itemId, count));
			final int classQuests = _quests.planned().size();
			try
			{
				ColdQuest.loadPlans(_quests, Path.of(QUEST_DIR).resolve("pet_quests.tsv"), id -> NpcData.getInstance().getTemplate(id) != null); // Q419 (one plan per race) and Q420
			}
			catch (IOException | RuntimeException e)
			{
				LOGGER.warning("LivingPopulation: the pet quest steps could not be read, bots take no pet quests: " + e.getMessage());
			}
			try
			{
				ColdQuest.loadPlans(_quests, Path.of(QUEST_DIR).resolve("class_quests.tsv"), id -> NpcData.getInstance().getTemplate(id) != null); // the class quests folded by hand
			}
			catch (IOException | RuntimeException e)
			{
				LOGGER.warning("LivingPopulation: the hand-folded class quest steps could not be read, those quests run on the flat timer: " + e.getMessage());
			}
			try
			{
				ColdQuest.loadPlans(_quests, Path.of(QUEST_DIR).resolve("saga_quests.tsv"), id -> NpcData.getInstance().getTemplate(id) != null); // the third-class Sagas
			}
			catch (IOException | RuntimeException e)
			{
				LOGGER.warning("LivingPopulation: the Saga steps could not be read, the Sagas run on the flat timer: " + e.getMessage());
			}
			final java.util.Set<Integer> off = questsOff(Path.of(QUESTS_INI));
			_quests.disable(off);
			if (!off.isEmpty())
			{
				LOGGER.info("LivingPopulation: quests set False in " + QUESTS_INI + " are not run by bots: " + new java.util.TreeSet<>(off));
			}
			LOGGER.info("LivingPopulation: " + classQuests + " generated class quest plans and " + (_quests.planned().size() - classQuests) + " written ones (pet quests, hand-folded class quests and the Sagas) are walked step by step; the other class quests run on the flat quest timer.");
			listenForQuestKills(_quests);
			ColdLife.setFishing((level, group) ->
			{
				final List<ColdFishing.Fish> fish = new ArrayList<>();
				for (org.l2jmobius.gameserver.model.fishing.Fish f : org.l2jmobius.gameserver.data.xml.FishData.getInstance().getFish(level, group, 1))
				{
					fish.add(new ColdFishing.Fish(f.getItemId(), f.getStartCombatTime(), f.getCombatDuration()));
				}
				return fish;
			}, price(ColdFishing.LURE_ID)); // a quest's fishing stop (the Saga fish)
		}
		catch (IOException | RuntimeException e)
		{
			LOGGER.warning("LivingPopulation: the class quest steps could not be read, class quests run on the flat timer: " + e.getMessage());
		}
		// The quest runner's side quests own every quest it walks: the starter quest book keeps only the ones it does not (and Miss Queen's coupons).
		if ((_questBook != null) && (_quests != null) && !_quests.sides().isEmpty())
		{
			final int before = _questBook.quests().size();
			_questBook = _questBook.without(_quests.sides().keySet());
			LOGGER.info("LivingPopulation: " + (before - _questBook.quests().size()) + " starter quests are walked by the quest runner instead; " + _questBook.quests().size() + " stay in the starter quest book.");
		}
		// Zone combat: kill and death rates from each bot's stats against its zone's monsters. Needs the zone data file.
		_combat = ZoneCombat.off();
		if (_combatRates || _expGap || _zoneExp)
		{
			try (Reader reader = Files.newBufferedReader(Path.of(_combatFile), StandardCharsets.UTF_8))
			{
				_combat = ZoneCombat.parse(reader, new ZoneCombat.Params(true, Math.max(0.01, config.killsPerMinute()), _combatParams.fightShare(), _combatParams.skillFloor(), _combatParams.maxKillsPerMinute(), _combatParams.minDeathFactor(), _combatParams.maxDeathFactor(), config.gearTierLevelStep()));
				_combat.setBuffShares(_buffShares);
				_combat.setShotDamage(_soulshotDamage, _spiritshotDamage);
				_combat.setBlessedDamage(_blessedDamage);
				_combat.setRotationTtk(_rotationTtk);
				_combat.setRest(_zoneRest);
				_combat.setStartingBuffs(_startingBuffs);
				_combat.setRangedWalk(_rangedWalk);
				_combat.setRotationWindow(_rotationWindow);
				_combat.setHpDeaths(_hpDeaths[0] > 0.0, _hpDeaths[1], _travelConfig.deathsPerHour());
				_combat.setShotModel(_shotModel[0] > 0.0, _shotModel[1], _shotModel[2], _shotModel[3]);
				_combat.setSelfHeal(_selfHeal);
				_combat.setParty(new ZoneCombat.PartyParams(_partyOn && _partyParams.enabled(), _partyParams.healCoverage(), _partyParams.chainChance(), _partyParams.resetSeconds(), _partyParams.healMpPerHp(), _partyParams.baseDeathsPerHour()));
				_combat.setExtraMonsters(_extraMonsters);
				_combat.setEvasion(_zoneEvasion);
				_combat.setAggroRisk(_aggroRisk);
				if (!_combat.enabled())
				{
					LOGGER.warning("LivingPopulation: " + _combatFile + " has no usable zone data; cold bots keep the flat kill and death rates.");
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not read " + _combatFile + ": " + e.getMessage() + "; cold bots keep the flat kill and death rates and the experience level gap is not applied.", e);
			}
		}

		loadClock(); // before anything reads the clock: a clock run faster earlier must not go backwards
		final Path exportFolder = Path.of(_config.snapshotFile()).toAbsolutePath().getParent();
		_export = (_exportOn && (exportFolder != null)) ? new SimExport(exportFolder, _exportSampleMs, _exportMaxBytes, LivingPopulationManager::className, level -> ExperienceData.getInstance().getExpForLevel(level)) : null;
		DecisionLog.setSink(this::onDecision); // the analysis export and GMs watching a bot
		if ((_export != null) && _export.olderSamplesFile())
		{
			newAnalysisRun(); // rows in a new column order must not go under an old header
		}
		if (_export != null)
		{
			LOGGER.info("LivingPopulation: analysis export on: decisions and a state sample every " + (_exportSampleMs / 60_000L) + " sim minute(s) go to " + exportFolder + ".");
		}
		_handoff.setFishDone((bot, at) -> endFishing(bot, at, null, Math.max(1L, price(ColdFishing.LURE_ID)))); // a trip that ends while the bot is hot
		_townStock.clear(); // a restart of the module reloads the saved stock instead of adding it twice
		_lastStockSweep = LivingClock.now(); // downtime does not clear stock
		if (_townStockShops)
		{
			_stockSaving = _townStockDao.load(_townStock);
			_dao.setTownStock(_stockSaving ? _townStock : null); // a bot's trader sale is saved with its row
			_handoff.setTownStock(_townStock);
			FakePlayerStoreFactory.setSupply(new TownShops(_townStock, () -> (_catalog == null) ? List.of() : _catalog.towns(), (id, adena) -> payOwner(id, adena, EconomyLedger.Flow.STORE_SALES, null), this::shotFloor, this::storePrice, this::isFish));
		}
		else
		{
			_stockSaving = false; // off: the saved stock is left untouched in its table for when it is turned back on
			_dao.setTownStock(null);
			_handoff.setTownStock(null);
			FakePlayerStoreFactory.setSupply(null);
		}
		loadShotDemand();
		loadBusyHours();
		loadStrife();
		loadLedger();
		loadGearOrders();
		loadRequests();
		removeSummons(); // a reload must not leave a boss the old director summoned in the world
		loadTestGear();
		_raids = (_raidConfig == null) ? null : new RaidDirector(_random, _raidConfig);
		_raidBossesLoaded = false;
		_raidsIdle = false;
		if (_raids == null)
		{
			ColdLife.raidsOff(); // no raid stop is taken, and one under way is dropped
		}
		else
		{
			ColdLife.raidBossesLoading(); // raid stops wait until ensureRaidBosses has read the bosses
		}
		loadRaidTimers();
		loadRaidStats();
		_dao.ensureColumns(); // add columns a newer module version needs to an older table (no manual migration)
		_dao.renameZones("modules/living-population/data/zone_renames.tsv"); // once per line: saved bots in zones a zones.xml rebuild renamed move to the new names
		final long now = LivingClock.now();
		final List<ColdBot> loaded = _dao.loadAll();
		if (loaded == null)
		{
			// The table could not be read. Starting now would look like an empty population and seed a new one next to
			// the real one; stay stopped instead, until a restart can read it.
			LOGGER.severe("LivingPopulation: could not read the bot table; the simulation is NOT started. Check the database and restart.");
			_started.set(false);
			return;
		}
		migrateZones(loaded);
		final QuestBook questBook = _questBook;
		if (questBook != null)
		{
			// Size each saved quest's counts to the book, and drop the quests it no longer has.
			for (ColdBot bot : loaded)
			{
				bot.setQuests(QuestBook.State.decode(bot.getQuests().encode(), questBook));
			}
		}
		if (loaded.isEmpty())
		{
			newAnalysisRun(); // a fresh population is a new run
		}
		for (ColdBot bot : loaded)
		{
			// Do not accrue progress for time the server was offline. Anchor the resolve clock to now so the first
			// tick advances by at most one interval, not by the whole downtime.
			bot.setLastResolvedAt(now);
			bot.setNextResolveAt(now + config.resolveIntervalMs());
			// No bot is materialized at boot. A row left hot_lock=true by an unclean shutdown (or a crash while hot)
			// would otherwise be skipped by the resolver forever, freezing that bot. Clear the lock and the hot phase on
			// load and persist the correction so cold resolution resumes.
			if (bot.isHotLock() || "hot".equals(bot.getPhase()))
			{
				bot.setHotLock(false);
				bot.setPhase("cold");
				_dao.update(bot);
			}
			if (_travel && ColdLife.adoptStartingZone(bot, _catalog))
			{
				_dao.update(bot);
			}
			if (bot.getDecisions().size() == 0)
			{
				// A bot created before decision logging existed: start its log so the monitor does not look empty.
				bot.getDecisions().add(now, null, "Decision log started at level " + bot.getLevel() + ", goal " + bot.getGoal());
			}
			_bots.add(bot);
		}

		// The first bots were numbered (Human000 ...): give them real names, characters included.
		renamePlaceholders(loaded);
		// Members of a siege under way stay SIEGING: startClans resumes their siege (LivingSieges, LivingPopulation-sieges.txt) or sends them back to hunting.
		for (ColdBot bot : _bots)
		{
			if (ColdLife.FISHING.equals(bot.getActivity()))
			{
				walkBackFromFishing(bot, now); // a fishing trip does not survive a restart: back to its town
			}
		}
		_festival.recover(_bots); // nor does a festival party
		if (_raids != null)
		{
			_raids.recover(_bots); // a raid does not survive a restart: its party goes back to hunting
		}
		else
		{
			// Raids are off now but some bots were saved mid-raid: they go back to hunting too, or they would never move again.
			for (ColdBot bot : _bots)
			{
				if (ColdLife.RAIDING.equals(bot.getActivity()))
				{
					bot.setLeg(null);
					bot.setActivity(ColdLife.HUNTING);
				}
			}
		}

		// Removals asked for while the server was down, before any new bot is born. A reset the server stopped in the
		// middle of carries on first.
		_populationTarget = Math.max(0, config.populationSize());
		resumeReset();
		readRequests();
		removeRequested();

		// Reconcile the population toward the configured target: seed any bots missing to reach it. This covers the first
		// run (nothing loaded) and a later increase of PopulationSize. Reducing the target does not delete existing bots
		// (they hold persistent progression); shrinking is an explicit admin action, not a silent side effect of config.
		// A population reset waits for its last bot to go and the market wipe before any new bot is born.
		if (!_resetPending)
		{
			seed(now);
		}
		startClans();

		LOGGER.info("LivingPopulation: started with " + _bots.size() + " cold bot(s).");

		_executor = Executors.newSingleThreadScheduledExecutor(runnable ->
		{
			final Thread thread = new Thread(runnable, "LivingPopulation-Resolver");
			thread.setDaemon(true);
			_resolverThread = thread;
			return thread;
		});
		_speedWindowAt = System.currentTimeMillis();
		_speedWindowSim = LivingClock.now();
		_speedWindowSpeed = LivingClock.speed();
		scheduleResolve(_executor, config.resolveIntervalMs());
		if (LivingClock.speed() > 1)
		{
			LOGGER.info("LivingPopulation: the cold simulation runs at " + LivingClock.speed() + "x (SimSpeed). Bots do not go hot at this speed.");
		}
		_executor.scheduleWithFixedDelay(this::safeSnapshotTick, config.snapshotIntervalMs(), config.snapshotIntervalMs(), TimeUnit.MILLISECONDS);
		_executor.scheduleWithFixedDelay(this::safeTestGearTick, TEST_GEAR_EVERY_MS, TEST_GEAR_EVERY_MS, TimeUnit.MILLISECONDS);
		if (_shoutSettings.enabled())
		{
			// Living bot shouts: at most one per pass, inside the world public chat budget the town fakes share.
			final long shoutMs = Math.max(5_000L, _shoutSettings.intervalMs());
			_executor.scheduleWithFixedDelay(this::safeShoutTick, shoutMs, shoutMs, TimeUnit.MILLISECONDS);
		}
		// What each bot remembers about real players (FPC-407): whispers come from the chat manager, parties and fights
		// from a pass over the live bots.
		FakePlayerChatManager.setLivingWhisperLog(this::rememberWhisper);
		FakePlayerChatManager.setLivingPartyYes(new FakePlayerChatManager.LivingPartyYes()
		{
			@Override
			public void agreed(Player player, String botName, boolean comeToBot)
			{
				onPartyAgreed(player, botName, comeToBot);
			}

			@Override
			public String refusal(Player player, String botName)
			{
				final ColdBot bot = botNamed(botName);
				return (bot == null) ? null : partyRefusal(bot, player);
			}
		});
		FakePlayerChatManager.setLivingTalkSource(this::livingTalk);
		FakePlayerChatManager.setLivingShoutReplies(new FakePlayerChatManager.LivingShoutReplies()
		{
			@Override
			public boolean answer(String speakerName, String text, boolean human, int depth)
			{
				return shoutReply(speakerName, text, human, depth);
			}

			@Override
			public boolean takes(String text)
			{
				return _chatter.enabled() && LivingChatter.livingAsk(text);
			}

			@Override
			public boolean takesOfferYes(String speakerName, String text)
			{
				return (speakerName != null) && (text != null) && !text.isBlank() && takeShoutYes(speakerName, text);
			}
		});
		final List<String> lineProblems = new ArrayList<>();
		LivingLines.set(LivingLines.load(new File(ServerConfig.DATAPACK_ROOT, "data/living"), lineProblems));
		for (String problem : lineProblems.subList(0, Math.min(20, lineProblems.size())))
		{
			LOGGER.warning("LivingPopulation: data/living " + problem);
		}
		LOGGER.info("LivingPopulation: living chat lines loaded (" + lineProblems.size() + " dropped).");
		_executor.scheduleWithFixedDelay(this::safeRelationTick, RELATION_TICK_MS, RELATION_TICK_MS, TimeUnit.MILLISECONDS);

		// Phase 3: the hot/cold handoff runs on the same single thread as the resolver, so cold-row decisions never race
		// each other; only the actual character spawn/despawn is dispatched to the game thread from inside the handoff.
		if (config.handoffEnabled())
		{
			_handoff.configure(config.handoffParams(), config.gearTierLevelStep());
			_executor.scheduleWithFixedDelay(this::safeHandoffTick, config.handoffIntervalMs(), config.handoffIntervalMs(), TimeUnit.MILLISECONDS);
			// Live bots walking keep going from one waypoint to the next between the scans (FPC-348).
			_executor.scheduleWithFixedDelay(this::safeMoveTick, MOVE_TICK_MS, MOVE_TICK_MS, TimeUnit.MILLISECONDS);
			if (!_catalog.undergrounds().isEmpty())
			{
				// Monsters of a dungeon under the surface that ended up above it go back to their spawn (FPC-488).
				final DungeonFloorGuard floors = new DungeonFloorGuard(_catalog.undergrounds());
				_executor.scheduleWithFixedDelay(() -> safeFloorGuardTick(floors), FLOOR_GUARD_MS, FLOOR_GUARD_MS, TimeUnit.MILLISECONDS);
			}
			LOGGER.info("LivingPopulation: hot/cold handoff enabled (activation " + (int) config.handoffActivationRadius() + "u, cool grace " + (config.handoffCooldownGraceMs() / 1000L) + "s, max hot " + config.effectiveMaxHotBots() + ").");
		}
	}

	/** Listens on the templates of the quest monsters, as a quest script's addKillId does, so the game reports their kills without listening to every kill. */
	private void listenForQuestKills(ColdQuest.Data quests)
	{
		for (int id : quests.monsters())
		{
			final NpcTemplate template = NpcData.getInstance().getTemplate(id);
			if (template != null)
			{
				final Consumer<OnAttackableKill> kill = event -> _handoff.questKill(event.getAttacker(), id);
				_questKillListeners.add(template.addListener(new ConsumerEventListener(template, EventType.ON_ATTACKABLE_KILL, kill, this)));
			}
		}
	}

	private void dropQuestKillListeners()
	{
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
		_closing = true;
		final ScheduledExecutorService executor = _executor;
		if (executor != null)
		{
			final ResolverShutdown.Outcome outcome = ResolverShutdown.close(executor, this::writeSnapshot, SHUTDOWN_WAIT_MS, SHUTDOWN_TERMINATE_MS);
			switch (outcome)
			{
				case CLEAN -> LOGGER.info("LivingPopulation: resolver stopped for shutdown, last snapshot saved.");
				case NO_SNAPSHOT -> LOGGER.warning("LivingPopulation: the resolver stopped for shutdown without its last snapshot (it was still busy after " + (SHUTDOWN_WAIT_MS / 1000L) + "s, or the snapshot failed).");
				case STILL_RUNNING -> LOGGER.severe("LivingPopulation: the resolver did not stop within " + ((SHUTDOWN_WAIT_MS + SHUTDOWN_TERMINATE_MS) / 1000L) + "s of the shutdown; anything it writes after the database closes is lost.");
			}
		}
		stopRaidMeasurer();
		endPartyMemories(System.currentTimeMillis()); // before the hot bots' rows are saved below
		_handoff.quiesceForShutdown(SHUTDOWN_HANDOFF_MS);
	}

	/**
	 * Stops the resolver executor. Reserved for a future hot-unload path; V1 applies enable and disable on restart.
	 */
	public void stop()
	{
		// Stop the resolver thread FIRST so it cannot race the handoff's shutdown row writes (a concurrent tick could
		// otherwise observe a freshly unlocked bot and re-simulate its hot span). Then cool every hot bot back to cold,
		// which stores each character row and clears the world so nothing is left orphaned.
		if (_executor != null)
		{
			_executor.shutdownNow();
			try
			{
				// Wait for a tick in progress to end, so the shutdown below is the only thread writing bots.
				if (!_executor.awaitTermination(10, TimeUnit.SECONDS))
				{
					LOGGER.warning("LivingPopulation: the resolver did not stop within 10s; stopping anyway.");
				}
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
			}
			_executor = null;
		}
		stopRaidMeasurer();
		synchronized (ColdBody.class)
		{
			// Queued measurements were dropped with the thread: forget their keys so a restart measures them again.
			_raidMeasures.values().forEach(holder -> holder.pending.clear());
			_raidMeasures.clear();
			final List<Player> buffed = new ArrayList<>(_raidBuffedBodies.values());
			_raidBuffedBodies.clear();
			buffed.addAll(_siegeRunBodies.values());
			_siegeRunBodies.clear();
			buffed.addAll(_coldBodies.values()); // the hunting bodies too: a restarted module builds them again (FPC-458)
			_coldBodies.clear();
			_coldRows.clear();
			buffed.forEach(this::disposeColdBody);
			_raidFails.clear();
			_raidPendingCount = 0;
			_raidGainsQueued = 0;
			_raidGainWaiting.clear();
		}
		DecisionLog.setSink(null); // nothing writes the export once the resolver is stopped
		_export = null;
		PhantomManager.setLivingPrefer(null); // hot bots hunt as before once the population stops
		dropQuestKillListeners();
		_handoff.shutdown();
		_handoff.setLife(null);
		_handoff.setTownStock(null);
		FakePlayerStoreFactory.setSupply(null);
		if (_stockSaving && _townStock.dirty())
		{
			_townStockDao.save(_townStock);
		}
		saveShotDemand();
		saveBusyHours();
		saveStrife();
		saveLedger();
		saveGearOrders();
		saveRequests();
		saveRaidTimers();
		saveRaidStats();
		removeSummons();
		if (_started.get())
		{
			saveClock(); // a population that never started has no clock of its own to save
		}
		if (_clans != null)
		{
			_clans.flush();
			_clans.stop();
		}
		saveClans();
		saveClanQuests();
		saveSieges();
		_clans = null;
		_handoff.setClans(null);
		org.l2jmobius.gameserver.model.events.Containers.Global().removeListenerIf(EventType.ON_PLAYER_PVP_KILL, listener -> listener.getOwner() == this);
		// Clear in-memory state so a later start() reloads cleanly instead of double-loading the population.
		_bots.clear();
		_removals.clear();
		_resolveCursor = 0;
		_targetLevel = 0;
		_nextBirthAt = 0;
		_started.set(false);
	}

	private void seed(long now)
	{
		// Grow toward the target in waves, like new players arriving: BirthBatch bots now (more for a large population
		// when BirthSpreadHours is set, so all arrive within that time), the next wave after BirthIntervalMinutes. Every bot starts
		// at level 1, so the waves spread the population's levels out over time.
		// New bots take the starting classes the population has least of and a random name no character uses.
		final int wanted = Math.max(0, _populationTarget);
		final int missing = wanted - _bots.size();
		final boolean needMerchant = (_merchant != null) && (wanted > 0) && _bots.stream().noneMatch(present -> ShotCrafting.MERCHANT.equalsIgnoreCase(present.getName()));
		final boolean needOwner = (wanted > 0) && ColdSeedPlan.namedBots() && _bots.stream().noneMatch(present -> ColdSeedPlan.OWNER.equalsIgnoreCase(present.getName()));
		final boolean needFriend = (wanted > 0) && ColdSeedPlan.namedBots() && _bots.stream().noneMatch(present -> ColdSeedPlan.FRIEND.equalsIgnoreCase(present.getName()));
		final boolean needZion = (wanted > 0) && ColdSeedPlan.namedBots() && _bots.stream().noneMatch(present -> ColdSeedPlan.ZION.equalsIgnoreCase(present.getName()));
		if ((missing <= 0) && !needMerchant && !needOwner && !needFriend && !needZion)
		{
			return;
		}
		final int needed = (missing <= 0) ? 0 : LivingPopulationConfig.birthWave(_config.birthBatch(), _config.birthIntervalMs(), _config.birthSpreadMs(), wanted, missing);
		_nextBirthAt = now + _config.birthIntervalMs();
		final Set<String> existing = new HashSet<>();
		final Map<Integer, Integer> classes = new HashMap<>();
		for (ColdBot present : _bots)
		{
			existing.add(present.getName().toLowerCase());
			classes.merge(startingClassOf(present.getClassId()), 1, Integer::sum);
		}
		final List<ColdSeedPlan.SeedSpec> specs = new ArrayList<>(ColdSeedPlan.plan(needed, classes, _random, name -> nameTaken(name, existing), _raceShares));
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
				_bots.add(bot);
				existing.add(bot.getName().toLowerCase());
				created++;
			}
		}
		if (created > 0)
		{
			LOGGER.info("LivingPopulation: " + created + " new bot(s) born (total " + _bots.size() + " of " + wanted + ((_bots.size() < wanted) ? ("; the next wave in " + (_config.birthIntervalMs() / 60_000L) + " min") : "") + ").");
		}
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
		int renamed = 0;
		for (ColdBot bot : bots)
		{
			if (!ColdSeedPlan.placeholder(bot.getName()) || live.contains(bot.getId()))
			{
				continue;
			}
			final String old = bot.getName();
			final String name = ColdSeedPlan.newName(_random, candidate -> nameTaken(candidate, names));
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
		if ((executor == null) || executor.isShutdown())
		{
			return;
		}
		try
		{
			executor.schedule(() -> resolveLoop(executor), Math.max(1L, delayMs), TimeUnit.MILLISECONDS);
		}
		catch (RejectedExecutionException e)
		{
			// stopping
		}
	}

	/**
	 * One resolver tick, then the next is scheduled. At speed 1 it waits one resolve interval between ticks (as before).
	 * Faster, each tick first moves the sim clock by exactly one interval and the next starts an interval / speed later,
	 * so every bot's span stays as long as at speed 1; a server that cannot keep up just runs slower than asked.
	 */
	private void resolveLoop(ScheduledExecutorService executor)
	{
		if (_closing)
		{
			return; // the server is shutting down: no tick, and no next one
		}
		final long started = System.currentTimeMillis();
		final long interval = _config.resolveIntervalMs();
		final int speed = LivingClock.speed();
		LivingClock.step(interval);
		safeResolveTick();
		final SimExport export = _export;
		if (export != null)
		{
			export.tick(_bots, LivingClock.now()); // logs its own failures, once
		}
		if (speed > 1)
		{
			saveClock(); // every tick: the module has no shutdown hook, so a restart reads what the last tick left
		}
		final long real = System.currentTimeMillis();
		if (speed != _speedWindowSpeed)
		{
			_speedWindowAt = real; // a new speed starts a new window
			_speedWindowSim = LivingClock.now();
			_speedWindowSpeed = speed;
		}
		else if ((real - _speedWindowAt) >= SPEED_LOG_MS)
		{
			final long sim = LivingClock.now();
			if (speed > 1)
			{
				LOGGER.info(String.format(java.util.Locale.US, "LivingPopulation: sim clock ran at %.1fx over the last minute (SimSpeed %d).", (sim - _speedWindowSim) / (double) Math.max(1L, real - _speedWindowAt), speed));
			}
			_speedWindowAt = real;
			_speedWindowSim = sim;
		}
		scheduleResolve(executor, (speed > 1) ? ((interval / speed) - (real - started)) : interval);
	}

	private void safeResolveTick()
	{
		try
		{
			resolveTick();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: resolver tick failed: " + e.getMessage(), e);
		}
	}

	private void resolveTick()
	{
		_handoff.drainCompletions(); // bots the game thread finished cooling are unlocked here, before any is resolved
		final long now = LivingClock.now();
		readRequests();
		removeRequested();
		if ((now >= _nextBirthAt) && !_resetPending)
		{
			seed(now); // the next wave of new bots, while the population is below its target (not during a reset)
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
		final int maxLevelGap = RatesConfig.MONSTER_EXP_MAX_LEVEL_DIFFERENCE;
		ColdLife.setHero(charId -> (charId > 0) && org.l2jmobius.gameserver.model.olympiad.Hero.getInstance().isHero((int) charId)); // hero weapons stay only on a hero
		ColdLife.setNewbieGuideOpen(PlayerConfig.ALT_GAME_NEW_CHAR_ALWAYS_IS_NEWBIE); // SupportMagic only buffs newbies
		ColdLife.setExpGap(_expGap ? maxLevelGap : 0); // a zone whose monsters pay no experience is not worth hunting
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
		final ColdLife.Context life = travel ? new ColdLife.Context(_catalog, _travelConfig.supplyParams(_config), _travelConfig.travelParams(), priceBook, occupancy, _random, _travelConfig.riskParams(), expToNextLevel, _travelConfig.classQuestParams(), _travelConfig.skillTraining() ? this::skillTree : null, _gear, combat.enabled() ? combat : null, (_merchant == null) ? null : new MerchantWorkshop(_merchant, combat.enabled() ? combat.tierStep() : _config.gearTierLevelStep()), _storage, _quests, maxLevel, (_questBook == null) ? null : new ColdLife.Quests(_questBook, _questMax, _questBonus), _botDyes ? HennaBook.INSTANCE : null) : null;
		_handoff.setLife(life); // hot bots make the same decisions, acted out by their live characters
		final boolean directing = (_raids != null) && (life != null) && (_gear != null) && combat.enabled();
		if ((_raids != null) && (directing == _raidsIdle))
		{
			// The director stops or starts with the zone model or the gear data: while it is idle a raid stop is dropped (as with raids off), and when it runs
			// again its bosses are read again (raid stops wait meanwhile).
			_raidsIdle = !directing;
			_raidBossesLoaded = false;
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
			final RaidHost raidHost = new RaidHost(combat);
			_raids.tick(now, _bots, life, raidHost);
			final LivingClans siegeClans = _clans;
			final LivingSieges sieges = _sieges;
			if ((siegeClans != null) && (sieges != null) && (_raidConfig != null))
			{
				sieges.tick(now, _bots, siegeClans.book(), life, raidHost, _raidConfig, new SiegeBodies(combat));
			}
			final int pending;
			synchronized (ColdBody.class)
			{
				pending = _raidPendingCount;
			}
			if (pending != _raidPendingLogged)
			{
				LOGGER.info((pending > 0) ? ("LivingPopulation: " + pending + " raid measurements (4.0 damage windows and buff gains) queued; those bots wait for a later raid pass.") : "LivingPopulation: raid measurement backlog cleared.");
			}
			_raidPendingLogged = pending;
			for (String alert : _raids.stats().takeAlerts())
			{
				LOGGER.warning("LivingPopulation: raid outlier: " + alert);
			}
		}

		if (life != null)
		{
			_festival.tick(now, System.currentTimeMillis(), _bots, _partyMembers, life, new FestivalHost());
		}

		final LivingManor stewardOf = _manor;
		if (stewardOf != null)
		{
			stewardOf.tick(now);
		}

		if (_coldOlympiad && (life != null) && combat.enabled())
		{
			olympiadTick(life, new RaidHost(combat));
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

		final LivingClans clans = _clans;
		if (clans != null)
		{
			clans.tick(now, _bots, new ClanHost(life));
			if (((life == null) || !combat.enabled()) && clans.dropQuests()) // switched off (not the gear table still loading)
			{
				releaseClanQuests(clans); // clan quests are off now: a run held over a restart lets its members go
				saveClanQuests();
			}
			if ((life != null) && combat.enabled() && (_gear != null))
			{
				clans.questTick(now, _bots, life, new ClanQuestHost(combat, life, now, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams));
				if (clans.questsDirty())
				{
					saveClanQuests(); // every fight played is on disk with the rows it credited, so a restart neither replays nor loses it
				}
			}
		}

		if (travel && combat.enabled())
		{
			crowdTick(now);
			partyTick(now);
			fishingTick(now, life);
		}

		// Resolve up to resolveBatch due bots, starting from a rotating cursor so a population larger than the batch is
		// advanced fairly round-robin. (Starting from index 0 every tick would let the first resolveBatch bots, which
		// become due again by the next tick, monopolize the budget and starve every bot beyond them forever.)
		final int size = _bots.size();
		int topLevel = 0;
		for (ColdBot present : _bots)
		{
			topLevel = Math.max(topLevel, present.getLevel());
		}
		_topLevel = topLevel;
		final int batch = Math.max(1, _config.resolveBatch());
		int resolved = 0;
		int examined = 0;
		int index = (size == 0) ? 0 : (_resolveCursor % size);
		while ((examined < size) && (resolved < batch))
		{
			if (_closing)
			{
				break; // the server is shutting down: the bots not reached yet resolve on the next run
			}
			final ColdBot bot = _bots.get(index);
			index = (index + 1) % size;
			examined++;
			if (bot.isHotLock() || (bot.getNextResolveAt() > now))
			{
				continue;
			}

			try
			{
				final long elapsed = Math.max(0L, now - bot.getLastResolvedAt());
				// With travel on, experience, adena and soulshot use accrue only while hunting (not while traveling or in town).
				final long huntedMs = (!travel || ColdLife.isHunting(bot.getActivity())) ? elapsed : 0L;
				// What it can afford to spend on potions an hour: a share of what it last earned, over the price of one.
				if (travel && (huntedMs > 0))
				{
					final long unit = ColdLife.pricesFor(bot, life).potion();
					bot.setPotionPrice(unit);
					bot.setPotionCap(ColdLife.potionCapFor(bot, unit));
				}
				// Cold sim 4.0 (ColdModel = 4): a solo hunting bot spends its span fight by fight on real monsters, and a party of cold
				// bots hunting the same zone spends it together (section 10); a party with a member hot, away or elsewhere stays on 2.0.
				bot.setColdModel(2);
				final boolean fourHunts = fourHunts();
				final List<ColdBot> fourParty = fourHunts && travel && (huntedMs > 0) ? coldParty(bot) : null;
				if (fourParty != null)
				{
					resolveFourParty(bot, fourParty, now, huntedMs, life, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams, topLevel);
					resolved++;
					continue;
				}
				if (fourHunts && travel && (huntedMs > 0) && ColdLife.isHunting(bot.getActivity()) && (bot.getParty() == 0L) && (_catalog.zone(bot.getZone()) != null))
				{
					resolveFour(bot, now, elapsed, huntedMs, life, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams, topLevel);
					resolved++;
					continue;
				}

				// Cold sim 4.0 keeps the supply rates as a running average of its hunting spans: a resolve that is not hunting (travelling, in town) runs the 2.0 model below only for
				// the economy, and must not overwrite them with 2.0 numbers (or 0), or the shop in town sees other targets than the plan in the field did.
				final boolean keepRates = ColdBot.smoothRates() && fourHunts && (huntedMs == 0L);
				final double keptKill = bot.getKillRate();
				final double keptShots = bot.getShotsPerKill();
				final double keptPotionRate = bot.getPotionRate();
				final double keptPotionUse = bot.getPotionUse();
				final double keptIncome = bot.getIncomeRate();
				// This bot's own kill rate: its stats against the average monster of the zone it hunts (the flat rate when the model is off).
				final java.util.function.IntToDoubleFunction perKillAt = level ->
				{
					// Like the server, a kill pays no experience when the bot is too many levels away from the zone's monsters.
					if (_expGap && ZoneCombat.outleveled(level, gapData.mobLevel(bot.getZone()), maxLevelGap))
					{
						return 0.0;
					}
					// Experience per kill: the zone's real average (option), else a representative level x ColdExpPerMobLevel.
					final double zoneExp = _zoneExp ? gapData.expPerKill(bot.getZone()) : -1.0;
					return (zoneExp > 0.0) ? (zoneExp * rate) : (level * expPerKillUnitPerRate);
				};
				final int topLevelNow = topLevel;
				final IntToLongFunction expPerMinuteForLevel = level ->
				{
					final double perKill = perKillAt.applyAsDouble(level);
					if (perKill <= 0.0)
					{
						return 0L;
					}
					final double soloRate = ratePerMinute(combat, bot, level, flatKillsPerMinute, huntedMs, economyParams, occupancy);
					final ZoneCombat.PartyOutcome party = partyChoice(combat, bot, level, perKill, soloRate, now, expToNextLevel);
					final double kills = (party == null) ? soloRate : capToZone(combat, bot, party.killsPerMinute(), occupancy);
					final double base = Math.max(0.0, perKill * kills * ((party == null) ? 1.0 : party.expShare()));
					return (long) Math.max(0.0, base * PopulationDirector.pressure(level, targetLevel, directorParams) * ColdSeedPlan.expBonus(bot.getName(), level, topLevelNow));
				};
				final ColdProgression.Progress progress = ColdProgression.resolve(bot.getLevel(), bot.getExpIntoLevel(), huntedMs, maxLevel, expToNextLevel, expPerMinuteForLevel);
				// The rate at the level it ends the span on drives the span's kills, adena, soulshots and drops (a span is short).
				final double botKillsPerMinute = ratePerMinute(combat, bot, progress.level(), flatKillsPerMinute, huntedMs, economyParams, occupancy);
				bot.setKillRate(combat.enabled() ? botKillsPerMinute : 0.0); // the shot stock target follows it
				bot.setSoloKillRate(botKillsPerMinute); // its partners' party kill rate counts it
				// Kills at the modeled kill rate (a monitor counter), and the experience this span added (it earns SP).
				final double huntKills = botKillsPerMinute * (huntedMs / 60_000.0);
				final ZoneCombat.PartyOutcome partyNow = partyChoice(combat, bot, progress.level(), perKillAt.applyAsDouble(progress.level()), botKillsPerMinute, now, expToNextLevel);
				bot.setPartyDeaths((partyNow == null) ? 0.0 : partyNow.deathFactor(), (partyNow == null) ? -1.0 : partyNow.deathsPerHour());
				// A solo bot spoils when its class does; in a party it is the party's damage dealer that spoils (a spoiler that is only a simulated member does not).
				final boolean spoils = (partyNow != null) ? partyNow.spoils() : LivingSupplies.isSpoiler(bot.getClassId());
				// In a party the kills are the party's, and each drop is split four ways: the bot gets a quarter of the adena and a quarter of the chance at each item.
				// Shots and potions stay at the bot's own rate (it attacks the whole time).
				final double lootScale = (partyNow == null) ? 1.0 : (capToZone(combat, bot, partyNow.killsPerMinute(), occupancy) * partyNow.lootShare() / Math.max(1e-9, botKillsPerMinute));
				final long huntExp = (experience.getExpForLevel(progress.level()) + progress.expIntoLevel()) - (experience.getExpForLevel(bot.getLevel()) + bot.getExpIntoLevel());
				long huntAdena = 0L;
				final List<DecisionLog.Event> events = new ArrayList<>();
				if ((partyNow != null) && (bot.getParty() == 0L) && _realParties.enabled() && ColdLife.isHunting(bot.getActivity()))
				{
					events.add(new DecisionLog.Event("imagined-party", "Wanted a party but no free bot within " + _realParties.levelRange() + " levels hunts " + bot.getZone() + ", so it hunts in an imagined party until one comes"));
				}
				if (travel && (_gear != null))
				{
					ColdLife.dropUnwearable(bot, _gear, events);
				}
				if (travel && (_gear != null) && (bot.getGear() == null))
				{
					convertGear(bot, events);
				}
				if (progress.level() > bot.getLevel())
				{
					final int gained = progress.level() - bot.getLevel();
					events.add(new DecisionLog.Event(null, "Reached level " + progress.level() + ((gained > 1) ? (" (up " + gained + " levels)") : "") + " while hunting"));
				}
				bot.setLevel(progress.level());
				bot.setExpIntoLevel(progress.expIntoLevel());
				// After the hunt's level and experience are on the row: a finished quest's experience is added to them, not overwritten by them.
				final ColdQuest.Task questFight = (life == null) ? null : ColdLife.questFight(bot, life);
				if ((questFight != null) && ColdLife.isHunting(bot.getActivity()) && (huntedMs > 0) && (bot.getParty() == 0L))
				{
					// shortcut: the 2.0 kill model kills the quest's monsters by their share of the ground, upgrade by ColdModel = 4 (real kills).
					ColdLife.questKills(bot, ColdQuest.sample(questFight, huntKills, _random), life, events);
				}
				if ((life != null) && (huntedMs > 0) && ColdLife.isHunting(bot.getActivity()))
				{
					ColdLife.questHunted(bot, huntedMs, now, life, events); // FPC-434
				}
				// SP comes with the experience, at the zone monsters' own SP to experience ratio (a hot bot earns it for real).
				if (travel && _travelConfig.skillTraining() && (huntExp > 0))
				{
					bot.setSp(Math.min(ColdEconomy.MAX_ADENA, bot.getSp() + Math.round(huntExp * spRatio(bot.getZone()))));
				}

				// Advance the economy at the (possibly new) level over the same elapsed span.
				if (travel)
				{
					final ColdEconomy.State before = new ColdEconomy.State(bot.getAdena(), bot.getSoulshots(), bot.getPotions(), bot.getGearTier(), bot.isRewardClaimed(), bot.getGoal());
					// A kill pays from the zone monsters' real drop lists when the catalog has them: adena now, loot sold in town.
					final DropYield.Yield yield = _travelConfig.dropIncome() ? zoneYield(bot.getZone(), progress.level(), spoils) : null;
					// A mystic fires spiritshots, at its own rate per kill. A bot's own kill rate (zone combat) replaces the flat one.
					final double shotsEach = shotsPerKillOf(combat, bot, progress.level(), economyParams);
					bot.setShotsPerKill(shotsEach); // the shot stock target follows it
					final ColdEconomy.Params shotParams = economyParams.withSoulshotsPerKill(shotsEach);
					final ColdEconomy.Params botEconomy = shotParams.withKillsPerMinute(botKillsPerMinute);
					final ColdEconomy.State after = ColdEconomy.accrue(before, progress.level(), huntedMs, botEconomy, (yield == null) ? -1.0 : (yield.adena() * lootScale), events, LivingSupplies.isMystic(bot.getClassId()));
					recordShotDemand(bot, combat, before, after, botEconomy, huntedMs, now);
					huntAdena = Math.max(0L, after.adena() - before.adena());
					EconomyLedger.get().money(EconomyLedger.Flow.ADENA_DROPS, progress.level(), null, huntAdena, now);
					final long worthBefore = bot.getItemsWorth();
					if ((yield != null) && (huntedMs > 0))
					{
						final double kills = botKillsPerMinute * lootScale * (huntedMs / 60_000.0);
						if (life.storage() != null)
						{
							// Real items in its bag, sold or kept on its next town visit (the adena drops are its purse already).
							ColdLife.pickUp(bot, BotItems.roll(zoneItems(bot.getZone(), progress.level(), spoils), kills, _random), life, events);
						}
						else if (_townStockShops && (bot.getTown() != null))
						{
							// The items go to the town's stock; their owner is paid when they sell in a shop or the stock clears.
							final String town = bot.getTown();
							_townStock.deposit(town, bot.getId(), zoneItems(bot.getZone(), progress.level(), spoils), kills, _random).forEach((itemId, count) -> EconomyLedger.get().move(EconomyLedger.Move.HUNTED, town, itemId, count, 0L, now));
						}
						else
						{
							final long lootValue = Math.round(Math.max(0.0, kills * yield.loot()));
							bot.setLoot(Math.min(ColdEconomy.MAX_ADENA, bot.getLoot() + lootValue));
							huntAdena += lootValue;
						}
					}
					// Gear kept per slot: the weapons and armor its kills dropped are rolled for real; it wears the better ones.
					if ((_gear != null) && _travelConfig.dropIncome() && (huntedMs > 0))
					{
						final Map<Integer, Double> chances = zoneGear(bot.getZone(), progress.level(), spoils);
						if (!chances.isEmpty())
						{
							final double kills = botKillsPerMinute * lootScale * (huntedMs / 60_000.0);
							final long found = ColdLife.findDrops(bot, LivingGear.roll(chances, kills, _random), life, events);
							bot.setLoot(Math.min(ColdEconomy.MAX_ADENA, bot.getLoot() + found));
							huntAdena += found;
						}
					}
					// Its quests move along by the same kills (cold only: a hot bot is never resolved here, so its quests wait).
					if (huntedMs > 0)
					{
						ColdLife.huntQuests(bot, botKillsPerMinute * lootScale * (huntedMs / 60_000.0), life, events);
					}
					huntAdena += Math.max(0L, bot.getItemsWorth() - worthBefore); // what its new items will sell for
					if ((huntedMs > 0) && (yield != null))
					{
						// What this stretch earned an hour, kills and loot, whether the loot went to the bot or the town's stock.
						bot.setIncomeRate(botKillsPerMinute * 60.0 * lootScale * (yield.adena() + yield.loot()));
					}
					if ((huntedMs > 0) && (partyNow == null))
					{
						ColdLife.sowAndHarvest(bot, huntKills, life, events); // its seeds sown on those kills and the crops harvested (after the income figure: the crops are not counted in what a kill is worth)
					}
					// An archer fires an arrow an attack, about as many as the shots a kill takes.
					ColdLife.useArrows(bot, botKillsPerMinute * (huntedMs / 60_000.0), shotsEach);
					bot.setAdena(after.adena());
					bot.setSoulshots(after.soulshots());
					bot.setRewardClaimed(after.rewardClaimed());
					assignWanted(bot, bot.getLevel(), now, events);
					final int deathsBefore = bot.getDeaths();
					ColdLife.advance(bot, now, elapsed, life, events);
					if ((life != null) && (huntedMs > 0))
					{
						// on main the span's death is rolled in ColdLife.advance (3.0 read it from the fight sim): a death counted there is the death of this span
						cursedSpan(bot, huntKills, huntedMs, bot.getDeaths() > deathsBefore, life, now, events);
					}
				}
				else if (economy)
				{
					final ColdEconomy.State before = new ColdEconomy.State(bot.getAdena(), bot.getSoulshots(), bot.getPotions(), bot.getGearTier(), bot.isRewardClaimed(), bot.getGoal());
					final ColdEconomy.State after = ColdEconomy.resolve(before, progress.level(), elapsed, economyParams, events, LivingSupplies.isMystic(bot.getClassId()));
					bot.setAdena(after.adena());
					bot.setSoulshots(after.soulshots());
					bot.setPotions(after.potions());
					bot.setGearTier(after.gearTier());
					bot.setRewardClaimed(after.rewardClaimed());
					bot.setGoal(after.goal());
				}
				bot.getDecisions().addTick(now, events);
				if (huntedMs > 0)
				{
					bot.addHunting(huntKills, huntAdena);
					final LivingClans titheTo = _clans;
					if (titheTo != null)
					{
						bot.setAdena(bot.getAdena() - titheTo.tithe(bot, huntAdena, bot.getAdena())); // its clan's share of what it earned
					}
				}

				bot.setLastResolvedAt(now);
				bot.setNextResolveAt(now + _config.resolveIntervalMs());
				if (keepRates)
				{
					bot.setKillRate(keptKill);
					bot.setShotsPerKill(keptShots);
					bot.setPotionRate(keptPotionRate);
					bot.setPotionUse(keptPotionUse);
					bot.setIncomeRate(keptIncome); // adena a kill is income over the kill rate: both stay the averages
				}
				bot.setUpdatedAt(now);
				_dao.update(bot);
				resolved++;
			}
			catch (RuntimeException e)
			{
				// One bot's failure skips that bot only: before, it failed the whole tick before the cursor moved, so the same bot failed first on every
				// tick and no cold bot moved for the rest of the run (FPC-459). It is tried again next interval; its row keeps the last good save.
				bot.setNextResolveAt(now + _config.resolveIntervalMs());
				resolved++; // its work counts toward the batch, so a run of failing bots cannot stretch the tick
				if (_failedBots.add(bot.getId()))
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: skipped " + bot.getName() + " (id " + bot.getId() + ") this tick, its resolve failed: " + e, e);
				}
			}
		}
		_resolveCursor = index; // resume here next tick so the budget rotates across the whole population
	}

	/**
	 * Zariche and Akamanah for a cold bot's hunting span (a rough 1.0, {@link ColdCursed}): its kills roll the drop as live
	 * kills do and it picks the weapon up at once; a bearer meets the other cold bots hunting its zone and fights them. A
	 * loser pays a death; a bearer that dies loses the weapon (it vanishes at the weapon's chance, else the bot that killed
	 * it, or another of the zone, takes it up). Resolver thread; the weapon's database writes are rare enough to make here.
	 */
	private void cursedSpan(ColdBot bot, double kills, long huntedMs, boolean died, ColdLife.Context life, long now, List<DecisionLog.Event> events)
	{
		final CursedWeaponsManager cursed = CursedWeaponsManager.getInstance();
		for (CursedWeapon cw : cursed.getCursedWeapons())
		{
			if (cw.isActivated() && (bot.getCharId() > 0) && (cw.getPlayerId() == bot.getCharId()))
			{
				bearerSpan(bot, cw, huntedMs, died, life, now, events);
				return;
			}
		}
		if (died)
		{
			return;
		}
		cursedDrop(bot, kills, bot.getX(), bot.getY(), bot.getZ(), "it", events);
	}

	private void bearerSpan(ColdBot bot, CursedWeapon cw, long huntedMs, boolean died, ColdLife.Context life, long now, List<DecisionLog.Event> events)
	{
		final List<ColdBot> others = new ArrayList<>();
		for (ColdBot other : _bots)
		{
			// Not its own party (a bearer has none, but a stale one is not fought).
			// shortcut: clanmates are not excluded here because ColdBot has no clan id on this branch; exclude them when living clans merges.
			if ((other != bot) && !other.isHotLock() && Objects.equals(other.getZone(), bot.getZone()) && ColdLife.isHunting(other.getActivity()) && ((bot.getParty() == 0L) || (other.getParty() != bot.getParty())))
			{
				others.add(other);
			}
		}
		if (died)
		{
			// The taker's events ("Took up ...", "Left its party") go to its own decisions, and its row is saved (leavePartyForCursed clears its party).
			final ColdBot taker = others.isEmpty() ? null : others.get(_random.nextInt(others.size()));
			final List<DecisionLog.Event> takerEvents = new ArrayList<>();
			loseCursed(bot, cw, taker, takerEvents);
			if (!takerEvents.isEmpty())
			{
				taker.getDecisions().addTick(now, takerEvents);
				_dao.update(taker);
			}
			return;
		}
		final int fights = ColdCursed.fights(others.size(), huntedMs, _random);
		for (int i = 0; i < fights; i++)
		{
			final ColdBot foe = others.remove(_random.nextInt(others.size()));
			final List<DecisionLog.Event> foeEvents = new ArrayList<>();
			if (_random.nextDouble() < ColdCursed.bearerWins(bot.getLevel(), foe.getLevel()))
			{
				cw.increaseKills();
				events.add(new DecisionLog.Event(null, "Killed " + foe.getName() + " with " + cw.getName()));
				diedToCursed(foe, cw, life, now, foeEvents);
			}
			else
			{
				events.add(new DecisionLog.Event(null, foe.getName() + " killed it and " + cw.getName() + " left it"));
				foeEvents.add(new DecisionLog.Event(null, "Killed " + bot.getName() + ", the bearer of " + cw.getName()));
				diedToCursed(bot, cw, life, now, events);
				loseCursed(bot, cw, foe, foeEvents);
				foe.getDecisions().addTick(now, foeEvents);
				_dao.update(foe);
				return;
			}
			foe.getDecisions().addTick(now, foeEvents);
			_dao.update(foe);
		}
	}

	/** The bearer fell: the weapon vanishes at its chance, else the given bot takes it up (it vanishes when there is none). */
	private void loseCursed(ColdBot bearer, CursedWeapon cw, ColdBot taker, List<DecisionLog.Event> takerEvents)
	{
		if (bearer.isHotLock() || (World.getInstance().getPlayer(cw.getPlayerId()) != null))
		{
			return; // its character is live: the server's own death drop handles the weapon
		}
		final int charId = ((taker == null) || taker.isHotLock()) ? 0 : characterOf(taker); // only a cold taker: a hot one's live character would save over the rows
		if ((charId <= 0) || (CursedWeaponsManager.getInstance().checkOwnsWeaponId(charId) >= 0) || (_random.nextInt(100) < cw.getDisapearChance()) || !cw.passOffline(charId))
		{
			cw.endOfLife();
			return;
		}
		takerEvents.add(new DecisionLog.Event(null, "Took up " + cw.getName() + " from " + bearer.getName()));
		leavePartyForCursed(taker, takerEvents);
	}

	/** A cursed weapon's bearer cannot be in a party (stock CursedWeapon kicks the holder out): the bot leaves its bot party. */
	private static void leavePartyForCursed(ColdBot bot, List<DecisionLog.Event> events)
	{
		if (bot.getParty() != 0L)
		{
			bot.setParty(0L, 0L);
			events.add(new DecisionLog.Event(null, "Left its party: it bears a cursed weapon"));
		}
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
		return (bot.getCharId() > 0) && (CursedWeaponsManager.getInstance().checkOwnsWeaponId((int) bot.getCharId()) >= 0);
	}

	private static void diedToCursed(ColdBot bot, CursedWeapon cw, ColdLife.Context life, long now, List<DecisionLog.Event> events)
	{
		final ZoneCatalog.Town town = life.catalog().nearestShoppingTown(new ZoneCatalog.Point(bot.getX(), bot.getY(), bot.getZ()));
		if (town != null)
		{
			ColdLife.diedInRaid(bot, town, "the bearer of " + cw.getName(), now, life, events);
		}
	}

	/** Whether cold noble bots play the Grand Olympiad (ColdOlympiad setting). */
	private volatile boolean _coldOlympiad = true;
	/** When the last round of cold Olympiad matches was paired (real time: the Olympiad runs in real time). */
	private long _olympiadRoundAt;

	/** @param on whether cold noble bots play the Grand Olympiad (ColdOlympiad) */
	public void setColdOlympiad(boolean on)
	{
		_coldOlympiad = on;
	}

	/** Whether live noble bots sign up in the server's real Olympiad queue (HotOlympiad setting). */
	private volatile boolean _hotOlympiad = true;
	/** When the last round of real sign-ups was rolled (real time, as the cold round's). */
	private long _olympiadHotAt;
	/** The bots the last paper round rolled in, and those the last real round rolled in: a bot rolled by one round is left out of the other's for the cycle, so it is never in both. */
	private final java.util.Set<Long> _olympiadPaperIds = new java.util.HashSet<>();
	private final java.util.Set<Long> _olympiadHotIds = new java.util.HashSet<>();

	/** @param on whether live noble bots sign up in the real Olympiad queue (HotOlympiad) */
	public void setHotOlympiad(boolean on)
	{
		_hotOlympiad = on;
	}

	/** @return whether the bot is signed up in the real Olympiad (a live bot only); the cold paper Olympiad never counts it, and it stays live while it is */
	public boolean isOlympiadHeld(long botId)
	{
		return _handoff.olympiadHeld(botId);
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
		final long real = System.currentTimeMillis();
		if (((real - _olympiadHotAt) < ColdOlympiad.ROUND_MS) || !org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.inCompPeriod())
		{
			return;
		}
		_olympiadHotAt = real;
		_olympiadHotIds.clear();
		final boolean paperCycle = (real - _olympiadRoundAt) < ColdOlympiad.ROUND_MS;
		for (ColdBot bot : _bots)
		{
			if (bot.isHotLock() && (bot.getId() > 0) && bot.isNoble() && !bot.isOnSub() && ColdLife.isHunting(bot.getActivity()) && !(paperCycle && _olympiadPaperIds.contains(bot.getId())) && (_random.nextDouble() < ColdOlympiad.interest(bot.getId())))
			{
				_olympiadHotIds.add(bot.getId());
				_handoff.olympiadSignUp(bot, _random.nextBoolean());
			}
		}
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
		final long real = System.currentTimeMillis();
		if (((real - _olympiadRoundAt) < ColdOlympiad.ROUND_MS) || !org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.inCompPeriod())
		{
			return;
		}
		_olympiadRoundAt = real;
		_olympiadPaperIds.clear();
		final boolean hotCycle = (real - _olympiadHotAt) < ColdOlympiad.ROUND_MS;
		final Map<Long, ColdBot> byId = new HashMap<>();
		final List<ColdOlympiad.Entrant> entrants = new ArrayList<>();
		for (ColdBot bot : _bots)
		{
			if (!bot.isNoble() || bot.isOnSub() || bot.isHotLock() || _handoff.olympiadHeld(bot.getId()) || (hotCycle && _olympiadHotIds.contains(bot.getId())) || !ColdLife.isHunting(bot.getActivity()) || (_random.nextDouble() >= ColdOlympiad.interest(bot.getId())))
			{
				continue;
			}
			_olympiadPaperIds.add(bot.getId());
			final int charId = characterOf(bot);
			if (charId <= 0)
			{
				continue;
			}
			byId.put(bot.getId(), bot);
			entrants.add(new ColdOlympiad.Entrant(bot.getId(), bot.getClassId(), org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.points(charId, bot.getClassId(), bot.getName())));
		}
		final SiegeBodies bodies = new SiegeBodies(host._model);
		for (ColdOlympiad.Pairing match : ColdOlympiad.pair(entrants, _random))
		{
			final ColdBot a = byId.get(match.a().botId());
			final ColdBot b = byId.get(match.b().botId());
			final int result;
			final RaidDirector.Config raidConfig = _raidConfig;
			final RaidDirector.BossInfo reference = ((_coldModel == 4) && (raidConfig != null)) ? duelReference(Math.max(a.getLevel(), b.getLevel())) : null;
			if (reference != null)
			{
				final RaidPlanner.Member ma = duelist4(a, reference, life, host, bodies);
				final RaidPlanner.Member mb = duelist4(b, reference, life, host, bodies);
				if ((ma == null) || (mb == null))
				{
					continue; // shortcut: a pair whose numbers are still being measured sits this cycle out (its sign-up is spent), no retry before the next round; upgrade by keeping the pair for the measure to finish
				}
				final RaidPlanner.Params p = raidConfig.planner();
				final RaidPlanner.Params duel = new RaidPlanner.Params(1, 1, p.minWinChance(), p.hitScale(), p.burst(), p.buffCap(), p.healSeconds(), org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.battleSeconds(), p.skillSeconds(), p.clanWeight());
				result = ColdOlympiad.duel(ma, mb, reference.pDef(), reference.mDef(), duel, _random);
			}
			else
			{
				final ColdOlympiad.Duelist da = duelist(a, b, life, host, bodies);
				final ColdOlympiad.Duelist db = duelist(b, a, life, host, bodies);
				if ((da == null) || (db == null))
				{
					continue; // shortcut: a bot with no raid numbers on 2.0 sits this cycle out like a pair still being measured; upgrade with a fallback duel
				}
				result = ColdOlympiad.outcome(da, db, org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.battleSeconds(), _random);
			}
			final ColdBot winner = (result < 0) ? b : a;
			final ColdBot loser = (result < 0) ? a : b;
			final int diff = ColdOlympiad.pointDiff(match.a().points(), match.b().points(), match.classed(), org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.maxPoints());
			if (!org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.record((int) winner.getCharId(), (int) loser.getCharId(), diff, result == 0))
			{
				continue;
			}
			final String type = match.classed() ? "a class match" : "a non-class match";
			final long at = LivingClock.now();
			if (result == 0)
			{
				final int max = org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.maxPoints();
				a.getDecisions().add(at, "olympiad", "Drew " + type + " in the Grand Olympiad with " + b.getName() + " (-" + ColdOlympiad.drawLoss(match.a().points(), max) + " points)");
				b.getDecisions().add(at, "olympiad", "Drew " + type + " in the Grand Olympiad with " + a.getName() + " (-" + ColdOlympiad.drawLoss(match.b().points(), max) + " points)");
				continue;
			}
			final int[] reward = org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.reward(match.classed());
			if ((reward[0] > 0) && (reward[1] > 0))
			{
				winner.getItems().takeIn(reward[0], reward[1]);
				_dao.update(winner);
			}
			winner.getDecisions().add(at, "olympiad", "Won " + type + " in the Grand Olympiad against " + loser.getName() + " (+" + diff + " points)");
			loser.getDecisions().add(at, "olympiad", "Lost " + type + " in the Grand Olympiad to " + winner.getName() + " (-" + diff + " points)");
		}
	}

	/**
	 * @return the world raid boss nearest this level that the raid director knows, the reference a 4.0 duel's numbers are measured on (as a siege's
	 *         strongest guard is for a clash), or null without one (raids off: the duel takes 2.0's numbers)
	 */
	private RaidDirector.BossInfo duelReference(int level)
	{
		final RaidDirector raids = _raids;
		if (raids == null)
		{
			return null;
		}
		final int band = ((level / 10) * 10) + 5; // one reference per 10 levels, so a bot is measured on few bosses whoever it meets
		RaidDirector.BossInfo best = null;
		for (RaidDirector.BossInfo boss : raids.bosses())
		{
			if ((boss.kind() == RaidDirector.Kind.WORLD) && ((best == null) || (Math.abs(boss.level() - band) < Math.abs(best.level() - band))))
			{
				best = boss;
			}
		}
		return best;
	}

	/**
	 * @return a bot's side in a 4.0 duel: measured on its own body against the reference boss (as a raid member that also fights when it heals), with
	 *         the potions it carries whatever its seat, its own M.Def and its magic share (as a siege's member), or null while it is being measured. The
	 *         raid bookkeeping the measure writes (its shot rate and pet upkeep for the next raid) is left as it was.
	 */
	private RaidPlanner.Member duelist4(ColdBot bot, RaidDirector.BossInfo reference, ColdLife.Context life, RaidHost host, SiegeBodies bodies)
	{
		final RaidPlanner.Phase shotRate = _raidShotRate.get(bot.getId());
		final double[] petUpkeep = _raidPetUpkeep.get(bot.getId());
		final RaidPlanner.Member measured;
		try
		{
			measured = host.build(bot, reference, life, true, true);
		}
		finally
		{
			if (shotRate == null)
			{
				_raidShotRate.remove(bot.getId());
			}
			else
			{
				_raidShotRate.put(bot.getId(), shotRate);
			}
			if (petUpkeep == null)
			{
				_raidPetUpkeep.remove(bot.getId());
			}
			else
			{
				_raidPetUpkeep.put(bot.getId(), petUpkeep);
			}
		}
		if (measured == null)
		{
			return null;
		}
		final double[] potions = host.tankPotions(bot, true);
		final RaidPlanner.Member own = new RaidPlanner.Member(measured.id(), measured.seat(), measured.dps(), measured.hp(), measured.pDef(), measured.healPerSecond(), measured.buff(), measured.plainDps(), measured.shotSeconds(), potions[0], potions[1], measured.mDef(), measured.magicShare(), measured.shotPhase(), measured.plainPhase());
		return own.withMDef(bodies.mDef(bot, life)).withMagicShare(bodies.magicShare(bot));
	}

	/** How often the noble bots' Olympiad rewards are looked at (real time). */
	private static final long OLYMPIAD_CLAIM_MS = 3_600_000L;
	private long _olympiadClaimAt;

	/**
	 * After a period the stock Olympiad turns each ranked noble's points into a Noblesse Gate Pass reward (Olympiad, OlympiadGPPerPoint) that a player
	 * takes at the Olympiad Manager. A noble bot takes its own the same way, into its bag, hourly.<br>
	 * shortcut: it is taken wherever the bot is, not at an Olympiad Manager; walk it to one when bots visit the Olympiad Manager.
	 */
	private void olympiadClaims()
	{
		final long real = System.currentTimeMillis();
		if ((real - _olympiadClaimAt) < OLYMPIAD_CLAIM_MS)
		{
			return;
		}
		_olympiadClaimAt = real;
		for (ColdBot bot : _bots)
		{
			if (!bot.isNoble() || bot.isHotLock() || (bot.getCharId() <= 0))
			{
				continue;
			}
			final int[] reward = org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.claimPasses((int) bot.getCharId());
			if ((reward != null) && (reward[1] > 0))
			{
				bot.getItems().takeIn(reward[0], reward[1]);
				_dao.update(bot);
				bot.getDecisions().add(LivingClock.now(), "olympiad", "Took its Grand Olympiad reward: " + reward[1] + " Noblesse Gate Passes");
			}
		}
	}

	/** The cold bots found to be heroes at the last hourly pass; they speak in the hero channel on the beat all heroes share. */
	private final java.util.Set<ColdBot> _coldHeroes = java.util.concurrent.ConcurrentHashMap.newKeySet();

	/**
	 * A cold hero now and then speaks in the hero channel, on the same beat as the live ones ({@link ColdHeroes#shoutDue}): one shout a beat for
	 * all heroes, from a random cold hero that is still cold.
	 */
	private void coldHeroShout()
	{
		if (!ColdHeroes.enabled() || _coldHeroes.isEmpty())
		{
			return;
		}
		final long base = Math.max(5, org.l2jmobius.gameserver.config.custom.FakePlayersConfig.FAKE_PLAYER_AMBIENT_SHOUT_INTERVAL_SECONDS) * 1000L;
		if (!ColdHeroes.shoutDue(System.currentTimeMillis(), base, _random))
		{
			return;
		}
		final List<ColdBot> speakers = new ArrayList<>();
		for (ColdBot hero : _coldHeroes)
		{
			if (!hero.isHotLock())
			{
				speakers.add(hero);
			}
		}
		if (!speakers.isEmpty())
		{
			PhantomManager.getInstance().livingHeroShout(speakers.get(_random.nextInt(speakers.size())).getName(), ColdHeroes.shoutLine(_random));
		}
	}

	/** How often the bots' hero status is looked at (real time). */
	private long _olympiadHeroAt;

	/** Hourly: every cold bot with a character gets its hero claim, weapon or loss (see {@link #olympiadHero}). */
	private void olympiadHeroes(ColdLife.Context life)
	{
		final long real = System.currentTimeMillis();
		if ((real - _olympiadHeroAt) < OLYMPIAD_CLAIM_MS)
		{
			return;
		}
		_olympiadHeroAt = real;
		for (ColdBot bot : _bots)
		{
			if (!bot.isHotLock() && (bot.getCharId() > 0))
			{
				olympiadHero(bot, life);
			}
		}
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
		if (!ColdHeroes.enabled())
		{
			return; // BotHeroes off
		}
		if (bot.isOnSub())
		{
			return; // heroes are made on the main class: a bot on its subclass takes the weapon (or loses it) when it is back on the main
		}
		final int charId = (int) bot.getCharId();
		int state = org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.heroState(charId);
		if (state == ColdHeroes.UNCLAIMED)
		{
			org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.claimHero(charId, (int) bot.getClanId());
			state = ColdHeroes.HERO;
			LOGGER.info("LivingPopulation: " + bot.getName() + " claimed the hero status");
			bot.getDecisions().add(LivingClock.now(), "hero", "Claimed the hero status at the Monument of Heroes");
		}
		if (state == ColdHeroes.HERO)
		{
			_coldHeroes.add(bot);
		}
		else
		{
			_coldHeroes.remove(bot);
		}
		final String change = ColdHeroes.sync(bot, state, life.gear());
		if (change != null)
		{
			LOGGER.info("LivingPopulation: " + bot.getName() + ": " + change);
			bot.getDecisions().add(LivingClock.now(), "hero", change);
			_dao.update(bot);
		}
	}

	/** @return the bot's side in an Olympiad duel against {@code foe} (its raid numbers with the foe as the boss), or null when it has no template */
	private ColdOlympiad.Duelist duelist(ColdBot bot, ColdBot foe, ColdLife.Context life, RaidHost host, SiegeBodies bodies)
	{
		final RaidDirector.BossInfo plain = new RaidDirector.BossInfo(0, foe.getName(), foe.getLevel(), 1.0, 1.0, 1.0, 1.0, 1.0, 300, null, 0L, 0L, List.of(), 0.0, 0.0, List.of());
		final RaidPlanner.Member foeSelf = host.build(foe, plain, life, true, false);
		if (foeSelf == null)
		{
			return null;
		}
		final ZoneCombat.Stats foeStats = ColdLife.statsOf(foe, life.gear(), host._model);
		final RaidDirector.BossInfo asBoss = new RaidDirector.BossInfo(0, foe.getName(), foe.getLevel(), foeSelf.hp(), foeSelf.pDef(), bodies.mDef(foe, life), foeStats.attack(), foeStats.attack(), 300, null, 0L, 0L, List.of(), 0.0, 0.0, List.of());
		final RaidPlanner.Member self = host.build(bot, asBoss, life, true, false);
		return (self == null) ? null : new ColdOlympiad.Duelist(self.dps(), self.hp(), self.healPerSecond() + self.potionHps());
	}

	/** @return the bot's character id, making the character (not spawned) when it has none yet; 0 when it cannot be made */
	private int characterOf(ColdBot bot)
	{
		if (bot.getCharId() <= 0)
		{
			bot.setCharId(PhantomManager.getInstance().livingCharacterId(bot.getName(), bot.getClassId()));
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
		if (!combat.enabled() || !combat.knows(bot.getZone()))
		{
			return null;
		}
		// A real party of living bots comes first; the imagined party is what a bot that wants a group gets until it finds one.
		final ZoneCombat.PartyOutcome real = realParty(combat, bot, level, soloKills);
		if (real != null)
		{
			return real;
		}
		final boolean healer = _partyHealers && ZoneCombat.isHealer(bot.getClassId());
		final int hash = Objects.hash(bot.getId(), bot.getZone(), now / PARTY_WINDOW_MS) & 0x7fffffff;
		final ZoneCombat.Stats stats = ColdLife.statsOf(bot, _gear, combat);
		double skills = 1.0;
		if (_travelConfig.skillTraining() && (bot.getSkills() != null))
		{
			skills = ZoneCombat.skillFraction(skillTree(bot.getClassId()), SkillPlanner.decode(bot.getSkills()), level);
		}
		final ZoneCombat.PartyOutcome outcome = _partyOn ? combat.party(bot.getZone(), bot.getClassId(), level, stats, skills, 1.0, usesBlessed(bot), hash / 1000) : null;
		bot.setPartyPotionShare(0.0); // the imagined party has a healer
		final boolean wants;
		if (healer)
		{
			wants = true;
		}
		else if (perKill <= 0.0)
		{
			wants = false; // no experience here to compare (or only the death rate was asked for): stay alone
		}
		else
		{
			final double base = _partyParams.baseDeathsPerHour();
			final double loss = (ColdRisk.expLossPercent(level) / 100.0) * Math.max(1L, expToNextLevel.applyAsLong(level));
			final double soloModel = combat.deathsPerHour(bot.getZone(), bot.getClassId(), level, stats); // deaths an hour from the HP model, or -1 without it
			final double soloDeaths = (soloModel >= 0.0) ? soloModel : (base * combat.deathFactor(bot.getZone(), bot.getClassId(), level, stats));
			final double soloNet = (perKill * soloKills * 60.0) - (soloDeaths * loss);
			// A bot looks for a party once alone is a loss (its deaths cost more than its kills give); while alone still earns, it takes one with a chance that grows with level.
			wants = (soloNet < 0.0) || ((hash % 1000) < (BotParties.groupChance(ZoneCombat.partyChance(level), clanmateHunting(bot)) * 1000.0));
		}
		bot.setWantsParty(wants); // the party pass looks for real partners for it
		return wants ? outcome : null;
	}

	/** @return whether another member of the bot's clan hunts its zone (as of the last party tick) */
	private boolean clanmateHunting(ColdBot bot)
	{
		if ((bot.getClanId() == 0L) || (bot.getZone() == null))
		{
			return false;
		}
		final Map<Long, Integer> clans = _clansByZone.get(bot.getZone());
		final int count = (clans == null) ? 0 : clans.getOrDefault(bot.getClanId(), 0);
		return count > (ColdLife.isHunting(bot.getActivity()) ? 1 : 0); // itself does not count
	}

	/**
	 * The bot's real party of living bots, as the party rules give it: the members' kill rates added up, the bot's share of
	 * the experience by the server's party rules, a drop shared by the member count, and its deaths spread over the members.
	 * @return the outcome, or null when it is in no real party of two or more
	 */
	private ZoneCombat.PartyOutcome realParty(ZoneCombat combat, ColdBot bot, int level, double soloKills)
	{
		final List<ColdBot> members = (bot.getParty() == 0L) ? null : _partyMembers.get(bot.getParty());
		if ((members == null) || (members.size() < 2) || !members.contains(bot))
		{
			return null;
		}
		final int size = members.size();
		final int[] levels = new int[size];
		final double[] rates = new double[size];
		boolean healed = false;
		boolean spoils = false;
		for (int i = 0; i < size; i++)
		{
			final ColdBot member = members.get(i);
			final boolean self = member == bot;
			levels[i] = self ? level : member.getLevel();
			rates[i] = self ? soloKills : ((member.getSoloKillRate() >= 0.0) ? member.getSoloKillRate() : soloKills); // a partner not rated yet counts at the bot's own pace
			rates[i] = ammoRate(member, rates[i], 0L, 1.0);
			healed |= !self && ZoneCombat.isHealer(member.getClassId());
			spoils |= LivingSupplies.isSpoiler(member.getClassId());
		}
		final BotParties.Params params = _realParties;
		final ZoneCombat.Stats stats = ColdLife.statsOf(bot, _gear, combat);
		final double soloModel = combat.deathsPerHour(bot.getZone(), bot.getClassId(), level, stats);
		final double deathsPerHour = (soloModel >= 0.0) ? BotParties.deathsPerHour(soloModel, size, healed, params) : -1.0;
		final double factor = BotParties.deathsPerHour(combat.deathFactor(bot.getZone(), bot.getClassId(), level, stats), size, healed, params);
		bot.setPartyPotionShare(healed ? 0.0 : (1.0 / size)); // without a healer each member still drinks, its share of the hits
		return new ZoneCombat.PartyOutcome(BotParties.killsPerMinute(rates), Math.max(1e-6, factor), deathsPerHour, BotParties.expShare(level, levels), 1, null, 1.0 / size, spoils);
	}

	/**
	 * Bots fishing: a cold bot that sets off from a town to hunt goes fishing by that town instead at {@link #_fishPercent} in 100, once per departure, if it can buy the lures. When the
	 * time is up the trip is played on paper ({@link ColdFishing}): it pays a lure per cast, the fish go into its bag (sold, stored or kept like loot), the first catches of the week
	 * enter the Fishing Championship under its name ({@link #_fishChampionCatches}), and it is back in town. A bot among the week's winners takes its prize.
	 * shortcut: it fishes in town, not at the water's edge; no rod is bought; the lure is the cheapest green one at its reference price.
	 */
	private void fishingTick(long now, ColdLife.Context life)
	{
		final org.l2jmobius.gameserver.managers.FishingChampionshipManager champ = org.l2jmobius.gameserver.managers.FishingChampionshipManager.getInstance();
		final long week = System.currentTimeMillis() + (champ.getTimeRemaining() * 60_000L); // real time (the championship runs on the real clock); getTimeRemaining is in minutes
		if (Math.abs(week - _fishWeek) > 3_600_000L)
		{
			_fishWeek = week; // a new championship week: the counts start again
			_fishEntered.clear();
		}
		final long lurePrice = Math.max(1L, price(ColdFishing.LURE_ID));
		for (ColdBot bot : _bots)
		{
			final boolean hot = bot.isHotLock() || _handoff.isHot(bot.getId());
			if (!hot && champ.isWinner(bot.getName())) // shortcut: a hot winner claims it once it is cold again (its purse is the live character's)
			{
				final int prize = champ.claimReward(bot.getName());
				if ((prize > 0) && (org.l2jmobius.gameserver.config.GeneralConfig.ALT_FISH_CHAMPIONSHIP_REWARD_ITEM == DropYield.ADENA))
				{
					synchronized (bot)
					{
						bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + prize));
						bot.getDecisions().add(now, null, "Won the Fishing Championship prize: " + DecisionLog.num(prize) + " adena");
						_dao.update(bot);
					}
				}
			}
			final TravelLeg leg = bot.getLeg();
			if (ColdLife.FISHING.equals(bot.getActivity()))
			{
				if (!hot && ((leg == null) || (now >= leg.endAt())))
				{
					endFishing(bot, now, life, lurePrice); // a hot bot's trip ends in the handoff, which plays it out on its live character
				}
				continue;
			}
			// Only a trip that left a town on foot: one that paid a gatekeeper starts at the zone's arrival point, far from any town.
			if ((_fishPercent <= 0) || !ColdLife.TO_ZONE.equals(bot.getActivity()) || (leg == null) || (bot.getWalkedFrom() == null) || Long.valueOf(leg.startAt()).equals(_fishRolled.get(bot.getId())))
			{
				continue;
			}
			_fishRolled.put(bot.getId(), leg.startAt()); // one roll per departure
			// shortcut: the nearest town with a grocer (it buys its lures there), so a bot leaving one without (Giran Harbor) fishes by the next; add an any-town lookup if that shows
			final ZoneCatalog.Town town = life.catalog().nearestShoppingTown(leg.from());
			if ((town == null) || (hot && _handoff.isPartied(bot.getId())) || (_random.nextInt(100) >= _fishPercent) || (bot.getAdena() < (lurePrice * 10L)) || (ColdFishing.dayMs(now, _fishMs, FISH_MIDNIGHT) < (_fishMs / 2L)))
			{
				continue; // (a trip that would be mostly game night catches little with the bots' ordinary lure: it hunts instead)
			}
			final FishingSpots.Spot spot = FishingSpots.near(town.arrival().x(), town.arrival().y(), FISH_SPOT_RANGE);
			final ZoneCatalog.Point at = (spot == null) ? town.arrival() : new ZoneCatalog.Point(spot.x(), spot.y(), spot.z());
			synchronized (bot)
			{
				if (!ColdLife.TO_ZONE.equals(bot.getActivity()) || (hot && _handoff.isPartied(bot.getId())))
				{
					continue; // it changed since the roll (or a hot bot is in a player's party): no trip
				}
				if (!hot)
				{
					ColdLife.moveTo(bot, at); // a hot bot walks there on its live character (HotColdHandoff)
				}
				bot.setTown(town.name());
				bot.setActivity(ColdLife.FISHING);
				bot.setLeg(TravelLeg.stay(at, now, _fishMs));
				bot.getDecisions().add(now, null, "Went fishing by " + town.name() + " instead of hunting");
				bot.setUpdatedAt(now);
				if (!hot)
				{
					_dao.update(bot); // a hot row is saved by the handoff
				}
			}
		}
	}

	/** The fishing trip is over: played on paper, paid for, and the bot is back in town. */
	/** A bot done fishing walks back to the town it set off from; arriving there runs the town visit (the fish are sold or stored, errands done). */
	private void walkBackFromFishing(ColdBot bot, long now)
	{
		final ZoneCatalog.Town town = (_catalog == null) ? null : _catalog.town(bot.getTown());
		if (town == null)
		{
			bot.setLeg(null); // no town to walk to: it hunts again
			bot.setActivity(ColdLife.HUNTING);
			return;
		}
		bot.setActivity(ColdLife.WALKING_TO_TOWN);
		bot.setLeg(TravelLeg.walk(new ZoneCatalog.Point(bot.getX(), bot.getY(), bot.getZ()), town.arrival(), now, _travelConfig.travelParams().moveSpeed()));
	}

	/**
	 * The fish go where a hunting span's loot goes: real items in its bag through {@link ColdLife#pickUp} (carry and weight
	 * limits), else into the town's stock under its id when town stock shops are on, else their sell value is added to its loot.
	 */
	private void stowCatch(ColdBot bot, Map<Integer, Long> caught, long now, ColdLife.Context life, List<DecisionLog.Event> events)
	{
		if (caught.isEmpty())
		{
			return;
		}
		if ((life != null) && (life.storage() != null))
		{
			ColdLife.pickUp(bot, caught, life, events);
			return;
		}
		final String town = bot.getTown();
		if (_townStockShops && (town != null))
		{
			for (Map.Entry<Integer, Long> fish : caught.entrySet())
			{
				_townStock.add(town, bot.getId(), fish.getKey(), fish.getValue());
				EconomyLedger.get().move(EconomyLedger.Move.FISHED, town, fish.getKey(), fish.getValue(), 0L, now);
			}
			return;
		}
		final DropYield.Items items = dropItems(null);
		long value = 0L;
		for (Map.Entry<Integer, Long> fish : caught.entrySet())
		{
			value += items.sellPrice(fish.getKey()) * fish.getValue();
		}
		bot.setLoot(Math.min(ColdEconomy.MAX_ADENA, bot.getLoot() + value));
	}

	private volatile Set<Integer> _fishItems; // FishData's normal grade fish and treasure chests, the catches of bot fishing; built on first use

	/**
	 * @param itemId an item
	 * @return whether it is a fish (or fishing chest) a bot can catch: the town trader never stocks these and a vendor's store shows at most one
	 */
	boolean isFish(int itemId)
	{
		Set<Integer> fish = _fishItems;
		if (fish == null)
		{
			fish = new HashSet<>();
			for (int level = 1; level <= 27; level++)
			{
				for (int group = 0; group <= 3; group++) // wide, swift, ugly, fish_box: the groups the bots' green lure draws (ColdFishing.group)
				{
					for (org.l2jmobius.gameserver.model.fishing.Fish f : org.l2jmobius.gameserver.data.xml.FishData.getInstance().getFish(level, group, 1))
					{
						fish.add(f.getItemId());
					}
				}
			}
			fish = Set.copyOf(fish);
			_fishItems = fish;
		}
		return fish.contains(itemId);
	}

	/** The local midnight game days count from, fixed at start like GameTimeTaskManager's reference, for ColdFishing.dayMs. */
	private static final long FISH_MIDNIGHT = java.time.LocalDate.now().atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli();

	private void endFishing(ColdBot bot, long now, ColdLife.Context life, long lurePrice)
	{
		synchronized (bot)
		{
			final int lures = (int) Math.min(Integer.MAX_VALUE, bot.getAdena() / lurePrice);
			// The trip fished only its game daytime: the bots' ordinary lure catches nothing at night, as on the server. Its window is
			// its own leg (it may end well before now after a restart or a slow tick), else the minutes before now.
			final TravelLeg leg = bot.getLeg();
			final boolean ownLeg = (leg != null) && (leg.endAt() > leg.startAt()); // shortcut kept: a spot a hot bot could not reach (a 0 ms leg) still counts as the minutes before now (HotColdHandoff)
			final long from = ownLeg ? leg.startAt() : (now - _fishMs);
			final long span = ownLeg ? Math.min(_fishMs, leg.endAt() - leg.startAt()) : _fishMs;
			final ColdFishing.Trip trip = ColdFishing.trip(bot.getLevel(), ColdFishing.dayMs(from, span, FISH_MIDNIGHT), lures, (level, group) ->
			{
				final List<ColdFishing.Fish> fish = new ArrayList<>();
				for (org.l2jmobius.gameserver.model.fishing.Fish f : org.l2jmobius.gameserver.data.xml.FishData.getInstance().getFish(level, group, 1))
				{
					fish.add(new ColdFishing.Fish(f.getItemId(), f.getStartCombatTime(), f.getCombatDuration()));
				}
				return fish;
			}, _random);
			bot.setAdena(Math.max(0L, bot.getAdena() - (trip.casts() * lurePrice)));
			final List<DecisionLog.Event> events = new ArrayList<>();
			stowCatch(bot, trip.caught(), now, (life != null) ? life : _handoff.life(), events); // the hunting loot rule: bag limits, or the town stock / loot value when bot items are off
			bot.getDecisions().addTick(now, events);
			final int entered = _fishEntered.getOrDefault(bot.getId(), 0);
			final int enter = (int) Math.min(trip.catches(), Math.max(0, _fishChampionCatches - entered));
			for (int i = 0; i < enter; i++)
			{
				org.l2jmobius.gameserver.managers.FishingChampionshipManager.getInstance().newFishByName(bot.getName(), ColdFishing.LURE_ID);
			}
			_fishEntered.put(bot.getId(), entered + enter);
			walkBackFromFishing(bot, now);
			bot.getDecisions().add(now, null, "Fished " + trip.casts() + " casts and caught " + trip.catches() + " fish (" + DecisionLog.num(trip.casts() * lurePrice) + " adena of lures)");
			bot.setUpdatedAt(now);
			_dao.update(bot);
		}
	}


	/** @return whether the bot attacks in a party fight: healers and buffers do not, the Warcryer line does (BotParties.swings) */
	private static boolean swingsInParty(ColdBot bot)
	{
		final org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass playerClass = org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass.getPlayerClass(bot.getClassId());
		return BotParties.swings(bot.getClassId(), (playerClass != null) && org.l2jmobius.gameserver.managers.PhantomManager.roleForClass(playerClass).isSupport());
	}

	/**
	 * Once a tick on the resolver thread, after the head counts: every bot notes where it hunts and sees the crowd there, bots that hunt together
	 * (a party, a clan, one area) tell each other what they saw, and each area's head count goes into its busy-hour record. Cold and hot bots alike
	 * (a hot bot is in the same list); the memory is keyed by bot id, so a handoff either way loses nothing.
	 */
	private void crowdTick(long now)
	{
		final Map<String, Integer> occupancy = _tickOccupancy;
		if (occupancy == null)
		{
			return;
		}
		final Map<String, List<Long>> byZone = new HashMap<>();
		final Map<Long, List<Long>> byParty = new HashMap<>();
		final Map<Long, List<Long>> byClan = new HashMap<>();
		final Set<Long> alive = new HashSet<>();
		final Set<Long> seekers = new HashSet<>();
		final CrowdRules.Params params = _crowdParams;
		for (ColdBot bot : _bots)
		{
			alive.add(bot.getId());
			final String zone = bot.getZone();
			if (zone == null)
			{
				continue;
			}
			if (!ColdLife.isHunting(bot.getActivity()))
			{
				_crowd.leave(bot.getId()); // its stay and its share window start again when it hunts
				continue;
			}
			_crowd.arrive(bot.getId(), zone, now);
			final int headCount = occupancy.getOrDefault(zone, 1);
			_crowd.see(bot.getId(), zone, Math.max(0, headCount - 1), now);
			byZone.computeIfAbsent(zone, z -> new ArrayList<>()).add(bot.getId());
			if (bot.getParty() != 0L)
			{
				byParty.computeIfAbsent(bot.getParty(), p -> new ArrayList<>()).add(bot.getId());
			}
			if (bot.getClanId() != 0L)
			{
				byClan.computeIfAbsent(bot.getClanId(), c -> new ArrayList<>()).add(bot.getId());
			}
			// Share before fighting, decided here once a tick: a party first, then the shared yield.
			final ZoneCatalog.Zone area = _catalog.zone(zone);
			if (area == null)
			{
				continue;
			}
			final boolean inParty = bot.getParty() != 0L;
			final boolean pvpMinded = false; // shortcut: no bot is PvP-minded in this stack; feat/pvp-spot-disputes supplies it, and its dispute goes where the DISPUTE step is handled below
			final CrowdRules.Step step = CrowdRules.stepFor(params, headCount, ZoneChooser.capacityOf(area, _travelConfig.zoneCapacity()), inParty, _crowd.stayed(bot.getId(), zone, now), pvpMinded);
			if ((step == CrowdRules.Step.SEEK_PARTY) && !area.isStarter())
			{
				seekers.add(bot.getId()); // not in newbie grounds: a crowd there spills to the fields around instead of grouping up (FPC-487)
			}
			else if ((step == CrowdRules.Step.TAKE_SHARED) && !zone.equals(_shareNoted.put(bot.getId(), zone)))
			{
				bot.getDecisions().add(now, null, zone + " is crowded and no party took it, so it hunts on and shares the yield");
			}
			// else DISPUTE: the hook for feat/pvp-spot-disputes (a PvP-minded bot would contest the spot here); nothing in this stack does.
		}
		_crowd.retain(alive); // bots that left or were deleted
		_shareNoted.keySet().retainAll(alive);
		_seekers = seekers;
		for (List<Long> group : byZone.values())
		{
			_crowd.share(group);
		}
		for (List<Long> group : byParty.values())
		{
			_crowd.share(group);
		}
		for (List<Long> group : byClan.values())
		{
			_crowd.share(group);
		}
		// The busy hours are the wall clock's. Above speed 1 the sim's days no longer follow it, so nothing is recorded then.
		if (CrowdRules.useBusyHours(params.busyHours(), LivingClock.speed()))
		{
			final long wall = System.currentTimeMillis();
			for (ZoneCatalog.Zone zone : _catalog.zones())
			{
				_crowd.sample(zone.name(), occupancy.getOrDefault(zone.name(), 0), wall);
			}
		}
	}

	private volatile Set<Long> _seekers = Set.of(); // the bots that look for a party because their area is at its share (rebuilt each crowdTick)
	private final Map<Long, String> _shareNoted = new ConcurrentHashMap<>(); // bot id -> the area whose crowded-area decision was logged (pruned with the bots)

	/**
	 * Real parties of living bots, once a tick on the resolver thread: members that have a reason leave (an urgent errand
	 * took them away, a player's party, deaths, level drift or their rolled time), a party of one breaks up, then the bots
	 * that want a group are matched in their zones. Changed cold rows are saved; hot ones are saved by the handoff.
	 */
	private void partyTick(long now)
	{
		final BotParties.Params params = _realParties;
		final Map<Long, List<ColdBot>> parties = new HashMap<>();
		for (ColdBot bot : _bots)
		{
			if (bot.getParty() != 0L)
			{
				parties.computeIfAbsent(bot.getParty(), p -> new ArrayList<>()).add(bot);
				_nextParty = Math.max(_nextParty, bot.getParty() + 1L);
			}
		}
		final Set<ColdBot> changed = new HashSet<>();
		final Set<ColdBot> partnered = new HashSet<>(); // members whose party history grew (saved with the changed ones)
		for (List<ColdBot> members : parties.values())
		{
			members.sort(Comparator.comparingLong(ColdBot::getId));
			final String zone = members.stream().filter(m -> ColdLife.isHunting(m.getActivity())).map(ColdBot::getZone).filter(Objects::nonNull).findFirst().orElse(null);
			final int[] levels = members.stream().mapToInt(ColdBot::getLevel).toArray();
			for (ColdBot member : new ArrayList<>(members))
			{
				String reason = null;
				if (!params.enabled())
				{
					reason = "parties are off";
				}
				else if (_handoff.isPartied(member.getId()))
				{
					reason = "joined a player's party";
				}
				else if (holdsCursed(member))
				{
					reason = "it bears a cursed weapon"; // picked up while hot (stock kicks it from the game party) or left over
				}
				else if (!ColdLife.isHunting(member.getActivity()))
				{
					reason = "went off on its own errand (" + ((member.getGoal() == null) ? member.getActivity() : member.getGoal()) + ")";
				}
				else if ((zone == null) || !zone.equals(member.getZone()))
				{
					reason = "moved on to " + member.getZone();
				}
				else
				{
					reason = BotParties.leaveReason(now, member.getPartyLeaveAt(), member.getDeaths() - member.getPartyDeathsAtJoin(), levels, null, params);
				}
				if (reason != null)
				{
					member.setParty(0L, 0L);
					member.getDecisions().add(now, null, "Left its party: " + reason);
					members.remove(member);
					changed.add(member);
				}
			}
			final int cap = members.isEmpty() ? 0 : BotParties.maxSizeFor(members.stream().mapToInt(ColdBot::getLevel).min().getAsInt(), params);
			while (members.size() > Math.max(2, cap))
			{
				// A party bigger than a party at its level holds (one formed before FPC-486): its highest members go first.
				final ColdBot extra = members.stream().max(Comparator.comparingInt(ColdBot::getLevel).thenComparingLong(ColdBot::getId)).get();
				extra.setParty(0L, 0L);
				extra.getDecisions().add(now, null, "Left its party: it is bigger than a party at its level keeps (" + cap + ")");
				members.remove(extra);
				changed.add(extra);
			}
			if ((members.size() >= 2) && members.stream().noneMatch(LivingPopulationManager::swingsInParty))
			{
				// Healers and buffers alone kill nothing (ColdParty: they do not attack): they part and hunt on their own (FPC-441).
				for (ColdBot member : members)
				{
					member.setParty(0L, 0L);
					member.getDecisions().add(now, null, "Left its party: nobody in it attacks, so it hunts on alone");
					changed.add(member);
				}
				members.clear();
			}
			if (members.size() == 1)
			{
				final ColdBot last = members.get(0);
				last.setParty(0L, 0L);
				last.getDecisions().add(now, null, "Its party broke up: the others left, so it hunts on alone");
				members.clear();
				changed.add(last);
			}
		}
		final Map<String, Map<Long, Integer>> clansByZone = new HashMap<>();
		for (ColdBot bot : _bots)
		{
			if ((bot.getClanId() != 0L) && (bot.getZone() != null) && ColdLife.isHunting(bot.getActivity()))
			{
				clansByZone.computeIfAbsent(bot.getZone(), z -> new HashMap<>()).merge(bot.getClanId(), 1, Integer::sum);
			}
		}
		_clansByZone = clansByZone;
		if (params.enabled())
		{
			final List<BotParties.Member> candidates = new ArrayList<>();
			final Map<Long, ColdBot> byId = new HashMap<>();
			for (ColdBot bot : _bots)
			{
				final boolean free = !bot.isHotLock() && ColdLife.isHunting(bot.getActivity()) && !_handoff.isPartied(bot.getId()) && !_handoff.isHot(bot.getId()) && !holdsCursed(bot) && !avoidsOwnZone(bot, now); // a cursed weapon's bearer cannot group; a bot avoiding the zone it hunts in is leaving it, not grouping there
				// A party with a live member takes cold joiners too: they are pulled hot beside it (HotColdHandoff step 4). Not a player's party: its recruiting is the player's.
				// HotPartyPulls off: a party with a live member stays closed to cold bots, as before.
				final boolean open = (bot.getParty() == 0L) || parties.getOrDefault(bot.getParty(), List.of()).stream().noneMatch(m -> _hotPartyPulls ? _handoff.isPartied(m.getId()) : (m.isHotLock() || _handoff.isHot(m.getId())));
				if (open)
				{
					candidates.add(new BotParties.Member(bot.getId(), bot.getLevel(), ColdLife.isHunting(bot.getActivity()) ? ground(bot.getZone()) : null, bot.getParty(), ZoneCombat.isHealer(bot.getClassId()), bot.wantsParty() || _seekers.contains(bot.getId()), free, bot.getClanId(), swingsInParty(bot)));
					byId.put(bot.getId(), bot);
				}
			}
			final Set<Long> hotParties = new HashSet<>();
			for (Map.Entry<Long, List<ColdBot>> party : parties.entrySet())
			{
				if (_hotPartyPulls && party.getValue().stream().anyMatch(m -> m.isHotLock() || _handoff.isHot(m.getId())))
				{
					hotParties.add(party.getKey());
				}
			}
			final int room = _handoff.liveRoom();
			final List<BotParties.Join> joins = BotParties.form(candidates, () -> _nextParty++, params, hotParties, id -> (room > 0) && _handoff.canGoHot(byId.get(id), now));
			for (BotParties.Join join : BotParties.capHotJoins(joins, hotParties, Math.min(BotParties.HOT_PULLS_PER_PASS, room)))
			{
				final ColdBot bot = byId.get(join.id());
				if (hotParties.contains(join.party()))
				{
					_handoff.markPulled(bot.getId(), now);
					bot.getDecisions().add(now, null, "Called to a live party in " + bot.getZone() + ": a seat is open there");
					LOGGER.info("LivingPopulation: " + bot.getName() + " (" + bot.getLevel() + ") is called to live party " + join.party() + " in " + bot.getZone());
				}
				bot.setParty(join.party(), now + BotParties.rollStay(params, _random));
				final List<ColdBot> party = parties.computeIfAbsent(join.party(), p -> new ArrayList<>());
				for (ColdBot mate : party)
				{
					if (mate.getParty() == join.party())
					{
						bot.getPartners().record(mate.getId(), now); // each pair counts once: the later of the two records both sides
						mate.getPartners().record(bot.getId(), now);
						partnered.add(mate);
					}
				}
				party.add(bot);
				changed.add(bot);
			}
			for (ColdBot bot : changed)
			{
				if (bot.getParty() != 0L)
				{
					final List<ColdBot> members = parties.get(bot.getParty());
					final String others = members.stream().filter(m -> m != bot).map(m -> m.getName() + " (" + m.getLevel() + ")").collect(Collectors.joining(", "));
					bot.getDecisions().add(now, null, "Joined a party in " + bot.getZone() + " with " + others + ". Shares exp and loot by party rules and stays about " + Math.max(1L, Math.round((bot.getPartyLeaveAt() - now) / 60_000.0)) + " minutes");
				}
			}
		}
		// A live bot that wants a group cannot join a cold party, so it whispers a real player next to it first, and invites on a yes.
		for (ColdBot bot : _bots)
		{
			if ((bot.getParty() == 0L) && _handoff.isHot(bot.getId()) && !_handoff.isPartied(bot.getId()) && !ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName()) && (_inviteRollAt.getOrDefault(bot.getId(), 0L) <= now) && !avoidsOwnZone(bot, now) && (bot.wantsParty() || (_seekers.contains(bot.getId()) && _crowd.claimInvite(bot.getId()))))
			{
				_inviteRollAt.put(bot.getId(), now + INVITE_WINDOW_MS);
				ThreadPool.execute(() -> offerPartyToNearbyPlayer(bot));
			}
		}
		final Map<Long, List<ColdBot>> live = new HashMap<>();
		for (Map.Entry<Long, List<ColdBot>> party : parties.entrySet())
		{
			final List<ColdBot> members = party.getValue().stream().filter(m -> m.getParty() == party.getKey()).sorted(Comparator.comparingLong(ColdBot::getId)).toList();
			if (members.size() >= 2)
			{
				live.put(party.getKey(), members);
			}
		}
		_partyMembers = live;
		_handoff.setParties(live);
		try
		{
			OfflineRecommends.pass(_bots, _handoff); // cold bots recommend cold party partners with the server's own counts
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: cold recommendations failed: " + e.getMessage(), e);
		}
		changed.addAll(partnered);
		for (ColdBot bot : changed)
		{
			if (!bot.isHotLock() && !_handoff.isHot(bot.getId()))
			{
				bot.setUpdatedAt(now);
				_dao.update(bot);
			}
		}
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
		final double rate = unsownRate(combat, bot, level, flat, huntedMs, economyParams, occupancy);
		return rate * ColdLife.manorTimeShare(bot, rate, huntedMs / 60_000.0); // the seconds its sowing and harvesting take (1 without manor work)
	}

	private double unsownRate(ZoneCombat combat, ColdBot bot, int level, double flat, long huntedMs, ColdEconomy.Params economyParams, Map<String, Integer> occupancy)
	{
		final double full = killsPerMinuteOf(combat, bot, level, flat, 1.0, huntedMs);
		if (!combat.knows(bot.getZone()))
		{
			return ammoRate(bot, full, huntedMs, (economyParams == null) ? 1.0 : shotsPerKillOf(combat, bot, level, economyParams));
		}
		final double shots = shotFractionOf(bot, level, full, huntedMs, economyParams);
		double rate = (shots >= 1.0) ? full : killsPerMinuteOf(combat, bot, level, flat, shots, huntedMs);
		if (_respawnLimit && (occupancy != null))
		{
			// The zone only supplies so many monsters a minute, and its bots share them.
			rate = Math.min(rate, combat.respawnCap(bot.getZone(), occupancy.getOrDefault(bot.getZone(), 1), _respawnShare));
		}
		return ammoRate(bot, rate, huntedMs, (economyParams == null) ? 1.0 : shotsPerKillOf(combat, bot, level, economyParams));
	}

	private double ammoRate(ColdBot bot, double rate, long huntedMs, double attacksPerKill)
	{
		return (!_travel || !_config.economyEnabled()) ? rate : ColdLife.arrowRate(bot, ColdLife.arrowFor(bot, _gear, _config.gearTierLevelStep()), rate, huntedMs, attacksPerKill);
	}

	/** @return the shots a kill takes this bot: its hits per kill in the zone model, or the flat setting (mystics have their own) when that is off or the zone unknown */
	private double shotsPerKillOf(ZoneCombat combat, ColdBot bot, int level, ColdEconomy.Params economyParams)
	{
		if ((combat != null) && combat.shotModel() && combat.knows(bot.getZone()))
		{
			double skills = 1.0;
			if (_travelConfig.skillTraining() && (bot.getSkills() != null))
			{
				skills = ZoneCombat.skillFraction(skillTree(bot.getClassId()), SkillPlanner.decode(bot.getSkills()), level);
			}
			final double perKill = combat.shotsPerKill(bot.getZone(), bot.getClassId(), level, ColdLife.statsOf(bot, _gear, combat), skills, usesBlessed(bot));
			if (perKill > 0.0)
			{
				return perKill;
			}
		}
		return LivingSupplies.isMystic(bot.getClassId()) ? _travelConfig.spiritshotsPerKill() : economyParams.soulshotsPerKill();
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
		if ((bot.getPartyDeathsPerHour() >= 0.0) && (bot.getPartyPotionShare() <= 0.0))
		{
			bot.setPotionRate(0.0);
			bot.setPotionUse(0.0);
			return 0.0;
		}
		final double ceiling = potionCeilingOf(bot);
		if (ceiling <= 0.0)
		{
			return 0.0;
		}
		double skills = 1.0;
		if (_travelConfig.skillTraining() && (bot.getSkills() != null))
		{
			skills = ZoneCombat.skillFraction(skillTree(bot.getClassId()), SkillPlanner.decode(bot.getSkills()), level);
		}
		final double chosen = ColdLife.weighedPotions(combat, bot, bot.getZone(), level, ColdLife.statsOf(bot, _gear, combat), skills, usesBlessed(bot), ceiling, capToZone(combat, bot, Double.POSITIVE_INFINITY, _tickOccupancy)); // no potions for kills the zone's respawns cannot give
		bot.setPotionUse(chosen);
		bot.setPotionRate(chosen); // the stock it carries follows it
		return chosen;
	}

	/** @return the most potions an hour this bot drinks: what it can afford from what it earns, or the flat habit before it has earned */
	private double potionCeilingOf(ColdBot bot)
	{
		return ColdLife.potionCeiling(bot, _travelConfig.potionsPerHour() * LivingSupplies.potionUseFactor(bot.getClassId()));
	}

	private double killsPerMinuteOf(ZoneCombat combat, ColdBot bot, int level, double flat, double shotFraction, long huntedMs)
	{
		if (!combat.knows(bot.getZone()))
		{
			return flat;
		}
		final ZoneCombat.Stats stats = ColdLife.statsOf(bot, _gear, combat);
		double skills = 1.0;
		if (_travelConfig.skillTraining() && (bot.getSkills() != null))
		{
			skills = ZoneCombat.skillFraction(skillTree(bot.getClassId()), SkillPlanner.decode(bot.getSkills()), level);
		}
		return combat.killsPerMinute(bot.getZone(), bot.getClassId(), level, stats, skills, shotFraction, usesBlessed(bot), potionUseOf(combat, bot, level) * potionFractionOf(combat, bot, level, huntedMs));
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
		if ((economyParams == null) || (level < economyParams.soulshotMilestoneLevel()))
		{
			return 1.0;
		}
		final double perKill = shotsPerKillOf(_combat, bot, level, economyParams);
		final double perMinute = fullKillsPerMinute * Math.max(0.0, perKill);
		final double minutes = huntedMs / 60_000.0;
		if (perMinute <= 0.0)
		{
			return 1.0;
		}
		if (minutes <= 0.0)
		{
			return (bot.getSoulshots() > 0) ? 1.0 : 0.0;
		}
		return Math.max(0.0, Math.min(1.0, (bot.getSoulshots() / perMinute) / minutes));
	}

	/** Bots in or heading to each zone, counted once per resolver tick for zone capacity. */
	private Map<String, Integer> zoneOccupancy()
	{
		// Concurrent: a bot that picks a zone updates it at once (ColdLife), on this thread or, for a hot bot, the game's.
		final Map<String, Integer> counts = new ConcurrentHashMap<>();
		for (ColdBot bot : _bots)
		{
			if (bot.getZone() != null)
			{
				counts.merge(bot.getZone(), 1, Integer::sum);
			}
		}
		return counts;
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
		final ZoneCatalog.Zone zone = (zoneName == null) ? null : _catalog.zone(zoneName);
		if ((zone == null) || zone.monsters().isEmpty())
		{
			return null;
		}
		final boolean gear = _gear != null;
		final String key = zone.name() + '|' + level + '|' + spoiler + '|' + gear;
		final DropYield.Yield cached = _zoneYields.get(key);
		if (cached != null)
		{
			return cached;
		}
		final DropYield.Rates rates = dropRates();
		// With gear kept per slot, weapon and armor drops are rolled one by one (see zoneGear), so they are left out here.
		final DropYield.Items items = dropItems(gear ? _gear : null);
		final List<DropYield.Yield> yields = new ArrayList<>();
		final List<Integer> weights = new ArrayList<>();
		for (ZoneCatalog.Monster monster : zone.monsters())
		{
			final NpcTemplate template = NpcData.getInstance().getTemplate(monster.npcId());
			if (template == null)
			{
				continue;
			}
			final List<DropYield.Drop> drops = deathDrops(template);
			final List<DropYield.Drop> spoils = spoiler ? spoilDrops(template) : List.of();
			yields.add(DropYield.perKill(drops, spoils, spoiler, template.getLevel(), level, rates, items));
			weights.add(monster.count());
		}
		final DropYield.Yield yield = yields.isEmpty() ? null : DropYield.average(yields, weights);
		if (yield != null)
		{
			_zoneYields.put(key, yield);
		}
		return yield;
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
		final ZoneCatalog.Zone zone = (zoneName == null) ? null : _catalog.zone(zoneName);
		if ((zone == null) || zone.monsters().isEmpty())
		{
			return Map.of();
		}
		return _zoneItems.computeIfAbsent(zone.name() + '|' + level + '|' + spoiler, key ->
		{
			final DropYield.Rates rates = dropRates();
			final DropYield.Items items = dropItems(_gear); // weapons and armor are rolled as gear, not stocked
			final Map<Integer, Double> weighted = new HashMap<>();
			double total = 0;
			for (ZoneCatalog.Monster monster : zone.monsters())
			{
				final NpcTemplate template = NpcData.getInstance().getTemplate(monster.npcId());
				if (template == null)
				{
					continue;
				}
				final int weight = Math.max(0, monster.count());
				total += weight;
				for (Map.Entry<Integer, Double> entry : DropYield.counts(deathDrops(template), spoiler ? spoilDrops(template) : List.of(), spoiler, template.getLevel(), level, rates, items).entrySet())
				{
					weighted.merge(entry.getKey(), entry.getValue() * weight, Double::sum);
				}
			}
			final Map<Integer, Double> perKill = new HashMap<>();
			if (total > 0)
			{
				for (Map.Entry<Integer, Double> entry : weighted.entrySet())
				{
					perKill.put(entry.getKey(), entry.getValue() / total);
				}
			}
			return perKill;
		});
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
		final GearCatalog gear = _gear;
		final ZoneCatalog.Zone zone = (zoneName == null) ? null : _catalog.zone(zoneName);
		if ((gear == null) || (zone == null) || zone.monsters().isEmpty())
		{
			return Map.of();
		}
		return _zoneGear.computeIfAbsent(zone.name() + '|' + level + '|' + spoiler, key ->
		{
			final DropYield.Rates rates = dropRates();
			final DropYield.Items items = dropItems(null);
			final Map<Integer, Double> weighted = new HashMap<>();
			double total = 0;
			for (ZoneCatalog.Monster monster : zone.monsters())
			{
				final NpcTemplate template = NpcData.getInstance().getTemplate(monster.npcId());
				if (template == null)
				{
					continue;
				}
				final int weight = Math.max(0, monster.count());
				total += weight;
				for (Map.Entry<Integer, Double> entry : DropYield.chances(deathDrops(template), spoiler ? spoilDrops(template) : List.of(), spoiler, template.getLevel(), level, rates, items).entrySet())
				{
					if (gear.piece(entry.getKey()) != null)
					{
						weighted.merge(entry.getKey(), entry.getValue() * weight, Double::sum);
					}
				}
			}
			final Map<Integer, Double> chances = new HashMap<>();
			if (total > 0)
			{
				for (Map.Entry<Integer, Double> entry : weighted.entrySet())
				{
					chances.put(entry.getKey(), entry.getValue() / total);
				}
			}
			return Map.copyOf(chances);
		});
	}

	/** A monster's death drop list, each entry with its group's chance (100 for an ungrouped entry). */
	private static List<DropYield.Drop> deathDrops(NpcTemplate template)
	{
		final List<DropYield.Drop> drops = new ArrayList<>();
		if (template.getDropGroups() != null)
		{
			for (DropGroupHolder group : template.getDropGroups())
			{
				for (DropHolder drop : group.getDropList())
				{
					if (drop.isDisplayOnly())
					{
						continue; // a module's listed entry: the stock roll never drops it
					}
					drops.add(new DropYield.Drop(drop.getItemId(), group.getChance(), drop.getChance(), drop.getMin(), drop.getMax()));
				}
			}
		}
		if (template.getDropList() != null)
		{
			for (DropHolder drop : template.getDropList())
			{
				if (drop.isDisplayOnly())
				{
					continue;
				}
				drops.add(new DropYield.Drop(drop.getItemId(), 100, drop.getChance(), drop.getMin(), drop.getMax()));
			}
		}
		return drops;
	}

	/** A monster's spoil list. */
	private static List<DropYield.Drop> spoilDrops(NpcTemplate template)
	{
		final List<DropYield.Drop> spoils = new ArrayList<>();
		if (template.getSpoilList() != null)
		{
			for (DropHolder drop : template.getSpoilList())
			{
				if (drop.isDisplayOnly())
				{
					continue;
				}
				spoils.add(new DropYield.Drop(drop.getItemId(), 100, drop.getChance(), drop.getMin(), drop.getMax()));
			}
		}
		return spoils;
	}

	/**
	 * Gives a bot from before gear was kept per slot the gear it had: the starter gear of its class at gear tier 0, else
	 * a full set of the grade its tier reached. Runs once per bot, on the resolver thread.
	 */
	private void convertGear(ColdBot bot, List<DecisionLog.Event> events)
	{
		final GearCatalog gear = _gear;
		final int step = _config.gearTierLevelStep();
		final int tier = bot.getGearTier();
		final Map<LivingGear.Slot, Integer> set;
		final String what;
		if ((tier <= 0) || (step <= 0))
		{
			set = gear.starter(bot.getClassId());
			what = "its starter gear";
		}
		else
		{
			final int grade = LivingSupplies.gradeFor(Math.min(bot.getLevel(), tier * step));
			final LivingGear.Fit fit = ColdLife.classFit(gear, bot.getClassId(), bot.getId(), bot.getLevel()); // its own fit (a tank's sword or blunt roll, a dual-sword line)
			set = new java.util.EnumMap<>(gear.kit(fit, grade, ColdLife.wearerOf(bot, fit)));
			if (set.isEmpty())
			{
				return; // the item data is not ready yet: try again next time
			}
			// From level 40 a bot wears the shadow copy of a C or B weapon (main's shadow weapon rule), so a converted row does too.
			final Integer weapon = set.get(LivingGear.Slot.WEAPON);
			final LivingGear.Piece piece = (weapon == null) ? null : gear.piece(weapon);
			if ((piece != null) && !piece.shadow() && (bot.getLevel() >= LivingGear.SHADOW_FROM_LEVEL) && ((piece.grade() == 2) || (piece.grade() == 3)))
			{
				final int shadow = gear.shadowCopy(weapon);
				if (shadow > 0)
				{
					set.put(LivingGear.Slot.WEAPON, shadow);
				}
				// shortcut: a weapon no merchant sells a shadow copy of stays normal; upgrade by picking the best shadow weapon of the grade instead
			}
			what = "a full " + LivingGear.gradeName(grade) + " set for its gear tier " + tier;
		}
		ColdLife.setGear(bot, set, gear);
		events.add(new DecisionLog.Event(null, "Now keeps its gear piece by piece. Wears " + what + ": " + gearNames(set)));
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
				if ((!learn.isLearnedByNpc() && !learn.isAutoGet()) || learn.isLearnedByFS())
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
		final String key = (zoneName == null) ? "" : zoneName;
		final Double cached = _spRatios.get(key);
		if (cached != null)
		{
			return cached;
		}
		final List<ZoneCatalog.Monster> monsters = new ArrayList<>();
		final ZoneCatalog.Zone zone = (zoneName == null) ? null : _catalog.zone(zoneName);
		if ((zone != null) && !zone.monsters().isEmpty())
		{
			monsters.addAll(zone.monsters());
		}
		else
		{
			for (ZoneCatalog.Zone any : _catalog.zones())
			{
				monsters.addAll(any.monsters());
			}
		}
		double sp = 0;
		double exp = 0;
		for (ZoneCatalog.Monster monster : monsters)
		{
			final NpcTemplate template = NpcData.getInstance().getTemplate(monster.npcId());
			if (template != null)
			{
				sp += template.getSP() * monster.count();
				exp += template.getExp() * monster.count();
			}
		}
		final double ratio = (exp <= 0) ? 0.0 : ((sp / exp) * (Math.max(0.0, RatesConfig.RATE_SP) / Math.max(0.01, RatesConfig.RATE_XP)));
		_spRatios.put(key, ratio);
		return ratio;
	}

	/** The server's drop rates and rules from Rates.ini, as the cold income reads them. */
	private static DropYield.Rates dropRates()
	{
		return new DropYield.Rates(RatesConfig.RATE_DEATH_DROP_CHANCE_MULTIPLIER, RatesConfig.RATE_DEATH_DROP_AMOUNT_MULTIPLIER, RatesConfig.RATE_SPOIL_DROP_CHANCE_MULTIPLIER, RatesConfig.RATE_SPOIL_DROP_AMOUNT_MULTIPLIER, (RatesConfig.RATE_DROP_CHANCE_BY_ID == null) ? Map.of() : RatesConfig.RATE_DROP_CHANCE_BY_ID, (RatesConfig.RATE_DROP_AMOUNT_BY_ID == null) ? Map.of() : RatesConfig.RATE_DROP_AMOUNT_BY_ID, RatesConfig.DROP_MAX_OCCURRENCES_NORMAL, new DropYield.Gap(RatesConfig.DROP_ADENA_MIN_LEVEL_DIFFERENCE, RatesConfig.DROP_ADENA_MAX_LEVEL_DIFFERENCE, RatesConfig.DROP_ADENA_MIN_LEVEL_GAP_CHANCE), new DropYield.Gap(RatesConfig.DROP_ITEM_MIN_LEVEL_DIFFERENCE, RatesConfig.DROP_ITEM_MAX_LEVEL_DIFFERENCE, RatesConfig.DROP_ITEM_MIN_LEVEL_GAP_CHANCE));
	}

	/** The server's drop rates for raid and grand bosses: their own chance multiplier and drop cap per kill. */
	private static DropYield.Rates raidDropRates()
	{
		final DropYield.Rates rates = dropRates();
		return new DropYield.Rates(RatesConfig.RATE_RAID_DROP_CHANCE_MULTIPLIER, RatesConfig.RATE_RAID_DROP_AMOUNT_MULTIPLIER, rates.spoilChance(), rates.spoilAmount(), rates.chanceById(), rates.amountById(), RatesConfig.DROP_MAX_OCCURRENCES_RAIDBOSS, rates.adenaGap(), rates.itemGap());
	}

	/**
	 * Shop prices as a player gets them: half the item's reference price, nothing for quest or unsellable items.
	 * @param gear when set, weapons and armor are worth nothing here (they are rolled one by one instead)
	 */
	private static DropYield.Items dropItems(GearCatalog gear)
	{
		return new DropYield.Items()
		{
			@Override
			public long sellPrice(int itemId)
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				if ((item == null) || item.isQuestItem() || !item.isSellable() || ((gear != null) && (gear.piece(itemId) != null)))
				{
					return 0L;
				}
				return Math.max(0L, item.getReferencePrice() / 2L);
			}

			@Override
			public boolean herb(int itemId)
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				return (item != null) && item.hasExImmediateEffect();
			}

			@Override
			public boolean carried(int itemId)
			{
				// A real drop no shop pays for (Blood Mark and the like) is still kept in the bag; quest items, herbs and gear are not.
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				return (item != null) && !item.isQuestItem() && !item.hasExImmediateEffect() && ((gear == null) || (gear.piece(itemId) == null));
			}

			@Override
			public boolean neverDrops(int itemId)
			{
				return DropRules.excluded(itemId);
			}

			@Override
			public boolean single(int itemId)
			{
				final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
				return RatesConfig.DROP_AMOUNT_STACKABLE_ONLY && (item != null) && !item.isStackable();
			}
		};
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
		if (_closing)
		{
			return;
		}
		try
		{
			_handoff.moveTick();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: move tick failed: " + e.getMessage(), e);
		}
	}

	private void safeHandoffTick()
	{
		if (_closing)
		{
			return;
		}
		if (LivingClock.speed() > 1)
		{
			return; // a faster clock is for the cold simulation only: no bot goes hot (or is moved by the hot tick) meanwhile
		}
		try
		{
			final List<ColdBot> bots = new ArrayList<>(_bots);
			bots.removeIf(bot -> _removals.contains(bot.getId()) && !_handoff.isHot(bot.getId())); // never bring one back
			_handoff.tick(bots, LivingClock.now());
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: handoff tick failed: " + e.getMessage(), e);
		}
	}

	/** How often the pass over the live bots looks at their parties and puts its listeners on new characters (FPC-407). */
	private static final long RELATION_TICK_MS = 10_000L;
	/** Hits from one player closer together than this are one fight (one attack remembered). */
	private static final long FIGHT_GAP_MS = 120_000L;
	private final Map<String, Long> _partyTogether = new ConcurrentHashMap<>(); // "botId:charId" -> since when the bot and the player share a party
	private final Map<Long, Player> _relationWatched = new ConcurrentHashMap<>(); // bot id -> the live character carrying the fight listeners
	private final Map<String, Long> _fightAt = new ConcurrentHashMap<>(); // "botId:charId" -> the last hit, to group hits into one fight

	/** @return whether this is a real player at a game client (not a bot of any kind) */
	private static boolean isHuman(Player player)
	{
		return (player != null) && player.isOnline() && (player.getClient() != null) && !player.isBuddyBot();
	}

	/** A whisper exchange with a living bot (FakePlayerChatManager.LivingWhisperLog): the bot remembers the player and the lines. */
	private void rememberWhisper(Player player, String botName, String playerLine, String botLine)
	{
		if (!isHuman(player))
		{
			return;
		}
		final ColdBot bot = botNamed(botName);
		if (bot != null)
		{
			bot.getRelationships().whisper(player.getObjectId(), player.getName(), playerLine, botLine, System.currentTimeMillis());
		}
	}

	private volatile boolean _memoryPromptFull; // LivingMemoryPrompt = Full: every fact and all saved lines go to the brain

	/** @param full whether living whispers send the brain every fact and all saved lines (cloud models) instead of one fact and the last few (module.ini LivingMemoryPrompt) */
	public void setMemoryPrompt(boolean full)
	{
		_memoryPromptFull = full;
	}

	/**
	 * What a living bot brings to a whisper with a real player (FPC-413): its mood, style and memory for the brain, a fixed
	 * line for a big moment it has not talked about yet, and a line in its mood for when the brain gives nothing.
	 */
	private FakePlayerChatManager.LivingTalk livingTalk(Player player, String botName, boolean allowOpener)
	{
		if (!isHuman(player))
		{
			return null;
		}
		final ColdBot bot = botNamed(botName);
		if (bot == null)
		{
			return null;
		}
		final long now = System.currentTimeMillis();
		final Relationships.Memory memory = bot.getRelationships().memory(player.getObjectId(), now);
		final BotTraits traits = bot.getTraits();
		final java.util.Random dice = java.util.concurrent.ThreadLocalRandom.current();
		final LivingLines lines = LivingLines.get();
		final String opener = allowOpener ? LivingVoice.momentLine(memory, traits, dice, lines, player.getName(), now) : null;
		final String profile = lines.profile(bot.getId(), traits, bot.getClassId());
		String json = LivingVoice.toJson(memory, traits, now, _memoryPromptFull, opener, profile);
		final LivingClans clans = _clans;
		final int clanId = (int) bot.getClanId();
		if ((clans != null) && (clanId > 0) && clans.isLivingClan(clanId))
		{
			// What the bot's clan thinks of the player (Phase 6): a grudge, or lies it told about the clan, make the bot colder.
			final ClanGrudges.Settings rules = ClanGrudges.settings();
			final String feeling = ClanGrudges.feeling(clans.book().grudges().towardPlayer(clanId, player.getObjectId(), rules.temper(clans.stance(clanId)), now));
			final boolean liar = clans.book().grudges().lies(clanId, player.getObjectId(), now, (long) (rules.lieDays() * ClanGrudges.DAY_MS)) >= rules.liarAt();
			final Clan clan = ClanTable.getInstance().getClan(clanId);
			if ((clan != null) && (liar || !feeling.isEmpty()) && json.endsWith("}"))
			{
				json = json.substring(0, json.length() - 1) + ",\"ownClan\":" + Relationships.quote(clan.getName()) + (feeling.isEmpty() ? "" : ",\"feel\":" + Relationships.quote(feeling)) + (liar ? ",\"liar\":true" : "") + "}";
			}
		}
		return new FakePlayerChatManager.LivingTalk(json, opener, LivingVoice.fallback(LivingVoice.mood(memory), traits, dice, lines, player.getName(), now));
	}

	private void safeRelationTick()
	{
		if (_closing)
		{
			return;
		}
		try
		{
			relationTick();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: relationship pass failed: " + e.getMessage(), e);
		}
	}

	/**
	 * The pass over the live bots (FPC-407): a bot that shares a party with a real player remembers the party once when it
	 * starts and the time together when it ends (the one place either is recorded, so a bot going hot again cannot count a
	 * party twice); a new live character gets the listeners that remember who hits and kills it.
	 */
	private void relationTick()
	{
		final long now = System.currentTimeMillis();
		final Map<Long, Player> live = PhantomManager.getInstance().livingPopulationPhantoms();
		final Set<String> together = new HashSet<>();
		for (Map.Entry<Long, Player> entry : live.entrySet())
		{
			final long botId = entry.getKey();
			final Player character = entry.getValue();
			if (_relationWatched.get(botId) != character)
			{
				watchFights(botId, character);
			}
			final org.l2jmobius.gameserver.model.groups.Party party = character.getParty();
			if (party == null)
			{
				continue;
			}
			for (Player member : party.getMembers())
			{
				if (!isHuman(member))
				{
					continue;
				}
				final String key = botId + ":" + member.getObjectId();
				together.add(key);
				if (_partyTogether.putIfAbsent(key, now) == null)
				{
					final ColdBot bot = botById(botId);
					if (bot != null)
					{
						bot.getRelationships().partyStarted(member.getObjectId(), member.getName(), now);
						LivingClans.playerDeed((int) bot.getClanId(), member.getObjectId(), member.getClanId(), ClanGrudges.Hit.PARTIED, ClanGrudges.Deed.PARTIED);
					}
				}
			}
		}
		for (Map.Entry<String, Long> entry : new ArrayList<>(_partyTogether.entrySet()))
		{
			if (!together.contains(entry.getKey()) && _partyTogether.remove(entry.getKey(), entry.getValue()))
			{
				endPartyMemory(entry.getKey(), entry.getValue(), now);
			}
		}
		_relationWatched.keySet().removeIf(id -> !live.containsKey(id)); // gone cold: its character is gone
		_fightAt.values().removeIf(at -> (now - at) > FIGHT_GAP_MS);
	}

	/** Every party a bot shares with a real player ends now (the server stops): the time together is remembered. */
	private void endPartyMemories(long now)
	{
		for (Map.Entry<String, Long> entry : new ArrayList<>(_partyTogether.entrySet()))
		{
			if (_partyTogether.remove(entry.getKey(), entry.getValue()))
			{
				endPartyMemory(entry.getKey(), entry.getValue(), now);
			}
		}
	}

	private void endPartyMemory(String key, long since, long now)
	{
		final int colon = key.indexOf(':');
		final ColdBot bot = botById(Long.parseLong(key.substring(0, colon)));
		if (bot != null)
		{
			bot.getRelationships().partyEnded(Long.parseLong(key.substring(colon + 1)), null, now - since, now);
		}
	}

	/** Puts the listeners that remember who hits and kills a live bot on its character (once per character). */
	private void watchFights(long botId, Player character)
	{
		final boolean has = character.getListeners(EventType.ON_CREATURE_DAMAGE_RECEIVED).stream().anyMatch(listener -> listener.getOwner() == this);
		if (!has)
		{
			character.addListener(new ConsumerEventListener(character, EventType.ON_CREATURE_DAMAGE_RECEIVED, (OnCreatureDamageReceived event) -> onBotHit(botId, character, event.getAttacker()), this));
			character.addListener(new ConsumerEventListener(character, EventType.ON_CREATURE_DEATH, (OnCreatureDeath event) -> onBotKilled(botId, character, event.getAttacker()), this));
		}
		_relationWatched.put(botId, character);
	}

	/**
	 * @param character the live bot
	 * @param attacker who hurt it
	 * @param startedFight whether this player already started a fight with it moments ago (then the bot fighting back,
	 *            flagged, does not clear the player)
	 * @return the real player behind the attack (the player itself, or the owner of its pet or summon: Summon.asPlayer is its owner), or null when it is
	 *         no player's doing to hold against them: a monster, a bot, a duel or the Olympiad, a party member, or the bot
	 *         started it (it was flagged or a player killer)
	 */
	private static Player blamed(Player character, org.l2jmobius.gameserver.model.actor.Creature attacker, boolean startedFight)
	{
		final Player player = (attacker == null) ? null : attacker.asPlayer();
		if (!isHuman(player) || (player == character) || player.isInOlympiadMode() || player.isInDuel() || character.isInDuel())
		{
			return null;
		}
		if ((character.getParty() != null) && (character.getParty() == player.getParty()))
		{
			return null;
		}
		if (!startedFight && ((character.getPvpFlag() != 0) || (character.getKarma() > 0)))
		{
			return null; // it was fighting players itself, or is a player killer: fair game
		}
		return player;
	}

	private void onBotHit(long botId, Player character, org.l2jmobius.gameserver.model.actor.Creature attacker)
	{
		final Player acting = (attacker == null) ? null : attacker.asPlayer();
		final long now = System.currentTimeMillis();
		final Long started = (acting == null) ? null : _fightAt.get(botId + ":" + acting.getObjectId());
		final Player player = blamed(character, attacker, (started != null) && ((now - started) <= FIGHT_GAP_MS));
		if (player == null)
		{
			return;
		}
		final Long last = _fightAt.put(botId + ":" + player.getObjectId(), now);
		if ((last == null) || ((now - last) > FIGHT_GAP_MS))
		{
			final ColdBot bot = botById(botId);
			if (bot != null)
			{
				bot.getRelationships().attacked(player.getObjectId(), player.getName(), now);
				LivingClans.playerDeed((int) bot.getClanId(), player.getObjectId(), player.getClanId(), ClanGrudges.Hit.MEMBER_ATTACKED, ClanGrudges.Deed.ATTACKED_BY_PLAYER);
			}
		}
	}

	private void onBotKilled(long botId, Player character, org.l2jmobius.gameserver.model.actor.Creature killer)
	{
		final Player acting = (killer == null) ? null : killer.asPlayer();
		final long now = System.currentTimeMillis();
		final Long started = (acting == null) ? null : _fightAt.get(botId + ":" + acting.getObjectId());
		final Player player = blamed(character, killer, (started != null) && ((now - started) <= FIGHT_GAP_MS));
		if (player == null)
		{
			return;
		}
		final ColdBot bot = botById(botId);
		if (bot != null)
		{
			bot.getRelationships().killed(player.getObjectId(), player.getName(), now);
			LivingClans.playerDeed((int) bot.getClanId(), player.getObjectId(), player.getClanId(), ClanGrudges.Hit.MEMBER_KILLED, ClanGrudges.Deed.KILLED_BY_PLAYER);
		}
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
		try
		{
			final long botId = PhantomManager.getInstance().livingBotIdOf(character);
			if ((botId <= 0) || !character.isReviveRequested() || character.isRevivingPet())
			{
				return;
			}
			character.reviveAnswer(1);
			if (character.isDead() || !isHuman(reviver) || (reviver == character))
			{
				return;
			}
			final ColdBot bot = botById(botId);
			if (bot != null)
			{
				bot.getRelationships().resurrected(reviver.getObjectId(), reviver.getName(), System.currentTimeMillis());
				LivingClans.playerDeed((int) bot.getClanId(), reviver.getObjectId(), reviver.getClanId(), ClanGrudges.Hit.RAISED, ClanGrudges.Deed.RAISED_BY_PLAYER);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: resurrection answer failed: " + e.getMessage(), e);
		}
	}

	private void safeShoutTick()
	{
		if (_closing)
		{
			return;
		}
		try
		{
			shoutTick();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: shout pass failed: " + e.getMessage(), e);
		}
	}

	/** One bot fitting its shout in the world chat budget for a living bot shout. */
	private record ShoutCandidate(ColdBot bot, Player live, LivingShouts.Facts facts, LivingShouts.Shout shout)
	{
	}

	/**
	 * One shout pass (FPC-406): every living bot is looked at, what is no longer news is settled without a shout, and the most
	 * important shout any bot could give (a raid kill first, a looking-for-party line last) goes out server wide, if the world
	 * public chat budget (FakePlayerMaxPublicChatsPerMinute, shared with the town fakes) has room. Nothing is said while no real
	 * player is online. Runs on the simulation thread.
	 */
	private void shoutTick()
	{
		final LivingShouts.Settings settings = _shoutSettings;
		if (!settings.enabled() || (humanPlayerLevels().length == 0))
		{
			_presence.clear(); // nobody saw them: no goodbye for a bot that logged off while no player was on
			return;
		}
		final long now = System.currentTimeMillis();
		final long sim = LivingClock.now();
		final LivingClans clans = _clans;
		final List<ShoutCandidate> candidates = new ArrayList<>();
		final Map<Long, Player> hot = PhantomManager.getInstance().livingPopulationPhantoms(); // a new map each call: once per pass
		presenceTick(hot, now, sim);
		gossipTick(hot, now, sim);
		for (ColdBot bot : _bots)
		{
			if ((bot.getId() <= 0L) || (bot.getName() == null) || ColdLife.DEAD.equals(bot.getActivity()) || ColdLife.loggedOff(bot, sim))
			{
				continue;
			}
			final Player live = hot.get(bot.getId());
			if ((live != null) && (live.isDead() || !live.isOnline()))
			{
				continue;
			}
			final int level = (live != null) ? live.getLevel() : bot.getLevel();
			final int classId = (live != null) ? live.getPlayerClass().getId() : bot.getClassId();
			final PlayerClass playerClass = PlayerClass.getPlayerClass(classId);
			if (playerClass == null)
			{
				continue;
			}
			final ShoutLog log = bot.getShouts();
			final int told = log.classId();
			final PlayerClass toldClass = (told >= 0) ? PlayerClass.getPlayerClass(told) : null;
			final int boss = log.raidBoss();
			final NpcTemplate bossTemplate = (boss > 0) ? NpcData.getInstance().getTemplate(boss) : null;
			// A hunter that wants a group and has none, cold or hot: a player can invite it by name (onPartyInvite) or whisper it.
			// A hot one shouts from its live character, and not while it serves in a party already.
			final boolean lookingForParty = bot.wantsParty() && (bot.getParty() == 0L) && ColdLife.isHunting(bot.getActivity()) && ((live == null) || (!live.isInParty() && !_handoff.isPartied(bot.getId())));
			String recruitClan = null;
			int clanLevel = 0;
			if ((clans != null) && (bot.getClanId() != 0L) && clans.isLivingClan((int) bot.getClanId()))
			{
				final Clan clan = ClanTable.getInstance().getClan((int) bot.getClanId());
				if ((clan != null) && (clan.getLeaderId() == bot.getCharId()) && (clan.getMembersCount() < clan.getMaxNrOfMembers(ClanRules.MAIN)))
				{
					recruitClan = clan.getName();
					clanLevel = clan.getLevel();
				}
			}
			final LivingShouts.Facts facts = new LivingShouts.Facts(level, classId, playerClass.level(), (toldClass == null) ? 0 : toldClass.level(), displayName(playerClass), ground(bot.getZone()), lookingForParty, recruitClan, clanLevel, (bossTemplate == null) ? null : bossTemplate.getName());
			final LivingShouts.Shout shout = LivingShouts.consider(log, facts, settings, now, _worldLfpAt, _worldRecruitAt, _random);
			if (shout != null)
			{
				candidates.add(new ShoutCandidate(bot, live, facts, shout));
			}
		}
		final ShoutCandidate best = LivingShouts.pick(candidates, ShoutCandidate::shout, _random);
		if (best == null)
		{
			chatterTick(hot, now, sim); // nothing real to tell: maybe some free chat (FPC-415)
			return;
		}
		if (!FakePlayerChatManager.reservePublicChat())
		{
			return; // offered again on the next pass
		}
		final CreatureSay packet = new CreatureSay(best.live(), ChatType.SHOUT, best.bot().getName(), best.shout().line());
		for (Player player : World.getInstance().getPlayers())
		{
			if ((player != null) && player.isOnline() && (player.getClient() != null) && !player.isBuddyBot())
			{
				player.sendPacket(packet);
			}
		}
		LivingShouts.sent(best.bot().getShouts(), best.shout(), best.facts(), now);
		if (best.shout().kind() == LivingShouts.Kind.LFP)
		{
			_worldLfpAt = now;
			_worldLfpBot = best.bot().getId();
			FakePlayerChatManager.openLivingParty(best.bot().getName()); // an invite answering the shout is taken
		}
		else if (best.shout().kind() == LivingShouts.Kind.RECRUIT)
		{
			_worldRecruitAt = now;
		}
		best.bot().getDecisions().add(LivingClock.now(), null, "Shouted: " + best.shout().line());
	}

	/**
	 * Free living chat (FPC-415): at most once per interval in the world, a living bot that is online and has not shouted
	 * for a while says something of its own, picked by sociability. The brain writes the line with its real level, class
	 * and activity; a line that is an ad or claims another level is dropped. It shares the world's public chat budget with
	 * every other shout, but always leaves one slot of the minute for an event shout. Other living bots may answer it
	 * ({@link #shoutReply}).
	 */
	private void chatterTick(Map<Long, Player> hot, long now, long sim)
	{
		final LivingChatter.Settings chatter = _chatter;
		final LivingShouts.Settings shouts = _shoutSettings;
		if (!chatter.enabled() || ((now - _worldChatAt) < chatter.intervalMs()))
		{
			return;
		}
		final List<ColdBot> speakers = new ArrayList<>();
		final List<Double> weights = new ArrayList<>();
		for (ColdBot bot : _bots)
		{
			if (!canSpeak(bot, hot.get(bot.getId()), sim) || !LivingChatter.mayChat(bot.getShouts(), chatter, shouts.botCooldownMs(), now))
			{
				continue;
			}
			final double weight = LivingChatter.weight(bot.getTraits().sociability());
			if (weight > 0.0)
			{
				speakers.add(bot);
				weights.add(weight);
			}
		}
		final int chosen = LivingChatter.pick(weights.stream().mapToDouble(Double::doubleValue).toArray(), _random);
		if ((chosen < 0) || !FakePlayerChatManager.reserveSparePublicChat())
		{
			return;
		}
		final ColdBot bot = speakers.get(chosen);
		_worldChatAt = now;
		bot.getShouts().chatted(now); // now, so a slow brain answer cannot make it two lines
		askShout(bot, hot.get(bot.getId()), "", "", false, 0, 0, -1L, -1, -1, "", null);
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
		if (!_chatter.enabled() || (speakerName == null) || (text == null) || text.isBlank())
		{
			return false;
		}
		if (!human && ((depth >= FakePlayersConfig.FAKE_PLAYER_BOT_CHAT_CHAIN_DEPTH) || FakePlayerChatManager.lowContent(text)))
		{
			return false; // a thin line ("lol", "gg") never starts a bot thread
		}
		final Map<Long, Player> hot = PhantomManager.getInstance().livingPopulationPhantoms();
		final long sim = LivingClock.now();
		// A player who names a living clan ("BloodRaven ganked me") is answered by a member of that clan, in the clan's
		// temperament (FPC-420); when none of its members is on, anyone answers as usual.
		final int namedClan = human ? namedLivingClan(text, hot, sim) : -1;
		// A player asking for someone to group with ("any level 21 around?") is answered by a bot that fits: within a few
		// levels of the level asked (or of the player's own) and free to group; it offers itself and takes the player's
		// invite. With none that fits, anyone answers and says it does not fit.
		final int asked = (human && (namedClan <= 0)) ? LivingChatter.groupAsk(text) : -1;
		final Player asker = (asked >= 0) ? World.getInstance().getPlayer(speakerName) : null;
		final int wanted = (asked > 0) ? asked : ((asked == 0) && (asker != null)) ? asker.getLevel() : -1;
		boolean anyFits = false;
		if (wanted > 0)
		{
			for (ColdBot bot : _bots)
			{
				if (canSpeak(bot, hot.get(bot.getId()), sim) && !bot.getName().equalsIgnoreCase(speakerName) && fitsGroup(bot, hot.get(bot.getId()), wanted))
				{
					anyFits = true;
					break;
				}
			}
		}
		final int groupFit = (wanted <= 0) ? -1 : anyFits ? 1 : 0;
		// A player looking for a clan ("any clan recruiting?", "lf clan", FPC-426) is answered by a member of a living clan that would take them.
		final Set<Integer> takers = new HashSet<>();
		int clanFit = -1;
		final LivingClans livingClans = _clans;
		if (human && (namedClan <= 0) && (asked < 0) && LivingChatter.clanAsk(text) && (livingClans != null))
		{
			final Player seeker = World.getInstance().getPlayer(speakerName);
			if (seeker != null)
			{
				takers.addAll(livingClans.wouldTake(seeker));
			}
			takers.removeIf(clanId -> _bots.stream().noneMatch(bot -> (bot.getClanId() == clanId) && canSpeak(bot, hot.get(bot.getId()), sim) && (LivingChatter.replyWeight(bot.getTraits().sociability()) > 0.0)));
			clanFit = takers.isEmpty() ? 0 : 1;
		}
		// Raids, places and spots (FPC-427): the bot that knows answers, or anyone with the real facts.
		final WorldAsk worldAsk = (human && (namedClan <= 0) && (asked < 0) && (clanFit < 0)) ? worldAsk(text, speakerName, hot, sim) : null;
		final List<ColdBot> speakers = new ArrayList<>();
		final List<Double> weights = new ArrayList<>();
		for (ColdBot bot : _bots)
		{
			if (!canSpeak(bot, hot.get(bot.getId()), sim) || bot.getName().equalsIgnoreCase(speakerName) || ((namedClan > 0) && (bot.getClanId() != namedClan)))
			{
				continue;
			}
			if ((groupFit == 1) && !fitsGroup(bot, hot.get(bot.getId()), wanted))
			{
				continue;
			}
			if ((clanFit == 1) && !takers.contains((int) bot.getClanId()))
			{
				continue;
			}
			if ((worldAsk != null) && (worldAsk.speakers() != null) && !worldAsk.speakers().contains(bot.getId()))
			{
				continue;
			}
			final int sociability = bot.getTraits().sociability();
			final double weight = human ? LivingChatter.replyWeight(sociability) : LivingChatter.weight(sociability);
			if ((weight > 0.0) && (human || (_random.nextInt(100) < FakePlayersConfig.FAKE_PLAYER_BOT_CHAT_REPLY_CHANCE)))
			{
				speakers.add(bot);
				weights.add(weight);
			}
		}
		final int chosen = LivingChatter.pick(weights.stream().mapToDouble(Double::doubleValue).toArray(), _random);
		if ((chosen < 0) || !(human ? FakePlayerChatManager.reservePublicChat() : FakePlayerChatManager.reserveSparePublicChat()))
		{
			return false;
		}
		final long slotMinute = FakePlayerChatManager.publicChatMinute();
		final ColdBot bot = speakers.get(chosen);
		askShout(bot, hot.get(bot.getId()), speakerName, text, human, depth, (namedClan > 0) ? namedClan : 0, slotMinute, groupFit, clanFit, (worldAsk == null) ? "" : worldAsk.memory().apply(bot), (worldAsk == null) ? null : worldAsk.fallback());
		return true;
	}

	/**
	 * What a shout about the world asks, and who can answer it (FPC-427).
	 * @param speakers the bots that know (null: anyone may answer)
	 * @param memory the facts for the brain, for the bot that answers (JSON fields, each starting with a comma)
	 * @param fallback the same facts as a plain line, said when the brain is off or its line is dropped (null: none)
	 */
	private record WorldAsk(Set<Long> speakers, java.util.function.Function<ColdBot, String> memory, String fallback)
	{
	}

	/**
	 * A raid question ("anyone going to Queen Ant?") is answered by a member of a raid party under way for it, else by anyone who says none is going
	 * (and whether the boss is up, as the server knows). "anyone in Giran?" is answered by a bot that is there. "where to level at 30?" is answered by
	 * anyone, told where bots around that level really hunt now.
	 * @return the ask, or null when the shout is none of these
	 */
	private WorldAsk worldAsk(String text, String speakerName, Map<Long, Player> hot, long sim)
	{
		final WorldAsk castle = castleAsk(text, hot, sim);
		if (castle != null)
		{
			return castle;
		}
		final RaidDirector raids = _raids;
		if (raids != null)
		{
			final Map<Integer, String> bosses = new HashMap<>();
			for (RaidDirector.BossInfo boss : raids.bosses())
			{
				bosses.put(boss.id(), boss.name());
			}
			final int bossId = LivingChatter.raidAsk(text, bosses);
			if (bossId >= 0)
			{
				for (RaidDirector.RaidNews news : raids.news())
				{
					if ((bossId == 0) || (news.bossId() == bossId))
					{
						final Set<Long> members = new HashSet<>();
						for (long id : news.members())
						{
							final ColdBot member = botById(id);
							if ((member != null) && canSpeak(member, hot.get(id), sim))
							{
								members.add(id);
							}
						}
						if (!members.isEmpty())
						{
							final String boss = news.boss();
							return new WorldAsk(members, bot -> ",\"raid\":" + Relationships.quote("going") + ",\"boss\":" + Relationships.quote(boss), "yeah we're heading to " + boss + " rn");
						}
					}
				}
				String status = "";
				if (bossId > 0)
				{
					final org.l2jmobius.gameserver.model.actor.enums.npc.RaidBossStatus state = org.l2jmobius.gameserver.managers.RaidBossSpawnManager.getInstance().getRaidBossStatusId(bossId);
					status = (state == org.l2jmobius.gameserver.model.actor.enums.npc.RaidBossStatus.ALIVE) ? "up" : (state == org.l2jmobius.gameserver.model.actor.enums.npc.RaidBossStatus.DEAD) ? "dead" : "";
				}
				final String fields = ",\"raid\":" + Relationships.quote("none") + ((bossId > 0) ? (",\"boss\":" + Relationships.quote(bosses.get(bossId))) : "") + (status.isEmpty() ? "" : (",\"bossState\":" + Relationships.quote(status)));
				final String bossName = (bossId > 0) ? bosses.get(bossId) : null;
				final String plain = "no " + ((bossName != null) ? (bossName + " ") : "raid ") + "group going that i know of" + ("up".equals(status) ? ", its up tho" : "dead".equals(status) ? ", its dead atm" : "");
				return new WorldAsk(null, bot -> fields, plain);
			}
		}
		final Map<String, Set<Long>> at = new HashMap<>(); // place -> the bots there
		for (ColdBot bot : _bots)
		{
			final Player live = hot.get(bot.getId());
			if (!canSpeak(bot, live, sim))
			{
				continue;
			}
			if ((live == null) && (bot.getZone() != null) && ColdLife.isHunting(bot.getActivity()))
			{
				at.computeIfAbsent(ground(bot.getZone()), k -> new HashSet<>()).add(bot.getId());
			}
			else if ((live == null) && (bot.getTown() != null) && ColdLife.IN_TOWN.equals(bot.getActivity()))
			{
				at.computeIfAbsent(bot.getTown(), k -> new HashSet<>()).add(bot.getId());
			}
			else if (live != null)
			{
				final String near = FakePlayerChatManager.nearestLocation(live).replaceFirst("^(?:in|near)\\s+", "");
				at.computeIfAbsent(near, k -> new HashSet<>()).add(bot.getId());
			}
		}
		final String place = LivingChatter.placeAsk(text, at.keySet());
		if (place != null)
		{
			return new WorldAsk(at.get(place), bot -> ",\"here\":" + Relationships.quote(place), "im at " + place + " rn");
		}
		final int spotLevel = LivingChatter.spotAsk(text);
		if (spotLevel >= 0)
		{
			final Player asker = World.getInstance().getPlayer(speakerName);
			final int level = (spotLevel > 0) ? spotLevel : (asker != null) ? asker.getLevel() : 0;
			if (level <= 0)
			{
				return null;
			}
			final Map<String, Integer> zones = new HashMap<>();
			for (ColdBot bot : _bots)
			{
				if ((bot.getZone() != null) && ColdLife.isHunting(bot.getActivity()) && (Math.abs(bot.getLevel() - level) <= LivingChatter.GROUP_LEVEL_FIT))
				{
					zones.merge(ground(bot.getZone()), 1, Integer::sum);
				}
			}
			final List<String> top = zones.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(3).map(Map.Entry::getKey).toList();
			if (top.isEmpty())
			{
				return null;
			}
			final StringBuilder fields = new StringBuilder(",\"spotLevel\":").append(level).append(",\"spots\":[");
			for (int i = 0; i < top.size(); i++)
			{
				fields.append((i == 0) ? "" : ",").append(Relationships.quote(top.get(i)));
			}
			final String json = fields.append(']').toString();
			final String plain = "ppl around " + level + " are at " + String.join(" or ", top.subList(0, Math.min(2, top.size()))) + " rn";
			return new WorldAsk(null, bot -> json, plain);
		}
		return null;
	}

	/**
	 * "who's sieging Giran?" or "who owns Aden?" (FPC-428): a member of a living clan in it answers (the owner, or a clan registered for the
	 * siege), in its clan's temperament; with none, anyone answers with the real facts. "any siege this week?" names the coming sieges.
	 * @return the ask, or null when the shout is not one
	 */
	private WorldAsk castleAsk(String text, Map<Long, Player> hot, long sim)
	{
		final Map<Integer, String> names = new HashMap<>();
		for (org.l2jmobius.gameserver.model.siege.Castle castle : org.l2jmobius.gameserver.managers.CastleManager.getInstance().getCastles())
		{
			names.put(castle.getResidenceId(), castle.getName());
		}
		final LivingChatter.CastleAsk ask = LivingChatter.castleAsk(text, names);
		if (ask == null)
		{
			return null;
		}
		final long now = System.currentTimeMillis();
		final List<org.l2jmobius.gameserver.model.siege.Castle> asked = new ArrayList<>();
		for (org.l2jmobius.gameserver.model.siege.Castle castle : org.l2jmobius.gameserver.managers.CastleManager.getInstance().getCastles())
		{
			if ((ask.castleId() > 0) ? (castle.getResidenceId() == ask.castleId()) : (siegeDay(castle, now) != null))
			{
				asked.add(castle);
			}
		}
		if ((ask.castleId() == 0) && asked.isEmpty())
		{
			return new WorldAsk(null, bot -> ",\"castleAsk\":" + Relationships.quote("siege") + ",\"sieges\":[]", "no sieges this week");
		}
		final LivingClans clans = _clans;
		final Map<Integer, String> roles = new HashMap<>(); // living clan id -> its part ("owner", "attacker", "defender") and castle
		String plain;
		final StringBuilder facts = new StringBuilder(",\"castleAsk\":").append(Relationships.quote(ask.siege() ? "siege" : "owner"));
		if (ask.castleId() > 0)
		{
			final org.l2jmobius.gameserver.model.siege.Castle castle = asked.get(0);
			final Clan owner = ClanTable.getInstance().getClan(castle.getOwnerId());
			plain = (owner != null) ? (owner.getName() + " holds " + castle.getName()) : ("nobody holds " + castle.getName() + " rn");
			facts.append(",\"castle\":").append(Relationships.quote(castle.getName())).append(",\"castleOwner\":").append(Relationships.quote((owner != null) ? owner.getName() : ""));
			if (ask.siege())
			{
				final String day = siegeDay(castle, now);
				final List<String> attackerNames = new ArrayList<>();
				facts.append(",\"siegeDay\":").append(Relationships.quote((day != null) ? day : "")).append(",\"attackers\":[");
				int listed = 0;
				for (org.l2jmobius.gameserver.model.siege.SiegeClan attacker : (castle.getSiege() == null) ? java.util.List.<org.l2jmobius.gameserver.model.siege.SiegeClan>of() : castle.getSiege().getAttackerClans())
				{
					final Clan clan = ClanTable.getInstance().getClan(attacker.getClanId());
					if ((clan != null) && (listed < 4))
					{
						facts.append((listed++ == 0) ? "" : ",").append(Relationships.quote(clan.getName()));
						attackerNames.add(clan.getName());
					}
				}
				facts.append(']');
				plain = ((day == null) ? ("no " + castle.getName() + " siege this week") : "now".equals(day) ? (castle.getName() + " siege is on rn") : (castle.getName() + " siege is " + day)) + (attackerNames.isEmpty() ? "" : (", " + String.join(", ", attackerNames.subList(0, Math.min(2, attackerNames.size()))) + ((attackerNames.size() > 2) ? (" and " + (attackerNames.size() - 2) + " more") : "") + " signed up"));
			}
		}
		else
		{
			final List<String> coming = new ArrayList<>();
			for (org.l2jmobius.gameserver.model.siege.Castle castle : asked)
			{
				coming.add(castle.getName() + " " + siegeDay(castle, now));
			}
			plain = "sieges this week: " + String.join(", ", coming.subList(0, Math.min(3, coming.size()))) + ((coming.size() > 3) ? (" and " + (coming.size() - 3) + " more") : "");
			facts.append(",\"sieges\":[");
			for (int i = 0; i < asked.size(); i++)
			{
				facts.append((i == 0) ? "" : ",").append(Relationships.quote(asked.get(i).getName() + " " + siegeDay(asked.get(i), now)));
			}
			facts.append(']');
		}
		for (org.l2jmobius.gameserver.model.siege.Castle castle : asked)
		{
			if (castle.getOwnerId() > 0)
			{
				roles.put(castle.getOwnerId(), "owner:" + castle.getName());
			}
			if (ask.siege() && (castle.getSiege() != null))
			{
				for (org.l2jmobius.gameserver.model.siege.SiegeClan attacker : castle.getSiege().getAttackerClans())
				{
					roles.putIfAbsent(attacker.getClanId(), "attacker:" + castle.getName());
				}
				for (org.l2jmobius.gameserver.model.siege.SiegeClan defender : castle.getSiege().getDefenderClans())
				{
					roles.putIfAbsent(defender.getClanId(), "defender:" + castle.getName());
				}
			}
		}
		if (clans != null)
		{
			roles.keySet().removeIf(clanId -> clans.stance(clanId) == null);
		}
		else
		{
			roles.clear();
		}
		final Set<Long> members = new HashSet<>();
		for (ColdBot bot : _bots)
		{
			if (roles.containsKey((int) bot.getClanId()) && canSpeak(bot, hot.get(bot.getId()), sim))
			{
				members.add(bot.getId());
			}
		}
		final String shared = facts.toString();
		final String said = plain;
		return new WorldAsk(members.isEmpty() ? null : members, bot ->
		{
			final String role = roles.get((int) bot.getClanId());
			if (role == null)
			{
				return shared;
			}
			final ClanRules.Stance stance = clans.stance((int) bot.getClanId());
			final int colon = role.indexOf(':');
			return shared + ",\"castleRole\":" + Relationships.quote(role.substring(0, colon)) + ",\"roleCastle\":" + Relationships.quote(role.substring(colon + 1)) + ((stance != null) ? (",\"castleStance\":" + Relationships.quote(stance.name().toLowerCase())) : "");
		}, said);
	}

	/** @return when the castle's next siege is ("now", or the day and time within a week), or null when none is coming */
	private static String siegeDay(org.l2jmobius.gameserver.model.siege.Castle castle, long now)
	{
		final org.l2jmobius.gameserver.model.siege.Siege siege = castle.getSiege();
		if (siege == null)
		{
			return null;
		}
		if (siege.isInProgress())
		{
			return "now";
		}
		final java.util.Calendar date = siege.getSiegeDate();
		if ((date == null) || (date.getTimeInMillis() <= now) || ((date.getTimeInMillis() - now) > (7L * 24 * 60 * 60 * 1000)))
		{
			return null;
		}
		return date.getDisplayName(java.util.Calendar.DAY_OF_WEEK, java.util.Calendar.LONG, java.util.Locale.ENGLISH) + String.format(java.util.Locale.ROOT, " %02d:%02d", date.get(java.util.Calendar.HOUR_OF_DAY), date.get(java.util.Calendar.MINUTE));
	}

	/** @return whether the bot could group with someone at that level now: within {@link LivingChatter#GROUP_LEVEL_FIT} levels and free */
	private boolean fitsGroup(ColdBot bot, Player live, int wanted)
	{
		final int level = (live != null) ? live.getLevel() : bot.getLevel();
		if (Math.abs(level - wanted) > LivingChatter.GROUP_LEVEL_FIT)
		{
			return false;
		}
		if (live != null)
		{
			return !live.isInParty() && !live.isInOlympiadMode();
		}
		final LivingClans clans = _clans;
		return (bot.getParty() == 0L) && ColdLife.isHunting(bot.getActivity()) && ((clans == null) || !clans.onQuest(bot.getId()));
	}

	/** @return the living clan the line names that has a member who can answer now, or -1 */
	private int namedLivingClan(String text, Map<Long, Player> hot, long sim)
	{
		final LivingClans clans = _clans;
		if (clans == null)
		{
			return -1;
		}
		final Map<Integer, String> names = new HashMap<>();
		for (int clanId : clans.livingClanIds())
		{
			final Clan clan = ClanTable.getInstance().getClan(clanId);
			if (clan != null)
			{
				names.put(clanId, clan.getName());
			}
		}
		final int clanId = LivingChatter.namedClan(text, names);
		if (clanId <= 0)
		{
			return -1;
		}
		for (ColdBot bot : _bots)
		{
			if ((bot.getClanId() == clanId) && canSpeak(bot, hot.get(bot.getId()), sim) && (LivingChatter.replyWeight(bot.getTraits().sociability()) > 0.0))
			{
				return clanId;
			}
		}
		return -1;
	}

	/**
	 * Credibility (Phase 6, FPC-422): a player who says the named clan killed them is checked against what the clan remembers. Nothing on record
	 * marks the player as having lied about the clan; a player with too many lies is not believed at all.
	 * @return the JSON fields for the brain (each starting with a comma), or ""
	 */
	private static String credibility(LivingClans clans, int clanId, Player speaker, String heard)
	{
		final ClanGrudges grudges = clans.book().grudges();
		final ClanGrudges.Settings rules = ClanGrudges.settings();
		final ClanGrudges.Temper temper = rules.temper(clans.stance(clanId));
		final long now = System.currentTimeMillis();
		final long lieMs = (long) (rules.lieDays() * ClanGrudges.DAY_MS);
		final boolean liar = grudges.lies(clanId, speaker.getObjectId(), now, lieMs) >= rules.liarAt();
		final StringBuilder fields = new StringBuilder();
		if (ClanGrudges.accusesOfKilling(heard))
		{
			final long since = now - (long) (rules.deedDays() * ClanGrudges.DAY_MS);
			final String verdict = ClanGrudges.judge(grudges.happened(clanId, speaker.getObjectId(), ClanGrudges.Deed.KILLED_PLAYER, since), grudges.met(clanId, speaker.getObjectId(), since));
			if ("false".equals(verdict))
			{
				grudges.lied(clanId, speaker.getObjectId(), now, lieMs); // only with no contact at all on record
			}
			fields.append(",\"accusation\":").append(Relationships.quote(verdict));
		}
		if (liar)
		{
			fields.append(",\"liar\":true");
		}
		final String feeling = ClanGrudges.feeling(grudges.towardPlayer(clanId, speaker.getObjectId(), temper, now));
		if (!feeling.isEmpty())
		{
			fields.append(",\"feel\":").append(Relationships.quote(feeling));
		}
		return fields.toString();
	}

	/**
	 * What a member of a living clan may bring up about its clan (Phase 6): the clan it is at war with, else the one it holds the biggest grudge against.
	 * @return the JSON fields for the brain (starting with a comma), or ""
	 */
	private static String clanTalk(LivingClans clans, ColdBot bot)
	{
		final int clanId = (int) bot.getClanId();
		if ((clans == null) || (clanId <= 0) || !clans.isLivingClan(clanId))
		{
			return "";
		}
		final Clan clan = ClanTable.getInstance().getClan(clanId);
		if (clan == null)
		{
			return "";
		}
		final StringBuilder fields = new StringBuilder(",\"ownClan\":").append(Relationships.quote(clan.getName()));
		for (int enemyId : clan.getWarList())
		{
			final Clan enemy = ClanTable.getInstance().getClan(enemyId);
			if (enemy != null)
			{
				return fields.append(",\"war\":").append(Relationships.quote(enemy.getName())).toString();
			}
		}
		final ClanGrudges.Temper temper = ClanGrudges.settings().temper(clans.stance(clanId));
		final Clan rival = ClanTable.getInstance().getClan(clans.book().grudges().rival(clanId, temper, System.currentTimeMillis(), 30.0));
		return (rival == null) ? "" : fields.append(",\"rival\":").append(Relationships.quote(rival.getName())).toString();
	}

	/** @return whether this living bot can talk in shout now: online, alive, not the crafter. */
	private static boolean canSpeak(ColdBot bot, Player live, long sim)
	{
		if ((bot.getId() <= 0L) || (bot.getName() == null) || ColdLife.DEAD.equals(bot.getActivity()) || ColdLife.loggedOff(bot, sim) || ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName()))
		{
			return false;
		}
		return (live == null) || (!live.isDead() && live.isOnline());
	}

	/**
	 * The brain writes the bot's shout (its own line when nothing was heard, else its answer), told its real level, class
	 * and activity. The line is checked ({@link LivingChatter#accept}), the bot is checked again (the brain is slow: it may
	 * have died or logged off meanwhile), then it is shouted and other living bots may answer it.
	 */
	private void askShout(ColdBot bot, Player live, String speakerName, String heard, boolean human, int depth, int namedClan, long slotMinute, int groupFit, int clanFit, String worldFacts, String worldFallback)
	{
		final int level = (live != null) ? live.getLevel() : bot.getLevel();
		final int classId = (live != null) ? live.getPlayerClass().getId() : bot.getClassId();
		final PlayerClass playerClass = PlayerClass.getPlayerClass(classId);
		final String location = (live != null) ? FakePlayerChatManager.nearestLocation(live) : FakePlayerChatManager.nearestLocation(bot.getX(), bot.getY());
		final String activity = LivingChat.activity(bot.getActivity(), ground(bot.getZone()), bot.getTown());
		final boolean own = heard.isEmpty();
		final LivingLines lines = LivingLines.get();
		final Map<String, String> blanks = chatBlanks(bot, level, playerClass);
		final String situation = LivingLines.chatSituation(bot.getActivity());
		// Who plays the bot, and for its own lines a few prewritten ones in its style to copy the tone from (FPC-416).
		final StringBuilder memory = new StringBuilder("{\"profile\":").append(Relationships.quote(lines.profile(bot.getId(), bot.getTraits(), classId)));
		if (own)
		{
			memory.append(",\"examples\":[");
			final List<String> examples = lines.examples(situation, bot.getTraits(), blanks, 3, _random);
			for (int i = 0; i < examples.size(); i++)
			{
				memory.append((i == 0) ? "" : ",").append(Relationships.quote(examples.get(i)));
			}
			memory.append(']');
		}
		final LivingClans clans = _clans;
		final ClanRules.Stance stance = ((namedClan > 0) && (clans != null)) ? clans.stance(namedClan) : null;
		final Clan named = (stance != null) ? ClanTable.getInstance().getClan(namedClan) : null;
		if (named != null)
		{
			// The player talks about the bot's own clan: its name and temperament (the stance it rolled when founded).
			memory.append(",\"clan\":").append(Relationships.quote(named.getName())).append(",\"stance\":").append(Relationships.quote(stance.name().toLowerCase()));
			final Player speaker = human ? World.getInstance().getPlayer(speakerName) : null;
			if (speaker != null)
			{
				memory.append(credibility(clans, namedClan, speaker, heard));
			}
		}
		memory.append(clanTalk(clans, bot));
		if (groupFit >= 0)
		{
			memory.append(",\"group\":").append(Relationships.quote((groupFit == 1) ? "fit" : "nofit"));
		}
		memory.append(worldFacts);
		if (clanFit >= 0)
		{
			final Clan offered = (clanFit == 1) ? ClanTable.getInstance().getClan((int) bot.getClanId()) : null;
			memory.append(",\"clanAsk\":").append(Relationships.quote((offered != null) ? "fit" : "nofit"));
			if (offered != null)
			{
				memory.append(",\"recruitClan\":").append(Relationships.quote(offered.getName()));
			}
		}
		memory.append('}');
		FakePlayerChatManager.getInstance().askLivingShout(bot.getName(), level, displayName(playerClass), displayName(bot.getRace()), location, activity, speakerName, heard, human, memory.toString(), line ->
		{
			String checked = LivingChatter.accept(line, level, own ? null : heard);
			if ((checked != null) && !own && FakePlayerChatParsing.promisesToCome(checked))
			{
				// "omw", "meet u at wh" or "sending inv" in shout (FPC-435): nothing moves a bot but a party, so it does not promise one.
				checked = null;
			}
			if ((checked != null) && ((groupFit == 1) || (clanFit == 1)) && LivingChatter.declines(checked))
			{
				// Java decided this bot offers itself (or its clan): a brain line with any no in it gives way to the plain offer, so what the player
				// reads and the open invite window always agree.
				checked = null;
			}
			if (checked != null)
			{
				if (groupFit == 1)
				{
					FakePlayerChatManager.openLivingParty(bot.getName()); // it offered itself: the player's invite is taken, as after its own LFP shout
					offeredInShout(bot, speakerName, human);
				}
				if ((clanFit == 1) && (bot.getClanId() != 0L))
				{
					bot.getShouts().shouted(LivingShouts.Kind.RECRUIT, System.currentTimeMillis()); // it offered its clan: "can I join?" whispered to it goes to the leader
				}
				sayInShout(bot, checked, own, speakerName, depth);
				return;
			}
			// The brain is off or dropped its line, but Java knows the answer (FPC-432): say it plainly, so the player is answered
			// whatever the town fakes' public chat switch says.
			final String plainAnswer = (!own && human && (depth == 0)) ? LivingChatter.accept(plainAnswer(bot, level, playerClass, groupFit, clanFit, worldFallback, heard), level, heard) : null; // the same checks as a brain line
			if (plainAnswer != null)
			{
				if (groupFit == 1)
				{
					FakePlayerChatManager.openLivingParty(bot.getName());
					offeredInShout(bot, speakerName, human);
				}
				if ((clanFit == 1) && (bot.getClanId() != 0L))
				{
					bot.getShouts().shouted(LivingShouts.Kind.RECRUIT, System.currentTimeMillis());
				}
				ThreadPool.schedule(() -> sayInShout(bot, plainAnswer, false, speakerName, depth), (line == null) ? FakePlayerChatManager.typingDelayMillis(plainAnswer) : 0L);
				return;
			}
			if (!own)
			{
				// A prewritten line cannot answer what someone said. The slot goes back (in the same minute), and a real player's shout goes to the
				// town fakes, who answer when their public chat is on, so it is not left unanswered because a living bot was picked.
				FakePlayerChatManager.refundPublicChat(slotMinute);
				if (human && (depth == 0))
				{
					FakePlayerChatManager.getInstance().townFakesAnswerShout(speakerName, heard);
				}
				return;
			}
			// The brain is off or its line was dropped: a prewritten line about what the bot is doing, now and then a
			// general one or a bit of real life, said after a typing pause.
			final int roll = _random.nextInt(12);
			String text = (roll == 0) ? lines.pick("irl.misc", bot.getTraits(), blanks, _random, System.currentTimeMillis()) : null;
			if (text == null)
			{
				text = lines.pick((roll <= 3) ? "chat.general" : situation, bot.getTraits(), blanks, _random, System.currentTimeMillis());
			}
			if (text == null)
			{
				text = lines.pick("chat.general", bot.getTraits(), blanks, _random, System.currentTimeMillis());
			}
			if (text != null)
			{
				final String said = text;
				ThreadPool.schedule(() -> sayInShout(bot, said, true, speakerName, depth), (line == null) ? FakePlayerChatManager.typingDelayMillis(said) : 0L);
			}
		});
	}

	private final Map<Long, LivingChatter.Presence> _presence = new ConcurrentHashMap<>();
	private final Map<Long, Integer> _afkPasses = new ConcurrentHashMap<>();
	private final Set<Long> _saidAfk = ConcurrentHashMap.newKeySet();
	private final Map<Integer, Long> _clanChatAt = new ConcurrentHashMap<>();
	/** The least time between two real life lines in one clan's chat. */
	private static final long CLAN_CHAT_GAP_MS = 3L * 60_000L;

	/**
	 * Real life in clan chat (FPC-416, with free chat on): a living bot that logs off may say goodnight, one that logs in
	 * hello, one that has been away a minute that it stepped away, and back when it returns. Only in a clan with a real
	 * player online, at most one line every few minutes per clan, and not after a restart or while no player was on (the
	 * first pass only notes where everyone is). A prewritten line, no brain.
	 */
	private void presenceTick(Map<Long, Player> hot, long now, long sim)
	{
		if (!_chatter.enabled())
		{
			return;
		}
		final LivingLines lines = LivingLines.get();
		for (ColdBot bot : _bots)
		{
			if ((bot.getId() <= 0L) || (bot.getName() == null))
			{
				continue;
			}
			final long id = bot.getId();
			final LivingChatter.Presence presence = ColdLife.loggedOff(bot, sim) ? LivingChatter.Presence.OFF : ColdLife.AFK.equals(bot.getActivity()) ? LivingChatter.Presence.AFK : LivingChatter.Presence.ON;
			final LivingChatter.Presence before = _presence.put(id, presence);
			final int afkPasses = (presence == LivingChatter.Presence.AFK) ? _afkPasses.merge(id, 1, Integer::sum) : 0;
			if (presence != LivingChatter.Presence.AFK)
			{
				_afkPasses.remove(id);
			}
			final boolean saidAfk = (presence == LivingChatter.Presence.ON) ? _saidAfk.remove(id) : _saidAfk.contains(id);
			if (presence == LivingChatter.Presence.OFF)
			{
				_saidAfk.remove(id);
			}
			final String situation = LivingChatter.presenceLine(before, presence, afkPasses, saidAfk);
			if ((situation == null) || (bot.getClanId() == 0L))
			{
				continue;
			}
			final int chance = situation.equals("irl.leave") ? 60 : situation.equals("irl.arrive") ? 30 : situation.equals("irl.afk") ? 40 : 70;
			if (_random.nextInt(100) >= chance)
			{
				continue;
			}
			final String text = lines.pick(situation, bot.getTraits(), Map.of(), _random, now);
			if ((text != null) && sayInClan(bot, hot.get(id), text, now))
			{
				if (situation.equals("irl.afk"))
				{
					_saidAfk.add(id);
				}
				bot.getDecisions().add(sim, null, "Said in clan chat: " + text);
			}
		}
	}

	/** The least time between two pieces of gossip in the world. */
	private static final long GOSSIP_INTERVAL_MS = 10L * 60_000L;
	private volatile long _worldGossipAt;

	/**
	 * Gossip (FPC-416, with free chat on): now and then an online living bot tells an online clanmate what it thinks of a
	 * player, from its own kill, res or parties with them. The clanmate takes in part of the feeling (never enough to
	 * refuse the player on gossip alone) and remembers who told it, and a real player in the clan may read it in clan chat
	 * (never when it is about one of the clan's own members). At most one piece every {@link #GOSSIP_INTERVAL_MS}.
	 */
	private void gossipTick(Map<Long, Player> hot, long now, long sim)
	{
		if (!_chatter.enabled() || ((now - _worldGossipAt) < GOSSIP_INTERVAL_MS))
		{
			return;
		}
		_worldGossipAt = now;
		final Map<Long, List<ColdBot>> byClan = new HashMap<>();
		for (ColdBot bot : _bots)
		{
			if ((bot.getClanId() != 0L) && canSpeak(bot, hot.get(bot.getId()), sim))
			{
				byClan.computeIfAbsent(bot.getClanId(), k -> new ArrayList<>()).add(bot);
			}
		}
		final List<ColdBot> tellers = new ArrayList<>();
		for (List<ColdBot> members : byClan.values())
		{
			if (members.size() >= 2)
			{
				tellers.addAll(members);
			}
		}
		Collections.shuffle(tellers, _random);
		for (ColdBot teller : tellers)
		{
			for (Relationships.Relation relation : teller.getRelationships().all())
			{
				final String kind = Relationships.gossipKind(relation);
				if ((kind == null) || (relation.name() == null))
				{
					continue;
				}
				final List<ColdBot> listeners = new ArrayList<>(byClan.get(teller.getClanId()));
				listeners.remove(teller);
				Collections.shuffle(listeners, _random);
				for (ColdBot listener : listeners)
				{
					final Relationships.Relation known = listener.getRelationships().get(relation.charId(), now);
					if (((known != null) && (known.heard() > 0)) || !listener.getRelationships().heard(relation.charId(), relation.name(), kind, teller.getName(), relation.resentment(), relation.trust(), now))
					{
						continue; // it heard already, or has no room for a stranger
					}
					teller.getDecisions().add(sim, null, "Told " + listener.getName() + " about " + relation.name() + " (" + kind + ")");
					listener.getDecisions().add(sim, null, teller.getName() + " told me about " + relation.name() + " (" + kind + ")");
					final Clan clan = ClanTable.getInstance().getClan((int) teller.getClanId());
					if ((clan != null) && (clan.getClanMember(relation.name()) == null) && _random.nextBoolean())
					{
						final String line = LivingLines.get().pick("gossip." + kind, teller.getTraits(), Map.of("other", relation.name(), "zone", (teller.getZone() == null) ? "" : ground(teller.getZone())), _random, now);
						if (line != null)
						{
							sayInClan(teller, hot.get(teller.getId()), line, now);
						}
					}
					return;
				}
			}
		}
	}

	/**
	 * Says a line in the bot's clan chat, when a real player of the clan is online and the clan had no such line lately.
	 * @return whether it was said
	 */
	private boolean sayInClan(ColdBot bot, Player live, String text, long now)
	{
		final Clan clan = ClanTable.getInstance().getClan((int) bot.getClanId());
		if (clan == null)
		{
			return false;
		}
		final List<Player> humans = new ArrayList<>();
		for (Player member : clan.getOnlineMembers(0))
		{
			if (isHuman(member))
			{
				humans.add(member);
			}
		}
		final Long last = _clanChatAt.get(clan.getId());
		if (humans.isEmpty() || ((last != null) && ((now - last) < CLAN_CHAT_GAP_MS)))
		{
			return false;
		}
		_clanChatAt.put(clan.getId(), now);
		final CreatureSay packet = new CreatureSay(live, ChatType.CLAN, bot.getName(), text);
		for (Player human : humans)
		{
			human.sendPacket(packet);
		}
		return true;
	}

	/** The values for a prewritten line's blanks about this bot (FPC-416). */
	private Map<String, String> chatBlanks(ColdBot bot, int level, PlayerClass playerClass)
	{
		final Map<String, String> blanks = new HashMap<>();
		blanks.put("level", Integer.toString(level));
		blanks.put("class", (playerClass == null) ? "" : displayName(playerClass));
		blanks.put("race", displayName(bot.getRace()));
		blanks.put("zone", (bot.getZone() == null) ? "" : ground(bot.getZone()));
		blanks.put("town", (bot.getTown() == null) ? "" : bot.getTown());
		final Clan clan = (bot.getClanId() != 0L) ? ClanTable.getInstance().getClan((int) bot.getClanId()) : null;
		blanks.put("clan", (clan == null) ? "" : clan.getName());
		return blanks;
	}

	/** Shouts the bot's line to everyone, unless it died or logged off meanwhile, and lets other living bots answer it. */
	/**
	 * @return the answer Java can give without the brain to an ask it already decided (FPC-432): a fitting bot offers itself, a clan with room
	 *         says so, a raid, place, spot or castle ask gets its facts; null for anything else
	 */
	private static String plainAnswer(ColdBot bot, int level, PlayerClass playerClass, int groupFit, int clanFit, String worldFallback, String heard)
	{
		if (groupFit == 0)
		{
			final int wanted = LivingChatter.groupAsk(heard); // no living bot fits: say so rather than leave the player unanswered
			return (wanted > 0) ? ("dont think anyone around " + wanted + " is free rn") : "dont think anyone is free for a party rn";
		}
		if (clanFit == 0)
		{
			return "dont know a clan with room for u rn";
		}
		if (groupFit == 1)
		{
			return "lvl " + level + " " + displayName(playerClass).toLowerCase(java.util.Locale.ROOT) + " here, inv me";
		}
		if (clanFit == 1)
		{
			final Clan clan = ClanTable.getInstance().getClan((int) bot.getClanId());
			return (clan == null) ? null : (clan.getName() + " has room, whisper me if u want in");
		}
		return worldFallback;
	}

	private void sayInShout(ColdBot bot, String text, boolean own, String speakerName, int depth)
	{
		final Player speaker = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		if (!canSpeak(bot, speaker, LivingClock.now()))
		{
			return;
		}
		final CreatureSay packet = new CreatureSay(speaker, ChatType.SHOUT, bot.getName(), text);
		for (Player player : World.getInstance().getPlayers())
		{
			if ((player != null) && player.isOnline() && (player.getClient() != null) && !player.isBuddyBot())
			{
				player.sendPacket(packet);
			}
		}
		bot.getDecisions().add(LivingClock.now(), null, (own ? "Chatted in shout: " : ("Answered " + speakerName + " in shout: ")) + text);
		shoutReply(bot.getName(), text, false, depth + 1); // a short "np" to a player does not start a bot thread (lowContent)
	}

	private void safeSnapshotTick()
	{
		if (_closing)
		{
			return;
		}
		writeSnapshot();
	}

	/** The snapshot itself: the periodic tick, and once more at shutdown (closeForShutdown) after the resolver's last tick. */
	private void writeSnapshot()
	{
		saveClock(); // first, on its own: a failure further down must not skip it
		try
		{
			final ExperienceData experience = ExperienceData.getInstance();
			for (ColdBot bot : _bots)
			{
				final Crafters.Trade trade = tradeOf(bot);
				bot.setCraftTrade((trade == null) ? null : trade.name().toLowerCase());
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
			// The status file is only the monitor's view: another program holding it open (the l2admin monitor, an editor, a sync tool)
			// must not cost the saves below, which keep the world across restarts, the last one at shutdown included (FPC-433).
			try
			{
				final Path path = Path.of(_config.snapshotFile());
				if (path.getParent() != null)
				{
					Files.createDirectories(path.getParent());
				}
				Files.write(path, json.getBytes(StandardCharsets.UTF_8));
			}
			catch (java.io.IOException e)
			{
				LOGGER.warning("LivingPopulation: status file not written (another program may have it open): " + e.getMessage());
			}
			sweepTownStock();
			overflowTownStock();
			checkRequests();
			expireGearOrders();
			syncShopkeepers();
			saveTownStock();
			saveMarket();
			saveShotDemand();
			saveBusyHours();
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
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: snapshot write failed: " + e.getMessage(), e);
		}
	}

	/**
	 * Pays a bot or player, and records it in the economy ledger when a bot is paid.
	 * @param id who is paid
	 * @param adena how much
	 * @param flow what the payment is, for the ledger
	 * @param town where it happened, or null for the bot's own town
	 */
	private void payOwner(long id, long adena, EconomyLedger.Flow flow, String town)
	{
		if ((adena <= 0L) || (id == TownStock.TRADER))
		{
			return; // the trader paid for its stock once: what a buyer pays for it leaves the bot economy
		}
		EconomyLedger.get().money(flow, botById(id), town, adena);
		payOwner(id, adena);
	}

	/** Whether the last tick's hunting fell back to 2.0 for the sim speed, so the switch is logged once each way. */
	private volatile boolean _fourPaused;

	/**
	 * @return whether hunting spans run on 4.0 now: ColdModel 4 at sim speed 1. Above speed 1 the clock runs ahead of the real monsters' respawns, so a
	 *         4.0 hunter would soon find its spot empty and roam; hunting then runs on 2.0 (raids, sieges and clan quests keep 4.0) until speed 1 again.
	 */
	private boolean fourHunts()
	{
		if (_coldModel != 4)
		{
			return false;
		}
		final boolean paused = LivingClock.speed() > 1;
		if (paused != _fourPaused)
		{
			_fourPaused = paused;
			if (paused)
			{
				LOGGER.warning("LivingPopulation: SimSpeed " + LivingClock.speed() + " runs ahead of the real monsters' respawns: cold hunting uses the 2.0 model until the speed is back to 1 (ColdModel 4 stays set).");
			}
			else
			{
				LOGGER.info("LivingPopulation: SimSpeed is 1 again: cold hunting is back on the 4.0 model.");
			}
		}
		return !paused;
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

	/** A body's raid measures on cold sim 4.0 (its window numbers and buff gains per boss), dropped with the body. Guarded by ColdBody.class. */
	private static final class RaidMeasures
	{
		/** Its plain 4.0 numbers ({@code FourRaid}) by boss and pet out or not: bounded by twice the raid bosses the server has, so no cap is needed. */
		final Map<String, Object> done = new HashMap<>();
		/**
		 * Its buff gains by boss and buff set (any party it is planned into can give a new set): an LRU of 128 a body, the bound the shared map had
		 * before plain and gain keys were split, so gains can no longer push its plain numbers out.
		 */
		final Map<String, Object> gains = new LinkedHashMap<>(16, 0.75f, true)
		{
			private static final long serialVersionUID = 1L;

			@Override
			protected boolean removeEldestEntry(Map.Entry<String, Object> eldest)
			{
				return size() > 128;
			}
		};
		/** Keys queued to the measurer. */
		final Set<String> pending = new HashSet<>();
	}

	/** The most raid measurements queued at once (keys are deduped; a bot left out waits for a later pass). */
	private static final int RAID_MEASURE_QUEUE = 2048;

	/** Raid measures by cold body (its entry goes when the body falls out of _coldBodies). Guarded by ColdBody.class. */
	private final Map<Player, RaidMeasures> _raidMeasures = new java.util.IdentityHashMap<>();
	/** The bosses' unspawned bodies by npc id, one each for the server's life. Guarded by ColdBody.class. */
	private final Map<Integer, org.l2jmobius.gameserver.model.actor.instance.Monster> _raidBossBodies = new HashMap<>();
	/** Failed measures by body key and boss: {failures, last failure ms}. Guarded by ColdBody.class. */
	private final Map<String, long[]> _raidFails = new HashMap<>();
	/** Failures of one (body key, boss) before it is left out of raids (one bad run, such as a body caught in an odd state, is not enough). */
	private static final int RAID_FAIL_LIMIT = 3;
	/** Measurements queued. Guarded by ColdBody.class. */
	private int _raidPendingCount;
	/** Buff gain measurements queued, and the boss whose team they are for: one boss's gains at a time (_raidBuffedBodies). Guarded by ColdBody.class. */
	private int _raidGainsQueued;
	private int _raidGainBoss;
	/**
	 * Bosses whose team waited on another boss's gains, oldest first, with the last time each asked: once the queue drains the oldest goes next, so a top
	 * boss whose team keeps changing cannot hold the queue forever. One that stops asking for two checks (gone, killed, no team) loses its place.
	 * Guarded by ColdBody.class.
	 */
	private final Map<Integer, Long> _raidGainWaiting = new LinkedHashMap<>();
	/** Whether a buff gain on a window that dealt nothing was logged (once). */
	private boolean _raidGainZeroLogged;
	/** The 4.0 shots a second a raid member's plan used, by bot (what the fight takes). */
	private final Map<Long, RaidPlanner.Phase> _raidShotRate = new ConcurrentHashMap<>();
	/** 4.0 raids: per bot whose plan has its servitor out, {crystal item, crystals a millisecond} (ColdRotation.summoned), charged by RaidHost.supplies. */
	private final Map<Long, double[]> _raidPetUpkeep = new ConcurrentHashMap<>();
	// Static: one measuring thread per server, whichever manager started it (start() and stop() shut an old one down).
	private static java.util.concurrent.ExecutorService _raidMeasurer; // guarded by RAID_MEASURER_LOCK (its own lock: it is taken under ColdBody.class)
	private static final Object RAID_MEASURER_LOCK = new Object();
	private int _raidPendingLogged;

	/** @return the one low-priority daemon thread that plays the raid windows, off the resolver */
	private static java.util.concurrent.ExecutorService raidMeasurer()
	{
		synchronized (RAID_MEASURER_LOCK)
		{
			if (_raidMeasurer == null)
			{
				_raidMeasurer = Executors.newSingleThreadExecutor(runnable ->
				{
					final Thread thread = new Thread(runnable, "LivingPopulation-RaidMeasure");
					thread.setDaemon(true);
					thread.setPriority(Thread.MIN_PRIORITY);
					return thread;
				});
			}
			return _raidMeasurer;
		}
	}

	/** Stops the measuring thread (its queued jobs are dropped; a job playing now ends at its next interrupt check or when it finishes). */
	private static void stopRaidMeasurer()
	{
		synchronized (RAID_MEASURER_LOCK)
		{
			if (_raidMeasurer != null)
			{
				_raidMeasurer.shutdownNow();
				_raidMeasurer = null;
			}
		}
	}

	/**
	 * Raid members' bodies with their party's buffs on (made only to measure a buff gain), kept apart from _coldBodies so raid measuring never pushes a
	 * hunting body out. Bounded by RaidMaxParty: gains are queued for one boss at a time (FourBuffs.lookup waits while another boss's are queued), and
	 * that boss's final team queues at most RaidMaxParty bodies, so none is pushed out before its turn. Disposed as it goes out. Guarded by ColdBody.class.
	 */
	private final Map<String, Player> _raidBuffedBodies = new LinkedHashMap<>(16, 0.75f, true)
	{
		private static final long serialVersionUID = 1L;

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Player> eldest)
		{
			final RaidDirector.Config config = _raidConfig;
			if (size() > Math.max(1, (config == null) ? RaidPlanner.PARTY_SIZE : config.planner().maxSize()))
			{
				disposeColdBody(eldest.getValue());
				return true;
			}
			return false;
		}
	};

	/**
	 * Siege members' bodies with their party's buffs on, made only to read a run speed (SiegeBodies.runSpeed): apart from _raidBuffedBodies, whose bodies the
	 * raid measurer uses. Bounded as that cache (RaidMaxParty: a siege side is at most a raid team's size, so one side's walk reads no body twice). Disposed
	 * as it goes out. Guarded by ColdBody.class.
	 */
	private final Map<String, Player> _siegeRunBodies = new LinkedHashMap<>(16, 0.75f, true)
	{
		private static final long serialVersionUID = 1L;

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Player> eldest)
		{
			final RaidDirector.Config config = _raidConfig;
			if (size() > Math.max(1, (config == null) ? RaidPlanner.PARTY_SIZE : config.planner().maxSize()))
			{
				disposeColdBody(eldest.getValue());
				return true;
			}
			return false;
		}
	};

	/** Lets a cold body go: its raid measures, pet and detached character. Hold ColdBody.class. */
	private void disposeColdBody(Player body)
	{
		_raidMeasures.remove(body);
		ColdBody.releasePet(body);
		body.disposeDetached();
	}

	/**
	 * Drops a body a raid measure threw on from whichever cache holds it, so no hunt or later measure plays a body left mid-timeline (effects, MP,
	 * cooldowns as the throw left them); the next use builds it fresh. Hold ColdBody.class.
	 */
	private void dropColdBody(Player body)
	{
		final boolean hunting = _coldBodies.values().removeIf(b -> b == body);
		final boolean raid = _raidBuffedBodies.values().removeIf(b -> b == body);
		if (hunting || raid)
		{
			disposeColdBody(body);
		}
	}

	/** @return whether this (body key, boss) failed {@link #RAID_FAIL_LIMIT} times within the bound; an expired record is forgotten. Hold ColdBody.class. */
	private boolean raidFailed(String failKey)
	{
		final long[] fail = _raidFails.get(failKey);
		if (fail == null)
		{
			return false;
		}
		if ((LivingClock.now() - fail[1]) >= raidFailBoundMs())
		{
			_raidFails.remove(failKey);
			return false;
		}
		return fail[0] >= RAID_FAIL_LIMIT;
	}

	/**
	 * How long failures are remembered: RaidCooldownMinutes, the time the director already keeps a disbanded party's members out of raids, so a pair
	 * that keeps failing sits out as long as a party that wiped twice. A changed body (level, skills, gear, shots) has a new key and is tried at once.
	 * Never less than RAID_FAIL_LIMIT check intervals (RaidCheckMinutes): the record expires from the last failure and a pair fails at most once a
	 * pass, so a shorter bound (RaidCooldownMinutes 0, or one interval) could forget it before the strikes add up and the rule would never hold.
	 */
	private long raidFailBoundMs()
	{
		final RaidDirector.Config config = _raidConfig;
		return (config == null) ? 0L : Math.max(config.cooldownMs(), RAID_FAIL_LIMIT * config.checkMs());
	}

	/** Cold sim 4.0's bodies, by class, level, skills, gear and shots (shared; released when they fall out). Guarded by ColdBody.class. */
	private final Map<String, Player> _coldBodies = new LinkedHashMap<>(64, 0.75f, true)
	{
		private static final long serialVersionUID = 1L;

		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Player> eldest)
		{
			if (size() > 512)
			{
				disposeColdBody(eldest.getValue());
				return true;
			}
			return false;
		}
	};

	/** @return the key a bot's body and matchup rows are shared under */
	private static String coldKey(ColdBot bot, List<Integer> gear, ColdRotation.Shots shots, Map<Integer, Long> reagents, int[] newbie, int[] pet)
	{
		return bot.getClassId() + "/" + bot.getLevel() + "/" + bot.getSkills() + "/h" + java.util.Arrays.stream(bot.getHennas().split(",")).sorted().toList() + "/" + new java.util.TreeSet<>(gear) + ((bot.getAugId() == 0) ? "" : ("/aug" + bot.getAugWeapon() + ":" + bot.getAugId())) + "/" + shots + "/" + reagents.keySet() + "/p" + bot.getCarriedState().penalty() + "/n" + java.util.Arrays.toString(newbie) + ((pet == null) ? "" : ("/pet" + pet[0] + ":" + pet[1]));
	}

	/**
	 * @return the Newbie Helper's buffs a bot has on now, for its cold body, in order
	 * shortcut: the Life Cubic for Beginners (4338) is left off the cold body (its effect summons a cubic, which a detached body does not keep), upgrade with ColdCubics reading it.
	 */
	private static int[] newbieBuffsOn(ColdBot bot)
	{
		return java.util.Arrays.stream(ColdLife.activeNewbieBuffs(bot, LivingClock.now())).filter(id -> id != 4338).sorted().toArray();
	}

	/**
	 * The pet a cold bot hunts with: the first collar or flute in its bag, at the level its row keeps (started at the pet's own level the first time), while
	 * it carries the pet's food. Summoners keep to their servitors.
	 * @return {collar, level}, or null when it hunts without one
	 */
	private static int[] coldPet(ColdBot bot)
	{
		final int collar = ColdLife.petItemOf(bot);
		final org.l2jmobius.gameserver.data.holders.PetData data = (collar == 0) ? null : org.l2jmobius.gameserver.data.xml.PetDataTable.getInstance().getPetDataByItemId(collar);
		if ((data == null) || LivingSupplies.isSummoner(bot.getClassId()))
		{
			return null;
		}
		long[] state = petState(bot);
		if (state == null)
		{
			// Pet's own start (the Pet constructor): its template's level, never under the pet data's lowest.
			final org.l2jmobius.gameserver.model.actor.templates.NpcTemplate template = NpcData.getInstance().getTemplate(data.getNpcId());
			final int level = Math.max((template == null) ? 1 : template.getLevel(), data.getMinLevel());
			if (data.getPetLevelData(level) == null)
			{
				return null;
			}
			state = new long[] {level, data.getPetLevelData(level).getPetMaxExp()};
			bot.setPet(state[0] + ":" + state[1]);
		}
		final long[] food = org.l2jmobius.gameserver.managers.PhantomManager.petFood(collar, (int) state[0]);
		if ((food != null) && (bot.getItems().held().getOrDefault((int) food[0], 0L) <= 0))
		{
			return null; // no food: it leaves the pet in its collar rather than starve it
		}
		return new int[] {collar, (int) state[0]};
	}

	/** @return a bot's pet as {level, total exp} from its row, or null before it has one */
	static long[] petState(ColdBot bot)
	{
		final String pet = bot.getPet();
		final int colon = (pet == null) ? -1 : pet.indexOf(':');
		try
		{
			return (colon < 0) ? null : new long[] {Long.parseLong(pet.substring(0, colon)), Long.parseLong(pet.substring(colon + 1))};
		}
		catch (NumberFormatException e)
		{
			return null;
		}
	}

	/**
	 * What a hunting span did to a cold bot's pet: its share of the kills' experience (the owner kept ownerShare, PlayerStat.addExpAndSp) and the levels it
	 * makes (PetStat), and the food it ate, at its battle feed while fighting and its normal feed the rest of the hunt (Pet.FeedTask, one tick in 10 s).
	 */
	private void tendColdPet(ColdBot bot, int[] pet, double ownerShare, double expScale, ColdLoop.Result result, List<DecisionLog.Event> events)
	{
		final org.l2jmobius.gameserver.data.holders.PetData data = org.l2jmobius.gameserver.data.xml.PetDataTable.getInstance().getPetDataByItemId(pet[0]);
		final long[] state = petState(bot);
		if ((data == null) || (state == null))
		{
			return;
		}
		int level = (int) state[0];
		// The kills' experience as the owner's own is scaled (the director and named bots' bonus), and PetXpRate as Pet.addExpAndSp applies it.
		// shortcut: an owner_exp_taken of 0 would give the pet everything, but the owner's share then reads 0, so the pet gets nothing; no pet data has 0.
		long exp = state[1] + ((ownerShare > 0) ? Math.round(((result.exp() * expScale * (1 - ownerShare)) / ownerShare) * org.l2jmobius.gameserver.config.RatesConfig.PET_XP_RATE) : 0L);
		final int maxLevel = Math.min(data.getMaxLevel(), org.l2jmobius.gameserver.data.xml.ExperienceData.getInstance().getMaxPetLevel() - 1); // PetStat.addLevel stops below the table's top
		while ((level < maxLevel) && (data.getPetLevelData(level + 1) != null) && (exp >= data.getPetLevelData(level + 1).getPetMaxExp()))
		{
			level++;
		}
		if ((level >= maxLevel) && (data.getPetLevelData(level + 1) != null))
		{
			exp = Math.min(exp, data.getPetLevelData(level + 1).getPetMaxExp() - 1);
		}
		if (level > state[0])
		{
			events.add(new DecisionLog.Event(null, "Its pet reached level " + level));
		}
		bot.setPet(level + ":" + exp);
		// shortcut: food is checked at the span's start only, so a span that runs out keeps the pet out to its end; upgrade by cutting its exp share at the point the food ran out.
		final long[] food = org.l2jmobius.gameserver.managers.PhantomManager.petFood(pet[0], pet[1]);
		if (food != null)
		{
			final double feed = ((result.fightMs() * (double) food[2]) + ((result.restMs() + result.walkMs() + result.searchMs()) * (double) food[3])) / 10_000.0;
			final double eaten = feed / food[1];
			final long whole = (long) eaten + ((_random.nextDouble() < (eaten - (long) eaten)) ? 1 : 0);
			final long have = bot.getItems().held().getOrDefault((int) food[0], 0L);
			if (Math.min(have, whole) > 0)
			{
				bot.getItems().remove((int) food[0], Math.min(have, whole));
			}
		}
	}

	/** In town after its shopping, a cold bot with a pet buys what its pet eats in an hour of fighting, less what it carries (PhantomManager.livingBuyPetFood's rule). */
	private static void buyColdPetFood(ColdBot bot, List<DecisionLog.Event> events)
	{
		final int collar = ColdLife.petItemOf(bot);
		final long[] state = (collar == 0) ? null : petState(bot);
		final long[] food = (state == null) ? null : org.l2jmobius.gameserver.managers.PhantomManager.petFood(collar, (int) state[0]);
		if (food == null)
		{
			return;
		}
		final long wanted = (long) Math.ceil((360.0 * food[2]) / food[1]); // 360 feed ticks an hour
		final long buy = Math.min(Math.max(0, wanted - bot.getItems().held().getOrDefault((int) food[0], 0L)), bot.getAdena() / food[4]);
		if (buy > 0)
		{
			bot.setAdena(bot.getAdena() - (buy * food[4]));
			bot.getItems().takeIn((int) food[0], buy);
			EconomyLedger.get().money(EconomyLedger.Flow.SUPPLIES, bot, (bot.getTown() == null) ? "" : bot.getTown(), buy * food[4]);
			events.add(new DecisionLog.Event(null, "Bought " + buy + " pet food for " + DecisionLog.num(buy * food[4]) + " adena"));
		}
	}

	/** In town after its shopping, a cold bot with a Dragon Bugle tops its Food for Strider up to {@link BotMounts#FOOD_STOCK}: its live character's mount eats it by itself when hungry. */
	private static void buyColdStriderFood(ColdBot bot, List<DecisionLog.Event> events)
	{
		final long price = org.l2jmobius.gameserver.managers.PhantomManager.striderFoodPrice();
		final long buy = (!ColdLife.mountsOn() || (ColdLife.bugleOf(bot) == 0)) ? 0L : BotMounts.foodToBuy(bot.getItems().held().getOrDefault(BotMounts.FOOD, 0L), bot.getAdena(), price);
		if (buy > 0)
		{
			bot.setAdena(bot.getAdena() - (buy * price));
			bot.getItems().takeIn(BotMounts.FOOD, buy);
			EconomyLedger.get().money(EconomyLedger.Flow.SUPPLIES, bot, (bot.getTown() == null) ? "" : bot.getTown(), buy * price);
			events.add(new DecisionLog.Event(null, "Bought " + buy + " strider food for " + DecisionLog.num(buy * price) + " adena"));
		}
	}

	/** In town after its shopping, a cold bot that hunts near the Beast Farm buys the Golden Spices a tamed beast takes in an hour, when its buffs pay for them (ColdLife.spicesToBuy). */
	private static void buyColdSpices(ColdBot bot, ColdLife.Context life, List<DecisionLog.Event> events)
	{
		if (life == null)
		{
			return;
		}
		final ItemTemplate template = ItemData.getInstance().getTemplate(BeastFeeding.GOLDEN_SPICE);
		final long price = (template == null) ? 0L : template.getReferencePrice();
		// shortcut: the 2.0 model has no per-bot buff hook, so a bot it settles buys none; upgrade with the beast's gain in ZoneCombat.
		final long buy = (bot.getColdModel() == 4) ? ColdLife.spicesToBuy(bot, life, price) : 0L;
		if (buy > 0)
		{
			bot.setAdena(bot.getAdena() - (buy * price));
			bot.getItems().takeIn(BeastFeeding.GOLDEN_SPICE, buy);
			EconomyLedger.get().money(EconomyLedger.Flow.SUPPLIES, bot, (bot.getTown() == null) ? "" : bot.getTown(), buy * price);
			events.add(new DecisionLog.Event(null, "Bought " + buy + " Golden Spice for " + DecisionLog.num(buy * price) + " adena to feed a Beast Farm beast"));
		}
	}

	/** The server's death penalty debuff and its highest level (Player.increaseDeathPenaltyBuffLevel). */
	private static final int DEATH_PENALTY_SKILL = 5076;
	private static final int DEATH_PENALTY_MAX = 15;

	/** @return the skill reagents a bot carries enough of (Spirit Ore, Cursed Bone ...), by item id: its body carries them, so their skills are cast */
	private static Map<Integer, Long> coldReagents(ColdBot bot)
	{
		final Map<Integer, Long> out = new TreeMap<>();
		for (int reagent : org.l2jmobius.gameserver.managers.PhantomManager.reagentItems())
		{
			final long count = bot.getItems().carried().getOrDefault(reagent, 0L);
			if ((count > 0) && (count >= org.l2jmobius.gameserver.managers.PhantomManager.reagentNeed(reagent)))
			{
				out.put(reagent, count); // a stack that pays for every cast using it (fewer counts as none: bodies are shared by these ids)
			}
		}
		return out;
	}

	/** @return the shots a bot has charged: soulshots or spiritshots (blessed when its row buys them), while it carries any */
	/** Set only inside {@link #unshot}: the shots a body is built with, whatever the bot carries. Guarded by ColdBody.class. */
	private static ColdRotation.Shots _shotsOverride;

	/**
	 * Builds a table as if the bot had no shots charged: the table a 4.0 hunter switches to once its shots run out mid-span (ColdLoop.Unshot). Hold
	 * ColdBody.class.
	 */
	private static <T> T unshot(java.util.function.Supplier<T> build)
	{
		final ColdRotation.Shots before = _shotsOverride;
		_shotsOverride = ColdRotation.Shots.NONE;
		try
		{
			return build.get();
		}
		finally
		{
			_shotsOverride = before;
		}
	}

	private static ColdRotation.Shots coldShots(ColdBot bot)
	{
		if (_shotsOverride != null)
		{
			return _shotsOverride;
		}
		final boolean mystic = LivingSupplies.isMystic(bot.getClassId());
		final boolean hasShots = bot.getSoulshots() > 0;
		return new ColdRotation.Shots(hasShots && !mystic, hasShots && mystic, (bot.getShotItem() >= 3947) && (bot.getShotItem() <= 3952));
	}

	/** @return the bot's matchup table on its shared body and rows (not owning the body), or null when its class has no template. Hold ColdBody.class. */
	private ColdMatchup coldTable(ColdBot bot)
	{
		return coldTable(bot, coldReagents(bot));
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
		final boolean mystic = LivingSupplies.isMystic(bot.getClassId());
		final List<org.l2jmobius.gameserver.model.skill.Skill> matter = new ArrayList<>();
		for (org.l2jmobius.gameserver.model.skill.Skill herb : herbs)
		{
			switch (herb.getAbnormalType())
			{
				case SPEED_UP -> matter.add(herb);
				case PA_UP, PA_UP_HERB, ATTACK_TIME_DOWN, CRITICAL_PROB_UP ->
				{
					if (!mystic)
					{
						matter.add(herb);
					}
				}
				case MA_UP, MA_UP_HERB, CASTING_TIME_DOWN ->
				{
					if (mystic)
					{
						matter.add(herb);
					}
				}
				default ->
				{
				}
			}
		}
		if (matter.isEmpty())
		{
			return base;
		}
		final ColdMatchup herbed = coldTable(bot, coldReagents(bot), matter);
		return (herbed != null) ? herbed : base;
	}

	/** @return the bot's matchup table with these reagents in its body's bag (its own, or a probe's). Hold ColdBody.class. */
	private ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents)
	{
		return coldTable(bot, reagents, List.of());
	}

	/**
	 * @param given the buffs its party's members keep on it (empty alone): its body and rows are kept apart under them, and they are put back on the body
	 *            whenever one has run out (a body's buffs run on the server clock)
	 * @return the bot's matchup table with these reagents in its body's bag and these buffs on it. Hold ColdBody.class.
	 */
	private ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> given)
	{
		return coldTable(bot, reagents, withBeastBuffs(bot, given, _catalog), _coldBodies);
	}

	/** The buffs each fed cold bot's beast has up this hunt span, rolled afresh each span (cleared where a span starts) and kept so every table of the span agrees. */
	private final Map<Long, List<org.l2jmobius.gameserver.model.skill.Skill>> _beastRolls = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * @param given the buffs its party gives it
	 * @param catalog the zones
	 * @return those buffs plus its tamed beast's ({@link ColdBody#beastBuffs}) while a cold bot holds Golden Spice and hunts a Beast Farm ground (ColdLife.beastFed); a hot bot has its real beast
	 */
	List<org.l2jmobius.gameserver.model.skill.Skill> withBeastBuffs(ColdBot bot, List<org.l2jmobius.gameserver.model.skill.Skill> given, ZoneCatalog catalog)
	{
		if (!ColdLife.beastFed(bot, catalog))
		{
			return given;
		}
		final Map<Object, org.l2jmobius.gameserver.model.skill.Skill> best = new HashMap<>();
		for (org.l2jmobius.gameserver.model.skill.Skill skill : given)
		{
			best.merge(skill.getAbnormalType(), skill, (a, b) -> (b.getAbnormalLevel() > a.getAbnormalLevel()) ? b : a);
		}
		for (org.l2jmobius.gameserver.model.skill.Skill skill : _beastRolls.computeIfAbsent(bot.getId(), id -> ColdBody.beastBuffs(LivingSupplies.isMystic(bot.getClassId()), _random)))
		{
			best.merge(skill.getAbnormalType(), skill, (a, b) -> (b.getAbnormalLevel() > a.getAbnormalLevel()) ? b : a);
		}
		return new ArrayList<>(best.values());
	}

	/** @return the key its body is kept under in a body cache */
	private static String coldBodyKey(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> given)
	{
		return coldBodyKey(bot, reagents, withHall(bot, given), newbieBuffsOn(bot), coldPet(bot));
	}

	/** @return the buffs given to a bot and those it took in its clan's hall (one skill id once, the party's first), for its cold body */
	private static List<org.l2jmobius.gameserver.model.skill.Skill> withHall(ColdBot bot, List<org.l2jmobius.gameserver.model.skill.Skill> given)
	{
		final List<org.l2jmobius.gameserver.model.skill.Skill> hall = ClanHallPass.buffs(bot, LivingClock.now());
		if (hall.isEmpty())
		{
			return given;
		}
		final List<org.l2jmobius.gameserver.model.skill.Skill> all = new java.util.ArrayList<>(given);
		for (org.l2jmobius.gameserver.model.skill.Skill skill : hall)
		{
			if (all.stream().noneMatch(s -> s.getId() == skill.getId()))
			{
				all.add(skill);
			}
		}
		return all;
	}

	/** As above, with the Newbie Helper buffs and pet already read (the key and the body must use the same set). */
	private static String coldBodyKey(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> given, int[] newbie, int[] pet)
	{
		final List<Integer> gear = (bot.getGear() != null) ? LivingGear.items(ColdLife.gearOf(bot)) : List.of();
		return coldKey(bot, gear, coldShots(bot), reagents, newbie, pet) + (given.isEmpty() ? "" : ("/buffs" + given.stream().map(b -> b.getId() + "-" + b.getLevel()).sorted().toList()));
	}

	/**
	 * @param bodies the body cache: _coldBodies (hunting, with rows shared in _coldRows), or _raidBuffedBodies (raid gain measuring: rows of its own,
	 *            so it pushes no hunting rows out either), or _siegeRunBodies (siege walk speeds)
	 */
	private ColdMatchup coldTable(ColdBot bot, Map<Integer, Long> reagents, List<org.l2jmobius.gameserver.model.skill.Skill> partyGiven, Map<String, Player> bodies)
	{
		final List<org.l2jmobius.gameserver.model.skill.Skill> given = withHall(bot, partyGiven);
		final List<Integer> gear = (bot.getGear() != null) ? LivingGear.items(ColdLife.gearOf(bot)) : List.of();
		final ColdRotation.Shots shots = coldShots(bot);
		final int[] newbie = newbieBuffsOn(bot); // read once: the key and the body's buffs must be the same set
		final int[] pet = coldPet(bot);
		final String key = coldBodyKey(bot, reagents, given, newbie, pet);
		Player body = bodies.get(key);
		if ((body != null) && (bodies == _coldBodies) && !ColdBody.isIntact(body, bot.getLevel()))
		{
			// A real debuff or damage put on the body in an earlier fight killed it, and the server's death penalty took its experience, its level and
			// most of its skills (Player.calculateDeathExpPenalty, checkPlayerSkills). Build it again, and measure its rows again (FPC-403).
			bodies.remove(key);
			_coldRows.remove(key);
			disposeColdBody(body);
			body = null;
		}
		if (body == null)
		{
			body = ColdBody.bot(bot.getClassId(), bot.getLevel(), (bot.getSkills() != null) ? SkillPlanner.decode(bot.getSkills()) : null, gear, BotHennas.decode(bot.getHennas(), HennaBook.INSTANCE).stream().map(BotHennas.Dye::id).toList(), ColdLife.augmenting() ? bot.getAugWeapon() : 0, ColdLife.augmenting() ? bot.getAugId() : 0);
			if (body == null)
			{
				return null;
			}
			try
			{
				ColdBody.carry(body, reagents);
				if (pet != null)
				{
					ColdBody.attachPet(body, pet[0], pet[1]); // its wolf or hatchling fights beside it
				}
				if (bot.getCarriedState().penalty() > 0)
				{
					// Its death penalty weakens it as the server's debuff does (skill 5076 at its level, Player.increaseDeathPenaltyBuffLevel).
					final org.l2jmobius.gameserver.model.skill.Skill penalty = org.l2jmobius.gameserver.data.xml.SkillData.getInstance().getSkill(DEATH_PENALTY_SKILL, Math.min(DEATH_PENALTY_MAX, bot.getCarriedState().penalty()));
					if (penalty != null)
					{
						body.addSkill(penalty, false);
					}
				}
			}
			catch (RuntimeException e)
			{
				ColdBody.releasePet(body);
				body.disposeDetached(); // never cached: its object ids go back now, not at the next restart
				throw e;
			}
			bodies.put(key, body);
		}
		// The Newbie Helper's buffs it has now (the body is shared by bots with the same set, and kept on it for as long as they last).
		for (int skillId = 4322; skillId <= 4331; skillId++)
		{
			final int id = skillId;
			if (java.util.Arrays.stream(newbie).noneMatch(n -> n == id) && body.isAffectedBySkill(skillId))
			{
				body.stopSkillEffects(org.l2jmobius.gameserver.model.skill.enums.SkillFinishType.REMOVED, skillId); // none the key does not list (its wall-time buffs outlast sim time at speed)
			}
		}
		for (int skillId : newbie)
		{
			final org.l2jmobius.gameserver.model.skill.Skill buff = org.l2jmobius.gameserver.data.xml.SkillData.getInstance().getSkill(skillId, 1);
			if ((buff != null) && !body.isAffectedBySkill(skillId))
			{
				buff.applyEffects(body, body);
			}
		}
		for (org.l2jmobius.gameserver.model.skill.Skill buff : given)
		{
			if (!body.isAffectedBySkill(buff.getId()))
			{
				buff.applyEffects(body, body);
			}
		}
		body.setCurrentHpMp(body.getMaxHp(), body.getMaxMp());
		return new ColdMatchup(body, shots, (bodies == _coldBodies) ? _coldRows.computeIfAbsent(key, k -> new HashMap<>()) : new HashMap<>(), false);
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
		if ((kills <= 0) || (huntedMs <= 0) || (zone == null))
		{
			return Map.of();
		}
		final Map<Integer, Long> missing = new TreeMap<>();
		final Map<Integer, Long> carriedReagents = coldReagents(bot);
		synchronized (ColdBody.class)
		{
			final ColdMatchup own = coldTable(bot);
			if (own == null)
			{
				return Map.of();
			}
			for (org.l2jmobius.gameserver.model.skill.Skill skill : own.body().getAllSkills())
			{
				final int item = skill.getItemConsumeId();
				if (!skill.isPassive() && (item > 0) && (skill.getItemConsumeCount() > 0) && org.l2jmobius.gameserver.managers.PhantomManager.reagentItems().contains(item) && !have.contains(item) && !carriedReagents.containsKey(item))
				{
					missing.merge(item, (long) skill.getItemConsumeCount(), Math::max);
				}
			}
			if (missing.isEmpty())
			{
				return Map.of();
			}
			final Map<Integer, Long> probe = new TreeMap<>(carriedReagents);
			missing.forEach((item, count) -> probe.put(item, Long.valueOf(Integer.MAX_VALUE))); // plenty: only whether it is cast matters
			final ColdMatchup table = coldTable(bot, probe);
			if (table == null)
			{
				return Map.of();
			}
			final ColdGround.Shape shape = ColdGround.of(zone);
			final Map<Integer, Double> perKill = new TreeMap<>();
			double weight = 0;
			for (ColdGround.Type type : shape.types())
			{
				final ColdMatchup.Row row = table.row(type.npcId());
				if ((row == null) || row.full().stalemate())
				{
					continue;
				}
				weight += type.count();
				for (Map.Entry<Integer, Integer> cast : row.full().casts().entrySet())
				{
					final org.l2jmobius.gameserver.model.skill.Skill skill = table.body().getKnownSkill(cast.getKey());
					if ((skill != null) && missing.containsKey(skill.getItemConsumeId()))
					{
						perKill.merge(skill.getItemConsumeId(), (double) type.count() * cast.getValue() * skill.getItemConsumeCount(), Double::sum);
					}
				}
			}
			if (weight <= 0)
			{
				return Map.of();
			}
			final double killsPerHour = kills / (huntedMs / 3_600_000.0);
			final Map<Integer, Double> out = new TreeMap<>();
			final double w = weight;
			perKill.forEach((item, sum) -> out.put(item, (sum / w) * killsPerHour));
			return out;
		}
	}

	/** Cold sim 4.0's judge of a zone for a bot (section 8), for ColdLife's zone choice: [score, kills an hour, adena an hour (same safety rule)], NaN score for nothing to hunt. */
	private double[] judgeFour(ColdBot bot, ZoneCatalog.Zone zone, int others, double lossPerDeath)
	{
		final java.util.function.IntToDoubleFunction money = killMoney(bot);
		synchronized (ColdBody.class)
		{
			final ColdMatchup table = coldTable(bot);
			final ColdJudge.Verdict verdict = (table == null) ? null : ColdJudge.verdict(table, zone, bot.getLevel(), others, lossPerDeath, money);
			final ColdJudge.Worth worth = (verdict == null) ? null : verdict.worth(); // the zone played its best way (packs or single)
			return (worth == null) ? new double[]
			{
				Double.NaN,
				0,
				0
			} : new double[]
			{
				worth.score(),
				worth.kills(),
				worth.moneyScore()
			};
		}
	}

	/**
	 * What one kill of a monster brings the bot in adena: its adena and the sale value of its drops (and spoils, for a spoiler), by
	 * the server's rates and the level gap rules, valued as the hunting income values them (with gear kept per slot, weapon and
	 * armor drops are left out, as there). A Seven Signs member's seal stones count as the Ancient Adena they trade for, sold.
	 * Nothing (0) with {@code DropIncome} off, as the goal route's income. Cached per monster, level, spoiler and membership.
	 */
	private java.util.function.IntToDoubleFunction killMoney(ColdBot bot)
	{
		final int level = bot.getLevel();
		final boolean spoiler = LivingSupplies.isSpoiler(bot.getClassId());
		if (!_travelConfig.dropIncome())
		{
			return npcId -> 0.0;
		}
		final boolean member = ColdLife.isMemberNow(bot);
		return npcId -> _killMoney.computeIfAbsent(npcId + "|" + level + '|' + spoiler + '|' + member + '|' + (_gear != null), key ->
		{
			final NpcTemplate template = NpcData.getInstance().getTemplate(npcId);
			if (template == null)
			{
				return 0.0;
			}
			final DropYield.Items plain = dropItems(_gear);
			final ItemTemplate ancient = ItemData.getInstance().getTemplate(SevenSignsRules.ANCIENT_ADENA);
			final long ancientPrice = (ancient == null) ? 0L : ancient.getReferencePrice();
			final DropYield.Items items = !member ? plain : new DropYield.Items()
			{
				@Override
				public long sellPrice(int itemId)
				{
					final long stone = SevenSignsRules.stoneSalePrice(itemId, ancientPrice);
					return (stone >= 0L) ? stone : plain.sellPrice(itemId);
				}

				@Override
				public boolean herb(int itemId)
				{
					return plain.herb(itemId);
				}

				@Override
				public boolean carried(int itemId)
				{
					return plain.carried(itemId);
				}

				@Override
				public boolean neverDrops(int itemId)
				{
					return plain.neverDrops(itemId);
				}

				@Override
				public boolean single(int itemId)
				{
					return plain.single(itemId);
				}
			};
			final DropYield.Yield yield = DropYield.perKill(deathDrops(template), spoiler ? spoilDrops(template) : List.of(), spoiler, template.getLevel(), level, dropRates(), items);
			return yield.adena() + yield.loot();
		});
	}

	/**
	 * Cold sim 4.0, one solo hunting span: the bot's body is built from its row, its matchup rows are made (or shared), and
	 * the fight loop spends the span on real monsters at its spot ({@link ColdLoop}). What it earned goes where 2.0's span
	 * sends it (the purse, the bag or the town's stock, the gear it wears), its deaths are its own, and the planning of the
	 * life step runs as before. A fight that runs past the span is paid from the next one.
	 */
	private void resolveFour(ColdBot bot, long now, long elapsed, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel)
	{
		final List<DecisionLog.Event> events = new ArrayList<>();
		bot.setColdModel(4);
		ColdLife.dropUnwearable(bot, _gear, events);
		_beastRolls.remove(bot.getId()); // a new span: its beast's buffs are rolled again
		if ((_gear != null) && (bot.getGear() == null))
		{
			convertGear(bot, events);
		}
		final ZoneCatalog.Zone zone = _catalog.zone(bot.getZone());
		long budget = huntedMs - bot.getColdDebtMs();
		bot.setColdDebtMs(Math.max(0L, -budget));
		if (budget > 0)
		{
			budget = Math.round(budget * ColdLife.manorTimeShare(bot, ColdLife.unsownRate(bot), budget / 60_000.0)); // the seconds its sowing and harvesting take (1 without manor work)
		}
		ColdLoop.Result result = null;
		Player deathBody = null; // its body, read for the death penalty roll
		int summonCrystal = 0;
		double summonUpkeepPerHour = 0;
		int[] petOut = null; // the pet that hunted with it, and the share of the kills' experience the bot kept
		double petOwnerShare = 1;
		if (budget > 0)
		{
			synchronized (ColdBody.class)
			{
				final ColdMatchup table = coldTable(bot);
				if (table != null)
				{
					final ColdSide side = coldSide(bot, table.body());
					deathBody = table.body();
					petOut = side.pet();
					petOwnerShare = side.petOwnerShare();
					summonCrystal = side.summonCrystal();
					summonUpkeepPerHour = side.summonUpkeepPerHour();
					// Pack or single at this spot (section 8): the verdict the hot bot follows too.
					final ColdJudge.Verdict verdict = ColdJudge.verdict(table, zone, bot.getLevel(), (_tickOccupancy == null) ? 0 : Math.max(0, _tickOccupancy.getOrDefault(zone.name(), 1) - 1), (ColdRisk.expLossPercent(bot.getLevel()) / 100.0) * expToNextLevel.applyAsLong(bot.getLevel()));
					bot.setPackSize((verdict == null) ? 1 : verdict.pack());
					try
					{
						final ColdLoop.Unshot dry = new ColdLoop.Unshot(() -> unshot(() -> coldTable(bot)), herbs -> unshot(() ->
						{
							final ColdMatchup plain = coldTable(bot);
							return (plain == null) ? null : coldHerbTable(bot, plain, herbs);
						}));
						ColdLoop.startTally();
						result = ColdLoop.hunt(table, coldStart(bot, table.body(), zone, side, bot.getPackSize()), budget, true, _random, herbs -> coldHerbTable(bot, table, herbs), dry);
						final String dryWhy = ColdLoop.takeDryWhy(result);
						if (dryWhy != null)
						{
							events.add(new DecisionLog.Event("dry-why", dryWhy)); // FPC-470: why a span found nothing to fight
						}
					}
					catch (Exception e)
					{
						LOGGER.log(java.util.logging.Level.WARNING, "LivingPopulation: cold 4.0 span failed for " + bot.getName() + ": " + e, e);
						result = null;
					}
					finally
					{
						noKillsWhy(ColdLoop.endTally(), result, zone, events);
					}
					if (result != null)
					{
						final long used = result.fightMs() + result.restMs() + result.walkMs() + result.searchMs();
						bot.setColdDebtMs(Math.max(0L, used - budget));
					}
				}
			}
		}
		applyFour(bot, result, now, elapsed, huntedMs, life, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams, topLevel, events, zone, deathBody, petOut, petOwnerShare, summonCrystal, summonUpkeepPerHour, null, false, 1);
	}

	/** What a cold bot brings to a 4.0 span besides its table: its pet, its servitor's crystals, or a knight's cubics. */
	private record ColdSide(int[] pet, double petOwnerShare, int summonCrystal, double summonUpkeepPerHour, int crystalItem, long crystals)
	{
	}

	/** @return its pet, servitor and crystals on this body. Hold ColdBody.class. */
	private static ColdSide coldSide(ColdBot bot, Player body)
	{
		int[] petOut = null; // the pet that hunts with it, and the share of the kills' experience the bot keeps
		double petOwnerShare = 1;
		if (ColdBody.petOf(body) != null)
		{
			petOut = coldPet(bot);
			petOwnerShare = ColdBody.ownerExpShare(ColdBody.petOf(body));
		}
		final ColdRotation.Summoned summon = ColdRotation.summoned(body);
		// The crystals its servitor takes, or a knight's cubics (D grade) when it calls no servitor.
		final boolean cubics = (summon == null) && (org.l2jmobius.gameserver.managers.PhantomServitorRules.livingCubics(id -> body.getKnownSkill(id) != null, 1).size() > 0);
		final int crystalItem = ((summon != null) && (summon.crystalItem() != 0)) ? summon.crystalItem() : (cubics ? org.l2jmobius.gameserver.managers.PhantomServitorRules.CUBIC_CRYSTAL_ID : 0);
		final long crystals = (crystalItem == 0) ? 0L : bot.getItems().carried().getOrDefault(crystalItem, 0L);
		return new ColdSide(petOut, petOwnerShare, (summon == null) ? 0 : summon.crystalItem(), (summon == null) ? 0 : (summon.crystalsPerMs() * 3_600_000.0), crystalItem, crystals);
	}

	/** @return where and how it starts its span: home is its zone's spot nearest to where it stands; the first potion kind it carries, in id order, as the hot bot drinks them */
	private ColdLoop.Start coldStart(ColdBot bot, Player body, ZoneCatalog.Zone zone, ColdSide side, int pack)
	{
		final ZoneCatalog.Point here = new ZoneCatalog.Point(bot.getX(), bot.getY(), bot.getZ());
		ZoneCatalog.Point home = here;
		double best = Double.MAX_VALUE;
		for (ZoneCatalog.Point spot : zone.spots())
		{
			if (spot.distance(here) < best)
			{
				best = spot.distance(here);
				home = spot;
			}
		}
		final ZoneCatalog.Point questHome = ColdLife.questHome(bot, zone, _quests, _catalog); // a quest hunt starts beside its monsters (FPC-434)
		if (questHome != null)
		{
			home = questHome;
		}
		return coldStart(bot, body, here, home, ColdGround.of(zone).restOf(zone, home), side, pack, questPrefer(bot));
	}

	/** @return where and how it starts a span at this spot (rest: its rest point, or null to rest where it stands; prefer: the monsters it takes first) */
	private static ColdLoop.Start coldStart(ColdBot bot, Player body, ZoneCatalog.Point here, ZoneCatalog.Point home, ZoneCatalog.Point rest, ColdSide side, int pack, java.util.Set<Integer> prefer)
	{
		int potionItem = 0;
		for (int id : LivingSupplies.POTION_IDS)
		{
			if ((potionItem == 0) && (bot.getPotionCount(id) > 0))
			{
				potionItem = id;
			}
		}
		final double hp = (bot.getSimHp() > 0) ? bot.getSimHp() : body.getMaxHp();
		final double mp = (bot.getSimMp() >= 0) ? bot.getSimMp() : body.getMaxMp();
		return new ColdLoop.Start(bot.getLevel(), here.x(), here.y(), here.z(), home.x(), home.y(), home.z(), hp, mp, potionItem, (potionItem == 0) ? 0 : bot.getPotionCount(potionItem), bot.getSoulshots(), LivingSupplies.isSpoiler(bot.getClassId()), side.crystals(), false, rest, pack, prefer);
	}

	/**
	 * @return the bot's real party when 4.0 can spend its span together: two or more members, every one cold (not hot, not handed off), hunting in the
	 *         bot's zone; the bot first. Null otherwise (the party stays on 2.0).
	 */
	private List<ColdBot> coldParty(ColdBot bot)
	{
		final List<ColdBot> members = (bot.getParty() == 0L) ? null : _partyMembers.get(bot.getParty());
		if ((members == null) || (members.size() < 2) || !members.contains(bot) || !ColdLife.isHunting(bot.getActivity()) || (_catalog.zone(bot.getZone()) == null))
		{
			return null;
		}
		final List<ColdBot> out = new ArrayList<>();
		out.add(bot);
		for (ColdBot member : members)
		{
			if (member == bot)
			{
				continue;
			}
			if (member.isHotLock() || _handoff.isHot(member.getId()) || !ColdLife.isHunting(member.getActivity()) || !java.util.Objects.equals(member.getZone(), bot.getZone()))
			{
				return null;
			}
			out.add(member);
		}
		return out;
	}

	/**
	 * Cold sim 4.0, section 10: one span of a party of cold bots, spent together on real monsters ({@link ColdParty}), on the due bot's budget. Each member's
	 * table is on its body with the buffs the others give it (their buffs for another member or the party, {@link ColdParty#buffsOf}), the giver paying
	 * their MP. What each earned goes through {@link #applyFour} as a solo span's does, and every member is resolved at once.
	 */
	private void resolveFourParty(ColdBot bot, List<ColdBot> members, long now, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel)
	{
		final ZoneCatalog.Zone zone = _catalog.zone(bot.getZone());
		final List<List<DecisionLog.Event>> events = new ArrayList<>();
		// The party's own members are not its competition for the zone's monsters: the pack verdict counts only the other bots there.
		final int ownInZone = (zone == null) ? 1 : (int) members.stream().filter(m -> java.util.Objects.equals(m.getZone(), zone.name())).count();
		final int rivals = ((_tickOccupancy == null) || (zone == null)) ? 0 : BotParties.rivals(_tickOccupancy.getOrDefault(zone.name(), 1), ownInZone);
		for (ColdBot member : members)
		{
			member.setColdModel(4);
			_beastRolls.remove(member.getId());
			if (member != bot)
			{
				// What it can afford on potions, as the due bot's was set before the span.
				final long unit = ColdLife.pricesFor(member, life).potion();
				member.setPotionPrice(unit);
				member.setPotionCap(ColdLife.potionCapFor(member, unit));
			}
			final List<DecisionLog.Event> own = new ArrayList<>();
			ColdLife.dropUnwearable(member, _gear, own);
			if ((_gear != null) && (member.getGear() == null))
			{
				convertGear(member, own);
			}
			events.add(own);
		}
		long budget = huntedMs - bot.getColdDebtMs();
		final long debtLeft = Math.max(0L, -budget);
		ColdLoop.Result[] results = null;
		final ColdSide[] sides = new ColdSide[members.size()];
		final Player[] bodies = new Player[members.size()];
		if (budget > 0)
		{
			synchronized (ColdBody.class)
			{
				final List<ColdParty.Member> going = coldPartyGoing(members, (member, table, side) ->
				{
					// Pack or single for the member who picks the fight (section 8), as the solo span judges it.
					final ColdJudge.Verdict verdict = ColdJudge.verdict(table, zone, member.getLevel(), rivals, (ColdRisk.expLossPercent(member.getLevel()) / 100.0) * expToNextLevel.applyAsLong(member.getLevel()));
					member.setPackSize((verdict == null) ? 1 : verdict.pack());
					return coldStart(member, table.body(), zone, side, member.getPackSize());
				}, sides, bodies);
				if (!going.isEmpty())
				{
					try
					{
						ColdLoop.startTally();
						results = ColdParty.hunt(going, budget, _random);
					}
					catch (Exception e)
					{
						LOGGER.log(java.util.logging.Level.WARNING, "LivingPopulation: cold 4.0 party span failed for " + bot.getName() + "'s party: " + e, e);
						results = null;
					}
					finally
					{
						// The party searches as one: the same count goes to each member that killed nothing.
						final ColdLoop.PickTally tally = ColdLoop.endTally();
						for (int i = 0; (results != null) && (i < results.length) && (i < events.size()); i++)
						{
							noKillsWhy(tally, results[i], zone, events.get(i));
						}
					}
				}
			}
		}
		// A quest drop in a party goes to one member on that quest step (QuestState getRandomPartyMember, as the scripts give it): each kill of the party's
		// is handed to a member drawn among those whose quest hunt has that monster (none: nobody's quest counts it).
		final List<Map<Integer, Integer>> questShares = new ArrayList<>();
		for (int i = 0; i < members.size(); i++)
		{
			questShares.add(new HashMap<>());
		}
		if ((results != null) && (life != null))
		{
			// The k-th kill of a monster goes to a member on that step who stood for it (its own count reaches k): a member that fell
			// later keeps the kills it stood for, one raised later gets none it missed.
			final Map<Integer, Integer> partyKills = new HashMap<>();
			for (ColdLoop.Result r : results)
			{
				if (r != null)
				{
					r.kills().forEach((npc, n) -> partyKills.merge(npc, n, Math::max));
				}
			}
			final ColdLoop.Result[] spans = results;
			for (Map.Entry<Integer, Integer> kill : partyKills.entrySet())
			{
				final List<Integer> onStep = new ArrayList<>();
				for (int i = 0; i < members.size(); i++)
				{
					final ColdQuest.Task task = ColdLife.questFight(members.get(i), life);
					if ((results[i] != null) && (task != null) && task.hunts().stream().anyMatch(h -> h.monsters().contains(kill.getKey())))
					{
						onStep.add(i);
					}
				}
				for (int k = 0; k < kill.getValue(); k++)
				{
					final int nth = k + 1;
					final List<Integer> stood = onStep.stream().filter(i -> spans[i].kills().getOrDefault(kill.getKey(), 0) >= nth).toList();
					if (!stood.isEmpty())
					{
						questShares.get(stood.get(_random.nextInt(stood.size()))).merge(kill.getKey(), 1, Integer::sum);
					}
				}
			}
			// Zariche and Akamanah: the party's kills roll the drop once (not once per member), and a member still standing takes it up; from its next span
			// it is a bearer as a solo bot is (it leaves the party: no party for a bearer).
			final List<Integer> standing = new ArrayList<>();
			for (int i = 0; i < members.size(); i++)
			{
				if ((results[i] != null) && !results[i].died() && !holdsCursed(members.get(i)))
				{
					standing.add(i);
				}
			}
			if (!standing.isEmpty())
			{
				final int taker = standing.get(_random.nextInt(standing.size()));
				final ColdLoop.Result at = results[taker];
				cursedDrop(members.get(taker), partyKills.values().stream().mapToInt(Integer::intValue).sum(), at.x(), at.y(), at.z(), "its party", events.get(taker));
			}
		}
		for (int i = 0; i < members.size(); i++)
		{
			final ColdBot member = members.get(i);
			final ColdLoop.Result result = (results == null) ? null : results[i];
			if (result != null)
			{
				// What the span ran past the time this member had: the due bot had the budget; another member had its own time since its last span, less its debt.
				final long used = result.fightMs() + result.restMs() + result.walkMs() + result.searchMs();
				// Its own time since its last span (less what it owed, plus what it was owed) against what the party span used: an overrun is paid from
				// its next span, time it had and the party did not use is credited to it (no more than one span, so a long absence is not banked).
				final long had = (member == bot) ? budget : (Math.max(0L, now - member.getLastResolvedAt()) - member.getColdDebtMs());
				member.setColdDebtMs(Math.max(result.died() ? 0 : -budget, used - had)); // the fallen get no credit: their time went to the death
			}
			else if (member == bot)
			{
				member.setColdDebtMs(debtLeft);
			}
			final ColdSide side = sides[i];
			// The members spend the span on the due bot's clock; each one's own clock is evened out by the debt or credit above.
			applyFour(member, result, now, Math.max(0L, now - member.getLastResolvedAt()), huntedMs, life, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams, topLevel, events.get(i), zone, bodies[i], (side == null) ? null : side.pet(), (side == null) ? 1 : side.petOwnerShare(), (side == null) ? 0 : side.summonCrystal(), (side == null) ? 0 : side.summonUpkeepPerHour(), questShares.get(i), true, members.size());
		}
		// The party stays together: a member that moved to another spot (its spot ran dry) stands with the due bot, if both still hunt the zone.
		for (ColdBot member : members)
		{
			if ((member != bot) && ColdLife.isHunting(member.getActivity()) && ColdLife.isHunting(bot.getActivity()) && java.util.Objects.equals(member.getZone(), bot.getZone()))
			{
				member.setX(bot.getX());
				member.setY(bot.getY());
				member.setZ(bot.getZ());
			}
		}
	}

	/** Where and how a member starts a party span, on its body. */
	private interface PartyStart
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
		// The buffs each member gives the others, read from its own body.
		final List<List<org.l2jmobius.gameserver.model.skill.Skill>> gives = new ArrayList<>();
		for (ColdBot member : members)
		{
			final ColdMatchup plain = coldTable(member);
			gives.add((plain == null) ? List.of() : ColdParty.buffsOf(plain.body()));
		}
		final List<ColdParty.Member> going = new ArrayList<>();
		for (int i = 0; i < members.size(); i++)
		{
			final ColdBot member = members.get(i);
			final Map<Object, org.l2jmobius.gameserver.model.skill.Skill> given = new HashMap<>();
			for (int j = 0; j < members.size(); j++)
			{
				for (org.l2jmobius.gameserver.model.skill.Skill skill : gives.get(j))
				{
					// A buff for one member goes on the others; a party buff on everyone, its giver too.
					if ((j != i) || (skill.getTargetType() == org.l2jmobius.gameserver.model.skill.targets.TargetType.PARTY))
					{
						given.merge(skill.getAbnormalType(), skill, (a, b) -> (b.getAbnormalLevel() > a.getAbnormalLevel()) ? b : a);
					}
				}
			}
			final List<org.l2jmobius.gameserver.model.skill.Skill> buffsOn = new ArrayList<>(given.values());
			final ColdMatchup table = coldTable(member, coldReagents(member), buffsOn);
			if (table == null)
			{
				return List.of();
			}
			// One round of its buffs on the others: a buff for one member is cast on each, a party buff once.
			double buffMp = 0;
			long buffMs = 0;
			long every = Long.MAX_VALUE;
			for (org.l2jmobius.gameserver.model.skill.Skill skill : gives.get(i))
			{
				final int casts = (skill.getTargetType() == org.l2jmobius.gameserver.model.skill.targets.TargetType.PARTY) ? 1 : (members.size() - 1);
				buffMp += casts * org.l2jmobius.gameserver.managers.PhantomCombatActions.mpCost(table.body(), skill);
				buffMs += casts * ColdRotation.castMs(table.body(), skill);
				every = Math.min(every, skill.getAbnormalTime() * 1000L);
			}
			final org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass playerClass = org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass.getPlayerClass(member.getClassId());
			final boolean support = (playerClass != null) && org.l2jmobius.gameserver.managers.PhantomManager.roleForClass(playerClass).isSupport();
			sides[i] = coldSide(member, table.body());
			bodies[i] = table.body();
			going.add(new ColdParty.Member(table, starts.of(member, table, sides[i]), member.getClassId(), support, buffMp, buffMs, (every == Long.MAX_VALUE) ? 0 : every, () -> unshot(() -> coldTable(member, coldReagents(member), buffsOn))));
		}
		return going;
	}

	/**
	 * FPC-481: a hunting span that killed nothing says in the decision log why its searches came back empty (no live monster
	 * near it, all taken or fighting, out of level, too strong), so a zone where bots kill nothing can be told from a crowded one.
	 */
	private static void noKillsWhy(ColdLoop.PickTally tally, ColdLoop.Result result, ZoneCatalog.Zone zone, List<DecisionLog.Event> events)
	{
		if ((tally == null) || (result == null) || (zone == null) || (events == null) || (result.killCount() > 0) || (tally.emptySearches() <= 0))
		{
			return;
		}
		events.add(new DecisionLog.Event(null, "In " + zone.name() + " " + tally.describe()));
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
	 * What a 4.0 span earned goes where 2.0's span sends it (the purse, the bag or the town's stock, the gear it wears), its deaths are its own, and the
	 * planning of the life step runs as before. Solo ({@link #resolveFour}) and party ({@link #resolveFourParty}) spans alike.
	 */
	private void applyFour(ColdBot bot, ColdLoop.Result result, long now, long elapsed, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel, List<DecisionLog.Event> events, ZoneCatalog.Zone zone, Player deathBody, int[] petOut, double petOwnerShare, int summonCrystal, double summonUpkeepPerHour, Map<Integer, Integer> questShare, boolean party, int partySize)
	{
		boolean spanDied = false; // the span's death, as ColdLife.died took it
		long huntAdena = 0L;
		double kills = 0;
		if (result != null)
		{
			kills = result.killCount();
			huntAdena = creditFour(bot, result, now, huntedMs, life, economyParams, expToNextLevel, maxLevel, targetLevel, directorParams, topLevel, events, zone, petOut, petOwnerShare, summonCrystal, summonUpkeepPerHour);
			events.add(new DecisionLog.Event("hunt4", "Hunted " + DecisionLog.num((long) kills) + " monsters in " + zone.name() + " (" + (result.fightMs() / 1000) + " s fighting, " + (result.restMs() / 1000) + " s resting, " + (result.searchMs() / 1000) + " s searching)"));
			for (double restored : result.revives())
			{
				// Raised by a party member: the death and the death penalty's chance as any death, less the experience the raise gave back.
				ColdLife.raisedInParty(bot, restored, life, events);
				deathPenalty(bot, deathBody, events);
			}
			if (result.died())
			{
				bot.setSimHp(-1);
				bot.setSimMp(-1);
				// A death takes its buffs, charges and servitor, and may raise its death penalty.
				deathPenalty(bot, deathBody, events);
				bot.setCarriedState(CarriedState.NONE.withPenalty(bot.getCarriedState().penalty()));
				spanDied = ColdLife.died(bot, zone, now, life, events, ""); // false when no town takes it in: then it has not died
			}
			else if (result.dry() && (zone.spots().size() > 1))
			{
				// A spot that ran dry (most of the span went on searching): it picks another spot of its zone.
				final ZoneCatalog.Point next = zone.spots().get(_random.nextInt(zone.spots().size()));
				bot.setX(next.x());
				bot.setY(next.y());
				bot.setZ(next.z());
				events.add(new DecisionLog.Event("spot-dry", "Its spot in " + zone.name() + " ran dry, so it moves to another"));
			}
			if (!spanDied && (life != null))
			{
				ColdLife.zoneHunted(bot, zone, kills, huntedMs, now, life, events); // a zone with nothing it can fight is left (FPC-438)
			}
			assignWanted(bot, bot.getLevel(), now, events);
			if (!party && (life != null))
			{
				ColdLife.sowAndHarvest(bot, kills, life, events); // its seeds sown on those kills and the crops harvested
			}
		}
		if ((result != null) && (life != null))
		{
			// Zariche and Akamanah: its real kills roll the drop as live kills do (a cold kill has no killer, so the server's own roll never fires for it).
			// Before the next decision, so a bearer's duels are with the bots of the zone it hunted, where it hunted. A party's kills roll once in resolveFourParty.
			if (!party)
			{
				cursedSpan(bot, kills, huntedMs, spanDied, life, now, events);
			}
		}
		if ((result != null) && (life != null))
		{
			final ColdQuest.Task questFight = ColdLife.questFight(bot, life);
			if (questFight != null)
			{
				// The class quest's hunt: its real kills roll the script's drops; monsters the script spawns at the bot's feet have no spawn to kill,
				// shortcut: so those are drawn from the ground's mix by its kill count (as 2.0 does), upgrade by fighting their matchup rows.
				// In a party a kill rolls the quest's drop for one member on that step (questShare, the server's party rule).
				final List<Integer> killed = new ArrayList<>();
				((questShare != null) ? questShare : result.kills()).forEach((npc, n) -> killed.addAll(java.util.Collections.nCopies(n, npc)));
				ColdLife.questKills(bot, ColdLife.questDrawn(bot, questFight, life.catalog()) ? ColdQuest.sample(questFight, kills, _random) : killed, life, events);
			}
			ColdLife.questHunted(bot, huntedMs, now, life, events); // a walked quest that stopped moving finishes on the timer (FPC-434)
			// Its starter quests move along by the same kills, drawn from the zone's mix as on 2.0 (the quest monsters added to a zone for quests have no
			// spawn to kill). In a party each member stood for the whole party's kills, so a member counts its share of them, as a party drop goes to one member.
			if (kills > 0)
			{
				ColdLife.huntQuests(bot, kills / Math.max(1, partySize), life, events);
			}
		}
		final long shoppedBefore = bot.getShoppedAt();
		ColdLife.advance(bot, now, elapsed, life, events);
		if (bot.getShoppedAt() != shoppedBefore)
		{
			buyColdPetFood(bot, events); // its pet's food with the rest of its town shopping
			buyColdStriderFood(bot, events); // and its strider's
			buyColdSpices(bot, life, events); // and the Beast Farm spices, when it hunts there and they pay
		}
		bot.getDecisions().addTick(now, events);
		bot.addHunting(kills, huntAdena);
		titheHunting(bot, huntAdena);
		bot.setLastResolvedAt(now);
		bot.setNextResolveAt(now + _config.resolveIntervalMs());
		bot.setUpdatedAt(now);
		_dao.update(bot);
	}

	/** Its clan's share of what a 4.0 span earned (a hunting span, applyFour, or a clan quest's span, ClanQuestHost), as on 2.0. */
	private void titheHunting(ColdBot bot, long huntAdena)
	{
		final LivingClans titheTo = _clans;
		if ((titheTo != null) && (huntAdena > 0))
		{
			bot.setAdena(bot.getAdena() - titheTo.tithe(bot, huntAdena, bot.getAdena()));
		}
	}

	/**
	 * A death's chance to raise its death penalty (Player.calculateDeathPenaltyBuffLevel: DeathPenaltyChance, scaled by its REDUCE_DEATH_PENALTY_BY_MOB, never
	 * while it has Lucky).
	 * @param body its body (null: no roll)
	 */
	private void deathPenalty(ColdBot bot, Player body, List<DecisionLog.Event> events)
	{
		if ((body != null) && !body.isLucky() && (_random.nextInt(100) < (org.l2jmobius.gameserver.config.PlayerConfig.DEATH_PENALTY_CHANCE * body.calcStat(org.l2jmobius.gameserver.model.stats.Stat.REDUCE_DEATH_PENALTY_BY_MOB, 1))))
		{
			bot.setCarriedState(bot.getCarriedState().withPenalty(Math.min(DEATH_PENALTY_MAX, bot.getCarriedState().penalty() + 1)));
			events.add(new DecisionLog.Event(null, "Its death penalty is now level " + bot.getCarriedState().penalty()));
		}
	}

	/**
	 * What a 4.0 span earned and used goes on the bot's row as hunting puts it (applyFour, and a clan quest's spans: ClanQuestHost): experience with the
	 * director's pressure, SP, the newbie reward, adena drops, shots fired (and their demand), potions, pet, crystals and reagents used, items found (gear it
	 * may wear, the rest to its bag or the town's stock), where it stands, HP, MP and carried buffs.
	 * @param zone the hunting zone, or null for a span that is not its hunting (a clan quest's ground): its zone rates (kill, income, shots and potions an
	 *        hour, reagent needs) are then left as its hunting set them
	 * @return the adena it earned (drops, and the worth of what it found)
	 */
	private long creditFour(ColdBot bot, ColdLoop.Result result, long now, long huntedMs, ColdLife.Context life, ColdEconomy.Params economyParams, IntToLongFunction expToNextLevel, int maxLevel, int targetLevel, PopulationDirector.Params directorParams, int topLevel, List<DecisionLog.Event> events, ZoneCatalog.Zone zone, int[] petOut, double petOwnerShare, int summonCrystal, double summonUpkeepPerHour)
	{
		final double kills = result.killCount();
		if (zone != null)
		{
			bot.reseedRatesFor(zone.name()); // another zone than the averages came from: they start fresh
		}
		long huntAdena = 0L;
		// Experience: the server's own per kill, with the director's pressure and the named bots' bonus as 2.0 applied them.
		final double exp = result.exp() * PopulationDirector.pressure(bot.getLevel(), targetLevel, directorParams) * ColdSeedPlan.expBonus(bot.getName(), bot.getLevel(), topLevel);
		final int levelBefore = bot.getLevel();
		addExp(bot, Math.round(exp), expToNextLevel, maxLevel);
		if (bot.getLevel() > levelBefore)
		{
			events.add(new DecisionLog.Event(null, "Reached level " + bot.getLevel() + " while hunting"));
		}
		if (_travelConfig.skillTraining() && (result.sp() > 0))
		{
			bot.setSp(Math.min(ColdEconomy.MAX_ADENA, bot.getSp() + Math.round(result.sp())));
		}
		// The newbie reward and the purse: the shots it fired, the adena its kills dropped.
		final ColdEconomy.State before = new ColdEconomy.State(bot.getAdena(), bot.getSoulshots(), bot.getPotions(), bot.getGearTier(), bot.isRewardClaimed(), bot.getGoal());
		final ColdEconomy.State after = ColdEconomy.accrue(before, bot.getLevel(), 0L, economyParams.withKillsPerMinute(0.0), -1.0, events, LivingSupplies.isMystic(bot.getClassId()));
		huntAdena = result.drops().getOrDefault(org.l2jmobius.gameserver.model.itemcontainer.Inventory.ADENA_ID, 0L);
		bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, after.adena() + huntAdena));
		bot.setSoulshots(Math.max(0L, after.soulshots() - result.shots()));
		bot.setRewardClaimed(after.rewardClaimed());
		EconomyLedger.get().money(EconomyLedger.Flow.ADENA_DROPS, bot.getLevel(), null, huntAdena, now);
		if (kills > 0)
		{
			final int shot = shotOf(bot, (_combat != null) ? _combat.tierStep() : _config.gearTierLevelStep());
			final ShotCrafting.Recipe recipe = ShotCrafting.byShot(shot);
			// What it would have fired with shots in its bag, not only what it fired: a bot hunting without (nobody sells its grade)
			// still asks for them, or no crafter ever learns the recipe and the shelf stays empty (as 2.0's recordShotDemand).
			final double perKill = (bot.getShotsPerKill() > 0.0) ? bot.getShotsPerKill() : economyParams.soulshotsPerKill();
			final long wanted = bot.isRewardClaimed() ? Math.max(result.shots(), Math.round(kills * Math.max(0.0, perKill))) : result.shots();
			_shotDemand.record((recipe == null) ? bot.getTown() : recipe.saleTown(), shot, result.shots(), wanted, now);
			if ((zone != null) && (!ColdBot.smoothRates() || ((result.shots() > 0.0) && (bot.getSoulshots() > 0L)))) // a span without shots, or one that emptied the bag (ColdLoop caps the shots by it), says too little about shots a kill
	{
		bot.mixShotsPerKill(result.shots() / kills, huntedMs / 3_600_000.0); // a running average, so one short span cannot swing the shot stock
	}
			ColdLife.useArrows(bot, kills, result.shots() / kills);
		}
		bot.drinkPotions(result.potions());
		if (petOut != null)
		{
			tendColdPet(bot, petOut, petOwnerShare, PopulationDirector.pressure(bot.getLevel(), targetLevel, directorParams) * ColdSeedPlan.expBonus(bot.getName(), bot.getLevel(), topLevel), result, events);
		}
		if ((result.crystalItem() != 0) && (result.crystals() > 0))
		{
			bot.getItems().remove(result.crystalItem(), Math.min(result.crystals(), bot.getItems().carried().getOrDefault(result.crystalItem(), 0L)));
		}
		// The reagents and cubic crystals its skills consumed leave its bag.
		final Map<Integer, Double> needs = new TreeMap<>();
		for (Map.Entry<Integer, Double> item : result.items().entrySet())
		{
			final long carried = bot.getItems().carried().getOrDefault(item.getKey(), 0L);
			final long used = Math.min(carried, Math.round(item.getValue()));
			if (used > 0)
			{
				bot.getItems().remove(item.getKey(), used);
			}
			if (zone != null)
	{
		needs.merge(item.getKey(), item.getValue() / Math.max(1e-9, huntedMs / 3_600_000.0), Double::sum);
	}
		}
		// A summoner restocks for what its servitor uses an hour: what it really used, never less than its upkeep (so one out of crystals buys again).
		if ((zone != null) && (summonCrystal != 0) && (summonUpkeepPerHour > 0))
		{
			final double used = (result.crystalItem() == summonCrystal) ? (result.crystals() / Math.max(1e-9, huntedMs / 3_600_000.0)) : 0;
			needs.merge(summonCrystal, Math.max(used, summonUpkeepPerHour), Double::sum);
		}
		// A skill reagent it carries none of: what the same hunt would use with them in its bag (its stock follows it, so it buys some).
		final double hours = Math.max(1e-9, huntedMs / 3_600_000.0);
		if (zone != null)
		{
			needs.putAll(reagentProbe(bot, zone, kills, huntedMs, needs.keySet()));
			bot.setCrystalNeeds(needs);
			bot.mixPotionUse(result.potions() / hours, hours); // the supply rates are a running average over about an hour of hunting
			bot.mixPotionRate(result.potionsWanted() / hours, hours);
			bot.tallyCold(result.killCount(), result.fightMs(), result.restMs(), result.walkMs(), result.searchMs());
			bot.tallyColdKills(result.kills()); // 3.0: its stock follows what its fights reached for, with or without one in the bag
			bot.mixKillRate(kills / Math.max(1e-9, huntedMs / 60_000.0), hours);
		}
		// The items its kills dropped: gear it may wear, the rest to its bag (or the town's stock, or its loot's worth).
		final long worthBefore = bot.getItemsWorth();
		final List<Integer> gearFound = new ArrayList<>();
		final Map<Integer, Long> found = new TreeMap<>();
		for (Map.Entry<Integer, Long> drop : result.drops().entrySet())
		{
			if (drop.getKey() == org.l2jmobius.gameserver.model.itemcontainer.Inventory.ADENA_ID)
			{
				continue;
			}
			if ((_gear != null) && (life.gear() != null) && (life.gear().items().piece(drop.getKey()) != null))
			{
				for (long n = 0; n < drop.getValue(); n++)
				{
					gearFound.add(drop.getKey());
				}
			}
			else
			{
				found.merge(drop.getKey(), drop.getValue(), Long::sum);
			}
		}
		if (!gearFound.isEmpty())
		{
			final long sold = ColdLife.findDrops(bot, gearFound, life, events);
			bot.setLoot(Math.min(ColdEconomy.MAX_ADENA, bot.getLoot() + sold));
			huntAdena += sold;
		}
		if (!found.isEmpty())
		{
			if (life.storage() != null)
			{
				ColdLife.pickUp(bot, found, life, events);
			}
			else if (_townStockShops && (bot.getTown() != null))
			{
				final String town = bot.getTown();
				found.forEach((itemId, count) ->
				{
					_townStock.add(town, bot.getId(), itemId, count);
					EconomyLedger.get().move(EconomyLedger.Move.HUNTED, town, itemId, count, 0L, now);
				});
			}
		}
		huntAdena += Math.max(0L, bot.getItemsWorth() - worthBefore);
		if (zone != null)
		{
			bot.mixIncomeRate(huntAdena / hours, hours);
		}
		// Where it stands now, and what it carries into the next span.
		bot.setX(result.x());
		bot.setY(result.y());
		bot.setZ(result.z());
		bot.setSimHp(result.hp());
		bot.setSimMp(result.mp());
		if (result.killCount() > 0)
		{
			bot.setCarriedState(result.state().withPenalty(bot.getCarriedState().penalty())); // its charges, self buffs and servitor as its hunting leaves them
		}
		return huntAdena;
	}

	/** Adds experience to a bot's row, through its level-ups, never past the max level. */
	private static void addExp(ColdBot bot, long exp, IntToLongFunction expToNextLevel, int maxLevel)
	{
		long into = bot.getExpIntoLevel() + Math.max(0L, exp);
		int level = bot.getLevel();
		while (level < maxLevel)
		{
			final long need = expToNextLevel.applyAsLong(level);
			if ((need <= 0) || (into < need))
			{
				break;
			}
			into -= need;
			level++;
		}
		bot.setLevel(level);
		bot.setExpIntoLevel((level >= maxLevel) ? 0L : into);
	}

	/**
	 * The experience multiplier a cold bot's hunting gets (the population director's pressure and the named bots' bonus), for the same bot's kill experience
	 * while it is live, so hot and cold stay matched with them on. Read by the server's kill reward (solo and the bot's own party share).
	 * @param player the character that earns the experience
	 * @return the multiplier, 1 for anyone but a live Living Population bot (a real player or an autopilot character)
	 */
	public double hotExpMultiplier(Player player)
	{
		final long id = PhantomManager.getInstance().livingBotIdOf(player);
		final ColdBot bot = (id > 0) ? botById(id) : null;
		if (bot == null)
		{
			return 1.0;
		}
		final int level = player.getLevel();
		return PopulationDirector.pressure(level, _targetLevel, _config.directorParams()) * ColdSeedPlan.expBonus(bot.getName(), level, _topLevel);
	}

	/** @return the monster types a bot's class quest hunt wants (none when it is not on one) */
	private java.util.Set<Integer> questPrefer(ColdBot bot)
	{
		final ColdQuest.Data quests = _quests;
		if (quests == null)
		{
			return java.util.Set.of();
		}
		final ColdQuest.Task task = (bot.getQuestSkipAt() > 0L) ? null : ColdQuest.current(quests, ColdLife.questState(bot, quests)); // its class quest, or its pet quest (none while a stalled one runs on the timer, FPC-434)
		return ((task != null) && task.hunt() && (task.ground() != null) && !ColdLife.questOnSpot(task, _catalog)) ? task.ground().counts().keySet() : java.util.Set.of();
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
	private void payOwner(long id, long adena)
	{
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
		return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-shotdemand.txt");
	}

	/** @return the file that keeps each area's busy hours across restarts, next to the snapshot */
	private Path busyHoursFile()
	{
		return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-busyhours.txt");
	}

	private final Object _busyLock = new Object(); // one load or save at a time
	private boolean _busyLoaded; // false after a load that threw: the file on disk may be good, so a save must not replace it with an empty record

	private void loadBusyHours()
	{
		synchronized (_busyLock)
		{
			try
			{
				final Path file = busyHoursFile();
				if (Files.exists(file))
				{
					LOGGER.info("LivingPopulation: restored " + _crowd.decode(Files.readString(file, StandardCharsets.UTF_8)) + " busy-hour records.");
				}
				_busyLoaded = true;
			}
			catch (Exception e)
			{
				_busyLoaded = false;
				LOGGER.log(Level.WARNING, "LivingPopulation: could not read the busy hours file, so it is left alone and not saved over: " + e.getMessage(), e);
			}
		}
	}

	/** Saves the busy hours (only the finished days; the hour being collected is lost on a restart): to a temp file, then moved into place. Nothing is written while there are none. */
	private void saveBusyHours()
	{
		synchronized (_busyLock)
		{
			if (!_busyLoaded)
			{
				return;
			}
			try
			{
				final String text = _crowd.encode();
				final Path file = busyHoursFile();
				if (text.isEmpty() && !Files.exists(file))
				{
					return;
				}
				if (file.getParent() != null)
				{
					Files.createDirectories(file.getParent());
				}
				final Path temp = file.resolveSibling(file.getFileName() + ".tmp");
				Files.write(temp, text.getBytes(StandardCharsets.UTF_8));
				try
				{
					Files.move(temp, file, java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				}
				catch (java.nio.file.AtomicMoveNotSupportedException e)
				{
					Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not save the busy hours: " + e.getMessage(), e);
			}
		}
	}

	private Path raidTimersFile()
	{
		return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-raids.txt");
	}

	private Path raidStatsFile()
	{
		return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-raidstats.txt");
	}

	private void loadRaidStats()
	{
		try
		{
			if ((_raids != null) && Files.exists(raidStatsFile()))
			{
				_raids.stats().decode(Files.readString(raidStatsFile(), StandardCharsets.UTF_8));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the raid stats: " + e.getMessage(), e);
		}
	}

	/** Saves how each boss has gone, and writes it as JSON next to the snapshot for the monitor (most out-of-line bosses first). */
	private void saveRaidStats()
	{
		try
		{
			if (_raids != null)
			{
				Files.write(raidStatsFile(), _raids.stats().encode().getBytes(StandardCharsets.UTF_8));
				Files.write(raidStatsFile().resolveSibling("LivingPopulation-raidstats.json"), _raids.stats().toJson().getBytes(StandardCharsets.UTF_8));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the raid stats: " + e.getMessage(), e);
		}
	}

	private void loadRaidTimers()
	{
		try
		{
			if ((_raids != null) && Files.exists(raidTimersFile()))
			{
				_raids.decode(Files.readString(raidTimersFile(), StandardCharsets.UTF_8));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the raid boss timers: " + e.getMessage(), e);
		}
	}

	private void saveRaidTimers()
	{
		try
		{
			if (_raids != null)
			{
				Files.write(raidTimersFile(), _raids.encode(LivingClock.now()).getBytes(StandardCharsets.UTF_8));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the raid boss timers: " + e.getMessage(), e);
		}
	}

	/** Reads the raid bosses of the configured levels from the game data, once: their stats, drops and spawn. */
	private void ensureRaidBosses()
	{
		if (_raidBossesLoaded)
		{
			return;
		}
		final RaidDirector.Config config = _raidConfig;
		final Map<Integer, org.l2jmobius.gameserver.model.spawns.Spawn> spawns = org.l2jmobius.gameserver.managers.RaidBossSpawnManager.getInstance().getSpawns();
		if ((spawns == null) || spawns.isEmpty())
		{
			return; // the world has not loaded its bosses yet; look again next tick
		}
		_raidBossesLoaded = true;
		final List<RaidDirector.BossInfo> bosses = new ArrayList<>();
		for (NpcTemplate template : NpcData.getInstance().getTemplates(t -> (t.isType("RaidBoss") || (config.sync() && config.botGrandBosses() && RaidDirector.GRAND_BOSSES.contains(t.getId()))) && (foughtLevel(t) >= config.minLevel()) && (foughtLevel(t) <= config.maxLevel()) && !config.excluded().contains(t.getId()) && (config.questBosses() || !RaidDirector.QUEST_BOSSES.contains(t.getId()))))
		{
			final boolean grand = RaidDirector.GRAND_BOSSES.contains(template.getId());
			final GrandBossEntry.Rule entry = GrandBossEntry.of(template.getId());
			if ((entry != null) && (NpcData.getInstance().getTemplate(entry.foughtAs()) == null))
			{
				continue; // the npc it is fought as is not in the game data
			}
			final org.l2jmobius.gameserver.model.spawns.Spawn spawn = grand ? null : spawns.get(template.getId());
			final org.l2jmobius.gameserver.model.StatSet grandInfo = grand ? org.l2jmobius.gameserver.managers.GrandBossManager.getInstance().getStatSet(template.getId()) : null;
			if ((spawn == null) && (grandInfo == null))
			{
				continue;
			}
			// A grand boss's respawn is its script's (world sync only); its place is the one the grand boss manager keeps.
			final long minMs = grand ? 0L : spawn.getRespawnMinDelay();
			final long maxMs = grand ? 0L : spawn.getRespawnMaxDelay();
			final ZoneCatalog.Point at = ((entry != null) && (entry.at() != null)) ? new ZoneCatalog.Point(entry.at()[0], entry.at()[1], entry.at()[2]) : grand ? new ZoneCatalog.Point(grandInfo.getInt("loc_x", 0), grandInfo.getInt("loc_y", 0), grandInfo.getInt("loc_z", 0)) : new ZoneCatalog.Point(spawn.getX(), spawn.getY(), spawn.getZ());
			bosses.add(bossInfo(template, at, (minMs + maxMs) / 2, Math.max(0L, (maxMs - minMs) / 2), RaidDirector.QUEST_BOSSES.contains(template.getId()) ? RaidDirector.Kind.QUEST : RaidDirector.Kind.WORLD, 0L, List.of(), 0.0, 0, config));
		}
		if (config.questBosses())
		{
			// The script's wait after a kill (Q604 L274-277, the same in Q610/Q616 L162-166, Q625 L312-315): getRandom(43200000 x RaidMinRespawnMultiplier, 129600000 x RaidMaxRespawnMultiplier).
			final long altarMin = (long) (43_200_000L * org.l2jmobius.gameserver.config.NpcConfig.RAID_MIN_RESPAWN_MULTIPLIER);
			final long altarMax = (long) (129_600_000L * org.l2jmobius.gameserver.config.NpcConfig.RAID_MAX_RESPAWN_MULTIPLIER);
			for (Altar altar : ALTARS.values())
			{
				final NpcTemplate template = NpcData.getInstance().getTemplate(altar.boss());
				if ((template != null) && !config.excluded().contains(altar.boss()))
				{
					bosses.add(bossInfo(template, new ZoneCatalog.Point(altar.at().getX(), altar.at().getY(), altar.at().getZ()), (altarMin + altarMax) / 2, (altarMax - altarMin) / 2, RaidDirector.Kind.ALTAR, ALTAR_DESPAWN_MS, List.of(), 0.0, 0, config));
				}
			}
			bosses.addAll(sepulcherBosses(config));
		}
		_raids.setBosses(bosses);
		LOGGER.info("LivingPopulation: " + bosses.size() + " raid bosses of level " + config.minLevel() + " to " + config.maxLevel() + " are open to cold raid parties.");
	}

	private RaidDirector.BossInfo bossInfo(NpcTemplate template, ZoneCatalog.Point at, long delayMs, long randomMs, RaidDirector.Kind kind, long limitMs, List<RaidPlanner.Boss> waves, double waveExp, int boxKills, RaidDirector.Config config)
	{
		// A lair boss may be fought as another npc (Frintezza as the strong Scarlet): its numbers, minions, drops and experience are that npc's.
		final GrandBossEntry.Rule rule = GrandBossEntry.of(template.getId());
		final NpcTemplate fought = ((rule == null) || (NpcData.getInstance().getTemplate(rule.foughtAs()) == null)) ? template : NpcData.getInstance().getTemplate(rule.foughtAs());
		final List<RaidLoot.Group> groups = new ArrayList<>();
		if (fought.getDropGroups() != null)
		{
			for (DropGroupHolder group : fought.getDropGroups())
			{
				final List<RaidLoot.Entry> entries = new ArrayList<>();
				for (DropHolder drop : group.getDropList())
				{
					if (drop.isDisplayOnly())
					{
						continue;
					}
					entries.add(new RaidLoot.Entry(drop.getItemId(), drop.getChance(), drop.getMin(), drop.getMax()));
				}
				groups.add(new RaidLoot.Group(group.getChance(), entries));
			}
		}
		if (fought.getDropList() != null)
		{
			for (DropHolder drop : fought.getDropList())
			{
				if (drop.isDisplayOnly())
				{
					continue;
				}
				groups.add(new RaidLoot.Group(drop.getChance(), List.of(new RaidLoot.Entry(drop.getItemId(), 100.0, drop.getMin(), drop.getMax()))));
			}
		}
		return new RaidDirector.BossInfo(template.getId(), template.getName(), fought.getLevel(), fought.getBaseHpMax(), fought.getBasePDef(), fought.getBaseMDef(), fought.getBasePAtk(), fought.getBaseMAtk(), fought.getBasePAtkSpd(), at, delayMs, randomMs, groups, fought.getExp(), fought.getSP(), strikes(fought, config.planner().skillSeconds()), kind, limitMs, waves, waveExp, boxKills);
	}

	/** @return the level of the npc a boss is fought as (Frintezza: the strong Scarlet van Halisha) */
	private static int foughtLevel(NpcTemplate template)
	{
		final GrandBossEntry.Rule entry = GrandBossEntry.of(template.getId());
		final NpcTemplate fought = (entry == null) ? template : NpcData.getInstance().getTemplate(entry.foughtAs());
		return (fought == null) ? template.getLevel() : fought.getLevel();
	}

	/**
	 * @return {@link #raidStrikes} with the boss's body on cold sim 4.0 (its skills' cycle as the server times it), 2.0's template timing otherwise. On 4.0 the
	 *         list is built on first read (when the boss is first planned or measured), so the first director tick does not build every boss's body at once.
	 */
	private List<RaidPlanner.Strike> strikes(NpcTemplate template, double skillSeconds)
	{
		if (_coldModel != 4)
		{
			return raidStrikes(template, skillSeconds, null);
		}
		return new java.util.AbstractList<>()
		{
			private List<RaidPlanner.Strike> _built;

			private List<RaidPlanner.Strike> built()
			{
				synchronized (ColdBody.class)
				{
					if (_built == null)
					{
						_built = raidStrikes(template, skillSeconds, _raidBossBodies.computeIfAbsent(template.getId(), RaidHost::bossBody));
					}
					return _built;
				}
			}

			@Override
			public RaidPlanner.Strike get(int index)
			{
				return built().get(index);
			}

			@Override
			public int size()
			{
				return built().size();
			}
		};
	}

	/**
	 * A boss a quest script summons at its altar, as the script spawns it.
	 * @param quest the script; @param at where it spawns the boss; @param totem the npc that stands at the altar while it is free (0: none, the altar is free
	 *            while no boss of that id stands in the world); @param respawnVar the global variable that holds the script's wait after a kill; @param timer
	 *            the quest timer the script starts on the boss's spawn (onSpawn), cancelled when the director takes the boss out (null: none)
	 */
	private record Altar(int boss, int quest, Location at, int totem, Location totemAt, String respawnVar, String timer)
	{
	}

	/** Q604 L60/L265/L277/L297, Q610 L39/L67/L166/L239-241, Q616 L39/L67/L166/L239-241, Q625 L66/L303/L315/L329. */
	private static final Map<Integer, Altar> ALTARS = Map.of( //
		25290, new Altar(25290, 604, new Location(186320, -43904, -3175), 0, null, "DAIMON_THE_WHITE_EYED_RESPAWN_TIME", "DESPAWN"), //
		25316, new Altar(25316, 610, new Location(104825, -36926, -1136), 31560, new Location(105452, -36775, -1050, 34000), "Q00610_respawn", null), //
		25306, new Altar(25306, 616, new Location(142528, -82528, -6496), 31558, new Location(142368, -82512, -6487, 58000), "Q00616_respawn", null), //
		25296, new Altar(25296, 625, new Location(158240, -121536, -2222), 0, null, "ICICLE_EMPEROR_BUMBALUMP_RESPAWN_TIME", "NPC_TALK"));

	/**
	 * The scripts' timer on a summoned altar boss: 1,200,000 ms (Q604 L265 DESPAWN, Q610/Q616 L241 despawn_*, Q625 L303 NPC_TALK; Q625's timer only speaks,
	 * the script never takes its boss out), used as the longest fight.
	 */
	private static final long ALTAR_DESPAWN_MS = 1_200_000L;

	/** The Four Sepulchers' manager zones by sepulcher 1-4 (FourSepulchers.java L124-135: Conqueror, Emperor, Great Sages, Judge). */
	private static final int[] HALL_ZONES = { 200221, 200222, 200224, 200223 };

	/** The npcs the director summoned (ALTAR and SEPULCHER bosses) by id, while they stand in the world. */
	private final Map<Integer, Npc> _summons = new java.util.concurrent.ConcurrentHashMap<>();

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
		final Map<Integer, java.util.TreeMap<Integer, List<int[]>>> rooms = new HashMap<>(); // sepulcher -> wave -> spawns {npc, x, y, z}
		try
		{
			final org.w3c.dom.Document doc = javax.xml.parsers.DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(new java.io.File(org.l2jmobius.gameserver.config.ServerConfig.DATAPACK_ROOT, "data/scripts/ai/areas/ImperialTomb/FourSepulchers/FourSepulchers.xml"));
			final org.w3c.dom.NodeList list = doc.getElementsByTagName("spawn");
			for (int i = 0; i < list.getLength(); i++)
			{
				final org.w3c.dom.Element e = (org.w3c.dom.Element) list.item(i);
				rooms.computeIfAbsent(Integer.parseInt(e.getAttribute("sepulcherId")), k -> new java.util.TreeMap<>()).computeIfAbsent(Integer.parseInt(e.getAttribute("wave")), k -> new ArrayList<>()).add(new int[] { Integer.parseInt(e.getAttribute("npcId")), Integer.parseInt(e.getAttribute("x")), Integer.parseInt(e.getAttribute("y")), Integer.parseInt(e.getAttribute("z")) });
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read FourSepulchers.xml; no cold sepulcher runs: " + e.getMessage(), e);
			return List.of();
		}
		final List<RaidDirector.BossInfo> out = new ArrayList<>();
		for (int sepulcher = 1; sepulcher <= Sepulchers.BOSSES.size(); sepulcher++)
		{
			final int bossId = Sepulchers.BOSSES.get(sepulcher - 1);
			final java.util.TreeMap<Integer, List<int[]>> waves = rooms.get(sepulcher);
			final NpcTemplate template = NpcData.getInstance().getTemplate(bossId);
			if ((waves == null) || (template == null) || config.excluded().contains(bossId))
			{
				continue;
			}
			ZoneCatalog.Point at = null;
			final List<RaidPlanner.Boss> fought = new ArrayList<>();
			double waveExp = 0.0;
			int boxKills = 0;
			for (Map.Entry<Integer, List<int[]>> wave : waves.entrySet())
			{
				if (wave.getValue().stream().anyMatch(spawn -> spawn[0] == bossId))
				{
					final int[] spawn = wave.getValue().stream().filter(x -> x[0] == bossId).findFirst().get();
					at = new ZoneCatalog.Point(spawn[1], spawn[2], spawn[3]);
					break; // the shadow's wave: the rooms before it are fought, the after-fight chests not
				}
				final Map<Integer, Integer> counts = new java.util.TreeMap<>();
				wave.getValue().forEach(spawn -> counts.merge(spawn[0], 1, Integer::sum));
				NpcTemplate sturdiest = null;
				for (int npc : counts.keySet())
				{
					final NpcTemplate t = NpcData.getInstance().getTemplate(npc);
					if ((t != null) && ((sturdiest == null) || (t.getBaseHpMax() > sturdiest.getBaseHpMax())))
					{
						sturdiest = t;
					}
				}
				if (sturdiest == null)
				{
					continue;
				}
				final List<RaidPlanner.Strike> others = new ArrayList<>();
				for (Map.Entry<Integer, Integer> c : counts.entrySet())
				{
					final NpcTemplate t = NpcData.getInstance().getTemplate(c.getKey());
					final int n = c.getValue() - ((t == sturdiest) ? 1 : 0);
					if ((t != null) && (n > 0))
					{
						others.add(new RaidPlanner.Strike(t.getBasePAtk(), n * Math.max(0.1, t.getBasePAtkSpd() / 500.0), false, n * t.getBaseHpMax()));
					}
					if (t != null)
					{
						waveExp += c.getValue() * (double) t.getExp();
					}
					boxKills += ((c.getKey() >= Sepulchers.BOX_MONSTER_MIN) && (c.getKey() <= Sepulchers.BOX_MONSTER_MAX)) ? c.getValue() : 0;
				}
				fought.add(new RaidPlanner.Boss(sturdiest.getId(), sturdiest.getBaseHpMax(), sturdiest.getBasePAtk(), Math.max(0.1, sturdiest.getBasePAtkSpd() / 500.0), others));
			}
			if (at != null)
			{
				// no respawn: a hall opens every hour; the wait at the stop beyond the director's checks is the pass hunt (ColdLife.sepulcherWaitMs)
				out.add(bossInfo(template, at, 0L, 0L, RaidDirector.Kind.SEPULCHER, 0L, fought, waveExp, boxKills, config));
			}
		}
		return out;
	}

	/** Takes every boss the director summoned out of the world (a stop or a reload), as a failed summon: the altar's totem comes back. */
	private void removeSummons()
	{
		for (int boss : List.copyOf(_summons.keySet()))
		{
			unsummon(boss, false);
		}
	}

	private static boolean standing(int npcId)
	{
		return World.getInstance().getVisibleObjects().stream().anyMatch(object -> (object.getId() == npcId) && (object instanceof Npc npc) && !npc.isDead());
	}

	private boolean summonable(RaidDirector.BossInfo boss)
	{
		if (_summons.containsKey(boss.id()) || standing(boss.id()))
		{
			return false; // one summon at a time: a player's (or the director's own) is up
		}
		final Altar altar = ALTARS.get(boss.id());
		if (altar != null)
		{
			// the script's own test (Q604 L297-305, Q625 L329-337; Q610/Q616: the totem stands only while no boss is summoned or waiting to respawn)
			return (System.currentTimeMillis() > org.l2jmobius.gameserver.managers.GlobalVariablesManager.getInstance().getLong(altar.respawnVar(), 0)) && ((altar.totem() == 0) || standing(altar.totem()));
		}
		final int sepulcher = Sepulchers.sepulcherOf(boss.id());
		if (sepulcher > 0)
		{
			final org.l2jmobius.gameserver.model.zone.ZoneType hall = org.l2jmobius.gameserver.managers.ZoneManager.getInstance().getZoneById(HALL_ZONES[sepulcher - 1]);
			return (hall != null) && hall.getPlayersInside().isEmpty(); // FourSepulchers.java L571-575: a hall with players in it is FULL
		}
		return false;
	}

	/**
	 * Spawns the boss first and takes the altar's totem away only once it stands; the director holds it only when all of that went through. A failure
	 * (the spawn, or a player who took the altar between the check and the spawn) leaves the totem standing and nothing registered.
	 */
	private boolean summon(RaidDirector.BossInfo boss)
	{
		if (!summonable(boss))
		{
			return false;
		}
		final Altar altar = ALTARS.get(boss.id());
		Npc npc = null;
		try
		{
			// shortcut: the boss is spawned by the director, not by the script's altar dialogue (or a sepulcher's rooms); the same spawn call and template the scripts use
			npc = org.l2jmobius.gameserver.model.script.Quest.addSpawn(boss.id(), boss.at().x(), boss.at().y(), boss.at().z(), 0, false, 0);
			if (npc == null)
			{
				return false;
			}
			final Npc ours = npc;
			// A player who talked to the totem since summonable() summoned the boss too (or took the totem): undo ours, theirs stands.
			// shortcut: a player talking to the totem in the instant between this check and the delete below is not ruled out (the script holds no lock to share); upgrade by a hook in the altar scripts.
			final boolean taken = World.getInstance().getVisibleObjects().stream().anyMatch(object -> (object != ours) && (object.getId() == boss.id()) && (object instanceof Npc other) && !other.isDead()) || ((altar != null) && (altar.totem() != 0) && !standing(altar.totem()));
			if (taken)
			{
				dropSpawn(altar, npc);
				return false;
			}
			if ((altar != null) && (altar.totem() != 0))
			{
				World.getInstance().getVisibleObjects().stream().filter(object -> (object.getId() == altar.totem()) && (object instanceof Npc)).toList().forEach(object -> ((Npc) object).deleteMe()); // as spawnAshutar (Q610 L238)
			}
			_summons.put(boss.id(), npc);
			return true;
		}
		catch (RuntimeException e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not summon " + boss.name() + " (" + boss.id() + "): " + e.getMessage(), e);
			if (npc != null)
			{
				dropSpawn(altar, npc);
			}
			return false;
		}
	}

	/** Takes a boss the director just spawned out again before it was registered: the script's timer on it is cancelled, the totem is left as it is. */
	private static void dropSpawn(Altar altar, Npc npc)
	{
		final org.l2jmobius.gameserver.model.script.Quest script = (altar == null) ? null : org.l2jmobius.gameserver.managers.ScriptManager.getInstance().getQuest(altar.quest());
		if ((script != null) && (altar.timer() != null))
		{
			script.cancelQuestTimer(altar.timer(), npc, null);
		}
		npc.deleteMe();
	}

	private void unsummon(int bossId, boolean killed)
	{
		final Npc npc = _summons.remove(bossId);
		if (npc == null)
		{
			return;
		}
		final Altar altar = ALTARS.get(bossId);
		final org.l2jmobius.gameserver.model.script.Quest script = (altar == null) ? null : org.l2jmobius.gameserver.managers.ScriptManager.getInstance().getQuest(altar.quest());
		if ((script != null) && (altar.timer() != null))
		{
			script.cancelQuestTimer(altar.timer(), npc, null);
		}
		final boolean dead = npc.isDead(); // killed in the world (a player): the script's onKill already set the wait and the totem's return
		if (!dead)
		{
			npc.deleteMe();
		}
		if ((altar == null) || dead)
		{
			return;
		}
		if (killed)
		{
			// what the script's onKill does (Q604 L274-277, Q610/Q616 L162-167, Q625 L312-315): the altar waits 12-36 hours (times the respawn multipliers)
			final long delay = org.l2jmobius.commons.util.Rnd.get((long) (43_200_000L * org.l2jmobius.gameserver.config.NpcConfig.RAID_MIN_RESPAWN_MULTIPLIER), (long) (129_600_000L * org.l2jmobius.gameserver.config.NpcConfig.RAID_MAX_RESPAWN_MULTIPLIER));
			if (altar.totem() == 0)
			{
				org.l2jmobius.gameserver.managers.GlobalVariablesManager.getInstance().set(altar.respawnVar(), System.currentTimeMillis() + delay);
			}
			else
			{
				org.l2jmobius.gameserver.managers.GlobalVariablesManager.getInstance().set(altar.respawnVar(), String.valueOf(System.currentTimeMillis() + delay));
				if (script != null)
				{
					script.startQuestTimer("spawn_npc", delay, null, null); // the totem comes back after the wait
				}
			}
		}
		else if ((altar.totem() != 0) && !standing(altar.totem()) && (System.currentTimeMillis() > org.l2jmobius.gameserver.managers.GlobalVariablesManager.getInstance().getLong(altar.respawnVar(), 0)))
		{
			// the ritual failed (the boss taken out alive, no wait running): the totem stands again at once (Q610/Q616 despawn_*, L144-148)
			org.l2jmobius.gameserver.model.script.Quest.addSpawn(altar.totem(), altar.totemAt().getX(), altar.totemAt().getY(), altar.totemAt().getZ(), altar.totemAt().getHeading(), false, 0, true);
		}
	}

	/**
	 * The grand boss scripts' own minion rules (ai/bosses): Queen Ant brings a dead nurse back after 10 s (QueenAnt.java NURSE_RESPAWN_DELAY_MILLIS) and a
	 * royal after 280-320 s (ROYAL_RESPAWN_BASE/VARIATION_SECONDS) while the server's own raid minion respawn (RaidMinionRespawnTime, 300 s) runs too: the
	 * first to fire brings it back, on average min(300, 280..320) = 295 s.
	 */
	private static final Map<Integer, Double> GRAND_BOSS_RESPAWN_SECONDS = Map.of(29003, 10.0, 29005, 295.0);

	/**
	 * Minions a grand boss's script spawns besides its template's privates, {npc id, count, respawn seconds}: Core's 10 Death Knights, 5 Doom Wraiths and
	 * 4 Susceptors back 60 s after each death (Core.java MINION_SPAWN_POINTS, MINION_RESPAWN_DELAY_MS); Orfen's 4 Raikel Leos, one back 360 s after each
	 * death (Orfen.java, MINION_RESPAWN_DELAY_MS). The lair bosses' first minions come once, with respawn 0 (see {@link RaidDirector#GRAND_BOSSES}).
	 */
	private static final Map<Integer, List<int[]>> GRAND_BOSS_SCRIPT_MINIONS = Map.of(29006, List.of(new int[] {29007, 10, 60}, new int[] {29008, 5, 60}, new int[] {29011, 4, 60}), 29014, List.of(new int[] {29016, 4, 360}),
		// Zaken's waves up to the fifth (Zaken.java TIMER_MINION_WAVES cycles 1 to 5: captains 29026, doll bladers 29023, vale masters 29024, zombies 29027); the later waves and the respawns are not played.
		29022, List.of(new int[] {29026, 7, 0}, new int[] {29023, 8, 0}, new int[] {29024, 7, 0}, new int[] {29027, 15, 0}),
		// Antharas's behemoths: 2 every 5 minutes (Antharas.java EVENT_SPAWN_MINION), 10 for a fight of 25 minutes; the multiplier of a big attack and the bombers are not played.
		29019, List.of(new int[] {29069, 10, 0}),
		// Baium's 5 archangels (Baium.java ARCHANGEL_SPAWN_LOCATIONS).
		29020, List.of(new int[] {29021, 5, 0}),
		// Keyed by the npc it is fought as: Frintezza's 4 demons (29050 x2, 29051 x2), 4 portraits (29048 x2, 29049 x2) and the weak Scarlet (29046) of the first stage.
		29047, List.of(new int[] {29050, 2, 0}, new int[] {29051, 2, 0}, new int[] {29048, 2, 0}, new int[] {29049, 2, 0}, new int[] {29046, 1, 0}));

	/**
	 * @return the HP a second one minion heals its boss by the boss's script: Queen Ant's nurses cast Heal Queen Ant (skill 4020, its Heal effect's power)
	 *         at her whenever she is hurt, one cast per hit time (QueenAnt.java EVENT_HEAL, every second, skipped while casting); 0 for any other minion
	 */
	private static double scriptHealPerSecond(int bossId, int minionId)
	{
		if ((bossId != 29001) || (minionId != 29003))
		{
			return 0.0;
		}
		final org.l2jmobius.gameserver.model.skill.Skill heal = org.l2jmobius.gameserver.data.xml.SkillData.getInstance().getSkill(4020, 1);
		if (heal == null)
		{
			return 0.0;
		}
		return healPower(heal) / Math.max(1.0, heal.getHitTime() / 1000.0);
	}

	/**
	 * @return a heal skill's Heal effect power. It lives in the effect handler (scripts, handlers.skill.effects.Heal), which has no getter: it is read from
	 *         its field (0 when it cannot be read, logged)
	 */
	static double healPower(org.l2jmobius.gameserver.model.skill.Skill heal)
	{
		double power = 0.0;
		for (org.l2jmobius.gameserver.model.effects.AbstractEffect effect : ColdHits.general(heal))
		{
			if (!effect.getClass().getSimpleName().equals("Heal"))
			{
				continue;
			}
			try
			{
				final java.lang.reflect.Field field = effect.getClass().getDeclaredField("_power");
				field.setAccessible(true);
				power = Math.max(power, field.getDouble(effect));
			}
			catch (ReflectiveOperationException | RuntimeException e)
			{
				LOGGER.warning("LivingPopulation: could not read the power of heal skill " + heal.getId() + " (" + effect.getClass().getSimpleName() + "): " + e.getMessage());
			}
		}
		return power;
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
		final List<RaidPlanner.Strike> strikes = new ArrayList<>();
		final boolean raid = template.isType("RaidBoss") || template.isType("GrandBoss");
		for (org.l2jmobius.gameserver.model.actor.holders.npc.MinionHolder minion : template.getParameters().getMinionList("Privates"))
		{
			final NpcTemplate minionTemplate = NpcData.getInstance().getTemplate(minion.getId());
			if ((minionTemplate != null) && (minion.getCount() > 0))
			{
				// A killed private comes back as the server brings it back (Attackable.doDie -> MinionList.onMinionDie): its NPC.ini CustomMinionsRespawnTime, else a
				// raid's RaidMinionRespawnTime; a boss script that respawns its own (Queen Ant's nurses and royals) overrides it.
				final double scripted = GRAND_BOSS_RESPAWN_SECONDS.getOrDefault(minion.getId(), -1.0);
				final double respawn = (scripted >= 0.0) ? scripted : org.l2jmobius.gameserver.config.NpcConfig.MINIONS_RESPAWN_TIME.containsKey(minion.getId()) ? org.l2jmobius.gameserver.config.NpcConfig.MINIONS_RESPAWN_TIME.get(minion.getId()) : (raid ? (org.l2jmobius.gameserver.config.NpcConfig.RAID_MINION_RESPAWN_TIMER / 1000.0) : 0.0);
				// A minion its boss's script keeps on healing (Queen Ant's nurses: disableCoreAI, heals only) does not hit.
				final double healEach = scriptHealPerSecond(template.getId(), minion.getId());
				strikes.add(new RaidPlanner.Strike((healEach > 0.0) ? 0.0 : minionTemplate.getBasePAtk(), minion.getCount() * Math.max(0.1, minionTemplate.getBasePAtkSpd() / 500.0), false, minion.getCount() * minionTemplate.getBaseHpMax(), respawn, minion.getCount() * healEach));
			}
		}
		// Minions a grand boss's script spawns on its own, beside the template's privates (ai/bosses Core, Orfen).
		for (int[] extra : GRAND_BOSS_SCRIPT_MINIONS.getOrDefault(template.getId(), List.of()))
		{
			final NpcTemplate minionTemplate = NpcData.getInstance().getTemplate(extra[0]);
			if (minionTemplate != null)
			{
				strikes.add(new RaidPlanner.Strike(minionTemplate.getBasePAtk(), extra[1] * Math.max(0.1, minionTemplate.getBasePAtkSpd() / 500.0), false, extra[1] * minionTemplate.getBaseHpMax(), extra[2], 0.0));
			}
		}
		strikes.addAll(skillStrikes(template, template.getBasePAtk(), template.getBaseMAtk(), skillSeconds, skill -> 1, false, (body == null) ? LivingPopulationManager::templateCycleSeconds : skill -> RaidPlanner.cycleMs(ColdRotation.reuseMs(body, skill), ColdRotation.castMs(body, skill)) / 1000.0));
		return strikes;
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
		final List<RaidPlanner.Strike> strikes = new ArrayList<>();
		for (org.l2jmobius.gameserver.model.skill.Skill skill : template.getSkills().values())
		{
			if (skill.isPassive() || !skill.isDamage() || (skill.getPower() <= 0.0))
			{
				continue;
			}
			final int users = count.applyAsInt(skill);
			if (users <= 0)
			{
				continue;
			}
			final double interval = Math.max(Math.max(1.0, skillSeconds), cycleSeconds.applyAsDouble(skill));
			if (skill.isMagic())
			{
				final double magic = (91.0 / 70.0) * Math.sqrt(Math.max(1.0, mAtk)) * skill.getPower();
				strikes.add(againstMDef ? new RaidPlanner.Strike(0.0, users / interval, skill.isAOE(), 0.0, 0.0, 0.0, magic) : new RaidPlanner.Strike(magic, users / interval, skill.isAOE()));
			}
			else
			{
				strikes.add(new RaidPlanner.Strike(pAtk + skill.getPower(), users / interval, skill.isAOE()));
			}
		}
		return strikes;
	}

	/** What the clan goals read and change in the world (Phase 3). */
	private final class ClanHost implements ClanGoalDirector.Host
	{
		private final ColdLife.Context _life;

		ClanHost(ColdLife.Context life)
		{
			_life = life;
		}

		@Override
		public ColdLife.Context life()
		{
			return _life;
		}

		@Override
		public RaidDirector raids()
		{
			return ((_life != null) && (_gear != null)) ? _raids : null;
		}

		@Override
		public long traderPrice(int itemId)
		{
			final ColdLife.Storage storage = _storage;
			return (storage == null) ? 0L : storage.traderPrice(itemId);
		}

		@Override
		public List<ClanGoals.Seller> stockSellers(int itemId)
		{
			final List<ClanGoals.Seller> sellers = new ArrayList<>();
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			if ((item == null) || (item.getReferencePrice() <= 0))
			{
				return sellers;
			}
			final long reserved = _requests.reserved(-1L).getOrDefault(itemId, 0L); // what players' requests set aside is never sold to a clan
			final long price = GearCrafting.stockPrice(item.getReferencePrice());
			for (String town : _townStock.totals().keySet())
			{
				final long count = _townStock.count(town, TownStock.TRADER, itemId) - reserved;
				if (count > 0L)
				{
					sellers.add(new ClanGoals.Seller(ClanGoals.Source.TOWN_STOCK, price, count, town));
				}
			}
			return sellers;
		}

		@Override
		public Object takeStock(String town, int itemId, long count)
		{
			// Only the trader's own stock: a hunter's crafted piece or a raider's share in the same town stays theirs. The trader paid
			// for it once, so what the clan pays for it leaves the bot economy, as a player's purchase from the stores does.
			return _townStock.take(town, TownStock.TRADER, itemId, count);
		}

		@Override
		@SuppressWarnings("unchecked")
		public void restoreStock(Object receipt)
		{
			if (receipt instanceof List<?> taken)
			{
				_townStock.restore((List<TownStock.Listing>) taken);
			}
		}

		@Override
		public void stockSold(String town, int itemId, long count)
		{
			EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_BOT, town, itemId, count, 0L);
		}

		@Override
		public long shopPrice(int itemId)
		{
			final GearCatalog gear = _gear;
			return (gear == null) ? 0L : gear.vendorPrice(itemId);
		}
	}

	/**
	 * What the clan quests fight with ({@link LivingClans.QuestHost}): cold sim 4.0 spans on the live monsters of a hunt's ground (ColdLoop alone,
	 * ColdParty for a party), holding ColdBody.class, and the raid planner's fight for the foes a script spawns. Resolver thread only.
	 * Each span played is credited to its hunters as a hunting span is ({@link #creditFour}: experience, SP, drops, loot, shots, potions, crystals and
	 * reagents), whatever the ColdModel: a clan quest's spans are always 4.0 spans, so their Result is what they earned. A spawned fight takes the shots and
	 * potions a raid fight of its length takes (RaidHost.supplies); the script's spawned foes (Boxes of Athrea, Blitz Wyrms, Grave Keymasters) have no
	 * experience or drops in the datapack (npcs 27173-27179), so there is nothing else to credit.
	 */
	private final class ClanQuestHost implements LivingClans.QuestHost
	{
		private final RaidHost _raidHost;
		private final ColdLife.Context _life;
		private final long _now;
		private final ColdEconomy.Params _economy;
		private final IntToLongFunction _expToNext;
		private final int _maxLevel;
		private final int _targetLevel;
		private final PopulationDirector.Params _director;

		ClanQuestHost(ZoneCombat model, ColdLife.Context life, long now, ColdEconomy.Params economy, IntToLongFunction expToNext, int maxLevel, int targetLevel, PopulationDirector.Params director)
		{
			_raidHost = new RaidHost(model);
			_life = life;
			_now = now;
			_economy = economy;
			_expToNext = expToNext;
			_maxLevel = maxLevel;
			_targetLevel = targetLevel;
			_director = director;
		}

		/** One hunter's span on the run goes on its row as a hunting span's does; a death in it clears its buffs (the death itself is paid at the run's end). */
		private void credit(ColdBot bot, ColdLoop.Result result, ColdSide side, Player body)
		{
			if (result == null)
			{
				return;
			}
			synchronized (bot)
			{
				final List<DecisionLog.Event> events = new ArrayList<>();
				final long earned = creditFour(bot, result, _now, spentMs(result), _life, _economy, _expToNext, _maxLevel, _targetLevel, _director, _topLevel, events, null, (side == null) ? null : side.pet(), (side == null) ? 1 : side.petOwnerShare(), (side == null) ? 0 : side.summonCrystal(), (side == null) ? 0 : side.summonUpkeepPerHour());
				events.add(new DecisionLog.Event("hunt4", "Hunted " + DecisionLog.num(result.killCount()) + " monsters on its clan quest (" + (result.fightMs() / 1000) + " s fighting, " + (result.restMs() / 1000) + " s resting, " + (result.searchMs() / 1000) + " s searching)"));
				for (double restored : result.revives())
				{
					ColdLife.raisedInParty(bot, restored, _life, events);
					deathPenalty(bot, body, events);
				}
				if (result.died())
				{
					bot.setSimHp(-1);
					bot.setSimMp(-1);
					bot.setCarriedState(CarriedState.NONE.withPenalty(bot.getCarriedState().penalty()));
				}
				bot.getDecisions().addTick(_now, events);
				bot.addHunting(result.killCount(), earned);
				titheHunting(bot, earned); // hunting income: its clan takes its share
				bot.setUpdatedAt(_now);
				_dao.update(bot);
			}
		}

		@Override
		public void death(ColdBot bot, String label, List<DecisionLog.Event> events)
		{
			ColdLife.lostClash(bot, "its foes on the clan quest " + label, _life, events);
			synchronized (ColdBody.class)
			{
				final ColdMatchup table = coldTable(bot);
				deathPenalty(bot, (table == null) ? null : table.body(), events);
			}
			bot.setCarriedState(CarriedState.NONE.withPenalty(bot.getCarriedState().penalty()));
		}

		@Override
		public ClanQuests.Span span(ColdBot bot, ColdQuest.Ground ground)
		{
			final ZoneCatalog.Point at = questPoint(ground);
			if (at == null)
			{
				return null;
			}
			try
			{
				synchronized (ColdBody.class)
				{
					final ColdMatchup table = coldTable(bot);
					if (table == null)
					{
						return null;
					}
					final ColdSide side = coldSide(bot, table.body());
					final ColdLoop.Result result = ColdLoop.hunt(table, coldStart(bot, table.body(), at, at, null, side, 1, ground.counts().keySet()), LivingClans.QUEST_SPAN_MS, true, _random, null, new ColdLoop.Unshot(() -> unshot(() -> coldTable(bot)), null));
					credit(bot, result, side, table.body());
					cursedRoll(List.of(bot), new ColdLoop.Result[] { result }, result.killCount(), "it");
					return new ClanQuests.Span(spentMs(result), killList(List.of(result)), result.died() ? List.of(bot.getId()) : List.of());
				}
			}
			catch (Exception e)
			{
				LOGGER.log(java.util.logging.Level.WARNING, "LivingPopulation: a clan quest span failed for " + bot.getName() + ": " + e, e);
				return null;
			}
		}

		@Override
		public ClanQuests.Span partySpan(List<ColdBot> team, ColdQuest.Ground ground)
		{
			final ZoneCatalog.Point at = questPoint(ground);
			if (at == null)
			{
				return null;
			}
			try
			{
				synchronized (ColdBody.class)
				{
					final ColdSide[] sides = new ColdSide[team.size()];
					final Player[] bodies = new Player[team.size()];
					final List<ColdParty.Member> going = coldPartyGoing(team, (member, table, side) -> coldStart(member, table.body(), at, at, null, side, 1, ground.counts().keySet()), sides, bodies);
					if (going.isEmpty())
					{
						return null;
					}
					final ColdLoop.Result[] results = ColdParty.hunt(going, LivingClans.QUEST_SPAN_MS, _random);
					for (int i = 0; i < team.size(); i++)
					{
						credit(team.get(i), results[i], sides[i], bodies[i]); // each member's own result, as resolveFourParty credits a party span
					}
					cursedRoll(team, results, killList(java.util.Arrays.asList(results)).size(), "its party");
					final List<Long> dead = new ArrayList<>();
					long ms = 0L;
					for (int i = 0; i < team.size(); i++)
					{
						ms = Math.max(ms, spentMs(results[i]));
						if (results[i].died())
						{
							dead.add(team.get(i).getId());
						}
					}
					return new ClanQuests.Span(ms, killList(java.util.Arrays.asList(results)), dead);
				}
			}
			catch (Exception e)
			{
				LOGGER.log(java.util.logging.Level.WARNING, "LivingPopulation: a clan quest party span failed for " + team.get(0).getName() + "'s party: " + e, e);
				return null;
			}
		}

		@Override
		public ClanQuests.Span fight(List<ColdBot> team, List<Integer> foes, boolean settle)
		{
			try
			{
				final long[] tankId = new long[1]; // set by fightOrThrow: the member the plan put on the foes (on 4.0 the only one who drinks potions)
				final ClanQuests.Span span = fightOrThrow(team, foes, settle, tankId);
				if (span == ClanQuests.NOT_READY)
				{
					return span;
				}
				if (span != null)
				{
					for (ColdBot bot : team)
					{
						synchronized (bot)
						{
							final List<DecisionLog.Event> events = new ArrayList<>();
							_raidHost.supplies(bot, span.ms() / 1000.0, bot.getId() == tankId[0], events);
							bot.getDecisions().addTick(_now, events);
							_dao.update(bot);
						}
					}
				}
				return span;
			}
			catch (Exception e)
			{
				LOGGER.log(java.util.logging.Level.WARNING, "LivingPopulation: a clan quest fight failed: " + e, e);
				return null;
			}
		}

		/**
		 * Queues each given member's 4.0 numbers against every foe (fourRaid queues once per key; one already measured or queued is left as it is), as a quest
		 * fight takes them: everyone in its team swings.
		 */
		@Override
		public void prepare(List<ColdBot> team, List<Integer> foes)
		{
			if (_coldModel != 4)
			{
				return;
			}
			for (int id : foes)
			{
				final NpcTemplate foe = NpcData.getInstance().getTemplate(id);
				if (foe == null)
				{
					continue;
				}
				final RaidDirector.BossInfo boss = bossInfo(foe, List.of());
				for (ColdBot bot : team)
				{
					_raidHost.fourRaid(bot, boss, true);
				}
			}
		}

		/**
		 * How long a quest fight waits for its members' 4.0 numbers: raidFailBoundMs, the bound the raid measurer already keeps a (body, boss) pair that
		 * fails out of raids for (RaidCooldownMinutes); with raids off (no raid settings) that setting's default, 30 minutes (LivingPopulationModule).
		 * A measurement not there by then is not coming soon (failing, or the queue full behind RAID_MEASURE_QUEUE).
		 */
		@Override
		public long measureWaitMs()
		{
			return (_raidConfig != null) ? raidFailBoundMs() : 30L * 60_000L;
		}

		private RaidDirector.BossInfo bossInfo(NpcTemplate lead, List<RaidPlanner.Strike> strikes)
		{
			return new RaidDirector.BossInfo(lead.getId(), lead.getName(), lead.getLevel(), lead.getBaseHpMax(), lead.getBasePDef(), lead.getBaseMDef(), lead.getBasePAtk(), lead.getBaseMAtk(), lead.getBasePAtkSpd(), null, 0L, 0L, List.of(), lead.getExp(), lead.getSP(), strikes);
		}

		/**
		 * @param settle play it whatever is measured: on 4.0 a team with a member not measured yet then fights on 2.0's raid math, the whole team (numbers
		 *            from the two models do not compare within one team)
		 * @param tankId out: [0] is set to the played team's tank (RaidPlanner.Team.tankId) when the fight is played
		 * @return the fight, null when it cannot be played, or NOT_READY while a member's 4.0 numbers are measured (all of them are queued)
		 */
		private ClanQuests.Span fightOrThrow(List<ColdBot> team, List<Integer> foes, boolean settle, long[] tankId)
		{
			// The strongest foe stands in as the boss, the rest come as its minions (as raidStrikes counts a boss's minions); the win is rolled on the chance.
			NpcTemplate lead = null;
			final Map<Integer, Integer> counts = new java.util.LinkedHashMap<>();
			for (int id : foes)
			{
				final NpcTemplate foe = NpcData.getInstance().getTemplate(id);
				if (foe == null)
				{
					return null;
				}
				counts.merge(id, 1, Integer::sum);
				if ((lead == null) || (foe.getLevel() > lead.getLevel()) || ((foe.getLevel() == lead.getLevel()) && (foe.getBaseHpMax() > lead.getBaseHpMax())))
				{
					lead = foe;
				}
			}
			if (lead == null)
			{
				return null;
			}
			counts.merge(lead.getId(), -1, Integer::sum);
			final RaidPlanner.Params params = (_raidConfig != null) ? _raidConfig.planner() : RaidPlanner.Params.defaults();
			final List<RaidPlanner.Strike> strikes = new ArrayList<>(strikes(lead, params.skillSeconds())); // as raids: on 4.0 the lead's body times its skills' cycle
			for (Map.Entry<Integer, Integer> group : counts.entrySet())
			{
				final NpcTemplate minion = NpcData.getInstance().getTemplate(group.getKey());
				if (group.getValue() > 0)
				{
					strikes.add(new RaidPlanner.Strike(minion.getBasePAtk(), group.getValue() * Math.max(0.1, minion.getBasePAtkSpd() / 500.0), false, group.getValue() * minion.getBaseHpMax()));
				}
			}
			final RaidDirector.BossInfo boss = bossInfo(lead, strikes);
			// Every member is built (and so queued when not measured), not only up to the first missing one: one tick queues the whole team.
			boolean measured = true;
			final List<RaidPlanner.Member> built = new ArrayList<>();
			for (ColdBot bot : team)
			{
				final RaidPlanner.Member member = _raidHost.build(bot, boss, _life, true, true); // in a small quest fight every member swings, supports too
				measured &= member != null;
				built.add(member);
			}
			if (!measured && (_coldModel == 4) && !settle)
			{
				return ClanQuests.NOT_READY;
			}
			// On 4.0 the party's buffs are its measured gains, as a raid takes them (RaidHost.buffs: FourBuffs), not 2.0's Member.buff on top of 4.0's
			// numbers: a gain not measured yet is queued (settled) and the fight waits for it as for the members' own numbers.
			RaidPlanner.Buffs buffs = null;
			if (measured && (_coldModel == 4))
			{
				final Map<Long, ColdBot> byId = new HashMap<>();
				for (ColdBot bot : team)
				{
					byId.put(bot.getId(), bot);
				}
				buffs = _raidHost.buffs(boss, byId, true); // the members' numbers were measured with everyone swinging (build's everyoneFights)
				if (!_raidHost.settled(buffs, new RaidPlanner.Team(built, 0.0, 0.0, 0.0)))
				{
					if (!settle)
					{
						return ClanQuests.NOT_READY;
					}
					buffs = null;
					measured = false; // waited long enough: 2.0's raid math for the whole team, its buffers' Member.buff included
				}
			}
			if (!measured && (_coldModel == 4))
			{
				built.clear();
				for (ColdBot bot : team)
				{
					built.add(_raidHost.build(bot, boss, _life, true, false)); // waited long enough: 2.0's raid math for the whole team
					_raidShotRate.remove(bot.getId()); // so supplies() takes 2.0's shots, not a rate measured against another boss
				}
				LOGGER.info("LivingPopulation: a clan quest fight against " + lead.getName() + " waited " + (measureWaitMs() / 60_000L) + " min for its 4.0 measurements and is played on 2.0's raid math.");
			}
			final List<RaidPlanner.Member> members = new ArrayList<>();
			RaidPlanner.Member sturdiest = null;
			boolean tank = false;
			for (RaidPlanner.Member member : built)
			{
				if (member == null)
				{
					return null; // its class has no template
				}
				members.add(member);
				tank |= member.seat() == RaidPlanner.Seat.TANK;
				// The stand-in tank: the sturdiest damage dealer, so a healer's heals and a buffer's buffs keep counting (any member when there is no other).
				final boolean support = (member.seat() == RaidPlanner.Seat.HEALER) || (member.seat() == RaidPlanner.Seat.BUFFER);
				final boolean sturdierSupportOnly = (sturdiest != null) && ((sturdiest.seat() == RaidPlanner.Seat.HEALER) || (sturdiest.seat() == RaidPlanner.Seat.BUFFER));
				if ((sturdiest == null) || (!support && sturdierSupportOnly) || ((support == sturdierSupportOnly) && ((member.hp() * member.pDef()) > (sturdiest.hp() * sturdiest.pDef()))))
				{
					sturdiest = member;
				}
			}
			if (!tank)
			{
				// The planner needs a tank to take the hits: with none (a lone chest opener, a party of no knights), the sturdiest takes them. On 4.0 it drinks
				// as a tank seat does (supplies charges the planned tank's potions there), so the plan counts its potions by the same rule (RaidHost.tankPotions).
				final RaidPlanner.Member m = sturdiest;
				double[] potions = { m.potionHps(), m.potionSeconds() };
				if (_coldModel == 4)
				{
					for (ColdBot bot : team)
					{
						if (bot.getId() == m.id())
						{
							potions = _raidHost.tankPotions(bot, measured);
						}
					}
				}
				members.set(members.indexOf(m), new RaidPlanner.Member(m.id(), RaidPlanner.Seat.TANK, m.dps(), m.hp(), m.pDef(), m.healPerSecond(), m.buff(), m.plainDps(), m.shotSeconds(), potions[0], potions[1], m.mDef(), m.magicShare(), m.shotPhase(), m.plainPhase())); // every other field kept
			}
			final RaidPlanner.Team played = RaidPlanner.fight(new RaidPlanner.Boss(boss.id(), boss.hp(), boss.pAtk(), Math.max(0.1, boss.atkSpeed() / 500.0), strikes), members, params, buffs);
			tankId[0] = played.tankId();
			final boolean won = _random.nextDouble() < played.winChance();
			final List<Long> ids = new ArrayList<>();
			for (ColdBot bot : team)
			{
				ids.add(bot.getId());
			}
			// A lost fight ends when the team falls: the tank lasts ratio x the kill time (the planner's longest fight at most).
			final double kill = Double.isFinite(played.killSeconds()) ? played.killSeconds() : params.maxFightSeconds();
			final double seconds = won ? kill : Math.min(params.maxFightSeconds(), kill * Math.min(1.0, played.ratio()));
			return new ClanQuests.Span(Math.max(1000L, Math.round(seconds * 1000.0)), won ? foes : List.of(), won ? List.of() : ids);
		}

		/** @return the time a span took */
		private long spentMs(ColdLoop.Result result)
		{
			return result.fightMs() + result.restMs() + result.walkMs() + result.searchMs();
		}

		/**
		 * Zariche and Akamanah: a quest span's kills are real kills, so they roll the drop ONCE for the span (as resolveFourParty does for a party span, the
		 * solo roll for one hunter), and a hunter still standing that bears none takes it up and leaves its party.
		 * @param kills the span's kills (a party's at each monster's highest count, as killList takes them)
		 * @param by who killed: "it" or "its party"
		 */
		private void cursedRoll(List<ColdBot> team, ColdLoop.Result[] results, double kills, String by)
		{
			final List<Integer> standing = new ArrayList<>();
			for (int i = 0; i < team.size(); i++)
			{
				if ((results[i] != null) && !results[i].died() && !holdsCursed(team.get(i)))
				{
					standing.add(i);
				}
			}
			if (standing.isEmpty() || (kills <= 0))
			{
				return;
			}
			final int taker = standing.get(_random.nextInt(standing.size()));
			final ColdBot bot = team.get(taker);
			final ColdLoop.Result at = results[taker];
			synchronized (bot)
			{
				final List<DecisionLog.Event> events = new ArrayList<>();
				cursedDrop(bot, kills, at.x(), at.y(), at.z(), by, events);
				if (!events.isEmpty())
				{
					bot.getDecisions().addTick(_now, events);
					_dao.update(bot);
				}
			}
		}

		/**
		 * @param results the members' results (a party's kills are counted on every member standing, so each monster is taken at its highest count)
		 * @return the kills as a list, in a random order (the span gives counts, not their order)
		 */
		private List<Integer> killList(List<ColdLoop.Result> results)
		{
			final Map<Integer, Integer> kills = new java.util.TreeMap<>();
			for (ColdLoop.Result result : results)
			{
				for (Map.Entry<Integer, Integer> kill : result.kills().entrySet())
				{
					kills.merge(kill.getKey(), kill.getValue(), Math::max);
				}
			}
			final List<Integer> out = new ArrayList<>();
			for (Map.Entry<Integer, Integer> kill : kills.entrySet())
			{
				for (int i = 0; i < kill.getValue(); i++)
				{
					out.add(kill.getKey());
				}
			}
			java.util.Collections.shuffle(out, _random);
			return out;
		}

		/**
		 * @return where a hunt is fought: by the live monster of the hunt nearest the ground's point (the tsv's territory centre has no height), else the
		 *         ground's point at the geodata's height; null for a ground the script spawns (none stands in the world)
		 */
		private ZoneCatalog.Point questPoint(ColdQuest.Ground ground)
		{
			if (ground.at() == null)
			{
				return null;
			}
			final ZoneCatalog.Point centre = ground.at();
			org.l2jmobius.gameserver.model.actor.Npc nearest = null;
			for (int id : ground.counts().keySet())
			{
				for (org.l2jmobius.gameserver.model.spawns.Spawn spawn : org.l2jmobius.gameserver.data.SpawnTable.getInstance().getSpawns(id))
				{
					for (org.l2jmobius.gameserver.model.actor.Npc npc : spawn.getSpawnedNpcs())
					{
						if ((npc != null) && !npc.isDead() && (npc.getInstanceId() == 0) && ((nearest == null) || (Math.hypot(npc.getX() - centre.x(), npc.getY() - centre.y()) < Math.hypot(nearest.getX() - centre.x(), nearest.getY() - centre.y()))))
						{
							nearest = npc;
						}
					}
				}
			}
			if (nearest != null)
			{
				return new ZoneCatalog.Point(nearest.getX(), nearest.getY(), nearest.getZ());
			}
			return new ZoneCatalog.Point(centre.x(), centre.y(), org.l2jmobius.gameserver.geoengine.GeoEngine.getInstance().getHeight(centre.x(), centre.y(), centre.z()));
		}
	}

	/** How close a player may be to a raid boss before cold parties leave it alone (game units). */
	private static final double RAID_PLAYER_RANGE = 3000.0;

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
	/** The server's festival for the festival director: its open window and its ranking, as the guide and the witch use them. */
	private final class FestivalHost implements FestivalDirector.Host
	{
		@Override
		public boolean open()
		{
			// The stock guide's signup check and the manager's own (SevenSignsFestival.FestivalManager.run): no validation period, no festival under way, and the next
			// period not due before a cycle ends (which does not apply without a schedule: FestivalRules.cycleFits).
			final SevenSigns signs = SevenSigns.getInstance();
			return !signs.isSealValidationPeriod() && !SevenSignsFestival.getInstance().isFestivalInitialized() && FestivalRules.cycleFits(false, signs.msToNextPeriodChange(), FeatureConfig.ALT_FESTIVAL_CYCLE_LENGTH);
		}

		@Override
		public boolean running()
		{
			return SevenSignsFestival.getInstance().isFestivalInProgress();
		}

		@Override
		public boolean scoring()
		{
			return !SevenSigns.getInstance().isSealValidationPeriod();
		}

		@Override
		public int minSize()
		{
			return FeatureConfig.ALT_FESTIVAL_MIN_PLAYER;
		}

		@Override
		public long[] timing()
		{
			return new long[] { FeatureConfig.ALT_FESTIVAL_LENGTH, FeatureConfig.ALT_FESTIVAL_FIRST_SPAWN, FeatureConfig.ALT_FESTIVAL_SECOND_SPAWN };
		}

		@Override
		public int[] spawns(int oracle, int bracket)
		{
			return SevenSignsFestival.monsterSpawns(oracle, bracket);
		}

		@Override
		public long msToPeriodChange()
		{
			return SevenSigns.getInstance().msToNextPeriodChange(); // without a schedule only the day timers (SevenSignsCompetitionDays) move it on
		}

		@Override
		public boolean cold(ColdBot bot)
		{
			return !bot.isHotLock() && !_handoff.isHot(bot.getId()) && !_handoff.isPartied(bot.getId());
		}

		@Override
		public void paid(int bracket, int stone, long count)
		{
			SevenSignsFestival.getInstance().addAccumulatedBonus(bracket, stone, (int) count);
			SevenSignsFestival.getInstance().saveFestivalData(true); // the pool credit survives a restart, as the fee the members paid is gone for good
		}

		@Override
		public long payout(int oracle, int bracket, long score, int members)
		{
			return SevenSignsFestival.getInstance().payOnCompletion(oracle, bracket, score, members, members);
		}

		@Override
		public boolean submit(int oracle, int bracket, long score, List<String> names)
		{
			// Off (the default): the bots' score stays out of the server's ranking. A ranked bot score would also stop a player party of the same side from
			// earning the competition points (setFinalScore pays a side's points once), so only players decide the competition. The payout still follows.
			return _festivalCountsForScore && SevenSignsFestival.getInstance().setFinalScore(oracle, bracket, score, names);
		}

		@Override
		public void save(ColdBot bot)
		{
			_dao.update(bot);
		}
	}

	private final class RaidHost implements RaidDirector.Host
	{
		private final ZoneCombat _model;

		RaidHost(ZoneCombat model)
		{
			_model = model;
		}

		/**
		 * The raid gets ready at the boss as the hot party does: each member casts its buffs (a buff for one member on each of the others in its party
		 * of 9, a party buff once), all at once, then they sit until the MP the round cost is back (the slowest member decides both).
		 */
		@Override
		public long prepMs(List<ColdBot> members, RaidPlanner.Team team)
		{
			if (_coldModel != 4)
			{
				return 0; // shortcut: on 2.0 there are no bodies to read buffs from, so no preparation is counted
			}
			final int others = Math.max(0, Math.min(RaidPlanner.PARTY_SIZE, members.size()) - 1);
			long buffing = 0;
			double resting = 0;
			synchronized (ColdBody.class)
			{
				for (ColdBot bot : members)
				{
					final ColdMatchup table = coldTable(bot);
					if (table == null)
					{
						continue;
					}
					long ms = 0;
					double mp = 0;
					for (org.l2jmobius.gameserver.model.skill.Skill skill : ColdParty.buffsOf(table.body()))
					{
						final int casts = (skill.getTargetType() == org.l2jmobius.gameserver.model.skill.targets.TargetType.PARTY) ? 1 : others;
						ms += casts * ColdRotation.castMs(table.body(), skill);
						mp += casts * org.l2jmobius.gameserver.managers.PhantomCombatActions.mpCost(table.body(), skill);
					}
					buffing = Math.max(buffing, ms);
					final double regen = org.l2jmobius.gameserver.model.stats.Formulas.calcMpRegen(table.body()) / ColdLoop.REGEN_TICK_S * ColdLoop.SIT_OVER_STAND;
					if ((mp > 0) && (regen > 0))
					{
						resting = Math.max(resting, Math.min(mp, table.body().getMaxMp()) / regen);
					}
				}
			}
			return buffing + Math.round(resting * 1000);
		}

		/**
		 * On cold sim 4.0 the member's MP in a fight against this boss: its measured shot window's MP phases (the same measure member() reads, so no new
		 * window: the burst while its MP lasted, the steady pace after) and its max MP off its body. Null on 2.0, for a member that plays no window (healers,
		 * buffers) or spends no MP, or one not measured yet.
		 */
		@Override
		public RaidPlanner.Mana mana(ColdBot bot, RaidDirector.BossInfo boss)
		{
			if (_coldModel != 4)
			{
				return null;
			}
			final FourRaid four = fourRaid(bot, boss, false); // sieges build their members with member() (everyoneFights false): the same measure
			if ((four == null) || (four.mp().burstRate() <= 0.0))
			{
				return null;
			}
			synchronized (ColdBody.class)
			{
				final ColdMatchup table = coldTable(bot);
				if (table == null)
				{
					return null;
				}
				final Player body = table.body();
				return new RaidPlanner.Mana(four.mp(), body.getMaxMp(), ColdRotation.HUNTER_MP_RESERVE / 100.0);
			}
		}

		@Override
		public RaidPlanner.Member member(ColdBot bot, RaidDirector.BossInfo boss, ColdLife.Context life)
		{
			if (!ColdLife.isHunting(bot.getActivity()) || (bot.getEscapes() < 1L) || ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName()))
			{
				return null; // a raid is left from hunting, with a Scroll of Escape to come home with
			}
			return build(bot, boss, life, false, true);
		}

		/**
		 * @param everyoneFights also a healer's or buffer's own damage counts (a small fight with no one else to deal it)
		 * @param measured on cold sim 4.0, its measured numbers (false: 2.0's raid math, a clan quest fight that waited out its measurements)
		 * @return the bot as a fighter against this boss in the raid planner, or null when its class has no template (whatever it is doing)
		 */
		RaidPlanner.Member build(ColdBot bot, RaidDirector.BossInfo boss, ColdLife.Context life, boolean everyoneFights, boolean measured)
		{
			final PlayerTemplate template = PlayerTemplateData.getInstance().getTemplate(bot.getClassId());
			if (template == null)
			{
				return null;
			}
			final int level = bot.getLevel();
			final ZoneCombat.Stats stats = ColdLife.statsOf(bot, life.gear(), _model);
			final ZoneCombat.ZoneStats zone = new ZoneCombat.ZoneStats(boss.name(), boss.level(), boss.level(), boss.level(), boss.hp(), boss.pDef(), boss.mDef(), boss.pAtk(), boss.mAtk(), 0.0, 1, 0.0, 0.0, 0.0, boss.atkSpeed(), 0.0, 0.0);
			final double skills = ZoneCombat.skillFraction(skillTree(bot.getClassId()), SkillPlanner.decode(bot.getSkills()), level);
			final int seat = ZoneCombat.seatOf(bot.getClassId());
			final boolean fights = everyoneFights || (seat == 0) || (seat == 1);
			// On cold sim 4.0 the damage, shot use and heals come from the bot's own body (its damage window on the boss and its heal); else 2.0's raid math.
			final FourRaid four = ((_coldModel == 4) && measured) ? fourRaid(bot, boss, everyoneFights) : null;
			if ((_coldModel == 4) && measured && (four == null))
			{
				return null; // not measured yet (queued), or cannot be: not a candidate this pass
			}
			if (four != null)
			{
				_raidShotRate.put(bot.getId(), four.shots()); // what supplies() takes after the fight (the last boss it was a candidate for is the one it was taken for)
			}
			// Shots and potions last as long as the stock does at the rate the fight uses them (as in hunting: part of the fight is shot, part is not).
			// On 4.0 the shots go at the window's burst rate while its MP lasts, then at its steady rate.
			final double shotRate = (four != null) ? four.shotsPerSecond() : _model.raidShotRate(bot.getClassId(), level);
			final double shotSeconds = (!bot.isRewardClaimed() || (shotRate <= 0.0)) ? Double.POSITIVE_INFINITY : (four != null) ? four.shots().timeTo(Math.max(0L, bot.getSoulshots())) : (Math.max(0L, bot.getSoulshots()) / shotRate);
			// Only a tank seat drinks (the team's healer keeps the others up), and the planner counts only the planned tank's (3.0: "in raids only the tank
			// drinks potions").
			final double[] potions = (seat == 0) ? tankPotions(bot, four != null) : new double[2];
			final double potionHps = potions[0];
			final double potionSeconds = potions[1];
			final double plain = !fights ? 0.0 : (four != null) ? four.plainDps() : _model.raidDps(zone, bot.getClassId(), level, stats, skills, 0.0, usesBlessed(bot));
			final double shot = (!fights || (shotSeconds <= 0.0)) ? plain : (four != null) ? four.shotDps() : _model.raidDps(zone, bot.getClassId(), level, stats, skills, 1.0, usesBlessed(bot));
			final double heal = (seat != 3) ? 0.0 : (four != null) ? four.healPerSecond() : _model.raidHealPerSecond(bot.getClassId(), level, stats.attack());
			final RaidPlanner.Seat role = (seat == 0) ? RaidPlanner.Seat.TANK : (seat == 3) ? RaidPlanner.Seat.HEALER : (seat == 2) ? RaidPlanner.Seat.BUFFER : RaidPlanner.Seat.DAMAGE;
			// On 4.0 its HP and P.Def are its body's with the self buffs it keeps up; what its party's buffs add comes through buffs() once the planner knows the party.
			// shortcut: on 4.0 a buffer's Member.buff is still 2.0's raidBuff, used only to rank buffers in assemble (the fight takes the measured gain from buffs());
			// upgrade by ranking on a measured gain.
			final double hp = (four != null) ? four.hp() : template.getBaseHpMax(level);
			final double pDef = (four != null) ? four.pDef() : (stats.pDef() * _model.raidDefence(bot.getClassId(), level));
			final double buff = (seat == 2) ? _model.raidBuff(bot.getClassId(), level) : 1.0;
			if ((four != null) && fights)
			{
				// 4.0: its damage as the window's burst while its MP lasts and its steady pace after (RaidPlanner.Member.damageIn); dps/plain stay the window's averages.
				return new RaidPlanner.Member(bot.getId(), role, shot, hp, pDef, heal, buff, plain, shotSeconds, potionHps, potionSeconds, four.shotPhase(), four.plainPhase());
			}
			return new RaidPlanner.Member(bot.getId(), role, shot, hp, pDef, heal, buff, plain, shotSeconds, potionHps, potionSeconds);
		}

		/**
		 * @param fourMeasured on 4.0 with its measured numbers: the potions it carries, kind by kind, as the solo 4.0 hunter drinks them (ColdMatchup.potionHeal,
		 *            the item's reuse); else 2.0's flat rate
		 * @return a tank's potions in the plan: {heal a second, seconds they last}
		 */
		double[] tankPotions(ColdBot bot, boolean fourMeasured)
		{
			if (fourMeasured)
			{
				final double[][] kinds = potionKinds();
				return RaidPlanner.potions(potionCounts(bot), kinds[0], kinds[1], kinds[2]);
			}
			final double potionRate = (_travelConfig.potionsPerHour() * LivingSupplies.potionUseFactor(bot.getClassId())) / 3600.0;
			return new double[] { potionRate * ZoneCombat.raidPotionHeal(bot.getLevel()), (potionRate <= 0.0) ? 0.0 : (Math.max(0L, bot.getPotions()) / potionRate) };
		}

		/** @return how many of each healing potion it carries, in {@link LivingSupplies#POTION_IDS} order (the order the hot bot drinks them in) */
		private static long[] potionCounts(ColdBot bot)
		{
			final long[] counts = new long[LivingSupplies.POTION_IDS.length];
			for (int i = 0; i < counts.length; i++)
			{
				counts[i] = bot.getPotionCount(LivingSupplies.POTION_IDS[i]);
			}
			return counts;
		}

		/**
		 * @return per healing potion ({@link LivingSupplies#POTION_IDS} order): {heal a second, its abnormal seconds, its item reuse seconds}, read as the solo 4.0
		 *         hunter reads them (ColdMatchup.potionHeal: the item skill's HealOverTime power and abnormal time; the reuse is the item's reuse_delay); a kind
		 *         with no heal or no reuse gets 0 (not drunk)
		 */
		private static double[][] potionKinds()
		{
			final int n = LivingSupplies.POTION_IDS.length;
			final double[][] kinds = new double[3][n];
			for (int i = 0; i < n; i++)
			{
				final double[] heal = ColdMatchup.potionHeal(LivingSupplies.POTION_IDS[i]);
				final ItemTemplate item = ItemData.getInstance().getTemplate(LivingSupplies.POTION_IDS[i]);
				if ((heal != null) && (item != null))
				{
					kinds[0][i] = heal[0];
					kinds[1][i] = heal[1];
					kinds[2][i] = item.getReuseDelay() / 1000.0;
				}
			}
			return kinds;
		}

		/**
		 * A raid member's numbers on cold sim 4.0, measured on its body against the boss (kept in the body's {@link RaidMeasures}).
		 * @param shotDps damage a second with its shots ({@link ColdRotation#damageWindow})
		 * @param plainDps damage a second with none
		 * @param shotsPerSecond shots fired a second in the shot window
		 * @param healPerSecond the HP a second its heal for others gives over the window ({@link ColdParty#healPerSecond}), 0 without one
		 * @param hp its max HP with the self buffs it keeps up
		 * @param pDef its P.Def with them
		 * @param selfBuffs those self buffs and stances (from its shot window; from its playstyle for a member that plays no window, {@link ColdRotation#playstyleSelfBuffs})
		 * @param partBuffs the self buffs up only part of the time, with their share of it (counted by that share in hp and pDef)
		 * @param shotPhase its shot window's damage as burst and steady phases
		 * @param plainPhase its plain window's
		 * @param shots its shot window's shots a second as burst and steady phases
		 * @param mp its shot window's net MP spent a second as burst and steady phases ({@link ColdRotation.Window#mp}; flat 0 for a member that plays no window)
		 */
		private record FourRaid(double shotDps, double plainDps, double shotsPerSecond, double healPerSecond, double hp, double pDef, List<Integer> selfBuffs, Map<Integer, Double> partBuffs, RaidPlanner.Phase shotPhase, RaidPlanner.Phase plainPhase, RaidPlanner.Phase shots, RaidPlanner.Phase mp)
		{
		}

		/**
		 * @return whether its servitor, cubics or pet are out in the window, as ColdLoop has them in a fight: its own pet, or crystals for the servitor or
		 *         cubics; a servitor that eats crystals (Summon's consume item and interval, ColdRotation.summoned) needs its upkeep over the longest fight
		 *         the planner allows (RaidPlanner.Params.maxFightSeconds), else the raid is planned without it
		 */
		private boolean fourPet(ColdBot bot, Player body)
		{
			if (ColdBody.petOf(body) != null)
			{
				return true;
			}
			final ColdSide side = coldSide(bot, body);
			return side.crystals() >= raidCrystals(side);
		}

		/**
		 * @return the crystals its servitor needs for a raid: its upkeep over the planner's longest fight, at least the one crystal ColdLoop asks for
		 *         shortcut: sized on the planner's fight cap, not the planned kill time (a team is planned after its members' numbers); upgrade by planning
		 *         each member with and without its servitor and keeping the measure that its crystals cover for the team's kill time.
		 */
		private double raidCrystals(ColdSide side)
		{
			final RaidDirector.Config config = _raidConfig;
			final double fightMs = (config == null) ? 0.0 : (config.planner().maxFightSeconds() * 1000.0);
			return (side.summonUpkeepPerHour() <= 0.0) ? 1.0 : Math.max(1.0, Math.ceil((side.summonUpkeepPerHour() / 3_600_000.0) * fightMs));
		}

		/**
		 * @return the measure's key in its body's RaidMeasures: the boss, whether its pet is out (the shots are part of the body's own key), and whether every
		 *         seat's damage window is measured (a clan quest fight)
		 */
		private String fourKey(ColdBot bot, Player body, RaidDirector.BossInfo boss, boolean everyoneFights)
		{
			return boss.id() + "/" + fourPet(bot, body) + (everyoneFights ? "/all" : "");
		}

		/**
		 * Queues one measurement to the raid measurer, once per key. It runs under ColdBody.class, drops itself when the body fell out of _coldBodies
		 * meanwhile. On an error the body it played is dropped from its cache (never reused in the state the throw left), and the failure is counted
		 * for the (body key, boss) pair and logged; {@link #RAID_FAIL_LIMIT} failures within {@link #raidFailBoundMs} leave the pair out of raids.
		 * After each job the thread sleeps at least as long as the job held the lock (Java monitors are unfair: with a backlog it could otherwise take
		 * ColdBody.class again before the waiting resolver), so the resolver gets at least half the lock time.
		 * shortcut: the measuring holds ColdBody.class for a whole job; upgrade by measuring on private clones of the bodies outside the lock.
		 * @param into the holder's map the result goes in ({@link RaidMeasures#done} or {@link RaidMeasures#gains})
		 * @param played the body the job plays (the member's body, or its buffed copy)
		 * @param measure the measurement; null = nothing stored (measured again when wanted)
		 */
		private void enqueueRaid(RaidMeasures holder, Map<String, Object> into, Player body, Player played, String key, String failKey, java.util.function.Supplier<Object> measure)
		{
			if (holder.pending.contains(key) || (_raidPendingCount >= RAID_MEASURE_QUEUE))
			{
				return;
			}
			holder.pending.add(key);
			_raidPendingCount++;
			if (into == holder.gains)
			{
				_raidGainsQueued++;
			}
			try
			{
				raidMeasurer().execute(() -> measureJob(holder, into, body, played, key, failKey, measure));
			}
			catch (java.util.concurrent.RejectedExecutionException e)
			{
				holder.pending.remove(key);
				_raidPendingCount = Math.max(0, _raidPendingCount - 1);
				if (into == holder.gains)
				{
					_raidGainsQueued = Math.max(0, _raidGainsQueued - 1);
				}
				LOGGER.warning("LivingPopulation: raid measure " + failKey + " skipped, the measuring thread is shut down.");
			}
		}

		private void measureJob(RaidMeasures holder, Map<String, Object> into, Player body, Player played, String key, String failKey, java.util.function.Supplier<Object> measure)
		{
			final long took;
			synchronized (ColdBody.class)
			{
				final long began = System.nanoTime();
				if (holder.pending.remove(key))
				{
					_raidPendingCount = Math.max(0, _raidPendingCount - 1); // (stop() zeroes the count)
					if (into == holder.gains)
					{
						_raidGainsQueued = Math.max(0, _raidGainsQueued - 1);
					}
				}
				if ((_raidMeasures.get(body) != holder) || raidFailed(failKey))
				{
					return;
				}
				try
				{
					final Object out = measure.get();
					if (out != null)
					{
						into.put(key, out);
					}
				}
				catch (Exception e)
				{
					dropColdBody(played);
					final long bound = raidFailBoundMs();
					final long at = LivingClock.now();
					_raidFails.values().removeIf(f -> (at - f[1]) >= bound); // expired records go on write too, so the map does not only shrink on read
					final long[] fail = _raidFails.computeIfAbsent(failKey, k -> new long[2]);
					fail[0]++;
					fail[1] = LivingClock.now();
					LOGGER.log(java.util.logging.Level.WARNING, "LivingPopulation: raid measure failed for body/boss " + failKey + " (" + fail[0] + " of " + RAID_FAIL_LIMIT + ((fail[0] >= RAID_FAIL_LIMIT) ? "; left out of raids for " + (raidFailBoundMs() / 60000L) + " min" : "; the body is rebuilt") + ").", e);
				}
				took = System.nanoTime() - began;
			}
			try
			{
				java.util.concurrent.TimeUnit.NANOSECONDS.sleep(Math.max(took, 1_000_000L));
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt(); // shut down: the executor drops the rest
			}
		}

		/**
		 * On cold sim 4.0 the buffs are measured as the 4.0 party measures them (resolveFourParty): the buffs each member of the party casts on the
		 * others ({@link ColdParty#buffsOf}: a buff for one member on the others, a party buff on everyone, its giver too; the best per abnormal type)
		 * go on the member's body ({@link #coldTable(ColdBot, Map, List)}), and the gain is its damage window, HP and P.Def with them over without.
		 * Every member's buffs count, not only the buffer seat's, as the hot party buffs and as prepMs charges the round. A gain not measured yet is
		 * queued to the measurer and counts as none, and the pass's team is not taken ({@link #settled}). On 2.0 none (null).
		 */
		@Override
		public RaidPlanner.Buffs buffs(RaidDirector.BossInfo boss, Map<Long, ColdBot> byId)
		{
			return buffs(boss, byId, false);
		}

		/** @param everyoneFights whether the members' own numbers were measured with every seat swinging (a clan quest fight: RaidHost.build's flag) */
		RaidPlanner.Buffs buffs(RaidDirector.BossInfo boss, Map<Long, ColdBot> byId, boolean everyoneFights)
		{
			return (_coldModel != 4) ? null : new FourBuffs(boss, byId, everyoneFights);
		}

		/** On 4.0, queues the gains of the team assemble returned that are not measured yet (only that team's: trial teams queue nothing). */
		@Override
		public boolean settled(RaidPlanner.Buffs buffs, RaidPlanner.Team team)
		{
			if (!(buffs instanceof FourBuffs four))
			{
				return true;
			}
			final List<RaidPlanner.Member> members = team.members();
			boolean done = true;
			for (int i = 0; i < members.size(); i++)
			{
				final int start = (i / RaidPlanner.PARTY_SIZE) * RaidPlanner.PARTY_SIZE; // the same parties RaidPlanner.fight used
				if (four.lookup(members.subList(start, Math.min(members.size(), start + RaidPlanner.PARTY_SIZE)), members.get(i), true) == null)
				{
					done = false;
				}
			}
			if (done)
			{
				synchronized (ColdBody.class)
				{
					_raidGainWaiting.remove(four._boss.id()); // its team goes: it no longer waits on the queue
				}
			}
			return done;
		}

		/** One planning pass's 4.0 buff measure for one boss. */
		private final class FourBuffs implements RaidPlanner.Buffs
		{
			private final RaidDirector.BossInfo _boss;
			private final Map<Long, ColdBot> _byId;
			private final boolean _everyoneFights; // the members' own numbers were measured with every seat swinging (fourKey)
			private final Map<Long, List<org.l2jmobius.gameserver.model.skill.Skill>> _gives = new HashMap<>(); // a member's buffs for the others

			FourBuffs(RaidDirector.BossInfo boss, Map<Long, ColdBot> byId, boolean everyoneFights)
			{
				_boss = boss;
				_byId = byId;
				_everyoneFights = everyoneFights;
			}

			/** Puts this boss in line for the gains queue (or refreshes its place: a LinkedHashMap keeps the first insertion's order). Hold ColdBody.class. */
			private void waitForGains()
			{
				_raidGainWaiting.put(_boss.id(), LivingClock.now());
			}

			/** @return whether this boss may start the free gains queue: nobody waits longer (stale waiters dropped first); else it waits in line. Hold ColdBody.class. */
			private boolean gainTurn()
			{
				final RaidDirector.Config config = _raidConfig;
				final long stale = (config == null) ? 0L : (2L * config.checkMs());
				final long now = LivingClock.now();
				_raidGainWaiting.values().removeIf(asked -> (now - asked) > stale);
				final Integer first = _raidGainWaiting.isEmpty() ? null : _raidGainWaiting.keySet().iterator().next();
				if ((first == null) || (first == _boss.id()))
				{
					return true;
				}
				waitForGains();
				return false;
			}

			/** A gain not measured yet counts as none while assemble tries teams; {@link #settled} queues the final team's. */
			@Override
			public RaidPlanner.BuffGain gain(List<RaidPlanner.Member> party, RaidPlanner.Member member)
			{
				final RaidPlanner.BuffGain gain = lookup(party, member, false);
				return (gain == null) ? RaidPlanner.BuffGain.NONE : gain;
			}

			/**
			 * @param enqueue whether to queue the measurement when it is missing
			 * @return the member's gain in this party, NONE when it has none to get, or null when it is not measured yet
			 */
			RaidPlanner.BuffGain lookup(List<RaidPlanner.Member> party, RaidPlanner.Member member, boolean enqueue)
			{
				final ColdBot bot = _byId.get(member.id());
				if (bot == null)
				{
					return RaidPlanner.BuffGain.NONE;
				}
				synchronized (ColdBody.class)
				{
					final List<ColdBot> givers = new ArrayList<>();
					for (RaidPlanner.Member other : party)
					{
						final ColdBot giver = _byId.get(other.id());
						if (giver != null)
						{
							givers.add(giver);
						}
					}
					final List<org.l2jmobius.gameserver.model.skill.Skill> list = partyBuffsOn(bot, givers, _gives);
					if (list.isEmpty())
					{
						return RaidPlanner.BuffGain.NONE;
					}
					final ColdMatchup own = coldTable(bot);
					final Player body = (own == null) ? null : own.body();
					final RaidMeasures holder = (body == null) ? null : _raidMeasures.get(body);
					final String plainKey = (body == null) ? null : fourKey(bot, body, _boss, _everyoneFights);
					final Object measured = (holder == null) ? null : holder.done.get(plainKey);
					if (!(measured instanceof FourRaid plain))
					{
						return RaidPlanner.BuffGain.NONE; // not a candidate (member() measured it, so this is only a body that changed since)
					}
					final String key = "gain/" + plainKey + "/" + list.stream().map(b -> b.getId() + "-" + b.getLevel()).sorted().toList();
					if (holder.gains.get(key) instanceof RaidPlanner.BuffGain gain)
					{
						return gain;
					}
					// Its own failure record (not fourRaid's plain one): failed gain measures never take the member's plain numbers out of raids.
					final String failKey = coldBodyKey(bot, coldReagents(bot), List.of()) + "@" + _boss.id() + "/gain";
					if (raidFailed(failKey))
					{
						return RaidPlanner.BuffGain.NONE; // its plain numbers stand; the gain is not tried again until the failures expire
					}
					if ((_raidGainsQueued > 0) && (_raidGainBoss != _boss.id()))
					{
						if (enqueue)
						{
							waitForGains();
						}
						return null; // another boss's team is being measured: its buffed bodies are not pushed out before their turn (one boss at a time)
					}
					if (enqueue && (_raidGainsQueued == 0) && !gainTurn())
					{
						return null; // the queue is free but a boss that waited longer goes first
					}
					if (enqueue && !holder.pending.contains(key) && (_raidPendingCount < RAID_MEASURE_QUEUE))
					{
						_raidGainBoss = _boss.id();
						_raidGainWaiting.remove(_boss.id());
						// The buffed body is made here, on the resolver (it reads the bot's row), in the raid's own body cache; the measurer only plays it.
						final ColdMatchup table = coldTable(bot, coldReagents(bot), list, _raidBuffedBodies);
						final org.l2jmobius.gameserver.model.actor.instance.Monster mob = _raidBossBodies.computeIfAbsent(GrandBossEntry.foughtId(_boss.id()), RaidHost::bossBody);
						if ((table != null) && (mob != null))
						{
							final Player buffed = table.body();
							final boolean mystic = LivingSupplies.isMystic(bot.getClassId());
							final ColdRotation.Shots shots = new ColdRotation.Shots(!mystic, mystic, coldShots(bot).blessed());
							final boolean withPet = fourPet(bot, body);
							enqueueRaid(holder, holder.gains, body, buffed, key, failKey, () ->
							{
								if (!_raidBuffedBodies.containsValue(buffed))
								{
									return null; // the buffed body fell out before its turn: measured again when wanted
								}
								for (org.l2jmobius.gameserver.model.skill.Skill buff : list)
								{
									if (!buffed.isAffectedBySkill(buff.getId()))
									{
										buff.applyEffects(buffed, buffed); // as coldTable puts back a buff that ran out
									}
								}
								// The member's 4.0 numbers (fourRaid) are its own body's with no party buffs and no baseline buff (2.0's ZoneCombat.buff is not
								// used on 4.0), so this measured gain is the only buff on its damage: nothing is counted twice.
								double damage = 1.0; // not capped (owner decision: 4.0's gains are measured buffs)
								// A plain shot window that dealt less than one HP over the whole window dealt nothing: a ratio on it would blow up, so no gain.
								if ((plain.shotDps() * (ColdRotation.WINDOW_MS / 1000.0)) >= 1.0)
								{
									// shortcut: the gain on its shot window is used on its plain damage too; upgrade by measuring the plain window with the buffs as well.
									damage = ColdRotation.damageWindow(buffed, mob, shots, withPet).dps() / plain.shotDps();
								}
								else if ((plain.shotDps() > 0) && !_raidGainZeroLogged)
								{
									_raidGainZeroLogged = true;
									LOGGER.warning("LivingPopulation: raid buff gain for " + bot.getName() + " on " + _boss.name() + ": its plain window dealt ~0 damage, damage gain taken as 1 (logged once).");
								}
								final double[] defence = defence(buffed, plain.selfBuffs(), plain.partBuffs());
								final double hpGain = defence[0] / Math.max(1.0, plain.hp());
								final double pDefGain = defence[1] / Math.max(1.0, plain.pDef());
								return new RaidPlanner.BuffGain(Double.isFinite(damage) ? damage : 1.0, Double.isFinite(hpGain) ? hpGain : 1.0, Double.isFinite(pDefGain) ? pDefGain : 1.0);
							});
						}
					}
					return null;
				}
			}
		}

		/**
		 * @param body a raid member's body (with any buffs given it already on)
		 * @param selfBuffs the self buffs and stances it keeps up ({@link ColdRotation.Window#selfBuffs})
		 * @param partBuffs the self buffs up only part of the time, with their share ({@link ColdRotation.Window#partBuffs}): each adds its gain over the
		 *            kept ones times its share (shortcut: two partial buffs count as if each were the only one up, no overlap; upgrade by their joint uptime)
		 * @return its max HP and P.Def with them on; they are taken off again, as a fight timeline leaves the body. Hold ColdBody.class.
		 */
		private static double[] defence(Player body, List<Integer> selfBuffs, Map<Integer, Double> partBuffs)
		{
			final List<org.l2jmobius.gameserver.model.skill.Skill> put = new ArrayList<>();
			for (int id : selfBuffs)
			{
				final org.l2jmobius.gameserver.model.skill.Skill skill = body.getKnownSkill(id);
				if ((skill != null) && !body.isAffectedBySkill(id))
				{
					skill.applyEffects(body, body);
					put.add(skill);
				}
			}
			final double[] out = { body.getMaxHp(), body.getPDef(null) };
			final double baseHp = out[0];
			final double basePDef = out[1];
			for (Map.Entry<Integer, Double> entry : partBuffs.entrySet())
			{
				final org.l2jmobius.gameserver.model.skill.Skill skill = body.getKnownSkill(entry.getKey());
				if ((skill == null) || body.isAffectedBySkill(entry.getKey()))
				{
					continue; // already on (given by the party): nothing more to weigh
				}
				skill.applyEffects(body, body);
				out[0] += entry.getValue() * (body.getMaxHp() - baseHp);
				out[1] += entry.getValue() * (body.getPDef(null) - basePDef);
				body.stopSkillEffects(org.l2jmobius.gameserver.model.skill.enums.SkillFinishType.REMOVED, skill.getId());
			}
			for (org.l2jmobius.gameserver.model.skill.Skill skill : put)
			{
				body.stopSkillEffects(org.l2jmobius.gameserver.model.skill.enums.SkillFinishType.REMOVED, skill.getId());
			}
			return out;
		}

		/** @return a boss's unspawned body (a RaidBoss or GrandBoss as the server makes it: not lethalable, isRaid), or null for an unknown template */
		private static org.l2jmobius.gameserver.model.actor.instance.Monster bossBody(int npcId)
		{
			final org.l2jmobius.gameserver.model.actor.templates.NpcTemplate template = NpcData.getInstance().getTemplate(npcId);
			if (template == null)
			{
				return null;
			}
			// A castle guard (a siege's strongest guard, LivingSieges) is a Defender, not a Monster: its stats on a Monster body (ColdBody.guard).
			final org.l2jmobius.gameserver.model.actor.instance.Monster boss = template.isType("RaidBoss") ? new org.l2jmobius.gameserver.model.actor.instance.RaidBoss(template) : template.isType("GrandBoss") ? new org.l2jmobius.gameserver.model.actor.instance.GrandBoss(template) : template.isType("Defender") ? ColdBody.guard(npcId) : ColdBody.monster(npcId);
			if (boss != null)
			{
				boss.setCurrentHpMp(boss.getMaxHp(), boss.getMaxMp());
			}
			return boss;
		}

		/**
		 * @return the bot's 4.0 raid numbers against this boss, or null when it is not a candidate this pass: no body (its class has no template), the boss
		 *         no template, the pair failed to measure, or its numbers are not measured yet (queued to the measurer; a 2.0 fallback would mix
		 *         numbers that do not compare in one team)
		 */
		private FourRaid fourRaid(ColdBot bot, RaidDirector.BossInfo boss, boolean everyoneFights)
		{
			synchronized (ColdBody.class)
			{
				final ColdMatchup table = coldTable(bot);
				final String failKey = coldBodyKey(bot, coldReagents(bot), List.of()) + "@" + boss.id();
				final org.l2jmobius.gameserver.model.actor.instance.Monster mob = ((table == null) || raidFailed(failKey)) ? null : _raidBossBodies.computeIfAbsent(GrandBossEntry.foughtId(boss.id()), RaidHost::bossBody);
				if (mob == null)
				{
					return null;
				}
				final Player body = table.body();
				final RaidMeasures holder = _raidMeasures.computeIfAbsent(body, b -> new RaidMeasures());
				final boolean withPet = fourPet(bot, body);
				final ColdSide side = coldSide(bot, body);
				if (withPet && (ColdBody.petOf(body) == null) && (side.summonCrystal() != 0) && (side.summonUpkeepPerHour() > 0.0))
				{
					_raidPetUpkeep.put(bot.getId(), new double[] { side.summonCrystal(), side.summonUpkeepPerHour() / 3_600_000.0 }); // charged by supplies() for the fight's time
				}
				else
				{
					_raidPetUpkeep.remove(bot.getId());
				}
				final String key = boss.id() + "/" + withPet + (everyoneFights ? "/all" : ""); // as fourKey
				if (holder.done.get(key) instanceof FourRaid known)
				{
					return known;
				}
				final int seat = ZoneCombat.seatOf(bot.getClassId());
				final boolean mystic = LivingSupplies.isMystic(bot.getClassId());
				final ColdRotation.Shots own = coldShots(bot);
				enqueueRaid(holder, holder.done, body, body, key, failKey, () ->
				{
					double shotDps = 0;
					double plainDps = 0;
					double shotsPerSecond = 0;
					double heal = 0;
					List<Integer> selfBuffs = List.of();
					Map<Integer, Double> partBuffs = Map.of();
					RaidPlanner.Phase shotPhase = RaidPlanner.Phase.flat(0);
					RaidPlanner.Phase plainPhase = RaidPlanner.Phase.flat(0);
					RaidPlanner.Phase shotsPhase = RaidPlanner.Phase.flat(0);
					RaidPlanner.Phase mpPhase = RaidPlanner.Phase.flat(0);
					if (everyoneFights || (seat == 0) || (seat == 1))
					{
						// Its shot kind as it buys them (blessed when its row does), fired whether it carries any now: the stock decides how long they last.
						final ColdRotation.Window shot = ColdRotation.damageWindow(body, mob, new ColdRotation.Shots(!mystic, mystic, own.blessed()), withPet);
						final ColdRotation.Window bare = ColdRotation.damageWindow(body, mob, ColdRotation.Shots.NONE, withPet);
						shotDps = shot.dps();
						plainDps = bare.dps();
						shotsPerSecond = shot.soulshotsPerSecond() + shot.spiritshotsPerSecond();
						selfBuffs = shot.selfBuffs();
						partBuffs = shot.partBuffs();
						shotPhase = shot.damage();
						plainPhase = bare.damage();
						shotsPhase = shot.shots();
						mpPhase = shot.mp();
					}
					else
					{
						// A healer or buffer plays no window: its self buffs are the ones its playstyle would keep on itself, by the window's rule (kept up: on; up part
						// of the time: by its share).
						final Map<Integer, Double> shares = ColdRotation.shares(body, ColdRotation.playstyleSelfBuffs(body));
						selfBuffs = shares.entrySet().stream().filter(entry -> entry.getValue() >= 1.0).map(Map.Entry::getKey).sorted().toList();
						final Map<Integer, Double> part = new java.util.TreeMap<>();
						shares.forEach((id, share) -> { if (share < 1.0) part.put(id, share); });
						partBuffs = part;
					}
					if (seat == 3)
					{
						// Its heal with the shots it has charged (play leaves the body's shots as its last window set them, so they are set here).
						body.setChargedShot(org.l2jmobius.gameserver.model.item.enums.ShotType.SOULSHOTS, own.soulshots());
						body.setChargedShot(org.l2jmobius.gameserver.model.item.enums.ShotType.SPIRITSHOTS, own.spiritshots() && !own.blessed());
						body.setChargedShot(org.l2jmobius.gameserver.model.item.enums.ShotType.BLESSED_SPIRITSHOTS, own.spiritshots() && own.blessed());
						// The patient starts near empty, so a heal is not cut at the half of the healer's own HP it lacks (a raid's patient is the tank).
						// shortcut: the patient is the healer's own body, so the received-heal stats are the healer's; upgrade by measuring per (healer, tank)
						// pair once the team is planned.
						heal = ColdParty.healPerSecond(body, body, ColdRotation.WINDOW_MS, 1.0 / Math.max(1, body.getMaxHp()));
					}
					final double[] defence = defence(body, selfBuffs, partBuffs);
					return new FourRaid(shotDps, plainDps, shotsPerSecond, heal, defence[0], defence[1], selfBuffs, partBuffs, shotPhase, plainPhase, shotsPhase, mpPhase);
				});
				return null;
			}
		}

		@Override
		public boolean open(RaidDirector.BossInfo boss)
		{
			final GrandBossEntry.Rule entry = GrandBossEntry.of(boss.id());
			if (entry != null)
			{
				return lairWhy(boss, entry) == null;
			}
			final org.l2jmobius.gameserver.model.actor.Attackable npc = bossInWorld(boss);
			if ((npc == null) || npc.isDead() || npc.isInCombat() || ((npc instanceof org.l2jmobius.gameserver.model.actor.instance.RaidBoss raid) && (raid.getRaidStatus() != org.l2jmobius.gameserver.model.actor.enums.npc.RaidBossStatus.ALIVE)))
			{
				return false;
			}
			for (Player player : World.getInstance().getPlayers())
			{
				if ((player != null) && player.isOnline() && (player.getClient() != null) && !player.isBuddyBot() && (player.calculateDistance2D(npc) < RAID_PLAYER_RANGE))
				{
					return false; // a player is there
				}
			}
			return true;
		}

		@Override
		public boolean kill(RaidDirector.BossInfo boss)
		{
			final GrandBossEntry.Rule entry = GrandBossEntry.of(boss.id());
			if (entry != null)
			{
				// A grand boss's state is written on a game thread (where its script runs), never on the director's thread, and only while the switch is on.
				return _raidConfig.botGrandBosses() && onGameThread(() -> entry.inWorld() ? killInWorld(boss) : killLair(boss));
			}
			return killInWorld(boss);
		}

		/** Runs the work on a game thread (the pool the boss scripts' timers and the players' actions run on) and waits for its answer; false when it fails or does not run in time. */
		private static boolean onGameThread(java.util.concurrent.Callable<Boolean> work)
		{
			final java.util.concurrent.FutureTask<Boolean> task = new java.util.concurrent.FutureTask<>(work);
			ThreadPool.execute(task);
			try
			{
				return task.get(10, java.util.concurrent.TimeUnit.SECONDS);
			}
			catch (java.util.concurrent.TimeoutException e)
			{
				if (task.cancel(false))
				{
					return false; // it never ran, so nothing was written
				}
				try
				{
					return task.get(); // it is running: its answer is the truth
				}
				catch (Exception running)
				{
					LOGGER.warning("LivingPopulation: a grand boss write failed: " + running);
					return false;
				}
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
				task.cancel(false);
				return false; // shortcut: an interrupted wait on a write that already started reports false, so the party turns back though the boss may be dead; upgrade by waiting it out
			}
			catch (Exception e)
			{
				LOGGER.warning("LivingPopulation: a grand boss write failed: " + e);
				return false;
			}
		}

		private boolean killInWorld(RaidDirector.BossInfo boss)
		{
			final org.l2jmobius.gameserver.model.actor.Attackable npc = bossInWorld(boss);
			if ((npc == null) || !open(boss))
			{
				return false; // a player came, or it died: checked again right before the kill
			}
			// A command kill with no attacker: no drops fall in the world (the party's loot is in the town stock) and the boss manager starts its respawn.
			// Its hate and attacker lists are cleared first, so a phantom or bot that hit it earlier is not made its killer and given its drops.
			// NEEDS A LIVE TEST: that doDie(null) gives no rewards and starts the respawn timer has been read from the code but never run (see MODULE.md, "Needs a live test").
			npc.clearAggroList();
			npc.getAttackByList().clear();
			final boolean died = npc.doDie(null);
			if (!died)
			{
				LOGGER.warning("LivingPopulation: the command kill of raid boss " + boss.name() + " (" + boss.id() + ") did not kill it; the party gets nothing.");
			}
			else if (RaidDirector.GRAND_BOSSES.contains(boss.id()))
			{
				// A death with no killer reaches no script (Attackable.doDie notifies the kill only for a player), so the boss's own script is told here: it sets the boss DEAD,
				// saves its respawn time and starts the respawn (ai/bosses QueenAnt, Core, Orfen: their onKill does not use the killer). Other scripts that listen are not told.
				// NEEDS A LIVE TEST, like the raid boss command kill.
				final org.l2jmobius.gameserver.model.events.holders.actor.npc.attackable.OnAttackableKill event = new org.l2jmobius.gameserver.model.events.holders.actor.npc.attackable.OnAttackableKill(null, npc, false);
				for (org.l2jmobius.gameserver.model.events.listeners.AbstractEventListener listener : npc.getTemplate().getListeners(org.l2jmobius.gameserver.model.events.EventType.ON_ATTACKABLE_KILL))
				{
					if ((listener.getOwner() != null) && listener.getOwner().getClass().getName().startsWith("ai.bosses."))
					{
						listener.executeEvent(event, null);
					}
				}
			}
			return died;
		}

		@Override
		public ZoneCatalog.Point where(RaidDirector.BossInfo boss)
		{
			final GrandBossEntry.Rule entry = GrandBossEntry.of(boss.id());
			final org.l2jmobius.gameserver.model.actor.Attackable npc = ((entry != null) && !entry.inWorld()) ? null : bossInWorld(boss);
			return ((npc == null) || npc.isDead()) ? boss.at() : new ZoneCatalog.Point(npc.getX(), npc.getY(), npc.getZ());
		}

		/** The last reason logged for each grand boss's lair, so a reason is logged when it changes and not at every look. */
		private final Map<Integer, String> _lairNote = new java.util.concurrent.ConcurrentHashMap<>();

		/** @return whether a real player (not a bot) is in or within {@link #RAID_PLAYER_RANGE} of the lair, or in its zones, or has the boss in its attack list */
		private boolean playerAtLair(RaidDirector.BossInfo boss, ZoneCatalog.Point at, org.l2jmobius.gameserver.model.actor.Attackable npc)
		{
			final org.l2jmobius.gameserver.managers.GrandBossManager manager = org.l2jmobius.gameserver.managers.GrandBossManager.getInstance();
			// The lair's boss zone, and for Baium, Antharas and Valakas (whose boss spot is not in a boss zone) the script's own zone.
			final org.l2jmobius.gameserver.model.zone.ZoneType zone = manager.getZone(at.x(), at.y(), at.z());
			final Integer extraId = GrandBossEntry.LAIR_ZONES.get(boss.id());
			final org.l2jmobius.gameserver.model.zone.ZoneType extra = (extraId == null) ? null : org.l2jmobius.gameserver.managers.ZoneManager.getInstance().getZoneById(extraId);
			for (Player candidate : World.getInstance().getPlayers())
			{
				// shortcut: the distance is flat (x and y only), so a player on another floor below or above a tower lair counts too; use 3D when that keeps bots out needlessly
				if ((candidate != null) && candidate.isOnline() && (candidate.getClient() != null) && !candidate.isBuddyBot() && ((Math.hypot(candidate.getX() - at.x(), candidate.getY() - at.y()) < RAID_PLAYER_RANGE) || ((zone != null) && zone.isCharacterInZone(candidate)) || ((extra != null) && extra.isCharacterInZone(candidate))))
				{
					return true;
				}
			}
			if (npc != null)
			{
				for (org.l2jmobius.gameserver.model.actor.Creature attacker : npc.getAttackByList())
				{
					if ((attacker instanceof Player player) && player.isOnline() && (player.getClient() != null) && !player.isBuddyBot())
					{
						return true; // a real player has hit it: it is engaged, whatever its combat flag says now
					}
				}
			}
			return false;
		}

		/**
		 * Why cold parties must stay away from a grand boss now (see {@link GrandBossEntry#why}), or null when it is open to them. Queen Ant, Core, Orfen and Zaken have only
		 * ALIVE (0) and DEAD (1), so for them status 0 does not mean nobody is fighting: the player check is the real guard there. A real player in the lair or within
		 * {@link #RAID_PLAYER_RANGE} of it, or a status that is not idle (players have started it), keeps the bots out, so a cold raid never runs behind a player group.
		 * With {@code BotGrandBosses} off every grand boss is closed.
		 */
		private String lairWhy(RaidDirector.BossInfo boss, GrandBossEntry.Rule entry)
		{
			final org.l2jmobius.gameserver.managers.GrandBossManager manager = org.l2jmobius.gameserver.managers.GrandBossManager.getInstance();
			String why;
			if (!_raidConfig.botGrandBosses())
			{
				why = GrandBossEntry.why(false, entry, manager.getStatus(boss.id()), false, false); // the switch is off
			}
			else if (manager.getStatSet(boss.id()) == null)
			{
				why = "has no grand boss row";
			}
			else
			{
				final org.l2jmobius.gameserver.model.actor.Attackable npc = entry.inWorld() ? bossInWorld(boss) : null;
				if (entry.inWorld() && ((npc == null) || npc.isDead() || npc.isInCombat()))
				{
					why = "is not standing idle in the world";
				}
				else
				{
					// shortcut: night is checked when the party is picked and when it arrives, not against the modeled fight's length; a fight that runs past dawn still wins, compare the kill time with the game time to dawn when that matters
					why = GrandBossEntry.why(true, entry, manager.getStatus(boss.id()), org.l2jmobius.gameserver.taskmanagers.GameTimeTaskManager.getInstance().isNight(), playerAtLair(boss, where(boss), npc));
				}
			}
			final String text = (why == null) ? "is open to cold raids" : ("is left alone by cold raids: " + why);
			if (!text.equals(_lairNote.put(boss.id(), text)))
			{
				LOGGER.info("LivingPopulation: grand boss " + boss.name() + " " + text);
			}
			return why;
		}

		/**
		 * A boss that is not in the world while it waits (Baium's statue, Frintezza before the entry scene) beaten on paper: what its script does when it dies, with nobody in the
		 * lair. Status DEAD, the respawn time saved in the boss manager (a restart picks it up in the script's own load) and the script's unlock timer started: Baium CLEAR_STATUS (it
		 * puts the statue back), Frintezza frintezza_unlock. Baium's statue is removed as its wake does. NEEDS A LIVE TEST.
		 * Runs on a game thread. The status goes from idle to DEAD in one step under the boss manager's lock (the one every script's status write takes), and the no-player check is
		 * asked again inside that step, so a player who woke the boss meanwhile, or is in the lair, stops the write.
		 */
		private boolean killLair(RaidDirector.BossInfo boss)
		{
			if (lairWhy(boss, GrandBossEntry.of(boss.id())) != null)
			{
				return false;
			}
			final boolean baium = boss.id() == 29020;
			final org.l2jmobius.gameserver.model.script.Quest script = org.l2jmobius.gameserver.managers.ScriptManager.getInstance().getScript(baium ? "Baium" : "Frintezza");
			if (script == null)
			{
				LOGGER.warning("LivingPopulation: no boss script for " + boss.name() + "; the party gets nothing.");
				return false;
			}
			final int hours = baium ? org.l2jmobius.gameserver.config.GrandBossConfig.BAIUM_SPAWN_INTERVAL : org.l2jmobius.gameserver.config.GrandBossConfig.FRINTEZZA_SPAWN_INTERVAL;
			final int random = baium ? org.l2jmobius.gameserver.config.GrandBossConfig.BAIUM_SPAWN_RANDOM : org.l2jmobius.gameserver.config.GrandBossConfig.FRINTEZZA_SPAWN_RANDOM;
			final long delay = Math.max(60_000L, (hours * 3_600_000L) + ((random > 0) ? org.l2jmobius.commons.util.Rnd.get(-random * 3_600_000L, random * 3_600_000L) : 0L));
			final org.l2jmobius.gameserver.managers.GrandBossManager manager = org.l2jmobius.gameserver.managers.GrandBossManager.getInstance();
			final ZoneCatalog.Point at = where(boss);
			// DEAD in both scripts is 3. The player check is asked again under the manager's lock, right before the write.
			if (!manager.setStatusIf(boss.id(), GrandBossEntry.IDLE, 3, () -> GrandBossEntry.why(_raidConfig.botGrandBosses(), GrandBossEntry.of(boss.id()), GrandBossEntry.IDLE, false, playerAtLair(boss, at, null)) == null))
			{
				return false;
			}
			final org.l2jmobius.gameserver.model.StatSet info = manager.getStatSet(boss.id());
			info.set("respawn_time", System.currentTimeMillis() + delay);
			manager.setStatSet(boss.id(), info);
			if (baium)
			{
				for (org.l2jmobius.gameserver.model.WorldObject object : World.getInstance().getVisibleObjects())
				{
					if ((object instanceof org.l2jmobius.gameserver.model.actor.Npc statue) && (statue.getId() == 29025))
					{
						statue.deleteMe();
					}
				}
			}
			script.startQuestTimer(baium ? "CLEAR_STATUS" : "frintezza_unlock", delay, null, null);
			LOGGER.info("LivingPopulation: " + boss.name() + " was beaten by a cold raid; it comes back in " + (delay / 3_600_000L) + " h.");
			return true;
		}

		/** @return the boss as it stands in the world: a raid boss from the raid boss manager, a grand boss from the grand boss manager */
		private org.l2jmobius.gameserver.model.actor.Attackable bossInWorld(RaidDirector.BossInfo boss)
		{
			return RaidDirector.GRAND_BOSSES.contains(boss.id()) ? org.l2jmobius.gameserver.managers.GrandBossManager.getInstance().getBoss(boss.id()) : org.l2jmobius.gameserver.managers.RaidBossSpawnManager.getInstance().getBosses().get(boss.id());
		}

		@Override
		public boolean summonable(RaidDirector.BossInfo boss)
		{
			return LivingPopulationManager.this.summonable(boss);
		}

		@Override
		public boolean summon(RaidDirector.BossInfo boss)
		{
			return LivingPopulationManager.this.summon(boss);
		}

		@Override
		public boolean summoned(RaidDirector.BossInfo boss)
		{
			final Npc npc = _summons.get(boss.id());
			return (npc != null) && !npc.isDead() && npc.isSpawned();
		}

		@Override
		public void unsummon(RaidDirector.BossInfo boss, boolean killed)
		{
			LivingPopulationManager.this.unsummon(boss.id(), killed);
		}

		@Override
		public long value(int itemId)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			return (item == null) ? 0L : Math.max(0L, item.getReferencePrice());
		}

		@Override
		public boolean wanted(int itemId)
		{
			return _wanted.isWanted(itemId);
		}

		@Override
		public void stock(ColdBot bot, String town, int itemId, long count, List<DecisionLog.Event> events)
		{
			final ColdLife.Storage storage = _storage;
			if ((storage == null) || !_townStockShops)
			{
				_townStock.add(town, bot.getId(), itemId, count);
				EconomyLedger.get().move(EconomyLedger.Move.RAID_LOOT, town, itemId, count, 0L);
				return;
			}
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			final String name = (item == null) ? ("item " + itemId) : item.getName();
			if (!specialRaidLoot(item))
			{
				bot.getItems().takeIn(itemId, count); // sold, stored or kept on its town visit like any loot
				events.add(new DecisionLog.Event(null, "Took " + ((count > 1) ? (DecisionLog.num(count) + " ") : "") + name + " from the raid into its bag"));
				return;
			}
			// Special loot: the town trader buys it at once, over any cap, at the raid loot price; paid once, saved with the bot's row.
			final long unit = (Math.max(0L, item.getReferencePrice()) * _raidLootPercent) / 100L;
			final long adena = Math.min(ColdEconomy.MAX_ADENA, unit * count);
			if (_stockSaving)
			{
				_townStock.stageSale(bot.getId(), town, itemId, count);
			}
			else
			{
				_townStock.add(town, TownStock.TRADER, itemId, count);
			}
			bot.soldToTrader(town, itemId);
			bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + adena));
			EconomyLedger.get().money(EconomyLedger.Flow.TRADER_SALES, bot, town, adena);
			EconomyLedger.get().move(EconomyLedger.Move.SOLD_TO_TRADER, town, itemId, count, adena);
			events.add(new DecisionLog.Event(null, "Sold its raid share of " + ((count > 1) ? (DecisionLog.num(count) + " ") : "") + name + " to the trader in " + town + " for " + DecisionLog.num(adena) + " adena"));
		}

		@Override
		public void raidPoints(ColdBot bot, RaidDirector.BossInfo boss)
		{
			if (bot.getCharId() > 0) // a bot with no character yet has no raid record (nor a clan)
			{
				final int charId = (int) bot.getCharId();
				final int points = (boss.level() / 2) + Rnd.get(-5, 5); // RaidBoss.java:83
				// The points row is written to the database: off the resolver and the bot's lock.
				ThreadPool.execute(() -> org.l2jmobius.gameserver.managers.RaidBossPointsManager.getInstance().addPoints(charId, boss.id(), points));
			}
		}

		@Override
		public void supplies(ColdBot bot, double fightSeconds, boolean tank, List<DecisionLog.Event> events)
		{
			// Shots as in hunting (none before the newbie reward), recorded as demand of the shop the bot buys them in; potions at the bot's hunting rate.
			long fired = 0L;
			if (bot.isRewardClaimed())
			{
				// On 4.0 the shots its window fired a second (the rate the plan used), else 2.0's raid rate.
				final RaidPlanner.Phase fourRate = (_coldModel == 4) ? _raidShotRate.get(bot.getId()) : null;
				final long wanted = Math.round((fourRate != null) ? fourRate.upTo(fightSeconds) : _model.raidShots(bot.getClassId(), bot.getLevel(), fightSeconds));
				fired = Math.min(wanted, Math.max(0L, bot.getSoulshots()));
				if (wanted > 0L)
				{
					bot.setSoulshots(Math.max(0L, bot.getSoulshots() - fired));
					final int shot = shotOf(bot, _model.tierStep());
					final ShotCrafting.Recipe recipe = ShotCrafting.byShot(shot);
					if (recipe != null)
					{
						_shotDemand.record(recipe.saleTown(), shot, fired, wanted, LivingClock.now());
					}
				}
			}
			long drunk = 0L;
			if (_coldModel == 4)
			{
				// 4.0: only the planned tank drank, one potion a reuse kind by kind (RaidPlanner.drunk), as the plan counted them.
				if (tank)
				{
					final long[] counts = potionCounts(bot);
					final long[] each = RaidPlanner.drunk(counts, potionKinds()[2], fightSeconds);
					for (int i = 0; i < each.length; i++)
					{
						if (each[i] > 0L)
						{
							bot.setPotionCount(LivingSupplies.POTION_IDS[i], counts[i] - each[i]);
							drunk += each[i];
						}
					}
				}
			}
			else
			{
				final double expected = (ZoneCombat.seatOf(bot.getClassId()) == 0) ? ((fightSeconds / 3600.0) * _travelConfig.potionsPerHour() * LivingSupplies.potionUseFactor(bot.getClassId())) : 0.0; // only the tank drinks in a raid; the healer keeps the others up
				drunk = (long) Math.floor(expected);
				if (_random.nextDouble() < (expected - drunk))
				{
					drunk++;
				}
				drunk = Math.min(drunk, Math.max(0L, bot.getPotions()));
				if (drunk > 0L)
				{
					bot.setPotions(bot.getPotions() - drunk);
				}
			}
			// Its servitor's crystals over the fight, as the solo hunter pays them (ColdLoop: crystalsPerMs x the fight's time); the plan had it out only
			// when its crystals covered the longest fight (fourPet).
			long crystals = 0L;
			final double[] upkeep = (_coldModel == 4) ? _raidPetUpkeep.get(bot.getId()) : null;
			if (upkeep != null)
			{
				final int item = (int) upkeep[0];
				crystals = Math.min((long) Math.ceil(upkeep[1] * fightSeconds * 1000.0), bot.getItems().carried().getOrDefault(item, 0L));
				if (crystals > 0L)
				{
					bot.getItems().remove(item, crystals);
				}
			}
			if ((fired > 0L) || (drunk > 0L) || (crystals > 0L))
			{
				events.add(new DecisionLog.Event(null, "Used " + DecisionLog.num(fired) + " shots, " + DecisionLog.num(drunk) + " potions" + ((crystals > 0L) ? (" and " + DecisionLog.num(crystals) + " crystals for its servitor") : "") + " in the fight"));
			}
		}

		@Override
		public void save(ColdBot bot)
		{
			_dao.update(bot);
		}

		@Override
		public boolean refund(ColdBot bot, int itemId, long count)
		{
			if (count <= 0L)
			{
				return true;
			}
			final boolean adena = itemId == Inventory.ADENA_ID;
			if (_handoff.isHot(bot.getId()) || bot.isHotLock())
			{
				// Hot: its live bag (the row is the character's to write back, so a write to it here would be lost or paid twice).
				final int amount = (int) Math.min(Integer.MAX_VALUE, count);
				if (adena)
				{
					return _handoff.payHot(bot.getId(), amount);
				}
				final Player live = World.getInstance().getPlayer((int) bot.getCharId());
				if (live == null)
				{
					return false;
				}
				ThreadPool.execute(() -> live.addItem(ItemProcessType.REFUND, itemId, amount, null, false));
				return true;
			}
			synchronized (bot)
			{
				if (adena)
				{
					bot.setAdena(Math.min(ColdEconomy.MAX_ADENA, bot.getAdena() + count));
				}
				else
				{
					bot.getItems().takeIn(itemId, count);
				}
			}
			_dao.update(bot);
			return true;
		}

		@Override
		public void experience(ColdBot bot, long exp, long sp, List<DecisionLog.Event> events)
		{
			final ExperienceData experience = ExperienceData.getInstance();
			final IntToLongFunction toNext = level -> Math.max(1L, experience.getExpForLevel(level + 1) - experience.getExpForLevel(level));
			final int before = bot.getLevel();
			final ColdProgression.Progress progress = ColdProgression.resolve(before, bot.getExpIntoLevel(), 60_000L, Math.min(_config.maxLevel(), experience.getMaxLevel()), toNext, level -> exp);
			bot.setLevel(progress.level());
			bot.setExpIntoLevel(progress.expIntoLevel());
			bot.setSp(Math.min(ColdEconomy.MAX_ADENA, bot.getSp() + sp));
			if (progress.level() > before)
			{
				events.add(new DecisionLog.Event(null, "Reached level " + progress.level() + " from the raid"));
			}
		}
	}

	/** What the siege director reads off the members' bodies besides the raid host's: their sitting regen, their M.Def, their run speed. */
	private final class SiegeBodies implements LivingSieges.Bodies
	{
		private final ZoneCombat _model;
		private final Map<Long, List<org.l2jmobius.gameserver.model.skill.Skill>> _gives = new HashMap<>(); // each giver's buffs, for this pass

		SiegeBodies(ZoneCombat model)
		{
			_model = model;
		}

		@Override
		public RaidPlanner.Recovery recovery(ColdBot bot)
		{
			if (_coldModel != 4)
			{
				return null; // shortcut: on 2.0 there are no bodies to read the regen from (as RaidHost.prepMs): the team starts each fight whole
			}
			synchronized (ColdBody.class)
			{
				final ColdMatchup table = coldTable(bot);
				if (table == null)
				{
					return null;
				}
				final Player body = table.body();
				// As ColdLoop's rests: the server's regen a tick (Formulas.calcHpRegen / calcMpRegen, standing) a second, x the sit factor.
				final double hp = (org.l2jmobius.gameserver.model.stats.Formulas.calcHpRegen(body) / ColdLoop.REGEN_TICK_S) * ColdLoop.SIT_OVER_STAND;
				final double mp = (org.l2jmobius.gameserver.model.stats.Formulas.calcMpRegen(body) / ColdLoop.REGEN_TICK_S) * ColdLoop.SIT_OVER_STAND;
				return new RaidPlanner.Recovery(hp, mp, body.getMaxHp(), body.getMaxMp());
			}
		}

		@Override
		public double mDef(ColdBot bot, ColdLife.Context life)
		{
			// The member's M.Def as RaidHost.member has its P.Def: its gear's (ColdLife.statsOf) x the baseline buffs.
			return ColdLife.statsOf(bot, life.gear(), _model).mDef() * _model.raidMagicDefence(bot.getClassId(), bot.getLevel());
		}

		/**
		 * On cold sim 4.0 its body's run speed (CreatureStat.getRunSpeed: armor, passives, Stat.RUN_SPEED) with the buffs its party gives it on (a body cache of
		 * the sieges' own, _siegeRunBodies, so the raid measurer's bodies are never pushed out or reset). On 2.0 the class's base run speed (PlayerTemplate RUN).
		 * shortcut: on 2.0 the walk is at the class's base run speed, without buffs or armor (no bodies to read); upgrade by running the cold model 4.0.
		 */
		@Override
		public double runSpeed(ColdBot bot, List<ColdBot> party)
		{
			if (_coldModel == 4)
			{
				synchronized (ColdBody.class)
				{
					final ColdMatchup table = coldTable(bot, coldReagents(bot), partyBuffsOn(bot, party, _gives), _siegeRunBodies);
					if (table != null)
					{
						return table.body().getRunSpeed();
					}
				}
			}
			final PlayerTemplate template = PlayerTemplateData.getInstance().getTemplate(bot.getClassId());
			return (template == null) ? 0.0 : template.getBaseMoveSpeed(org.l2jmobius.gameserver.model.stats.MoveType.RUN);
		}

		/**
		 * On cold sim 4.0 from its body: a mage class (Player.isMageClass) deals magic, against the guards' M.Def; on 2.0 by its class role: a mystic class
		 * (LivingSupplies.isMystic) deals magic. Others deal physical damage.
		 */
		@Override
		public double magicShare(ColdBot bot)
		{
			if (_coldModel == 4)
			{
				synchronized (ColdBody.class)
				{
					final ColdMatchup table = coldTable(bot);
					if (table != null)
					{
						return table.body().isMageClass() ? 1.0 : 0.0;
					}
				}
			}
			return LivingSupplies.isMystic(bot.getClassId()) ? 1.0 : 0.0;
		}
	}

	private void loadShotDemand()
	{
		try
		{
			final Path file = shotDemandFile();
			if (Files.exists(file))
			{
				final int read = _shotDemand.decode(Files.readString(file, StandardCharsets.UTF_8), LivingClock.now());
				LOGGER.info("LivingPopulation: restored " + read + " shot demand buckets.");
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the shot demand file: " + e.getMessage(), e);
		}
	}

	private Path clockFile()
	{
		return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-clock.txt");
	}

	/** Restores the sim clock's offset from real time (left by a faster run), so the clock never goes backwards. */
	private void loadClock()
	{
		try
		{
			final Path file = clockFile();
			if (Files.exists(file))
			{
				final String text = Files.readString(file, StandardCharsets.UTF_8).trim();
				if (!text.isEmpty())
				{
					LivingClock.restore(Long.parseLong(text));
					LOGGER.info("LivingPopulation: sim clock restored, " + ((LivingClock.offset() / 60_000L)) + " minute(s) ahead of real time.");
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the sim clock file: " + e.getMessage(), e);
		}
	}

	/** Saves the sim clock's offset. Nothing is written while the clock has never left real time. */
	private void saveClock()
	{
		try
		{
			final Path file = clockFile();
			final long offset = LivingClock.offset();
			if ((offset == 0L) && (LivingClock.speed() == 1) && !Files.exists(file))
			{
				return;
			}
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			Files.write(file, Long.toString(offset).getBytes(StandardCharsets.UTF_8));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the sim clock: " + e.getMessage(), e);
		}
	}

	private Path gearOrdersFile()
	{
		return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-gearorders.txt");
	}

	private void loadGearOrders()
	{
		try
		{
			final Path file = gearOrdersFile();
			if (Files.exists(file))
			{
				_gearOrders.decode(Files.readString(file, StandardCharsets.UTF_8));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the gear orders file: " + e.getMessage(), e);
		}
	}

	private Path requestsFile()
	{
		return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-gearrequests.txt");
	}

	private void loadRequests()
	{
		try
		{
			final Path file = requestsFile();
			if (Files.exists(file))
			{
				_requests.decode(Files.readString(file, StandardCharsets.UTF_8));
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the gear requests file: " + e.getMessage(), e);
		}
	}

	private void saveRequests()
	{
		try
		{
			final Path file = requestsFile();
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			Files.write(file, _requests.encode().getBytes(StandardCharsets.UTF_8));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the gear requests: " + e.getMessage(), e);
		}
	}

	private void saveGearOrders()
	{
		try
		{
			final Path file = gearOrdersFile();
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			Files.write(file, _gearOrders.encode().getBytes(StandardCharsets.UTF_8));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the gear orders: " + e.getMessage(), e);
		}
	}

	private Path clansFile()
	{
		return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-clans.txt");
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
		final long now = System.currentTimeMillis();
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
		final LivingClans clans = new LivingClans(_random, _dao);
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
		watchPvpKills();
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
			if ((_clans == null) || !isHuman(victim) || (killer == null))
			{
				return;
			}
			final long botId = PhantomManager.getInstance().livingBotIdOf(killer);
			final ColdBot bot = (botId > 0) ? botById(botId) : null;
			if (bot != null)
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
		return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-clanquests.txt");
	}

	/** Sends the bots held on a clan quest that is not under way (not put back after a restart) back to hunting. */
	private void releaseClanQuests(LivingClans clans)
	{
		for (ColdBot bot : _bots)
		{
			if (ColdLife.CLAN_QUEST.equals(bot.getActivity()) && ((clans == null) || !clans.onQuest(bot.getId())))
			{
				bot.setLeg(null);
				bot.setActivity(ColdLife.HUNTING);
			}
		}
	}

	/** Saves the clan quests under way (LivingClans.encodeQuests), so a restart goes on with them. */
	private void saveClanQuests()
	{
		try
		{
			final LivingClans clans = _clans;
			if (clans != null)
			{
				writeAtomic(clanQuestsFile(), clans.encodeQuests()); // a crash mid-write leaves the last good file, never a torn one
				clans.questsSaved(); // only now: a failed write is tried again with the next save
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the clan quests: " + e.getMessage(), e);
		}
	}

	private Path siegesFile()
	{
		return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-sieges.txt");
	}

	/** Saves the sieges under way and the clans' paper chances (LivingSieges), so a restart resumes them. */
	private void saveSieges()
	{
		try
		{
			final LivingSieges sieges = _sieges;
			if (sieges != null)
			{
				writeAtomic(siegesFile(), ClanRules.encodeSieges(sieges.save()) + sieges.saveHalls());
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the sieges under way: " + e.getMessage(), e);
		}
	}

	private void saveClans()
	{
		try
		{
			final LivingClans clans = _clans;
			if (clans != null)
			{
				final ClanRules.Book book = clans.book();
				synchronized (book) // no founding slips in between the text written and the book marked saved
				{
					writeAtomic(clansFile(), book.encode());
					book.saved(); // only now: a failed save stays dirty and the next snapshot tries again
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the clan book: " + e.getMessage(), e);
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
		final LivingClans clans = _clans;
		if ((clans == null) || (sender == null) || (sender.getParty() == null) || !LivingChat.asksToJoinClan(text))
		{
			return;
		}
		final Map<Long, Player> hot = PhantomManager.getInstance().livingPopulationPhantoms();
		final List<org.l2jmobius.gameserver.model.clan.Clan> found = new ArrayList<>();
		for (Map.Entry<Long, Player> entry : hot.entrySet())
		{
			if (!sender.getParty().containsPlayer(entry.getValue()))
			{
				continue;
			}
			final ColdBot bot = botById(entry.getKey());
			final org.l2jmobius.gameserver.model.clan.Clan clan = ((bot == null) || (bot.getClanId() == 0L) || !clans.isLivingClan((int) bot.getClanId())) ? null : org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClan((int) bot.getClanId());
			if ((clan != null) && !found.contains(clan))
			{
				found.add(clan);
			}
		}
		if (found.isEmpty())
		{
			return;
		}
		org.l2jmobius.gameserver.model.clan.Clan chosen = (found.size() == 1) ? found.get(0) : null;
		final String lower = text.toLowerCase(java.util.Locale.ROOT);
		for (org.l2jmobius.gameserver.model.clan.Clan clan : found)
		{
			if (lower.contains(clan.getName().toLowerCase(java.util.Locale.ROOT)))
			{
				chosen = clan;
				break;
			}
		}
		if (chosen == null) // bots of several living clans in the party and none named: ask instead of guessing
		{
			final List<String> names = new ArrayList<>();
			for (org.l2jmobius.gameserver.model.clan.Clan clan : found)
			{
				names.add(clan.getName());
			}
			names.sort(String.CASE_INSENSITIVE_ORDER);
			sender.sendMessage("Your party has members of several clans: " + String.join(", ", names) + ". Say the clan's name, or use .clanjoin <clan name>.");
			return;
		}
		requestClanJoin(sender, chosen.getName());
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
		// A temp file of its own per write (same directory, so the move stays atomic): two saves at once cannot write into each other's temp. Made by a plain
		// create (the default permissions any save gets; Files.createTempFile would make it owner-only, 0600), then given the target's permissions when it
		// has some, so the move keeps them.
		final Path dir = file.toAbsolutePath().getParent();
		final Path temp = dir.resolve(file.getFileName() + "." + java.util.UUID.randomUUID() + ".tmp");
		try
		{
			Files.writeString(temp, text, StandardCharsets.UTF_8, java.nio.file.StandardOpenOption.CREATE_NEW, java.nio.file.StandardOpenOption.WRITE);
			if (Files.exists(file) && Files.getFileStore(temp).supportsFileAttributeView(java.nio.file.attribute.PosixFileAttributeView.class))
			{
				Files.setPosixFilePermissions(temp, Files.getPosixFilePermissions(file));
			}
			Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
		}
		finally
		{
			Files.deleteIfExists(temp); // gone after the move; left only by a failed write
		}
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
		return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-strife.txt");
	}

	/** Restores the Seal of Strife contest (its tally, holder and round) with the settings as they are now. */
	private void loadStrife()
	{
		try
		{
			final Path file = strifeFile();
			_strife = StrifeContest.decode(Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : null, _strifeDays, _strifeScoring);
			ColdLife.setStrifeContest(_strife);
			LOGGER.info("LivingPopulation: " + _strife.summary(LivingClock.now()));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the Seal of Strife contest: " + e.getMessage(), e);
		}
	}

	private void saveStrife()
	{
		try
		{
			final Path file = strifeFile();
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			writeAtomic(file, _strife.encode()); // a crash mid-write never leaves a broken file (a fresh contest would forget the holder)
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the Seal of Strife contest: " + e.getMessage(), e);
		}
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
		for (org.l2jmobius.gameserver.model.spawns.AutoSpawnHandler.AutoSpawnInstance spawn : org.l2jmobius.gameserver.model.spawns.AutoSpawnHandler.getInstance().getAutoSpawnInstances(npcId))
		{
			for (org.l2jmobius.gameserver.model.actor.Npc npc : spawn.getNpcList())
			{
				if (npc.isSpawned() && !npc.isDecayed())
				{
					return new ZoneCatalog.Point(npc.getX(), npc.getY(), npc.getZ());
				}
			}
		}
		return null;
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
	 * @return who holds the Seal of Strife for the bots' sieges: in the no-schedule mode the winner of the last contest (the server's own owner never
	 *         changes there), else the server's own owner. {@link SevenSignsRules#CABAL_NULL} for nobody.
	 */
	public int strifeHolder()
	{
		return org.l2jmobius.gameserver.model.sevensigns.SevenSignsAutoClose.manualCycle() ? _strife.holder() : SevenSigns.getInstance().getSealOwner(SevenSigns.SEAL_STRIFE); // with the day timers the server's own cycle decides Strife, for live and paper sieges alike
	}

	/**
	 * A player traded seal stones for Ancient Adena at a priest ({@code SignsPriest} case 18): in the no-schedule mode their value counts for the player's
	 * side in the Seal of Strife contest, as a bot's do (user decision). Any thread.
	 * @param player the player
	 * @param value the stones' value (the Ancient Adena they paid)
	 */
	public void onStonesExchanged(Player player, int value)
	{
		if ((player != null) && (value > 0) && org.l2jmobius.gameserver.model.sevensigns.SevenSignsAutoClose.manualCycle() && _started.get())
		{
			_strife.add(SevenSigns.getInstance().getPlayerCabal(player.getObjectId()), -player.getObjectId(), value);
		}
	}

	/** @return what castle the bot's clan has to do with, read from the server's clans: SevenSignsRules.CLAN_CASTLE, ALLY_CASTLE or NO_CASTLE */
	private int castleOf(ColdBot bot)
	{
		final org.l2jmobius.gameserver.model.clan.Clan clan = (bot.getClanId() <= 0L) ? null : org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClan((int) bot.getClanId());
		if (clan == null)
		{
			return SevenSignsRules.NO_CASTLE;
		}
		if (clan.getCastleId() > 0)
		{
			return SevenSignsRules.CLAN_CASTLE;
		}
		if (clan.getAllyId() > 0)
		{
			for (org.l2jmobius.gameserver.model.clan.Clan ally : org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClanAllies(clan.getAllyId()))
			{
				if (ally.getCastleId() > 0)
				{
					return SevenSignsRules.ALLY_CASTLE;
				}
			}
		}
		return SevenSignsRules.NO_CASTLE;
	}

	private void saveShotDemand()
	{
		try
		{
			final Path file = shotDemandFile();
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			Files.write(file, _shotDemand.encode(LivingClock.now()).getBytes(StandardCharsets.UTF_8));
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the shot demand: " + e.getMessage(), e);
		}
	}

	/** The Market view sums a whole day of counters, so it is written less often than the snapshot. */
	private static final long MARKET_INTERVAL_MS = 60_000L;
	private long _marketSavedAt;

	/** Writes the money and market counters next to the snapshot, for the monitor's Market view, at most once a minute. */
	private void saveMarket() throws java.io.IOException
	{
		final long now = LivingClock.now();
		if ((now - _marketSavedAt) < MARKET_INTERVAL_MS)
		{
			return;
		}
		_marketSavedAt = now;
		final Map<Integer, EconomyLedger.Holding> holdings = new HashMap<>();
		for (ColdBot bot : _bots)
		{
			final long hot = _handoff.hotAdena(bot.getId());
			final long adena = (hot >= 0L) ? hot : bot.getAdena();
			holdings.merge(EconomyLedger.band(bot.getLevel()), new EconomyLedger.Holding(1, adena), (a, b) -> new EconomyLedger.Holding(a.bots() + b.bots(), a.adena() + b.adena()));
		}
		final String json = EconomyLedger.get().render(_townStock.totals(), holdings, itemId ->
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			return (item == null) ? 0L : Math.max(0L, item.getReferencePrice() / 2L);
		}, itemId ->
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			return (item == null) ? String.valueOf(itemId) : item.getName();
		}, (_storage == null) ? null : (town, itemId) ->
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			return (item == null) ? 0L : traderCap(town, itemId, item.isStackable());
		}, now);
		Files.write(Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-market.json"), json.getBytes(StandardCharsets.UTF_8));
		saveLedger();
	}

	/** @return the file that keeps the money and market counters across restarts, next to the snapshot */
	private Path ledgerFile()
	{
		return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-ledger.txt");
	}

	/** Brings back the money and market counters, so the last hour and day are not lost to a restart. */
	private void loadLedger()
	{
		try
		{
			final Path file = ledgerFile();
			if (Files.exists(file))
			{
				final int read = EconomyLedger.get().decode(Files.readString(file, StandardCharsets.UTF_8), LivingClock.now());
				LOGGER.info("LivingPopulation: restored " + read + " money and market counters.");
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the money and market counters: " + e.getMessage(), e);
		}
	}

	private void saveLedger()
	{
		try
		{
			final Path file = ledgerFile();
			if (file.getParent() != null)
			{
				Files.createDirectories(file.getParent());
			}
			final Path temp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.write(temp, EconomyLedger.get().encode().getBytes(StandardCharsets.UTF_8));
			Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING); // a crash mid-write leaves the last good file
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the money and market counters: " + e.getMessage(), e);
		}
	}

	/** Saves the town stock when it changed, and writes it next to the snapshot for the monitor. */
	private void saveTownStock() throws java.io.IOException
	{
		if (!_townStock.dirty())
		{
			return;
		}
		final StringBuilder sb = new StringBuilder("{");
		boolean firstTown = true;
		for (Map.Entry<String, Map<Integer, Long>> town : _townStock.totals().entrySet())
		{
			sb.append(firstTown ? "" : ",").append('"').append(town.getKey()).append("\":[");
			firstTown = false;
			boolean first = true;
			for (Map.Entry<Integer, Long> item : town.getValue().entrySet())
			{
				final ItemTemplate template = ItemData.getInstance().getTemplate(item.getKey());
				final String name = (template == null) ? String.valueOf(item.getKey()) : template.getName().replace("\\", "").replace("\"", "");
				sb.append(first ? "" : ",").append("{\"id\":").append(item.getKey()).append(",\"name\":\"").append(name).append("\",\"count\":").append(item.getValue()).append('}');
				first = false;
			}
			sb.append(']');
		}
		sb.append('}');
		Files.write(Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-townstock.json"), sb.toString().getBytes(StandardCharsets.UTF_8));
		if (_stockSaving)
		{
			_townStockDao.save(_townStock); // writes only the listings that changed, and deletes the emptied ones
		}
		else
		{
			_townStock.clean();
		}
	}

	/** @return the file that marks a population reset under way (the ids of the bots it removes), next to the snapshot */
	private Path resetFile()
	{
		return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-reset.txt");
	}

	/** Records a reset under way, so a restart before it is done carries on with it instead of skipping the market wipe. */
	private void saveResetMarker()
	{
		final StringBuilder text = new StringBuilder();
		for (long id : _resetBotIds)
		{
			text.append(id).append('\n');
		}
		final Path file = resetFile();
		try
		{
			final Path temp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(temp, text.toString(), StandardCharsets.UTF_8);
			Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not save the reset marker " + file + " (a restart before the reset is done would skip the market wipe): " + e.getMessage(), e);
		}
	}

	/**
	 * At start, carries on with a reset the server stopped in the middle of: the bots of the reset already deleted are read
	 * back from the marker (so their gear orders are still told apart from the players'), and every bot still here is
	 * marked again. No bot was born during the reset, so every bot still here belongs to it.
	 */
	private void resumeReset()
	{
		final Path file = resetFile();
		if (!Files.exists(file))
		{
			return;
		}
		try
		{
			for (String line : Files.readAllLines(file, StandardCharsets.UTF_8))
			{
				final String id = line.trim();
				if (!id.isEmpty())
				{
					_resetBotIds.add(Long.parseLong(id));
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read the reset marker " + file + "; the reset carries on with the bots still here: " + e.getMessage(), e);
		}
		for (ColdBot bot : _bots)
		{
			_resetBotIds.add(bot.getId());
			_removals.add(bot.getId());
		}
		_resetPending = true;
		saveResetMarker();
		LOGGER.info("LivingPopulation: a population reset was under way when the server stopped; it carries on with " + _bots.size() + " bot(s) left to remove.");
	}

	/** @return the monitor's request file, next to the snapshot */
	private Path requestFile()
	{
		return Path.of(_config.snapshotFile()).resolveSibling("LivingPopulation-requests.json");
	}

	/**
	 * Reads the monitor's request file, if there is one, and deletes it: bots to remove (by id, checked against the
	 * name the monitor showed, so a stale request never hits another bot) and optionally a new population size, which
	 * applies right away so the removed bots are not born again. Runs on the resolver thread, or at start.
	 */
	private void readRequests()
	{
		final Path file = requestFile();
		if (!Files.exists(file))
		{
			return;
		}
		String text;
		try
		{
			text = Files.readString(file, StandardCharsets.UTF_8);
			Files.delete(file);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not read " + file + ": " + e.getMessage(), e);
			return;
		}
		try
		{
			if (!(Json.parse(text) instanceof Map<?, ?> root))
			{
				return;
			}
			if (root.get("populationSize") instanceof Number size)
			{
				_populationTarget = Math.max(0, size.intValue());
				LOGGER.info("LivingPopulation: population size set to " + _populationTarget + " from the monitor.");
			}
			if (Boolean.TRUE.equals(root.get("resetPopulation")))
			{
				for (ColdBot bot : _bots)
				{
					_resetBotIds.add(bot.getId());
					if (_removals.add(bot.getId()))
					{
						bot.getDecisions().add(LivingClock.now(), null, "Marked for removal: population reset from the monitor");
					}
				}
				_resetPending = true;
				saveResetMarker();
				LOGGER.info("LivingPopulation: population reset requested from the monitor; " + _bots.size() + " bot(s) marked for removal, the market is wiped once they are gone.");
			}
			if (root.get("remove") instanceof List<?> list)
			{
				final Map<Long, ColdBot> byId = new HashMap<>();
				for (ColdBot bot : _bots)
				{
					byId.put(bot.getId(), bot);
				}
				int marked = 0;
				for (Object item : list)
				{
					if ((item instanceof Map<?, ?> request) && (request.get("id") instanceof Number id))
					{
						final ColdBot bot = byId.get(id.longValue());
						if ((bot != null) && bot.getName().equals(request.get("name")) && _removals.add(bot.getId()))
						{
							bot.getDecisions().add(LivingClock.now(), null, "Marked for removal from the monitor");
							marked++;
						}
					}
				}
				if (marked > 0)
				{
					LOGGER.info("LivingPopulation: " + marked + " bot(s) marked for removal from the monitor.");
				}
			}
		}
		catch (Json.JsonException e)
		{
			LOGGER.warning("LivingPopulation: ignored an unreadable request file from the monitor: " + e.getMessage());
		}
	}

	/**
	 * Removes the bots marked for removal: a hot one is cooled first (its character leaves the world), and once it is
	 * cold and no character of it is live, its row and its character (only one on the Living Population account) are
	 * deleted for good. A bot not ready yet is retried on the next tick.
	 */
	private void removeRequested()
	{
		if (_removals.isEmpty() && !_resetPending)
		{
			return;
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
		dissolveClans(); // first: a stop after it finds the clans gone, and the book entries of gone clans are dropped at the next start
		// A player's request is an order in the same book, and its materials or finished piece sit in the stock wiped below,
		// so the requests are cancelled too: an advance the player paid comes back, and the player is told. The advance is
		// paid when Sateya starts crafting, and that is also when the request leaves the open requests, so every player
		// order is read from the order book in any state (wish, crafting or ready), plus the open requests that have no
		// order yet. The orders of the deleted hunters need nothing: their bots are gone.
		final Set<Long> players = new LinkedHashSet<>();
		for (GearOrders.Order order : _gearOrders.all())
		{
			if (!_resetBotIds.contains(order.botId()))
			{
				players.add(order.botId());
			}
		}
		for (PlayerRequests.Request request : _requests.all())
		{
			players.add(request.playerId());
		}
		for (long playerId : players)
		{
			final GearOrders.Order order = _gearOrders.of(playerId);
			final long advance = (order == null) ? 0L : order.advance();
			if (advance > 0L)
			{
				// Owed first and paid once everything is saved (below, or at the next login): a stop in the middle of the wipe
				// then never pays an advance twice, and the owed amount is saved with the cancelled requests (cancelAll keeps it).
				_requests.owe(playerId, advance);
			}
			_requests.settle(playerId);
			tell(playerId, "The world was reset, so I've cancelled your craft " + ((order != null) && (order.state() != GearOrders.State.WISH) ? "order" : "request") + ((advance > 0L) ? " and your advance comes back to you." : ".") + " You can ask me again now.");
		}
		_requests.cancelAll();
		EconomyLedger.get().clear();
		_townStock.wipe();
		_shotDemand.clear();
		_crowd.clear();
		_shareNoted.clear();
		synchronized (_busyLock)
		{
			_busyLoaded = true; // the record is empty on purpose now: the file is replaced by it
		}
		_gearOrders.clear();
		_wanted.clear(); // the crafters that posted these are gone
		_recipeGoalsAt = Long.MIN_VALUE; // the recipe goals are posted again on the next tick
		saveLedger();
		saveShotDemand();
		saveBusyHours();
		saveRequests(); // before the orders: what is owed to players is on disk before their orders are gone
		saveGearOrders();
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
			for (Map.Entry<LivingGear.Slot, Integer> entry : worn.entrySet())
			{
				final LivingGear.Piece piece = gear.piece(entry.getValue());
				items.add(new String[]
				{
					entry.getKey().label(),
					(piece == null) ? ("item " + entry.getValue()) : piece.name(),
					(piece == null) ? "" : ColdBotStatus.gradeName(piece.grade())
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
		if ((_executor == null) || (sender == null) || (name == null) || !FakePlayersConfig.FAKE_PLAYERS_ENABLED || !FakePlayersConfig.FAKE_PLAYER_CHAT)
		{
			return false;
		}
		final ColdBot bot = botNamed(name);
		if (bot == null)
		{
			return false;
		}
		if (ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName()) && handleRequestCommand(sender, bot, text))
		{
			return true; // a command for her gear trade: she answered it
		}
		final LivingClans clans = _clans;
		if ((clans != null) && (bot.getClanId() != 0L) && clans.isLivingClan((int) bot.getClanId()) && (LivingChat.asksToJoinClan(text) || (answersRecruiting(bot) && LivingChat.asksToJoin(text))))
		{
			final org.l2jmobius.gameserver.model.clan.Clan clan = org.l2jmobius.gameserver.data.sql.ClanTable.getInstance().getClan((int) bot.getClanId());
			if (clan != null)
			{
				sender.sendPacket(new CreatureSay(sender, ChatType.WHISPER, "->" + bot.getName(), text));
				requestClanJoin(sender, clan.getName());
				return true; // its leader answers
			}
		}
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		final int level = (live != null) ? live.getLevel() : bot.getLevel();
		final PlayerClass playerClass = PlayerClass.getPlayerClass((live != null) ? live.getPlayerClass().getId() : bot.getClassId());
		final String location = (live != null) ? FakePlayerChatManager.nearestLocation(live) : FakePlayerChatManager.nearestLocation(bot.getX(), bot.getY());
		final String activity = LivingChat.activity(bot.getActivity(), ground(bot.getZone()), bot.getTown());
		sender.sendPacket(new CreatureSay(sender, ChatType.WHISPER, "->" + bot.getName(), text));
		FakePlayerChatManager.getInstance().handleLivingWhisper(sender, bot.getName(), level, displayName(playerClass), displayName(bot.getRace()), location, activity, text, partyOfferFor(sender, bot));
		return true;
	}

	/** How long after a recruiting shout a plain "can I join" to that bot means its clan (FPC-412). */
	private static final long RECRUIT_ANSWER_MS = 30L * 60_000L;

	/** @return whether the bot's last shout was clan recruiting, recent enough that a join whisper answers it */
	private static boolean answersRecruiting(ColdBot bot)
	{
		final ShoutLog log = bot.getShouts();
		final long recruitAt = log.recruitAt();
		return (recruitAt > 0) && (recruitAt >= log.lfpAt()) && ((System.currentTimeMillis() - recruitAt) <= RECRUIT_ANSWER_MS);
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
		if ((player == null) || !player.isOnline() || _closing)
		{
			return;
		}
		final ColdBot bot = botNamed(botName);
		if (bot != null)
		{
			formParty(bot, player, comeToBot);
		}
	}

	/** The most members a party holds (Interlude). */
	private static final int PARTY_MAX_MEMBERS = 9;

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
		if ((player == null) || !player.isOnline())
		{
			return "";
		}
		if (_joining.contains(bot.getId()))
		{
			return ""; // already answering an invite
		}
		if (resents(bot, player))
		{
			return RelationRules.partyRefusal(bot.getTraits(), java.util.concurrent.ThreadLocalRandom.current());
		}
		if (LivingClock.speed() > 1)
		{
			return "cant join pts rn, the world runs at " + LivingClock.speed() + "x"; // above speed 1 no bot goes hot
		}
		if ((CursedWeaponsManager.getInstance().checkOwnsWeaponId(player.getObjectId()) >= 0) || holdsCursed(bot))
		{
			return "no pt with a cursed sword around, sry";
		}
		if (ColdLife.DEAD.equals(bot.getActivity()))
		{
			return "im dead rn, ask me later";
		}
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		if ((live != null) && live.isInParty())
		{
			return (live.getParty() == player.getParty()) ? "" : "already in a pt, sry";
		}
		if (ColdLife.CLASS_MASTER.equals(bot.getActivity()))
		{
			return "doing my class change rn, ask me after";
		}
		final org.l2jmobius.gameserver.model.groups.Party party = player.getParty();
		if ((party != null) && !party.isLeader(player))
		{
			return "ur in a pt already, ask ur leader to inv me";
		}
		if ((party != null) && (party.getMemberCount() >= PARTY_MAX_MEMBERS))
		{
			return "ur pt is full";
		}
		final PlayerClass playerClass = PlayerClass.getPlayerClass((live != null) ? live.getPlayerClass().getId() : bot.getClassId());
		final boolean support = (playerClass != null) && PhantomManager.roleForClass(playerClass).isSupport();
		return levelGapRefusal((live != null) ? live.getLevel() : bot.getLevel(), player.getLevel(), support);
	}

	/**
	 * The bot and the player agreed to group (a whisper, or a yes to its offer in shout): the party really forms
	 * (FPC-436). A player in no party gets the bot's invite (a cold bot first becomes a live character where it is); a
	 * player who leads a party has the bot join it at once. Once in, the bot travels to the player, or waits where it is
	 * when the player said they come to it. When the server cannot form the party, the bot whispers why (FPC-435).
	 * @param bot the bot
	 * @param player the player
	 * @param comeToBot whether the player said they come to the bot
	 */
	private void formParty(ColdBot bot, Player player, boolean comeToBot)
	{
		final String refusal = partyRefusal(bot, player);
		if (refusal != null)
		{
			if (!refusal.isEmpty())
			{
				whisper(player, bot.getName(), refusal);
			}
			return;
		}
		if (comeToBot)
		{
			_comesToBot.put(bot.getId(), player.getObjectId());
		}
		else
		{
			_comesToBot.remove(bot.getId());
		}
		if (player.getParty() != null)
		{
			// It leads a party: the bot cannot invite it, so it joins as if the player had invited it.
			FakePlayerChatManager.openLivingPartyFor(player, bot.getName());
			onPartyInvite(player, bot.getName());
			return;
		}
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		if (live != null)
		{
			invitePlayer(bot, player);
			return;
		}
		// A row only: it becomes a live character where it is, then sends the invite.
		final ScheduledExecutorService executor = _executor;
		if (executor == null)
		{
			return;
		}
		bot.getDecisions().add(LivingClock.now(), null, "Agreed to group with " + player.getName() + ": going live to send the invite");
		executor.execute(() -> _handoff.activateForParty(bot, LivingClock.now()));
		waitLiveThenInvite(player, bot, LivingClock.now() + PARTY_GO_LIVE_TIMEOUT_MS);
	}

	/** Checks every second until the bot's character is in the world, then sends the player its invite (game thread). */
	private void waitLiveThenInvite(Player player, ColdBot bot, long giveUpAt)
	{
		ThreadPool.schedule(() ->
		{
			final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
			if ((live == null) || !_handoff.isHot(bot.getId()) || (World.getInstance().findObject(live.getObjectId()) == null))
			{
				if (LivingClock.now() < giveUpAt)
				{
					waitLiveThenInvite(player, bot, giveUpAt);
					return;
				}
				whisper(player, bot.getName(), "sry cant rn");
				return;
			}
			invitePlayer(bot, player);
		}, 1000);
	}

	/** Bot id to the player object id that said it comes to the bot: on joining, the bot waits instead of travelling (FPC-436). */
	private final Map<Long, Integer> _comesToBot = new ConcurrentHashMap<>();

	/**
	 * A living bot offered itself in shout to a player looking for a group (FPC-436): the player's yes, in shout or a
	 * whisper, has the bot send the invite, as after its own whisper offer.
	 */
	private void offeredInShout(ColdBot bot, String speakerName, boolean human)
	{
		final Player player = human ? World.getInstance().getPlayer(speakerName) : null;
		if ((player == null) || PhantomManager.getInstance().isPhantom(player))
		{
			return;
		}
		final long now = System.currentTimeMillis();
		_partyOffers.put(player.getObjectId(), new PartyOfferWait(bot.getId(), now));
		_partyOfferedAt.put(player.getObjectId(), now);
	}

	/** A short shout ("me", "inv me pls") that says yes to the last looking-for-party shout without naming the bot: at most this many words. */
	private static final int LFP_YES_MAX_WORDS = 6;
	private static final java.util.regex.Pattern LFP_YES_WORD = java.util.regex.Pattern.compile("\\b(?:me|inv|invite|pt|party|join|grp|group)\\b", java.util.regex.Pattern.CASE_INSENSITIVE);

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
		final Player player = World.getInstance().getPlayer(speakerName);
		if ((player == null) || PhantomManager.getInstance().isPhantom(player))
		{
			return false;
		}
		final long now = System.currentTimeMillis();
		final PartyOfferWait wait = _partyOffers.get(player.getObjectId());
		ColdBot bot = null;
		if ((wait != null) && ((now - wait.at()) <= PARTY_OFFER_ANSWER_MS))
		{
			bot = botById(wait.botId());
		}
		else if ((_worldLfpBot != 0L) && ((now - _worldLfpAt) <= PARTY_OFFER_ANSWER_MS))
		{
			final ColdBot shouter = botById(_worldLfpBot);
			// Anyone may answer it, so a stray "ok" is not enough: the line names the bot, or is short and offers the speaker ("me", "inv me").
			if ((shouter != null) && (namesBot(text, shouter.getName()) || ((text.trim().split("\\s+").length <= LFP_YES_MAX_WORDS) && LFP_YES_WORD.matcher(text).find())))
			{
				bot = shouter;
			}
		}
		if (bot == null)
		{
			return false;
		}
		final int answer = FakePlayerChatParsing.livingOfferAnswer(text);
		if (answer < 0)
		{
			if (wait != null)
			{
				_partyOffers.remove(player.getObjectId(), wait);
			}
			return false; // a no: the brain may still answer it in shout
		}
		if ((answer == 0) && !(namesBot(text, bot.getName()) && FakePlayerChatParsing.isPartyAsk(text)))
		{
			return false; // not an answer to the offer
		}
		if (wait != null)
		{
			_partyOffers.remove(player.getObjectId(), wait);
		}
		if (bot.getId() == _worldLfpBot)
		{
			_worldLfpBot = 0L; // its group is taken
		}
		final boolean comeToBot = FakePlayerChatParsing.comesToBot(text);
		bot.getDecisions().add(LivingClock.now(), null, "Heard " + player.getName() + " say yes in shout to its group offer");
		final ColdBot answering = bot;
		ThreadPool.schedule(() ->
		{
			if (partyRefusal(answering, player) == null)
			{
				final boolean invites = player.getParty() == null; // a party leader is joined, not invited
				whisper(player, answering.getName(), invites ? (comeToBot ? "k, sending pt inv, ill wait for u" : "k, sending pt inv") : (comeToBot ? "k, joining, ill wait for u" : "k, joining"));
			}
			formParty(answering, player, comeToBot);
		}, Rnd.get(PARTY_ANSWER_MIN_MS, PARTY_ANSWER_MAX_MS) + 1500);
		return true;
	}

	/** @return whether the line names the bot as a whole word (case-insensitive) */
	private static boolean namesBot(String text, String botName)
	{
		return (text != null) && (botName != null) && java.util.regex.Pattern.compile("(?<![\\p{L}\\p{N}])" + java.util.regex.Pattern.quote(botName) + "(?![\\p{L}\\p{N}])", java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text).find();
	}

	// Party invites: a bot answers like a player clicking accept, after a moment.
	private static final int PARTY_ANSWER_MIN_MS = 1000;
	private static final int PARTY_ANSWER_MAX_MS = 2500;
	// Fighters decline a party this many levels away from the inviter; buffers and healers go anyway.
	static final int PARTY_LEVEL_GAP = 10;
	// How long the invite waits for the bot's character to come into the world before it gives up.
	private static final long PARTY_GO_LIVE_TIMEOUT_MS = 20_000L;
	private final Set<Long> _joining = ConcurrentHashMap.newKeySet();
	private final Map<Integer, Long> _botInvites = new ConcurrentHashMap<>(); // player object id to the bot that last asked it to group (the invite waits for the player's answer)
	private final Map<Long, Long> _inviteRollAt = new ConcurrentHashMap<>(); // bot id to when it may next ask a player (not saved)
	/** How long a live bot waits before asking a player again (3.0's party roll window). */
	private static final long INVITE_WINDOW_MS = 4L * 3_600_000L;
	/** How long a bot's party offer waits for the player's answer (real time). */
	private static final long PARTY_OFFER_ANSWER_MS = 3L * 60_000L;
	/** A player is asked by at most one bot this often (real time), so a crowd of bots does not keep whispering one player. */
	private static final long PARTY_OFFER_PLAYER_GAP_MS = 10L * 60_000L;
	/** A bot's party offer waiting for a player's answer. */
	private record PartyOfferWait(long botId, long at)
	{
	}
	private final Map<Integer, PartyOfferWait> _partyOffers = new ConcurrentHashMap<>(); // player object id to the bot that whispered it a party offer
	private final Map<Integer, Long> _partyOfferedAt = new ConcurrentHashMap<>(); // player object id to when a bot last whispered it a party offer (real time)

	/**
	 * A player answered yes to a bot's invite ({@link #invitePlayer}): the bot joins the player's party, as it does when the player invites it.
	 * Called by the answer packet before the stock handling.
	 * @param botCharacter the character that asked
	 * @param answerer the player who accepted
	 * @return whether it was one of this population's invites (the stock handling is skipped)
	 */
	public boolean onBotInviteAccepted(Player botCharacter, Player answerer)
	{
		final Long id = _botInvites.remove(answerer.getObjectId());
		final ColdBot bot = (id == null) ? null : botNamed(botCharacter.getName());
		if ((bot == null) || (bot.getId() != id))
		{
			return false;
		}
		if (_joining.add(bot.getId()))
		{
			ThreadPool.execute(() ->
			{
				try
				{
					joinParty(answerer, bot, botCharacter);
				}
				finally
				{
					_joining.remove(bot.getId());
				}
			});
		}
		return true;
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
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		if ((live == null) || live.isInParty() || live.isProcessingRequest() || holdsCursed(bot) || _joining.contains(bot.getId()))
		{
			return; // a cursed weapon's bearer cannot be in a party (stock rule)
		}
		final long now = System.currentTimeMillis();
		_partyOffers.values().removeIf(wait -> (now - wait.at()) > PARTY_OFFER_ANSWER_MS);
		_partyOfferedAt.values().removeIf(at -> (now - at) > PARTY_OFFER_PLAYER_GAP_MS);
		// Whom to ask (FPC-414): never a player it resents; a player it trusts is likelier to be asked first.
		final RelationRules.Settings rules = RelationRules.settings();
		final List<Player> candidates = new ArrayList<>();
		final List<Double> weights = new ArrayList<>();
		for (Player other : World.getInstance().getVisibleObjects(live, Player.class))
		{
			if (!mayAskToGroup(live, other) || _partyOffers.containsKey(other.getObjectId()) || _partyOfferedAt.containsKey(other.getObjectId()))
			{
				continue;
			}
			final Relationships.Memory memory = bot.getRelationships().memory(other.getObjectId(), now);
			if (RelationRules.avoids(memory, rules))
			{
				continue;
			}
			candidates.add(other);
			weights.add(RelationRules.offerWeight(memory, rules));
		}
		final int chosen = RelationRules.pick(weights.stream().mapToDouble(Double::doubleValue).toArray(), java.util.concurrent.ThreadLocalRandom.current());
		if (chosen >= 0)
		{
			final Player other = candidates.get(chosen);
			_partyOffers.put(other.getObjectId(), new PartyOfferWait(bot.getId(), now));
			_partyOfferedAt.put(other.getObjectId(), now);
			final PlayerClass playerClass = PlayerClass.getPlayerClass(live.getPlayerClass().getId());
			final String activity = LivingChat.activity(bot.getActivity(), ground(bot.getZone()), bot.getTown());
			FakePlayerChatManager.getInstance().sendLivingPartyOffer(other, bot.getName(), live.getLevel(), displayName(playerClass), displayName(bot.getRace()), FakePlayerChatManager.nearestLocation(live), activity);
			bot.getDecisions().add(LivingClock.now(), null, "Whispered " + other.getName() + " to ask for a group");
			return;
		}
	}

	/**
	 * @param live the bot's live character
	 * @param other a player it sees
	 * @return whether the bot may ask this player to group: a real player in no party, free to answer, and within
	 *         {@link #PARTY_LEVEL_GAP} levels of the bot whatever its role
	 */
	private static boolean mayAskToGroup(Player live, Player other)
	{
		return (other != null) && !PhantomManager.getInstance().isPhantom(other) && (other.getClient() != null) && !other.getClient().isDetached() && other.isOnline() && !other.isInParty() //
			&& !other.isProcessingRequest() && !other.isPartyBanned() && (CursedWeaponsManager.getInstance().checkOwnsWeaponId(other.getObjectId()) < 0) //
			&& (Math.abs(live.getLevel() - other.getLevel()) <= PARTY_LEVEL_GAP);
	}

	/**
	 * @param player who whispered a bot
	 * @param bot the bot
	 * @return the bot's waiting party offer to this player (what to do on a yes or a no), or null when there is none
	 */
	private FakePlayerChatManager.PartyOffer partyOfferFor(Player player, ColdBot bot)
	{
		final long now = System.currentTimeMillis();
		final PartyOfferWait wait = _partyOffers.get(player.getObjectId());
		if ((wait == null) || (wait.botId() != bot.getId()) || ((now - wait.at()) > PARTY_OFFER_ANSWER_MS))
		{
			if ((_worldLfpBot == bot.getId()) && ((now - _worldLfpAt) <= PARTY_OFFER_ANSWER_MS) && !PhantomManager.getInstance().isPhantom(player))
			{
				// A whisper answering its looking-for-party shout (FPC-436): a yes has it send the invite, as after a whisper offer.
				return new FakePlayerChatManager.PartyOffer(comeToBot ->
				{
					if (_worldLfpBot == bot.getId())
					{
						_worldLfpBot = 0L;
					}
					formParty(bot, player, comeToBot);
				}, () ->
				{
					// a no from one player leaves the shout open for others
				});
			}
			return null;
		}
		final int playerId = player.getObjectId();
		return new FakePlayerChatManager.PartyOffer(comeToBot ->
		{
			if (_partyOffers.remove(playerId, wait))
			{
				formParty(bot, player, comeToBot); // a cold bot (its offer was in shout) first goes live where it is (FPC-436)
			}
		}, () -> _partyOffers.remove(playerId, wait));
	}

	/**
	 * The player said yes to the bot's offer: the bot sends the party invite (the invite dialog), if both are still free.
	 * The bot joins their party if they accept ({@link #onBotInviteAccepted}).
	 */
	private void invitePlayer(ColdBot bot, Player other)
	{
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		if ((live == null) || live.isInParty() || holdsCursed(bot) || _joining.contains(bot.getId()) || (other == null) || !other.isOnline() || other.isInParty() || other.isPartyBanned())
		{
			return;
		}
		if (live.isProcessingRequest() || other.isProcessingRequest())
		{
			whisper(other, bot.getName(), "ur busy, whisper me again in a sec"); // it agreed: say why no invite comes (FPC-435)
			return;
		}
		_botInvites.put(other.getObjectId(), bot.getId());
		other.setActiveRequester(live);
		live.onTransactionRequest(other);
		other.sendPacket(new AskJoinParty(live.getName(), PartyDistributionType.RANDOM_INCLUDING_SPOIL));
		bot.getDecisions().add(LivingClock.now(), null, "Asked " + other.getName() + " to group");
	}

	/**
	 * @param botLevel the bot's level
	 * @param inviterLevel the inviter's level
	 * @param support whether the bot is a buffer or healer
	 * @return why it declines for the level gap, or null when the gap is fine
	 */
	static String levelGapRefusal(int botLevel, int inviterLevel, boolean support)
	{
		if (support || (Math.abs(botLevel - inviterLevel) <= PARTY_LEVEL_GAP))
		{
			return null;
		}
		return (botLevel < inviterLevel) ? ("too low for u, im " + botLevel + " :/") : ("lvl gap too big, im " + botLevel);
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
		if ((_executor == null) || (owner == null) || (name == null))
		{
			return false;
		}
		final ColdBot bot = botNamed(name);
		if (bot == null)
		{
			return false;
		}
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		final Player online = World.getInstance().getPlayer(name);
		if ((online != null) && (online != live))
		{
			// Another character online carries this name (an !lfm recruit, a buddy or a friend phantom). The invite is
			// meant for that one: the living row only shares its name, and answering for it turned the recruit's
			// "add me" into a cold-invite refusal (FPC-307).
			return false;
		}
		if ((CursedWeaponsManager.getInstance().checkOwnsWeaponId(owner.getObjectId()) >= 0) || holdsCursed(bot)) // the manager's state: a hot spawn whose weapon is not equipped yet still counts
		{
			owner.sendPacket(SystemMessageId.INVALID_TARGET); // as RequestJoinParty: no party with a cursed weapon's bearer
			return true;
		}
		if (LivingClock.speed() > 1)
		{
			owner.sendMessage("Bots do not join parties while the cold simulation runs at " + LivingClock.speed() + "x.");
			return true; // above speed 1 no bot goes hot, so none can join a party
		}
		if ((live != null) && live.isInParty())
		{
			if (live.getParty() != owner.getParty())
			{
				owner.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY);
				whisper(owner, bot.getName(), "already in a pt, sry");
			}
			return true;
		}
		if (!FakePlayerChatManager.mayInviteLivingBot(owner))
		{
			return true; // the stock refusal was sent
		}
		final SystemMessage invited = new SystemMessage(SystemMessageId.YOU_HAVE_INVITED_S1_TO_YOUR_PARTY);
		invited.addString(bot.getName());
		owner.sendPacket(invited);
		final int answerIn = Rnd.get(PARTY_ANSWER_MIN_MS, PARTY_ANSWER_MAX_MS);
		if (resents(bot, owner))
		{
			// It remembers what this player did (FPC-414): no party, whatever was said before.
			final String line = RelationRules.partyRefusal(bot.getTraits(), java.util.concurrent.ThreadLocalRandom.current());
			ThreadPool.schedule(() ->
			{
				owner.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY);
				whisper(owner, bot.getName(), line);
			}, answerIn);
			bot.getDecisions().add(LivingClock.now(), null, "Refused a party invite from " + owner.getName() + " (resents them)");
			return true;
		}
		if (!FakePlayerChatManager.isLivingPartyAgreed(owner, bot.getName()))
		{
			// Out of the blue: decline, then ask what they want, in its own voice.
			ThreadPool.schedule(() -> owner.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY), answerIn);
			handleWhisperQuietly(owner, bot, FakePlayerChatManager.INVITE_OUT_OF_BLUE);
			return true;
		}
		final PlayerClass playerClass = PlayerClass.getPlayerClass((live != null) ? live.getPlayerClass().getId() : bot.getClassId());
		final boolean support = (playerClass != null) && PhantomManager.roleForClass(playerClass).isSupport();
		final String gap = levelGapRefusal((live != null) ? live.getLevel() : bot.getLevel(), owner.getLevel(), support);
		if (gap != null)
		{
			ThreadPool.schedule(() ->
			{
				owner.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY);
				whisper(owner, bot.getName(), gap);
			}, answerIn);
			return true;
		}
		if (ColdLife.CLASS_MASTER.equals(bot.getActivity()))
		{
			ThreadPool.schedule(() ->
			{
				owner.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY);
				whisper(owner, bot.getName(), "doing my class change rn, inv me after");
			}, answerIn);
			return true;
		}
		if (!_joining.add(bot.getId()))
		{
			return true; // already answering an invite
		}
		bot.getDecisions().add(LivingClock.now(), null, "Accepted a party invite from " + owner.getName());
		final ScheduledExecutorService executor = _executor;
		ThreadPool.schedule(() -> executor.execute(() -> _handoff.activateForParty(bot, LivingClock.now())), answerIn);
		waitLiveThenJoin(owner, bot, LivingClock.now() + answerIn + PARTY_GO_LIVE_TIMEOUT_MS);
		return true;
	}

	/** Checks every second until the bot's character is in the world, then joins it to the party (game thread). */
	private void waitLiveThenJoin(Player owner, ColdBot bot, long giveUpAt)
	{
		ThreadPool.schedule(() ->
		{
			final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
			if ((live == null) || !_handoff.isHot(bot.getId()) || (World.getInstance().findObject(live.getObjectId()) == null))
			{
				if (LivingClock.now() < giveUpAt)
				{
					waitLiveThenJoin(owner, bot, giveUpAt);
					return;
				}
				_joining.remove(bot.getId());
				owner.sendPacket(SystemMessageId.THE_PLAYER_DECLINED_TO_JOIN_YOUR_PARTY);
				whisper(owner, bot.getName(), "sry cant rn");
				return;
			}
			try
			{
				joinParty(owner, bot, live);
			}
			finally
			{
				_joining.remove(bot.getId());
			}
		}, 1000);
	}

	private void joinParty(Player owner, ColdBot bot, Player live)
	{
		if (!owner.isOnline())
		{
			return;
		}
		final ColdLife.Context life = _handoff.life();
		final LivingPartyTravel travel = new LivingPartyTravel((life == null) ? null : life.catalog(), (life == null) ? 120.0 : life.travel().moveSpeed(), (life == null) ? 0 : life.travel().freeTeleportLevel());
		_handoff.setPartied(bot, true);
		synchronized (live) // the bot party sync adopts under this lock too: it cannot slip in between the two
		{
			PhantomPartyManager.getInstance().leaveLivingBotParty(live); // out of its bots' party AI before the player's takes it
			PhantomManager.getInstance().adoptLivingForParty(live);
		}
		if (!PhantomPartyManager.getInstance().joinFromTownFake(owner, live, lastSeen -> _handoff.setPartied(bot, false), travel))
		{
			return; // released at once: back on its own
		}
		bot.getDecisions().add(LivingClock.now(), null, "Joined " + owner.getName() + "'s party");
		final Integer comesToBot = _comesToBot.remove(bot.getId());
		if ((comesToBot != null) && (comesToBot == owner.getObjectId()) && (live.calculateDistance2D(owner) > LivingPartyTravel.ARRIVE_RANGE))
		{
			// The player said they come to it (FPC-436): it stays where it is and says where that is.
			travel.waitForLeader();
			final String zone = bot.getZone();
			final String where = ((zone != null) && !zone.isBlank() && ColdLife.isHunting(bot.getActivity())) ? ("at " + zone) : FakePlayerChatManager.nearestLocation(live);
			whisper(owner, bot.getName(), "k, im " + where + ", ill wait here");
			bot.getDecisions().add(LivingClock.now(), null, "Waits " + where + " for " + owner.getName() + " to come");
			return;
		}
		if (live.calculateDistance2D(owner) > LivingPartyTravel.ARRIVE_RANGE)
		{
			final LivingPartyTravel.Plan plan = travel.start(live, owner);
			final long minutes = Math.max(1L, Math.round(plan.seconds() / 60.0));
			whisper(owner, bot.getName(), plan.teleports() ? ("omw, gk to " + plan.town() + ", ~" + minutes + " min") : ("omw, ~" + minutes + " min walk"));
		}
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
		if (_executor == null)
		{
			return "Living bots are off on this server.";
		}
		final String refusal = PhantomPartyManager.getInstance().alliedRefusal(owner);
		if (refusal != null)
		{
			return refusal;
		}
		if (LivingClock.speed() > 1)
		{
			return "Bots do not join parties while the cold simulation runs at " + LivingClock.speed() + "x.";
		}
		final List<ColdBot> chosen = alliedPick(owner);
		if (chosen.size() < 2)
		{
			return "Not enough living bots within " + PARTY_LEVEL_GAP + " levels of you are free to form a party.";
		}
		final PhantomPartyManager.AlliedGroup group = PhantomPartyManager.getInstance().openAlliedGroup(owner, true);
		if (group == null)
		{
			return "";
		}
		final ScheduledExecutorService executor = _executor;
		final long now = LivingClock.now();
		for (ColdBot bot : chosen)
		{
			_joining.add(bot.getId());
			bot.getDecisions().add(now, null, "Agreed to join " + owner.getName() + "'s raid as allied party " + group.number());
			executor.execute(() -> _handoff.activateForParty(bot, LivingClock.now()));
			waitLiveThenJoinAllied(owner, bot, group, now + PARTY_GO_LIVE_TIMEOUT_MS);
		}
		// A party no bot reached (all of them failed to go live) is not kept as one of the player's.
		ThreadPool.schedule(() -> PhantomPartyManager.getInstance().closeAlliedIfEmpty(owner, group), PARTY_GO_LIVE_TIMEOUT_MS + 5000L);
		return "Allied party " + group.number() + " (living bots): " + chosen.size() + " bots are on their way.";
	}

	/**
	 * The bots of one allied living party: the free ones within {@link #PARTY_LEVEL_GAP} levels of the player, nearest
	 * levels first, one tank, one healer and one buffer, then damage dealers up to a full party (supports only when no
	 * damage dealer is left).
	 */
	private List<ColdBot> alliedPick(Player owner)
	{
		final List<ColdBot> free = new ArrayList<>();
		for (ColdBot bot : _bots)
		{
			if (alliedRefusal(bot, owner) == null)
			{
				free.add(bot);
			}
		}
		free.sort(Comparator.comparingInt(bot -> Math.abs(bot.getLevel() - owner.getLevel())));
		final List<ColdBot> chosen = new ArrayList<>();
		alliedTake(free, chosen, role -> role == PhantomManager.PartyRole.TANK, 1);
		alliedTake(free, chosen, role -> role == PhantomManager.PartyRole.HEALER, 1);
		alliedTake(free, chosen, role -> role == PhantomManager.PartyRole.BUFFER, 1);
		alliedTake(free, chosen, role -> !role.isSupport(), PARTY_MAX_MEMBERS - chosen.size());
		alliedTake(free, chosen, role -> true, PARTY_MAX_MEMBERS - chosen.size());
		return chosen;
	}

	/** Moves up to {@code count} bots whose party role fits from {@code free} to {@code chosen}, in order. */
	private static void alliedTake(List<ColdBot> free, List<ColdBot> chosen, java.util.function.Predicate<PhantomManager.PartyRole> fits, int count)
	{
		int taken = 0;
		for (java.util.Iterator<ColdBot> it = free.iterator(); it.hasNext() && (taken < count);)
		{
			final ColdBot bot = it.next();
			final PlayerClass playerClass = PlayerClass.getPlayerClass(bot.getClassId());
			if ((playerClass != null) && fits.test(PhantomManager.roleForClass(playerClass)))
			{
				chosen.add(bot);
				it.remove();
				taken++;
			}
		}
	}

	/** @return why this bot cannot join the player's allied party now, or {@code null} when it can */
	private String alliedRefusal(ColdBot bot, Player owner)
	{
		if (_joining.contains(bot.getId()) || _handoff.isPartied(bot.getId()) || bot.isHotLock() || holdsCursed(bot) || isOlympiadHeld(bot.getId()))
		{
			return "busy";
		}
		final String activity = bot.getActivity();
		if (ColdLife.DEAD.equals(activity) || ColdLife.CLASS_MASTER.equals(activity) || ColdLife.RAIDING.equals(activity) || ColdLife.SIEGING.equals(activity) || ColdLife.FESTIVAL.equals(activity) || ColdLife.CLAN_QUEST.equals(activity))
		{
			return "busy";
		}
		final ColdLife.Context life = _handoff.life();
		if ((life != null) && ColdLife.staysCold(bot, life))
		{
			return "stays cold";
		}
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		if ((live != null) && live.isInParty())
		{
			return "in a party";
		}
		if (Math.abs(((live != null) ? live.getLevel() : bot.getLevel()) - owner.getLevel()) > PARTY_LEVEL_GAP)
		{
			return "level";
		}
		return resents(bot, owner) ? "resents" : null;
	}

	/** Checks every second until the bot's character is in the world, then puts it into the allied party (game thread). */
	private void waitLiveThenJoinAllied(Player owner, ColdBot bot, PhantomPartyManager.AlliedGroup group, long giveUpAt)
	{
		ThreadPool.schedule(() ->
		{
			final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
			if ((live == null) || !_handoff.isHot(bot.getId()) || (World.getInstance().findObject(live.getObjectId()) == null))
			{
				if ((LivingClock.now() < giveUpAt) && PhantomPartyManager.getInstance().alliedOpen(owner, group))
				{
					waitLiveThenJoinAllied(owner, bot, group, giveUpAt);
					return;
				}
				_joining.remove(bot.getId());
				return;
			}
			try
			{
				joinAllied(owner, bot, live, group);
			}
			finally
			{
				_joining.remove(bot.getId());
			}
		}, 1000);
	}

	private void joinAllied(Player owner, ColdBot bot, Player live, PhantomPartyManager.AlliedGroup group)
	{
		if (!owner.isOnline() || live.isInParty() || !PhantomPartyManager.getInstance().alliedOpen(owner, group))
		{
			return;
		}
		final ColdLife.Context life = _handoff.life();
		final LivingPartyTravel travel = new LivingPartyTravel((life == null) ? null : life.catalog(), (life == null) ? 120.0 : life.travel().moveSpeed(), (life == null) ? 0 : life.travel().freeTeleportLevel());
		_handoff.setPartied(bot, true);
		synchronized (live) // the bot party sync adopts under this lock too: it cannot slip in between the two
		{
			PhantomPartyManager.getInstance().leaveLivingBotParty(live);
			PhantomManager.getInstance().adoptLivingForParty(live);
		}
		if (!PhantomPartyManager.getInstance().joinAlliedLiving(owner, live, group, lastSeen -> _handoff.setPartied(bot, false), travel))
		{
			return; // released at once: back on its own
		}
		bot.getDecisions().add(LivingClock.now(), null, "Joined " + owner.getName() + "'s command channel in allied party " + group.number());
		if (live.calculateDistance2D(owner) > LivingPartyTravel.ARRIVE_RANGE)
		{
			travel.start(live, owner);
		}
	}

	/** @return whether the bot resents this real player enough to refuse a party or a clan with them (FPC-414) */
	private static boolean resents(ColdBot bot, Player player)
	{
		return isHuman(player) && RelationRules.refuses(bot.getRelationships().memory(player.getObjectId(), System.currentTimeMillis()), RelationRules.settings());
	}

	/** A whisper from the bot to the player, by name (the bot needs no live character). */
	private static void whisper(Player player, String botName, String text)
	{
		if ((player != null) && player.isOnline())
		{
			player.sendPacket(new CreatureSay(null, ChatType.WHISPER, botName, text));
		}
	}

	/** The bot answers through the brain without the player's line echoed (an invite is not something they typed). */
	private void handleWhisperQuietly(Player sender, ColdBot bot, String text)
	{
		final Player live = PhantomManager.getInstance().livingPopulationPhantoms().get(bot.getId());
		final int level = (live != null) ? live.getLevel() : bot.getLevel();
		final PlayerClass playerClass = PlayerClass.getPlayerClass((live != null) ? live.getPlayerClass().getId() : bot.getClassId());
		final String location = (live != null) ? FakePlayerChatManager.nearestLocation(live) : FakePlayerChatManager.nearestLocation(bot.getX(), bot.getY());
		FakePlayerChatManager.getInstance().handleLivingWhisper(sender, bot.getName(), level, displayName(playerClass), displayName(bot.getRace()), location, LivingChat.activity(bot.getActivity(), ground(bot.getZone()), bot.getTown()), text);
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
		if ((ColdSeedPlan.titleOf(bot.getName()) != null) || ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName()))
		{
			return false;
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
			final String fresh = ColdSeedPlan.newName(_random, candidate -> nameTaken(candidate, names) || candidate.equalsIgnoreCase(name));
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
			ColdLife.setGear(bot, PhantomManager.getInstance().livingGearOf(player), life.gear());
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
			_gearOrders.clearWish(id);
			final GearOrders.Order gone = _gearOrders.remove(id);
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
		if (value == null)
		{
			return "";
		}
		final String raw = (value instanceof Enum<?> e) ? e.name() : value.toString().replaceAll("([a-z])([A-Z])", "$1_$2");
		final StringBuilder out = new StringBuilder();
		for (String word : raw.toLowerCase().split("_"))
		{
			if (!word.isEmpty())
			{
				out.append(out.isEmpty() ? "" : " ").append(Character.toUpperCase(word.charAt(0))).append(word.substring(1));
			}
		}
		return out.toString();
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
