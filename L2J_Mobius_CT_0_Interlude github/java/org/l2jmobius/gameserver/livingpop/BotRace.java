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

import java.util.List;
import java.util.Random;
import java.util.Set;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;

/**
 * The same gamblers as {@link BotLottery} (the same streak, the same slice of spare adena) also bet on the Monster Race, by the
 * server's own rules: a ticket for the race now run, one lane of 8 and one of the Race Manager's 8 stakes, bought while the
 * server takes bets, and paid after the race by the result the server recorded for it ({@code MonsterRaceManager.getHistory}).
 * The track is outside every town: a gambler takes the town gatekeeper's free ride to it (the stock TeleportToRaceTrack), walks to
 * the Race Manager, transacts there, and rides back to the town it left. The server side is behind {@link Desk}. The money is the
 * bot's own adena; only a payout comes from the server, as for a player. One ticket at a time, held in the bot's row until paid. Pure rules.
 */
public final class BotRace
{
	/** The server's race, as the Race Manager sees it. */
	public interface Desk
	{
		/**
		 * Gives the bot a real Monster Race Ticket (on its live character when hot, as a stored row of its own character when cold)
		 * and puts its stake on the lane, the way the Race Manager sells it.
		 * @param race the race the bot saw running; refused (0) when it is no longer the one taking bets
		 * @param lane 1 to 8
		 * @param priceIndex 1 to 8, an index into {@link #prices}
		 * @return the ticket item's object id, or 0 when it could not be made (the bot then pays nothing)
		 */
		int issue(ColdBot bot, int race, int lane, int priceIndex);

		/** @return whether the bot still holds that ticket item */
		boolean holds(ColdBot bot, int objectId);

		/** @return whether the bot is being spawned or cooled: its items are not touched then */
		boolean busy(ColdBot bot);

		/** Deletes the bot's ticket item (paid, stale or lost track of), live or stored. @return false when it could not be deleted (the caller keeps the ticket and tries again) */
		boolean remove(ColdBot bot, int objectId);

		/** @return whether the server takes bets now (races on, and the betting window open) */
		boolean betting();

		/** @return the number of the race now run (a ticket of an earlier race is over) */
		int race();

		/** @return the stakes the Race Manager sells, in adena, in its order */
		long[] prices();

		/**
		 * @return what the ticket pays by the result on record for its race, or -1 when none is recorded for it (the caller drops the ticket)
		 */
		long payout(int race, int lane, int priceIndex);
	}

	/** The towns whose gatekeeper sends to the track (TeleportToRaceTrack); the ride is free. */
	public static final Set<String> TOWNS = Set.of("Aden", "Dion", "Giran", "Gludin Village", "Gludio", "Goddard", "Heine", "Hunters Village", "Oren", "Rune", "Schuttgart");
	/** Where the track's gatekeeper ride lands (TeleportToRaceTrack.RACE_TRACK_TELEPORT). */
	public static final Point ARRIVAL = new Point(12661, 181687, -3540);
	/** The Race Manager next to it (MonsterRaceTrackNPCs.xml). */
	public static final Point MANAGER = new Point(12962, 181603, -3560);
	/** A ticket not paid in this long is dropped (MANUAL: about two weeks of sim time, as the lottery's). */
	public static final long KEEP_MS = BotLottery.KEEP_MS;
	/** After a trip that paid and bought nothing (a delete that failed, bets closed on arrival) it does not ride again for this long (MANUAL: 30 sim minutes). */
	public static final long COOLDOWN_MS = 30L * 60_000L;

	private BotRace()
	{
	}

	/**
	 * @param prices the stakes, in adena
	 * @param spare the bot's adena above its operating reserve
	 * @param random the dice
	 * @return the 1-based index of a stake picked among those within {@link BotLottery#SPEND_PERCENT} of its spare adena, or 0 when none is
	 */
	public static int stake(long[] prices, long spare, Random random)
	{
		int fits = 0;
		for (long price : prices)
		{
			fits += BotLottery.affordable(price, spare) ? 1 : 0;
		}
		if (fits == 0)
		{
			return 0;
		}
		int pick = random.nextInt(fits);
		for (int i = 0; i < prices.length; i++)
		{
			if (BotLottery.affordable(prices[i], spare) && (pick-- == 0))
			{
				return i + 1;
			}
		}
		return 0;
	}

	/** @return one of the 8 lanes, 1 to 8 (the odds are not known while bets are taken, so any lane) */
	public static int lane(Random random)
	{
		return 1 + random.nextInt(8);
	}

	/**
	 * @param ticketRace the race of a ticket
	 * @param currentRace the race now run
	 * @return whether the ticket's race is over, so its recorded result can pay it (the server counts a race over once its result is stored)
	 */
	public static boolean claimable(int ticketRace, int currentRace)
	{
		return (ticketRace > 0) && (ticketRace < currentRace);
	}

	/** module.ini BotRace: off, no gambler rides to the track (a ticket it holds waits, unpaid, until it is back on). */
	private static volatile boolean _enabled = true;

	/** @param on module.ini BotRace */
	public static void setEnabled(boolean on)
	{
		_enabled = on;
	}

	/**
	 * At a town visit: drops a ticket that is stale, from a reset race table or gone from the bot (item deleted, nothing paid), then says
	 * whether the bot should ride to the track: it has a ticket whose race is over, or it has none, the server takes bets, it rolled
	 * {@link BotLottery#VISIT_PERCENT} and a stake fits its spare adena.
	 * @param bot the bot
	 * @param town the town it is in
	 * @param spare its adena above its reserve
	 * @param now the time
	 * @param random the dice
	 * @param events where the decision is told
	 * @return whether to ride to the track now
	 */
	public static boolean wantsTrip(ColdBot bot, String town, long spare, long now, Random random, List<DecisionLog.Event> events)
	{
		final Desk desk = _desk;
		if (!_enabled || (desk == null) || !BotLottery.isGambler(bot.getId()) || desk.busy(bot))
		{
			return false;
		}
		final long[] held = parse(bot.getRaceTicket());
		if (held != null)
		{
			final int objectId = (int) held[4];
			// shortcut: an old ticket is dropped unpaid only when the server no longer has its result (history reset); one it can still pay is paid, however old. No limit on how long a result is kept
			if ((held[0] > desk.race()) || (((now - held[3]) > KEEP_MS) && (desk.payout((int) held[0], (int) held[1], (int) held[2]) < 0L)) || !desk.holds(bot, objectId))
			{
				if (desk.remove(bot, objectId)) // a failed delete keeps the ticket, tried again next visit
				{
					bot.setRaceTicket(null);
					events.add(new DecisionLog.Event(null, "Lost its race ticket for race " + held[0] + " (reset, too old or gone from its bag)"));
				}
				return false;
			}
		}
		if ((town == null) || !TOWNS.contains(town))
		{
			return false;
		}
		if (!bot.isRaceTripDone() && (bot.getRaceTripAt() > 0L) && ((now - bot.getRaceTripAt()) < COOLDOWN_MS))
		{
			return false; // its last trip did nothing: not again at once
		}
		final boolean go = (held != null) ? claimable((int) held[0], desk.race()) : (desk.betting() && (random.nextInt(100) < BotLottery.VISIT_PERCENT) && (stake(desk.prices(), spare, random) > 0)); // a race still running: one ticket at a time
		if (go)
		{
			bot.setRaceTrip(now, false); // done once the trip claims or bets
		}
		return go;
	}

	/**
	 * At the Race Manager: a ticket whose race is over is paid by the server's recorded result (the item deleted first; one that
	 * has no result on record is dropped unpaid), then, if the server takes bets and none is held, a new one is bought: a bot that
	 * came to bet buys at once, one that came to claim rolls {@link BotLottery#VISIT_PERCENT} again.
	 * @param bot the bot
	 * @param town the town it will ride back to (for the ledger)
	 * @param spare its adena above its reserve
	 * @param now the time
	 * @param random the dice
	 * @param events where the decision is told
	 */
	public static void atManager(ColdBot bot, String town, long spare, long now, Random random, List<DecisionLog.Event> events)
	{
		final Desk desk = _desk;
		if ((desk == null) || !BotLottery.isGambler(bot.getId()) || desk.busy(bot))
		{
			return;
		}
		final long[] held = parse(bot.getRaceTicket());
		boolean claimed = false;
		if (held != null)
		{
			if (!claimable((int) held[0], desk.race()) || !desk.holds(bot, (int) held[4]))
			{
				return; // not over, or gone: the next town visit sorts it out
			}
			final long prize = desk.payout((int) held[0], (int) held[1], (int) held[2]);
			if (!desk.remove(bot, (int) held[4]))
			{
				return; // not deleted, so not paid: claimed again next time
			}
			bot.setRaceTicket(null);
			bot.setRaceTrip(bot.getRaceTripAt(), true);
			claimed = true;
			if (prize < 0L)
			{
				events.add(new DecisionLog.Event(null, "Its race ticket for race " + held[0] + " has no result on record and was dropped"));
			}
			else
			{
				if (prize > 0L)
				{
					bot.setAdena(bot.getAdena() + prize);
					EconomyLedger.get().money(EconomyLedger.Flow.RACE_PAYOUTS, bot, town, prize);
				}
				events.add(new DecisionLog.Event(null, "Showed its race ticket for race " + held[0] + " (lane " + held[1] + ") at the Race Manager: " + ((prize > 0L) ? ("paid " + DecisionLog.num(prize) + " adena") : "nothing")));
			}
		}
		if (!desk.betting() || (claimed && (random.nextInt(100) >= BotLottery.VISIT_PERCENT)))
		{
			return;
		}
		final long[] prices = desk.prices();
		final int index = stake(prices, spare, random);
		if ((index <= 0) || (bot.getAdena() < prices[index - 1]))
		{
			return;
		}
		final int race = desk.race();
		final int lane = lane(random);
		final int objectId = desk.issue(bot, race, lane, index); // the item first: a bot that cannot hold one pays nothing
		if (objectId <= 0)
		{
			return;
		}
		bot.setAdena(bot.getAdena() - prices[index - 1]);
		EconomyLedger.get().money(EconomyLedger.Flow.RACE_BETS, bot, town, prices[index - 1]);
		bot.setRaceTrip(bot.getRaceTripAt(), true);
		bot.setRaceTicket(race + ":" + lane + ":" + index + ":" + now + ":" + objectId);
		events.add(new DecisionLog.Event(null, "Bet " + DecisionLog.num(prices[index - 1]) + " adena on lane " + lane + " of race " + race + " at the Race Manager"));
	}

	/**
	 * @param text a saved ticket ("race:lane:priceIndex:boughtAt:itemObjectId")
	 * @return [race, lane, priceIndex, boughtAt, itemObjectId], or null when there is none or it cannot be read
	 */
	public static long[] parse(String text)
	{
		if ((text == null) || text.isBlank())
		{
			return null;
		}
		final String[] f = text.split(":");
		try
		{
			final long[] t = (f.length == 5) ? new long[]
			{
				Integer.parseInt(f[0]),
				Integer.parseInt(f[1]),
				Integer.parseInt(f[2]),
				Long.parseLong(f[3]),
				Integer.parseInt(f[4])
			} : null;
			return ((t != null) && (t[1] >= 1) && (t[1] <= 8) && (t[2] >= 1) && (t[2] <= 8)) ? t : null; // a lane or stake the server has not is damage
		}
		catch (NumberFormatException e)
		{
			return null; // a damaged ticket is dropped
		}
	}

	private static volatile Desk _desk;

	/** @param desk the server's race (null turns the bots' play off, as in the standalone tests) */
	public static void install(Desk desk)
	{
		_desk = desk;
	}
}
