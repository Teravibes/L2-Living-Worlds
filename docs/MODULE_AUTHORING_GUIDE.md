# Module Authoring Guide

This is the practical guide for writing a module for this server. If you want to add an optional feature, this
is the document to follow. The architecture behind it is in `docs/MODULE_FRAMEWORK.md`; you do not need to read
that to write a module, but it explains why the rules below exist.

A module is an optional feature the operator can install, enable, disable, and remove as one self-contained
directory, without rebuilding the server. Taming, a fishing system, a minigame, a custom shop: all of these are
modules and all follow this guide.

## Scope: this is server-side modding

A module changes what the server does. It can add scripts, config, gameplay rules, NPCs, and datapack
definitions the server owns. It cannot add new client assets. New icons, models, sounds, animations, or
interface windows need changes to the game client, which this framework does not install. If your idea needs a
new icon or model to exist on the client, that part is out of scope for now.

## The one rule

Never edit a stock game class. Not `Formulas`, not `Pet`, not a packet handler, not `MasterHandler`, not
`ConfigLoader`. Everything your module does, it does from its own directory by going through the `ModuleContext`
the platform hands you, or through the event system. If you find yourself wanting to change a stock class, stop:
that is a request for a new platform hook, not something you put in your module. Raise it with the core team.

Why: a module that edits a stock class is compiled into the server jar. It cannot be turned off without a
rebuild, it can collide with other modules, and it cannot be cleanly removed. The whole point of a module is
that it can.

You will still use ordinary game types such as `Player`, `Npc`, `Skill`, and `Item` directly. The framework
does not wrap those. It only asks that the supported extension operations, registering listeners and handlers,
reading config, contributing hook rules, go through `ModuleContext`.

## The mental model

- The platform is the server engine. It offers a fixed set of places to plug in, reached through
  `ModuleContext`.
- Your module is one directory of scripts, config, and data that plugs into them.
- Installing your module is placing your directory under the modules root. Removing it is deleting that
  directory.
- A master switch in your config decides whether your module does anything at all.
- Enabling or disabling a module takes effect on the next server restart. There is no hot toggle.

## Anatomy of a module

Everything your module owns lives in one directory:

```text
game/modules/<id>/
  module.json        # your manifest: what your module is and what it owns
  config/
    module.ini       # your settings, including the on/off switch
  scripts/
    <Entry>.java     # entry point: implements GameModule, checks the switch, registers behavior
    ...more classes
  data/              # your item, skill, NPC, HTML, multisell files
  sql/
    install.sql      # only if you need database tables
    remove.sql       # only if you have tables, the opt-in cleanup
  MODULE.md          # short notes for whoever maintains the server
```

Keep everything your module owns inside this directory, and list it in `module.json` with paths relative to the
directory. Never point a manifest path outside your directory. The platform rejects absolute or traversing
paths, and the launcher will never delete a path you name by hand.

## Step by step: your first module

### 1. Pick an id and reserve your ranges

Choose a short lowercase id, for example `fishing`. Use only lowercase letters, digits, and hyphens, for
example `beast-taming`. It becomes your directory name, so it must be a valid directory name, and it becomes
your Java package (see step 3), so keep it simple. Check the reserved range registry in `MODULE_FRAMEWORK.md`
section 7 and pick a free block for any items, skills, or NPCs you will add. You record these in the manifest
so the platform can stop two modules, or your module and the base game, from colliding. The registry is a
convenience for picking a free block up front; the real enforcement is the boot-time collision check. It refuses
both sides of an overlap between two enabled modules, and for items, skills, and npcs it also refuses a module whose
reserved range hits an id the stock or custom datapack already owns. Reserve only what has an id space: items,
skills, and npcs. Spawns reference npc ids and multisell references item ids, so they are resources you ship but not
ranges you reserve.

### 2. Create your config and switch

Your config file is always `config/module.ini`, a fixed name the platform looks for inside your module
directory, just as your manifest is always `module.json`. You do not name it after your module and you do not
declare it in the manifest.

`config/module.ini`:

```ini
# Fishing module
# Master on/off switch. With this false the module does nothing and the server is stock.
Enabled = False

# Your own settings.
BiteChance = 40
```

The first key is your master switch. Everything your module does is gated on it. The platform loads this file
for you and exposes it through `context.config()`. You do not write a Java config class and you do not edit any
central loader.

### 3. Write the entry point

Your entry point implements `GameModule`. The platform calls `onEnable` at startup and hands you a
`ModuleContext`. Check the switch first, and only then register anything.

Your Java package is `modules.<id>`, with any hyphens in the id removed, so `fishing` uses `modules.fishing`
and `beast-taming` uses `modules.beasttaming`. This mirrors where your scripts live under
`modules/<id>/scripts/` and keeps your classes from colliding with the base game or any other module. Do not
place module code in the stock `custom.*` datapack packages.

```java
package modules.fishing;

public final class FishingModule implements GameModule
{
    @Override
    public void onEnable(ModuleContext context)
    {
        if (!context.config().getBoolean("Enabled", false))
        {
            return; // Switch off: register nothing, behave as stock.
        }

        // Register through the context. Everything you register is tracked to your module.
        context.events().register(...);
        context.handlers().register(...);
        context.hooks().register(...);
    }
}
```

If the switch is off, `onEnable` returns immediately and the server is unchanged. Every module must behave this
way.

### 4. Attach your behavior

Use the right extension point for what you need. See the decision table below. Register through
`context.events()`, `context.handlers()`, or `context.hooks()` so the platform can track and, later, manage
your registrations.

### 5. Declare your data

Put your item, skill, NPC, HTML, and multisell files under your `data/` directory and list them in the manifest
`resources` block. The platform gives your resource roots to the data loaders so your definitions load. Do not
place your data in the stock datapack folders.

Note on current status: module resource roots are platform work in progress. Until they are in place for the
loader you need, a feature that requires new datapack definitions is not yet a fully isolated module. An early
prototype may temporarily keep namespaced XML in the stock roots, but that is a migration state, not the
supported way to package a module. Do not treat stock-root data as an approved workflow.

### 6. Write the manifest

`module.json` declares what your module is and everything it owns. See the reference below.

### 7. Test both off states

Before you call it done, verify two things, each after a restart:

- With `Enabled = False`, the server behaves exactly as stock.
- With your module directory removed, the server behaves exactly as stock.

If either changes stock behavior, your module is leaking, usually because something registered before the switch
check, or because you touched a shared file.

## Choosing where to plug in

Match your need to an extension point. Reach for the first row that fits.

| You want to... | Use | Needs platform work? |
|---|---|---|
| React to a game moment (login, kill, item equip, skill use, zone, clan, death) | `context.events()` | No, events exist |
| Handle a custom item being used | `context.handlers()` with an `IItemHandler` | No |
| Handle a bypass link from an html window | `context.handlers()` with an `IBypassHandler` | No |
| Add a voiced command (a dot command in chat) | `context.handlers()` with an `IVoicedCommandHandler` | No |
| Add an admin command | `context.handlers()` with an `IAdminCommandHandler` | No |
| Add a custom skill effect or target type | `context.handlers()` with an effect or target handler | No |
| Add a Community Board page and its navigation button | `context.handlers().registerBoard(handler)` and `registerBoardTab(label, bypass)`, or `registerBoardTab(label, bypass, shown)` to hide the button while `shown` returns false | No |
| Replace a stock board page (Buffer, Gatekeeper, Merchant, Delevel, Premium) | `context.handlers().replaceStockBoard(StockBoard.X)` | No |
| Make your page the board home | `context.handlers().setBoardHome(command)` | No |
| Add an NPC, quest, or spawn behavior | A normal script in your `scripts/` directory | No |
| Bring a saved character into a player's party, run by the party AI | `context.companions()` | No, the service exists |
| Send a phantom, or a group, after a player to fight them once | `context.encounters()` | No, the service exists |
| Scale damage by your own rule | `context.hooks()`, combat multiplier hook | Yes, if the hook does not exist yet |
| Key a creature's data by its physical object, not its template | `context.hooks()`, entity data resolver | Yes, if not built yet |
| Reinterpret a client request the client cannot be changed to send | `context.hooks()`, packet pre-dispatch | Yes, if not built yet |

The last three rows are platform hooks. If the hook your feature needs does not exist, do not edit the stock
class to get the behavior. Ask the core team to add the generic hook. Once it exists, your module attaches to it
like any other. If two modules attach to the same hook, order is by manifest `priority` (higher first), then by
module id, so behavior is deterministic.


### Quests and scripts in a module

A module creates its `Quest` or `Script` objects in `onEnable` (for example `new MyQuest()`). The stock loader sets a
"current script" only while it runs a stock script's `main`, so a module quest has none: `getScriptFile()` is `null` and
`reload()` of it only logs a warning (restart the server or reinstall the module to change it). Listeners, timers and
quest states work as in a stock quest.

Html for a module quest: the module `html` resource is not wired, and `showHtmlFile("x.htm")` looks under
`data/scripts/<the quest's package path>/`, which a module does not have. What works: build the page as a string and send it
with `NpcHtmlMessage.setHtml`, or pass a path that starts with `data/` (relative to the server folder, for example a stock
page such as `data/html/villagemaster/30066.htm`).

Class master link (adding a custom class change to a stock village master): in a `Script`, call `addFirstTalkId(<master npc id>)`.
In `onFirstTalk`, read the stock page with `HtmCache`, add your link for players who qualify and return the text; for
everyone else call `npc.showChatWindow(player)` and return `null`. The limit: the link is only on the master's first page.
Pages the stock script builds after a click cannot be changed, and two modules with first-talk on the same NPC both fire,
the last one wins.
## Community Board pages

- Register a page with `registerBoard(handler)`. Commands are matched by prefix, so a command that starts with, or is the start of, a registered one is refused, and the module with it. Add its navigation button with `registerBoardTab(label, bypass)`; build the page from `navigation.html` and replace its `%navigation%` marker like the stock pages.
- Replace a stock page with `replaceStockBoard(StockBoard.BUFFER | GATEKEEPER | MERCHANT | DELEVEL | PREMIUM)`. While any module replaced a page, its navigation button is hidden (whatever `CommunityHideDisabledButtons` says) and its stock commands and `_bbstop;<page>/` pages are refused: `_bbsbuff` and `_bbsheal`, `_bbsteleport`, `_bbsmultisell`, `_bbsexcmultisell` and `_bbssell`, `_bbsdelevel`, `_bbspremium`. Register your own page and tab as above, and do not give it a command that starts with one of those. Never flip the stock `CommunityBoard.ini` settings from a module.
- Make your page the board home with `setBoardHome(command)`, the command of a page you registered. Alt+B, the window's Home tab and the navigation Home button then open it instead of the stock home. If several modules set one, the first by `priority` (higher first), then by module id, wins. It applies only while `BBSDefault` in `General.ini` is the stock `_bbshome`: an owner who changed it keeps their choice. Link back to your home from your pages with your own command.
- Both calls do nothing until a module makes them; with none registered the board is stock.

## Reacting to game events

`context.events()` registers a callback for a game moment on one of four scopes: `onGlobal` hears every
occurrence, `onPlayers` only those on players, `onNpcs` on any npc, and `onMonsters` on monsters. Pass the
`EventType` and a callback that takes the matching `On*` event holder. The event type and the holder type must
line up, the same rule the core event system uses.

```java
@Override
public void onEnable(ModuleContext context)
{
    if (!context.config().getBoolean("Enabled", false))
    {
        return;
    }

    context.events().onPlayers(EventType.ON_PLAYER_LOGIN, (OnPlayerLogin event) ->
    {
        event.getPlayer().sendMessage("Welcome back.");
    });
}
```

Your listener is owned by your module and recorded with the rest of your registrations, so the platform can
report what you contributed. Reach for an event before asking for a new platform hook: if the moment already
fires an event, you need no core change. For a moment tied to one specific npc, such as talking to a single quest
giver, use a normal script or quest in your `scripts/` directory rather than a global listener.

## Choosing support skills

`context.support().addSkillChooser((supporter, target, category, chosen, options) -> ...)` picks the heal, party heal
or cleanse a phantom support uses. Return a skill from `options` or `null`. `context.support().addBuffFilter((supporter,
buffs) -> ...)` drops or reorders the buffs it keeps up. The server still decides when and who. See
`docs/MODULE_FRAMEWORK.md` section 3.11. Scripts compile at Java 8 source level, so write the chooser as a lambda or
an anonymous class, not with newer syntax.

`context.support().addSupportBands((supporter, target, kind, raid) -> ...)` sets per party member when a healer heals
and an Elder recharges: return `SupportBand.of(60, 90)` to start under 60% and top up to 90%, `SupportBand.off()` to
leave the member to emergencies only, or `null` for the server's rules. Use the `raid` flag for a separate raid band.
The server still picks the target over the whole party and the skill. See `docs/MODULE_FRAMEWORK.md` section 3.11.

`context.support().addBuffPlanner((supporter, target, chosen, known) -> ...)` picks the buffs a supporter keeps up on
each target, from every buff it knows; `addGroupBuffCheck((supporter, buff, reached) -> ...)` can skip a party buff,
chant, song or dance that would reach someone (return `false`); `addFreeCast((caster, skill) -> ...)` makes casts cost
no MP and no items. The server still buffs on its own schedule. See `docs/MODULE_FRAMEWORK.md` section 3.11.

`context.clans().onTithe(tithe -> ...)` is told of each clan bot's tithe (bot id and name, clan id, adena) and
`context.clans().onDeposit(deposit -> ...)` of each payment into a clan warehouse, with an id that is never reused and
each bot's share of it. See `docs/MODULE_FRAMEWORK.md` section 3.12.

## Listing the skills an AI can use

A module that shows or toggles the skills of a phantom or an alt can ask the core the same questions the AI asks:

- `PhantomPlaystyleData.getInstance().getPlaystyle(classId, role)` lists the class tactics.
- `PhantomSkillChecks.isFallbackCandidate(skill)` says whether the skill fallback may ever cast a learned skill
  (`isFallbackCandidate(skill, true)` for an Olympiad match, where area attacks also count). A skill the playstyle lists
  is left to the playstyle, so skip those yourself.
- `PhantomPartyManager.isRequestSkill(member, skill)` and `PhantomBuddyManager.isRequestSkill(buddy, skill)` say whether
  a party member or a buddy casts the skill when asked in chat.

These check fixed facts about the skill only. Whether it can be cast right now (MP, reuse, range) is decided in combat.

## Measuring damage and healing

Register through `context.damage().addListener((attacker, target, damage, skill, dot) -> ...)` or
`context.damage().addHealListener((healer, target, amount, skill) -> ...)`. Damage measures actual native HP/CP loss,
including CP-only hits. Rejected damage, MP absorption and overkill contribute nothing. A transfer is credited to
its actual recipients. Reflected damage names the reflector as `attacker` and reports `skill = null`, including
transferred damage; the original caster's skill is never credited to the reflector. Auto attacks also have a null
skill. To tell the two apart, call `ModuleDamage.isReflected()` inside the listener: it is true only for reflected
hits. The finishing hit reaches listeners before the native death event, so a death recap can use it.

Healing covers successful instant `HEAL` effects of non-static skills, including SELF effects. Static/item heals,
recovery herbs, periodic healing, regeneration and HP redistribution are excluded. A skill with multiple heal effects
may emit multiple callbacks. Keep callbacks quick and non-blocking; treat creatures as read-only observations.
Registrations are tracked against your module and apply the same restart-based disable/removal rules as events.

`context.damage().addLaunchListener((caster, skill, targets) -> ...)` is told when a cast really launches: its cost is
paid and its effects are about to be applied, so a cast that was stunned, interrupted or aborted never reports
(`ON_CREATURE_SKILL_USE` fires at cast start instead). `targets` may be empty for aura skills. It runs on the native
thread: keep it quick. A listener that throws is logged and skipped.

## Reading your config

Read every tunable through `context.config()`: ids, chances, costs, and toggles. Never hardcode them. This lets
the operator tune your feature without touching code, and keeps everything about your feature inside your module.

## Items, skills, NPCs, and data

- Put your definitions in your `data/` directory and list them in the manifest `resources` block.
- Use only the id ranges you reserved. Do not reuse another module's ids, and do not reference another module's
  ids from your code.
- Keep your html, multisell, and other assets under your directory so removal is a clean delete.

## If you need a database

- Add your tables in `sql/install.sql`. Make them additive and give them a name clearly tied to your module.
- Make the script idempotent: use `CREATE TABLE IF NOT EXISTS`. The platform runs it on every enable, before your
  code, so your tables exist when `onEnable` runs. A statement that fails (for example a plain `CREATE TABLE` for a
  table that already exists) fails the install and refuses your module, so keep it safe to re-run.
- List those tables and your scripts in the manifest `database` block.
- Never change a stock table's structure. Store your own data in your own tables.
- Provide `sql/remove.sql` for the operator's opt-in cleanup. The platform never runs it on its own, and never drops
  your tables on a normal disable or remove, because they can hold player progress.

## Dependencies and conflicts

If your module needs another to be present, or must not run alongside one, declare it. Both are arrays of plain
module ids:

```json
"dependencies": [ "taming-core" ],
"conflicts": [ "another-pet-system" ]
```

The platform validates these at startup, before any module registers. Your module is refused with a clear message
when a dependency is missing, is installed but disabled, or was itself refused (the failure cascades down the
chain), when you declare a conflict with an enabled module, or when your dependencies form a cycle. Only enabled
modules count: a dependency that is installed but switched off is treated as missing, and a conflict with a
switched-off module is harmless. There is no automatic downloading or installation. Keep dependencies simple.

Version-qualified dependencies (requiring a specific version of another module) are not parsed yet in V1: a
dependency is an id only. Use plain ids for now; version predicates are a later addition.

## Enable, disable, and remove: what your code must honor

- Disable means your master switch is false. On the next restart your module registers nothing and changes
  nothing. Data already stored stays.
- Remove means your directory is deleted while the module is disabled or the server is stopped. Because
  everything you own is in your directory, this is a clean delete. Your tables are only dropped if the operator
  explicitly asks.
- Your module must never assume it is always on. Guard `onEnable` with the switch, and expect changes to apply
  only after a restart.

## The manifest reference

```json
{
  "id": "fishing",
  "name": "Fishing",
  "version": "1.0.0",
  "apiVersion": "1",
  "entrypoint": "modules.fishing.FishingModule",
  "description": "Catch fish at water's edge for rewards.",
  "author": "yourname",
  "priority": 100,
  "dependencies": [],
  "conflicts": [],
  "resources": {
    "items": ["data/items"],
    "skills": ["data/skills"],
    "npcs": ["data/npcs"],
    "spawns": ["data/spawns"],
    "multisell": ["data/multisell"],
    "buylists": ["data/buylists"],
    "teleporters": ["data/teleporters"],
    "enchantscrolls": ["data/enchantscrolls"],
    "hennas": ["data/hennas"],
    "pets": ["data/pets"],
    "zones": ["data/zones"],
    "routes": ["data/routes"],
    "mapedits": ["data/mapedits"]
  },
  "reserves": { "items": [[9400, 9419]], "skills": [[9400, 9409]] },
  "database": { "install": "sql/install.sql", "remove": "sql/remove.sql", "tables": ["fishing_log"] },
  "hooks": []
}
```

- `id`, `name`, `version`, `author`, `description`: what your module is. The id is your directory name.
- `apiVersion`: the modding API version you built against. The platform checks it before enabling you.
- `entrypoint`: your `GameModule` class.
- `priority`: your order relative to other modules for hooks and loading. Higher runs first, ties break by id.
- `dependencies`, `conflicts`: startup validation, as above.
- `resources`: your data directories, relative to your directory, given to the data loaders. Each entry is a
  folder (for example `data/items`), and the loader scans the `.xml` files in it. Glob patterns are not supported
  in V1. The item, skill, npc, spawn, multisell, buylists, teleporters, enchantscrolls, hennas, combinations, pets, zones, routes, mapedits, classes, playertemplates, skilltrees, enchantskilltrees and ensoul loaders read these today.
  HTML is not wired as a resource root yet: build dialogue as a string in your script (`NpcHtmlMessage.setHtml`) for
  now. The data types below use the stock file formats:
  - `buylists`: one file per list, named by the list id like `data/buylists` (`1234.xml` or `0001234.xml`), with
    `<item id price count restock_delay>` rows and `<npcs><npc>id</npc></npcs>`.
  - `teleporters`: files like `data/teleporters` (`<list><npc id><teleport type name><location .../>`), subfolders
    scanned. A `location` may carry `minLevel` and/or `maxLevel` (stock files too): a character outside the range
    gets a message and is neither charged nor moved. A module list with the npc id and list name of a loaded list
    adds its places to that list (`module-places-merge`): a place whose name the list already has is skipped and logged, the
    one already there wins; a new list name is added whole.
  - `hennas`: `<henna dyeId ...>` rows like `data/stats/hennaList.xml`, any `.xml` name, subfolders scanned. Key: `dyeId`.
  - `combinations`: recipes of the Classic client's item combine window, any `.xml` name, subfolders scanned:
    `<list><item one two chance><reward id count type="ON_SUCCESS"/><reward id count type="ON_FAILURE"/></item></list>`.
    Inputs are ordered (`one` goes in the first slot), `chance` is 0-100, both rewards are required, `count` defaults to 1.
    Key: `one` + `two`. The stock datapack has none. An entry with an unknown item or a bad number is skipped with a log line.
  - `pets`: pet files like `data/stats/pets` (`<pets><pet id itemId>`, key: the pet npc id), flat folder. The same folder
    may hold pet skill files like `data/PetSkillData.xml` (`<list><skill npcId skillId skillLevel>`; key: npc id, skill
    id and level, so a module may add skills or levels to a stock pet but not change a stock row).
  - `zones`: files like `data/zones` (`<list><zone type id ...>`), flat folder, including `NpcSpawnTerritory`
    zones. Key: the zone `id` (give every module zone an id; a zone without one gets a dynamic id and never clashes),
    for spawn territories the `name`. Zone ids are shared by all zone types.
  - `routes`: NPC walking routes like `data/Routes.xml` (`<routes><route name repeat repeatStyle>`, with `<target>`
    rows), any `.xml` name, subfolders scanned. Key: the route name; a skipped route skips its targets too. This is not
    the bot route folder `data/routes` read by `RouteData`.
  - `classes`: `<list><class id name race type parent mirror [playerOnly] [olympiad] [neverSubclassed]>` with optional
    `<removedSkill id/>` children (xsd `customClasses.xsd`). Ids 197-255 only (59 slots); `race` is HUMAN, ELF, DARK_ELF,
    ORC or DWARF; `type` is fighter, mage or summoner; `parent` is a stock class or a custom class defined earlier (0 for
    none); `mirror` is the stock class whose categories, trainers, hennas, quest rewards, subclass rules and lobby look
    the new class copies. `playerOnly` defaults to true (bots never take it); `olympiad="true"` lets it count as a hero
    class; `neverSubclassed="true"` keeps it off the subclass list. `removedSkill` rows are taken out of the class's
    skill tree, at class change and at login, and are inherited down the custom parent chain. Key: the class `id`; a
    higher-priority module replaces a lower one. An undefined slot behaves as a parentless Human fighter.
  - `playertemplates`, `skilltrees`, `enchantskilltrees`: stock formats (`data/stats/players`, `data/skillTrees`,
    `data/EnchantSkillGroups`-style rows). `playertemplates` and `skilltrees` may only define custom classes; a custom class
    with no template uses its mirror's. Key: class id (enchant rows: skill id and level).
  - `ensoul`: runes, the Classic client's soul crystals in one weapon (stock has none). `<list>` files, any `.xml` name,
    with `<fee crystalType="NONE|D|C|B|A|S">` holding `<insert|replace|remove slot itemId count/>` lines (slot 1 and 2
    normal, 3 special; `remove` may repeat per slot), `<option id name [group]>` abilities (body as an augmentation option; own
    id space; the stat `healPower`, also usable elsewhere, is a flat amount added to the wearer's own `Heal` effects),
    `<stone id slotType="1|2"><option id/></stone>` rune items and
    `<weapons normal="0-2" special="0-1" [free="true"]>71 72 73-76</weapons>`. Keys: grade, option id, rune item id,
    weapon item id. A weapon in no row has no slot; a row naming an unknown item or option, or a bad count, is skipped, except
    that a `weapons` row skips only its unknown item ids.
    Two abilities with the same `group` (a number: the client's option type) never go on one weapon; where either has
    no `group`, the `name` decides. A multisell exchange moves runes to the product's slots and gives the rest back. Open the windows with
    `P110EnsoulPackets.open(player)` / `openExtraction(player)`, or the NPC links `show_ensoul_window` and
    `show_extract_ensoul_window`. Classic client only.
  - Class master (stock village masters): the html resource is not wired, so a module cannot replace a stock master's
    page. A module script can still add its own link: `addFirstTalkId(<master npc id>, ...)`, and in `onFirstTalk` read the
    stock page with `HtmCache` (`data/html/villagemaster/<id>.htm`), add the link for players who qualify and return it;
    for everyone else call `npc.showChatWindow(player)` and return null. Limits: pages the stock script builds after the
    first click cannot be changed, and two modules with first-talk on one NPC both fire, the last one wins.
  - `mapedits`: `<mapEdits>` files (no xsd), any `.xml` name, subfolders scanned, that hide or move stock data:
    `<skipSpawn npc x y z/>` (one fixed spawn line, written with x, y, z: the only entry that skips a fixed line, even
    inside a zoned block), `<skipSpawn npc zone/>` (that npc's area lines, written without x, y, z, in a spawn block with
    this `zone`, or for a `zones="a;b;c"` group block its whole `zones` string), `<skipArea zone/>` (every area line of
    every block with that zone; fixed lines in the block stay), `<teleport npc list x y z toX toY toZ/>` (move that location of a stock list) and
    `<teleport npc list x y z delete="true"/>`. A skip never touches the spawn files of the module that declares it; zone
    outlines still register. An entry that matches nothing, an unknown element or a missing attribute logs a warning and
    is ignored. With no module declaring `mapedits`, spawns and teleporters load exactly as stock.
  - `enchantscrolls`: `<enchant id targetGrade maxEnchant ...>` rows like `data/EnchantItemData.xml`, any `.xml`
    name. The scroll item must exist and be an enchant scroll type (`SCRL_ENCHANT_WP` and the like).
  - `options`: augmentation options, `<option id ...>` rows like `data/stats/augmentation/options`, any `.xml` name, ids
    above 0 (0 means no option; a stock option's id wins). Jewelry takes these through the `JewelryAugment` hook
    (`model/options/JewelryAugment`); there is no stock xsd for them, so the server prints one parser "Error" line per
    file and still loads it.
  The server validates these files against the stock xsd, so start each with the stock header and a schema path
  relative to the file. For a file directly in `modules/<id>/data/<folder>/` that is
  `xsi:noNamespaceSchemaLocation="../../../../data/xsd/buylist.xsd"` (`teleporterData.xsd`, `enchantItemData.xsd`
  for the others), with one more `../` per subfolder.
  Stock always wins: a module entry with the same key as a stock one (multisell list id; buy list id; npc id plus list name; scroll id; the
  keys of the types above)
  is skipped, and the server log names both files and the module. Pick free ids and new list names. A new list name
  on a stock npc is added next to its stock lists. Between two modules the higher priority wins. Files inside one module
  load in name order. `//reload buylist`, `teleport` and `enchant` re-read module files too.
- `reserves`: every id range you use. This is what stops collisions.
- `database`: your install script, your opt-in cleanup script, and the tables you own. Omit if you have none.
- `hooks`: the generic platform hooks your module contributes to, by name (for example `combat-multiplier`).
  Omit or leave empty if your module uses only events and handlers. See `MODULE_FRAMEWORK.md` section 3.4 for
  the available hooks and how their order is resolved.

Every path is relative to your module directory. Absolute or traversing paths are rejected.

## Checklist before release

- [ ] Everything the module owns lives under its directory and is listed in the manifest with relative paths.
- [ ] No stock class is edited. No shared file is edited except through a published hook.
- [ ] The entry point checks the enable switch before registering anything.
- [ ] All registrations go through `ModuleContext`.
- [ ] All ids come from a reserved range recorded in the manifest.
- [ ] Any database tables are additive, namespaced, and listed, with an opt-in remove script.
- [ ] Verified after a restart: switch off behaves as stock, directory removed behaves as stock.
- [ ] `MODULE.md` explains what the module does and how to disable and remove it.

## Anti-patterns, and why they fail

- Editing a stock class to add your logic. It compiles into the jar, cannot be turned off without a rebuild, and
  cannot be cleanly removed. This is exactly what the framework replaces. The delivered taming prototype did
  this in about twenty stock classes; that is the shape to avoid.
- Hardcoding an id or a rule inside a stock method. It hides your feature where no one can find or remove it, and
  it collides with other features.
- Registering behavior before checking the switch. The operator turns your module off, restarts, and it is still
  running.
- Placing files outside your directory, including data in the stock roots as a permanent choice. Removal cannot
  find them, so they linger after uninstall.
- Pointing a manifest path outside your directory. It is rejected, and it is how uninstall accidents happen.
- Dropping player tables on disable. You destroy progress the player expected to keep.
