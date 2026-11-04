/*
 * Copyright (c) 2013 L2jMobius
 *
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Stops the Living Population resolver at server shutdown (FPC-402), apart from the manager so it can be tested with a blocked tick. The resolver is
 * one thread: a task queued on it runs only once the task in progress has ended, so the last snapshot queued here never overlaps a tick. The caller
 * sets its own closing flag first, so tasks queued before the snapshot return at once and a long tick stops early.
 */
public final class ResolverShutdown
{
	public enum Outcome
	{
		/** The last snapshot ran and the resolver thread has ended. */
		CLEAN,
		/** The resolver thread has ended, but the last snapshot did not run in time or failed. */
		NO_SNAPSHOT,
		/** The resolver thread was still running when the waits ran out: it may write after the database closes. */
		STILL_RUNNING
	}

	private ResolverShutdown()
	{
	}

	/**
	 * @param executor the resolver's one-thread executor
	 * @param lastSnapshot run on the resolver once the task in progress ends
	 * @param waitMs how long to wait for the task in progress and the snapshot
	 * @param terminateMs how long then to wait for the thread to end after it is told to stop (it is interrupted)
	 * @return what happened
	 */
	public static Outcome close(ExecutorService executor, Runnable lastSnapshot, long waitMs, long terminateMs)
	{
		boolean snapshot = false;
		try
		{
			final Future<?> last = executor.submit(lastSnapshot);
			last.get(waitMs, TimeUnit.MILLISECONDS);
			snapshot = true;
		}
		catch (RejectedExecutionException | TimeoutException e)
		{
			// already stopped, or still busy: no last snapshot
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
		}
		catch (Exception e)
		{
			// the snapshot threw: no last snapshot
		}
		executor.shutdownNow();
		boolean ended;
		try
		{
			ended = executor.awaitTermination(terminateMs, TimeUnit.MILLISECONDS);
		}
		catch (InterruptedException e)
		{
			Thread.currentThread().interrupt();
			ended = executor.isTerminated();
		}
		if (!ended)
		{
			return Outcome.STILL_RUNNING;
		}
		return snapshot ? Outcome.CLEAN : Outcome.NO_SNAPSHOT;
	}
}
