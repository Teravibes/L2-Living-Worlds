package org.l2jmobius.gameserver.fermata.autouse;

import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x001A}: one read or edit of the sender's automatic use slots. A malformed body closes the connection.
 */
public class RequestAutoUse extends ClientPacket
{
	private AutoUseWire.Request _request;

	@Override
	protected void readImpl()
	{
		try
		{
			_request = AutoUseWire.request(readBytes(AutoUseWire.REQUEST_BYTES));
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
			AutoUseService.request(getClient(), _request);
		}
	}
}
