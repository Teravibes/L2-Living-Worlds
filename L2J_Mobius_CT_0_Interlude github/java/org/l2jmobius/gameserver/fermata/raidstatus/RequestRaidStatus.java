package org.l2jmobius.gameserver.fermata.raidstatus;

import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0040}-{@code 0x0044}. The sub-opcode must match the body's kind. A malformed known packet closes the connection. Raid status never ends spawn protection.
 */
public class RequestRaidStatus extends ClientPacket
{
	private final int _opcode;
	private final int _length;
	private RaidWire.Request _request;
	
	public RequestRaidStatus(int opcode, int length)
	{
		_opcode = opcode;
		_length = length;
	}
	
	@Override
	protected void readImpl()
	{
		try
		{
			final RaidWire.Request request = RaidWire.request(readBytes(_length));
			if (request.opcode() != _opcode)
			{
				getClient().closeNow();
				return;
			}
			
			_request = request;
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
			RaidService.request(getClient(), _request);
		}
	}
}
