/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General
 * Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * The Dimensional Rift as a cold bot party runs it: the entry rules of the server (DimensionalRiftManager.start), the room jumps and their timers
 * (DimensionalRift). Pure: no engine classes; the server's settings come in as {@link Rules}.
 * shortcut: a cold rift run is fought on paper by RaidDirector (Kind.RIFT) as plain room waves; nothing walks the rift, so the room's chests (areas'
 * room 5 and 7), the invaders' skills and their respawns inside a room are not modeled.
 */
public final class DimensionalRifts
{
	/** DimensionalRiftManager.DIMENSIONAL_FRAGMENT_ITEM_ID: the item every member pays at entry. */
	public static final int FRAGMENT = 7079;
	/** The six areas (Recruit, Soldier, Officer, Captain, Commander, Hero). */
	public static final int TYPES = 6;
	/** Rooms per area, the last one the boss room (DimensionalRift.xml, dimensional_rift.sql). */
	public static final int ROOMS = 9;
	public static final int BOSS_ROOM = 9;
	/** The most members a party has (the server's party limit). */
	public static final int PARTY_MAX = 9;
	/** Anakazel of each area 1-6 (DimensionalRift.xml, room 9). */
	public static final List<Integer> BOSSES = List.of(25333, 25334, 25335, 25336, 25337, 25338);
	public static final List<String> NAMES = List.of("Recruit", "Soldier", "Officer", "Captain", "Commander", "Hero");
	/** Whether bots run the rift and go for fragments (module.ini BotDimensionalRift); a run already under way finishes. */
	private static volatile boolean _runs = true;

	public static void setRuns(boolean on)
	{
		_runs = on;
	}

	public static boolean runs()
	{
		return _runs;
	}

	/** The chance, at each director check, that a party able to enter an area does (the rift is rare: a party-level choice). */
	public static final double RUN_CHANCE = 0.05;

	/**
	 * The server's rift settings (General.ini).
	 * @param minParty RiftMinPartySize
	 * @param maxJumps MaxRiftJumps (the rooms a run visits)
	 * @param costs the Fragment cost of areas 1-6 (RecruitCost..HeroCost)
	 * @param spawnDelayMs RiftSpawnDelay: the wait in a room before its monsters spawn
	 * @param jumpMinSeconds AutoJumpsDelayMin
	 * @param jumpMaxSeconds AutoJumpsDelayMax
	 * @param bossMultiply BossRoomTimeMultiply
	 */
	public record Rules(int minParty, int maxJumps, List<Integer> costs, long spawnDelayMs, int jumpMinSeconds, int jumpMaxSeconds, double bossMultiply)
	{
	}

	private DimensionalRifts()
	{
	}

	/** @return the area 1-6 of an Anakazel, 0 for any other npc */
	public static int typeOf(int boss)
	{
		return BOSSES.indexOf(boss) + 1;
	}

	/** @return the level of the weakest invader of an area (30, 40 ... 80) */
	public static int lowestLevel(int type)
	{
		return (10 * type) + 20;
	}

	/** @return whether a bot of this level may go into the area: two levels below its weakest invader to seven above (the six bands meet without a gap) */
	public static boolean inBand(int type, int level)
	{
		return (level >= (lowestLevel(type) - 2)) && (level <= (lowestLevel(type) + 7));
	}

	/** @return the area 1-6 whose band holds this level, 0 for none (the six bands meet, so a level has at most one) */
	public static int bandOf(int level)
	{
		for (int type = 1; type <= TYPES; type++)
		{
			if (inBand(type, level))
			{
				return type;
			}
		}
		return 0;
	}

	/** @return whether a bot of this level is in a rift band, so it keeps the Fragments it holds (never sold) */
	public static boolean keepsFragments(int level)
	{
		return bandOf(level) > 0;
	}

	/** The runs of its area's cost a bot collects Fragments for before it stops (Q634). */
	public static final int KEEP_RUNS = 2;

	/** @return whether a bot of this level holding this many Fragments should go for more: it is in a band and holds less than {@link #KEEP_RUNS} runs of its area's cost */
	public static boolean wantsFragments(Rules rules, int level, long held)
	{
		final int type = bandOf(level);
		return (type > 0) && (held < ((long) KEEP_RUNS * cost(rules, type)));
	}

	/** @return the Fragments each member pays at entry (RecruitCost..HeroCost) */
	public static int cost(Rules rules, int type)
	{
		return rules.costs().get(type - 1);
	}

	/** @return the rooms a run visits: MaxRiftJumps when it is 1 to 8, else 4 (DimensionalRift.getMaxJumps) */
	public static int roomCount(Rules rules)
	{
		return ((rules.maxJumps() >= 1) && (rules.maxJumps() <= 8)) ? rules.maxJumps() : 4;
	}

	/** @return the fewest members that may enter (RiftMinPartySize, 2 to 9 as its setting says) */
	public static int minParty(Rules rules)
	{
		return Math.max(2, Math.min(PARTY_MAX, rules.minParty()));
	}

	/**
	 * @param level a bot's level
	 * @param fragments the Fragments it holds
	 * @return whether this bot alone could go into the area (its level in the band, the cost in its bag)
	 */
	public static boolean mayGo(Rules rules, int type, int level, long fragments)
	{
		return inBand(type, level) && (fragments >= cost(rules, type));
	}

	/**
	 * @param levels the members' levels
	 * @param fragments the Fragments each holds, in the same order
	 * @return whether the party may enter the area: at least the minimum size and no more than one party, every member in the band and holding the cost (the
	 *         server's party-leader, waiting-room and free-room checks are the director's)
	 */
	public static boolean canEnter(Rules rules, int type, int[] levels, long[] fragments)
	{
		if ((levels.length < minParty(rules)) || (levels.length > PARTY_MAX) || (levels.length != fragments.length))
		{
			return false;
		}
		for (int i = 0; i < levels.length; i++)
		{
			if (!mayGo(rules, type, levels[i], fragments[i]))
			{
				return false;
			}
		}
		return true;
	}

	/** @return the rooms of a run: roomCount distinct rooms of the nine, in the order visited (the server never repeats a room while it has another) */
	public static List<Integer> pickRooms(Rules rules, Random random)
	{
		final List<Integer> all = new ArrayList<>();
		for (int room = 1; room <= ROOMS; room++)
		{
			all.add(room);
		}
		Collections.shuffle(all, random);
		return List.copyOf(all.subList(0, Math.min(ROOMS, roomCount(rules))));
	}

	/** @return how long a party stays in the room before the jump: the middle of AutoJumpsDelayMin..Max, times BossRoomTimeMultiply in the boss room */
	public static long windowMs(Rules rules, int room)
	{
		final long mean = ((rules.jumpMinSeconds() + (long) rules.jumpMaxSeconds()) * 1000L) / 2L;
		return (room == BOSS_ROOM) ? Math.round(mean * rules.bossMultiply()) : mean;
	}

	/** @return the time the monsters of a room can be fought in: its window less the wait before they spawn */
	public static long fightWindowMs(Rules rules, int room)
	{
		return Math.max(0L, windowMs(rules, room) - rules.spawnDelayMs());
	}

	/** @return how long a run lasts: every room's window (the party is put out after the last jump timer) */
	public static long holdMs(Rules rules, List<Integer> rooms)
	{
		long sum = 0L;
		for (int room : rooms)
		{
			sum += windowMs(rules, room);
		}
		return sum;
	}

	/** @return the time the run's monsters can be fought in, all rooms together */
	public static long fightMs(Rules rules, List<Integer> rooms)
	{
		long sum = 0L;
		for (int room : rooms)
		{
			sum += fightWindowMs(rules, room);
		}
		return sum;
	}
}
