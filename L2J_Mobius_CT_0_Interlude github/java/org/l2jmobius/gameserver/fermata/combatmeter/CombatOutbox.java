package org.l2jmobius.gameserver.fermata.combatmeter;

import java.util.ArrayList;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

/**
 * Per-connection budget that survives subscription generations. Queued cancelled markers still own a slot until serialized, so rapid On/Off cannot create an unbounded ordinary transport queue. Bodies, including deferred live batches during a snapshot, share one 64 KiB budget.
 */
public final class CombatOutbox
{
	public static final int MAX_BYTES = 64 * 1024;
	public static final int MAX_PACKETS = 128;
	private final ArrayList<Lease> _leases = new ArrayList<>();
	private final int _opcode;
	private int _bytes;
	private boolean _control;
	
	public CombatOutbox()
	{
		this(0x0101);
	}
	
	CombatOutbox(int opcode)
	{
		if ((opcode != 0x0101) && (opcode != SharedReportWire.OPCODE))
		{
			throw new IllegalArgumentException("Invalid optional outbox");
		}
		_opcode = opcode;
	}
	
	public synchronized Lease reserve(byte[] body, boolean terminal)
	{
		return reserve(body, terminal, 0, () -> true);
	}
	
	synchronized Lease reserve(byte[] body, boolean terminal, long tag, BooleanSupplier live)
	{
		if ((body == null) || (body.length < 2) || (body.length > (TelemetryBatch.MAX_BYTES + 2)))
		{
			return null;
		}
		// FD envelope and legacy frame length.
		final int size = body.length + 5;
		if (terminal ? _control || (body.length > 64) : _leases.size() >= (MAX_PACKETS - 1))
		{
			return null;
		}
		if ((_leases.size() >= MAX_PACKETS) || ((_bytes + size) > (terminal ? MAX_BYTES : MAX_BYTES - 128)))
		{
			return null;
		}
		final Lease lease = new Lease(body, size, terminal, tag, live);
		_leases.add(lease);
		_bytes += size;
		_control |= terminal;
		return lease;
	}
	
	public synchronized int bytes()
	{
		return _bytes;
	}
	
	public synchronized int packets()
	{
		return _leases.size();
	}
	
	/**
	 * Releases bodies immediately. Already enqueued marker objects remain bounded until the writer skips them; unsent deferred leases are removed now.
	 */
	public synchronized void cancel()
	{
		cancelMatching(0, true);
	}
	
	synchronized void cancel(long tag)
	{
		cancelMatching(tag, false);
	}
	
	private void cancelMatching(long tag, boolean all)
	{
		for (int index = _leases.size() - 1; index >= 0; index--)
		{
			final Lease lease = _leases.get(index);
			if (!all && (lease._tag != tag))
			{
				continue;
			}
			if (lease._body != null)
			{
				_bytes -= lease._size;
				lease._body = null;
			}
			if (!lease._queued)
			{
				_leases.remove(index);
				if (lease._terminal)
				{
					_control = false;
				}
			}
		}
	}
	
	public final class Lease
	{
		private final int _size;
		private final boolean _terminal;
		private final long _tag;
		private final BooleanSupplier _live;
		private byte[] _body;
		private boolean _queued;
		private boolean _released;
		
		private Lease(byte[] body, int size, boolean terminal, long tag, BooleanSupplier live)
		{
			_body = body;
			_size = size;
			_terminal = terminal;
			_tag = tag;
			_live = live;
		}
		
		public void enqueue(Consumer<ServerPacket> send)
		{
			synchronized (CombatOutbox.this)
			{
				if (_queued || _released || (_body == null))
				{
					return;
				}
				_queued = true;
				try
				{
					send.accept(new Packet(this));
				}
				catch (RuntimeException error)
				{
					release();
					throw error;
				}
			}
		}
		
		private void release()
		{
			if (_released)
			{
				return;
			}
			_released = true;
			if (_body != null)
			{
				_bytes -= _size;
				_body = null;
			}
			_leases.remove(this);
			if (_terminal)
			{
				_control = false;
			}
		}
	}
	
	private final class Packet extends FermataServerPacket
	{
		private final Lease _lease;
		
		Packet(Lease lease)
		{
			super(_opcode);
			_lease = lease;
		}
		
		@Override
		protected boolean write(GameClient client, WritableBuffer buffer)
		{
			synchronized (CombatOutbox.this)
			{
				try
				{
					// A cancelled marker writes nothing: Client.write drops an empty payload without advancing the game cipher.
					if ((_lease._body == null) || !_lease._live.getAsBoolean())
					{
						return true;
					}
					return super.write(client, buffer);
				}
				finally
				{
					_lease.release();
				}
			}
		}
		
		@Override
		protected void writeBody(GameClient client, WritableBuffer buffer)
		{
			buffer.writeBytes(_lease._body);
		}
	}
}
