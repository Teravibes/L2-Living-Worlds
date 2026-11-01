package org.l2jmobius.gameserver.fermata.companion.hooks;

import java.util.List;

import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.fermata.FermataConfig;
import org.l2jmobius.gameserver.fermata.companion.CapturedBeast;
import org.l2jmobius.gameserver.fermata.companion.CompanionService;
import org.l2jmobius.gameserver.fermata.companion.CompanionSkills;
import org.l2jmobius.gameserver.fermata.companion.abilities.CompanionDispatch;
import org.l2jmobius.gameserver.model.skill.Skill;

/**
 * The one-line calls Mobius's cast and combat code makes into the companions. Each is an id range check or a type check for anything else.
 */
public final class CompanionBridge
{
	private CompanionBridge()
	{
	}
	
	/**
	 * {@code Creature.checkDoCastConditions}: Tame Beast, Beast Lore and Call Companion's cast-start checks.
	 */
	public static boolean canCast(Creature caster, Skill skill)
	{
		if (!CompanionSkills.isCoreSkill(skill))
		{
			return true;
		}
		
		final Player player = caster.isPlayer() ? caster.asPlayer() : null;
		if (player == null)
		{
			return false;
		}
		
		final Creature target = (skill.getId() == CompanionSkills.CALL_COMPANION) ? player : ((player.getTarget() != null) && player.getTarget().isCreature()) ? player.getTarget().asCreature() : null;
		return CompanionService.getInstance().canCast(player, target, skill);
	}
	
	/**
	 * {@code Creature.beginCast}: the channel lengths are server tuning.
	 */
	public static int castTime(Skill skill, int skillTime)
	{
		return CompanionSkills.castTime(skill, skillTime);
	}
	
	/**
	 * {@code Creature.beginCast}, where the reuse starts.
	 * @return True when a companion's own ability started its persisted cooldown.
	 */
	public static boolean startCooldown(Creature caster, Skill skill, int reuseDelay)
	{
		return caster.isSummon() && CompanionDispatch.startCooldown(caster, skill, reuseDelay);
	}
	
	/**
	 * {@code Creature.abortCast}.
	 */
	public static void onCastStopped(Creature caster, Skill skill)
	{
		if ((skill == null) || !caster.isPlayer() || !CompanionSkills.isCoreSkill(skill))
		{
			return;
		}
		
		final Player player = caster.asPlayer();
		final Creature target = ((player.getTarget() != null) && player.getTarget().isCreature()) ? player.getTarget().asCreature() : null;
		CompanionService.getInstance().onCastStopped(player, skill, target);
	}
	
	/**
	 * {@code Creature.callSkill}, before anything else.
	 * @return True when a core skill landed here; the rest of {@code callSkill} would provoke its target.
	 */
	public static boolean landCoreSkill(Creature caster, Skill skill, List<WorldObject> targets)
	{
		if (!CompanionSkills.isCoreSkill(skill))
		{
			return false;
		}
		
		if (caster.isPlayer() && FermataConfig.COMPANIONS_ENABLED)
		{
			CompanionService.getInstance().onSkillLanded(caster.asPlayer(), skill, targets);
		}
		
		return true;
	}
	
	/**
	 * {@code Creature.callSkill}, in place of {@code Skill.activateSkill}.
	 * @return True when a companion's ability landed through its family script.
	 */
	public static boolean landAbility(Creature caster, Skill skill, List<WorldObject> targets)
	{
		return caster.isSummon() && CompanionDispatch.landIfAbility(caster, skill, targets);
	}
	
	/**
	 * {@code Creature.reduceCurrentHp}: the out-of-combat clock of a Call. A damage over time tick does not count as fighting.
	 */
	public static void noteCombat(Creature target, Creature attacker, boolean isDOT)
	{
		if (isDOT)
		{
			return;
		}
		
		if (target.isPlayer())
		{
			CompanionService.getInstance().noteCombat(target.asPlayer());
		}
		
		if ((attacker != null) && attacker.isPlayer())
		{
			CompanionService.getInstance().noteCombat(attacker.asPlayer());
		}
	}
	
	/**
	 * {@code WaterZone.onEnter} and {@code onExit}.
	 */
	public static void onWaterChanged(Creature creature)
	{
		if (creature.isPlayer() && (creature.asPlayer().getSummon() instanceof CapturedBeast))
		{
			CompanionService.getInstance().onWaterChanged(creature.asPlayer());
		}
	}
}
