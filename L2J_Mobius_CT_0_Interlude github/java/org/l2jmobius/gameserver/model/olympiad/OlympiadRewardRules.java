package org.l2jmobius.gameserver.model.olympiad;

import java.util.function.IntConsumer;

/**
 * Pure rules for turning a noble's Olympiad points into an unclaimed Noblesse Gate Pass reward (FPC-399, FPC-404).<br>
 * The reward is kept in points; the Olympiad Manager multiplies it by OlympiadGPPerPoint once when the noble settles.<br>
 * A noble's period points are cleared only after the store has committed the reward together with the cleared points,
 * so a failed write keeps the points and the reward is retried at the next validation start or restart.
 */
public final class OlympiadRewardRules
{
	/**
	 * Writes a reward in one transaction: adds it to the noble's unclaimed reward and clears the noble's saved period
	 * points. Either both happen or neither does.
	 */
	public interface RewardStore
	{
		/**
		 * @param charId the noble
		 * @param points the reward to add, in points
		 * @return {@code true} when the transaction committed
		 */
		boolean transfer(int charId, int points);
	}

	/** A noble settles only with more than this many points of their own (the Grand Olympiad rules: "more than 50 points at period end"). */
	public static final int MIN_REWARD_POINTS = 50;

	private OlympiadRewardRules()
	{
	}

	/**
	 * @param ranked the noble is ranked for the period (9 or more matches)
	 * @param ownPoints the noble's period points that are not turned into a reward yet
	 * @param newHero the noble became a hero for this period, claimed or not
	 * @param heroBonus OlympiadHeroPoints
	 * @return the reward in points, or 0 when there is nothing to transfer (the noble must have more than {@link #MIN_REWARD_POINTS} points of their own). A noble whose points were already
	 *         transferred has 0 points left, so the hero bonus is never paid twice.
	 */
	public static int rewardPoints(boolean ranked, int ownPoints, boolean newHero, int heroBonus)
	{
		if (!ranked || (ownPoints <= MIN_REWARD_POINTS))
		{
			return 0;
		}

		final long total = (long) ownPoints + (newHero ? Math.max(0, heroBonus) : 0);
		return (int) Math.min(Integer.MAX_VALUE, total);
	}

	/**
	 * Moves a reward into the store. The in-memory points are cleared only after the store committed.
	 * @param charId the noble
	 * @param reward the reward in points
	 * @param store the transactional store
	 * @param clearPoints clears the noble's in-memory period points
	 * @return {@code true} when the reward was stored
	 */
	public static boolean settle(int charId, int reward, RewardStore store, IntConsumer clearPoints)
	{
		if (reward <= 0)
		{
			return false;
		}

		boolean stored;
		try
		{
			stored = store.transfer(charId, reward);
		}
		catch (RuntimeException e)
		{
			stored = false;
		}

		if (!stored)
		{
			return false;
		}

		clearPoints.accept(charId);
		return true;
	}

	/**
	 * @param value a stored unclaimed reward
	 * @return the value, or 0 when it is missing, negative or not a number
	 */
	public static int parseStored(String value)
	{
		if (value == null)
		{
			return 0;
		}

		try
		{
			return Math.max(0, Integer.parseInt(value.trim()));
		}
		catch (NumberFormatException e)
		{
			return 0;
		}
	}

	/**
	 * @param previous the unclaimed reward already stored
	 * @param points the reward to add
	 * @return the new unclaimed reward, capped at the int limit
	 */
	public static int addToUnclaimed(int previous, int points)
	{
		return (int) Math.min(Integer.MAX_VALUE, (long) Math.max(0, previous) + Math.max(0, points));
	}
}
