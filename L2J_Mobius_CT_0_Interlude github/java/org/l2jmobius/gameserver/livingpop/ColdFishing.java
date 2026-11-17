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

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * A cold bot's fishing trip (user 2026-10-20: "add the ability for bots to fish"; fishing is a chance against hunting when it sets off), played cast by cast on the server's own
 * rules where they are plain numbers (Player.startFishing): the fish level from Fishing Expertise (learned every 3 levels, fishingSkillTree.xml), the fish group the Low Grade green
 * lure (6519) draws, a fish of that level and group (fishes.xml through the table), the 10 s before a bite can come, then the fight.
 * shortcut: the pumping and reeling game is not played: a cast lands its fish at {@link #CATCH_CHANCE} (MANUAL), and a fishing monster (fishingMonsters.xml, 5%) is a cast lost;
 * the wait for a bite is half the fish's start combat time and the fight its whole combat duration; the bot knows the fishing skills it may learn (their SP is not paid) and owns a rod.
 */
public final class ColdFishing
{
	/** The lure bots use (Green Colored Lure - Low Grade): one per cast. */
	public static final int LURE_ID = 6519;
	/** MANUAL: the share of casts whose fish is landed (the pumping and reeling game is not played). */
	public static final double CATCH_CHANCE = 0.75;
	/** fishingMonsters.xml: probability 5 at every level band. */
	public static final double MONSTER_CHANCE = 0.05;
	/** Player.startLookingForFishTask: the first bite check comes 10 s after the cast. */
	private static final long FIRST_BITE_MS = 10_000L;
	/** fishingSkillTree.xml: Fishing Expertise goes up to level 27. */
	private static final int MAX_EXPERTISE = 27;

	/** A fish as fishes.xml has it: what is caught and how long it takes. */
	public record Fish(int itemId, int startCombatSeconds, int combatSeconds)
	{
	}

	/** The fish of a level and group (FishData.getFish with the normal grade). */
	public interface Table
	{
		List<Fish> fish(int level, int group);
	}

	/**
	 * What a trip brought.
	 * @param caught fish item id to count
	 * @param casts lures used
	 * @param ms the time it took
	 */
	public record Trip(Map<Integer, Long> caught, int casts, long ms)
	{
		public long catches()
		{
			long total = 0;
			for (long count : caught.values())
			{
				total += count;
			}
			return total;
		}
	}

	private ColdFishing()
	{
	}

	/** @return the Fishing Expertise level a bot of this level may know (learned at 1, 4, 7 ... 79) */
	public static int expertise(int level)
	{
		return Math.max(1, Math.min(MAX_EXPERTISE, (level + 2) / 3));
	}

	/** Player.getRandomFishLvl: the expertise level half the time, one below 35%, one above 15%. */
	static int fishLevel(int expertise, Random random)
	{
		final int check = random.nextInt(100);
		if (check <= 50)
		{
			return expertise;
		}
		if (check <= 85)
		{
			return Math.max(1, expertise - 1);
		}
		return Math.min(MAX_EXPERTISE, expertise + 1);
	}

	/** Player.getRandomFishGroup for the green lures, normal grade. */
	static int group(Random random)
	{
		final int check = random.nextInt(100);
		return (check <= 54) ? 1 : (check <= 74) ? 0 : (check <= 94) ? 2 : 3;
	}

	/** A game day: a sixth of a real day (GameTimeTaskManager.IG_DAYS_PER_DAY = 6). */
	private static final long GAME_DAY_MS = (24L * 3600000L) / 6L;
	/** Its night, game 00:00 to 06:00 (GameTimeTaskManager: game hour under 6): the first quarter of each game day from local midnight. */
	private static final long GAME_NIGHT_MS = GAME_DAY_MS / 4L;

	/**
	 * The part of a stretch of time that falls in game daytime: the bots' lure (an ordinary lure) catches nothing at night on the
	 * server (Player.startFishing: only night lures catch at night, only ordinary lures by day), so a trip fishes only this part.
	 * @param start when the stretch starts (epoch ms, on the clock the bot lives on)
	 * @param ms how long it lasts
	 * @param midnight a local midnight (epoch ms): game days count from it, as GameTimeTaskManager's do
	 * @return the daytime ms in it
	 */
	public static long dayMs(long start, long ms, long midnight)
	{
		long day = 0L;
		long t = start;
		final long end = start + Math.max(0L, ms);
		while (t < end)
		{
			final long phase = Math.floorMod(t - midnight, GAME_DAY_MS);
			if (phase < GAME_NIGHT_MS)
			{
				t = Math.min(end, t + (GAME_NIGHT_MS - phase));
			}
			else
			{
				final long next = Math.min(end, t + (GAME_DAY_MS - phase));
				day += next - t;
				t = next;
			}
		}
		return day;
	}

	/**
	 * Fishes until the time is up or the lures run out.
	 * @param level the bot's level
	 * @param ms how long it fishes
	 * @param lures the lures it has
	 * @param table the fish
	 * @param random the dice
	 * @return the trip
	 */
	public static Trip trip(int level, long ms, int lures, Table table, Random random)
	{
		final Map<Integer, Long> caught = new LinkedHashMap<>();
		final int expertise = expertise(level);
		long spent = 0L;
		int casts = 0;
		while ((spent < ms) && (casts < lures))
		{
			final List<Fish> fish = table.fish(fishLevel(expertise, random), group(random));
			if ((fish == null) || fish.isEmpty())
			{
				break; // no fish of that kind in the data: the trip ends
			}
			final Fish one = fish.get(random.nextInt(fish.size()));
			casts++;
			spent += FIRST_BITE_MS + ((one.startCombatSeconds() * 1000L) / 2L) + (one.combatSeconds() * 1000L);
			if ((random.nextDouble() >= MONSTER_CHANCE) && (random.nextDouble() < CATCH_CHANCE))
			{
				caught.merge(one.itemId(), 1L, Long::sum);
			}
		}
		return new Trip(caught, casts, spent);
	}
}
