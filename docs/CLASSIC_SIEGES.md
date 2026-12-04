# Classic P110 castle sieges and spectating

Opening the siege window or spectating no longer disconnects a Classic player.

## Outgoing (native packet -> Classic layout, Classic 2.5 Zaken)

- `SiegeInfo` -> 0xC9 (castle and siegable hall). `SiegeAttackerList` -> 0xCA. `SiegeDefenderList` -> 0xCB.
- `ObservationEnter` -> 0xEB (x, y, z, 0, 0xC0). `ObservationExit` -> 0xEC (x, y, z).
- Data comes from native castle, siege, clan and hall state. Clan ids missing from the clan table are skipped
  and the row count matches the rows written. An owner id without a clan object sends an empty owner block.
- Defender list: owner first, then confirmed defenders, then waiting clans (type 1 / 2 / 4). The
  "registration valid" flag is set when the castle has an owner and the siege time is already chosen.
- Signed-up time is always 0 (the server does not store it). Attacker ally-leader name is empty, as in Classic.

## Incoming (Classic opcode -> native handler, unchanged rules)

0xAA RequestSiegeInfo, 0xAB RequestSiegeAttackerList, 0xAC RequestSiegeDefenderList, 0xAD RequestJoinSiege,
0xAE RequestConfirmSiegeWaitingList, 0xAF RequestSetCastleSiegeTime, 0xC1 ObserverReturn.
All fields are 32-bit (same as native, no narrowing). Any body with the wrong length drops the Classic session.
Registration, approval, time choice and leaving observer mode run the native Interlude code; its checks differ
slightly from Classic 2.5 (e.g. no "cancel after registration closed" refusal) and were left as they are.

## Deploy

Deploy GameServer.jar only. No client, datapack, config or database change.

## Still needs a live Classic check

- Siege window layout with owner, defenders, waiting clans and the leader's time-picker list.
- Join/leave siege and approve/refuse defender buttons refreshing the lists.
- Olympiad and castle spectating enter and Exit buttons (camera and return position).
- Hall siege info (siegable clan hall) renders with the castle layout.
