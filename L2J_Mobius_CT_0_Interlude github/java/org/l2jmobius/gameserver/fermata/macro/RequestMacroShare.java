package org.l2jmobius.gameserver.fermata.macro;

import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0009}: native macro sharing controls. A body the wire codec refuses closes the connection.
 */
public class RequestMacroShare extends ClientPacket
{
	private MacroShareWire.Request _request;
	
	@Override
	protected void readImpl()
	{
		try
		{
			_request = MacroShareWire.decode(readBytes(remaining()));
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
			MacroSharing.receive(getClient(), _request);
		}
	}
}
