package org.l2jmobius.gameserver.fermata.weather;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0002}: releases the server target and returns authority to the player's local weather. Exactly 3 bytes.
 */
public class RestoreClientWeather extends FermataServerPacket
{
	static final RestoreClientWeather STATIC_PACKET = new RestoreClientWeather();
	
	private RestoreClientWeather()
	{
		super(0x0002);
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
	}
}
