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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

import org.l2jmobius.gameserver.data.SpawnTable;
import org.l2jmobius.gameserver.data.xml.NpcData;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Zone;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.enums.creature.Race;
import org.l2jmobius.gameserver.model.actor.templates.NpcTemplate;
import org.l2jmobius.gameserver.model.spawns.Spawn;
import org.l2jmobius.gameserver.model.stats.BaseStat;

/**
 * At server start, once every spawn is in place: adds the monster areas a content tool drew ({@link ForgeAreas}) as hunting zones,
 * and moves every zone's hunting spots after monsters a tool moved, or drops them where it deleted them.
 */
final class HuntingAreaSetup
{
	/** build_living_zones.py SPOT_RADIUS: how far from its ground a monster spawn still counts as part of it. */
	private static final int GROUND_REACH = 6000;

	/**
	 * @param catalog the catalog with the added areas and the spots moved (zones left with no spot are out of it)
	 * @param combatRows the zone model rows of the added areas
	 * @param moved each spot that moved, to where (null: dropped)
	 * @param added areas added
	 * @param movedSpots spots moved
	 * @param droppedSpots spots dropped
	 */
	record Result(ZoneCatalog catalog, List<String> combatRows, Map<Point, Point> moved, int added, int movedSpots, int droppedSpots)
	{
	}

	private HuntingAreaSetup()
	{
	}

	/**
	 * @param catalog the catalog zones.xml gave
	 * @param file the content tool's hunting_areas.json
	 * @param read whether to read it (ForgeHuntingAreas)
	 * @param log gets each warning and each zone left out
	 * @return the result
	 */
	static Result apply(ZoneCatalog catalog, Path file, boolean read, Consumer<String> log)
	{
		final List<Zone> zones = new ArrayList<>(catalog.zones());
		final Map<String, Map<Integer, ForgeAreas.Monster>> forged = new HashMap<>();
		if (read && Files.isRegularFile(file))
		{
			String text = null;
			try
			{
				text = Files.readString(file, StandardCharsets.UTF_8);
			}
			catch (IOException e)
			{
				log.accept("could not read " + file + ": " + e.getMessage() + "; no areas added");
			}
			final Set<String> names = new HashSet<>();
			zones.forEach(zone ->
			{
				names.add(zone.name());
				names.add(zone.ground()); // a ground's name too: an area of that name would join that ground's parts
			});
			for (ForgeAreas.Area area : ForgeAreas.parse(text, log))
			{
				final Map<Integer, ForgeAreas.Monster> stats = new HashMap<>();
				for (ForgeAreas.Npc npc : area.npcs())
				{
					final ForgeAreas.Monster monster = stats(npc.id());
					if (monster != null)
					{
						stats.put(npc.id(), monster);
					}
				}
				final String name = names.contains(area.name()) ? area.id() : area.name(); // the id, when a zone or ground has its name
				if (names.contains(name))
				{
					log.accept("hunting area " + area.id() + " skipped: a zone or ground of that name exists");
					continue;
				}
				final Zone zone = ForgeAreas.zone(area, stats, standing(area), (x, y) -> GeoEngine.getInstance().hasGeo(x, y) ? GeoEngine.getInstance().getHeight(x, y, area.zmax()) : ((area.zmin() + area.zmax()) / 2), name, catalog, log);
				if (zone != null)
				{
					zones.add(zone);
					names.add(name);
					forged.put(name, stats);
				}
			}
		}

		// Spots: one whose zone's monsters no longer spawn within its reach follows them to the nearest spawn of theirs on its ground, or goes.
		final ZoneCatalog merged = new ZoneCatalog(catalog.towns(), zones, catalog.islands(), catalog.undergrounds());
		final List<Zone> out = new ArrayList<>();
		final Map<Point, Point> moved = new HashMap<>();
		int movedSpots = 0;
		int droppedSpots = 0;
		for (Zone zone : merged.zones())
		{
			final List<Spawn> spawns = new ArrayList<>();
			for (int id : merged.monsterIds(zone))
			{
				spawns.addAll(SpawnTable.getInstance().getSpawns(id));
			}
			final List<Point> spots = new ArrayList<>(zone.spots());
			final boolean[] held = new boolean[spots.size()];
			boolean all = true;
			for (int i = 0; i < spots.size(); i++)
			{
				final Point spot = spots.get(i);
				held[i] = zone.monsters().isEmpty() || spawns.stream().anyMatch(spawn -> ColdGround.holds(spot, spawn)); // an older catalog lists no monsters: nothing to judge by
				all &= held[i];
			}
			if (all)
			{
				out.add(zone);
				continue;
			}
			final List<Point> ground = new ArrayList<>();
			merged.groundOf(zone.ground()).forEach(part -> ground.addAll(part.spots()));
			final List<Point> places = new ArrayList<>();
			for (Spawn spawn : spawns)
			{
				for (Point place : places(spawn))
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
			for (int i = 0; i < spots.size(); i++)
			{
				if (held[i])
				{
					continue;
				}
				final Point spot = spots.get(i);
				final Point to = places.stream().filter(p -> merged.sameLand(spot, p) && kept.stream().allMatch(k -> k.distance(p) >= ForgeAreas.SPOT_GAP)).min(Comparator.comparingDouble(p -> p.distance(spot))).orElse(null);
				moved.put(spot, to);
				if (to == null)
				{
					spots.set(i, null);
					droppedSpots++;
				}
				else
				{
					spots.set(i, to);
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
			out.add(new Zone(zone.name(), zone.minLevel(), zone.maxLevel(), zone.starterRace(), zone.teleports(), List.copyOf(spots), zone.monsters(), zone.mobLevel(), zone.ground(), zone.description(), zone.questMin(), zone.questLast(), zone.signs(), zone.entrance()));
		}

		final List<String> rows = new ArrayList<>();
		int added = 0;
		for (Zone zone : out)
		{
			final Map<Integer, ForgeAreas.Monster> stats = forged.get(zone.name());
			if (stats != null)
			{
				added++;
				rows.addAll(ForgeAreas.combatRows(zone, stats, respawns(zone)));
			}
		}
		return new Result(new ZoneCatalog(catalog.towns(), out, catalog.islands(), catalog.undergrounds()).withFreeTeleportLevel(catalog.freeTeleportLevel()), rows, moved, added, movedSpots, droppedSpots);
	}

	/** @return a monster's stats as build_zone_monsters.py reads them, from the server's template and an unspawned body of it; null for a non-monster */
	private static ForgeAreas.Monster stats(int npcId)
	{
		final NpcTemplate template = NpcData.getInstance().getTemplate(npcId);
		if ((template == null) || !template.isType("Monster"))
		{
			return null;
		}
		synchronized (ColdBody.class)
		{
			final org.l2jmobius.gameserver.model.actor.instance.Monster body = ColdBody.monster(npcId);
			if (body == null)
			{
				return null;
			}
			final double shots = (template.getSoulShot() > 0) ? Math.min(1.0, (template.getSoulShotChance() + 1) / 100.0) : 0.0;
			return new ForgeAreas.Monster(template.getLevel(), body.getMaxHp(), body.getPDef(null), body.getMDef(null, null), body.getPAtk(null), body.getMAtk(null, null), body.getPAtkSpd(), template.getBaseCritRate() * BaseStat.DEX.calcBonus(body), shots, template.getAccuracy(), template.getExp(), template.isAggressive() && (template.getAggroRange() > 0), template.getRace() == Race.UNDEAD);
		}
	}

	/** @return where the area's monsters stand now: the live npcs of its spawns (the territory the tool named after it, or a fixed point inside it) */
	private static List<Point> standing(ForgeAreas.Area area)
	{
		final List<Point> out = new ArrayList<>();
		final Set<Integer> ids = new LinkedHashSet<>();
		area.npcs().forEach(npc -> ids.add(npc.id()));
		for (int id : ids)
		{
			for (Spawn spawn : SpawnTable.getInstance().getSpawns(id))
			{
				final boolean mine = (spawn.getSpawnTerritory() != null) ? area.id().equals(spawn.getSpawnTerritory().getName()) : (area.inside(spawn.getX(), spawn.getY()) && (spawn.getZ() >= area.zmin()) && (spawn.getZ() <= area.zmax()));
				if (mine)
				{
					for (Npc npc : spawn.getSpawnedNpcs())
					{
						out.add(new Point(npc.getX(), npc.getY(), npc.getZ()));
					}
				}
			}
		}
		return out;
	}

	/** @return where a spawn's monsters stand: its fixed point, or its live npcs in its territory (the territory's middle when none is up) */
	private static List<Point> places(Spawn spawn)
	{
		if (spawn.getSpawnTerritory() == null)
		{
			return ((spawn.getX() != 0) || (spawn.getY() != 0)) ? List.of(new Point(spawn.getX(), spawn.getY(), spawn.getZ())) : List.of();
		}
		final List<Point> out = new ArrayList<>();
		for (Npc npc : spawn.getSpawnedNpcs())
		{
			out.add(new Point(npc.getX(), npc.getY(), npc.getZ()));
		}
		if (out.isEmpty())
		{
			final org.l2jmobius.gameserver.model.Location middle = spawn.getSpawnTerritory().getTerritory().getCenterPoint();
			out.add(new Point(middle.getX(), middle.getY(), middle.getZ()));
		}
		return out;
	}

	/** @return each of the zone's monsters' spawn entries in the world as {count, respawn seconds}, those with a respawn (build_zone_monsters.py) */
	private static Map<Integer, List<long[]>> respawns(Zone zone)
	{
		final Map<Integer, List<long[]>> out = new HashMap<>();
		for (ZoneCatalog.Monster monster : zone.monsters())
		{
			for (Spawn spawn : SpawnTable.getInstance().getSpawns(monster.npcId()))
			{
				if (spawn.getRespawnDelay() > 0)
				{
					out.computeIfAbsent(monster.npcId(), k -> new ArrayList<>()).add(new long[]
					{
						Math.max(1, spawn.getAmount()),
						spawn.getRespawnDelay() / 1000L
					});
				}
			}
		}
		return out;
	}
}
