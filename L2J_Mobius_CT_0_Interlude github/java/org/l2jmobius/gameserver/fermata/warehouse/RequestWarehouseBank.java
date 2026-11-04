package org.l2jmobius.gameserver.fermata.warehouse;

import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0016}: one keeper-bound warehouse operation. A malformed body closes the connection. The visit rechecks the capability and the
 * keeper's authority; without an open visit the request is dropped.
 */
public class RequestWarehouseBank extends ClientPacket
{
	private WarehouseWire.Request _request;

	@Override
	protected void readImpl()
	{
		try
		{
			_request = WarehouseWire.request(readBytes(remaining()));
		}
		catch (IllegalArgumentException e)
		{
			getClient().closeNow();
		}
	}

	@Override
	protected void runImpl()
	{
		if (_request != null)
		{
			WarehouseVisit.request(getClient(), _request);
		}
	}
}
