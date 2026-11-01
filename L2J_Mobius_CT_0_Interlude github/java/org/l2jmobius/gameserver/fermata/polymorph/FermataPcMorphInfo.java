package org.l2jmobius.gameserver.fermata.polymorph;

import org.l2jmobius.commons.network.WritableBuffer;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.model.skill.AbnormalVisualEffect;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.ServerPackets;
import org.l2jmobius.gameserver.network.serverpackets.AbstractNpcInfo;

/**
 * The retail polymorph view: other players see a polymorphed player as an NPC with the player's object id and speeds.
 */
public class FermataPcMorphInfo extends AbstractNpcInfo
{
	private final Player _player;
	
	public FermataPcMorphInfo(Player player, NpcTemplate template)
	{
		super(player, false);
		_player = player;
		_displayId = template.getDisplayId();
		_rhand = template.getRHandId();
		_lhand = template.getLHandId();
		_collisionHeight = template.getFCollisionHeight();
		_collisionRadius = template.getFCollisionRadius();
	}
	
	@Override
	public void writeImpl(GameClient client, WritableBuffer buffer)
	{
		ServerPackets.NPC_INFO.writeId(this, buffer);
		buffer.writeInt(_player.getObjectId());
		buffer.writeInt(_displayId + 1000000);
		buffer.writeInt(1);
		buffer.writeInt(_x);
		buffer.writeInt(_y);
		buffer.writeInt(_z);
		buffer.writeInt(_heading);
		buffer.writeInt(0);
		buffer.writeInt(_mAtkSpd);
		buffer.writeInt(_pAtkSpd);
		buffer.writeInt(_runSpd);
		buffer.writeInt(_walkSpd);
		buffer.writeInt(_swimRunSpd);
		buffer.writeInt(_swimWalkSpd);
		buffer.writeInt(_flyRunSpd);
		buffer.writeInt(_flyWalkSpd);
		buffer.writeInt(_flyRunSpd);
		buffer.writeInt(_flyWalkSpd);
		buffer.writeDouble(_moveMultiplier);
		buffer.writeDouble(_player.getAttackSpeedMultiplier());
		buffer.writeDouble(_collisionRadius);
		buffer.writeDouble(_collisionHeight);
		buffer.writeInt(_rhand);
		buffer.writeInt(0);
		buffer.writeInt(_lhand);
		buffer.writeByte(1); // Name above character.
		buffer.writeByte(_player.isRunning());
		buffer.writeByte(_player.isInCombat());
		buffer.writeByte(_player.isAlikeDead());
		buffer.writeByte(0); // 0 = teleported, 1 = default, 2 = summoned.
		buffer.writeString(_name);
		buffer.writeString(_title);
		buffer.writeInt(0);
		buffer.writeInt(0);
		buffer.writeInt(0);
		buffer.writeInt(_player.isInvisible() ? _player.getAbnormalVisualEffects() | AbnormalVisualEffect.STEALTH.getMask() : _player.getAbnormalVisualEffects());
		buffer.writeInt(0);
		buffer.writeInt(0);
		buffer.writeInt(0);
		buffer.writeInt(0);
		buffer.writeByte(_player.isInsideZone(ZoneId.WATER) ? 1 : _player.isFlying() ? 2 : 0);
		buffer.writeByte(0);
		buffer.writeDouble(_collisionRadius);
		buffer.writeDouble(_collisionHeight);
		buffer.writeInt(0);
		buffer.writeInt(0);
	}
}
