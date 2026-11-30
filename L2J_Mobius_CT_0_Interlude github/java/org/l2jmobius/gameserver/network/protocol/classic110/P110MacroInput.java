package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Classic macro icons are integers; native Interlude stores a single byte. */
final class P110MacroInput
{
	private P110MacroInput() { }

	static byte[] normalize(byte[] body)
	{
		final ByteBuffer input = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
		input.getInt();
		for (int i = 0; i < 3; i++) skipString(input);
		final int iconPosition = input.position();
		final int icon = input.getInt();
		if ((icon < 0) || (icon > 255)) throw new IllegalArgumentException("Invalid macro icon");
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
		final byte[] nativeBody = new byte[body.length - 3];
		System.arraycopy(body, 0, nativeBody, 0, iconPosition);
		nativeBody[iconPosition] = (byte) icon;
		System.arraycopy(body, iconPosition + 4, nativeBody, iconPosition + 1, body.length - iconPosition - 4);
		return nativeBody;
	}

	private static void skipString(ByteBuffer input)
	{
		while (input.getChar() != 0) { }
	}
}
