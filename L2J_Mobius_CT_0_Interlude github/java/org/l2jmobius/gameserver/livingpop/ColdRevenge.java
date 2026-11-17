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
import java.util.function.BiConsumer;
import java.util.function.BiPredicate;
import java.util.function.Consumer;

import org.l2jmobius.gameserver.managers.PhantomPvpManager;

/**
 * The cold side of revenge, calls for help and corpse camping: a cold bot that remembers a killer (a {@link Revenge} entry against another
 * bot) and hunts the same zone with it may fight it on paper. The odds are the clan skirmish odds ({@link ClanGrudges#skirmishWinChance}) with
 * each helper adding levels to a side ({@link Revenge#winChance}). A side that is losing pulls in its cold clanmates who hunt the same
 * zone; the loser pays a death like any lost paper fight ({@link ColdLife#lostClash}). Cold bots meet only cold bots here: a hot bot fights
 * for real in PhantomManager. Runs on the resolver tick, at most every {@link #PASS_MS}.
 */
public final class ColdRevenge
{
	/** The wall-clock gap between passes. */
	static final long PASS_MS = 30_000L;
	/** The chance in 100, per pass, that a bot with a score to settle fights the killer it shares a zone with. */
	// shortcut: one flat number, not tuned against the hot rate of such meetings; measure it when a fight-rate study exists
	static final double FIGHT_PERCENT = 25.0;

	private final Random _random;
	private final Consumer<ColdBot> _save;
	private final BiConsumer<Integer, Integer> _clanGrudge;
	private final BiPredicate<Integer, Integer> _atWar;
	private final PvpReferee _referee;
	private final Map<Long, Long> _fought = new HashMap<>(); // (bot, bot) -> when they last fought on paper (wall clock; not saved)
	private long _nextAt;

	/**
	 * @param random the dice
	 * @param save writes a changed bot row
	 * @param clanGrudge adds a "member killed" grudge: the victim's clan toward the killer's clan
	 * @param atWar whether two clans are at war (ClanWars plays those fights; this pass leaves such pairs alone)
	 */
	public ColdRevenge(Random random, Consumer<ColdBot> save, BiConsumer<Integer, Integer> clanGrudge, BiPredicate<Integer, Integer> atWar, PvpReferee referee)
	{
		_referee = referee;
		_random = random;
		_save = save;
		_clanGrudge = clanGrudge;
		_atWar = atWar;
	}

	/**
	 * One pass.
	 * @param now the sim time
	 * @param wall the wall clock
	 * @param bots the bots
	 * @param life the world, or null to play none
	 * @return how many fights were played
	 */
	public int pass(long now, long wall, List<ColdBot> bots, ColdLife.Context life)
	{
		final Revenge.Settings settings = Revenge.settings();
		if (!settings.revenge() || (life == null) || (wall < _nextAt) || !PhantomPvpManager.pvpEnabled() || !PhantomPvpManager.betweenPhantomsEnabled())
		{
			return 0;
		}
		_nextAt = wall + PASS_MS;
		_fought.values().removeIf(at -> (wall - at) >= Revenge.PAIR_COOLDOWN_MS);
		final Map<Long, ColdBot> byId = new HashMap<>();
		final Map<String, List<ColdBot>> zones = new HashMap<>();
		for (ColdBot bot : bots)
		{
			if ((bot.getZone() != null) && !bot.isHotLock() && (bot.getParty() == 0L) && ColdLife.isHunting(bot.getActivity()))
			{
				byId.put(bot.getId(), bot);
				zones.computeIfAbsent(bot.getZone(), k -> new ArrayList<>()).add(bot);
			}
		}
		int fights = 0;
		for (List<ColdBot> group : zones.values())
		{
			for (ColdBot a : new ArrayList<>(group))
			{
				if (!_referee.free(a.getId(), now))
				{
					continue;
				}
				final ColdBot b = target(a, byId, group, now, wall, settings);
				if ((b != null) && fight(a, b, group, now, wall, life, settings))
				{
					fights++;
				}
			}
		}
		return fights;
	}

	/** @return the bot {@code a} goes after in this zone now, or null (nobody to settle with, a bad roll, or not a fair fight) */
	private ColdBot target(ColdBot a, Map<Long, ColdBot> byId, List<ColdBot> group, long now, long wall, Revenge.Settings settings)
	{
		final long camp = settings.corpseCamping() ? a.getRevenge().campVictim(wall) : 0L;
		if (camp != 0L)
		{
			final ColdBot b = byId.get(camp);
			// A camper waits for the bot to come back and meets it every pass, but only picks a fight it expects to win.
			return ((b != null) && group.contains(b) && free(a, b, now, wall, Revenge.CAMP_PAIR_COOLDOWN_MS) && (Revenge.fightChance(a.getLevel(), b.getLevel(), 100) >= 0.5)) ? b : null;
		}
		if (_random.nextDouble() * 100.0 >= FIGHT_PERCENT)
		{
			return null;
		}
		for (Revenge.Entry entry : a.getRevenge().entries(wall, settings.ttlMs()))
		{
			final ColdBot b = entry.human() ? null : byId.get(entry.id());
			// shortcut: targetLegal is always true, cold bots have no flag or karma model; add one with a cold PK system
			if ((b != null) && (b != a) && group.contains(b) && free(a, b, now, wall, Revenge.PAIR_COOLDOWN_MS) && ((a.getClanId() == 0L) || (a.getClanId() != b.getClanId())) //
				&& Revenge.mayAttack(settings, false, false, entry.lastAt(), wall, true, 0, a.getLevel(), b.getLevel(), 100))
			{
				return b;
			}
		}
		return null;
	}

	private static long pair(ColdBot a, ColdBot b)
	{
		return (Math.min(a.getId(), b.getId()) << 32) ^ Math.max(a.getId(), b.getId());
	}

	/** @return whether the pair may fight now: the referee has not claimed the target, their clans are not at war (ClanWars plays those), and they did not fight lately */
	private boolean free(ColdBot a, ColdBot b, long now, long wall, long cooldownMs)
	{
		return _referee.free(b.getId(), now) && !b.isHotLock() && Revenge.pairReady(_fought.getOrDefault(pair(a, b), 0L), wall, cooldownMs) //
			&& !((a.getClanId() > 0L) && (b.getClanId() > 0L) && _atWar.test((int) a.getClanId(), (int) b.getClanId()));
	}

	/** Clanmates of {@code bot} in the zone who are free to join (at most the setting's helpers). */
	private List<ColdBot> helpers(ColdBot bot, ColdBot other, List<ColdBot> group, List<ColdBot> taken, long now, Revenge.Settings settings)
	{
		final List<ColdBot> out = new ArrayList<>();
		if (bot.getClanId() <= 0L)
		{
			return out;
		}
		for (ColdBot mate : group)
		{
			if ((out.size() < settings.helpers()) && !mate.isHotLock() && (mate != bot) && (mate != other) && (mate.getClanId() == bot.getClanId()) && !taken.contains(mate) && _referee.free(mate.getId(), now) && (mate.getClanId() != other.getClanId()))
			{
				out.add(mate);
			}
		}
		return out;
	}

	/** @return whether the fight was played (false when the referee found one of the bots already claimed) */
	private boolean fight(ColdBot a, ColdBot b, List<ColdBot> group, long now, long wall, ColdLife.Context life, Revenge.Settings settings)
	{
		final String zone = a.getZone();
		// A side that expects to lose shouts for its clanmates in the zone (the same odds that make a hot bot call).
		List<ColdBot> helpA = List.of();
		List<ColdBot> helpB = List.of();
		if (Revenge.shouldCallForHelp(settings, PvpReferee.winChance(a.getLevel(), 0, b.getLevel(), 0), 0L, wall))
		{
			helpA = helpers(a, b, group, List.of(), now, settings);
		}
		if (Revenge.shouldCallForHelp(settings, PvpReferee.winChance(b.getLevel(), 0, a.getLevel(), 0), 0L, wall))
		{
			helpB = helpers(b, a, group, helpA, now, settings);
		}
		final List<ColdBot> sideA = new ArrayList<>(helpA);
		sideA.add(a);
		final List<ColdBot> sideB = new ArrayList<>(helpB);
		sideB.add(b);
		final PvpReferee.Verdict verdict = _referee.fight(_random, now, sideA, sideB, a.getLevel(), helpA.size(), b.getLevel(), helpB.size());
		if (verdict == null)
		{
			return false;
		}
		_fought.put(pair(a, b), wall);
		final boolean aWins = verdict.firstWins();
		final ColdBot winner = aWins ? a : b;
		final ColdBot loser = aWins ? b : a;
		final List<ColdBot> helpWinner = aWins ? helpA : helpB;
		final List<ColdBot> helpLoser = aWins ? helpB : helpA;
		if (winner.isHotLock())
		{
			_referee.release(sideA);
			_referee.release(sideB);
			return true; // it went hot meanwhile: no fight on paper
		}
		final int deaths;
		final List<DecisionLog.Event> events = new ArrayList<>();
		synchronized (loser)
		{
			if (loser.isHotLock() || !ColdLife.isHunting(loser.getActivity()))
			{
				_referee.release(sideA);
				_referee.release(sideB);
				return true; // it went hot or left the hunt meanwhile: no fight on paper
			}
			ColdLife.lostClash(loser, winner.getName() + " in a revenge fight in " + zone, life, events);
			// A paper fight never records the winner as a new killer (that would renew the grudge and feed the next fight); it only counts one more death
			// to a killer the loser already held against it.
			deaths = loser.getRevenge().addDeath(false, winner.getId(), wall, settings.ttlMs());
			if (Revenge.shouldGiveUp(settings, deaths, true))
			{
				loser.getRevenge().forget(false, winner.getId());
				final long avoidMs = (life.risk() != null) ? life.risk().avoidMs() : 3_600_000L;
				ColdLife.avoidZone(loser, zone, now, avoidMs);
				events.add(new DecisionLog.Event(null, "Gave up on " + winner.getName() + " after dying to it " + deaths + " times and leaves " + zone));
			}
			loser.getDecisions().addTick(now, events);
			loser.setUpdatedAt(now);
		}
		_save.accept(loser);
		if (!helpA.isEmpty())
		{
			note(a, now, "Called its clanmates for help against " + b.getName() + " in " + zone + ": " + helpA.size() + " came");
		}
		if (!helpB.isEmpty())
		{
			note(b, now, "Called its clanmates for help against " + a.getName() + " in " + zone + ": " + helpB.size() + " came");
		}
		for (ColdBot h : helpWinner)
		{
			note(h, now, "Came to help " + winner.getName() + " against " + loser.getName() + " in " + zone + " and won");
		}
		for (ColdBot h : helpLoser)
		{
			note(h, now, "Came to help " + loser.getName() + " against " + winner.getName() + " in " + zone + " and lost");
		}
		synchronized (winner)
		{
			winner.getRevenge().forget(false, loser.getId()); // the score is settled
			winner.getDecisions().add(now, null, "Beat " + loser.getName() + " in " + zone + ((winner == a) ? " (revenge)" : "") + (helpWinner.isEmpty() ? "" : (" with " + helpWinner.size() + " clanmate(s) helping")));
			if (Revenge.shouldCamp(settings, deaths, true))
			{
				winner.getRevenge().startCamp(loser.getId(), wall + settings.campMs());
				winner.getDecisions().add(now, null, "Waits in " + zone + " for " + loser.getName() + " to come back");
			}
			winner.setUpdatedAt(now);
		}
		_save.accept(winner);
		if ((loser.getClanId() > 0L) && (winner.getClanId() > 0L) && (loser.getClanId() != winner.getClanId()))
		{
			_clanGrudge.accept((int) loser.getClanId(), (int) winner.getClanId());
		}
		return true;
	}

	private void note(ColdBot bot, long now, String text)
	{
		bot.getDecisions().add(now, null, text);
		bot.setUpdatedAt(now);
		_save.accept(bot);
	}
}
