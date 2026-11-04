package org.l2jmobius.gameserver.fermata.combatmeter;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/** Revision-two normalized telemetry encoder. Runs on the scope worker, never an HP commit.
 * The primitive capture layout is documented in combat-meter-protocol.md. Metadata snapshots
 * are immutable and resolved here; names and byte encoding never run in the gameplay hook.
 * No capability may be enabled until the authorized scope/router and capture audit are complete.
 */
public final class TelemetryBatch
{
	/** Revision two adds result origin, causal parent and pre-transfer resolved amounts. */
	public static final int REVISION = 2;
	public static final int MAX_RECORDS = 256;
	public static final int MAX_BYTES = 24 * 1024;
	public static final int HEADER_BYTES = 23;
	
	public record Actor(long id, int objectId, long lifetime, long owner, int role, int classId, boolean initiallyDead, String name)
	{
	}
	
	public record Ability(int id, int skillId, int level, String name)
	{
	}
	
	public interface Metadata
	{
		Actor actor(long id);
		Ability ability(int id);
	}
	
	private TelemetryBatch()
	{
	}
	
	/** Owns only the returned bounded packet bytes. Input is a drained ready prefix, not a
	 * snapshot of reservations. A rejected batch must close coverage rather than be skipped. */
	public static byte[] encode(long request, long epoch, long[] records, int count, Metadata metadata)
	{
		require(request > 0 && epoch > 0 && count > 0 && count <= MAX_RECORDS);
		require(count <= records.length / CaptureQueue.FIELDS);
		final long first = CaptureQueue.sequence(records[0]);
		require(first > 0 && first + count - 1 <= CaptureQueue.MAX_SEQUENCE);
		final ByteBuffer out = ByteBuffer.allocate(MAX_BYTES).order(ByteOrder.LITTLE_ENDIAN);
		out.put((byte) REVISION).putLong(request).putLong(epoch).putInt((int) first).putShort((short) count);
		long previousTime = 0;
		for (int index = 0; index < count; index++)
		{
			final int offset = index * CaptureQueue.FIELDS;
			final long token = records[offset];
			final long time = CaptureQueue.timestamp(token);
			require(token > 0 && CaptureQueue.sequence(token) == first + index && time >= previousTime && time <= CaptureQueue.MAX_ELAPSED_MS);
			previousTime = time;
			final long kind = records[offset + 1];
			final int tag = (int) (kind & 0xff);
			out.put((byte) tag).putInt((int) time);
			final long a = records[offset + 2], b = records[offset + 3], c = records[offset + 4];
			switch (tag)
			{
				case 0 -> actor(out, metadata.actor(a), a);
				case 1 -> ability(out, metadata.ability(integer(a)), integer(a));
				case 2 ->
				{
					final int known = (int) ((kind >>> 8) & 0xff);
					final int flags = (int) ((kind >>> 16) & 0xff);
					final int origin = (int) ((kind >>> 24) & 0xff);
					final int fields = (int) ((kind >>> 32) & 0xff);
					final long parent = records[offset + 5], resolved = records[offset + 6];
					outcome(known, flags);
					// Transfer, life steal and environment only describe committed leaves.
					require(origin <= 7 && origin != 3 && origin != 4 && origin != 7 && (fields & ~3) == 0);
					require((fields & 1) == 0 || (parent > 0 && parent < first + index));
					require((fields & 1) != 0 || parent == 0);
					require((fields & 2) == 0 || ((flags & 1) != 0 && resolved >= 0));
					out.putLong(a).putLong(b).putInt(integer(c)).put((byte) known).put((byte) flags).put((byte) origin).put((byte) fields);
					if ((fields & 1) != 0)
					{
						out.putInt((int) parent);
					}
					if ((fields & 2) != 0)
					{
						out.putLong(resolved);
					}
				}
				case 3 -> health(out, records, offset, kind, first + index);
				case 4 -> out.putLong(a).putInt(integer(c));
				case 5 ->
				{
					require(c >= 0 && c < first + index);
					out.putLong(a).putLong(b).putInt(unsigned(c));
				}
				case 6 -> out.putLong(a);
				case 7 ->
				{
					require(a >= 0 && a <= 65535);
					out.putShort((short) a);
				}
				case 8 ->
				{
				}
				case 9 ->
				{
					require(a >= 0 && a <= 14);
					out.put((byte) a);
				}
				case 10 ->
				{
					require(a >= 0 && a <= 7);
					out.put((byte) a);
				}
				default -> throw new IllegalArgumentException("Unknown combat observation");
			}
		}
		return Arrays.copyOf(out.array(), out.position());
	}
	
	static void actor(ByteBuffer out, Actor actor, long expected)
	{
		require(actor != null && actor.id == expected && actor.id > 0 && actor.lifetime > 0 && actor.role >= 0 && actor.role <= 2 && (actor.role == 1) == (actor.owner > 0) && actor.owner >= 0 && actor.classId >= -1 && actor.classId < 65535);
		out.putLong(actor.id).putInt(actor.objectId).putLong(actor.lifetime).putLong(actor.owner).put((byte) actor.role).putShort((short) actor.classId).put((byte) (actor.initiallyDead ? 1 : 0));
		name(out, actor.name);
	}
	
	static void ability(ByteBuffer out, Ability ability, int expected)
	{
		require(ability != null && ability.id == expected && ability.id > 0 && ability.level >= 0 && ability.level <= 65535);
		out.putInt(ability.id).putInt(ability.skillId).putShort((short) ability.level);
		name(out, ability.name);
	}
	
	private static void health(ByteBuffer out, long[] rows, int offset, long kind, long sequence)
	{
		final int category = (int) ((kind >>> 8) & 0xff);
		final int flags = (int) ((kind >>> 16) & 0xff);
		final int known = (int) ((kind >>> 24) & 0xff);
		final int outcome = (int) ((kind >>> 32) & 0xff);
		final int origin = (int) ((kind >>> 40) & 0xff);
		final long source = rows[offset + 2], target = rows[offset + 3], packed = rows[offset + 4];
		final long applied = rows[offset + 5], after = rows[offset + 6];
		final long requested = rows[offset + 7], waste = rows[offset + 8], cause = packed >>> 32;
		require(category >= 0 && category <= 6 && (flags & ~63) == 0 && target > 0 && source >= 0);
		require(applied >= 0 && after >= 0);
		require(category != 0 || (flags & 3) == 0);
		require(category != 1 || ((flags & 1) != 0 && (applied == 0 || (flags & 2) != 0)));
		require(category == 1 || (flags & 2) == 0);
		require((flags & 4) == 0 || (flags & 16) == 0);
		require((flags & 8) == 0 || requested >= 0);
		if ((flags & 16) != 0)
		{
			require(category <= 1 && (flags & 8) != 0 && waste >= 0 && applied <= Long.MAX_VALUE - waste && requested == applied + waste);
		}
		require((flags & 32) == 0 || (cause > 0 && cause < sequence));
		require(origin <= 7);
		require(origin == 0 || ((origin == 1 || origin == 5) && category <= 1) || ((origin == 2 || origin == 3 || origin == 6) && category == 0) || (origin == 4 && category == 1) || (origin == 7 && category == 0 && source == 0));
		outcome(known, outcome);
		out.putLong(source).putLong(target).putInt((int) packed).put((byte) category).put((byte) flags).put((byte) known).put((byte) outcome).put((byte) origin).putLong(applied).putLong(after);
		if ((flags & 8) != 0)
		{
			out.putLong(requested);
		}
		if ((flags & 16) != 0)
		{
			out.putLong(waste);
		}
		if ((flags & 32) != 0)
		{
			out.putInt((int) cause);
		}
	}
	
	private static void outcome(int known, int flags)
	{
		require((known & ~63) == 0 && (flags & ~known) == 0);
		require((flags & 1) == 0 || (flags & (4 | 32)) == 0);
		require((flags & 2) == 0 || (flags & 4) == 0);
	}
	
	private static void name(ByteBuffer out, String name)
	{
		require(name != null && !name.isBlank() && name.codePointCount(0, name.length()) <= 80 && name.codePoints().noneMatch(Character::isISOControl));
		// Reject unpaired UTF-16 surrogates instead of silently replacing them during UTF-8 encoding.
		for (int index = 0; index < name.length(); index++)
		{
			final char value = name.charAt(index);
			if (Character.isHighSurrogate(value))
			{
				require(++index < name.length() && Character.isLowSurrogate(name.charAt(index)));
			}
			else
			{
				require(!Character.isLowSurrogate(value));
			}
		}
		final byte[] utf8 = name.getBytes(StandardCharsets.UTF_8);
		require(utf8.length <= 320);
		out.putShort((short) utf8.length).put(utf8);
	}
	
	private static int integer(long value)
	{
		require(value >= 0 && value <= Integer.MAX_VALUE);
		return (int) value;
	}
	
	private static int unsigned(long value)
	{
		require(value >= 0 && value <= CaptureQueue.MAX_SEQUENCE);
		return (int) value;
	}
	
	private static void require(boolean condition)
	{
		if (!condition)
		{
			throw new IllegalArgumentException("Invalid combat telemetry batch");
		}
	}
}
