package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchRoom;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchRoomList;
import org.l2jmobius.gameserver.model.groups.matching.PartyMatchWaitingList;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.RequestPartyMatchDetail;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110ClientPackets;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.serverpackets.ActionFailed;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

/** Real dispatch and room join, using socket-free clients and in-memory player data. */
public final class P110PartyMatchingTest
{
	private static int checks;
	private static void check(boolean value, String message)
	{
		checks++;
		if (!value) throw new AssertionError(message);
	}
	private static byte[] ints(int... values)
	{
		var result = ByteBuffer.allocate(values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
		for (int value : values) result.putInt(value);
		return result.array();
	}
	private static final class Recorder extends GameClient
	{
		final List<ServerPacket> sent = new ArrayList<>();
		boolean closed;
		Recorder() throws Exception
		{
			super(new ProtocolTestConnection());
			selectProtocolProfile(ProtocolProfile.CLASSIC_110);
			setProtocolOk(true);
			field(this, "_classicCryptReady", true);
			setConnectionState(ConnectionState.IN_GAME);
		}
		@Override public void closeNow() { closed = true; }
		@Override public void sendPacket(ServerPacket packet) { sent.add(packet); }
	}
	private static Player player(int id, String name) throws Exception
	{
		Player player;
		if (name.equals("Joiner"))
		{
			var factory = Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110ActorWireTest").getDeclaredMethod("player");
			factory.setAccessible(true);
			player = (Player) factory.invoke(null);
		}
		else
		{
			player = (Player) allocate(Player.class);
			var stat = (org.l2jmobius.gameserver.model.actor.stat.PlayerStat) allocate(org.l2jmobius.gameserver.model.actor.stat.PlayerStat.class);
			field(player, "_stat", stat);
			field(stat, "_creature", player);
		}
		field(player.getStat(), "_level", (byte) 20);
		field(player, "_activeClass", 57);
		field(player, "_objectId", id);
		field(player, "_name", name);
		return player;
	}
	private static ClientPacket route(Recorder client, int opcode, byte[] body)
	{
		var wire = ByteBuffer.allocate(body.length + (opcode > 255 ? 3 : 1)).order(ByteOrder.LITTLE_ENDIAN);
		if (opcode > 255) wire.put((byte) 0xD0).putShort((short) opcode);
		else wire.put((byte) opcode);
		wire.put(body).flip();
		var input = ReadableBuffer.of(wire);
		var packet = P110ClientPackets.handle(input, client);
		if (packet == null) return null;
		packet.init(client, input);
		check(((ClientPacket) packet).read(), "dispatch decode " + Integer.toHexString(opcode));
		return (ClientPacket) packet;
	}
	private static void healthy(Recorder client)
	{
		check(!client.closed && !client.isClassicProtocolRejected(), "Party Matching closed the session");
	}
	public static void main(String[] args) throws Exception
	{
		// The donor treats a negative class count as an absent class filter.
		var sentinel = new Recorder();
		check(route(sentinel, 0x10031, ints(1, 1, 80, -1)) != null, "Classic no-class-filter sentinel rejected");
		healthy(sentinel);
		for (int count : new int[] {0, -1, Integer.MIN_VALUE})
		{
			var client = new Recorder();
			var request = route(client, 0x10031, ints(1, 1, 80, count));
			check(request != null, "waiting-list request refused");
			request.run();
			healthy(client);
		}
		var sequence = new Recorder();
		for (int opcode : new int[] {0x100DE, 0x100D3, 0x100D8})
		{
			check(route(sequence, opcode, opcode == 0x100D3 ? ints(0) : new byte[0]) == null, "unsupported clan query executed");
			healthy(sequence);
		}
		var channels = route(sequence, 0x1005A, ints(1, 0, 0));
		check(channels != null, "command-channel list has no response");
		channels.run();
		check(sequence.sent.size() == 1, "command-channel empty list not sent");
		P110GameplayWireTest.assertWire(sequence.sent.getFirst(), "fe9d000000000000000000");
		for (int length : new int[] {0, 1, 4, 8, 11, 13, 16, 20})
		{
			var client = new Recorder();
			var request = route(client, 0x81, new byte[length]);
			check(request != null, "invalid room action not safely refused");
			request.run();
			check(client.sent.size() == 1 && client.sent.getFirst() instanceof ActionFailed, "invalid join reached native handler");
			healthy(client);
		}
		for (int opcode : new int[] {0x7F, 0x80, 0x10009, 0x1000A, 0x1000B, 0x10025, 0x1002F, 0x10030, 0x10031, 0x1005A})
		{
			var client = new Recorder();
			var request = route(client, opcode, new byte[1]);
			check(request != null, "malformed matching request was not refused");
			request.run();
			check(client.sent.size() == 1 && client.sent.getFirst() instanceof ActionFailed, "malformed matching request executed");
			healthy(client);
		}
		for (byte[] body : new byte[][] {ints(1,1,80,128), ints(1,1,80,2,57), ints(1,80,1,0)})
		{
			var client = new Recorder();
			var request = route(client, 0x10031, body);
			check(request != null, "invalid waiting-list filters not refused");
			request.run();
			check(client.sent.size() == 1 && client.sent.getFirst() instanceof ActionFailed, "invalid filters executed");
			healthy(client);
		}
		var refused = route(sequence, 0x81, new byte[1]);
		refused.run();
		healthy(sequence);
		var owner = player(12001, "Owner");
		var joiner = player(12002, "Joiner");
		var room = new PartyMatchRoom(27001, "Fixture", 0, 1, 80, 9, owner);
		PartyMatchRoomList.getInstance().addPartyMatchRoom(room.getId(), room);
		try
		{
			sequence.setPlayer(owner);
			PartyMatchWaitingList.getInstance().addPlayer(joiner);
			var waiting = route(sequence, 0x10031, ints(1,1,80,-1));
			waiting.run();
			P110GameplayWireTest.assertWire(sequence.sent.getLast(), "fe360001000000010000004a006f0069006e006500720000003900000014000000ffffffff00000000");
			checks++;
			var filtered = route(sequence, 0x10031, ints(1,1,80,1,123));
			filtered.run();
			P110GameplayWireTest.assertWire(sequence.sent.getLast(), "fe36000000000000000000");
			checks++;
			sequence.setPlayer(joiner);
			PartyMatchWaitingList.getInstance().addPlayer(joiner);
			var request = route(sequence, 0x81, ints(room.getId(), 0, 0));
			check(P110Fields.value(request, "_nativePacket") instanceof RequestPartyMatchDetail, "join did not use native handler");
			request.run();
			check(room.getPartyMembers().contains(joiner) && joiner.getPartyRoom() == room.getId(), "native join failed");
			check(!PartyMatchWaitingList.getInstance().getPlayers().contains(joiner), "joiner remained on waiting list");
			healthy(sequence);
			room.getPartyMembers().remove(joiner);
			joiner.setPartyRoom(0);
			room.setMinLevel(40);
			var denied = route(sequence, 0x81, ints(room.getId(),0,0));
			denied.run();
			check(!room.getPartyMembers().contains(joiner) && joiner.getPartyRoom() == 0, "native level requirement bypassed");
			healthy(sequence);
			var legacy = new RequestPartyMatchDetail();
			var legacyBody = ReadableBuffer.of(ByteBuffer.wrap(ints(room.getId(), 0, 0, 0)).order(ByteOrder.LITTLE_ENDIAN));
			legacy.init(sequence, legacyBody);
			check(legacy.read() && legacyBody.remaining() == 0, "native Interlude join layout changed");
		}
		finally
		{
			PartyMatchRoomList.getInstance().getRooms().remove(room);
			PartyMatchWaitingList.getInstance().getPlayers().remove(joiner);
		}
		// FPC-871: Classic Disband sends the room id and one unused DWORD (or only the id); Exit and Disband use the player's real room.
		var leader = joiner; // the fuller fixture (one per JVM): stock room code broadcasts user info to the leader
		var guest = player(12012, "Guest");
		var exitRoom = new PartyMatchRoom(27011, "Exit", 0, 1, 80, 9, leader);
		PartyMatchRoomList.getInstance().addPartyMatchRoom(exitRoom.getId(), exitRoom);
		leader.setPartyRoom(exitRoom.getId());
		try
		{
			var exits = new Recorder();
			check(route(exits, 0x1000A, ints(exitRoom.getId(), 0)) != null, "Classic 8-byte disband refused");
			check(route(exits, 0x1000A, ints(exitRoom.getId())) != null, "Classic 4-byte disband refused");
			exitRoom.addMember(guest);
			guest.setPartyRoom(exitRoom.getId());
			exits.setPlayer(guest);
			route(exits, 0x1000A, ints(exitRoom.getId(), 0)).run();
			check(PartyMatchRoomList.getInstance().getRoom(exitRoom.getId()) == exitRoom, "a member disbanded someone else's room");
			route(exits, 0x1000B, ints(exitRoom.getId())).run();
			check(!exitRoom.getPartyMembers().contains(guest) && guest.getPartyRoom() == 0, "member Exit did not leave the room");
			check(PartyMatchRoomList.getInstance().getRoom(exitRoom.getId()) == exitRoom, "member Exit closed the room");
			exits.setPlayer(leader);
			route(exits, 0x1000B, ints(999999)).run(); // a stale room number: the leader's real room is used
			check(PartyMatchRoomList.getInstance().getRoom(exitRoom.getId()) == null && leader.getPartyRoom() == 0, "lone leader Exit left the room open");
			healthy(exits);
			var again = new PartyMatchRoom(27012, "Disband", 0, 1, 80, 9, leader);
			PartyMatchRoomList.getInstance().addPartyMatchRoom(again.getId(), again);
			leader.setPartyRoom(again.getId());
			route(exits, 0x1000A, ints(again.getId(), 0)).run();
			check(PartyMatchRoomList.getInstance().getRoom(again.getId()) == null && leader.getPartyRoom() == 0, "leader Disband did not close the room");
			healthy(exits);
		}
		finally
		{
			PartyMatchRoomList.getInstance().getRooms().removeIf(r -> r.getId() == 27011 || r.getId() == 27012);
		}
		var unauthenticated = new Recorder();
		unauthenticated.setProtocolOk(false);
		route(unauthenticated, 0x81, new byte[1]);
		check(unauthenticated.isClassicProtocolRejected(), "matching refusal bypassed protocol authentication");
		var unencrypted = new Recorder();
		field(unencrypted, "_classicCryptReady", false);
		route(unencrypted, 0x81, new byte[1]);
		check(unencrypted.isClassicProtocolRejected(), "matching refusal bypassed cipher readiness");
		var unrelated = new Recorder();
		check(route(unrelated, 0x7D, new byte[0]) == null && unrelated.isClassicProtocolRejected(), "unrelated malformed rejection weakened");
		var lobby = new Recorder();
		lobby.setConnectionState(ConnectionState.AUTHENTICATED);
		route(lobby, 0x81, new byte[1]);
		check(lobby.isClassicProtocolRejected(), "in-game refusal leaked into lobby state");
		System.out.println("PASS Classic Party Matching dispatch, refusal, filters, room join and native layout: " + checks + " checks");
	}
}
