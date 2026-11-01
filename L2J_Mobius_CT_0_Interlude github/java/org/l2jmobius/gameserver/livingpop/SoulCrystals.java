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

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.IntToDoubleFunction;

/**
 * Weapon special abilities for the bots, by the stock rules: a soul crystal from Q350 (Enhance Your Weapon) absorbs souls
 * as its holder kills (LevelUpCrystalData: which monsters raise which stages, at what chance), and a blacksmith puts a
 * crystal of the exact stage, gemstones and adena into a weapon to make its special ability version (the blacksmiths'
 * multisell). A bot picks the crystal colour of the ability its role wants most on its weapon ({@link #FIGHTER_EFFECTS},
 * {@link #MAGE_EFFECTS}), levels it to the stage its weapon needs, and has it put in. Pure (no game types): the recipes come
 * from the manager ({@link #setRecipes}).
 */
public final class SoulCrystals
{
	public static final int RED = 0;
	public static final int GREEN = 1;
	public static final int BLUE = 2;
	/** The level Q350 takes (Q00350_EnhanceYourWeapon.MIN_LEVEL). */
	public static final int QUEST_LEVEL = 40;
	/** The highest crystal stage the regular blacksmiths' lists take (multisell 1005: C and B abilities, stages 5 to 10). */
	public static final int BLACKSMITH_STAGE = 10;

	/** The crystals by colour and stage (LevelUpCrystalData.xml: red, green, blue, stages 0 to 13). */
	private static final int[][] CHAIN =
	{
		{ 4629, 4630, 4631, 4632, 4633, 4634, 4635, 4636, 4637, 4638, 4639, 5577, 5580, 5908 },
		{ 4640, 4641, 4642, 4643, 4644, 4645, 4646, 4647, 4648, 4649, 4650, 5578, 5581, 5911 },
		{ 4651, 4652, 4653, 4654, 4655, 4656, 4657, 4658, 4659, 4660, 4661, 5579, 5582, 5914 }
	};
	private static final Map<Integer, int[]> BY_ITEM = new HashMap<>(); // item id to {colour, stage}
	static
	{
		for (int color = 0; color < CHAIN.length; color++)
		{
			for (int stage = 0; stage < CHAIN[color].length; stage++)
			{
				BY_ITEM.put(CHAIN[color][stage], new int[] { color, stage });
			}
		}
	}

	/** MANUAL: the abilities a fighter wants most, best first (what players mostly put in). */
	static final List<String> FIGHTER_EFFECTS = List.of("Haste", "Focus", "Critical Damage", "Health", "Anger", "Guidance", "Rsk. Haste", "Critical Anger", "Back Blow", "Towering Blow", "Wide Blow", "Rsk. Focus", "Critical Bleed", "Critical Poison", "Critical Stun", "Critical Drain", "Evasion", "Rsk. Evasion", "Light", "Cheap Shot");
	/** MANUAL: the abilities a mage wants most, best first. */
	static final List<String> MAGE_EFFECTS = List.of("Acumen", "Empower", "M. Atk.", "Magic Power", "Mana Up", "Conversion", "Magic Regeneration", "Magic Focus", "Magic Hold", "Magic Weakness", "Magic Poison", "Magic Silence", "Magic Chaos", "Magic Paralyze", "Magic Shield", "Mental Shield", "Blessed Body", "Quick Recovery", "Light");

	/**
	 * A blacksmith's special ability recipe: the weapon, the crystal (colour and exact stage), the gemstones and the adena, and the weapon it makes.
	 * @param effect the ability's name (the product's name after " - ")
	 */
	public record Recipe(int weaponId, int color, int stage, int gemId, long gems, long adena, int productId, String effect)
	{
	}

	private static volatile Map<Integer, List<Recipe>> _recipes = Map.of();
	private static volatile java.util.Set<Integer> _products = java.util.Set.of();

	private SoulCrystals()
	{
	}

	/** @param recipes every recipe the blacksmiths know (the manager reads them from the multisell lists) */
	public static void setRecipes(List<Recipe> recipes)
	{
		final Map<Integer, List<Recipe>> byWeapon = new HashMap<>();
		final java.util.Set<Integer> products = new java.util.HashSet<>();
		for (Recipe recipe : recipes)
		{
			if (recipe.stage() > BLACKSMITH_STAGE)
			{
				continue; // Mammon's blacksmith's A and S abilities (raid boss souls)
			}
			byWeapon.computeIfAbsent(recipe.weaponId(), k -> new ArrayList<>()).add(recipe);
			products.add(recipe.productId());
		}
		_recipes = byWeapon;
		_products = products;
	}

	/** @return the recipes for a weapon (empty when it takes no ability, or has one already) */
	public static List<Recipe> recipes(int weaponId)
	{
		return _recipes.getOrDefault(weaponId, List.of());
	}

	/** @return whether the weapon is a special ability version */
	public static boolean hasAbility(int weaponId)
	{
		return _products.contains(weaponId);
	}

	/** @return the crystal item of a colour and stage, or 0 */
	public static int item(int color, int stage)
	{
		return ((color < 0) || (color >= CHAIN.length) || (stage < 0) || (stage >= CHAIN[color].length)) ? 0 : CHAIN[color][stage];
	}

	/** @return {colour, stage} of a soul crystal, or null when the item is none */
	public static int[] of(int itemId)
	{
		final int[] found = BY_ITEM.get(itemId);
		return (found == null) ? null : found.clone();
	}

	/** @return how much a role wants an ability (lower is better; one it does not list comes last) */
	private static int rank(String effect, boolean mage)
	{
		final List<String> order = mage ? MAGE_EFFECTS : FIGHTER_EFFECTS;
		final int at = order.indexOf(effect);
		return (at < 0) ? order.size() : at;
	}

	/**
	 * @param recipes the recipes for its weapon
	 * @param mage whether its damage is magic
	 * @param color the crystal colour it holds, or -1 for any
	 * @return the recipe it wants most (of that colour), or null
	 */
	public static Recipe best(List<Recipe> recipes, boolean mage, int color)
	{
		Recipe best = null;
		for (Recipe recipe : recipes)
		{
			if (((color < 0) || (recipe.color() == color)) && ((best == null) || (rank(recipe.effect(), mage) < rank(best.effect(), mage))))
			{
				best = recipe;
			}
		}
		return best;
	}

	/**
	 * Levels a crystal over a hunting span, kill by kill as the stock quest does (Q350.levelCrystal: each kill of a monster that takes the stage
	 * raises it at the monster's chance); it stops at the target stage.
	 * @param stage its stage now
	 * @param target the stage it levels to (the one its weapon's recipe takes)
	 * @param kills the kills of the span (a fraction is rolled)
	 * @param chanceAt the chance a kill in its zone raises a stage (0 when none of its monsters takes it)
	 * @param dice the dice
	 * @return its stage after the span
	 */
	public static int levelUp(int stage, int target, double kills, IntToDoubleFunction chanceAt, Random dice)
	{
		long left = (long) Math.floor(Math.max(0.0, kills));
		if (dice.nextDouble() < (kills - Math.floor(kills)))
		{
			left++;
		}
		int now = stage;
		while ((left > 0) && (now < target))
		{
			final double p = Math.min(1.0, chanceAt.applyAsDouble(now));
			if (p <= 0.0)
			{
				break;
			}
			// The kills until the next success: geometric (the same odds as rolling each kill).
			final long needed = (p >= 1.0) ? 1L : (long) Math.ceil(Math.log(1.0 - dice.nextDouble()) / Math.log(1.0 - p));
			if (needed > left)
			{
				break;
			}
			left -= Math.max(1L, needed);
			now++;
		}
		return now;
	}
}
