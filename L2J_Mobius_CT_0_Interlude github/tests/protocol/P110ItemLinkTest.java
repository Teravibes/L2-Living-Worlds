package org.l2jmobius.gameserver.network;

import java.nio.*;
import org.l2jmobius.commons.network.*;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110ClientPackets;
import static org.l2jmobius.gameserver.network.InterludeWireFixtures.*;

/** Classic chat item link click: D0:1E RequestExRqItemLink answered with FE:6D ExRpItemLink for published items only. */
public final class P110ItemLinkTest
{
	static int checks;
	
	static void check(boolean ok, String why)
	{
		checks++;
		if (!ok)
		{
			throw new AssertionError(why);
		}
	}
	
	static TestClient classic(ConnectionState state) throws Exception
	{
		final TestClient c = client();
		c.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
		c.setProtocolOk(true);
		field(c, "_classicCryptReady", true);
		c.setConnectionState(state);
		final Player p = (Player) allocate(Player.class);
		field(p, "_objectId", 123);
		field(p, "_client", c);
		c.setPlayer(p);
		return c;
	}
	
	static byte[] frame(int objectId)
	{
		return ByteBuffer.allocate(7).order(ByteOrder.LITTLE_ENDIAN).put((byte) 0xD0).putShort((short) 0x1E).putInt(objectId).array();
	}
	
	static ClientPacket request(TestClient c, byte[] f) throws Exception
	{
		final ReadableBuffer b = ReadableBuffer.of(ByteBuffer.wrap(f).order(ByteOrder.LITTLE_ENDIAN));
		final var p = P110ClientPackets.handle(b, c);
		if (p != null)
		{
			p.init(c, b);
		}
		return (ClientPacket) p;
	}
	
	static void click(TestClient c, int objectId) throws Exception
	{
		final ClientPacket req = request(c, frame(objectId));
		check(req != null, "missing Classic D0:001E RequestExRqItemLink route");
		check(req.read(), "valid 4-byte item link body rejected");
		req.run();
	}
	
	public static void main(String[] args) throws Exception
	{
		final TestClient c = classic(ConnectionState.IN_GAME);
		final Item item = P110GameplayWireTest.inventoryItem(7001, 57, false);
		World.getInstance().addObject(item);
		
		click(c, 7001);
		check(c.sent.isEmpty(), "item never linked in chat was answered");
		click(c, 7999);
		check(c.sent.isEmpty(), "unknown object id was answered");
		click(c, 0);
		check(c.sent.isEmpty(), "object id 0 was answered");
		check(!c.isClassicProtocolRejected(), "valid item link request rejected the Classic client");
		
		item.publish();
		click(c, 7001);
		check(c.sent.size() == 1, "published item link got no reply");
		final ByteBuffer w = ByteBuffer.wrap(wire(c.sent.get(0), c, false)).order(ByteOrder.LITTLE_ENDIAN);
		w.getShort(); // frame length
		check((w.get() & 0xFF) == 0xFE, "reply is not an extended server packet");
		check(w.getShort() == 0x6D, "reply is not Classic ExRpItemLink FE:6D");
		check(w.get() == 0, "unaugmented item flagged as augmented");
		check(w.getInt() == 7001, "reply carries the wrong object id");
		check(w.getInt() == 57, "reply carries the wrong item id");
		
		final TestClient lobby = classic(ConnectionState.AUTHENTICATED);
		check(request(lobby, frame(7001)) == null, "item link request accepted before world entry");
		World.getInstance().removeObject(item);
		System.out.println("PASS Classic item link: " + checks + " checks, only chat-published items are shown");
	}
}
