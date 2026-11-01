package org.l2jmobius.gameserver.fermata.combatmeter;

import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0101}: optional telemetry controls. They carry no actor, party or target identity supplied by the caller. A malformed request stops the feed (reason 2) and never closes the connection.
 */
public class RequestCombatMeter extends ClientPacket
{
	private final int _length;
	private SubscriptionWire.Request _request;
	
	public RequestCombatMeter(int length)
	{
		_length = length;
	}
	
	@Override
	protected void readImpl()
	{
		if (_length != 10)
		{
			return;
		}
		try
		{
			_request = SubscriptionWire.request(readBytes(10));
		}
		catch (IllegalArgumentException invalid)
		{
			_request = null;
		}
	}
	
	@Override
	protected void runImpl()
	{
		if (_request == null)
		{
			CombatService.malformed(getClient());
		}
		else
		{
			CombatService.receive(getClient(), _request);
		}
	}
}
