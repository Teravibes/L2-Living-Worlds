package org.l2jmobius.gameserver.fermata.market;

/**
 * The answer to revalidating one selected offer. It reports what the shop publishes now and reserves nothing: the ordinary shop interaction stays the only transaction authority.
 */
public record MarketQuote(int outcome, int reason, MarketPage.Row row)
{
	public static final int UNCHANGED = 0;
	public static final int CHANGED = 1;
	public static final int UNAVAILABLE = 2;
	public static final int THROTTLED = 3;
	public static final int DISABLED = 4;
	public static final int RESTRICTED_LOCATION = 5;
	public static final int FAILED = 6;
	/** Why an offer is unavailable: the shop is not open in that kind, or it no longer lists the offer. */
	public static final int NONE = 0;
	public static final int SHOP_CLOSED = 1;
	public static final int OFFER_GONE = 2;
	
	/**
	 * What the player was shown, as the client echoes it back.
	 */
	public record Request(MarketKind kind, int sellerId, int key, int enchant, int revision, long price, long count, int x, int y, int z)
	{
		/** The key of a packaged shop's bundle; no real offer key is zero. */
		public static final int BUNDLE = 0;
		
		public Request
		{
			if ((kind == null) || (sellerId <= 0) || (key < 0) || (enchant < 0) || (enchant > MarketOffer.MAX_ENCHANT) || (revision == 0) || (price < 0) || (count <= 0) || ((key == BUNDLE) && ((kind != MarketKind.SELL) || (enchant != 0))))
			{
				throw new IllegalArgumentException("Invalid market revalidation");
			}
		}
	}
	
	public MarketQuote
	{
		final boolean present = (outcome == UNCHANGED) || (outcome == CHANGED);
		if ((outcome < UNCHANGED) || (outcome > FAILED) || (present != (row != null)) || ((outcome == UNAVAILABLE) != (reason != NONE)) || (reason < NONE) || (reason > OFFER_GONE))
		{
			throw new IllegalArgumentException("Invalid market quote");
		}
	}
	
	public static MarketQuote refusal(int outcome)
	{
		return new MarketQuote(outcome, NONE, null);
	}
	
	public static MarketQuote unavailable(int reason)
	{
		return new MarketQuote(UNAVAILABLE, reason, null);
	}
}
