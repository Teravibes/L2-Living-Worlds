# bots: findings ledger

Run: `python3 -I tools/data_validators/run.py --only bots` (3 s). 31 open hits in 3 groups, 1 REVIEWED.
Test: `python3 -m unittest tests/test_dv_bots.py` (`-I` cannot import `tests` from the game folder; use `PYTHONPATH=.` or drop `-I`).

## Group 1: SellBuffData.xml lists 29 skills that do not exist (REAL BUG, low severity)
- Check: BUFFLIST_SKILL_MISSING
- Lines (SellBuffData.xml:line = skill id): 12=1563, 14=1536, 15=1538, 16=1537, 29=1562, 35=1535, 37=1519, 38=1549, 42=1461, 52=1504, 53=1503, 64=1460, 66=1501, 67=1499, 76=1548, 86=1542, 88=828, 89=830, 90=829, 91=827, 92=825, 93=826, 97=1502, 98=1500, 112=530, 113=915, 128=529, 129=914, 130=764
- What is wrong: the ids are Fury/Combat/Condition/Critical of Pa'agrio, Chant of Movement/Blood Awakening/Protection, Improved Movement, Case Harden, Dance of Alignment/Berserker, Song of Elemental/Wind Storm and similar: skills of later chronicles. None is defined in `data/stats/skills` (grep of `id="1536"` etc. over `stats/skills` finds nothing).
- Evidence: `SellBuffsManager.parseDocument` (java/org/l2jmobius/gameserver/managers/SellBuffsManager.java:74-82) puts every `<skill id>` into `ALLOWED_BUFFS`; the only use is `ALLOWED_BUFFS.contains(skill.getId())` over the skills the player knows (:360). A player or bot can never know a skill that does not exist, so the row never offers anything.
- In-game effect: none visible, the rows are dead weight (the sell-buff menu simply never lists them). It does show the list was copied from a later chronicle, so the Interlude buffs the list should hold may be missing; compare against the Interlude buff list when touching it.
- Fix (data): delete the 29 lines above from `dist/game/data/SellBuffData.xml`. Nothing else changes.

## Group 2: Routes.xml route `gordon` targets an NPC that spawns nowhere (RETAIL? decide)
- Check: ROUTE_TARGET, Routes.xml:219 (`<target id="29095" spawnX="147408" spawnY="-43552" spawnZ="-2328"/>`)
- Evidence: `WalkingManager.parseDocument` (WalkingManager.java:171-184) registers the route against the NPC id; the route only starts from `WalkingManager.onSpawn` when `NpcRoutesHolder.getRouteName` finds the NPC's own spawn location equal to the target (NpcRoutesHolder.java:41-48, key `x-y-z`). No file under `dist/game/data/spawns` (enabled or not) mentions npc 29095, and `scripts/ai/others/Gordon.java` only registers AI, it never spawns him. `git log -S'29095'` over `data/spawns` shows no spawn ever added.
- In-game effect: Gordon (Gordon.java makes him attack cursed-weapon wielders) does not exist in the world, his route is never used. This is either a retail Interlude omission or a missing spawn; the code cannot tell which.
- Fix if he should exist: add `<npc id="29095" x="147408" y="-43552" z="-2328" heading="0" respawnDelay="60"/>` in a Goddard/Aden spawn file; otherwise leave. Not decided here.

## Group 3: Routes.xml route `rune_ghost1b` never attaches (RETAIL? decide)
- Check: ROUTE_TARGET, Routes.xml:290 (`<target id="31525" spawnX="51446" spawnY="-54514" spawnZ="-3136"/>`)
- Evidence: the Ghost of von Hellmann's Page (31525) has no spawn file entry; Q00021_HiddenTruth.java:359 creates it with `addSpawn(VON_HELLMAN_PAGE, 51608, -54520, -3168, ...)`. The route key (51446,-54514,-3136) differs from the spawn location (51608,-54520,-3168), so `NpcRoutesHolder.getRouteName` returns "" and the route is never started; the quest does not call `startMoving` either (grep for `rune_ghost`/`startMoving` in the quest finds nothing). The quest does its own `end_walk` handling by timers (:128, :226).
- In-game effect: none for the quest as scripted (it does not depend on the route); the route is dead data. If the page is meant to walk the 5 points, the target coordinates would have to equal the script's spawn point.
- Fix if wanted: change the target to `spawnX="51608" spawnY="-54520" spawnZ="-3168"` (then the page walks the route on spawn, which the script may not expect). Quest scripts are covered by quest_validator.py; left to that area.

## REVIEWED
- BUFFLIST_NAME_MISMATCH `SellBuffData.xml:1393` (comment "Resist Dark", skill name "Unholy Resistance"): same buff, `SchemeBufferSkills.xml:89` describes it as the dark resist. Added to REVIEWED.

## Checks
| Check | Hits | False positives seen while building |
|---|---|---|
| PLAYSTYLE_SKILL_MISSING | 0 | 0 |
| PLAYSTYLE_NAME_MISMATCH | 0 | 0 |
| PLAYSTYLE_CLASS_ROLE (class ids, role, duplicate claim, level window) | 0 | 0 |
| PLAYSTYLE_UNLEARNABLE (skill in no tree of the class chain) | 0 | 0 (377 entries checked against the parentClassId chain) |
| BUFFLIST_SKILL_MISSING | 29 | 0 |
| BUFFLIST_NAME_MISMATCH | 1 (REVIEWED) | 1 (same buff, renamed) |
| BUFFLIST_DUPLICATE | 0 | 0 |
| FPB_REF (profile, race, store, route, duplicate profile) | 0 | 0 |
| ROUTE_TARGET | 2 | 0 wrong, both are dead data (groups 2, 3) |
| BOTCLAN_REF | 0 | 3 at first: the check read the documentation example tags in the file header; comments are now blanked |
| GEAR_RANK_ITEM | 0 | 147 at first: armor_ranks.tsv deliberately lists the previous grade's sets (`[D]`, `[NG]`) in each grade block (tools/gear_data/rank_sets.py:83-89), the check now accepts the item's grade or the one below |
| RECIPE_GOAL | 0 | 0 |
| QUEST_TSV_ID | 0 | 21 at first: siege_waves.tsv rows with door_hp > 0 carry a Doors.xml door id in `npc_id`; the check now looks them up in Doors.xml |
| ZONES_REF | 0 | 0 |
| ZONES_NO_SPAWN | 0 | 0 (2305 zone monsters, every town NPC position checked) |
| POPULATION_NO_MONSTER | 0 | 0 (844 field-hunter groups) |
| JAVA_ID_CONST | 0 | 6 at first from name-only guesses (`*_STOCK`, `*_UNIT`, descriptive comments): the kind now comes from how the constant is used, the name only when unused, and comments are compared only when 4 words or shorter |

Zero hits on most checks is the real result: the generated tables (armor ranks, zones, populations, quest tsv) are consistent with the datapack today. Each check has a failing and a quiet case in `tests/test_dv_bots.py`.

## Not covered
- Whether a population's monsters fit its level band, or whether a zone's spots still sit on spawn points (the spots are only checked to exist as part of the zone, not per spot against spawn territories); `POPULATION_NO_MONSTER` only tests that some enabled Monster spawn overlaps the area's bounding box.
- Spawns made by scripts (`addSpawn`), grand/raid boss tables and module spawn folders are not in the spawn index, so `ZONES_NO_SPAWN` could miss a monster that only a script spawns and `ROUTE_TARGET` flags script-spawned NPCs (group 3).
- `data/living/lines/*.txt` chat lines, `FakePlayerChatData.xml` answers, `quests.xml` drop chances and counts, `clans.ini` / `module.ini` values, `zone_combat.tsv` numbers and the `tools/combat_sim/*.tsv` tables are not read.
- Gear rules code (GearRules/GearCatalog slot logic) is Java; only its data table `armor_ranks.tsv` is checked, and only for item existence, slot, grade, armor-set chest and name note.
- Java ids: only constants and literals passed straight to skill/item/npc lookups in `livingpop/`, `Phantom*`, `FakePlayer*`, `BotClan*`; ids in `Set.of(...)` / arrays / switch labels (for example the HEALERS/BUFFERS/SUMMONERS class id sets in GearRules.java) are not checked.
- Shortcuts in the check code: item/skill `agree()` compares names by shared words (a typo that keeps a shared word is missed); enchant skill levels over 100 are not checked (Index limit); `FakePlayerBehavior.xml` populations are not tested against geodata.
