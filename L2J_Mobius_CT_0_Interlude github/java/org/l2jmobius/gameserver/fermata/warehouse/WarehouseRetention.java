package org.l2jmobius.gameserver.fermata.warehouse;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.fermata.FermataConfig;

/**
 * Deletes at most 1000 expired clan history rows per minute. Runs only while warehouse organization is enabled.
 */
public final class WarehouseRetention
{
	private static final Logger LOGGER = Logger.getLogger(WarehouseRetention.class.getName());
	private static final AtomicBoolean STARTED = new AtomicBoolean();
	private static final long PERIOD_MS = 60000;

	private WarehouseRetention()
	{
	}

	public static void start()
	{
		if (!FermataConfig.ENABLE_WAREHOUSE_ORGANIZATION || !STARTED.compareAndSet(false, true))
		{
			return;
		}

		ThreadPool.scheduleAtFixedRate(WarehouseRetention::prune, PERIOD_MS, PERIOD_MS);
	}

	private static void prune()
	{
		try (Connection con = DatabaseFactory.getConnection())
		{
			WarehouseActivity.prune(con, System.currentTimeMillis());
		}
		catch (SQLException e)
		{
			LOGGER.log(Level.WARNING, "Warehouse activity retention deferred.", e);
		}
	}
}
