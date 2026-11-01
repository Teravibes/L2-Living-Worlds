package org.l2jmobius.gameserver.fermata.combatmeter;

import java.util.concurrent.atomic.AtomicLong;

/** Conservative shared scope/snapshot admission budget, independent of recipient send credits.
 * Refusal closes telemetry coverage; it never changes a gameplay operation. */
final class ScopeBudget
{
	static final long MAX_BYTES = 64L * 1024 * 1024, BASE_BYTES = 768 * 1024, METADATA_BYTES = 1024;
	private static final AtomicLong USED = new AtomicLong();
	
	static boolean claim(long bytes)
	{
		for (int attempt = 0; attempt < 16; attempt++)
		{
			long used = USED.get();
			if (bytes < 0 || used > MAX_BYTES - bytes)
			{
				return false;
			}
			if (USED.compareAndSet(used, used + bytes))
			{
				return true;
			}
		}
		return false;
	}
	
	static void release(long bytes)
	{
		if (USED.addAndGet(-bytes) < 0)
		{
			throw new IllegalStateException("Combat memory accounting underflow");
		}
	}
	
	static long used()
	{
		return USED.get();
	}
}
