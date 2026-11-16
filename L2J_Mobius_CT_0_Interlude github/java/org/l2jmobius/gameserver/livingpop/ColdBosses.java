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

import java.util.Random;

/**
 * The respawn rules of the raid and grand bosses, for the cold sim's sim-time boss ledger (SimSpeed above 1). Above speed 1 a cold raid does not kill the real boss: the
 * boss is kept dead until the sim time the stock server would bring it back, by the stock rules (RaidBossSpawnManager.updateStatus for a raid boss; the boss scripts'
 * onKill for a grand boss: interval hours plus or minus the random hours, GrandBossConfig).
 */
public final class ColdBosses
{
	private ColdBosses()
	{
	}

	/**
	 * RaidBossSpawnManager.updateStatus: the spawn's respawn delays times the raid multipliers, cut to int, a random delay between the two (both ends included).
	 * @param minMs the spawn's shortest respawn delay
	 * @param maxMs the spawn's longest
	 * @param minMultiplier RaidMinRespawnMultiplier
	 * @param maxMultiplier RaidMaxRespawnMultiplier
	 * @param rng the host's random
	 * @return the wait after a kill, in ms
	 */
	public static long raidDelay(long minMs, long maxMs, double minMultiplier, double maxMultiplier, Random rng)
	{
		final int min = (int) (minMs * minMultiplier);
		final int max = (int) (maxMs * maxMultiplier);
		return (max <= min) ? min : (min + (long) rng.nextInt(max - min + 1));
	}

	/**
	 * The grand boss scripts' respawn: the interval plus a random part from minus to plus the random hours (both ends included), as getRandom(-range, range) gives it.
	 * @param intervalHours GrandBossConfig *_SPAWN_INTERVAL
	 * @param randomHours GrandBossConfig *_SPAWN_RANDOM
	 * @param rng the host's random
	 * @return the wait after a kill, in ms
	 */
	public static long grandDelay(int intervalHours, int randomHours, Random rng)
	{
		final long range = Math.max(0, randomHours) * 3_600_000L;
		return (intervalHours * 3_600_000L) + ((range > 0) ? (-range + (long) (rng.nextDouble() * ((2 * range) + 1))) : 0L);
	}

	/** @return the boss script that owns a grand boss's respawn, or null for a boss that has none here */
	public static String script(int bossId)
	{
		return switch (bossId)
		{
			case 29001 -> "QueenAnt";
			case 29006 -> "Core";
			case 29014 -> "Orfen";
			case 29022 -> "Zaken";
			case 29019 -> "Antharas";
			case 29028 -> "Valakas";
			case 29020 -> "Baium";
			case 29045 -> "Frintezza";
			default -> null;
		};
	}

	/** @return the event of that script that unlocks the boss (sets it ALIVE and spawns it) */
	public static String unlockEvent(int bossId)
	{
		return switch (bossId)
		{
			case 29001 -> "queen_unlock";
			case 29006 -> "core_unlock";
			case 29014 -> "orfen_unlock";
			case 29022 -> "zaken_unlock";
			case 29019, 29020 -> "CLEAR_STATUS";
			case 29028 -> "VALAKAS_UNLOCK";
			case 29045 -> "frintezza_unlock";
			default -> null;
		};
	}
}
