# Data validators: builder brief (temporary, removed before the PR)

## Shared rules (every builder)
Goal: a static validator that finds real bugs in one area of the L2J Mobius Interlude server (L2 Living Worlds) from the files alone, plus a ledger of every hit with a verdict. You build the CHECK and TRIAGE its hits. You do NOT fix game data or scripts.

Setup (your area = `<area>`):
```
cd /home/claude/l2-living-worlds-newest
git worktree add -b tools/dv-<area> /home/claude/wt-dv-<area> origin/tools/data-validators
cd "/home/claude/wt-dv-<area>/L2J_Mobius_CT_0_Interlude github"
git config user.name Sateriok; git config user.email lancelotreese@gmail.com
```
Game folder = that directory (holds `dist/`, `java/`, `tools/`). Python stdlib only, run with `python3 -I`.

Hard rules:
- Never start a game server, database, `tests/run_scenarios.sh`, sims or measuring runs. Reading files and running your own unit test and the validator are the only runs.
- **Don't guess server behaviour.** Before writing a check, read the Java that defines it (loader, handler, resolver) and cite it as `path:line` in that check's line in `CHECKS`. If the code does not decide it, the check does not exist.
- Write ONLY `tools/data_validators/check_<area>.py`, `tests/test_dv_<area>.py` and `tools/data_validators/findings/<area>.md`. Do not edit `index.py` or `run.py`; if you need more from the index, compute it in your module (you may import `index`: `from index import Index, read, line_of, strip_comments, xml_elements, comment_after`).
- Module contract: see the docstring of `tools/data_validators/run.py`. `key` must be stable and specific (e.g. `"multisell/001.xml:ingredient:99999"`), so a REVIEWED entry silences exactly one hit.
- Never widen or loosen a regex just to silence hits. A hit you read and found correct goes in `REVIEWED` with a one-line reason. A check that is wrong on a whole class of hits gets fixed so it models the server correctly (cite the code).
- Test: `tests/test_dv_<area>.py`, stdlib unittest, builds a minimal fake game folder in a tempdir; one bad case that fires and one good case that stays quiet, per check. Run only `python3 -I -m unittest tests/test_dv_<area>.py` (from the game folder).
- Run on the real data: `python3 -I tools/data_validators/run.py --only <area>`.
- Keep it small (ponytail: smallest complete change, no options nobody asked for). Mark deliberate limits `# shortcut: <limit>, <when to upgrade>`.

Triage (the ledger `findings/<area>.md`), for EVERY hit after your checks are final:
- Group hits that share one cause. Per group: check, `file:line` list, what is wrong, the evidence (the Java/data lines that prove the in-game effect), verdict, and the fix you would make (data or code, exact).
- Verdicts: **REAL BUG** (contradicts its own data/code/intent; say the in-game effect) / **RETAIL?** (consistent code that may differ from retail Interlude; never decide these) / **DESIGN** (deliberate custom content) / **REVIEWED** (correct, added to REVIEWED). The game is from 2003: dated design is not a bug.
- `data/html/default/` holds dead pages for later-chronicle NPCs and pages that scripts replaced; a hit there is only a bug if a live NPC can actually show that page.
- Quest scripts (`data/scripts/quests/`) are covered by `tools/quest_validator.py` and open PR #224; skip them unless your area says otherwise.
- End the ledger with `## Checks` (each check, hit count, false-positive rate you saw) and `## Not covered` (what your checks cannot see).

Commit and push:
- Commit after the check+test are done, and again after the ledger. Messages end with exactly one line: `Co-Authored-By: Claude Sonnet <noreply@anthropic.com>` (no session links).
- Before EVERY push: `git remote get-url origin` must be `https://github.com/sateriok1/l2-living-worlds-newest` (fix with `git remote set-url origin ...` if not). Push: `git -c push.negotiate=true push -u origin tools/dv-<area>`. HTTP 429 = local proxy cap: sleep 5, retry once.
- Never push to projectLW, never force push.

Final report (your last message): the check list with hit counts, the REAL BUG groups (one line each with file:line), RETAIL? groups, and anything you could not decide. Keep it short; the ledger has the detail.

## Area sections

### scripts (check_scripts.py)
Every script under `dist/game/data/scripts` EXCEPT `quests/` and `handlers/` (ai, custom, events, conquerablehalls, village_master, vehicles, ...). Reuse `tools/quest_validator.py` helpers by importing it (`importlib` from the tools folder) rather than copying. First read how a non-quest script resolves an html name (`Quest.getHtm`/`showHtmlFile` and the `Script` base class) and how its events arrive (onEvent/onAdvEvent, `bypass -h Script <Name> <event>` via `ScriptLink.java`, `startQuestTimer`). Checks to consider, each only if the code decides it: html literal with no file; html link events the target script never names; `startQuestTimer` names never handled; `add*Id` NPC ids not in `stats/npcs`; item ids passed to give/take/has/count calls not in `stats/items`; multisell/buylist ids used in code that do not exist (and NPC not allowed: `ListContainer.isNpcAllowed`, `BuyListHolder.isNpcAllowed`); door/zone ids that do not exist (`Doors.xml`, zones). Registered NPCs that spawn nowhere are info only, not bugs.

### html (check_html.py)
Every page under `dist/game/data/html` (and pages under scripts only for the non-Script link forms). Map every link form the server accepts: `bypass -h npc_%objectId%_<Cmd> ...` goes to the IBypassHandler registry (`handlers/bypass/npc/*.java` COMMANDS, registered in `MasterHandler.java`) or to the NPC instance class's `onBypassFeedback` (core `model/actor/instance/*.java`); find the dispatch in `RequestBypassToServer.java`. Then check: `Chat N` resolves via that NPC's class `getHtmlPath(npcId, N)` (overrides per instance class, inherited through `extends`; the NPC's class comes from its `type` in `stats/npcs`; `Npc.getHtmlPath` falls back to `npcdefault.htm`) and the file must exist; `Link <path>` must be in `Link.java` VALID_LINKS (anything else shows a blank page) and the file must exist; `Quest <name>` names an existing quest; `multisell N` / `exc_multisell N` list exists and allows the page's NPC (page owner = the npc id in the file name); `Buy N` list exists and allows the NPC (strict); teleport links resolve in `data/teleporters` for that NPC (read `Teleporter.java` bypass handling first); commands no handler or instance class accepts. Page owner unknown (shared pages in common/ etc.): check existence only.

### refs (check_refs.py)
One id sweep over the XML data, each file type its own rule, each rule citing the loader: NPC drop/spoil item ids exist; drop `group` item chances sum to 100 (read `NpcTemplate`/drop holder code for how groups roll first); NPC `skillList` skills exist at that level; multisell ingredient/production ids exist (negative special ids per `MultisellData` constants are fine) and allowed NPC ids exist; buylist item ids exist and allowed NPC ids exist; skill trees (`stats/players/skillTrees`) skill id+level exist, `skillName` matches the skill's name, and no level is learnable without the level below it somewhere in that class's tree chain (`parentClassId`); armor sets pieces/skills exist; `Recipes.xml` recipe item, ingredients and production exist and the recipe item's `recipe_id` set points back; item `<skills>` exist; item `handler` names a class in `handlers/items`; henna, seeds, LevelUpCrystalData, EnchantItemData, CursedWeapons, initialEquipment, PetSkillData, fishing, augmentation skill map: their item/skill/npc ids exist. Also NAME_MISMATCH: an id whose `<!-- Name -->` comment on the same line names a different item/skill/npc than the id resolves to (a typo'd id); compare case-insensitively and ignore grade/enchant suffix noise only where the data shows it is the same thing. Custom folders (`stats/*/custom`) count as loaded only if the loader reads them; check.

### economy (check_economy.py)
Exploits that print adena or items. First read how prices work: buylist `price` vs item `price` set, tax (`Merchant`/castle tax), what a merchant pays when you sell (`RequestSellItem` / `Sell.java` / ItemTemplate reference price), `MerchantPriceConfig.xml`. Checks: an item any shop sells for less than a merchant pays for it (BUY_SELL_ARBITRAGE); a multisell entry whose products sell to a merchant for more than its ingredients cost when bought from shops, including adena-out entries (MULTISELL_PROFIT); exchange cycles across multisells/recipes that end with more than they started (MULTISELL_LOOP, same items); a multisell product with count 0 or ingredient count 0 (free item). Report retail-looking cases as RETAIL?. Crafting being profitable is design, not a bug.

### config (check_config.py)
Every config key the Java reads vs every key the shipped `.ini` files define. First read how config files are loaded (`ConfigReader`/`PropertiesParser`-style classes under `java/org/l2jmobius/.../config`) and `tools/gen_ini_defaults.py` (the existing defaults tool: reuse, do not duplicate). Checks: key read in code but missing from its `.ini` (silent default; report the default used); key in an `.ini` nothing reads (dead or misspelled setting; look for a near-miss name that IS read); same key read with two different defaults; key read from the wrong file. Living Worlds module configs (`module.ini` files in this repo) count too if the code reads them through a known API.

### spawns (check_spawns.py)
Spawns and teleport destinations. First read the spawn loader (`SpawnData`/`data/spawns` xsd), raid/grand boss spawn data (`RaidBossSpawnManager`, `GrandBossManager`, their SQL/XML), zone loader and the geodata reader (`GeoEngine`; `data/geodata`; check whether the repo already has a Python geodata reader under `tools/` such as `tools/zone_review` or `build_living_zones.py` and reuse it). Checks: spawn of an NPC id that does not exist; the same NPC spawned twice at (almost) the same spot by two sources; a raid/grand boss in both a spawn XML and the boss spawn table (double spawn); monsters spawned inside a peace/town zone; spawn or teleport point with no geodata floor within a sane z distance (lands in a wall or the void), only if the geodata files are in the repo; teleporter fee item ids that do not exist; teleport locations of one NPC with identical coordinates but different names (copy-paste).

### bots (check_bots.py)
The Living Worlds bot data and code-embedded ids: `dist/game/data/living`, `PhantomPopulations.xml`, `PhantomPlaystyles.xml`, `FakePlayerBehavior.xml`, `FakePlayerChatData.xml`, `BotClans.xml`, `Routes.xml`, `SchemeBufferSkills.xml`, `SellBuffData.xml`, TSV/JSON data under `dist/game/data` that the livingpop/phantom Java reads, and `tools/gear_data`. First find each file's reader in `java/` (grep the file name). Checks: item/npc/skill/class ids that do not exist; ids whose name comment names something else; hunting spots/zones whose monsters no longer spawn there (read how the bot picks targets for a spot first); gear rules that put an item in the wrong slot or grade (from the item's `bodypart`/`crystal_type`); int constants in livingpop/Phantom*/FakePlayer* Java that are item/skill/npc ids (named like `*_ID`, or used in `getItemByItemId`, `getSkill`, etc.) and do not exist or whose comment names something else.
