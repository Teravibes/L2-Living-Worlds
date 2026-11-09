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
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Town;

/**
 * Cold bot parties in the Festival of Darkness, on paper. While the server's festival is open for signing up (the same check the stock
 * manager and guide make, {@link Host#open}), a party of living bots that {@link FestivalRules#entry} lets in pays the real fee from its members' stones (taken
 * first, under the bots' locks, and added to the server's accumulated bonus as a player's fee is), is {@link ColdLife#FESTIVAL} for the festival's length
 * and then hands its Blood Offerings in through the server's own ranking ({@link Host#submit}, what the witch calls), so it competes with the players' parties
 * by score. It holds no slot of the server's festival: a player's party registers and plays as the stock rules say.
 * <p>
 * Cold from start to end, as raid and siege parties are: a party with a member hot (or in a player's party) is not taken, and a member in the festival stays cold
 * ({@link ColdLife#staysCold}). The festival's period-end bonus is the server's own, claimed at the priest ({@link ColdLife.FestivalDesk}).
 * shortcut: runs are not saved (a restart sends the party back to hunting; the stones it paid are gone, the server's pool keeps the credit), upgrade by saving them like the sieges.
 */
public final class FestivalDirector
{
	/** The server's festival as the director needs it. */
	public interface Host
	{
		/** @return whether a party may sign up now: the stock guide's and manager's checks (no validation period, no festival under way, the period not due before a cycle ends) */
		boolean open();

		/** @return whether the festival is running (the witch registers no score then) */
		boolean running();

		/** @return whether scores can still be registered at all (not the seal validation period) */
		boolean scoring();

		/** @return the least members a party needs ({@code AltFestivalMinPlayer}) */
		int minSize();

		/** @return the festival's length, the first spawn and the second spawn, in ms ({@code AltFestivalLength, AltFestivalFirstSpawn, AltFestivalSecondSpawn}) */
		long[] timing();

		/** @return the monsters of the first and second spawn of that arena */
		int[] spawns(int oracle, int bracket);

		/** @return the ms until the server's period changes (a festival that cannot end before it is not started) */
		long msToPeriodChange();

		/** @return whether the bot is a cold bot nobody holds (no live body, no player's party) */
		boolean cold(ColdBot bot);

		/** Puts the fee in the server's accumulated bonus, as the guide does when a player pays it. */
		void paid(int bracket, int stone, long count);

		/** @return whether the score is the highest of its side so far (the witch's registration) */
		boolean submit(int oracle, int bracket, long score, List<String> names);

		/** @return each member's Ancient Adena from the bracket's pool for a score just registered (taken out of the pool, saved), 0 when none */
		long payout(int oracle, int bracket, long score, int members);

		/** Writes a bot's row now. */
		void save(ColdBot bot);
	}

	private record Run(int oracle, int bracket, List<ColdBot> members, long endWall, long offerings, String town)
	{
	}

	private final List<Run> _runs = new ArrayList<>();
	private volatile boolean _enabled;

	public FestivalDirector(boolean enabled)
	{
		_enabled = enabled;
	}

	/** @param enabled {@code BotFestival} */
	public void setEnabled(boolean enabled)
	{
		_enabled = enabled;
	}

	/**
	 * Sends bots a restart found in a festival back to hunting: runs are not saved.
	 * @param bots all bots
	 */
	public synchronized void recover(List<ColdBot> bots)
	{
		for (ColdBot bot : bots)
		{
			if (ColdLife.FESTIVAL.equals(bot.getActivity()) && !busy(bot.getId()))
			{
				bot.setLeg(null);
				bot.setActivity(ColdLife.HUNTING);
			}
		}
	}

	private boolean busy(long id)
	{
		for (Run run : _runs)
		{
			for (ColdBot member : run.members())
			{
				if (member.getId() == id)
				{
					return true;
				}
			}
		}
		return false;
	}

	/**
	 * One step: ends the festivals whose time is up, then (while the server's festival is open) enters the parties that may.
	 * @param now the living clock
	 * @param wall the wall clock (the server's festival runs on it)
	 * @param bots all bots
	 * @param parties the real parties of living bots by id
	 * @param life the shared context
	 * @param host the server
	 */
	public synchronized void tick(long now, long wall, List<ColdBot> bots, Map<Long, List<ColdBot>> parties, ColdLife.Context life, Host host)
	{
		for (Run run : new ArrayList<>(_runs))
		{
			if ((wall >= run.endWall()) && !host.running())
			{
				_runs.remove(run);
				finish(run, now, life, host);
			}
		}
		if (!_enabled || (life == null) || !host.open() || (ColdLife.signsState() == null))
		{
			return;
		}
		final long[] timing = host.timing();
		final Set<Long> taken = new HashSet<>();
		for (Run run : _runs)
		{
			for (ColdBot member : run.members())
			{
				taken.add(member.getId());
			}
		}
		final List<Long> ids = new ArrayList<>(parties.keySet());
		ids.sort(Comparator.naturalOrder());
		for (Long id : ids)
		{
			final List<ColdBot> party = parties.get(id);
			if ((host.msToPeriodChange() <= timing[0]) || !free(party, taken, host))
			{
				continue;
			}
			start(party, now, wall, life, host, timing);
		}
	}

	private static boolean free(List<ColdBot> party, Set<Long> taken, Host host)
	{
		for (ColdBot bot : party)
		{
			if (taken.contains(bot.getId()) || !host.cold(bot) || !ColdLife.isHunting(bot.getActivity()) || (bot.getId() < 0) || (bot.getSoloKillRate() < 0.0) || !ColdLife.isMember(bot, ColdLife.signsState()))
			{
				return false; // a real player's character on autopilot is never taken into a party (negative id); a member not rated yet waits
			}
		}
		return true;
	}

	private static List<FestivalRules.Member> membersOf(List<ColdBot> party)
	{
		final List<FestivalRules.Member> members = new ArrayList<>();
		for (ColdBot bot : party)
		{
			final Map<Integer, Long> held = bot.getItems().held();
			members.add(new FestivalRules.Member(bot.getId(), bot.getLevel(), bot.getSignsCabal(), new long[] { held.getOrDefault(SevenSignsRules.STONE_BLUE, 0L), held.getOrDefault(SevenSignsRules.STONE_GREEN, 0L), held.getOrDefault(SevenSignsRules.STONE_RED, 0L) }));
		}
		return members;
	}

	private void start(List<ColdBot> party, long now, long wall, ColdLife.Context life, Host host, long[] timing)
	{
		final FestivalRules.Entry entry = FestivalRules.entry(membersOf(party), host.minSize());
		if (entry == null)
		{
			return;
		}
		for (Run run : _runs)
		{
			if ((run.oracle() == entry.oracle()) && (run.bracket() == entry.bracket()))
			{
				return; // one paper party an arena at a time
			}
		}
		final Town town = life.catalog().nearestShoppingTown(ColdLife.point(party.get(0)));
		if (town == null)
		{
			return;
		}
		double sum = 0.0;
		double levels = 0.0;
		for (ColdBot bot : party)
		{
			sum += bot.getSoloKillRate();
			levels += bot.getLevel();
		}
		final int[] spawns = host.spawns(entry.oracle(), entry.bracket());
		final long offerings = FestivalRules.offerings(BotParties.killsPerMinute(new double[] { sum }), levels / party.size(), entry.bracket(), spawns[0], spawns[1], timing[0], timing[1], timing[2]);
		// The fee first, from every member under its lock (taken in id order, so two directors never wait on each other): all of it or nothing.
		final List<ColdBot> locked = new ArrayList<>(party);
		locked.sort(Comparator.comparingLong(ColdBot::getId));
		if (!payUnderLocks(locked, 0, party, entry))
		{
			return;
		}
		host.paid(entry.bracket(), entry.stone(), entry.count());
		final Point at = town.arrival();
		final long ms = Math.max(1L, timing[0] * Math.max(1, LivingClock.speed())); // the bots' legs run on the living clock
		final List<ColdBot> members = new ArrayList<>(party);
		_runs.add(new Run(entry.oracle(), entry.bracket(), members, wall + timing[0], offerings, town.name()));
		final String side = (entry.oracle() == SevenSignsRules.CABAL_DAWN) ? "Dawn" : "Dusk";
		for (int i = 0; i < party.size(); i++)
		{
			final ColdBot bot = party.get(i);
			synchronized (bot)
			{
				ColdLife.moveTo(bot, at);
				bot.setZone(null);
				bot.setTown(town.name());
				bot.setActivity(ColdLife.FESTIVAL);
				bot.setLeg(TravelLeg.stay(at, now, ms));
				bot.setParty(0L, 0L);
				bot.getDecisions().addTick(now, List.of(new DecisionLog.Event(null, "Entered the " + side + " Festival of Darkness (bracket " + (entry.bracket() + 1) + ") with a party of " + party.size() + ", paying " + DecisionLog.num(entry.pay()[i]) + " of the fee's " + DecisionLog.num(entry.count()) + " seal stones")));
				bot.setUpdatedAt(now);
			}
			host.save(bot);
		}
	}

	/** Takes each member's share of the fee, holding every member's lock (recursively, in id order); false (nothing taken) when a member no longer holds its share. */
	private static boolean payUnderLocks(List<ColdBot> locked, int at, List<ColdBot> party, FestivalRules.Entry entry)
	{
		if (at < locked.size())
		{
			synchronized (locked.get(at))
			{
				return payUnderLocks(locked, at + 1, party, entry);
			}
		}
		for (int i = 0; i < party.size(); i++)
		{
			if (party.get(i).getItems().held().getOrDefault(entry.stone(), 0L) < entry.pay()[i]
				|| !ColdLife.isHunting(party.get(i).getActivity()) || party.get(i).isHotLock()) // a member that went live since the check is not taken
			{
				return false;
			}
		}
		for (int i = 0; i < party.size(); i++)
		{
			if (entry.pay()[i] > 0)
			{
				party.get(i).getItems().remove(entry.stone(), entry.pay()[i]);
			}
			party.get(i).setActivity(ColdLife.FESTIVAL); // under the lock: nothing takes it between the fee and the move
		}
		return true;
	}

	private void finish(Run run, long now, ColdLife.Context life, Host host)
	{
		final long score = FestivalRules.score(run.offerings());
		boolean best = false;
		if (host.scoring() && (score > 0))
		{
			final List<String> names = new ArrayList<>();
			for (ColdBot bot : run.members())
			{
				names.add(bot.getName());
			}
			try
			{
				best = host.submit(run.oracle(), run.bracket(), score, names);
			}
			catch (RuntimeException e)
			{
				java.util.logging.Logger.getLogger(FestivalDirector.class.getName()).log(java.util.logging.Level.WARNING, "FestivalDirector: could not register a festival score: " + e.getMessage(), e); // the party still goes home
			}
		}
		long each = 0;
		if (host.scoring() && (score > 0))
		{
			try
			{
				each = host.payout(run.oracle(), run.bracket(), score, run.members().size());
			}
			catch (RuntimeException e)
			{
				java.util.logging.Logger.getLogger(FestivalDirector.class.getName()).log(java.util.logging.Level.WARNING, "FestivalDirector: could not pay a festival party: " + e.getMessage(), e);
			}
		}
		final Town town = life.catalog().town(run.town());
		for (ColdBot bot : run.members())
		{
			synchronized (bot)
			{
				if (each > 0)
				{
					bot.getItems().takeIn(SevenSignsRules.ANCIENT_ADENA, each); // its row, saved below; the pool gave it up under the festival lock
					bot.getDecisions().addTick(now, List.of(new DecisionLog.Event(null, "Paid " + DecisionLog.num(each) + " Ancient Adena from the festival's bonus pool")));
				}
				final String result = !host.scoring() ? "The seal validation period began first: no score could be registered" : ("Festival over: " + DecisionLog.num(run.offerings()) + " Blood Offerings, a score of " + DecisionLog.num(score) + (best ? ", the best of its side so far" : ""));
				bot.getDecisions().addTick(now, List.of(new DecisionLog.Event(null, result)));
				if (town != null)
				{
					bot.setActivity(ColdLife.TO_TOWN);
					bot.setLeg(TravelLeg.stay(town.arrival(), now, life.travel().escapeCastMs()));
				}
				else
				{
					bot.setLeg(null);
					bot.setActivity(ColdLife.HUNTING);
				}
				bot.setUpdatedAt(now);
			}
			host.save(bot);
		}
	}
}
