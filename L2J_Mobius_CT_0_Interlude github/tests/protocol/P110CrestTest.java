package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.RequestAllyCrest;
import org.l2jmobius.gameserver.network.clientpackets.RequestPledgeCrest;
import org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.serverpackets.AllyCrest;
import org.l2jmobius.gameserver.network.serverpackets.PledgeCrest;

/** Clan and alliance crests reach a Classic client in the P110 layout instead of closing its session. */
public final class P110CrestTest
{
	private static int failures;
	
	private interface Check
	{
		void run() throws Exception;
	}
	
	private static void check(String name, Check action) throws Exception
	{
		try
		{
			action.run();
			System.out.println("PASS " + name);
		}
		catch (AssertionError error)
		{
			failures++;
			System.out.println("FAIL " + name + ": " + error.getMessage());
		}
	}
	
	private static InterludeWireFixtures.TestClient client() throws Exception
	{
		final var c = InterludeWireFixtures.client();
		c.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
		c.setProtocolOk(true);
		c.setConnectionState(ConnectionState.IN_GAME);
		InterludeWireFixtures.field(c, "_classicCryptReady", true);
		InterludeWireFixtures.field(c, "_connection", new ProtocolTestConnection());
		InterludeWireFixtures.field(c, "_closing", new java.util.concurrent.atomic.AtomicBoolean());
		InterludeWireFixtures.field(c, "_disconnecting", new java.util.concurrent.atomic.AtomicBoolean());
		final var p = (Player) InterludeWireFixtures.allocate(Player.class);
		InterludeWireFixtures.field(p, "_client", c);
		InterludeWireFixtures.field(p, "_quests", new HashMap<>());
		InterludeWireFixtures.field(c, "_player", p);
		return c;
	}
	
	private static byte[] frame(int opcode, int... values)
	{
		final ByteBuffer bytes = ByteBuffer.allocate(1 + (values.length * 4)).order(ByteOrder.LITTLE_ENDIAN);
		bytes.put((byte) opcode);
		for (int value : values)
		{
			bytes.putInt(value);
		}
		return bytes.array();
	}
	
	private static ClientPacket request(InterludeWireFixtures.TestClient c, byte[] frame)
	{
		final var input = ReadableBuffer.of(ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN));
		final var packet = new ProtocolPacketHandler().handlePacket(input, c);
		if (packet == null)
		{
			throw new AssertionError("Missing input opcode " + Integer.toHexString(Byte.toUnsignedInt(frame[0])));
		}
		packet.init(c, input);
		if (!((ClientPacket) packet).read() || c.closed)
		{
			throw new AssertionError("Input decode rejected");
		}
		return (ClientPacket) packet;
	}
	
	public static void main(String[] args) throws Exception
	{
		ServerConfig.SERVER_ID = 1;
		check("clan crest uses the P110 layout", () ->
		{
			P110GameplayWireTest.assertWire(new PledgeCrest(0x11223344, new byte[]
			{
				1,
				2,
				3
			}), "6a010000004433221103000000010203");
			P110GameplayWireTest.assertWire(new PledgeCrest(7, null), "6a010000000700000000000000");
		});
		check("alliance crest uses the P110 layout", () ->
		{
			P110GameplayWireTest.assertWire(new AllyCrest(9, new byte[]
			{
				5
			}), "af01000000090000000100000005");
			P110GameplayWireTest.assertWire(new AllyCrest(9, null), "af010000000900000000000000");
		});
		check("clan crest request reaches the native handler", () ->
		{
			final var packet = request(client(), frame(0x67, 0x55, 0x1234));
			final var nativePacket = P110Fields.value(packet, "_nativePacket");
			if (!(nativePacket instanceof RequestPledgeCrest) || (P110Fields.intValue(nativePacket, "_crestId") != 0x55))
			{
				throw new AssertionError("Clan crest request differs");
			}
		});
		check("alliance crest request reaches the native handler", () ->
		{
			final var packet = request(client(), frame(0x92, 0x66, 0x1234, 1));
			final var nativePacket = P110Fields.value(packet, "_nativePacket");
			if (!(nativePacket instanceof RequestAllyCrest) || (P110Fields.intValue(nativePacket, "_crestId") != 0x66))
			{
				throw new AssertionError("Alliance crest request differs");
			}
		});
		check("crest requests of the wrong length are rejected", () ->
		{
			for (byte[] frame : new byte[][]
			{
				frame(0x67, 0x55),
				frame(0x67, 0x55, 1, 2),
				frame(0x92, 0x66, 1),
			})
			{
				final var c = client();
				new ProtocolPacketHandler().handlePacket(ReadableBuffer.of(ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN)), c);
				if (!c.closed)
				{
					throw new AssertionError("Malformed crest request accepted");
				}
			}
		});
		if (failures > 0)
		{
			throw new AssertionError(failures + " crest checks failed");
		}
	}
}
