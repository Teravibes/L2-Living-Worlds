package org.l2jmobius.gameserver.fermata.atlas;

import org.l2jmobius.gameserver.data.xml.ItemData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x000C}: requests the Atlas sources of one static item. An unknown item gets no reply.
 */
public class RequestItemSources extends ClientPacket
{
	public static final int PAYLOAD_LENGTH = 4;
	
	private int _itemId;
	
	@Override
	protected void readImpl()
	{
		_itemId = readInt();
	}
	
	@Override
	protected void runImpl()
	{
		if ((_itemId <= 0) || !FermataProtocol.supports(getClient(), FermataProtocol.ATLAS) || (ItemData.getInstance().getTemplate(_itemId) == null))
		{
			return;
		}
		
		final Player player = getPlayer();
		if (player != null)
		{
			player.sendPacket(new ItemSources(FermataAtlasCatalog.getInstance(), _itemId));
		}
	}
}
