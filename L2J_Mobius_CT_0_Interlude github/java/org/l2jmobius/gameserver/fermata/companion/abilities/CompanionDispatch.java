package org.l2jmobius.gameserver.fermata.companion.abilities;

import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.fermata.companion.CompanionLog;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.skill.targets.TargetType;

/**
 * The three places a cast calls into the companion abilities, each one range check for any other skill:
 * <ul>
 * <li>{@link #startCooldown} when the cast starts: the cooldown goes through {@link CompanionHooks};</li>
 * <li>{@link #targetList} from {@code Skill.getTargetList}, when the cast launches: the ability's real footprint ({@link CompanionTargets});</li>
 * <li>{@link #handler} from {@code CreatureCast.callSkill}, when it lands: the MP percent is paid, the Shark's habitat is checked again, the
 * family's script runs, the shots are spent and Spring Step (Antelope) follows.</li>
 * </ul>
 * Only a companion casting its own family's active is diverted; anything else casting 9310-9408 falls through to the ordinary handlers.
 */
public final class CompanionDispatch
{
	private static final CompanionLog LOGGER = new CompanionLog(CompanionDispatch.class.getName());

	/** One ability's landing. */
	@FunctionalInterface
	interface Script
	{
		void land(Landing landing);
	}

	private static final Script[] SCRIPTS = new Script[CompanionKit.LAST_ID - CompanionKit.FIRST_ID + 1];

		private CompanionDispatch()
	{
	}

	static synchronized void register(int skillId, Script script)
	{
		if (!CompanionKit.isActive(skillId))
		{
			throw new IllegalArgumentException("Not a companion active: " + skillId);
		}

		SCRIPTS[skillId - CompanionKit.FIRST_ID] = script;
	}

	/**
	 * @param skillId : A family active.
	 * @return Its script, or null.
	 */
	static Script script(int skillId)
	{
		return CompanionKit.isAbility(skillId) ? SCRIPTS[skillId - CompanionKit.FIRST_ID] : null;
	}

	/**
	 * @param caster : The caster.
	 * @param skill : The skill.
	 * @return True when the caster is a companion casting one of its own family's actives.
	 */
	static boolean isOwnAbility(Creature caster, Skill skill)
	{
		final int id = skill.getId();
		return CompanionKit.isActive(id) && caster instanceof Summon && CompanionKit.familyOf(caster) == CompanionKit.familyOfSkill(id);
	}

	/**
	 * Called by {@code Skill.getTargetList}.
	 * @param caster : The caster.
	 * @param target : The cast's target.
	 * @param skill : The skill.
	 * @return The ability's creatures, or null for every other cast.
	 */
	public static List<WorldObject> targetList(Creature caster, Creature target, boolean onlyFirst, Skill skill)
	{
		if (!CompanionKit.isAbility(skill.getId()) || !isOwnAbility(caster, skill))
		{
			return null;
		}

		final Creature[] resolved = CompanionTargets.resolve((Summon) caster, target, skill);
		final List<WorldObject> list = new ArrayList<>(resolved.length);
		for (Creature creature : resolved)
		{
			list.add(creature);
			if (onlyFirst)
			{
				break;
			}
		}
		
		return list;
	}

	/**
	 * Called by {@code Creature.callSkill} instead of {@code Skill.activateSkill}.
	 * @return True when this cast was a companion's own ability and has landed.
	 */
	public static boolean landIfAbility(Creature caster, Skill skill, List<WorldObject> targets)
	{
		if (!CompanionKit.isAbility(skill.getId()) || !isOwnAbility(caster, skill))
		{
			return false;
		}
		
		land((Summon) caster, skill, targets.toArray(new WorldObject[0]));
		return true;
	}

	/**
	 * Called by {@code CreatureCast.doCast} where Mobius starts a skill's reuse: a companion's own ability starts its cooldown through
	 * {@link CompanionHooks} (persisted by the core through swaps and relogs) and the owner is told.
	 * @param caster : The caster.
	 * @param skill : The skill being cast.
	 * @param reuseDelay : The reuse Mobius computed (static for the family skills).
	 * @return True when the companion's cooldown was started here (Mobius then starts nothing itself).
	 */
	public static boolean startCooldown(Creature caster, Skill skill, int reuseDelay)
	{
		if (!CompanionKit.isAbility(skill.getId()) || !isOwnAbility(caster, skill))
		{
			return false;
		}

		final Summon companion = (Summon) caster;
		if (!CompanionHooks.startCooldown(companion, skill.getId(), reuseDelay))
		{
			return false;
		}

		if (companion.getOwner() != null)
		{
			CompanionHooks.pushAbilities(companion.getOwner());
		}

		return true;
	}

	/**
	 * Land an ability.
	 * @param companion : The companion.
	 * @param skill : Its ability.
	 * @param objects : The creatures {@link #targetList} resolved at launch.
	 */
	static void land(Summon companion, Skill skill, WorldObject[] objects)
	{
		if (companion.isAlikeDead())
		{
			return;
		}

		final StatSet t = CompanionTuning.of(skill.getId());
		final Player owner = companion.getOwner();

		// An enemy ability whose enemy is gone (dead, out of reach) by the time it lands costs nothing; its cooldown already started.
		if (objects.length == 0 && CompanionTargets.shape(t).needsEnemy())
		{
			return;
		}

		final int cost = CompanionRules.mpCost(companion.getMaxMp(), t.getDouble("cmpMp", 0));
		if (cost > companion.getCurrentMp())
		{
			if (owner != null)
			{
				owner.sendPacket(SystemMessageId.NOT_ENOUGH_MP);
			}
			return;
		}
		companion.reduceCurrentMp(cost);

		int count = 0;
		final Creature[] targets = new Creature[objects.length];
		for (WorldObject object : objects)
		{
			if (object instanceof Creature creature)
			{
				targets[count++] = creature;
			}
		}

		final Creature[] landed = (count == targets.length) ? targets : java.util.Arrays.copyOf(targets, count);

		// The Shark only fights in water: whatever left the water during the cast is not struck.
		final Creature[] reachable = CompanionKit.is(companion, CompanionKit.SHARK) ? inWater(landed) : landed;
		
		// A footprint around the companion casts at SELF, where Mobius's callSkill does not tell the struck creatures they were attacked.
		if ((skill.getTargetType() == TargetType.SELF) && CompanionTargets.shape(t).isArea())
		{
			for (Creature creature : reachable)
			{
				CompanionCombat.engage(companion, creature);
			}
		}

		final Script script = script(skill.getId());
		if (script != null)
		{
			try
			{
				script.land(new Landing(companion, owner, skill, t, reachable));
			}
			catch (RuntimeException e)
			{
				LOGGER.error("Companion ability {} failed to land.", e, skill.getId());
			}
		}

		CompanionCombat.spendShots(companion, skill.isMagic());
		CompanionPresence.track(companion);
		afterAbility(companion);
	}

	/**
	 * Spring Step: an antelope is quicker and harder to hit for a moment after each commanded ability.
	 * @param companion : The companion that just used an ability.
	 * @return The Spring Step effect, or null for any other family.
	 */
	static BuffInfo afterAbility(Creature companion)
	{
		if (!CompanionKit.is(companion, CompanionKit.ANTELOPE))
		{
			return null;
		}

		return afterAbility(companion, SkillData.getInstance().getSkill(CompanionKit.passive(CompanionKit.ANTELOPE), 1));
	}

	/**
	 * @param companion : The companion that just used an ability.
	 * @param springStep : The Spring Step passive.
	 * @return The Spring Step effect, or null when the companion is not an antelope.
	 */
	static BuffInfo afterAbility(Creature companion, Skill springStep)
	{
		if (springStep == null || !CompanionKit.is(companion, CompanionKit.ANTELOPE))
		{
			return null;
		}

		return CompanionEffects.apply(companion, companion, springStep, 0, false, 0, 0);
	}

	private static Creature[] inWater(Creature[] creatures)
	{
		int count = 0;
		final Creature[] out = new Creature[creatures.length];
		for (Creature creature : creatures)
		{
			if (creature.isInsideZone(ZoneId.WATER))
			{
				out[count++] = creature;
			}
		}
		return (count == out.length) ? out : java.util.Arrays.copyOf(out, count);
	}
}
