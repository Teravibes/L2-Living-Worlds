package org.l2jmobius.gameserver.data.xml;

/** Deterministic experience catalog and a rendering-failure injection point. */
public final class ExperienceData
{
	private static final ExperienceData INSTANCE = new ExperienceData();
	public static boolean fail;
	public static ExperienceData getInstance()
	{
		if (fail) { throw new IllegalStateException("injected experience catalog failure"); }
		return INSTANCE;
	}
	public long getExpForLevel(int level) { return 1000L * level * level; }
	public byte getMaxLevel() { return 81; }
}
