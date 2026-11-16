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
import java.util.List;

import org.l2jmobius.gameserver.livingpop.GearRules.Role;

/**
 * Tattoos (hennas) for bots: how many slots a class has, which dye a role wants, and what the stats add up to. Pure: the
 * dye facts come from the server's henna list through a {@link Book}.
 * <p>
 * A bot's hennas are kept as dye ids ({@link #encode}). The rules mirror the server's: {@code Player.getHennaEmptySlots}
 * (two slots at the first class, three after), {@code RequestHennaEquip} (a class wears only the dyes its list names) and
 * {@code Player.recalcHennaStats} (a stat's positive total stops at +5, and no stat is reduced to 0: owner decision R12).
 */
public final class BotHennas
{
	/** The stats a dye changes, in the order of {@link Dye#stats}. */
	public static final String[] STATS =
	{
		"STR",
		"CON",
		"DEX",
		"INT",
		"MEN",
		"WIT"
	};
	/** The most a stat gains from all its hennas (the server's cap in Player.recalcHennaStats). */
	public static final int STAT_CAP = 5;
	/**
	 * A dye is bought only when it adds at least this much to the role's score (the weights below are in halves of a point of
	 * stat, so 4 is about two points of the wanted stat net of what it takes away): no 200 000 adena for one point.
	 */
	public static final int MIN_GAIN = 4;
	// What a point of each stat is worth to a role, in STR, CON, DEX, INT, MEN, WIT order, from how the stat enters its damage
	// and survival: STR power, DEX accuracy, speed and criticals, CON HP, INT magic power, WIT casting speed, MEN mana and magic defence.
	// shortcut: fixed weights per role, not the cold model's own numbers; upgrade when the 4.0 matchup tables can score a stat swap.
	private static final int[] HEAVY_WEIGHTS = {6, 2, 4, 0, 0, 0};
	private static final int[] TANK_WEIGHTS = {4, 6, 3, 0, 0, 0};
	private static final int[] LIGHT_WEIGHTS = {4, 2, 6, 0, 0, 0};
	private static final int[] BOW_WEIGHTS = {5, 2, 5, 0, 0, 0};
	private static final int[] MAGE_WEIGHTS = {0, 2, 0, 6, 2, 4};
	private static final int[] HEALER_WEIGHTS = {0, 2, 0, 2, 6, 4};

	/**
	 * One dye and its symbol.
	 * @param id the symbol's id (the henna list's dyeId)
	 * @param itemId the dye item
	 * @param stats the change to STR, CON, DEX, INT, MEN and WIT
	 * @param count how many dye items the symbol takes
	 * @param fee the Symbol Maker's fee in adena
	 * @param price the price of one dye item
	 * @param cancelFee what taking the symbol off costs
	 */
	public record Dye(int id, int itemId, int[] stats, int count, long fee, long price, long cancelFee)
	{
		/** @return what drawing it costs: the dye items and the fee */
		public long cost()
		{
			return fee + (count * price);
		}
	}

	/** The server's henna list as the bots see it. */
	public interface Book
	{
		/**
		 * @param classId a class
		 * @return the dyes it may wear
		 */
		List<Dye> allowed(int classId);

		/**
		 * @param classId a class
		 * @return its class level: 0 for a base class, 1 to 3 for the class changes
		 */
		int tier(int classId);

		/**
		 * @param dyeId a symbol's id
		 * @return the dye, or null when the list has none
		 */
		Dye dye(int dyeId);

		/**
		 * @param town a town's name
		 * @return whether it has a Symbol Maker
		 */
		boolean symbolMaker(String town);

		/**
		 * @param classId a class
		 * @return its base STR, CON, DEX, INT, MEN and WIT (the class template's, as the server floors the dyes against)
		 */
		int[] base(int classId);
	}

	private BotHennas()
	{
	}

	/**
	 * @param tier the class level
	 * @return how many symbols the class holds: none at the base class, two at the first class change, three after
	 */
	public static int slots(int tier)
	{
		// shortcut: 0 at a base class while the server's Player.getHennaEmptySlots allows 3 at level 0; upgrade if base-class bots should draw (the row decides).
		return (tier <= 0) ? 0 : ((tier == 1) ? 2 : 3);
	}

	/**
	 * @param worn the dyes on
	 * @param base the class's base STR, CON, DEX, INT, MEN and WIT
	 * @return the total change to STR, CON, DEX, INT, MEN and WIT, each positive total capped at +5 and no stat taken below 1 as the server does
	 */
	public static int[] total(List<Dye> worn, int[] base)
	{
		final int[] total = new int[STATS.length];
		for (Dye dye : worn)
		{
			for (int i = 0; i < total.length; i++)
			{
				total[i] += dye.stats()[i];
			}
		}
		
		for (int i = 0; i < total.length; i++)
		{
			total[i] = Math.max(Math.min(total[i], STAT_CAP), 1 - base[i]); // the cap and the floor are on the sum of all dyes, as in Player.recalcHennaStats
		}
		return total;
	}

	/** @return whether the dyes on, with this one, leave every stat above 0 (the server's RequestHennaEquip refuses a dye that would not) */
	public static boolean fits(List<Dye> worn, Dye dye, int[] base)
	{
		for (int i = 0; i < STATS.length; i++)
		{
			int sum = base[i] + dye.stats()[i];
			for (Dye other : worn)
			{
				sum += other.stats()[i];
			}
			if ((dye.stats()[i] < 0) && (sum <= 0)) // only a stat this dye lowers refuses it, as the server's Player.canWearHenna
			{
				return false;
			}
		}
		return true;
	}

	/** @return what a total change is worth to the role */
	public static int score(Role role, int[] total)
	{
		final int[] weights = weights(role);
		int score = 0;
		for (int i = 0; i < total.length; i++)
		{
			score += weights[i] * total[i];
		}
		return score;
	}

	/**
	 * Fills the free slots one dye at a time, each time the dye that adds the most to the role's score given what is on already
	 * (the cheaper on a tie), as long as it adds at least {@link #MIN_GAIN} and the whole cost stays within the budget.
	 * @param role the bot's role
	 * @param worn the dyes on now
	 * @param options the dyes its class may wear
	 * @param slots how many symbols its class holds
	 * @param budget what it may spend
	 * @param base the class's base stats (a dye that would leave a stat at 0 is not drawn)
	 * @return the dyes to draw, in order (empty when none is worth it)
	 */
	public static List<Dye> pick(Role role, List<Dye> worn, List<Dye> options, int slots, long budget, int[] base)
	{
		// shortcut: a greedy fill, one best dye at a time, not the best set of dyes; upgrade if pairs of dyes should be scored together.
		final List<Dye> have = new ArrayList<>(worn);
		final List<Dye> bought = new ArrayList<>();
		long left = budget;
		while (have.size() < slots)
		{
			final int now = score(role, total(have, base));
			Dye best = null;
			int bestGain = MIN_GAIN - 1;
			for (Dye dye : options)
			{
				if ((dye.cost() > left) || !fits(have, dye, base))
				{
					continue;
				}
				have.add(dye);
				final int gain = score(role, total(have, base)) - now;
				have.remove(have.size() - 1);
				if ((gain > bestGain) || ((gain == bestGain) && (best != null) && (dye.cost() < best.cost())))
				{
					best = dye;
					bestGain = gain;
				}
			}
			if (best == null)
			{
				break;
			}
			have.add(best);
			bought.add(best);
			left -= best.cost();
		}
		return bought;
	}

	/** @return a dye's change as text, like "STR+1 CON-3" */
	public static String describe(Dye dye)
	{
		final StringBuilder text = new StringBuilder();
		for (int i = 0; i < STATS.length; i++)
		{
			if (dye.stats()[i] != 0)
			{
				text.append((text.length() > 0) ? " " : "").append(STATS[i]).append((dye.stats()[i] > 0) ? "+" : "").append(dye.stats()[i]);
			}
		}
		return text.toString();
	}

	/** @return the dye ids as text for the bot's row ("" for none) */
	public static String encode(List<Dye> dyes)
	{
		final StringBuilder text = new StringBuilder();
		for (Dye dye : dyes)
		{
			text.append((text.length() > 0) ? "," : "").append(dye.id());
		}
		return text.toString();
	}

	/** @return the dyes a row's text names, in order; ids the list does not know and anything unreadable are left out */
	public static List<Dye> decode(String text, Book book)
	{
		final List<Dye> dyes = new ArrayList<>();
		if ((text == null) || text.isBlank() || (book == null))
		{
			return dyes;
		}
		for (String part : text.split(","))
		{
			try
			{
				final Dye dye = book.dye(Integer.parseInt(part.trim()));
				if (dye != null)
				{
					dyes.add(dye);
				}
			}
			catch (NumberFormatException e)
			{
				// left out: a damaged row reads as fewer hennas
			}
		}
		return dyes;
	}

	private static int[] weights(Role role)
	{
		switch (role)
		{
			case TANK:
			{
				return TANK_WEIGHTS;
			}
			case LIGHT:
			{
				return LIGHT_WEIGHTS;
			}
			case BOW:
			{
				return BOW_WEIGHTS;
			}
			case MAGE:
			{
				return MAGE_WEIGHTS;
			}
			case HEALER:
			{
				return HEALER_WEIGHTS;
			}
			default:
			{
				return HEAVY_WEIGHTS;
			}
		}
	}
}
