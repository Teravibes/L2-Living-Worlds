package org.l2jmobius.loginserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.l2jmobius.commons.network.base.BaseReadablePacket;
import org.l2jmobius.commons.network.base.BaseWritablePacket;
import org.l2jmobius.gameserver.LoginServerThread;
import org.l2jmobius.loginserver.GameServerThread;
import org.l2jmobius.loginserver.LoginController;
import org.l2jmobius.loginserver.SessionKey;

/** P110 authentication over the already authenticated, encrypted GS/LS channel. */
public final class P110SessionExchange
{
	public static final int REQUEST = 0x0C;
	public static final int RESPONSE = 0x07;

	public record Result(long id, String account, boolean accepted)
	{
	}

	private P110SessionExchange()
	{
	}

	public static BaseWritablePacket request(long id, String account, LoginServerThread.SessionKey keys)
	{
		return new BaseWritablePacket()
		{
			@Override
			public void write()
			{
				writeByte(REQUEST);
				writeLong(id);
				writeInt(keys.loginOkID1);
				writeInt(keys.loginOkID2);
				writeInt(keys.playOkID1);
				writeInt(keys.playOkID2);
				writeString(account);
			}
		};
	}

	public static BaseReadablePacket handleRequest(byte[] data, GameServerThread server)
	{
		final ByteBuffer buffer = payload(data, REQUEST, Long.BYTES + (4 * Integer.BYTES));
		if (buffer == null)
		{
			return null;
		}
		final long id = buffer.getLong();
		final SessionKey keys = new SessionKey(buffer.getInt(), buffer.getInt(), buffer.getInt(), buffer.getInt());
		final String account = readAccount(buffer);
		if ((id != 0) && (account != null))
		{
			final boolean accepted = LoginController.getInstance().claimP110Session(account, keys, server.getServerId());
			server.sendPacket(response(id, account, accepted));
		}
		return null;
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

	private static BaseWritablePacket response(long id, String account, boolean accepted)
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

	public static boolean matches(SessionKey stored, SessionKey request)
	{
		return (stored != null) && (request != null) && (stored.getLoginOkID1() == request.getLoginOkID1()) && (stored.getLoginOkID2() == request.getLoginOkID2()) && (stored.getPlayOkID1() == request.getPlayOkID1()) && (stored.getPlayOkID2() == request.getPlayOkID2());
	}
}
