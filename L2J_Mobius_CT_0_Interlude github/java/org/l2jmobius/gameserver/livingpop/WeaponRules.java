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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The rules that decide a living bot's weapon (the weapon rules of the L2 Living Worlds design). A weapon's strength is its M.Atk when it is a
 * magic weapon, else its P.Atk times its attack speed over 330. A mage class (MAGIC in class_weapons.tsv) uses magic weapons only; any other
 * class the non-magic weapon types its current class row lists (a base fighter: any non-magic one). The current class decides, not the final
 * one, with one exception: a bow or a dagger also needs the row of the class the bot is heading for (its path class) to list it, so only a
 * future archer takes a bow and only a future dagger class takes a dagger, whatever P.Atk says. A weapon above the grade the bot's level allows is ignored. A bot with a PK count wears no Miss Queen weapon. Pure: item facts come in
 * as {@link LivingGear.Piece}.
 */
public final class WeaponRules
{
	/** What a class trains: the weapon types its row lists, or MAGIC (an empty set is a base fighter, which uses any non-magic weapon). */
	public record Row(Set<String> types, boolean magic)
	{
	}

	/** The class rows of class_weapons.tsv by class id. */
	public static final class Table
	{
		private final Map<Integer, Row> _rows = new HashMap<>();

		/** @return the class's row, null when the table does not know it */
		public Row row(int classId)
		{
			return _rows.get(classId);
		}
	}

	/** Miss Queen's coupon weapons (the Apprentice Adventurer's and the Traveler's): they need a PK count of 0. */
	private static final int MISS_QUEEN_FIRST = 7816;
	private static final int MISS_QUEEN_LAST = 7831;

	/** The attack speed a weapon's P.Atk is scaled against. */
	private static final int NORMAL_SPEED = 330;

	private static final Map<Integer, Integer> SPEEDS = new ConcurrentHashMap<>();
	private static volatile Table _table;

	private WeaponRules()
	{
	}

	/**
	 * @param lines the lines of class_weapons.tsv
	 * @return the table
	 */
	public static Table parse(List<String> lines)
	{
		final Table table = new Table();
		for (String line : lines)
		{
			if (line.isBlank() || line.startsWith("#"))
			{
				continue;
			}
			final String[] cells = line.split("\t", -1);
			if (cells.length < 5)
			{
				continue;
			}
			final Set<String> types = new HashSet<>();
			boolean magic = false;
			for (String type : cells[4].split(","))
			{
				if ("MAGIC".equals(type.trim()))
				{
					magic = true;
				}
				else if (!type.isBlank())
				{
					types.add(type.trim());
				}
			}
			table._rows.put(Integer.parseInt(cells[0].trim()), new Row(Set.copyOf(types), magic));
		}
		return table;
	}

	/**
	 * Loads the class table once with the server data.
	 * @param file class_weapons.tsv
	 * @return whether it was read (when not, {@link #table()} is null and the fallback of {@link #usable} holds)
	 */
	public static boolean load(Path file)
	{
		try
		{
			_table = parse(Files.readAllLines(file, StandardCharsets.UTF_8));
			return true;
		}
		catch (IOException | RuntimeException e)
		{
			_table = null;
			return false;
		}
	}

	/** @return the loaded table, null while none is */
	public static Table table()
	{
		return _table;
	}

	/** @param table a table for a test, or null */
	public static void setTable(Table table)
	{
		_table = table;
	}

	/**
	 * Records a weapon's attack speed, as the gear data is read.
	 * @param itemId the weapon
	 * @param speed its attack speed
	 */
	public static void setSpeed(int itemId, int speed)
	{
		SPEEDS.put(itemId, speed);
	}

	/**
	 * @param piece a weapon
	 * @return its strength: M.Atk for a magic weapon, else P.Atk times attack speed over 330
	 */
	public static double strength(LivingGear.Piece piece)
	{
		return piece.magic() ? piece.mAtk() : ((piece.pAtk() * (double) SPEEDS.getOrDefault(piece.itemId(), NORMAL_SPEED)) / NORMAL_SPEED);
	}

	/** @return whether the item is one of Miss Queen's coupon weapons */
	public static boolean missQueen(int itemId)
	{
		return (itemId >= MISS_QUEEN_FIRST) && (itemId <= MISS_QUEEN_LAST);
	}

	/**
	 * @param classId the bot's current class
	 * @param mage whether it is a mage class (only the fallback when the table has no row for the class)
	 * @param pk its PK count
	 * @param piece a piece
	 * @return whether the class may use this weapon, whatever its grade
	 */
	public static boolean usable(int classId, boolean mage, int pk, LivingGear.Piece piece)
	{
		return usable(classId, classId, mage, pk, piece);
	}

	/**
	 * @param classId the bot's current class
	 * @param pathClassId the class its path ends in ({@link ClassPath#gearClass}); a bow or a dagger needs that class's row to list it too
	 * @param mage whether it is a mage class (only the fallback when the table has no row for the class)
	 * @param pk its PK count
	 * @param piece a piece
	 * @return whether the class may use this weapon, whatever its grade
	 */
	public static boolean usable(int classId, int pathClassId, boolean mage, int pk, LivingGear.Piece piece)
	{
		if ((piece.kind() != LivingGear.Kind.WEAPON) || ((pk > 0) && missQueen(piece.itemId())))
		{
			return false;
		}
		final Row row = (_table == null) ? null : _table.row(classId);
		if (row == null)
		{
			return piece.magic() == mage; // no table (or an unknown class): a magic weapon iff a mage class
		}
		if (row.magic())
		{
			return piece.magic();
		}
		return !piece.magic() && (row.types().isEmpty() || row.types().contains(piece.type())) && pathAllows(classId, pathClassId, piece.type());
	}

	/**
	 * A bow or a dagger is the weapon of one path only: a base fighter's or a Rogue's row allows both, but its strongest pick by P.Atk would be a
	 * bow for every one of them. So a bow or a dagger also needs the row of the class the bot is heading for to list it.
	 * @return whether the path class allows this weapon type (always, for any other type, or when the path class has no usable row)
	 */
	static boolean pathAllows(int classId, int pathClassId, String type)
	{
		if ((pathClassId == classId) || (pathClassId < 0) || !("BOW".equals(type) || "DAGGER".equals(type)))
		{
			return true;
		}
		final Row path = (_table == null) ? null : _table.row(pathClassId);
		return (path == null) || path.magic() || path.types().isEmpty() || path.types().contains(type);
	}

	/** @return whether the class may use the weapon and its level allows its grade */
	public static boolean wearable(int classId, boolean mage, int pk, int level, LivingGear.Piece piece)
	{
		return wearable(classId, classId, mage, pk, level, piece);
	}

	/** @return whether the class may use the weapon on its path ({@link #usable(int, int, boolean, int, LivingGear.Piece)}) and its level allows its grade */
	public static boolean wearable(int classId, int pathClassId, boolean mage, int pk, int level, LivingGear.Piece piece)
	{
		return (piece.grade() <= LivingGear.allowedGrade(level)) && usable(classId, pathClassId, mage, pk, piece);
	}

	/** @return whether the class's row trains dual swords ({@code fallback} when the table does not know the class) */
	public static boolean trainsDual(int classId, boolean fallback)
	{
		final Row row = (_table == null) ? null : _table.row(classId);
		return (row == null) ? fallback : row.types().contains("DUAL");
	}

	/**
	 * @return whether a is stronger than b, or as strong while b is a shadow weapon and a is not (a bot wears the permanent weapon of two
	 *         equal ones); a null b is beaten by any weapon
	 */
	public static boolean beats(LivingGear.Piece a, LivingGear.Piece b)
	{
		if (b == null)
		{
			return true;
		}
		final double one = strength(a);
		final double two = strength(b);
		return (one > two) || ((one == two) && !a.shadow() && b.shadow());
	}

	/**
	 * @param pieces the weapons it owns (worn and in its bag)
	 * @return the strongest of those the class may wear at this level (a tie: the permanent one, then the lower id), or null
	 */
	public static LivingGear.Piece best(Collection<LivingGear.Piece> pieces, int classId, boolean mage, int pk, int level)
	{
		return best(pieces, classId, classId, mage, pk, level);
	}

	/** @return {@link #best(Collection, int, boolean, int, int)} for a bot on its way to pathClassId */
	public static LivingGear.Piece best(Collection<LivingGear.Piece> pieces, int classId, int pathClassId, boolean mage, int pk, int level)
	{
		LivingGear.Piece best = null;
		for (LivingGear.Piece piece : pieces)
		{
			if (wearable(classId, pathClassId, mage, pk, level, piece) && ((best == null) || beatsFor(pathClassId, piece, best, false) || (!beatsFor(pathClassId, best, piece, false) && (piece.itemId() < best.itemId()))))
			{
				best = piece;
			}
		}
		return best;
	}

	/**
	 * What a coupon's list gives: the strongest weapon of it the class may wear at this level; a tie goes to a type its goal class's row lists,
	 * then to the lower id.
	 * @param goalClassId the class its path ends in
	 * @return the weapon, or null when it may wear none of the list
	 */
	public static LivingGear.Piece couponPick(Collection<LivingGear.Piece> list, int classId, boolean mage, int pk, int level, int goalClassId)
	{
		final Row goal = (_table == null) ? null : _table.row(goalClassId);
		LivingGear.Piece best = null;
		for (LivingGear.Piece piece : list)
		{
			if (!wearable(classId, goalClassId, mage, pk, level, piece))
			{
				continue;
			}
			if (best == null)
			{
				best = piece;
				continue;
			}
			if (ClassPath.tank(goalClassId) && (piece.twoHanded() != best.twoHanded()))
			{
				if (!piece.twoHanded())
				{
					best = piece; // FPC-847: a tank takes the coupon's one-handed weapon, its shield goes in the other hand
				}
				continue;
			}
			final double one = strength(piece);
			final double two = strength(best);
			final boolean goalOne = (goal != null) && goal.types().contains(piece.type());
			final boolean goalTwo = (goal != null) && goal.types().contains(best.type());
			if ((one > two) || ((one == two) && ((goalOne && !goalTwo) || ((goalOne == goalTwo) && (piece.itemId() < best.itemId())))))
			{
				best = piece;
			}
		}
		return best;
	}

	/**
	 * The weapon an unarmed bot buys in the last levels before its next grade: the cheapest one it can afford that its class may wear at its
	 * level and that is stronger than what its coupons would give. The next grade's weapon replaces it soon, so it keeps its money for that
	 * one instead of spending it on the strongest weapon of the grade it is leaving. A tie in price goes to the stronger, then the permanent
	 * one, then the lower item id.
	 * @param offers what it can buy (shop offers and the rest of the supply)
	 * @param budget what it may spend
	 * @param couponStrength the strength of the weapon its coupons give (below 0 for none): it buys none that is not stronger
	 * @return the offer, or null
	 */
	public static LivingGear.Offer cheapest(Collection<LivingGear.Offer> offers, long budget, double couponStrength, int classId, boolean mage, int pk, int level)
	{
		return cheapest(offers, budget, couponStrength, classId, classId, mage, pk, level);
	}

	/** @return {@link #cheapest(Collection, long, double, int, boolean, int, int)} for a bot on its way to pathClassId */
	public static LivingGear.Offer cheapest(Collection<LivingGear.Offer> offers, long budget, double couponStrength, int classId, int pathClassId, boolean mage, int pk, int level)
	{
		LivingGear.Offer best = null;
		for (LivingGear.Offer offer : offers)
		{
			final LivingGear.Piece piece = offer.piece();
			if ((offer.price() <= 0L) || (offer.price() > budget) || !wearable(classId, pathClassId, mage, pk, level, piece) || (strength(piece) <= couponStrength))
			{
				continue;
			}
			if ((best == null) || (offer.price() < best.price()) || ((offer.price() == best.price()) && ((strength(piece) > strength(best.piece())) || ((strength(piece) == strength(best.piece())) && ((best.piece().shadow() && !piece.shadow()) || ((best.piece().shadow() == piece.shadow()) && (piece.itemId() < best.piece().itemId())))))))
			{
				best = offer;
			}
		}
		return best;
	}
	
	/**
	 * The weapon a bot buys: of the supply's weapons (shops, second-hand stock, other bots' and crafters' offers) it can afford, that its class may wear at its level and that are stronger than what it wears
	 * (never an equal one) and than what its coupons would give, the strongest; a tie goes to the cheaper, then the permanent one.
	 * @param offers what it can buy (shop offers and the rest of the supply)
	 * @param budget what it may spend
	 * @param worn the weapon it wears (the strongest it owns), or null
	 * @param couponStrength the strength of the weapon its coupons give (below 0 for none): it buys none that is not stronger
	 * @return the offer, or null
	 */
	public static LivingGear.Offer upgrade(Collection<LivingGear.Offer> offers, long budget, LivingGear.Piece worn, double couponStrength, int classId, boolean mage, int pk, int level)
	{
		return upgrade(offers, budget, worn, couponStrength, classId, classId, mage, pk, level);
	}

	/** @return {@link #upgrade(Collection, long, LivingGear.Piece, double, int, boolean, int, int)} for a bot on its way to pathClassId */
	public static LivingGear.Offer upgrade(Collection<LivingGear.Offer> offers, long budget, LivingGear.Piece worn, double couponStrength, int classId, int pathClassId, boolean mage, int pk, int level)
	{
		LivingGear.Offer best = null;
		for (LivingGear.Offer offer : offers)
		{
			final LivingGear.Piece piece = offer.piece();
			if ((offer.price() <= 0L) || (offer.price() > budget) || !wearable(classId, pathClassId, mage, pk, level, piece) || !beatsStrictly(piece, worn) || (strength(piece) <= couponStrength))
			{
				continue;
			}
			if ((best == null) || (strength(piece) > strength(best.piece())) || ((strength(piece) == strength(best.piece())) && ((offer.price() < best.price()) || ((offer.price() == best.price()) && ((best.piece().shadow() && !piece.shadow()) || ((best.piece().shadow() == piece.shadow()) && (piece.itemId() < best.piece().itemId())))))))
			{
				best = offer;
			}
		}
		return best;
	}

	/** @return whether a is stronger than b (an equal weapon is not an upgrade, even for a shadow one); a null b is beaten by any weapon */
	public static boolean beatsStrictly(LivingGear.Piece a, LivingGear.Piece b)
	{
		return (b == null) || (strength(a) > strength(b));
	}

	/**
	 * FPC-847: a tank class keeps a hand free for its shield. On a tank's path a one-handed weapon beats any two-handed one, whatever their P.Atk
	 * (every knight took the coupon's two-handed sword, the strongest by P.Atk, and tanked raids with no shield: 22 of 22 on 2026-12-22). A
	 * two-handed one is still worn while the tank owns no one-handed weapon, so it is never left unarmed.
	 * @return whether a is better than b for a bot on its way to pathClassId; strict: a tie in strength does not count
	 */
	public static boolean beatsFor(int pathClassId, LivingGear.Piece a, LivingGear.Piece b, boolean strict)
	{
		if (b == null)
		{
			return true;
		}
		if (ClassPath.tank(pathClassId) && (a.twoHanded() != b.twoHanded()))
		{
			return !a.twoHanded();
		}
		return strict ? beatsStrictly(a, b) : beats(a, b);
	}

	/**
	 * What a bot of the grade C or better holds back from its other gear: the price of the cheapest shadow weapon of its grade its class may
	 * wear, from the shops' list (so it follows any adena rate). None below C grade, or when the shops sell no shadow weapon of its grade.
	 * @return the adena to hold back, 0 for none
	 */
	public static long reserve(Collection<LivingGear.Offer> offers, int classId, boolean mage, int pk, int level)
	{
		return reserve(offers, classId, classId, mage, pk, level);
	}

	/** @return {@link #reserve(Collection, int, boolean, int, int)} for a bot on its way to pathClassId */
	public static long reserve(Collection<LivingGear.Offer> offers, int classId, int pathClassId, boolean mage, int pk, int level)
	{
		final int allowed = LivingGear.allowedGrade(level);
		if (allowed < 2)
		{
			return 0L;
		}
		long cheapest = 0L;
		for (LivingGear.Offer offer : offers)
		{
			final LivingGear.Piece piece = offer.piece();
			if (offer.shop() && (offer.price() > 0L) && piece.shadow() && (piece.grade() == allowed) && usable(classId, pathClassId, mage, pk, piece) && ((cheapest == 0L) || (offer.price() < cheapest)))
			{
				cheapest = offer.price();
			}
		}
		return cheapest;
	}
}
