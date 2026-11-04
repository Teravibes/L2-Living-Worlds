package org.l2jmobius.gameserver.fermata.companion.wire;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionApi;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionRequest;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0060}: one companion request, dropped unless the session negotiated bit 30. A malformed body closes the connection.
 */
public class RequestCompanion extends ClientPacket
{
	private final int _length;
	private CompanionRequest _request;
	
	public RequestCompanion(int length)
	{
		_length = length;
	}
	
	@Override
	protected void readImpl()
	{
		final byte[] bytes = readBytes(_length);
		try
		{
			_request = CompanionWire.request(bytes);
		}
		catch (IllegalArgumentException e)
		{
			_request = null;
		}
	}
	
	@Override
	protected void runImpl()
	{
		if (_request == null)
		{
			getClient().closeNow();
			return;
		}
		
		final Player player = getPlayer();
		if ((player == null) || !FermataProtocol.supports(player, FermataProtocol.COMPANIONS))
		{
			return;
		}
		
		// The retail pet-order rule: every operation except the Roster read clears spawn protection.
		if (CompanionWire.clearsSpawnProtection(_request))
		{
			player.onActionRequest();
		}
		
		CompanionApi.requests().handle(player, _request);
	}
}
