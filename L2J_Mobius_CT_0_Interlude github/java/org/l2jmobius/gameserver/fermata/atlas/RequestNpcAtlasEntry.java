package org.l2jmobius.gameserver.fermata.atlas;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.fermata.atlas.FermataAtlasCatalog.EntryData;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x000D}: requests one monster's Atlas entry. An NPC outside the catalogue gets no reply.
 */
public class RequestNpcAtlasEntry extends ClientPacket
{
	public static final int PAYLOAD_LENGTH = 4;
	
	private int _npcId;
	
	@Override
	protected void readImpl()
	{
		_npcId = readInt();
	}
	
	@Override
	protected void runImpl()
	{
		if ((_npcId <= 0) || !FermataProtocol.supports(getClient(), FermataProtocol.ATLAS))
		{
			return;
		}
		
		final FermataAtlasCatalog catalog = FermataAtlasCatalog.getInstance();
		final EntryData entry = catalog.entry(_npcId);
		final Player player = getPlayer();
		if ((entry != null) && (player != null))
		{
			player.sendPacket(new NpcAtlasEntry(catalog.revision(), _npcId, entry));
		}
	}
}
