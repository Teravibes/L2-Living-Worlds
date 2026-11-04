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
 * Enchanting for the bots, by the stock rules: the scrolls (EnchantItemData.xml), the odds (EnchantItemGroups.xml: sure up
 * to +3, +4 for a full-body armor, then 66 in 100), what a failure does (a normal scroll crystallizes the item, a blessed one
 * sets it back to +0) and what an enchant gives (FuncEnchant: weapons P.Atk and M.Atk by grade and type, armor and jewelry
 * +1 P.Def or M.Def a level, +3 a level above +3). How far a bot goes, as players did: every bot to the safe level; past
 * it with blessed scrolls up to {@link #BLESSED_TARGET}; with normal scrolls only a gambler ({@link #gambler}), only on its
 * weapon, up to {@link #GAMBLE_TARGET}, and only while it could buy the weapon again. Pure (no game types).
 */
public final class Enchanting
{
	/** The stock safe levels (EnchantItemGroups.xml: 100% from 0 to 2, 0 to 3 for full-body armor). */
	public static final int SAFE = 3;
	public static final int SAFE_FULL_BODY = 4;
	/** The stock chance past the safe level, up to +15 (EnchantItemGroups.xml). */
	public static final double OVER_CHANCE = 0.66;
	/** From this level on the stock odds are 0 (EnchantItemGroups.xml: 16 and up). */
	public static final int MAX = 16;
	/** MANUAL: how far a bot takes a piece with blessed scrolls (a failure only sets it back to +0). */
	public static final int BLESSED_TARGET = 6;
	/** MANUAL: how far a gambler takes its weapon with normal scrolls. */
	public static final int GAMBLE_TARGET = 5;
	/** MANUAL: the share of bots that risk their weapon past the safe level. */
	private static final double GAMBLER_SHARE = 0.05; // few: past the safe level a failure destroys the weapon, a heavy loss on a low rate server

	/** An enchant scroll: the grade it works on (1 D to 5 S), weapon or armor (armor scrolls do jewelry too), blessed or not. */
	public record Scroll(int itemId, int grade, boolean weapon, boolean blessed)
	{
	}

	private static final Map<Integer, Scroll> SCROLLS = new HashMap<>();
	static
	{
		final int[] weapon = { 955, 951, 947, 729, 959 }; // D, C, B, A, S
		final int[] armor = { 956, 952, 948, 730, 960 };
		final int[] blessedWeapon = { 6575, 6573, 6571, 6569, 6577 };
		final int[] blessedArmor = { 6576, 6574, 6572, 6570, 6578 };
		for (int i = 0; i < 5; i++)
		{
			SCROLLS.put(weapon[i], new Scroll(weapon[i], i + 1, true, false));
			SCROLLS.put(armor[i], new Scroll(armor[i], i + 1, false, false));
			SCROLLS.put(blessedWeapon[i], new Scroll(blessedWeapon[i], i + 1, true, true));
			SCROLLS.put(blessedArmor[i], new Scroll(blessedArmor[i], i + 1, false, true));
		}
	}

	private Enchanting()
	{
	}

	/** @return the scroll, or null when the item is none */
	public static Scroll scroll(int itemId)
	{
		return SCROLLS.get(itemId);
	}

	/** @return the normal (not blessed) scroll of a grade (1 D to 5 S) for a weapon or for armor and jewelry, or 0 */
	public static int normalScroll(int grade, boolean weapon)
	{
		for (Scroll scroll : SCROLLS.values())
		{
			if ((scroll.grade() == grade) && (scroll.weapon() == weapon) && !scroll.blessed())
			{
				return scroll.itemId();
			}
		}
		return 0;
	}

	/** @return every enchant scroll by item id */
	public static Map<Integer, Scroll> scrolls()
	{
		return Map.copyOf(SCROLLS);
	}

	/** @return the highest level a scroll takes the piece to with no risk */
	public static int safe(boolean fullBody)
	{
		return fullBody ? SAFE_FULL_BODY : SAFE;
	}

	/** @return the chance a scroll takes the piece from {@code current} to the next level */
	public static double chance(int current, boolean fullBody)
	{
		if (current >= MAX)
		{
			return 0.0;
		}
		return (current < safe(fullBody)) ? 1.0 : OVER_CHANCE;
	}

	/** @return whether a bot is one that risks its weapon past the safe level (a stable roll from its id) */
	public static boolean gambler(long botId)
	{
		long h = (botId ^ 0x3C6EF372FE94F82BL) * 0x9E3779B97F4A7C15L;
		h ^= (h >>> 29);
		return ((h >>> 11) / (double) (1L << 53)) < GAMBLER_SHARE;
	}

	/**
	 * @param scroll the scroll it would read
	 * @param onWeapon whether the piece is its weapon
	 * @param fullBody whether the piece is a full-body armor
	 * @param gambler whether the bot gambles
	 * @param affordsLoss whether it could buy the piece again if it broke
	 * @return the level the bot takes the piece to with this scroll (it reads no scroll on a piece at or above it)
	 */
	public static int target(Scroll scroll, boolean onWeapon, boolean fullBody, boolean gambler, boolean affordsLoss)
	{
		if (scroll.blessed())
		{
			return BLESSED_TARGET;
		}
		if (onWeapon && gambler && affordsLoss)
		{
			return GAMBLE_TARGET;
		}
		return safe(fullBody);
	}

	/** @return {safe part, part past +3} of an enchant level, as FuncEnchant splits it */
	private static int[] split(int level)
	{
		final int enchant = Math.max(0, level);
		return new int[] { Math.min(3, enchant), Math.max(0, enchant - 3) };
	}

	/**
	 * @param grade the weapon's grade (0 no grade to 5 S)
	 * @param twoHanded whether it takes both hands (bows too)
	 * @param bow whether it is a bow
	 * @param level its enchant
	 * @return the P.Atk the enchant adds (FuncEnchant)
	 */
	public static int pAtkBonus(int grade, boolean twoHanded, boolean bow, int level)
	{
		final int[] s = split(level);
		final int per;
		if (grade <= 1)
		{
			per = bow ? 4 : 2;
		}
		else if (grade <= 3)
		{
			per = !twoHanded ? 3 : bow ? 6 : 4;
		}
		else if (grade == 4)
		{
			per = !twoHanded ? 4 : bow ? 8 : 5;
		}
		else
		{
			per = !twoHanded ? 5 : bow ? 10 : 6;
		}
		return (per * s[0]) + (2 * per * s[1]);
	}

	/** @return the M.Atk the enchant adds to a weapon (FuncEnchant: 2 a level for no grade and D, 3 for C to A, 4 for S; double past +3) */
	public static int mAtkBonus(int grade, int level)
	{
		final int[] s = split(level);
		final int per = (grade <= 1) ? 2 : (grade <= 4) ? 3 : 4;
		return (per * s[0]) + (2 * per * s[1]);
	}

	/** @return the piece as its enchant makes it (its P.Atk and M.Atk for a weapon, P.Def for armor, M.Def for jewelry) */
	public static LivingGear.Piece boost(LivingGear.Piece piece, int level)
	{
		if ((piece == null) || (level <= 0))
		{
			return piece;
		}
		switch (piece.kind())
		{
			case WEAPON:
			{
				return new LivingGear.Piece(piece.itemId(), piece.name(), piece.kind(), piece.grade(), piece.type(), piece.magic(), piece.twoHanded(), piece.fullBody(), piece.pAtk() + pAtkBonus(piece.grade(), piece.twoHanded(), "BOW".equals(piece.type()), level), piece.mAtk() + mAtkBonus(piece.grade(), level), piece.pDef(), piece.mDef(), piece.sellPrice());
			}
			case SHIELD:
			{
				return piece; // FuncEnchant has no shield defence case: a shield's enchant adds nothing
			}
			case NECK:
			case EAR:
			case RING:
			{
				return new LivingGear.Piece(piece.itemId(), piece.name(), piece.kind(), piece.grade(), piece.type(), piece.magic(), piece.twoHanded(), piece.fullBody(), piece.pAtk(), piece.mAtk(), piece.pDef(), piece.mDef() + defBonus(level), piece.sellPrice());
			}
			default:
			{
				return new LivingGear.Piece(piece.itemId(), piece.name(), piece.kind(), piece.grade(), piece.type(), piece.magic(), piece.twoHanded(), piece.fullBody(), piece.pAtk(), piece.mAtk(), piece.pDef() + defBonus(level), piece.mDef(), piece.sellPrice());
			}
		}
	}

	/** @return the P.Def (armor) or M.Def (jewelry) the enchant adds (FuncEnchant: 1 a level, 3 a level past +3) */
	public static int defBonus(int level)
	{
		final int[] s = split(level);
		return s[0] + (3 * s[1]);
	}
}
