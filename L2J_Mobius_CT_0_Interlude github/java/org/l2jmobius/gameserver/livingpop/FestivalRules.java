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

import java.util.List;
import java.util.Set;

/**
 * The Festival of Darkness as a party of living bots plays it on paper. Pure (the director reads the server's festival into the arguments), so the
 * standalone test lane covers it. Every rule is a port, with its source:
 * <ul>
 * <li>who may enter ({@code Festival.java} case 1, bypass handler): a party of at least {@code AltFestivalMinPlayer} members whose highest level is within the bracket's
 * cap ({@code SevenSignsFestival.getMaxLevelForFestival}, {@code Party.getLevel} is the highest member level); a party of one side registers at that side's guide;</li>
 * <li>the fee ({@code FestivalGuide.java} constructor, case 2): one kind of stone, the whole count, paid by whoever presses it (a bot party pools its members' stones: a
 * player party can hand stones over before the payer presses it);</li>
 * <li>a score ({@code Festival.java} case 3, {@code FestivalMonster.doItemDrop}): every kill drops one Blood Offering, each worth
 * {@link #OFFERING_VALUE} points, handed to the witch at the end.</li>
 * </ul>
 * shortcut: the increased challenge and the chests are not played (the leader of a bot party never presses them), upgrade by adding their spawns to {@link #offerings}.
 */
public final class FestivalRules
{
	/** What one Blood Offering is worth (SevenSignsFestival.FESTIVAL_OFFERING_VALUE). */
	public static final int OFFERING_VALUE = 5;
	/** The brackets, lowest first (SevenSignsFestival.FESTIVAL_LEVEL_MAX_31 .. FESTIVAL_LEVEL_MAX_NONE). */
	public static final int BRACKETS = 5;
	/** The highest level each bracket takes (SevenSignsFestival.getMaxLevelForFestival); the last has none. */
	private static final int[] CAPS = { 31, 42, 53, 64, Integer.MAX_VALUE };
	/**
	 * The entry fee by bracket: blue, green, red stones (FestivalGuide.java:57-99, the Dawn and Dusk guides ask the same).
	 */
	private static final long[][] FEES =
	{
		{ 900, 540, 270 },
		{ 1500, 900, 450 },
		{ 3000, 1800, 900 },
		{ 4500, 2700, 1350 },
		{ 6000, 3600, 1800 }
	};
	/** The stones in the fee's order (SevenSignsRules.STONE_*). */
	private static final int[] STONES = { SevenSignsRules.STONE_BLUE, SevenSignsRules.STONE_GREEN, SevenSignsRules.STONE_RED };
	/** shortcut: a level standing in for the festival monsters of the bracket with no cap (the zone table has no festival monsters), upgrade with their real levels. */
	private static final double OPEN_BRACKET_MONSTER_LEVEL = 70.0;

	private FestivalRules()
	{
	}

	/**
	 * A party member as the rules see it.
	 * @param id the bot
	 * @param level its level
	 * @param cabal the side it is registered with ({@link SevenSignsRules#CABAL_NULL} for none)
	 * @param stones the seal stones it holds: blue, green, red
	 */
	public record Member(long id, int level, int cabal, long[] stones)
	{
	}

	/**
	 * A party that may enter and what it pays.
	 * @param oracle the side it enters for
	 * @param bracket the level bracket
	 * @param stone the stone item it pays in
	 * @param count the stones in all
	 * @param pay what each member pays, in the members' order
	 */
	public record Entry(int oracle, int bracket, int stone, long count, long[] pay)
	{
	}

	/**
	 * @param highestLevel the party's highest member level
	 * @return the lowest bracket that takes it (the stock check refuses a party above the bracket's cap)
	 */
	public static int bracketFor(int highestLevel)
	{
		for (int bracket = 0; bracket < BRACKETS; bracket++)
		{
			if (highestLevel <= CAPS[bracket])
			{
				return bracket;
			}
		}
		return BRACKETS - 1;
	}

	/**
	 * @param bracket the bracket
	 * @return the fee: blue, green and red stones, one kind of which is paid
	 */
	public static long[] fee(int bracket)
	{
		return FEES[Math.max(0, Math.min(BRACKETS - 1, bracket))].clone();
	}

	/**
	 * Splits a count between members that hold stones of one kind: each pays an equal share, a member short of it pays all it has and the rest is shared again.
	 * @param held what each member holds
	 * @param count the stones to pay
	 * @return what each pays, or null when they hold fewer than the count between them
	 */
	public static long[] split(long[] held, long count)
	{
		long total = 0;
		for (long have : held)
		{
			total += have;
		}
		if ((count < 0) || (total < count))
		{
			return null;
		}
		final long[] pay = new long[held.length];
		long left = count;
		while (left > 0)
		{
			int open = 0;
			for (int i = 0; i < held.length; i++)
			{
				if (pay[i] < held[i])
				{
					open++;
				}
			}
			final long share = Math.max(1L, left / open); // open > 0: the total covers the count
			for (int i = 0; (i < held.length) && (left > 0); i++)
			{
				final long take = Math.min(Math.min(share, held[i] - pay[i]), left);
				pay[i] += take;
				left -= take;
			}
		}
		return pay;
	}

	/**
	 * Whether a party may enter, and the fee it pays: every member registered with the same side, at least {@code minSize} of them, the highest level within a
	 * bracket's cap, and the members' stones between them cover the fee in one kind of stone (the first of blue, green, red that does).
	 * @param members the party
	 * @param minSize {@code AltFestivalMinPlayer}
	 * @return the entry, or null when the party may not enter or cannot pay
	 */
	public static Entry entry(List<Member> members, int minSize)
	{
		if ((members == null) || members.isEmpty() || (members.size() < Math.max(1, minSize)))
		{
			return null;
		}
		final int cabal = members.get(0).cabal();
		int highest = 0;
		for (Member member : members)
		{
			if (((member.cabal() != SevenSignsRules.CABAL_DAWN) && (member.cabal() != SevenSignsRules.CABAL_DUSK)) || (member.cabal() != cabal))
			{
				return null;
			}
			highest = Math.max(highest, member.level());
		}
		final int bracket = bracketFor(highest);
		final long[] fee = fee(bracket);
		for (int kind = 0; kind < STONES.length; kind++)
		{
			final long[] held = new long[members.size()];
			for (int i = 0; i < held.length; i++)
			{
				held[i] = Math.max(0L, members.get(i).stones()[kind]);
			}
			final long[] pay = split(held, fee[kind]);
			if (pay != null)
			{
				return new Entry(cabal, bracket, STONES[kind], fee[kind], pay);
			}
		}
		return null;
	}

	/**
	 * The Blood Offerings a party collects: its kills, one offering each. Its kill pace is its combined damage as the zone model rates it
	 * ({@link BotParties#killsPerMinute}), scaled down by the square of its level against the festival monsters' (a party under them kills slower and dies more), and cannot
	 * pass the monsters the arena has: the first group from the first spawn and the second from the second spawn, each spot spawning again after its respawn time.
	 * @param killsPerMinute the party's combined kills a minute
	 * @param averageLevel the party's average level
	 * @param bracket the bracket
	 * @param first the monsters of the first spawn ({@code SevenSignsFestival.monsterSpawns}[0])
	 * @param second the monsters of the second spawn ([1])
	 * @param festivalMs the festival's length ({@code AltFestivalLength})
	 * @param firstSpawnMs when the first group spawns ({@code AltFestivalFirstSpawn})
	 * @param secondSpawnMs when the second group spawns ({@code AltFestivalSecondSpawn})
	 * @return the offerings, 0 or more
	 */
	public static long offerings(double killsPerMinute, double averageLevel, int bracket, int first, int second, long festivalMs, long firstSpawnMs, long secondSpawnMs)
	{
		final double firstMinutes = Math.max(0L, festivalMs - firstSpawnMs) / 60_000.0;
		final double secondMinutes = Math.max(0L, festivalMs - secondSpawnMs) / 60_000.0;
		final double monsterLevel = (bracket >= (BRACKETS - 1)) ? OPEN_BRACKET_MONSTER_LEVEL : CAPS[bracket];
		final double ratio = Math.max(0.0, Math.min(1.0, averageLevel / monsterLevel));
		final double kills = Math.max(0.0, killsPerMinute) * ratio * ratio * firstMinutes;
		// A spot respawns after 60 seconds (the first group) or 30 (the second, FESTIVAL_DEFAULT_RESPAWN / 2): its monster plus one more each time.
		final double supply = (first * (1.0 + Math.floor(firstMinutes))) + (second * (1.0 + Math.floor(secondMinutes * 2.0)));
		return (long) Math.floor(Math.min(kills, supply));
	}

	/**
	 * The stock manager's guard ({@code SevenSignsFestival.FestivalManager.run}): a cycle only starts when the next period change is not due within it. With no
	 * schedule ({@code SevenSignsNoSchedule}) the period never changes on its own, so the guard does not apply (an admin or the priest closes the competition).
	 * @param noSchedule {@code SevenSignsNoSchedule}
	 * @param msToPeriodChange the ms until the period changes (meaningless without a schedule)
	 * @param cycleMs {@code AltFestivalCycleLength}
	 * @return whether a festival cycle may run
	 */
	public static boolean cycleFits(boolean noSchedule, long msToPeriodChange, long cycleMs)
	{
		return noSchedule || (msToPeriodChange >= cycleMs);
	}

	/**
	 * What a party is paid when its run ends (FestivalPayOnCompletion): the bracket's pool times its score over the best score of the cycle (the best, or better, takes
	 * the whole pool), shared by its members; what the members that are not there to be paid would have had stays in the pool.
	 * @param pool the Ancient Adena the bracket's accumulated bonus holds
	 * @param score the party's score
	 * @param best the best score of the bracket this cycle, either side (the party's own included or not)
	 * @param members the party's members
	 * @param recipients the members that are paid now
	 * @return each paid member's share, then what leaves the pool
	 */
	public static long[] completion(long pool, long score, long best, int members, int recipients)
	{
		if ((pool <= 0) || (score <= 0) || (members <= 0) || (recipients <= 0))
		{
			return new long[] { 0, 0 };
		}
		final long each = ((pool * score) / Math.max(score, best)) / members;
		return new long[] { each, each * Math.min(members, recipients) };
	}

	/**
	 * @param members a festival score's saved party, names joined with commas
	 * @param name a character's name
	 * @return whether the list holds exactly that name (a plain substring paid "Kai" for a party with "Kaito")
	 */
	public static boolean lists(String members, String name)
	{
		if ((members == null) || (name == null) || name.isEmpty())
		{
			return false;
		}
		for (String member : members.split(","))
		{
			if (member.equals(name))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * A member's share of a festival's accumulated bonus when the bonus is paid on request: the pool divided among the party members not yet paid, so every member
	 * gets an equal share and a repeat claim gets nothing.
	 * @param pool the festival's accumulated bonus left
	 * @param members the winning party, names joined with commas
	 * @param name the member who claims
	 * @param paid the members already paid this cycle
	 * @return the member's share, 0 when it was paid already
	 */
	public static int bonusShare(int pool, String members, String name, Set<String> paid)
	{
		if (paid.contains(name))
		{
			return 0;
		}
		int unpaid = 0;
		for (String member : members.split(","))
		{
			if (!paid.contains(member))
			{
				unpaid++;
			}
		}
		return pool / Math.max(1, unpaid);
	}

	/**
	 * @param offerings the Blood Offerings handed to the witch
	 * @return the score ({@code Festival.java} case 3)
	 */
	public static long score(long offerings)
	{
		return offerings * OFFERING_VALUE;
	}
}
