package org.l2jmobius.gameserver.model.stats;

/**
 * The chance a physical attack lands, in thousandths: 88% at equal accuracy and evasion, 2% per point of difference, times the position/weather bonus, floored at 27.5% and capped at 98%.
 * Pure math, so the real hit roll and the cold bot sim use one formula.
 */
public final class HitChance
{
	public static final int MIN = 275;
	public static final int MAX = 980;
	
	private HitChance()
	{
	}
	
	/**
	 * @param accuracyMinusEvasion attacker accuracy minus target evasion
	 * @param conditionBonus the HitConditionBonusData multiplier (1 = none)
	 * @return the chance out of 1000, compared against a roll of 0 to 999
	 */
	public static int permille(int accuracyMinusEvasion, double conditionBonus)
	{
		int chance = (88 + (2 * accuracyMinusEvasion)) * 10;
		chance *= conditionBonus;
		return Math.max(MIN, Math.min(MAX, chance));
	}
}
