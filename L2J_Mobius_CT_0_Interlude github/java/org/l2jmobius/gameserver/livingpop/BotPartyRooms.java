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
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.managers.CursedWeaponsManager;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchRoom;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchRoomList;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchWaitingList;
import org.l2jmobius.gameserver.network.serverpackets.AskJoinParty;
import org.l2jmobius.gameserver.network.serverpackets.ExManagePartyRoomMember;

/**
 * Puts live (hot) bots in the server's party matching window for real players ({@link PartyRoomRules} says who shows
 * what): a partyless bot that wants a group stands in the waiting list (a player invites it by name as for any bot), and
 * a bot that leads a party with seats open keeps a real party room that players join through the normal window. A
 * player who joins the room gets the stock party invite from the bot; the stock answer handler seats them. Hot bots
 * only: cold bots are not characters in the world, so the window cannot list them. Called from the hot sync on the game
 * pool, after the bots' parties are made.
 * shortcut: cold bots are not in the party window (it lists only characters in the world); upgrade only if cold bots ever get characters.
 */
public final class BotPartyRooms
{
	/** A live bot, its character, and whether it serves in a real player's party. */
	public record Hot(ColdBot bot, Player player, boolean serving)
	{
	}
	
	private static final Logger LOGGER = Logger.getLogger(BotPartyRooms.class.getName());
	/** A room stays open this many passes of showing nothing (a short town trip must not boot the players in it). */
	private static final int CLOSE_AFTER_PASSES = 4;
	/** Bot character object id to how many passes in a row it showed nothing while keeping a room. */
	private static final Map<Integer, Integer> IDLE = new HashMap<>();
	/** Bot character object id to the id of the room it keeps. */
	private static final Map<Integer, Integer> ROOMS = new HashMap<>();
	/** Object ids of room joiners already invited (to the room id), so a refusal is not asked again.
	 * shortcut: a joiner is asked once per room, not again after a decline; upgrade to a re-ask after a few minutes if players report missing it. */
	private static final Map<Integer, Integer> INVITED = new HashMap<>();
	
	/** module.ini PartyRooms: off, the sync only takes bots out of the party window. */
	private static volatile boolean _enabled = true;
	
	private BotPartyRooms()
	{
	}
	
	/** @param on module.ini PartyRooms */
	public static void setEnabled(boolean on)
	{
		_enabled = on;
	}
	
	/**
	 * Brings the window in line with the live bots: lists, opens, updates and closes as {@link PartyRoomRules#show} says,
	 * and drops a room whose bot is gone from the live set (cooled or lost).
	 * @param hot the live bots
	 */
	public static synchronized void sync(Collection<Hot> hot)
	{
		if (!_enabled)
		{
			for (Hot entry : hot)
			{
				withdraw(entry.player()); // switched off: out of the waiting list, rooms closed
			}
			return;
		}
		final Set<Integer> seen = new HashSet<>();
		for (Hot entry : hot)
		{
			final Player live = entry.player();
			seen.add(live.getObjectId());
			try
			{
				apply(entry);
			}
			catch (Exception e)
			{
				LOGGER.warning("BotPartyRooms: could not update " + live.getName() + ": " + e.getMessage());
			}
		}
		for (Integer owner : new ArrayList<>(ROOMS.keySet()))
		{
			if (!seen.contains(owner))
			{
				closeRoom(owner);
			}
		}
		INVITED.values().removeIf(room -> PartyMatchRoomList.getInstance().getRoom(room) == null);
	}
	
	/** A live bot is leaving the world (it cools): out of the waiting list, its room closed. */
	public static synchronized void withdraw(Player live)
	{
		PartyMatchWaitingList.getInstance().removePlayer(live);
		closeRoom(live.getObjectId());
	}
	
	private static void apply(Hot entry)
	{
		final ColdBot bot = entry.bot();
		final Player live = entry.player();
		if (live.isDead())
		{
			withdraw(live); // a dead leader neither waits nor keeps a room
			return;
		}
		final Party party = live.getParty();
		final PartyMatchRoom mine = ownRoom(live);
		final boolean blocked = (CursedWeaponsManager.getInstance().checkOwnsWeaponId(live.getObjectId()) >= 0) || (live.isInPartyMatchRoom() && (mine == null)); // in a player's room: theirs to run
		final PartyRoomRules.Show show = PartyRoomRules.show(bot.wantsParty(), (party == null) ? 1 : party.getMemberCount(), (party == null) || party.isLeader(live), entry.serving(), ColdLife.isHunting(bot.getActivity()), blocked);
		final PartyMatchWaitingList waiting = PartyMatchWaitingList.getInstance();
		if (show == PartyRoomRules.Show.WAITING_LIST)
		{
			closeRoom(live.getObjectId());
			waiting.addPlayer(live);
			return;
		}
		waiting.removePlayer(live);
		if (show == PartyRoomRules.Show.NOTHING)
		{
			if ((mine != null) && (IDLE.merge(live.getObjectId(), 1, Integer::sum) < CLOSE_AFTER_PASSES))
			{
				return; // keep the room through a short break
			}
			closeRoom(live.getObjectId());
			return;
		}
		IDLE.remove(live.getObjectId());
		PartyMatchRoom room = mine;
		if (room == null)
		{
			room = openRoom(bot, live, party);
		}
		if (room == null)
		{
			return;
		}
		seatPartyMembers(room, party);
		inviteJoiners(bot, live, party, room);
	}
	
	/** @return the room this character owns and this class opened, or null (a stale record is dropped) */
	private static PartyMatchRoom ownRoom(Player live)
	{
		final Integer id = ROOMS.get(live.getObjectId());
		final PartyMatchRoom room = (id == null) ? null : PartyMatchRoomList.getInstance().getRoom(id);
		if ((room != null) && (room.getOwner() == live))
		{
			return room;
		}
		ROOMS.remove(live.getObjectId());
		return null;
	}
	
	/** Opens a room as the party window does: owner first, the rest of its party in it. */
	private static PartyMatchRoom openRoom(ColdBot bot, Player live, Party party)
	{
		final PartyMatchRoomList list = PartyMatchRoomList.getInstance();
		final int id;
		final PartyMatchRoom room;
		synchronized (list) // addPartyMatchRoom is synchronized on the list too: the id is read and taken in one step
		{
			id = list.getMaxId();
			if (list.getRoom(id) != null)
			{
				return null; // a player's room took this id: the next pass tries again
			}
			room = new PartyMatchRoom(id, PartyRoomRules.title(bot.getZone()), party.getDistributionType().getId(), PartyRoomRules.minLevel(live.getLevel(), LivingPopulationManager.PARTY_LEVEL_GAP), PartyRoomRules.maxLevel(live.getLevel(), LivingPopulationManager.PARTY_LEVEL_GAP, PartyRoomRules.playableCap(org.l2jmobius.gameserver.config.PlayerConfig.PLAYER_MAXIMUM_LEVEL)), PartyRoomRules.MAX_MEMBERS, live);
			list.addPartyMatchRoom(id, room);
		}
		live.setPartyRoom(id);
		ROOMS.put(live.getObjectId(), id);
		return room;
	}
	
	/** Keeps the room's bot members equal to the owner's party: a bot that joined is added, one that left is taken out. Real players join the room themselves. */
	private static void seatPartyMembers(PartyMatchRoom room, Party party)
	{
		final PhantomManager phantoms = PhantomManager.getInstance();
		synchronized (room) // the room's member list is a plain list that the stock packets change too
		{
			for (Player member : party.getMembers())
			{
				if ((member != null) && phantoms.isPhantom(member) && !room.getPartyMembers().contains(member) && !member.isInPartyMatchRoom()) // bots only: a player who pressed Exit stays out (FPC-871)
				{
					member.setPartyRoom(room.getId());
					room.addMember(member);
					for (Player inRoom : new ArrayList<>(room.getPartyMembers()))
					{
						inRoom.sendPacket(new ExManagePartyRoomMember(member, room, 0));
					}
				}
			}
			for (Player inRoom : new ArrayList<>(room.getPartyMembers()))
			{
				if ((inRoom != room.getOwner()) && phantoms.isPhantom(inRoom) && (inRoom.getParty() != party))
				{
					inRoom.setPartyRoom(0);
					room.deleteMember(inRoom);
				}
			}
		}
	}
	
	/**
	 * The leader asks each real player who joined the room, once, with the stock invite. Not a player it resents, not one
	 * who is busy or banned (it asks again on a later pass), nothing while the party is full or an invite is out.
	 */
	private static void inviteJoiners(ColdBot bot, Player live, Party party, PartyMatchRoom room)
	{
		final List<Player> inRoom;
		synchronized (room)
		{
			inRoom = new ArrayList<>(room.getPartyMembers());
		}
		for (Player joiner : inRoom)
		{
			if ((joiner == live) || PhantomManager.getInstance().isPhantom(joiner) || joiner.isInParty() || (INVITED.get(joiner.getObjectId()) != null) || (joiner.getClient() == null) || !joiner.isOnline())
			{
				continue;
			}
			if (RelationRules.refuses(bot.getRelationships().memory(joiner.getObjectId(), System.currentTimeMillis()), RelationRules.settings()))
			{
				INVITED.put(joiner.getObjectId(), room.getId()); // it resents them: no invite, and no second look
				continue;
			}
			if (joiner.isPartyBanned() || joiner.isProcessingRequest() || live.isProcessingRequest() || (party.getRetainedMemberCount() >= PartyRoomRules.MAX_MEMBERS) || (party.getPendingInvitation() && !party.isInvitationRequestExpired()))
			{
				continue; // busy now: the next pass asks
			}
			INVITED.put(joiner.getObjectId(), room.getId());
			live.onTransactionRequest(joiner);
			joiner.sendPacket(new AskJoinParty(live.getName(), party.getDistributionType()));
			party.setPendingInvitation(true);
			bot.getDecisions().add(LivingClock.now(), null, "Asked " + joiner.getName() + " to group: they joined its party room");
		}
	}
	
	private static void closeRoom(int ownerId)
	{
		IDLE.remove(ownerId);
		final Integer id = ROOMS.remove(ownerId);
		final PartyMatchRoom room = (id == null) ? null : PartyMatchRoomList.getInstance().getRoom(id);
		if (room == null)
		{
			return; // already closed (the owner left it, or a stock packet deleted it)
		}
		try
		{
			synchronized (room)
			{
				PartyMatchRoomList.getInstance().deleteRoom(id);
			}
		}
		catch (NullPointerException e)
		{
			// deleted by a stock packet between the look and the delete: nothing left to close
		}
	}
}
