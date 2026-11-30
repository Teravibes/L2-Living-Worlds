# Classic Alt+G compatibility

The Classic GM menu combines server inspections, ordinary GM commands and client developer
tools. Opening a client tool does not imply that its development-server command exists in
Interlude. This audit traces the supplied P110 GMWnd and UIToolWnd scripts and the server
handlers. Client-only tools are source-inspected; they have not all been exercised in game.

## Main menu

| Control | Path and result |
|---|---|
| Name field and lock/unlock | Client target-name editing and locking. No server packet. |
| Go | `teleportto <name>` reaches the native authorized teleport command. |
| Target | `/target <name>` uses ordinary client targeting. |
| Class selector and Change | `setclass <id>` reaches native class-change authorization. |
| Move | `instant_move` uses the native GM teleport mode. |
| Escape | Confirmation followed by `sendhome <name>`, handled natively. |
| Character Summon | Confirmation followed by `recall <name>`, handled natively. |
| NPC Search | Client NPC catalog works independently of inspection packets. It adds 1000000 to NPC IDs for `summon`; native AdminSummon recognizes this convention and dispatches authorized temporary spawning. IDs must exist in the Interlude datapack. |
| Skill Search | Client skill catalog; applying emits native `setskill`. Only skills present in the Interlude datapack can be applied. |
| Item Search | Client item catalog; `summon` with an ordinary item ID dispatches authorized native item creation. IDs must exist in the Interlude datapack. |
| Warehouse | Classic 7E command 6 now uses native GM authorization and a Classic warehouse response, including widened currency/item fields. |
| Clan | Classic 7E command 2 now returns the native target's clan and members using the Classic layout. A target without a clan has no clan window. |
| Inventory | Classic 7E command 5 now returns the target inventory and dye companion panel. |
| Skills | Classic 7E command 3 now returns skill IDs, levels and disabled flags in the Classic layout. The inspection does not enable Classic skill-enchant actions. |
| Details / character inspection | Classic 7E command 1 now returns character stats, equipment and dye information in the Classic layout. Unsupported later-chronicle equipment/attributes are zero-filled. |
| Quest | Classic 7E command 4 now returns active native quests and their conditions. Empty and populated lists have the same valid framing. |
| Petition Invitation | Emits `add_peti_chat`; that NC developer command has no native handler. It remains unsupported. |
| Quest Related | Opens the client quest catalog. Its `setquest` development action has no matching native handler. |
| Forced Petition | Emits existing `force_peti`; native petition rules and GM authorization apply to the selected target. |
| Status / debug | Emits the existing native `debug <name>` command. |
| Server Transfer | Calls the client GM transfer API. This server has no NC cross-server GM transfer service. Unsupported. |
| Change Class | Opens the client class catalog; application uses native `setclass`. |
| UI | Opens the client UIToolWnd described below. |
| BldCmd | Opens the client builder command window. Existing commands pass through the native command registry and access checks. NC-specific commands still require a server implementation. |
| Search Quest | Opens the client UIQuestToolWnd developer tool. This is separate from the active-quest inspection. |

## UI developer panel

| Control | Compatibility |
|---|---|
| Basic, HTML, showWindow tabs | All three caption Y offsets corrected from -8 to 0 in the separate client layout patch. No other layout bytes change. |
| init | A sequence of NC/Korean developer commands and local debug toggles. The server-specific setup commands are not an Interlude initialization routine. |
| Hide Off/On | Existing native `hide off/on`, with GM authorization. |
| Debug | Client `uidebug` console tool. |
| reloadUI | Client `reloadui` console tool. |
| EvMsgON/OFF | Client event-message tracing. |
| UIEdit | Client UI editor console tool. Availability depends on the shipped client engine. |
| WindowName | Client window-name overlay. |
| BestSkill | Calls `setskill 7029 3`. Native handler exists; the requested skill/level must exist in the Interlude datapack. |
| Die | NC Korean server command, unsupported by the native registry. |
| WeightOff | NC Korean server command, unsupported by the native registry. |
| GFX, DelGFX | Client graphics debug console tools. |
| shWinBox | Client window-bounds overlay. |
| AllSkill | NC Korean server command, unsupported by the native registry. |
| TestEvent | Client event/effect test routine. It is not a server skill-learning action. |
| PowerTool | Opens client UIPowerToolWnd. |
| UITrace | Opens client UIDebugWnd. |
| GFXTester | Invokes the client's Scaleform debug tool. |
| ItemTool | Opens client UIItemToolWnd. |
| QuestTool | Opens client UIQuestToolWnd. |
| ShowUI | Opens client UIOpenToolWnd. |
| HtmlTool | Opens client UIHtmlToolWnd. |
| ServerHtml | Opens client UIServerHtmlToolWnd. Server HTML loading uses the existing authorized `loadhtml` handler. |
| GfxDebug | Sends a local UI test event. |
| EasyLogin Off/On | Changes a client login helper. It does not grant server authentication or bypass login checks. |
| GammaOff | Changes the client gamma setting. |
| JobTree | Opens client JobTreeWnd. |
| MapSearch | Opens client UISearchMapWnd. |
| HTML tab Load | Uses the existing authorized server `loadhtml` command. |
| HTML tab local help | Opens the named file under the client's L2text directory. |
| showWindow tab / list | Opens the named client window and gives it focus. |

Unsupported developer commands retain the native unknown-command response. This repair
does not grant GM rights or implement NC petition invitation, cross-server transfer,
quest editing, or Korean development-server commands.

## Validation and installation

Both JDK 25/Ant builds and complete Classic/Interlude protocol suites pass. The focused
test executes all six native GM inspections, verifies ordinary-player and restricted-GM
refusal, checks empty and populated data, optional request metadata and malformed frames.
Live window rendering still needs confirmation in the Classic client.

Server: deploy GameServer.jar. The local overlay replaces two existing adapter classes
and adds P110GmPackets; all unrelated installed JAR entries are preserved.

Client: use `tools/patch_classic_altg_tabs.py SOURCE OUTPUT` to prepare a separate
interface.xdat. It refuses unknown or ambiguous tab layouts, requires a separate output,
and changes exactly twelve bytes. Close the client, keep a backup, and install the result
as `system/interface.xdat`. No Interface.u rebuild is required. Restart the client.

The server and client fixes are separate: the JAR repairs GM inspections, and the XDAT
file repairs only the developer-panel captions. No server config, script or database
files change. Existing patch-manifest entries remain unchanged.
