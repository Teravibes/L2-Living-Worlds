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
import java.util.List;
import java.util.Map;

/**
 * The rules of a bot clan's clan hall (pure, no game types): when it may bid, what it bids, which hall it picks, which hall functions it keeps
 * for the money it can spare, and how much a hall's regeneration shortens a rest. The server's own rules (clan level 2 to bid, the bid taken from
 * the warehouse at once, a weekly rent, ownership lost one week after an unpaid rent) are kept by the server; these only decide.
 */
public final class ClanHalls
{
	/** The clan level from which a leader may bid (Auctioneer, bid1). */
	public static final int MIN_CLAN_LEVEL = 2;
	/** A bot clan bids in the last day of an auction (MANUAL), so a real player has the days before to bid. */
	public static final long BID_WINDOW_MS = 86_400_000L;
	/** The most a bot clan bids, in times the starting bid (MANUAL): no bidding wars. */
	public static final double BID_CAP = 2.0;
	/** The weeks of rent the treasury keeps after the bid (MANUAL; the rent is taken the moment the hall is won). */
	public static final int RENT_WEEKS = 3;
	/** The days of a function's fee a clan must hold to buy it (MANUAL). */
	public static final int BUY_DAYS = 14;
	/** The days of fees below which a clan drops its functions (MANUAL). */
	public static final int DROP_DAYS = 3;
	private static final long DAY_MS = 86_400_000L;

	/** The function types the clan buys, in order, and the most of what is left one of them may take (percent). */
	public static final int[] BUYS =
	{
		3, // restore HP
		4, // restore MP
		6 // support
		// shortcut: support is a hot-only buff (cold bots get no buff effect from it), upgrade by giving cold a buff effect
		// shortcut: no teleport (no member uses it, cold or hot), upgrade with a member teleport trip through the hall
	};
	private static final double[] SHARE =
	{
		0.5,
		0.5,
		0.5
	};

	private ClanHalls()
	{
	}

	/** An auction a clan may bid in: its hall, the town the hall is in, what it must bid to lead, the weekly rent and when it ends. */
	public record Offer(int hallId, String town, long needed, long lease, long endAt)
	{
	}

	/** One level of one hall function: its level (a percent for the regeneration) and its fee for one period. */
	public record Tier(int level, long fee)
	{
	}

	/** A function to buy or keep: its type, level and fee for one period. */
	public record Pick(int type, int level, long fee)
	{
	}

	/**
	 * @param clanLevel the clan's level
	 * @param hideout the hall it owns (0 for none)
	 * @param biddedAt the auction it already bid in (0 for none)
	 * @param auction the auction
	 * @return whether the clan may bid in it (the Auctioneer's checks: level 2, no hall, one auction at a time)
	 */
	public static boolean canBid(int clanLevel, int hideout, int biddedAt, int auction)
	{
		return (clanLevel >= MIN_CLAN_LEVEL) && (hideout == 0) && ((biddedAt == 0) || (biddedAt == auction));
	}

	/**
	 * @param startingBid the auction's starting bid
	 * @param highestBid the highest bid so far (0 for none)
	 * @return the lowest bid that leads (ClanHallAuction.setBid: the starting bid, or one more than the highest)
	 */
	public static long needed(long startingBid, long highestBid)
	{
		return (highestBid > 0L) ? (highestBid + 1L) : startingBid;
	}

	/**
	 * @param offer an auction
	 * @param startingBid its starting bid
	 * @param spare the adena the clan can spare (its treasury less what its next level and its goals need)
	 * @param now the time
	 * @return whether the clan bids now: the bid is within the cap, and the spare money covers the bid and the first weeks of rent
	 */
	public static boolean bids(Offer offer, long startingBid, long spare, long now)
	{
		return ((offer.endAt() - now) <= BID_WINDOW_MS) && (offer.needed() <= Math.floor(startingBid * BID_CAP)) && (offer.needed() <= Integer.MAX_VALUE) && ((offer.needed() + (RENT_WEEKS * offer.lease())) <= spare);
	}

	/**
	 * @param offers the auctions the clan may bid in and can afford
	 * @param home the town its leader lives in
	 * @return the hall in its home town if there is one, else the cheapest; the lowest hall id breaks a tie; null for none
	 */
	public static Offer pick(List<Offer> offers, String home)
	{
		Offer best = null;
		for (Offer offer : offers)
		{
			if ((best == null) || (inHome(offer, home) && !inHome(best, home)) || ((inHome(offer, home) == inHome(best, home)) && ((offer.needed() < best.needed()) || ((offer.needed() == best.needed()) && (offer.hallId() < best.hallId())))))
			{
				best = offer;
			}
		}
		return best;
	}

	private static boolean inHome(Offer offer, String home)
	{
		return (home != null) && home.equals(offer.town());
	}

	/**
	 * @param spare the adena the clan can spare after the hall's rent
	 * @param tiers the levels the server sells for each type (cheapest first)
	 * @param periodMs how long a fee covers, for each type
	 * @return the functions to hold: for each type in {@link #BUYS} order, the best level whose {@link #BUY_DAYS} of fees take no more than the type's share of what is left
	 */
	public static List<Pick> pickFunctions(long spare, Map<Integer, List<Tier>> tiers, Map<Integer, Long> periodMs)
	{
		final List<Pick> picks = new ArrayList<>();
		long left = spare;
		for (int i = 0; i < BUYS.length; i++)
		{
			final int type = BUYS[i];
			Pick best = null;
			for (Tier tier : tiers.getOrDefault(type, List.of()))
			{
				if ((tier.level() > 0) && (cost(tier.fee(), periodMs.getOrDefault(type, DAY_MS), BUY_DAYS) <= Math.floor(left * SHARE[i])))
				{
					best = new Pick(type, tier.level(), tier.fee());
				}
			}
			if (best != null)
			{
				picks.add(best);
				left -= cost(best.fee(), periodMs.getOrDefault(best.type(), DAY_MS), BUY_DAYS);
			}
		}
		return picks;
	}

	private static long cost(long fee, long periodMs, int days)
	{
		return (long) Math.ceil((fee * (double) days * DAY_MS) / Math.max(1L, periodMs));
	}

	/**
	 * @param held the functions the clan holds (type, level, fee)
	 * @param periodMs how long a fee covers, for each type
	 * @param spare the adena the clan can spare
	 * @return the types to drop, the dearest per day first, until {@link #DROP_DAYS} of the rest fit in the spare money
	 */
	public static List<Integer> drops(List<Pick> held, Map<Integer, Long> periodMs, long spare)
	{
		final List<Pick> rest = new ArrayList<>(held);
		final List<Integer> dropped = new ArrayList<>();
		while (!rest.isEmpty())
		{
			long need = 0L;
			Pick dearest = rest.get(0);
			for (Pick pick : rest)
			{
				need += cost(pick.fee(), periodMs.getOrDefault(pick.type(), DAY_MS), DROP_DAYS);
				if (cost(pick.fee(), periodMs.getOrDefault(pick.type(), DAY_MS), 1) > cost(dearest.fee(), periodMs.getOrDefault(dearest.type(), DAY_MS), 1))
				{
					dearest = pick;
				}
			}
			if (need <= spare)
			{
				break;
			}
			rest.remove(dearest);
			dropped.add(dearest.type());
		}
		return dropped;
	}

	/**
	 * The recovery stay of a member in the town its clan's hall is in: half the stay is HP, half MP, each shortened by the hall's regeneration
	 * (Formulas: the regeneration is multiplied by 1 + level / 100 inside the hall).
	 * shortcut: the split is an estimate of the cold model's stay; upgrade by measuring a death stay's HP and MP share.
	 * @param baseMs the stay without a hall
	 * @param hpPercent the hall's HP regeneration level (0 for none)
	 * @param mpPercent the hall's MP regeneration level (0 for none)
	 * @return the stay
	 */
	public static long recoverMs(long baseMs, int hpPercent, int mpPercent)
	{
		return Math.round(baseMs * ((0.5 / (1.0 + (Math.max(0, hpPercent) / 100.0))) + (0.5 / (1.0 + (Math.max(0, mpPercent) / 100.0)))));
	}
}
