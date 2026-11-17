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
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.TreeSet;
import java.util.logging.Logger;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.config.NpcConfig;
import org.l2jmobius.gameserver.config.custom.ChampionMonstersConfig;
import org.l2jmobius.gameserver.managers.DayNightSpawnManager;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.WorldRegion;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.spawns.Spawn;
import org.l2jmobius.gameserver.taskmanagers.GameTimeTaskManager;

/**
 * The real world as the cold bot sim 4.0 sees it above speed 1 (SimSpeed). At 1x a cold kill is a real death ({@link ColdLoop#kill}) and the stock server
 * brings the monster back on the real clock. Above speed 1 the sim outruns that clock, so a cold kill is recorded in a {@link MonsterLedger} instead, dead
 * until the sim time the stock server would have respawned it, and the real monster is never touched. Every cold read of "is this monster alive, and
 * in the world" goes through {@link #dead} / {@link #listed} / {@link #alive}; speed 1 reads the real monster as before and never looks at the ledger.
 * <p>
 * What a real respawn also does, and what the ledger does about it when the monster comes back ({@link #revive}):
 * <ul>
 * <li>a territory spawn, or the random spawn setting, gives it a new place: the same {@link Spawn#respawnLocation} the stock respawn uses moves the real monster (exact);</li>
 * <li>the champion roll is made again by the stock rule ({@link Spawn#canBeChampion}) on the host's random (exact);</li>
 * <li>a day-only or night-only spawn: see {@link #tick} (the stock server deletes the group at the period's end and spawns it fresh at the next start; approximated);</li>
 * <li>random walk, HP, effects, script variables, minions: the real monster was never touched, so there is nothing to reset (monsters with minions or a leader are not
 * taken by cold bots at all).</li>
 * </ul>
 * Raid bosses and monsters with minions or a leader are not Spawn-respawned monsters: {@link #kill} kills them for real as before, and the caller owns their respawn.
 * The ledger runs on the resolver thread; a monster that comes back is changed on the game thread pool ({@link #sweep}).
 */
public final class ColdWorld
{
	private static final Logger LOGGER = Logger.getLogger(ColdWorld.class.getName());

	private static final MonsterLedger<Monster> LEDGER = new MonsterLedger<>();
	/** What the last {@link #tick} saw: whether the speed was above 1. */
	private static boolean _fast;
	/** The day-only (false) and night-only (true) spawns, by identity (Spawn.equals is the location); null while the speed is 1 (set up when it goes above 1 with ColdModel 4). */
	private static Map<Spawn, Boolean> _period;
	private static long _gameReference;
	/** The monsters of each world region at a sim time (the stepped clock is the same all tick), so a tick's searches walk a region once. */
	private static final Map<WorldRegion, List<Monster>> REGION_MONSTERS = new HashMap<>();
	private static long _regionsAt = Long.MIN_VALUE;

	private ColdWorld()
	{
	}

	/** @return whether the cold sim runs above speed 1, where it keeps monsters dead in the ledger */
	public static boolean fast()
	{
		return LivingClock.speed() > 1;
	}

	/**
	 * Once a resolver tick, before the cold bots hunt: notes a change of speed (logged once) and brings back the monsters whose time has come.
	 * @param four whether cold hunting is on the 4.0 model (the ledger is only used by it)
	 * @param catalog the zones, to name the ones a day/night spawn touches
	 * @param rng the host's random
	 */
	public static void tick(boolean four, ZoneCatalog catalog, Random rng)
	{
		final boolean fast = fast();
		if (fast != _fast)
		{
			_fast = fast;
			if (!fast)
			{
				final int held = LEDGER.clear();
				synchronized (REGION_MONSTERS)
				{
					REGION_MONSTERS.clear();
				}
				_period = null; // the next time the speed goes up it is set up and logged again
				if (four)
				{
					LOGGER.info("LivingPopulation: SimSpeed is 1 again: the sim-time monster ledger is cleared (" + held + " monsters it held dead are alive again: the real monsters were never killed above speed 1), and cold kills are real deaths once more.");
				}
			}
		}
		if (fast && four && (_period == null))
		{
			enter(catalog);
		}
		sweep(rng);
	}

	private static void enter(ZoneCatalog catalog)
	{
		final DayNightSpawnManager periods = DayNightSpawnManager.getInstance();
		_gameReference = GameTimeTaskManager.getInstance().getReferenceTime();
		final Map<Spawn, Boolean> map = new IdentityHashMap<>();
		int inWorld = 0;
		final java.util.Set<Integer> ids = new java.util.HashSet<>();
		for (Spawn spawn : periods.getDaySpawns())
		{
			map.put(spawn, Boolean.FALSE);
			inWorld += (spawn.getLastSpawn() != null) ? 1 : 0;
			ids.add(spawn.getTemplate().getId());
		}
		final int day = map.size();
		for (Spawn spawn : periods.getNightSpawns())
		{
			map.put(spawn, Boolean.TRUE);
			inWorld += (spawn.getLastSpawn() != null) ? 1 : 0;
			ids.add(spawn.getTemplate().getId());
		}
		_period = map;
		final TreeSet<String> zones = new TreeSet<>();
		if (catalog != null)
		{
			for (ZoneCatalog.Zone zone : catalog.zones())
			{
				for (ZoneCatalog.Monster type : zone.monsters())
				{
					if (ids.contains(type.npcId()))
					{
						zones.add(zone.name());
						break;
					}
				}
			}
		}
		LOGGER.info("LivingPopulation: cold hunting stays on the 4.0 model at " + LivingClock.speed() + "x: a cold kill is kept in a sim-time monster ledger (the real monster is not killed) and the monster is back when the stock server would respawn it "
			+ "(corpse time, the spawn's respawn delay, the task managers' polls; a territory spawn's new place and the champion roll are made again).");
		LOGGER.warning("LivingPopulation: approximate at " + LivingClock.speed() + "x: monsters already dead when the speed went up come back on the real clock, not the sim's.");
		if (map.isEmpty())
		{
			return;
		}
		LOGGER.warning("LivingPopulation: approximate at " + LivingClock.speed() + "x: " + day + " day-only and " + (map.size() - day) + " night-only spawns follow the sim's game clock (hour "
			+ SimGameClock.hour(LivingClock.now(), _gameReference) + " now), but the real world still holds only the group of the real game clock (" + inWorld + " of those spawns have a monster in the world now), so the other group cannot be hunted until the real clock brings it. "
			+ (zones.isEmpty() ? "No hunting zone lists one of them." : "Zones with such monsters: " + String.join(", ", zones) + "."));
	}

	/** @return whether it is game night for the cold sim: the real game clock's at speed 1, the sim game clock's above it (the cold hit chance reads it) */
	public static boolean isNight()
	{
		final GameTimeTaskManager clock = GameTimeTaskManager.getInstance();
		final boolean fast = fast();
		return SimGameClock.night(fast, clock.isNight(), fast ? LivingClock.now() : 0L, clock.getReferenceTime());
	}

	/** @return whether the monster is dead in the cold sim: a real corpse, or one the ledger holds dead */
	public static boolean dead(Npc npc)
	{
		return npc.isDead() || (fast() && LEDGER.dead(npc.getObjectId(), LivingClock.now()));
	}

	/**
	 * @return whether the monster is in the world's lists in the cold sim: not between a ledger kill's corpse decay and its respawn, and a day-only or night-only spawn's monster
	 *         only in its period of the sim's game clock
	 */
	public static boolean listed(Npc npc)
	{
		return !fast() || listed(npc, LivingClock.now());
	}

	static boolean listed(Npc npc, long now)
	{
		return LEDGER.listed(npc.getObjectId(), now) && !outOfPeriod(npc, now);
	}

	/** @return whether the monster stands in the cold sim's world and is alive: what a cold bot may count on being there */
	public static boolean alive(Npc npc)
	{
		return !dead(npc) && listed(npc);
	}

	private static boolean outOfPeriod(Npc npc, long now)
	{
		final Map<Spawn, Boolean> period = _period;
		if (period == null)
		{
			return false;
		}
		final Boolean night = period.get(npc.getSpawn());
		return (night != null) && (night != SimGameClock.isNight(now, _gameReference));
	}

	/**
	 * A cold kill: a real death at speed 1 (no reward from the server, its own respawn starts), above it an entry in the ledger. Both at the tick's time: the real kill is
	 * made when the span is computed, and the sim clock does not move inside a tick.
	 * @param monster the monster
	 * @param rng the host's random (the respawn delay and polls)
	 * @return true only when this call killed it: a monster a player killed first (or one whose death failed) pays the bot nothing
	 */
	public static boolean kill(Monster monster, Random rng)
	{
		if (!fast() || monster.isRaid() || monster.isRaidMinion() || monster.hasMinions() || (monster.getLeader() != null))
		{
			return realKill(monster);
		}
		if (dead(monster))
		{
			return false;
		}
		final long now = LivingClock.now();
		final Spawn spawn = monster.getSpawn();
		long corpseMs = monster.getTemplate().getCorpseTime() * 1000L;
		if (monster.isSpoiled() || monster.isSeeded())
		{
			corpseMs += NpcConfig.SPOILED_CORPSE_EXTEND_TIME * 1000L; // DecayTaskManager.add
		}
		long capAt = MonsterLedger.NEVER;
		long capTo = MonsterLedger.NEVER;
		final Boolean night = (_period == null) ? null : _period.get(spawn);
		if (night != null)
		{
			capAt = SimGameClock.periodEnd(now, _gameReference); // the stock server deletes the group when its period ends and spawns it fresh at the next start
			capTo = SimGameClock.nextStart(night, now, _gameReference);
		}
		LEDGER.kill(monster, monster.getObjectId(), now, corpseMs, (spawn != null) && spawn.isRespawnEnabled(), (spawn == null) ? 0 : spawn.getRespawnMinDelay(), (spawn == null) ? 0 : spawn.getRespawnMaxDelay(), capAt, capTo, rng);
		return true;
	}

	private static boolean realKill(Monster monster)
	{
		if (monster.isDead())
		{
			return false;
		}
		try
		{
			return monster.doDie(null);
		}
		catch (Exception e)
		{
			LOGGER.warning("ColdLoop: a cold kill of " + monster.getName() + " failed: " + e.getMessage());
			return false;
		}
	}

	/**
	 * Above speed 1, brings back the monsters whose sim time has come, each as the stock respawn would: a new place and a new champion roll. Cheap when none is
	 * due. The ledger is read here on the resolver thread; the monster and its stock spawn are changed on the game thread pool ({@link #respawnInPlace}), where the
	 * stock respawn changes them too, so the two never touch one spawn at once.
	 */
	static void sweep(Random rng)
	{
		if (!fast())
		{
			return;
		}
		final List<Monster> back = LEDGER.revive(LivingClock.now());
		for (Monster monster : back)
		{
			final boolean champion = rng.nextInt(100) < ChampionMonstersConfig.CHAMPION_FREQUENCY; // rolled here on the host's random (SimSeed), applied only where the stock rule allows it
			ThreadPool.execute(() -> respawnInPlace(monster, champion));
		}
		if (!back.isEmpty())
		{
			synchronized (REGION_MONSTERS)
			{
				REGION_MONSTERS.clear(); // some changed region
			}
		}
	}

	/**
	 * What a stock respawn does to a monster the ledger kept alive: the place {@link Spawn#respawnLocation} picks, shown to the clients that see it by a teleport, and the
	 * champion roll by the stock rule ({@link Spawn#canBeChampion}), shown by its info and full HP and MP as a fresh spawn has. A monster in a fight (a real player, a
	 * live bot or a script took it on meanwhile) is left as it is.
	 * @param monster the monster
	 * @param championRoll whether the champion roll came up
	 */
	private static void respawnInPlace(Monster monster, boolean championRoll)
	{
		try
		{
			final Spawn spawn = monster.getSpawn();
			if ((spawn == null) || !monster.isSpawned() || monster.isDead() || monster.isInCombat())
			{
				return; // gone from the world since (a day/night group the stock server removed), really killed meanwhile (its real respawn owns it), or fighting: left as it is
			}
			final Location where = spawn.respawnLocation(monster); // Spawn.initializeNpc's own pick: territory point, random spawn shift, geodata height
			final boolean champion = championRoll && spawn.canBeChampion(monster);
			final boolean wasChampion = monster.isChampion();
			monster.setChampion(champion);
			if ((where != null) && ((where.getX() != monster.getX()) || (where.getY() != monster.getY()) || (where.getZ() != monster.getZ())))
			{
				monster.teleToLocation(where); // moves it with its world region and tells the clients that see it
			}
			if (champion != wasChampion)
			{
				monster.setCurrentHpMp(monster.getMaxHp(), monster.getMaxMp()); // a champion's HP is the champion's, as at a stock spawn
				monster.broadcastInfo(); // the clients see the champion look come or go
			}
		}
		catch (Exception e)
		{
			LOGGER.warning("ColdLoop: bringing back " + monster.getName() + " from the monster ledger failed: " + e.getMessage());
		}
	}

	/**
	 * The monsters in a world region as of the sim time, kept for the tick: above speed 1 the sim clock is the same for every search in a tick, so the region is walked once
	 * (it holds every object in it, a monster among a hundred others). Callers still read each monster's own position and state live.
	 * @param region the region
	 * @param now the sim time
	 * @return its monsters
	 */
	static List<Monster> monstersIn(WorldRegion region, long now)
	{
		synchronized (REGION_MONSTERS)
		{
			if (now != _regionsAt)
			{
				REGION_MONSTERS.clear();
				_regionsAt = now;
			}
			List<Monster> monsters = REGION_MONSTERS.get(region);
			if (monsters == null)
			{
				monsters = new ArrayList<>();
				final Collection<WorldObject> objects = region.getVisibleObjects();
				for (WorldObject object : objects)
				{
					if (object instanceof Monster monster)
					{
						monsters.add(monster);
					}
				}
				REGION_MONSTERS.put(region, monsters);
			}
			return monsters;
		}
	}

	/** @return how many monsters the ledger holds dead (for the log) */
	public static int held()
	{
		return LEDGER.size();
	}
}
