package org.l2jmobius.gameserver.fermata.companion;

import org.l2jmobius.gameserver.fermata.companion.api.CompanionReason;
import org.l2jmobius.gameserver.fermata.companion.api.CompanionState;

/**
 * The companion rules as pure functions over facts the service gathers from the world. Every verdict is a {@link CompanionReason}; {@link CompanionReason#OK} allows.
 * Keeping the decisions here lets them be tested without a world, a database or NPC templates.
 */
public final class CompanionRules
{
	private CompanionRules()
	{
	}

	/**
	 * Everything Tame Beast (and Beast Lore's verdict) needs to know about one tamer and one target.
	 * @param tamer : The Animal Tamer flag.
	 * @param rosterHasEntries : The roster holds companions (with the flag off it is dormant).
	 * @param targetIsMonster : The target is a {@code Monster} incarnation.
	 * @param targetAlive : It is alive, not decayed and in the world.
	 * @param raceAllowed : Its combat race is ANIMAL or BEAST ({@code NpcTemplate.getRace()}).
	 * @param member : Its family member row, or null when no family covers it.
	 * @param bossOrMinion : It is a raid or grand boss, or a minion of one.
	 * @param naturalSpawn : The incarnation spawned naturally.
	 * @param tamerLevel : The tamer's level.
	 * @param beastLevel : The target's level.
	 * @param rosterFull : Every slot is taken or reserved.
	 * @param hasSummon : The tamer has any pet, servitor or companion out.
	 * @param captureCooldownMs : The remaining capture cooldown.
	 * @param targetHpPercent : The target's HP in percent.
	 * @param claimedByOther : Another tamer's Tame Beast channel holds the target.
	 */
	public record TameFacts(boolean tamer, boolean rosterHasEntries, boolean targetIsMonster, boolean targetAlive, boolean raceAllowed, CompanionFamilies.Member member, boolean bossOrMinion, boolean naturalSpawn, int tamerLevel, int beastLevel, boolean rosterFull, boolean hasSummon, long captureCooldownMs, double targetHpPercent, boolean claimedByOther)
	{
	}

	/**
	 * @param facts : The facts.
	 * @param weakenPercent : {@code TameWeakenPercent}.
	 * @param levelGap : {@code TameLevelGap}.
	 * @return The first refusal, in the order a player can act on it (who you are, what the target is, your roster, then the fight), or OK.
	 */
	public static CompanionReason checkTame(TameFacts facts, int weakenPercent, int levelGap)
	{
		if (!facts.tamer())
		{
			return facts.rosterHasEntries() ? CompanionReason.DORMANT : CompanionReason.NOT_TAMER;
		}

		if (!facts.targetIsMonster() || !facts.targetAlive())
		{
			return CompanionReason.TARGET_INVALID;
		}

		if (!facts.raceAllowed() || facts.member() == null || !facts.member().tameable())
		{
			return CompanionReason.NOT_TAMEABLE;
		}

		if (facts.bossOrMinion())
		{
			return CompanionReason.BOSS_OR_MINION;
		}

		if (!facts.naturalSpawn())
		{
			return CompanionReason.NOT_NATURAL_SPAWN;
		}

		if (facts.tamerLevel() < minTamerLevel(facts.beastLevel(), levelGap))
		{
			return CompanionReason.LEVEL_GAP;
		}

		if (facts.rosterFull())
		{
			return CompanionReason.ROSTER_FULL;
		}

		if (facts.hasSummon())
		{
			return CompanionReason.HAS_SUMMON;
		}

		if (facts.captureCooldownMs() > 0)
		{
			return CompanionReason.CAPTURE_COOLDOWN;
		}

		if (facts.targetHpPercent() > weakenPercent)
		{
			return CompanionReason.NOT_WEAKENED;
		}

		if (facts.claimedByOther())
		{
			return CompanionReason.CLAIMED_BY_OTHER;
		}

		return CompanionReason.OK;
	}

	/**
	 * @param beastLevel : The beast's level.
	 * @param levelGap : {@code TameLevelGap}.
	 * @return The lowest tamer level allowed (at least 1).
	 */
	public static int minTamerLevel(int beastLevel, int levelGap)
	{
		return Math.max(1, beastLevel - levelGap);
	}

	/**
	 * @param wildLevel : The wild beast's level.
	 * @param ownerLevel : The tamer's level.
	 * @return The new companion's level: the wild level capped at the owner's, within 1-81.
	 */
	public static int companionLevel(int wildLevel, int ownerLevel)
	{
		return Math.clamp(Math.min(wildLevel, ownerLevel), 1, 81);
	}

	/**
	 * Everything Call needs to know.
	 * @param tamer : The Animal Tamer flag.
	 * @param rosterHasEntries : The roster holds companions.
	 * @param revisionMatches : The client echoed the current roster revision.
	 * @param found : The capture id is a live roster record.
	 * @param state : That record's effective persisted state (an elapsed Wounded rest reads as Stored).
	 * @param recordBusy : That record is already active or being summoned.
	 * @param inOlympiad : The owner is in an Olympiad match.
	 * @param mounted : The owner is mounted.
	 * @param hasSummon : The owner has any pet, servitor or companion out.
	 * @param ownerBusy : A call is pending, or the owner is dead, casting, attacking or leaving the world.
	 * @param callCooldownMs : The remaining shared call cooldown.
	 * @param msSinceCombat : Milliseconds since the owner last dealt or took damage ({@code Long.MAX_VALUE} for never).
	 * @param waterBound : The companion only exists in water.
	 * @param inWater : The owner is in a water zone.
	 */
	public record CallFacts(boolean tamer, boolean rosterHasEntries, boolean revisionMatches, boolean found, CompanionState state, boolean recordBusy, boolean inOlympiad, boolean mounted, boolean hasSummon, boolean ownerBusy, long callCooldownMs, long msSinceCombat, boolean waterBound, boolean inWater)
	{
	}

	/**
	 * @param facts : The facts.
	 * @param outOfCombatMs : {@code OutOfCombatSeconds} in ms.
	 * @return The first refusal, or OK.
	 */
	public static CompanionReason checkCall(CallFacts facts, long outOfCombatMs)
	{
		if (!facts.tamer())
		{
			return facts.rosterHasEntries() ? CompanionReason.DORMANT : CompanionReason.NOT_TAMER;
		}

		if (!facts.revisionMatches())
		{
			return CompanionReason.STALE_REVISION;
		}

		if (!facts.found())
		{
			return CompanionReason.NOT_FOUND;
		}

		if (facts.inOlympiad())
		{
			return CompanionReason.OLYMPIAD;
		}

		if (facts.mounted())
		{
			return CompanionReason.MOUNTED;
		}

		if (facts.hasSummon() || facts.recordBusy())
		{
			return CompanionReason.HAS_SUMMON;
		}

		if (facts.ownerBusy())
		{
			return CompanionReason.BUSY;
		}

		if (facts.state() == CompanionState.WOUNDED)
		{
			return CompanionReason.WOUNDED;
		}

		if (facts.state() == CompanionState.WITHDRAWN)
		{
			return CompanionReason.WITHDRAWN;
		}

		if (facts.state() != CompanionState.STORED)
		{
			return CompanionReason.NOT_STORED;
		}

		if (facts.callCooldownMs() > 0)
		{
			return CompanionReason.CALL_COOLDOWN;
		}

		if (facts.msSinceCombat() < outOfCombatMs)
		{
			return CompanionReason.IN_COMBAT;
		}

		if (facts.waterBound() && !facts.inWater())
		{
			return CompanionReason.HABITAT;
		}

		return CompanionReason.OK;
	}

	/**
	 * @param found : The capture id is a live roster record.
	 * @param revisionMatches : The client echoed the current roster revision.
	 * @param state : The record's effective persisted state.
	 * @param active : It is summoned or being summoned.
	 * @param storedName : Its display name.
	 * @param typedName : The name the player typed to confirm.
	 * @return The refusal, or OK. Only a stored companion can be released, and only by its exact name.
	 */
	public static CompanionReason checkRelease(boolean found, boolean revisionMatches, CompanionState state, boolean active, String storedName, String typedName)
	{
		if (!revisionMatches)
		{
			return CompanionReason.STALE_REVISION;
		}

		if (!found)
		{
			return CompanionReason.NOT_FOUND;
		}

		if (active || state != CompanionState.STORED)
		{
			return CompanionReason.NOT_STORED;
		}

		if (typedName == null || storedName == null || !storedName.equals(typedName))
		{
			return CompanionReason.NAME_MISMATCH;
		}

		return CompanionReason.OK;
	}

	/**
	 * @param msSinceCombat : Milliseconds since the owner last dealt or took damage.
	 * @param outOfCombatMs : {@code OutOfCombatSeconds} in ms.
	 * @return True when the owner counts as out of combat.
	 */
	public static boolean isOutOfCombat(long msSinceCombat, long outOfCombatMs)
	{
		return msSinceCombat >= outOfCombatMs;
	}
}
