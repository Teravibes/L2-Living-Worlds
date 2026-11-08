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
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Zone;

/**
 * Bot against bot over a hunting spot. Cold: on a pass of the main tick (so clanless solos dispute too), two cold parties or solos (clan or none, never
 * one clan or allies) in a zone that is full dispute it, and {@link SpotDisputeRules} says who gives the spot up and who fights; a fight is the clan war
 * skirmish's paper fight when their clans are at war and both sides are free solos (a real death), and a paper duel otherwise (the loser leaves, no
 * experience lost, no karma: white bots duel, as on the hot path). Hot: {@link #answer} is the intruder's answer when a hot owner's ultimatum runs out
 * (PhantomManager). Whoever gives up a spot avoids that zone for a while (ColdRisk avoidZone, which the planner reads for hot and cold alike, and which
 * is no fake death). A unit with a hot member, a member in a player's party or one that just fought is never touched. Everything the game owns (clans,
 * the handoff, the save) comes in through {@link Env}, so this tests on its own.
 */
public final class SpotDisputes
{
	/** What the pass needs from the game. */
	public interface Env
	{
		/** @return whether both clans declared war on each other */
		boolean atWar(long clanA, long clanB);

		/** @return whether the clans (both real) are in one alliance */
		boolean allied(long clanA, long clanB);

		/** @return whether the bot is held on a clan quest */
		boolean onQuest(long botId);

		/** @return whether the bot is hot, going hot, or in a player's party (the handoff's isHot / isPartied) */
		boolean busy(long botId);

		/** @return the share of passes in which clans at war skirmish (0 turns the war fight off) */
		double skirmishPercent();

		/** Plays the clan war skirmish: the loser's death, the grudges, the clan log. @return false if it could not (then the duel path applies) */
		boolean warFight(ColdBot winner, ColdBot loser, String zone, long now);

		/** Stores the row after a cold change. */
		void save(ColdBot bot);
	}

	/** Bots that fought a clan war skirmish or a spot dispute, with when (sim time): neither fights again within {@link #FIGHT_PAUSE_MS}, so one loss is applied once. */
	private static final Map<Long, Long> FOUGHT = new ConcurrentHashMap<>();
	/** A bot that fought is left alone by both passes this long (one clan pass). */
	public static final long FIGHT_PAUSE_MS = 300_000L;
	private static volatile boolean ENABLED = true;

	private final Random _random;

	public SpotDisputes(Random random)
	{
		_random = random;
	}

	public static boolean enabled()
	{
		return ENABLED;
	}

	public static void setEnabled(boolean enabled)
	{
		ENABLED = enabled;
	}

	/** Records that the bot fought, so neither the war skirmishes nor the disputes put a second loss on it. */
	public static void fought(long botId, long now)
	{
		FOUGHT.put(botId, now);
	}

	public static boolean recentlyFought(long botId, long now)
	{
		final Long at = FOUGHT.get(botId);
		return (at != null) && (Math.abs(now - at) < FIGHT_PAUSE_MS);
	}

	/** One pass: at most one dispute per full zone. */
	public void pass(long now, List<ColdBot> bots, ColdLife.Context life, Env env)
	{
		FOUGHT.values().removeIf(at -> Math.abs(now - at) >= FIGHT_PAUSE_MS);
		if (!ENABLED || (life == null) || (life.occupancy() == null) || (life.risk() == null))
		{
			return;
		}
		final Map<String, List<ColdBot>> units = new HashMap<>(); // a party or a solo -> its members
		final Map<String, Boolean> broken = new HashMap<>(); // a unit with a member that is hot, busy or elsewhere is left alone
		for (ColdBot bot : bots)
		{
			final String key = (bot.getParty() != 0L) ? ("p" + bot.getParty()) : ("b" + bot.getId());
			units.computeIfAbsent(key, k -> new ArrayList<>()).add(bot);
			if (bot.isHotLock() || env.busy(bot.getId()) || (bot.getZone() == null) || !ColdLife.isHunting(bot.getActivity()) || env.onQuest(bot.getId()) || recentlyFought(bot.getId(), now))
			{
				broken.put(key, Boolean.TRUE);
			}
		}
		final Map<String, List<List<ColdBot>>> byZone = new HashMap<>();
		for (Map.Entry<String, List<ColdBot>> unit : units.entrySet())
		{
			final List<ColdBot> members = unit.getValue();
			if (broken.containsKey(unit.getKey()) || members.stream().anyMatch(m -> !m.getZone().equals(members.get(0).getZone())))
			{
				continue;
			}
			byZone.computeIfAbsent(members.get(0).getZone(), k -> new ArrayList<>()).add(members);
		}
		for (Map.Entry<String, List<List<ColdBot>>> entry : byZone.entrySet())
		{
			final Zone zone = life.catalog().zone(entry.getKey());
			final Integer count = life.occupancy().get(entry.getKey());
			if ((zone == null) || (count == null) || (count.intValue() < ZoneChooser.capacityOf(zone, life.travel().zoneCapacity())) || (entry.getValue().size() < 2))
			{
				continue; // the spot is not crowded
			}
			final List<List<ColdBot>> rivals = new ArrayList<>(entry.getValue());
			Collections.shuffle(rivals, _random);
			for (int i = 0; i < rivals.size(); i++)
			{
				for (int j = i + 1; j < rivals.size(); j++)
				{
					if (mayDispute(rivals.get(i), rivals.get(j), env))
					{
						if ((_random.nextDouble() * 100.0) < SpotDisputeRules.PASS_CHANCE_PERCENT)
						{
							dispute(rivals.get(i), rivals.get(j), entry.getKey(), now, life.risk().avoidMs(), env);
						}
						i = rivals.size(); // one dispute per zone and pass
						break;
					}
				}
			}
		}
	}

	private static ColdBot leader(List<ColdBot> unit)
	{
		ColdBot first = unit.get(0);
		for (ColdBot bot : unit)
		{
			if (bot.getId() < first.getId())
			{
				first = bot;
			}
		}
		return first;
	}

	private static int level(List<ColdBot> unit)
	{
		return (int) Math.round(unit.stream().mapToInt(ColdBot::getLevel).average().orElse(1));
	}

	/** @return whether two units may dispute: different clans (or none), not allies */
	private static boolean mayDispute(List<ColdBot> a, List<ColdBot> b, Env env)
	{
		final long clanA = leader(a).getClanId();
		final long clanB = leader(b).getClanId();
		return !((clanA > 0) && (clanA == clanB)) && !((clanA > 0) && (clanB > 0) && env.allied(clanA, clanB));
	}

	private void dispute(List<ColdBot> first, List<ColdBot> second, String zone, long now, long avoidMs, Env env)
	{
		final boolean firstOwns = leader(first).getId() < leader(second).getId(); // shortcut: the older bot (lower id) is taken to be the owner, the arrival time is not kept; upgrade when bots remember when they reached a spot
		final List<ColdBot> owner = firstOwns ? first : second;
		final List<ColdBot> intruder = firstOwns ? second : first;
		final ColdBot o = leader(owner);
		final ColdBot i = leader(intruder);
		// A war fight is the skirmish's: it needs the skirmishes on and free solos on both sides, as in ClanWars; anything else at war is a duel.
		final boolean war = env.atWar(o.getClanId(), i.getClanId());
		final boolean warFight = war && (env.skirmishPercent() > 0.0) && (owner.size() == 1) && (intruder.size() == 1) && (o.getParty() == 0L) && (i.getParty() == 0L);
		final SpotDisputeRules.Outcome outcome = SpotDisputeRules.decide(o.getTraits().aggression(), level(owner), i.getTraits().aggression(), level(intruder), war, false);
		if (outcome == SpotDisputeRules.Outcome.INTRUDER_YIELDS)
		{
			giveUpAll(intruder, o, zone, now, avoidMs, "was told off the spot by", env);
			return;
		}
		if (outcome == SpotDisputeRules.Outcome.OWNER_YIELDS)
		{
			giveUpAll(owner, i, zone, now, avoidMs, "was outmatched on the spot by", env);
			return;
		}
		final boolean ownerWins = SpotDisputeRules.ownerWins(level(owner), level(intruder), _random.nextDouble());
		final List<ColdBot> winners = ownerWins ? owner : intruder;
		final List<ColdBot> losers = ownerWins ? intruder : owner;
		boolean death = false;
		if (warFight)
		{
			// Only members of the leader's clan can be the pair that fights (a mixed-clan party has none otherwise: then it is a duel).
			final List<ColdBot> dead = inClanOf(losers);
			final List<ColdBot> won = inClanOf(winners);
			death = !dead.isEmpty() && !won.isEmpty() && env.warFight(won.get(_random.nextInt(won.size())), dead.get(_random.nextInt(dead.size())), zone, now);
		}
		for (ColdBot bot : first)
		{
			fought(bot.getId(), now);
		}
		for (ColdBot bot : second)
		{
			fought(bot.getId(), now);
		}
		giveUpAll(losers, leader(winners), zone, now, avoidMs, "lost the fight for the spot against", env);
		for (ColdBot bot : winners)
		{
			note(bot, now, "Won the fight for the spot in " + zone + " against " + leader(losers).getName() + (death ? " (clan war)" : " (a duel)"), env);
		}
	}

	private static List<ColdBot> inClanOf(List<ColdBot> unit)
	{
		final long clan = leader(unit).getClanId();
		final List<ColdBot> same = new ArrayList<>();
		for (ColdBot bot : unit)
		{
			if (bot.getClanId() == clan)
			{
				same.add(bot);
			}
		}
		return same;
	}

	/** Every member of the unit logs the loss and avoids the zone (stored at once, they are cold). */
	private static void giveUpAll(List<ColdBot> unit, ColdBot against, String zone, long now, long avoidMs, String how, Env env)
	{
		for (ColdBot bot : unit)
		{
			synchronized (bot)
			{
				if (markGaveUp(bot, against, zone, bot.getZone(), now, avoidMs, how, false))
				{
					env.save(bot);
				}
			}
		}
	}

	/**
	 * Marks the bot as avoiding the zone for a while and logs why. The planner reads {@code avoidZone} for hot and cold bots alike and moves the bot to
	 * another spot, a zone or a town; no death is faked.
	 * @param rowZone the zone on the row, which a cold bot must still be in (a hot bot's row zone is stale, so it is not compared)
	 * @return whether it was marked: false when the bot is not in the state this path owns (handoff race), so nothing is logged twice
	 */
	private static boolean markGaveUp(ColdBot bot, ColdBot against, String zone, String rowZone, long now, long avoidMs, String how, boolean hot)
	{
		if ((bot.isHotLock() != hot) || (!hot && !zone.equals(rowZone)))
		{
			return false; // went hot or cold, or already moved on: the dispute is dropped
		}
		final ColdRisk.State risk = bot.getRisk();
		bot.setRisk(new ColdRisk.State(risk.huntedSinceRestMs(), risk.deathZone(), risk.zoneDeaths(), risk.lastDeathAt(), zone, now + avoidMs));
		bot.getDecisions().add(now, null, "Gave up the hunting spot in " + zone + " and looks for another: it " + how + " " + against.getName());
		bot.setUpdatedAt(now);
		return true;
	}

	private static void note(ColdBot bot, long now, String text, Env env)
	{
		synchronized (bot)
		{
			if (bot.isHotLock())
			{
				return;
			}
			bot.getDecisions().add(now, null, text);
			bot.setUpdatedAt(now);
			env.save(bot);
		}
	}

	/**
	 * Hot: a hot owner's ultimatum to a hot intruder ran out. The intruder leaves (it avoids the zone, and the caller makes it plan now) or stands and fights
	 * back; the owner has already committed, so it never yields.
	 * @param ownerZone the zone of the owner's live body (the row's zone is null or stale for a hot bot)
	 * @param intruderZone the zone of the intruder's live body
	 * @return the outcome, or null when disputes are off, either bot is no longer hot, or they are not in one zone (nothing is logged or marked then)
	 */
	public static SpotDisputeRules.Outcome answer(ColdBot owner, ColdBot intruder, String ownerZone, String intruderZone, boolean war, long now, long avoidMs)
	{
		if (!ENABLED || !owner.isHotLock() || !intruder.isHotLock() || (ownerZone == null) || !ownerZone.equals(intruderZone) || recentlyFought(owner.getId(), now) || recentlyFought(intruder.getId(), now))
		{
			return null;
		}
		final SpotDisputeRules.Outcome outcome = SpotDisputeRules.decide(owner.getTraits().aggression(), owner.getLevel(), intruder.getTraits().aggression(), intruder.getLevel(), war, true);
		if (outcome == SpotDisputeRules.Outcome.INTRUDER_YIELDS)
		{
			// No ColdBot lock: the caller holds the phantom's data lock and the handoff takes the two the other way round.
			// shortcut: unlocked write of the risk field, upgrade if it is ever written from two threads at once.
			if (!markGaveUp(intruder, owner, ownerZone, intruderZone, now, avoidMs, "was warned off the spot by", true))
			{
				return null;
			}
			owner.getDecisions().add(now, null, "Warned " + intruder.getName() + " off its hunting spot in " + ownerZone + "; it left");
		}
		else
		{
			fought(owner.getId(), now);
			fought(intruder.getId(), now);
			owner.getDecisions().add(now, null, "Fights " + intruder.getName() + " for its hunting spot in " + ownerZone);
			intruder.getDecisions().add(now, null, "Fights " + owner.getName() + " back for the hunting spot in " + ownerZone);
		}
		return outcome;
	}
}
