package org.l2jmobius.gameserver.fermata.targetframe;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0022}: the view one player may have of the creature they have selected.
 */
public class FermataTargetFrame extends FermataServerPacket
{
	private final int _targetId;
	private final long _selection;
	private final TargetFrameView _view;
	
	public FermataTargetFrame(int targetId, long selection, TargetFrameView view)
	{
		super(0x0022);
		_targetId = targetId;
		_selection = selection;
		_view = view;
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeInt(_targetId);
		buffer.writeLong(_selection);
		_view.write(buffer);
	}
}
