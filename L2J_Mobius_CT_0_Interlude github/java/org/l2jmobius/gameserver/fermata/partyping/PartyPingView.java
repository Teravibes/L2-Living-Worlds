package org.l2jmobius.gameserver.fermata.partyping;

/**
 * Connection-owned token bucket: a burst of four pings, refilled at one token per 750 ms.
 */
public final class PartyPingView
{
	public static final int BURST = 4;
	public static final long REFILL_NANOS = 750_000_000L;
	
	private long _budgetTime = System.nanoTime();
	private double _tokens = BURST;
	
	/**
	 * Spends one token when available. Extra pings are dropped quietly by the caller.
	 * @param now the current monotonic time in nanoseconds
	 * @return {@code true} if the ping may continue
	 */
	public synchronized boolean allow(long now)
	{
		_tokens = Math.min(BURST, _tokens + (Math.max(0, now - _budgetTime) / (double) REFILL_NANOS));
		_budgetTime = now;
		if (_tokens < 1)
		{
			return false;
		}
		
		_tokens--;
		return true;
	}
	
	public synchronized void reset()
	{
		_tokens = BURST;
		_budgetTime = System.nanoTime();
	}
}
