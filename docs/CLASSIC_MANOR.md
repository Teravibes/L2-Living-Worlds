# Classic client: castle manor

Deploy `GameServer.jar` only (no client files, no scripts, no data changes).

## What works
- Every manor window opens for a Classic player instead of disconnecting: seed info, crop info, default (reference) info, seed setting, crop setting, crop procure detail, sell crop list, seed buy list and the procure sell list. Senders: `ManorManager` (manor managers) and `CastleChamberlain` (chamberlain manor menu). Window buttons reach the server through the normal bypass request.
- The four manor actions work: buy seed (main C5), sell crops (D0:02), set seed (D0:03), set crop (D0:04). They are converted to the native request bodies and run the native handlers.
- The manor list (D0:01, `ExSendManorList`) was already mapped.

## Converted vs. native
- Windows: native Interlude data, Classic layout (64-bit counts and prices). Native manor rules (ownership, chamberlain privileges, approval and modifiable periods, price limits, fees, rewards) are unchanged; only the wire layout is converted.
- Requests: 64-bit counts and prices narrow to the native 32-bit values; a value that does not fit, a wrong row count or length, or a count over `MAX_ITEM_IN_PACKET` is rejected and the session is closed.
- Defaults: the unknown int in the seed buy list is sent as 0 (Interlude has no such field). A crop info window for an unapproved next period sends a zero row count (as Interlude does) instead of leaving the count out.

## Still needs a live Classic check
- Open each window from a manor manager and the chamberlain; confirm the lists are filled and the buttons respond.
- Buy a seed, sell a crop (own castle and another castle), set seeds and crops as the castle owner, and confirm the native results (items, adena, treasury, manor lists).
