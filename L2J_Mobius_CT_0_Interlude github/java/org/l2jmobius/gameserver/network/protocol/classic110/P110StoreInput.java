package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.l2jmobius.gameserver.config.PlayerConfig;

/** Translate P110 shop rows into CT0 widths without weakening native transaction checks. */
public final class P110StoreInput
{
	private P110StoreInput() {}
	public static byte[] normalize(int opcode, byte[] body)
	{
		if ((opcode != 0x31) && (opcode != 0x9A)) return body;
		final boolean sell = opcode == 0x31;
		final ByteBuffer input = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
		final int packageSale = sell ? input.getInt() : 0;
		if (sell && (packageSale != 0) && (packageSale != 1)) throw new IllegalArgumentException("Invalid package-sale flag");
		final int count = input.getInt();
		final int rowSize = sell ? 20 : 54;
		if ((count < 0) || (count > PlayerConfig.MAX_ITEM_IN_PACKET) || (sell ? (long)count * rowSize != input.remaining() : (long)count * rowSize > input.remaining())) throw new IllegalArgumentException("Invalid P110 store row count");
		final ByteBuffer output = ByteBuffer.allocate((sell ? 8 : 4) + count * (sell ? 12 : 16)).order(ByteOrder.LITTLE_ENDIAN);
		if (sell) output.putInt(packageSale);
		output.putInt(count);
		for (int i = 0; i < count; i++)
		{
			final int id = input.getInt();
			if (id < 1) throw new IllegalArgumentException("Invalid store item ID");
			output.putInt(id);
			if (!sell) { output.putShort(input.getShort()); output.putShort(input.getShort()); }
			final int quantity = Math.toIntExact(input.getLong());
			final int price = Math.toIntExact(input.getLong());
			if ((quantity < 1) || (price < 0)) throw new IllegalArgumentException("Invalid store quantity/price");
			output.putInt(quantity); output.putInt(price);
			if (!sell)
			{
				if ((input.getInt() != 0) || (input.getInt() != 0)) throw new IllegalArgumentException("Unsupported buy augmentation");
				final short attribute = input.getShort();
				if ((attribute != -2) && (attribute != -1)) throw new IllegalArgumentException("Unsupported buy element");
				for (int a = 0; a < 7; a++) if (input.getShort() != 0) throw new IllegalArgumentException("Unsupported buy attributes");
				if (input.getInt() != 0) throw new IllegalArgumentException("Unsupported buy cosmetics/options");
				skipRunes(input); // A buy order takes any runes: they are not part of it.
			}
		}
		if (input.hasRemaining()) throw new IllegalArgumentException("Invalid P110 store row count");
		return output.array();
	}
	
	/** The two counted rune ability lists of an item echo: at most two normal and one special. */
	static void skipRunes(ByteBuffer input)
	{
		for (int max = 2; max > 0; max--)
		{
			final int count = input.get();
			if ((count < 0) || (count > max)) throw new IllegalArgumentException("Invalid store rune count");
			for (int i = 0; i < count; i++) input.getInt();
		}
	}
}
