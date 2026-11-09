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

import org.l2jmobius.gameserver.config.ConquerableHallSiegeConfig;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Town;
import org.l2jmobius.gameserver.managers.CHSiegeManager;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.npc.MinionHolder;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.siege.SiegeClan;
import org.l2jmobius.gameserver.model.siege.clanhalls.ClanHallSiegeEngine;
import org.l2jmobius.gameserver.model.siege.clanhalls.SiegableHall;
import org.l2jmobius.gameserver.model.zone.type.SiegeZone;

/**
 * Living clans in the siegeable clan halls that end with a boss's death (Devastated Castle, Fortress of Resistance), cold bots only. A clan that meets the
 * hall's rules and whose members clear the boss on paper (the siege's fight model, the boss's room as one wave) registers through the server's registration
 * ({@link CHSiegeManager#registerClan(Clan, SiegableHall)}); on siege day its free members are held at the hall, the paper fight decides which clan kills the
 * boss, and the siege ends through the server's own end ({@link ClanHallSiegeEngine#endSiegeBy}), so the hall's owner is real. Hot bots (live characters) are
 * not fielded; real players are never fought on paper: a clan does not register for a hall a real clan is registered for or owns, and a siege with a real
 * clan or a real player in its zone is left alone.
 * shortcut: a hall's running paper siege is not saved over a restart (its members go back to hunting, the server's own siege timer ends the siege); upgrade as LivingSieges.save does.
 * shortcut: a hall whose boss room cannot be read stays unread until a restart; upgrade by retrying after a day.
 * shortcut: the live fight (hot bots hitting the boss, flags, the guards beyond the boss's room) is not built; upgrade by a hot siege behaviour in PhantomManager.
 */
final class LivingHallSieges
{
	private static final Logger LOGGER = Logger.getLogger(LivingHallSieges.class.getName());

	/** A clan's members held at the hall, and what the paper fight gave them. */
	private record Held(int clanId, List<ColdBot> members, RaidPlanner.Siege played, Map<Long, long[]> exp)
	{
	}

	/** A paper siege under way: the clans held, the clan that kills the boss (0 for none) and when the members come home. */
	private record Run(int hallId, String hallName, long endAt, int winnerId, List<Held> held, String town)
	{
	}

	/** module.ini HallSieges: off, no clan registers or starts a hall siege (a paper siege under way still ends). */
	private static volatile boolean _enabled = true;

	/** @param on module.ini HallSieges */
	static void setEnabled(boolean on)
	{
		_enabled = on;
	}

	private final Map<Integer, Run> _runs = new HashMap<>(); // hall -> its running paper siege
	private final Map<Integer, ClanRules.SiegeProfile> _profiles = new HashMap<>(); // hall -> its boss's room (null: unusable, logged once)
	private final Map<Long, Long> _retryAt = new HashMap<>(); // hall x clan -> not played again before
	private final Map<Integer, Integer> _left = new HashMap<>(); // hall -> the siege start it was left alone for
	private final Map<Integer, Integer> _said = new HashMap<>(); // hall -> the registration it said real players hold (logged once per siege)
	private long _nextCheck;

	/** @return whether the bot is held at a hall by a paper siege */
	synchronized boolean busy(long botId)
	{
		for (Run run : _runs.values())
		{
			for (Held held : run.held())
			{
				for (ColdBot bot : held.members())
				{
					if (bot.getId() == botId)
					{
						return true;
					}
				}
			}
		}
		return false;
	}

	/** One step: ends the paper sieges that are over, starts those of halls in their siege, registers clans in halls open to it. */
	synchronized void tick(long now, List<ColdBot> bots, ClanRules.Book book, ColdLife.Context life, RaidDirector.Host host, RaidDirector.Config config, LivingSieges.Bodies bodies, Random random)
	{
		for (Run run : new ArrayList<>(_runs.values()))
		{
			if (now >= run.endAt())
			{
				_runs.remove(run.hallId());
				try
				{
					finish(run, now, life, host, random);
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: ending the siege of " + run.hallName() + " failed: " + e.getMessage(), e);
					for (Held held : run.held())
					{
						LivingSieges.release(held.members(), now, host);
					}
				}
			}
		}
		if (!_enabled || (now < _nextCheck))
		{
			return;
		}
		_nextCheck = now + config.checkMs();
		for (SiegableHall hall : CHSiegeManager.getInstance().getConquerableHalls().values())
		{
			if (!HallSieges.supported(hall.getId()) || (hall.getSiege() == null))
			{
				continue;
			}
			try
			{
				if (hall.isInSiege())
				{
					if (!_runs.containsKey(hall.getId()))
					{
						start(hall, now, bots, book, life, host, config, bodies, random);
					}
				}
				else if (hall.isRegistering())
				{
					register(hall, now, bots, book, life, host, config, bodies);
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: the clan hall pass for " + hall.getName() + " failed: " + e.getMessage(), e);
			}
		}
	}

	/** Registers the first living clan that clears the boss on paper (one paper fight a pass), unless a real clan is, or will be, in the hall's siege. */
	private void register(SiegableHall hall, long now, List<ColdBot> bots, ClanRules.Book book, ColdLife.Context life, RaidDirector.Host host, RaidDirector.Config config, LivingSieges.Bodies bodies)
	{
		final ClanHallSiegeEngine engine = hall.getSiege();
		final boolean realClan = realAttacker(engine, book);
		final boolean realOwner = (hall.getOwnerId() != 0) && (book.get(hall.getOwnerId()) == null);
		if (realClan || realOwner)
		{
			final int round = (int) (hall.getSiegeDate().getTimeInMillis() / 60_000L);
			if (!Integer.valueOf(round).equals(_said.put(hall.getId(), round)))
			{
				LOGGER.info("LivingPopulation: bot clans do not register for " + hall.getName() + ": " + (realOwner ? "a real clan owns it" : "a real clan is registered") + ".");
			}
			return;
		}
		final ClanRules.SiegeProfile profile = profile(hall);
		final LivingSieges.Target target = (profile == null) ? null : LivingSieges.target(profile, hall.getName(), config);
		if (target == null)
		{
			return;
		}
		final List<ColdBot> ready = ready(bots);
		for (ClanRules.Entry entry : book.entries())
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			final long key = key(hall.getId(), entry.clanId());
			if ((clan == null) || !HallSieges.mayRegister(clan.getLevel(), ConquerableHallSiegeConfig.CHS_CLAN_MINLEVEL, false, false) || (CHSiegeManager.getInstance().registerBlock(clan, hall) != null) || (_retryAt.getOrDefault(key, 0L) > now))
			{
				continue;
			}
			final LivingSieges.Side side = LivingSieges.side(clan, target, ready, life, host, config, bodies);
			if (side == null)
			{
				_retryAt.put(key, now + LivingSieges.RETRY_MS); // its leader cannot go: not looked at again for a day
				continue;
			}
			final RaidPlanner.Buffs buffs = host.buffs(target.boss(), LivingSieges.byId(bots));
			if (!LivingSieges.settled(host, buffs, List.of(side.team())))
			{
				continue; // the buffs its parties give are being measured: it waits a pass
			}
			_retryAt.put(key, now + LivingSieges.RETRY_MS); // played: not again for a day, whatever came of it
			final RaidPlanner.Siege played = play(hall, side, target, config, bodies, host, buffs);
			if (played.winChance() < config.planner().minWinChance())
			{
				LOGGER.info("LivingPopulation: clan " + clan.getName() + " stays out of " + hall.getName() + ": its win chance on paper is " + Math.round(played.winChance() * 100.0) + "%, under the bar.");
			}
			else if (CHSiegeManager.getInstance().registerClan(clan, hall))
			{
				LOGGER.info("LivingPopulation: clan " + clan.getName() + " registered for the siege of " + hall.getName() + " (win chance on paper " + Math.round(played.winChance() * 100.0) + "%).");
			}
			return; // one paper fight a pass
		}
	}

	/** On siege day: holds the registered living clans' free members and decides on paper which clan kills the boss, unless anyone real is in it. */
	private void start(SiegableHall hall, long now, List<ColdBot> bots, ClanRules.Book book, ColdLife.Context life, RaidDirector.Host host, RaidDirector.Config config, LivingSieges.Bodies bodies, Random random)
	{
		final ClanHallSiegeEngine engine = hall.getSiege();
		final int started = (int) (hall.getSiegeDate().getTimeInMillis() / 60_000L);
		if (Integer.valueOf(started).equals(_left.get(hall.getId())))
		{
			return; // left alone once, left alone for the whole siege
		}
		final List<Clan> clans = new ArrayList<>();
		for (SiegeClan attacker : engine.getAttackerClans())
		{
			final Clan clan = ClanTable.getInstance().getClan(attacker.getClanId());
			if ((clan != null) && (book.get(clan.getId()) != null))
			{
				clans.add(clan);
			}
		}
		if (realAttacker(engine, book) || realPlayerIn(hall))
		{
			_left.put(hall.getId(), started);
			LOGGER.info("LivingPopulation: bot clans leave the siege of " + hall.getName() + " alone: real players are in it.");
			return;
		}
		if (clans.isEmpty())
		{
			_left.put(hall.getId(), started);
			return;
		}
		final ClanRules.SiegeProfile profile = profile(hall);
		final LivingSieges.Target target = (profile == null) ? null : LivingSieges.target(profile, hall.getName(), config);
		final Town town = (target == null) ? null : life.catalog().nearestShoppingTown(target.at());
		if (town == null)
		{
			return;
		}
		final List<ColdBot> ready = ready(bots);
		final List<LivingSieges.Side> sides = new ArrayList<>();
		final List<Clan> going = new ArrayList<>();
		for (Clan clan : clans)
		{
			final LivingSieges.Side side = LivingSieges.side(clan, target, ready, life, host, config, bodies);
			if (side == null)
			{
				LOGGER.info("LivingPopulation: clan " + clan.getName() + " cannot field its leader for the siege of " + hall.getName() + ".");
				continue;
			}
			sides.add(side);
			going.add(clan);
		}
		if (sides.isEmpty())
		{
			_left.put(hall.getId(), started);
			return;
		}
		final RaidPlanner.Buffs buffs = host.buffs(target.boss(), LivingSieges.byId(bots));
		final List<List<RaidPlanner.Member>> teams = new ArrayList<>();
		sides.forEach(side -> teams.add(side.team()));
		if (!LivingSieges.settled(host, buffs, teams))
		{
			return; // the buffs its parties give are being measured: played on a later pass
		}
		final List<RaidPlanner.Siege> played = new ArrayList<>();
		final List<HallSieges.Entry> entries = new ArrayList<>();
		for (int i = 0; i < going.size(); i++)
		{
			final RaidPlanner.Siege siege = play(hall, sides.get(i), target, config, bodies, host, buffs);
			played.add(siege);
			entries.add(new HallSieges.Entry(going.get(i).getId(), siege.winChance(), siege.killSeconds() + siege.buffSeconds()));
		}
		final int winnerId = HallSieges.winner(entries, random);
		final long siegeLeft = Math.max(1L, (hall.getSiegeDate().getTimeInMillis() + hall.getSiegeLength()) - now);
		// A draw ends a couple of passes before the real timer (ClanHallSiegeEngine.SiegeEnds), so endSiegeBy runs first and the losers are paid.
		long endAt = Math.max(now + 1L, now + siegeLeft - (2L * config.checkMs()));
		final List<Held> held = new ArrayList<>();
		for (int i = 0; i < going.size(); i++)
		{
			if (going.get(i).getId() == winnerId)
			{
				endAt = ClanRules.siegeEndAt(now, siegeLeft, played.get(i).seconds(), 0L);
			}
		}
		for (int i = 0; i < going.size(); i++)
		{
			final Clan clan = going.get(i);
			final LivingSieges.Side side = sides.get(i);
			for (ColdBot bot : side.bots())
			{
				LivingSieges.hold(bot, target.at(), now, endAt, "Went to the siege of " + hall.getName() + " with " + side.bots().size() + " of the clan " + clan.getName() + ". Win chance " + Math.round(played.get(i).winChance() * 100.0) + "%", life, host);
			}
			held.add(new Held(clan.getId(), side.bots(), played.get(i), LivingSieges.exp(side.bots(), played.get(i), target)));
			LOGGER.info("LivingPopulation: clan " + clan.getName() + " storms " + hall.getName() + " with " + side.bots().size() + " (win chance on paper " + Math.round(played.get(i).winChance() * 100.0) + "%).");
		}
		_runs.put(hall.getId(), new Run(hall.getId(), hall.getName(), endAt, winnerId, held, town.name()));
	}

	/** Ends the paper siege: the server's own end with the clan that killed the boss, then the members go home (the fallen die, the winners at their death chance). */
	private void finish(Run run, long now, ColdLife.Context life, RaidDirector.Host host, Random random)
	{
		final SiegableHall hall = CHSiegeManager.getInstance().getSiegableHall(run.hallId());
		final ClanHallSiegeEngine engine = (hall == null) ? null : hall.getSiege();
		final Clan winner = (run.winnerId() == 0) ? null : ClanTable.getInstance().getClan(run.winnerId());
		// A siege that ended meanwhile, a winner that took another hall or a castle meanwhile (the old owner keeps its hideout id when the hall is freed for the siege), or a real player who came in: the clans turn back with no fight.
		final boolean gone = (engine == null) || !hall.isInSiege() || ((run.winnerId() != 0) && ((winner == null) || ((winner.getHideoutId() != 0) && (winner.getHideoutId() != run.hallId())) || (winner.getCastleId() != 0))) || realPlayerIn(hall);
		boolean taken = false;
		if (!gone)
		{
			engine.endSiegeBy(winner); // the server's own end; null is a draw
			taken = (winner != null) && (hall.getOwnerId() == winner.getId());
		}
		LOGGER.info("LivingPopulation: the siege of " + run.hallName() + ": " + (gone ? "called off" : taken ? ("taken by the clan " + winner.getName()) : "ended in a draw") + ".");
		final Town town = life.catalog().town(run.town());
		for (Held held : run.held())
		{
			final boolean won = taken && (held.clanId() == run.winnerId());
			final double fightSeconds = gone ? 0.0 : held.played().buffSeconds() + (won ? held.played().killSeconds() : held.played().lostSeconds());
			final double deathChance = won ? held.played().deathChance() : (gone ? 0.0 : 1.0);
			for (ColdBot bot : held.members())
			{
				synchronized (bot)
				{
					try
					{
						final List<DecisionLog.Event> events = new ArrayList<>();
						if (fightSeconds > 0.0)
						{
							host.supplies(bot, fightSeconds, bot.getId() == held.played().tankId(), events);
						}
						for (int w = 0; !gone && (w < held.played().wipes()); w++)
						{
							ColdLife.wipedInRaid(bot, "the guards of " + run.hallName(), life, events);
						}
						final long[] exp = held.exp().get(bot.getId());
						if (!gone && (exp != null) && ((won ? exp[0] : exp[2]) > 0L))
						{
							host.experience(bot, won ? exp[0] : exp[2], won ? exp[1] : exp[3], events);
						}
						events.add(new DecisionLog.Event(null, gone ? ("The siege of " + run.hallName() + " was over or has real players in it. The clan turns back") : won ? ("The clan took " + run.hallName()) : ("The clan did not take " + run.hallName())));
						LivingSieges.goHome(bot, town, (town != null) && (random.nextDouble() < deathChance), "the guards of " + run.hallName(), now, life, events);
						bot.getDecisions().addTick(now, events);
						bot.setUpdatedAt(now);
						host.save(bot);
					}
					catch (Exception e)
					{
						LOGGER.log(Level.WARNING, "LivingPopulation: ending the siege of " + run.hallName() + " for bot " + bot.getId() + " failed: " + e.getMessage(), e);
						LivingSieges.release(List.of(bot), now, host);
					}
				}
			}
		}
	}

	/** @return the side's fight against the boss's room, under the hall's siege length (the castle's siege length does not apply) */
	private static RaidPlanner.Siege play(SiegableHall hall, LivingSieges.Side side, LivingSieges.Target target, RaidDirector.Config config, LivingSieges.Bodies bodies, RaidDirector.Host host, RaidPlanner.Buffs buffs)
	{
		final RaidPlanner.Params p = config.planner();
		final RaidPlanner.Params params = new RaidPlanner.Params(1, Integer.MAX_VALUE, p.minWinChance(), p.hitScale(), p.burst(), p.buffCap(), p.healSeconds(), hall.getSiegeLength() / 1000.0, p.skillSeconds(), p.clanWeight());
		// shortcut: the attackers' respawn wait is the castle sieges' (Siege.ini AttackerRespawn); upgrade by reading the hall's own when it differs.
		return RaidPlanner.fightWaves(target.waves(), side.team(), params, LivingSieges.terms(side, target, target.waves().size(), host, bodies, config, 0.0, RaidPlanner.State.WHOLE, buffs));
	}

	/** @return the boss's room as a one-wave profile at the hall's siege zone, its guards read once ({@link LivingSieges#prebuild}); null when the server lacks the boss */
	private ClanRules.SiegeProfile profile(SiegableHall hall)
	{
		if (_profiles.containsKey(hall.getId()))
		{
			return _profiles.get(hall.getId());
		}
		ClanRules.SiegeProfile profile = null;
		final NpcTemplate boss = NpcData.getInstance().getTemplate(HallSieges.boss(hall.getId()));
		final SiegeZone zone = hall.getSiegeZone();
		if ((boss != null) && (zone != null))
		{
			final Map<Integer, Integer> privates = new HashMap<>();
			for (MinionHolder minion : boss.getParameters().getMinionList("Privates"))
			{
				if (minion.getCount() > 0)
				{
					privates.merge(minion.getId(), minion.getCount(), Integer::sum);
				}
			}
			final Map<Integer, Integer> room = HallSieges.room(hall.getSiege().guardRows(), boss.getId(), privates);
			final Location at = zone.getZone().getCenterPoint();
			final ClanRules.SiegeProfile built = new ClanRules.SiegeProfile(at.getX(), at.getY(), at.getZ(), List.of(new ClanRules.SiegeWave(room, 0, 0.0, 0.0, 0.0)));
			LivingSieges.prebuild(Map.of(hall.getId(), built), true);
			if (room.keySet().stream().allMatch(id -> LivingSieges.guardStats(id) != null))
			{
				profile = built;
			}
		}
		if (profile == null)
		{
			LOGGER.warning("LivingPopulation: " + hall.getName() + " has no boss room the siege model can read; living clans leave it alone.");
		}
		_profiles.put(hall.getId(), profile);
		return profile;
	}

	/** @return the bots a siege may take: hunting with a Scroll of Escape (the rest of the raid rules are the side's) */
	private static List<ColdBot> ready(List<ColdBot> bots)
	{
		final List<ColdBot> out = new ArrayList<>();
		for (ColdBot bot : bots)
		{
			if (ColdLife.isHunting(bot.getActivity()) && (bot.getEscapes() >= 1L))
			{
				out.add(bot);
			}
		}
		return out;
	}

	/** @return whether a clan that is not a living one is registered for the hall */
	private static boolean realAttacker(ClanHallSiegeEngine engine, ClanRules.Book book)
	{
		for (SiegeClan attacker : engine.getAttackerClans())
		{
			if (book.get(attacker.getClanId()) == null)
			{
				return true;
			}
		}
		return false;
	}

	/** @return whether a real player (one with a client, not a buddy bot) is in the hall's siege zone */
	private static boolean realPlayerIn(SiegableHall hall)
	{
		final SiegeZone zone = hall.getSiegeZone();
		if (zone == null)
		{
			return false;
		}
		for (Player player : zone.getPlayersInside())
		{
			if ((player != null) && (player.getClient() != null) && !player.isBuddyBot())
			{
				return true;
			}
		}
		return false;
	}

	private static long key(int hallId, int clanId)
	{
		return ((long) hallId << 32) | (clanId & 0xffffffffL);
	}
}
