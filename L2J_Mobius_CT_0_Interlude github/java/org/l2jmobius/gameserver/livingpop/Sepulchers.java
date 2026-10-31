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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The Four Sepulchers as a cold raid party runs them for Four Goblets (Q620): the entry rules of the script
 * (ai/areas/ImperialTomb/FourSepulchers/FourSepulchers.java tryEnter, L555-680) and the Sealed Box payout of the quest
 * (quests/Q00620_FourGoblets.java calculateBoxReward, L306-600). Pure: no engine classes.
 * shortcut: Q620 sepulcher runs are a temporary shortcut; the Four Sepulchers dungeon runner needs to be built later to replace it
 * (the rooms are fought on paper as plain waves by RaidDirector: no key chests, doors, victim, charms, poison zones or statue petrify).
 */
public final class Sepulchers
{
	/** FourSepulchers.java L223: the fewest party members that may enter. */
	public static final int PARTY_MEMBER_COUNT = 4;
	/** FourSepulchers.java L224: the minute of the hour entry opens (to the end of the hour, L584-589). */
	public static final int ENTRY_TIME = 55;
	/** FourSepulchers.java L225, L677: the minutes after entry when everyone is put out. */
	public static final int EVENT_TIME = 50;
	public static final int ENTRANCE_PASS = 7075;
	public static final int USED_PASS = 7261;
	public static final int CHAPEL_KEY = 7260;
	public static final int ANTIQUE_BROOCH = 7262;
	public static final int SEALED_BOX = 7255;
	/** Q00620_FourGoblets.java L294: a kill of a sepulcher monster gives a party member on the quest a Sealed Box on getRandom(10) < 3. */
	public static final double BOX_CHANCE = 0.3;
	/** Q00620_FourGoblets.java L75-78: the monsters whose kills roll the box (18120-18256). */
	public static final int BOX_MONSTER_MIN = 18120;
	public static final int BOX_MONSTER_MAX = 18256;
	/** The Halisha shadows (FourSepulchers.java L85-88) by sepulcher 1-4; the goblet of sepulcher n is item 7255 + n (L528-531). */
	public static final List<Integer> BOSSES = List.of(25346, 25342, 25339, 25349);

	/** What one Sealed Box gives on average (item id to count, adena 57), from the script's table; built once. */
	public static final Map<Integer, Double> BOX = boxTable();

	private Sepulchers()
	{
	}

	/** @return the sepulcher 1-4 of a Halisha shadow, 0 for any other npc */
	public static int sepulcherOf(int boss)
	{
		return BOSSES.indexOf(boss) + 1;
	}

	/** @return whether entry is open at this time: minute ENTRY_TIME to 59 of the hour (the script reads the minute the same way, L584) */
	public static boolean entryOpen(long now)
	{
		return ((now / 60_000L) % 60L) >= ENTRY_TIME;
	}

	/** @return the earliest time at or after {@code from} when entry is open */
	public static long nextEntry(long from)
	{
		if (entryOpen(from))
		{
			return from;
		}
		final long hour = (from / 3_600_000L) * 3_600_000L;
		return hour + (ENTRY_TIME * 60_000L);
	}

	/**
	 * The rooms start at the next full hour (SPAWN_MYSTERIOUS_CHEST, L592-593) and everyone is put out EVENT_TIME minutes after entry (L677).
	 * @param entry when the party entered
	 * @return the time from the first room to the put-out, in ms
	 */
	public static long fightLimitMs(long entry)
	{
		final long toHour = 3_600_000L - (entry % 3_600_000L);
		return Math.max(0L, (EVENT_TIME * 60_000L) - toHour);
	}

	/** @return the time the rooms start for a party that entered then (the next full hour) */
	public static long roomsStart(long entry)
	{
		return entry + (3_600_000L - (entry % 3_600_000L));
	}

	/**
	 * A run's times on the simulation's clock, worked out on the wall clock, as the script reads it (System.currentTimeMillis, L584): the simulation's clock
	 * (LivingClock) may stand apart from it (a saved offset, a faster run), so the entry minute, the rooms' start and the time the hall allows come from the
	 * wall clock and are carried over to the simulation's clock as spans.
	 * @param entryAt when the party enters (simulation clock)
	 * @param roomsAt when the rooms start (simulation clock)
	 * @param limitMs the time from the first room to the put-out
	 */
	public record Window(long entryAt, long roomsAt, long limitMs)
	{
		/**
		 * @param readyAt when the party is ready to start the rooms (simulation clock)
		 * @return the run's time before the put-out: a party ready after the rooms open starts them that much later, the put-out does not move
		 */
		public long leftMs(long readyAt)
		{
			return limitMs - Math.max(0L, readyAt - roomsAt);
		}
	}

	/**
	 * @param simNow the simulation's clock now
	 * @param wallNow the wall clock now
	 * @param simArrive when the party arrives (simulation clock)
	 * @return the run's times for a party arriving then
	 */
	public static Window window(long simNow, long wallNow, long simArrive)
	{
		final long wallEntry = nextEntry(wallNow + Math.max(0L, simArrive - simNow));
		final long entryAt = simNow + (wallEntry - wallNow);
		return new Window(entryAt, entryAt + (roomsStart(wallEntry) - wallEntry), fightLimitMs(wallEntry));
	}

	/**
	 * @param bags the members' quest bags (each has Q620 started: it is on the quest's raid stop)
	 * @return whether the party may enter: at least PARTY_MEMBER_COUNT members (L577), every one with an Entrance Pass (L604)
	 * shortcut: the script's weight check (L610: the leader's getWeightPenalty() >= 3, 80% of its weight limit, refuses entry) is not modelled; a bot picks
	 * up field loot only within BotItemsLoadPercent of its limit (50 by default, below that 80%), so it can matter only when that setting is 80 or more, or
	 * when raid loot and quest items (taken in over the limit until its next town visit) or its gear and supplies alone weigh that much; upgrade with the
	 * Four Sepulchers runner (which walks the real entry).
	 */
	public static boolean canEnter(List<Map<Integer, Integer>> bags)
	{
		return (bags.size() >= PARTY_MEMBER_COUNT) && bags.stream().allMatch(bag -> bag.getOrDefault(ENTRANCE_PASS, 0) > 0);
	}

	/**
	 * What entry takes from a member (L666-671): one Entrance Pass, every Chapel Key, and gives a Used Grave Pass unless it holds an Antique Brooch.
	 * @return the bag after entry
	 */
	public static Map<Integer, Integer> enter(Map<Integer, Integer> bag)
	{
		final Map<Integer, Integer> out = new HashMap<>(bag);
		final int passes = out.getOrDefault(ENTRANCE_PASS, 0) - 1;
		if (passes > 0)
		{
			out.put(ENTRANCE_PASS, passes);
		}
		else
		{
			out.remove(ENTRANCE_PASS);
		}
		out.remove(CHAPEL_KEY);
		if (!out.containsKey(ANTIQUE_BROOCH))
		{
			out.merge(USED_PASS, 1, Integer::sum);
		}
		return out;
	}

	/**
	 * Boxes opened at their expected payout: each item's count is the boxes times what a box gives on average, the fraction given by a roll, so the
	 * mean is kept exactly (adena the same way).
	 * @param boxes how many boxes (may be fractional: an expected count)
	 * @return the items
	 */
	public static Map<Integer, Long> openBoxes(double boxes, Random random)
	{
		final Map<Integer, Long> out = new HashMap<>();
		for (Map.Entry<Integer, Double> e : BOX.entrySet())
		{
			final double mean = boxes * e.getValue();
			final long count = (long) Math.floor(mean) + ((random.nextDouble() < (mean - Math.floor(mean))) ? 1L : 0L);
			if (count > 0L)
			{
				out.put(e.getKey(), count);
			}
		}
		return out;
	}

	/** One line of the box table: within a branch (1 in 5, L309), a roll of {@code chance} in 1000, then an item by the cumulative thresholds. */
	private static void roll(Map<Integer, Double> out, int chance, int[][] table)
	{
		int from = 0;
		for (int[] row : table) // {upper bound of getRandom(1000), item, count}
		{
			out.merge(row[1], 0.2 * (chance / 1000.0) * ((row[0] - from) / 1000.0) * row[2], Double::sum);
			from = row[0];
		}
	}

	private static Map<Integer, Double> boxTable()
	{
		final Map<Integer, Double> out = new HashMap<>();
		out.put(57, 0.2 * 10000); // rnd 0: 10,000 adena (L310-314)
		// rnd 1 (L315-396)
		roll(out, 848, new int[][] { { 43, 1884, 42 }, { 66, 1895, 36 }, { 184, 1876, 4 }, { 250, 1881, 6 }, { 287, 5549, 8 }, { 484, 1874, 1 }, { 681, 1889, 1 }, { 799, 1877, 1 }, { 902, 1894, 1 }, { 1000, 4043, 1 } });
		roll(out, 323, new int[][] { { 335, 1888, 1 }, { 556, 4040, 1 }, { 725, 1890, 1 }, { 872, 5550, 1 }, { 962, 1893, 1 }, { 986, 4046, 1 }, { 1000, 4048, 1 } });
		// rnd 2 (L397-478)
		roll(out, 847, new int[][] { { 148, 1878, 8 }, { 175, 1882, 24 }, { 273, 1879, 4 }, { 322, 1880, 6 }, { 357, 1885, 6 }, { 554, 1875, 1 }, { 685, 1883, 1 }, { 803, 5220, 1 }, { 901, 4039, 1 }, { 1000, 4044, 1 } });
		roll(out, 251, new int[][] { { 350, 1887, 1 }, { 587, 4042, 1 }, { 798, 1886, 1 }, { 922, 4041, 1 }, { 966, 1892, 1 }, { 996, 1891, 1 }, { 1000, 4047, 1 } });
		// rnd 3 (L479-516)
		roll(out, 31, new int[][] { { 223, 730, 1 }, { 893, 948, 1 }, { 1000, 960, 1 } });
		roll(out, 5, new int[][] { { 202, 729, 1 }, { 928, 947, 1 }, { 1000, 959, 1 } });
		// rnd 4 (L517-600)
		roll(out, 329, new int[][] { { 88, 6698, 1 }, { 185, 6699, 1 }, { 238, 6700, 1 }, { 262, 6701, 1 }, { 292, 6702, 1 }, { 356, 6703, 1 }, { 420, 6704, 1 }, { 482, 6705, 1 }, { 554, 6706, 1 }, { 576, 6707, 1 }, { 640, 6708, 1 }, { 704, 6709, 1 }, { 777, 6710, 1 }, { 799, 6711, 1 }, { 863, 6712, 1 }, { 927, 6713, 1 }, { 1000, 6714, 1 } });
		roll(out, 54, new int[][] { { 100, 6688, 1 }, { 198, 6689, 1 }, { 298, 6690, 1 }, { 398, 6691, 1 }, { 499, 7579, 1 }, { 601, 6693, 1 }, { 703, 6694, 1 }, { 801, 6695, 1 }, { 902, 6696, 1 }, { 1000, 6697, 1 } });
		return Map.copyOf(out);
	}
}
