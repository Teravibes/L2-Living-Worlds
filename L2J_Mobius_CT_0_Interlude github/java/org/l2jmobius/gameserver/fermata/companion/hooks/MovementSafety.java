package org.l2jmobius.gameserver.fermata.companion.hooks;

import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.geoengine.GeoEngine;

/**
 * Planned ground movement for the companion dashes, pulls and pushes: the geodata path walked cell by cell, the starting floor kept, the closest valid point when blocked.
 * Nothing is ever lifted. The per-step zone boundary check is left to {@code FERMATA-ADAPT} below.
 */
public final class MovementSafety
{
	/** A geodata cell. */
	public static final int STEP = 16;
	/** Never climb or drop more than this per cell crossed. */
	public static final int MAX_CELL_DZ = 32;
	
	private static final MovementSafety WORLD = new MovementSafety();
	
	private MovementSafety()
	{
	}
	
	public static MovementSafety world()
	{
		return WORLD;
	}
	
	/**
	 * @return The last safe point of a walk from {@code start} toward the target (the start when the first step is refused).
	 */
	public Location walk(Location start, int tx, int ty)
	{
		return walk(start, tx, ty, 0);
	}
	
	/** @return {@link #walk(Location, int, int)} seeing the doors and fences of {@code instanceId} */
	public Location walk(Location start, int tx, int ty, int instanceId)
	{
		final double dx = (double) tx - start.getX();
		final double dy = (double) ty - start.getY();
		final double length = Math.hypot(dx, dy);
		Location at = new Location(start.getX(), start.getY(), start.getZ());
		if (length < 1.0)
		{
			return at;
		}
		
		final GeoEngine geo = GeoEngine.getInstance();
		final int steps = (int) Math.ceil(length / STEP);
		for (int i = 1; i <= steps; i++)
		{
			final int nx = (i == steps) ? tx : (int) Math.round(start.getX() + ((dx * i * STEP) / length));
			final int ny = (i == steps) ? ty : (int) Math.round(start.getY() + ((dy * i * STEP) / length));
			if ((nx == at.getX()) && (ny == at.getY()))
			{
				continue;
			}
			
			// The world's edge is a wall.
			if ((nx < World.WORLD_X_MIN) || (nx > World.WORLD_X_MAX) || (ny < World.WORLD_Y_MIN) || (ny > World.WORLD_Y_MAX))
			{
				break;
			}
			
			// FERMATA-ADAPT: refuse crossing a restricted zone boundary (siege, instance walls) per step; add this pack's zone check if it needs one.
			final Location next = geo.getValidLocation(at.getX(), at.getY(), at.getZ(), nx, ny, at.getZ(), instanceId);
			if ((next.getX() != nx) || (next.getY() != ny))
			{
				break;
			}
			
			final int cells = Math.max(1, Math.abs(Math.floorDiv(nx, STEP) - Math.floorDiv(at.getX(), STEP)) + Math.abs(Math.floorDiv(ny, STEP) - Math.floorDiv(at.getY(), STEP)));
			if (Math.abs(next.getZ() - at.getZ()) > (MAX_CELL_DZ * cells))
			{
				break;
			}
			
			at = next;
		}
		
		return at;
	}
	
	public Location push(Location start, double dirX, double dirY, double distance)
	{
		return walk(start, (int) Math.round(start.getX() + (dirX * distance)), (int) Math.round(start.getY() + (dirY * distance)));
	}
}
