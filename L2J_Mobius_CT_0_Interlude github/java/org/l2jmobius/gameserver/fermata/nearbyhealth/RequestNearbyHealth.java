package org.l2jmobius.gameserver.fermata.nearbyhealth;

import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0050}: Interest, Acknowledge or Disable. The dispatcher bounds the length; the grammar is checked here, and a malformed body closes the connection.
 */
public class RequestNearbyHealth extends ClientPacket
{
	private NearbyHealthWire.Request _request;
	
	public static boolean validLength(int length)
	{
		return (length >= NearbyHealthWire.MIN_REQUEST) && (length <= NearbyHealthWire.MAX_REQUEST);
	}
	
	@Override
	protected void readImpl()
	{
		try
		{
			_request = NearbyHealthWire.request(readBytes(remaining()));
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
			NearbyHealthService.request(getClient(), _request);
		}
	}
}
