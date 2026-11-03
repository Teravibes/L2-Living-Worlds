package org.l2jmobius.gameserver.fermata.polymorph;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0023}: the owner-only appearance companion, exactly 12 bytes. Carries the NPC id without the 1000000 bias, or 0 to clear. The value is frozen on the producing thread and the writer looks nothing up.
 */
public class FermataSelfPolymorph extends FermataServerPacket
{
	private final int _objectId;
	private final int _npcId;
	
	public FermataSelfPolymorph(Player owner)
	{
		super(0x0023);
		_objectId = owner.getObjectId();
		final NpcTemplate template = owner.getPolymorphTemplate();
		// FERMATA-ADAPT: the client model comes from the display id, as in NpcInfo. The two ids only differ for templates with a custom displayId.
		_npcId = template == null ? 0 : template.getDisplayId();
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeByte(1);
		buffer.writeInt(_objectId);
		buffer.writeInt(_npcId);
	}
}
