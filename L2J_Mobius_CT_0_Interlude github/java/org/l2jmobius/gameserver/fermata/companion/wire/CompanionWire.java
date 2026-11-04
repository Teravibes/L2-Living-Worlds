package org.l2jmobius.gameserver.fermata.companion.wire;

import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.CharBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionOp;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionReason;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionRequest;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionState;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionViews;

/**
 * The canonical companion body of the 0xFD:0x0060 envelope. Layouts and bounds mirror the client codec
 * exactly. Every decoding or encoding failure throws
 * {@link IllegalArgumentException}; a refused body never becomes an operation or reaches the wire.
 */
public final class CompanionWire
{
	/** Sub-opcode after the 0xFD envelope, both directions. */
	public static final int OPCODE = 0x0060;

	public static final int REQUEST_HEADER = 8;
	/** Release with a 48-byte confirmation name: 17 + 48. */
	public static final int MAX_REQUEST = 65;
	public static final int MIN_REPLY = 11;
	public static final int MAX_REPLY = 512;
	public static final int MAX_NAME = 48;
	public static final int MAX_ENTRIES = 3;
	public static final int MAX_ABILITIES = 3;
	public static final int FAMILIES = 33;
	public static final int NO_FAMILY = 0xFFFF;
	public static final int MAX_REGION = 8;
	public static final int TRAIT_MASK = 0x0F;

	public static final int FLAG_CTRL = 1;
	public static final int FLAG_SHIFT = 2;
	public static final int ROSTER_TAMER = 1;
	public static final int ROSTER_DORMANT = 2;

	public static final int KIND_ROSTER = 1;
	public static final int KIND_INSPECT = 2;
	public static final int KIND_RESULT = 3;
	public static final int KIND_ABILITIES = 4;

	private static final long U32 = 0xFFFF_FFFFL;

	/**
	 * One decoded reply: exactly one view is set. Used to validate bodies before they are sent and by the vector tests.
	 * @param opId : The request's op_id, or 0 for a push.
	 */
	public record Reply(long opId, CompanionViews.Roster roster, CompanionViews.Inspect inspect, CompanionViews.Result result, CompanionViews.Abilities abilities)
	{
	}

	private CompanionWire()
	{
	}

	private static void check(boolean condition, String what)
	{
		if (!condition)
		{
			throw new IllegalArgumentException("companion " + what);
		}
	}

	private static boolean u32(long value)
	{
		return value >= 0 && value <= U32;
	}

	/** Remaining durations saturate to the unsigned 32-bit range: a negative remainder is expired. */
	private static int remaining(long ms)
	{
		return (int) Math.max(0, Math.min(U32, ms));
	}

	private static String readName(ByteBuffer b)
	{
		final int length = Byte.toUnsignedInt(b.get());
		check(length >= 1 && length <= MAX_NAME, "name length");
		final byte[] bytes = new byte[length];
		b.get(bytes);
		final String name;
		try
		{
			name = StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString();
		}
		catch (CharacterCodingException e)
		{
			throw new IllegalArgumentException("companion name encoding");
		}
		check(name.indexOf('\0') < 0, "name NUL");
		return name;
	}

	/** @return the strict UTF-8 bytes of a 1-48 byte name without NUL. */
	private static byte[] nameBytes(String name)
	{
		check(name != null && name.indexOf('\0') < 0, "name");
		final ByteBuffer encoded;
		try
		{
			encoded = StandardCharsets.UTF_8.newEncoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).encode(CharBuffer.wrap(name));
		}
		catch (CharacterCodingException e)
		{
			throw new IllegalArgumentException("companion name encoding");
		}
		final byte[] bytes = new byte[encoded.remaining()];
		encoded.get(bytes);
		check(bytes.length >= 1 && bytes.length <= MAX_NAME, "name length");
		return bytes;
	}

	/**
	 * Decode one exact request body. Any other length, op, flag, reserved word or value bound is a protocol error.
	 * @param bytes : The semantic body without any envelope.
	 * @return the request.
	 */
	public static CompanionRequest request(byte[] bytes)
	{
		check(bytes != null && bytes.length >= REQUEST_HEADER && bytes.length <= MAX_REQUEST, "request length");
		final ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
		try
		{
			final long opId = Integer.toUnsignedLong(b.getInt());
			final CompanionOp op = CompanionOp.fromId(Byte.toUnsignedInt(b.get()));
			final int flags = Byte.toUnsignedInt(b.get());
			final int reserved = Short.toUnsignedInt(b.getShort());
			check(opId != 0, "op_id");
			check(op != null, "op");
			check(reserved == 0, "reserved");
			check(op == CompanionOp.ABILITY ? (flags & ~(FLAG_CTRL | FLAG_SHIFT)) == 0 : flags == 0, "flags");
			final CompanionRequest request = switch (op)
			{
				case ROSTER -> new CompanionRequest(opId, op, false, false, 0, 0, null, 0, 0, 0, 0);
				case CALL ->
				{
					final int capture = b.getInt();
					final long revision = Integer.toUnsignedLong(b.getInt());
					check(capture > 0, "capture");
					yield new CompanionRequest(opId, op, false, false, capture, revision, null, 0, 0, 0, 0);
				}
				case DISMISS ->
				{
					final int capture = b.getInt();
					check(capture > 0, "capture");
					yield new CompanionRequest(opId, op, false, false, capture, 0, null, 0, 0, 0, 0);
				}
				case RELEASE ->
				{
					final int capture = b.getInt();
					final long revision = Integer.toUnsignedLong(b.getInt());
					final String name = readName(b);
					check(capture > 0, "capture");
					yield new CompanionRequest(opId, op, false, false, capture, revision, name, 0, 0, 0, 0);
				}
				case ABILITY ->
				{
					final int skill = b.getInt(), pet = b.getInt(), target = b.getInt();
					check(skill > 0 && pet > 0 && target >= 0, "ability");
					yield new CompanionRequest(opId, op, (flags & FLAG_CTRL) != 0, (flags & FLAG_SHIFT) != 0, 0, 0, null, skill, pet, target, 0);
				}
				case FEED ->
				{
					final int capture = b.getInt(), item = b.getInt();
					check(capture > 0 && item > 0, "feed");
					yield new CompanionRequest(opId, op, false, false, capture, 0, null, 0, 0, 0, item);
				}
			};
			check(!b.hasRemaining(), "request trailing bytes");
			return request;
		}
		catch (BufferUnderflowException e)
		{
			throw new IllegalArgumentException("companion request truncated");
		}
	}

	/**
	 * Applies the retail pet-order rule: every operation except the Roster read clears the requester's spawn protection.
	 * @param request : A decoded request, or null after a refused body.
	 * @return whether running it clears spawn protection.
	 */
	public static boolean clearsSpawnProtection(CompanionRequest request)
	{
		return request != null && request.op() != CompanionOp.ROSTER;
	}

	/** @return whether the payload is one exact, valid request; the buffer position is unchanged. */
	public static boolean valid(ByteBuffer payload)
	{
		if (payload == null || payload.remaining() < REQUEST_HEADER || payload.remaining() > MAX_REQUEST)
		{
			return false;
		}
		final byte[] bytes = new byte[payload.remaining()];
		payload.duplicate().get(bytes);
		try
		{
			request(bytes);
			return true;
		}
		catch (IllegalArgumentException e)
		{
			return false;
		}
	}

	/**
	 * Encode a request (the client's direction); used by the vector tests to prove both codecs agree.
	 * @param request : The request.
	 * @return the canonical body.
	 */
	public static byte[] encodeRequest(CompanionRequest request)
	{
		check(request != null && request.op() != null && request.opId() != 0 && u32(request.opId()), "request");
		final ByteBuffer b = ByteBuffer.allocate(MAX_REQUEST).order(ByteOrder.LITTLE_ENDIAN);
		b.putInt((int) request.opId()).put((byte) request.op().id());
		b.put((byte) (request.op() == CompanionOp.ABILITY ? (request.ctrl() ? FLAG_CTRL : 0) | (request.shift() ? FLAG_SHIFT : 0) : 0)).putShort((short) 0);
		switch (request.op())
		{
			case ROSTER ->
			{
			}
			case CALL -> b.putInt(request.captureId()).putInt((int) request.rosterRevision());
			case DISMISS -> b.putInt(request.captureId());
			case RELEASE ->
			{
				final byte[] name = nameBytes(request.confirmName());
				b.putInt(request.captureId()).putInt((int) request.rosterRevision()).put((byte) name.length).put(name);
			}
			case ABILITY -> b.putInt(request.skillId()).putInt(request.petObjectId()).putInt(request.targetObjectId());
			case FEED -> b.putInt(request.captureId()).putInt(request.itemObjectId());
		}
		if (request.op() == CompanionOp.CALL || request.op() == CompanionOp.RELEASE)
		{
			check(u32(request.rosterRevision()), "roster revision");
		}
		final byte[] bytes = new byte[b.position()];
		b.flip().get(bytes);
		request(bytes);
		return bytes;
	}

	/**
	 * @param opId : The request's op_id, or 0 for a push.
	 * @param roster : The whole roster.
	 * @return the validated body.
	 */
	public static byte[] roster(long opId, CompanionViews.Roster roster)
	{
		check(u32(opId) && roster != null && roster.entries() != null, "roster");
		final List<CompanionViews.Entry> entries = roster.entries();
		check(entries.size() <= MAX_ENTRIES, "roster count");
		check(u32(roster.revision()), "roster revision");
		check(roster.activeCaptureId() >= 0 && roster.activePetObjectId() >= 0, "roster active");
		final ByteBuffer b = ByteBuffer.allocate(MAX_REPLY).order(ByteOrder.LITTLE_ENDIAN);
		b.putInt((int) opId).put((byte) KIND_ROSTER).putInt((int) roster.revision());
		b.put((byte) ((roster.tamer() ? ROSTER_TAMER : 0) | (roster.dormant() ? ROSTER_DORMANT : 0)));
		b.putInt(remaining(roster.captureCooldownMs())).putInt(remaining(roster.callCooldownMs()));
		b.putInt(roster.activeCaptureId()).putInt(roster.activePetObjectId()).put((byte) entries.size());
		boolean activeFound = roster.activeCaptureId() == 0;
		for (int i = 0; i < entries.size(); i++)
		{
			final CompanionViews.Entry e = entries.get(i);
			check(e != null && e.state() != null && e.state() != CompanionState.RELEASED && e.rolls() != null && e.rolls().length == 6, "entry");
			check(e.captureId() > 0 && e.slot() >= 1 && e.slot() <= MAX_ENTRIES && e.appearanceNpcId() > 0, "entry identity");
			check(e.familyId() >= 0 && e.familyId() < FAMILIES && e.level() >= 1 && e.level() <= 255, "entry family or level");
			check(e.curHp() >= 0 && e.maxHp() >= 0 && e.curMp() >= 0 && e.maxMp() >= 0, "entry resources");
			check(e.traitMask() >= 0 && (e.traitMask() & ~TRAIT_MASK) == 0 && e.regionId() >= 0 && e.regionId() <= MAX_REGION, "entry traits");
			check(e.foodPercent() >= 0 && e.foodPercent() <= 100 && u32(e.capturedUnixSeconds()), "entry food or capture time");
			for (int j = 0; j < i; j++)
			{
				check(entries.get(j).captureId() != e.captureId() && entries.get(j).slot() != e.slot(), "entry duplicate");
			}
			activeFound |= e.captureId() == roster.activeCaptureId();
			final byte[] name = nameBytes(e.name());
			b.putInt(e.captureId()).put((byte) e.slot()).putInt(e.appearanceNpcId()).putShort((short) e.familyId());
			b.put((byte) e.level()).put((byte) e.state().id());
			b.putInt(e.curHp()).putInt(e.maxHp()).putInt(e.curMp()).putInt(e.maxMp()).put(e.rolls());
			b.put((byte) e.traitMask()).put((byte) e.regionId()).putInt(remaining(e.woundedMs())).put((byte) e.foodPercent());
			b.putInt((int) e.capturedUnixSeconds()).put((byte) name.length).put(name);
		}
		check(activeFound, "roster active capture");
		return finish(b);
	}

	/**
	 * @param opId : 0 for the Beast Lore push.
	 * @param inspect : The inspection.
	 * @return the validated body.
	 */
	public static byte[] inspect(long opId, CompanionViews.Inspect inspect)
	{
		check(u32(opId) && inspect != null && inspect.verdict() != null, "inspect");
		check(inspect.targetObjectId() > 0 && inspect.npcId() >= 0, "inspect target");
		check(inspect.familyId() == NO_FAMILY || inspect.familyId() >= 0 && inspect.familyId() < FAMILIES, "inspect family");
		check(inspect.level() >= 0 && inspect.level() <= 255 && inspect.minTamerLevel() >= 0 && inspect.minTamerLevel() <= 255, "inspect level");
		final ByteBuffer b = ByteBuffer.allocate(18).order(ByteOrder.LITTLE_ENDIAN);
		b.putInt((int) opId).put((byte) KIND_INSPECT).putInt(inspect.targetObjectId()).putInt(inspect.npcId()).putShort((short) inspect.familyId());
		b.put((byte) inspect.level()).put((byte) inspect.verdict().id()).put((byte) inspect.minTamerLevel());
		return finish(b);
	}

	/**
	 * @param result : The outcome; its opId is the reply's op_id.
	 * @return the validated body.
	 */
	public static byte[] result(CompanionViews.Result result)
	{
		check(result != null && result.op() != null && result.reason() != null && u32(result.opId()), "result");
		check(result.captureId() >= 0, "result capture");
		final ByteBuffer b = ByteBuffer.allocate(MIN_REPLY).order(ByteOrder.LITTLE_ENDIAN);
		b.putInt((int) result.opId()).put((byte) KIND_RESULT).put((byte) result.op().id()).put((byte) result.reason().id()).putInt(result.captureId());
		return finish(b);
	}

	/**
	 * @param opId : 0 for a push.
	 * @param abilities : The active companion's abilities.
	 * @return the validated body.
	 */
	public static byte[] abilities(long opId, CompanionViews.Abilities abilities)
	{
		check(u32(opId) && abilities != null && abilities.abilities() != null, "abilities");
		final List<CompanionViews.Ability> list = abilities.abilities();
		check(list.size() <= MAX_ABILITIES, "abilities count");
		check(abilities.petObjectId() >= 0 && abilities.captureId() >= 0, "abilities owner");
		final ByteBuffer b = ByteBuffer.allocate(14 + 11 * MAX_ABILITIES).order(ByteOrder.LITTLE_ENDIAN);
		b.putInt((int) opId).put((byte) KIND_ABILITIES).putInt(abilities.petObjectId()).putInt(abilities.captureId()).put((byte) list.size());
		for (int i = 0; i < list.size(); i++)
		{
			final CompanionViews.Ability a = list.get(i);
			check(a != null && a.skillId() > 0 && a.mpCost() >= 0 && a.mpCost() <= 0xFFFF, "ability");
			for (int j = 0; j < i; j++)
			{
				check(list.get(j).skillId() != a.skillId(), "ability duplicate");
			}
			b.putInt(a.skillId()).put((byte) (a.passive() ? 1 : 0)).putInt(remaining(a.cooldownMs())).putShort((short) a.mpCost());
		}
		return finish(b);
	}

	private static byte[] finish(ByteBuffer b)
	{
		final byte[] bytes = new byte[b.position()];
		b.flip().get(bytes);
		check(bytes.length >= MIN_REPLY && bytes.length <= MAX_REPLY, "reply length");
		return bytes;
	}

	/**
	 * Decode one exact reply body with the client's rules.
	 * @param bytes : The semantic body.
	 * @return the reply.
	 */
	public static Reply decodeReply(byte[] bytes)
	{
		check(bytes != null && bytes.length >= MIN_REPLY && bytes.length <= MAX_REPLY, "reply length");
		final ByteBuffer b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
		try
		{
			final long opId = Integer.toUnsignedLong(b.getInt());
			final Reply reply = switch (Byte.toUnsignedInt(b.get()))
			{
				case KIND_ROSTER ->
				{
					final long revision = Integer.toUnsignedLong(b.getInt());
					final int flags = Byte.toUnsignedInt(b.get());
					check((flags & ~(ROSTER_TAMER | ROSTER_DORMANT)) == 0, "roster flags");
					final long captureCooldown = Integer.toUnsignedLong(b.getInt()), callCooldown = Integer.toUnsignedLong(b.getInt());
					final int active = b.getInt(), pet = b.getInt(), count = Byte.toUnsignedInt(b.get());
					check(count <= MAX_ENTRIES, "roster count");
					final List<CompanionViews.Entry> entries = new ArrayList<>(count);
					for (int i = 0; i < count; i++)
					{
						final int capture = b.getInt(), slot = Byte.toUnsignedInt(b.get()), npc = b.getInt(), family = Short.toUnsignedInt(b.getShort());
						final int level = Byte.toUnsignedInt(b.get());
						final CompanionState state = CompanionState.fromId(Byte.toUnsignedInt(b.get()));
						check(state != null && state != CompanionState.RELEASED, "entry state");
						final int hp = b.getInt(), maxHp = b.getInt(), mp = b.getInt(), maxMp = b.getInt();
						final byte[] rolls = new byte[6];
						b.get(rolls);
						final int traits = Byte.toUnsignedInt(b.get()), region = Byte.toUnsignedInt(b.get());
						final long wounded = Integer.toUnsignedLong(b.getInt());
						final int food = Byte.toUnsignedInt(b.get());
						final long captured = Integer.toUnsignedLong(b.getInt());
						entries.add(new CompanionViews.Entry(capture, slot, npc, family, level, state, hp, maxHp, mp, maxMp, rolls, traits, region, wounded, food, captured, readName(b)));
					}
					yield new Reply(opId, new CompanionViews.Roster(revision, (flags & ROSTER_TAMER) != 0, (flags & ROSTER_DORMANT) != 0, captureCooldown, callCooldown, active, pet, entries), null, null, null);
				}
				case KIND_INSPECT ->
				{
					final int target = b.getInt(), npc = b.getInt(), family = Short.toUnsignedInt(b.getShort()), level = Byte.toUnsignedInt(b.get());
					final CompanionReason verdict = CompanionReason.fromId(Byte.toUnsignedInt(b.get()));
					check(verdict != null, "inspect verdict");
					yield new Reply(opId, null, new CompanionViews.Inspect(target, npc, family, level, verdict, Byte.toUnsignedInt(b.get())), null, null);
				}
				case KIND_RESULT ->
				{
					final CompanionOp op = CompanionOp.fromId(Byte.toUnsignedInt(b.get()));
					final CompanionReason reason = CompanionReason.fromId(Byte.toUnsignedInt(b.get()));
					check(op != null && reason != null, "result");
					yield new Reply(opId, null, null, new CompanionViews.Result(opId, op, reason, b.getInt()), null);
				}
				case KIND_ABILITIES ->
				{
					final int pet = b.getInt(), capture = b.getInt(), count = Byte.toUnsignedInt(b.get());
					check(count <= MAX_ABILITIES, "abilities count");
					final List<CompanionViews.Ability> list = new ArrayList<>(count);
					for (int i = 0; i < count; i++)
					{
						final int skill = b.getInt(), kind = Byte.toUnsignedInt(b.get());
						check(kind <= 1, "ability kind");
						list.add(new CompanionViews.Ability(skill, kind == 1, Integer.toUnsignedLong(b.getInt()), Short.toUnsignedInt(b.getShort())));
					}
					yield new Reply(opId, null, null, null, new CompanionViews.Abilities(pet, capture, list));
				}
				default -> throw new IllegalArgumentException("companion reply kind");
			};
			check(!b.hasRemaining(), "reply trailing bytes");
			// Re-encoding applies every remaining value bound and proves the body is canonical.
			final byte[] canonical = encodeReply(reply);
			check(java.util.Arrays.equals(canonical, bytes), "reply not canonical");
			return reply;
		}
		catch (BufferUnderflowException e)
		{
			throw new IllegalArgumentException("companion reply truncated");
		}
	}

	/**
	 * @param reply : A decoded reply.
	 * @return its canonical body.
	 */
	public static byte[] encodeReply(Reply reply)
	{
		check(reply != null, "reply");
		if (reply.roster() != null)
		{
			return roster(reply.opId(), reply.roster());
		}
		if (reply.inspect() != null)
		{
			return inspect(reply.opId(), reply.inspect());
		}
		if (reply.result() != null)
		{
			return result(reply.result());
		}
		check(reply.abilities() != null, "reply view");
		return abilities(reply.opId(), reply.abilities());
	}

	/**
	 * Validate a complete reply body before it is sent.
	 * @param bytes : The semantic body.
	 */
	public static void validateReply(byte[] bytes)
	{
		decodeReply(bytes);
	}
}
