package org.l2jmobius.gameserver.network;

import org.l2jmobius.gameserver.model.spawns.Spawn;

/** A spawn with no heading keeps -1 (random per spawn); fixed headings stay clamped to 0..65535. */
public final class P110SpawnHeadingTest
{
	public static void main(String[] args) throws Exception
	{
		final Spawn spawn = new Spawn((org.l2jmobius.gameserver.model.actor.templates.NpcTemplate) null);
		spawn.setHeading(-1);
		check(spawn.getHeading() == -1, "no-heading spawn lost its -1 marker: " + spawn.getHeading());
		spawn.setHeading(49152);
		check(spawn.getHeading() == 49152, "fixed heading changed");
		spawn.setHeading(70000);
		check(spawn.getHeading() == 65535, "upper clamp");
		spawn.setHeading(-5);
		check(spawn.getHeading() == -1, "below -1 must read as random");
		System.out.println("P110SpawnHeadingTest passed");
	}
	
	private static void check(boolean ok, String why)
	{
		if (!ok)
		{
			throw new AssertionError(why);
		}
	}
}
