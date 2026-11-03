package org.l2jmobius.gameserver.fermata.raidstatus;

/**
 * Monotonic token bucket retaining fractional credits under frequent requests.
 */
public final class RaidBudget
{
	private static final long UNIT = 1_000_000_000L;
	
	private final long _rate;
	private final long _burst;
	private long _credit;
	private long _last = System.nanoTime();
	
	public RaidBudget(long rate, long burst)
	{
		_rate = rate;
		_burst = burst * UNIT;
		_credit = _burst;
	}
	
	public synchronized boolean take(long amount, long now)
	{
		final long elapsed = Math.max(0, Math.min(now - _last, 60 * UNIT));
		_last = now;
		_credit = Math.min(_burst, _credit + (elapsed * _rate));
		if ((amount < 0) || (amount > (_burst / UNIT)) || ((amount * UNIT) > _credit))
		{
			return false;
		}
		
		_credit -= amount * UNIT;
		return true;
	}
}
