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
 * Which living bots craft, and what each one chooses to make. Every bot of the Artisan line (Artisan, Warsmith, Maestro)
 * can craft at its own craft level, not only the Merchant, Sateya. Each picks a trade of its own, kept for life: some make
 * shots and gear, some only gear, some only shots, so they do not all chase the same demand. Sateya makes both, as she
 * always has. Pure (no game types), so the standalone test lane covers it.
 */
public final class Crafters
{
	/** What a crafter makes. */
	public enum Trade
	{
		/** Soulshots and spiritshots. */
		SHOTS,
		/** Gear for the hunters' orders. */
		GEAR,
		/** Both. */
		BOTH;

		/** @return whether this trade makes shots */
		public boolean shots()
		{
			return this != GEAR;
		}

		/** @return whether this trade takes gear orders */
		public boolean gear()
		{
			return this != SHOTS;
		}
	}

	/**
	 * How the trades are shared out among the crafters, as weights (a weight of 0 means nobody picks that trade).
	 * @param shots the weight of shots only
	 * @param gear the weight of gear only
	 * @param both the weight of both
	 */
	public record Weights(double shots, double gear, double both)
	{
		public static Weights defaults()
		{
			return new Weights(1.0, 1.0, 1.0);
		}

		/**
		 * Reads "shots:1,gear:1,both:1"; a missing or unreadable part keeps its default.
		 * @param text the setting
		 * @return the weights
		 */
		public static Weights parse(String text)
		{
			double shots = 1.0;
			double gear = 1.0;
			double both = 1.0;
			if (text != null)
			{
				for (String part : text.split(","))
				{
					final String[] pair = part.trim().split(":");
					if (pair.length != 2)
					{
						continue;
					}
					try
					{
						final double weight = Math.max(0.0, Double.parseDouble(pair[1].trim()));
						switch (pair[0].trim().toLowerCase())
						{
							case "shots" -> shots = weight;
							case "gear" -> gear = weight;
							case "both" -> both = weight;
							default ->
							{
							}
						}
					}
					catch (NumberFormatException e)
					{
						// keep the default
					}
				}
			}
			return new Weights(shots, gear, both);
		}
	}

	private Crafters()
	{
	}

	/** @return whether this class crafts (Artisan, Warsmith and Maestro) */
	public static boolean isCrafter(int classId)
	{
		return (classId == 56) || (classId == 57) || (classId == 118);
	}

	/**
	 * The trade a crafter picked: a stable pick from its id, so it does not change between restarts or between hot and cold.
	 * @param classId its class (null is returned for any class that does not craft)
	 * @param botId its id
	 * @param merchant whether it is the Merchant, Sateya, who makes both
	 * @param weights how the trades are shared out
	 * @return its trade, or null when it does not craft
	 */
	public static Trade tradeOf(int classId, long botId, boolean merchant, Weights weights)
	{
		if (!isCrafter(classId))
		{
			return null;
		}
		if (merchant)
		{
			return Trade.BOTH;
		}
		final double total = weights.shots() + weights.gear() + weights.both();
		if (total <= 0.0)
		{
			return Trade.BOTH;
		}
		// A well mixed hash of the id, so neighbouring ids do not all pick the same trade.
		long h = botId * 0x9E3779B97F4A7C15L;
		h ^= (h >>> 31);
		h *= 0xBF58476D1CE4E5B9L;
		h ^= (h >>> 29);
		final double roll = ((h >>> 11) / (double) (1L << 53)) * total;
		if (roll < weights.shots())
		{
			return Trade.SHOTS;
		}
		return (roll < (weights.shots() + weights.gear())) ? Trade.GEAR : Trade.BOTH;
	}
}
