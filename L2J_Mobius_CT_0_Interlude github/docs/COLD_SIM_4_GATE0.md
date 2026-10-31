# Cold Bot Sim 4.0: gate 0 results (2026-10-26)

Gate 0 is the set of cheap checks before any 4.0 model code (design doc section 13). Tools are in `tools/cold_sim_4/`.

## Data count (read-only)

`python3 -I tools/cold_sim_4/gate0_count.py dist/game` reads the living-population zones and the NPC and skill data. The full table is in `gate0_count.txt`.

- 67 zones, 429 spots, 4,522 monster spawns.
- Zones with each feature (any spawn): aggressive 63, minions 17, clan list 67, monster heals 3, stuns/holds/sleeps/roots 25, ranged or caster 31, damage over time 19.
- Share of all spawns: aggressive 42%, clan list 81%, stuns etc. 17%, damage over time 8%, ranged 6%, minions 2%, heals under 1%.
- So step 1b rows 1 (aggro joiners), 3 (clan help), 5 (stuns and holds) and 6 (ranged) carry most of the weight; row 4 (heals) touches three zones (Plunderous Plains, Forest of Mirrors, Outlaw Forest).
- Rest points are not counted here: 4.0 computes them at startup (step 1), so they are sized when step 1 is built.

## Spike A: an unspawned character for stats

`tools/cold_sim_4/ColdSpikeModule.java` (a throwaway module; copy it to `dist/game/modules/cold-spike/scripts/` with `cold-spike.module.json` as `module.json` and a `config/module.ini` holding `Enabled = True`).

It builds a Player through its private constructor (no `createDb`), sets class and level, adds the class's skills with `addSkill(skill, false)`, equips an item that is never owned (owner 0), reads the stats and releases the object ids.

- Results are the server's own numbers (passives and the weapon apply), e.g. Gladiator 40 with a C sword: HP 1799, P.Atk 427, P.Def 117, Atk.Spd 358, accuracy 73, crit 88.
- Cost: 1.35 ms per build, read and dispose; 1.4 µs per stat read on a built character.
- Side effects: no item or character rows written, nothing added to the world, ids released. The constructor also creates the AI object and starts the vitality task when vitality is on (stopped on dispose).
- **Decision: 4.0 uses the server's own formulas through an unspawned character**, not 3.0's HeroStats. Production needs a small factory on Player in place of the reflection call.
- Not covered by the spike: armour set bonuses and item skills on equip (the paperdoll listeners run, but only a weapon was equipped); step 2 checks a full set.

## Spike B: a playstyle as a cast timeline

Read of `PhantomPlaystyleEngine.pick`: the hot pick can drive an unspawned character, but it reads wall time in three places (`System.currentTimeMillis()` for pacing, `state.combat.ready/reactionReady(now)`, and the server's skill reuse through `isSkillDisabled`). A cold timeline needs a clock passed in and a reuse map held in the sim instead of the server's.

- Decision: step 2 starts from 3.0's ColdTactics for the timeline loop and calls the hot pick through a small clock hook, so the cast choice stays the hot engine's own.

## Harness check

`bash tests/run_scenarios.sh` on the headless server in this sandbox (Java 25, MariaDB 10.11): 7 of 7 scenarios pass, no exceptions. The harness is usable for the hot-bot measuring runs.

## Real-monster kills

Same spike module, after startup with the stock spawns.

- The per-kill free-monster pick (nearest live, unfought, untargeted monster within 1,400 of a spot, height under 800): 11 µs, about 36 objects scanned per pick, over all 429 spots.
- A real death (`reduceCurrentHp` to 0, no killer): 0.02 ms, including decay and respawn scheduling.
- At the design's 250 kills a second (5,000 bots) that is under 1% of one core. Real kills stay in scope as designed.
- Not measured: the reward path with a killer (exp, drop rolls into the bot's bag). Expected in the tens of microseconds; measured when step 3 is built.
