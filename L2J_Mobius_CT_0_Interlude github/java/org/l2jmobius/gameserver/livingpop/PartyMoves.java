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
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Where a party of living bots goes when its zone turns bad for all of it (FPC-699). A lost fight for the spot marks every
 * member to stay away from the zone, and a dry zone runs dry for all of them; each member then planned its own move and
 * read its own scroll to its own zone, so the party fell apart (about 4,400 lone moves a day in a tester's log). The first
 * member to plan such a move names the zone, and the others go to that zone too when it suits them, so they meet there
 * and hunt together again. Only the moves of members of one party in a short window are shared; nothing is saved.
 */
public final class PartyMoves
{
	/** How long the first member's pick holds for the others (sim time): its party plans within a tick or two. */
	static final long HOLD_MS = 30L * 60L * 1000L;

	private record Move(String zone, long at)
	{
	}

	private static final Map<Long, Move> MOVES = new ConcurrentHashMap<>();

	private PartyMoves()
	{
	}

	/**
	 * The zone a party member moves to when it leaves a zone it now avoids.
	 * @param party the member's party id (0: not in a party, its own pick stands)
	 * @param own the zone it picked for itself
	 * @param now the sim time
	 * @param suits whether a zone suits this member (its level, not one it avoids, one it may enter)
	 * @return the zone the party's first mover picked when it suits this member, otherwise its own pick (which the party then follows)
	 */
	public static String follow(long party, String own, long now, Predicate<String> suits)
	{
		if ((party == 0L) || (own == null))
		{
			return own;
		}
		MOVES.values().removeIf(move -> (now - move.at()) > HOLD_MS || (move.at() > now)); // stale, or from before a clock reset
		final Move shared = MOVES.get(party);
		if ((shared != null) && suits.test(shared.zone()))
		{
			return shared.zone();
		}
		MOVES.put(party, new Move(own, now));
		return own;
	}

	/** Forgets every shared move (a population reset). */
	public static void clear()
	{
		MOVES.clear();
	}
}
