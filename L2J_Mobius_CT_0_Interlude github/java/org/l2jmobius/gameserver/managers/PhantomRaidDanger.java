/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.managers;

import java.util.Collection;

import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.model.skill.Skill;

/**
 * Which raid boss casts a party's ranged members step out of, and what a boss's own skills make dangerous around it
 * (FPC-474). An area cast that deals damage, disables (stun, paralysis, sleep, fear, silence) or strips buffs is worth
 * leaving. An area root is not: walking out of a root is impossible and standing in one does not hurt. The positions
 * themselves are {@link PhantomRaidRing}.
 */
public final class PhantomRaidDanger
{
	/** A cast counts as an area cast from this radius on (also catches splash on a single target skill). */
	public static final int AREA_MIN_RADIUS = 150;

	private PhantomRaidDanger()
	{
	}

	/**
	 * @param skill a cast
	 * @return whether standing in its area is worth leaving: it covers an area, and it damages, disables or strips buffs
	 */
	public static boolean dangerous(Skill skill)
	{
		if ((skill == null) || (!skill.isAOE() && (skill.getAffectRange() < AREA_MIN_RADIUS)))
		{
			return false;
		}
		if (skill.hasEffectType(EffectType.MAGICAL_ATTACK, EffectType.PHYSICAL_ATTACK, EffectType.PHYSICAL_ATTACK_HP_LINK, EffectType.HP_DRAIN, EffectType.DEATH_LINK))
		{
			return true;
		}
		if (skill.hasEffectType(EffectType.STUN, EffectType.PARALYZE, EffectType.SLEEP, EffectType.FEAR, EffectType.MUTE))
		{
			return true;
		}
		// A buff strip (Cancel, Anti-Music, a dispel bomb): an area cast hits the boss's enemies around it, never itself.
		return skill.hasEffectType(EffectType.DISPEL, EffectType.DISPEL_BY_SLOT, EffectType.STEAL_ABNORMAL);
	}

	/** @return whether the cast's area is centred on its target (a blast on the tank) rather than on the caster */
	public static boolean targetCentred(Skill skill)
	{
		switch (skill.getTargetType())
		{
			case AREA:
			case FRONT_AREA:
			case BEHIND_AREA:
			case ONE:
			{
				return true;
			}
			default:
			{
				return false;
			}
		}
	}

	/** @return whether the cast's area is only behind the caster */
	public static boolean behindOnly(Skill skill)
	{
		switch (skill.getTargetType())
		{
			case BEHIND_AURA:
			case BEHIND_AREA:
			{
				return true;
			}
			default:
			{
				return false;
			}
		}
	}

	/** @return whether the cast's area is only in front of the caster */
	public static boolean frontOnly(Skill skill)
	{
		switch (skill.getTargetType())
		{
			case FRONT_AURA:
			case FRONT_AREA:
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
	 * Reads a boss's skill list once: the largest dangerous area around the boss itself, and whether it strikes behind.
	 * Front attacks need no entry: the front cone is always left to the tank.
	 * @param skills the boss's skills
	 * @return the danger around it
	 */
	public static PhantomRaidRing.Danger danger(Collection<Skill> skills)
	{
		if (skills == null)
		{
			return PhantomRaidRing.Danger.NONE;
		}
		int round = 0;
		boolean behind = false;
		for (Skill skill : skills)
		{
			if ((skill == null) || skill.isPassive() || !dangerous(skill) || targetCentred(skill) || frontOnly(skill))
			{
				continue;
			}
			if (behindOnly(skill))
			{
				behind = true;
				continue;
			}
			round = Math.max(round, skill.getAffectRange());
		}
		return new PhantomRaidRing.Danger(round, behind);
	}
}
