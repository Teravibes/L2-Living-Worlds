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
 * The Blacksmith and the Merchant of Mammon, as the bots use them. Pure, so the standalone test lane covers it. The facts, with their sources:
 * <ul>
 * <li>the Blacksmith (31126) walks the six Catacombs and the Merchant (31113) the eight Necropolises, one spot each, a new one every hour
 * ({@code random_spawn.sql} groups 11 and 12, {@code AutoSpawnHandler} default respawn and despawn of one hour); they exist only in the seal validation and
 * results periods, the Blacksmith when the winning side owns the Seal of Gnosis, the Merchant when it owns the Seal of Avarice
 * ({@code SevenSigns.spawnSevenSignsNPC}); the no-schedule mode never reaches those periods unless an admin drives it there;</li>
 * <li>who may talk to them ({@code Npc.showChatWindow}, 31113 and 31126): anybody, unless {@code StrictSevenSigns} is on, then only a member of the winning
 * side that owns the seal;</li>
 * <li>the Blacksmith unseals A and S grade armor and jewelry (multisells 311262504 to 311262507) for Ancient Adena alone, no adena: the sealed piece and the
 * Ancient Adena for the same piece unsealed; the Merchant sells scrolls, crystals, gemstones, escapes and dyes for Ancient Adena (multisell 311132501).</li>
 * </ul>
 * shortcut: the sealed and unsealed piece carry the same reference price in the item data, so selling an unsealed piece never beats selling the sealed one; an
 * unseal therefore pays only as an upgrade the bot wears ({@link #pays}).
 */
public final class MammonRules
{
	/** The Blacksmith of Mammon (SevenSigns.java:91). */
	public static final int BLACKSMITH = 31126;
	/** The Merchant of Mammon (SevenSigns.java:90). */
	public static final int MERCHANT = 31113;

	/**
	 * One unsealing of the Blacksmith's multisell.
	 * @param sealedId the sealed piece it takes
	 * @param productId the piece it gives
	 * @param ancientAdena the Ancient Adena it takes
	 */
	public record Unseal(int sealedId, int productId, long ancientAdena)
	{
	}

	/**
	 * One thing the Merchant sells.
	 * @param productId the item
	 * @param name its name
	 * @param ancientAdena the Ancient Adena it takes
	 * @param extra the adena worth of the other things it takes (Blank Scrolls), at their reference price
	 * @param market the item's reference price
	 */
	public record Good(int productId, String name, long ancientAdena, long extra, long market)
	{
	}

	private MammonRules()
	{
	}

	/**
	 * Who may use them ({@code Npc.java} showChatWindow, 31113 and 31126).
	 * @param strict the {@code StrictSevenSigns} setting
	 * @param winner the side ahead on points ({@link SevenSignsRules#CABAL_NULL} on a tie)
	 * @param sealOwner who owns the NPC's seal (Gnosis for the Blacksmith, Avarice for the Merchant)
	 * @param cabal the bot's side ({@link SevenSignsRules#CABAL_NULL} for none)
	 * @return whether he talks to it: anybody when not strict, else only a member of the winning side that owns the seal
	 */
	public static boolean mayUse(boolean strict, int winner, int sealOwner, int cabal)
	{
		return !strict || ((winner != SevenSignsRules.CABAL_NULL) && (cabal == winner) && (cabal == sealOwner));
	}

	/**
	 * @param held the Ancient Adena the bot holds
	 * @param cost the Ancient Adena the exchange takes
	 * @return whether it can pay
	 */
	public static boolean canAfford(long held, long cost)
	{
		return (cost > 0L) && (held >= cost);
	}

	/**
	 * Whether an unsealing is worth doing: either the unsealed piece is an upgrade the bot wears and its cost is within what the bot may spend on gear, or
	 * it sells for more than it costs. The cost is the Ancient Adena at its price plus the sealed piece's sale price (the bot gives up selling it).
	 * @param gain what wearing the unsealed piece gains by the gear valuation (0 for none)
	 * @param aaCost the Ancient Adena the exchange takes
	 * @param aaPrice what one Ancient Adena is worth in adena
	 * @param sealedSell what the sealed piece sells for
	 * @param productSell what the unsealed piece sells for
	 * @param budget what the bot may spend on gear, counting the Ancient Adena and the sealed piece as the money they are
	 * @return whether it pays
	 */
	public static boolean pays(long gain, long aaCost, long aaPrice, long sealedSell, long productSell, long budget)
	{
		final long aaValue = aaCost * aaPrice;
		if (gain > 0L)
		{
			return (aaValue + sealedSell) <= budget;
		}
		return (productSell - sealedSell) > aaValue;
	}

	/**
	 * The Merchant sells to the bots only what the bot economy already wants, and only below its market price; anything else the bot skips.
	 * @param wanted whether the item is one the bot economy buys (shots, potions, recipes) or the gear plan asks for
	 * @param aaCost the Ancient Adena the exchange takes
	 * @param aaPrice what one Ancient Adena is worth in adena
	 * @param extra the adena worth of the other things it takes
	 * @param marketPrice the item's reference price
	 * @return whether buying it pays
	 */
	public static boolean merchantBuys(boolean wanted, long aaCost, long aaPrice, long extra, long marketPrice)
	{
		return wanted && ((aaCost * aaPrice) + extra) <= marketPrice;
	}
}
