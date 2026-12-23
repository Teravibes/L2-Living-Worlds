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
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.managers.ZoneManager;
import org.l2jmobius.gameserver.model.zone.ZoneType;
import org.l2jmobius.gameserver.model.zone.form.ZoneNPoly;
import org.l2jmobius.gameserver.model.zone.type.FishingZone;
import org.l2jmobius.gameserver.model.zone.type.WaterZone;

/**
 * Where a bot stands to fish: on dry ground at a shore inside a fishing zone, facing the water, with the bobber on real
 * water. Worked out once from the zones and the geodata.
 * <p>
 * Most Interlude fishing zones are not lakes but whole regions (the one around Innadril is about 65,000 by 108,000), so a
 * spot by a zone's corner can be a hillside far from any water (FPC-799: hot bots stood on a hill by the Catacomb of the
 * Heretic, or in Heine, "fishing" with no rod). The water is found instead: points of the zone where the geodata ground
 * lies under the surface of a water zone, and next to each the first dry ground a cast away.
 */
public final class FishingSpots
{
	/** A place to stand and the point on the water the line goes to. */
	public record Spot(int x, int y, int z, int baitX, int baitY, int baitZ)
	{
	}

	/** A fishing zone to search: its bounds and its shape. */
	public interface Area
	{
		int minX();

		int maxX();

		int minY();

		int maxY();

		boolean inside(int x, int y);
	}

	/** The ground and the water. */
	public interface Ground
	{
		/** @return whether there is terrain data at the point */
		boolean known(int x, int y);

		/** @return the ground height nearest under the height given */
		int height(int x, int y, int z);

		/** @return the surface height of the water zone over the point, or {@link Integer#MIN_VALUE} where there is none */
		int waterTop(int x, int y);
	}

	/** The grid the water is searched on. */
	static final int STEP = 300;
	/** At most one spot in a square this wide, so a long shore gives a spot every so often and not one every step. */
	static final int SPACING = 1500;
	/** How deep the water must be under the bobber. */
	static final int MIN_DEPTH = 30;
	/** How far above the water a place to stand may be: a bank, not a cliff. */
	static final int MAX_BANK = 150;
	/** The casts tried from the water point to the bank, nearest first. */
	private static final int[] CASTS =
	{
		90,
		130,
		170,
		210,
		250
	};
	/** The eight headings tried from a water point. */
	private static final double[][] HEADINGS =
	{
		{1, 0},
		{-1, 0},
		{0, 1},
		{0, -1},
		{0.7071, 0.7071},
		{0.7071, -0.7071},
		{-0.7071, 0.7071},
		{-0.7071, -0.7071}
	};

	/** The spots tried around one town, nearest first, before it counts as having none. */
	private static final int MAX_TRIED = 60;
	/** The plans one walk to a spot may take: a long way is walked in partial plans. */
	private static final int MAX_PLANS = 8;

	private static volatile List<Spot> _spots;
	private static final Map<ZoneCatalog.Point, Optional<Spot>> _byTown = new ConcurrentHashMap<>(); // a town's arrival point -> its spot, worked out on first use
	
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
	
	/**
	 * The spot a bot leaving a town goes to: the nearest one it can walk to. The nearest by distance can lie under a cliff (Dion, Rune, the Orc and
	 * Dwarven villages), where a live bot stopped some hundred units short and stood with no rod (FPC-861). Worked out once per town.
	 * @param town the town's arrival point
	 * @param range how far from it to look
	 * @return the spot, or null when the town has none it can walk to
	 */
	public static Spot forTown(ZoneCatalog.Point town, int range)
	{
		final List<Spot> spots = spots();
		if (spots.isEmpty())
		{
			return null;
		}
		return _byTown.computeIfAbsent(town, from -> Optional.ofNullable(walkable(spots, new HotColdHandoff.GeoTerrain(0), from, range))).orElse(null);
	}

	/** @return the nearest of the spots within the range that a walk from the point gets to, or null when there is none */
	static Spot walkable(List<Spot> spots, LivingRoute.Terrain terrain, ZoneCatalog.Point from, int range)
	{
		return spots.stream().filter(spot -> distance(from, spot) <= range).sorted(Comparator.comparingDouble(spot -> distance(from, spot))).limit(MAX_TRIED).filter(spot -> walks(terrain, from, spot)).findFirst().orElse(null);
	}

	/** @return whether a bot walking as a live one does (plan by plan, on from the end of a partial one) gets to the spot */
	private static boolean walks(LivingRoute.Terrain terrain, ZoneCatalog.Point from, Spot spot)
	{
		final ZoneCatalog.Point to = new ZoneCatalog.Point(spot.x(), spot.y(), spot.z());
		ZoneCatalog.Point here = from;
		for (int i = 0; i < MAX_PLANS; i++)
		{
			final double left = distance(here, spot);
			if (left <= HotColdHandoff.ARRIVE_RANGE)
			{
				return true;
			}
			final List<ZoneCatalog.Point> route = LivingRoute.plan(terrain, here, to);
			if ((route == null) || route.isEmpty() || (distance(route.getLast(), spot) >= left))
			{
				return false; // no nearer from here
			}
			here = route.getLast();
		}
		return distance(here, spot) <= HotColdHandoff.ARRIVE_RANGE;
	}

	private static double distance(ZoneCatalog.Point from, Spot spot)
	{
		return HandoffPolicy.planarDistance(from.x(), from.y(), spot.x(), spot.y());
	}

	private static List<Spot> spots()
	{
		List<Spot> spots = _spots;
		if (spots == null)
		{
			synchronized (FishingSpots.class)
			{
				spots = _spots;
				if (spots == null)
				{
					final Ground ground = new LiveGround();
					spots = new ArrayList<>();
					for (FishingZone zone : ZoneManager.getInstance().getAllZones(FishingZone.class))
					{
						if (zone.getZone() instanceof ZoneNPoly poly)
						{
							spots.addAll(scan(new ZoneArea(zone, poly), ground));
						}
					}
					spots = List.copyOf(spots);
					_spots = spots;
				}
			}
		}
		return spots;
	}

	/**
	 * Finds the places to fish in one zone: each point of the grid inside it with water deep enough under it, and next to it
	 * the first dry bank a cast away. At most one spot per {@link #SPACING} square.
	 * @param area the fishing zone
	 * @param ground the terrain and the water
	 * @return the spots, in no particular order
	 */
	static List<Spot> scan(Area area, Ground ground)
	{
		final List<Spot> found = new ArrayList<>();
		final Set<Long> taken = new HashSet<>();
		final int maxX = area.maxX();
		final int minY = area.minY();
		final int maxY = area.maxY();
		for (int x = area.minX(); x <= maxX; x += STEP)
		{
			for (int y = minY; y <= maxY; y += STEP)
			{
				final long square = (((long) Math.floorDiv(x, SPACING)) << 32) ^ (Math.floorDiv(y, SPACING) & 0xFFFFFFFFL);
				if (taken.contains(square) || !area.inside(x, y))
				{
					continue;
				}
				final int top = water(ground, x, y);
				if (top == Integer.MIN_VALUE)
				{
					continue;
				}
				final Spot spot = bank(area, ground, x, y, top);
				if (spot != null)
				{
					taken.add(square);
					found.add(spot);
				}
			}
		}
		return found;
	}

	/** @return the water surface over the point when the water there is deep enough to fish, else {@link Integer#MIN_VALUE} */
	private static int water(Ground ground, int x, int y)
	{
		if (!ground.known(x, y))
		{
			return Integer.MIN_VALUE;
		}
		final int top = ground.waterTop(x, y);
		if (top == Integer.MIN_VALUE)
		{
			return Integer.MIN_VALUE;
		}
		return (ground.height(x, y, top) <= (top - MIN_DEPTH)) ? top : Integer.MIN_VALUE;
	}

	/** @return a place on dry ground a cast away from the water point, facing it, or null when the water point has no bank near */
	private static Spot bank(Area area, Ground ground, int waterX, int waterY, int top)
	{
		for (int cast : CASTS)
		{
			for (double[] heading : HEADINGS)
			{
				final int x = (int) Math.round(waterX + (heading[0] * cast));
				final int y = (int) Math.round(waterY + (heading[1] * cast));
				if (!area.inside(x, y) || !ground.known(x, y))
				{
					continue; // the cast must land in the fishing zone, and the bank needs terrain data
				}
				final int z = ground.height(x, y, top + MAX_BANK);
				if ((z >= top) && (z <= (top + MAX_BANK)) && (water(ground, x, y) == Integer.MIN_VALUE))
				{
					return new Spot(x, y, z, waterX, waterY, top);
				}
			}
		}
		return null;
	}

	/** A fishing zone of the server. */
	private record ZoneArea(FishingZone zone, ZoneNPoly poly) implements Area
	{
		@Override
		public int minX()
		{
			return Arrays.stream(poly.getX()).min().orElse(0);
		}

		@Override
		public int maxX()
		{
			return Arrays.stream(poly.getX()).max().orElse(-1);
		}

		@Override
		public int minY()
		{
			return Arrays.stream(poly.getY()).min().orElse(0);
		}

		@Override
		public int maxY()
		{
			return Arrays.stream(poly.getY()).max().orElse(-1);
		}

		@Override
		public boolean inside(int x, int y)
		{
			return zone.isInsideZone(x, y);
		}
	}

	/** The server's geodata and water zones. */
	private static final class LiveGround implements Ground
	{
		@Override
		public boolean known(int x, int y)
		{
			return GeoEngine.getInstance().hasGeo(x, y);
		}

		@Override
		public int height(int x, int y, int z)
		{
			return GeoEngine.getInstance().getHeight(x, y, z);
		}

		@Override
		public int waterTop(int x, int y)
		{
			int top = Integer.MIN_VALUE;
			for (ZoneType zone : ZoneManager.getInstance().getZones(x, y))
			{
				if (zone instanceof WaterZone)
				{
					top = Math.max(top, zone.getZone().getHighZ());
				}
			}
			return top;
		}
	}
}
