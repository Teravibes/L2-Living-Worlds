/*
 * This file is part of the L2J Mobius project.
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful, but
 * WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.livingpop;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Quest hunts a live character cannot play from the ground's spawns alone: the quest script spawns the monsters (at the player's feet, or at a point), or
 * their real spawns lie across the water from every zone. The pure decisions of how a hot bot plays them: the way, what the script spawns, and when it
 * spawns again. The live part is {@link HotQuestSpawns}.
 */
public final class QuestScriptSpawns
{
	/** How a hunt is played. */
	public enum Way
	{
		/** The ground's real spawns: the live character hunts them like any monster. */
		ORDINARY,
		/** The quest script spawns the monsters, as the table says; the live character gets the same spawn. */
		SPAWN,
		/** Real spawns, but across the water from every zone: the live character is taken to the ground. */
		TELEPORT
	}

	/** How long a script spawn stays when the script gives no delay ("a few minutes"). */
	public static final long DEFAULT_DESPAWN_MS = 300_000L;

	/** The least time between the last spawned monster of a group gone and the next group: the script spawns on a talk or a kill, which a player needs a moment for. */
	public static final long RESPAWN_GAP_MS = 30_000L;

	/**
	 * One monster the script spawns.
	 * @param npcId the monster
	 * @param x where (0 with y 0: at the player's feet)
	 * @param y where
	 * @param z where
	 * @param despawnMs how long it stays
	 * @param chance the percent chance the script spawns it with its group (a script that rolls a second monster at 30%)
	 * @param helper whether it is an NPC the script spawns beside the group (no kill credit, no hate), not a monster of the hunt
	 */
	public record Spawn(int npcId, int x, int y, int z, long despawnMs, int chance, boolean helper)
	{
		/** @return whether it spawns at the player's feet */
		public boolean here()
		{
			return (x == 0) && (y == 0);
		}
	}

	/** The spawns of the quest scripts by quest and task (quest_script_spawns.tsv); empty until loaded, so every such hunt stays cold as before. */
	public static final class Table
	{
		private final Map<Long, List<Spawn>> _spawns = new HashMap<>();

		/** @return the spawns the script makes for a quest's task, empty when the table has none */
		public List<Spawn> of(int quest, int task)
		{
			return _spawns.getOrDefault(key(quest, task), List.of());
		}

		private static long key(int quest, int task)
		{
			return ((long) quest << 32) | task;
		}
	}

	private QuestScriptSpawns()
	{
	}

	/**
	 * @param ground a quest hunt's ground
	 * @param scriptOnly whether none of its monsters has a spawn of its own in the world
	 * @param landReaches whether a zone stands on the same land as the ground's point
	 * @return how the hunt is played
	 */
	public static Way wayOf(ColdQuest.Ground ground, boolean scriptOnly, boolean landReaches)
	{
		if ((ground == null) || (ground.kind() == 'H') || (ground.at() == null) || scriptOnly)
		{
			return Way.SPAWN; // no ground at all is played as before (cold) unless the table knows its spawns
		}
		return landReaches ? Way.ORDINARY : Way.TELEPORT;
	}

	/**
	 * @param way how the hunt is played
	 * @param spawns what the table says the script spawns for it
	 * @param partied whether the bot is in a party of living bots (its party AI drives its hunting)
	 * @return whether a live character plays it: a spawn needs the script's spawns known, a teleport needs nothing; a party member only plays spawns at its own
	 *         feet (the party fights them together), never a walk or a teleport away from its party
	 */
	public static boolean live(Way way, List<Spawn> spawns, boolean partied)
	{
		if (partied)
		{
			return (way == Way.SPAWN) && !spawns.isEmpty() && spawns.stream().allMatch(sp -> sp.here() || sp.helper());
		}
		return (way == Way.TELEPORT) || ((way == Way.SPAWN) && !spawns.isEmpty());
	}

	/**
	 * @param last when its hunting time was last counted (0: not yet)
	 * @param now the clock
	 * @param stepMs the life step interval
	 * @return the hunting time to add to the quest stall timer now: since the last look, at most two steps (a gap is not hunting time), 0 at the first look
	 */
	public static long lookSpan(long last, long now, long stepMs)
	{
		return (last == 0L) ? 0L : Math.max(0L, Math.min(now - last, 2L * stepMs));
	}

	/**
	 * @param stillNeeded whether the step still needs kills
	 * @param alive how many of its spawned monsters stand
	 * @param now the clock
	 * @param goneAt when the last group was seen gone (0: never spawned)
	 * @return whether the script's trigger fires again: kills still needed, none of the last group left, and the gap since it went
	 */
	public static boolean mayRespawn(boolean stillNeeded, int alive, long now, long goneAt)
	{
		return stillNeeded && (alive == 0) && ((goneAt == 0L) || ((now - goneAt) >= RESPAWN_GAP_MS));
	}

	/**
	 * @param file quest_script_spawns.tsv: quest, task, monster, x, y, z, despawn_ms, chance, helper (x and y 0: at the player's feet; despawn 0: the default; chance blank: always; helper 1: an NPC beside the group)
	 * @return the table
	 * @throws IOException when it cannot be read
	 */
	public static Table load(Path file) throws IOException
	{
		final Table table = new Table();
		try (BufferedReader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8))
		{
			reader.readLine(); // header
			String line;
			while ((line = reader.readLine()) != null)
			{
				if (line.isBlank() || line.startsWith("#"))
				{
					continue;
				}
				final String[] c = line.split("\t", -1);
				final long despawn = Long.parseLong(c[6].trim());
				table._spawns.computeIfAbsent(Table.key(Integer.parseInt(c[0].trim()), Integer.parseInt(c[1].trim())), k -> new ArrayList<>()).add(new Spawn(Integer.parseInt(c[2].trim()), Integer.parseInt(c[3].trim()), Integer.parseInt(c[4].trim()), Integer.parseInt(c[5].trim()), (despawn > 0) ? despawn : DEFAULT_DESPAWN_MS, ((c.length > 7) && !c[7].isBlank()) ? Integer.parseInt(c[7].trim()) : 100, (c.length > 8) && "1".equals(c[8].trim())));
			}
		}
		return table;
	}
}
