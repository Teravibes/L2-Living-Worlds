package org.l2jmobius.gameserver.fermata.companion.api;

/**
 * Companion operation outcomes and refusal reasons, with their wire ids.
 */
public enum CompanionReason
{
	OK(0),
	NOT_TAMER(1),
	DORMANT(2),
	ROSTER_FULL(3),
	CAPTURE_COOLDOWN(4),
	LEVEL_GAP(5),
	NOT_TAMEABLE(6),
	NOT_NATURAL_SPAWN(7),
	BOSS_OR_MINION(8),
	TARGET_INVALID(9),
	NOT_WEAKENED(10),
	HAS_SUMMON(11),
	IN_COMBAT(12),
	OUT_OF_RANGE(13),
	CALL_COOLDOWN(14),
	WOUNDED(15),
	WITHDRAWN(16),
	HABITAT(17),
	OLYMPIAD(18),
	STALE_REVISION(19),
	STALE_INCARNATION(20),
	NAME_MISMATCH(21),
	BUSY(22),
	NOT_FOUND(23),
	NOT_STORED(24),
	ABILITY_COOLDOWN(25),
	NOT_ENOUGH_MP(26),
	NO_TARGET(27),
	CLAIMED_BY_OTHER(28),
	INTERRUPTED(29),
	MOUNTED(30),
	INTERNAL(31);

	private static final CompanionReason[] VALUES = values();

	private final int _id;

	private CompanionReason(int id)
	{
		_id = id;
	}

	public int id()
	{
		return _id;
	}

	/**
	 * @param id : The wire id.
	 * @return the reason, or null for an unknown id.
	 */
	public static CompanionReason fromId(int id)
	{
		for (CompanionReason reason : VALUES)
			if (reason._id == id)
			{
				return reason;
			}
		return null;
	}
}
