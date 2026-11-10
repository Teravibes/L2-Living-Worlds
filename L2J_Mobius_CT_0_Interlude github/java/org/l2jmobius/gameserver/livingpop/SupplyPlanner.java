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

/**
 * How a living bot keeps its consumables, modeled on how players (and L2Solo's bots) do it rather than on fixed batches:
 * a small stock target per item, restocked in town with whatever the bot can afford while keeping an operating reserve
 * of adena, with partial purchases allowed. Soulshots are only wanted once the bot actually uses them (after the newbie
 * soulshot reward). Pure: every method is a function of its inputs.
 */
public final class SupplyPlanner
{
	/**
	 * The most soulshots or spiritshots a bot carries, whatever its kill rate: a fast zone asked for tens of thousands, and
	 * at 3 to 5 weight each that left hot bots overweight (FPC-310). 3,000 weighs 9,000 to 15,000.
	 */
	public static final long SOULSHOT_MAX_STOCK = 3000L;

	private SupplyPlanner()
	{
	}

	/**
	 * Supply tuning, from the module config.
	 * @param potionStock how many healing potions a bot likes to carry (see {@link #withPotionStock}, which sets it per role)
	 * @param potionRestockFraction restock when the potion count is at or below this fraction of the stock
	 * @param soulshotStockMinutes how many minutes of hunting worth of soulshots a bot likes to carry
	 * @param soulshotRestockFraction restock when soulshots fall below this fraction of the stock target
	 * @param escapeStock how many Scrolls of Escape a bot likes to carry
	 * @param reserveFloor the smallest operating reserve of adena a bot keeps
	 * @param reservePerLevel operating reserve per bot level
	 * @param reserveFraction operating reserve as a fraction of the bot's adena
	 * @param killsPerMinute kills per minute while hunting (shared with the experience model)
	 * @param soulshotsPerKill soulshots fired per kill
	 * @param gearUpgradeCost fallback adena cost of a gear tier upgrade when no real price is known (the next tier then
	 *            costs this * (tier + 1))
	 * @param gearTierLevelStep levels per unlocked gear tier; 0 disables upgrades
	 * @param soulshotMinPurchase smallest batch of soulshots bought at once; a smaller amount is not bought (0 = any)
	 */
	public record Params(int potionStock, double potionRestockFraction, int soulshotStockMinutes, double soulshotRestockFraction, int escapeStock, long reserveFloor, long reservePerLevel, double reserveFraction, double killsPerMinute, double soulshotsPerKill, long gearUpgradeCost, int gearTierLevelStep, long soulshotMinPurchase)
	{
		/**
		 * @param stock the potion stock for this bot's role
		 * @return the same tuning with that potion stock
		 */
		public Params withPotionStock(int stock)
		{
			return new Params(Math.max(0, stock), potionRestockFraction, soulshotStockMinutes, soulshotRestockFraction, escapeStock, reserveFloor, reservePerLevel, reserveFraction, killsPerMinute, soulshotsPerKill, gearUpgradeCost, gearTierLevelStep, soulshotMinPurchase);
		}

		/**
		 * No-grade supplies: no-grade soulshots cost about as much as the adena a kill drops, so before D grade a bot buys
		 * none (it still fires the newbie reward's), and it carries potions only for emergencies.
		 * @param soulshots whether it still buys soulshots
		 * @param potions the most potions it carries
		 * @return the same tuning with those limits
		 */
		public Params noGrade(boolean soulshots, int potions)
		{
			return new Params(Math.min(potionStock, Math.max(0, potions)), potionRestockFraction, soulshots ? soulshotStockMinutes : 0, soulshotRestockFraction, escapeStock, reserveFloor, reservePerLevel, reserveFraction, killsPerMinute, soulshotsPerKill, gearUpgradeCost, gearTierLevelStep, soulshotMinPurchase);
		}

		/**
		 * @param rate this bot's own kills a minute (from the zone model)
		 * @return the same tuning at that rate; a rate of zero or less keeps the flat one
		 */
		public Params withKillsPerMinute(double rate)
		{
			return (rate <= 0.0) ? this : new Params(potionStock, potionRestockFraction, soulshotStockMinutes, soulshotRestockFraction, escapeStock, reserveFloor, reservePerLevel, reserveFraction, rate, soulshotsPerKill, gearUpgradeCost, gearTierLevelStep, soulshotMinPurchase);
		}

		/**
		 * @param perKill shots fired per kill for this bot (a caster's spiritshots per kill differ from a fighter's soulshots)
		 * @return the same tuning with that rate
		 */
		public Params withSoulshotsPerKill(double perKill)
		{
			return new Params(potionStock, potionRestockFraction, soulshotStockMinutes, soulshotRestockFraction, escapeStock, reserveFloor, reservePerLevel, reserveFraction, killsPerMinute, Math.max(0.0, perKill), gearUpgradeCost, gearTierLevelStep, soulshotMinPurchase);
		}

		/** @return the potion count at or below which the bot restocks (at least 1 when it carries any) */
		public long potionRestockAt()
		{
			return (potionStock <= 0) ? 0L : Math.max(1L, (long) Math.floor(potionStock * potionRestockFraction));
		}
	}

	/**
	 * Unit prices for the items this bot would buy now (the manager reads them from the real item data for the bot's
	 * level and weapon grade).
	 * @param potion one healing potion
	 * @param soulshot one soulshot of the bot's grade
	 * @param escape one Scroll of Escape
	 * @param nextTier the bot's next gear tier (its real kit price from the item data), or 0 when unknown so the
	 *            configured fallback applies
	 */
	public record Prices(long potion, long soulshot, long escape, long nextTier)
	{
	}

	/**
	 * What a shopping visit bought.
	 * @param escapes Scrolls of Escape bought
	 * @param potions potions bought
	 * @param soulshots soulshots bought
	 * @param upgraded whether a gear tier was bought
	 * @param cost the total adena spent
	 */
	public record Purchase(long escapes, long potions, long soulshots, boolean upgraded, long cost)
	{
		/** @return whether anything was bought */
		public boolean any()
		{
			return (escapes > 0) || (potions > 0) || (soulshots > 0) || upgraded;
		}
	}

	/**
	 * The adena a bot keeps aside and never spends on supplies: the largest of the floor, level times the per-level
	 * amount, and a fraction of what it has.
	 * @param level the bot level
	 * @param adena the bot's adena
	 * @param params the tuning
	 * @return the reserve
	 */
	public static long reserve(int level, long adena, Params params)
	{
		return Math.max(params.reserveFloor(), Math.max(level * params.reservePerLevel(), (long) Math.ceil(Math.max(0L, adena) * params.reserveFraction())));
	}

	/**
	 * @param adena the bot's adena
	 * @param reserve its operating reserve
	 * @return the adena it may spend
	 */
	public static long spendable(long adena, long reserve)
	{
		return Math.max(0L, adena - reserve);
	}

	/**
	 * @param rewardClaimed whether the bot has its newbie soulshots (only then does it use soulshots)
	 * @param params the tuning
	 * @return how many soulshots the bot likes to carry (0 before it uses them, never above {@link #SOULSHOT_MAX_STOCK})
	 */
	public static long soulshotTarget(boolean rewardClaimed, Params params)
	{
		if (!rewardClaimed)
		{
			return 0L;
		}
		return Math.max(0L, Math.min(SOULSHOT_MAX_STOCK, Math.round(params.killsPerMinute() * params.soulshotsPerKill() * params.soulshotStockMinutes())));
	}

	/**
	 * @param rewardClaimed whether the bot uses soulshots yet
	 * @param params the tuning
	 * @return the smallest batch of soulshots it buys: the configured minimum, but never more than half its stock, so a
	 *         small stock setting cannot stop it from ever buying shots
	 */
	public static long soulshotMinPurchase(boolean rewardClaimed, Params params)
	{
		return Math.max(0L, Math.min(params.soulshotMinPurchase(), soulshotTarget(rewardClaimed, params) / 2));
	}

	/**
	 * @param potions the bot's potion count
	 * @param params the tuning
	 * @return whether it is time to restock potions
	 */
	public static boolean potionsLow(long potions, Params params)
	{
		return (params.potionStock() > 0) && (potions <= params.potionRestockAt());
	}

	/**
	 * @param soulshots the bot's soulshot count
	 * @param rewardClaimed whether the bot uses soulshots yet
	 * @param params the tuning
	 * @return whether it is time to restock soulshots
	 */
	public static boolean soulshotsLow(long soulshots, boolean rewardClaimed, Params params)
	{
		final long target = soulshotTarget(rewardClaimed, params);
		return (target > 0) && (soulshots < Math.round(target * params.soulshotRestockFraction()));
	}

	/**
	 * @param level the bot level
	 * @param params the tuning
	 * @return the highest gear tier the level unlocks
	 */
	public static int tierCeiling(int level, Params params)
	{
		return (params.gearTierLevelStep() > 0) ? (level / params.gearTierLevelStep()) : 0;
	}

	/**
	 * @param gearTier the bot's current tier
	 * @param prices the prices (a real next-tier price wins)
	 * @param params the tuning
	 * @return the price of the next tier
	 */
	public static long nextTierPrice(int gearTier, Prices prices, Params params)
	{
		return (prices.nextTier() > 0) ? prices.nextTier() : (params.gearUpgradeCost() * (gearTier + 1L));
	}

	/** The price of something nobody sells the bot right now: too high to ever buy. */
	public static final long NOT_SOLD = Long.MAX_VALUE / 4L;

	/** Scrolls of Escape a bot always keeps, bought before anything else and from the reserve if it has to. */
	public static final long MIN_ESCAPES = 1L;

	/**
	 * The share of its potion stock a bot always tops up to, after its first Scroll of Escape and from the reserve if it has to. A player
	 * spends the last of its adena on potions before it walks back out, it does not keep 2,000 adena and go hunting with none.
	 */
	public static final double POTION_FLOOR_FRACTION = 1.0 / 3.0;

	/**
	 * @param params the tuning
	 * @return the potions a bot always tops up to, out of its reserve if it has to ({@link #POTION_FLOOR_FRACTION} of its stock, at least 1)
	 */
	public static long potionFloor(Params params)
	{
		return (params.potionStock() <= 0) ? 0L : Math.max(1L, (long) Math.ceil(params.potionStock() * POTION_FLOOR_FRACTION));
	}

	/**
	 * What a bot buys on a town visit, in the order a player would: a spare Scroll of Escape or two (cheap, and the way
	 * home), then potions up to its stock, then the next gear tier if it can afford it after that, then soulshots with
	 * what is left. Every purchase respects the operating reserve, except the first Scroll of Escape ({@link #MIN_ESCAPES}) and the
	 * potions up to its floor ({@link #potionFloor}), which a bot always buys even out of its reserve; partial amounts are fine, except that soulshots are
	 * bought in a batch of at least {@link #soulshotMinPurchase} or not at all, as a player would not buy a handful.
	 * @param level the bot level
	 * @param adena the bot's adena
	 * @param escapes Scrolls of Escape carried
	 * @param potions potions carried
	 * @param soulshots soulshots carried
	 * @param gearTier current gear tier
	 * @param rewardClaimed whether the bot uses soulshots yet
	 * @param prices unit prices
	 * @param params the tuning
	 * @return what was bought
	 */
	public static Purchase shop(int level, long adena, long escapes, long potions, long soulshots, int gearTier, boolean rewardClaimed, Prices prices, Params params)
	{
		long budget = spendable(adena, reserve(level, adena, params));
		long escapesBought = buy(Math.max(0L, params.escapeStock() - escapes), prices.escape(), budget);
		// Whatever the reserve says, a bot keeps one Scroll of Escape for emergencies and for the way home from an island: the
		// first one is bought from the whole purse, ahead of everything else.
		escapesBought += buy(MIN_ESCAPES - escapes - escapesBought, prices.escape(), adena - (escapesBought * prices.escape()));
		budget = Math.max(0L, budget - (escapesBought * prices.escape()));
		// Then its potions up to the floor, from the whole purse too: survival before the reserve.
		final long floorBought = buy(Math.max(0L, potionFloor(params) - potions), prices.potion(), adena - (escapesBought * prices.escape()));
		budget = Math.max(0L, budget - (floorBought * prices.potion()));
		final long potionsBought = floorBought + buy(Math.max(0L, params.potionStock() - potions - floorBought), prices.potion(), budget);
		budget = Math.max(0L, budget - ((potionsBought - floorBought) * prices.potion()));
		boolean upgraded = false;
		long upgradeCost = 0L;
		if ((gearTier < tierCeiling(level, params)) && (budget >= nextTierPrice(gearTier, prices, params)))
		{
			upgradeCost = nextTierPrice(gearTier, prices, params);
			budget -= upgradeCost;
			upgraded = true;
		}
		final long soulshotsBought = atLeast(buy(Math.max(0L, soulshotTarget(rewardClaimed, params) - soulshots), prices.soulshot(), budget), soulshotMinPurchase(rewardClaimed, params));
		final long cost = (escapesBought * prices.escape()) + (potionsBought * prices.potion()) + upgradeCost + (soulshotsBought * prices.soulshot());
		return new Purchase(escapesBought, potionsBought, soulshotsBought, upgraded, cost);
	}

	/** @return the amount, or 0 when it is below the smallest batch worth buying */
	private static long atLeast(long amount, long minimum)
	{
		return (amount < minimum) ? 0L : amount;
	}

	private static long buy(long wanted, long unitPrice, long budget)
	{
		if ((wanted <= 0) || (budget <= 0))
		{
			return 0L;
		}
		if (unitPrice <= 0)
		{
			return wanted;
		}
		return Math.min(wanted, budget / unitPrice);
	}
}
