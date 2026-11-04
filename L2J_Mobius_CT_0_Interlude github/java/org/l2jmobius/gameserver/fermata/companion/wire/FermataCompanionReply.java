package org.l2jmobius.gameserver.fermata.companion.wire;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0060}: one canonical companion reply body from {@link CompanionWire}.
 */
public final class FermataCompanionReply extends FermataServerPacket
{
	private final byte[] _body;
	
	public FermataCompanionReply(byte[] body)
	{
		super(CompanionWire.OPCODE);
		_body = body;
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeBytes(_body);
	}
}
