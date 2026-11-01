package org.l2jmobius.gameserver.fermata.warehouse;

import org.l2jmobius.gameserver.config.GeneralConfig;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.clan.Clan;
import org.l2jmobius.gameserver.model.clan.ClanAccess;
import org.l2jmobius.gameserver.model.itemcontainer.ClanWarehouse;
import org.l2jmobius.gameserver.model.itemcontainer.ItemContainer;
import org.l2jmobius.gameserver.model.itemcontainer.PlayerWarehouse;
import org.l2jmobius.gameserver.fermata.FermataConfig;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.network.ConnectionState;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Current authority only. A remembered visit or a client flag never grants warehouse rights.
 */
final class WarehouseAccess
{
	private WarehouseAccess()
	{
	}

	static int permissions(boolean clan, boolean member, boolean inspect, boolean leader, boolean transaction, boolean membersWithdraw)
	{
		if (!clan)
		{
			return WarehouseWire.INSPECT | WarehouseWire.DEPOSIT | WarehouseWire.WITHDRAW | WarehouseWire.ORGANIZE;
		}

		if (!member)
		{
			return 0;
		}

		int rights = transaction ? WarehouseWire.DEPOSIT : 0;
		if (inspect)
		{
			rights |= WarehouseWire.INSPECT | WarehouseWire.HISTORY;
			if (leader)
			{
				rights |= WarehouseWire.ORGANIZE;
			}

			if (transaction && (membersWithdraw || leader))
			{
				rights |= WarehouseWire.WITHDRAW;
			}
		}
		return rights;
	}

	static int current(GameClient client, int playerId, Npc keeper, ItemContainer warehouse)
	{
		final Player player = client.getPlayer();
		if (!FermataConfig.ENABLE_WAREHOUSE_ORGANIZATION || !GeneralConfig.ALLOW_WAREHOUSE || client.isDetached() || (client.getConnectionState() != ConnectionState.IN_GAME) || !client.hasFermataCapability(FermataProtocol.WAREHOUSE_ORGANIZATION))
		{
			return 0;
		}

		if ((player == null) || (player.getObjectId() != playerId) || (player.getActiveWarehouse() != warehouse))
		{
			return 0;
		}

		if ((keeper == null) || !keeper.isWarehouse() || (player.getLastFolkNPC() != keeper) || !inKeeperReach(player, keeper))
		{
			return 0;
		}

		if (player.isTeleporting() || player.inObserverMode() || player.isProcessingTransaction() || (!PlayerConfig.ALT_GAME_KARMA_PLAYER_CAN_USE_WAREHOUSE && (player.getKarma() > 0)))
		{
			return 0;
		}

		if (warehouse instanceof PlayerWarehouse personal)
		{
			return personal.getOwner() == player ? permissions(false, true, true, true, true, true) : 0;
		}

		if (!(warehouse instanceof ClanWarehouse))
		{
			return 0;
		}

		final Clan clan = player.getClan();
		final boolean member = (clan != null) && (clan.getLevel() > 0) && (clan.getWarehouse() == warehouse);
		final boolean leader = player.isClanLeader();
		return permissions(true, member, leader || player.hasAccess(ClanAccess.ACCESS_WAREHOUSE), leader, player.getAccessLevel().allowTransaction(), PlayerConfig.ALT_MEMBERS_CAN_WITHDRAW_FROM_CLANWH);
	}

	/**
	 * Keeps the visit open through a short cast or sit. Real item moves additionally require Mobius's full
	 * {@code Npc.canInteract}, see {@link WarehouseVisitActions}. A GM may work from afar, as in {@code SendWareHouseDepositList}.
	 */
	private static boolean inKeeperReach(Player player, Npc keeper)
	{
		if (player.isGM())
		{
			return true;
		}

		return !player.isInStoreMode() && keeper.isInsideRadius3D(player, Npc.INTERACTION_DISTANCE) && (player.getInstanceId() == keeper.getInstanceId());
	}

	static WarehouseOrganization.Key key(ItemContainer warehouse)
	{
		if (warehouse instanceof ClanWarehouse)
		{
			return new WarehouseOrganization.Key(WarehouseOrganization.KIND_CLAN, warehouse.getOwnerId());
		}

		if (warehouse instanceof PlayerWarehouse)
		{
			return new WarehouseOrganization.Key(WarehouseOrganization.KIND_PERSONAL, warehouse.getOwnerId());
		}

		throw new IllegalArgumentException("Unsupported warehouse");
	}
}
