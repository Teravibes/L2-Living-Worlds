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
		FIGHTING,
		LOOTING,
		DONE
	}

	/** Leader phases, as {@code PhantomData.livingRaidPhase} holds them. */
	public static final int PHASE_NONE = 0;
	public static final int PHASE_HOLD = 1;
	public static final int PHASE_FIGHT = 2;

	/** How long the members get to appear (real time); the run goes on with those that came, or ends GONE with fewer than two. */
	static final long GOING_HOT_MS = 60_000L;
	/** How long forming the game party may take (members walking in to the leader) before it goes on with those in it. */
	static final long FORMING_MS = 30_000L;
	/** The least and the most time spent getting ready at the staging point (buffs, then HP and MP up). */
	static final long PREPARE_MIN_MS = 20_000L;
	static final long PREPARE_MAX_MS = 150_000L;
	/** Ready to pull once every living member has this much HP and MP (percent). */
	static final double READY_HP = 90.0;
	static final double READY_MP = 75.0;
	/** A fight with no boss HP going down for this long is given up. */
	static final long STALL_MS = 4L * 60_000L;
	/** How long the winners stay at the boss to pick up the drops. */
	static final long LOOT_MS = 40_000L;
	/** The boss HP percent drop that counts as progress. */
	static final double PROGRESS_STEP = 0.5;
	/** How far from the boss the party stands to get ready. */
	static final int STAGE_DISTANCE = 1100;

	/** What the runs need from the handoff. */
	interface Host
	{
		/** @return the live character of a hot bot, or null while it is not (yet) in the world */
		Player hotPlayer(long botId);

		/** Runs the work on a game thread. */
		void dispatch(Runnable work);

		/** @return how long a Scroll of Escape takes to cast */
		int escapeCastMs();
	}

	/** One live raid. */
	static final class Run
	{
		final int _bossId;
		final String _bossName;
		final Attackable _boss;
		final long _leaderId;
		final List<Long> _memberIds;
		final Point _stage;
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
		volatile Player _leader;
		final List<Player> _players = new ArrayList<>();
		final Set<Integer> _joined = ConcurrentHashMap.newKeySet(); // members the party AI drives (object ids)

		Run(int bossId, String bossName, Attackable boss, long leaderId, List<Long> memberIds, Point stage, long maxMs, long wall)
		{
			_bossId = bossId;
			_bossName = bossName;
			_boss = boss;
			_leaderId = leaderId;
			_memberIds = List.copyOf(memberIds);
			_stage = stage;
			_maxMs = maxMs;
			_stageAt = wall;
		}
	}

	private final Host _host;
	private final Map<Integer, Run> _runs = new ConcurrentHashMap<>();
	private final Set<Long> _raiding = ConcurrentHashMap.newKeySet();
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
	 */
	void configure(boolean on, int maxMinutes, int maxRuns)
	{
		_on = on;
		_maxMs = Math.max(1, maxMinutes) * 60_000L;
		_maxRuns = Math.max(1, maxRuns);
	}

	boolean on()
	{
		return _on;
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
	boolean begin(int bossId, String bossName, Attackable boss, long leaderId, List<Long> memberIds, Point stage)
	{
		final Run run = new Run(bossId, bossName, boss, leaderId, memberIds, stage, _maxMs, System.currentTimeMillis());
		if (_runs.putIfAbsent(bossId, run) != null)
		{
			return false;
		}
		_raiding.addAll(memberIds);
		LOGGER.info("LivingPopulation: hot raid on " + bossName + " (" + bossId + "): " + memberIds.size() + " bots go live at " + stage.x() + "," + stage.y() + "," + stage.z() + ".");
		return true;
	}

	/** @return how the boss's live raid stands: null when none runs, RUNNING while it is under way */
	Outcome result(int bossId)
	{
		final Run run = _runs.get(bossId);
		return (run == null) ? null : ((run._stageNow == Stage.DONE) ? run._outcome : Outcome.RUNNING);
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
				final List<Player> live = livePlayers(run);
				final boolean all = live.size() == run._memberIds.size();
				if (!all && ((wall - run._stageAt) < GOING_HOT_MS))
				{
					return;
				}
				if (live.size() < 2)
				{
					finish(run, Outcome.GONE, "only " + live.size() + " of " + run._memberIds.size() + " members could go live");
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
					leader = _host.hotPlayer(run._leaderId);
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
					if (!player.isInCombat())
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
					if (player.calculateDistance2D(new org.l2jmobius.gameserver.model.Location(run._stage.x(), run._stage.y(), run._stage.z())) > 1500)
					{
						phantoms.livingTeleport(player, run._stage.x() + org.l2jmobius.commons.util.Rnd.get(-120, 120), run._stage.y() + org.l2jmobius.commons.util.Rnd.get(-120, 120), run._stage.z()); // a member that was already live elsewhere
					}
				}
				run._leader = leader;
				run._players.clear();
				run._players.addAll(ordered);
				phantoms.livingFormParty(ordered);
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
					if (phantoms.livingPartyAi(player, () ->
					{
						// let go by the party AI (cooled, died out of reach): the life step picks it up again after the raid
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
				final int buffers = phantoms.livingRaidRebuff(leader); // every member casts its full kit on the party before the pull
				LOGGER.info("LivingPopulation: hot raid on " + run._bossName + ": party of " + (joined + 1) + " under " + leader.getName() + " formed, " + buffers + " members buff the party, then it gets ready.");
				nextStage(run, Stage.PREPARING, wall);
				return;
			}
			case PREPARING:
			{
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
					return;
				}
				final Player leader = run._leader;
				if ((leader == null) || leader.isDead())
				{
					finish(run, Outcome.GONE, "the party leader died before the pull");
					return;
				}
				final boolean tankPulls = phantoms.livingRaidPull(leader, run._boss);
				phantoms.livingRaidLead(leader, run._boss.getObjectId(), PHASE_FIGHT);
				run._pullAt = wall;
				run._progressAt = wall;
				run._bestHp = hpPercent(run._boss);
				LOGGER.info("LivingPopulation: hot raid on " + run._bossName + ": pull (" + (tankPulls ? "the party's tank pulls" : leader.getName() + " pulls") + "), boss at " + Math.round(run._bestHp) + "% HP" + (buffing ? ", buffs not all cast" : "") + (ready(run) ? "" : ", not everyone rested") + ".");
				nextStage(run, Stage.FIGHTING, wall);
				return;
			}
			case FIGHTING:
			{
				final Attackable boss = run._boss;
				if (boss.isDead() || !boss.isSpawned())
				{
					if (run._engaged)
					{
						PhantomManager.getInstance().livingRaidLead(run._leader, 0, PHASE_NONE); // its hunt takes the drops it is standing on
						LOGGER.info("LivingPopulation: hot raid on " + run._bossName + ": killed by the party in " + ((wall - run._pullAt) / 1000L) + " s.");
						nextStage(run, Stage.LOOTING, wall);
					}
					else
					{
						finish(run, Outcome.GONE, "the boss died before the party hurt it");
					}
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
					finish(run, Outcome.WON, "killed the boss and picked up the drops");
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
			if (player == null)
			{
				continue;
			}
			try
			{
				phantoms.livingRaidLead(player, 0, PHASE_NONE);
				org.l2jmobius.gameserver.managers.PhantomPartyManager.getInstance().leaveLivingBotParty(player);
				phantoms.livingLeaveParty(player);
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

	/** @return the live characters of the run's members that are in the world */
	private List<Player> livePlayers(Run run)
	{
		final List<Player> out = new ArrayList<>();
		for (long id : run._memberIds)
		{
			final Player player = _host.hotPlayer(id);
			if ((player != null) && !player.isDead())
			{
				out.add(player);
			}
		}
		return out;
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

	/** @return whether every living member has its HP and MP up */
	private static boolean ready(Run run)
	{
		for (Player player : run._players)
		{
			if (player.isDead())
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

	private static double hpPercent(Attackable boss)
	{
		return (100.0 * boss.getCurrentHp()) / Math.max(1.0, boss.getMaxHp());
	}

	private static int dead(Run run)
	{
		int dead = 0;
		for (Player player : run._players)
		{
			if (player.isDead())
			{
				dead++;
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
