package org.l2jmobius.gameserver.fermata.companion.api;

/**
 * Companion request operations, with their wire ids.
 */
public enum CompanionOp
{
	ROSTER(1),
	CALL(2),
	DISMISS(3),
	RELEASE(4),
	ABILITY(5),
	FEED(6);

	private static final CompanionOp[] VALUES = values();

	private final int _id;

	private CompanionOp(int id)
	{
		_id = id;
	}

	public int id()
	{
		return _id;
	}

	/**
	 * @param id : The wire id.
	 * @return the operation, or null for an unknown id.
	 */
	public static CompanionOp fromId(int id)
	{
		for (CompanionOp op : VALUES)
			if (op._id == id)
			{
				return op;
			}
		return null;
	}
}
