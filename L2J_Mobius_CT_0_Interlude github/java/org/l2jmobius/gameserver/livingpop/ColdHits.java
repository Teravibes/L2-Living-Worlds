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

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.config.custom.ClassBalanceConfig;
import org.l2jmobius.gameserver.data.xml.HitConditionBonusData;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.item.Weapon;
import org.l2jmobius.gameserver.model.item.type.WeaponType;
import org.l2jmobius.gameserver.model.effects.AbstractEffect;
import org.l2jmobius.gameserver.model.effects.EffectFlag;
import org.l2jmobius.gameserver.model.skill.EffectScope;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.stats.BaseStat;
import org.l2jmobius.gameserver.model.stats.Formulas;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.util.LocationUtil;

/**
 * Cold bot sim 4.0, step 2: one action's damage, from the server's own formula calls, as a mean and a variance (the
 * death roll adds the variances of a fight's hits). Every number is drawn from the same calls the server makes in a real
 * swing or cast (Creature.doAttack*, the PhysicalDamage, MagicalDamage, FatalBlow and Backstab effects), sampled a few
 * times, so random damage, crits, magic failures, shields and the PvE multipliers are the server's. Nothing here plays a
 * fight. Resolver thread only (the bodies are positioned for the facing checks).
 */
public final class ColdHits
{
	/** Draws per action: the mean of a hit is within about 3% of the server's (random damage is about +-10%). */
	private static final int SAMPLES = 24;

	/**
	 * One action's damage: its mean and its variance, misses (0) and crits included.
	 * @param mean expected damage
	 * @param variance its variance
	 */
	public record Hit(double mean, double variance)
	{
		public static final Hit NONE = new Hit(0, 0);
	}

	private ColdHits()
	{
	}

	/**
	 * Places the two bodies for the facing checks (proximity bonus, Backstab, blow chance): the target faces the attacker,
	 * or turns its back on it.
	 * @param attacker the one that hits
	 * @param target the one it hits
	 * @param behind whether the attacker stands behind the target
	 */
	public static void face(Creature attacker, Creature target, boolean behind)
	{
		target.setXYZInvisible(0, 0, 0);
		attacker.setXYZInvisible(behind ? -60 : 60, 0, 0);
		target.setHeading(LocationUtil.calculateHeadingFrom(0, 0, 60, 0)); // facing +x: the attacker in front, or behind it
		attacker.setHeading(LocationUtil.calculateHeadingFrom(attacker.getX(), 0, 0, 0));
	}

	/**
	 * @return the chance an auto-attack lands (Formulas.calcHitMiss: (80 + 2 x (accuracy - evasion)) x 10, with the condition bonus, clamped 200 to 980, against a roll of 0 to 999)
	 */
	public static double hitChance(Creature attacker, Creature target)
	{
		double chance = (80 + (2 * (attacker.getAccuracy() - target.getEvasionRate(attacker)))) * 10;
		chance *= HitConditionBonusData.getInstance().getConditionBonus(attacker, target, ColdWorld.isNight()); // the sim's game clock above speed 1
		chance = Math.max(200, Math.min(980, (int) chance));
		return (chance + 1) / 1000.0;
	}

	/** @return how long one attack takes, in ms (Creature.doAttack: 500000 / attack speed, plus the bow's reuse) */
	public static double swingMs(Creature attacker)
	{
		final Weapon weapon = attacker.getActiveWeaponItem();
		final double time = attacker.calculateTimeBetweenAttacks();
		return ((weapon != null) && (weapon.getItemType() == WeaponType.BOW)) ? (time + attacker.calculateReuseTime(weapon)) : time;
	}

	/**
	 * One auto-attack, as Creature.doAttackHitSimple, doAttackHitByBow and doAttackHitByDual draw it (a dual or fist weapon
	 * swings twice at half damage; a pole's extra targets are left to the pack math).
	 * @param ss whether a soulshot is charged
	 * @return the swing's damage
	 */
	public static Hit swing(Creature attacker, Creature target, boolean ss)
	{
		final WeaponType type = attacker.getAttackType();
		final boolean dual = (type == WeaponType.DUAL) || (type == WeaponType.DUALFIST) || (type == WeaponType.DUALDAGGER);
		double sum = 0;
		double sumSq = 0;
		for (int i = 0; i < SAMPLES; i++)
		{
			final byte shld = Formulas.calcShldUse(attacker, target);
			final boolean crit = Formulas.calcCrit(attacker, target);
			final double one = (int) Formulas.calcPhysDam(attacker, target, null, shld, crit, ss);
			final double damage = dual ? Math.floor(one / 2) : one;
			sum += damage;
			sumSq += damage * damage;
		}
		// Each hit lands on its own roll: n hits of p x damage.
		final double p = hitChance(attacker, target);
		final double m = sum / SAMPLES;
		final double v = Math.max(0, (sumSq / SAMPLES) - (m * m));
		final int n = dual ? 2 : 1;
		return new Hit(n * p * m, n * Math.max(0, (p * (v + (m * m))) - ((p * m) * (p * m))));
	}

	/**
	 * One cast of a damage skill, by the effect it carries, as the effect handler draws it. Physical skills never miss a
	 * monster (no hit roll in PhysicalDamage); magic failures are inside calcMagicDam. A skill with none of these effects
	 * deals nothing here (its debuff, heal or control is counted elsewhere).
	 * @param ss whether a soulshot is charged (physical skills)
	 * @param sps whether a spiritshot is charged (magic)
	 * @param bss whether a blessed spiritshot is charged (magic)
	 * @return the cast's damage
	 */
	public static Hit skill(Creature attacker, Creature target, Skill skill, boolean ss, boolean sps, boolean bss)
	{
		final String kind = damageKind(skill);
		if (kind == null)
		{
			return Hit.NONE;
		}
		double sum = 0;
		double sumSq = 0;
		for (int i = 0; i < SAMPLES; i++)
		{
			final double damage = cast(kind, attacker, target, skill, ss, sps, bss);
			sum += damage;
			sumSq += damage * damage;
		}
		final double mean = sum / SAMPLES;
		return new Hit(mean, Math.max(0, (sumSq / SAMPLES) - (mean * mean)));
	}

	/**
	 * @return a skill's GENERAL effects, empty when it has none: Skill.getEffects gives null for a scope the skill does not use (passives and some
	 *         monster skills), which stopped every resolver tick for the rest of a run when such a skill reached a fight (FPC-459)
	 */
	public static java.util.List<AbstractEffect> general(Skill skill)
	{
		final java.util.List<AbstractEffect> effects = skill.getEffects(EffectScope.GENERAL);
		return (effects == null) ? java.util.List.of() : effects;
	}

	/**
	 * @return whether a stun, sleep or paralysis from {@code caster} would hold {@code target}: Skill.applyEffectScope adds an effect only when its
	 *         canStart agrees, and Stun refuses a raid or grand boss (Sleep and Paralyze have no such rule). True for a skill with no hold effect.
	 */
	public static boolean holdCanStart(Skill skill, Creature caster, Creature target)
	{
		final int holdMask = EffectFlag.STUNNED.getMask() | EffectFlag.SLEEP.getMask() | EffectFlag.PARALYZED.getMask();
		boolean any = false;
		for (AbstractEffect effect : general(skill))
		{
			if ((effect.getEffectFlags() & holdMask) != 0)
			{
				any = true;
				if (effect.canStart(caster, target, skill))
				{
					return true;
				}
			}
		}
		return !any;
	}

	/** @return the damage effect a skill carries (the first of the kinds this class plays), or null */
	public static String damageKind(Skill skill)
	{
		for (String kind : new String[]
		{
			"PhysicalDamage",
			"MagicalDamage",
			"HpDrain",
			"FatalBlow",
			"Backstab",
			"EnergyDamage"
		})
		{
			for (AbstractEffect effect : general(skill))
			{
				if (effect.getClass().getSimpleName().equals(kind))
				{
					return kind;
				}
			}
		}
		return null;
	}

	/**
	 * The EnergyDamage effect's own formula (dist/game/data/scripts/handlers/skill/effects/EnergyDamage.java, PvE branch), read
	 * from the effect's parameters: charges are those the attacker holds when it casts (the effect counts them before the
	 * spend), so the caller sets the charges first.
	 */
	private static double energy(Creature attacker, Creature target, Skill skill, boolean ss)
	{
		double power = 0;
		int criticalChance = 0;
		boolean ignoreShield = false;
		for (AbstractEffect effect : general(skill))
		{
			if (effect.getClass().getSimpleName().equals("EnergyDamage"))
			{
				power = field(effect, "_power", 0.0);
				criticalChance = field(effect, "_criticalChance", 0);
				ignoreShield = field(effect, "_ignoreShieldDefence", false);
			}
		}
		double attack = attacker.getPAtk(target);
		double defence = target.getPDef(attacker);
		if (!ignoreShield)
		{
			final byte shield = Formulas.calcShldUse(attacker, target, skill, false);
			if (shield == Formulas.SHIELD_DEFENSE_PERFECT_BLOCK)
			{
				return 1;
			}
			if (shield == Formulas.SHIELD_DEFENSE_SUCCEED)
			{
				defence += target.getShldDef();
			}
		}
		final double multiplier = Formulas.calcWeaponTraitBonus(attacker, target) * Formulas.calcAttributeBonus(attacker, target, skill) * Formulas.calcGeneralTraitBonus(attacker, target, skill.getTraitType(), true);
		final Weapon weapon = attacker.getActiveWeaponItem();
		final double charges = attacker.isPlayer() ? attacker.asPlayer().getCharges() : 0;
		attack += power;
		attack *= (ss && skill.useSoulShot()) ? 2 : 1;
		attack *= ((charges - 1) * 0.2) + 1;
		attack *= ((weapon != null) && (weapon.getItemType() == WeaponType.BOW)) ? 70 : 77;
		double damage = (attack / defence) * multiplier;
		if ((BaseStat.STR.calcBonus(attacker) * criticalChance) > (Rnd.nextDouble() * 100))
		{
			damage *= 2;
			damage += attacker.calcStat(Stat.CRITICAL_DAMAGE_ADD, 0, target, skill);
			damage += target.calcStat(Stat.DEFENCE_CRITICAL_DAMAGE_ADD, 0, target, skill);
		}
		if (attacker.isPlayer())
		{
			damage *= ClassBalanceConfig.PVE_ENERGY_SKILL_DAMAGE_MULTIPLIERS[attacker.asPlayer().getPlayerClass().getId()];
		}
		return damage;
	}

	/**
	 * The server's Lethal effect as expected HP: a full lethal drops the monster to 1 HP, a half lethal halves it, with the
	 * effect's chances scaled by the attribute and trait bonus; only when the skill's magic level is at least the target's
	 * level minus 6 and the target can be hit lethally.
	 * @return the HP the skill's lethal removes from a target at this HP, as an expected value (0 when it has none)
	 */
	public static double lethal(Creature attacker, Creature target, Skill skill, double targetHp)
	{
		if ((skill.getMagicLevel() < (target.getLevel() - 6)) || !target.isLethalable() || (targetHp <= 1))
		{
			return 0;
		}
		double removed = 0;
		for (AbstractEffect effect : general(skill))
		{
			if (!effect.getClass().getSimpleName().equals("Lethal"))
			{
				continue;
			}
			final double mult = Math.max(0d, Formulas.calcAttributeBonus(attacker, target, skill) * Formulas.calcGeneralTraitBonus(attacker, target, skill.getTraitType(), false));
			final double full = Math.clamp(field(effect, "_fullLethal", 0) * mult, 0d, 100d) / 100.0;
			final double half = (Math.clamp((field(effect, "_fullLethal", 0) + field(effect, "_halfLethal", 0)) * mult, 0d, 100d) / 100.0) - full;
			removed += (full * (targetHp - 1)) + (Math.max(0, half) * (targetHp / 2));
		}
		return removed;
	}

	/** @return an effect handler's parameter field (the handlers are scripts, so their fields are read by name), or the fallback */
	@SuppressWarnings("unchecked")
	static <T> T field(Object effect, String name, T fallback)
	{
		try
		{
			final java.lang.reflect.Field field = effect.getClass().getDeclaredField(name);
			field.setAccessible(true);
			return (T) field.get(effect);
		}
		catch (ReflectiveOperationException | RuntimeException e)
		{
			return fallback;
		}
	}

	private static double cast(String kind, Creature attacker, Creature target, Skill skill, boolean ss, boolean sps, boolean bss)
	{
		switch (kind)
		{
			case "EnergyDamage":
			{
				return energy(attacker, target, skill, ss);
			}
			case "PhysicalDamage":
			{
				final byte shld = Formulas.calcShldUse(attacker, target, skill);
				final boolean crit = (skill.getBaseCritRate() > 0) && Formulas.calcCrit(attacker, target, skill);
				return (int) Formulas.calcPhysDam(attacker, target, skill, shld, crit, ss && skill.isPhysical());
			}
			case "MagicalDamage":
			case "HpDrain":
			{
				final boolean mcrit = Formulas.calcMCrit(attacker.getMCriticalHit(target, skill));
				final byte shld = Formulas.calcShldUse(attacker, target, skill);
				return (int) Formulas.calcMagicDam(attacker, target, skill, shld, sps && skill.useSpiritShot(), bss && skill.useSpiritShot(), mcrit);
			}
			case "FatalBlow":
			{
				if (!Formulas.calcBlowSuccess(attacker, target, skill))
				{
					return 0;
				}
				final byte shld = Formulas.calcShldUse(attacker, target, skill);
				return (int) Formulas.calcBlowDamage(attacker, target, skill, shld, ss);
			}
			case "Backstab":
			{
				if (!attacker.isBehind(target) || !Formulas.calcBlowSuccess(attacker, target, skill))
				{
					return 0;
				}
				final byte shld = Formulas.calcShldUse(attacker, target, skill);
				return (int) Formulas.calcBackstabDamage(attacker, target, skill, shld, ss);
			}
			default:
			{
				return 0;
			}
		}
	}
}
