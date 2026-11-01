package org.l2jmobius.gameserver.fermata.companion.abilities;

import java.util.concurrent.ThreadLocalRandom;

import org.l2jmobius.gameserver.ai.Action;
import org.l2jmobius.gameserver.model.actor.Creature;
import org.l2jmobius.gameserver.model.actor.Playable;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.actor.Summon;
import org.l2jmobius.gameserver.model.item.enums.ShotType;
import org.l2jmobius.gameserver.model.skill.Skill;
import org.l2jmobius.gameserver.model.stats.Formulas;
import org.l2jmobius.gameserver.model.stats.Stat;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;

/**
 * Damage and healing of the companion abilities, on the retail formulas. One skill level serves every companion level, so damage is relative: a physical ability is a multiple
 * of the companion's own skill hit with no added power ({@code power} 0 in the XML), and a magic ability is a multiple of a standard single-target magic hit at the companion's
 * level ({@code power} 100 in the XML, scaled by {@link CompanionRules#standardMagicPower}).
 */
public final class CompanionCombat
{
	/**
	 * One resolved hit.
	 */
	public record Strike(boolean landed, boolean critical, double damage)
	{
		static final Strike NONE = new Strike(false, false, 0);
	}
	
	private CompanionCombat()
	{
	}
	
	/**
	 * @return True for a player or a player's summon (the "against players" rules).
	 */
	public static boolean isPlayerSide(Creature target)
	{
		return target instanceof Playable;
	}
	
	/**
	 * A physical ability hit.
	 * @param multiplier : The multiple of the companion's skill hit.
	 * @param critChance : A chance (0-1) that replaces the ordinary critical roll when above 0; 1 is a sure critical.
	 */
	public static Strike physical(Creature caster, Skill skill, Creature target, double multiplier, double critChance)
	{
		if ((target == null) || target.isDead() || caster.isAlikeDead())
		{
			return Strike.NONE;
		}
		
		final boolean ss = caster.isChargedShot(ShotType.SOULSHOTS);
		final boolean crit;
		if (critChance > 0)
		{
			crit = (critChance >= 1) || (ThreadLocalRandom.current().nextDouble() < critChance);
		}
		else
		{
			crit = (skill.getBaseCritRate() > 0) && Formulas.calcCrit(caster, target, skill);
		}
		
		final byte shield = Formulas.calcShldUse(caster, target, skill);
		final double damage = Formulas.calcPhysDam(caster, target, skill, shield, crit, ss) * multiplier;
		if (damage <= 0)
		{
			caster.sendPacket(new SystemMessage(SystemMessageId.YOUR_ATTACK_HAS_FAILED));
			return Strike.NONE;
		}
		
		breakCast(target, damage);
		target.reduceCurrentHp(damage, caster, skill);
		caster.sendDamageMessage(target, (int) damage, false, crit, false);
		return new Strike(true, crit, damage);
	}
	
	/**
	 * A magic ability hit.
	 * @param standardMultiple : The multiple of a standard magic hit at the companion's level.
	 */
	public static Strike magic(Creature caster, Skill skill, Creature target, double standardMultiple)
	{
		if ((target == null) || target.isDead() || caster.isAlikeDead())
		{
			return Strike.NONE;
		}
		
		final boolean sps = caster.isChargedShot(ShotType.SPIRITSHOTS);
		final boolean bsps = caster.isChargedShot(ShotType.BLESSED_SPIRITSHOTS);
		final boolean crit = Formulas.calcMCrit(caster.getMCriticalHit(target, skill));
		final byte shield = Formulas.calcShldUse(caster, target, skill);
		final double damage = Formulas.calcMagicDam(caster, target, skill, shield, sps, bsps, crit) * magicScale(caster, skill, standardMultiple);
		if (damage <= 0)
		{
			return Strike.NONE;
		}
		
		breakCast(target, damage);
		caster.sendDamageMessage(target, (int) damage, crit, false, false);
		target.reduceCurrentHp(damage, caster, skill);
		return new Strike(true, crit, damage);
	}
	
	private static void breakCast(Creature target, double damage)
	{
		if (Formulas.calcAtkBreak(target, damage))
		{
			target.breakAttack();
			target.breakCast();
		}
	}
	
	/**
	 * @return The factor turning the XML power into the level's standard power times the multiple.
	 */
	static double magicScale(Creature caster, Skill skill, double standardMultiple)
	{
		final double xmlPower = (skill.getPower() > 0) ? skill.getPower() : 100;
		return (CompanionRules.standardMagicPower(caster.getLevel()) * standardMultiple) / xmlPower;
	}
	
	/**
	 * The damage a physical ability hit would deal before random effects of landing it (no critical, no soulshot, no shield): the base of the kits' bleeds, burns and poisons.
	 */
	public static double physicalBase(Creature caster, Skill skill, Creature target, double multiplier)
	{
		return Formulas.calcPhysDam(caster, target, skill, Formulas.SHIELD_DEFENSE_FAILED, false, false) * multiplier;
	}
	
	/**
	 * The damage a magic ability hit would deal (no critical, no shot, no shield).
	 */
	public static double magicBase(Creature caster, Skill skill, Creature target, double standardMultiple)
	{
		final double mAtk = caster.getMAtk(target, skill);
		final double mDef = Math.max(1, target.getMDef(caster, skill));
		return ((91 * Math.sqrt(mAtk)) / mDef) * skill.getPower() * magicScale(caster, skill, standardMultiple);
	}
	
	/**
	 * Restore HP like a heal skill, shown under the ability. FERMATA-ADAPT: report this to the Fermata healing family (bit 4) by calling this pack's healing notice here.
	 * @param amount : HP before the target's heal effectiveness.
	 * @return The HP restored.
	 */
	public static double heal(Creature healer, Creature target, double amount, Skill skill)
	{
		if ((target == null) || target.isDead() || (amount <= 0))
		{
			return 0;
		}
		
		final double wanted = (amount * target.calcStat(Stat.HEAL_EFFECT, 100, null, null)) / 100.;
		final double restored = Math.min(wanted, Math.max(0, target.getMaxHp() - target.getCurrentHp()));
		target.setCurrentHp(target.getCurrentHp() + restored);
		target.broadcastStatusUpdate();
		if (target instanceof Player player)
		{
			if (healer != player)
			{
				final SystemMessage sm = new SystemMessage(SystemMessageId.S2_HP_HAS_BEEN_RESTORED_BY_S1);
				sm.addString(healer.getName());
				sm.addInt((int) restored);
				player.sendPacket(sm);
			}
			else
			{
				final SystemMessage sm = new SystemMessage(SystemMessageId.S1_HP_HAS_BEEN_RESTORED);
				sm.addInt((int) restored);
				player.sendPacket(sm);
			}
		}
		
		return restored;
	}
	
	/**
	 * Tell a creature hit outside the cast's own target list (a reprisal shard, a pulse, a toxin) that the companion attacked it: its AI turns, and a player flags the owner as
	 * for any attack.
	 */
	static void engage(Creature caster, Creature target)
	{
		if ((target == null) || target.isDead())
		{
			return;
		}
		
		if (target.hasAI())
		{
			target.getAI().notifyAction(Action.ATTACKED, caster);
		}
		
		final Player owner = caster.asPlayer();
		if ((owner != null) && (target instanceof Playable) && !((caster instanceof Summon summon) && (summon == target)))
		{
			owner.updatePvPStatus(target);
		}
	}
	
	/**
	 * Spend the shots an ability used, as the retail handlers do.
	 */
	static void spendShots(Creature caster, boolean magic)
	{
		if (magic)
		{
			caster.setChargedShot(ShotType.SPIRITSHOTS, false);
			caster.setChargedShot(ShotType.BLESSED_SPIRITSHOTS, false);
		}
		else
		{
			caster.setChargedShot(ShotType.SOULSHOTS, false);
		}
	}
}
