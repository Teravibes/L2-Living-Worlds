package org.l2jmobius.gameserver.model.olympiad;

import java.util.Calendar;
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

	private OlympiadRewardRules()
	{
	}

	/**
	 * The retail Olympiad item rule (OlympiadRetailItemRule): in a match only shots, Echo Crystals, Energy Stones and fireworks can be used; equipping is not affected.
	 * @param equipSlot the item goes in an equipment slot (weapon, armor, arrows)
	 * @param shot the item is a soulshot, spiritshot or beast shot
	 * @param itemId the item id
	 * @return {@code true} when the item may be used in a match
	 */
	public static boolean isRetailMatchItem(boolean equipSlot, boolean shot, int itemId)
	{
		return equipSlot || shot || isEchoCrystal(itemId) || (itemId == 5589) || (itemId == 6406) || (itemId == 6407);
	}

	private static boolean isEchoCrystal(int id)
	{
		// Interlude "Echo Crystal - ..." items.
		return ((id >= 4411) && (id <= 4417)) || (id == 5010) || ((id >= 5562) && (id <= 5566)) || ((id >= 5583) && (id <= 5587)) || (id == 7061) || (id == 7062) || (id == 7589) || (id == 8555);
	}

	/**
	 * The most weekly point gains a noble can have had in a period: the weekly changes since it began, plus one for a timer that fires a moment off.
	 * The period began no later than its end less its length (the inverse of Olympiad.setNewOlympiadEnd), so the start used is never too late and the count never too low.
	 * The first weekly change comes a week after the period begins (half a week for the short custom periods), then every week.
	 * @param periodEnd the end of the period the points were earned in
	 * @param now the time now
	 * @param custom OlympiadUseCustomPeriodSettings
	 * @param unit OlympiadPeriod (DAY, WEEK or MONTH), used when custom
	 * @param multiplier OlympiadPeriodMultiplier, used when custom
	 * @param week OlympiadWPeriod, in milliseconds
	 * @return the weekly gains so far, at most
	 */
	public static long maxWeeklyGains(long periodEnd, long now, boolean custom, String unit, int multiplier, long week)
	{
		final Calendar start = Calendar.getInstance();
		start.setTimeInMillis(periodEnd);
		long first = week;
		if (!custom)
		{
			start.add(Calendar.MONTH, -1);
		}
		else if ("DAY".equals(unit))
		{
			start.add(Calendar.DAY_OF_MONTH, -multiplier);
			first = (multiplier >= 14) ? week : (week / 2);
		}
		else if ("WEEK".equals(unit))
		{
			start.add(Calendar.WEEK_OF_MONTH, -multiplier);
			first = (multiplier > 1) ? week : (week / 2);
		}
		else if ("MONTH".equals(unit))
		{
			start.add(Calendar.MONTH, -multiplier);
		}
		
		final long elapsed = Math.max(0, Math.min(now, periodEnd) - start.getTimeInMillis());
		final long step = Math.max(1, week);
		return (elapsed < first) ? 1 : (2 + ((elapsed - first) / step));
	}

	/**
	 * @param startPoints OlympiadStartPoints
	 * @param maxPerMatch OlympiadMaxPoints
	 * @param compDone matches done this period
	 * @param weeklyPoints OlympiadWeeklyPoints
	 * @param weeklyGains {@link #maxWeeklyGains}
	 * @return the most points a noble can hold: it only guards against corrupt values, so it never cuts points a noble really has
	 */
	public static int maxLegitPoints(int startPoints, int maxPerMatch, int compDone, int weeklyPoints, long weeklyGains)
	{
		final long total = (long) startPoints + ((long) maxPerMatch * Math.max(0, compDone)) + (weeklyPoints * weeklyGains);
		return (int) Math.min(Integer.MAX_VALUE, Math.max(0, total));
	}

	/**
	 * @param ranked the noble is ranked for the period (9 or more matches)
	 * @param ownPoints the noble's period points that are not turned into a reward yet
	 * @param newHero the noble became a hero for this period, claimed or not
	 * @param heroBonus OlympiadHeroPoints
	 * @return the reward in points, or 0 when there is nothing to transfer. A noble whose points were already
	 *         transferred has 0 points left, so the hero bonus is never paid twice.
	 */
	public static int rewardPoints(boolean ranked, int ownPoints, boolean newHero, int heroBonus)
	{
		if (!ranked || (ownPoints <= 0))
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
