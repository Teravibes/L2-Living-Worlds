package org.l2jmobius.gameserver.fermata.equipmentpreview;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.fermata.equipmentpreview.EquipmentProjection.Outcome;
import org.l2jmobius.gameserver.fermata.equipmentpreview.EquipmentProjection.SkillChange;
import org.l2jmobius.gameserver.fermata.equipmentpreview.EquipmentProjection.StatPair;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0012}: the current and projected stats of one hypothetical equip.
 */
public class FermataEquipmentPreview extends FermataServerPacket
{
	private final int _objectId;
	private final Outcome _outcome;
	
	public FermataEquipmentPreview(int objectId, Outcome outcome)
	{
		super(0x0012);
		_objectId = objectId;
		_outcome = outcome;
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		final boolean ok = _outcome.result() == EquipmentProjection.RESULT_OK;
		buffer.writeInt(_objectId);
		buffer.writeByte(ok ? _outcome.slot() : EquipmentProjection.AUTOMATIC_SLOT);
		buffer.writeByte(_outcome.result());
		buffer.writeByte(ok ? _outcome.flags() & 0x7F : 0);
		buffer.writeShort(_outcome.stats().size());
		for (StatPair stat : _outcome.stats())
		{
			buffer.writeByte(stat.id());
			buffer.writeInt(stat.current());
			buffer.writeInt(stat.projected());
		}
		
		buffer.writeByte(_outcome.replacedObjectIds().size());
		for (int objectId : _outcome.replacedObjectIds())
		{
			buffer.writeInt(objectId);
		}
		
		buffer.writeByte(_outcome.skills().size());
		for (SkillChange skill : _outcome.skills())
		{
			buffer.writeInt(skill.skillId());
			buffer.writeByte(skill.level());
			buffer.writeByte(skill.gained() ? 1 : 0);
		}
	}
}
