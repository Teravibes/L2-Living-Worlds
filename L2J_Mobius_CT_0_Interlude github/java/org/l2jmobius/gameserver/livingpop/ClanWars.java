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
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.util.StringUtil;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.clan.Clan;

/**
 * Living clans phase 6 (FPC-423, FPC-424): the wars, peaces and alliances living clans choose from their grudges and
 * temperament, through the server's own war and alliance records (the clan window shows them, the server saves them),
 * and the skirmishes between cold members of two clans at war who hunt the same zone. Runs on the clan pass.
 * <ul>
 * <li>A clan answers a war declared on it (every temperament), declares one when its grudge passes its temperament's
 * mark, joins its allies' wars (not a peaceful clan), and a bloodthirsty clan now and then picks a rival.</li>
 * <li>The server's rule holds: both clans at clan level 3 or more with {@code AltClanMembersForWar} members. A real
 * player's clan is only declared on by a bloodthirsty clan, and only when that clan's members gave it the grudge.</li>
 * <li>A war lasts {@code ClanWarMinDays}; then the clan stops its side once its grudge faded below its mark, and waits
 * {@code ClanPeaceDays} before another war on that clan.</li>
 * <li>Two living clans that like each other ally when one leads at clan level 5 (the server's rule), up to
 * {@code AltMaxNumOfClansInAlly} clans; a bloodthirsty clan never allies.</li>
 * </ul>
 */
final class ClanWars
{
	private static final Logger LOGGER = Logger.getLogger(ClanWars.class.getName());

	static final int WAR_CLAN_LEVEL = 3;
	static final int ALLY_CLAN_LEVEL = 5;

	private final LivingClans _clans;
	private final Random _random;
	private final ColdBotDao _dao;
	private long _lastPassAt;
	private final Map<Long, Long> _partiedAt = new HashMap<>(); // (clan, clan) -> when their members' party together last counted

	/** A bot in a hot clan war fight is claimed this long (the gap between hot war fights). */
	static final long HOT_FIGHT_MS = 120_000L;

	private final ClanWarBattles.Pending _pending = new ClanWarBattles.Pending(); // party battles waiting for their parties' numbers (no claims held)
	private final PvpReferee _referee; // a bot in a hot war fight is claimed here, so no cold PvP feature touches it either

	/** Members of two clans in one party count toward the clans liking each other at most this often. */
	static final long PARTY_CREDIT_MS = 6L * 3_600_000L;

	ClanWars(LivingClans clans, Random random, ColdBotDao dao, PvpReferee referee)
	{
		_clans = clans;
		_random = random;
		_dao = dao;
		_referee = referee;
	}

	/**
	 * One pass.
	 * @param now the time
	 * @param bots the bots
	 * @param life the world for the skirmishes, or null to play none
	 * @param host the party battles' measure, or null to play only the solo skirmishes
	 */
	void pass(long now, List<ColdBot> bots, ColdLife.Context life, ClanGoalDirector.Host host)
	{
		final ClanGrudges.Settings settings = ClanGrudges.settings();
		final double passDays = (_lastPassAt == 0L) ? 0.0 : Math.max(0L, now - _lastPassAt) / (double) ClanGrudges.DAY_MS;
		_lastPassAt = now;
		if (settings.wars())
		{
			for (int clanId : _clans.livingClanIds())
			{
				try
				{
					wars(clanId, now, passDays, settings);
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: the war pass of clan " + clanId + " failed: " + e.getMessage(), e);
				}
			}
			hotFights(now, bots);
			if (life != null)
			{
				skirmishes(now, bots, life, settings, host);
			}
		}
		partiedTogether(now, bots);
		if (settings.alliances())
		{
			alliances(now, settings);
		}
	}

	/** Members of two living clans hunting in one party: the clans come to like each other a little (at most once per {@link #PARTY_CREDIT_MS}). */
	private void partiedTogether(long now, List<ColdBot> bots)
	{
		final Map<Long, java.util.Set<Integer>> clansByParty = new HashMap<>();
		for (ColdBot bot : bots)
		{
			final int clanId = (int) bot.getClanId();
			if ((bot.getParty() != 0L) && (clanId > 0) && _clans.isLivingClan(clanId))
			{
				clansByParty.computeIfAbsent(bot.getParty(), k -> new java.util.HashSet<>()).add(clanId);
			}
		}
		for (java.util.Set<Integer> clans : clansByParty.values())
		{
			for (int a : clans)
			{
				for (int b : clans)
				{
					if ((a >= b) || (now - _partiedAt.getOrDefault(ClanGrudges.key(a, b), 0L)) < PARTY_CREDIT_MS)
					{
						continue;
					}
					_partiedAt.put(ClanGrudges.key(a, b), now);
					grudges().hitByClan(a, b, ClanGrudges.Hit.PARTIED, temper(a), now);
					grudges().hitByClan(b, a, ClanGrudges.Hit.PARTIED, temper(b), now);
				}
			}
		}
	}

	private ClanGrudges grudges()
	{
		return _clans.book().grudges();
	}

	private ClanGrudges.Temper temper(int clanId)
	{
		return ClanGrudges.settings().temper(_clans.stance(clanId));
	}

	/** @return whether the clan meets the server's rule to be at war */
	static boolean mayWar(Clan clan)
	{
		return (clan != null) && (clan.getLevel() >= WAR_CLAN_LEVEL) && (clan.getMembersCount() >= PlayerConfig.ALT_CLAN_MEMBERS_FOR_WAR);
	}

	private static boolean sameAlly(Clan a, Clan b)
	{
		return (a.getAllyId() != 0) && (a.getAllyId() == b.getAllyId());
	}

	/** @return whether this clan may declare war on the other now */
	private boolean mayDeclare(Clan clan, Clan other, long now)
	{
		return (other != null) && (other != clan) && !clan.isAtWarWith(other.getId()) && !sameAlly(clan, other) && mayWar(clan) && mayWar(other) && !grudges().inPeace(clan.getId(), other.getId(), now);
	}

	private void declare(Clan clan, Clan other, long now, String why)
	{
		ClanTable.getInstance().storeClanWars(clan.getId(), other.getId());
		grudges().warStarted(clan.getId(), other.getId(), now);
		LivingClans.logClan(clan.getId(), "Declared war on " + other.getName() + " (" + why + ")");
		LOGGER.info("LivingPopulation: clan " + clan.getName() + " declared war on " + other.getName() + " (" + why + ").");
	}

	private void wars(int clanId, long now, double passDays, ClanGrudges.Settings settings)
	{
		final Clan clan = ClanTable.getInstance().getClan(clanId);
		if (clan == null)
		{
			return;
		}
		final ClanGrudges grudges = grudges();
		final ClanRules.Stance stance = _clans.stance(clanId);
		final ClanGrudges.Temper temper = settings.temper(stance);
		// A war the server no longer has (the other side or a player ended it) is forgotten.
		for (int other : grudges.warsOf(clanId))
		{
			if (!clan.isAtWarWith(other))
			{
				grudges.warGone(clanId, other);
			}
		}
		// Peace: an old enough war whose grudge faded.
		for (int otherId : grudges.warsOf(clanId))
		{
			final double grudge = grudges.towardClan(clanId, otherId, temper, now);
			if (ClanGrudges.wantsPeace(temper, grudge, grudges.warSince(clanId, otherId), now, settings.warMinDays()))
			{
				final Clan other = ClanTable.getInstance().getClan(otherId);
				if (!stopOwnSide(clan, other, otherId))
				{
					continue; // the delete failed: still at war, tried again on the next pass
				}
				grudges.peace(clanId, otherId, now + (long) (settings.peaceDays() * ClanGrudges.DAY_MS));
				LivingClans.logClan(clanId, "Stopped the war with " + ((other == null) ? "a gone clan" : other.getName()));
				LOGGER.info("LivingPopulation: clan " + clan.getName() + " stopped its war with " + ((other == null) ? otherId : other.getName()) + ".");
			}
		}
		if (!mayWar(clan))
		{
			return;
		}
		// Answer a war declared on it.
		for (int attackerId : new ArrayList<>(clan.getAttackerList()))
		{
			final Clan attacker = ClanTable.getInstance().getClan(attackerId);
			if (mayDeclare(clan, attacker, now))
			{
				declare(clan, attacker, now, "answering their declaration");
			}
		}
		// Join the allies' wars (a peaceful clan does not).
		if ((clan.getAllyId() != 0) && (temper.warAt() > 0))
		{
			for (Clan ally : ClanTable.getInstance().getClanAllies(clan.getAllyId()))
			{
				if (ally == clan)
				{
					continue;
				}
				for (int enemyId : new ArrayList<>(ally.getWarList()))
				{
					final Clan enemy = ClanTable.getInstance().getClan(enemyId);
					if (mayDeclare(clan, enemy, now) && (_clans.isLivingClan(enemyId) || (stance == ClanRules.Stance.BLOODTHIRSTY)))
					{
						declare(clan, enemy, now, "standing with its ally " + ally.getName());
						grudges.hitByClan(clanId, ally.getId(), ClanGrudges.Hit.SAME_SIDE, temper, now);
					}
				}
			}
		}
		// Its own grudges.
		int started = grudges.warsOf(clanId).size();
		for (Clan other : ClanTable.getInstance().getClans())
		{
			if (!mayDeclare(clan, other, now))
			{
				continue;
			}
			final boolean living = _clans.isLivingClan(other.getId());
			if (!living && !(settings.warOnPlayerClans() && (stance == ClanRules.Stance.BLOODTHIRSTY)))
			{
				continue; // a real player's clan: only a bloodthirsty clan, and only from a grudge its members earned
			}
			if (ClanGrudges.declares(temper, grudges.towardClan(clanId, other.getId(), temper, now), started))
			{
				declare(clan, other, now, "a grudge");
				started++;
			}
		}
		// A bloodthirsty clan with no war picks a rival now and then (living clans only).
		if ((started == 0) && (temper.rivalPercentPerDay() > 0.0) && (_random.nextDouble() < ((temper.rivalPercentPerDay() / 100.0) * passDays)))
		{
			final List<Clan> pool = new ArrayList<>();
			for (int otherId : _clans.livingClanIds())
			{
				final Clan other = ClanTable.getInstance().getClan(otherId);
				if (mayDeclare(clan, other, now))
				{
					pool.add(other);
				}
			}
			if (!pool.isEmpty())
			{
				declare(clan, pool.get(_random.nextInt(pool.size())), now, "picked as a rival");
			}
		}
	}

	private volatile Map<Long, ColdBot> _botsById = new HashMap<>(); // the bots of the latest pass, for the enemy's decision log when a fight starts

	/**
	 * A live (hot) member of a clan at war with another clan (both sides declared) may look for a fight: when its aggression says so, the phantom tick
	 * (PhantomManager.requestLivingWarFight) starts a fight with the nearest enemy clan member in sight whose level is within the fair gap. The server's own
	 * rules then decide flags, karma and war kills. Both fighters, when bots, are claimed by the referee, so no cold PvP feature takes them for a while.
	 */
	private void hotFights(long now, List<ColdBot> bots)
	{
		Map<Long, Player> live = null;
		final Map<Long, ColdBot> byId = new HashMap<>(); // only this pass; the asks hold the latest copy through _botsById
		for (ColdBot b : bots)
		{
			byId.put(b.getId(), b);
		}
		_botsById = byId;
		if (!LivingClans.WAR_FIGHTS)
		{
			return;
		}
		for (ColdBot bot : bots)
		{
			final int clanId = (int) bot.getClanId();
			if ((clanId <= 0) || !bot.isHotLock() || (bot.getParty() != 0L) || !ColdLife.isHunting(bot.getActivity()) || _clans.onQuest(bot.getId()) || !_referee.free(bot.getId(), now) || !_clans.isLivingClan(clanId) || !ClanWarFights.wants(bot.getTraits().aggression(), _random.nextInt(100)) || !hasMutualWar(clanId))
			{
				continue;
			}
			if (live == null)
			{
				live = PhantomManager.getInstance().livingPopulationPhantoms();
			}
			final Player fighter = live.get(bot.getId());
			if (fighter == null)
			{
				continue;
			}
			PhantomManager.getInstance().requestLivingWarFight(fighter, LivingClans.WAR_FIGHT_PLAYERS, enemy ->
			{
				final long enemyBotId = PhantomManager.getInstance().livingBotIdOf(enemy);
				final long when = LivingClock.now();
				_referee.mark(bot.getId(), when, HOT_FIGHT_MS); // the fight has begun: claimed for the old 120 s gap between hot fights, not the cold window
				if (enemyBotId > 0)
				{
					_referee.mark(enemyBotId, when, HOT_FIGHT_MS);
				}
				final ColdBot enemyBot = (enemyBotId > 0) ? _botsById.get(enemyBotId) : null;
				final String enemyClan = (enemy.getClan() == null) ? "?" : enemy.getClan().getName();
				bot.getDecisions().add(when, null, "Fights " + enemy.getName() + " of the enemy clan " + enemyClan + " (clan war)");
				if (enemyBot != null)
				{
					enemyBot.getDecisions().add(when, null, "Is attacked by " + fighter.getName() + " of the enemy clan (clan war)");
				}
				LOGGER.info("LivingPopulation: clan war fight: " + fighter.getName() + " (level " + fighter.getLevel() + ", " + fighter.getClan().getName() + ") fights " + enemy.getName() + " (level " + enemy.getLevel() + ", " + enemyClan + ")" + ((enemyBot == null) ? " [real player]" : "") + ".");
			});
		}
	}

	/** @return whether this clan and another have each declared war on the other */
	private static boolean hasMutualWar(int clanId)
	{
		final Clan clan = ClanTable.getInstance().getClan(clanId);
		if (clan == null)
		{
			return false;
		}
		for (int otherId : clan.getWarList())
		{
			final Clan other = ClanTable.getInstance().getClan(otherId);
			if ((other != null) && other.isAtWarWith(clanId))
			{
				return true;
			}
		}
		return false;
	}

	/**
	 * Two living clans at war with each other (both sides declared, so both may fight) whose free cold members hunt the same zone may meet: one member each,
	 * the win rolled on their levels; the loser dies with the quarter experience loss of a clan war death, and its clan's grudge grows.
	 */
	private void skirmishes(long now, List<ColdBot> bots, ColdLife.Context life, ClanGrudges.Settings settings, ClanGoalDirector.Host host)
	{
		if (settings.skirmishPercent() <= 0.0)
		{
			return;
		}
		final Map<Integer, Map<String, List<ColdBot>>> hunters = new HashMap<>(); // clan -> zone -> its free cold members there
		for (ColdBot bot : bots)
		{
			final int clanId = (int) bot.getClanId();
			if ((clanId > 0) && (bot.getZone() != null) && !bot.isHotLock() && (bot.getParty() == 0L) && ColdLife.isHunting(bot.getActivity()) && !_clans.onQuest(bot.getId()) && _referee.free(bot.getId(), now) && _clans.isLivingClan(clanId))
			{
				hunters.computeIfAbsent(clanId, k -> new HashMap<>()).computeIfAbsent(_clans.groundOf(bot.getZone()), k -> new ArrayList<>()).add(bot);
			}
		}
		final Map<Long, ColdBot> byId = new HashMap<>();
		final List<ClanWarBattles.Fighter> partied = new ArrayList<>();
		for (ColdBot bot : bots)
		{
			if (bot.getParty() != 0L)
			{
				final int clanId = (int) bot.getClanId();
				final boolean ready = (clanId > 0) && (bot.getZone() != null) && ColdLife.isHunting(bot.getActivity()) && !_clans.onQuest(bot.getId()) && _referee.free(bot.getId(), now) && _clans.isLivingClan(clanId);
				partied.add(new ClanWarBattles.Fighter(bot.getId(), clanId, bot.getParty(), (bot.getZone() == null) ? null : _clans.groundOf(bot.getZone()), bot.isHotLock(), ready));
				byId.put(bot.getId(), bot);
			}
		}
		final java.util.Set<Long> hotParties = ClanWarBattles.hotParties(partied);
		final Map<Integer, Map<String, Map<Long, List<Long>>>> squads = new HashMap<>(); // clan -> ground -> party -> its ready members of that clan
		for (ClanWarBattles.Fighter f : partied)
		{
			if (f.ready() && !squads.containsKey(f.clanId()))
			{
				squads.put(f.clanId(), ClanWarBattles.sides(partied, hotParties, f.clanId()));
			}
		}
		final java.util.Set<Integer> clanIds = new java.util.TreeSet<>(hunters.keySet());
		clanIds.addAll(squads.keySet());
		final java.util.Set<Long> visited = new java.util.HashSet<>();
		for (int clanId : clanIds)
		{
			final Clan clan = ClanTable.getInstance().getClan(clanId);
			if (clan == null)
			{
				continue;
			}
			for (int otherId : new ArrayList<>(clan.getWarList()))
			{
				if ((otherId <= clanId) || !(hunters.containsKey(otherId) || squads.containsKey(otherId)))
				{
					continue; // each pair once
				}
				final Clan other = ClanTable.getInstance().getClan(otherId);
				if ((other == null) || !other.isAtWarWith(clanId))
				{
					continue; // only a war both sides declared
				}
				final List<String> shared = new ArrayList<>(hunters.getOrDefault(clanId, Map.of()).keySet());
				shared.retainAll(hunters.getOrDefault(otherId, Map.of()).keySet());
				final List<String> sharedParty = new ArrayList<>(squads.getOrDefault(clanId, Map.of()).keySet());
				sharedParty.retainAll(squads.getOrDefault(otherId, Map.of()).keySet());
				visited.add(ClanWarBattles.Pending.keyOf(clanId, otherId));
				final ClanWarBattles.Pair waiting = LivingClans.warBattlesEnabled() ? _pending.next(clanId, otherId, p -> has(squads.get(clanId), p.ground(), p.partyA()) && has(squads.get(otherId), p.ground(), p.partyB())) : null;
				if (((shared.isEmpty() && sharedParty.isEmpty()) && (waiting == null)) || ((waiting == null) && ((_random.nextDouble() * 100.0) >= settings.skirmishPercent())))
				{
					continue;
				}
				if (LivingClans.warBattlesEnabled() && ((waiting != null) || !sharedParty.isEmpty()))
				{
					final ClanWarBattles.Pair pair = (waiting != null) ? waiting : pick(sharedParty.get(_random.nextInt(sharedParty.size())), clanId, otherId, squads.get(clanId), squads.get(otherId));
					final Battle result = battle(now, pair, clan, other, squads.get(clanId), squads.get(otherId), byId, life, host);
					if (result == Battle.WAITING)
					{
						_pending.waited(pair); // no claim is held; it fights on a later pass, as long as both parties still qualify
					}
					else
					{
						_pending.done(clanId, otherId);
					}
					if (result == Battle.FOUGHT)
					{
						continue; // one fight pair per clan pair per pass: the parties met
					}
				}
				if (shared.isEmpty())
				{
					continue;
				}
				final String zone = shared.get(_random.nextInt(shared.size()));
				final List<ColdBot> mine = hunters.get(clanId).get(zone);
				final List<ColdBot> theirs = hunters.get(otherId).get(zone);
				final ColdBot a = mine.get(_random.nextInt(mine.size()));
				final ColdBot b = theirs.get(_random.nextInt(theirs.size()));
				final PvpReferee.Verdict verdict = _referee.fight(_random, now, List.of(a), List.of(b), a.getLevel(), 0, b.getLevel(), 0);
				if (verdict == null)
				{
					continue; // one of them took another fight or penalty in this pass
				}
				final boolean aWins = verdict.firstWins();
				final ColdBot winner = aWins ? a : b;
				final ColdBot loser = aWins ? b : a;
				final Clan winnerClan = aWins ? clan : other;
				final Clan loserClan = aWins ? other : clan;
				skirmished(winner, loser, winnerClan, loserClan, zone, now, life);
			}
		}
		_pending.keepOnly(visited);
	}

	private static boolean has(Map<String, Map<Long, List<Long>>> grounds, String ground, long party)
	{
		return (grounds != null) && grounds.containsKey(ground) && grounds.get(ground).containsKey(party);
	}

	/** @return a random party of each clan in the ground, as the pair to fight */
	private ClanWarBattles.Pair pick(String ground, int clanA, int clanB, Map<String, Map<Long, List<Long>>> groundsA, Map<String, Map<Long, List<Long>>> groundsB)
	{
		final List<Long> keysA = new ArrayList<>(groundsA.get(ground).keySet());
		final List<Long> keysB = new ArrayList<>(groundsB.get(ground).keySet());
		return new ClanWarBattles.Pair(clanA, clanB, ground, keysA.get(_random.nextInt(keysA.size())), keysB.get(_random.nextInt(keysB.size())));
	}

	/** How a party battle went: fought, not fought and the solo skirmish may go on, or waiting for the parties' numbers to be measured. */
	private enum Battle
	{
		FOUGHT, NONE, WAITING
	}

	/**
	 * Two parties of two clans at war in one hunting ground fight as parties, settled as a duel is (ColdOlympiad.duel) with lists: each side as the other's
	 * foes ({@link ClanRules#asFoes}), one averaged fight each way, the winner rolled from the two strengths ({@link ClanRules#clashStrength}). Who falls is
	 * rolled from the fight ({@link ClanWarBattles}), as a siege's clash is.<br>
	 * shortcut: the numbers are the cold 4.0 raid measure on a reference boss (no 2.0 fallback, no party buffs gain: the buffers' multiple), as a duel's; upgrade with a measure on the
	 * parties' own bodies.
	 * @return how it went: nothing is claimed or changed unless it was fought
	 */
	private Battle battle(long now, ClanWarBattles.Pair pair, Clan clanA, Clan clanB, Map<String, Map<Long, List<Long>>> groundsA, Map<String, Map<Long, List<Long>>> groundsB, Map<Long, ColdBot> byId, ColdLife.Context life, ClanGoalDirector.Host host)
	{
		if (host == null)
		{
			return Battle.NONE;
		}
		final String ground = pair.ground();
		final List<ColdBot> sideA = bots(groundsA.get(ground).get(pair.partyA()), byId); // the pair qualified this pass: both parties are in the ready squads
		final List<ColdBot> sideB = bots(groundsB.get(ground).get(pair.partyB()), byId);
		int top = 0;
		for (ColdBot bot : sideA)
		{
			top = Math.max(top, bot.getLevel());
		}
		for (ColdBot bot : sideB)
		{
			top = Math.max(top, bot.getLevel());
		}
		final PartyMeasure measure = host.partyMeasure(top);
		if (measure == null)
		{
			return Battle.NONE;
		}
		final List<ColdBot> everyone = new ArrayList<>(sideA);
		everyone.addAll(sideB);
		if (!_referee.claim(now, everyone))
		{
			return Battle.NONE; // one of them took another fight or penalty in this pass
		}
		final List<RaidPlanner.Member> teamA = new ArrayList<>();
		final List<RaidPlanner.Member> teamB = new ArrayList<>();
		for (ColdBot bot : everyone)
		{
			final RaidPlanner.Member member = measure.member().apply(bot);
			if (member == null)
			{
				_referee.release(everyone);
				return Battle.WAITING; // its numbers are still being measured: no claim kept, the pair waits for a later pass
			}
			(sideA.contains(bot) ? teamA : teamB).add(member);
		}
		final RaidPlanner.Params params = measure.params();
		final RaidPlanner.Team aKills = RaidPlanner.fight(ClanRules.asFoes(clanB.getId(), teamB, measure.pDef(), measure.mDef(), params, 1.0, null), teamA, params, null);
		final RaidPlanner.Team bKills = RaidPlanner.fight(ClanRules.asFoes(clanA.getId(), teamA, measure.pDef(), measure.mDef(), params, 1.0, null), teamB, params, null);
		final double sa = ClanRules.clashStrength(aKills);
		final double sb = ClanRules.clashStrength(bKills);
		final boolean aWins = ClanWarBattles.firstWins(sa, sb, damage(teamA), damage(teamB), _random.nextDouble());
		final boolean timedOut = (sa + sb) <= 0.0;
		final RaidPlanner.Team won = aWins ? aKills : bKills;
		final double winnerStrength = aWins ? sa : sb;
		final double loserStrength = aWins ? sb : sa;
		final List<ColdBot> winners = aWins ? sideA : sideB;
		final List<ColdBot> losers = aWins ? sideB : sideA;
		final List<Long> winnersDead = ClanWarBattles.fallen(ids(winners), ClanWarBattles.winnerFall(won.ratio(), timedOut), _random);
		final List<Long> losersDead = ClanWarBattles.fallen(ids(losers), ClanWarBattles.loserFall(winnerStrength, loserStrength), _random);
		battled(now, ground, aWins ? clanA : clanB, aWins ? clanB : clanA, winners, losers, winnersDead, losersDead, everyone, life);
		return Battle.FOUGHT;
	}

	/** Applies a party battle's result: a death for each who fell, a line for every member, one grudge for the losing clan, the clans' logs. */
	private void battled(long now, String zone, Clan winnerClan, Clan loserClan, List<ColdBot> winners, List<ColdBot> losers, List<Long> winnersDead, List<Long> losersDead, List<ColdBot> everyone, ColdLife.Context life)
	{
		for (ColdBot bot : everyone)
		{
			if (bot.isHotLock())
			{
				_referee.release(everyone); // a member turned hot before the result: the hot side owns it, the battle never happened
				return;
			}
		}
		final String winnerName = leader(winners).getName() + " of clan " + winnerClan.getName();
		final String loserName = leader(losers).getName() + " of clan " + loserClan.getName();
		final List<ColdBot> stopped = new ArrayList<>();
		apply(now, zone, winners, winnersDead, loserName, true, life, stopped);
		apply(now, zone, losers, losersDead, winnerName, false, life, stopped);
		if (!stopped.isEmpty())
		{
			_referee.release(stopped); // stopped hunting before the result: it took no part, its claim goes back
		}
		grudges().hitByClan(loserClan.getId(), winnerClan.getId(), ClanGrudges.Hit.SKIRMISH_LOST, temper(loserClan.getId()), now);
		LivingClans.logClan(loserClan.getId(), "The party of " + loserName + " lost to the party of " + winnerName + " in " + zone + " (" + losersDead.size() + " of " + losers.size() + " fell)");
		LivingClans.logClan(winnerClan.getId(), "The party of " + winnerName + " beat the party of " + loserName + " in " + zone + " (" + winnersDead.size() + " of " + winners.size() + " fell)");
	}

	private void apply(long now, String zone, List<ColdBot> side, List<Long> dead, String foeName, boolean won, ColdLife.Context life, List<ColdBot> stopped)
	{
		for (ColdBot bot : side)
		{
			synchronized (bot)
			{
				if (!ColdLife.isHunting(bot.getActivity()))
				{
					stopped.add(bot);
					continue;
				}
				bot.getDecisions().add(now, null, "Fought the party of " + foeName + " (clan war) in " + zone + ": " + (won ? "won" : "lost"));
				if (dead.contains(bot.getId()))
				{
					final List<DecisionLog.Event> events = new ArrayList<>();
					ColdLife.lostWarSkirmish(bot, "the party of " + foeName + " (clan war) in " + zone, life, events);
					bot.getDecisions().addTick(now, events);
				}
				bot.setUpdatedAt(now);
				_dao.update(bot);
			}
		}
	}

	private static List<ColdBot> bots(List<Long> ids, Map<Long, ColdBot> byId)
	{
		final List<ColdBot> out = new ArrayList<>();
		for (long id : ids)
		{
			out.add(byId.get(id));
		}
		return out;
	}

	private static List<Long> ids(List<ColdBot> bots)
	{
		final List<Long> out = new ArrayList<>();
		for (ColdBot bot : bots)
		{
			out.add(bot.getId());
		}
		return out;
	}

	/** @return the highest level of the side (its first on a tie), the one its battle lines name */
	private static ColdBot leader(List<ColdBot> side)
	{
		ColdBot best = side.get(0);
		for (ColdBot bot : side)
		{
			if (bot.getLevel() > best.getLevel())
			{
				best = bot;
			}
		}
		return best;
	}

	private static double damage(List<RaidPlanner.Member> team)
	{
		double sum = 0.0;
		for (RaidPlanner.Member m : team)
		{
			sum += m.dps();
		}
		return sum;
	}

	/**
	 * How a party battle measures a bot.
	 * @param member a bot's numbers against the reference boss (null while it is being measured)
	 * @param pDef the reference boss's P.Def (the numbers' damage was measured on it)
	 * @param mDef its M.Def
	 * @param params the fight's terms
	 */
	record PartyMeasure(java.util.function.Function<ColdBot, RaidPlanner.Member> member, double pDef, double mDef, RaidPlanner.Params params)
	{
	}

	void skirmished(ColdBot winner, ColdBot loser, Clan winnerClan, Clan loserClan, String zone, long now, ColdLife.Context life)
	{
		synchronized (loser)
		{
			if (loser.isHotLock() || !ColdLife.isHunting(loser.getActivity()))
			{
				_referee.release(List.of(winner, loser)); // the fight never happened: give both claims back
				return;
			}
			final List<DecisionLog.Event> events = new ArrayList<>();
			ColdLife.lostWarSkirmish(loser, winner.getName() + " of the clan " + winnerClan.getName() + " (clan war) in " + zone, life, events);
			loser.getDecisions().addTick(now, events);
			loser.setUpdatedAt(now);
			_dao.update(loser);
		}
		synchronized (winner)
		{
			winner.getDecisions().add(now, null, "Beat " + loser.getName() + " of the enemy clan " + loserClan.getName() + " in " + zone);
			winner.setUpdatedAt(now);
			_dao.update(winner);
		}
		grudges().hitByClan(loserClan.getId(), winnerClan.getId(), ClanGrudges.Hit.SKIRMISH_LOST, temper(loserClan.getId()), now);
		LivingClans.logClan(loserClan.getId(), loser.getName() + " fell to " + winner.getName() + " of " + winnerClan.getName() + " in " + zone);
		LivingClans.logClan(winnerClan.getId(), winner.getName() + " beat " + loser.getName() + " of " + loserClan.getName() + " in " + zone);
	}

	/**
	 * Stops this clan's side of a war only. The server's {@code ClanTable.deleteClanWars} deletes the rows of both sides from {@code clan_wars}
	 * while clearing only this side in memory, so a war the other clan declared on its own would be gone after a restart; this deletes only this
	 * clan's row and clears the same in memory, with the server's messages.
	 */
	private static boolean stopOwnSide(Clan clan, Clan other, int otherId)
	{
		try (java.sql.Connection con = org.l2jmobius.commons.database.DatabaseFactory.getConnection();
			java.sql.PreparedStatement ps = con.prepareStatement("DELETE FROM clan_wars WHERE clan1=? AND clan2=?"))
		{
			ps.setInt(1, clan.getId());
			ps.setInt(2, otherId);
			ps.execute();
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: could not stop the war of clan " + clan.getName() + ": " + e.getMessage(), e);
			return false; // nothing changed in memory either: tried again on the next pass
		}
		// The server's own stop war tells its listeners (ClanTable.deleteClanWars); this does the same.
		if (org.l2jmobius.gameserver.model.events.EventDispatcher.getInstance().hasListener(org.l2jmobius.gameserver.model.events.EventType.ON_CLAN_WAR_FINISH))
		{
			org.l2jmobius.gameserver.model.events.EventDispatcher.getInstance().notifyEventAsync(new org.l2jmobius.gameserver.model.events.holders.clan.OnClanWarFinish(clan, other));
		}
		clan.getWarList().remove(otherId); // Clan.deleteEnemyClan takes a Clan, and the other may be gone
		clan.broadcastClanStatus();
		org.l2jmobius.gameserver.network.serverpackets.SystemMessage msg = new org.l2jmobius.gameserver.network.serverpackets.SystemMessage(org.l2jmobius.gameserver.network.SystemMessageId.THE_WAR_AGAINST_S1_CLAN_HAS_BEEN_STOPPED);
		msg.addString((other == null) ? "" : other.getName());
		clan.broadcastToOnlineMembers(msg);
		if (other != null)
		{
			other.deleteAttackerClan(clan);
			other.broadcastClanStatus();
			msg = new org.l2jmobius.gameserver.network.serverpackets.SystemMessage(org.l2jmobius.gameserver.network.SystemMessageId.THE_CLAN_S1_HAS_DECIDED_TO_STOP_THE_WAR);
			msg.addString(clan.getName());
			other.broadcastToOnlineMembers(msg);
		}
		return true;
	}

	/** Living clans that like each other ally: a level 5 clan leads, the others join, up to the server's alliance size. */
	private void alliances(long now, ClanGrudges.Settings settings)
	{
		final ClanGrudges grudges = grudges();
		final List<Integer> ids = _clans.livingClanIds();
		for (int clanId : ids)
		{
			final Clan clan = ClanTable.getInstance().getClan(clanId);
			if ((clan == null) || (_clans.stance(clanId) == ClanRules.Stance.BLOODTHIRSTY) || (clan.getAllyPenaltyExpiryTime() > now) || (clan.getDissolvingExpiryTime() > now))
			{
				continue;
			}
			final boolean leads = clan.getAllyId() == clan.getId();
			if ((clan.getAllyId() != 0) && !leads)
			{
				continue; // only an alliance's leader takes in new clans
			}
			if (!leads && (clan.getLevel() < ALLY_CLAN_LEVEL))
			{
				continue;
			}
			final ClanGrudges.Temper temper = temper(clanId);
			for (int otherId : ids)
			{
				if (otherId == clanId)
				{
					continue;
				}
				final Clan other = ClanTable.getInstance().getClan(otherId);
				if ((other == null) || (other.getAllyId() != 0) || (_clans.stance(otherId) == ClanRules.Stance.BLOODTHIRSTY) || clan.isAtWarWith(otherId) || other.isAtWarWith(clanId) || (other.getAllyPenaltyExpiryTime() > now) || (other.getDissolvingExpiryTime() > now))
				{
					continue;
				}
				if (!ClanGrudges.allies(grudges.towardClan(clanId, otherId, temper, now), grudges.towardClan(otherId, clanId, temper(otherId), now), settings.allyAt()))
				{
					continue;
				}
				if ((clan.getAllyId() != 0) && (ClanTable.getInstance().getClanAllies(clan.getAllyId()).size() >= PlayerConfig.ALT_MAX_NUM_OF_CLANS_IN_ALLY))
				{
					break; // full
				}
				if (clan.getAllyId() == 0)
				{
					final String name = allyName(clan);
					if (name == null)
					{
						break;
					}
					clan.setAllyId(clan.getId());
					clan.setAllyName(name);
					clan.setAllyPenaltyExpiryTime(0, 0);
					clan.updateClanInDB();
					clan.broadcastClanStatus();
					LivingClans.logClan(clanId, "Founded the alliance " + name);
					LOGGER.info("LivingPopulation: clan " + clan.getName() + " founded the alliance " + name + ".");
				}
				other.setAllyId(clan.getAllyId());
				other.setAllyName(clan.getAllyName());
				other.setAllyPenaltyExpiryTime(0, 0);
				other.changeAllyCrest(clan.getAllyCrestId(), true);
				other.updateClanInDB();
				other.broadcastClanStatus();
				LivingClans.logClan(clanId, other.getName() + " joined the alliance " + clan.getAllyName());
				LivingClans.logClan(otherId, "Joined the alliance " + clan.getAllyName());
				LOGGER.info("LivingPopulation: clan " + other.getName() + " joined the alliance " + clan.getAllyName() + ".");
			}
		}
	}

	/** @return a free alliance name from the clan's name (letters and digits, 2 to 16), or null */
	static String allyName(Clan clan)
	{
		final String base = clan.getName().replaceAll("[^A-Za-z0-9]", "");
		for (String suffix : new String[] { "Ally", "Union", "Pact" })
		{
			final String name = base.substring(0, Math.min(base.length(), 16 - suffix.length())) + suffix;
			if ((name.length() >= 2) && StringUtil.isAlphaNumeric(name) && !ClanTable.getInstance().isAllyExists(name))
			{
				return name;
			}
		}
		return null;
	}
}
