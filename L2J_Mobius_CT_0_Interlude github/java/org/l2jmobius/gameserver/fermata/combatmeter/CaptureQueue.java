package org.l2jmobius.gameserver.fermata.combatmeter;

import java.lang.invoke.MethodHandles;
import java.lang.invoke.VarHandle;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLongArray;

/**
 * Bounded primitive multi-producer/single-consumer capture queue for one immutable scope epoch.
 * Not a wire format. Gameplay callers use offer inside the already-existing commit lock; the
 * scope worker drains elsewhere. No allocation, callback, formatting or I/O occurs per offer.
 *
 * Reservation atomically assigns BOTH sequence and nondecreasing time. The same cursor contains
 * the close bit, so a reservation either precedes close or fails; it cannot race past it. Slot
 * publication is separate: the consumer never skips a reserved-but-unpublished head, including
 * to emit a later watermark. Watermarks must themselves be ordinary ordered queue entries.
 *
 * A failed offer closes this epoch. The owner must expose a coverage boundary to all observers,
 * not silently retry into this queue. A replacement is a different object and epoch. Never
 * reset/reuse this instance: a paused old producer may still hold a reservation. A scope worker
 * may retire a stalled epoch without waiting for that producer, retaining only its known prefix.
 */
public final class CaptureQueue
{
	public static final int DEFAULT_CAPACITY = 512;
	public static final int FIELDS = 10;
	public static final long MAX_SEQUENCE = 0xffff_ffffL;
	
	// Force an explicit scope boundary long before the 31-bit packed timestamp could wrap.
	public static final long MAX_ELAPSED_MS = 24 * 60 * 60 * 1000L;
	private static final int MAX_ATTEMPTS = 16;
	private static final long CLOSED = Long.MIN_VALUE;
	private static final VarHandle CURSOR;
	
	static
	{
		try
		{
			CURSOR = MethodHandles.lookup().findVarHandle(CaptureQueue.class, "_cursor", long.class);
		}
		catch (ReflectiveOperationException e)
		{
			throw new ExceptionInInitializerError(e);
		}
	}
	
	public enum Stop
	{
		NONE, UNSUBSCRIBED, SCOPE_CHANGE, FULL, CONTENTION, TIME_LIMIT, SEQUENCE_LIMIT, INVALID_RESERVATION, PRODUCER_STALLED, UNSUPPORTED_CONTEXT
	}
	
	private static final Stop[] STOPS = Stop.values();
	private final int _capacity;
	private final int _mask;
	private final long[] _values;
	private final AtomicLongArray _ready;
	private final AtomicInteger _stop = new AtomicInteger();
	@SuppressWarnings("unused")
	// Read and changed through CURSOR's explicit atomic access modes.
	private volatile long _cursor;
	private long _read; // One consumer only.
	public CaptureQueue()
	{
		this(DEFAULT_CAPACITY);
	}
	
	public CaptureQueue(int capacity)
	{
		if (capacity < 2 || capacity > 65536 || Integer.bitCount(capacity) != 1)
		{
			throw new IllegalArgumentException("Capture capacity must be a bounded power of two");
		}
		_capacity = capacity;
		_mask = capacity - 1;
		_values = new long[capacity * FIELDS];
		_ready = new AtomicLongArray(capacity);
		for (int i = 0; i < capacity; i++)
		{
			_ready.set(i, i);
		}
	}
	
	/** Captures one primitive observation. Zero is refusal; otherwise returns its ordered token. */
	public long offer(long elapsedMs, long kind, long a, long b, long c, long d, long e, long f, long g, long h)
	{
		final long token = reserve(elapsedMs);
		if (token == 0)
		{
			return 0;
		}
		return publish(token, kind, a, b, c, d, e, f, g, h) ? token : 0;
	}
	
	// Split only for capture-package code/tests proving a producer pause between reservation and
	// publication. A successful token belongs to exactly one producer and this queue instance.
	long reserve(long elapsedMs)
	{
		if (elapsedMs < 0 || elapsedMs > MAX_ELAPSED_MS)
		{
			close(Stop.TIME_LIMIT);
			return 0;
		}
		for (int attempt = 0; attempt < MAX_ATTEMPTS; attempt++)
		{
			final long previous = (long) CURSOR.getVolatile(this);
			if (previous < 0)
			{
				return 0;
			}
			final long position = sequence(previous);
			if (position == MAX_SEQUENCE)
			{
				close(Stop.SEQUENCE_LIMIT);
				return 0;
			}
			final long available = _ready.get((int) (position & _mask));
			if (available < position)
			{
				// Re-read cursor before diagnosing fullness: another producer may have advanced
				// it while we sampled the slot. Refusal remains a visible boundary if still full.
				if ((long) CURSOR.getVolatile(this) != previous)
				{
					continue;
				}
				close(Stop.FULL);
				return 0;
			}
			if (available != position)
			{
				continue;
			}
			final long time = Math.max(elapsedMs, timestamp(previous));
			final long next = (time << 32) | (position + 1);
			if (CURSOR.compareAndSet(this, previous, next))
			{
				return next;
			}
		}
		close(Stop.CONTENTION);
		return 0;
	}
	
	boolean publish(long token, long kind, long a, long b, long c, long d, long e, long f, long g, long h)
	{
		final long position = sequence(token) - 1;
		final int slot = (int) (position & _mask);
		if (token <= 0 || sequence(token) > sequence((long) CURSOR.getVolatile(this)) || _ready.get(slot) != position)
		{
			close(Stop.INVALID_RESERVATION);
			return false;
		}
		final int offset = slot * FIELDS;
		_values[offset] = token;
		_values[offset + 1] = kind;
		_values[offset + 2] = a;
		_values[offset + 3] = b;
		_values[offset + 4] = c;
		_values[offset + 5] = d;
		_values[offset + 6] = e;
		_values[offset + 7] = f;
		_values[offset + 8] = g;
		_values[offset + 9] = h;
		_ready.set(slot, position + 1); // Publishes all primitive fields to the consumer.
		return true;
	}
	
	/** Drains a contiguous ready prefix only. Does not wait for a paused producer or allocate. */
	public int drain(long[] output, int maximumRecords)
	{
		if (maximumRecords < 0 || maximumRecords > output.length / FIELDS)
		{
			throw new IllegalArgumentException("Capture output capacity exceeded");
		}
		int count = 0;
		while (count < maximumRecords)
		{
			final int slot = (int) (_read & _mask);
			if (_ready.get(slot) != _read + 1)
			{
				break;
			}
			System.arraycopy(_values, slot * FIELDS, output, count * FIELDS, FIELDS);
			_ready.set(slot, _read + _capacity); // Consumer releases this slot for a future reservation.
			_read++;
			count++;
		}
		return count;
	}
	
	/** First reason wins. Atomic OR closes without an unbounded user-space CAS retry loop. */
	public void close(Stop reason)
	{
		if (reason == Stop.NONE)
		{
			throw new IllegalArgumentException("Missing capture stop reason");
		}
		_stop.compareAndSet(Stop.NONE.ordinal(), reason.ordinal());
		CURSOR.getAndBitwiseOr(this, CLOSED);
	}
	
	public boolean isClosed()
	{
		return (long) CURSOR.getVolatile(this) < 0;
	}
	
	public Stop stopReason()
	{
		return STOPS[_stop.get()];
	}
	
	/** Total reservations, including a paused/unpublished tail; never use as a ready count. */
	public long reservedCount()
	{
		return sequence((long) CURSOR.getVolatile(this));
	}
	
	/** Consumer-only count; together with reservedCount distinguishes empty from pending. */
	public long drainedCount()
	{
		return _read;
	}
	
	public static long sequence(long token)
	{
		return token & MAX_SEQUENCE;
	}
	
	public static long timestamp(long token)
	{
		return (token >>> 32) & 0x7fff_ffffL;
	}
}
