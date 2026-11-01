package org.l2jmobius.gameserver.fermata.warehouse;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x001E}: one frozen warehouse page, result, history page or close notice. Sent only by an authorized keeper visit.
 */
public class WarehouseBankReply extends FermataServerPacket
{
	private final byte[] _body;

	public WarehouseBankReply(long session, long request, WarehouseWire.Body body)
	{
		super(WarehouseWire.REPLY_OPCODE);
		_body = WarehouseWire.encode(session, request, body);
	}

	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeBytes(_body);
	}
}
