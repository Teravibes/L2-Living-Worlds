package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.itemcontainer.PlayerInventory;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.RequestAutoSoulShot;
import org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.serverpackets.ExAutoSoulShot;

/** Classic shot toggle wire boundaries and authoritative inventory synchronization. */
public final class P110AutoShotsTest
{
	private static int failures;
	public static final class ShotProbe implements org.l2jmobius.gameserver.handler.IItemHandler
	{
		int charges;
		@Override public boolean onItemUse(org.l2jmobius.gameserver.model.actor.Playable player, org.l2jmobius.gameserver.model.item.instance.Item item, boolean force)
		{
			charges++; return true;
		}
	}
	private interface Check { void run() throws Exception; }
	private static void check(String name, Check action)
	{
		try { action.run(); System.out.println("PASS " + name); }
		catch (Throwable error) { failures++; System.out.println("FAIL " + name + ": " + error); }
	}
	private static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
	private static InterludeWireFixtures.TestClient client() throws Exception
	{
		final var c = InterludeWireFixtures.client();
		c.selectProtocolProfile(ProtocolProfile.CLASSIC_110); c.setProtocolOk(true); c.setConnectionState(ConnectionState.IN_GAME);
		InterludeWireFixtures.field(c, "_classicCryptReady", true);
		final Player p = (Player) InterludeWireFixtures.allocate(Player.class);
		InterludeWireFixtures.field(p, "_client", c); InterludeWireFixtures.field(p, "_inventory", new PlayerInventory(p));
		InterludeWireFixtures.field(p, "_activeSoulShots", ConcurrentHashMap.newKeySet());
		InterludeWireFixtures.field(c, "_player", p);
		return c;
	}
	private static byte[] body(int item, int enabled, int slot)
	{
		return ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(item).putInt(enabled).putInt(slot).array();
	}
	private static ClientPacket route(InterludeWireFixtures.TestClient c, byte[] body)
	{
		final ByteBuffer frame = ByteBuffer.allocate(body.length + 3).order(ByteOrder.LITTLE_ENDIAN).put((byte) 0xD0).putShort((short) 0x0D).put(body).flip();
		final var input = ReadableBuffer.of(frame);
		final var packet = new ProtocolPacketHandler().handlePacket(input, c);
		require(packet != null, "Autoshot route missing"); packet.init(c, input);
		require(((ClientPacket) packet).read(), "Autoshot decode failed");
		return (ClientPacket) P110Fields.value(packet, "_nativePacket");
	}
	public static void main(String[] args) throws Exception
	{
		check("Classic right-click and strip toggle reach native autoshots", () ->
		{
			for (int state : new int[] {0, 1}) for (int slot : new int[] {0, 1})
			{
				final var packet = route(client(), body(1835, state, slot));
				require(packet instanceof RequestAutoSoulShot && P110Fields.intValue(packet, "_itemId") == 1835 && P110Fields.intValue(packet, "_type") == state, "Native shot fields differ");
			}
		});
		check("Physical, spirit and blessed shots accept both shortcut and bar UI selectors", () ->
		{
			for (int item : new int[] {1835,1464,2509,2511,3947,3949,6645,6646,6647})
				for (int state : new int[] {0,1}) for (int selector : new int[] {0,1,2,3,4})
				{
					final var c=client();final var packet=route(c,body(item,state,selector));
					require(!c.closed && P110Fields.intValue(packet,"_itemId")==item && P110Fields.intValue(packet,"_type")==state,"Shot UI selector changed native toggle");
				}
		});
		check("Autoshot wire slots are zero-based and decode to physical, magic and summon UI slots", () ->
		{
			for (int[] value : new int[][] {{1835,1}, {1463,1}, {2509,2}, {3947,2}, {6645,3}, {6646,4}, {6647,4}})
			{
				for (int state : new int[] {0, 1})
				{
					final byte[] bytes = InterludeWireFixtures.wire(new ExAutoSoulShot(value[0], state), client(), false);
					final var b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN); b.position(2);
					require(Byte.toUnsignedInt(b.get()) == 0xFE && Short.toUnsignedInt(b.getShort()) == 0x0C && b.getInt() == value[0] && b.getInt() == state && b.getInt() + 1 == value[1] && !b.hasRemaining(), "Wrong Classic shot acknowledgement");
				}
			}
		});
		check("Autoshot input rejects invalid states, out-of-range selectors, items and lengths", () ->
		{
			final var normalize = Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110AutoShots").getMethod("normalize", byte[].class);
			for (byte[] bad : List.of(body(1835, 2, 1), body(1835, 1, 5), body(57, 1, 1), new byte[11], new byte[13]))
			{
				try { normalize.invoke(null, bad); throw new AssertionError("Invalid autoshot accepted"); }
				catch (java.lang.reflect.InvocationTargetException expected) { require(expected.getCause() instanceof IllegalArgumentException, "Wrong malformed-shot failure"); }
			}
		});
		check("Malformed shot route reports its exact public fields", () ->
		{
			final var c=client();final StringBuilder reason=new StringBuilder();
			final var logger=java.util.logging.Logger.getLogger(GameClient.class.getName());
			final var handler=new java.util.logging.Handler(){
				@Override public void publish(java.util.logging.LogRecord record){reason.append(record.getMessage());}
				@Override public void flush(){}
				@Override public void close(){}
			};
			logger.addHandler(handler);
			try {
				var data=ByteBuffer.allocate(15).order(ByteOrder.LITTLE_ENDIAN).put((byte)0xd0).putShort((short)0x0d).put(body(3947,2,2)).flip();
				var packet=new ProtocolPacketHandler().handlePacket(ReadableBuffer.of(data),c);
				require(packet==null && c.closed && reason.toString().contains("Malformed P110 autoshot: Invalid Classic autoshot fields: item=3947 state=2 selector=2"),"Missing scoped shot diagnostic: "+reason);
			} finally {logger.removeHandler(handler);}
		});
		check("Native Interlude autoshot reply stays unchanged", () ->
		{
			final byte[] bytes = InterludeWireFixtures.wire(new ExAutoSoulShot(1835, 1), InterludeWireFixtures.client(), false);
			if (!java.util.HexFormat.of().formatHex(java.util.Arrays.copyOfRange(bytes, 2, bytes.length)).equals("fe12002b07000001000000")) throw new AssertionError("Interlude autoshot bytes changed");
		});
		check("No-grade/C physical, spirit and blessed shots run native activation, recharge and disable", () ->
		{
			for (int shotId : new int[] {1835,1464,2509,2511,3947,3949}) for(int selector:new int[]{0,1,2}) {
			final boolean magic=shotId==2509 || shotId==2511 || shotId==3947 || shotId==3949;
			final var grade=(shotId==1464 || shotId==2511 || shotId==3949) ? org.l2jmobius.gameserver.model.item.type.CrystalType.C : org.l2jmobius.gameserver.model.item.type.CrystalType.NONE;
			final var c = client(); final var player = c.getPlayer();
			InterludeWireFixtures.field(player, "_privateStoreType", org.l2jmobius.gameserver.model.actor.enums.player.PrivateStoreType.NONE);
			final var shot = P110GameplayWireTest.inventoryItem(500, shotId, false);
			InterludeWireFixtures.field(shot, "_itemId", shotId);
			InterludeWireFixtures.field(shot.getTemplate(), "_defaultAction", magic ? org.l2jmobius.gameserver.model.item.type.ActionType.SPIRITSHOT : org.l2jmobius.gameserver.model.item.type.ActionType.SOULSHOT);
			InterludeWireFixtures.field(shot.getTemplate(), "_crystalType", grade);
			InterludeWireFixtures.field(shot.getTemplate(), "_handler", "ShotProbe");
			player.getInventory().getItems().add(shot);
			final var template = (org.l2jmobius.gameserver.model.item.Weapon) InterludeWireFixtures.allocate(org.l2jmobius.gameserver.model.item.Weapon.class);
			InterludeWireFixtures.field(template, "_itemId", 2369);
			InterludeWireFixtures.field(template, "_defaultAction", org.l2jmobius.gameserver.model.item.type.ActionType.EQUIP);
			InterludeWireFixtures.field(template, "_crystalType", grade);
			final var sword = P110GameplayWireTest.inventoryItem(501, 2369, false);
			InterludeWireFixtures.field(sword, "_itemTemplate", template);
			((org.l2jmobius.gameserver.model.item.instance.Item[]) P110Fields.value(player.getInventory(), "_paperdoll"))[7] = sword;
			final var probe = new ShotProbe();
			org.l2jmobius.gameserver.handler.ItemHandler.getInstance().registerHandler(probe);
			try
			{
				Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110AutoShots").getMethod("synchronize", GameClient.class).invoke(null, c);
				require(c.sent.size() == 1 && !player.getAutoSoulShot().contains(shotId) && P110Fields.intValue(c.sent.getFirst(), "_type") == 0, "Inventory sync enabled shots or omitted availability");
				route(c, body(shotId, 1, selector)).run();
				require(player.getAutoSoulShot().contains(shotId) && probe.charges == 1, "Native activation/first charge failed");
				for (int i = 0; i < 3; i++) player.rechargeShots(!magic, magic);
				require(probe.charges == 4, "Native repeated shot recharge failed");
				route(c, body(shotId, 0, selector)).run(); player.rechargeShots(!magic, magic);
				require(!player.getAutoSoulShot().contains(shotId) && probe.charges == 4, "Native disable did not stop automatic recharge");
			}
			finally { org.l2jmobius.gameserver.handler.ItemHandler.getInstance().removeHandler(probe); }
			}
		});
		if (failures > 0) throw new AssertionError(failures + " autoshot checks failed");
	}
}
