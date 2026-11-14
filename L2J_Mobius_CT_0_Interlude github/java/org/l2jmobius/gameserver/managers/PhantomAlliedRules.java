/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.managers;

import java.util.Collection;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The rules of allied parties (FPC-475), the bot parties a player brings into its command channel: the orders a player
 * types for them, how a new one is numbered, and which tank of the channel is its main tank. Pure logic, no world
 * access, so it is tested on its own; {@link PhantomPartyManager} does the rest.
 */
public final class PhantomAlliedRules
{
	/** The most allied parties a player leads: with its own party, five, the most Frintezza lets in. */
	public static final int MAX_ALLIED_PARTIES = 4;

	/** What an allied party order asks for. */
	public enum Kind
	{
		FORM_PHANTOMS,
		FORM_LIVING,
		LIST,
		DISMISS_ONE,
		DISMISS_ALL
	}

	/**
	 * One allied party order.
	 * @param kind what it asks for
	 * @param number the allied party it names (DISMISS_ONE), else 0
	 */
	public record Order(Kind kind, int number)
	{
	}

	private static final Pattern FORM_PHANTOMS = Pattern.compile("raid party(?: phantoms?)?");
	private static final Pattern FORM_LIVING = Pattern.compile("raid party (?:living|living bots|bots)");
	private static final Pattern LIST = Pattern.compile("raid parties|allied parties");
	private static final Pattern DISMISS_ONE = Pattern.compile("dismiss (?:raid |allied )?party ([1-9])");
	private static final Pattern DISMISS_ALL = Pattern.compile("dismiss (?:all )?(?:raid parties|allied parties|allies)");

	private PhantomAlliedRules()
	{
	}

	/**
	 * @param line what the player typed in party chat; only a whole line that is the order counts, so "raid party at 8?"
	 *            stays plain chat
	 * @return the order, or {@code null} when the line is none
	 */
	public static Order parse(String line)
	{
		if (line == null)
		{
			return null;
		}
		final String text = line.toLowerCase().trim().replaceAll("\\s+", " ");
		if (FORM_PHANTOMS.matcher(text).matches())
		{
			return new Order(Kind.FORM_PHANTOMS, 0);
		}
		if (FORM_LIVING.matcher(text).matches())
		{
			return new Order(Kind.FORM_LIVING, 0);
		}
		if (LIST.matcher(text).matches())
		{
			return new Order(Kind.LIST, 0);
		}
		final Matcher one = DISMISS_ONE.matcher(text);
		if (one.matches())
		{
			return new Order(Kind.DISMISS_ONE, Integer.parseInt(one.group(1)));
		}
		if (DISMISS_ALL.matcher(text).matches())
		{
			return new Order(Kind.DISMISS_ALL, 0);
		}
		return null;
	}

	/**
	 * @param taken the numbers the player's allied parties already have
	 * @return the number a new allied party gets: the lowest one free, from 1
	 */
	public static int nextNumber(Collection<Integer> taken)
	{
		int number = 1;
		while (taken.contains(number))
		{
			number++;
		}
		return number;
	}

	/**
	 * Whether the player may start the command channel its allied parties join. Without the retail rule the server forms
	 * it for anyone. With it, the stock invite rule applies (as RequestExAskJoinMPCC): the leader of a level 5 or higher
	 * clan, a carrier of a Strategy Guide, or a Baron or higher who knows Clan Imperium. A channel the player already
	 * leads needs nothing more.
	 * @param retailRule FakePlayerAlliedRetailChannel
	 * @param leadsChannel the player already leads a command channel
	 * @param leadsLevel5Clan the player leads a clan of level 5 or more
	 * @param hasStrategyGuide the player carries a Strategy Guide (item 8871)
	 * @param baronWithImperium the player is Baron rank or higher and knows Clan Imperium (skill 391)
	 * @return whether the channel may be formed
	 */
	public static boolean mayFormChannel(boolean retailRule, boolean leadsChannel, boolean leadsLevel5Clan, boolean hasStrategyGuide, boolean baronWithImperium)
	{
		return !retailRule || leadsChannel || leadsLevel5Clan || hasStrategyGuide || baronWithImperium;
	}

	/**
	 * Orders the channel's tanks for the main tank line: the tank of the player's own party first (rank 0), then the
	 * allied parties' in their numbers, the lower object id first within one party.
	 * @return negative when tank a comes before tank b
	 */
	public static int compareTanks(int rankA, int objectIdA, int rankB, int objectIdB)
	{
		return (rankA != rankB) ? Integer.compare(rankA, rankB) : Integer.compare(objectIdA, objectIdB);
	}
}
