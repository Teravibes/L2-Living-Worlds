# Classic effects, shared-group cooldown and fishing as seen by others

## Converted for Classic clients (GameServer.jar only)
- `Earthquake` 0xD3, `SpecialCamera` 0xD6 (11 ints, same fields as native), `ExUseSharedGroupItem` 0xFE 0x4B (elixir / Ancient Book cooldown, also on login).
- `ExFishingStart` 0xFE 0x1E and `ExFishingEnd` 0xFE 0x1F, so a Classic player near a fishing player or fishing bot is no longer kicked.
  - Type byte (before the bait position) and rank byte (after it): night lure = 2, any other lure = 1. Native fish group is not sent.
  - End reason byte: win = 1, lose = 0.
- Interlude bytes are unchanged.

## Not converted
- `ExFishingStartCombat` and `ExFishingHpRegen` (Interlude minigame) have no Classic packet. `GameClient.sendPacket` drops them for Classic clients: no packet, no disconnect, no log.
- Native quirk kept as is (same in upstream Classic): the `SpecialCamera` constructors that take a range swap it with the duration, and the talker constructor sends duration 0.

// shortcut: Classic fisher gets no minigame and the fish escapes on the native timer, upgrade when the owner picks refuse/auto-resolve/port

## Live Classic check still needed
- Fishing byte values (2 night / 1 other, end 1 win / 0 lose) come from the Zaken layout comments, not a live client.
- Cast a line as Classic: cast animation shows, minigame never opens, fish escapes after the native timer.
- Watch a fishing bot from a Classic client; trigger an elixir cooldown and relog while on cooldown; watch a Baium/Antharas camera and quake.
