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

import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.concurrent.ConcurrentHashMap;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

/**
 * The travel catalog the Living Population moves through: towns (Scroll of Escape arrival point, gatekeeper, grocer) and
 * named hunting zones (level range, gatekeeper routes with their fees, and real monster spawn points to hunt at). It is
 * read from the module's generated {@code data/zones.xml} (see {@code tools/build_living_zones.py}), so every coordinate
 * and fee comes from the server's own data. Pure and immutable once loaded.
 */
public final class ZoneCatalog
{
	/** A point on the map. */
	public record Point(int x, int y, int z)
	{
		/**
		 * @param other another point
		 * @return the planar (x/y) distance to it
		 */
		public double distance(Point other)
		{
			return Math.hypot((double) x - other.x, (double) y - other.y);
		}
	}

	/**
	 * A town bots can travel to.
	 * @param name the town name
	 * @param arrival where a Scroll of Escape lands
	 * @param gatekeeper the gatekeeper's position, or null
	 * @param grocer the grocer's position (sells potions, soulshots and scrolls), or null when the town has none
	 * @param routes gatekeeper fees to other towns, by town name
	 * @param masters the class masters here (who change classes and teach skills), by their class-change script name
	 * @param trainers the NPCs here that teach skills (the guild masters, {@code SkillLearn.xml}), by each class they teach
	 * @param shops the town's other shops (traders, warehouse keepers, blacksmiths, more grocers), which a bot looks in on
	 * @param newbieGuide the Newbie Guide's position (support magic for levels 8-25), or null when the town has none
	 *            some visits besides the grocer
	 * @param priest the Dusk priestess' position (she takes seal stones), or null when the town has none
	 * @param dawnPriest the Priest of Dawn's position, or null when the town has none
	 * @param smith the Blacksmith who augments items, or null when the town has none
	 */
	public record Town(String name, Point arrival, Point gatekeeper, Point grocer, Map<String, Long> routes, Map<String, Point> masters, Map<Integer, Point> trainers, List<Point> shops, Point newbieGuide, Point priest, Point dawnPriest, Point smith)
	{
		public Town(String name, Point arrival, Point gatekeeper, Point grocer, Map<String, Long> routes, Map<String, Point> masters)
		{
			this(name, arrival, gatekeeper, grocer, routes, masters, Map.of(), List.of(), null);
		}

		public Town(String name, Point arrival, Point gatekeeper, Point grocer, Map<String, Long> routes, Map<String, Point> masters, Map<Integer, Point> trainers)
		{
			this(name, arrival, gatekeeper, grocer, routes, masters, trainers, List.of(), null);
		}

		public Town(String name, Point arrival, Point gatekeeper, Point grocer, Map<String, Long> routes, Map<String, Point> masters, Map<Integer, Point> trainers, List<Point> shops)
		{
			this(name, arrival, gatekeeper, grocer, routes, masters, trainers, shops, null);
		}

		public Town(String name, Point arrival, Point gatekeeper, Point grocer, Map<String, Long> routes, Map<String, Point> masters, Map<Integer, Point> trainers, List<Point> shops, Point newbieGuide)
		{
			this(name, arrival, gatekeeper, grocer, routes, masters, trainers, shops, newbieGuide, null);
		}

		public Town(String name, Point arrival, Point gatekeeper, Point grocer, Map<String, Long> routes, Map<String, Point> masters, Map<Integer, Point> trainers, List<Point> shops, Point newbieGuide, Point priest)
		{
			this(name, arrival, gatekeeper, grocer, routes, masters, trainers, shops, newbieGuide, priest, null);
		}

		public Town(String name, Point arrival, Point gatekeeper, Point grocer, Map<String, Long> routes, Map<String, Point> masters, Map<Integer, Point> trainers, List<Point> shops, Point newbieGuide, Point priest, Point dawnPriest)
		{
			this(name, arrival, gatekeeper, grocer, routes, masters, trainers, shops, newbieGuide, priest, dawnPriest, null);
		}

		/**
		 * @param cabal {@link SevenSignsRules#CABAL_DAWN} or {@link SevenSignsRules#CABAL_DUSK}
		 * @return where a member of that side takes its seal stones in this town (the Priest of Dawn or the Dusk priestess), null when none stands here
		 */
		public Point priestFor(int cabal)
		{
			return (cabal == SevenSignsRules.CABAL_DAWN) ? dawnPriest : priest;
		}

		/**
		 * @param classId a class
		 * @return where a trainer that teaches this class its skills stands here (a third class learns from its second
		 *         class's trainers, as in the game), or null when this town has none
		 */
		public Point trainer(int classId)
		{
			final Point point = trainers.get(classId);
			return ((point == null) && (ClassPath.tier(classId) == 3)) ? trainers.get(ClassPath.parent(classId)) : point;
		}

		/**
		 * @param script a class-change script name ({@link ClassPath#master})
		 * @return where that master stands here, or null when this town has none
		 */
		public Point master(String script)
		{
			return (script == null) ? null : masters.get(script);
		}

		/**
		 * @param town another town's name
		 * @return the gatekeeper fee to it, or -1 when this town's gatekeeper does not go there
		 */
		public long feeTo(String town)
		{
			final Long fee = routes.get(town);
			return (fee == null) ? -1L : fee.longValue();
		}

		/** @return whether bots can shop here */
		public boolean hasGrocer()
		{
			return grocer != null;
		}
	}

	/**
	 * A gatekeeper route into a zone.
	 * @param town the town whose gatekeeper offers it
	 * @param arrival where the teleport lands
	 * @param fee the adena fee
	 * @param ancient the Ancient Adena it costs as well (the Dusk priestess' hunting-grounds hop), 0 for none
	 * @param ancientLow the Ancient Adena it costs a Gnosis member of the winning side (hg_ and low_ lists), 0 for none
	 */
	public record Teleport(String town, Point arrival, long fee, long ancient, long ancientLow)
	{
		public Teleport(String town, Point arrival, long fee)
		{
			this(town, arrival, fee, 0L, 0L);
		}
	}

	/**
	 * Where a Catacomb or Necropolis is entered: the Dungeon Gatekeeper's spawn on the surface; its teleport is free (DungeonGatekeeper.java doTeleport).
	 * @param gate where the gatekeeper stands
	 * @param landing where its teleport lands, inside the dungeon
	 */
	public record Entrance(Point gate, Point landing)
	{
	}

	/**
	 * A monster that lives in a zone, with how many of it spawn there (its share of a bot's kills).
	 * @param npcId the monster's npc id
	 * @param count how many spawn in the zone
	 */
	public record Monster(int npcId, int count)
	{
	}

	/**
	 * An island: land that water separates from the mainland, so nobody walks on or off it (FPC-277). A box around it,
	 * from the catalog. Everything outside every island is the mainland.
	 * @param name the island's name
	 * @param minX west edge
	 * @param maxX east edge
	 * @param minY north edge
	 * @param maxY south edge
	 * @param minZ lowest height (a dungeon lies under the surface in the same x and y, so its island is a band in z too)
	 * @param maxZ highest height
	 */
	public record Island(String name, int minX, int maxX, int minY, int maxY, int minZ, int maxZ)
	{
		public Island(String name, int minX, int maxX, int minY, int maxY)
		{
			this(name, minX, maxX, minY, maxY, Integer.MIN_VALUE, Integer.MAX_VALUE);
		}

		/**
		 * @param point a point
		 * @return whether it is on this island
		 */
		public boolean contains(Point point)
		{
			return (point.x() >= minX) && (point.x() <= maxX) && (point.y() >= minY) && (point.y() <= maxY) && (point.z() >= minZ) && (point.z() <= maxZ);
		}
	}

	/**
	 * A dungeon that lies under the ground or the sea in the same x and y as the surface above it (FPC-488): the Elven Ruins
	 * under the sea south of Talking Island, the Elven Fortress dungeon under the land by the Elven Village. Every rock or
	 * wall point of such a dungeon has only the surface above it in the geodata, so a character or a monster that clips into
	 * a wall snaps up to that surface. A box in x and y and the band in z that holds its floors.
	 * @param name the dungeon's name
	 * @param minX west edge
	 * @param maxX east edge
	 * @param minY north edge
	 * @param maxY south edge
	 * @param minZ lowest floor
	 * @param maxZ highest floor (the surface above is well over it)
	 */
	public record Underground(String name, int minX, int maxX, int minY, int maxY, int minZ, int maxZ)
	{
		/**
		 * @param x a point's x
		 * @param y a point's y
		 * @return whether the point lies over or in this dungeon's box
		 */
		public boolean covers(int x, int y)
		{
			return (x >= minX) && (x <= maxX) && (y >= minY) && (y <= maxY);
		}

		/**
		 * @param z a height
		 * @return whether it is a height of the dungeon's floors
		 */
		public boolean inBand(int z)
		{
			return (z >= minZ) && (z <= maxZ);
		}

		/**
		 * @param point a point
		 * @return whether it is inside the dungeon (its box and its floors' band)
		 */
		public boolean holds(Point point)
		{
			return covers(point.x(), point.y()) && inBand(point.z());
		}
	}

	/**
	 * A named hunting zone.
	 * @param name the zone name
	 * @param minLevel the lowest level it suits
	 * @param maxLevel the highest level it suits
	 * @param starterRace the race whose newbie grounds this is, or null for a normal zone
	 * @param teleports the gatekeeper routes into it (empty for newbie grounds, which are reached on foot)
	 * @param spots real monster spawn points to hunt at (never empty)
	 * @param monsters the monsters living there, whose real drop lists pay a cold bot (empty in an older catalog)
	 * @param mobLevel the average level of those monsters, weighted by how many spawn (0 when unknown)
	 * @param ground the hunting ground this zone is a part of ("Cruma Tower" for "Cruma Tower: Ricenseo"); its own name when the ground is not split
	 *            (see {@code tools/build_living_zones.py}). Every part is a zone in its own right (level band, monsters, spots, crowding); the ground only
	 *            groups them where something must treat the place as one ({@link ZoneCatalog#groundOf})
	 * @param description a few words the owner wrote about this part ("past the first rock pillars"), empty when none
	 * @param signs {@link SevenSignsRules#CATACOMB} or {@link SevenSignsRules#NECROPOLIS} for a Seven Signs dungeon, whose gatekeeper lets in only
	 *            those the Seven Signs allows (a catalog's {@code signs} attribute), null for any other zone
	 * @param entrance a dungeon's gatekeeper, which a bot walks to from the nearest town (null: the zone's teleports are its only way in)
	 * @param walkFrom the town a bot walks in from instead of the zone's teleports (the catalog's {@code walkFrom} attribute, FPC-768): set where
	 *            the walk from the nearest landing crosses ground far above the zone's level (Execution Ground from the Tanor Canyon landing) or
	 *            goes the long way round (Gorgon's Flower Garden from Hardin's Academy); null for any other zone
	 */
	public record Zone(String name, int minLevel, int maxLevel, String starterRace, List<Teleport> teleports, List<Point> spots, List<Monster> monsters, double mobLevel, String ground, String description, int questMin, int questLast, String signs, Entrance entrance, String walkFrom)
	{
		/**
		 * How far above its monsters' average level a bot hunts a zone before it has outgrown it (FPC-301). Past 5 levels
		 * above a monster its item drops start to fade (Rates.ini DropItemMinLevelDifference), which is also where
		 * leveling guides say to move on.
		 */
		public static final int OUTGROWN_GAP = 5;

		public Zone
		{
			ground = ((ground == null) || ground.isEmpty()) ? name : ground;
			description = (description == null) ? "" : description;
			walkFrom = ((walkFrom == null) || walkFrom.isEmpty()) ? null : walkFrom;
		}

		public Zone(String name, int minLevel, int maxLevel, String starterRace, List<Teleport> teleports, List<Point> spots, List<Monster> monsters, double mobLevel, String ground, String description, int questMin, int questLast, String signs, Entrance entrance)
		{
			this(name, minLevel, maxLevel, starterRace, teleports, spots, monsters, mobLevel, ground, description, questMin, questLast, signs, entrance, null);
		}

		public Zone(String name, int minLevel, int maxLevel, String starterRace, List<Teleport> teleports, List<Point> spots, List<Monster> monsters, double mobLevel, String ground, String description, int questMin, int questLast)
		{
			this(name, minLevel, maxLevel, starterRace, teleports, spots, monsters, mobLevel, ground, description, questMin, questLast, null, null);
		}

		public Zone(String name, int minLevel, int maxLevel, String starterRace, List<Teleport> teleports, List<Point> spots, List<Monster> monsters, double mobLevel, String ground, String description)
		{
			this(name, minLevel, maxLevel, starterRace, teleports, spots, monsters, mobLevel, ground, description, 0, 0);
		}

		/**
		 * @return the lowest level a bot hunts here for a quest: its band's, or lower when the quest monsters it holds serve lower levels (0 in zones.xml means none; see tools/build_living_zones.py serve_quests)
		 */
		public int questFirst()
		{
			return (questMin > 0) ? Math.min(minLevel, questMin) : minLevel;
		}

		/** @return the highest level a bot hunts here for a quest: {@link #lastLevel()}, or higher when the quest monsters it holds serve higher levels */
		public int questLastLevel()
		{
			return Math.max(lastLevel(), questLast);
		}

		public Zone(String name, int minLevel, int maxLevel, String starterRace, List<Teleport> teleports, List<Point> spots, List<Monster> monsters, double mobLevel, String ground)
		{
			this(name, minLevel, maxLevel, starterRace, teleports, spots, monsters, mobLevel, ground, "");
		}

		/** @return the level range and, when the part has one, its description, as the decision log words it: " (levels 40 to 42, past the first rock pillars)" */
		public String levelsText()
		{
			return " (levels " + minLevel + " to " + maxLevel + (description.isEmpty() ? "" : (", " + description)) + ")";
		}

		public Zone(String name, int minLevel, int maxLevel, String starterRace, List<Teleport> teleports, List<Point> spots, List<Monster> monsters, double mobLevel)
		{
			this(name, minLevel, maxLevel, starterRace, teleports, spots, monsters, mobLevel, name, "");
		}

		public Zone(String name, int minLevel, int maxLevel, String starterRace, List<Teleport> teleports, List<Point> spots, List<Monster> monsters)
		{
			this(name, minLevel, maxLevel, starterRace, teleports, spots, monsters, 0.0, name, "");
		}

		/** @return whether this is a Catacomb or a Necropolis */
		public boolean isSevenSigns()
		{
			return signs != null;
		}

		/**
		 * @return the highest level a bot keeps hunting here: no more than {@link #OUTGROWN_GAP} above the average
		 *         monster, and the top plus {@link ZoneChooser#OUTLEVEL_SLACK} when the monster level is unknown. Newbie
		 *         grounds follow the same monster rule but never past the top of their range (FPC-485: a level 10 Dwarf no
		 *         longer farms level 1 to 5 monsters around the village)
		 */
		public int lastLevel()
		{
			if (isStarter())
			{
				return (mobLevel > 0) ? Math.min(maxLevel, (int) Math.floor(mobLevel + OUTGROWN_GAP)) : maxLevel;
			}
			return (mobLevel > 0) ? (int) Math.floor(mobLevel + OUTGROWN_GAP) : (maxLevel + ZoneChooser.OUTLEVEL_SLACK);
		}

		/**
		 * @param level a bot level
		 * @return whether a bot of this level would pick this zone: inside its range and not yet outgrown
		 */
		public boolean suits(int level)
		{
			return fits(level) && (level <= lastLevel());
		}

		/**
		 * @param level a bot level
		 * @return whether the level is inside this zone's range
		 */
		public boolean fits(int level)
		{
			return (level >= minLevel) && (level <= maxLevel);
		}

		/** @return whether this is a race's newbie grounds */
		public boolean isStarter()
		{
			return starterRace != null;
		}

		/**
		 * @param town a town name
		 * @return the route from that town's gatekeeper, or null when it offers none
		 */
		public Teleport teleportFrom(String town)
		{
			for (Teleport teleport : teleports)
			{
				if (teleport.town().equals(town))
				{
					return teleport;
				}
			}
			return null;
		}

		/** @return the zone's center (the first spot) */
		public Point center()
		{
			return spots.get(0);
		}
	}

	private final List<Town> _towns;
	private final List<Zone> _zones;
	private final List<Island> _islands;
	private final List<Underground> _undergrounds;
	private final int _freeTeleportLevel;
	private final Map<String, Zone> _byName = new java.util.HashMap<>(); // built once: zone(name) and groundOf(ground) are called per bot per tick
	private final Map<String, List<Zone>> _byGround = new java.util.HashMap<>();
	private final Map<String, java.util.Set<Integer>> _monsterIds = new java.util.HashMap<>();
	private final Map<String, Map<String, Long>> feeCache = new ConcurrentHashMap<>();

	public ZoneCatalog(List<Town> towns, List<Zone> zones)
	{
		this(towns, zones, List.of());
	}

	public ZoneCatalog(List<Town> towns, List<Zone> zones, List<Island> islands)
	{
		this(towns, zones, islands, List.of(), 0);
	}

	public ZoneCatalog(List<Town> towns, List<Zone> zones, List<Island> islands, List<Underground> undergrounds)
	{
		this(towns, zones, islands, undergrounds, 0);
	}

	private ZoneCatalog(List<Town> towns, List<Zone> zones, List<Island> islands, List<Underground> undergrounds, int freeTeleportLevel)
	{
		_towns = Collections.unmodifiableList(new ArrayList<>(towns));
		_zones = Collections.unmodifiableList(new ArrayList<>(zones));
		_islands = Collections.unmodifiableList(new ArrayList<>(islands));
		_undergrounds = Collections.unmodifiableList(new ArrayList<>(undergrounds));
		_freeTeleportLevel = Math.max(0, freeTeleportLevel);
		final Map<String, List<Zone>> grounds = new java.util.HashMap<>();
		for (Zone zone : _zones)
		{
			_byName.putIfAbsent(zone.name(), zone);
			_monsterIds.putIfAbsent(zone.name(), zone.monsters().stream().map(Monster::npcId).collect(java.util.stream.Collectors.toUnmodifiableSet()));
			grounds.computeIfAbsent(zone.ground(), k -> new ArrayList<>()).add(zone);
		}
		grounds.forEach((ground, parts) -> _byGround.put(ground, List.copyOf(parts)));
	}

	/**
	 * @param level the highest level the gatekeepers teleport for free, as for players (MaxFreeTeleportLevel in
	 *            Player.ini); 0 when everyone pays
	 * @return this catalog with that rule
	 */
	public ZoneCatalog withFreeTeleportLevel(int level)
	{
		return new ZoneCatalog(_towns, _zones, _islands, _undergrounds, level);
	}

	/** @return the highest level the gatekeepers teleport for free (0 when everyone pays) */
	public int freeTeleportLevel()
	{
		return _freeTeleportLevel;
	}

	/**
	 * What a gatekeeper actually charges a bot, the same as a player of its level: nothing up to the free teleport level
	 * (FPC-300). Before this bots paid the listed fee at every level, so a level 18 on Talking Island could not afford
	 * the 18,000 to Gludin that a player of its level pays nothing for, and never left the island.
	 * @param listed the listed fee, or -1 when there is no such route
	 * @param level the bot's level
	 * @return the fee it pays, or -1 when there is no such route
	 */
	public long fee(long listed, int level)
	{
		return ((listed > 0) && (level <= _freeTeleportLevel)) ? 0L : listed;
	}

	/** @return an empty catalog (travel is then inert) */
	public static ZoneCatalog empty()
	{
		return new ZoneCatalog(List.of(), List.of(), List.of());
	}

	public List<Town> towns()
	{
		return _towns;
	}

	public List<Zone> zones()
	{
		return _zones;
	}

	/** @return whether the catalog has at least one shopping town and one zone, the minimum travel needs */
	public boolean isUsable()
	{
		return !_zones.isEmpty() && _towns.stream().anyMatch(Town::hasGrocer);
	}

	/**
	 * @param zone a zone of this catalog
	 * @return the npc ids of its monsters (built once)
	 */
	public java.util.Set<Integer> monsterIds(Zone zone)
	{
		return _monsterIds.getOrDefault(zone.name(), java.util.Set.of());
	}

	/**
	 * @param name a zone name
	 * @return the zone, or null
	 */
	public Zone zone(String name)
	{
		return (name == null) ? null : _byName.get(name);
	}

	/**
	 * @param ground a hunting ground's name ("Devil's Isle")
	 * @return the zones that are parts of it (the one zone of that name when the ground is not split), empty when there is none
	 */
	public List<Zone> groundOf(String ground)
	{
		return _byGround.getOrDefault(ground, List.of());
	}

	/**
	 * Maps a zone name a saved bot holds to a zone that exists now. Before the grounds were split into areas a ground was one zone
	 * under its own name; that name is now the ground, so the bot goes to the area of it that suits its level, or Area 1 (the entrance).
	 * @param name the saved zone name
	 * @param level the bot's level
	 * @return the name itself when it is a zone (or unknown, or null), else the area of the ground of that name
	 */
	public String migrated(String name, int level)
	{
		return migrated(name, level, null);
	}

	/**
	 * As {@link #migrated(String, int)}, but where the bot stands (or is walking to) picks the area: the nearest area of the ground that suits its
	 * level, else the nearest area, so a saved bot is not told it hunts one area while it stands in another. Without a point: the first area that
	 * suits its level, else Area 1.
	 * @param name the saved zone name
	 * @param level the bot's level
	 * @param near where it stands or is heading, or null
	 * @return the name itself when it is a zone (or unknown, or null), else an area of the ground of that name
	 */
	public String migrated(String name, int level, Point near)
	{
		if ((name == null) || (zone(name) != null))
		{
			return name;
		}
		final List<Zone> parts = groundOf(name);
		if (parts.isEmpty())
		{
			return name;
		}
		Zone fit = null;
		double fitDistance = Double.MAX_VALUE;
		Zone any = null;
		double anyDistance = Double.MAX_VALUE;
		for (Zone part : parts)
		{
			double d = 0.0;
			if (near != null)
			{
				d = Double.MAX_VALUE;
				for (Point spot : part.spots())
				{
					d = Math.min(d, spot.distance(near));
				}
			}
			if (part.suits(level) && ((fit == null) || (d < fitDistance)))
			{
				fit = part;
				fitDistance = d;
			}
			if ((any == null) || (d < anyDistance))
			{
				any = part;
				anyDistance = d;
			}
		}
		// Standing in one area: that area, even if another suits its level better (the planner moves it on as from any area it outgrew).
		if ((near != null) && (any != null) && (fit != any) && (anyDistance <= MIGRATE_HERE))
		{
			return any.name();
		}
		return (fit != null) ? fit.name() : ((near != null) ? any.name() : parts.get(0).name());
	}

	/** How close to an area's spot a saved bot must stand to count as standing in it when its old zone name is migrated. */
	private static final double MIGRATE_HERE = 1500;

	/**
	 * @param ground a hunting ground's name
	 * @return its first part, or null: for what every part shares (the gatekeeper routes in, the land it lies on)
	 */
	public Zone anyOfGround(String ground)
	{
		final List<Zone> parts = groundOf(ground);
		return parts.isEmpty() ? null : parts.get(0);
	}

	/**
	 * @param name a town name
	 * @return the town, or null
	 */
	public Town town(String name)
	{
		if (name != null)
		{
			for (Town town : _towns)
			{
				if (town.name().equals(name))
				{
					return town;
				}
			}
		}
		return null;
	}

	public List<Island> islands()
	{
		return _islands;
	}

	/**
	 * @param point a point
	 * @return the island it is on, or null on the mainland
	 */
	public Island islandAt(Point point)
	{
		for (Island island : _islands)
		{
			if (island.contains(point))
			{
				return island;
			}
		}
		return null;
	}

	/**
	 * @param a a point
	 * @param b another point
	 * @return whether both are on the same land (the same island, or both on the mainland), so one can walk between them
	 */
	/** @return the dungeons that lie under the surface in the same x and y (FPC-488) */
	public List<Underground> undergrounds()
	{
		return _undergrounds;
	}

	/**
	 * @param x a point's x
	 * @param y a point's y
	 * @return the dungeon whose box covers the point (over it or in it), or null when none does
	 */
	public Underground undergroundAt(int x, int y)
	{
		for (Underground underground : _undergrounds)
		{
			if (underground.covers(x, y))
			{
				return underground;
			}
		}
		return null;
	}

	/**
	 * @param zone a zone
	 * @return the dungeon the zone hunts in (one of its spots lies in it), or null for a zone on the surface
	 */
	public Underground undergroundOf(Zone zone)
	{
		if (zone != null)
		{
			for (Point spot : zone.spots())
			{
				final Underground underground = undergroundAt(spot.x(), spot.y());
				if ((underground != null) && underground.inBand(spot.z()))
				{
					return underground;
				}
			}
		}
		return null;
	}

	/**
	 * The zone a gatekeeper teleport is the only way into (FPC-488): a point on an island with no town of its own (the Elven
	 * Ruins: only Siff's teleport gets in), taken from the zone of that island whose spot is nearest the point and which
	 * has a teleport.
	 * @param point a point
	 * @return the zone, or null when the point is not in such a place
	 */
	public Zone teleportOnlyZoneAt(Point point)
	{
		final Island island = islandAt(point);
		if (island == null)
		{
			return null;
		}
		for (Town town : _towns)
		{
			if (island.contains(town.arrival()))
			{
				return null; // a town on the island: one walks in from it
			}
		}
		Zone best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Zone zone : _zones)
		{
			if (zone.teleports().isEmpty())
			{
				continue;
			}
			for (Point spot : zone.spots())
			{
				final double distance = spot.distance(point);
				if (island.contains(spot) && (distance < bestDistance))
				{
					bestDistance = distance;
					best = zone;
				}
			}
		}
		return best;
	}

	public boolean sameLand(Point a, Point b)
	{
		return islandAt(a) == islandAt(b);
	}

	/**
	 * The nearest town with a grocer, measured to its arrival point, on the same land as the bot (FPC-277): a town across
	 * the water may be closer in a straight line (Langk Lizardman Dwellings and Talking Island Village), but the walk
	 * there is a swim. Only when no shopping town is on its land (a bot on an island without one) is the nearest across
	 * the water given; the bot then cannot walk there.
	 * @param from where the bot is
	 * @return the town, or null when the catalog has none
	 */
	public Town nearestShoppingTown(Point from)
	{
		return nearest(from, true);
	}

	/**
	 * As {@link #nearestShoppingTown}, for any town (one without a grocer, like Giran Harbor, too): where a bot goes to walk to something near it.
	 * @param from the place
	 * @return the town, or null when the catalog has none
	 */
	public Town nearestTown(Point from)
	{
		return nearest(from, false);
	}

	private Town nearest(Point from, boolean grocerOnly)
	{
		final Town onLand = nearest(from, grocerOnly, true);
		return (onLand != null) ? onLand : nearest(from, grocerOnly, false);
	}

	private Town nearest(Point from, boolean grocerOnly, boolean sameLandOnly)
	{
		final Island land = sameLandOnly ? islandAt(from) : null;
		Town best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Town town : _towns)
		{
			if ((grocerOnly && !town.hasGrocer()) || (sameLandOnly && (islandAt(town.arrival()) != land)))
			{
				continue;
			}
			final double distance = town.arrival().distance(from);
			if (distance < bestDistance)
			{
				bestDistance = distance;
				best = town;
			}
		}
		return best;
	}

	/**
	 * Where a bot in a town goes to see a class master: this town when it has one, otherwise the first stop on the cheapest
	 * gatekeeper route to a town that has one. A town whose gatekeeper reaches no master directly (Gludin Village, the race
	 * villages) sends the bot through a hub, which runs its errands there and hops on from it.
	 * @param script the class master's script ({@link ClassPath#master})
	 * @param from the town the bot is in
	 * @return this town, or the next town on the way (one gatekeeper hop from here), or null when no town with the master can be reached at all
	 */
	public Town masterTown(String script, Town from)
	{
		final Route route = masterRoute(script, from);
		return (route == null) ? null : route.first();
	}

	/**
	 * The whole gatekeeper trip to a class master, worked out before the bot sets out.
	 * @param first the next town on the way (this town when it has the master)
	 * @param last the town with the master
	 * @param fee the fees of every hop from here to {@code last} added up
	 */
	public record Route(Town first, Town last, long fee)
	{
	}

	/**
	 * The cheapest gatekeeper route (by total fee) from a town to one that has this class master.
	 * @param script the class master's script
	 * @param from the town the bot is in
	 * @return the route (free when this town has the master), or null when no town with the master can be reached at all
	 */
	public Route masterRoute(String script, Town from)
	{
		return (script == null) ? null : route(town -> town.master(script) != null, from);
	}

	/**
	 * The cheapest gatekeeper route (by total fee) from a town to one with a Newbie Guide, as {@link #masterRoute}.
	 * @param from the town the bot is in
	 * @return the route (free when this town has the guide), or null when no town with a guide can be reached
	 */
	public Route guideRoute(Town from)
	{
		return route(town -> town.newbieGuide() != null, from);
	}

	/**
	 * The cheapest gatekeeper route (by total fee) from a town to another, like {@link #masterRoute}.
	 * @param target the town wanted
	 * @param from the town the bot is in
	 * @return the route (free when it is the same town), or null when no gatekeepers go there
	 */
	public Route townRoute(Town target, Town from)
	{
		return route(town -> town.name().equals(target.name()), from);
	}

	private Route route(java.util.function.Predicate<Town> wanted, Town from)
	{
		if (from == null)
		{
			return null;
		}
		if (wanted.test(from))
		{
			return new Route(from, from, 0L);
		}
		// The cheapest route by fee (Dijkstra), remembering the first stop of each.
		final Map<String, Long> cost = new HashMap<>();
		final Map<String, String> first = new HashMap<>();
		final PriorityQueue<Map.Entry<String, Long>> queue = new PriorityQueue<>(Map.Entry.comparingByValue());
		cost.put(from.name(), 0L);
		queue.add(Map.entry(from.name(), 0L));
		while (!queue.isEmpty())
		{
			final Map.Entry<String, Long> head = queue.poll();
			if (head.getValue() > cost.getOrDefault(head.getKey(), Long.MAX_VALUE))
			{
				continue; // an older, dearer entry
			}
			final Town here = town(head.getKey());
			if (here == null)
			{
				continue;
			}
			if ((here != from) && wanted.test(here))
			{
				return new Route(town(first.get(here.name())), here, head.getValue());
			}
			for (Map.Entry<String, Long> route : here.routes().entrySet())
			{
				final Town next = town(route.getKey());
				if ((next == null) || (route.getValue() < 0))
				{
					continue;
				}
				final long total = head.getValue() + route.getValue();
				if (total < cost.getOrDefault(next.name(), Long.MAX_VALUE))
				{
					cost.put(next.name(), total);
					first.put(next.name(), (here == from) ? next.name() : first.get(here.name()));
					queue.add(Map.entry(next.name(), total));
				}
			}
		}
		return null;
	}

	/**
	 * The nearest town with this class master that a bot can walk to from a town: on the same land, however far. What a bot
	 * too poor for the gatekeepers does.
	 * @param script the class master's script
	 * @param from the town the bot is in
	 * @return this town when it has the master, otherwise the nearest such town on its land, or null when there is none
	 */
	public Town walkableMasterTown(String script, Town from)
	{
		if ((script == null) || (from == null))
		{
			return null;
		}
		if (from.master(script) != null)
		{
			return from;
		}
		Town best = null;
		double bestDistance = Double.MAX_VALUE;
		for (Town candidate : towns())
		{
			if ((candidate.master(script) == null) || !sameLand(from.arrival(), candidate.arrival()))
			{
				continue;
			}
			final double distance = from.arrival().distance(candidate.arrival());
			if (distance < bestDistance)
			{
				best = candidate;
				bestDistance = distance;
			}
		}
		return best;
	}

	/**
	 * The cheapest total gatekeeper fee from a town to every town it can reach through any chain of gatekeepers (itself at
	 * nothing). Worked out once per town: the catalog does not change after it is loaded.
	 * @param from the town
	 * @return the fee to each reachable town by name
	 */
	public Map<String, Long> feesFrom(Town from)
	{
		return feeCache.computeIfAbsent(from.name(), name ->
		{
			final Map<String, Long> cost = new HashMap<>();
			final PriorityQueue<Map.Entry<String, Long>> queue = new PriorityQueue<>(Map.Entry.comparingByValue());
			cost.put(name, 0L);
			queue.add(Map.entry(name, 0L));
			while (!queue.isEmpty())
			{
				final Map.Entry<String, Long> head = queue.poll();
				if (head.getValue() > cost.getOrDefault(head.getKey(), Long.MAX_VALUE))
				{
					continue;
				}
				final Town here = town(head.getKey());
				if (here == null)
				{
					continue;
				}
				for (Map.Entry<String, Long> route : here.routes().entrySet())
				{
					if ((town(route.getKey()) == null) || (route.getValue() < 0))
					{
						continue;
					}
					final long total = head.getValue() + route.getValue();
					if (total < cost.getOrDefault(route.getKey(), Long.MAX_VALUE))
					{
						cost.put(route.getKey(), total);
						queue.add(Map.entry(route.getKey(), total));
					}
				}
			}
			return Collections.unmodifiableMap(cost);
		});
	}

	/**
	 * The levels a town's hunters are: the level range of the zones that have it as their nearest shopping town (from any
	 * of their spots), so the gear its trader keeps is gear they can use.
	 * @return town name to {lowest, highest} level, only for towns some zone sells in
	 */
	public Map<String, int[]> levelsNear()
	{
		final Map<String, int[]> levels = new HashMap<>();
		for (Zone zone : _zones)
		{
			for (Point spot : zone.spots())
			{
				final Town town = nearestShoppingTown(spot);
				if (town != null)
				{
					levels.merge(town.name(), new int[]
					{
						zone.minLevel(),
						zone.maxLevel()
					}, (a, b) -> new int[]
					{
						Math.min(a[0], b[0]),
						Math.max(a[1], b[1])
					});
				}
			}
		}
		return levels;
	}

	/**
	 * The zone whose nearest spot is closest to a point, used to recognise where a bot is standing (for example after a
	 * hot bot moved on its own).
	 * @param at the point
	 * @param maxDistance how far the nearest spot may be for the point to count as inside the zone
	 * @return the zone, or null when none is that close
	 */
	public Zone zoneAt(Point at, double maxDistance)
	{
		Zone best = null;
		double bestDistance = maxDistance;
		for (Zone zone : _zones)
		{
			for (Point spot : zone.spots())
			{
				final double distance = spot.distance(at);
				if (distance <= bestDistance)
				{
					bestDistance = distance;
					best = zone;
				}
			}
		}
		return best;
	}

	/**
	 * Loads the catalog from a file. A missing or unreadable file gives an empty catalog rather than failing the module.
	 * @param file the zones file
	 * @return the catalog
	 * @throws Exception when the file exists but cannot be parsed
	 */
	public static ZoneCatalog load(Path file) throws Exception
	{
		if ((file == null) || !Files.isRegularFile(file))
		{
			return empty();
		}
		try (InputStream in = Files.newInputStream(file))
		{
			return parse(in);
		}
	}

	/**
	 * Parses catalog XML text (used by tests).
	 * @param xml the XML
	 * @return the catalog
	 * @throws Exception when the XML cannot be parsed
	 */
	public static ZoneCatalog parse(String xml) throws Exception
	{
		return parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
	}

	private static ZoneCatalog parse(InputStream in) throws Exception
	{
		final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
		factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
		final DocumentBuilder builder = factory.newDocumentBuilder();
		final Document document = builder.parse(in);
		final List<Town> towns = new ArrayList<>();
		final List<Zone> zones = new ArrayList<>();
		final List<Island> islands = new ArrayList<>();
		final List<Underground> undergrounds = new ArrayList<>();
		final NodeList children = document.getDocumentElement().getChildNodes();
		for (int i = 0; i < children.getLength(); i++)
		{
			final Node node = children.item(i);
			if (!(node instanceof Element element))
			{
				continue;
			}
			if ("town".equals(element.getTagName()))
			{
				Point gatekeeper = null;
				Point grocer = null;
				Point newbieGuide = null;
				Point smith = null;
				final Map<String, Long> routes = new LinkedHashMap<>();
				final Map<String, Point> masters = new LinkedHashMap<>();
				final Map<Integer, Point> trainers = new LinkedHashMap<>();
				final List<Point> shops = new ArrayList<>();
				for (Element child : elements(element))
				{
					if ("shop".equals(child.getTagName()))
					{
						shops.add(point(child));
						continue;
					}
					if ("master".equals(child.getTagName()))
					{
						masters.putIfAbsent(child.getAttribute("script"), point(child));
						continue;
					}
					if ("trainer".equals(child.getTagName()))
					{
						for (String classId : child.getAttribute("classes").split(","))
						{
							if (!classId.isBlank())
							{
								trainers.putIfAbsent(Integer.parseInt(classId.trim()), point(child));
							}
						}
						continue;
					}
					if ("gatekeeper".equals(child.getTagName()) && (gatekeeper == null))
					{
						gatekeeper = point(child);
					}
					else if ("grocer".equals(child.getTagName()))
					{
						if (grocer == null)
						{
							grocer = point(child);
						}
						else
						{
							shops.add(point(child)); // a second grocer is one more shop to look in
						}
					}
					else if ("newbieGuide".equals(child.getTagName()) && (newbieGuide == null))
					{
						newbieGuide = point(child);
					}
					else if ("smith".equals(child.getTagName()) && (smith == null))
					{
						smith = point(child);
					}
					else if ("route".equals(child.getTagName()))
					{
						routes.put(child.getAttribute("town"), Long.parseLong(child.getAttribute("fee")));
					}
				}
				Point priest = null;
				Point dawnPriest = null;
				for (Element mark : elements(document.getDocumentElement()))
				{
					if (mark.getAttribute("town").equals(element.getAttribute("name")))
					{
						if ("priest".equals(mark.getTagName()))
						{
							priest = point(mark);
						}
						else if ("dawnPriest".equals(mark.getTagName()))
						{
							dawnPriest = point(mark);
						}
					}
				}
				towns.add(new Town(element.getAttribute("name"), point(element), gatekeeper, grocer, Map.copyOf(routes), Map.copyOf(masters), Map.copyOf(trainers), List.copyOf(shops), newbieGuide, priest, dawnPriest, smith));
			}
			else if ("island".equals(element.getTagName()))
			{
				islands.add(new Island(element.getAttribute("name"), Integer.parseInt(element.getAttribute("minX")), Integer.parseInt(element.getAttribute("maxX")), Integer.parseInt(element.getAttribute("minY")), Integer.parseInt(element.getAttribute("maxY")), element.hasAttribute("minZ") ? Integer.parseInt(element.getAttribute("minZ")) : Integer.MIN_VALUE, element.hasAttribute("maxZ") ? Integer.parseInt(element.getAttribute("maxZ")) : Integer.MAX_VALUE));
			}
			else if ("underground".equals(element.getTagName()))
			{
				undergrounds.add(new Underground(element.getAttribute("name"), Integer.parseInt(element.getAttribute("minX")), Integer.parseInt(element.getAttribute("maxX")), Integer.parseInt(element.getAttribute("minY")), Integer.parseInt(element.getAttribute("maxY")), Integer.parseInt(element.getAttribute("minZ")), Integer.parseInt(element.getAttribute("maxZ"))));
			}
			else if ("zone".equals(element.getTagName()))
			{
				final List<Teleport> teleports = new ArrayList<>();
				final List<Point> spots = new ArrayList<>();
				final List<Monster> monsters = new ArrayList<>();
				Entrance entrance = null;
				for (Element child : elements(element))
				{
					if ("teleport".equals(child.getTagName()))
					{
						teleports.add(new Teleport(child.getAttribute("town"), point(child), Long.parseLong(child.getAttribute("fee")), child.hasAttribute("ancient") ? Long.parseLong(child.getAttribute("ancient")) : 0L, child.hasAttribute("ancientLow") ? Long.parseLong(child.getAttribute("ancientLow")) : 0L));
					}
					else if ("entrance".equals(child.getTagName()))
					{
						entrance = new Entrance(point(child), new Point(Integer.parseInt(child.getAttribute("landX")), Integer.parseInt(child.getAttribute("landY")), Integer.parseInt(child.getAttribute("landZ"))));
					}
					else if ("spot".equals(child.getTagName()))
					{
						spots.add(point(child));
					}
					else if ("monster".equals(child.getTagName()))
					{
						monsters.add(new Monster(Integer.parseInt(child.getAttribute("npcId")), Math.max(1, Integer.parseInt(child.getAttribute("count")))));
					}
				}
				if (spots.isEmpty())
				{
					continue; // a zone with nowhere to stand is unusable
				}
				final String race = element.getAttribute("starterRace");
				final String mobLevel = element.getAttribute("mobLevel");
				final String signs = element.getAttribute("signs");
				zones.add(new Zone(element.getAttribute("name"), Integer.parseInt(element.getAttribute("minLevel")), Integer.parseInt(element.getAttribute("maxLevel")), race.isEmpty() ? null : race, List.copyOf(teleports), List.copyOf(spots), List.copyOf(monsters), mobLevel.isEmpty() ? 0.0 : Double.parseDouble(mobLevel), element.getAttribute("ground"), element.getAttribute("description"), element.getAttribute("questMin").isEmpty() ? 0 : Integer.parseInt(element.getAttribute("questMin")), element.getAttribute("questLast").isEmpty() ? 0 : Integer.parseInt(element.getAttribute("questLast")), signs.isEmpty() ? null : signs, entrance, element.getAttribute("walkFrom")));
			}
		}
		return new ZoneCatalog(towns, zones, islands, undergrounds);
	}

	private static List<Element> elements(Element parent)
	{
		final List<Element> out = new ArrayList<>();
		final NodeList children = parent.getChildNodes();
		for (int i = 0; i < children.getLength(); i++)
		{
			if (children.item(i) instanceof Element element)
			{
				out.add(element);
			}
		}
		return out;
	}

	private static Point point(Element element)
	{
		return new Point(Integer.parseInt(element.getAttribute("x")), Integer.parseInt(element.getAttribute("y")), Integer.parseInt(element.getAttribute("z")));
	}
}
