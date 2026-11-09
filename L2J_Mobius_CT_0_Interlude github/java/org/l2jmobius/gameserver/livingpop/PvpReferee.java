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

/**
 * The one referee of every cold bot-against-bot fight: clan war skirmishes, spot disputes, cold revenge, player-killer strikes, friendly duels and cold
 * trains all go through it, so a bot takes at most ONE fight and ONE penalty in a pause of {@link #FIGHT_PAUSE_MS} (one clan pass) however many features
 * want it, and every paper fight is rolled by the same odds, {@link #winChance}. Each feature keeps its own eligibility rules, its per-pair cooldown
 * and its own code for what a loss costs; it asks here only whether the bots are free, and applies the verdict it gets back.
 * <p>
 * Everything is in the sim time the features already use ({@code LivingClock.now()}). The class holds nothing but who was claimed and when, so it tests
 * on its own.
 */
public final class PvpReferee
{
	/** A claimed bot is left alone by every PvP feature this long (sim time, one clan pass). */
	public static final long FIGHT_PAUSE_MS = 300_000L;

	/**
	 * @param firstWins whether the first side won
	 * @param chance the first side's chance that was rolled (a feature that rolls a second outcome on top, as a PK does, reads it here)
	 */
	public record Verdict(boolean firstWins, double chance)
	{
	}

	private final Map<Long, Long> _claimed = new HashMap<>(); // bot id -> when it fought or was penalised (sim time)

	/**
	 * The one odds function of every paper fight: the clan war skirmish odds ({@link ClanGrudges#skirmishWinChance}; there is no 4.0 body-versus-body table
	 * for two bots, only for a bot against monsters), with each helper worth {@link Revenge#HELPER_LEVELS} levels to its side.
	 * @return the chance the first side wins
	 */
	public static double winChance(int levelA, int helpersA, int levelB, int helpersB)
	{
		return ClanGrudges.skirmishWinChance(levelA + (Revenge.HELPER_LEVELS * Math.max(0, helpersA)), levelB + (Revenge.HELPER_LEVELS * Math.max(0, helpersB)));
	}

	/** @return whether the bot has neither fought nor been penalised within the pause */
	public synchronized boolean free(long botId, long now)
	{
		final Long at = _claimed.get(botId);
		return (at == null) || (Math.abs(now - at) >= FIGHT_PAUSE_MS);
	}

	/** Marks a bot as claimed (a live fight that began on the game thread, where the bots are not ColdBot rows to hand over). */
	public synchronized void mark(long botId, long now)
	{
		_claimed.put(botId, now);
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
				_claimed.put(bot.getId(), now);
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
		_claimed.values().removeIf(at -> Math.abs(now - at) >= FIGHT_PAUSE_MS);
	}
}
