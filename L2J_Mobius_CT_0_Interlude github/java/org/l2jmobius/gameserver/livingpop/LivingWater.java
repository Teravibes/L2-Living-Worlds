/*
 * Copyright (c) 2013 L2jMobius
 *
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.util.logging.Logger;

import org.l2jmobius.gameserver.managers.ZoneManager;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.zone.ZoneId;
import org.l2jmobius.gameserver.model.zone.type.WaterZone;

/**
 * Water safety for live Living Population bots (FPC-729).
 * <p>
 * A live bot could keep the water flag and its drowning timer after it had left the water: the zone counter that marks a creature as in
 * water was left above zero (a zone enter and exit for the same creature can run on two threads at once, and the counter never goes
 * below zero, so an exit that runs first is lost). The bot then swam at swim speed on dry land and lost 1% of its HP a second once its
 * breath ran out, in town too, until a restart. {@link #clearStale} drops such a flag where the bot stands in no water zone. A bot that
 * swims too long (deep sea on a straight walk) is sent to town by the handoff before it drowns ({@link #SWIM_LIMIT_MS}).
 */
public final class LivingWater
{
	private static final Logger LOGGER = Logger.getLogger(LivingWater.class.getName());

	/** How long (real time) a live bot may swim before it heads for town: its breath lasts about 60 s, a Scroll of Escape takes up to 20 s. */
	static final long SWIM_LIMIT_MS = 30_000L;

	private LivingWater()
	{
	}

	/**
	 * @param player a character
	 * @return whether it stands inside a water zone where it is now
	 */
	public static boolean inRealWater(Player player)
	{
		return ZoneManager.getInstance().getZone(player.getX(), player.getY(), player.getZ(), WaterZone.class) != null;
	}

	/**
	 * Drops a stuck water flag and drowning timer from a live character that stands in no water zone. Does nothing while it is dead or
	 * teleporting, or when it really is in water.
	 * @param player a live Living Population character
	 * @return {@code true} if it had a stuck flag and it was cleared
	 */
	public static boolean clearStale(Player player)
	{
		if ((player == null) || (!player.isInsideZone(ZoneId.WATER) && !player.isInWater()))
		{
			return false;
		}
		if (player.isDead() || player.isTeleporting() || (player.getWorldRegion() == null) || inRealWater(player))
		{
			return false;
		}
		// Water zones that still list it take it off the proper way (their exit lowers the counter and stops the timer).
		for (WaterZone zone : ZoneManager.getInstance().getAllZones(WaterZone.class))
		{
			zone.removeCharacter(player);
		}
		// Whatever the lists did not account for is the lost exit: lower the counter to zero.
		for (int i = 0; (i < 64) && player.isInsideZone(ZoneId.WATER); i++)
		{
			player.setInsideZone(ZoneId.WATER, false);
		}
		player.stopWaterTask();
		player.broadcastUserInfo();
		LOGGER.info("LivingPopulation: " + player.getName() + " had a stuck water flag at " + player.getX() + "," + player.getY() + "," + player.getZ() + " (no water there): cleared");
		return true;
	}
}
