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
import java.util.List;
import java.util.function.IntBinaryOperator;
import java.util.function.IntPredicate;
import java.util.function.IntUnaryOperator;

/**
 * What a living clan that holds a castle decides about it: the tax rate, the next manor period and the door and wall upgrades before a siege.
 * Pure rules, so the cold clan pass and the tests use the same code; {@link ClanCastleDirector} reads the server's numbers (limits, prices,
 * treasury) and writes the results. The limits are the server's own (the chamberlain's tax limit, the manor's seed and crop limits and price
 * range, the door upgrade prices), passed in, never copied here.
 */
public final class ClanCastleRules
{
	/** A tax rate is kept this long before the lord changes it again (MANUAL: a lord changes it rarely). */
	public static final long TAX_REST_MS = 7L * 24L * 3_600_000L;
	/** The tax a lord with an average personality picks, as a share of the limit (MANUAL). */
	static final double TAX_NEUTRAL = 0.6;
	/** How far the personality moves the tax from {@link #TAX_NEUTRAL}, as a share of the limit (MANUAL): 0.3 to 0.9 of the limit. */
	static final double TAX_SPREAD = 0.6;

	/** The share of the treasury the manor plan may cost (MANUAL; the server blanks the plan at the period change if the treasury cannot pay it). */
	static final double MANOR_SHARE = 0.5;
	/** Seeds a plan offers per hunter whose level suits the crop (MANUAL). */
	static final int SEEDS_PER_HUNTER = 10;
	/** At most this many crops are planned per period (MANUAL). */
	static final int MANOR_LINES = 6;
	/** The least a planned line offers (MANUAL; the server's limit wins when it is lower). */
	static final int MIN_AMOUNT = 20;
	/** The hunters count when the crop's level is within this many levels of theirs (MANUAL). */
	public static final int HUNTER_LEVELS = 5;
	/** A plan expects this much more than last period sold (MANUAL). */
	static final double GROWTH = 1.2;

	/** The treasury the lord keeps whatever it spends on defence (MANUAL). */
	static final long RESERVE_FLOOR = 1_000_000L;
	/** The share of the treasury the lord keeps whatever it spends on defence (MANUAL). */
	static final double RESERVE_SHARE = 0.4;
	/** The chamberlain's upgrade levels, best first (CastleChamberlain.getDoorUpgradePrice has prices for these only). */
	static final int[] DOOR_LEVELS =
	{
		5,
		3,
		2
	};
	/** The door kinds in the order the lord pays for them, the cheapest first: inner gate (2), wall (3), outer gate (1). */
	static final int[] DOOR_KINDS =
	{
		2,
		3,
		1
	};
	/** A lord upgrades when the siege starts within this long (MANUAL). */
	public static final long DEFENSE_LEAD_MS = 3L * 24L * 3_600_000L;

	/** The most mercenary tickets a lord has placed at its castle before a siege (MANUAL; the server's own per-castle and per-type limits still apply). */
	public static final int MERC_CAP = 5;

	private ClanCastleRules()
	{
	}

	/**
	 * The chamberlain's tax limit (CastleChamberlain.getTaxLimit): by the owner of the Seal of Strife.
	 * @param dawn whether the Dawn cabal owns the seal
	 * @param dusk whether the Dusk cabal owns the seal
	 * @return the highest rate the chamberlain accepts
	 */
	public static int taxLimit(boolean dawn, boolean dusk)
	{
		return dawn ? 25 : dusk ? 5 : 15;
	}

	/**
	 * The tax the lord wants: a driven, aggressive, unsociable lord taxes high, a sociable one low; no traits means the average one.
	 * @param traits the lord's personality, or null
	 * @param limit the chamberlain's limit
	 * @return the rate, 1 to the limit (0 when the limit is 0)
	 */
	public static int taxPick(BotTraits traits, int limit)
	{
		if (limit <= 0)
		{
			return 0;
		}
		final double greed = (traits == null) ? 0.5 : (traits.ambition() + traits.aggression() + (100 - traits.sociability())) / 300.0;
		final int pick = (int) Math.round(limit * (TAX_NEUTRAL + (TAX_SPREAD * (greed - 0.5))));
		return Math.max(1, Math.min(limit, pick));
	}

	/**
	 * @param current the castle's rate
	 * @param target {@link #taxPick}
	 * @param limit the chamberlain's limit
	 * @param sinceChangeMs how long ago the lord last set it (Long.MAX_VALUE when not known)
	 * @return the rate to set, or -1 to leave it
	 */
	public static int taxChange(int current, int target, int limit, long sinceChangeMs)
	{
		if ((current == target) || (target <= 0))
		{
			return -1;
		}
		if ((current > limit) || (current <= 0))
		{
			return target; // over what the chamberlain allows now (the seal changed), or never set
		}
		return (sinceChangeMs >= TAX_REST_MS) ? target : -1;
	}

	/**
	 * One crop the castle can plan, with the server's numbers for it and what the plan reads of the world.
	 * @param seedId the seed item
	 * @param cropId the crop item
	 * @param level the crop's level
	 * @param seedLimit most seeds the server accepts for a period
	 * @param cropLimit most crops the server accepts for a period
	 * @param seedMin lowest seed price the server accepts
	 * @param seedMax highest seed price the server accepts
	 * @param seedRef the seed's reference price (what the server counts toward the manor's cost)
	 * @param cropMin lowest crop price the server accepts
	 * @param cropMax highest crop price the server accepts
	 * @param cropRef the crop's reference price
	 * @param hunters bots whose level suits the crop
	 * @param seedsSold seeds sold last period
	 * @param cropsBought crops the castle bought last period
	 */
	public record Crop(int seedId, int cropId, int level, int seedLimit, int cropLimit, int seedMin, int seedMax, int seedRef, int cropMin, int cropMax, int cropRef, int hunters, int seedsSold, int cropsBought)
	{
	}

	/**
	 * @param id the seed or crop item
	 * @param amount how many
	 * @param price the price each
	 */
	public record Line(int id, int amount, int price)
	{
	}

	/**
	 * @param seeds the seeds the castle produces
	 * @param crops the crops the castle procures
	 * @param cost what the server counts as the plan's cost (CastleManorManager.getManorCost)
	 */
	public record ManorPlan(List<Line> seeds, List<Line> crops, long cost)
	{
		public boolean isEmpty()
		{
			return seeds.isEmpty() && crops.isEmpty();
		}
	}

	/**
	 * The next manor period: the crops the bots hunting at those levels (and last period's sales) want, each within the server's limits and
	 * prices, scaled down together so the cost fits the budget.
	 * @param crops the crops the castle can plan
	 * @param treasury the castle's treasury
	 * @return the plan, empty when nothing is wanted or the treasury is empty
	 */
	public static ManorPlan manorPlan(List<Crop> crops, long treasury)
	{
		final long budget = (long) (Math.max(0L, treasury) * MANOR_SHARE);
		final List<Crop> wanted = new ArrayList<>();
		for (Crop crop : crops)
		{
			if ((demand(crop) > 0) && (crop.seedLimit() > 0) && (crop.cropLimit() > 0))
			{
				wanted.add(crop);
			}
		}
		wanted.sort(Comparator.comparingInt(ClanCastleRules::demand).reversed().thenComparingInt(Crop::cropId));
		final List<Crop> chosen = wanted.subList(0, Math.min(MANOR_LINES, wanted.size()));
		final List<Line> seeds = new ArrayList<>();
		final List<Line> cropLines = new ArrayList<>();
		long cost = 0L;
		for (Crop crop : chosen)
		{
			final int seedAmount = clamp(demand(crop), Math.min(MIN_AMOUNT, crop.seedLimit()), crop.seedLimit());
			final int cropAmount = clamp(Math.max((int) Math.ceil(crop.cropsBought() * GROWTH), seedAmount / 2), Math.min(MIN_AMOUNT, crop.cropLimit()), crop.cropLimit());
			seeds.add(new Line(crop.seedId(), seedAmount, price(crop.seedRef(), crop.seedMin(), crop.seedMax())));
			cropLines.add(new Line(crop.cropId(), cropAmount, price(crop.cropRef(), crop.cropMin(), crop.cropMax())));
			cost += ((long) crop.seedRef() * seedAmount) + ((long) price(crop.cropRef(), crop.cropMin(), crop.cropMax()) * cropAmount);
		}
		if ((cost <= 0L) || (budget <= 0L))
		{
			return new ManorPlan(List.of(), List.of(), 0L);
		}
		if (cost > budget)
		{
			final double scale = (double) budget / cost;
			final List<Line> scaledSeeds = new ArrayList<>();
			final List<Line> scaledCrops = new ArrayList<>();
			long scaledCost = 0L;
			for (int i = 0; i < chosen.size(); i++)
			{
				final Crop crop = chosen.get(i);
				final Line seed = seeds.get(i);
				final Line cropLine = cropLines.get(i);
				final int seedAmount = (int) (seed.amount() * scale);
				final int cropAmount = (int) (cropLine.amount() * scale);
				if (seedAmount > 0)
				{
					scaledSeeds.add(new Line(seed.id(), seedAmount, seed.price()));
					scaledCost += (long) crop.seedRef() * seedAmount;
				}
				if (cropAmount > 0)
				{
					scaledCrops.add(new Line(cropLine.id(), cropAmount, cropLine.price()));
					scaledCost += (long) cropLine.price() * cropAmount;
				}
			}
			return new ManorPlan(scaledSeeds, scaledCrops, scaledCost);
		}
		return new ManorPlan(seeds, cropLines, cost);
	}

	/** @return the seeds the crop is expected to sell: last period's sales and a little, or the hunters' share */
	private static int demand(Crop crop)
	{
		return Math.max((int) Math.ceil(crop.seedsSold() * GROWTH), crop.hunters() * SEEDS_PER_HUNTER);
	}

	/** @return the reference price inside the server's range, never below 1 */
	public static int price(int reference, int min, int max)
	{
		return Math.max(1, Math.max(min, Math.min(max, reference)));
	}

	private static int clamp(int value, int low, int high)
	{
		return Math.max(low, Math.min(high, value));
	}

	/**
	 * The chamberlain's price after the Seal of Strife (CastleChamberlain.getDoorUpgradePrice): triple under Dusk, 0.8 under Dawn (truncated).
	 * @param base the configured price
	 * @param dawn whether Dawn owns the seal
	 * @param dusk whether Dusk owns the seal
	 * @return the price
	 */
	public static int sealPrice(int base, boolean dawn, boolean dusk)
	{
		return dusk ? base * 3 : dawn ? (int) (base * 0.8) : base;
	}

	/**
	 * @param treasury the castle's treasury
	 * @return what the lord keeps of it whatever it spends on defence
	 */
	public static long reserve(long treasury)
	{
		return Math.max(RESERVE_FLOOR, (long) (Math.max(0L, treasury) * RESERVE_SHARE));
	}

	/**
	 * @param kind 1 outer gate, 2 inner gate, 3 wall
	 * @param level 2, 3 or 5
	 * @param price what the chamberlain charges for it
	 */
	public record Upgrade(int kind, int level, int price)
	{
	}

	/**
	 * The upgrades to buy before a siege: kind by kind (the cheapest first), the best level the money left above the reserve pays for, which is
	 * higher than the door's level now. The chamberlain charges the whole price of the level bought, not the step.
	 * @param treasury the castle's treasury
	 * @param current the upgrade level now by kind (index 1 to 3)
	 * @param price the chamberlain's price of (kind, level), 0 when it sells none
	 * @return the upgrades, in the order to buy them
	 */
	public static List<Upgrade> defensePlan(long treasury, int[] current, IntBinaryOperator price)
	{
		long spendable = treasury - reserve(treasury);
		final List<Upgrade> plan = new ArrayList<>();
		for (int kind : DOOR_KINDS)
		{
			for (int level : DOOR_LEVELS)
			{
				final int cost = price.applyAsInt(kind, level);
				if ((level <= current[kind]) || (cost <= 0))
				{
					continue;
				}
				if (cost <= spendable)
				{
					plan.add(new Upgrade(kind, level, cost));
					spendable -= cost;
					break;
				}
			}
		}
		return plan;
	}

	/**
	 * @param ids the castle's mercenary tickets
	 * @param allowed whether the server lets the lord place the ticket now (the seal and period rules of the ticket's handler)
	 * @param price the ticket's price, 0 when it has none
	 * @return the cheapest allowed ticket (the lowest id among equals), 0 when none
	 */
	public static int cheapestTicket(int[] ids, IntPredicate allowed, IntUnaryOperator price)
	{
		int best = 0;
		int bestPrice = Integer.MAX_VALUE;
		for (int id : ids)
		{
			final int cost = price.applyAsInt(id);
			if ((cost > 0) && allowed.test(id) && ((cost < bestPrice) || ((cost == bestPrice) && (id < best))))
			{
				best = id;
				bestPrice = cost;
			}
		}
		return best;
	}

	/**
	 * @param treasury the castle's treasury
	 * @param price the ticket's price
	 * @param placed the tickets already at the castle
	 * @param cap the most the lord wants there
	 * @return how many more tickets to buy: up to the cap, with the treasury above the reserve paying for them
	 */
	public static int mercCount(long treasury, int price, int placed, int cap)
	{
		if (price <= 0)
		{
			return 0;
		}
		final long spendable = treasury - reserve(treasury);
		return (int) Math.max(0L, Math.min(cap - placed, spendable / price));
	}
}
