package org.l2jmobius.gameserver.fermata.combatmeter;

import static org.l2jmobius.gameserver.fermata.combatmeter.ReportInput.require;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** One immutable file contains metadata, canonical body and an envelope checksum. All methods
 * run on the sharing worker. Acknowledgement follows file force, atomic promotion and directory
 * force; readers never accept a pending file or a symlink. */
final class SharedReportFiles
{
	static final int MAX_HEADER = 1280, TRAILER = 32;
	private static final long MAGIC = 0x46434d5250543031L; // FCMRPT01
	record Read(SharedReports.Metadata metadata, byte[] body, long bytes)
	{
	}
	
	static long reservationBytes(int bytes)
	{
		return (long) MAX_HEADER + TRAILER + bytes;
	}
	
	private SharedReportFiles()
	{
	}
	
	static MessageDigest sha()
	{
		try
		{
			return MessageDigest.getInstance("SHA-256");
		}
		catch (NoSuchAlgorithmException impossible)
		{
			throw new AssertionError(impossible);
		}
	}
	
	static byte[] header(SharedReports.Metadata m) throws IOException
	{
		ByteArrayOutputStream fields = new ByteArrayOutputStream();
		DataOutputStream out = new DataOutputStream(fields);
		out.write(m.server());
		out.write(HexFormat.of().parseHex(m.handle()));
		out.write(m.digest());
		out.writeInt(m.publisher().character());
		out.writeLong(m.created());
		out.writeLong(m.expires());
		out.writeInt(m.bodyBytes());
		text(out, m.publisher().account());
		text(out, m.publisher().name());
		text(out, m.label());
		out.flush();
		require(fields.size() <= MAX_HEADER - 10);
		ByteArrayOutputStream result = new ByteArrayOutputStream();
		out = new DataOutputStream(result);
		out.writeLong(MAGIC);
		out.writeShort(fields.size());
		fields.writeTo(out);
		out.flush();
		return result.toByteArray();
	}
	
	private static void text(DataOutputStream out, String value) throws IOException
	{
		byte[] encoded = value.getBytes(StandardCharsets.UTF_8);
		out.writeShort(encoded.length);
		out.write(encoded);
	}
	
	private static String text(DataInputStream in) throws IOException
	{
		int length = in.readUnsignedShort();
		if (length > 320)
		{
			throw new IOException("Invalid shared report metadata");
		}
		byte[] bytes = in.readNBytes(length);
		if (bytes.length != length)
		{
			throw new EOFException();
		}
		String value = new String(bytes, StandardCharsets.UTF_8);
		if (!Arrays.equals(bytes, value.getBytes(StandardCharsets.UTF_8)) || !SharedReports.validLabel(value))
		{
			throw new IOException("Invalid shared report metadata");
		}
		return value;
	}
	
	static long write(Path root, SharedReports.Metadata metadata, byte[] body) throws IOException
	{
		byte[] header = header(metadata);
		MessageDigest hash = sha();
		hash.update(header);
		hash.update(body);
		Path pending = root.resolve(".pending-" + metadata.handle()), destination = path(root, metadata.handle());
		if (Files.exists(destination, LinkOption.NOFOLLOW_LINKS))
		{
			throw new FileAlreadyExistsException(destination.toString());
		}
		try (FileChannel channel = FileChannel.open(pending, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS))
		{
			write(channel, header);
			write(channel, body);
			write(channel, hash.digest());
			channel.force(true);
		}
		// The exclusive store lock excludes another compliant writer; a collision never replaces
		// an existing report. No non-atomic fallback is permitted on an unsupported filesystem.
		Files.move(pending, destination, StandardCopyOption.ATOMIC_MOVE);
		forceDirectory(root);
		return (long) header.length + body.length + TRAILER;
	}
	
	private static void write(FileChannel channel, byte[] bytes) throws IOException
	{
		ByteBuffer buffer = ByteBuffer.wrap(bytes);
		while (buffer.hasRemaining())
		{
			channel.write(buffer);
		}
	}
	
	static void forceDirectory(Path root) throws IOException
	{
		try (FileChannel directory = FileChannel.open(root, StandardOpenOption.READ))
		{
			directory.force(true);
		}
	}
	
	static Path path(Path root, String handle)
	{
		require(validHandle(handle));
		return root.resolve(handle + ".fight");
	}
	
	static boolean validHandle(String value)
	{
		if (value == null || value.length() != 32)
		{
			return false;
		}
		for (int i = 0; i < 32; i++)
		{
			char c = value.charAt(i);
			if (!((c >= '0' && c <= '9') || (c >= 'a' && c <= 'f')))
			{
				return false;
			}
		}
		return true;
	}
	
	static Read read(Path path, byte[] server, boolean bodyWanted) throws IOException
	{
		if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS))
		{
			throw new IOException("Invalid shared report file");
		}
		MessageDigest digest = sha();
		try (DigestInputStream hashing = new DigestInputStream(new BufferedInputStream(Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS), 65536), digest); DataInputStream input = new DataInputStream(hashing))
		{
			if (input.readLong() != MAGIC)
			{
				throw new IOException("Invalid shared report version");
			}
			int headerLength = input.readUnsignedShort();
			if (headerLength > MAX_HEADER - 10)
			{
				throw new IOException("Invalid shared report header");
			}
			byte[] header = input.readNBytes(headerLength);
			if (header.length != headerLength)
			{
				throw new EOFException();
			}
			SharedReports.Metadata metadata;
			try (DataInputStream fields = new DataInputStream(new ByteArrayInputStream(header)))
			{
				byte[] instance = fields.readNBytes(16), token = fields.readNBytes(16), hash = fields.readNBytes(32);
				int character = fields.readInt();
				long created = fields.readLong(), expires = fields.readLong();
				int bytes = fields.readInt();
				String account = text(fields), publisher = text(fields), label = text(fields);
				if (fields.read() != -1 || !Arrays.equals(instance, server) || token.length != 16 || hash.length != 32 || character <= 0 || created < 0 || created > Long.MAX_VALUE - SharedReports.LIFETIME || expires != created + SharedReports.LIFETIME || bytes <= 0 || bytes > ReportInput.MAX_BYTES)
				{
					throw new IOException("Invalid shared report metadata");
				}
				metadata = new SharedReports.Metadata(instance, HexFormat.of().formatHex(token), hash, new SharedReports.Publisher(account, character, publisher), label, created, expires, bytes);
			}
			if (!path.getFileName().toString().equals(metadata.handle() + ".fight"))
			{
				throw new IOException("Shared report filename mismatch");
			}
			byte[] body = bodyWanted ? new byte[metadata.bodyBytes()] : null;
			if (bodyWanted)
			{
				input.readFully(body);
			}
			else
			{
				byte[] buffer = new byte[65536];
				int left = metadata.bodyBytes();
				while (left > 0)
				{
					int n = input.read(buffer, 0, Math.min(buffer.length, left));
					if (n < 0)
					{
						throw new EOFException();
					}
					left -= n;
				}
			}
			hashing.on(false);
			byte[] expected = input.readNBytes(TRAILER);
			if (expected.length != TRAILER || input.read() != -1 || !MessageDigest.isEqual(digest.digest(), expected))
			{
				throw new IOException("Corrupt shared report");
			}
			if (bodyWanted)
			{
				try
				{
					if (!MessageDigest.isEqual(metadata.digest(), ReportValidation.validate(body, server).digest()))
					{
						throw new IOException("Shared measurement mismatch");
					}
				}
				catch (ReportInput.Invalid invalid)
				{
					throw new IOException("Invalid shared measurement");
				}
			}
			return new Read(metadata, body, 10L + headerLength + metadata.bodyBytes() + TRAILER);
		}
	}
}
