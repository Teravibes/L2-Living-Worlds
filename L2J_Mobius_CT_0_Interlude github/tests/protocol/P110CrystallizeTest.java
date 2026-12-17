package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashMap;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.RequestCrystallizeItem;
import org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110CrystallizePackets;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;

/** P110-INT-056: Classic crystallize preview, confirmation and cancel reach the server with native field widths. */
public final class P110CrystallizeTest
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
	
	/** Decodes one frame; null when the adapter has no handler or refuses the body. */
	private static ClientPacket decode(InterludeWireFixtures.TestClient c, byte[] frame)
	{
		final var input = ReadableBuffer.of(ByteBuffer.wrap(frame).order(ByteOrder.LITTLE_ENDIAN));
		final var packet = new ProtocolPacketHandler().handlePacket(input, c);
		if (packet == null)
		{
			return null;
		}
		packet.init(c, input);
		return !((ClientPacket) packet).read() || c.closed ? null : (ClientPacket) packet;
	}
	
	private static byte[] frame(int[] head, int objectId, long count)
	{
		final ByteBuffer b = ByteBuffer.allocate(head.length + 12).order(ByteOrder.LITTLE_ENDIAN);
		for (int h : head)
		{
			b.put((byte) h);
		}
		return b.putInt(objectId).putLong(count).array();
	}
	
	private static RequestCrystallizeItem confirm(long count) throws Exception
	{
		final var packet = decode(client(), frame(new int[]
		{
			0x2F
		}, 0x10203040, count));
		if ((packet == null) || !(P110Fields.value(packet, "_nativePacket") instanceof RequestCrystallizeItem nativePacket))
		{
			throw new AssertionError("0x2F did not reach the native crystallize handler");
		}
		if (P110Fields.intValue(nativePacket, "_objectId") != 0x10203040)
		{
			throw new AssertionError("object id differs");
		}
		return nativePacket;
	}
	
	public static void main(String[] args) throws Exception
	{
		check("0x2F confirmation reads the 64-bit count into the native handler", () ->
		{
			if (P110Fields.intValue(confirm(3), "_count") != 3)
			{
				throw new AssertionError("count differs");
			}
		});
		check("0x2F count above the int range is capped", () ->
		{
			if (P110Fields.intValue(confirm(0x1_0000_0005L), "_count") != Integer.MAX_VALUE)
			{
				throw new AssertionError("count not capped");
			}
		});
		check("0x2F count below one reaches the native illegal-count rule as 0", () ->
		{
			if (P110Fields.intValue(confirm(-7), "_count") != 0)
			{
				throw new AssertionError("negative count not mapped to 0");
			}
		});
		check("0x2F with a 32-bit count is refused", () ->
		{
			final var c = client();
			if (decode(c, new byte[]
			{
				0x2F, 1, 0, 0, 0, 1, 0, 0, 0
			}) != null)
			{
				throw new AssertionError("short body accepted");
			}
		});
		check("D0:8E preview is handled and reads the whole body", () ->
		{
			final var packet = decode(client(), frame(new int[]
			{
				0xD0, 0x8E, 0x00
			}, 77, 1));
			if ((packet == null) || !P110Fields.value(packet, "_nativePacket").getClass().getName().contains("P110CrystallizePackets"))
			{
				throw new AssertionError("preview not handled");
			}
		});
		check("D0:8F cancel is handled", () ->
		{
			if (decode(client(), new byte[]
			{
				(byte) 0xD0, (byte) 0x8F, 0x00
			}) == null)
			{
				throw new AssertionError("cancel not handled");
			}
		});
		check("D0:8F cancel with extra bytes is refused", () ->
		{
			if (decode(client(), new byte[]
			{
				(byte) 0xD0, (byte) 0x8F, 0x00, 1, 0, 0, 0
			}) != null)
			{
				throw new AssertionError("cancel with body accepted");
			}
		});
		check("preview window uses the FE:E1 layout", () ->
		{
			// D grade crystal 1458 x 12 at 100 percent.
			P110GameplayWireTest.assertWire(new P110CrystallizePackets.Estimation(1458, 12), "fee10001000000b20500000c000000000000000000000000005940");
		});
		if (failures > 0)
		{
			throw new AssertionError(failures + " crystallize checks failed");
		}
	}
}
