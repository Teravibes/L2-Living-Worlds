package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/** Classic empty stop request delegates the native stop/broadcast operation. */
final class P110StopMove extends ClientPacket
{
	@Override protected void readImpl() { }
	@Override protected void runImpl()
	{
		final var player = getPlayer();
		if (player != null) player.stopMove(new Location(player.getX(), player.getY(), player.getZ(), player.getHeading()));
	}
}
