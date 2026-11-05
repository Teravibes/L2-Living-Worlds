package org.l2jmobius.gameserver.fermata.macro;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;

/**
 * The transfer state machine: a small synchronous relay called on game workers. It holds no source; each chunk is forwarded as it arrives and only an incremental digest stays.
 */
public final class MacroShareRelay
{
	public static final int MAX_TRANSFERS = 64;
	public static final int MAX_INCOMING = 4;
	public static final int MAX_RATE_SESSIONS = 1024;
	
	public interface Peer
	{
		/**
		 * @return the authenticated connection identity; object identity, not character name or id equality
		 */
		Object session();
		
		int id();
		
		String name();
		
		boolean active();
		
		boolean canReceiveFrom(Peer sender);
	}
	
	public record Delivery(Peer recipient, byte[] body)
	{
	}
	
	private static final class Rate
	{
		private double _offers = 2;
		private double _chunks = 4;
		private long _at;
		
		Rate(long now)
		{
			_at = now;
		}
		
		boolean take(boolean offer, long now)
		{
			final long elapsed = Math.max(0, now - _at);
			_at = now;
			_offers = Math.min(2, _offers + (elapsed / 5000.0));
			_chunks = Math.min(4, _chunks + ((elapsed * 16.0) / 1000.0));
			if (offer)
			{
				if (_offers < 1)
				{
					return false;
				}
				
				_offers--;
			}
			else
			{
				if (_chunks < 1)
				{
					return false;
				}
				
				_chunks--;
			}
			
			return true;
		}
	}
	
	private static final class Transfer
	{
		final long _id;
		final long _request;
		final long _deadline;
		final Peer _sender;
		final Peer _recipient;
		final MacroShareWire.Metadata _metadata;
		final MessageDigest _hash;
		int _state = MacroShareWire.OFFERED;
		int _offset;
		
		Transfer(long id, MacroShareWire.Offer offer, Peer sender, Peer recipient, long now)
		{
			_id = id;
			_request = offer.request();
			_deadline = now + MacroShareWire.LIFETIME_MS;
			_sender = sender;
			_recipient = recipient;
			_metadata = new MacroShareWire.Metadata(offer.metadata().title(), offer.metadata().bytes(), offer.metadata().digest().clone());
			try
			{
				_hash = MessageDigest.getInstance("SHA-256");
			}
			catch (NoSuchAlgorithmException e)
			{
				throw new IllegalStateException(e);
			}
		}
		
		boolean owns(Peer peer)
		{
			return (peer.session() == _sender.session()) || (peer.session() == _recipient.session());
		}
	}
	
	private final Map<Long, Transfer> _transfers = new HashMap<>();
	private final IdentityHashMap<Object, Rate> _rates = new IdentityHashMap<>();
	private long _sequence;
	
	/**
	 * @param peer the requesting connection
	 * @param target the resolved recipient of an offer, or {@code null}
	 * @param request the decoded request
	 * @param now the monotonic time in milliseconds
	 * @return the packets to deliver
	 */
	public synchronized List<Delivery> handle(Peer peer, Peer target, MacroShareWire.Request request, long now)
	{
		final List<Delivery> out = new ArrayList<>();
		if (!peer.active())
		{
			return out;
		}
		
		if (request instanceof MacroShareWire.Offer)
		{
			offer(peer, target, (MacroShareWire.Offer) request, now, out);
			return out;
		}
		
		final long id;
		if (request instanceof MacroShareWire.Receive)
		{
			id = ((MacroShareWire.Receive) request).transfer();
		}
		else if (request instanceof MacroShareWire.Chunk)
		{
			id = ((MacroShareWire.Chunk) request).transfer();
		}
		else if (request instanceof MacroShareWire.Cancel)
		{
			id = ((MacroShareWire.Cancel) request).transfer();
		}
		else
		{
			id = ((MacroShareWire.Resolve) request).transfer();
		}
		
		// Unknown, completed and cross-session ids reveal nothing and cannot touch another share.
		final Transfer transfer = _transfers.get(id);
		if ((transfer == null) || !transfer.owns(peer))
		{
			return out;
		}
		
		if (now >= transfer._deadline)
		{
			finish(transfer, MacroShareWire.EXPIRED, out);
		}
		else if (!transfer._sender.active() || !transfer._recipient.active())
		{
			finish(transfer, MacroShareWire.DISCONNECTED, out);
		}
		else if (!transfer._recipient.canReceiveFrom(transfer._sender))
		{
			finish(transfer, MacroShareWire.UNAVAILABLE, out);
		}
		else if (request instanceof MacroShareWire.Cancel)
		{
			finish(transfer, MacroShareWire.CANCELLED, out);
		}
		else if (request instanceof MacroShareWire.Receive)
		{
			if ((peer.session() != transfer._recipient.session()) || (transfer._state != MacroShareWire.OFFERED))
			{
				finish(transfer, MacroShareWire.INVALID, out);
			}
			else if (!((MacroShareWire.Receive) request).accept())
			{
				finish(transfer, MacroShareWire.REJECTED, out);
			}
			else
			{
				transfer._state = MacroShareWire.UPLOAD;
				status(transfer, MacroShareWire.UPLOAD, out);
			}
		}
		else if (request instanceof MacroShareWire.Chunk)
		{
			chunk(peer, transfer, (MacroShareWire.Chunk) request, now, out);
		}
		else
		{
			if ((peer.session() != transfer._recipient.session()) || (transfer._state != MacroShareWire.REVIEW))
			{
				finish(transfer, MacroShareWire.INVALID, out);
			}
			else
			{
				finish(transfer, ((MacroShareWire.Resolve) request).saved() ? MacroShareWire.SAVED : MacroShareWire.REJECTED, out);
			}
		}
		
		return out;
	}
	
	private void offer(Peer peer, Peer target, MacroShareWire.Offer offer, long now, List<Delivery> out)
	{
		Rate rate = _rates.get(peer.session());
		if ((rate == null) && (_rates.size() < MAX_RATE_SESSIONS))
		{
			rate = new Rate(now);
			_rates.put(peer.session(), rate);
		}
		
		int failure = -1;
		if ((rate == null) || !rate.take(true, now))
		{
			failure = MacroShareWire.BUSY;
		}
		else if ((target == null) || (target.session() == peer.session()) || !target.active() || !target.canReceiveFrom(peer))
		{
			failure = MacroShareWire.UNAVAILABLE;
		}
		else if ((_transfers.size() >= MAX_TRANSFERS) || (outgoing(peer) >= 1) || (incoming(target) >= MAX_INCOMING) || (_sequence == Long.MAX_VALUE))
		{
			failure = MacroShareWire.BUSY;
		}
		
		if (failure >= 0)
		{
			out.add(new Delivery(peer, MacroShareWire.status(offer.request(), 0, failure)));
			return;
		}
		
		final Transfer transfer = new Transfer(++_sequence, offer, peer, target, now);
		_transfers.put(transfer._id, transfer);
		out.add(new Delivery(peer, MacroShareWire.status(offer.request(), transfer._id, MacroShareWire.OFFERED)));
		out.add(new Delivery(target, MacroShareWire.offer(transfer._id, peer.id(), peer.name(), transfer._metadata, MacroShareWire.LIFETIME_MS)));
	}
	
	private void chunk(Peer peer, Transfer transfer, MacroShareWire.Chunk chunk, long now, List<Delivery> out)
	{
		final byte[] data = chunk.data();
		if ((peer.session() != transfer._sender.session()) || (transfer._state != MacroShareWire.UPLOAD) || (chunk.offset() != transfer._offset) || (data.length == 0) || (data.length > MacroShareWire.MAX_CHUNK) || (((long) transfer._offset + data.length) > transfer._metadata.bytes()))
		{
			finish(transfer, MacroShareWire.INVALID, out);
			return;
		}
		
		final Rate rate = _rates.get(peer.session());
		if ((rate == null) || !rate.take(false, now))
		{
			finish(transfer, MacroShareWire.BUSY, out);
			return;
		}
		
		transfer._hash.update(data);
		transfer._offset += data.length;
		final boolean complete = transfer._offset == transfer._metadata.bytes();
		if (complete && !MessageDigest.isEqual(transfer._hash.digest(), transfer._metadata.digest()))
		{
			finish(transfer, MacroShareWire.INVALID, out);
			return;
		}
		
		out.add(new Delivery(transfer._recipient, MacroShareWire.chunk(transfer._id, chunk.offset(), data)));
		if (complete)
		{
			transfer._state = MacroShareWire.REVIEW;
			status(transfer, MacroShareWire.REVIEW, out);
		}
	}
	
	/**
	 * Called on detach, player replacement, world exit and socket disconnection.
	 * @param session the leaving connection's token
	 * @return the packets to deliver to the other parties
	 */
	public synchronized List<Delivery> disconnect(Object session)
	{
		final List<Delivery> out = new ArrayList<>();
		final Iterator<Transfer> iterator = _transfers.values().iterator();
		while (iterator.hasNext())
		{
			final Transfer transfer = iterator.next();
			if ((transfer._sender.session() == session) || (transfer._recipient.session() == session))
			{
				iterator.remove();
				final Peer other = transfer._sender.session() == session ? transfer._recipient : transfer._sender;
				if (other.active())
				{
					out.add(new Delivery(other, MacroShareWire.status(other.session() == transfer._sender.session() ? transfer._request : 0, transfer._id, MacroShareWire.DISCONNECTED)));
				}
			}
		}
		
		_rates.remove(session);
		return out;
	}
	
	private void finish(Transfer transfer, int result, List<Delivery> out)
	{
		_transfers.remove(transfer._id);
		status(transfer, result, out);
	}
	
	private static void status(Transfer transfer, int result, List<Delivery> out)
	{
		if (transfer._sender.active())
		{
			out.add(new Delivery(transfer._sender, MacroShareWire.status(transfer._request, transfer._id, result)));
		}
		
		if (transfer._recipient.active())
		{
			out.add(new Delivery(transfer._recipient, MacroShareWire.status(0, transfer._id, result)));
		}
	}
	
	private long outgoing(Peer peer)
	{
		return _transfers.values().stream().filter(transfer -> transfer._sender.session() == peer.session()).count();
	}
	
	private long incoming(Peer peer)
	{
		return _transfers.values().stream().filter(transfer -> transfer._recipient.session() == peer.session()).count();
	}
	
	public synchronized long nextDeadline()
	{
		return _transfers.values().stream().mapToLong(transfer -> transfer._deadline).min().orElse(Long.MAX_VALUE);
	}
	
	public synchronized List<Delivery> expireDue(long now)
	{
		final List<Delivery> out = new ArrayList<>();
		final Iterator<Transfer> iterator = _transfers.values().iterator();
		while (iterator.hasNext())
		{
			final Transfer transfer = iterator.next();
			if (now >= transfer._deadline)
			{
				iterator.remove();
				status(transfer, MacroShareWire.EXPIRED, out);
			}
		}
		
		return out;
	}
}
