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

import java.util.ArrayList;
import java.util.List;

import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.managers.ZoneManager;
import org.l2jmobius.gameserver.model.zone.ZoneType;
import org.l2jmobius.gameserver.model.zone.form.ZoneNPoly;
import org.l2jmobius.gameserver.model.zone.type.FishingZone;
import org.l2jmobius.gameserver.model.zone.type.WaterZone;

/**
 * Where a bot stands to fish: just outside a corner of each fishing zone, facing its middle, with the bobber on the
 * water. Worked out once from the zones and the geodata.
 */
public final class FishingSpots
{
	/** A place to stand and the point on the water the line goes to. */
	public record Spot(int x, int y, int z, int baitX, int baitY, int baitZ)
	{
	}
	
	private static volatile List<Spot> _spots;
	
	private FishingSpots()
	{
	}
	
	/** @return every fishing spot (where a bot stands to fish) */
	public static List<Spot> all()
	{
		return spots();
	}

	/** @return the fishing spot nearest to the point, or null when there is none within the range */
	public static Spot near(int x, int y, int range)
	{
		Spot best = null;
		double bestDistance = (double) range * range;
		for (Spot spot : spots())
		{
			final double dx = spot.x() - x;
			final double dy = spot.y() - y;
			final double distance = (dx * dx) + (dy * dy);
			if (distance <= bestDistance)
			{
				bestDistance = distance;
				best = spot;
			}
		}
		return best;
	}
	
	private static List<Spot> spots()
	{
		List<Spot> spots = _spots;
		if (spots == null)
		{
			spots = new ArrayList<>();
			for (FishingZone zone : ZoneManager.getInstance().getAllZones(FishingZone.class))
			{
				if (zone.getZone() instanceof ZoneNPoly poly)
				{
					final int[] xs = poly.getX();
					final int[] ys = poly.getY();
					final int cx = poly.getCenterPoint().getX();
					final int cy = poly.getCenterPoint().getY();
					for (int i = 0; i < xs.length; i++)
					{
						final Spot spot = spotAt(zone, xs[i], ys[i], cx, cy);
						if (spot != null)
						{
							spots.add(spot);
						}
					}
				}
			}
			_spots = spots;
		}
		return spots;
	}
	
	/** Walks out from a corner of the zone until dry ground, then casts back toward the middle. */
	private static Spot spotAt(FishingZone zone, int nx, int ny, int cx, int cy)
	{
		final double len = Math.hypot(nx - cx, ny - cy);
		if (len < 1)
		{
			return null;
		}
		final double dx = (nx - cx) / len;
		final double dy = (ny - cy) / len;
		final int waterZ = zone.getWaterZ();
		for (int out = 40; out <= 400; out += 40)
		{
			final int x = (int) (nx + (dx * out));
			final int y = (int) (ny + (dy * out));
			if (zone.isInsideZone(x, y) || inWater(x, y))
			{
				continue;
			}
			for (int cast = 250; cast >= 90; cast -= 40)
			{
				final int bx = (int) (x - (dx * cast));
				final int by = (int) (y - (dy * cast));
				if (zone.isInsideZone(bx, by))
				{
					return new Spot(x, y, GeoEngine.getInstance().getHeight(x, y, waterZ + 200), bx, by, waterZ);
				}
			}
			return null;
		}
		return null;
	}
	
	private static boolean inWater(int x, int y)
	{
		for (ZoneType zone : ZoneManager.getInstance().getZones(x, y))
		{
			if (zone instanceof WaterZone)
			{
				return true;
			}
		}
		return false;
	}
}
