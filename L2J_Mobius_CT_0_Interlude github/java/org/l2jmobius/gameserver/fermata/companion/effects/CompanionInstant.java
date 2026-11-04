package org.l2jmobius.gameserver.fermata.companion.effects;

import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.conditions.Condition;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.StatSet;

/**
 * The instant effects of the companion abilities (param {@code kind}): REMOVE_TARGET drops the target's own target, ABORT_CAST interrupts its cast.
 */
public class CompanionInstant extends AbstractEffect
{
	private final String _kind;
	
	public CompanionInstant(Condition attachCond, Condition applyCond, StatSet set, StatSet params)
	{
		super(attachCond, applyCond, set, params);
		_kind = params.getString("kind", "REMOVE_TARGET");
	}
	
	@Override
	public boolean isInstant()
	{
		return true;
	}
	
	@Override
	public void onStart(Creature effector, Creature effected, Skill skill)
	{
		if ("ABORT_CAST".equals(_kind))
		{
			if (effected.isCastingNow())
			{
				effected.abortCast();
			}
			
			return;
		}
		
		effected.setTarget(null);
		effected.abortAttack();
		effected.abortCast();
		if (!effected.isPlayer())
		{
			effected.getAI().setIntention(Intention.ACTIVE);
		}
	}
	
	@Override
	public org.l2jmobius.gameserver.model.effects.EffectType getEffectType()
	{
		return org.l2jmobius.gameserver.model.effects.EffectType.NONE;
	}
}
