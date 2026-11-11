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
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * The rules of a living clan's part in a siegeable clan hall (pure, no game types): which halls, who may register, which rows of the hall's guards stand
 * in the boss's room, and who takes the hall when several clans clear the boss. The server's own registration rules are kept by CHSiegeManager.
 */
public final class HallSieges
{
	/** Fortress of Resistance (kill Bloody Lord Nurka). */
	public static final int FORTRESS_OF_RESISTANCE = 21;
	/** Devastated Castle (kill Gustav). */
	public static final int DEVASTATED_CASTLE = 34;
	/** Fortress of the Dead (kill Lidia von Hellmann; the siege starts at night). */
	public static final int FORTRESS_OF_DEAD = 64;
	/** Bandit Stronghold (flag war). */
	public static final int BANDIT_STRONGHOLD = 35;
	/** Wild Beast Reserve (flag war). */
	public static final int BEAST_FARM = 63;
	/** Rainbow Springs Chateau (the arena mini-game). */
	public static final int RAINBOW_SPRINGS = 62;
	/** Rainbow Springs' war decree: the ticket a clan leader hands in to register, and the clan's bid (more decrees rank higher). Fishing in Goddard gives it; nothing a bot does does. */
	public static final int WAR_DECREE = 8034;
	/** The Hot Springs Gourd a Rainbow Springs clan must break in its arena; on paper the clan's fight against one stands for the mini-game. */
	public static final int GOURD = 35588;
	/** Rainbow Springs lets four clans into its arenas (the script's cap), each with a party of at least five. */
	public static final int GAME_MAX = 4;
	/** The members a Rainbow Springs clan needs (the messenger's rule). */
	public static final int GAME_MIN_MEMBERS = 5;
	/** A flag war takes at most this many clans (the messenger's own cap). */
	public static final int FLAG_MAX = 5;
	/** A flag war with fewer clans is called off for lack of interest (the script's own rule). */
	public static final int FLAG_MIN = 2;
	/** The adena the messenger's fee route takes from the clan leader (the quest-item route, Q504 / Q655, is not played by bots). */
	public static final long FLAG_FEE = 200_000L;
	/** The guards of the hall that stand within this of the boss's spawn fight with him (MANUAL: his room; the rest are met on the way, not on paper). */
	public static final double ROOM_RADIUS = 1000.0;

	private HallSieges()
	{
	}

	/** @return whether living clans take part in this hall (the boss-kill halls, the flag wars and Rainbow Springs Chateau) */
	public static boolean supported(int hallId)
	{
		return bossHall(hallId) || flagWar(hallId) || game(hallId);
	}

	/** @return whether the hall's siege is the Rainbow Springs mini-game */
	public static boolean game(int hallId)
	{
		return hallId == RAINBOW_SPRINGS;
	}

	/**
	 * @param hallId the hall
	 * @return the most clans bots fill in the hall's registration: one place less than the hall has, so a real clan always has one (no cap in the boss halls)
	 */
	public static int maxBots(int hallId)
	{
		return flagWar(hallId) ? (FLAG_MAX - 1) : game(hallId) ? (GAME_MAX - 1) : Integer.MAX_VALUE;
	}

	/**
	 * Takes a cost, runs the registration, and gives the cost back when it did not register or threw.
	 * @param adjust changes what the payer holds by this much (negative: takes)
	 * @param register the registration
	 * @param cost what it costs
	 * @return whether the registration went through
	 */
	public static boolean enroll(java.util.function.LongConsumer adjust, java.util.function.BooleanSupplier register, long cost)
	{
		boolean charged = false;
		boolean registered = false;
		try
		{
			adjust.accept(-cost);
			charged = true;
			registered = register.getAsBoolean();
			return registered;
		}
		finally
		{
			if (charged && !registered)
			{
				adjust.accept(cost);
			}
		}
	}

	/**
	 * @param hallId the hall
	 * @param bid what the hall's list keeps of the clan's payment (Rainbow Springs: its decrees)
	 * @return what a withdrawing clan's leader gets back: a flag war's fee is a fixed sum, Rainbow Springs' bid is the decrees it handed in
	 */
	public static long refund(int hallId, long bid)
	{
		return flagWar(hallId) ? FLAG_FEE : Math.max(0L, bid);
	}

	/**
	 * @param began when the siege began (the first pass that saw it running: a hall may wait for night, so not its date)
	 * @param length the hall's siege length
	 * @param now now
	 * @return how long the siege still has, at least 1
	 */
	public static long siegeLeft(long began, long length, long now)
	{
		return Math.max(1L, (began + length) - now);
	}

	/**
	 * @param decrees clan id to the war decrees it handed in
	 * @param slots the arenas
	 * @return the clans that take the arenas: the most decrees first, the lower clan id on a tie, each once
	 */
	public static List<Integer> topClans(Map<Integer, Integer> decrees, int slots)
	{
		final List<Integer> ranked = new ArrayList<>();
		for (Map.Entry<Integer, Integer> entry : decrees.entrySet())
		{
			if (entry.getValue() > 0)
			{
				ranked.add(entry.getKey());
			}
		}
		ranked.sort((a, b) -> (decrees.get(a).equals(decrees.get(b))) ? Integer.compare(a, b) : Integer.compare(decrees.get(b), decrees.get(a)));
		return new ArrayList<>(ranked.subList(0, Math.min(slots, ranked.size())));
	}

	/** @return whether the hall's siege ends with a boss's death */
	public static boolean bossHall(int hallId)
	{
		return (hallId == FORTRESS_OF_RESISTANCE) || (hallId == DEVASTATED_CASTLE) || (hallId == FORTRESS_OF_DEAD);
	}

	/** @return whether the hall's siege is a flag war (each clan's ally warrior stands for the clan; the last clan with its warrior takes the hall) */
	public static boolean flagWar(int hallId)
	{
		return (hallId == BANDIT_STRONGHOLD) || (hallId == BEAST_FARM);
	}

	/** @return the boss whose death ends the hall's siege (Gustav, Bloody Lord Nurka, Lidia), 0 for a hall with none */
	public static int boss(int hallId)
	{
		return (hallId == DEVASTATED_CASTLE) ? 35410 : (hallId == FORTRESS_OF_RESISTANCE) ? 35375 : (hallId == FORTRESS_OF_DEAD) ? 35629 : 0;
	}

	/** @return the five ally warriors a clan picks from in a flag war (the script's ALLY_1 to ALLY_5), none for another hall */
	public static int[] allies(int hallId)
	{
		final int first = (hallId == BANDIT_STRONGHOLD) ? 35428 : (hallId == BEAST_FARM) ? 35618 : 0;
		return (first == 0) ? new int[0] : new int[]
		{
			first,
			first + 1,
			first + 2,
			first + 3,
			first + 4
		};
	}

	/** What a flag war does after a clan's warrior fell. */
	public enum FlagStep
	{
		/** Goes on. */
		NONE,
		/** The owner and one challenger are all that is left: the final, after a break. */
		FINAL,
		/** One clan is left with its warrior: it takes the hall, and the server's end reopens the registration. */
		WIN
	}

	/**
	 * Retail flag-war rules as the script plays them: the last clan with its warrior wins in either round; with an owner, round one goes on until only the owner and one
	 * challenger are left, and then they fight the final; with no owner, or the owner gone, the last clan wins.
	 * @param left the clans left
	 * @param firstRound whether round one is under way
	 * @param ownerLeft whether the hall's owner is among them
	 * @return the step
	 */
	public static FlagStep flagStep(int left, boolean firstRound, boolean ownerLeft)
	{
		if (left <= 0)
		{
			return FlagStep.NONE;
		}
		if (left == 1)
		{
			return FlagStep.WIN;
		}
		return (firstRound && (left == 2) && ownerLeft) ? FlagStep.FINAL : FlagStep.NONE;
	}

	/**
	 * @param hasOwner whether the hall has an owner
	 * @param clans the clans at the start
	 * @param ownerIn whether the owner is among them
	 * @return whether the siege opens with round one (an owner and one challenger go straight to the final)
	 */
	public static boolean flagFirstRound(boolean hasOwner, int clans, boolean ownerIn)
	{
		return !(hasOwner && (clans == 2) && ownerIn);
	}

	/**
	 * @param royal the hall's royal flag npc id (the owner's); the five red flags follow it
	 * @param owner whether the clan is the owner
	 * @param held the flags the registered clans hold
	 * @return the flag: the royal one for the owner, else the first red one nobody holds, 0 when all five are held (stock gave the royal id plus the list's size, so the
	 *         first challenger got the royal flag)
	 */
	public static int flagNumber(int royal, boolean owner, java.util.Collection<Integer> held)
	{
		if (owner)
		{
			return royal;
		}
		for (int red = royal + 1; red <= (royal + FLAG_MAX); red++)
		{
			if (!held.contains(red))
			{
				return red;
			}
		}
		return 0;
	}

	/**
	 * @param royal the hall's royal flag npc id
	 * @param flag the clan's flag
	 * @param firstRound whether round one is under way
	 * @param owner whether the clan is the owner
	 * @return the place its warrior stands at (FLAG_COORDS): round one a challenger at its red flag's place 0 to 4 and the owner at 5; the final the owner at 5 and the challenger at 6
	 */
	public static int flagPlace(int royal, int flag, boolean firstRound, boolean owner)
	{
		return firstRound ? ((flag == royal) ? 5 : (flag - royal - 1)) : (owner ? 5 : 6);
	}

	/**
	 * @param hallId the hall
	 * @param taken the allies the registered clans hold already (the server lets two clans share one, and then killing it removes both)
	 * @return the first ally nobody holds, 0 when all are held
	 */
	public static int pickAlly(int hallId, java.util.Collection<Integer> taken)
	{
		for (int ally : allies(hallId))
		{
			if (!taken.contains(ally))
			{
				return ally;
			}
		}
		return 0;
	}

	/**
	 * @param attackers the clans registered
	 * @param leaderAdena what the clan's leader holds
	 * @return whether a flag war has a place for another clan and its leader can pay the fee
	 */
	public static boolean flagRoom(int attackers, long leaderAdena)
	{
		return (attackers < FLAG_MAX) && (leaderAdena >= FLAG_FEE);
	}

	/** The answers of {@link #allyChoice}. */
	public static final int ALLY_OK = 0;
	/** Not one of the hall's five. */
	public static final int ALLY_UNKNOWN = 1;
	/** Another clan, real or living, holds it. */
	public static final int ALLY_TAKEN = 2;

	/**
	 * A flag-war clan's pick of ally, one clan to an ally (stock let two clans hold one, and then killing it removed both). Real clans and bots choose through this,
	 * under the one lock the registration holds.
	 * @param choices the hall's five allies
	 * @param held clan id to its ally (0 for none), every registered clan
	 * @param clanId the clan choosing (it may pick again what it holds)
	 * @param ally the ally
	 * @return {@link #ALLY_OK}, {@link #ALLY_UNKNOWN} or {@link #ALLY_TAKEN}
	 */
	public static int allyChoice(int[] choices, Map<Integer, Integer> held, int clanId, int ally)
	{
		boolean known = false;
		for (int choice : choices)
		{
			known |= choice == ally;
		}
		if (!known)
		{
			return ALLY_UNKNOWN;
		}
		for (Map.Entry<Integer, Integer> other : held.entrySet())
		{
			if ((other.getKey() != clanId) && (other.getValue() == ally))
			{
				return ALLY_TAKEN;
			}
		}
		return ALLY_OK;
	}

	/**
	 * @param clanAllies the ally of each clan on the field (npc id, 0 for none chosen)
	 * @param clanIndex the clan whose rivals are wanted
	 * @return the rivals' warriors as a wave (npc id to count): the clan's paper fight in a flag war. Clans with no ally have no warrior to kill.
	 */
	public static Map<Integer, Integer> rivals(List<Integer> clanAllies, int clanIndex)
	{
		final Map<Integer, Integer> wave = new LinkedHashMap<>();
		for (int i = 0; i < clanAllies.size(); i++)
		{
			if ((i != clanIndex) && (clanAllies.get(i) > 0))
			{
				wave.merge(clanAllies.get(i), 1, Integer::sum);
			}
		}
		return wave;
	}

	/**
	 * @param clanLevel the clan's level
	 * @param minLevel the hall's minimum clan level (ConquerableHallSiege.ini MinClanLevel)
	 * @param realClanHere a real player's clan is registered for the hall
	 * @param realOwner a real player's clan owns the hall (it is registered at once when the registration closes)
	 * @return whether a living clan registers: the level, and nobody real in the hall's siege (no paper win over real players)
	 */
	public static boolean mayRegister(int clanLevel, int minLevel, boolean realClanHere, boolean realOwner)
	{
		return (clanLevel >= minLevel) && !realClanHere && !realOwner;
	}

	/**
	 * @param rows the hall's guards as {npc id, x, y}
	 * @param bossId the boss
	 * @param privates the boss's own privates (npc id to count, from its template)
	 * @return the boss's wave (npc id to count): the boss, his privates, and every guard row within {@link #ROOM_RADIUS} of the boss's row (none when the boss
	 *         is not in the rows, as Nurka is spawned by his script)
	 */
	public static Map<Integer, Integer> room(List<int[]> rows, int bossId, Map<Integer, Integer> privates)
	{
		final Map<Integer, Integer> wave = new LinkedHashMap<>();
		wave.put(bossId, 1);
		privates.forEach((id, count) -> wave.merge(id, count, Integer::sum));
		for (int[] boss : rows)
		{
			if (boss[0] != bossId)
			{
				continue;
			}
			for (int[] row : rows)
			{
				if ((row[0] != bossId) && (Math.hypot(row[1] - boss[1], row[2] - boss[2]) <= ROOM_RADIUS))
				{
					wave.merge(row[0], 1, Integer::sum);
				}
			}
			break;
		}
		return wave;
	}

	/** A clan that fought the boss on paper: its chance to kill him and how long that takes. */
	public record Entry(int clanId, double winChance, double killSeconds)
	{
	}

	/**
	 * Who takes the hall: each clan kills the boss at its chance; of those that do, the fastest takes the hall (the boss dies once, and the clan that did the
	 * most to him gets the hall: the server's rule, with the quickest kill standing for the most damage). The lower clan id breaks a tie.
	 * shortcut: the clans do not hurt each other or share the boss's HP on paper; upgrade by playing them against each other as castle sieges do.
	 * @param entries the clans
	 * @param dice the dice
	 * @return the clan id, or 0 when none kills the boss (the siege ends in a draw)
	 */
	public static int winner(List<Entry> entries, Random dice)
	{
		final List<Entry> killers = new ArrayList<>();
		for (Entry entry : entries)
		{
			if (dice.nextDouble() < entry.winChance())
			{
				killers.add(entry);
			}
		}
		Entry best = null;
		for (Entry entry : killers)
		{
			if ((best == null) || (entry.killSeconds() < best.killSeconds()) || ((entry.killSeconds() == best.killSeconds()) && (entry.clanId() < best.clanId())))
			{
				best = entry;
			}
		}
		return (best == null) ? 0 : best.clanId();
	}

	/**
	 * A clan held at a paper hall siege, as saved: its members, their experience shares {exp on a win, SP on a win, exp on a loss, SP on a loss}, and the fight
	 * numbers the siege's end needs.
	 */
	public record SavedHeld(int clanId, List<Long> members, Map<Long, long[]> exp, double buffSeconds, double killSeconds, double lostSeconds, double deathChance, int wipes, long tankId)
	{
	}

	/** A paper hall siege under way, as saved: the hall, when its members come home, the clan that takes it (0: a draw), their town, and the clans held. */
	public record SavedRun(int hallId, String hallName, long endAt, int winnerId, String town, List<SavedHeld> held)
	{
	}

	/** @return the sieges as text: a "hall" line per siege and a "hallheld" line per clan, tab separated (appended to the castle sieges' file) */
	public static String encodeRuns(List<SavedRun> runs)
	{
		final StringBuilder out = new StringBuilder();
		for (SavedRun run : runs)
		{
			out.append(String.join("\t", "hall", String.valueOf(run.hallId()), clean(run.hallName()), String.valueOf(run.endAt()), String.valueOf(run.winnerId()), clean(run.town()))).append('\n');
			for (SavedHeld held : run.held())
			{
				final StringBuilder members = new StringBuilder();
				for (long id : held.members())
				{
					members.append((members.length() == 0) ? "" : ",").append(id);
				}
				final StringBuilder exp = new StringBuilder();
				for (Map.Entry<Long, long[]> e : held.exp().entrySet())
				{
					exp.append((exp.length() == 0) ? "" : ",").append(e.getKey());
					for (long v : e.getValue())
					{
						exp.append(':').append(v);
					}
				}
				out.append(String.join("\t", "hallheld", String.valueOf(run.hallId()), String.valueOf(held.clanId()), members.toString(), exp.toString(), String.valueOf(held.buffSeconds()), String.valueOf(held.killSeconds()), String.valueOf(held.lostSeconds()), String.valueOf(held.deathChance()), String.valueOf(held.wipes()), String.valueOf(held.tankId()))).append('\n');
			}
		}
		return out.toString();
	}

	/**
	 * @param text what {@link #encodeRuns} wrote, among other lines (skipped)
	 * @return the sieges in file order; a line that does not read costs that siege or that clan, never the rest; a siege with no clan line has no clans
	 */
	public static List<SavedRun> decodeRuns(String text)
	{
		final Map<Integer, String[]> heads = new LinkedHashMap<>();
		final Map<Integer, List<SavedHeld>> helds = new LinkedHashMap<>();
		for (String line : text.split("\n"))
		{
			final String[] f = line.split("\t", -1);
			try
			{
				if (f[0].equals("hall") && (f.length == 6))
				{
					Long.parseLong(f[3]);
					Integer.parseInt(f[4]);
					heads.put(Integer.parseInt(f[1]), f);
				}
				else if (f[0].equals("hallheld") && (f.length == 11))
				{
					final List<Long> members = new ArrayList<>();
					for (String id : f[3].split(","))
					{
						if (!id.isEmpty())
						{
							members.add(Long.parseLong(id));
						}
					}
					final Map<Long, long[]> exp = new LinkedHashMap<>();
					for (String entry : f[4].split(","))
					{
						if (!entry.isEmpty())
						{
							final String[] kv = entry.split(":");
							exp.put(Long.parseLong(kv[0]), new long[]
							{
								Long.parseLong(kv[1]),
								Long.parseLong(kv[2]),
								Long.parseLong(kv[3]),
								Long.parseLong(kv[4])
							});
						}
					}
					final SavedHeld held = new SavedHeld(Integer.parseInt(f[2]), members, exp, Double.parseDouble(f[5]), Double.parseDouble(f[6]), Double.parseDouble(f[7]), Double.parseDouble(f[8]), Integer.parseInt(f[9]), Long.parseLong(f[10]));
					helds.computeIfAbsent(Integer.parseInt(f[1]), k -> new ArrayList<>()).add(held);
				}
			}
			catch (RuntimeException e)
			{
				// a damaged line costs that siege or that clan, never the rest
			}
		}
		final List<SavedRun> runs = new ArrayList<>();
		for (Map.Entry<Integer, String[]> head : heads.entrySet())
		{
			final String[] f = head.getValue();
			runs.add(new SavedRun(head.getKey(), f[2], Long.parseLong(f[3]), Integer.parseInt(f[4]), f[5], helds.getOrDefault(head.getKey(), new ArrayList<>())));
		}
		return runs;
	}

	private static String clean(String text)
	{
		return (text == null) ? "" : text.replace('\t', ' ').replace('\n', ' ');
	}
}
