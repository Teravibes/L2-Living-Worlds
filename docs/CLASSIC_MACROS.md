# Classic macros

Classic macro creation and editing preserve the complete 32-bit icon field, including
custom skill/icon values. The native macro handler still validates names, descriptions,
command length, duplicate names and the 24-macro limit. The existing integer database
column stores the full icon; no schema migration is required.

Each successful mutation publishes one Classic E8 delta:

| Operation | Update type | Changed id | Count | Body |
|---|---:|---|---:|---|
| Create | 1 (ADD) | New macro id | 1 | Created macro |
| Edit | 2 (MODIFY) | Existing macro id | 1 | Edited macro |
| Delete | 0 (DELETE) | Deleted macro id | 0 | No macro body |

Deleting a stale client-only id sends the same deletion acknowledgement without a
database mutation. Native shortcut cleanup and owner-scoped persistence remain in place.
Login and explicit full-list publication still send all persisted macros as LIST rows,
with changed id zero and the total macro count. An empty list sends count/presence zero.

The native Interlude request keeps its one-byte icon field and full-list mutation
updates. Classic output uses the full-width icon for both deltas and login lists.

## Validation

The regression suite exercises actual request dispatch and native handlers with JDBC
terminated in memory. It checks creation/edit/deletion, no duplicate delta rows, signed
32-bit icon boundaries, SQL bindings, native restore, login snapshots, stale/last deletion,
shortcut cleanup, native validation, malformed frames, queued state guards and Interlude
mutation snapshots. The prior friend/macro suite remains enabled.

An overlay of the installed server JAR passes 466 macro lifecycle checks, 96 existing
friend/macro checks, all 60 protocol groups and 601 additional raid-preservation checks.
Only six existing class entries are replaced and two helper entries added; all other JAR
entries are preserved. Both repository builds use JDK 25 and Ant, and their full protocol
suites pass. These are offline server/wire checks; actual client rendering, icon selection
and restart behavior still require an in-game retest.

## Deployment

Build with JDK 25 and Ant and replace libs/GameServer.jar while the game server is
stopped, then restart. No client, data, config, schema or patch-manifest change is needed.
For an installation carrying newer local fixes, use the candidate verified against that
exact baseline rather than an older complete repository build. The candidate is staged;
the running server has not been replaced or restarted.
