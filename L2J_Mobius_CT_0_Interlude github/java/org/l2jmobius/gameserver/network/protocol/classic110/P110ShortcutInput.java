package org.l2jmobius.gameserver.network.protocol.classic110;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/** Explicit P110 shortcut fields and the native eleven-page storage limit. */
public final class P110ShortcutInput
{
	private P110ShortcutInput() {}
	public static byte[] normalize(int opcode, byte[] body)
	{
		if ((opcode != 0x3D) && (opcode != 0x3F)) return body;
		final ByteBuffer input = ByteBuffer.wrap(body).order(ByteOrder.LITTLE_ENDIAN);
		if (opcode == 0x3F)
		{
			if (body.length != 4) throw new IllegalArgumentException("Invalid shortcut deletion");
			validateSlot(input.getInt());
			return body;
		}
		if ((body.length != 20) && (body.length != 28)) throw new IllegalArgumentException("Invalid P110 shortcut registration length=" + body.length);
		final int type = input.getInt();
		final int slot = input.getInt();
		final int id = input.getInt();
		final int level = Short.toUnsignedInt(input.getShort());
		final int subLevel = Short.toUnsignedInt(input.getShort());
		final int characterType = input.getInt();
		// This shipped client appends two neutral DWORDs to the reference 20-byte form.
		if ((body.length == 28) && ((input.getInt() != 0) || (input.getInt() != 0))) throw new IllegalArgumentException("Unsupported P110 shortcut extension");
		validateSlot(slot);
		// Only skills use the sublevel. Actions/items/macros/recipes use sentinel metadata.
		// Some client action records carry neutral owner metadata, including Recommend.
		final boolean playerOwned = (characterType == 1) || ((type == 3) && (characterType == 0));
		if ((type < 1) || (type > 5) || (id < 0) || ((type == 1) && (id == 0)) || ((type == 2) && (subLevel != 0) && (P110SkillEnchantPackets.nativeLevel(subLevel) < 0)) || !playerOwned) throw new IllegalArgumentException("Unsupported P110 shortcut fields");
		return ByteBuffer.allocate(16).order(ByteOrder.LITTLE_ENDIAN).putInt(type).putInt(slot).putInt(id).putInt(type == 2 ? (subLevel != 0 ? P110SkillEnchantPackets.nativeLevel(subLevel) : level) : -1).array();
	}
	private static void validateSlot(int slot)
	{
		if ((slot < 0) || (slot >= 11 * 12)) throw new IllegalArgumentException("Shortcut outside native pages");
	}
}
