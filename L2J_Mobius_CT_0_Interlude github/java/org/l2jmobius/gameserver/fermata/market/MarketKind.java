package org.l2jmobius.gameserver.fermata.market;

/**
 * The three browsable shop kinds. Wire values are the ordinals and are frozen.
 */
public enum MarketKind
{
	/** A player sells listed items; the price is what a visitor pays per unit. */
	SELL,
	/** A player buys listed items; the count is the owner's wanted amount, the price is paid per unit. */
	BUY,
	/** A player crafts listed recipes for a fee; a listing is a service and is never depleted. */
	CRAFT;
	
	private static final MarketKind[] VALUES = values();
	
	public static MarketKind of(int wire)
	{
		if ((wire < 0) || (wire >= VALUES.length))
		{
			throw new IllegalArgumentException("Invalid market kind");
		}
		
		return VALUES[wire];
	}
}
