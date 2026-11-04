package org.l2jmobius.gameserver.fermata.coordination;

import java.util.concurrent.atomic.AtomicLong;

/**
 * Connection-owned recipient binding, cancellation epoch and mutation budget.
 */
public final class CoordinationView
{
	private static final AtomicLong EPOCHS = new AtomicLong();
	
	private CoordinationScope _scope;
	private long _epoch;
	private long _hiddenLocationsThrough;
	private long _lastSnapshot;
	private long _budgetTime = System.nanoTime();
	private double _tokens = 10;
	
	public synchronized long bind(CoordinationScope value)
	{
		if ((_scope != value) || (_epoch == 0))
		{
			_scope = value;
			_epoch = EPOCHS.incrementAndGet();
			_hiddenLocationsThrough = 0;
		}
		
		return _epoch;
	}
	
	public synchronized boolean matches(CoordinationScope value, long expected)
	{
		return (_scope == value) && (_epoch == expected) && (_epoch != 0);
	}
	
	public synchronized long hiddenLocationsThrough()
	{
		return _hiddenLocationsThrough;
	}
	
	public synchronized void sceneChanged(CoordinationScope value)
	{
		bind(value);
		_epoch = EPOCHS.incrementAndGet();
		_hiddenLocationsThrough = value.state().revision();
	}
	
	public synchronized void reset()
	{
		_scope = null;
		_epoch = 0;
		_hiddenLocationsThrough = 0;
	}
	
	/**
	 * One snapshot request per second, and ten edits refilled at five per second.
	 * @param snapshot whether this is a snapshot request
	 * @param now the current monotonic time in nanoseconds
	 * @return {@code true} if the request may run
	 */
	public synchronized boolean allow(boolean snapshot, long now)
	{
		if (snapshot)
		{
			if ((_lastSnapshot != 0) && ((now - _lastSnapshot) < 1_000_000_000L))
			{
				return false;
			}
			
			_lastSnapshot = now;
			return true;
		}
		
		_tokens = Math.min(10, _tokens + ((Math.max(0, now - _budgetTime) / 1_000_000_000.0) * 5));
		_budgetTime = now;
		if (_tokens < 1)
		{
			return false;
		}
		
		_tokens--;
		return true;
	}
}
