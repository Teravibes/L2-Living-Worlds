# Classic P110 pets and servitors (owner side)

Summoning a pet or servitor sent the Classic owner native packets that had no P110
codec, which disconnected the session. The owner lifecycle is now converted.

## Outgoing (server to Classic owner)

| Native packet | Classic opcode | Notes |
| --- | --- | --- |
| PetInfo | B2 (summon info) | Classic layout: 16-bit speeds, 64-bit SP, byte level, NPC-string ids, effect list, status mask. |
| PetStatusUpdate | B6 | Native fields plus a trailing int 1. |
| PetStatusShow | B1 | Adds the summon object id, taken from the owner's current summon. |
| PetItemList | B3 | Classic item rows. |
| PetInventoryUpdate | B4 | Classic item rows. |
| PetDelete | B7 | Same body. |
| SetSummonRemainTime | D1 | Same body. |

Other players already received SummonInfo; it is unchanged.

## Incoming (Classic client to server)

| Request | Opcode | Conversion |
| --- | --- | --- |
| RequestPetUseItem | 94 | Object id only. A 16-byte body (object id, long, int) is accepted and the extras dropped. |
| RequestGiveItemToPet | 95 | 64-bit count narrowed to a checked int, must be 1 or more. |
| RequestGetItemFromPet | 2C | Same narrowing; trailing int kept. |
| RequestChangePetName | 93 | Name must be one terminated string with nothing after it. |
| RequestPetGetItem | 98 | Object id only. |

Wrong lengths, counts below 1 or above int range, and bad strings reject the Classic
session. Native handlers still decide everything else.

## Defaults (Interlude has no equivalent)

- Magic accuracy, magic evasion, used and maximum summon points are sent as 0.
- Reputation is the negated native karma, as in the other Classic actor packets.

## Deploy

Replace GameServer.jar only. No client, data or database change.

## Still needs a live Classic check

- Summon a servitor and a pet: no kick, pet window opens, HP/MP/fed bars update.
- Pet inventory: open, give an item, take an item, use an item, rename.
- Servitor timer bar (SetSummonRemainTime) counts down.
- Whether the client sends extra bytes with RequestPetUseItem beyond the 16-byte form.
- Whether zero summon points hides or distorts the summon window.
