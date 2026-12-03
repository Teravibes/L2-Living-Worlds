# html validator ledger

Run: `python3 -I tools/data_validators/run.py --only html` (33 hits before triage, 15 after REVIEWED). Pages read: 3119 under `data/html` plus 1897 non-quest pages under `data/scripts`; 91 `data/html/default/` pages skipped as dead (owner NPC missing, or its class resolves chat pages in another dir, per the brief).

How the server reaches a link (what the checks model): `RequestBypassToServer.java:141-155` sends `npc_<id>_<cmd>` to `Npc.onBypassFeedback` (`Npc.java:671-703`); an instance class override (`model/actor/instance/*.java`) runs first and ends in `super`, then `BypassHandler.getHandler` (first word, case-insensitive, `BypassHandler.java:53`) finds the `handlers/bypass/npc/*` class; no match logs "Unknown NPC bypass" (`Npc.java:701`). Other bypasses without `npc_` go straight to the registry (`RequestBypassToServer.java:261`).

## REAL BUG

### 1. CastleChamberlain 35555-du.html: doubled `bypass -h` prefix (4 links)
- Check COMMAND_UNKNOWN. `dist/game/data/scripts/ai/others/CastleChamberlain/35555-du.html:4,5,6,7`.
- Wrong: `action="bypass -h bypass -h Script CastleChamberlain manage_doors ..."`. `HtmlUtil.buildHtmlBypassCache` (`HtmlUtil.java:163-190`) cuts everything after the first `-h `, so the cached/sent command is `bypass -h Script ...`; its first word is `bypass`, which no handler owns (`RequestBypassToServer.java:261` "not handled"). The other eight `*-du.html` pages use `bypass -h Script CastleChamberlain ...`.
- In game: on August's (Schuttgart chamberlain) door reinforcement page (`CastleChamberlain.java:518` shows `<npcId>-du.html`) all four reinforcement buttons do nothing.
- Fix: in those four lines replace `bypass -h bypass -h Script` with `bypass -h Script`.

### 2. Core teleport cube 899099 has no teleport list (2 links)
- Check TELEPORT_BAD. `dist/game/data/scripts/ai/bosses/Core/899099.html:2,3` (`teleport OTHER 0`, `teleport OTHER 1`).
- Wrong: NPC 899099 (`stats/npcs/custom/core_teleporter.xml`, `type="Teleporter"`, displayId 31843) is spawned by `Core.java:392-393` and shows this page (`Core.java:443`), but `data/teleporters` only has the list under the retail id 31843 (`teleporters/others/31843.xml`). `Teleporter.java:77-93` looks up `TeleporterData.getHolder(899099, "OTHER")`, finds none, logs "requested unknown teleport list" and returns.
- In game: after killing Core, neither "Return to the 3rd floor" nor "Go above ground" teleports anyone.
- Fix (data): add `dist/game/data/teleporters/others/899099.xml`, a copy of `31843.xml` with `<npc id="899099">` (same two OTHER locations 17731,119465,-9067 and 17691,111726,-6583), or add `<npcs><npc id="899099"/></npcs>` to the 31843 entry. Which of the two destinations is "3rd floor" vs "above ground" is for the owner to confirm; the html order matches the file order.

### 3. Keplon default page: `talk_select` quest link has no handler (1 link)
- Check COMMAND_UNKNOWN. `dist/game/data/html/default/30949.htm:8`: `bypass -h talk_select`.
- Wrong: nothing registers `talk_select` (grep of `java/` and `data/scripts` finds it only in two html pages); Keplon (30949, Folk, spawned `spawns/Others/23_18.xml:27`) is live. Every other page uses `bypass Script` for the quest list (e.g. `html/fisherman/32007.htm:9`).
- In game: the "Quest" link on Keplon's first page does nothing.
- Fix: `bypass -h talk_select` -> `bypass Script`. (`html/default/32779.htm` has the same link but NPC 32779 does not exist: dead page, not reported.)

### 4. ClassMaster helper page: `Buy0`..`Buy7` (8 links)
- Check COMMAND_UNHANDLED. `dist/game/data/scripts/ai/others/ClassMaster/test_server_helper001a.html:3-10`: `npc_%objectId%_Buy0` ... `Buy7`.
- Wrong: the handler key is the first word, `buy0`..`buy7` are not registered (`Buy.java` owns only `Buy`, which also needs a space and a list id, `Buy.java:46-52`). `ClassMaster.java:257-259` shows this page for event `buyitems`. Also NPC 31756 (Mr. Cat) is not a Merchant class and buylists 0..6 do not exist.
- In game: dead only while ClassMaster is on; `config/ClassMaster.xml:3` ships `classChangeEnabled="false"`, so nobody sees it today (latent).
- Fix: either remove the "buyitems" option or give the page real lists: `Buy <listId>` for lists whose `<npcs>` contain 31756 and make 31756 a Merchant. Owner's call (test-server helper feature), not a one-line edit.

## RETAIL?
None.

## DESIGN / REVIEWED (dead pages; entries are in `REVIEWED`)
- `html/fisherman/32007-2.htm`, `-3`, `-5` (6 hits: `Buy 3198900` not allowing NPC 32007 and `multisell 517` missing): copy-paste of Batidae's (31989) page. No page or script links `Chat 2/3/5` on 32007 (`Q00426` uses its own pages), so nobody can show them. If they were ever linked, fix = `Buy 3200700` / `multisell 009` as in `32007.htm:8-9`.
- `html/doorman/35337.htm` (4 hits, `open_doors`/`close_doors` on a Defender): 35337 is a Defender ("Bodyguard"); the Goddard doormen are 35356-35360. Orphan page (and `-busy`/`-no`).
- `html/fortress/*` (7 hits: `receive_report`, `operate_door`, `expel`, `blood`, `supply`, `supplylvl`, `rewards`): later-chronicle fortress pages. Only `foreman.htm` is in `Link.VALID_LINKS`, and only other fortress pages link to it; no NPC type or script opens the cluster.
- `html/CommunityBoard/favorite/favorite_list.html:6` `%fav_bypass%`: placeholder replaced by `FavoriteBoard.java:70`.

## Checks
Hits are before REVIEWED; "false positives" = hits that were wrong about the server (not just dead pages).
- BYPASS_NOT_CACHED: 0 hits (`action = "bypass`, single quotes etc.). Not exercised by real data.
- NPC_BYPASS_FORM: 0 hits.
- CHAT_PAGE_MISSING: 0 hits over 870 `Chat N` links (793 with a known NPC class).
- CHAT_N_IGNORED: 0 hits (Doorman, Dawn/Dusk priest only).
- LINK_BLANK: 0 hits over 174 `Link` links.
- MULTISELL_BAD: 3 hits (all REVIEWED dead pages), 0 false positives.
- BUY_BAD / SELL_NOT_MERCHANT / WEAR_BAD: 3 hits (REVIEWED dead pages), 0 false positives.
- LOTO_PAGE_MISSING: 0 hits over 135 links.
- TELEPORT_BAD: 2 hits, both real (group 2).
- COMMAND_UNHANDLED: 19 hits: 8 real (group 4), 11 dead pages (REVIEWED). 0 false positives.
- COMMAND_UNKNOWN: 6 hits: 5 real (groups 1, 3), 1 placeholder (REVIEWED).
No check raised a hit the server code contradicts.

## Not covered
- `admin_*`, community board (`_bbs*`), tutorial and `OlympiadArenaChange` commands: only their prefix is recognised (`RequestBypassToServer.java:51-62,119-262`), their targets are not read.
- `Script <Quest> <event>`: the event names are the `scripts` validator's area; `Script` is only checked as a registered handler word. The brief's `Quest <name>` form does not exist in this server's html (quests go through `Script`).
- Arguments inside instance-class commands beyond the first word: Seven Signs, Olympiad, village master subclass, clan hall manager and auction sub-commands, scheme buffer pages, `Multisell` page content, `showNoblesSelect` pages.
- Chat pages for NPCs `Npc.showChatWindow` special-cases by id (Seven Signs, rift guardians, olympiad managers; `Npc.java:925-1100`, `_SPECIAL_CHAT` in the check), and for `BroadcastingTower` (own path with a location-dependent `-Oracle` variant).
- Page owner is taken from the file name only; a page of another dir shown to a different NPC by a script is judged by its file-name NPC, and a script that shows a `default/` page for an NPC whose class resolves another dir is treated as dead.
- Modules (`dist/game/modules/*`) ship no html, multisell, buylist or teleporter data and their own bypass handlers are not read.
- Html built in Java strings (not .htm files) is not scanned.
- Whether `%objectId%` is replaced for a given send path (some `setHtml` paths skip `replace`).
- Instance-class commands are extracted from `command/actualCommand/currentCommand` comparisons in `onBypassFeedback`; a class that dispatches another way would be mis-modelled (checked by reading all 15 overrides).
