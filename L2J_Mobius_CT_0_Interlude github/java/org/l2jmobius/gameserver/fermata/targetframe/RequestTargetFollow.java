package org.l2jmobius.gameserver.fermata.targetframe;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0019}: the ordinary non-attacking follow of the current selection.
 */
public class RequestTargetFollow extends ClientPacket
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
			TargetFrames.follow(player, _targetId, _selection);
		}
	}
}
