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
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU General
 * Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.config.FeatureConfig;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.config.RatesConfig;
import org.l2jmobius.gameserver.data.sql.ClanHallTable;
import org.l2jmobius.gameserver.data.sql.ClanTable;
import org.l2jmobius.gameserver.data.xml.DynamicExpRateData;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.data.xml.SiegeScheduleData;
import org.l2jmobius.gameserver.managers.CastleManager;
import org.l2jmobius.gameserver.managers.ClanHallAuctionManager;
import org.l2jmobius.gameserver.managers.CursedWeaponsManager;
import org.l2jmobius.gameserver.managers.SiegeManager;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.holders.player.CursedWeapon;
import org.l2jmobius.gameserver.model.actor.instance.Artefact;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.residences.ClanHall;
import org.l2jmobius.gameserver.model.residences.ClanHallAuction;
import org.l2jmobius.gameserver.model.siege.Castle;
import org.l2jmobius.gameserver.model.siege.Siege;
import org.l2jmobius.gameserver.model.siege.SiegeClan;
import org.l2jmobius.gameserver.model.siege.SiegeScheduleDate;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Town;

/**
 * Living bot clans take castles from the NPCs and from each other (cold only). Like {@link RaidDirector}, with the castle's artifact as the boss:
 * <ul>
 * <li>Registration: while a castle that no clan or a living clan owns takes registrations, each living clan of the server's siege level
 * ({@code SiegeClanMinLevel}) plays its free members against the castle's guards wave by wave, as its siege profile has them
 * ({@link ClanRules.SiegeProfile}, siege_waves.tsv from tools/combat_sim/SiegeWaves.java: the way in through the gates and the keep's doors, the guards each leg
 * brings by their own AI and sight, each round of their calls a wave, the doors to break, the keep's guards that respawn during the engraving), on
 * paper ({@link RaidPlanner#fightWaves}, the raid planner's averaged fight and tuning, the guards' damage skills in it, the rests between waves, the buff
 * rounds, the falls and the walks back from the flag). Every living clan that clears the raid bar ({@code RaidMinWinChance}) registers as attacker through
 * the server's own rule ({@link Siege#registerAttacker(Clan)}), up to the server's attacker limit. One paper siege is played per check pass; its result is
 * used on the next tick. A clan is played against a castle once a day.</li>
 * <li>The siege: once it runs, if every clan in it is a living clan and no real player stands in the castle zone, the living clans meet at the gates on
 * paper (strongest first: paper chance at registration, then size), the last one standing plays the waves and its free members go
 * {@link ColdLife#SIEGING} for the time the paper siege takes. The leader must be among them: it engraves. When members left hunting while the siege was on
 * paper, the waves are played again with those who go. A castle a living clan owns has that clan's free members as the last wave (they hold the
 * artifact, healing and buffing as a team does), and they are drawn to the castle for the siege.</li>
 * <li>The end: the win is rolled on the paper chance. A win engraves the artifact through the server ({@link Castle#engrave}), which makes the clan the
 * owner (the siege ends once no other side is left, Siege.midVictory), so the server pays the castle reputation and the rest; the defenders held at the
 * castle each pay a death. Members pay their shots and potions, pay a death for every time the paper team fell and came back from its flag (the
 * server's AttackerRespawn), get the guards' experience as a raid party gets a boss's, use a Scroll of Escape home and die at the paper share (all of them on
 * a loss), as in a raid.</li>
 * <li>A siege under way and each clan's paper chance are saved (LivingPopulation-sieges.txt): after a restart the siege goes on to its end.</li>
 * </ul>
 * A clan whose castle is taken may take it back in the same siege, as players do.
 * A siege with a real player or a real clan in it is left alone: the clan stays registered and simply does not show up.
 * <p>The clan's flag stands where its way in starts: the first point on the way, from outside, that no guard reaches (SiegeWaves: beyond every guard's
 * attack range in its sight, SiegeGuardAI's aggro; siege_waves.tsv walks are measured from it). shortcut: a paper clan plants no real flag.
 * <p>On cold sim 4.0 the members' party buffs are the host's measured gains, as a raid's ({@link RaidDirector.Host#buffs}); a paper with gains not measured
 * yet waits a pass. A clan that cannot go when its paper siege is applied (leader not free, or a replay under the bar) stays home for that siege.
 */
public final class LivingSieges
{
	private static final Logger LOGGER = Logger.getLogger(LivingSieges.class.getName());

	/** How long the leader's Seal of Ruler casts (skills 00200-00299.xml, skill 246 hitTime 180000): the guards must be dead with this much siege left. */
	static final long ENGRAVE_MS = 180_000L;
	/** A clan that did not clear the bar for a castle is played again no sooner than this (its members level and gear up meanwhile). */
	static final long RETRY_MS = 24L * 3_600_000L;

	/** What the director reads off the members' bodies besides the raid host's. */
	public interface Bodies
	{
		/** @return how fast the bot gets its HP and MP back sitting, or null when it has no body to read (cold model 2.0) */
		RaidPlanner.Recovery recovery(ColdBot bot);

		/** @return its M.Def as a raid member (against the guards' magic) */
		double mDef(ColdBot bot, ColdLife.Context life);

		/**
		 * @param party its party in the siege (itself among them): their buffs on it (cold sim 4.0)
		 * @return its run speed (units a second), 0 when not known
		 */
		double runSpeed(ColdBot bot, List<ColdBot> party);

		/** @return the share of its damage that is magic (counted against the guards' M.Def) */
		double magicShare(ColdBot bot);
	}

	/** A running siege of a living clan: what is saved, and its members and the held defenders. */
	private record Assault(ClanRules.SiegeSave save, List<ColdBot> members, List<ColdBot> defenders)
	{
	}

	/** One clan beat another on paper at the castle (contested siege): the losers' team pays a death each, the winners those who fell. */
	private record Clash(int winner, int loser, List<Long> loserTeam, List<Long> winnerDead)
	{
	}

	/** What a paper siege found: the clan that goes, its team against the waves, the terms they were played under, and the clashes on the way. */
	private record Outcome(int clanId, RaidPlanner.Siege team, RaidPlanner.Terms terms, List<Clash> clashes, boolean leaderFell, List<List<RaidPlanner.Member>> teams)
	{
	}

	/** A clan's side: its members as the planner takes them, their rows, and its leader's bot id (it engraves). */
	record Side(List<RaidPlanner.Member> team, List<ColdBot> bots, long leaderId)
	{
	}

	/** A living clan in a contested siege. */
	private record Contender(int clanId, Side side)
	{
	}

	/**
	 * The artifact a clan goes for and the waves on the way, each as the planner takes it (its strongest guard as the "boss", the rest grouped).
	 * @param walks each wave's way from the flag, along the route
	 * @param guards each wave's guards for their experience: {level, exp, sp, count} (none for a gate)
	 */
	record Target(Point at, List<RaidPlanner.Boss> waves, RaidDirector.BossInfo boss, int minLevel, List<Double> walks, List<List<double[]>> guards)
	{
	}

	/** The owning living clan's free members as the castle's last wave, and as the planner takes them (their fight when they hold it). */
	private record Defense(RaidPlanner.Boss foes, List<Long> ids, List<RaidPlanner.Member> members)
	{
	}

	/** A paper siege, settled: for a registration ({@code assault} false) or for a siege under way that started at {@code siegeStart} (minutes). */
	private record Paper(boolean assault, int clanId, int siegeStart, double bar, Target target, List<Long> defenders, RaidPlanner.Buffs buffs, CompletableFuture<Outcome> result)
	{
	}

	private final Random _random;
	private final Map<Integer, Paper> _papers = new HashMap<>(); // castle -> its settled paper siege, used on the next tick (only the resolver thread reads or writes this map)
	private final Map<Integer, Assault> _assaults = new HashMap<>(); // castle -> its running siege
	private final Map<Long, Long> _retryAt = new HashMap<>(); // castle x clan -> not played again before
	private final Map<Integer, ClanRules.SiegeProfile> _profiles; // castle -> its waves (siege_waves.tsv)
	private final Map<Integer, Integer> _skipped = new HashMap<>(); // castle -> the siege start it was left alone for (logged once)
	private final Map<Long, Long> _cursedUntil = new HashMap<>(); // castle x clan -> its leader bears a cursed weapon: not played before this (logged once)
	private final Map<Long, Double> _strength = new HashMap<>(); // castle x clan -> its paper chance when it registered (decides a contested siege; saved)
	private long _nextCheck;
	private int _budget; // paper sieges left in this pass
	private boolean _dirty;
	private final LivingHallSieges _halls = new LivingHallSieges(); // living clans in the boss-kill clan halls

	/** @param on module.ini HallSieges: whether living clans register for and fight the boss-kill clan hall sieges */
	public static void setHallSieges(boolean on)
	{
		LivingHallSieges.setEnabled(on);
	}

	/**
	 * @param random the dice
	 * @param profiles each castle's siege waves (a castle with none is left alone)
	 */
	public LivingSieges(Random random, Map<Integer, ClanRules.SiegeProfile> profiles)
	{
		_random = random;
		_profiles = profiles;
		prebuild(profiles); // the guards' numbers once, at the siege system's start, never on the siege tick
	}

	/** @return whether the bot is in a siege under way (attacking or held as a defender) */
	public synchronized boolean busy(long botId)
	{
		if (_halls.busy(botId))
		{
			return true;
		}
		for (Assault assault : _assaults.values())
		{
			if (assault.save().members().contains(botId) || assault.save().defenders().contains(botId))
			{
				return true;
			}
		}
		return false;
	}

	/** @return whether something to save changed since the last {@link #save} */
	public synchronized boolean dirty()
	{
		return _dirty || _halls.dirty();
	}

	/** @return the clan hall paper sieges under way as lines for the same file, after {@link ClanRules#encodeSieges} of {@link #save} */
	public synchronized String saveHalls()
	{
		return _halls.encode();
	}

	/**
	 * Takes back the clan hall paper sieges {@link #saveHalls} wrote, with their members still SIEGING.
	 * @param text the sieges file
	 * @param bots all bots
	 * @return the ids of the bots held by a clan hall siege again
	 */
	public synchronized Set<Long> restoreHalls(String text, List<ColdBot> bots)
	{
		return _halls.restore(text, bots);
	}

	/** @return the sieges under way and the paper chances, to save */
	public synchronized ClanRules.SiegeBook save()
	{
		_dirty = false;
		final List<ClanRules.SiegeSave> assaults = new ArrayList<>();
		for (Assault assault : _assaults.values())
		{
			assaults.add(assault.save());
		}
		return new ClanRules.SiegeBook(assaults, new LinkedHashMap<>(_strength));
	}

	/**
	 * Takes back what {@link #save} gave after a restart: the paper chances, and each siege under way with its members still SIEGING.
	 * @param book what was saved
	 * @param bots all bots
	 * @return the ids of the bots held by a siege again
	 */
	public synchronized Set<Long> restore(ClanRules.SiegeBook book, List<ColdBot> bots)
	{
		_strength.putAll(book.strength());
		final Map<Long, ColdBot> byId = new HashMap<>();
		for (ColdBot bot : bots)
		{
			byId.put(bot.getId(), bot);
		}
		final Set<Long> held = new HashSet<>();
		for (ClanRules.SiegeSave save : book.assaults())
		{
			final List<ColdBot> members = sieging(save.members(), byId);
			final List<ColdBot> defenders = sieging(save.defenders(), byId);
			if (members.isEmpty())
			{
				continue;
			}
			_assaults.put(save.castleId(), new Assault(save, members, defenders));
			members.forEach(bot -> held.add(bot.getId()));
			defenders.forEach(bot -> held.add(bot.getId()));
		}
		if (!held.isEmpty())
		{
			LOGGER.info("LivingPopulation: resumed " + _assaults.size() + " siege(s) under way with " + held.size() + " members.");
		}
		return held;
	}

	private static List<ColdBot> sieging(List<Long> ids, Map<Long, ColdBot> byId)
	{
		final List<ColdBot> out = new ArrayList<>();
		for (long id : ids)
		{
			final ColdBot bot = byId.get(id);
			if ((bot != null) && ColdLife.SIEGING.equals(bot.getActivity()))
			{
				out.add(bot);
			}
		}
		return out;
	}

	/**
	 * One step: ends the assaults that are over, sends members to the sieges of living clans that started, and registers clans.
	 * @param now now
	 * @param bots all bots
	 * @param book the living clans
	 * @param life the shared context
	 * @param host the raid host (it builds the fighters, takes the supplies and saves the rows)
	 * @param config the raid settings (level window, check interval, planner)
	 * @param bodies the members' regen, M.Def and run speed
	 */
	public synchronized void tick(long now, List<ColdBot> bots, ClanRules.Book book, ColdLife.Context life, RaidDirector.Host host, RaidDirector.Config config, Bodies bodies)
	{
		for (Assault assault : new ArrayList<>(_assaults.values()))
		{
			if (now >= assault.save().endAt())
			{
				_assaults.remove(assault.save().castleId());
				_dirty = true;
				try
				{
					finish(assault, now, life, host);
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: ending the siege of " + assault.save().castleName() + " failed: " + e.getMessage(), e);
					release(assault.members(), now, host);
					release(assault.defenders(), now, host);
				}
			}
		}
		for (Map.Entry<Integer, Paper> done : new ArrayList<>(_papers.entrySet()))
		{
			if (done.getValue().result().isDone())
			{
				_papers.remove(done.getKey());
				try
				{
					applyPaper(done.getKey(), done.getValue(), now, bots, book, life, host, config, bodies);
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: the paper siege for castle " + done.getKey() + " failed: " + e.getMessage(), e);
					if (done.getValue().assault())
					{
						_skipped.put(done.getKey(), done.getValue().siegeStart()); // not played again for this siege
					}
				}
			}
		}
		_halls.tick(now, bots, book, life, host, config, bodies, _random);
		if (now < _nextCheck)
		{
			return;
		}
		_nextCheck = now + config.checkMs();
		_budget = 1;
		for (Castle castle : CastleManager.getInstance().getCastles())
		{
			try
			{
				final Siege siege = castle.getSiege();
				if (_papers.containsKey(castle.getResidenceId()))
				{
					continue; // its paper siege is still running
				}
				if (siege.isInProgress())
				{
					if (!_assaults.containsKey(castle.getResidenceId()))
					{
						assault(castle, now, bots, book, life, host, config, bodies);
					}
				}
				else if (((castle.getOwnerId() == 0) || (book.get(castle.getOwnerId()) != null)) && !siege.isRegistrationOver() && sieges(castle))
				{
					register(castle, now, bots, book, life, host, config, bodies);
				}
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: the siege pass for " + castle.getName() + " failed: " + e.getMessage(), e);
			}
		}
	}

	/** @return how long the castle's siege has left: its date and length on the siege clock ({@link Siege#stockNow}), a duration the cold clock can add to its own now */
	private static long siegeLeft(Siege siege)
	{
		return SiegeCalendar.siegeLeft(siege.getSiegeDate().getTimeInMillis(), SiegeManager.getInstance().getSiegeLength(), Siege.stockNow());
	}

	private static boolean _owned; // the stock calendars are on the sim clock (LivingStockClock.owns)
	private static long _offset1x; // the sim clock minus real time, as it was at speed 1
	private static boolean _seen1x;

	/**
	 * The stock calendars on the sim clock above speed 1, once a resolver tick whether or not clans, raids or combat run: the castle sieges (each steps through
	 * the stock code, {@link Siege#simTick}: the registration end, the start, the end, the next date by the stock rule), the clan hall sieges, the cursed weapons'
	 * end times (a cold bearer's weapon lasts its duration in sim time) and the clan halls' auctions, rent and function fees. While the sim calendar owns them
	 * ({@link LivingStockClock}) the stock real-time timers stand still. On a switch of speed every stock date moves to the other clock keeping its time left, the
	 * stock timers are set again at 1x, once, logged; a failure for one castle does not leave the others half switched. At speed 1 nothing changes for a real player.
	 * @param now the sim clock
	 */
	public static synchronized void stockClocks(long now)
	{
		final boolean fast = LivingClock.speed() > 1;
		if (!fast)
		{
			_offset1x = LivingClock.offset(); // fixed while the speed is 1: the sim clock minus real time the dates are shifted by when it goes above
			_seen1x = true;
		}
		if (fast != _owned)
		{
			// A server started above speed 1 shifts by the clock's saved offset: the dates were saved on real time (the stop hands them back, releaseClocks).
			handOver(fast, Math.max(0L, fast ? (_seen1x ? _offset1x : LivingClock.offset()) : LivingClock.offset()), now); // the sim clock never runs behind: a fresh clock reads a few ms below real time (FPC-553)
		}
		if (!fast)
		{
			return;
		}
		if (_owned)
		{
			LivingStockClock.keepMark(LivingClock.offset()); // a crash from here leaves the dates on the sim clock: the next boot takes them back by this offset
		}
		try
		{
			for (CursedWeapon weapon : CursedWeaponsManager.getInstance().getCursedWeapons())
			{
				weapon.endIfDue();
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: ending a cursed weapon failed: " + e.getMessage(), e);
		}
		// The stock routines at the sim times the stock rules give: an auction at its end date, the weekly rent, each function's fee period.
		final long stockNow = Siege.stockNow();
		for (ClanHallAuction auction : new ArrayList<>(ClanHallAuctionManager.getInstance().getAuctions()))
		{
			try
			{
				auction.simStep(stockNow);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: ending the clan hall auction " + auction.getId() + " failed: " + e.getMessage(), e);
			}
		}
		for (ClanHall hall : new ArrayList<>(ClanHallTable.getAllClanHalls().values()))
		{
			try
			{
				hall.simStep(stockNow);
			}
			catch (Exception e)
			{
				LOGGER.log(Level.WARNING, "LivingPopulation: the rent and fees of " + hall.getName() + " failed: " + e.getMessage(), e);
			}
		}
	}

	/**
	 * Above speed 1, one step of the castle and clan hall siege calendars on the sim clock. It runs after the living clans' sieges were looked at in the same tick
	 * ({@link #tick}), so a paper siege whose time is up this tick finishes (its win is rolled and engraved) before the siege's own end can end it with no fight;
	 * the switch of the clocks itself ({@link #stockClocks}) runs at the start of the tick and does not wait for this.
	 * @param now the sim clock
	 */
	public static synchronized void siegeClocks(long now)
	{
		if (!_owned)
		{
			return;
		}
		for (Castle castle : CastleManager.getInstance().getCastles())
		{
			if (sieges(castle))
			{
				try
				{
					castle.getSiege().simTick();
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: the sim calendar for " + castle.getName() + " failed: " + e.getMessage(), e);
				}
			}
		}
		LivingHallSieges.simTick(now);
	}

	/** The population stops: the stock calendars go back to real time with their dates, so a server stopped above speed 1 saves real dates and its stock timers run. */
	public static synchronized void releaseClocks()
	{
		if (_owned)
		{
			handOver(false, LivingClock.offset(), LivingClock.now());
		}
		_seen1x = false; // a start after this one (the same JVM) reads the clock's offset afresh
	}

	private static void handOver(boolean toSim, long shift, long now)
	{
		// First the database, in one transaction with the marker: every stored date moves to the other clock at once, so a crash at any later point leaves
		// the marker saying which clock all of them are on (LivingStockClock.recoverAfterCrash). The moves in memory below store the same dates again.
		// A failed transaction changes nothing and the switch waits for the next tick: switching in memory alone would store some dates on the new clock
		// under a marker that says the old one.
		if (!LivingStockClock.convertStored(toSim, shift))
		{
			LOGGER.warning("LivingPopulation: the castle and clan hall calendars stay on the " + (toSim ? "real" : "sim") + " clock until the database takes the switch (tried again next tick).");
			return;
		}
		_owned = toSim;
		if (!toSim)
		{
			LivingStockClock.set(false); // first: the stock code below (the next dates) reads real time
			_seen1x = false; // 1x ticks of a later run set it again
		}
		for (Castle castle : CastleManager.getInstance().getCastles())
		{
			if (sieges(castle))
			{
				try
				{
					if (toSim)
					{
						castle.getSiege().toSimClock(shift);
					}
					else
					{
						castle.getSiege().toRealClock(shift);
					}
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: moving the siege of " + castle.getName() + " to the " + (toSim ? "sim" : "real") + " clock failed: " + e.getMessage(), e);
				}
			}
		}
		try
		{
			LivingHallSieges.switchClock(toSim, shift, now);
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: moving the clan hall sieges to the " + (toSim ? "sim" : "real") + " clock failed: " + e.getMessage(), e);
		}
		try
		{
			for (CursedWeapon weapon : CursedWeaponsManager.getInstance().getCursedWeapons())
			{
				weapon.switchClock(shift, toSim);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: moving the cursed weapons to the " + (toSim ? "sim" : "real") + " clock failed: " + e.getMessage(), e);
		}
		try
		{
			for (ClanHall hall : ClanHallTable.getAllClanHalls().values())
			{
				hall.switchClock(toSim, shift, now);
			}
			for (ClanHallAuction auction : new ArrayList<>(ClanHallAuctionManager.getInstance().getAuctions()))
			{
				auction.switchClock(toSim, shift);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "LivingPopulation: moving the clan hall rent, fees and auctions to the " + (toSim ? "sim" : "real") + " clock failed: " + e.getMessage(), e);
		}
		if (toSim)
		{
			LivingStockClock.set(true); // after every date moved: the stock timers are held and the stock clock is the sim clock from here
		}
		LOGGER.info("LivingPopulation: castle and clan hall sieges, the cursed weapons and the clan halls' auctions, rent and fees run on the " + (toSim ? ("sim calendar at " + LivingClock.speed() + "x (the stock real-time timers are held)") : "real calendar (the stock timers are set again)") + ".");
	}

	/** @return whether the castle has sieges at all (SiegeSchedule.xml) */
	private static boolean sieges(Castle castle)
	{
		final SiegeScheduleDate schedule = SiegeScheduleData.getInstance().getScheduleDateForCastleId(castle.getResidenceId());
		return (schedule != null) && schedule.siegeEnabled();
	}

	/** Plays each living clan that may register against the castle and registers the one with the best chance that clears the bar. */
	private void register(Castle castle, long now, List<ColdBot> bots, ClanRules.Book book, ColdLife.Context life, RaidDirector.Host host, RaidDirector.Config config, Bodies bodies)
	{
		final Target target = target(castle, config);
		if (target == null)
		{
			return;
		}
		for (ClanRules.Entry entry : book.entries())
		{
			final Clan clan = ClanTable.getInstance().getClan(entry.clanId());
			final long key = key(castle.getResidenceId(), entry.clanId());
			if ((clan == null) || (clan.getId() == castle.getOwnerId()) || allied(clan, castle) || (castle.getSiege().registerBlock(clan, Siege.ATTACKER) != null) || (_retryAt.getOrDefault(key, 0L) > now))
			{
				continue;
			}
			if (_budget <= 0)
			{
				return; // the rest are played in the next passes
			}
			final Side side = side(clan, target, bots, life, host, config, bodies);
			if (side == null)
			{
				_retryAt.put(key, now + RETRY_MS); // its leader cannot go: not looked at again for a day
				continue;
			}
			final RaidPlanner.Buffs buffs = host.buffs(target.boss(), byId(bots));
			final Defense defense = defense(castle, target, book, bots, life, host, config, bodies, buffs);
			if (!settled(host, buffs, (defense == null) ? List.of(side.team()) : List.of(side.team(), defense.members())))
			{
				continue; // on 4.0 the buffs its parties give are being measured (as a raid's team): it waits a pass rather than mixing numbers; the next clan may go
			}
			_budget--;
			_retryAt.put(key, now + RETRY_MS); // played: not again for a day, whatever came of it
			_papers.put(castle.getResidenceId(), new Paper(false, clan.getId(), 0, config.planner().minWinChance(), target, (defense == null) ? List.of() : defense.ids(), buffs, playContest(List.of(new Contender(clan.getId(), side)), target, defense, host, config, bodies, buffs, new Random())));
			return; // its result comes on a later tick; the first living clan that clears the bar takes the castle's slot
		}
	}

	/**
	 * A contested siege (user 2026-10-20: "the losing side pays deaths"): the strongest clan fights the next one on paper (its team against the other's members
	 * as foes, and the other way), the winner fights the next, and the last one standing plays the castle's waves. The winner of a clash goes on without the
	 * members it lost, from the HP and MP the clash left it (it rests first, as between waves), and the clash's time counts in the siege's.
	 */
	private static CompletableFuture<Outcome> playContest(List<Contender> contenders, Target target, Defense defense, RaidDirector.Host host, RaidDirector.Config config, Bodies bodies, RaidPlanner.Buffs buffs, Random dice)
	{
		final RaidPlanner.Params params = params(config);
		final List<RaidPlanner.Boss> waves = waves(target, defense);
		final double guardPDef = Math.max(1.0, target.boss().pDef());
		final double guardMDef = Math.max(1.0, target.boss().mDef());
		final List<List<RaidPlanner.Member>> teams = new ArrayList<>(); // every team the paper used (on 4.0 their gains must all be measured)
		for (Contender contender : contenders)
		{
			teams.add(contender.side().team());
		}
		// The averaged fight costs microseconds: it is settled right here, on the resolver thread, and its result is used on the next tick as before.
		final CompletableFuture<Outcome> result = new CompletableFuture<>();
		try
		{
			Contender champion = contenders.get(0);
			RaidPlanner.State state = RaidPlanner.State.WHOLE;
			double clashSeconds = 0.0;
			final List<Clash> clashes = new ArrayList<>();
			for (Contender challenger : contenders.subList(1, contenders.size()))
			{
				// Played both ways (each clan's team against the other's members as foes: a bot fought as a monster has no skills, so one way alone always
				// favours the side with the team). A side's strength is how much of it still stands when it has killed the other, to the ClanRules.CLASH_SURVIVAL power,
				// over the time it took; the stronger side wins more often (its share of the two strengths).
				final List<RaidPlanner.Member> championTeam = RaidPlanner.withState(champion.side().team(), state);
				final RaidPlanner.Team forward = RaidPlanner.fight(ClanRules.asFoes(challenger.clanId(), challenger.side().team(), guardPDef, guardMDef, params, 1.0, buffs), championTeam, RaidPlanner.withTimes(params, params.healSeconds() * state.healerMp(), params.maxFightSeconds()), buffs);
				final RaidPlanner.Team backward = RaidPlanner.fight(ClanRules.asFoes(champion.clanId(), championTeam, guardPDef, guardMDef, params, state.healerMp(), buffs), challenger.side().team(), params, buffs);
				final double championStrength = ClanRules.clashStrength(forward);
				final double challengerStrength = ClanRules.clashStrength(backward);
				final double total = championStrength + challengerStrength;
				final boolean holds = dice.nextDouble() < ((total > 0.0) ? (championStrength / total) : 0.5);
				final Contender winner = holds ? champion : challenger;
				final Contender loser = holds ? challenger : champion;
				final RaidPlanner.Team won = holds ? forward : backward;
				// Each of the winner's members falls at the share of the side the fight took (it is weaker for the waves by those it lost).
				final double fallChance = 1.0 - Math.min(1.0, won.ratio());
				final List<Long> dead = new ArrayList<>();
				final List<RaidPlanner.Member> standing = new ArrayList<>();
				final List<ColdBot> standingBots = new ArrayList<>();
				for (RaidPlanner.Member member : winner.side().team())
				{
					if (dice.nextDouble() < fallChance)
					{
						dead.add(member.id());
					}
					else
					{
						standing.add(member);
					}
				}
				for (ColdBot bot : winner.side().bots())
				{
					if (!dead.contains(bot.getId()))
					{
						standingBots.add(bot);
					}
				}
				clashes.add(new Clash(winner.clanId(), loser.clanId(), ids(loser.side().team()), dead));
				if (dead.contains(winner.side().leaderId()))
				{
					// Its leader fell: nobody is left to engrave, so the clan does not go (the deaths stand). Like any member who falls in a clash, the leader is
					// out of the siege: no server rule spares a clan leader, and the clash model sends no fallen member back from a flag.
					// shortcut: the challengers not yet met do not go either; upgrade by letting the next one storm the castle.
					result.complete(new Outcome(winner.clanId(), null, null, clashes, true, teams));
					return result;
				}
				clashSeconds += won.killSeconds();
				// shortcut: a clash spends only the healers' MP (its fights are played at full pace, no member MP followed); the waves after it follow every
				// member's (Terms#mana); upgrade by passing the side's Host.mana to the clash's fights and to after().
				state = RaidPlanner.after(holds ? state : RaidPlanner.State.WHOLE, won, won.killSeconds(), params.healSeconds());
				champion = new Contender(winner.clanId(), new Side(standing, standingBots, winner.side().leaderId()));
				teams.add(standing);
				// It rests before it goes on, as between waves: cut where the time left would not cover the waves fought whole.
				final RaidPlanner.Terms terms = terms(champion.side(), target, waves.size(), host, bodies, config, 0.0, RaidPlanner.State.WHOLE, buffs);
				final RaidPlanner.Rested rested = RaidPlanner.rest(standing, state, terms.recovery(), params.maxFightSeconds() - terms.prepSeconds() - clashSeconds - RaidPlanner.wholeSeconds(waves, standing, params, buffs, terms.mana()));
				clashSeconds += rested.seconds();
				state = rested.state();
			}
			final RaidPlanner.Terms terms = terms(champion.side(), target, waves.size(), host, bodies, config, clashSeconds, state, buffs);
			result.complete(new Outcome(champion.clanId(), RaidPlanner.fightWaves(waves, champion.side().team(), params, terms), terms, clashes, false, teams));
		}
		catch (Throwable t)
		{
			result.completeExceptionally(t);
		}
		return result;
	}

	/** @return the castle's waves, with the owning living clan's members as the last one */
	private static List<RaidPlanner.Boss> waves(Target target, Defense defense)
	{
		if (defense == null)
		{
			return target.waves();
		}
		final List<RaidPlanner.Boss> waves = new ArrayList<>(target.waves());
		waves.add(defense.foes());
		return waves;
	}

	/**
	 * What the waves are fought under for a side: the server's AttackerRespawn and respawn HP/MP (Siege.ini, Player.ini RespawnRestoreHP/MP), the raid host's
	 * preparation (a buff round and the rest after it), the members' sitting regen, each wave's walk from the flag at the slowest member's run speed (with its
	 * party's buffs on, Bodies.runSpeed), and on 4.0 the buffs each member's party gives it (the host's measure, as a raid's) and each member's MP in a fight
	 * (Host.mana: its damage window's MP use, followed wave to wave).
	 */
	static RaidPlanner.Terms terms(Side side, Target target, int waveCount, RaidDirector.Host host, Bodies bodies, RaidDirector.Config config, double startSeconds, RaidPlanner.State start, RaidPlanner.Buffs buffs)
	{
		final Map<Long, RaidPlanner.Recovery> recovery = new HashMap<>();
		final Map<Long, RaidPlanner.Mana> mana = new HashMap<>();
		double speed = Double.POSITIVE_INFINITY;
		final List<ColdBot> rows = side.bots();
		for (int i = 0; i < rows.size(); i++)
		{
			final ColdBot bot = rows.get(i);
			final int partyStart = (i / RaidPlanner.PARTY_SIZE) * RaidPlanner.PARTY_SIZE; // its party: the side's members by 9 in its order, as the planner splits them
			final RaidPlanner.Recovery r = bodies.recovery(bot);
			if (r != null)
			{
				recovery.put(bot.getId(), r);
			}
			final RaidPlanner.Mana m = host.mana(bot, target.boss()); // its damage window's MP on the strongest guard, the one its damage is planned against
			if (m != null)
			{
				mana.put(bot.getId(), m);
			}
			final double run = bodies.runSpeed(bot, rows.subList(partyStart, Math.min(rows.size(), partyStart + RaidPlanner.PARTY_SIZE)));
			if (run > 0.0)
			{
				speed = Math.min(speed, run);
			}
		}
		double farthest = 0.0;
		for (double walk : target.walks())
		{
			farthest = Math.max(farthest, walk);
		}
		final List<Double> walks = new ArrayList<>();
		for (int i = 0; i < waveCount; i++)
		{
			final double way = (i < target.walks().size()) ? target.walks().get(i) : farthest; // the defenders hold the artifact, at the end of the way
			walks.add(Double.isInfinite(speed) ? 0.0 : (way / speed));
		}
		final double prep = host.prepMs(side.bots(), new RaidPlanner.Team(side.team(), 0.0, 0.0, 0.0)) / 1000.0;
		final double respawnSeconds = SiegeManager.getInstance().getAttackerRespawnDelay() / 1000.0;
		return new RaidPlanner.Terms(respawnSeconds, 1 + config.retries(), prep, walks, PlayerConfig.RESPAWN_RESTORE_HP, PlayerConfig.RESPAWN_RESTORE_MP, recovery, startSeconds, start, buffs, mana);
	}

	private static List<Long> ids(List<RaidPlanner.Member> team)
	{
		final List<Long> out = new ArrayList<>();
		for (RaidPlanner.Member member : team)
		{
			out.add(member.id());
		}
		return out;
	}

	/** The owning living clan's free members as the castle's last wave, or null when no living clan owns it or none is free. */
	private Defense defense(Castle castle, Target target, ClanRules.Book book, List<ColdBot> bots, ColdLife.Context life, RaidDirector.Host host, RaidDirector.Config config, Bodies bodies, RaidPlanner.Buffs buffs)
	{
		final int owner = castle.getOwnerId();
		if ((owner == 0) || (book.get(owner) == null))
		{
			return null;
		}
		final List<RaidPlanner.Member> foes = new ArrayList<>();
		for (ColdBot bot : freeDefenders(owner, bots, life))
		{
			final RaidPlanner.Member member = host.member(bot, target.boss(), life);
			if (member != null)
			{
				foes.add(member.withMDef(bodies.mDef(bot, life)).withMagicShare(bodies.magicShare(bot)));
			}
		}
		final RaidPlanner.Boss boss = ClanRules.asFoes(owner, foes, target.boss().pDef(), target.boss().mDef(), params(config), 1.0, buffs);
		return (boss == null) ? null : new Defense(boss, ids(foes), foes);
	}

	/**
	 * @return the clan's members free to defend its castle: those a raid party may take (RaidDirector's candidates: not hot, no class change pending or due,
	 *         supplied; RaidHost.member then wants them hunting with a Scroll of Escape), and not on a quest hunt (a quest hunt is HUNTING too)
	 */
	private static List<ColdBot> freeDefenders(int clanId, List<ColdBot> bots, ColdLife.Context life)
	{
		final List<ColdBot> out = new ArrayList<>();
		for (ColdBot bot : bots)
		{
			if ((bot.getClanId() == clanId) && !bot.isHotLock() && ColdLife.isHunting(bot.getActivity()) && !ColdLife.classChangePending(bot, life) && ColdLife.canSupplyForRaid(bot, life) && (ColdLife.questHunt(bot, life) == null))
			{
				out.add(bot);
			}
		}
		return out;
	}

	/** Back on the resolver thread: registers the clan, or sends its members, if the castle still wants it. */
	private void applyPaper(int castleId, Paper paper, long now, List<ColdBot> bots, ClanRules.Book book, ColdLife.Context life, RaidDirector.Host host, RaidDirector.Config config, Bodies bodies)
	{
		final Outcome outcome = paper.result().join();
		final RaidPlanner.Siege played = outcome.team();
		final Castle castle = CastleManager.getInstance().getCastleById(castleId);
		final Clan clan = ClanTable.getInstance().getClan(outcome.clanId());
		if ((castle == null) || (clan == null))
		{
			return;
		}
		final Siege siege = castle.getSiege();
		if (!settled(host, paper.buffs(), outcome.teams()))
		{
			// On 4.0 a team the paper used (a clash winner's standing members) had party buffs not measured yet: its numbers are not used; the measuring is
			// queued and the castle is played again on the next pass (a registration is not held off for the day).
			if (!paper.assault())
			{
				_retryAt.remove(key(castleId, outcome.clanId()));
			}
			return;
		}
		if (paper.assault())
		{
			if (siege.isInProgress() && (paper.siegeStart() == (int) (siege.getSiegeDate().getTimeInMillis() / 60_000L)) && !othersIn(siege, book) && !realPlayerIn(siege))
			{
				if (outcome.leaderFell())
				{
					payClashes(castle, outcome.clashes(), now, bots, life, host); // the clashes happened: their deaths are paid
					LOGGER.info("LivingPopulation: the leader of clan " + clan.getName() + " fell at the gates of " + castle.getName() + ": the clan does not storm it.");
					_skipped.put(castleId, paper.siegeStart()); // not played again for this siege (it would pay the clashes again)
					return;
				}
				send(castle, clan, paper, outcome, now, bots, book, life, host, config, bodies);
			}
			return;
		}
		if ((played == null) || (played.winChance() < paper.bar()) || ((castle.getOwnerId() != 0) && (book.get(castle.getOwnerId()) == null)) || siege.isRegistrationOver() || siege.isInProgress())
		{
			return;
		}
		if (siege.registerAttacker(clan))
		{
			_strength.put(key(castleId, clan.getId()), played.winChance());
			_dirty = true;
			LOGGER.info("LivingPopulation: clan " + clan.getName() + " registered for the siege of " + castle.getName() + " (win chance on paper " + Math.round(played.winChance() * 100.0) + "%).");
		}
	}

	/** The clashes of a contested siege: the losers pay a death each, the winners those who fell (cold members still hunting; the others were elsewhere). */
	private void payClashes(Castle castle, List<Clash> clashes, long now, List<ColdBot> bots, ColdLife.Context life, RaidDirector.Host host)
	{
		final Map<Long, ColdBot> byId = new HashMap<>();
		for (ColdBot bot : bots)
		{
			byId.put(bot.getId(), bot);
		}
		for (Clash clash : clashes)
		{
			final Clan winner = ClanTable.getInstance().getClan(clash.winner());
			final Clan loser = ClanTable.getInstance().getClan(clash.loser());
			final String winnerName = (winner == null) ? "another clan" : winner.getName();
			final String loserName = (loser == null) ? "another clan" : loser.getName();
			LOGGER.info("LivingPopulation: clan " + winnerName + " beat clan " + loserName + " at the gates of " + castle.getName() + ".");
			LivingClans.clanHit(clash.loser(), clash.winner(), ClanGrudges.Hit.CONTEST_LOST); // Phase 6: the loser remembers
			for (long id : clash.loserTeam())
			{
				pay(byId.get(id), "the clan " + winnerName + " at " + castle.getName(), now, life, host);
			}
			for (long id : clash.winnerDead())
			{
				pay(byId.get(id), "the clan " + loserName + " at " + castle.getName(), now, life, host);
			}
		}
	}

	/** A death for a member of a clan that fought at a castle, if it is still a cold hunter. */
	private static void pay(ColdBot bot, String against, long now, ColdLife.Context life, RaidDirector.Host host)
	{
		if ((bot == null) || bot.isHotLock() || !ColdLife.isHunting(bot.getActivity()))
		{
			return;
		}
		synchronized (bot)
		{
			final List<DecisionLog.Event> events = new ArrayList<>();
			ColdLife.lostClash(bot, against, life, events);
			bot.getDecisions().addTick(now, events);
			bot.setUpdatedAt(now);
			host.save(bot);
		}
	}

	/** @return whether the clan is allied with the castle's owner or with a clan already registered to attack it (Phase 6: allies never fight over a castle) */
	private static boolean allied(Clan clan, Castle castle)
	{
		if (clan.getAllyId() == 0)
		{
			return false;
		}
		final Clan owner = ClanTable.getInstance().getClan(castle.getOwnerId());
		if ((owner != null) && (owner.getAllyId() == clan.getAllyId()))
		{
			return true;
		}
		for (SiegeClan attacker : castle.getSiege().getAttackerClans())
		{
			final Clan other = ClanTable.getInstance().getClan(attacker.getClanId());
			if ((other != null) && (other != clan) && (other.getAllyId() == clan.getAllyId()))
			{
				return true;
			}
		}
		return false;
	}

	/** @return whether anyone but living clans is in the siege (a defender or a real player's clan) */
	private static boolean othersIn(Siege siege, ClanRules.Book book)
	{
		for (SiegeClan defender : siege.getDefenderClans())
		{
			if (book.get(defender.getClanId()) == null)
			{
				return true; // a real clan defends (a living owner defends on paper)
			}
		}
		for (SiegeClan attacker : siege.getAttackerClans())
		{
			if (book.get(attacker.getClanId()) == null)
			{
				return true;
			}
		}
		return false;
	}

	private static long key(int castleId, int clanId)
	{
		return ((long) castleId << 32) | (clanId & 0xffffffffL);
	}

	/**
	 * A clan leader that bears a cursed weapon cannot engrave (ConditionPlayerCanTakeCastle: isCursedWeaponEquipped). Its clan is then left out of this
	 * castle's siege until the curse could end (the weapon's end time) or the siege ends, whichever comes first, logged once, so the siege is not played on
	 * paper again every pass. The weapon can end sooner (its bearer killed): the clan is then looked at again at that time only.
	 * @return whether the leader bears one now (or did when last looked at, within that time)
	 */
	private boolean leaderCursed(Castle castle, Clan clan, long now)
	{
		final long key = key(castle.getResidenceId(), clan.getId());
		if (_cursedUntil.getOrDefault(key, 0L) > now)
		{
			return true;
		}
		final int itemId = CursedWeaponsManager.getInstance().checkOwnsWeaponId(clan.getLeaderId());
		if (itemId < 0)
		{
			_cursedUntil.remove(key);
			return false;
		}
		final CursedWeapon weapon = CursedWeaponsManager.getInstance().getCursedWeapon(itemId);
		final Siege siege = castle.getSiege();
		// The weapon's end and the siege date are on the siege clock (CursedWeapon.clock, Siege.stockNow: real time, the sim clock above speed 1), not on the cold clock
		// the pass gets as now, which is ahead of real time after a faster run: both left times are durations on their own clock.
		final long siegeLeft = siegeLeft(siege);
		final long curseLeft = (weapon == null) ? siegeLeft : Math.max(1L, weapon.getTimeLeft());
		final long wait = Math.min(siegeLeft, curseLeft);
		_cursedUntil.put(key, now + wait);
		LOGGER.info("LivingPopulation: clan " + clan.getName() + " leaves the siege of " + castle.getName() + " alone for " + Math.max(1L, wait / 60_000L) + " min: its leader bears " + ((weapon == null) ? "a cursed weapon" : weapon.getName()) + " and cannot engrave.");
		return true;
	}

	/** Plays the living clans registered for this siege, when nobody else is in it. */
	private void assault(Castle castle, long now, List<ColdBot> bots, ClanRules.Book book, ColdLife.Context life, RaidDirector.Host host, RaidDirector.Config config, Bodies bodies)
	{
		final Siege siege = castle.getSiege();
		final Map<Integer, Double> chance = new HashMap<>();
		final Map<Integer, Integer> members = new HashMap<>();
		for (SiegeClan attacker : siege.getAttackerClans())
		{
			final Clan living = (book.get(attacker.getClanId()) != null) ? ClanTable.getInstance().getClan(attacker.getClanId()) : null;
			if (living != null)
			{
				chance.put(living.getId(), _strength.getOrDefault(key(castle.getResidenceId(), living.getId()), 0.0));
				members.put(living.getId(), living.getMembersCount());
			}
		}
		if (chance.isEmpty())
		{
			return;
		}
		// Contested (user 2026-10-20): the living clans meet at the gates strongest first (paper chance at registration, then size); they fight it out on paper and the last one standing
		// sieges. A castle a living clan owns has that clan's members as the last wave.
		final List<Integer> order = new ArrayList<>(chance.keySet());
		final List<Integer> ranked = new ArrayList<>();
		while (!order.isEmpty())
		{
			final Map<Integer, Double> left = new HashMap<>();
			for (int id : order)
			{
				left.put(id, chance.get(id));
			}
			final int best = ClanRules.strongest(left, members);
			ranked.add(best);
			order.remove(Integer.valueOf(best));
		}
		final Clan first = ClanTable.getInstance().getClan(ranked.get(0));
		final int startedAt = (int) (siege.getSiegeDate().getTimeInMillis() / 60_000L);
		if (othersIn(siege, book) || realPlayerIn(siege))
		{
			if ((_skipped.put(castle.getResidenceId(), startedAt) == null) && (first != null))
			{
				LOGGER.info("LivingPopulation: clan " + first.getName() + " leaves the siege of " + castle.getName() + " alone: real players are in it.");
			}
			return;
		}
		if (Integer.valueOf(startedAt).equals(_skipped.get(castle.getResidenceId())))
		{
			return; // left alone once, left alone for the whole siege
		}
		final Target target = target(castle, config);
		if (target == null)
		{
			return;
		}
		final List<Contender> contenders = new ArrayList<>();
		boolean cursed = false;
		for (int id : ranked)
		{
			final Clan clan = ClanTable.getInstance().getClan(id);
			if ((clan != null) && leaderCursed(castle, clan, now))
			{
				cursed = true; // left out until its curse could end, without playing the siege on paper every pass
				continue;
			}
			final Side side = (clan == null) ? null : side(clan, target, bots, life, host, config, bodies);
			if ((side == null) || side.team().isEmpty())
			{
				if (clan != null)
				{
					LOGGER.info("LivingPopulation: clan " + clan.getName() + " cannot field its leader for the siege of " + castle.getName() + ".");
				}
				continue;
			}
			contenders.add(new Contender(id, side));
		}
		if (contenders.isEmpty())
		{
			if (!cursed)
			{
				_skipped.put(castle.getResidenceId(), startedAt); // a cursed leader's clan may still go once its curse ends within the siege
			}
			return;
		}
		final RaidPlanner.Buffs buffs = host.buffs(target.boss(), byId(bots));
		final Defense defense = defense(castle, target, book, bots, life, host, config, bodies, buffs);
		final List<List<RaidPlanner.Member>> teams = new ArrayList<>();
		contenders.forEach(c -> teams.add(c.side().team()));
		if (defense != null)
		{
			teams.add(defense.members());
		}
		if (!settled(host, buffs, teams))
		{
			return; // on 4.0 the buffs its parties give are being measured (as a raid's team): played on a later pass rather than mixing numbers
		}
		_papers.put(castle.getResidenceId(), new Paper(true, contenders.get(0).clanId(), startedAt, config.planner().minWinChance(), target, (defense == null) ? List.of() : defense.ids(), buffs, playContest(contenders, target, defense, host, config, bodies, buffs, new Random(_random.nextLong()))));
	}

	/**
	 * Sends the members the paper siege took, those still hunting, to the siege, and draws the owning living clan's free members to the castle. When
	 * attackers left hunting or the defenders changed while the siege was on paper, the waves are played again with the members who go (from where the
	 * clashes left the team); a replay must clear the registration bar ({@code RaidMinWinChance}, which a team with no tank never does) or the clan stays home.
	 * The clashes' deaths are paid only once the clan goes: every check that can keep it home comes first.
	 */
	private void send(Castle castle, Clan clan, Paper paper, Outcome outcome, long now, List<ColdBot> bots, ClanRules.Book book, ColdLife.Context life, RaidDirector.Host host, RaidDirector.Config config, Bodies bodies)
	{
		final Target target = paper.target();
		final Siege siege = castle.getSiege();
		final Town town = life.catalog().nearestShoppingTown(target.at());
		if (town == null)
		{
			return;
		}
		final Map<Long, ColdBot> byId = new HashMap<>();
		for (ColdBot bot : bots)
		{
			byId.put(bot.getId(), bot);
		}
		RaidPlanner.Siege played = outcome.team();
		final List<ColdBot> free = new ArrayList<>();
		final List<RaidPlanner.Member> going = new ArrayList<>();
		long leader = 0L;
		for (RaidPlanner.Member member : played.members())
		{
			final ColdBot bot = byId.get(member.id());
			if ((bot == null) || bot.isHotLock() || !ColdLife.isHunting(bot.getActivity()) || (bot.getEscapes() < 1L))
			{
				continue; // left hunting while the siege was on paper
			}
			free.add(bot);
			going.add(member);
			// A leader that bears a cursed weapon cannot engrave (ConditionPlayerCanTakeCastle: isCursedWeaponEquipped), so it does not count as fielded.
			if ((bot.getCharId() == clan.getLeaderId()) && !leaderCursed(castle, clan, now))
			{
				leader = bot.getId();
			}
		}
		if ((leader == 0L) && (_cursedUntil.getOrDefault(key(castle.getResidenceId(), clan.getId()), 0L) > now))
		{
			return; // its leader bears a cursed weapon (logged once by leaderCursed): not played again until the curse could end
		}
		final int startedAt = paper.siegeStart();
		if (leader == 0L)
		{
			LOGGER.info("LivingPopulation: clan " + clan.getName() + " cannot field its leader for the siege of " + castle.getName() + " now: it stays home from this siege.");
			_skipped.put(castle.getResidenceId(), startedAt); // nothing paid; not played again for this siege (a new paper would roll the clashes again)
			return;
		}
		final Defense defense = defense(castle, target, book, bots, life, host, config, bodies, paper.buffs());
		final List<Long> defenderIds = (defense == null) ? List.of() : defense.ids();
		final List<RaidPlanner.Boss> waves = waves(target, defense);
		if ((going.size() < played.members().size()) || !new HashSet<>(defenderIds).equals(new HashSet<>(paper.defenders())))
		{
			// The paper siege was played with members who are not all there now: played again with those who go.
			final List<List<RaidPlanner.Member>> teams = new ArrayList<>(List.of(going));
			if (defense != null)
			{
				teams.add(defense.members());
			}
			if (!settled(host, paper.buffs(), teams))
			{
				_papers.put(castle.getResidenceId(), paper); // on 4.0 the new parties' buffs are being measured: the same paper is used again on a later tick
				return;
			}
			final Side side = new Side(going, free, leader);
			played = RaidPlanner.fightWaves(waves, going, params(config), terms(side, target, waves.size(), host, bodies, config, outcome.terms().startSeconds(), outcome.terms().start(), paper.buffs()));
			if (played.winChance() < paper.bar())
			{
				LOGGER.info("LivingPopulation: clan " + clan.getName() + " stays home from " + castle.getName() + ": with the " + going.size() + " of the " + outcome.team().members().size() + " it was played with its win chance on paper is " + Math.round(played.winChance() * 100.0) + "%, under the bar.");
				_skipped.put(castle.getResidenceId(), startedAt); // nothing paid; not played again for this siege (a new paper would roll the clashes again)
				return;
			}
			LOGGER.info("LivingPopulation: clan " + clan.getName() + " goes to " + castle.getName() + " with " + going.size() + " of the " + outcome.team().members().size() + " it was played with: win chance on paper " + Math.round(played.winChance() * 100.0) + "% now.");
		}
		payClashes(castle, outcome.clashes(), now, bots, life, host);
		final long siegeLeft = siegeLeft(siege);
		final long endAt = ClanRules.siegeEndAt(now, siegeLeft, played.seconds(), ENGRAVE_MS);
		final Map<Long, long[]> exp = exp(free, played, target);
		final double defenderFall = defenderFall(clan.getId(), going, defense, played, waves.size(), target, config, paper.buffs());
		final List<ColdBot> members = new ArrayList<>();
		for (ColdBot bot : free)
		{
			hold(bot, target.at(), now, endAt, "Went to the siege of " + castle.getName() + " with " + free.size() + " of the clan " + clan.getName() + ". Win chance " + Math.round(played.winChance() * 100.0) + "%", life, host);
			members.add(bot);
		}
		// The owning living clan's free members hold the castle for the siege (they come home after).
		final List<ColdBot> defenders = new ArrayList<>();
		for (long id : defenderIds)
		{
			final ColdBot bot = byId.get(id);
			if (bot != null)
			{
				hold(bot, target.at(), now, endAt, "Went to defend " + castle.getName() + " against the clan " + clan.getName(), life, host);
				defenders.add(bot);
			}
		}
		final ClanRules.SiegeSave save = new ClanRules.SiegeSave(castle.getResidenceId(), clan.getId(), castle.getOwnerId(), endAt, town.name(), target.at().x(), target.at().y(), target.at().z(), castle.getName(), played.winChance(), played.ratio(), played.wipes(), played.deathChance(), played.buffSeconds(), played.killSeconds(), played.lostSeconds(), played.restSeconds(), botIds(members), botIds(defenders), exp, defenderFall, played.tankId());
		_assaults.put(castle.getResidenceId(), new Assault(save, members, defenders));
		_dirty = true;
		LOGGER.info("LivingPopulation: clan " + clan.getName() + " storms " + castle.getName() + " with " + members.size() + (defenders.isEmpty() ? "" : (" against " + defenders.size() + " defenders")) + " (win chance on paper " + Math.round(played.winChance() * 100.0) + "%).");
	}

	/**
	 * The defenders' fall chance when they hold the castle, by the rule a clash's winner falls by (user 2026-10-20: the losing side pays deaths; the winners
	 * those who fell): their team against the attackers as foes, each falls at 1 - the share of the fight their tank lasts over it. Only when the attackers
	 * reach them (they fall at the defenders' wave or take every wave on paper); 0 when no living clan defends.
	 */
	private static double defenderFall(int attackerId, List<RaidPlanner.Member> attackers, Defense defense, RaidPlanner.Siege played, int waveCount, Target target, RaidDirector.Config config, RaidPlanner.Buffs buffs)
	{
		if ((defense == null) || defense.members().isEmpty() || (played.wavesCleared() < (waveCount - 1)))
		{
			return 0.0;
		}
		final RaidPlanner.Params params = params(config);
		final RaidPlanner.Team held = RaidPlanner.fight(ClanRules.asFoes(attackerId, attackers, target.boss().pDef(), target.boss().mDef(), params, 1.0, buffs), defense.members(), params, buffs);
		return 1.0 - Math.min(1.0, held.ratio());
	}

	/** @return the bots by id */
	static Map<Long, ColdBot> byId(List<ColdBot> bots)
	{
		final Map<Long, ColdBot> out = new HashMap<>();
		for (ColdBot bot : bots)
		{
			out.put(bot.getId(), bot);
		}
		return out;
	}

	/**
	 * @return whether every team's party buffs are measured (on 4.0, the host's {@link RaidDirector.Host#settled}: a team not measured yet has its measuring
	 *         queued, as a raid's team); always on 2.0
	 */
	static boolean settled(RaidDirector.Host host, RaidPlanner.Buffs buffs, List<List<RaidPlanner.Member>> teams)
	{
		boolean done = true;
		for (List<RaidPlanner.Member> team : teams)
		{
			if (!team.isEmpty() && !host.settled(buffs, new RaidPlanner.Team(team, 0.0, 0.0, 0.0)))
			{
				done = false; // every team is asked, so all of their measurings are queued at once
			}
		}
		return done;
	}

	static List<Long> botIds(List<ColdBot> bots)
	{
		final List<Long> out = new ArrayList<>();
		for (ColdBot bot : bots)
		{
			out.add(bot.getId());
		}
		return out;
	}

	/** Moves a member to the castle, SIEGING until the siege ends for it. */
	static void hold(ColdBot bot, Point at, long now, long endAt, String why, ColdLife.Context life, RaidDirector.Host host)
	{
		synchronized (bot)
		{
			final List<DecisionLog.Event> joined = new ArrayList<>();
			if (ColdLife.mayRaidOnMain(bot, life) && bot.switchClass())
			{
				ColdLife.onMainForRaid(bot, now, life); // it sieges on its main class, as it was counted (side); back to its subclass after
				joined.add(new DecisionLog.Event(null, "Switches to its main class " + ClassPath.name(bot.getClassId()) + " for its clan's siege"));
			}
			ColdLife.prepareForRaid(bot, life, joined);
			ColdLife.moveTo(bot, at);
			bot.setZone(null);
			bot.setTown(null);
			bot.setActivity(ColdLife.SIEGING);
			bot.setLeg(TravelLeg.stay(at, now, Math.max(1L, endAt - now)));
			joined.add(new DecisionLog.Event(null, why));
			bot.getDecisions().addTick(now, joined);
			bot.setUpdatedAt(now);
			host.save(bot);
		}
	}

	/**
	 * Each attacker's share of the guards' experience, as a killer's in Attackable.calculateRewards: the guard's exp (and SP) x the server's rate for the
	 * member's level (Npc.getExpReward / getSpReward: DynamicExpRates.xml when it is on, else RATE_XP / RATE_SP), nothing for a guard
	 * x 5/6 a level the member is past 5 above it (calculateExpAndSp, ZoneCombat.levelShare), split among the parties as a raid boss's
	 * ({@link RaidDirector#expShares}). Gates and defending members give none.
	 * A loss gives none of it (ClanRules.expWaves), as a lost raid gives none of its boss's.
	 * @return per member {exp on a win, SP on a win, exp on a loss (0), SP on a loss (0)}
	 */
	static Map<Long, long[]> exp(List<ColdBot> members, RaidPlanner.Siege played, Target target)
	{
		final List<Long> order = botIds(members);
		final double[] shares = RaidDirector.expShares(order, played.members());
		final Map<Long, long[]> out = new LinkedHashMap<>();
		for (int i = 0; i < members.size(); i++)
		{
			final int level = members.get(i).getLevel();
			final double[] won = guardExp(target.guards(), ClanRules.expWaves(true, target.guards().size()), level);
			final double[] lost = guardExp(target.guards(), ClanRules.expWaves(false, target.guards().size()), level);
			out.put(order.get(i), new long[] { Math.round(won[0] * shares[i]), Math.round(won[1] * shares[i]), Math.round(lost[0] * shares[i]), Math.round(lost[1] * shares[i]) });
		}
		return out;
	}

	/** @return {exp, SP} of the first {@code waves} waves' guards for a killer of this level */
	private static double[] guardExp(List<List<double[]>> guards, int waves, int level)
	{
		final boolean dynamic = DynamicExpRateData.getInstance().isEnabled();
		final double expRate = dynamic ? DynamicExpRateData.getInstance().getDynamicExpRate(level) : RatesConfig.RATE_XP;
		final double spRate = dynamic ? DynamicExpRateData.getInstance().getDynamicSpRate(level) : RatesConfig.RATE_SP;
		double exp = 0.0;
		double sp = 0.0;
		for (int w = 0; w < waves; w++)
		{
			for (double[] guard : guards.get(w))
			{
				final double share = ZoneCombat.levelShare(level - guard[0]);
				exp += guard[1] * guard[3] * expRate * share;
				sp += guard[2] * guard[3] * spRate * share;
			}
		}
		return new double[] { exp, sp };
	}

	private void finish(Assault assault, long now, ColdLife.Context life, RaidDirector.Host host)
	{
		final ClanRules.SiegeSave save = assault.save();
		final Castle castle = CastleManager.getInstance().getCastleById(save.castleId());
		final Clan clan = ClanTable.getInstance().getClan(save.clanId());
		final Siege siege = (castle == null) ? null : castle.getSiege();
		final Point at = new Point(save.x(), save.y(), save.z());
		// A siege that ended meanwhile, a castle taken by someone else, or a real player who came in: the clan turns back with no fight.
		final boolean gone = (siege == null) || (clan == null) || !siege.isInProgress() || (castle.getOwnerId() != save.defenderId()) || realPlayerIn(siege);
		boolean won = !gone && (_random.nextDouble() < save.winChance());
		if (won)
		{
			final Artefact artefact = nearestArtefact(castle, at);
			if (artefact == null)
			{
				won = false;
			}
			else
			{
				castle.engrave(clan, artefact); // the server's own: owner and announcement; the siege ends when no other side is left (Siege.midVictory), else it goes on and others may take it back
				won = castle.getOwnerId() == clan.getId();
				if (won && (save.defenderId() > 0))
				{
					LivingClans.clanHit(save.defenderId(), clan.getId(), ClanGrudges.Hit.CASTLE_LOST); // Phase 6: the old owner remembers who took it
				}
			}
		}
		final double fightSeconds = gone ? 0.0 : save.buffSeconds() + (won ? save.killSeconds() : save.lostSeconds());
		final double deathChance = won ? save.deathChance() : (gone ? 0.0 : 1.0);
		final Town town = life.catalog().town(save.town());
		LOGGER.info("LivingPopulation: the siege of " + save.castleName() + " by " + ((clan == null) ? "a gone clan" : clan.getName()) + ": " + (gone ? "called off" : won ? "taken" : "failed") + ".");
		for (ColdBot bot : assault.members())
		{
			synchronized (bot)
			{
				try
				{
					final List<DecisionLog.Event> events = new ArrayList<>();
					if (fightSeconds > 0.0)
					{
						// The tank drinks (on 4.0 the only one, as the plan counted it); a save with no tank known: every tank seat, as 2.0 has it.
						final boolean tank = (save.tankId() != 0L) ? (bot.getId() == save.tankId()) : (ZoneCombat.seatOf(bot.getClassId()) == 0);
						host.supplies(bot, fightSeconds, tank, events);
					}
					for (int w = 0; !gone && (w < save.wipes()); w++)
					{
						ColdLife.wipedInRaid(bot, "the guards of " + save.castleName(), life, events); // a death in a siege zone costs its experience too (Player: insideSiegeZone)
					}
					final long[] exp = save.exp().get(bot.getId());
					if (!gone && (exp != null) && ((won ? exp[0] : exp[2]) > 0L))
					{
						host.experience(bot, won ? exp[0] : exp[2], won ? exp[1] : exp[3], events);
						events.add(new DecisionLog.Event(null, "Its share of the guards' experience: " + DecisionLog.num(won ? exp[0] : exp[2])));
					}
					events.add(new DecisionLog.Event(null, gone ? ("The siege of " + save.castleName() + " was over or taken by others. The clan turns back") : won ? ("The clan took " + save.castleName()) : ("The clan failed to take " + save.castleName())));
					goHome(bot, town, (town != null) && (_random.nextDouble() < deathChance), "the guards of " + save.castleName(), now, life, events);
					bot.getDecisions().addTick(now, events);
					bot.setUpdatedAt(now);
					host.save(bot);
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: ending the siege of " + save.castleName() + " for bot " + bot.getId() + " failed: " + e.getMessage(), e);
					release(List.of(bot), now, host);
				}
			}
		}
		// The defenders held at the castle come home; when it fell to the attackers each of them died holding it (user 2026-10-20: the losing side pays deaths),
		// and when it held each fell at the fall chance of their fight with the attackers (the clash winners' rule).
		final boolean fell = won && (save.defenderId() != 0);
		final boolean held = !won && !gone;
		for (ColdBot bot : assault.defenders())
		{
			synchronized (bot)
			{
				try
				{
					final List<DecisionLog.Event> events = new ArrayList<>();
					final boolean dies = fell || (held && (_random.nextDouble() < save.defenderFall()));
					events.add(new DecisionLog.Event(null, fell ? ("The clan lost " + save.castleName() + " to the clan " + clan.getName()) : held ? ("The clan held " + save.castleName() + " against the clan " + clan.getName()) : ("The siege of " + save.castleName() + " is over")));
					final String killer = held ? ("the clan " + clan.getName() + " storming " + save.castleName()) : ("the clan " + ((clan == null) ? "that took it" : clan.getName()) + " taking " + save.castleName());
					goHome(bot, town, dies && (town != null), killer, now, life, events);
					bot.getDecisions().addTick(now, events);
					bot.setUpdatedAt(now);
					host.save(bot);
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: ending the siege of " + save.castleName() + " for defender " + bot.getId() + " failed: " + e.getMessage(), e);
					release(List.of(bot), now, host);
				}
			}
		}
	}

	/** A member a siege's end failed for goes back to hunting where it stands, as a restart does with an unsaved siege (never left SIEGING). */
	static void release(List<ColdBot> bots, long now, RaidDirector.Host host)
	{
		for (ColdBot bot : bots)
		{
			synchronized (bot)
			{
				if (!ColdLife.SIEGING.equals(bot.getActivity()))
				{
					continue; // its end went through
				}
				bot.setLeg(null);
				bot.setActivity(ColdLife.HUNTING);
				bot.setUpdatedAt(now);
				try
				{
					host.save(bot);
				}
				catch (Exception e)
				{
					LOGGER.log(Level.WARNING, "LivingPopulation: could not save bot " + bot.getId() + " after a failed siege end: " + e.getMessage(), e);
				}
			}
		}
	}

	/** A member leaves the castle with its Scroll of Escape: dead (it recovers in town) or alive (it reads the scroll). */
	static void goHome(ColdBot bot, Town town, boolean dies, String killer, long now, ColdLife.Context life, List<DecisionLog.Event> events)
	{
		bot.setEscapes(Math.max(0L, bot.getEscapes() - 1L));
		final Point back = (town == null) ? ColdLife.point(bot) : town.arrival();
		if (town != null)
		{
			ColdLife.moveTo(bot, back);
			bot.setTown(town.name());
		}
		if (dies)
		{
			ColdLife.diedInRaid(bot, town, killer, now, life, events);
		}
		else
		{
			bot.setActivity(ColdLife.TO_TOWN);
			bot.setLeg(TravelLeg.stay(back, now, life.travel().escapeCastMs()));
		}
	}

	/**
	 * The clan's side for the siege: its members the raid rules let go (hunting, a Scroll of Escape, supplied, no class change due, not hot, not more than
	 * the raid's levels below the weakest defender), its leader among them, each with its M.Def.
	 * @return the side, or null when the leader cannot go
	 */
	static Side side(Clan clan, Target target, List<ColdBot> bots, ColdLife.Context life, RaidDirector.Host host, RaidDirector.Config config, Bodies bodies)
	{
		final List<RaidPlanner.Member> team = new ArrayList<>();
		final List<ColdBot> rows = new ArrayList<>();
		long leader = 0L;
		final List<ColdBot> switched = new ArrayList<>();
		try
		{
			for (ColdBot bot : bots)
			{
				if ((bot.getClanId() != clan.getId()) || bot.isHotLock())
				{
					continue;
				}
				// A member levelling its subclass counts on its main class: that is the class it plays for the siege (ColdLife.mainWanted, hold).
				if (ColdLife.mayRaidOnMain(bot, life) && bot.switchClass())
				{
					switched.add(bot);
				}
				if (ColdLife.classChangePending(bot, life) || !ColdLife.canSupplyForRaid(bot, life) || (bot.getLevel() < (target.minLevel() - config.levelsBelow())))
				{
					continue;
				}
				final RaidPlanner.Member member = host.member(bot, target.boss(), life);
				if (member != null)
				{
					team.add(member.withMDef(bodies.mDef(bot, life)).withMagicShare(bodies.magicShare(bot)));
					rows.add(bot);
					if (bot.getCharId() == clan.getLeaderId())
					{
						leader = bot.getId();
					}
				}
			}
		}
		finally
		{
			RaidDirector.settle(switched, null, 0L, life); // back to their subclass until the siege comes (hold)
		}
		return (leader != 0L) ? new Side(team, rows, leader) : null;
	}

	/** The planner's runs, with the fight cut where the siege leaves too little time to engrave. */
	static RaidPlanner.Params params(RaidDirector.Config config)
	{
		final RaidPlanner.Params p = config.planner();
		return new RaidPlanner.Params(1, Integer.MAX_VALUE, p.minWinChance(), p.hitScale(), p.burst(), p.buffCap(), p.healSeconds(), ((SiegeManager.getInstance().getSiegeLength() * 60_000L) - ENGRAVE_MS) / 1000.0, p.skillSeconds(), p.clanWeight());
	}

	/**
	 * The castle's waves as the averaged fight takes them, from its siege profile: a wave's strongest guard (by level) as the boss and each other kind
	 * as a minion group (as RaidDirector's bosses), a gate or door as a boss with its HP and no attack. The members' damage is worked out against the castle's
	 * strongest guard (RaidHost.member), so each wave's HP is made worth that guard's P.Def (physical damage goes as 1 / P.Def), and the members' magic share
	 * is worth the wave's M.Def against its P.Def ({@link RaidPlanner.Boss#magicFactor}). The guards' damage skills (the Court Sorcerers' DDMagic flames) are
	 * in the wave as a raid boss's are (LivingPopulationManager.skillStrikes), their magic against the members' M.Def: the lead guard's for the whole wave, a
	 * minion group's while it stands, its area skills on every member. The guards' heals (SiegeGuardAI factionNotifyAndSupport, {@link #heals}): the lead
	 * guard's heal its side the whole wave, a group's while it stands, on their MP.
	 * Every guard number (HP, P.Atk, P.Def, M.Def, M.Atk, attack speed) is the server's, off the guard's body with the npc stat mods ({@link #guardStats}), on
	 * cold sim 2.0 and 4.0 alike; the members' plans are made against the strongest guard's body (RaidHost.member: 2.0 reads the BossInfo's numbers, 4.0
	 * measures on ColdBody.guard), so the waves, the gates' scale and the clash conversions (asFoes) take the same P.Def and M.Def. Gates keep their Doors.xml
	 * values: doors have no stat mods (Formulas.getStdDoorCalculators) apart from the Seal of Strife's, which the server puts on castle gates
	 * (FuncGatesPDefMod/FuncGatesMDefMod) and this applies by {@link LivingPopulationManager#strifeHolder}.
	 * The guards' plain hits assume the server fix on fix/server-and-hot-bot-fixes (armed NPCs use the template attack range; before it,
	 * CreatureStat.getPhysicalAttackRange gave a guard holding a weapon a range of 0). ai/others/SiegeGuards.onSpawn roots every guard that is not SWORD or
	 * POLE (the BOW and BLUNT guards), and a rooted guard lands plain hits only on attackers within its attack range (SiegeGuardAI.attackPrepare: range =
	 * attack range + both collision radii; its + 50 on a moving target is left out, as the waves are fought standing where they are met), so a rooted
	 * guard's plain hits count only when the route up to where its wave is met
	 * passes within that range (siege_waves.tsv in_reach from tools/combat_sim/SiegeWaves.java; {@link ClanRules.SiegeWave#hitting}): a rooted archer reaches
	 * the route from afar, a rooted BLUNT guard only when the route passes next to it. Its skills likewise: SiegeGuardAI.attackPrepare casts a skill only at an
	 * attacker within its cast range (flat distance), and out of melee every cast cycle but in melee only on a 6 in 100 roll a think: a rooted guard out of
	 * melee casts once a cast cycle, max(reuse, cast time) on the guard's body ({@link #skillCycle}), as its heals, when that part of the route passes within
	 * the skill's cast range (skill_reach, {@link ClanRules.SiegeWave#castingOf}); a guard in melee (every guard that walks to its target, a rooted one within
	 * its hit range) casts at the in-melee chance ({@link #MELEE_CAST_SECONDS}; skill_melee, {@link ClanRules.SiegeWave#meleeCastingOf}).
	 * shortcut: the route stands for where the attackers fight; a member that strays off it toward a rooted guard is not hit by it; upgrade by a live check.
	 * @return null when the castle has no profile or a guard the server does not know
	 */
	private Target target(Castle castle, RaidDirector.Config config)
	{
		return target(_profiles.get(castle.getResidenceId()), castle.getName(), config);
	}

	/** The waves of a profile as the planner takes them (see {@link #target(Castle, RaidDirector.Config)}); a clan hall's room is a profile of its own (LivingHallSieges). */
	static Target target(ClanRules.SiegeProfile profile, String name, RaidDirector.Config config)
	{
		if ((profile == null) || profile.waves().isEmpty())
		{
			return null;
		}
		ClanRules.GuardStats strongest = null;
		int minLevel = Integer.MAX_VALUE;
		for (ClanRules.SiegeWave step : profile.waves())
		{
			for (int npcId : step.guards().keySet())
			{
				final ClanRules.GuardStats row = guardStats(npcId);
				if (row == null)
				{
					return null;
				}
				minLevel = Math.min(minLevel, row.level());
				strongest = ((strongest == null) || (row.level() > strongest.level())) ? row : strongest;
			}
		}
		if (strongest == null)
		{
			return null;
		}
		final double skillSeconds = config.planner().skillSeconds();
		final double guardPDef = Math.max(1.0, strongest.pDef());
		final double guardMDef = Math.max(1.0, strongest.mDef());
		// The Seal of Strife moves the gates' defence as FuncGatesPDefMod/FuncGatesMDefMod do for live gates: Dawn shores them up, Dusk wears them down.
		// The holder is the server's own owner, or in the no-schedule mode the winner of the bots' Strife contest (LivingPopulationManager.strifeHolder).
		final int strife = LivingPopulationManager.getInstance().strifeHolder();
		final double gatePMult = (strife == SevenSignsRules.CABAL_DAWN) ? FeatureConfig.ALT_SIEGE_DAWN_GATES_PDEF_MULT : ((strife == SevenSignsRules.CABAL_DUSK) ? FeatureConfig.ALT_SIEGE_DUSK_GATES_PDEF_MULT : 1.0);
		final double gateMMult = (strife == SevenSignsRules.CABAL_DAWN) ? FeatureConfig.ALT_SIEGE_DAWN_GATES_MDEF_MULT : ((strife == SevenSignsRules.CABAL_DUSK) ? FeatureConfig.ALT_SIEGE_DUSK_GATES_MDEF_MULT : 1.0);
		final List<RaidPlanner.Boss> waves = new ArrayList<>();
		final List<Double> walks = new ArrayList<>();
		final List<List<double[]>> guards = new ArrayList<>();
		for (ClanRules.SiegeWave step : profile.waves())
		{
			walks.add(step.walk());
			if (step.door() != 0)
			{
				final double doorPDef = step.doorPDef() * gatePMult;
				final double doorMDef = step.doorMDef() * gateMMult;
				final double pScale = Math.max(1.0, doorPDef) / guardPDef;
				final double mScale = Math.max(1.0, doorMDef) / guardMDef;
				waves.add(new RaidPlanner.Boss(step.door(), ClanRules.worthHp(step.doorHp(), doorPDef, guardPDef), 0.0, 0.1, List.of(), 0.0, pScale / mScale, 0.25));
				guards.add(List.of());
				continue;
			}
			ClanRules.GuardStats lead = null;
			final List<double[]> killed = new ArrayList<>();
			for (Map.Entry<Integer, Integer> e : step.guards().entrySet())
			{
				final ClanRules.GuardStats row = guardStats(e.getKey());
				final NpcTemplate template = NpcData.getInstance().getTemplate(e.getKey());
				lead = ((lead == null) || (row.level() > lead.level())) ? row : lead;
				killed.add(new double[] { row.level(), template.getExp(), template.getSP(), e.getValue() });
			}
			guards.add(killed);
			final List<RaidPlanner.Strike> strikes = new ArrayList<>();
			// The wave's HP in the strongest guard's P.Def terms and in its M.Def terms, and its raw HP: a heal is raw HP, made worth the wave's P.Def as its HP is.
			double workP = 0.0;
			double workM = 0.0;
			double rawHp = 0.0;
			for (Map.Entry<Integer, Integer> e : step.guards().entrySet())
			{
				final ClanRules.GuardStats row = guardStats(e.getKey());
				workP += e.getValue() * ClanRules.worthHp(row.hp(), row.pDef(), guardPDef);
				workM += e.getValue() * ClanRules.worthHp(row.hp(), row.mDef(), guardMDef);
				rawHp += e.getValue() * row.hp();
			}
			final double healWorth = (rawHp > 0.0) ? (workP / rawHp) : 1.0;
			double healRate = 0.0; // the wave's heal at full strength, and its MP terms weighted by it
			double healFull = 0.0;
			double healTail = 0.0;
			for (Map.Entry<Integer, Integer> e : step.guards().entrySet())
			{
				final ClanRules.GuardStats row = guardStats(e.getKey());
				final NpcTemplate template = NpcData.getInstance().getTemplate(e.getKey());
				final boolean isLead = e.getKey() == lead.id();
				final int count = e.getValue() - (isLead ? 1 : 0);
				// The lead guard takes one of its kind's places within reach first; the rest go to its group.
				final int hitting = Math.max(0, Math.min(count, step.hittingOf(e.getKey()) - ((isLead && leadHits(step, lead)) ? 1 : 0)));
				final int kind = e.getKey();
				// The lead guard takes one of its kind's places within each skill's reach first, as for the plain hits (an out-of-melee place before a melee one).
				final java.util.function.ToIntFunction<org.l2jmobius.gameserver.model.skill.Skill> casting = skill -> Math.max(0, Math.min(count, step.castingOf(kind, skill.getId()) - ((isLead && leadCastsOut(step, kind, skill)) ? 1 : 0)));
				final java.util.function.ToIntFunction<org.l2jmobius.gameserver.model.skill.Skill> meleeCasting = skill -> Math.max(0, Math.min(count, step.meleeCastingOf(kind, skill.getId()) - ((isLead && leadCastsInMelee(step, kind, skill)) ? 1 : 0)));
				final ClanRules.GuardHeal leadHeal = isLead ? heals(template, 1) : null;
				if (leadHeal != null)
				{
					strikes.add(new RaidPlanner.Strike(0.0, 0.0, false, 0.0, 0.0, leadHeal.healPerSecond() * healWorth)); // the lead guard heals its side the whole wave
					healRate += leadHeal.healPerSecond() * healWorth;
					healFull += leadHeal.healPerSecond() * healWorth * leadHeal.fullSeconds();
					healTail += leadHeal.healPerSecond() * healWorth * leadHeal.tail();
				}
				if (count > 0)
				{
					// The group's plain hits (only its guards within reach of the route) and its skills (all of them), a second, into one minion group: its skills
					// stop with it, its area skills on every member. With no plain hits the strike is one use a second of its whole power (only the product counts).
					final double plainHits = hitting * Math.max(0.1, row.atkSpeed() / 500.0);
					final double hits = (plainHits > 0.0) ? plainHits : 1.0;
					double physical = row.pAtk() * plainHits;
					double magic = 0.0;
					double areaPhysical = 0.0;
					double areaMagic = 0.0;
					final List<RaidPlanner.Strike> skills = new ArrayList<>(LivingPopulationManager.skillStrikes(template, row.pAtk(), row.mAtk(), skillSeconds, casting, true, skill -> skillCycle(kind, skill)));
					skills.addAll(LivingPopulationManager.skillStrikes(template, row.pAtk(), row.mAtk(), skillSeconds, meleeCasting, true, skill -> meleeCycle(kind, skill)));
					for (RaidPlanner.Strike skill : skills)
					{
						if (skill.area())
						{
							areaPhysical += skill.power() * skill.perSecond();
							areaMagic += skill.magicPower() * skill.perSecond();
						}
						else
						{
							physical += skill.power() * skill.perSecond();
							magic += skill.magicPower() * skill.perSecond();
						}
					}
					final ClanRules.GuardHeal heal = heals(template, count);
					final double groupHeal = (heal == null) ? 0.0 : (heal.healPerSecond() * healWorth);
					if (heal != null)
					{
						healRate += groupHeal;
						healFull += groupHeal * heal.fullSeconds();
						healTail += groupHeal * heal.tail();
					}
					strikes.add(new RaidPlanner.Strike(physical / hits, hits, false, count * ClanRules.worthHp(row.hp(), row.pDef(), guardPDef), 0.0, groupHeal, magic / hits, areaPhysical, areaMagic));
				}
			}
			final int leadId = lead.id();
			// The lead guard's skills, the whole wave: out of melee where one of its kind casts there, else in melee where one does.
			strikes.addAll(LivingPopulationManager.skillStrikes(NpcData.getInstance().getTemplate(leadId), lead.pAtk(), lead.mAtk(), skillSeconds, skill -> leadCastsOut(step, leadId, skill) ? 1 : 0, true, skill -> skillCycle(leadId, skill)));
			strikes.addAll(LivingPopulationManager.skillStrikes(NpcData.getInstance().getTemplate(leadId), lead.pAtk(), lead.mAtk(), skillSeconds, skill -> leadCastsInMelee(step, leadId, skill) ? 1 : 0, true, skill -> meleeCycle(leadId, skill)));
			final double fullSeconds = (healRate > 0.0) ? (healFull / healRate) : 0.0;
			waves.add(new RaidPlanner.Boss(lead.id(), ClanRules.worthHp(lead.hp(), lead.pDef(), guardPDef), leadHits(step, lead) ? lead.pAtk() : 0.0, Math.max(0.1, lead.atkSpeed() / 500.0), strikes, fullSeconds, (workM > 0.0) ? (workP / workM) : 1.0, (healRate > 0.0) ? (healTail / healRate) : 0.25));
		}
		final Point at = new Point(profile.x(), profile.y(), profile.z());
		// The members' plans are made against the strongest guard (RaidHost.member opens on the boss it is given), on its modded numbers.
		return new Target(at, waves, new RaidDirector.BossInfo(strongest.id(), name, strongest.level(), strongest.hp(), strongest.pDef(), strongest.mDef(), strongest.pAtk(), strongest.mAtk(), (int) Math.round(strongest.atkSpeed()), at, 0L, 0L, List.of(), 0.0, 0.0, List.of()), minLevel, walks, guards);
	}

	/** @return whether the wave's lead guard casts the skill out of melee: a guard of its kind does */
	private static boolean leadCastsOut(ClanRules.SiegeWave wave, int leadId, org.l2jmobius.gameserver.model.skill.Skill skill)
	{
		return wave.castingOf(leadId, skill.getId()) >= 1;
	}

	/** @return whether the wave's lead guard casts the skill in melee: none of its kind casts it out of melee and one does in melee */
	private static boolean leadCastsInMelee(ClanRules.SiegeWave wave, int leadId, org.l2jmobius.gameserver.model.skill.Skill skill)
	{
		return !leadCastsOut(wave, leadId, skill) && (wave.meleeCastingOf(leadId, skill.getId()) >= 1);
	}

	/**
	 * Seconds between a guard's casts in melee: SiegeGuardAI.attackPrepare tries a skill in melee only when Rnd.get(100) <= 5 (6 in 100) on a think, and
	 * the AI thinks once a second (changeIntention: ThreadPool.scheduleAtFixedRate(this, 1000, 1000)); every castle guard kind has one active skill, so the
	 * roll is that skill's.
	 * shortcut: the AI also thinks when a swing ends (Creature's READY_TO_ACT, scheduled timeAtk + reuse after each attack), which is not counted: a guard that
	 *            swings every 2 s rolls 1.5 times a second, not once; upgrade by adding its swings a second (atkSpeed / 500) to the thinks.
	 */
	static final double MELEE_CAST_SECONDS = 1.0 / (6.0 / 100.0);

	/** @return the seconds between two casts of the guard's skill in melee: its cast cycle ({@link #skillCycle}), at least the in-melee roll's ({@link #MELEE_CAST_SECONDS}) */
	private static double meleeCycle(int npcId, org.l2jmobius.gameserver.model.skill.Skill skill)
	{
		return Math.max(MELEE_CAST_SECONDS, skillCycle(npcId, skill));
	}

	/** @return whether the wave's lead guard lands plain hits: a guard of its kind is within reach of the route */
	private static boolean leadHits(ClanRules.SiegeWave wave, ClanRules.GuardStats lead)
	{
		return wave.hittingOf(lead.id()) >= 1;
	}

	/**
	 * Each castle guard kind's numbers and heal, read once off its body when the siege system starts ({@link #prebuild}: they come from the template and the
	 * stat mods only, the body carries no effects between uses), so the siege tick never takes ColdBody.class (nor waits on the raid measurer) to read them.
	 */
	private static final Map<Integer, ClanRules.GuardStats> GUARD_STATS = new java.util.concurrent.ConcurrentHashMap<>();
	private static final Map<Integer, HealRead> GUARD_HEALS = new java.util.concurrent.ConcurrentHashMap<>();
	/** Each guard kind's skills' cast cycles, seconds (npc id to skill id), read off its body by {@link #prebuild}. */
	private static final Map<Integer, Map<Integer, Double>> GUARD_CYCLES = new java.util.concurrent.ConcurrentHashMap<>();

	/**
	 * @return the seconds between two casts of the guard's skill: max(reuse, cast time) on its body ({@link ClanRules#castCycleSeconds}, as {@link #prebuild}
	 *         read it); a skill not read off a body: reuse plus hit time off the template (LivingPopulationManager.templateCycleSeconds)
	 */
	private static double skillCycle(int npcId, org.l2jmobius.gameserver.model.skill.Skill skill)
	{
		final Double cycle = GUARD_CYCLES.getOrDefault(npcId, Map.of()).get(skill.getId());
		return (cycle == null) ? LivingPopulationManager.templateCycleSeconds(skill) : cycle;
	}

	/** One guard's heal as read off its body: its heal and its MP a second, its max MP and its MP regen a second. */
	private record HealRead(double perSecond, double mpPerSecond, double maxMp, double mpRegenPerSecond)
	{
	}

	/**
	 * Reads every guard kind of the profiles off its body once, under ColdBody.class (the body is shared with the raid measurer, bossBody, which leaves it
	 * clean: ColdRotation, mob.stopAllEffects). A kind the server does not know (no template, not a Defender) is not stored: its castle is left alone.
	 */
	static void prebuild(Map<Integer, ClanRules.SiegeProfile> profiles)
	{
		prebuild(profiles, false);
	}

	/** @param monsters whether a kind that is no Defender is read off a plain Monster body (a clan hall's room) */
	static void prebuild(Map<Integer, ClanRules.SiegeProfile> profiles, boolean monsters)
	{
		final java.util.Set<Integer> ids = new java.util.TreeSet<>();
		for (ClanRules.SiegeProfile profile : profiles.values())
		{
			for (ClanRules.SiegeWave wave : profile.waves())
			{
				ids.addAll(wave.guards().keySet());
			}
		}
		synchronized (ColdBody.class)
		{
			for (int npcId : ids)
			{
				final NpcTemplate template = NpcData.getInstance().getTemplate(npcId);
				org.l2jmobius.gameserver.model.actor.instance.Monster body = (template == null) ? null : ColdBody.guard(npcId);
				if ((body == null) && (template != null) && monsters)
				{
					body = ColdBody.monster(npcId); // only a clan hall's room (LivingHallSieges): its boss and guards are plain Monsters; castles keep their Defender-only rule
				}
				if (body == null)
				{
					LOGGER.warning("LivingSieges: castle guard " + npcId + " has no Defender body; its castle is left alone.");
					continue;
				}
				GUARD_STATS.put(npcId, new ClanRules.GuardStats(npcId, template.getLevel(), body.getMaxHp(), body.getPAtk(null), body.getPDef(null), body.getMDef(null, null), body.getMAtk(null, null), body.getPAtkSpd()));
				final Map<Integer, Double> cycles = new HashMap<>();
				for (org.l2jmobius.gameserver.model.skill.Skill skill : template.getSkills().values())
				{
					if (!skill.isPassive())
					{
						cycles.put(skill.getId(), ClanRules.castCycleSeconds(reuseMs(body, skill), castMs(body, skill)));
					}
				}
				GUARD_CYCLES.put(npcId, Map.copyOf(cycles));
				final HealRead heal = readHeal(template, body);
				if (heal != null)
				{
					GUARD_HEALS.put(npcId, heal);
				}
			}
		}
	}

	/**
	 * @return the guard's numbers as the server has them ({@link ClanRules.GuardStats}), off its ColdBody.guard body (a Monster on its Defender template: the
	 *         same npc calculators, Formulas.getStdNPCCalculators), as {@link #prebuild} read them; null for a kind not read (unknown, or not a Defender)
	 */
	static ClanRules.GuardStats guardStats(int npcId)
	{
		return GUARD_STATS.get(npcId);
	}

	/**
	 * The heal of {@code count} guards of a kind, as SiegeGuardAI casts it (factionNotifyAndSupport: the guard's heal skills, CreatureAI.SelfAnalysis.healSkills =
	 * its non-passive skills with a HEAL effect) and the Heal effect works it out for an npc with no spiritshots (Heal.java: the power + sqrt(2 x M.Atk)), each
	 * skill once a cast cycle ({@link ClanRules#castCycleSeconds}: the longer of its reuse and its cast time, both as Creature.beginCast works them out on the
	 * guard's body), on the guard's real stats (its body: max MP, M.Atk, Formulas.calcMpRegen over the 3 s regen period).
	 * shortcut: the heal counts from the wave's first hit, where the server waits for a clanmate below 60% HP (and a healer above half its own HP); the heal
	 *            cannot outpace what the wave has lost (Heal caps at the HP lacking), so one stronger than the team's damage only means the wave never falls.
	 * @return the heal, or null when the kind has no heal skill (or no body)
	 */
	private static ClanRules.GuardHeal heals(NpcTemplate row, int count)
	{
		final HealRead read = GUARD_HEALS.get(row.getId());
		return (read == null) ? null : ClanRules.guardHeal(count, read.perSecond(), read.mpPerSecond(), read.maxMp(), read.mpRegenPerSecond());
	}

	/** @return one guard's heal off its body, as {@link #heals} counts it, or null when it has no heal skill. Hold ColdBody.class. */
	private static HealRead readHeal(NpcTemplate row, org.l2jmobius.gameserver.model.actor.instance.Monster body)
	{
		double perSecond = 0.0;
		double mpPerSecond = 0.0;
		for (org.l2jmobius.gameserver.model.skill.Skill skill : row.getSkills().values())
		{
			if (skill.isPassive() || !skill.hasEffectType(org.l2jmobius.gameserver.model.effects.EffectType.HEAL))
			{
				continue;
			}
			final double power = LivingPopulationManager.healPower(skill);
			if (power <= 0.0)
			{
				continue; // shortcut: only a Heal effect's power is read; a HealPercent heal (no castle guard has one: 4027 Gludio Heal, 4115 Aden Heal are Heal) is not counted
			}
			final double perCast = power + (skill.isStatic() ? 0.0 : Math.sqrt(2.0 * body.getMAtk(body, null)));
			final double interval = ClanRules.castCycleSeconds(reuseMs(body, skill), castMs(body, skill));
			perSecond += perCast / interval;
			mpPerSecond += (skill.getMpConsume() + skill.getMpInitialConsume()) / interval;
		}
		if (perSecond <= 0.0)
		{
			return null;
		}
		return new HealRead(perSecond, mpPerSecond, body.getMaxMp(), org.l2jmobius.gameserver.model.stats.Formulas.calcMpRegen(body) / ColdLoop.REGEN_TICK_S);
	}

	/** @return the skill's reuse on this npc as Creature.beginCast works it out (static reuse as is; else x the reuse stat and 333 / cast or attack speed) */
	private static double reuseMs(org.l2jmobius.gameserver.model.actor.Creature body, org.l2jmobius.gameserver.model.skill.Skill skill)
	{
		if (skill.isStaticReuse() || skill.isStatic())
		{
			return skill.getReuseDelay();
		}
		if (skill.isMagic())
		{
			return skill.getReuseDelay() * body.getStat().calcStat(org.l2jmobius.gameserver.model.stats.Stat.MAGIC_REUSE_RATE, 1, null, null) * (333.0 / body.getMAtkSpd());
		}
		final org.l2jmobius.gameserver.model.stats.Stat stat = skill.isPhysical() ? org.l2jmobius.gameserver.model.stats.Stat.P_REUSE : org.l2jmobius.gameserver.model.stats.Stat.DANCE_REUSE;
		return skill.getReuseDelay() * body.getStat().calcStat(stat, 1, null, null) * (333.0 / body.getPAtkSpd());
	}

	/** @return the skill's cast time on this npc as Creature.beginCast works it out (hit + cool time, Formulas.calcAtkSpd unless static) */
	private static double castMs(org.l2jmobius.gameserver.model.actor.Creature body, org.l2jmobius.gameserver.model.skill.Skill skill)
	{
		final int time = skill.getHitTime() + skill.getCoolTime();
		return skill.isStatic() ? time : org.l2jmobius.gameserver.model.stats.Formulas.calcAtkSpd(body, skill, time);
	}

	private static Artefact nearestArtefact(Castle castle, Point at)
	{
		Artefact best = null;
		double nearest = Double.MAX_VALUE;
		for (Artefact artefact : castle.getArtefacts())
		{
			final double d = Math.hypot(artefact.getX() - at.x(), artefact.getY() - at.y());
			if (d < nearest)
			{
				best = artefact;
				nearest = d;
			}
		}
		return best;
	}

	/** @return whether a real player (one with a client, not a buddy bot) is in the castle's siege zone */
	static boolean realPlayerIn(Siege siege)
	{
		for (Player player : siege.getPlayersInZone())
		{
			if ((player != null) && (player.getClient() != null) && !player.isBuddyBot() && !player.isBotIgnored())
			{
				return true;
			}
		}
		return false;
	}
}
