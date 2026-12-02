# Classic resurrection request compatibility

The Classic death window sends opcode `7D` plus one little-endian 32-bit destination.
Its enum differs from the native Interlude request:

| Classic value | Meaning | Native value |
|---|---|---|
| 0 | Town | 0 |
| 1 | Clan hall | 1 |
| 2 | Castle | 2 |
| 3 | Fortress | Refuse; no native counterpart |
| 4 | Siege headquarters | 3 |
| 5 | Fixed revival / Use Feather | 4 |
| 6, 7 and other values | Unsupported | Refuse |
| 27 | Native jail destination | 27, with native jail check |

Previously Classic fixed revival reached native point 5, an unfinished agathion no-op.
The Classic adapter now validates an exact four-byte body and translates the enum.
Unsupported values receive ActionFailed without disconnecting the session. Malformed
lengths use the existing malformed-input rejection. No client file changes are needed.

RequestRestartPoint is unchanged. GM access, actual self-resurrection item eligibility
and consumption, living/dead/canRevive state, event ownership, festival override, siege
handling and jail override remain native. The translator does not grant items or revive
a player itself. Native Interlude packet handling is unchanged.

Run tests/run_protocol.ps1 with JDK 25 and Ant. The focused regression covers enum,
input bounds, native GM/item/eligibility/event/jail checks. Live Classic click testing
is still required after deployment.

Known retained native caveat: if an item passes the self-resurrection template check
but all three hardcoded item consumption attempts fail, native case 4 takes its existing
festival-style location fallback. This patch does not change that policy. The offline
failure fixture verifies no direct revival/item mutation; it does not establish safety
of the online teleport fallback. Review that native behavior separately if required.

Delivery: rebuild GameServer.jar using JDK 25 and Ant, install it and restart the game
server. No config, data, database schema, client files or non-JAR patch-manifest entries
change for this fix.
