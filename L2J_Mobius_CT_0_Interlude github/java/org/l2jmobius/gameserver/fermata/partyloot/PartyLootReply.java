package org.l2jmobius.gameserver.fermata.partyloot;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x001F}: one immutable history page, built outside inventory and ledger locks.
 */
public class PartyLootReply extends FermataServerPacket
{
	private final byte[] _body;
	
	public PartyLootReply(byte[] body)
	{
		super(LootWire.REPLY_OPCODE);
		if ((body.length < 18) || (body.length > LootWire.MAX_BODY))
		{
			throw new IllegalArgumentException("party loot body");
		}
		
		_body = body;
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeBytes(_body);
	}
}
