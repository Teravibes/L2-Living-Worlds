import java.util.List;
import java.util.Set;

import org.l2jmobius.gameserver.managers.PhantomCombatPotions;

public class PhantomCombatPotionsTest
{
	private static int checks;

	private static void check(boolean condition, String message)
	{
		checks++;
		if (!condition)
		{
			throw new AssertionError(message);
		}
	}

	public static void main(String[] args)
	{
		final int swift = PhantomCombatPotions.GREATER_SWIFT_ATTACK;
		final int alacrity = PhantomCombatPotions.ALACRITY;
		final int gMagic = PhantomCombatPotions.GREATER_MAGIC_HASTE;
		final int magic = PhantomCombatPotions.MAGIC_HASTE;
		final Set<Integer> all = Set.of(swift, alacrity, gMagic, magic);

		check(PhantomCombatPotions.pick(true, false, 0, 0, all::contains).equals(List.of(swift)), "a fighter with nothing in the slot drinks the best attack speed potion");
		check(PhantomCombatPotions.pick(true, false, 0, 0, Set.of(alacrity)::contains).equals(List.of(alacrity)), "with only Alacrity it drinks Alacrity");
		check(PhantomCombatPotions.pick(true, false, 1, 0, all::contains).equals(List.of(swift)), "Haste 1 is beaten by the Greater Swift Attack Potion");
		check(PhantomCombatPotions.pick(true, false, 1, 0, Set.of(alacrity)::contains).isEmpty(), "Alacrity adds nothing over Haste 1");
		check(PhantomCombatPotions.pick(true, false, 2, 0, all::contains).isEmpty(), "nothing beats Haste 2 or Chant of Fury 2");
		check(PhantomCombatPotions.pick(true, false, 0, 0, id -> false).isEmpty(), "a bot with no potion (or on reuse) drinks nothing");
		check(PhantomCombatPotions.pick(false, true, 0, 0, all::contains).equals(List.of(gMagic)), "a caster drinks the best casting speed potion, never attack speed");
		check(PhantomCombatPotions.pick(false, true, 2, 0, all::contains).equals(List.of(gMagic)), "Acumen 2 is beaten by the Greater Magic Haste Potion");
		check(PhantomCombatPotions.pick(false, true, 0, 2, Set.of(magic)::contains).isEmpty(), "Magic Haste adds nothing over Acumen 2");
		check(PhantomCombatPotions.pick(false, true, 0, 3, all::contains).isEmpty(), "nothing beats Acumen 3");
		check(PhantomCombatPotions.pick(true, true, 0, 0, all::contains).equals(List.of(swift, gMagic)), "a Warcryer that melees and casts drinks one of each");
		check(PhantomCombatPotions.pick(false, false, 0, 0, all::contains).isEmpty(), "a bot that neither hits nor casts drinks nothing");
		System.out.println("PhantomCombatPotionsTest: " + checks + " checks passed");
	}
}
