package org.l2jmobius.gameserver.fermata.companion.abilities;

import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.model.StatSet;
import org.l2jmobius.gameserver.fermata.companion.CompanionLog;
import org.l2jmobius.gameserver.fermata.companion.abilities.CompanionTargets.Shape;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionApi;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionReason;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.model.WorldObject;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Playable;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.skill.Skill;

/**
 * The companion ability book ({@link CompanionApi.AbilityBook}): the family skill ids and the commanded cast. A cast is validated here (family,
 * state, cooldown on the companion's own reuse map, MP percent, target, range, habitat, peace) and then started through the summon AI exactly like
 * a pet skill from {@code ActionUse} ({@code getAI().tryToCast}); the cast lands through {@link CompanionDispatch}.
 * <p>
 * Everything this layer needs from the core goes through {@link CompanionHooks} (family, ability skill, cooldowns, the Abilities push). Calls the
 * core makes besides the {@link CompanionApi} interface: {@link #mpCost} for the Abilities view (the MP is a percent of the companion's maximum MP,
 * paid in code, so the skill's {@code mpConsume} is 0), {@link #attackRange} from the companion's status for Windcaller,
 * {@link #onCompanionSummoned} once it is in the world, {@link #onCompanionRemoved} on every departure, and {@link #onSkillsReloaded} after the
 * admin skill reload.
 */
public final class CompanionAbilityBook implements CompanionApi.AbilityBook
{
	private static final CompanionLog LOGGER = new CompanionLog(CompanionAbilityBook.class.getName());

	/** How far a commanded enemy may be from the companion when the command is given (it walks the rest of the way to its cast range). */
	static final int COMMAND_RANGE = 1500;

	private static final CompanionAbilityBook INSTANCE = new CompanionAbilityBook();

	private static boolean _registered;

	/**
	 * Register the book and wire the passives. Called once at server start, after the skill table and the handlers loaded.
	 */
	public static synchronized void register()
	{
		if (_registered)
		{
			return;
		}

		_registered = true;
		CompanionTuning.load();
		KitsAnimals.register();
		KitsBeasts.register();
		CompanionPassives.attach();
		CompanionApi.registerAbilities(INSTANCE);
		LOGGER.info("Loaded {} companion family kits.", CompanionKit.FAMILY_COUNT);
	}

	/**
	 * Call after the skill table reloaded: the companion numbers are read again and the reloaded skills get their code-decided funcs.
	 */
	public static synchronized void onSkillsReloaded()
	{
		CompanionTuning.load();
		CompanionPassives.attachFuncs();
	}

	/**
	 * @return The book.
	 */
	public static CompanionAbilityBook getInstance()
	{
		return INSTANCE;
	}

	@Override
	public int[] activeSkills(int familyId)
	{
		if (!CompanionKit.isFamily(familyId))
		{
			return new int[0];
		}

		return new int[]
		{
			CompanionKit.first(familyId),
			CompanionKit.second(familyId)
		};
	}

	@Override
	public int passiveSkill(int familyId)
	{
		return CompanionKit.isFamily(familyId) ? CompanionKit.passive(familyId) : 0;
	}

	@Override
	public CompanionReason cast(Player owner, Summon companion, int skillId, WorldObject target, boolean ctrl, boolean shift)
	{
		if (owner == null || companion == null)
		{
			return CompanionReason.INTERNAL;
		}

		if (companion.getOwner() != owner)
		{
			return CompanionReason.NOT_FOUND;
		}

		final int family = CompanionKit.familyOf(companion);
		if (family < 0 || !CompanionKit.isActive(skillId) || CompanionKit.familyOfSkill(skillId) != family)
		{
			return CompanionReason.NOT_FOUND;
		}

		final Skill skill = CompanionHooks.abilitySkill(companion, skillId);
		if (skill == null)
		{
			return CompanionReason.INTERNAL;
		}

		final StatSet t = CompanionTuning.of(skillId);
		final CompanionReason state = checkState(owner, companion, skill, t);
		if (state != CompanionReason.OK)
		{
			return state;
		}

		final Shape shape = CompanionTargets.shape(t);
		final Creature castTarget;
		switch (shape)
		{
			case ONE, AREA, CONE, LINE:
			{
				if (target == null)
				{
					return CompanionReason.NO_TARGET;
				}

				if (!(target instanceof Creature enemy))
				{
					return CompanionReason.TARGET_INVALID;
				}

				final CompanionReason refusal = checkEnemy(owner, companion, enemy, ctrl, t);
				if (refusal != CompanionReason.OK)
				{
					return refusal;
				}

				castTarget = enemy;
				break;
			}

			case ALLY:
				castTarget = (target instanceof Creature ally && CompanionTargets.isAlly(companion, ally) && !ally.isDead()) ? ally : owner;
				if (!companion.isInsideRadius3D(castTarget, COMMAND_RANGE))
				{
					return CompanionReason.OUT_OF_RANGE;
				}
				break;

			case OWNER:
				if (owner.isDead())
				{
					return CompanionReason.TARGET_INVALID;
				}

				if (!companion.isInsideRadius3D(owner, COMMAND_RANGE))
				{
					return CompanionReason.OUT_OF_RANGE;
				}

				castTarget = owner;
				break;

			default:
				if (shape.isArea() && isInPeace(owner, companion))
				{
					return CompanionReason.TARGET_INVALID;
				}

				if (family == CompanionKit.SHARK && !companion.isInsideZone(ZoneId.WATER))
				{
					return CompanionReason.HABITAT;
				}

				// An ability used beside the owner (XML target OWNER_PET) walks to the owner first by normal pathing.
				if ("owner".equals(t.getString("cmpCastAt", "")))
				{
					if (owner.isDead())
					{
						return CompanionReason.TARGET_INVALID;
					}

					if (!companion.isInsideRadius3D(owner, COMMAND_RANGE))
					{
						return CompanionReason.OUT_OF_RANGE;
					}

					castTarget = owner;
				}
				else
				{
					castTarget = companion;
				}
				break;
		}

		owner.setCurrentPetSkill(skill, ctrl, shift);
		companion.setTarget(castTarget);
		companion.getAI().setIntention(Intention.CAST, skill, castTarget);
		CompanionPresence.track(companion);
		return CompanionReason.OK;
	}

	/**
	 * The companion's own readiness: alive, in control, the ability off cooldown, enough MP.
	 */
	static CompanionReason checkState(Player owner, Summon companion, Skill skill, StatSet t)
	{
		if (companion.isDead())
		{
			return CompanionReason.WOUNDED;
		}

		if (owner.isMounted())
		{
			return CompanionReason.MOUNTED;
		}

		if (companion.isOutOfControl() || companion.isAllSkillsDisabled() || (skill.isMagic() && companion.isMuted()) || (!skill.isMagic() && companion.isPhysicalMuted()))
		{
			return CompanionReason.BUSY;
		}

		if (CompanionHooks.cooldownRemaining(companion, skill.getId()) > 0 || companion.isSkillDisabled(skill))
		{
			return CompanionReason.ABILITY_COOLDOWN;
		}

		if (CompanionRules.mpCost(companion.getMaxMp(), t.getDouble("cmpMp", 0)) > companion.getCurrentMp())
		{
			return CompanionReason.NOT_ENOUGH_MP;
		}

		return CompanionReason.OK;
	}

	/**
	 * A commanded enemy: alive, attackable (a player only as an ordinary attack would allow, CTRL included), in range, in water for the Shark, out of
	 * peace zones.
	 */
	static CompanionReason checkEnemy(Player owner, Summon companion, Creature enemy, boolean ctrl, StatSet t)
	{
		if (enemy.isDead() || (enemy == companion) || (enemy == owner))
		{
			return CompanionReason.TARGET_INVALID;
		}

		if (enemy instanceof Playable && !ctrl && !enemy.isAutoAttackable(owner))
		{
			return CompanionReason.TARGET_INVALID;
		}

		if (isInPeace(owner, companion) || (enemy instanceof Playable && enemy.isInsideZone(ZoneId.PEACE)))
		{
			return CompanionReason.TARGET_INVALID;
		}

		final double distance = companion.calculateDistance2D(enemy);
		if (distance > t.getInt("cmpCommandRange", COMMAND_RANGE) || distance < t.getDouble("cmpMinRange", 0))
		{
			return CompanionReason.OUT_OF_RANGE;
		}

		if (CompanionKit.is(companion, CompanionKit.SHARK) && !enemy.isInsideZone(ZoneId.WATER))
		{
			return CompanionReason.HABITAT;
		}

		return CompanionReason.OK;
	}

	private static boolean isInPeace(Player owner, Summon companion)
	{
		return companion.isInsideZone(ZoneId.PEACE) || owner.isInsideZone(ZoneId.PEACE);
	}

	// ------------------------------------------------------------------
	// Calls from the core.
	// ------------------------------------------------------------------

	/**
	 * @param companion : The active companion.
	 * @param skillId : One of its actives.
	 * @return The MP the ability costs now (its MP band of the companion's maximum MP), for the Abilities view.
	 */
	public static int mpCost(Summon companion, int skillId)
	{
		return CompanionRules.mpCost(companion.getMaxMp(), CompanionTuning.of(skillId).getDouble("cmpMp", 0));
	}

	/**
	 * @param companion : The active companion.
	 * @param skillId : One of its actives.
	 * @return The milliseconds left on its cooldown ({@link CompanionHooks#cooldownRemaining}), 0 when ready.
	 */
	public static long cooldownRemainingMs(Summon companion, int skillId)
	{
		return CompanionHooks.cooldownRemaining(companion, skillId);
	}

	/**
	 * The core calls this once a companion is in the world: its family's passive hooks open and hold its interest now.
	 * @param companion : The companion.
	 */
	public static void onCompanionSummoned(Summon companion)
	{
		CompanionPresence.summoned(companion);
	}

	/**
	 * The core calls this on every departure (dismissed, stored at logout or for the Olympiad, withdrawn by hunger or habitat, decayed, swapped):
	 * its interest is released, its taunts and timed behaviours end now. The presence sweep notices a missed departure within a second.
	 * @param companion : The companion.
	 */
	public static void onCompanionRemoved(Summon companion)
	{
		CompanionPresence.forget(companion);
	}

	/**
	 * Windcaller: the companion's status asks this for its ordinary attack range.
	 * @param companion : The companion.
	 * @param base : Its ordinary attack range.
	 * @return The range to use.
	 */
	public static int attackRange(Summon companion, int base)
	{
		return CompanionPassives.attackRange(companion, base);
	}
}
