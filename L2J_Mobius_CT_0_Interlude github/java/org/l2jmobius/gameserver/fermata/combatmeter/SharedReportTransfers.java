package org.l2jmobius.gameserver.fermata.combatmeter;

import java.io.IOException;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.function.BooleanSupplier;
import static org.l2jmobius.gameserver.fermata.combatmeter.SharedReportWire.*;

/** Worker-owned transfer state. Network callbacks only revoke the supplied live gate; they
 * never acquire the archive lock. A connection can own one upload and two downloads, subject
 * to the shared byte budget. No frame, report, timer or reservation survives its deadline. */
final class SharedReportTransfers implements AutoCloseable
{
	static final long IDLE_MS = 30_000, TOTAL_MS = 120_000;
	
	interface Peer
	{
		SharedReports.Publisher publisher();
		SharedTransferBudget.Account account();
		void send(long _nonce, byte[] _body);
		void ended(long _nonce);
	}
	
	private static final class Operation
	{
		final long _nonce, _started;
		final BooleanSupplier _live;
		final boolean _upload;
		final byte[] _body;
		final String _label;
		final byte[] _digest;
		final SharedReports.Reservation _reservation;
		long _progress;
		int _offset;
		
		Operation(long nonce, long now, BooleanSupplier live, byte[] body, String label, byte[] digest, SharedReports.Reservation reservation)
		{
			_nonce = nonce;
			_started = _progress = now;
			_live = live;
			_body = body;
			_label = label;
			_digest = digest;
			_reservation = reservation;
			_upload = reservation != null;
		}
	}
	
	private final SharedReports _archive;
	private final SharedTransferBudget _budget;
	private final byte[] _server;
	private final LongSupplier _clock;
	private final IdentityHashMap<Peer, Map<Long, Operation>> _peers = new IdentityHashMap<>();
	
	SharedReportTransfers(SharedReports archive, SharedTransferBudget budget, byte[] server, LongSupplier clock)
	{
		_archive = archive;
		_budget = budget;
		_server = server.clone();
		_clock = clock;
	}
	
	void receive(Peer peer, Request request, BooleanSupplier live)
	{
		final long nonce = request.nonce();
		if (!live.getAsBoolean())
		{
			remove(peer, nonce);
			peer.ended(nonce);
			return;
		}
		try
		{
			expire();
			if (request.kind() == BEGIN || request.kind() == FETCH)
			{
				start(peer, request, live);
			}
			else
			{
				Operation op = operation(peer, nonce);
				if (op == null)
				{
					refuse(peer, nonce, INVALID);
					return;
				}
				if (!op._live.getAsBoolean())
				{
					remove(peer, nonce);
					return;
				}
				switch (request.kind())
				{
					case CANCEL -> refuse(peer, nonce, CANCELED);
					case CHUNK ->
					{
						if (!op._upload || request.offset() != op._offset || request.chunk().remaining() != Math.min(CHUNK_BYTES, op._body.length - op._offset))
						{
							refuse(peer, nonce, INVALID);
							return;
						}
						int count = request.chunk().remaining();
						request.chunk().duplicate().get(op._body, op._offset, count);
						op._offset += count;
						op._progress = _clock.getAsLong();
						peer.send(nonce, progress(nonce, op._offset));
					}
					case FINISH -> finish(peer, op);
					case NEXT ->
					{
						if (op._upload || request.offset() != op._offset)
						{
							refuse(peer, nonce, INVALID);
							return;
						}
						_archive.metadata(op._label);
						peer.send(nonce, chunk(nonce, op._body, op._offset));
						op._offset += Math.min(CHUNK_BYTES, op._body.length - op._offset);
						op._progress = _clock.getAsLong();
						if (op._offset == op._body.length)
						{
							remove(peer, nonce);
						}
					}
					default -> refuse(peer, nonce, INVALID);
				}
			}
		}
		catch (SharedReports.Refused refusal)
		{
			refuse(peer, nonce, reason(refusal.reason));
		}
		catch (ReportInput.Invalid invalid)
		{
			refuse(peer, nonce, INVALID);
		}
		catch (IOException failure)
		{
			refuse(peer, nonce, STORAGE);
		}
		catch (RuntimeException failure)
		{
			refuse(peer, nonce, STORAGE);
		}
		finally
		{
			if (operation(peer, nonce) == null)
			{
				peer.ended(nonce);
			}
		}
	}
	
	private void start(Peer peer, Request request, BooleanSupplier live) throws SharedReports.Refused, IOException
	{
		long nonce = request.nonce();
		if (!Arrays.equals(_server, request.server()))
		{
			refuse(peer, nonce, UNAVAILABLE);
			return;
		}
		Map<Long, Operation> current = _peers.get(peer);
		if (current != null && current.containsKey(nonce))
		{
			refuse(peer, nonce, INVALID);
			return;
		}
		long same = current == null ? 0 : current.values().stream().filter(op -> op._upload == (request.kind() == BEGIN)).count();
		if (same >= (request.kind() == BEGIN ? 1 : 2) || current == null && _peers.size() >= 128)
		{
			refuse(peer, nonce, BUSY);
			return;
		}
		SharedReports.Metadata metadata = request.kind() == FETCH ? _archive.metadata(request.handle()) : null;
		int length = metadata == null ? request.total() : metadata.bodyBytes();
		if (!_budget.claim(peer.account(), length))
		{
			refuse(peer, nonce, BUSY);
			return;
		}
		SharedReports.Reservation reservation = null;
		boolean owned = false;
		try
		{
			byte[] body;
			if (metadata == null)
			{
				reservation = _archive.reserve(peer.publisher(), length);
				body = new byte[length];
			}
			else
			{
				body = _archive.fetch(request.handle());
			}
			if (!live.getAsBoolean())
			{
				return;
			}
			Operation op = new Operation(nonce, _clock.getAsLong(), live, body, metadata == null ? request.label() : metadata.handle(), request.digest(), reservation);
			_peers.computeIfAbsent(peer, key -> new HashMap<>()).put(nonce, op);
			owned = true;
			peer.send(nonce, metadata == null ? ready(nonce) : publication(nonce, metadata, true));
		}
		finally
		{
			if (!owned)
			{
				if (reservation != null)
				{
					reservation.close();
				}
				_budget.release(peer.account(), length);
			}
		}
	}
	
	private void finish(Peer peer, Operation op) throws IOException, SharedReports.Refused
	{
		if (!op._upload || op._offset != op._body.length)
		{
			refuse(peer, op._nonce, INVALID);
			return;
		}
		// A declaration cannot swap the original immutable measurement during upload.
		var validated = ReportValidation.validate(op._body, _server);
		if (!Arrays.equals(validated.digest(), op._digest))
		{
			refuse(peer, op._nonce, INVALID);
			return;
		}
		if (!op._live.getAsBoolean())
		{
			remove(peer, op._nonce);
			return;
		}
		var metadata = op._reservation.publish(op._body, op._label);
		if (op._live.getAsBoolean())
		{
			peer.send(op._nonce, publication(op._nonce, metadata, false));
		}
		remove(peer, op._nonce);
	}
	
	void expire()
	{
		long now = _clock.getAsLong();
		for (var entry : new ArrayList<>(_peers.entrySet()))
		{
			for (var op : new ArrayList<>(entry.getValue().values()))
			{
				if (!op._live.getAsBoolean() || now - op._progress >= IDLE_MS || now - op._started >= TOTAL_MS)
				{
					if (op._live.getAsBoolean())
					{
						entry.getKey().send(op._nonce, failure(op._nonce, CANCELED));
					}
					remove(entry.getKey(), op._nonce);
					entry.getKey().ended(op._nonce);
				}
			}
		}
	}
	
	private Operation operation(Peer peer, long nonce)
	{
		var map = _peers.get(peer);
		return map == null ? null : map.get(nonce);
	}
	
	private void remove(Peer peer, long nonce)
	{
		var map = _peers.get(peer);
		if (map == null)
		{
			return;
		}
		var op = map.remove(nonce);
		if (op == null)
		{
			return;
		}
		if (op._reservation != null)
		{
			op._reservation.close();
		}
		_budget.release(peer.account(), op._body.length);
		if (map.isEmpty())
		{
			_peers.remove(peer);
		}
	}
	
	private void refuse(Peer peer, long nonce, int reason)
	{
		remove(peer, nonce);
		peer.send(nonce, failure(nonce, reason));
	}
	
	static int reason(SharedReports.Failure reason)
	{
		return switch (reason)
		{
			case FULL -> FULL;
			case RATE_LIMITED -> RATE_LIMITED;
			case BUSY -> BUSY;
			case EXPIRED -> EXPIRED;
			case UNAVAILABLE -> UNAVAILABLE;
			case STORAGE -> STORAGE;
		}
		;
	}
	
	int operations()
	{
		return _peers.values().stream().mapToInt(Map::size).sum();
	}
	
	@Override
	public void close()
	{
		for (var entry : new ArrayList<>(_peers.entrySet()))
		{
			for (long nonce : List.copyOf(entry.getValue().keySet()))
			{
				remove(entry.getKey(), nonce);
				entry.getKey().ended(nonce);
			}
		}
	}
}
