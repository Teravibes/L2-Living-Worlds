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
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;

/**
 * Pure rules for the real clans of living bots (specs/clans.md, Phase C1): who may found one, how many there are, the
 * rolls each clan carries, whom a leader recruits, and the book that keeps the rolls across restarts. The server's own
 * {@code Clan} does the founding and the membership; this holds only what the server has no place for.
 */
public final class ClanRules
{
	/** The server's founding level, {@code ClanTable.createClan} (ClanTable.java:181). */
	public static final int MIN_FOUNDER_LEVEL = 10;
	/** The server's name length, {@code ClanTable.createClan} (ClanTable.java:206-214). */
	public static final int NAME_MIN = 2;
	public static final int NAME_MAX = 16;
	/** The Interlude third classes (user decision 2). */
	public static final int FIRST_THIRD = 88;
	public static final int LAST_THIRD = 118;
	/** MANUAL (user decision 1): about one clan for this many bots. */
	public static final int BOTS_PER_CLAN = 100;
	/** MANUAL (user decisions 2b, 2c): the size and ambition choices, from the server limits. Sizes roll with equal weights. */
	public static final int[] SIZES = {15, 30, 40, 80};
	public static final int[] AMBITIONS = {2, 5, 7, 8};
	/** MANUAL (user decision 2c): the weights of the ambitions in percent, low to top. */
	static final int[] AMBITION_WEIGHTS = {40, 30, 20, 10};
	/** MANUAL (user decision 3): the tithe band in percent of income for each ambition. */
	public static final double[][] TITHE_BANDS = {{1, 2}, {3, 5}, {6, 8}, {9, 10}};

	/** MANUAL (user decision 3): the war stance and the weight of each in percent. */
	public enum Stance
	{
		PEACEFUL(70),
		AGGRESSIVE(25),
		BLOODTHIRSTY(5);

		final int _weight;

		Stance(int weight)
		{
			_weight = weight;
		}
	}

	private ClanRules()
	{
	}

	/**
	 * @param level the would-be founder's level
	 * @param clanId its clan, 0 for none
	 * @param createExpiry when its clan-create penalty ends, epoch milliseconds (0 for none)
	 * @param now the time
	 * @return whether the server would let it found a clan (ClanTable.java:181-192)
	 */
	public static boolean mayFound(int level, int clanId, long createExpiry, long now)
	{
		return (level >= MIN_FOUNDER_LEVEL) && (clanId == 0) && (now >= createExpiry);
	}

	/** @return whether the name is one the server accepts: letters and digits, 2 to 16 of them (ClanTable.java:200-214); uniqueness is the caller's */
	public static boolean validName(String name)
	{
		if ((name == null) || (name.length() < NAME_MIN) || (name.length() > NAME_MAX))
		{
			return false;
		}
		return name.chars().allMatch(Character::isLetterOrDigit);
	}

	/** @return whether the class is one of the 31 third classes */
	public static boolean isThird(int classId)
	{
		return (classId >= FIRST_THIRD) && (classId <= LAST_THIRD);
	}

	/**
	 * @param bots how many bots the population holds
	 * @return how many clans there should be: about one per {@link #BOTS_PER_CLAN}, never fewer than a leader for each third class
	 */
	public static int clanCount(int bots)
	{
		return Math.max((LAST_THIRD - FIRST_THIRD) + 1, bots / BOTS_PER_CLAN);
	}

	/** The items the server takes for clan levels 3, 4 and 5 (Clan.java:2584, 2599, 2614): Blood Mark, Alliance Manifesto, Seal of Aspiration. */
	public static final int[] CLAN_ITEMS = {1419, 3874, 3870};
	/**
	 * MANUAL (for the user to confirm): the tithe a bot pays a real player's clan. The server has no clan tax or tithe of its own
	 * (checked: only castle taxes), and a player's clan rolls nothing, so it is the middle band of the rolled ones (3 to 5 percent).
	 */
	public static final double PLAYER_CLAN_TITHE = 4.0;

	/** One clan's rolls: the members it aims for, the clan level it aims for, the share of members' income it asks, and its war stance. */
	public record Roll(int size, int ambition, double tithe, Stance stance)
	{
	}

	/**
	 * Rolls a clan (user decisions 2b, 2c, 3).
	 * @param random the dice
	 * @param req6 the members clan level 6 needs ({@code FeatureConfig.CLAN_LEVEL_6_REQUIREMENT})
	 * @param req7 the same for level 7
	 * @param req8 the same for level 8
	 * @return the rolls; the size is raised to the smallest one that can reach the ambition
	 */
	public static Roll roll(Random random, int req6, int req7, int req8)
	{
		final int ambitionIndex = weighted(random, AMBITION_WEIGHTS);
		final int ambition = AMBITIONS[ambitionIndex];
		final int size = fitSize(SIZES[random.nextInt(SIZES.length)], ambition, req6, req7, req8);
		final double[] band = TITHE_BANDS[ambitionIndex];
		final double tithe = Math.round((band[0] + (random.nextDouble() * (band[1] - band[0]))) * 100.0) / 100.0;
		final int[] stanceWeights = new int[Stance.values().length];
		for (Stance stance : Stance.values())
		{
			stanceWeights[stance.ordinal()] = stance._weight;
		}
		return new Roll(size, ambition, tithe, Stance.values()[weighted(random, stanceWeights)]);
	}

	/** @return the smallest size of {@link #SIZES} that is at least {@code size} and holds the members the ambition's clan level needs */
	public static int fitSize(int size, int ambition, int req6, int req7, int req8)
	{
		final int need = Math.max(size, (ambition >= 8) ? req8 : (ambition >= 7) ? req7 : (ambition >= 6) ? req6 : 0);
		for (int candidate : SIZES)
		{
			if (candidate >= need)
			{
				return candidate;
			}
		}
		return SIZES[SIZES.length - 1];
	}

	private static int weighted(Random random, int[] weights)
	{
		int total = 0;
		for (int weight : weights)
		{
			total += weight;
		}
		int pick = random.nextInt(total);
		for (int i = 0; i < weights.length; i++)
		{
			pick -= weights[i];
			if (pick < 0)
			{
				return i;
			}
		}
		return weights.length - 1;
	}

	/**
	 * A bot the director may use.
	 * @param id the bot's id
	 * @param level its level
	 * @param third the third class at the end of its class path
	 * @param zone where it hunts, null for none
	 */
	public record Candidate(long id, int level, int third, String zone)
	{
	}

	/**
	 * Picks the leaders for new clans: first one for every third class that has none, then the highest levels (user decision 2).
	 * @param eligible bots that may found a clan
	 * @param covered the third classes that already have a clan leader
	 * @param wanted how many clans are still wanted
	 * @return the chosen leaders; at least one per uncovered third class that has an eligible bot, even past {@code wanted}
	 */
	public static List<Candidate> chooseLeaders(List<Candidate> eligible, Set<Integer> covered, int wanted)
	{
		final List<Candidate> byLevel = new ArrayList<>(eligible);
		byLevel.sort(Comparator.comparingInt((Candidate c) -> -c.level()).thenComparingLong(Candidate::id));
		final List<Candidate> chosen = new ArrayList<>();
		final Set<Integer> taken = new HashSet<>(covered);
		for (Candidate candidate : byLevel)
		{
			if (isThird(candidate.third()) && taken.add(candidate.third()))
			{
				chosen.add(candidate);
			}
		}
		for (Candidate candidate : byLevel)
		{
			if (chosen.size() >= wanted)
			{
				break;
			}
			if (!chosen.contains(candidate))
			{
				chosen.add(candidate);
			}
		}
		return chosen;
	}

	/**
	 * @param leader the clan leader
	 * @param pool bots that may join
	 * @param count how many to take
	 * @return up to {@code count} bots, those in the leader's zone first and then the nearest in level
	 */
	public static List<Candidate> nearest(Candidate leader, List<Candidate> pool, int count)
	{
		final List<Candidate> sorted = new ArrayList<>(pool);
		sorted.sort(Comparator.<Candidate>comparingInt(c -> ((c.zone() != null) && Objects.equals(c.zone(), leader.zone())) ? 0 : 1).thenComparingInt(c -> Math.abs(c.level() - leader.level())).thenComparingLong(Candidate::id));
		return sorted.subList(0, Math.max(0, Math.min(count, sorted.size())));
	}

	/**
	 * @param target the members the clan aims for
	 * @param cap what the server lets its main pledge hold at its level ({@code Clan.getMaxNrOfMembers(0)})
	 * @param members the members it has
	 * @return how many more it may recruit
	 */
	public static int room(int target, int cap, int members)
	{
		return Math.max(0, Math.min(target, cap) - members);
	}

	/** What the server takes for a level-up: SP and adena from the leader, and one item (0 for none), Clan.levelUpClan, Clan.java:2557-2608. */
	public record Cost(long sp, long adena, int item)
	{
	}

	/**
	 * @param level the clan's level
	 * @return the server's cost to go up from it, or null when a level up needs clan reputation and members instead (level 5 and up: Phase C3)
	 */
	public static Cost levelCost(int level)
	{
		switch (level)
		{
			case 0:
			{
				return new Cost(20_000L, 650_000L, 0);
			}
			case 1:
			{
				return new Cost(100_000L, 2_500_000L, 0);
			}
			case 2:
			{
				return new Cost(350_000L, 0L, 1419); // Blood Mark
			}
			case 3:
			{
				return new Cost(1_000_000L, 0L, 3874); // Alliance Manifesto
			}
			case 4:
			{
				return new Cost(2_500_000L, 0L, 3870); // Seal of Aspiration
			}
			default:
			{
				return null;
			}
		}
	}

	/**
	 * @param level the clan's level
	 * @param ambition the level it aims for
	 * @param leaderSp the leader's SP
	 * @param treasury the adena in the clan warehouse
	 * @param holds whether the leader holds an item
	 * @return the cost to pay for the next level, or null when the clan is at its ambition, the next level needs reputation, or the leader or treasury cannot pay
	 */
	public static Cost levelUpCost(int level, int ambition, long leaderSp, long treasury, java.util.function.IntPredicate holds)
	{
		final Cost cost = (level < ambition) ? levelCost(level) : null;
		if ((cost == null) || (leaderSp < cost.sp()) || (treasury < cost.adena()) || ((cost.item() != 0) && !holds.test(cost.item())))
		{
			return null;
		}
		return cost;
	}

	/**
	 * @param income what a member earned
	 * @param tithe the clan's tithe in percent
	 * @param held the adena the member holds
	 * @return what it pays into the treasury: the share of its income, never more than it holds
	 */
	public static long tithe(long income, double tithe, long held)
	{
		return Math.max(0L, Math.min(held, (long) Math.floor((Math.max(0L, income) * tithe) / 100.0)));
	}

	/**
	 * @param sets the crest sets to pick from
	 * @param used the sets already worn by a clan
	 * @param random the dice
	 * @return a set no clan wears, or null when they are all used
	 */
	public static String pickCrest(List<String> sets, Set<String> used, Random random)
	{
		final List<String> free = new ArrayList<>();
		for (String set : sets)
		{
			if (!used.contains(set))
			{
				free.add(set);
			}
		}
		return free.isEmpty() ? null : free.get(random.nextInt(free.size()));
	}

	/**
	 * Gives the bots their clan from the server's own character rows, so membership survives a restart and a hot/cold change.
	 * @param bots the bots
	 * @param clanByChar character id to clan id, for the characters in a clan
	 */
	public static void restoreMembership(List<ColdBot> bots, Map<Long, Integer> clanByChar)
	{
		for (ColdBot bot : bots)
		{
			bot.setClanId((bot.getCharId() > 0) ? clanByChar.getOrDefault(bot.getCharId(), 0) : 0);
		}
	}

	/**
	 * @param botClanId the clan its row says
	 * @param memberIsThisPlayer whether the clan's member for it is linked to its live character
	 * @param playerClanId the clan its live character wears
	 * @return whether a hot character must be attached to its clan (it joined while cold, or was just loaded)
	 */
	public static boolean needsAttach(int botClanId, boolean memberIsThisPlayer, int playerClanId)
	{
		return (botClanId != 0) && (!memberIsThisPlayer || (playerClanId != botClanId));
	}

	/** Tithes and items on their way to the clans' warehouses, by clan id: added as members earn, drained at every snapshot. */
	public static final class Pending
	{
		private final Map<Integer, Long> _adena = new java.util.concurrent.ConcurrentHashMap<>();

		public void add(int clanId, long adena)
		{
			if (adena > 0L)
			{
				_adena.merge(clanId, adena, Long::sum);
			}
		}

		/** @return the adena waiting for one clan */
		public long waiting(int clanId)
		{
			return _adena.getOrDefault(clanId, 0L);
		}

		/** @return what waited, by clan id; the ledger is empty after */
		public Map<Integer, Long> drain()
		{
			final Map<Integer, Long> taken = new java.util.HashMap<>();
			for (Integer clanId : new ArrayList<>(_adena.keySet()))
			{
				final Long amount = _adena.remove(clanId);
				if ((amount != null) && (amount > 0L))
				{
					taken.put(clanId, amount);
				}
			}
			return taken;
		}
	}

	/** What the book keeps for a clan. */
	public record Entry(int clanId, Roll roll, String crest)
	{
	}

	/** The rolls and crest set of every clan the director made, by clan id; kept in a side file next to the snapshot. */
	public static final class Book
	{
		private final Map<Integer, Entry> _entries = new LinkedHashMap<>();
		private boolean _dirty;

		public synchronized void put(Entry entry)
		{
			_entries.put(entry.clanId(), entry);
			_dirty = true;
		}

		public synchronized void remove(int clanId)
		{
			_dirty |= _entries.remove(clanId) != null;
		}

		public synchronized Entry get(int clanId)
		{
			return _entries.get(clanId);
		}

		/** @return a snapshot of the entries: the game thread records hot foundings while the clan pass reads */
		public synchronized java.util.Collection<Entry> entries()
		{
			return List.copyOf(_entries.values());
		}

		public synchronized Set<String> crests()
		{
			final Set<String> result = new HashSet<>();
			for (Entry entry : _entries.values())
			{
				result.add(entry.crest());
			}
			return result;
		}

		public synchronized boolean dirty()
		{
			return _dirty;
		}

		/** Marks the book saved. Call it only after the text from {@link #encode} is safely on disk, holding the book's lock across both. */
		public synchronized void saved()
		{
			_dirty = false;
		}

		/** @return the book as text; it stays dirty until {@link #saved} */
		public synchronized String encode()
		{
			final StringBuilder text = new StringBuilder();
			for (Entry e : _entries.values())
			{
				text.append(e.clanId()).append('|').append(e.roll().size()).append('|').append(e.roll().ambition()).append('|').append(e.roll().tithe()).append('|').append(e.roll().stance().name()).append('|').append(e.crest()).append('\n');
			}
			return text.toString();
		}

		/** Reads what {@link #encode} wrote; a line it cannot read is skipped. */
		public synchronized void decode(String text)
		{
			_entries.clear();
			for (String line : text.split("\n"))
			{
				final String[] part = line.trim().split("\\|", -1);
				try
				{
					if (part.length == 6)
					{
						final int clanId = Integer.parseInt(part[0]);
						_entries.put(clanId, new Entry(clanId, new Roll(Integer.parseInt(part[1]), Integer.parseInt(part[2]), Double.parseDouble(part[3]), Stance.valueOf(part[4])), part[5]));
					}
				}
				catch (RuntimeException e)
				{
					// skipped: a damaged line costs that clan its rolls, never the rest
				}
			}
			_dirty = false;
		}
	}
}
