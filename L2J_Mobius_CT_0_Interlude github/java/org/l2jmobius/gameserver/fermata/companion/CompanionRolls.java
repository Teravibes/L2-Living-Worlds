package org.l2jmobius.gameserver.fermata.companion;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.random.RandomGenerator;
import org.l2jmobius.gameserver.model.stats.Stat;

/**
 * Capture individuality: six stat rolls bounded by {@code StatRollPercent} around the template baseline, and the four capture-context traits with their bonus and drawback.
 * Rolled once at capture and hidden until then; nothing is generated per wild spawn.
 */
public final class CompanionRolls
{
	/** Night-born: +5% P.Atk and M.Atk at night, -3% by day. */
	public static final double NIGHT_BORN_NIGHT = 1.05;
	public static final double NIGHT_BORN_DAY = 0.97;
	/** Pack-born: +5% P.Def and M.Def while the owner is in a party, -3% solo. */
	public static final double PACK_BORN_PARTY = 1.05;
	public static final double PACK_BORN_SOLO = 0.97;
	/** Battle-scarred: +8% max HP, -5% Atk. Spd. */
	public static final double BATTLE_SCARRED_HP = 1.08;
	public static final double BATTLE_SCARRED_ATK_SPD = 0.95;
	/** Region-born: +10% resistance to the region's element (its damage multiplier x0.9), -5% to the opposite (x1.05). */
	public static final double REGION_RESIST = 0.90;
	public static final double REGION_WEAKNESS = 1.05;
	/** Battle-scarred: the tamer's HP ratio must be below this at commit. */
	public static final double BATTLE_SCARRED_HP_RATIO = 0.25;

	/** The rolled stats, in roll order (HP, P.Atk, P.Def, M.Atk, M.Def, speed). */
	private static final Stat[] ROLLED =
	{
		Stat.MAX_HP,
		Stat.POWER_ATTACK,
		Stat.POWER_DEFENCE,
		Stat.MAGIC_ATTACK,
		Stat.MAGIC_DEFENCE,
		Stat.MOVE_SPEED
	};

	private CompanionRolls()
	{
	}

	/**
	 * @param random : The random source.
	 * @param percent : {@code StatRollPercent} (0-50).
	 * @return Six signed rolls, each uniform over the integers in [-percent, +percent].
	 */
	public static byte[] roll(RandomGenerator random, int percent)
	{
		final int bound = Math.clamp(percent, 0, 50);
		final byte[] rolls = new byte[CompanionRecord.ROLLS];
		for (int i = 0; i < rolls.length; i++)
		{
			rolls[i] = (byte) (random.nextInt(2 * bound + 1) - bound);
		}
		return rolls;
	}

	/**
	 * The conditions met when the capture commits.
	 * @param night : Game time is night ({@code GameTimeTaskManager.isNight()}).
	 * @param packAlive : The beast's master, or one of its privates, was alive.
	 * @param tamerHpRatio : The tamer's HP ratio (0-1).
	 * @param regionId : The region of the tamer's map tile (0 none).
	 */
	public record TraitFacts(boolean night, boolean packAlive, double tamerHpRatio, int regionId)
	{
	}

	/**
	 * @param facts : The capture conditions.
	 * @return The trait mask: every trait whose condition was met.
	 */
	public static int traits(TraitFacts facts)
	{
		int mask = 0;
		if (facts.night())
		{
			mask |= CompanionRecord.TRAIT_NIGHT_BORN;
		}
		if (facts.packAlive())
		{
			mask |= CompanionRecord.TRAIT_PACK_BORN;
		}
		if (facts.tamerHpRatio() < BATTLE_SCARRED_HP_RATIO)
		{
			mask |= CompanionRecord.TRAIT_BATTLE_SCARRED;
		}
		if (CompanionRegions.isValidRegion(facts.regionId()))
		{
			mask |= CompanionRecord.TRAIT_REGION_BORN;
		}
		return mask;
	}

	/**
	 * @param roll : A roll in percent.
	 * @return Its stat multiplier.
	 */
	public static double multiplier(int roll)
	{
		return 1 + roll / 100.0;
	}

	/**
	 * Build the stat functions of a companion's individuality. They are applied before HP and MP are restored, so the stored HP is read against the rolled maximum.
	 * @param owner : The func owner.
	 * @param rolls : The six rolls.
	 * @param traitMask : The trait mask.
	 * @param regionId : The Region-born region.
	 * @param night : Live game-night condition (Night-born).
	 * @param inParty : Live owner-in-party condition (Pack-born).
	 * @return The functions.
	 */
	public static List<CompanionStatFunc> funcs(Object owner, byte[] rolls, int traitMask, int regionId, BooleanSupplier night, BooleanSupplier inParty)
	{
		final List<CompanionStatFunc> funcs = new ArrayList<>(14);
		for (int i = 0; i < ROLLED.length && i < rolls.length; i++)
			if (rolls[i] != 0)
			{
				funcs.add(new CompanionStatFunc(owner, ROLLED[i], multiplier(rolls[i])));
			}

		if ((traitMask & CompanionRecord.TRAIT_NIGHT_BORN) != 0)
		{
			funcs.add(new CompanionStatFunc(owner, Stat.POWER_ATTACK, NIGHT_BORN_NIGHT, NIGHT_BORN_DAY, night));
			funcs.add(new CompanionStatFunc(owner, Stat.MAGIC_ATTACK, NIGHT_BORN_NIGHT, NIGHT_BORN_DAY, night));
		}

		if ((traitMask & CompanionRecord.TRAIT_PACK_BORN) != 0)
		{
			funcs.add(new CompanionStatFunc(owner, Stat.POWER_DEFENCE, PACK_BORN_PARTY, PACK_BORN_SOLO, inParty));
			funcs.add(new CompanionStatFunc(owner, Stat.MAGIC_DEFENCE, PACK_BORN_PARTY, PACK_BORN_SOLO, inParty));
		}

		if ((traitMask & CompanionRecord.TRAIT_BATTLE_SCARRED) != 0)
		{
			funcs.add(new CompanionStatFunc(owner, Stat.MAX_HP, BATTLE_SCARRED_HP));
			funcs.add(new CompanionStatFunc(owner, Stat.POWER_ATTACK_SPEED, BATTLE_SCARRED_ATK_SPD));
		}

		final Stat[] elements = CompanionRegions.elements(regionId);
		if ((traitMask & CompanionRecord.TRAIT_REGION_BORN) != 0 && elements != null)
		{
			// Mobius elemental resistances are additive: +10 and -5 stand for the +10% and -5%. FERMATA-ADAPT: check against this pack's calcAttributeBonus.
			funcs.add(CompanionStatFunc.add(owner, elements[0], (1 - REGION_RESIST) * 100));
			funcs.add(CompanionStatFunc.add(owner, elements[1], (1 - REGION_WEAKNESS) * 100));
		}
		return funcs;
	}

	/** Steadfast Bulk (family 32, skill 9408): the only family passive with an unconditional max HP factor in 09300-09408.xml. */
	public static final int STEADFAST_BULK_FAMILY = 32;
	public static final double STEADFAST_BULK_MAX_HP = 1.1;

	/**
	 * @param familyId : The family id.
	 * @return The family passive's unconditional max HP factor (1 for every family but Steadfast Bulk's).
	 */
	public static double passiveMaxHp(int familyId)
	{
		return (familyId == STEADFAST_BULK_FAMILY) ? STEADFAST_BULK_MAX_HP : 1.0;
	}

	/**
	 * @param baseMaxHp : The template max HP at the companion's level, with the CON bonus and the family passive's factor (see
	 *            {@code CompanionService.baseMaxHp}).
	 * @param rolls : The rolls.
	 * @param traitMask : The traits.
	 * @return The max HP a stored companion shows (rolled HP and Battle-scarred, without passives or buffs).
	 */
	public static int storedMaxHp(double baseMaxHp, byte[] rolls, int traitMask)
	{
		double value = baseMaxHp * multiplier(rolls[CompanionRecord.ROLL_HP]);
		if ((traitMask & CompanionRecord.TRAIT_BATTLE_SCARRED) != 0)
		{
			value *= BATTLE_SCARRED_HP;
		}
		return (int) value;
	}
}
