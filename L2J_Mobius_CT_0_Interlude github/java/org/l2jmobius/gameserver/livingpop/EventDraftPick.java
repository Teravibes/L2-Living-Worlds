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
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Which Living Population bots a module's PvP event drafts ({@code ModuleTeams.draft}): the bots within a level window whose class the event
 * accepts, minus the ones that must never be pulled away (a player's autopilot character, a bot the hot/cold handoff refuses to pin, one in a real
 * Olympiad game or on a siege field, one already drafted, and any other unsafe case the caller found), nearest level first and random among equals.
 * The exclusions arrive as booleans, so this holds no game types. Pure.
 */
public final class EventDraftPick
{
	/**
	 * One bot as the caller read it.
	 * @param id the bot's row id
	 * @param level its level now
	 * @param classOk whether the event accepts its class
	 * @param pilot a real player's character on autopilot (never drafted)
	 * @param pinRefused what {@code HotColdHandoff.pin} refuses (hot-locked while not live, an orphan, or one the model keeps cold: a raid, a siege, a clan quest, logged off)
	 * @param olympiadGame in a real Olympiad game (or its queue)
	 * @param onSiege on a siege field
	 * @param drafted already drafted by an event
	 * @param unsafe any other reason found by the caller (dead, in a duel, in an instance, in a player's party, in a store trade)
	 */
	public record Candidate(long id, int level, boolean classOk, boolean pilot, boolean pinRefused, boolean olympiadGame, boolean onSiege, boolean drafted, boolean unsafe)
	{
		/** @return whether the bot may be drafted at all, apart from its level */
		public boolean free()
		{
			return classOk && !pilot && !pinRefused && !olympiadGame && !onSiege && !drafted && !unsafe;
		}
	}

	/** @return whether a bot's level is within {@code spread} (at least 0) of {@code level} */
	public static boolean inWindow(int botLevel, int level, int spread)
	{
		return Math.abs(botLevel - level) <= Math.max(0, spread);
	}

	private EventDraftPick()
	{
	}

	/**
	 * @param candidates the bots
	 * @param level the level the event centres on
	 * @param spread how many levels either side count
	 * @param count how many to take at most
	 * @param random breaks ties between bots of the same distance
	 * @return the ids of up to {@code count} free bots within {@code level} plus or minus {@code spread}, nearest level first, then random
	 */
	public static List<Long> pick(List<Candidate> candidates, int level, int spread, int count, Random random)
	{
		final List<Long> picked = new ArrayList<>();
		if ((candidates == null) || (count <= 0))
		{
			return picked;
		}
		final List<Candidate> pool = new ArrayList<>();
		for (Candidate candidate : candidates)
		{
			if (candidate.free() && inWindow(candidate.level(), level, spread))
			{
				pool.add(candidate);
			}
		}
		Collections.shuffle(pool, random); // the sort below is stable: equals keep this random order
		pool.sort((a, b) -> Integer.compare(Math.abs(a.level() - level), Math.abs(b.level() - level)));
		for (Candidate candidate : pool)
		{
			if (picked.size() >= count)
			{
				break;
			}
			picked.add(candidate.id());
		}
		return picked;
	}
}
