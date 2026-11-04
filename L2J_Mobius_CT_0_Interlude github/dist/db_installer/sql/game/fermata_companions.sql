-- Fermata beast taming: the Animal Tamer grant and the bound companion roster.
-- A companion's identity is its capture_id, allocated from the object id pool. It is never an item.
-- States: 0 stored, 1 active, 2 wounded, 3 withdrawn, 4 dormant, 5 released (permanent tombstone). The server persists 0, 2, 3 and 5.
-- Every update is revision guarded so a late autosave can never resurrect a released companion; a release is a tombstone, never a DELETE.
CREATE TABLE IF NOT EXISTS `companion_tamers` (
  `char_id` INT UNSIGNED NOT NULL,
  `granted` TINYINT(1) NOT NULL DEFAULT 0,
  `updated_at` TIMESTAMP NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,
  PRIMARY KEY (`char_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS `companion_roster` (
  `capture_id` INT UNSIGNED NOT NULL,
  `char_id` INT UNSIGNED NOT NULL,
  `slot` TINYINT NOT NULL,
  `state` TINYINT NOT NULL,
  `wild_npc_id` INT UNSIGNED NOT NULL,
  `companion_npc_id` INT UNSIGNED NOT NULL,
  `family_id` SMALLINT NOT NULL,
  `name` VARCHAR(48) NOT NULL,
  `level` SMALLINT NOT NULL,
  `exp` BIGINT NOT NULL DEFAULT 0,
  `sp` INT NOT NULL DEFAULT 0,
  `cur_hp` DOUBLE NOT NULL DEFAULT 0,
  `cur_mp` DOUBLE NOT NULL DEFAULT 0,
  `fed` INT NOT NULL DEFAULT 0,
  `roll_hp` SMALLINT NOT NULL DEFAULT 0,
  `roll_patk` SMALLINT NOT NULL DEFAULT 0,
  `roll_pdef` SMALLINT NOT NULL DEFAULT 0,
  `roll_matk` SMALLINT NOT NULL DEFAULT 0,
  `roll_mdef` SMALLINT NOT NULL DEFAULT 0,
  `roll_speed` SMALLINT NOT NULL DEFAULT 0,
  `trait_mask` SMALLINT NOT NULL DEFAULT 0,
  `region_id` SMALLINT NOT NULL DEFAULT 0,
  `captured_at` BIGINT NOT NULL,
  `wounded_until` BIGINT NOT NULL DEFAULT 0,
  `cooldowns` VARCHAR(255) NOT NULL DEFAULT '',
  `revision` BIGINT NOT NULL DEFAULT 1,
  `balance_version` INT NOT NULL DEFAULT 1,
  -- At most one live row per character and slot; a released row keeps its capture id but leaves its slot.
  `live_slot` TINYINT GENERATED ALWAYS AS (IF(`state` = 5, NULL, `slot`)) VIRTUAL,
  PRIMARY KEY (`capture_id`),
  UNIQUE KEY `companion_roster_live_slot` (`char_id`, `live_slot`),
  KEY `companion_roster_char` (`char_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
