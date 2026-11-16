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
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.LongPredicate;

/**
 * The one referee of every cold bot-against-bot fight: clan war skirmishes, spot disputes, cold revenge, player-killer strikes, friendly duels and cold
 * trains all go through it, so a bot takes at most ONE fight and ONE penalty in a pause of {@link #FIGHT_PAUSE_MS} (one clan pass) however many features
 * want it, and every paper fight is rolled by the same odds, {@link #winChance}. Each feature keeps its own eligibility rules, its per-pair cooldown
 * and its own code for what a loss costs; it asks here only whether the bots are free, and applies the verdict it gets back.
 * <p>
 * Everything is in the sim time the features already use ({@code LivingClock.now()}). The class holds nothing but who was claimed and when (plus a check for bots held elsewhere, the real Olympiad queue), so it tests
 * on its own.
 */
public final class PvpReferee
{
	/** The shortest time a claimed bot is left alone by every PvP feature (sim time, one clan pass); {@link #window} is never shorter than a clan pass either. */
	public static final long FIGHT_PAUSE_MS = 300_000L;

	/**
	 * @param firstWins whether the first side won
	 * @param chance the first side's chance that was rolled (a feature that rolls a second outcome on top, as a PK does, reads it here)
	 */
	public record Verdict(boolean firstWins, double chance)
	{
	}

	private final Map<Long, Long> _claimed = new HashMap<>(); // bot id -> until when it is left alone (sim time)
	private final LongPredicate _held; // bots held elsewhere for as long as that lasts (signed up in the real Olympiad): never free

	public PvpReferee()
	{
		this(id -> false);
	}

	/** @param held whether a bot is held elsewhere (the real Olympiad queue): such a bot is never free, whatever its claims */
	public PvpReferee(LongPredicate held)
	{
		_held = held;
	}

	/**
	 * The one odds function of every paper fight: the clan war skirmish odds ({@link ClanGrudges#skirmishWinChance}; there is no 4.0 body-versus-body table
	 * for two bots, only for a bot against monsters), with each helper worth {@link Revenge#HELPER_LEVELS} levels to its side.
	 * @return the chance the first side wins
	 */
	public static double winChance(int levelA, int helpersA, int levelB, int helpersB)
	{
		return ClanGrudges.skirmishWinChance(levelA + (Revenge.HELPER_LEVELS * Math.max(0, helpersA)), levelB + (Revenge.HELPER_LEVELS * Math.max(0, helpersB)));
	}

	private static volatile long PASS_MS = 300_000L; // the clan pass interval, set by LivingClans.setPace

	/** Tells the referee how long a clan pass is (LivingClans.setPace), so the window is never shorter. */
	public static void setPassMs(long ms)
	{
		PASS_MS = ms;
	}

	/** @return how long a claim lasts: the pause, or a clan pass when passes are longer, so a short pause never lets a bot into two fights of one pass */
	public static long window()
	{
		return Math.max(FIGHT_PAUSE_MS, PASS_MS);
	}

	/** @return whether the bot has neither fought nor been penalised within the window */
	public synchronized boolean free(long botId, long now)
	{
		final Long until = _claimed.get(botId);
		return ((until == null) || (now >= until)) && !_held.test(botId);
	}

	/** Claims a bot for the window with no check (a live fight that has already begun on the game thread). */
	public synchronized void mark(long botId, long now)
	{
		mark(botId, now, window());
	}

	/** Claims a bot for a given time, not the window (a hot war fight keeps its own gap). */
	public synchronized void mark(long botId, long now, long ms)
	{
		if (botId > 0) // a real player has no bot id
		{
			_claimed.put(botId, now + ms);
		}
	}

	/**
	 * Checks and claims in one step, so two threads asking for one bot never both get it.
	 * @param ids the bots (ids of zero or less, a real player's, are skipped)
	 * @return whether every bot was free, and now all are claimed; nothing is claimed otherwise
	 */
	public synchronized boolean tryMark(long now, long... ids)
	{
		for (long id : ids)
		{
			if ((id > 0) && !free(id, now))
			{
				return false;
			}
		}
		for (long id : ids)
		{
			if (id > 0)
			{
				_claimed.put(id, now + window());
			}
		}
		return true;
	}

	/** Gives the bots' claims back when the fight they were claimed for did not happen (a bot went hot on the way). */
	public synchronized void release(List<ColdBot> bots)
	{
		bots.forEach(bot -> _claimed.remove(bot.getId()));
	}

	/**
	 * Claims bots for one penalty with no fight (a spot given up, monsters towed on): all or none.
	 * @return whether every bot was free, and now is claimed
	 */
	public synchronized boolean claim(long now, List<ColdBot> bots)
	{
		return claimAll(now, bots, List.of());
	}

	private boolean claimAll(long now, List<ColdBot> first, List<ColdBot> second)
	{
		prune(now);
		for (List<ColdBot> side : List.of(first, second))
		{
			for (ColdBot bot : side)
			{
				if (!free(bot.getId(), now))
				{
					return false;
				}
			}
		}
		for (List<ColdBot> side : List.of(first, second))
		{
			for (ColdBot bot : side)
			{
				_claimed.put(bot.getId(), now + window());
			}
		}
		return true;
	}

	/**
	 * Claims every bot of both sides and rolls the fight: all or none, so no bot is in two fights.
	 * @param dice the caller's dice
	 * @return the verdict, or null when any of the bots is not free (nothing is claimed or rolled then)
	 */
	public synchronized Verdict fight(Random dice, long now, List<ColdBot> sideA, List<ColdBot> sideB, int levelA, int helpersA, int levelB, int helpersB)
	{
		if (!claimAll(now, sideA, sideB))
		{
			return null;
		}
		final double chance = winChance(levelA, helpersA, levelB, helpersB);
		return new Verdict(dice.nextDouble() < chance, chance);
	}

	/** Forgets old claims. */
	private void prune(long now)
	{
		_claimed.values().removeIf(until -> now >= until);
	}
}
