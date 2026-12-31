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

import java.util.Set;

/**
 * The real items a living bot buys at the grocer, by level and gear: the healing potion a player of that level buys, the
 * soulshot or spiritshot grade its weapon fires (same grade thresholds as the phantom gear: D 20, C 40, B 52, A 61,
 * S 76), and the Scroll of Escape. Pure.
 */
public final class LivingSupplies
{
	public static final int SCROLL_OF_ESCAPE = 736;
	public static final int LESSER_HEALING_POTION = 1060;
	public static final int HEALING_POTION = 1061;

	private static final int[] SOULSHOT_BY_GRADE =
	{
		1835, // no grade
		1463, // D
		1464, // C
		1465, // B
		1466, // A
		1467, // S
	};

	private static final int[] BLESSED_SPIRITSHOT_BY_GRADE =
	{
		3947, // no grade
		3948, // D
		3949, // C
		3950, // B
		3951, // A
		3952, // S
	};

	private static final int[] SPIRITSHOT_BY_GRADE =
	{
		2509, // no grade
		2510, // D
		2511, // C
		2512, // B
		2513, // A
		2514, // S
	};

	/** How many shot grades there are (no grade, D, C, B, A, S). */
	public static final int GRADES = SOULSHOT_BY_GRADE.length;

	/** The shot grades' names, in grade order. */
	public static final String[] GRADE_NAMES =
	{
		"none",
		"D",
		"C",
		"B",
		"A",
		"S"
	};

	/**
	 * @param grade 0 (no grade) to 5 (S)
	 * @return the soulshot, spiritshot and blessed spiritshot item ids of that grade
	 */
	public static int[] shotItems(int grade)
	{
		return new int[]
		{
			SOULSHOT_BY_GRADE[grade],
			SPIRITSHOT_BY_GRADE[grade],
			BLESSED_SPIRITSHOT_BY_GRADE[grade]
		};
	}

	// Class ids (Interlude) by how many potions the role carries, following L2Solo: tanks take the most, casters, archers
	// and healers the fewest (they rest for mana and fight from range). Everyone else is melee.
	private static final Set<Integer> TANKS = Set.of(4, 5, 6, 19, 20, 32, 33, 90, 91, 99, 106);
	// Every mystic class (mages, summoners, healers, buffers): they fire spiritshots, not soulshots.
	private static final Set<Integer> MYSTICS = Set.of(10, 11, 12, 13, 14, 15, 16, 17, 25, 26, 27, 28, 29, 30, 38, 39, 40, 41, 42, 43, 49, 50, 51, 52, 94, 95, 96, 97, 98, 103, 104, 105, 110, 111, 112, 115, 116);
	private static final Set<Integer> ARCHERS = Set.of(9, 24, 37, 92, 102, 109);

	private LivingSupplies()
	{
	}

	/**
	 * How many healing potions a bot of this class carries, scaled from the melee stock: tanks half again as many
	 * (L2Solo: 12 against 8), casters, archers and healers half as many (L2Solo: 4).
	 * @param classId the bot's class id
	 * @param meleeStock the configured stock for a melee fighter
	 * @return the stock for this class
	 */
	public static int potionStockFor(int classId, int meleeStock)
	{
		if (TANKS.contains(classId))
		{
			return (int) Math.round(meleeStock * 1.5);
		}
		if (isLight(classId))
		{
			return (meleeStock <= 0) ? 0 : Math.max(1, meleeStock / 2);
		}
		return meleeStock;
	}

	/**
	 * How much of a span a stock of shots or potions lasts: the stock over what the span uses at the rate, 0 to 1. A stock used at no rate
	 * is never short (1); a span with no length counts the stock as there or not.
	 * @param stock the count held
	 * @param perHour the count used an hour
	 * @param hours the length of the span
	 * @return the share of the span it covers
	 */
	public static double coverage(long stock, double perHour, double hours)
	{
		if (perHour <= 0.0)
		{
			return 1.0;
		}
		if (hours <= 0.0)
		{
			return (stock > 0L) ? 1.0 : 0.0;
		}
		return Math.max(0.0, Math.min(1.0, stock / (perHour * hours)));
	}

	/**
	 * How fast a bot of this class drinks potions while cold, against a melee fighter: in step with the stock it carries
	 * (see {@link #potionStockFor}), as tanks take the most hits and casters and archers fight from range.
	 * @param classId the bot's class id
	 * @return the factor for the configured potions per hour
	 */
	public static double potionUseFactor(int classId)
	{
		if (TANKS.contains(classId))
		{
			return 1.5;
		}
		return isLight(classId) ? 0.5 : 1.0;
	}

	/**
	 * @param classId a class id
	 * @return whether the class is a tank (knights and their successors)
	 */
	public static boolean isTank(int classId)
	{
		return TANKS.contains(classId);
	}

	/**
	 * @param classId a class id
	 * @return whether the class is a caster or an archer (lightly armored)
	 */
	public static boolean isLight(int classId)
	{
		return MYSTICS.contains(classId) || ARCHERS.contains(classId);
	}

	/**
	 * @param classId a class id
	 * @return whether the class is a mystic (mages, summoners, healers, buffers), which fires spiritshots
	 */
	public static boolean isMystic(int classId)
	{
		return MYSTICS.contains(classId);
	}

	/**
	 * @param classId a class id
	 * @return whether the class calls servitors (PlayerClass isSummoner: Warlock, Elemental Summoner, Phantom Summoner and their successors)
	 */
	public static boolean isSummoner(int classId)
	{
		return (classId == 14) || (classId == 28) || (classId == 41) || (classId == 96) || (classId == 104) || (classId == 111);
	}

	/**
	 * @param classId a class id
	 * @return whether the class spoils its kills (Dwarven Fighter, which learns Spoil at 10, Scavenger, Bounty Hunter and Fortune Seeker)
	 */
	public static boolean isSpoiler(int classId)
	{
		return (classId == 53) || (classId == 54) || (classId == 55) || (classId == 117);
	}

	/**
	 * @param level a gear level
	 * @return its grade: 0 no grade, 1 D, 2 C, 3 B, 4 A, 5 S
	 */
	public static int gradeFor(int level)
	{
		if (level < 20)
		{
			return 0;
		}
		if (level < 40)
		{
			return 1;
		}
		if (level < 52)
		{
			return 2;
		}
		if (level < 61)
		{
			return 3;
		}
		if (level < 76)
		{
			return 4;
		}
		return 5;
	}

	public static final int GREATER_HEALING_POTION = 1539;

	/** A healing potion: its item and the HP it heals (power a second over its 15 seconds). */
	public record PotionKind(int itemId, double heal)
	{
	}

	private static final PotionKind[] POTION_KINDS =
	{
		new PotionKind(LESSER_HEALING_POTION, 120.0),
		new PotionKind(HEALING_POTION, 360.0),
		new PotionKind(GREATER_HEALING_POTION, 750.0)
	};

	/** The healing potions a bot holds, smallest first: Lesser, Healing and Greater Healing Potion. */
	public static final int[] POTION_IDS =
	{
		LESSER_HEALING_POTION,
		HEALING_POTION,
		GREATER_HEALING_POTION
	};

	/**
	 * @param itemId a healing potion
	 * @return the HP it heals, or 0 when it is none of {@link #POTION_IDS}
	 */
	public static double healOf(int itemId)
	{
		for (PotionKind kind : POTION_KINDS)
		{
			if (kind.itemId() == itemId)
			{
				return kind.heal();
			}
		}
		return 0.0;
	}

	/** Seconds between two potions of the same kind (their reuse delay). */
	private static final double POTION_REUSE_SECONDS = 10.0;

	/**
	 * @param level bot level
	 * @return the HP of the potion the cold model counts in: a Lesser Healing Potion below level 20, a Healing Potion from there. The bot's potions are counted in these
	 */
	public static double unitHeal(int level)
	{
		return (level < 20) ? 120.0 : 360.0;
	}

	/**
	 * @param level bot level
	 * @return the most potions (in units) a bot can drink in an hour, with the biggest potion it uses and the reuse delay
	 */
	public static double potionThroughput(int level)
	{
		final double biggest = (level < 20) ? POTION_KINDS[0].heal() : POTION_KINDS[POTION_KINDS.length - 1].heal();
		return (3600.0 / POTION_REUSE_SECONDS) * biggest / unitHeal(level);
	}

	/**
	 * Which potion to drink: the one that costs least for the HP it heals, among those that can heal what the bot needs in an
	 * hour at their reuse delay (a small potion cannot keep up with a big need); when none can, the biggest. Below level 20 only the Lesser potion.
	 * @param level bot level
	 * @param unitsPerHour the potions an hour (in units) the bot needs
	 * @param priceOf the shop price of an item, 0 when unknown
	 * @return the kind, or null when no price is known
	 */
	public static PotionKind bestPotion(int level, double unitsPerHour, java.util.function.IntToLongFunction priceOf)
	{
		if (level < 20)
		{
			return (priceOf.applyAsLong(POTION_KINDS[0].itemId()) > 0L) ? POTION_KINDS[0] : null;
		}
		final double needHp = Math.max(0.0, unitsPerHour) * unitHeal(level);
		PotionKind best = null;
		double bestCost = Double.POSITIVE_INFINITY;
		PotionKind biggest = null;
		for (PotionKind kind : POTION_KINDS)
		{
			final long price = priceOf.applyAsLong(kind.itemId());
			if (price <= 0L)
			{
				continue;
			}
			biggest = kind;
			if (((3600.0 / POTION_REUSE_SECONDS) * kind.heal()) < needHp)
			{
				continue;
			}
			final double perHp = price / kind.heal();
			if (perHp < bestCost)
			{
				bestCost = perHp;
				best = kind;
			}
		}
		return (best != null) ? best : biggest;
	}

	/** @return what one unit of potion (see {@link #unitHeal}) costs when bought as this kind at that shop price: its HP over the potion's, rounded up */
	public static long unitPrice(PotionKind kind, int level, long price)
	{
		return (long) Math.ceil((price * unitHeal(level)) / kind.heal());
	}

	/**
	 * @param level the bot level
	 * @return the healing potion it buys: Lesser Healing Potion below level 20, Healing Potion from 20
	 */
	public static int potionIdFor(int level)
	{
		return (level < 20) ? LESSER_HEALING_POTION : HEALING_POTION;
	}

	/**
	 * @param gearLevel the level its gear corresponds to (0 for the newbie starter gear)
	 * @return the soulshot item id for that gear's grade
	 */
	public static int soulshotIdFor(int gearLevel)
	{
		return SOULSHOT_BY_GRADE[gradeFor(gearLevel)];
	}

	/**
	 * @param gearLevel the level its gear corresponds to (0 for the newbie starter gear)
	 * @return the spiritshot item id for that gear's grade
	 */
	public static int spiritshotIdFor(int gearLevel)
	{
		return SPIRITSHOT_BY_GRADE[gradeFor(gearLevel)];
	}

	/**
	 * @param classId the bot's class id
	 * @param gearLevel the level its gear corresponds to
	 * @return the shot item id it buys: spiritshots for a mystic, soulshots for everyone else
	 */
	public static int shotIdFor(int classId, int gearLevel)
	{
		return isMystic(classId) ? spiritshotIdFor(gearLevel) : soulshotIdFor(gearLevel);
	}

	/**
	 * @param classId the bot's class id
	 * @param weaponGrade the grade of the weapon it fires them with (0 no grade to 5 S)
	 * @param blessed whether a mystic fires blessed spiritshots
	 * @return the shot item id it uses: blessed or plain spiritshots for a mystic, soulshots for everyone else
	 */
	public static int shotIdForGrade(int classId, int weaponGrade, boolean blessed)
	{
		final int grade = Math.max(0, Math.min(SOULSHOT_BY_GRADE.length - 1, weaponGrade));
		if (!isMystic(classId))
		{
			return SOULSHOT_BY_GRADE[grade];
		}
		return blessed ? BLESSED_SPIRITSHOT_BY_GRADE[grade] : SPIRITSHOT_BY_GRADE[grade];
	}

	/**
	 * @param itemId an item
	 * @return whether it is a no grade soulshot, spiritshot or blessed spiritshot (only the NPC vendor buys those back)
	 */
	public static boolean noGradeShot(int itemId)
	{
		return (itemId == SOULSHOT_BY_GRADE[0]) || (itemId == SPIRITSHOT_BY_GRADE[0]) || (itemId == BLESSED_SPIRITSHOT_BY_GRADE[0]);
	}

	/**
	 * @param itemId an item
	 * @return whether it is a soulshot, spiritshot or blessed spiritshot of any grade (FPC-886: bots buy them at players' stores)
	 */
	public static boolean isShot(int itemId)
	{
		for (int[] kind : new int[][] { SOULSHOT_BY_GRADE, SPIRITSHOT_BY_GRADE, BLESSED_SPIRITSHOT_BY_GRADE })
		{
			for (int id : kind)
			{
				if (id == itemId)
				{
					return true;
				}
			}
		}
		return false;
	}

	/** Arrows by bow grade (no grade, D, C, B, A, S): Wooden, Bone, Fine Steel, Silver, Mithril and Shining Arrow. */
	private static final int[] ARROW_BY_GRADE =
	{
		17,
		1341,
		1342,
		1343,
		1344,
		1345
	};

	private static volatile long _arrowBatch = 2000L;

	/**
	 * @param grade a bow's grade (0 no grade to 5 S)
	 * @return the arrows it fires
	 */
	public static int arrowIdForGrade(int grade)
	{
		return ARROW_BY_GRADE[Math.max(0, Math.min(ARROW_BY_GRADE.length - 1, grade))];
	}

	/**
	 * @param itemId an item
	 * @return the grade of the arrows it is (0 no grade to 5 S), or -1 when it is not arrows
	 */
	public static int arrowGrade(int itemId)
	{
		for (int grade = 0; grade < ARROW_BY_GRADE.length; grade++)
		{
			if (ARROW_BY_GRADE[grade] == itemId)
			{
				return grade;
			}
		}
		return -1;
	}

	/** @return how many arrows an archer buys at once (module.ini ArrowBatch) */
	public static long arrowBatch()
	{
		return _arrowBatch;
	}

	/** @param batch how many arrows an archer buys at once, 100 at least */
	public static void setArrowBatch(long batch)
	{
		_arrowBatch = Math.max(100L, batch);
	}

	/** The Scroll: Recovery grade a character of this level can read (8594 no grade up to S grade 8599). */
	public static int recoveryScrollFor(int level)
	{
		if (level <= 19)
		{
			return 8594;
		}
		if (level <= 39)
		{
			return 8595;
		}
		if (level <= 51)
		{
			return 8596;
		}
		if (level <= 60)
		{
			return 8597;
		}
		if (level <= 75)
		{
			return 8598;
		}
		return 8599;
	}
}
