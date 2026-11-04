package org.l2jmobius.gameserver.fermata.companion.api;

/**
 * Persistent companion states with their wire ids. DORMANT is only sent while the owner's Animal Tamer flag is off; RELEASED is never sent.
 */
public enum CompanionState
{
	STORED(0),
	ACTIVE(1),
	WOUNDED(2),
	WITHDRAWN(3),
	DORMANT(4),
	RELEASED(5);

	private static final CompanionState[] VALUES = values();

	private final int _id;

	private CompanionState(int id)
	{
		_id = id;
	}

	public int id()
	{
		return _id;
	}

	/**
	 * @param id : The wire or database id.
	 * @return the state, or null for an unknown id.
	 */
	public static CompanionState fromId(int id)
	{
		for (CompanionState state : VALUES)
			if (state._id == id)
			{
				return state;
			}
		return null;
	}
}
