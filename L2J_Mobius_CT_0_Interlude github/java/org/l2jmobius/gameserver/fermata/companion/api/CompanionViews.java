package org.l2jmobius.gameserver.fermata.companion.api;

import java.util.List;

/**
 * Outbound companion views.
 */
public final class CompanionViews
{
	private CompanionViews()
	{
	}

	/**
	 * One roster entry.
	 * @param rolls : Six signed percentages: HP, P.Atk, P.Def, M.Atk, M.Def, speed.
	 * @param traitMask : Bit 0 Night-born, 1 Pack-born, 2 Battle-scarred, 3 Region-born.
	 */
	public record Entry(int captureId, int slot, int appearanceNpcId, int familyId, int level, CompanionState state, int curHp, int maxHp, int curMp, int maxMp, byte[] rolls, int traitMask, int regionId, long woundedMs, int foodPercent, long capturedUnixSeconds, String name)
	{
	}

	/**
	 * The owner's whole roster (at most three entries).
	 */
	public record Roster(long revision, boolean tamer, boolean dormant, long captureCooldownMs, long callCooldownMs, int activeCaptureId, int activePetObjectId, List<Entry> entries)
	{
	}

	/**
	 * Beast Lore inspection of one target.
	 * @param familyId : 0xFFFF when the target belongs to no family.
	 * @param verdict : OK when it can be tamed now, otherwise the refusal.
	 */
	public record Inspect(int targetObjectId, int npcId, int familyId, int level, CompanionReason verdict, int minTamerLevel)
	{
	}

	/**
	 * Outcome of one request.
	 */
	public record Result(long opId, CompanionOp op, CompanionReason reason, int captureId)
	{
	}

	/**
	 * One ability of the active companion.
	 */
	public record Ability(int skillId, boolean passive, long cooldownMs, int mpCost)
	{
	}

	/**
	 * The active companion's abilities (at most three).
	 */
	public record Abilities(int petObjectId, int captureId, List<Ability> abilities)
	{
	}
}
