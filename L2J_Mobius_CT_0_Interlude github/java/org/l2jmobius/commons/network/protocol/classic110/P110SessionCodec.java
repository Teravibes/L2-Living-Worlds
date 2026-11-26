package org.l2jmobius.commons.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.l2jmobius.commons.network.base.BaseWritablePacket;

/** P110 authentication over the already authenticated, encrypted GS/LS channel. */
public final class P110SessionCodec
{
	public static final int REQUEST = 0x0C;
	public static final int RESPONSE = 0x07;

	public record Result(long id, String account, boolean accepted)
	{
	}

	private P110SessionCodec()
	{
	}

	public static BaseWritablePacket request(long id, String account, int login1, int login2, int play1, int play2)
	{
		return new BaseWritablePacket()
		{
			@Override
			public void write()
			{
				writeByte(REQUEST);
				writeLong(id);
				writeInt(login1);
				writeInt(login2);
				writeInt(play1);
				writeInt(play2);
				writeString(account);
			}
		};
	}

	public record Request(long id, String account, int login1, int login2, int play1, int play2)
	{
	}

	public static Request readRequest(byte[] data)
	{
		final ByteBuffer buffer = payload(data, REQUEST, Long.BYTES + (4 * Integer.BYTES));
		if (buffer == null)
		{
			return null;
		}
		final long id = buffer.getLong();
		final int login1 = buffer.getInt();
		final int login2 = buffer.getInt();
		final int play1 = buffer.getInt();
		final int play2 = buffer.getInt();
		final String account = readAccount(buffer);
		return (id != 0) && (account != null) ? new Request(id, account, login1, login2, play1, play2) : null;
	}

	public static Result readResponse(byte[] data)
	{
		final ByteBuffer buffer = payload(data, RESPONSE, Long.BYTES + Byte.BYTES);
		if (buffer == null)
		{
			return null;
		}
		final long id = buffer.getLong();
		final int accepted = Byte.toUnsignedInt(buffer.get());
		final String account = readAccount(buffer);
		return (id != 0) && (accepted <= 1) && (account != null) ? new Result(id, account, accepted == 1) : null;
	}

	public static BaseWritablePacket response(long id, String account, boolean accepted)
	{
		return new BaseWritablePacket()
		{
			@Override
			public void write()
			{
				writeByte(RESPONSE);
				writeLong(id);
				writeByte(accepted);
				writeString(account);
			}
		};
	}

	private static ByteBuffer payload(byte[] data, int expectedOpcode, int fixedFields)
	{
		final int checksumLength = Integer.BYTES;
		if ((data.length < (Byte.BYTES + fixedFields + (2 * Character.BYTES) + checksumLength)) || ((data.length % 8) != 0) || (Byte.toUnsignedInt(data[0]) != expectedOpcode))
		{
			return null;
		}
		return ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).position(Byte.BYTES).limit(data.length - checksumLength);
	}

	private static String readAccount(ByteBuffer buffer)
	{
		final StringBuilder account = new StringBuilder();
		while (buffer.remaining() >= Character.BYTES)
		{
			final char part = buffer.getChar();
			if (part == '\0')
			{
				if (account.isEmpty() || (buffer.remaining() >= 8))
				{
					return null;
				}
				while (buffer.hasRemaining())
				{
					if (buffer.get() != 0)
					{
						return null;
					}
				}
				return account.toString();
			}
			account.append(part);
		}
		return null;
	}

}
