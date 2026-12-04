package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.commons.network.WritablePacket;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.residences.AuctionableHall;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.RequestAllAgitInfo;
import org.l2jmobius.gameserver.network.clientpackets.RequestCursedWeaponList;
import org.l2jmobius.gameserver.network.clientpackets.RequestCursedWeaponLocation;
import org.l2jmobius.gameserver.network.clientpackets.RequestGetBossRecord;
import org.l2jmobius.gameserver.network.clientpackets.RequestNetPing;
import org.l2jmobius.gameserver.network.clientpackets.RequestSSQStatus;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110ClientPackets;
import org.l2jmobius.gameserver.network.protocol.classic110.P110SmallWindowPackets;
import org.l2jmobius.gameserver.network.serverpackets.*;

import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

/** Exact Classic bytes for the small windows, unchanged Interlude frames, request routing and the no-kick guard. */
public final class P110SmallWindowTest
{
	private static int checks;

	private static void check(boolean value, String message)
	{
		checks++;
		if (!value) throw new AssertionError(message);
	}

	private static String hex(int... values)
	{
		final var b = ByteBuffer.allocate(values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
		for (int v : values) b.putInt(v);
		return HexFormat.of().formatHex(b.array());
	}

	private static String str(String s)
	{
		final var b = ByteBuffer.allocate((s.length() + 1) * 2).order(ByteOrder.LITTLE_ENDIAN);
		for (char c : s.toCharArray()) b.putChar(c);
		return HexFormat.of().formatHex(b.array());
	}

	/** Interlude frame: two-byte length (including itself) then the body. */
	private static String frame(String body)
	{
		final int length = (body.length() / 2) + 2;
		return String.format("%02x%02x", length & 0xFF, length >> 8) + body;
	}

	private static void wire(ServerPacket packet, String classicBody, String interludeBody) throws Exception
	{
		P110GameplayWireTest.assertWire(packet, classicBody);
		if (interludeBody != null)
		{
			final String actual = HexFormat.of().formatHex(InterludeWireFixtures.wire(packet, client(), false));
			check(actual.equals(frame(interludeBody)), packet.getClass().getSimpleName() + " Interlude bytes changed: " + actual);
		}
		checks++;
	}

	private static final class Recorder extends GameClient
	{
		final List<Object> written = new ArrayList<>();
		boolean closed;

		Recorder(ProtocolProfile profile) throws Exception
		{
			super(new ProtocolTestConnection());
			selectProtocolProfile(profile);
			setProtocolOk(true);
			field(this, "_classicCryptReady", profile == ProtocolProfile.CLASSIC_110);
			setConnectionState(ConnectionState.IN_GAME);
			field(this, "_player", allocate(Player.class));
		}

		@Override
		@SuppressWarnings("rawtypes")
		protected void writePacket(WritablePacket packet)
		{
			written.add(packet);
		}

		@Override
		public void closeNow()
		{
			closed = true;
		}
	}

	private static Object route(Recorder client, int first, int opcode, byte[] body)
	{
		final var frame = ByteBuffer.allocate(3 + body.length).order(ByteOrder.LITTLE_ENDIAN);
		frame.put((byte) first);
		if (first == 0xD0) frame.putShort((short) opcode);
		frame.put(body).flip();
		final var input = ReadableBuffer.of(frame);
		final var packet = P110ClientPackets.handle(input, client);
		if (packet == null) return null;
		packet.init(client, input);
		check(((ClientPacket) packet).read(), "Request decode failed for " + Integer.toHexString(opcode));
		return org.l2jmobius.gameserver.network.protocol.classic110.P110Fields.value(packet, "_nativePacket");
	}

	private static void request(int opcode, byte[] good, Class<?> type, byte[]... bad) throws Exception
	{
		final var client = new Recorder(ProtocolProfile.CLASSIC_110);
		final Object packet = route(client, 0xD0, opcode, good);
		check(type.isInstance(packet), "Wrong handler for D0:" + Integer.toHexString(opcode));
		check(!client.closed && !client.isClassicProtocolRejected(), "Valid request rejected");
		for (byte[] body : bad)
		{
			final var rejected = new Recorder(ProtocolProfile.CLASSIC_110);
			check(route(rejected, 0xD0, opcode, body) == null && rejected.isClassicProtocolRejected(), "Malformed D0:" + Integer.toHexString(opcode) + " accepted");
		}
	}

	private static Npc racer(int objectId, int displayId, int height, int radius) throws Exception
	{
		final var template = (NpcTemplate) allocate(NpcTemplate.class);
		field(template, "_displayId", displayId);
		field(template, "_collisionHeight", height);
		field(template, "_collisionRadius", radius);
		final var npc = (Npc) allocate(Npc.class);
		field(npc, "_objectId", objectId);
		field(npc, "_template", template);
		return npc;
	}

	private static final class Hall extends AuctionableHall
	{
		private int id;
		private int owner;
		private int grade;

		private Hall()
		{
			super(null);
		}

		static Hall of(int id, int owner, int grade) throws Exception
		{
			final Hall hall = (Hall) allocate(Hall.class); // The real constructor needs a StatSet and the database.
			hall.id = id;
			hall.owner = owner;
			hall.grade = grade;
			return hall;
		}

		@Override public int getId() { return id; }
		@Override public int getOwnerId() { return owner; }
		@Override public int getGrade() { return grade; }
	}

	private static String bytes(int count, int value)
	{
		return String.format("%02x", value).repeat(count);
	}


	private static String b(int v) { return String.format("%02x", v); }
	private static String i(int v) { return hex(v); }
	private static String sh(int v) { return String.format("%02x%02x", v & 0xFF, v >> 8); }
	private static String l(long v) { return HexFormat.of().formatHex(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()); }

	/** The native body is supplied directly: the real writer needs the Seven Signs database singleton. */
	private static void ssq(int page, String nativeBody, String classicBody) throws Exception
	{
		final byte[] bytes = HexFormat.of().parseHex(nativeBody);
		final var packet = new SSQStatus(1, page)
		{
			@Override
			public void writeImpl(GameClient client, org.l2jmobius.commons.network.WritableBuffer buffer)
			{
				buffer.writeBytes(bytes);
			}
		};
		wire(packet, classicBody, nativeBody);
	}

	public static void main(String[] args) throws Exception
	{
		// MonRaceInfo: Classic has no trailing int per racer.
		final Npc[] racers = new Npc[8];
		final int[][] speeds = new int[8][20];
		for (int i = 0; i < 8; i++)
		{
			racers[i] = racer(100 + i, 20000 + i, 30 + i, 10 + i);
			java.util.Arrays.fill(speeds[i], i + 1);
		}
		for (int mode : new int[] {0, -1})
		{
			final var race = new MonRaceInfo(mode, 15322, racers, speeds);
			final StringBuilder classic = new StringBuilder("e3" + hex(mode, 15322, 8));
			final StringBuilder interlude = new StringBuilder("dd" + hex(mode, 15322, 8));
			for (int i = 0; i < 8; i++)
			{
				final StringBuilder one = new StringBuilder(hex(100 + i, 1020000 + i, 14107, 181875 + (58 * (7 - i)), -3566, 12080, 181875 + (58 * (7 - i)), -3566));
				one.append(HexFormat.of().formatHex(ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putDouble(30 + i).putDouble(10 + i).array()));
				one.append(hex(120)).append(bytes(20, mode == 0 ? i + 1 : 0));
				classic.append(one);
				interlude.append(one).append(hex(0));
			}
			wire(race, classic.toString(), interlude.toString());
		}

		wire(new NetPing(0x01020304), "d904030201", "d304030201");
		final Map<Integer, Integer> records = new LinkedHashMap<>();
		records.put(25001, 3);
		records.put(29001, 9);
		wire(new ExGetBossRecord(5, 77, records), "fe3400" + hex(5, 77, 2, 25001, 3, 0, 29001, 9, 0), "fe3300" + hex(5, 77, 2, 25001, 3, 0, 29001, 9, 0));
		wire(new ExGetBossRecord(0, 0, null), "fe3400" + hex(0, 0, 0, 0, 0, 0), "fe3300" + hex(0, 0, 0, 0, 0, 0));
		wire(new ShowTownMap("town_map", 10, -20), "ea" + str("town_map") + hex(10, -20), "de" + str("town_map") + hex(10, -20));
		wire(new Dice(1, 4625, 6, 7, 8, 9), "da" + hex(1, 4625, 6, 7, 8, 9), "d4" + hex(1, 4625, 6, 7, 8, 9));
		wire(new ShowCalculator(3), "e2" + hex(3), "dc" + hex(3));
		wire(ExMailArrived.STATIC_PACKET, "fe2e00", "fe2d00");
		wire(new ExCursedWeaponList(List.of(8190, 8689)), "fe4700" + hex(2, 8190, 8689), "fe4500" + hex(2, 8190, 8689));
		wire(new ExCursedWeaponLocation(List.of(new ExCursedWeaponLocation.CursedWeaponInfo(new Location(1, -2, 3), 8190, 1))),
			"fe4800" + hex(1, 8190, 1, 1, -2, 3), "fe4600" + hex(1, 8190, 1, 1, -2, 3));
		wire(new ExCursedWeaponLocation(List.of()), "fe4800" + hex(0), "fe4600" + hex(0, 0));

		// Clan hall list: rows and type value are the native ones; owner names come from the lookup.
		final Map<Integer, AuctionableHall> halls = new LinkedHashMap<>();
		halls.put(21, Hall.of(21, 0, 0));
		halls.put(22, Hall.of(22, 5, 2));
		halls.put(23, Hall.of(23, 6, 0));
		final var buffer = org.l2jmobius.commons.network.internal.InternalWritableBuffer.dynamicOf(client().getResourcePool(), ExShowAgitInfo.class);
		P110SmallWindowPackets.agitRows(halls, id -> id == 5 ? new String[] {"Moon", "Lead"} : null, buffer);
		buffer.mark();
		final var out = ByteBuffer.allocate(buffer.limit());
		for (ByteBuffer part : buffer.toByteBuffers()) out.put(part.duplicate());
		buffer.releaseResources();
		check(HexFormat.of().formatHex(out.array()).equals("fe1600" + hex(3, 21) + str("") + str("") + hex(1, 22) + str("Moon") + str("Lead") + hex(0, 23) + str("") + str("") + hex(1)),
			"Clan hall list bytes wrong");

		// Requests.
		final byte[] none = new byte[0];
		final byte[] one = {0};
		request(0x2A, none, RequestCursedWeaponList.class, one, new byte[4]);
		request(0x2B, none, RequestCursedWeaponLocation.class, one, new byte[4]);
		request(0x3B, none, RequestAllAgitInfo.class, one, new byte[4]);
		request(0x3D, new byte[4], RequestGetBossRecord.class, none, new byte[3], new byte[5], new byte[8]);
		final var ping = new Recorder(ProtocolProfile.CLASSIC_110);
		check(route(ping, 0xB1, 0, none) instanceof RequestNetPing, "Classic ping request not routed");

		// Seven Signs record (experimental): High Five layout under the Classic slot 0xFB.
		ssq(1, "f5" + b(1) + b(2) + i(5) + i(1177) + i(1183) + b(1) + b(2) + i(300) + i(4000) + i(100) + i(200) + i(300) + b(40) + i(400) + i(500) + i(900) + b(60),
			"fb" + b(1) + b(2) + i(5) + i(1177) + i(1183) + b(1) + b(2) + l(300) + l(4000) + l(100) + l(200) + l(300) + b(40) + l(400) + l(500) + l(900) + b(60));
		final StringBuilder festivalNative = new StringBuilder("f5" + b(2) + b(3) + sh(1) + b(5));
		final StringBuilder festivalClassic = new StringBuilder("fb" + b(2) + b(3) + sh(1) + b(5));
		for (int k = 0; k < 5; k++)
		{
			final String head = b(k + 1) + i(500 * (k + 1));
			final String duskNames = b(2) + str("Ann") + str("Bo");
			final String dawnNames = b(1) + str("Cy");
			festivalNative.append(head).append(i(1000 + k)).append(duskNames).append(i(2000 + k)).append(dawnNames);
			festivalClassic.append(head).append(l(1000 + k)).append(duskNames).append(l(2000 + k)).append(dawnNames);
		}
		ssq(2, festivalNative.toString(), festivalClassic.toString());
		final String seals = b(10) + b(35) + b(3) + b(1) + b(2) + b(40) + b(60) + b(2) + b(1) + b(0) + b(100) + b(3) + b(0) + b(50) + b(50);
		ssq(3, "f5" + b(3) + b(4) + seals, "fb" + b(3) + b(4) + seals);
		ssq(4, "f5" + b(4) + b(3) + b(2) + b(3) + b(1) + b(2) + sh(1286) + b(2) + b(0) + sh(1292) + b(3) + b(1) + sh(1177),
			"fb" + b(4) + b(3) + b(2) + b(3) + b(1) + b(2) + i(1286) + b(2) + b(0) + i(1292) + b(3) + b(1) + i(1177));
		final var ssqClient = new Recorder(ProtocolProfile.CLASSIC_110);
		check(route(ssqClient, 0xC8, 0, new byte[] {2}) instanceof RequestSSQStatus, "Classic Seven Signs request not routed");
		for (byte[] bad : new byte[][] {none, {0}, {5}, {1, 1}})
		{
			final var rejected = new Recorder(ProtocolProfile.CLASSIC_110);
			check(route(rejected, 0xC8, 0, bad) == null && rejected.isClassicProtocolRejected(), "Malformed Seven Signs request accepted");
		}
		check(!P110SmallWindowPackets.UNSUPPORTED.contains(SSQStatus.class), "SSQStatus is still guarded");

		// No-kick guard: every unsupported class produces nothing on Classic and is sent unchanged to Interlude.
		check(P110SmallWindowPackets.UNSUPPORTED.size() == 13, "Unsupported list size changed");
		for (Class<?> type : P110SmallWindowPackets.UNSUPPORTED)
		{
			final var packet = (ServerPacket) allocate(type);
			final var classic = new Recorder(ProtocolProfile.CLASSIC_110);
			classic.sendPacket(packet);
			check(classic.written.isEmpty() && !classic.closed && !classic.isClassicProtocolRejected(), type.getSimpleName() + " reached or kicked Classic");
			final var interlude = new Recorder(ProtocolProfile.INTERLUDE_746);
			interlude.sendPacket(packet);
			check(interlude.written.size() == 1 && interlude.written.getFirst() == packet, type.getSimpleName() + " not sent to Interlude");
		}
		final var supported = new Recorder(ProtocolProfile.CLASSIC_110);
		final var dice = new Dice(1, 2, 3, 4, 5, 6);
		supported.sendPacket(dice);
		check(supported.written.size() == 1 && supported.written.getFirst() == dice, "Supported packet blocked by the guard");
		System.out.println("PASS Classic small windows: " + checks + " checks");
	}
}
