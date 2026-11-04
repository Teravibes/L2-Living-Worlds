package org.l2jmobius.gameserver.fermata.market;

/**
 * A token bucket: {@code burst} requests at once, then one per {@code refillNanos}. One instance paces a connection's searches, another its revalidations, and one more the whole server.
 */
public final class MarketPacing
{
	/** A person paging quickly is never throttled; a script is. */
	public static final int SEARCH_BURST = 4;
	public static final long SEARCH_REFILL_NANOS = 500_000_000L;
	/** Guide me is one deliberate click. */
	public static final int REVALIDATE_BURST = 2;
	public static final long REVALIDATE_REFILL_NANOS = 1_000_000_000L;
	/** Searches per second across the whole server. */
	public static final int SERVER_BURST = 100;
	public static final long SERVER_REFILL_NANOS = 10_000_000L;
	
	private final int _burst;
	private final long _refillNanos;
	private long _time;
	private double _tokens;
	
	public MarketPacing(int burst, long refillNanos)
	{
		_burst = burst;
		_refillNanos = refillNanos;
		_tokens = burst;
		_time = System.nanoTime();
	}
	
	public static MarketPacing search()
	{
		return new MarketPacing(SEARCH_BURST, SEARCH_REFILL_NANOS);
	}
	
	public static MarketPacing revalidation()
	{
		return new MarketPacing(REVALIDATE_BURST, REVALIDATE_REFILL_NANOS);
	}
	
	/**
	 * Spends one token when available.
	 * @param now {@link System#nanoTime()}
	 * @return {@code true} if the request may run
	 */
	public synchronized boolean allow(long now)
	{
		_tokens = Math.min(_burst, _tokens + (Math.max(0, now - _time) / (double) _refillNanos));
		_time = now;
		if (_tokens < 1)
		{
			return false;
		}
		
		_tokens--;
		return true;
	}
}
