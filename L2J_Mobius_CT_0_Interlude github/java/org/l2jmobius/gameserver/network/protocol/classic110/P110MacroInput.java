package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.l2jmobius.gameserver.network.clientpackets.RequestMakeMacro;

/** Validate Classic frames and preserve the complete icon through native macro handling. */
public final class P110MacroInput extends RequestMakeMacro
{
	@Override
	protected int readIcon()
	{
		return readInt();
	}

	static byte[] normalize(byte[] body)
	{
		final ByteBuffer input = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
		input.getInt();
		for (int i = 0; i < 3; i++) skipString(input);
		input.getInt(); // All 32 bits belong to the client icon, including custom icon flags.
		final int count = Byte.toUnsignedInt(input.get());
		if (count > 12) throw new IllegalArgumentException("Too many macro commands");
		for (int i = 0; i < count; i++)
		{
			input.get();
			input.get();
			input.getInt();
			input.get();
			skipString(input);
		}
		if (input.hasRemaining()) throw new IllegalArgumentException("Trailing macro data");
		return body;
	}

	private static void skipString(ByteBuffer input)
	{
		while (input.getChar() != 0) { }
	}
}
