package org.l2jmobius.gameserver.fermata;

import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.enums.SkillFinishType;
import org.l2jmobius.gameserver.network.clientpackets.ClientPacket;

/**
 * Fermata {@code 0xFD:0x0001}: removes one exact ordinary buff from the sender. Anything that no longer matches is a no-op.
 */
public class RequestRemoveBuff extends ClientPacket
{
	public static final int PAYLOAD_LENGTH = 6;
	
	private int _skillId;
	private int _skillLevel;
	
	@Override
	protected void readImpl()
	{
		_skillId = readInt();
		_skillLevel = Short.toUnsignedInt(readShort());
	}
	
	@Override
	protected void runImpl()
	{
		if ((_skillId <= 0) || (_skillLevel <= 0))
		{
			return;
		}
		
		final Player player = getPlayer();
		if (player == null)
		{
			return;
		}
		
		for (BuffInfo info : player.getEffectList().getEffects())
		{
			final Skill skill = info.getSkill();
			if ((skill.getId() == _skillId) && (skill.getLevel() == _skillLevel) && info.isInUse() && !skill.isPassive() && !skill.isToggle() && !skill.isDebuff() && skill.canBeDispeled())
			{
				player.getEffectList().stopSkillEffects(SkillFinishType.REMOVED, skill);
				return;
			}
		}
	}
}
