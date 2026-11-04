package org.l2jmobius.gameserver.fermata.companion.abilities;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/**
 * The footprints of the companion area abilities on the ground plane: circles, cones in front of the companion and lines through the target.
 * A creature counts when any part of its collision circle is inside. Pure: positions in, ids out.
 */
public final class CompanionGeometry
{
	/**
	 * A creature as the footprints see it.
	 * @param id : Its object id.
	 * @param x : X.
	 * @param y : Y.
	 * @param radius : Its collision radius.
	 */
	public record Spot(int id, double x, double y, double radius)
	{
	}

	private CompanionGeometry()
	{
	}

	/**
	 * @param cx : The circle's centre X.
	 * @param cy : The circle's centre Y.
	 * @param reach : Its radius.
	 * @param spot : A creature.
	 * @return True if the creature's circle touches the footprint.
	 */
	public static boolean inCircle(double cx, double cy, double reach, Spot spot)
	{
		return Math.hypot(spot.x() - cx, spot.y() - cy) <= reach + spot.radius();
	}

	/**
	 * @param ox : The cone's apex X (the companion).
	 * @param oy : The apex Y.
	 * @param dirX : The X of the direction it faces (any length).
	 * @param dirY : The Y of the direction.
	 * @param range : How far the cone reaches.
	 * @param halfAngleDeg : Half its opening (60 for a 120 degree arc).
	 * @param spot : A creature.
	 * @return True if the creature's circle touches the cone.
	 */
	public static boolean inCone(double ox, double oy, double dirX, double dirY, double range, double halfAngleDeg, Spot spot)
	{
		final double dx = spot.x() - ox;
		final double dy = spot.y() - oy;
		final double distance = Math.hypot(dx, dy);
		if (distance > range + spot.radius())
		{
			return false;
		}

		// A creature standing on the apex is inside.
		if (distance <= spot.radius() + 1)
		{
			return true;
		}

		final double length = Math.hypot(dirX, dirY);
		if (length < 1e-9)
		{
			return true;
		}

		final double cos = (dx * dirX + dy * dirY) / (distance * length);
		final double angle = Math.toDegrees(Math.acos(Math.clamp(cos, -1.0, 1.0)));
		// The creature's own width widens the arc it may touch.
		final double widen = Math.toDegrees(Math.asin(Math.min(1.0, spot.radius() / distance)));
		return angle <= halfAngleDeg + widen;
	}

	/**
	 * A line from the companion through its target, continuing {@code extend} beyond it.
	 * @param ox : The companion's X.
	 * @param oy : The companion's Y.
	 * @param tx : The target's X.
	 * @param ty : The target's Y.
	 * @param extend : How far behind the target the line reaches.
	 * @param halfWidth : Half the line's width.
	 * @param spot : A creature.
	 * @return True if the creature stands behind the target, inside the line.
	 */
	public static boolean behindInLine(double ox, double oy, double tx, double ty, double extend, double halfWidth, Spot spot)
	{
		final double lx = tx - ox;
		final double ly = ty - oy;
		final double length = Math.hypot(lx, ly);
		if (length < 1e-9)
		{
			return false;
		}

		final double ux = lx / length;
		final double uy = ly / length;
		final double px = spot.x() - ox;
		final double py = spot.y() - oy;
		final double along = px * ux + py * uy;
		final double across = Math.abs(px * uy - py * ux);
		return along > length && along <= length + extend + spot.radius() && across <= halfWidth + spot.radius();
	}

	/**
	 * Choose the creatures of a footprint: the main target first (when it is inside), then the closest to the given point, at most {@code cap}.
	 * @param candidates : The creatures near the footprint.
	 * @param inside : The footprint.
	 * @param fromX : Where distances are measured from.
	 * @param fromY : Where distances are measured from.
	 * @param mainId : The main target's object id, 0 for none.
	 * @param cap : The most creatures.
	 * @return The chosen ids, main target first.
	 */
	public static List<Integer> pick(List<Spot> candidates, Predicate<Spot> inside, double fromX, double fromY, int mainId, int cap)
	{
		final List<Spot> in = new ArrayList<>();
		Spot main = null;
		for (Spot spot : candidates)
		{
			if (!inside.test(spot))
			{
				continue;
			}

			if (spot.id() == mainId)
			{
				main = spot;
			}
			else
			{
				in.add(spot);
			}
		}

		in.sort(Comparator.comparingDouble((Spot s) -> Math.hypot(s.x() - fromX, s.y() - fromY)).thenComparingInt(Spot::id));
		final List<Integer> out = new ArrayList<>(Math.min(cap, in.size() + 1));
		if (main != null && cap > 0)
		{
			out.add(main.id());
		}

		for (Spot spot : in)
		{
			if (out.size() >= cap)
			{
				break;
			}

			out.add(spot.id());
		}
		return out;
	}
}
