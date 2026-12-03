# Classic Party Matching compatibility

Classic P110 uses three-word room joins (opcode 81), while the native Interlude
handler expects four words. The existing translation appends the obsolete native
word and keeps the native room lookup and level requirements. Native Interlude
handling remains unchanged.

This update changes the Classic adapter as follows:

- Waiting-list request D0:31 accepts nonpositive class counts as no class filter,
  matching the Classic donor parser. Positive counts remain bounded below 128;
  truncated arrays, unterminated queries and trailing data are refused.
- D0:5A reads its three filter words and replies with an empty command-channel
  room list (FE:9D plus two zero counts). Native CT0 has no command-channel
  matching-room service. This does not advertise joinable rooms or create one.
- D0:D3, D0:D8 and D0:DE are recognized unsupported clan-recruitment queries.
  They remain ignored and are logged at FINE level rather than WARNING.
- Invalid Party Matching actions in an authenticated, cipher-ready IN_GAME
  session receive ActionFailed. They do not execute a partially decoded native
  request and do not disconnect the player. This scope covers room list/create/
  join, room management/invitations, waiting lists and command-channel room lists.
- Authentication, cipher readiness, state checks and unrelated malformed-packet
  rejection remain in force. Rejection diagnostics now identify the main or
  extended opcode and complete packet byte count without logging packet contents.

The reported preceding unsupported warnings did not themselves reject a session.
The original generic rejection omitted the failing opcode and bytes, so the exact
reported join payload is still unknown. A regression reproduces that generic
rejection with the donor-supported negative class-count value. Do not equate that
reproduction with proof of the tester's exact packet.

Validation is in tests/protocol/P110PartyMatchingTest.java and the full
Classic/Interlude suite, run with tests/run_protocol.ps1 using JDK 25 and Ant.
Fixtures cover the reported warning sequence, negative filters, populated waiting
lists, invalid requests, continued session use, actual native room membership,
native level denial and authentication/state boundaries.

Delivery: rebuild GameServer.jar with JDK 25 and Ant, install it and restart the
game server. No database, datapack, configuration or client changes are needed.
No non-JAR patch-manifest entries change. A live Classic Party Matching retest
remains required. Full command-channel matching and clan recruitment are not
implemented by this patch.

Verification: JDK 25/Ant builds and the full Classic/Interlude protocol suite passed
in both repositories, including 124 matching checks and 89 resurrection checks.
