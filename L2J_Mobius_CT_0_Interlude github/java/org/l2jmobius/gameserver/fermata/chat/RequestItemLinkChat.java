package org.l2jmobius.gameserver.fermata.chat;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0002}: chat with item links resolved only from the sender's inventory. An un-negotiated request is dropped silently.
 */
public class RequestItemLinkChat extends ClientPacket
{
	private LinkedChatRequest _request;
	
	@Override
	protected void readImpl()
	{
		_request = LinkedChatRequest.parse(readBytes(remaining()), false);
		if (_request == null)
		{
			getClient().closeNow();
		}
	}
	
	@Override
	protected void runImpl()
	{
		final Player player = getPlayer();
		if ((_request != null) && FermataProtocol.supports(player, FermataProtocol.LINKED_ITEM_CHAT))
		{
			LinkedChatService.send(player, _request, true);
		}
	}
}
