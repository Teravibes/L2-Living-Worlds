package org.l2jmobius.gameserver.fermata.monsterdebuffs;

import java.util.List;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.fermata.FermataServerPacket;
import org.l2jmobius.gameserver.network.GameClient;

/**
 * Fermata {@code 0xFD:0x0016}: one complete replacement of the selected monster's visible debuffs.
 */
public class FermataMonsterDebuffSnapshot extends FermataServerPacket
{
	public static final int MAX_EFFECTS = 32;
	
	public record Effect(int skillId, int skillLevel, int remainingSeconds)
	{
	}
	
	private final int _targetObjectId;
	private final List<Effect> _effects;
	
	public FermataMonsterDebuffSnapshot(int targetObjectId, List<Effect> effects)
	{
		super(0x0016);
		_targetObjectId = targetObjectId;
		_effects = effects;
	}
	
	@Override
	protected void writeBody(GameClient client, WritableBuffer buffer)
	{
		buffer.writeInt(_targetObjectId);
		buffer.writeShort(_effects.size());
		for (Effect effect : _effects)
		{
			buffer.writeInt(effect.skillId());
			buffer.writeShort(effect.skillLevel());
			buffer.writeInt(effect.remainingSeconds());
		}
	}
}
