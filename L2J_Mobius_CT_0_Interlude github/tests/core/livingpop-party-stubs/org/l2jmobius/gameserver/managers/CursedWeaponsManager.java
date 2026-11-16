package org.l2jmobius.gameserver.managers;

/** Controlled curse lookup; never loads persisted game weapons. */
public class CursedWeaponsManager
{
	private static final CursedWeaponsManager INSTANCE = new CursedWeaponsManager();
	public static int bearer = -1;
	public static CursedWeaponsManager getInstance() { return INSTANCE; }
	public int checkOwnsWeaponId(int id) { return id == bearer ? 8190 : -1; }
}
