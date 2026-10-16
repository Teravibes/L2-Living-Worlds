/*
 * Copyright (c) 2013 L2jMobius
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package org.l2jmobius.gameserver.managers;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The rules of the "return loot" handover between a recruit and its owner, free of game types so they can be tested.
 * Each owner has its own queue of recruits (one owner's order never touches another's), and a recruit's trade state
 * is read on every tick for that recruit alone, so a finished or cancelled trade is always cleared.
 */
public final class LootHandoverRules
{
	/** How long a recruit may sit in an open trade before it is cancelled (the owner walked away, or the cancel was missed). */
	public static final long TRADE_TIMEOUT_MS = 60_000;

	public enum State
	{
		NOT_TRADING,
		IS_TRADING,
		FINISHED,
		CANCELLED
	}

	/** What the recruit's tick does about its trade state. */
	public enum Step
	{
		NONE,
		WAIT,
		FINISH,
		CANCEL,
		TIMEOUT
	}

	private LootHandoverRules()
	{
	}

	public static Step step(State state, long tradingSince, long now)
	{
		switch (state)
		{
			case IS_TRADING:
			{
				return ((tradingSince > 0) && ((now - tradingSince) > TRADE_TIMEOUT_MS)) ? Step.TIMEOUT : Step.WAIT;
			}
			case FINISHED:
			{
				return Step.FINISH;
			}
			case CANCELLED:
			{
				return Step.CANCEL;
			}
			default:
			{
				return Step.NONE;
			}
		}
	}

	/** One queue of recruits per owner id. The head is the recruit whose turn it is. */
	public static final class Queues<T>
	{
		private final ConcurrentHashMap<Integer, Deque<T>> _byOwner = new ConcurrentHashMap<>();

		/** Replaces the owner's queue with these members, in order. An empty list clears it. */
		public void start(int ownerId, List<T> members)
		{
			if (members.isEmpty())
			{
				_byOwner.remove(ownerId);
			}
			else
			{
				_byOwner.put(ownerId, new ArrayDeque<>(members));
			}
		}

		/** @return the member whose turn it is, or null */
		public T head(int ownerId)
		{
			final Deque<T> queue = _byOwner.get(ownerId);
			return (queue == null) ? null : queue.peekFirst();
		}

		/** Takes the member out of the owner's queue wherever it stands, and returns the new head (null if none). */
		public T remove(int ownerId, T member)
		{
			final Deque<T> queue = _byOwner.get(ownerId);
			if (queue == null)
			{
				return null;
			}
			queue.remove(member);
			if (queue.isEmpty())
			{
				_byOwner.remove(ownerId, queue);
				return null;
			}
			return queue.peekFirst();
		}

		public void clear(int ownerId)
		{
			_byOwner.remove(ownerId);
		}
	}
}
