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
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.function.Predicate;

/**
 * The pure rules of a cold clan war battle between two parties (ClanWars): who of a party may fight, who wins and who falls. No game types, so a
 * plain JDK test runs it.
 */
public final class ClanWarBattles
{
	/** How long a party battle lasts at most, in seconds (the longest fight each side's numbers are played for). */
	public static final double BATTLE_SECONDS = 300.0;

	/** The share of the winning side that falls when it had no kill time to go by (a time out decided by damage). */
	public static final double TIMEOUT_FALL = 0.5;

	/** How many passes a battle waits for its parties' numbers to be measured before it is dropped. */
	public static final int MAX_WAIT_PASSES = 4;

	private ClanWarBattles()
	{
	}

	/**
	 * One cold bot as the battle sees it.
	 * @param id the bot's id
	 * @param clanId its clan (0: none)
	 * @param party its party (0: solo)
	 * @param ground the hunting ground it stands in (null: none)
	 * @param hot whether a live character holds it (the hot side owns its party then)
	 * @param ready whether it may fight now (hunting, not on a clan quest, free in the referee, in a living clan)
	 */
	public record Fighter(long id, int clanId, long party, String ground, boolean hot, boolean ready)
	{
	}

	/** The two parties picked to fight: {@code partyA} is the lower clan id's. */
	public record Pair(int clanA, int clanB, String ground, long partyA, long partyB)
	{
	}

	/** The battles waiting for a measure, one per clan pair. No claims are held for them. */
	public static final class Pending
	{
		private final Map<Long, Pair> _pairs = new HashMap<>();
		private final Map<Long, Integer> _waited = new HashMap<>();

		private static long key(int clanA, int clanB)
		{
			return (((long) clanA) << 32) | (clanB & 0xFFFFFFFFL);
		}

		/** @return the clan pair's waiting battle when it still qualifies (else it is forgotten and null comes back); it stays waiting until {@link #done} */
		public Pair next(int clanA, int clanB, Predicate<Pair> qualifies)
		{
			final long key = key(clanA, clanB);
			final Pair pair = _pairs.get(key);
			if ((pair != null) && !qualifies.test(pair))
			{
				done(clanA, clanB);
				return null;
			}
			return pair;
		}

		/** Records that the pair could not fight this pass. @return whether it keeps waiting (false: it waited {@link #MAX_WAIT_PASSES} passes and is dropped) */
		public boolean waited(Pair pair)
		{
			final long key = key(pair.clanA(), pair.clanB());
			final int passes = pair.equals(_pairs.get(key)) ? (_waited.get(key) + 1) : 1;
			if (passes > MAX_WAIT_PASSES)
			{
				done(pair.clanA(), pair.clanB());
				return false;
			}
			_pairs.put(key, pair);
			_waited.put(key, passes);
			return true;
		}

		/** Forgets the clan pair's waiting battle (it was fought, or cannot be). */
		public void done(int clanA, int clanB)
		{
			final long key = key(clanA, clanB);
			_pairs.remove(key);
			_waited.remove(key);
		}

		/** Forgets every waiting battle whose clan pair was not looked at this pass (its parties are no longer both there). */
		public void keepOnly(Set<Long> visited)
		{
			_pairs.keySet().removeIf(k -> !visited.contains(k));
			_waited.keySet().retainAll(_pairs.keySet());
		}

		public static long keyOf(int clanA, int clanB)
		{
			return key(clanA, clanB);
		}

		public int size()
		{
			return _pairs.size();
		}
	}

	/** @return the parties with a hot-locked member (the whole party is skipped), whatever clan that member is in */
	public static Set<Long> hotParties(List<Fighter> all)
	{
		final Set<Long> hot = new HashSet<>();
		for (Fighter f : all)
		{
			if ((f.party() != 0L) && f.hot())
			{
				hot.add(f.party());
			}
		}
		return hot;
	}

	/**
	 * @param all every bot that is in a party
	 * @param hot the parties to skip ({@link #hotParties})
	 * @param clanId the clan whose members fight
	 * @return the clan's fighting members by ground, then by party: the ready members of that clan only (a member of another clan in the party stays out)
	 */
	public static Map<String, Map<Long, List<Long>>> sides(List<Fighter> all, Set<Long> hot, int clanId)
	{
		final Map<String, Map<Long, List<Long>>> out = new LinkedHashMap<>();
		for (Fighter f : all)
		{
			if ((f.party() != 0L) && (f.clanId() == clanId) && (clanId > 0) && f.ready() && !f.hot() && (f.ground() != null) && !hot.contains(f.party()))
			{
				out.computeIfAbsent(f.ground(), k -> new LinkedHashMap<>()).computeIfAbsent(f.party(), k -> new ArrayList<>()).add(f.id());
			}
		}
		return out;
	}

	/**
	 * @param strengthA the first side's clash strength (how much of it stands when it has killed the other, over the time that took)
	 * @param strengthB the second's
	 * @param damageA the first side's damage a second (decides a time out in which neither kills the other)
	 * @param damageB the second's
	 * @param roll a dice roll in [0, 1)
	 * @return whether the first side wins: the stronger wins more often (its share of the two strengths); with neither able to win, the heavier hitter
	 */
	public static boolean firstWins(double strengthA, double strengthB, double damageA, double damageB, double roll)
	{
		final double total = strengthA + strengthB;
		if (total <= 0.0)
		{
			return (damageA == damageB) ? (roll < 0.5) : (damageA > damageB);
		}
		return roll < (strengthA / total);
	}

	/** @return the chance each member of the winning side falls: the share of its side the fight cost it ({@code ratio}: the share left standing; 1 when its time out) */
	public static double winnerFall(double ratio, boolean timedOut)
	{
		return timedOut ? TIMEOUT_FALL : (1.0 - Math.max(0.0, Math.min(1.0, ratio)));
	}

	/**
	 * @return the chance each member of the losing side falls: the winner's share of the two strengths (a narrow win spares about half of them, a rout none),
	 *         half when neither could win
	 */
	public static double loserFall(double winnerStrength, double loserStrength)
	{
		final double total = winnerStrength + loserStrength;
		return (total <= 0.0) ? TIMEOUT_FALL : Math.max(0.0, Math.min(1.0, winnerStrength / total));
	}

	/** @return the ids that fall, each at the chance */
	public static List<Long> fallen(List<Long> ids, double chance, Random dice)
	{
		final List<Long> dead = new ArrayList<>();
		for (long id : ids)
		{
			if (dice.nextDouble() < chance)
			{
				dead.add(id);
			}
		}
		return dead;
	}
}
