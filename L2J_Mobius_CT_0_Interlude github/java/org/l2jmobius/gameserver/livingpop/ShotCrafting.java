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

import java.util.List;

/**
 * The shot recipes a Merchant crafts (D to S grade soulshots and blessed spiritshots): what each makes, what it
 * takes, what that costs and the lowest price the Merchant sells at. The ingredient counts come from Recipes.xml.
 * Pure (no game types), so the standalone test lane covers it.
 */
public final class ShotCrafting
{
	/** Which ore a recipe takes. */
	public enum Ore
	{
		SOUL,
		SPIRIT
	}

	/**
	 * @param recipeItemId the recipe item a bot buys and learns
	 * @param shotItemId the shot it makes
	 * @param perCraft shots one craft makes
	 * @param ore the ore it takes
	 * @param oreCount ore per craft
	 * @param grade the grade of the shot and of its crystals (1 D to 5 S)
	 * @param crystals crystals per craft
	 * @param minLevel the lowest level that can craft it
	 * @param saleTown where the Merchant sells it
	 */
	public record Recipe(int recipeItemId, int shotItemId, int perCraft, Ore ore, int oreCount, int grade, int crystals, int minLevel, String saleTown)
	{
		/** @return whether this is a blessed spiritshot recipe */
		public boolean blessed()
		{
			return ore == Ore.SPIRIT;
		}

		/** @return the name of the phantom that sells this shot */
		public String shopName()
		{
			return (grade >= 2) ? C_SHOP : D_SHOP; // Giran's shop sells C and better
		}
	}

	/**
	 * What the materials cost, per piece. Crystals are valued at what it costs to produce them, never at the vendor value.
	 * @param soulOre a Soul Ore
	 * @param spiritOre a Spirit Ore
	 * @param dCrystal a D crystal
	 * @param cCrystal a C crystal
	 * @param bCrystal a B crystal
	 * @param aCrystal an A crystal
	 * @param sCrystal an S crystal
	 */
	public record Prices(long soulOre, long spiritOre, long dCrystal, long cCrystal, long bCrystal, long aCrystal, long sCrystal)
	{
		/**
		 * Giran's ore prices with its 10% tax, and the crystals at their production cost: the cheapest gear of the grade per
		 * crystal it breaks into, with the 10% tax (B 5,802, A 11,630, S 20,000 a crystal before tax).
		 */
		public static Prices standard()
		{
			return new Prices(275L, 440L, 596L, 2799L, 6382L, 12793L, 22000L);
		}

		/** @return what a crystal of this grade costs (1 D to 5 S) */
		public long crystal(int grade)
		{
			return switch (grade)
			{
				case 1 -> dCrystal;
				case 2 -> cCrystal;
				case 3 -> bCrystal;
				case 4 -> aCrystal;
				default -> sCrystal;
			};
		}
	}

	/** The Merchant starts on the D recipes at level 20 (Create Item 2) and takes on the C ones at level 40 (Warsmith). */
	public static final int D_LEVEL = 20;
	public static final int C_LEVEL = 40;
	/** B, A and S recipes take Create Item 6, 7 and 8 (Recipes.xml), learned at levels 49, 55 and 62. */
	public static final int B_LEVEL = 49;
	public static final int A_LEVEL = 55;
	public static final int S_LEVEL = 62;

	/** The Merchant's character name: the one dwarf that crafts. */
	public static final String MERCHANT = "Sateya";
	/** Her title in the world. */
	public static final String MERCHANT_TITLE = "The Merchant";
	/** The phantom that sells the D shots in Gludio and the one that sells the C shots in Giran. */
	public static final String D_SHOP = "SatDShots";
	public static final String C_SHOP = "SatCShots";

	public static final List<Recipe> RECIPES = List.of(
		// Order matters: a bot's learned recipes are saved as bits by position, so new recipes only go at the end.
		new Recipe(1804, 1463, 156, Ore.SOUL, 3, 1, 1, D_LEVEL, "Gludio"), // Soulshot D
		new Recipe(1805, 1464, 476, Ore.SOUL, 15, 2, 1, C_LEVEL, "Giran"), // Soulshot C
		new Recipe(3953, 3948, 100, Ore.SPIRIT, 8, 1, 2, D_LEVEL, "Gludio"), // Blessed Spiritshot D
		new Recipe(3954, 3949, 200, Ore.SPIRIT, 30, 2, 2, C_LEVEL, "Giran"), // Blessed Spiritshot C
		new Recipe(1806, 1465, 450, Ore.SOUL, 54, 3, 1, B_LEVEL, "Giran"), // Soulshot B
		new Recipe(1807, 1466, 300, Ore.SOUL, 36, 4, 1, A_LEVEL, "Giran"), // Soulshot A
		new Recipe(1808, 1467, 350, Ore.SOUL, 40, 5, 1, S_LEVEL, "Giran"), // Soulshot S
		new Recipe(3955, 3950, 100, Ore.SPIRIT, 16, 3, 2, B_LEVEL, "Giran"), // Blessed Spiritshot B
		new Recipe(3956, 3951, 200, Ore.SPIRIT, 70, 4, 2, A_LEVEL, "Giran"), // Blessed Spiritshot A
		new Recipe(3957, 3952, 200, Ore.SPIRIT, 50, 5, 2, S_LEVEL, "Giran")); // Blessed Spiritshot S

	private ShotCrafting()
	{
	}

	/** @return the recipe with this recipe item id, or null */
	public static Recipe byRecipe(int recipeItemId)
	{
		for (Recipe recipe : RECIPES)
		{
			if (recipe.recipeItemId() == recipeItemId)
			{
				return recipe;
			}
		}
		return null;
	}

	/** @return the recipe that makes this shot, or null */
	public static Recipe byShot(int shotItemId)
	{
		for (Recipe recipe : RECIPES)
		{
			if (recipe.shotItemId() == shotItemId)
			{
				return recipe;
			}
		}
		return null;
	}

	/** @return the adena the materials of one craft cost */
	public static long craftCost(Recipe recipe, Prices prices)
	{
		final long ore = recipe.oreCount() * ((recipe.ore() == Ore.SOUL) ? prices.soulOre() : prices.spiritOre());
		return ore + (recipe.crystals() * prices.crystal(recipe.grade()));
	}

	/** @return the adena one shot costs to make */
	public static double unitCost(Recipe recipe, Prices prices)
	{
		return craftCost(recipe, prices) / (double) recipe.perCraft();
	}

	/** @return the lowest price the Merchant sells one shot at: its cost plus 1 adena, rounded up to a whole adena */
	public static long floorPrice(Recipe recipe, Prices prices)
	{
		return (long) Math.ceil(unitCost(recipe, prices) + 1.0);
	}

	/** @return bit of a recipe in the set of recipes a bot has learned */
	public static int bit(Recipe recipe)
	{
		return 1 << RECIPES.indexOf(recipe);
	}
}
