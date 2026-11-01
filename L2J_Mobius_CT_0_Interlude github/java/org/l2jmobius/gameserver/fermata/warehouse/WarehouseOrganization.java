package org.l2jmobius.gameserver.fermata.warehouse;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;

/**
 * Named tabs and item assignments of one warehouse, in the caller's transaction. Every edit locks the warehouse's revision row and compares the quoted
 * revision, so concurrent edits have one winner. This class never commits, sends packets or derives permissions.
 */
public final class WarehouseOrganization
{
	private static final Logger LOGGER = Logger.getLogger(WarehouseOrganization.class.getName());

	public static final int KIND_PERSONAL = 1;
	public static final int KIND_CLAN = 2;
	public static final int KEY_STACK = 0;
	public static final int KEY_OBJECT = 1;

	static final int MAX_TABS = 20;

	private static final int MAX_NAME = 32;
	private static final int LOCK_TIMEOUT_SECONDS = 2;
	private static final int REORDER_OFFSET = 100;

	private WarehouseOrganization()
	{
	}

	public record Key(int kind, int owner)
	{
		public Key
		{
			if (((kind != KIND_PERSONAL) && (kind != KIND_CLAN)) || (owner <= 0))
			{
				throw new IllegalArgumentException("Invalid warehouse identity");
			}
		}
	}

	public record TabRow(int id, String name, int position)
	{
	}

	/** Stack types survive an empty warehouse. Concrete objects are removed when they leave it. */
	public record Assignment(int keyKind, int itemKey, int tab)
	{
	}

	public record Snapshot(long revision, List<TabRow> tabs, List<Assignment> assignments)
	{
	}

	public enum Result
	{
		APPLIED,
		STALE,
		INVALID
	}

	/**
	 * Creates the revision row on first use and serializes edits and transfers on it until the caller's transaction ends.
	 */
	static long lock(Connection con, Key key) throws SQLException
	{
		if (con.getAutoCommit())
		{
			throw new SQLException("Warehouse organization requires a transaction");
		}

		final long existing = selectRevision(con, key);
		if (existing > 0)
		{
			return existing;
		}

		try (PreparedStatement ps = con.prepareStatement("INSERT IGNORE INTO warehouse_organization (kind, owner_id) VALUES (?, ?)"))
		{
			ps.setInt(1, key.kind());
			ps.setInt(2, key.owner());
			ps.executeUpdate();
		}

		final long created = selectRevision(con, key);
		if (created <= 0)
		{
			throw new SQLException("Missing warehouse revision");
		}
		return created;
	}

	private static long selectRevision(Connection con, Key key) throws SQLException
	{
		try (PreparedStatement ps = con.prepareStatement("SELECT revision FROM warehouse_organization WHERE kind=? AND owner_id=? FOR UPDATE"))
		{
			ps.setQueryTimeout(LOCK_TIMEOUT_SECONDS);
			ps.setInt(1, key.kind());
			ps.setInt(2, key.owner());
			try (ResultSet rs = ps.executeQuery())
			{
				return rs.next() ? rs.getLong(1) : 0;
			}
		}
	}

	static Snapshot read(Connection con, Key key, int assignmentLimit) throws SQLException
	{
		final long revision = lock(con, key);
		final List<TabRow> tabs = new ArrayList<>();
		try (PreparedStatement ps = con.prepareStatement("SELECT tab_id, name, position FROM warehouse_tabs WHERE kind=? AND owner_id=? ORDER BY position LIMIT 21"))
		{
			ps.setInt(1, key.kind());
			ps.setInt(2, key.owner());
			try (ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					tabs.add(new TabRow(rs.getInt(1), rs.getString(2), rs.getInt(3)));
				}
			}
		}

		if (tabs.size() > MAX_TABS)
		{
			throw new SQLException("Warehouse tab bound exceeded");
		}

		final List<Assignment> assignments = new ArrayList<>();
		try (PreparedStatement ps = con.prepareStatement("SELECT key_kind, item_key, tab_id FROM warehouse_assignments WHERE kind=? AND owner_id=? ORDER BY key_kind, item_key LIMIT ?"))
		{
			ps.setInt(1, key.kind());
			ps.setInt(2, key.owner());
			ps.setInt(3, assignmentLimit + 1);
			try (ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					assignments.add(new Assignment(rs.getInt(1), rs.getInt(2), rs.getInt(3)));
				}
			}
		}

		if (assignments.size() > assignmentLimit)
		{
			throw new SQLException("Warehouse assignment bound exceeded");
		}

		return new Snapshot(revision, List.copyOf(tabs), List.copyOf(assignments));
	}

	static boolean validName(String name)
	{
		return (name != null) && !name.isBlank() && name.equals(name.strip()) && (name.length() <= MAX_NAME) && name.codePoints().noneMatch(c -> Character.isISOControl(c) || (Character.getType(c) == Character.FORMAT) || (Character.getType(c) == Character.SURROGATE));
	}

	static Result create(Connection con, Key key, long expected, String name) throws SQLException
	{
		if (!validName(name))
		{
			return Result.INVALID;
		}

		if (lock(con, key) != expected)
		{
			return Result.STALE;
		}

		final int count;
		try (PreparedStatement ps = con.prepareStatement("SELECT COUNT(*) FROM warehouse_tabs WHERE kind=? AND owner_id=?"))
		{
			ps.setInt(1, key.kind());
			ps.setInt(2, key.owner());
			try (ResultSet rs = ps.executeQuery())
			{
				rs.next();
				count = rs.getInt(1);
			}
		}

		if (count >= MAX_TABS)
		{
			return Result.INVALID;
		}

		try (PreparedStatement ps = con.prepareStatement("INSERT INTO warehouse_tabs (kind, owner_id, name, position) VALUES (?, ?, ?, ?)"))
		{
			ps.setInt(1, key.kind());
			ps.setInt(2, key.owner());
			ps.setString(3, name);
			ps.setInt(4, count);
			ps.executeUpdate();
		}

		advance(con, key);
		return Result.APPLIED;
	}

	static Result rename(Connection con, Key key, long expected, int tab, String name) throws SQLException
	{
		if ((tab <= 0) || !validName(name))
		{
			return Result.INVALID;
		}

		if (lock(con, key) != expected)
		{
			return Result.STALE;
		}

		if (!tabExists(con, key, tab))
		{
			return Result.INVALID;
		}

		try (PreparedStatement ps = con.prepareStatement("UPDATE warehouse_tabs SET name=? WHERE kind=? AND owner_id=? AND tab_id=?"))
		{
			ps.setString(1, name);
			ps.setInt(2, key.kind());
			ps.setInt(3, key.owner());
			ps.setInt(4, tab);
			ps.executeUpdate();
		}

		advance(con, key);
		return Result.APPLIED;
	}

	/** Deleting a tab only unassigns its items: the foreign key cascades to the assignments. */
	static Result delete(Connection con, Key key, long expected, int tab) throws SQLException
	{
		if (lock(con, key) != expected)
		{
			return Result.STALE;
		}

		final int position;
		try (PreparedStatement ps = con.prepareStatement("SELECT position FROM warehouse_tabs WHERE kind=? AND owner_id=? AND tab_id=?"))
		{
			ps.setInt(1, key.kind());
			ps.setInt(2, key.owner());
			ps.setInt(3, tab);
			try (ResultSet rs = ps.executeQuery())
			{
				if (!rs.next())
				{
					return Result.INVALID;
				}

				position = rs.getInt(1);
			}
		}

		try (PreparedStatement ps = con.prepareStatement("DELETE FROM warehouse_tabs WHERE kind=? AND owner_id=? AND tab_id=?"))
		{
			ps.setInt(1, key.kind());
			ps.setInt(2, key.owner());
			ps.setInt(3, tab);
			ps.executeUpdate();
		}

		// Ascending order keeps the unique position key valid at every row.
		try (PreparedStatement ps = con.prepareStatement("UPDATE warehouse_tabs SET position=position-1 WHERE kind=? AND owner_id=? AND position>? ORDER BY position ASC"))
		{
			ps.setInt(1, key.kind());
			ps.setInt(2, key.owner());
			ps.setInt(3, position);
			ps.executeUpdate();
		}

		advance(con, key);
		return Result.APPLIED;
	}

	static Result reorder(Connection con, Key key, long expected, List<Integer> order) throws SQLException
	{
		if ((order == null) || (order.size() > MAX_TABS) || (new HashSet<>(order).size() != order.size()))
		{
			return Result.INVALID;
		}

		if (lock(con, key) != expected)
		{
			return Result.STALE;
		}

		final Set<Integer> current = new HashSet<>();
		try (PreparedStatement ps = con.prepareStatement("SELECT tab_id FROM warehouse_tabs WHERE kind=? AND owner_id=?"))
		{
			ps.setInt(1, key.kind());
			ps.setInt(2, key.owner());
			try (ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					current.add(rs.getInt(1));
				}
			}
		}

		if (!current.equals(new HashSet<>(order)))
		{
			return Result.INVALID;
		}

		// InnoDB checks a unique key per row and has no deferred constraint, so positions move clear of 0..19 first.
		try (PreparedStatement ps = con.prepareStatement("UPDATE warehouse_tabs SET position=position+? WHERE kind=? AND owner_id=? ORDER BY position DESC"))
		{
			ps.setInt(1, REORDER_OFFSET);
			ps.setInt(2, key.kind());
			ps.setInt(3, key.owner());
			ps.executeUpdate();
		}

		try (PreparedStatement ps = con.prepareStatement("UPDATE warehouse_tabs SET position=? WHERE kind=? AND owner_id=? AND tab_id=?"))
		{
			for (int i = 0; i < order.size(); i++)
			{
				ps.setInt(1, i);
				ps.setInt(2, key.kind());
				ps.setInt(3, key.owner());
				ps.setInt(4, order.get(i));
				ps.addBatch();
			}
			ps.executeBatch();
		}

		advance(con, key);
		return Result.APPLIED;
	}

	/**
	 * The caller resolves keyKind and itemKey from an item currently stored in the warehouse. Wire values are never passed directly.
	 * @param tab the tab, 0 to unassign
	 */
	static Result assign(Connection con, Key key, long expected, int keyKind, int itemKey, int tab) throws SQLException
	{
		if ((keyKind < KEY_STACK) || (keyKind > KEY_OBJECT) || (itemKey <= 0) || (tab < 0))
		{
			return Result.INVALID;
		}

		if (lock(con, key) != expected)
		{
			return Result.STALE;
		}

		if (tab == 0)
		{
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM warehouse_assignments WHERE kind=? AND owner_id=? AND key_kind=? AND item_key=?"))
			{
				ps.setInt(1, key.kind());
				ps.setInt(2, key.owner());
				ps.setInt(3, keyKind);
				ps.setInt(4, itemKey);
				ps.executeUpdate();
			}
		}
		else
		{
			if (!tabExists(con, key, tab))
			{
				return Result.INVALID;
			}

			try (PreparedStatement ps = con.prepareStatement("INSERT INTO warehouse_assignments (kind, owner_id, key_kind, item_key, tab_id) VALUES (?, ?, ?, ?, ?) ON DUPLICATE KEY UPDATE tab_id=VALUES(tab_id)"))
			{
				ps.setInt(1, key.kind());
				ps.setInt(2, key.owner());
				ps.setInt(3, keyKind);
				ps.setInt(4, itemKey);
				ps.setInt(5, tab);
				ps.executeUpdate();
			}
		}

		advance(con, key);
		return Result.APPLIED;
	}

	private static boolean tabExists(Connection con, Key key, int tab) throws SQLException
	{
		try (PreparedStatement ps = con.prepareStatement("SELECT 1 FROM warehouse_tabs WHERE kind=? AND owner_id=? AND tab_id=?"))
		{
			ps.setInt(1, key.kind());
			ps.setInt(2, key.owner());
			ps.setInt(3, tab);
			try (ResultSet rs = ps.executeQuery())
			{
				return rs.next();
			}
		}
	}

	/** Under the same lock as the transfer or edit that caused it. */
	static void advance(Connection con, Key key) throws SQLException
	{
		try (PreparedStatement ps = con.prepareStatement("UPDATE warehouse_organization SET revision=revision+1 WHERE kind=? AND owner_id=? AND revision<9223372036854775807"))
		{
			ps.setInt(1, key.kind());
			ps.setInt(2, key.owner());
			if (ps.executeUpdate() != 1)
			{
				throw new SQLException("Warehouse revision exhausted");
			}
		}
	}

	/**
	 * Removes the tabs, assignments and clan history of a deleted character or clan, whose id the server may hand out again. A missing table only logs.
	 * @param kind {@link #KIND_PERSONAL} or {@link #KIND_CLAN}
	 * @param owner the character or clan id
	 */
	public static void deleteOwner(int kind, int owner)
	{
		try (Connection con = DatabaseFactory.getConnection())
		{
			try (PreparedStatement ps = con.prepareStatement("DELETE FROM warehouse_organization WHERE kind=? AND owner_id=?"))
			{
				ps.setInt(1, kind);
				ps.setInt(2, owner);
				ps.executeUpdate();
			}

			if (kind == KIND_CLAN)
			{
				try (PreparedStatement ps = con.prepareStatement("DELETE FROM warehouse_activity WHERE clan_id=?"))
				{
					ps.setInt(1, owner);
					ps.executeUpdate();
				}
			}
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "Could not remove warehouse organization of owner " + owner, e);
		}
	}
}
