# Autopilot (module `autopilot`)

Testing tool. `.autopilot` hands your own character to the hot-bot field-hunter logic (`PhantomManager`), so it hunts
exactly like a field phantom of your class around where you stand: the AutoPlay scanner, target deconfliction and
post-kill breathers, the mage casting/kiting tick, rest and roam, class recovery and the class playstyle engine.

- Needs the core change on branch `feature/autopilot` (`PhantomManager.startAutopilot/stopAutopilot/isAutopilot`):
  rebuild the server; the module alone does nothing on an older GameServer.jar (it will not compile).
- Your shots and best healing potion are switched to auto-use if you carry them. Nothing is added to your inventory.
- Hands control back when you click to move (keyboard movement does not), teleport, log out, or type `.autopilot` again.
  It stops by itself when you die (you are not revived). The camera, windows and selecting a target do not stop it.
- While on, you count as a phantom everywhere (`PhantomManager.isPhantom`): bot-only rules apply to you, and modules
  that ignore bot kills (Interlude+) do not count your kills. It never starts PvP.
- `GmOnly` in `config/module.ini` limits it to GMs.

## 0.2.0
- Rewritten on the real hot-bot logic (0.1.0 was a simple standalone loop in the L2LW_Sat_Modules repo).

## 0.3.0
- On-screen status: the bot's current decision as white text at the top of the screen every second (class recovery,
  resting, spreading out, kiting back, post-kill breather, picking up loot, fighting or going for X with its level and
  HP, roaming, looking for a target), with your HP/MP, the last skill used and whether the class playstyle or plain
  AutoUse picks the skills. `ShowStatus` turns it off. Needs `PhantomManager.autopilotStatus` (same branch).

## 0.4.0
- Party leader waits for its party: with a party, the autopilot leader starts no new pull (it holds after the
  post-kill breather and does not roam) while a living member nearer than 4000 is farther than 900 away, or below
  60% HP or 30% MP. The status line says who it is waiting for and why. Members still follow and assist through the
  party AI (alts via `.alt`, recruits), in the default Assist stance. Constants `AUTOPILOT_PARTY_*` in PhantomManager.

## 0.4.1 (fixes from an independent review)
- Critical: `//phantom clear` and `//phantom reload` despawn every phantom and delete non-persistent ones from the
  database; an autopilot character is now handed back instead (`despawn` checks `autopilot`), never removed or deleted.
- A friend's party invite or whisper treated the autopilot character as a befriended bot (adopted it as a recruit /
  answered with the bot brain). It is now invited like a player and the whisper reaches you.
- A party member on autopilot keeps its share of drops and adena (`Party.isLootEligible`).
- The leader's party wait is capped at one minute past the loot window, so an AFK member cannot freeze it.
- Turning autopilot off stands you up if you were resting; a tick holding stale state cannot restart the hunt after off.
- `GmOnly` now defaults to True. Docs: only a mouse click to move hands control back, not keyboard movement.
- Still true while on: you count as a phantom (Interlude+ ignores your kills; summon crystals, Olympiad and server
  metrics treat you as a bot); your AutoUse skills, buffs and actions are cleared when it stops (players have none of
  their own on Interlude); the shots and potion auto-use it turned on stay on.

## 0.4.2
- Fixed: the hunter logic's "defer to a real player fighting this monster" rule counted the autopilot character
  itself, so it dropped every monster the moment the monster turned on it or it landed a hit (stuttering on the way in,
  switching targets before the kill), skipped monsters coming at it when picking a target, and never retaliated.
  `isContestedByPlayer` now ignores the hunter and its own party. Ordinary phantoms have no client, so nothing changes
  for them.

## 0.4.3
- Adding an autopilot character as a friend no longer runs the bot path. That path accepted on your behalf and moved the character to the bot account. It now sends the normal friend dialog.
- Duels: a challenge to an autopilot character, from a player or from a bot, now shows you the normal duel dialog. Before, the bot logic answered and spoke for you.
- Recommending an autopilot character no longer makes it recommend back on its own.
- A party bot's "summon me" order now treats an autopilot character as a real player.

## 0.4.4
- Fixes the leader stuttering in a party. Drops from party members' kills were left on the ground: auto-play kept walking to them, and the hunter logic kept handing out a new target. Now no new target is handed out while auto-play has loot to pick up. This applies to every hunter bot, not only autopilot.
