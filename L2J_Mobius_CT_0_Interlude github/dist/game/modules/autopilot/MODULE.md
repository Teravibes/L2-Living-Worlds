# Autopilot (module `autopilot`)

Testing tool. `.autopilot` hands your own character to the hot-bot field-hunter logic (`PhantomManager`), so it hunts
exactly like a field phantom of your class around where you stand: the AutoPlay scanner, target deconfliction and
post-kill breathers, the mage casting/kiting tick, rest and roam, class recovery and the class playstyle engine.

- Needs the core change on branch `feature/autopilot` (`PhantomManager.startAutopilot/stopAutopilot/isAutopilot`):
  rebuild the server; the module alone does nothing on an older GameServer.jar (it will not compile).
- Your shots and best healing potion are switched to auto-use if you carry them. Nothing is added to your inventory.
- Hands control back when you click to move or use the movement keys, teleport, log out, or type `.autopilot` again.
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
