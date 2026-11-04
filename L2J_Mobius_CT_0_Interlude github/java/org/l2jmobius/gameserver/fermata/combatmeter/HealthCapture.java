package org.l2jmobius.gameserver.fermata.combatmeter;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.LongSupplier;

/** Exact HP commit capture. Scope authorization and immutable identity resolution happen before
 * opening an attempt. The existing HP lock calls committed; no gameplay callback, metadata
 * lookup, formatting or I/O runs there. Attempts are thread-confined, bounded and reused.
 * With no recorder, hooks return before touching a ThreadLocal or allocating anything.
 */
public final class HealthCapture
{
	public static final int DAMAGE = 0, HEALING = 1, REGENERATION = 2, SELF_COST = 3, REDISTRIBUTION_LOSS = 4, DEATH_ADJUSTMENT = 5, OTHER_ADJUSTMENT = 6;
	
	/** Internal operation, resolved to Healing/RedistributionLoss at the actual HP commit. */
	static final int REDISTRIBUTION = 7;
	
	/** Measurement-v2 causal origins, identical to the wire/report values. */
	public static final int DIRECT = 0, PERIODIC = 1, REFLECTED = 2, TRANSFERRED = 3, LIFE_STEAL = 4, TRIGGERED = 5, LETHAL = 6, ENVIRONMENTAL = 7;
	private static final int MAX_DEPTH = 16;
	private static final AtomicInteger ACTIVE = new AtomicInteger();
	private static final ThreadLocal<Stack> CURRENT = new ThreadLocal<>();
	
	private HealthCapture()
	{
	}
	
	/** One active authorized scope owns one recorder. Closing it invalidates even a paused
	 * producer; it cannot capture into a replacement scope's queue. */
	public static final class Recorder implements AutoCloseable
	{
		private final CaptureQueue _queue;
		private final LongSupplier _elapsedMs;
		private final AtomicBoolean _closed = new AtomicBoolean();
		
		public Recorder(CaptureQueue queue, long epochNanos)
		{
			this(queue, () -> (System.nanoTime() - epochNanos) / 1_000_000L);
		}
		
		// A deterministic clock for package fixtures; never supplied by a client packet.
		Recorder(CaptureQueue queue, LongSupplier elapsedMs)
		{
			if (queue == null || elapsedMs == null || queue.isClosed())
			{
				throw new IllegalArgumentException("Invalid combat recorder");
			}
			_queue = queue;
			_elapsedMs = elapsedMs;
			ACTIVE.incrementAndGet();
		}
		
		/** Open immediately around one setter/additive operation after eligibility checks.
		 * A null return is a safe no-op in try-with-resources. expectedBefore and requested
		 * describe this leaf, after transfer/CP, never the pre-transfer parent's nominal amount.
		 * requested is NaN when the operation has no eligible additive/damage attempt.
		 * wasteEligible excludes nonmortal prevention and unsupported combat contexts.
		 */
		public Attempt attempt(Object status, long source, long target, int ability, long cause, int category, double expectedBefore, double requested, boolean wasteEligible, int known, int outcome)
		{
			return attempt(status, source, target, ability, cause, category, expectedBefore, requested, wasteEligible, known, outcome, DIRECT);
		}
		
		/** As above, with the leaf's causal origin. The committed category decides the final
		 * value: a reversed or unscored adjustment is always Direct. */
		public Attempt attempt(Object status, long source, long target, int ability, long cause, int category, double expectedBefore, double requested, boolean wasteEligible, int known, int outcome, int origin)
		{
			if (_closed.get() || _queue.isClosed())
			{
				refuseNested();
				return null;
			}
			if (status == null || source < 0 || target <= 0 || ability < 0 || cause < 0 || cause > _queue.reservedCount() || category < DAMAGE || category > REDISTRIBUTION || HealthUnits.health(expectedBefore) == HealthUnits.INVALID || (!Double.isNaN(requested) && (!Double.isFinite(requested) || requested < 0)) || (known & ~63) != 0 || (outcome & ~known) != 0 || ((outcome & 1) != 0 && (outcome & (4 | 32)) != 0) || ((outcome & 2) != 0 && (outcome & 4) != 0) || origin < DIRECT || origin > ENVIRONMENTAL || (origin == ENVIRONMENTAL && (source != 0 || category != DAMAGE)))
			{
				_queue.close(CaptureQueue.Stop.INVALID_RESERVATION);
				refuseNested();
				return null;
			}
			Stack stack = CURRENT.get();
			if (stack == null)
			{
				stack = new Stack();
				CURRENT.set(stack);
			}
			if (stack._depth == MAX_DEPTH)
			{
				_queue.close(CaptureQueue.Stop.FULL);
				refuseNested();
				return null;
			}
			final Attempt attempt = stack._attempts[stack._depth++];
			attempt._recorder = this;
			attempt._status = status;
			attempt._source = source;
			attempt._target = target;
			attempt._ability = ability;
			attempt._cause = cause;
			attempt._category = category;
			attempt._expectedBefore = expectedBefore;
			attempt._requested = requested;
			attempt._wasteEligible = wasteEligible;
			attempt._known = known;
			attempt._outcome = outcome;
			attempt._origin = origin;
			attempt._consumed = false;
			return attempt;
		}
		
		@Override
		public void close()
		{
			if (_closed.compareAndSet(false, true))
			{
				_queue.close(CaptureQueue.Stop.UNSUBSCRIBED);
				ACTIVE.decrementAndGet();
			}
		}
	}
	
	private static final class Stack
	{
		final Attempt[] _attempts = new Attempt[MAX_DEPTH];
		int _depth;
		
		Stack()
		{
			for (int i = 0; i < _attempts.length; i++)
			{
				_attempts[i] = new Attempt(this);
			}
		}
	}
	
	/** A reusable lexical operation guard. Never retain beyond its try-with-resources block. */
	public static final class Attempt implements AutoCloseable
	{
		private final Stack _stack;
		private Recorder _recorder;
		private Object _status;
		private long _source, _target, _cause;
		private int _ability, _category, _known, _outcome, _origin;
		private double _expectedBefore, _requested;
		private boolean _wasteEligible, _consumed;
		
		private Attempt(Stack stack)
		{
			_stack = stack;
		}
		
		@Override
		public void close()
		{
			if (_recorder == null)
			{
				return;
			}
			// Invalid use loses telemetry visibly, never changes the gameplay result or throws
			// while unwinding a gameplay exception. Normal lexical close takes one iteration.
			if (_stack._depth == 0 || _stack._attempts[_stack._depth - 1] != this)
			{
				_recorder._queue.close(CaptureQueue.Stop.INVALID_RESERVATION);
			}
			while (_stack._depth > 0)
			{
				final Attempt removed = _stack._attempts[--_stack._depth];
				if (removed != this && removed._recorder != null)
				{
					removed._recorder._queue.close(CaptureQueue.Stop.INVALID_RESERVATION);
				}
				removed._recorder = null;
				removed._status = null;
				if (removed == this)
				{
					break;
				}
			}
		}
		
		private void commit(double before, double after)
		{
			_consumed = true;
			if (_recorder._closed.get() || _recorder._queue.isClosed())
			{
				return;
			}
			final long first = HealthUnits.health(before), last = HealthUnits.health(after);
			if (first == HealthUnits.INVALID || last == HealthUnits.INVALID)
			{
				_recorder._queue.close(CaptureQueue.Stop.INVALID_RESERVATION);
				return;
			}
			final boolean gain = after > before || (after == before && (_category == HEALING || _category == REDISTRIBUTION));
			final boolean reversed = (_category == DAMAGE && gain) || (_category == HEALING && !gain);
			final int actualCategory = _category == REDISTRIBUTION ? (gain ? HEALING : REDISTRIBUTION_LOSS) : (reversed ? OTHER_ADJUSTMENT : _category);
			final long applied = Math.abs(last - first);
			final boolean concurrent = _expectedBefore != before;
			long request = HealthUnits.INVALID, waste = HealthUnits.INVALID;
			if (!reversed && !Double.isNaN(_requested))
			{
				if (_category == DAMAGE)
				{
					request = HealthUnits.damageRequest(_expectedBefore, _requested);
				}
				else if (_category == HEALING)
				{
					request = HealthUnits.healingRequest(_expectedBefore, _requested);
				}
				if (_category <= HEALING && request == HealthUnits.INVALID)
				{
					_recorder._queue.close(CaptureQueue.Stop.INVALID_RESERVATION);
					return;
				}
				if (_wasteEligible)
				{
					waste = HealthUnits.waste(request, applied, _expectedBefore, before);
				}
			}
			// Scored leaves keep their origin only where measurement v2 permits it.
			final int actualOrigin = switch (_origin)
			{
				case PERIODIC, TRIGGERED -> actualCategory == DAMAGE || actualCategory == HEALING ? _origin : DIRECT;
				case REFLECTED, TRANSFERRED, LETHAL, ENVIRONMENTAL -> actualCategory == DAMAGE ? _origin : DIRECT;
				case LIFE_STEAL -> actualCategory == HEALING ? _origin : DIRECT;
				default -> DIRECT;
			}
			;
			final int flags = (gain ? 1 : 0) | (actualCategory == HEALING && after > before ? 2 : 0) | (concurrent ? 4 : 0) | (request != HealthUnits.INVALID ? 8 : 0) | (waste != HealthUnits.INVALID ? 16 : 0) | (_cause != 0 ? 32 : 0);
			final long kind = 3L | ((long) actualCategory << 8) | ((long) flags << 16) | ((long) _known << 24) | ((long) _outcome << 32) | ((long) actualOrigin << 40);
			_recorder._queue.offer(_recorder._elapsedMs.getAsLong(), kind, _source, _target, (_cause << 32) | Integer.toUnsignedLong(_ability), applied, last, request == HealthUnits.INVALID ? 0 : request, waste == HealthUnits.INVALID ? 0 : waste, 0);
		}
	}
	
	/** Called exactly once after the real HP write, inside its pre-existing monitor. */
	public static void committed(Object status, double before, double after)
	{
		final Attempt attempt = current(status);
		if (attempt != null)
		{
			attempt.commit(before, after);
		}
	}
	
	/** Eligible additive full-overheal path performs no setter; retain that zero-effective
	 * attempt explicitly. The caller still owns the original eligibility decision. */
	public static void unchanged(Object status, double hp)
	{
		final Attempt attempt = current(status);
		if (attempt != null && attempt._category == HEALING)
		{
			attempt.commit(hp, hp);
		}
	}
	
	/** @return whether an explicit unconsumed attempt already owns the next write of this status. */
	static boolean open(Object status)
	{
		return current(status) != null;
	}
	
	private static Attempt current(Object status)
	{
		if (ACTIVE.get() == 0)
		{
			return null;
		}
		final Stack stack = CURRENT.get();
		if (stack == null || stack._depth == 0)
		{
			return null;
		}
		final Attempt attempt = stack._attempts[stack._depth - 1];
		// Never search a parent: an unrelated nested callback cannot inherit its attribution.
		return !attempt._consumed && attempt._status == status ? attempt : null;
	}
	
	private static void refuseNested()
	{
		if (ACTIVE.get() == 0)
		{
			return;
		}
		final Stack stack = CURRENT.get();
		if (stack == null)
		{
			return;
		}
		// A refused child must not expose an unconsumed parent to the child's setter. Retain
		// the valid prefix and declare loss, including when two different scopes are nested.
		for (int i = 0; i < stack._depth; i++)
		{
			stack._attempts[i]._recorder._queue.close(CaptureQueue.Stop.INVALID_RESERVATION);
		}
	}
}
