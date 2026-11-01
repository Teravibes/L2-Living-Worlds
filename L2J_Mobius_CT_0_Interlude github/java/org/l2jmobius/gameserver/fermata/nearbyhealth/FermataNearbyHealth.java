package org.l2jmobius.gameserver.fermata.nearbyhealth;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0050}: a replacement snapshot or a notice. The lease and the remaining TTL are read when the packet is written, so a delayed snapshot cannot extend the authority it captured: an invalidated one goes out empty and is still acknowledged.
 */
public class FermataNearbyHealth extends FermataServerPacket
{
	private final long _token;
	private final long _sequence;
	private final int _status;
	private final List<NearbyHealthWire.Row> _rows;
	private final AtomicBoolean _lease;
	private final long _deadlineNanos;
	
	public FermataNearbyHealth(long token, long sequence, int status, List<NearbyHealthWire.Row> rows, AtomicBoolean lease, long deadlineNanos)
	{
		super(0x0050);
		_token = token;
		_sequence = sequence;
		_status = status;
		_rows = rows;
		_lease = lease;
		_deadlineNanos = deadlineNanos;
	}
	
	/**
	 * @param token the subscription token
	 * @param sequence the notice sequence
	 * @param status Closed or Busy
	 * @return a notice with TTL 0 and no rows
	 */
	public static FermataNearbyHealth notice(long token, long sequence, int status)
	{
		return new FermataNearbyHealth(token, sequence, status, List.of(), null, 0);
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		final boolean snapshot = _status == NearbyHealthWire.STATUS_SNAPSHOT;
		final long remaining = snapshot ? (_deadlineNanos - System.nanoTime()) / 1_000_000L : 0;
		final boolean valid = snapshot && _lease.get() && (remaining > 0);
		final List<NearbyHealthWire.Row> rows = valid ? _rows : List.of();
		final int ttl = snapshot ? (valid ? (int) Math.min(NearbyHealthWire.TTL_MS, remaining) : 1) : 0;
		
		buffer.writeLong(_token);
		buffer.writeLong(_sequence);
		buffer.writeShort(ttl);
		buffer.writeByte(_status);
		buffer.writeByte(rows.size());
		for (NearbyHealthWire.Row row : rows)
		{
			buffer.writeInt(row.objectId());
			buffer.writeLong(row.lifetime());
			// These rows carry zeros for handle and generation.
			buffer.writeInt(0);
			buffer.writeInt(0);
			buffer.writeByte(row.format());
			buffer.writeShort(row.fraction());
			buffer.writeShort(row.level());
		}
	}
}
