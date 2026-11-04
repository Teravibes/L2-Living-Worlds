package org.l2jmobius.gameserver.fermata.spectate;

import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0008}: the admin's Exit. A stale generation is ignored.
 */
public class RequestStopSpectating extends ClientPacket
{
	public static final int PAYLOAD_LENGTH = 8;

	private long _generation;

	@Override
	protected void readImpl()
	{
		_generation = readLong();
	}

	@Override
	protected void runImpl()
	{
		if (_generation > 0)
		{
			SpectateManager.stop(getPlayer(), _generation, 0, false);
		}
	}
}
