/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.managers;

/**
 * Where a party's ranged members (nukers, archers, healers, buffers) stand around a raid boss. Pure geometry, no world
 * access, so it is tested on its own; {@link PhantomRaidDanger} reads the boss's skills.
 * <ul>
 * <li>The ring: each ranged member has a fixed slot on a circle around the boss. The slots skip the cone in front of the
 * boss (where the tank stands and frontal attacks land) and, for a boss with a rear attack, the cone behind it.</li>
 * <li>The radius: the member's own reach, which puts it outside the boss's largest area attack centred on itself
 * whenever its reach allows that.</li>
 * </ul>
 */
public final class PhantomRaidRing
{
	/** Half the width of the cone in front of the boss that no slot uses (the tank's side). */
	public static final double FRONT_HALF_DEGREES = 60;
	/** Half the width of the cone behind a boss with a rear attack. */
	public static final double BEHIND_HALF_DEGREES = 50;

	/**
	 * What a boss's own skills make dangerous around it.
	 * @param roundRadius the largest dangerous area centred on the boss (0 when none)
	 * @param behind whether it has a dangerous attack behind it (a tail sweep)
	 */
	public record Danger(int roundRadius, boolean behind)
	{
		public static final Danger NONE = new Danger(0, false);
	}

	private PhantomRaidRing()
	{
	}

	/**
	 * The angle of one slot of the ring, spread evenly over the arcs left free: the whole circle minus the front cone,
	 * and minus the rear cone when the boss strikes behind.
	 * @param facingDegrees the way the boss faces
	 * @param slot this member's place, 0 based
	 * @param slots how many ranged members share the ring
	 * @param avoidBehind whether the rear cone is left free too
	 * @return the slot's angle in degrees, 0 to 360
	 */
	public static double slotAngle(double facingDegrees, int slot, int slots, boolean avoidBehind)
	{
		final int count = Math.max(1, slots);
		final int index = Math.floorMod(slot, count);
		final double side = 180 - FRONT_HALF_DEGREES - (avoidBehind ? BEHIND_HALF_DEGREES : 0); // free arc on each side
		final double total = avoidBehind ? (2 * side) : (360 - (2 * FRONT_HALF_DEGREES));
		double along = ((index + 0.5) * total) / count;
		double angle;
		if (!avoidBehind || (along < side))
		{
			angle = facingDegrees + FRONT_HALF_DEGREES + along; // from the edge of the front cone round one side
		}
		else
		{
			along -= side;
			angle = facingDegrees + 180 + BEHIND_HALF_DEGREES + along; // past the rear cone on the other side
		}
		return normalize(angle);
	}

	/**
	 * @param angleDegrees a bearing from the boss
	 * @param facingDegrees the way the boss faces
	 * @param avoidBehind whether the rear cone counts too
	 * @return whether the bearing is inside a cone no slot uses
	 */
	public static boolean inForbiddenCone(double angleDegrees, double facingDegrees, boolean avoidBehind)
	{
		final double off = Math.abs(difference(angleDegrees, facingDegrees));
		return (off < FRONT_HALF_DEGREES) || (avoidBehind && (off > (180 - BEHIND_HALF_DEGREES)));
	}

	/**
	 * Whether a member stands inside the boss's round danger although its reach would let it stand outside: it should
	 * move out to its slot at full reach. A member whose reach is shorter than the danger stays in reach (the dodge covers
	 * it when the boss casts).
	 * @param distance its distance from the boss
	 * @param reach how far it can act from
	 * @param dangerRadius the boss's round danger ({@link Danger#roundRadius()})
	 * @param margin the safety margin past the danger
	 * @return whether it is needlessly inside the danger
	 */
	public static boolean needlesslyClose(double distance, int reach, int dangerRadius, int margin)
	{
		final int safe = dangerRadius + margin;
		return (dangerRadius > 0) && (safe <= reach) && (distance < safe);
	}

	/** @return the signed difference a - b in degrees, -180 to 180 */
	public static double difference(double a, double b)
	{
		double d = normalize(a - b);
		if (d > 180)
		{
			d -= 360;
		}
		return d;
	}

	/** @return the angle in 0 to 360 */
	public static double normalize(double degrees)
	{
		double d = degrees % 360;
		return (d < 0) ? (d + 360) : d;
	}
}
