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
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.actor.Attackable;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.npc.AggroInfo;
import org.l2jmobius.gameserver.model.actor.instance.Monster;

/**
 * Hot raid parties (HotRaids in module.ini, experimental, off by default). A raid party the {@link RaidDirector} sends after a world raid boss is
 * fought live instead of on paper: when the party reaches the boss its members go hot at a staging point near it (wherever the players are), form
 * one game party under its tank, rest and buff there, then the leader pulls and the party AI of a party of living bots (the one a player's
 * recruits use: heals, buffs, tank hold, raid gates, kill order) fights the real boss. The boss's own drops, experience and raid points are the
 * real ones. A run ends WON (the boss died with the party on it), LOST (most of the party died, the fight stalled or ran out of time) or GONE (the
 * party could not form, or someone else had the boss first); the director then sends the members home by Scroll of Escape and the bodies cool
 * as usual once no player is near.
 * <p>
 * The idea follows L2Solo's (pmbstyle/L2Solo, Apache 2.0, ideas only): its raid parties are planned in the background but always fight the real
 * boss with real characters, whoever is watching, with a stall timer and a wipe rule as the only ways out of a fight.
 * <p>
 * Threads: {@link #begin} and {@link #end} run on the resolver thread (the director's), {@link #tick} too; each run's stage work is dispatched to a
 * game thread, one task per run at a time.
 * <p>
 * shortcut: a run is not saved; a restart puts its bots back to hunting as a cold raid's are. Only world raid bosses (no grand boss lairs, no
 * quest bosses), one party of at most 9, at sim speed 1x.
 */
public final class HotRaidParties
{
	private static final Logger LOGGER = Logger.getLogger(HotRaidParties.class.getName());

	/** How a run ended. */
	public enum Outcome
	{
		RUNNING,
		WON,
		LOST,
		GONE
	}

	enum Stage
	{
		GOING_HOT,
		FORMING,
		PREPARING,
		CLEARING,
		PULLING,
		FIGHTING,
		LOOTING,
		DONE
	}

	/** Leader phases, as {@code PhantomData.livingRaidPhase} holds them. */
	public static final int PHASE_NONE = 0;
	public static final int PHASE_HOLD = 1;
	public static final int PHASE_FIGHT = 2;
	/** The leader fights the monster its oid names (an aggressive monster near the boss), and holds when it is dead (FPC-794). */
	public static final int PHASE_CLEAR = 3;
	/** The leader drags the boss to the party's quiet spot (FPC-803). */
	public static final int PHASE_PULL = 4;

	/** How long a cold member gets to appear live before the director is asked to replace it (real time, FPC-858). */
	static final long GOING_HOT_MS = 60_000L;
	/** FPC-858: how long the party waits for a member still in its own fight, or dead and standing up in town, before it is replaced. */
	static final long MEMBER_WAIT_MS = 3L * 60_000L;
	/** FPC-858: the longest the whole gathering may take (waits and replacements) before the raid is called off. */
	static final long GATHER_MAX_MS = 6L * 60_000L;
	/** FPC-858: the fewest members a live raid goes with once damage dealers that could not be replaced are dropped. */
	static final int LIVE_MIN_MEMBERS = 6;
	/** How long forming the game party may take (members walking in to the leader) before it goes on with those in it. */
	static final long FORMING_MS = 30_000L;
	/** The least and the most time spent getting ready at the staging point (buffs, then HP and MP up). */
	static final long PREPARE_MIN_MS = 20_000L;
	static final long PREPARE_MAX_MS = 150_000L;
	/** Ready to pull once every living member has this much HP and MP (percent). */
	public static final double READY_HP = 90.0;
	public static final double READY_MP = 75.0;
	/** A fight with no boss HP going down for this long is given up. */
	static final long STALL_MS = 4L * 60_000L;
	/** How long the winners stay at the boss to pick up the drops. */
	static final long LOOT_MS = 40_000L;
	/** The boss HP percent drop that counts as progress. */
	static final double PROGRESS_STEP = 0.5;
	/** How far from the boss the party stands to get ready. */
	static final int STAGE_DISTANCE = 1100;
	/** The longest the party spends clearing aggressive monsters near the boss before it pulls anyway (FPC-794). */
	static final long CLEAR_MAX_MS = 4L * 60_000L;
	/** After clearing (or getting ready), the longest the party may take to rest up to the ready line before the raid is called off (FPC-803, 8 min since FPC-838). */
	static final long READY_MAX_MS = 8L * 60_000L;
	/** The raid is called off sooner when the members under the ready line gain no HP or MP for this long (FPC-838). */
	static final long READY_STALL_MS = 60_000L;
	/** With no quiet spot to pull the boss to, the party clears around the boss only when it has at most this many aggressive monsters (FPC-803). */
	static final int CLEAR_MAX_GROUP = 3;
	/** How far from the boss a quiet spot to pull it to may be (FPC-803). */
	static final int[] PULL_SPOT_RADII =
	{
		1400,
		1800,
		2300
	};
	/** The leader's drag ends (the fight starts) once the boss is this close to the quiet spot. */
	static final int PULL_ARRIVE = 700;
	/** The longest a drag may take before it is given up. */
	static final long PULL_MAX_MS = 75_000L;
	/** FPC-825: the drag is called off when the leader drops under this HP with no healer in reach of it. */
	static final double PULL_LEADER_LOW = 40.0;
	/** FPC-827: how long the opening of a live fight is written to the log, from its first hit. */
	static final long TRACE_MS = 30_000L;
	/** FPC-865: after the opening window, a trace snapshot this often until the fight ends. */
	static final long TRACE_SNAPSHOT_MS = 60_000L;
	/** An aggressive monster counts as near the fight when the boss, the staging point or the walk between them is within its aggro range plus this. */
	static final int CLEAR_MARGIN = 300;
	/** Monsters further than this from the boss are never cleared. */
	static final int CLEAR_RANGE = 2200;
	/** A monster of the boss's own clan this close to the boss is left alone: its clan call would bring the boss early. */
	static final int CLEAR_CLAN_RANGE = 700;

	/** What the runs need from the handoff. */
	interface Host
	{
		/** @return the live character of a hot bot, or null while it is not (yet) in the world */
		Player hotPlayer(long botId);

		/** Runs the work on a game thread. */
		void dispatch(Runnable work);

		/** @return how long a Scroll of Escape takes to cast */
		int escapeCastMs();

		/**
		 * FPC-858: a member that died while the raid gathers stands up in town at once and does a short town stop (potions, a Scroll: Recovery
		 * for its death penalty) before it is brought to the staging point. Game thread.
		 * @return whether it stood up
		 */
		default boolean reviveForRaid(long botId)
		{
			return false;
		}

		/** FPC-858: @return why a member that came is short of supplies for a raid (no shots, a heavy death penalty), or null when it is fit */
		default String shortOfSupplies(long botId, Player player)
		{
			return null;
		}

		/** @return the bot's name, for the log */
		default String nameOf(long botId)
		{
			return String.valueOf(botId);
		}
	}

	/** One live raid. */
	static final class Run
	{
		final int _bossId;
		final String _bossName;
		final Attackable _boss;
		final long _leaderId;
		final List<Long> _memberIds; // FPC-858: the director may replace or drop a member while the party gathers
		final Map<Long, Long> _asked = new ConcurrentHashMap<>(); // FPC-858: when each member was called (begin, or its replacement)
		final Map<Long, String> _missing = new ConcurrentHashMap<>(); // FPC-858: members the director must replace, keep or drop, with why
		final Set<Long> _checked = ConcurrentHashMap.newKeySet(); // FPC-858: members whose supplies were checked on arrival
		final Set<Long> _revived = ConcurrentHashMap.newKeySet(); // FPC-858: members stood up in town for the raid
		volatile String _fatal; // FPC-858: why the raid cannot go on (a tank or healer could not be replaced), or null
		final Point _stage;
		final boolean _pullSpot; // FPC-803: _stage is a quiet spot the leader drags the boss to; no clearing
		final long _maxMs;
		final AtomicBoolean _busy = new AtomicBoolean();
		volatile Stage _stageNow = Stage.GOING_HOT;
		volatile Outcome _outcome = Outcome.RUNNING;
		volatile String _why = "";
		volatile long _stageAt;
		volatile long _pullAt;
		volatile long _progressAt;
		volatile double _bestHp = 100.0;
		volatile boolean _engaged;
		final Map<Integer, Long> _partyDamage = new ConcurrentHashMap<>(); // the most each member (or its summon) dealt the boss, by attacker (FPC-807)
		final Map<Integer, Long> _otherDamage = new ConcurrentHashMap<>(); // the same for players and summons outside the party
		volatile int _clearOid; // the monster the party is clearing now (FPC-794)
		volatile int _cleared; // aggressive monsters cleared near the boss
		volatile long _clearDoneAt; // when the last one died (0: none yet)
		volatile String _prepNote = "";
		volatile double _readyShort; // FPC-838: the party's lowest shortfall to the ready line so far, in percent points
		volatile long _readyGainAt; // FPC-838: when that shortfall last went down (0: not measured yet)
		volatile Player _leader;
		volatile org.l2jmobius.gameserver.model.groups.Party _party; // FPC-818: the party formed for the run
		final List<Player> _players = new ArrayList<>();
		final Set<Integer> _joined = ConcurrentHashMap.newKeySet(); // members the party AI drives (object ids)
		final Set<Long> _wasHot; // FPC-817: members already live when the raid began (they get no free rest, they finish a fight first)
		final Set<Long> _idled = ConcurrentHashMap.newKeySet(); // FPC-817: members stopped and held for the raid
		final Map<Integer, Long> _idOf = new ConcurrentHashMap<>(); // object id to bot id of the members that came
		final Set<Integer> _lost = ConcurrentHashMap.newKeySet(); // FPC-813: members the party AI let go of (cooled, out of reach): out of the fight
		volatile Set<Long> _fought; // FPC-813: the bots that were in the party when the fight began, frozen for the result
		volatile int _resets; // FPC-815: times the boss reset (hate list emptied) during the fight
		volatile int _killX, _killY; // where the boss died, for the drop count (FPC-820)
		volatile long _traceFrom; // FPC-827: the first hit of the opening (0: none yet), the trace runs TRACE_MS from it
		volatile boolean _traced; // its listeners are on the party and the boss
		volatile long _snapAt; // FPC-865: the last trace snapshot after the opening window (one a minute for the whole fight)
		volatile double _minionTank; // FPC-865: the spawned minions' HP a second on the leader, from the live check's minion part
		final boolean _healerPlanned; // FPC-834: the plan had a healer; no pull without one alive and able to heal
		volatile long _engagedAt; // FPC-832: when the boss first turned on the party during the drag (0: not yet)
		volatile long _offTankSince; // FPC-832: since when the boss has been on a member other than the leader during the drag (0: it is not)

		Run(int bossId, String bossName, Attackable boss, long leaderId, List<Long> memberIds, Point stage, boolean pullSpot, Set<Long> wasHot, boolean healerPlanned, long maxMs, long wall)
		{
			_healerPlanned = healerPlanned;
			_wasHot = ConcurrentHashMap.newKeySet();
			_wasHot.addAll(wasHot);
			_pullSpot = pullSpot;
			_bossId = bossId;
			_bossName = bossName;
			_boss = boss;
			_leaderId = leaderId;
			_memberIds = new java.util.concurrent.CopyOnWriteArrayList<>(memberIds);
			for (long id : memberIds)
			{
				_asked.put(id, wall);
			}
			_stage = stage;
			_maxMs = maxMs;
			_stageAt = wall;
		}
	}

	private final Host _host;
	private final Map<Integer, Run> _runs = new ConcurrentHashMap<>();
	private final Set<Long> _raiding = ConcurrentHashMap.newKeySet();
	private volatile int _areaLevelGap = 5;
	private volatile boolean _on;
	private volatile long _maxMs = 20L * 60_000L;
	private volatile int _maxRuns = 1;

	HotRaidParties(Host host)
	{
		_host = host;
	}

	/**
	 * @param on module.ini HotRaids
	 * @param maxMinutes HotRaidMaxMinutes: the longest a live fight may last before it is given up
	 * @param maxRuns HotRaidMaxParties: how many live raids may run at once
	 * @param areaLevelGap HotRaidAreaLevelGap (FPC-795)
	 */
	void configure(boolean on, int maxMinutes, int maxRuns, int areaLevelGap)
	{
		_on = on;
		_areaLevelGap = Math.max(0, areaLevelGap);
		_maxMs = Math.max(1, maxMinutes) * 60_000L;
		_maxRuns = Math.max(1, maxRuns);
	}

	boolean on()
	{
		return _on;
	}

	/** @return HotRaidAreaLevelGap: the most levels an aggressive monster around the boss may stand above the party's average (0 = no check) */
	int areaLevelGap()
	{
		return _areaLevelGap;
	}

	/** @return whether another live raid may start now */
	boolean hasRoom()
	{
		return _on && (_runs.size() < _maxRuns);
	}

	/** @return whether the bot is in a live raid (held live, left alone by the life step and the cooling) */
	boolean raiding(long botId)
	{
		return _raiding.contains(botId);
	}

	/**
	 * Registers a live raid. The caller has already put each member's row at the staging point and sent the cold ones live.
	 * @return false when a raid for this boss already runs
	 */
	boolean begin(int bossId, String bossName, Attackable boss, long leaderId, List<Long> memberIds, Point stage, boolean pullSpot, Set<Long> wasHot, boolean healerPlanned)
	{
		final Run run = new Run(bossId, bossName, boss, leaderId, memberIds, stage, pullSpot, wasHot, healerPlanned, _maxMs, System.currentTimeMillis());
		if (_runs.putIfAbsent(bossId, run) != null)
		{
			return false;
		}
		_raiding.addAll(memberIds);
		LOGGER.info("LivingPopulation: hot raid on " + bossName + " (" + bossId + "): " + memberIds.size() + " bots go live at " + stage.x() + "," + stage.y() + "," + stage.z() + (pullSpot ? ", a quiet spot the boss is pulled to" : "") + ".");
		return true;
	}

	/** @return how the boss's live raid stands: null when none runs, RUNNING while it is under way */
	Outcome result(int bossId)
	{
		final Run run = _runs.get(bossId);
		return (run == null) ? null : ((run._stageNow == Stage.DONE) ? run._outcome : Outcome.RUNNING);
	}

	/** FPC-858: how a missing member's reason starts when it never came (not live, still dead or still fighting), unlike one that came short of supplies. */
	static final String ABSENT = "it ";

	/** FPC-858: marks a member for the director (replace, keep or drop) and says so once in the log. */
	private void miss(Run run, long id, String why)
	{
		if (run._missing.putIfAbsent(id, why) == null)
		{
			LOGGER.info("LivingPopulation: hot raid on " + run._bossName + ": " + _host.nameOf(id) + " is missing (" + why + "); the director looks for a bot of its seat to take its place.");
		}
	}

	/** FPC-858: @return the members the director must answer for (bot id to why), empty when none or no run gathers for the boss */
	Map<Long, String> missing(int bossId)
	{
		final Run run = _runs.get(bossId);
		return ((run == null) || (run._stageNow != Stage.GOING_HOT)) ? Map.of() : Map.copyOf(run._missing);
	}

	/** FPC-858: @return where the boss's raid gathers, or null when none runs */
	Point stageOf(int bossId)
	{
		final Run run = _runs.get(bossId);
		return (run == null) ? null : run._stage;
	}

	/**
	 * FPC-858: the director put another bot in a missing member's place. The old one is let go (it hunts on), the new one is called now.
	 * @param wasHot whether the new one is already live (it finishes its fight first and gets no free rest)
	 */
	void replace(int bossId, long oldId, long newId, boolean wasHot, long wall)
	{
		final Run run = _runs.get(bossId);
		if (run == null)
		{
			return;
		}
		final int at = run._memberIds.indexOf(oldId);
		if (at < 0)
		{
			return;
		}
		run._memberIds.set(at, newId);
		_raiding.add(newId);
		_raiding.remove(oldId);
		run._asked.put(newId, wall);
		if (wasHot)
		{
			run._wasHot.add(newId);
		}
		run._missing.remove(oldId);
		letGo(run, oldId);
		LOGGER.info("LivingPopulation: hot raid on " + run._bossName + ": " + _host.nameOf(newId) + " takes the place of " + _host.nameOf(oldId) + ".");
	}

	/**
	 * FPC-858: the director found no bot to take a missing member's place.
	 * @param keep it goes as it is (it came, only short of supplies)
	 * @param fatal why the raid cannot go on without it (a tank or healer), or null to drop it and go on with the others
	 */
	void unreplaced(int bossId, long oldId, boolean keep, String fatal)
	{
		final Run run = _runs.get(bossId);
		if ((run == null) || !run._missing.containsKey(oldId))
		{
			return;
		}
		if (keep)
		{
			run._missing.remove(oldId);
			LOGGER.info("LivingPopulation: hot raid on " + run._bossName + ": no bot to take the place of " + _host.nameOf(oldId) + ", it goes as it is.");
			return;
		}
		if (fatal != null)
		{
			run._fatal = fatal;
			return;
		}
		run._memberIds.remove(oldId);
		_raiding.remove(oldId);
		run._missing.remove(oldId);
		letGo(run, oldId);
		LOGGER.info("LivingPopulation: hot raid on " + run._bossName + ": no bot to take the place of " + _host.nameOf(oldId) + ", the party goes on without it (" + run._memberIds.size() + " members).");
	}

	/** FPC-858: a member out of the raid before it formed hunts on: no longer held idle by the raid. */
	private void letGo(Run run, long id)
	{
		final boolean idled = run._idled.remove(id);
		_host.dispatch(() ->
		{
			final Player player = _host.hotPlayer(id);
			if (idled && (player != null) && !player.isDead())
			{
				PhantomManager.getInstance().setLivingIdle(player, false);
			}
		});
	}

	/**
	 * FPC-813: the bots that really fought: the members in the party when the fight began, without the ones that never came, never joined or were let
	 * go before it. Kill credit, side quests and the kill shout go to these only.
	 * @return their ids, or null when no run is known (the caller then credits the whole plan)
	 */
	Set<Long> fought(int bossId)
	{
		final Run run = _runs.get(bossId);
		if (run == null)
		{
			return null;
		}
		final Set<Long> fought = run._fought;
		return (fought == null) ? Set.of() : fought;
	}

	/** @return the reason the run ended, for the decision log */
	String why(int bossId)
	{
		final Run run = _runs.get(bossId);
		return (run == null) ? "" : run._why;
	}

	/** Ends a run whose result the director has taken: the party breaks up and the living members cast a Scroll of Escape (game thread). */
	void end(int bossId)
	{
		final Run run = _runs.remove(bossId);
		if (run == null)
		{
			return;
		}
		_host.dispatch(() ->
		{
			try
			{
				release(run);
			}
			finally
			{
				_raiding.removeAll(run._memberIds); // last: until now the life step leaves them alone
			}
		});
	}

	/** Drops every run (stop or shutdown); the rows recover to hunting at the next start as cold raids do. */
	void clear()
	{
		for (Run run : _runs.values())
		{
			stopTrace(run); // FPC-837: no listener keeps a stopped run alive on the boss
		}
		_runs.clear();
		_raiding.clear();
	}

	/** @return the live raids, for the status line */
	Collection<String> describe()
	{
		final List<String> out = new ArrayList<>();
		for (Run run : _runs.values())
		{
			out.add(run._bossName + ": " + run._stageNow + " (" + run._memberIds.size() + " bots" + (run._stageNow == Stage.DONE ? ", " + run._outcome : "") + ")");
		}
		return out;
	}

	/** One pass: each run's stage work goes to a game thread (resolver thread). */
	void tick()
	{
		for (Run run : _runs.values())
		{
			if ((run._stageNow == Stage.DONE) || !run._busy.compareAndSet(false, true))
			{
				continue;
			}
			_host.dispatch(() ->
			{
				try
				{
					advance(run, System.currentTimeMillis());
				}
				catch (Exception e)
				{
					LOGGER.warning("LivingPopulation: hot raid on " + run._bossName + " failed: " + e);
					finish(run, Outcome.LOST, "an error in the live raid: " + e.getMessage());
				}
				finally
				{
					run._busy.set(false);
				}
			});
		}
	}

	/** One step of a run. Game thread. */
	private void advance(Run run, long wall)
	{
		switch (run._stageNow)
		{
			case GOING_HOT:
			{
				// FPC-817: a member that was already live is stopped here on the game thread, and only once it is out of its fight (it was idled
				// mid-attack before). FPC-858: the party waits for it (and for a dead one, who stands up in town and shops first) up to
				// MEMBER_WAIT_MS; one that never appears, stays away too long or comes short of supplies is handed to the director, which
				// replaces it with a free bot of the same seat, keeps it as it is, drops it, or calls the raid off (a tank or healer it cannot replace).
				final PhantomManager gather = PhantomManager.getInstance();
				final List<Player> live = new ArrayList<>();
				boolean waiting = false;
				for (long id : run._memberIds)
				{
					if (run._missing.containsKey(id))
					{
						waiting = true; // the director has not answered for it yet
						continue;
					}
					final long asked = run._asked.getOrDefault(id, run._stageAt);
					final Player player = _host.hotPlayer(id);
					if (player == null)
					{
						if ((wall - asked) >= GOING_HOT_MS)
						{
							miss(run, id, ABSENT + "did not appear live in " + (GOING_HOT_MS / 1000L) + " s");
						}
						waiting = true;
						continue;
					}
					if (player.isDead())
					{
						if ((wall - asked) >= MEMBER_WAIT_MS)
						{
							miss(run, id, ABSENT + "was still dead after " + (MEMBER_WAIT_MS / 60_000L) + " minutes");
						}
						else if (!run._revived.contains(id) && _host.reviveForRaid(id))
						{
							run._revived.add(id);
							run._idled.remove(id);
							run._checked.remove(id); // its supplies are looked at again once it stands at the staging point
							LOGGER.info("LivingPopulation: hot raid on " + run._bossName + ": " + player.getName() + " died before the raid, stands up in town, shops and comes back.");
						}
						waiting = true;
						continue;
					}
					if (!run._idled.contains(id))
					{
						if (run._wasHot.contains(id) && gather.isLivingEngaged(player))
						{
							if ((wall - asked) >= MEMBER_WAIT_MS)
							{
								miss(run, id, ABSENT + "was still in a fight after " + (MEMBER_WAIT_MS / 60_000L) + " minutes");
							}
							waiting = true;
							continue;
						}
						gather.setLivingIdle(player, true);
						run._idled.add(id);
					}
					if (run._checked.add(id))
					{
						final String shortOf = _host.shortOfSupplies(id, player);
						if (shortOf != null)
						{
							miss(run, id, shortOf);
							waiting = true;
							continue;
						}
					}
					run._idOf.put(player.getObjectId(), id);
					live.add(player);
				}
				if (run._fatal != null)
				{
					finish(run, Outcome.GONE, run._fatal);
					return;
				}
				if (run._memberIds.size() < LIVE_MIN_MEMBERS)
				{
					finish(run, Outcome.GONE, "only " + run._memberIds.size() + " members left once the missing ones were dropped (" + LIVE_MIN_MEMBERS + " needed)");
					return;
				}
				if (waiting && ((wall - run._stageAt) < GATHER_MAX_MS))
				{
					return;
				}
				if (waiting)
				{
					finish(run, Outcome.GONE, "the party was still not together after " + (GATHER_MAX_MS / 60_000L) + " minutes");
					return;
				}
				if (!bossFree(run))
				{
					finish(run, Outcome.GONE, "the boss was dead, gone or fought by someone else when the party arrived");
					return;
				}
				// The leader: the sturdiest tank class that came (most max HP), else the planned tank, else the sturdiest member.
				Player leader = null;
				for (Player player : live)
				{
					if ((PhantomManager.roleForClass(player.getPlayerClass()) == PhantomManager.PartyRole.TANK) && ((leader == null) || (player.getMaxHp() > leader.getMaxHp())))
					{
						leader = player;
					}
				}
				if (leader == null)
				{
					// FPC-833: the planned tank only when it came: one still in its own fight was left out above and must not be made the leader.
					final Player planned = _host.hotPlayer(run._leaderId);
					leader = live.contains(planned) ? planned : null;
				}
				if ((leader == null) || leader.isDead())
				{
					leader = live.get(0);
					for (Player player : live)
					{
						if (player.getMaxHp() > leader.getMaxHp())
						{
							leader = player;
						}
					}
				}
				// The paper plan gave the party its rest before the fight time (Host.prepMs): it arrives rested, not with the HP and MP it hunted with.
				for (Player player : live)
				{
					// FPC-817: only the members that came from the paper world: it gave them their rest (Host.prepMs). One that was hunting live comes
					// with what it has and rests at the staging point like a player.
					if (!player.isInCombat() && !run._wasHot.contains(run._idOf.get(player.getObjectId())))
					{
						player.setCurrentHpMp(player.getMaxHp(), player.getMaxMp());
						player.setCurrentCp(player.getMaxCp());
					}
				}
				final List<Player> ordered = new ArrayList<>();
				ordered.add(leader);
				for (Player player : live)
				{
					if (player != leader)
					{
						ordered.add(player);
					}
				}
				final PhantomManager phantoms = PhantomManager.getInstance();
				for (Player player : ordered)
				{
					// FPC-817: everyone is brought to the staging point (it used to be only those over 1500 away, and the first quiet spot is 1400 from the
					// boss, so a leader standing at the boss stayed there).
					if (!atStage(run, player))
					{
						phantoms.livingTeleport(player, run._stage.x() + org.l2jmobius.commons.util.Rnd.get(-120, 120), run._stage.y() + org.l2jmobius.commons.util.Rnd.get(-120, 120), run._stage.z()); // a member that was already live elsewhere
					}
				}
				run._leader = leader;
				run._players.clear();
				run._players.addAll(ordered);
				phantoms.livingFormParty(ordered);
				run._party = leader.getParty();
				phantoms.setLivingIdle(leader, false); // the leader's hunter ticks run again, held by its raid mode; the members stay idle until the party AI takes them
				phantoms.livingRaidLead(leader, run._boss.getObjectId(), PHASE_HOLD);
				nextStage(run, Stage.FORMING, wall);
				return;
			}
			case FORMING:
			{
				final PhantomManager phantoms = PhantomManager.getInstance();
				final Player leader = run._leader;
				if ((leader == null) || leader.isDead() || (leader.getParty() == null))
				{
					finish(run, Outcome.GONE, "the party leader was gone before the party formed");
					return;
				}
				for (Player player : run._players)
				{
					if ((player == leader) || player.isDead() || (player.getParty() != leader.getParty()) || run._joined.contains(player.getObjectId()))
					{
						continue;
					}
					// Out of idle and into the party AI in one step, so its own hunt never runs (it could pull the boss early).
					phantoms.setLivingIdle(player, false);
					final int oid = player.getObjectId();
					if (phantoms.livingPartyAi(player, () ->
					{
						run._lost.add(oid); // FPC-813: let go by the party AI (cooled, out of reach): out of the fight, not counted as a raider
					}))
					{
						run._joined.add(player.getObjectId());
					}
					else
					{
						phantoms.setLivingIdle(player, true);
					}
				}
				final int joined = run._joined.size();
				if ((joined < (run._players.size() - 1)) && ((wall - run._stageAt) < FORMING_MS))
				{
					return;
				}
				if (joined == 0)
				{
					finish(run, Outcome.GONE, "no member joined the leader's party");
					return;
				}
				// FPC-813: a member that did not join (or did not reach the staging point) is out of the raid: it leaves the party and goes home,
				// and neither readiness nor the death count nor the kill credit counts it any more.
				boolean healerPlanned = false;
				boolean healerIn = false;
				final List<Player> out = new ArrayList<>();
				for (Player player : run._players)
				{
					final boolean healer = PhantomManager.roleForClass(player.getPlayerClass()) == PhantomManager.PartyRole.HEALER;
					healerPlanned |= healer;
					if ((player == leader) || (run._joined.contains(player.getObjectId()) && !player.isDead() && atStage(run, player)))
					{
						healerIn |= healer;
						continue;
					}
					out.add(player);
				}
				for (Player player : out)
				{
					run._players.remove(player);
					run._joined.remove(player.getObjectId());
					phantoms.livingLeaveParty(player);
					if (!player.isDead())
					{
						phantoms.setLivingIdle(player, true);
						phantoms.livingCastEscape(player, _host.escapeCastMs());
					}
				}
				if (run._players.size() < run._memberIds.size()) // FPC-849: every planned member (it allowed two thirds)
				{
					finish(run, Outcome.GONE, "only " + run._players.size() + " of " + run._memberIds.size() + " members formed the party at the staging point");
					return;
				}
				if ((healerPlanned || run._healerPlanned) && !healerIn)
				{
					finish(run, Outcome.GONE, "the party's healer did not join");
					return;
				}
				final String unfit = liveCheck(run, leader);
				if (unfit != null)
				{
					finish(run, Outcome.GONE, unfit);
					return;
				}
				final int buffers = phantoms.livingRaidRebuff(leader); // every member casts its full kit on the party before the pull
				LOGGER.info("LivingPopulation: hot raid on " + run._bossName + ": party of " + run._players.size() + " under " + leader.getName() + " formed, " + buffers + " members buff the party, then it gets ready.");
				nextStage(run, Stage.PREPARING, wall);
				return;
			}
			case PREPARING:
			{
				if (playerJoined(run))
				{
					return;
				}
				if (!bossFree(run))
				{
					finish(run, Outcome.GONE, "someone else took the boss while the party got ready");
					return;
				}
				final long waited = wall - run._stageAt;
				final PhantomManager phantoms = PhantomManager.getInstance();
				final boolean buffing = (run._leader != null) && phantoms.livingRaidBuffing(run._leader);
				if ((waited < PREPARE_MIN_MS) || ((waited < PREPARE_MAX_MS) && (buffing || !ready(run))))
				{
					if (!buffing && (run._leader != null))
					{
						phantoms.livingRaidTopUp(run._leader, READY_HP, READY_MP, true); // FPC-838: the members under the line sit down
					}
					return;
				}
				final Player leader = run._leader;
				if ((leader == null) || leader.isDead())
				{
					finish(run, Outcome.GONE, "the party leader died before the pull");
					return;
				}
				run._prepNote = (buffing ? ", buffs not all cast" : "") + (ready(run) ? "" : ", not everyone rested");
				if (!run._pullSpot)
				{
					phantoms.livingRaidTopUp(leader, 0, 0, false); // the party clears around the boss on its feet, then rests again
				}
				nextStage(run, Stage.CLEARING, wall);
				return;
			}
			case CLEARING:
			{
				// FPC-794: the aggressive monsters around the boss are killed first, one at a time under the leader, so they do not join the boss fight
				// (Tiger Hornet 2026-12-22: level 40 Hatu Windsus around a level 26 boss killed half the party). Then the party rests back up and pulls.
				if (playerJoined(run))
				{
					return;
				}
				if (!bossFree(run))
				{
					finish(run, Outcome.GONE, "someone else took the boss while the party cleared around it");
					return;
				}
				final Player leader = run._leader;
				if ((leader == null) || leader.isDead())
				{
					finish(run, Outcome.GONE, "the party leader died before the pull");
					return;
				}
				final PhantomManager phantoms = PhantomManager.getInstance();
				final long clearing = wall - run._stageAt;
				// FPC-803: a member a monster jumps calls the leader onto it, so the party clears as one instead of each fighting what hit it.
				final Attackable jumped = run._pullSpot ? null : jumpedMember(run, leader);
				if ((jumped != null) && (jumped.getObjectId() != run._clearOid) && (clearing < CLEAR_MAX_MS))
				{
					run._clearOid = jumped.getObjectId();
					phantoms.livingRaidLead(leader, jumped.getObjectId(), PHASE_CLEAR);
					return;
				}
				if (run._clearOid != 0)
				{
					final org.l2jmobius.gameserver.model.WorldObject found = org.l2jmobius.gameserver.model.World.getInstance().findObject(run._clearOid);
					if ((found instanceof Attackable mob) && !mob.isDead() && (clearing < CLEAR_MAX_MS))
					{
						return; // still on it
					}
					if ((found == null) || ((found instanceof Attackable mob) && mob.isDead()))
					{
						run._cleared++;
					}
					run._clearOid = 0;
					run._clearDoneAt = wall;
					phantoms.livingRaidLead(leader, run._boss.getObjectId(), PHASE_HOLD);
				}
				// With a quiet spot to pull the boss to there is nothing to clear: the boss comes to the party (FPC-803).
				final Attackable next = (!run._pullSpot && (clearing < CLEAR_MAX_MS)) ? nearThreat(run, leader) : null;
				if (next != null)
				{
					run._clearOid = next.getObjectId();
					phantoms.livingRaidLead(leader, next.getObjectId(), PHASE_CLEAR);
					return;
				}
				// FPC-803: no pull with the plan already broken (Wizard of Storm Teruk 2026-12-22: two of six died to the Plains monsters before the
				// pull, clearing ran out of time with more still coming, the four left were dead 30 s after it). It is called off instead: no loss.
				if (!run._pullSpot && (clearing >= CLEAR_MAX_MS) && (nearThreat(run, leader) != null))
				{
					phantoms.livingRaidLead(leader, run._boss.getObjectId(), PHASE_HOLD);
					finish(run, Outcome.GONE, "aggressive monsters around the boss kept coming for " + (CLEAR_MAX_MS / 60_000) + " minutes, no pull");
					return;
				}
				int alive = 0;
				for (Player player : run._players)
				{
					if (!player.isDead())
					{
						alive++;
					}
				}
				if (alive < run._memberIds.size()) // FPC-849: no pull with a planned member dead (Teruk pulled with 4 of 6, all dead in 30 s)
				{
					phantoms.livingRaidLead(leader, run._boss.getObjectId(), PHASE_HOLD);
					finish(run, Outcome.GONE, "only " + alive + " of " + run._memberIds.size() + " members alive before the pull");
					return;
				}
				// FPC-803: the pull waits until every member is rested to the ready line and the buffs are cast (it pulled after a 45 s rest with a
				// member at 5% MP). FPC-838: the members under the line sit down for it, and the party waits as long as they are still gaining, up
				// to READY_MAX_MS (a flat 3 minutes called Lizardmen Leader Hellion off 2026-12-22 with nobody resting). It is called off sooner
				// when nobody short gains for READY_STALL_MS (something keeps hitting them), and the log names who was short and by how much.
				final long restSince = Math.max(run._clearDoneAt, run._stageAt);
				final boolean buffing = phantoms.livingRaidBuffing(leader);
				if (!ready(run) || buffing)
				{
					if (!buffing)
					{
						phantoms.livingRaidTopUp(leader, READY_HP, READY_MP, true);
					}
					final double shortfall = shortfall(run);
					if ((run._readyGainAt < restSince) || (shortfall < (run._readyShort - 0.5)))
					{
						run._readyShort = shortfall;
						run._readyGainAt = wall;
					}
					final boolean stalled = (shortfall > 0) && ((wall - run._readyGainAt) >= READY_STALL_MS);
					if (!stalled && ((wall - restSince) < READY_MAX_MS))
					{
						return;
					}
					final String why = stalled ? "the members under " + Math.round(READY_HP) + "% HP and " + Math.round(READY_MP) + "% MP stopped regaining for " + (READY_STALL_MS / 1000) + " s" : "the party could not rest up to " + Math.round(READY_HP) + "% HP and " + Math.round(READY_MP) + "% MP in " + (READY_MAX_MS / 60_000) + " minutes";
					final String shortNow = shortLine(run);
					finish(run, Outcome.GONE, why + (shortNow.isEmpty() ? "" : " (short: " + shortNow + ")") + (buffing ? ", buffs not all cast" : "") + ", no pull");
					return;
				}
				phantoms.livingRaidTopUp(leader, 0, 0, false); // ready: everyone stands for the pull
				// FPC-834: the plan's healer must still be alive and able to heal at the pull (one that died clearing or was let go of used to go
				// unnoticed: readiness skips the dead).
				if (run._healerPlanned && (phantoms.livingRaidHealers(leader, 0) == 0))
				{
					phantoms.livingRaidLead(leader, run._boss.getObjectId(), PHASE_HOLD);
					finish(run, Outcome.GONE, "no healer alive and able to heal before the pull");
					return;
				}
				if (run._pullSpot)
				{
					// FPC-803: the leader drags the boss to the quiet spot; the members hold there until it arrives.
					phantoms.livingRaidHold(leader, true);
					phantoms.livingRaidPullTo(leader, run._stage.x(), run._stage.y(), run._stage.z());
					phantoms.livingRaidLead(leader, run._boss.getObjectId(), PHASE_PULL);
					LOGGER.info("LivingPopulation: hot raid on " + run._bossName + ": " + leader.getName() + " pulls the boss to the party's quiet spot. Party: " + partyLine(run) + ".");
					freezeFought(run);
					startTrace(run);
					run._pullAt = wall;
					nextStage(run, Stage.PULLING, wall);
					return;
				}
				final boolean tankPulls = phantoms.livingRaidPull(leader, run._boss);
				phantoms.livingRaidLead(leader, run._boss.getObjectId(), PHASE_FIGHT);
				freezeFought(run);
				startTrace(run);
				run._pullAt = wall;
				run._progressAt = wall;
				run._bestHp = hpPercent(run._boss);
				LOGGER.info("LivingPopulation: hot raid on " + run._bossName + ": pull (" + (tankPulls ? "the party's tank pulls" : leader.getName() + " pulls") + "), boss at " + Math.round(run._bestHp) + "% HP" + run._prepNote + ((run._cleared > 0) ? ", " + run._cleared + " aggressive monsters near the boss cleared first" : "") + ((next == null) && (clearing >= CLEAR_MAX_MS) ? ", clearing ran out of time" : "") + ". Party: " + partyLine(run) + ".");
				nextStage(run, Stage.FIGHTING, wall);
				return;
			}
			case PULLING:
			{
				final PhantomManager phantoms = PhantomManager.getInstance();
				final Player leader = run._leader;
				final Attackable boss = run._boss;
				readDamage(run, boss);
				traceSnapshot(run, wall);
				// FPC-816: a death during the drag is judged like one in the fight (it was "never fought" even when the party dealt all the damage).
				if (bossEnded(run, wall))
				{
					phantoms.livingRaidHold(leader, false);
					return;
				}
				if ((leader == null) || leader.isDead())
				{
					phantoms.livingRaidHold(leader, false);
					// FPC-836: after the party has hurt the boss this is a lost attempt, not a raid that never fought.
					finish(run, (sum(run._partyDamage) > 0L) ? Outcome.LOST : Outcome.GONE, "the party leader died pulling the boss");
					return;
				}
				if (playerJoined(run))
				{
					return;
				}
				// FPC-814: the boss is only the party's while nobody outside it holds its aggro. Someone else's boss is left to them, whether it is
				// far from the quiet spot, already at it, or the drag ran out of time (it used to start the fight on another player's boss).
				final Creature hated = boss.getMostHated();
				if ((hated != null) && !ours(run, hated))
				{
					phantoms.livingRaidHold(leader, false);
					phantoms.livingRaidLead(leader, boss.getObjectId(), PHASE_HOLD);
					finish(run, Outcome.GONE, "someone outside the party took the boss during the pull");
					return;
				}
				final org.l2jmobius.gameserver.model.WorldObject on = boss.getTarget();
				final boolean onLeader = (on == leader) || (hated == leader);
				final boolean onParty = (on instanceof Creature c) && ours(run, c) && (c != leader);
				if ((onLeader || onParty) && (run._engagedAt == 0L))
				{
					run._engagedAt = wall;
				}
				// FPC-831: heal reach is a healer that is alive, has a heal and the MP for it, within 900 of the leader and in sight. With the plan's healer
				// gone, or none in reach 8 s after the boss turned on the party, or the leader under 40% with none in reach, the pull is called off.
				final int healers = phantoms.livingRaidHealers(leader, 900);
				final boolean healed = !run._healerPlanned || (healers > 0);
				if (run._healerPlanned && (phantoms.livingRaidHealers(leader, 0) == 0))
				{
					callOffPull(run, leader, "no healer alive and able to heal on the drag");
					return;
				}
				if (!healed && (((run._engagedAt != 0L) && ((wall - run._engagedAt) > 8_000L)) || (leader.getCurrentHpPercent() < PULL_LEADER_LOW)))
				{
					callOffPull(run, leader, "no healer in reach of the leader on the drag (leader at " + Math.round(leader.getCurrentHpPercent()) + "% HP)");
					return;
				}
				// FPC-832: the boss on a member other than the leader is not a fight start: the leader taunts it back; if it cannot in 10 s, called off.
				if (onParty && !onLeader)
				{
					if (run._offTankSince == 0L)
					{
						run._offTankSince = wall;
					}
					if ((wall - run._offTankSince) > 10_000L)
					{
						callOffPull(run, leader, "the boss stayed on " + ((Creature) on).getName() + " instead of the leader for 10 s on the drag");
					}
					return;
				}
				run._offTankSince = 0L;
				final boolean arrived = Math.hypot(boss.getX() - run._stage.x(), boss.getY() - run._stage.y()) <= PULL_ARRIVE;
				final boolean late = (wall - run._stageAt) >= PULL_MAX_MS;
				final boolean hurt = onLeader && healed && (leader.getCurrentHpPercent() < 50.0); // fight where it stands rather than run on low
				if (!(onLeader && (arrived || late || hurt)))
				{
					if (late)
					{
						callOffPull(run, leader, (hated == null) ? "the boss would not follow the leader to the quiet spot" : "the drag ran out of time without the leader holding the boss");
					}
					return;
				}
				// FPC-832: the fight starts only with the boss on the leader (the tank) and heal reach.
				phantoms.livingRaidHold(leader, false);
				final boolean tankPulls = phantoms.livingRaidPull(leader, boss);
				phantoms.livingRaidLead(leader, boss.getObjectId(), PHASE_FIGHT);
				run._pullAt = wall;
				run._progressAt = wall;
				run._bestHp = hpPercent(boss);
				LOGGER.info("LivingPopulation: hot raid on " + run._bossName + ": the fight starts " + (arrived ? "at the quiet spot" : hurt ? "short of the quiet spot, the leader hurt" : "short of the quiet spot, the drag ran out of time") + ", boss on the leader, " + healers + " healers in reach" + (tankPulls ? ", the party's tank takes it" : "") + ", boss at " + Math.round(run._bestHp) + "% HP. Party: " + partyLine(run) + ".");
				nextStage(run, Stage.FIGHTING, wall);
				return;
			}
			case FIGHTING:
			{
				final Attackable boss = run._boss;
				readDamage(run, boss); // before the death check: a boss killed between two ticks still has its hate list until it decays
				traceSnapshot(run, wall);
				if (bossEnded(run, wall))
				{
					return;
				}
				if (playerJoined(run))
				{
					return;
				}
				final double hp = hpPercent(boss);
				if (hp < (run._bestHp - PROGRESS_STEP))
				{
					run._bestHp = hp;
					run._progressAt = wall;
					run._engaged = true;
				}
				final int dead = dead(run);
				if ((dead * 3) >= (run._players.size() * 2))
				{
					finish(run, Outcome.LOST, dead + " of " + run._players.size() + " members died (boss at " + Math.round(hp) + "% HP)");
					return;
				}
				if ((wall - run._progressAt) > STALL_MS)
				{
					finish(run, Outcome.LOST, "the fight stalled for " + (STALL_MS / 60_000L) + " minutes (boss at " + Math.round(hp) + "% HP)");
					return;
				}
				if ((wall - run._pullAt) > run._maxMs)
				{
					finish(run, Outcome.LOST, "the fight ran past " + (run._maxMs / 60_000L) + " minutes (boss at " + Math.round(hp) + "% HP)");
				}
				return;
			}
			case LOOTING:
			{
				if ((wall - run._stageAt) >= LOOT_MS)
				{
					finish(run, Outcome.WON, "killed the boss; " + dropsLeft(run));
				}
				return;
			}
			default:
			{
				return;
			}
		}
	}

	private static void nextStage(Run run, Stage stage, long wall)
	{
		run._stageNow = stage;
		run._stageAt = wall;
	}

	private static void finish(Run run, Outcome outcome, String why)
	{
		if (run._stageNow == Stage.DONE)
		{
			return;
		}
		run._why = why;
		run._outcome = outcome;
		run._stageNow = Stage.DONE;
		stopTrace(run);
		LOGGER.info("LivingPopulation: hot raid on " + run._bossName + " ended " + outcome + ": " + why + ".");
	}

	/** The party breaks up: the leader leaves raid mode, every member leaves the party, the living ones cast a Scroll of Escape. Game thread. */
	private void release(Run run)
	{
		final PhantomManager phantoms = PhantomManager.getInstance();
		final int castMs = _host.escapeCastMs();
		for (long id : run._memberIds)
		{
			final Player player = _host.hotPlayer(id);
			if ((player == null) || !run._idled.contains(id))
			{
				continue; // FPC-817: a live member still in its own fight never joined the raid: it hunts on
			}
			try
			{
				phantoms.livingRaidLead(player, 0, PHASE_NONE);
				org.l2jmobius.gameserver.managers.PhantomPartyManager.getInstance().leaveLivingBotParty(player);
				phantoms.livingLeaveParty(player);
				// FPC-818: a raid bot leaves the raid's party even when a player got into it (livingLeaveParty leaves a player's party alone).
				final org.l2jmobius.gameserver.model.groups.Party party = player.getParty();
				if ((party != null) && (party == run._party))
				{
					party.removePartyMember(player, org.l2jmobius.gameserver.model.groups.PartyMessageType.LEFT);
				}
				if (!player.isDead())
				{
					phantoms.setLivingIdle(player, true);
					phantoms.livingCastEscape(player, castMs);
				}
			}
			catch (Exception e)
			{
				LOGGER.warning("LivingPopulation: hot raid release of " + player.getName() + " failed: " + e);
			}
		}
	}

	/** @return whether the boss stands alive with nobody but the party on it */
	private static boolean bossFree(Run run)
	{
		final Attackable boss = run._boss;
		if (boss.isDead() || !boss.isSpawned())
		{
			return false;
		}
		if (!boss.isInCombat())
		{
			return true;
		}
		final Creature hated = boss.getMostHated();
		return (hated == null) || run._players.contains(hated);
	}

	/**
	 * The aggressive monster to clear next (FPC-794): alive, not a raid or a minion, on the boss's floor, within {@link #CLEAR_RANGE} of the boss, and
	 * near enough to join the fight (the boss, the staging point or the walk between them within its aggro range plus {@link #CLEAR_MARGIN}); not one
	 * busy with someone outside the party, nor one of the boss's clan close to it. The one nearest the leader.
	 * @return that monster, or null when the ground around the boss is clear
	 */
	private static Attackable nearThreat(Run run, Player leader)
	{
		Attackable best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Attackable mob : threats(run._boss, run._stage))
		{
			if ((mob.getTarget() instanceof Player busy) && !run._players.contains(busy))
			{
				continue; // fighting someone else
			}
			final double distance = leader.calculateDistance2D(mob);
			if (distance < bestDistance)
			{
				bestDistance = distance;
				best = mob;
			}
		}
		return best;
	}

	/** @return a monster (not the boss nor a minion) hitting a party member near the leader, the nearest one (FPC-803), or null */
	private static Attackable jumpedMember(Run run, Player leader)
	{
		Attackable best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Attackable mob : org.l2jmobius.gameserver.model.World.getInstance().getVisibleObjectsInRange(leader, Attackable.class, CLEAR_RANGE))
		{
			if (mob.isDead() || mob.isRaid() || mob.isRaidMinion() || !mob.isMonster() || !(mob.getTarget() instanceof Player victim) || !run._players.contains(victim))
			{
				continue;
			}
			final double distance = leader.calculateDistance2D(mob);
			if (distance < bestDistance)
			{
				bestDistance = distance;
				best = mob;
			}
		}
		return best;
	}

	/** @return how many aggressive monsters the party would have to clear around the boss with this staging point (FPC-803) */
	static int threatCount(Attackable boss, Point stage)
	{
		return threats(boss, stage).size();
	}

	/**
	 * FPC-803: a quiet spot the boss can be pulled to, as players do: 1400 to 2300 from the boss, walkable from it, and with no aggressive monster
	 * within its aggro range plus {@link #CLEAR_MARGIN} of the spot or of the walk from it to the boss (the last 600 before the boss, where the
	 * leader hits it, excepted). The first found wins, starting toward the town the party came from.
	 * @return the spot, or null when none is quiet
	 */
	static Point pullSpot(Attackable boss, Point toward)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		final double base = (toward == null) ? 0.0 : Math.atan2(toward.y() - boss.getY(), toward.x() - boss.getX());
		final List<Attackable> around = new ArrayList<>();
		for (Attackable mob : org.l2jmobius.gameserver.model.World.getInstance().getVisibleObjectsInRange(boss, Attackable.class, PULL_SPOT_RADII[PULL_SPOT_RADII.length - 1] + 1500))
		{
			if (!mob.isDead() && !mob.isRaid() && !mob.isRaidMinion() && mob.isMonster() && mob.isAggressive() && (mob.getAggroRange() > 0) && (Math.abs(mob.getZ() - boss.getZ()) <= 500))
			{
				around.add(mob);
			}
		}
		for (int radius : PULL_SPOT_RADII)
		{
			for (int i = 0; i < 16; i++)
			{
				final double angle = base + ((i % 2 == 0 ? 1 : -1) * ((i + 1) / 2) * (Math.PI / 8.0));
				final int x = boss.getX() + (int) Math.round(Math.cos(angle) * radius);
				final int y = boss.getY() + (int) Math.round(Math.sin(angle) * radius);
				final int z = geo.getHeight(x, y, boss.getZ());
				if ((Math.abs(z - boss.getZ()) >= 400) || !geo.canMoveToTarget(x, y, z, boss.getX(), boss.getY(), boss.getZ(), 0) || !geo.canMoveToTarget(boss.getX(), boss.getY(), boss.getZ(), x, y, z, 0))
				{
					continue;
				}
				final double near = 600.0 / radius; // the walk stops this share short of the boss
				final int ex = boss.getX() + (int) Math.round((x - boss.getX()) * near);
				final int ey = boss.getY() + (int) Math.round((y - boss.getY()) * near);
				boolean quiet = true;
				for (Attackable mob : around)
				{
					final int reach = mob.getAggroRange() + CLEAR_MARGIN;
					if ((Math.hypot(mob.getX() - x, mob.getY() - y) <= reach) || (HotFightRules.segmentDistance(x, y, ex, ey, mob.getX(), mob.getY()) <= reach))
					{
						quiet = false;
						break;
					}
				}
				if (quiet)
				{
					return new Point(x, y, z);
				}
			}
		}
		return null;
	}

	/** @return the highest level aggressive monster the party would have to clear around the boss (FPC-795), or null */
	static Attackable strongestThreat(Attackable boss, Point stage)
	{
		Attackable best = null;
		for (Attackable mob : threats(boss, stage))
		{
			if ((best == null) || (mob.getLevel() > best.getLevel()))
			{
				best = mob;
			}
		}
		return best;
	}

	/** @return the aggressive monsters near enough to the fight to be cleared first (see {@link #nearThreat}) */
	private static List<Attackable> threats(Attackable boss, Point stage)
	{
		final java.util.Set<Integer> bossClans = boss.getTemplate().getClans();
		final List<Attackable> out = new ArrayList<>();
		for (Attackable mob : org.l2jmobius.gameserver.model.World.getInstance().getVisibleObjectsInRange(boss, Attackable.class, CLEAR_RANGE))
		{
			if (mob.isDead() || mob.isRaid() || mob.isRaidMinion() || !mob.isMonster() || !mob.isAggressive() || (mob.getAggroRange() <= 0) || (Math.abs(mob.getZ() - boss.getZ()) > 500))
			{
				continue;
			}
			if ((bossClans != null) && !bossClans.isEmpty() && mob.getTemplate().isClan(bossClans) && (mob.calculateDistance2D(boss) <= CLEAR_CLAN_RANGE))
			{
				continue;
			}
			final int reach = mob.getAggroRange() + CLEAR_MARGIN;
			if ((mob.calculateDistance2D(boss) <= reach) || (Math.hypot(mob.getX() - stage.x(), mob.getY() - stage.y()) <= reach) || (HotFightRules.segmentDistance(stage.x(), stage.y(), boss.getX(), boss.getY(), mob.getX(), mob.getY()) <= reach))
			{
				out.add(mob);
			}
		}
		return out;
	}

	/** @return each member as class, level, HP and MP percent and how many buffs it has on, for the pull log line */
	/**
	 * FPC-827: the opening of a live fight in the log, to see why parties die in it: every hit a member takes (who, melee or skill, HP before and
	 * after), every skill a member casts (heals included, with the target), member deaths, and the boss's first hit taken, for TRACE_MS from the
	 * first hit. Each tick adds a line of every member's HP, MP, distance to the leader and the boss's target.
	 */
	private static void startTrace(Run run)
	{
		if (run._traced)
		{
			return;
		}
		run._traced = true;
		final org.l2jmobius.gameserver.model.events.EventType hitType = org.l2jmobius.gameserver.model.events.EventType.ON_CREATURE_DAMAGE_RECEIVED;
		for (Player player : run._players)
		{
			player.addListener(new org.l2jmobius.gameserver.model.events.listeners.ConsumerEventListener(player, hitType, (org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDamageReceived event) -> traceHit(run, event), run));
			player.addListener(new org.l2jmobius.gameserver.model.events.listeners.ConsumerEventListener(player, org.l2jmobius.gameserver.model.events.EventType.ON_CREATURE_SKILL_USE, (org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureSkillUse event) -> traceCast(run, event), run));
			player.addListener(new org.l2jmobius.gameserver.model.events.listeners.ConsumerEventListener(player, org.l2jmobius.gameserver.model.events.EventType.ON_CREATURE_DEATH, (org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDeath event) -> traceDeath(run, event), run));
		}
		run._boss.addListener(new org.l2jmobius.gameserver.model.events.listeners.ConsumerEventListener(run._boss, hitType, (org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDamageReceived event) -> traceBossHit(run, event), run));
	}

	private static void stopTrace(Run run)
	{
		if (!run._traced)
		{
			return;
		}
		run._traced = false;
		for (Player player : run._players)
		{
			player.removeListenerIf(listener -> listener.getOwner() == run);
		}
		run._boss.removeListenerIf(listener -> listener.getOwner() == run);
	}

	/** @return ms since the opening's first hit, or -1 when the trace window is not open (yet, or any more) */
	private static long traceAt(Run run, boolean start)
	{
		final long now = System.currentTimeMillis();
		if ((run._traceFrom == 0L) && start)
		{
			run._traceFrom = now;
		}
		if (run._traceFrom == 0L)
		{
			return -1L;
		}
		final long at = now - run._traceFrom;
		return (at <= TRACE_MS) ? at : -1L;
	}

	private static String who(Run run, Creature creature)
	{
		if (creature == null)
		{
			return "?";
		}
		if (creature == run._boss)
		{
			return "boss";
		}
		if (creature instanceof Player player)
		{
			return player.getName() + "(" + PhantomManager.roleForClass(player.getPlayerClass()) + (run._players.contains(player) ? "" : ", outside") + ")";
		}
		return creature.getName() + ((creature instanceof Attackable mob) && mob.isRaidMinion() ? "(minion)" : "(monster)");
	}

	private static void traceHit(Run run, org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDamageReceived event)
	{
		final long at = traceAt(run, true);
		final Creature target = event.getTarget();
		if ((at < 0L) || (target == null))
		{
			return;
		}
		final double hp = target.getCurrentHp();
		final double max = Math.max(1.0, target.getMaxHp());
		LOGGER.info("LivingPopulation: raid trace " + run._bossName + " +" + at + "ms: " + who(run, event.getAttacker()) + " hit " + who(run, target) + " for " + Math.round(event.getDamage()) + ((event.getSkill() != null) ? " with " + event.getSkill().getName() : " melee") + (event.isCritical() ? " crit" : "") + ", HP " + Math.round((100.0 * hp) / max) + "% left.");
	}

	private static void traceBossHit(Run run, org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDamageReceived event)
	{
		final boolean first = run._traceFrom == 0L;
		traceAt(run, true);
		if (first)
		{
			LOGGER.info("LivingPopulation: raid trace " + run._bossName + " +0ms: first hit on the boss by " + who(run, event.getAttacker()) + " for " + Math.round(event.getDamage()) + ".");
		}
	}

	private static void traceCast(Run run, org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureSkillUse event)
	{
		final long at = traceAt(run, false);
		if ((at < 0L) || (event.getSkill() == null))
		{
			return;
		}
		final Creature target = event.getTarget();
		LOGGER.info("LivingPopulation: raid trace " + run._bossName + " +" + at + "ms: " + who(run, event.getCaster()) + " casts " + event.getSkill().getName() + ((target != null) ? " on " + who(run, target) + ((target instanceof Player p) ? " (" + Math.round(p.getCurrentHpPercent()) + "% HP, " + Math.round(event.getCaster().calculateDistance2D(target)) + " away)" : "") : "") + ".");
	}

	private static void traceDeath(Run run, org.l2jmobius.gameserver.model.events.holders.actor.creature.OnCreatureDeath event)
	{
		final long at = (run._traceFrom == 0L) ? -1L : (System.currentTimeMillis() - run._traceFrom);
		LOGGER.info("LivingPopulation: raid trace " + run._bossName + ((at >= 0L) ? " +" + at + "ms" : "") + ": " + who(run, event.getTarget()) + " died to " + who(run, event.getAttacker()) + ", boss at " + Math.round(hpPercent(run._boss)) + "% HP.");
	}

	/** FPC-827: once per tick in the trace window, where everyone stands. */
	private static void traceSnapshot(Run run, long wall)
	{
		if ((run._traceFrom == 0L) || (run._leader == null))
		{
			return;
		}
		// FPC-865: past the opening window the trace goes on with one snapshot a minute for the whole fight (Rayito 2026-12-23 was lost after
		// 6 minutes, long after the 30 s trace had stopped). Hits and casts are only logged in the window; deaths always are. The listeners go
		// when the run ends (finish, clear).
		if ((wall - run._traceFrom) > TRACE_MS)
		{
			if ((wall - Math.max(run._snapAt, run._traceFrom + TRACE_MS)) < TRACE_SNAPSHOT_MS)
			{
				return;
			}
			run._snapAt = wall;
		}
		final StringBuilder sb = new StringBuilder();
		for (Player player : run._players)
		{
			if (sb.length() > 0)
			{
				sb.append(", ");
			}
			sb.append(player.getName()).append(' ').append(player.isDead() ? "dead" : Math.round(player.getCurrentHpPercent()) + "/" + Math.round(player.getCurrentMpPercent())).append(" at ").append(Math.round(player.calculateDistance2D(run._leader)));
		}
		int minions = 0; // FPC-865: minions up, so a return during a long fight shows
		if ((run._boss instanceof Monster monster) && monster.hasMinions())
		{
			for (Monster minion : monster.getMinionList().getSpawnedMinions())
			{
				if ((minion != null) && !minion.isDead())
				{
					minions++;
				}
			}
		}
		LOGGER.info("LivingPopulation: raid trace " + run._bossName + " +" + (wall - run._traceFrom) + "ms: boss " + Math.round(hpPercent(run._boss)) + "% with " + minions + " minions up, on " + who(run, run._boss.getTarget() instanceof Creature c ? c : null) + "; HP/MP and distance to the leader: " + sb + ".");
	}

	/** @return whether the creature (or the owner of a summon) is one of the run's party */
	private static boolean ours(Run run, Creature creature)
	{
		final Player owner = creature.asPlayer();
		return (owner != null) && run._players.contains(owner);
	}

	/** @return whether the member stands at the staging point (FPC-817): within 400 and on its floor */
	private static boolean atStage(Run run, Player player)
	{
		return (Math.hypot(player.getX() - run._stage.x(), player.getY() - run._stage.y()) <= 400) && (Math.abs(player.getZ() - run._stage.z()) <= 300);
	}

	/** FPC-831/830: the drag is called off: a lost attempt once the party has hurt the boss (FPC-836), else no fight. */
	private static void callOffPull(Run run, Player leader, String why)
	{
		final PhantomManager phantoms = PhantomManager.getInstance();
		phantoms.livingRaidHold(leader, false);
		phantoms.livingRaidLead(leader, run._boss.getObjectId(), PHASE_HOLD);
		final boolean hurt = sum(run._partyDamage) > 0L;
		finish(run, hurt ? Outcome.LOST : Outcome.GONE, why + (hurt ? ", called off after the party hurt the boss" : ", pull called off"));
	}

	/** FPC-813: the bots in the party when the fight begins (the drag or the direct pull) are the ones the result credits. */
	private static void freezeFought(Run run)
	{
		final Set<Long> fought = new java.util.HashSet<>();
		for (Player player : run._players)
		{
			final Long id = run._idOf.get(player.getObjectId());
			if ((id != null) && !run._lost.contains(player.getObjectId()) && !player.isDead()) // FPC-834: a member dead before the fight did not fight
			{
				fought.add(id);
			}
		}
		run._fought = Set.copyOf(fought);
	}

	/**
	 * FPC-818: a player who got into the raid party (a seat offer answered late) ends the run: the bots leave the party at the release, the player
	 * keeps it. The automated raid is not fought with a player in tow.
	 * @return whether the run ended
	 */
	private static boolean playerJoined(Run run)
	{
		final org.l2jmobius.gameserver.model.groups.Party party = run._party;
		if (party == null)
		{
			return false;
		}
		final PhantomManager phantoms = PhantomManager.getInstance();
		for (Player member : party.getMembers())
		{
			if (!phantoms.isPhantom(member))
			{
				finish(run, Outcome.GONE, member.getName() + " joined the raid party");
				return true;
			}
		}
		return false;
	}

	/**
	 * FPC-816: the boss's death or despawn once the party has been on it, judged the same in the drag and the fight: a despawn is no kill, a death
	 * is the party's when it dealt at least half the players' damage of this attempt (FPC-807, FPC-815).
	 * @return whether the boss is gone (the run went on to looting or ended)
	 */
	private static boolean bossEnded(Run run, long wall)
	{
		final Attackable boss = run._boss;
		if (!boss.isDead() && !boss.isSpawned())
		{
			finish(run, Outcome.GONE, "the boss left the world without dying"); // a despawn is no kill (FPC-807)
			return true;
		}
		if (!boss.isDead())
		{
			return false;
		}
		final long ours = sum(run._partyDamage);
		final long others = sum(run._otherDamage);
		if ((ours > 0L) && (ours >= others))
		{
			run._killX = boss.getX();
			run._killY = boss.getY();
			PhantomManager.getInstance().livingRaidLead(run._leader, 0, PHASE_NONE); // its hunt takes the drops it is standing on
			LOGGER.info("LivingPopulation: hot raid on " + run._bossName + ": killed by the party in " + ((wall - run._pullAt) / 1000L) + " s" + ((run._stageNow == Stage.PULLING) ? ", during the pull" : "") + ".");
			nextStage(run, Stage.LOOTING, wall);
		}
		else
		{
			// Credit only for a kill the party made: a boss that died before the party hurt it, or that other players dealt most of the damage to,
			// is not the party's win (FPC-807).
			finish(run, Outcome.GONE, (ours <= 0L) ? "the boss died before the party hurt it" : ("others killed the boss (the party dealt " + Math.round((100.0 * ours) / Math.max(1L, ours + others)) + "% of the damage)"));
		}
		return true;
	}

	/**
	 * FPC-820: what the loot wait left on the ground where the boss died. The party's own pickup takes the drops; this says whether it did, instead of
	 * claiming it.
	 * @return the pickup as text for the result
	 */
	private static String dropsLeft(Run run)
	{
		Player eye = null;
		for (Player player : run._players)
		{
			if (!player.isDead() && (Math.hypot(player.getX() - run._killX, player.getY() - run._killY) <= 1500))
			{
				eye = player;
				break;
			}
		}
		if (eye == null)
		{
			return "pickup not known (no member near the drops)";
		}
		int left = 0;
		for (org.l2jmobius.gameserver.model.item.instance.Item item : org.l2jmobius.gameserver.model.World.getInstance().getVisibleObjectsInRange(eye, org.l2jmobius.gameserver.model.item.instance.Item.class, 2500))
		{
			if (Math.hypot(item.getX() - run._killX, item.getY() - run._killY) <= 900)
			{
				left++;
			}
		}
		return (left == 0) ? "no drops left on the ground" : (left + " drops still on the ground after " + (LOOT_MS / 1000L) + " s");
	}

	private static String partyLine(Run run)
	{
		final StringBuilder sb = new StringBuilder();
		for (Player player : run._players)
		{
			if (sb.length() > 0)
			{
				sb.append("; ");
			}
			sb.append(player.getName()).append(' ').append(player.getPlayerClass().name()).append(' ').append(player.getLevel());
			if (player.isDead())
			{
				sb.append(" dead");
			}
			else
			{
				sb.append(' ').append(player.getCurrentHpPercent()).append("% HP ").append(player.getCurrentMpPercent()).append("% MP ").append(player.getBuffCount()).append(" buffs");
			}
			// FPC-858: what it brought: its shots of its kind and its death penalty level
			sb.append(' ').append(PhantomManager.getInstance().captureLivingConsumables(player)[0]).append(" shots");
			if (player.getDeathPenaltyBuffLevel() > 0)
			{
				sb.append(" death penalty ").append(player.getDeathPenaltyBuffLevel());
			}
		}
		return sb.toString();
	}

	/** FPC-850: the leader's HP must hold this long against the boss's plain hits with no heal, as the planner's raid check asks. */
	static final double LIVE_TANK_SECONDS = 12.0;

	/**
	 * FPC-850: the live check, once the party stands formed. It reads the real fight numbers from the game: the boss's P.Atk on the leader against
	 * the leader's P.Def (shield blocks at its block rate), the boss's attack speed, the leader's HP, and the heal per second of the party's healers.
	 * The raid is called off when the leader's HP lasts under {@link #LIVE_TANK_SECONDS} of plain hits or the heals do not keep up with them. At
	 * Ragraman 2026-12-22 the plan expected 32 HP/s on the tank; the boss put about 200 a second on an 860 HP tank against 50 healed.
	 * @return why the raid cannot be fought, or null when it passes
	 */
	private static String liveCheck(Run run, Player leader)
	{
		final Attackable boss = run._boss;
		if ((boss == null) || (leader == null))
		{
			return null;
		}
		final double pAtk = boss.getPAtk(leader);
		final double pDef = Math.max(1.0, leader.getPDef(boss));
		double blockRate = 0.0;
		if (leader.getSecondaryWeaponItem() instanceof org.l2jmobius.gameserver.model.item.Armor)
		{
			blockRate = Math.min(0.8, (leader.calcStat(org.l2jmobius.gameserver.model.stats.Stat.SHIELD_RATE, 0, boss, null) * org.l2jmobius.gameserver.model.stats.BaseStat.DEX.calcBonus(leader)) / 100.0);
		}
		final double hit = (76.0 * pAtk) * (((1.0 - blockRate) / pDef) + (blockRate / (pDef + leader.getShldDef())));
		final double everyMs = Math.max(300.0, org.l2jmobius.gameserver.model.stats.Formulas.calcPAtkSpd(boss, leader, boss.getPAtkSpd()));
		final double load = (hit * 1000.0) / everyMs;
		final double lasts = leader.getMaxHp() / Math.max(1.0, load);
		double heal = 0.0;
		for (Player player : run._players)
		{
			if (player.isDead() || run._lost.contains(player.getObjectId()))
			{
				continue;
			}
			final PhantomManager.PartyRole role = PhantomManager.roleForClass(player.getPlayerClass());
			if ((role == null) || !role.isSupport())
			{
				continue;
			}
			double best = 0.0;
			// FPC-862: a spiritshot casts a magic skill 30% faster (Creature: 0.7 of the cast time); a healer without shots heals that much slower.
			final double castShare = (PhantomManager.getInstance().captureLivingConsumables(player)[0] > 0) ? 0.7 : 1.0;
			for (org.l2jmobius.gameserver.model.skill.Skill skill : player.getAllSkills())
			{
				if (skill.isPassive() || (skill.getCastRange() <= 0) || !skill.hasEffectType(org.l2jmobius.gameserver.model.effects.EffectType.HEAL))
				{
					continue;
				}
				final double seconds = Math.max(1.0, ((skill.getHitTime() * (skill.isMagic() ? castShare : 1.0)) + skill.getReuseDelay()) / 1000.0);
				best = Math.max(best, LivingPopulationRaidRuntime.healPower(skill) / seconds);
			}
			heal += best;
		}
		final String numbers = "the boss hits " + leader.getName() + " for about " + Math.round(hit) + " every " + Math.round(everyMs / 100.0) / 10.0 + " s (" + Math.round(load) + " HP/s, P.Atk " + Math.round(pAtk) + " vs P.Def " + Math.round(pDef) + ((blockRate > 0) ? ", shield blocks " + Math.round(blockRate * 100) + "%" : ", no shield") + "), its " + leader.getMaxHp() + " HP last " + Math.round(lasts * 10.0) / 10.0 + " s with no heal, the healers heal " + Math.round(heal) + " HP/s";
		if ((lasts < LIVE_TANK_SECONDS) || (heal < load))
		{
			return "live check failed: " + numbers + " (needs " + Math.round(LIVE_TANK_SECONDS) + " s and heals at least the hits)";
		}
		final String minions = minionCheck(run, leader, load, heal);
		if (minions.startsWith("!"))
		{
			return "live check failed: " + numbers + "; " + minions.substring(1);
		}
		final String fight = fightCheck(run, leader, load + run._minionTank);
		if (fight.startsWith("!"))
		{
			return "live check failed: " + numbers + minions + "; " + fight.substring(1);
		}
		LOGGER.info("LivingPopulation: hot raid on " + run._bossName + ": live check passed: " + numbers + minions + fight + ".");
		return null;
	}

	/**
	 * FPC-865: the share of its damage on paper a live party really puts on the boss: members walk, rebuff, wait for MP, switch to the minions and
	 * miss. A guess to tune from the logs: at Rayito the Looter 2026-12-23 the party did about 120 a second against a 77,600 HP boss, while the
	 * paper raids on it booked about 186 s (over 400 a second).
	 */
	static final double LIVE_DAMAGE_SHARE = 0.5;
	/** FPC-865: at most this many minion returns are counted in one fight. */
	static final int LIVE_MAX_MINION_WAVES = 6;

	/**
	 * FPC-865: how long the fight really lasts, read from the game, and whether the party keeps up that long. Each living damage dealer's damage a
	 * second on the boss: a fighter's plain hits (shots double them), a caster's best damage spell over its cast and reuse (spiritshots in), all
	 * times {@link #LIVE_DAMAGE_SHARE}. The HP to clear is the boss's HP and its minions' ("Privates"), plus a fresh set each time the minions come
	 * back (NPC.ini RaidMinionRespawnTime, 5 minutes) within the fight, against the boss's own regen. It fails when that fight runs past the live
	 * raid limit (HotRaidMaxMinutes), when the party cannot outdamage the boss's regen, or when the healers' MP, healing the hits on the leader,
	 * runs out before the fight ends. At Rayito the Looter 2026-12-23 the fight ran 6 minutes, the minions came back, and the party died with the
	 * boss at 43%.
	 * @param tankLoad the HP a second on the leader (the boss's hits and the spawned melee minions')
	 * @return "!" and why it fails, else the fight's numbers for the passed line
	 */
	private static String fightCheck(Run run, Player leader, double tankLoad)
	{
		final Attackable boss = run._boss;
		if (boss == null)
		{
			return "";
		}
		final PhantomManager phantoms = PhantomManager.getInstance();
		double damage = 0.0;
		double healPerSecond = 0.0;
		final List<double[]> healers = new ArrayList<>(); // {heal a second, MP a second while healing, MP regen a second, MP at the pull}
		for (Player player : run._players)
		{
			if (player.isDead() || run._lost.contains(player.getObjectId()))
			{
				continue;
			}
			final boolean shots = phantoms.captureLivingConsumables(player)[0] > 0;
			final PhantomManager.PartyRole role = PhantomManager.roleForClass(player.getPlayerClass());
			if ((role != null) && role.isSupport())
			{
				double bestRate = 0.0;
				double bestMp = 0.0;
				for (org.l2jmobius.gameserver.model.skill.Skill skill : player.getAllSkills())
				{
					if (skill.isPassive() || (skill.getCastRange() <= 0) || !skill.hasEffectType(org.l2jmobius.gameserver.model.effects.EffectType.HEAL))
					{
						continue;
					}
					final double seconds = Math.max(1.0, ((skill.getHitTime() * ((skill.isMagic() && shots) ? 0.7 : 1.0)) + skill.getReuseDelay()) / 1000.0);
					final double rate = LivingPopulationRaidRuntime.healPower(skill) / seconds;
					if (rate > bestRate)
					{
						bestRate = rate;
						bestMp = (skill.getMpConsume() + skill.getMpInitialConsume()) / seconds;
					}
				}
				if (bestRate > 0.0)
				{
					healPerSecond += bestRate;
					healers.add(new double[]
					{
						bestRate,
						bestMp,
						org.l2jmobius.gameserver.model.stats.Formulas.calcMpRegen(player) / ColdLoop.REGEN_TICK_S,
						Math.max(player.getCurrentMp(), (player.getMaxMp() * READY_MP) / 100.0) // the pull waits until it has at least the ready line
					});
				}
				continue; // a healer heals; its few hits are not counted
			}
			damage += damageOnBoss(player, boss, shots);
		}
		damage *= LIVE_DAMAGE_SHARE;
		final double regen = org.l2jmobius.gameserver.model.stats.Formulas.calcHpRegen(boss) / ColdLoop.REGEN_TICK_S;
		final double net = damage - regen;
		if (net <= 0.0)
		{
			return "!the party puts about " + Math.round(damage) + " damage a second on the boss, no more than its regen of " + Math.round(regen);
		}
		double minionHp = 0.0;
		double respawn = 0.0;
		for (org.l2jmobius.gameserver.model.actor.holders.npc.MinionHolder minion : boss.getTemplate().getParameters().getMinionList("Privates"))
		{
			final org.l2jmobius.gameserver.model.actor.templates.NpcTemplate template = org.l2jmobius.gameserver.data.xml.NpcData.getInstance().getTemplate(minion.getId());
			if ((template == null) || (minion.getCount() <= 0))
			{
				continue;
			}
			double each = template.getBaseHpMax(); // a spawned one's max HP when there is one (it carries the server's NPC stat multipliers)
			if (boss instanceof Monster monster && monster.hasMinions())
			{
				for (Monster spawned : monster.getMinionList().getSpawnedMinions())
				{
					if ((spawned != null) && (spawned.getId() == minion.getId()))
					{
						each = spawned.getMaxHp();
						break;
					}
				}
			}
			minionHp += minion.getCount() * each;
			final double back = org.l2jmobius.gameserver.config.NpcConfig.MINIONS_RESPAWN_TIME.containsKey(minion.getId()) ? org.l2jmobius.gameserver.config.NpcConfig.MINIONS_RESPAWN_TIME.get(minion.getId()) : (org.l2jmobius.gameserver.config.NpcConfig.RAID_MINION_RESPAWN_TIMER / 1000.0);
			respawn = (respawn <= 0.0) ? back : Math.min(respawn, back);
		}
		final double bossHp = boss.getCurrentHp();
		double seconds = (bossHp + minionHp) / net;
		int waves = 0;
		while ((respawn > 0.0) && (minionHp > 0.0) && (seconds > (respawn * (waves + 1))) && (waves < LIVE_MAX_MINION_WAVES))
		{
			waves++;
			seconds = (bossHp + (minionHp * (waves + 1))) / net;
		}
		final StringBuilder numbers = new StringBuilder();
		numbers.append("; the party puts about ").append(Math.round(damage)).append(" damage a second on the boss (").append(Math.round(LIVE_DAMAGE_SHARE * 100)).append("% of its paper damage), the fight lasts about ").append(Math.round(seconds)).append(" s");
		if (waves > 0)
		{
			numbers.append(" with the minions back ").append(waves).append(waves == 1 ? " time" : " times");
		}
		final double maxSeconds = run._maxMs / 1000.0;
		if (seconds > maxSeconds)
		{
			return "!" + numbers.substring(2) + ", past the live raid limit of " + Math.round(maxSeconds / 60.0) + " minutes";
		}
		if (!healers.isEmpty() && (tankLoad > 0.0))
		{
			final double busy = Math.min(1.0, tankLoad / Math.max(1.0, healPerSecond)); // the share of the time each healer casts to keep up
			double lasts = Double.POSITIVE_INFINITY;
			for (double[] healer : healers)
			{
				final double drain = (busy * healer[1]) - healer[2];
				if (drain > 0.0)
				{
					lasts = Math.min(lasts, healer[3] / drain);
				}
			}
			if (lasts < seconds)
			{
				return "!" + numbers.substring(2) + ", but healing about " + Math.round(tankLoad) + " HP a second on " + leader.getName() + " the healers' MP runs out after " + Math.round(lasts) + " s";
			}
			numbers.append(", the healers' MP lasts ").append(Double.isInfinite(lasts) ? "all of it" : Math.round(lasts) + " s");
		}
		return numbers.toString();
	}

	/** FPC-865: a member's damage a second on the boss on paper: plain hits for a fighter, its best damage spell for a caster. */
	private static double damageOnBoss(Player player, Attackable boss, boolean shots)
	{
		final double everyMs = Math.max(300.0, org.l2jmobius.gameserver.model.stats.Formulas.calcPAtkSpd(player, boss, player.getPAtkSpd()));
		final double plain = ((76.0 * player.getPAtk(boss)) / Math.max(1.0, boss.getPDef(player))) * (shots && !player.isMageClass() ? 2.0 : 1.0) * (1000.0 / everyMs);
		double spell = 0.0;
		for (org.l2jmobius.gameserver.model.skill.Skill skill : player.getAllSkills())
		{
			if (skill.isPassive() || !skill.isMagic() || !skill.isDamage() || (skill.getPower() <= 0.0) || (skill.getCastRange() <= 0))
			{
				continue;
			}
			final double hit = org.l2jmobius.gameserver.model.stats.Formulas.calcMagicDam(player, boss, skill, (byte) 0, shots, false, false);
			final double seconds = Math.max(0.5, ((skill.getHitTime() * (shots ? 0.7 : 1.0)) + skill.getReuseDelay()) / 1000.0);
			spell = Math.max(spell, hit / seconds);
		}
		return Math.max(plain, spell);
	}

	/** FPC-862: a minion that shoots from afar (a bow, or an attack reach past melee): no tank holds its shots, it picks whom it hits. */
	public static boolean rangedMinion(org.l2jmobius.gameserver.model.actor.templates.NpcTemplate template)
	{
		return (template != null) && ((template.getBaseAttackType() == org.l2jmobius.gameserver.model.item.type.WeaponType.BOW) || (template.getBaseAttackRange() > 300));
	}

	/** FPC-862: a minion with a damage skill of its own (Sebek's Priest's BOSS Power Shot, 7407 power), or a caster one. */
	public static boolean skillMinion(org.l2jmobius.gameserver.model.actor.templates.NpcTemplate template)
	{
		if (template == null)
		{
			return false;
		}
		for (org.l2jmobius.gameserver.model.skill.Skill skill : template.getSkills().values())
		{
			if (!skill.isPassive() && skill.isDamage() && (skill.getPower() > 0.0))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * FPC-862: how dangerous a raid minion is to the party, for its kill order: a damage skill counts 2, shooting from afar 1. The party clears the
	 * most dangerous first (at Sebek 2026-12-23 the damage dealers hit the two Fanatics while the three Priests' Power Shots killed the tank and the
	 * healer). 0: a plain melee minion the tank holds.
	 */
	public static int minionDanger(org.l2jmobius.gameserver.model.actor.templates.NpcTemplate template)
	{
		return (skillMinion(template) ? 2 : 0) + (rangedMinion(template) ? 1 : 0);
	}

	/** FPC-862: how long the leader must hold the boss and its minions together, with the heals, while the party clears the minions. */
	static final double LIVE_MINION_HOLD_SECONDS = 30.0;

	/**
	 * FPC-862: the boss's minions in the live check, read from the game as the boss's hits are. A melee minion's plain hits fall on the leader that
	 * holds it; a ranged one (a bow) shoots whom it picks; damage skills count once per their cycle (reuse and cast time), a ranged or long reach one
	 * on whom it picks. It fails when one skill hit kills a member outright (Sebek's Priest's Power Shot did 2401 and 2655 to an Oracle at Sebek
	 * 2026-12-23), when the leader does not last {@link #LIVE_MINION_HOLD_SECONDS} under the boss and the melee minions with the heals, or when
	 * a member the ranged ones all pick lasts under {@link #LIVE_TANK_SECONDS} with the heals.
	 * @param bossLoad the boss's own HP a second on the leader
	 * @param heal the healers' HP a second
	 * @return "!" and why it fails, else the minions' numbers for the passed line ("" with no minions)
	 */
	private static String minionCheck(Run run, Player leader, double bossLoad, double heal)
	{
		if (!(run._boss instanceof Monster) || !((Monster) run._boss).hasMinions())
		{
			return "";
		}
		final List<Player> members = new ArrayList<>();
		for (Player player : run._players)
		{
			if (!player.isDead() && !run._lost.contains(player.getObjectId()))
			{
				members.add(player);
			}
		}
		if (!members.contains(leader))
		{
			members.add(leader);
		}
		double tankMinions = 0.0; // melee minions on the leader, HP a second
		final Map<Player, Double> picked = new HashMap<>(); // ranged hits and skills a second, if every ranged minion picks this member
		int count = 0;
		for (Monster minion : ((Monster) run._boss).getMinionList().getSpawnedMinions())
		{
			if ((minion == null) || minion.isDead())
			{
				continue;
			}
			count++;
			final boolean ranged = rangedMinion(minion.getTemplate());
			for (Player member : members)
			{
				final double everyMs = Math.max(300.0, org.l2jmobius.gameserver.model.stats.Formulas.calcPAtkSpd(minion, member, minion.getPAtkSpd()));
				final double plain = ((76.0 * minion.getPAtk(member)) / Math.max(1.0, member.getPDef(minion))) * (1000.0 / everyMs);
				double onMember = ranged ? plain : 0.0;
				if (!ranged && (member == leader))
				{
					tankMinions += plain;
				}
				for (org.l2jmobius.gameserver.model.skill.Skill skill : minion.getTemplate().getSkills().values())
				{
					if (skill.isPassive() || !skill.isDamage() || (skill.getPower() <= 0.0))
					{
						continue;
					}
					final boolean reaches = ranged || skill.isAOE() || (skill.getCastRange() > 300);
					if (!reaches && (member != leader))
					{
						continue;
					}
					final double hit = skill.isMagic() ? org.l2jmobius.gameserver.model.stats.Formulas.calcMagicDam(minion, member, skill, (byte) 0, false, false, false) : org.l2jmobius.gameserver.model.stats.Formulas.calcPhysDam(minion, member, skill, (byte) 0, false, false);
					if (hit >= member.getMaxHp())
					{
						return "!" + minion.getName() + "'s " + skill.getName() + " would hit " + member.getName() + " for about " + Math.round(hit) + " (" + member.getMaxHp() + " HP)";
					}
					final double perSecond = hit / Math.max(1.0, LivingPopulationManager.templateCycleSeconds(skill));
					if (reaches)
					{
						onMember += perSecond;
					}
					else
					{
						tankMinions += perSecond;
					}
				}
				picked.merge(member, onMember, Double::sum);
			}
		}
		if (count == 0)
		{
			return "";
		}
		final double tankAll = bossLoad + tankMinions + picked.getOrDefault(leader, 0.0);
		run._minionTank = tankAll - bossLoad;
		final double tankLasts = (heal >= tankAll) ? Double.POSITIVE_INFINITY : (leader.getMaxHp() / (tankAll - heal));
		if (tankLasts < LIVE_MINION_HOLD_SECONDS)
		{
			return "!with its " + count + " minions up " + leader.getName() + " takes about " + Math.round(tankAll) + " HP/s and lasts " + Math.round(tankLasts) + " s with the heals (needs " + Math.round(LIVE_MINION_HOLD_SECONDS) + " s)";
		}
		for (Map.Entry<Player, Double> entry : picked.entrySet())
		{
			final Player member = entry.getKey();
			if ((member == leader) || (entry.getValue() <= heal))
			{
				continue;
			}
			final double lasts = member.getMaxHp() / (entry.getValue() - heal);
			if (lasts < LIVE_TANK_SECONDS)
			{
				return "!the boss's ranged minions would put about " + Math.round(entry.getValue()) + " HP/s on " + member.getName() + ", who lasts " + Math.round(lasts) + " s with the heals (needs " + Math.round(LIVE_TANK_SECONDS) + " s)";
			}
		}
		return "; with its " + count + " minions up the leader takes about " + Math.round(tankAll) + " HP/s";
	}

	/** @return how far the living members are under the ready line, in HP and MP percent points added up (FPC-838) */
	private static double shortfall(Run run)
	{
		double sum = 0;
		for (Player player : run._players)
		{
			if (player.isDead() || run._lost.contains(player.getObjectId()))
			{
				continue;
			}
			sum += Math.max(0, READY_HP - player.getCurrentHpPercent());
			if (player.getMaxMp() > 0)
			{
				sum += Math.max(0, READY_MP - player.getCurrentMpPercent());
			}
		}
		return sum;
	}

	/** @return the living members under the ready line, as "Name 62% MP, Name 80% HP" (FPC-838), empty when none */
	private static String shortLine(Run run)
	{
		final StringBuilder sb = new StringBuilder();
		for (Player player : run._players)
		{
			if (player.isDead() || run._lost.contains(player.getObjectId()))
			{
				continue;
			}
			final boolean hpShort = player.getCurrentHpPercent() < READY_HP;
			final boolean mpShort = (player.getMaxMp() > 0) && (player.getCurrentMpPercent() < READY_MP);
			if (!hpShort && !mpShort)
			{
				continue;
			}
			if (sb.length() > 0)
			{
				sb.append(", ");
			}
			sb.append(player.getName());
			if (hpShort)
			{
				sb.append(' ').append(player.getCurrentHpPercent()).append("% HP");
			}
			if (mpShort)
			{
				sb.append(' ').append(player.getCurrentMpPercent()).append("% MP");
			}
			sb.append(player.isSitting() ? " sitting" : " standing");
		}
		return sb.toString();
	}

	/** @return whether every living member has its HP and MP up */
	private static boolean ready(Run run)
	{
		for (Player player : run._players)
		{
			if (player.isDead() || run._lost.contains(player.getObjectId()))
			{
				continue;
			}
			if ((player.getCurrentHpPercent() < READY_HP) || ((player.getMaxMp() > 0) && (player.getCurrentMpPercent() < READY_MP)))
			{
				return false;
			}
		}
		return true;
	}

	/**
	 * Keeps the most damage each attacker has dealt the boss so far, read from its hate list (FPC-807). The highest is kept, as the list is
	 * emptied when the boss goes home. Players and their summons count; monsters and guards do not.
	 */
	private static void readDamage(Run run, Attackable boss)
	{
		// FPC-815: the boss's hate list empties when it resets (it gave up and went home). The damage of the attempt before does not count for the
		// next one, and progress is measured from the HP it reset to (the old low made a recovered fight look stalled).
		if (!boss.isDead() && boss.getAggroList().isEmpty())
		{
			if (!run._partyDamage.isEmpty() || !run._otherDamage.isEmpty())
			{
				run._partyDamage.clear();
				run._otherDamage.clear();
				run._bestHp = hpPercent(boss);
				run._progressAt = System.currentTimeMillis(); // FPC-837: the stall clock starts again with the new attempt
				run._resets++;
				LOGGER.info("LivingPopulation: hot raid on " + run._bossName + ": the boss reset (" + Math.round(run._bestHp) + "% HP), its damage is counted afresh.");
			}
			return;
		}
		for (AggroInfo info : boss.getAggroList().values())
		{
			final Creature attacker = info.getAttacker();
			final Player owner = (attacker == null) ? null : attacker.asPlayer();
			if ((owner == null) || (info.getDamage() <= 0L))
			{
				continue;
			}
			(run._players.contains(owner) ? run._partyDamage : run._otherDamage).merge(attacker.getObjectId(), info.getDamage(), Math::max);
		}
	}

	private static long sum(Map<Integer, Long> damage)
	{
		long total = 0L;
		for (long dealt : damage.values())
		{
			total += dealt;
		}
		return total;
	}

	private static double hpPercent(Attackable boss)
	{
		return (100.0 * boss.getCurrentHp()) / Math.max(1.0, boss.getMaxHp());
	}

	private static int dead(Run run)
	{
		int dead = 0;
		for (Player player : run._players)
		{
			if (player.isDead() || run._lost.contains(player.getObjectId()))
			{
				dead++; // FPC-813: a member the party AI let go of is out of the fight like a dead one
			}
		}
		return dead;
	}

	/**
	 * Where the party gets ready: {@link #STAGE_DISTANCE} from the boss, toward the town it would go home to if the ground there is open and a
	 * walk to the boss is clear, else the first of eight directions around it that is.
	 * @param boss where the boss stands
	 * @param toward the town's arrival point, or null
	 * @return the staging point on the ground, or the boss's own place when no direction is clear
	 */
	static Point stagingPoint(Point boss, Point toward)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		final double base = (toward == null) ? 0.0 : Math.atan2(toward.y() - boss.y(), toward.x() - boss.x());
		for (int i = 0; i < 8; i++)
		{
			final double angle = base + ((i % 2 == 0 ? 1 : -1) * ((i + 1) / 2) * (Math.PI / 4.0));
			final int x = boss.x() + (int) Math.round(Math.cos(angle) * STAGE_DISTANCE);
			final int y = boss.y() + (int) Math.round(Math.sin(angle) * STAGE_DISTANCE);
			final int z = geo.getHeight(x, y, boss.z());
			if ((Math.abs(z - boss.z()) < 400) && geo.canMoveToTarget(x, y, z, boss.x(), boss.y(), boss.z(), 0))
			{
				return new Point(x, y, z);
			}
		}
		return boss;
	}
}
