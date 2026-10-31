# Item 17: quest runner, class quests first (ships with 3.0)

Designer: Opus (research phase). Implementer: Sonnet. Reviewer: Opus. Branch `feat/cold-fight-sim`. Rules: as `specs/item-10-pve-effects.md` "Rules for every phase".

## Today
- A class-change quest is a flat hunt timer: `ClassQuestMinutes1/2/3 = 60/180/240` (`living-population/config/module.ini:420-422`) fed to `ColdLife.Context.classQuestMs`; `ClassPath.Quest` tracks it on the bot (`bot.getQuest()`), `progressClassQuest` advances it, then the bot walks to its class master (`ZoneCatalog.masterRoute`). This is a 1.0-style flat number with no source.
- The class master's reward (first class: 15 shadow D coupons) is item 16.

## Goal
Replace the flat timers with the real quests: each class quest's actual steps from its datapack script (talk to NPCs in their towns, kill given monsters for quest items at the script's drop chances, deliver), run through the 3.0 fight sim for the kill steps (real monsters, real spawns, real drop chances) and the existing travel/route code for the walking. Rewards exactly as the scripts give them (items, exp/SP, the class-change mark items).

## Phase 17A: research (Opus, or Haiku tracing then Opus verifying)
1. For every 1st, 2nd and 3rd class-change quest in `dist/game/data/scripts/quests` (Interlude: the "Path to ..." 1st-class quests, the 2nd-class marks quests "Test of ..." / "Trial of ..." and the 3rd-class quests: list them by class line from `village_master/*Change1/2` and the 3rd-class master scripts): extract steps as data: NPC id and location per step, monsters to kill (id), quest item id, required count, drop chance (`getRandom` / `giveItemRandomly` arguments), any item handed in, rewards. Write `tools/combat_sim/build_quest_steps.py` -> `quest_steps.tsv` (generator reads the scripts; never hand-typed).
2. Flag steps the runner cannot model yet (party-only kills, raid bosses, timed escorts, mini-games): list them; the runner falls back to the flat timer only for those quests, marked as a shortcut.

## Phase 17B: cold runner
1. `ColdBot` quest state = quest id + step index + item counts (stats_json counters, no schema change).
2. A step is: travel (route to the NPC's town, walk to the NPC: existing errand/route code), talk (errand stop time), or hunt (fight sim at the spot where the step's monsters live: pick the zone/spot holding them; the kill outcome rolls the quest drop per kill with the script's chance and count rules).
3. Rewards applied on completion as the script does; class change at the master as today.
4. The planner keeps class change as the top priority (user rule): the quest's next step is the class errand.

## Phase 17C: hot parity
A hot bot follows the same quest state: it travels and hunts the step's monsters; quest items from real kills count (or, if driving the real quest scripts for a bot is not feasible, the hot bot hunts the step's monsters and the runner's rolls advance the step: research which, report). Capture/activation carry the quest state both ways.

### 17C finding (2026-10-19): driving the real quest scripts for a hot bot is not small
- Hot errands are walking only: `HotColdHandoff.runErrands`/`live` move the character to the grocer, gatekeeper or NPC position, while every transaction (shop, class change, learning) is `ColdLife.advance` arithmetic on the row. No hot code talks to an NPC script.
- Driving a script means a persisted `QuestState` per phantom (`character_quests`), the right event string per NPC and step (the generator reads them from 72 scripts, but they differ per quest and class), real quest items in the phantom's inventory, and a map from the script's cond/variables back to `ColdQuest.State` when the bot cools. Cold bots (thousands) would still need the runner, so two models would have to agree.
- Built instead: the hot bot hunts, a listener on the quest monsters' templates (`LivingPopulationManager.listenForQuestKills`, like a script's `addKillId`) hands each kill to `HotColdHandoff.questKill`, which rolls the runner's drop on the bot's own row. Visits, rewards and the class change are the shared `ColdLife` steps. The row is the one source of truth, so activation and capture carry the quest both ways. A step whose monsters the script spawns on the spot is played cold.

## Later (not 3.0 unless the user asks)
Optional reward quests (Possessor of a Precious Soul / noblesse, Fate's Whisper, Mimir's Elixir), daily/repeatable quests for adena and items, clan quests (Q501/Q503 for clan items, Q508-510 for reputation: see specs/research-clans.md).

## Tests
- A bot's 1st class quest takes the steps the script lists (travel, talk, kills) and completes with the script's reward.
- The kill step's quest-item count follows the script's drop chance (statistically).
- A quest step the runner cannot model falls back to the flat timer and says so.
Report per phase: changes, checks, shortcuts, LivingTravelTest count.
