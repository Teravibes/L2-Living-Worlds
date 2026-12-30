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

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * How bots pace their trades at a player's store (FPC-883 to FPC-889). Pure (no game types), so the standalone test lane
 * covers it.
 * <ul>
 * <li>Haggle room (FPC-884): a bot buys a little over what it planned to pay, more the longer its order waited, and sells
 * a little under the trader's price, more the longer its loot waited unsold. Never below what the NPC vendor pays.</li>
 * <li>Price sets speed (FPC-884): the better the player's price for the bots, the sooner the next bot comes, from 65% of
 * the base wait at the best price to the whole wait at the edge of what a bot accepts.</li>
 * <li>Target time (FPC-883): the waits between visits are spread so that what bots want from a store would clear in
 * about the target time. A store nobody wants anything from waits for real demand.</li>
 * </ul>
 */
public final class StorePacing
{
	private static final long HOUR_MS = 3_600_000L;
	/** The shortest wait between two bot visits at one store. */
	public static final long MIN_GAP_MS = 60_000L;
	/** The most bot visits one store takes in an hour, however big. */
	public static final int MAX_PER_HOUR = 12;

	/**
	 * The settings.
	 * @param targetMs about how long a store whose goods bots want takes to clear (StoreTargetHours)
	 * @param haggleMinPercent how far over its planned price a bot buys on a fresh order
	 * @param haggleMaxPercent how far over it buys on an order that waited a day or more
	 * @param discountMaxPercent how far under the trader's price a bot sells loot that waited its whole listing time
	 */
	public record Params(long targetMs, int haggleMinPercent, int haggleMaxPercent, int discountMaxPercent)
	{
		public Params
		{
			targetMs = Math.max(HOUR_MS, Math.min(48L * HOUR_MS, targetMs));
			haggleMinPercent = Math.max(0, Math.min(50, haggleMinPercent));
			haggleMaxPercent = Math.max(haggleMinPercent, Math.min(50, haggleMaxPercent));
			discountMaxPercent = Math.max(0, Math.min(50, discountMaxPercent));
		}

		/** The defaults: 4 hours, 5% to 15% over, up to 10% under. */
		public static Params defaults()
		{
			return new Params(4L * HOUR_MS, 5, 15, 10);
		}
	}

	private StorePacing()
	{
	}

	/**
	 * @param params the settings
	 * @param waitedMs how long the bot's order has been open
	 * @return the share over its planned price the bot pays now (0.05 = 5% over)
	 */
	public static double haggle(Params params, long waitedMs)
	{
		final double grown = Math.max(0.0, Math.min(1.0, waitedMs / (24.0 * HOUR_MS)));
		return (params.haggleMinPercent() + ((params.haggleMaxPercent() - params.haggleMinPercent()) * grown)) / 100.0;
	}

	/**
	 * @param planned what the bot planned to pay for one
	 * @param haggle {@link #haggle}
	 * @return the most it pays for one now
	 */
	public static long buyCeiling(long planned, double haggle)
	{
		if (planned <= 0L)
		{
			return 0L;
		}
		return planned + (long) Math.floor(planned * Math.max(0.0, haggle));
	}

	/**
	 * @param params the settings
	 * @param trader what the town trader pays for one
	 * @param vendor what the NPC vendor pays for one
	 * @param listedMs how long its loot has waited unsold
	 * @param listingMs how long loot waits before the trader buys it (HunterListingHours)
	 * @return the least a bot takes for one now: a little under the trader's price for loot that waited, never the vendor's price or less
	 */
	public static long sellFloor(Params params, long trader, long vendor, long listedMs, long listingMs)
	{
		if (trader <= 0L)
		{
			return 0L;
		}
		final double aged = (listingMs <= 0L) ? 1.0 : Math.max(0.0, Math.min(1.0, listedMs / (double) listingMs));
		final long floor = trader - (long) Math.floor(trader * ((params.discountMaxPercent() / 100.0) * aged));
		return Math.max(floor, Math.max(1L, vendor + 1L));
	}

	/**
	 * Where the player's price sits for the bots: 0 when it is a very good deal for them, 1 at the edge of what they accept.
	 * @param price the player's price for one
	 * @param fair the bot's own price for one (what it planned to pay, or the trader's price)
	 * @param edge the edge of what it accepts (its ceiling when it buys, its floor when it sells)
	 * @param botBuys the bot buys (else it sells)
	 * @return the penalty, 0 to 1
	 */
	public static double penalty(long price, long fair, long edge, boolean botBuys)
	{
		if ((fair <= 0L) || (price <= 0L))
		{
			return 1.0;
		}
		if (botBuys)
		{
			final double best = fair * 0.85; // 15% under its own price: as quick as it gets
			final double span = Math.max(1.0, Math.max(edge, fair) - best);
			return clamp((price - best) / span);
		}
		final double best = fair * 1.15; // 15% over the trader's price: as quick as it gets
		final double span = Math.max(1.0, best - Math.min(edge, fair));
		return clamp((best - price) / span);
	}

	/**
	 * @param penalty {@link #penalty}
	 * @return the share of the base wait: 0.65 at the best price, 1.0 at the edge
	 */
	public static double priceFactor(double penalty)
	{
		return 0.65 + (0.35 * Math.pow(clamp(penalty), 1.3));
	}

	/**
	 * @param lineCount how many the store holds on a line
	 * @param perVisit how many one bot takes in one visit (its want, or what it holds to sell)
	 * @return about how many bot visits the line needs to clear: 1 to 20
	 */
	public static int lots(long lineCount, long perVisit)
	{
		if ((lineCount <= 0L) || (perVisit <= 0L))
		{
			return 0;
		}
		return (int) Math.max(1L, Math.min(20L, (lineCount + perVisit - 1L) / perVisit));
	}

	/**
	 * The wait before the next bot comes to a store.
	 * @param params the settings
	 * @param lots about how many visits what bots want from the store still needs ({@link #lots}, summed over its lines)
	 * @param priceFactor {@link #priceFactor} of the next deal
	 * @param draw a random number from 0 to 1
	 * @return the wait, from {@link #MIN_GAP_MS} to the target time
	 */
	public static long gap(Params params, int lots, double priceFactor, double draw)
	{
		final double base = params.targetMs() / (double) Math.max(1, lots);
		final double jitter = 0.6 + (0.8 * clamp(draw));
		final long gap = Math.round(base * Math.max(0.65, Math.min(1.0, priceFactor)) * jitter);
		return Math.max(MIN_GAP_MS, Math.min(params.targetMs(), gap));
	}

	/**
	 * @param params the settings
	 * @param draw a random number from 0 to 1
	 * @return the wait before the first bot comes to a store that just opened: a short look around first
	 */
	public static long firstGap(Params params, double draw)
	{
		return Math.max(MIN_GAP_MS, Math.min(10L * 60_000L, Math.round(params.targetMs() * (0.02 + (0.05 * clamp(draw))))));
	}

	/**
	 * @param lots {@link #lots} still to go
	 * @param gapMs the wait between visits now
	 * @return about how long the store takes to clear at this price, 0 when no bot wants anything from it
	 */
	public static long eta(int lots, long gapMs)
	{
		return (lots <= 0) ? 0L : (lots * Math.max(MIN_GAP_MS, gapMs));
	}

	/**
	 * Whether a bot crosses to another town for a deal: the gatekeeper fee must fit inside what the deal leaves it.
	 * @param botBuys it buys (else it sells)
	 * @param count how many
	 * @param price the player's price for one
	 * @param edge its ceiling for one when it buys, its floor for one when it sells
	 * @param fee the gatekeeper fee there (0 when free)
	 * @return whether the trip pays
	 */
	public static boolean worthTrip(boolean botBuys, long count, long price, long edge, long fee)
	{
		if ((count <= 0L) || (fee < 0L))
		{
			return false;
		}
		final long room = botBuys ? ((edge - price) * count) : ((price - edge) * count);
		return room >= fee;
	}

	/** One store's pace (FPC-883), kept across restarts (FPC-889). */
	public static final class Schedule
	{
		public final int store;
		public final boolean sell; // the player's SELL store (bots buy there), else its BUY store
		public long openedAt; // living clock
		public long nextAt; // living clock: the next bot may come from then on
		public long traded; // how many bots took or brought there
		public int lots; // about how many visits what bots want there still needs, at the last look
		public long gapMs; // the wait between visits at the last look
		public long seenAt; // wall clock: the last time the store was seen open

		public Schedule(int store, boolean sell, long openedAt, long nextAt)
		{
			this.store = store;
			this.sell = sell;
			this.openedAt = openedAt;
			this.nextAt = nextAt;
		}

		/** @return a line of the save file */
		public String encode()
		{
			return "S\t" + store + "\t" + (sell ? 1 : 0) + "\t" + openedAt + "\t" + nextAt + "\t" + traded + "\t" + lots + "\t" + gapMs + "\t" + seenAt;
		}

		/** @return the schedule a save file line holds, or null */
		public static Schedule decode(String line)
		{
			final String[] part = line.split("\t");
			if ((part.length < 9) || !"S".equals(part[0]))
			{
				return null;
			}
			try
			{
				final Schedule schedule = new Schedule(Integer.parseInt(part[1]), "1".equals(part[2]), Long.parseLong(part[3]), Long.parseLong(part[4]));
				schedule.traded = Long.parseLong(part[5]);
				schedule.lots = Integer.parseInt(part[6]);
				schedule.gapMs = Long.parseLong(part[7]);
				schedule.seenAt = Long.parseLong(part[8]);
				return schedule;
			}
			catch (NumberFormatException e)
			{
				return null;
			}
		}
	}

	/**
	 * A bot on its way from another town to a store (FPC-887), kept across restarts.
	 * @param bot the bot
	 * @param store the store's character
	 * @param town the store's town
	 * @param botBuys it buys there (else it sells)
	 * @param itemId the item
	 * @param until wall clock: it gives up after this
	 */
	public record Trip(long bot, int store, String town, boolean botBuys, int itemId, long until)
	{
		/** @return a line of the save file */
		public String encode()
		{
			return "T\t" + bot + "\t" + store + "\t" + town + "\t" + (botBuys ? 1 : 0) + "\t" + itemId + "\t" + until;
		}

		/** @return the trip a save file line holds, or null */
		public static Trip decode(String line)
		{
			final String[] part = line.split("\t");
			if ((part.length < 7) || !"T".equals(part[0]))
			{
				return null;
			}
			try
			{
				return new Trip(Long.parseLong(part[1]), Integer.parseInt(part[2]), part[3], "1".equals(part[4]), Integer.parseInt(part[5]), Long.parseLong(part[6]));
			}
			catch (NumberFormatException e)
			{
				return null;
			}
		}
	}

	/**
	 * @param schedules the stores' paces
	 * @param trips the bots on their way
	 * @return the save file's text
	 */
	public static String encode(Iterable<Schedule> schedules, Iterable<Trip> trips)
	{
		final StringBuilder text = new StringBuilder("# Bots at players' stores: each store's pace and the bots on their way (FPC-883 to FPC-889)\n");
		for (Schedule schedule : schedules)
		{
			text.append(schedule.encode()).append('\n');
		}
		for (Trip trip : trips)
		{
			text.append(trip.encode()).append('\n');
		}
		return text.toString();
	}

	/**
	 * Reads a save file into the maps given (cleared first). Bad lines are skipped.
	 * @param text the file's text
	 * @param schedules store id to its pace
	 * @param trips bot id to its trip
	 */
	public static void decode(String text, Map<Integer, Schedule> schedules, Map<Long, Trip> trips)
	{
		schedules.clear();
		trips.clear();
		if (text == null)
		{
			return;
		}
		for (String line : text.split("\n"))
		{
			final String trimmed = line.strip();
			if (trimmed.isEmpty() || trimmed.startsWith("#"))
			{
				continue;
			}
			if (trimmed.startsWith("S\t"))
			{
				final Schedule schedule = Schedule.decode(trimmed);
				if (schedule != null)
				{
					schedules.put(schedule.store, schedule);
				}
			}
			else if (trimmed.startsWith("T\t"))
			{
				final Trip trip = Trip.decode(trimmed);
				if (trip != null)
				{
					trips.put(trip.bot(), trip);
				}
			}
		}
	}

	/** @return a fresh map for {@link #decode} that keeps the save order */
	public static <K, V> Map<K, V> map()
	{
		return new LinkedHashMap<>();
	}

	private static double clamp(double value)
	{
		return Double.isNaN(value) ? 1.0 : Math.max(0.0, Math.min(1.0, value));
	}
}
