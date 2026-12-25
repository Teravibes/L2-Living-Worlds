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
package org.l2jmobius.gameserver.model.stats;

import java.util.NoSuchElementException;

/**
 * Enum of basic stats.
 * @author mkizub
 */
public enum Stat
{
	// Base stats, for each in Calculator a slot is allocated
	
	// HP, MP & CP
	MAX_HP("maxHp"),
	MAX_MP("maxMp"),
	MAX_CP("maxCp"),
	MAX_RECOVERABLE_HP("maxRecoverableHp"), // The maximum HP that is able to be recovered trough heals
	MAX_RECOVERABLE_MP("maxRecoverableMp"),
	MAX_RECOVERABLE_CP("maxRecoverableCp"),
	REGENERATE_HP_RATE("regHp"),
	REGENERATE_CP_RATE("regCp"),
	REGENERATE_MP_RATE("regMp"),
	MANA_CHARGE("manaCharge"),
	HEAL_EFFECT("healEffect"),
	HEAL_POWER("healPower"), // Flat HP added to the caster's own Heal effects.
	
	// ATTACK & DEFENCE
	POWER_DEFENCE("pDef"),
	MAGIC_DEFENCE("mDef"),
	POWER_ATTACK("pAtk"),
	MAGIC_ATTACK("mAtk"),
	PHYSICAL_SKILL_POWER("physicalSkillPower"),
	POWER_ATTACK_SPEED("pAtkSpd"),
	MAGIC_ATTACK_SPEED("mAtkSpd"), // Magic Skill Casting Time Rate
	ATK_REUSE("atkReuse"), // Bows Hits Reuse Rate
	P_REUSE("pReuse"), // Physical Skill Reuse Rate
	MAGIC_REUSE_RATE("mReuse"), // Magic Skill Reuse Rate
	DANCE_REUSE("dReuse"), // Dance Skill Reuse Rate
	SHIELD_DEFENCE("sDef"),
	
	CRITICAL_DAMAGE("critDmg"),
	CRITICAL_DAMAGE_POS("critDmgPos"),
	CRITICAL_DAMAGE_ADD("critDmgAdd"), // this is another type for special critical damage mods - vicious stance, critical power and critical damage SA
	MAGIC_CRIT_DMG("mCritPower"),
	
	// PVP BONUS
	PVP_PHYSICAL_DMG("pvpPhysDmg"),
	PVP_MAGICAL_DMG("pvpMagicalDmg"),
	PVP_PHYS_SKILL_DMG("pvpPhysSkillsDmg"),
	PVP_PHYSICAL_DEF("pvpPhysDef"),
	PVP_MAGICAL_DEF("pvpMagicalDef"),
	PVP_PHYS_SKILL_DEF("pvpPhysSkillsDef"),
	
	// PVE BONUS
	PVE_PHYSICAL_DMG("pvePhysDmg"),
	PVE_PHYS_SKILL_DMG("pvePhysSkillsDmg"),
	PVE_BOW_DMG("pveBowDmg"),
	PVE_BOW_SKILL_DMG("pveBowSkillsDmg"),
	PVE_MAGICAL_DMG("pveMagicalDmg"),
	PVE_DAMAGE_TAKEN("pveDamageTaken"), // Living World: multiplies damage a playable takes from monsters (the stat sees the monster)
	FLAT_DAMAGE_REDUCE("flatDamageReduce"), // Living World: flat damage taken off every direct hit (auto attacks, physical and magic skills, blows), after all other modifiers, never below 1
	
	// ATTACK & DEFENCE RATES
	EVASION_RATE("rEvas"),
	P_SKILL_EVASION("pSkillEvas"),
	DEFENCE_CRITICAL_RATE("defCritRate"),
	DEFENCE_CRITICAL_RATE_ADD("defCritRateAdd"),
	DEFENCE_CRITICAL_DAMAGE("defCritDamage"),
	DEFENCE_CRITICAL_DAMAGE_ADD("defCritDamageAdd"), // Resistance to critical damage in value (Example: +100 will be 100 more critical damage, NOT 100% more).
	DEFENCE_MAGIC_CRITICAL_DAMAGE("defMCritDamage"), // Living World: multiplies the damage of a magic critical hit the creature takes (base 1; defCritDamage is physical only)
	SHIELD_RATE("rShld"),
	CRITICAL_RATE("critRate"),
	CRITICAL_RATE_POS("critRatePos"),
	BLOW_RATE("blowRate"),
	MCRITICAL_RATE("mCritRate"),
	EXPSP_RATE("rExp"),
	BONUS_EXP("bonusExp"),
	BONUS_SP("bonusSp"),
	BONUS_DROP_ADENA("bonusDropAdena"),
	BONUS_DROP_AMOUNT("bonusDropAmount"),
	BONUS_DROP_RATE("bonusDropRate"),
	BONUS_SPOIL_RATE("bonusSpoilRate"),
	ATTACK_CANCEL("cancel"),
	
	// ACCURACY & RANGE
	ACCURACY_COMBAT("accCombat"),
	POWER_ATTACK_RANGE("pAtkRange"),
	MAGIC_ATTACK_RANGE("mAtkRange"),
	ATTACK_COUNT_MAX("atkCountMax"),
	
	// Run speed, walk & escape speed are calculated proportionally, magic speed is a buff
	MOVE_SPEED("runSpd"),
	
	// BASIC STATS
	STAT_STR("STR"),
	STAT_CON("CON"),
	STAT_DEX("DEX"),
	STAT_INT("INT"),
	STAT_WIT("WIT"),
	STAT_MEN("MEN"),
	
	// Special stats, share one slot in Calculator
	
	// VARIOUS
	BREATH("breath"),
	FALL("fall"),
	
	// VULNERABILITIES
	DAMAGE_ZONE_VULN("damageZoneVuln"),
	MOVEMENT_VULN("movementVuln"),
	CANCEL_VULN("cancelVuln"), // Resistance for cancel type skills
	DEBUFF_VULN("debuffVuln"),
	BUFF_VULN("buffVuln"),
	
	// RESISTANCES
	FIRE_RES("fireRes"),
	WIND_RES("windRes"),
	WATER_RES("waterRes"),
	EARTH_RES("earthRes"),
	HOLY_RES("holyRes"),
	DARK_RES("darkRes"),
	MAGIC_SUCCESS_RES("magicSuccRes"),
	
	// BUFF_IMMUNITY("buffImmunity"), //TODO: Implement me
	DEBUFF_IMMUNITY("debuffImmunity"),
	
	// ELEMENT POWER
	FIRE_POWER("firePower"),
	WATER_POWER("waterPower"),
	WIND_POWER("windPower"),
	EARTH_POWER("earthPower"),
	HOLY_POWER("holyPower"),
	DARK_POWER("darkPower"),
	
	// PROFICIENCY
	CANCEL_PROF("cancelProf"),
	
	REFLECT_DAMAGE_PERCENT("reflectDam"),
	REFLECT_SKILL_MAGIC("reflectSkillMagic"),
	REFLECT_SKILL_PHYSIC("reflectSkillPhysic"),
	VENGEANCE_SKILL_MAGIC_DAMAGE("vengeanceMdam"),
	VENGEANCE_SKILL_PHYSICAL_DAMAGE("vengeancePdam"),
	ABSORB_DAMAGE_PERCENT("absorbDam"),
	TRANSFER_DAMAGE_PERCENT("transDam"),
	MANA_SHIELD_PERCENT("manaShield"),
	TRANSFER_DAMAGE_TO_PLAYER("transDamToPlayer"),
	ABSORB_MANA_DAMAGE_PERCENT("absorbDamMana"),
	
	WEIGHT_LIMIT("weightLimit"),
	BUFF_TIME("buffTime"), // Living World: multiplies the duration of buffs on the creature (not debuffs, toggles or passives; not its own buffs of 2 min or less)
	WEIGHT_PENALTY("weightPenalty"),
	
	// ExSkill
	INV_LIM("inventoryLimit"),
	WH_LIM("whLimit"),
	FREIGHT_LIM("freightLimit"),
	P_SELL_LIM("privateSellLimit"),
	P_BUY_LIM("privateBuyLimit"),
	REC_D_LIM("dwarfRecipeLimit"),
	REC_C_LIM("commonRecipeLimit"),
	CRAFT_RATE("craftRate"), // Living World: + percent points of craft success
	CRAFT_MP_COST("craftMpCost"), // Living World: multiplies the MP a craft costs
	CRAFT_DOUBLE("craftDouble"), // Living World: percent chance a successful craft makes twice the items
	SKILL_ENCHANT_RATE("skillEnchantRate"), // Living World: + percent points of skill enchant success, only when the stock chance is a gamble (above 0, below 100)
	
	// C4 Stats
	PHYSICAL_MP_CONSUME_RATE("physicalMpConsumeRate"),
	MAGICAL_MP_CONSUME_RATE("magicalMpConsumeRate"),
	DANCE_MP_CONSUME_RATE("danceMpConsumeRate"),
	BOW_MP_CONSUME_RATE("bowMpConsumeRate"),
	MP_CONSUME("mpConsume"),
	MP_COST_AS_HP("mpCostAsHp"), // Living World: share (0 to 1) of a skill's MP cost paid with HP instead; a cast the HP cannot pay is refused like a stock HP-cost skill
	
	// Shield Stats
	SHIELD_DEFENCE_ANGLE("shieldDefAngle"),
	
	// Skill mastery
	SKILL_CRITICAL("skillCritical"),
	SKILL_CRITICAL_PROBABILITY("skillCriticalProbability"),
	
	// Vitality
	VITALITY_CONSUME_RATE("vitalityConsumeRate"),
	
	REDUCE_EXP_LOST_BY_PVP("reduceExpLostByPvp"),
	REDUCE_EXP_LOST_BY_MOB("reduceExpLostByMob"),
	REDUCE_EXP_LOST_BY_RAID("reduceExpLostByRaid"),
	
	REDUCE_DEATH_PENALTY_BY_PVP("reduceDeathPenaltyByPvp"),
	REDUCE_DEATH_PENALTY_BY_MOB("reduceDeathPenaltyByMob"),
	REDUCE_DEATH_PENALTY_BY_RAID("reduceDeathPenaltyByRaid"),
	
	// Fishing
	FISHING_EXPERTISE("fishingExpertise"),
	
	// Affects the random weapon damage.
	RANDOM_DAMAGE("randomDamage"),
	
	// Living World: the newer gear's stats, in upstream's units. All neutral when nothing sets them.
	SKILL_POWER_ADD("skillPowerAdd"), // add: skill power (physical, blow and magic damage skills)
	MAGIC_CRIT_DMG_ADD("mCritPowerAdd"), // add: flat damage on a magic critical
	DEFENCE_MAGIC_CRITICAL_DAMAGE_ADD("defMCritDamageAdd"), // add: flat damage on a magic critical taken (negative resists)
	PHYSICAL_SKILL_CRITICAL_RATE("physicalSkillCriticalRate"), // mul: factor on a physical skill's critical chance; add: percent points
	PHYSICAL_SKILL_CRIT_DMG("physicalSkillCritDmg"), // mul (base 1): a physical skill's critical does (1 + stat) / 2 of its damage, as upstream; not blows
	PHYSICAL_SKILL_CRIT_DMG_ADD("physicalSkillCritDmgAdd"), // add: flat damage on a physical skill's critical; not blows
	REFLECT_DAMAGE_PERCENT_DEFENSE("reflectDamDef"), // add: percent points off the target's reflect
	ABSORB_DAMAGE_CHANCE("absorbDamChance"), // add: percent chance of the absorbDam given by the SAME item, skill or effect block; other absorbDam always drains
	ABSORB_DAMAGE_DEFENCE("absorbDamDefence"), // mul (base 1): factor on what an attacker drains from this creature
	ABNORMAL_RESIST_PHYSICAL("abnormalResPhysical"), // add: percent points off the land rate of physical debuffs
	ABNORMAL_RESIST_MAGICAL("abnormalResMagical"), // add: percent points off the land rate of magic debuffs
	PVP_DAMAGE_TAKEN("pvpDamageTaken"), // mul (base 1, never below 0.2): all damage from players, damage over time included
	ACCURACY_MAGIC("accMagic"), // add: against players only, offsets the target's mEvas
	MAGIC_EVASION_RATE("mEvas"), // add: against players only; upstream's steps, so it starts to count at 20 above the caster's accMagic
	SHOTS_BONUS("shotsBonus"), // mul (base 1): damage of a hit charged with a soulshot or spiritshot
	SOULSHOTS_BONUS("soulshotsBonus"), // mul (base 1): the same for soulshots only; a summon's Beast Soulshot hits take its owner's
	SPIRITSHOTS_BONUS("spiritshotsBonus"); // mul (base 1): the same for spiritshots only
	
	public static final int NUM_STATS = values().length;
	
	private final String _value;
	
	public String getValue()
	{
		return _value;
	}
	
	private Stat(String s)
	{
		_value = s;
	}
	
	public static Stat valueOfXml(String name)
	{
		// Item XML of the newer gear calls run speed "moveSpeed".
		String internName = name.equals("moveSpeed") ? MOVE_SPEED.getValue() : name.intern();
		for (Stat s : values())
		{
			if (s.getValue().equals(internName))
			{
				return s;
			}
		}
		
		throw new NoSuchElementException("Unknown name '" + internName + "' for enum BaseStats");
	}
}
