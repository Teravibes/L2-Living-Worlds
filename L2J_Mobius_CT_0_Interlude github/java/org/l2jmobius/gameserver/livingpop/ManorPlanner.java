package org.l2jmobius.gameserver.livingpop;

import java.util.List;
import java.util.Map;
import java.util.function.IntToLongFunction;

/**
 * Weighs the castle manor against hunting time, as the potion planner weighs potions against resting. A hunter that sows a seed on its target before
 * it kills it and harvests the corpse after earns crops, and pays for the seed and for the seconds the casts take away from killing. It does manor
 * work where the crops it gets (at what the manor pays for them, or the vendor when the manor's list is short) less the seeds are worth more than the
 * kills those seconds would have made. Also the selling math of the manor's crop list. Pure: the sow and harvest chances are the server's own
 * (handlers/skill/effects/Sow and Harvesting) and the data comes in as arguments.
 */
public final class ManorPlanner
{
	/** The Harvester item every harvest needs. */
	public static final int HARVESTER = 5125;
	/** Seconds a sow costs a hunter: the 1.8 s cast and the beat before it attacks. shortcut: one figure for every class, upgrade by timing the casts of the live bots. */
	public static final double SOW_SECONDS = 2.0;
	/** Seconds a harvest costs: the half second cast and the beat to take the crop. shortcut: as {@link #SOW_SECONDS}. */
	public static final double HARVEST_SECONDS = 1.5;
	/** The reuse delay of the Sowing skill, in seconds: a hunter cannot sow more often than that. */
	public static final double SOW_REUSE_SECONDS = 10.0;

	private ManorPlanner()
	{
	}

	/** What the steward does to a castle's current manor lists. */
	public enum Steward
	{
		NONE,
		STOCK,
		REFILL,
		CLEAR
	}

	/**
	 * The steward only ever serves a castle nobody owns: the server credits an owner's treasury and warehouse for the lists at every rollover, so stock
	 * on an owned castle would print money.
	 * @param owned whether the castle has an owner
	 * @param listsEmpty whether its current seed and crop lists are both empty
	 * @param due whether the refill interval has passed
	 * @param wasSteward whether the steward stocked the lists it holds (it then clears them once an owner appears)
	 */
	public static Steward steward(boolean owned, boolean listsEmpty, boolean due, boolean wasSteward)
	{
		if (owned)
		{
			return (wasSteward && !listsEmpty) ? Steward.CLEAR : Steward.NONE;
		}
		return listsEmpty ? Steward.STOCK : (due ? Steward.REFILL : Steward.NONE);
	}

	/**
	 * A seed the manor sells.
	 * @param seedId the seed item
	 * @param cropId the crop it grows
	 * @param level the seed's level
	 * @param alternative whether it is the alternative (low chance, more crops from the castle's limit) seed
	 * @param price adena a seed costs at the manor
	 * @param amount how many the manor still has
	 */
	public record Seed(int seedId, int cropId, int level, boolean alternative, long price, long amount)
	{
	}

	/**
	 * What the manor buys of a crop.
	 * @param cropId the crop
	 * @param price adena one crop is worth to the manor
	 * @param amount how many crops it still takes
	 * @param rewardId the item it pays in
	 * @param rewardPrice the reference price of one reward item (the manor pays price over this many items per crop)
	 * @param rewardVendor what a vendor pays for one reward item
	 */
	public record Procure(int cropId, long price, long amount, int rewardId, long rewardPrice, long rewardVendor)
	{
	}

	/**
	 * A kind of monster in a zone.
	 * @param level its level
	 * @param strong the crops multiplier of its Strong Type skills (1 when it has none)
	 * @param weight how many of it the zone has
	 * @param sowable whether the server lets a seed be sown on it
	 */
	public record Mob(int level, int strong, double weight, boolean sowable)
	{
	}

	/**
	 * What manor work does for a hunter in a zone, per kill.
	 * @param seed the seed it sows
	 * @param cropWorth adena one crop is worth to it
	 * @param rate the server's manor drop rate (crops per harvest are multiplied by it)
	 * @param sown seeds sown a kill
	 * @param harvested harvests a kill (the sows that took)
	 * @param crops crops a kill
	 */
	public record Plan(Seed seed, double cropWorth, int rate, double sown, double harvested, double crops)
	{
		/** @return adena a kill gains from the manor: the crops less the seeds */
		public double net()
		{
			return (crops * cropWorth) - (sown * seed.price());
		}

		/** @return seconds of hunting time the casts take per kill */
		public double lostSeconds()
		{
			return (sown * SOW_SECONDS) + (harvested * HARVEST_SECONDS);
		}

		/** @return the crops an average seed brings, over the seeds sown */
		public double cropsPerSow()
		{
			return (sown <= 0.0) ? 0.0 : (crops / sown);
		}

		/**
		 * Whether to sow a seed on this very monster (the live bot asks this of its target): the crops it should bring are worth more than the seed.
		 * @param botLevel the hunter's level
		 * @param mobLevel the monster's level
		 * @param strong the monster's crops multiplier
		 */
		public boolean sowOn(int botLevel, int mobLevel, int strong)
		{
			return worth(seed, cropWorth, rate, botLevel, mobLevel, strong) > seed.price();
		}
	}

	/** @return the server's chance (0 to 1) that a seed takes on a monster (the Sow effect) */
	public static double sowChance(int seedLevel, boolean alternative, int botLevel, int mobLevel)
	{
		int basic = alternative ? 20 : 90;
		final int min = seedLevel - 5;
		final int max = seedLevel + 5;
		if (mobLevel < min)
		{
			basic -= 5 * (min - mobLevel);
		}
		if (mobLevel > max)
		{
			basic -= 5 * (mobLevel - max);
		}
		final int diff = Math.abs(botLevel - mobLevel);
		if (diff > 5)
		{
			basic -= 5 * (diff - 5);
		}
		return Math.max(0, Math.min(99, basic)) / 99.0; // the server rolls Rnd.get(99) < chance
	}

	/** @return the server's chance (0 to 1) that a harvest works (the Harvesting effect) */
	public static double harvestChance(int botLevel, int mobLevel)
	{
		final int diff = Math.abs(botLevel - mobLevel);
		final int basic = (diff > 5) ? (100 - ((diff - 5) * 5)) : 100;
		return Math.max(1, Math.min(99, basic)) / 99.0;
	}

	/** @return the crops one harvest gives (Attackable.setSeeded): the Strong Type multiplier, one more per level the monster is over the seed's level plus 5, times the manor rate */
	public static long cropsPerHarvest(int strong, int mobLevel, int seedLevel, int rate)
	{
		return (Math.max(1, strong) + Math.max(0, mobLevel - seedLevel - 5)) * (long) Math.max(1, rate);
	}

	/** @return the adena the crops a sow on this monster should bring, expected */
	private static double worth(Seed seed, double cropWorth, int rate, int botLevel, int mobLevel, int strong)
	{
		return sowChance(seed.level(), seed.alternative(), botLevel, mobLevel) * harvestChance(botLevel, mobLevel) * cropsPerHarvest(strong, mobLevel, seed.level(), rate) * cropWorth;
	}

	/**
	 * What a crop is worth to the bot: the manor's price (in the reward items a vendor then pays for) while the manor still takes about an hour of the
	 * crops it brings, the vendor's price for the rest.
	 * @param procure what the manor buys of it, or null
	 * @param cropVendor what a vendor pays for one crop
	 * @param hourlyCrops the crops the bot would bring in an hour
	 */
	public static double cropWorth(Procure procure, long cropVendor, double hourlyCrops)
	{
		if ((procure == null) || (procure.amount() <= 0L) || (procure.price() <= 0L) || (procure.rewardPrice() <= 0L))
		{
			return cropVendor;
		}
		final double manor = ((double) procure.price() * procure.rewardVendor()) / procure.rewardPrice();
		final double coverage = (hourlyCrops <= 0.0) ? 1.0 : Math.min(1.0, procure.amount() / hourlyCrops);
		return cropVendor + (Math.max(0.0, manor - cropVendor) * coverage);
	}

	/**
	 * Whether manor work beats the kills its seconds cost: the gain per kill, over the value of the kills lost. Per hour, kills K become K/(1+f) while
	 * each is worth V+g, so it pays when g beats f times V (f the lost share of a kill's time).
	 * @param net adena a kill gains from the manor
	 * @param lostSeconds seconds the casts take per kill
	 * @param secondsPerKill seconds a kill takes now
	 * @param valuePerKill what a kill is worth to the bot (its adena and loot, and its experience weighed the way potions weigh it)
	 */
	// shortcut: the Harvester (bought once, about 500 adena) is not weighed in, upgrade by amortising its price over the kills a bot is expected to make with it.
	public static boolean pays(double net, double lostSeconds, double secondsPerKill, double valuePerKill)
	{
		return (net > 0.0) && (net > ((lostSeconds / Math.max(1e-9, secondsPerKill)) * valuePerKill));
	}

	/**
	 * The best seed to sow in a zone, or null when none pays.
	 * @param seeds the seeds it could sow (what it holds, or what the manor has in stock)
	 * @param procures what the manor buys, by crop
	 * @param cropVendor what a vendor pays for a crop
	 * @param mobs the zone's monsters
	 * @param botLevel the hunter's level
	 * @param rate the server's manor drop rate
	 * @param killsPerMinute the hunter's kills a minute
	 * @param valuePerKill what one of its kills is worth, in adena
	 * @return the plan with the most gain over the lost kills that pays, else null
	 */
	public static Plan choose(List<Seed> seeds, Map<Integer, Procure> procures, IntToLongFunction cropVendor, List<Mob> mobs, int botLevel, int rate, double killsPerMinute, double valuePerKill)
	{
		if ((killsPerMinute <= 0.0) || (valuePerKill <= 0.0))
		{
			return null;
		}
		final double secondsPerKill = 60.0 / killsPerMinute;
		Plan best = null;
		double bestMargin = 0.0;
		for (Seed seed : seeds)
		{
			final long vendor = cropVendor.applyAsLong(seed.cropId());
			final Plan plan = plan(seed, cropWorth(procures.get(seed.cropId()), vendor, hourlyCrops(seed, mobs, botLevel, rate, killsPerMinute)), mobs, botLevel, rate, secondsPerKill);
			if ((plan == null) || !pays(plan.net(), plan.lostSeconds(), secondsPerKill, valuePerKill))
			{
				continue;
			}
			final double margin = (plan.net() * killsPerMinute * 60.0) - ((plan.lostSeconds() / secondsPerKill) * valuePerKill * killsPerMinute * 60.0);
			if (margin > bestMargin)
			{
				bestMargin = margin;
				best = plan;
			}
		}
		return best;
	}

	/** @return the crops an hour a hunter would bring sowing every sowable kill, to see how much of them the manor's list covers */
	private static double hourlyCrops(Seed seed, List<Mob> mobs, int botLevel, int rate, double killsPerMinute)
	{
		final Plan all = plan(seed, 1e12, mobs, botLevel, rate, 0.0); // a worth no seed price can top: every sowable monster counts
		return (all == null) ? 0.0 : (all.crops() * killsPerMinute * 60.0);
	}

	/**
	 * The seed worked out for a zone: it is sown on the monsters where the crops are worth more than the seed, and no oftener than its reuse delay
	 * allows.
	 * @param secondsPerKill seconds a kill takes (0: no limit from the reuse delay)
	 * @return the plan, or null when the zone has no monster to sow
	 */
	public static Plan plan(Seed seed, double cropWorth, List<Mob> mobs, int botLevel, int rate, double secondsPerKill)
	{
		double total = 0.0;
		double sown = 0.0;
		double harvested = 0.0;
		double crops = 0.0;
		for (Mob mob : mobs)
		{
			total += mob.weight();
			if (!mob.sowable() || (worth(seed, cropWorth, rate, botLevel, mob.level(), mob.strong()) <= seed.price()))
			{
				continue;
			}
			final double took = sowChance(seed.level(), seed.alternative(), botLevel, mob.level());
			sown += mob.weight();
			harvested += mob.weight() * took;
			crops += mob.weight() * took * harvestChance(botLevel, mob.level()) * cropsPerHarvest(mob.strong(), mob.level(), seed.level(), rate);
		}
		if ((total <= 0.0) || (sown <= 0.0))
		{
			return null;
		}
		// The Sowing skill rests for ten seconds: a hunter whose kills come faster sows only some of them.
		final double cap = (secondsPerKill <= 0.0) ? 1.0 : Math.min(1.0, secondsPerKill / (SOW_REUSE_SECONDS * (sown / total)));
		final double scale = cap / total;
		return new Plan(seed, cropWorth, rate, sown * scale, harvested * scale, crops * scale);
	}

	/**
	 * The share of its hunting time a bot keeps while it sows and harvests, 1 without manor work: its kills come 1/(1+f) as often, f being the share of
	 * a kill's time the casts take, for as much of the span as it has seeds.
	 * @param plan the plan, or null
	 * @param held the seeds it holds
	 * @param killsPerMinute its kills a minute
	 * @param minutes the span's length
	 */
	public static double timeShare(Plan plan, long held, double killsPerMinute, double minutes)
	{
		if ((plan == null) || (held <= 0L) || (killsPerMinute <= 0.0) || (minutes <= 0.0))
		{
			return 1.0;
		}
		final double wanted = plan.sown() * killsPerMinute * minutes;
		final double seeded = (wanted <= 0.0) ? 0.0 : Math.min(1.0, held / wanted); // the share of the span it has seeds for
		return 1.0 / (1.0 + (seeded * (plan.lostSeconds() * killsPerMinute / 60.0)));
	}

	/**
	 * What a sale to the manor comes to.
	 * @param crops crops it takes from the bot
	 * @param rewards reward items it pays
	 * @param adena what a vendor pays for the rewards
	 */
	public record Sale(long crops, long rewards, long adena)
	{
		/** The sale that does not happen. */
		public static final Sale NONE = new Sale(0L, 0L, 0L);
	}

	/**
	 * Sells crops to the manor under its list: no more than it still takes, paid in reward items at its price (the server's RequestProcureCropList: whole
	 * items, price over the item's reference price), only the crops those items need, and only when the rewards fetch more from a vendor than the crops would.
	 * @param have the crops the bot holds
	 * @param procure what the manor buys of them, or null
	 * @param cropVendor what a vendor pays for one crop
	 * @return the sale, {@link Sale#NONE} when there is none
	 */
	public static Sale sell(long have, Procure procure, long cropVendor)
	{
		if ((have <= 0L) || (procure == null) || (procure.amount() <= 0L) || (procure.price() <= 0L) || (procure.rewardPrice() <= 0L))
		{
			return Sale.NONE;
		}
		final long offered = Math.min(have, procure.amount());
		final long rewards = (offered * procure.price()) / procure.rewardPrice();
		if (rewards < 1L)
		{
			return Sale.NONE;
		}
		final long needed = ((rewards * procure.rewardPrice()) + procure.price() - 1L) / procure.price(); // the fewest crops that make as many items
		final long crops = Math.min(offered, needed);
		final long adena = rewards * Math.max(0L, procure.rewardVendor());
		return (adena < (crops * Math.max(0L, cropVendor))) ? Sale.NONE : new Sale(crops, rewards, adena);
	}
}
