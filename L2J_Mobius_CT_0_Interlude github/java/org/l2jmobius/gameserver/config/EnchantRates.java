/*
 * Copyright (c) 2013 L2jMobius
 * 
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 * 
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 * 
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package org.l2jmobius.gameserver.config;

/**
 * Parsing and lookup for the optional enchant success chance settings in Player.ini. It only uses the JDK, so it can
 * be tested on its own.
 * <p>
 * A setting is a blank value (not set, the datapack chance is used), one number (every level), or a comma separated
 * list of numbers (one per level, counting from the first). Each number is a percent from 0 to 100. A list that is
 * shorter than the levels asked for leaves the remaining levels on the datapack chance. Any invalid value switches the
 * whole setting off, so a typo never silently changes the odds.
 */
public final class EnchantRates
{
	/**
	 * Item enchant levels a rate list can name: the chance of enchanting from +0 up to and including +15. A list with
	 * all of them also sets every level above, up to the scroll's maxEnchant (the last entry repeats).
	 */
	public static final int ITEM_LEVELS = 16;
	
	private EnchantRates()
	{
	}
	
	/**
	 * @param value the raw setting text
	 * @return the percents, or {@code null} when the setting is blank or invalid
	 */
	public static int[] parse(String value)
	{
		if (value == null)
		{
			return null;
		}
		
		final String text = value.trim();
		if (text.isEmpty())
		{
			return null;
		}
		
		final String[] parts = text.split(",");
		final int[] rates = new int[parts.length];
		for (int i = 0; i < parts.length; i++)
		{
			try
			{
				final int percent = Integer.parseInt(parts[i].trim());
				if ((percent < 0) || (percent > 100))
				{
					return null;
				}
				rates[i] = percent;
			}
			catch (NumberFormatException e)
			{
				return null;
			}
		}
		return rates;
	}
	
	/**
	 * @param rates the parsed setting, or {@code null} when not set
	 * @param index the zero based level asked for
	 * @param dataChance the chance from the datapack, used when the setting does not cover this level
	 * @return the chance to use
	 */
	public static int override(int[] rates, int index, int dataChance)
	{
		if ((rates == null) || (index < 0))
		{
			return dataChance;
		}
		if (rates.length == 1)
		{
			return rates[0];
		}
		return index < rates.length ? rates[index] : dataChance;
	}
	
	/**
	 * Like {@link #override}, for items. A list that names all {@link #ITEM_LEVELS} levels keeps using its last entry
	 * (+15 to +16) for every level above, so a raised maxEnchant stays consistent. The scroll's maxEnchant is the cap
	 * (above it the scroll is refused, which is 0%).
	 * @param rates the parsed setting, or {@code null} when not set
	 * @param index the zero based current enchant level
	 * @param dataChance the chance from the datapack, kept as it is (fractions included) when the setting does not cover the level
	 * @return the chance to use
	 */
	public static double itemChance(int[] rates, int index, double dataChance)
	{
		if ((rates == null) || (index < 0))
		{
			return dataChance;
		}
		if ((rates.length >= ITEM_LEVELS) && (index >= ITEM_LEVELS))
		{
			return rates[ITEM_LEVELS - 1];
		}
		if (rates.length == 1)
		{
			return rates[0];
		}
		return index < rates.length ? rates[index] : dataChance;
	}
	
	/**
	 * Skill enchant routes run +1 to +30 at skill levels 101-130, 141-170 and 201-230.
	 * @param skillLevel the enchanted skill level being attempted
	 * @return the step from 1 to 30, or 0 when the level is not an enchant level
	 */
	public static int skillStep(int skillLevel)
	{
		if ((skillLevel >= 101) && (skillLevel <= 130))
		{
			return skillLevel - 100;
		}
		if ((skillLevel >= 141) && (skillLevel <= 170))
		{
			return skillLevel - 140;
		}
		if ((skillLevel >= 201) && (skillLevel <= 230))
		{
			return skillLevel - 200;
		}
		return 0;
	}
}
