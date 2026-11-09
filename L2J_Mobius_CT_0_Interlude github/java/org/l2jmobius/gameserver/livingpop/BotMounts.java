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
 * The rules of a bot riding its strider, read from the server: the speed a rider moves at (the pet XML's speed_on_ride, PlayerStat.getBaseMoveSpeed and
 * its penalties) and when riding pays. Pure.
 */
public final class BotMounts
{
	/** The lowest strider level a bot has: Q421 needs a level 55 hatchling. */
	public static final int FIRST_LEVEL = 55;
	/** The strider's run speed riding from level 55 up (the three striders' pet XMLs agree from level 21): 150 x4, 152, 154, 156, 158, 161 x3, 163, 165, 167 x2, 170. */
	private static final int[] RUN = {150, 150, 150, 150, 152, 152, 152, 154, 154, 154, 156, 156, 156, 158, 158, 158, 161, 161, 161, 163, 163, 165, 165, 167, 167, 170, 170, 170, 170, 170, 170, 170, 170};
	/** The Food for Strider a bot keeps: the mount eats it by itself when hungry (PetFeedTask). */
	public static final int FOOD = 5168;
	/** How many of them a riding bot keeps. shortcut: a fixed stock, not sized to the riding done, upgrade with a feed model (the full tank lasts about 78 minutes of riding at level 55). */
	public static final long FOOD_STOCK = 10L;

	/** The B-grade crystal a wyvern ride costs (WyvernManager CRYSTAL_B_GRADE). */
	public static final int WYVERN_CRYSTAL = 1460;
	/** How many of them one ride costs (WyvernManager WYVERN_FEE). The strider level it asks is {@link #FIRST_LEVEL} (STRIDER_LEVEL). */
	public static final long WYVERN_FEE = 25L;
	/** The wyvern's run and fly speed (pet XML 12621, speed_on_ride). */
	public static final double WYVERN_SPEED = 250.0;
	/** The chance a lord with the means flies a trip on foot it makes from its castle town. shortcut: a flat chance, not shaped by the lord's purse or mood, upgrade with a taste trait. */
	public static final double WYVERN_CHANCE = 0.15;

	private BotMounts()
	{
	}

	/**
	 * @param leadsCastle whether it leads a clan that owns a castle (WyvernManager.isOwnerClan)
	 * @param open whether the castle lets a wyvern out now: no siege, and not the Dusk seal of strife (the script's own refusals)
	 * @param hasStrider whether it holds a Dragon Bugle
	 * @param petLevel its strider's level
	 * @param crystals the B-grade crystals it holds
	 * @return whether it may rent a wyvern: a lord at an open castle with a strider of level 55 and the fee in crystals
	 */
	public static boolean canRentWyvern(boolean leadsCastle, boolean open, boolean hasStrider, int petLevel, long crystals)
	{
		return leadsCastle && open && hasStrider && (petLevel >= FIRST_LEVEL) && (crystals >= WYVERN_FEE);
	}

	/**
	 * @param leadsCastle whether it leads a castle clan
	 * @param held the B-grade crystals it holds
	 * @return how many of them it keeps (does not sell) for its next ride
	 */
	public static long wyvernCrystalsToKeep(boolean leadsCastle, long held)
	{
		return leadsCastle ? Math.min(Math.max(0L, held), WYVERN_FEE) : 0L;
	}

	/**
	 * @param petLevel the strider's level
	 * @param riderLevel the rider's level
	 * @return the speed riding in game units per second: the strider's run speed, halved when the strider is 10 or more levels over its rider (PlayerStat.getRunSpeed)
	 */
	public static double speed(int petLevel, int riderLevel)
	{
		final int level = Math.max(FIRST_LEVEL, petLevel);
		final double run = RUN[Math.min(level - FIRST_LEVEL, RUN.length - 1)];
		return ((level - riderLevel) >= 10) ? (run / 2.0) : run;
	}

	/**
	 * @param walkSpeed the bot's speed on foot
	 * @param hasStrider whether it holds a Dragon Bugle
	 * @param petLevel the strider's level
	 * @param riderLevel the bot's level
	 * @return whether it rides a leg outside a fight: it has a strider and riding is faster than walking (a strider far over its rider is slower)
	 */
	public static boolean rides(double walkSpeed, boolean hasStrider, int petLevel, int riderLevel)
	{
		return hasStrider && (petLevel >= FIRST_LEVEL) && (speed(petLevel, riderLevel) > walkSpeed);
	}

	/** @return the speed the bot travels a leg at: riding when it rides, else {@code walkSpeed} */
	public static double legSpeed(double walkSpeed, boolean hasStrider, int petLevel, int riderLevel)
	{
		return rides(walkSpeed, hasStrider, petLevel, riderLevel) ? speed(petLevel, riderLevel) : walkSpeed;
	}

	/**
	 * @param have the Food for Strider it holds
	 * @param adena what it can spend
	 * @param price one food's price
	 * @return how many it buys to hold {@link #FOOD_STOCK}, no more than it can pay
	 */
	public static long foodToBuy(long have, long adena, long price)
	{
		return (price <= 0L) ? 0L : Math.min(Math.max(0L, FOOD_STOCK - have), Math.max(0L, adena) / price);
	}

	/**
	 * @param lord whether it leads a castle clan now
	 * @param count the B-grade crystals in its live bag
	 * @return how many of them the bag review may sell: all but the fee of one ride for a lord, all of them for the rest
	 */
	public static long wyvernCrystalsToSell(boolean lord, long count)
	{
		return Math.max(0L, count) - wyvernCrystalsToKeep(lord, count);
	}

	/**
	 * @param given whether the row handed its crystals to the live character at heat-up
	 * @param lord whether it leads a castle clan now
	 * @param live the B-grade crystals the live bag holds at capture
	 * @param row the row's count
	 * @return the row's count after the capture: the live count when the row handed them over (the script took the fee, or the bag review sold the spare, even after the castle was lost), only a gain for a lord that was given none, else untouched
	 */
	public static long wyvernCrystalsReadBack(boolean given, boolean lord, long live, long row)
	{
		return given ? live : (lord ? Math.max(row, live) : row);
	}
}
