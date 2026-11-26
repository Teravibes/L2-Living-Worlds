package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

/** Packet with a dedicated P110 serializer. */
public abstract class P110ServerPacket extends ServerPacket
{
	@Override
	public abstract void writeImpl(GameClient client, WritableBuffer buffer);
}
