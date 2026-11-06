package org.l2jmobius.gameserver.managers;

import java.util.ArrayList;
import java.util.List;
import java.util.function.IntPredicate;

/**
 * Which speed potions a party bot drinks in a fight. A bot only drinks the potions it carries (an .alt the player gave
 * one to, a bot that looted one); nothing is handed out here.
 * <ul>
 * <li>Attack speed (Greater Swift Attack Potion, then Potion of Alacrity) for a bot that hits with its weapon.</li>
 * <li>Casting speed (Greater Magic Haste Potion, then Magic Haste Potion) for a caster.</li>
 * </ul>
 * A potion is drunk only when it beats what holds its slot. Haste, Chant of Fury, Acumen and the potions share two
 * slots, and their abnormal level is their strength (Haste 1 and Potion of Alacrity are both x1.15, Haste 2 and the
 * Greater Swift Attack Potion both x1.33), so a potion whose level is not higher than the holder's would add nothing.
 * The best potion it carries that does beat the holder is drunk.
 */
public final class PhantomCombatPotions
{
	/** Greater Swift Attack Potion (skill 2035, Atk. Spd. x1.33) */
	public static final int GREATER_SWIFT_ATTACK = 1375;
	/** Potion of Alacrity (skill 2012, Atk. Spd. x1.15) */
	public static final int ALACRITY = 735;
	/** Greater Magic Haste Potion (skill 2169 level 2) */
	public static final int GREATER_MAGIC_HASTE = 6036;
	/** Magic Haste Potion (skill 2169 level 1) */
	public static final int MAGIC_HASTE = 6035;

	/** Attack speed potions, best first, with the abnormal level each one lands at. */
	static final int[][] ATTACK_SPEED =
	{
		{ GREATER_SWIFT_ATTACK, 2 },
		{ ALACRITY, 1 }
	};
	/** Casting speed potions, best first, with the abnormal level each one lands at. */
	static final int[][] CASTING_SPEED =
	{
		{ GREATER_MAGIC_HASTE, 3 },
		{ MAGIC_HASTE, 2 }
	};

	private PhantomCombatPotions()
	{
	}

	/**
	 * @param physical the bot hits with its weapon
	 * @param caster the bot casts attack or support spells
	 * @param attackHeld abnormal level of what holds the attack speed slot (ATTACK_TIME_DOWN), 0 when empty
	 * @param castingHeld abnormal level of what holds the casting speed slot (CASTING_TIME_DOWN), 0 when empty
	 * @param ready the bot carries this potion and it is off its reuse
	 * @return the potions to drink now, at most one of each kind, the best one it can drink
	 */
	public static List<Integer> pick(boolean physical, boolean caster, int attackHeld, int castingHeld, IntPredicate ready)
	{
		final List<Integer> out = new ArrayList<>(2);
		if (physical)
		{
			addBest(out, ATTACK_SPEED, attackHeld, ready);
		}
		if (caster)
		{
			addBest(out, CASTING_SPEED, castingHeld, ready);
		}
		return out;
	}

	private static void addBest(List<Integer> out, int[][] potions, int held, IntPredicate ready)
	{
		for (int[] potion : potions)
		{
			if ((potion[1] > held) && ready.test(potion[0]))
			{
				out.add(potion[0]);
				return;
			}
		}
	}
}
