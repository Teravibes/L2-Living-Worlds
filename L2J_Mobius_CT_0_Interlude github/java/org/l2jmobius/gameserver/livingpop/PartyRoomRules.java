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

/**
 * What a live (hot) bot shows real players in the server's party matching window: a partyless bot that wants a group
 * stands in the waiting list, and a bot that leads a party with seats open keeps a party room. Pure rules (no game
 * objects), so the live sync and the tests use the same code. Cold bots show nothing: the window lists only characters
 * in the world.
 */
public final class PartyRoomRules
{
	/** What the bot shows. */
	public enum Show
	{
		NOTHING,
		WAITING_LIST,
		ROOM
	}
	
	/** The game's party limit (and so a room's size). */
	public static final int MAX_MEMBERS = 9;
	/** The longest room title it writes (the client's title box is short). */
	static final int TITLE_MAX = 30;
	
	private PartyRoomRules()
	{
	}
	
	/**
	 * @param wantsParty whether the bot last wanted a group
	 * @param partyMembers how many are in its game party (0 or 1 when it has none)
	 * @param leads whether it leads its party (true when it has none)
	 * @param serving whether it serves in a real player's party (that party's AI drives it)
	 * @param hunting whether its life step is hunting (not on the road, in town, resting, fishing)
	 * @param blocked whether it cannot group now (a cursed weapon's bearer, answering an invite, in someone else's room)
	 * @return what to show: a waiting-list entry while alone and wanting a group, a room while it leads a party that has
	 *         open seats, nothing otherwise
	 */
	public static Show show(boolean wantsParty, int partyMembers, boolean leads, boolean serving, boolean hunting, boolean blocked)
	{
		if (serving || !hunting || blocked || !leads)
		{
			return Show.NOTHING;
		}
		if (partyMembers < 2)
		{
			return wantsParty ? Show.WAITING_LIST : Show.NOTHING;
		}
		return (partyMembers < MAX_MEMBERS) ? Show.ROOM : Show.NOTHING;
	}
	
	/**
	 * @param level the leader's level
	 * @param gap the levels either way a room takes (the same gap a bot asks a player to group within)
	 * @return the lowest level the room takes
	 */
	public static int minLevel(int level, int gap)
	{
		return Math.max(1, level - gap);
	}
	
	/**
	 * @param configured PlayerConfig.PLAYER_MAXIMUM_LEVEL, which the config loader stores one above Player.ini MaximumPlayerLevel
	 * @return the highest level a player can reach (Player.ini MaximumPlayerLevel)
	 */
	public static int playableCap(int configured)
	{
		return configured - 1;
	}
	
	/**
	 * @param level the leader's level
	 * @param gap the levels either way a room takes
	 * @param cap the server's highest player level (Player.ini MaximumPlayerLevel, see {@link #playableCap})
	 * @return the highest level the room takes, never below the leader's own
	 */
	public static int maxLevel(int level, int gap, int cap)
	{
		return Math.min(Math.max(cap, level), level + gap);
	}
	
	/**
	 * @param zone the zone the party hunts (null or blank when unknown)
	 * @return the room's title
	 */
	public static String title(String zone)
	{
		final String text = ((zone == null) || zone.isBlank()) ? "Hunting party" : ("Hunting " + zone.trim());
		return (text.length() <= TITLE_MAX) ? text : text.substring(0, TITLE_MAX);
	}
}
