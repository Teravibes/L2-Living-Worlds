# Scripts validator ledger (check_scripts.py)

Scope: `dist/game/data/scripts` except `quests/` (tools/quest_validator.py) and `handlers/` (139 Java files: ai, conquerablehalls, custom, events, vehicles, village_master), plus every html page under `dist/game/data` for the Script-link checks.
Run: `python3 -I tools/data_validators/run.py --only scripts` (`--all` also prints the REVIEWED hits). 8 open hits in 4 REAL BUG groups and 1 RETAIL? group; 33 more hits are REVIEWED.

How the server reads what these checks read (all cited in the module docstring):
- Link `bypass [-h] Script <Name> <event>`: `ScriptLink.onCommand` -> `Player.processScriptEvent` (Player.java:1455) -> `ScriptManager.getScript(<Name>)` (class simple name) -> `Quest.notifyEvent` -> `onEvent(event, npc, player)`. Timers use the same `onEvent` (QuestTimer.java:161).
- A returned `x.htm(l)` goes through `Quest.showResult` (Quest.java:1233) -> `Quest.getHtm` (Quest.java:2342): `data/...` as is, else `data/scripts/<package path>/<name>`, else `data/scripts/quests/<ClassName>/<name>`. A missing page is silently not shown (Quest.java:2306).

## REAL BUG

### 1. Schuttgart chamberlain door-reinforcement links never run (LINK_DOUBLE_H, 4 hits)
- `dist/game/data/scripts/ai/others/CastleChamberlain/35555-du.html:4-7`
- All four links read `bypass -h bypass -h Script CastleChamberlain manage_doors ...`; the other eight castles' `-du.html` pages use `bypass -h Script ...`.
- Evidence: `HtmlUtil.buildHtmlBypassCache` (HtmlUtil.java:178-183) caches the text after the first `-h `, i.e. `bypass -h Script CastleChamberlain ...`. `RequestBypassToServer` (line 239) then looks up the handler by the first word, `bypass`, which `BypassHandler.getHandler` (BypassHandler.java) has no entry for ("sent not handled RequestBypassToServer"). If the client sends anything else, `validateHtmlAction` (Player.java:11705) drops the click. Either way it does nothing.
- In game: the lord of Schuttgart castle opens "Door Reinforcement" and none of the four buttons (outer door, inner doors 1F/2F, wall) responds.
- Verdict: REAL BUG. Fix: in `35555-du.html` lines 4-7 replace `bypass -h bypass -h Script` with `bypass -h Script`.

### 2. "Manage the next siege time" does nothing (LINK_EVENT_UNHANDLED, 1 hit)
- `dist/game/data/scripts/ai/others/CastleChamberlain/chamberlain-23.html:8` sends `siege_change`.
- Evidence: `CastleChamberlain.onEvent` switches on the first token (CastleChamberlain.java:464) and has no `case "siege_change"`; the string is in no Java file in the repo. The page is shown by `manage_functions` (CastleChamberlain.java:889), so it is reachable by any castle owner.
- In game: the button is on the "Manage Castle Functions" page of every chamberlain and the click returns `null` (no page, no message).
- Verdict: REAL BUG (dead button). Fix: delete line 8 of `chamberlain-23.html` (and the two `<br>` that follow it if the layout needs it), or implement the case. Whether retail Interlude had the feature is not decided here; the handler is missing either way.

### 3. Items 9910 / 9911 / 9912 are not in `stats/items` (UNKNOWN_ITEM, 6 hits)
- `ai/others/CastleWarehouse/CastleWarehouse.java:85,97,103,104` (Blood Alliance 9911, Blood Oath 9910); `ai/others/CastleCourtMagician/CastleCourtMagician.java:146,252` (Knight's Epaulette 9912). `ai/others/ClanTrader/ClanTrader.java:41-46` uses the same three ids through a helper parameter (not seen by the check, same cause).
- Evidence: none of the three ids is defined in `stats/items`. `Quest.giveItems` returns without giving when the template is missing (Quest.java:4786). The core still earns Blood Alliance points: `Siege.java:277` and `Siege.java:506` call `increaseBloodAllianceCount()` (Clan.java:906).
- In game: the castle lord's "Receive Blood Alliance" (`warehouse-04.html:3`, event `Receive`) gives nothing, but `clan.resetBloodAllianceCount()` still runs (CastleWarehouse.java:86) and `warehouse-06.html` says it was handed over: the clan loses its accumulated count. "Exchange" can never start (needs 9911). The court magician's "Give Knight's Epaulettes" always answers `courtmagician-06.html` (not enough), so the talisman exchange is unusable.
- Verdict: REAL BUG. Fix (data): add the three EtcItems to `stats/items` (9910 Blood Oath, 9911 Blood Alliance, 9912 Knight's Epaulette, with the same item icons/stackable settings as the H5 definitions), or remove the three scripts' item paths. The data fix keeps the existing core and script code consistent.

### 4. Tunatun hands out a non-existent item (UNKNOWN_ITEM, 2 hits)
- `ai/areas/BeastFarm/Tunatun/Tunatun.java:53,65`: Beast Handler's Whip 15473 is in no `stats/items` file.
- Evidence: page `31537.html:3` links `Script Tunatun Whip` (NPC 31537 spawns in `spawns/Rune/RuneNPCs.xml:146`); for a player who has Q20 in any state the code runs `giveItems(player, 15473, 1)` and answers `31537-03.html` ("I can give you this Bull Whip"). `giveItems` returns early on a missing template (Quest.java:4786). `hasQuestItems` is always false, so the offer repeats.
- In game: Tunatun says he gave the whip, the player receives nothing.
- Verdict: REAL BUG. Fix: add item 15473 to `stats/items`, or drop the Tunatun script (the NPC then uses its default page). The `MIN_LEVEL = 82` branch is unreachable at level 80 either way.

### 5. Valakas gatekeepers' "Quest" link shows nothing (NPC_PAGE_MISSING, 1 hit)
- `ai/others/ValakasTeleporters/ValakasTeleporters.java:192` (`default: return npc.getId() + ".htm"` of `onTalk`).
- Registered NPCs 31384, 31686, 31687, 31759 reach the default branch; the folder only holds `31385-0N.htm` and `31540-0N.htm`. The real pages for these four live in `data/html/default/` (31384.htm, 31686.htm, 31687.htm, 31759.htm), which `Quest.getHtm` never looks in (Quest.java:2342).
- In game: the NPCs' own first-talk page (default html) works; the `[Quest]` button on it sends `Script` -> `onTalk` -> `showHtmlFile` finds no file and shows nothing.
- Verdict: REAL BUG, minor. Fix: copy the four pages from `data/html/default/` into `scripts/ai/others/ValakasTeleporters/`, or return `null` in the default branch.

## RETAIL?

### 6. `Script 0` legacy link (LINK_TARGET, 1 hit)
- `dist/game/data/html/default/30601-1.htm:6` ("Which quests are available to me?" on the Newbie Guide, reachable: 30601.htm links `Chat 1`, NPC 30601 spawns).
- `ScriptLink.showQuestWindow(player, npc, "0")` finds no script "0" and shows the "no quests" message (ScriptLink.java:197-201) whatever quests exist. Consistent code; whether retail Interlude used this link or `npc_%objectId%_Quest` is not decided here.

## REVIEWED (read by hand, in `REVIEWED`; `--all` prints them)
- 16 LINK_TARGET hits on `html/default/32739, 32745-32756, 32792`: the NPC ids are in no `stats/npcs` file, so nobody can show the page (later-chronicle leftovers).
- `html/default/30627-1.htm`, `30628-1.htm`, `html/guard/30348-1.htm`: unreachable, the NPC's main page has only the Quest link / no `Chat 1`.
- `html/default/32029.htm`: NPC 32029 is spawned but `FreyasSteward.onFirstTalk` returns its own `32029.html`, the default page is never shown.
- 8 LINK_EVENT_UNHANDLED in `ClassMaster/test_server_helper033-037.html` and `Wedding/Instructions.html`: nothing in code or any page names these pages (the wedding instructions were merged into `Start.html`).
- 6 MISSING_HTML + 5 UNKNOWN_ITEM in `FrozenLabyrinth/Rafforty`: the events can only be sent by a link and `32020.html` has none (Freya-era leftover, items 16025-16027 do not exist either; no in-game effect).

## Checks
| check | hits (open / reviewed) | false-positive rate seen |
|---|---|---|
| MISSING_HTML | 0 / 6 | 0 of 6 wrong, all dead branches (Rafforty) |
| NPC_PAGE_MISSING | 1 / 0 | 0 of 1; first version (per-NPC gaps) gave 10 hits, all false (pages gated by `instanceof`/id), so it now only reports "no registered NPC has the page" |
| LINK_TARGET | 1 / 20 | 0 wrong; 20 are unreachable pages |
| LINK_EVENT_UNHANDLED | 1 / 9 | first run 19: 9 were `event.equals(npc.getId() + "-02.html")` (now modelled), 1 was a handler that ignores the event; rest as above |
| LINK_EVENT_FILE | 0 / 0 | none |
| LINK_DOUBLE_H | 4 / 0 | 0 (1 root cause) |
| TIMER_UNHANDLED | 0 / 0 | first run 1: `onEvent` never reads its event argument (now modelled) |
| UNKNOWN_NPC | 0 / 0 | none (531 registrations, 509 read) |
| UNKNOWN_ITEM | 8 / 5 | 0 wrong |
| UNKNOWN_DOOR / UNKNOWN_ZONE / UNKNOWN_SKILL | 0 / 0 | none (35 door, 22 zone, 196 skill references read) |

## Not covered
- Ids that arrive through variables, config classes or helper parameters (`ClanTrader.giveReputation(itemId)`, `ClassMaster` item lists, `DelevelManagerConfig.*_ITEMID`, `SevenSigns.*_NPC_ID`, `FeatureConfig.SSQ_MANORS_AGREEMENT_ID`, `DIMENSION_TRADE.get(event)`, `7255 + sepulcherId`): about 5% of NPC registrations and 25% of `giveItems` arguments are unreadable.
- Per-NPC page gaps for `npc.getId() + "-NN.htm"` (pages are gated by NPC class or id inside the script, so only "no NPC has the page" is reported); pages built from several variables (`"31229-" + event + "-10.htm"`).
- Multisell and buylist ids: no non-quest script calls MultisellData/BuyListData (only `BuyListSeed` in ManorManager); html multisell/buylist links belong to the html validator.
- Module scripts and zones (`dist/game/modules`), config-defined NPC ids, geodata/door state at runtime, and scripts under `handlers/`.
- Events dispatched by `event.contains(...)`/token parsing of a computed string are trusted when any prefix or split exists in the script (`# shortcut` in names_event, quest_validator).
- NPCs a script registers that spawn nowhere (info only, not counted).
- Test command: the brief's `python3 -I -m unittest tests/test_dv_scripts.py` fails under `-I` (cannot import `tests`); use `python3 -I -m unittest discover -s tests -p test_dv_scripts.py`.
