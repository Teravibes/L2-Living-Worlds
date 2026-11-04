package org.l2jmobius.gameserver.fermata.companion.abilities;

import org.l2jmobius.gameserver.fermata.companion.CapturedBeast;
import org.l2jmobius.gameserver.fermata.companion.CompanionService;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.skill.Skill;

/**
 * The one seam between the companion abilities and the companion core ({@link CapturedBeast}, {@link CompanionService}). Every family lookup, ability
 * skill lookup, cooldown start, cooldown query and Abilities push of the abilities layer goes through here:
 * <ul>
 * <li>{@link #familyOf}: {@link CapturedBeast#getFamilyId()} (an instanceof and a field read: combat listeners ask it per hit);</li>
 * <li>{@link #abilitySkill}: the ability's skill, always level 1 (09300-09408.xml has one level per family skill; the MP is a percent of the
 * companion's maximum MP paid in code, see {@link CompanionAbilityBook#mpCost});</li>
 * <li>{@link #startCooldown}: {@link CapturedBeast#startAbilityCooldown}, which persists the deadline through swaps, relogs and restarts;</li>
 * <li>{@link #cooldownRemaining}: {@link CapturedBeast#getAbilityCooldownRemaining};</li>
 * <li>{@link #pushAbilities}: {@link CompanionService#pushAbilities}.</li>
 * </ul>
 * Only a {@link CapturedBeast} is a companion: every other summon has no family, no ability cooldown, and keeps the ordinary reuse.
 */
public final class CompanionHooks
{
	private CompanionHooks()
	{
	}

	/**
	 * @param companion : A summon.
	 * @return Its family (0-32), or -1 for a summon that is no companion.
	 */
	public static int familyOf(Summon companion)
	{
		return (companion instanceof CapturedBeast beast) ? beast.getFamilyId() : -1;
	}

	/**
	 * @param companion : The companion.
	 * @param skillId : One of its family skills.
	 * @return The skill it uses (level 1), or null.
	 */
	public static Skill abilitySkill(Summon companion, int skillId)
	{
		return SkillData.getInstance().getSkill(skillId, 1);
	}

	/**
	 * Start an ability's cooldown. Called once per cast, where the skill's reuse would start.
	 * @param companion : The companion.
	 * @param skillId : The ability.
	 * @param ms : The cooldown.
	 * @return True when the companion's own cooldown was started; false for a summon that is no companion (which then starts its ordinary reuse).
	 */
	public static boolean startCooldown(Summon companion, int skillId, long ms)
	{
		if (!(companion instanceof CapturedBeast beast))
		{
			return false;
		}

		beast.startAbilityCooldown(skillId, ms);
		return true;
	}

	/**
	 * @param companion : The companion.
	 * @param skillId : The ability.
	 * @return The milliseconds left on its cooldown, 0 when ready (always 0 for a summon that is no companion).
	 */
	public static long cooldownRemaining(Summon companion, int skillId)
	{
		return (companion instanceof CapturedBeast beast) ? beast.getAbilityCooldownRemaining(skillId) : 0;
	}

	/**
	 * Tell the owner's client the abilities changed (a cooldown started).
	 * @param owner : The owner.
	 */
	public static void pushAbilities(Player owner)
	{
		CompanionService.getInstance().pushAbilities(owner);
	}
}
