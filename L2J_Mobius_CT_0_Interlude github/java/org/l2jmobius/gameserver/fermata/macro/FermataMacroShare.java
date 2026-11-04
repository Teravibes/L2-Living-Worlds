package org.l2jmobius.gameserver.fermata.macro;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x000D}: one immutable delivery from the macro relay.
 */
public class FermataMacroShare extends FermataServerPacket
{
	private final byte[] _body;
	
	public FermataMacroShare(byte[] body)
	{
		super(MacroShareWire.SERVER_OPCODE);
		_body = body;
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeBytes(_body);
	}
}
