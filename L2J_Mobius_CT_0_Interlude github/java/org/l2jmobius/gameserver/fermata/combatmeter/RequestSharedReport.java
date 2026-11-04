package org.l2jmobius.gameserver.fermata.combatmeter;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0102}: one bounded optional report transfer frame. The bytes are charged to the connection's budget here and released by the sharing worker.
 */
public class RequestSharedReport extends ClientPacket
{
	private final int _length;
	private SharedReportService.Ticket _ticket;
	
	public RequestSharedReport(int length)
	{
		_length = length;
	}
	
	@Override
	protected void readImpl()
	{
		if ((_length >= 10) && (_length <= SharedReportWire.MAX_FRAME_BYTES))
		{
			_ticket = SharedReportService.prepare(getClient(), ByteBuffer.wrap(readBytes(_length)).order(ByteOrder.LITTLE_ENDIAN));
		}
	}
	
	@Override
	protected void runImpl()
	{
		if (_ticket != null)
		{
			_ticket.submit();
		}
	}
}
