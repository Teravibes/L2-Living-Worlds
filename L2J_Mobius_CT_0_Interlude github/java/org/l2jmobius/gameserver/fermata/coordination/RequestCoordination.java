package org.l2jmobius.gameserver.fermata.coordination;

import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x000F}. Coordination never interrupts movement, casting or spawn protection. A malformed known packet closes the connection.
 */
public class RequestCoordination extends ClientPacket
{
	private CoordinationWire.Request _request;
	
	@Override
	protected void readImpl()
	{
		try
		{
			_request = CoordinationWire.decode(readBytes(CoordinationWire.REQUEST_PAYLOAD));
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
			CoordinationService.request(getClient(), _request);
		}
	}
}
