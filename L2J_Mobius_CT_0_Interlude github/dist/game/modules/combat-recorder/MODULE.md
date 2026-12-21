# Combat recorder

Records how real players fight, as training data for a future learned combat helper for hot bots (the plan in
the project's combat AI notes). Off by default.

## For testers

1. Set `Enabled = True` in `config/module.ini` and restart the server.
2. Play normally: hunt, party, raid. Play by hand; the server's auto play and auto use are marked in the files and
   are not useful for training.
3. The files are in `game/log/combat-recordings` as `combat-<date>-<part>.jsonl.gz`. Send those files.
4. Do not send `recorder-id.txt`. Keep it: it gives the same character the same id in every recording.

Recording pauses by itself when the folder reaches `MaxTotalMegabytes` (nothing is captured while paused). Send
the files and delete them: recording resumes within a minute. No account names, character names or chat are written.

## Who is recorded

Only real, connected players. Phantoms, living bots, autopilot characters, party companions and offline traders
are skipped. Game masters are recorded unless `RecordGameMasters = False`.

## What is written

One JSON object per line. The field `r` says what the line is.

| r | When | Content |
|---|---|---|
| `head` | start of every file | schema version, module version, random install id, pack version (`game`, from the launcher's `version.txt`) and `jarTime` (when GameServer.jar was built) |
| `act` | a player decision: a skill, an item skill such as a potion, the start of an attack, a move click in a fight or, before the pull, while targeting a live monster close by | the action, the state before it, the options the player had, the last 6 actions |
| `tick` | once a second in a fight | what the player was busy with (`casting`, `attacking`, `moving`, `disabled`, `sitting`, `dead` or `free`) and the state; options only when `free` |
| `out` | `OutcomeSeconds` after an `act` | damage dealt (and by the pet) and taken, kills, death, HP/MP/CP change, the target's HP change |
| `fight` | when a fight ends (`quiet`, `died`, `logout`) | length, damage, kills, death, experience gained, number of monsters, raid, PvP |
| `stats` | every 5 minutes | records written and dropped, queue size |

Fields of an `act`:

- `ctrl`: `manual`, `autoplay` (the server's auto play is on), `autouse` (the skill is on the auto use list),
  `autopotion?` (an item skill while auto potions are on) or `pickup` (a herb, used by itself when picked up). Client macros cannot be told apart from playing by hand.
- `act`: `kind` (`skill`, `item`, `herb`, `attack`, `move`), `skill` and `lvl`, `item` (the item id of an item skill), `tgt` (`self`, `monster`, `monster_other`,
  `raid`, `minion`, `party`, `player`, `pet`, `own_pet`, `npc`, `none`), `switch` (attacks and skills on an enemy: a different
  enemy than the last attack or skill on an enemy), and for moves the step (`dx`, `dy`, `dz`) and the target distance before and after.
- `self`: class, race, level, HP/MP/CP and their maximums, attack and defence stats, speeds, weapon (id, enchant,
  grade, type), chest piece, shots, charges, sitting, casting, attacking, moving, stun, sleep, root, paralysis, fear,
  silence, buffs and debuffs (`id`, `lvl`, seconds `left`), pet, position, heading, zones, PvP flag, karma.
- `target`: distance and direction, level, HP %, whether it is hitting the player, and the skill it is casting
  (`castSkill`, `castLvl`). A monster adds its id, raid/minion flags and stats. Another player adds class, bot flag,
  PvP flag, karma, CP and MP, `enemy` (an opponent right now, see `ctx`), weapon type (`wtype`), body armor type
  (`armor`: HEAVY, LIGHT, MAGIC or NONE) and their buffs and debuffs.
- `around`: monsters near (count, how many hit the player, the nearest 12), the nearest raid boss (HP, distance,
  who it hits: `me`, `party`, `other`, `none`, and `angle`: 0 is in front of it, 180 behind), party members, and
  other players that are flagged, red or targeting the player (with `enemy`, `wtype`, `armor` and `castSkill`).
- `opts`: every active skill with `ready` (not on cooldown), `reuse` left in ms, `mp` cost and `mpOk`, range,
  magic, debuff, toggle and whether the toggle is on, and `use`: whether it could be used on the action's target (self
  skills on the player) right now, from the same check the bots use (`PhantomCombatActions.availability`): `now`,
  `approach` (after walking closer or into sight), `no` (cooldown, MP, HP, charges, reagent, silence, weapon or the
  skill's conditions), `no_target` or `unknown` (also always for Sweeper, whose game check sends the player
  "target not spoiled" messages). The skill the player chose is always in this list (added when it is
  not among the learned skills, such as an item's skill).
- `potions`: potions and elixirs in the bag with count and reuse left.
- `hist`: the last 6 actions with how many ms ago.
- `ctx`: `olympiad`, `pvp`, `raid`, `party` or `solo`. `pvp` means the target is another player (or their pet) who
  is an opponent right now by the game's own attack rule (flagged or red, at clan war, an enemy side of a siege, an
  Olympiad opponent, both in a PvP zone) or is fighting the player. The player's own flag does not make others
  enemies, and party, clan and alliance mates are never enemies. Walking up to, buffing or healing a player is not PvP,
  and only an attack or a harmful skill (damage, a negative effect or a debuff) starts or keeps a fight; an area skill
  counts when any creature it hits is an enemy, even when its primary target is the caster.

Rows are joined by `ses` (one login), `p` (the character's pseudonym), `fight` and `seq`.

Every monster, party member, other player and pet in a record has an `eid`: a short salted id that stays the same for
the whole server run, so the action's target (`act.eid`) can be found among the nearby monsters, party members and
players (the candidate targets). Those entries also carry `dx` and `dy`, their position relative to the player, so a
move can be read as away from or into the pack.

## Notes

- An attack is one decision when it starts or switches target (an approximation: the attack request itself has no
  module event). Further swings on the same target, and the attack
  resuming by itself after a skill, are not new decisions.
- Potions arrive through their item skill (`kind` `item`); the item id is looked up from the skill. Herbs are
  `kind` `herb` with `ctrl` `pickup`: they are not decisions.
- A monster counts as fighting the player (`onMe`) when the player is its target, its attack target or its most hated.
- The skill event fires when the cast begins, before its cooldown and MP are taken, so the state is the one the player
  decided in. Interrupted casts are not marked (no module event for them). The attack and skill events fire before a
  few of the game's last checks (a wrong weapon, a target that just died, siege allies), so a small share of recorded
  attacks and casts may have been refused by the game right after; the next records show whether it happened.
- Outcomes (`out`) are the change in the `ms` after an action (future state), not what that action caused: windows
  overlap, so the same damage shows in the outcome of every action in that window, moves and potions included.
- `kills` counts monsters, `pvpKills` counts players killed (by the player or its pet).
- When the recordings folder is full, recording pauses and every open fight and pending outcome is dropped; after a
  resume each player starts a fresh session (`ses`).
- Files are written by one background thread with a bounded queue (5,000 records, about 10 MB); when the queue is full records are dropped and
  counted in `stats`.
- `tools/combat_recordings_summary.py` prints a short summary of one or more files to check a recording.
- Change `SCHEMA` in the script when a field changes meaning.
