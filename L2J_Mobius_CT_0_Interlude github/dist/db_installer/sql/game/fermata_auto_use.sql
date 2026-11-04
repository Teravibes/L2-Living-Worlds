-- Fermata automatic use: one Base64 snapshot of the eight slots per character.
CREATE TABLE IF NOT EXISTS `fermata_auto_use` (
  `charId` INT UNSIGNED NOT NULL,
  `preferences` VARCHAR(255) NOT NULL,
  PRIMARY KEY (`charId`)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
