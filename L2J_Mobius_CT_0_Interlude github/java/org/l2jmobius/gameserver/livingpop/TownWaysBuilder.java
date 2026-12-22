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

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import org.l2jmobius.gameserver.config.GeoEngineConfig;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.geoengine.geodata.Cell;
import org.l2jmobius.gameserver.geoengine.util.GridLineIterator2D;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Teleport;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Town;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Zone;
import org.l2jmobius.gameserver.util.GeoUtils;

/**
 * Development tool, not run by the server (FPC-734): works out {@code town_ways.xml}, the walking ways of hot hunting 2.0 phase 3. For
 * every zone it plans, on the real geodata, the walk from each gatekeeper landing of the zone and from the nearest shopping town on the
 * same land to the zone's spot nearest that start, with the same route planner the bots use but a far larger search, and keeps the
 * ways it finds whole. Doors are not in this search (they need the database): a closed door on a way is met at run time, where the
 * bot plans that stretch again.
 * <p>
 * Run from {@code dist/game} with the server jars on the class path:
 * {@code java -cp "../libs/*" org.l2jmobius.gameserver.livingpop.TownWaysBuilder <geodata folder> <zones.xml> <out town_ways.xml> <water zone xml>...}
 */
public final class TownWaysBuilder
{
	/** The node budget of one way's search (the bots' own walk plans use {@link LivingRoute#MAX_NODES}). */
	private static final int NODES = 400_000;
	/** A start further than this from the zone is not walked from (a town across the map). */
	private static final double MAX_WALK = 30_000.0;
	/** A zone's {@code walkFrom} town is walked from up to this far (FPC-768). */
	private static final double MAX_TOWN_WALK = 40_000.0;
	/** A start this close to the zone needs no way: the bots' own planner walks it. */
	private static final double MIN_WALK = 2_500.0;
	/** As {@code GeoEngine.HEIGHT_INCREASE_LIMIT}. */
	private static final int HEIGHT_INCREASE_LIMIT = 40;

	private TownWaysBuilder()
	{
	}

	public static void main(String[] args) throws Exception
	{
		if (args.length < 3)
		{
			System.out.println("usage: TownWaysBuilder <geodata folder> <zones.xml> <out town_ways.xml> <water zone xml>...");
			return;
		}
		GeoEngineConfig.GEODATA_PATH = Path.of(args[0]);
		GeoEngineConfig.AVOID_OBSTRUCTED_PATH_NODES = true;
		final ZoneCatalog catalog = ZoneCatalog.load(Path.of(args[1]));
		final List<double[]> water = new ArrayList<>();
		for (int i = 3; i < args.length; i++)
		{
			water.addAll(waterBoxes(Path.of(args[i])));
		}
		final GeoEngine geo = GeoEngine.getInstance();
		final OfflineTerrain terrain = new OfflineTerrain(geo, water);

		// Each start and target once: zone areas share their landings and towns.
		final Map<String, Job> jobs = new LinkedHashMap<>();
		for (Zone zone : catalog.zones())
		{
			if (zone.spots().isEmpty())
			{
				continue;
			}
			final Town walkFrom = (zone.walkFrom() == null) ? null : catalog.town(zone.walkFrom());
			if (walkFrom == null)
			{
				for (Teleport teleport : zone.teleports())
				{
					if (teleport.arrival() != null)
					{
						addJob(jobs, catalog, zone, "landing from " + teleport.town(), teleport.arrival(), null, null, MAX_WALK);
					}
				}
			}
			// A zone walked in from its town (FPC-768) is walked from there only, and a little further than other walks.
			final Town town = (walkFrom != null) ? walkFrom : catalog.nearestShoppingTown(zone.center());
			if (town != null)
			{
				// From the shops (where a walk to town ends); a grocer inside a house has no step out on the grid, so the arrival and the
				// gatekeeper are tried after it.
				addJob(jobs, catalog, zone, town.name(), ColdLifeShopping.shopsOf(town), town.arrival(), town.gatekeeper(), (walkFrom != null) ? MAX_TOWN_WALK : MAX_WALK);
			}
		}
		System.out.println("ways to plan: " + jobs.size());
		final AtomicInteger done = new AtomicInteger();
		final long started = System.currentTimeMillis();
		jobs.values().parallelStream().forEach(job ->
		{
			// The zone spots' heights are written loosely (up to a few hundred off the ground): the way ends on the ground under the spot.
			final Point target = new Point(job.target.x(), job.target.y(), terrain.height(job.target.x(), job.target.y(), job.target.z()));
			for (Point start : job.starts)
			{
				if ((start == null) || (job.way != null))
				{
					continue;
				}
				final List<Point> route = LivingRoute.plan(terrain, start, target, NODES);
				if ((route != null) && !route.isEmpty() && route.getLast().equals(target))
				{
					final List<Point> points = new ArrayList<>();
					points.add(new Point(start.x(), start.y(), terrain.height(start.x(), start.y(), start.z())));
					points.addAll(route);
					job.way = new TownWays.Way(job.zone, job.from, List.copyOf(points));
				}
			}
			final int count = done.incrementAndGet();
			if ((count % 50) == 0)
			{
				System.out.println(count + "/" + jobs.size() + " in " + ((System.currentTimeMillis() - started) / 1000L) + " s");
			}
		});
		final List<TownWays.Way> ways = new ArrayList<>();
		int missing = 0;
		for (Job job : jobs.values())
		{
			if (job.way != null)
			{
				ways.add(job.way);
			}
			else
			{
				missing++;
				System.out.println("no way: " + job.from + " -> " + job.zone + " " + key(job.start) + " -> " + key(job.target));
			}
		}
		ways.sort(Comparator.comparing(TownWays.Way::zone).thenComparing(TownWays.Way::from));
		Files.writeString(Path.of(args[2]), TownWays.write(ways, "Walking ways of hot hunting 2.0 (FPC-734), made by TownWaysBuilder from the shipped geodata and zones.xml. Do not edit by hand: run the builder again after a zones.xml or geodata change."), StandardCharsets.UTF_8);
		System.out.println("wrote " + ways.size() + " ways, " + missing + " not found, in " + ((System.currentTimeMillis() - started) / 1000L) + " s");
	}

	private static final class Job
	{
		final String zone;
		final String from;
		final Point start;
		final Point[] starts;
		final Point target;
		TownWays.Way way;

		Job(String zone, String from, Point[] starts, Point target)
		{
			this.zone = zone;
			this.from = from;
			this.start = starts[0];
			this.starts = starts;
			this.target = target;
		}
	}

	private static void addJob(Map<String, Job> jobs, ZoneCatalog catalog, Zone zone, String from, Point start, Point second, Point third, double maxWalk)
	{
		Point target = null;
		for (Point spot : zone.spots())
		{
			if ((target == null) || (planar(spot, start) < planar(target, start)))
			{
				target = spot;
			}
		}
		final double distance = planar(start, target);
		if ((distance < MIN_WALK) || (distance > maxWalk) || !catalog.sameLand(start, target))
		{
			return;
		}
		jobs.putIfAbsent(key(start) + ">" + key(target), new Job(zone.name(), from, new Point[] { start, second, third }, target));
	}

	private static String key(Point point)
	{
		return point.x() + "," + point.y() + "," + point.z();
	}

	private static double planar(Point a, Point b)
	{
		return Math.hypot(a.x() - b.x(), a.y() - b.y());
	}

	/** @return the water zones of a zone file as boxes {minX, maxX, minY, maxY, minZ, maxZ} (a polygon by its bounds) */
	private static List<double[]> waterBoxes(Path file) throws Exception
	{
		final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		final NodeList zones = factory.newDocumentBuilder().parse(file.toFile()).getElementsByTagName("zone");
		final List<double[]> boxes = new ArrayList<>();
		for (int i = 0; i < zones.getLength(); i++)
		{
			final Element zone = (Element) zones.item(i);
			if (!"WaterZone".equals(zone.getAttribute("type")))
			{
				continue;
			}
			final NodeList nodes = zone.getElementsByTagName("node");
			double minX = Double.MAX_VALUE;
			double maxX = -Double.MAX_VALUE;
			double minY = Double.MAX_VALUE;
			double maxY = -Double.MAX_VALUE;
			for (int j = 0; j < nodes.getLength(); j++)
			{
				final Element node = (Element) nodes.item(j);
				final double x = Double.parseDouble(node.getAttribute("X"));
				final double y = Double.parseDouble(node.getAttribute("Y"));
				minX = Math.min(minX, x);
				maxX = Math.max(maxX, x);
				minY = Math.min(minY, y);
				maxY = Math.max(maxY, y);
			}
			if (nodes.getLength() > 0)
			{
				boxes.add(new double[] { minX, maxX, minY, maxY, Double.parseDouble(zone.getAttribute("minZ")), Double.parseDouble(zone.getAttribute("maxZ")) });
			}
		}
		return boxes;
	}

	/** The geodata and water zones, read without the game server: the move check is the engine's own, without doors and fences. */
	private static final class OfflineTerrain implements LivingRoute.Terrain
	{
		private final GeoEngine _geo;
		private final List<double[]> _water;

		OfflineTerrain(GeoEngine geo, List<double[]> water)
		{
			_geo = geo;
			_water = water;
		}

		@Override
		public boolean known(int x, int y)
		{
			return _geo.hasGeo(x, y);
		}

		@Override
		public int height(int x, int y, int z)
		{
			return _geo.getHeight(x, y, z);
		}

		@Override
		public boolean water(int x, int y, int z)
		{
			for (double[] box : _water)
			{
				if ((x >= box[0]) && (x <= box[1]) && (y >= box[2]) && (y <= box[3]) && (z >= box[4]) && (z <= box[5]))
				{
					return true;
				}
			}
			return false;
		}

		@Override
		public boolean canWalk(int fromX, int fromY, int fromZ, int toX, int toY, int toZ)
		{
			final int geoX = GeoEngine.getGeoX(fromX);
			final int geoY = GeoEngine.getGeoY(fromY);
			final int nearestFromZ = _geo.getNearestZ(geoX, geoY, fromZ);
			final int targetGeoX = GeoEngine.getGeoX(toX);
			final int targetGeoY = GeoEngine.getGeoY(toY);
			final int nearestToZ = _geo.getNearestZ(targetGeoX, targetGeoY, toZ);
			final GridLineIterator2D line = new GridLineIterator2D(geoX, geoY, targetGeoX, targetGeoY);
			line.next();
			int previousX = line.x();
			int previousY = line.y();
			int previousZ = nearestFromZ;
			while (line.next())
			{
				final int currentX = line.x();
				final int currentY = line.y();
				final int currentZ = _geo.getNearestZ(currentX, currentY, previousZ);
				if ((currentZ - previousZ) > HEIGHT_INCREASE_LIMIT)
				{
					return false;
				}
				if (_geo.hasGeoPos(previousX, previousY))
				{
					if (GeoEngineConfig.AVOID_OBSTRUCTED_PATH_NODES && !_geo.checkNearestNswe(currentX, currentY, currentZ, Cell.NSWE_ALL))
					{
						return false;
					}
					if (!_geo.checkNearestNsweAntiCornerCut(previousX, previousY, previousZ, GeoUtils.computeNswe(previousX, previousY, currentX, currentY)))
					{
						return false;
					}
				}
				previousX = currentX;
				previousY = currentY;
				previousZ = currentZ;
			}
			return !_geo.hasGeoPos(previousX, previousY) || (previousZ == nearestToZ);
		}
	}
}
