-- Fermata warehouse organization: tabs, assignments and clan history. Creating these tables creates no history.
-- position has no range check: reordering moves rows to 100..119 for a moment, because InnoDB has no deferred unique key.
CREATE TABLE IF NOT EXISTS `warehouse_organization` (
  `kind` TINYINT UNSIGNED NOT NULL, -- 1 personal, 2 clan
  `owner_id` INT UNSIGNED NOT NULL,
  `revision` BIGINT UNSIGNED NOT NULL DEFAULT 1,
  PRIMARY KEY (`kind`,`owner_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `warehouse_tabs` (
  `tab_id` INT UNSIGNED NOT NULL AUTO_INCREMENT,
  `kind` TINYINT UNSIGNED NOT NULL,
  `owner_id` INT UNSIGNED NOT NULL,
  `name` VARCHAR(32) NOT NULL,
  `position` SMALLINT UNSIGNED NOT NULL,
  PRIMARY KEY (`tab_id`),
  UNIQUE KEY `warehouse_tabs_identity` (`kind`,`owner_id`,`tab_id`),
  UNIQUE KEY `warehouse_tabs_position` (`kind`,`owner_id`,`position`),
  CONSTRAINT `warehouse_tabs_owner` FOREIGN KEY (`kind`,`owner_id`) REFERENCES `warehouse_organization` (`kind`,`owner_id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `warehouse_assignments` (
  `kind` TINYINT UNSIGNED NOT NULL,
  `owner_id` INT UNSIGNED NOT NULL,
  `key_kind` TINYINT UNSIGNED NOT NULL, -- 0 stack template, 1 concrete equipment object
  `item_key` INT UNSIGNED NOT NULL,
  `tab_id` INT UNSIGNED NOT NULL,
  PRIMARY KEY (`kind`,`owner_id`,`key_kind`,`item_key`),
  KEY `warehouse_assignments_tab` (`kind`,`owner_id`,`tab_id`),
  CONSTRAINT `warehouse_assignments_tab` FOREIGN KEY (`kind`,`owner_id`,`tab_id`) REFERENCES `warehouse_tabs` (`kind`,`owner_id`,`tab_id`) ON DELETE CASCADE
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;

CREATE TABLE IF NOT EXISTS `warehouse_activity` (
  `activity_id` BIGINT UNSIGNED NOT NULL AUTO_INCREMENT,
  `transaction_id` CHAR(36) NOT NULL,
  `line` INT UNSIGNED NOT NULL,
  `clan_id` INT UNSIGNED NOT NULL,
  `player_id` INT UNSIGNED NOT NULL,
  `player_name` VARCHAR(32) NOT NULL,
  `item_id` INT UNSIGNED NOT NULL,
  `item_name` VARCHAR(256) NOT NULL,
  `quantity` BIGINT UNSIGNED NOT NULL,
  `direction` TINYINT UNSIGNED NOT NULL, -- 0 deposit, 1 withdrawal
  `occurred_at` BIGINT UNSIGNED NOT NULL, -- epoch milliseconds
  PRIMARY KEY (`activity_id`),
  UNIQUE KEY `warehouse_activity_line` (`transaction_id`,`line`),
  KEY `warehouse_activity_clan_cursor` (`clan_id`,`activity_id`),
  KEY `warehouse_activity_retention` (`occurred_at`,`activity_id`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
