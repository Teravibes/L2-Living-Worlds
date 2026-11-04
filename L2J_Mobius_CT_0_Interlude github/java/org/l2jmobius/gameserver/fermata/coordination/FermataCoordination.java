package org.l2jmobius.gameserver.fermata.coordination;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0014} snapshot and {@code 0xFD:0x0015} result: immutable bytes captured under the scope monitor.
 */
public class FermataCoordination extends FermataServerPacket
{
	private final byte[] _body;
	
	public FermataCoordination(int opcode, byte[] body)
	{
		super(opcode);
		_body = body;
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeBytes(_body);
	}
}
