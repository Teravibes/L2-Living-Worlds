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
import java.util.Random;
import java.util.TreeMap;
import java.util.logging.Logger;

/**
 * Test tool ({@code ColdKillsPerMinuteOverride} in module.ini): every cold bot kills this many monsters a minute instead of
 * what its combat model gives (2.0 zone model, 4.0 fights, the flat ColdKillsPerMinute before either has rated it). What
 * follows from kills (experience, SP, adena, drops, shots) follows the new count; deaths and potions stay as the model
 * fought them. 0 = off, as main. Live bots are not touched: their kills are real.
 */
public final class ColdKillOverride
{
	private static final Logger LOGGER = Logger.getLogger(ColdKillOverride.class.getName());
	private static volatile double _rate; // kills a minute; 0 = off

	private ColdKillOverride()
	{
	}

	/** @param rate kills a minute for every cold bot, 0 (or less, or not a number) for the model's own */
	public static void set(double rate)
	{
		_rate = (Double.isFinite(rate) && (rate > 0.0)) ? rate : 0.0;
		if (_rate > 0.0)
		{
			LOGGER.info("LivingPopulation: ColdKillsPerMinuteOverride is on: every cold bot kills " + _rate + " monsters a minute (experience, adena, drops and shots follow; deaths and potions stay on the combat model). Test servers only.");
		}
	}

	public static boolean on()
	{
		return _rate > 0.0;
	}

	/** @return the override when on, else the model's rate */
	public static double or(double modelRate)
	{
		return on() ? _rate : modelRate;
	}

	/** @return the kills of a span of this many ms at the override's rate, the fraction rounded by chance so the average holds */
	public static int kills(long spanMs, Random rng)
	{
		final double exact = _rate * (Math.max(0L, spanMs) / 60_000.0);
		final int whole = (int) Math.floor(exact);
		return whole + ((rng.nextDouble() < (exact - whole)) ? 1 : 0);
	}

	/** @return the model's kills per monster stretched (or shrunk) to {@code total}, in the model's mix (largest remainder) */
	public static Map<Integer, Integer> spread(Map<Integer, Integer> kills, int total)
	{
		final int had = kills.values().stream().mapToInt(Integer::intValue).sum();
		final Map<Integer, Integer> out = new TreeMap<>();
		if (had <= 0)
		{
			return out;
		}
		final Map<Integer, Double> rest = new HashMap<>();
		int given = 0;
		for (Map.Entry<Integer, Integer> kill : kills.entrySet())
		{
			final double exact = (kill.getValue() * (double) total) / had;
			final int whole = (int) Math.floor(exact);
			out.put(kill.getKey(), whole);
			rest.put(kill.getKey(), exact - whole);
			given += whole;
		}
		final int[] left = { total - given };
		rest.entrySet().stream().sorted((a, b) -> Double.compare(b.getValue(), a.getValue())).forEach(e ->
		{
			if (left[0] > 0)
			{
				out.merge(e.getKey(), 1, Integer::sum);
				left[0]--;
			}
		});
		out.values().removeIf(n -> n <= 0);
		return out;
	}

	/** @return each count times {@code factor}, the fraction rounded by chance (a single rare drop stays fair on average) */
	public static Map<Integer, Long> scale(Map<Integer, Long> counts, double factor, Random rng)
	{
		final Map<Integer, Long> out = new TreeMap<>();
		for (Map.Entry<Integer, Long> count : counts.entrySet())
		{
			final double exact = count.getValue() * factor;
			final long whole = (long) Math.floor(exact);
			final long n = whole + ((rng.nextDouble() < (exact - whole)) ? 1 : 0);
			if (n > 0)
			{
				out.put(count.getKey(), n);
			}
		}
		return out;
	}
}
