package org.l2jmobius.gameserver.network;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.List;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.config.FloodProtectorConfig;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.data.holders.AccessLevel;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Warehouse;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.clan.ClanAccess;
import org.l2jmobius.gameserver.model.clan.ClanMember;
import org.l2jmobius.gameserver.model.clan.ClanPrivileges;
import org.l2jmobius.gameserver.model.item.WarehouseItem;
import org.l2jmobius.gameserver.model.itemcontainer.ClanWarehouse;
import org.l2jmobius.gameserver.model.itemcontainer.PlayerInventory;
import org.l2jmobius.gameserver.model.itemcontainer.PlayerWarehouse;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;
import org.l2jmobius.gameserver.network.protocol.ProtocolPacketHandler;
import org.l2jmobius.gameserver.network.protocol.ProtocolProfile;
import org.l2jmobius.gameserver.network.protocol.classic110.P110Fields;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;
import org.l2jmobius.gameserver.network.serverpackets.SortedWareHouseWithdrawalList;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
import org.l2jmobius.gameserver.network.serverpackets.WareHouseDepositList;
import org.l2jmobius.gameserver.network.serverpackets.WareHouseWithdrawalList;
import org.l2jmobius.gameserver.util.FloodProtectorSettings;

/** Clan container framing and real native refusal checks, without a DB, sockets or item writes. */
public final class P110ClanWarehouseTest
{
	private static int failures;
	private interface Check { void run() throws Exception; }
	private static void require(boolean ok, String message) { if (!ok) throw new AssertionError(message); }
	private static void check(String name, Check action)
	{
		try { action.run(); System.out.println("PASS " + name); }
		catch (Throwable error) { failures++; error.printStackTrace(System.out); System.out.println("FAIL " + name + ": " + error); }
	}

	// A capacity refusal exposes arrival past the real privilege checks, without executing persistent transfers.
	private static final class BoundedInventory extends PlayerInventory
	{
		int probes;
		BoundedInventory(Player owner) { super(owner); }
		@Override public boolean validateCapacity(long slots) { probes++; require(slots == 1, "Wrong requested inventory slots"); return false; }
	}
	private static final class ReachableWarehouse extends Warehouse
	{
		private ReachableWarehouse() { super(null); }
		@Override public boolean canInteract(Player player) { return true; }
	}
	private record Fixture(InterludeWireFixtures.TestClient client, Player player, ClanWarehouse warehouse, BoundedInventory inventory) { }
	private static Fixture fixture(boolean leader, boolean privilege) throws Exception
	{
		final var client = InterludeWireFixtures.client();
		client.selectProtocolProfile(ProtocolProfile.CLASSIC_110);
		client.setProtocolOk(true);
		client.setConnectionState(ConnectionState.IN_GAME);
		InterludeWireFixtures.field(client, "_classicCryptReady", true);
		final var player = (Player) InterludeWireFixtures.allocate(Player.class);
		InterludeWireFixtures.field(player, "_objectId", 1000);
		InterludeWireFixtures.field(player, "_client", client);
		InterludeWireFixtures.field(player, "_accessLevel", new AccessLevel());
		InterludeWireFixtures.field(player, "_activeEnchantItemId", Player.ID_NONE);
		final var privileges = new ClanPrivileges();
		if (privilege) privileges.setMinimumPrivileges(ClanAccess.ACCESS_WAREHOUSE);
		InterludeWireFixtures.field(player, "_clanPrivileges", privileges);
		final var clan = (Clan) InterludeWireFixtures.allocate(Clan.class);
		InterludeWireFixtures.field(clan, "_clanId", 2000);
		final var member = (ClanMember) InterludeWireFixtures.allocate(ClanMember.class);
		InterludeWireFixtures.field(member, "_objectId", leader ? 1000 : 1001);
		InterludeWireFixtures.field(clan, "_leader", member);
		InterludeWireFixtures.field(player, "_clan", clan);
		InterludeWireFixtures.field(player, "_clanId", 2000);
		final var warehouse = new ClanWarehouse(clan);
		final var item = P110GameplayWireTest.inventoryItem(100, 57, false);
		InterludeWireFixtures.field(item.getTemplate(), "_stackable", true);
		warehouse.getItems().add(item);
		final var inventory = new BoundedInventory(player);
		InterludeWireFixtures.field(player, "_inventory", inventory);
		InterludeWireFixtures.field(player, "_activeWarehouse", warehouse);
		InterludeWireFixtures.field(player, "_warehouse", new PlayerWarehouse(player));
		InterludeWireFixtures.field(player, "_lastFolkNpc", InterludeWireFixtures.allocate(ReachableWarehouse.class));
		InterludeWireFixtures.field(client, "_player", player);
		return new Fixture(client, player, warehouse, inventory);
	}
	private static void execute(Fixture f, int opcode) throws Exception
	{
		final var input = ReadableBuffer.of(ByteBuffer.allocate(17).order(ByteOrder.LITTLE_ENDIAN).put((byte) opcode).putInt(1).putInt(100).putLong(3).flip());
		final var packet = new ProtocolPacketHandler().handlePacket(input, f.client());
		require(packet != null, "Missing clan warehouse route");
		packet.init(f.client(), input);
		require(((ClientPacket) packet).read(), "Converted native request failed to read");
		final var nativePacket = (ClientPacket) P110Fields.value(packet, "_nativePacket");
		final var run = nativePacket.getClass().getDeclaredMethod("runImpl");
		run.setAccessible(true);
		run.invoke(nativePacket);
		require(f.warehouse().getItemByObjectId(100).getCount() == 3 && f.inventory().getSize() == 0, "Refused transfer mutated containers");
		for (var reply : f.client().sent) InterludeWireFixtures.wire(reply, f.client(), false);
		require(!f.client().closed, "Clan warehouse response disconnected Classic client");
	}
	private static void message(Fixture f, SystemMessageId expected)
	{
		require(f.client().sent.stream().anyMatch(p -> p instanceof SystemMessage sm && sm.getId() == expected.getId()), "Missing refusal: " + expected);
	}
	private static ServerPacket list(boolean deposit, boolean sorted, List<?> items) throws Exception
	{
		final var type = deposit ? WareHouseDepositList.class : sorted ? SortedWareHouseWithdrawalList.class : WareHouseWithdrawalList.class;
		final var packet = (ServerPacket) InterludeWireFixtures.allocate(type);
		InterludeWireFixtures.field(packet, "_whType", 2);
		InterludeWireFixtures.field(packet, "_playerAdena", 456);
		InterludeWireFixtures.field(packet, sorted ? "_objects" : "_items", items);
		return packet;
	}
	public static void main(String[] args) throws Exception
	{
		PlayerConfig.MAX_ITEM_IN_PACKET = 8;
		PlayerConfig.ALT_GAME_KARMA_PLAYER_CAN_USE_WAREHOUSE = true;
		FloodProtectorConfig.FLOOD_PROTECTOR_TRANSACTION = new FloodProtectorSettings("ClanWarehouseFixture");
		check("clan deposit and withdrawal publish type 2 empty frames", () ->
		{
			P110GameplayWireTest.assertWire(list(true, false, List.of()), "410200c8010000000000000000000000000000");
			P110GameplayWireTest.assertWire(list(false, false, List.of()), "420200c8010000000000000000000000000000");
		});
		check("clan populated and sorted frames preserve objects and quantities", () ->
		{
			final var item = P110GameplayWireTest.inventoryItem(100, 57, false);
			InterludeWireFixtures.field(item.getTemplate(), "_stackable", true);
			final String row = "0064000000390000000003000000000000000400000000000000000000000000fffffffff1d8ffff01";
			P110GameplayWireTest.assertWire(list(true, false, List.of(item)), "410200c801000000000000000000000100390000000100" + row + "64000000");
			P110GameplayWireTest.assertWire(list(false, false, List.of(item)), "420200c801000000000000010001003900000000000000" + row + "640000000000000000000000");
			P110GameplayWireTest.assertWire(list(false, true, List.of(new WarehouseItem(item))), "420200c801000000000000010001003900000000000000" + row + "640000000000000000000000");
		});
		check("native clan withdrawal denies ordinary members when leader only", () ->
		{
			PlayerConfig.ALT_MEMBERS_CAN_WITHDRAW_FROM_CLANWH = false;
			final var f = fixture(false, true);
			execute(f, 0x3c);
			message(f, SystemMessageId.ITEMS_LEFT_AT_THE_CLAN_HALL_WAREHOUSE_CAN_ONLY_BE_RETRIEVED_BY_THE_CLAN_LEADER_DO_YOU_WANT_TO_CONTINUE);
			require(f.inventory().probes == 0, "Nonleader reached inventory mutation checks");
		});
		check("native clan withdrawal denies members without warehouse privilege", () ->
		{
			PlayerConfig.ALT_MEMBERS_CAN_WITHDRAW_FROM_CLANWH = true;
			final var f = fixture(false, false);
			execute(f, 0x3c);
			require(f.inventory().probes == 0 && f.client().sent.isEmpty(), "Unprivileged member passed withdrawal guard");
		});
		check("native leader and privileged member reach real capacity refusal", () ->
		{
			for (boolean leader : new boolean[] {true, false})
			{
				PlayerConfig.ALT_MEMBERS_CAN_WITHDRAW_FROM_CLANWH = !leader;
				final var f = fixture(leader, !leader);
				execute(f, 0x3c);
				require(f.inventory().probes == 1, "Authorized withdrawal stopped before capacity check");
				message(f, SystemMessageId.YOUR_INVENTORY_IS_FULL);
			}
		});
		check("private board entitlement cannot authorize clan deposits or withdrawals", () ->
		{
			for (int opcode : new int[] {0x3b, 0x3c})
			{
				final var f = fixture(true, true);
				InterludeWireFixtures.field(f.player(), "_lastFolkNpc", null);
				f.player().setBoardWarehouseUntil(System.currentTimeMillis() + 60000);
				require(!f.player().isBoardWarehouseOpen(), "Private entitlement opened clan warehouse");
				execute(f, opcode);
				message(f, SystemMessageId.YOU_FAILED_AT_SENDING_THE_PACKAGE_BECAUSE_YOU_ARE_TOO_FAR_FROM_THE_WAREHOUSE);
				require(f.inventory().probes == 0, "Distant clan transfer reached inventory checks");
			}
		});
		check("native clan transactions honor disabled access levels", () ->
		{
			for (int opcode : new int[] {0x3b, 0x3c})
			{
				final var f = fixture(true, true);
				InterludeWireFixtures.field(f.player().getAccessLevel(), "_allowTransaction", false);
				execute(f, opcode);
				require(f.inventory().probes == 0 && f.client().sent.size() == 1, "Disabled account reached item processing");
				require(f.client().sent.getFirst() instanceof SystemMessage, "Missing disabled transaction response");
			}
		});
		if (failures > 0) throw new AssertionError(failures + " clan warehouse checks failed");
	}
}
