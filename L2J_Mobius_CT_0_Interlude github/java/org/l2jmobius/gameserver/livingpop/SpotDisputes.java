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

import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Zone;
import org.l2jmobius.gameserver.model.clan.Clan;

/**
 * Bot against bot over a hunting spot. Cold: on the clan pass, two cold parties or solos (clan or none, never one clan or allies) in a zone that is full
 * dispute it, and {@link SpotDisputeRules} says who gives the spot up and who fights; a fight is the clan war skirmish's paper fight when their clans
 * are at war (a real death), and a paper duel otherwise (the loser leaves, no experience lost, no karma: white bots duel, as on the hot path). Hot:
 * {@link #answer} is the intruder's answer when a hot owner's ultimatum runs out (PhantomManager). Whoever gives up a spot is marked wary of the
 * zone, which moves it to another spot through the planner's usual "left a zone that went bad" path, hot or cold. A bot with a real player
 * in its party, or any hot member, is never paper-decided: a hot unit is left to the live flow.
 */
final class SpotDisputes
{
	private static volatile boolean ENABLED = true;

	private final LivingClans _clans;
	private final Random _random;
	private final ColdBotDao _dao;

	SpotDisputes(LivingClans clans, Random random, ColdBotDao dao)
	{
		_clans = clans;
		_random = random;
		_dao = dao;
	}

	static boolean enabled()
	{
		return ENABLED;
	}

	static void setEnabled(boolean enabled)
	{
		ENABLED = enabled;
	}

	/** One clan pass: at most one dispute per full zone. */
	void pass(long now, List<ColdBot> bots, ColdLife.Context life)
	{
		if (!ENABLED || (life == null) || (life.occupancy() == null))
		{
			return;
		}
		final Map<String, List<ColdBot>> units = new HashMap<>(); // a party or a solo -> its members
		final Map<String, Boolean> broken = new HashMap<>(); // a unit with a member that is hot, busy or elsewhere is left alone
		for (ColdBot bot : bots)
		{
			final String key = (bot.getParty() != 0L) ? ("p" + bot.getParty()) : ("b" + bot.getId());
			units.computeIfAbsent(key, k -> new ArrayList<>()).add(bot);
			if (bot.isHotLock() || (bot.getZone() == null) || !ColdLife.isHunting(bot.getActivity()) || _clans.onQuest(bot.getId()))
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
					if (mayDispute(rivals.get(i), rivals.get(j)))
					{
						if ((_random.nextDouble() * 100.0) < SpotDisputeRules.PASS_CHANCE_PERCENT)
						{
							dispute(rivals.get(i), rivals.get(j), entry.getKey(), now, life);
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
	private static boolean mayDispute(List<ColdBot> a, List<ColdBot> b)
	{
		final long clanA = leader(a).getClanId();
		final long clanB = leader(b).getClanId();
		if ((clanA > 0) && (clanA == clanB))
		{
			return false;
		}
		final Clan ca = (clanA > 0) ? ClanTable.getInstance().getClan((int) clanA) : null;
		final Clan cb = (clanB > 0) ? ClanTable.getInstance().getClan((int) clanB) : null;
		return (ca == null) || (cb == null) || (ca.getAllyId() == 0) || (ca.getAllyId() != cb.getAllyId());
	}

	/** @return whether both clans declared war on each other (a war both sides declared, like the skirmishes) */
	static boolean atWar(long clanA, long clanB)
	{
		if ((clanA <= 0) || (clanB <= 0) || (clanA == clanB))
		{
			return false;
		}
		final Clan a = ClanTable.getInstance().getClan((int) clanA);
		final Clan b = ClanTable.getInstance().getClan((int) clanB);
		return (a != null) && (b != null) && a.isAtWarWith((int) clanB) && b.isAtWarWith((int) clanA);
	}

	private void dispute(List<ColdBot> first, List<ColdBot> second, String zone, long now, ColdLife.Context life)
	{
		final boolean firstOwns = leader(first).getId() < leader(second).getId(); // shortcut: the older bot (lower id) is taken to be the owner, the arrival time is not kept; upgrade when bots remember when they reached a spot
		final List<ColdBot> owner = firstOwns ? first : second;
		final List<ColdBot> intruder = firstOwns ? second : first;
		final ColdBot o = leader(owner);
		final ColdBot i = leader(intruder);
		final boolean war = atWar(o.getClanId(), i.getClanId());
		final SpotDisputeRules.Outcome outcome = SpotDisputeRules.decide(o.getTraits().aggression(), level(owner), i.getTraits().aggression(), level(intruder), war, false);
		if (outcome == SpotDisputeRules.Outcome.INTRUDER_YIELDS)
		{
			giveUpAll(intruder, o, zone, now, "was told off the spot by");
			return;
		}
		if (outcome == SpotDisputeRules.Outcome.OWNER_YIELDS)
		{
			giveUpAll(owner, i, zone, now, "was outmatched on the spot by");
			return;
		}
		final boolean ownerWins = SpotDisputeRules.ownerWins(level(owner), level(intruder), _random.nextDouble());
		final List<ColdBot> winners = ownerWins ? owner : intruder;
		final List<ColdBot> losers = ownerWins ? intruder : owner;
		if (war)
		{
			final ColdBot dead = losers.get(_random.nextInt(losers.size()));
			final ColdBot won = winners.get(_random.nextInt(winners.size()));
			_clans.warSkirmished(won, dead, zone, now, life); // the clan war death: a quarter of the experience, the clan grudge, the clan log
		}
		giveUpAll(losers, leader(winners), zone, now, "lost the fight for the spot against");
		for (ColdBot bot : winners)
		{
			note(bot, now, "Won the fight for the spot in " + zone + " against " + leader(losers).getName() + (war ? " (clan war)" : " (a duel)"));
		}
	}

	/** Every member of the unit logs the loss and leaves the zone for another spot (cold: stored at once; hot: kept with the live copy). */
	private void giveUpAll(List<ColdBot> unit, ColdBot against, String zone, long now, String how)
	{
		for (ColdBot bot : unit)
		{
			if (giveUp(bot, against, zone, now, how, false))
			{
				_dao.update(bot);
			}
		}
	}

	/** @return whether it gave up the spot: false when the bot is not in the state this path owns (handoff race), so nothing is logged twice */
	private static boolean giveUp(ColdBot bot, ColdBot against, String zone, long now, String how, boolean hot)
	{
		if (hot)
		{
			return markGaveUp(bot, against, zone, now, how, true); // shortcut: no ColdBot lock here, the caller holds the phantom's data lock and the handoff takes the two the other way round; upgrade if the risk field is ever written from two threads at once
		}
		synchronized (bot)
		{
			return markGaveUp(bot, against, zone, now, how, false);
		}
	}

	private static boolean markGaveUp(ColdBot bot, ColdBot against, String zone, long now, String how, boolean hot)
	{
		if ((bot.isHotLock() != hot) || !zone.equals(bot.getZone()))
		{
			return false; // went hot or cold, or already moved on: the dispute is dropped
		}
		final ColdRisk.State risk = bot.getRisk();
		final int deaths = zone.equals(risk.deathZone()) ? risk.zoneDeaths() : 0;
		bot.setRisk(new ColdRisk.State(risk.huntedSinceRestMs(), zone, Math.max(1, deaths), now, risk.avoidZone(), risk.avoidUntil()));
		bot.getDecisions().add(now, null, "Gave up the hunting spot in " + zone + " and looks for another: it " + how + " " + against.getName());
		bot.setUpdatedAt(now);
		return true;
	}

	private void note(ColdBot bot, long now, String text)
	{
		synchronized (bot)
		{
			if (bot.isHotLock())
			{
				return;
			}
			bot.getDecisions().add(now, null, text);
			bot.setUpdatedAt(now);
			_dao.update(bot);
		}
	}

	/**
	 * Hot: a hot owner's ultimatum to a hot intruder ran out. The intruder leaves (marked wary of the zone, so the planner moves it on) or stands and
	 * fights back; the owner has already committed, so it never yields.
	 * @return the outcome, or null when disputes are off or either bot is no longer hot (nothing is logged or marked then)
	 */
	static SpotDisputeRules.Outcome answer(ColdBot owner, ColdBot intruder, long now)
	{
		if (!ENABLED || !owner.isHotLock() || !intruder.isHotLock() || (owner.getZone() == null) || !owner.getZone().equals(intruder.getZone()))
		{
			return null;
		}
		final boolean war = atWar(owner.getClanId(), intruder.getClanId());
		final SpotDisputeRules.Outcome outcome = SpotDisputeRules.decide(owner.getTraits().aggression(), owner.getLevel(), intruder.getTraits().aggression(), intruder.getLevel(), war, true);
		if (outcome == SpotDisputeRules.Outcome.INTRUDER_YIELDS)
		{
			giveUp(intruder, owner, owner.getZone(), now, "was warned off the spot by", true);
			noteHot(owner, now, "Warned " + intruder.getName() + " off its hunting spot in " + owner.getZone() + "; it left");
		}
		else
		{
			noteHot(owner, now, "Fights " + intruder.getName() + " for its hunting spot in " + owner.getZone());
			noteHot(intruder, now, "Fights " + owner.getName() + " back for the hunting spot in " + owner.getZone());
		}
		return outcome;
	}

	private static void noteHot(ColdBot bot, long now, String text)
	{
		bot.getDecisions().add(now, null, text);
	}
}
