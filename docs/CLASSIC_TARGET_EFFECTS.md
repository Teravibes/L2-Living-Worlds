# Classic target effects

## What works
- A Classic P110 player sees the buffs and debuffs of his selected target (monster, NPC, player, summon) in the Classic target window.
- The packet is `ExAbnormalStatusUpdateFromTarget` (0xFE 0xE6). It is sent when the player selects a target and whenever the target's effect list changes (add, remove, refresh, expire), only to Classic sessions that currently target that creature. A player who targets himself also gets it.
- Toggles and effects that are not in use are left out, as on Zaken.

## Converted vs. not
- Converted: skill id, level and sub level (enchanted native levels 101+ become base level plus sub level route*1000+enchant, as in the personal buff list), abnormal type client id, remaining time (Classic short, plus int when 32767 or more), caster object id.
- Row layout comes from the P110 client's own reader (Engine.dll server type 2 row format "dhhhh"): skill id int, level short, sub level short, abnormal type short, time short (+ int when large, -1 = no timer), effector int. Earlier builds left out the sub level, which shifted every field after the level.
- Not converted: the aura flag (Interlude skills have none, so aura effects show their real remaining time).
- No 300 ms debounce: each effect-list change sends one packet to each Classic viewer.
- Interlude clients never receive the packet; no Interlude byte changed.

## Deploy
GameServer.jar only. No client, data or config change.

## Still needs a live Classic check
- Icons and timers appear in the target window for a monster debuff, a player buff and a summon.
- The icons clear when the effect ends and when the target changes.
- The abnormal type ids render the right icon group (they come from the existing P110 abnormal type table).
