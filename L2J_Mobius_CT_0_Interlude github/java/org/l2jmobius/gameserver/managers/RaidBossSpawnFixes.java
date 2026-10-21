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
package org.l2jmobius.gameserver.managers;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.util.List;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;

/**
 * One-off raid boss spawn fixes for databases installed before the fix shipped. Raid bosses spawn from the raidboss_spawnlist table, which the installer
 * fills only once, so a patched server never sees corrected rows in game/raidboss_spawnlist.sql. This applies them at startup, once per database.
 * <ul>
 * <li>A boss is moved only while it still stands on the old, wrong spot, so a spot an admin changed on purpose is kept.</li>
 * <li>A missing boss is added, an existing row is never replaced.</li>
 * <li>Nothing is deleted, and kill timers are not touched.</li>
 * </ul>
 * The same changes ship as db_installer/sql/raidboss_spawnlist_fix_2026-10.sql for running by hand.
 */
public final class RaidBossSpawnFixes
{
	private static final Logger LOGGER = Logger.getLogger(RaidBossSpawnFixes.class.getName());
	
	/** The global variable that records the fix ran on this database. */
	private static final String APPLIED_VAR = "RaidBossSpawnFix_2026_10";
	
	private record Move(int bossId, int oldX, int oldY, int oldZ, int x, int y, int z)
	{
	}
	
	private record Add(int bossId, int x, int y, int z, int hp, int mp)
	{
	}
	
	// Upstream L2J Mobius 9fb01cb205: raid boss spawn locations corrected and missing raid bosses added.
	private static final List<Move> MOVES = List.of( //
		new Move(25064, 96891, 93825, -3720, 92511, 84868, -3576), // Wizard Of Storm Teruk (40)
		new Move(25115, 125789, 207644, -3752, 93907, 197640, -3752), // Icarus Sample 1 (40)
		new Move(25159, 124984, 86400, -3625, 124984, 43200, -3625), // Paniel The Unicorn (54)
		new Move(25188, 127544, 215264, -2960, 88102, 176262, -3552)); // Apepi (30)
	
	private static final List<Add> ADDS = List.of( //
		new Add(25273, 23800, 119500, -8976, 507285, 2104), // Carnamakos (50)
		new Add(29056, 102800, -126000, -2848, 79150, 1037), // Ice Fairy Sirra (60)
		new Add(29060, 106000, -128000, -3000, 1566263, 9999)); // Captain Of The Ice Queen's Royal Guard (59)
	
	private RaidBossSpawnFixes()
	{
	}
	
	/**
	 * Applies the fixes once per database. A failure is logged and the server starts with the table as it was; the next start tries again.
	 */
	public static void apply()
	{
		final GlobalVariablesManager variables = GlobalVariablesManager.getInstance();
		if (variables.getBoolean(APPLIED_VAR, false))
		{
			return;
		}
		
		int moved = 0;
		int added = 0;
		try (Connection con = DatabaseFactory.getConnection();
			PreparedStatement move = con.prepareStatement("UPDATE raidboss_spawnlist SET loc_x=?, loc_y=?, loc_z=? WHERE boss_id=? AND loc_x=? AND loc_y=? AND loc_z=?");
			PreparedStatement add = con.prepareStatement("INSERT IGNORE INTO raidboss_spawnlist (boss_id,loc_x,loc_y,loc_z,heading,respawn_delay,respawn_random,currentHp,currentMp) VALUES (?,?,?,?,0,129600,86400,?,?)");
			PreparedStatement mark = con.prepareStatement("REPLACE INTO global_variables (var, value) VALUES (?, ?)"))
		{
			for (Move m : MOVES)
			{
				move.setInt(1, m.x());
				move.setInt(2, m.y());
				move.setInt(3, m.z());
				move.setInt(4, m.bossId());
				move.setInt(5, m.oldX());
				move.setInt(6, m.oldY());
				move.setInt(7, m.oldZ());
				moved += move.executeUpdate();
			}
			
			for (Add a : ADDS)
			{
				add.setInt(1, a.bossId());
				add.setInt(2, a.x());
				add.setInt(3, a.y());
				add.setInt(4, a.z());
				add.setInt(5, a.hp());
				add.setInt(6, a.mp());
				added += add.executeUpdate();
			}
			
			// Stored now as well, not only at shutdown, so a crash does not run the fix again.
			mark.setString(1, APPLIED_VAR);
			mark.setString(2, "true");
			mark.executeUpdate();
		}
		catch (SQLException e)
		{
			LOGGER.warning(RaidBossSpawnFixes.class.getSimpleName() + ": Could not apply the raid boss spawn fix, the table is left as it was: " + e.getMessage());
			return;
		}
		
		variables.set(APPLIED_VAR, true);
		LOGGER.info(RaidBossSpawnFixes.class.getSimpleName() + ": Raid boss spawn fix applied: " + moved + " moved, " + added + " added.");
	}
}
