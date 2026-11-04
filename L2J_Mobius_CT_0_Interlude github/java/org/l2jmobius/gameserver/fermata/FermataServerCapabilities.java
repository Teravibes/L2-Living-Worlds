package org.l2jmobius.gameserver.fermata;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0013}: confirms the families enabled for this connection.
 */
public class FermataServerCapabilities extends FermataServerPacket
{
	private final int _capabilities;
	
	public FermataServerCapabilities(int capabilities)
	{
		super(0x0013);
		_capabilities = capabilities;
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeInt(FermataProtocol.PROTOCOL_REVISION);
		buffer.writeInt(_capabilities);
	}
}
