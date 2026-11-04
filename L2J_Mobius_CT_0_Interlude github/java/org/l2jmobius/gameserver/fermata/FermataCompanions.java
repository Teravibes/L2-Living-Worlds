package org.l2jmobius.gameserver.fermata;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.armorsetaura.FermataArmorSetAura;
import org.l2jmobius.gameserver.fermata.polymorph.FermataSelfPolymorph;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.CharInfo;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;
import org.l2jmobius.gameserver.network.serverpackets.UserInfo;

/**
 * Sends the Fermata companions right after an appearance packet, on the same connection, so they follow every introduction and refresh to exactly that packet's recipients and in order. {@code GameClient.sendPacket} calls this only for a client with negotiated capabilities; the retail packet is unchanged.
 */
public final class FermataCompanions
{
	private FermataCompanions()
	{
	}
	
	public static void afterSend(GameClient client, ServerPacket packet)
	{
		if (packet instanceof UserInfo)
		{
			final Player subject = ((UserInfo) packet).getPlayer();
			if (client.hasFermataCapability(FermataProtocol.ARMOR_SET_AURA))
			{
				client.sendPacket(new FermataArmorSetAura(subject.getObjectId(), subject));
			}
			
			if (client.hasFermataCapability(FermataProtocol.SELF_POLYMORPH) && (subject == client.getPlayer()))
			{
				client.sendPacket(new FermataSelfPolymorph(subject));
			}
		}
		else if ((packet instanceof CharInfo) && client.hasFermataCapability(FermataProtocol.ARMOR_SET_AURA))
		{
			final CharInfo info = (CharInfo) packet;
			client.sendPacket(new FermataArmorSetAura(info.getSubjectObjectId(), info.getPlayer()));
		}
	}
}
