package org.l2jmobius.gameserver.fermata.autouse;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0024}: one complete eight-slot snapshot that replaces every row atomically.
 */
public class AutoUseSnapshot extends FermataServerPacket
{
	private final byte[] _body;

	public AutoUseSnapshot(byte[] body)
	{
		super(AutoUseWire.REPLY_OPCODE);
		AutoUseWire.validateSnapshot(body);
		_body = body.clone();
	}

	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeBytes(_body);
	}
}
