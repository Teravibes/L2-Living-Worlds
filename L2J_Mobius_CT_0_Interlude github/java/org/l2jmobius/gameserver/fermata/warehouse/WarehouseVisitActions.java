package org.l2jmobius.gameserver.fermata.warehouse;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.gameserver.config.PlayerConfig;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.Inventory;
import org.l2jmobius.gameserver.model.itemcontainer.ItemContainer;
import org.l2jmobius.gameserver.model.itemcontainer.PlayerWarehouse;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.EnchantResult;
import org.l2jmobius.gameserver.network.serverpackets.InventoryUpdate;
import org.l2jmobius.gameserver.network.serverpackets.StatusUpdate;

/**
 * The work of one visit request, always under the visit's monitor.
 */
final class WarehouseVisitActions
{
	private static final Logger LOGGER = Logger.getLogger(WarehouseVisitActions.class.getName());

	static final long DEPOSIT_LINE_FEE = 30;

	private static final long HISTORY_INTERVAL_NS = 250000000L;

	private WarehouseVisitActions()
	{
	}

	static void history(WarehouseVisit.State state, WarehouseWire.Request request, WarehouseWire.History history, long now)
	{
		if ((state._permissions & WarehouseWire.HISTORY) == 0)
		{
			state.result(request.request(), WarehouseWire.Status.DENIED);
			return;
		}

		if ((state._lastHistoryAt != 0) && ((now - state._lastHistoryAt) < HISTORY_INTERVAL_NS))
		{
			state.result(request.request(), WarehouseWire.Status.THROTTLED);
			return;
		}

		state._lastHistoryAt = now;
		try (Connection con = DatabaseFactory.getConnection())
		{
			final WarehouseActivity.Filter filter = new WarehouseActivity.Filter(history.player(), history.item(), history.direction() == 2 ? -1 : history.direction(), history.fromMs(), history.untilMs());
			final WarehouseActivity.Page page = WarehouseActivity.read(con, state._warehouse.getOwnerId(), history.before(), filter, System.currentTimeMillis());
			final List<WarehouseWire.HistoryRow> rows = new ArrayList<>(page.rows().size());
			for (WarehouseActivity.Row row : page.rows())
			{
				rows.add(new WarehouseWire.HistoryRow(row.id(), row.player(), row.playerName(), row.item(), row.itemName(), row.quantity(), row.withdrawal(), row.timeMs()));
			}

			if (WarehouseVisit.authorized(state) && ((state._permissions & WarehouseWire.HISTORY) != 0))
			{
				state.send(request.request(), new WarehouseWire.HistoryPage(page.nextBefore(), page.more(), List.copyOf(rows)));
			}
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "Warehouse history failed.", e);
			state.result(request.request(), WarehouseWire.Status.FAILED);
		}
	}

	static void mutate(WarehouseVisit.State state, WarehouseWire.Request request)
	{
		if (request.operation() instanceof WarehouseWire.Deposit deposit)
		{
			transfer(state, request, deposit.items(), deposit.fee(), false);
			return;
		}

		if (request.operation() instanceof WarehouseWire.Withdraw withdraw)
		{
			transfer(state, request, withdraw.items(), 0, true);
			return;
		}

		if ((state._permissions & WarehouseWire.ORGANIZE) == 0)
		{
			state.result(request.request(), WarehouseWire.Status.DENIED);
			return;
		}

		int keyKind = WarehouseOrganization.KEY_STACK;
		int itemKey = 0;
		if (request.operation() instanceof WarehouseWire.Assign assignment)
		{
			final Item item = state._warehouse.getItemByObjectId(assignment.object());
			if (item == null)
			{
				state.result(request.request(), WarehouseWire.Status.STALE);
				return;
			}

			keyKind = item.isStackable() ? WarehouseOrganization.KEY_STACK : WarehouseOrganization.KEY_OBJECT;
			itemKey = item.isStackable() ? item.getId() : item.getObjectId();
		}

		final WarehouseOrganization.Key key = WarehouseAccess.key(state._warehouse);
		try (Connection con = DatabaseFactory.getConnection())
		{
			con.setAutoCommit(false);
			if (edit(con, key, request, keyKind, itemKey) == WarehouseOrganization.Result.APPLIED)
			{
				con.commit();
				state.result(request.request(), WarehouseWire.Status.APPLIED);
			}
			else
			{
				con.rollback();
				state.result(request.request(), WarehouseWire.Status.STALE);
			}
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "Warehouse organization edit failed.", e);
			state.result(request.request(), WarehouseWire.Status.FAILED);
		}
	}

	private static WarehouseOrganization.Result edit(Connection con, WarehouseOrganization.Key key, WarehouseWire.Request request, int keyKind, int itemKey) throws SQLException
	{
		final WarehouseWire.Operation operation = request.operation();
		if (operation instanceof WarehouseWire.Create op)
		{
			return WarehouseOrganization.create(con, key, request.revision(), op.name());
		}

		if (operation instanceof WarehouseWire.Rename op)
		{
			return WarehouseOrganization.rename(con, key, request.revision(), op.tab(), op.name());
		}

		if (operation instanceof WarehouseWire.Delete op)
		{
			return WarehouseOrganization.delete(con, key, request.revision(), op.tab());
		}

		if (operation instanceof WarehouseWire.Reorder op)
		{
			return WarehouseOrganization.reorder(con, key, request.revision(), op.tabs());
		}

		if (operation instanceof WarehouseWire.Assign op)
		{
			return WarehouseOrganization.assign(con, key, request.revision(), keyKind, itemKey, op.tab());
		}

		return WarehouseOrganization.Result.INVALID;
	}

	/**
	 * One confirmed batch, all or nothing at validation: rows are never reduced or substituted. The moves go through {@code ItemContainer.transferItem} with the
	 * same keeper, karma, capacity, weight and fee rules as {@code SendWareHouseDepositList} and {@code SendWareHouseWithDrawList}.
	 */
	private static void transfer(WarehouseVisit.State state, WarehouseWire.Request request, List<WarehouseWire.Transfer> items, long fee, boolean withdrawal)
	{
		final int permission = withdrawal ? WarehouseWire.WITHDRAW : WarehouseWire.DEPOSIT;
		if ((state._permissions & permission) == 0)
		{
			state.result(request.request(), WarehouseWire.Status.DENIED);
			return;
		}

		if ((items.size() > PlayerConfig.MAX_ITEM_IN_PACKET) || (fee != (withdrawal ? 0 : Math.multiplyExact(items.size(), DEPOSIT_LINE_FEE))))
		{
			state.result(request.request(), WarehouseWire.Status.STALE);
			return;
		}

		// Mobius amounts are int.
		for (WarehouseWire.Transfer row : items)
		{
			if (row.quantity() > Integer.MAX_VALUE)
			{
				state.result(request.request(), WarehouseWire.Status.INVALID);
				return;
			}
		}

		final Player player = state._client.getPlayer();
		if (!state._client.getFloodProtectors().canPerformTransaction())
		{
			state.result(request.request(), WarehouseWire.Status.THROTTLED);
			return;
		}

		final Npc manager = state._keeper;
		if (!manager.canInteract(player) && !player.isGM())
		{
			player.sendPacket(SystemMessageId.YOU_FAILED_AT_SENDING_THE_PACKAGE_BECAUSE_YOU_ARE_TOO_FAR_FROM_THE_WAREHOUSE);
			state.result(request.request(), WarehouseWire.Status.DENIED);
			return;
		}

		if (player.getActiveEnchantItemId() != Player.ID_NONE)
		{
			player.sendPacket(SystemMessageId.YOU_HAVE_CANCELLED_THE_ENCHANTING_PROCESS);
			player.sendPacket(new EnchantResult(0));
			player.setActiveEnchantItemId(Player.ID_NONE);
		}

		WarehouseWire.Status status;
		try
		{
			synchronized (state._warehouse)
			{
				status = withdrawal ? withdraw(state._warehouse, player, manager, items) : deposit(state._warehouse, player, manager, items, (int) fee);
			}
		}
		catch (ArithmeticException e)
		{
			status = WarehouseWire.Status.INVALID;
		}

		player.onActionRequest();
		state.result(request.request(), status);
	}

	private static WarehouseWire.Status deposit(ItemContainer warehouse, Player player, Npc manager, List<WarehouseWire.Transfer> items, int fee)
	{
		final boolean isPrivate = warehouse instanceof PlayerWarehouse;
		long currentAdena = player.getAdena();
		long slots = 0;
		for (WarehouseWire.Transfer row : items)
		{
			final int count = (int) row.quantity();
			final Item item = player.getInventory().getItemByObjectId(row.object());
			if ((item == null) || !WarehouseSnapshot.depositable(player, item, isPrivate, count))
			{
				return WarehouseWire.Status.INVALID;
			}

			if (item.getId() == Inventory.ADENA_ID)
			{
				currentAdena = Math.subtractExact(currentAdena, count);
			}

			if (!item.isStackable())
			{
				slots = Math.addExact(slots, count);
			}
			else
			{
				final Item stored = warehouse.getItemByItemId(item.getId());
				if (stored == null)
				{
					slots++;
				}
				else if (Math.addExact((long) stored.getCount(), (long) count) > maximumCount(item))
				{
					return WarehouseWire.Status.INVALID;
				}
			}
		}

		if (!warehouse.validateCapacity(slots))
		{
			player.sendPacket(SystemMessageId.YOU_HAVE_EXCEEDED_THE_QUANTITY_THAT_CAN_BE_INPUTTED);
			return WarehouseWire.Status.INVALID;
		}

		if ((currentAdena < fee) || !player.reduceAdena(ItemProcessType.FEE, fee, manager, false))
		{
			player.sendPacket(SystemMessageId.YOU_DO_NOT_HAVE_ENOUGH_ADENA);
			return WarehouseWire.Status.INVALID;
		}

		WarehouseWire.Status status = WarehouseWire.Status.APPLIED;
		final InventoryUpdate playerIU = new InventoryUpdate();
		final List<WarehouseActivity.Line> moved = new ArrayList<>(items.size());
		for (WarehouseWire.Transfer row : items)
		{
			final int count = (int) row.quantity();
			final Item oldItem = player.checkItemManipulation(row.object(), count, "deposit");
			if ((oldItem == null) || !oldItem.isDepositable(isPrivate) || !oldItem.isAvailable(player, true, isPrivate))
			{
				status = WarehouseWire.Status.FAILED;
				break;
			}

			final Item newItem = player.getInventory().transferItem(ItemProcessType.TRANSFER, row.object(), count, warehouse, player, manager);
			if (newItem == null)
			{
				status = WarehouseWire.Status.FAILED;
				break;
			}

			moved.add(WarehouseActivity.line(oldItem, count));
			if ((oldItem.getCount() > 0) && (oldItem != newItem))
			{
				playerIU.addModifiedItem(oldItem);
			}
			else
			{
				playerIU.addRemovedItem(oldItem);
			}
		}

		finish(player, playerIU);
		WarehouseActivity.record(warehouse, player, false, moved);
		return status;
	}

	private static WarehouseWire.Status withdraw(ItemContainer warehouse, Player player, Npc manager, List<WarehouseWire.Transfer> items)
	{
		long weight = 0;
		long slots = 0;
		for (WarehouseWire.Transfer row : items)
		{
			final int count = (int) row.quantity();
			final Item item = warehouse.getItemByObjectId(row.object());
			if ((item == null) || (item.getCount() < count) || (!item.isStackable() && (count != 1)))
			{
				return WarehouseWire.Status.INVALID;
			}

			weight = Math.addExact(weight, Math.multiplyExact((long) count, (long) item.getTemplate().getWeight()));
			if (!item.isStackable())
			{
				slots = Math.addExact(slots, count);
			}
			else
			{
				final Item carried = player.getInventory().getItemByItemId(item.getId());
				if (carried == null)
				{
					slots++;
				}
				else if (Math.addExact((long) carried.getCount(), (long) count) > maximumCount(item))
				{
					return WarehouseWire.Status.INVALID;
				}
			}
		}

		if (!player.getInventory().validateCapacity(slots))
		{
			player.sendPacket(SystemMessageId.YOUR_INVENTORY_IS_FULL);
			return WarehouseWire.Status.INVALID;
		}

		if (!player.getInventory().validateWeight(weight))
		{
			player.sendPacket(SystemMessageId.YOU_HAVE_EXCEEDED_THE_WEIGHT_LIMIT);
			return WarehouseWire.Status.INVALID;
		}

		WarehouseWire.Status status = WarehouseWire.Status.APPLIED;
		final InventoryUpdate playerIU = new InventoryUpdate();
		final List<WarehouseActivity.Line> moved = new ArrayList<>(items.size());
		for (WarehouseWire.Transfer row : items)
		{
			final int count = (int) row.quantity();
			final Item oldItem = warehouse.getItemByObjectId(row.object());
			if ((oldItem == null) || (oldItem.getCount() < count))
			{
				status = WarehouseWire.Status.FAILED;
				break;
			}

			final Item newItem = warehouse.transferItem(ItemProcessType.TRANSFER, row.object(), count, player.getInventory(), player, manager);
			if (newItem == null)
			{
				status = WarehouseWire.Status.FAILED;
				break;
			}

			moved.add(WarehouseActivity.line(oldItem, count));
			if (newItem.isStackable() && !player.getInventory().getAllItemsByItemId(newItem.getId()).isEmpty())
			{
				playerIU.addModifiedItem(newItem);
			}
			else
			{
				playerIU.addNewItem(newItem);
			}
		}

		finish(player, playerIU);
		WarehouseActivity.record(warehouse, player, true, moved);
		return status;
	}

	/** {@code Item.changeCount} clamps silently at the top, so a row that would pass the limit is refused before anything moves. */
	private static long maximumCount(Item item)
	{
		return item.getId() == Inventory.ADENA_ID ? Inventory.MAX_ADENA : Integer.MAX_VALUE;
	}

	private static void finish(Player player, InventoryUpdate playerIU)
	{
		player.sendInventoryUpdate(playerIU);
		final StatusUpdate su = new StatusUpdate(player);
		su.addAttribute(StatusUpdate.CUR_LOAD, player.getCurrentLoad());
		player.sendPacket(su);
	}
}
