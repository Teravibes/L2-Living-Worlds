package org.l2jmobius.gameserver.fermata.combatmeter;

import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicLongFieldUpdater;

/** Process-unique lazy incarnations across scope epochs. No map retains world actors and no
 * object identity is allocated without an admitted metadata request. Snapshot revision two
 * namespaces these counters with one random server-run UUID, including across reconnects. */
public final class CombatIdentity
{
	private static final AtomicLong NEXT = new AtomicLong();
	
	private static final class Run
	{
		static final byte[] ID = create();
		
		private static byte[] create()
		{
			final var id = java.util.UUID.randomUUID();
			return java.nio.ByteBuffer.allocate(16).putLong(id.getMostSignificantBits()).putLong(id.getLeastSignificantBits()).array();
		}
	}
	
	static byte[] incarnation()
	{
		return Run.ID.clone();
	}
	
	private CombatIdentity()
	{
	}
	
	public static <T> long get(T actor, AtomicLongFieldUpdater<T> field)
	{
		final long existing = field.get(actor);
		if (existing != 0)
		{
			return existing;
		}
		long previous, candidate;
		do
		{
			previous = NEXT.get();
			if (previous == Long.MAX_VALUE)
			{
				return 0;
			}
			candidate = previous + 1;
		}
		while (!NEXT.compareAndSet(previous, candidate));
		return field.compareAndSet(actor, 0, candidate) ? candidate : field.get(actor);
	}
}
