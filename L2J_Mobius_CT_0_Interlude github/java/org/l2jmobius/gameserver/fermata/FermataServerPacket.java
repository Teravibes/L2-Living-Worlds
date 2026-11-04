package org.l2jmobius.gameserver.fermata;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.ServerPacket;

/**
 * Base of every server-to-client Fermata packet: writes the {@code 0xFD} envelope and the sub-opcode.
 */
public abstract class FermataServerPacket extends ServerPacket
{
	private final int _opcode;
	
	protected FermataServerPacket(int opcode)
	{
		_opcode = opcode;
	}
	
	@Override
	protected final void writeImpl(GameClient client, WritableBuffer buffer) throws Exception
	{
		buffer.writeByte(FermataProtocol.ENVELOPE_OPCODE);
		buffer.writeShort(opcode());
		writeBody(client, buffer);
	}
	
	/**
	 * @return the sub-opcode. A family whose sub-opcode depends on the moment of writing may override this.
	 */
	protected int opcode()
	{
		return _opcode;
	}
	
	protected abstract void writeBody(GameClient client, WritableBuffer buffer) throws Exception;
}
