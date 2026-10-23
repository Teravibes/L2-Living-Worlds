# Autopilot (module `autopilot`)

Testing tool. `.autopilot` hands your own character to the hot-bot field-hunter logic (`PhantomManager`), so it hunts
exactly like a field phantom of your class around where you stand: the AutoPlay scanner, target deconfliction and
post-kill breathers, the mage casting/kiting tick, rest and roam, class recovery and the class playstyle engine.

- Needs the core change that ships with it (`PhantomManager.startAutopilot/stopAutopilot/isAutopilot`):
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

## 0.5.0
- `.autopilot` now plays your character as a hot **Living Population bot**. The life step the hot living bots run decides, and the character acts it out: it hunts, leaves a zone once it has outgrown it, travels (walking, gatekeeper, Scroll of Escape), shops in town, trains, changes class, and goes back to town after dying. Your character gets an in-memory bot record: it is never saved, never cooled and never deleted. On stop, whatever it moved into its bot bag comes back to your inventory. It spends your adena, sells loot and swaps gear like a bot, so use a test character. It needs Living Population running with travel on; otherwise it falls back to the plain hunter and says why.
- `.autopilot spot` is the old mode: the plain field hunter around the spot where you started it.
- `.follow <name>` follows a real living bot while you are hidden and cannot be hurt, so the bot stays live in front of you. A cold bot is woken by standing at its spot. The status line shows what it is doing. `.follow` again, or a click to move, stops it.

## 0.5.1 (fixes from the independent review)
- A living autopilot is never cooled: cooling would have saved your character and removed it from the world. Before this fix, a dwarf Artisan, Warsmith or Maestro triggered it on its first town trip.
- Artisans, Warsmiths and Maestros, and characters with subclasses, fall back to the plain hunter. The Merchant's crafting trade and the class master's base-class change are not made for a real character.
- Loot stays in your own bag. Nothing moves into a bot bag, so nothing can be lost on logout, server stop or a crash. Your autopilot posts no crafting orders.
- Logging out or a server stop now lets go of the autopilot cleanly (no leftover hot entry).
- Gatekeeper and Scroll of Escape teleports let your client finish the teleport itself.
- `.watch`: dying while watching puts your normal visibility back, and it no longer re-teleports while you are still loading in.

## 0.5.2 (runs the real hot-bot code; known issues listed, not worked around)
- Back to the real hot-bot path: loot moves into the bot bag and is sold to the town trader on town trips, as a hot living bot's is, and the autopilot posts crafting orders like any hunter. The 0.5.1 changes that diverged from that are removed.
- Its trader sales now reach the town's stock. A bot's sales go there when its row is saved, but the autopilot's row is never saved, so before this they were lost from the economy.
- Logging out (or going to character select) hands the character back BEFORE the save, so the bot bag is in your inventory when it is saved.
- Kept: an autopilot is never cooled (cooling saves and deletes the character), Artisans, Warsmiths, Maestros and characters with subclasses fall back to the plain hunter, and client teleports finish normally.

### Known issues (accepted, not worked around)
- **A crash or a hard kill of the server loses the bot bag.** The autopilot's row lives only in memory. Logout, character select, a kick and a normal server stop all give it back before the save.
- **Offline-play / offline-trade mode:** if the client drops into offline mode, the autopilot keeps running with no client. The bag is only given back at server stop.
- **Item stack limits:** bag items come back as normal items, so a full inventory can push some onto the ground.
- **Stopping clears the character's auto-use skills and buffs:** all of them, not only those the autopilot set.
- **Crafting orders:** the autopilot posts gear orders like any hunter, and only Merchant Sateya fills them. An order still open when you stop lapses the normal way (any advance is refunded to you). The advance and the trade are paid with your character's real adena.
- **Economy numbers:** the economy ledger counts the autopilot's money like a bot's.
- **Gatekeeper or Scroll of Escape teleports** with your real client have not been tested in game.
- **Other shot grades and spare arrow stacks:** the supply sync keeps only the shots for the equipped weapon and one arrow stack on the character; shots of other grades and other arrows it carries are removed on the first sync (as for a hot bot, but an autopilot has no bag capture that saves them first). Bank them before starting.
- 0.5.2 review fixes: a failed hand-back never skips the logout save; the autopilot's orders and refunds are handled as a bot's (before, a refund could be lost and one open order stalled every hunter's crafting); its last trader sales are committed when it stops; a lost bag is logged.

## 0.5.3
- `.watch` is renamed `.follow` (the Living Population's `.livingpop watch` shows a bot's decisions in chat; `.follow` is the camera that follows it).

## 0.5.4
- Party wait refills: once a member drops below 60% HP or 30% MP, the leader waits until that member is back to 85% HP and full MP (a hunter's own stand-up levels), at most 5 minutes; before, it let go at exactly 30% MP, so mages never refilled. The 60-second cap still applies to members catching up.
- The autopilot's bot record starts with the shots, potions, Scrolls of Escape and arrows the character carries, so its first decision is no longer a restock trip (and the first supply sync no longer empties the character's stacks).
