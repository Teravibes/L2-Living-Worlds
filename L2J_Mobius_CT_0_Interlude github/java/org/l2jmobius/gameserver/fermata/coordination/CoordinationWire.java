package org.l2jmobius.gameserver.fermata.coordination;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.l2jmobius.gameserver.fermata.coordination.CoordinationState.Point;

/**
 * Exact fixed wire layouts. Malformed input never allocates from a client count. Bodies here start after the {@code 0xFD} envelope and sub-opcode, which {@code FermataServerPacket} writes.
 */
public final class CoordinationWire
{
	public static final int REQUEST_OPCODE = 0x000F;
	public static final int SNAPSHOT_OPCODE = 0x0014;
	public static final int RESULT_OPCODE = 0x0015;
	public static final int REQUEST_PAYLOAD = 30;
	public static final int SNAPSHOT_PAYLOAD = 189;
	public static final int RESULT_PAYLOAD = 13;
	
	public static final int ACCEPTED = 0;
	public static final int UNSUPPORTED = 1;
	public static final int NOT_LEADER = 2;
	public static final int INVALID_TARGET = 3;
	public static final int INVALID_MARKER = 4;
	public static final int INVALID_LOCATION = 5;
	public static final int STALE_SCOPE = 6;
	public static final int RATE_LIMITED = 7;
	
	public record Request(int requestId, long epoch, int operation, int slot, int targetId, Point point)
	{
	}
	
	private CoordinationWire()
	{
	}
	
	/**
	 * Coordination action ids may be stored as ordinary ACTION shortcuts, but they never run a retail action.
	 * @param id the action id
	 * @return {@code true} for a coordination shortcut id
	 */
	public static boolean isCoordinationAction(int id)
	{
		return (id >= 0x10000) && (id < 0x10018);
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
			throw new IllegalArgumentException("Invalid coordination length");
		}
		
		final ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
		final int id = b.getInt();
		final long epoch = b.getLong();
		final int op = b.get() & 255;
		final int slot = b.get() & 255;
		final int target = b.getInt();
		final Point point = new Point(b.getInt(), b.getInt(), b.getInt());
		final boolean zero = (point.x() == 0) && (point.y() == 0) && (point.z() == 0);
		final boolean valid;
		switch (op)
		{
			case 0:
			case 4:
			case 5:
			case 6:
			{
				valid = (slot == 0) && (target == 0) && zero;
				break;
			}
			case 1:
			{
				valid = (slot < 16) && (target > 0) && zero;
				break;
			}
			case 2:
			{
				valid = (slot < 8) && (target == 0);
				break;
			}
			case 3:
			{
				valid = (slot < 8) && (target == 0) && zero;
				break;
			}
			case 7:
			{
				valid = (slot <= 1) && (target == 0) && zero;
				break;
			}
			default:
			{
				valid = false;
				break;
			}
		}
		
		if ((id == 0) || (epoch < 0) || ((epoch == 0) && (op != 0)) || !valid)
		{
			throw new IllegalArgumentException("Invalid coordination fields");
		}
		
		return new Request(id, epoch, op, slot, target, point);
	}
	
	public static byte[] snapshot(long epoch, long revision, int leader, boolean membersCanEdit, int[] targets, Point[] locations)
	{
		if ((epoch <= 0) || (revision < 0) || (leader <= 0) || (targets.length != 16) || (locations.length != 8))
		{
			throw new IllegalArgumentException("Invalid coordination snapshot");
		}
		
		final ByteBuffer b = ByteBuffer.allocate(SNAPSHOT_PAYLOAD).order(ByteOrder.LITTLE_ENDIAN);
		b.putLong(epoch).putLong(revision).putInt(leader);
		for (int i = 0; i < targets.length; i++)
		{
			if (targets[i] < 0)
			{
				throw new IllegalArgumentException("Invalid target");
			}
			
			for (int j = 0; j < i; j++)
			{
				if ((targets[i] != 0) && (targets[j] == targets[i]))
				{
					throw new IllegalArgumentException("Duplicate target");
				}
			}
			
			b.putInt(targets[i]);
		}
		
		for (Point p : locations)
		{
			b.put((byte) (p == null ? 0 : 1));
			b.putInt(p == null ? 0 : p.x()).putInt(p == null ? 0 : p.y()).putInt(p == null ? 0 : p.z());
		}
		
		b.put((byte) (membersCanEdit ? 1 : 0));
		return b.array();
	}
	
	public static byte[] result(int id, long epoch, int outcome)
	{
		if ((id == 0) || (epoch <= 0) || (outcome < 0) || (outcome > 7))
		{
			throw new IllegalArgumentException("Invalid coordination result");
		}
		
		return ByteBuffer.allocate(RESULT_PAYLOAD).order(ByteOrder.LITTLE_ENDIAN).putInt(id).putLong(epoch).put((byte) outcome).array();
	}
}
