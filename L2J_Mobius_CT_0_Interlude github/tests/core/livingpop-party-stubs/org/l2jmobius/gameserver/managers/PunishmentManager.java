package org.l2jmobius.gameserver.managers;

import org.l2jmobius.gameserver.model.punishment.PunishmentAffect;
import org.l2jmobius.gameserver.model.punishment.PunishmentType;

/** Controlled party-ban lookup with no database initialization. */
public class PunishmentManager
{
	private static final PunishmentManager INSTANCE = new PunishmentManager();
	public static boolean banned;
	public static PunishmentManager getInstance() { return INSTANCE; }
	public boolean hasPunishment(Object key, PunishmentAffect affect, PunishmentType type) { return banned; }
}
