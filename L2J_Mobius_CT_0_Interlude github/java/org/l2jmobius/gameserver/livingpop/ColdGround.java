/*
 * Copyright (c) 2013 L2jMobius
 *
 * Permission is hereby granted, free of charge, to any person obtaining a copy
 * of this software and associated documentation files (the "Software"), to deal
 * in the Software without restriction, including without limitation the rights
 * to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
 * copies of the Software, and to permit persons to whom the Software is
 * furnished to do so, subject to the following conditions:
 *
 * The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software.
 *
 * THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
 * IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
 * FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
 * AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
 * WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM, OUT OF OR
 * IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.
 */
package org.l2jmobius.gameserver.livingpop;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.data.SpawnTable;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.geoengine.pathfinding.PathFinding;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.spawns.Spawn;
import org.l2jmobius.gameserver.model.zone.ZoneForm;
import org.l2jmobius.gameserver.model.zone.form.ZoneNPoly;

/**
 * Cold bot sim 4.0, step 1: what is at each zone, read from what the server is running (the live spawn table, after
 * World Tuner and any other module changed it at startup), lazily on first use. Per zone: the monster types its spots
 * hold and how many of each, their respawn, and the area they spread over, so the averaged model (judging) gets each type's
 * share, the density of monsters, and the aggressive density that pulls joiners in (step 1b row 1). 3.0's rules:
 * <ul>
 * <li>monsters are counted within 3,000 of a spot (a territory by its nearest edge), fixed spawn points and territories
 * within 800 of the spot's height;</li>
 * <li>the area is the summed area of the territory polygons within 1,400 of a spot; only a zone with fixed spawns and no
 * territory in reach uses the convex hull of its spawn points;</li>
 * <li>each spot's rest point (3.0's build_rest_spots rule, from the live spawns): the first point on rings 300 to 3,600 out
 * (24 a ring) outside every territory of the zone's own monsters and at least max(aggro range, 600) + 400 from every
 * aggressive monster's territory or fixed spawn in the world; with none the bot rests where it stands (null);</li>
 * <li>spawns no walkable path reaches from the spot's rest point (or the spot when it has none) are dropped, standing in for
 * the hot bot's per-pick path check; without geodata every spawn is kept.</li>
 * </ul>
 */
public final class ColdGround
{
	/** How far from a spot a zone's monsters are counted (PhantomFightRules' home radius). */
	private static final int SPOT_REACH = 3000;
	/** 3.0: territories within this of a spot make up its area. */
	private static final int AREA_REACH = 1400;
	/** 3.0: fixed spawn points and territories farther than this in height from the spot are another floor. */
	private static final int HEIGHT_BAND = 800;
	/** 3.0's build_rest_spots: the extra distance beyond an aggressive monster's aggro range, the smallest aggro range, the rings and angles. */
	private static final double REST_MARGIN = 400;
	private static final double REST_MIN_AGGRO = 600;
	private static final int REST_RING = 300;
	private static final int REST_RINGS = 12;
	private static final int REST_ANGLES = 24;
	private static final Map<String, Shape> SHAPES = new ConcurrentHashMap<>();
	private static volatile List<Danger> _danger;

	/**
	 * One monster type at a zone.
	 * @param npcId its template
	 * @param count how many spawn
	 * @param respawnMs its mean respawn
	 * @param aggressive whether it attacks on sight
	 * @param aggroRange how far it sees
	 */
	public record Type(int npcId, int count, long respawnMs, boolean aggressive, int aggroRange)
	{
	}

	/**
	 * A zone as its monsters cover it.
	 * @param types the monster types and their counts
	 * @param total how many monsters spawn
	 * @param area the area they spread over, in square units (0 when unknown)
	 * @param rest each spot's rest point, in the zone's spot order (null: it rests where it stands)
	 */
	public record Shape(List<Type> types, int total, double area, List<ZoneCatalog.Point> rest)
	{
		/** @return monsters per square unit (0 when unknown) */
		public double density()
		{
			return (area > 0) ? (total / area) : 0;
		}

		/** @return aggressive monsters per square unit */
		public double aggressiveDensity()
		{
			int aggressive = 0;
			for (Type type : types)
			{
				aggressive += type.aggressive() ? type.count() : 0;
			}
			return (area > 0) ? (aggressive / area) : 0;
		}

		/**
		 * @param zone the zone this is the shape of
		 * @param spot one of the zone's spots
		 * @return its rest point, or null to rest where it stands
		 */
		public ZoneCatalog.Point restOf(ZoneCatalog.Zone zone, ZoneCatalog.Point spot)
		{
			final int i = zone.spots().indexOf(spot);
			return ((i < 0) || (i >= rest.size())) ? null : rest.get(i);
		}
	}

	/** An aggressive monster's reach: its territory or fixed point, grown by its aggro range and the margin, with the box it covers. */
	private record Danger(ZoneForm territory, int x, int y, double reach, double minX, double minY, double maxX, double maxY)
	{
		static Danger of(ZoneForm territory, int x, int y, double reach)
		{
			double minX = x;
			double minY = y;
			double maxX = x;
			double maxY = y;
			if (territory instanceof ZoneNPoly poly)
			{
				minX = Double.MAX_VALUE;
				minY = Double.MAX_VALUE;
				maxX = -Double.MAX_VALUE;
				maxY = -Double.MAX_VALUE;
				for (int i = 0; i < poly.getX().length; i++)
				{
					minX = Math.min(minX, poly.getX()[i]);
					maxX = Math.max(maxX, poly.getX()[i]);
					minY = Math.min(minY, poly.getY()[i]);
					maxY = Math.max(maxY, poly.getY()[i]);
				}
			}
			else if (territory != null)
			{
				return new Danger(territory, x, y, reach, -Double.MAX_VALUE, -Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE);
			}
			return new Danger(territory, x, y, reach, minX - reach, minY - reach, maxX + reach, maxY + reach);
		}

		boolean covers(double x, double y)
		{
			return (x >= minX) && (x <= maxX) && (y >= minY) && (y <= maxY);
		}
	}

	private ColdGround()
	{
	}

	/**
	 * @param zone a zone of the catalog
	 * @return its shape from the live spawns (made once)
	 */
	public static Shape of(ZoneCatalog.Zone zone)
	{
		return SHAPES.computeIfAbsent(zone.name(), name -> build(zone));
	}

	/**
	 * @param zone a zone of the catalog
	 * @return its shape if it was already made, else null (for callers that must not wait for the build)
	 */
	public static Shape peek(ZoneCatalog.Zone zone)
	{
		return SHAPES.get(zone.name());
	}

	/**
	 * The treasure boxes that live near a zone's spots.
	 * @param npcId the chest's npc id
	 * @param count how many spawn there
	 * @param respawnSec the seconds one takes to come back (the average of its spawns)
	 */
	public record Chests(int npcId, int count, long respawnSec)
	{
	}

	private static final Map<String, List<Chests>> CHESTS = new ConcurrentHashMap<>();

	/**
	 * @param zone a zone of the catalog
	 * @return the treasure boxes within reach of its spots, from the live spawns (made once; empty for a zone with none)
	 */
	public static List<Chests> chestsOf(ZoneCatalog.Zone zone)
	{
		// shortcut: no walkability check to each box (the hunting shape checks its monsters), upgrade by reusing reachable() from the spot's rest point.
		final List<Chests> cached = CHESTS.get(zone.name());
		if (cached != null)
		{
			return cached;
		}
		{
			final List<Chests> found = new ArrayList<>();
			for (int id = 18265; id <= 18298; id++)
			{
				long count = 0;
				long respawnMs = 0;
				for (Spawn spawn : SpawnTable.getInstance().getSpawns(id))
				{
					final ZoneForm territory = (spawn.getSpawnTerritory() == null) ? null : spawn.getSpawnTerritory().getTerritory();
					final boolean fixed = (territory == null) && ((spawn.getX() != 0) || (spawn.getY() != 0));
					if ((fixed ? nearPoint(zone, spawn.getX(), spawn.getY(), spawn.getZ()) : ((territory != null) ? nearTerritory(zone, territory, SPOT_REACH) : -1)) >= 0)
					{
						final int amount = Math.max(1, spawn.getAmount());
						count += amount;
						respawnMs += (long) spawn.getRespawnDelay() * amount;
					}
				}
				if (count > 0)
				{
					found.add(new Chests(id, (int) count, respawnMs / count / 1000L));
				}
			}
			final List<Chests> result = List.copyOf(found);
			if (!result.isEmpty())
			{
				CHESTS.put(zone.name(), result); // an empty result is not kept: the spawn table may not be loaded yet
			}
			return result;
		}
	}

	private static Shape build(ZoneCatalog.Zone zone)
	{
		final Set<Integer> ids = new HashSet<>();
		for (ZoneCatalog.Monster monster : zone.monsters())
		{
			ids.add(monster.npcId());
		}
		// The zone's own territories (no rest point inside one) and the rest points.
		final List<ZoneForm> own = new ArrayList<>();
		for (int id : ids)
		{
			for (Spawn spawn : SpawnTable.getInstance().getSpawns(id))
			{
				if (spawn.getSpawnTerritory() != null)
				{
					own.add(spawn.getSpawnTerritory().getTerritory());
				}
			}
		}
		final List<ZoneCatalog.Point> rest = new ArrayList<>();
		for (ZoneCatalog.Point spot : zone.spots())
		{
			rest.add(restPoint(spot, own));
		}
		final Map<Integer, long[]> counts = new HashMap<>(); // id -> [count, respawn sum ms]
		final Map<Integer, Npc> sample = new HashMap<>();
		final List<double[]> points = new ArrayList<>();
		final Set<ZoneForm> areas = Collections.newSetFromMap(new IdentityHashMap<>());
		for (int id : ids)
		{
			for (Spawn spawn : SpawnTable.getInstance().getSpawns(id))
			{
				final ZoneForm territory = (spawn.getSpawnTerritory() == null) ? null : spawn.getSpawnTerritory().getTerritory();
				final boolean fixed = (territory == null) && ((spawn.getX() != 0) || (spawn.getY() != 0));
				final int spotIndex = fixed ? nearPoint(zone, spawn.getX(), spawn.getY(), spawn.getZ()) : ((territory != null) ? nearTerritory(zone, territory, SPOT_REACH) : -1);
				if (spotIndex < 0)
				{
					continue;
				}
				// Reachable on foot from the spot's rest point (or the spot).
				final ZoneCatalog.Point from = (rest.get(spotIndex) != null) ? rest.get(spotIndex) : zone.spots().get(spotIndex);
				final Location to = fixed ? new Location(spawn.getX(), spawn.getY(), spawn.getZ()) : territory.getCenterPoint();
				if (!reachable(from, to))
				{
					continue;
				}
				final int amount = Math.max(1, spawn.getAmount());
				final long[] c = counts.computeIfAbsent(id, k -> new long[2]);
				c[0] += amount;
				c[1] += (long) spawn.getRespawnDelay() * amount;
				if ((spawn.getLastSpawn() != null) && !sample.containsKey(id))
				{
					sample.put(id, spawn.getLastSpawn());
				}
				if (fixed)
				{
					points.add(new double[]
					{
						spawn.getX(),
						spawn.getY()
					});
				}
				else if (nearTerritory(zone, territory, AREA_REACH) >= 0)
				{
					areas.add(territory);
				}
			}
		}
		final List<Type> types = new ArrayList<>();
		int total = 0;
		for (Map.Entry<Integer, long[]> entry : counts.entrySet())
		{
			final int count = (int) entry.getValue()[0];
			final Npc npc = sample.get(entry.getKey());
			final NpcTemplate template = NpcData.getInstance().getTemplate(entry.getKey());
			final boolean aggressive = (npc != null) ? (npc.isAggressive() && (npc.getAggroRange() > 0)) : ((template != null) && template.isAggressive() && (template.getAggroRange() > 0));
			final int aggroRange = (npc != null) ? npc.getAggroRange() : ((template == null) ? 0 : template.getAggroRange());
			types.add(new Type(entry.getKey(), count, (count > 0) ? (entry.getValue()[1] / count) : 0, aggressive, aggroRange));
			total += count;
		}
		double area = 0;
		for (ZoneForm territory : areas)
		{
			area += areaOf(territory);
		}
		if (area <= 0)
		{
			area = hullArea(points);
		}
		return new Shape(Collections.unmodifiableList(types), total, area, Collections.unmodifiableList(rest));
	}

	/** @return the index of the first spot within reach of a fixed point and its height band, -1 for none */
	private static int nearPoint(ZoneCatalog.Zone zone, int x, int y, int z)
	{
		for (int i = 0; i < zone.spots().size(); i++)
		{
			if (near(zone.spots().get(i), x, y, z))
			{
				return i;
			}
		}
		return -1;
	}

	/** @return the index of the first spot within reach of a territory (by its nearest edge) and its height band, -1 for none */
	private static int nearTerritory(ZoneCatalog.Zone zone, ZoneForm territory, int reach)
	{
		for (int i = 0; i < zone.spots().size(); i++)
		{
			if (near(zone.spots().get(i), territory, reach))
			{
				return i;
			}
		}
		return -1;
	}

	private static boolean near(ZoneCatalog.Point spot, int x, int y, int z)
	{
		return (Math.hypot(spot.x() - x, spot.y() - y) <= SPOT_REACH) && (Math.abs(spot.z() - z) <= HEIGHT_BAND);
	}

	private static boolean near(ZoneCatalog.Point spot, ZoneForm territory, int reach)
	{
		return (spot.z() >= (territory.getLowZ() - HEIGHT_BAND)) && (spot.z() <= (territory.getHighZ() + HEIGHT_BAND)) && (distance(territory, spot.x(), spot.y()) <= reach);
	}

	/**
	 * @param spot a hunting spot
	 * @param spawn a spawn of one of its zone's monsters
	 * @return whether the spawn counts for the spot: within {@link #SPOT_REACH} and the height band, as a zone's shape counts its monsters
	 */
	static boolean holds(ZoneCatalog.Point spot, Spawn spawn)
	{
		final ZoneForm territory = (spawn.getSpawnTerritory() == null) ? null : spawn.getSpawnTerritory().getTerritory();
		if (territory != null)
		{
			return near(spot, territory, SPOT_REACH);
		}
		return ((spawn.getX() != 0) || (spawn.getY() != 0)) && near(spot, spawn.getX(), spawn.getY(), spawn.getZ());
	}

	/** Forgets every zone's shape, boxes and the aggressive reach: the spots or the spawns changed (the hunting areas set up at server start). */
	static void forget()
	{
		SHAPES.clear();
		CHESTS.clear();
		_danger = null;
	}

	/** @return whether a walkable path joins the two points (no geodata there: assumed so) */
	private static boolean reachable(ZoneCatalog.Point from, Location to)
	{
		final GeoEngine geo = GeoEngine.getInstance();
		if (!geo.hasGeo(from.x(), from.y()) || !geo.hasGeo(to.getX(), to.getY()))
		{
			return true;
		}
		if (geo.canMoveToTarget(from.x(), from.y(), from.z(), to.getX(), to.getY(), to.getZ(), 0))
		{
			return true;
		}
		return PathFinding.getInstance().findPath(from.x(), from.y(), from.z(), to.getX(), to.getY(), to.getZ(), 0, true) != null;
	}

	/** @return 3.0's rest point for a spot: the first safe point on the rings, at the ground's height, or null for none */
	private static ZoneCatalog.Point restPoint(ZoneCatalog.Point spot, List<ZoneForm> own)
	{
		// Only the dangers whose box reaches the rings matter here.
		final double far = (REST_RINGS * REST_RING) + 1;
		final List<Danger> danger = new ArrayList<>();
		for (Danger d : danger())
		{
			if ((d.maxX() >= (spot.x() - far)) && (d.minX() <= (spot.x() + far)) && (d.maxY() >= (spot.y() - far)) && (d.minY() <= (spot.y() + far)))
			{
				danger.add(d);
			}
		}
		for (int ring = 1; ring <= REST_RINGS; ring++)
		{
			final double r = ring * REST_RING;
			for (int k = 0; k < REST_ANGLES; k++)
			{
				final double a = (2 * Math.PI * k) / REST_ANGLES;
				final int x = (int) Math.round(spot.x() + (r * Math.cos(a)));
				final int y = (int) Math.round(spot.y() + (r * Math.sin(a)));
				if (safe(x, y, danger, own))
				{
					final int z = GeoEngine.getInstance().hasGeo(x, y) ? GeoEngine.getInstance().getHeight(x, y, spot.z()) : spot.z();
					return new ZoneCatalog.Point(x, y, z);
				}
			}
		}
		return null;
	}

	private static boolean safe(int x, int y, List<Danger> danger, List<ZoneForm> own)
	{
		for (Danger d : danger)
		{
			if (!d.covers(x, y))
			{
				continue;
			}
			final double away = (d.territory() != null) ? distance(d.territory(), x, y) : Math.hypot(d.x() - x, d.y() - y);
			if (away < d.reach())
			{
				return false;
			}
		}
		for (ZoneForm territory : own)
		{
			if (distance(territory, x, y) <= 0)
			{
				return false;
			}
		}
		return true;
	}

	/** @return every aggressive monster's reach in the world, from the live spawn table (made once) */
	private static List<Danger> danger()
	{
		List<Danger> danger = _danger;
		if (danger == null)
		{
			danger = new ArrayList<>();
			for (Set<Spawn> spawns : SpawnTable.getInstance().getSpawnTable().values())
			{
				for (Spawn spawn : spawns)
				{
					final NpcTemplate template = NpcData.getInstance().getTemplate(spawn.getId());
					if ((template == null) || !template.isAggressive() || (template.getAggroRange() <= 0) || !template.isType("Monster"))
					{
						continue;
					}
					final double reach = Math.max(template.getAggroRange(), REST_MIN_AGGRO) + REST_MARGIN;
					if (spawn.getSpawnTerritory() != null)
					{
						danger.add(Danger.of(spawn.getSpawnTerritory().getTerritory(), 0, 0, reach));
					}
					else if ((spawn.getX() != 0) || (spawn.getY() != 0))
					{
						danger.add(Danger.of(null, spawn.getX(), spawn.getY(), reach));
					}
				}
			}
			danger = List.copyOf(danger);
			_danger = danger;
		}
		return danger;
	}

	/** @return the planar distance from a point to a territory's edge, 0 inside it */
	static double distance(ZoneForm territory, int x, int y)
	{
		if (territory instanceof ZoneNPoly poly)
		{
			final int[] xs = poly.getX();
			final int[] ys = poly.getY();
			boolean inside = false;
			double best = Double.MAX_VALUE;
			for (int i = 0, j = xs.length - 1; i < xs.length; j = i++)
			{
				if (((ys[i] > y) != (ys[j] > y)) && (x < ((((double) (xs[j] - xs[i]) * (y - ys[i])) / (ys[j] - ys[i])) + xs[i])))
				{
					inside = !inside;
				}
				best = Math.min(best, segment(x, y, xs[j], ys[j], xs[i], ys[i]));
			}
			return inside ? 0 : best;
		}
		return territory.isInsideZone(x, y, territory.getLowZ()) ? 0 : territory.getDistanceToZone(x, y);
	}

	private static double segment(double px, double py, double ax, double ay, double bx, double by)
	{
		final double dx = bx - ax;
		final double dy = by - ay;
		final double t = ((dx == 0) && (dy == 0)) ? 0 : Math.max(0, Math.min(1, (((px - ax) * dx) + ((py - ay) * dy)) / ((dx * dx) + (dy * dy))));
		return Math.hypot(px - (ax + (t * dx)), py - (ay + (t * dy)));
	}

	/** @return a territory's area in square units (a polygon's by the shoelace rule) */
	static double areaOf(ZoneForm territory)
	{
		if (territory instanceof ZoneNPoly poly)
		{
			final int[] xs = poly.getX();
			final int[] ys = poly.getY();
			double sum = 0;
			for (int i = 0, j = xs.length - 1; i < xs.length; j = i++)
			{
				sum += ((double) xs[j] * ys[i]) - ((double) xs[i] * ys[j]);
			}
			return Math.abs(sum) / 2;
		}
		return 0; // shortcut: a cuboid or cylinder territory adds no area (spawn territories are polygons in this datapack)
	}

	/** @return the area of the convex hull of the points (Andrew's monotone chain), 0 for fewer than three */
	static double hullArea(List<double[]> points)
	{
		if (points.size() < 3)
		{
			return 0;
		}
		final List<double[]> sorted = new ArrayList<>(points);
		sorted.sort((a, b) -> (a[0] != b[0]) ? Double.compare(a[0], b[0]) : Double.compare(a[1], b[1]));
		final double[][] hull = new double[sorted.size() * 2][];
		int k = 0;
		for (double[] p : sorted)
		{
			while ((k >= 2) && (cross(hull[k - 2], hull[k - 1], p) <= 0))
			{
				k--;
			}
			hull[k++] = p;
		}
		for (int i = sorted.size() - 2, t = k + 1; i >= 0; i--)
		{
			final double[] p = sorted.get(i);
			while ((k >= t) && (cross(hull[k - 2], hull[k - 1], p) <= 0))
			{
				k--;
			}
			hull[k++] = p;
		}
		double area = 0;
		for (int i = 0; i < (k - 1); i++)
		{
			area += (hull[i][0] * hull[i + 1][1]) - (hull[i + 1][0] * hull[i][1]);
		}
		return Math.abs(area) / 2;
	}

	private static double cross(double[] o, double[] a, double[] b)
	{
		return ((a[0] - o[0]) * (b[1] - o[1])) - ((a[1] - o[1]) * (b[0] - o[0]));
	}
}
