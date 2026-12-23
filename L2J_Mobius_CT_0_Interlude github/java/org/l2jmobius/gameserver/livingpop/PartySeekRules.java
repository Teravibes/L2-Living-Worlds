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

/**
 * The pure rules of {@link PartySeekers} (FPC-774 to 776): who is free, how likely a bot answers, whether its class
 * fits a shout for members, and what it says. No game state, so the tests run it alone.
 */
public final class PartySeekRules
{
	/** A bot answers a player looking for a group or for members within this many levels (a level ask used 3 before). */
	public static final int SEEK_LEVEL_FIT = 5;

	private PartySeekRules()
	{
	}

	/**
	 * @param wantsParty whether the bot last wanted a group
	 * @param hunting whether it is out hunting
	 * @return how likely it is picked to answer, against the others: a bot that wants a group most, one out hunting more
	 *         than one in town or on the road
	 */
	public static double weight(boolean wantsParty, boolean hunting)
	{
		return (wantsParty ? 3.0 : 1.0) * (hunting ? 1.0 : 0.5);
	}

	/**
	 * @param wantedRole the role asked for (a PartyRole name)
	 * @param wantedClassId the class asked for, or 0 for any class of the role
	 * @param wantedRace the race asked for, or null for any
	 * @param role the bot's role
	 * @param classId the bot's class
	 * @param race the bot's race
	 * @param <R> the role type
	 * @param <A> the race type
	 * @return whether the bot is what the shout asked for
	 */
	public static <R, A> boolean fitsRecruit(R wantedRole, int wantedClassId, A wantedRace, R role, int classId, A race)
	{
		if (wantedClassId > 0)
		{
			return wantedClassId == classId;
		}
		return (wantedRole != null) && wantedRole.equals(role) && ((wantedRace == null) || wantedRace.equals(race));
	}

	/**
	 * @param role a PartyRole name
	 * @return how players say it
	 */
	public static String roleWord(String role)
	{
		if (role == null)
		{
			return "dd";
		}
		switch (role)
		{
			case "TANK":
				return "tank";
			case "HEALER":
				return "healer";
			case "BUFFER":
				return "buffer";
			case "NUKER":
				return "nuker";
			case "ARCHER":
				return "archer";
			case "DAGGER":
				return "dagger";
			case "SINGER":
				return "sws";
			case "DANCER":
				return "bd";
			case "BOUNTY_HUNTER":
				return "spoiler";
			default:
				return "dd";
		}
	}

	/** @return the room chat line of a bot that entered a player's party room ("41 Shillien Knight, inv?") */
	public static String roomChatLine(int level, String className, Random random)
	{
		return pick(random, level + " " + className + ", inv?", "hi, lvl " + level + " " + className + " here, can join?", "lvl " + level + " " + className + ", inv pls");
	}

	/** @return the whisper of a bot far from a player's room ("saw ur pt room, im lvl 41 Shillien Knight, can i join?") */
	public static String roomWhisperLine(int level, String className, Random random)
	{
		return pick(random, "saw ur pt room, im lvl " + level + " " + className + ", can i join?", "hey, still need ppl? lvl " + level + " " + className + " here", "yo, lvl " + level + " " + className + ", got room for me?");
	}

	/** @return the whisper of a bot asking to join a player who asked for a level ("hey can i join? im lvl 41 Shillien Knight") */
	public static String joinLine(int level, String className, Random random)
	{
		return pick(random, "hey can i join? im lvl " + level + " " + className, "lvl " + level + " " + className + " here, inv?", "im " + level + " " + className + ", can join if u want");
	}

	/** @return the whisper of a bot answering a shout for a role ("u need a healer? im lvl 41 Bishop, can join") */
	public static String recruitLine(String wanted, int level, String className, Random random)
	{
		return pick(random, "u need a " + wanted + "? im lvl " + level + " " + className + ", can join", "lvl " + level + " " + className + " here, still need " + wanted + "?", "im " + level + " " + className + ", inv me if u still need one");
	}

	/**
	 * @param seats free seats in the party
	 * @param where where the party hunts
	 * @param minLevel the lowest level it takes
	 * @param maxLevel the highest level it takes
	 * @param leads whether the bot that speaks leads the party
	 * @param unasked whether the bot offers on its own (to a player looking for a party), not answering their whisper
	 * @param random the random source
	 * @return its offer of a free seat ("we need 1 more at Cruma Tower, lvl 31-51, want in?")
	 */
	public static String seatLine(int seats, String where, int minLevel, int maxLevel, boolean leads, boolean unasked, Random random)
	{
		final String place = ((where == null) || where.isBlank()) ? "" : (" at " + where);
		final String need = (seats <= 1) ? "1 more" : (seats + " more");
		final String range = minLevel + "-" + maxLevel;
		final String offer = unasked ? pick(random, "we need " + need + place + ", lvl " + range + ", want in?", "got " + ((seats <= 1) ? "a spot" : (seats + " spots")) + " in our pt" + place + ", lvl " + range + ", wanna join?") : pick(random, "im in a pt but we got room" + place + ", want to join?", "we need " + need + place + ", want in?");
		return leads ? offer : (offer + " ill tell our lead");
	}

	private static String pick(Random random, String... lines)
	{
		return lines[(random == null) ? 0 : random.nextInt(lines.length)];
	}
}
