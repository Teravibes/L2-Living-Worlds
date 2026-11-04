package org.l2jmobius.gameserver.fermata.partyloot;

/**
 * Four request tokens per second, burst eight. Monotonic and connection-local.
 */
public final class RateBudget
{
	private static final long INTERVAL = 250_000_000L;
	
	private long _credit = 8 * INTERVAL;
	private long _last = System.nanoTime();
	
	public synchronized boolean admit(long now)
	{
		final long elapsed = Math.max(0, now - _last);
		_last = now;
		_credit = Math.min(8 * INTERVAL, _credit + Math.min(elapsed, 8 * INTERVAL));
		if (_credit < INTERVAL)
		{
			return false;
		}
		
		_credit -= INTERVAL;
		return true;
	}
}
