package org.l2jmobius.gameserver.fermata.combatmeter;

import static org.l2jmobius.gameserver.fermata.combatmeter.ReportInput.require;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;

/** Report-transfer revision one. This is distinct from recording and typed-chat negotiation.
 * Callers admit the authenticated session and reserve inbound credits before retaining bytes.
 * Chunks borrow the already bounded request buffer; only the worker copies accepted progress. */
public final class SharedReportWire
{
	public static final int CAPABILITY = org.l2jmobius.gameserver.fermata.FermataProtocol.COMBAT_REPORT_SHARING, OPCODE = 0x0102, CHUNK_BYTES = 16 * 1024, MAX_FRAME_BYTES = CHUNK_BYTES + 14;
	static final int BEGIN = 0, CHUNK = 1, FINISH = 2, CANCEL = 3, FETCH = 4, NEXT = 5;
	static final int UNSUPPORTED = 0, INVALID = 1, BUSY = 2, FULL = 3, RATE_LIMITED = 4, EXPIRED = 5, UNAVAILABLE = 6, STORAGE = 7, CANCELED = 8;
	
	public record Request(long nonce, int kind, byte[] server, byte[] digest, String handle, int total, String label, int offset, ByteBuffer chunk)
	{
	}
	
	private SharedReportWire()
	{
	}
	
	public static Request request(ByteBuffer input)
	{
		require(input != null && input.remaining() >= 10 && input.remaining() <= MAX_FRAME_BYTES);
		ByteBuffer in = input.asReadOnlyBuffer().order(ByteOrder.LITTLE_ENDIAN);
		try
		{
			require(in.get() == 1);
			int kind = in.get() & 255;
			long nonce = in.getLong();
			require(nonce > 0);
			byte[] server = null, digest = null;
			String handle = null, label = null;
			int total = 0, offset = 0;
			ByteBuffer chunk = null;
			switch (kind)
			{
				case BEGIN ->
				{
					server = bytes(in, 16);
					server(server);
					digest = bytes(in, 32);
					total = in.getInt();
					length(total);
					label = name(in);
				}
				case CHUNK ->
				{
					offset = in.getInt();
					offset(offset);
					require(in.hasRemaining() && in.remaining() <= CHUNK_BYTES && in.remaining() <= ReportInput.MAX_BYTES - offset);
					chunk = in.slice().asReadOnlyBuffer();
					in.position(in.limit());
				}
				case FINISH, CANCEL ->
				{
				}
				case FETCH ->
				{
					server = bytes(in, 16);
					server(server);
					handle = HexFormat.of().formatHex(bytes(in, 16));
				}
				case NEXT ->
				{
					offset = in.getInt();
					offset(offset);
				}
				default -> throw new ReportInput.Invalid();
			}
			require(!in.hasRemaining());
			return new Request(nonce, kind, server, digest, handle, total, label, offset, chunk);
		}
		catch (RuntimeException invalid)
		{
			throw new ReportInput.Invalid();
		}
	}
	
	private static byte[] bytes(ByteBuffer in, int count)
	{
		require(in.remaining() >= count);
		byte[] value = new byte[count];
		in.get(value);
		return value;
	}
	
	private static String name(ByteBuffer in)
	{
		int size = in.getShort() & 65535;
		require(size > 0 && size <= 320);
		byte[] bytes = bytes(in, size);
		String value = new String(bytes, StandardCharsets.UTF_8);
		require(Arrays.equals(bytes, value.getBytes(StandardCharsets.UTF_8)) && SharedReports.validLabel(value));
		return value;
	}
	
	private static void server(byte[] server)
	{
		require(!Arrays.equals(server, new byte[16]));
	}
	
	private static void length(int total)
	{
		require(total > 0 && total <= ReportInput.MAX_BYTES);
	}
	
	private static void offset(int offset)
	{
		require(offset >= 0 && offset < ReportInput.MAX_BYTES && offset % CHUNK_BYTES == 0);
	}
	
	private static ByteBuffer writer(long nonce, int kind, int size)
	{
		require(nonce > 0 && size >= 10 && size <= MAX_FRAME_BYTES);
		return ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN).put((byte) 1).put((byte) kind).putLong(nonce);
	}
	
	static byte[] ready(long nonce)
	{
		return writer(nonce, 0, 10).array();
	}
	
	static byte[] progress(long nonce, int offset)
	{
		require(offset >= 0 && offset <= ReportInput.MAX_BYTES);
		return writer(nonce, 1, 14).putInt(offset).array();
	}
	
	static byte[] failure(long nonce, int reason)
	{
		require(reason >= 0 && reason <= 8);
		return writer(nonce, 5, 11).put((byte) reason).array();
	}
	
	static byte[] publication(long nonce, SharedReports.Metadata metadata, boolean download)
	{
		byte[] publisher = metadata.publisher().name().getBytes(StandardCharsets.UTF_8), label = metadata.label().getBytes(StandardCharsets.UTF_8);
		require(publisher.length <= 320 && label.length <= 320 && SharedReports.validLabel(metadata.publisher().name()) && SharedReports.validLabel(metadata.label()));
		length(metadata.bodyBytes());
		require(metadata.created() >= 0 && metadata.created() <= Long.MAX_VALUE - SharedReports.LIFETIME && metadata.expires() == metadata.created() + SharedReports.LIFETIME);
		byte[] server = metadata.server();
		server(server);
		return writer(nonce, download ? 3 : 2, 98 + publisher.length + label.length).put(server).put(HexFormat.of().parseHex(metadata.handle())).put(metadata.digest()).putLong(metadata.created()).putLong(metadata.expires()).putInt(metadata.bodyBytes()).putShort((short) publisher.length).put(publisher).putShort((short) label.length).put(label).array();
	}
	
	static byte[] chunk(long nonce, byte[] body, int offset)
	{
		length(body.length);
		offset(offset);
		require(offset < body.length);
		int count = Math.min(CHUNK_BYTES, body.length - offset);
		return writer(nonce, 4, 14 + count).putInt(offset).put(body, offset, count).array();
	}
}
