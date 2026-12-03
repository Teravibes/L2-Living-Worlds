# Spawns and teleports: findings ledger

Run: `python3 -I tools/data_validators/run.py --only spawns` (about 12 s, 415 hits before grouping). Paths under `dist/game/data/spawns/` unless stated. "delta" = data z minus the nearest geodata layer at that x/y.

## Groups

### 1. SPAWN_Z_SNAP_SQUARED: the 300-unit ground snap is 17 units (1 hit)
- `java/org/l2jmobius/gameserver/model/spawns/Spawn.java:552-554`
- Wrong: the comment says "Do not correct Z distances greater than 300" but the call is `LocationUtil.calculateDistance(x, y, z, x, y, geoZ, true, true) < 300` and the last `true` asks for the SQUARED distance (`util/LocationUtil.java:146-149` returns the sum of squares). A monster is snapped to the ground only when it is within 17.3 units of it.
- Evidence: 1274 monster point spawns in the data have geodata ground 18 to 299 units from their z. They keep the data z instead of the ground (the intended behaviour reads as: snap anything within 300).
- Verdict: **REAL BUG** (code contradicts its own comment). Possibly the same in upstream L2J Mobius; check upstream before changing.
- Fix: `calculateDistance(newlocx, newlocy, newlocz, newlocx, newlocy, geoZ, true, false) < 300`. Side effect to review: it moves those 1274 monsters (and raid bosses) onto the geodata ground on every (re)spawn.

### 2. SPAWN_NO_FLOOR: monster z typos (2 hits)
- `Others/17_23.xml`: 6; `Others/18_22.xml`: 69
- Wrong: z is 26280 and 32324 units from the geodata ground (Ol Mahum Guard z -29200 on ground -2920; Vuku Orc Fighter z -35924 on ground -3600). Digit typo (an extra digit).
- Evidence: `Spawn.java:552-554` does not correct a monster this far off, `WorldObject.spawnMe` (`model/WorldObject.java:183-210`) keeps the z, so the monster spawns about 30000 units under the world. The same two typos are already worked around by the bot zone builder (`tools/build_living_zones.py` GEO_LIMIT comment) but not fixed in the spawn files.
- Verdict: **REAL BUG**.
- Fix: set `z="-3600"` on `Others/17_23.xml:6` and `z="-2920"` on `Others/18_22.xml:69` (the geodata ground at those x/y; both cells are single-layer).

### 3. SPAWN_DUPLICATE (4 hits)
- `Rune/StakatoNest.xml:98-99`: two identical lines (same id 22108, x, y, z, heading, respawnDelay). Both entries spawn (`SpawnData.java:628`), so two Female Spiked Stakato stand on one point. Verdict: **REAL BUG** (accidental copy). Fix: delete line 99.
- `Others/18_19.xml:57-58`: Stink Zombie 20046, 6 units apart, different headings. Verdict: **RETAIL?** (retail spawn lists keep such neighbours); not decided.
- `Schuttgart/CryptsOfDiscrace.xml:37-38` and `57-58`: Ghost of a Soldier 22007 at the same x/y with z 82 and 33 apart (stacked floors of the crypt). Verdict: **RETAIL?**; not decided.

### 4. SPAWN_TYPE_SKIPPED: Fenril Hounds never spawn (4 hits)
- `Others/25_14.xml:4-7` (ids 29030, 29033, 29036, 29037).
- Wrong: the NPCs are type RaidBoss, `SpawnData.java:176` skips RaidBoss in a spawn list. Their `raidboss_spawnlist` rows are commented out (`dist/db_installer/sql/game/raidboss_spawnlist.sql:220-223`, "stats to be done") and no script spawns them (grep of `data/scripts`). So the four hounds exist nowhere in game.
- Verdict: **RETAIL?** (consistent loader; retail has them near Valakas).
- Fix if wanted: uncomment the four rows with real HP/MP values in `raidboss_spawnlist.sql` and delete the dead lines, or keep as is.

### 5. SPAWN_NO_FLOOR: Mithril Mines, geodata and data disagree by thousands (66 hits)
- `DwarvenTerritory/MithrilMines.xml`: 11, 15, 26, 51, 73, 74, 95, 96, 121, 124, 126, 139, 140, 141, 143, 144, 150, 152, 158, 159, 166, 190, 207, 212, 221, 222, 223, 229, 233, 238, 239, 250, 277, 278, 282, 283, 286, 287, 317, 327, 328, 330, 347, 348, 357, 361, 372, 382, 383, 384, 385, 408, 421, 443, 444, 445, 446, 460, 471, 484, 485, 496, 505, 508, 510, 513
- Wrong: delta -7864 to 3196; the geodata at these x/y holds layers such as 5592/4232 where the spawn z is about -3600 to 3000. The monsters stay at the data z (`Spawn.java:552-554`).
- Evidence: the mine geodata layers (4232, 2688, 2016, ...) look like a different layout from the spawn z values; which side is right is not decidable from the files. The existing zone tool (`build_living_zones.py` UNDERGROUNDS) shows the same kind of mismatch for other caves.
- Verdict: **RETAIL?** (cannot decide).
- Fix: none until someone compares the mine geometry in the client.

### 6. SPAWN_NO_FLOOR: NPCs far off the geodata (10 hits)
- `DarkElfTerritory/DarkElfVillageNPCs.xml`: 19; `Others/22_14.xml`: 8; `Others/23_15.xml`: 4, 6; `Others/BorderOutpostNPCs.xml`: 8, 9, 10, 11; `Schuttgart/SchuttgartNPCs.xml`: 52, 53
- Wrong: delta -6998 to -324. Dark Elf village Carlon (`30350`) z -4542 against layer 2456 (delta -6998), Holy Grail (32028, 4131 below), Weathermaster (32044, 3884 below) and Mennon (31369, 1776 below) are later-chronicle NPCs; the Border Outpost Frontier Guards (31681) and two Schuttgart merchants are 324 to 408 below a single-layer cell.
- Evidence: NPCs are never snapped (`Spawn.java:550` is monsters only), so they stand at the data z.
- Verdict: **RETAIL?** (Carlon: the data z -4542 matches the Dark Elf village ground of the teleport at `teleporters/town/30006.xml:6` z -4500, so the geodata at that cell looks like the wrong side; not decidable here).

### 7. SPAWN_NO_FLOOR: town NPCs below the only layer of a multilayer cell (39 hits)
- `Aden/AdenNPCs.xml`: 13; `Castles/Goddard.xml`: 11; `ElvenTerritory/ElvenVillageNPCs.xml`: 11, 12, 14, 15; `Giran/GiranNPCs.xml`: 49, 50, 53, 54, 55, 62, 63, 78, 79; `Gludin/GludinVillageNPCs.xml`: 16, 62, 63, 64; `Gludio/GludioNPCs.xml`: 55, 56; `Goddard/GoddardNPCs.xml`: 60, 61, 63, 67, 68, 80, 83, 84; `Innadril/HeineNPCs.xml`: 60, 61, 62; `OrcTerritory/OrcVillageNPCs.xml`: 22, 23; `Oren/OrenNPCs.xml`: 59, 60; `Schuttgart/SchuttgartNPCs.xml`: 46, 47; `TalkingIsland/TalkingIslandNPCs.xml`: 17
- Wrong: delta -774 to -304; these are shop NPCs inside buildings (Giran, Goddard, Gludin, Elven Village, Schuttgart, Oren, Orc Village, ...) whose cell has one layer 300 to 774 above the NPC (the roof or an upper floor).
- Evidence: the NPC stands at the retail z; the geodata cell lacks its floor layer. Nothing moves it.
- Verdict: **RETAIL?** (data matches retail town layouts; geodata gap suspected).

### 8. SPAWN_NO_FLOOR: monsters below the ground by 300 to 3223 (268 hits)
- `Others/17_20.xml`: 44, 45, 46, 47, 87, 88, 89, 90, 92, 155, 174, 206, 208, 210; `Others/17_21.xml`: 112, 182, 183; `Others/17_22.xml`: 27, 34; `Others/18_21.xml`: 26, 27, 49, 68, 83, 85, 115, 119, 135, 138, 141, 165, 166, 168, 169, 182, 207, 212, 220, 232, 235, 255, 311, 313; `Others/18_22.xml`: 15, 16, 31, 32, 36, 64, 112, 134, 160, 187, 206; `Others/18_23.xml`: 204; `Others/18_24.xml`: 24, 46, 72, 91, 116; `Others/19_21.xml`: 20, 248, 251, 256, 257, 288, 289, 290, 292, 329, 330, 331, 366, 370, 371, 406, 407, 426; `Others/19_22.xml`: 26, 27, 79, 88, 111, 112, 113, 117, 121, 122, 123, 124, 125, 183, 221, 234, 260, 275, 320, 338, 341, 342, 345; `Others/19_23.xml`: 12, 14, 19, 24, 25, 30, 31, 33, 34, 36, 37, 38, 39, 40, 41, 45, 46; `Others/19_24.xml`: 31, 53, 54; `Others/21_16.xml`: 15, 17, 20, 21, 22, 26, 29, 31, 32, 34, 35, 36, 37, 39, 41, 43, 49, 53, 54, 59, 68, 70, 97, 98, 100, 104, 107, 115, 117, 119, 122, 125, 132, 133, 188, 226, 257, 260, 270, 277, 306, 315, 337, 338, 340, 342, 344, 351, 380, 381, 391, 393, 396, 398, 400, 404, 424, 439, 448, 449, 471, 474, 478, 482, 483, 489, 490, 491, 493, 495, 496, 497, 498, 499, 505, 508, 512, 529, 532, 533, 535, 540, 569, 570, 571, 572, 576, 578, 582, 583, 589, 590, 591, 612, 644, 645, 646, 647, 648, 654, 655, 657, 662, 666, 683, 686, 705, 711, 712, 717, 718; `Others/23_17.xml`: 8, 10, 11, 13, 21, 23, 26, 37, 39, 43, 45, 46, 47, 48, 51, 52; `Others/23_18.xml`: 4; `Others/23_20.xml`: 4, 7, 9, 30, 84, 109, 110, 112, 113, 135, 159; `Others/24_20.xml`: 65, 85, 117, 300; `Others/25_16.xml`: 19; `Others/25_19.xml`: 6, 36, 43
- Wrong: delta -3223 to -300. The biggest block is `Others/21_16.xml` (111 monsters, Rune surroundings).
- Evidence: not snapped (`Spawn.java:552-554`, and the squared compare of group 1 narrows it further); the monster stands that far under the geodata ground until it moves.
- Verdict: **RETAIL?** (same z values as the upstream datapack; consistent code).

### 9. SPAWN_NO_FLOOR: monsters above the ground by 316 to 792 (14 hits)
- `Others/17_21.xml`: 70, 119, 137; `Others/19_21.xml`: 140, 194, 196, 197, 252, 413; `Others/19_22.xml`: 35; `Others/20_22.xml`: 172, 195; `Others/24_20.xml`: 156, 201
- Verdict: **RETAIL?** (same reasoning as group 8, above the ground instead of under it).

### 10. SPAWN_NO_FLOOR: raid boss table rows above the ground (4 hits)
- `dist/db_installer/sql/game/raidboss_spawnlist.sql`: line 165 (25375 Zombie Lord Farakelsus, z -2772, floor -3192), 212 (25504 Nellis' Vengeful Spirit, z -1100, floor -1504), 217 (25523 Plague Golem, z -3500, floor -3840), 218 (25524 Flamestone Giant, z -4100, floor -4720).
- Wrong: 340 to 620 above the ground; RaidBoss is a Monster class, `Spawn.java:552-554` does not snap beyond 17 units.
- Verdict: **RETAIL?** (upstream rows, consistent code).

### 11. TELEPORT_NO_FLOOR (1 hit)
- `teleporters/chamberlain/35226.xml:12` 'Ancient Battleground' x 118509 y 4779 z -4000, nearest geodata floor -3384 (616 away).
- Evidence: `Creature.java:805` replaces z by `GeoEngine.getHeight`, so a player lands 616 units above the authored z.
- Verdict: **RETAIL?** (a clan hall chamberlain destination; geodata mismatch, not decidable).

## Checks
| check | hits | false-positive rate seen |
|---|---|---|
| SPAWN_NPC_MISSING | 0 | n/a |
| SPAWN_TYPE_SKIPPED | 4 | 0 (all four are dead data) |
| SPAWN_NO_LOCATION | 0 | n/a |
| TERRITORY_INVALID | 0 | n/a |
| SPAWN_DUPLICATE | 4 | 1 real, 3 retail-style neighbours (radius 10 is a heuristic) |
| SPAWN_IN_PEACE | 0 | quiet because `config/NPC.ini` ships `AltMobAgroInPeaceZone = True`; with False it flags 3 Gatekeeper Zombies (`Others/21_16.xml:720-722`, Rune peace zone) |
| SPAWN_NO_FLOOR | 403 | 2 typos are real, the other 401 depend on whether the geodata or the data z is right (groups 5 to 10); every hit shows a real data/geodata gap, the server effect is certain only for the 2 typos |
| SPAWN_Z_SNAP_SQUARED | 1 | 0 |
| BOSS_TABLE_BAD_NPC | 0 | n/a |
| BOSS_TABLE_DUPLICATE | 0 | n/a (the fix file `raidboss_spawnlist_fix_2026-10.sql` repeats three ids on purpose and is not read) |
| BOSS_DOUBLE_SPAWN | 0 | n/a |
| TELEPORT_FEE_ITEM_MISSING | 0 | n/a |
| TELEPORT_NPC_MISSING | 0 | n/a |
| TELEPORT_LIST_OVERRIDDEN | 0 | n/a |
| TELEPORT_SAME_COORDS_NAMES | 0 | the first version compared across lists and gave 4 cosmetic hits (NORMAL vs NOBLES lists naming one place differently); fixed to compare inside one list, as the server shows one list at a time |
| TELEPORT_NO_FLOOR | 1 | n/a |

## Not covered
- Territory spawns (`<territory>` blocks, 3633 entries): only their definitions are checked, not whether random points land in walls, water or peace zones.
- Spawns created by scripts (`addSpawn`, instances, events, grand boss scripts), `data/instances`, module spawn/teleporter folders (none exist today), `spawn` banned territories.
- `data/zones/*.xml` spawn points (respawn, jail), `mapregion` arrival points, `Doors`, and teleports done by scripts or html bypasses.
- Peace-zone and water-zone containment uses a plain polygon test; points exactly on an edge may differ from `java.awt` by a unit.
- Geodata checks use the NSWE-blind height only, not walls: a point can be on a floor and still inside a wall. Cells without a geodata file are skipped (the server then keeps the data z).
- Class ancestry for "is a monster" comes from `class X extends Y` in `model/actor/instance`, not from `InstanceType`.
- Fake player npcs (80000-89999) are checked like any other npc.
