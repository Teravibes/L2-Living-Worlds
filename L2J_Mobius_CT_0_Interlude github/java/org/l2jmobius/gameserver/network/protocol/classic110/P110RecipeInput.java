package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * Classic self-craft request (0xB8): recipe id, then an offering count and rows (item id, long count) that Interlude has no
 * use for. The native RequestRecipeItemMakeSelf reads only the recipe id and the P110 dispatch refuses trailing bytes, so the
 * body is cut to the recipe id when no offering is made. A craft with offerings is refused (null: ActionFailed), not disconnected.
 */
public final class P110RecipeInput
{
	private static final int MAX_OFFERINGS = 85;

	private P110RecipeInput()
	{
	}

	/**
	 * @param body the request body
	 * @return the native body (the recipe id), or null when the client offered items (refused quietly)
	 * @throws IllegalArgumentException for a malformed request
	 */
	public static byte[] self(byte[] body)
	{
		if (body.length < 4)
		{
			throw new IllegalArgumentException("Truncated P110 self-craft request");
		}
		final ByteBuffer input = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
		if (input.getInt() <= 0)
		{
			throw new IllegalArgumentException("Invalid P110 recipe ID");
		}
		if (body.length == 4)
		{
			return body;
		}
		if (body.length < 8)
		{
			throw new IllegalArgumentException("Truncated P110 offering count");
		}
		final int offerings = input.getInt();
		if ((offerings == 0) && ((body.length == 8) || (body.length == 20)))
		{
			if (body.length == 20)
			{
				final int itemId = input.getInt();
				final long count = input.getLong();
				if ((itemId != 0) || ((count & 0xFFFFFFFFL) != 0L))
				{
					throw new IllegalArgumentException("Invalid P110 empty-offering reserved fields");
				}
			}
			return Arrays.copyOf(body, 4);
		}
		if ((offerings < 1) || (offerings > MAX_OFFERINGS) || ((8L + (12L * offerings)) != body.length))
		{
			throw new IllegalArgumentException("Invalid P110 self-craft offering rows");
		}
		for (int i = 0; i < offerings; i++)
		{
			if ((input.getInt() <= 0) || (input.getLong() <= 0L))
			{
				throw new IllegalArgumentException("Invalid P110 offering item/quantity");
			}
		}
		return null;
	}
}
