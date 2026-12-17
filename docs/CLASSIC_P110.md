# Classic P110 and Interlude clients

The server accepts the Classic P110 client alongside its existing Interlude clients. Both use the same
accounts, characters, native Interlude gameplay and game-server port. Classic-specific gameplay systems
are not added by selecting the Classic client.

## Build and configure

Build both server JARs with JDK25 and Ant. Update both GameServer.jar and LoginServer.jar together, then
restart both servers. No database migration is required for this protocol support.

In login/config/Server.ini:

```ini
LoginserverPort = 2106
ClassicLoginPort = 12306
ShowLicence = True
```

Interlude keeps its existing LoginserverPort, protocol-revision configuration and encryption policy.
Classic connects to ClassicLoginPort and always uses the game-connection cipher. Both login listeners use
LoginserverHostname. The shared game server still uses its configured port, normally7777, advertised address
and database. Allow the Classic login port through the host firewall when connecting from another machine.

Set ClassicLoginPort=0 to disable the additional listener. An existing configuration without that setting
also leaves it disabled until the operator installs the updated configuration. The shipped configuration
enables12306. ShowLicence=True is required for Classic four-key authentication; an invalid or unavailable
Classic endpoint is logged without shutting down the Interlude login listener.

The update manifest includes login/config/Server.ini. The normal configuration updater backs up the previous
file and preserves operator settings under config-backup/before-<version>/. Check CHANGES.txt after updating.
No existing manifest entries are removed by this change.

## Client files

The prepared Classic client is configured for127.0.0.1:12306. Extract its whole folder and run system/l2.exe.
Keep the ui_asset_test directory with it: the configuration loads the working UI/font/map textures there.
For another server, use a compatible client INI editor to change ServerAddr in system/l2.ini. The engine login
port must match ClassicLoginPort. The Classic client archive is distributed separately from this repository.

## Compatibility and scope

Interlude requests continue through the native handler, packet writers and broadcast cache. The game profile
is fixed once per connection. Classic serializes native gameplay state using recipient-specific P110 codecs,
with isolated authentication/session ownership and no fallback to Interlude wire bytes.

The integration contains no automatic test-character creation, phantom spawning or diagnostic login messages.
Native player and phantom behavior is shared. Existing client-extension capabilities remain available to
their compatible Interlude client; they are not negotiated by the Classic client. P166 experimentation is
not included in this support.

Validated P110 paths include login/character selection, movement, combat, loot, equipment, inventory, NPC and
quest dialogue, tutorials, teleport, party buffs/phantoms, personal warehouse, private stores, shortcuts,
recommendation feedback, clan and alliance crests and the admin-panel request. Protocol coverage is explicit rather than a claim that
every later-chronicle window or GM command is implemented. Unsupported outgoing layouts are logged and the
affected connection closes instead of receiving corrupt native bytes. Tactical Token markers and bookmarks
remain outside the tested coverage.

Per-area Classic codecs (each doc lists what is converted, what is not, and the live checks):
- Pets and servitors (owner windows, pet inventory, feeding, rename): docs/CLASSIC_PETS.md
- Boats (see and ride) and zero-speed objects: docs/CLASSIC_BOATS.md
- Boss/quest earthquakes and cameras, shared-group item reuse, fishing seen by others: docs/CLASSIC_EFFECTS.md
- Castle siege windows, Olympiad and castle spectating: docs/CLASSIC_SIEGES.md
- Skill enchanting (normal enchant only): docs/CLASSIC_SKILL_ENCHANT.md
- Castle manor: docs/CLASSIC_MANOR.md
- Monster Race, ping, boss record, town map, dice, calculator, mail notice, cursed weapons, clan hall
  list, the no-kick guard and the experimental Seven Signs record: docs/CLASSIC_SMALL_WINDOWS.md

## Regression checks

Run tests/run_protocol.ps1 from PowerShell. It builds the server and runs immutable Interlude game/login
fixtures, mixed-client broadcast-cache and encryption checks, Classic login/session ownership checks and
the P110 request/reply suites. No live database writes are made by those protocol tests. The runner also loads each shipped server JAR
in isolation, resolves every P110 class signature, and checks exact GS/LS authentication request/response
bytes without build/bin or the other server JAR. Shared authentication wire code lives under commons
so both deployed JARs contain it; login-side ownership checks remain inside LoginServer.jar.

The existing tests/run_all.sh remains the general gameplay/editor/brain regression suite. Before this change,
the target branch already failed its adena-rate editor rows and generated l2admin INI-default checks; those
baseline failures are tracked separately from protocol compatibility.

## NPC merchant transactions

Classic NPC Buy and Sell confirmations delegate to the native merchant handlers after checked conversion
of 64-bit quantities into the Interlude item range. Native shop authorization, prices, taxes, stock,
inventory limits and money checks still apply. The Classic combined window opens before the sell pane,
keeps the real buylist binding on Buy, and receives its completion reply only after a successful native
transaction. Closing refreshes inventory without reopening it. The displayed sell price honors
MerchantZeroSellPrice. Merchant refunds are not exposed by this adapter.

This correction deploys GameServer.jar only. LoginServer.jar, client assets, configuration and the
non-JAR patch manifest do not change. Offline tests cover real routing/native decoding, malformed
quantities, recipient packet order, completion, close handling and unchanged Interlude merchant bytes.
A live grocery purchase and sale remain the final client check after deployment.

## Community board

Classic board open (0x5E), navigation through the existing bypass handler and six-field form submission
(0x24) delegate to the native board handlers. ShowBoard uses P110 opcode 0x7B with the existing server
visibility, navigation links and content payload. This preserves module pages, three-part HTML,
multiedit content and close replies. Form decoding requires six complete terminated strings without
surplus bytes. Native disabled-board policy still applies; Interlude keeps its original wire format.

The fix requires GameServer.jar only. No client, login, configuration or non-JAR patch changes.
Offline checks execute native open/navigation/write handlers and pagination, verify exact Classic and
Interlude replies, and reject malformed inputs. Live board testing remains after deployment.

## Automatic shots and legacy board layout

Classic shot requests (D0:0D) carry item, enable state and a client UI selector. The adapter
validates the framing, item and state, delegates the native two-field request and reports the correct physical,
magic or summon category in the reply. Full inventory publication advertises matching-grade available
shots without enabling them or altering native automatic-use state. Native weapon-grade, inventory,
store, death and Olympiad checks still apply. The offline Squire's Sword (2369) / no-grade Soulshot
(1835) fixture runs native activation, initial charge, repeated recharge and disable. Item handlers in
that fixture record recharge calls in memory; a live combat test still needs to confirm consumption.

Legacy custom community pages use a narrow 20/500-pixel table shell. Classic recipients adapt that
shell before HTML action caching and page splitting, center its wider columns, use the available logo
texture path and reduce the solid-black panel background. Other module pages and all Interlude HTML
remain unchanged. A separate Classic client patch repairs BoardWnd background/tab texture paths to
the corresponding exports in its existing UI overlay. Back up system/interface.xdat and close the
Classic client before applying that patch. Client assets are distributed separately from this repo.

Deploy GameServer.jar only, plus the separate client board texture-reference patch. No login or server
configuration changes. The client's six-slot auto-potion panel is a separate client script that sends
ordinary item-use requests; it is not the soulshot selector and was not changed by this correction.

### Board visual follow-up

The first client patch repaired tab/background paths but did not replace five missing custom tab
icons. The follow-up client patch retains those earlier fixes and binds the five tabs to existing
community-board icons. It changes only interface.xdat; no texture package or shot data changes.
The server now gives the legacy board its two explicit column widths (130/620) instead of allowing
the HTML renderer to distribute them, and replaces the unrendered legacy logo with a text heading.
Nested navigation, commands, native Interlude HTML and unrelated module pages are preserved.
Deploy the rebuilt GameServer.jar and apply the follow-up client patch with Classic closed.
The patch is verified structurally and reverses exactly to the installed previous version; visual
confirmation after the restart is still required.

### Clan login and compatibility audit (2026-11-28)

A missing PledgeSkillList codec rejected every Classic character entering the world while in a clan.
The same login path also lacked roster and status codecs. The clan adapter now encodes the native
skill list with the P110 squad-count field, server IDs, status/large-crest metadata, complete main
and subpledge rosters, member online flags, clan information, invitations, privileges and war lists.
Roster expansion happens before queuing; serialization does not run the CT0 roster writer's packet
sending or UserInfo side effects. Native clan/alliance/privilege rules and living member visibility remain.

P110ClanInput delegates 22 regular and eight extended requests to the existing native handlers.
Tests cover their real routing, decoded fields, state gates, exact length, bounded strings, crest
upload bounds and unchanged privilege masks. Normal crest fetching retains its existing adapters.
Classic invite-by-name resolves online names to the native invitation handler; unknown targets retain native refusal.
No Classic-only recruitment, bonus or attendance system is added.

P110ClanWarehouseTest checks literal clan type-2 empty/populated/sorted packet layouts and runs
native routed deposit/withdrawal refusal paths. It verifies leader-only and warehouse-privilege
restrictions, authorized arrival at the native capacity refusal, disabled account transactions,
and that a private-board entitlement cannot authorize clan warehouse access without its NPC.
Existing warehouse tests cover 64-bit amount conversion, invalid/duplicate rows and active-container sizes.
No production warehouse defect was found by this audit; its native authorization is retained.

Validation: JDK 25 + Ant builds and full Classic/Interlude protocol suites pass on the private and
release integration copies. New tests are P110ClanTest, P110ClanInputTest and P110ClanWarehouseTest.
The clan wire fixture also checks repeated roster serialization and mixed-client native packet stability.
These offline checks do not prove successful persistent warehouse transfers/fees, the NPC opener,
living-clan officer exceptions, populated war-list gameplay or a whole live clan session.
Retest clan login, member UI/privileges, invitation/join/leave, normal crests, and warehouse deposit/
withdrawal with leader and ordinary-member accounts after deploying.

Known remaining protocol surfaces: large-crest chunk requests (D0:10/11), the GM clan inspection
packet and Classic-only recruitment/bonus UI are not adapted. The Interlude core has no matching
Classic recruitment or bonus service. These remain unsupported rather than bypassing native policies.

Native packets with no Classic window are not sent to Classic recipients (no disconnect, the window
does not open): the Interlude fishing minigame (ExFishingStartCombat, ExFishingHpRegen; a Classic
fisher's catch escapes on the native timer), freight, try-on preview, large crest, Xmas seal, Kamael
slideshow and the GM debug/snoop/sun/forge/fence packets. Lists: GameClient.sendPacket and
P110SmallWindowPackets.UNSUPPORTED.

Linux runner for these tests: bash tests/run_protocol.sh [TestName ...] (javac only, no server or
database; skips P110PackagedRuntimeTest, which needs the ant-built jars). run_protocol.ps1 stays the
full run.

Deploy only the rebuilt GameServer.jar matching the server repository. No LoginServer.jar, client patch, database migration, configuration
or datapack change is required. Live deployment and retesting remain pending.

### Classic automatic shots (2026-11-28)

The server no longer requires the incoming client UI selector to equal the item-derived shot
category. The Classic bar sends a zero-based selector, so the old equality check rejected valid
spiritshot and blessed spiritshot requests. Item, enable state and framing validation remain,
along with the native inventory, weapon, store, death and Olympiad rules.

ExAutoSoulShot replies now use wire slots 0..3. The native client adds one to produce UI slots
1..4. This corrects physical, magic and summon shot indicators without changing Interlude bytes.
Malformed shot requests report their length or public item/state/selector fields.

Both JDK25/Ant builds and full Classic/Interlude protocol suites pass. The expanded shot fixture
covers 90 input combinations, 18 native activation/recharge/disable scenarios and zero-based reply
slots. The regressions failed before the corrections. The item-handler probe counts native calls
in memory; actual shot consumption and spell effects still need live confirmation.

Standard Classic client behavior is retained: with [Localize] UseAutoSoulShotClassic=true, use the
dedicated auto-shot bar. Setting it to false in the encrypted client system/l2.ini disables that
bar and restores legacy hotbar right-click toggling. Change it with an L2-compatible INI editor
and restart Classic. No patched NWindow.dll or coexistence patch is required for this update.

Deploy GameServer.jar only. No LoginServer.jar, client DLL, database, datapack or server configuration
change is required. The patch builder already includes GameServer.jar automatically, so these Java
fixes need no new patch-manifest entry. Live BSS activation and consumption remain pending.

### Clan-hall entry and login (2026-11-28)

AgitDecoInfo was missing from the P110 adapters. ClanHallZone sends it whenever a player spawns in
or enters an auctionable clan hall, including a relog at a saved hall location; the clan-hall NPC
also sends it after decoration changes. This location-dependent path is separate from the direct
clan packets in EnterWorld. The explicit codec remaps native F7 to Classic FD and preserves the
native hall id and twelve decoration bytes, including the native function/grade decisions.

P110ClanHallTest covers 149 empty/populated and function/grade-boundary payloads, the actual P110
writer in ENTERING state, repeated/mixed-recipient serialization, unchanged native frame bytes,
and continued rejection of unrelated unsupported packets. The regression failed before the mapping.
Both JDK25/Ant builds and full Classic/Interlude protocol suites pass.

The bounded adjacent-zone/login source audit checked system messages, event triggers, compass zones,
status/effect/skill updates, water gauges, zone teleports and siege dismount replies; those already
have codecs. This is not a live whole-login or complete residence-system acceptance test. The tester
must retry logging in inside the hall, entering it and refreshing decorations after deployment.

Deploy GameServer.jar only. No client DLL, database, configuration or datapack changes are needed,
and Java fixes require no new patch-manifest entry because the JAR is always included automatically.

## Classic offline stores (2026-11-28)

The .offline command sends a ConfirmDlg before the native DlgAnswer handler can enter offline
trade. P110 was missing both paths, so sending the prompt rejected the session and normal cleanup
removed the shop. The adapter now sends F3 with native message ids, DWORD count/type fields and
Classic parameter widths, and routes the exact C6 answer to the native handler. Offline-trade
eligibility, store lists, inventory, persistence and market discovery retain their native rules.
The exit prompt is message 125 in both clients. Interlude keeps ED/C5.

Offline regression covers prompt/text/timer/requester frames, narrowed castle/skill parameters,
accept/cancel decoding, actual native cancel/closed-store refusal, malformed input and connection
state guards, and unchanged Interlude bytes. Live .offline confirmation, retained shop, buyer
transaction and Community Market listing still need an in-game retry. Deploy GameServer.jar only;
no client, configuration, database or datapack changes are required. The patch includes the JAR
automatically, so this fix requires no additional manifest entry.

Verification: both isolated JDK25/Ant builds and complete Classic/Interlude protocol suites pass.
Focused source review found no actionable issues; live store retention/purchase remains pending.

## Classic inventory update replay (2026-11-28)

P110-INT-014: the Classic InventoryUpdate writer retained the shared pending entries after sending.
Later updates, including consuming shots, resent old ADD rows. The client could accumulate repeated
equipment icons until a full inventory refresh. The packet replay was reproduced with the actual
Classic and Interlude writers: five initial additions were resent on every subsequent shot update
in Classic; Interlude sent just the new modification and drained its pending entries correctly.

The Classic writer now clears the sent entries under the existing map lock after successful row
serialization, matching the native lifecycle. No stock inventory, item ownership, database or
Interlude writer code is changed. P110InventoryLifecycleTest covers repeated combat-style updates,
ADD/MODIFY/REMOVE, empty flush and coalescing through the real packet writer. Interlude frames are
checked against their pre-fix SHA256 baseline. Full build/suite results are recorded below after
verification. Live inventory-open combat and refresh remain pending. Deploy GameServer.jar only;
no client/configuration/datapack update or additional patch-manifest entry is needed.

Verification: isolated JDK25/Ant build and the complete Classic/Interlude protocol suite passed.
Interlude lifecycle bytes match the pre-fix SHA256 baseline. Live combat retest remains pending.

### Combat text, inventory and buy-shop corrections (2026-11-29)

Classic damage status now includes the damage source and normal/DOT kind, including small HP changes
and player damage that would otherwise be delayed. Native Interlude status frames remain unchanged.
RequestSaveInventoryOrder delegates to the native owner-checked persistence path with exact row bounds.
Inventory publications carry immutable current-weight/capacity companions for login, purchases and use.
Buy-shop replies resolve advertised slots to the exact inventory objects shown to that session, with
item, enchant, price, quantity and duplicate checks. Execution rechecks current object identity after
queue delay. Closing a shop accepts exact empty selections; malformed payloads remain rejected.
Shop snapshots clear on close, character changes and disconnect and follow outgoing window order.

The owner confirmed floating damage, saved positions after relog, weight after purchase/use/relog,
sales to bot buy shops and closing those shops without disconnects in the Classic client.
Six regression suites cover damage wire/native publication, saved order, weight and shop identity/close
boundaries. JDK 25/Ant builds and the complete Classic/Interlude protocol suites pass in both repositories.
Deploy GameServer.jar only. No client, login, database or configuration update is needed for these fixes.

### NPC exchanges and manufacture windows (2026-11-29)

Classic now serializes native MultiSellList windows and routes B0 selections to the native multisell
handler. Prepared entry IDs, 64-bit display quantities, pagination and enchant/augmentation snapshots
are retained; incoming quantities are checked before narrowing. Completion replies follow successful
native exchanges only. NPC permission, materials, funds, capacity, weight and quantity limits remain
authoritative. This covers Miss Queen's four weapon exchange lists and the blacksmith exchange lists.

Real player and fake-player recipe shops share the Classic sell-list codec. It widens adena and recipe
fees without reading a nonexistent native header field. Fake-player recipe previews use the same
Classic trailer as real-player previews. The wire fixture now represents the actual native header.
Tests include actual datapack lists, repeated native exchanges, seven refusal paths, unchanged Interlude
behavior, actual recipe-shop packets and request decoding. Both JDK25/Ant builds and complete protocol
suites pass. The owner reports these exchange and crafting corrections appear to work. Deploy GameServer.jar.

The separate client map correction uses Classic region coordinates and texture names remapped to the
client's existing string pool. It replaces system/MinimapRegion_Classic.dat after closing the client;
keep a backup and restart the client. Structural round-trip and all 133 entries are checked, and the owner reports the map correction appears to work. Client assets remain distributed outside this repository.

### Independent skill reuse and potion regeneration (2026-11-29)

Classic skill lists and MagicSkillUse now use -1 for the absent shared reuse group, matching the Classic
reference and the existing shortcut codec. Group 0 incorrectly grouped unrelated skills in the client.
Skill IDs, levels, casting times, native reuse delays and server-side cooldown checks are unchanged.
ExRegenMax uses the verified FE:01 layout, preserving native duration, interval and regeneration amount.
This covers both potion use and restoration of an active healing effect during login.

The new real-packet regression reproduces both sentinel defects and the missing codec on the old jar.
All 62 targeted wire, field, recipient-state and Interlude compatibility checks pass after repair.
Both JDK25/Ant builds and complete protocol suites pass. The local package changes only two protocol
classes and preserves all other installed jar entries. Deploy GameServer.jar only; no client, config,
database or saved-effect changes. The owner confirmed login, potion use and relog while a potion remains active without disconnects.
The unrelated-skill overlay retest is still pending explicit confirmation.

### Healing-potion short indicator (2026-11-29)

ShortBuffStatusUpdate now uses Classic FA framing with skill ID, 16-bit level, zero sublevel and
duration, including the all-zero reset. Native Interlude F4 frames remain unchanged. This complements
the ExRegenMax mapping: native potion startup sends regeneration information, and EffectList's
asynchronous icon publication sends the separate short-buff indicator during use and restored login.

P110PotionLifecycleTest reproduces the missing short-buff codec through actual HealOverTime.onStart
and EffectList.updateEffectIcons, rather than testing regeneration frames alone. It verifies both
recipient states, the native reset path, exact field boundaries and unchanged Interlude frames in 52
checks. The protocol harness compiles the real HealOverTime script for this test. Both JDK25/Ant builds
and complete protocol suites pass; the final local jar passes this test and all 62 earlier reuse/regen
checks. Deploy GameServer.jar only. No healing rules, saved effects, client files or scripts are changed.
The owner confirmed successful login, potion use and active-effect relog without disconnects on
2026-11-29. The separate map patch is distributed as LivingWorld-Classic-P110-map-fix-20261129.zip;
copy its system/MinimapRegion_Classic.dat into the full client download as well when refreshing it.
All other corrections in this follow-up require GameServer.jar only. No additional client files.


### Friend notifications, macros and board pagination (2026-11-29)

Classic now encodes L2Friend add/modify/remove notifications, online/offline status and
friend chat. The online-status frame omits the offline-only object ID, following the
Classic reference. Native Interlude frames are unchanged.

CD macro creation/edit requests convert the Classic integer icon into the native byte
after checking the complete command layout. CE deletion uses the native handler for
owner-scoped database deletion and shortcut cleanup, then sends the Classic explicit
delete reply. Deletion also clears stale client macros left by older unmapped creation
requests. Native macro limits and persistence remain authoritative.

Classic board pagination uses L2UI_CH3.Button.next1/prev1 and their pressed textures,
matching the installed client package. The original filtered page commands are retained
before bypass caching. Interlude HTML and already qualified asset references are unchanged.

Both JDK25/Ant builds and full protocol suites pass, including 98 native friends/macro
checks and first/middle/last raid pagination for all three filters. The local overlay
preserves unrelated server classes. Deploy GameServer.jar only; no client, datapack,
config or database migration. In-game confirmation is pending. The separate
accountcompanions ClanBots$MemberRow report remains pending its actual module source.


### Visible raid pager using Market controls (2026-11-29)

The owner confirmed macro save/delete persistence after relog, but raid pagination was
still invisible after the texture-path repair. Classic raid navigation now uses Market's
labelled Previous/Next buttons: 90 by 21 with sek.cbui94/sek.cbui92. Only raid pager
buttons are replaced; filter/page bypass commands and native Interlude HTML are retained.

P110RaidPaginationTest compares against MarketBoard's actual generated buttons and checks
the real board sender, action cache, split wire frames and native bypass dispatch across
all/alive/dead filters and first/middle/last pages (96 checks). Both JDK25/Ant builds,
full protocol suites and final local-JAR checks pass. The local one-class overlay is
installed with a backup. Owner confirmed visible Previous/Next buttons and successful raid page
switching on 2026-11-29. Deploy GameServer.jar only.
No client, script, configuration or database changes are required.


### Spiritshot popup selection states (2026-11-29)

The v0.5.6 report item=5790 state=3 selector=1 was rejected because the adapter allowed
only toggle states 0/1. Classic's AutoShotItemWnd UI source treats 1 and 3 as active.
D0:0D now accepts bounded states 0..3 and sends their active bit to the native handler.
Item, selector and packet-length validation remain in place.

The Classic request wrapper temporarily removes the previous selection in the same shot
category before invoking native activation and first recharge. Successful selection retains
one magic shot type, so switching regular/blessed spiritshots cannot invoke both handlers.
A native refusal restores the previous selection. Physical/summon categories and native
Interlude dispatch remain separate; no native gameplay class is modified.

Both JDK25/Ant builds and full protocol suites pass. Expanded tests cover 200 valid field
combinations, 21 native activation/recharge/disable cases, the reported 5790/3/1 request,
repeated regular/blessed/newbie switching, acknowledgements, store/missing-item refusal,
reselect refusal and inactive popup state. Item-handler probes record calls in memory;
live popup/consumption confirmation is pending. The final local JAR passes shot, raid,
friends/macro and potion tests, and is installed with a backup while preserving unrelated
entries. Deploy GameServer.jar only; no client, script, config or database changes.

### Cubics, dyes, effects, equipment and clan ranks (2026-11-30)

Classic self updates now publish cubic IDs, including the empty reset, and translate the
native level-up social action to Classic's animation ID. Dye selection/removal menus and
previews have Classic codecs and request routes, with 64-bit costs/counts and an accurate
visible row count. Title updates and cursed-weapon red-sky notifications also have codecs.

Unequip requests recognize the Classic multi-weapon mask. Unsupported slots return a
refusal without disconnecting; supported slots retain native ownership and unequip rules.
After a complete clan roster refresh, the recipient's self info restores Classic's cached
leader permissions, allowing subsequent rank changes and invitations. Server authorization
is unchanged. The empty Classic stop-move request is also routed.

Both JDK 25/Ant builds and complete protocol suites pass, including unchanged Interlude
fixtures. The new 172-check regression covers cubic add/remove snapshots, effect/title/sky
frames, dye menu counts/previews/routes, every supported unequip mask through the native
handler, unsupported-slot refusal and repeated native rank changes with self permissions.
The equipment inventory seam records native handoff; live equipment persistence and visual
effects still need owner testing. The final local overlay also passes potion, social/macro,
shot and raid-pager tests and preserves every unrelated installed JAR entry.

Installed locally with a backup. Live confirmation is pending for these new repairs.
Deploy GameServer.jar only. No client, configuration, script or database files change.
Unadapted command-channel/item-link/GM requests and JSON file-lock warnings are separate;
the missing accountcompanions MemberRow module remains unresolved.

### Alt+G GM inspections and developer-panel captions (2026-11-30)

Classic 7E now reaches native RequestGMCommand, with bounded target/command validation and
normalization of the optional unused client field. Complete Classic codecs cover character,
clan, skills, active quests, inventory, warehouse and GM dye information. Native GM and
allowAltG authorization remain intact. Empty quest lists and populated inspection rows
use the Classic layout. Existing Interlude dispatch and payloads remain unchanged.

Both JDK25/Ant builds/full protocol suites and the final local-JAR regression pass,
including 152 focused checks and the preceding 172-check cubic/dye/equipment/clan suite.
A separate client patch corrects only the three UIToolWnd tab caption Y offsets from -8
to 0 (twelve bytes). The full menu audit distinguishes native commands, client tools and
unsupported NC developer functions: docs/CLASSIC_ALT_G.md. Live rendering confirmation
is pending. Server deployment: GameServer.jar. Client deployment: system/interface.xdat,
prepared with tools/patch_classic_altg_tabs.py. No server data/config/database changes.

### Manual equipped-item drag packet width (2026-11-30)

Manual dragging from equipment to the bag sends Classic opcode 16 with a 64-bit slot
mask. The adapter required a 32-bit mask, so it rejected the valid client request before
native unequip handling. The earlier all-slot test covered the 32-bit donor shape and
missed this UI path. Both exact widths are now accepted. Unsupported high slot bits
are refused without disconnecting and cannot truncate into a native equipment slot.
Native unequip authorization and the separate right-click UseItem path are retained.

P110UnequipDragTest executes both wire forms across every supported mask and the
multi-weapon alias using real native Item/PlayerInventory instances. It verifies actual
paperdoll removal, retained inventory ownership, item-location changes, flushed updates,
native paralyzed refusal, high-bit alias refusal, malformed widths and right-click
unequip (308 checks). Both JDK25/Ant builds and full Classic/Interlude protocol suites
pass. The final overlay JAR also passes these checks and prior cubic/dye/clan, Alt+G,
shot and potion regressions. All unrelated installed JAR entries are preserved.

Installed locally with a backup. Owner live drag/relog confirmation remains pending.
Deploy GameServer.jar only; no client, datapack, configuration or database changes.

### Friend invitation handshake (2026-11-30)

Incoming FriendAddRequest previously had no Classic codec, and outgoing friend invite,
answer, list, delete and message requests lacked routes. The prompt now uses Classic
83,C(type 0),S framing. Exact Classic typed answers are converted to native 0/1 replies;
the legacy untyped width is retained. Unsupported invitation types and malformed fields
are rejected. Personal Connections can request its own friend list through D0:84.

Project-owned request wrappers retain native friendship authorization, request state,
phantom policy and SQL persistence. They publish complete Classic friend-list refreshes
only after native acceptance, immediate clientless friendship or removal actually changes
the corresponding lists. Native refusal and database failure do not publish success.

P110FriendInviteTest runs two actual native Player instances with recording Classic
sessions. It checks prompt bytes, invite delivery, busy refusal, decline, accept, native
reciprocal INSERT bindings, repeated/missing/self invites, unsolicited answers, friend
messaging, list requests, reciprocal removal, SQL refusal and malformed fields (64 checks).
The Interlude prompt remains unchanged. Both JDK25/Ant builds and full protocol suites
pass; the final local JAR also passes these checks plus earlier social/macro, equipment
drag, Alt+G, potion and shot regressions. Unrelated installed JAR entries are preserved.

Installed locally with a backup. Live invitation/acceptance/list/relog confirmation is
pending. Deploy GameServer.jar only; no client, datapack, configuration or database
schema files change.

### Friend reply-kind follow-up (2026-11-30)

The first retest reached the invitation prompt but accepting still rejected the session.
The shipped client's opcode 78 sender uses ccd and its automatic decline uses leading
byte 1; the adapter had allowed only 0. Both bounded reply kinds 0/1 now normalize to
the native answer, with native pending-request and persistence checks retained.
Expanded two-session tests exercise acceptance and decline with both kinds (75 checks).
Both JDK25/Ant builds and full protocol suites pass; the final local JAR passes the
expanded lifecycle test. Only the answer decoder changes in the installed overlay.
Installed locally with a backup; live acceptance/relog retest pending. GameServer.jar
only; no client/data/config/schema changes.

### Olympiad participation and observation (2026-11-30)

Classic Olympiad mode, competitor HP/CP, active buffs, match end and hero-list codecs
are implemented. Native observer exit/HTML-list requests are routed; Classic arena
refresh uses an exact-width normalizer and a read-only native match snapshot. Classic
participant resource rows use actual arena sides and receive a self-row companion.
Eligibility feedback retains native Noblesse/inventory-capacity/subclass rules despite changed
Classic message templates. Native competition and reward rules are retained.

P110OlympiadTest has 154 wire/native lifecycle checks, including both participant
HUDs, registration/cancellation, observer switching through the actual request,
status/buff publication, native cleanup order and unchanged Interlude encodings.
Live client rendering, full-fight scoring and monthly hero election remain pending.
The newer Classic result panel is not synthesized; native system-message results
remain available. Full coverage and limits: docs/CLASSIC_OLYMPIAD.md.
Deploy GameServer.jar only; no client/data/config/schema changes.

Both JDK25/Ant builds/full protocol suites and final overlay regressions pass.
Installed locally with a backup; owner live Olympiad confirmation is pending.

### Enchant scroll window and Classic confirmation (2026-12-01)

Native enchant scroll use now opens Classic ChooseInventoryItem7C. Target selection
D0:49 receives FE:82; support-slot reset D0:E4 receives FE:153 even without a support
item; scroll replacement D0:E3 receives FE:152. Cancellation D0:4B clears selection
without consumption. Confirmation5F accepts the actual two-integer request and legacy
one-integer request. Native enchant authorization, validity, chance, consumption,
mutation, crystal grants and persistence remain in RequestEnchantItem. Unsupported
support bonuses are refused without consuming inventory.

Continue retains the selected owned scroll, including replacement after exhaustion.
Replacement runs native UseItem guards and preserves the previous slot when refused.
Per-player synchronization protects selection and confirmation. Temporary native
re-arming is cleared even on throttled/early-return confirmation.

Classic EnchantResult87 uses the shipped ddQdddd layout, distinct from Interlude's
single enchant-level field. Narrow native publication hooks supply the exact outcome,
level and crystal grant to immutable Classic results, retaining the original Interlude
packet. No enchant probabilities or inventory/SQL transaction statements change.
Packaging verifies this source boundary and preserves all unrelated installed entries.

Both JDK25/Ant builds/full protocol suites pass. The new174-check native/wire test
covers UI controls, Continue, exhaustion, refused replacement, throttling, native
item-use restrictions, every result branch (including successful level zero), SQL
calls, exact widths and unchanged Interlude result frames. The exact installed overlay
passes these and prior regressions. Backed up and installed locally; graphical client
behavior and real database relog remain pending. Deploy GameServer.jar only.

### Accepted friends in the Classic manager (2026-12-01)

The manager reads roster75, while existing58 updates mail/chat recipients. A separate
immutable manager snapshot accompanies native FriendList/L2Friend publications for
login, acceptance, reopen, presence and removal, retaining58/76 and native policy/SQL.
Rows contain only established recipient friend ids, actual World presence, level/class
and an empty memo. One bound metadata query covers each unloaded roster, including
cold names; all-online rosters require no SQL. Ignore returned strangers. Metadata
failure retains cached known names with zero stats and cannot invent online status.

New99-check native-acceptance tests cover aligned multiple rows, reopen/native login
publication, online/offline and clientless presence, batch/cold metadata, connection
and query failures, owner scoping, removal and immutable snapshots. Both full builds
and suites pass, as do the exact installed JAR tests and prior invitation75/social98
regressions. Backed up and installed locally; full graphical relog and actual phantom
promotion remain live checks. Existing friends should populate after restart/login;
reinviting is not required. Deploy GameServer.jar only; no client/data/config/schema
changes for either repair.

### Personal Connections window-open requests (2026-12-01)

The matched client opens Personal Connections by sending friend-info6A, block-listA9
and mentor-listD0:B6 together. The friend alias now reuses the established native list
and manager75 publication. Block type2 returns D5 name/memo rows; add/remove retain
native self/friend/GM rules and SQL, and all-block toggles retain native refusal state.
The immutable block roster only exposes the recipient's established ignore entries.
Native set storage is concurrent, and each Classic block action plus reply uses one
player lock, preventing dropped snapshots during concurrent changes.

This Interlude backend has no mentoring system. The request receives an empty
non-mentor FE:11B roster without advertising participants or eligibility. Exact request
widths/types remain checked. No mentoring gameplay or persistence is added.

Regression exercises the actual three-request open sequence, empty/populated friend
and ignore lists, native SQL ownership/refusals/toggles, offline/multiple rows, immutable
snapshots and concurrent native-set mutation. The owner confirmed the preceding
enchanting and friend-manager repairs appear to work without disconnecting. Deploy
GameServer.jar only; no client/data/config/schema changes.

Both JDK25/Ant builds and full protocol suites pass, including 384 new native/wire
checks and simultaneous native ignore-set mutation. The exact local JAR passes these
and prior enchant/friend/social/Olympiad regressions. Backed up and installed locally;
owner window-open warning confirmation remains pending. All unrelated JAR entries
are preserved. No non-JAR patch-manifest entries change.

### Idle PC Cafe points and quest alarms (2026-12-01)

Native periodic PC Cafe points updates now map to Classic FE:32 with balance, delta,
period, remaining time and scaled time preserved. Gain/spend colors use Classic's
values; the reset remains hidden. Native award scheduling, eligibility, points cap,
configuration and persistence are unchanged. The feature remains enabled according
to the server's own settings.

D0:7A is an optional quest NPC-counter request. The exact four-byte quest id is
handled, but this Interlude backend has no modern NPC-log provider. Only the
requester's active native quest can receive an empty FE:C6 counter list. Unknown,
foreign, unstarted and completed quests disclose nothing; native journal progress
and rewards are unaffected. Modern NPC kill counters are not synthesized.

The 210-check fixture executes a real scheduled native award with cap enforcement,
offline/disabled refusals, exact Classic/Interlude frames and bounded quest requests.
Live idle timing and UI rendering remain owner checks. Deploy GameServer.jar only;
no client, datapack, configuration or database schema changes.

### NPC skill learning (2026-12-01)

Native NPC skill lists use Classic FE:FA, keeping the trainer window and learning
type. The automatic skill-tab packet90 is a different consumer. Details use91 with
64-bit SP and item counts; completion uses94. Native class/fishing/pledge types map
to Classic0/10/2 and exact skill-info/acquire inputs normalize before native handlers.

Classic acquisition rechecks the teacher and current native offer under the same
player lock as purchase. Fishing uses its native Fisherman offer/refresh path; pledge
leader/current-offer validation remains native. Repeated or stale requests cannot
charge for an already acquired or unavailable level. Native learning-core methods,
SP/adena/book costs, learned-skill persistence and module transaction rules are unchanged.

The 624-check fixture covers nine starter classes across all five server races, real
native trainer list/details/acquire/persistence/refresh, Fisherman purchase/refresh,
trainer/range/current-offer/resource refusals, repeated/concurrent requests, empty
lists and exact Classic/Interlude frames. The tests use stable native APIs against
the installed runtime baseline; optional custom module bypasses and real-database
relog are not simulated. Live client rendering and learning confirmation remain the
owner's final checks. Deploy GameServer.jar only; no client/data/config/schema changes.

Both JDK25/Ant builds and full Classic/Interlude protocol suites pass for these repairs.
The exact local overlay passes the new 210 Cafe/quest and 624 learning checks plus
prior connections, enchant, friend-manager, Olympiad, potion, shot and Interlude
regressions. Backed up and installed locally; owner live idle and NPC learning tests
remain pending. Only GameServer.jar must be deployed. All unrelated installed JAR
entries are preserved; no non-JAR patch-manifest entries change.

## Classic map labels and Scheme Buffer layout (2026-12-02)

The follow-up map audit compares130 installed hunting records with original
Classic and Interlude data, keeping the previous133-entry Classic minimap geometry
and texture references. Blazing Swamp no longer carries the Tower of Insolence
floor name; the Dark Elven altar uses Altar of Rites. Existing Windawood Manor and
Timak Outpost labels are enabled. Red Rock Ridge, Talking Island Village and
Coliseum search positions use verified Interlude locations. Only seven hunting
records change; all other fields and records are retained.

The separate client archive is
`LivingWorld-Classic-P110-map-fix-20261202.zip`. Close the client, back up and replace
`system/HuntingZone_Classic-eu.dat` and `system/MinimapRegion_Classic.dat`, then
restart. The minimap file is the unchanged previous geometry repair and is included
so the two map data files are installed together. Apply these files to the full
client download before distributing it; the large full-client archive is not
rebuilt by this repair. Client assets remain outside these repositories.

References used for geography and chronology are the
[Interlude map collection](https://lineage.pmfun.com/list/map) and original
[Classic Age of Splendor notes](https://ftp.inn.eu/forum/l2/Amarantha/cl15/L2CEUpn.pdf).
Record layouts follow the upstream
[HuntingZone schema](https://github.com/MobiusDevelopment/L2ClientDat/blob/master/dist/data/structure/dats/huntingzone.xml)
and [MinimapRegion schema](https://github.com/MobiusDevelopment/L2ClientDat/blob/master/dist/data/structure/dats/minimapregion.xml).
Map region IDs join hunting-region fields; they must not be joined to ZoneName IDs.
Text anchors also need not equal search/NPC coordinates, so the audit does not
blindly move long labels such as Einhovant's School to their NPC position.

NPC50008 (Thiago, Scheme Buffer) now separates its heading and category controls,
manual heading and buff controls, and scheme-form prose and controls with explicit
line breaks. The main category table fits its280px budget with zero cell padding.
All original buff actions, target toggles, scheme controls and pagination remain.
Deploy these three templates to the corresponding server data paths:

- `game/data/html/mods/SchemeBuffer/50008.htm`
- `game/data/html/mods/SchemeBuffer/50008-1.htm`
- `game/data/html/mods/SchemeBuffer/50008-3.htm`

Restart the server to refresh its HTML cache. No JAR, configuration, schema or client
UI texture changes are needed for the buffer repair. These templates are listed in
the incremental server patch manifest. The unchanged editor template already had
explicit breaks.

Validation: exact hunting-data parse/encrypted round-trip and preservation checks
pass. Both repository versions of the native SchemeBuffer page test pass8430
structural/action checks across categories, targets, page boundaries and scheme
states. These are native HTML publication and layout-constraint tests, not the
Classic renderer. Owner in-game map/search and buffer rendering/click checks remain
pending, including long labels around Talking Island.

## Classic weapon augmentation (2026-12-02)

Classic augmentation now adapts the native make/remove windows, weapon/life-stone/
gem previews, result and removal-fee replies. The six corresponding Classic
requests delegate to native handlers. Fee counts are decoded at their actual
64-bit Classic width and bounded before native32-bit conversion. Exact input
lengths are checked. Stale fee/removal previews return a failed selection instead
of disconnecting or showing another owner's item details.

Inventory, equipped-item updates and warehouse rows now include the two native
augmentation option IDs under Classic's item option mask. Existing ItemInfo and
WarehouseItem snapshots retain these details even if the live item later changes.
Ordinary items keep their original bytes; merchant products and fake-store rows
that have no native augmentation remain plain. Actor option fields were already
present and need no change.

The shipped Classic client's option table contains all16380 native IDs. Its14600
stat descriptions match native labels and values within display rounding. Skill
option descriptions were sampled, not exhaustively compared. No option-ID remap
or client data replacement is needed for this repair.

Both JDK25/Ant builds and full Classic/Interlude protocol suites pass. Focused native
augmentation tests cover169 checks, including successful material consumption,
removal/payment, stale previews, ownership/eligibility refusals and malformed input.
The189-check item suite covers captured and restored augmentation IDs, equipment,
inventory, warehouse and merchant serialization, ordinary-item bytes and Interlude
isolation. These checks do not replace actual client window/tooltip or database
relog testing, which remains pending.

Deploy GameServer.jar only after stopping the server. No datapack, configuration,
database schema, patch-manifest entries or client files change for augmentation.
For an installed server with additional local changes, preserve them when building
or applying the compatibility update; do not overwrite it with an older full JAR.

### Death penalty debuff and Shyness emote (2026-12-05)

P110-INT-050: Classic has no death penalty field in EtcStatusUpdate, and Interlude's death penalty is the passive skill
5076 with no effect. The self buff list (AbnormalStatusUpdate) now ends with a 5076 row at the owner's penalty level,
abnormal type DEATH_PENALTY (271) and no timer, and a penalty change resends the list. The client's art and name for
5076 still need an in-game look. P110-INT-051: player emotes are sent as `SocialAction.emote`, so Shyness (social 15)
stays 15 and only the real level up (also 15 natively) becomes Classic's 2122. Deploy GameServer.jar only.

### Inventory crystallization (2026-12-16)

P110-INT-056: the Classic inventory crystallize button did nothing, because the Classic client asks for a preview first
and none of its three requests had a handler (log: `P110 input not adapted` for 1008e, 2f and 1008f). D0:8E
RequestCrystallizeEstimate (d objectId, Q count) now runs the same refusals as the native handler without changing
anything and answers FE:E1 ExGetCrystalizingEstimation with one row: the grade crystal, the item's crystal count
(enchant bonus included) and 100 percent. 0x2F RequestCrystallizeItem (d objectId, Q count) goes to the unchanged native
RequestCrystallizeItem with the count narrowed to 32 bits (capped at the int maximum, below 1 becomes 0 so the native
illegal-count rule still applies). D0:8F RequestCrystallizeItemCancel is accepted with an empty body. The preview keeps
no state and never sets the player's crystallize flag, since the native handler refuses a player already marked as
crystallizing. FE:E2 ExGetCrystalizingFail is not sent; the Mobius Classic 2.5 server does not send it either. The
Interlude 0x72 path is unchanged. Deploy GameServer.jar only.
