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

import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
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
import java.util.function.IntToLongFunction;
import java.util.stream.Collectors;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.managers.PhantomPartyManager;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.RatesConfig;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.data.xml.PlayerTemplateData;
import org.l2jmobius.gameserver.data.xml.SkillTreeData;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.managers.FakePlayerBehaviorManager;
import org.l2jmobius.gameserver.managers.FakePlayerChatManager;
import org.l2jmobius.gameserver.managers.FakePlayerStoreFactory;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.network.enums.ChatType;
import org.l2jmobius.gameserver.network.serverpackets.CreatureSay;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.modules.Json;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.holders.npc.FakePlayerStoreItem;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.holders.npc.DropGroupHolder;
import org.l2jmobius.gameserver.model.actor.holders.npc.DropHolder;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate;
import org.l2jmobius.gameserver.model.item.EtcItem;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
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

	private LivingPopulationConfig _config = LivingPopulationConfig.defaults();
	private TravelConfig _travelConfig = TravelConfig.defaults();
	private volatile ZoneCatalog _catalog = ZoneCatalog.empty();
	private volatile ZoneCombat _combat = ZoneCombat.off(); // zone-based kill and death rates, or off for the flat ones
	private volatile ZoneCombat.Params _combatParams = new ZoneCombat.Params(false, 12.0, 0.5, 0.5, 24.0, 0.25, 4.0, 10);
	private static final double MIN_RESPAWN_RATE = 0.3; // kills per minute a bot always manages, whatever the zone's respawns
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
	private volatile Map<Long, List<ColdBot>> _partyMembers = Map.of(); // real parties of living bots, rebuilt each tick
	private volatile Map<String, Map<Long, Integer>> _clansByZone = Map.of(); // zone -> clan id -> clan members hunting it, rebuilt each party tick
	private long _nextParty; // the next real party id (resolver thread)
	private static final long PARTY_WINDOW_MS = 4L * 3_600_000L; // a bot keeps its roll (party or alone, who is in it) for this long in a zone
	private static final long MOVE_TICK_MS = 500L; // how often live bots that walk are moved on between the handoff scans (FPC-348)
	private volatile boolean _zoneRest = true; // zone combat: sitting to refill HP and MP lowers kills (potions cover some HP)
	private volatile boolean _zoneEvasion = true; // zone combat: monsters miss a bot with evasion
	private volatile boolean _rotationTtk = true; // zone combat: time to kill from the sim rotations (real seconds)
	private volatile double _blessedShare; // share of mages that fire blessed spiritshots (until buying decides it per bot)
	private volatile double[] _buffShares = new double[4]; // buffed leveling: share of the full buffer party, per role
	private volatile boolean _combatRates = true; // kill and death rates from the zone model
	private volatile boolean _expGap = true; // no hunting experience when outleveled for the zone, like the server
	private volatile String _combatFile = "modules/living-population/data/zone_combat.tsv";
	private volatile long[] _kitPrices; // gear kit price by grade, from the item data (see kitPrices)
	private final Map<String, DropYield.Yield> _zoneYields = new ConcurrentHashMap<>(); // zone|level|spoiler|gear -> per kill
	private final Map<String, Map<Integer, Double>> _zoneItems = new ConcurrentHashMap<>(); // zone|level|spoiler -> sellable items per kill
	private final TownStock _townStock = new TownStock(); // the items each town holds (what cold bots hunted and sold there)
	private final TownStockDao _townStockDao = new TownStockDao();
	private static final Set<Integer> SHOT_ITEMS = Set.of(1463, 1464, 3948, 3949); // a Merchant's shots stay on sale until they sell
	private volatile MerchantConfig _merchant; // null = Merchants do not craft
	private volatile Crafters.Weights _crafterWeights = Crafters.Weights.defaults(); // CrafterTrades: how the Artisan line bots share out shots and gear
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
	private volatile Thread _resolverThread; // the executor's one thread
	private Map<String, Integer> _tickOccupancy; // the bots in each zone this resolve tick (resolver thread)
	private volatile int _targetLevel = 0;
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

	/** @param params real parties between living bots (phase 5): who groups, for how long, and when they split */
	public void setRealParties(BotParties.Params params)
	{
		_realParties = (params == null) ? BotParties.Params.defaults() : params;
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
				(bot == null) ? "" : LivingChat.activity(bot.getActivity(), bot.getZone(), bot.getTown()),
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
		if ((item == null) || !item.isTradeable() || (item.getReferencePrice() <= 0))
		{
			return false;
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
		final boolean free = (_storage != null) && _townStockShops && ColdLife.isHunting(bot.getActivity()) && (bot.getParty() == 0L) && (bot.getSavingGap() <= 0L) && (tradeOf(bot) == null);
		if (!free)
		{
			_wanted.release(bot.getId());
			return;
		}
		final WantedList.Entry before = _wanted.chasing(bot.getId());
		final boolean spoiler = LivingSupplies.isSpoiler(bot.getClassId());
		final double killsPerHour = Math.max(0.3, bot.getKillRate()) * 60.0;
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
		}, now);
		if ((entry != null) && (entry != before))
		{
			final ColdBot crafter = botById(entry.wantedBy());
			final ItemTemplate item = ItemData.getInstance().getTemplate(entry.itemId());
			events.add(new DecisionLog.Event(null, "Took up a want posted in " + entry.town() + ": " + DecisionLog.num(entry.remaining()) + " " + ((item == null) ? ("item " + entry.itemId()) : item.getName()) + " for " + ((crafter == null) ? "a crafter" : crafter.getName()) + " (" + entry.chasers().size() + " of " + entry.needed() + " hunters on it)"));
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
			return Math.max(0, slots - ColdLife.gearOf(bot).size() - SUPPLY_SLOTS - Math.max(0, kinds - 1));
		}

		@Override
		public int warehouseLimit(ColdBot bot)
		{
			return Math.max(0, dwarf(bot) ? PlayerConfig.WAREHOUSE_SLOTS_DWARF : PlayerConfig.WAREHOUSE_SLOTS_NO_DWARF);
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
		 * Only the NPC vendor takes no grade gear, no grade shots and arrows once the bot has outgrown them (level 20, D
		 * grade), and items players cannot trade.
		 */
		@Override
		public BotItems.Market market(ColdBot bot, String town)
		{
			if ((town == null) || !_townStockShops)
			{
				return null;
			}
			final boolean outgrown = bot.getLevel() >= 20;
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
					if (item.getCrystalType() != CrystalType.NONE)
					{
						return false;
					}
					if ((item instanceof EtcItem etc) && ((etc.getItemType() == EtcItemType.SHOT) || (etc.getItemType() == EtcItemType.ARROW)))
					{
						return outgrown;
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
	private boolean _raidBossesLoaded;
	private volatile boolean _clansOn; // real clans for the bots (LivingClans)
	private volatile LivingClans _clans;

	/** @param on whether the bots found and join real clans */
	public void setClans(boolean on)
	{
		_clansOn = on;
	}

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
		final Map<Integer, String> zoneOf = new HashMap<>();
		for (ZoneCatalog.Zone zone : _catalog.zones())
		{
			for (ZoneCatalog.Monster monster : zone.monsters())
			{
				zoneOf.putIfAbsent(monster.npcId(), zone.name());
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
		if (!config.enabled())
		{
			return;
		}

		if (!_started.compareAndSet(false, true))
		{
			return;
		}

		// Establish the new handoff generation before reading or repairing rows. Old async cooldown/activation callbacks
		// may still be finishing after a same-JVM stop; from this point on they must not write their stale ColdBot copies
		// over rows this start is about to load.
		_handoff.beginRun();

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
		_townStock.clear(); // a restart of the module reloads the saved stock instead of adding it twice
		_lastStockSweep = LivingClock.now(); // downtime does not clear stock
		if (_townStockShops)
		{
			_stockSaving = _townStockDao.load(_townStock);
			_dao.setTownStock(_stockSaving ? _townStock : null); // a bot's trader sale is saved with its row
			_handoff.setTownStock(_townStock);
			FakePlayerStoreFactory.setSupply(new TownShops(_townStock, () -> (_catalog == null) ? List.of() : _catalog.towns(), (id, adena) -> payOwner(id, adena, EconomyLedger.Flow.STORE_SALES, null), this::shotFloor, this::storePrice));
		}
		else
		{
			_stockSaving = false; // off: the saved stock is left untouched in its table for when it is turned back on
			_dao.setTownStock(null);
			_handoff.setTownStock(null);
			FakePlayerStoreFactory.setSupply(null);
		}
		loadShotDemand();
		loadLedger();
		loadGearOrders();
		loadRequests();
		_raids = (_raidConfig == null) ? null : new RaidDirector(_random, _raidConfig);
		_raidBossesLoaded = false;
		loadRaidTimers();
		loadRaidStats();
		_dao.ensureColumns(); // add columns a newer module version needs to an older table (no manual migration)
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

		// Phase 3: the hot/cold handoff runs on the same single thread as the resolver, so cold-row decisions never race
		// each other; only the actual character spawn/despawn is dispatched to the game thread from inside the handoff.
		if (config.handoffEnabled())
		{
			_handoff.configure(config.handoffParams(), config.gearTierLevelStep());
			_executor.scheduleWithFixedDelay(this::safeHandoffTick, config.handoffIntervalMs(), config.handoffIntervalMs(), TimeUnit.MILLISECONDS);
			// Live bots walking keep going from one waypoint to the next between the scans (FPC-348).
			_executor.scheduleWithFixedDelay(this::safeMoveTick, MOVE_TICK_MS, MOVE_TICK_MS, TimeUnit.MILLISECONDS);
			LOGGER.info("LivingPopulation: hot/cold handoff enabled (activation " + (int) config.handoffActivationRadius() + "u, cool grace " + (config.handoffCooldownGraceMs() / 1000L) + "s, max hot " + config.effectiveMaxHotBots() + ").");
		}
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
		DecisionLog.setSink(null); // nothing writes the export once the resolver is stopped
		_export = null;
		_handoff.shutdown();
		_handoff.setLife(null);
		_handoff.setTownStock(null);
		FakePlayerStoreFactory.setSupply(null);
		if (_stockSaving && _townStock.dirty())
		{
			_townStockDao.save(_townStock);
		}
		saveShotDemand();
		saveLedger();
		saveGearOrders();
		saveRequests();
		saveRaidTimers();
		saveRaidStats();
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
		_clans = null;
		_handoff.setClans(null);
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
		// Grow toward the target in waves, like new players arriving: at least BirthBatch bots now (more for a large
		// population, so all arrive within about three hours), the next wave after BirthIntervalMinutes. Every bot starts
		// at level 1, so the waves spread the population's levels out over time.
		// New bots take the starting classes the population has least of and a random name no character uses.
		final int wanted = Math.max(0, _populationTarget);
		final int missing = wanted - _bots.size();
		final boolean needMerchant = (_merchant != null) && (wanted > 0) && _bots.stream().noneMatch(present -> ShotCrafting.MERCHANT.equalsIgnoreCase(present.getName()));
		final boolean needOwner = (wanted > 0) && _bots.stream().noneMatch(present -> ColdSeedPlan.OWNER.equalsIgnoreCase(present.getName()));
		final boolean needFriend = (wanted > 0) && _bots.stream().noneMatch(present -> ColdSeedPlan.FRIEND.equalsIgnoreCase(present.getName()));
		final boolean needZion = (wanted > 0) && _bots.stream().noneMatch(present -> ColdSeedPlan.ZION.equalsIgnoreCase(present.getName()));
		if ((missing <= 0) && !needMerchant && !needOwner && !needFriend && !needZion)
		{
			return;
		}
		final int needed = (missing <= 0) ? 0 : LivingPopulationConfig.birthWave(_config.birthBatch(), _config.birthIntervalMs(), wanted, missing);
		_nextBirthAt = now + _config.birthIntervalMs();
		final Set<String> existing = new HashSet<>();
		final Map<Integer, Integer> classes = new HashMap<>();
		for (ColdBot present : _bots)
		{
			existing.add(present.getName().toLowerCase());
			classes.merge(startingClassOf(present.getClassId()), 1, Integer::sum);
		}
		final List<ColdSeedPlan.SeedSpec> specs = new ArrayList<>(ColdSeedPlan.plan(needed, classes, _random, name -> nameTaken(name, existing)));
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
					table[level] = loss.getPercentLost(level);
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
		final ColdLife.Context life = travel ? new ColdLife.Context(_catalog, _travelConfig.supplyParams(_config), _travelConfig.travelParams(), priceBook, occupancy, _random, _travelConfig.riskParams(), expToNextLevel, _travelConfig.classQuestParams(), _travelConfig.skillTraining() ? this::skillTree : null, _gear, combat.enabled() ? combat : null, (_merchant == null) ? null : new MerchantWorkshop(_merchant, combat.enabled() ? combat.tierStep() : _config.gearTierLevelStep()), _storage, (_questBook == null) ? null : new ColdLife.Quests(_questBook, _questMax, _questBonus)) : null;
		_handoff.setLife(life); // hot bots make the same decisions, acted out by their live characters
		if ((_raids != null) && (life != null) && (_gear != null) && combat.enabled())
		{
			ensureRaidBosses();
			_raids.tick(now, _bots, life, new RaidHost(combat));
			for (String alert : _raids.stats().takeAlerts())
			{
				LOGGER.warning("LivingPopulation: raid outlier: " + alert);
			}
		}

		final LivingClans clans = _clans;
		if (clans != null)
		{
			clans.tick(now, _bots, new ClanHost(life));
		}

		if (travel && combat.enabled())
		{
			partyTick(now);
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
		final int batch = Math.max(1, _config.resolveBatch());
		int resolved = 0;
		int examined = 0;
		int index = (size == 0) ? 0 : (_resolveCursor % size);
		while ((examined < size) && (resolved < batch))
		{
			final ColdBot bot = _bots.get(index);
			index = (index + 1) % size;
			examined++;
			if (bot.isHotLock() || (bot.getNextResolveAt() > now))
			{
				continue;
			}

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
				final ColdEconomy.State after = ColdEconomy.accrue(before, progress.level(), huntedMs, botEconomy, (yield == null) ? -1.0 : (yield.adena() * lootScale), events);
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
				// An archer fires an arrow an attack, about as many as the shots a kill takes.
				ColdLife.useArrows(bot, botKillsPerMinute * (huntedMs / 60_000.0), shotsEach);
				bot.setAdena(after.adena());
				bot.setSoulshots(after.soulshots());
				bot.setRewardClaimed(after.rewardClaimed());
				assignWanted(bot, bot.getLevel(), now, events);
				ColdLife.advance(bot, now, elapsed, life, events);
			}
			else if (economy)
			{
				final ColdEconomy.State before = new ColdEconomy.State(bot.getAdena(), bot.getSoulshots(), bot.getPotions(), bot.getGearTier(), bot.isRewardClaimed(), bot.getGoal());
				final ColdEconomy.State after = ColdEconomy.resolve(before, progress.level(), elapsed, economyParams, events);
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
			bot.setUpdatedAt(now);
			_dao.update(bot);
			resolved++;
		}
		_resolveCursor = index; // resume here next tick so the budget rotates across the whole population
	}

	/** The zone's respawns cap what a bot (or a party) kills; the same cap as for a bot alone. */
	private double capToZone(ZoneCombat combat, ColdBot bot, double rate, Map<String, Integer> occupancy)
	{
		if (_respawnLimit && (occupancy != null))
		{
			return Math.min(rate, Math.max(MIN_RESPAWN_RATE, combat.respawnCap(bot.getZone(), occupancy.getOrDefault(bot.getZone(), 1), _respawnShare)));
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
				final boolean free = !bot.isHotLock() && ColdLife.isHunting(bot.getActivity()) && !_handoff.isPartied(bot.getId()) && !_handoff.isHot(bot.getId());
				// A hot member's party stays as it is; other bots join it only while it is cold (they would have to go hot with it).
				final boolean open = (bot.getParty() == 0L) || parties.getOrDefault(bot.getParty(), List.of()).stream().noneMatch(m -> m.isHotLock() || _handoff.isHot(m.getId()));
				if (open)
				{
					candidates.add(new BotParties.Member(bot.getId(), bot.getLevel(), ColdLife.isHunting(bot.getActivity()) ? bot.getZone() : null, bot.getParty(), ZoneCombat.isHealer(bot.getClassId()), bot.wantsParty(), free, bot.getClanId()));
					byId.put(bot.getId(), bot);
				}
			}
			for (BotParties.Join join : BotParties.form(candidates, () -> _nextParty++, params))
			{
				final ColdBot bot = byId.get(join.id());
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
			rate = Math.min(rate, Math.max(MIN_RESPAWN_RATE, combat.respawnCap(bot.getZone(), occupancy.getOrDefault(bot.getZone(), 1), _respawnShare)));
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
					drops.add(new DropYield.Drop(drop.getItemId(), group.getChance(), drop.getChance(), drop.getMin(), drop.getMax()));
				}
			}
		}
		if (template.getDropList() != null)
		{
			for (DropHolder drop : template.getDropList())
			{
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
			set = gear.kit(bot.getClassId(), grade);
			if (set.isEmpty())
			{
				return; // the item data is not ready yet: try again next time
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

	private void safeMoveTick()
	{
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

	private void safeSnapshotTick()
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
			final Path path = Path.of(_config.snapshotFile());
			if (path.getParent() != null)
			{
				Files.createDirectories(path.getParent());
			}
			Files.write(path, json.getBytes(StandardCharsets.UTF_8));
			sweepTownStock();
			overflowTownStock();
			checkRequests();
			expireGearOrders();
			syncShopkeepers();
			saveTownStock();
			saveMarket();
			saveShotDemand();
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
		for (NpcTemplate template : NpcData.getInstance().getTemplates(t -> t.isType("RaidBoss") && (t.getLevel() >= config.minLevel()) && (t.getLevel() <= config.maxLevel()) && !config.excluded().contains(t.getId()) && !RaidDirector.QUEST_BOSSES.contains(t.getId())))
		{
			final org.l2jmobius.gameserver.model.spawns.Spawn spawn = spawns.get(template.getId());
			if (spawn == null)
			{
				continue;
			}
			final List<RaidLoot.Group> groups = new ArrayList<>();
			if (template.getDropGroups() != null)
			{
				for (DropGroupHolder group : template.getDropGroups())
				{
					final List<RaidLoot.Entry> entries = new ArrayList<>();
					for (DropHolder drop : group.getDropList())
					{
						entries.add(new RaidLoot.Entry(drop.getItemId(), drop.getChance(), drop.getMin(), drop.getMax()));
					}
					groups.add(new RaidLoot.Group(group.getChance(), entries));
				}
			}
			if (template.getDropList() != null)
			{
				for (DropHolder drop : template.getDropList())
				{
					groups.add(new RaidLoot.Group(drop.getChance(), List.of(new RaidLoot.Entry(drop.getItemId(), 100.0, drop.getMin(), drop.getMax()))));
				}
			}
			final long minMs = spawn.getRespawnMinDelay();
			final long maxMs = spawn.getRespawnMaxDelay();
			bosses.add(new RaidDirector.BossInfo(template.getId(), template.getName(), template.getLevel(), template.getBaseHpMax(), template.getBasePDef(), template.getBaseMDef(), template.getBasePAtk(), template.getBaseMAtk(), template.getBasePAtkSpd(), new ZoneCatalog.Point(spawn.getX(), spawn.getY(), spawn.getZ()), (minMs + maxMs) / 2, Math.max(0L, (maxMs - minMs) / 2), groups, template.getExp(), template.getSP(), raidStrikes(template, config.planner().skillSeconds())));
		}
		_raids.setBosses(bosses);
		LOGGER.info("LivingPopulation: " + bosses.size() + " raid bosses of level " + config.minLevel() + " to " + config.maxLevel() + " are open to cold raid parties.");
	}

	/**
	 * What hits the party besides the boss's plain attacks: its minions' hits and its damage skills, in attack power (see {@link RaidPlanner.Strike}).
	 * A minion group counts every minion at its own P.Atk and attack speed; a skill is used once every {@code skillSeconds} (or its reuse, if longer);
	 * a physical skill adds its power to the boss's P.Atk and a magic one is turned to the same scale with the magic damage formula (91 x sqrt(M.Atk) x power against 70 x P.Atk).
	 * The minions are taken to be held by the tank and killed first (their HP is part of the work); their own skills are not modeled.
	 */
	private static List<RaidPlanner.Strike> raidStrikes(NpcTemplate template, double skillSeconds)
	{
		final List<RaidPlanner.Strike> strikes = new ArrayList<>();
		for (org.l2jmobius.gameserver.model.actor.holders.npc.MinionHolder minion : template.getParameters().getMinionList("Privates"))
		{
			final NpcTemplate minionTemplate = NpcData.getInstance().getTemplate(minion.getId());
			if ((minionTemplate != null) && (minion.getCount() > 0))
			{
				strikes.add(new RaidPlanner.Strike(minionTemplate.getBasePAtk(), minion.getCount() * Math.max(0.1, minionTemplate.getBasePAtkSpd() / 500.0), false, minion.getCount() * minionTemplate.getBaseHpMax()));
			}
		}
		for (org.l2jmobius.gameserver.model.skill.Skill skill : template.getSkills().values())
		{
			if (skill.isPassive() || !skill.isDamage() || (skill.getPower() <= 0.0))
			{
				continue;
			}
			final double interval = Math.max(Math.max(1.0, skillSeconds), (skill.getReuseDelay() + skill.getHitTime()) / 1000.0);
			final double power = skill.isMagic() ? ((91.0 / 70.0) * Math.sqrt(Math.max(1.0, template.getBaseMAtk())) * skill.getPower()) : (template.getBasePAtk() + skill.getPower());
			strikes.add(new RaidPlanner.Strike(power, 1.0 / interval, skill.isAOE()));
		}
		return strikes;
	}

	/** How close a player may be to a raid boss before cold parties leave it alone (game units). */
	private static final double RAID_PLAYER_RANGE = 3000.0;

	/** What the raid director needs from the manager. */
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

	private final class RaidHost implements RaidDirector.Host
	{
		private final ZoneCombat _model;

		RaidHost(ZoneCombat model)
		{
			_model = model;
		}

		@Override
		public RaidPlanner.Member member(ColdBot bot, RaidDirector.BossInfo boss, ColdLife.Context life)
		{
			if (!ColdLife.isHunting(bot.getActivity()) || (bot.getEscapes() < 1L) || ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName()))
			{
				return null; // a raid is left from hunting, with a Scroll of Escape to come home with
			}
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
			final boolean fights = (seat == 0) || (seat == 1);
			// Shots and potions last as long as the stock does at the rate the fight uses them (as in hunting: part of the fight is shot, part is not).
			final double shotRate = _model.raidShotRate(bot.getClassId(), level);
			final double shotSeconds = (!bot.isRewardClaimed() || (shotRate <= 0.0)) ? Double.POSITIVE_INFINITY : (Math.max(0L, bot.getSoulshots()) / shotRate);
			final double potionRate = (seat == 0) ? ((_travelConfig.potionsPerHour() * LivingSupplies.potionUseFactor(bot.getClassId())) / 3600.0) : 0.0; // the team's healer keeps the others up: only the tank drinks
			final double potionHps = potionRate * ZoneCombat.raidPotionHeal(level);
			final double potionSeconds = (potionRate <= 0.0) ? 0.0 : (Math.max(0L, bot.getPotions()) / potionRate);
			final double plain = fights ? _model.raidDps(zone, bot.getClassId(), level, stats, skills, 0.0, usesBlessed(bot)) : 0.0;
			final double shot = (fights && (shotSeconds > 0.0)) ? _model.raidDps(zone, bot.getClassId(), level, stats, skills, 1.0, usesBlessed(bot)) : plain;
			final RaidPlanner.Seat role = (seat == 0) ? RaidPlanner.Seat.TANK : (seat == 3) ? RaidPlanner.Seat.HEALER : (seat == 2) ? RaidPlanner.Seat.BUFFER : RaidPlanner.Seat.DAMAGE;
			return new RaidPlanner.Member(bot.getId(), role, shot, template.getBaseHpMax(level), stats.pDef() * _model.raidDefence(bot.getClassId(), level), (seat == 3) ? _model.raidHealPerSecond(bot.getClassId(), level, stats.attack()) : 0.0, (seat == 2) ? _model.raidBuff(bot.getClassId(), level) : 1.0, plain, shotSeconds, potionHps, potionSeconds);
		}

		@Override
		public boolean open(RaidDirector.BossInfo boss)
		{
			final org.l2jmobius.gameserver.model.actor.instance.RaidBoss npc = org.l2jmobius.gameserver.managers.RaidBossSpawnManager.getInstance().getBosses().get(boss.id());
			if ((npc == null) || npc.isDead() || (npc.getRaidStatus() != org.l2jmobius.gameserver.model.actor.enums.npc.RaidBossStatus.ALIVE) || npc.isInCombat())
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
			final org.l2jmobius.gameserver.model.actor.instance.RaidBoss npc = org.l2jmobius.gameserver.managers.RaidBossSpawnManager.getInstance().getBosses().get(boss.id());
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
			return died;
		}

		@Override
		public long value(int itemId)
		{
			final ItemTemplate item = ItemData.getInstance().getTemplate(itemId);
			return (item == null) ? 0L : Math.max(0L, item.getReferencePrice());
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
		public void supplies(ColdBot bot, double fightSeconds, List<DecisionLog.Event> events)
		{
			// Shots as in hunting (none before the newbie reward), recorded as demand of the shop the bot buys them in; potions at the bot's hunting rate.
			long fired = 0L;
			if (bot.isRewardClaimed())
			{
				final long wanted = Math.round(_model.raidShots(bot.getClassId(), bot.getLevel(), fightSeconds));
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
			final double expected = (ZoneCombat.seatOf(bot.getClassId()) == 0) ? ((fightSeconds / 3600.0) * _travelConfig.potionsPerHour() * LivingSupplies.potionUseFactor(bot.getClassId())) : 0.0; // only the tank drinks in a raid; the healer keeps the others up
			long drunk = (long) Math.floor(expected);
			if (_random.nextDouble() < (expected - drunk))
			{
				drunk++;
			}
			drunk = Math.min(drunk, Math.max(0L, bot.getPotions()));
			if (drunk > 0L)
			{
				bot.setPotions(bot.getPotions() - drunk);
			}
			if ((fired > 0L) || (drunk > 0L))
			{
				events.add(new DecisionLog.Event(null, "Used " + DecisionLog.num(fired) + " shots and " + DecisionLog.num(drunk) + " potions in the fight"));
			}
		}

		@Override
		public void save(ColdBot bot)
		{
			_dao.update(bot);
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

	private void startClans()
	{
		if (!_clansOn)
		{
			_clans = null; // off: the clans stay in the server, the book stays in its file
			return;
		}
		final LivingClans clans = new LivingClans(_random, _dao);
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
		_clans = clans;
		_handoff.setClans(clans);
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
					final Path file = clansFile();
					final Path temp = file.resolveSibling(file.getFileName() + ".tmp");
					Files.write(temp, book.encode().getBytes(StandardCharsets.UTF_8));
					try
					{
						Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
					}
					catch (java.nio.file.AtomicMoveNotSupportedException e)
					{
						Files.move(temp, file, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
					}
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
	 * @return whether the target is a living bot (the stock invite is skipped)
	 */
	public boolean onClanInvite(Player inviter, Player target)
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
				final boolean accept = !ShotCrafting.MERCHANT.equalsIgnoreCase(bot.getName()) && (Rnd.get(100) < LivingClans.settings().inviteAcceptPercent());
				final int clanId = inviter.getClanId(); // the clan that invited, checked again at the answer
				ThreadPool.schedule(() -> clans.answerInvite(bot, inviter, target, clanId, accept), Rnd.get(PARTY_ANSWER_MIN_MS, PARTY_ANSWER_MAX_MS));
				return true;
			}
		}
		return false;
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
	 * The second half of a population reset, once every bot is gone: the money and market counters, the town stock (its
	 * rows are deleted on the save), the shot demand, the gear orders and the players' craft requests start from nothing
	 * (an advance a player paid is refunded). Money owed to real players and the raid timers are kept. Births then refill
	 * the population.
	 */
	private void wipeMarket()
	{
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
		_gearOrders.clear();
		_wanted.clear(); // the crafters that posted these are gone
		saveLedger();
		saveShotDemand();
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
					(piece == null) ? ("item " + entry.getValue()) : piece.name()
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
		if ((clans != null) && (bot.getClanId() != 0L) && clans.isLivingClan((int) bot.getClanId()) && LivingChat.asksToJoinClan(text))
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
		final String activity = LivingChat.activity(bot.getActivity(), bot.getZone(), bot.getTown());
		sender.sendPacket(new CreatureSay(sender, ChatType.WHISPER, "->" + bot.getName(), text));
		FakePlayerChatManager.getInstance().handleLivingWhisper(sender, bot.getName(), level, displayName(playerClass), displayName(bot.getRace()), location, activity, text);
		return true;
	}

	// Party invites: a bot answers like a player clicking accept, after a moment.
	private static final int PARTY_ANSWER_MIN_MS = 1000;
	private static final int PARTY_ANSWER_MAX_MS = 2500;
	// Fighters decline a party this many levels away from the inviter; buffers and healers go anyway.
	static final int PARTY_LEVEL_GAP = 10;
	// How long the invite waits for the bot's character to come into the world before it gives up.
	private static final long PARTY_GO_LIVE_TIMEOUT_MS = 20_000L;
	private final Set<Long> _joining = ConcurrentHashMap.newKeySet();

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
		PhantomManager.getInstance().adoptLivingForParty(live);
		if (!PhantomPartyManager.getInstance().joinFromTownFake(owner, live, lastSeen -> _handoff.setPartied(bot, false), travel))
		{
			return; // released at once: back on its own
		}
		bot.getDecisions().add(LivingClock.now(), null, "Joined " + owner.getName() + "'s party");
		if (live.calculateDistance2D(owner) > LivingPartyTravel.ARRIVE_RANGE)
		{
			final LivingPartyTravel.Plan plan = travel.start(live, owner);
			final long minutes = Math.max(1L, Math.round(plan.seconds() / 60.0));
			whisper(owner, bot.getName(), plan.teleports() ? ("omw, gk to " + plan.town() + ", ~" + minutes + " min") : ("omw, ~" + minutes + " min walk"));
		}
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
		FakePlayerChatManager.getInstance().handleLivingWhisper(sender, bot.getName(), level, displayName(playerClass), displayName(bot.getRace()), location, LivingChat.activity(bot.getActivity(), bot.getZone(), bot.getTown()), text);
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
		return (bot == null) ? null : LivingChat.activity(bot.getActivity(), bot.getZone(), bot.getTown());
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
		return new Watched(bot.getName(), bot.getX(), bot.getY(), bot.getZ(), bot.getLevel(), LivingChat.activity(bot.getActivity(), bot.getZone(), bot.getTown()));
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
