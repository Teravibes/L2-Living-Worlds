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

	/** Bots in a hot clan war fight stay out of the cold skirmishes this long. */
	static final long HOT_FIGHT_MS = 120_000L;

	private final Map<Long, Long> _hotFights = new java.util.concurrent.ConcurrentHashMap<>(); // bot id -> when its hot war fight began (written on the phantom tick)

	/** Members of two clans in one party count toward the clans liking each other at most this often. */
	static final long PARTY_CREDIT_MS = 6L * 3_600_000L;

	ClanWars(LivingClans clans, Random random, ColdBotDao dao)
	{
		_clans = clans;
		_random = random;
		_dao = dao;
	}

	/**
	 * One pass.
	 * @param now the time
	 * @param bots the bots
	 * @param life the world for the skirmishes, or null to play none
	 */
	void pass(long now, List<ColdBot> bots, ColdLife.Context life)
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
				skirmishes(now, bots, life, settings);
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

	private boolean inHotFight(long botId, long now)
	{
		final Long since = _hotFights.get(botId);
		return (since != null) && ((now - since) < HOT_FIGHT_MS);
	}

	/**
	 * A live (hot) member of a clan at war with another clan (both sides declared) may look for a fight: when its aggression says so, the phantom tick
	 * (PhantomManager.requestLivingWarFight) starts a fight with the nearest enemy clan member in sight whose level is within the fair gap. The server's own
	 * rules then decide flags, karma and war kills. Both fighters, when bots, are kept out of the cold skirmishes of this and the next passes.
	 */
	private void hotFights(long now, List<ColdBot> bots)
	{
		_hotFights.values().removeIf(since -> (now - since) >= HOT_FIGHT_MS);
		Map<Long, Player> live = null;
		final Map<Long, ColdBot> byId = new HashMap<>(); // only this pass; the asks hold the latest copy through _botsById
		for (ColdBot b : bots)
		{
			byId.put(b.getId(), b);
		}
		_botsById = byId;
		for (ColdBot bot : bots)
		{
			final int clanId = (int) bot.getClanId();
			if ((clanId <= 0) || !bot.isHotLock() || (bot.getParty() != 0L) || !ColdLife.isHunting(bot.getActivity()) || _clans.onQuest(bot.getId()) || inHotFight(bot.getId(), now) || !_clans.isLivingClan(clanId) || !ClanWarFights.wants(bot.getTraits().aggression(), _random.nextInt(100)) || !hasMutualWar(clanId))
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
				_hotFights.put(bot.getId(), when);
				if (enemyBotId > 0)
				{
					_hotFights.put(enemyBotId, when);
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
	private void skirmishes(long now, List<ColdBot> bots, ColdLife.Context life, ClanGrudges.Settings settings)
	{
		if (settings.skirmishPercent() <= 0.0)
		{
			return;
		}
		final Map<Integer, Map<String, List<ColdBot>>> hunters = new HashMap<>(); // clan -> zone -> its free cold members there
		for (ColdBot bot : bots)
		{
			final int clanId = (int) bot.getClanId();
			if ((clanId > 0) && (bot.getZone() != null) && !bot.isHotLock() && !inHotFight(bot.getId(), now) && (bot.getParty() == 0L) && ColdLife.isHunting(bot.getActivity()) && !_clans.onQuest(bot.getId()) && !SpotDisputes.recentlyFought(bot.getId(), now) && _clans.isLivingClan(clanId))
			{
				hunters.computeIfAbsent(clanId, k -> new HashMap<>()).computeIfAbsent(bot.getZone(), k -> new ArrayList<>()).add(bot);
			}
		}
		for (int clanId : hunters.keySet())
		{
			final Clan clan = ClanTable.getInstance().getClan(clanId);
			if (clan == null)
			{
				continue;
			}
			for (int otherId : new ArrayList<>(clan.getWarList()))
			{
				if ((otherId <= clanId) || !hunters.containsKey(otherId))
				{
					continue; // each pair once
				}
				final Clan other = ClanTable.getInstance().getClan(otherId);
				if ((other == null) || !other.isAtWarWith(clanId))
				{
					continue; // only a war both sides declared
				}
				final List<String> shared = new ArrayList<>(hunters.get(clanId).keySet());
				shared.retainAll(hunters.get(otherId).keySet());
				if (shared.isEmpty() || ((_random.nextDouble() * 100.0) >= settings.skirmishPercent()))
				{
					continue;
				}
				final String zone = shared.get(_random.nextInt(shared.size()));
				final List<ColdBot> mine = hunters.get(clanId).get(zone);
				final List<ColdBot> theirs = hunters.get(otherId).get(zone);
				final ColdBot a = mine.get(_random.nextInt(mine.size()));
				final ColdBot b = theirs.get(_random.nextInt(theirs.size()));
				final boolean aWins = _random.nextDouble() < ClanGrudges.skirmishWinChance(a.getLevel(), b.getLevel());
				final ColdBot winner = aWins ? a : b;
				final ColdBot loser = aWins ? b : a;
				final Clan winnerClan = aWins ? clan : other;
				final Clan loserClan = aWins ? other : clan;
				skirmished(winner, loser, winnerClan, loserClan, zone, now, life);
				SpotDisputes.fought(winner.getId(), now); // a spot dispute this pass does not put a second loss on either
				SpotDisputes.fought(loser.getId(), now);
				(aWins ? hunters.get(otherId) : hunters.get(clanId)).get(zone).remove(loser); // it died: no second fight this pass
			}
		}
	}

	void skirmished(ColdBot winner, ColdBot loser, Clan winnerClan, Clan loserClan, String zone, long now, ColdLife.Context life)
	{
		synchronized (loser)
		{
			if (loser.isHotLock() || !ColdLife.isHunting(loser.getActivity()))
			{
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
