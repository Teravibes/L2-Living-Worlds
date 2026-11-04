package org.l2jmobius.gameserver.fermata.raidstatus;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.function.BooleanSupplier;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0040}-{@code 0x0046}. Frozen data guarded when the queued packet is written: revocation never leaks old rows, it writes a Revoke (kind 6) instead.
 */
public class RaidStatusReply extends FermataServerPacket
{
	private final byte[] _body;
	private final BooleanSupplier _current;
	private byte[] _output;
	
	public RaidStatusReply(byte[] body, BooleanSupplier current)
	{
		super(RaidWire.BASE_OPCODE);
		if ((body.length < 34) || (body.length > RaidWire.MAX_BODY))
		{
			throw new IllegalArgumentException("raid body");
		}
		
		_body = body;
		_current = current;
	}
	
	/**
	 * The sub-opcode depends on the decision taken when the packet is written, and {@code FermataServerPacket} writes the sub-opcode first.
	 */
	@Override
	protected int opcode()
	{
		_output = _body;
		if (!_current.getAsBoolean())
		{
			final ByteBuffer header = ByteBuffer.wrap(_body).order(ByteOrder.LITTLE_ENDIAN);
			final long token = header.getLong();
			final long generation = header.getLong();
			final long epoch = header.getLong();
			final long revision = header.getLong();
			_output = RaidWire.result(token, generation, epoch, revision, 6, RaidWire.CHANGED);
		}
		
		return RaidWire.BASE_OPCODE + Byte.toUnsignedInt(_output[32]);
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeBytes(_output);
	}
}
