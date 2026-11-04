import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import org.l2jmobius.gameserver.livingpop.ResolverShutdown;

/**
 * The Living Population resolver at shutdown (FPC-402): the last snapshot runs after the tick in progress and never with it, a tick that will not end
 * is reported as still running instead of being taken for stopped, and nothing queued on the resolver runs once it is closed.
 */
public class ResolverShutdownTest
{
	private static int checks = 0;
	private static int failures = 0;

	public static void main(String[] args) throws Exception
	{
		snapshotAfterTick();
		blockedTickIgnoringInterrupt();
		blockedTickHonoringInterrupt();
		alreadyStopped();
		System.out.println(checks + " checks, " + failures + " failures");
		if (failures > 0)
		{
			System.exit(1);
		}
	}

	private static ScheduledExecutorService resolver()
	{
		return Executors.newSingleThreadScheduledExecutor(runnable ->
		{
			final Thread thread = new Thread(runnable, "test-resolver");
			thread.setDaemon(true);
			return thread;
		});
	}

	/** A tick in progress ends, then the snapshot runs; a periodic task scheduled later never runs again. */
	private static void snapshotAfterTick() throws Exception
	{
		final ScheduledExecutorService executor = resolver();
		final CountDownLatch started = new CountDownLatch(1);
		final AtomicBoolean tickRunning = new AtomicBoolean();
		final AtomicBoolean overlap = new AtomicBoolean();
		final AtomicInteger periodic = new AtomicInteger();
		executor.execute(() ->
		{
			tickRunning.set(true);
			started.countDown();
			sleep(300);
			tickRunning.set(false);
		});
		executor.scheduleWithFixedDelay(periodic::incrementAndGet, 2000, 50, TimeUnit.MILLISECONDS);
		started.await();
		final AtomicInteger snapshots = new AtomicInteger();
		final ResolverShutdown.Outcome outcome = ResolverShutdown.close(executor, () ->
		{
			overlap.set(tickRunning.get());
			snapshots.incrementAndGet();
		}, 5000, 2000);
		check(outcome == ResolverShutdown.Outcome.CLEAN, "a tick that ends gives a clean stop, got " + outcome);
		check(snapshots.get() == 1, "the snapshot ran once");
		check(!overlap.get(), "the snapshot ran after the tick, not with it");
		check(executor.isTerminated(), "the resolver thread ended");
		sleep(2200);
		check(periodic.get() == 0, "no periodic task ran after the stop");
	}

	/** A tick that ignores the interrupt and will not end: reported as still running, never as stopped. */
	private static void blockedTickIgnoringInterrupt() throws Exception
	{
		final ScheduledExecutorService executor = resolver();
		final CountDownLatch started = new CountDownLatch(1);
		final AtomicBoolean release = new AtomicBoolean();
		final AtomicBoolean snapshot = new AtomicBoolean();
		executor.execute(() ->
		{
			started.countDown();
			while (!release.get())
			{
				Thread.onSpinWait(); // a stuck tick that never checks for an interrupt
			}
		});
		started.await();
		final long begin = System.currentTimeMillis();
		final ResolverShutdown.Outcome outcome = ResolverShutdown.close(executor, () -> snapshot.set(true), 200, 200);
		final long took = System.currentTimeMillis() - begin;
		check(outcome == ResolverShutdown.Outcome.STILL_RUNNING, "a blocked tick is reported as still running, got " + outcome);
		check(!executor.isTerminated(), "the resolver is really still running");
		check(took < 2000, "the waits are bounded (" + took + " ms)");
		release.set(true);
		check(executor.awaitTermination(2, TimeUnit.SECONDS), "it ends once the tick returns");
		check(!snapshot.get(), "the snapshot queued behind it was dropped, not run after the stop");
	}

	/** A tick blocked in a wait that the interrupt ends: stopped, without a snapshot. */
	private static void blockedTickHonoringInterrupt() throws Exception
	{
		final ScheduledExecutorService executor = resolver();
		final CountDownLatch started = new CountDownLatch(1);
		final AtomicBoolean snapshot = new AtomicBoolean();
		executor.execute(() ->
		{
			started.countDown();
			try
			{
				Thread.sleep(60_000);
			}
			catch (InterruptedException e)
			{
				// stops on the interrupt
			}
		});
		started.await();
		final ResolverShutdown.Outcome outcome = ResolverShutdown.close(executor, () -> snapshot.set(true), 200, 2000);
		check(outcome == ResolverShutdown.Outcome.NO_SNAPSHOT, "an interruptible blocked tick stops without a snapshot, got " + outcome);
		check(executor.isTerminated(), "the resolver thread ended");
		check(!snapshot.get(), "the snapshot did not run");
	}

	/** An executor already stopped: no snapshot, reported as stopped. */
	private static void alreadyStopped() throws Exception
	{
		final ScheduledExecutorService executor = resolver();
		executor.shutdownNow();
		final ResolverShutdown.Outcome outcome = ResolverShutdown.close(executor, () ->
		{
		}, 200, 2000);
		check(outcome == ResolverShutdown.Outcome.NO_SNAPSHOT, "a stopped resolver gives no snapshot, got " + outcome);
	}

	private static void sleep(long ms)
	{
		try
		{
			Thread.sleep(ms);
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
		}
	}

	private static void check(boolean ok, String what)
	{
		checks++;
		if (!ok)
		{
			failures++;
			System.out.println("FAIL: " + what);
		}
	}
}
