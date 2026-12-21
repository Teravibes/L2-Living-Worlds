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

import java.util.Locale;
import java.util.Random;

/**
 * A living bot's face, hair and sex (FPC-668), worked out from its name so it is the same every time: its character is made
 * with it, and its [Offline] stall figures wear it before it has a character. The Merchant is a woman, the owner's and
 * Zion's bots are men, the rest a coin toss. Pure: the standalone tests cover it.
 */
public final class BotLook
{
	private BotLook()
	{
	}

	/**
	 * @param name the bot's name (any case)
	 * @return {sex (1 a woman), face 0-2, hair style 0-4 (male) or 0-6 (female), hair color 0-3}, the order of the characters table and of a custom design
	 */
	public static int[] of(String name)
	{
		final String key = (name == null) ? "" : name.toLowerCase(Locale.ROOT);
		final Random random = new Random(0x5DEECE66DL ^ key.hashCode());
		final boolean coin = random.nextBoolean();
		final boolean female = ShotCrafting.MERCHANT.equalsIgnoreCase(key) || (!ColdSeedPlan.OWNER.equalsIgnoreCase(key) && !ColdSeedPlan.ZION.equalsIgnoreCase(key) && coin);
		return new int[]
		{
			female ? 1 : 0,
			random.nextInt(3),
			random.nextInt(female ? 7 : 5), // every hair style of that sex, as character creation allows (FPC-748)
			random.nextInt(4)
		};
	}
}
