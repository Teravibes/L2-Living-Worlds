# Classic P110 map raid availability

The World Info raid list requested boss status but the P110 adapter discarded its
request, so it never received an availability update. The Classic-only route now
answers the request from native raid and grand-boss manager state.

## Wire contract

- Request D0:129: a 32-bit count followed by that many 32-bit NPC IDs.
- At most 500 entries, matching the client map-data iteration bound. The body must
  have exactly4+4*count bytes and every NPC ID must be positive.
- Duplicate IDs collapse in first-requested order.
- Response FE:1B9: a 32-bit available count followed by the available NPC IDs only.
  The response is an immutable query-time snapshot, including an explicit empty
  response when no requested boss is available.
- Only ready in-game requests execute. Existing encryption, state, detached-client
  and queued-dispatch guards remain. Malformed ready in-game lists return
  ActionFailed without querying boss state or disconnecting the session.

## Native state and scope

An ordinary raid is available only when RaidBossSpawnManager reports ALIVE.
A known epic can be available when no ordinary raid state exists and its tracked
GrandBossManager status is 0, matching the Classic availability convention.
Missing epic state is not treated as 0. A dead ordinary raid cannot fall through
to an epic default. Unknown, dead and busy requested bosses are not advertised.

The handler reads manager state only. It changes no spawn, HP, respawn timer,
database row, loot rule or native Interlude packet. No request-time SQL is added.
Availability refreshes when the client asks; this is not a continuous push feed.

The client must already have the World Info panel and the raid catalog entries
it wants to display. This change does not add bosses to the client catalog or
port the older Quest/Hunting Zone/Raid/Siege Information tab layout.

## Validation and deployment

P110RaidStatusTest covers exact empty/populated response bytes, immutable
snapshots, refreshed ordinary/epic states, unknown IDs, duplicate IDs, request
bounds and malformed frames, actual dispatch, queued state changes, detached
clients, missing players and retained encryption guards. 601 focused checks pass.
Full JDK 25/Ant builds and all Classic/Interlude protocol regressions pass in both
repositories, including prior Party Matching and resurrection checks. Native
in-game rendering remains a retest.

Deploy the rebuilt libs/GameServer.jar and restart the game server. No database,
config, datapack or additional client change is required for the status reply.
Keep the current map/UI client patch installed. The launcher manifest needs no
new entries because server JARs are included automatically.

The inspected Classic client catalog currently lists Queen Ant (29001), Core (29006),
Orfen (29014) and Baium (29020). Their NPC IDs match native Interlude epic IDs. The
status adapter supports future expanded client catalogs, but it does not itself
add ordinary raids or more map tabs to the client.
