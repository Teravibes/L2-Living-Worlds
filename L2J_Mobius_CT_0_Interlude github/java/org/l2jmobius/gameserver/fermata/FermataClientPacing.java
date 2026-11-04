package org.l2jmobius.gameserver.fermata;

import org.l2jmobius.gameserver.fermata.market.MarketPacing;

/**
 * Per-connection cadence of the Fermata read-only queries. A client that never sends one of them pays a few zeroed fields; the Shop Browser buckets exist only after its first request.
 */
public final class FermataClientPacing
{
	private static final long ATLAS_PAGE_NANOS = 100_000_000L;
	private static final long CRAFTING_CATALOG_NANOS = 100_000_000L;
	private static final long CRAFTING_STATUS_NANOS = 1_000_000_000L;
	
	private long _lastAtlasPageNanos;
	private long _lastCraftingCatalogNanos;
	private long _lastCraftingStatusNanos;
	private MarketPacing _marketSearches;
	private MarketPacing _marketRevalidations;
	
	/**
	 * @return {@code true} if an Atlas catalogue page may be answered now, one per 100 ms.
	 */
	public synchronized boolean allowAtlasPage()
	{
		final long now = System.nanoTime();
		if ((_lastAtlasPageNanos != 0) && ((now - _lastAtlasPageNanos) < ATLAS_PAGE_NANOS))
		{
			return false;
		}
		
		_lastAtlasPageNanos = now;
		return true;
	}
	
	/**
	 * @return {@code true} if a crafting catalogue page may be answered now, one per 100 ms.
	 */
	public synchronized boolean allowCraftingCatalog()
	{
		final long now = System.nanoTime();
		if ((_lastCraftingCatalogNanos != 0) && ((now - _lastCraftingCatalogNanos) < CRAFTING_CATALOG_NANOS))
		{
			return false;
		}
		
		_lastCraftingCatalogNanos = now;
		return true;
	}
	
	/**
	 * @return {@code true} if a crafting status may be answered now, one per second.
	 */
	public synchronized boolean allowCraftingStatus()
	{
		final long now = System.nanoTime();
		if ((_lastCraftingStatusNanos != 0) && ((now - _lastCraftingStatusNanos) < CRAFTING_STATUS_NANOS))
		{
			return false;
		}
		
		_lastCraftingStatusNanos = now;
		return true;
	}
	
	public synchronized MarketPacing marketSearches()
	{
		if (_marketSearches == null)
		{
			_marketSearches = MarketPacing.search();
		}
		
		return _marketSearches;
	}
	
	public synchronized MarketPacing marketRevalidations()
	{
		if (_marketRevalidations == null)
		{
			_marketRevalidations = MarketPacing.revalidation();
		}
		
		return _marketRevalidations;
	}
	
	/**
	 * The Shop Browser buckets start full again for the next character on this connection.
	 */
	public synchronized void resetMarket()
	{
		_marketSearches = null;
		_marketRevalidations = null;
	}
}
