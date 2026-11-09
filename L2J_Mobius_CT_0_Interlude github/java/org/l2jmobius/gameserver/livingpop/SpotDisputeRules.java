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
 * Who yields and who fights when two bots want the same hunting spot (bot against bot, cold and hot alike). Plain numbers in and out, so
 * it tests on its own. The owner is the side that was there first; the intruder came to its spot.
 */
public final class SpotDisputeRules
{
	/** How a dispute ends. */
	public enum Outcome
	{
		FIGHT, // a fight decides it (a duel unless the sides may really attack each other)
		INTRUDER_YIELDS, // the newcomer leaves for another spot
		OWNER_YIELDS // the owner gives the spot up for another one
	}

	/** Aggression (BotTraits, 0 to 100) from which a bot is PvP-minded: it fights for a spot instead of leaving. */
	public static final int PVP_MINDED_AT = 60;
	/** Levels above the owner from which an intruder is stronger: it does not leave. */
	public static final int OUTMATCH_LEVELS = 3;
	/** The share of crowded spots with two rival sides that turns into a dispute on a clan pass. */
	public static final double PASS_CHANCE_PERCENT = 50.0;

	private SpotDisputeRules()
	{
	}

	/** @return whether a bot with this aggression fights for a spot */
	public static boolean pvpMinded(int aggression)
	{
		return aggression >= PVP_MINDED_AT;
	}

	/**
	 * @param ownerAggression the owner's aggression
	 * @param ownerLevel the owner's level (a party: its average)
	 * @param intruderAggression the intruder's aggression
	 * @param intruderLevel the intruder's level
	 * @param atWar whether their clans are at war with each other
	 * @param ownerAttacks whether the owner has already committed to attack (a hot owner's ultimatum ran out); then a stronger intruder fights back
	 *            instead of leaving, and the owner never yields
	 * @return the outcome: a fight when either is PvP-minded or they are at war, else the weaker side yields
	 */
	public static Outcome decide(int ownerAggression, int ownerLevel, int intruderAggression, int intruderLevel, boolean atWar, boolean ownerAttacks)
	{
		if (atWar || pvpMinded(ownerAggression) || pvpMinded(intruderAggression))
		{
			return Outcome.FIGHT;
		}
		if ((intruderLevel - ownerLevel) >= OUTMATCH_LEVELS)
		{
			return ownerAttacks ? Outcome.FIGHT : Outcome.OWNER_YIELDS;
		}
		return Outcome.INTRUDER_YIELDS;
	}

	/** @return whether the owner wins a fight with the intruder, given a roll in [0, 1): the skirmish's level math */
	public static boolean ownerWins(int ownerLevel, int intruderLevel, double roll)
	{
		return roll < ClanGrudges.skirmishWinChance(ownerLevel, intruderLevel);
	}
}
