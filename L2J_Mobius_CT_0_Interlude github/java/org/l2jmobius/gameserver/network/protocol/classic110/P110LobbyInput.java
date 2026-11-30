package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.Locale;

import org.l2jmobius.commons.network.ReadableBuffer;
import org.l2jmobius.gameserver.LoginServerThread.SessionKey;

/** Client layouts from the matching P110 donor. */
final class P110LobbyInput
{
	private static final int TRACE_SIZE = 20;
	private static final int ENTER_WORLD_REMAINDER = 84;

	record Auth(String account, SessionKey keys)
	{
	}

	private P110LobbyInput()
	{
	}

	static Auth auth(ReadableBuffer buffer)
	{
		final String account = readString(buffer).toLowerCase(Locale.ROOT);
		if (account.isEmpty() || (buffer.remaining() < 4 * Integer.BYTES))
		{
			throw new IllegalArgumentException("Incomplete P110 authentication body");
		}

		final int playKey2 = buffer.readInt();
		final int playKey1 = buffer.readInt();
		final int loginKey1 = buffer.readInt();
		final int loginKey2 = buffer.readInt();
		// The donor accepts trailing client metadata. Only the four preceding keys authenticate the account.
		buffer.readBytes(buffer.remaining());
		return new Auth(account, new SessionKey(loginKey1, loginKey2, playKey1, playKey2));
	}

	static byte[] enterWorld(ReadableBuffer buffer)
	{
		if (buffer.remaining() != (TRACE_SIZE + ENTER_WORLD_REMAINDER))
		{
			throw new IllegalArgumentException("Invalid P110 EnterWorld body size");
		}

		final byte[] tracer = buffer.readBytes(TRACE_SIZE);
		final byte[] nativeBody = new byte[TRACE_SIZE + ENTER_WORLD_REMAINDER];
		buffer.readBytes(nativeBody, 0, ENTER_WORLD_REMAINDER);
		System.arraycopy(tracer, 0, nativeBody, ENTER_WORLD_REMAINDER, TRACE_SIZE);
		return nativeBody;
	}

	static String readString(ReadableBuffer buffer)
	{
		final StringBuilder value = new StringBuilder();
		while (buffer.remaining() >= Character.BYTES)
		{
			final char part = buffer.readChar();
			if (part == '\0')
			{
				return value.toString();
			}
			value.append(part);
		}
		throw new IllegalArgumentException("Unterminated P110 string");
	}
}
