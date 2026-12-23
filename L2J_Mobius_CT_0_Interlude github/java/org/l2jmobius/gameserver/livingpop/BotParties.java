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
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

/**
 * Real parties between living bots: who groups with whom, how a party shares its kills, and when a member leaves. Pure
 * rules (no game objects), so the cold resolver and the tests use the same code; the manager keeps the members' rows.
 * <p>
 * A party is two to {@link Params#maxSize} bots hunting the same zone within {@link Params#levelRange} levels of each
 * other. No roles are needed. Kills are the members' combined damage (their solo kill rates added up), each kill's
 * experience is shared as the server shares it (its bonus for the member count, split by level squared), each drop by
 * the member count, and a member's deaths are its own solo rate spread over the party (the monsters hit one member at a
 * time), lower when a healer is with it. Clanmates group more readily: a bot is {@link #CLANMATE_WEIGHT} times likelier to want a
 * group while a clanmate hunts its zone, and it joins a party with a clanmate in it before any other.
 */
public final class BotParties
{
	/** The server's party experience bonus by member count (Party.BONUS_EXP_SP, one member first). */
	private static final double[] EXP_BONUS = { 1.0, 1.30, 1.39, 1.50, 1.54, 1.58, 1.63, 1.67, 1.72 };
	/** Classes of the Warcryer line, the only supports that swing in the hot party AI (Warcryer, Doomcryer). */
	private static final Set<Integer> SWINGING_SUPPORTS = Set.of(52, 116);

	/**
	 * Who attacks in a party fight (ColdParty), as the hot party AI: supports (healers and buffers, PhantomManager.PartyRole) do
	 * not, except the Warcryer line.
	 * @param classId the member's class
	 * @param support whether it is a healer or buffer
	 * @return whether it attacks
	 */
	public static boolean swings(int classId, boolean support)
	{
		return !support || SWINGING_SUPPORTS.contains(classId);
	}

	/** The levels from which a living bot party may hold more members (FPC-486). MANUAL values (Nick, 2026-11-14), adjust freely. */
	private static final int[] SIZE_FROM_LEVEL = { 1, 20, 40, 52 };
	/** The most members a party holds from each of {@link #SIZE_FROM_LEVEL}: small groups while young, a full party later. */
	private static final int[] SIZE_CAP = { 3, 5, 7, 9 };

	/**
	 * @param lowestLevel the level of the party's lowest member
	 * @param params the tuning
	 * @return the most members a party at that level holds: the cap for the level (FPC-486), never above {@link Params#maxSize}
	 */
	public static int maxSizeFor(int lowestLevel, Params params)
	{
		int cap = SIZE_CAP[0];
		for (int i = 0; i < SIZE_FROM_LEVEL.length; i++)
		{
			if (lowestLevel >= SIZE_FROM_LEVEL[i])
			{
				cap = SIZE_CAP[i];
			}
		}
		return Math.min(params.maxSize(), cap);
	}

	/** How much likelier a bot is to want a group while a clanmate hunts its zone. MANUAL value (clan spec), adjust freely. */
	public static final double CLANMATE_WEIGHT = 3.0;

	/**
	 * Tuning, from the module settings.
	 * @param enabled whether bots form real parties
	 * @param levelRange the most levels between a party's lowest and highest member
	 * @param maxSize the most members
	 * @param minStayMs the shortest time a member stays before it may leave by its rolled time
	 * @param maxStayMs the longest
	 * @param maxDeaths deaths in the party after which a member leaves
	 * @param healCoverage the share of the damage a healer member heals (it lowers the members' deaths)
	 * @param clanWeight how much more a clanmate is wanted (PartyClanWeight): a party with one counts its level gap (plus one) as this many times
	 *            smaller, and above 1 the clanmates left without a party pair up among themselves first; 1 is no preference
	 * @param minLevel the lowest level at which a bot groups with other bots (RealPartyMinLevel): below it a bot hunts alone, with no real or
	 *            imagined party of bots, as a party that young levels no faster than alone (FPC-855). A real player may still party with it.
	 */
	public record Params(boolean enabled, int levelRange, int maxSize, long minStayMs, long maxStayMs, int maxDeaths, double healCoverage, double clanWeight, int minLevel)
	{
		/** The module's default clan weight (PartyClanWeight 3), no level floor. */
		public Params(boolean enabled, int levelRange, int maxSize, long minStayMs, long maxStayMs, int maxDeaths, double healCoverage)
		{
			this(enabled, levelRange, maxSize, minStayMs, maxStayMs, maxDeaths, healCoverage, 3.0);
		}

		/** No level floor: bots of any level group. */
		public Params(boolean enabled, int levelRange, int maxSize, long minStayMs, long maxStayMs, int maxDeaths, double healCoverage, double clanWeight)
		{
			this(enabled, levelRange, maxSize, minStayMs, maxStayMs, maxDeaths, healCoverage, clanWeight, 1);
		}

		/** The module's defaults (RealPartyMinLevel 15). */
		public static Params defaults()
		{
			return new Params(true, 5, 4, 3_600_000L, 3L * 3_600_000L, 2, 0.75, 3.0, DEFAULT_MIN_LEVEL);
		}

		/**
		 * @param level a bot's level
		 * @return whether a bot of that level may group with other bots (at or above {@link #minLevel})
		 */
		public boolean groupsAt(int level)
		{
			return level >= minLevel;
		}
	}

	/** The module's default RealPartyMinLevel: below it bots do not party with each other (FPC-855, Nick 2026-12-23). */
	public static final int DEFAULT_MIN_LEVEL = 15;

	/**
	 * A bot as the party rules see it.
	 * @param id its row id
	 * @param level its level
	 * @param zone the zone it hunts, or null when it does not hunt
	 * @param party its party, 0 for none
	 * @param healer whether its class heals
	 * @param wants whether it rolled for a group this time (always true when hunting alone loses it experience)
	 * @param free whether it may group at all (no player's party, raid, class quest or urgent errand)
	 * @param clan its real clan, 0 for none (a party with a clanmate in it is preferred)
	 * @param swings whether it attacks in a party fight (ColdParty: healers and buffers do not, the Warcryer line does)
	 * @param buffer whether its class is a party buffer (PhantomManager.PartyRole.BUFFER)
	 * @param live whether it is a live character now: it groups only with live bots, or into a party that is live (FPC-853)
	 */
	public record Member(long id, int level, String zone, long party, boolean healer, boolean wants, boolean free, long clan, boolean swings, boolean buffer, boolean live)
	{
		/** A bot that is no buffer and is cold. */
		public Member(long id, int level, String zone, long party, boolean healer, boolean wants, boolean free, long clan, boolean swings)
		{
			this(id, level, zone, party, healer, wants, free, clan, swings, false, false);
		}

		/** @return whether it is a healer or a buffer (FPC-853: takes a seat first, and asks a damage dealer along) */
		public boolean support()
		{
			return healer || buffer;
		}

		/** A healer does not swing, every other class does. */
		public Member(long id, int level, String zone, long party, boolean healer, boolean wants, boolean free, long clan)
		{
			this(id, level, zone, party, healer, wants, free, clan, !healer);
		}

		/** A bot in no clan. */
		public Member(long id, int level, String zone, long party, boolean healer, boolean wants, boolean free)
		{
			this(id, level, zone, party, healer, wants, free, 0L);
		}
	}

	/**
	 * A bot joining a party.
	 * @param id the bot
	 * @param party the party it joins (a new id when the party forms now)
	 */
	public record Join(long id, long party)
	{
	}

	private BotParties()
	{
	}

	/**
	 * @param members the member count
	 * @return the server's experience bonus for that many members (1.0 alone)
	 */
	public static double expBonus(int members)
	{
		return EXP_BONUS[Math.max(0, Math.min(EXP_BONUS.length - 1, members - 1))];
	}

	/**
	 * The share of each kill's experience one member gets, as the server gives it: the party's bonus for its size, split by
	 * level squared. Members within {@link Params#levelRange} are never cut off by the server's level cutoff (20).
	 * @param level the member's level
	 * @param levels every member's level, the member's own included
	 * @return its share (1.0 for a bot alone)
	 */
	public static double expShare(int level, int[] levels)
	{
		if ((levels == null) || (levels.length <= 1))
		{
			return 1.0;
		}
		double sum = 0.0;
		for (int l : levels)
		{
			sum += (double) l * l;
		}
		return (sum <= 0.0) ? 0.0 : (expBonus(levels.length) * ((double) level * level)) / sum;
	}

	/**
	 * @param chance its chance to want a group (0 to 1)
	 * @param clanmateNear whether a bot of its clan hunts the same zone
	 * @return the chance with the clanmate weight, at most 1
	 */
	public static double groupChance(double chance, boolean clanmateNear)
	{
		final double base = Math.max(0.0, Math.min(1.0, chance));
		return clanmateNear ? Math.min(1.0, base * CLANMATE_WEIGHT) : base;
	}

	/**
	 * @param occupancy the bots in the zone, the party's own among them
	 * @param partyInZone the party's members in that zone
	 * @return the other bots competing for the zone's monsters: a party's own members are not its competition (at least the member itself is counted out)
	 */
	public static int rivals(int occupancy, int partyInZone)
	{
		return Math.max(0, occupancy - Math.max(1, partyInZone));
	}

	/**
	 * @param soloRates every member's own kills a minute alone
	 * @return the party's kills a minute: their damage added up (before the zone's respawn cap)
	 */
	public static double killsPerMinute(double[] soloRates)
	{
		double sum = 0.0;
		for (double rate : soloRates)
		{
			sum += Math.max(0.0, rate);
		}
		return sum;
	}

	/**
	 * A member's deaths an hour in the party: its own rate alone, over the members (the monsters hit one of them at a time),
	 * and less with a healer member (not counting itself) covering a share of the damage.
	 * @param soloDeathsPerHour its deaths an hour alone
	 * @param members the member count
	 * @param healed whether another member heals
	 * @param params the tuning
	 * @return its deaths an hour in the party
	 */
	public static double deathsPerHour(double soloDeathsPerHour, int members, boolean healed, Params params)
	{
		final double spread = Math.max(0.0, soloDeathsPerHour) / Math.max(1, members);
		return healed ? (spread * (1.0 - Math.max(0.0, Math.min(1.0, params.healCoverage())))) : spread;
	}

	/**
	 * Groups the bots of each zone that want a group: a bot joins a party in its zone with room whose levels stay within
	 * the range, the closest in level with a clanmate's party weighted closer (its gap plus one over clanWeight), or else forms a
	 * new one: with clanmates first (when clanWeight is above 1), then with the free bot nearest its level that also wants a group. Bots already in a party, not free or not
	 * hunting are left as they are.
	 * @param bots every bot to consider
	 * @param nextParty gives a new party id each call
	 * @param params the tuning
	 * @return who joins which party, in order
	 */
	public static List<Join> form(List<Member> bots, java.util.function.LongSupplier nextParty, Params params)
	{
		return form(bots, nextParty, params, Set.of(), id -> true);
	}

	/**
	 * As {@link #form(List, java.util.function.LongSupplier, Params)}, but a bot that cannot go hot now (canGoHot false) takes no seat in a live party.
	 * @param bots every bot to consider
	 * @param nextParty gives a new party id each call
	 * @param params the tuning
	 * @param liveParties the parties with a live member (joining one makes the bot go hot)
	 * @param canGoHot whether a bot can be made live now
	 * @return who joins which party, in order
	 */
	public static List<Join> form(List<Member> bots, java.util.function.LongSupplier nextParty, Params params, Set<Long> liveParties, java.util.function.LongPredicate canGoHot)
	{
		final List<Join> joins = new ArrayList<>();
		if (!params.enabled() || (params.maxSize() < 2))
		{
			return joins;
		}
		final Map<String, List<Member>> byZone = new HashMap<>();
		for (Member bot : bots)
		{
			if (bot.zone() != null)
			{
				byZone.computeIfAbsent(bot.zone(), z -> new ArrayList<>()).add(bot);
			}
		}
		for (List<Member> zone : byZone.values())
		{
			// The parties of the zone as they stand: levels of their members.
			final Map<Long, List<Integer>> parties = new HashMap<>();
			final Map<Long, Set<Long>> clans = new HashMap<>(); // the clans in each party
			final Set<Long> fighting = new HashSet<>(); // the parties with a member that swings (FPC-441)
			final Map<Long, Integer> healers = new HashMap<>(); // healers in each party (FPC-853)
			final Map<Long, Integer> buffers = new HashMap<>(); // buffers in each party (FPC-853)
			final Set<Long> live = new HashSet<>(liveParties); // the parties with a live member: only live bots, or cold ones that can go hot, join them
			for (Member bot : zone)
			{
				if (bot.party() != 0L)
				{
					parties.computeIfAbsent(bot.party(), p -> new ArrayList<>()).add(bot.level());
					clans.computeIfAbsent(bot.party(), p -> new HashSet<>()).add(bot.clan());
					if (bot.swings())
					{
						fighting.add(bot.party());
					}
					if (bot.healer())
					{
						healers.merge(bot.party(), 1, Integer::sum);
					}
					else if (bot.buffer())
					{
						buffers.merge(bot.party(), 1, Integer::sum);
					}
					if (bot.live())
					{
						live.add(bot.party());
					}
				}
			}
			final List<Member> seekers = new ArrayList<>();
			for (Member bot : zone)
			{
				if ((bot.party() == 0L) && bot.free() && bot.wants() && params.groupsAt(bot.level())) // below RealPartyMinLevel a bot hunts alone (FPC-855)
				{
					seekers.add(bot);
				}
			}
			// Healers, then buffers, take their seats first (FPC-853, as L2Solo's party rules): every party wants one, and they are few.
			seekers.sort(Comparator.comparingInt((Member m) -> m.healer() ? 0 : m.buffer() ? 1 : 2).thenComparingInt(Member::level).thenComparingLong(Member::id));
			final List<Member> left = new ArrayList<>();
			for (Member bot : seekers)
			{
				long best = 0L;
				double bestGap = Double.MAX_VALUE;
				final double clanWeight = Math.max(1.0, params.clanWeight());
				for (Map.Entry<Long, List<Integer>> party : parties.entrySet())
				{
					final List<Integer> levels = party.getValue();
					final boolean livePartyNow = live.contains(party.getKey());
					if (bot.live() ? !livePartyNow : (livePartyNow && !canGoHot.test(bot.id())))
					{
						continue; // a live bot joins only a live party; a cold one that cannot go hot now keeps a live party's seat for a bot that can
					}
					// A party where nobody swings kills nothing: a healer or buffer joins only one with a member that attacks (FPC-441).
					if ((levels.size() < maxSizeFor(Math.min(lowest(levels), bot.level()), params)) && fits(levels, bot.level(), params.levelRange()) && (bot.swings() || fighting.contains(party.getKey())))
					{
						final boolean clanmate = (bot.clan() != 0L) && clans.get(party.getKey()).contains(bot.clan());
						double gap = (Math.abs(average(levels) - bot.level()) + 1) / (clanmate ? clanWeight : 1.0); // a party with a clanmate counts as closer
						// A support goes to a party that has none of its kind before one that already has (FPC-853).
						if ((bot.healer() && (healers.getOrDefault(party.getKey(), 0) > 0)) || (bot.buffer() && (buffers.getOrDefault(party.getKey(), 0) > 0)))
						{
							gap += params.levelRange() + 1;
						}
						if ((gap < bestGap) || ((gap == bestGap) && (party.getKey() < best)))
						{
							best = party.getKey();
							bestGap = gap;
						}
					}
				}
				if (best != 0L)
				{
					parties.get(best).add(bot.level());
					clans.get(best).add(bot.clan());
					if (bot.swings())
					{
						fighting.add(best);
					}
					if (bot.healer())
					{
						healers.merge(best, 1, Integer::sum);
					}
					else if (bot.buffer())
					{
						buffers.merge(best, 1, Integer::sum);
					}
					joins.add(new Join(bot.id(), best));
				}
				else
				{
					left.add(bot);
				}
			}
			left.sort(Comparator.comparingInt(Member::level).thenComparingLong(Member::id));
			// The rest pair up, live bots among themselves and cold bots among themselves (FPC-853): clanmates first (with a clan weight), then
			// everyone left over, each list still by level.
			final Set<Long> grouped = new HashSet<>();
			for (boolean liveSide : new boolean[] { false, true })
			{
				final List<Member> side = new ArrayList<>();
				for (Member bot : left)
				{
					if (bot.live() == liveSide)
					{
						side.add(bot);
					}
				}
				final Map<Long, List<Member>> byClan = new TreeMap<>();
				for (Member bot : side)
				{
					if ((bot.clan() != 0L) && (params.clanWeight() > 1.0))
					{
						byClan.computeIfAbsent(bot.clan(), c -> new ArrayList<>()).add(bot);
					}
				}
				for (List<Member> clanmates : byClan.values())
				{
					pairUp(clanmates, nextParty, params, joins, grouped);
				}
				final List<Member> rest = new ArrayList<>();
				for (Member bot : side)
				{
					if (!grouped.contains(bot.id()))
					{
						rest.add(bot);
					}
				}
				pairUp(rest, nextParty, params, joins, grouped);
			}
			// A healer or buffer still alone asks a damage dealer of its level to come along (FPC-853, a "LF healer" answered): a free bot of
			// the zone in no party that attacks, live with live, said yes even though it did not roll for a group itself.
			final Set<Long> taken = new HashSet<>();
			for (Join join : joins)
			{
				taken.add(join.id());
			}
			for (Member support : left)
			{
				if (!support.support() || grouped.contains(support.id()) || taken.contains(support.id()))
				{
					continue;
				}
				Member partner = null;
				for (Member bot : zone)
				{
					if ((bot.party() != 0L) || !bot.free() || !bot.swings() || !params.groupsAt(bot.level()) || (bot.live() != support.live()) || taken.contains(bot.id()) || (Math.abs(bot.level() - support.level()) > params.levelRange()))
					{
						continue;
					}
					if ((partner == null) || (Math.abs(bot.level() - support.level()) < Math.abs(partner.level() - support.level())) || ((Math.abs(bot.level() - support.level()) == Math.abs(partner.level() - support.level())) && (bot.id() < partner.id())))
					{
						partner = bot;
					}
				}
				if (partner != null)
				{
					final long party = nextParty.getAsLong();
					joins.add(new Join(support.id(), party));
					joins.add(new Join(partner.id(), party));
					taken.add(support.id());
					taken.add(partner.id());
				}
			}
		}
		return joins;
	}

	/** The most cold bots one party pass pulls into live parties (each goes hot to fill a seat, so it costs a spawn). */
	// shortcut: a fixed 2 per pass, not a module setting; make it a PartyHotPulls key if he wants to tune it
	public static final int HOT_PULLS_PER_PASS = 2;

	/**
	 * Limits the joins into parties that have a live member: each such join makes a cold bot go hot, so no more than
	 * {@code cap} a pass. Joins into cold parties pass untouched.
	 * @param joins the joins {@link #form} chose, in order
	 * @param hotParties the parties with a live member
	 * @param cap the most joins into live parties (the pull limit, or the room left under the live cap if smaller)
	 * @return the joins to apply
	 */
	public static List<Join> capHotJoins(List<Join> joins, Set<Long> hotParties, int cap)
	{
		return capHotJoins(joins, hotParties, cap, Set.of());
	}

	/**
	 * As {@link #capHotJoins(List, Set, int)}, but a bot already live (FPC-853) costs no spawn, so its join passes untouched.
	 * @param joins the joins {@link #form} chose, in order
	 * @param hotParties the parties with a live member
	 * @param cap the most cold joins into live parties
	 * @param liveBots the bots that are live now
	 * @return the joins to apply
	 */
	public static List<Join> capHotJoins(List<Join> joins, Set<Long> hotParties, int cap, Set<Long> liveBots)
	{
		final List<Join> kept = new ArrayList<>();
		int pulled = 0;
		for (Join join : joins)
		{
			if (!hotParties.contains(join.party()) || liveBots.contains(join.id()))
			{
				kept.add(join);
			}
			else if (pulled < cap)
			{
				pulled++;
				kept.add(join);
			}
		}
		return kept;
	}

	/**
	 * Pairs bots up nearest in level first (they are sorted by level) and fills each new party while they fit. A party of
	 * healers and buffers only is not formed: nobody in it would attack (FPC-441).
	 * @param left the bots without a party, by level
	 * @param nextParty gives a new party id each call
	 * @param params the tuning
	 * @param joins the joins so far, added to
	 * @param grouped the ids of the bots that got a party, added to
	 */
	private static void pairUp(List<Member> left, java.util.function.LongSupplier nextParty, Params params, List<Join> joins, Set<Long> grouped)
	{
		for (int i = 0; i < left.size(); i++)
		{
			final Member first = left.get(i);
			if ((i + 1) >= left.size() || ((left.get(i + 1).level() - first.level()) > params.levelRange()))
			{
				continue;
			}
			final List<Integer> levels = new ArrayList<>(List.of(first.level()));
			boolean swings = first.swings();
			int j = i + 1;
			while ((j < left.size()) && (levels.size() < maxSizeFor(first.level(), params)) && fits(levels, left.get(j).level(), params.levelRange())) // left is by level: the first is the lowest
			{
				levels.add(left.get(j).level());
				swings |= left.get(j).swings();
				j++;
			}
			if (!swings)
			{
				continue; // the next one up may still start a party with a member that attacks
			}
			final long party = nextParty.getAsLong();
			for (int k = i; k < j; k++)
			{
				joins.add(new Join(left.get(k).id(), party));
				grouped.add(left.get(k).id());
			}
			i = j - 1;
		}
	}

	/**
	 * @param params the tuning
	 * @param random the dice
	 * @return how long a new member stays before it leaves by its rolled time
	 */
	public static long rollStay(Params params, Random random)
	{
		final long min = Math.max(0L, params.minStayMs());
		final long max = Math.max(min, params.maxStayMs());
		return min + (long) (random.nextDouble() * (max - min));
	}

	/**
	 * Why a member leaves its party now, or null when it stays.
	 * @param now the time
	 * @param leaveAt its rolled leave time
	 * @param deaths its deaths since it joined
	 * @param levels every member's level now, its own included
	 * @param urgent the urgent errand it will not put off, or null
	 * @param params the tuning
	 * @return the reason, or null
	 */
	public static String leaveReason(long now, long leaveAt, int deaths, int[] levels, String urgent, Params params)
	{
		if (urgent != null)
		{
			return urgent;
		}
		if (deaths >= params.maxDeaths())
		{
			return "died " + deaths + " times in the party";
		}
		if ((levels != null) && (levels.length > 1) && (spread(levels) > params.levelRange()))
		{
			return "levels drifted apart (" + spread(levels) + " levels)";
		}
		if ((leaveAt > 0L) && (now >= leaveAt))
		{
			return "had hunted with them long enough";
		}
		return null;
	}

	private static boolean fits(List<Integer> levels, int level, int range)
	{
		int min = level;
		int max = level;
		for (int l : levels)
		{
			min = Math.min(min, l);
			max = Math.max(max, l);
		}
		return (max - min) <= range;
	}

	private static int lowest(List<Integer> levels)
	{
		int min = Integer.MAX_VALUE;
		for (int l : levels)
		{
			min = Math.min(min, l);
		}
		return min;
	}

	private static int average(List<Integer> levels)
	{
		long sum = 0L;
		for (int l : levels)
		{
			sum += l;
		}
		return levels.isEmpty() ? 0 : (int) Math.round((double) sum / levels.size());
	}

	private static int spread(int[] levels)
	{
		int min = Integer.MAX_VALUE;
		int max = Integer.MIN_VALUE;
		for (int l : levels)
		{
			min = Math.min(min, l);
			max = Math.max(max, l);
		}
		return max - min;
	}

	/**
	 * Brings a cold party spread over areas of one ground into one zone (FPC-576). The zone a member's class or pet quest hunts in comes first (the most
	 * members on such quests), then the zone most members hunt, then the zone of the member with the lowest id. Members that are hot, neither hunting nor
	 * resting, or in a zone the catalog does not know are left where they are.
	 * @param members the party's members
	 * @param catalog the zones
	 * @param quests the quest tables, null for none
	 * @param hot whether a bot is live
	 * @param now the sim time
	 * @return whether a member moved
	 */
	public static boolean gather(List<ColdBot> members, ZoneCatalog catalog, ColdQuest.Data quests, java.util.function.LongPredicate hot, long now)
	{
		final List<ColdBot> cold = new ArrayList<>();
		for (ColdBot member : members)
		{
			if (!member.isHotLock() && !hot.test(member.getId()) && (member.getZone() != null) && (catalog.zone(member.getZone()) != null) && (ColdLife.isHunting(member.getActivity()) || ColdLife.RESTING.equals(member.getActivity())))
			{
				cold.add(member);
			}
		}
		if ((cold.size() < 2) || (cold.stream().map(ColdBot::getZone).distinct().count() < 2))
		{
			return false;
		}
		final Map<String, Integer> questVotes = new HashMap<>();
		final Map<String, Integer> huntVotes = new HashMap<>();
		final Map<ColdBot, String> questZones = new HashMap<>(); // where each member's quest hunt is, for those on one
		for (ColdBot member : cold)
		{
			huntVotes.merge(member.getZone(), 1, Integer::sum);
			final ColdQuest.Task task = ((quests == null) || (member.getQuestSkipAt() > 0L)) ? null : ColdQuest.current(quests, ColdLife.questState(member, quests));
			final ZoneCatalog.Zone questZone = ((task != null) && task.hunt() && (task.ground() != null)) ? ColdQuest.zoneOf(catalog, task.ground(), member.getId()) : null; // the area its own quest hunt picks (FPC-722)
			if (questZone != null)
			{
				questZones.put(member, questZone.name());
			}
			if ((questZone != null) && cold.stream().anyMatch(m -> m.getZone().equals(questZone.name())))
			{
				questVotes.merge(questZone.name(), 1, Integer::sum);
			}
		}
		String target = null;
		for (ColdBot member : cold.stream().sorted(Comparator.comparingLong(ColdBot::getId)).toList())
		{
			final String zone = member.getZone();
			final int quest = questVotes.getOrDefault(zone, 0);
			final int best = (target == null) ? -1 : questVotes.getOrDefault(target, 0);
			if ((target == null) || (quest > best) || ((quest == best) && (huntVotes.get(zone) > huntVotes.get(target))))
			{
				target = zone;
			}
		}
		final ZoneCatalog.Zone to = catalog.zone(target);
		boolean moved = false;
		for (ColdBot member : cold)
		{
			if (member.getZone().equals(to.name()) || to.spots().isEmpty())
			{
				continue;
			}
			// FPC-665: a member hunting its quest's monsters in its quest's zone stays there. Walked over, it was outleveled where the party
			// hunted, went back to town and paid its way back to its quest zone, joined the same party and was walked over again: 2,661 such
			// round trips by 405 bots in one log, 13.3 million adena in gatekeeper fees, and the quest never moved on.
			if (member.getZone().equals(questZones.get(member)))
			{
				continue;
			}
			final String from = member.getZone();
			ZoneCatalog.Point spot = to.spots().get(0);
			for (ZoneCatalog.Point p : to.spots())
			{
				if (Math.hypot(p.x() - member.getX(), p.y() - member.getY()) < Math.hypot(spot.x() - member.getX(), spot.y() - member.getY()))
				{
					spot = p;
				}
			}
			member.setZone(to.name());
			member.setX(spot.x());
			member.setY(spot.y());
			member.setZ(spot.z());
			member.getDecisions().add(now, null, "Walked over from " + from + " to " + to.name() + " to hunt beside its party");
			moved = true;
		}
		return moved;
	}
}
