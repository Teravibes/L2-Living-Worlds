package org.l2jmobius.gameserver.network;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.function.IntFunction;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.commons.network.internal.InternalWritableBuffer;
import org.l2jmobius.gameserver.config.FeatureConfig;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.clan.ClanMember;
import org.l2jmobius.gameserver.model.siege.Castle;
import org.l2jmobius.gameserver.model.siege.Siege;
import org.l2jmobius.gameserver.model.siege.SiegeClan;
import org.l2jmobius.gameserver.model.siege.SiegeClanType;
import org.l2jmobius.gameserver.network.clientpackets.*;
import org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110CastlePackets;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.serverpackets.*;

import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

/** Classic siege windows, spectating and their requests: exact bytes, malformed input and unchanged Interlude frames. */
public final class P110CastleTest
{
	private static final long NOW = 1_700_000_000_000L;
	private static int checks;

	/** Little-endian byte builder for expected frames. */
	private static final class Bytes
	{
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		Bytes b(int v)
		{
			out.write(v);
			return this;
		}
		Bytes i(int v)
		{
			for (int s = 0; s < 32; s += 8)
			{
				out.write(v >>> s);
			}
			return this;
		}
		Bytes s(String v)
		{
			final byte[] t = v.getBytes(StandardCharsets.UTF_16LE);
			out.write(t, 0, t.length);
			out.write(0);
			out.write(0);
			return this;
		}
		String hex()
		{
			return HexFormat.of().formatHex(out.toByteArray());
		}
	}

	private static void eq(String name, String expected, String actual)
	{
		if (!expected.equals(actual))
		{
			throw new AssertionError(name + " expected " + expected + " but got " + actual);
		}
		checks++;
	}

	private static void yes(String name, boolean value)
	{
		if (!value)
		{
			throw new AssertionError(name);
		}
		checks++;
	}

	private interface Writer
	{
		void write(InternalWritableBuffer b) throws Exception;
	}

	private static String bytes(Writer writer) throws Exception
	{
		final InternalWritableBuffer buffer = InternalWritableBuffer.dynamicOf(client().getResourcePool(), P110CastleTest.class);
		try
		{
			writer.write(buffer);
			buffer.mark();
			final ByteBuffer out = ByteBuffer.allocate(buffer.limit());
			for (ByteBuffer part : buffer.toByteBuffers())
			{
				out.put(part.duplicate());
			}
			return HexFormat.of().formatHex(out.array());
		}
		finally
		{
			buffer.releaseResources();
		}
	}

	private static Clan clan(int id, String name, String leader, int crest, int allyId, String allyName, int allyCrest) throws Exception
	{
		final Clan clan = (Clan) allocate(Clan.class);
		final ClanMember member = (ClanMember) allocate(ClanMember.class);
		field(member, "_name", leader);
		field(clan, "_clanId", id);
		field(clan, "_name", name);
		field(clan, "_leader", member);
		field(clan, "_crestId", crest);
		field(clan, "_allyId", allyId);
		field(clan, "_allyName", allyName);
		field(clan, "_allyCrestId", allyCrest);
		return clan;
	}

	private static Castle castle(int id, int ownerId, boolean timeOver, long siegeMillis, List<SiegeClan> attackers, List<SiegeClan> defenders, List<SiegeClan> waiting) throws Exception
	{
		final Castle castle = (Castle) allocate(Castle.class);
		field(castle, "_residenceId", id);
		field(castle, "_ownerId", ownerId);
		field(castle, "_isTimeRegistrationOver", timeOver);
		final Calendar date = Calendar.getInstance();
		date.setTimeInMillis(siegeMillis);
		field(castle, "_siegeDate", date);
		final Siege siege = (Siege) allocate(Siege.class);
		field(siege, "_attackerClans", new ArrayList<>(attackers));
		field(siege, "_defenderClans", new ArrayList<>(defenders));
		field(siege, "_defenderWaitingClans", new ArrayList<>(waiting));
		field(castle, "_siege", siege);
		return castle;
	}

	private static List<SiegeClan> sc(SiegeClanType type, int... ids)
	{
		final List<SiegeClan> list = new ArrayList<>();
		for (int id : ids)
		{
			list.add(new SiegeClan(id, type));
		}
		return list;
	}

	private static TestClient classic() throws Exception
	{
		final TestClient c = client();
		c.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
		c.setProtocolOk(true);
		c.setConnectionState(ConnectionState.IN_GAME);
		field(c, "_classicCryptReady", true);
		field(c, "_connection", new ProtocolTestConnection());
		field(c, "_closing", new java.util.concurrent.atomic.AtomicBoolean());
		field(c, "_disconnecting", new java.util.concurrent.atomic.AtomicBoolean());
		field(c, "_player", allocate(Player.class));
		return c;
	}

	private static Object request(int opcode, byte[] body, Class<?> expected) throws Exception
	{
		final TestClient c = classic();
		final ByteBuffer frame = ByteBuffer.allocate(1 + body.length).order(ByteOrder.LITTLE_ENDIAN).put((byte) opcode).put(body);
		final ReadableBuffer input = ReadableBuffer.of(ByteBuffer.wrap(frame.array()).order(ByteOrder.LITTLE_ENDIAN));
		final var packet = new ProtocolPacketHandler().handlePacket(input, c);
		yes("opcode " + Integer.toHexString(opcode) + " mapped", packet != null && !c.closed);
		packet.init(c, input);
		yes("opcode " + Integer.toHexString(opcode) + " decoded", ((ClientPacket) packet).read() && !c.closed);
		final Object nativePacket = P110Fields.value(packet, "_nativePacket");
		yes("opcode " + Integer.toHexString(opcode) + " native class", expected.isInstance(nativePacket));
		return nativePacket;
	}

	private static void rejected(int opcode, byte[] body) throws Exception
	{
		final TestClient c = classic();
		final byte[] frame = ByteBuffer.allocate(1 + body.length).order(ByteOrder.LITTLE_ENDIAN).put((byte) opcode).put(body).array();
		final var packet = new ProtocolPacketHandler().handlePacket(ReadableBuffer.of(ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN)), c);
		yes("opcode " + Integer.toHexString(opcode) + " len " + body.length + " rejected", packet == null && c.closed);
	}

	private static byte[] ints(int... values)
	{
		final ByteBuffer b = ByteBuffer.allocate(values.length * 4).order(ByteOrder.LITTLE_ENDIAN);
		for (int v : values)
		{
			b.putInt(v);
		}
		return b.array();
	}

	public static void main(String[] args) throws Exception
	{
		TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
		FeatureConfig.SIEGE_HOUR_LIST = List.of(16, 20);
		final Clan owner = clan(7, "Own", "Lead", 111, 9, "Ally", 222);
		final Clan allyLeader = clan(9, "AllyHead", "Boss", 5, 9, "Ally", 222);
		final Clan a = clan(21, "Atk", "AtkLead", 333, 0, null, 0);
		final Clan d = clan(31, "Def", "DefLead", 444, 0, "", 0);
		final Clan w = clan(41, "Wait", "WaitLead", 555, 9, "Ally", 222);
		final Map<Integer, Clan> table = Map.of(7, owner, 9, allyLeader, 21, a, 31, d, 41, w);
		final IntFunction<Clan> clans = table::get;
		final long siegeMillis = 1_900_000_000_000L; // fixed UTC date, minutes/seconds are zeroed by the packet
		final Calendar day = Calendar.getInstance();
		day.setTimeInMillis(siegeMillis);
		day.set(Calendar.MINUTE, 0);
		day.set(Calendar.SECOND, 0);
		day.set(Calendar.HOUR_OF_DAY, 16);
		final int t16 = (int) (day.getTimeInMillis() / 1000);
		day.set(Calendar.HOUR_OF_DAY, 20);
		final int t20 = (int) (day.getTimeInMillis() / 1000);
		final int now = (int) (NOW / 1000);
		final int fixed = (int) (siegeMillis / 1000);

		// SiegeInfo: unowned, owner-leader choosing a time, owner viewer after the time is set, owner row for others.
		final Castle unowned = castle(5, 0, true, siegeMillis, List.of(), List.of(), List.of());
		eq("info unowned", new Bytes().b(0xC9).i(5).i(0).i(0).s("").s("").i(0).s("").i(now).i(fixed).i(0).hex(),
			bytes(b -> P110CastlePackets.castleInfo(b, unowned, 0, false, clans, NOW)));
		final Castle owned = castle(5, 7, false, siegeMillis, List.of(), List.of(), List.of());
		eq("info owner leader picks time", new Bytes().b(0xC9).i(5).i(1).i(7).s("Own").s("Lead").i(9).s("Ally").i(now).i(0).i(2).i(t16).i(t20).hex(),
			bytes(b -> P110CastlePackets.castleInfo(b, owned, 7, true, clans, NOW)));
		eq("info other viewer sees date", new Bytes().b(0xC9).i(5).i(0).i(7).s("Own").s("Lead").i(9).s("Ally").i(now).i(fixed).i(0).hex(),
			bytes(b -> P110CastlePackets.castleInfo(b, owned, 8, false, clans, NOW)));
		final Castle ghost = castle(5, 99, true, siegeMillis, List.of(), List.of(), List.of());
		eq("info owner without clan object stays complete", new Bytes().b(0xC9).i(5).i(0).i(99).s("").s("").i(0).s("").i(now).i(fixed).i(0).hex(),
			bytes(b -> P110CastlePackets.castleInfo(b, ghost, 1, false, clans, NOW)));
		final var hall = (org.l2jmobius.gameserver.model.siege.clanhalls.SiegableHall) allocate(org.l2jmobius.gameserver.model.siege.clanhalls.SiegableHall.class);
		field(hall, "_clanHallId", 62);
		field(hall, "_ownerId", 7);
		eq("hall info", new Bytes().b(0xC9).i(62).i(1).i(7).s("Own").s("Lead").i(9).s("Ally").i(now).i(fixed).i(0).hex(),
			bytes(b -> P110CastlePackets.hallInfo(b, hall, 7, true, clans, NOW, siegeMillis)));

		// SiegeAttackerList: header, two rows (one clan id unknown and skipped), empty list.
		eq("attackers", new Bytes().b(0xCA).i(5).i(0).i(1).i(0).i(2).i(2)
			.i(21).s("Atk").s("AtkLead").i(333).i(0).i(0).s("").s("").i(0)
			.i(41).s("Wait").s("WaitLead").i(555).i(0).i(9).s("Ally").s("").i(222).hex(),
			bytes(b -> P110CastlePackets.attackers(b, 5, List.of(new SiegeClan(21, SiegeClanType.ATTACKER), new SiegeClan(1234, SiegeClanType.ATTACKER), new SiegeClan(41, SiegeClanType.ATTACKER)), clans)));
		eq("attackers empty", new Bytes().b(0xCA).i(5).i(0).i(1).i(0).i(0).i(0).hex(), bytes(b -> P110CastlePackets.attackers(b, 5, List.of(), clans)));

		// SiegeDefenderList: owner first (owner also present in the native defender set), confirmed, waiting.
		eq("defenders", new Bytes().b(0xCB).i(5).i(0).i(1).i(0).i(3).i(3)
			.i(7).s("Own").s("Lead").i(111).i(0).i(1).i(9).s("Ally").s("Boss").i(222)
			.i(31).s("Def").s("DefLead").i(444).i(0).i(2).i(0).s("").s("").i(0)
			.i(41).s("Wait").s("WaitLead").i(555).i(0).i(4).i(9).s("Ally").s("Boss").i(222).hex(),
			bytes(b -> P110CastlePackets.defenders(b, 5, 7, true, sc(SiegeClanType.DEFENDER, 7, 31), sc(SiegeClanType.DEFENDER_PENDING, 41), clans)));
		eq("defenders registration open", new Bytes().b(0xCB).i(5).i(0).i(0).i(0).i(1).i(1)
			.i(7).s("Own").s("Lead").i(111).i(0).i(1).i(9).s("Ally").s("Boss").i(222).hex(),
			bytes(b -> P110CastlePackets.defenders(b, 5, 7, false, sc(SiegeClanType.OWNER, 7), List.of(), clans)));
		eq("defenders empty", new Bytes().b(0xCB).i(5).i(0).i(0).i(0).i(0).i(0).hex(), bytes(b -> P110CastlePackets.defenders(b, 5, 0, true, List.of(), List.of(), clans)));

		// Real routing through P110GameplayPackets and unchanged Interlude frames.
		final Castle empty = castle(5, 0, true, siegeMillis, List.of(), List.of(), List.of());
		final SiegeDefenderList defenderPacket = new SiegeDefenderList(empty);
		final SiegeAttackerList attackerPacket = new SiegeAttackerList(empty);
		P110GameplayWireTest.assertWire(defenderPacket, new Bytes().b(0xCB).i(5).i(0).i(0).i(0).i(0).i(0).hex());
		P110GameplayWireTest.assertWire(attackerPacket, new Bytes().b(0xCA).i(5).i(0).i(1).i(0).i(0).i(0).hex());
		P110GameplayWireTest.assertWire(new ObservationEnter(1, -2, 3), new Bytes().b(0xEB).i(1).i(-2).i(3).i(0).i(0xC0).hex());
		P110GameplayWireTest.assertWire(new ObservationExit(1, -2, 3), new Bytes().b(0xEC).i(1).i(-2).i(3).hex());
		checks += 4;
		final Player viewer = (Player) allocate(Player.class);
		final SiegeInfo infoPacket = new SiegeInfo(unowned, viewer);
		final String infoPrefix = new Bytes().b(0xC9).i(5).i(0).i(0).s("").s("").i(0).s("").hex();
		final String info = bytes(b -> P110CastlePackets.info(infoPacket, b));
		yes("info routed with Classic layout", info.startsWith(infoPrefix) && (info.length() == infoPrefix.length() + 24));
		yes("interlude info keeps its frame", HexFormat.of().formatHex(wire(infoPacket, client(), false)).substring(4).startsWith(infoPrefix));

		final TestClient legacy = client();
		eq("interlude defenders", "1b00cb05000000" + "00000000" + "01000000" + "00000000" + "00000000" + "00000000", HexFormat.of().formatHex(wire(defenderPacket, legacy, false)));
		eq("interlude attackers", "1b00ca05000000" + "00000000" + "01000000" + "00000000" + "00000000" + "00000000", HexFormat.of().formatHex(wire(attackerPacket, legacy, false)));
		eq("interlude observation enter", "1200df01000000feffffff0300000000c000", HexFormat.of().formatHex(wire(new ObservationEnter(1, -2, 3), legacy, false)));
		eq("interlude observation exit", "0f00e001000000feffffff03000000", HexFormat.of().formatHex(wire(new ObservationExit(1, -2, 3), legacy, false)));

		// Requests: Classic opcodes reach the native readers, fields decode, bad lengths are rejected.
		request(0xAA, new byte[0], RequestSiegeInfo.class);
		eq("attacker list castle id", "5", String.valueOf(P110Fields.intValue(request(0xAB, ints(5), RequestSiegeAttackerList.class), "_castleId")));
		eq("defender list castle id", "6", String.valueOf(P110Fields.intValue(request(0xAC, ints(6), RequestSiegeDefenderList.class), "_castleId")));
		final Object join = request(0xAD, ints(7, 1, 0), RequestJoinSiege.class);
		eq("join siege fields", "7,1,0", P110Fields.intValue(join, "_castleId") + "," + P110Fields.intValue(join, "_isAttacker") + "," + P110Fields.intValue(join, "_isJoining"));
		final Object confirm = request(0xAE, ints(8, 41, 1), RequestConfirmSiegeWaitingList.class);
		eq("confirm waiting fields", "8,41,1", P110Fields.intValue(confirm, "_castleId") + "," + P110Fields.intValue(confirm, "_clanId") + "," + P110Fields.intValue(confirm, "_approved"));
		final Object time = request(0xAF, ints(9, t16), RequestSetCastleSiegeTime.class);
		eq("set siege time fields", "9," + (t16 * 1000L), P110Fields.intValue(time, "_castleId") + "," + P110Fields.longValue(time, "_time"));
		request(0xC1, new byte[0], ObserverReturn.class);
		rejected(0xAA, new byte[1]);
		rejected(0xAB, new byte[0]);
		rejected(0xAB, new byte[5]);
		rejected(0xAC, new byte[3]);
		rejected(0xAD, ints(1, 1));
		rejected(0xAD, new byte[13]);
		rejected(0xAE, ints(1, 2));
		rejected(0xAF, ints(1));
		rejected(0xAF, ints(1, 2, 3));
		rejected(0xC1, new byte[4]);
		System.out.println("P110CastleTest passed: " + checks + " checks");
	}
}
