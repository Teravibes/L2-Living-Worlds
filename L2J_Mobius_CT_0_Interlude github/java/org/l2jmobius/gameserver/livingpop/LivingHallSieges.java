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
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.TimeUnit;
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
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.siege.SiegeClan;
import org.l2jmobius.gameserver.model.siege.clanhalls.ClanHallSiegeEngine;
import org.l2jmobius.gameserver.model.siege.clanhalls.SiegableHall;
import org.l2jmobius.gameserver.model.zone.type.SiegeZone;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
import org.l2jmobius.gameserver.util.Broadcast;

/**
 * Living clans in the siegeable clan halls that end with a boss's death (Devastated Castle, Fortress of Resistance, Fortress of the Dead) and in the flag wars
 * (Bandit Stronghold, Wild Beast Reserve) and Rainbow Springs Chateau, cold bots only. A flag-war clan registers by the messenger's fee, takes an ally warrior nobody holds, and on paper
 * fights its rivals' warriors (the same fight model, a wave of them); the clan that clears them first takes the hall. Rainbow Springs registers only a clan whose leader really carries war decrees (no bot can get one, so it stays inert), and plays one gourd on paper. A clan that meets the
 * hall's rules and whose members clear the boss on paper (the siege's fight model, the boss's room as one wave) registers through the server's registration
 * ({@link CHSiegeManager#registerClan(Clan, SiegableHall)}); on siege day its free members are held at the hall, the paper fight decides which clan kills the
 * boss, and the siege ends through the server's own end ({@link ClanHallSiegeEngine#endSiegeBy}), so the hall's owner is real. Hot bots (live characters) are
 * not fielded; real players are never fought on paper: a clan does not register for a hall a real clan is registered for or owns, and a siege with a real
 * clan or a real player in its zone is left alone.
 * A paper siege under way is saved with the castle sieges (LivingPopulation-sieges.txt, {@link #encode} and {@link #restore}): its members stay held over a restart, and
 * as the server does not resume a clan hall siege after a restart (it frees the hall and sets the next siege a week on), the paper result is then applied the way
 * the server's own end would have (see {@link #settleAfterRestart}).
 * shortcut: a hall whose boss room cannot be read stays unread until a restart; upgrade by retrying after a day.
 * shortcut: a flag war is played as one round on paper (the owner's second round, with the doors, is not), and the clans do not hurt each other, only the rivals' warriors.
 * shortcut: the live fight (hot bots hitting the boss or the warriors, flags, the guards beyond the boss's room) is not built; upgrade by a hot siege behaviour in PhantomManager.
 */
final class LivingHallSieges
{
	private static final Logger LOGGER = Logger.getLogger(LivingHallSieges.class.getName());

	/** A clan's members held at the hall, and what the paper fight gave them. */
	private record Held(int clanId, List<ColdBot> members, RaidPlanner.Siege played, Map<Long, long[]> exp)
	{
	}

	/** A paper siege under way: the clans held, the clan that kills the boss (0 for none) and when the members come home; restored: taken back after a restart. */
	private record Run(int hallId, String hallName, long endAt, int winnerId, List<Held> held, String town, boolean restored)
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
	private final Map<Integer, Long> _began = new HashMap<>(); // hall -> when a pass first saw its siege running (a hall may wait for night)
	private static final Map<Integer, Long> _simStartAt = new HashMap<>(); // hall -> the sim time its prepared siege starts (above speed 1, where the cold layer owns the calendar)
	private static final Map<Integer, Long> _simEndAt = new HashMap<>(); // hall -> the sim time its running siege ends on time (above speed 1)
	private final Map<Integer, Integer> _said = new HashMap<>(); // hall -> the registration it said real players hold (logged once per siege)
	private long _nextCheck;
	private boolean _dirty; // a paper siege began or ended since the last encode

	/** @return whether a paper siege began or ended since the last {@link #encode} */
	synchronized boolean dirty()
	{
		return _dirty;
	}

	/**
	 * The paper sieges under way as text, appended to the castle sieges' file ({@link HallSieges#encodeRuns}). The fight numbers the end needs are kept
	 * (supplies, wipes, death chance, experience), not the whole fight.
	 * @return the lines, empty when no siege is under way
	 */
	synchronized String encode()
	{
		_dirty = false;
		final List<HallSieges.SavedRun> runs = new ArrayList<>();
		for (Run run : _runs.values())
		{
			final List<HallSieges.SavedHeld> held = new ArrayList<>();
			for (Held h : run.held())
			{
				final List<Long> members = new ArrayList<>();
				h.members().forEach(bot -> members.add(bot.getId()));
				final RaidPlanner.Siege p = h.played();
				held.add(new HallSieges.SavedHeld(h.clanId(), members, h.exp(), p.buffSeconds(), p.killSeconds(), p.lostSeconds(), p.deathChance(), p.wipes(), p.tankId()));
			}
			runs.add(new HallSieges.SavedRun(run.hallId(), run.hallName(), run.endAt(), run.winnerId(), run.town(), held));
		}
		return HallSieges.encodeRuns(runs);
	}

	/**
	 * Takes back what {@link #encode} wrote: each siege with its members that are still SIEGING; a siege with no member left is dropped.
	 * @param text the sieges file
	 * @param bots all bots
	 * @return the ids of the bots held again
	 */
	synchronized Set<Long> restore(String text, List<ColdBot> bots)
	{
		final Map<Long, ColdBot> byId = new HashMap<>();
		for (ColdBot bot : bots)
		{
			byId.put(bot.getId(), bot);
		}
		final Set<Long> back = new HashSet<>();
		int sieges = 0;
		for (HallSieges.SavedRun saved : HallSieges.decodeRuns(text))
		{
			if (_runs.containsKey(saved.hallId()))
			{
				continue;
			}
			final List<Held> held = new ArrayList<>();
			for (HallSieges.SavedHeld h : saved.held())
			{
				final List<ColdBot> members = new ArrayList<>();
				for (long id : h.members())
				{
					final ColdBot bot = byId.get(id);
					if ((bot != null) && ColdLife.SIEGING.equals(bot.getActivity()))
					{
						members.add(bot);
					}
				}
				if (!members.isEmpty())
				{
					held.add(new Held(h.clanId(), members, new RaidPlanner.Siege(List.of(), 0.0, h.killSeconds(), 0.0, h.wipes(), h.lostSeconds(), h.deathChance(), h.buffSeconds(), 0.0, 0, h.tankId()), h.exp()));
				}
			}
			if (held.isEmpty())
			{
				continue;
			}
			_runs.put(saved.hallId(), new Run(saved.hallId(), saved.hallName(), saved.endAt(), saved.winnerId(), held, saved.town(), true));
			sieges++;
			for (Held h : held)
			{
				h.members().forEach(bot -> back.add(bot.getId()));
			}
		}
		if (sieges > 0)
		{
			LOGGER.info("LivingPopulation: resumed " + sieges + " clan hall siege(s) under way with " + back.size() + " members.");
		}
		return back;
	}

	/**
	 * A speed change (castle and hall calendars, {@link LivingSieges#calendars}): above speed 1 the stock real timers stand still ({@link ClanHallSiegeEngine}'s
	 * three tasks) and the sim calendar below ({@link #simTick}) runs the halls; back at speed 1 the stock timer is set again from the state each hall is in.
	 * @param fast whether the speed is above 1 now
	 * @param shift the sim clock minus real time at the switch
	 * @param now the sim clock
	 */
	static synchronized void switchClock(boolean fast, long shift, long now)
	{
		for (SiegableHall hall : CHSiegeManager.getInstance().getConquerableHalls().values())
		{
			final ClanHallSiegeEngine engine = hall.getSiege();
			if (engine == null)
			{
				continue;
			}
			final int id = hall.getId();
			if (fast)
			{
				final long left = (engine._siegeTask == null) ? 0L : Math.max(0L, engine._siegeTask.getDelay(TimeUnit.MILLISECONDS));
				if (hall.isWaitingBattle())
				{
					_simStartAt.put(id, now + left);
				}
				else if (hall.isInSiege())
				{
					_simEndAt.put(id, now + left);
				}
				engine.cancelSiegeTask();
				hall.getSiegeDate().setTimeInMillis(hall.getNextSiegeTime() + shift);
				hall.updateDb(); // the database holds the sim date while the sim calendar owns it (LivingStockClock.recoverAfterCrash)
			}
			else
			{
				final Long start = _simStartAt.remove(id);
				final Long end = _simEndAt.remove(id);
				if (!hall.isRegistering())
				{
					hall.getSiegeDate().setTimeInMillis(hall.getNextSiegeTime() - shift);
				}
				engine.rearm(hall.isWaitingBattle() ? ((start == null) ? 0L : (start - now)) : (hall.isInSiege() ? ((end == null) ? 0L : (end - now)) : 0L));
				hall.updateDb(); // real dates again (a hall waiting for its date got a new one from real time just above)
			}
		}
	}

	/**
	 * Above speed 1, one step of the clan hall siege calendar on the sim clock, what the stock three tasks do on the real one: the registration ends an hour
	 * before the siege date ({@link ClanHallSiegeEngine#prepareOwner}), the siege starts an hour later ({@link ClanHallSiegeEngine#startSiege}: cancelled and the next
	 * date set when nobody registered, as stock) and ends after its length ({@link ClanHallSiegeEngine#endByTime}). A siege a paper fight ends sooner ends through
	 * {@link ClanHallSiegeEngine#endSiegeBy} as before.
	 * shortcut: a boss-less stage a hall's own script times by ThreadPool (Bandit Stronghold's and Wild Beast Reserve's final, Rainbow Springs' gourd timers) runs on real time; upgrade by
	 * putting those on the sim clock when hot bots or players fight them above speed 1.
	 * @param now the sim clock
	 */
	static synchronized void simTick(long now)
	{
		for (SiegableHall hall : CHSiegeManager.getInstance().getConquerableHalls().values())
		{
			final ClanHallSiegeEngine engine = hall.getSiege();
			if (engine == null)
			{
				continue;
			}
			final int id = hall.getId();
			try
			{
				if (hall.isRegistering())
				{
					_simStartAt.remove(id);
					_simEndAt.remove(id);
					if (now >= (hall.getNextSiegeTime() - 3_600_000L))
					{
						engine.prepareOwner();
						if (hall.isWaitingBattle())
						{
							_simStartAt.put(id, now + 3_600_000L);
						}
					}
				}
				else if (hall.isWaitingBattle())
				{
					final long at = _simStartAt.computeIfAbsent(id, k -> now + 3_600_000L);
					if (now >= at)
					{
						_simStartAt.remove(id);
						engine.startSiege();
						if (hall.isInSiege())
						{
							_simEndAt.put(id, now + hall.getSiegeLength());
						}
					}
				}
				else if (hall.isInSiege())
				{
					final long at = _simEndAt.computeIfAbsent(id, k -> now + hall.getSiegeLength());
					if (now >= at)
					{
						_simEndAt.remove(id);
						engine.endByTime();
					}
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: the sim calendar for " + hall.getName() + " failed: " + e.getMessage(), e);
			}
		}
	}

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
				_dirty = true;
				try
				{
					finish(run, now, book, life, host, random);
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
				final boolean sharing = HallSieges.flagWar(hall.getId()) || HallSieges.game(hall.getId());
				if (hall.isInSiege())
				{
					_began.putIfAbsent(hall.getId(), now);
					if (!_runs.containsKey(hall.getId()))
					{
						start(hall, now, bots, book, life, host, config, bodies, random);
					}
					continue;
				}
				_began.remove(hall.getId());
				if (sharing && (hall.isRegistering() || hall.isWaitingBattle()))
				{
					withdraw(hall, book, bots, host); // a real clan came after the bots: the places are the real clans' (see withdraw)
				}
				if (hall.isRegistering())
				{
					register(hall, now, bots, book, life, host, config, bodies);
				}
				else if (HallSieges.flagWar(hall.getId()) && hall.isWaitingBattle())
				{
					giveAllies(hall, book); // the owner is registered by the siege itself, with no ally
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
		final boolean flags = HallSieges.flagWar(hall.getId());
		final boolean game = HallSieges.game(hall.getId());
		int living = 0;
		for (SiegeClan attacker : engine.getAttackerClans())
		{
			living += (book.get(attacker.getClanId()) != null) ? 1 : 0;
		}
		if (living >= HallSieges.maxBots(hall.getId()))
		{
			return; // a real clan always has a place
		}
		final List<ColdBot> ready = ready(bots);
		for (ClanRules.Entry entry : book.entries())
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			final long key = key(hall.getId(), entry.clanId());
			if ((clan == null) || !HallSieges.mayRegister(clan.getLevel(), ConquerableHallSiegeConfig.CHS_CLAN_MINLEVEL, false, false) || (game && (clan.getMembersCount() < HallSieges.GAME_MIN_MEMBERS)) || (CHSiegeManager.getInstance().registerBlock(clan, hall) != null) || (_retryAt.getOrDefault(key, 0L) > now))
			{
				continue;
			}
			final LivingSieges.Side side = LivingSieges.side(clan, target, ready, life, host, config, bodies);
			if (side == null)
			{
				_retryAt.put(key, now + LivingSieges.RETRY_MS); // its leader cannot go: not looked at again for a day
				continue;
			}
			if (game && (decrees(LivingSieges.byId(bots).get(side.leaderId())) < 1L))
			{
				_retryAt.put(key, now + LivingSieges.RETRY_MS); // no war decree in its leader's bag, and none can be made: not looked at again for a day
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
			else if ((flags || game) ? enroll(hall, clan, side, bots, host) : CHSiegeManager.getInstance().registerClan(clan, hall))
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
		if (HallSieges.flagWar(hall.getId()) || HallSieges.game(hall.getId()))
		{
			withdraw(hall, book, bots, host); // a clan whose leader could not be paid back before is paid back now, if a real clan is in it
		}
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
		final LivingSieges.Target base = (profile == null) ? null : LivingSieges.target(profile, hall.getName(), config);
		final Town town = (base == null) ? null : life.catalog().nearestShoppingTown(base.at());
		if (town == null)
		{
			return;
		}
		final boolean flags = HallSieges.flagWar(hall.getId());
		final List<Integer> allies = new ArrayList<>(); // each registered clan's flag-war warrior (0: none)
		for (Clan clan : clans)
		{
			allies.add(engine.allyOf(clan.getId()));
		}
		final List<ColdBot> ready = ready(bots);
		final List<LivingSieges.Side> sides = new ArrayList<>();
		final List<LivingSieges.Target> targets = new ArrayList<>();
		final List<Clan> going = new ArrayList<>();
		for (int i = 0; i < clans.size(); i++)
		{
			final Clan clan = clans.get(i);
			if (flags && (allies.get(i) == 0))
			{
				LOGGER.info("LivingPopulation: clan " + clan.getName() + " has no ally warrior in the siege of " + hall.getName() + " and stays out of the paper fight.");
				continue;
			}
			// A flag war's clan fights its rivals' warriors (each clan has its own wave); a boss hall's clans fight the one room.
			final LivingSieges.Target target = !flags ? base : LivingSieges.target(new ClanRules.SiegeProfile(profile.x(), profile.y(), profile.z(), List.of(new ClanRules.SiegeWave(HallSieges.rivals(allies, i), 0, 0.0, 0.0, 0.0))), hall.getName(), config);
			if (target == null)
			{
				LOGGER.info("LivingPopulation: clan " + clan.getName() + " has no rival warrior to fight in the siege of " + hall.getName() + ".");
				continue;
			}
			final LivingSieges.Side side = LivingSieges.side(clan, target, ready, life, host, config, bodies);
			if (side == null)
			{
				LOGGER.info("LivingPopulation: clan " + clan.getName() + " cannot field its leader for the siege of " + hall.getName() + ".");
				continue;
			}
			sides.add(side);
			targets.add(target);
			going.add(clan);
		}
		if (sides.isEmpty())
		{
			_left.put(hall.getId(), started);
			return;
		}
		final List<RaidPlanner.Buffs> buffs = new ArrayList<>();
		boolean measured = true;
		for (int i = 0; i < going.size(); i++)
		{
			buffs.add(host.buffs(targets.get(i).boss(), LivingSieges.byId(bots)));
			measured &= LivingSieges.settled(host, buffs.get(i), List.of(sides.get(i).team()));
		}
		if (!measured)
		{
			return; // the buffs its parties give are being measured: played on a later pass
		}
		final List<RaidPlanner.Siege> played = new ArrayList<>();
		final List<HallSieges.Entry> entries = new ArrayList<>();
		for (int i = 0; i < going.size(); i++)
		{
			final RaidPlanner.Siege siege = play(hall, sides.get(i), targets.get(i), config, bodies, host, buffs.get(i));
			played.add(siege);
			entries.add(new HallSieges.Entry(going.get(i).getId(), siege.winChance(), siege.killSeconds() + siege.buffSeconds()));
		}
		final int winnerId = HallSieges.winner(entries, random);
		final long siegeLeft = HallSieges.siegeLeft(_began.getOrDefault(hall.getId(), now), hall.getSiegeLength(), now); // from when the siege began: a hall may wait for night, so not from its date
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
				LivingSieges.hold(bot, base.at(), now, endAt, "Went to the siege of " + hall.getName() + " with " + side.bots().size() + " of the clan " + clan.getName() + ". Win chance " + Math.round(played.get(i).winChance() * 100.0) + "%", life, host);
			}
			held.add(new Held(clan.getId(), side.bots(), played.get(i), LivingSieges.exp(side.bots(), played.get(i), targets.get(i))));
			LOGGER.info("LivingPopulation: clan " + clan.getName() + " storms " + hall.getName() + " with " + side.bots().size() + " (win chance on paper " + Math.round(played.get(i).winChance() * 100.0) + "%).");
		}
		_runs.put(hall.getId(), new Run(hall.getId(), hall.getName(), endAt, winnerId, held, town.name(), false));
		_dirty = true;
	}

	/** Ends the paper siege: the server's own end with the clan that killed the boss, then the members go home (the fallen die, the winners at their death chance). */
	private void finish(Run run, long now, ClanRules.Book book, ColdLife.Context life, RaidDirector.Host host, Random random)
	{
		final SiegableHall hall = CHSiegeManager.getInstance().getSiegableHall(run.hallId());
		final ClanHallSiegeEngine engine = (hall == null) ? null : hall.getSiege();
		final Clan winner = (run.winnerId() == 0) ? null : ClanTable.getInstance().getClan(run.winnerId());
		final boolean running = (engine != null) && hall.isInSiege();
		// A siege that ended meanwhile, a winner that took another hall or a castle meanwhile (the old owner keeps its hideout id when the hall is freed for the siege), or a real player who came in: the clans turn back with no fight.
		// A siege taken back after a restart is not running (the server does not resume one): its paper result is applied unless a real clan holds the hall now.
		final boolean badWinner = (run.winnerId() != 0) && ((winner == null) || ((winner.getHideoutId() != 0) && (winner.getHideoutId() != run.hallId())) || (winner.getCastleId() != 0));
		final boolean realOwner = (hall != null) && (hall.getOwnerId() != 0) && (book.get(hall.getOwnerId()) == null);
		final boolean gone = (engine == null) || (!running && (!run.restored() || realOwner)) || badWinner || realPlayerIn(hall);
		boolean taken = false;
		if (!gone && running)
		{
			engine.endSiegeBy(winner); // the server's own end; null is a draw
			taken = (winner != null) && (hall.getOwnerId() == winner.getId());
		}
		else if (!gone)
		{
			taken = settleAfterRestart(hall, engine, run, winner);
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

	/**
	 * A paper siege taken back after a restart, whose siege the server dropped: the hall goes as the server's own end would have given it. A flag war or Rainbow
	 * Springs frees its owner at the end whatever the result (its end takes the hall from the owner before giving it); a boss hall was freed when its siege was
	 * prepared. The winner gets the hall and the server says so; the clans' registrations were spent on this siege, so they leave the list.
	 * @return whether the winner holds the hall now
	 */
	private static boolean settleAfterRestart(SiegableHall hall, ClanHallSiegeEngine engine, Run run, Clan winner)
	{
		final boolean freesOwner = HallSieges.flagWar(hall.getId()) || HallSieges.game(hall.getId());
		if ((hall.getOwnerId() != 0) && ((winner == null) ? freesOwner : (hall.getOwnerId() != winner.getId())))
		{
			final Clan owner = ClanTable.getInstance().getClan(hall.getOwnerId());
			if (owner != null)
			{
				owner.setHideoutId(0);
			}
			hall.free();
		}
		boolean taken = false;
		if (winner != null)
		{
			if (hall.getOwnerId() == 0)
			{
				hall.setOwner(winner); // also the winner's hideout id, and the row
			}
			taken = hall.getOwnerId() == winner.getId();
		}
		for (Clan clan : ClanTable.getInstance().getClans())
		{
			if ((clan.getHideoutId() == hall.getId()) && (clan.getId() != hall.getOwnerId()))
			{
				clan.setHideoutId(0);
			}
		}
		for (Held held : run.held())
		{
			engine.unregisterLiving(held.clanId());
		}
		final SystemMessage msg;
		if (taken)
		{
			msg = new SystemMessage(SystemMessageId.CLAN_S1_IS_VICTORIOUS_OVER_S2_S_CASTLE_SIEGE);
			msg.addString(winner.getName());
		}
		else
		{
			msg = new SystemMessage(SystemMessageId.THE_SIEGE_OF_S1_HAS_ENDED_IN_A_DRAW);
		}
		msg.addString(hall.getName());
		Broadcast.toAllOnlinePlayers(msg);
		return taken;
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
		if (HallSieges.flagWar(hall.getId()) && (zone != null))
		{
			// A flag war has no boss: the gate is one warrior of its strongest ally (a clan that cannot beat one stays out); each clan's own wave is its rivals' warriors (start).
			final Map<Integer, Integer> all = new HashMap<>();
			for (int ally : HallSieges.allies(hall.getId()))
			{
				all.put(ally, 1);
			}
			final Location at = zone.getZone().getCenterPoint();
			LivingSieges.prebuild(Map.of(hall.getId(), new ClanRules.SiegeProfile(at.getX(), at.getY(), at.getZ(), List.of(new ClanRules.SiegeWave(all, 0, 0.0, 0.0, 0.0)))), true);
			int strongest = 0;
			for (int ally : all.keySet())
			{
				final ClanRules.GuardStats row = LivingSieges.guardStats(ally);
				if ((row != null) && ((strongest == 0) || (row.hp() > LivingSieges.guardStats(strongest).hp())))
				{
					strongest = ally;
				}
			}
			if (all.keySet().stream().allMatch(id -> LivingSieges.guardStats(id) != null))
			{
				profile = new ClanRules.SiegeProfile(at.getX(), at.getY(), at.getZ(), List.of(new ClanRules.SiegeWave(Map.of(strongest, 1), 0, 0.0, 0.0, 0.0)));
			}
		}
		else if (HallSieges.game(hall.getId()) && (zone != null))
		{
			// shortcut: the arena mini-game (letters, the yeti, the debuffs) is not played; a clan's paper fight is against one Hot Springs Gourd, the thing it must break; upgrade by a hot party that plays the arena.
			final Location at = zone.getZone().getCenterPoint();
			final ClanRules.SiegeProfile built = new ClanRules.SiegeProfile(at.getX(), at.getY(), at.getZ(), List.of(new ClanRules.SiegeWave(Map.of(HallSieges.GOURD, 1), 0, 0.0, 0.0, 0.0)));
			LivingSieges.prebuild(Map.of(hall.getId(), built), true);
			if (LivingSieges.guardStats(HallSieges.GOURD) != null)
			{
				profile = built;
			}
		}
		else if ((boss != null) && (zone != null))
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

	/** @return the war decrees a bot carries */
	private static long decrees(ColdBot bot)
	{
		return (bot == null) ? 0L : bot.getItems().carried().getOrDefault(HallSieges.WAR_DECREE, 0L);
	}

	/**
	 * Registers a living clan for a flag war or Rainbow Springs as the messenger does, the leader paying up front under its lock and given the cost back if
	 * the server refuses or throws ({@link HallSieges#enroll}). A flag war: the 200000 fee, then the server's registration with the clan's flag, leader and an ally nobody
	 * holds. Rainbow Springs: the war decrees the leader really carries (all of them, as the messenger takes them: they are the bid); nothing makes one for a bot.
	 * shortcut: the flag war's quest-item route (Q504 / Q655: 30 amulets or stones for the proof) is not played, bots always pay the fee; upgrade by a bot quest for the proof.
	 * shortcut: only the leader is entered as a flag-war member (the server's registration does that); the 17 more a clan may enter (RegisterMember) are not.
	 * @return whether the clan is registered
	 */
	private boolean enroll(SiegableHall hall, Clan clan, LivingSieges.Side side, List<ColdBot> bots, RaidDirector.Host host)
	{
		final ClanHallSiegeEngine engine = hall.getSiege();
		final ColdBot leader = LivingSieges.byId(bots).get(side.leaderId());
		if (leader == null)
		{
			return false;
		}
		final boolean flags = HallSieges.flagWar(hall.getId());
		final List<Integer> taken = new ArrayList<>();
		for (SiegeClan attacker : engine.getAttackerClans())
		{
			taken.add(engine.allyOf(attacker.getClanId()));
		}
		final int ally = flags ? HallSieges.pickAlly(hall.getId(), taken) : 0;
		synchronized (leader)
		{
			final long cost = flags ? HallSieges.FLAG_FEE : decrees(leader);
			if ((flags && ((ally == 0) || !HallSieges.flagRoom(engine.getAttackerClans().size(), leader.getAdena()))) || (cost < 1L))
			{
				return false;
			}
			boolean registered = false;
			try
			{
				registered = HallSieges.enroll(change -> pay(leader, flags, change), () -> engine.registerLiving(clan, flags ? ally : (int) Math.min(cost, Integer.MAX_VALUE)), cost);
			}
			finally
			{
				host.save(leader);
			}
			return registered;
		}
	}

	/** Adds to what a leader holds (adena, or war decrees); a take it cannot cover throws, so nothing is registered on a cost not paid. */
	private static void pay(ColdBot leader, boolean adena, long change)
	{
		if (adena)
		{
			leader.setAdena(leader.getAdena() + change);
		}
		else if (change < 0L)
		{
			if (!leader.getItems().remove(HallSieges.WAR_DECREE, -change))
			{
				throw new IllegalStateException("the leader has no war decrees to hand in");
			}
		}
		else
		{
			leader.getItems().takeIn(HallSieges.WAR_DECREE, change);
		}
	}

	/**
	 * The rule for a hall where a real clan is registered or owns it (a flag war, Rainbow Springs): the bot clans that registered earlier are taken off the list
	 * (the owner stays, as the siege registers it itself) and their leaders get their cost back at once, so a real clan fights real clans and the hall is never decided
	 * between a real clan and the warriors or arenas of bots that are not there. A real clan alone is then called off for lack of interest, as stock does; its hall stays.
	 * The cost is worked out from the hall's own list (the flag war's fee, the bid Rainbow Springs keeps), not remembered, so a restart loses nothing. A clan whose leader is not
	 * a cold bot right now (a hot one holds its own bag) stays on the list and is looked at again next pass: nothing is taken off the list unless it is paid back.
	 */
	private void withdraw(SiegableHall hall, ClanRules.Book book, List<ColdBot> bots, RaidDirector.Host host)
	{
		final ClanHallSiegeEngine engine = hall.getSiege();
		final boolean realOwner = (hall.getOwnerId() != 0) && (book.get(hall.getOwnerId()) == null);
		if (!realOwner && !realAttacker(engine, book))
		{
			return;
		}
		for (SiegeClan attacker : new ArrayList<>(engine.getAttackerClans()))
		{
			final int clanId = attacker.getClanId();
			final Clan clan = ClanTable.getInstance().getClan(clanId);
			if ((book.get(clanId) == null) || (clanId == hall.getOwnerId()) || (clan == null))
			{
				continue;
			}
			ColdBot leader = null;
			for (ColdBot bot : bots)
			{
				if (bot.getCharId() == clan.getLeaderId())
				{
					leader = bot;
				}
			}
			if (leader == null)
			{
				continue;
			}
			// Paid back first, off the list second: a clan is never off the list unpaid. A leader between cold and hot cannot be paid this instant, so the clan stays and the
			// next pass (and the siege's start) tries again.
			final boolean adena = HallSieges.flagWar(hall.getId());
			if (!host.refund(leader, adena ? Inventory.ADENA_ID : HallSieges.WAR_DECREE, HallSieges.refund(hall.getId(), engine.bidOf(clanId))))
			{
				continue;
			}
			if (!engine.unregisterLiving(clanId))
			{
				LOGGER.warning("LivingPopulation: clan " + clan.getName() + " was paid back for the siege of " + hall.getName() + " but was already off its list.");
			}
			LOGGER.info("LivingPopulation: clan " + clan.getName() + " withdraws from the siege of " + hall.getName() + ": a real clan is in it. Its leader has its cost back.");
		}
	}

	/** Gives the clans registered in a flag war with no ally one (the owner, whom the siege registers itself when the registration closes). */
	private static void giveAllies(SiegableHall hall, ClanRules.Book book)
	{
		final ClanHallSiegeEngine engine = hall.getSiege();
		final List<Integer> taken = new ArrayList<>();
		for (SiegeClan attacker : engine.getAttackerClans())
		{
			taken.add(engine.allyOf(attacker.getClanId()));
		}
		for (SiegeClan attacker : engine.getAttackerClans())
		{
			if ((book.get(attacker.getClanId()) != null) && (engine.allyOf(attacker.getClanId()) == 0))
			{
				final int ally = HallSieges.pickAlly(hall.getId(), taken);
				if ((ally != 0) && engine.chooseAlly(attacker.getClanId(), ally))
				{
					taken.add(ally);
				}
			}
		}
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
			if ((player != null) && (player.getClient() != null) && !player.isBuddyBot() && !player.isBotIgnored())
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
