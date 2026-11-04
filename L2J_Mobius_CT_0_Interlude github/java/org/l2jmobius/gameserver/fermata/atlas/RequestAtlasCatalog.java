package org.l2jmobius.gameserver.fermata.atlas;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x000B}: requests one Atlas catalogue page. The known revision is read but not used: every accepted request returns the full page with the current revision. Faster than one per 100 ms or out of range: no reply.
 */
public class RequestAtlasCatalog extends ClientPacket
{
	public static final int PAYLOAD_LENGTH = 6;
	
	private int _page;
	
	@Override
	protected void readImpl()
	{
		readInt(); // Known revision.
		_page = Short.toUnsignedInt(readShort());
	}
	
	@Override
	protected void runImpl()
	{
		final GameClient client = getClient();
		if (!FermataProtocol.supports(client, FermataProtocol.ATLAS) || !client.getFermataPacing().allowAtlasPage())
		{
			return;
		}
		
		final Player player = getPlayer();
		final FermataAtlasCatalog catalog = FermataAtlasCatalog.getInstance();
		if ((player != null) && (_page < catalog.pageCount()))
		{
			player.sendPacket(new AtlasCatalog(catalog, _page));
		}
	}
}
