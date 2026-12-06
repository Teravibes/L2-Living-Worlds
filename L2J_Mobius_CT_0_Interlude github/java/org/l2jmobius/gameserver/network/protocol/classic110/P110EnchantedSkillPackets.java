package org.l2jmobius.gameserver.network.protocol.classic110;

import org.l2jmobius.gameserver.data.xml.SkillData;

/**
 * Classic display of enchanted skills. Native levels 101+ are (base level, sub level = route * 1000 + enchant) on the wire;
 * the route arithmetic is P110SkillEnchantPackets'. Every outgoing skill-level field and the incoming shortcut use these two helpers.
 */
public final class P110EnchantedSkillPackets
{
	private P110EnchantedSkillPackets()
	{
	}

	/** Classic level field of a native level: the skill's top base level for an enchanted level, the level itself otherwise. */
	public static int level(int skillId, int nativeLevel)
	{
		if (!enchanted(nativeLevel)) return nativeLevel;
		final int base = SkillData.getInstance().getMaxLevel(skillId);
		return base > 0 ? base : 1;
	}

	/** Classic sub level field of a native level: 0 unless it is a known route step. */
	public static int sub(int nativeLevel)
	{
		if (!enchanted(nativeLevel)) return 0;
		try
		{
			return P110SkillEnchantPackets.subLevel(nativeLevel);
		}
		catch (IllegalArgumentException e)
		{
			return 0; // shortcut: a native level outside every route (131-140, 171+ gaps) shows as the base skill; stock and module data have none.
		}
	}

	private static boolean enchanted(int nativeLevel)
	{
		return nativeLevel > 100;
	}
}
