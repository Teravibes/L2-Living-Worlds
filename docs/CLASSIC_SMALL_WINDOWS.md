# Classic small windows

Deploy GameServer.jar only. No client or data change.

## Converted (Classic players no longer disconnected)
- Monster race track (`MonRaceInfo`, sent to everyone in the Derby Track zone). The other race packets (system messages, sounds, object deletes) already had codecs.
- Ping reply (`NetPing`; the Classic ping request was already routed).
- Raid point record (`ExGetBossRecord`, request D0:3D).
- Town map boards (`ShowTownMap`), dice (`Dice`), calculator (`ShowCalculator`), new-mail marker (`ExMailArrived`).
- Cursed weapon list and locations (`ExCursedWeaponList`, `ExCursedWeaponLocation`, requests D0:2A and D0:2B).
- Clan hall list (`ExShowAgitInfo`, request D0:3B). Rows and the type value are the native ones (auctionable halls only).

Request bodies are checked exactly: the three list requests must be empty, the boss record request exactly one int. Anything else closes the session like other malformed Classic input.

## Not supported on Classic (owner decision)
For a Classic player these packets are dropped in `GameClient.sendPacket`: no frame, no disconnect, no log. The window just does not open. Interlude players still receive them unchanged.

- Freight: `PackageSendableList`, `PackageToList`
- Try-on: `ShopPreviewList`, `ShopPreviewInfo`
- Large clan crest: `ExPledgeEmblem`
- Christmas seal: `ShowXMasSeal`
- Kamael slideshow: `ExShowSlideshowKamael`
- GM tools: `ExServerPrimitive`, `Snoop`, `SunRise`, `SunSet`, `AdminForgePacket`, `ExColosseumFenceInfo`

These stay listed by the P110 coverage script (no codec); the guard is what keeps them from kicking.

## Experimental: Seven Signs record
Classic reserves the slot (server 0xFB, request 0xC8) but no Classic server implements it. `SSQStatus` is sent with High Five's layout under those opcodes (pages 1 to 4; the native writer runs once and its bytes are widened: stone contribution, adena to collect and every page 1 and festival score become longs, page 4 seal message ids become ints). The request must be one byte, page 1 to 4. A live test decides. If the client misbehaves, revert the commit that added this to put `SSQStatus` back on the not-supported list.

## Still needs a live Classic check
- Race track: stand in the zone through a full race.
- Ping, boss record, cursed weapon windows, clan hall list, town map, dice, calculator, mail marker.
- The Seven Signs record window, all four pages.
- That each unsupported window simply does not open.
