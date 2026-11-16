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

import java.util.HashMap;
import java.util.Map;

/**
 * Bots augment their weapon with a Life Stone: which stone and gemstones an augmentation takes, whether the weapon is one
 * the bot expects to keep, and what the stones are worth keeping for. The server's own rules (what can be augmented, the
 * stone levels, the gemstone fee, the roll) come in through {@link Rules}, so the cold bot and the live character use the
 * same ones. Pure, so it is tested without a server.
 */
public final class Augments
{
	private Augments()
	{
	}

	/** The server's augmentation rules (RequestRefine and AugmentationData), as the bots need them. */
	public interface Rules
	{
		/** @return whether this weapon can be augmented (C grade or better, not shadow, hero or common...) */
		boolean augmentable(int weaponId);

		/** @return the player level a Life Stone needs, or 0 when the item is not a Life Stone */
		int stoneLevel(int itemId);

		/** @return the player level the Life Stone must need at least to refine this weapon (0 for a C grade weapon: any stone) */
		int minStoneLevel(int weaponId);

		/** @return the gemstone the weapon's fee is paid in */
		int gemstoneId(int weaponId);

		/** @return how many gemstones the weapon's fee takes */
		int gemstones(int weaponId);

		/** @return a new augmentation id rolled by the server's code for this stone on this weapon, or 0 when none could be rolled */
		int roll(int stoneId, int weaponId);

		/** @return the flat P.Atk, M.Atk, P.Def and M.Def the augmentation gives (what the cold fight model reads) */
		double[] bonus(int augmentId);

		/** @return what the augmentation gives, in a few words */
		String effect(int augmentId);
	}

	/**
	 * An augmentation to do.
	 * @param stoneId the Life Stone
	 * @param gemstoneId the gemstone of the fee
	 * @param gemstones how many gemstones the fee takes
	 */
	public record Plan(int stoneId, int gemstoneId, int gemstones)
	{
	}

	/**
	 * @param held what the bot holds
	 * @param level the bot's level
	 * @param weaponId the weapon to refine (its grade limits the stones: B level 52 or more, A 61, S 76)
	 * @param rules the server's rules
	 * @return the best Life Stone it can use (higher grade first, then higher level: the item ids run in that order), or 0
	 */
	public static int usableStone(Map<Integer, Long> held, int level, int weaponId, Rules rules)
	{
		int best = 0;
		for (Map.Entry<Integer, Long> entry : held.entrySet())
		{
			final int need = rules.stoneLevel(entry.getKey());
			if ((need > 0) && (need <= level) && (need >= rules.minStoneLevel(weaponId)) && (entry.getValue() > 0L) && (entry.getKey() > best))
			{
				best = entry.getKey();
			}
		}
		return best;
	}

	/**
	 * Whether a bot expects to keep its weapon, so augmenting it is not wasted: it is of the grade its level allows, that
	 * grade does not run out within the horizon, and it is not saving up for a better weapon.
	 * @param weaponGrade the weapon's grade (0 none to 5 S)
	 * @param allowedGrade the highest grade its level allows
	 * @param level its level
	 * @param nextGradeLevel the level the next grade opens at, or 0 at the top grade
	 * @param horizonLevels how many levels before a grade it looks ahead
	 * @param upgradeWished whether it is saving for another weapon
	 * @return whether it keeps the weapon
	 */
	public static boolean keeps(int weaponGrade, int allowedGrade, int level, int nextGradeLevel, int horizonLevels, boolean upgradeWished)
	{
		return !upgradeWished && (weaponGrade >= allowedGrade) && ((nextGradeLevel == 0) || ((nextGradeLevel - level) > horizonLevels));
	}

	/**
	 * What a bot holds back from selling for its next augmentation, and nothing more: the one Life Stone of its {@link #plan}
	 * and the gemstones of the fee it holds, and only when it can complete the plan, that is when it holds the whole fee or can
	 * pay for the gemstones it lacks. Otherwise the stones sell like other loot, so the stores stock them.
	 * shortcut: whether the town trader has the missing gemstones in stock is not asked (the keep has no town), so a bot that can
	 * pay but finds none keeps its stone and gemstones; upgrade by passing the stock when the keep knows the bot's town.
	 * @param weaponId the weapon it wears (0 for none)
	 * @param augmented whether that weapon is augmented
	 * @param held what it holds
	 * @param level its level
	 * @param rules the server's rules
	 * @param gemstonePrice what one gemstone of the fee costs it at the trader (0 when the trader does not sell it)
	 * @param budget the adena it may spend on the fee
	 * @return item id to how many it keeps
	 */
	public static Map<Integer, Long> keep(int weaponId, boolean augmented, Map<Integer, Long> held, int level, Rules rules, long gemstonePrice, long budget)
	{
		final Map<Integer, Long> keep = new HashMap<>();
		final Plan plan = plan(weaponId, augmented, held, level, rules);
		if (plan == null)
		{
			return keep;
		}
		final long have = held.getOrDefault(plan.gemstoneId(), 0L);
		final long missing = Math.max(0L, plan.gemstones() - have);
		if ((missing > 0L) && ((gemstonePrice <= 0L) || ((gemstonePrice * missing) > budget)))
		{
			return keep; // it cannot complete the plan: nothing is held back
		}
		keep.put(plan.stoneId(), 1L);
		if (have > 0L)
		{
			keep.put(plan.gemstoneId(), Math.min(have, plan.gemstones()));
		}
		return keep;
	}

	/**
	 * @param weaponId the weapon it wears
	 * @param augmented whether it is augmented already
	 * @param held what it holds
	 * @param level its level
	 * @param rules the server's rules
	 * @return the stone and fee to use, or null when the weapon cannot be augmented, already is, or the bot holds no usable stone
	 */
	public static Plan plan(int weaponId, boolean augmented, Map<Integer, Long> held, int level, Rules rules)
	{
		if ((weaponId <= 0) || augmented || !rules.augmentable(weaponId))
		{
			return null;
		}
		final int stone = usableStone(held, level, weaponId, rules);
		final int gem = rules.gemstoneId(weaponId);
		final int count = rules.gemstones(weaponId);
		return ((stone == 0) || (gem <= 0) || (count <= 0)) ? null : new Plan(stone, gem, count);
	}

	/**
	 * @param weaponId the weapon
	 * @param augmentWeapon the weapon the bot's augmentation was made on (0 for none)
	 * @param augmentId the augmentation id
	 * @param rules the server's rules
	 * @return the flat P.Atk, M.Atk, P.Def and M.Def the weapon's augmentation gives (zeros when it has none)
	 */
	public static double[] bonus(int weaponId, int augmentWeapon, int augmentId, Rules rules)
	{
		return ((weaponId <= 0) || (weaponId != augmentWeapon) || (augmentId == 0)) ? new double[4] : rules.bonus(augmentId);
	}

	/**
	 * Owner decision R12 (old L2J RequestRefine): a weapon takes a Life Stone of its grade or better: C any, B a level 52 stone or more, A 61 or more, S the level 76 stone.
	 * @param grade the weapon's grade name (CrystalType.name())
	 * @return the player level its Life Stone must need at least, 0 for no limit
	 */
	public static int minStonePlayerLevel(String grade)
	{
		switch (grade)
		{
			case "B":
			{
				return 52;
			}
			case "A":
			{
				return 61;
			}
			case "S":
			{
				return 76;
			}
			default:
			{
				return 0;
			}
		}
	}
}
