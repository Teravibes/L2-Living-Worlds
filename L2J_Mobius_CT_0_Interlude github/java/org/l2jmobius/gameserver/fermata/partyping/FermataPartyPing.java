package org.l2jmobius.gameserver.fermata.partyping;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0017}: one immutable relayed party ping, shared by every recipient of one request.
 */
public class FermataPartyPing extends FermataServerPacket
{
	private final byte[] _body;
	
	public FermataPartyPing(byte[] body)
	{
		super(PartyPingWire.NOTICE_OPCODE);
		_body = body;
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeBytes(_body);
	}
}
