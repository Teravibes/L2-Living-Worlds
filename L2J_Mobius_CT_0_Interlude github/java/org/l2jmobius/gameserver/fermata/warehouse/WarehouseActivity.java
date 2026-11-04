package org.l2jmobius.gameserver.fermata.warehouse;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.item.instance.Item;
import org.l2jmobius.gameserver.model.itemcontainer.ClanWarehouse;
import org.l2jmobius.gameserver.model.itemcontainer.ItemContainer;
import org.l2jmobius.gameserver.model.itemcontainer.PlayerWarehouse;
import org.l2jmobius.gameserver.fermata.FermataConfig;

/**
 * Immutable clan history, equipment assignment removal and the warehouse revision of every personal and clan transfer. No method here authorizes access;
 * history reads are only reached from an authorized keeper visit.
 */
public final class WarehouseActivity
{
	private static final Logger LOGGER = Logger.getLogger(WarehouseActivity.class.getName());

	public static final int PAGE_SIZE = 50;
	public static final int SCAN_SIZE = 1000;
	public static final int RETENTION_DAYS = 90;

	private static final long RETENTION_MS = RETENTION_DAYS * 86400000L;
	private static final int QUERY_TIMEOUT_SECONDS = 2;

	private WarehouseActivity()
	{
	}

	public record Line(int objectId, int itemId, String itemName, long quantity, boolean stackable)
	{
	}

	public record Row(long id, int player, String playerName, int item, String itemName, long quantity, boolean withdrawal, long timeMs)
	{
	}

	/** A traversal starts at before=0. nextBefore advances even if the filters match no scanned rows. */
	public record Page(List<Row> rows, long nextBefore, boolean more)
	{
	}

	/** Direction: -1 both, 0 deposit, 1 withdrawal. */
	public record Filter(String player, String item, int direction, long fromMs, long untilMs)
	{
		public Filter
		{
			if ((player == null) || (item == null) || (player.length() > 32) || (item.length() > 128) || (direction < -1) || (direction > 1) || (fromMs > untilMs))
			{
				throw new IllegalArgumentException("Invalid history filter");
			}

			player = player.toLowerCase(Locale.ROOT);
			item = item.toLowerCase(Locale.ROOT);
		}
	}

	/**
	 * @param item the moved item, read for its identity only
	 * @param quantity the moved quantity
	 * @return a frozen line with no live item reference
	 */
	public static Line line(Item item, int quantity)
	{
		return new Line(item.getObjectId(), item.getId(), item.getName(), quantity, item.isStackable());
	}

	/**
	 * Records a finished transfer of a personal or clan warehouse, from the enhanced bank and from the retail {@code SendWareHouse*} packets alike. Does
	 * nothing while the feature is off, and for freight or any other container.
	 * <p>
	 * FERMATA-ADAPT: ideally this commits in one SQL decision with the item rows. Mobius writes items through {@code Item.updateDatabase}, so this
	 * runs right after the move in its own transaction: a crash or database error between the two loses the history row and the revision bump, never items.
	 * @param warehouse the warehouse
	 * @param player the acting player
	 * @param withdrawal {@code true} for items leaving the warehouse
	 * @param lines the lines that actually moved
	 */
	public static void record(ItemContainer warehouse, Player player, boolean withdrawal, List<Line> lines)
	{
		if (!FermataConfig.ENABLE_WAREHOUSE_ORGANIZATION || (!(warehouse instanceof PlayerWarehouse) && !(warehouse instanceof ClanWarehouse)))
		{
			return;
		}

		final List<Line> moved = new ArrayList<>(lines.size());
		for (Line line : lines)
		{
			if (line.quantity() > 0)
			{
				moved.add(line);
			}
		}

		if (moved.isEmpty())
		{
			return;
		}

		final WarehouseOrganization.Key key = WarehouseAccess.key(warehouse);
		try (Connection con = DatabaseFactory.getConnection())
		{
			con.setAutoCommit(false);
			WarehouseOrganization.lock(con, key);
			if (withdrawal)
			{
				try (PreparedStatement ps = con.prepareStatement("DELETE FROM warehouse_assignments WHERE kind=? AND owner_id=? AND key_kind=? AND item_key=?"))
				{
					for (Line line : moved)
					{
						if (!line.stackable())
						{
							ps.setInt(1, key.kind());
							ps.setInt(2, key.owner());
							ps.setInt(3, WarehouseOrganization.KEY_OBJECT);
							ps.setInt(4, line.objectId());
							ps.addBatch();
						}
					}
					ps.executeBatch();
				}
			}

			if (key.kind() == WarehouseOrganization.KIND_CLAN)
			{
				final String transaction = UUID.randomUUID().toString();
				final long now = System.currentTimeMillis();
				try (PreparedStatement ps = con.prepareStatement("INSERT INTO warehouse_activity (transaction_id, line, clan_id, player_id, player_name, item_id, item_name, quantity, direction, occurred_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)"))
				{
					for (int i = 0; i < moved.size(); i++)
					{
						final Line line = moved.get(i);
						ps.setString(1, transaction);
						ps.setInt(2, i);
						ps.setInt(3, key.owner());
						ps.setInt(4, player.getObjectId());
						ps.setString(5, player.getName());
						ps.setInt(6, line.itemId());
						ps.setString(7, line.itemName());
						ps.setLong(8, line.quantity());
						ps.setInt(9, withdrawal ? 1 : 0);
						ps.setLong(10, now);
						ps.addBatch();
					}
					ps.executeBatch();
				}
			}

			WarehouseOrganization.advance(con, key);
			con.commit();
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "Could not record warehouse activity for " + player, e);
		}
	}

	/**
	 * Scans at most {@link #SCAN_SIZE} indexed clan rows and keeps at most {@link #PAGE_SIZE} matches, with no unbounded LIKE search or OFFSET scan. A client
	 * continues an empty page when more=true. Date ranges intersect the last {@link #RETENTION_DAYS} days.
	 */
	static Page read(Connection con, int clan, long before, Filter filter, long nowMs) throws SQLException
	{
		if ((clan <= 0) || (before < 0))
		{
			throw new IllegalArgumentException("Invalid history cursor");
		}

		final long from = Math.max(filter.fromMs(), nowMs - RETENTION_MS);
		final long until = Math.min(filter.untilMs(), nowMs);
		if (from > until)
		{
			return new Page(List.of(), 0, false);
		}

		final List<Row> matches = new ArrayList<>();
		long next = 0;
		int scanned = 0;
		boolean exhausted = false;
		try (PreparedStatement ps = con.prepareStatement("SELECT activity_id, player_id, player_name, item_id, item_name, quantity, direction, occurred_at FROM warehouse_activity WHERE clan_id=? AND activity_id<? ORDER BY activity_id DESC LIMIT ?"))
		{
			ps.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
			ps.setInt(1, clan);
			ps.setLong(2, before == 0 ? Long.MAX_VALUE : before);
			ps.setInt(3, SCAN_SIZE);
			try (ResultSet rs = ps.executeQuery())
			{
				while ((scanned < SCAN_SIZE) && (matches.size() < PAGE_SIZE))
				{
					if (!rs.next())
					{
						exhausted = true;
						break;
					}

					scanned++;
					next = rs.getLong(1);

					// The time is not assumed to follow id order across concurrent commits.
					final long time = rs.getLong(8);
					if ((time < from) || (time > until))
					{
						continue;
					}

					final String playerName = rs.getString(3);
					final String itemName = rs.getString(5);
					final int direction = rs.getInt(7);
					if (((filter.direction() != -1) && (filter.direction() != direction)) || !playerName.toLowerCase(Locale.ROOT).contains(filter.player()) || !itemName.toLowerCase(Locale.ROOT).contains(filter.item()))
					{
						continue;
					}

					matches.add(new Row(next, rs.getInt(2), playerName, rs.getInt(4), itemName, rs.getLong(6), direction == 1, time));
				}
			}
		}

		return new Page(List.copyOf(matches), exhausted ? 0 : next, !exhausted);
	}

	/** One bounded housekeeping step. */
	static int prune(Connection con, long nowMs) throws SQLException
	{
		try (PreparedStatement ps = con.prepareStatement("DELETE FROM warehouse_activity WHERE occurred_at<? ORDER BY occurred_at, activity_id LIMIT 1000"))
		{
			ps.setQueryTimeout(QUERY_TIMEOUT_SECONDS);
			ps.setLong(1, nowMs - RETENTION_MS);
			return ps.executeUpdate();
		}
	}
}
