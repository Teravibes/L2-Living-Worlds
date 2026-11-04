package org.l2jmobius.gameserver.fermata.partyping;

import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0010}. A party ping never interrupts movement, casting or spawn protection. A malformed known packet closes the connection.
 */
public class RequestPartyPing extends ClientPacket
{
	private PartyPingWire.Request _request;
	
	@Override
	protected void readImpl()
	{
		try
		{
			_request = PartyPingWire.decode(readBytes(PartyPingWire.REQUEST_PAYLOAD));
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
			PartyPingService.request(getClient(), _request);
		}
	}
}
