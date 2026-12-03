package org.l2jmobius.gameserver.fermata.companion.abilities;

import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Door;
import org.l2jmobius.gameserver.model.actor.instance.SiegeFlag;
import org.l2jmobius.gameserver.model.groups.Party;
import org.l2jmobius.gameserver.fermata.companion.effects.CompanionTick;
import org.l2jmobius.gameserver.fermata.companion.hooks.CombatHooks;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.skill.BuffInfo;
import org.l2jmobius.gameserver.model.skill.EffectScope;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.modules.ModuleDamage;
import org.l2jmobius.gameserver.model.skill.enums.SkillFinishType;
import org.l2jmobius.gameserver.model.stats.Formulas;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.model.stats.TraitType;
import org.l2jmobius.gameserver.model.stats.functions.AbstractFunction;
import org.l2jmobius.gameserver.model.stats.functions.FuncMul;
import org.l2jmobius.gameserver.model.stats.functions.FuncSub;

/**
 * How the companion abilities land their effects. An ability has several effect templates, each with its own stack type and time; a Mobius skill has one abnormal
 * type and time. So each template of family skill S is a hidden carrier skill {@code S * 10 + index} in the same XML (displayId S, so the client shows the ability's own icon),
 * and an effect lands one carrier at a time, with the retail landing roll ({@code activateRate}, {@code basicProperty}, {@code trait}), the effect listeners, and a duration
 * chosen by code before it starts (the shorter control against players, Stone Gaze's longer hold on a poisoned target, Deep Wounds' longer bleeds).
 */
public final class CompanionEffects
{
	/** Keen Eye: the chance that a resisted debuff of a kookaburra gets a second roll. */
	static final int KEEN_EYE_REROLL = 25;
	
	private CompanionEffects()
	{
	}
	
	/**
	 * @param skill : A family skill.
	 * @param index : The template's position.
	 * @return Its hidden carrier skill, or null.
	 */
	static Skill template(Skill skill, int index)
	{
		return (index < 0) ? null : SkillData.getInstance().getSkill((skill.getId() * 10) + index, 1);
	}
	
	/**
	 * @return The carrier's period in seconds: its {@code cmpPeriod} tuning, else its whole abnormal time.
	 */
	public static int period(Skill carrier)
	{
		final int period = CompanionTuning.of(carrier.getId()).getInt("cmpPeriod", 0);
		return (period > 0) ? period : Math.max(1, carrier.getAbnormalTime());
	}
	
	/**
	 * @return The number of ticks of a ticking carrier, 1 otherwise.
	 */
	public static int counter(Skill carrier)
	{
		return Math.max(1, CompanionTuning.of(carrier.getId()).getInt("cmpCount", 1));
	}
	
	/**
	 * @return The carrier's whole duration in milliseconds.
	 */
	public static long templateMs(Skill carrier)
	{
		return carrier.getAbnormalTime() * 1000L;
	}
	
	/**
	 * Land one template on a creature.
	 * @param effector : The companion (or whoever the effect is from).
	 * @param effected : The creature.
	 * @param skill : The family skill.
	 * @param index : The template.
	 * @param roll : True to roll the template's landing chance (hostile effects); false lands it surely (buffs, self holds).
	 * @param durationMs : How long it lasts, 0 for the template's own duration; at most the template's duration.
	 * @param amount : The tick amount of a {@link CompanionTick}, ignored otherwise.
	 * @return The effect, or null when it did not land or is instant.
	 */
	static BuffInfo apply(Creature effector, Creature effected, Skill skill, int index, boolean roll, long durationMs, double amount)
	{
		final Skill carrier = template(skill, index);
		if ((carrier == null) || (effected == null) || effected.isDead() || (effected instanceof Door) || (effected instanceof SiegeFlag))
		{
			return null;
		}
		
		final boolean hostile = (effector != effected) && !isFriendly(effector, effected);
		if (hostile && (effected.isInvul() || (effected.calcStat(Stat.DEBUFF_IMMUNITY, 0, effector, carrier) > 0)))
		{
			return null;
		}
		
		if (roll && (effector != effected) && (carrier.getActivateRate() > -1) && !lands(effector, effected, carrier))
		{
			return null;
		}
		
		// The effect listeners see companion effects too (a slick hide lets a slow slide off).
		if ((effector != effected) && CombatHooks.blocksEffect(effector, effected, carrier))
		{
			return null;
		}
		
		final BuffInfo info = new BuffInfo(effector, effected, carrier);
		final long ms = (durationMs > 0) ? Math.min(durationMs, templateMs(carrier)) : 0;
		if (ms > 0)
		{
			info.setAbnormalTime((int) Math.max(1, (ms + 999) / 1000));
		}
		else
		{
			info.setAbnormalTime(carrier.getAbnormalTime());
		}
		
		boolean ticking = false;
		for (AbstractEffect effect : carrier.getEffects(EffectScope.GENERAL))
		{
			if (effect.isInstant())
			{
				try (ModuleDamage.Scope ignored = ModuleDamage.captureHeal(effector, effected, carrier, effect.isHpHeal()))
				{
					effect.onStart(effector, effected, carrier);
				}
				
				continue;
			}
			
			ticking |= effect instanceof CompanionTick;
			info.addEffect(effect);
		}
		
		if (info.getEffects().isEmpty())
		{
			return null;
		}
		
		if (ticking)
		{
			final int period = period(carrier);
			final int ticks = (ms > 0) ? (int) Math.max(1, (ms + (period * 1000L) - 1) / (period * 1000L)) : counter(carrier);
			CompanionTick.prepare(effected, carrier, amount, ticks);
		}
		
		effected.getEffectList().add(info);
		if (!isLive(info))
		{
			return null;
		}
		
		if (ticking)
		{
			CompanionTick.bind(info);
		}
		else if ((ms > 0) && ((ms % 1000) != 0))
		{
			// Abnormal times are whole seconds, so a duration with a half second (1.5 s against players) ends exactly on a timer.
			ThreadPool.schedule(() -> end(info), ms);
		}
		
		return info;
	}
	
	/**
	 * End a landed effect now (no effect if it already ended).
	 */
	public static void end(BuffInfo info)
	{
		if (isLive(info))
		{
			info.getEffected().getEffectList().remove(SkillFinishType.NORMAL, info);
		}
	}
	
	/**
	 * @return True while the effect is still on its creature (Mobius leaves {@code isInUse} set after an effect ended).
	 */
	public static boolean isLive(BuffInfo info)
	{
		return (info != null) && info.isInUse() && (info.getEffected().getEffectList().getBuffInfoBySkillId(info.getSkill().getId()) == info);
	}
	
	/**
	 * @return True if the creature is on the companion's side: the same player (owner, companion) or the owner's party.
	 */
	static boolean isFriendly(Creature effector, Creature effected)
	{
		final Player a = effector.asPlayer();
		final Player b = effected.asPlayer();
		if ((a == null) || (b == null))
		{
			return false;
		}
		
		if (a == b)
		{
			return true;
		}
		
		final Party party = a.getParty();
		return (party != null) && party.getMembers().contains(b);
	}
	
	/**
	 * The landing roll, with Keen Eye's second chance for a kookaburra.
	 */
	private static boolean lands(Creature effector, Creature effected, Skill carrier)
	{
		if (CombatHooks.cannotResist(effector, effected, carrier) || Formulas.calcEffectSuccess(effector, effected, carrier))
		{
			return true;
		}
		
		return CompanionKit.is(effector, CompanionKit.KOOKABURRA) && (Rnd.get(100) < KEEN_EYE_REROLL) && Formulas.calcEffectSuccess(effector, effected, carrier);
	}
	
	/**
	 * @return The creature's first effect of that family skill from that effector, or null.
	 */
	static BuffInfo effectFrom(Creature creature, int skillId, Creature effector)
	{
		if (creature == null)
		{
			return null;
		}
		
		for (BuffInfo effect : creature.getEffectList().getEffects())
		{
			if ((effect.getSkill().getDisplayId() == skillId) && ((effector == null) || (effect.getEffector() == effector)) && effect.isInUse())
			{
				return effect;
			}
		}
		
		return null;
	}
	
	/**
	 * @return True for a bleed, whatever caused it.
	 */
	public static boolean isBleed(BuffInfo effect)
	{
		final Skill skill = effect.getSkill();
		return (skill.getTraitType() == TraitType.BLEED) || skill.getAbnormalType().name().contains("BLEED");
	}
	
	/**
	 * @return True for a poison, whatever caused it.
	 */
	public static boolean isPoison(BuffInfo effect)
	{
		final Skill skill = effect.getSkill();
		return (skill.getTraitType() == TraitType.POISON) || skill.getAbnormalType().name().contains("POISON");
	}
	
	/**
	 * @return True if a skill's effects lower movement speed (a slow).
	 */
	public static boolean slows(Skill carrier)
	{
		for (AbstractEffect effect : carrier.getEffects(EffectScope.GENERAL))
		{
			if (effect.getFuncTemplates() == null)
			{
				continue;
			}
			
			for (AbstractFunction func : effect.getStatFuncs(null, null, carrier))
			{
				if ((func.getStat() == Stat.MOVE_SPEED) && (((func instanceof FuncMul) && (func.getValue() < 1)) || ((func instanceof FuncSub) && (func.getValue() > 0))))
				{
					return true;
				}
			}
		}
		
		return false;
	}
	
	public static boolean isBleeding(Creature creature)
	{
		if (creature == null)
		{
			return false;
		}
		
		for (BuffInfo effect : creature.getEffectList().getEffects())
		{
			if (effect.isInUse() && isBleed(effect))
			{
				return true;
			}
		}
		
		return false;
	}
	
	public static boolean isPoisoned(Creature creature)
	{
		if (creature == null)
		{
			return false;
		}
		
		for (BuffInfo effect : creature.getEffectList().getEffects())
		{
			if (effect.isInUse() && isPoison(effect))
			{
				return true;
			}
		}
		
		return false;
	}
}
