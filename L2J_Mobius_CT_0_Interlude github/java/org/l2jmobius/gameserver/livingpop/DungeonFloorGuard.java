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
import java.util.Set;

import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.data.SpawnTable;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Underground;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.instance.Monster;
import org.l2jmobius.gameserver.model.spawns.Spawn;

/**
 * Sends a dungeon's monsters back to their spawn when they end up above the dungeon (FPC-488). The Elven Ruins lie under
 * the sea and the Elven Fortress dungeon under the land, in the same x and y as the surface: every rock or wall point of
 * them has only the surface above in the geodata. A monster chasing someone on the other level walks straight through
 * the rock toward that height (stock movement does so for a monster whose target is more than 100 higher), and one that
 * clipped into a wall snaps up to the surface, where players saw them out in the open. Stock already sends a monster
 * home when one move lifts it more than 300; this catches the slow climb and the snap. Game thread.
 */
public final class DungeonFloorGuard
{
	/** How far above its dungeon's floors a monster may stand before it is sent back (a jump, a slope at the edge). */
	private static final int ABOVE_SLACK = 100;

	private final List<Underground> _undergrounds;
	private List<Spawn> _spawns; // the spawns inside the dungeons, collected once the spawn table is filled

	/**
	 * @param undergrounds the dungeons under the surface, from the zone catalog
	 */
	public DungeonFloorGuard(List<Underground> undergrounds)
	{
		_undergrounds = List.copyOf(undergrounds);
	}

	/**
	 * @param undergrounds the dungeons
	 * @param spawnAt where a spawn puts its monster
	 * @return the dungeon that spawn lies in, or null
	 */
	static Underground dungeonOf(List<Underground> undergrounds, Point spawnAt)
	{
		for (Underground underground : undergrounds)
		{
			if (underground.holds(spawnAt))
			{
				return underground;
			}
		}
		return null;
	}

	/**
	 * @param underground the dungeon a monster spawns in
	 * @param at where the monster stands now
	 * @return whether it stands above that dungeon (over its box, higher than its floors)
	 */
	static boolean above(Underground underground, Point at)
	{
		return underground.covers(at.x(), at.y()) && (at.z() > (underground.maxZ() + ABOVE_SLACK));
	}

	/**
	 * One check of every monster that spawns in a dungeon under the surface.
	 * @return how many were sent back
	 */
	public int tick()
	{
		if (_undergrounds.isEmpty())
		{
			return 0;
		}
		if (_spawns == null)
		{
			final List<Spawn> inside = new ArrayList<>();
			for (Set<Spawn> spawns : SpawnTable.getInstance().getSpawnTable().values())
			{
				for (Spawn spawn : spawns)
				{
					if (dungeonOf(_undergrounds, new Point(spawn.getX(), spawn.getY(), spawn.getZ())) != null)
					{
						inside.add(spawn);
					}
				}
			}
			if (inside.isEmpty())
			{
				return 0; // the spawns are not loaded yet: collect them on a later tick
			}
			_spawns = inside;
		}
		int sent = 0;
		for (Spawn spawn : _spawns)
		{
			final Underground underground = dungeonOf(_undergrounds, new Point(spawn.getX(), spawn.getY(), spawn.getZ()));
			for (Npc npc : spawn.getSpawnedNpcs())
			{
				if ((npc instanceof Monster) && !npc.isDead() && (underground != null) && above(underground, new Point(npc.getX(), npc.getY(), npc.getZ())))
				{
					// As stock does for a monster lifted to another ground layer: home, its fight forgotten.
					final Monster monster = (Monster) npc;
					monster.abortAttack();
					monster.abortCast();
					monster.teleToLocation(spawn, monster.getInstanceId(), 0);
					monster.getAttackByList().clear();
					monster.clearAggroList();
					monster.getAI().setIntention(Intention.IDLE);
					sent++;
				}
			}
		}
		return sent;
	}
}
