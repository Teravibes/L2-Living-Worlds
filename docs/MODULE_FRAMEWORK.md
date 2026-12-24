# Living World Module Framework

This document defines the module framework for this server: the platform contract that lets any optional
feature be installed, enabled, disabled, and removed as one self-contained unit, without editing stock game
code and without rebuilding the server to turn a feature off.

It is the architecture and specification. People writing a module should read
`docs/MODULE_AUTHORING_GUIDE.md`, which is the practical how-to built on this contract.

The server here is a single-player Living World, so the operator and the player are the same person. When
this document says the operator installs or removes a module, that is the player deciding what they want.

## Scope: server-side gameplay modules

V1 is a server-side gameplay module framework. A module can add and change server behavior: scripts, config,
gameplay rules, NPCs, and datapack definitions that the server owns. It cannot ship new client assets. New
icons, models, animations, sounds, textures, and interface windows require changes to the game client, which
is a separate future installation concern and is out of scope here. A launcher package format that carries a
`server/` and a `client/` side may come later; this framework is the server side of it.

## 1. Goals and principles

1. A feature is a self-contained package under one directory. Installing it is placing that directory. Removing
   it is deleting that directory.
2. Turning a feature on or off never requires recompiling the server. It requires a restart (see section 4).
3. A module never edits stock game classes. It attaches only through published extension points.
4. The framework is general and mandatory. Every optional feature is built this way, not just the first one.
5. Removing a module leaves the server behaving exactly as if the module had never been installed.
6. Player data is never destroyed silently. Disable keeps data. Removal deletes the module directory. Deleting
   stored data is a separate, explicit, opt-in action.

## 2. The platform and the module: the central split

The word "core" hides two different things, and keeping them apart is the whole idea.

- The platform is the server engine, compiled into `GameServer.jar`. It publishes a fixed set of extension
  points, the modding API, exposed to modules through a stable `ModuleContext`. Only the core team changes the
  platform.
- A module is an optional feature that plugs into those extension points. It ships as scripts, config, data,
  and optional SQL. Anyone can write one. A module never contains an edit to a stock class.

Some features need a hook the engine does not expose yet (for example, identifying a pet by its physical item
instead of its template, or reinterpreting a client packet). The answer is never to edit a stock class from
the module. The answer is to add one generic, feature-neutral extension point to the platform, once, and let
the module attach to it. That extension point is inert until a module registers against it, so the stock
server is unchanged.

Consequence: "does feature X need core changes" has two answers. The module needs none. The platform may need
a new generic hook added once, after which that feature and every later feature reuse it.

The guiding rule: core provides capabilities, modules provide features.

## 3. The module API surface: ModuleContext

Modules receive a single stable object, `ModuleContext`, that exposes the supported extension operations.
Modules still use ordinary game types such as `Player`, `Npc`, `Skill`, and `Item` directly; the framework
does not wrap the whole game model. The boundary is deliberately partial: supported extension operations go
through `ModuleContext`, everyday gameplay objects do not get artificial wrappers.

The V1 `ModuleContext` surface:

```text
ModuleContext
  companions   bring a saved character into a player's party, run by the party AI (section 3.6)
  encounters   send a phantom, or a group, after a player to fight them once (section 3.7)
  duels        duelists that stand at a spot, take duels and challenge players (section 3.8)
  damage       combat damage and instant healing notifications (section 3.9)
  teams        blue and red event teams with phantom fighters, made or drafted from the Living Population, that hunt the other side (section 3.10)
  support      which heal, cleanse and buffs phantom healers and buffers use (section 3.11)
  config       generic typed access to the module's own configuration
  events       register game event listeners
  handlers     register item, bypass, voiced, admin, effect, and target handlers
  hooks        contribute rules to generic behavior hooks (section 3.4)
  logging      a module-scoped logger
  resources    the module's own resource roots, exposed to data loaders
```

`GameModule` is the entry-point contract every module implements:

```java
public interface GameModule
{
    void onEnable(ModuleContext context);

    // Reserved for a future hot-unload path. Not called in V1, which is restart-based (section 4).
    default void onDisable(ModuleContext context) {}
}
```

A module's entry point implements it and receives the context:

```java
public final class FishingModule implements GameModule
{
    @Override
    public void onEnable(ModuleContext context)
    {
        if (!context.config().getBoolean("Enabled", false))
        {
            return;
        }
        context.events().register(...);
        context.handlers().register(...);
    }
}
```

Two fixed naming conventions bind a module to the platform, so nothing has to be declared for them:

- The entry-point class lives in the package `modules.<id>`, with any hyphens in the id removed. A module with
  id `beast-taming` uses the package `modules.beasttaming`. This mirrors the module's `scripts/` location and
  guarantees package uniqueness, since ids are already unique. Module code never uses the stock `custom.*`
  datapack packages.
- The module's configuration is a single file at `config/module.ini`, a fixed name the platform loads and
  exposes through `context.config()`, exactly as the manifest is always `module.json`. It is not named after
  the module and not declared in the manifest.

## 3.1 What the platform must provide (the modding API)

This is the catalogue of extension points, marked available where the engine already offers it and build where
it must be created.

- Module discovery and lifecycle (build). A `ModuleManager` scans the modules root, reads each manifest, runs
  the startup validation sequence (section 6), and enables or refuses each module. It is the single authority
  the launcher and server read, and it owns the installed-module list.
- Manifest (build). Every module ships a machine-readable `module.json`. See section 5.
- Configuration service (build). The platform loads each module's config from the fixed file `config/module.ini`
  in its own directory and exposes it through `context.config()`. A module never edits `ConfigLoader` or any
  central config class, and a small module needs no dedicated Java config class.
- Module resource roots (build). Data loaders must be given the enabled modules' resource roots in addition to
  the stock datapack roots, so a module's own item, skill, NPC, spawn, multisell, buy list, teleport list and enchant
  scroll, henna, pet, zone and walking route files load. The item, skill, npc, spawn, multisell, `buylists`, `teleporters`,
  `enchantscrolls`, `hennas`, `combinations`, `pets`, `zones`, `routes` and `mapedits` loaders are wired (`mapedits` is read by the spawn and teleporter loaders, see the authoring guide): each scans the enabled modules' roots from `ModuleResourceRegistry` after its stock folders, and contributes
  `enchantscrolls`, `options`, `hennas`, `pets`, `zones`, `routes` and `mapedits` loaders are wired (`mapedits` is read by the spawn and teleporter loaders, see the authoring guide): each scans the enabled modules' roots from `ModuleResourceRegistry` after its stock folders, and contributes
  nothing when no module is enabled. For multisell lists, buy lists, teleport lists, enchant scrolls, hennas, pets, zones and routes a module entry with the same key
  as a stock one (multisell list id; buy list id; npc id plus teleport list name; scroll item id; henna dye id; pet npc id, pet skill npc id plus skill id and level; zone id and spawn territory name; walking route name) is skipped (stock always wins), and the
  server log names the module and both files. A teleport list is the exception: a module list of the same npc and list name adds its places to the loaded list, and only a place whose name the list already has is skipped and logged (`TeleporterData.MODULE_PLACES_MERGE`). Between modules the higher priority wins (module roots are read lowest priority first,
  each root's files in name order). HTML is
  the exception and is not wired as a module root yet: a module's dialogue should be built as a string in code for
  now (`NpcHtmlMessage.setHtml`), and a clean module HTML root keyed per module is a later step.
- Script compilation from the modules root (build). The script engine compiles module scripts from
  `modules/<id>/scripts/`. Today it compiles only under `data/scripts`.
- Handler registration (available). `ItemHandler`, `SkillHandler`, `BypassHandler`, `VoicedCommandHandler`,
  `AdminCommandHandler`, `EffectHandler`, and `TargetHandler` each expose `registerHandler(...)`. A module
  registers through `context.handlers()`, never by editing `MasterHandler`.
- Community Board pages and tabs (available). `context.handlers().registerBoard(handler)` registers an
  `IParseBoardHandler` (commands are matched by prefix, so a command that starts with, or is the start of, one
  already registered is refused, and the module with it), and
  `registerBoardTab(label, bypass)` adds a button for it to the board's navigation column. The column is
  `navigation.html`; its `%moduleTabs%` marker is filled in when a board page is sent and renders as nothing
  when no module adds a tab, so a server without such modules is unchanged. The column only shows with
  `CustomCommunityBoard = True` (`config/Custom/CommunityBoard.ini`), which this pack ships on. A page built by a module should
  load `navigation.html` and replace its own `%navigation%` marker the way the stock board pages do.
  `replaceStockBoard(StockBoard)` (`BUFFER`, `GATEKEEPER`, `MERCHANT`, `DELEVEL`, `PREMIUM`) replaces one of the stock
  navigation pages: its button is hidden whatever `CommunityHideDisabledButtons` says, and its stock commands
  (`_bbsbuff`, `_bbsheal`, `_bbsteleport`, `_bbsmultisell`, `_bbsexcmultisell`, `_bbssell`, `_bbsdelevel`,
  `_bbspremium`) and `_bbstop;<page>/` pages are refused in `CommunityBoardHandler.handleParseCommand`. The stock
  `CommunityBoardConfig` flags are never written. `setBoardHome(command)` sets the module's board home (first result:
  the first module by priority, then ascending id). It applies only while `BBSDefault` is the stock `_bbshome`; then
  Alt+B (`RequestShowBoard`), `_bbshome`, `_bbstop` and `_bbstop;home.html` (the navigation Home button) open the
  module home through `CommunityBoardHandler.getHomeCommand()` and the reroute in `handleParseCommand`. Both are inert
  until a module registers them.
- Event listeners (available). The event system (`@RegisterEvent`, `ListenerRegisterType`, the `On*` holders)
  lets a module react to game moments without touching the class that fires them. This is the first tool to
  reach for. If an event exists, no platform change is needed. A module registers through `context.events()`,
  which is live: it exposes the four global scopes (global, players, npcs, monsters), records each listener
  against the module, and owns it for a future unload. Id-specific moments (one npc's dialogue) stay the domain
  of a quest or handler.
- Generic behavior hooks (build, as needed). See section 3.4.
- Identity range registry (build). See section 7.
- Database lifecycle (build plus convention). See section 3.5.
- Launcher integration (build). See section 8.

## 3.4 Generic behavior hooks

Some behavior has no event, because events are notifications and cannot change an outcome mid-calculation. For
those, the platform provides small, generic, inert-by-default registries that modules contribute rules to.
Each returns a neutral value when empty, so the stock server is unaffected. Known needs so far:

- A combat multiplier hook, for a module that scales outgoing damage by its own rule.
- A per-entity data resolver, for a module that must key a creature's data by its physical object instead of
  its template (for example, an individual tamed pet identified by its collar item).
- A packet pre-dispatch hook on a small set of client packets, for a module that must reinterpret a request the
  untouched client cannot be changed to send differently.

These are added one at a time, only when a real module needs them, and always generic. A module-specific
constant never enters a stock method.

`Player.setBotIgnored(true)` marks a clientless test character (a target dummy) that no bot treats as a real player: not a PvP opponent
(self defense, reaction, party and clan defense, duels, cursed-weapon seeking), not a grudge or kill-steal source, and not an observer that wakes a sleeping bot. It is not saved. Party assist is unchanged: on main, party bots only assist on monster targets, so they do not
attack a bot-ignored player either.

Every hook declares its composition rule and a deterministic order, so the result never depends on filesystem
iteration:

| Hook type | Composition rule |
|---|---|
| Multiplier | Multiply all contributors |
| First result | Use the first non-empty result |
| Transform | Apply contributors in sequence, each on the previous output |
| Cancellable | A contributor may stop further processing per the hook's documented rule |
| Notification | Invoke every contributor |

Order is by declared priority, then module id as tie-breaker. The direction is fixed: higher priority runs
first, and equal priority is ordered by ascending module id.

## 3.5 Database lifecycle

A module that needs storage creates additive, namespaced tables listed in its manifest. Disabling a module
never touches its tables. Removing a module deletes its directory; deleting its tables is a separate, explicit,
opt-in step, because those tables can hold player progress. The platform provides the install path and an
opt-in cleanup path. It never auto-drops data. A module is trusted executable code, not a safe data-only
package (section 9), so its SQL runs with the same trust as its Java.

Implementation status: the install path is live. A module declares a `database` block (`install`, optional `remove`,
`tables`); the platform runs the install script against the server's connection pool when the module is enabled,
before the module's code runs, so its tables exist for `onEnable`. The script runs on every enable, so it must be
idempotent (`CREATE TABLE IF NOT EXISTS`); a failing statement fails the install and refuses the module. The platform
never runs the `remove` script on its own: dropping a module's tables stays an explicit, opt-in action, because they
can hold player progress. Disabling and removing a module never touch its tables.

## 3.6 Party companions

`context.companions()` is a platform service for features that bring a saved character into a player's party as a
clientless member driven by the existing party AI (follow, assist, the class playstyle, heals and buffs). The first user
is the Alt Companion module; a hired mercenary or a summoned helper could reuse it.

- `summon(owner, charId, onLeave)` loads the character, places it next to the owner and joins it to the owner's party.
  It returns a `Result`: `JOINED`, `NOT_FOUND`, `BOT`, `ALREADY_ONLINE`, `DEAD`, `PARTY_CLOSED` or `FAILED`.
- `isCompanion(player)` tells whether a live player is a companion.

The platform owns the safety rules: a bot character, a character already in the world, and a character saved dead are
refused. A companion keeps its own level, skills, gear and consumables (its own soulshots and best healing potion are
switched to auto-use; nothing is added). It is saved and removed when it leaves the party for any reason, and its row is
never deleted. If its own account logs in while it is summoned, stock character select saves and removes the summoned
copy first. Which characters a feature offers and how the player asks for one is the module's policy.

Inside the server a companion is a recruited party member of `PhantomManager` (flag `companion`), so phantom-wide rules
apply to it: party loot and adena follow `FakePlayerPartyLootShare`, and its kills credit quests to the owner.

## 3.7 Phantom encounters

`context.encounters()` is a platform service for features that send a phantom, or a group of phantoms, after one player
to fight them once: a roaming ambusher, a rival, a bounty hunter. The platform owns the mechanics and a module owns the
policy. The platform has no timers, kinds, odds, difficulty or rewards of its own, and the service does nothing until a
module calls it.

- `available()` tells whether encounters can run (fake players and phantom PvP are both on).
- `begin(size, style, listener)` starts an encounter and returns a `Group`. The `Style` says how the actors pick their
  moment (`STRIKE_ON_ARRIVAL`, `ASK_FIRST` with opening lines, or `WAIT_FOR_MOMENT`: until the player stands still or
  fights a monster), how long they may approach and fight, and what they say if they win. The `Listener` is told when
  every actor is dead, so the module can pay a reward.
- `spawn(victim, group, where, level, role, enchant, fixedName)` places one fully geared actor, already pointed at the
  player. Where, how strong and how many is the module's choice. `group.shrinkTo(n)` corrects the size when some did not fit.
- `discard(actor)` removes an actor that landed somewhere it must not be. `isTargeted(player)`, `activeCount()` and
  `isPhantom(player)` let a module keep its own limits.

Inside the server an actor is a recruited-style phantom outside any party. The platform walks it to the player, starts
the fight, ends it after one fight, and clears everything up. For the duration of the fight the actor is allowed to attack
that one player even if the player is not flagged. The exact actor/victim pair is honored by native auto-attack and
PvP skill validation; party, clan, alliance, safe-zone, instance, duel and Olympiad restrictions still apply. AutoUse
uses the Characters target mode so offensive area skills can include the victim while their native filtering and
line-of-sight checks remain active. Actor lifetime protection starts before world entry and lasts through departure
and corpse retention: actors gain no PvP/PK kill counters or karma, and their inventory never enters the native death
drop lottery, regardless of configured rates or PK thresholds. Disabling Phantom PvP rejects new spawns and removes
existing actors on the next PvP tick, clearing hostility and encounter reservations. Failed removals are retried;
protection remains until world removal succeeds.

The first user is the Phantom Encounters module.

## 3.8 Phantom duels

`context.duels()` is a platform service for features built on duels with phantoms: an arena, a training dummy, a
rival who wants a rematch. The platform owns the mechanics and a module owns the policy. The duel itself is the server's
own duel system (countdown, nobody dies, HP restored at the end); the platform adds a phantom that can take part.

- `available()` tells whether duelists can run (fake players, phantom PvP and phantom duels are all on).
- `spawn(where, level, role, enchant, name, classId)` makes a geared phantom that stays where it was put. It does
  nothing on its own, takes a duel from anyone who asks, and fights it with the same PvP logic as every phantom. A
  `classId` pins its class (resolved for its level like any named recruit); 0 or less takes any class for the role.
- Between duels a duelist looks after itself: killed outside a duel it gets back up at its post after 10 seconds,
  and once it is out of combat it walks back to its post after a challenge or a duel elsewhere. It does not fight
  anyone outside a duel.
- `challenge(duelist, target)` sends a duelist to walk up to a player, or another duelist, and ask. It returns `false`
  when either side is busy or cannot duel right now (out of combat, HP and MP above half, not flagged), or when the
  target is another phantom and phantom versus phantom PvP is off.
- `isFree(duelist)`, `isDuelist(player)`, `isPhantom(player)` and `discard(duelist)` complete the set.
- `addListener(listener)` (not null, recorded as the module's own) is told when a one-on-one duel ends, with both players and the `DuelResult`;
  `ModuleDuels.firstWon(result)` turns that into the winner.
- `openArena(zone)` opens a PvP zone to duels. The stock rules refuse and cancel duels inside any PvP zone; this
  lifts both for the named zones only, for the whole run. Nothing changes anywhere else.

What a duel is worth, where duelists stand, and when they challenge is the module's.

## 3.9 Damage

`context.damage()` lets a module register `addListener(listener)` for
`onDamage(attacker, target, damage, skill, damageOverTime)` and `addHealListener(listener)` for
`onHeal(healer, target, amount, skill)`. It is inert until a module registers a listener. The stock
`OnCreatureDamageDealt` event covers auto attacks; this surface also covers skills, damage over time and reflects.

Damage is the HP and CP actually lost during native `reduceCurrentHp` handling. Native rejection, invulnerability,
MP shields, CP bypass, champion scaling, duel survival and overkill rules stay authoritative. A transfer is credited
to each actual recipient, retaining the original skill and DOT metadata. CP alone counts; MP absorption does not.
A pet or servitor is reported as itself. For reflection, `attacker` is the reflector and `skill` is null, including
transferred portions. Auto attacks also report a null skill. Reflection retains the original skill's native damage
flags without attributing that cast to the reflector. During a listener call, `ModuleDamage.isReflected()` is true
for a reflected hit (including its transferred portions), so a listener can tell a reflect from an auto attack. Lethal damage is published before the synchronous native
death event, so a death recap includes the finishing hit.

Healing is the actual HP gained by one successful instant `HEAL` effect of a non-static skill, including GENERAL,
SELF, PVE, PVP and CHANNELING scopes. Static/item skills and recovery herbs are excluded, as are periodic healing,
regeneration, HP redistribution and other non-HEAL effects. Each effect has its own attribution, so a multi-effect
skill may produce more than one heal callback. HP changes on another thread are not credited to the skill.

`context.damage().addOutcomeListener(listener)` reports how each hit attempt resolved:
`onOutcome(attacker, target, skill, HitOutcome(miss, critical, magicCritical, shield, resisted))`, once per attempt, after
the damage message (`skill` is null for an auto attack; each hit of a dual attack is its own call). `shield` is
`Formulas.SHIELD_DEFENSE_FAILED`, `_SUCCEED` or `_PERFECT_BLOCK`. A skill that is evaded, or whose blow fails, or whose
physical attack deals nothing, reports `miss = true`. Damage-over-time ticks report no outcome. `resisted` is set when
the magic formula resisted that cast and is matched by attacker, target and skill on the same thread, so it can rarely
be wrong for an identical triple. A custom effect handler must call `ModuleDamage.outcome(...)` itself to be counted. Known limits: cubic skills that run through a
path other than the cubic damage casts report nothing, and Backstab and Fatal Blow always report a critical (the game
always shows them as critical hits).

Registrations are owned by the module's `ModuleHandles`, with owner-specific failure diagnostics. Listeners run
on the native thread after resource changes, outside the status monitor; they must be quick and must not block.
With no listeners, the platform allocates no capture and changes no combat rules. V1 disable/removal still takes
effect after restart. The DPS Meter module is a separate consumer and is not included in this platform change.

## 3.10 Teams

`context.teams()` runs team events with phantoms. It uses the server's own event flags, so team members cannot hurt each
other, enemies can, players outside the event cannot attack them, a team circle shows over every head, nobody pays a death penalty and parties cannot cross teams.

- One team event runs at a time: the server's event flags carry no event identity. The first module to spawn or
  join a participant holds the slot; another module's `spawn`, `spawnSolo`, `join` and `joinSolo` are refused (null
  or false) until all of its participants have left. They are also refused while a stock event (TvT, CtF,
  Deathmatch) has players on it, and fighters never target or heal a stock event player. Players outside the event
  cannot attack or use skills on them.
- `available()` is true when fake players and phantom PvP are on. While phantom PvP is off, `spawn` returns null,
  and switching it off removes every team fighter.
- `spawn(blue, where, rally, level, role, enchant, name, classId)` makes a geared fighter. It buffs, then hunts the
  nearest living enemy within sight, and walks to `rally` when none is in sight. It never flees.
- `join(player, blue)` and `leave(player)` put a real player on or off a team. A player whose party holds anyone
  not on the same team leaves that party on `join`, and `joinSolo` always leaves the party, since party members
  cannot attack each other. `teamOf(player)` returns true for blue,
  false for red, null for none.
- A new fighter starts **held**: it buffs and drinks but does not move, fight or take damage. `hold(fighter, false)` lets it loose, `hold(fighter, true)` freezes it again. Set a whole event up, then release everyone at once.
- `revive(fighter, where)` brings a dead fighter back at full strength on the same team. `discard(fighter)` removes it.
- `spawnSolo(where, rally, level, role, enchant, name, classId)` and `joinSolo(player)` make a free-for-all: on no team,
  an enemy of every other solo fighter. `leave` takes either kind off.
- `buffLikeFighter(player)` strips a real player's buffs, then gives the buffs a spawned fighter arrives with. `fullHeal(player)` restores HP, MP and CP. `revive` gives a fighter its buffs back.
- `formParty(players)` puts the players in one party, the first as leader (nine at most), and returns false without
  touching any party unless all of them are on the leader's blue or red team; `disbandParty(member)` ends it.
  A held fighter is not a target for the other side. A healer-class fighter heals teammates below 90% HP and otherwise stays behind its team; melee fighters close in before using skills, and a fighter's auto skills only run with an enemy in reach. Event teammates cannot damage or debuff each other. `lock(player, true)` holds a real player in place and untouchable until freed; `leave` also frees a locked player. `damage().addHealListener(...)` reports the HP each instant heal skill restored (healer, target, amount, skill).
- Scoring, respawns, prizes and when the event ends are the module's job. Listen to `OnCreatureDeath` for kills and use
  `damage()` for per-player damage.

**Drafting living bots (no made fighters).** A module can borrow the server's Living Population bots instead of
making fighters; they keep their own names, levels, gear, shots and potions, and the event pays them nothing.

- `draft(level, spread, count, classOk, ready)` picks up to `count` bots whose level is within `level` plus or minus
  `spread` and whose class passes `classOk` (a `Predicate<PlayerClass>`), nearest level first, random among equals. They
  may be cold or live and are pulled away from whatever they were doing (hunting, travelling, partied with other bots).
  Each is made live where it stands (the live bot limit `HandoffMaxHotBots` does not apply) and held: the life step, the
  hunter, the stuck watchdog, dormancy and cooling leave it alone. Never drafted: a player's character on autopilot, a
  bot the platform keeps cold (raiding, on a siege, logged off, in a quest hunt, busy), one in the real Olympiad
  (queued or in a game), in a player's party, in a store trade or with a store open, dead, in a duel or an instance,
  mid-teleport, on a wyvern trip, on a siege field, or already drafted. A slow sim (above 1x) drafts nobody.
- `ready` is called once, on a game thread, with the live characters that arrived: after all did, or after 10 seconds
  (a bot that is late is let go at once). It gets fewer than `count` bots, or none, when too few fit, so the event
  runs smaller or is skipped. The bots are held but on no team until enlisted. `draft` is refused (empty list) while
  another module's team event holds the slot (FPC-259) or `available()` is false.
- `enlist(bot, blue)` and `enlistSolo(bot)` make a drafted bot a team fighter as `spawn` and `spawnSolo` do a made
  one: held, on its team, invulnerable, fully buffed, out of a party that crosses teams, with no stocked potions.
  Returns false if the bot is not drafted or the slot is refused. `hold`, `revive`, `setRally`, `isFighter`, `teamOf` and
  `leave` then work on it as on a made fighter. `rally` starts empty: call `setRally`.
- `release(bot)` gives it back: off its team, revived if dead, its row saved once (shots and potions spent are real),
  then put back where it was with the health it had, and let go; it cools by itself once no player is near. Call it for
  every drafted bot on every end path, enlisted or not. `discard(bot)` on a drafted bot does the same and never removes
  it; so does switching phantom PvP off mid-event. Its decision log reads "Drafted into a PvP event" and "Back from a PvP event".
- Release also ends every buff on the bot, the ones it wore before the draft included.

## 3.11 Support skills

`context.support()` lets a module shape phantom healers and buffers (recruited party supports and support buddies)
without taking over their judgement. The server keeps every decision about when to heal, cleanse or buff, who needs
it and how urgent it is. A module only decides which skill.

- `addSkillChooser((supporter, target, category, chosen, options) -> skill)` is asked at each heal (`HEAL`), party
  heal (`GROUP_HEAL`, the target is the supporter) and cleanse (`CLEANSE`). `options` holds every skill of that kind
  the supporter can cast right now, `chosen` included; for a cleanse, only skills that remove a debuff the target
  carries. Return one of the options, or `null` to leave it to the server.
- `addBuffFilter((supporter, buffs) -> list)` shapes the buffs a supporter keeps up, in the order it casts them. It
  is read when the supporter is set up and whenever its known skills change. It may drop or reorder buffs, never add
  one. A player's explicit "give me X" request still uses every buff the supporter knows.
- Composition: first result for choosers, in module priority order; transform for buff filters. An answer that was
  not offered, or a chooser that throws, is ignored, so a module can make a healer pick a different heal but can never
  stop it from healing.
- Resurrection and Recharge are not offered: each supporter has one skill for them, so there is nothing to choose.
  The buddy has no cleanse, so it never asks `CLEANSE`.
- `addSupportBands((supporter, target, kind, raid) -> band)` (FPC-642) sets when a supporter heals (`HEAL`) or
  recharges (`RECHARGE`) one party member. Return `SupportBand.of(start, stop)` to take the member on under `start`
  percent and keep topping it up until `stop` percent, `SupportBand.of(start, stop, critical)` to also set the HP
  percent under which it is an emergency, `SupportBand.off()` or `SupportBand.off(critical)` for no routine heal or
  Recharge, or `null` for the server's own rules. `raid` is true while the party fights a raid boss, so a module can
  give a separate raid band. For a support buddy it is true while its owner targets a living raid boss.
- With bands the server still weighs the whole party before every cast and heals the most hurt member that
  qualifies, so a member being topped up never holds the heals while another member is lower. Emergencies (under each
  member's critical line, the band's own or the server's `PhantomHealerCriticalHp`) still come first, and an off band
  still gets an emergency heal. The server still picks the skill: the fast heal for an emergency, the strong heal for a
  big gap, the light heal for a top-up, and the group heal by its own rule. In a raid a tank's band replaces the
  server's tank lines. A Recharge band also lets a role that never needs battery (plain melee) be recharged, last in
  the role order. Classes that know Recharge still cannot be recharged. The chat orders "heal me" and
  "recharge <name>" are not changed by bands. Composition: first non-null answer, in module priority order.
- `addBuffPlanner((supporter, target, chosen, known) -> list)` (FPC-654) picks the buffs a supporter keeps up on one
  target (a party member, the leader, the supporter itself or a pet). `chosen` is the server's pick for that target,
  `known` every buff the supporter knows, so a module can ask for a buff the server would not pick for that class.
  Return the list in casting order (skills are matched to the supporter's own by id), or `null` for the server's pick.
  The server still decides when: slot and time left, range, reservations with other buffers, cost, one buff per tick.
  Composition: first non-null answer. Chat orders ("buff me", "give me X") are not changed.
- `addGroupBuffCheck((supporter, buff, reached) -> boolean)` (FPC-654) is asked before a party or clan buff (party
  chants, songs, dances, clan buffs) in upkeep and in the song and dance rotation. `reached` holds the players the buff
  would reach: the supporter and its party (or clan) members within the buff's affect range. Return `false` to skip
  the whole cast, for example when it would replace a buff a player chose. Composition: any `false` wins.
- `addFreeCast((caster, skill) -> boolean)` (FPC-654) makes a cast cost no MP and no items, for any caster the rule
  names. The server's MP cost (`CreatureStat.getMpConsume` and `getMpInitialConsume`) becomes 0 and the item check and
  consumption in `Creature` are skipped, and the supporter AI picks such a buff even when its MP is too low for the
  normal cost. Composition: any `true` wins.

Inside the server, `PhantomPartyManager` and `PhantomBuddyManager` call `ModuleSupport` at their selection points.
The service is inert while no module registers.

## 3.12 Clan tithes

`context.clans()` (FPC-664, Trello "Clan Bot Adena Contribution Event") follows the adena clan bots pay their clan, for
example to show how much each bot gave a player's clan. It changes nothing in how the tithe is worked out or paid.

- `onTithe(tithe -> ...)` is told of each member's tithe the moment it is taken from the bot: `botId`, `botName`,
  `clanId` and `adena`, the final amount after rounding, the bot's own adena and the treasury's room.
- `onDeposit(deposit -> ...)` is told of each payment into a clan warehouse after it is saved: an `id`, the `clanId`,
  the `adena` the warehouse took and `shares`, each member's part (`botId`, `botName`, `adena`), adding up to the total.
  The tithes wait per clan and are paid in at each Living Population snapshot. When the warehouse can take only part
  (a full treasury), the oldest tithes are paid first and the rest waits for a later deposit with its own id. Every id
  is told once and never used again, also across restarts, so a module that keeps the ids it counted never counts a
  deposit twice.

Listeners run on the thread that moved the money: keep them short. Adena the server adds without naming a bot has
`botId` 0. Inside the server, `LivingClanWarehouse.tithe` and `LivingClans.flush` call `ModuleClans`. Inert while no
module registers.

## 4. Lifecycle and the levels of removal

The V1 lifecycle is restart-based. Flipping the enable flag prevents a module from registering at the next
startup; it does not unregister listeners, handlers, or hooks from a running server, and data already loaded
into global registries stays until restart. This is honest and reliable for a launcher-controlled offline
server.

1. Install. Place the module directory under the modules root.
2. Enable or disable. Set the enable flag in the module's config.
3. Restart to apply. The change takes effect on the next start. A disabled module does not compile or register.
4. Uninstall. While the module is disabled or the server is stopped, delete its directory. Optionally, as a
   separate opt-in, drop its tables.

None of this rebuilds `GameServer.jar`. That is the point, and it is only possible because no module logic
lives in the jar. The launcher and `ModuleManager` own module state and present it to the user (section 8).
`config/Scripts.xml` remains an internal exclusion mechanism and a proof that exclusion works; it is not the
user-facing switch.

Registration ownership tracking is built in V1 even though changes apply on restart: every listener, handler,
hook, and scheduled task registered through `ModuleContext` is tracked against its module. This gives
diagnostics now and leaves a foundation for possible later hot unloading, which is deferred.

## 5. Canonical module package layout

Each module is one self-contained directory under the modules root.

```text
game/modules/<id>/
  module.json          # manifest: identity, ownership, lifecycle
  config/
    module.ini         # the module's config, a fixed name, including its enable flag
  scripts/             # the entry point (implements GameModule) and module classes, package modules.<id>
  data/                # module-owned item, skill, NPC, HTML, multisell files
  sql/
    install.sql        # optional, additive tables
    remove.sql         # optional, the explicit opt-in cleanup
  MODULE.md            # human-readable notes for maintainers
```

Every path a module owns is inside this directory and is declared in the manifest relative to the module root.
Nothing a module owns lives inside a stock class or a shared file. This single-directory ownership is what
makes uninstall safe (see "Why a dedicated module root" below, and section 8).

### Why a dedicated module root

Three locations were considered during the design review:

- Option A, reuse the existing trees (scripts under `data/scripts/custom/<id>/`, config under `config/Custom/`,
  data under the stock roots). Fastest to ship, but one module then owns files scattered across unrelated
  directories, so uninstall needs a trusted ownership inventory and a later move to a dedicated root becomes a
  compatibility problem. Rejected.
- Option B, a dedicated `modules/<id>/` root. Chosen. Each module is self-contained, uninstall deletes one
  validated directory, and it leaves room for a future `server/` and `client/` split. It cost more platform work
  up front (script compilation, resource roots and config discovery from the new root).
- Option C, a hybrid. Rejected. It carries most of Option B's complexity while keeping Option A's fragmentation.

## 6. The manifest

`module.json` is the contract between a module, the platform, and the launcher.

```json
{
  "id": "beast-taming",
  "name": "Beast Taming",
  "version": "1.0.0",
  "apiVersion": "1",
  "entrypoint": "modules.beasttaming.TamingModule",
  "description": "Adds a configurable beast-taming system.",
  "author": "Author Name",
  "priority": 100,
  "dependencies": [],
  "conflicts": [],
  "resources": {
    "items": ["data/items/*.xml"],
    "skills": ["data/skills/*.xml"],
    "npcs": ["data/npcs/*.xml"],
    "html": ["data/html/"]
  },
  "reserves": {
    "items": [[9300, 9309]],
    "skills": [[9300, 9309]]
  },
  "database": { "install": "sql/install.sql", "remove": "sql/remove.sql", "tables": ["tamed_pet"] },
  "hooks": ["combat-multiplier", "entity-data-resolver"]
}
```

Rules for the manifest:

- Every path is relative to the validated module root. Absolute or traversing paths (for example `../`) are
  rejected. The launcher and platform never delete a path taken verbatim from a manifest.
- The module id is validated before it is ever used as a directory name.
- `apiVersion` names a defined, supported API surface. A module the platform cannot satisfy is refused with a
  clear message.
- `entrypoint` is the `GameModule` class the platform instantiates.
- `priority` sets hook and load order (higher first, then ascending id).
- `dependencies` and `conflicts` drive startup validation (section 6.1). No resolver, no downloading.
- `reserves` declares every id range the module claims (section 7).
- `database` declares install, opt-in cleanup, and owned tables. Omit if the module has none.
- Unknown fields follow a documented schema policy: warn or reject, not silently ignore.

## 6.1 Startup validation sequence

Order is a correctness requirement. Collision and compatibility checks complete before any module resource
enters a live registry or any module code runs.

1. Discover module manifests under the modules root.
2. Validate each module id, API compatibility, dependencies, conflicts, and declared paths.
3. Load or index existing stock and custom datapack ids.
4. Validate module id reservations and resource definitions against that index and against each other.
5. Only then load module resources and execute module entry points.

Failures at step 2 or 4 refuse the offending module with a clear reason and do not load its resources.

Dependency and conflict handling in V1 is intentionally small: direct required dependencies and declared
conflicts only. A required module missing, an incompatible version, or a declared conflict refuses the
affected module. A dependency cycle (A requires B, B requires A) is an explicit validation failure, not
something the platform resolves. These fields are in the V1 schema, but dependency handling does not block the
first Hello World milestone.

Implementation status: dependency, conflict, and cycle handling is live and runs before any module registers.
A module is refused when a required dependency is missing, is installed but disabled, or was itself refused (the
failure cascades); when it declares a conflict with an enabled module; or when it sits on a dependency cycle. Only
enabled modules take part, so a disabled module neither collides nor satisfies a dependency. Version-qualified
dependencies are not parsed yet: a dependency is an id only, and version compatibility is deferred.

## 7. Identity range governance

- A module declares every id range it uses in `reserves`.
- The platform validates ranges three ways: module against module, module against loaded stock datapack ids,
  and module against project custom datapack ids. This catches a range that no other module claims but that the
  base game already uses.
- Validation runs at step 4 of the startup sequence, before resources load, so a collision is caught before a
  definition can overwrite another.
- A published range table lists taken ranges so authors pick a free block up front, but the boot-time check,
  not the table, is the enforcement.

Implementation status: the module-against-module check is live. Two enabled modules whose reserved ranges overlap
are both refused before either registers resources or runs, with a message naming the type and the overlapping
ranges. The module-against-base-game check is live for items, skills, and npcs: each of those loaders captures the stock and
custom ids as a separate base game set, and a module whose reserved range hits one of those ids is refused before its
code runs. Because that check runs after the loaders have merged module data, a colliding module's data has already
loaded for that one boot; the refusal stops its code and logs the offending id so the operator fixes the range, and
the next start is clean. Spawns, multisell, buy lists, teleport lists and enchant scrolls have no reserve of their own
(they reference npc and item ids), so only items, skills, and npcs are reserved and checked.

### Reserved range registry

This is the published registry. When a module reserves a range, add a row here in the same change so other
authors can pick a free block without waiting for a boot-time collision. Keep item, skill, and NPC ranges in
their own columns; leave a cell blank when a module reserves nothing of that kind.

| Module id | Items | Skills | NPCs |
|---|---|---|---|
| `custom-item` | 60000-60009 | | |

The `custom-item` reference module is the first to claim a range (items 60000-60009, using 60000 for the Living World
Token). Item ids are capped at 65535 by the item schema (`xs:unsignedShort`), so authors pick a free block below that
ceiling. Boot-time collision checking is a later milestone; for now this table is the manual coordination point. The
example ranges used elsewhere in these documents (`fishing` items 9400-9419, `beast-taming` items and skills 9300-9309)
are illustrations, not reservations, and are not recorded here until a real module claims them.

## 8. Launcher integration

The launcher reads the installed-module list from `ModuleManager` and shows an Installed Modules panel. Per
module it presents state and actions:

```text
Installed: Yes
Enabled:   Yes
Status:    Restart required
```

- Disable and Enable flip the module's enable flag; the panel shows that a restart is required to apply.
- Remove deletes the module's single validated directory. Dropping its tables is a separate, clearly labelled,
  opt-in action, never part of a normal remove.
- The launcher never deletes a path supplied by a manifest. Any path outside the module directory is computed
  by trusted platform code.
- The launcher shows a trust warning (section 9).

The launcher cannot delete platform hooks compiled into the jar, and does not need to: those hooks are inert
without a module registered.

Implementation status: the Installed Modules panel exists in the compiled launcher (`ModulesWindow`, backed by
`Core/Modules`). It scans `game/modules`, shows each module's state, toggles the enable switch in the module's own
`config/module.ini` with a restart-required note, removes a module by deleting only its one validated folder (never
its database tables), and shows the trust warning. It reads and writes the same `config/module.ini` switch the game
server reads, so the launcher and the server never disagree about what is enabled. This code is written but not yet
built or run, since the launcher is a .NET application built on Windows.

The panel lists modules in two sections: User modules (the ones a player added to `game/modules`) and Core modules
(the ones that ship with the server files). The shipped ones are named, one id per line, in
`game/modules/core-modules.txt`, which travels with the game files and the patch. When a module is added to or
removed from `dist/game/modules`, update that list too; `tests/test_core_modules_list.py` fails when the two differ.
An install without the list shows one plain list, as before.

## 9. Trust model

Modules are trusted, executable Java code. A dynamically compiled module runs with the server process's
permissions and can read files, start processes, and make network requests. The framework does not attempt a
Java security sandbox; building one would be a large project of its own and is out of scope. Instead the
launcher states plainly:

> Modules may contain executable code. Install modules only from sources you trust.

Module SQL carries the same trust. A module is never presented as a safe data-only package.

## 10. Rules

- A module never edits a stock game class. If it needs behavior the engine does not expose, that becomes a
  generic platform hook, added once, not a module edit.
- A generic hook returns a neutral value when no module is registered, so the stock server is unchanged, and
  declares its composition and order.
- Every module owns a manifest that fully declares its files, ids, and tables, with all paths inside the module
  directory.
- Every entry point checks its enable flag first and does nothing when it is false.
- No module hardcodes another module's ids, and no id range is used without a validated reservation.
- Disable and Remove never delete player data. Deleting stored data is always a separate, explicit action.
- A module is verified in two states before release: enable flag off, and directory removed. In both, the
  server must behave exactly as stock.

## 11. V1 scope and milestones

V1 proves the architecture on the smallest possible feature, then lets the first real feature drive real hooks.

1. Hello World module. The server discovers a directory under the modules root, validates its manifest and API
   version, loads its config generically, compiles its scripts from the module root, invokes its `GameModule`
   entry point, and the module registers one low-risk feature such as a voiced command. Disabling it and
   restarting prevents registration. Removing its directory lets the server start normally. This proves the new
   behavior, not that the stock engine can already compile scripts.
2. Registration ownership tracking through `ModuleContext`, as described in section 4.
3. Module resource roots, added only to the loaders the first real module needs.
4. Beast Taming as the first serious module, replacing its stock edits with generic hooks and revealing which
   hooks and data services are genuinely necessary. When it needs a core change, add the smallest reusable
   platform capability, not a taming-specific shortcut.

Deferred beyond V1: hot unloading, client patch installation, arbitrary SQL uninstall automation, complex
dependency graphs, a module marketplace, exhaustive hook coverage, and broad resource support for every
datapack type.

## 12. Versioning and compatibility

- The modding API has a version, recorded as `apiVersion` in each manifest.
- The platform refuses, with a clear message, to enable a module whose `apiVersion` it cannot satisfy.
- New extension points are additive within a major API version. A breaking change bumps the major version and
  ships with a migration note.

## 13. Acceptance criteria for the first release

V1 is successful when all of the following hold:

- A module installs by placing one self-contained directory under the modules root.
- No stock source file is edited for any installed module.
- A module has a validated manifest and an explicit API compatibility check.
- Configuration loads generically from inside the module directory.
- Module startup order is deterministic.
- Enabled state is controlled by the platform or launcher, not by hand-editing `Scripts.xml`.
- Enable and disable clearly require a restart.
- A disabled module neither compiles nor registers gameplay behavior.
- Removing a disabled module's directory leaves no scattered files.
- Resource and id conflicts fail early with readable errors.
- The launcher warns that modules are trusted executable code.
- The documentation labels V1 as server-side modding.

## 14. Components to build

| Component | Responsibility |
|---|---|
| `ModuleManager` | Discovery, validation, deterministic ordering, enable-state, startup orchestration |
| `GameModule` | Stable entry-point contract implemented by every module |
| `ModuleContext` | Supported access to config, events, handlers, hooks, logging, and resources |
| `ModuleManifest` | Parsed and validated `module.json` |
| `ModuleConfig` | Generic typed access to module-local configuration |
| `ModuleResourceRegistry` | Enabled module resource roots exposed to the data loaders that need them |
| Generic hooks | Combat multiplier, entity-data resolver, packet pre-dispatch, each inert by default |
| Launcher integration | Install, enable, disable, status, restart workflow, safe single-directory removal, trust warning |

Before implementation, inspect the current startup sequence to find the exact point at which `ModuleManager`
initializes before ordinary script registration is finalized.
