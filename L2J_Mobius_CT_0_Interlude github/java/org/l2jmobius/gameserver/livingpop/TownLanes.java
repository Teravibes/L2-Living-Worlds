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
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;

/**
 * Hot hunting 2.0 phase 3 (FPC-736): town lanes. Each bot walks a street at its own fixed side of the town walk (up to
 * {@link #LANE_SPREAD}), the way people keep to a side, instead of weaving over random points; and near a real player a bot that has
 * another bot right ahead on its line waits a moment behind it (same way) or steps aside (a bot standing or coming the other way).
 * Pure geometry: no game state.
 */
public final class TownLanes
{
	/** The furthest a bot keeps beside the town walk. */
	public static final double LANE_SPREAD = 60.0;
	/** A bot this close to the walk line keeps at least this far to its side, so two bots on one walk rarely share a line. */
	public static final double LANE_MIN = 15.0;
	/** Only with a real player this close does a bot look for bots ahead (nobody else sees the streets). */
	public static final int PLAYER_RANGE = 1500;
	/** How often a walking bot looks ahead, in ms. */
	public static final long LOOK_MS = 500L;
	/** A bot further ahead than this is not in the way yet. */
	public static final double LOOK_AHEAD = 150.0;
	/** A bot further to the side of the line than this is not in the way. */
	public static final double LOOK_WIDTH = 50.0;
	/** How far a step aside goes to the side, and forward. */
	public static final double STEP_SIDE = 70.0;
	public static final double STEP_FORWARD = 80.0;
	/** How long a bot waits behind one going its way, in ms. */
	public static final long WAIT_MS = 700L;
	/** Two headings closer than this (radians) are the same way. */
	public static final double SAME_WAY = Math.toRadians(50);

	private TownLanes()
	{
	}

	/** @return the bot's own side of the walk for this seed, from -LANE_SPREAD to LANE_SPREAD, never nearer the line than LANE_MIN */
	public static double side(long seed)
	{
		final long mixed = (seed * 0x9E3779B97F4A7C15L) ^ (seed >>> 29);
		final double share = (((mixed >>> 13) & 0xFFFF) / (double) 0xFFFF); // 0..1
		final double size = LANE_MIN + (share * (LANE_SPREAD - LANE_MIN));
		return (((mixed >>> 41) & 1L) == 0L) ? size : -size;
	}

	/**
	 * @return the walk point moved {@code side} to the right of the walking direction there (positive is right): the direction from the
	 *         point before to the point after it (either may be null at the ends; both null leaves the point where it is)
	 */
	public static Point shift(Point before, Point at, Point after, double side)
	{
		final Point from = (before != null) ? before : at;
		final Point to = (after != null) ? after : at;
		final double dx = to.x() - from.x();
		final double dy = to.y() - from.y();
		final double length = Math.hypot(dx, dy);
		if (length < 1.0)
		{
			return at;
		}
		// The right of a walk heading (dx, dy) in the game's x/y plane: (-dy, dx) normalised.
		final double nx = -dy / length;
		final double ny = dx / length;
		return new Point((int) Math.round(at.x() + (nx * side)), (int) Math.round(at.y() + (ny * side)), at.z());
	}

	/**
	 * Where another character stands from a walker's view: along its line to its next point, and to the right of it.
	 * @return {along, right}; along is negative behind it
	 */
	public static double[] relative(int x, int y, int toX, int toY, int otherX, int otherY)
	{
		final double hx = toX - x;
		final double hy = toY - y;
		final double length = Math.hypot(hx, hy);
		if (length < 1.0)
		{
			return new double[] { -1.0, 0.0 };
		}
		final double ux = hx / length;
		final double uy = hy / length;
		final double ox = otherX - x;
		final double oy = otherY - y;
		return new double[] { (ox * ux) + (oy * uy), (ox * -uy) + (oy * ux) };
	}

	/** @return whether a character at this place (from {@link #relative}) is right ahead on the line */
	public static boolean inTheWay(double[] place)
	{
		return (place[0] > 20.0) && (place[0] <= LOOK_AHEAD) && (Math.abs(place[1]) <= LOOK_WIDTH);
	}

	/** @return whether two headings in radians point the same way */
	public static boolean sameWay(double a, double b)
	{
		double d = Math.abs(a - b) % (2 * Math.PI);
		if (d > Math.PI)
		{
			d = (2 * Math.PI) - d;
		}
		return d <= SAME_WAY;
	}

	/**
	 * @return the point a step aside from where the walker stands, away from the side the other one is on (to its left when the other is
	 *         right on the line), and a little forward
	 */
	public static Point stepAside(int x, int y, int z, int toX, int toY, double otherRight)
	{
		final double hx = toX - x;
		final double hy = toY - y;
		final double length = Math.max(1.0, Math.hypot(hx, hy));
		final double ux = hx / length;
		final double uy = hy / length;
		final double away = (otherRight > 0.0) ? -STEP_SIDE : STEP_SIDE; // the right of (ux, uy) is (-uy, ux)
		return new Point((int) Math.round(x + (ux * STEP_FORWARD) + (-uy * away)), (int) Math.round(y + (uy * STEP_FORWARD) + (ux * away)), z);
	}
}
