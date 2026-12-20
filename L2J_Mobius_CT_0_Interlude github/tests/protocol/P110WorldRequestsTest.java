package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.clientpackets.BypassUserCmd;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.RequestManorList;
import org.l2jmobius.gameserver.network.clientpackets.RequestSkillCoolTime;
import org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.serverpackets.ExSendManorList;

/** Classic requests sent right after login reach the native handlers, and the manor list uses the P110 layout. */
public final class P110WorldRequestsTest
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
		check("skill cool time request reaches the native handler", () ->
		{
			final var packet = request(client(), new byte[]
			{
				(byte) 0xA6
			});
			if (!(P110Fields.value(packet, "_nativePacket") instanceof RequestSkillCoolTime))
			{
				throw new AssertionError("Skill cool time request differs");
			}
		});
		check("manor list request reaches the native handler", () ->
		{
			final var packet = request(client(), new byte[]
			{
				(byte) 0xD0,
				0x01,
				0x00
			});
			if (!(P110Fields.value(packet, "_nativePacket") instanceof RequestManorList))
			{
				throw new AssertionError("Manor list request differs");
			}
		});
		check("slash command reaches the native handler with its command id", () ->
		{
			final var packet = request(client(), new byte[]
			{
				(byte) 0xB3,
				0x00,
				0x00,
				0x00,
				0x00
			});
			final Object nativePacket = P110Fields.value(packet, "_nativePacket");
			if (!(nativePacket instanceof BypassUserCmd) || (((Integer) P110Fields.value(nativePacket, "_command")) != 0))
			{
				throw new AssertionError("Slash command request differs");
			}
		});
		check("manor list uses the P110 layout", () ->
		{
			P110GameplayWireTest.assertWire(new ExSendManorList(), "fe220000000000");
		});
		if (failures > 0)
		{
			throw new AssertionError(failures + " world request checks failed");
		}
	}
}
