package org.l2jmobius.gameserver.fermata.companion.abilities;

import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.fermata.companion.hooks.CombatHooks.Handle;

/**
 * The lifetime of an ability's timed behaviour (a guard that breaks when owner and companion separate, a listener that lives while its effect
 * does): a check every {@code periodMs} until the time is up or the check fails, then one end that removes the listeners and the hook interests.
 * A watch is tied to its companion ({@link CompanionPresence#untilGone}), so it also ends the moment the companion leaves the world (dismissed,
 * stored, withdrawn, decayed, its owner logged out). A watch never leaks a listener or an interest: whatever ends it, every handle is removed once.
 */
final class CompanionTimed
{
	/** How often a watch checks its condition. */
	static final long CHECK_MS = 500;

	private CompanionTimed()
	{
	}

	/**
	 * @param companion : The companion whose ability this is (the watch ends when it leaves).
	 * @param durationMs : The longest the behaviour lasts.
	 * @param holds : Checked every {@link #CHECK_MS}; false ends the behaviour early.
	 * @param end : Runs once when it ends (after the handles are removed), may be null.
	 * @param handles : The listeners and interests to remove at the end.
	 * @return The watch (tests end it through {@link Watch#run()}).
	 */
	static Watch watch(Creature companion, long durationMs, BooleanSupplier holds, Runnable end, Handle... handles)
	{
		final Watch watch = new Watch(companion, System.currentTimeMillis() + durationMs, holds, end, handles);
		watch.start();
		return watch;
	}

	/** One timed behaviour; {@link #run()} ends it (idempotent). */
	static final class Watch implements Runnable
	{
		private final Creature _companion;
		private final long _until;
		private final BooleanSupplier _holds;
		private final Runnable _end;
		private final Handle[] _handles;
		private final AtomicBoolean _ended = new AtomicBoolean();
		private volatile ScheduledFuture<?> _task;

		Watch(Creature companion, long until, BooleanSupplier holds, Runnable end, Handle[] handles)
		{
			_companion = companion;
			_until = until;
			_holds = holds;
			_end = end;
			_handles = handles;
		}

		private void start()
		{
			_task = ThreadPool.scheduleAtFixedRate(this::check, CHECK_MS, CHECK_MS);
			if (_companion != null)
			{
				CompanionPresence.untilGone(_companion, this);
			}

			// Ended already (the companion left while it was being tied): stop the check too.
			final ScheduledFuture<?> task = _task;
			if (_ended.get() && task != null)
			{
				task.cancel(false);
			}
		}

		private void check()
		{
			boolean keep;
			try
			{
				keep = System.currentTimeMillis() < _until && _holds.getAsBoolean();
			}
			catch (RuntimeException e)
			{
				keep = false;
			}

			if (!keep)
			{
				run();
			}
		}

		/**
		 * End the behaviour: stop the check, remove every handle, untie it from its companion, then run its end.
		 */
		@Override
		public void run()
		{
			if (!_ended.compareAndSet(false, true))
			{
				return;
			}

			final ScheduledFuture<?> task = _task;
			if (task != null)
			{
				task.cancel(false);
			}

			Handle.removeAll(_handles);
			if (_companion != null)
			{
				CompanionPresence.untie(_companion, this);
			}

			if (_end != null)
			{
				_end.run();
			}
		}

		boolean isEnded()
		{
			return _ended.get();
		}
	}
}
