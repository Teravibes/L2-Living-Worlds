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

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.ai.Intention;
import org.l2jmobius.gameserver.livingpop.HotColdHandoff.HotEntry;
import org.l2jmobius.gameserver.livingpop.ZoneCatalog.Point;
import org.l2jmobius.gameserver.managers.PhantomFightRules;
import org.l2jmobius.gameserver.managers.PhantomManager;
import org.l2jmobius.gameserver.model.World;
import org.l2jmobius.gameserver.model.actor.Attackable;
import org.l2jmobius.gameserver.model.actor.Npc;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.model.script.Quest;

/**
 * A live bot on a quest hunt whose monsters only the quest script spawns (or whose real spawns lie across the water, see {@link QuestScriptSpawns}):
 * the server spawns what the script would, aimed at the bot, and the bot fights it with its normal live combat; kills credit through
 * {@link HotColdHandoff#questKill}. The spawns are tracked per bot and despawned when the step ends, the bot cools, dies, leaves its hunt or the module
 * stops. Game thread, under the bot's monitor (the life step).
 */
final class HotQuestSpawns
{
	private static final Logger LOGGER = Logger.getLogger(HotQuestSpawns.class.getName());

	/** The activity mark of a bot walking to the script's spawn point (its hunting AI is idle meanwhile). */
	static final String WALK = "QUEST_SPAWN_WALK";

	/** How close to the script's spawn point the bot stands when it spawns them. */
	private static final double ARRIVE_RANGE = 250.0;

	/** How long a walk to the script's point may take before it spawns where it stands (as the town errand walks, ERRAND_OVERTIME_MS). */
	private static final long WALK_OVERTIME_MS = 180_000L;

	/** How far from a spawn a real player's fight stops it from spawning. */
	private static final int PLAYER_FIGHT_RANGE = 1500;

	/** One bot's spawns of the hunt it is on. */
	private static final class State
	{
		final int _quest;
		final int _task;
		final List<Npc> _mobs = new ArrayList<>(); // the hunt's monsters, aimed at the bot
		final List<Npc> _helpers = new ArrayList<>(); // the NPCs the script spawns beside them: despawned with them, never counted as monsters alive
		long _goneAt; // when its last group was seen gone (0: never spawned)
		boolean _teleported; // taken to its ground already (TELEPORT)
		long _walkSince; // when its walk to the script's point began (0: not walking)
		boolean _overtimeNoted; // the walk's overtime was logged
		boolean _released; // released (guarded by _mobs): a spawn that still holds this state makes nothing

		State(int quest, int task)
		{
			_quest = quest;
			_task = task;
		}
	}

	private static final Map<Long, State> STATES = new ConcurrentHashMap<>();
	private static final Map<Integer, Long> OWNERS = new ConcurrentHashMap<>(); // a spawned monster's object id -> the bot it was spawned for

	private HotQuestSpawns()
	{
	}

	/**
	 * @param target a monster a bot killed
	 * @param botId the bot that killed it
	 * @return whether the kill may credit that bot: false for a monster spawned for another bot
	 */
	static boolean mayCredit(Npc target, long botId)
	{
		final Long owner = (target == null) ? null : OWNERS.get(target.getObjectId());
		return (owner == null) || (owner == botId);
	}

	/** Despawns what a bot's hunt spawned and forgets it (hunt over, bot cooled, dead, left its hunt). Safe from any thread. */
	static void release(long botId)
	{
		final State state = STATES.remove(botId);
		if (state == null)
		{
			return;
		}
		synchronized (state._mobs)
		{
			state._released = true;
			for (Npc npc : state._mobs)
			{
				OWNERS.remove(npc.getObjectId());
				npc.deleteMe();
			}
			state._mobs.clear();
			state._helpers.forEach(Npc::deleteMe);
			state._helpers.clear();
		}
	}

	/** Despawns every bot's spawns (module stop). */
	static void releaseAll()
	{
		for (Long id : new ArrayList<>(STATES.keySet()))
		{
			release(id);
		}
	}

	/**
	 * One life step of a hunting hot bot.
	 * @return whether it took the step (the bot walks to the script's spawn point or was taken to its ground); false lets the normal hunt go on
	 */
	static boolean tick(HotColdHandoff handoff, HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		final boolean walks = step(handoff, entry, player, bot, life, now);
		if (!walks && WALK.equals(entry._applied))
		{
			PhantomManager.getInstance().setLivingIdle(player, false); // the walk is over (arrived, fighting, or the step is done): it hunts again
			entry._applied = ColdLife.HUNTING;
		}
		return walks;
	}

	private static boolean step(HotColdHandoff handoff, HotEntry entry, Player player, ColdBot bot, ColdLife.Context life, long now)
	{
		final ColdLifeQuests.LiveHunt hunt = ColdLifeQuests.liveHunt(bot, life);
		State state = STATES.get(bot.getId());
		if ((hunt == null) || ((state != null) && ((state._quest != hunt.quest()) || (state._task != hunt.task()))))
		{
			release(bot.getId()); // the step is done (or the bot is on another)
			state = null;
		}
		if (hunt == null)
		{
			return false;
		}
		if (state == null)
		{
			state = new State(hunt.quest(), hunt.task());
			STATES.put(bot.getId(), state);
		}
		final PhantomManager phantoms = PhantomManager.getInstance();
		final Point at = hunt.ground().at();
		if (hunt.way() == QuestScriptSpawns.Way.TELEPORT)
		{
			return teleportTo(handoff, entry, player, bot, state, at, now);
		}
		synchronized (state._mobs)
		{
			if (state._mobs.removeIf(npc ->
			{
				final boolean gone = npc.isDead() || !npc.isSpawned();
				if (gone)
				{
					OWNERS.remove(npc.getObjectId()); // object ids are reused: a later monster must not be taken for this bot's
				}
				return gone;
			}) && state._mobs.isEmpty())
			{
				state._goneAt = now; // the last one died or despawned: the script's next trigger comes after the gap
			}
			state._helpers.removeIf(npc -> npc.isDead() || !npc.isSpawned());
			if (!state._mobs.isEmpty())
			{
				return false; // they are on it: its normal combat fights them
			}
		}
		if (phantoms.isLivingEngaged(player) || !QuestScriptSpawns.mayRespawn(true, 0, now, state._goneAt))
		{
			return false;
		}
		final QuestScriptSpawns.Spawn first = hunt.spawns().stream().filter(sp -> !sp.helper()).findFirst().orElse(hunt.spawns().get(0));
		boolean atFeet = first.here();
		if (!atFeet)
		{
			final Point point = new Point(first.x(), first.y(), first.z());
			if (HandoffPolicy.planarDistance(player.getX(), player.getY(), point.x(), point.y()) > ARRIVE_RANGE)
			{
				final boolean sameLand = life.catalog().sameLand(new Point(player.getX(), player.getY(), player.getZ()), point);
				if (!sameLand)
				{
					return teleportTo(handoff, entry, player, bot, state, point, now); // across the water: the walk is a swim
				}
				if (state._walkSince == 0L)
				{
					state._walkSince = now;
				}
				if ((now - state._walkSince) <= WALK_OVERTIME_MS)
				{
					phantoms.setLivingIdle(player, true);
					entry._applied = WALK;
					handoff.walkToward(entry, player, point, now, ARRIVE_RANGE);
					return true;
				}
				// The walk never arrived (terrain): the group comes up where it stands, on the point's land.
				if (!state._overtimeNoted)
				{
					state._overtimeNoted = true;
					bot.getDecisions().add(now, null, "Could not reach the quest monsters' spawn point in " + (WALK_OVERTIME_MS / 60_000L) + " minutes: the script's monsters appear where it stands");
				}
				atFeet = true;
			}
		}
		if (realPlayerFightsNear(player))
		{
			return false; // never on top of a real player's fight: it tries again next step
		}
		spawn(player, bot, state, hunt, atFeet, now);
		return false;
	}

	/** Takes the bot to its ground once (TELEPORT) or to the script's point across the water. */
	private static boolean teleportTo(HotColdHandoff handoff, HotEntry entry, Player player, ColdBot bot, State state, Point at, long now)
	{
		if (state._teleported || (HandoffPolicy.planarDistance(player.getX(), player.getY(), at.x(), at.y()) <= PhantomFightRules.LIVING_HUNT_RADIUS) || PhantomManager.isLivingUnderAttack(player))
		{
			return false;
		}
		// shortcut: a free teleport, not the gatekeeper's. The gatekeeper routes (ZoneChooser) lead to zones and none stands on this land; upgrade by a gatekeeper trip to the town nearest the ground, then a walk.
		PhantomManager.getInstance().livingTeleport(player, at.x(), at.y(), at.z());
		state._teleported = true;
		entry._applied = null;
		entry._lastNearAt = 0L; // teleported away from whoever was watching: the next scan cools it at once if nobody is near the new spot
		bot.getDecisions().add(now, null, "Teleports to the quest monsters across the water: no zone reaches them on foot");
		return true;
	}

	private static boolean realPlayerFightsNear(Player player)
	{
		final boolean[] fight = new boolean[1];
		final PhantomManager mgr = PhantomManager.getInstance();
		World.getInstance().forEachVisibleObjectInRange(player, Player.class, PLAYER_FIGHT_RANGE, other ->
		{
			if ((other != player) && other.isInCombat() && (mgr.isAutopilot(other) || (!mgr.isPhantom(other) && (mgr.livingBotIdOf(other) <= 0)))) // a real player, or a real player's character on autopilot; not a living bot or a field phantom
			{
				fight[0] = true;
			}
		});
		return fight[0];
	}

	private static void spawn(Player player, ColdBot bot, State state, ColdLifeQuests.LiveHunt hunt, boolean atFeet, long now)
	{
		int made = 0;
		synchronized (state._mobs)
		{
			if (state._released)
			{
				return; // released by another thread while this step held it: nothing is spawned for a forgotten state
			}
			state._helpers.forEach(Npc::deleteMe); // the last group's helpers go before the next group's
			state._helpers.clear();
			for (QuestScriptSpawns.Spawn spawn : hunt.spawns())
			{
				if ((spawn.chance() < 100) && (Rnd.get(100) >= spawn.chance()))
				{
					continue; // the script rolled it out this time
				}
				final Npc npc = (spawn.here() || atFeet) ? Quest.addSpawn(spawn.npcId(), player.getX(), player.getY(), player.getZ(), player.getHeading(), true, spawn.despawnMs()) : Quest.addSpawn(spawn.npcId(), spawn.x(), spawn.y(), spawn.z(), 0, false, spawn.despawnMs());
				if (npc == null)
				{
					LOGGER.warning("LivingPopulation: could not spawn quest monster " + spawn.npcId() + " for " + bot.getName());
					continue;
				}
				if (spawn.helper())
				{
					state._helpers.add(npc); // an NPC the player sees: no hate, no kill credit, not counted as a monster alive
					continue;
				}
				state._mobs.add(npc);
				OWNERS.put(npc.getObjectId(), bot.getId());
				if (npc instanceof Attackable attackable)
				{
					attackable.setRunning();
					attackable.addDamageHate(player, 0, 999); // aimed at the bot, as the script aims them at the player
					attackable.getAI().setIntention(Intention.ATTACK, player);
				}
				made++;
			}
		}
		if (made == 0)
		{
			state._goneAt = now; // nothing came up: it waits the gap before it tries again
			return;
		}
		state._walkSince = 0L; // the group is up: the next one walks afresh
		state._overtimeNoted = false;
		bot.getDecisions().add(now, null, "The quest's monsters appear (" + made + "), as the script spawns them");
	}
}
