package org.l2jmobius.gameserver.fermata.chat;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x000A}: chat with item and skill links. The request carries ids only; levels and item fields come from the authenticated player. An un-negotiated request is dropped silently.
 */
public class RequestLinkedChat extends ClientPacket
{
	private LinkedChatRequest _request;
	
	@Override
	protected void readImpl()
	{
		_request = LinkedChatRequest.parse(readBytes(remaining()), true);
		if (_request == null)
		{
			getClient().closeNow();
		}
	}
	
	@Override
	protected void runImpl()
	{
		final Player player = getPlayer();
		if ((_request != null) && FermataProtocol.supports(player, FermataProtocol.LINKED_CHAT))
		{
			LinkedChatService.send(player, _request, false);
		}
	}
}
