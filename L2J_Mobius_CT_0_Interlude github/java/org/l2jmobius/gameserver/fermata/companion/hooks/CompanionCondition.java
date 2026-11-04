package org.l2jmobius.gameserver.fermata.companion.hooks;

import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.item.ItemTemplate;
import org.l2jmobius.gameserver.model.conditions.Condition;
import org.l2jmobius.gameserver.model.skill.Skill;

/**
 * A stat function condition decided by code.
 */
public final class CompanionCondition extends Condition
{
	@FunctionalInterface
	public interface Rule
	{
		boolean test(Creature effector, Creature effected, Skill skill);
	}
	
	private final Rule _rule;
	
	public CompanionCondition(Rule rule)
	{
		_rule = rule;
	}
	
	@Override
	public boolean testImpl(Creature effector, Creature effected, Skill skill, ItemTemplate item)
	{
		return _rule.test(effector, effected, skill);
	}
}
