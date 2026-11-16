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
package org.l2jmobius.gameserver.managers;

import static org.l2jmobius.gameserver.managers.PhantomManager.*;

import java.io.File;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

import org.l2jmobius.commons.database.DatabaseFactory;
import org.l2jmobius.commons.threads.ThreadPool;
import org.l2jmobius.commons.util.Rnd;
import org.l2jmobius.gameserver.config.custom.AutoPlayConfig;
import org.l2jmobius.gameserver.config.custom.FakePlayersConfig;
import org.l2jmobius.gameserver.data.sql.CharInfoTable;
import org.l2jmobius.gameserver.geoengine.GeoEngine;
import org.l2jmobius.gameserver.livingpop.LivingPopulationManager;
import org.l2jmobius.gameserver.managers.PhantomManager.*;
import org.l2jmobius.gameserver.model.Location;
import org.l2jmobius.gameserver.model.actor.Player;
import org.l2jmobius.gameserver.network.GameClient;

/** Field phantom populations: activating and deactivating zones, deploy points, regulars, names and orphan cleanup. Bodies moved unchanged from {@link PhantomManager}; state stays in the manager. */
final class PhantomPopulationLoader
{
	private final PhantomManager _mgr;

	PhantomPopulationLoader(PhantomManager owner)
	{
		_mgr = owner;
	}

	/**
	 * Re-reads {@code PhantomPopulations.xml} live ({@code //phantom reload}): despawns everything (persistent
	 * regulars keep their rows and are respawned by the friend ensure pass), then re-parses populations and
	 * crafted-friend orders. Unlike {@link PhantomManager#load()} this does NOT run the boot orphan sweeps - phantoms are
	 * live, and the sweeps are only safe before anything has spawned.
	 * @return a short result message for the invoking tooling
	 */
	public String reloadPopulations()
	{
		final int removed = _mgr.clear();
		_mgr._populations.clear();
		synchronized (_mgr._craftedFriends)
		{
			_mgr._craftedFriends.clear();
		}
		_mgr.parseDatapackFile("data/PhantomPopulations.xml");
		parseGeneratedHuntingZones();
		if (!_mgr._populations.isEmpty() || !_mgr._craftedFriends.isEmpty())
		{
			_mgr.startSupervising();
		}
		LOGGER.info(_mgr.getClass().getSimpleName() + ": Reloaded PhantomPopulations.xml: " + _mgr._populations.size() + " population(s), " + _mgr._craftedFriends.size() + " crafted-friend order(s); " + removed + " phantom(s) despawned.");
		return "Reloaded: " + _mgr._populations.size() + " population(s), " + _mgr._craftedFriends.size() + " friend order(s). " + removed + " phantom(s) despawned; zones redeploy on approach, friends rejoin in ~15s. Note: recruited parties/buddies do NOT respawn - re-recruit/re-summon them.";
	}

	/**
	 * Additively parses the auto-generated field-hunter zones ({@code data/PhantomPopulations.generated.xml},
	 * produced by {@code tools/build_populations.py}) into the same {@link PhantomManager#_populations} list as the authored
	 * file, when {@code PhantomAutoHuntingZones} is enabled. This runs AFTER the authored file, so hand-authored
	 * buddies, regulars, and crafted friends are parsed first and are never overwritten - the generated set only
	 * adds plain field-hunter zones. Off by default: with the toggle disabled (or the file absent) behavior is
	 * exactly the authored-only set. Uses the same on-demand parse path, so a world-wide generated set is idle-cheap.
	 */
	void parseGeneratedHuntingZones()
	{
		if (!FakePlayersConfig.FAKE_PLAYER_AUTO_HUNTING_ZONES)
		{
			return;
		}
		final File generated = new File(".", "data/PhantomPopulations.generated.xml");
		if (!generated.exists())
		{
			LOGGER.info(_mgr.getClass().getSimpleName() + ": PhantomAutoHuntingZones is enabled but data/PhantomPopulations.generated.xml is missing - run tools/build_populations.py to generate it.");
			return;
		}
		final int before = _mgr._populations.size();
		_mgr.parseFile(generated);
		LOGGER.info(_mgr.getClass().getSimpleName() + ": PhantomAutoHuntingZones: +" + (_mgr._populations.size() - before) + " auto-generated hunting zone(s) from PhantomPopulations.generated.xml.");
	}

	/**
	 * Activates populations a real player has approached and despawns those everyone has left (after a grace
	 * delay). Called every supervisor tick so phantoms exist only around the player(s).
	 */
	void updatePopulations(List<Player> observers, long now)
	{
		for (Population population : _mgr._populations)
		{
			if (population.count <= 0)
			{
				continue;
			}
			if (isAnyoneNear(population, observers))
			{
				population.emptySince = 0;
				if (!population.active)
				{
					activate(population);
				}
			}
			else if (population.active)
			{
				if (population.emptySince == 0)
				{
					population.emptySince = now;
				}
				else if ((now - population.emptySince) >= DEACTIVATE_DELAY)
				{
					deactivate(population);
				}
			}
		}
	}

	/** @return {@code true} if any real player is within {@link PhantomManager#ACTIVATION_MARGIN} of a population's area. */
	private static boolean isAnyoneNear(Population population, List<Player> observers)
	{
		final long range = (long) population.radius + ACTIVATION_MARGIN;
		final long rangeSq = range * range;
		for (Player observer : observers)
		{
			final long dx = observer.getX() - population.center.getX();
			final long dy = observer.getY() - population.center.getY();
			if (((dx * dx) + (dy * dy)) <= rangeSq)
			{
				return true;
			}
		}
		return false;
	}

	/** Spawns a population's phantoms (staggered to spread the cost) when a player first enters its area. */
	private void activate(Population population)
	{
		population.active = true;
		population.emptySince = 0;
		if (!AutoPlayConfig.ENABLE_AUTO_PLAY)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": EnableAutoPlay is false in config/Custom/AutoPlay.ini - phantoms in '" + population.name + "' will not hunt.");
		}
		// A buddy that stayed alive on grace (followed its owner away and came back) is already counted: only
		// top the group back up to its count, so we don't stack a second buddy on the lingering one.
		int alive = 0;
		for (PhantomData data : _mgr._phantoms.values())
		{
			if (data.population == population)
			{
				alive++;
			}
		}
		final int toSpawn = population.count - alive;
		if (toSpawn <= 0)
		{
			return;
		}
		LOGGER.info(_mgr.getClass().getSimpleName() + ": Activating population '" + population.name + "' (" + toSpawn + " phantoms).");
		for (int i = 0; i < toSpawn; i++)
		{
			ThreadPool.schedule(() ->
			{
				// A quick in-and-out could have deactivated it before this staggered spawn fires.
				if (population.active)
				{
					deployOne(population);
				}
			}, i * SPAWN_STAGGER);
		}
	}

	/** Despawns all of a population's phantoms (deleting their DB rows) once everyone has left its area. */
	void deactivate(Population population)
	{
		population.active = false;
		population.emptySince = 0;
		int removed = 0;
		for (PhantomData data : new ArrayList<>(_mgr._phantoms.values()))
		{
			if (data.population == population)
			{
				// A buddy that is partied/claimed by a player gets a grace period: it stays alive even though the
				// town it idled in is now empty (the player may have teleported it out to a hunting zone). The
				// PhantomBuddyManager despawns it when the party disbands, the owner logs off, or grace runs out,
				// and activate()'s top-up counts it so re-entering the town won't stack a second buddy on it. We
				// leave the population deactivated regardless, so we don't re-run this every tick (which spammed
				// the log with "despawned 0").
				if (data.role.isBuddy() && data.buddyEngaged)
				{
					continue;
				}
				_mgr.despawn(data);
				removed++;
			}
		}
		LOGGER.info(_mgr.getClass().getSimpleName() + ": Deactivated population '" + population.name + "' (despawned " + removed + ").");
	}

	/** Spawns one phantom into a population: rolls a scattered location and a level in the group's range. */
	boolean deployOne(Population population)
	{
		final Location location = rollLocation(population);
		if (location == null)
		{
			return false;
		}
		// Rnd.get(origin, bound) is inclusive on both ends.
		final int level = Rnd.get(population.minLevel, population.maxLevel);
		return _mgr.createAndSpawn(location, level, population) != null;
	}

	/** Picks a geodata-valid, ground-snapped spawn point inside a population's circle or polygon. */
	Location rollLocation(Population population)
	{
		Location fallback = null;
		for (int attempt = 0; attempt < 15; attempt++)
		{
			final int x;
			final int y;
			if (population.polygon.size() >= 3)
			{
				final Location point = randomPointInPolygon(population);
				x = point.getX();
				y = point.getY();
			}
			else
			{
				// sqrt() spreads points evenly across the disc area instead of bunching them near the center.
				final double angle = Rnd.nextDouble() * 2 * Math.PI;
				final int distance = (int) (population.radius * Math.sqrt(Rnd.nextDouble()));
				x = population.center.getX() + (int) (Math.cos(angle) * distance);
				y = population.center.getY() + (int) (Math.sin(angle) * distance);
			}
			final Location valid = GeoEngine.getInstance().getValidLocation(population.center, new Location(x, y, population.center.getZ()));
			final int groundZ = GeoEngine.getInstance().getHeight(valid.getX(), valid.getY(), valid.getZ());
			final Location candidate = new Location(valid.getX(), valid.getY(), groundZ);
			fallback = candidate;
			if (isClearOfOtherPhantoms(candidate))
			{
				return candidate;
			}
		}
		return fallback; // gave up finding a clear spot; place anyway
	}

	/** @return {@code true} if no live phantom is within {@link PhantomManager#MIN_SEPARATION} of the spot. */
	private boolean isClearOfOtherPhantoms(Location loc)
	{
		for (PhantomData data : _mgr._phantoms.values())
		{
			final Player other = data.player;
			if ((other == null) || other.isDead())
			{
				continue;
			}
			final double dx = other.getX() - loc.getX();
			final double dy = other.getY() - loc.getY();
			if (((dx * dx) + (dy * dy)) < (MIN_SEPARATION * MIN_SEPARATION))
			{
				return false;
			}
		}
		return true;
	}

	private static Location randomPointInPolygon(Population population)
	{
		int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE;
		for (Location v : population.polygon)
		{
			minX = Math.min(minX, v.getX());
			maxX = Math.max(maxX, v.getX());
			minY = Math.min(minY, v.getY());
			maxY = Math.max(maxY, v.getY());
		}
		for (int i = 0; i < 30; i++)
		{
			final int rx = Rnd.get(minX, maxX);
			final int ry = Rnd.get(minY, maxY);
			if (isInPolygon(rx, ry, population.polygon))
			{
				return new Location(rx, ry, population.center.getZ());
			}
		}
		return population.center;
	}

	private static boolean isInPolygon(int px, int py, List<Location> poly)
	{
		boolean inside = false;
		for (int i = 0, j = poly.size() - 1; i < poly.size(); j = i++)
		{
			final int xi = poly.get(i).getX(), yi = poly.get(i).getY();
			final int xj = poly.get(j).getX(), yj = poly.get(j).getY();
			if (((yi > py) != (yj > py)) && (px < ((double) (xj - xi) * (py - yi) / (yj - yi)) + xi))
			{
				inside = !inside;
			}
		}
		return inside;
	}

	/**
	 * Auto-generates {@code population.regularCount} stable regular identities and appends them to the
	 * population's roster (alongside any hand-authored ones). Each slot is built from a seed derived from the
	 * population name + slot index, so the same slot yields the same name/appearance/class on every restart -
	 * no manual authoring needed. Reuses the shared name pools and mage/fighter class pools so auto-regulars
	 * blend in with the rest of the crowd. Buddies keep their role class at spawn; the generated classId is
	 * simply ignored there.
	 * @param population the group to populate (no-op if regularCount <= 0)
	 */
	void generateAutoRegulars(Population population)
	{
		final int wanted = Math.min(population.regularCount, MAX_AUTO_REGULARS);
		for (int i = 0; i < wanted; i++)
		{
			// Deterministic per (population, slot): a stable seed so the identity is identical across restarts.
			final Random rng = new Random((((long) population.name.hashCode()) << 20) ^ ((i + 1) * 0x9E3779B97F4A7C15L));
			final Regular regular = new Regular();
			regular.name = FakePlayerAppearanceFactory.generateName(rng);
			final boolean mage = rng.nextInt(100) < MAGE_CHANCE;
			final int[] pool = mage ? MAGE_CLASS_POOL : FIGHTER_CLASS_POOL;
			regular.classId = pool[rng.nextInt(pool.length)];
			// Orc (44) / Dwarf (53) bodies skew male, like the appearance factory and the random spawn path.
			regular.female = ((regular.classId == 44) || (regular.classId == 53)) ? (rng.nextInt(100) < 30) : rng.nextBoolean();
			regular.face = (byte) rng.nextInt(3); // 0-2
			regular.hairColor = (byte) rng.nextInt(4); // 0-3
			regular.hairStyle = (byte) rng.nextInt(3); // 0-2
			population.regulars.add(regular);
		}
	}

	/**
	 * Rolls whether this spawn should use one of the population's fixed regular identities, and if so picks one
	 * that isn't already standing in the world (so the same regular never appears twice at once).
	 * @param population the owning group (null for ad-hoc/admin/recruit spawns, which never use regulars)
	 * @return a free regular to spawn as, or {@code null} to spawn a fresh random identity
	 */
	Regular pickRegular(Population population)
	{
		if ((population == null) || population.regulars.isEmpty() || (Rnd.get(100) >= population.regularChance))
		{
			return null;
		}

		// Exclude regulars already spawned (a phantom carrying that exact name). Player.create would also reject a
		// duplicate name, but filtering first lets us pick another free regular instead of failing the spawn.
		final List<Regular> free = new ArrayList<>(population.regulars);
		for (PhantomData data : _mgr._phantoms.values())
		{
			final String live = data.player.getName();
			free.removeIf(regular -> regular.name.equalsIgnoreCase(live));
		}
		return free.isEmpty() ? null : free.get(Rnd.get(free.size()));
	}

	/**
	 * Looks up the charId of an already-persisted regular by name, scoped to the {@link PhantomManager#ACCOUNT_NAME_REGULAR}
	 * account so a real player who happens to share the name is never matched.
	 * @return the stored charId, or 0 if this regular has no persisted row yet
	 */
	int findRegularCharId(String name)
	{
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT charId FROM characters WHERE char_name=? AND account_name=?"))
		{
			ps.setString(1, name);
			ps.setString(2, ACCOUNT_NAME_REGULAR);
			try (ResultSet rs = ps.executeQuery())
			{
				if (rs.next())
				{
					return rs.getInt("charId");
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to look up persisted regular '" + name + "': " + e.getMessage());
		}
		return 0;
	}

	/**
	 * Deletes every leftover {@code account_name='phantom'} character row (and its cascade of item/skill/quest/
	 * etc. rows, via {@link GameClient#deleteCharByObjId(int)}) that a previous unclean shutdown left behind.
	 * Runs once at boot from {@link PhantomManager#load()}, before any phantom is spawned, so it only ever removes orphans -
	 * never a live phantom. Same net effect as despawn(), but for whatever survived a hard kill.
	 */
	void sweepOrphanedPhantoms()
	{
		final List<Integer> orphanIds = new ArrayList<>();
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT charId FROM characters WHERE account_name=?"))
		{
			ps.setString(1, ACCOUNT_NAME);
			try (ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					orphanIds.add(rs.getInt("charId"));
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to scan for orphaned phantom rows: " + e.getMessage());
			return;
		}

		for (int objectId : orphanIds)
		{
			try
			{
				GameClient.deleteCharByObjId(objectId);
			}
			catch (Exception e)
			{
				LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to delete orphaned phantom row " + objectId + ": " + e.getMessage());
			}
		}

		if (!orphanIds.isEmpty())
		{
			LOGGER.info(_mgr.getClass().getSimpleName() + ": Swept " + orphanIds.size() + " orphaned phantom character row(s) left by a previous unclean shutdown.");
		}

		// Second pass: regulars nobody is friends with anymore. A phantom is promoted to the regular account
		// the moment it is befriended; if the player later friend-deletes it (stock RequestFriendDel removes
		// both character_friends directions), its row would otherwise linger forever. XML/auto regulars are
		// recreated deterministically from their seed on next spawn, so sweeping an unbefriended row loses
		// nothing but a stale charId nobody references.
		final List<Integer> friendless = new ArrayList<>();
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement ps = con.prepareStatement("SELECT charId FROM characters WHERE account_name=? AND NOT EXISTS (SELECT 1 FROM character_friends WHERE friendId = characters.charId)"))
		{
			ps.setString(1, ACCOUNT_NAME_REGULAR);
			try (ResultSet rs = ps.executeQuery())
			{
				while (rs.next())
				{
					friendless.add(rs.getInt("charId"));
				}
			}
		}
		catch (Exception e)
		{
			LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to scan for friendless regular rows: " + e.getMessage());
			return;
		}
		for (int objectId : friendless)
		{
			try
			{
				GameClient.deleteCharByObjId(objectId);
			}
			catch (Exception e)
			{
				LOGGER.warning(_mgr.getClass().getSimpleName() + ": Failed to delete friendless regular row " + objectId + ": " + e.getMessage());
			}
		}
		if (!friendless.isEmpty())
		{
			LOGGER.info(_mgr.getClass().getSimpleName() + ": Swept " + friendless.size() + " regular row(s) no longer referenced by any friendship.");
		}
	}

	/**
	 * A unique, pronounceable character name (reuses the NPC name generator), checked against the DB and against the
	 * living bots, whose cold rows have no character in the DB: a recruit sharing a living bot's name had its invites
	 * answered by the living bot (FPC-307).
	 */
	/** Takes a character that failed to spawn back out of the phantom list, the world and the database. */
	void discardHalfMade(Player phantom)
	{
		if (phantom == null)
		{
			return;
		}
		_mgr._phantoms.remove(phantom.getObjectId());
		try
		{
			phantom.deleteMe();
		}
		catch (Exception ignored)
		{
			// best effort; the row delete below is what matters
		}
		GameClient.deleteCharByObjId(phantom.getObjectId());
	}

	String nextName()
	{
		for (int attempt = 0; attempt < 50; attempt++)
		{
			final String name = FakePlayerAppearanceFactory.generateName();
			if (!nameTaken(name))
			{
				return name;
			}
		}
		// Extremely unlikely fallback.
		String name;
		do
		{
			name = "Phantom" + Rnd.get(100000);
		}
		while (nameTaken(name));
		return name;
	}

	static boolean nameTaken(String name)
	{
		return CharInfoTable.getInstance().doesCharNameExist(name) || LivingPopulationManager.getInstance().hasBotNamed(name);
	}
}
