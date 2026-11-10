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

import java.util.Map;
import java.util.Random;

/**
 * A living bot's personality: four traits from 0 to 100, rolled once for the bot and saved with it ({@code stats_json}). Pure rules,
 * so the cold resolver and the tests use the same code. Nothing reads them yet besides the tools; the clan phases that follow use them
 * (leaders, joining, leaving, wars).
 * <ul>
 * <li>sociability: how much it seeks company (parties, clans, chat)</li>
 * <li>ambition: how hard it pushes for progress (levels, gear, clan level)</li>
 * <li>loyalty: how long it sticks with a party or clan that treats it well</li>
 * <li>aggression: how readily it fights other players and clans</li>
 * <li>greed: how much adena weighs against experience when it picks where to hunt ({@code ZoneMoneyWeight})</li>
 * </ul>
 * The roll is seeded by the bot's id, so a bot whose traits were never saved (an older row, or a save lost to a crash) gets the same
 * traits again. MANUAL values: each trait is the average of two even rolls from 0 to 100, so most bots sit near the middle and the
 * extremes are rarer (adjust freely).
 * @param sociability 0 to 100
 * @param ambition 0 to 100
 * @param loyalty 0 to 100
 * @param aggression 0 to 100
 * @param greed 0 to 100
 */
public record BotTraits(int sociability, int ambition, int loyalty, int aggression, int greed)
{
	/** Mixed into the bot id so the traits' dice differ from any other roll seeded by the id. */
	private static final long SALT = 0x5DEECE66DL ^ 0x7472616974L; // "trait"

	public BotTraits
	{
		sociability = clamp(sociability);
		ambition = clamp(ambition);
		loyalty = clamp(loyalty);
		aggression = clamp(aggression);
		greed = clamp(greed);
	}

	/** Four traits and a middling greed (50). */
	public BotTraits(int sociability, int ambition, int loyalty, int aggression)
	{
		this(sociability, ambition, loyalty, aggression, 50);
	}

	/**
	 * @param botId the bot's row id
	 * @return its traits, always the same for the same id
	 */
	public static BotTraits roll(long botId)
	{
		final Random dice = new Random(botId ^ SALT);
		return new BotTraits(trait(dice), trait(dice), trait(dice), trait(dice), trait(dice)); // greed rolled last, so the first four are what they always were
	}

	/**
	 * @param value the stored {@code traits} object ({@code {"sociability":..,"ambition":..,"loyalty":..,"aggression":..,"greed":..}})
	 * @param botId the bot's row id: a save from before greed existed gets the greed its id rolls, its other four kept
	 * @return the traits, or null when it is missing or incomplete
	 */
	public static BotTraits fromJson(Object value, long botId)
	{
		if ((value instanceof Map<?, ?> map) && (map.get("sociability") instanceof Number s) && (map.get("ambition") instanceof Number a) && (map.get("loyalty") instanceof Number l) && (map.get("aggression") instanceof Number g))
		{
			final int greed = (map.get("greed") instanceof Number n) ? n.intValue() : roll(botId).greed();
			return new BotTraits(s.intValue(), a.intValue(), l.intValue(), g.intValue(), greed);
		}
		return null;
	}

	/** @return the {@code traits} object as stored */
	public String toJson()
	{
		return "{\"sociability\":" + sociability + ",\"ambition\":" + ambition + ",\"loyalty\":" + loyalty + ",\"aggression\":" + aggression + ",\"greed\":" + greed + "}";
	}

	/** @return the traits in plain words for a GM, e.g. "sociability 62, ambition 40, loyalty 71, aggression 18, greed 55" */
	public String describe()
	{
		return "sociability " + sociability + ", ambition " + ambition + ", loyalty " + loyalty + ", aggression " + aggression + ", greed " + greed;
	}

	private static int trait(Random dice)
	{
		return (int) Math.round((dice.nextInt(101) + dice.nextInt(101)) / 2.0);
	}

	private static int clamp(int value)
	{
		return Math.max(0, Math.min(100, value));
	}
}
