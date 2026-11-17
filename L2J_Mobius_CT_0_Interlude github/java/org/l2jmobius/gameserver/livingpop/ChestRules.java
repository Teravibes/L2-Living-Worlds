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
import java.util.Map;
import java.util.function.IntToLongFunction;

/**
 * The rules a bot follows to open treasure chests, copied from the server (Chest, the OpenChest skill effect, skills 27, 2065 and 2229): which
 * chests are real boxes, which keys open them, the chance a key has on a chest of a level, what the dwarven Unlock skill costs in Thief Keys,
 * and whether an attempt pays. Pure (no game types), so the standalone test lane covers it.
 *
 * <p>A failed attempt costs the key and the chest (the server deletes it): there is no explosion and no damage, since the box only explodes
 * when it is attacked, and bots never attack one. A mimic (every other chest id) cannot be opened and is not modeled.
 */
public final class ChestRules
{
	// shortcut: the box ids are copied from Chest.BOXES (the server class cannot be linked from the pure lane), upgrade by reading them from the server.
	private static final int BOX_FIRST = 18265;
	private static final int BOX_LAST = 18298;

	/** The dwarven Unlock skill, whose casts spend Thief Keys and always open a box. */
	public static final int UNLOCK_SKILL = 27;
	/** The Thief Key the Unlock skill spends. */
	public static final int THIEF_KEY = 1661;
	/** The Chest Key grades 8 to 1 (skill 2065, level 1 to 8), which open a box at 60% on the chest's grade. */
	public static final int BOX_KEY_FIRST = 5197;
	/** The Deluxe Chest Key grades 1 to 8 (skill 2229, level 1 to 8), which open a box at 100% on the chest's grade. */
	public static final int DELUXE_KEY_FIRST = 6665;
	private static final int KEY_GRADES = 8;
	private static final int BOX_KEY_SKILL = 2065;
	private static final int DELUXE_KEY_SKILL = 2229;
	/** What every grade off the chest's costs a key (OpenChest: 40 points). */
	private static final int GRADE_PENALTY = 40;
	/** Thief Keys one Unlock cast spends, by skill level 1 to 14 (skill 27's itemConsumeCount). */
	private static final int[] UNLOCK_KEYS =
	{
		2,
		2,
		3,
		3,
		4,
		5,
		6,
		7,
		8,
		10,
		11,
		13,
		15,
		17
	};
	/**
	 * Chests a bot can find in an hour at the most, however many spawn near its spot.
	 * shortcut: a flat reach for a bot that also hunts, upgrade by walking the cold bot to each chest spawn.
	 */
	public static final double MEET_PER_HOUR = 6.0;

	/** Every key item a bot opens a box with (the Unlock skill spends {@link #THIEF_KEY} instead). */
	public static final List<Integer> KEY_ITEMS = List.of(5197, 5198, 5199, 5200, 5201, 5202, 5203, 5204, 6665, 6666, 6667, 6668, 6669, 6670, 6671, 6672);
	/** Every item a bot carries for chests: the keys and the Thief Key. */
	public static final List<Integer> CARRIED = List.of(5197, 5198, 5199, 5200, 5201, 5202, 5203, 5204, 6665, 6666, 6667, 6668, 6669, 6670, 6671, 6672, THIEF_KEY);

	private ChestRules()
	{
	}

	/** @return whether the chest id is a real box (openable), not a mimic */
	public static boolean isBox(int npcId)
	{
		return (npcId >= BOX_FIRST) && (npcId <= BOX_LAST);
	}

	/** @return the skill an item key casts (2065 or 2229), or 0 when the item is no key */
	public static int skillOf(int itemId)
	{
		if ((itemId >= BOX_KEY_FIRST) && (itemId < (BOX_KEY_FIRST + KEY_GRADES)))
		{
			return BOX_KEY_SKILL;
		}
		return ((itemId >= DELUXE_KEY_FIRST) && (itemId < (DELUXE_KEY_FIRST + KEY_GRADES))) ? DELUXE_KEY_SKILL : 0;
	}

	/** @return the level of the key's skill (1 to 8: the grade it fits is that level times 10, minus 1), or 0 when the item is no key */
	public static int levelOf(int itemId)
	{
		return switch (skillOf(itemId))
		{
			case BOX_KEY_SKILL -> (itemId - BOX_KEY_FIRST) + 1;
			case DELUXE_KEY_SKILL -> (itemId - DELUXE_KEY_FIRST) + 1;
			default -> 0;
		};
	}

	/**
	 * The server's chance (OpenChest) for a key or the Unlock skill on a box.
	 * @param skillId the skill (2065 box key, 2229 deluxe key, anything else is an Unlock skill)
	 * @param skillLevel the key's skill level (not read for Unlock)
	 * @param chestLevel the chest's level
	 * @return the chance in percent, 0 to 100
	 */
	public static int openChance(int skillId, int skillLevel, int chestLevel)
	{
		if ((skillId != BOX_KEY_SKILL) && (skillId != DELUXE_KEY_SKILL))
		{
			return 100;
		}
		final int off = Math.abs((chestLevel / 10) - skillLevel);
		return Math.max(0, ((skillId == BOX_KEY_SKILL) ? 60 : 100) - (off * GRADE_PENALTY));
	}

	/** @return the chance in percent a key item has on a chest of this level (0 for an item that is no key) */
	public static int openChanceOf(int itemId, int chestLevel)
	{
		return (skillOf(itemId) == 0) ? 0 : openChance(skillOf(itemId), levelOf(itemId), chestLevel);
	}

	/** @return the Thief Keys one cast of the Unlock skill at this level spends (0 when the level is unknown) */
	public static int unlockKeys(int unlockLevel)
	{
		return ((unlockLevel < 1) || (unlockLevel > UNLOCK_KEYS.length)) ? 0 : UNLOCK_KEYS[unlockLevel - 1];
	}

	private static volatile boolean _enabled = true; // module.ini BotTreasureChests

	/** @param on module.ini BotTreasureChests: whether bots open treasure chests (off: no cold or hot opening, no keys wanted or kept) */
	public static void setEnabled(boolean on)
	{
		_enabled = on;
	}

	/** @return whether bots open treasure chests */
	public static boolean enabled()
	{
		return _enabled;
	}

	/**
	 * Whether a bot holds on to a chest item instead of selling it: a key that fits the chests of the level it hunts at (its grade within one of
	 * the level's), and Thief Keys when it knows Unlock.
	 * @param itemId the item
	 * @param botLevel the bot's level
	 * @param unlockLevel the level of Unlock it knows (0 for none)
	 */
	public static boolean keeps(int itemId, int botLevel, int unlockLevel)
	{
		if (!_enabled)
		{
			return false;
		}
		if (itemId == THIEF_KEY)
		{
			return unlockLevel > 0;
		}
		return (levelOf(itemId) > 0) && (Math.abs((botLevel / 10) - levelOf(itemId)) <= 1);
	}

	/**
	 * Whether an attempt pays: the chance of the loot is worth more than the key it spends.
	 * @param chancePercent the chance the key opens the chest, in percent
	 * @param loot what the chest gives when it opens, in adena
	 * @param keyCost what the key spent is worth (its shop price)
	 */
	public static boolean pays(int chancePercent, double loot, long keyCost)
	{
		return profit(chancePercent, loot, keyCost) > 0.0;
	}

	/** @return the adena an attempt leaves on average: the loot times the chance, less the key */
	public static double profit(int chancePercent, double loot, long keyCost)
	{
		return ((chancePercent / 100.0) * loot) - keyCost;
	}

	/**
	 * A way into a chest.
	 * @param itemId the item spent (a key, or the Thief Key for Unlock)
	 * @param count how many of it
	 * @param chance the chance in percent that it opens the chest
	 */
	public record Way(int itemId, int count, int chance)
	{
	}

	/**
	 * The way into a chest that leaves the most adena, if any pays: each key it holds (one spent) and the Unlock skill (its Thief Keys spent).
	 * @param held the items it holds (item id to count)
	 * @param chestLevel the chest's level
	 * @param unlockLevel the level of Unlock it knows (0 for none)
	 * @param loot what the chest gives when it opens, in adena
	 * @param price what one of an item spent is worth to it (a key it would sell: the vendor's price; the Thief Key: the shop's)
	 * @return the best way, or null when it holds none or none pays
	 */
	public static Way best(Map<Integer, Long> held, int chestLevel, int unlockLevel, double loot, IntToLongFunction price)
	{
		Way best = null;
		double bestProfit = 0.0;
		for (int item : KEY_ITEMS)
		{
			final int chance = openChanceOf(item, chestLevel);
			final double profit = held.getOrDefault(item, 0L) > 0L ? profit(chance, loot, price.applyAsLong(item)) : 0.0;
			if (profit > bestProfit)
			{
				bestProfit = profit;
				best = new Way(item, 1, chance);
			}
		}
		final int cost = unlockKeys(unlockLevel);
		if ((cost > 0) && (held.getOrDefault(THIEF_KEY, 0L) >= cost) && (profit(100, loot, cost * price.applyAsLong(THIEF_KEY)) > bestProfit))
		{
			best = new Way(THIEF_KEY, cost, 100);
		}
		return best;
	}

	/**
	 * @param spawned how many chests of a kind live near the bot's spots
	 * @param respawnSec the seconds one takes to come back after it is opened
	 * @param hours the span the bot hunted
	 * @return how many of them it comes across in the span on average: each spawn once a respawn, at most {@link #MEET_PER_HOUR} an hour
	 */
	public static double met(int spawned, long respawnSec, double hours)
	{
		if ((spawned <= 0) || (respawnSec <= 0L) || (hours <= 0.0))
		{
			return 0.0;
		}
		return Math.min(MEET_PER_HOUR, (spawned * 3600.0) / respawnSec) * hours;
	}
}
