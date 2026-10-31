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

import java.util.Random;

/**
 * Cold bots and the cursed weapons (Zariche, Akamanah), a rough 1.0: a cold bot's kills roll the drop like live kills
 * do, and a cold bearer meets the other cold bots of its zone now and then and fights them. Pure numbers, no game types.
 */
public final class ColdCursed
{
	/** How long one other bot hunting in the bearer's zone takes, on average, to cross its path. */
	public static final long ENCOUNTER_MS = 20 * 60_000L;
	/** At most this many fights a span, so a long span in a crowded zone is not a massacre. */
	public static final int MAX_FIGHTS = 5;
	
	private ColdCursed()
	{
	}
	
	/**
	 * @param ratePer100k the weapon's drop chance a kill, out of 100000
	 * @param kills the kills of the span
	 * @return the chance that at least one of the kills drops it
	 */
	public static double dropChance(int ratePer100k, double kills)
	{
		if ((ratePer100k <= 0) || (kills <= 0))
		{
			return 0;
		}
		return 1 - Math.pow(1 - Math.min(1.0, ratePer100k / 100_000.0), kills);
	}
	
	/**
	 * @param others the other cold bots hunting in the bearer's zone
	 * @param spanMs how long the bearer hunted
	 * @param random the dice
	 * @return how many of them it fights this span
	 */
	public static int fights(int others, long spanMs, Random random)
	{
		final double expected = (others * (double) spanMs) / ENCOUNTER_MS;
		int n = (int) expected;
		if (random.nextDouble() < (expected - n))
		{
			n++;
		}
		return Math.min(Math.min(MAX_FIGHTS, others), n); // never more fights than bots to fight
	}
	
	/**
	 * The weapon grows with its bearer and gives it the strength of a much higher level: it beats most bots of its own
	 * level, and a bot well above it stands a chance.
	 * @param bearerLevel the bearer's level
	 * @param foeLevel the other bot's level
	 * @return the chance the bearer wins
	 */
	public static double bearerWins(int bearerLevel, int foeLevel)
	{
		return Math.max(0.2, Math.min(0.95, 0.8 + (0.04 * (bearerLevel - foeLevel))));
	}
}
