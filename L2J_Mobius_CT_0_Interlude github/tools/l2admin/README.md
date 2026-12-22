# Server Control Panel

A standalone, modern editor for your server's `.ini` config files - rates, phantoms,
PvP, the Olympiad and more - **plus a visual editor for how phantoms
fight**. No install, no build, no login, **no Python/Flask**: one self-contained HTML file.

## Open it as an app (recommended, no browser)

In the packaged server it runs as its own desktop window - **no browser at all**. Open it with the
**Config Editor** button in the launcher (`LivingWorldLauncher\LivingWorld.exe`).

The launcher hosts this page in a Microsoft WebView2 window (`ConfigEditorWindow` in the compiled
launcher) and reads and writes your server files through the launcher itself, using normal Windows
file access instead of the browser File System Access API. That removes the browser requirement and
the permission lapse that made "open the game folder" stop detecting the `.ini` files. It also opens
straight to your server's `game` folder with no folder picker: the launcher hands the window that path.

Requirements: the **WebView2 Runtime**, which ships with Windows 11 and with any recent Microsoft
Edge on Windows 10. If it is missing, the launcher shows the Microsoft download link. The WebView2
DLLs ship with the launcher in `LivingWorldLauncher\`; nothing else to install.

The file bridge is `native-bridge.js`, injected by the launcher before the page loads. In a normal
browser that file does nothing, so `index.html` still behaves exactly as documented below.

## Quick start (browser fallback)

The single-file browser mode still works if you ever want it (for example from a raw source
checkout without the pack).

1. Open `index.html` in **Chrome / Edge / Brave** (Chromium browsers can write files in place).
2. Click **Open game folder** and pick your server's `game` directory (the one that holds both
   `config` and `data`). The config panels read `game/config`, and the **Phantom Playstyles** and
   **Bot Clans** tabs read `game/data` from the same pick, so there is no separate data folder to open.
3. Edit with the friendly panels (toggles, number boxes) or the **Raw editor** (every key in
   any file). Changed files light up.
4. Click **Save changes** - the values are written straight back into the `.ini` files.
5. In-game, run `//reload config` (or restart the server) to apply. Some settings only take
   effect on a restart.

> You can still point it straight at `game/config` if you prefer; the data tabs then fall back to
> their own **Open data folder** button, exactly as before.

The folder you pick is **remembered** between visits. Next time you open the page it either
loads straight away, or (if the browser has dropped write permission) shows a single **Reopen
&lt;folder&gt;** button - one click, no re-navigating the picker. Use **Pick a different folder** /
**Change folder** to point it somewhere else.

> **Firefox / Safari:** those browsers can't write files directly. The panel still works -
> click **Load config files**, edit, and it **downloads** the edited `.ini`s for you to copy
> back into `game/config` yourself.

## First time setup guide

On a fresh install the editor opens a short guide over the settings that matter most: a preset for your PC, the number
of living bots, one pick for all the rates, who fills the world, PvP, and the clan and market features. Every page starts
from your current settings, and nothing is written until **Save and finish** on the summary page, which lists each
setting that changes. **Skip setup** or **Not now** close it without changing anything.

It opens by itself only while the game folder has neither `config/setup-wizard-done.txt` nor `log/LivingPopulation.json`,
so a server whose world already ran never gets it after an update. Finishing or skipping it writes that marker file;
delete the file to have the guide open by itself again. The **Setup guide** button at the bottom of the sidebar opens it
at any time. The launcher (1.0.4 and later) opens the config editor by itself on start under the same two checks.

## Finding your way

The left sidebar groups every page: **Rates**, **Phantoms**, **World** and **Advanced**, with an
**Overview** page on top that sums up the main settings. Press **Ctrl K** (or click the search box) to
jump to any setting by its name, its ini key or a word from its help; keys that only exist in the Raw
editor are found too.

Each setting is one row with a short summary. The arrow on the right opens the full help, the ini key,
the file and the default, with **Reset to default**. Turn on **Show ini key names** at the bottom of the
sidebar to see every key under its label. A setting that depends on another one is indented and greyed
out while that one is off, and Phantom PvP, Phantom Olympiad and Living Population have one main switch at
the top of their page.

The save bar appears only after you change something. It names the files involved and says when a restart
is needed; **Review** lists every change with an **Undo** next to each one.

**Old editor.** The previous layout ships next to this one as `index_old.html`, with the same files and
settings. Open it with **Open the old editor** at the bottom of the sidebar; its **New editor** button
comes back here.

## What it edits

- **Curated panels** - the settings that matter for the Living World, grouped and explained:
  - **Experience & SP**, **Drops & Spoil**, **Quests & Economy** (`Rates.ini`)
  - **Phantoms** (`Custom/FakePlayers.ini`) - party, gear and hunting settings for phantoms
  - **Phantom PvP** (`Custom/FakePlayers.ini`) - phantom PvP switches and tuning
  - **Phantom Olympiad** (`Custom/PhantomOlympiad.ini`) - the phantom noble roster
  - **Raid Bosses** (`NPC.ini`) - scale every raid boss's attack, defense and regen at once (percent,
    100 = retail; restart to apply)
- **Raw editor** - every key in any `.ini` in the folder, for power users. The town bot settings
  (the NPC crowd in towns, the `FakePlayer...` keys in `Custom/FakePlayers.ini` that are not on the
  Phantoms tab) and the auto play settings (`Custom/AutoPlay.ini`) are only here, since they rarely
  need changing.
- **Phantom Playstyles** - a visual editor for `game/data/PhantomPlaystyles.xml` (see below).
- **Population map** - the visual map editor for town bot and phantom populations, routes, spawn zones,
  and map overlays (see below).
- **Living Population** - a section of its own for the bot simulation: **Overview**, **World map**, **Bots** (a
  sortable table, and a page per bot with its paperdoll, bag and warehouse), **Rankings**, **Clans**, **Custom bots**, **Market**, **History**
  (replay and comparison of the analysis export) and **Settings** (`modules/living-population/config/module.ini`, restart to apply). Items show with their game icons
  from `item-icons.webp` and `item-icons.js` next to this page; without those two files an item shows its first letter.
  - **Custom bots** designs your own Living Population bots (the Friends form's layout and name rule): name, race and class
    path (pick the third class), sex, face, hair style, hair color, playstyle (adena lean 0-100), home town and starting level.
    Each design can be switched on or off, edited or deleted. The page writes `LivingPopulation-requests.json` (as the
    remove and reset requests do); the module checks each change by the same rules as the GM command and the board on its
    next tick and its answer shows in the page's log. The designs themselves live in the module's
    `LivingPopulation-custombots.txt`. Custom bots count toward the number of bots, never retire, and are left out of
    Reduce and Delete (switch the design off instead). Race, sex and class path lock once the bot is born; the starting
    level only counts at birth; a home town edit moves a born bot there once it is cold. A request file the
    server has not read yet is added to, never written over; one it cannot read is left alone (the page says so).

## Phantom Playstyles

This tab edits **how recruited phantoms fight**: which skills each class lineage uses, under
what conditions, and - most importantly - **in what order**. Order *is* priority: the engine
casts the first listed entry whose conditions pass, so dragging a row up genuinely changes
behaviour. That ordering is invisible in a text editor, which is the main reason this tab exists.

It reads your server's `game/data` directory. If you opened the whole `game` folder on the start
screen, this loads automatically from the same pick - no separate step. If you opened `game/config`
directly instead, the tab shows its own **Open data folder** button (you can point it at `game/data`,
at `game`, or at the pack root and it will find the rest). The first open indexes the skill and
skill-tree data next to the playstyle file, which takes a moment; after that it's cached and instant
until the datapack changes.

What it gives you:

- **The real skill data** on every row - MP cost, reuse, cast range, weapon requirement - read
  from your own `stats/skills`, not a hardcoded table.
- **A level slider (1–80).** Rows the member can't use at that level are dimmed, with *learned
  at 36* on the ones it hasn't reached. This answers "what does my level-25 archer actually
  cast?" by dragging a slider. (Answer: Power Shot. That's the whole kit until 36.)
- **Drag to reorder**, or the ↑/↓ buttons.
- **A condition builder** generated from the schema: pick `MOBS_NEAR` and the "how many" box
  appears. You can't write a condition without its parameter, or a parameter without its condition.
- **An add-skill picker filtered to the lineage** - only skills those classes actually learn,
  each annotated with its learn level. Skills the party manager owns (taunts, Ultimate Defense,
  Sleep, Dryad Root, Resurrection) are blocked, because the manager casts those with its own
  threat/survival logic and two systems fighting over them is a bug.
- **New / clone / delete playstyles**, including for lineages that have none today.
- **Live warnings** - the same rules as the developer playstyle validator, shown inline: a skill the
  lineage never learns, a duplicate class claim that would make the entry dead code, a coverage
  hole that would leave a member with nothing to cast at some level.

Save, then run **`//phantom playstyle`** in-game. No restart, no jar rebuild - the change is live
immediately, so you can tune a rotation while standing next to the party.

### Skill icons (optional)

**There is no folder on your server you can point this at.** The server files contain no artwork at
all - every skill only *names* its icon (`<icon>icon.skill0056</icon>`) and the game client resolves
that name against its own textures at render time. So the folder has to be one you create.

The pictures live in your **client**, not your server:

```
<Lineage 2 client>\systextures\Icon.utx
```

(The reference `icon.skill0056` reads as package `Icon`, texture `skill0056` - so `Icon.utx` is the
package holding them.)

To get them out:

1. Open `systextures\Icon.utx` with an Unreal package tool - **UModel** (`umodel.exe`) is the usual
   choice; older L2 tools like Unreal Package Explorer also work.
2. Export the textures as **PNG** into any folder you like.
3. In this tab, click **Choose icon folder** and pick that folder.

The panel searches the folder **and one level of subfolders**, case-insensitively, so you don't have
to flatten or rename anything - most tools export into a `Icon\` subfolder and that works as-is. It
then tells you exactly what it found, e.g. *"Indexed 3,412 images - matched 91 of the 95 skill icons
in this file"*, so a wrong folder is obvious immediately rather than silently showing nothing.

Formats read: `.png`, `.jpg`, `.webp`, `.gif`, `.bmp`. **Not `.tga`** - browsers can't display it, so
if your tool defaults to TGA, switch the export to PNG.

Without an icon folder, rows show colour-coded type badges instead. That's the design's primary
visual language anyway: what you're tuning is *when* a skill fires and in what order, which a
ROTATION/CONTROL/AOE chip says more clearly than 32×32 client art does.

### Two things the editor will tell you, but that are worth knowing up front

- **Support classes** (Bishop, Prophet, Elder, Warcryer, Overlord and their lines) ignore
  playstyles entirely - the party manager's support tick plays those classes. You can write one,
  but nothing will read it.
- **Summoner lineages** work, but only the caster's own skills fire; servitor control isn't
  implemented yet.

## Bot Clans

This tab edits **which synthetic clans phantoms wear, how they group into alliances, and their crests**. It
reads the same **game/data** folder as the Phantom Playstyles tab (open it once and both tabs use it).

- **Membership chances** - two dials at the top of the tab set how often bots wear one of your clans: one for
  **town bots**, one for **recruited (LFM) phantoms**, each `0..100` (0 = never, 100 = always). A bot in a
  clan that belongs to an alliance shows that alliance crest too, so this one setting covers both. These write the
  `fakePlayerClanChance` / `recruitClanChance` attributes on the file's `<settings>` line (the panel creates that
  line if your file has none). Like the clans themselves, they are read at server boot, so **restart to apply**.
- **Clans** - add, rename, delete; set each clan's level and pick its crest from a **visual dropdown** that shows
  the crest sets with thumbnails, a page at a time, with a filter box. The key is the internal id that alliances and `PhantomPopulations.xml`
  reference; the name is what players see (<= 16 chars, no spaces).
- **Alliances** - create and delete alliances, pick the leader clan, choose the ally crest from the same visual
  picker, and choose members from a **multi-select dropdown**. That list only offers clans that are still free,
  because a clan can be in at most one alliance - the safeguard is enforced in the UI, so you can't double-book
  one. Deleting a clan removes it from any alliance automatically.
- **Crests** - make a crest from **any image** (PNG, BMP, JPG, ...) right in the browser. Each crest set writes
  the three `.dds` (DXT1) textures the client needs - pledge (16x16), ally (8x16), large (32x16) - padded to the
  power-of-two dimensions the client requires, plus a `.png` source you can re-edit later. Delete a set the same
  way. This replaces running `tools/crest_png_to_dds.py`; no Python needed. The list of sets is paged (20 per
  page) with a filter box, since the shipped library has well over a thousand sets (`clan-NNNN` and `ally-NNNN`,
  imported with `tools/crest_import_bmp.py`).
- **Export / Import** - **Export setup** downloads your clans and alliances as a JSON file to share or back up.
  **Import setup** merges a file back in and **never overwrites what you already have**: a clan or alliance whose
  key or name already exists is skipped, and an imported member that is already in another alliance is dropped, so
  your own setup is always preserved. (Crest image files live in `data/crests/` and are shared separately.)

All the dropdowns are drawn by the panel itself, so they follow the dark/light theme - no native white popups.

`BotClans.xml` is held to the same comment-preserving standard as the playstyle file: editing one field rewrites
exactly one line, the big header comment and your layout are untouched, and if the panel can't reproduce your
file byte for byte on load it disables editing rather than reformat it.

> **Applies on restart.** Unlike playstyles, bot clans and alliances are rebuilt from this file only at server
> boot - there is no live reload - so save here and **restart the server** to see the changes. Crest files are
> written straight to `data/crests/` and are likewise picked up on the next boot.

## Population

This tab is the visual **map editor** for your server's populations: town bots (the NPC crowd), real-Player
phantoms and recruitable friends. Open a folder and it renders your `geodata` as a
height-relief world map, then you drop and drag population circles, draw patrol routes and spawn zones,
and overlay city / world-map images.

It reads the same `game/data` you already opened for the other tabs, so if you started from the `game`
folder it loads with no extra step (its own folder picker is hidden in that case). Full operating
details (behaviors, routes, zones, support buddies, colors) live in `tools/fpc-editor/README.md`, which
documents the same editor.

**Export / Import** - above the population list, **Export** downloads the current mode's populations as a
JSON file to share or back up. Tick the checkbox on the rows you want first to export just those, or leave
them all unticked to export the whole list (**Select all** / **Select none** do it in one click). **Import**
merges a file back in and **never overwrites what you already have**: a population whose name you already
have is skipped, and the toast tells you how many were added and how many were skipped. Export and Import are
per mode, so NPC and Phantom lists stay in their own files. After an import, click **Save** to write it out.

**Bot navigation (Living Population)** - layers for the living bots' own data in `modules/living-population/data`,
read from the `game` folder you opened: **hunting zones** (`zones.xml`, one zone per area of a ground, with its spots and
gatekeeper landing), **grounds** (the sub-zones: the areas of one ground outlined together), **town walks**
(`town_walks.xml`) and **quest givers** (`quest_places.xml`; a zone's quest hunts are edited with the zone). Tick a layer,
click a zone or point to see its fields, drag points, add or delete zones, spots, walks, walk points and givers, then
**Save bot navigation** (restart the server to apply). Lines you did not touch are written back byte for byte. Renaming a
zone renames its quest hunts and appends the rename to `zone_renames.tsv`, so saved bots follow. The zone panel shows the
zone review page's flags it can tell from zones.xml (thin area, long walk-in), and **Zone review** lists every area of
the zone's ground side by side (levels, spawns, spots, walk-in, flags, monsters by name and level from the game data),
inside the panel, so it works in the launcher; the generated `tools/zone_review/index.html` (not shipped) keeps its
**map** links back here. A zone added here gets its `zone_combat.tsv` cold-combat row on save, computed from its monsters
the way `tools/combat_sim/build_zone_combat.py --update-zones` does. `zones.xml` and `quest_places.xml` are generated:
Save also writes the edits to `map_edits.json` next to them, which `tools/build_living_zones.py` and
`build_living_quests.py` apply as their last step on every run (after OVERRIDES), so a rebuild keeps them. Save refuses a zone bots cannot get into
(no gatekeeper teleport, no dungeon entrance, and no town on its land to walk from, as `ZoneChooser` routes them). New or moved
spots, landings and walk points take z from the game's `data/geodata` (`.l2j`, the layer nearest the nearest point's z, as
`GeoEngine.getHeight`); where that can't be read, z is copied from the nearest point and the panel says so.

Raid-boss strength is **not** here: because it scales `game/config/NPC.ini`, it lives in the **Raid Bosses**
config panel above, next to the other `.ini` editors.

## Living Population: Give item

Open a bot in the Living Population tab and press **Give item** to hand it something, simulated or live. The picker goes
slot first: weapon, shield, helmet, chest, legs, gloves, boots, necklace, earrings, rings; supplies (potions, shots,
Scrolls of Escape, arrows); adena; Recipes; and Bag (live bots, and simulated bots while the server keeps their items). Each slot shows what the bot holds now. Then narrow
by grade, then type (weapon type, armor kind, or the dwarven/common book), then pick from the list, or type in the search
box or the item id box. Equipment, supplies and recipes default to what the server says the bot may take (its own
rules, sent with the bot's data); **Show everything** lifts that (the server still refuses a piece it cannot place,
cursed weapons and gear that does not show right on every race). Items show with their client icons. A sentence under the list says exactly what Give will do, for
example "Equips X on Bot; Y goes to its bag" (a replaced piece keeps its enchant and augmentation there; the given piece is plain gear the bot's own gear rules may swap later). **Recipes** teach: a live bot learns it through the game's own recipe book
(same checks as using the item), a simulated bot gets it in its crafting model (shot recipes and wearable D+ gear
recipes only; others are refused with the reason). Recipe items can also go into a live bot's bag. What the **Bag** slot gives is a plain bag item the bot sells or uses as usual; a simulated bot weighs gear at once (it goes on when it beats what it wears) and puts a potion, shot, arrow or Scroll of Escape into its supply counts, a live bot weighs gear at once too (its own bag look; in a fight at the next one).

It needs the game folder opened (the monitor writes next to the snapshot) and `GiveItems = True` in the module's
settings. The server sends give data only for bots the monitor asks about, so the first press asks (the `describe`
list of `LivingPopulation-requests.json`) and the picker opens with the next snapshot. The gift goes into the `give`
list of the same file; the server answers in `LivingPopulation-give-results.json` and the monitor shows the answer when
it appears. While the server is off, requests wait in the file and apply at the next start; once the server has written
a newer snapshot, a request with no answer a minute later is shown as lost. The monitor never overwrites a requests file
it cannot read (it says so instead), and when it writes the file back it drops the gifts the server has answered, so a
gift the server took meanwhile is not applied again after a restart. **Enchant:** gear given to a slot, or to a live bot's bag, can carry an
enchant level (an "Enchant" box appears for it; the sentence says "+6 X"); the server refuses a level above its own limit or an item
the game cannot enchant. While the picker waits for the server it says "Waiting for the server..."; after 30 seconds without an
answer it says the server isn't answering. **Server off:** when the newest snapshot is older than 30 seconds the picker opens at
once from that snapshot and the item catalog, with every item listed (only the running server works out what a bot may take) and the
worn gear labelled "at last snapshot"; the gift is queued in the requests file and applies when the server starts. The item list comes from
`LivingPopulation-itemcatalog.json`, written by the module at start from the server's own item data (custom items included).

## Living Population

The section of the sidebar for the bot simulation: **Overview**, **World map**, **Bots**, **Rankings**, **Clans**, **Market**,
**History** and **Settings**. Everything but History reads the snapshot the module writes; **History** replays the
analysis export.

**History** (`AnalysisExport = True` in `module.ini`, test servers) reads the files next to the snapshot (`game/log`) from the
folder you already picked: `LivingPopulation-samples.csv`, `-decisions.jsonl` and `-economy.jsonl`. When a file passed the
size cap its older copies are `.1`, `.2` ... (every full file becomes the next number; nothing is replaced); they are read oldest
first and the live file last. **Run** picks the current run or one archived in `LivingPopulation-runs/<stamp>/` (when the
current run has no samples, the newest archived run is opened); **Compare with** picks a second run. The current run is read
again when you come back to the page after a minute; **Reload runs** reads everything again. Nothing is written and nothing
is fetched from the network. The views:

- **Replay** - a sim-time slider and **Play** over the bots' sample rows, on the World map's own map (the page borrows it:
  `world-map.png`, calibration, camera, colours), with its filters, roster and bot card (the card shows the bot's decisions up
  to that moment, and **Why: its decisions** opens them). **Trail of the selected bot** draws its last 60 steps. Bots in a run
  with `x,y` columns sit where they were (`pos_kind` `live`, `fight`, `travel`, `zone`, `town`); an older run without them
  is placed at its zone or town from `modules/living-population/data/zones.xml`, marked estimated. Clans, deleting bots and
  the population controls are not part of a run and are hidden.
- **Why** - one bot's decisions, each with the option the planner chose and the options it weighed (goal, priority, reason,
  blocker), a text filter and "only decisions that show their options". **On map** jumps to the Replay at that moment.
- **Hot vs cold** - live (hot) against modelled (cold) hunting rates per zone and 5-level band and per bot. Rates are per
  hunting sim-hour from counter changes between samples of one bot in one zone. A side with under 1 hunting bot-hour,
  under 10 kills or (zone rows) under 2 bots is greyed and flagged "too small to judge".
- **Compare** - run A against run B for the bots they share (matched by name) and per class: the difference A minus B with a
  95% bootstrap interval (per bot over the run's 12 equal time windows, per class over bots). A row whose interval contains 0 says "not distinguishable from noise".
- **Economy history** is not a History view: it is drawn inside the **Market** page, below the market tables (shown when there is market data, an economy file, or archived runs) (adena held and
  created/removed per sim hour, stock per town, item prices, shots wanted against fired, shot stock), for the run picked there
  (the current run by default), with its own run picker and **Reload**.

Big runs stay responsive because the files are read in 4 MB chunks, one file at a time (the desktop launcher's bridge holds a
whole file in memory per file), and kept bounded while reading. **Rates** (Hot vs cold and Compare) are summed from every raw row as
it streams, so thinning never changes the totals: hunting-span sums per bot, per zone, 5-level band and phase, and both views are
exact. For Compare the run's time span (first sample time from the start of the oldest file, last from the end of the live file, read
before streaming) is cut into 12 equal time windows and each hunting span is added to the window its end time is in, so a bot's
resampling blocks are exact at any run size. A bot's rows are assumed to arrive in time order. The "two intervals apart" rule reads
the `interval_ms` column the export writes on every sample row (the interval the bot's next sample is scheduled by), so a change of
`AnalysisSampleMinutes` in the middle of a run is exact. Only a run from before that column existed falls back to an estimate, the
median gap of the first 20,000 raw rows once at least 1,000 gaps were seen; that estimate follows a later change of the setting with a lag
(checked every 500 gaps; it switches when two batches in a row agree, and only the spans after the switch use the new interval).
**Replay detail** (top of the page, remembered in this browser) sets how many sample rows the replay keeps per run: 100k, 300k
(default, about 100 MB per run, so two runs for Compare stay near 200 MB), 1M (about 330 MB per run) or all rows (no limit; a very large
run can exhaust the browser's memory); changing it reads the shown runs again. Past the limit the replay keeps every n-th row of a bot, plus the rows where its activity, zone or phase changes, and
each bot's first and last row. Whenever the budget is passed the stride doubles and the held rows are thinned to match, so change
rows are thinned evenly over the whole run (the stride stops growing at 2^30; with very many bots changing activity every sample the replay can then hold more rows than the limit, and the status line says so). Per bot at most max(10, 2 x 40,000 / bots) decisions (up to 2,000) are kept while
reading (the first considered ones, a seeded sample of the rest, and its first and last), then 40,000 in total; the economy file is
decimated evenly to 1,500 snapshots and always keeps the first and the last. The status line names each run's counts ("Run A: ...",
"Run B: ...") and how much of the replay was thinned. A hunting span that ends with the bot dead counts, with its death, in Hot vs
cold (and in the live-vs-model table of `tools/livingpop_report.py`). Run `node tests/js/living_history_test.js` for the rules.

## Safety

For `.ini` files, saving only rewrites the **value** of keys that already exist, preserving every
comment, banner and blank line exactly (the same approach the in-game `//rates` panel uses). A key
that isn't in your file yet (older install) is appended at the end of that file. Nothing is
reordered or deleted.

`PhantomPlaystyles.xml` is held to the same standard, and then some. That file's header and
per-lineage comments are most of its value, so the editor never re-serialises it as XML: every line
keeps its original text and is only rewritten if you actually edit it. Editing one condition
changes exactly one line, and a row's own explanatory comment moves with it when you drag it.

On load the panel proves this to itself - it re-serialises the file it just read and compares byte
for byte. **If it can't reproduce your file exactly, editing is disabled** and it says so, rather
than risk reformatting something you hand-tuned. The **Self-test** button re-runs that check and
reports the first differing line.

Both parsers are covered by `tests/js/playstyle_editor_test.js`, which runs the panel's real code
against the shipped data files.

## Changing the editor (developers)

`index.html` is generated. Its sources are in `src/`: `index.template.html` is the page, and each
`<!--@include name-->` line in it is replaced by the file `src/name` (`styles.css`, `config.js`, `files.js`,
`config-ui.js`, `living-monitor.js`, `config-nav.js`, `playstyles.js`, `botclans.js`, `utils.js`,
`populations.js`, `startup.js`). Edit those files, then run `python3 tools/l2admin/build_editor.py` and
commit the sources and `index.html` together. `python3 tools/l2admin/build_editor.py --check` fails when
they do not match. Each `.js` file in `src/` must parse on its own (the build script checks this when
node is installed), so do not let a function open in one file and close in another. Also, `tools/gen_ini_defaults.py` writes the shipped defaults into `src/config.js` and
rebuilds `index.html`. Players still get the single `index.html`; `src/` and the build script are not packed.

The item icons are generated too: `python3 tools/build_item_icons.py --icons <folder>` reads each item's icon name from
`dist/game/data/stats/items` and packs the matching PNGs from the client's Icon folder (exported to PNG) into
`item-icons.webp`, with `item-icons.js` saying where each item id's icon sits. Run it again when items or their icons
change, and commit both files.
