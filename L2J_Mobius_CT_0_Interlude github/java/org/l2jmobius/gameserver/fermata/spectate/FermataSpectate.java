package org.l2jmobius.gameserver.fermata.spectate;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x000B}: one immutable observation body for one recipient. Delivery replaces a queued body once its observation has ended.
 */
public final class FermataSpectate extends FermataServerPacket
{
	private final byte[] _body;
	private final SpectateManager.Subscription _owner;
	private SpectateBudget _budget;

	public FermataSpectate(byte[] body, SpectateBudget budget, SpectateManager.Subscription owner)
	{
		super(SpectateWire.OPCODE);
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
