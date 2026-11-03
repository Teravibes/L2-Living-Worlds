package org.l2jmobius.gameserver.fermata.companion.hooks;

import org.l2jmobius.gameserver.model.actor.Attackable;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Playable;
import org.l2jmobius.gameserver.model.zone.ZoneId;

/**
 * The two target eligibility rules the companion footprints share with the area skills.
 */
public final class CompanionCastRules
{
	private CompanionCastRules()
	{
	}
	
	/**
	 * @return True when an area ability of the caster may strike this creature: the attackability an area skill uses without force, plus peace zones.
	 */
	public static boolean isFootprintEligible(Creature caster, Creature creature)
	{
		if ((creature == caster) || creature.isDead() || !creature.isSpawned())
		{
			return false;
		}
		
		if (caster instanceof Playable)
		{
			// FERMATA-ADAPT: this uses isAutoAttackable; check it matches this pack's PvP rules.
			if (!((creature instanceof Attackable) || (creature instanceof Playable)) || !creature.isAutoAttackable(caster))
			{
				return false;
			}
		}
		else if (!((caster instanceof Attackable) && (creature instanceof Playable)))
		{
			return false;
		}
		
		return !isPeaceProtected(caster, creature);
	}
	
	/**
	 * @return True when the caster may aim an ability at this creature at all (a forced attack counts).
	 */
	public static boolean isMainTargetEligible(Creature caster, Creature creature)
	{
		return (creature != caster) && (creature.isAutoAttackable(caster) || (creature instanceof Playable)) && !isPeaceProtected(caster, creature);
	}
	
	private static boolean isPeaceProtected(Creature caster, Creature creature)
	{
		return (creature instanceof Playable) && (creature.isInsideZone(ZoneId.PEACE) || caster.isInsideZone(ZoneId.PEACE));
	}
}
