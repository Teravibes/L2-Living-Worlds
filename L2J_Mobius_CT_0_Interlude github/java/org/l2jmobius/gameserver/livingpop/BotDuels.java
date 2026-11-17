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
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;

/**
 * Duels between living bots. A duel gives nothing and costs nothing (the server's duel rules: no death, no exp or item loss, no karma), so a
 * cold duel is only a line in both bots' decision logs. The hot side (a live bot answering a player's challenge, two idle hot bots dueling in
 * town) runs in PhantomManager on the server's own duel system and asks {@link #accepts} and {@link #mayChallenge} for its answer.
 * <p>
 * The accept rule is pure: a bot accepts a one-on-one duel when its aggression says so and the challenger is within {@link #MAX_LEVEL_GAP}
 * levels either way. Party duels are always declined (PhantomManager.declinePartyDuelChallenge).
 */
public final class BotDuels
{
	/** A bot accepts a challenger at most this many levels above or below it. */
	public static final int MAX_LEVEL_GAP = 5;
	/** A bot with less aggression than this declines every duel. */
	static final int MIN_AGGRESSION_TO_ACCEPT = 30;
	/** Only a bot with at least this aggression challenges (the rest only answer). */
	static final int MIN_AGGRESSION_TO_CHALLENGE = 60;
	/** The cold pass looks for a duel this often (game time). */
	static final long PASS_INTERVAL_MS = 10L * 60_000L;
	/** The chance that a pass holds a duel at all, in a town with a pair of willing bots. */
	static final double PASS_CHANCE = 0.25;

	private final Random _random;
	private final Consumer<ColdBot> _save;
	private final PvpReferee _referee;
	private long _nextPassAt;
	private static volatile boolean ENABLED = true;

	public BotDuels(Random random, Consumer<ColdBot> save, PvpReferee referee)
	{
		_random = random;
		_save = save;
		_referee = referee;
	}

	/** Bot duels on or off (module.ini BotDuels), cold and hot: off, no bot challenges and every challenge is declined, a real player's challenge included. */
	public static void setEnabled(boolean enabled)
	{
		ENABLED = enabled;
	}

	/**
	 * @param traits the bot's personality (null for a bot that is not loaded: it declines)
	 * @param selfLevel the bot's level
	 * @param challengerLevel the challenger's level
	 * @return whether it accepts a one-on-one duel
	 */
	public static boolean accepts(BotTraits traits, int selfLevel, int challengerLevel)
	{
		return ENABLED && (traits != null) && (traits.aggression() >= MIN_AGGRESSION_TO_ACCEPT) && (Math.abs(selfLevel - challengerLevel) <= MAX_LEVEL_GAP);
	}

	/**
	 * @param traits the bot's personality (null: it does not challenge)
	 * @return whether the bot is the kind that challenges someone to a duel
	 */
	public static boolean mayChallenge(BotTraits traits)
	{
		return ENABLED && (traits != null) && (traits.aggression() >= MIN_AGGRESSION_TO_CHALLENGE);
	}

	/**
	 * Cold duels: now and then (every {@link #PASS_INTERVAL_MS}, with {@link #PASS_CHANCE}) one willing bot challenges another in a town where both
	 * stand free and cold. The winner is rolled on the levels with the clan skirmish odds. Nothing changes but a line in each bot's log.
	 * @param now the time
	 * @param bots the bots
	 */
	public void pass(long now, List<ColdBot> bots)
	{
		if (!ENABLED || (now < _nextPassAt))
		{
			return;
		}
		_nextPassAt = now + PASS_INTERVAL_MS;
		if (_random.nextDouble() >= PASS_CHANCE)
		{
			return;
		}
		final Map<String, List<ColdBot>> byTown = new HashMap<>();
		for (ColdBot bot : bots)
		{
			if (free(bot) && _referee.free(bot.getId(), now))
			{
				byTown.computeIfAbsent(bot.getTown(), k -> new ArrayList<>()).add(bot);
			}
		}
		final List<String> towns = new ArrayList<>(byTown.keySet());
		while (!towns.isEmpty())
		{
			final String town = towns.remove(_random.nextInt(towns.size()));
			final List<ColdBot> here = byTown.get(town);
			final ColdBot challenger = here.get(_random.nextInt(here.size()));
			if (!mayChallenge(challenger.getTraits()))
			{
				continue;
			}
			final List<ColdBot> willing = new ArrayList<>();
			for (ColdBot other : here)
			{
				if ((other != challenger) && accepts(other.getTraits(), other.getLevel(), challenger.getLevel()))
				{
					willing.add(other);
				}
			}
			if (!willing.isEmpty())
			{
				duel(now, challenger, willing.get(_random.nextInt(willing.size())), town);
				return; // one duel per pass
			}
		}
	}

	/** @return whether the bot is cold, in a town and in no party */
	private static boolean free(ColdBot bot)
	{
		return (bot.getTown() != null) && ColdLife.IN_TOWN.equals(bot.getActivity()) && !bot.isHotLock() && (bot.getParty() == 0L);
	}

	private void duel(long now, ColdBot a, ColdBot b, String town)
	{
		final ColdBot first = (a.getId() <= b.getId()) ? a : b; // one lock order, so two passes never deadlock
		final ColdBot second = (first == a) ? b : a;
		synchronized (first)
		{
			synchronized (second)
			{
				if (!free(a) || !free(b))
				{
					return; // one went live, left town or joined a party since it was picked: no duel
				}
				final PvpReferee.Verdict verdict = _referee.fight(_random, now, List.of(a), List.of(b), a.getLevel(), 0, b.getLevel(), 0);
				if (verdict == null)
				{
					return; // one of them took another fight or penalty in this pass
				}
				final boolean aWins = verdict.firstWins(); // shortcut: level odds (the referee's skirmish odds), not a bot-versus-bot ColdMatchup (it only has monster rows); upgrade when a body-versus-body table exists
				log(now, a, b, aWins, town);
				log(now, b, a, !aWins, town);
			}
		}
	}

	private void log(long now, ColdBot bot, ColdBot other, boolean won, String town)
	{
		bot.getDecisions().add(now, null, (won ? "Won a friendly duel against " : "Lost a friendly duel against ") + other.getName() + " in " + town + " (nothing lost or won)");
		bot.setUpdatedAt(now);
		_save.accept(bot);
	}
}
