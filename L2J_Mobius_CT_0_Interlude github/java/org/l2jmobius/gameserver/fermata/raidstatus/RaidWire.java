package org.l2jmobius.gameserver.fermata.raidstatus;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/**
 * Canonical raid status body. It starts after the {@code 0xFD} envelope and sub-opcode, which is {@code 0x0040} plus the kind byte. Packet identities do not grant authority.
 */
public final class RaidWire
{
	public static final int BASE_OPCODE = 0x0040;
	public static final int MAX_BODY = 16_384;
	public static final int MAX_REQUEST = 160;
	public static final int MAX_INTEREST = 25;
	public static final int MAX_MEMBERS = 225;
	public static final int MAX_BATCH = 64;
	
	public static final int ACCEPTED = 0;
	public static final int CLOSED = 1;
	public static final int DENIED = 2;
	public static final int BUSY = 3;
	public static final int EXPIRED = 4;
	public static final int CHANGED = 5;
	public static final int DISABLED = 6;
	public static final int UNAVAILABLE = 7;
	
	public static final int KNOWN_HP = 1;
	public static final int KNOWN_MP = 2;
	public static final int KNOWN_CP = 4;
	public static final int DEAD = 8;
	public static final int ONLINE = 16;
	public static final int NEAR = 32;
	public static final int FAR = 64;
	public static final int PRESENT = 128;
	
	private RaidWire()
	{
	}
	
	public record Request(long token, long generation, long epoch, long revision, int operation, int[] parties, int offset, int slot, int lifetime, long sequence)
	{
		public int opcode()
		{
			return BASE_OPCODE + operation;
		}
	}
	
	public record Status(int slot, int lifetime, int hp, int mp, int cp, int flags, int age)
	{
	}
	
	public record Member(Status status, int objectId, int party, int classId, int level, String name)
	{
	}
	
	public record Party(int leader, int members, String name)
	{
	}
	
	/**
	 * @param bytes the request payload
	 * @return the validated request
	 * @throws IllegalArgumentException for any malformed request
	 */
	public static Request request(byte[] bytes)
	{
		if (bytes.length > MAX_REQUEST)
		{
			throw new IllegalArgumentException("raid request limit");
		}
		
		try
		{
			final ByteBuffer input = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
			final long token = serial(input, false);
			final long generation = serial(input, true);
			final long epoch = serial(input, true);
			final long revision = serial(input, true);
			final int operation = Byte.toUnsignedInt(input.get());
			int offset = 0;
			int slot = 0;
			int lifetime = 0;
			long sequence = 0;
			int[] parties = new int[0];
			switch (operation)
			{
				case 0:
				{
					final int count = Byte.toUnsignedInt(input.get());
					if ((count == 0) || (count > MAX_INTEREST) || (input.remaining() < (count * 4)))
					{
						throw new IllegalArgumentException("raid interests");
					}
					
					parties = new int[count];
					for (int index = 0; index < count; index++)
					{
						parties[index] = input.getInt();
						if (parties[index] < 0)
						{
							throw new IllegalArgumentException("raid index");
						}
						
						for (int previous = 0; previous < index; previous++)
						{
							if (parties[previous] == parties[index])
							{
								throw new IllegalArgumentException("duplicate raid interest");
							}
						}
					}
					break;
				}
				case 1:
				{
					break;
				}
				case 2:
				{
					sequence = serial(input, true);
					break;
				}
				case 3:
				{
					slot = Short.toUnsignedInt(input.getShort());
					lifetime = input.getInt();
					if ((slot >= MAX_MEMBERS) || (lifetime <= 0))
					{
						throw new IllegalArgumentException("raid member");
					}
					break;
				}
				case 4:
				{
					offset = input.getInt();
					if (offset < 0)
					{
						throw new IllegalArgumentException("raid cursor");
					}
					break;
				}
				default:
				{
					throw new IllegalArgumentException("raid operation");
				}
			}
			
			if (input.hasRemaining() || (((operation == 2) || (operation == 3)) && ((generation == 0) || (epoch == 0) || (revision == 0))))
			{
				throw new IllegalArgumentException("raid identity");
			}
			
			return new Request(token, generation, epoch, revision, operation, parties, offset, slot, lifetime, sequence);
		}
		catch (BufferUnderflowException e)
		{
			throw new IllegalArgumentException("truncated raid request", e);
		}
	}
	
	private static long serial(ByteBuffer input, boolean allowZero)
	{
		final long value = input.getLong();
		if ((value < 0) || ((value == 0) && !allowZero))
		{
			throw new IllegalArgumentException("raid serial");
		}
		
		return value;
	}
	
	private static ByteBuffer body(long token, long generation, long epoch, long revision, int kind, int capacity)
	{
		if (capacity > MAX_BODY)
		{
			throw new IllegalArgumentException("raid body limit");
		}
		
		return ByteBuffer.allocate(capacity).order(ByteOrder.LITTLE_ENDIAN).putLong(token).putLong(generation).putLong(epoch).putLong(revision).put((byte) kind);
	}
	
	private static byte[] finish(ByteBuffer output)
	{
		return Arrays.copyOf(output.array(), output.position());
	}
	
	private static void text(ByteBuffer output, String text)
	{
		final byte[] utf = text.getBytes(StandardCharsets.UTF_8);
		if (text.isEmpty() || (text.length() > 16) || (utf.length > 48) || text.chars().anyMatch(Character::isISOControl))
		{
			throw new IllegalArgumentException("raid name");
		}
		
		output.put((byte) utf.length).put(utf);
	}
	
	private static void status(ByteBuffer output, Status status)
	{
		output.putShort((short) status.slot()).putInt(status.lifetime()).putShort((short) status.hp()).putShort((short) status.mp()).putShort((short) status.cp()).putShort((short) status.flags()).putShort((short) status.age());
	}
	
	public static byte[] result(long token, long generation, long epoch, long revision, int kind, int reason)
	{
		return finish(body(token, generation, epoch, revision, kind, 34).put((byte) reason));
	}
	
	public static byte[] roster(long token, long epoch, long revision, int offset, int total, int members, String owner, int routing, List<Party> parties)
	{
		if (parties.size() > 256)
		{
			throw new IllegalArgumentException("raid roster bound");
		}
		
		final ByteBuffer output = body(token, 0, epoch, revision, 1, 97 + (54 * parties.size())).putInt(offset).putInt(total).putInt(members);
		text(output, owner);
		output.put((byte) routing).putShort((short) parties.size());
		for (Party party : parties)
		{
			output.putInt(party.leader()).put((byte) party.members());
			text(output, party.name());
		}
		
		return finish(output);
	}
	
	public static byte[] baseline(long token, long generation, long epoch, long revision, long sequence, int offset, List<Member> members)
	{
		final int count = Math.min(MAX_BATCH, members.size() - offset);
		final ByteBuffer output = body(token, generation, epoch, revision, 2, 47 + (79 * count)).putLong(sequence).putShort((short) offset).putShort((short) members.size()).putShort((short) count);
		for (int index = offset; index < (offset + count); index++)
		{
			final Member member = members.get(index);
			status(output, member.status());
			output.putInt(member.objectId()).putInt(member.party()).putInt(member.classId()).putShort((short) member.level());
			text(output, member.name());
		}
		
		return finish(output);
	}
	
	public static byte[] delta(long token, long generation, long epoch, long revision, long sequence, List<Status> rows)
	{
		if (rows.size() > MAX_MEMBERS)
		{
			throw new IllegalArgumentException("raid status bound");
		}
		
		final ByteBuffer output = body(token, generation, epoch, revision, 3, 43 + (16 * rows.size())).putLong(sequence).putShort((short) rows.size());
		for (Status row : rows)
		{
			status(output, row);
		}
		
		return finish(output);
	}
	
	public static byte[] heartbeat(long token, long generation, long epoch, long revision, long sequence)
	{
		return finish(body(token, generation, epoch, revision, 4, 43).putLong(sequence).putShort((short) 0));
	}
}
