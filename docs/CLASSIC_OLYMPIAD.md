# Classic Olympiad compatibility

The server retains Interlude Olympiad eligibility, registration, matching, combat,
points, rewards, hero selection and persistence. The Classic adapter translates the
requests and displays around those rules. This repair deploys GameServer.jar only;
no client files, configuration, datapack or database schema files change.

## Compatibility coverage

| Path | Classic adaptation and verification |
|---|---|
| Registration and cancellation | Native registration/unregistration, classed and non-classed queues, duplicate and non-Noblesse refusals exercised with real Player instances. |
| Eligibility feedback | Eight native zero-parameter reasons use safe text messages because Classic changed their templates or rules. Cursed-weapon refusal includes the additional character parameter. Native Noblesse and inventory capacity rules remain explicit. |
| Participant entry | ExOlympiadMode maps to FE:7D. Native arena entry and competition start exercised. |
| Competitor display | ExOlympiadUserInfo maps to FE:7B with actual arena side, identity, HP and CP. A Classic-only send companion supplies the participant's own row alongside the native opponent publication. Both participant displays tested. Immutable send snapshots retain sides through queued cleanup. |
| Spectating | Native enter, status updates, actual arena-switch bypass and D0:29 exit exercised. ExOlympiadSpelledInfo maps to FE:7C with active-effect filtering and Classic duration widths. |
| Arena discovery | D0:2E retains native HTML. D0:85 publishes FE:D5 from a read-only native match snapshot, with empty/active/classed/non-classed rows and stale-arena exclusion. Actual shipped refresh metadata and legacy empty bodies are accepted at exact widths. |
| Match completion | ExOlympiadMatchEnd maps to FE:2D. Native status restoration, effect cleanup and return are exercised in production order, followed by spectator end notification and observer exit. |
| Heroes | ExHeroList maps to FE:7A, including empty lists and Classic's additional per-row field. |
| Interlude | Existing encodings and protocol profile behavior remain unchanged; native mode/info/buff/end/hero/message frames are checked separately. |

## Evidence and limits

P110OlympiadTest uses native Player, inventory/effect state, recording Classic clients,
registration handlers and arena methods (154 checks). It checks wire layouts, both participant
resource rows, observer status/buffs, classed/non-classed lists, arena switching,
cleanup and malformed request widths. The native GameTask start publications and
cleanup order are reproduced without running its multi-minute timed fight. It does
not simulate a full live fight, scoring SQL, monthly hero election or client rendering.
Repeated stage and registration refusal messages are tested in the same JVM to cover
native shared parameter-count expansion. Delayed serialization after side reset is
also checked for both participant rows.

The existing OlympiadRewardRulesTest and PhantomOlympiadRulesTest cover reward
failure/retry and roster/sign-up rules separately.

The shipped client's Engine.dll sends arena refresh as chd, including an unused
four-byte field; the reference handler silently ignores it. The adapter accepts that
actual request as well as the older empty body, rejecting other lengths.

Native result and point feedback remain system messages. The newer Classic match
summary/statistics panel has no equivalent Interlude producer and is not fabricated.
No Classic-specific competition policies or eligibility relaxations are introduced.

Final live checks: register/cancel both available queue types; enter and finish a match;
verify both names, sides, HP/CP and result messages; observe, switch arena and leave;
check hero-list rendering. These require the owner's in-game test after restart.

Both JDK25/Ant builds and full Classic/Interlude protocol suites pass. The exact
local overlay passes the 154-check Olympiad test and prior friend, equipment, GM,
potion, shot and social regressions. Reward-rule and phantom sign-up tests also pass.
The verified server JAR is installed locally with a backup; live checks remain pending.
