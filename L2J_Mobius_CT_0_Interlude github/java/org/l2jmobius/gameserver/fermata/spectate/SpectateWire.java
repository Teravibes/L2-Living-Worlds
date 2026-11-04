package org.l2jmobius.gameserver.fermata.spectate;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.Arrays;

/**
 * Observation bodies, revision one. A body here starts at {@code C revision}: {@link org.l2jmobius.gameserver.fermata.FermataServerPacket} writes the {@code FD} and the sub-opcode in front of it, so the same bytes serve the Spectate and CCTV envelopes.
 */
public final class SpectateWire
{
	public static final int OPCODE = 0x000B;

	/** Largest body on the wire, counting the three envelope bytes. */
	public static final int MAX_BODY = 32768;
	public static final int MAX_INNER = 32749;
	public static final int MAX_EFFECTS = 128;

	public static final int KIND_BEGIN = 0;
	public static final int KIND_WORLD = 1;
	public static final int KIND_HUD = 2;
	public static final int KIND_READY = 3;
	public static final int KIND_END = 4;

	/** Offsets into a body. */
	public static final int KIND_OFFSET = 1;
	public static final int EPOCH_OFFSET = 10;

	private static final int HEADER = 14;

	private SpectateWire()
	{
	}

	/**
	 * Keep in sync with the client's public-world list. Owner UserInfo, inventory, chat, shortcuts, HTML, camera controls, Fermata packets and nested observation envelopes stay out.
	 * @param opcode the first byte of a serialized packet
	 * @return {@code true} if the packet is public world state
	 */
	public static boolean publicWorld(int opcode)
	{
		switch (opcode)
		{
			case 0x01:
			case 0x03:
			case 0x05:
			case 0x06:
			case 0x07:
			case 0x0B:
			case 0x0C:
			case 0x0D:
			case 0x0E:
			case 0x12:
			case 0x16:
			case 0x28:
			case 0x29:
			case 0x2A:
			case 0x2B:
			case 0x2C:
			case 0x2D:
			case 0x2E:
			case 0x2F:
			case 0x47:
			case 0x48:
			case 0x49:
			case 0x4C:
			case 0x4D:
			case 0x59:
			case 0x5A:
			case 0x5B:
			case 0x5C:
			case 0x5D:
			case 0x60:
			case 0x61:
			case 0x62:
			case 0x63:
			case 0x71:
			case 0x72:
			case 0x73:
			case 0x76:
			case 0x86:
			case 0x9C:
			case 0xB9:
			case 0xBA:
			case 0xCC:
			case 0xCE:
			case 0xDB:
			case 0xE1:
			{
				return true;
			}
			default:
			{
				return false;
			}
		}
	}

	public static byte[] end(long generation, int epoch, int reason)
	{
		return ByteBuffer.allocate(HEADER + 1).order(ByteOrder.LITTLE_ENDIAN).put((byte) 1).put((byte) KIND_END).putLong(generation).putInt(epoch).put((byte) reason).array();
	}

	public static ByteBuffer header(int kind, long generation, int epoch)
	{
		if ((generation <= 0) || (epoch <= 0))
		{
			throw new IllegalArgumentException("Invalid observation identity");
		}

		// Each typed operation has a much smaller bound than the public-world envelope. In particular a dirty HUD must not allocate a 32 KiB scratch buffer at 10 Hz.
		final int capacity;
		switch (kind)
		{
			case KIND_BEGIN:
			{
				capacity = HEADER + 16 + 66;
				break;
			}
			case KIND_HUD:
			{
				capacity = HEADER + 48 + 4 + 258 + 2 + (MAX_EFFECTS * 11);
				break;
			}
			case KIND_READY:
			{
				capacity = HEADER;
				break;
			}
			default:
			{
				throw new IllegalArgumentException("Use the sized encoder");
			}
		}

		return ByteBuffer.allocate(capacity).order(ByteOrder.LITTLE_ENDIAN).put((byte) 1).put((byte) kind).putLong(generation).putInt(epoch);
	}

	public static void string(ByteBuffer out, String value, int limit)
	{
		if ((value == null) || (value.length() > limit) || (value.indexOf(0) >= 0))
		{
			throw new IllegalArgumentException("Invalid observation name");
		}

		for (int i = 0; i < value.length(); i++)
		{
			out.putChar(value.charAt(i));
		}

		out.putChar((char) 0);
	}

	public static byte[] finish(ByteBuffer out)
	{
		return Arrays.copyOf(out.array(), out.position());
	}

	public static byte[] world(long generation, int epoch, byte[] inner)
	{
		if ((inner.length == 0) || (inner.length > MAX_INNER) || !publicWorld(inner[0] & 0xFF))
		{
			throw new IllegalArgumentException("Not a bounded public world packet");
		}

		// Unlike the variable HUD builder this hot path allocates exactly once.
		return ByteBuffer.allocate(HEADER + 2 + inner.length).order(ByteOrder.LITTLE_ENDIAN).put((byte) 1).put((byte) KIND_WORLD).putLong(generation).putInt(epoch).putShort((short) inner.length).put(inner).array();
	}
}
