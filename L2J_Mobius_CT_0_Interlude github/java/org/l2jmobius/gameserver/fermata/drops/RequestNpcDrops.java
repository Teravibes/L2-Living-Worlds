package org.l2jmobius.gameserver.fermata.drops;

import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.fermata.FermataProtocol;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0004}: asks for one attackable monster template's drop table. Anything that is not an existing monster template gets no reply, so a client learns nothing about other templates. A read: it changes no gameplay state.
 */
public class RequestNpcDrops extends ClientPacket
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
		if (_npcId <= 0)
		{
			return;
		}
		
		final Player player = getPlayer();
		if ((player == null) || !FermataProtocol.supports(getClient(), FermataProtocol.NPC_DROPS))
		{
			return;
		}
		
		final NpcTemplate template = NpcData.getInstance().getTemplate(_npcId);
		if ((template != null) && FermataNpcTypes.isMonsterType(template.getType()))
		{
			player.sendPacket(new NpcDrops(template));
		}
	}
}
