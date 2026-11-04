package org.l2jmobius.gameserver.fermata.nearbyhealth;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HashSet;
import java.util.Set;

/**
 * The strict {@code FD:0050} grammar. No exact HP totals and no client-selected disclosure.
 */
public final class NearbyHealthWire
{
	public static final int MAX_ROWS = 48;
	public static final int MIN_REQUEST = 9;
	public static final int MAX_REQUEST = 210;
	public static final int TTL_MS = 2500;
	
	public static final int OPERATION_INTEREST = 0;
	public static final int OPERATION_ACKNOWLEDGE = 1;
	public static final int OPERATION_DISABLE = 2;
	
	public static final int STATUS_SNAPSHOT = 0;
	public static final int STATUS_CLOSED = 1;
	public static final int STATUS_BUSY = 2;
	
	public static final int FORMAT_BAR = 1;
	public static final int FORMAT_PERCENT = 2;
	
	public record Request(long token, int operation, int[] interests, long sequence)
	{
	}
	
	public record Row(int objectId, long lifetime, int format, int fraction, int level)
	{
	}
	
	private NearbyHealthWire()
	{
	}
	
	/**
	 * @param bytes the payload after the sub-opcode
	 * @return the parsed request
	 * @throws IllegalArgumentException on any deviation: duplicates, truncation, trailing bytes, an unknown operation
	 */
	public static Request request(byte[] bytes)
	{
		if ((bytes.length < MIN_REQUEST) || (bytes.length > MAX_REQUEST))
		{
			throw new IllegalArgumentException("nearby health request bound");
		}
		
		try
		{
			final ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
			final long token = serial(buffer.getLong());
			final int operation = Byte.toUnsignedInt(buffer.get());
			int[] interests = new int[0];
			long sequence = 0;
			if (operation == OPERATION_INTEREST)
			{
				final int count = Byte.toUnsignedInt(buffer.get());
				if ((count > MAX_ROWS) || (buffer.remaining() != (count * Integer.BYTES)))
				{
					throw new IllegalArgumentException("nearby interests");
				}
				
				interests = new int[count];
				final Set<Integer> seen = new HashSet<>();
				for (int index = 0; index < count; index++)
				{
					interests[index] = buffer.getInt();
					if ((interests[index] <= 0) || !seen.add(interests[index]))
					{
						throw new IllegalArgumentException("nearby identity");
					}
				}
			}
			else if (operation == OPERATION_ACKNOWLEDGE)
			{
				sequence = serial(buffer.getLong());
			}
			else if (operation != OPERATION_DISABLE)
			{
				throw new IllegalArgumentException("nearby operation");
			}
			
			if (buffer.hasRemaining())
			{
				throw new IllegalArgumentException("nearby trailing bytes");
			}
			
			return new Request(token, operation, interests, sequence);
		}
		catch (BufferUnderflowException e)
		{
			throw new IllegalArgumentException("nearby truncated", e);
		}
	}
	
	private static long serial(long value)
	{
		if (value <= 0)
		{
			throw new IllegalArgumentException("nearby serial");
		}
		
		return value;
	}
}
