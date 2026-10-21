-- One-off update for an EXISTING database: raid boss spawn locations from upstream L2J Mobius 9fb01cb205
-- (a fresh install already gets them from game/raidboss_spawnlist.sql). Safe to run more than once.
-- Run with the game server stopped. Bosses already spawned move on their next spawn.
-- The game server applies the same fix by itself once per database (RaidBossSpawnFixes), so running this by hand is optional.
-- A boss is moved only while it still stands on its old spot, so a spot changed on purpose is kept.

UPDATE `raidboss_spawnlist` SET `loc_x`=92511, `loc_y`=84868, `loc_z`=-3576 WHERE `boss_id`=25064 AND `loc_x`=96891 AND `loc_y`=93825 AND `loc_z`=-3720; -- Wizard Of Storm Teruk (40)
UPDATE `raidboss_spawnlist` SET `loc_x`=93907, `loc_y`=197640, `loc_z`=-3752 WHERE `boss_id`=25115 AND `loc_x`=125789 AND `loc_y`=207644 AND `loc_z`=-3752; -- Icarus Sample 1 (40)
UPDATE `raidboss_spawnlist` SET `loc_x`=124984, `loc_y`=43200, `loc_z`=-3625 WHERE `boss_id`=25159 AND `loc_x`=124984 AND `loc_y`=86400 AND `loc_z`=-3625; -- Paniel The Unicorn (54)
UPDATE `raidboss_spawnlist` SET `loc_x`=88102, `loc_y`=176262, `loc_z`=-3552 WHERE `boss_id`=25188 AND `loc_x`=127544 AND `loc_y`=215264 AND `loc_z`=-2960; -- Apepi (30)

INSERT IGNORE INTO `raidboss_spawnlist` (`boss_id`,`loc_x`,`loc_y`,`loc_z`,`heading`,`respawn_delay`,`respawn_random`,`currentHp`,`currentMp`) VALUES
(25273,23800,119500,-8976,0,129600,86400,507285,2104), -- Carnamakos (50)
(29056,102800,-126000,-2848,0,129600,86400,79150,1037), -- Ice Fairy Sirra (60)
(29060,106000,-128000,-3000,0,129600,86400,1566263,9999); -- Captain Of The Ice Queen's Royal Guard (59)
