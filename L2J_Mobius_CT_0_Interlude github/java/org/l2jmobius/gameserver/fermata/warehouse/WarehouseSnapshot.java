package org.l2jmobius.gameserver.fermata.warehouse;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.ItemContainer;

/**
 * A frozen two-grid view with no retained live item reference. Compared as a value to find out whether a visit needs a new view.
 */
record WarehouseSnapshot(WarehouseWire.Snapshot metadata, List<WarehouseWire.ItemRow> inventory, List<WarehouseWire.ItemRow> stored)
{
	/** Mobius amounts are int; the client never offers more than this for one transfer row. */
	private static final long QUANTITY_MAX = Integer.MAX_VALUE;
	private static final int ASSIGNMENT_LIMIT = 65536;

	static WarehouseSnapshot capture(WarehouseVisit.State state, int permissions) throws SQLException
	{
		final Player player = state._client.getPlayer();
		final WarehouseOrganization.Key key = WarehouseAccess.key(state._warehouse);
		final WarehouseOrganization.Snapshot organization;
		try (Connection con = DatabaseFactory.getConnection())
		{
			con.setAutoCommit(false);
			final long revision = WarehouseOrganization.lock(con, key);
			organization = (state._organization != null) && (state._organization.revision() == revision) ? state._organization : WarehouseOrganization.read(con, key, ASSIGNMENT_LIMIT);
			con.commit();
		}

		if (state._organization != organization)
		{
			state._assignments.clear();
			for (WarehouseOrganization.Assignment assignment : organization.assignments())
			{
				state._assignments.put(assignmentKey(assignment.keyKind(), assignment.itemKey()), assignment.tab());
			}
			state._organization = organization;
		}

		final boolean personal = key.kind() == WarehouseOrganization.KIND_PERSONAL;
		final boolean inspect = (permissions & WarehouseWire.INSPECT) != 0;
		final List<WarehouseWire.ItemRow> inventory = items(player, player.getInventory(), false, personal, permissions, state._assignments);
		final List<WarehouseWire.ItemRow> stored = inspect ? items(player, state._warehouse, true, personal, permissions, state._assignments) : List.of();
		final List<WarehouseWire.Tab> tabs = new ArrayList<>();
		if (inspect)
		{
			for (WarehouseOrganization.TabRow tab : organization.tabs())
			{
				tabs.add(new WarehouseWire.Tab(tab.id(), tab.name()));
			}
		}

		final int capacity = !inspect ? 0 : personal ? player.getWareHouseLimit() : PlayerConfig.WAREHOUSE_SLOTS_CLAN;
		final WarehouseWire.Snapshot metadata = new WarehouseWire.Snapshot(state._view, organization.revision(), key.kind(), key.owner(), state._keeper.getObjectId(), permissions, capacity, player.getInventoryLimit(), player.getCurrentLoad(), player.getMaxLoad(), player.getAdena(), WarehouseVisitActions.DEPOSIT_LINE_FEE, QUANTITY_MAX, inventory.size(), stored.size(), List.copyOf(tabs));
		return new WarehouseSnapshot(metadata, inventory, stored);
	}

	static long assignmentKey(int kind, int id)
	{
		return (((long) kind) << 32) | Integer.toUnsignedLong(id);
	}

	/** The checks of {@code SendWareHouseDepositList}: ownership, equipped, quest, pet control, active enchant. */
	static boolean depositable(Player player, Item item, boolean personal, int count)
	{
		return (player.checkItemManipulation(item.getObjectId(), count, "deposit") != null) && item.isDepositable(personal) && item.isAvailable(player, true, personal);
	}

	private static List<WarehouseWire.ItemRow> items(Player player, ItemContainer container, boolean stored, boolean personal, int permissions, Map<Long, Integer> assignments)
	{
		if (container.getSize() > WarehouseWire.MAX_ITEMS)
		{
			throw new IllegalArgumentException("Warehouse view exceeds item bound");
		}

		final List<WarehouseWire.ItemRow> rows = new ArrayList<>(container.getSize());
		for (Item item : container.getItems())
		{
			if (item.getCount() <= 0)
			{
				continue;
			}

			final boolean eligible = stored ? (permissions & WarehouseWire.WITHDRAW) != 0 : ((permissions & WarehouseWire.DEPOSIT) != 0) && depositable(player, item, personal, 1);
			final int flags = (item.isStackable() ? WarehouseWire.STACKABLE : 0) | (eligible ? WarehouseWire.ELIGIBLE : 0);
			final int tab = stored ? assignments.getOrDefault(assignmentKey(item.isStackable() ? WarehouseOrganization.KEY_STACK : WarehouseOrganization.KEY_OBJECT, item.isStackable() ? item.getId() : item.getObjectId()), 0) : 0;
			final ItemTemplate template = item.getTemplate();
			final int augmentation = item.isAugmented() ? item.getAugmentation().getAugmentationId() : 0;
			rows.add(new WarehouseWire.ItemRow(item.getObjectId(), item.getId(), item.isStackable() ? item.getCount() : 1, item.getEnchantLevel() & 0xFFFF, template.getType1() & 0xFFFF, template.getType2() & 0xFFFF, item.getCustomType1() & 0xFFFF, item.getCustomType2() & 0xFFFF, template.getBodyPart().getMask(), augmentation, flags, tab));
		}

		rows.sort(Comparator.comparingInt(WarehouseWire.ItemRow::object));
		return List.copyOf(rows);
	}

	WarehouseSnapshot nextView(long view)
	{
		final WarehouseWire.Snapshot m = metadata;
		return new WarehouseSnapshot(new WarehouseWire.Snapshot(view, m.revision(), m.kind(), m.owner(), m.keeper(), m.permissions(), m.capacity(), m.inventoryCapacity(), m.weight(), m.maxWeight(), m.adena(), m.fee(), m.quantityMax(), m.inventoryTotal(), m.storedTotal(), m.tabs()), inventory, stored);
	}

	/** Both grids in pages of at most 128 items. An empty grid still gets one zero-row page. */
	void send(WarehouseVisit.State state, long request)
	{
		for (int side = 0; side < 2; side++)
		{
			final List<WarehouseWire.ItemRow> rows = side == 0 ? inventory : stored;
			for (int offset = 0; offset < Math.max(1, rows.size()); offset += WarehouseWire.PAGE_ITEMS)
			{
				if (!WarehouseVisit.authorized(state))
				{
					return;
				}

				state.send(request, new WarehouseWire.SnapshotPage(metadata, side, offset, List.copyOf(rows.subList(offset, Math.min(rows.size(), offset + WarehouseWire.PAGE_ITEMS)))));
			}
		}
	}
}
