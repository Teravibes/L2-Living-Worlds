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
package org.l2jmobius.gameserver.network.serverpackets;

import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchRoom;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchRoomList;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.ServerPackets;

/**
 * @author Gnacik
 */
public class ListPartyWating extends ServerPacket
{
	/**
	 * Rooms per page. The Interlude client reads the list into an L2ParamStack built for 140 values (engine.dll ListPartyWatingPacket), 2 for the
	 * header and 8 per room, so 18 rooms already overrun it and crash NConsoleWnd::OnListPartyWating (FPC-866). Its title and leader tables hold
	 * 20 rooms (FPC-854). 16 rooms (130 values) stay inside both with room to spare.
	 */
	public static final int ROOMS_PER_PAGE = 16;
	
	private final Player _player;
	private final int _loc;
	private final int _lim;
	private final int _page;
	private final List<PartyMatchRoom> _rooms;
	
	public ListPartyWating(Player player, int auto, int location, int limit)
	{
		_player = player;
		_page = auto;
		_loc = location;
		_lim = limit;
		_rooms = new ArrayList<>();
	}
	
	@Override
	public void writeImpl(GameClient client, WritableBuffer buffer)
	{
		for (PartyMatchRoom room : PartyMatchRoomList.getInstance().getRooms())
		{
			if ((room.getMembers() < 1) || (room.getOwner() == null) || !room.getOwner().isOnline() || (room.getOwner().getPartyRoom() != room.getId()))
			{
				PartyMatchRoomList.getInstance().deleteRoom(room.getId());
				continue;
			}
			
			if ((_loc > 0) && (_loc != room.getLocation()))
			{
				continue;
			}
			
			if ((_lim == 0) && ((_player.getLevel() < room.getMinLevel()) || (_player.getLevel() > room.getMaxLevel())))
			{
				continue;
			}
			
			_rooms.add(room);
		}
		
		// The full list stays in _rooms (the Classic codec pages it itself); only the asked page goes on the wire.
		final int page = Math.max(1, _page);
		final int start = (int) Math.min((long) (page - 1) * ROOMS_PER_PAGE, _rooms.size());
		final int end = Math.min(start + ROOMS_PER_PAGE, _rooms.size());
		final List<PartyMatchRoom> shown = _rooms.subList(start, end);
		
		ServerPackets.PARTY_MATCH_LIST.writeId(this, buffer);
		buffer.writeInt(shown.isEmpty() ? 0 : 1);
		buffer.writeInt(shown.size());
		for (PartyMatchRoom room : shown)
		{
			buffer.writeInt(room.getId());
			buffer.writeString(room.getTitle());
			buffer.writeInt(room.getLocation());
			buffer.writeInt(room.getMinLevel());
			buffer.writeInt(room.getMaxLevel());
			buffer.writeInt(room.getMaxMembers());
			buffer.writeInt(room.getMembers());
			buffer.writeString(room.getOwner().getName());
		}
	}
}
