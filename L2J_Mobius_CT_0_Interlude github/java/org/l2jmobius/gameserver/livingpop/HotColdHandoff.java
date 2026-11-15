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

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.data.xml.ExperienceData;
import org.l2jmobius.gameserver.data.SpawnTable;
import org.l2jmobius.gameserver.data.xml.MapRegionData;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.geoengine.pathfinding.GeoLocation;
import org.l2jmobius.gameserver.geoengine.pathfinding.PathFinding;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Town;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.managers.PhantomBuffs;
import org.l2jmobius.gameserver.managers.ZoneManager;
import org.l2jmobius.gameserver.model.item.Armor;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.sevensigns.SevenSigns;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.model.actor.enums.player.TeleportWhereType;
import org.l2jmobius.gameserver.model.item.enums.BodyPart;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.olympiad.PhantomOlympiadBridge;
import org.l2jmobius.gameserver.model.script.Quest;
import org.l2jmobius.gameserver.model.spawns.Spawn;
import org.l2jmobius.gameserver.model.zone.type.WaterZone;

/**
 * Phase 3, the hot/cold handoff. This is the orchestration seam: on a scan (driven by {@link LivingPopulationManager} on
 * its own thread) it materializes cold bots that a real player has walked up to into real, persistent characters through
 * {@link PhantomManager}, and cools them back into the cold row when the player leaves. The pure geometry/time decisions
 * live in {@link HandoffPolicy}; this class supplies the world state and the side effects.
 *
 * <p><b>Threading.</b> {@link #tick(List, long)} runs on the module's single resolver thread, so every read and write of a
 * {@link ColdBot} decision field is serialized there. The only game-thread work - creating and removing {@link Player}
 * objects, which is never safe off the game thread - is dispatched to {@link ThreadPool}. Those dispatched tasks touch a
 * bot only while it is hot-locked (the resolver skips locked bots) and never clear the lock themselves: they hand the
 * end of the transition (unlock, phase, row write) back to the resolver thread through a queue it drains before it
 * resolves or scans any bot. So only the resolver thread ever turns a locked bot cold, and it cannot race its own writes.
 * Every cross-thread field on {@link ColdBot} is {@code volatile}.
 *
 * <p><b>Duplicate, relog and teleport safety.</b> A bot can be in exactly one of three states: cold (no entry), pending
 * (spawn dispatched, in {@code _pending}), or hot (in {@code _hot}). Activation requires the bot be in none of the
 * transient sets and not hot-locked, and {@link PhantomManager} additionally refuses a second live instance of the same
 * character id, so no player, tick, or relog can double-spawn a bot. A player relog or teleport simply moves where the
 * observers are: bots the player left cool after the grace window, bots the player arrives next to activate.
 */
public class HotColdHandoff
{
	private static final Logger LOGGER = Logger.getLogger(HotColdHandoff.class.getName());

	/** After a failed materialization, do not retry the same bot for this long, so a persistent failure cannot spin. */
	private static final long SPAWN_RETRY_BACKOFF_MS = 60_000L;
	// How often the handoff looks for a character it no longer owns (see adoptOrphans). One is taken back only when two
	// looks in a row find it, so a spawn or a cooldown that is still finishing is never mistaken for one.
	private static final long ORPHAN_SWEEP_MS = 30_000L;

	// Phase 5 hot travel. A walking leg ends when the live character is this close to its target.
	private static final double ARRIVE_RANGE = 250.0;
	// Each move order covers at most this much of a long walk, so pathfinding only ever solves a short hop. A target
	// within DIRECT_WALK_RANGE is walked to in one order. When the straight heading is blocked, headings turned to either
	// side and shorter hops are tried.
	private static final double WAYPOINT_STEP = 1500.0;
	private static final double DIRECT_WALK_RANGE = 2500.0; // the engine skips pathfinding for a player's move over 3000
	private static final double[] WAYPOINT_STEPS =
	{
		WAYPOINT_STEP,
		800.0
	};
	private static final double[] WAYPOINT_TURNS =
	{
		0.0,
		Math.toRadians(30),
		Math.toRadians(-30),
		Math.toRadians(60),
		Math.toRadians(-60),
		Math.toRadians(90),
		Math.toRadians(-90)
	};
	// A route waypoint counts as reached this close, and the walk turns to the next one.
	private static final double ROUTE_POINT_RANGE = 100.0;
	// Within this of a town errand stop (grocer, gatekeeper), the stop counts as reached.
	private static final double ERRAND_RANGE = 150.0;
	// Each bot heads for its own spot this far around an errand stop, so several in town at once do not stack on one
	// point in front of the grocer, and counts it reached within ERRAND_SPOT_RANGE of it.
	private static final double ERRAND_SPREAD_MIN = 50.0;
	private static final double ERRAND_SPREAD_MAX = 110.0;
	private static final double ERRAND_SPOT_RANGE = 40.0;
	// A spot this far above the street at an errand stop is a roof or a wall top: around Talking Island's grocery some
	// points have no street layer in the geodata at all, only the roof 200 to 300 above it.
	private static final int ROOF_RISE = 120;
	// A live bot this close to an errand stop and on a roof above it is put back on the street.
	private static final double ROOF_CHECK_RANGE = 600.0;
	// A bot stands this far in front of an NPC, on the side it faces (its spawn heading): the customer side of a counter
	// (FPC-333). Each bot starts at its own one of the first FRONT_DEPTHS distances and takes the first with street under
	// it from there, so bots at one NPC stand at different depths (FPC-350); every town NPC has one (checked on the
	// shipped geodata).
	private static final int[] FRONT_DISTANCES =
	{
		80,
		100,
		120,
		140,
		160,
		60
	};
	// How many of the FRONT_DISTANCES a bot may start from (the last one, close to the NPC, is only a fallback).
	private static final int FRONT_DEPTHS = 5;
	// Each bot stands up to this far to the side of the NPC's front spot, so several at one NPC stand spread before the
	// counter instead of on one point. A side blocked by a wall is mirrored to the other side before the bot falls back to
	// the middle (FPC-350: at the Dark Elf Village grocer one side is wall, so half the bots stood on one point).
	private static final double FRONT_SIDE_SPREAD = 120.0;
	private static final double[] FRONT_SIDE_SHARES =
	{
		1.0,
		-1.0,
		0.5,
		-0.5,
		0.25,
		-0.25
	};
	// A front spot more than this above or below the NPC is not on its floor.
	private static final int FRONT_LEVEL_RANGE = 64;
	// Each bot walks a town walk up to this far beside its points (its own direction at every point), so a group of bots
	// heading for the same shop spreads over the street instead of walking in single file.
	private static final double WALK_SPREAD = 80.0;
	// A town walk ends at a walk point with a clear straight way to the bot's spot within this range (FPC-333).
	private static final double CLEAR_WAY_RANGE = 1500.0;
	// A bot without a town walk yet (still far from the town's walks) plans one again this often.
	private static final long TOWN_WALK_REPLAN_MS = 5_000L;
	// The way from a walk's last point to the spot may be at most this many times the straight line (plus 100).
	private static final double CLEAR_WAY_DETOUR = 1.5;
	// At each NPC in town a live bot stands a random 5 to 40 seconds before it moves on, so a group that arrived together
	// leaves one by one instead of all at once.
	private static final int DWELL_MIN_MS = 5_000;
	private static final int DWELL_MAX_MS = 40_000;
	// A live bot that comes into town looks around for a random 0 to this many milliseconds before its first errand, so a
	// group that arrives together sets off one by one (the order of its stops is its own, see TownErrands).
	private static final int ERRAND_START_MAX_MS = 15_000;
	// The errand step of a bot that has done its errands in town (it waits by the gatekeeper).
	private static final int ERRANDS_DONE = Integer.MAX_VALUE;
	// On some town walks a bot stops for a few seconds at one of the walk points, as a player looking around.
	private static final int WALK_PAUSE_PERCENT = 30;
	private static final int WALK_PAUSE_MIN_MS = 2_000;
	private static final int WALK_PAUSE_MAX_MS = 6_000;
	// A bot with this long still to wait in town (AFK, or no way on it can afford yet) does not stand at the gatekeeper:
	// it strolls between places within LOITER_RANGE of it, stays a random 20 to 60 seconds at each (sitting down at some),
	// and walks back to the gatekeeper LOITER_RETURN_MS before its wait is over.
	private static final long LOITER_START_MS = 60_000L;
	private static final long LOITER_RETURN_MS = 40_000L;
	private static final double LOITER_RANGE = 1200.0;
	private static final int LOITER_STAY_MIN_MS = 20_000;
	private static final int LOITER_STAY_MAX_MS = 60_000;
	private static final int LOITER_SIT_PERCENT = 30;
	// An AFK bot (a break or its off-hours, FPC-389) hangs out only on the town's street points, never at an NPC's front
	// spot (in some towns, Dwarven Village among them, those are in a doorway), within AFK_LOITER_RANGE of the gatekeeper and
	// at least AFK_SPACING from where another live bot hangs out; it sits 5 to 15 minutes at each, then strolls on.
	private static final double AFK_LOITER_RANGE = 2000.0;
	private static final double AFK_SPACING = 150.0;
	private static final int AFK_STAY_MIN_MS = 5 * 60_000;
	private static final int AFK_STAY_MAX_MS = 15 * 60_000;
	// Spawn headings of the town NPCs, by the stop point (the NPC's spawn position); -1 when none is known.
	private static final Map<Point, Integer> STOP_HEADINGS = new ConcurrentHashMap<>();
	// A bot going hot appears this far from the shared point it stood on cold, and one standing within
	// SPAWN_STOP_RANGE of a shop or gatekeeper appears around the town's arrival point instead (FPC-292, FPC-293).
	private static final double SPAWN_SPREAD_MIN = 80.0;
	private static final double SPAWN_SPREAD_MAX = 320.0;
	private static final double SPAWN_STOP_RANGE = 300.0;
	// A hunting bot that just went hot hunts on for a random 30 to 120 seconds before it may decide on a trip (FPC-312).
	private static final int PLAN_GRACE_MIN_MS = 30_000;
	private static final int PLAN_GRACE_MAX_MS = 120_000;
	// How long past its estimated errand time a live bot may still be walking to the shops before it moves on anyway.
	private static final long ERRAND_OVERTIME_MS = 180_000L;
	/** A lord that has not rented its wyvern by then walks on (the manager is far, or it is stuck); nothing was paid. */
	private static final long WYVERN_ERRAND_MS = 300_000L;
	/** A flight that has not landed by then is ended where it is (a wyvern's feed lasts about 8 minutes). */
	private static final long WYVERN_FLIGHT_MS = 180_000L;
	/** How long past the flight's limit a cool waits for a lord to land before it cools it in the air (the server's own logout handling of a flyer, Player.deleteMe, then applies). */
	private static final long WYVERN_LAND_GRACE_MS = 60_000L;
	/** How near the Wyvern Manager it stands to rent. */
	private static final double WYVERN_TALK_RANGE = 300.0;
	// A walk that gains no ground for this long is stuck on terrain: the character is placed at its next waypoint.
	private static final long STUCK_MS = 30_000L;
	// A bot attacked on the road fights back, but returns to its route after this long even if something keeps aggroing it.
	private static final long FIGHT_LIMIT_MS = 90_000L;
	// A dead live bot lies this long before it stands up in a town, like a player pressing "to village".
	private static final long REVIVE_DELAY_MS = 15_000L;
	// A live bot looks through its bag for better pieces it picked up this often, out of a fight (not only when it cools).
	private static final long WEAR_CHECK_MS = 60_000L;
	// The server's "to village" point is used when a town with shops is this close to it; otherwise the bot wakes at that town.
	private static final double REVIVE_TOWN_RANGE = 5000.0;
	// A leg that starts this far from the character begins with a teleport (a gatekeeper), not a walk.
	private static final double TELEPORT_START_RANGE = 3000.0;
	// A player further above or below than this (one world region's height) is on another floor or level and cannot see
	// the bot, however close it is on the map.
	private static final int OBSERVER_Z_RANGE = World.Z_REGION_SIZE;

	/** The bots whose row handed its B-grade crystals to the live character at heat-up: the capture reads the live count back for them, whatever happened to the lord's castle since. Reset at every heat-up. */
	private final Set<Long> _crystalsGiven = ConcurrentHashMap.newKeySet();

	private static class HotEntry
	{
		private final ColdBot _bot; // the cold row this hot character belongs to (for shutdown capture)
		private volatile Player _player; // null while the spawn is still in flight
		private volatile long _lastNearAt;
		// Hot travel state, touched only by the life step on the game thread (under the bot's monitor).
		private String _applied; // the activity the live character was last put into (null until the first life step)
		private int _errandStep; // in town: the stop of _errands it heads for (ERRANDS_DONE when it has done them)
		private boolean _guideDone; // in town: the Newbie Guide came first and is done (or not due) this visit
		private long _guideFrom; // when it set off to the guide (0 for not yet): that walk is added to the town timer
		private double _bestDistance = Double.MAX_VALUE; // closest it has come to the current walk target
		private long _progressAt; // when it last gained ground
		private long _fightingSince; // when it started fighting back on the road (0 = not fighting)
		private int _wyvern; // a castle lord's wyvern trip: 0 none, 1 riding its strider to the Wyvern Manager, 2 flying
		private long _wyvernSince; // when that stage began
		private long _deadSince; // when the live character died (0 = alive)
		private long _wearCheckAt; // when it next looks through its bag for better pieces to put on
		private long _planAfter; // a hunting bot that just went hot keeps hunting until then before it plans a trip (FPC-312)
		// The planned route of the current walk (FPC-278): its waypoints, the next one, and what it leads to.
		private List<Point> _route;
		private int _routeIndex;
		private Point _routeTarget;
		private boolean _routeFailed; // no route could be planned from here: the straight walk is used until it moves on
		private boolean _replanned; // stuck once on this route and planned again; stuck again places it at its next waypoint
		// The town walk being followed (FPC-333): street points to its spot at an NPC, the next one, and the spot.
		private List<Point> _townWalk;
		private int _townWalkIndex;
		private Point _townWalkTarget;
		private long _townWalkPlannedAt;
		private int _townWalkPause; // the walk point it stops at for a moment (-1 = none on this walk)
		private long _townWalkPauseUntil;
		// This town visit (FPC-334): its own seed for the spots it stands at, the NPCs it visits in order (FPC-349) and when
		// it sets off to the first, how long it stands at the NPC it is at, and where it strolls while it waits.
		private long _visitSeed;
		private List<Point> _errands = List.of();
		private long _errandsAfter;
		private long _dwellUntil;
		// A class master visit that ran out of time before the bot reached the master: where it stands for its class change (FPC-387).
		private Point _masterSpot;
		private Point _loiterSpot;
		private long _loiterSince;
		private long _loiterUntil;
		private boolean _loiterSat;
		// Leaving town by gatekeeper: the town whose gatekeeper it walks to before it teleports, and since when.
		private String _gatekeeperTown;
		private long _gatekeeperSince;
		// Stuck watchdog, touched only by the resolver thread's tick: the last time anything changed, and what it was.
		private long _watchSince;
		private int _watchX;
		private int _watchY;
		private long _watchExp;
		private String _watchActivity;
		private boolean _watchLogged;
		private double _watchTargetHp;

		private HotEntry(ColdBot bot)
		{
			_bot = bot;
		}
	}

	private final ColdBotDao _dao;
	/** Ends a fishing trip on the row (the module's paper trip); set by the module. */
	private volatile BiConsumer<ColdBot, Long> _fishDone;
	/** How near a hot fishing bot has to stand to a fishing spot to cast there. */
	private static final int FISH_SPOT_RANGE = 300;
	/** How long a hot bot may take to walk to its fishing spot before the trip is given up. */
	private static final long FISH_WALK_LIMIT_MS = 600_000L;
	private final ConcurrentHashMap<Long, HotEntry> _hot = new ConcurrentHashMap<>();
	// Bots serving in a player's party: they stay live however far from players, and the party drives them (no life step).
	private final Set<Long> _partied = ConcurrentHashMap.newKeySet();
	// Bots a GM kept live with ".livingpop hot": they stay hot however far from players until ".livingpop cold".
	private final Set<Long> _pinned = ConcurrentHashMap.newKeySet();
	private volatile long _stuckMs; // the stuck watchdog's threshold; 0 = off
	private volatile boolean _freeBuffSuite; // the optional free buff suite (FreeBuffSuite); off: no free buffs
	private volatile boolean _carryHpMp; // cold sim 4.0: HP and MP carry across hot and cold (the 4.0 fight loop tracks them; 2.0 does not)
	private volatile List<String[]> _stuck = List.of(); // the bots the watchdog holds stuck now, for the GM panel
	private volatile Map<Long, List<ColdBot>> _parties = Map.of(); // real parties of living bots, from the party pass
	private final Set<Long> _pending = ConcurrentHashMap.newKeySet();
	/** Where a bot joining a party of living bots appears (beside a live member), by bot id; read once by the spawn. */
	private final ConcurrentHashMap<Long, Point> _joinAt = new ConcurrentHashMap<>();
	/** Bots the party pass called into a party of living bots, by bot id, with when: only these wait for a calm member and appear beside it. */
	private final ConcurrentHashMap<Long, Long> _pulled = new ConcurrentHashMap<>();
	/** The longest a called bot waits for a calm live member before it goes hot at its cold spot. */
	private static final long PULL_WAIT_MS = 60_000L;
	// Autopilot (testing tool): real players' own characters run by the hot life step. Their rows are in memory only
	// (negative ids), never in the population list, so nothing cools, saves, adopts or deletes them.
	private final Set<Long> _pilots = ConcurrentHashMap.newKeySet();
	private volatile java.util.function.LongFunction<ColdBot> _botLookup; // set by the manager: a row by id
	// Transitions back to cold finished by the game thread, handed to the resolver thread to apply. The resolver is the
	// only thread that changes a bot from hot-locked to cold, so it never races its own writes to that bot.
	private final ConcurrentLinkedQueue<Runnable> _completions = new ConcurrentLinkedQueue<>();
	private final ConcurrentHashMap<Long, Long> _retryAfter = new ConcurrentHashMap<>();
	// Bumped on every stop, so an activation dispatched in a previous run cannot register its (now stale) ColdBot into a
	// fresh run's tracking. A boolean flag is not enough because a restart resets it before the old async spawn runs.
	private final AtomicLong _generation = new AtomicLong();
	// Held while a run starts or stops, and while a task checks it still belongs to the current run and writes, so a
	// restart can never slip in between that check and the write (see inRun).
	private final Object _runLock = new Object();
	// Characters taken back from an earlier run or a failed stop, whose bots stay hot-locked until they are gone.
	private final Set<Long> _orphans = ConcurrentHashMap.newKeySet();
	private volatile Set<Long> _orphanSeen = new HashSet<>(); // found by the last look (resolver thread; reset on stop)
	private volatile long _nextOrphanSweepAt;

	private volatile HandoffPolicy.Params _params;
	private volatile int _gearTierLevelStep;
	private volatile boolean _stopped;
	private volatile ColdLife.Context _life; // Phase 5 travel for hot bots; null when travel is off
	private volatile LivingClans _clans; // the living clans, or null
	private volatile TownStock _townStock; // where the items of a hot bot's loot are kept, or null
	private volatile TownWalks _townWalks = TownWalks.none(); // the street walks through each town (FPC-333)
	private final AtomicBoolean _refreshing = new AtomicBoolean(); // one hot refresh at a time, never overlapping
	/** The handoff's work dispatched to the game threads and not finished yet (spawns, captures, cooldowns, refreshes, moves), which the shutdown waits for. */
	private final AtomicInteger _inFlight = new AtomicInteger();
	private final AtomicBoolean _moving = new AtomicBoolean(); // a move step between the scans is running (FPC-348)

	public HotColdHandoff(ColdBotDao dao)
	{
		_dao = dao;
	}

	/**
	 * Opens a new run before its rows are loaded. This is deliberately separate from {@link #configure}: once startup
	 * begins, callbacks from an older generation must no longer be allowed to persist stale rows while this run is
	 * loading and repairing them.
	 */
	public void beginRun()
	{
		synchronized (_runLock)
		{
			_stopped = false;
		}
	}

	/**
	 * Sets (or updates) the tuning. Until this is called the handoff is inert. {@link #beginRun()} owns the lifecycle
	 * boundary; configuration must not reopen a stopped generation after row loading has already begun.
	 * @param params the handoff tuning
	 * @param gearTierLevelStep levels per owned gear tier, used to gate a materialized bot's gear to what it has bought
	 */
	public void configure(HandoffPolicy.Params params, int gearTierLevelStep)
	{
		_params = params;
		_gearTierLevelStep = gearTierLevelStep;
	}

	/**
	 * Sets the street walks the live bots follow through the towns (FPC-333).
	 * @param walks the walks, or null for none (bots walk straight to the shops as before)
	 */
	public void setTownWalks(TownWalks walks)
	{
		_townWalks = (walks == null) ? TownWalks.none() : walks;
	}

	/**
	 * Sets the travel world the hot bots live in (refreshed by the manager every resolver tick, so zone occupancy stays
	 * current). With travel on, a hot bot decides, travels and shops exactly like a cold one, but visibly.
	 * @param life the travel context, or null when travel is off (hot bots then only hunt)
	 */
	public void setLife(ColdLife.Context life)
	{
		_life = life;
	}

	/**
	 * Sets where a hot bot's sold-off loot goes as items.
	 * @param townStock the town stock, or null to keep only the loot's value
	 */
	public void setTownStock(TownStock townStock)
	{
		_townStock = townStock;
	}

	/** @param clans the living clans (a hot member pays its tithe from the adena it gained), or null for none */
	public void setClans(LivingClans clans)
	{
		_clans = clans;
	}

	/**
	 * @return the number of bots currently hot (materialized in the world)
	 */
	public int hotCount()
	{
		return _hot.size();
	}

	/**
	 * What each hot bot's live character is wearing, for the monitoring snapshot. Read-only; a bot whose character is
	 * still spawning is left out.
	 * @return by bot id, the equipped items as {slot, item name with enchant, grade}; items that are not gear have no grade
	 */
	public Map<Long, List<String[]>> hotEquipment()
	{
		final Map<Long, List<String[]>> result = new HashMap<>();
		for (Map.Entry<Long, HotEntry> entry : _hot.entrySet())
		{
			final Player player = entry.getValue()._player;
			if (player == null)
			{
				continue;
			}
			final List<String[]> items = new ArrayList<>();
			for (Item item : player.getInventory().getPaperdollItems())
			{
				final String name = item.getTemplate().getName() + ((item.getEnchantLevel() > 0) ? (" +" + item.getEnchantLevel()) : "");
				// Weapons, armor and jewelry carry their grade for the gear line; arrows and the like carry none.
				final boolean gear = (item.getTemplate() instanceof Weapon) || (item.getTemplate() instanceof Armor);
				items.add(gear ? new String[]
				{
					slotName(item.getTemplate().getBodyPart()),
					name,
					ColdBotStatus.gradeName(item.getTemplate().getCrystalType().ordinal())
				} : new String[]
				{
					slotName(item.getTemplate().getBodyPart()),
					name
				});
			}
			result.put(entry.getKey(), items);
		}
		return result;
	}

	private static String slotName(BodyPart part)
	{
		switch (part)
		{
			case R_HAND:
			case LR_HAND:
			{
				return "weapon";
			}
			case L_HAND:
			{
				return "shield";
			}
			case HEAD:
			{
				return "head";
			}
			case CHEST:
			{
				return "chest";
			}
			case FULL_ARMOR:
			{
				return "full armor";
			}
			case LEGS:
			{
				return "legs";
			}
			case GLOVES:
			{
				return "gloves";
			}
			case FEET:
			{
				return "feet";
			}
			case NECK:
			{
				return "necklace";
			}
			case R_EAR:
			case L_EAR:
			case LR_EAR:
			{
				return "earring";
			}
			case R_FINGER:
			case L_FINGER:
			case LR_FINGER:
			{
				return "ring";
			}
			case BACK:
			{
				return "cloak";
			}
			case UNDERWEAR:
			{
				return "underwear";
			}
			default:
			{
				return "other";
			}
		}
	}

	/**
	 * One handoff scan. Cools hot bots whose watching player has left (or gone) and activates cold bots a player has
	 * approached. Runs on the module resolver thread.
	 * @param bots the current cold population
	 * @param now the scan time in epoch milliseconds
	 */
	public void tick(List<ColdBot> bots, long now)
	{
		drainCompletions();
		final HandoffPolicy.Params params = _params;
		if (params == null)
		{
			return;
		}

		final Observers observers = observers();

		// A party of living bots stays hot while any of its hot members is watched: they go hot and cool together.
		final Set<Long> watchedParties = new HashSet<>();
		for (HotEntry entry : _hot.values())
		{
			final Player player = entry._player;
			final ColdBot member = entry._bot;
			if ((player != null) && (member != null) && (member.getParty() != 0L) && (_partied.contains(member.getId()) || _pinned.contains(member.getId()) || HandoffPolicy.isStillWatched(params.allHot() ? observers.anyone() : observers.nearest(player.getX(), player.getY(), player.getZ()), params.deactivationRadius())))
			{
				watchedParties.add(member.getParty());
			}
		}

		// 1) Cool bots no longer watched, or whose character has left the world for good.
		for (ColdBot bot : bots)
		{
			final HotEntry entry = _hot.get(bot.getId());
			if (entry == null)
			{
				continue;
			}

			final Player player = entry._player;
			if (player == null)
			{
				continue; // spawn still in flight; decided next tick
			}

			final Signed signed = _olympiad.get(bot.getId());
			if (signed != null)
			{
				if (World.getInstance().findObject(player.getObjectId()) != null)
				{
					signed.missingAt = 0L;
				}
				else
				{
					if (signed.missingAt == 0L)
					{
						signed.missingAt = System.currentTimeMillis(); // when it first went missing: the grace counts from here
					}
					if ((World.getInstance().getPlayer(player.getObjectId()) != null) && HotOlympiad.teleportGrace(System.currentTimeMillis() - signed.missingAt))
					{
						entry._lastNearAt = now; // the Olympiad's own teleport to or from a stadium: out of the object list a moment, not gone (releaseGone after the grace)
						continue;
					}
				}
			}
			if (World.getInstance().findObject(player.getObjectId()) == null)
			{
				// The character left the world outside our control (e.g. a hard cleanup). Capture what we can from the
				// retained object and release the lock so the cold resolver resumes; the persistent row is kept.
				releaseGone(bot, player);
				continue;
			}

			final double nearest = params.allHot() ? observers.anyone() : observers.nearest(player.getX(), player.getY(), player.getZ());
			if (_partied.contains(bot.getId()) || _pinned.contains(bot.getId()) || HandoffPolicy.isStillWatched(nearest, params.deactivationRadius()) || ((bot.getParty() != 0L) && watchedParties.contains(bot.getParty())) || olympiadHolds(bot, player))
			{
				entry._lastNearAt = now;
				continue;
			}

			if (HandoffPolicy.shouldCool(entry._lastNearAt, now, params.cooldownGraceMs()) && !((entry._wyvern == 2) && ((now - entry._wyvernSince) < (WYVERN_FLIGHT_MS + WYVERN_LAND_GRACE_MS)))) // a lord in the air lands first
			{
				cool(bot, player, now);
			}
		}

		_olympiad.keySet().removeIf(id -> !_hot.containsKey(id)); // a bot that left hot (gone, released) is no longer held by a queue it cannot be in
		if (_life == null)
		{
			// Without the life model the live step never runs (it tends the queue), so the tick does: a queued bot leaves after its wait, or at once when dead or its bag is full.
			for (Map.Entry<Long, Signed> held : _olympiad.entrySet())
			{
				final HotEntry heldEntry = _hot.get(held.getKey());
				if ((heldEntry != null) && (heldEntry._player != null) && (heldEntry._bot != null))
				{
					dispatch(() ->
					{
						synchronized (heldEntry._bot)
						{
							olympiadTend(heldEntry, heldEntry._player, heldEntry._bot);
						}
					});
				}
			}
		}

		// 2) Take back characters no run owns any more (an earlier run's failed cooldown, a stop that could not remove one).
		adoptOrphans(bots, now);

		// 3) Activate cold bots a real player has approached (respecting the hot ceiling). Count in-flight spawns
		// (_pending) as well as live ones (_hot): activation is asynchronous, so within a single scan _hot has not grown
		// yet and gating on it alone would let one tick dispatch far more than maxHotBots.
		for (ColdBot bot : bots)
		{
			if ((_hot.size() + _pending.size()) >= params.maxHotBots())
			{
				break;
			}
			if (bot.isHotLock() || _hot.containsKey(bot.getId()) || _pending.contains(bot.getId()) || _orphans.contains(bot.getId()) || ColdLife.staysCold(bot, _life))
			{
				continue;
			}

			final Long retry = _retryAfter.get(bot.getId());
			if ((retry != null) && (now < retry.longValue()))
			{
				continue;
			}

			if (params.allHot())
			{
				if (observers.anyone() >= 0.0)
				{
					bot.getDecisions().add(now, null, "Going hot: every bot is live while a player is online (HandoffAllHot). Becomes a live character");
					activate(bot, now);
				}
				continue;
			}
			final double nearest = observers.nearest(bot.getX(), bot.getY(), bot.getZ());
			if (HandoffPolicy.shouldActivate(nearest, params.activationRadius()))
			{
				bot.getDecisions().add(now, null, "Going hot: a player is " + DecisionLog.num(Math.round(nearest)) + " units away (within " + DecisionLog.num(Math.round(params.activationRadius())) + "). Becomes a live character");
				activate(bot, now);
			}
		}

		// 4) A party of living bots goes hot together: the cold members of a party with a member hot (or on its way) follow it.
		for (List<ColdBot> members : _parties.values())
		{
			if (members.stream().noneMatch(m -> _hot.containsKey(m.getId()) || _pending.contains(m.getId())))
			{
				continue;
			}
			for (ColdBot member : members)
			{
				if ((_hot.size() + _pending.size()) >= params.maxHotBots())
				{
					break;
				}
				if (member.isHotLock() || _hot.containsKey(member.getId()) || _pending.contains(member.getId()) || _orphans.contains(member.getId()) || ColdLife.staysCold(member, _life))
				{
					continue;
				}
				final Long retry = _retryAfter.get(member.getId());
				if ((retry != null) && (now < retry.longValue()))
				{
					continue;
				}
				final Long pulledAt = _pulled.get(member.getId());
				if (pulledAt != null)
				{
					final Point beside = joinSpot(members);
					// shortcut: waits 60 s for a calm live member, then goes hot at its cold spot; upgrade to a walk-in from the cold spot if that proves far
					if ((beside == null) && ((now - pulledAt) < PULL_WAIT_MS))
					{
						continue; // every live member is fighting or away: it goes hot beside them once they stand
					}
					if (beside != null)
					{
						_joinAt.put(member.getId(), beside);
					}
				}
				member.getDecisions().add(now, null, "Going hot with its party: a member is live. Becomes a live character");
				_pulled.remove(member.getId());
				activate(member, now);
			}
		}
		_pulled.values().removeIf(at -> (now - at) > 600_000L); // called but never went hot (left its party, stays cold): forgotten

		watchForStuck(now);

		// Keep hot bots' monitoring rows roughly current so the .livingpop status, the JSON snapshot and the monitor tab
		// reflect a watched bot's leveling while it is hot, not only after it cools.
		refreshHotRows();
	}

	/**
	 * @param seconds how long a hot bot may go without moving, gaining experience or changing activity before the stuck
	 *            watchdog logs it; 0 turns the watchdog off
	 */
	public void setStuckSeconds(int seconds)
	{
		_stuckMs = Math.max(0, seconds) * 1000L;
	}

	/**
	 * Gives a bot going hot what it carried cold (section 7): its death penalty, its charges, its self buffs with their time
	 * left, and its servitor (summoned through its own skill's Summon effect, its crystals paid while cold) at its HP, MP and
	 * life left.
	 */
	private static void applyCarried(Player phantom, CarriedState state)
	{
		// Its death penalty as cold left it (deaths there, scrolls read in town).
		while (phantom.getDeathPenaltyBuffLevel() < Math.min(15, state.penalty()))
		{
			phantom.increaseDeathPenaltyBuffLevel();
		}
		while (phantom.getDeathPenaltyBuffLevel() > state.penalty())
		{
			phantom.reduceDeathPenaltyBuffLevel();
		}
		if (state.charges() > 0)
		{
			phantom.increaseCharges(state.charges(), state.charges());
		}
		for (CarriedState.Buff buff : state.buffs())
		{
			final org.l2jmobius.gameserver.model.skill.Skill skill = org.l2jmobius.gameserver.data.xml.SkillData.getInstance().getSkill(buff.skillId(), buff.level());
			if ((skill != null) && (buff.remainingMs() >= 1000) && !phantom.isAffectedBySkill(buff.skillId()))
			{
				skill.applyEffects(phantom, phantom, false, false, false, (int) (buff.remainingMs() / 1000));
			}
		}
		final CarriedState.Servitor carried = state.servitor();
		if ((carried != null) && !phantom.hasSummon())
		{
			final org.l2jmobius.gameserver.model.skill.Skill summon = phantom.getKnownSkill(carried.summonSkill());
			if (summon != null)
			{
				summon.applyEffects(phantom, phantom); // the Summon effect calls it at full and spawns it beside its owner
				final org.l2jmobius.gameserver.model.actor.Summon out = phantom.getSummon();
				if (out instanceof org.l2jmobius.gameserver.model.actor.instance.Servitor servitor)
				{
					servitor.setCurrentHp(Math.max(1, Math.min(servitor.getMaxHp(), carried.hp())));
					servitor.setCurrentMp(Math.max(0, Math.min(servitor.getMaxMp(), carried.mp())));
					servitor.setLifeTimeRemaining((int) Math.max(1000, Math.min(servitor.getLifeTime(), carried.lifeMs())));
				}
			}
		}
	}

	/** @return what a live bot carries back cold: its charges, its own self buffs with their time left, and its servitor if one is out */
	private static CarriedState captureCarried(Player player)
	{
		final List<CarriedState.Buff> buffs = new ArrayList<>();
		for (org.l2jmobius.gameserver.model.skill.BuffInfo info : player.getEffectList().getEffects())
		{
			final org.l2jmobius.gameserver.model.skill.Skill skill = info.getSkill();
			if ((info.getEffector() == player) && !skill.isToggle() && !skill.isPassive() && !skill.isDebuff() && (skill.getTargetType() == org.l2jmobius.gameserver.model.skill.targets.TargetType.SELF) && (info.getTime() > 0))
			{
				buffs.add(new CarriedState.Buff(skill.getId(), skill.getLevel(), info.getTime() * 1000L));
			}
		}
		CarriedState.Servitor servitor = null;
		if ((player.getSummon() instanceof org.l2jmobius.gameserver.model.actor.instance.Servitor out) && !out.isDead() && (out.getReferenceSkill() > 0))
		{
			servitor = new CarriedState.Servitor(out.getReferenceSkill(), out.getCurrentHp(), out.getCurrentMp(), out.getLifeTimeRemaining());
		}
		return new CarriedState(player.getCharges(), List.copyOf(buffs), servitor, player.getDeathPenaltyBuffLevel());
	}

	/** @return the summoning crystals and skill reagents a bot carries in its row, by item id */
	private static Map<Integer, Long> crystalsOf(ColdBot bot)
	{
		final Map<Integer, Long> out = new HashMap<>();
		for (int crystal : org.l2jmobius.gameserver.managers.PhantomServitorRules.CRYSTAL_ITEMS)
		{
			final long count = bot.getItems().carried().getOrDefault(crystal, 0L);
			if (count > 0)
			{
				out.put(crystal, count);
			}
		}
		for (int reagent : org.l2jmobius.gameserver.managers.PhantomManager.reagentItems())
		{
			final long count = bot.getItems().carried().getOrDefault(reagent, 0L);
			if (count > 0)
			{
				out.put(reagent, count); // its skill reagents (Spirit Ore, Cursed Bone ...) go with it as well
			}
		}
		return out;
	}

	/**
	 * The live character holds the Proofs of Catching a Fish its row carries (fishing's reward, spent on the Fishing Guild's skills in town). The row stays the truth: the town visit
	 * changes it, and the live count follows it here. Game thread.
	 */
	private static void mirrorProofs(ColdBot bot, Player player)
	{
		final long row = bot.getItems().held().getOrDefault(FishRewards.PROOF, 0L); // bag and warehouse: the live character carries both
		final long live = player.getInventory().getInventoryItemCount(FishRewards.PROOF, -1);
		if (row > live)
		{
			player.getInventory().addItem(ItemProcessType.REWARD, FishRewards.PROOF, (int) Math.min(Integer.MAX_VALUE, row - live), player, null);
		}
		else if (live > row)
		{
			player.getInventory().destroyItemByItemId(ItemProcessType.DESTROY, FishRewards.PROOF, (int) Math.min(Integer.MAX_VALUE, live - row), player, null);
		}
	}

	/** @return the pet items a bot holds in its row, bag and warehouse (a town visit stores kept items; the cold pet reads both), by item id (ColdLife.PET_KEPT, PET_FOODS, PET_REVIVE_ITEMS) and its Beast Farm spices */
	private static Map<Integer, Long> petItemsOf(ColdBot bot)
	{
		final Map<Integer, Long> out = new HashMap<>();
		for (List<Integer> ids : List.of(ColdLife.PET_KEPT, ColdLife.PET_FOODS, ColdLife.PET_REVIVE_ITEMS, BeastFeeding.SPICES))
		{
			for (int id : ids)
			{
				final long count = bot.getItems().held().getOrDefault(id, 0L);
				if (count > 0)
				{
					out.put(id, count);
				}
			}
		}
		final long crystals = bot.getItems().carried().getOrDefault(BotMounts.WYVERN_CRYSTAL, 0L);
		if ((crystals > 0) && (ClanHooks.castleTown(bot) != null))
		{
			out.put(BotMounts.WYVERN_CRYSTAL, crystals); // a castle lord's wyvern fee goes with it (the script takes it from the live bag, read back at capture)
		}
		return out;
	}

	/** @return the collar, flute or bugle the character holds, or null */
	private static org.l2jmobius.gameserver.model.item.instance.Item collarOf(Player player)
	{
		// shortcut: the first match wins, so a bot holding a collar and a bugle syncs the collar (the model has one pet slot), upgrade with a slot per pet.
		for (int id : ColdLife.PET_KEPT)
		{
			final org.l2jmobius.gameserver.model.item.instance.Item collar = player.getInventory().getItemByItemId(id);
			if (collar != null)
			{
				return collar;
			}
		}
		return null;
	}

	/**
	 * Puts the row's pet level and experience in the server's pets row of the collar the character holds (made for a collar earned cold), and on the
	 * collar's enchant, so the pet it calls is the one it hunted with cold (Pet.restore reads that row).
	 */
	private static void syncPet(ColdBot bot, Player player)
	{
		// shortcut: it returns early while any summon is out, so a bugle given while a non-pet servitor is out gets no level or pets row (harmless for a mount), upgrade by unsummoning first.
		final org.l2jmobius.gameserver.model.item.instance.Item collar = collarOf(player);
		final long[] state = LivingPopulationManager.petState(bot);
		final org.l2jmobius.gameserver.data.holders.PetData data = (collar == null) ? null : org.l2jmobius.gameserver.data.xml.PetDataTable.getInstance().getPetDataByItemId(collar.getId());
		final org.l2jmobius.gameserver.data.holders.PetLevelData level = ((data == null) || (state == null)) ? null : data.getPetLevelData((int) state[0]);
		if ((level == null) || (player.getSummon() != null))
		{
			return;
		}
		collar.setEnchantLevel((int) state[0]);
		collar.updateDatabase();
		try (java.sql.Connection con = org.l2jmobius.commons.database.DatabaseFactory.getConnection();
			java.sql.PreparedStatement ps = con.prepareStatement("INSERT INTO pets (item_obj_id,name,level,curHp,curMp,exp,sp,fed,ownerId,restore) VALUES (?,NULL,?,?,?,?,0,?,?,'false') ON DUPLICATE KEY UPDATE level=VALUES(level),exp=VALUES(exp)"))
		{
			ps.setInt(1, collar.getObjectId());
			ps.setInt(2, (int) state[0]);
			ps.setDouble(3, level.getPetMaxHP());
			ps.setDouble(4, level.getPetMaxMP());
			ps.setLong(5, state[1]);
			ps.setInt(6, level.getPetMaxFeed());
			ps.setInt(7, player.getObjectId());
			ps.executeUpdate();
		}
		catch (java.sql.SQLException e)
		{
			LOGGER.warning("LivingPopulation: could not set the pet of " + bot.getName() + ": " + e.getMessage());
		}
	}

	/** Reads the pet's level and experience back to the row: from the pet out, else from the server's pets row of the collar. */
	private static void capturePet(ColdBot bot, Player player)
	{
		if ((player.getSummon() != null) && player.getSummon().isPet())
		{
			final org.l2jmobius.gameserver.model.actor.instance.Pet pet = player.getSummon().asPet();
			bot.setPet(pet.getLevel() + ":" + pet.getStat().getExp());
			return;
		}
		final org.l2jmobius.gameserver.model.item.instance.Item collar = collarOf(player);
		if (collar == null)
		{
			return;
		}
		try (java.sql.Connection con = org.l2jmobius.commons.database.DatabaseFactory.getConnection();
			java.sql.PreparedStatement ps = con.prepareStatement("SELECT level, exp FROM pets WHERE item_obj_id=?"))
		{
			ps.setInt(1, collar.getObjectId());
			try (java.sql.ResultSet rs = ps.executeQuery())
			{
				if (rs.next())
				{
					bot.setPet(rs.getInt("level") + ":" + rs.getLong("exp"));
				}
			}
		}
		catch (java.sql.SQLException e)
		{
			LOGGER.warning("LivingPopulation: could not read the pet of " + bot.getName() + ": " + e.getMessage());
		}
	}

	/** @return whether the item is one the live character keeps for manor work: the Harvester and the manor's seeds */
	private static boolean isManorItem(int itemId)
	{
		return org.l2jmobius.gameserver.config.GeneralConfig.ALLOW_MANOR && ((itemId == ManorPlanner.HARVESTER) || (org.l2jmobius.gameserver.managers.CastleManorManager.getInstance().getSeed(itemId) != null));
	}

	/** @return the Harvester and seeds the row's bag holds, by item id */
	private static Map<Integer, Long> manorItemsOf(ColdBot bot)
	{
		final Map<Integer, Long> out = new HashMap<>();
		bot.getItems().carried().forEach((id, count) ->
		{
			if ((count > 0) && isManorItem(id))
			{
				out.put(id, count);
			}
		});
		return out;
	}

	/** The seeds and Harvester the live character holds replace the row's (it sowed seeds and bought none): the character is the truth while it is live. */
	private static void captureManorItems(ColdBot bot, Player player)
	{
		final Map<Integer, Long> live = new HashMap<>();
		for (org.l2jmobius.gameserver.model.item.instance.Item item : player.getInventory().getItems())
		{
			if (isManorItem(item.getId()))
			{
				live.merge(item.getId(), (long) item.getCount(), Long::sum);
			}
		}
		final Map<Integer, Long> row = manorItemsOf(bot);
		for (Map.Entry<Integer, Long> entry : live.entrySet())
		{
			final long had = row.getOrDefault(entry.getKey(), 0L);
			if (entry.getValue() > had)
			{
				bot.getItems().takeIn(entry.getKey(), entry.getValue() - had);
			}
			else if (entry.getValue() < had)
			{
				bot.getItems().remove(entry.getKey(), had - entry.getValue());
			}
		}
		row.forEach((id, count) ->
		{
			if (!live.containsKey(id))
			{
				bot.getItems().remove(id, count); // none left on the character
			}
		});
	}

	/** The pet items the live character holds replace the row's: its pet ate food and used scrolls, and it bought more (PhantomManager.livingBuyPetFood). */
	private void capturePetItems(ColdBot bot, Player player)
	{
		if ((player.getSummon() != null) && player.getSummon().isPet())
		{
			// The food it gave its pet comes back to its bag first, so the row counts it (the pet's own inventory stays with the pet).
			final org.l2jmobius.gameserver.model.actor.instance.Pet pet = player.getSummon().asPet();
			for (int foodId : ColdLife.PET_FOODS)
			{
				final org.l2jmobius.gameserver.model.item.instance.Item food = pet.getInventory().getItemByItemId(foodId);
				if (food != null)
				{
					pet.getInventory().transferItem(ItemProcessType.TRANSFER, food.getObjectId(), food.getCount(), player.getInventory(), player, pet);
				}
			}
		}
		for (List<Integer> ids : List.of(ColdLife.PET_KEPT, ColdLife.PET_FOODS, ColdLife.PET_REVIVE_ITEMS, BeastFeeding.SPICES))
		{
			for (int id : ids)
			{
				// The live count replaces what the row holds in bag and warehouse together (both were handed over), so an item stored cold is not counted twice.
				bot.getItems().setHeld(id, player.getInventory().getInventoryItemCount(id, -1));
			}
		}
		// The B-grade crystals of a wyvern ride: the script took the fee from the live bag, and the bag review sold the spare (all of them once the castle is lost), so the live count replaces the row's for whoever the row handed them to.
		final long liveCrystals = player.getInventory().getInventoryItemCount(BotMounts.WYVERN_CRYSTAL, -1);
		final long rowCrystals = bot.getItems().carried().getOrDefault(BotMounts.WYVERN_CRYSTAL, 0L);
		final long crystals = BotMounts.wyvernCrystalsReadBack(_crystalsGiven.contains(bot.getId()), ClanHooks.castleTown(bot) != null, liveCrystals, rowCrystals);
		if (crystals > rowCrystals)
		{
			bot.getItems().takeIn(BotMounts.WYVERN_CRYSTAL, crystals - rowCrystals);
		}
		else if (crystals < rowCrystals)
		{
			bot.getItems().remove(BotMounts.WYVERN_CRYSTAL, rowCrystals - crystals);
		}
	}

	/** @param on whether HP and MP carry across hot and cold (on with cold sim 4.0, which tracks them) */
	public void setCarryHpMp(boolean on)
	{
		_carryHpMp = on;
	}

	/** @param on whether live bots get the optional free buff suite (FreeBuffSuite, off by default) */
	public void setFreeBuffSuite(boolean on)
	{
		_freeBuffSuite = on;
	}

	/** @return whether the optional free buff suite is on (the cold model reads the same setting) */
	public boolean isFreeBuffSuite()
	{
		return _freeBuffSuite;
	}

	/**
	 * The optional free buff suite: what an NPC buffer would cast, on the live bot and its servitor, put back whenever part of it is gone (it ran out, or a
	 * death took it), as a player would visit the buffer again. Off by default: bots then have only the buffs they cast or are given.
	 */
	private static void keepBuffSuite(Player player)
	{
		if (player.isDead())
		{
			return;
		}
		if (PhantomBuffs.lacksFullBuffs(player))
		{
			final PlayerClass playerClass = PlayerClass.getPlayerClass(player.getPlayerClass().getId());
			PhantomBuffs.applyFullBuffs(player, (playerClass != null) && (PhantomManager.roleForClass(playerClass) == PhantomManager.PartyRole.TANK));
		}
		final Summon pet = player.getSummon();
		if ((pet != null) && pet.isServitor() && !pet.isDead() && PhantomBuffs.lacksFullBuffs(pet))
		{
			PhantomBuffs.applyFullBuffsToServitor(pet);
		}
	}

	/** @return the stuck watchdog's threshold in seconds; 0 = off */
	public int stuckSeconds()
	{
		return (int) (_stuckMs / 1000L);
	}

	/** @return the hot bots the stuck watchdog holds stuck at its last look, as {name, seconds still, activity}; any thread */
	public List<String[]> stuckBots()
	{
		return _stuck;
	}

	/** Activities in which a live bot rightly stands still for a while (resting, crafting, waiting to trade, dead). */
	private static final Set<String> STILL_ACTIVITIES = Set.of(ColdLife.RESTING, ColdLife.CRAFTING, ColdLife.GEAR_CRAFT, ColdLife.GEAR_MEET, ColdLife.AFK, ColdLife.DEAD, ColdLife.IN_TOWN, ColdLife.CLASS_MASTER, ColdLife.TRAINER, ColdLife.SIGNS_PRIEST, ColdLife.NEWBIE_GUIDE, ColdLife.FISHING);
	private static final int STUCK_MOVE = 100; // units: moving less than this does not count as moving

	/**
	 * The stuck watchdog: a hot bot (not in a player's party) that has not moved, gained experience or changed activity for
	 * the threshold is logged once, with where it stands and what it targets, until something changes again. Resolver
	 * thread; reads the live characters' positions as the rest of the tick does.
	 * @param now the sim time
	 */
	private void watchForStuck(long now)
	{
		final long threshold = _stuckMs;
		if (threshold <= 0)
		{
			_stuck = List.of();
			return;
		}
		final List<String[]> stuck = new ArrayList<>();
		for (HotEntry entry : _hot.values())
		{
			final Player player = entry._player;
			final ColdBot bot = entry._bot;
			if ((player == null) || (bot == null) || _partied.contains(bot.getId()) || (bot.getParty() != 0L) || _pilots.contains(bot.getId()))
			{
				continue; // a party member follows its leader, who may rightly stand still; an autopilot is a GM at the keys
			}
			final String activity = bot.getActivity();
			final org.l2jmobius.gameserver.model.WorldObject aim = player.getTarget();
			final double targetHp = ((aim != null) && aim.isCreature()) ? ((org.l2jmobius.gameserver.model.actor.Creature) aim).getCurrentHp() : -1;
			final boolean still = player.isDead() || player.isSitting() || ((activity != null) && STILL_ACTIVITIES.contains(activity)) || org.l2jmobius.gameserver.managers.PhantomManager.getInstance().isDormant(player); // dormant: no player near, rightly parked
			final long dx = player.getX() - entry._watchX;
			final long dy = player.getY() - entry._watchY;
			final boolean changed = (entry._watchSince == 0) || still || (((dx * dx) + (dy * dy)) > ((long) STUCK_MOVE * STUCK_MOVE)) || (player.getExp() != entry._watchExp) || (targetHp != entry._watchTargetHp) || !java.util.Objects.equals(activity, entry._watchActivity); // a long fight wears its target down
			if (changed)
			{
				entry._watchSince = now;
				entry._watchX = player.getX();
				entry._watchY = player.getY();
				entry._watchExp = player.getExp();
				entry._watchActivity = activity;
				entry._watchTargetHp = targetHp;
				entry._watchLogged = false;
				continue;
			}
			if ((now - entry._watchSince) >= threshold)
			{
				stuck.add(new String[]
				{
					bot.getName(),
					String.valueOf((now - entry._watchSince) / 1000L),
					String.valueOf(activity)
				});
			}
			if (!entry._watchLogged && ((now - entry._watchSince) >= threshold))
			{
				entry._watchLogged = true;
				final org.l2jmobius.gameserver.model.WorldObject target = player.getTarget();
				final String text = "Stuck? No movement, experience or activity change for " + ((now - entry._watchSince) / 1000L) + "s while " + activity + " at " + player.getX() + "," + player.getY() + "," + player.getZ() + ", target " + ((target == null) ? "none" : target.getName());
				bot.getDecisions().add(now, null, text);
				LOGGER.warning("LivingPopulation: hot bot " + bot.getName() + ": " + text);
			}
		}
		_stuck = stuck;
	}

	/**
	 * GM tool: keeps a bot live wherever players are, making it hot where it stands if it is cold. Resolver thread.
	 * @param bot the bot
	 * @param now the sim time
	 * @return null when done, else why not
	 */
	public String pin(ColdBot bot, long now)
	{
		final HandoffPolicy.Params params = _params;
		if (params == null)
		{
			return "the hot/cold handoff is off (HandoffEnabled)";
		}
		if (_stopped)
		{
			return "the simulation is stopping";
		}
		if (_hot.containsKey(bot.getId()) || _pending.contains(bot.getId()))
		{
			_pinned.add(bot.getId());
			return null;
		}
		if (bot.isHotLock() || _orphans.contains(bot.getId()) || ColdLife.staysCold(bot, _life))
		{
			return "it stays cold for now (busy, or it never goes hot)";
		}
		if ((_hot.size() + _pending.size()) >= params.maxHotBots())
		{
			return "the live bot limit is reached (HandoffMaxHotBots)";
		}
		_pinned.add(bot.getId());
		bot.getDecisions().add(now, null, "Going hot: a GM asked to keep it live. Becomes a live character where it is");
		activate(bot, now);
		return null;
	}

	/**
	 * GM tool: lets a pinned bot go and cools it now if it is live. Resolver thread.
	 * @param bot the bot
	 * @return null when done, else why not
	 */
	public String unpin(ColdBot bot)
	{
		_pinned.remove(bot.getId());
		if (_partied.contains(bot.getId()))
		{
			return "it is in a player's party; it cools when it leaves the party";
		}
		if (!_hot.containsKey(bot.getId()))
		{
			return _pending.contains(bot.getId()) ? "it is still going hot; it cools by itself when no player is near" : "it is not live";
		}
		release(bot.getId());
		return null;
	}

	/** @return whether a GM keeps this bot live */
	public boolean isPinned(long id)
	{
		return _pinned.contains(id);
	}

	/**
	 * Refreshes hot bots from their live characters and, with travel on, runs their life step. Dispatched to the game
	 * thread (it reads and drives {@link Player} state). Without travel it only keeps the monitoring fields (level,
	 * sub-level exp, adena) current and writes a row only when a value changed. It never touches the hot lock: the
	 * authoritative capture still happens on cooldown. Runs are never allowed to overlap.
	 */
	private void refreshHotRows()
	{
		if (_hot.isEmpty() || !_refreshing.compareAndSet(false, true))
		{
			return;
		}
		dispatch(() ->
		{
			try
			{
				final long now = LivingClock.now();
				final ColdLife.Context life = _life;
				for (HotEntry entry : _hot.values())
				{
					final Player player = entry._player;
					final ColdBot bot = entry._bot;
					if ((player == null) || (bot == null) || (World.getInstance().findObject(player.getObjectId()) == null))
					{
						if ((bot != null) && _pilots.contains(bot.getId()) && ((player == null) || (World.getInstance().getPlayer(player.getObjectId()) == null)))
						{
							commitPilotSales(bot);
							_pilots.remove(bot.getId()); // its player logged out: nothing left to drive
							_hot.remove(bot.getId(), entry);
						}
						continue;
					}
					try
					{
						synchronized (bot)
						{
							if (_hot.get(bot.getId()) != entry)
							{
								continue; // cooled or re-tracked since this run began
							}
							final Signed inGame = _olympiad.get(bot.getId());
							if ((inGame != null) && (olympiadStage(inGame, player) == HotOlympiad.Stage.IN_GAME))
							{
								continue; // in a stadium: its place and health are the game's, the row is written once it is back
							}
							final boolean leveled = player.getLevel() > bot.getLevel();
							if (leveled)
							{
								bot.getDecisions().add(now, null, "Reached level " + player.getLevel() + " while hot (fighting for real)");
							}
							if (life != null)
							{
								captureLive(bot, player, now);
								if ((now >= entry._wearCheckAt) && !player.isDead() && !PhantomManager.getInstance().isLivingEngaged(player))
								{
									entry._wearCheckAt = now + WEAR_CHECK_MS;
									wearPickedUp(bot, player, now); // party members too, whose life step the party runs
									if (_freeBuffSuite)
									{
										keepBuffSuite(player);
									}
								}
								if (!_partied.contains(bot.getId()))
								{
									live(entry, player, bot, life, now);
								}
								bot.setUpdatedAt(now);
								if (!_pilots.contains(bot.getId()))
								{
									_dao.update(bot);
								}
								else
								{
									commitPilotSales(bot);
								}
								continue;
							}
							final int level = player.getLevel();
							final long into = Math.max(0L, player.getExp() - ExperienceData.getInstance().getExpForLevel(level));
							final long adena = player.getAdena();
							if ((level != bot.getLevel()) || (into != bot.getExpIntoLevel()) || (adena != bot.getAdena()))
							{
								final int oldLevel = bot.getLevel();
								final long oldInto = bot.getExpIntoLevel();
								final long oldAdena = bot.getAdena();
								bot.setLevel(level);
								bot.setExpIntoLevel(into);
								bot.setAdena(adena);
								bot.setUpdatedAt(now);
								if (!_dao.update(bot))
								{
									// Keep the old values so the next scan still sees a difference and saves again.
									bot.setLevel(oldLevel);
									bot.setExpIntoLevel(oldInto);
									bot.setAdena(oldAdena);
								}
								else
								{
									EconomyLedger.get().livePlay(bot, oldAdena, adena, now);
								}
							}
						}
					}
					catch (Exception e)
					{
						LOGGER.log(Level.FINE, "LivingPopulation: hot-row refresh failed for bot " + bot.getId() + ": " + e.getMessage(), e);
					}
				}
				try
				{
					syncLiveParties();
				}
				catch (Exception e)
				{
					LOGGER.log(Level.FINE, "LivingPopulation: live party sync failed: " + e.getMessage(), e);
				}
				try
				{
					final List<BotRecommends.Hot> recommenders = new ArrayList<>();
					for (HotEntry entry : _hot.values())
					{
						if ((entry._player != null) && (entry._bot != null) && !_pilots.contains(entry._bot.getId()) && (World.getInstance().findObject(entry._player.getObjectId()) != null))
						{
							recommenders.add(new BotRecommends.Hot(entry._bot, entry._player));
						}
					}
					BotRecommends.sync(recommenders, this);
				}
				catch (Exception e)
				{
					LOGGER.log(Level.FINE, "LivingPopulation: recommend sync failed: " + e.getMessage(), e);
				}
				try
				{
					syncPartyRooms();
				}
				catch (Exception e)
				{
					LOGGER.log(Level.FINE, "LivingPopulation: party room sync failed: " + e.getMessage(), e);
				}
			}
			finally
			{
				_refreshing.set(false);
			}
		});
	}

	/**
	 * Between the handoff scans, runs the life step of live bots that are walking (to town, to a zone, and through town),
	 * so a bot that reaches a waypoint heads for the next one at once instead of standing there until the next scan
	 * (FPC-348). It only moves them along: no capture and no row write, which stay with {@link #refreshHotRows}. Each bot
	 * is stepped under its monitor, as in the refresh. Called on the resolver thread; the work runs on the game thread.
	 */
	public void moveTick()
	{
		final ColdLife.Context life = _life;
		if (_hot.isEmpty() || (life == null) || !_moving.compareAndSet(false, true))
		{
			return;
		}
		dispatch(() ->
		{
			try
			{
				final long now = LivingClock.now();
				for (HotEntry entry : _hot.values())
				{
					final Player player = entry._player;
					final ColdBot bot = entry._bot;
					if ((player == null) || (bot == null) || (entry._applied == null) || !walksBetweenScans(bot.getActivity()) || (World.getInstance().findObject(player.getObjectId()) == null))
					{
						continue;
					}
					try
					{
						synchronized (bot)
						{
							if ((_hot.get(bot.getId()) == entry) && !_partied.contains(bot.getId()) && walksBetweenScans(bot.getActivity()))
							{
								// Where it stands, for a decision taken in this step (the refresh captures the rest).
								if (!player.isInsideZone(ZoneId.CLAN_HALL)) // in its clan's hall the row keeps the town's arrival point it left from
								{
									bot.setX(player.getX());
									bot.setY(player.getY());
									bot.setZ(player.getZ());
								}
								live(entry, player, bot, life, now);
							}
						}
					}
					catch (Exception e)
					{
						LOGGER.log(Level.FINE, "LivingPopulation: move step failed for bot " + bot.getId() + ": " + e.getMessage(), e);
					}
				}
			}
			finally
			{
				_moving.set(false);
			}
		});
	}

	/** @return whether a live bot in this activity walks, so its walk is kept moving between the handoff scans */
	private static boolean walksBetweenScans(String activity)
	{
		return ColdLife.WALKING_TO_TOWN.equals(activity) || ColdLife.TO_ZONE.equals(activity) || ColdLife.MAMMON.equals(activity) || ColdLife.IN_TOWN.equals(activity) || ColdLife.CLASS_MASTER.equals(activity) || ColdLife.TRAINER.equals(activity) || ColdLife.SIGNS_PRIEST.equals(activity) || ColdLife.TO_ENTRANCE.equals(activity) || ColdLife.NEWBIE_GUIDE.equals(activity) || ColdLife.AFK.equals(activity);
	}

	/** Shows the live bots to real players in the party matching window (waiting list and rooms). Game thread. */
	private void syncPartyRooms()
	{
		final List<BotPartyRooms.Hot> hot = new ArrayList<>();
		for (HotEntry entry : _hot.values())
		{
			final Player player = entry._player;
			final ColdBot bot = entry._bot;
			if ((player != null) && (bot != null) && !_pilots.contains(bot.getId()) && (World.getInstance().findObject(player.getObjectId()) != null))
			{
				hot.add(new BotPartyRooms.Hot(bot, player, _partied.contains(bot.getId())));
			}
		}
		BotPartyRooms.sync(hot);
	}

	/**
	 * Makes the live characters of each party of living bots one game party, the member with the lowest id leading, so the
	 * game shares their experience and loot as it does for players; a hot bot whose row left its party leaves it. Game thread.
	 */
	private void syncLiveParties()
	{
		final PhantomManager phantoms = PhantomManager.getInstance();
		final Map<Long, List<HotEntry>> byParty = new TreeMap<>();
		for (HotEntry entry : _hot.values())
		{
			final Player player = entry._player;
			final ColdBot bot = entry._bot;
			if ((player == null) || (bot == null) || (World.getInstance().findObject(player.getObjectId()) == null) || _partied.contains(bot.getId()) || _pilots.contains(bot.getId()))
			{
				continue; // an autopilot keeps the party its player made
			}
			if (bot.getParty() == 0L)
			{
				phantoms.livingLeaveParty(player);
				continue;
			}
			byParty.computeIfAbsent(bot.getParty(), p -> new ArrayList<>()).add(entry);
		}
		for (List<HotEntry> entries : byParty.values())
		{
			entries.sort(Comparator.comparingLong(e -> e._bot.getId()));
			if (entries.size() < 2)
			{
				continue; // its partners are not live (yet): the cold party carries it until they are
			}
			final List<Player> players = new ArrayList<>();
			for (HotEntry entry : entries)
			{
				players.add(entry._player);
			}
			phantoms.livingFormParty(players);
			final Player leader = (players.get(0).getParty() == null) ? null : players.get(0).getParty().getLeader();
			final HotEntry led = entries.stream().filter(e -> e._player == leader).findFirst().orElse(entries.get(0)); // the game party's leader (it may have changed)
			if (!ColdLife.isHunting(led._bot.getActivity()))
			{
				continue; // the leader is on the road or in town: each member keeps its own step until it hunts again
			}
			for (HotEntry entry : entries)
			{
				// Its members play as a player's party of recruits does (heals, buffs, rest together); the leader is skipped.
				// A member on its own step (walking to town, escaping, on the road) is left to it.
				if (ColdLife.isHunting(entry._bot.getActivity()) && !_partied.contains(entry._bot.getId()))
				{
					phantoms.livingPartyAi(entry._player, () -> ThreadPool.execute(() -> partyAiReleased(entry._bot))); // off the party tick: the bot's lock may be held over a save
				}
			}
		}
	}

	/**
	 * The party AI let go of a member of a party of living bots: if it is still hunting, its next step puts it back on its
	 * own hunt (the release left it idle). Any thread.
	 */
	private void partyAiReleased(ColdBot bot)
	{
		synchronized (bot)
		{
			final HotEntry entry = _hot.get(bot.getId());
			if ((entry != null) && ColdLife.isHunting(bot.getActivity()))
			{
				entry._applied = null;
			}
		}
	}

	/**
	 * Phase 5 for a hot bot: the same decisions a cold bot makes ({@link ColdLife}), acted out by the live character. It
	 * hunts until it decides to go to town, then casts a Scroll of Escape (or walks), runs its errands at the grocer and
	 * the gatekeeper, sometimes sits AFK, and teleports or walks to its next zone. Walks end on arrival, not on a timer,
	 * since a live character follows the terrain. Game thread, under the bot's monitor; the row was just captured.
	 */
	private void live(HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		final PhantomManager phantoms = PhantomManager.getInstance();
		if (olympiadTend(entry, player, bot))
		{
			return; // in a real Olympiad game: PhantomManager.serviceLivingOlympian fights it
		}
		if (player.isDead())
		{
			// Like a player: lie there a moment, then stand up in the nearest town and recover there.
			phantoms.claimLivingDeath(player);
			if (player.isReviveRequested())
			{
				player.reviveAnswer(1); // a party member's resurrection: accepted as a player would (the party AI answers for its members, not the leader)
				entry._deadSince = 0;
				return;
			}
			if ((entry._deadSince == 0) || phantoms.isLivingRecruit(player))
			{
				// A party of living bots keeps it as a corpse for its healer's res; it stands up in town only once let go.
				entry._deadSince = now;
			}
			else if ((now - entry._deadSince) >= REVIVE_DELAY_MS)
			{
				reviveInTown(entry, player, bot, life, now);
			}
			return;
		}
		entry._deadSince = 0;
		final String activity = (bot.getActivity() == null) ? ColdLife.HUNTING : bot.getActivity();
		if (!ColdLife.WALKING_TO_TOWN.equals(activity) && !ColdLife.TO_ZONE.equals(activity) && phantoms.isLivingMounted(player))
		{
			phantoms.livingDismount(player, now); // it rides only on a walk: never in a town, a fight or a stop (weapon and shield back in its hands)
		}

		if (!_pilots.contains(bot.getId()) && ColdLife.staysCold(bot, life) && !(_partied.contains(bot.getId()) && ColdLife.loggedOff(bot, now))) // a player's party member never logs off under them
		{
			cool(bot, player, now); // the Merchant does her town business and trips cold, so nobody breaks one
			return;
		}

		// Hunting, or walking inside the dungeon (to the Blacksmith of Mammon, or to its hunting spot once the gatekeeper has let it in): the same ejection. A TO_ZONE
		// walker still on its way to a town gatekeeper (_gatekeeperTown set) is rightly outside, its row is already in the dungeon.
		final boolean insideWalker = ColdLife.MAMMON.equals(activity) || (ColdLife.TO_ZONE.equals(activity) && (entry._gatekeeperTown == null));
		if ((ColdLife.isHunting(activity) || insideWalker) && signsZone(life, bot) && !inDungeonAt(life, player))
		{
			// The server put the body out of its Catacomb or Necropolis (a new period, a tie at the results): the row follows it to town.
			final List<DecisionLog.Event> events = new ArrayList<>();
			ColdLife.ejected(bot, now, life, events);
			bot.getDecisions().addTick(now, events);
			entry._applied = null;
			return;
		}
		tendLiveStore(player, bot);
		if (ColdLife.isHunting(activity))
		{
			if (!ColdLife.HUNTING.equals(entry._applied))
			{
				phantoms.setLivingIdle(player, false);
				entry._applied = ColdLife.HUNTING;
			}
			if (backIntoDungeon(player, bot, life, now))
			{
				return;
			}
			// Never plan a trip in the middle of a fight, nor right after going hot: every bot that went hot in one scan
			// planned in the same tick, so a whole crowd read its Scroll of Escape together in front of the player. An archer
			// out of arrows is the exception: it can only cast, so it plans its trip for more even in a fight (FPC-385).
			if ((!phantoms.isLivingEngaged(player) || PhantomManager.isLivingOutOfArrows(player)) && (now >= entry._planAfter))
			{
				step(entry, player, bot, life, now);
			}
			return;
		}

		final TravelLeg leg = bot.getLeg();
		final boolean walking = ColdLife.WALKING_TO_TOWN.equals(activity) || ColdLife.TO_ZONE.equals(activity) || ColdLife.TO_ENTRANCE.equals(activity) || ColdLife.MAMMON.equals(activity);
		if (walking && phantoms.isLivingEngaged(player))
		{
			// Attacked on the road: fight back like a player would, for a while, then carry on even if still harassed
			// (the fight clock only resets once it is out of combat, so it cannot be held in a fight forever).
			phantoms.livingDismount(player, now); // never fights mounted: asked every engaged tick, so a refused dismount is tried again
			if (entry._fightingSince == 0)
			{
				entry._fightingSince = now;
				phantoms.setLivingIdle(player, false);
				entry._applied = null;
				entry._route = null; // the fight moves it off its route: plan again from where it ends
			}
			// The fight clock only lets it walk off once nothing is still going for it: walking away from an attacker
			// drags the fight along the road (and made the stuck check hop it forward mid-fight).
			if (((now - entry._fightingSince) < FIGHT_LIMIT_MS) || PhantomManager.isLivingUnderAttack(player))
			{
				return;
			}
		}
		else
		{
			entry._fightingSince = 0;
		}
		if (ColdLife.ESCAPING.equals(activity) && (leg != null) && PhantomManager.isLivingUnderAttack(player))
		{
			// A monster hit it while it read the scroll: the cast breaks, it fights, and it reads the scroll again after.
			if (entry._applied != null)
			{
				phantoms.setLivingIdle(player, false);
				entry._applied = null;
			}
			bot.setLeg(TravelLeg.stay(leg.from(), now, leg.durationMs()));
			return;
		}
		if (entry._applied == null)
		{
			// First step for this activity on this character (just materialized mid-trip, or back from a fight).
			phantoms.setLivingIdle(player, true);
			if (ColdLife.ESCAPING.equals(activity) && (leg != null))
			{
				phantoms.livingCastEscape(player, (int) Math.min(Integer.MAX_VALUE, leg.durationMs())); // reads the scroll again
			}
			if ((ColdLife.AFK.equals(activity) && !strollsInTown(bot, life)) || ColdLife.RESTING.equals(activity) || ColdLife.DEAD.equals(activity) || ColdLife.CRAFTING.equals(activity))
			{
				phantoms.livingSit(player, true); // AFK, resting, or back on its feet in town after dying while cold
				recoverInHall(phantoms, player, bot);
			}
			newVisit(entry, bot, life);
			entry._visitSeed = 0L; // keeps the spot it appeared at (a town stop's front spot, see spawnSpot)
			resetProgress(entry, now);
			entry._applied = activity;
			if (ColdLife.AFK.equals(activity) || ColdLife.RESTING.equals(activity))
			{
				final List<DecisionLog.Event> events = new ArrayList<>();
				ColdLife.tendStore(bot, now, life, events); // it went hot in the middle of its break: the store a break opens is staged now, not only when a step next runs
				bot.getDecisions().addTick(now, events);
			}
		}
		if (leg == null)
		{
			step(entry, player, bot, life, now); // ColdLife puts a bot without its timing back to hunting
			return;
		}

		switch (activity)
		{
			case ColdLife.WALKING_TO_TOWN:
			case ColdLife.TO_ZONE:
			case ColdLife.TO_ENTRANCE:
			case ColdLife.MAMMON: // inside the dungeon, on foot to the Blacksmith's real spot; the unsealing is the step on arrival
			{
				if (ColdLife.MAMMON.equals(activity) && ColdLife.mammonGone(bot, life))
				{
					step(entry, player, bot, life, now); // he despawned or moved while it walked: the step stops it and it hunts
					break;
				}
				if ((entry._gatekeeperTown != null) && (ColdLife.TO_ZONE.equals(activity) || ColdLife.TO_ENTRANCE.equals(activity)) && teleportPending(player, leg))
				{
					// Leaving by gatekeeper: walk up to it first, then teleport (it vanished from the trainer's room before).
					final Town town = life.catalog().town(entry._gatekeeperTown);
					final GeoTerrain terrain = new GeoTerrain(player.getInstanceId());
					final Point spot = (town == null) ? null : frontSpot(seed(entry, bot), town.gatekeeper(), terrain);
					if ((spot == null) || standingAt(player, spot, terrain) || walkInTown(entry, player, bot, entry._gatekeeperTown, spot, now, ERRAND_SPOT_RANGE) || ((now - entry._gatekeeperSince) > ERRAND_OVERTIME_MS))
					{
						teleportOut(entry, player, bot, leg);
						player.setIn7sDungeon(ColdLife.TO_ZONE.equals(activity) && signsZone(life, bot)); // so the server's own ejection reaches it (not on the surface, on the way to the Dungeon Gatekeeper)
					}
					break;
				}
				entry._gatekeeperTown = null;
				if ((entry._wyvern != 0) && wyvernTrip(entry, player, bot, leg, now))
				{
					break;
				}
				if (ColdLife.rides(bot, life.travel().moveSpeed()) && (phantoms.livingMount(player, now) == PhantomManager.LIVING_MOUNT_BUSY))
				{
					break; // calling its strider (a cast), then mounting it; it walks on after if the strider cannot be ridden
				}
				if (walkToward(entry, player, leg.to(), now, ARRIVE_RANGE))
				{
					phantoms.livingDismount(player, now); // arrived: off the strider before the next stop (a town, a fight)
					// Arrived: close the leg now whatever its estimated time said, and take the next decision.
					bot.setLeg(new TravelLeg(leg.from(), leg.to(), leg.startAt(), Math.min(leg.endAt(), now)));
					step(entry, player, bot, life, now);
				}
				break;
			}
			case ColdLife.FISHING:
			{
				// Played out for whoever watches: the rod, the cast, the line; the catch is the paper trip's.
				final FishingSpots.Spot spot = FishingSpots.near(player.getX(), player.getY(), FISH_SPOT_RANGE);
				if (!leg.done(now))
				{
					// A trip a hot bot set off on starts where it stands: it walks to the spot first, and the timer starts on arrival.
					final Point stand = leg.to();
					if (!phantoms.isLivingFishing(player))
					{
						if ((HandoffPolicy.planarDistance(player.getX(), player.getY(), stand.x(), stand.y()) > ARRIVE_RANGE) && !walkToward(entry, player, stand, now, ARRIVE_RANGE))
						{
							if ((now - leg.startAt()) > FISH_WALK_LIMIT_MS)
							{
								bot.setLeg(TravelLeg.stay(stand, now, 0L)); // shortcut: a spot it cannot reach ends the trip as if fished there; upgrade to a fresh spot pick when that shows
							}
							break;
						}
						bot.setLeg(TravelLeg.stay(stand, now, leg.durationMs())); // arrived: the fishing time starts now (once, before the rod is out)
					}
					if (spot != null)
					{
						phantoms.livingFish(player, spot.baitX(), spot.baitY(), spot.baitZ(), now);
					}
					break;
				}
				phantoms.livingStopFishing(player);
				final BiConsumer<ColdBot, Long> done = _fishDone;
				if (done != null)
				{
					final long before = bot.getAdena();
					synchronized (bot)
					{
						done.accept(bot, now); // pays the lures and bags the fish, back in town
					}
					if (bot.getAdena() < before)
					{
						player.reduceAdena(ItemProcessType.NONE, (int) Math.min(Integer.MAX_VALUE, before - bot.getAdena()), null, false); // the live purse follows, capture reads it back
					}
				}
				entry._applied = null;
				break;
			}
			case ColdLife.IN_TOWN:
			{
				runErrands(entry, player, bot, life, now);
				// A live bot shops only once it has actually walked to the grocer and the gatekeeper (the timer is the
				// cold estimate; streets are longer than a straight line), with an overtime cap so it can never hang.
				final boolean ready = errandsDone(entry) && waitInTown(entry, player, bot, life, leg, now, false);
				if (leg.done(now) && (ready || (now > (leg.endAt() + ERRAND_OVERTIME_MS))))
				{
					step(entry, player, bot, life, now);
				}
				break;
			}
			case ColdLife.AFK:
			{
				// AFK in town: strolls off and sits down somewhere near the gatekeeper, and is back there when the break ends.
				final boolean ready = !strollsInTown(bot, life) || waitInTown(entry, player, bot, life, leg, now, true);
				if (leg.done(now) && (ready || (now > (leg.endAt() + ERRAND_OVERTIME_MS))))
				{
					step(entry, player, bot, life, now);
				}
				break;
			}
			case ColdLife.CLASS_MASTER:
			case ColdLife.TRAINER:
			case ColdLife.NEWBIE_GUIDE:
			case ColdLife.SIGNS_PRIEST:
			{
				// Walk up to the class master or trainer along the town's streets and stand in front of it; the change or lesson
				// happens in the step. Each bot has its own place before the NPC, so a crowd at one master does not queue in a line
				// along the street (FPC-333; this replaces the jump to the master).
				final GeoTerrain terrain = new GeoTerrain(player.getInstanceId());
				final Point front = frontSpot(seed(entry, bot), leg.to(), terrain);
				final boolean there = standingAt(player, front, terrain) || walkInTown(entry, player, bot, front, now, ERRAND_SPOT_RANGE);
				final boolean done = dwelled(entry, there, now);
				if (leg.done(now) && (done || (now > (leg.endAt() + ERRAND_OVERTIME_MS))))
				{
					// Out of time before it got there: a class change still happens at the master, never in the street (FPC-387).
					entry._masterSpot = (!there && ColdLife.CLASS_MASTER.equals(activity)) ? front : null;
					if (there && ColdLife.NEWBIE_GUIDE.equals(activity))
					{
						final boolean buffed = phantoms.livingNewbieBuffs(player, leg.to().x(), leg.to().y()); // the server casts the real buffs
						step(entry, player, bot, life, now);
						if (!buffed)
						{
							bot.setNewbieBuff(0L, 0); // the guide refused it: not counted as buffed
						}
						break;
					}
					step(entry, player, bot, life, now);
				}
				break;
			}
			default:
			{
				if (ColdLife.DEAD.equals(activity))
				{
					ClanHallPass.support(player, bot, System.currentTimeMillis()); // on this thread, one skill at a time per hall
				}
				// Casting the scroll, or paying the gatekeeper to the class master's town: stay put until the time is up.
				if (leg.done(now))
				{
					step(entry, player, bot, life, now);
				}
				break;
			}
		}
	}

	/**
	 * A live bot killed a monster a class quest hunt collects from: the runner rolls the quest drop on its row, as the cold sim does for a cold bot's kills
	 * (item 17C). Runs on the event thread, under the row's lock like the hot refresh.
	 * shortcut: the live character holds no real quest items and the quest scripts are not driven, upgrade by driving the scripts' QuestState for it.
	 * @param killer the player that killed it
	 * @param npcId the monster
	 */
	public void questKill(Player killer, int npcId)
	{
		final ColdLife.Context life = _life;
		if ((life == null) || (life.quests() == null) || (killer == null))
		{
			return;
		}
		for (HotEntry entry : _hot.values())
		{
			final ColdBot bot = entry._bot;
			if ((entry._player != killer) || (bot == null))
			{
				continue;
			}
			synchronized (bot)
			{
				if (_hot.get(bot.getId()) == entry)
				{
					final List<DecisionLog.Event> events = new ArrayList<>();
					ColdLife.questKills(bot, List.of(npcId), life, events);
					giveQuestReward(entry._player, bot);
					bot.getDecisions().addTick(System.currentTimeMillis(), events);
				}
			}
			return;
		}
	}

	/** Gives the live character the experience and SP a quest just gave its row, as a quest script does (Quest.addExpAndSp: the server's rates, levels, skills). */
	private static void giveQuestReward(Player player, ColdBot bot)
	{
		for (Map.Entry<Integer, Long> item : bot.takeQuestItems().entrySet())
		{
			if (ColdLife.STRIDER_ITEMS.contains(item.getKey()))
			{
				// Q421: Mimyu takes the Dragonflute (the bugle's id - 922) with its hatchling put away, then gives the bugle, which carries the pet's level and experience (syncPet).
				if ((player.getSummon() != null) && player.getSummon().isPet())
				{
					player.getSummon().unSummon(player);
				}
				if (player.getInventory().destroyItemByItemId(ItemProcessType.QUEST, item.getKey() - 922, 1, player, null) == null)
				{
					LOGGER.warning("LivingPopulation: " + bot.getName() + " has no Dragonflute " + (item.getKey() - 922) + " for the Dragon Bugle; the swap is skipped");
					continue; // no half swap: the live character keeps what it has, the next capture reads it back
				}
				player.getInventory().addItem(ItemProcessType.REWARD, item.getKey(), 1, player, null);
				bot.addQuestDone(421); // done only now that the swap happened (ColdLife.striderSwap leaves it to this step)
				bot.getDecisions().addTick(System.currentTimeMillis(), List.of(ColdLife.striderEvent(item.getKey())));
				syncPet(bot, player);
				continue;
			}
			player.getInventory().addItem(ItemProcessType.REWARD, item.getKey(), (int) Math.min(Integer.MAX_VALUE, item.getValue()), player, null); // a pet quest's collar or flute, a side quest's reward items and adena (the next capture puts them in the row)
		}
		final long[] reward = bot.takeQuestReward();
		if (reward != null)
		{
			Quest.addExpAndSp(player, reward[0], (int) Math.min(Integer.MAX_VALUE, reward[1]));
			if (bot.getSkills() == null)
			{
				bot.setSp(bot.getSp() + reward[1]); // capture reads the SP back only for a bot that tracks its skills
			}
		}
	}

	/** Runs one {@link ColdLife} decision on the row, then acts the change out on the live character. */
	private void step(HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		final PhantomManager phantoms = PhantomManager.getInstance();
		final List<DecisionLog.Event> dropLog = new ArrayList<>();
		if (ColdLife.dropUnwearable(bot, life.gear(), dropLog)) // before the snapshot below, so the live character is brought in line with the row
		{
			bot.getDecisions().addTick(now, dropLog);
		}
		final String before = (bot.getActivity() == null) ? ColdLife.HUNTING : bot.getActivity();
		final String townBefore = bot.getTown();
		final long adena = bot.getAdena();
		final long soulshots = bot.getSoulshots();
		final String potions = bot.encodePotions();
		final int arrowItem = bot.getArrowItem();
		final long arrows = bot.getArrows();
		final long escapes = bot.getEscapes();
		final int gearTier = bot.getGearTier();
		final int classId = bot.getClassId();
		final String skills = bot.getSkills();
		final String gear = bot.getGear();
		final String hennasBefore = bot.getHennas();

		final List<DecisionLog.Event> events = new ArrayList<>();
		final Map<Integer, Long> manorBefore = manorItemsOf(bot);
		ColdLife.advance(bot, now, 0L, life, events);
		final Map<Integer, Long> manorBought = manorItemsOf(bot);
		manorBought.replaceAll((id, count) -> count - manorBefore.getOrDefault(id, 0L));
		manorBought.values().removeIf(count -> count <= 0L);
		if (!manorBought.isEmpty())
		{
			phantoms.giveLivingCrystals(player, manorBought); // seeds and a Harvester bought on this town visit (the row paid; the supply sync below takes the adena off the character)
		}
		giveQuestReward(player, bot);
		mirrorSigns(bot, player); // a registration made at the priestess this step is real at once
		bot.getDecisions().addTick(now, events);

		final String after = (bot.getActivity() == null) ? ColdLife.HUNTING : bot.getActivity();
		final TravelLeg leg = bot.getLeg();
		boolean teleported = false;
		if (!after.equals(before))
		{
			entry._wyvern = 0; // a wyvern trip lasts one activity
			entry._townWalkTarget = null; // a new errand plans its own town walk
			// The break is over: the store closes before it stands up. A store staged in this very step for the break it starts now
			// (it went AFK or to rest and listed its goods at once) is kept: it opens when the character sits (FPC-471).
			final Staged fresh = _stores.get(bot.getId());
			if ((fresh == null) || fresh._live || !(ColdLife.AFK.equals(after) || ColdLife.RESTING.equals(after)))
			{
				closeLiveStore(bot, player);
			}
			standUp(player, entry);
			newVisit(entry, bot, life);
			if (ColdLife.ESCAPING.equals(before) || ColdLife.TO_TOWN.equals(before) || ColdLife.CRAFT_RETURN.equals(before) || ColdLife.DELIVERING.equals(before) || ColdLife.CRAFTING.equals(after) || (ColdLife.DEAD.equals(before) && player.isInsideZone(ZoneId.CLAN_HALL)))
			{
				// The cast is over, or the gatekeeper was paid: appear at the town's arrival point (the row already moved there).
				final Point arrival = arrivalSpot(bot, new Point(bot.getX(), bot.getY(), bot.getZ()));
				phantoms.livingTeleport(player, arrival.x(), arrival.y(), arrival.z());
				teleported = true;
			}
			switch (after)
			{
				case ColdLife.ESCAPING:
				{
					phantoms.setLivingIdle(player, true);
					phantoms.livingCastEscape(player, (int) Math.min(Integer.MAX_VALUE, (leg == null) ? 0L : leg.durationMs()));
					break;
				}
				case ColdLife.WALKING_TO_TOWN:
				{
					phantoms.setLivingIdle(player, true);
					break;
				}
				case ColdLife.CRAFTING:
				{
					phantoms.setLivingIdle(player, true);
					phantoms.livingSit(player, true); // sits on the isle while its materials turn into shots
					break;
				}
				case ColdLife.CRAFT_RETURN:
				{
					phantoms.setLivingIdle(player, true);
					phantoms.livingSit(player, false);
					phantoms.livingCastEscape(player, (int) Math.min(Integer.MAX_VALUE, (leg == null) ? 0L : leg.durationMs()));
					break;
				}
				case ColdLife.DELIVERING:
				{
					phantoms.setLivingIdle(player, true);
					break;
				}
				case ColdLife.AFK:
				{
					phantoms.setLivingIdle(player, true);
					if (!strollsInTown(bot, life))
					{
						phantoms.livingSit(player, true);
					}
					break;
				}
				case ColdLife.RESTING:
				case ColdLife.DEAD:
				{
					phantoms.setLivingIdle(player, true);
					phantoms.livingSit(player, true);
					recoverInHall(phantoms, player, bot);
					break;
				}
				case ColdLife.IN_TOWN:
				{
					phantoms.setLivingIdle(player, true);
					phantoms.livingSit(player, false);
					entry._errandStep = 0;
					entry._errandsAfter = now + Rnd.get(0, ERRAND_START_MAX_MS);
					entry._guideDone = false;
					entry._guideFrom = 0L;
					if (!teleported && (HandoffPolicy.planarDistance(player.getX(), player.getY(), bot.getX(), bot.getY()) > TELEPORT_START_RANGE))
					{
						// The row says the server threw it out of a Catacomb or Necropolis (its side was shut out): the body goes to the town too.
						final Point arrival = arrivalSpot(bot, new Point(bot.getX(), bot.getY(), bot.getZ()));
						phantoms.livingTeleport(player, arrival.x(), arrival.y(), arrival.z());
						teleported = true;
					}
					break;
				}
				case ColdLife.CLASS_MASTER:
				case ColdLife.TRAINER:
				case ColdLife.NEWBIE_GUIDE:
				case ColdLife.SIGNS_PRIEST:
				case ColdLife.TO_TOWN:
				{
					phantoms.setLivingIdle(player, true);
					phantoms.livingSit(player, false);
					break;
				}
				case ColdLife.MAMMON:
				{
					phantoms.livingSit(player, false);
					break;
				}
				case ColdLife.TO_ENTRANCE:
				case ColdLife.TO_ZONE:
				{
					phantoms.livingSit(player, false);
					if (ColdLife.walksOnFromHunt(before, after))
					{
						phantoms.setLivingIdle(player, true); // walking on to another area of its ground: the hunt AI must stop pulling it back to the old area's monsters
					}
					if ((townBefore != null) && (bot.getWalkedFrom() != null) && ColdLife.wantsWyvern(bot, townBefore, ThreadLocalRandom.current(), player.getInventory().getInventoryItemCount(BotMounts.WYVERN_CRYSTAL, -1))) // on foot only (walkedFrom is set by the way out of town, never for a gatekeeper), the live bag's crystals
					{
						entry._wyvern = 1; // a trip on foot from its castle town: it rides to the Wyvern Manager first
						entry._wyvernSince = now;
					}
					if (ColdLife.TO_ENTRANCE.equals(before) && ColdLife.TO_ZONE.equals(after) && (leg != null))
					{
						// The Dungeon Gatekeeper let it in: his free teleport to the landing inside (a few hundred units from the gate, but underground).
						phantoms.livingTeleport(player, leg.from().x(), leg.from().y(), leg.from().z());
						teleported = true;
						player.setIn7sDungeon(signsZone(life, bot)); // so the server's own ejection reaches it
					}
					else if ((leg != null) && teleportPending(player, leg))
					{
						final Town from = (townBefore == null) ? null : life.catalog().town(townBefore);
						if ((from != null) && (from.gatekeeper() != null))
						{
							// Paid a gatekeeper in town: it walks up to the gatekeeper first and teleports there (the live step).
							entry._gatekeeperTown = from.name();
							entry._gatekeeperSince = now;
						}
						else
						{
							// Paid a gatekeeper: teleport to the destination's arrival point, then walk to a hunting spot.
							final Point arrival = arrivalSpot(bot, leg.from());
							phantoms.livingTeleport(player, arrival.x(), arrival.y(), arrival.z());
							teleported = true;
							player.setIn7sDungeon(ColdLife.TO_ZONE.equals(after) && signsZone(life, bot)); // so the server's own ejection reaches it (not on the surface, on the way to the Dungeon Gatekeeper)
						}
					}
					break;
				}
				default:
				{
					phantoms.setLivingIdle(player, false); // arrived at its zone: hunt
					break;
				}
			}
			entry._applied = after;
			resetProgress(entry, now);
		}
		else if (ColdLife.IN_TOWN.equals(after))
		{
			entry._errandStep = ERRANDS_DONE; // could not afford a way on yet: waits by the gatekeeper
		}

		// A noble row makes a noble character (the Possessor quests finished cold or live).
		if (bot.isNoble() && !player.isNoble())
		{
			player.setNoble(true);
		}
		// Changed class at the class master: the live character takes the new class, its skills and its rotation.
		final Point masterSpot = entry._masterSpot;
		entry._masterSpot = null;
		if (classId != bot.getClassId())
		{
			if (masterSpot != null)
			{
				// The visit ran out of time on the way: it is put in front of the master first, so the class change effect
				// (stock setPlayerClass plays it) shows there and not wherever it got stuck (FPC-387).
				phantoms.livingTeleport(player, masterSpot.x(), masterSpot.y(), masterSpot.z());
				clearRoute(entry);
				entry._townWalkTarget = null;
				resetProgress(entry, now);
			}
			phantoms.livingSetClass(player, bot.getClassId(), SkillPlanner.decode(bot.getSkills()));
		}
		// Learned at its trainer: the live character gets the skills and pays the SP.
		if ((bot.getSkills() != null) && !bot.getSkills().equals(skills))
		{
			phantoms.livingSyncSkills(player, SkillPlanner.decode(bot.getSkills()), bot.getSp());
		}

		heroStep(player, bot, life, now);
		// Drew or lost symbols at the Symbol Maker or a class change: the live character wears what the row says.
		if (!bot.getHennas().equals(hennasBefore) && (life.hennas() != null) && !_pilots.contains(bot.getId())) // never on a real player's character
		{
			phantoms.livingSyncHennas(player, BotHennas.decode(bot.getHennas(), life.hennas()).stream().map(BotHennas.Dye::id).toList());
		}

		// Bought gear piece by piece: the live character puts on what the row now says it wears (the old pieces were sold).
		final boolean slots = (life.gear() != null) && (bot.getGear() != null);
		// Also when the row's weapon is the same as before but the live one is gone (a shadow weapon wore out and the same one was swapped for again).
		final Integer rowWeapon = slots ? LivingGear.decode(bot.getGear()).get(LivingGear.Slot.WEAPON) : null;
		if (slots && (!bot.getGear().equals(gear) || ((rowWeapon != null) && !rowWeapon.equals(phantoms.livingGearOf(player).get(LivingGear.Slot.WEAPON)))))
		{
			phantoms.livingWearGear(player, LivingGear.items(LivingGear.decode(bot.getGear())));
		}
		// Augmented at the Blacksmith (or its weapon was swapped for a new copy): the real weapon takes the row's augmentation, the server's own object.
		if (ColdLife.augmenting() && !_pilots.contains(bot.getId())) // a real player's weapon keeps what the player gave it
		{
			phantoms.livingAugment(player, bot.getAugWeapon(), bot.getAugId());
		}
		// Shopping, a gatekeeper fee or a new potion grade for its level: bring the live inventory in line with the row.
		final int gearTierNow = bot.getGearTier();
		if ((adena != bot.getAdena()) || (soulshots != bot.getSoulshots()) || !potions.equals(bot.encodePotions()) || (arrowItem != bot.getArrowItem()) || (arrows != bot.getArrows()) || (escapes != bot.getEscapes()) || (gearTier != gearTierNow))
		{
			final int step = _gearTierLevelStep;
			final int gearLevel = ((gearTierNow <= 0) || (step <= 0)) ? 0 : Math.min(bot.getLevel(), gearTierNow * step);
			// A whole-tier upgrade swaps the visible set; with gear kept per slot the pieces were put on above.
			phantoms.livingUseShot(player, bot.getShotItem()); // plain or blessed spiritshots, as it bought them
			phantoms.livingSyncSupplies(player, bot.getAdena(), gearLevel, !slots && (gearTier != gearTierNow), bot.getSoulshots(), bot.getPotionKinds(), bot.getArrowItem(), bot.getArrows(), bot.getEscapes());
		}
		// Done shopping in town (the town visit or the class master visit is over, see ColdLife.finishErrands): a bot with a
		// death penalty buys its Scroll: Recovery with the rest of its shopping (FPC-338), whichever NPCs it walked to on
		// the way (FPC-349). The row pays for it too, so the next supply sync does not hand the adena back.
		final Town shopTown = (townBefore == null) ? null : life.catalog().town(townBefore);
		if ((ColdLife.IN_TOWN.equals(before) || ColdLife.CLASS_MASTER.equals(before) || ColdLife.SIGNS_PRIEST.equals(before)) && (shopTown != null) && shopTown.hasGrocer())
		{
			final long purse = player.getAdena();
			if (phantoms.livingBuyRecoveryScroll(player))
			{
				bot.setAdena(Math.max(0L, bot.getAdena() - Math.max(0L, purse - player.getAdena())));
			}
			// Its pet's food for an hour of fighting and a revive scroll (bot pets): the row pays what the live purse paid.
			bot.setAdena(Math.max(0L, bot.getAdena() - phantoms.livingBuyPetFood(player)));
			// and the Beast Farm spices when it hunts there and they pay (ColdLife.spicesToBuy, the rule the cold bot follows): the row pays what the purse paid.
			bot.setAdena(Math.max(0L, bot.getAdena() - phantoms.livingBuySpices(player, ColdLife.spicesToBuy(bot, life, phantoms.spicePrice()))));
		}
		mirrorProofs(bot, player); // the town visit may have exchanged or spent them at the Fishing Guild member
		if (teleported)
		{
			clearRoute(entry); // a route planned before the teleport starts somewhere else
			entry._townWalkTarget = null;
			// Teleported away from whoever was watching: let the next scan cool it at once if nobody is near the new spot.
			entry._lastNearAt = 0L;
		}
	}

	/**
	 * A castle lord's wyvern trip, one tick: on its strider to the Wyvern Manager of its castle, the script's own rent (it takes the crystals from the live
	 * bag and the capture reads them back, so the row is not charged), then straight to the end of the leg by air. Any refusal, a missing manager or a timeout
	 * drops the trip with nothing paid, and the plain walk goes on.
	 * @return whether the trip used this tick (false: walk on as usual, also at the end of the flight)
	 */
	private boolean wyvernTrip(HotEntry entry, Player player, ColdBot bot, TravelLeg leg, long now)
	{
		final PhantomManager phantoms = PhantomManager.getInstance();
		if (entry._wyvern == 2)
		{
			if (!player.isMounted())
			{
				entry._wyvern = 0; // down (landed, or its feed ran out and the server landed it)
				return false;
			}
			if ((HandoffPolicy.planarDistance(player.getX(), player.getY(), leg.to().x(), leg.to().y()) <= ARRIVE_RANGE) || ((now - entry._wyvernSince) > WYVERN_FLIGHT_MS))
			{
				phantoms.livingDismount(player, now); // landing: the hands back, the bugle stays in the bag; the server may refuse (elevation), so it is asked every tick until it is down
				if (!player.isMounted())
				{
					entry._wyvern = 0;
					return false;
				}
			}
			if (!player.isMoving())
			{
				phantoms.livingFlyTo(player, leg.to().x(), leg.to().y(), leg.to().z()); // on to the end of the leg, which is also where a refused landing comes down
			}
			return true;
		}
		if (!ClanHooks.wyvernOpen(bot))
		{
			entry._wyvern = 0; // a siege began, or the Dusk seal: the script would refuse it, and so do we
			return false;
		}
		final org.l2jmobius.gameserver.model.actor.Npc manager = ((now - entry._wyvernSince) > WYVERN_ERRAND_MS) ? null : phantoms.livingWyvernManager(player);
		final int ride = (manager == null) ? PhantomManager.LIVING_MOUNT_NO : phantoms.livingMount(player, now);
		if (ride == PhantomManager.LIVING_MOUNT_BUSY)
		{
			return true;
		}
		if (ride == PhantomManager.LIVING_MOUNT_NO)
		{
			entry._wyvern = 0; // no manager in reach, no strider to ride, or out of time
			return false;
		}
		if (!walkToward(entry, player, new Point(manager.getX(), manager.getY(), manager.getZ()), now, WYVERN_TALK_RANGE))
		{
			return true;
		}
		clearRoute(entry);
		if (phantoms.livingRentWyvern(player, manager))
		{
			entry._wyvern = 2;
			entry._wyvernSince = now;
			return true;
		}
		entry._wyvern = 0; // refused (a siege, the Dusk seal, no crystals left): nothing was taken
		return false;
	}

	/**
	 * In town: walk to each stop of this visit in turn (the grocer or other shops, masters and trainers, in its own order,
	 * then the gatekeeper), standing a while at each before the gatekeeper (FPC-349). What it buys and sells is settled at
	 * the end of the visit, wherever it walked.
	 */
	/**
	 * An Olympiad hero among the live bots: the stock Hero list decides (the cold Olympiad feeds the nobles records it picks from). A hero of the
	 * month claims the status as a player does at the Monument of Heroes (stock claimHero: skills, aura, clan reputation), the row takes the weapon
	 * of its class and the gear sync below puts it on; when the period ends the stock code has taken the status and the weapon off the character
	 * and the row loses it. Now and then a hero speaks in the hero channel. Game thread, under the bot's monitor. Not for a bot on its subclass.
	 * shortcut: no walk to a Monument; the hero channel ignores the faction chat split; the shout beat is shared and stays set while no hero exists, so the
	 * first hero after a gap may shout at once; the main class's weapon of a bot that lost the status on its subclass goes when it is back on the main.
	 */
	private void heroStep(Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		if (!ColdHeroes.enabled() || (life.gear() == null) || _pilots.contains(bot.getId()))
		{
			return; // BotHeroes off, or a player's own character on autopilot claims at the Monument itself
		}
		int state = org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.heroState(player.getObjectId());
		if (bot.isOnSub())
		{
			// Not made hero on its subclass, but a period's end still takes status and weapon away (else the row keeps asking for a weapon the character cannot wear).
			if (state == ColdHeroes.NONE)
			{
				if (player.isHero())
				{
					PhantomManager.getInstance().livingSetHero(player, false);
				}
				final String lost = ColdHeroes.sync(bot, state, life.gear());
				if (lost != null)
				{
					LOGGER.info("LivingPopulation: " + bot.getName() + " (live): " + lost);
					bot.getDecisions().add(now, "hero", lost);
				}
			}
			return;
		}
		if (state == ColdHeroes.UNCLAIMED && !bot.isNoble())
		{
			return;
		}
		if (state == ColdHeroes.UNCLAIMED)
		{
			org.l2jmobius.gameserver.model.olympiad.Hero.getInstance().claimHero(player);
			state = ColdHeroes.HERO;
			LOGGER.info("LivingPopulation: " + bot.getName() + " (live) claimed the hero status");
			bot.getDecisions().add(now, "hero", "Claimed the hero status at the Monument of Heroes");
		}
		if (player.isHero() != (state == ColdHeroes.HERO))
		{
			PhantomManager.getInstance().livingSetHero(player, state == ColdHeroes.HERO);
		}
		final String change = ColdHeroes.sync(bot, state, life.gear());
		if (change != null)
		{
			LOGGER.info("LivingPopulation: " + bot.getName() + " (live): " + change);
			bot.getDecisions().add(now, "hero", change);
		}
		if (state == ColdHeroes.HERO)
		{
			final long base = Math.max(5, org.l2jmobius.gameserver.config.custom.FakePlayersConfig.FAKE_PLAYER_AMBIENT_SHOUT_INTERVAL_SECONDS) * 1000L;
			final java.util.Random dice = ThreadLocalRandom.current();
			if (ColdHeroes.shoutDue(System.currentTimeMillis(), base, dice)) // real time, as the ambient shouts are paced; one beat for every hero
			{
				PhantomManager.getInstance().livingHeroShout(player, ColdHeroes.shoutLine(dice));
			}
		}
	}

	private void runErrands(HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		final Town town = life.catalog().town(bot.getTown());
		if ((town == null) || errandsDone(entry) || (now < entry._errandsAfter))
		{
			return;
		}
		// A bot that is due the Newbie Helper's buffs goes to the guide first: the real supportmagic bypass on the real NPC.
		final boolean guide = !entry._guideDone && (entry._errandStep == 0) && (town.newbieGuide() != null) && ColdLife.newbieDue(bot, now);
		if (!guide)
		{
			entry._guideDone = true;
		}
		if (guide && (entry._guideFrom == 0L))
		{
			entry._guideFrom = now;
		}
		final Point stop = guide ? town.newbieGuide() : entry._errands.get(entry._errandStep);
		// Its own spot in front of the NPC; once near that spot it is also there when it stands still.
		final GeoTerrain terrain = new GeoTerrain(player.getInstanceId());
		final Point spot = frontSpot(seed(entry, bot), stop, terrain);
		if (onRoof(player, stop, terrain))
		{
			// Up on a roof near the shops (an older walk ended up there): back down at its spot, like a stuck walk.
			PhantomManager.getInstance().livingTeleport(player, spot.x(), spot.y(), spot.z());
			clearRoute(entry);
			entry._townWalkTarget = null;
			resetProgress(entry, now);
			return;
		}
		final boolean standingNear = standingAt(player, spot, terrain);
		// Along the town's streets (an arrival point can be thousands of units from the shops, as in the Dwarven Village).
		// It stands its while at each stop; at the gatekeeper the wait in town takes over.
		final boolean there = standingNear || walkInTown(entry, player, bot, spot, now, ERRAND_SPOT_RANGE);
		if (there && (stop.equals(town.gatekeeper()) || dwelled(entry, true, now)))
		{
			if (guide)
			{
				final List<DecisionLog.Event> events = new ArrayList<>();
				if (PhantomManager.getInstance().livingNewbieBuffs(player, stop.x(), stop.y()))
				{
					ColdLife.finishNewbieGuide(bot, now, life, events); // the guide was there and cast its buffs
				}
				else
				{
					events.add(new DecisionLog.Event(null, "Found no Newbie Guide in " + bot.getTown())); // not spawned: it is not counted as buffed
				}
				bot.getDecisions().addTick(now, events);
				entry._guideDone = true;
				// The cold town timer has no guide stop in it: add the time this one took, so the shops after it still get walked to.
				final TravelLeg leg = bot.getLeg();
				if (leg != null)
				{
					bot.setLeg(new TravelLeg(leg.from(), leg.to(), leg.startAt(), leg.endAt() + (now - entry._guideFrom)));
				}
			}
			else
			{
				entry._errandStep++;
			}
			entry._dwellUntil = 0L;
			resetProgress(entry, now);
		}
	}

	/** @return whether the live bot has been to every stop of its town visit */
	private static boolean errandsDone(HotEntry entry)
	{
		return entry._errandStep >= entry._errands.size();
	}

	/** @return whether the bot is in a town with a gatekeeper, where it strolls about while it waits instead of standing still */
	private static boolean strollsInTown(ColdBot bot, ColdLife.Context life)
	{
		final Town town = (bot.getTown() == null) ? null : life.catalog().town(bot.getTown());
		return (town != null) && (town.gatekeeper() != null);
	}

	/** @return the town's class masters and trainers (guild masters), each once */
	private static List<Point> guildNpcs(Town town)
	{
		final Set<Point> npcs = new LinkedHashSet<>(town.masters().values());
		npcs.addAll(town.trainers().values());
		return new ArrayList<>(npcs);
	}

	/**
	 * A member of a living clan recovering from a death in the town its clan's hall is in recovers in the hall: it goes in and sits; the hall's support
	 * buffs come from the chamberlain, one at a time, while it stays (the step's DEAD case, ClanHallPass.support). The cold stay was already shortened by the hall's regeneration (ClanHooks.recoverMs). It is
	 * taken back to the town's arrival point when the stay ends (the hall's doors are shut).
	 */
	private static void recoverInHall(PhantomManager phantoms, Player player, ColdBot bot)
	{
		if (!ColdLife.DEAD.equals(bot.getActivity()))
		{
			return;
		}
		final Location spot = ClanHallPass.spot(bot);
		if (spot == null)
		{
			return;
		}
		if (!player.isInsideZone(ZoneId.CLAN_HALL))
		{
			phantoms.livingTeleport(player, spot.getX(), spot.getY(), spot.getZ());
			phantoms.livingSit(player, true);
		}
	}

	/** @return whether the leg starts far from the character: a gatekeeper trip it has not teleported on yet */
	private static boolean teleportPending(Player player, TravelLeg leg)
	{
		return HandoffPolicy.planarDistance(player.getX(), player.getY(), leg.from().x(), leg.from().y()) > TELEPORT_START_RANGE;
	}

	/** At the gatekeeper on its way out of town: teleports to the destination's arrival point, then walks to its hunting spot. */
	private static void teleportOut(HotEntry entry, Player player, ColdBot bot, TravelLeg leg)
	{
		final Point arrival = arrivalSpot(bot, leg.from());
		PhantomManager.getInstance().livingTeleport(player, arrival.x(), arrival.y(), arrival.z());
		entry._gatekeeperTown = null;
		clearRoute(entry);
		entry._townWalkTarget = null;
		// Teleported away from whoever was watching: let the next scan cool it at once if nobody is near the new spot.
		entry._lastNearAt = 0L;
	}

	/** @return the seed of this bot's spots on this town visit: its own, and new on every visit */
	private static long seed(HotEntry entry, ColdBot bot)
	{
		return bot.getId() ^ entry._visitSeed;
	}

	/**
	 * Starts a new town visit (or errand) for the live character: new spots of its own at the NPCs and along the walks, so
	 * it does not stand in the same place every visit, and in town the NPCs it visits this time, in its own order.
	 */
	private static void newVisit(HotEntry entry, ColdBot bot, ColdLife.Context life)
	{
		entry._visitSeed = Rnd.nextLong();
		entry._errandsAfter = 0L;
		entry._dwellUntil = 0L;
		entry._loiterSpot = null;
		entry._loiterUntil = 0L;
		entry._gatekeeperTown = null;
		final Town town = (bot.getTown() == null) ? null : life.catalog().town(bot.getTown());
		entry._errands = ColdLife.IN_TOWN.equals(bot.getActivity()) ? TownErrands.plan(town, ThreadLocalRandom.current()) : List.of();
	}

	/** @return whether a bot at its place has stood there its while: a random 5 to 40 seconds from when it got there */
	private static boolean dwelled(HotEntry entry, boolean there, long now)
	{
		if (!there)
		{
			return false;
		}
		if (entry._dwellUntil == 0L)
		{
			entry._dwellUntil = now + Rnd.get(DWELL_MIN_MS, DWELL_MAX_MS);
		}
		return now >= entry._dwellUntil;
	}

	/** Stands the character up if it sat down while it strolled about town. */
	private static void standUp(Player player, HotEntry entry)
	{
		if (entry._loiterSat)
		{
			PhantomManager.getInstance().livingSit(player, false);
			entry._loiterSat = false;
		}
	}

	/**
	 * A live bot that has done its errands and waits in town (AFK, or no way on it can afford yet). With a long wait ahead
	 * it strolls between places near the gatekeeper, staying a while at each and sitting down at some (AFK: it sits at the
	 * first one), and it is back at its own spot at the gatekeeper before the wait is over. A short wait it spends there.
	 * @return whether it stands at its spot at the gatekeeper and has stood there its while, so it may go on
	 */
	private boolean waitInTown(HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, TravelLeg leg, long now, boolean afk)
	{
		final Town town = (bot.getTown() == null) ? null : life.catalog().town(bot.getTown());
		if ((town == null) || (town.gatekeeper() == null))
		{
			return true;
		}
		final GeoTerrain terrain = new GeoTerrain(player.getInstanceId());
		final long left = leg.endAt() - now;
		final boolean stood = afk || ((entry._dwellUntil > 0L) && (now >= entry._dwellUntil));
		if ((entry._loiterSpot == null) && stood && (left > LOITER_START_MS))
		{
			entry._loiterSpot = afk ? afkSpot(entry, player, bot, town, terrain) : loiterSpot(entry, player, bot, town, terrain);
			entry._loiterSince = now;
			entry._loiterUntil = 0L;
		}
		if (entry._loiterSpot != null)
		{
			if (left > LOITER_RETURN_MS)
			{
				final boolean arrived = standingAt(player, entry._loiterSpot, terrain) || walkInTown(entry, player, bot, entry._loiterSpot, now, ERRAND_SPOT_RANGE);
				if (arrived && (entry._loiterUntil == 0L))
				{
					entry._loiterUntil = afk ? Math.min(leg.endAt() - LOITER_RETURN_MS, now + Rnd.get(AFK_STAY_MIN_MS, AFK_STAY_MAX_MS)) : (now + Rnd.get(LOITER_STAY_MIN_MS, LOITER_STAY_MAX_MS));
					if (afk || (Rnd.get(100) < LOITER_SIT_PERCENT))
					{
						PhantomManager.getInstance().livingSit(player, true);
						entry._loiterSat = true;
					}
				}
				else if ((arrived && (now >= entry._loiterUntil)) || (!arrived && ((now - entry._loiterSince) > LOITER_STAY_MAX_MS)))
				{
					standUp(player, entry);
					entry._loiterSpot = null; // on to the next place (or one it could not get to): picked on the next tick
				}
				return false;
			}
			standUp(player, entry);
			entry._loiterSpot = null;
			entry._dwellUntil = 0L; // back at the gatekeeper it stands its while again
		}
		final Point spot = frontSpot(seed(entry, bot), town.gatekeeper(), terrain);
		final boolean there = standingAt(player, spot, terrain) || walkInTown(entry, player, bot, spot, now, ERRAND_SPOT_RANGE);
		return dwelled(entry, there, now);
	}

	/**
	 * @return a street point of the town's walks near its gatekeeper for an AFK bot to hang out at (FPC-389): away from where it
	 *         stands and from the other live bots' spots; the usual waiting places when the town has no such point
	 */
	private Point afkSpot(HotEntry entry, Player player, ColdBot bot, Town town, GeoTerrain terrain)
	{
		final List<Point> taken = new ArrayList<>();
		for (HotEntry other : _hot.values())
		{
			final Point spot = other._loiterSpot;
			if ((other != entry) && (spot != null))
			{
				taken.add(spot);
			}
		}
		final long seed = seed(entry, bot);
		final List<Point> free = new ArrayList<>();
		final List<Point> any = new ArrayList<>();
		for (Point point : _townWalks.pointsNear(town.name(), town.gatekeeper(), AFK_LOITER_RANGE))
		{
			final Point place = loosen(seed + any.size(), List.of(point), terrain).get(0);
			if (HandoffPolicy.planarDistance(player.getX(), player.getY(), place.x(), place.y()) <= ERRAND_RANGE)
			{
				continue; // where it stands now: it strolls on
			}
			any.add(place);
			if (taken.stream().noneMatch(t -> HandoffPolicy.planarDistance(t.x(), t.y(), place.x(), place.y()) < AFK_SPACING))
			{
				free.add(place);
			}
		}
		if (!free.isEmpty())
		{
			return free.get(Rnd.get(free.size()));
		}
		return any.isEmpty() ? loiterSpot(entry, player, bot, town, terrain) : any.get(Rnd.get(any.size()));
	}

	/**
	 * @return a place near the town's gatekeeper for a waiting bot to stroll to: a street point of the town's walks, or
	 *         its own spot in front of the grocer or a class master, not where it stands now
	 */
	private Point loiterSpot(HotEntry entry, Player player, ColdBot bot, Town town, GeoTerrain terrain)
	{
		final Point gatekeeper = town.gatekeeper();
		final long seed = seed(entry, bot);
		final List<Point> places = new ArrayList<>();
		for (Point point : _townWalks.pointsNear(town.name(), gatekeeper, LOITER_RANGE))
		{
			places.add(loosen(seed + places.size(), List.of(point), terrain).get(0));
		}
		final List<Point> npcs = guildNpcs(town);
		if (town.grocer() != null)
		{
			npcs.add(town.grocer());
		}
		for (Point npc : npcs)
		{
			if (HandoffPolicy.planarDistance(npc.x(), npc.y(), gatekeeper.x(), gatekeeper.y()) <= LOITER_RANGE)
			{
				places.add(frontSpot(seed + places.size(), npc, terrain));
			}
		}
		final List<Point> away = new ArrayList<>();
		for (Point place : places)
		{
			if (HandoffPolicy.planarDistance(player.getX(), player.getY(), place.x(), place.y()) > ERRAND_RANGE)
			{
				away.add(place);
			}
		}
		if (away.isEmpty())
		{
			return frontSpot(Rnd.nextLong(), gatekeeper, terrain); // nothing else near: another place at the gatekeeper
		}
		return away.get(Rnd.get(away.size()));
	}

	/**
	 * Walks a live bot to a spot in town along the town's street walks ({@link TownWalks}): to the walk point nearest the
	 * spot, then the last short stretch to the spot itself. A town without walks, or a bot too far from them, walks
	 * straight there as before. While on a walk a stuck bot is never placed ahead: a placement inside a town can land it
	 * behind a wall or outside the town wall, so it plans the stretch again instead (the errand overtime still moves it on).
	 * @return whether it has arrived at the spot
	 */
	private boolean walkInTown(HotEntry entry, Player player, ColdBot bot, Point target, long now, double arriveRange)
	{
		return walkInTown(entry, player, bot, bot.getTown(), target, now, arriveRange);
	}

	/**
	 * As {@link #walkInTown(HotEntry, Player, ColdBot, Point, long, double)}, on the walks of a given town (a bot leaving
	 * town no longer has one on its row).
	 */
	private boolean walkInTown(HotEntry entry, Player player, ColdBot bot, String townName, Point target, long now, double arriveRange)
	{
		// Planned once per spot; while there is no walk yet (the bot is still far from the town's walks, as from the Dwarven
		// Village arrival point) it is planned again every few seconds as the bot comes closer.
		if (!target.equals(entry._townWalkTarget) || (((entry._townWalk == null) || entry._townWalk.isEmpty()) && ((now - entry._townWalkPlannedAt) >= TOWN_WALK_REPLAN_MS)))
		{
			entry._townWalkTarget = target;
			entry._townWalkPlannedAt = now;
			final GeoTerrain terrain = new GeoTerrain(player.getInstanceId());
			entry._townWalk = loosen(seed(entry, bot), _townWalks.route(townName, new Point(player.getX(), player.getY(), player.getZ()), target, point -> clearWay(terrain, point, target), seed(entry, bot)), terrain);
			entry._townWalkIndex = 0;
			// Now and then it stops for a moment at a point along the way.
			entry._townWalkPause = ((entry._townWalk.size() >= 3) && (Rnd.get(100) < WALK_PAUSE_PERCENT)) ? Rnd.get(1, entry._townWalk.size() - 2) : -1;
			entry._townWalkPauseUntil = 0L;
		}
		final List<Point> walk = entry._townWalk;
		final boolean onWalk = (walk != null) && !walk.isEmpty();
		while (onWalk && (entry._townWalkIndex < walk.size()))
		{
			if (!walkToward(entry, player, walk.get(entry._townWalkIndex), now, ROUTE_POINT_RANGE, false))
			{
				return false;
			}
			if (entry._townWalkIndex == entry._townWalkPause)
			{
				if (entry._townWalkPauseUntil == 0L)
				{
					entry._townWalkPauseUntil = now + Rnd.get(WALK_PAUSE_MIN_MS, WALK_PAUSE_MAX_MS);
				}
				if (now < entry._townWalkPauseUntil)
				{
					return false;
				}
				entry._townWalkPause = -1;
			}
			entry._townWalkIndex++;
		}
		return walkToward(entry, player, target, now, arriveRange, !onWalk);
	}

	/**
	 * @return whether a character has a short way from one point to the other: close enough, and walkable straight or
	 *         along a path at most half as long again as the straight line (a way round a corner or a counter, not round
	 *         the whole building to a door on its far side)
	 */
	private static boolean clearWay(GeoTerrain terrain, Point from, Point to)
	{
		final double straight = HandoffPolicy.planarDistance(from.x(), from.y(), to.x(), to.y());
		if (straight > CLEAR_WAY_RANGE)
		{
			return false;
		}
		if (terrain.canWalk(from.x(), from.y(), from.z(), to.x(), to.y(), to.z()))
		{
			return true;
		}
		final List<GeoLocation> path = PathFinding.getInstance().findPath(from.x(), from.y(), from.z(), to.x(), to.y(), to.z(), terrain._instanceId, true);
		if ((path == null) || (path.size() < 2))
		{
			return false;
		}
		double length = 0;
		int x = from.x();
		int y = from.y();
		for (GeoLocation step : path)
		{
			length += HandoffPolicy.planarDistance(x, y, step.getX(), step.getY());
			x = step.getX();
			y = step.getY();
		}
		return length <= ((straight * CLEAR_WAY_DETOUR) + 100);
	}

	/** @return whether a standing character counts as at its spot: near it, on its level, and with no wall between */
	private static boolean standingAt(Player player, Point spot, LivingRoute.Terrain terrain)
	{
		return !player.isMoving() && (HandoffPolicy.planarDistance(player.getX(), player.getY(), spot.x(), spot.y()) <= ERRAND_RANGE) && (Math.abs(player.getZ() - spot.z()) <= ROOF_RISE) && terrain.canWalk(player.getX(), player.getY(), player.getZ(), spot.x(), spot.y(), spot.z());
	}

	/**
	 * @return the walk with each point moved up to {@link #WALK_SPREAD} in a direction of the bot's own, so bots on one
	 *         walk go along the street loosely side by side instead of in single file over the same points; a moved point
	 *         that leaves the street (another level, water, or not walkable from the walk point) stays where it was
	 */
	static List<Point> loosen(long seed, List<Point> walk, LivingRoute.Terrain terrain)
	{
		if (walk.isEmpty())
		{
			return walk;
		}
		final List<Point> out = new ArrayList<>(walk.size());
		for (int i = 0; i < walk.size(); i++)
		{
			final Point point = walk.get(i);
			final long mixed = ((seed * 0x9E3779B97F4A7C15L) + (i * 0xC2B2AE3D27D4EB4FL)) ^ (seed >>> 17);
			final double angle = ((mixed >>> 11) & 0xFFFF) * ((2 * Math.PI) / 0x10000);
			final double radius = (((mixed >>> 33) & 0xFF) / 255.0) * WALK_SPREAD;
			final int x = (int) Math.round(point.x() + (Math.cos(angle) * radius));
			final int y = (int) Math.round(point.y() + (Math.sin(angle) * radius));
			if (terrain.known(x, y))
			{
				final int z = terrain.height(x, y, point.z());
				if ((Math.abs(z - point.z()) <= FRONT_LEVEL_RANGE) && !terrain.water(x, y, z) && terrain.canWalk(point.x(), point.y(), point.z(), x, y, z))
				{
					out.add(new Point(x, y, z));
					continue;
				}
			}
			out.add(point);
		}
		return out;
	}

	/**
	 * @return where a bot stands at a town NPC: in front of it, on the side it faces (its spawn heading), at its own place
	 *         to the side and at its own depth so several bots stand spread before the counter; the first distance in
	 *         front with street under it, from the bot's own start, is used. An NPC without a known heading, or with no street in front, falls back to
	 *         {@link #errandSpot}.
	 */
	private static Point frontSpot(long seed, Point stop, LivingRoute.Terrain terrain)
	{
		final int heading = stopHeading(stop);
		if ((heading < 0) || !terrain.known(stop.x(), stop.y()))
		{
			return errandSpot(seed, stop, terrain);
		}
		final double angle = heading * ((2 * Math.PI) / 0x10000);
		final long mixed = (seed * 0x9E3779B97F4A7C15L) ^ (seed >>> 17);
		final double side = (((((mixed >>> 11) & 0xFF) / 255.0) * 2) - 1) * FRONT_SIDE_SPREAD;
		final int start = (int) ((mixed >>> 23) % FRONT_DEPTHS);
		for (int index = 0; index < FRONT_DISTANCES.length; index++)
		{
			final int distance = FRONT_DISTANCES[(index < FRONT_DEPTHS) ? ((start + index) % FRONT_DEPTHS) : index];
			final int x = (int) Math.round(stop.x() + (Math.cos(angle) * distance));
			final int y = (int) Math.round(stop.y() + (Math.sin(angle) * distance));
			if (!terrain.known(x, y))
			{
				continue;
			}
			final int z = terrain.height(x, y, stop.z());
			if ((Math.abs(z - stop.z()) > FRONT_LEVEL_RANGE) || terrain.water(x, y, z))
			{
				continue;
			}
			// Its own place along the counter: full step to its side, the same on the other side, then smaller steps, or
			// the middle, whichever stays on the street.
			for (double share : FRONT_SIDE_SHARES)
			{
				final int sx = (int) Math.round(x - (Math.sin(angle) * side * share));
				final int sy = (int) Math.round(y + (Math.cos(angle) * side * share));
				if (!terrain.known(sx, sy))
				{
					continue;
				}
				final int sz = terrain.height(sx, sy, z);
				if ((Math.abs(sz - stop.z()) <= FRONT_LEVEL_RANGE) && !terrain.water(sx, sy, sz) && terrain.canWalk(x, y, z, sx, sy, sz) && terrain.canWalk(sx, sy, sz, x, y, z))
				{
					return new Point(sx, sy, sz);
				}
			}
			return new Point(x, y, z);
		}
		return errandSpot(seed, stop, terrain);
	}

	/** @return the spawn heading of the NPC standing at a town stop (looked up once per stop), or -1 when none is known */
	private static int stopHeading(Point stop)
	{
		return STOP_HEADINGS.computeIfAbsent(stop, point ->
		{
			for (Set<Spawn> spawns : SpawnTable.getInstance().getSpawnTable().values())
			{
				for (Spawn spawn : spawns)
				{
					if ((Math.abs(spawn.getX() - point.x()) <= 16) && (Math.abs(spawn.getY() - point.y()) <= 16) && (Math.abs(spawn.getZ() - point.z()) <= 64))
					{
						final int heading = spawn.getHeading();
						return ((heading >= 0) && (heading < 0x10000)) ? heading : -1;
					}
				}
			}
			return -1;
		});
	}

	/**
	 * @return where around a town errand stop this bot stands: the same spot every visit, at its own angle and distance
	 *         from the stop, on the street. A spot on a roof or a wall top (no street layer under it) or in water is
	 *         turned a further eighth around, up to eight times, and when none fits the bot stands at the stop itself.
	 */
	static Point errandSpot(long seed, Point stop, LivingRoute.Terrain terrain)
	{
		final long mixed = (seed * 0x9E3779B97F4A7C15L) ^ (seed >>> 17);
		final double angle = ((mixed >>> 11) & 0xFFFF) * ((2 * Math.PI) / 0x10000);
		final double radius = ERRAND_SPREAD_MIN + ((((mixed >>> 33) & 0xFF) / 255.0) * (ERRAND_SPREAD_MAX - ERRAND_SPREAD_MIN));
		if (!terrain.known(stop.x(), stop.y()))
		{
			return new Point((int) Math.round(stop.x() + (Math.cos(angle) * radius)), (int) Math.round(stop.y() + (Math.sin(angle) * radius)), stop.z());
		}
		for (int attempt = 0; attempt < 8; attempt++)
		{
			final double turn = angle + (attempt * (Math.PI / 4));
			final int x = (int) Math.round(stop.x() + (Math.cos(turn) * radius));
			final int y = (int) Math.round(stop.y() + (Math.sin(turn) * radius));
			if (!terrain.known(x, y))
			{
				continue;
			}
			final int z = terrain.height(x, y, stop.z());
			if ((Math.abs(z - stop.z()) <= ROOF_RISE) && !terrain.water(x, y, z))
			{
				return new Point(x, y, z);
			}
		}
		return new Point(stop.x(), stop.y(), terrain.height(stop.x(), stop.y(), stop.z()));
	}

	/**
	 * @return whether the character stands on a roof near an errand stop: well above the stop, with a street layer at the
	 *         stop's height under it (an upper street, as in Rune, has none, so it never counts)
	 */
	static boolean onRoof(Player player, Point stop, LivingRoute.Terrain terrain)
	{
		if ((player.getZ() - stop.z()) <= ROOF_RISE)
		{
			return false;
		}
		if ((HandoffPolicy.planarDistance(player.getX(), player.getY(), stop.x(), stop.y()) > ROOF_CHECK_RANGE) || !terrain.known(player.getX(), player.getY()))
		{
			return false;
		}
		return Math.abs(terrain.height(player.getX(), player.getY(), stop.z()) - stop.z()) <= ROOF_RISE;
	}

	/**
	 * @return whether a move or a placement at this point would lift the character up a wall: a point that is more than
	 *         a roof's height above it and closer than it is high, which no slope or stair climbs
	 */
	private static boolean upWall(Player player, LivingRoute.Terrain terrain, int x, int y, int z)
	{
		final int rise = terrain.height(x, y, z) - player.getZ();
		return (rise > ROOF_RISE) && (rise > HandoffPolicy.planarDistance(player.getX(), player.getY(), x, y));
	}

	/**
	 * Keeps the live character walking toward a target the way a player would: along a route planned around water and
	 * over bridges ({@link LivingRoute}), one stretch at a time, the engine's pathfinding handling each short stretch. A
	 * long walk is planned in pieces. Where there is no terrain data to plan on, the old walk is used: a target close
	 * enough is walked to directly, a far one one waypoint at a time on the straight heading or headings to either side. A
	 * walk that stops gaining ground is planned again, and if it stays stuck the character is placed at its next waypoint
	 * (never in water) and carries on.
	 * @param arriveRange how close counts as there
	 * @return whether it has arrived
	 */
	private boolean walkToward(HotEntry entry, Player player, Point target, long now, double arriveRange)
	{
		return walkToward(entry, player, target, now, arriveRange, true);
	}

	/**
	 * As {@link #walkToward(HotEntry, Player, Point, long, double)}.
	 * @param mayHop whether a walk that stays stuck may place the character ahead (never inside a town walk)
	 */
	private boolean walkToward(HotEntry entry, Player player, Point target, long now, double arriveRange, boolean mayHop)
	{
		final double distance = HandoffPolicy.planarDistance(player.getX(), player.getY(), target.x(), target.y());
		if (distance <= arriveRange)
		{
			final ZoneCatalog.Underground below = overDungeonTarget(player, target);
			if (below != null)
			{
				// Right over a point in a dungeon under the surface (FPC-488): on the land or the sea floor above it, not in
				// it. Walking on would not get it down, and it hunted up there before: it is put on the target's floor.
				PhantomManager.getInstance().livingTeleport(player, target.x(), target.y(), target.z());
			}
			clearRoute(entry);
			return true;
		}
		if (!target.equals(entry._routeTarget))
		{
			clearRoute(entry);
			entry._routeTarget = target;
			resetProgress(entry, now);
		}
		if (PhantomManager.isLivingUnderAttack(player))
		{
			resetProgress(entry, now); // held up by a fight, not by the terrain: never hop it away mid-fight
			entry._route = null; // a fight moves it off its route: plan again from where it ends
			return false;
		}
		final GeoTerrain terrain = new GeoTerrain(player.getInstanceId());
		if ((entry._route == null) && !entry._routeFailed)
		{
			entry._route = LivingRoute.plan(terrain, new Point(player.getX(), player.getY(), player.getZ()), target);
			// A partial plan (its coarse grid found no way through, as through a shop's narrow door) ends by the wall nearest
			// the target, and the bot walked along the outside wall before it turned back to the door. When the engine's own
			// pathfinding reaches the target from here, it walks with that instead (FPC-347).
			if ((entry._route != null) && !entry._route.isEmpty() && !target.equals(entry._route.getLast()) && (distance <= DIRECT_WALK_RANGE) && enginePath(player, target))
			{
				entry._route = null;
			}
			entry._routeIndex = 0;
			entry._routeFailed = entry._route == null;
			resetProgress(entry, now);
		}
		if (entry._route != null)
		{
			return followRoute(entry, player, terrain, now, mayHop);
		}
		return walkStraight(entry, player, target, distance, terrain, now, mayHop);
	}

	/** One tick along the planned route. */
	private boolean followRoute(HotEntry entry, Player player, GeoTerrain terrain, long now, boolean mayHop)
	{
		final PhantomManager phantoms = PhantomManager.getInstance();
		Point next = entry._route.get(entry._routeIndex);
		double toNext = HandoffPolicy.planarDistance(player.getX(), player.getY(), next.x(), next.y());
		boolean advanced = false;
		while ((toNext <= ROUTE_POINT_RANGE) && (entry._routeIndex < (entry._route.size() - 1)))
		{
			entry._routeIndex++;
			next = entry._route.get(entry._routeIndex);
			toNext = HandoffPolicy.planarDistance(player.getX(), player.getY(), next.x(), next.y());
			advanced = true;
		}
		if (toNext <= ROUTE_POINT_RANGE)
		{
			entry._route = null; // the end of a partial plan: plan the rest from here on the next tick
			resetProgress(entry, now);
			return false;
		}
		if (advanced)
		{
			resetProgress(entry, now);
		}
		else if (toNext < (entry._bestDistance - 50.0))
		{
			entry._bestDistance = toNext;
			entry._progressAt = now;
		}
		if ((now - entry._progressAt) > STUCK_MS)
		{
			if (!entry._replanned)
			{
				entry._replanned = true; // first plan again from where it stands
				entry._route = null;
			}
			else
			{
				entry._replanned = false;
				if (mayHop && !terrain.water(next.x(), next.y(), next.z()) && !upWall(player, terrain, next.x(), next.y(), next.z()))
				{
					phantoms.livingTeleport(player, next.x(), next.y(), next.z());
				}
				entry._route = null;
			}
			resetProgress(entry, now);
			return false;
		}
		if (player.isMoving() && !advanced)
		{
			return false;
		}
		if (upWall(player, terrain, next.x(), next.y(), next.z()) || !phantoms.livingMoveTo(player, next.x(), next.y(), next.z()))
		{
			entry._route = null; // the stretch cannot be walked after all (a door, a moved obstacle): plan again
		}
		return false;
	}

	/** The walk used where there is no terrain data to plan a route on. */
	private boolean walkStraight(HotEntry entry, Player player, Point target, double distance, GeoTerrain terrain, long now, boolean mayHop)
	{
		if (distance < (entry._bestDistance - 50.0))
		{
			entry._bestDistance = distance;
			entry._progressAt = now;
		}
		if ((now - entry._progressAt) > STUCK_MS)
		{
			final Point hop = waypoint(player, target, distance, WAYPOINT_STEP, 0.0);
			if (mayHop && !terrain.water(hop.x(), hop.y(), terrain.height(hop.x(), hop.y(), hop.z())) && !upWall(player, terrain, hop.x(), hop.y(), hop.z()))
			{
				PhantomManager.getInstance().livingTeleport(player, hop.x(), hop.y(), hop.z());
			}
			entry._routeFailed = false; // try planning again from the new spot
			resetProgress(entry, now);
			return false;
		}
		if (player.isMoving())
		{
			return false;
		}
		final PhantomManager phantoms = PhantomManager.getInstance();
		if ((distance <= DIRECT_WALK_RANGE) && !upWall(player, terrain, target.x(), target.y(), target.z()) && phantoms.livingMoveTo(player, target.x(), target.y(), target.z()))
		{
			return false;
		}
		for (double step : WAYPOINT_STEPS)
		{
			for (double turn : WAYPOINT_TURNS)
			{
				final Point hop = waypoint(player, target, distance, step, turn);
				if (!upWall(player, terrain, hop.x(), hop.y(), hop.z()) && phantoms.livingMoveTo(player, hop.x(), hop.y(), hop.z()))
				{
					return false;
				}
			}
		}
		return false; // nothing reachable this tick; the stuck fallback takes over if it stays that way
	}

	/**
	 * @return the dungeon under the surface (FPC-488) the target lies in while the character stands above its floors, or
	 *         null when they are on the same level (or the target is not in such a dungeon)
	 */
	private ZoneCatalog.Underground overDungeonTarget(Player player, Point target)
	{
		final ColdLife.Context life = _life;
		final ZoneCatalog.Underground underground = (life == null) ? null : life.catalog().undergroundAt(target.x(), target.y());
		return ((underground != null) && underground.inBand(target.z()) && (player.getZ() > underground.maxZ())) ? underground : null;
	}

	/**
	 * Puts a hunting bot that ended up above its dungeon (FPC-488) back down at the zone's spot nearest to it: on the sea
	 * floor over the Elven Ruins, or the land over the Elven Fortress dungeon, where it was dragged by a chase or clipped
	 * into a wall. Its hunt starts again from there.
	 * @return whether it was put back
	 */
	private boolean backIntoDungeon(Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		final ZoneCatalog.Zone zone = life.catalog().zone(bot.getZone());
		final ZoneCatalog.Underground underground = life.catalog().undergroundOf(zone);
		if ((underground == null) || !underground.covers(player.getX(), player.getY()) || (player.getZ() <= underground.maxZ()) || player.isCastingNow())
		{
			return false;
		}
		final Point here = new Point(player.getX(), player.getY(), player.getZ());
		Point best = null;
		for (Point spot : zone.spots())
		{
			if (underground.holds(spot) && ((best == null) || (spot.distance(here) < best.distance(here))))
			{
				best = spot;
			}
		}
		if (best == null)
		{
			return false;
		}
		final PhantomManager phantoms = PhantomManager.getInstance();
		phantoms.setLivingIdle(player, true); // drops its target and stops the hunt, so nothing drags it back up
		phantoms.livingTeleport(player, best.x(), best.y(), best.z());
		phantoms.setLivingIdle(player, false); // hunts again, around the spot
		bot.getDecisions().add(now, null, "Back down into " + underground.name() + ": it stood above the dungeon at " + here.z());
		return true;
	}

	/** @return whether the engine's pathfinding has a way from the character to the target (or it can walk there straight) */
	private static boolean enginePath(Player player, Point target)
	{
		final int z = GeoEngine.getInstance().getHeight(target.x(), target.y(), target.z());
		if (GeoEngine.getInstance().canMoveToTarget(player.getX(), player.getY(), player.getZ(), target.x(), target.y(), z, player.getInstanceId()))
		{
			return true;
		}
		final List<GeoLocation> path = PathFinding.getInstance().findPath(player.getX(), player.getY(), player.getZ(), target.x(), target.y(), z, player.getInstanceId(), true);
		return (path != null) && (path.size() >= 2);
	}

	private static void clearRoute(HotEntry entry)
	{
		entry._route = null;
		entry._routeIndex = 0;
		entry._routeTarget = null;
		entry._routeFailed = false;
		entry._replanned = false;
	}

	/** The live terrain for route planning: the server's geodata, and its water zones (the sea and the rivers at sea level). */
	private static final class GeoTerrain implements LivingRoute.Terrain
	{
		private final int _instanceId;

		private GeoTerrain(int instanceId)
		{
			_instanceId = instanceId;
		}

		@Override
		public boolean known(int x, int y)
		{
			return GeoEngine.getInstance().hasGeo(x, y);
		}

		@Override
		public int height(int x, int y, int z)
		{
			return GeoEngine.getInstance().getHeight(x, y, z);
		}

		@Override
		public boolean water(int x, int y, int z)
		{
			return ZoneManager.getInstance().getZone(x, y, z, WaterZone.class) != null;
		}

		@Override
		public boolean canWalk(int x, int y, int z, int tx, int ty, int tz)
		{
			return GeoEngine.getInstance().canMoveToTarget(x, y, z, tx, ty, tz, _instanceId);
		}
	}

	/**
	 * Stands a dead live bot up in a town, the way a player does: at the server's own "to village" point when a town with
	 * shops is near it, otherwise at that town. The row then recovers there and runs its errands (see
	 * {@link ColdLife#diedHot}). Game thread, under the bot's monitor.
	 */
	private void reviveInTown(HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		final Point where = townPointFor(player, life);
		final List<DecisionLog.Event> events = new ArrayList<>();
		if (ColdLife.diedHot(bot, where, now, life, events) == null)
		{
			return; // no town known: stays down until one is (the catalog always has towns in practice)
		}
		bot.getDecisions().addTick(now, events);
		final Point stand = arrivalSpot(bot, where);
		PhantomManager.getInstance().livingRevive(player, stand.x(), stand.y(), stand.z());
		PhantomManager.getInstance().setLivingIdle(player, true); // its party lets go now, before its members follow it to town
		entry._deadSince = 0;
		entry._fightingSince = 0;
		entry._applied = null; // the next step sits it down to recover
		clearRoute(entry);
		entry._townWalkTarget = null;
		resetProgress(entry, now);
	}

	/** Where a dead character stands up: the server's "to village" point, or the nearest town with shops when that is far from it. */
	private static Point townPointFor(Player player, ColdLife.Context life)
	{
		final Location village = MapRegionData.getInstance().getTeleToLocation(player, TeleportWhereType.TOWN);
		final Point where = (village == null) ? new Point(player.getX(), player.getY(), player.getZ()) : new Point(village.getX(), village.getY(), village.getZ());
		final Town nearest = life.catalog().nearestShoppingTown(where);
		return ((nearest != null) && (nearest.arrival().distance(where) > REVIVE_TOWN_RANGE)) ? nearest.arrival() : where;
	}

	/** A point {@code step} units from the character, on the heading to the target turned by {@code turn} radians. */
	private static Point waypoint(Player player, Point target, double distance, double step, double turn)
	{
		final double length = Math.min(step, distance);
		final double heading = Math.atan2(target.y() - player.getY(), target.x() - player.getX()) + turn;
		final double t = length / Math.max(1.0, distance);
		return new Point((int) Math.round(player.getX() + (Math.cos(heading) * length)), (int) Math.round(player.getY() + (Math.sin(heading) * length)), (int) Math.round(player.getZ() + ((target.z() - player.getZ()) * t)));
	}

	private static void resetProgress(HotEntry entry, long now)
	{
		entry._bestDistance = Double.MAX_VALUE;
		entry._progressAt = now;
	}

	/**
	 * Makes a bot live now, wherever it is, because a player invited it to a party (no player needs to be near, and the
	 * live cap does not apply: a party holds few). Resolver thread. Nothing happens if it is already live or on its way.
	 */
	public void activateForParty(ColdBot bot, long now)
	{
		if (bot.isHotLock() || _hot.containsKey(bot.getId()) || _pending.contains(bot.getId()) || _orphans.contains(bot.getId()) || ColdLife.staysCold(bot, _life) || (LivingClock.speed() > 1))
		{
			return;
		}
		bot.getDecisions().add(now, null, "Going hot: invited to a party. Becomes a live character where it is");
		activate(bot, now);
	}

	/**
	 * Marks a live bot as serving in a player's party (it stays live and the party drives it), or back on its own: it
	 * then picks its plans again from where it stands (a new hunting spot for its level) and cools once no one is near.
	 * Game thread.
	 */
	/** @return how many more bots may go live now (the live cap less those live or on their way) */
	public int liveRoom()
	{
		final HandoffPolicy.Params params = _params;
		return (params == null) ? 0 : Math.max(0, params.maxHotBots() - _hot.size() - _pending.size());
	}

	/** Notes that the party pass called this bot into a party of living bots at {@code now}. */
	public void markPulled(long id, long now)
	{
		_pulled.put(id, now);
	}

	/** @return whether this cold bot can be made live now: not locked, live, pending or kept cold, not sped up, and past its spawn retry backoff */
	public boolean canGoHot(ColdBot bot, long now)
	{
		if (bot == null)
		{
			return false;
		}
		final Long retry = _retryAfter.get(bot.getId());
		return !bot.isHotLock() && !_hot.containsKey(bot.getId()) && !_pending.contains(bot.getId()) && !_orphans.contains(bot.getId()) && !ColdLife.staysCold(bot, _life) && (LivingClock.speed() <= 1) && ((retry == null) || (now >= retry.longValue()));
	}

	/**
	 * @param members the members of one party of living bots
	 * @return where a bot joining that party goes live: beside a hunting live member that is standing out of a fight, or
	 *         null when there is none now (the bot waits cold in the party)
	 */
	private Point joinSpot(List<ColdBot> members)
	{
		// shortcut: takes the first calm live member, no check of terrain or of where the fight is; upgrade to the nearest one to the bot's cold spot
		for (ColdBot member : members)
		{
			final HotEntry entry = _hot.get(member.getId());
			final Player player = (entry == null) ? null : entry._player;
			if ((player != null) && ColdLife.isHunting(member.getActivity()) && !player.isDead() && !player.isInCombat() && (World.getInstance().findObject(player.getObjectId()) != null))
			{
				return new Point(player.getX(), player.getY(), player.getZ());
			}
		}
		return null;
	}

	/**
	 * @param parties the real parties of living bots of two or more, by party id, members by id (set by the party pass)
	 */
	public void setParties(Map<Long, List<ColdBot>> parties)
	{
		_parties = (parties == null) ? Map.of() : parties;
	}

	public void setPartied(ColdBot bot, boolean partied)
	{
		if (partied)
		{
			_partied.add(bot.getId());
			synchronized (bot)
			{
				if (ColdLife.FISHING.equals(bot.getActivity()))
				{
					final HotEntry entry = _hot.get(bot.getId());
					final Player player = (entry == null) ? null : entry._player;
					if (player != null)
					{
						PhantomManager.getInstance().livingStopFishing(player);
					}
					bot.setActivity(ColdLife.HUNTING); // the trip is dropped: it fights for the party now
					bot.setLeg(null);
				}
			}
			return;
		}
		if (!_partied.remove(bot.getId()))
		{
			return;
		}
		synchronized (bot)
		{
			final HotEntry entry = _hot.get(bot.getId());
			if (entry != null)
			{
				entry._applied = null;
				entry._fightingSince = 0;
				clearRoute(entry);
				resetProgress(entry, LivingClock.now());
			}
			bot.setActivity(ColdLife.HUNTING);
			bot.setLeg(null);
			bot.setZone(null); // far from its old spot now: the next step picks a zone for where it stands
			bot.getDecisions().add(LivingClock.now(), null, "Left the party. Back to its own plans");
		}
	}

	/** @return the travel world for hot bots, or null while travel is off */
	/**
	 * Autopilot (testing tool): from now on the hot life step drives this real player's character with this in-memory row,
	 * exactly as it drives a hot living bot. Game thread.
	 * @param bot the row (negative id, not in the population list)
	 * @param player the character, already on autopilot
	 * @return {@code false} when the handoff is not running
	 */
	public boolean attachPilot(ColdBot bot, Player player)
	{
		final HotEntry entry = new HotEntry(bot);
		entry._player = player;
		final long now = LivingClock.now();
		entry._lastNearAt = now;
		entry._planAfter = now;
		synchronized (_runLock)
		{
			if (_stopped || (_life == null))
			{
				return false;
			}
			_pilots.add(bot.getId());
			_hot.put(bot.getId(), entry);
		}
		return true;
	}

	/**
	 * Autopilot (testing tool): lets go of a real player's character and gives back, as real items, what the life step
	 * moved from its bag into the row's bag (and warehouse). Game thread.
	 * @param id the row id
	 * @return the row, or null when it was not an autopilot
	 */
	public ColdBot detachPilot(long id)
	{
		if (!_pilots.remove(id))
		{
			return null;
		}
		final HotEntry entry = _hot.remove(id);
		if (entry == null)
		{
			return null;
		}
		final Player player = entry._player;
		final ColdBot bot = entry._bot;
		synchronized (bot)
		{
			commitPilotSales(bot);
			if ((player == null) || (World.getInstance().findObject(player.getObjectId()) == null))
			{
				LOGGER.warning("LivingPopulation: autopilot " + bot.getName() + " left the world before its bot bag could be given back (" + bot.getItems().carried().size() + " kinds of items lost).");
			}
			else
			{
				final Map<Integer, Long> back = new TreeMap<>(bot.getItems().carried());
				bot.getItems().warehouse().forEach((itemId, count) -> back.merge(itemId, count, Long::sum));
				back.forEach((itemId, count) -> player.addItem(ItemProcessType.REWARD, itemId, (int) Math.min(Integer.MAX_VALUE, count), null, true));
			}
		}
		return bot;
	}

	/** Copies the shots (for its weapon), potions of each kind, Scrolls of Escape and arrows the character carries into its row. */
	static void captureSupplies(ColdBot bot, Player player)
	{
		final long[] consumables = PhantomManager.getInstance().captureLivingConsumables(player);
		bot.setShotItem((int) consumables[5 + LivingSupplies.POTION_IDS.length]);
		bot.setSoulshots(consumables[0]); // capture what the bot actually used while hot
		for (int i = 0; i < LivingSupplies.POTION_IDS.length; i++)
		{
			bot.setPotionCount(LivingSupplies.POTION_IDS[i], consumables[3 + i]); // each kind it still carries
		}
		bot.setEscapes(consumables[2]);
		bot.setArrows((int) consumables[3 + LivingSupplies.POTION_IDS.length], consumables[4 + LivingSupplies.POTION_IDS.length]);
	}

	/** An autopilot row is never saved, so its sales to the trader go into the town's stock here, as a bot's row save does. */
	private void commitPilotSales(ColdBot bot)
	{
		bot.takeSoldToTrader();
		if (_townStock != null)
		{
			_townStock.commitSales(bot.getId());
		}
	}

	/** @return the row the autopilot of this id plays, or null */
	public ColdBot pilotRow(long id)
	{
		final HotEntry entry = _pilots.contains(id) ? _hot.get(id) : null;
		return (entry == null) ? null : entry._bot;
	}

	public ColdLife.Context life()
	{
		return _life;
	}

	/**
	 * Runs a write on the characters of one or two bots only while none of them is hot, going hot or orphaned, with their
	 * locks held (lowest id first) so {@link #activate} cannot start a load in between. Any thread.
	 * @param first a bot
	 * @param second another bot, or null
	 * @param work the write (true when it wrote)
	 * @return whether the write ran and wrote
	 */
	public boolean whileCold(ColdBot first, ColdBot second, java.util.function.BooleanSupplier work)
	{
		final ColdBot low = ((second == null) || (first.getId() <= second.getId())) ? first : second;
		final ColdBot high = (low == first) ? second : first;
		synchronized (low)
		{
			synchronized ((high == null) ? low : high) // reentrant on the same bot
			{
				if (isBusy(low) || ((high != null) && isBusy(high)))
				{
					return false;
				}
				return work.getAsBoolean();
			}
		}
	}

	private boolean isBusy(ColdBot bot)
	{
		return bot.isHotLock() || _hot.containsKey(bot.getId()) || _pending.contains(bot.getId()) || _orphans.contains(bot.getId()) || _pilots.contains(bot.getId());
	}

	/** @param lookup finds a bot of the population by its row id (null when none) */
	public void setBotLookup(java.util.function.LongFunction<ColdBot> lookup)
	{
		_botLookup = lookup;
	}

	/** @return the bot of the population with this row id, or null */
	// shortcut: the manager's lookup scans the population list; index by id when it grows past a few thousand.
	public ColdBot botById(long id)
	{
		final java.util.function.LongFunction<ColdBot> lookup = _botLookup;
		return (lookup == null) ? null : lookup.apply(id);
	}

	/** @return whether this bot is serving in a player's party */
	public boolean isPartied(long id)
	{
		return _partied.contains(id);
	}

	/**
	 * Where a cold bot appears when it goes hot (FPC-292, FPC-293). A cold bot stands exactly on a shared point: one of
	 * its zone's few hunting spots, a shop NPC, a class master or the gatekeeper while it runs its errands, or the town's respawn point.
	 * Every bot there would appear stacked on that point (inside the NPC, in town). A bot at a town stop appears at its
	 * own spot in front of that stop (FPC-346), already at the shop or the gatekeeper it was visiting (FPC-311), not in the town centre
	 * from where every bot walked to the same shop; any other bot appears at its own spot around where it stands.
	 */
	private Point spawnSpot(ColdBot bot)
	{
		final Point beside = _joinAt.remove(bot.getId()); // set when it joins a live party: it appears beside it
		final Point here = (beside != null) ? beside : new Point(bot.getX(), bot.getY(), bot.getZ());
		final LivingRoute.Terrain terrain = new GeoTerrain(0);
		final Point stop = (beside != null) ? null : townStopAt(bot);
		if (stop != null)
		{
			// On the customer side, where it would stand at that NPC: a spot all around it can be behind the counter.
			return frontSpot(bot.getId(), stop, terrain);
		}
		return LivingRoute.spread(terrain, bot.getId(), here, here, SPAWN_SPREAD_MIN, SPAWN_SPREAD_MAX);
	}

	/** @return the town stop (a master, the grocer or the gatekeeper) the cold bot stands at, or null when at none */
	private Point townStopAt(ColdBot bot)
	{
		final ColdLife.Context life = _life;
		final Town town = ((life == null) || (bot.getTown() == null)) ? null : life.catalog().town(bot.getTown());
		if (town == null)
		{
			return null;
		}
		final Point here = new Point(bot.getX(), bot.getY(), bot.getZ());
		final List<Point> stops = guildNpcs(town);
		stops.add(town.grocer());
		stops.add(town.gatekeeper());
		for (Point stop : stops)
		{
			if ((stop != null) && (stop.distance(here) <= SPAWN_STOP_RANGE))
			{
				return stop;
			}
		}
		return null;
	}

	/**
	 * @return the errand a bot going hot at a town stop carries on with: one appearing at the gatekeeper has done its
	 *         shopping (the grocer is behind it), anywhere else it starts at the grocer (FPC-311)
	 */
	private int spawnErrandStep(ColdBot bot)
	{
		final ColdLife.Context life = _life;
		final Town town = ((life == null) || (bot.getTown() == null)) ? null : life.catalog().town(bot.getTown());
		final Point stop = townStopAt(bot);
		return ((town != null) && (stop != null) && stop.equals(town.gatekeeper())) ? ERRANDS_DONE : 0;
	}

	/**
	 * @return this bot's own spot around a point every bot arrives on (a Scroll of Escape or gatekeeper arrival, a revive
	 *         point), so a wave of arrivals does not land stacked on one spot (FPC-311)
	 */
	private static Point arrivalSpot(ColdBot bot, Point point)
	{
		return LivingRoute.spread(new GeoTerrain(0), bot.getId(), point, point, SPAWN_SPREAD_MIN, SPAWN_SPREAD_MAX);
	}

	/** Locks the bot and dispatches its materialization to the game thread. Called on the resolver thread. */
	private void activate(ColdBot bot, long now)
	{
		if (_stopped)
		{
			return;
		}
		synchronized (bot) // an offline recommendation write (whileCold) holds this lock: the load reads the character's counts after it
		{
			bot.setHotLock(true);
			final ColdLife.Context warm = _life;
			if (warm != null)
			{
				ColdLife.recallStore(bot, warm); // a cold listing in the town stock comes back to the bag: the live character sits in a real store instead
			}
			bot.setPhase("hot");
			bot.setUpdatedAt(now);
			_dao.update(bot);
			_pending.add(bot.getId());
		}

		final long id = bot.getId();
		final int charId = (int) bot.getCharId();
		final String name = bot.getName();
		final int classId = bot.getClassId();
		final int level = Math.max(1, bot.getLevel());
		final long expIntoLevel = Math.max(0L, bot.getExpIntoLevel());
		final long adena = Math.max(0L, bot.getAdena());
		final int gearTier = bot.getGearTier();
		final int step = _gearTierLevelStep;
		// Gate gear to the owned tier: tier 0 (or upgrades disabled) renders the newbie starter; otherwise best-in-grade
		// for the level the owned tier corresponds to, never above the bot's real level.
		final int gearLevel = ((gearTier <= 0) || (step <= 0)) ? 0 : Math.min(level, gearTier * step);
		final long soulshots = Math.max(0L, bot.getSoulshots());
		final long[] potions = bot.getPotionKinds();
		final int arrowId = bot.getArrowItem();
		final long arrows = Math.max(0L, bot.getArrows());
		final long escapes = Math.max(0L, bot.getEscapes());
		// With travel on, a bot caught mid-trip or in town arrives idle: the life step drives it from its first tick.
		final boolean idle = (_life != null) && !ColdLife.isHunting(bot.getActivity());
		final Point spot = spawnSpot(bot);
		final int errandStep = spawnErrandStep(bot);
		final Location location = new Location(spot.x(), spot.y(), spot.z());
		// With skill training on, it knows only what it learned at its trainer; otherwise every skill of its level.
		final Map<Integer, Integer> skills = ((_life != null) && (_life.skills() != null)) ? SkillPlanner.decode(bot.getSkills()) : null;
		final String hennas = bot.getHennas(); // read now, the callback below runs later on the game thread
		final long sp = Math.max(0L, bot.getSp());
		// With gear kept per slot it wears exactly its row's pieces; a row not converted yet keeps the tier look.
		final List<DecisionLog.Event> dropLog = new ArrayList<>();
		if ((_life != null) && ColdLife.dropUnwearable(bot, _life.gear(), dropLog))
		{
			bot.getDecisions().addTick(LivingClock.now(), dropLog); // a saved row that wore GM-list gear spawns without it
		}
		final List<Integer> gear = ((_life != null) && (_life.gear() != null) && (bot.getGear() != null)) ? LivingGear.items(LivingGear.decode(bot.getGear())) : null;
		final int augWeapon = bot.getAugWeapon();
		final int augId = bot.getAugId();
		final long generation = _generation.get(); // this run's token; a stop bumps it so this callback can detect a restart
		dispatch(() ->
		{
			try
			{
				final Player phantom = PhantomManager.getInstance().spawnLivingPopulationPhantom(id, charId, name, classId, level, expIntoLevel, adena, gearLevel, gear, soulshots, potions, arrowId, arrows, escapes, idle, sp, skills, location);
				if (phantom == null)
				{
					failActivation(generation, bot, "spawn returned null");
					return;
				}
				if (ColdLife.augmenting())
				{
					PhantomManager.getInstance().livingAugment(phantom, augWeapon, augId);
				}
				// its augmented weapon is augmented for real
				final long newbieNow = LivingClock.now(); // the row's buff end is in sim time
				PhantomManager.getInstance().livingApplyNewbieBuffs(phantom, ColdLife.activeNewbieBuffs(bot, newbieNow), bot.getNewbieBuffUntil() - newbieNow); // the Newbie Helper's buffs it still has go with it
				if ((_life != null) && (_life.hennas() != null))
				{
					PhantomManager.getInstance().livingSyncHennas(phantom, BotHennas.decode(hennas, _life.hennas()).stream().map(BotHennas.Dye::id).toList()); // the symbols its row says it wears
				}

				// This callback runs on the game thread, possibly long after dispatch. If a stop happened since (this run
				// ended, or a new run started on the same singleton), do NOT register it: its ColdBot belongs to the
				// previous generation and the new run loaded fresh rows. The generation check covers the stop+restart case
				// that the _stopped flag alone cannot (a restart resets _stopped).
				final boolean current;
				synchronized (_runLock)
				{
					current = !_stopped && (generation == _generation.get());
					if (current)
					{
						if (charId <= 0)
						{
							bot.setCharId(phantom.getObjectId());
							_dao.update(bot);
						}
						// Cold sim 4.0: it arrives with the HP and MP it had cold (the fight loop carries them), not a free full heal (3.0).
						if (_carryHpMp && (bot.getSimHp() > 0))
						{
							phantom.setCurrentHp(Math.min(phantom.getMaxHp(), bot.getSimHp()));
						}
						if (_carryHpMp && (bot.getSimMp() >= 0))
						{
							phantom.setCurrentMp(Math.min(phantom.getMaxMp(), bot.getSimMp()));
						}
						if (PhantomManager.livingBuysCrystals())
						{
							PhantomManager.getInstance().giveLivingCrystals(phantom, crystalsOf(bot)); // its summoning crystals go with it (read back at capture)
						}
						ColdLife.refundFlight(bot, LivingClock.now()); // paid for a flight cold and heated before it landed: the fee is back in the bag before it is handed over
						final Map<Integer, Long> petItems = petItemsOf(bot);
						if (petItems.containsKey(BotMounts.WYVERN_CRYSTAL))
						{
							_crystalsGiven.add(bot.getId());
						}
						else
						{
							_crystalsGiven.remove(bot.getId());
						}
						petItems.replaceAll((item, count) -> count - phantom.getInventory().getInventoryItemCount(item, -1)); // a collar it kept on its body is not given again
						PhantomManager.getInstance().giveLivingCrystals(phantom, petItems); // its pet's items go with it (read back at capture)
						PhantomManager.getInstance().giveLivingCrystals(phantom, manorItemsOf(bot)); // its seeds and Harvester go with it (read back at capture)
						mirrorProofs(bot, phantom); // the Proofs of Catching a Fish it carries go with it
						syncPet(bot, phantom); // and the pet it calls has the level its cold hunting gave it
						if (_carryHpMp)
						{
							applyCarried(phantom, bot.getCarriedState()); // its charges, self buffs and servitor go with it
							PhantomManager.getInstance().setLivingPack(phantom, bot.getPackSize()); // its pack verdict: the hot gatherPack pulls that many
						}
						mirrorSigns(bot, phantom);
						phantom.setIn7sDungeon(inDungeon(_life, bot)); // a body spawned inside a dungeon is flagged, so the server's ejection reaches it
						final HotEntry entry = new HotEntry(bot);
						entry._player = phantom;
						entry._errandStep = errandStep;
						final long born = LivingClock.now();
						entry._lastNearAt = born;
						entry._planAfter = HandoffPolicy.planAfter(born, Rnd.get(PLAN_GRACE_MIN_MS, PLAN_GRACE_MAX_MS));
						_hot.put(id, entry);
						_pending.remove(id);
						PhantomManager.getInstance().livingUseShot(phantom, bot.getShotItem()); // the spawn stocked plain spiritshots: switch to what its row buys
						_retryAfter.remove(id);
					}
				}
				if (!current)
				{
					if (charId <= 0)
					{
						// Freshly created and never bound to a cold row (we return before storing char_id). Hard-delete it,
						// character row included, so it does not leak as an orphan on the living_population account.
						PhantomManager.getInstance().discardLivingPopulationPhantom(phantom);
					}
					else
					{
						// Already-bound existing character: keep its row, just remove the live instance.
						PhantomManager.getInstance().coolLivingPopulationPhantom(phantom);
					}
					// No _pending clean-up: the stop already cleared it, and a new run's entry for this bot is its own.
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: handoff activation failed for bot " + id + ": " + e.getMessage(), e);
				failActivation(generation, bot, e.getMessage());
			}
		});
	}

	/**
	 * Rolls an activation back to cold and arms a short retry backoff, so a repeatable failure cannot spin. Called from
	 * the spawn callback; the roll back itself runs on the resolver thread (see {@link #complete}).
	 */
	private void failActivation(long generation, ColdBot bot, String reason)
	{
		LOGGER.info("LivingPopulation: bot " + bot.getId() + " stays cold (" + reason + ").");
		complete(() -> inRun(generation, () ->
		{
			bot.setPhase("cold");
			bot.setHotLock(false);
			bot.getDecisions().add(LivingClock.now(), null, "Could not go hot (" + reason + "). Stays cold and retries in " + (SPAWN_RETRY_BACKOFF_MS / 1000L) + "s");
			_dao.update(bot);
			_retryAfter.put(bot.getId(), LivingClock.now() + SPAWN_RETRY_BACKOFF_MS);
			_pending.remove(bot.getId());
			_pinned.remove(bot.getId()); // a GM's pin is for this attempt only
		}));
	}

	/**
	 * Hands the end of a transition back to cold to the resolver thread, which applies it before it looks at any bot
	 * again. Until then the bot stays hot-locked, so no cold resolve can start on it while the game thread is still
	 * capturing or persisting. Once the simulation has stopped (no resolver any more) it runs right away.
	 * @param transition the change that unlocks the bot, including its row write
	 */
	private void complete(Runnable transition)
	{
		if (_stopped)
		{
			runCompletion(transition);
			return;
		}
		_completions.add(transition);
		if (_stopped)
		{
			drainCompletions(); // stopped while queuing: the resolver is gone, so apply it here
		}
	}

	/**
	 * Applies the transitions the game thread handed back (see {@link #complete}). Called on the resolver thread at the
	 * start of every resolve and handoff tick, and by {@link #shutdown()} once the resolver has stopped.
	 */
	public void drainCompletions()
	{
		Runnable transition;
		while ((transition = _completions.poll()) != null)
		{
			runCompletion(transition);
		}
	}

	private static void runCompletion(Runnable transition)
	{
		try
		{
			transition.run();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not finish a transition back to cold: " + e.getMessage(), e);
		}
	}

	/** Captures the hot character's progress back into the row and despawns it, keeping the persistent character. */
	private void cool(ColdBot bot, Player player, long now)
	{
		if (_pilots.contains(bot.getId()))
		{
			return; // a real player's character on autopilot: never cooled
		}
		final Signed signed = _olympiad.get(bot.getId());
		if (signed != null)
		{
			final HotOlympiad.Stage stage = olympiadStage(signed, player);
			switch (HotOlympiad.coolAction(stage, inGameMs(signed, stage)))
			{
				case REFUSE:
				{
					return; // in a real Olympiad game: it cools once the game is over
				}
				case UNREGISTER_FIRST:
				{
					dispatch(() ->
					{
						if (PhantomOlympiadBridge.unregister(player) || (olympiadStage(signed, player) == HotOlympiad.Stage.IDLE)) // the server takes it off its list (or it is off already)
						{
							_olympiad.remove(bot.getId());
							bot.getDecisions().add(LivingClock.now(), "olympiad", "Left the real Grand Olympiad queue to cool");
							cool(bot, player, now);
						}
					});
					return;
				}
				default:
				{
					if (stage == HotOlympiad.Stage.IN_GAME)
					{
						LOGGER.warning("LivingPopulation: " + bot.getName() + " (live) has been in a real Olympiad game for over " + (HotOlympiad.MAX_GAME_MS / 60_000L) + " minutes; cooling it anyway.");
					}
					_olympiad.remove(bot.getId()); // its winner's tokens go to the row with the capture below
					break;
				}
			}
		}
		PhantomManager.getInstance().livingStopFishing(player); // the rod goes back in the bag before the bag is read
		PhantomManager.getInstance().livingDismount(player, now); // and the strider's rider gets its weapon and shield back
		final HotEntry existing = _hot.remove(bot.getId()); // eager: no second cool can be scheduled for this bot
		try
		{
			BotPartyRooms.withdraw(player); // out of the party window before the character goes (a room would pass to another member)
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not close " + bot.getName() + "'s party room before cooling: " + e.getMessage(), e);
		}
		_pinned.remove(bot.getId()); // a pin lasts until the bot cools, however that happens
		final long generation = _generation.get(); // this run's token: the task below must not join a later run
		dispatch(() ->
		{
			try
			{
				// Capture the hot progress into the row first. The bot is still hot-locked here, so the resolver never
				// races these writes; the lock is cleared only after the character is verified gone (below).
				if (World.getInstance().findObject(player.getObjectId()) != null)
				{
					synchronized (bot)
					{
						capture(bot, player, LivingClock.now()); // the shared purse, shots, potions and scrolls
						final ColdLife.Context life = _life;
						if (player.isDead() && (life != null))
						{
							// Died and left sight before standing up: the row recovers in a town, as if it had pressed "to village".
							final long at = LivingClock.now();
							final List<DecisionLog.Event> events = new ArrayList<>();
							if (ColdLife.diedHot(bot, townPointFor(player, life), at, life, events) != null)
							{
								bot.getDecisions().addTick(at, events);
							}
						}
					}
					// The items it picked up have left its live bag: save them in the row now, not only once it is gone.
					inRun(generation, () -> _dao.update(bot));
				}

				final boolean removed = PhantomManager.getInstance().coolLivingPopulationPhantom(player);
				if (!removed)
				{
					// The character is still live. Keep it hot-locked (do NOT clear the lock or resume cold) and re-track it
					// so a later scan retries the cooldown. This preserves the "never a live actor the resolver is also
					// advancing" invariant.
					if (!retrack(generation, bot, existing, player, now))
					{
						// The run that owned this bot has stopped. Its character is still tracked by PhantomManager, so the
						// next run finds it and takes it back (adoptOrphans) instead of it staying live with no owner.
						LOGGER.warning("LivingPopulation: bot " + bot.getId() + " could not be cooled and its run has stopped; the next run will take its character back.");
					}
					return;
				}

				// Verified gone: safe to resume cold. The resolver thread unlocks and persists it (see complete()), so the
				// bot is never both unlocked and still being written here, and never unlocked while still live.
				final HandoffPolicy.Params params = _params;
				final String why = (params == null) ? "no player nearby" : ("no player within " + DecisionLog.num(Math.round(params.deactivationRadius())) + " units for " + (params.cooldownGraceMs() / 1000L) + "s");
				// A new run loads this bot's row afresh; inRun keeps this old copy from overwriting it.
				complete(() -> inRun(generation, () ->
				{
					bot.setPhase("cold");
					bot.setUpdatedAt(now);
					bot.setLastResolvedAt(LivingClock.now()); // do not credit offline-style catch-up for hot time
					bot.setHotLock(false);
					bot.getDecisions().add(LivingClock.now(), null, "Cooled back to cold: " + why + ". Kept " + carried(bot));
					_dao.update(bot);
				}));
			}
			catch (Exception e)
			{
				// Unknown failure: be conservative. Keep the bot hot-locked and re-tracked for a retry rather than
				// resuming cold, which could double with a still-live character.
				LOGGER.log(Level.WARNING, "LivingPopulation: handoff cooldown failed for bot " + bot.getId() + ": " + e.getMessage(), e);
				retrack(generation, bot, existing, player, now);
			}
		});
	}

	/**
	 * The character left the world outside our control. Best-effort capture its progress from the retained object (so the
	 * cold row does not regress), release the lock, and ensure the character row is persisted and fully removed. The
	 * capture and cleanup are dispatched to the game thread, honoring the same threading contract as {@link #cool}.
	 */
	private void releaseGone(ColdBot bot, Player player)
	{
		_pinned.remove(bot.getId());
		_hot.remove(bot.getId());
		final long generation = _generation.get(); // this run's token: the task below must not join a later run
		dispatch(() ->
		{
			try
			{
				// The object has left the world index but we still hold the reference; its cached stats are readable.
				synchronized (bot)
				{
					capture(bot, player, LivingClock.now());
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not capture state for departed bot " + bot.getId() + ": " + e.getMessage(), e);
			}
			try
			{
				PhantomManager.getInstance().coolLivingPopulationPhantom(player); // persist the row and ensure removal
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: cleanup of departed bot " + bot.getId() + " failed: " + e.getMessage(), e);
			}
			// The resolver thread unlocks and persists it (see complete()), after the capture and cleanup above.
			complete(() -> inRun(generation, () ->
			{
				bot.setPhase("cold");
				bot.setUpdatedAt(LivingClock.now());
				bot.setLastResolvedAt(LivingClock.now());
				bot.setHotLock(false);
				bot.getDecisions().add(LivingClock.now(), null, "Its live character left the world outside the simulation. Back to cold with " + carried(bot));
				_dao.update(bot);
			}));
			LOGGER.info("LivingPopulation: hot bot " + bot.getId() + " left the world; captured and released to cold.");
		});
	}

	/**
	 * Cools a hot bot now, whoever is near it (the bot is being removed). Called on the resolver thread.
	 * @param id the bot id
	 * @return whether it was hot and its cooldown started
	 */
	public boolean release(long id)
	{
		final HotEntry entry = _hot.get(id);
		if ((entry == null) || (entry._player == null) || (entry._bot == null) || _pilots.contains(id))
		{
			return false;
		}
		cool(entry._bot, entry._player, LivingClock.now());
		return true;
	}

	/**
	 * @param id a bot id
	 * @return whether the bot is hot or going hot
	 */
	/** @param fishDone ends a fishing trip on the row, for a bot that is hot when its trip is over */
	public void setFishDone(BiConsumer<ColdBot, Long> fishDone)
	{
		_fishDone = fishDone;
	}

	/** A hot bot signed up in the REAL Olympiad queue: when it signed up, the stage the server last showed for it and since when, and since when its character has been out of the world (0 = in it). Real time (server state). */
	private static final class Signed
	{
		private final long _since = System.currentTimeMillis();
		private volatile HotOlympiad.Stage _stage = HotOlympiad.Stage.QUEUED;
		private volatile long _stageAt = _since;
		private volatile long missingAt;
	}

	/** Hot bots signed up in the REAL Olympiad queue (see {@link HotOlympiad}). */
	private final ConcurrentHashMap<Long, Signed> _olympiad = new ConcurrentHashMap<>();

	/** @return whether the bot is signed up in the real Olympiad (queued or in a game); the cold paper Olympiad leaves it alone */
	public boolean olympiadHeld(long id)
	{
		return _olympiad.containsKey(id);
	}

	/** @return where the server has the bot's character: in no queue, waiting in one, or picked for a game (the stage clock restarts when it changes) */
	private static HotOlympiad.Stage olympiadStage(Signed signed, Player player)
	{
		final HotOlympiad.Stage stage = HotOlympiad.Stage.values()[PhantomOlympiadBridge.stage(player)];
		if (stage != signed._stage)
		{
			signed._stage = stage;
			signed._stageAt = System.currentTimeMillis();
		}
		return stage;
	}

	private static long inGameMs(Signed signed, HotOlympiad.Stage stage)
	{
		return (stage == HotOlympiad.Stage.IN_GAME) ? (System.currentTimeMillis() - signed._stageAt) : 0L;
	}

	/** @return whether the bot must stay hot (in a game within its cap, or queued within the wait): the cooling scan leaves it be */
	private boolean olympiadHolds(ColdBot bot, Player player)
	{
		final Signed signed = _olympiad.get(bot.getId());
		if (signed == null)
		{
			return false;
		}
		final HotOlympiad.Stage stage = olympiadStage(signed, player);
		return HotOlympiad.holdsHot(stage, System.currentTimeMillis() - signed._since, inGameMs(signed, stage));
	}

	/** The winner's tokens the live character holds go into the row (and leave the character, so no later read counts them twice), as the pet items are read back. Caller holds the bot's monitor. */
	private static void captureOlympiadTokens(ColdBot bot, Player player)
	{
		final int item = org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.reward(false)[0];
		final int count = (item <= 0) ? 0 : (int) Math.min(Integer.MAX_VALUE, player.getInventory().getInventoryItemCount(item, -1));
		if ((count > 0) && player.destroyItemByItemId(ItemProcessType.TRANSFER, item, count, null, false))
		{
			HotOlympiad.takeTokens(bot, item, count);
		}
	}

	/**
	 * Signs a hot noble up in the REAL Olympiad queue as a player does (the stock registration, on the game thread), for the match its cold plan
	 * picked. The server matches it with whoever else is queued; the points and results are the server's. It stays hot until its game ends or the queue
	 * drops it ({@link HotOlympiad}). Refused for a bot in a party, a pilot, or one the cold model keeps cold (a raid, a siege, a clan quest, logged off).
	 * There is no festival flag on a bot, so none is checked.<br>
	 * shortcut: it signs up where it stands (no walk to an Olympiad Manager); upgrade when bots visit one.
	 * @param bot a hot bot
	 * @param wantsClassed its pick, as the cold round's dice give it
	 */
	public void olympiadSignUp(ColdBot bot, boolean wantsClassed)
	{
		final HotEntry entry = _hot.get(bot.getId());
		final Player player = (entry == null) ? null : entry._player;
		if ((player == null) || !HotOlympiad.maySignUp(bot.isNoble(), bot.isOnSub(), ColdLife.isHunting(bot.getActivity()), !player.isDead(), _olympiad.containsKey(bot.getId()), _pilots.contains(bot.getId()) || (bot.getId() <= 0), _partied.contains(bot.getId()) || (bot.getParty() != 0L), ColdLife.staysCold(bot, _life)))
		{
			return;
		}
		dispatch(() ->
		{
			try
			{
				if ((_hot.get(bot.getId()) != entry) || player.isDead() || _olympiad.containsKey(bot.getId()) || (HotOlympiad.Stage.values()[PhantomOlympiadBridge.stage(player)] != HotOlympiad.Stage.IDLE))
				{
					return;
				}
				final int points = org.l2jmobius.gameserver.model.olympiad.LivingOlympiadBridge.points(player.getObjectId(), bot.getClassId(), bot.getName());
				final ColdOlympiad.MatchKind kind = ColdOlympiad.matchKind(points, wantsClassed);
				if ((kind != ColdOlympiad.MatchKind.NONE) && PhantomOlympiadBridge.register(player, kind == ColdOlympiad.MatchKind.CLASSED))
				{
					_olympiad.put(bot.getId(), new Signed());
					bot.getDecisions().add(LivingClock.now(), "olympiad", "Signed up for " + ((kind == ColdOlympiad.MatchKind.CLASSED) ? "a class match" : "a non-class match") + " in the real Grand Olympiad (stays live until its game ends)");
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: Olympiad sign-up failed for bot " + bot.getId() + ": " + e.getMessage(), e);
			}
		});
	}

	/**
	 * The live step of a bot signed up in the real Olympiad. In a game the server and PhantomManager play it, so the life step stands aside. Queued, it
	 * waits idle where it stands (a hunting bot that died or filled its bag would make the stock game cancel the real opponent's match), and leaves the
	 * queue when it is dead, at 80% inventory, or after its wait. Back from a game, dropped by the queue, or past the game cap, it carries on as before.
	 * Its winner's tokens go to the row before it is let go. Game thread, under the bot's monitor.
	 * @return true while the bot is held (in a game, queued, or in the game's return teleport)
	 */
	private boolean olympiadTend(HotEntry entry, Player player, ColdBot bot)
	{
		final Signed signed = _olympiad.get(bot.getId());
		if (signed == null)
		{
			return false;
		}
		final HotOlympiad.Stage stage = olympiadStage(signed, player);
		switch (stage)
		{
			case IN_GAME:
			{
				if (!HotOlympiad.holdsHot(stage, 0L, inGameMs(signed, stage)))
				{
					LOGGER.warning("LivingPopulation: " + bot.getName() + " (live) has been in a real Olympiad game for over " + (HotOlympiad.MAX_GAME_MS / 60_000L) + " minutes; letting it go on.");
					captureOlympiadTokens(bot, player);
					_olympiad.remove(bot.getId());
					entry._applied = null;
					return false;
				}
				entry._applied = null; // after the game the hunt is put on again
				return true;
			}
			case QUEUED:
			{
				if (HotOlympiad.queueAction(player.isDead(), player.getInventory().getSize(), player.getInventoryLimit(), System.currentTimeMillis() - signed._since) == HotOlympiad.QueueAction.LEAVE)
				{
					if (PhantomOlympiadBridge.unregister(player))
					{
						_olympiad.remove(bot.getId());
						entry._applied = null;
						bot.getDecisions().add(LivingClock.now(), "olympiad", "Left the real Grand Olympiad queue (dead, bag nearly full, or waited long enough)");
						return false;
					}
					return olympiadStage(signed, player) != HotOlympiad.Stage.IDLE; // picked for a game meanwhile: the next tick sees it in the game
				}
				if (!player.isDead())
				{
					PhantomManager.getInstance().setLivingIdle(player, true); // waits where it stands, as a player does
					entry._applied = null;
				}
				return true;
			}
			default:
			{
				if (player.isTeleporting())
				{
					return true; // the game's return teleport has not landed
				}
				captureOlympiadTokens(bot, player);
				_olympiad.remove(bot.getId());
				entry._applied = null;
				bot.getDecisions().add(LivingClock.now(), "olympiad", "Out of the real Grand Olympiad (its game is over or the queue dropped it)");
				return false;
			}
		}
	}

	public boolean isHot(long id)
	{
		return _hot.containsKey(id) || _pending.contains(id);
	}

	/**
	 * Pays a bot whose live character is in the world.
	 * @param id a bot id
	 * @param adena the adena
	 * @return false when the bot has no live character (pay its row instead)
	 */
	public boolean payHot(long id, long adena)
	{
		final HotEntry entry = _hot.get(id);
		final Player player = (entry == null) ? null : entry._player;
		if (player == null)
		{
			return false;
		}
		player.addAdena(ItemProcessType.REWARD, (int) Math.min(Integer.MAX_VALUE, adena), null, false);
		EconomyLedger.get().hotAdjust(id, Math.min(Integer.MAX_VALUE, adena)); // recorded by the payer already: not live play
		return true;
	}

	/**
	 * @param id a bot id
	 * @return the adena of the bot's live character, or -1 when it has none (read its row instead)
	 */
	public long hotAdena(long id)
	{
		final HotEntry entry = _hot.get(id);
		final Player player = (entry == null) ? null : entry._player;
		return (player == null) ? -1L : player.getAdena();
	}

	/**
	 * Takes adena from a bot's live character.
	 * @param id the bot's id
	 * @param adena the adena
	 * @return false when the bot has no live character (charge its row instead)
	 */
	public boolean chargeHot(long id, long adena)
	{
		final HotEntry entry = _hot.get(id);
		final Player player = (entry == null) ? null : entry._player;
		if (player == null)
		{
			return false;
		}
		final long held = player.getAdena();
		final long taken = Math.max(0L, Math.min(Integer.MAX_VALUE, Math.min(adena, held)));
		player.reduceAdena(ItemProcessType.REWARD, (int) taken, null, false);
		EconomyLedger.get().hotAdjust(id, -taken); // recorded by the charger already: not live play
		return true;
	}

	/**
	 * Puts a bot whose cooldown failed back under watch, so a later scan retries it, but only while the run it belongs to
	 * is still going. Once that run has stopped (and whether or not a new one has started), the old copy must not enter
	 * the tracking: the character stays tracked by PhantomManager and the next run takes it back (see adoptOrphans).
	 * @return whether it was put back
	 */
	private boolean retrack(long generation, ColdBot bot, HotEntry existing, Player player, long now)
	{
		synchronized (_runLock)
		{
			if (_stopped || (generation != _generation.get()))
			{
				return false;
			}
			final HotEntry retry = (existing != null) ? existing : new HotEntry(bot);
			retry._player = player;
			retry._lastNearAt = now;
			_hot.put(bot.getId(), retry);
			return true;
		}
	}

	/**
	 * Runs a task's write only while no later run has started since the task began (a stop followed by a start in the
	 * same server). Between a stop and the next start the old run's writes are still safe, so they go ahead. The check
	 * and the write hold the run lock, so a start cannot slip in between them.
	 * @param generation the run the task was started in
	 * @param write the change to the task's bot
	 * @return whether the write ran
	 */
	private boolean inRun(long generation, Runnable write)
	{
		synchronized (_runLock)
		{
			if ((generation != _generation.get()) && !_stopped)
			{
				return false;
			}
			write.run();
			return true;
		}
	}

	/**
	 * Takes back Living Population characters that no run owns: one whose cooldown failed while the simulation was
	 * restarted, or one a stop could not remove. PhantomManager still tracks them, so a spawn for that bot would refuse
	 * (it is already live) while nothing here would ever cool it. The bot is hot-locked, so the resolver does not advance
	 * it while its character may still be in the world, and its cooldown is retried on every look until the character is
	 * gone; then the bot resumes cold from its row. A character is taken back only when two looks in a row find it
	 * unowned, so a spawn or cooldown of this run that is still finishing is left alone. Called on the resolver thread.
	 */
	private void adoptOrphans(List<ColdBot> bots, long now)
	{
		if (now < _nextOrphanSweepAt)
		{
			return;
		}
		_nextOrphanSweepAt = now + ORPHAN_SWEEP_MS;

		final Map<Long, Player> tracked = PhantomManager.getInstance().livingPopulationPhantoms();
		final Set<Long> seen = new HashSet<>();
		Map<Long, ColdBot> byId = null;
		for (Map.Entry<Long, Player> found : tracked.entrySet())
		{
			final long id = found.getKey();
			final HotEntry entry = _hot.get(id);
			if (((entry != null) && (entry._player == found.getValue())) || _pending.contains(id))
			{
				continue; // owned by this run, or its spawn or retry is still under way
			}
			seen.add(id);
			if (!_orphanSeen.contains(id))
			{
				continue; // first sighting: give a transition that is still finishing its chance
			}
			if (byId == null)
			{
				byId = new HashMap<>();
				for (ColdBot bot : bots)
				{
					byId.put(bot.getId(), bot);
				}
			}
			final ColdBot bot = byId.get(id);
			if ((bot != null) && bot.isHotLock() && !_orphans.contains(id))
			{
				continue; // a transition of this run holds the lock; it finishes on its own
			}
			adopt(id, bot, found.getValue(), now);
		}
		_orphanSeen = seen;
	}

	/** Locks the bot (when it is in this run) and retries its unowned character's cooldown on the game thread. */
	private void adopt(long id, ColdBot bot, Player player, long now)
	{
		if (_stopped)
		{
			return;
		}
		if ((bot != null) && _orphans.add(id))
		{
			bot.setHotLock(true);
			bot.setPhase("hot");
			bot.setUpdatedAt(now);
			bot.getDecisions().add(now, null, "Found its character still in the world with no owner (left over from a restart or a stop). Taking it back");
			_dao.update(bot);
			LOGGER.warning("LivingPopulation: taking back the unowned character of bot " + id + " (objId=" + player.getObjectId() + ").");
		}
		_pending.add(id);
		final long generation = _generation.get();
		dispatch(() ->
		{
			boolean removed = false;
			try
			{
				removed = PhantomManager.getInstance().coolLivingPopulationPhantom(player);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not remove the unowned character of bot " + id + ": " + e.getMessage(), e);
			}
			final boolean gone = removed;
			complete(() -> inRun(generation, () ->
			{
				_pending.remove(id);
				if (!gone)
				{
					return; // still in the world: the bot stays locked and the next look retries
				}
				_orphans.remove(id);
				if (bot != null)
				{
					bot.setPhase("cold");
					bot.setUpdatedAt(LivingClock.now());
					bot.setLastResolvedAt(LivingClock.now());
					bot.setHotLock(false);
					bot.getDecisions().add(LivingClock.now(), null, "Its unowned character is gone. Back to cold with " + carried(bot));
					_dao.update(bot);
				}
			}));
		});
	}

	/** Runs handoff work on a game thread, counted in {@link #_inFlight} until it ends. */
	private void dispatch(Runnable work)
	{
		_inFlight.incrementAndGet();
		try
		{
			ThreadPool.execute(() ->
			{
				try
				{
					work.run();
				}
				finally
				{
					_inFlight.decrementAndGet();
				}
			});
		}
		catch (RuntimeException e)
		{
			_inFlight.decrementAndGet();
			throw e;
		}
	}

	/**
	 * The server is shutting down (FPC-402); the resolver has already stopped. Stops new activations and makes any spawn still in flight cool itself
	 * on completion (as {@link #shutdown()}), waits for the work already dispatched to the game threads, applies the transitions it handed back, then
	 * writes every hot character's progress (level, experience, purse, consumables, place) to its row, so a hot bot's last minutes are not lost. The
	 * characters stay in the world for the shutdown's own save; their rows stay hot-locked, which the next start clears. Driven characters of real
	 * players (pilots) are left as before.
	 * @param waitMs how long to wait for the dispatched work
	 */
	public void quiesceForShutdown(long waitMs)
	{
		synchronized (_runLock)
		{
			_stopped = true;
			_generation.incrementAndGet(); // an activation dispatched before this sees itself stale and cools its character
		}
		final long deadline = System.currentTimeMillis() + waitMs;
		while ((_inFlight.get() > 0) && (System.currentTimeMillis() < deadline))
		{
			try
			{
				Thread.sleep(20);
			}
			catch (InterruptedException e)
			{
				Thread.currentThread().interrupt();
				break;
			}
		}
		if (_inFlight.get() > 0)
		{
			LOGGER.warning("LivingPopulation: " + _inFlight.get() + " handoff task(s) were still running after " + (waitMs / 1000L) + "s at shutdown.");
		}
		drainCompletions();
		int saved = 0;
		int failed = 0;
		final long now = LivingClock.now();
		for (Map.Entry<Long, HotEntry> hot : _hot.entrySet())
		{
			final HotEntry entry = hot.getValue();
			final Player player = entry._player;
			final ColdBot bot = entry._bot;
			if ((player == null) || (bot == null) || _pilots.contains(hot.getKey()) || (World.getInstance().findObject(player.getObjectId()) == null))
			{
				continue;
			}
			try
			{
				synchronized (bot)
				{
					captureForShutdown(bot, player, now);
					bot.setLastResolvedAt(now);
					if (_dao.update(bot))
					{
						saved++;
					}
					else
					{
						failed++;
					}
				}
			}
			catch (Exception e)
			{
				failed++;
				LOGGER.log(Level.WARNING, "LivingPopulation: could not save hot bot " + bot.getId() + " at shutdown: " + e.getMessage(), e);
			}
		}
		LOGGER.info("LivingPopulation: saved " + saved + " hot bot(s) at shutdown" + ((failed > 0) ? (", " + failed + " failed") : "") + ".");
	}

	/**
	 * Cools every hot bot immediately (module stop). Sets the stopped flag first so no new activation starts and any
	 * in-flight spawn cools itself on completion, then cools the live ones. Must be invoked on the game thread, since it
	 * removes {@link Player} objects inline; {@link LivingPopulationManager#stop()} is the only caller.
	 */
	public void shutdown()
	{
		synchronized (_runLock)
		{
			_stopped = true;
			_generation.incrementAndGet(); // invalidate any activation dispatched in this run but not yet completed
		}
		drainCompletions(); // transitions queued for the resolver, which has stopped: apply them here
		_pinned.clear();
		_stuck = List.of();
		_olympiad.keySet().removeIf(id -> !_hot.containsKey(id));
		for (Long id : _hot.keySet())
		{
			final HotEntry entry = _hot.remove(id);
			if ((entry == null) || (entry._player == null))
			{
				continue;
			}
			if (_pilots.contains(id))
			{
				_hot.put(id, entry); // detachPilot takes it out and gives the bag back
				final Player pilot = entry._player;
				detachPilot(id);
				PhantomManager.getInstance().stopAutopilot(pilot); // a real player's character: handed back, never cooled
				continue;
			}
			final Player player = entry._player;
			final ColdBot bot = entry._bot;
			try
			{
				// Capture the hot character's progress into the row while it is still hot-locked (safe), then despawn, then
				// clear the lock ONLY if removal is verified. Clearing the lock before removal would leave a cold-eligible
				// row while the character is still live (the same invariant cool() protects).
				if (bot != null)
				{
					if (World.getInstance().findObject(player.getObjectId()) != null)
					{
						synchronized (bot)
						{
							captureForShutdown(bot, player, LivingClock.now());
						}
					}
				}
				final boolean removed = PhantomManager.getInstance().coolLivingPopulationPhantom(player);
				if (bot != null)
				{
					bot.setPhase("cold");
					// Re-anchor the resolve clock so a resolver tick racing this shutdown cannot cold-simulate the whole
					// hot span again from a stale lastResolvedAt (which still points before activation).
					bot.setLastResolvedAt(LivingClock.now());
					if (removed)
					{
						bot.setHotLock(false); // only once the character is verified gone
						bot.getDecisions().add(LivingClock.now(), null, "Cooled back to cold: the simulation is stopping. Kept " + carried(bot));
					}
					else
					{
						LOGGER.warning("LivingPopulation: shutdown could not remove hot bot " + id + "; leaving it hot-locked; the next run takes its character back.");
					}
					_dao.update(bot);
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: shutdown cooldown failed for bot " + id + ": " + e.getMessage(), e);
			}
		}
		// Drop transient tracking so a later start() (after configure() clears _stopped) begins clean.
		drainCompletions();
		_pending.clear();
		_partied.clear();
		_olympiad.clear(); // the server drops a logged-out noble from its queue itself; every bot was unregistered above or is in a game that ends with the character
		_retryAfter.clear();
		_joinAt.clear();
		_pulled.clear();
		// Bots locked for taking back a character are cleared at the next load (see LivingPopulationManager.start), and
		// the character, if still tracked, is found again by the next run.
		_orphans.clear();
		_orphanSeen = new HashSet<>();
		_nextOrphanSweepAt = 0;
	}

	/**
	 * Copies a hot character's progress into its row: level, experience, purse, consumables and position. A trip that was
	 * under way continues from where the character actually stands: a walk is re-timed from here to its target, and a
	 * timed stay (casting, shopping, AFK) keeps its end time. Caller holds the bot's monitor.
	 */
	private boolean signsZone(ColdLife.Context life, ColdBot bot)
	{
		final ZoneCatalog.Zone zone = (life == null) ? null : life.catalog().zone(bot.getZone());
		return (zone != null) && zone.isSevenSigns();
	}

	/** @return whether the live body stands inside a Catacomb or Necropolis island */
	private static boolean inDungeonAt(ColdLife.Context life, Player player)
	{
		final ZoneCatalog.Island island = (life == null) ? null : life.catalog().islandAt(new Point(player.getX(), player.getY(), player.getZ()));
		final ZoneCatalog.Zone zone = (island == null) ? null : life.catalog().zone(island.name());
		return (zone != null) && zone.isSevenSigns();
	}

	/** @return whether the row stands inside a Catacomb or Necropolis (the island of the dungeon, which is named after its zone) */
	private boolean inDungeon(ColdLife.Context life, ColdBot bot)
	{
		final ZoneCatalog.Island island = (life == null) ? null : life.catalog().islandAt(new Point(bot.getX(), bot.getY(), bot.getZ()));
		final ZoneCatalog.Zone zone = (island == null) ? null : life.catalog().zone(island.name());
		return (zone != null) && zone.isSevenSigns();
	}

	/**
	 * Makes the row's registration a real one in the server's Seven Signs, so the dungeon gatekeepers and the server's own ejection treat the body as a member of
	 * its side: a new member is registered (Dusk is refused when its own clan holds a castle, checked here on the live clan), and a member that changed sides
	 * while cold (the no-schedule mode, ColdLife.joinSide) is moved over with its seal vote.
	 */
	private void mirrorSigns(ColdBot bot, Player phantom)
	{
		final SevenSignsRules.State state = ColdLife.signsState();
		if ((bot.getId() > 0) && ColdLife.isMember(bot, state)) // never a real player's character on autopilot (negative id): its registration is its own
		{
			final SevenSigns signs = SevenSigns.getInstance();
			final int side = bot.getSignsCabal();
			final int server = signs.getPlayerCabal(phantom.getObjectId());
			final boolean voted = (server != SevenSignsRules.CABAL_NULL) && (signs.getPlayerSeal(phantom.getObjectId()) != SevenSigns.SEAL_NULL); // an older registration with a vote
			if (server == SevenSignsRules.CABAL_NULL)
			{
				if ((side == SevenSignsRules.CABAL_DUSK) && state.castleDusk() && (phantom.getClan() != null) && (phantom.getClan().getCastleId() > 0))
				{
					bot.setSigns(0, 0); // the server would have refused it
					ColdLife.duskRefused(bot, state.cycle());
				}
				else
				{
					signs.setLivingMember(phantom.getObjectId(), side); // its side only: no vote in the server's seal count
				}
			}
			else if ((server != side) || voted)
			{
				signs.setLivingMember(phantom.getObjectId(), side);
			}
		}
	}

	/** Reads the registration back: the server's Seven Signs are the truth for a body (its side and seal, else none). */
	private void captureSigns(ColdBot bot, Player player)
	{
		final SevenSignsRules.State state = ColdLife.signsState();
		final SevenSigns signs = SevenSigns.getInstance();
		final int server = signs.getPlayerCabal(player.getObjectId());
		if ((state != null) && (server != SevenSignsRules.CABAL_NULL))
		{
			final int seal = signs.getPlayerSeal(player.getObjectId());
			bot.setSigns((seal == SevenSigns.SEAL_NULL) ? SevenSignsRules.SEAL_STRIFE : seal, state.cycle()); // a bot casts no real vote; its own (the bots' Strife contest) is Strife
			bot.setSignsSide(server, bot.getSignsRound());
		}
		else if (state != null)
		{
			bot.setSigns(0, 0);
		}
	}

	private void captureForShutdown(ColdBot bot, Player player, long now)
	{
		final Signed signed = _olympiad.get(bot.getId());
		if (signed != null)
		{
			final HotOlympiad.Stage stage = olympiadStage(signed, player);
			if (stage == HotOlympiad.Stage.QUEUED)
			{
				PhantomOlympiadBridge.unregister(player); // out of the server's queue before the character goes
			}
			else if (stage == HotOlympiad.Stage.IN_GAME)
			{
				// Everything is captured (level, experience, SP, purse, items, tokens) except what the stadium makes false: the row keeps the place,
				// health and trip it had before the game (the last refresh skipped the game, so these are the last known).
				final HotOlympiad.Place before = HotOlympiad.Place.of(bot);
				capture(bot, player, now);
				before.restore(bot);
				return;
			}
		}
		capture(bot, player, now);
	}

	private void capture(ColdBot bot, Player player, long now)
	{
		closeLiveStore(bot, player); // cooling, shutdown or logout: the unsold goods go back to the row's bag before the character is read
		captureLive(bot, player, now);
	}

	/** The capture of a bot that stays hot: a store it sits in stays open (its goods are not loot, see {@code livingReviewBag}). */
	private void captureLive(ColdBot bot, Player player, long now)
	{
		final int level = player.getLevel();
		bot.setLevel(level);
		bot.setExpIntoLevel(Math.max(0L, player.getExp() - ExperienceData.getInstance().getExpForLevel(level)));
		final LivingClans clans = _clans;
		if (clans != null)
		{
			clans.collect(bot, player); // a Blood Mark it picked up for real leaves the character for the clan warehouse
		}
		if ((clans != null) && (player.getAdena() > bot.getAdena()))
		{
			// A real deposit: the tithe leaves the character's inventory and waits to enter the clan warehouse.
			final long paid = clans.tithe(bot, player.getAdena() - bot.getAdena(), player.getAdena());
			if (paid > 0L)
			{
				player.reduceAdena(ItemProcessType.TRANSFER, (int) paid, null, false);
			}
		}
		EconomyLedger.get().livePlay(bot, bot.getAdena(), player.getAdena(), now); // shortcut: adena from its private store sales is booked as live play income, not as a store sale, until the ledger gets a store flow
		bot.setAdena(player.getAdena()); // capture the shared purse (hot earnings/spends) back to the row
		if (bot.getSkills() != null)
		{
			bot.setSp(player.getSp()); // SP earned for real, spent only at the trainer (the row's skills are the source of truth)
		}
		if ((_life != null) && (_life.hennas() != null))
		{
			bot.setHennas(String.join(",", PhantomManager.getInstance().livingHennasOf(player).stream().map(String::valueOf).toList())); // the live symbols are the truth between ticks
		}
		captureGear(bot, player, now); // upgrades first, then capture supplies matching the resulting weapon
		captureSupplies(bot, player);
		if (PhantomManager.livingBuysCrystals())
		{
			// The summoning crystals it still holds replace the row's (the live summons and upkeep spent the rest).
			PhantomManager.getInstance().captureLivingCrystals(player).forEach((crystal, count) ->
			{
				final long had = bot.getItems().carried().getOrDefault(crystal, 0L);
				if (count > had)
				{
					bot.getItems().takeIn(crystal, count - had);
				}
				else if (count < had)
				{
					bot.getItems().remove(crystal, had - count);
				}
			});
		}
		capturePetItems(bot, player);
		captureManorItems(bot, player);
		PhantomManager.getInstance().setLivingSow(player, ColdLife.manorPlan(bot, false)); // its cold verdict on sowing, for the live hunt
		capturePet(bot, player);
		if (!_pilots.contains(bot.getId())) // never a player's own character on autopilot: its Noblesse Gate Passes are its player's, not a bot's winnings
		{
			captureOlympiadTokens(bot, player); // the winner's tokens of a real Olympiad game
		}
		if (_carryHpMp)
		{
			// The cold fight loop carries on from the HP and MP the character has (a dead one comes back whole after its recovery).
			bot.setSimHp(player.isDead() ? -1 : player.getCurrentHp());
			bot.setSimMp(player.isDead() ? -1 : player.getCurrentMp());
			bot.setCarriedState(player.isDead() ? CarriedState.NONE.withPenalty(player.getDeathPenaltyBuffLevel()) : captureCarried(player)); // a dead bot keeps only its death penalty
		}
		captureSigns(bot, player);
		if (!player.isInsideZone(ZoneId.CLAN_HALL)) // in its clan's hall the row keeps the town's arrival point (a spawn or the exit from the hall would land inside)
		{
			bot.setX(player.getX());
			bot.setY(player.getY());
			bot.setZ(player.getZ());
		}
		// The Newbie Helper's buffs it still has on the character set the row's (the level they were cast at is kept).
		final long buffLeft = PhantomManager.getInstance().livingNewbieBuffLeft(player);
		if (buffLeft > 0L)
		{
			bot.setNewbieBuff(now + buffLeft, (bot.getNewbieBuffLevel() > 0) ? bot.getNewbieBuffLevel() : level);
		}
		else
		{
			bot.setNewbieBuff(0L, 0); // gone on the character (ran out, a death): the row matches, since activation put the row's buffs on it
		}

		final TravelLeg leg = bot.getLeg();
		if ((leg != null) && !ColdLife.isHunting(bot.getActivity()))
		{
			final Point here = new Point(player.getX(), player.getY(), player.getZ());
			final ColdLife.Context life = _life;
			if (leg.from().equals(leg.to()) || (life == null))
			{
				bot.setLeg(new TravelLeg(here, here, leg.startAt(), leg.endAt()));
			}
			else if ((ColdLife.TO_ZONE.equals(bot.getActivity()) || ColdLife.TO_ENTRANCE.equals(bot.getActivity())) && (HandoffPolicy.planarDistance(here.x(), here.y(), leg.from().x(), leg.from().y()) > TELEPORT_START_RANGE))
			{
				// Still walking up to the gatekeeper: the trip begins with the teleport, so it keeps its start and its time.
			}
			else if (ColdLife.CLASS_MASTER.equals(bot.getActivity()) || ColdLife.TRAINER.equals(bot.getActivity()) || ColdLife.NEWBIE_GUIDE.equals(bot.getActivity()) || ColdLife.SIGNS_PRIEST.equals(bot.getActivity()))
			{
				// The visit keeps its end time: the bot stands before the NPC, never on it, so a walk re-timed from here to the
				// NPC would always end a moment from now and the visit (and its overtime) would never be over.
				bot.setLeg(new TravelLeg(here, leg.to(), leg.startAt(), leg.endAt()));
			}
			else
			{
				bot.setLeg(TravelLeg.walk(here, leg.to(), now, ColdLife.travelSpeed(bot, life.travel().moveSpeed()))); // a ride goes on at the strider's speed
			}
		}
	}

	/**
	 * While live, every scan: puts on the better pieces it picked up (a ring, a helmet) without waiting until it cools, and
	 * records what it wears on the row. With item storage the rest of its loot moves into the row's bag under the cold
	 * bag rules (3.0's: slots, the weight cap, leaving its least valuable slot behind for better loot, or the new loot
	 * where it lay), so a live bot's bag fills, goes to town and drops loot exactly as a cold one's does.
	 */
	private void wearPickedUp(ColdBot bot, Player player, long now)
	{
		final ColdLife.Context life = _life;
		final ColdLife.GearShop shop = (life == null) ? null : life.gear();
		if ((shop == null) || (bot.getGear() == null) || (World.getInstance().findObject(player.getObjectId()) == null))
		{
			return;
		}
		final boolean intake = life.storage() != null;
		final LivingGear.Fit fit = ColdLife.fitOf(bot, shop);
		final PhantomManager.LivingBag bag = PhantomManager.getInstance().livingReviewBag(player, fit, shop.items(), shop::wearable, intake);
		for (LivingGear.Change change : bag.worn())
		{
			bot.getDecisions().add(now, null, "Picked up " + LivingGear.describe(change, fit) + " and put it on");
		}
		if (intake && !bag.items().isEmpty())
		{
			takeLoot(bot, bag.items(), life, now);
		}
		if (!bag.worn().isEmpty())
		{
			ColdLife.setGear(bot, PhantomManager.getInstance().livingGearOf(player), shop);
		}
	}

	/** Loot a live bot picked up goes into the row's bag under the cold bag rules (what does not fit is left behind), with the same decision lines. */
	private static void takeLoot(ColdBot bot, Map<Integer, Long> loot, ColdLife.Context life, long now)
	{
		final List<DecisionLog.Event> events = new ArrayList<>();
		ColdLife.pickUp(bot, loot, life, events);
		for (DecisionLog.Event event : events)
		{
			bot.getDecisions().add(now, event.key(), event.text());
		}
	}

	/**
	 * With gear kept per slot: the live character puts on the better pieces it picked up, the rest of its loot leaves the
	 * bag for the row's own bag of items (or, without item storage, the row's loot value), sold or kept on its next town
	 * visit as a cold bot's is, and the row records what it wears. Game thread, under the bot's monitor.
	 */
	private void captureGear(ColdBot bot, Player player, long now)
	{
		if (PhantomManager.getInstance().isLivingFishing(player) || PhantomManager.getInstance().isLivingMounted(player))
		{
			return; // the rod is in its hands, or riding took its weapon off: the row keeps the gear it set off with
		}
		final ColdLife.Context life = _life;
		final ColdLife.GearShop shop = (life == null) ? null : life.gear();
		if ((shop == null) || (bot.getGear() == null))
		{
			return;
		}
		if (World.getInstance().findObject(player.getObjectId()) == null)
		{
			// Left the world outside the simulation: only read what it wears, do not touch its bag.
			ColdLife.setGear(bot, PhantomManager.getInstance().livingGearOf(player), shop);
			captureAugment(bot, player);
			return;
		}
		final LivingGear.Fit fit = ColdLife.fitOf(bot, shop);
		final PhantomManager.LivingBag bag = PhantomManager.getInstance().livingReviewBag(player, fit, shop.items(), shop::wearable, true);
		for (LivingGear.Change change : bag.worn())
		{
			bot.getDecisions().add(now, null, "Picked up " + LivingGear.describe(change, fit) + " and put it on");
		}
		final TownStock townStock = _townStock;
		if (life.storage() != null)
		{
			// What it picked up leaves the live bag for the row's bag under the cold bag rules, saved with the row right after, so it is counted once.
			if (!bag.items().isEmpty())
			{
				takeLoot(bot, bag.items(), life, now);
			}
		}
		else if ((townStock != null) && (bot.getTown() != null))
		{
			// The items go to the town's stock; their owner is paid when they sell in a shop or the stock clears.
			bag.items().forEach((itemId, count) ->
			{
				townStock.add(bot.getTown(), bot.getId(), itemId, count);
				EconomyLedger.get().move(EconomyLedger.Move.HUNTED, bot.getTown(), itemId, count, 0L, now);
			});
		}
		else if (bag.loot() > 0)
		{
			bot.setLoot(Math.min(ColdEconomy.MAX_ADENA, bot.getLoot() + bag.loot()));
		}
		ColdLife.setGear(bot, PhantomManager.getInstance().livingGearOf(player), shop);
		captureAugment(bot, player);
	}

	/**
	 * The augmentation on the live weapon is the row's (an augmented weapon it wears is read back). A live weapon with none
	 * leaves the row's alone: the row's was made this step and the next one puts it on the weapon.
	 */
	private static void captureAugment(ColdBot bot, Player player)
	{
		final int augment = PhantomManager.getInstance().livingAugmentOf(player);
		if (augment != 0)
		{
			bot.setAugment(PhantomManager.getInstance().livingGearOf(player).getOrDefault(LivingGear.Slot.WEAPON, 0), augment);
		}
	}

	/** A hot bot's private store: staged by the life step (its goods already out of the row's bag), live once the character sits in it. */
	private static final class Staged
	{
		private final List<BotStores.Line> _sell;
		private final List<BotStores.Line> _buy; // shortcut: one buy line, priced when staged and not refreshed when the shelf restocks; the store closes with the break (reprice when buy stores matter)
		private final List<BotStores.Line> _craft; // a dwarven manufacture store's recipes (recipe item id, 1, fee); nothing of the bot's bag is staged for it
		private boolean _live;

		private Staged(List<BotStores.Line> sell, List<BotStores.Line> buy, List<BotStores.Line> craft)
		{
			_sell = sell;
			_buy = buy;
			_craft = craft;
		}
	}

	private final ConcurrentHashMap<Long, Staged> _stores = new ConcurrentHashMap<>();

	/** @return whether a hot bot has a private store staged or open */
	public boolean hasStore(long id)
	{
		return _stores.containsKey(id);
	}

	/**
	 * Stages a hot bot's private store; the live character opens it once it sits.
	 * @param bot the bot (its goods are already out of the row's bag)
	 * @param sell the lines to sell
	 * @param buy the lines to buy
	 * @return whether it was staged (not for a bot with no live character here)
	 */
	public boolean stageStore(ColdBot bot, List<BotStores.Line> sell, List<BotStores.Line> buy)
	{
		return stageStore(bot, sell, buy, List.of());
	}

	/**
	 * Stages a hot bot's private store, or, with {@code craft} lines, its dwarven manufacture store.
	 * @param bot the bot
	 * @param sell the lines to sell
	 * @param buy the lines to buy
	 * @param craft the recipes to list (recipe item id, 1, fee)
	 * @return whether it was staged
	 */
	public boolean stageStore(ColdBot bot, List<BotStores.Line> sell, List<BotStores.Line> buy, List<BotStores.Line> craft)
	{
		final HotEntry entry = _hot.get(bot.getId());
		if ((entry == null) || (entry._player == null) || _pilots.contains(bot.getId()))
		{
			return false; // an autopilot is a real player's own character: never given a store
		}
		return _stores.putIfAbsent(bot.getId(), new Staged(sell, buy, craft)) == null;
	}

	/**
	 * Closes a hot bot's store. An open store is read from the character itself (what players bought is gone), a store that never
	 * went live returns everything staged; {@link BotStores#closeBack} is the rule.
	 * @param bot the bot
	 * @param character the live character the caller holds (the entry may already be out of {@code _hot} when cooling), or null to look it up
	 * @return the goods left unsold, for the row's bag (item id to count)
	 */
	public Map<Integer, Long> unstageStore(ColdBot bot, Player character)
	{
		final Staged staged = _stores.remove(bot.getId());
		if (staged == null)
		{
			return new HashMap<>();
		}
		final HotEntry entry = _hot.get(bot.getId());
		final Player player = (character != null) ? character : ((entry == null) ? null : entry._player);
		Map<Integer, Long> onCharacter = Map.of();
		if (staged._live)
		{
			if (player == null)
			{
				LOGGER.warning("LivingPopulation: " + bot.getName() + " had a private store open but no character to close it on: its unsold goods are not returned to the bag.");
			}
			else
			{
				onCharacter = PhantomManager.getInstance().livingCloseStore(player);
			}
		}
		final Map<Integer, Long> back = BotStores.closeBack(staged._live, staged._sell, onCharacter);
		LOGGER.info("LivingPopulation: " + bot.getName() + " closed its private store, " + back + " unsold");
		return back;
	}

	/** Closes a live character's store into the row's bag (cooling, a changed activity, shutdown). Caller holds the bot's monitor. */
	private void closeLiveStore(ColdBot bot, Player player)
	{
		if (_stores.containsKey(bot.getId()))
		{
			unstageStore(bot, player).forEach((itemId, count) -> bot.getItems().takeIn(itemId, count));
		}
	}

	/** Opens a staged store when the character sits, and closes an open one the character left (stood up, fought or died). Game thread, under the bot's monitor. */
	private void tendLiveStore(Player player, ColdBot bot)
	{
		final Staged staged = _stores.get(bot.getId());
		if (staged == null)
		{
			return;
		}
		final PhantomManager phantoms = PhantomManager.getInstance();
		if (staged._live)
		{
			if (!player.isSitting() || player.isDead() || phantoms.isLivingEngaged(player) || (player.getPrivateStoreType() == org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType.NONE))
			{
				closeLiveStore(bot, player);
			}
		}
		else if (player.isSitting() && !player.isDead() && !phantoms.isLivingEngaged(player))
		{
			final List<BotStores.Line> rejected = staged._craft.isEmpty() ? phantoms.livingOpenStore(player, staged._sell, staged._buy) : phantoms.livingOpenWorkshop(player, staged._craft);
			if (player.getPrivateStoreType() == org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType.NONE)
			{
				closeLiveStore(bot, player); // nothing could be listed (a no-store zone, a refused item): everything goes back to the bag
				ColdLife.deferStore(bot, LivingClock.now()); // and it does not restage the same store on the next step
				return;
			}
			rejected.stream().filter(line -> staged._sell.stream().anyMatch(sold -> sold.itemId() == line.itemId())).forEach(line -> bot.getItems().takeIn(line.itemId(), line.count())); // sell lines it could not list (a buy line has no goods to return)
			staged._live = true; // from here the close reads the character, not _sell, so the refused lines above are not returned twice
			LOGGER.info("LivingPopulation: " + bot.getName() + " sits in a private store in " + bot.getTown() + " (" + staged._sell.size() + " sell lines, " + staged._buy.size() + " buy lines, " + staged._craft.size() + " manufacture lines, " + rejected.size() + " refused)");
		}
	}

	/** The progress a cooled bot carries back to its row, in plain words for its decision log. */
	private static String carried(ColdBot bot)
	{
		return "level " + bot.getLevel() + ", " + DecisionLog.num(bot.getAdena()) + " adena, " + DecisionLog.num(bot.getSoulshots()) + " soulshots, " + DecisionLog.num(bot.getPotions()) + " potions, " + DecisionLog.num(bot.getEscapes()) + " Scrolls of Escape";
	}

	/** Snapshot of the online real players' positions, taken once per scan from a stable copy of the player list. */
	private Observers observers()
	{
		// Copy the live player collection once so a player logging in mid-scan cannot desync the array size from the
		// iteration (which would silently drop that player from proximity checks for the tick).
		final List<Player> players = new ArrayList<>(World.getInstance().getPlayers());
		int count = 0;
		final int[] xs = new int[players.size()];
		final int[] ys = new int[players.size()];
		final int[] zs = new int[players.size()];
		for (Player player : players)
		{
			// Real humans only: online, with a network client, not a buddy bot. Hot living-population characters are
			// buddy bots, so they never count themselves (or each other) as observers. Living bots live in the main world
			// (instance 0), so a player inside an instance cannot see them, as the world's own visibility rule says.
			if ((player != null) && player.isOnline() && (player.getClient() != null) && !player.isBuddyBot() && (player.getInstanceId() == 0))
			{
				xs[count] = player.getX();
				ys[count] = player.getY();
				zs[count] = player.getZ();
				count++;
			}
		}
		return new Observers(xs, ys, zs, count);
	}

	private static class Observers
	{
		private final int[] _xs;
		private final int[] _ys;
		private final int[] _zs;
		private final int _count;

		private Observers(int[] xs, int[] ys, int[] zs, int count)
		{
			_xs = xs;
			_ys = ys;
			_zs = zs;
			_count = count;
		}

		/** @return 0 when any real player is online (for HandoffAllHot, where distance does not matter), or -1 when there is none */
		private double anyone()
		{
			return (_count > 0) ? 0.0 : -1.0;
		}

		/** @return the map distance to the nearest observer on the same level (see {@link #OBSERVER_Z_RANGE}), or -1 when there are none */
		private double nearest(int x, int y, int z)
		{
			double best = -1.0;
			for (int i = 0; i < _count; i++)
			{
				if (Math.abs(z - _zs[i]) > OBSERVER_Z_RANGE)
				{
					continue; // another floor or level: it cannot see this bot
				}
				final double distance = HandoffPolicy.planarDistance(x, y, _xs[i], _ys[i]);
				if ((best < 0.0) || (distance < best))
				{
					best = distance;
				}
			}
			return best;
		}
	}
}
