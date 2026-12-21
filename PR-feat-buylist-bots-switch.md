Buy lists: optional bots attribute to keep a list away from bots

**What it does**
A buy list's `list` element takes an optional boolean attribute `bots` (xsd: optional, default true). `BuyListData` reads it for stock, custom and module lists into `BuyListHolder.isBotsAllowed()`. A list with `bots="false"` is left out of the buy lists bots read; player buying (Merchant, RequestBuyItem, RequestSellItem) is untouched.

**Why it matters for this server**
Content Forge can now offer a "bots may buy here" box on a shop it designs: ticked writes `bots="true"`, unticked writes `bots="false"`. A creator can make a shop only players use (event shops, special sellers) without bots draining or relying on it.

**What changes for bots (cold and hot)**
Nothing unless a list says `bots="false"`. Every list without the attribute (all stock, custom and old module lists) behaves exactly as before. For a list with `bots="false"`:
- `GearCatalog.shopLists()` and `GearCatalog.vendorPrice()` skip it (both cold and hot bots go through GearCatalog), so bots do not shop at its merchants or take its prices.
- `FakePlayerGearFilter` (the bot gear allow-list of obtainable items) does not count it as a source.
Multisell lists and the Fermata atlas are not buy lists and are unchanged.

**Files**
`buylist.xsd`, `BuyListData`, `BuyListHolder`, new pure `BuyListBots` (attribute reading: absent/true/1 allow, false/0 deny), `GearCatalog.botLists`, `FakePlayerGearFilter`.

**Tests run**
- New `tests/java/BuyListBotsTest` (in run_all.sh and java-parsing-tests.yml): attribute reading; the xsd accepts a list with no attribute, bots="true" and bots="false" and rejects a non-boolean.
- New `tests/core/BuyListBotsGearTest`: a holder with bots=false is dropped by the filter shopLists and vendorPrice use, one without the attribute is kept (run by hand against the sources, no world or database).
- Whole core compile on Java 25 (ant), `tests/compile_livingpop.sh`, `tests/run_all.sh` (all pass except the python brain suite, which needs `openai`), and the test step of java-parsing-tests.yml (141 checks, 0 failures).

**Not run**
No game server, database, scenarios or measuring run.
