package org.l2jmobius.gameserver.fermata.market;

/**
 * One validated page request. A query that exists has already passed every bound. {@code text} and {@code seller} are in search form. A filter that does not apply to the kind must hold its neutral value; it is refused otherwise rather than silently ignored.
 */
public record MarketQuery(MarketKind kind, int match, int matchId, String text, int town, String seller, int category, int grade, int enchantMin, int enchantMax, long priceMin, long priceMax, long minCount, int minSuccess, int sort, boolean descending, Anchor anchor)
{
	/** Match modes. A numeric search is always an item id; a recipe id is its own explicit mode. */
	public static final int ANY = 0;
	public static final int NAME = 1;
	public static final int ITEM = 2;
	public static final int RECIPE = 3;
	public static final int SORT_PRICE = 0;
	public static final int SORT_NAME = 1;
	public static final int SORT_COUNT = 2;
	public static final int SORT_SELLER = 3;
	public static final int SORT_TOWN = 4;
	public static final int SORT_ENCHANT = 5;
	public static final int SORT_SUCCESS = 6;
	public static final int SORT_VARIANT = 7;
	public static final int PAGE = 25;
	public static final int MAX_TEXT = 32;
	
	/**
	 * Where a continuation resumes: the row at the edge of the page the player is looking at, exactly as the server sent it. A forward request returns the rows that now rank after it, a backward request the rows that now rank before it, so a continuation
	 * needs no server state and never skips or repeats a row that kept its place. {@code seenCount} and {@code seenHash} are the reply's own count and hash of the rows on the far side of the anchor; the server reports when they no longer match.
	 */
	public record Anchor(boolean backward, boolean bundle, String sellerKey, int town, int itemId, long count, int enchant, int successRate, long price, int sellerId, int key, int seenCount, long seenHash)
	{
		public Anchor
		{
			if ((sellerKey == null) || (sellerKey.length() > MarketStore.MAX_NAME) || !sellerKey.equals(MarketItemInfo.normalize(sellerKey)) || (town < 0) || (town > 0xfffe) || (bundle != (itemId == 0)) || (bundle != (key == 0)) || (itemId < 0) || (key < 0) || (count <= 0) || (enchant < 0) || (enchant > MarketOffer.MAX_ENCHANT) || (successRate < 0) || (successRate > 100) || (price < 0) || (sellerId <= 0) || (seenCount < 0))
			{
				throw new IllegalArgumentException("Invalid market anchor");
			}
		}
	}
	
	public MarketQuery
	{
		if ((kind == null) || (text == null) || (seller == null))
		{
			throw new IllegalArgumentException("Invalid market query");
		}
		
		final boolean craft = kind == MarketKind.CRAFT;
		if ((match < ANY) || (match > RECIPE) || ((match == RECIPE) && !craft) || (((match == ITEM) || (match == RECIPE)) != (matchId > 0)) || (matchId < 0) || ((match == NAME) != !text.isEmpty()) || (text.length() > MAX_TEXT) || !text.equals(MarketItemInfo.normalize(text)))
		{
			throw new IllegalArgumentException("Invalid market match");
		}
		
		if (((town != MarketTowns.NONE) && (town != MarketTowns.OUTSIDE) && !MarketTowns.known(town)) || (seller.length() > MarketStore.MAX_NAME) || !seller.equals(MarketItemInfo.normalize(seller)) || (category < 0) || (category > MarketItemInfo.OTHER) || (grade < 0) || (grade > MarketItemInfo.S))
		{
			throw new IllegalArgumentException("Invalid market filter");
		}
		
		if ((enchantMin < 0) || (enchantMax > MarketOffer.MAX_ENCHANT) || (enchantMin > enchantMax) || (craft && ((enchantMin != 0) || (enchantMax != MarketOffer.MAX_ENCHANT))) || (priceMin < 0) || (priceMax < priceMin) || (minCount < 0) || (craft && (minCount != 0)) || (minSuccess < 0) || (minSuccess > 100) || (!craft && (minSuccess != 0)))
		{
			throw new IllegalArgumentException("Invalid market range");
		}
		
		if ((sort < SORT_PRICE) || (sort > SORT_VARIANT) || ((sort == SORT_SUCCESS) && !craft) || (((sort == SORT_ENCHANT) || (sort == SORT_VARIANT) || (sort == SORT_COUNT)) && craft) || ((anchor != null) && anchor.bundle() && (kind != MarketKind.SELL)))
		{
			throw new IllegalArgumentException("Invalid market page");
		}
	}
}
