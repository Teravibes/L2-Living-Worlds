package org.l2jmobius.gameserver.fermata.partyloot;

import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0017}, at most {@link LootWire#MAX_REQUEST} bytes. Opening the history never interrupts movement, casting or spawn protection. A malformed known packet closes the connection.
 */
public class RequestPartyLoot extends ClientPacket
{
	private final int _length;
	private LootWire.Request _request;
	
	public RequestPartyLoot(int length)
	{
		_length = length;
	}
	
	@Override
	protected void readImpl()
	{
		try
		{
			_request = LootWire.request(readBytes(_length));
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
			LootService.request(getClient(), _request);
		}
	}
}
