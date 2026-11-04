package org.l2jmobius.gameserver.fermata.targetframe;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0018}: a bounded, read-only look at the current selection's equipment.
 */
public class RequestTargetInspect extends ClientPacket
{
	public static final int PAYLOAD_LENGTH = 12;
	
	private int _targetId;
	private long _selection;
	
	@Override
	protected void readImpl()
	{
		_targetId = readInt();
		_selection = readLong();
	}
	
	@Override
	protected void runImpl()
	{
		final Player player = getPlayer();
		if ((player != null) && (_targetId > 0) && (_selection > 0))
		{
			TargetFrames.inspect(player, _targetId, _selection);
		}
	}
}
