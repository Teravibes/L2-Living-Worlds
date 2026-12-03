package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.enums.npc.RaidBossStatus;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110ClientPackets;
import org.l2jmobius.gameserver.network.protocol.classic110.P110RaidPackets;
import org.l2jmobius.gameserver.network.serverpackets.ActionFailed;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

/** Bounded requests, native availability policy, exact reply bytes and actual dispatch. */
public final class P110RaidStatusTest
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
	private static void invalid(byte[] body)
	{
		try { P110RaidPackets.request(body); throw new AssertionError("Malformed list accepted"); }
		catch (IllegalArgumentException expected) { checks++; }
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
			field(this, "_player", allocate(Player.class));
		}
		@Override public void closeNow() { closed = true; }
		@Override public void sendPacket(ServerPacket packet) { sent.add(packet); }
	}
	private static ClientPacket route(Recorder client, byte[] body)
	{
		var frame = ByteBuffer.allocate(3 + body.length).order(ByteOrder.LITTLE_ENDIAN);
		frame.put((byte) 0xD0).putShort((short) 0x129).put(body).flip();
		var input = ReadableBuffer.of(frame);
		var packet = P110ClientPackets.handle(input, client);
		if (packet == null) return null;
		packet.init(client, input);
		check(((ClientPacket) packet).read(), "Raid dispatch decode failed");
		return (ClientPacket) packet;
	}
	private static void healthy(Recorder client)
	{
		check(!client.closed && !client.isClassicProtocolRejected(), "Raid request closed the session");
	}
	public static void main(String[] args) throws Exception
	{
		check(P110RaidPackets.request(ints(0)).isEmpty(), "Empty filter failed");
		var body = ints(4, 25001, 29001, 25001, 25002);
		var ids = P110RaidPackets.request(body);
		check(ids.equals(List.of(25001, 29001, 25002)), "Deduplication/order failed");
		body[4] = 0;
		check(ids.equals(List.of(25001, 29001, 25002)), "Request retained mutable input");
		try { ids.add(7); throw new AssertionError("Mutable request"); }
		catch (UnsupportedOperationException expected) { checks++; }
		var max = ByteBuffer.allocate(4 * 501).order(ByteOrder.LITTLE_ENDIAN).putInt(500);
		for (int i = 1; i <= 500; i++) max.putInt(i);
		var maximum = P110RaidPackets.request(max.array());
		check(maximum.size() == 500, "Maximum valid list refused");
		for (int i = 0; i < 500; i++) check(maximum.get(i) == i + 1, "Maximum list corrupted");
		for (int length : new int[] {0, 1, 2, 3, 5, 6, 7}) invalid(new byte[length]);
		for (int count : new int[] {-1, Integer.MIN_VALUE, 501, Integer.MAX_VALUE}) invalid(ints(count));
		for (byte[] bad : List.of(ints(1), ints(2, 25001), ints(0, 25001), ints(1, 0), ints(1, -1), ints(1, Integer.MIN_VALUE), new byte[2008])) invalid(bad);
		for (var state : RaidBossStatus.values())
		{
			for (Integer epic : new Integer[] {null, 0, 1, 2, 3})
			{
				var available = P110RaidPackets.availableIds(List.of(25001), id -> state, id -> epic);
				boolean expected = state == RaidBossStatus.ALIVE || state == RaidBossStatus.UNDEFINED && Integer.valueOf(0).equals(epic);
				check(available.equals(expected ? List.of(25001) : List.of()), "Availability state mismatch " + state + "/" + epic);
			}
		}
		for (var state : List.of(RaidBossStatus.ALIVE, RaidBossStatus.DEAD))
		{
			P110RaidPackets.availableIds(List.of(25001), id -> state, id -> { throw new AssertionError("Ordinary raid used epic fallback"); });
			checks++;
		}
		Map<Integer, RaidBossStatus> raids = new HashMap<>(Map.of(25001, RaidBossStatus.ALIVE, 25002, RaidBossStatus.DEAD));
		Map<Integer, Integer> epics = new HashMap<>(Map.of(29001, 0, 29006, 1));
		var requested = List.of(25001, 25002, 29001, 29006, 999999, 25001);
		var available = P110RaidPackets.availableIds(requested, id -> raids.getOrDefault(id, RaidBossStatus.UNDEFINED), epics::get);
		check(available.equals(List.of(25001, 29001)), "Unknown/dead/duplicate IDs leaked");
		raids.put(25001, RaidBossStatus.DEAD); epics.put(29001, 3);
		check(P110RaidPackets.availableIds(requested, id -> raids.getOrDefault(id, RaidBossStatus.UNDEFINED), epics::get).isEmpty(), "Status did not refresh");
		check(available.equals(List.of(25001, 29001)), "Published snapshot changed");
		P110GameplayWireTest.assertWire(P110RaidPackets.spawnInfo(List.of()), "feb90100000000"); checks++;
		var mutable = new ArrayList<>(List.of(25001, 29001));
		var snapshot = P110RaidPackets.spawnInfo(mutable); mutable.clear();
		P110GameplayWireTest.assertWire(snapshot, "feb90102000000a961000049710000"); checks++;
		var empty = new Recorder();
		var emptyRequest = route(empty, ints(0)); check(emptyRequest != null, "Missing raid handler");
		emptyRequest.run();
		check(empty.sent.size() == 1, "Empty availability response missing");
		P110GameplayWireTest.assertWire(empty.sent.getFirst(), "feb90100000000"); checks++; healthy(empty);
		for (byte[] bad : List.of(new byte[0], new byte[3], ints(-1), ints(501), ints(Integer.MAX_VALUE), ints(1), ints(0, 25001), ints(1, 0), ints(1, -1), new byte[2008]))
		{
			var client = new Recorder(); var packet = route(client, bad);
			check(packet != null, "Malformed request not safely refused"); packet.run();
			check(client.sent.size() == 1 && client.sent.getFirst() instanceof ActionFailed, "Malformed request reached state query"); healthy(client);
		}
		var moved = new Recorder(); var queued = route(moved, ints(0)); moved.setConnectionState(ConnectionState.ENTERING); queued.run();
		check(moved.sent.isEmpty(), "Queued raid request ignored state change"); healthy(moved);
		var detached = new Recorder(); queued = route(detached, ints(0)); field(detached, "_isDetached", true); queued.run();
		check(detached.sent.isEmpty(), "Detached client received raid response");
		var missing = new Recorder(); queued = route(missing, ints(0)); field(missing, "_player", null); queued.run();
		check(missing.sent.isEmpty(), "Missing player reached native managers"); healthy(missing);
		var lobby = new Recorder(); lobby.setConnectionState(ConnectionState.AUTHENTICATED);
		check(route(lobby, ints(0)) == null && lobby.sent.isEmpty(), "Lobby raid query executed"); healthy(lobby);
		var unready = new Recorder(); field(unready, "_classicCryptReady", false);
		check(route(unready, ints(0)) == null && unready.isClassicProtocolRejected(), "Raid path bypassed encryption guard");
		System.out.println("PASS Classic map raid availability: " + checks + " checks");
	}
}
