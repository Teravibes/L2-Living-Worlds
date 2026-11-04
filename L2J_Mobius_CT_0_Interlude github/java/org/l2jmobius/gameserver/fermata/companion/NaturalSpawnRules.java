package org.l2jmobius.gameserver.fermata.companion;

import java.util.Locale;

/**
 * Which world makers produce natural spawns. Only incarnations of natural makers, and the privates of a
 * natural non-boss master, are tameable.
 */
public final class NaturalSpawnRules
{
	/** Core's chamber maker (grand-boss lair guards). */
	public static final String CORE_LAIR_MAKER = "dg_20_21_03f_004";

	private NaturalSpawnRules()
	{
	}

	/**
	 * @param makerName : The maker name from the spawnlist (null for an unnamed maker).
	 * @param farmMaker : True when the maker's AI is the farm maker (Beast Farm and clan-hall farm animals).
	 * @return True when the maker's spawns are natural: not a quest-monster maker ({@code _qm}), not a boss-encounter maker ({@code _mb}, which covers the Sailren lair and the
	 *         Ice Fairy Sirra encounter), not a grand-boss lair maker (Core's {@code dg_20_21_03f_004}, any {@code orphen_*}), not a farm or clan-hall maker ({@code azit}).
	 */
	public static boolean isNaturalMaker(String makerName, boolean farmMaker)
	{
		if (makerName == null || makerName.isEmpty() || farmMaker)
		{
			return false;
		}

		final String name = makerName.toLowerCase(Locale.ROOT);
		if (name.contains("_qm") || name.contains("_mb") || name.contains("azit"))
		{
			return false;
		}

		if (name.equals(CORE_LAIR_MAKER) || name.startsWith("orphen_"))
		{
			return false;
		}

		return true;
	}
}
