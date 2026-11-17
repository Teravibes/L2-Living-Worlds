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
 * Where a rotating auto-spawn (the Mammon merchants) stands on the sim clock above SimSpeed 1, where the stock
 * AutoSpawnHandler still moves it on real time. The stock rule, copied: every respawn delay it spawns at a location
 * (random, or the next one in order) and is taken away despawn delay - 1 s later. Pure, so it tests on its own.
 */
public final class MammonRotation
{
	/**
	 * @param index the location it stands at (or stood at last)
	 * @param shownAt when it spawned there (sim time)
	 * @param nextAt when it spawns again (sim time)
	 */
	public record State(int index, long shownAt, long nextAt)
	{
	}

	private MammonRotation()
	{
	}

	/**
	 * Moves the rotation on to {@code now}: a spawn for every respawn delay that has passed, as the stock fixed-rate task does.
	 * @param random whether the stock spawn picks a random location (otherwise the next in order)
	 */
	public static State step(State state, long now, long respawnMs, int locations, boolean random, Random rng)
	{
		if ((respawnMs <= 0) || (locations <= 0))
		{
			return state;
		}
		State at = state;
		while (now >= at.nextAt())
		{
			final int index = random ? rng.nextInt(locations) : ((at.index() + 1) % locations);
			at = new State(index, at.nextAt(), at.nextAt() + respawnMs);
		}
		return at;
	}

	/** @return whether it stands at its location at {@code now}: from its spawn until the despawn (despawn delay - 1 s, as the stock despawner) */
	public static boolean shown(State state, long now, long despawnMs)
	{
		return (despawnMs <= 0) || ((now >= state.shownAt()) && (now < (state.shownAt() + despawnMs - 1000L)));
	}
}
