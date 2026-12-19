Module teleport lists add their places to a loaded list of the same name

## What it does
Before: a module teleport list with the same npc id and list name as an already loaded list was skipped whole ("Duplicate teleport list"). Now it adds its places to that list. A place whose name the list already has is skipped and logged (the place already there wins, so stock always wins over a module); a new list name is added as before. Module lists are read lowest priority first, so the result is the same on every start and every reload. The merge builds a new list instead of changing the loaded one, so a list shared by several npcs through `<npcs>` is not changed for the other npcs. Map edits still apply after the merge.

`TeleporterData.MODULE_PLACES_MERGE = "module-places-merge"` marks the capability for tools such as Content Forge.

Files: `TeleporterData`, `TeleportHolder.mergedWith`, the new test `tests/core/TeleporterModulePlacesTest.java` with its runner `tests/run_teleporter_places.sh`, and one sentence each in `docs/MODULE_FRAMEWORK.md` and `docs/MODULE_AUTHORING_GUIDE.md`.

## Why it matters for this server
A module can add places to an existing gatekeeper (for example a town teleporter) without copying and replacing the whole stock list, and two modules can each add their own places to the same list.

## Bots (cold and hot)
No change. Living population never reads gatekeeper lists: `grep -rn "TeleporterData\|TeleportHolder"` over `java/.../livingpop` finds nothing, so cold and hot bots travel exactly as before.

## Tests run
- Whole core compile on Java 25 (`ant compile`): successful.
- `tests/compile_livingpop.sh`: livingpop compiles.
- `tests/run_all.sh`: every Java and JS suite passes; only the python brain suite fails (`No module named 'openai'`, expected here).
- The compile and test step of `.github/workflows/java-parsing-tests.yml`: passes.
- `tests/run_teleporter_places.sh` (new, runs against the built core): a stock list plus two module lists of the same name (new places, clashing names, one clash with the lower module) merge to the same places after a reload with the same three warnings; a new list name is added; location ids follow the merged order.

## Not run
No game server, database, scenario or measuring run. The new test is not in `run_all.sh` or the CI yml because it needs the built core, not only the JDK.
