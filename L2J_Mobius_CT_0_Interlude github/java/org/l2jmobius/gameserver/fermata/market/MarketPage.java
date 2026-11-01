package org.l2jmobius.gameserver.fermata.market;

import java.util.List;

/**
 * One immutable page of at most {@link MarketQuery#PAGE} rows, or a refusal with no rows. {@code offset} counts the rows that rank before this page now. {@code before} and {@code through} are order-independent hashes of the rows before the page and of
 * the rows up to its end; a continuation echoes one of them. {@code changed} reports that the rows on the far side of the request's anchor are no longer the ones the client was shown.
 */
public record MarketPage(int status, int total, int offset, long before, long through, boolean changed, List<Row> rows)
{
	public static final int READY = 0;
	public static final int EMPTY = 1;
	public static final int DISABLED = 2;
	public static final int RESTRICTED_LOCATION = 3;
	public static final int THROTTLED = 4;
	public static final int RESULTS_CHANGED = 5;
	public static final int NOT_READY = 6;
	public static final int FAILED = 7;
	
	/**
	 * A result row. A null offer is the shop's whole bundle.
	 */
	public record Row(MarketStore store, int revision, MarketOffer offer)
	{
		public boolean bundle()
		{
			return offer == null;
		}
	}
	
	public MarketPage
	{
		rows = List.copyOf(rows);
		if ((status < READY) || (status > FAILED) || (total < 0) || (offset < 0) || (rows.size() > MarketQuery.PAGE) || ((status != READY) && (!rows.isEmpty() || (total != 0) || changed)))
		{
			throw new IllegalArgumentException("Invalid market page");
		}
	}
	
	public static MarketPage refusal(int status)
	{
		return new MarketPage(status, 0, 0, 0, 0, false, List.of());
	}
}
