package org.l2jmobius.gameserver.fermata.spectate;

import java.util.ArrayDeque;
import java.util.List;

/**
 * Bounded producer/consumer barrier. Serializing for the watched player never writes to the observer's connection.
 */
public final class SpectateDelivery
{
	public final SpectateBudget budget = new SpectateBudget();

	private ArrayDeque<byte[]> _initial = new ArrayDeque<>();
	private final ArrayDeque<byte[]> _changes = new ArrayDeque<>();
	private boolean _acquiring = true;
	private boolean _closed;
	private int _epoch = 1;

	public synchronized boolean offer(byte[] body)
	{
		if (_closed)
		{
			return true;
		}

		if (!budget.reserve(body.length))
		{
			return false;
		}

		_changes.addLast(body);
		return true;
	}

	public synchronized void reset(int newEpoch)
	{
		if (_closed || (newEpoch <= _epoch))
		{
			return;
		}

		_epoch = newEpoch;
		_acquiring = true;
		discard(_initial);
		discard(_changes);
	}

	public boolean publish(int snapshotEpoch, List<byte[]> snapshot)
	{
		final ArrayDeque<byte[]> ready = new ArrayDeque<>();

		// Reserve outside the producer lock. A producer can fill the remaining budget, in which case the observer ends and every reserved snapshot byte is released.
		for (byte[] body : snapshot)
		{
			if (!budget.reserve(body.length))
			{
				discard(ready);
				return false;
			}

			ready.add(body);
		}

		synchronized (this)
		{
			if (_closed || (_epoch != snapshotEpoch))
			{
				discard(ready);
				return true;
			}

			if (!_acquiring)
			{
				discard(ready);
				return false;
			}

			_initial = ready;
			_acquiring = false;
			return true;
		}
	}

	/**
	 * A short critical section per dequeue; the network write and serialization happen outside it.
	 * @return the next body in order, or {@code null} while acquiring, closed or empty
	 */
	public synchronized byte[] poll()
	{
		if (_closed || _acquiring)
		{
			return null;
		}

		return _initial.isEmpty() ? _changes.pollFirst() : _initial.pollFirst();
	}

	public synchronized void close()
	{
		_closed = true;
		discard(_initial);
		discard(_changes);
	}

	private void discard(ArrayDeque<byte[]> queue)
	{
		while (!queue.isEmpty())
		{
			budget.release(queue.removeFirst().length);
		}
	}
}
