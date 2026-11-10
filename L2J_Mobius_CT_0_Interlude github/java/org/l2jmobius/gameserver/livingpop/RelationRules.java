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

import java.util.Random;

import org.l2jmobius.gameserver.livingpop.Relationships.Memory;

/**
 * What a living bot does about what it remembers (FPC-414, Living Relationships phase 4). Memory changes willingness,
 * never the game rules: a bot that resents a player refuses that player's party invites and clan requests and never
 * offers them a party; trust makes it offer to that player first and adds to a clan's yes. The level gap and every
 * other rule stay as they are. Pure: no game classes.
 */
public final class RelationRules
{
	private RelationRules()
	{
	}

	/**
	 * @param resentRefuseAbove resentment at or above this refuses party invites and clan requests (30 = one kill)
	 * @param resentAvoidAbove resentment at or above this keeps the bot from offering a party (15 = one attack)
	 * @param trustOfferWeight how much more likely a fully trusted player is asked first than a stranger (0 = no preference)
	 * @param trustClanBonusPercent percent a fully trusted player adds to a clan's chance of saying yes
	 */
	public record Settings(int resentRefuseAbove, int resentAvoidAbove, double trustOfferWeight, double trustClanBonusPercent)
	{
	}

	public static final Settings DEFAULTS = new Settings(30, 15, 2.0, 20.0);

	private static volatile Settings _settings = DEFAULTS;

	/** @return the rules in use (module.ini) */
	public static Settings settings()
	{
		return _settings;
	}

	/** @param settings the rules to use from now on (null keeps the defaults) */
	public static void setSettings(Settings settings)
	{
		_settings = (settings == null) ? DEFAULTS : settings;
	}

	/**
	 * @param memory what the bot remembers about the player, or null
	 * @param settings the rules
	 * @return whether it refuses this player's party invite or clan request
	 */
	public static boolean refuses(Memory memory, Settings settings)
	{
		return (memory != null) && (settings.resentRefuseAbove() > 0) && (memory.resentment() >= settings.resentRefuseAbove());
	}

	/**
	 * @param memory what the bot remembers about the player, or null
	 * @param settings the rules
	 * @return whether it keeps from offering this player a party
	 */
	public static boolean avoids(Memory memory, Settings settings)
	{
		return refuses(memory, settings) || ((memory != null) && (settings.resentAvoidAbove() > 0) && (memory.resentment() >= settings.resentAvoidAbove()));
	}

	/** @return how far the player's trust is above the start, from 0 to 1 (distrust counts as 0) */
	static double trustAbove(Memory memory)
	{
		return (memory == null) ? 0.0 : Math.max(0, memory.trust() - Relationships.TRUST_START) / (double) (100 - Relationships.TRUST_START);
	}

	/**
	 * @param memory what the bot remembers about the player, or null
	 * @param settings the rules
	 * @return the weight of this player when the bot picks whom to offer a party (1 for a stranger)
	 */
	public static double offerWeight(Memory memory, Settings settings)
	{
		return 1.0 + (Math.max(0.0, settings.trustOfferWeight()) * trustAbove(memory));
	}

	/**
	 * @param weights the weight of each choice (none negative)
	 * @param random the dice
	 * @return the index picked in proportion to its weight, or -1 when there is nothing to pick
	 */
	public static int pick(double[] weights, Random random)
	{
		double total = 0.0;
		for (double weight : weights)
		{
			total += Math.max(0.0, weight);
		}
		if (total <= 0.0)
		{
			return -1;
		}
		double roll = random.nextDouble() * total;
		for (int i = 0; i < weights.length; i++)
		{
			roll -= Math.max(0.0, weights[i]);
			if (roll < 0.0)
			{
				return i;
			}
		}
		return weights.length - 1;
	}

	/**
	 * @param chance the chance of yes without the bot's memory, from 0 to 1
	 * @param memory what the deciding bot remembers about the player, or null
	 * @param settings the rules
	 * @return the chance with trust added, at most 1
	 */
	public static double withTrust(double chance, Memory memory, Settings settings)
	{
		return Math.max(0.0, Math.min(1.0, chance + ((Math.max(0.0, settings.trustClanBonusPercent()) / 100.0) * trustAbove(memory))));
	}

	private static String pick(Random random, String... lines)
	{
		return lines[random.nextInt(lines.length)];
	}

	/**
	 * @param traits the bot's personality, or null
	 * @param random the dice
	 * @return what it says when it refuses a party with a player it resents
	 */
	public static String partyRefusal(BotTraits traits, Random random)
	{
		return ((traits != null) && (traits.aggression() >= LivingVoice.HIGH_TRAIT)) ? pick(random, "lol no. not after what u did", "no. not with you", "u serious? no") : pick(random, "sorry, not with you", "nah, ill pass", "no thanks");
	}

	/**
	 * @param traits the leader's personality, or null
	 * @param random the dice
	 * @return what a clan leader says when it refuses a player it resents
	 */
	public static String clanRefusal(BotTraits traits, Random random)
	{
		return ((traits != null) && (traits.aggression() >= LivingVoice.HIGH_TRAIT)) ? pick(random, "Not after what you did. No.", "You? Not a chance.") : pick(random, "Sorry, you're not welcome in our clan.", "No, I don't think that would work out.");
	}
}
