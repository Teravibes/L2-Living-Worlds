package org.l2jmobius.gameserver.fermata.macro;

import java.io.ByteArrayOutputStream;
import java.nio.BufferUnderflowException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;

/**
 * Revision-one bounded opaque transport. Never compiles, decompresses or evaluates source. Server bodies are built without the {@code 0xFD} envelope, which {@link FermataMacroShare} writes.
 */
public final class MacroShareWire
{
	public static final int SERVER_OPCODE = 0x000D;
	public static final int MIN_PAYLOAD_LENGTH = 2;
	public static final int MAX_BODY = 4115;
	public static final int MAX_PAYLOAD_LENGTH = MAX_BODY - 3;
	public static final int MAX_BYTES = 600 * 1024;
	public static final int MAX_CHUNK = 4096;
	public static final int LIFETIME_MS = 120_000;
	
	public static final int OFFERED = 0;
	public static final int UPLOAD = 1;
	public static final int REVIEW = 2;
	public static final int SAVED = 3;
	public static final int REJECTED = 4;
	public static final int CANCELLED = 5;
	public static final int EXPIRED = 6;
	public static final int UNAVAILABLE = 7;
	public static final int BUSY = 8;
	public static final int INVALID = 9;
	public static final int DISCONNECTED = 10;
	
	private static final int MAX_NAME = 32;
	private static final int MAX_TITLE = 160;
	
	public sealed interface Request permits Offer, Receive, Chunk, Cancel, Resolve
	{
	}
	
	public record Metadata(String title, int bytes, byte[] digest)
	{
	}
	
	public record Offer(long request, String recipient, Metadata metadata) implements Request
	{
	}
	
	public record Receive(long transfer, boolean accept) implements Request
	{
	}
	
	public record Chunk(long transfer, int offset, byte[] data) implements Request
	{
	}
	
	public record Cancel(long transfer) implements Request
	{
	}
	
	public record Resolve(long transfer, boolean saved) implements Request
	{
	}
	
	private MacroShareWire()
	{
	}
	
	/**
	 * Decodes a payload after the three-byte envelope with exact-length validation.
	 * @param payload the bytes after the envelope
	 * @return the request
	 * @throws IllegalArgumentException if the payload is malformed
	 */
	public static Request decode(byte[] payload)
	{
		final ByteBuffer in = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN);
		require((in.remaining() >= MIN_PAYLOAD_LENGTH) && (in.remaining() <= MAX_PAYLOAD_LENGTH));
		require(in.get() == 1);
		try
		{
			final Request value;
			switch (Byte.toUnsignedInt(in.get()))
			{
				case 0:
				{
					final long request = id(in);
					final String recipient = string(in, MAX_NAME);
					value = new Offer(request, recipient, metadata(in));
					break;
				}
				case 1:
				{
					final long transfer = id(in);
					value = new Receive(transfer, bool(in));
					break;
				}
				case 2:
				{
					value = chunk(in);
					break;
				}
				case 3:
				{
					value = new Cancel(id(in));
					break;
				}
				case 4:
				{
					final long transfer = id(in);
					value = new Resolve(transfer, bool(in));
					break;
				}
				default:
				{
					throw new IllegalArgumentException("Invalid macro transfer kind");
				}
			}
			
			require(!in.hasRemaining());
			return value;
		}
		catch (BufferUnderflowException e)
		{
			throw new IllegalArgumentException("Truncated macro transfer", e);
		}
	}
	
	private static long id(ByteBuffer in)
	{
		final long id = in.getLong();
		require(id > 0);
		return id;
	}
	
	private static boolean bool(ByteBuffer in)
	{
		final int value = Byte.toUnsignedInt(in.get());
		require(value <= 1);
		return value == 1;
	}
	
	private static Metadata metadata(ByteBuffer in)
	{
		final String title = string(in, MAX_TITLE);
		final int bytes = in.getInt();
		require((bytes > 0) && (bytes <= MAX_BYTES));
		final byte[] digest = new byte[32];
		in.get(digest);
		return new Metadata(title, bytes, digest);
	}
	
	private static Chunk chunk(ByteBuffer in)
	{
		final long transfer = id(in);
		final int offset = in.getInt();
		final int length = Short.toUnsignedInt(in.getShort());
		require((length > 0) && (length <= MAX_CHUNK) && (in.remaining() == length) && (offset >= 0) && (((long) offset + length) <= MAX_BYTES));
		final byte[] data = new byte[length];
		in.get(data);
		return new Chunk(transfer, offset, data);
	}
	
	private static String string(ByteBuffer in, int maximum)
	{
		final int start = in.position();
		int units = 0;
		while (in.getShort() != 0)
		{
			require(++units <= maximum);
		}
		
		final ByteBuffer bytes = in.duplicate();
		bytes.position(start).limit(start + (units * 2));
		try
		{
			final String value = StandardCharsets.UTF_16LE.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(bytes).toString();
			label(value, maximum);
			return value;
		}
		catch (CharacterCodingException e)
		{
			throw new IllegalArgumentException("Invalid macro transfer label", e);
		}
	}
	
	/**
	 * Nonblank, no control characters, within the bound.
	 * @param text the label
	 * @param maximum the bound in UTF-16 units
	 */
	private static void label(String text, int maximum)
	{
		require((text != null) && !text.isEmpty() && (text.length() <= maximum));
		require(!text.codePoints().allMatch(c -> Character.isWhitespace(c) || Character.isSpaceChar(c) || (c == 0x85)));
		require(text.codePoints().noneMatch(Character::isISOControl));
	}
	
	private static void require(boolean valid)
	{
		if (!valid)
		{
			throw new IllegalArgumentException("Invalid macro transfer");
		}
	}
	
	private static ByteArrayOutputStream begin(int kind)
	{
		final ByteArrayOutputStream out = new ByteArrayOutputStream();
		out.write(1);
		out.write(kind);
		return out;
	}
	
	private static void number(ByteArrayOutputStream out, long value, int bytes)
	{
		for (int index = 0; index < bytes; index++)
		{
			out.write(((int) (value >>> (index * 8))) & 255);
		}
	}
	
	private static void string(ByteArrayOutputStream out, String text, int maximum)
	{
		label(text, maximum);
		out.writeBytes(text.getBytes(StandardCharsets.UTF_16LE));
		out.write(0);
		out.write(0);
	}
	
	public static byte[] ready()
	{
		return begin(0).toByteArray();
	}
	
	public static byte[] offer(long transfer, int sender, String name, Metadata metadata, int expiresMs)
	{
		require((transfer > 0) && (sender > 0) && (expiresMs > 0) && (expiresMs <= LIFETIME_MS));
		require((metadata.bytes() > 0) && (metadata.bytes() <= MAX_BYTES) && (metadata.digest().length == 32));
		final ByteArrayOutputStream out = begin(1);
		number(out, transfer, 8);
		number(out, sender, 4);
		string(out, name, MAX_NAME);
		string(out, metadata.title(), MAX_TITLE);
		number(out, metadata.bytes(), 4);
		out.writeBytes(metadata.digest());
		number(out, expiresMs, 4);
		return out.toByteArray();
	}
	
	public static byte[] status(long request, long transfer, int status)
	{
		require((request >= 0) && (transfer >= 0) && (status >= 0) && (status <= DISCONNECTED));
		require((transfer > 0) || ((request > 0) && ((status == UNAVAILABLE) || (status == BUSY) || (status == INVALID))));
		final ByteArrayOutputStream out = begin(2);
		number(out, request, 8);
		number(out, transfer, 8);
		out.write(status);
		return out.toByteArray();
	}
	
	public static byte[] chunk(long transfer, int offset, byte[] data)
	{
		require((transfer > 0) && (offset >= 0) && (data.length > 0) && (data.length <= MAX_CHUNK) && (((long) offset + data.length) <= MAX_BYTES));
		final ByteArrayOutputStream out = begin(3);
		number(out, transfer, 8);
		number(out, offset, 4);
		number(out, data.length, 2);
		out.writeBytes(data);
		return out.toByteArray();
	}
}
