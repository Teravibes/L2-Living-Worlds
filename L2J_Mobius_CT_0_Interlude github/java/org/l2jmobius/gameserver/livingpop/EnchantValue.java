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

/**
 * What an enchanted piece is worth: its base value plus the expected cost of enchanting it from +0 to +N with the server's own
 * odds and prices. Pure (arrays and doubles), so the standalone test lane covers it. Each cost to finish is written
 * {@code E_k = a_k + c_k * E_0} backwards from +N, then {@code E_0 = a_0 / (1 - c_0)}. NaN means "undefined" (a step that can never
 * succeed, or a path that never ends).
 */
public final class EnchantValue
{
	/** The first target level a blessed scroll is used for when the step can fail (below it the normal scroll is used). */
	public static final int BLESSED_FROM = 4;

	private EnchantValue()
	{
	}

	/**
	 * Normal scrolls: a failure destroys the piece (its base value is paid again, less the crystals it gives back) and starts over at +0.
	 * @param base the piece's base value
	 * @param scroll the price of one normal scroll
	 * @param chance the chance (0 to 1) of going from level k to k+1, for k = 0 to N-1 (N = its length)
	 * @param refund the crystal refund in adena when a scroll fails at level k, same length
	 * @return base plus the expected cost, or NaN when undefined
	 */
	public static double normal(double base, double scroll, double[] chance, double[] refund)
	{
		double a = 0.0;
		double c = 0.0;
		for (int k = chance.length - 1; k >= 0; k--)
		{
			if (!(chance[k] > 0.0))
			{
				return Double.NaN;
			}
			a = scroll + (chance[k] * a) + ((1.0 - chance[k]) * (base - refund[k]));
			c = (chance[k] * c) + (1.0 - chance[k]);
		}
		return solve(base, a, c);
	}

	/**
	 * Blessed scrolls: a step to +4 or higher that can fail uses the blessed scroll, and a failure keeps the piece and resets it to +0.
	 * @param base the piece's base value
	 * @param scroll the price of one normal scroll (the steps that cannot fail, and those below +4)
	 * @param blessed the price of one blessed scroll
	 * @param chance as {@link #normal}
	 * @return base plus the expected cost, or NaN when undefined
	 */
	public static double blessed(double base, double scroll, double blessed, double[] chance)
	{
		double a = 0.0;
		double c = 0.0;
		for (int k = chance.length - 1; k >= 0; k--)
		{
			if (!(chance[k] > 0.0))
			{
				return Double.NaN;
			}
			final double cost = (((k + 1) >= BLESSED_FROM) && (chance[k] < 1.0)) ? blessed : scroll;
			a = cost + (chance[k] * a);
			c = (chance[k] * c) + (1.0 - chance[k]);
		}
		return solve(base, a, c);
	}

	private static double solve(double base, double a, double c)
	{
		return (c >= 1.0) ? Double.NaN : (base + (a / (1.0 - c)));
	}

	/** @return the value to book: the cheaper of the defined values, else the base value */
	public static double cheaper(double base, double normal, double blessed)
	{
		final boolean n = !Double.isNaN(normal);
		final boolean b = !Double.isNaN(blessed);
		return n ? (b ? Math.min(normal, blessed) : normal) : (b ? blessed : base);
	}

	/** @return the words that go in the answer and the log: "worth about 15.8M with normal scrolls, 9.1M with blessed from +4" */
	public static String describe(double base, double normal, double blessed)
	{
		final boolean n = !Double.isNaN(normal);
		final boolean b = !Double.isNaN(blessed);
		if (!n && !b)
		{
			return "worth its base value, about " + shortNumber(base) + ": the enchant could not be priced";
		}
		if (n && b)
		{
			return "worth about " + shortNumber(normal) + " with normal scrolls, " + shortNumber(blessed) + " with blessed from +" + BLESSED_FROM;
		}
		return n ? ("worth about " + shortNumber(normal) + " with normal scrolls") : ("worth about " + shortNumber(blessed) + " with blessed from +" + BLESSED_FROM);
	}

	/** @return 15,818,655 as "15.8M", 120,000 as "120K", small numbers whole */
	public static String shortNumber(double value)
	{
		final double v = Math.abs(value);
		if (v >= 1_000_000_000.0)
		{
			return String.format(Locale.US, "%.1fB", value / 1_000_000_000.0);
		}
		if (v >= 1_000_000.0)
		{
			return String.format(Locale.US, "%.1fM", value / 1_000_000.0);
		}
		if (v >= 10_000.0)
		{
			return String.format(Locale.US, "%.0fK", value / 1_000.0);
		}
		return String.format(Locale.US, "%,.0f", value);
	}
}
