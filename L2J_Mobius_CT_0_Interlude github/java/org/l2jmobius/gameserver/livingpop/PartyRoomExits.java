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

import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchRoom;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchRoomList;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.ExClosePartyRoom;

/**
 * Exit and Disband in the party room window (FPC-871). The stock handlers trusted the room number the client sent, let
 * anyone disband any room, and ignored Exit while the player was in a party with the room leader, so the window closed
 * on the client but the room stayed on the server. Here the player's real room is used, Exit always leaves, and a leader
 * who leaves a room that holds no other real player closes it (bots seated from the party must not inherit it).
 */
public final class PartyRoomExits
{
	private PartyRoomExits()
	{
	}
	
	/**
	 * @param player the player pressing Exit or Disband
	 * @param roomId the room number the client sent
	 * @return the room the player is really in: the sent one if they are a member, else the one that holds them, else null
	 */
	public static PartyMatchRoom roomOf(Player player, int roomId)
	{
		final PartyMatchRoomList list = PartyMatchRoomList.getInstance();
		final PartyMatchRoom sent = list.getRoom(roomId);
		if ((sent != null) && sent.getPartyMembers().contains(player))
		{
			return sent;
		}
		return list.getPlayerRoom(player);
	}
	
	/** Exit: the player leaves the room, partied with its leader or not. */
	public static void leave(Player player, int roomId)
	{
		final PartyMatchRoom room = roomOf(player, roomId);
		if (room == null)
		{
			clear(player); // the server has no room for them: close the client's stale window
			return;
		}
		if ((room.getOwner() == player) && !hasOtherRealPlayer(room, player))
		{
			PartyMatchRoomList.getInstance().deleteRoom(room.getId()); // tells every member and closes their windows
			return;
		}
		room.deleteMember(player); // a leader with real players in the room hands it to the next member (stock)
		player.sendPacket(SystemMessageId.YOU_HAVE_EXITED_FROM_THE_PARTY_ROOM);
		clear(player);
	}
	
	/** Disband: only the room's leader may close it. */
	public static void disband(Player player, int roomId)
	{
		final PartyMatchRoom room = roomOf(player, roomId);
		if (room == null)
		{
			clear(player);
			return;
		}
		if (room.getOwner() != player)
		{
			return;
		}
		PartyMatchRoomList.getInstance().deleteRoom(room.getId());
	}
	
	private static boolean hasOtherRealPlayer(PartyMatchRoom room, Player owner)
	{
		final PhantomManager phantoms = PhantomManager.getInstance();
		for (Player member : new ArrayList<>(room.getPartyMembers()))
		{
			if ((member != null) && (member != owner) && !phantoms.isPhantom(member))
			{
				return true;
			}
		}
		return false;
	}
	
	private static void clear(Player player)
	{
		player.setPartyRoom(0);
		player.sendPacket(new ExClosePartyRoom());
		player.broadcastUserInfo();
	}
}
