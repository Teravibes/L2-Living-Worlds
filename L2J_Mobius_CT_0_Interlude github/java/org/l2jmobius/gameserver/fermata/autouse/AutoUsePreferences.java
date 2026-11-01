package org.l2jmobius.gameserver.fermata.autouse;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.gameserver.model.actor.Player;

/**
 * Coalesced settings writes to {@code fermata_auto_use}, off the request and consumable paths. The one read happens at world entry, and not at all on a quick
 * relog.
 */
final class AutoUsePreferences
{
	private static final Logger LOGGER = Logger.getLogger(AutoUsePreferences.class.getName());
	private static final int CAPACITY = 8192;
	private static final int FLUSH_BUDGET = 64;
	private static final PreferenceBuffer BUFFER = new PreferenceBuffer(CAPACITY);

	private AutoUsePreferences()
	{
	}

	/** @return {@code false} if the buffer is full or the stored value could not be read, which leaves the character unregistered. */
	static boolean activate(Player player)
	{
		final int owner = player.getObjectId();
		if (BUFFER.contains(owner))
		{
			return BUFFER.activate(owner, "");
		}

		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT preferences FROM fermata_auto_use WHERE charId=?"))
		{
			ps.setInt(1, owner);
			try (ResultSet rs = ps.executeQuery())
			{
				return BUFFER.activate(owner, rs.next() ? rs.getString(1) : "");
			}
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "Could not load auto use preferences of " + player, e);
			return false;
		}
	}

	static void release(Player player)
	{
		BUFFER.release(player.getObjectId());
	}

	static String restore(Player player)
	{
		return BUFFER.restore(player.getObjectId(), "");
	}

	static void save(Player player, String value, BooleanSupplier current)
	{
		BUFFER.trySave(player.getObjectId(), value, current);
	}

	static synchronized void flush()
	{
		flush(FLUSH_BUDGET);
	}

	static synchronized void flushAll()
	{
		flush(CAPACITY);
	}

	private static void flush(int budget)
	{
		final List<PreferenceBuffer.Write> writes = BUFFER.pending(budget);
		if (writes.isEmpty())
		{
			return;
		}

		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("INSERT INTO fermata_auto_use (charId, preferences) VALUES (?, ?) ON DUPLICATE KEY UPDATE preferences=VALUES(preferences)"))
		{
			for (PreferenceBuffer.Write write : writes)
			{
				ps.setInt(1, write.owner());
				ps.setString(2, write.value());
				ps.execute();
				BUFFER.committed(write);
			}
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "Could not save auto use preferences; retaining pending writes.", e);
		}
	}
}
