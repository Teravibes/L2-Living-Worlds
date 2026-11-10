/*
 * Copyright (c) 2013 L2jMobius
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package org.l2jmobius.gameserver.managers;

import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.model.skill.AbnormalType;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.targets.TargetType;

/**
 * Public skill checks the Phantom AI itself uses, so modules (for example a per-alt skills tab) can list exactly the
 * skills the AI may cast and never drift out of sync with the engine. Only the fixed facts about a skill are checked
 * here; what changes from moment to moment (MP, reuse, range, conditions, a target already debuffed) stays in the engine.
 */
public final class PhantomSkillChecks
{
	private PhantomSkillChecks()
	{
	}

	/**
	 * Whether the skill fallback may ever cast {@code skill} outside an Olympiad match: the same per-skill test
	 * {@link PhantomPlaystyleEngine#pickFallback} applies to every learned skill. A skill the class playstyle lists is
	 * left to the playstyle and skipped by the fallback, so check {@code PhantomPlaystyleData.getPlaystyle()} for those.
	 * @param skill a learned skill
	 * @return {@code true} if the fallback can pick it
	 */
	public static boolean isFallbackCandidate(Skill skill)
	{
		return isFallbackCandidate(skill, false);
	}

	/**
	 * Whether the skill fallback may ever cast {@code skill}. Area and aura attacks are only picked in an Olympiad match,
	 * where the opponent is the only one they can hit (FPC-129).
	 * @param skill a learned skill
	 * @param olympiad {@code true} for an Olympiad match
	 * @return {@code true} if the fallback can pick it
	 */
	public static boolean isFallbackCandidate(Skill skill, boolean olympiad)
	{
		if ((skill == null) || PhantomSkillFallbackRules.neverCast(skill.getId()) || skill.isPassive() || skill.isToggle() || skill.isDance() || skill.isChanneling() || skill.isSuicideAttack())
		{
			return false;
		}
		if (((skill.getTargetType() != TargetType.ONE) && !(olympiad && isAreaAttack(skill))) || !skill.hasNegativeEffect() || skill.hasEffectType(EffectType.HATE) || (skill.getAbnormalType() == AbnormalType.SLEEP))
		{
			return false;
		}
		// With the combat controller (the default) only ordinary damage skills qualify.
		return !FakePlayersConfig.PHANTOM_COMBAT_CONTROLLER || isOrdinaryAttack(skill);
	}

	/**
	 * @param skill a skill
	 * @return {@code true} for an area or aura target type
	 */
	public static boolean isAreaAttack(Skill skill)
	{
		switch (skill.getTargetType())
		{
			case AREA:
			case AURA:
			case FRONT_AREA:
			case FRONT_AURA:
			case BEHIND_AREA:
			case BEHIND_AURA:
			{
				return true;
			}
			default:
			{
				return false;
			}
		}
	}

	/**
	 * @param skill a skill
	 * @return {@code true} for a damage skill the engine treats as an ordinary attack (magic or physical damage, HP link,
	 *         death link or drain)
	 */
	public static boolean isOrdinaryAttack(Skill skill)
	{
		return PhantomManager.isAttackSpell(skill) && skill.hasEffectType(EffectType.MAGICAL_ATTACK, EffectType.PHYSICAL_ATTACK, EffectType.PHYSICAL_ATTACK_HP_LINK, EffectType.DEATH_LINK, EffectType.HP_DRAIN);
	}
}
