package org.l2jmobius.gameserver.fermata.market;

import java.util.List;

/**
 * Immutable capture of one seller's open shop. A packaged sell shop is one indivisible bundle: its offers are the bundle's contents and {@code bundleTotal} is what a visitor pays for all of them. {@code town} is a {@link MarketTowns} id, or zero outside
 * every town map.
 */
public record MarketStore(int sellerId, String sellerName, String sellerKey, String title, MarketKind kind, boolean packaged, int x, int y, int z, int town, List<MarketOffer> offers, long bundleTotal)
{
	/** Hard per-shop row bound; a server whose shop slots exceed it cannot enable the browser. */
	public static final int MAX_OFFERS = 32;
	public static final int MAX_NAME = 16;
	public static final int MAX_TITLE = 29;
	
	public MarketStore
	{
		offers = List.copyOf(offers);
		if ((sellerId <= 0) || sellerName.isEmpty() || (sellerName.length() > MAX_NAME) || (title.length() > MAX_TITLE) || (kind == null) || offers.isEmpty() || (offers.size() > MAX_OFFERS) || (town < 0) || (town > 0xfffe) || (packaged && (kind != MarketKind.SELL)) || (bundleTotal < 0) || (!packaged && (bundleTotal != 0)))
		{
			throw new IllegalArgumentException("Invalid market store");
		}
		
		for (MarketOffer offer : offers)
		{
			if (offer.isCraft() != (kind == MarketKind.CRAFT))
			{
				throw new IllegalArgumentException("Offer does not match the shop kind");
			}
		}
	}
	
	public static MarketStore of(int sellerId, String sellerName, String title, MarketKind kind, boolean packaged, int x, int y, int z, List<MarketOffer> offers)
	{
		long total = 0;
		if (packaged)
		{
			for (MarketOffer offer : offers)
			{
				total = Math.addExact(total, Math.multiplyExact(offer.count(), offer.price()));
			}
		}
		
		// Shop titles reach the server by several paths and not all of them bound the length.
		final String shown = title == null ? "" : title.length() > MAX_TITLE ? title.substring(0, MAX_TITLE) : title;
		return new MarketStore(sellerId, sellerName, MarketItemInfo.normalize(sellerName), shown, kind, packaged, x, y, z, MarketTowns.at(x, y), offers, total);
	}
}
