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

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.function.IntBinaryOperator;

import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Teleport;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Zone;
import org.l2jmobius.gameserver.modules.Json;

/**
 * Monster areas a content tool drew on the map ({@code content-forge-state/hunting_areas.json}, written by Content Forge), made into
 * hunting zones the way {@code tools/build_living_zones.py} makes one, and their zone model row the way
 * {@code tools/combat_sim/build_zone_monsters.py} + {@code build_zone_combat.py --update-zones} make one for a zone without sim rows.
 * Pure: the server side ({@link HuntingAreaSetup}) hands in the monsters' stats and where they stand.
 */
public final class ForgeAreas
{
	/** build_living_zones.py: the narrowest level band, the most spots a zone gets, and how close two spots may be (pick_from). */
	static final int MIN_BAND = 3;
	static final int MAX_SPOTS = 8;
	static final int SPOT_GAP = 400;
	/** build_living_zones.py SPOT_RADIUS: how far from its ground a monster spawn still counts as part of it. */
	static final int GROUND_REACH = 6000;
	/** The longest id or name kept, in UTF-8 bytes: the bot table's zone column is VARCHAR(64). */
	static final int MAX_NAME_BYTES = 64;
	/** Grid cells per side when an area's spots are sampled inside its outline (no monster of it stands in the world yet). */
	private static final int GRID = 12;

	/**
	 * One monster line of an area.
	 * @param id the npc id
	 * @param count how many spawn
	 * @param respawn seconds to come back
	 */
	public record Npc(int id, int count, int respawn)
	{
	}

	/**
	 * One area of the file.
	 * @param id its id ({@code forge_area_<x>_<y>}), also the name of the spawn territory the tool wrote for it
	 * @param name its plain name
	 * @param xs the outline's x
	 * @param ys the outline's y
	 * @param zmin the lowest floor
	 * @param zmax the highest floor
	 * @param npcs its monster lines
	 */
	public record Area(String id, String name, int[] xs, int[] ys, int zmin, int zmax, List<Npc> npcs)
	{
		/** @return whether the point is inside the outline (ray casting, as ZoneNPoly) */
		public boolean inside(int x, int y)
		{
			boolean in = false;
			for (int i = 0, j = xs.length - 1; i < xs.length; j = i++)
			{
				if (((ys[i] > y) != (ys[j] > y)) && (x < ((((double) (xs[j] - xs[i]) * (y - ys[i])) / (ys[j] - ys[i])) + xs[i])))
				{
					in = !in;
				}
			}
			return in;
		}

		/** @return the mean of the outline's corners, at the middle of the floor band */
		public Point center()
		{
			long x = 0;
			long y = 0;
			for (int i = 0; i < xs.length; i++)
			{
				x += xs[i];
				y += ys[i];
			}
			return new Point((int) (x / xs.length), (int) (y / xs.length), (zmin + zmax) / 2);
		}
	}

	/**
	 * One monster type's stats, as build_zone_monsters.py reads them (HP, P./M.Atk, P./M.Def and attack speed after the engine's passives,
	 * base-stat bonuses and level mod; crit = critical x DEX bonus; the datapack's accuracy, exp, soulshot share, aggression, race).
	 */
	public record Monster(int level, double hp, double pDef, double mDef, double pAtk, double mAtk, double atkSpeed, double crit, double shotShare, double accuracy, double exp, boolean aggressive, boolean undead)
	{
	}

	private ForgeAreas()
	{
	}

	/**
	 * Reads the file. A bad entry is skipped with one warning, an unknown version or unreadable text skips the file with one.
	 * @param text the file's text (null or blank: no areas)
	 * @param warn gets one line per skipped entry
	 * @return the areas, in file order
	 */
	public static List<Area> parse(String text, Consumer<String> warn)
	{
		final List<Area> out = new ArrayList<>();
		if ((text == null) || text.isBlank())
		{
			return out;
		}
		final Object root;
		try
		{
			root = Json.parse(text);
		}
		catch (Json.JsonException e)
		{
			warn.accept("hunting_areas.json is not readable JSON (" + e.getMessage() + "); no areas added");
			return out;
		}
		if (!(root instanceof Map<?, ?> top) || !Long.valueOf(1).equals(top.get("version")) || !(top.get("areas") instanceof List<?> areas))
		{
			warn.accept("hunting_areas.json has an unknown version or no areas list; no areas added");
			return out;
		}
		final java.util.Set<String> seen = new java.util.HashSet<>();
		for (int i = 0; i < areas.size(); i++)
		{
			try
			{
				final Area area = area(areas.get(i), warn);
				if (!seen.add(area.id()))
				{
					throw new IllegalArgumentException("id " + area.id() + " is listed twice");
				}
				out.add(area);
			}
			catch (RuntimeException e)
			{
				warn.accept("hunting_areas.json entry " + (i + 1) + " skipped: " + e.getMessage());
			}
		}
		return out;
	}

	private static Area area(Object entry, Consumer<String> warn)
	{
		if (!(entry instanceof Map<?, ?> map))
		{
			throw new IllegalArgumentException("not an object");
		}
		final Object id = map.get("id");
		final Object name = map.get("name");
		final String ids = (id instanceof String text) ? clean(text) : null;
		if (ids == null)
		{
			throw new IllegalArgumentException("no usable id (blank, a tab or line break, or over " + MAX_NAME_BYTES + " bytes)");
		}
		if (!(map.get("points") instanceof List<?> points) || (points.size() < 3))
		{
			throw new IllegalArgumentException("an outline needs 3 points or more");
		}
		final int[] xs = new int[points.size()];
		final int[] ys = new int[points.size()];
		for (int i = 0; i < points.size(); i++)
		{
			if (!(points.get(i) instanceof List<?> point) || (point.size() != 2))
			{
				throw new IllegalArgumentException("point " + (i + 1) + " is not [x, y]");
			}
			xs[i] = integer(point.get(0), "point x");
			ys[i] = integer(point.get(1), "point y");
		}
		final int zmin = integer(map.get("zmin"), "zmin");
		final int zmax = integer(map.get("zmax"), "zmax");
		if (zmin > zmax)
		{
			throw new IllegalArgumentException("zmin is above zmax");
		}
		if (!(map.get("npcs") instanceof List<?> npcs) || npcs.isEmpty())
		{
			throw new IllegalArgumentException("no npcs");
		}
		final List<Npc> list = new ArrayList<>();
		for (Object npc : npcs)
		{
			if (!(npc instanceof Map<?, ?> n))
			{
				throw new IllegalArgumentException("an npc is not an object");
			}
			final int npcId = integer(n.get("id"), "npc id");
			final int count = integer(n.get("count"), "npc count");
			final int respawn = integer(n.get("respawn"), "npc respawn");
			if ((npcId <= 0) || (count <= 0) || (respawn < 0))
			{
				throw new IllegalArgumentException("npc " + npcId + " has a bad id, count or respawn");
			}
			list.add(new Npc(npcId, count, respawn));
		}
		final String plain = (name instanceof String text) ? clean(text) : null;
		if ((plain == null) && (name instanceof String text) && !text.isBlank())
		{
			warn.accept("hunting area " + ids + ": its name is not usable (a tab or line break, or over " + MAX_NAME_BYTES + " bytes), so it is named by its id");
		}
		return new Area(ids, (plain == null) ? ids : plain, xs, ys, zmin, zmax, List.copyOf(list));
	}

	/**
	 * @param text an id or name from the file
	 * @return it without control characters and trimmed, or null when blank, holding a tab or line break (it would split a zone model row),
	 *         or longer than {@link #MAX_NAME_BYTES} UTF-8 bytes (the bot table's zone column)
	 */
	static String clean(String text)
	{
		if ((text.indexOf('\t') >= 0) || (text.indexOf('\n') >= 0) || (text.indexOf('\r') >= 0))
		{
			return null;
		}
		final String kept = text.codePoints().filter(c -> !Character.isISOControl(c)).collect(StringBuilder::new, StringBuilder::appendCodePoint, StringBuilder::append).toString().trim();
		return (kept.isEmpty() || (kept.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > MAX_NAME_BYTES)) ? null : kept;
	}

	private static int integer(Object value, String what)
	{
		if ((value instanceof Long l) && (l >= Integer.MIN_VALUE) && (l <= Integer.MAX_VALUE))
		{
			return l.intValue();
		}
		throw new IllegalArgumentException(what + " is not a whole number");
	}

	/**
	 * The area as a hunting zone: its Monster lines (others are left out, as the tool keeps only monsters), the band of their levels
	 * (build_living_zones.py QUEST_AREAS: lowest to highest, MIN_BAND wide at least), up to MAX_SPOTS spread-out spots where its monsters
	 * stand (pick_from), else points sampled inside the outline at its floor band, and the way in of an area with no entry of its own: every
	 * town's route to the gatekeeper destination on its land nearest its middle.
	 * @param area the area
	 * @param monsters the stats of the npc ids that are Monsters (others absent)
	 * @param standing where its monsters stand in the world (empty when none is up)
	 * @param height the ground's height at (x, y), searched from the top of the band
	 * @param name the zone's name (the area's, or its id when another zone has that name)
	 * @param catalog the catalog it joins (destinations and land)
	 * @param warn gets one line when the area cannot be a zone
	 * @return the zone, or null
	 */
	public static Zone zone(Area area, Map<Integer, Monster> monsters, List<Point> standing, IntBinaryOperator height, String name, ZoneCatalog catalog, Consumer<String> warn)
	{
		final Map<Integer, Integer> counts = new TreeMap<>(); // the tool writes monster lines by npc id
		for (Npc npc : area.npcs())
		{
			if (monsters.containsKey(npc.id()))
			{
				counts.merge(npc.id(), npc.count(), Integer::sum);
			}
		}
		if (counts.isEmpty())
		{
			warn.accept("hunting area " + area.id() + " skipped: none of its npcs is a monster the server knows");
			return null;
		}
		int lo = Integer.MAX_VALUE;
		int hi = Integer.MIN_VALUE;
		double levels = 0;
		int total = 0;
		final List<ZoneCatalog.Monster> list = new ArrayList<>();
		for (Map.Entry<Integer, Integer> entry : counts.entrySet())
		{
			final int level = monsters.get(entry.getKey()).level();
			lo = Math.min(lo, level);
			hi = Math.max(hi, level);
			levels += (double) level * entry.getValue();
			total += entry.getValue();
			list.add(new ZoneCatalog.Monster(entry.getKey(), entry.getValue()));
		}
		while (((hi - lo) + 1) < MIN_BAND)
		{
			if (((hi - lo) % 2) != 0)
			{
				lo--;
			}
			else
			{
				hi++;
			}
		}
		final Point middle = area.center();
		final List<Teleport> teleports = wayIn(middle, catalog);
		if (teleports.isEmpty())
		{
			warn.accept("hunting area " + area.id() + " skipped: no gatekeeper destination on its land to enter from");
			return null;
		}
		List<Point> pool = standing;
		if (pool.isEmpty())
		{
			pool = new ArrayList<>();
			final int minX = java.util.Arrays.stream(area.xs()).min().getAsInt();
			final int maxX = java.util.Arrays.stream(area.xs()).max().getAsInt();
			final int minY = java.util.Arrays.stream(area.ys()).min().getAsInt();
			final int maxY = java.util.Arrays.stream(area.ys()).max().getAsInt();
			for (int i = 0; i <= GRID; i++)
			{
				for (int j = 0; j <= GRID; j++)
				{
					final int x = minX + (int) (((long) (maxX - minX) * i) / GRID);
					final int y = minY + (int) (((long) (maxY - minY) * j) / GRID);
					final int z = area.inside(x, y) ? height.applyAsInt(x, y) : Integer.MIN_VALUE;
					if ((z >= area.zmin()) && (z <= area.zmax()))
					{
						pool.add(new Point(x, y, z));
					}
				}
			}
		}
		final List<Point> spots = spread(pool, middle);
		if (spots.isEmpty())
		{
			warn.accept("hunting area " + area.id() + " skipped: no ground inside its outline within its floor band");
			return null;
		}
		final double mobLevel = round(levels / Math.max(1, total), 1); // zones.xml writes it with one decimal
		return new Zone(name, lo, hi, null, teleports, List.copyOf(spots), List.copyOf(list), mobLevel, name, "", 0, 0, null, null);
	}

	/**
	 * build_living_zones.py for an area with no entry: the gatekeeper destination on the same land nearest the middle, entered by every
	 * town route there (sorted by fee). The destinations are what the catalog lists: zones' teleport landings and towns.
	 */
	static List<Teleport> wayIn(Point middle, ZoneCatalog catalog)
	{
		final Map<Point, Map<String, Teleport>> entries = new LinkedHashMap<>();
		for (Zone zone : catalog.zones())
		{
			if (zone.isSevenSigns())
			{
				continue; // a Catacomb or Necropolis lets in only whom the Seven Signs allows
			}
			for (Teleport teleport : zone.teleports())
			{
				if (teleport.ancient() <= 0)
				{
					entries.computeIfAbsent(teleport.arrival(), k -> new LinkedHashMap<>()).merge(teleport.town(), teleport, (a, b) -> (a.fee() <= b.fee()) ? a : b);
				}
			}
		}
		for (ZoneCatalog.Town town : catalog.towns())
		{
			for (Map.Entry<String, Long> route : town.routes().entrySet())
			{
				final ZoneCatalog.Town to = catalog.town(route.getKey());
				if ((to != null) && (to.arrival() != null))
				{
					entries.computeIfAbsent(to.arrival(), k -> new LinkedHashMap<>()).merge(town.name(), new Teleport(town.name(), to.arrival(), route.getValue()), (a, b) -> (a.fee() <= b.fee()) ? a : b);
				}
			}
		}
		Point best = null;
		for (Point arrival : entries.keySet())
		{
			if (catalog.sameLand(arrival, middle) && ((best == null) || (arrival.distance(middle) < best.distance(middle))))
			{
				best = arrival;
			}
		}
		if (best == null)
		{
			return List.of();
		}
		final List<Teleport> found = new ArrayList<>(entries.get(best).values());
		found.sort(Comparator.comparingLong(Teleport::fee));
		return List.copyOf(found);
	}

	/** One spawn of a zone's monsters, as reconciliation sees it. */
	public interface Site
	{
		/** @return whether it counts for the spot (within reach and the height band) */
		boolean holds(Point spot);

		/** @return where its monsters stand */
		List<Point> places();
	}

	/**
	 * @param zones the catalog's zones, spots moved, zones left with no spot out
	 * @param moved by zone name, each spot that moved, to where (null: dropped)
	 * @param movedSpots spots moved
	 * @param droppedSpots spots dropped
	 * @param touched the zones that had a spot none of its monsters holds any more
	 */
	public record Reconciled(List<Zone> zones, Map<String, Map<Point, Point>> moved, int movedSpots, int droppedSpots, List<String> touched)
	{
	}

	/**
	 * Every zone's spots against where its monsters spawn now: a spot none of them holds follows them to the nearest place of theirs on its ground
	 * (within {@link #GROUND_REACH} of a spot of the ground, on its land, {@link #SPOT_GAP} from the zone's other spots), or is dropped; the others
	 * are left as they are. A zone left with no spot is out (one log line). A zone listing no monsters (an older catalog) is left as it is.
	 * @param catalog the catalog
	 * @param sites the spawns of a zone's monsters
	 * @param log gets one line per zone left out
	 * @return the result
	 */
	public static Reconciled reconcile(ZoneCatalog catalog, java.util.function.Function<Zone, List<Site>> sites, Consumer<String> log)
	{
		final List<Zone> out = new ArrayList<>();
		final Map<String, Map<Point, Point>> moved = new java.util.HashMap<>();
		final List<String> touched = new ArrayList<>();
		int movedSpots = 0;
		int droppedSpots = 0;
		for (Zone zone : catalog.zones())
		{
			final List<Site> spawns = zone.monsters().isEmpty() ? List.of() : sites.apply(zone);
			final List<Point> spots = new ArrayList<>(zone.spots());
			final boolean[] held = new boolean[spots.size()];
			boolean all = true;
			for (int i = 0; i < spots.size(); i++)
			{
				final Point spot = spots.get(i);
				held[i] = zone.monsters().isEmpty() || spawns.stream().anyMatch(site -> site.holds(spot));
				all &= held[i];
			}
			if (all)
			{
				out.add(zone);
				continue;
			}
			touched.add(zone.name());
			final List<Point> ground = new ArrayList<>();
			catalog.groundOf(zone.ground()).forEach(part -> ground.addAll(part.spots()));
			final List<Point> places = new ArrayList<>();
			for (Site site : spawns)
			{
				for (Point place : site.places())
				{
					if (ground.stream().anyMatch(g -> g.distance(place) <= GROUND_REACH))
					{
						places.add(place);
					}
				}
			}
			final List<Point> kept = new ArrayList<>();
			for (int i = 0; i < spots.size(); i++)
			{
				if (held[i])
				{
					kept.add(spots.get(i));
				}
			}
			final Map<Point, Point> mine = moved.computeIfAbsent(zone.name(), k -> new java.util.HashMap<>());
			for (int i = 0; i < spots.size(); i++)
			{
				if (held[i])
				{
					continue;
				}
				final Point spot = spots.get(i);
				final Point to = places.stream().filter(p -> catalog.sameLand(spot, p) && kept.stream().allMatch(k -> k.distance(p) >= SPOT_GAP)).min(Comparator.comparingDouble(p -> p.distance(spot))).orElse(null);
				mine.put(spot, to);
				spots.set(i, to);
				if (to == null)
				{
					droppedSpots++;
				}
				else
				{
					kept.add(to);
					movedSpots++;
				}
			}
			spots.removeIf(java.util.Objects::isNull);
			if (spots.isEmpty())
			{
				log.accept("zone " + zone.name() + " is not hunted this run: none of its monsters spawns on its ground any more");
				continue;
			}
			out.add(new Zone(zone.name(), zone.minLevel(), zone.maxLevel(), zone.starterRace(), zone.teleports(), List.copyOf(spots), zone.monsters(), zone.mobLevel(), zone.ground(), zone.description(), zone.questMin(), zone.questLast(), zone.signs(), zone.entrance(), zone.walkFrom()));
		}
		return new Reconciled(out, moved, movedSpots, droppedSpots, touched);
	}

	/** build_living_zones.py pick_from: up to MAX_SPOTS of the points, spread out (farthest-point sampling), the one nearest center first. */
	static List<Point> spread(List<Point> points, Point center)
	{
		final List<Point> pool = new ArrayList<>(points);
		pool.sort(Comparator.comparingDouble(p -> p.distance(center)));
		final List<Point> chosen = new ArrayList<>();
		if (pool.isEmpty())
		{
			return chosen;
		}
		chosen.add(pool.get(0));
		while (chosen.size() < MAX_SPOTS)
		{
			Point best = null;
			double bestGap = -1;
			for (Point p : pool)
			{
				double gap = Double.MAX_VALUE;
				for (Point c : chosen)
				{
					gap = Math.min(gap, p.distance(c));
				}
				if (gap > bestGap)
				{
					bestGap = gap;
					best = p;
				}
			}
			if (bestGap < SPOT_GAP)
			{
				break;
			}
			chosen.add(best);
		}
		return chosen;
	}

	/**
	 * The zone model's ZONE row (and ZUNDEAD row when some of its monsters are undead) for a zone, as build_zone_monsters.py averages its
	 * monsters (weighted by how many spawn) into zone_monsters.csv and build_zone_combat.py --update-zones writes the row from it.
	 * @param zone the zone (name, band, monsters and counts, spots)
	 * @param stats each monster's stats
	 * @param respawns each monster's spawn entries in the world as {count, respawn seconds}, only those with a respawn
	 * @return the rows, empty when none of its monsters has stats
	 */
	public static List<String> combatRows(Zone zone, Map<Integer, Monster> stats, Map<Integer, List<long[]>> respawns)
	{
		final List<Monster> known = new ArrayList<>();
		final List<Integer> weights = new ArrayList<>();
		int tw = 0;
		for (ZoneCatalog.Monster monster : zone.monsters())
		{
			final Monster m = stats.get(monster.npcId());
			if (m != null)
			{
				known.add(m);
				weights.add(monster.count());
				tw += monster.count();
			}
		}
		if (known.isEmpty())
		{
			return List.of();
		}
		double perSecond = 0;
		for (ZoneCatalog.Monster monster : zone.monsters())
		{
			final List<long[]> entries = respawns.get(monster.npcId());
			if ((entries != null) && !entries.isEmpty())
			{
				double w = 0;
				double delay = 0;
				for (long[] e : entries)
				{
					w += e[0];
					delay += e[0] * (double) e[1];
				}
				perSecond += monster.count() / (delay / w);
			}
		}
		double level = 0, hp = 0, pDef = 0, mDef = 0, pAtk = 0, mAtk = 0, speed = 0, crit = 0, shots = 0, accuracy = 0, exp = 0;
		int aggressive = 0;
		int undead = 0;
		for (int i = 0; i < known.size(); i++)
		{
			final Monster m = known.get(i);
			final int c = weights.get(i);
			level += m.level() * c;
			hp += m.hp() * c;
			pDef += m.pDef() * c;
			mDef += m.mDef() * c;
			pAtk += m.pAtk() * c;
			mAtk += m.mAtk() * c;
			speed += m.atkSpeed() * c;
			crit += m.crit() * c;
			shots += m.shotShare() * c;
			accuracy += m.accuracy() * c;
			exp += m.exp() * c;
			aggressive += m.aggressive() ? c : 0;
			undead += m.undead() ? c : 0;
		}
		final List<String> rows = new ArrayList<>();
		rows.add(String.join("\t", "ZONE", zone.name(), String.valueOf(zone.minLevel()), String.valueOf(zone.maxLevel()), num(level / tw, 1), num(hp / tw, 0), num(pDef / tw, 1), num(mDef / tw, 1), num(pAtk / tw, 1), num(mAtk / tw, 1), num(perSecond * 60, 1), String.valueOf(zone.spots().size()), num((100.0 * aggressive) / tw, 0), num(exp / tw, 0), num(accuracy / tw, 1), num(speed / tw, 0), num(crit / tw, 2), num(shots / tw, 3)));
		final double undeadPct = round((100.0 * undead) / tw, 0);
		if (undeadPct > 0)
		{
			rows.add("ZUNDEAD\t" + zone.name() + "\t" + BigDecimal.valueOf(undeadPct / 100.0).setScale(3, RoundingMode.HALF_EVEN).toPlainString());
		}
		return rows;
	}

	/** Python's round(value, digits): half to even on the exact binary value. */
	static double round(double value, int digits)
	{
		return new BigDecimal(value).setScale(digits, RoundingMode.HALF_EVEN).doubleValue();
	}

	/** The value as zone_monsters.csv holds it: Python's str(round(value)) for 0 digits (an int), str(round(value, digits)) otherwise. */
	static String num(double value, int digits)
	{
		return (digits == 0) ? String.valueOf((long) round(value, 0)) : String.valueOf(round(value, digits));
	}
}
