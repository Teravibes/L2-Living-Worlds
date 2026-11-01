package org.l2jmobius.gameserver.fermata.companion.abilities;

/**
 * The pure rules of the companion kits: numbers in, numbers out, no world. The ability scripts call these.
 */
public final class CompanionRules
{
	/** Reuse bands of the family abilities. */
	public static final int REUSE_SHORT = 12_000;
	public static final int REUSE_MEDIUM = 30_000;
	public static final int REUSE_LONG = 120_000;

	/** MP bands, in percent of the companion's maximum MP. */
	public static final double MP_LOW = 4;
	public static final double MP_MEDIUM = 8;
	public static final double MP_HIGH = 12;

	/** Area abilities never hit more than this many targets. */
	public static final int AREA_CAP = 5;

	/** The single-target NPC nuke (NPC Blaze - Magic 4157) power by NPC skill level band: the "standard magic hit" of the kits. */
	private static final int[] MAGIC_LEVELS = { 10, 20, 30, 40, 50, 60, 70, 75, 80, 85, 90, 95 };
	private static final double[] MAGIC_POWER = { 18, 26, 38, 52, 68, 85, 102, 110, 116, 122, 126, 129 };

	/** The hatchling heal (Bright Heal 4713) power by pet skill level band: the "small heal" of the kits. */
	private static final double[] HEAL_POWER = { 33, 61, 98, 145, 198, 251, 298, 316, 330, 338, 341, 342 };

	private CompanionRules()
	{
	}

	/**
	 * @param maxMp : The companion's maximum MP.
	 * @param percent : The ability's MP band in percent.
	 * @return The MP the ability costs: at least 1.
	 */
	public static int mpCost(int maxMp, double percent)
	{
		if (percent <= 0)
		{
			return 0;
		}

		return Math.max(1, (int) Math.ceil(maxMp * percent / 100.0));
	}

	/**
	 * @param baseMs : The duration against monsters.
	 * @param pvpMs : The ability's duration against players (0 for the same).
	 * @param againstPlayer : True when the target is a player or a player's summon.
	 * @return The duration that applies.
	 */
	public static long controlMs(long baseMs, long pvpMs, boolean againstPlayer)
	{
		return (againstPlayer && pvpMs > 0) ? pvpMs : baseMs;
	}

	/**
	 * @param level : The companion's level.
	 * @return The power of a standard single-target magic hit at that level (linear between bands, from 9 at level 1).
	 */
	public static double standardMagicPower(int level)
	{
		return interpolate(level, MAGIC_POWER, 9);
	}

	/**
	 * @param level : The companion's level.
	 * @return The power of a small heal at that level (from 15 at level 1).
	 */
	public static double smallHealPower(int level)
	{
		return interpolate(level, HEAL_POWER, 15);
	}

	private static double interpolate(int level, double[] values, double atLevelOne)
	{
		if (level <= 1)
		{
			return atLevelOne;
		}

		if (level < MAGIC_LEVELS[0])
		{
			return atLevelOne + (values[0] - atLevelOne) * (level - 1) / (MAGIC_LEVELS[0] - 1.0);
		}

		for (int i = 1; i < MAGIC_LEVELS.length; i++)
		{
			if (level <= MAGIC_LEVELS[i])
			{
				final double t = (level - MAGIC_LEVELS[i - 1]) / (double) (MAGIC_LEVELS[i] - MAGIC_LEVELS[i - 1]);
				return values[i - 1] + (values[i] - values[i - 1]) * t;
			}
		}
		return values[values.length - 1];
	}

	/**
	 * Additive stacking with multiplicative funcs: step {@code k} multiplies by {@code (1 + step k) / (1 + step (k - 1))}, so {@code n} active
	 * steps give exactly {@code 1 + step n}.
	 * @param k : The step, from 1.
	 * @param step : The bonus per step (0.04 for 4%).
	 * @return The multiplier of that step.
	 */
	public static double stepRatio(int k, double step)
	{
		return (1 + step * k) / (1 + step * (k - 1));
	}

	/**
	 * @param count : How many things count (enemies close, party members close, enemies swept).
	 * @param step : The bonus per thing.
	 * @param maxSteps : The cap.
	 * @return The multiplier: {@code 1 + step min(count, maxSteps)}.
	 */
	public static double stacked(int count, double step, int maxSteps)
	{
		return 1 + step * Math.clamp(count, 0, maxSteps);
	}

	/**
	 * Throat Clamp: the remaining damage of the clamped bleed, dealt at once.
	 * @param remainingTicks : Ticks the bleed still had.
	 * @param perTick : Its damage per tick.
	 * @return The burst.
	 */
	public static double bleedBurst(int remainingTicks, double perTick)
	{
		return Math.max(0, remainingTicks) * Math.max(0, perTick);
	}

	/**
	 * Deep Wounds: a bleed's ticks, lengthened.
	 * @param baseTicks : The ticks without the passive.
	 * @param factor : 1.5 for "50% longer".
	 * @param maxTicks : The template's longest count.
	 * @return The ticks to land.
	 */
	public static int lengthenedTicks(int baseTicks, double factor, int maxTicks)
	{
		return Math.clamp(Math.round(baseTicks * factor), 1, Math.max(1, maxTicks));
	}

	/**
	 * Executioner's Blow.
	 * @param hpRatio : The target's HP ratio.
	 * @param threshold : 0.3.
	 * @param againstPlayer : True against a player.
	 * @param bonus : The bonus against monsters (1.0 doubles).
	 * @param pvpBonus : The bonus against players (0.5).
	 * @return The damage multiple of the blow's base.
	 */
	public static double executionerMultiplier(double hpRatio, double threshold, boolean againstPlayer, double bonus, double pvpBonus)
	{
		if (hpRatio >= threshold)
		{
			return 1;
		}

		return 1 + (againstPlayer ? pvpBonus : bonus);
	}

	/**
	 * Savage Maul's follow-up.
	 * @param rushTargetId : The object id of the last Stalker's Rush target, 0 for none.
	 * @param rushAtMs : When it landed.
	 * @param targetId : The maul's target.
	 * @param nowMs : Now.
	 * @param windowMs : 5000.
	 * @param bonus : 0.6.
	 * @return The multiplier of the maul.
	 */
	public static double followUpMultiplier(int rushTargetId, long rushAtMs, int targetId, long nowMs, long windowMs, double bonus)
	{
		return (rushTargetId != 0 && rushTargetId == targetId && nowMs - rushAtMs <= windowMs) ? 1 + bonus : 1;
	}

	/**
	 * Stalker's Rush.
	 * @param startDistance : The distance to the target when the rush starts.
	 * @param threshold : 300.
	 * @param againstPlayer : True against a player.
	 * @param pvpChance : The critical chance that replaces the certainty against players (0.5).
	 * @return The forced critical chance: 1 for a sure critical, 0 for the ordinary roll.
	 */
	public static double rushCriticalChance(double startDistance, double threshold, boolean againstPlayer, double pvpChance)
	{
		if (startDistance < threshold)
		{
			return 0;
		}

		return againstPlayer ? pvpChance : 1;
	}

	/**
	 * Sickle Claw.
	 * @param base : The critical chance from the front.
	 * @param side : True when the raptor is at the target's side.
	 * @param behind : True when it is behind the target.
	 * @param sideBonus : Added from the side.
	 * @param behindBonus : Added from behind.
	 * @return The critical chance.
	 */
	public static double flankCriticalChance(double base, boolean side, boolean behind, double sideBonus, double behindBonus)
	{
		final double bonus = behind ? behindBonus : side ? sideBonus : 0;
		return Math.min(1, base + bonus);
	}

	/**
	 * @param lastMs : The last time the reaction ran, or a very old time.
	 * @param nowMs : Now.
	 * @param gapMs : The least time between two reactions.
	 * @return True if the reaction may run now.
	 */
	public static boolean ready(long lastMs, long nowMs, long gapMs)
	{
		return nowMs - lastMs >= gapMs;
	}

	/**
	 * Spell Unweaving uses the retail Mage Bane chance with the companion's level as the skill level.
	 * @param casterLevel : The companion's level.
	 * @param targetLevel : The target's level.
	 * @param power : The base rate.
	 * @param effectPeriodSeconds : The buff's period.
	 * @param vulnerability : The target's cancel vulnerability.
	 * @return The chance in percent, within the Mage Bane limits (40-95).
	 */
	public static double unweaveChance(int casterLevel, int targetLevel, double power, int effectPeriodSeconds, double vulnerability)
	{
		final double rate = (2 * (casterLevel - targetLevel) + power + effectPeriodSeconds / 120.0) * vulnerability;
		return Math.clamp(rate, 40, 95);
	}

	/**
	 * Mana Hunger.
	 * @param hitDamage : The damage the ordinary attack dealt.
	 * @param targetMp : The target's current MP.
	 * @param ratio : The MP burned per point of damage.
	 * @return The MP burned.
	 */
	public static double manaBurn(double hitDamage, double targetMp, double ratio)
	{
		return Math.max(0, Math.min(targetMp, hitDamage * ratio));
	}

	/**
	 * Restless Spirits.
	 * @param index : The current spirit, -1 for none.
	 * @return The next of the four spirits.
	 */
	public static int nextSpirit(int index)
	{
		return (index + 1) % 4;
	}

	/**
	 * Stone Gaze.
	 * @param poisoned : True if the target is poisoned.
	 * @param againstPlayer : True against a player.
	 * @param ms : The base, poisoned, against-player and poisoned against-player durations.
	 * @return The petrification duration.
	 */
	public static long gazeMs(boolean poisoned, boolean againstPlayer, long[] ms)
	{
		return ms[(againstPlayer ? 2 : 0) + (poisoned ? 1 : 0)];
	}

	/**
	 * Shared Quarry.
	 * @param companionTarget : The wolf's target.
	 * @param ownerTarget : The owner's target.
	 * @param companion : The wolf.
	 * @param owner : The owner.
	 * @param ownerFighting : True while the owner attacks or casts.
	 * @return True when both aim at the same enemy and the owner fights it.
	 */
	public static boolean sharedQuarry(Object companionTarget, Object ownerTarget, Object companion, Object owner, boolean ownerFighting)
	{
		return ownerFighting && companionTarget != null && companionTarget == ownerTarget && companionTarget != companion && companionTarget != owner;
	}

	/**
	 * Windcaller.
	 * @param mystic : True for a swamp mystic.
	 * @param silenced : True while it is silenced (magic muted).
	 * @param base : Its ordinary attack range.
	 * @param windRange : The wind bolt's range.
	 * @return The attack range.
	 */
	public static int windcallerRange(boolean mystic, boolean silenced, int base, int windRange)
	{
		return (mystic && !silenced) ? Math.max(base, windRange) : base;
	}

	/**
	 * Leeching Bite.
	 * @param damage : The damage the bite dealt.
	 * @param share : The share the bat recovers.
	 * @return The HP the bat recovers.
	 */
	public static double leech(double damage, double share)
	{
		return Math.max(0, damage) * Math.max(0, share);
	}

	/**
	 * Long Tongue.
	 * @param distance : The distance between the toad and its target.
	 * @param arrival : How close the pull brings it (the pulled creature's own arrival tolerance).
	 * @param againstPlayer : True against a player.
	 * @return How far the target is pulled: the whole way, or half of it against a player.
	 */
	public static double pullDistance(double distance, double arrival, boolean againstPlayer)
	{
		final double full = Math.max(0, distance - arrival);
		return againstPlayer ? full / 2 : full;
	}
}
