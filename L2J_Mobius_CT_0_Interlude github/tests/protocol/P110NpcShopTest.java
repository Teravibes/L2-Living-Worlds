package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.commons.network.WritablePacket;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.buylist.BuyListHolder;
import org.l2jmobius.gameserver.model.item.holders.ItemHolder;
import org.l2jmobius.gameserver.model.item.holders.UniqueItemHolder;
import org.l2jmobius.gameserver.model.itemcontainer.PlayerInventory;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.clientpackets.RequestBuyItem;
import org.l2jmobius.gameserver.network.clientpackets.RequestSellItem;
import org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.protocol.classic110.P110TransactionInput;
import org.l2jmobius.gameserver.network.serverpackets.BuyList;
import org.l2jmobius.gameserver.network.serverpackets.SellList;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

/** Socket-free native dispatch and merchant window lifecycle, including the Interlude path. */
public final class P110NpcShopTest
{
	private static int failures;
	private interface Check { void run() throws Exception; }
	private static void check(String name, Check action)
	{
		try { action.run(); System.out.println("PASS " + name); }
		catch (Throwable error) { failures++; System.out.println("FAIL " + name + ": " + error); }
	}
	private static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }

	private static final class RecordingClient extends GameClient
	{
		final List<ServerPacket> packets = new ArrayList<>();
		RecordingClient(ProtocolProfile profile) throws Exception
		{
			super(new ProtocolTestConnection());
			selectProtocolProfile(profile);
			setProtocolOk(true);
			setConnectionState(ConnectionState.IN_GAME);
			InterludeWireFixtures.field(this, "_classicCryptReady", true);
			final Player player = (Player) InterludeWireFixtures.allocate(Player.class);
			InterludeWireFixtures.field(player, "_client", this);
			InterludeWireFixtures.field(player, "_quests", new HashMap<>());
			InterludeWireFixtures.field(player, "_inventory", new PlayerInventory(player));
			InterludeWireFixtures.field(this, "_player", player);
		}
		@SuppressWarnings("rawtypes")
		@Override protected void writePacket(WritablePacket packet)
		{
			packets.add((ServerPacket) packet);
		}
	}
	private static byte[] rows(boolean buy, long count)
	{
		final ByteBuffer b = ByteBuffer.allocate(buy ? 20 : 24).order(ByteOrder.LITTLE_ENDIAN);
		b.putInt(12).putInt(1).putInt(buy ? 1060 : 500);
		if (!buy) b.putInt(1060);
		return b.putLong(count).array();
	}
	private static void reject(int opcode, byte[] body)
	{
		try { P110TransactionInput.normalize(opcode, body); throw new AssertionError("Malformed shop selection accepted"); }
		catch (IllegalArgumentException | ArithmeticException expected) { }
	}
	private static ClientPacket route(RecordingClient client, int opcode, byte[] body) throws Exception
	{
		final ByteBuffer frame = ByteBuffer.allocate(body.length + 1).order(ByteOrder.LITTLE_ENDIAN).put((byte) opcode).put(body).flip();
		final ReadableBuffer input = ReadableBuffer.of(frame);
		final var packet = new ProtocolPacketHandler().handlePacket(input, client);
		require(packet != null, "Shop request has no handler");
		packet.init(client, input);
		require(((ClientPacket) packet).read(), "Native shop decoder rejected converted request");
		return (ClientPacket) P110Fields.value(packet, "_nativePacket");
	}
	private static String wire(RecordingClient client, int index) throws Exception
	{
		final byte[] bytes = InterludeWireFixtures.wire(client.packets.get(index), client, false);
		return HexFormat.of().formatHex(Arrays.copyOfRange(bytes, 2, bytes.length));
	}
	public static void main(String[] args) throws Exception
	{
		PlayerConfig.MAX_ITEM_IN_PACKET = 8;
		check("NPC buy request reaches native selection and quantity", () ->
		{
			final var packet = route(new RecordingClient(ProtocolProfile.CLASSIC_110), 0x40, rows(true, 3));
			require(packet instanceof RequestBuyItem, "Wrong buy handler");
			final var items = (List<?>) P110Fields.value(packet, "_items");
			final ItemHolder item = (ItemHolder) items.getFirst();
			require(P110Fields.intValue(packet, "_listId") == 12 && item.getId() == 1060 && item.getCount() == 3, "Buy fields differ");
		});
		check("NPC sell request reaches native object, item and quantity", () ->
		{
			final var packet = route(new RecordingClient(ProtocolProfile.CLASSIC_110), 0x37, rows(false, 3));
			require(packet instanceof RequestSellItem, "Wrong sell handler");
			final var items = (List<?>) P110Fields.value(packet, "_items");
			final UniqueItemHolder item = (UniqueItemHolder) items.getFirst();
			require(item.getObjectId() == 500 && item.getId() == 1060 && item.getCount() == 3, "Sell fields differ");
		});
		check("NPC shop requests reject overflow, invalid counts and malformed rows", () ->
		{
			for (int opcode : new int[] {0x40, 0x37})
			{
				final boolean buy = opcode == 0x40;
				for (long count : new long[] {0, -1, 2147483648L}) reject(opcode, rows(buy, count));
				final byte[] row = rows(buy, 1);
				reject(opcode, Arrays.copyOf(row, row.length - 1));
				reject(opcode, Arrays.copyOf(row, row.length + 1));
				row[4] = 9; reject(opcode, row);
				final byte[] badList = rows(buy, 1); Arrays.fill(badList, 0, 4, (byte) 0xff); reject(opcode, badList);
				final byte[] badItem = rows(buy, 1); Arrays.fill(badItem, 8, 12, (byte) 0); reject(opcode, badItem);
			}
		});
		check("Shop close reaches a bounded native inventory refresh", () ->
		{
			route(new RecordingClient(ProtocolProfile.CLASSIC_110), 0xD0, new byte[] {0x73, 0});
		});
		check("Sell opens merchant before publishing the sell pane", () ->
		{
			final var client = new RecordingClient(ProtocolProfile.CLASSIC_110);
			client.sendPacket(new SellList(client.getPlayer()));
			require(client.packets.size() == 2, "Sell needs an opening frame and a sell pane");
			require(wire(client, 0).equals("feb80000000000000000000000000000000000000000000000"), "Wrong empty buy opener");
			require(wire(client, 1).equals("feb80001000000000000000000000000"), "Wrong sell pane");
		});
		check("Buy publishes stock before the sell pane without clearing its list ID", () ->
		{
			final var client = new RecordingClient(ProtocolProfile.CLASSIC_110);
			client.sendPacket(new BuyList(new BuyListHolder(12), 100, 0));
			require(client.packets.size() == 2, "Buy needs both merchant panes");
			require(wire(client, 0).equals("feb8000000000064000000000000000c000000000000000000"), "Buy binding differs");
			require(wire(client, 1).equals("feb80001000000000000000000000000"), "Missing merchant sell pane");
		});
		check("Successful transaction completes the Classic window only", () ->
		{
			final var complete = Class.forName("org.l2jmobius.gameserver.network.protocol.classic110.P110MerchantPackets").getMethod("transactionComplete", Player.class);
			final var classic = new RecordingClient(ProtocolProfile.CLASSIC_110);
			complete.invoke(null, classic.getPlayer());
			require(classic.packets.size() == 1 && wire(classic, 0).equals("feb80001000000000000000000000001"), "Transaction completion missing");
			final var legacy = new RecordingClient(ProtocolProfile.INTERLUDE_746);
			complete.invoke(null, legacy.getPlayer());
			require(legacy.packets.isEmpty(), "Classic transaction reply leaked to Interlude");
		});
		check("Merchant sell price follows the server zero-price setting", () ->
		{
			final var client = new RecordingClient(ProtocolProfile.CLASSIC_110);
			final var item = P110GameplayWireTest.inventoryItem(500, 1060, false);
			InterludeWireFixtures.field(item.getTemplate(), "_sellable", true);
			InterludeWireFixtures.field(item.getTemplate(), "_referencePrice", 10);
			client.getPlayer().getInventory().getItems().add(item);
			final boolean original = org.l2jmobius.gameserver.config.custom.MerchantZeroSellPriceConfig.MERCHANT_ZERO_SELL_PRICE;
			try
			{
				for (boolean zero : new boolean[] {false, true})
				{
					org.l2jmobius.gameserver.config.custom.MerchantZeroSellPriceConfig.MERCHANT_ZERO_SELL_PRICE = zero;
					client.packets.clear();
					client.sendPacket(new SellList(client.getPlayer()));
					final byte[] bytes = HexFormat.of().parseHex(wire(client, 1));
					require(ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).getLong(bytes.length - 11) == (zero ? 0 : 5), "Displayed sell price differs from server setting");
				}
			}
			finally { org.l2jmobius.gameserver.config.custom.MerchantZeroSellPriceConfig.MERCHANT_ZERO_SELL_PRICE = original; }
		});
		check("Native Interlude merchant publication remains one packet", () ->
		{
			final var legacy = new RecordingClient(ProtocolProfile.INTERLUDE_746);
			legacy.sendPacket(new SellList(legacy.getPlayer()));
			require(legacy.packets.size() == 1 && wire(legacy, 0).equals("1000000000000000000000"), "Interlude SellList changed: " + wire(legacy, 0));
			legacy.packets.clear();
			legacy.sendPacket(new BuyList(new BuyListHolder(12), 100, 0));
			require(legacy.packets.size() == 1 && wire(legacy, 0).equals("11640000000c0000000000"), "Interlude BuyList changed: " + wire(legacy, 0));
		});
		if (failures > 0) throw new AssertionError(failures + " NPC merchant checks failed");
	}
}
