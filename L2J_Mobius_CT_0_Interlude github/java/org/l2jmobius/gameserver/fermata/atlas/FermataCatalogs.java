package org.l2jmobius.gameserver.fermata.atlas;

import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.gameserver.fermata.FermataConfig;
import org.l2jmobius.gameserver.fermata.crafting.FermataCraftingCatalog;
import org.l2jmobius.gameserver.handler.AdminCommandHandler;

/**
 * Lifecycle of the immutable Atlas and crafting catalogues. {@link #reload()} is the hook for data reloads: it does nothing before the first {@link #start()}, so the data loaders may call it during startup.
 */
public final class FermataCatalogs
{
	private static final Logger LOGGER = Logger.getLogger(FermataCatalogs.class.getName());
	
	private static volatile boolean _started;
	
	private FermataCatalogs()
	{
	}
	
	public static void start()
	{
		_started = true;
		AdminCommandHandler.getInstance().registerHandler(new AdminFermataCatalogs());
		build();
	}
	
	public static void reload()
	{
		if (_started)
		{
			build();
		}
	}
	
	/** A failed build keeps the previous snapshots; it never stops the server or the reload that asked. */
	private static void build()
	{
		if (!FermataConfig.ENABLE_ATLAS)
		{
			return;
		}
		
		try
		{
			FermataAtlasCatalog.getInstance().build();
			if (FermataConfig.ENABLE_CRAFTING_PLANNER)
			{
				FermataCraftingCatalog.getInstance().build();
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "Fermata catalogues could not be built: " + e.getMessage(), e);
		}
	}
}
