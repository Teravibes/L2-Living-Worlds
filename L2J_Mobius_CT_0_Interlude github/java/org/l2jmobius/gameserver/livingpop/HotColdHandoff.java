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
import java.util.function.Consumer;
import java.util.function.IntPredicate;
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
	private LivingMovement _livingMovement; // made on first use: holds only this manager, so a second copy made by a racing thread is harmless

	LivingMovement livingMovement()
	{
		LivingMovement helper = _livingMovement;
		if (helper == null)
		{
			helper = new LivingMovement(this);
			_livingMovement = helper;
		}
		return helper;
	}

	private LivingTownMovement _livingTownMovement; // made on first use: holds only this manager, so a second copy made by a racing thread is harmless

	LivingTownMovement livingTownMovement()
	{
		LivingTownMovement helper = _livingTownMovement;
		if (helper == null)
		{
			helper = new LivingTownMovement(this);
			_livingTownMovement = helper;
		}
		return helper;
	}

	private LivingStateCapture _livingStateCapture; // made on first use: holds only this manager, so a second copy made by a racing thread is harmless

	LivingStateCapture livingStateCapture()
	{
		LivingStateCapture helper = _livingStateCapture;
		if (helper == null)
		{
			helper = new LivingStateCapture(this);
			_livingStateCapture = helper;
		}
		return helper;
	}

	static final Logger LOGGER = Logger.getLogger(HotColdHandoff.class.getName());

	/** The karma a cursed weapon gives its bearer (CursedWeapon.activate): a row holding this much kept it from a weapon it lost (FPC-612). */
	static final int CURSED_KARMA = 9_999_999;
	/** After a failed materialization, do not retry the same bot for this long, so a persistent failure cannot spin. */
	private static final long SPAWN_RETRY_BACKOFF_MS = 60_000L;
	// How often the handoff looks for a character it no longer owns (see adoptOrphans). One is taken back only when two
	// looks in a row find it, so a spawn or a cooldown that is still finishing is never mistaken for one.
	private static final long ORPHAN_SWEEP_MS = 30_000L;

	// Phase 5 hot travel. A walking leg ends when the live character is this close to its target.
	static final double ARRIVE_RANGE = 250.0;
	// Each move order covers at most this much of a long walk, so pathfinding only ever solves a short hop. A target
	// within DIRECT_WALK_RANGE is walked to in one order. When the straight heading is blocked, headings turned to either
	// side and shorter hops are tried.
	static final double WAYPOINT_STEP = 1500.0;
	static final double DIRECT_WALK_RANGE = 2500.0; // the engine skips pathfinding for a player's move over 3000
	static final double[] WAYPOINT_STEPS =
	{
		WAYPOINT_STEP,
		800.0
	};
	static final double[] WAYPOINT_TURNS =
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
	static final double ROUTE_POINT_RANGE = 100.0;
	// Within this of a town errand stop (grocer, gatekeeper), the stop counts as reached.
	static final double ERRAND_RANGE = 150.0;
	// Each bot heads for its own spot this far around an errand stop, so several in town at once do not stack on one
	// point in front of the grocer, and counts it reached within ERRAND_SPOT_RANGE of it.
	static final double ERRAND_SPREAD_MIN = 50.0;
	static final double ERRAND_SPREAD_MAX = 110.0;
	static final double ERRAND_SPOT_RANGE = 40.0;
	private static final double RACE_MANAGER_RANGE = 100.0; // how close to the Race Manager it stands to bet (an NPC is talked to from about 150)
	// A spot this far above the street at an errand stop is a roof or a wall top: around Talking Island's grocery some
	// points have no street layer in the geodata at all, only the roof 200 to 300 above it.
	static final int ROOF_RISE = 120;
	// A live bot this close to an errand stop and on a roof above it is put back on the street.
	static final double ROOF_CHECK_RANGE = 600.0;
	// A bot stands this far in front of an NPC, on the side it faces (its spawn heading): the customer side of a counter
	// (FPC-333). Each bot starts at its own one of the first FRONT_DEPTHS distances and takes the first with street under
	// it from there, so bots at one NPC stand at different depths (FPC-350); every town NPC has one (checked on the
	// shipped geodata).
	static final int[] FRONT_DISTANCES =
	{
		80,
		100,
		120,
		140,
		160,
		60
	};
	// How many of the FRONT_DISTANCES a bot may start from (the last one, close to the NPC, is only a fallback).
	static final int FRONT_DEPTHS = 5;
	// Each bot stands up to this far to the side of the NPC's front spot, so several at one NPC stand spread before the
	// counter instead of on one point. A side blocked by a wall is mirrored to the other side before the bot falls back to
	// the middle (FPC-350: at the Dark Elf Village grocer one side is wall, so half the bots stood on one point).
	static final double FRONT_SIDE_SPREAD = 120.0;
	static final double[] FRONT_SIDE_SHARES =
	{
		1.0,
		-1.0,
		0.5,
		-0.5,
		0.25,
		-0.25
	};
	// A front spot more than this above or below the NPC is not on its floor.
	static final int FRONT_LEVEL_RANGE = 64;
	// Each bot walks a town walk up to this far beside its points (its own direction at every point), so a group of bots
	// heading for the same shop spreads over the street instead of walking in single file.
	static final double WALK_SPREAD = 80.0;
	// A town walk ends at a walk point with a clear straight way to the bot's spot within this range (FPC-333).
	static final double CLEAR_WAY_RANGE = 1500.0;
	// A bot without a town walk yet (still far from the town's walks) plans one again this often.
	static final long TOWN_WALK_REPLAN_MS = 5_000L;
	// The way from a walk's last point to the spot may be at most this many times the straight line (plus 100).
	static final double CLEAR_WAY_DETOUR = 1.5;
	// At each NPC in town a live bot stands a random 5 to 40 seconds before it moves on, so a group that arrived together
	// leaves one by one instead of all at once.
	static final int DWELL_MIN_MS = 5_000;
	static final int DWELL_MAX_MS = 40_000;
	// A live bot that comes into town looks around for a random 0 to this many milliseconds before its first errand, so a
	// group that arrives together sets off one by one (the order of its stops is its own, see TownErrands).
	private static final int ERRAND_START_MAX_MS = 15_000;
	// The errand step of a bot that has done its errands in town (it waits by the gatekeeper).
	static final int ERRANDS_DONE = Integer.MAX_VALUE;
	// On some town walks a bot stops for a few seconds at one of the walk points, as a player looking around.
	static final int WALK_PAUSE_PERCENT = 30;
	static final int WALK_PAUSE_MIN_MS = 2_000;
	static final int WALK_PAUSE_MAX_MS = 6_000;
	// A bot with this long still to wait in town (AFK, or no way on it can afford yet) does not stand at the gatekeeper:
	// it strolls between places within LOITER_RANGE of it, stays a random 20 to 60 seconds at each (sitting down at some),
	// and walks back to the gatekeeper LOITER_RETURN_MS before its wait is over.
	static final long LOITER_START_MS = 60_000L;
	static final long LOITER_RETURN_MS = 40_000L;
	static final double LOITER_RANGE = 1200.0;
	static final int LOITER_STAY_MIN_MS = 20_000;
	static final int LOITER_STAY_MAX_MS = 60_000;
	static final int LOITER_SIT_PERCENT = 30;
	// An AFK bot (a break or its off-hours, FPC-389) hangs out only on the town's street points, never at an NPC's front
	// spot (in some towns, Dwarven Village among them, those are in a doorway), within AFK_LOITER_RANGE of the gatekeeper and
	// at least AFK_SPACING from where another live bot hangs out; it sits 5 to 15 minutes at each, then strolls on.
	static final double AFK_LOITER_RANGE = 2000.0;
	static final double AFK_SPACING = 150.0;
	static final int AFK_STAY_MIN_MS = 5 * 60_000;
	static final int AFK_STAY_MAX_MS = 15 * 60_000;
	// Spawn headings of the town NPCs, by the stop point (the NPC's spawn position); -1 when none is known.
	static final Map<Point, Integer> STOP_HEADINGS = new ConcurrentHashMap<>();
	// A bot going hot appears this far from the shared point it stood on cold, and one standing within
	// SPAWN_STOP_RANGE of a shop or gatekeeper appears around the town's arrival point instead (FPC-292, FPC-293).
	static final double SPAWN_SPREAD_MIN = 80.0;
	static final double SPAWN_SPREAD_MAX = 320.0;
	static final double SPAWN_STOP_RANGE = 300.0;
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
	static final long STUCK_MS = 30_000L;
	// A bot attacked on the road fights back, but returns to its route after this long even if something keeps aggroing it.
	private static final long FIGHT_LIMIT_MS = 90_000L;
	// A dead live bot lies this long before it stands up in a town, like a player pressing "to village".
	private static final long REVIVE_DELAY_MS = 15_000L;
	// A live bot looks through its bag for better pieces it picked up this often, out of a fight (not only when it cools).
	private static final long WEAR_CHECK_MS = 60_000L;
	// The server's "to village" point is used when a town with shops is this close to it; otherwise the bot wakes at that town.
	static final double REVIVE_TOWN_RANGE = 5000.0;
	// A leg that starts this far from the character begins with a teleport (a gatekeeper), not a walk.
	static final double TELEPORT_START_RANGE = 3000.0;
	// A player further above or below than this (one world region's height) is on another floor or level and cannot see
	// the bot, however close it is on the map.
	private static final int OBSERVER_Z_RANGE = World.Z_REGION_SIZE;

	/** The bots whose row handed its B-grade crystals to the live character at heat-up: the capture reads the live count back for them, whatever happened to the lord's castle since. Reset at every heat-up. */
	final Set<Long> _crystalsGiven = ConcurrentHashMap.newKeySet();

	static class HotEntry
	{
		private final ColdBot _bot; // the cold row this hot character belongs to (for shutdown capture)
		private volatile Player _player; // null while the spawn is still in flight
		volatile long _lastNearAt;
		// Hot travel state, touched only by the life step on the game thread (under the bot's monitor).
		String _applied; // the activity the live character was last put into (null until the first life step)
		int _errandStep; // in town: the stop of _errands it heads for (ERRANDS_DONE when it has done them)
		boolean _guideDone; // in town: the Newbie Guide came first and is done (or not due) this visit
		long _guideFrom; // when it set off to the guide (0 for not yet): that walk is added to the town timer
		double _bestDistance = Double.MAX_VALUE; // closest it has come to the current walk target
		long _progressAt; // when it last gained ground
		long _fightingSince; // when it started fighting back on the road (0 = not fighting)
		private int _wyvern; // a castle lord's wyvern trip: 0 none, 1 riding its strider to the Wyvern Manager, 2 flying
		private long _wyvernSince; // when that stage began
		long _deadSince; // when the live character died (0 = alive)
		long _questLookAt; // when its hunting time was last fed to the quest stall timer (0: not hunting)
		private long _wearCheckAt; // when it next looks through its bag for better pieces to put on
		private volatile boolean _planNow; // a spot dispute sent it away: it plans even in a fight, once
		private long _planAfter; // a hunting bot that just went hot keeps hunting until then before it plans a trip (FPC-312)
		private long _flagSince; // wall clock ms it was first seen flagged while waiting out the flag before a town trip (0 = not waiting)
		private boolean _flagGaveUp; // the wait ran out and it went anyway: logged once
		// The planned route of the current walk (FPC-278): its waypoints, the next one, and what it leads to.
		List<Point> _route;
		int _routeIndex;
		Point _routeTarget;
		boolean _routeFailed; // no route could be planned from here: the straight walk is used until it moves on
		boolean _replanned; // stuck once on this route and planned again; stuck again places it at its next waypoint
		boolean _onWay; // V2 (FPC-734): the route is a walking way from town_ways.xml, not a plan of its own
		boolean _wayRefused; // V2: a walking way got stuck on this walk: it plans its own route to this target from now on
		Point _lastGood; // V2 (FPC-735): where it last walked or fought freely: a stuck bot walks back here
		Object _recoverKey; // V2: the trip (activity, town, zone) the watchdog last tried to free it on
		int _recoverCount; // V2: how often the watchdog tried to free it on that walk
		// V2 town lanes (FPC-736): when it last looked for a bot right ahead on its street, and when a pause behind one ends.
		long _laneLookAt;
		long _laneWaitUntil;
		// V2 counter spots (FPC-737): the stop whose talk spot it holds.
		Point _counterStop;
		// The town walk being followed (FPC-333): street points to its spot at an NPC, the next one, and the spot.
		List<Point> _townWalk;
		int _townWalkIndex;
		Point _townWalkTarget;
		long _townWalkPlannedAt;
		int _townWalkPause; // the walk point it stops at for a moment (-1 = none on this walk)
		long _townWalkPauseUntil;
		// This town visit (FPC-334): its own seed for the spots it stands at, the NPCs it visits in order (FPC-349) and when
		// it sets off to the first, how long it stands at the NPC it is at, and where it strolls while it waits.
		long _visitSeed;
		List<Point> _errands = List.of();
		long _errandsAfter;
		long _dwellUntil;
		// A class master visit that ran out of time before the bot reached the master: where it stands for its class change (FPC-387).
		private Point _masterSpot;
		Point _loiterSpot;
		long _loiterSince;
		long _loiterUntil;
		boolean _loiterSat;
		// Leaving town by gatekeeper: the town whose gatekeeper it walks to before it teleports, and since when.
		String _gatekeeperTown;
		private long _gatekeeperSince;
		// Stuck watchdog, touched only by the resolver thread's tick: the last time anything changed, and what it was.
		private long _watchSince;
		private int _watchX;
		private int _watchY;
		private long _watchExp;
		private String _watchActivity;
		private boolean _watchLogged;
		List<Point> _fishTried; // the fishing spots this trip gave up on (null = none yet); new on every visit
		volatile Boolean _olympiadWanted; // the cold plan picked it for the Olympiad (true = a class match): it signs up at the manager on its next town visit (null = not picked)
		volatile long _olympiadWantedAt; // wall clock ms it was picked
		Point _olympiadStop; // the manager's spot among this town visit's stops (null = none)
		private int _stuckStage; // 0 = not acted on, 1 = hopped once: still stuck a threshold later it goes to town
		private long _hopAt; // when the watchdog hopped it (0 = none): the hop's own move is not a sign of life for a few seconds
		private volatile boolean _unstuckPending; // the watchdog sent it to town: the next live step plans that trip, with or without a scroll
		private long _swimSince; // wall clock ms it was first seen swimming in real water (0 = not swimming), FPC-729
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
	/** How many fishing spots a hot bot gives up on before it ends the trip as if it had fished. */
	private static final int FISH_SPOT_TRIES = 3;
	final ConcurrentHashMap<Long, HotEntry> _hot = new ConcurrentHashMap<>();
	// Bots serving in a player's party: they stay live however far from players, and the party drives them (no life step).
	private final Set<Long> _partied = ConcurrentHashMap.newKeySet();
	// Bots a GM kept live with ".livingpop hot": they stay hot however far from players until ".livingpop cold".
	private final Set<Long> _pinned = ConcurrentHashMap.newKeySet();
	private final Set<Long> _visiting = ConcurrentHashMap.newKeySet(); // live for a visit to a player's store (FPC-599)
	/** Live raid parties (HotRaids, experimental): their members stay live wherever the players are, and the raid runtime drives them. */
	private final HotRaidParties _hotRaids = new HotRaidParties(new HotRaidParties.Host()
	{
		@Override
		public Player hotPlayer(long botId)
		{
			final HotEntry entry = _hot.get(botId);
			final Player player = (entry == null) ? null : entry._player;
			return ((player != null) && (World.getInstance().findObject(player.getObjectId()) != null)) ? player : null;
		}

		@Override
		public void dispatch(Runnable work)
		{
			HotColdHandoff.this.dispatch(work);
		}

		@Override
		public int escapeCastMs()
		{
			final ColdLife.Context life = _life;
			return (life == null) ? 5_000 : (int) Math.min(Integer.MAX_VALUE, life.travel().escapeCastMs());
		}

		@Override
		public boolean reviveForRaid(long botId)
		{
			return HotColdHandoff.this.reviveForRaid(botId);
		}

		@Override
		public String shortOfSupplies(long botId, Player player)
		{
			final String why = HotColdHandoff.shortOfSupplies(player);
			if (why != null)
			{
				_raidShort.add(botId); // FPC-862: not planned for a live raid again until it has restocked
			}
			return why;
		}

		@Override
		public String nameOf(long botId)
		{
			final ColdBot bot = botById(botId);
			return (bot == null) ? String.valueOf(botId) : bot.getName();
		}
	});
	/** FPC-858: the fewest shots of its kind a raid member brings; under it, it is short of supplies. */
	static final long RAID_MIN_SHOTS = 50L;
	/** FPC-858: the death penalty level from which a raid member counts as short (each level takes 4% off its stats). */
	static final int RAID_MAX_PENALTY = 3;
	/** Bots drafted into a module's PvP event ({@code ModuleTeams.draft}), by bot id: live and left alone by the life step, the row capture and cooling until released. */
	final ConcurrentHashMap<Long, Held> _drafted = new ConcurrentHashMap<>();
	/** Bots in a war battle ({@code WarBattles}), by bot id: live and left alone by the life step, the row capture and cooling until released. */
	private final Set<Long> _warHeld = ConcurrentHashMap.newKeySet();
	/** @return whether the bot is held live: drafted into a PvP event or in a war battle */
	private boolean held(long id)
	{
		return _drafted.containsKey(id) || _warHeld.contains(id);
	}

	/** How long a draft waits for its bots to be live before it goes on with those that came (real time). */
	private static final long DRAFT_WAIT_MS = 10_000L;
	private static final long DRAFT_POLL_MS = 250L;
	private volatile StoreVisitor _storeVisitor;

	/** Sends live bots to players' stores (FPC-599). */
	interface StoreVisitor
	{
		/**
		 * Game thread, in the bot's live step.
		 * @return true when the visit took this step (walking to the store or trading), false when there is none or it ended
		 */
		boolean visit(ColdBot bot, Player player, long now, java.util.function.Predicate<Point> walkTo);
	}

	/** @param visitor who sends bots to players' stores, or null for none */
	void setStoreVisitor(StoreVisitor visitor)
	{
		_storeVisitor = visitor;
		if (visitor == null)
		{
			_visiting.clear();
		}
	}

	/**
	 * Makes a bot staying in town live for a visit to a player's store, or keeps it live for one. Resolver thread.
	 * @return whether it is live or on its way
	 */
	boolean goLiveForVisit(ColdBot bot, long now)
	{
		if ((bot == null) || (_storeVisitor == null) || held(bot.getId()))
		{
			return false;
		}
		if (_hot.containsKey(bot.getId()) || _pending.contains(bot.getId()))
		{
			_visiting.add(bot.getId());
			return true;
		}
		final HandoffPolicy.Params params = _params;
		if ((params == null) || _stopped || !canGoHot(bot, now) || (liveRoom() < 1))
		{
			return false;
		}
		_visiting.add(bot.getId());
		bot.getDecisions().add(now, null, "Going hot: walks to a player's store in town to trade there. Becomes a live character where it is");
		activate(bot, now);
		return true;
	}

	/** Lets a bot's store visit go: it cools as usual once no player is near. */
	void endVisit(long id)
	{
		_visiting.remove(id);
	}
	private volatile long _stuckMs; // the stuck watchdog's threshold; 0 = off
	private volatile boolean _freeBuffSuite; // the optional free buff suite (FreeBuffSuite); off: no free buffs
	volatile boolean _carryHpMp; // cold sim 4.0: HP and MP carry across hot and cold (the 4.0 fight loop tracks them; 2.0 does not)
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
	final Set<Long> _pilots = ConcurrentHashMap.newKeySet();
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
	volatile ColdLife.Context _life; // Phase 5 travel for hot bots; null when travel is off
	volatile LivingClans _clans; // the living clans, or null
	volatile TownStock _townStock; // where the items of a hot bot's loot are kept, or null
	volatile TownWalks _townWalks = TownWalks.none(); // the street walks through each town (FPC-333)
	volatile TownWays _townWays = TownWays.none(); // V2 walking ways between towns, landings and zones (FPC-734)
	private final AtomicBoolean _refreshing = new AtomicBoolean(); // one hot refresh at a time, never overlapping
	/** The handoff's work dispatched to the game threads and not finished yet (spawns, captures, cooldowns, refreshes, moves), which the shutdown waits for. */
	private final AtomicInteger _inFlight = new AtomicInteger();
	private final AtomicBoolean _moving = new AtomicBoolean(); // a move step between the scans is running (FPC-348)

	public HotColdHandoff(ColdBotDao dao)
	{
		_dao = dao;
		ColdLife.setClassLocked(id -> _pilots.contains(id) || _switchFailed.contains(id)); // a real player's character the autopilot drives never changes class or takes a subclass; nor, while live, a bot whose live switch failed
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
	/** How often a live bot's life step runs, in ms (the handoff scan); the quest stall timer counts at most twice that between two looks. */
	private volatile long _liveStepMs = 5_000L;

	/** @param ms the handoff scan interval */
	public void setLiveStepMs(long ms)
	{
		_liveStepMs = Math.max(1L, ms);
	}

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
	 * Sets the walking ways live bots follow under hot hunting 2.0 (FPC-734).
	 * @param ways the ways, or null for none (bots plan their walks as before)
	 */
	public void setTownWays(TownWays ways)
	{
		_townWays = (ways == null) ? TownWays.none() : ways;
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

	private volatile java.util.function.Function<ColdBot, ColdMatchup> _fightTables; // the host's cold model tables (hot hunting 2.0)

	/** @param tables the host's cold model table for a bot, read by the hot fight books */
	void setFightTables(java.util.function.Function<ColdBot, ColdMatchup> tables)
	{
		_fightTables = tables;
	}

	private volatile java.util.function.Function<ColdBot, String> _fightKeys; // the host's cold model key for a bot (hot hunting 2.0, FPC-714)

	/** @param keys the host's cold model key for a bot: a fight book is made again when it changes (gear, shots, class...) */
	void setFightKeys(java.util.function.Function<ColdBot, String> keys)
	{
		_fightKeys = keys;
	}

	/**
	 * Hot hunting 2.0: makes the hot bots' fight books ({@link HotFightBook}) the hunter asked for, and drops those of bots that went
	 * cold. Nothing while {@code HotHunting} is Classic. Called on the resolver thread after the handoff tick.
	 */
	public void refreshFightBooks()
	{
		final java.util.function.Function<ColdBot, ColdMatchup> tables = _fightTables;
		HotFightBook.retain(_hot.keySet());
		if ((tables == null) || !HotFightRules.settings().v2())
		{
			return;
		}
		final long now = System.currentTimeMillis();
		for (HotEntry entry : _hot.values())
		{
			final ColdBot bot = entry._bot;
			if ((bot == null) || (entry._player == null) || _pilots.contains(bot.getId()))
			{
				continue; // still spawning, or a player's own character on autopilot
			}
			try
			{
				HotFightBook.refresh(bot, tables, _fightKeys, now);
			}
			catch (RuntimeException e)
			{
				LOGGER.log(Level.FINE, "LivingPopulation: fight book for bot " + bot.getId() + " failed: " + e.getMessage(), e);
			}
		}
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
	 * @return by bot id, the equipped items as {slot, item name with enchant, grade, item id, enchant}; items that are not gear have an empty grade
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
				items.add(new String[]
				{
					slotName(item.getTemplate().getBodyPart()),
					name,
					gear ? ColdBotStatus.gradeName(item.getTemplate().getCrystalType().ordinal()) : "",
					String.valueOf(item.getId()),
					String.valueOf(item.getEnchantLevel())
				});
			}
			result.put(entry.getKey(), items);
		}
		return result;
	}

	/** See {@link LivingStateCapture#slotName}. */
	static String slotName(BodyPart part)
	{
		return LivingStateCapture.slotName(part);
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
			if (_partied.contains(bot.getId()) || _pinned.contains(bot.getId()) || _visiting.contains(bot.getId()) || held(bot.getId()) || _hotRaids.raiding(bot.getId()) || HandoffPolicy.isStillWatched(nearest, params.deactivationRadius()) || ((bot.getParty() != 0L) && watchedParties.contains(bot.getParty())) || olympiadHolds(bot, player))
			{
				entry._lastNearAt = now;
				continue;
			}

			// A flagged bot stays live until the flag wears off (a cold bot has no flag, and would walk into town with it).
			if (HandoffPolicy.shouldCool(entry._lastNearAt, now, params.cooldownGraceMs()) && !((entry._wyvern == 2) && ((now - entry._wyvernSince) < (WYVERN_FLIGHT_MS + WYVERN_LAND_GRACE_MS))) && !coolHeldByFlag(entry, player)) // a lord in the air lands first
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
					final Point beside = joinSpot(members, member);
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

		_hotRaids.tick(); // live raid parties (HotRaids): each run's next step on a game thread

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

	/** See {@link LivingStateCapture#applyCarried}. */
	static void applyCarried(Player phantom, CarriedState state)
	{
		LivingStateCapture.applyCarried(phantom, state);
	}

	/** See {@link LivingStateCapture#crystalsOf}. */
	static Map<Integer, Long> crystalsOf(ColdBot bot)
	{
		return LivingStateCapture.crystalsOf(bot);
	}

	/** See {@link LivingStateCapture#mirrorProofs}. */
	static void mirrorProofs(ColdBot bot, Player player)
	{
		LivingStateCapture.mirrorProofs(bot, player);
	}

	/** See {@link LivingStateCapture#petItemsOf}. */
	static Map<Integer, Long> petItemsOf(ColdBot bot)
	{
		return LivingStateCapture.petItemsOf(bot);
	}

	/** See {@link LivingStateCapture#syncPet}. */
	static void syncPet(ColdBot bot, Player player)
	{
		LivingStateCapture.syncPet(bot, player);
	}

	/** See {@link LivingStateCapture#manorItemsOf}. */
	static Map<Integer, Long> manorItemsOf(ColdBot bot)
	{
		return LivingStateCapture.manorItemsOf(bot);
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

	/** See {@link LivingStateCapture#keepBuffSuite}. */
	static void keepBuffSuite(Player player)
	{
		LivingStateCapture.keepBuffSuite(player);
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
	private static final Set<String> STILL_ACTIVITIES = Set.of(ColdLife.RESTING, ColdLife.CRAFTING, ColdLife.GEAR_CRAFT, ColdLife.GEAR_MEET, ColdLife.AFK, ColdLife.DEAD, ColdLife.IN_TOWN, ColdLife.CLASS_MASTER, ColdLife.VILLAGE_MASTER, ColdLife.TRAINER, ColdLife.SIGNS_PRIEST, ColdLife.NEWBIE_GUIDE, ColdLife.FISHING);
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
			if ((player == null) || (bot == null) || _partied.contains(bot.getId()) || (bot.getParty() != 0L) || _pilots.contains(bot.getId()) || held(bot.getId()) || _hotRaids.raiding(bot.getId()))
			{
				continue; // a party member follows its leader, who may rightly stand still; an autopilot is a GM at the keys; a drafted bot stands where its event put it
			}
			if (swamTooLong(entry, player))
			{
				final String swimming = bot.getActivity();
				if (ColdLife.WALKING_TO_TOWN.equals(swimming) || ColdLife.TO_ZONE.equals(swimming) || ColdLife.isHunting(swimming))
				{
					escapeStuck(entry, bot, now, "Swam too long, before it drowns");
				}
				else
				{
					dispatch(() -> swimToTown(entry, player, bot, now)); // FPC-732: an errand in town has no trip to plan: it is put back in its town
				}
				continue;
			}
			final String activity = bot.getActivity();
			final org.l2jmobius.gameserver.model.WorldObject aim = player.getTarget();
			final double targetHp = ((aim != null) && aim.isCreature()) ? ((org.l2jmobius.gameserver.model.actor.Creature) aim).getCurrentHp() : -1;
			final boolean onWayToWater = onWayToWater(activity, player); // FPC-799: a fishing bot stands still only once its rod is out; the walk to the water is watched
			final boolean still = player.isDead() || player.isSitting() || ((activity != null) && STILL_ACTIVITIES.contains(activity) && !onWayToWater) || org.l2jmobius.gameserver.managers.PhantomManager.getInstance().isDormant(player); // dormant: no player near, rightly parked
			final long dx = player.getX() - entry._watchX;
			final long dy = player.getY() - entry._watchY;
			if (entry._hopAt != 0L)
			{
				if ((now - entry._hopAt) < STUCK_HOP_GRACE_MS)
				{
					continue; // the hop is still landing
				}
				entry._hopAt = 0L;
				entry._watchSince = 0L; // new baseline from where the hop put it; the stage stays
			}
			final boolean changed = (entry._watchSince == 0) || still || (((dx * dx) + (dy * dy)) > ((long) STUCK_MOVE * STUCK_MOVE)) || (player.getExp() != entry._watchExp) || (targetHp != entry._watchTargetHp) || !java.util.Objects.equals(activity, entry._watchActivity); // a long fight wears its target down
			if (changed)
			{
				if (entry._watchSince != 0L)
				{
					entry._stuckStage = 0; // it moved, fought or changed activity on its own: the ladder starts over
				}
				if (!still && ((player.getExp() != entry._watchExp) || (targetHp != entry._watchTargetHp)))
				{
					entry._lastGood = new Point(player.getX(), player.getY(), player.getZ()); // V2: it fought here, so it can stand here
				}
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
			if (HotFightRules.settings().v2())
			{
				// Hot hunting 2.0 (FPC-735): first a longer search and a walk back to where it last moved freely, twice per walk at most;
				// then the forward hop only with no player within STUCK_SEEN_RANGE to see it, else the scroll or the server's return.
				// FPC-802: keyed on the trip (activity, town, zone), not on the leg itself: a leg planned again to the same place (or a row whose leg changed
				// under it) started the count over, and Belaelyr walked back to the same spot ten times in 40 minutes, never hopping or escaping.
				final Object key = activity + "|" + bot.getTown() + "|" + bot.getZone();
				if (!java.util.Objects.equals(key, entry._recoverKey))
				{
					entry._recoverKey = key;
					entry._recoverCount = 0;
				}
				final HandoffPolicy.StuckAction v2Action = HandoffPolicy.stuckActionV2(entry._stuckStage, now - entry._watchSince, threshold, entry._recoverCount);
				if (v2Action == HandoffPolicy.StuckAction.RECOVER)
				{
					entry._stuckStage = 1;
					entry._recoverCount++;
					entry._hopAt = now; // the walk it starts is not read as it moving on its own for a few seconds
					dispatch(() -> recoverStuck(entry, player, bot, now));
				}
				else if (v2Action == HandoffPolicy.StuckAction.HOP)
				{
					entry._stuckStage = 2;
					entry._hopAt = now;
					dispatch(() -> hopUnseenOrEscape(entry, player, bot, now));
				}
				else if (v2Action == HandoffPolicy.StuckAction.ESCAPE)
				{
					entry._stuckStage = 0;
					entry._watchSince = 0L;
					escapeStuck(entry, bot, now, "Stuck still");
				}
				continue;
			}
			final HandoffPolicy.StuckAction action = HandoffPolicy.stuckAction(entry._stuckStage, now - entry._watchSince, threshold);
			if (action == HandoffPolicy.StuckAction.HOP)
			{
				entry._stuckStage = 1;
				entry._hopAt = now;
				dispatch(() -> hopStuck(entry, player, bot, now));
			}
			else if (action == HandoffPolicy.StuckAction.ESCAPE)
			{
				entry._stuckStage = 0;
				entry._watchSince = 0L; // the trip's own activity changes start a new watch
				escapeStuck(entry, bot, now, "Stuck still");
			}
		}
		_stuck = stuck;
	}

	/**
	 * A live bot swimming in real water for {@link LivingWater#SWIM_LIMIT_MS} (wall clock) goes to town before its breath runs out
	 * (FPC-729: bots walked straight across deep sea and drowned). Resolver thread; reads the live character as the watchdog does.
	 * @return {@code true} once when it has swum too long (its swim clock starts again)
	 */
	private static boolean swamTooLong(HotEntry entry, Player player)
	{
		if (player.isDead() || !player.isInWater() || !LivingWater.inRealWater(player))
		{
			entry._swimSince = 0L;
			return false;
		}
		final long wall = System.currentTimeMillis();
		if (entry._swimSince == 0L)
		{
			entry._swimSince = wall;
			return false;
		}
		if (entry._unstuckPending || ((wall - entry._swimSince) < LivingWater.SWIM_LIMIT_MS))
		{
			return false;
		}
		entry._swimSince = wall;
		return true;
	}

	/** Further than this from its row after a step whose free gatekeeper hops all ended in that step, the character is moved there. */
	private static final int HOP_CHAIN_JUMP = 10_000;

	/**
	 * FPC-732: free gatekeeper hops can all end inside one step (Rune to Oren to Giran to Dion, each hop's stay over at once), so the step
	 * goes from a town activity straight to the next errand in the new town and never shows TO_TOWN, which is what moves the character.
	 * The character stayed in the old town and walked a straight line to its errand in the new one: from Rune to Dion that is across the
	 * sea, where it drowned every ten minutes. The row's town changed while the character is far from the row: it appears there.
	 */
	private static boolean hopChainDone(Player player, ColdBot bot, String before, String townBefore, String after)
	{
		if (!HandoffPolicy.paidGatekeeperHop(before, townBefore, bot.getTown()))
		{
			return false; // not from a town, or no new town
		}
		if (ColdLife.TO_TOWN.equals(after) || ColdLife.WALKING_TO_TOWN.equals(after) || ColdLife.TO_ZONE.equals(after) || ColdLife.TO_ENTRANCE.equals(after) || ColdLife.MAMMON.equals(after) || ColdLife.ESCAPING.equals(after) || ColdLife.DEAD.equals(after))
		{
			return false; // a hop still under way walks to its gatekeeper, a walk walks, an escape casts
		}
		return HandoffPolicy.planarDistance(player.getX(), player.getY(), bot.getX(), bot.getY()) > HOP_CHAIN_JUMP;
	}

	/**
	 * A live bot on a town errand (or any activity the escape path leaves alone) that has swum too long appears back at its town's arrival
	 * point before it drowns (FPC-732: Orinilin drowned five times on a quest errand, which the escape path skipped). Game thread.
	 */
	private void swimToTown(HotEntry entry, Player player, ColdBot bot, long now)
	{
		synchronized (bot)
		{
			final ColdLife.Context life = _life;
			final Town town = ((life == null) || (bot.getTown() == null)) ? null : life.catalog().town(bot.getTown());
			if ((town == null) || player.isDead() || !LivingWater.inRealWater(player))
			{
				return;
			}
			final Point at = arrivalSpot(bot, town.arrival());
			PhantomManager.getInstance().livingTeleport(player, at.x(), at.y(), at.z());
			LivingMovement.clearRoute(entry);
			entry._townWalkTarget = null;
			bot.getDecisions().add(now, null, "Swam too long while " + bot.getActivity() + ": back to " + town.name() + " before it drowns");
		}
	}

	/** V2 (FPC-735): the forward hop is used only with no real player this close to see it. */
	static final int STUCK_SEEN_RANGE = 3000;

	/** V2 first step: a longer path search toward its target, else a walk back to where it last moved freely. Game thread. */
	private void recoverStuck(HotEntry entry, Player player, ColdBot bot, long now)
	{
		final String done;
		synchronized (bot)
		{
			done = livingMovement().recoverStuck(entry, player, bot, _life, now);
		}
		if (done.startsWith("found no way on"))
		{
			entry._recoverCount = HandoffPolicy.STUCK_RECOVERIES; // FPC-802: nothing a second search could change: the next look hops or escapes
		}
		bot.getDecisions().add(now, null, "Stuck: " + done);
	}

	/** V2 second step: hops it a little ahead when no player is near enough to see it, else sends it to town. Game thread. */
	private void hopUnseenOrEscape(HotEntry entry, Player player, ColdBot bot, long now)
	{
		if (LivingMovement.realPlayerWithin(player, STUCK_SEEN_RANGE))
		{
			escapeStuck(entry, bot, now, "Stuck still, with a player near (no hop)");
			return;
		}
		hopStuck(entry, player, bot, now);
	}

	/** How long after a hop the watchdog leaves the bot alone, so the hop itself is not read as it moving. */
	private static final long STUCK_HOP_GRACE_MS = 10_000L;

	/** The watchdog's first step: puts the stuck bot a short way ahead along its route or toward its target. Game thread. */
	private void hopStuck(HotEntry entry, Player player, ColdBot bot, long now)
	{
		final boolean hopped;
		synchronized (bot)
		{
			hopped = livingMovement().stuckHop(entry, player, bot, _life, now);
		}
		bot.getDecisions().add(now, null, hopped ? "Stuck: hopped it a little way ahead" : "Stuck: no safe spot ahead to hop to; it goes to town if it stays so");
	}

	/**
	 * The watchdog's second step: the bot goes to town the way a player would, by Scroll of Escape or, with none, the server's return.
	 * It plans that trip through the emergency path on its next live step. Only a hunter or a walker is sent; any other activity is left alone.
	 */
	private void escapeStuck(HotEntry entry, ColdBot bot, long now, String why)
	{
		synchronized (bot)
		{
			final String activity = bot.getActivity();
			final boolean walker = ColdLife.WALKING_TO_TOWN.equals(activity) || (ColdLife.TO_ZONE.equals(activity) && (entry._gatekeeperTown == null));
			if (ColdLife.FISHING.equals(activity))
			{
				// FPC-799: stuck on its walk to the water (the watch runs only before the rod is out): the trip is dropped, and it
				// goes to town like a stuck walker, from where it plans its hunt again.
				bot.setActivity(ColdLife.HUNTING);
				bot.setLeg(null);
				entry._applied = null;
				entry._unstuckPending = true;
				bot.getDecisions().add(now, null, why + " on its way to the water: gives up fishing and goes to town " + ((bot.getEscapes() > 0) ? "with a Scroll of Escape" : "by the server's return (no scroll)"));
				return;
			}
			if (!walker && !ColdLife.isHunting(activity))
			{
				bot.getDecisions().add(now, null, "Stuck while " + activity + ": nothing to do for it, the activity ends it");
				return;
			}
			if (ColdLife.TO_ZONE.equals(activity) && (bot.getZone() != null) && why.startsWith("Stuck"))
			{
				// FPC-733: stuck on the walk from a zone's landing (Gorgon's Flower Garden from Hardin's Academy, Abandoned Coal Mines Area 6
				// up the hill): it went to town and took the same gatekeeper straight back, round after round. The zone is left for an hour.
				ColdLife.avoidZone(bot, bot.getZone(), now, HotFightRules.SPOT_AVOID_MS);
				bot.getDecisions().add(now, null, "Could not walk on from the landing to " + bot.getZone() + ": stays away from it for an hour");
			}
			if (walker)
			{
				bot.setActivity(ColdLife.HUNTING); // the trip is planned from its hunting state
				bot.setLeg(null);
				entry._applied = null;
			}
			entry._unstuckPending = true;
			bot.getDecisions().add(now, null, why + ": goes to town " + ((bot.getEscapes() > 0) ? "with a Scroll of Escape" : "by the server's return (no scroll)"));
		}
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
		if (_drafted.containsKey(bot.getId()))
		{
			return "it is drafted into a PvP event; it is let go when the event ends";
		}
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

	/**
	 * @param on module.ini HotRaids
	 * @param maxMinutes HotRaidMaxMinutes
	 * @param maxParties HotRaidMaxParties
	 * @param areaLevelGap HotRaidAreaLevelGap
	 */
	public void setHotRaids(boolean on, int maxMinutes, int maxParties, int areaLevelGap)
	{
		_hotRaids.configure(on, maxMinutes, maxParties, areaLevelGap);
	}

	/** @return whether a raid party may be fought live now (HotRaids on, a free run slot, the handoff on, the sim at 1x) */
	public boolean hotRaidsOn()
	{
		return _hotRaids.on();
	}

	/** @return whether another live raid may start now (HotRaids on and a run slot free) */
	public boolean hotRaidRoom()
	{
		return _hotRaids.hasRoom() && (_params != null) && !_stopped && (LivingClock.speed() <= 1);
	}

	/**
	 * FPC-800: a live bot the raid director may put in a raid that is fought live: live and hunting, not being handed over, piloted, in a player's party,
	 * held by another live task or already raiding. With every bot live (HandoffAllHot) the director, which only took cold bots, found no candidates.
	 */
	public boolean hotRaidCandidate(ColdBot bot)
	{
		final long id = bot.getId();
		return _hotRaids.on() && _hot.containsKey(id) && !_pending.contains(id) && !_orphans.contains(id) && !_pilots.contains(id) && !_partied.contains(id) && !held(id) && !_hotRaids.raiding(id) && (bot.getParty() == 0L) && ColdLife.isHunting(bot.getActivity());
	}

	/**
	 * FPC-853: a live bot the party pass may put in a party of living bots (a live party, or a new one with other live bots): live and hunting, not
	 * being handed over, piloted, in a player's party, held by another live task (event, Olympiad), raiding, and the clock at 1x. The game party
	 * then forms through {@link #syncLiveParties()} and the party AI plays it.
	 */
	public boolean mayGroupLive(ColdBot bot)
	{
		final long id = bot.getId();
		return _hot.containsKey(id) && !_pending.contains(id) && !_orphans.contains(id) && !_pilots.contains(id) && !_partied.contains(id) && !held(id) && !_hotRaids.raiding(id) && !_olympiad.containsKey(id) && (LivingClock.speed() <= 1) && ColdLife.isHunting(bot.getActivity());
	}

	/** @return whether the bot is in a live raid party */
	public boolean isRaiding(long id)
	{
		return _hotRaids.raiding(id);
	}

	/** @return the live raids, one line each, for the status */
	public java.util.Collection<String> hotRaidLines()
	{
		return _hotRaids.describe();
	}

	/**
	 * Starts a live raid (HotRaids): every member goes live at a staging point near the boss, the cold ones by a normal activation. Refused (the
	 * raid stays on paper) when a member is between cold and hot, the live bot ceiling has no room for the cold ones, or a run for the boss exists.
	 * Resolver thread.
	 * @param bossId the boss's npc id
	 * @param bossName its name
	 * @param boss the boss in the world
	 * @param leaderId the planned tank's bot id (the party leader)
	 * @param members the raid's members, under no lock of the caller's
	 * @param town the town the party goes home to, or null
	 * @param now the sim time
	 * @return whether the raid is fought live
	 */
	public String beginHotRaid(int bossId, String bossName, org.l2jmobius.gameserver.model.actor.Attackable boss, long leaderId, List<ColdBot> members, Town town, long now)
	{
		if (!_hotRaids.on())
		{
			return "live raids are off";
		}
		if ((_params == null) || _stopped)
		{
			return "the live world is not running";
		}
		if (LivingClock.speed() > 1)
		{
			return "the world runs above 1x";
		}
		if (!_hotRaids.hasRoom())
		{
			return "the live raid limit is reached";
		}
		if ((members.size() < 2) || (members.size() > 9))
		{
			return "the party is not 2 to 9 bots";
		}
		int cold = 0;
		for (ColdBot bot : members)
		{
			final String why = _pending.contains(bot.getId()) || _orphans.contains(bot.getId()) ? "is being handed over" : _pilots.contains(bot.getId()) ? "is piloted" : _partied.contains(bot.getId()) ? "is in a player's party" : held(bot.getId()) ? "is held by another live task" : _hotRaids.raiding(bot.getId()) ? "is in another live raid" : ColdLife.loggedOff(bot, now) ? "is logged off" : (!_hot.containsKey(bot.getId()) && bot.isHotLock()) ? "is locked by the live world" : null;
			if (why != null)
			{
				return bot.getName() + " " + why;
			}
			if (!_hot.containsKey(bot.getId()))
			{
				cold++;
			}
		}
		if (liveRoom() < cold)
		{
			return "no room under the live bot limit for " + cold + " more";
		}
		final Point bossAt = new Point(boss.getX(), boss.getY(), boss.getZ());
		// FPC-803: a quiet spot the leader pulls the boss to, as players do; with none, the party gets ready near the boss and clears around it first,
		// which it only tries for a small group of aggressive monsters.
		final Point quiet = HotRaidParties.pullSpot(boss, (town == null) ? null : town.arrival());
		final Point stage = (quiet != null) ? quiet : HotRaidParties.stagingPoint(bossAt, (town == null) ? null : town.arrival());
		if (quiet == null)
		{
			final int around = HotRaidParties.threatCount(boss, stage);
			if (around > HotRaidParties.CLEAR_MAX_GROUP)
			{
				return around + " aggressive monsters around the boss and no quiet spot to pull it to";
			}
		}
		// FPC-795: the party clears the aggressive monsters around the boss first (FPC-794); one far above it would kill it there instead.
		if (_hotRaids.areaLevelGap() > 0)
		{
			int levels = 0;
			for (ColdBot bot : members)
			{
				levels += bot.getLevel();
			}
			final int average = Math.round((float) levels / members.size());
			final org.l2jmobius.gameserver.model.actor.Attackable strongest = HotRaidParties.strongestThreat(boss, stage);
			if ((strongest != null) && (strongest.getLevel() > (average + _hotRaids.areaLevelGap())))
			{
				return "aggressive " + strongest.getName() + " (level " + strongest.getLevel() + ") around the boss, more than " + _hotRaids.areaLevelGap() + " levels above the party's average " + average;
			}
		}
		final List<Long> ids = new ArrayList<>();
		for (ColdBot bot : members)
		{
			ids.add(bot.getId());
		}
		final java.util.Set<Long> wasHot = new java.util.HashSet<>();
		for (ColdBot bot : members)
		{
			if (_hot.containsKey(bot.getId()))
			{
				wasHot.add(bot.getId());
			}
		}
		boolean healerPlanned = false;
		for (ColdBot bot : members)
		{
			final org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass playerClass = org.l2jmobius.gameserver.model.actor.enums.player.PlayerClass.getPlayerClass(bot.getClassId());
			healerPlanned |= (playerClass != null) && (org.l2jmobius.gameserver.managers.PhantomManager.roleForClass(playerClass) == org.l2jmobius.gameserver.managers.PhantomManager.PartyRole.HEALER);
		}
		if (!_hotRaids.begin(bossId, bossName, boss, leaderId, ids, stage, quiet != null, wasHot, healerPlanned))
		{
			return "a live raid on this boss runs already";
		}
		for (ColdBot bot : members)
		{
			synchronized (bot)
			{
				ColdLife.moveTo(bot, stage);
				bot.getDecisions().add(now, null, "Going hot: its raid party fights " + bossName + " live. Becomes a live character near the boss");
			}
			if (!_hot.containsKey(bot.getId()))
			{
				activate(bot, now);
			}
			// FPC-817: a member that was already live is stopped by the raid runtime on the game thread, once it is out of its fight.
		}
		return null;
	}

	/**
	 * FPC-858: a raid member that died while the party gathers stands up in town at once (the raid would keep it a corpse for its healer), then does a
	 * short town stop at the grocer: potions, Scrolls of Escape and a Scroll: Recovery for its death penalty, with its own adena, as on any town visit.
	 * The raid then brings it to the staging point. Game thread.
	 * @return whether it stood up
	 */
	boolean reviveForRaid(long botId)
	{
		final HotEntry entry = _hot.get(botId);
		final ColdLife.Context life = _life;
		final Player player = (entry == null) ? null : entry._player;
		final ColdBot bot = (entry == null) ? null : entry._bot;
		if ((player == null) || (bot == null) || (life == null) || !player.isDead())
		{
			return false;
		}
		final long now = LivingClock.now();
		synchronized (bot)
		{
			reviveInTown(entry, player, bot, life, now);
			if (player.isDead())
			{
				return false; // no town known
			}
			final Town town = life.catalog().nearestShoppingTown(new Point(player.getX(), player.getY(), player.getZ()));
			final List<DecisionLog.Event> events = new ArrayList<>();
			if ((town != null) && !_pilots.contains(botId))
			{
				// The live character is the truth while hot: the row takes its purse, supplies and death penalty before it shops.
				captureSupplies(bot, player);
				bot.setAdena(player.getAdena());
				bot.setCarriedState(bot.getCarriedState().withPenalty(player.getDeathPenaltyBuffLevel()));
				ColdLifeShopping.shopAtGrocer(bot, town, life, events, 0L);
				while (player.getDeathPenaltyBuffLevel() > bot.getCarriedState().penalty())
				{
					player.reduceDeathPenaltyBuffLevel(); // the Scroll: Recovery it read at the grocer
				}
				final PhantomManager phantoms = PhantomManager.getInstance();
				final int gearTier = bot.getGearTier();
				final int step = _gearTierLevelStep;
				final int gearLevel = ((gearTier <= 0) || (step <= 0)) ? 0 : Math.min(bot.getLevel(), gearTier * step);
				phantoms.livingUseShot(player, bot.getShotItem());
				phantoms.livingSyncSupplies(player, bot.getAdena(), gearLevel, false, bot.getSoulshots(), bot.getPotionKinds(), bot.getArrowItem(), bot.getArrows(), bot.getEscapes());
			}
			events.add(new DecisionLog.Event(null, "Stood up in town during its live raid's gathering and heads back to the party"));
			bot.getDecisions().addTick(now, events);
			bot.setActivity(ColdLife.RAIDING); // still in the raid: the raid runtime brings it to the staging point
		}
		return true;
	}

	/** FPC-862: bots found short of supplies for a live raid; the raid director leaves them out until they have restocked ({@link #raidShort}). */
	private final Set<Long> _raidShort = ConcurrentHashMap.newKeySet();

	/**
	 * FPC-862: whether a bot found short of supplies on arrival at a live raid is still short, so the director does not plan it again (Quoreth, a
	 * healer with no shots, was planned for two raids in ten minutes and called both off). A live one is read from its character, a cold one from its
	 * row (its shots of its kind and its death penalty). Once it is fit it is planned as any other.
	 */
	public boolean raidShort(ColdBot bot)
	{
		final long id = bot.getId();
		if (!_raidShort.contains(id))
		{
			return false;
		}
		final HotEntry entry = _hot.get(id);
		final Player player = (entry == null) ? null : entry._player;
		final boolean still;
		if ((player != null) && !player.isDead())
		{
			still = shortOfSupplies(player) != null;
		}
		else
		{
			synchronized (bot)
			{
				still = (bot.getCarriedState().penalty() >= RAID_MAX_PENALTY) || (!ZoneCombat.isHealer(bot.getClassId()) && (bot.getSoulshots() < RAID_MIN_SHOTS));
			}
		}
		if (!still)
		{
			_raidShort.remove(id);
		}
		return still;
	}

	/**
	 * FPC-858: @return why a live raid member is short of supplies (too few shots of its kind, a heavy death penalty), or null when it is fit. FPC-862
	 * (owner decision 2026-12-23): a healer goes without spiritshots; the live check counts its slower heals instead.
	 */
	static String shortOfSupplies(Player player)
	{
		final int penalty = player.getDeathPenaltyBuffLevel();
		if (penalty >= RAID_MAX_PENALTY)
		{
			return "death penalty level " + penalty;
		}
		if (ZoneCombat.isHealer(player.getPlayerClass().getId()))
		{
			return null;
		}
		final long shots = PhantomManager.getInstance().captureLivingConsumables(player)[0];
		if (shots < RAID_MIN_SHOTS)
		{
			return (shots <= 0) ? "no shots" : ("only " + shots + " shots");
		}
		return null;
	}

	/** FPC-858: @return the live raid members the director must answer for (bot id to why) */
	public Map<Long, String> hotRaidMissing(int bossId)
	{
		return _hotRaids.missing(bossId);
	}

	/**
	 * FPC-858: puts another bot in a missing member's place in the boss's gathering live raid: it goes live (a cold one by a normal activation) at the
	 * staging point, as the others did. Resolver thread.
	 * @return null when it was taken, else why it cannot go live now
	 */
	public String replaceHotRaidMember(int bossId, String bossName, long oldId, ColdBot bot, long now)
	{
		final Point stage = _hotRaids.stageOf(bossId);
		if (stage == null)
		{
			return "the raid is over";
		}
		final long id = bot.getId();
		final String why = _pending.contains(id) || _orphans.contains(id) ? "is being handed over" : _pilots.contains(id) ? "is piloted" : _partied.contains(id) ? "is in a player's party" : held(id) ? "is held by another live task" : _hotRaids.raiding(id) ? "is in another live raid" : ColdLife.loggedOff(bot, now) ? "is logged off" : (!_hot.containsKey(id) && bot.isHotLock()) ? "is locked by the live world" : null;
		if (why != null)
		{
			return bot.getName() + " " + why;
		}
		final boolean wasHot = _hot.containsKey(id);
		if (!wasHot && (liveRoom() < 1))
		{
			return "no room under the live bot limit";
		}
		_hotRaids.replace(bossId, oldId, id, wasHot, System.currentTimeMillis());
		synchronized (bot)
		{
			final ColdLife.Context life = _life;
			if (!wasHot && (life != null))
			{
				ColdLife.prepareForRaid(bot, life, new ArrayList<>()); // consumables first, as a cold member that joins at the start
			}
			bot.setActivity(ColdLife.RAIDING);
			ColdLife.moveTo(bot, stage);
			bot.getDecisions().add(now, null, "Going hot: takes a missing member's place in the live raid on " + bossName + ". Becomes a live character near the boss");
		}
		if (!wasHot)
		{
			activate(bot, now);
		}
		return null;
	}

	/** FPC-858: no bot could take a missing member's place: it goes as it is (keep), the raid is called off (fatal), or it is dropped. */
	public void hotRaidUnreplaced(int bossId, long oldId, boolean keep, String fatal)
	{
		_hotRaids.unreplaced(bossId, oldId, keep, fatal);
	}

	/** @return how the boss's live raid stands (null: none runs) */
	public HotRaidParties.Outcome hotRaidResult(int bossId)
	{
		return _hotRaids.result(bossId);
	}

	/** @return the bots that really fought the boss's live raid (FPC-813), or null when none is known */
	public java.util.Set<Long> hotRaidFought(int bossId)
	{
		return _hotRaids.fought(bossId);
	}

	/** @return why the boss's live raid ended */
	public String hotRaidWhy(int bossId)
	{
		return _hotRaids.why(bossId);
	}

	/** The director has taken the live raid's result: the party breaks up and goes home. Resolver thread. */
	public void endHotRaid(int bossId)
	{
		_hotRaids.end(bossId);
	}

	/** @return whether a GM keeps this bot live */
	public boolean isPinned(long id)
	{
		return _pinned.contains(id);
	}

	/** A bot drafted into a PvP event: the row's place, health and trip from before the event, put back when it is released. */
	static final class Held
	{
		private final ColdBot _bot;
		private final boolean _wasHot;
		private volatile HotOlympiad.Place _place;
		private volatile boolean _arrived;

		private Held(ColdBot bot, boolean wasHot)
		{
			_bot = bot;
			_wasHot = wasHot;
			_place = HotOlympiad.Place.of(bot);
		}

		/** @return where the bot was before the event (for the shutdown capture) */
		HotOlympiad.Place place()
		{
			return _place;
		}
	}

	/** @return whether this bot is drafted into a PvP event (held live, enlisted or not) */
	public boolean isDrafted(long id)
	{
		return _drafted.containsKey(id);
	}

	/**
	 * Drafts live bots for a module's PvP event: picks them ({@link EventDraftPick}), saves each one's place, makes the cold ones live where they stand
	 * (the live bot limit does not apply) and holds them. {@code ready} is called once, on a game thread, with the live characters that arrived, after all
	 * did or after {@link #DRAFT_WAIT_MS}; a bot that is late is let go. Resolver thread, as for {@link #pin}.
	 * @param bots the population
	 * @param level the level the event centres on
	 * @param spread the levels either side that count
	 * @param count how many at most
	 * @param classOk whether the event takes a class (by id)
	 * @param ready told which bots came
	 * @param now the sim time
	 */
	public void draft(List<ColdBot> bots, int level, int spread, int count, IntPredicate classOk, Consumer<List<Player>> ready, long now)
	{
		if ((_params == null) || _stopped)
		{
			dispatch(() -> ready.accept(List.of())); // the handoff is off or stopping: nobody can be made live
			return;
		}
		final List<EventDraftPick.Candidate> candidates = new ArrayList<>();
		final Map<Long, ColdBot> byId = new HashMap<>();
		for (ColdBot bot : bots)
		{
			if (!EventDraftPick.inWindow(bot.getLevel(), level, spread))
			{
				continue; // the checks below are not worth making for a bot the window drops
			}
			candidates.add(draftCandidate(bot, classOk, now));
			byId.put(bot.getId(), bot);
		}
		final List<Held> picked = new ArrayList<>();
		for (Long id : EventDraftPick.pick(candidates, level, spread, count, ThreadLocalRandom.current()))
		{
			final ColdBot bot = byId.get(id);
			synchronized (bot) // as activate: an offline write to the row (whileCold) holds this lock
			{
				final boolean live = _hot.containsKey(id) || _pending.contains(id);
				final Held held = new Held(bot, _hot.containsKey(id));
				if (_drafted.putIfAbsent(id, held) != null)
				{
					continue;
				}
				picked.add(held);
				if (live)
				{
					bot.getDecisions().add(now, null, "Drafted into a PvP event");
				}
				else
				{
					bot.getDecisions().add(now, null, "Drafted into a PvP event. Becomes a live character where it is");
					activate(bot, now);
				}
			}
		}
		awaitDraft(picked, ready, System.currentTimeMillis() + DRAFT_WAIT_MS);
	}

	/** One bot as the pick rule reads it. A bot that is live is read from its character; the checks are the ones {@link #pin} and the other handoff paths make. */
	private EventDraftPick.Candidate draftCandidate(ColdBot bot, IntPredicate classOk, long now)
	{
		final long id = bot.getId();
		final HotEntry entry = _hot.get(id);
		final Player body = (entry == null) ? null : entry._player;
		final boolean live = (entry != null) || _pending.contains(id);
		final Long retry = _retryAfter.get(id);
		final boolean refused = _orphans.contains(id) || ColdLife.staysCold(bot, _life) || (!live && (bot.isHotLock() || ((retry != null) && (now < retry.longValue()))));
		final boolean siege = (body != null) && body.isInsideZone(ZoneId.SIEGE); // a siege clan's bots are cold (staysCold); this is a bot that wandered onto the field
		boolean unsafe = _partied.contains(id) || _visiting.contains(id) || _stores.containsKey(id) || ((entry != null) && (entry._wyvern != 0));
		if (body != null)
		{
			unsafe |= body.isDead() || body.isInDuel() || body.isInOlympiadMode() || body.inObserverMode() || body.isTeleporting() || (body.getInstanceId() != 0);
		}
		return new EventDraftPick.Candidate(id, bot.getLevel(), classOk.test(bot.getClassId()), _pilots.contains(id) || (id <= 0), refused, _olympiad.containsKey(id), siege, _drafted.containsKey(id), unsafe);
	}

	/** Waits (polling) for the drafted bots to be live, holds each as it arrives, then tells {@code ready}. Any thread; the work runs on a game thread. */
	private void awaitDraft(List<Held> picked, Consumer<List<Player>> ready, long deadline)
	{
		dispatch(() ->
		{
			boolean waiting = false;
			try
			{
				for (Held held : picked)
				{
					if (held._arrived || !_drafted.containsKey(held._bot.getId()))
					{
						continue;
					}
					final long id = held._bot.getId();
					final HotEntry entry = _hot.get(id);
					if ((entry != null) && (entry._player != null))
					{
						arrive(held, entry);
					}
					else if (_pending.contains(id) || held._bot.isHotLock())
					{
						waiting = true; // still going live
					}
					else
					{
						dropDraft(held, "its character could not be made live"); // the activation failed and rolled back
					}
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: a PvP event draft failed while holding its bots: " + e.getMessage(), e);
				waiting = false;
			}
			if (waiting && !_stopped && (System.currentTimeMillis() < deadline))
			{
				ThreadPool.schedule(() -> awaitDraft(picked, ready, deadline), DRAFT_POLL_MS);
				return;
			}
			final List<Player> came = new ArrayList<>();
			for (Held held : picked)
			{
				final HotEntry entry = _hot.get(held._bot.getId());
				if (held._arrived && _drafted.get(held._bot.getId()) == held && (entry != null) && (entry._player != null))
				{
					came.add(entry._player);
				}
				else if (!held._arrived)
				{
					dropDraft(held, "it was not live in time"); // a late bot is let go at once
				}
			}
			try
			{
				ready.accept(came);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: a PvP event's draft callback failed: " + e.getMessage(), e);
			}
		});
	}

	/** A drafted bot's character is live: its place is saved from where it stands (a bot that was already live) and it is held for the event. Game thread. */
	private void arrive(Held held, HotEntry entry)
	{
		final ColdBot bot = held._bot;
		final Player player = entry._player;
		synchronized (bot)
		{
			if ((_hot.get(bot.getId()) != entry) || player.isDead() || (World.getInstance().findObject(player.getObjectId()) == null))
			{
				dropDraft(held, "its character was not standing"); // died or left the world since it was picked
				return;
			}
			if (held._wasHot)
			{
				// It was live: the row is as old as the last refresh, so its place is where the character stands now.
				held._place = new HotOlympiad.Place(player.getX(), player.getY(), player.getZ(), _carryHpMp ? player.getCurrentHp() : bot.getSimHp(), _carryHpMp ? player.getCurrentMp() : bot.getSimMp(), bot.getCarriedState(), bot.getLeg());
			}
			if (!PhantomManager.getInstance().holdDrafted(player))
			{
				dropDraft(held, "it could not be held");
				return;
			}
			entry._applied = null;
			entry._lastNearAt = LivingClock.now();
			held._arrived = true;
		}
	}

	/** Takes a bot back out of a draft that did not reach the event; whatever it was doing goes on. */
	private void dropDraft(Held held, String why)
	{
		if (_drafted.remove(held._bot.getId(), held))
		{
			held._bot.getDecisions().add(LivingClock.now(), null, "Drafting into a PvP event stopped: " + why);
		}
	}

	/**
	 * Gives a drafted bot back (see {@code ModuleTeams.release}): off its team and revived if dead, its row captured once (the shots and potions spent in
	 * the event are real), then the row's place put back and the character teleported there with the health it had; the hold ends and the life step carries
	 * on from there. It cools by itself as usual once no player is near. Game thread.
	 * @param player the drafted bot's character
	 */
	public void releaseDraft(Player player)
	{
		final long id = PhantomManager.getInstance().livingBotIdOf(player);
		final Held held = (id <= 0L) ? null : _drafted.get(id);
		if (held == null)
		{
			if (PhantomManager.getInstance().endDraftEvent(player)) // held, but the handoff lost track of it (it stopped): the event flags still come off
			{
				PhantomManager.getInstance().endDraftHold(player);
			}
			return;
		}
		final ColdBot bot = held._bot;
		synchronized (bot)
		{
			try
			{
				final long now = LivingClock.now();
				PhantomManager.getInstance().endDraftEvent(player);
				if (World.getInstance().findObject(player.getObjectId()) != null)
				{
					capture(bot, player, now); // what the event spent
					final HotOlympiad.Place place = held._place;
					place.restore(bot);
					player.abortCast();
					player.teleToLocation(new Location(place.x(), place.y(), place.z()));
					player.onTeleported(); // a clientless player stays invisible and mid-teleport until this runs
					player.broadcastUserInfo();
					player.setCurrentHp((place.simHp() > 0) ? Math.min(player.getMaxHp(), place.simHp()) : player.getMaxHp());
					player.setCurrentMp((place.simMp() >= 0) ? Math.min(player.getMaxMp(), place.simMp()) : player.getMaxMp());
					player.setCurrentCp(player.getMaxCp());
					final HotEntry entry = _hot.get(id);
					if ((entry != null) && (entry._player == player))
					{
						entry._applied = null; // it puts its hunt (or its trip) on again from here
						entry._lastNearAt = now; // the cooling grace counts from now
						clearRoute(entry);
						resetProgress(entry, now);
					}
					_dao.update(bot);
				}
				bot.getDecisions().add(now, null, "Back from a PvP event");
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not give " + bot.getName() + " back from a PvP event cleanly: " + e.getMessage(), e);
			}
			finally
			{
				PhantomManager.getInstance().endDraftHold(player);
				_drafted.remove(id, held);
			}
		}
	}

	/**
	 * Holds a hot living bot for a war battle: the life step, the row capture and cooling leave it alone until {@link #releaseWar}. Game thread.
	 * @param player the bot's live character
	 * @return whether it is held (false for a character that is not a hot living bot)
	 */
	public boolean holdForWar(Player player)
	{
		final long id = PhantomManager.getInstance().livingBotIdOf(player);
		final HotEntry entry = (id <= 0L) ? null : _hot.get(id);
		if ((entry == null) || (entry._player != player) || _drafted.containsKey(id))
		{
			return false;
		}
		_warHeld.add(id);
		return true;
	}

	/**
	 * Lets a war-held bot go: its row is captured once (what the battle spent), then the life step carries on from where it stands, with no teleport and no
	 * revive (a bot released dead goes through {@link #live}'s normal death path: a moment on the ground, then town). Game thread.
	 * @param player the bot's live character
	 */
	public void releaseWar(Player player)
	{
		final long id = PhantomManager.getInstance().livingBotIdOf(player);
		if ((id <= 0L) || !_warHeld.contains(id))
		{
			return;
		}
		final HotEntry entry = _hot.get(id);
		final ColdBot bot = (entry == null) ? null : entry._bot;
		if (bot == null)
		{
			_warHeld.remove(id);
			return;
		}
		synchronized (bot)
		{
			try
			{
				final long now = LivingClock.now();
				if ((entry._player == player) && (World.getInstance().findObject(player.getObjectId()) != null))
				{
					capture(bot, player, now); // what the battle spent
					entry._applied = null; // it puts its hunt (or its trip) on again from here
					entry._lastNearAt = now; // the cooling grace counts from now
					entry._deadSince = 0; // a dead bot lies its moment from here
					clearRoute(entry);
					resetProgress(entry, now);
					_dao.update(bot);
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: could not give " + bot.getName() + " back from a war battle cleanly: " + e.getMessage(), e);
			}
			finally
			{
				_warHeld.remove(id);
			}
		}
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
							if (held(bot.getId()))
							{
								continue; // in a PvP event or a war battle: its place and health are the event's, the row is written once it is released
							}
							final Signed inGame = _olympiad.get(bot.getId());
							if ((inGame != null) && (olympiadStage(inGame, player) == HotOlympiad.Stage.IN_GAME))
							{
								continue; // in a stadium: its place and health are the game's, the row is written once it is back
							}
							final boolean leveled = onRowClass(bot, player) && (player.getLevel() > bot.getLevel());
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
										if (!BotBuffSuite.keepHot(player)) // its class's template; a class with none keeps the pre-buff kit
										{
											keepBuffSuite(player);
										}
									}
									else
									{
										BotBuffSuite.clearHot(player); // no-end suite buffs an earlier run with the option on left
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
						liveStepFailed(bot, "hot-row refresh", e);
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

	/** Bots whose live step failed this run, logged once as a warning each (FPC-698). */
	private final Set<Long> _stepFailLogged = ConcurrentHashMap.newKeySet();

	/**
	 * Logs a live bot's failed step: the first failure of each bot this run as a warning with its stack trace, the rest at FINE. A failing step
	 * leaves the bot standing where it is, and at FINE alone the log showed only the stuck watchdog's warning, never why (FPC-698).
	 */
	private void liveStepFailed(ColdBot bot, String what, Exception e)
	{
		if (_stepFailLogged.add(bot.getId()))
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: " + what + " failed for bot " + bot.getName() + " (" + bot.getId() + ", " + bot.getActivity() + "): " + e + ". Logged once per bot; it may stand still until it cools.", e);
		}
		else
		{
			LOGGER.log(Level.FINE, "LivingPopulation: " + what + " failed for bot " + bot.getId() + ": " + e.getMessage(), e);
		}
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
					if ((player == null) || (bot == null) || (entry._applied == null) || !walksBetweenScans(bot, player) || held(bot.getId()) || (World.getInstance().findObject(player.getObjectId()) == null))
					{
						continue;
					}
					try
					{
						synchronized (bot)
						{
							if ((_hot.get(bot.getId()) == entry) && !_partied.contains(bot.getId()) && walksBetweenScans(bot, player))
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
						liveStepFailed(bot, "move step", e);
					}
				}
			}
			finally
			{
				_moving.set(false);
			}
		});
	}

	/** @return whether this live bot is still on its way to its fishing spot: on a fishing trip with no rod out yet (FPC-859) */
	private static boolean onWayToWater(String activity, Player player)
	{
		return ColdLife.FISHING.equals(activity) && !PhantomManager.getInstance().isLivingFishing(player);
	}

	/** @return whether a live bot in this activity walks, so its walk is kept moving between the handoff scans */
	private static boolean walksBetweenScans(ColdBot bot, Player player)
	{
		final String activity = bot.getActivity();
		return onWayToWater(activity, player) || ColdLife.WALKING_TO_TOWN.equals(activity) || ColdLife.TO_ZONE.equals(activity) || ColdLife.MAMMON.equals(activity) || ColdLife.IN_TOWN.equals(activity) || ColdLife.CLASS_MASTER.equals(activity) || ColdLife.VILLAGE_MASTER.equals(activity) || ColdLife.TRAINER.equals(activity) || ColdLife.SIGNS_PRIEST.equals(activity) || ColdLife.TO_ENTRANCE.equals(activity) || ColdLife.NEWBIE_GUIDE.equals(activity) || ColdLife.AFK.equals(activity) || ColdLife.RACE_TRACK.equals(activity);
	}

	/** Shows the live bots to real players in the party matching window (waiting list and rooms). Game thread. */
	private void syncPartyRooms()
	{
		final List<BotPartyRooms.Hot> hot = new ArrayList<>();
		for (HotEntry entry : _hot.values())
		{
			final Player player = entry._player;
			final ColdBot bot = entry._bot;
			if ((player != null) && (bot != null) && !_pilots.contains(bot.getId()) && !held(bot.getId()) && !_hotRaids.raiding(bot.getId()) && (World.getInstance().findObject(player.getObjectId()) != null))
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
			if ((player == null) || (bot == null) || (World.getInstance().findObject(player.getObjectId()) == null) || _partied.contains(bot.getId()) || _pilots.contains(bot.getId()) || held(bot.getId()) || _hotRaids.raiding(bot.getId()))
			{
				continue; // an autopilot keeps the party its player made; a drafted bot keeps the one its event made; a live raid keeps its own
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

	/** @return whether a flagged bot is kept live a while longer instead of cooled (same cap as its trip wait, from the same first-seen stamp) */
	private boolean coolHeldByFlag(HotEntry entry, Player player)
	{
		final FlagTrainRules.Settings settings = FlagTrainRules.settings();
		if (!settings.waitOutFlag() || (player.getPvpFlag() == 0))
		{
			return false;
		}
		final long wall = System.currentTimeMillis();
		if (entry._flagSince == 0L)
		{
			entry._flagSince = wall;
		}
		return FlagTrainRules.holdTrip(true, entry._flagSince, wall, settings.waitMaxMs());
	}

	/**
	 * A flagged (purple) hot bot keeps hunting instead of planning a town trip until the server clears the flag, but never longer than the
	 * setting (the flag renews while it fights, so a bot in a long fight would never go). Wall clock: the flag is the server's, not the sim's.
	 * @return whether the trip waits
	 */
	private boolean holdsForFlag(HotEntry entry, Player player, ColdBot bot, long now)
	{
		final FlagTrainRules.Settings settings = FlagTrainRules.settings();
		if (!settings.waitOutFlag() || (player.getPvpFlag() == 0))
		{
			entry._flagSince = 0L;
			entry._flagGaveUp = false;
			return false;
		}
		final long wall = System.currentTimeMillis();
		if (entry._flagSince == 0L)
		{
			entry._flagSince = wall;
			bot.getDecisions().add(now, null, "Flagged for PvP: keeps hunting and stays out of town until the flag wears off");
		}
		final boolean hold = FlagTrainRules.holdTrip(true, entry._flagSince, wall, settings.waitMaxMs());
		if (!hold && !entry._flagGaveUp)
		{
			entry._flagGaveUp = true;
			bot.getDecisions().add(now, null, "Still flagged after " + (settings.waitMaxMs() / 1000L) + " s: goes to town anyway");
		}
		return hold;
	}

	/**
	 * Phase 5 for a hot bot: the same decisions a cold bot makes ({@link ColdLife}), acted out by the live character. It
	 * hunts until it decides to go to town, then casts a Scroll of Escape (or walks), runs its errands at the grocer and
	 * the gatekeeper, sometimes sits AFK, and teleports or walks to its next zone. Walks end on arrival, not on a timer,
	 * since a live character follows the terrain. Game thread, under the bot's monitor; the row was just captured.
	 */
	void live(HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		final PhantomManager phantoms = PhantomManager.getInstance();
		if (held(bot.getId()))
		{
			return; // in a PvP event or a war battle: the PvP tick drives it, and nothing here moves it
		}
		if (olympiadTend(entry, player, bot))
		{
			return; // in a real Olympiad game: PhantomManager.serviceLivingOlympian fights it
		}
		if (_hotRaids.raiding(bot.getId()))
		{
			// A live raid party (HotRaids): the raid runtime and the party AI drive it. A dead member stays a corpse for its healer's res until the raid
			// ends; then the step below stands it up in town as any other.
			if (player.isDead())
			{
				phantoms.claimLivingDeath(player);
				if (player.isReviveRequested())
				{
					player.reviveAnswer(1);
				}
			}
			entry._applied = ColdLife.RAIDING; // the raid runtime decides who is out of idle (the leader, and the members the party AI took)
			entry._deadSince = 0;
			return;
		}
		if (player.isDead())
		{
			HotQuestSpawns.release(bot.getId()); // the quest's monsters it was fighting go with it
			entry._questLookAt = 0L;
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
		if (LivingTrades.holds(player))
		{
			return; // a real player's trade window is open: it stands still until the trade ends (FPC-686)
		}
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
		if (!_pilots.contains(bot.getId()) && !onRowClass(bot, player))
		{
			cool(bot, player, now); // its character plays another class than its row (a live switch that could not be undone): cooled, its next spawn puts it right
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
		if (!ColdLife.isHunting(activity))
		{
			HotQuestSpawns.release(bot.getId()); // a quest hunt's spawns last while it hunts
			entry._questLookAt = 0L;
		}
		final StoreVisitor visitor = _storeVisitor;
		if ((visitor != null) && _visiting.contains(bot.getId()) && visitor.visit(bot, player, now, spot -> walkInTown(entry, player, bot, spot, now, 60.0)))
		{
			return; // at a player's store (FPC-599)
		}
		tendLiveStore(player, bot);
		if (ColdLife.isHunting(activity))
		{
			if (!ColdLife.HUNTING.equals(entry._applied) && !HotQuestSpawns.WALK.equals(entry._applied))
			{
				phantoms.setLivingIdle(player, false);
				entry._applied = ColdLife.HUNTING;
			}
			if (backIntoDungeon(player, bot, life, now))
			{
				return;
			}
			if (!_pilots.contains(bot.getId()))
			{
				questHunted(entry, player, bot, life, now);
			}
			if (!_pilots.contains(bot.getId()) && HotQuestSpawns.tick(this, entry, player, bot, life, now))
			{
				return; // walking to where the quest script spawns its monsters, or taken to their ground
			}
			// Never plan a trip in the middle of a fight, nor right after going hot: every bot that went hot in one scan
			// planned in the same tick, so a whole crowd read its Scroll of Escape together in front of the player. An archer
			// out of arrows is the exception: it can only cast, so it plans its trip for more even in a fight (FPC-385).
			final String note = phantoms.takeLivingNote(player); // a flag or train decision the live character made
			if (note != null)
			{
				bot.getDecisions().add(now, null, note);
			}
			if (phantoms.takeLivingTrainEscape(player))
			{
				bot.setEmergencyTrip(true); // it ran from a train and has a scroll: the next plan takes it to town whatever it planned
				entry._planAfter = now;
			}
			if (entry._unstuckPending)
			{
				entry._unstuckPending = false;
				LivingMovement.clearRoute(entry);
				bot.setEmergencyTrip(true); // the stuck watchdog's trip: the same path as a train escape, with or without a scroll
				bot.setUnstuckTrip(true);
				entry._planNow = true;
				entry._planAfter = now;
			}
			final boolean emergency = bot.isEmergencyTrip();
			final boolean hold = !emergency && holdsForFlag(entry, player, bot, now);
			if ((!phantoms.isLivingEngaged(player) || PhantomManager.isLivingOutOfArrows(player) || emergency || entry._planNow) && (now >= entry._planAfter))
			{
				entry._planNow = false;
				bot.setHoldTrip(hold); // the step still runs (quest rewards, class change, refills it can do), but plans no trip to town
				try
				{
					step(entry, player, bot, life, now);
				}
				finally
				{
					bot.setHoldTrip(false);
				}
			}
			return;
		}

		final TravelLeg leg = bot.getLeg();
		final boolean walking = ColdLife.WALKING_TO_TOWN.equals(activity) || ColdLife.TO_ZONE.equals(activity) || ColdLife.TO_ENTRANCE.equals(activity) || ColdLife.MAMMON.equals(activity) || onWayToWater(activity, player); // FPC-859: it fights back on the way to the water too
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
								// A spot it cannot reach: the next nearest one it has not tried this trip, up to FISH_SPOT_TRIES spots.
								if (entry._fishTried == null)
								{
									entry._fishTried = new ArrayList<>();
								}
								entry._fishTried.add(stand);
								Point next = null;
								if (entry._fishTried.size() < FISH_SPOT_TRIES)
								{
									final List<Point> spots = new ArrayList<>();
									for (FishingSpots.Spot each : FishingSpots.all())
									{
										spots.add(new Point(each.x(), each.y(), each.z()));
									}
									final Point here = new Point(player.getX(), player.getY(), player.getZ());
									final double reach = Math.max(3000.0, HandoffPolicy.planarDistance(leg.from().x(), leg.from().y(), entry._fishTried.get(0).x(), entry._fishTried.get(0).y())); // as far as its first spot was, or 3000
									next = HandoffPolicy.nearestUntried(player.getX(), player.getY(), spots, entry._fishTried, reach, each2 -> life.catalog().sameLand(here, each2)); // only spots on its own land
								}
								clearRoute(entry);
								if (next != null)
								{
									bot.setLeg(new TravelLeg(leg.from(), next, now, now + leg.durationMs())); // walks to the new spot; the fishing time still starts on arrival
									bot.getDecisions().add(now, null, "Could not reach its fishing spot: tries another one");
								}
								else
								{
									bot.setLeg(TravelLeg.stay(stand, now, 0L)); // shortcut: after 3 spots it cannot reach the trip ends as if fished there; upgrade to a trip back to town for another water when that shows
								}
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
			case ColdLife.RACE_TRACK:
			{
				// shortcut: the hot track walk is almost never seen: the teleport takes the bot from the players near it and the next scan cools it, so the cold trip finishes it. It only plays out when a player stands at the track. Upgrade by keeping a bot hot while it is on a trip.
				// On the track: walks up to the Race Manager. The bet or the claim is the step's, made by the server's own ticket calls (RaceDesk).
				final boolean there = walkToward(entry, player, leg.to(), now, RACE_MANAGER_RANGE);
				// shortcut: buys where it stands after 3 min overtime, upgrade by teleporting to the manager
				if (leg.done(now) && (there || (now > (leg.endAt() + ERRAND_OVERTIME_MS))))
				{
					step(entry, player, bot, life, now);
				}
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
			case ColdLife.VILLAGE_MASTER:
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
					entry._masterSpot = (!there && (ColdLife.CLASS_MASTER.equals(activity) || ColdLife.VILLAGE_MASTER.equals(activity))) ? front : null; // (and a subclass switch at the village master)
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
			case ColdLife.TO_TOWN:
			{
				if (entry._gatekeeperTown != null)
				{
					// A paid gatekeeper trip from a town: walk up to the gatekeeper before it is sent, and not before the cast time is up.
					final Town town = life.catalog().town(entry._gatekeeperTown);
					final GeoTerrain terrain = new GeoTerrain(player.getInstanceId());
					final Point spot = ((town == null) || (town.gatekeeper() == null)) ? null : frontSpot(seed(entry, bot), town.gatekeeper(), terrain);
					if (!((spot == null) || standingAt(player, spot, terrain) || walkInTown(entry, player, bot, entry._gatekeeperTown, spot, now, ERRAND_SPOT_RANGE) || ((now - entry._gatekeeperSince) > ERRAND_OVERTIME_MS)))
					{
						break;
					}
				}
				if (leg.done(now))
				{
					entry._gatekeeperTown = null;
					clearRoute(entry);
					entry._townWalkTarget = null;
					step(entry, player, bot, life, now); // the step puts it at the arrival point of the new town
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
	 * The stuck-quest give-up timer (ColdLife.questHunted, FPC-434) counts a hot bot's hunting time on its quest step as it counts a cold one's, so both give
	 * up after the same minutes: each look adds the time since the last look, at most twice the life step interval (a gap is not hunting time). The cold
	 * resolver skips a hot row and cooling resets its resolve clock, so no minute is counted twice.
	 */
	private void questHunted(HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		final long last = entry._questLookAt;
		entry._questLookAt = now;
		final long span = QuestScriptSpawns.lookSpan(last, now, _liveStepMs);
		if (span <= 0L)
		{
			return;
		}
		final List<DecisionLog.Event> events = new ArrayList<>();
		ColdLife.questHunted(bot, span, now, life, events);
		if (!events.isEmpty())
		{
			giveQuestReward(player, bot); // a quest it gave up walking finishes as if walked: its reward goes to the character
			bot.getDecisions().addTick(now, events);
		}
	}

	/**
	 * A live bot killed a monster a class quest hunt or one of its starter quests collects from: the runner rolls the quest drop on its row, and each starter
	 * quest that needs the monster moves along by that kill, as the cold sim does for a cold bot's kills (item 17C). Runs on the event thread, under the row's lock like the hot refresh.
	 * shortcut: the live character holds no real quest items and the quest scripts are not driven, upgrade by driving the scripts' QuestState for it.
	 * @param killer the player that killed it
	 * @param npcId the monster
	 */
	public void questKill(Player killer, int npcId, org.l2jmobius.gameserver.model.actor.Npc target)
	{
		final ColdLife.Context life = _life;
		if ((life == null) || (killer == null))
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
				if ((_hot.get(bot.getId()) == entry) && HotQuestSpawns.mayCredit(target, bot.getId())) // never a monster spawned for another bot
				{
					final List<DecisionLog.Event> events = new ArrayList<>();
					if (life.quests() != null)
					{
						ColdLife.questKills(bot, List.of(npcId), life, events);
					}
					if (!_pilots.contains(bot.getId()))
					{
						ColdLife.killQuests(bot, npcId, life, events); // an autopilot's character keeps main's behaviour: no starter quests
					}
					giveQuestReward(entry._player, bot);
					bot.getDecisions().addTick(System.currentTimeMillis(), events);
				}
			}
			return;
		}
	}

	/**
	 * A live kill of a monster that levels soul crystals: each live bot of the killer's party (or the killer alone) whose crystal takes this monster's souls
	 * levels it in its row, by the monster's absorb type (LivingPopulationManager.soulChance: last hit, one random member of the party, the whole party).
	 * Never a real player's character on autopilot (its crystal is the player's own). Game thread.
	 */
	public void crystalKill(Player killer, int npcId)
	{
		final ColdLife.Context life = _life;
		if ((life == null) || (killer == null) || !ColdLife.specialAbilities())
		{
			return;
		}
		final org.l2jmobius.gameserver.model.groups.Party group = killer.getParty(); // read once: it may be disbanded meanwhile
		final List<Player> party = (group != null) ? List.copyOf(group.getMembers()) : List.of(killer); // a copy: a member leaving between the size and the pick must not throw
		final Player chosen = party.get(Rnd.get(party.size()));
		for (HotEntry entry : _hot.values())
		{
			final ColdBot bot = entry._bot;
			final Player member = entry._player;
			if ((bot == null) || (member == null) || !party.contains(member))
			{
				continue;
			}
			if (_pilots.contains(bot.getId()))
			{
				continue; // a real player's character on autopilot: its crystal is the player's own
			}
			synchronized (bot)
			{
				if (_hot.get(bot.getId()) == entry)
				{
					final boolean isKiller = member == killer;
					final boolean isChosen = member == chosen;
					final List<DecisionLog.Event> events = new ArrayList<>();
					ColdLife.levelCrystal(bot, 1.0, stage -> LivingPopulationManager.soulChance(npcId, stage, isKiller ? 1.0 : 0.0, isChosen ? 1.0 : 0.0), life.random(), events);
					if (!events.isEmpty())
					{
						bot.getDecisions().addTick(LivingClock.now(), events); // (an empty tick would close the bot's open situations in its log)
					}
				}
			}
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
		final int relief = bot.takePkRelief();
		if (relief > 0)
		{
			player.setPkKills(ColdKarma.relieved(player.getPkKills(), relief)); // Q422's Sin Eater level, as the quest script does
			player.updateUserInfo();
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
	void step(HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, long now)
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
		final Map<Integer, Integer> enchants = bot.getEnchants(); // its town visit may read enchant scrolls (ColdLife.enchantGear)
		final boolean onSub = bot.isOnSub();
		final Map<Integer, Long> crystalsBefore = PhantomManager.livingBuysCrystals() ? crystalsOf(bot) : null;
		final String hennasBefore = bot.getHennas();

		final List<DecisionLog.Event> events = new ArrayList<>();
		if (!_pilots.contains(bot.getId())) // never on a real player's own character
		{
			// A death that cost it a level took its Expertise: what it wears above its grade comes off at once (it would walk and fight under
			// the Grade Penalty), and the best pieces it holds that fit go on (FPC-727). After the snapshot above, so the live character
			// changes its gear below as for any piece the row put on or took off.
			ColdLife.shedAboveGrade(bot, life, events);
		}
		final Map<Integer, Long> manorBefore = manorItemsOf(bot);
		ColdLife.advance(bot, now, 0L, life, events);
		final Map<Integer, Long> manorBought = manorItemsOf(bot);
		manorBought.replaceAll((id, count) -> count - manorBefore.getOrDefault(id, 0L));
		manorBought.values().removeIf(count -> count <= 0L);
		if (!manorBought.isEmpty())
		{
			phantoms.giveLivingCrystals(player, manorBought); // seeds and a Harvester bought on this town visit (the row paid; the supply sync below takes the adena off the character)
		}
		if (crystalsBefore != null)
		{
			// Crystals the town visit added to the row (a piece that broke on an enchant scroll) go onto the character too: the capture reads the
			// character's crystals back as the row's, so crystals only in the row would be lost on the next scan.
			final Map<Integer, Long> gained = new HashMap<>();
			crystalsOf(bot).forEach((crystal, count) ->
			{
				final long more = count - crystalsBefore.getOrDefault(crystal, 0L);
				if (more > 0L)
				{
					gained.put(crystal, more);
				}
			});
			if (!gained.isEmpty())
			{
				PhantomManager.getInstance().giveLivingCrystals(player, gained);
			}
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
			if (ColdLife.ESCAPING.equals(before) || ColdLife.TO_TOWN.equals(before) || ColdLife.CRAFT_RETURN.equals(before) || ColdLife.DELIVERING.equals(before) || ColdLife.CRAFTING.equals(after) || ColdLife.RACE_TRACK.equals(after) || (ColdLife.DEAD.equals(before) && player.isInsideZone(ZoneId.CLAN_HALL)) || hopChainDone(player, bot, before, townBefore, after))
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
				case ColdLife.VILLAGE_MASTER:
				case ColdLife.TRAINER:
				case ColdLife.NEWBIE_GUIDE:
				case ColdLife.SIGNS_PRIEST:
				case ColdLife.RACE_TRACK:
				{
					phantoms.setLivingIdle(player, true);
					phantoms.livingSit(player, false);
					break;
				}
				case ColdLife.TO_TOWN:
				{
					phantoms.setLivingIdle(player, true);
					phantoms.livingSit(player, false);
					final Town from = (townBefore == null) ? null : life.catalog().town(townBefore);
					if (HandoffPolicy.paidGatekeeperHop(before, townBefore, bot.getTown()) && (leg != null) && teleportPending(player, leg) && (from != null) && (from.gatekeeper() != null))
					{
						// Paid the gatekeeper of the town it stands in: it walks up to the gatekeeper first and is sent from there (the live step), as on the way to a zone.
						entry._gatekeeperTown = from.name();
						entry._gatekeeperSince = now;
					}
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

		// Switched between its main class and its subclass at the village master: the character switches too (stock subclass), at the row's level,
		// skills and gear for that class. Should the character not switch, the row goes back, so the two never disagree.
		if (onSub != bot.isOnSub())
		{
			if (!switchLive(phantoms, player, bot, life))
			{
				bot.switchClass();
				final boolean back = switchLive(phantoms, player, bot, life); // the character back on the row's class, level, skills and gear, whatever the failed switch left
				_switchFailed.add(bot.getId()); // no new try while live this run (ColdLife.setClassLocked): it switches once cold
				LOGGER.warning("LivingPopulation: " + bot.getName() + " could not change class live; " + (back ? ("it stays on its " + (bot.isOnSub() ? "subclass" : "main class") + " and switches once cold") : "its character could not be put back on the row's class either (its captures wait until they agree)") + ".");
				bot.getDecisions().add(now, null, "Could not change class live; stays on its " + (bot.isOnSub() ? "subclass" : "main class") + " for now");
			}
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
		if (slots && (!bot.getGear().equals(gear) || !bot.getEnchants().equals(enchants) || ((rowWeapon != null) && !rowWeapon.equals(phantoms.livingGearOf(player).get(LivingGear.Slot.WEAPON))))) // (or read scrolls: re-equipped at the new enchant, a broken piece destroyed)
		{
			phantoms.livingWearGear(player, LivingGear.items(LivingGear.decode(bot.getGear())), _pilots.contains(bot.getId()) ? null : bot.getEnchants()); // a player's own enchants are never set from the row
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
		if ((ColdLife.IN_TOWN.equals(before) || ColdLife.CLASS_MASTER.equals(before) || ColdLife.VILLAGE_MASTER.equals(before) || ColdLife.SIGNS_PRIEST.equals(before)) && (shopTown != null) && shopTown.hasGrocer())
		{
			final long purse = player.getAdena();
			if (phantoms.livingBuyRecoveryScroll(player))
			{
				bot.setAdena(Math.max(0L, bot.getAdena() - Math.max(0L, purse - player.getAdena())));
			}
			// Its pet's food for an hour of fighting and a revive scroll (bot pets): the row pays what the live purse paid.
			bot.setAdena(Math.max(0L, bot.getAdena() - phantoms.livingBuyPetFood(player)));
			// The Thief Keys its Unlock spends on its zone's chests, as cold shopping buys them (the row pays what the live purse paid).
			bot.setAdena(Math.max(0L, bot.getAdena() - phantoms.livingBuyChestKeys(player, LivingPopulationManager.getInstance().chestKeysWanted(bot))));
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

	/** @return the live character of a bot that is hot and spawned, or null (a bot in flight or cold has none) */
	Player lottoHolder(ColdBot bot)
	{
		final HotEntry entry = _hot.get(bot.getId());
		return (entry == null) ? null : entry._player;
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
			if (ColdHeroes.shoutDue(LivingClock.now(), base, dice)) // the sim clock (real time at speed 1, where hot bots live), the cold heroes' beat is on it too; one beat for every hero
			{
				PhantomManager.getInstance().livingHeroShout(player, ColdHeroes.shoutLine(dice));
			}
		}
	}

	/** See {@link LivingTownMovement#runErrands}. */
	void runErrands(HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		livingTownMovement().runErrands(entry, player, bot, life, now);
	}

	/** See {@link LivingTownMovement#errandsDone}. */
	static boolean errandsDone(HotEntry entry)
	{
		return LivingTownMovement.errandsDone(entry);
	}

	/** See {@link LivingTownMovement#strollsInTown}. */
	static boolean strollsInTown(ColdBot bot, ColdLife.Context life)
	{
		return LivingTownMovement.strollsInTown(bot, life);
	}

	/** See {@link LivingTownMovement#recoverInHall}. */
	static void recoverInHall(PhantomManager phantoms, Player player, ColdBot bot)
	{
		LivingTownMovement.recoverInHall(phantoms, player, bot);
	}

	/** See {@link LivingTownMovement#teleportPending}. */
	static boolean teleportPending(Player player, TravelLeg leg)
	{
		return LivingTownMovement.teleportPending(player, leg);
	}

	/** See {@link LivingTownMovement#teleportOut}. */
	static void teleportOut(HotEntry entry, Player player, ColdBot bot, TravelLeg leg)
	{
		LivingTownMovement.teleportOut(entry, player, bot, leg);
	}

	/** See {@link LivingTownMovement#seed}. */
	static long seed(HotEntry entry, ColdBot bot)
	{
		return LivingTownMovement.seed(entry, bot);
	}

	/** See {@link LivingTownMovement#newVisit}. */
	static void newVisit(HotEntry entry, ColdBot bot, ColdLife.Context life)
	{
		LivingTownMovement.newVisit(entry, bot, life);
	}

	/** See {@link LivingTownMovement#dwelled}. */
	static boolean dwelled(HotEntry entry, boolean there, long now)
	{
		return LivingTownMovement.dwelled(entry, there, now);
	}

	/** See {@link LivingTownMovement#standUp}. */
	static void standUp(Player player, HotEntry entry)
	{
		LivingTownMovement.standUp(player, entry);
	}

	/** See {@link LivingTownMovement#waitInTown}. */
	boolean waitInTown(HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, TravelLeg leg, long now, boolean afk)
	{
		return livingTownMovement().waitInTown(entry, player, bot, life, leg, now, afk);
	}

	/** See {@link LivingTownMovement#walkInTown}. */
	boolean walkInTown(HotEntry entry, Player player, ColdBot bot, Point target, long now, double arriveRange)
	{
		return livingTownMovement().walkInTown(entry, player, bot, target, now, arriveRange);
	}

	/** See {@link LivingTownMovement#walkInTown}. */
	boolean walkInTown(HotEntry entry, Player player, ColdBot bot, String townName, Point target, long now, double arriveRange)
	{
		return livingTownMovement().walkInTown(entry, player, bot, townName, target, now, arriveRange);
	}

	/** See {@link LivingTownMovement#standingAt}. */
	static boolean standingAt(Player player, Point spot, LivingRoute.Terrain terrain)
	{
		return LivingTownMovement.standingAt(player, spot, terrain);
	}

	/** See {@link LivingTownMovement#loosen}. */
	static List<Point> loosen(long seed, List<Point> walk, LivingRoute.Terrain terrain)
	{
		return LivingTownMovement.loosen(seed, walk, terrain);
	}

	/** See {@link LivingTownMovement#frontSpot}. */
	static Point frontSpot(long seed, Point stop, LivingRoute.Terrain terrain)
	{
		return LivingTownMovement.frontSpot(seed, stop, terrain);
	}

	/** See {@link LivingTownMovement#errandSpot}. */
	static Point errandSpot(long seed, Point stop, LivingRoute.Terrain terrain)
	{
		return LivingTownMovement.errandSpot(seed, stop, terrain);
	}

	/** See {@link LivingTownMovement#onRoof}. */
	static boolean onRoof(Player player, Point stop, LivingRoute.Terrain terrain)
	{
		return LivingTownMovement.onRoof(player, stop, terrain);
	}

	/** See {@link LivingTownMovement#upWall}. */
	static boolean upWall(Player player, LivingRoute.Terrain terrain, int x, int y, int z)
	{
		return LivingTownMovement.upWall(player, terrain, x, y, z);
	}

	/** See {@link LivingMovement#walkToward}. */
	boolean walkToward(HotEntry entry, Player player, Point target, long now, double arriveRange)
	{
		return livingMovement().walkToward(entry, player, target, now, arriveRange);
	}

	/** See {@link LivingMovement#walkToward}. */
	boolean walkToward(HotEntry entry, Player player, Point target, long now, double arriveRange, boolean mayHop)
	{
		return livingMovement().walkToward(entry, player, target, now, arriveRange, mayHop);
	}

	/** See {@link LivingMovement#backIntoDungeon}. */
	boolean backIntoDungeon(Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		return livingMovement().backIntoDungeon(player, bot, life, now);
	}

	/** See {@link LivingMovement#clearRoute}. */
	static void clearRoute(HotEntry entry)
	{
		LivingMovement.clearRoute(entry);
	}

	/** The live terrain for route planning: the server's geodata, and its water zones (the sea and the rivers at sea level). */
	static final class GeoTerrain implements LivingRoute.Terrain
	{
		final int _instanceId;

		GeoTerrain(int instanceId)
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

	/** See {@link LivingTownMovement#reviveInTown}. */
	void reviveInTown(HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		livingTownMovement().reviveInTown(entry, player, bot, life, now);
	}

	/** See {@link LivingTownMovement#townPointFor}. */
	static Point townPointFor(Player player, ColdLife.Context life)
	{
		return LivingTownMovement.townPointFor(player, life);
	}

	/** See {@link LivingMovement#waypoint}. */
	static Point waypoint(Player player, Point target, double distance, double step, double turn)
	{
		return LivingMovement.waypoint(player, target, distance, step, turn);
	}

	/** See {@link LivingMovement#resetProgress}. */
	static void resetProgress(HotEntry entry, long now)
	{
		LivingMovement.resetProgress(entry, now);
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
	 * @param joining the bot that joins them
	 * @return where a bot joining that party goes live: beside the hunting live member standing out of a fight that is nearest to the bot's own cold
	 *         position, or null when there is none now (the bot waits cold in the party)
	 */
	private Point joinSpot(List<ColdBot> members, ColdBot joining)
	{
		final List<Point> calm = new ArrayList<>();
		for (ColdBot member : members)
		{
			final HotEntry entry = _hot.get(member.getId());
			final Player player = (entry == null) ? null : entry._player;
			if ((player != null) && ColdLife.isHunting(member.getActivity()) && !player.isDead() && !player.isInCombat() && (World.getInstance().findObject(player.getObjectId()) != null))
			{
				calm.add(new Point(player.getX(), player.getY(), player.getZ()));
			}
		}
		final int nearest = HandoffPolicy.nearestSpot(joining.getX(), joining.getY(), calm);
		return (nearest < 0) ? null : calm.get(nearest);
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
				if (_stores.containsKey(bot.getId()))
				{
					// A party member's life step does not run, so nothing else would close its private store, and a character in store
					// mode cannot stand up or move: it would sit there selling while its party calls it (FPC-632). The store closes now,
					// its unsold goods back in the bag, and its break is over.
					final HotEntry entry = _hot.get(bot.getId());
					final Player player = (entry == null) ? null : entry._player;
					closeLiveStore(bot, player);
					if (player != null)
					{
						PhantomManager.getInstance().livingSit(player, false);
					}
					if (ColdLife.AFK.equals(bot.getActivity()) || ColdLife.RESTING.equals(bot.getActivity()))
					{
						bot.setActivity(ColdLife.HUNTING);
						bot.setLeg(null);
					}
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

	/** See {@link LivingStateCapture#captureSupplies}. */
	static void captureSupplies(ColdBot bot, Player player)
	{
		LivingStateCapture.captureSupplies(bot, player);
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

	/** See {@link LivingTownMovement#townStopAt}. */
	Point townStopAt(ColdBot bot)
	{
		return livingTownMovement().townStopAt(bot);
	}

	/** See {@link LivingTownMovement#spawnErrandStep}. */
	int spawnErrandStep(ColdBot bot)
	{
		return livingTownMovement().spawnErrandStep(bot);
	}

	/** See {@link LivingTownMovement#arrivalSpot}. */
	static Point arrivalSpot(ColdBot bot, Point point)
	{
		return LivingTownMovement.arrivalSpot(bot, point);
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
			bot.setEmergencyTrip(false); // a train's leftovers do not follow it into a live life
			bot.takeTrained();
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
		// A row with gear wears it even before the first resolver pass set the travel context (_life): a bot made live in that gap at a server start
		// used to get the tier look (a ready-made best-in-grade set), and the capture then wrote that free set into its row (FPC-728).
		final List<Integer> gear = ((bot.getGear() != null) && ((_life == null) || (_life.gear() != null))) ? LivingGear.items(LivingGear.decode(bot.getGear())) : null;
		final int augWeapon = bot.getAugWeapon();
		final int augId = bot.getAugId();
		final Map<Integer, Integer> enchants = bot.getEnchants(); // the pieces it enchanted cold are worn at their enchant
		final int mainClass = bot.getMainClass(); // the character's base class; its subclass (index 1) is the row's, played when the row plays it
		final int subClass = bot.getSubClass();
		final boolean onSub = bot.isOnSub();
		final long generation = _generation.get(); // this run's token; a stop bumps it so this callback can detect a restart
		dispatch(() ->
		{
			try
			{
				final Player phantom = PhantomManager.getInstance().spawnLivingPopulationPhantom(id, charId, name, classId, level, expIntoLevel, adena, gearLevel, gear, enchants, soulshots, potions, arrowId, arrows, escapes, idle, sp, skills, location, mainClass, subClass, onSub);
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
						// Its karma and PK count go with it (a red name stays red), and come back at capture. A cursed weapon's bearer keeps what the
						// weapon set on the character (FPC-612). A row that still has the weapon's karma from before that fix, while it bears none, takes
						// the character's own: the weapon gave that back when it left.
						if (org.l2jmobius.gameserver.managers.CursedWeaponsManager.getInstance().checkOwnsWeaponId(phantom.getObjectId()) < 0)
						{
							if (bot.getKarma() >= CURSED_KARMA)
							{
								bot.setKarma(phantom.getKarma());
								bot.setPkKills(phantom.getPkKills());
								_dao.update(bot);
							}
							phantom.setPkKills(bot.getPkKills());
							phantom.setKarma(bot.getKarma());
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
	void cool(ColdBot bot, Player player, long now)
	{
		if (_pilots.contains(bot.getId()))
		{
			return; // a real player's character on autopilot: never cooled
		}
		if (held(bot.getId()))
		{
			return; // in a PvP event or a war battle: it cools once the event releases it
		}
		bot.setOlympiadTrip(false); // a cooled bot is the cold paper round's again: no town trip is asked of it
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
		HotQuestSpawns.release(bot.getId()); // a quest hunt's spawned monsters go with it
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
		_visiting.remove(bot.getId());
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
							if (ColdLife.diedHot(bot, townPointFor(player, life), player.isInsideZone(org.l2jmobius.gameserver.model.zone.ZoneId.TOWN), at, life, events) != null)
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
		HotQuestSpawns.release(bot.getId());
		_pinned.remove(bot.getId());
		_drafted.remove(bot.getId()); // the event lost its character: nothing is held any more
		_warHeld.remove(bot.getId());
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
	static final class Signed
	{
		private final long _since = System.currentTimeMillis();
		private volatile HotOlympiad.Stage _stage = HotOlympiad.Stage.QUEUED;
		private volatile long _stageAt = _since;
		private volatile long missingAt;
	}

	/** Hot bots signed up in the REAL Olympiad queue (see {@link HotOlympiad}). */
	final ConcurrentHashMap<Long, Signed> _olympiad = new ConcurrentHashMap<>();

	/** @return whether the bot is signed up in the real Olympiad (queued or in a game) or drafted into a PvP event; the cold paper Olympiad and every cold PvP feature leave it alone */
	public boolean olympiadHeld(long id)
	{
		return _olympiad.containsKey(id) || held(id);
	}

	/** @return where the server has the bot's character: in no queue, waiting in one, or picked for a game (the stage clock restarts when it changes) */
	static HotOlympiad.Stage olympiadStage(Signed signed, Player player)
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

	/** See {@link LivingStateCapture#captureOlympiadTokens}. */
	static void captureOlympiadTokens(ColdBot bot, Player player)
	{
		LivingStateCapture.captureOlympiadTokens(bot, player);
	}

	/** The Grand Olympiad Manager's NPC id. */
	private static final int OLYMPIAD_MANAGER_ID = 31688;
	/** How long a pick for the Olympiad waits for the bot's next town visit (wall clock). */
	private static final long OLYMPIAD_ERRAND_WAIT_MS = 3_600_000L;

	/** @return the town's Grand Olympiad Manager spawn (nearest its gatekeeper or grocer, within a town's size), or null when it has none */
	static Point olympiadManagerOf(Town town)
	{
		final List<Point> spawns = new ArrayList<>();
		for (org.l2jmobius.gameserver.model.spawns.Spawn spawn : org.l2jmobius.gameserver.data.SpawnTable.getInstance().getSpawns(OLYMPIAD_MANAGER_ID))
		{
			spawns.add(new Point(spawn.getX(), spawn.getY(), spawn.getZ()));
		}
		return TownErrands.managerNear(town, spawns);
	}

	/**
	 * Signs a hot noble up in the REAL Olympiad queue as a player does (the stock registration, on the game thread), for the match its cold plan
	 * picked. The server matches it with whoever else is queued; the points and results are the server's. It stays hot until its game ends or the queue
	 * drops it ({@link HotOlympiad}). Refused for a bot in a party, a pilot, or one the cold model keeps cold (a raid, a siege, a clan quest, logged off).
	 * There is no festival flag on a bot, so none is checked. If its town has a Grand Olympiad Manager it is picked for that town's next visit: the manager
	 * is one of its stops and it signs up there ({@link #olympiadAtManager}); in a town with none it signs up where it stands.<br>
	 * shortcut: a town with no Grand Olympiad Manager signs up where the bot hunts; upgrade by sending it to a town that has one.
	 * @param bot a hot bot
	 * @param wantsClassed its pick, as the cold round's dice give it
	 */
	public void olympiadSignUp(ColdBot bot, boolean wantsClassed)
	{
		final HotEntry entry = _hot.get(bot.getId());
		final Player player = (entry == null) ? null : entry._player;
		if ((player == null) || _drafted.containsKey(bot.getId()) || !HotOlympiad.maySignUp(bot.isNoble(), bot.isOnSub(), ColdLife.isHunting(bot.getActivity()), !player.isDead(), _olympiad.containsKey(bot.getId()), _pilots.contains(bot.getId()) || (bot.getId() <= 0), _partied.contains(bot.getId()) || (bot.getParty() != 0L), ColdLife.staysCold(bot, _life)))
		{
			return;
		}
		dispatch(() ->
		{
			try
			{
				synchronized (bot)
				{
					if ((_hot.get(bot.getId()) != entry) || (entry._olympiadWanted != null))
					{
						return;
					}
					final ColdLife.Context life = _life;
					final Town town = ((life == null) || (bot.getTown() == null)) ? null : life.catalog().town(bot.getTown());
					if ((town != null) && (olympiadManagerOf(town) != null))
					{
						entry._olympiadWanted = wantsClassed;
						entry._olympiadWantedAt = System.currentTimeMillis();
						bot.setOlympiadTrip(true); // its next plan out of a fight is a visit to this town
						bot.getDecisions().add(LivingClock.now(), "olympiad", "Means to sign up for the Grand Olympiad at the manager on its next visit to " + town.name());
						return;
					}
					registerOlympiad(bot, entry, player, wantsClassed);
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: Olympiad sign-up failed for bot " + bot.getId() + ": " + e.getMessage(), e);
			}
		});
	}

	/** @return the pick that waits for this town visit's manager stop, or null when none (a stale pick is dropped) */
	static Boolean olympiadPick(HotEntry entry)
	{
		final Boolean wanted = entry._olympiadWanted;
		if ((wanted != null) && ((System.currentTimeMillis() - entry._olympiadWantedAt) > OLYMPIAD_ERRAND_WAIT_MS))
		{
			entry._olympiadWanted = null;
			entry._bot.setOlympiadTrip(false);
			return null;
		}
		return wanted;
	}

	/** The bot has stood its while at the manager of this town visit: it signs up there if it still may. Game thread, under the bot's lock. */
	void olympiadAtManager(HotEntry entry, Player player, ColdBot bot)
	{
		final Boolean classed = entry._olympiadWanted;
		entry._olympiadWanted = null;
		bot.setOlympiadTrip(false);
		entry._olympiadStop = null;
		if ((classed == null) || _drafted.containsKey(bot.getId()) || !HotOlympiad.maySignUp(bot.isNoble(), bot.isOnSub(), ColdLife.IN_TOWN.equals(bot.getActivity()), !player.isDead(), _olympiad.containsKey(bot.getId()), _pilots.contains(bot.getId()) || (bot.getId() <= 0), _partied.contains(bot.getId()) || (bot.getParty() != 0L), ColdLife.staysCold(bot, _life)))
		{
			return;
		}
		registerOlympiad(bot, entry, player, classed);
	}

	/** The registration itself, once the bot stands where it signs up. Game thread, under the bot's lock. */
	void registerOlympiad(ColdBot bot, HotEntry entry, Player player, boolean wantsClassed)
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

	/** Makes a hot hunter plan on its next life step even in a fight (a spot dispute sent it away); a bot that is not hunting plans when it is done anyway. */
	public void planNow(long id)
	{
		final HotEntry entry = _hot.get(id);
		if (entry != null)
		{
			entry._planNow = true;
			entry._planAfter = 0L;
		}
	}

	/**
	 * @param id a bot id
	 * @param player a live character
	 * @return whether the bot is tracked hot as that character now (not cooling, not tracked as another character)
	 */
	boolean tracks(long id, Player player)
	{
		final HotEntry entry = _hot.get(id);
		return (entry != null) && (player != null) && (entry._player == player);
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
			bot.setEmergencyTrip(false);
			bot.takeTrained();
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

	/** Runs handoff work on a game thread, counted in {@link #_inFlight} until it ends (shutdown waits for it). LivingGiveItems sends live gifts here too. */
	void dispatch(Runnable work)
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
		_visiting.clear();
		_hotRaids.clear();
		_stuck = List.of();
		HotQuestSpawns.releaseAll(); // the module stops: no quest monster stays in the world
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
		_warHeld.clear();
		_drafted.clear(); // every held bot was captured with its place put back (captureForShutdown) and cooled above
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

	/** See {@link LivingStateCapture#mirrorSigns}. */
	void mirrorSigns(ColdBot bot, Player phantom)
	{
		livingStateCapture().mirrorSigns(bot, phantom);
	}

	/** See {@link LivingStateCapture#captureForShutdown}. */
	void captureForShutdown(ColdBot bot, Player player, long now)
	{
		livingStateCapture().captureForShutdown(bot, player, now);
	}

	/** See {@link LivingStateCapture#capture}. */
	void capture(ColdBot bot, Player player, long now)
	{
		livingStateCapture().capture(bot, player, now);
	}

	/** See {@link LivingStateCapture#captureLive}. */
	void captureLive(ColdBot bot, Player player, long now)
	{
		livingStateCapture().captureLive(bot, player, now);
	}

	/** See {@link LivingStateCapture#wearPickedUp}. */
	void wearPickedUp(ColdBot bot, Player player, long now)
	{
		livingStateCapture().wearPickedUp(bot, player, now);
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
	 * Opens a hot bot's SELL store at once, for goods it took out of its town listing to sell to a player it came over to (FPC-634).
	 * The character already sits. The store then closes like any of its stores ({@link #unstageStore}, or cooling, which puts what is
	 * left in its bag).
	 * @param bot the bot
	 * @param player its live character
	 * @param sell the lines
	 * @return the lines that could not be listed (all of them when no store opened)
	 */
	List<BotStores.Line> openStoreNow(ColdBot bot, Player player, List<BotStores.Line> sell)
	{
		if ((player == null) || _pilots.contains(bot.getId()) || _stores.containsKey(bot.getId()))
		{
			return new ArrayList<>(sell);
		}
		final Staged staged = new Staged(sell, List.of(), List.of());
		if (_stores.putIfAbsent(bot.getId(), staged) != null)
		{
			return new ArrayList<>(sell);
		}
		final List<BotStores.Line> rejected = PhantomManager.getInstance().livingOpenStore(player, sell, List.of());
		if (player.getPrivateStoreType() == org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType.NONE)
		{
			_stores.remove(bot.getId(), staged);
			return new ArrayList<>(sell);
		}
		staged._live = true; // from here the close reads the character
		LOGGER.info("LivingPopulation: " + bot.getName() + " opened a store next to a player it came to (" + sell.size() + " line(s), " + rejected.size() + " refused)");
		return rejected;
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
	void closeLiveStore(ColdBot bot, Player player)
	{
		if (_stores.containsKey(bot.getId()))
		{
			unstageStore(bot, player).forEach((itemId, count) -> bot.getItems().takeIn(itemId, count));
		}
	}

	/** @return whether a live bot in this activity may sit in its private store: its AFK break, a rest, or a crafter at work (FPC-698) */
	static boolean storeActivity(String activity)
	{
		return ColdLife.AFK.equals(activity) || ColdLife.RESTING.equals(activity) || ColdLife.CRAFTING.equals(activity);
	}

	/** Opens a staged store when the character sits, and closes an open one the character left (stood up, fought, died, or its break ended). Game thread, under the bot's monitor. */
	private void tendLiveStore(Player player, ColdBot bot)
	{
		final Staged staged = _stores.get(bot.getId());
		if (staged == null)
		{
			return;
		}
		final PhantomManager phantoms = PhantomManager.getInstance();
		// A store belongs to a break: once its activity is no longer one it sits through (it walks off to a zone, a town or a gatekeeper),
		// the store closes. Left open, the character could not stand up from it, so it stood in the street for minutes (FPC-698).
		final boolean sitsWithStore = storeActivity(bot.getActivity());
		if (staged._live)
		{
			if (!sitsWithStore || !player.isSitting() || player.isDead() || phantoms.isLivingEngaged(player) || (player.getPrivateStoreType() == org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType.NONE))
			{
				closeLiveStore(bot, player);
			}
		}
		else if (sitsWithStore && player.isSitting() && !player.isDead() && !phantoms.isLivingEngaged(player))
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
		recordEnchants(bot, player);
	}

	/**
	 * The row records the enchants its character wears. Not for a real player's character on autopilot: its row keeps none, so its pick-ups,
	 * keeps and shopping weigh everything at +0 as on main, and its own enchants are never set from the row (livingWearGear gets null).
	 */
	void recordEnchants(ColdBot bot, Player player)
	{
		if (!_pilots.contains(bot.getId()) && onRowClass(bot, player)) // another class's enchants are never written into this class's row
		{
			bot.setEnchants(PhantomManager.getInstance().livingEnchantsOf(player));
		}
	}

	/** @return whether the character plays the class its row plays (class index 1 for the subclass): only then are its level, experience, SP and gear the row's */
	boolean onRowClass(ColdBot bot, Player player)
	{
		if (_pilots.contains(bot.getId()))
		{
			return true; // a real player's character on autopilot: read back as on main, whatever class it plays
		}
		final boolean same = player.getClassIndex() == (bot.isOnSub() ? 1 : 0);
		if (!same && _classMismatchLogged.add(bot.getId()))
		{
			LOGGER.warning("LivingPopulation: " + bot.getName() + "'s character is on class index " + player.getClassIndex() + " but its row on its " + (bot.isOnSub() ? "subclass" : "main class") + ": its level, experience, SP and gear are not read back until they agree.");
		}
		else if (same)
		{
			_classMismatchLogged.remove(bot.getId());
		}
		return same;
	}

	/** Bots whose live class switch failed this run: they switch only while cold. */
	private final Set<Long> _switchFailed = ConcurrentHashMap.newKeySet();

	/** Bots whose character and row disagree on the class (logged once until they agree again). */
	private final Set<Long> _classMismatchLogged = ConcurrentHashMap.newKeySet();

	/** @return whether the character switched to the row's class with the row's level, skills and gear (false on a failure or an exception) */
	private static boolean switchLive(PhantomManager phantoms, Player player, ColdBot bot, ColdLife.Context life)
	{
		final List<Integer> wear = (life.gear() != null) && (bot.getGear() != null) ? LivingGear.items(LivingGear.decode(bot.getGear())) : null;
		try
		{
			return phantoms.livingSwitchClass(player, bot.getMainClass(), bot.getSubClass(), bot.isOnSub(), bot.getLevel(), bot.getExpIntoLevel(), bot.getSp(), (life.skills() != null) ? SkillPlanner.decode(bot.getSkills()) : null, wear, bot.getEnchants());
		}
		catch (Exception e)
		{
			LOGGER.log(java.util.logging.Level.WARNING, "LivingPopulation: class switch of " + bot.getName() + " failed", e);
			return false;
		}
	}

	/** The progress a cooled bot carries back to its row, in plain words for its decision log. */
	static String carried(ColdBot bot)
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
