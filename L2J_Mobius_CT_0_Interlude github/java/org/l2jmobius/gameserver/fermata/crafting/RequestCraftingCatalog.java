package org.l2jmobius.gameserver.fermata.crafting;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.fermata.crafting.FermataCraftingCatalog.Snapshot;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0014}: requests one bounded page of the recipe catalogue. A zero token closes the connection; without bits 19 and 9, faster than one per 100 ms or out of range: no reply.
 */
public class RequestCraftingCatalog extends ClientPacket
{
	public static final int PAYLOAD_LENGTH = 8;
	
	private int _request;
	private int _knownRevision;
	private int _page;
	
	@Override
	protected void readImpl()
	{
		_request = Short.toUnsignedInt(readShort());
		_knownRevision = readInt();
		_page = Short.toUnsignedInt(readShort());
		if (_request == 0)
		{
			getClient().closeNow();
		}
	}
	
	@Override
	protected void runImpl()
	{
		final GameClient client = getClient();
		if ((_request == 0) || !FermataProtocol.supports(client, FermataProtocol.CRAFTING_PLANNER | FermataProtocol.ATLAS) || !client.getFermataPacing().allowCraftingCatalog())
		{
			return;
		}
		
		final Player player = getPlayer();
		if (player == null)
		{
			return;
		}
		
		final Snapshot catalog = FermataCraftingCatalog.getInstance().snapshot();
		if (!catalog.available())
		{
			player.sendPacket(CraftingCatalog.unavailable(_request));
		}
		else if (_page < catalog.pageCount())
		{
			player.sendPacket((_page == 0) && (_knownRevision == catalog.revision()) ? CraftingCatalog.unchanged(_request, catalog) : CraftingCatalog.page(_request, catalog, _page));
		}
	}
}
