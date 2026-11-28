package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110ClanInput;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;

/** Read-only wire checks: no native operation is run and no database is initialized. */
public final class P110ClanInputTest
{
	private record Sample(boolean extended, int opcode, String handler, byte[] body)
	{
	}

	private static byte[] body(Object... values)
	{
		final ByteBuffer out = ByteBuffer.allocate(2048).order(ByteOrder.LITTLE_ENDIAN);
		for (Object value : values)
		{
			if (value instanceof Integer number)
			{
				out.putInt(number);
			}
			else if (value instanceof String text)
			{
				out.put((text + '\0').getBytes(StandardCharsets.UTF_16LE));
			}
			else
			{
				out.put((byte[]) value);
			}
		}
		return Arrays.copyOf(out.array(), out.position());
	}

	private static final Sample[] SAMPLES =
	{
		new Sample(false, 0x03, "RequestStartPledgeWar", body("Enemy")),
		new Sample(false, 0x04, "RequestReplyStartPledgeWar", body("Enemy", 1)),
		new Sample(false, 0x05, "RequestStopPledgeWar", body("Enemy")),
		new Sample(false, 0x06, "RequestReplyStopPledgeWar", body("Enemy", 0)),
		new Sample(false, 0x07, "RequestSurrenderPledgeWar", body("Enemy")),
		new Sample(false, 0x08, "RequestReplySurrenderPledgeWar", body("Enemy", 1)),
		new Sample(false, 0x09, "RequestSetPledgeCrest", body(3, new byte[] { 1, 2, 3 })),
		new Sample(false, 0x26, "RequestJoinPledge", body(123, -1)),
		new Sample(false, 0x27, "RequestAnswerJoinPledge", body(1)),
		new Sample(false, 0x28, "RequestWithdrawalPledge", body()),
		new Sample(false, 0x29, "RequestOustPledgeMember", body("Member")),
		new Sample(false, 0x2E, "RequestAllyInfo", body()),
		new Sample(false, 0x4D, "RequestPledgeMemberList", body()),
		new Sample(false, 0x65, "RequestPledgeInfo", body(0x12345678)),
		new Sample(false, 0x66, "RequestPledgeExtendedInfo", body("Member")),
		new Sample(false, 0x8C, "RequestJoinAlly", body(123)),
		new Sample(false, 0x8D, "RequestAnswerJoinAlly", body(1)),
		new Sample(false, 0x8E, "AllyLeave", body()),
		new Sample(false, 0x8F, "AllyDismiss", body("Enemy")),
		new Sample(false, 0x90, "RequestDismissAlly", body()),
		new Sample(false, 0x91, "RequestSetAllyCrest", body(2, new byte[] { 4, 5 })),
		new Sample(false, 0xCC, "RequestPledgePower", body(9, 2, 0x12345678)),
		new Sample(true, 0x12, "RequestPledgeSetAcademyMaster", body(1, "Master", "Member")),
		new Sample(true, 0x13, "RequestPledgePowerGradeList", body()),
		new Sample(true, 0x14, "RequestPledgeMemberPowerInfo", body(1, "Member")),
		new Sample(true, 0x15, "RequestPledgeSetMemberPowerGrade", body("Member", 9)),
		new Sample(true, 0x16, "RequestPledgeMemberInfo", body(-1, "Member")),
		new Sample(true, 0x17, "RequestPledgeWarList", body(1, 2)),
		new Sample(true, 0x2C, "RequestPledgeReorganizeMember", body(1, "Member", -1, "Other")),
	};

	private static byte[] normalize(boolean extended, int opcode, byte[] bytes)
	{
		return extended ? P110ClanInput.normalizeExtended(opcode, bytes) : P110ClanInput.normalize(opcode, bytes);
	}

	private static void reject(boolean extended, int opcode, byte[] bytes)
	{
		try
		{
			normalize(extended, opcode, bytes);
		}
		catch (RuntimeException expected)
		{
			return;
		}
		throw new AssertionError("Accepted malformed clan request " + Integer.toHexString(opcode));
	}

	private static InterludeWireFixtures.TestClient client(ConnectionState state) throws Exception
	{
		final var client = InterludeWireFixtures.client();
		client.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
		client.setProtocolOk(true);
		client.setConnectionState(state);
		InterludeWireFixtures.field(client, "_classicCryptReady", true);
		return client;
	}

	private static byte[] frame(Sample sample)
	{
		final ByteBuffer bytes = ByteBuffer.allocate(sample.body.length + (sample.extended ? 3 : 1)).order(ByteOrder.LITTLE_ENDIAN);
		if (sample.extended)
		{
			bytes.put((byte) 0xD0).putShort((short) sample.opcode);
		}
		else
		{
			bytes.put((byte) sample.opcode);
		}
		return bytes.put(sample.body).array();
	}

	private static ClientPacket read(Sample sample) throws Exception
	{
		final var client = client(ConnectionState.IN_GAME);
		final var input = ReadableBuffer.of(ByteBuffer.wrap(frame(sample)).order(ByteOrder.LITTLE_ENDIAN));
		final var packet = new ProtocolPacketHandler().handlePacket(input, client);
		if (packet == null)
		{
			throw new AssertionError("Missing clan route " + sample.handler);
		}
		packet.init(client, input);
		if (!((ClientPacket) packet).read() || client.closed)
		{
			throw new AssertionError("Rejected clan route " + sample.handler);
		}
		return (ClientPacket) P110Fields.value(packet, "_nativePacket");
	}

	private static void rejectRoute(Sample sample, byte[] body) throws Exception
	{
		final var client = client(ConnectionState.IN_GAME);
		final Sample malformed = new Sample(sample.extended, sample.opcode, sample.handler, body);
		final var input = ReadableBuffer.of(ByteBuffer.wrap(frame(malformed)).order(ByteOrder.LITTLE_ENDIAN));
		if ((new ProtocolPacketHandler().handlePacket(input, client) != null) || !client.closed)
		{
			throw new AssertionError("Malformed clan body reached dispatch " + sample.handler);
		}
	}

	private static void field(ClientPacket packet, String name, Object expected)
	{
		final Object actual = P110Fields.value(packet, name);
		if (!expected.equals(actual))
		{
			throw new AssertionError(packet.getClass().getSimpleName() + "." + name + " differs: " + actual);
		}
	}

	@SuppressWarnings("unchecked")
	private static void invitationByName() throws Exception
	{
		// The global online collection is a map-values view; inject only this fixture entry and remove it below.
		final java.lang.reflect.Field playersField = World.class.getDeclaredField("_allPlayers");
		playersField.setAccessible(true);
		final var players = (java.util.Map<Integer, Player>) playersField.get(null);
		final int objectId = 0x7654321;
		final var target = (Player) InterludeWireFixtures.allocate(Player.class);
		final var template = (org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate) InterludeWireFixtures.allocate(org.l2jmobius.gameserver.model.actor.templates.PlayerTemplate.class);
		template.setRace(org.l2jmobius.gameserver.model.actor.enums.creature.Race.HUMAN);
		InterludeWireFixtures.field(target, "_template", template);
		InterludeWireFixtures.field(target, "_name", "InviteFixture");
		InterludeWireFixtures.field(target, "_objectId", objectId);
		if (players.putIfAbsent(objectId, target) != null)
		{
			throw new AssertionError("Invitation fixture object id collision");
		}
		try
		{
			if (!(P110ClanInput.extended(0xB9) instanceof org.l2jmobius.gameserver.network.clientpackets.RequestJoinPledge))
			{
				throw new AssertionError("Name invitation does not reuse native invitation rules");
			}
			final var sample = new Sample(true, 0xB9, "RequestJoinPledge", body("invitefixture", -1));
			if (!Arrays.equals(normalize(true, 0xB9, sample.body), body(objectId, -1)))
			{
				throw new AssertionError("Online name invitation normalization differs");
			}
			field(read(sample), "_target", objectId);
			field(read(sample), "_pledgeType", -1);
			final var unknown = new Sample(true, 0xB9, "RequestJoinPledge", body("UnknownInviteFixture", 0));
			if (!Arrays.equals(normalize(true, 0xB9, unknown.body), body(0, 0)))
			{
				throw new AssertionError("Unknown name must resolve to missing native target");
			}
			field(read(unknown), "_target", 0);
			for (byte[] invalid : new byte[][]
			{
				body("InviteFixture"),
				body("InviteFixture", -1, 1),
				body("A".repeat(65), 0),
				"MissingTerminator".getBytes(StandardCharsets.UTF_16LE),
			})
			{
				reject(true, 0xB9, invalid);
				rejectRoute(sample, invalid);
			}
			for (ConnectionState state : new ConnectionState[] { ConnectionState.AUTHENTICATED, ConnectionState.ENTERING })
			{
				final var client = client(state);
				if (new ProtocolPacketHandler().handlePacket(ReadableBuffer.of(ByteBuffer.wrap(frame(sample)).order(ByteOrder.LITTLE_ENDIAN)), client) != null)
				{
					throw new AssertionError("Name invitation before IN_GAME");
				}
			}
		}
		finally
		{
			players.remove(objectId, target);
		}
	}

	public static void main(String[] args) throws Exception
	{
		// Expected malformed/out-of-state cases below intentionally reject many sessions.
		java.util.logging.Logger.getLogger("").setLevel(java.util.logging.Level.OFF);
		for (Sample sample : SAMPLES)
		{
			final ClientPacket mapped = sample.extended ? P110ClanInput.extended(sample.opcode) : P110ClanInput.world(sample.opcode);
			if ((mapped == null) || !mapped.getClass().getSimpleName().equals(sample.handler))
			{
				throw new AssertionError("Wrong helper mapping " + sample.handler);
			}
			if (!Arrays.equals(sample.body, normalize(sample.extended, sample.opcode, sample.body)))
			{
				throw new AssertionError("Changed native fields " + sample.handler);
			}
			final ClientPacket decoded = read(sample);
			if (!decoded.getClass().equals(mapped.getClass()))
			{
				throw new AssertionError("Wrong router mapping " + sample.handler);
			}
			final var readable = ReadableBuffer.of(ByteBuffer.wrap(sample.body).order(ByteOrder.LITTLE_ENDIAN));
			mapped.init(client(ConnectionState.IN_GAME), readable);
			if (!mapped.read() || (readable.remaining() != 0))
			{
				throw new AssertionError("Native schema differs " + sample.handler);
			}
			reject(sample.extended, sample.opcode, Arrays.copyOf(sample.body, sample.body.length + 1));
			rejectRoute(sample, Arrays.copyOf(sample.body, sample.body.length + 1));
			if (sample.body.length > 0)
			{
				reject(sample.extended, sample.opcode, Arrays.copyOf(sample.body, sample.body.length - 1));
				rejectRoute(sample, Arrays.copyOf(sample.body, sample.body.length - 1));
			}
			for (ConnectionState state : new ConnectionState[] { ConnectionState.AUTHENTICATED, ConnectionState.ENTERING })
			{
				final var client = client(state);
				if (new ProtocolPacketHandler().handlePacket(ReadableBuffer.of(ByteBuffer.wrap(frame(sample)).order(ByteOrder.LITTLE_ENDIAN)), client) != null)
				{
					throw new AssertionError("Clan route before IN_GAME " + sample.handler);
				}
			}
		}
		field(read(SAMPLES[7]), "_target", 123);
		field(read(SAMPLES[7]), "_pledgeType", -1);
		field(read(SAMPLES[8]), "_answer", 1);
		field(read(SAMPLES[13]), "_clanId", 0x12345678);
		field(read(SAMPLES[21]), "_rank", 9);
		field(read(SAMPLES[21]), "_action", 2);
		field(read(SAMPLES[21]), "_privs", 0x12345678);
		field(read(SAMPLES[25]), "_member", "Member");
		field(read(SAMPLES[25]), "_powerGrade", 9);
		field(read(SAMPLES[28]), "_newPledgeType", -1);
		field(read(SAMPLES[28]), "_selectedMember", "Other");
		for (int opcode : new int[] { 0x09, 0x91 })
		{
			final int limit = opcode == 0x09 ? 256 : 192;
			normalize(false, opcode, body(0));
			normalize(false, opcode, body(limit, new byte[limit]));
			reject(false, opcode, body(-1));
			reject(false, opcode, body(limit + 1, new byte[limit + 1]));
			reject(false, opcode, body(3, new byte[2]));
		}
		normalize(false, 0xCC, body(1, 0));
		normalize(false, 0xCC, body(1, 1));
		reject(false, 0xCC, body(1, 2));
		reject(false, 0xCC, body(1, 0, 7));
		normalize(false, 0x29, body("A".repeat(64)));
		reject(false, 0x29, body("A".repeat(65)));
		reject(false, 0x29, "NoTerminator".getBytes(StandardCharsets.UTF_16LE));
		reject(false, 0x65, body(12, 1)); // Donor has only clanId, not serverId.
		for (int opcode : new int[] { 0x10, 0x11, 0x122 })
		{
			if (P110ClanInput.extended(opcode) != null)
			{
				throw new AssertionError("Unsupported Classic clan feature routed");
			}
		}
		if ((P110ClanInput.world(0x67) != null) || (P110ClanInput.world(0x92) != null))
		{
			throw new AssertionError("Existing crest fetch mappings were replaced");
		}
		invitationByName();
		System.out.println("PASS 30 clan/alliance routes, online name invitations, native decoded fields, state gates and bounded schemas; no operations executed");
	}
}
