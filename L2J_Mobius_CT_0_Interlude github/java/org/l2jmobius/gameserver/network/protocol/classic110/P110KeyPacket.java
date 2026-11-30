package org.l2jmobius.gameserver.network.protocol.classic110;

import java.util.Arrays;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.config.ServerConfig;
import org.l2jmobius.gameserver.network.GameClient;

final class P110KeyPacket extends P110ServerPacket
{
	private final byte[] _keyPrefix;

	P110KeyPacket(byte[] key)
	{
		_keyPrefix = Arrays.copyOf(key, 8);
	}

	@Override
	public void writeImpl(GameClient client, WritableBuffer buffer)
	{
		buffer.writeByte(0x2E);
		buffer.writeByte(1); // Accepted revision.
		buffer.writeBytes(_keyPrefix);
		buffer.writeInt(1); // Encryption enabled.
		buffer.writeInt(ServerConfig.SERVER_ID);
		buffer.writeByte(1);
		buffer.writeInt(0); // No opcode obfuscation.
		buffer.writeByte(1); // Classic client data.
	}
}
