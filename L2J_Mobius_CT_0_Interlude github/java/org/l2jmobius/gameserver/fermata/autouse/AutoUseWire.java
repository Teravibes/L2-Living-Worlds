package org.l2jmobius.gameserver.fermata.autouse;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Canonical bodies of {@code FD:001A} (12 bytes) and {@code FD:0024} (128 bytes).
 */
public final class AutoUseWire
{
	public static final int REPLY_OPCODE = 0x0024;
	public static final int REQUEST_BYTES = 12;
	public static final int SNAPSHOT_BYTES = 128;
	public static final int SLOTS = 8;
	public static final int MIN_INTERVAL = 500;
	public static final int MAX_INTERVAL = 3600000;

	public static final int OP_GET = 0;
	public static final int OP_CONFIGURE = 1;
	public static final int OP_TOGGLE = 2;
	public static final int OP_CLEAR = 3;
	public static final int OP_BIND = 4;

	public static final int EMPTY = 0;
	public static final int OFF = 1;
	public static final int ON = 2;
	public static final int SUSPENDED = 3;
	public static final int EXHAUSTED = 4;
	public static final int INELIGIBLE = 5;

	public static final int RESULT_ACCEPTED = 0;
	public static final int RESULT_WRONG_ITEM = 1;
	public static final int RESULT_UNAVAILABLE = 2;
	public static final int RESULT_BELOW_MINIMUM = 3;
	public static final int RESULT_NOT_IN_INVENTORY = 4;
	public static final int RESULT_CAPACITY = 5;
	public static final int RESULT_RATE_LIMITED = 6;

	public static final int RESULT_SLOT_NONE = 255;

	private AutoUseWire()
	{
	}

	public record Request(int operation, int slot, int item, boolean enabled, int threshold, int interval)
	{
	}

	/**
	 * @param bytes the request body after the sub-opcode
	 * @return the decoded request
	 * @throws IllegalArgumentException on anything non-canonical, which is a protocol error
	 */
	public static Request request(byte[] bytes)
	{
		if (bytes.length != REQUEST_BYTES)
		{
			throw new IllegalArgumentException("auto use request length");
		}

		final ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
		final int operation = Byte.toUnsignedInt(b.get());
		final int slot = Byte.toUnsignedInt(b.get());
		final int item = b.getInt();
		final int enabled = Byte.toUnsignedInt(b.get());
		final int threshold = Byte.toUnsignedInt(b.get());
		final int interval = b.getInt();
		if ((operation > OP_BIND) || (slot >= SLOTS) || (enabled > 1))
		{
			throw new IllegalArgumentException("auto use request fields");
		}

		final boolean valid;
		switch (operation)
		{
			case OP_GET:
			{
				valid = (slot == 0) && (item == 0) && (enabled == 0) && (threshold == 0) && (interval == 0);
				break;
			}
			case OP_CONFIGURE:
			{
				valid = (item > 0) && (interval >= MIN_INTERVAL) && (interval <= MAX_INTERVAL) && (slot < 3 ? (threshold >= 1) && (threshold <= 100) : threshold == 0);
				break;
			}
			case OP_TOGGLE:
			{
				valid = (item == 0) && (threshold == 0) && (interval == 0);
				break;
			}
			case OP_BIND:
			{
				valid = (item > 0) && (enabled == 0) && (threshold == 0) && (interval == 0);
				break;
			}
			default: // OP_CLEAR
			{
				valid = (item == 0) && (enabled == 0) && (threshold == 0) && (interval == 0);
				break;
			}
		}

		if (!valid)
		{
			throw new IllegalArgumentException("noncanonical auto use request");
		}

		return new Request(operation, slot, item, enabled == 1, threshold, interval);
	}

	/**
	 * Checks one complete snapshot, also when it comes back from the database.
	 * @param bytes the snapshot
	 * @throws IllegalArgumentException if it is not canonical
	 */
	public static void validateSnapshot(byte[] bytes)
	{
		if (bytes.length != SNAPSHOT_BYTES)
		{
			throw new IllegalArgumentException("auto use snapshot length");
		}

		final ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
		if (b.getInt() == 0)
		{
			throw new IllegalArgumentException("auto use revision");
		}

		final int visible = Byte.toUnsignedInt(b.get());
		final int suspended = Byte.toUnsignedInt(b.get());
		final int result = Byte.toUnsignedInt(b.get());
		final int slot = Byte.toUnsignedInt(b.get());
		if (((visible & 127) != 127) || (suspended > 5) || (result > RESULT_RATE_LIMITED) || ((slot != RESULT_SLOT_NONE) && (slot >= SLOTS)))
		{
			throw new IllegalArgumentException("auto use header");
		}

		for (int i = 0; i < SLOTS; i++)
		{
			final int item = b.getInt();
			final int threshold = Byte.toUnsignedInt(b.get());
			final int enabled = Byte.toUnsignedInt(b.get());
			final int interval = b.getInt();
			final int minimum = b.getInt();
			final int status = Byte.toUnsignedInt(b.get());
			if ((item < 0) || (enabled > 1) || (interval < MIN_INTERVAL) || (interval > MAX_INTERVAL) || (minimum < MIN_INTERVAL) || (minimum > MAX_INTERVAL) || (interval < minimum) || (status > INELIGIBLE))
			{
				throw new IllegalArgumentException("auto use row");
			}

			if ((item == 0) && ((enabled != 0) || (threshold != 0) || (status != EMPTY)))
			{
				throw new IllegalArgumentException("auto use row");
			}

			if ((item > 0) && ((status == EMPTY) || (i < 3 ? (threshold < 1) || (threshold > 100) : threshold != 0)))
			{
				throw new IllegalArgumentException("auto use row");
			}

			if (((status == ON) || (status == SUSPENDED)) && (enabled != 1))
			{
				throw new IllegalArgumentException("auto use row");
			}

			if (((status == OFF) || (status == EXHAUSTED)) && (enabled != 0))
			{
				throw new IllegalArgumentException("auto use row");
			}
		}
	}
}
