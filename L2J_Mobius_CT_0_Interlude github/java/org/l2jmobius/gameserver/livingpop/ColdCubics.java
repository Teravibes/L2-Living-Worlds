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
package org.l2jmobius.gameserver.livingpop;

import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.gameserver.managers.PhantomServitorRules;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.instance.Cubic;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.effects.EffectType;
import org.l2jmobius.gameserver.model.skill.AbnormalType;
import org.l2jmobius.gameserver.model.skill.EffectScope;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.stats.Formulas;

/**
 * Cold bot sim 4.0, step 2: the cubics a hunter keeps out (PhantomManager.tendHunterCubics: the wanted summons it knows, up
 * to its cubic limit) and what each does to the monster per action, from the server's own cubic code (CubicAction: every
 * cubicDelay, an action with the chance Rnd.get(1, 100) below cubicSkillChance, one of its skills at random). A magic attack
 * is Formulas.calcMagicDam for a cubic; a drain is the same and heals the owner 0.4 of it (Cubic.useCubicDrain); a stun,
 * paralysis or DoT lands on Formulas.calcCubicSkillSuccess. Each is sampled on a real Cubic of the body (its disappear task
 * cancelled at once) against the monster's body, as expected values.
 * The Life Cubic heals its owner as CubicHeal does, in a fight and out of it.
 * shortcut: the Smart Cubics' cure is not counted, nor a cubic's action cap
 * (cubicMaxCount), nor the Attractive Cubic's aggression; a root holds the monster's walk only, so it is left out like
 * the bot's own roots.
 */
public final class ColdCubics
{
	private static final int SAMPLES = 24;

	/**
	 * One cubic, as expected values per action.
	 * @param delayMs the time between actions
	 * @param damage the monster's expected HP lost per action
	 * @param variance its variance
	 * @param heal the owner's expected HP gained per action (a drain)
	 * @param holdMs the expected time a stun or paralysis holds the monster per action
	 * @param summon the skill that summons it (recast when it runs out: its MP, cast time and crystals are upkeep)
	 * @param durationMs how long one summon lasts
	 * @param lifeHeal the Life Cubic: {@code heal} goes to the owner on every action, only while it misses more HP than that (CubicHeal)
	 */
	public record Action(double delayMs, double damage, double variance, double heal, double holdMs, Skill summon, double durationMs, boolean lifeHeal)
	{
	}

	/**
	 * @param body the bot's body
	 * @return the HP a second its Life Cubic gives it while it misses more than one heal (it acts out of a fight too), 0 for none
	 */
	public static double lifeRegen(Player body)
	{
		for (Action action : of(body, null))
		{
			if (action.lifeHeal())
			{
				return action.heal() / (action.delayMs() / 1000.0);
			}
		}
		return 0;
	}

	private ColdCubics()
	{
	}

	/**
	 * @param body the bot's body
	 * @param mob the monster's body
	 * @return the cubics the bot keeps out and what each does per action to that monster (empty when it has none)
	 */
	public static List<Action> of(Player body, Monster mob)
	{
		final List<Action> actions = new ArrayList<>();
		final int limit = Math.max(1, body.getStat().getMaxCubicCount()); // PhantomPartyManager.cubicLimit
		for (int summonId : PhantomServitorRules.livingCubics(id -> body.getKnownSkill(id) != null, limit))
		{
			final Skill summon = body.getKnownSkill(summonId);
			for (AbstractEffect effect : ColdHits.general(summon))
			{
				if (effect.getClass().getSimpleName().equals("SummonCubic"))
				{
					final Action action = action(body, mob, summon, effect);
					if (action != null)
					{
						actions.add(action);
					}
				}
			}
		}
		return actions;
	}

	private static Action action(Player body, Monster mob, Skill summon, AbstractEffect effect)
	{
		final int cubicId = ColdHits.field(effect, "_cubicId", -1);
		if (cubicId < 0)
		{
			return null;
		}
		final int level = (summon.getLevel() > 100) ? (((summon.getLevel() - 100) / 7) + 8) : summon.getLevel(); // SummonCubic.onStart
		final int delayS = ColdHits.field(effect, "_cubicDelay", 0);
		final double durationMs = Math.max(1, ColdHits.field(effect, "_cubicDuration", 0)) * 1000.0;
		if (cubicId == Cubic.LIFE_CUBIC)
		{
			// CubicHeal: every delay, Cubic Heal (4051 at the cubic's level) on its owner when it misses more HP than the heal gives.
			// Read from the skill, not a Cubic: the Life Cubic's constructor starts its task.
			final Skill heal = org.l2jmobius.gameserver.data.xml.SkillData.getInstance().getSkill(Cubic.SKILL_CUBIC_HEAL, level);
			double power = 0;
			if (heal != null)
			{
				for (AbstractEffect part : ColdHits.general(heal))
				{
					if (part.getClass().getSimpleName().equals("Heal"))
					{
						power += ColdHits.field(part, "_power", 0d);
					}
				}
			}
			return ((delayS <= 0) || (power <= 0)) ? null : new Action(delayS * 1000.0, 0, 0, power, 0, summon, durationMs, true);
		}
		if (mob == null)
		{
			return null; // only the Life Cubic's heal is asked for without a monster
		}
		final int chance = ColdHits.field(effect, "_cubicSkillChance", 0);
		final Cubic cubic = new Cubic(body, cubicId, level, ColdHits.field(effect, "_cubicPower", 0), delayS, chance, ColdHits.field(effect, "_cubicMaxCount", -1), Math.max(1, ColdHits.field(effect, "_cubicDuration", 0)), false);
		cubic.cancelDisappear();
		final List<Skill> skills = cubic.getSkills();
		if ((delayS <= 0) || skills.isEmpty())
		{
			return null;
		}
		final double acts = Math.max(0, chance - 1) / 100.0; // Rnd.get(1, 100) < chance
		double sum = 0;
		double sumSq = 0;
		double heal = 0;
		double holdMs = 0;
		for (Skill skill : skills)
		{
			if (skill == null)
			{
				continue;
			}
			final boolean drain = skill.hasEffectType(EffectType.HP_DRAIN);
			if (skill.hasEffectType(EffectType.MAGICAL_ATTACK) || drain)
			{
				double s = 0;
				double sq = 0;
				for (int i = 0; i < SAMPLES; i++)
				{
					final boolean mcrit = Formulas.calcMCrit(body.getMCriticalHit(mob, skill));
					final double damage = (int) Formulas.calcMagicDam(cubic, mob, skill, mcrit, Formulas.calcShldUse(body, mob, skill));
					s += damage;
					sq += damage * damage;
				}
				sum += s / SAMPLES;
				sumSq += sq / SAMPLES;
				heal += drain ? ((0.4 * s) / SAMPLES) : 0;
			}
			else if (skill.hasNegativeEffect() && (skill.getAbnormalTime() > 0) && !mob.getEffectList().isMezHeld(skill))
			{
				int landed = 0;
				for (int i = 0; i < SAMPLES; i++)
				{
					landed += Formulas.calcCubicSkillSuccess(cubic, mob, skill, Formulas.calcShldUse(body, mob, skill)) ? 1 : 0;
				}
				final double land = (double) landed / SAMPLES;
				final AbnormalType type = skill.getAbnormalType();
				if (((type == AbnormalType.STUN) || (type == AbnormalType.PARALYZE)) && ColdHits.holdCanStart(skill, body, mob))
				{
					holdMs += land * skill.getAbnormalTime() * 1000.0;
				}
				double dps = 0;
				for (AbstractEffect dot : ColdHits.general(skill))
				{
					dps += Math.max(0, dot.getDamagePerSecond());
				}
				final double dot = land * dps * skill.getAbnormalTime();
				sum += dot;
				sumSq += dot * dot;
			}
		}
		// One skill of the list at random, on the action's chance.
		final int n = skills.size();
		final double m = (acts * sum) / n;
		final double v = Math.max(0, ((acts * sumSq) / n) - (m * m));
		return new Action(delayS * 1000.0, m, v, (acts * heal) / n, (acts * holdMs) / n, summon, durationMs, false);
	}
}
