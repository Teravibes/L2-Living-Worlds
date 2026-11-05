package org.l2jmobius.gameserver.fermata.spectate;

/**
 * Per-subscriber pending payload accounting, including acquisition deltas and frames waiting in the client write queue.
 */
public final class SpectateBudget
{
	public static final int MAX_BYTES = 1024 * 1024;
	public static final int MAX_MESSAGES = 1024;

	private int _bytes;
	private int _messages;

	public synchronized boolean reserve(int size)
	{
		if ((size <= 0) || (size > SpectateWire.MAX_BODY) || (_messages == MAX_MESSAGES) || (_bytes > (MAX_BYTES - size)))
		{
			return false;
		}

		_bytes += size;
		_messages++;
		return true;
	}

	public synchronized void release(int size)
	{
		_bytes -= size;
		_messages--;
		if ((_bytes < 0) || (_messages < 0))
		{
			throw new IllegalStateException("Observation accounting underflow");
		}
	}

	public synchronized int bytes()
	{
		return _bytes;
	}

	public synchronized int messages()
	{
		return _messages;
	}
}
