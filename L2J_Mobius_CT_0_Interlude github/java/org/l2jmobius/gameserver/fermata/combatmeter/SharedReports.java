package org.l2jmobius.gameserver.fermata.combatmeter;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.security.SecureRandom;
import java.util.*;
import java.util.function.LongSupplier;

/** Exclusively locked seven-day archive, used only by a bounded sharing worker. It holds
 * metadata, never all report bodies. Publication reserves count/byte/publisher credits before
 * transfer staging. Unexpired reports are never evicted to make room for a new publication. */
final class SharedReports implements AutoCloseable
{
	static final long LIFETIME = 604800, DEFAULT_CAPACITY = 2L * 1024 * 1024 * 1024;
	static final int MAX_REPORTS = 16384, MAX_PUBLISHER = 20, MAX_RESERVATIONS = 16;
	
	record Publisher(String account, int character, String name)
	{
		Publisher
		{
			ReportInput.require(validLabel(account) && validLabel(name) && character > 0);
		}
	}
	
	record Metadata(byte[] server, String handle, byte[] digest, Publisher publisher, String label, long created, long expires, int bodyBytes)
	{
		Metadata
		{
			server = server.clone();
			digest = digest.clone();
		}
		
		@Override
		public byte[] server()
		{
			return server.clone();
		}
		
		@Override
		public byte[] digest()
		{
			return digest.clone();
		}
	}
	
	enum Failure
	{
		FULL, RATE_LIMITED, BUSY, EXPIRED, UNAVAILABLE, STORAGE
	}
	
	static final class Refused extends Exception
	{
		final Failure reason;
		
		Refused(Failure reason)
		{
			super(reason.name());
			this.reason = reason;
		}
	}
	
	private record Entry(Metadata metadata, long bytes)
	{
	}
	
	private static final class Usage
	{
		int _count;
		long _last = -1;
	}
	
	private final Path _root;
	private final byte[] server;
	private final long _capacity;
	private final LongSupplier _clock;
	private final SecureRandom _random = new SecureRandom();
	private final FileChannel _lockChannel;
	private final FileLock _lock;
	private final java.util.concurrent.ConcurrentHashMap<String, Entry> _entries = new java.util.concurrent.ConcurrentHashMap<>();
	private final Map<String, Usage> _publishers = new HashMap<>();
	private final Map<String, Reservation> _reservations = new HashMap<>();
	private long bytes, _reservedBytes;
	private volatile boolean _closed, _uncertain;
	
	SharedReports(Path root, byte[] server, long capacity, LongSupplier clock) throws IOException
	{
		ReportInput.require(server.length == 16 && !Arrays.equals(server, new byte[16]) && capacity > 0 && capacity <= DEFAULT_CAPACITY);
		this.server = server.clone();
		_capacity = capacity;
		_clock = clock;
		if (Files.isSymbolicLink(root))
		{
			throw new IOException("Shared report root is a symlink");
		}
		Files.createDirectories(root);
		_root = root.toRealPath();
		_lockChannel = FileChannel.open(_root.resolve(".lock"), StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
		FileLock acquired = null;
		try
		{
			acquired = _lockChannel.tryLock();
			if (acquired == null)
			{
				throw new IOException("Shared report archive is already open");
			}
			recover();
		}
		catch (IOException | RuntimeException failure)
		{
			try
			{
				if (acquired != null)
				{
					acquired.release();
				}
			}
			finally
			{
				_lockChannel.close();
			}
			throw failure;
		}
		_lock = acquired;
	}
	
	static boolean validLabel(String value)
	{
		if (value == null || value.codePointCount(0, value.length()) > 80 || value.isEmpty())
		{
			return false;
		}
		boolean nonspace = false;
		for (int i = 0; i < value.length(); i++)
		{
			char c = value.charAt(i);
			if (Character.isISOControl(c))
			{
				return false;
			}
			if (Character.isHighSurrogate(c))
			{
				if (++i == value.length() || !Character.isLowSurrogate(value.charAt(i)))
				{
					return false;
				}
			}
			else if (Character.isLowSurrogate(c))
			{
				return false;
			}
			if (!Character.isWhitespace(c) && !Character.isSpaceChar(c))
			{
				nonspace = true;
			}
		}
		return nonspace;
	}
	
	private void recover() throws IOException
	{
		int count = 0;
		boolean removed = false;
		try (DirectoryStream<Path> files = Files.newDirectoryStream(_root))
		{
			for (Path file : files)
			{
				if (++count > MAX_REPORTS + MAX_RESERVATIONS + 1)
				{
					throw new IOException("Shared archive file count exceeded");
				}
				String name = file.getFileName().toString();
				if (name.equals(".lock"))
				{
					continue;
				}
				if (name.startsWith(".pending-") && SharedReportFiles.validHandle(name.substring(9)))
				{
					if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) > SharedReportFiles.reservationBytes(ReportInput.MAX_BYTES))
					{
						throw new IOException("Invalid pending shared report");
					}
					Files.delete(file);
					removed = true;
					continue;
				}
				if (!name.endsWith(".fight") || !SharedReportFiles.validHandle(name.substring(0, name.length() - 6)))
				{
					throw new IOException("Unexpected file in shared archive");
				}
				SharedReportFiles.Read read = SharedReportFiles.read(file, server, false);
				Metadata m = read.metadata();
				if (_clock.getAsLong() >= m.expires())
				{
					Files.delete(file);
					removed = true;
					continue;
				}
				if (_entries.size() == MAX_REPORTS || read.bytes() > _capacity - bytes)
				{
					throw new IOException("Shared archive capacity exceeded");
				}
				Usage usage = _publishers.computeIfAbsent(m.publisher().account(), key -> new Usage());
				if (++usage._count > MAX_PUBLISHER)
				{
					throw new IOException("Shared publisher capacity exceeded");
				}
				usage._last = Math.max(usage._last, m.created());
				bytes += read.bytes();
				_entries.put(m.handle(), new Entry(m, read.bytes()));
			}
		}
		if (removed)
		{
			SharedReportFiles.forceDirectory(_root);
		}
	}
	
	private void ready() throws Refused
	{
		if (_closed || _uncertain)
		{
			throw new Refused(Failure.STORAGE);
		}
	}
	
	synchronized Reservation reserve(Publisher publisher, int length) throws Refused, IOException
	{
		ready();
		ReportInput.require(length > 0 && length <= ReportInput.MAX_BYTES);
		cleanup();
		long now = _clock.getAsLong();
		if (now < 0 || now > Long.MAX_VALUE - LIFETIME)
		{
			throw new Refused(Failure.STORAGE);
		}
		Usage usage = _publishers.get(publisher.account());
		if (_reservations.containsKey(publisher.account()) || _reservations.size() >= MAX_RESERVATIONS)
		{
			throw new Refused(Failure.BUSY);
		}
		if (usage != null && usage._last >= 0 && (now < usage._last || now - usage._last < 10))
		{
			throw new Refused(Failure.RATE_LIMITED);
		}
		long cost = SharedReportFiles.reservationBytes(length);
		if ((usage != null && usage._count >= MAX_PUBLISHER) || _entries.size() + _reservations.size() >= MAX_REPORTS || cost > _capacity - bytes - _reservedBytes)
		{
			throw new Refused(Failure.FULL);
		}
		Reservation reservation = new Reservation(publisher, length, cost);
		_reservations.put(publisher.account(), reservation);
		_reservedBytes += cost;
		return reservation;
	}
	
	final class Reservation implements AutoCloseable
	{
		private final Publisher publisher;
		private final int _length;
		private final long _cost;
		private boolean _active = true;
		
		private Reservation(Publisher publisher, int length, long cost)
		{
			this.publisher = publisher;
			_length = length;
			_cost = cost;
		}
		
		Metadata publish(byte[] body, String label) throws Refused, IOException
		{
			synchronized (SharedReports.this)
			{
				ready();
				if (!_active)
				{
					throw new Refused(Failure.UNAVAILABLE);
				}
				try
				{
					ReportInput.require(body.length == _length && validLabel(label));
					ReportValidation.Validated validated = ReportValidation.validate(body, server);
					long now = _clock.getAsLong();
					if (now < 0 || now > Long.MAX_VALUE - LIFETIME)
					{
						throw new Refused(Failure.STORAGE);
					}
					String handle = null;
					for (int i = 0; i < 4; i++)
					{
						byte[] token = new byte[16];
						_random.nextBytes(token);
						String candidate = HexFormat.of().formatHex(token);
						if (!_entries.containsKey(candidate) && !Files.exists(SharedReportFiles.path(_root, candidate), LinkOption.NOFOLLOW_LINKS) && !Files.exists(_root.resolve(".pending-" + candidate), LinkOption.NOFOLLOW_LINKS))
						{
							handle = candidate;
							break;
						}
					}
					if (handle == null)
					{
						throw new Refused(Failure.BUSY);
					}
					Metadata m = new Metadata(server, handle, validated.digest(), publisher, label, now, now + LIFETIME, _length);
					long written;
					try
					{
						written = SharedReportFiles.write(_root, m, body);
					}
					catch (IOException failure)
					{
						_uncertain = true;
						throw failure;
					}
					_entries.put(handle, new Entry(m, written));
					bytes += written;
					Usage usage = _publishers.computeIfAbsent(publisher.account(), key -> new Usage());
					usage._count++;
					usage._last = now;
					return m;
				}
				finally
				{
					close();
				}
			}
		}
		
		@Override
		public void close()
		{
			synchronized (SharedReports.this)
			{
				if (!_active)
				{
					return;
				}
				_active = false;
				_reservedBytes -= _cost;
				_reservations.remove(publisher.account(), this);
			}
		}
	}
	
	/** Constant bounded lookup for typed-chat validation. Never takes the I/O worker lock. */
	Metadata metadata(String handle) throws Refused
	{
		ready();
		if (!SharedReportFiles.validHandle(handle))
		{
			throw new Refused(Failure.UNAVAILABLE);
		}
		Entry entry = _entries.get(handle);
		if (entry == null)
		{
			throw new Refused(Failure.UNAVAILABLE);
		}
		long now = _clock.getAsLong();
		if (now < 0)
		{
			throw new Refused(Failure.STORAGE);
		}
		if (now >= entry.metadata.expires())
		{
			throw new Refused(Failure.EXPIRED);
		}
		return entry.metadata;
	}
	
	synchronized byte[] fetch(String handle) throws Refused, IOException
	{
		Metadata m = metadata(handle);
		SharedReportFiles.Read read = SharedReportFiles.read(SharedReportFiles.path(_root, handle), server, true);
		if (!MessageDigestSupport.same(m, read.metadata()))
		{
			throw new IOException("Shared report metadata changed");
		}
		// Expiry is checked again after I/O. A fetch that crosses the deadline cannot leak the body.
		metadata(handle);
		return read.body();
	}
	
	synchronized void cleanup() throws IOException, Refused
	{
		ready();
		long now = _clock.getAsLong();
		boolean removed = false;
		var iterator = _entries.entrySet().iterator();
		try
		{
			while (iterator.hasNext())
			{
				Entry entry = iterator.next().getValue();
				Metadata m = entry.metadata;
				if (now < m.expires())
				{
					continue;
				}
				Files.deleteIfExists(SharedReportFiles.path(_root, m.handle()));
				iterator.remove();
				bytes -= entry.bytes;
				removed = true;
				Usage usage = _publishers.get(m.publisher().account());
				if (--usage._count == 0)
				{
					_publishers.remove(m.publisher().account());
				}
			}
			if (removed)
			{
				SharedReportFiles.forceDirectory(_root);
			}
		}
		catch (IOException failure)
		{
			_uncertain = true;
			throw failure;
		}
	}
	
	synchronized long usedBytes()
	{
		return bytes;
	}
	
	synchronized long reservedBytes()
	{
		return _reservedBytes;
	}
	
	synchronized int size()
	{
		return _entries.size();
	}
	
	@Override
	public synchronized void close() throws IOException
	{
		if (_closed)
		{
			return;
		}
		_closed = true;
		for (Reservation reservation : List.copyOf(_reservations.values()))
		{
			reservation.close();
		}
		try
		{
			_lock.release();
		}
		finally
		{
			_lockChannel.close();
		}
	}
	
	private static final class MessageDigestSupport
	{
		static boolean same(Metadata a, Metadata b)
		{
			return Arrays.equals(a.server, b.server) && a.handle.equals(b.handle) && Arrays.equals(a.digest, b.digest) && a.publisher.equals(b.publisher) && a.label.equals(b.label) && a.created == b.created && a.expires == b.expires && a.bodyBytes == b.bodyBytes;
		}
	}
}
