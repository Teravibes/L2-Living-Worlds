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
import java.util.Comparator;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The gear rules agreed for bots (gearing design, Fix 5 and 6): one shopping list a town visit, weapon first, then
 * armor, then jewelry. A slot more than a grade behind goes first. Weapon and armor are bought at the bot's own grade
 * only; jewelry may be a grade lower. Each slot takes the best piece it can afford at its cost after resale of what it
 * replaces, so a bot climbs in small, frequent steps and skips steps when its purse allows. A few levels before the next
 * grade it buys no weapon or armor that grade would replace, unless the piece is cheap. Jewelry stays behind the weapon
 * and the chest: after the first set, a jewelry step needs the weapon and chest a step ahead of it and costs at most a
 * small share of the budget. Chests are ranked by role (heavy damage, tank, light, bow, mage, healer) from the armor
 * table, so a heavy fighter may wear a light set and a mage keeps last grade's robe when it ranks higher; the other
 * armor pieces follow the chest's set. Pure (no game types).
 */
public final class GearRules
{
	/** What a bot is, for ranking armor sets (the armor table's roles). */
	public enum Role
	{
		HEAVY,
		TANK,
		LIGHT,
		BOW,
		MAGE,
		HEALER
	}

	/**
	 * @param jewelryShare after the first set, the most a jewelry step may cost, as a share of the budget (X)
	 * @param horizonLevels how many levels before the next grade it buys no weapon or armor that grade replaces (K)
	 * @param smallShare a piece that costs at most this share of the budget is bought even within the horizon
	 * @param tie armor scores within this many points are a tie, broken by the second score
	 */
	public record Params(double jewelryShare, int horizonLevels, double smallShare, int tie)
	{
		public static Params defaults()
		{
			return new Params(0.10, 3, 0.10, 3);
		}
	}

	/**
	 * A bot as the rules see it.
	 * @param role its role for armor
	 * @param mpBound for a mage or healer, whether its casting is held back by mana (else by cooldowns): picks the score
	 */
	public record Wearer(Role role, boolean mpBound)
	{
	}

	/** The armor table and the armor sets. */
	public interface Armor
	{
		/**
		 * @param role the role
		 * @param grade the grade the bot is at (1 D to 5 S)
		 * @param chestId a chest piece
		 * @return the set's scores for the role at that grade (100 = the best), or null when the table does not rank it
		 */
		int[] scores(Role role, int grade, int chestId);

		/** @return whether the table ranks any set for this role at this grade */
		boolean ranks(Role role, int grade);

		/** @return the best score in a column (0 the first) for this role and grade, 0 when none */
		int best(Role role, int grade, int column);

		/** @return the other pieces of the set this chest starts (legs, head, gloves, feet), empty when it starts none */
		Set<Integer> setOf(int chestId);
	}

	/** An armor table that ranks nothing: every chest is weighed by its P.Def, as before. */
	public static final Armor NO_TABLE = new Armor()
	{
		@Override
		public int[] scores(Role role, int grade, int chestId)
		{
			return null;
		}

		@Override
		public boolean ranks(Role role, int grade)
		{
			return false;
		}

		@Override
		public int best(Role role, int grade, int column)
		{
			return 0;
		}

		@Override
		public Set<Integer> setOf(int chestId)
		{
			return Set.of();
		}
	};

	/**
	 * Reads the armor table (armor_ranks.tsv, written by tools/gear_data/rank_sets.py): one set a line, "role grade chestId
	 * score score [score]", anything after a # is a note. A line that does not read is skipped.
	 * @param lines the file's lines
	 * @param sets the other pieces of the set a chest starts
	 * @return the table
	 */
	public static Armor table(List<String> lines, java.util.function.IntFunction<Set<Integer>> sets)
	{
		final Map<String, int[]> scores = new java.util.HashMap<>();
		final Set<String> ranked = new java.util.HashSet<>();
		final Map<String, Integer> best = new java.util.HashMap<>();
		for (String raw : lines)
		{
			final int hash = raw.indexOf('#');
			final String line = ((hash >= 0) ? raw.substring(0, hash) : raw).trim();
			final String[] part = line.isEmpty() ? new String[0] : line.split("\\s+");
			if (part.length < 5)
			{
				continue;
			}
			try
			{
				final Role role = Role.valueOf(part[0]);
				final int grade = "NDCBAS".indexOf(part[1].charAt(0));
				final int[] values = new int[part.length - 3];
				for (int i = 0; i < values.length; i++)
				{
					values[i] = Integer.parseInt(part[i + 3]);
				}
				if (grade > 0)
				{
					scores.put(role + "|" + grade + "|" + Integer.parseInt(part[2]), values);
					ranked.add(role + "|" + grade);
					for (int i = 0; i < values.length; i++)
					{
						best.merge(role + "|" + grade + "|" + i, values[i], Math::max);
					}
				}
			}
			catch (IllegalArgumentException e)
			{
				// not a table line (NumberFormatException is an IllegalArgumentException)
			}
		}
		return new Armor()
		{
			@Override
			public int[] scores(Role role, int grade, int chestId)
			{
				return scores.get(role + "|" + grade + "|" + chestId);
			}

			@Override
			public boolean ranks(Role role, int grade)
			{
				return ranked.contains(role + "|" + grade);
			}

			@Override
			public int best(Role role, int grade, int column)
			{
				return best.getOrDefault(role + "|" + grade + "|" + column, 0);
			}

			@Override
			public Set<Integer> setOf(int chestId)
			{
				final Set<Integer> set = sets.apply(chestId);
				return (set == null) ? Set.of() : set;
			}
		};
	}

	/** What the bot gets for a piece it takes off (the town trader's price, or the vendor's). */
	@FunctionalInterface
	public interface Resale
	{
		long of(int itemId);
	}

	private static final List<LivingGear.Slot> WEAPON_ARMOR = List.of(LivingGear.Slot.WEAPON, LivingGear.Slot.CHEST, LivingGear.Slot.LEGS, LivingGear.Slot.HEAD, LivingGear.Slot.GLOVES, LivingGear.Slot.FEET, LivingGear.Slot.SHIELD);
	private static final List<LivingGear.Slot> JEWELRY = List.of(LivingGear.Slot.NECK, LivingGear.Slot.EAR1, LivingGear.Slot.EAR2, LivingGear.Slot.RING1, LivingGear.Slot.RING2);

	/** Healers that heal: their mana runs out first. */
	private static final Set<Integer> HEALERS = Set.of(15, 16, 29, 30, 42, 43, 97, 105, 112);
	/** Buffers: the healer's table, held back by cooldowns. */
	private static final Set<Integer> BUFFERS = Set.of(17, 98, 50, 51, 52, 115, 116);
	/** Summoners: the mage's table, held back by cooldowns (the servitor fights). */
	private static final Set<Integer> SUMMONERS = Set.of(14, 28, 41, 96, 104, 111);

	private GearRules()
	{
	}

	/**
	 * @param gearClass the class its path ends in
	 * @param fit what it wears
	 * @param tank whether the class is a tank
	 * @return its role and whether mana holds it back
	 */
	public static Wearer wearer(int gearClass, LivingGear.Fit fit, boolean tank)
	{
		if (fit.mage())
		{
			if (HEALERS.contains(gearClass))
			{
				return new Wearer(Role.HEALER, true);
			}
			if (BUFFERS.contains(gearClass))
			{
				return new Wearer(Role.HEALER, false);
			}
			return new Wearer(Role.MAGE, !SUMMONERS.contains(gearClass));
		}
		if (tank)
		{
			return new Wearer(Role.TANK, false);
		}
		if (fit.weapons().contains("BOW"))
		{
			return new Wearer(Role.BOW, false);
		}
		return new Wearer("LIGHT".equals(fit.armor()) ? Role.LIGHT : Role.HEAVY, false);
	}

	/**
	 * The armor type a bot wears now: that of its chest when the table lets its role wear that set, else its class's.
	 * @return the fit with that armor type
	 */
	public static LivingGear.Fit wornFit(Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, Wearer wearer, int level, LivingGear.Items items, Armor armor)
	{
		final Integer chestId = gear.get(LivingGear.Slot.CHEST);
		final LivingGear.Piece chest = (chestId == null) ? null : items.piece(chestId);
		if ((fit == LivingGear.HELD) || (chest == null) || chest.type().equals(fit.armor()) || !rankedFor(chest, wearer, level, armor))
		{
			return fit;
		}
		return withArmor(fit, chest.type());
	}

	/**
	 * @return whether the table ranks this chest for the bot's role: at the grade its level allows, or else at the chest's own
	 *         grade (a set it chose last grade keeps its armor type until a new chest replaces it)
	 */
	public static boolean rankedFor(LivingGear.Piece chest, Wearer wearer, int level, Armor armor)
	{
		return (armor.scores(wearer.role(), LivingGear.allowedGrade(level), chest.itemId()) != null) || ((chest.grade() > 0) && (armor.scores(wearer.role(), chest.grade(), chest.itemId()) != null));
	}

	/**
	 * @return whether a chest may replace the worn one under the armor table: always when the table does not rank the
	 *         bot's role at its grade, else only a ranked set that beats the worn one (a dropped chest never lowers the rank)
	 */
	public static boolean chestAllowed(Map<LivingGear.Slot, Integer> gear, LivingGear.Piece chest, Wearer wearer, int level, Params params, Armor armor)
	{
		return chestAllowed(gear, chest, wearer, level, params, armor, null);
	}

	/** As above, and an enchanted worn chest stays against every ranked chest of no higher grade ({@link #keepsEnchantedChest}). */
	public static boolean chestAllowed(Map<LivingGear.Slot, Integer> gear, LivingGear.Piece chest, Wearer wearer, int level, Params params, Armor armor, LivingGear.Items items)
	{
		final int grade = LivingGear.allowedGrade(level);
		if ((chest.kind() != LivingGear.Kind.CHEST) || !armor.ranks(wearer.role(), grade))
		{
			return true;
		}
		final int[] scores = rankOf(chest.itemId(), wearer, grade, armor, params);
		return (scores != null) && !keepsEnchantedChest(gear, chest, items) && beats(scores, rankOf(gear.get(LivingGear.Slot.CHEST), wearer, grade, armor, params), params);
	}

	/**
	 * His decision (Nov 9 2026): an enchanted chest stays until a chest of a higher grade comes along. Within a grade the armor table's rank only
	 * orders +0 chests, so a +N chest is never swapped for a same-grade chest the table ranks higher, of its own armor type or another.
	 * @param items an enchanted view (ColdLife.withEnchants), or null for none
	 * @return whether the worn chest is enchanted and the new one is of no higher grade
	 */
	static boolean keepsEnchantedChest(Map<LivingGear.Slot, Integer> gear, LivingGear.Piece chest, LivingGear.Items items)
	{
		final Integer wornId = gear.get(LivingGear.Slot.CHEST);
		if ((items == null) || (wornId == null) || (items.enchant(wornId) <= 0))
		{
			return false;
		}
		final LivingGear.Piece worn = items.piece(wornId);
		return (worn != null) && (chest.grade() <= worn.grade());
	}

	/** @return the fit with this armor type */
	public static LivingGear.Fit withArmor(LivingGear.Fit fit, String type)
	{
		if (fit == LivingGear.HELD)
		{
			return fit; // its gear is held for a test: no armor type makes it wear anything
		}
		return new LivingGear.Fit(type, fit.weapons(), fit.mage(), fit.shield(), fit.hands());
	}

	/**
	 * The shopping list of a town visit: for each slot in order, the best piece it can afford with what is left.
	 * @param gear what it wears; updated in place
	 * @param fit what its class wears
	 * @param budget the adena it may spend
	 * @param locked slots it does not shop for (bought earlier this visit)
	 * @return what it bought, in order (each change's price is what it pays; what it gets back is {@code resale})
	 */
	public static List<LivingGear.Change> basket(Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, Wearer wearer, int level, long budget, List<LivingGear.Offer> offers, LivingGear.Items items, Set<LivingGear.Slot> locked, Params params, Armor armor, Resale resale)
	{
		return basket(gear, fit, wearer, level, budget, offers, items, locked, params, armor, resale, null);
	}

	/**
	 * @param value the gear valuation ({@link GearPlanner}), or null: between two pieces the rules rank the same, the one that earns its
	 *            net price back soonest is bought (without one, the cheaper)
	 * @see #basket(Map, LivingGear.Fit, Wearer, int, long, List, LivingGear.Items, Set, Params, Armor, Resale)
	 */
	public static List<LivingGear.Change> basket(Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, Wearer wearer, int level, long budget, List<LivingGear.Offer> offers, LivingGear.Items items, Set<LivingGear.Slot> locked, Params params, Armor armor, Resale resale, GearPlanner.Valuation value)
	{
		return basket(gear, fit, wearer, level, budget, offers, items, locked, params, armor, resale, value, Cover.NONE);
	}

	/** @param cover what its coupons do for its weapon ({@link Cover}) */
	public static List<LivingGear.Change> basket(Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, Wearer wearer, int level, long budget, List<LivingGear.Offer> offers, LivingGear.Items items, Set<LivingGear.Slot> locked, Params params, Armor armor, Resale resale, GearPlanner.Valuation value, Cover cover)
	{
		final List<LivingGear.Change> bought = new ArrayList<>();
		if (fit == LivingGear.HELD)
		{
			return bought; // its gear is held for a test
		}
		long left = Math.max(0L, budget);
		for (LivingGear.Slot slot : order(gear, level, items, cover))
		{
			if (locked.contains(slot))
			{
				continue;
			}
			final LivingGear.Fit worn = wornFit(gear, fit, wearer, level, items, armor);
			final Pick pick = best(gear, slot, worn, fit, wearer, level, left, Math.max(0L, budget), offers, items, params, armor, resale, value);
			if (pick != null)
			{
				left -= pick.net;
				bought.add(new LivingGear.Change(slot, pick.offer.piece(), pick.offer.price(), pick.offer.shop(), LivingGear.gain(gear, slot, pick.offer.piece(), pick.fit, items), true, LivingGear.put(gear, slot, pick.offer.piece(), items)));
			}
		}
		return bought;
	}

	/**
	 * What it saves for: the first slot in the list's order with an upgrade it may buy, at its next step (the cheapest
	 * such piece), whatever it costs.
	 * @return the piece and its slot, or null when nothing it may buy is better
	 */
	public static LivingGear.Change wish(Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, Wearer wearer, int level, long budget, List<LivingGear.Offer> offers, LivingGear.Items items, Params params, Armor armor, Resale resale)
	{
		return wish(gear, fit, wearer, level, budget, offers, items, params, armor, resale, null);
	}

	/** @param value the gear valuation for the tie between pieces the rules rank the same, or null */
	public static LivingGear.Change wish(Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, Wearer wearer, int level, long budget, List<LivingGear.Offer> offers, LivingGear.Items items, Params params, Armor armor, Resale resale, GearPlanner.Valuation value)
	{
		return wish(gear, fit, wearer, level, budget, offers, items, params, armor, resale, value, Cover.NONE);
	}

	/** @param cover what its coupons do for its weapon ({@link Cover}) */
	public static LivingGear.Change wish(Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, Wearer wearer, int level, long budget, List<LivingGear.Offer> offers, LivingGear.Items items, Params params, Armor armor, Resale resale, GearPlanner.Valuation value, Cover cover)
	{
		return firstLine(gear, fit, wearer, level, budget, offers, items, params, armor, resale, false, value, cover);
	}

	/**
	 * The goal piece: the best piece of the first slot with an upgrade, the one to have crafted or found.
	 * @return the piece and its slot, or null
	 */
	public static LivingGear.Change goal(Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, Wearer wearer, int level, long budget, List<LivingGear.Offer> offers, LivingGear.Items items, Params params, Armor armor, Resale resale)
	{
		return goal(gear, fit, wearer, level, budget, offers, items, params, armor, resale, null);
	}

	/** @param value the gear valuation for the tie between pieces the rules rank the same, or null */
	public static LivingGear.Change goal(Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, Wearer wearer, int level, long budget, List<LivingGear.Offer> offers, LivingGear.Items items, Params params, Armor armor, Resale resale, GearPlanner.Valuation value)
	{
		return goal(gear, fit, wearer, level, budget, offers, items, params, armor, resale, value, Cover.NONE);
	}

	/** @param cover what its coupons do for its weapon ({@link Cover}) */
	public static LivingGear.Change goal(Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, Wearer wearer, int level, long budget, List<LivingGear.Offer> offers, LivingGear.Items items, Params params, Armor armor, Resale resale, GearPlanner.Valuation value, Cover cover)
	{
		return firstLine(gear, fit, wearer, level, budget, offers, items, params, armor, resale, true, value, cover);
	}

	private static LivingGear.Change firstLine(Map<LivingGear.Slot, Integer> gear, LivingGear.Fit fit, Wearer wearer, int level, long budget, List<LivingGear.Offer> offers, LivingGear.Items items, Params params, Armor armor, Resale resale, boolean best, GearPlanner.Valuation value, Cover cover)
	{
		if (fit == LivingGear.HELD)
		{
			return null; // its gear is held for a test
		}
		final LivingGear.Fit worn = wornFit(gear, fit, wearer, level, items, armor);
		for (LivingGear.Slot slot : order(gear, level, items, cover))
		{
			final List<Pick> picks = candidates(gear, slot, worn, fit, wearer, level, Math.max(0L, budget), offers, items, params, armor, resale, value);
			if (picks.isEmpty())
			{
				continue;
			}
			Pick chosen = null;
			for (Pick pick : picks)
			{
				if ((chosen == null) || (best ? (compare(pick, chosen, params) > 0) : ((pick.offer.price() < chosen.offer.price()) || ((pick.offer.price() == chosen.offer.price()) && (compare(pick, chosen, params) > 0)))))
				{
					chosen = pick;
				}
			}
			return new LivingGear.Change(slot, chosen.offer.piece(), chosen.offer.price(), chosen.offer.shop(), LivingGear.gain(gear, slot, chosen.offer.piece(), chosen.fit, items), true, List.of());
		}
		return null;
	}

	/**
	 * The order the list is worked in: slots more than one grade behind first (weapon and armor, then jewelry), then the
	 * weapon, the armor from the chest down and the shield, then the jewelry.
	 */
	public static List<LivingGear.Slot> order(Map<LivingGear.Slot, Integer> gear, int level, LivingGear.Items items)
	{
		return order(gear, level, items, Cover.NONE);
	}

	/**
	 * The list's order with the weapon's coupon cover applied: a weapon its coupons still supply is left off the list
	 * ({@link Cover#COUPONS}), and a coupon weapon of its grade it wears goes to the end ({@link Cover#WORN}).
	 */
	public static List<LivingGear.Slot> order(Map<LivingGear.Slot, Integer> gear, int level, LivingGear.Items items, Cover cover)
	{
		final List<LivingGear.Slot> list = new ArrayList<>(baseOrder(gear, level, items));
		if (cover != Cover.NONE)
		{
			list.remove(LivingGear.Slot.WEAPON);
			if (cover == Cover.WORN)
			{
				list.add(LivingGear.Slot.WEAPON);
			}
		}
		return list;
	}

	private static List<LivingGear.Slot> baseOrder(Map<LivingGear.Slot, Integer> gear, int level, LivingGear.Items items)
	{
		final int allowed = LivingGear.allowedGrade(level);
		final List<LivingGear.Slot> lag = new ArrayList<>();
		final List<LivingGear.Slot> rest = new ArrayList<>();
		for (List<LivingGear.Slot> group : List.of(WEAPON_ARMOR, JEWELRY))
		{
			for (LivingGear.Slot slot : group)
			{
				(lagging(gear, slot, allowed, items) ? lag : rest).add(slot);
			}
		}
		lag.addAll(rest);
		return lag;
	}

	/** @return whether the slot is more than one grade behind (an empty slot counts as below no grade) */
	static boolean lagging(Map<LivingGear.Slot, Integer> gear, LivingGear.Slot slot, int allowed, LivingGear.Items items)
	{
		if ((slot == LivingGear.Slot.LEGS) && fullBody(gear, items))
		{
			return false; // the chest covers it
		}
		final Integer id = gear.get(slot);
		final LivingGear.Piece piece = (id == null) ? null : items.piece(id);
		return ((piece == null) ? -1 : piece.grade()) < (allowed - 1);
	}

	private static boolean fullBody(Map<LivingGear.Slot, Integer> gear, LivingGear.Items items)
	{
		final Integer id = gear.get(LivingGear.Slot.CHEST);
		final LivingGear.Piece chest = (id == null) ? null : items.piece(id);
		return (chest != null) && chest.fullBody();
	}

	/**
	 * What a bot's coupons do for its weapon. Worked out by the caller each visit, so the weapon goes back to the front of the
	 * list on its own once the coupons run out, the coupon weapon wears out, or the bot reaches the next grade.
	 */
	public enum Cover
	{
		/** Nothing: the weapon comes first, as usual. */
		NONE,
		/** It wears a coupon weapon of its grade (Miss Queen's, or a shadow weapon): armor and jewelry first, the weapon last. */
		WORN,
		/** It still holds Shadow Item Exchange Coupons of its grade that give it a better weapon: it buys no weapon for adena. */
		COUPONS
	}

	/** A piece it may buy for a slot. */
	private static final class Pick
	{
		final LivingGear.Offer offer;
		final LivingGear.Fit fit;
		final long net;
		final int main;
		final int second;
		private final java.util.function.DoubleSupplier paybackOf;
		private double payback = Double.NaN; // hours to earn its net price back by the gear valuation, worked out only for a tie

		Pick(LivingGear.Offer offer, LivingGear.Fit fit, long net, int main, int second, java.util.function.DoubleSupplier paybackOf)
		{
			this.paybackOf = paybackOf;
			this.offer = offer;
			this.fit = fit;
			this.net = net;
			this.main = main;
			this.second = second;
		}

		/** @return the payback in hours, infinite when it earns nothing more or there is no valuation */
		double payback()
		{
			if (Double.isNaN(payback))
			{
				payback = paybackOf.getAsDouble();
			}
			return payback;
		}
	}

	private static Pick best(Map<LivingGear.Slot, Integer> gear, LivingGear.Slot slot, LivingGear.Fit worn, LivingGear.Fit fit, Wearer wearer, int level, long left, long budget, List<LivingGear.Offer> offers, LivingGear.Items items, Params params, Armor armor, Resale resale, GearPlanner.Valuation value)
	{
		Pick best = null;
		for (Pick pick : candidates(gear, slot, worn, fit, wearer, level, budget, offers, items, params, armor, resale, value))
		{
			if ((pick.net <= left) && ((best == null) || (compare(pick, best, params) > 0)))
			{
				best = pick;
			}
		}
		return best;
	}

	/** @return positive when {@code one} is the better buy: the higher score (armor within the tie: the higher second score), then the sooner payback, then the cheaper (the armor tie is already folded into the score, rankOf) */
	private static int compare(Pick one, Pick two, Params params)
	{
		if (one.main != two.main)
		{
			return Integer.compare(one.main, two.main);
		}
		final int payback = Double.compare(two.payback(), one.payback());
		if (payback != 0)
		{
			return payback; // ranked the same: the one that earns its price back soonest
		}
		if (one.offer.price() != two.offer.price())
		{
			return Long.compare(two.offer.price(), one.offer.price());
		}
		return Integer.compare(two.offer.piece().itemId(), one.offer.piece().itemId());
	}

	/** Every piece the rules let it buy for a slot, whatever it costs (the caller checks the purse). */
	private static List<Pick> candidates(Map<LivingGear.Slot, Integer> gear, LivingGear.Slot slot, LivingGear.Fit worn, LivingGear.Fit fit, Wearer wearer, int level, long budget, List<LivingGear.Offer> offers, LivingGear.Items items, Params params, Armor armor, Resale resale, GearPlanner.Valuation value)
	{
		final double[] before = { Double.NaN }; // the worn gear's value, worked out once on the first tie
		final List<Pick> picks = new ArrayList<>();
		final int allowed = LivingGear.allowedGrade(level);
		final boolean jewelry = JEWELRY.contains(slot);
		final boolean lag = lagging(gear, slot, allowed, items);
		final boolean empty = gear.get(slot) == null;
		final boolean ranked = (slot == LivingGear.Slot.CHEST) && armor.ranks(wearer.role(), allowed);
		final int next = LivingGear.nextGradeLevel(level);
		final boolean late = !jewelry && (next > 0) && ((next - level) <= params.horizonLevels());
		final int[] wornScores = ranked ? rankOf(gear.get(slot), wearer, allowed, armor, params) : null;
		final Set<Integer> set = setOf(gear, armor);
		for (LivingGear.Offer offer : offers)
		{
			final LivingGear.Piece piece = offer.piece();
			if ((piece.kind() != slot.kind()) || (offer.price() <= 0) || (piece.grade() > allowed))
			{
				continue;
			}
			// Grade floor: weapon and armor of its own grade, jewelry at most one below.
			if (jewelry ? (piece.grade() < (allowed - 1)) : (piece.grade() != allowed))
			{
				continue;
			}
			final LivingGear.Fit pieceFit = ranked ? withArmor(fit, piece.type()) : worn;
			int main;
			int second = -1;
			if (ranked)
			{
				final int[] scores = rankOf(piece.itemId(), wearer, allowed, armor, params);
				if ((scores == null) || !LivingGear.fits(piece, pieceFit) || keepsEnchantedChest(gear, piece, items) || !beats(scores, wornScores, params))
				{
					continue;
				}
				main = scores[0]; // one number: no tie step in the compare

			}
			else
			{
				if (LivingGear.target(gear, piece, pieceFit, level, items) != slot)
				{
					continue;
				}
				main = LivingGear.score(piece, pieceFit);
				if (set.contains(piece.itemId()))
				{
					main += 1_000_000; // a piece of its chest's set comes first: the set is what the table ranked
				}
				else if ((gear.get(slot) != null) && set.contains(gear.get(slot)))
				{
					continue; // it keeps its set's piece
				}
			}
			final long net = offer.price() - resaleOf(gear, slot, piece, items, resale);
			if (late && !lag && !empty && (net > (params.smallShare() * budget)))
			{
				continue; // the next grade replaces it soon
			}
			if (jewelry && !jewelryAllowed(gear, slot, piece, fit, level, offers, items, lag, empty, net, budget, params))
			{
				continue;
			}
			picks.add(new Pick(offer, pieceFit, net, main, second, () -> payback(gear, slot, piece, items, net, value, before)));
		}
		return picks;
	}

	/**
	 * A set's place for the bot, as one number so the order never loops: the sets within the tie of the best main score
	 * at that grade are the top picks, ordered by the second score; every other set by its main score below them.
	 * Fighters: damage then defense (a tank the other way round). Casters: the cast or the mana score, then defense.
	 * @return the value, or null when the table does not rank it
	 */
	private static int[] rankOf(Integer chestId, Wearer wearer, int grade, Armor armor, Params params)
	{
		final int[] scores = (chestId == null) ? null : armor.scores(wearer.role(), grade, chestId);
		if (scores == null)
		{
			return null;
		}
		final int column = ((scores.length >= 3) && wearer.mpBound()) ? 1 : 0;
		final int main = scores[column];
		final int second = (scores.length >= 3) ? scores[2] : ((scores.length > 1) ? scores[1] : 0);
		final int value = (main >= (armor.best(wearer.role(), grade, column) - params.tie())) ? (1000 + second) : main;
		return new int[] { value, 0 };
	}

	/** @return whether a set beats the worn one ({@link #rankOf}) */
	private static boolean beats(int[] scores, int[] worn, Params params)
	{
		return (worn == null) || (scores[0] > worn[0]);
	}

	/** @return the pieces of the worn chest's set */
	private static Set<Integer> setOf(Map<LivingGear.Slot, Integer> gear, Armor armor)
	{
		final Integer chest = gear.get(LivingGear.Slot.CHEST);
		return (chest == null) ? Set.of() : armor.setOf(chest);
	}

	/** @return the hours the piece takes to earn its net price back (0 when it costs nothing net), infinite when it earns nothing more or there is no valuation */
	private static double payback(Map<LivingGear.Slot, Integer> gear, LivingGear.Slot slot, LivingGear.Piece piece, LivingGear.Items items, long net, GearPlanner.Valuation value, double[] worn)
	{
		if (value == null)
		{
			return Double.POSITIVE_INFINITY;
		}
		if (Double.isNaN(worn[0]))
		{
			worn[0] = value.perHour(gear);
		}
		final double before = worn[0];
		final Map<LivingGear.Slot, Integer> trial = new EnumMap<>(LivingGear.Slot.class);
		trial.putAll(gear);
		LivingGear.put(trial, slot, piece, items);
		final double gain = value.perHour(trial) - before;
		return (gain <= 0) ? Double.POSITIVE_INFINITY : (Math.max(0L, net) / gain);
	}

	/** @return what it gets back for what this piece replaces */
	private static long resaleOf(Map<LivingGear.Slot, Integer> gear, LivingGear.Slot slot, LivingGear.Piece piece, LivingGear.Items items, Resale resale)
	{
		final Map<LivingGear.Slot, Integer> trial = new EnumMap<>(LivingGear.Slot.class);
		trial.putAll(gear);
		long back = 0L;
		for (int itemId : LivingGear.put(trial, slot, piece, items))
		{
			back += Math.max(0L, resale.of(itemId));
		}
		return back;
	}

	/**
	 * Jewelry stays behind the weapon and the chest: never of a higher grade than either, and at their grade only a step
	 * below the lower of the two on its ladder (the first step is always open). After the first set (a slot that is not
	 * empty, or a step past the first) it costs at most the jewelry share of the budget, unless the slot lags.
	 */
	private static boolean jewelryAllowed(Map<LivingGear.Slot, Integer> gear, LivingGear.Slot slot, LivingGear.Piece piece, LivingGear.Fit fit, int level, List<LivingGear.Offer> offers, LivingGear.Items items, boolean lag, boolean empty, long net, long budget, Params params)
	{
		final LivingGear.Piece weapon = pieceIn(gear, LivingGear.Slot.WEAPON, items);
		final LivingGear.Piece chest = pieceIn(gear, LivingGear.Slot.CHEST, items);
		final int ahead = Math.min((weapon == null) ? 0 : weapon.grade(), (chest == null) ? 0 : chest.grade());
		if (piece.grade() > ahead)
		{
			return false;
		}
		final int step = (piece.grade() < ahead) ? 0 : rung(piece.kind(), piece.grade(), LivingGear.score(piece, fit), fit, offers);
		if (piece.grade() == ahead)
		{
			final int weaponStep = (weapon == null) ? -1 : rung(LivingGear.Kind.WEAPON, weapon.grade(), LivingGear.score(weapon, fit), fit, offers);
			final int chestStep = (chest == null) ? -1 : rung(LivingGear.Kind.CHEST, chest.grade(), chest.pDef(), withArmor(fit, chest.type()), offers);
			if (step > Math.max(0, Math.min(weaponStep, chestStep) - 1))
			{
				return false;
			}
		}
		final boolean firstSet = empty && (step <= 0);
		return firstSet || lag || (net <= (params.jewelryShare() * budget));
	}

	private static LivingGear.Piece pieceIn(Map<LivingGear.Slot, Integer> gear, LivingGear.Slot slot, LivingGear.Items items)
	{
		final Integer id = gear.get(slot);
		return (id == null) ? null : items.piece(id);
	}

	/**
	 * Where a score stands on its ladder: the pieces of a kind and grade for sale that it may wear, by price, each better
	 * than every cheaper one. Step 0 is the first.
	 * @return the highest step whose score it reaches, or -1 below the first
	 */
	static int rung(LivingGear.Kind kind, int grade, int score, LivingGear.Fit fit, List<LivingGear.Offer> offers)
	{
		final List<LivingGear.Offer> sorted = new ArrayList<>();
		for (LivingGear.Offer offer : offers)
		{
			if ((offer.piece().kind() == kind) && (offer.piece().grade() == grade) && (offer.price() > 0) && LivingGear.fits(offer.piece(), fit))
			{
				sorted.add(offer);
			}
		}
		sorted.sort(Comparator.comparingLong(LivingGear.Offer::price).thenComparing(offer -> -LivingGear.score(offer.piece(), fit)));
		int top = Integer.MIN_VALUE;
		int step = -1;
		int steps = 0;
		for (LivingGear.Offer offer : sorted)
		{
			final int value = LivingGear.score(offer.piece(), fit);
			if (value <= top)
			{
				continue;
			}
			top = value;
			if (score >= value)
			{
				step = steps;
			}
			steps++;
		}
		return step;
	}
}
