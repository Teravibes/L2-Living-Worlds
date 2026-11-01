package org.l2jmobius.gameserver.fermata.partyping;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * Exact fixed wire layouts for RequestPartyPing and PartyPing. Bodies start after the {@code 0xFD} envelope and sub-opcode.
 */
public final class PartyPingWire
{
	public static final int REQUEST_OPCODE = 0x0010;
	public static final int NOTICE_OPCODE = 0x0017;
	public static final int REQUEST_PAYLOAD = 17;
	public static final int NOTICE_PAYLOAD = 21;
	public static final int ATTACK = 0;
	public static final int HEAL = 1;
	public static final int DANGER = 2;
	public static final int MOVE = 3;
	
	/**
	 * One validated ping. A zero target is a ground point; a positive one pins the ping.
	 */
	public record Request(int kind, int targetId, int x, int y, int z)
	{
	}
	
	private PartyPingWire()
	{
	}
	
	/**
	 * @param bytes the exact request payload
	 * @return the validated request
	 * @throws IllegalArgumentException for a wrong length or invalid fields
	 */
	public static Request decode(byte[] bytes)
	{
		if (bytes.length != REQUEST_PAYLOAD)
		{
			throw new IllegalArgumentException("Invalid party ping length");
		}
		
		final ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
		final int kind = b.get() & 0xff;
		final int targetId = b.getInt();
		if ((kind < ATTACK) || (kind > MOVE) || (targetId < 0))
		{
			throw new IllegalArgumentException("Invalid party ping fields");
		}
		
		return new Request(kind, targetId, b.getInt(), b.getInt(), b.getInt());
	}
	
	public static byte[] notice(int senderId, int kind, int targetId, int x, int y, int z)
	{
		if ((senderId <= 0) || (kind < ATTACK) || (kind > MOVE) || (targetId < 0))
		{
			throw new IllegalArgumentException("Invalid party ping notice");
		}
		
		return ByteBuffer.allocate(NOTICE_PAYLOAD).order(ByteOrder.LITTLE_ENDIAN).putInt(senderId).put((byte) kind).putInt(targetId).putInt(x).putInt(y).putInt(z).array();
	}
}
