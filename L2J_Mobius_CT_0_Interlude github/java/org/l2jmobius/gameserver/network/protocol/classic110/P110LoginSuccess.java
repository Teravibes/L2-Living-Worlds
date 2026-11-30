package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.network.GameClient;

final class P110LoginSuccess extends P110ServerPacket
{
	static final P110LoginSuccess STATIC_PACKET = new P110LoginSuccess();

	private P110LoginSuccess()
	{
	}

	@Override
	public void writeImpl(GameClient client, WritableBuffer buffer)
	{
		buffer.writeByte(0x0A);
		buffer.writeInt(-1);
		buffer.writeInt(0);
	}
}
