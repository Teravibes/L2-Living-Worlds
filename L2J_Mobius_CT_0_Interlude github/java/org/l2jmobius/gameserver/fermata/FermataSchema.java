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
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the GNU
 * General Public License for more details.
 * 
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <http://www.gnu.org/licenses/>.
 */
package org.l2jmobius.gameserver.fermata;

import java.sql.Connection;
import java.sql.Statement;
import java.util.logging.Level;
import java.util.logging.Logger;

import org.l2jmobius.commons.database.DatabaseFactory;

/**
 * Living Worlds: creates the Fermata tables at startup, so a server that updates through the launcher needs no manual SQL step.<br>
 * The statements match dist/db_installer/sql/game/fermata_*.sql. CREATE TABLE IF NOT EXISTS never touches a table that exists.
 */
public final class FermataSchema
{
	private static final Logger LOGGER = Logger.getLogger(FermataSchema.class.getName());
	
	private static final String[] STATEMENTS =
	{
		"CREATE TABLE IF NOT EXISTS `fermata_auto_use` ( " +
		"`charId` INT UNSIGNED NOT NULL, " +
		"`preferences` VARCHAR(255) NOT NULL, " +
		"PRIMARY KEY (`charId`) " +
		") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci",
		"CREATE TABLE IF NOT EXISTS `companion_tamers` ( " +
		"`char_id` INT UNSIGNED NOT NULL, " +
		"`granted` TINYINT(1) NOT NULL DEFAULT 0, " +
		"`updated_at` TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP, " +
		"PRIMARY KEY (`char_id`) " +
		") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4",
		"CREATE TABLE IF NOT EXISTS `companion_roster` ( " +
		"`capture_id` INT UNSIGNED NOT NULL, " +
		"`char_id` INT UNSIGNED NOT NULL, " +
		"`slot` TINYINT NOT NULL, " +
		"`state` TINYINT NOT NULL, " +
		"`wild_npc_id` INT UNSIGNED NOT NULL, " +
		"`companion_npc_id` INT UNSIGNED NOT NULL, " +
		"`family_id` SMALLINT NOT NULL, " +
		"`name` VARCHAR(48) NOT NULL, " +
		"`level` SMALLINT NOT NULL, " +
		"`exp` BIGINT NOT NULL DEFAULT 0, " +
		"`sp` INT NOT NULL DEFAULT 0, " +
		"`cur_hp` DOUBLE NOT NULL DEFAULT 0, " +
		"`cur_mp` DOUBLE NOT NULL DEFAULT 0, " +
		"`fed` INT NOT NULL DEFAULT 0, " +
		"`roll_hp` SMALLINT NOT NULL DEFAULT 0, " +
		"`roll_patk` SMALLINT NOT NULL DEFAULT 0, " +
		"`roll_pdef` SMALLINT NOT NULL DEFAULT 0, " +
		"`roll_matk` SMALLINT NOT NULL DEFAULT 0, " +
		"`roll_mdef` SMALLINT NOT NULL DEFAULT 0, " +
		"`roll_speed` SMALLINT NOT NULL DEFAULT 0, " +
		"`trait_mask` SMALLINT NOT NULL DEFAULT 0, " +
		"`region_id` SMALLINT NOT NULL DEFAULT 0, " +
		"`captured_at` BIGINT NOT NULL, " +
		"`wounded_until` BIGINT NOT NULL DEFAULT 0, " +
		"`cooldowns` VARCHAR(255) NOT NULL DEFAULT '', " +
		"`revision` BIGINT NOT NULL DEFAULT 1, " +
		"`balance_version` INT NOT NULL DEFAULT 1, " +
		"`live_slot` TINYINT GENERATED ALWAYS AS (IF(`state` = 5, NULL, `slot`)) VIRTUAL, " +
		"PRIMARY KEY (`capture_id`), " +
		"UNIQUE KEY `companion_roster_live_slot` (`char_id`, `live_slot`), " +
		"KEY `companion_roster_char` (`char_id`) " +
		") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4",
		"CREATE TABLE IF NOT EXISTS `warehouse_organization` ( " +
		"`kind` TINYINT UNSIGNED NOT NULL, " +
		"`owner_id` INT UNSIGNED NOT NULL, " +
		"`revision` BIGINT UNSIGNED NOT NULL DEFAULT 1, " +
		"PRIMARY KEY (`kind`,`owner_id`) " +
		") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci",
		"CREATE TABLE IF NOT EXISTS `warehouse_tabs` ( " +
		"`tab_id` INT UNSIGNED NOT NULL AUTO_INCREMENT, " +
		"`kind` TINYINT UNSIGNED NOT NULL, " +
		"`owner_id` INT UNSIGNED NOT NULL, " +
		"`name` VARCHAR(32) NOT NULL, " +
		"`position` SMALLINT UNSIGNED NOT NULL, " +
		"PRIMARY KEY (`tab_id`), " +
		"UNIQUE KEY `warehouse_tabs_identity` (`kind`,`owner_id`,`tab_id`), " +
		"UNIQUE KEY `warehouse_tabs_position` (`kind`,`owner_id`,`position`), " +
		"CONSTRAINT `warehouse_tabs_owner` FOREIGN KEY (`kind`,`owner_id`) REFERENCES `warehouse_organization` (`kind`,`owner_id`) ON DELETE CASCADE " +
		") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci",
		"CREATE TABLE IF NOT EXISTS `warehouse_assignments` ( " +
		"`kind` TINYINT UNSIGNED NOT NULL, " +
		"`owner_id` INT UNSIGNED NOT NULL, " +
		"`key_kind` TINYINT UNSIGNED NOT NULL, " +
		"`item_key` INT UNSIGNED NOT NULL, " +
		"`tab_id` INT UNSIGNED NOT NULL, " +
		"PRIMARY KEY (`kind`,`owner_id`,`key_kind`,`item_key`), " +
		"KEY `warehouse_assignments_tab` (`kind`,`owner_id`,`tab_id`), " +
		"CONSTRAINT `warehouse_assignments_tab` FOREIGN KEY (`kind`,`owner_id`,`tab_id`) REFERENCES `warehouse_tabs` (`kind`,`owner_id`,`tab_id`) ON DELETE CASCADE " +
		") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci",
		"CREATE TABLE IF NOT EXISTS `warehouse_activity` ( " +
		"`activity_id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT, " +
		"`transaction_id` CHAR(36) NOT NULL, " +
		"`line` INT UNSIGNED NOT NULL, " +
		"`clan_id` INT UNSIGNED NOT NULL, " +
		"`player_id` INT UNSIGNED NOT NULL, " +
		"`player_name` VARCHAR(32) NOT NULL, " +
		"`item_id` INT UNSIGNED NOT NULL, " +
		"`item_name` VARCHAR(256) NOT NULL, " +
		"`quantity` BIGINT UNSIGNED NOT NULL, " +
		"`direction` TINYINT UNSIGNED NOT NULL, " +
		"`occurred_at` BIGINT UNSIGNED NOT NULL, " +
		"PRIMARY KEY (`activity_id`), " +
		"UNIQUE KEY `warehouse_activity_line` (`transaction_id`,`line`), " +
		"KEY `warehouse_activity_clan_cursor` (`clan_id`,`activity_id`), " +
		"KEY `warehouse_activity_retention` (`occurred_at`,`activity_id`) " +
		") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci"
	};
	
	private FermataSchema()
	{
	}
	
	public static void ensure()
	{
		try (Connection con = DatabaseFactory.getConnection();
			Statement st = con.createStatement())
		{
			for (String sql : STATEMENTS)
			{
				st.execute(sql);
			}
		}
		catch (Exception e)
		{
			LOGGER.log(Level.WARNING, "FermataSchema: could not create the Fermata tables. Run dist/db_installer/sql/game/fermata_*.sql by hand.", e);
		}
	}
}
