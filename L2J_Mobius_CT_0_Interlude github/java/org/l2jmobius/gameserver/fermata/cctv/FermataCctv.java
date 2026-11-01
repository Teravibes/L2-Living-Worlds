package org.l2jmobius.gameserver.fermata.cctv;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.fermata.spectate.SpectateBudget;
import org.l2jmobius.gameserver.fermata.spectate.SpectateManager;
import org.l2jmobius.gameserver.fermata.spectate.SpectateWire;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0025}: one immutable CCTV event for one recipient. Delivery replaces a queued body once its window has closed, and a queued camera event with the newest sample.
 */
public final class FermataCctv extends FermataServerPacket
{
	private final byte[] _body;
	private final SpectateManager.Subscription _owner;
	private SpectateBudget _budget;

	public FermataCctv(byte[] body, SpectateBudget budget, SpectateManager.Subscription owner)
	{
		super(CctvWire.EVENT_OPCODE);
		_body = body;
		_budget = budget;
		_owner = owner;
	}

	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		try
		{
			buffer.writeBytes(_owner == null ? _body : _owner.filterPending(_body));
		}
		finally
		{
			releaseBudget();
			if ((_owner != null) && (_body[SpectateWire.KIND_OFFSET] == CctvWire.KIND_CAMERA))
			{
				_owner.cameraDelivered(ByteBuffer.wrap(_body).order(ByteOrder.LITTLE_ENDIAN).getInt(SpectateWire.EPOCH_OFFSET));
			}
		}
	}

	private synchronized void releaseBudget()
	{
		final SpectateBudget current = _budget;
		_budget = null;
		if (current != null)
		{
			current.release(_body.length);
		}
	}
}
