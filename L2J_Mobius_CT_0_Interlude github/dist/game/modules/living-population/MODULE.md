# Living Population (Phases 1-5)

A persistent population of bots that live and progress over time. This is the module wrapper (on by default); the
simulation itself lives in the core package `org.l2jmobius.gameserver.livingpop` and only runs when this
module is enabled.

## What it does

- Seeds a starting population of `PopulationSize` bots, each born at level 1 at its race and class's newbie
  starting location, like a real new player. New bots follow the race shares (`RaceShareHuman` to `RaceShareDwarf`,
  relative numbers, default 22/22/22/22/12, close to the old even split over the nine starting classes): each takes
  the starting class furthest below its race's share, a race's share split between its fighter and mystic (the Dwarf
  has only a fighter). Bots already born keep their race, so a change moves the mix as new bots arrive. They get a random name no character uses. Bots from older versions
  named Human000 and so on are renamed on the next start, their characters too. A growing population is born in
  waves (`BirthBatch` bots every `BirthIntervalMinutes`; with `BirthSpreadHours` set, bigger waves for a large
  population so all arrive within that time), so levels spread out over time.
  With `ArrivalMode = Natural` (default `Fixed`) new bots arrive like players finding a real server instead: a launch wave
  when the world opens, a hype fade over the days, a steady baseline, more in prime time and at weekends, fewer at night,
  friends who arrive together and now and then a surge, each part with its own switch (FPC-697, `LivingArrivals`).
- Advances the population cheaply over time (the "cold" state): bots gain experience and level up as if
  hunting, with no actor spawned in the world.
- Keeps the world peered to the online players (Phase 2 director): bots below the players' median level catch
  up (capped), bots above slow down, in-band and no-players are neutral.
- Hot/cold handoff (Phase 3): when a real player walks up to a cold bot it is materialized as a real,
  persistent character that hunts like a field phantom; when the player leaves it is cooled back and its
  progress is saved. The character (name, class, skills, appearance) is remembered between handoffs and across
  restarts, bound to the cold row by a `char_id` column. The cold row stays the source of truth for level and
  experience.
- Goals and needs economy (Phase 4): while cold, a bot pursues player-like goals abstractly on its row. It earns
  adena as if selling loot, receives the one-time newbie soulshot reward at a milestone level, spends soulshots
  as if firing them, restocks them when low and affordable, and upgrades a gear tier when it can afford the next
  one unlocked by its level. Adena, soulshots and potions are shared with the hot character across the handoff.
- Row-driven hot loadout: a materialized bot renders only what it owns, not a fabricated best-in-grade kit. Gear is
  gated to its bought tier (tier 0 = the real newbie starter items), and it carries exactly the soulshots and potions
  on its row. It fires no shots until it has earned or bought them. (Ephemeral field phantoms are unchanged.)
- Persists everything in its own table `living_population_bots`, so the population survives restarts.
- Writes a monitoring snapshot (`SnapshotFile`, default `log/LivingPopulation.json`) and answers a GM-only
  `.livingpop` voiced command that opens the GM panel (see below). `.livingpop status` gives a one-line status
  (totals, director target, hot count) and `.livingpop <name>` shows one bot's state and its most recent decisions.

- Travel, towns and supplies (Phase 5, `TravelEnabled`): each bot hunts in a zone picked for its level from
  `data/zones.xml` (newbies in their race's newbie grounds). A goal planner weighs potions, gear, soulshots and zone
  fit, and logs what it put off and why. When a trip is worth it the bot uses a Scroll of Escape, or walks to the
  nearest town when it has none, runs its errands at the grocer and gatekeeper (now and then going AFK), shops only
  in town while keeping an adena reserve, then pays the gatekeeper or walks to its next zone. Hot bots act this out:
  the escape cast, the walk, sitting AFK, the gear swap after an upgrade and the teleport. With travel off, Phase 4
  restocking in place is kept.
- Gear per slot (`GearSlots`): each bot keeps its own weapon, shield, armor pieces and jewelry. In town it buys, after
  its supplies, the best piece per slot its class uses and can afford, from its town's merchants or (`GearTrade`, on by
  default) at the reference price as if from another player, and sells what it replaced. With `GearTradeCraftable` off
  (it is on by default), `GearTrade` holds back a piece a bot crafter other than the buyer can make; with `GearTrade` off, a bot
  still wishes for (and orders from the crafters) any piece a recipe makes. A bot saved before gear was kept per slot
  converts once: its class's starter gear at gear tier 0, else a full set of the grade its tier reached (the shadow copy
  of a C or B weapon from level 40). It wears weapon and armor drops that are
  better, and a good upgrade it can afford is worth a trip. A hot bot wears exactly the row's pieces.
- Shadow weapons: from level 40 a cold bot no longer buys normal C and B grade weapons or wears the ones that drop (it sells them); it buys the shadow copy the weapon merchants sell through their multisell lists (about 85,000 to 94,000 adena for 300 minutes of wear; only the designs on those lists exist). They cannot be sold and wear out: at each town visit a shadow weapon has run out with a chance equal to the share of its life used since the last visit, and the bot buys a new one. Above level 60 the bot still takes the normal A grade weapon when it can afford one, and keeps buying B shadow weapons until then. Hot bots wear real shadow items, which the server wears out itself.
- Class-aligned gear: every class change is a stable pick per bot, so a bot's whole path (first, second and third class) is settled at level 1. It buys weapon and armor for the last class of that path from the start, so a fighter bound for a dagger line carries daggers at level 1 and never wastes adena on a bow. A Human or Elven knight line tank rolls once, stable per bot, 50/50 between a one-handed sword and a one-handed blunt weapon (every knight line learns Sword Blunt Mastery, and Tribunal and Judgment take either). The Palus Knight line always takes the sword, because its Sting skill needs one. A fighter bound for dual swords (Duelist, Spectral Dancer) has none to buy before Dual Weapon Mastery at level 40, so until then a Human fighter rolls a one-handed sword or blunt with a shield like a tank, and a dark elf takes the sword and shield; both then switch to dual swords. A healer or buffer takes a one-handed caster weapon with a shield. A nuker rolls once, stable per bot, 50/50 between a two-handed caster weapon and a one-handed one with a shield (the Arcana Mace at S grade), as phantom nukers do.

`data/zones.xml` is generated by `tools/build_living_zones.py` from the server's spawn, teleport and NPC data. Edit
the hand-picked `ZONES` list in that tool and re-run it rather than editing the XML.

**Content Forge areas and moved monsters** (`ForgeHuntingAreas`, on): Content Forge, a content tool, writes `content-forge-state/hunting_areas.json`
in the game folder. At server start (`ON_SERVER_START`, once every spawn is in place; the resolver waits until then) each area becomes a zone of
its own ground (`ForgeAreas`, `HuntingAreaSetup`): its Monster lines, the level band of their levels (lowest to highest, 3 wide at least, as
`QUEST_AREAS`), up to 8 spots where its monsters stand (sampled in the outline at its floor band when none is up), every town route to the
gatekeeper landing on its land nearest its middle, and a ZONE row from its monsters' stats averaged as `build_zone_monsters.py` +
`build_zone_combat.py --update-zones` do. Then, for every zone, a spot none of whose monsters spawns within 3000 (and the height band) any more
moves to the nearest spawn of them on its ground, or is dropped; a zone left with no spot is not hunted that run. One log line:
`Hunting areas: N added from Content Forge, M spots moved, K dropped`.

### Hunting grounds and areas

A **ground** is a place players name ("Cruma Tower", "Devil's Isle"); an **area** is one part of it, a normal zone of its own named
`Ground: Area N` with its own level band, monsters, spots, capacity and gatekeeper route. A ground that clusters into one part keeps
its own name and band; every zone has a `ground` attribute naming its ground and an optional `description`. The newbie grounds
are not split, and like every zone a bot leaves them 5 levels above their average monster (`mobLevel`), at the latest past
their top level: Talking Island and the Dark Elf grounds at 9, Orc and Dwarf at 10, Elven at 11. Everything keyed by zone name (who is where, capacity, the death avoidance, a dry zone, drops, SP ratio, the zone
combat model) therefore works per area, and a bot that hunts in one area may move to another of the same ground. Chat says the
ground ("im at Cruma Tower"), never "Cruma Tower: Area 2"; the decision log keeps the area. A bot saved with a pre-split zone name
(for example "Cruma Tower") is moved at load to the area of that ground that suits its level, or Area 1 (the entrance), and the
list of moved names is logged once at start.

**Moving between areas**: a hunter whose only reason to move is a better area of its own ground (outgrown, crowded, a death, a
quest) walks there on foot on the real distance, with no trip to town and no gatekeeper fee, cold and hot alike (the same walking
leg a trip from town ends in; a hot bot walks it with its usual route finding). It still goes through town when it has any town
errand (supplies, selling, gear), is in a party, the next area is farther than a zone walk (`ZoneChooser.WALK_RANGE`) or water lies
between, and a move to another ground still goes through the gatekeeper.
**By ground, not by area**: deaths and the avoidance after two of them count per ground (two deaths in Area 2 make the bot avoid
every area of the ground), and parties, clan wars and the clan fit meet by ground. Spots, capacity, crowding and the dry-zone
avoidance stay per area.

**Quest levels**: every step of every quest can be hunted at every level of its range (the python zone test checks it). An area that holds, or stands within 6000 of, a quest monster carries `questMin` and `questLast` in zones.xml when its quests serve levels outside its band (`ZoneCatalog.Zone.questFirst` and `questLastLevel`, read only by `ColdLife.questHuntable`), so ordinary hunting keeps the plain band. A quest monster the zones leave out for some of its quests' levels is added (`quest_places.xml`) to the few zones that serve them, nearest first, and only to a zone with a spot within 6000 of one of its spawns: the builder fails otherwise. Where no such zone exists, `QUEST_AREAS` in `build_living_zones.py` makes a small ground of its own on the monster's real spawns (Dark Elf Imp Fields, Dion Grizzly Plains, Kirunak's Hill, Murtika's Lair and a dozen more), with the monsters' own level band, the nearest normal gatekeeper destination on the same land as its entry, and `questMin` / `questLast` for the quest levels. A newbie ground takes a quest monster only for a quest whose lowest level it reaches.

**Long walk-ins**: the generator warns when an area lies more than `LONG_WALK` (25000) from its gatekeeper landing (Imperial Tomb,
Forge of the Gods, School of Dark Arts, Shrine of Loyalty, Gorgon's Flower Garden) and the review page lists them. They are not
capped or dropped; the bot walks a straight line from the landing (`// shortcut: straight-line walk-in, no route data`).

**How the areas are cut** (constants at the top of the clustering section of `tools/build_living_zones.py`; the maintainer
tunes them and regenerates):

1. Spawns of the ground are binned into `CELL` (2000) map cells, one set per height band `Z_BAND` (700), so a cave under a field
   is another set.
2. Neighbouring groups are merged, most alike first, while all hold: a pair of spawns within `MERGE_GAP` (3000) on the map and
   `Z_LINK` (600) in height; their monster mixes overlap by at least `MIX_SAME` (0.5; overlap is the sum over monster kinds of the
   smaller spawn-weighted share, each mix also counting spawns within `HALO` (2000) of the group); their average monster levels
   differ by less than `LEVEL_STEP` (3); the merged group spans at most `MAX_SPAN` (9000). A change of mix or a level step is a
   boundary even when spawns touch.
3. Thin areas stay as zones (a bot may judge them poor but never fails to consider them). The review page flags areas under
   `MIN_PART` (10) spawns; the chooser sizes capacity as min(ZoneCapacity, half the monsters), at least 3.
4. Areas are numbered by walk order from the ground's entry (the distance from the gatekeeper landing to the nearest spawn in 500s,
   then the mean level). An area's band is the ground's band clipped to its monsters' 10th to 90th percentile levels, at least
   `MIN_BAND` (3) wide. Overlapping bands between areas are expected.

**OVERRIDES** (the list in the same tool, applied in order after the automatic cut and kept across regenerations). Each entry names
the `ground`, an `action` and the part by its review-page name or number (`"#2"` is the automatic walk order before any override):
`whole` (no split), `merge` (`parts`), `split` (`part`, `monsters` as lists of npc ids), `drop` (bots do not hunt that part),
`rename` (`name`, giving `Ground: name`), `describe` (`text`, written to the zone's `description`) and `keep_separate` (adds a place
the gatekeeper lists but no ground holds, with an optional `recenter` reach). An entry with `"proposed": True` is only shown on the
review page. `MERGE_REVIEW` lists the places once merged or skipped so the page re-measures them.

**Review page** (generated, not committed): `tools/zone_review/index.html` (self-contained: a map per ground in walk order with the level bands, a table per
ground, the mix overlap matrix, the boundary table, flags for thin areas, merged or skipped places and proposed overrides).

**Regenerate** (none of these simulate fights), from the `L2J_Mobius_CT_0_Interlude github` folder:

    python3 tools/build_living_zones.py                 # zones.xml and tools/zone_review/parts.json
    python3 tools/zone_review/build_zone_review.py      # the review page
    python3 tools/build_living_quests.py                # quest_places.xml (the monsters no area lists)
    python3 tools/combat_sim/build_zone_monsters.py     # monster lists per zone
    python3 tools/combat_sim/build_zone_combat.py --update-zones dist/game/modules/living-population/data/zone_combat.tsv

`--update-zones` adds ZONE rows for new areas and drops rows of areas that are gone (names that are kept keep their rows, so start
it from a copy of the file that matches the old zones when a name is reused for different ground). REST rows (below) are not made
by any of these.

**REST rows** in `zone_combat.tsv` come from `tools/combat_sim/build_rest_table.py` (the combat simulator's rest estimate) and are
read only by the older zone combat model (`ZoneCombat` 2.0: the sitting share of the kill rate, potion savings and `restModeled`,
which also switches off the fixed rests). Cold Bot Sim 4.0 (`ColdLoop`/`ColdJudge`) does not read them: it sits from the server's
own regen figures and its fight spread. An area without REST rows gets no sitting discount under the older model and the fixed
rests of `ColdRisk`; it needs no rows under 4.0.

**Kill rate**: a zone's respawns cap what a bot kills (the real `respawnCap`; there is no floor of 0.3 kills a minute any more),
so a bot in an area whose monsters respawn slowly may kill very little there and the chooser scores it that way.

## Upgrading an existing install

New columns are added over time and `CREATE TABLE IF NOT EXISTS` will not add them to an existing table. If your
`living_population_bots` table predates these phases, add the columns once before the next run (or, since the rows
are still throwaway verification data, `DROP TABLE living_population_bots;` and let the next start recreate and
re-seed it). Always deploy the rebuilt `GameServer.jar` and this module folder together.

Note on dropping the table: the bots' persistent characters live on the `living_population` account in the stock
`characters` table, which dropping `living_population_bots` does NOT remove. Re-seeded bots get new random names
that no character uses, so the old characters are left unused. For a clean slate, also delete those characters (`DELETE FROM characters WHERE
account_name='living_population';`, or delete them with the admin tools so item/skill rows cascade). If a
re-seeded row's `char_id` stayed 0 on an older jar, bind it by hand:
`UPDATE living_population_bots b JOIN characters c ON c.char_name=b.name AND c.account_name='living_population' SET b.char_id=c.charId WHERE b.char_id=0;`

- Phase 3: `ALTER TABLE living_population_bots ADD COLUMN char_id BIGINT NOT NULL DEFAULT 0;`
- From Phase 5 on, the module adds any missing columns itself on start (`zone`, `town`, `escapes`, `leg` and the
  earlier ones below), so these manual statements are only needed for an older jar.
- Phase 4: `ALTER TABLE living_population_bots ADD COLUMN soulshots BIGINT NOT NULL DEFAULT 0, ADD COLUMN potions BIGINT NOT NULL DEFAULT 0, ADD COLUMN gear_tier INT NOT NULL DEFAULT 0, ADD COLUMN goal VARCHAR(16) NOT NULL DEFAULT 'hunting', ADD COLUMN reward_claimed TINYINT(1) NOT NULL DEFAULT 0;`

## Enable

1. `Enabled = True` is the default in `config/module.ini` (adjust `PopulationSize`, `BirthBatch` and `BirthIntervalMinutes` if you
   want).
2. Make sure the framework master switch is on (`config/Modules.ini`).
3. Restart the server. On first enable the install script creates the table and the seeder runs.

## Disable

Set `Enabled = False` and restart. The module starts nothing; the stored population stays in the table for
next time. The server behaves as stock.

## Remove

Delete this module directory. To also discard the stored population, run `sql/remove.sql` by hand; the
platform never drops the table on its own because it holds bot progress.

## Market view

Once a minute the module also writes `LivingPopulation-market.json` next to the status snapshot. It counts every adena a
living bot gets or spends, by kind (adena drops, loot and gear sold to NPC vendors, town stock sold to players,
teleports, supplies, gear, skills, crafting, money paid between bots, and the net change while a bot is live), by
town and by level band, and what goes into and out of each town's stock, over the last hour and the last day. It
also lists each town's stock on offer with its vendor value and how long it has waited since it was last sold out.
Money between bots is marked as such, so it can be told apart from new adena. The counters are saved once a minute
and at shutdown to `LivingPopulation-ledger.txt` next to the snapshot, and read back on start, so a restart keeps the
last hour and day (time the server was down still counts as time passed). The l2admin Living Population monitor shows the file in its Market view (the
Map / Market switch), for the whole server and for each town.

## Bags and warehouses (`BotItems`)

Every living bot keeps what it finds as real items by id: a bag it carries and a warehouse of its own, reachable in
any town. Both are saved in the bot's row (`carried` and `warehouse` columns, added on start), in the same statement
as its adena, so items and money are never saved apart.

- **Finding items.** A cold bot's kills roll real items from its zone's drop and spoil lists at this server's rates;
  adena drops stay adena. A weapon or armor piece it does not put on, and the piece a better drop replaced, go into
  the bag too. A live bot's pickups leave its live bag for the row's bag each scan, and the row is saved at once, so
  an item is never counted in both. Its carried items are not put back into its live inventory.
- **Slots and weight.** The bag has the inventory slots of `Player.ini` (`MaximumSlotsForNoDwarf`,
  `MaximumSlotsForDwarf`) less one slot per worn piece and five for supplies. It also carries at most
  `BotItemsLoadPercent` (50, where a player gets the first weight penalty) of the class's weight limit, worked out as the
  game does (base CON bonus from `data/stats/statBonus.xml` times 69,000 times `AltWeightLimit`), less what its worn
  gear, potions, shots and scrolls weigh. Adena weighs nothing and is never a bag item: a bot never drops or sells
  it. The warehouse has `MaximumWarehouseSlotsForNoDwarf` / `MaximumWarehouseSlotsForDwarf` (100 and 120 by default)
  and no weight limit. A stack uses one slot; every piece of an item that does not stack uses its own.
- **Trip to empty the bag.** When the bag reaches `BotItemsTownAtPercent` (80) of its slots or its weight, emptying it
  becomes a reason to go to town, below a zone change and gear but above soulshots. A trip that would free nothing
  (only kept items and a full warehouse) is not taken.
- **Protected items.** Gear it can wear within `BotItemsFutureGearLevels` levels that beats what it wears (the best
  for each slot), and the materials and recipe of the piece it asked Sateya to craft. They are worked out again each
  time, so an item is released as soon as its reason is gone.
- **Town visit.** It first puts on any saved piece it can wear now (the piece it takes off goes into the bag), then
  sells every item it no longer keeps, from the bag and the warehouse: to the town trader (see "Town traders"), or to
  the NPC vendor at half the reference price. It moves the items it keeps into the warehouse, most valuable first,
  then the items the trader had no room for. If the warehouse is full, kept items stay in the bag and trader items go
  to the NPC vendor. An old loot value from before this change is paid out on the same visit.
- **Full bag before it reaches town.** It leaves its cheapest unprotected item behind for something worth more (an
  item it keeps always makes room), leaves cheaper loot where it lies, and with only protected items in the bag stops
  picking up loot until it frees space in town.
- **Planning.** What its unprotected items will fetch counts toward the purse it plans trips and purchases with, as
  the loot value did.

The monitor's bot card shows the bag and the warehouse, and the Market view lists trader and vendor sales per item.

## Town traders

With `BotItems` and `TownStockShops` on, each town has a trader that buys the hunters' loot and owns it from then on.

- **Who buys what.** Only the NPC vendor takes no grade weapons, armor and jewelry, no grade shots, arrows and potions
  (antidotes, healing and haste potions), fish, and items players cannot trade. The trader takes everything else that
  sells. Looted healing potions, the arrows a bot's bow fires and the shots it fires join its own supplies instead of
  its bag.
- **Price.** `TraderPricePercent` (120) of the NPC vendor price, so 1.2 times it, paid once. The items go into the
  town's stock under the trader (`TownStock.TRADER`), and the fake-player SELL vendors of that town sell them. What a
  player pays for them goes to no bot: the money leaves the economy.
- **Caps.** The trader buys an item only while the town's stock holds fewer than its cap: `TraderCap` (5) pieces of
  an item that does not stack, `TraderStackCap` (250) of one that stacks, or the cap `TraderCaps` names for that item.
  Above the cap the bot keeps the item in its warehouse and offers it again on its next visit; what finds no room in
  the warehouse goes to the NPC vendor. The caps start low on purpose: raise them when the Market view shows how much
  really sells.
- **Raid loot.** A piece of gear goes to the raider who would put it on and gains the most from it, and that raider
  wears it at once (the old piece goes into its bag). Every other raid drop goes into the raider's bag like hunting
  loot (FPC-605): gear it can wear within `BotItemsFutureGearLevels` levels is kept, and enchant scrolls are kept as
  many as its gear still takes (to the safe level, blessed ones to +6), for the grade it reaches soon too unless it is
  short of adena for what it saves for. The rest sells into buy orders or is listed on its town visit. With
  `RaidLootToTrader` (False) on, special raid drops sell to the trader at once at `RaidLootPricePercent` (80) percent
  of their reference price, the old way.
- **Cheap loot.** An item whose reference price is below `TraderMinItemPrice` (1000) goes to the NPC vendor, not the
  trader or the hunter's listing (FPC-603), unless it is a crafting material, a crafter wants it or a buy order asks for
  it. 0 turns this off.
- **Store prices.** An item an NPC shop also sells is listed at `TraderShopPriceMin` to `TraderShopPriceMax` (70 to
  90) percent of the shop's price, so a player has a reason to buy it from a store, and never below what the trader
  paid. Items no NPC shop sells keep the stores' own prices (1.0 to 1.4 times the reference price).
- **Saved together.** The bot's row (items and adena) and the trader's listing are written in one transaction, so a
  crash can neither leave the item in both places nor in neither.
- **No clearing.** Stock stays until someone buys it. The hourly clearing (`TownStockHalfLifeHours`) runs only while
  `BotItems` is off.
- **Rune** now has a grocer (Weber, by the lower gatekeeper), so hunters sell there and its SELL vendors get stock.
- **Hunters own their loot** (`HuntersOwnLoot`, on by default). On, what a hunter would sell to the trader goes up in
  the town's stock as the hunter's own listing instead (owner id: the bot's id made negative). The hunter is paid when a
  player buys it from the town stores (the store price) or a bot buys it (the stock price), split by how many each
  owner had. Bots buy the hunters' listings before the trader's stock, the longest waiting first. A listing unsold for
  `HunterListingHours` (24, on the living clock) moves to the trader, which pays the hunter `TraderPricePercent` as
  before, or `UnsoldListingPricePercent` of the NPC vendor price when that is above 0 (a smaller faucet). The trader's caps count the listings too. The listing and the hunter's row are written in one transaction,
  and the time each listing went up is saved (`listed_at`), so a restart does not reset it. Clan purchases still take
  only the trader's stock. Off, the listings left still sell or mature as above.
- **Buy orders** (`BuyOrders`, on by default). On, a crafter that wants a material (its wanted list, not recipes)
  posts a buy order in its town: a count at `BuyOrderPricePercent` (100) of the reference price, and the adena for it
  leaves the crafter's bag and is held by the order, so it cannot be spent twice. A crafter never puts more than
  `BuyOrderBudgetPercent` (50) of its adena into orders. Hunters selling that item in any town sell into the orders
  first, the oldest first, and are paid from the held adena; then they list or sell to the trader as before. Every
  sweep the orders are also filled from the town stock (hunters' listings first, then the trader). The items go into
  the town stock under the buyer's own name, where its crafting takes them. An order unfilled after `BuyOrderHours`
  (24, living clock) runs out and its held adena goes back to the buyer. A bot never sells into its own order.
- **Players' buy orders** (`PlayerBuyOrders`, on by default; needs `BuyOrders`; FPC-598). On the Market tab's My orders
  page a player posts an order in the town it stands in: an item (exact name or id; not one an NPC shop sells), a count
  and a price each. The adena is taken at once and held in the same order book (buyer id `BuyOrders.playerBuyer`).
  Hunters and the stock sweep fill it like a bot's order, but only when it pays at least the trader's price. The goods
  wait in that town as held stock under the player's buyer id until it collects them there (Collect). An order runs
  out after `PlayerBuyOrderHours` (48) or on Cancel, and the rest of the adena goes back (on the next login when the
  player is offline). At most `PlayerBuyOrderMax` (5) open orders. Player orders stand on no bot stall.
- **Bots at players' stores** (`BotsAtPlayerStores`, on by default; FPC-599). About once a minute the population looks
  at the players' private stores in towns (online or offline, not package stores). A bot staying in that town (in town
  or AFK) with an open buy order for an item the store sells at or under the order's price, or with its own listing of
  an item a player's buy store pays at least the trader's price for, becomes a live character (the handoff must be on,
  at 1x speed, with room under `HandoffMaxHotBots`). It walks up to the store, waits a moment and trades through the
  stock private store trade. A purchase is paid from the order's held adena and the goods are held for the bot in the
  order's town like any order fill; whatever the order held above the store price stays with the bot. A sale takes the
  items from its listing and puts back what the store did not take. A visit ends after 3 minutes, when the store closes
  or the bot leaves town. The bot's decision log shows each visit (`StoreVisits`).
- **Store pacing** (FPC-883 to FPC-889, needs `BotsAtPlayerStores`). Each player store gets a pace: the visits are spread
  so what bots want from it clears in about `StoreTargetHours` (4), big stacks in many smaller lots (`StorePacing`).
  Bots never buy what they have no use for: a store nobody wants anything from waits. The better the price for the bots,
  the sooner the next one comes (the wait shrinks to 65% at the best price). Haggle room: a bot buys up to
  `StoreHaggleMinPercent` (5) over its order's price on a fresh order, rising to `StoreHaggleMaxPercent` (15) after a
  day, paying the extra from its own purse (a quarter of it at most); it sells down to `StoreSellDiscountPercent` (10)
  under the trader's price as its loot ages over `HunterListingHours`, never at the vendor price or less.
  `StoreVisitsAllTowns`: a cold bot in another town that wants the item (or has it listed anywhere) pays the gatekeeper
  over when the deal still pays after the fee, nearest first; it is sent to the store once it stands in that town (20
  minutes to get there). `StoreSupplyBuyers`: bots buy the shots and arrows they fire when the store is no dearer than
  their usual shop. `StoreWarehouseSellers`: bots sell spare warehouse loot (not what `ColdLife.keep` holds back). A
  visit browses 5 to 12 seconds facing the store and stays 3 to 7 seconds after the trade. At most 12 visits a store an
  hour, `StoreVisitsAtOnce` (8) at once, one bot back at the same store after 15 minutes. Each store's pace and the bots
  on their way are saved in `LivingPopulation-storevisits.txt`; a store its online owner closed starts over. The owner
  gets one message when the store opens, and the Market tab, My orders, shows the first 5 lines with what bots want or
  have and pay or ask, whether the price works, and about how long the rest takes.
- **Gear from bots first** (`GearFromBotsFirst`, on by default; needs the gear rules for the town stock part and
  `BuyOrders` for the orders). On, a bot shopping for gear buys what other bots sell in that town (hunters' listings,
  the trader's stock) before anything "from another player": a piece the town's stock holds is not offered from nowhere
  there as well. A graded piece nobody sells is ordered from the other bots first with a gear wish order, one per gear
  slot, at `BuyOrderPricePercent` of the reference price with the adena held; the slot keeps its old piece meanwhile and
  the bot makes no trip for it. The order fills like any buy order (hunters' sales, the stock of any town). The piece
  waits in the order's town under the buyer's name and goes into its bag on its next town visit, anywhere, where it is
  worn if it is better. An order unfilled after `GearOrderHours` (6, living clock) gives its adena back, and the bot buys
  that piece the old way for as long again. No grade gear is never ordered (only the NPC vendor takes it), and an
  unarmed bot's weapon (rule 3 of the weapon rules) is bought at once. `GearTradePricePercent` (100) is what gear "from another
  player" costs, in percent of its reference price; 150 makes the other bots' gear the cheaper buy. The Market view's
  "Gear bought from other bots" line sits next to the GearTrade line.
- **Market prices** (`MarketPrices`, on by default). The town stock's prices move with what sells. Every item starts
  at today's price. Every `MarketReviewHours` (6, living clock) an item that sat in stock the whole span unsold drops
  `MarketStepPercent` (5), and one that sold out, or that buy orders wait for while no town holds it, rises as much. A
  price never drops under what the trader pays and never rises over the NPC shop price, or `MarketMaxPercent` (200) of
  today's price for an item no NPC shop sells. Bots buying from stock, players at the bot stores (on top of their own
  pricing) and buy orders all use it, and the owner whose item sells is paid it. Shots keep the Merchant's pricing and
  the trader's buy price stays fixed. Sales are counted whether it is on or off; the prices are saved in
  `LivingPopulation-marketprices.txt` and cleared by a population reset. The Market view lists the prices that moved.
- **Shot stalls** (`ShotShops`, on by default). D and better shots come from the crafters' shelf in their sale town
  (Gludio for D, Giran for C and better). On, a bot whose batch the shelf cannot cover buys the rest at a shot stall in
  the same town, and D shots at a stall in Dion as well. The shelf always sells first, and a bot travelling for shots
  goes to a town whose shelf covers its batch before the nearest stall. A stall never runs out; it charges
  `ShotShopPricePercent` (150) of the crafters' plain price (production cost plus 1), which is also the most the
  crafters' shelf ever asks. The adena paid to a stall leaves the world (the Market view's "Shots from the shot stalls"
  line). Bots plan their shot trips at the stall price when the shelf is short, so a trip always brings shots back if
  they can pay. Bots only: players see the crafted stock alone.
- **Bot stalls** (`BotStalls`, on by default, FPC-593). Living bots keep a store in town while they hunt, like an offline
  shop: a figure with the bot's name, class, race, face, hair and worn gear, titled `[Offline]`. The bot goes on hunting and
  may be seen live elsewhere at the same time; whispers to that name reach the bot. A SELL stall sells the bot's own goods in
  that town (its loot listings and its own stock, never what is held for it) at the town stock prices, and the bot is paid. A
  BUY stall shows the bot's biggest open buy orders there: a player who sells into one is paid from the adena the order holds,
  and the items wait in the town for the bot alone, like a hunter's delivery (gear wishes included). The town trader's own
  stock sells from "Town trader" stalls. `BotStallTowns` caps each town as town:sell:buy:trader (Giran 80, 40 and 30 by
  default); the bots with the most goods or orders get most spots, a fifth by chance, and the spots are dealt again every
  `BotStallRotateHours` (3). While it is on, the town crowd's SELL and BUY vendors are taken out; `FakePlayerTownCrowd = False`
  in FakePlayers.ini (the default) takes out the rest of the crowd, bar the Giran AA vendors (`FakePlayerAAVendors`). Stalls hold nothing of their own: they are rebuilt from the saved
  stock and orders. The Market view lists the standing stalls per town.
- **Refining.** When the wanted material is something a dwarf makes from raw loot (Coke, Steel, Leather, Braided
  Hemp and the like, read from the dwarven recipes) and the crafter's craft level allows it, the crafter orders the
  raw materials instead and refines them itself once it holds enough in the town stock. Refining uses up the raw
  materials and adds the product under the crafter's name.
- The buy order book and the refining plans are saved with each status snapshot (`LivingPopulation-buyorders.txt`)
  and read back at start, so orders, held adena and plans survive a restart. A crash between two snapshots can lose
  the orders posted since the last one together with the adena they held. The Market view shows the open orders, the
  adena they hold, the refining plans, and the hunters' loot sold by who bought it (bots, players, the trader, buy
  orders).

### Giran overflow

Every `OverflowMinutes` (60) the traders' surplus moves to `OverflowTown` (Giran) in one step: the sending town loses
exactly what Giran gains, nobody is paid again, and nothing ever moves back.

- **What a town keeps.** `OverflowReservePercent` (50) percent of its trader cap of every item its hunters can use:
  all items with no grade (materials, recipes), and graded gear and shots whose grade fits the levels of the zones
  that sell in that town (the zones whose nearest shopping town it is). With the default caps that is 2 pieces or 125
  of a stackable. Graded items that fit no local level move on in full: C grade gear sold in Talking Island Village
  goes to Giran. A bot's own listings count toward the reserve but never move.
- **Giran's caps.** Giran's trader buys up to `OverflowCap` (20) pieces, `OverflowStackCap` (400) of a stackable, or
  the cap `OverflowCaps` names, from its own hunters too. Once Giran is full for an item the other towns keep theirs,
  and their traders stop buying it at their own cap. The biggest surplus moves first.
- **Saved together.** Both towns' rows are written in one transaction, so a crash cannot lose or double a move. The
  first move waits a full interval after a start.
- **Market view.** Transfers show as "Surplus sent to Giran" in the sending town and "Surplus received from other
  towns" in Giran. Each offer shows its town's cap and is marked full when it reaches it. Giran's waiting times show
  how long its stock sits.

## Supplies by grade

- **Potions per kind.** A bot holds Lesser, Healing and Greater Healing Potions separately (column `potion_kinds`). The
  cold model still counts potions in units of the potion its level buys (Lesser below level 20, Healing from 20), so
  reaching level 20 changes the unit, not what it holds: 30 Lesser potions count as 10 units then. It drinks its
  smallest potions first and buys the kind its level buys; nothing converts. A live bot carries each kind, its auto
  potion moves to the next kind when one runs out, and the counts are read back when it cools. A row from before
  this reads its old count as the kind its level buys.
- **Arrows.** An archer carries a real stack of arrows for its bow's grade (column `arrows`). In town it tops up to
  `ArrowBatch` (2000) at the grocer's price once below half a batch, it goes to town for arrows below a quarter
  (as urgently as for potions when it has none it can fire), and it fires about one an attack. Live archers carry
  the same stack and get no free arrows; a live bow upgrade moves the arrows it carries to the new grade, as it does
  with shots. The cost shows under supplies in the Market view.
- **Old shots and arrows.** When the shots or arrows a bot fires change, the old ones sell to the town trader (D
  grade and better, while it is under its cap) at 1.2 times the vendor price, and the rest to the NPC vendor. No
  grade ones go only to the vendor. Sateya buys shots back only when there are no traders. A trader pays 0.6 of
  what the grocer charges, so buying and reselling never pays.
- **No grade (levels 1 to 19).** No-grade soulshots cost about what a kill drops, so a bot buys none there
  (`NoGradeSoulshots = False`; it still fires the newbie reward's) and carries at most `NoGradePotionStock` (5) potions,
  for emergencies. `NoGradeSoulshots = True` buys them as before.
- **D grade and better shots only while somebody sells them.** No NPC grocer sells graded shots on this server; they
  come only from the shops' town stock (Sateya's and the crafters', and outgrown shots sold to the trader). A bot plans
  for them, goes to town for them and holds adena back for them only while the town that sells its grade holds at least
  a batch. Otherwise it hunts on without shots (Cold Sim 4.0 fights it without them) and looks again on its next town
  visit. With `MerchantCrafting = False` nobody makes shots, so the grocer sells them at their price, as before.
  `TestShotsAtCost = True` (testing only) has every bot buy whatever shots it fires in town at their price.

## Weapon rules

One rule set decides every living bot's weapon (a real player's character on autopilot keeps main's pick-up). A weapon's strength is its
M.Atk when it is a magic weapon, else its P.Atk times its attack speed over 330. A mage class (`MAGIC` in `data/class_weapons.tsv`) uses magic
weapons only; any other class the non-magic weapon types its current class row lists (a base fighter: any non-magic one). Its current class
decides, not its final one, except for bows and daggers: those also need the class the bot is heading for to train them. So only a future
archer (Hawkeye, Silver Ranger, Phantom Ranger and their third classes) takes a bow, and only a future dagger class takes a dagger, even
though a bow has the highest P.Atk at every grade. From the second class on each of those lines trains only its own one. If the table fails to load the server logs an error and a bot uses a magic weapon only when it is a mage class.

1. It wears the strongest weapon it owns (worn or in its bag) that its class may use, at or below the grade its level allows. Weapons above its
   grade are ignored everywhere (never worn, never compared) and kept for later. A bot with a PK count wears no Miss Queen weapon.
2. It takes every free weapon: Miss Queen's coupon 1 (base class) and 2 (first class: the Traveler weapon), the D coupons (shadow D) and the C
   coupons (shadow C). From a coupon's list it takes the strongest weapon its class may use (a tie: a type its goal class lists, then the lower
   id). Coupon weapons go in the bag and rule 1 decides what is worn; the Traveler weapon is taken even when not worn (the free failsafe).
3. It buys only an upgrade: the strongest weapon on sale (the shops, the trader's second-hand stock, other bots' and crafters' offers; not the
   Community Board, custom shops or Mr. Cat) that it can afford now, that its class may use, within its
   grade, and that is stronger than the one it wears, never an equal one, and not while its coupons (or a Miss Queen coupon it can still take)
   give a weapon at least as strong. Weapon upgrades come before armor and jewelry in the budget and may use all of it (a permanent weapon replaces the shadow floor, so rule
   6's reserve does not apply to it). It never saves up for a weapon it cannot pay now. An unarmed bot spends its reserve too. In the last 3 levels
   before its next grade an unarmed bot buys the cheapest weapon that does instead of the strongest, so its money stays for the next grade's weapon.
4. It sells any weapon weaker than the one it wears; weapons no shop pays for (Miss Queen's, the shadow ones) stay in its bag.
5. Of two weapons equally strong it wears the permanent one over the shadow one.
6. From C grade on it always holds back the price of the cheapest shadow weapon of its grade its class may use (from the traders' list, so it
   follows any adena rate). Armor, jewelry and the rest spend only above it; shots and potions for the next hunt are not limited by it.

Dual swords (the blacksmith's, not shadow) are pursued only by classes whose row trains `DUAL`; shadow duals follow the rules above.

## Armor and jewelry rules

One rule set decides every living bot's armor and jewelry, by the grade its level allows (`ArmorRules`; a real player's character on autopilot keeps
the older planner below). The same visit order always holds: supplies for the next hunt, then the weapon rules' weapon, then armor, then jewelry.

- **No grade (levels 1 to 19):** the cheapest route to the top piece of each slot, through the NPC exchange (`multisell/003.xml`, the weapon,
  armor and accessory merchants: the worn piece and adena for the next piece up). Several steps a visit when it can pay them. The only shortcut is
  a chain piece bought from another bot or a crafter (second-hand) below what the exchange would cost, exchanged up from there; an NPC shop sells
  it a starting piece only when it has no lower piece to trade in. No weapon exchanges (the weapon rules and the adventurer's weapon cover it);
  armor before jewelry. The exchanged piece is given up, not sold. A town without these merchants (all but the five starter villages, Gludin and Gludio) buys the best good upgrade, as before.
- **Price cap:** no second-hand no grade piece is priced above what it costs through the NPCs (its shop price, or the cost of the piece it is
  exchanged from plus the exchange's adena, recursively): the "from another player" price, the trader's stock price and bot listings.
- **D grade (20 to 39), in this order:** (1) supplies; (2) armor targets, bought straight to the target slot by slot with no piece on the way:
  chest and legs of the value set (heavy: Mithril Breastplate and Gaiters; light: Mithril Banded Mail and Gaiters; robe: Tunic and Stockings of
  Knowledge; a tank wears the heavy set), helmet, gloves, boots and shield (a class that carries one) the top D piece an NPC shop sells; a mage's
  second-hand Gloves of Knowledge count; (3) a D weapon stronger than its shadow D only after the armor targets (a bot with no usable weapon buys
  first), and it saves for none in the last 3 levels before C; (4) jewelry last, one piece per town visit, the most M.Def for each adena, target the
  Elven Necklace, Earring and Ring; (5) a luxury chest or legs piece (Brigandine, Manticore Skin, Elven Mithril) only when wealthy: the targets
  are done and after supplies, the weapon reserve and the next grade's cheapest shadow weapon the money still covers it. One luxury piece at a
  time. The targets are `data/gear_targets.tsv`, written by `tools/gear_data/gear_targets.py` (every target is a shop item); without that file (an error at start) a D grade bot shops by the older rule.
- **C grade and up:** armor and jewelry only from supply (crafters, second-hand, other bots, drops), only as upgrades, only with money above the
  weapon reserve. Never from an NPC shop. A living bot holds no money for the next grade's armor (`GradeSaveLevels` still serves autopilot rows).
- **Every grade:** it wears the best piece it owns for its role and sells what it replaced. The second-hand market (the town trader's stock) is
  always open to living bots; it no longer depends on `GearRules`.
- **A second-hand piece gone at purchase** (another bot took it): the visit plans again without it, so the next best is bought in the same visit.

## Smoothed supply rates (`SmoothSupplyRates`)

The rates a cold bot plans its stock by (kills a minute, potions wanted and drunk an hour, shots a kill, adena an hour) are running
averages over about an hour of hunting: a span moves the average toward its own value by its length against the hour. A span without
shots, or one that emptied the shot bag, leaves the shots a kill alone. A bot that hunts another zone than the averages came from
starts them fresh (the zone is not saved, so after a restart the first zone is taken as the averages' own and the first span blends in), and a resolve that is not hunting (travel, town) keeps them, so the shop in town sees the targets the plan in the
field used. A hot bot's real fights do not feed these rates; a long hot stay keeps the last cold average.
`SmoothSupplyRates = False` has each hunting span replace the rates, as before.

## Which gear bots may wear

Bots and phantoms never use a GM shop, and no GM shop list decides what they may wear. A piece is allowed when a player can really
get it and it renders safely. It can be had from a buylist whose merchant stands in the world (castle and clan hall NPCs do not
count; the Merchant and Blacksmith of Mammon and Miss Queen are put in by scripts and do), a multisell exchange of such a merchant,
a monster's drop or spoil (raid and epic bosses included), a recipe whose scroll can be had, a quest reward, or the gear a new
character starts with. Two routes no list shows are named in `PlayerGearRules`: the Monument of Heroes' eleven Infinity weapons
(a hero gets them; their own data keeps them to heroes and untradeable, so no phantom pool or shop picks one and a non-hero cannot put
one on) and the Proof of Valor necklaces. A cold or hot bot's saved row keeps an Infinity weapon only while the bot is a hero now (the
stock Hero list): at every load and spawn a row without the status loses it, so a bot that lost the status at the period change is
cleaned the next time it loads. Special ability weapons are products of the blacksmiths' exchanges, so the current ids are allowed as any
product is. The old special ability ids no list makes (Tallum Blade - Health, the old Mortal Strike ids Mammon only takes back as cleanup),
Sealed Apella (GM buylist only; players get unsealed Apella from the Clan Traders), the spare "Sealed" B gloves and boots ids and anything
sold only by the GM recipe store stay out. The Community Board shop and the test helper Mr. Cat (neither stands in the world) give nothing. It renders
safely when its own data says it is a weapon or armor with a normal body part (no hair, face or costume item, no rod or flag), a
real name, not an NPC's, not a quest tool, not a raid jewel (the item skill), not one of the Kamex test weapons (the Lance 1303 and
Knife 1305 have 30,000 P.Atk) and not a piece known to have no model on some race (Tunic of Mana). The same rule decides the gear
of living bots (cold and hot) and of the field phantoms: shops, drops, gear sets, appearance and party gear.
The quest gear list is kept by hand in `PlayerGearRules.QUEST_GEAR`; a test checks it against the quest scripts.

The allow-list is built once the buylists, drops and spawns are loaded, and again whenever a buylist, multisell, NPC, recipe or spawn
reload happens (the spawn table loads after the first bot ticks start, so a list built too early would miss merchants and is not kept).
A bot row saved while the GM shop lists allowed more is checked once when it loads (cold) or spawns (hot): every worn piece that is no
longer allowed is taken off, with no adena back, and one line in the bot's log names them; its next shopping fills the slot.
Field phantoms have no saved gear; they rebuild it from the same allow-list at each spawn.

## Gear rules (`GearRules`)

How a real player's character on autopilot chooses what to buy (a living bot's shopping follows the armor and weapon rules above instead, and it always
has the second-hand market; with this switch on, a living bot's pick-up of dropped armor still weighs chests by role as below). **Off by default** (`GearRules = False`): the autopilot row then buys as before
(the gear milestone, payback within a horizon, then the stat rule). On, the rules take the place of that planner:

- **One shopping list a town visit:** weapon first, then armor (chest, legs, head, gloves, feet, shield), then jewelry.
  A slot more than one grade behind its level (or empty) goes first.
- **Grade floor:** weapon and armor only of the bot's own grade; jewelry at most one grade lower. Keeping last grade's
  piece is fine when it ranks higher.
- **Small steps:** each slot takes the best piece it can afford, priced at what it costs less what the outgoing piece
  sells for, so it skips steps when its purse allows.
- **Ties go to payback:** between two pieces the rules rank the same, it buys the one that earns its net price back
  soonest by the gear valuation (the same valuation the old planner uses); without a valuation, the cheaper.
- **Horizon:** `GearHorizonLevels` (3) before its next grade it buys no weapon or armor that grade would replace,
  unless the piece costs at most `GearSmallSharePercent` (10%) of its budget. An empty or lagging slot is still filled.
- **Jewelry:** never of a higher grade than the weapon or chest, a step behind them on its ladder (the first step is
  always open: the first visit buys weapon, armor and jewelry together), and after the first set at most
  `GearJewelrySharePercent` (10%) of the budget.
- **Armor by role:** chests follow `data/armor_ranks.tsv` (`cd dist/game && python3 ../../tools/gear_data/rank_sets.py data tsv`):
  heavy damage, tank, light, bow, mage and healer, scored against the best set for the role at that grade. Within
  `GearArmorTie` (3) points of the best, sets rank by their second score. Mages and healers use the MP column when mana
  holds them back (healers, nukers) and the cast column otherwise (buffers, summoners). The legs, head, gloves and feet
  follow the chest's set; a heavy fighter may wear the light set its role ranks first. A dropped chest that ranks lower
  is not put on.
- **Two picks a slot:** it saves for the next step it cannot afford yet, and orders the best piece (the goal) from the
  crafters.
- **Second-hand gear (with town traders on):** the pieces it takes off go to the town trader while there is room (the
  vendor otherwise), and other bots buy them out of the trader's stock at the stores' price, as a cheaper step. A piece a
  crafter parked for a hunter is never sold this way.
- **Coupon weapons:** a bot buys no weapon for adena while the coupons it holds (or a Miss Queen coupon it can still take) give a weapon at
  least as strong (weapon rule 3 above); the coupon weapons themselves are taken as weapon rule 2 says. A worn coupon weapon does not move the
  weapon down the list: a stronger weapon on sale is bought first.
- Not changed by the rules: the grade save (`GradeSaveLevels`), shadow weapon coupons, crafter orders, clan hand-me-downs,
  the trip gate, class fit and the weapon rules by class.

## Weapon augmentation (`BotAugmentation`)

On by default. In a town whose Blacksmith augments (`<smith>` in zones.xml: Gludio, Giran, Dion, Oren, Hunters Village, Aden, Heine,
Goddard, Rune, Schuttgart), a bot augments the weapon it wears, once, when:
- the weapon can be augmented by the server's own rule (`AbstractRefinePacket.augmentable`: C grade or better, not shadow, hero,
  common, PvP-only or blacklisted) and is not augmented yet;
- it holds a Life Stone its level can use (the best one: grade first, then level) and the gemstones of the fee (Gemstone D for C and
  B weapons, Gemstone C for A and S, the server's count). Missing gemstones are bought from the town trader's stock at the stores'
  price, from the gear budget; with none in stock it waits;
- it expects to keep the weapon: the grade its level allows, that grade not running out within `futureGearLevels` levels, and no
  weapon on its shopping wish.

The stone is rolled by the server's `AugmentationData` (the same rolls and chances as a player's), and the augmentation id is stored
on the bot (`augWeapon` and `augId` in its counters) and goes when it wears another weapon. A Life Stone it can use, and the fee
gemstones it holds, are kept; other stones sell like loot. The cold fight model adds the augmentation's flat P.Atk, M.Atk, P.Def and
M.Def to the weapon and armor stats; its other stats (HP, MP, CP, regeneration, critical, accuracy, evasion, base stats) and its
active, passive and chance skills are not modeled. A live bot's real weapon carries the augmentation (applied when it goes live and
each step, read back when it cools). Decision log: "Augmented X with a Life Stone of level N: effect".
Not while it saves for a paid quest stop (a weapon it means to replace is not augmented), and never on a real player's character on
autopilot (the player's weapon keeps what the player gave it). The augmentation belongs to the class that wears the weapon: a new
subclass starts with none, and each class keeps its own over class switches and restarts.

## Quests

Living bots take the starter quests of levels 1 to 25, the way a new player does, for the adena and the items.

Since the side quest runner (`SideQuestChance`, `data/fight/side_quests.tsv`) walks every one of the 39 starter quests
step by step, the starter quest book drops each quest the runner has when the server starts and logs how many it kept
(none today). The book then only gives Miss Queen's coupons (below). A bot that finished a starter quest from the book
counts it as done for the runner too, so it is never taken twice; a book quest under way when the runner takes it over is
dropped on the bot's next town visit. The text below describes the book for quests the runner does not have.

Noob shot quests (0.5.14): a living bot below level 20 (not an autopilot row) with no class change, pet quest or other side quest under way takes an open quest that pays shots at once, with no `SideQuestChance` roll and no worth weighing: first one whose beginner shots (the book's `newbie="village"` / `newbie="weapon"` rewards, read at start before the book drops the quest) it has not had yet, then one whose plan pays no grade shots (item 1835 or 2509), then the rest by the weighed pick. The runner pays the beginner shots at the hand-in under the book's rule (a village quest while the bot has had fewer than 1 payout, a race weapon quest fewer than 2) and counts them on the bot. In the weighing, an item the bot uses itself is priced at its shop price, not its sale price: the no grade shot of its kind (beginner shots count as it) up to 3,000 (`SupplyPlanner.SOULSHOT_MAX_STOCK`), a healing potion up to its potion stock, a Scroll of Escape up to its escape stock; the rest and every other item stay at the sale price.

- **Which.** `data/quests.xml` lists 39 quests, written by hand from the server's quest scripts: the race weapon
  quests (101 to 108), the starter armor, shield and jewelry quests, the one-time adena quests and the repeatable
  ones paid per item. `tools/build_living_quests.py` places them in `data/quest_places.xml`: each start NPC's town,
  and each quest monster no zone lists, added to the nearest zone whose levels suit the quest. Those monsters only
  count for quests; they never change a zone's drops or its combat model. Re-run the tool after editing either file.
  Two monsters are too far from any zone: Kirunak, so bots never take Blood Fiend (164), and Dion Grizzly, so Hunting
  for Wild Beasts (341) drops only from its other three monsters.
- **Taking.** On a town visit, before shopping, a bot takes the quests the town's NPCs give at its level and race, up
  to `MaxActiveQuests` (3), only when one of the monsters it needs lives in a zone it can hunt. Gear rewards first,
  then the most adena. A quest done once is never taken again.
- **Progress.** Each cold hunting stretch rolls the quest items from its kills of the quest's monsters at the
  script's own chances (its share in a party). A hot bot's quests keep moving while it plays live: each live kill of
  a quest monster rolls the quest item at the same chances, it still takes and hands in quests on its town visits,
  and the live character collects the rewards. A quest hunt a live character cannot fight there is played cold, even
  with `HandoffAllHot` on. A zone where its quest monsters live is worth `QuestZoneBonusPercent` (25) more to it when it picks where to hunt.
- **Hand-in.** It hands a quest in on its next visit to that quest's town once it has everything, or for a quest paid
  per item once it has the script's hand-in amount. Rewards follow `Rates.ini` (`RateQuestReward*`) as for a player.
  Adena goes to its purse (the ledger's "Quest rewards" flow), potions, shots, arrows and Scrolls of Escape to its
  supplies, gear is worn when better, anything else goes to its bag and is sold in town. The newbie soulshots and
  spiritshots are paid under the script's limits (village quests before the first payout, weapon quests before the
  second). Quest experience can level it up.
- **Outgrown.** A quest it has outgrown is given up, except one paid per item, which it still hands in.
- **Saving.** The row's `quests` column holds the quests under way with their counts, the quests done once, and the
  newbie payouts, so all of it survives restarts. The module adds the column itself on start.
- **Seeing it.** `.livingpop <bot>` shows the quests under way, the decision log records take, ready and hand-in, and
  the snapshot has a `quests` field.
- **Settings.** `Quests`, `MaxActiveQuests`, `QuestZoneBonusPercent`, and `QuestExclude` (quest ids never taken).
- **Miss Queen's coupon weapons.** In the towns her script spawns her in (Talking Island, the Elven, Dark Elf, Orc
  and Dwarven villages, Gludin and Gludio), a bot of levels 6 to 25 gets her trainee coupon before its first class
  change and her traveler coupon after it, once each, as a player does. It takes the weapon of her list that suits
  its class (an Apprentice Adventurer's weapon, then a D grade Traveler's weapon), when that beats what it wears;
  otherwise it waits and asks again on a later visit. A bot that wears one of her weapons trades it back for a new
  coupon and takes another of the same list when that suits it better, after a class change for example. The coupons
  are listed in `data/quests.xml` (the tool checks the weapons against her multisell lists) and saved with the quests.
  Every weapon of her lists is allowed, the Traveler's Wand included, though the gear filter leaves out weapons of the ETC type.
- **Magic books.** The one-handed magic weapons of the ETC type (Tome of Blood, Divine Tome, Crucifix of Blessing and
  the like, about 40 of them) are gear bots wear too: healers and buffers buy them at the magic shops or pick them up,
  like any other weapon. Event and NPC items stay out, and so does a book nothing in the world gives.
- **Not yet.** No trips to another town only to hand in a quest, no delivery or talk quests, nothing above level 25.

## Striders (BotStriders)
A bot that took a hatchling in its pet quest (`PetQuestChance`) keeps it grown: at bot level 45 and a pet level of 55 it runs Q421 Little Wing's Big Adventure in the same pet slot (after a class change that is due).
- **Cold.** The quest is walked from `pet_quests.tsv`; on the last step `ColdLife.striderSwap` takes the Dragonflute from the row and gives the Dragon Bugle (flute id + 922), and marks Q421 done. The pet's level and experience stay as they were.
- **Hot.** The live character walks the same quest; at the end `HotColdHandoff.giveQuestReward` swaps the live flute for the bugle (with the hatchling put away) and marks it done only when the swap really happens. A missing live flute leaves it undone. Bugles ride with the character like flutes and collars.
- **Switch.** `BotStriders` in `config/module.ini` (default `True`): off, no bot starts Q421. Needs `PetQuestChance` above 0.
- **Shortcuts.** The strider is no fighting pet in the cold model; a bot holding both a collar and a bugle syncs the collar (one pet slot); a bugle given while a non-pet servitor is out gets no level or pets row.

## Mounts (BotMounts)
- **Cold.** A bot with a Dragon Bugle and a strider of level 55 or more travels its walks outside a fight (to a town, to a zone) at the strider's speed (150 to 170, halved when the strider is 10 or more levels over its rider) when that beats walking; the decision log says "rides its strider". After its shopping it tops Food for Strider up to 10.
- **Hot.** The live character calls its strider (a cast), mounts it and moves at the mount speed on the same legs. It dismounts before any town, stop or fight (asked every tick until it is off), the weapon and shield come back, and the bag review and gear capture are skipped while it rides.
- **Switch.** `BotMounts` in `config/module.ini` (default `True`); off, no bot rides or buys strider food.
- **Shortcuts.** The route and teleport choices and town errands still estimate at walking speed; a hungry strider's halved speed is not modeled cold (hot checks hunger when it mounts); the food stock is a fixed 10.

## Wyverns (BotWyvern)
- **Who.** The leader of a clan that owns a castle, holding a Dragon Bugle with a level 55 strider and 25 B-grade crystals, on a trip on foot from its castle town while the castle lets a wyvern out (no siege, not the Dusk seal of strife). The dice say so on 15% of such trips.
- **Cold.** The 25 crystals are paid up front from the row and the leg runs at the wyvern's speed (250). If the lord goes hot mid-flight the fee is given back.
- **Hot.** The live lord rides its strider to the Wyvern Manager of its castle, rents the wyvern through the script's own rent (the script takes the crystals from the live bag, read back at capture), flies to the end of the leg and lands (asked every tick until it is down). A refusal, a missing manager or a timeout drops the trip with nothing paid; a lord in the air lands before it cools.
- **Switch.** `BotWyvern` in `config/module.ini` (default `True`); off, no lord rents a wyvern and none keeps crystals for one. It needs a strider (`BotStriders`) but not `BotMounts`.
- **Shortcuts.** The 15% chance is flat, not shaped by the lord's purse or mood.

## Real bot parties

- **Who.** A bot that wants a group (healers always, others by the level chance of `ColdParty`, or once hunting alone
  is a loss, for example after too many deaths) looks for free bots hunting the same zone within
  `RealPartyLevelRange` (5) levels. It joins a party with room, or forms one of 2 to `RealPartyMaxSize` (9). The size
  also follows the lowest member's level: at most 3 below level 20, 5 from 20, 7 from 40, 9 from 52 (a bigger party
  from before sheds its highest members). Crowded newbie grounds send nobody looking for a party: from level 5 the bots
  spill to the fields around, and a party there does not hold that move back. No roles are needed. Bots in a player's
  party, raiding, travelling or on an errand are not free. Most bots stay solo.
- **Level floor.** Below `RealPartyMinLevel` (15) a bot never parties with other bots: it forms or joins no bot party,
  live or cold, gets no imagined party, and a bot party formed below it breaks up at the next party pass. A party that
  young levels no faster than hunting alone. A real player can still invite it, and it still answers a player's room
  or whisper. 1 lets bots of any level group again.
- **Sharing.** Cold, the party kills at its members' own kill rates added up (capped by the zone's respawns). Each
  kill's experience is shared by the server's party rules: the bonus for the member count, split by level squared.
  Each drop is shared by the member count. A member's deaths are its own rate spread over the members, lower by
  `PartyHealCoverage` with a healer among them; without a healer each member drinks its share of the potions.
- **Errands.** Routine town errands (a gear upgrade, skills, a full bag, a soulshot top-up, the Merchant's business)
  wait while in a party, and the decision log says so. Running out of potions or arrows, the class change and a zone
  it is too low for still win: the member leaves the party and goes.
- **Leaving.** A member also leaves after its rolled stay (`RealPartyStayMinMinutes` to `RealPartyStayMaxMinutes`,
  60 to 180), after `RealPartyMaxDeaths` (2) deaths in the party, when the levels drift further apart than the range,
  or when it moves to another zone. A party of one breaks up.
- **Mixed parties (`HotPartyPulls`).** Cold: the party pass lets a free cold hunter join a party that has a live member
  (not a player's party), at most 2 a pass and within the live cap; the bot is marked as called. Hot: a called bot waits up
  to 60 s for a live member standing out of a fight, then goes hot beside it (else at its cold spot) and fights with the
  party; the party's cold and hot members go cool together as before. `False` closes a party with a live member to cold
  bots again. Shortcuts: the 2 pulls a pass is fixed, the spot is the first calm live member with no terrain check.
- **Nobody to party with.** A bot that wants a group and finds nobody keeps the imagined party described under
  `ColdParty`, and its decision log says "Wanted a party but no free bot ... so it hunts in an imagined party".
- **Live.** The members go hot and cool together. Their characters form a real game party (random loot) and the game
  itself shares exp and loot. The leader hunts with its own hunter logic; every other member is run by the same party AI
  as a player's recruits (`PhantomPartyManager`), with the leader as its owner: it follows the leader and assists its
  target, healers and buffers heal (fast heal below the critical mark, group heal when three are hurt), Recharge
  casters below 45% MP, cleanse, resurrect a fallen member (the corpse is kept up to 60 s before it stands up in
  town) and keep the party buffed one buff per tick, every cast paid with its own MP. Supports do not swing, except
  the Warcryer line. The tank taunts (1.5 s floor, 6 s refresh) and pops Ultimate Defense below 30% HP; nukers sleep or
  root a loose add (15 s apart). MP floors are the party AI's: fighters 10%, archers park their skills at 30% and resume
  at 55%, casters stop at 20% and rest. Members sit down with a sitting leader and rest to full; the leader starts no
  new pull while a member is below 60% HP or 30% MP (then waits for 85% HP and full MP, at most 5 minutes) or is
  farther than 900 (at most 60 s), as an autopilot leader does. Members pick up the drops as recruits do. No chat: no
  player is in the party to hear it. As in a player's party, buffs are not kept up while a raid boss is engaged. The
  party AI lets go of a member the moment it or its leader leaves the party or goes off on its own errand (town,
  travel), and the member goes back to its own hunt. A live bot in a bot party answers a player's invite with "already
  in a pt". The party is saved in the row's `party` column, so it survives restarts. A member is taken over only once it
  is within 2000 of its leader (closer than the party AI's catch-up teleport, so it never gets a free teleport to the
  leader); farther away it walks in on its own. A held member takes no whispered orders. It rolls its potions on to the
  next kind it carries, and every crystal and reagent it uses is its own (main's crystal rules). While held it does not
  feed or call its pet and does not read a Scroll: Recovery; both resume once the party AI lets it go.
- **Off.** `RealParties = False` turns real parties off; the imagined party stays as it was.
- **On 4.0 (`ColdModel = 4`).** A party whose members are all cold and hunting the same zone spends its span together on real
  monsters (`ColdParty`), settled from the members' own matchup tables. The tank holds the monster; its area skills hit every
  member. Healers heal the most hurt (the tank first), cure damage over time, top members up between fights and raise the fallen
  (each cast paid). When the tank falls the next tank, else the sturdiest fighter, takes the monster. Members pull packs on their
  pack verdict, buff each other (the giver pays), keep their self buffs and servitors up (MP, items, crystals paid). Experience goes
  by the server's party rules, a quest drop to one member on that quest step, drops to a random living member, adena is split. The
  party rests together. Each member's own time is evened out over spans. A party with a member hot, away or in another zone stays
  on the kill-rate sharing above. The limits are listed in `ColdParty`'s class comment.

## Party rooms (PartyRooms)
- **Hot.** A live bot with no party that wants one stands in the server's party matching waiting list (a player invites it by name). A live bot that leads a party with seats open keeps a real party room; a player who joins it gets the stock party invite from the bot. Rules in `PartyRoomRules`, window calls in `BotPartyRooms`, run from the hot sync. A room stays open through a short break (4 passes), closes for a dead leader, and the bot leaves the window when it cools.
- **Cold.** Nothing: a cold bot is not a character in the world, so it cannot be listed. It becomes listed when it goes hot.
- **Switch.** `PartyRooms` in `config/module.ini` (default `True`). Off: the sync takes every live bot out of the window and closes its room.
- **Shortcuts.** A joiner is asked once per room, not again after a decline; cold bots are not in the window.

## Crafters, crystals and goals

Switch `CraftersStayHot` (True). On: a non-Sateya crafter on a break (AFK or resting in town) with no craft errand, gear order or party is a live character, so a player can use its manufacture store (`ManufactureStores`); the errand check runs once a minute while it is cold; once it is live it stays live until its break ends, even if an errand or order turns up meanwhile (the store a player is using is not closed under them), and the order waits for the break to end. Off, or with `PrivateStores` or `ManufactureStores` off (no store could open, so a live slot would be held for nothing): it is cold whenever it is not hunting or walking to its zone. Hunting and walking crafters are live either way; cold crafters do the same errands and trips on the model, so cold and live play the same trade.

- **Every crafter.** Every Artisan, Warsmith and Maestro bot crafts at its own level, not only Sateya. Each picks a
  trade for life from its id: shots only, gear only, or both (`CrafterTrades`, weights, default even). Sateya always
  makes both. Shot crafters count the shots on sale plus the ones other crafters are still making or carrying, so
  they do not all fill the same demand; their shots sell in Sateya's shot shops. Gear crafters take hunters' orders
  one crafter an order, one craft at a time; a real player's request stays with Sateya. The monitor shows the trade.
- **Crystallizing.** A crafter breaks gear down at the grades its Crystallize skill allows (Artisan D from 20,
  Warsmith and Maestro C 40, B 52, A 60, S 70). On a town visit it crystallizes the loot pieces whose crystals are
  worth more than the piece sold as it is (the trader price, or the vendor price when the trader takes no more), and
  the outgrown pieces it takes off for better ones. Never the pieces of the high end sets of each grade
  (`CrystallizeProtectedSets`: Brigandine, Manticore, Elven Mithril; Full Plate, Drake, Divine, Karmian, Plated
  Leather; Blue Wolf, Doom; Majestic, Nightmare; the three S sets), gear it keeps for itself, an order's materials,
  or wanted items. It keeps `CrafterCrystalKeep` (500) crystals of each grade it can use and sells the rest. By the
  game's prices crystals are worth about 20% more than the piece at every grade, so the protected list is what keeps
  the sets on the market. A crafter never buys a piece to crystallize it, so there is no buy and break loop.
- **Own crystals in crafts.** A crafter's own crystals go into its shots and gear first and cost it nothing; the
  decision log says how many. With `CrystalFallback = True` the crystals it lacks for shots are still bought at the
  fixed production price; with `False`, shots are made only from crystals crafters made themselves.
- **Farming for a goal.** A hunter short of the adena for the gear it wants (or its next grade's piece) compares the
  zone it levels best in with the zone that pays it the most adena an hour: its drops and, for a spoiler, its spoils
  at their sale value. When farming gets it there `FarmFasterBy` (1.5) times sooner and the goal is at least
  `FarmMinHours` (1) away, it farms there until it can buy, then goes back to leveling. It never farms a zone where it
  loses experience. `FarmForGoals = False` turns it off. The monitor row shows `saving`, `savingGap` and `farming`.
- **Adena in the zone choice (Cold sim 4.0).** A bot picks where to hunt by experience and adena an hour together,
  weighed by its greed trait. The 4.0 judge works out the adena an hour from the same fights it judges experience by:
  each monster's adena and drops (spoils too, for a spoiler) at their sale value, by the server's rates and level gap
  rules, times its kills of that monster. A Seven Signs member's seal stones count as the Ancient Adena they trade for,
  sold (a red stone is 55 adena at `AncientAdenaPrice = 11`). Each figure is measured against the best the bot could get
  in any zone it may enter, then mixed: adena gets `ZoneMoneyWeight` (0.6) x greed / 100 of the weight. A zone where it
  loses experience is never picked for its adena, and an unsafe zone's adena is cut by its deaths as its experience is.
  Farming for a goal uses this adena figure too (also with `ZoneMoneyWeight = 0`, which makes the zone choice itself
  experience only). With gear kept per slot, weapon and armor drops are left out of it, as they are of the hunting
  income; with `DropIncome = False` it is 0.
- **Saving for the next grade.** `GradeSaveLevels` (0 = off, the default) levels before its next grade (20, 40, 52,
  61, 76) a hunter holds back the price of the first piece it will want at that grade, and buys no other gear with it.
  Off, it keeps upgrading within its grade with what it can afford.
- **Leaving a zone that went bad.** Mid-hunt, a bot leaves a zone that still fits its level when it died there not
  long ago, it is crowded (a quarter over the zone limit), it loses experience there, or another zone it can reach
  pays it far better (under 70% of the best). The planner says which (priority 45, below town errands). In a party
  the move waits for a break.
- **Wanted list.** A gear crafter that lacks materials or the recipe for a piece a hunter wishes for posts a want in
  its town (`WantedList`). A hunter on its own with no goal of its own takes it up and hunts the zone that fits it and
  drops the most of it. The town traders take wanted items past their usual cap, and what they buy fills the want.
  As many hunters chase a want as it takes to bring it in within `WantedTargetHours` (4) at their pace, up to
  `WantedMaxChasers` (5): 600 Varnish gets several, 3 Animal Bones one. A want runs out about twice its expected time
  after its first hunter (at most `WantedMaxHours`, 24, also when nobody can chase it) and is not posted again for
  that long. Wants are kept in memory; after a restart the crafters post again what they still lack.
- **Dual swords and unsealing.** A dual wielder has a blacksmith make its dual sword, as a player does: the server's own
  exchange of two swords (the town blacksmiths' D to B lists, the Blacksmith of Mammon's A and S ones). When the gear
  planner takes a dual over what the shops sell, the bot uses a sword from its bag, buys the other in town (or, with
  GearTrade on, from another player), or orders one a bot crafter makes and keeps it in its bag until it has both. The
  exchange's crystals come from its bag, then the town's stock, else it waits; it pays the exchange's adena, and at
  Mammon his Ancient Adena (in the ledger as `Dual swords made by Mammon`). The castle-only Dualsword Craft Stamp is a
  500,000 adena fee until bots holding castles sell it (shortcut), and the blacksmith (and Mammon, only while he is
  spawned and talks to the bot under the Seven Signs rules) is taken to be in any town it shops in (shortcut: whether it
  could reach Mammon's dungeon is not checked for a dual, as it is for unsealing). Under the
  rule that a dual wielder carries a sword and shield until level 40 and wears shadow C and B weapons from 40, a dual is
  made in practice only at A and S grade. A sealed A or S piece it wears (crafted ones come sealed, without the set
  bonus) is unsealed like one in its bag, at the Blacksmith of Mammon (below), only into a piece it would put on in its
  place (never into gloves or boots of another armor type, which would leave the slot empty): it is taken off for the
  exchange and the unsealed piece put on. It is ranked against bag pieces by what the unsealed piece adds to the slot as
  it stands (nothing for the same stats, more when it completes the set), and the budget test applies to it. A worn piece
  that adds nothing is left sealed (sealed Majestic gauntlets under a Dark Crystal chest spend no Ancient Adena), unless it
  is of the worn chest's set or is that chest, as when a sealed set is unsealed piece by piece (it counts as an upgrade then,
  for the set bonus, once the chest is unsealed or its own unsealing comes first: the gloves of a sealed chest that stays
  sealed are not unsealed). A bot keeps Ancient Adena only for what it would actually have Mammon do: the unsealings he would do
  for it (while it could reach him) and the Mammon dual (1,757,700 Ancient Adena and up) when, as if it held the Ancient
  Adena, the dual planner would pick it on a town visit over the town's shop weapons and the duals a town blacksmith makes
  for it (the same pick and the same budget as the real exchange, each dual planned as a wish: its bag, the town, a
  crafter's ready sword, else a sword a bot crafter makes, which the wish orders once it holds the Ancient Adena; a town
  blacksmith's dual counts only while the town's stock holds the crystals it needs, as the stock's price stays when it runs
  out), each at most its cost. The budget may stretch to what it saves up for a wished piece
  once its hunting has an income figure; without one, only what it can pay now. The unsealings come first: a dual made in
  town before the trip to him only spends the Ancient Adena above the unsealings' share. The rest sells like loot.
  A real player's character on autopilot never does any of this.
- **Recipe goals.** The server posts the recipes a grade needs as wants of its own (`RecipeGoals`, from
  `data/recipe_goals.tsv`, regenerated by `tools/gear_data/recipes.py`): shot recipes first, then the best armor
  Giran does not sell, the best weapons and the dual-sword parts, then the weaker weapons. A goal goes up every 10
  minutes once `RecipeGoalMinBots` (3) bots are within `RecipeGoalLeadLevels` (5) of its grade or in it, and comes down
  once a crafter knows the recipe, a town's stock holds one, or (for a weapon) a better one of its type and grade is
  held. A hunter saving up may chase these (not when it farms adena). The raid director raids a boss whose loot holds
  a wanted item first. A recipe wanted for itself (a goal, or a shot recipe the shot crafter lacks) gets at least
  `RecipeGoalMinChasers` (3) hunters, since the usual count gives one recipe a single hunter (FPC-468).
- **Live bots.** A living bot hunting in the world leaves monsters more than 5 levels above it and ones farther than
  3000 from the spot it hunts alone, and takes monsters more than 8 levels below it only when nothing closer to its
  level is there.

## Baby pets (BabyPetShare)
Of the fighters that want a pet (`PetQuestChance`), `BabyPetShare` percent (25 by default) take a baby pet instead of a wolf or hatchling. Mystics and summoners never do: they have heals or servitors of their own. The pet and which of the three is fixed per bot, from its id.
- **Cold.** From level 26 the bot walks Help the Uncle (Buffalo), Help the Sister (Cougar) or Help the Son (Kookaburra) from `pet_quests.tsv` (each cut to its pet manager's exchange) and gets the Panpipe, Chime or Ocarina (6648 to 6650). It buys Baby Spice. In the cold fight model the pet heals its owner as `BabyPet.CastTask` does (Greater Heal Trick under 15% HP on 75% of its thinks, Heal Trick under 80% on 25%, every 2 s, from the pet's own MP, falling back to the one heal it knows).
- **Hot.** The live character summons a real baby pet, which heals with the server's own AI. The items ride with the character like the other pet items.
- **Switch.** `BabyPetShare` in `config/module.ini`: `0` turns baby pets off for both (no bot takes the quest); a bot already holding one keeps it. There is no separate on/off key.
- **Shortcuts.** The pet's MP resets each cold fight and does not regenerate inside one, and it casts no buff (only the two heals); the heal is applied through the shared dummy body's status, so cold heals slightly stronger than hot.

## Removing bots

The l2admin monitor can delete one bot, the ticked bots, or reduce the population to a number (it picks random bots
and lists them first). It cannot reach the server, so it writes `LivingPopulation-requests.json` next to the
snapshot (`log/` by default):

```json
{"remove":[{"id":12,"name":"Aerin"}],"populationSize":40}
```

The module reads and deletes the file at start and on every resolver tick: it first moves it to
`LivingPopulation-requests.json.processing` in one step and reads that, so a request the monitor writes meanwhile goes to a
new file and is read on the next tick (a `.processing` file left by a stop is read first, at start too). The monitor never
writes over a request file it cannot read; it says so and sends nothing. A bot near a player is cooled first; then
its row, its character and everything the character owns are deleted for good. A bot is only removed when its id
and name both match, and only characters on the `living_population` account are deleted. `populationSize` lowers
the target for this run so waves do not refill the gap; l2admin also writes it to `PopulationSize` so a restart
keeps it.

A custom bot (below) is never removed this way: the `remove` list skips it (logged) and the monitor leaves it out of
Reduce; switch its design off instead. A population reset removes custom bots with the rest and switches their designs off.
The same file carries the control panel's custom bot requests (`"custom":[{"op":"save"|"on"|"off"|"delete", ...}]`).

## Own names and clan titles

Two plain text files in this module's `config/` folder let the host name living bots and give clan members titles. The server
writes each one with only its comment lines when it is missing; patches never ship them, so the host's lists stay theirs. One
entry a line; blank lines and lines starting with `#` are skipped, and a repeated entry counts once. Edits are read while the
server runs.

- **`names.txt`.** A new living bot takes a free name from this list, picked at random, before any generated name. A name is
  skipped when it is longer than 16 characters, has a space or a symbol, breaks the character name rules (`CnameTemplate`,
  `ForbiddenNames`, fake player names), or a character already has it; skipped names are logged once. When the list is empty or
  used up, names come from the syllable generator as before. Bots already born keep their names (a population reset gives the
  list to the new population).
- **`titles.txt`.** Every living bot in a living clan of level 3 or higher (the level a clan needs to give titles) that wears no
  title takes one from this list, picked at random, on the clan pass (`ClanPassMinutes`). A worn title is never changed, and a bot
  that leaves its clan loses its title, as any member does. Titles longer than 16 characters are skipped. An empty list gives no
  titles.

## Custom bots

Living Population bots designed by hand: a GM, the control panel's **Custom bots** page, or (when the host allows it) a player on
the Community Board. A design is: name (1-16 letters or digits, the Friends form's rule, and the server's character name rules
as character creation checks them: `ForbiddenNames`, fake player names, `CnameTemplate`; unique against every character, bot and
design; the server's own bot names are kept), race, sex, look (face 0-2, hair style 0-4 for a male or 0-6 for a female, hair color 0-3:
character creation's ranges), class path (its final class, a third class on its race's line; the base class is the root of that class), playstyle
(the bot's greed, 0-100: how much it weighs adena against experience when it picks a zone; default 50), home town (where it is
born; empty is its race's starting village) and starting level (1-80, default 1). The designs are kept in one file the module
owns, `LivingPopulation-custombots.txt` next to the snapshot file (`game/log/` by default), tab separated, one design a line.
Every place a design is made goes through the same code (`LivingPopulationManager.customAction`, rules in `CustomBots`).

- **Where.** GM: `.livingpop create name=<name> class=<final class id or name> [sex=m|f face=0-2 hair=0-4 (m) or 0-6 (f) color=0-3 greed=0-100
  town=<town> level=1-80]` (an underscore stands for a space: `class=Phoenix_Knight town=Town_of_Giran`, `town=Starting_village`
  for the race's village), `.livingpop edit <name> key=value ...`, `.livingpop list`, `.livingpop on|off|delete <name>`. Control
  panel: Living Population, Custom bots (list, form, switch on or off, edit, delete); it writes the request file and the module
  answers in the page's log on its next tick. Board: `CustomBotsBoard = True` adds a **Custom bots** tab where a player makes and
  manages their own designs, at most `CustomBotsPerAccount` (default 2) an account; GMs and the panel have no limit.
- **Import and export (control panel).** The Designs box of the Custom bots page has **Import bots**, **Export bots**,
  **Example file** and **?** (the field guide). A file is a JSON list of bots (or `{"bots": [...]}`), one object each with the
  fields `name`, `class` (final class name or id), `sex` (m/f), `face`, `hair`, `color`, `greed`, `town`, `level` and `on`
  (switch it on after saving), or a text file with one bot a line in the GM command's `key=value` form; lines starting with `#`
  are skipped. Example: `[{"name":"Halvard","class":"Phoenix Knight","sex":"m","hair":3,"level":20,"on":true}]`. At most 200
  bots a file. The page checks every row by the form's rules and shows a preview (bad rows marked and skipped), then sends the
  good rows in one request. A name that is already a design changes that design (fields left out keep their values). The server
  applies them in order by its own rules and logs one line per bot, named; the page log keeps the last 200. Export saves the
  designs in the same format.
- **Birth.** A new design is saved switched off; switched on, it waits for a slot. Custom bots count toward `PopulationSize`:
  each switched-on design takes the place of a random bot (the lowest level cold random bot outside clans and raids is removed to
  make room), never on top of the size. When more designs are on than the size leaves room for (after the Merchant and the named
  bots), the extras wait in line, first switched on first born, and are born as slots open. A lowered size removes no bot, as
  before. A design whose name a character took meanwhile waits ("waiting: a character has the name", shown in the panel) without
  holding a slot, so the next design in line is born; it is tried again once the name is free or the design is renamed. A level 1
  bot with a home town arrives in that town, does its errands and picks its first zone from there (with no home town it starts in
  its race's newbie grounds, as any newborn). Above level 1 the bot is phased to its starting level by the phase snapshot step (all or nothing): its class on its own
  path for that level, its class change quests recorded as done, the skills of that level and the SP for the skills it learns next, the best gear of the grade `LivingGear.allowedGrade` gives that level (the gear rules' top pick for every slot its class and role wear, with an open purse: the weapon that fits its class, the armor table's first set for its role and the best jewelry, as a phase band's set), supplies, a zone
  picked from its home town, and `CustomBotStartAdena` adena (default 10,000,000, the same at every starting level), all booked in the ledger as admin grants. The `PhaseFile` population works
  exactly as before and never phases a custom bot.
- **Life.** It dies and comes back like any bot and never retires. Its class changes follow its design's path, cold and hot
  (`ClassPath.setCustomPath`). The 30% catch-up experience bonus stays only with the three named bots.
- **Hot.** Its character is made with the design's sex and look the first time it goes live (or a clan needs its character).
- **Edits.** Name, look, playstyle and home town can change any time. A name, look or playstyle edit to a born bot waits until the
  bot is cold (never while it is live), then the row and its character are renamed together, the character's face and hair are
  written, and its greed is set. A player who takes the new name first keeps it, and the design goes back to the bot's name.
  A home town edit to a born bot moves it: once it is cold and hunting alone or resting (not in a raid, siege, party or trip) it
  takes the gatekeeper's way to the new town at no cost, does its errands there and picks its next zone from there, as after any
  town visit. A live bot keeps the move waiting until it cools, so it comes back live in its new town. The panel shows "alive,
  moving home" until then. The waiting edit and move are kept in the file, so a restart does not lose them.
  Race, sex and class path lock once the bot is born. The starting level only counts at birth: an edit keeps the living bot's
  level (the panel and board say so).
- **Off, delete, reset.** Switching a design off, or deleting it, removes its bot (row, character and everything it owns); switched
  on again, it is born anew at its starting level. A deleted design stays in the file as "being deleted" until its bot is gone, so a
  restart in between still removes the bot. A population reset switches every design off (kept) until someone switches each
  back on; custom bot requests in the same request file as a reset are applied first, so the reset wins.
- **Restart.** A design whose file was not saved after its bot was born (the server stopped in between) takes back the bot of its
  name, race and base class at the next tick. A file line that cannot be read is skipped and the file as it was is kept as
  `LivingPopulation-custombots.txt.bad`; if the file cannot be read at all, nothing is saved over it and designs cannot be changed
  until it can.
- **Home town pull.** A bot whose design names a home town (not the starting village) goes home for its town visits (shopping,
  resting, selling, its class master if the town has one) when it can afford the way from where it stands: a walk when home is that
  close on the same land, or a Scroll of Escape to the nearest town and the gatekeepers from there (the fee out of the adena it holds
  above its reserve, booked as a teleport). Otherwise, and after a death, it goes to the nearest town as every bot does. Its next zone
  is picked from the town it is in (`ColdLife.homeVisit`, cold and hot).

## Giving items to bots (`GiveItems`, GM tool)

The same requests file takes a `give` list, and the l2admin Living Population tab writes it ("Give item" in a bot's
detail panel):

```json
{"give":[{"id":"gk3x9a1","bot":12,"name":"Aerin","kind":"EQUIP","slot":"WEAPON","item":68,"count":1,"force":false}]}
```

`kind` is `EQUIP` (with `slot`: `WEAPON SHIELD HEAD CHEST LEGS GLOVES FEET NECK EAR1 EAR2 RING1 RING2`), `SUPPLY`
(potions, shots, Scrolls of Escape, arrows), `ADENA`, `RECIPE` or `BAG` (live bots only). The id and name must match a
bot, the item must exist, and the count must be 1 to 1,000,000 (adena up to 2,000,000,000, unstackable bag items up to
20; with `MultipleItemDrop` off an unstackable bag item is one at a time, and a stack never passes 2,147,483,647);
anything malformed is answered "refused" and never throws. Unless `force` is set, the item must be one the bot can use
(the bot's own fit, as its shopping uses it: class weapon types and the armor type of the set it wears; the grade for its
level; no hero weapon, and a hero keeps its hero weapon; legal shots and arrows); a two-handed weapon removes the shield
and a full-body chest removes the legs piece, and a shield under a two-hander is refused even when forced. `force`
never lifts the server's own facts: gear that does not show right on every race (`GearCatalog.wearable`), cursed
weapons, and any weapon for a bot that bears a cursed weapon. Requests wait in the file while the server is off. The
server takes the requests file whole (an atomic move to `LivingPopulation-requests.json.processing`, read and deleted;
one left by a stop is read first), so a file the monitor writes meanwhile is a new one. Gifts run after the removals and
the reset of the same file, and their errors never stop those. A request id seen twice is applied once and answered
again. Answers go to `LivingPopulation-give-results.json` (the last 400, two full files: `id`, `status` ok or
refused, `message`, `at`).

`enchant` (optional whole number, default 0) puts an enchant level on gear: only a weapon, armor piece, shield or jewelry that
the game can enchant, given to an equip slot or to a live bot's bag (one item). It must be 0 to the server's highest enchant for a
gift (`maxEnchant` in the snapshot's give object and in the item catalog's header, so the panel knows it with the server off): the highest `maxEnchant` of the scrolls in `EnchantItemData.xml`, held
under the `EnchantItemGroups.xml` limits while `OverEnchantProtection` is on (which would delete a piece above them); above
that, or on anything else, it is refused and nothing changes. A simulated bot's worn piece gets the level through the same per-item
enchant record its own Enchanting uses, and what it replaces keeps its own in the bag; a live bot's item gets it before it is
equipped or bagged. The answer and the decision log say "+N X" and what it is worth. An enchanted gift is valued as its
reference price plus the expected cost to enchant it from +0 (`EnchantValue`, from the server's own data: the scrolls' prices in
`EnchantItemData.xml`, the `EnchantItemGroups.xml` chances, the crystals a failed scroll gives back), once with normal scrolls
(a failure destroys the piece and starts over) and once with blessed scrolls from +4 on risky steps (a failure resets to +0, the piece
stays); a path that can never finish falls back to the base value, and the answer says so. The ledger books half the cheaper of the two
(the half rule gifts use); +0 gifts are booked as before. A simulated bot's bag keeps it as a spare of that one copy (BotSpares), so the bot's own wear puts it on at that level.

- **Simulated bots** are changed in their rows (gear, supplies, adena, recipes, bag) on the resolver thread. A bag gift
  goes into its bag as a plain bag item (BotItems, as its live character's pick-ups go in; refused when the server keeps
  no simulated items; a potion, shot, arrow or Scroll of Escape goes to its supply counts instead, as the supply slots do), with the live bag's refusals (a cursed weapon never, a hero weapon only for a hero with
  show everything, at most 20 of an item that does not stack); gear is weighed at once by its town visit's look at its
  bag (wearSaved): it goes on when it beats what it wears. Adena stops at the purse limit (2,147,483,647), and potions (per kind), Scrolls
  of Escape, shots, arrows and stackable bag items at one stack (2,147,483,647, what its live character can hold); the answer gives the
  amount that went in. A piece a gift replaces (with a two-handed weapon the shield, with a full-body chest the legs)
  goes to the bot's bag and keeps its enchant and augmentation there (BotSpares), as the bots' own swaps do.
- **Gear put on a slot** (live and simulated) is plain gear: the bot's own gear rules (shopping, its look at its bag) may
  swap it later, as any piece it wears.
- **Live bots** are changed on their character, on the handoff's game-thread executor (where the bot's own gear changes
  run, under the same bot lock; a shutdown waits for it). Gear goes on by the game's own equip after its equip rules are
  checked: nothing is taken off before that, the piece in the chosen earring or ring slot is taken off first (the game
  fills the left one first otherwise, so the piece may sit in the other slot of the pair, which counts as worn). What
  the new piece displaced stays in the character's bag, the same items with their enchant and augmentation, and reaches
  the row's bag at the bot's next look at its bag, as its own swaps do. If the game still does not put it on, the new
  piece is destroyed and the same old pieces go back on.
  The row mirrors what the character wears. Gear is refused while the bot is fishing or riding (its weapon and shield
  are in the bag then and come back on when it stops); give again in a moment. Supplies and bag items go to the
  inventory; the bag never takes a cursed weapon, and a hero weapon only for a hero with show everything. A bag item is a
  plain item the bot sells or uses as usual; gear it weighs at once by its own periodic bag look (wearPickedUp; in a fight or
  dead, at the next one). Adena is what the character's
  purse took (`MaxAdena`).
- **A bot switching** between live and simulated (going live, or cooling) gets the gift once it has settled: it waits
  up to 30 seconds and then goes to the row or the character, whichever is the bot's truth by then (a cooldown that
  fails keeps the character live, and a row gift would be written over by it), else it is answered "give again in a
  moment". A gift the character already took is in the capture a cool makes, which waits for it.
- **Economy ledger:** adena gifts (the amount actually added) are booked as `ADMIN_GRANTS` ("Given by admin tools"),
  items at their NPC vendor value as `ADMIN_ITEMS`, cold and hot; the Market view lists both. A live adena gift
  raises the row's purse too, so the next capture neither counts it as live play nor takes a clan tithe from it.
- **Recipes** teach: a live bot learns through the stock recipe book (dwarven or common skill level, book size,
  already known are refused as the game would); a simulated bot gets it in the crafting model, which knows the shot
  recipes and the wearable D+ gear recipes only, other recipes are refused with the reason. A recipe a live bot learns
  is copied into its simulated row so it keeps it when it cools.
- **Snapshot and catalog:** only bots the monitor asks about get a `give` object in `LivingPopulation.json`: the
  requests file's `describe` list (`[{"id":12,"name":"Aerin"}]`, written when the picker opens) or a gift names them,
  for 15 minutes, at most 20 bots (the oldest ask goes first), so a big population's snapshot does not grow. The object
  holds the worn piece per slot, the shot item and count, the known recipe item ids, and the server's own verdict on what
  the bot may take: `legal` (gear item ids per kind: `WEAPON SHIELD HEAD CHEST LEGS GLOVES FEET NECK EAR RING`, by the
  same rules that apply the gift), `supplies` and `recipeLegal`. The picker keeps no rules of its own. At start the module writes
  `LivingPopulation-itemcatalog.json` (every item with grade, kind, and for recipes what they make, dwarven or
  common, level, success rate).
- `GiveItems` in `module.ini` (default `True`) turns the whole tool off; requests are then answered "refused".

## Test gear for everyone (`TestGearAll`, testing only)

Off, Auto or a grade. Every living bot wears a held test
set (see the test-gear module's MODULE.md) with shots and arrows of its grade; with Auto it is dressed again at each
new grade, and real players get their new grade's set when they level into it.

## Phase snapshots (`PhaseFile`, testing)

Starts a fresh population already at a chosen point of the game instead of everyone at level 1, to test mid-game features without simulating weeks. `PhaseFile` in `module.ini` is the name of a plain text file in this config folder (empty is off; `config/phase-example.txt` is a ready one). One band a line:

```
15% level 40-52 grade C
60% level 20-39 grade D
25% level 1-19 grade NG
adena per level 2000
```

The shares add up to 100 at most (the rest are ordinary level 1 newborns). A wrong line (not a band, unknown grade, levels outside 1 to the maximum, a grade the lowest level cannot wear, shares over 100) is logged in plain words with its line number, and then no phase is applied at all.

Only a population that begins empty in this run is phased, never a bot that already exists (reset the bots first). Only the first fill is phased: the waves up to the first time the population reaches its target size (`PopulationTarget`); newborns that replace retired bots later are ordinary level 1 bots. After a restart in the middle of the waves the rest are level 1. The phase file is read once per seeding, not at every wave. A population reset from the monitor ends the current seeding, so the file is read again (edit it before the reset takes effect) and the emptied population is phased afresh. The Merchant (Sateya) keeps her own start.

Each newborn gets, from the id it is born with and `SimSeed` (0 when it is off), so the same ids and seed always give the same result:
- a band by the shares, and a level in the band (the exp of that level, nothing into the next);
- its class advanced along its settled class path to what that level allows (named bots keep their fixed paths);
- its class change quests (first, second and third class, the lists in quest_classes.tsv) recorded as done, as if it had walked them, so anything that reads its quest history sees them; Noblesse and subclass quests stay not done;
- the skills of its class a bot of that level could have learned (as the starting skills of a row from before skills were tracked), and the SP that buys the skills its trainer teaches next: those its class opens at the next level that opens any (when its class opens nothing more, the class it changes into next), so it learns them when it gets there;
- the gear a bot would want at that grade for its role, picked by the gear rules with an open purse (the armor table's first set for its role, the best weapon, shield and jewelry of that grade), not a GM-shop set;
- supplies by the supply rules' own stock targets (potions for its class, shots of its weapon's grade and arrows for a bow, Scrolls of Escape), and `adena per level` times its level;
- a zone from the zone chooser for its level and race, counting the bots already there.

The step is all or nothing: if any part of it fails (class, skills, gear, supplies, zone), the bot gets back the level 1 row it was born with and the failure is logged. The adena (`adena per level`) is booked in the economy ledger as `Given by admin tools (gifts, starting levels)` (money in, new to the server), and the gear, shots, arrows, potions and Scrolls of Escape it is given as `Items given by admin tools (gifts, starting levels)` at the Market view's value (half the reference price, what an NPC vendor pays), the same as the give-items tool.

It is all written to the bot's row, so a phased bot that goes hot is the same character: its level, class, skills, gear and supplies come from the row.

Shortcuts (logged once at the first phased bot): the zone is picked by level fit, without the zone-worth scorer (no hunting span has run yet); no quest progress beyond the class change quests (no Noblesse, subclasses, pets, hennas) and no clan; dungeon zones are entered at their hunting spot without the gate walk.

## Subclasses and noblesse (`NoblessePath`)

From level 75 on its main class a bot works toward noblesse the way players did, one quest at a time when it has no
other quest under way:
- **Fate's Whisper (Q234)**, then **Q373's urn** for Pure Silver, then **Mimir's Elixir (Q235)**. With the server's
  `AltSubClassWithoutQuests` on, these three are skipped. Q373 is walked as two path quests: 37301 (Pure Silver: 100
  Moonstone Shards, 10 Volcanic Ash, 2 Quicksilver from Hallate Maids) and 37302 (5 Lunargent and a Hellfire Oil for
  Q241: Hallate Maids, Lava Wyrms, Hallate Guardians, Platinum Tribe Shamans), mixed at temperature 1 (sure, one each).
  Pouch reagents count at their opening odds. Path quests are never drawn as side quests.
- **A subclass** (`Subclasses`): by the village masters' rules (a second-profession class, no Overlord or Warsmith, not
  its own, no elf/dark elf cross, none of its own knight, rogue, archer, summoner or nuker group). It takes a buffer or
  healer most often (Warcryer, then Prophet or a dancer/singer for fighters; Warcryer, Shillien Elder, Prophet for
  healers), a stable pick per bot. The subclass starts at its start level (40 by default) with no skills and no gear; the main class keeps its own
  level, experience, SP, skills and gear (saved on the row).
- **On the subclass**: Possessor of a Precious Soul 1-4 (Q241, Q242, Q246, Q247) at subclass levels 50, 60, 65 and 75.
  The last makes it a noble, and a noble goes back to its main class. A subclass takes no class change.
- **Which class it plays**: until it is a noble, a bot levels its subclass unless something more valuable wants its
  main class. A raid party may take it on its main class when the boss suits its main level and not its sub's (it
  switches when the party is made); its clan's castle siege takes it to its main class at its town visit within 2 hours
  of the siege and while it is on. Once that is over, it goes back to its subclass at its next town visit. A bot that is
  not taken does nothing different. Each class keeps its own gear tier, shots and arrows. It does not switch with a gear
  order under way, and a switch leaves its party.
- **Gear first**: it takes its subclass, or goes back to it, only when it can buy what the subclass lacks of the gear
  milestone at its level (C grade at 40: weapon, armor and shield from the town's shops) out of its gear budget. Until
  then it farms on its main class. It never levels a class weaponless.
- **Crafters** (the Artisan line, the Merchant too) never take a subclass: a crafter is one by the class it plays.
- The way counts as closed when any Possessor quest still ahead is off or waits on a boss no party goes for; a bot
  does not start the path then.
- The path's items stay in its bag until the quest takes them.
- It changes class only in town (never mid-trip). The subclass starts at the server's `BaseSubclassLevel`; with
  `MaxSubclass = 0` no bot takes one (nor its quests). A bot on its subclass whose way is closed (`NoblessePath` off, a
  Possessor quest off in `quests.ini`, a raid stop no party goes for) goes back to its main class and stays there.
  `quests.ini` taking out Q373 also takes out the path's two Q373 parts.
- **Live**: a bot on its subclass goes live like any other. Its character gets the row's subclass (stock subclass, class
  index 1; the base class is the main class) and plays the class the row plays, at the row's level, skills and gear; a
  switch in town while live switches the character too, in front of the town's nearest village master as players do
  (should it fail, the row switches back and the bot switches only while cold; a character left on another class is
  cooled and put right at its next spawn). The character fights as the class it now plays (caster or not, its rotation). A live noble is made noble.
  shortcut: the character's other class is brought up to the row's level only when it is played (stock never demotes).

## Enchanting (`BotEnchanting`)

On a town visit, after buying gear (a piece that breaks is bought again on the same visit), a cold bot reads the enchant scrolls it found (drops, spoils) or bought on what it wears, by the
server's own rules (`Enchanting`: EnchantItemData, EnchantItemGroups, FuncEnchant):
- A weapon scroll goes on the weapon, an armor scroll on the least enchanted armor or jewelry piece of the scroll's grade.
- Every bot takes the scrolls it finds to the safe level (+3, +4 for a full-body armor), where it cannot fail. A scroll
  costs a lot for what a level adds, so gear comes first: it buys normal scrolls from the town trader's stock (what players
  and bots sold it) only with nothing else to save for (no gear wish, no money held back for its next grade), out of what
  it may spend on gear, and only all the scrolls a piece takes to its safe level at once (never a piece to +1 or +2 alone).
- Past it: with blessed scrolls up to +6 (a failure sets the piece back to +0); with normal scrolls only gamblers (about one
  bot in twenty, fixed per bot: a broken weapon is a heavy loss on a low rate server), only on the weapon, up to +5, and only with a weapon to fall back on: the same weapon on
  sale in town now within what its gear shopping may spend. A
  failed normal scroll (66% to succeed past the safe level) breaks the piece into the crystals the stock failure leaves.
- It keeps scrolls a piece it wears still wants (of any grade, also while it still wears lower-grade gear), and those of its
  next grade when that grade is near; others sell.
- The enchant counts: the 2.0 gear stats and the 4.0 bodies add the stock bonuses (a shield's enchant counts too), the gear
  planner weighs a new piece against the enchanted one (also when it decides which drops to keep), and a bot going live
  wears its pieces at their enchant (and keeps any change it brings back). Each class keeps its own enchants. A live bot does
  the same on its town visit: its character is re-equipped at the new enchant, and a broken piece is destroyed and bought
  again. With the gear rules on, their wish, goal and worn-fit planning count the enchants too.
- An enchanted chest stays until a chest of a higher grade comes: within a grade the armor table only orders +0 chests.
- Two of one item worn (two equal rings): one copy keeps the enchant, the other is +0. A second copy put on never erases the
  first copy's enchant; a live bot weighs a picked-up copy at +0 when a copy of that item is already worn at its level or
  higher (the level it would keep), and takes off the +0 copy, not the enchanted one.
- A real player's character on autopilot picks up loot exactly as on main: everything weighed at +0, no gear rules' chest
  filter, no special-ability weapon keep. Its row records no enchants, so its keeps and shopping weigh at +0 too; it never reads or buys enchant scrolls, its
  town sale holds back no soul crystals, gemstones or enchant scrolls (it keeps the noblesse path's items, the Antique
  Brooch and Q234's weapons as on main), and the autopilot never sets a player's enchants from the row.
- Bots start enchant tracking fresh from this PR: main never tracked bot enchants, so a character's leftover +N from before
  is set to its record's level (+0) on its next spawn, never adopted.

Shortcuts: a bot reads no scroll on its shield (a shield enchanted otherwise still counts); blessed scrolls come only from
drops and spoils; of a pair only one copy is ever enchanted (enchants are kept per
item id, on one copy).

## Weapon special abilities (`BotSpecialAbilities`)

The soul crystal line, by the server's own data (`SoulCrystals`):
- From level 40, a cold bot whose weapon takes a special ability (the regular blacksmiths' C and B recipes and the
  Blacksmith of Mammon's A and S ones, read from the multisell lists once they are loaded) gets a stage 0 soul crystal (Q350) of the colour of the ability its role wants most on that
  weapon: fighters Haste, Focus, Critical Damage, Health, Anger...; mages Acumen, Empower, M. Atk., Magic Power, Mana Up...
- While it hunts, its crystal absorbs souls: each kill of a monster that takes the crystal's stage (LevelUpCrystalData,
  the stock roll of chance + 1 in 100) raises it, up to the exact stage its weapon's recipe takes. Hunting alone it takes
  every absorb type (the Primeval Isle Tyrannosaurs' one-random-member souls for stages 10 and 11 too).
- Stages 10 to 13 (A and S) come mostly from raid bosses: when its raid party wins, the boss's souls go by its absorb type
  (to every member of the party that landed the last hit, or to one of them drawn at random: Anakazel, Roaring Skylancer,
  Beast Lord Behemoth, Ember...). A live bot's kills follow the same rules for its party.
- On a town visit with the crystal at that stage, the blacksmith puts it in: the recipe's gemstones (those it lacks bought
  from the town trader's stock: no NPC sells gemstones; with too few there it waits, and keeps the ones it found) and adena; its weapon becomes the ability version at the same enchant. The ability version's own
  skill counts on the cold model 4.0 bodies and on the live character (it is the real item). While its crystal is ready and
  its hunting earns the missing fee within 4 hours, it saves (buys no shop gear; a broken piece is still bought again),
  for at most 8 hours (then its income fell short and it shops again).
- A weapon with a special ability is kept until a weapon of a higher grade replaces it: a better piece of the same grade
  (in a shop, a drop, a coupon, a crafter's) does not, so the fee is not thrown away.
- A live bot does the same: its own kills level its crystal by the monster's absorb type, and the blacksmith's weapon is put
  on its character at the same enchant. A real player's character on autopilot never does: its crystal and weapon are the
  player's (and its pick-up is main's: a better weapon of the same grade may replace one with a special ability).
- The crystal is never sold. A crystal its weapon cannot use (the weapon changed) is thrown away for a new one, except one
  past stage 10 (raid souls): that is kept for a weapon that takes it.

Shortcuts: Q350's crystal and the blacksmith are had in any town; the absorb is taken as used on every kill;
the Blacksmith of Mammon's A and S abilities are had in any town too (not in the Seven Signs catacombs); bots do not choose
zones or raids for souls (a raid soul comes when a party happens to go); souls of the grand bosses the raid director does
not fight (Antharas, Valakas, Frintezza, Zaken) are never had; a live bot's crystal sits in its row's bag, not in its
character's inventory; the 2.0 gear stats do not count the ability.

## Grand Olympiad for noble bots (`ColdOlympiad`)

A noble bot hunting on its main class plays the Grand Olympiad while the server's Olympiad is in its competition period:
- Every 30 minutes (real time, as the Olympiad runs) each signs up at its own steady chance (0.1 to 0.4 a round: about 1
  to 5 matches a day), for a class match or a non-class match, with the stock minimum points (3 and 5).
- Class matches pair two bots of one class; one left without an opponent waits in the non-class pool.
- A match is settled on paper. On cold sim 4.0 (`ColdModel = 4`, the default) each bot is measured on its own 4.0 body
  against the world raid boss nearest its level band (one boss per 10 levels: its damage window, HP, P.Def, M.Def and magic
  share, its own heal and the potions it carries), and the two
  are fought both ways as a siege's clash of clans: each side's numbers against the other as a foe. A side's strength is how
  much of it still stands when it has killed the other, over the time that took; the stronger wins more often (its share of
  the two). When neither kills the other within `OlympiadBattle`, the one dealing more damage wins, and equal damage is a
  draw (as the stock match ends). A pair still being measured waits for a later round. On 2.0, each side is the bot's raid
  numbers with the other bot as the "boss"; the faster killer wins more often (twice as fast: four times in five).
- Points move as in the stock game: the smaller of the two over 3 (class) or 5 (non-class), capped by `OlympiadMaxPoints`;
  a draw costs each side its own points over 5. A noble's record follows its main class (the hero choice is by class). Matches done, won, lost and drawn are counted in the server's own nobles records
  (`LivingOlympiadBridge`), so the stock save, the rankings and the month's hero choice count bots like players.
- The winner gets the stock Olympiad tokens (`OlympiadBattleRewardItem`).

- After a period the stock Olympiad turns each ranked noble's points into its Noblesse Gate Pass reward (`OlympiadGPPerPoint`).
  A noble bot takes its own within the hour, into its bag, as a player does at the Olympiad Manager.

Shortcuts: bots meet only bots (a player or a phantom noble never meets a cold bot); the 4.0 duel is two measured damage
windows on a reference boss, not a played fight between the two bodies (no stuns, kiting or buff stealing); a bot takes its
Gate Pass reward wherever it is, not at an Olympiad Manager.

### Live noble bots in the real queue (`HotOlympiad`)

Switch: `HotOlympiad` (True; also needs the server's Olympiad on; works with `ColdOlympiad` off).
- Cold: nothing extra; cold nobles play on paper under `ColdOlympiad`.
- Hot: on the same 30 minute beat and chance, a live noble bot (main class, hunting, not in a party, not a player's own autopilot) signs up in the REAL queue through the stock registration, fights the real game with the phantom combat code, and the server matches it with players and other queued nobles and writes the points. A bot is in the real queue or the paper round, never both; one signed up stays live until its game ends, and goes cold only after. With the switch off no live bot signs up; one already queued finishes and cools as usual.
- Shortcuts: a bot on its subclass stays cold; no walk to an Olympiad Manager.

### Heroes (`ColdHeroes`)

Switch: `BotHeroes` (True). Off: no bot claims the status, takes the weapon or shouts, cold or hot (the hourly cold pass and the live handoff step both stop); a hero already made keeps what it has until the period ends.

The server picks the month's heroes (top of each class in the nobles records above) with its own code, so a bot that tops its
class becomes one exactly as a player does; nothing extra feeds the points.
- A hero bot claims the status (stock `Hero`: clan reputation, diary) and takes the Infinity weapon that fits its class (type,
  hands, magic as the gear rules read them; the best score of those it can use). The weapon is gear in its row, so the cold
  model reads its stats and its grade like any weapon's; the weapon it replaced goes into the bag to be sold at the next town
  visit. A hero keeps the weapon: the gear rules take no other weapon while it is worn.
- Hot: the live character is made hero by the stock code (hero skills, aura), wears the weapon through the gear sync, and
  now and then one hero speaks in the hero channel, on the beat of `FakePlayerAmbientShoutIntervalSeconds`. One beat serves every hero, cold or hot (a cold hero's line comes from its name, with no character). A player's own
  autopilot character is never made hero by the module.
- When the period ends the stock code takes status and weapon off a live character; the row loses the weapon (cold bots
  within the hour). A bot without a weapon then buys one at its next town visit, as when a shadow weapon wears out.
- Shortcuts: claimed wherever the bot is (cold: hourly pass), not at a Monument; the cold sim does not use hero skills; a bot on
  its subclass is made hero or loses it back on its main class; faction chat split ignored in the hero channel.

## Configuration (`config/module.ini`)

| Key | Meaning |
|---|---|
| `Enabled` | Master on/off switch (default `True`). |
| `WorkOrders` | Adds the read-only Work Orders tab to the Community Board (see "Work Orders"). Default `True`. |
| `MarketBoard` | Adds the Market tab to the Community Board (see "Market board"). Default `True`. |
| `PopulationSize` | Target number of bots (default 500). Raising it adds bots on the next start; lowering it removes none. |
| `BirthBatch` | New bots born per wave while the population grows (0 = all at once). Default 10. |
| `BirthIntervalMinutes` | Minutes between waves of new bots. Default 20. |
| `RaceShareHuman`, `RaceShareElf`, `RaceShareDarkElf`, `RaceShareOrc`, `RaceShareDwarf` | Each race's share of new bots, relative (they need not add up to 100). 0 = no new bots of that race; all 0 = an even split over the nine starting classes. Only new bots follow it. Defaults 22, 22, 22, 22, 12. |
| `NamedBots` | Whether aiSateriok, aiSonOfZion and aiTeras are born (titles, fixed class paths, 30% more experience until near the top, kept out of living clans). Off: not born, and any already born live on as ordinary bots. The Merchant is always born. Default True. |
| `CustomBotsBoard` | A Community Board tab where regular players design their own custom bots (see Custom bots). GMs and the control panel can always make them. Default False. |
| `CustomBotsPerAccount` | The most custom bot designs one player account may make on the board (GMs and the control panel have no limit). Default 2. |
| `CustomBotStartAdena` | The adena a custom bot born above level 1 starts with, the same at every starting level (booked as an admin grant). Default 10000000. |
| `BirthSpreadHours` | Longest the whole population may take to arrive, in hours. When set, a large population gets waves bigger than `BirthBatch` to fit. Default 0 (off: waves are always `BirthBatch`). |
| `ArrivalMode` | How new bots arrive: `Fixed` (default, the `BirthBatch` waves) or `Natural` (launch wave, then a random trickle; the three Birth keys are not used). Sim time; a restart carries on from the oldest bot's birth; time the server was off brings nobody; a population reset opens a new world. |
| `ArrivalLaunchWave`, `ArrivalLaunchPercent`, `ArrivalLaunchHours` | Natural: this share of `PopulationSize` is born in the first hours after the opening, most at the start. Defaults True, 40, 6. |
| `ArrivalHypeFade`, `ArrivalHypePercent`, `ArrivalHypeHalfLifeDays` | Natural: after the launch this share arrives in all, the rate halving every this many days. Defaults True, 30, 3. |
| `ArrivalBaseline`, `ArrivalBaselinePerDay` | Natural: a steady flow of bots a day that never stops below the cap. Defaults True, 15. If every source (launch, hype, baseline, surges) is off, the baseline is used anyway. |
| `ArrivalPrimeTime`, `ArrivalPrimeTimeHours`, `ArrivalPrimeTimeFactor` | Natural: more arrive in these sim hours (from-to, may wrap past midnight). A day still brings the same number. Defaults True, 18-23, 2.5. |
| `ArrivalNightLull`, `ArrivalNightHours`, `ArrivalNightFactor` | Natural: fewer arrive in these sim hours; prime time wins on overlap. Defaults True, 2-8, 0.3. |
| `ArrivalWeekendBump`, `ArrivalWeekendFactor` | Natural: the hype fade and baseline are this many times higher on Saturday and Sunday. Defaults True, 1.5. |
| `ArrivalFriendGroups`, `ArrivalFriendGroupChance`, `ArrivalFriendGroupMax` | Natural: the chance in 100 that an arrival is a group of 2 to max (at most 9) friends, born in one village, party partners of each other, looking for a party. Defaults True, 25, 4. |
| `ArrivalSurges`, `ArrivalSurgesPerWeek`, `ArrivalSurgeSize`, `ArrivalSurgeHours` | Natural: about this many times a week a group of from-to bots arrives within this many hours, never in the launch wave; the same world always draws the same surges. Defaults True, 1, 10-30, 2. |
| `DirectorLevelGoal` | Level the director pulls the population toward; 0 follows the online players. Default 0. |
| `ColdResolveIntervalSeconds` | How often the resolver advances due bots. |
| `ColdResolveBatch` | Maximum bots advanced per resolver tick (default 128, so 500 bots are each advanced about every two minutes). |
| `ColdExpPerMobLevel` | Representative experience a level-appropriate mob gives, per mob level. |
| `ColdKillsPerMinute` | How many level-appropriate mobs a bot clears per minute. |
| `DirectorEnabled` / `DirectorBandRadius` / `DirectorMaxCatchUp` / `DirectorSlowdown` / `DirectorCatchUpSlope` | Phase 2 population director tuning. |
| `HandoffEnabled` | Phase 3 master switch for the hot/cold handoff. |
| `HandoffCheckSeconds` | How often the proximity scan runs. |
| `HandoffActivationRadius` | How close a player must be for a cold bot to go hot. |
| `HandoffDeactivationRadius` | Wider radius a player must leave before a hot bot may cool (hysteresis). |
| `HandoffCooldownGraceSeconds` | How long no player may be near before a hot bot cools back. |
| `HandoffMaxHotBots` | Ceiling on simultaneously hot bots (default 0 = same as `PopulationSize`). They also count toward `PhantomMaxCount`. |
| `EconomyEnabled` | Phase 4 master switch for the goals/needs economy. |
| `AdenaPerMobLevel` | Adena a level-appropriate kill yields, per mob level (used when `DropIncome` is off or a zone lists no monsters). |
| `SoulshotMilestoneLevel` / `SoulshotMilestoneGrant` | Level of the one-time newbie soulshot reward and how many it grants. |
| `SoulshotsPerKill` | Soulshots a kill consumes. |
| `SoulshotRestockThreshold` / `SoulshotRestockBatch` / `SoulshotCost` | When to restock soulshots, how many to buy, and adena each. |
| `PotionRestockThreshold` / `PotionRestockBatch` / `PotionCost` | When to restock healing potions, how many to buy, and adena each. |
| `GearTierLevelStep` / `GearUpgradeCost` | Levels per unlocked gear tier, and the base adena cost of an upgrade (with travel on, only a fallback: a tier costs a full set of its grade from the item data). With `GearSlots` on no tiers are bought; the tier then follows the weapon's grade. |
| `TravelEnabled` | Phase 5 switch for travel, town visits and shopping only in town (needs `EconomyEnabled`). |
| `ZonesFile` | The zone and town catalog. |
| `PotionStock` / `PotionRestockFraction` | Healing potions a melee bot carries (default 30; tanks x1.5, casters, archers and healers x0.5), and the fraction of that at which it restocks. |
| `SoulshotStockMinutes` / `SoulshotRestockFraction` | Minutes of hunting worth of soulshots to carry, and the fraction at which it restocks. |
| `SoulshotMinPurchase` | Smallest batch of soulshots a bot buys in town (default 200); it buys this many or more, or none on that visit. 0 = any amount. Never more than half the soulshot stock. |
| `SpiritshotsPerKill` | Spiritshots a mystic (mage, summoner, healer, buffer) fires per cold kill (default 2), in place of `SoulshotsPerKill`. Mystics buy spiritshots of their grade. |
| `EscapeStock` | Scrolls of Escape a bot likes to carry. Whatever this is set to, a bot always buys one first, even out of its adena reserve, and does not go to a zone with no way home on foot (an island without a town, such as Devil's Isle) unless it carries one. |
| `ReserveFloor` / `ReservePerLevel` / `ReserveFraction` | The adena reserve a bot never spends on supplies, gear or spellbooks (`ReserveFraction` at most 0.5). |
| `MoveSpeed` | Cold walking speed (units per second). |
| `EscapeCastSeconds` / `ErrandStopSeconds` | Scroll of Escape cast time, and time spent at each town NPC. |
| `AfkChancePercent` / `AfkMinMinutes` / `AfkMaxMinutes` | Chance and length of an AFK break per town visit. |
| `ColdPotionsPerHour` | Potions a cold melee bot drinks per hour of hunting before it has earned anything (the starting figure; tanks half again as many, casters, archers and healers half as many). Afterwards a bot drinks the part of what the zone model says it needs that pays for itself in extra kills (it rests for the rest), capped by a quarter of its income over the price of a potion and by the 10 second reuse delay; one in a party drinks none. It buys whichever of the Lesser, Healing and Greater potion costs least for the HP it heals and can keep up with its need. Stock follows the same need (up to 300). |
| `ZoneCapacity` | Bots per zone before it counts as full (0 = no limit). A bot already there moves on only once it is a quarter over. When every zone that fits is full, a bot goes to the least crowded one instead of waiting or walking. |
| `CrowdLearning` | A bot judges an area by the crowd it knows (one it hunted lately, or one its party, clan or neighbours told it about) instead of the live count of every area; an unknown area is expected to be as busy as the busy-hour memory says, else half full. The exact count still decides which areas are full. |
| `CrowdShareFirst` | A bot that arrives at an area over its share first looks for a party there by the usual party rules (a live bot asks a real player next to it through the usual invite; the player may refuse), then hunts on and shares the yield. |
| `CrowdStickiness` / `CrowdMinStayMinutes` | A bot keeps the area it hunts for the minimum stay, then leaves only for one that is clearly better after the trip there. |
| `CrowdBusyHours` | Each area keeps a rolling average of how many bots are in it at each hour of the day (the sim's hour of the day, at any `SimSpeed`; saved in `LivingPopulation-busyhours.txt`). |
| `ZoneYieldLearning` / `ZoneYieldMinKillsPerMinute` / `ZoneYieldEvidenceMinutes` / `ZoneYieldHalfLifeHours` | All bots share what they lately got out of each hunting zone. A zone where they together hunted at least the evidence minutes and killed fewer than the minimum a minute is not chosen for hunting; quest hunts still go there. Older hunting fades by half every half-life, so once nobody hunts there a bot tries it again, and good hunting reopens it. Saved in `LivingPopulation-zoneyield.txt`. |
| `RetrySeconds` | How long a bot with no way on waits in town before trying again (at least 30). A bot too poor for a gatekeeper walks to the nearest fitting zone instead. |
| `WalkToTownWithin` | A town closer than this is walked to even with a Scroll of Escape. |
| `DropIncome` | Cold kills pay from the zone monsters' real drop lists at this server's rates: adena, plus loot sold at half price on the next town visit. |
| `BotItems` | Bots keep their loot as real items in a bag and a warehouse each, and sort them on each town visit (see "Bags and warehouses"). False brings back the old loot value sold in one lot. Default `True`; read at start. |
| `BotItemsFutureGearLevels` | How many levels ahead a bot keeps a piece of gear it cannot wear yet. Default 5. |
| `BotItemsLoadPercent` | Share of the class's weight limit a bot carries at most, gear and supplies included. Default 50 (the first weight penalty). |
| `BotItemsTownAtPercent` | How full the bag is (slots or weight) when the bot heads to town to empty it. Default 80. |
| `TraderPricePercent` | What a town trader pays, in percent of the NPC vendor price (100 at least). Default 120. |
| `TraderMinItemPrice` | Reference price under which loot nobody wants goes to the NPC vendor, not the stalls (crafting materials and wanted items excepted). 0 = off. Default 1000. |
| `RaidLootToTrader` | True = rare raid drops sell to the trader at once at `RaidLootPricePercent`, the old way; False = into the raider's bag. Default False. |
| `TraderCap` | How many pieces of an item that does not stack a town's stock holds before its trader stops buying it. Default 5. |
| `TraderStackCap` | The same for an item that stacks. Default 250. |
| `TraderCaps` | Caps for single items, `itemId:cap,itemId:cap`, over the two above. Default empty. |
| `OverflowTown` | The town the traders' surplus moves to. Blank for no moves. Default Giran. |
| `OverflowMinutes` | How often the surplus moves. Default 60. |
| `OverflowReservePercent` | The share of its trader cap a town keeps of an item its hunters can use. Default 50. |
| `OverflowCap` / `OverflowStackCap` | The overflow town's trader caps, instead of `TraderCap` and `TraderStackCap`. Default 20 and 400. |
| `OverflowCaps` | Its caps for single items, `itemId:cap,itemId:cap`. Default empty. |
| `RaidLootPricePercent` | What the town trader pays for special raid loot, in percent of its reference price. Default 80. |
| `TraderShopPriceMin` / `TraderShopPriceMax` | What the SELL vendors ask for town stock an NPC shop also sells, in percent of the shop's price (never below what the trader paid). Default 70 and 90. |
| `ColdDeathsPerHour` / `DeathRecoverSeconds` | How often a cold bot dies in the middle of a fitting zone (riskier at the bottom, without potions, with old gear, as a caster), and how long it recovers in town. |
| `ZoneCombat` / `ZoneCombatFile` | Zone combat: each cold bot's kills per minute and deaths per hour come from its gear grade and learned skills against the average monster of the zone it hunts in (`data/zone_combat.tsv`, built from the datapack by `tools/combat_sim/build_zone_combat.py`), instead of one flat rate. Calibrated so a well-geared bot in the median zone gets `ColdKillsPerMinute` and `ColdDeathsPerHour`. `False` (or a missing file) keeps the flat rates. |
| `ColdFightShare` / `SkillDamageFloor` | How much of a kill cycle is actual fighting (the rest, finding mobs and looting, does not depend on gear), and the damage a bot with none of its level's skills does (1.0 with all). |
| `ExpLevelGap` | Like the server, a cold bot earns x 5/6 experience and SP for each level it is more than 5 above its zone's average monster, with no cutoff. A zone above the bot pays it all. In a real party the gap is taken at the top member's level, as on the server. |
| `BuffedLeveling` / `BuffShareTank` / `BuffShareMelee` / `BuffShareBow` / `BuffShareMage` | Emulates buffers keeping cold bots buffed while they level: the full buffer party's damage and defence multipliers for the bot's level, blended by a share per role (0 = unbuffed, 1 = everything). Off by default. |
| `ShotsMatter` / `SoulshotDamage` / `SpiritshotDamage` | With zone combat, a bot without its soulshots (spiritshots for a mystic) does less damage for the part of the time it has none: x2.0 with soulshots, x1.41 with spiritshots. Its stock lasts as long as its kills use it up. |
| `ZoneRotationTtk` | Fight time from the sim's best skill rotation per class line and level (real seconds against the zone's defence) instead of the relative model calibrated to `ColdKillsPerMinute`. Skills the bot has not learned are skipped. Classes without a rotation line keep the relative model. On by default. |
| `StartingBuffs` | Solo bots hunt buffed: the Newbie Helper's buffs at levels 8-25, then a Hierophant's or Doom Cryer's buffs at the bot's level (average of the two) from 26. On by default; while it is on, `BuffedLeveling` (the full buffer party) is ignored, so a solo bot never gets more than one buffer's buffs. |
| `SelfHeal` | Solo mages, healers and summoners heal themselves with the heals they have learned (real power, mana, cast time and reuse from the skill data) and summoners repair the servitor with Servitor Heal: less sitting and fewer deaths, at a cost in mana and casting time. |
| `ZoneRangedWalk` | Archers and mages keep this share of the walk between monsters (0.5 = half; 1 = off). |
| `ZoneRest` | Sitting to refill HP and MP lowers a bot's kills (estimated per zone, role and level). A solo bot sits at the HP where a fight becomes riskier than `ZoneFightRisk`, and a bot only casts the share of its skills its mana sustains. A bot with potions drinks `ColdPotionsPerHour` (class factor), which heals part of the HP it would sit for. On by default. |
| `ZoneHpDeaths` / `ZoneFightRisk` / `ZoneExtraMonsterChances` | Deaths come from HP: the monsters' hits add up over a fight, extra monsters can join (the 2nd to 6th with these chances), and a bot sits at the HP where a fight's chance of killing it equals `ZoneFightRisk` (0.002 = one fight in 500; lower = a careful player). Zones without rest data keep the old rate. |
| `ZoneRotationWindowSeconds` | Which rotation window the damage comes from (60 s). |
| `ZoneEvasion` | Monsters miss a bot with evasion, so it takes fewer hits (a lower death rate for archers, a higher one for mages). On by default. |
| `ColdParty` / `PartyHealers` | Bots may hunt in a virtual party of 4 to 9 members (tank, healer, buffer and damage dealer, then a spoiler from 6, a minor buffer from 7, two from 8, the rest random; sizes get bigger with level; same-type buffs replace each other; no real party yet). Healers always party; other bots party once hunting alone is a loss, and while alone still earns they take a party with a chance by level (15% at 20, 25% at 30, 35% at 40, 50% at 50, 65% at 60, 80% at 70, 90% at 76). Needs `ZoneCombat`. |
| `PartyHealCoverage` / `PartyChainChance` / `PartyResetSeconds` / `PartyHealMpPerHp` | Party tuning: the bot gets the server's party experience bonus for the party's size divided by the size (1.30 / 4 for four members, 2.20 / 9 for nine); the healer heals `PartyHealCoverage` of the tank's HP loss; a death takes the next in line with `PartyChainChance` and resets the party `PartyResetSeconds`; the healer only heals: its mana is `PartyHealMpPerHp` per HP healed. |
| `BlessedSpiritshotShare` / `BlessedSpiritshotDamage` | Share of mages (picked by bot id) whose damage uses blessed spiritshots (x2.0, M.Atk x4) instead of plain ones (x1.41). Damage only: what bots buy is not changed. Default 0. |
| `ZoneExp` | Experience per kill from the zone's real monsters (times `RateXp`) instead of `ColdExpPerMobLevel x level`. Faster leveling at the same rate, which is the realistic pace. On by default. |
| `RespawnLimit` / `RespawnUsableShare` | A zone only supplies so many monsters a minute; its bots share them, so crowded or sparse zones cap kills per minute. Needs `ZoneCombat`. |
| `AggroPulls` / `AggroPullRisk` | Zones full of monsters that attack on sight are riskier (packs, pulls): the death rate rises by `AggroPullRisk` times the zone's aggressive share. |
| `MaxKillsPerMinute` / `MinDeathFactor` / `MaxDeathFactor` | Limits on the model's highest kill rate and on its death rate as a multiple of `ColdDeathsPerHour`. |
| `RestEveryMinutes` / `RestSeconds` | Cold bots sit down to rest this long after this much hunting. |
| `AvoidZoneMinutes` | After two deaths in one zone within this time, the bot avoids it this long and picks zones two levels lower. |
| `DowntimePercent` | Experimental. About this percent of the bots (0 to 95) are off hunting at a time: each in its turn goes to town and hangs out there for `DowntimeHours`, then goes back to hunting. Turns are spread by bot id so the share off rotates. Party members keep hunting; a hunter goes to town for it only with 15 minutes or more of its turn left. A newborn bot takes no turn until it has played `DowntimeHours` since its birth (FPC-470). 0 turns it off. |
| `DowntimeHours` | How long one bot's off turn lasts. |
| `DowntimeLogoutPercent` | The chance in 100 that a bot spends an off turn logged off: out of the world like a player who logged out, never seen live, and shown offline in its clan window. It comes back when the turn ends and goes hunting. The rest hang out in town, strolling between street spots. A bot in a player's party never logs off. 0 keeps everyone in town. |
| `ClassChanges` / `ClassQuestMinutes1` / `2` / `3` | Bots change class at 20, 40 and 76: take the quest from a class master of their race, hunt that many minutes, then hand it in and change class. Each bot always takes the same branch. The class change comes before every other goal, and a bot sees the master right after it sells its loot, before it shops. When its town has no master it follows the cheapest gatekeeper route, through a hub town when no master is a single hop away. The whole route is priced before the bot sets out and its fees stay in the purse while it shops on the way (potions first). At or below `FreeTeleportLevel` the way costs nothing and needs no money; above it a bot that cannot cover the route runs there instead. A class change that falls due ends a break, a rest or a trip to a zone early. |
| `ClassChangeAtMaster` | False by default. True skips the class change quests: at 20, 40 and 76 a bot goes to its class master as above and changes class on that visit (no early second class quests at 36). The master's Shadow Item Exchange Coupons are still handed over; the quests' own rewards are not. A bot on its class quests when it is switched on stops them: with the level it goes to the master, below it it waits for the level (FPC-683). |
| `config/quests.ini` | Which quests bots run on the quest runner (one `Q<number> = True` line for each quest it walks: the class quests, the 31 Sagas, the side quests, the pet quests 419 and 420). Set one False and no bot takes it: a class change that needs it runs on the flat quest timer (`ClassQuestMinutes`) instead, a pet or side quest is not taken. Read at start; a missing file or line is True. Regenerate the list with `tools/combat_sim/build_quest_config.py` (it keeps the False lines). The Sagas walk the quests their items come from as their own steps (Q624 for the Ice Crystal, Q611 and Q615 for the Divine Stone) Q70-Q72/Q74 fish their fish, and the Duelist's Saga (Q73) buys Golden Spices at the Beast Farm's Feed Seller and fights grown Alpen Cougars for its Top Quality Meat (Q631). |
| `BotPkChancePercent`, `BotPkPlayers`, `BotRepentPkKills` | Player killers (`ColdKarma`, `LivingPk`): about 3 in 100 bots (aggression 70+, sociability 30-) are prone. Every 10 minutes a prone bot hunting a zone with a weaker (1 to 9 levels) white lone bot strikes it with `BotPkChancePercent` (5; 0 is off). Cold: the fight is rolled on their levels like a clan war skirmish; the winner of a strike on a victim that did not hit back is a PK (the server's karma gain, PK count, red name). Live: the bot attacks for real and the server does flag, karma and drops (needs `PhantomPvpEnabled` and `PhantomPvpBetweenPhantoms`). `BotPkPlayers` (False) lets a live bot attack real players too. A cold red name: karma worked off by experience (`karmaLoss.xml`), a quarter lost per death, drops by `Karma*` rates, killed by the town guards on arrival. From `BotRepentPkKills` PKs (10) a bot takes Q422 first (level 41+): each run takes 1 to 10 PKs off. Karma and PK count go with a bot across the cold/hot handoff. |
| `SideQuestChance` | Side quests (10 by default, a percent; 0 turns them off): the overall scale. A bot with no class change, pet quest or other quest under way, at that chance on a town visit, draws one of the quests it may start, weighted by what the quest pays it an hour against what hunting pays it an hour (the reward, the best of a choice, at its sale price, plus its experience at what the bot's zone pays for experience, less what its visits cost, plus what its kills earn as hunting does, over its hours: the kills its hunts need at the bot's kill rate plus one errand stop a visit; the walks between NPCs and the wait for a raid party are not timed). It takes the drawn quest when that ratio times its quester trait is at least 1: the trait is fixed per bot (from its id, 0.5 to 2), so keen questers take quests that pay less than hunting and others want more (a pass is not logged: it would be at every town visit; only "Takes the quest ..." is). A bot with no hunting figures yet weighs every quest the same. A hunt's length is the expected kills until every drop of the task is full (the drops fill side by side from the same kills, so the expected maximum of their finishing kills, not the slowest drop alone), and a reward's experience is priced per point as the server gives it (the zone's experience per kill times the XP rate, the same units as the quest's reward after `RateQuestRewardXP`, and as a death's loss in the gear valuation). A kill goal (a hunt with no item) counts to its `need_count`, and a task's kill count is cleared when the task ends. 249 of the server's 270 other quest scripts are folded (`data/fight/side_quests.tsv`, built from `tools/combat_sim/side_quest_plans.tsv` by `build_side_quests.py`, checked by `check_side_plans.py`); the 21 left out, with why (no reward, broken, tutorial, folded into another quest), are in `tools/combat_sim/side_quest_todo.tsv`. Who may take one follows the script's start: level window (the script's own cap, else 10 levels above its lowest), race, class, fighter or mystic, earlier quests, a one-time quest only once, and its side gates (`side_gate`): a bot meets `item:ID` / `item:IDxN` when it holds that many, `pet_level>=N` from its pet (`hatchling_level>=N` only when its pet is a hatchling: Q421), `clan_level>=N` and `clan_leader` from its clan on the server; subclass and noble gates wait for bot subclasses, and an academy pair, a PK count, a Seven Signs side or an `other:` note is never met, so those quests are never taken (`side_quest_todo.tsv` lists each quest that is walked but never taken, with why). A task whose drops live on different grounds is split by the generator into one task per ground (the runner fights a task on one ground), so no drop is left with no monster where the bot hunts; a drop whose monsters spawn nowhere keeps its quest out (listed in the todo file). A raid stop (kind `raid`) is done when the bot's raid party kills that boss (RaidDirector, on a win, for each member; the quest item rolled at the script's chance); a bot only takes such a quest when the raid director sends parties against every boss it needs and the bot has not outgrown a boss's window (`RaidLevelsAbove`), and drops it once it has. A bot waiting at a raid stop waits while the director has not read its bosses yet (just after a start or reload), drops the quest when raids are off, and gives up when no raid party has killed the boss within the boss's longest respawn plus one director check per party attempt (`RaidCheckMinutes` x (`RaidRetries` + 1)); the minute it began to wait is kept in its quest bag, so a restart does not reset it. With `RaidQuestBosses` on (the default) the director fights, only for a bot whose quest waits on it (the bot is always in the party), the world raid bosses on `RaidDirector.QUEST_BOSSES`, the four altar bosses (Q604 Daimon, Q610 Ashutar, Q616 Nastron, Q625 Icicle Emperor: spawned by the director at the script's altar point with the script's spawn call once the bot has paid the summoning item, only when the altar is free (no boss of that id up, the script's respawn wait over, the totem standing), fought within the scripts' 20-minute timer and taken out after; a kill starts the altar's 12-36 hour wait as the script's own kill does; shortcut: the director spawns the boss, not the altar dialogue) and Q620's sepulcher runs (below). Grand bosses are never fought. Q234's Baium step only needs one strike with the Pipette Knife: shortcut, the bot is taken to have struck him while he sleeps (no Blooded Fabric, no fight, no change to the world's Baium), and the Grade B weapon the last step hands over is bought from another player at its reference price, nor Q24's Eilhalder von Hellmann (no spawn).
| `Q234WeaponSink` | Fate's Whisper's last stop takes a B-grade weapon of the script's list (Damascus, Lance, Deadman's Glory, Art of Battle Axe, Staff of Evil Spirits, Demon Dagger, Bellion Cestus, Bow of Peril, Samurai Dual-sword, Guardian Sword, Wizard's Tear, Kaim Vanul's Bones, Star Buster). False (default): the bot must own one: one it holds (kept while it walks Q234), else one bought second-hand from the town trader at the stores' price, else one it orders from a gear crafter (picked up into its bag, not worn). True: it pays the Sword of Damascus's reference price (13,100,000 adena) at the stop instead, and no weapon is made. A real player's character on autopilot never takes Q234 (it would spend the player's own weapon or adena). Side quest start gates read per bot: an item it holds (`item:ID`, `item:IDxN`), its pet's level (`pet_level>=N`, `hatchling_level>=N`), its clan's level and leadership (`clan_level>=N`, `clan_leader`); a PK count, an academy pair, a Seven Signs side and `other:` notes are never met. Q508 to Q510 give the leader's clan the script's reputation (Q508 65 to 100, Q509 180 to 215, Q510 500 for 10 claws). shortcut: Q234's Baium stop is a free strike while he sleeps (no Blooded Fabric, no fight, the world's Baium untouched) until a grand boss director exists. |

**Q620 sepulcher runs are a temporary shortcut; the Four Sepulchers dungeon runner needs to be built later to replace it.** Four Goblets is walked: start Q620 and Q619 (whose kills drop the Entrance Passes, 30%), hunt 4 passes, then one raid stop for the four Halisha shadows. A run (`RaidDirector` SEPULCHER, `Sepulchers`) takes 4 or more bots on that stop, each with a pass (the script's party rule), enters at minute 55-59 of the hour into a hall with no players (bots wait otherwise), takes one pass and the Chapel Keys from each (a Used Grave Pass given unless it holds the brooch), fights the hall's rooms (`FourSepulchers.xml` waves 1-6, each wave as one boss with the rest as its minions) and then the shadow (spawned by the director in the hall and taken out after) on paper, within the 50 minutes the script allows from entry. A win gives each member its goblet (through its quest runner), the room monsters' experience as a raid boss's is credited, the shadow's drops at the normal rates, and the Sealed Boxes: 30% of the room kills, shared out, each opened at once at its expected payout from the script's box table. A lost run spends the passes; a bot with no pass left goes back to hunt passes. Shortcuts: the key chests, doors, room 3 victim, room 4 charms, poison and regeneration zones and statue guards are plain waves or ignored, the rooms' monster skills are not modeled, the after-fight reward chests (wave 8) are not fought, boxes are paid only on a won run and opened on the spot, every wave starts with full shots and mana, a cold party only, and the script's weight check at entry (leader at 80% of its weight limit) is not modelled. Entry, rooms and the time limit follow the wall clock as the script does, and a run whose entry tick comes after the window closed waits for the next window without spending passes. A bot waits at the stop for the time another quester of its strength needs to hunt the passes (the pass hunt's expected kills at its kill rate) plus one hour for the next window and the director's checks; a run or a goblet starts that clock again, and a bot whose raid director is not running (no zone model or gear data) drops the stop as with raids off. A reward choice (`reward_choice`) is taken by worth: the option whose items sell for most plus its experience (the first when experience cannot be priced). The reward goes to the bot: experience, SP, adena and items (a live bot's character is given them). A class change or pet quest that falls due comes first; the side quest waits. A repeatable "paid per item" quest is one hand-in of a batch (the script's count or bonus threshold, else 10), and a gamble is folded as its expected payout: each such fold is marked `shortcut:` in the plan's note. |
| `SkillTraining` | Bots earn SP and learn skills at their trainer (the class masters of their line), paying SP and buying spellbooks at real prices, instead of knowing every skill of their level. |
| `SkillWindowLearning` | Needs `SkillTraining`. Bots learn their skills on the spot, wherever they are, like a Classic player's Alt+K skill window, paying SP and the spellbook's real price in adena, instead of walking to a trainer (no trainer trips, no class master skill lesson; class changes at class masters stay). Real players' characters on autopilot are unaffected. False: trainer visits as before. |
| `HotQuestSpawns` | Live bots fight the quest monsters a quest script spawns (at their feet or at the script's spot, from `data/fight/quest_script_spawns.tsv`) instead of going cold for those steps; a few hunts across the water teleport the bot there. Default True. False keeps those steps cold. |
| `BotsAcceptTrades` | Living bots accept a trade from a real player and confirm once the player confirms; they put nothing in. Gear given this way is a gift (worn if class and level allow, else kept, never sold). The bot stands still while the window is open; a fight or 3 minutes closes it. Default True. False: no answer, as before. |
| `GiftWearOnRequest` | A player who gave a living bot armor or jewelry can whisper it `wear it` or `wear <item name>` / `equip <item name>`, and the bot puts it on even against its own taste (armor type, sets, weaker piece), within its level's grade and what its race can equip. Weapons and shields stay its own choice. The piece stays on until a higher grade opens. Default True. False: gifts judged by the bot's taste only. |
| `BotAdenaBoost` | Living bots earn `BotAdenaBoostPercent` more on hunting income: kill and chest adena (cold and live pickups) and hunting loot sold to vendors and traders. Trades, stores, other bots, crafter pay, buy orders, raid shares and quest rewards are not boosted. Booked as "Bot adena boost" in the ledger. Default False. |
| `BotAdenaBoostPercent` | The extra on top, in percent (50 = x1.5, 100 = double), 0 to 1000. Default 50. |
| `GearSlots` | Bots keep gear per slot and gear up piece by piece: on a town visit they buy, slot by slot, the best piece their class uses, their level allows and they can afford, and they wear the better weapon and armor drops (cold bots roll their zone's real drops, hot bots what they pick up). False keeps whole gear tiers. **Gear milestone first:** from level 20 a bot owes itself D grade weapon and armor, from 40 C grade, and so on. A weapon or armor slot that is empty or below that grade is a gap; weapon first, then chest, legs, helmet, gloves, boots and shield, it buys the cheapest piece of the full grade it can afford, or the cheapest D piece as a bridge while the slot is still below D. A weapon it cannot afford yet never holds back armor it can buy and it does not save for one (see the weapon rules). Jewelry is never a gap. **Which piece next** (once the milestone is met, when the zone model and an income figure are available): each candidate piece is put on a copy of the gear and the whole set is valued by the zone model (kills an hour with that gear, each worth the zone's adena and loot plus its experience, less the experience its deaths cost at that defence). The bot buys, within its money, the piece that pays its price back soonest (price less what the old piece sells for, over the hourly gain), and names the best-paying piece it cannot afford yet as what it saves for (that is also what the Merchant is asked to craft). Only pieces that pay back inside the time they are worth count first: the hours until the next grade opens up at the bot's net experience an hour (4 to 200). Then, with the money left, it buys any other piece at least 15 percent better that it can afford in the slots not bought yet, so a slow-paying weapon or armor upgrade within its grade is never left on the shelf while it has the money. Without a valuation (no income figure yet: a bot that has never hunted cold; the last cold figure is saved with the bot, so a hot spell or a restart keeps it; or an unknown zone) the old rule alone applies. |
| `GearTrade` | Gear no shop in the bot's town sells (town shops stop at D grade) can be bought as if from another player, at the item's reference price. A stand-in until bots trade with each other (`GearCatalog.tradePrice`); with it off, better gear comes only from drops. |
| `SmoothSupplyRates` | On by default. The rates a bot plans its stock by are running averages over about an hour of hunting; see Smoothed supply rates above. Off = each hunting span replaces them. |
| `FreeTeleportLevel` | The highest level at which gatekeepers teleport a bot for free. -1 (the default) follows the server's `MaxFreeTeleportLevel` (40); 0 makes every bot pay. Bots above it pay the listed fee. |
| `MaxLevel` | Level at which cold progression stops. |
| `SnapshotIntervalSeconds` | How often the monitoring snapshot is written. |
| `SnapshotFile` | Path of the monitoring JSON snapshot. |
| `StrifeContestDays` | The length of one Seal of Strife contest in the no-schedule mode, in days (7). See Seven Signs. |
| `StrifeContestScoring` | `Average` (stones per contributing member, the default) or `Total` (all stones) decides which side leads the Seal of Strife contest. |

**Early warning.** One death in a zone is already a warning: for `AvoidZoneMinutes` the bot prefers another zone that fits its level (it picks it when leaving town to recover) and stays only if nothing else fits. A second death there still makes it avoid the zone and hunt two levels lower.

**Fail-safe.** A young bot nothing else suits (its race has no newbie grounds in the data) goes to the nearest newbie grounds it can use instead of standing still.

**One list of needs.** `ColdLife.needsOf` reads a bot's errands (class change, skills, gear, the Merchant's craft) and whether a class change is pending in one place; the goal planner and the raid director both read it.


Town stock (`TownStock`, table `living_town_listings`): the sellable items bots hunt (cold bots from the zone's drop lists and rates, hot bots from the real items in their bag; weapons and armor are left out of the cold count) go into the stock of the town they sell in, each kept as the hunting bot's own listing, like a back-end auction house. A bot is not paid when items drop. It is paid when they sell, or, only while `BotItems` is off, when the stock clears: every status snapshot, a share of each listing (half of it every `TownStockHalfLifeHours`, default 1) is vendored and its owner gets the vendor price. With `BotItems` on, hunters sell their loot to the town traders instead (see "Town traders") and the stock is never cleared. The fake-player SELL and PACKAGE vendors within 6000 units of a town's arrival point sell only that town's stock (no rolled goods): a vendor opens a shop once the town has at least two different items for it, checks every 30 seconds, trims its lines as the goods go and closes when they are gone. When a player buys a line, the items leave the stock and the adena goes to the bots they belonged to (to no one for the trader's items), split by how many each owned: added to the live character when the bot is in the world, else to its row (the shop price is 1.0 to 1.4 times the reference price, so it pays more than the vendor). BUY, Ancient Adena, craft and chat-arranged deal stores are not changed. With the module off, the SELL and PACKAGE vendors roll their own stock as they did before (shots, materials and gear). With `BotItems` on (the default), the hunters' loot and raid loot reach the stock through the town traders; the Merchant's goods go in under her own name. `TownStockShops = False` turns the town stock off while the module runs: bots are paid for their loot at once and the vendors roll their own stock again; the saved stock stays in its table for when it is turned back on (read at start, so it needs a restart). The stock is saved with each status snapshot and written to `LivingPopulation-townstock.json` next to it.

The zone combat model (`ZoneCombat`, rotations, zone supply, deaths, experience) is explained in detail in `ZONE_COMBAT.md`.

## Treasure chests (BotTreasureChests)
A hunter whose zone has treasure boxes (ids 18265 to 18298) opens the ones it meets, by the server's rules copied in `ChestRules` (Chest, the OpenChest effect): a Chest Key or Deluxe Chest Key of a grade near its level, or the dwarven Unlock skill spending Thief Keys. It picks the way that leaves the most adena when it pays at all; a box no key pays for is left.
- **Cold.** Each hunting span, `LivingPopulationColdResolver.huntChests` draws how many boxes it met from the zone's box count and respawn time, opens them at the server's chance (a failure costs the key and the box), and puts the box's real drop list (its adena and loot) in the bag and purse. A bot that knows Unlock buys Thief Keys with its shopping.
- **Hot.** `PhantomHunterDriver.tryOpenChest`: the live character walks to the nearest box in range (not one a player is on or contests) and uses the key item or casts Unlock, so the box opens through the server's own handlers. Keys ride with the character both ways, and the Thief Keys are bought at the shop.
- **Switch.** `BotTreasureChests` in `config/module.ini` (default `True`); off, no box is opened and no Thief Keys are bought or kept (keys sell like other loot).
- **Shortcuts.** No walkability check to each cold box; weapons and armor in a box's list are left out like a kill's; the boxes' adena is not tithed to the clan and the boxes are not shared with other hunters of the zone. A mimic cannot be opened and is not modeled.

## Beast Farm (feeding wild beasts)
A bot that hunts the ground "Wild Beast Pastures" (its spots lie in the Beast Farm, Rune; any area of that ground counts, found by the zone's `ground`)
buys Golden Spice (the Feed Seller's price) on a town visit when a tamed beast's buffs pay for it, the same weighing as potions, and keeps the spices
(never sold, carried across the cold/hot handoff). A hot bot feeds wild Alpen Kookaburra, Buffalo and Cougar beasts with the server's own spice handler (at
most 4 spices a beast, never one a real player is by, grown beasts it raised are fought); a cold bot (Cold Sim 4.0) eats its spices at the rate a tamed beast does and its body wears the beast's real buffs, rolled afresh each hunt span (the skills of the stock Trained Kookaburra, 16017 for a fighter and 16018 for a mystic, as many as the beast keeps on its owner) while it holds spices; a bot the 2.0 model settles buys none. "Garden of Wild Beasts" is
not at the farm (Goddard) and is not a farm ground. Not built: Crystal Spice, walking to the Feed Seller (spices are bought with the rest of the town shopping).
The switch is `BotBeastFarm` in `config/module.ini` (default `True`): off, no bot buys spice (cold or hot), a hot bot feeds no beast, and a cold bot neither eats spices nor wears the beast's buffs; spices already held stay in the bag. Shortcuts: the buff gain a cold bot gets from a tamed beast is a flat 10% more kills, not worked from the buff skills through the combat model; a tamed beast is assumed to last 30 minutes on its spice.

## Seven Signs

Living bots take part in the Seven Signs and hunt the 6 Catacombs and 8 Necropolises (`zones.xml`, the `signs` block from `tools/build_living_zones.py --signs`).

**Sides.** In town, a bot of its first class change or later joins a side at that side's priest (`ColdLife.joinSide`, `SevenSignsRules`):
- **Dawn** when its clan, or a clan of its alliance, holds a castle: Dawn strengthens castles. A castle clan's members join free; an alliance member pays the stock Dawn fee (`SevenSignsJoinDawnFee`, 50,000 adena from the second class change) and waits for a later visit when it is short.
- **Dusk** otherwise. The stock rule bars a castle clan's own members from Dusk (`AltCastleForDusk`).
- Every bot counts as a **Seal of Strife** voter in the bots' own contest. In the server's real seal count a bot casts no vote at all: a live bot is registered with its side only (`SevenSigns.setLivingMember`, seal none), and it is left out of the member count behind the 35% claim, so the bots never decide which seals a side of players claims. An older registration that still carries a vote has it taken back the next time the bot goes hot.

**Dungeons.** A member enters any Catacomb or Necropolis the server's rules let it into now (`SevenSignsRules.mayBeIn`, the Dungeon Gatekeeper's rules): during the competition period (in the no-schedule mode it lasts until a player closes it or `SevenSignsCompetitionDays`, 7 by default, run out), any member of either side gets into all 14. When someone closes a competition by hand, only the winning side enters, and only the dungeons of a seal it holds; bots whose side is shut out are sent to town.

**Seal stones.**
- **No schedule** (`SevenSignsNoSchedule = True`, the server's default): a member trades its stones for Ancient Adena at its priest at once (the server's exchange has no period check here). Handing them in for score would pay the same Ancient Adena only if its side won, and would add bot score to the real competition.
- **Weekly schedule:** stones are handed in for score in the competition period and the Ancient Adena collected in the validation period by the winning side, as players do.
- Stones are kept, never sold, by members and by bots that may join (past their first class change).
- Ancient Adena is loot: bots sell it to the trader and town stock like any other drop, at its server price (`AncientAdenaPrice` in Feature.ini, 11 adena by default; NPC shops buy at half, the trader at its usual percent, stores list at 1.0 to 1.4 times). It also pays for the priests' hunting-grounds hop.

**The Seal of Strife contest** (`StrifeContest`, only with `SevenSignsNoSchedule` on and both day timers, `SevenSignsCompetitionDays` and `SevenSignsValidationDays`, at 0). Then the server's own Strife owner never changes, so the bots contest it themselves. With the timers on (the default) the server's cycle moves on by itself: the real Strife owner counts for live and paper sieges alike, and a bot changes side only at a new cycle, as a player does. Without the timers:
- Every seal stone a member trades for Ancient Adena counts for its side: bots at their priest, and players at any Priest of Dawn or Dusk priestess (`SignsPriest` case 18).
- A contest lasts `StrifeContestDays` (7). When it ends, the side ahead holds Strife for the whole next contest and the tally starts again. A tie, or a contest nobody contributed to, keeps the holder.
- `StrifeContestScoring = Average` compares stones per contributing member, so the few castle clans on Dawn can win; `Total` compares all stones, and the bigger side usually wins.
- A contest is the bots' new cycle: a member whose side no longer fits its castle (its clan took or lost one) changes sides once a new contest has begun since it joined. The stock rules never let a member change within a cycle; without a schedule a cycle never ends. A live bot's real registration moves with it (`SevenSigns.setLivingMember`, still without a vote).
- Saved in `LivingPopulation-strife.txt` next to the snapshot; the log shows the holder and tally at start and when a contest ends.
- The contest runs on the living clock, so `SimSpeed` shortens it along with everything else. The two settings are read at server start.
- A real player's character on autopilot never joins or changes a side and never visits the priest: that registration and those stones are the player's own. The player's own stone trades count for their side.

**What Strife does.** The bots' paper sieges (`LivingSieges`) give castle gates the server's own Strife multipliers (`AltDawnGatesPdefMult`/`MdefMult` 1.1, `AltDuskGatesPdefMult`/`MdefMult` 0.8 in Feature.ini), as live gates get them: Dawn holding Strife makes castles harder to take, Dusk easier. The holder is the contest's in the no-schedule mode and the server's own on the weekly schedule. Real players' sieges keep the server's own rules.

**Festival of Darkness** (`FestivalDirector`, `FestivalRules`, `BotFestival` on by default).
- **Who.** A real bot party (`RealParties`) of at least `AltFestivalMinPlayer` (5) members, all registered with the same side, none hot or in a player's party, all hunting. Its highest level picks the bracket (31, 42, 53, 64, none: the stock check, lowest bracket that takes it), and the members' seal stones between them must cover the guide's fee for that bracket in one kind of stone (900/540/270 blue/green/red for the first, up to 6000/3600/1800).
- **When.** Only while the server's festival is open for signing up: the stock guide's and manager's checks (no seal validation period, no festival under way, and on a schedule the next period not due within one cycle). Without a schedule (`SevenSignsNoSchedule = True`) the next change is the day timer's (`SevenSignsAutoClose`, `SevenSignsCompetitionDays` in Feature.ini), so that last check uses it (`FestivalRules.cycleFits`) for the stock manager and the bots alike: the festival runs every cycle of the competition period, for players and bots.
- **The run.** The fee comes out of the members' stones first, under their locks (all or nothing, shared equally, a short member pays what it has), and goes into the server's accumulated bonus as a player's fee does. The party is `festival` (away from hunting, cold from start to end like a raid party) for `AltFestivalLength` of real time. Blood Offerings are the party's kills: its members' solo kill rates added up (`BotParties.killsPerMinute`, from the zone model), scaled by the square of its average level over the bracket's monsters', capped by the arena's monsters (each spot respawns every 60 s, the second group every 30 s). Each offering is 5 points.
- **Score.** When the festival time is up (and no real festival is running, as the witch also refuses then) the score goes through `SevenSignsFestival.setFinalScore`, the call behind the witch's registration, so it ranks against the players' parties and can win the bracket for its side. A bot party holds no slot of the server's festival: a player's party signs up and plays by the stock rules, and one paper party plays an arena at a time.
- **Competition points** (`BotFestivalCountsForScore`, default `False`). Off, a bot party's score is not sent to the server's ranking at all: it earns its side no competition points and never stops a player party from earning them, so only players decide which side wins the Seven Signs. The run is still paid from the bonus pool. On, the score is ranked as described above.
- **Bonus.** With `FestivalPayOnCompletion = True` (Feature.ini, the default) the bonus is paid when a run ends, to players and bots alike, from the real pool for the bracket (the entry fees of everyone who paid). When a party registers its score (a player party at the witch; a bot party when its paper run ends), each member is paid in Ancient Adena: the pool times the party's score over the bracket's best score of the cycle (either side; the best or better takes the whole pool), shared equally by the party's members. What is paid leaves the pool, under the festival lock, and is saved at once. A run with no offerings is paid nothing. Players' shares go into the live bags of the members who are online (a live bot in a player's party included), on the game thread, with the usual Ancient Adena message; a member who is offline leaves its share in the pool. Cold bots get it on their row, saved with the run's end. The stock period-end payout then pays nothing at all (it is skipped, not reduced: the pool is paid out as runs end, and what is left keeps growing with the next fees). With the setting off, stock behaviour stays: a member of the winning side asks `SevenSignsFestival.distribAccumulatedBonus` at its priest during the validation period (bots once a cycle), and the Ancient Adena it returns goes into its bag. The stock guide hands out no item for it (the server's bonus page only subtracts it from the pool), so the bots' payout is the share as the server counts it. **Without a schedule the stock bonus pays only after someone ends the competition by hand (`//signs` or the priest) into the seal validation period; nothing pays automatically.** A festival still running when the competition is closed finishes on its own (the stock manager is not interrupted), and no score registers once validation has begun. Both the bots' and the stock payout match whole names on the winning side's entry (a plain substring paid "Kai" for a party with "Kaito"), and the festival's saves and pool changes are synchronized, since the resolver thread calls them.
- shortcut: the increased challenge, the chests, the kills' experience and the party's deaths are not played; the level scaling is a stand-in (no festival monsters in `zone_combat.tsv`); a restart loses a run (its fee stays in the server's pool, saved when paid, but the stones are not refunded); a hot party is not taken (it is taken once cold); the party breaks up when it comes home; stones are traded to the priest at once without a schedule, so a party seldom holds a fee's worth.

**Mammon** (`MammonVisits`, default on; `MammonRules`, `ColdLife.startMammon`/`finishMammon`).
- The Blacksmith of Mammon (31126) stands in one Catacomb and the Merchant (31113) in one Necropolis, a new one every hour (the server's own auto spawn). The stock server spawns them only in the seal validation and results periods, and only when the winning side owns their seal, so in the no-schedule mode they seldom appear and the bots' visits wait for them. `MammonAlwaysSpawned = True` in `Feature.ini` (off by default) keeps them spawned at all times, whatever the Seven Signs period, for players and bots alike. Who may talk to them is still `StrictSevenSigns`: off, anybody; on, only a member of the winning side that owns their seal (Gnosis for the Blacksmith, Avarice for the Merchant), which the no-schedule mode seldom produces, so the bots use him only while that setting is off or after an admin has run the cycle (`//signs`) to a validation they won.
- **Unsealing** takes Ancient Adena only (no adena): 87,000 for A grade gloves, boots and shields up to 772,500 for A grade body armor, 268,500 to 1,305,000 for S grade, 427,000 to 975,000 for jewelry (multisells 311262504 to 311262507). Sealed and unsealed pieces have the same price in the item data. A bot holding a sealed piece that the Blacksmith takes decides by the gear valuation: it unseals when wearing the unsealed piece is an upgrade and the cost (the Ancient Adena at `AncientAdenaPrice` plus the sealed piece's sale price) is within its gear budget, or when the unsealed piece sells for more than it costs (never at these prices). A piece the live body cannot put on (a clan rank gate, the rule behind the body's `canEquip`; the Apella armor) is no upgrade, so the Ancient Adena is never spent on it, cold or hot. While he is spawned and the bot could reach him (it may use him, may enter and suits his dungeon, and can pay the gatekeeper), such a bot does not sell the sealed pieces it would unseal nor the Ancient Adena it saves for them.
- **Cold:** on leaving town with the Ancient Adena for it, the bot takes the way (gatekeeper, as for a quest hunt) to the Catacomb where he stands now, walks from where it lands to his real spot (timed by the travel code), and the multisell entry is done on its bag: the Ancient Adena and the sealed piece leave, the unsealed piece comes in and is put on if it beats what it wears. The Ancient Adena's value goes to the ledger as `Sealed gear unsealed`. A walker whose Blacksmith has despawned or moved (more than 1,000 units from where it walks to) stops and hunts, keeping everything. The ledger shows the Ancient Adena the priests give (`Ancient Adena from seal stones`) and what is spent here (`Sealed gear unsealed` and `Dual swords made by Mammon`, place `Mammon`, `Sealed gear unsealed` booked under the sealed piece, `Dual swords made by Mammon` under the dual).
- **Hot:** the live character walks to the Blacksmith's real spot in the dungeon; the exchange on arrival is the same row exchange (a live bot's bag is its row, as at the priest), so a handoff in either direction cannot do it twice.
- **Merchant:** a bot with the Ancient Adena for his cheapest good looks at what he sells on a town visit, and buys only what the bot economy already wants (shots, potions, recipes, or a gear upgrade) below its market price. Nothing he sells qualifies at this server's prices (a Blessed Scroll of Escape costs 150,000 Ancient Adena), so the log says it skips him.
- Shortcuts: the Merchant trip is not built; a bot already hunting in a dungeon when the Blacksmith moves in notices at its next arrival there; the exchange is done on the bot's row, not through a multisell packet.

**Known limits.**
- No bot votes in the server's own seal count; the bots' contest covers Strife for the bots' sieges. On a weekly schedule a member's handed-in stones still add to its side's real stone score.
- A bot inside a dungeon without a Scroll of Escape gets out for free; the walk to its priest inside a town takes no time.
- The Dawn fee is paid in adena; bots never use the Lord's certificate.

## Bot fishing

A bot setting off from a town to hunt goes fishing instead, `BotFishingPercent` in 100 (once per departure, when it can buy ten lures), for `BotFishingMinutes`. Only its game daytime catches fish: the green lure is an ordinary lure, which catches nothing at game night (00:00 to 06:00, the first real hour of every four), so a trip that would be mostly night is not taken.

- Cold: the trip is played on paper with the server's fish tables (`ColdFishing`): fish of the level its Fishing Expertise allows, one Low Grade green lure bought per cast at its reference price, about three casts in four landed. The fish go into its bag like loot.
- Hot: it walks to the nearest fishing spot within 20,000 of the town (`FishingSpots`, a stand point just outside a fishing zone corner), equips a rod and casts with the fishing animation; the catch is the same paper roll.
- Fishing Championship: only the first `BotFishingChampionshipCatches` catches of a week enter it under the bot's name, so bots do not fill the ranking; a bot among the week's winners takes its prize.
- When the trip ends (or the server restarts mid-trip) the bot walks back to its town, where the fish are sold or stored on the usual town visit. A bot invited into a player's party stops fishing and hunts with them.
- The town traders do not buy fish: bots sell them to the NPC vendor, so fish never fill the town stock. A store shows at most one kind of fish (for fish already in a town's stock).

## Gamblers: lottery and Monster Race

About 8 in 100 bots have a gambling streak (`BotLottery.isGambler`, the same bots for both games). On a town visit a gambler may buy a lottery ticket (a ticket seller town) and may ride to the Monster Race Track (`BotRace`). Both keep the ticket as a real item (lottery 4442, race 4443) on the bot's character, live when hot and a stored row when cold, so the server's own draw or race result sees it and it survives the hot and cold handoff. A claim deletes the item before it pays, so a ticket cannot pay twice. Stakes are at most 2% of the bot's spare adena; the chance per visit is 20%; `BotLottery` and `BotRace` in `config/module.ini` (default `True`) switch each game off (the race also follows the server's `AllowRace`). Off, the lottery buys no ticket but still pays one it holds; the race trip is not made at all, so a race ticket it holds waits until the switch is on again.

The race trip: from a town whose gatekeeper goes to the track (all but the Elven, Dark Elf, Dwarven and Orc villages and Talking Island) the bot takes the free ride, walks to the Race Manager, claims a ticket whose race is over by the result the server recorded (`MonsterRaceManager` history, `RaceManager.payout`), and bets on a random lane with a stake from the Race Manager's table while the server takes bets, then rides back. A trip that paid and bought nothing is not repeated for 30 sim minutes. The visit after a ride back skips the gambling rolls. A ticket older than 14 sim days is paid if its result is still in the server's history, else dropped.

Shortcut: the hot walk to the Race Manager is almost never played. The teleport takes the bot away from the players near it and the next scan cools it, so the cold trip finishes it; it only plays out when a player stands at the track. A hot bot that overruns its walk by 3 minutes bets where it stands.

## Fishing rewards (BotFishingRewards)
Fishing (`BotFishingPercent`) catches fish and treasure chests; what they are worth is read from the data (`FishRewards`): they open by double click into oil, scales, gems or bones, the Fishing Guild member exchanges those for Proofs of Catching a Fish (multisell 009), and the proofs buy Expand Inventory and Expand Storage (+6 bag or warehouse slots a level, `fishingSkillTree.xml`).
- **Cold.** On a town visit (`ColdLife.fishingGuild`) a bot opens a catch and exchanges what it gets only when that is worth more than selling it (a proof counts as the next expansion's value, 100,000 adena a slot, spread over its price in proofs) and only when its bag is crowded or it already holds proofs, then learns the levels its proofs pay for. Proofs are never sold.
- **Hot.** The live character settles it the same way on the row at its town visit (it does not walk to the guild member). The Proofs ride with it: `HotColdHandoff.mirrorProofs` keeps the live count equal to the row's. A hot bot sent to a fishing spot walks there first, and gives the trip up after 10 minutes.
- **Switch.** `BotFishingRewards` in `config/module.ini` (default `True`); off, catches are only sold (proofs it already holds stay).
- **Shortcuts.** Every town counts as having a Fishing Guild member; the skill conditions (10 free slots, 80% weight) are not checked; the slot value is one constant, not a per bot figure; proofs are kept forever by a bot below level 10 or with every level learned; a failed data read caches empty data until a restart.

## Cursed weapons (Zariche, Akamanah)

Cold bots take part: before this, only a live player's kill could drop one, so nobody saw them. Turn the drop rate up with `CursedWeaponDropRate` in `config/General.ini` to test.

- A cold bot's hunting kills roll the drop at the weapon's rate, and it picks the weapon up at once (as an offline holder; a cold bot that never went live gets its stored character made for it).
- A bearer meets the other cold bots hunting its zone (`ColdCursed.fights`) and fights them: it wins most fights against its own level (`ColdCursed.bearerWins`); losers pay a death. A bearer that dies loses the weapon: it vanishes at the weapon's chance, else the bot that killed it, or another in the zone, takes it up.
- A bearer that goes live keeps the weapon equipped (it is equipped on load). Hot bots attack any bearer within 700 and run for a dropped weapon within 1500.
- Shortcut: cold bots never fight a hot bearer, and the encounter and win numbers are estimates.

## Market board

A Community Board tab (`_bbsmarket`, FPC-594) built in the core (`MarketBoard`, called through
`LivingPopulationManager.marketBoard`). Three tabs, each row with the item's own client icon:

- Buy: every line the bot stalls and town trader stalls sell (see `BotStalls`), the crafters' two shot shops (Gludio for D, Giran for C and up), and every open player sell store in a town
  (offline trade stores too, FPC-597), with price, count, seller and town. Find marks the stall or store on the radar.
- Sell: the buy order stalls, what each bot pays and how many it still wants, and the open player buy stores.
- My orders: the player's craft job on top (the piece, the crafter and its town, queued, waiting for a yes, being made
  or ready, and what is left to pay), then the player's own buy orders (see "Players' buy orders"): post, cancel, and
  collect what hunters brought.
- Craft: what the gear crafters can make now, each from the crafter that quotes it lowest, with its name, town
  and price: gear by the piece, and materials, shots, arrows and other crafted goods by the craft (the row shows how
  many one craft makes, "x20", and the price is for all of them). The amount box above the list sets how many of a
  material or shot to order (blank is one craft). Order sends that crafter the craft order, the same as whispering
  `order <item>` to it; the answer comes as a whisper.

Search by name, filter by town and grade, sort by price or name, 10 rows a page. Without BotStalls the first two tabs
list the player stores only. Read-only apart from Find and Order.

## My Clan board

A Community Board tab (`_bbsmyclan`, FPC-753 to FPC-758) for a real player's clan with living bots in it, built in the
core (`ClanDeskBoard` draws it, `LivingClanDesk` runs it, `PlayerClanRules` holds its rules). It uses the same button
skin as the Market tab, so it looks the same on Interlude and Classic. Six tabs:

- Members: the clan's living bots, best level first, with class, level, role (Tank, Healer, Buffer, Damage) and what
  each is doing. Party invites the bot to your party (a clan mate joins without being talked into it, FPC-607); Raid
  sends it to your newest allied party of living bots with room, or forms one; Info shows what it wears, what it
  carries and which warehouse pieces it would put on; Dismiss (with a confirmation) removes it as the server's own
  dismissal does.
- Parties: your party and every allied party with each member's level and health, Hold, Follow and Assist per party
  or for all, Dismiss per allied party. Clan raid party forms an allied party of up to nine of your clan's bots near
  your level (a tank, a healer and a buffer first); Any bots party is the old "raid party living". Save lineup keeps
  which bots are in which party; Restore lineup invites your party's bots and, once you lead a party of two, forms the
  allied parties again. The lineup is saved to disk and survives a restart.
- Recruit: clanless living bots by role, near your level or all, with an Invite button. The answer uses the same
  chance as an invite in the world (`ClanInviteAcceptPercent`, with what the bot remembers of you). A bot that
  resents you, left your clan lately, is still under a clan join wait, or was asked lately (`PlayerClanRecruitWaitHours`)
  is not listed. The bot whispers its answer.
- Warehouse: the gear in the clan warehouse with the bot that gains most from each piece, and Give to hand it to
  that bot, who puts it on. A bot in the world shows as "(in the world)"; Give moves the piece into its live bag and it
  puts it on at once, kept as your gift. The leader's switch "bots take upgrades" lets the
  clan's bots take warehouse gear on their own, a player's deposits too, and put gear they outgrow back in for a
  clanmate, as living clans do (`ShareGear`).
  The leader also picks the share of their hunting adena the clan's bots pay into the clan warehouse (0 to 50%, or Server
  for `PlayerClanTithePercent`, FPC-777); it is kept with the clan's other choices.
- Goals: the leader keeps up to five stock goals, for example "keep 500 Animal Bone". Buy spends the treasury at
  player stores, the town stock and NPC shops within the price per piece and `PlayerClanGoalTreasuryPercent` a pass;
  Farm sends the clan's bots (or the bots named) after it, and they put what they find in the clan warehouse; Auto does
  both; Craft has a clan crafter that can make it craft it from materials the clan gathers (and buys after
  `CraftBuyAfterHours`). A goal stays until cancelled; Pause stops it.
- Raid loot: Retail, Clan warehouse, or Warehouse with bots taking upgrades. The warehouse rules apply only to a raid
  boss's own drops, when the raid's leader (the command channel's, else the party's) is in the clan and most raiders
  within `PlayerClanRaidLootRange` of the boss are its members. Each piece is told to the clan's online players.

Leaders' choices (settings, goals, lineups) are kept in `game/log/LivingPopulation-player-clans.txt`. Settings are in
`clans.ini` (`PlayerClanDesk` and the `PlayerClan*` keys). Needs the living clans to run; a living clan's own bots are
run by their clan, not from this tab.

Recruiting in chat (FPC-760): a clan member who may invite says in shout or trade chat that the clan recruits ("Dawn is
recruiting", "we recruit healers 40+", "recruiting tank lvl 20-35", "lfp to join my clan"). The roles (tank, healer,
buffer, damage, mage, archer, dagger, crafter, spoiler, and class names like bishop or sps) and the level range are read
from the line. Up to `PlayerClanRecruitOffers` clanless bots that fit and would say yes whisper an offer; a yes whispered
back takes the bot into the clan. A whisper like "join my clan" or "wanna join us?" to a clanless bot asks it with the
same chance. Such a line is no longer read as a party call or as a player looking for a clan. `PlayerClanChatRecruit`,
`PlayerClanRecruitOffers` and `PlayerClanRecruitAdMinutes` in `clans.ini`.

Clan chat answers (FPC-761): living bots in a real player's clan (theirs, or a living clan the player joined) answer
what the player says in clan chat: a hello, a goodbye, thanks, news (a level up, a drop), "where is everyone", a
question, plain talk, and a call for a party or for help. For a party call the mates in party level range and free say
yes, and an "ok" or "inv" from the player in the next three minutes invites them; one mate says no when none can. A
line that names a mate gets that mate's answer. The brain words the answers (mode `CLANCHAT`) when it is up; otherwise
the prewritten `data/living/lines/clan.reply.*.txt` lines are said. `ClanChatReplies` and `ClanChatMaxAnswers` in
`module.ini`.

Clan mates talking (FPC-762): while a real member of the clan is online, two living mates now and then trade three lines in
clan chat (an opener, an answer, a goodbye) about the starter's level up, good drop or death, the ground they both hunt,
the clan, or small talk. Brain mode `CLANCHAT` (kinds `MATE_OPEN`, `MATE_REPLY`, `MATE_CLOSE`) when it is up, else the
town talk lines `data/living/lines/talk.*.txt`. No talk starts within a minute of the player chatting in clan chat.
`ClanChatTalk`, `ClanChatTalkChancePercent` and `ClanChatTalkGapMinutes` in `module.ini`.

## Work Orders

A Community Board tab (`_bbsworkorders`) that shows the server gear plan: every tradeable B, A and S weapon and armor
piece that can be had, with its sources, read from the server's own data on first open (`GearSources`, built by
`LivingPopulationManager.gearSources`). A grade page lists the pieces with their best source; a piece's page lists
all of them: town vendors with their price, crafts with the recipe's success rate, craft level and expected material
cost per piece (ingredients at reference price, divided by the success rate, since a failed craft eats the
materials), exchanges (multisell: Pushkin's dual swords, Mammon's unsealing) with what they take, monster drops and
spoils with their chance per kill at the server's rates and the monster's zone, and raid bosses at the raid drop rates.
Chests, Dimensional Rift invaders and feedable beasts are marked, since nobody hunts them the usual way. A craft links to
its recipe's own sources. Quests are not read, so a recipe with no other source is shown as a possible quest reward. Read-only: nothing here changes what bots do;
it is the first step of the CraftManager (wanted items and bounties come later).

## Dyes (BotDyes)
Hennas (symbols) are the server's own (`hennaList.xml`, via `HennaBook`); `BotHennas` holds the rules (which dye, how many slots by class tier).
- **Cold.** On a town visit in a town with a Symbol Maker (`ColdLife.shopHennas`), after its gear, a bot fills its free henna slots with the dye its role scores best among those its class may wear, within what is left above its reserve; the dye price (the item plus the fee) comes from its adena and goes in the ledger. The symbols add to its stats in the cold combat body. At a class change (`dropHennas`) it takes off the symbols the new class cannot keep and pays the cancel fee as far as its purse reaches.
- **Hot.** The row decides in the same town visit; `PhantomManager.livingSyncHennas` then puts on or takes off the symbols on the live character (`Player.addHenna` and `removeHenna`, so the server's own rules and the single net fee apply), and the live symbols are read back into the row at capture.
- **Per class.** Each class wears its own symbols, as on retail: a new subclass starts with none, and the main class's symbols come back when it switches back (kept in the row's counters over a restart). No dyes while it saves for a paid quest stop. A real player's character on autopilot never draws, drops or syncs symbols: they are the player's choice.
- **Switch.** `BotDyes` in `config/module.ini` (default `True`); off, no bot draws or drops a henna, cold or hot (symbols already worn stay).
- **Shortcuts.** The dye is bought at its list price in the same stop, with no walk to the Symbol Maker and no dye stock in the grocers; the dye items the server hands back at a class change are not kept (the row tracks no dyes); the Symbol Maker towns are listed in `HennaBook`, not read from the spawns; a dye a live character cannot take (class, no free slot) is skipped with a log line.

## Merchant (shot crafting)

An Artisan, Warsmith or Maestro cold bot supplies the D to S soulshots and blessed spiritshots that no NPC shop sells (`MerchantCrafting`, settings in `module.ini`).

- **Demand.** Each town records the shots its hunters fire and want per hour (`LivingPopulationManager.shotDemand()`). Every hunter's D shot demand is counted as Gludio's and every C shot's as Giran's, and the Merchant reads it there. It is saved to `LivingPopulation-shotdemand.txt` next to the snapshot (on every snapshot and on stop) and loaded at start, with the downtime left out, so a restart does not lose it.
- **Recipes.** It learns the Soulshot D/C and Blessed Spiritshot D/C recipes by buying them from the towns' stock at their reference price (the owner is paid), travelling by gatekeeper to the town that holds one. A crafter also learns a recipe it finds while hunting, on its next town visit, instead of selling it: a gear recipe of its trade whose grade and craft level it can make now, or a shot recipe of its trade its level allows. The recipe is used up (Market view move "Recipes crafters found and learned"); any other recipe stays loot. Recipe ids 1804 to 1808 (soulshots D to S) and 3953 to 3957 (blessed spiritshots D to S). B, A and S take Create Item 6, 7 and 8 (levels 49, 55 and 62).
- **Trip.** It buys the materials in Giran (Soul Ore, Spirit Ore, crystals at their production cost), and crafts them there at once, as a player crafts where it stands (a batch under `MerchantIsleMinCrafts` crafts is made wherever it shops). The mana cost of crafting is skipped: the materials leave its inventory and the shots replace them. It then sells in Giran (C) or takes the gatekeeper to Gludio (D) and puts the shots on sale. Until 2026-11-20 it sat `MerchantCraftMinutes` on Devil's Isle and read a Scroll of Escape back; that trip is gone. The town's fake-player vendors sell them, never below production cost plus 1 adena. Unsold shots do not clear from the stock.
- **Craft goal.** The Merchant's shot business is a planner goal, not only something she does when she happens to be in town. When the hunters want shots nobody has on sale (or a recipe she can learn is in stock) and she can afford it, the planner sends her to town at priority 55: below her own supplies (potions, soulshots), gear and a zone change, above the trainer. It is blocked, and she keeps hunting, when she carries unsold goods or has no Scroll of Escape for the isle; there is no errand at all when the stock on sale already covers the demand, no money, or no recipe in reach, so she does not loop. A hunter's gear order is a craft errand too: with a wish quoted and the materials in reach she makes the trip for it, under the same blockers. A bot with no potions and no money to buy any is not picked for a raid.
- **Price.** Never below production cost plus 1 adena. While a shop holds fewer shots than hunters want for `MerchantHoursOfStock` hours, the price is up to `MerchantMaxMarkup` (default 50%) above that, falling linearly as the shop fills; once it holds enough the price is the floor.
- **Shops.** The shots are sold by two named phantoms, SatDShots in Gludio (D) and SatCShots in Giran (C); the town's crowd vendors do not sell them. The Merchant is a dwarf named Sateya, born at level 1 as a Dwarven Fighter, who becomes an Artisan.
- **Travel.** Sateya pays no gatekeeper fee between towns (a merchant moves money by alt and goods by warehouse).
- **Priorities.** From level 20 it covers all D demand before it spends adena on its own gear; at level 40 it takes on C, still D first, and so on up to S: the lowest grade's demand first. B and better crystals cost `MerchantBCrystalCost`, `MerchantACrystalCost` and `MerchantSCrystalCost` (the cheapest gear of the grade per crystal it breaks into, plus 10% tax). B and better shots sell in Giran.
- **Simplified for the first version.** The Merchant's trips between towns (Giran for materials, Gludio to sell) cost no gatekeeper fee. This stands in for how a min-maxing merchant plays: a character under level 41 uses the free gatekeepers for the shopping trips, and the warehouse or a second account moves goods, so the real merchant pays almost nothing to move. Modeling that alt and warehouse network would add a lot of complexity, so the first version just charges nothing.
- **Her class path.** She crafts as an Artisan (level 20), a Warsmith (level 40) and a Maestro (level 76). Her class change comes first like any bot's, before her shopping and crafting. After a crafting trip she visits her trainer for any skills that wait, since crafting comes before the trainer in the town errands.
- **Not yet.** Hunters do not buy from these shops yet (they hunt without shots when out); the Merchant does not drop its trips when it is a live character.
- **Buying.** A bot that fires D or better shots (blessed spiritshots for mages from D grade on, since only blessed ones are made) buys them only from the shops: at the grocer they are not for sale. When it needs shots and the shop in Gludio (D) or Giran (C) holds a worthwhile batch, it goes there by gatekeeper (the usual fee above the free level), buys what it can afford above its reserve at the shop's price, and the shots leave the stock and the price goes to Sateya. With the shop empty it hunts without shots, as it always has. Stock of earlier-grade shots it holds when its weapon grade rises is not converted.
- **Outgrown shots.** With town traders running (`BotItems` on) old shots sell to the trader, see "Supplies by grade". Without them, when the shots a bot fires change (a weapon upgrade, a class change), the shots it still holds are no use. D and C shots go back to the shop that sells them: they leave the bot, go onto the shelf under Sateya's name, the bot is paid the price the shop sells at now, and that adena comes out of Sateya's purse (it cannot go below zero). Any other old shots (no grade and the like) are sold to a vendor at half the reference price. Every sale in SatDShots or SatCShots pays Sateya, whether the shots were her crafts or buy-backs.
### Gear crafting (`MerchantGearCrafting`)

Sateya also crafts armor and weapons, on order. It runs after the shots: when the shots need nothing, she turns to the orders. There is no gear shop; the hunter and Sateya meet and trade.

- **The book of orders.** A hunter that still wishes for a better piece it can wear (the cheapest good upgrade it could not afford) puts a wish in the book (`GearOrders`), with what it can spend. It only counts if she can craft that piece **right now**: her Create Item level reaches the recipe's (levels 5, 20, 28, 36, 43, 49, 55, 62, 70 give 1 to 9), the grade is open to her, the recipe is hers or is in a town's stock or a vendor shop, every material is in a town's stock or a vendor shop, and her price would be under the piece's reference price and under any vendor shop's price. The book is saved (`LivingPopulation-gearorders.txt`); a wish she is working on is never dropped, and a wish nobody refreshes is dropped after `MerchantWishHours`.
- **Priority.** She works the wishes strongest hunter first (highest level, then oldest), so the biggest upgrades get the first grab at her time and at the materials in the town stock.
- **Quote.** For the order she rolls the share of the reference price she pays for stock between `MerchantStockShareMin` and `MerchantStockShareMax` (0.6 to 0.8; the owners of the stock are paid that, a vendor pays 50%), recalculates the cost with it, and quotes the cost plus 10%. What the stock lacks she buys from the vendor shops (the lowest buylist price). A recipe she has to buy is added to the price of that first piece if the hunter can afford it, else 20 to 33% of its cost, so the next crafts bring it back. She goes ahead only if the hunter can pay the price.
- **Advance.** She lays out only what she can afford above her reserve. If she cannot cover the materials, the hunter advances her the difference (it is taken from the hunter at once and counted against the price). If the order goes stale, the advance is returned.
- **One at a time, and slow.** She crafts one order at a time. A craft takes `MerchantGearCraftMinutes` (45) at Create Item level 1, shorter as the level rises (to a quarter), and longer for a recipe near her limit.
- **Travel.** She walks the towns that hold the stock (`MerchantShopLegSeconds` a town: the walk to the gatekeeper, the teleport and the shops), with no gatekeeper fee (a level 1 did the walking), crafts in the last of them, then takes the piece to Gludio (D) or Giran (C and better) and waits `MerchantMeetMinutes`.
- **The trade.** The finished piece is parked in the sale town's stock under her name, reserved for the hunter that ordered it. The hunter sees the order at its next town visit, pays the gatekeeper if it is somewhere else and can still afford what it owes (the price less its advance), goes to the town and buys the piece like any offer: it leaves the stock, she is paid, the order closes. It is one transfer, so two hunters cannot take the same piece. A piece nobody comes for in `MerchantReadyHours` is sold to a vendor at half its reference price and the advance is returned.
- **Reagents.** The town stock clearing (only with `BotItems` off) never takes crafting reagents or recipes, her shots, or her parked gear, so it does not starve her. A finished piece is always taken from her own listing, never a hunter's or the trader's copy of the same item.
- **Reserves.** She keeps `MerchantWorkingCapital` adena (default 3,000,000) for crafting and shots before she spends any on her own gear or skills, and spends only `MerchantUpgradeShare` (default 0.5) of what is above that plus her usual operating reserve.

- **Staying cold.** Sateya is a live character only while she hunts or walks to her zone: her town business and trips run cold, so a player walking up to her cannot break one. If she is live when she leaves the hunt, she cools.

## Lottery (BotLottery)
About 8 in 100 bots have a gambling streak (`BotLottery.isGambler`).
- **Cold and hot.** On a town visit (a ticket seller town) a gambler with no ticket rolls 20 in 100, and buys one ticket of at most 2 in 100 of its spare adena at the server's price, with five picked numbers. The ticket is a real Lottery Ticket item (a stored row of the bot's own character when cold, an item on the live character when hot), so the server's draw counts it and the price joins the jackpot; a prize is paid by the server's `checkTicket` rules once the draw is over. One ticket at a time. A ticket from a reset lottery, gone from the bag, or older than 14 days is dropped unpaid. The bag sweep keeps a gambler's ticket.
- **Switch.** `BotLottery` in `config/module.ini` (default `True`); off, no gambler buys a ticket, and one it holds is still checked and paid.
- **Shortcuts.** Blocking database calls on the cold tick (about 3 queries per gambler visit); a ticket of the first version without an item id is dropped.

## Raid parties

Raid bosses are hunted by the cold bots themselves, no bot decides it. Every `RaidCheckMinutes` the module looks at each raid boss of `RaidMinLevel` to `RaidMaxLevel` that is up, highest level first. It builds a team from the cold bots that are hunting, have a Scroll of Escape and are `RaidLevelsBelow` below to `RaidLevelsAbove` (8) above the boss's level (never more than 8 while the server gives the raid curse, which strikes 9 or more levels above a boss): the sturdiest tank, the best healer and buffer, then the strongest damage dealers, the smallest party of `RaidMinParty` to `RaidMaxParty` that clears `RaidMinWinChance`. If none does, the boss waits.

- **The fight** (`RaidPlanner`): the team's damage (each class's rotation against the boss's defence, from the zone combat model, with shots, the baseline buffs every cold bot is taken to have, and the team buffers' multiple on top) over the boss's HP gives the fight length. On cold sim 4.0 (`ColdModel = 4`) a member's damage, shot use and heal come from its own body instead: its damage window (`ColdRotation.damageWindow`: its hunting timeline against the boss, with the same skill picks, cast and reuse times, MP, shots, charges and kept self buffs, while someone else holds the boss so it is never hit, run for 300 s so a bot whose MP runs dry shows the pace its regen pays for) with and without shots, and a healer's best heal for others as a 4.0 party measures it, as often as its cast time, reuse and MP over the same 300 s allow. Its servitor, cubics or pet are out in the window as in a hunting fight (its own pet, or crystals for them), and a healer's heal is read on a near-empty patient, so it is not cut at half the healer's own HP. HP and P.Def are its body's with the self buffs and stances it keeps up in the window (a stance, or a buff lasting at least its reuse). Buffs are measured the 4.0 way too, as a 4.0 party measures them: the buffs every member of a party of 9 casts on the others (`ColdParty.buffsOf`; a party buff on its giver too, the best per abnormal type) go on each member's body, and the member's gain is its shot damage window, HP and P.Def with them over without; each member gets its own party's gain (a buffer only buffs its party of 9), with no cap on the damage gain (they are real measured buffs; owner decision), and the boss's experience is split by each member's damage with its gain. On 2.0 every bot keeps its free baseline buffs and the buffers' gain over that baseline multiplies the whole team's damage, capped at the planner's buff cap (1.8), as before. The measuring runs off the resolver on one low-priority thread (`LivingPopulation-RaidMeasure`): a bot whose 4.0 numbers are not measured yet sits out that raid pass (it is never mixed in with 2.0 numbers), only the gains of the team the planner finally picks are measured (that team waits a pass until they are), and the log says how many measurements are queued whenever that changes. After each measurement the thread sleeps as long as it took, so the resolver keeps at least half the lock the bodies share. The numbers are kept per body (dropped with it) and boss; the bodies with a party's buffs on, made only for this, live in a cache of their own (`RaidMaxParty` of them) so they never push a hunting body out; the boss bodies live for the server's life. A measurement that fails is logged, the body it ran on is thrown away and built fresh, and a body and boss that fail 3 times are left out of raids for `RaidCooldownMinutes` (a changed body, new level, skills or gear, is tried at once). After the fight a 4.0 member uses shots at the rate its window fired them. Potions are still 2.0's (the boss's finisher-range HP, a raid longer than the window and the other simplifications are the `shortcut:` notes in `ColdRotation`, `RaidPlanner` and `LivingPopulationManager.RaidHost`). When the clan weight (`RaidClanWeight`) puts a clan's weaker members in seats so the team cannot clear `RaidMinWinChance`, the team is planned again on strength alone instead of the boss waiting (only when some candidate is in a clan). This changes 2.0 too (the default weight is 3): it fixes a boss waiting although a team exists, and is owner-approved. What hits the party comes from the boss's own data: its plain hits and its single-target damage skills fall on the tank, its area skills on every member, and its minions (the `Privates` list) hit the tank until the party has killed them, which it does first (their HP is added to the work). A skill is used once every `RaidBossSkillSeconds` (or its reuse, if longer); a magic skill is turned to the P.Atk scale with the magic damage formula. `RaidBossBurst` multiplies all of it (1 = as modeled). The healers heal the tank first and then whoever the area skills hurt, with their mana lasting four minutes at full strength. The team wins if the tank (and the rest of the party) outlast the fight; fights longer than `RaidMaxFightMinutes` fail. The win chance runs from 0 at 60% of the fight length to 1 at 140%. The model is deliberately on the optimistic side (perfect healing, minions held by the tank, no stuns, holds or debuffs, no minion skills or respawns).
- **Supplies**: shots and potions work the same way in a raid and in normal cold hunting. A stock lasts as long as the bot uses it: a member does its shot damage while its shots last and its plain damage after, and drinks potions (healing itself) only while its potions last, so a bot with one shot or one potion gets the effect for a moment of the fight, not all of it. The planner sees this when it picks the team. What is used is then taken from the stock: shots at the hunting rule (one volley per attack, the grade's shots each) and recorded as demand in the shop the bot buys them in, so Sateya's production sees it; potions at the bot's hunting rate. In normal hunting the potion help to the kill rate is scaled the same way, by the share of the span the stock covers (it used to be all or nothing on having any). A shadow weapon wears by the clock, so the hours of a raid count toward it.
- **Saved right away**: when a party leaves and when it comes home (win, wipe or turned back), each member's row is written at once, not at its next resolve.
- **Who is free**: a bot with its class change to do (quest under way, or its level due) is not asked. Its other errands (gear, skills, a zone move) do not hold it back, since a raid is rarer and pays more; it stops at the nearest grocer first and stocks up on potions, shots and scrolls (no gear), as a player would before the fight.
- **The run**: the party leaves hunting (activity `raiding`, cold the whole time), gathers `RaidGatherMinutes`, walks to the boss and fights. When it ends, every member reads a Scroll of Escape to the nearest town and runs its normal errands there.
- **The loot** (`RaidLoot`): the boss's real drop list is rolled once at the server's raid rates, with the server's raid level gap check (Rates.ini `DropRaidMinLevelDifference` and the rest, items and adena alike; a Halisha shadow, a Monster, takes the normal `DropItem`/`DropAdena` gaps) at the party's highest level, as the server takes its party leader's level. Adena is split equally. The items are split as evenly in value as whole items allow, as cooperative players would: the most valuable item goes to whoever holds the least so far. Each member's items go into the town stock under the member's own id, so they sell in the shops and pay the owner. With `BotItems` and `TownStockShops` on, special loot (no NPC shop sells it, and it is D grade or better gear or a recipe, scroll or book) is sold to the trader of the raid's town at once at `RaidLootPricePercent` (80) of its reference price, paid once and over any cap; the rest goes into the member's bag and is sold, stored or kept on its town visit like hunting loot. Before that, each piece of gear goes to the member who would put it on and gains the most from it (a piece its owner can use stays), and that member wears it at once; only a piece no member can use is sold or bagged. Experience and SP are shared with the party bonus.
- **Deaths**: on a win a member dies with a chance that grows as the margin shrinks; on a wipe all die, with the usual experience loss and recovery. A party that wipes goes again once with the same members (`RaidRetries`, each wipe costs every member the usual death); if it wipes again it is disbanded, and each of its members stays out of every raid party, for this boss or another, for `RaidCooldownMinutes` (30). The boss itself can be taken by another party at once.
- **The world boss** (`RaidWorldSync`, on by default): a party only goes for a boss that stands alive in the world with no player within 3000 units and nobody fighting it, and a win kills the real boss with a command kill, so the server's own respawn timer starts and a player later finds the same state. If a player kills the boss or comes to it while the party is on the way, the party turns back with no loss. A raid does not survive a restart: its party goes back to hunting.
- **Without the sync** (`RaidWorldSync = False`): the module keeps its own respawn clock (the spawn table's delay and random), saved in `LivingPopulation-raids.txt`, and the boss in the world is never touched.
- **Live raid parties** (`HotRaids`, off by default, experimental): with the sync on, at 1x and room under the hot ceiling, a party of 2 to 9 going for a world raid boss (not a grand, altar or quest boss) fights it live when its fight time comes, wherever the player is: the bots appear about 1100 from the boss, form a real party under the planned tank, rest to 90% HP and 75% MP while their healers and buffers buff the party (20 to 150 seconds), kill the aggressive monsters near the boss one at a time under the leader (at most 4 minutes, then up to 45 seconds of rest), the tank pulls and they fight. When one of those monsters is more than `HotRaidAreaLevelGap` (5) levels above the party's average level the raid is not fought live and the paper fight decides it (0 turns the check off). The raid level window also keeps members within 8 levels of the boss's minions, whose raid curse strikes like the boss's. The raid is won when the boss dies, lost when 2 of 3 bots are dead, the boss gains nothing for 4 minutes or the fight passes `HotRaidMaxMinutes` (20), and called off with no loss when the boss is taken. The party picks up the real drops (no paper loot or experience) and goes home with a Scroll of Escape. `HotRaidMaxParties` (1) caps live raids at once. A live raid does not survive a restart.

- **Raid tracking**: every fight is recorded per boss (a retry counts as a fight) with the win chance the model gave its party: fights, wins, the wins expected, the average party size, fight length and tank margin, and the latest 20 results. Saved in `LivingPopulation-raidstats.txt` (kept across restarts) and written as `LivingPopulation-raidstats.json` next to the snapshot, bosses sorted by how far their recent results are from the model. A boss is flagged as an outlier when, over its latest 8 to 20 fights, the wins are more than about 2.3 standard deviations from the wins the model expected: "deadlier than the model says" (for example 20 failures at an 80% chance) or "easier than the model says". The server log gets one `raid outlier` warning when a boss becomes one. Use it to find bosses the fight model is wrong about and to tune `RaidBossBurst` and `RaidMinWinChance`.
- **The win chance** (`RaidMinWinChance`, 0.8 by default): the chance of winning a team must have before it goes. Lower it and parties take on harder bosses and wipe more. It is read at start, so restart or reload the module after changing it.
- **Higher levels**: `RaidMaxLevel` (87 by default) and `RaidMinLevel` decide which bosses are open; any range works without code changes. Grand bosses are a different npc type and are not taken, except with `RaidWorldSync` and `BotGrandBosses` both on (`RaidDirector.GRAND_BOSSES`); `RaidExcludeBosses` is a list of other boss ids to leave alone. The bosses player quests need (Barakiel for Noblesse, the four Fate's Whisper bosses, the clan reputation and fame bosses, the Ketra and Varka commanders, and the ones in Skirmish with Orcs and Subjugation of Lizardmen) are left alone for players' sake (`RaidDirector.QUEST_BOSSES`, a command kill runs no quest hooks) unless `RaidQuestBosses` is on, and then only for parties holding a bot whose side quest waits on that boss (such a raid, or an altar boss's, may be a command channel like any other). A higher-level boss is taken only when the bots in its level window (`RaidLevelsBelow`/`RaidLevelsAbove`) can fit a team that clears the fight, so the strong bosses simply wait until bots are strong enough. Several raids run at the same time (there is no cap): at each check every boss that is up is offered to whatever ready bots are left, so as one party takes a boss the next party can take the next.
- **Command channels**: a raid of more than 9 bots (`RaidMaxParty`, 45 by default, up to 200) is several parties of 9. Past the first party, each new party takes the next healer and buffer before its damage dealers, and the other tanks fight as damage dealers. A buffer's gain is spread over the parties (it buffs only its own party), and the boss's experience goes to each party and is split with that party's bonus.
- **Grand bosses** (`BotGrandBosses`, True by default): with it off, no bot ever gathers for, buys the entry item of, enters or kills a grand boss, cold or hot, so the solo player gets to them first. With it and `RaidWorldSync` on, all eight are taken while they stand idle (status 0) with no real player in or within 3000 units of the lair: Queen Ant, Core, Orfen, Zaken (at night only: his door is shut by day), Antharas (a Portal Stone for every bot, up to 200 bots), Valakas (a Floating Stone each, up to 200), Baium (a Blooded Fabric each, up to 200) and Frintezza (a command channel of 4 to 5 parties, 28 to 45 bots of level 74 or more, one Magic Force Field Removal Scroll for the leader). A bot without the entry item buys it for 10000 adena (`GrandBossEntry.ITEM_PRICE`) when the party goes in. A win hands the kill to the boss's own `ai.bosses` script so it marks the boss dead and starts its respawn (Baium and Frintezza, not in the world while they wait, get what their script does on the kill). Every write to a grand boss's state (status, respawn) runs on the game thread under the boss manager's lock, and is refused when a real player is in the boss's zone or lair, or has it engaged, at that moment. Antharas, Valakas, Baium and Frintezza still need a team the paper fight says can win, which the bots' levels may not allow. Needs a live test. Queen Ant's nurses come back 10 s after they die and heal her while up, her royals after about 5 minutes, and the minions Core's and Orfen's scripts spawn come back as the scripts bring them back.
- **Minions come back**: in every raid a killed minion returns as the server brings it back (NPC.ini `CustomMinionsRespawnTime`, else `RaidMinionRespawnTime`), so the party re-kills it during a long fight; minions that heal their boss add their healing.
- **Experience in a command channel** goes to each party by its share of the damage, then is split with that party's bonus.

### Dimensional Rift runs (`BotDimensionalRift`)

Switch: `BotDimensionalRift` (True). Off: no party plans a rift run, no bot takes Q634 for fragments and fragments are no longer kept from the trader; a run already under way finishes.
- Cold: now and then (`DimensionalRifts.RUN_CHANCE` of the raid director's checks) a party of enough free Dimensional Fragment holders of one area's level band pays the area's entry cost (the server's `General.ini` costs and minimum party), is checked on paper against the real room monsters (`RaidPlanner.fightWaves`) and, when its win chance clears the raid bar, fights the rooms for their jump timers. Fragments are paid at entry, or refunded when the entry fails. With no fragment source, no bot ever qualifies, so the feature stays dormant. No runs at a fast sim clock (the jump timers are wall time).
- Fragments: a rift-minded bot (30% of clan members, 10% of the rest) in a rift level band that holds fewer fragments than a few runs cost takes Q634 as a repeatable hunt, cold or live (the same `ColdLife` quest planning runs both); its fragments are kept from the trader (`keep`). A bot that gave up Q634 rests 6 hours from it. Fragments are drops in the script, so the quest reward rate does not scale them.
- Hot: a live bot never starts a run and is not drawn into one; Real players and phantoms in the rift are the server's own.
- Shortcuts: only cold bots are sent, nothing walks to the Ziggurat, and room chests, invader skills and respawns inside a room are not modeled; upgrade with a live runner into `DimensionalRiftManager.start`.

### Needs a live test

Gear crafting and the player requests also need a live test, in particular: a craft resumed after a restart, the refund when a player or hunter does not pay, the 10-minute question to a player and its yes/no, the `trade` distance check, a live hunter paying for its piece, and the 4 to 10 order streak and the rest after it.

None of the raid code has run on a server yet. The first thing to check is the command kill: a win calls `doDie(null)` on the real boss, which should drop nothing in the world (the party's loot goes to the town stock) and start the server's own respawn timer through the raid boss manager. Check that the boss is gone, that the respawn comes back at its normal delay and that no reward is given to anyone. Then watch the first few raids: how many bosses are taken at once, the wipe rate at the chosen win chance, and the experience a raid pays.

### Gear crafting: player requests and safety controls

- **Player requests**: a player whispers any gear crafter (Sateya, or any Artisan line bot whose trade is gear or both) `craft <exact item name or item id>`. The crafter answers for itself: its own craft level and the recipes it knows, and it crafts, whispers and trades as itself. A player has one craft job at a time, with one crafter; asking another crafter meanwhile gets "your craft job is with ...". Requests saved before this are Sateya's. The rest of this section says "she" for whichever crafter took the job. A player whispers Sateya `craft <exact item name or item id>` (the name must be exactly as the game shows it; she cannot guess, and says so). If she can make it now (her craft level, the recipe and materials to be had, the price within the player's adena), she sets the town stock it needs aside for that player (a ledger: other orders cannot count it) and tells the player the price. A player's request goes ahead of the hunters' queue. Her reply warns the player to keep the adena on hand (she checks it when she starts and when it trades), that an unpaid order is cancelled an hour after it is ready, and to use the item id if the name has odd characters. If she is in the middle of a craft she says she is busy and will message the player when she has finished the current job and started theirs. If she cannot make it, the player may ask again after 5 minutes. When it is ready she whispers the player and names the town where it waits (Sateya's: the sale town, Gludio for D, Giran for C and better); the player goes there and within 3000 units of her (of the town's arrival point if she has left), whispers `trade`, pays what it owes and receives the piece. Materials, shots, arrows and other crafted goods that are not worn can be ordered too, by number: `craft 50 Steel` (a bare `craft Steel` is one craft). The number is rounded up to whole crafts (`craft 30 Cord` makes 40, two crafts of 20), at most 100 crafts a job; the whole stack is one job, takes the time of one craft, and is priced as a whole (each piece still under its reference and vendor price). Gear is one piece a job; a number with gear is refused. A crafter needs the D grade level for no-grade goods, and the goods' own grade for shots. The finished stack is never put in the town stock (where another craft could use it up): the crafter keeps it until the player trades; if the player never comes, the order lapses as a gear order does. Other commands: `cancel` (while still queued), `status`. One request per player an hour (`PlayerRequests.COOLDOWN_MS`), counted from when it was made, whether it was filled, cancelled or lapsed.
- **When a hunter is held up**: if a hunter's wish cannot be filled only because of stock a player's request set aside, and that request has waited 10 minutes, Sateya whispers the player and asks whether to go ahead now. `yes` puts the request first in her queue (she must start it within 30 minutes); `no`, or no answer in 5 minutes, releases the stock.
- **An order nobody pays for**: Sateya lays out her own money on every order. If a player has not paid within an hour of the piece being ready (a hunter within `MerchantReadyHours`), she is refunded what she laid out, keeps the materials in the town stock for other crafts, the piece is removed, and any advance goes back. This is the fail-safe.
- **A blocked wish**: a hunter's wish that she could fill except for stock a player's request has set aside. It is remembered for 30 minutes so the player can be asked (see above).
- **Players skip the safety rest**: a player's request is taken even while she is resting, and does not count toward her streak. While a player's request or order is going, the hunters' wishes wait (no new wishes are posted).
- **A streak, then hunting**: she does 4 to 10 orders in a row (rolled for each streak: `MerchantGearStreakMin`/`Max`), then hunts for at least `MerchantGearHuntMinutes` (120) before the next order, so she never crafts all the time. A craft cut short by a restart is picked up again.
- **Money**: a hunter's money for an open order is spoken for (it cannot spend it elsewhere), the hunter's means are checked again when she decides, a hunter that cannot pay is skipped for the next, and a live hunter is charged only what it holds. Her lesson money stays out of what she lays out on a craft. Pieces of a craft beyond the ones other orders hold are sold to a vendor at half their reference price when the trade is done.

## GM panel
`.livingpop` alone opens a chat window with four tabs, each button running the same code as the commands below:
- **Sim**: the population status, the sim speed and clock with buttons for 1x, 10x, 50x and 100x, and the analysis export's New run.
- **Bots**: Watch, Goto, Hot, Cold and Details for a name typed in the box or for the living bot you target, Watch off, and the live (hot) bots with Goto and Watch (Cold for a kept-live bot).
- **Stuck**: the live bots the stuck watchdog holds stuck right now, with Goto and Details.
- **Pilot**: autopilot as a living bot or on the spot, and follow a living bot, when the autopilot module is on.

The window does not update by itself: each tab has a Refresh button. The layout follows the phantom-management module by nekelone_.

## Live bot test tools (GM commands)
- `.livingpop watch <name>`: that bot's decisions appear in your chat as it makes them (its last few first). `.livingpop watch off` stops every watch. Watches end when you log out.
- `.livingpop goto <name>`: teleports you to the bot (its live character when hot, else where its row places it). Near it, the handoff makes a cold bot hot as usual.
- `.livingpop hot <name>`: keeps the bot live wherever you are, going hot where it stands if it is cold (needs `HandoffEnabled`, speed 1). A kept-live bot also stays awake (hunting) with no player near, where other live bots park. `.livingpop cold <name>` lets it go and cools it now; a pin also ends whenever the bot cools some other way.
- Stuck watchdog (`HotStuckSeconds`, default 180, 0 = off): a live bot that has not moved, gained experience or changed activity for that long is logged once as "Stuck?" with its position, activity and target, in the server log and in its decision log (so a watch and the analysis export show it). Resting, crafting, waiting to trade, town errands, the class master and trainer, dead bots and party members are left out; a fight that keeps wearing its target down counts as progress.

## Sim speed (testing)
`SimSpeed` (1 to 100, default 1) runs the cold simulation that many times faster than real time; the GM command `.livingpop speed N` changes it live until the next restart, and `.livingpop speed` shows it. It is a test tool for watching the cold population and the economy play out: hunting, leveling, travel, crafts, orders, new bot waves and raids with `RaidWorldSync = False` all speed up. Experience rates, drops and the combat model are unchanged, so an hour of sim time gives the same results at any speed. With `ColdModel = 4`, cold hunting stays on 4.0 at any speed (the 2.0 fallback is gone). Above speed 1 a cold kill does not kill the real monster (its respawn would run on the real clock, which the sim outruns): `ColdWorld` keeps it in a sim-time monster ledger (`MonsterLedger`), dead until the sim time the stock server would bring it back at 1x: the corpse time (template `corpseTime`, plus the spoiled/seeded extension), the spawn's respawn delay (fixed, or a draw between its minimum and maximum, ends included, as `Spawn.decreaseCount` rolls it) and the decay and respawn task managers' 1 s polls, all rolled on the manager's random. Every cold read of "is this monster alive, and in the world" (the pick, the joiners, the pull, the "found nothing" reasons, party hunts, the cold quest's nearest monster) asks it; between a corpse's decay and the respawn the monster is not listed at all. A monster that comes back gets what a real respawn gives it: a new place (`Spawn.respawnLocation`: the territory's random point, the random spawn shift, the geodata height) and a new champion roll (`Spawn.canBeChampion`, `ChampionFrequency`). At speed 1 nothing changes (a real kill); going back to 1 clears the ledger (the real monsters were never killed, so they are all alive) and the log says how many it held. Day-only and night-only spawns follow the sim's game clock (`SimGameClock`: the stock game clock's formula on sim time): a monster of such a spawn is hidden from cold bots outside its period, and one killed in its period is back at its next period if its respawn would fall after the period's end (the stock server deletes the group and spawns it fresh). `shortcut:` the real world holds only the group of the real game clock (the stock server does not spawn the other group, and the cold sim does not spawn or delete real monsters), so at Nx the other group cannot be hunted until the real clock brings it; the log names the zones that have such monsters, once when the speed goes up. Also approximate at Nx: monsters already dead when the speed went up come back on the real clock; a tick's searches use the region monster lists as they stood at the tick's start (a real respawn during the tick shows next tick); the two 1 s polls are two fresh draws, not the stock's fixed phase. Raid bosses and monsters with minions or a leader are still killed for real (their respawn is not the spawn's). Raids, sieges and clan quests keep 4.0. Code that kills a real monster for the cold sim above speed 1 calls `ColdWorld.kill(monster, rng)` and reads aliveness with `ColdWorld.dead/alive`.

How the faster clock runs: each resolver tick moves the sim clock by one resolve interval (`ColdResolveIntervalSeconds`) and the next tick is due interval / speed of real time after the tick STARTED (at 100x and 30 s: 0.3 s), so a tick that runs long eats into the gap and a tick longer than the gap is followed at once. The server then runs slower than asked, never with longer spans. Once a minute the log says how fast it really ran and how long a tick took on average and at worst (real ms): the speed holds while the average stays under interval / speed, so that line shows the ceiling of the machine. Above 1x the clock file is written at most once a real second (and at every speed change and snapshot), and the bots' database rows are written in batches: `ColdBotDao.update` only marks the bot, and a flusher thread of its own (never the resolver) writes the marked bots as they are by then every 5 real seconds or every 10 sim minutes, whichever comes first, so a bot resolved every tick is written once per flush, not once per tick. A bot is read under its own lock, which the resolver holds while it resolves that bot, so no row is half-updated; a bot changed during its write is marked again. `ColdBotDao.flush()` is the synchronous, complete version, always run on a speed change, with every snapshot, at stop and shutdown (after the resolver has stopped and `releaseCalendars()` has handed the sim calendars back) and before the table is read (`loadAll`). A server crash above 1x loses at most the last few seconds of rows. The castle siege dates, the clan halls' rent, fees, auctions and siege dates and the cursed weapons' end times are stored on the sim clock while the sim calendar owns them, under a marker in `global_variables` (`LP_STOCK_CLOCKS_ON_SIM`, the sim clock minus real time, rewritten at most every 10 real seconds). Each switch first moves every stored date column and sets or deletes the marker in one database transaction (`LivingStockClock.convertStored`), so the marker always says which clock all of them are on; a switch whose transaction fails changes nothing and is tried again at the next tick. A server that went down above 1x still has the marker at its next start, and `LivingStockClock.recoverAfterCrash` takes every one of those dates back to real time and deletes the marker in one transaction, before the castles, clan halls and cursed weapons load (one warning line in the log). Above 1x a monster the cold sim's ledger brings back moves to its new place and gets its champion roll on the game thread, as a stock respawn does, and the clients that see it are told; one in a fight is left as it is. A write that fails stays marked and is tried at the next flush; a flush logs one line for all its failures, and stops after 3 in a row (database down). At 1x every update writes at once, as always. Code that writes bot rows outside `ColdBotDao` must call `flush()` first. Above 1x the passes the snapshot tick makes by sim time (town stock sweep and overflow, request and gear order expiry, the Seal of Strife roll) and the test-gear pass run once per resolver tick instead of on their real-time schedules, so they keep pace with the sim; they act at the resolve interval's granularity (30 s of sim time by default) instead of every 5 s.

`SimSeed` (default 0 = off) seeds the Living Population's own random at every start (`LivingPopulationManager`'s `Random`, which the cold simulation's rolls go through), so two runs from the same database, settings and seed start from the same random stream. It does not cover rolls made through the server's `Rnd` or `ThreadLocalRandom`, nor anything that depends on thread timing or real time, so two runs are close, not guaranteed identical.
- Every time the simulation reads or stores comes from one clock (`LivingClock`). Above speed 1 the clock is stepped: each resolver tick moves it forward by exactly `ColdResolveIntervalSeconds`, and ticks come `SimSpeed` times as often. A bot's span per tick is the same as at speed 1, so results stay comparable. A server that cannot keep up runs slower than asked; every minute the log says how fast it really ran.
- Above speed 1 no bot goes hot: the hot/cold handoff and party invites to bots are off. Raising the speed live is refused while bots are hot (move away so they cool first). Raids with `RaidWorldSync = True` still wait for the server's real boss respawns.
- **Olympiad and Seven Signs calendars**: above speed 1 the cold layer runs both calendars on sim time, by the stock rules and settings (`Olympiad.ini`: start hour, competition period, weekly period, validation period, the custom period and competition days; `Feature.ini`: `SevenSignsNoSchedule`, `SevenSignsCompetitionDays`, `SevenSignsValidationDays`, or the weekly Monday 18:00 schedule), and makes every change through the stock code: the competition window opens and closes, the weekly points are added, the period end chooses the heroes, ranks the nobles, keeps the month's data and works out the Gate Pass rewards, the validation end deletes the nobles and starts the next cycle; a Seven Signs period change decides the cabal winner, the seal owners, the festival cycle and resets the scores as the stock change does. The stock real-time timers are held meanwhile (nothing happens twice) and the log says once "runs on the sim calendar at Nx". Back at speed 1 they are armed again from real time as after a server start: the period, the cycle, the points and the heroes carry over, the Olympiad's period end is worked out again from the real date, a validation period keeps the time it had left, and the Seven Signs next change is the next real Monday 18:00 (the no-schedule day timers keep the running period's age). The log says these two switch-overs are approximate. With the sim clock ahead of real time the first period end (or weekly change) after entering the sim calendar is the stock stamp moved by the offset, off the stock hour grid; every later one follows the rules exactly. The Olympiad round, claim, hero and hero-shout beats are sim time too.
- A faster run leaves the clock ahead of real time for good, so times stored during the run never land in the future. The offset is saved in `LivingPopulation-clock.txt` next to the snapshot file. It belongs to this database: copy them together, or the bots wait until real time catches up. Test servers only.
- Calendars that follow the sim clock above speed 1 (each switch is logged once; back at 1x the stock real schedule starts again): the castle manor's periods and nightly maintenance (the stock `changeMode` routine at the stock times of day, so crops, treasury and next-period lists are written as usual), the Fishing Championship week (ends Tuesday 19:00 sim; winners and prizes as the stock routine), the quest altars' 12-36 hour respawn waits (Q604, Q610, Q616, Q625), the Four Sepulchers halls (entry from minute 55 of the sim hour, rooms at the next hour), the Festival of Darkness length, the busy-hour crowd memory, the recommendations' daily reset (sim 13:00), and the clan stamps (rejoin waits, join penalties written by bots, grudges, clan and decision logs). The world raid and grand bosses (RaidWorldSync = True) are kept dead in a sim-time ledger by the stock respawn rules (the real bosses are not killed above 1x; Zaken's night door reads the sim game clock), and the raid points' daily reset and Monday clan pay-out run on the sim calendar; back at 1x every boss the ledger holds dead is made dead in the real server with its time left. Stock real-time database columns a bot may later be checked on (recommendation credits, the join penalty) are written in real time at 1x. The manor, championship and raid-points calendars are driven every tick whatever else is switched on, and handed back at stop. Raid measuring runs on the resolver above 1x, so bots do not wait longer for a measure. Shortcut: periods and a championship week that pass while the speed changes are not replayed.
- The Mammon merchants' rotation as the bots see it (`mammonAt`) runs on the sim clock above speed 1 (`MammonRotation`: the stock auto-spawn rule, a move every respawn delay, gone 1 s before the despawn delay, random or in-order pick on the seeded random); the real NPCs still move on real time. `shortcut:` the sim rotation starts at the switch from where the real one stands, with a full respawn delay to go.
- Castle and clan hall sieges and the cursed weapons run on the sim clock above speed 1 (the log says so once at each switch). The castle sieges' own dates follow the server's rule (the schedule's weekday and hour, `SiegeCycle` weeks apart, the registration ending 24 hours before, `SiegeLength` minutes) on the sim clock: the siege starts and ends through the server's own `Siege` code, so the owner, the next date, the clans' reputation and the treasury come out as at speed 1; the server's real-time start and end tasks stand still while the speed is above 1, and are set again when it is back at 1 (a castle waiting for its siege then gets its next date from real time, as after a server was down; a siege under way keeps its time left). Clan halls the same (registration ends an hour before the date, the siege an hour later, its length). A cursed weapon's end time moves to the sim clock too, so a cold bearer's weapon lasts its duration in sim time; at speed 1 nothing changes for a real player's weapon. The chamberlain work of a clan's lord (defence upgrades and mercenaries before a siege) and the "main class two hours before a siege" rule read the same sim dates. Not on the sim clock: the stages a hall's own script times by real time (the Bandit Stronghold and Wild Beast Reserve final, the Rainbow Springs gourds), and a restart in the middle of a faster run (go back to speed 1 before restarting, or the saved castle dates stay ahead of real time).

## Analysis export (testing)
`AnalysisExport = True` writes the files below next to the snapshot file, in sim time (so they pair with `SimSpeed`):
- `LivingPopulation-decisions.jsonl`: every decision any bot logs, one JSON line each (sim time, bot, class id and name, level, activity, zone, town, adena, situation key, text). This is the full history; a bot's row still keeps only its last 20.
- `LivingPopulation-samples.csv`: a row per bot every `AnalysisSampleMinutes` sim minutes (class id and name, level, exp, adena, activity, zone, town, gear tier, soulshots, escapes, deaths, kills, adena earned, items worth, phase, clan id or 0, then `x,y,z,pos_kind`: where the bot is and how exact that is. `live` is a hot bot's character; for a cold bot `fight` is the spot its last hunt span left it at (rows that are hunting), `zone` is the first spawn point of its zone (hunting, no spot yet), `town` is its town's arrival point for any bot with a town set (recovering after a death, shopping, in town, fishing from a town) and `travel` is the point its travel leg or activity (raiding, a walk to a zone) last left it at, used only when no town is set; x and y are as fresh as the bot's last cold resolve tick; a hot bot whose character is not found is `none`; `none` leaves x, y, z empty; the last column `interval_ms` is the sample interval in sim ms the bot's next sample is scheduled by, so a change of `AnalysisSampleMinutes` mid-run is exact in the History page; runs from before this column have no such column and the viewer estimates the interval from the gaps).
A file past `AnalysisMaxMb` becomes the next numbered copy (`.1`, `.2` ...); an existing copy is never overwritten, so a `.1` left by a faster run is not lost at 1x. At 1x only the newest `AnalysisKeepChunks` copies of each file stay (default 2): when one more is due, the oldest is deleted and the others move down a number, so the export stays at most `(AnalysisKeepChunks + 1) x AnalysisMaxMb` per file on a server that runs for weeks; 0 keeps every copy. Above 1x every copy is kept (a run at 100x writes about 1.3k decision lines a second, so a 50 MB file fills in a few minutes), so a fast run keeps all of its data at the cost of disk space. `tools/livingpop_report.py` reads the copies oldest first. The queue between the resolver tick and the file (200,000 lines) is emptied every tick and is far from full. A restart keeps appending to the same run. A new run (a fresh population, a finished population reset, or the GM command `.livingpop newrun`) moves the last run's files into `LivingPopulation-runs/<sim time the run ended>/` first (all files or none), so each pair of files holds one run. Times are sim time in UTC; a bot's "Born" line has id 0 (it is written before the bot gets its id), so match on the name. `FightLog = True` (with the export on) adds `LivingPopulation-fights.jsonl`: every fight of a live bot against a monster, from the first hit either way to the kill (seconds, damage dealt and taken, hits, crits, skills used, HP left); it listens to every hit in the world, so it is for test servers. The samples carry `exp_total`, so the report can compare live (hot) hunting with the cold model zone by zone. `tools/livingpop_report.py <folder>` turns them into a Markdown report (leveling per class, where the time goes, live vs model hunting by zone and level band, fights of live bots by class and zone, deaths by zone, money by level band, bots that look stuck, the most frequent decisions, and clan members against clanless bots of the same class, 5 level band and activity: gear tiers gained per 24 sim hours from the same starting gear tier, exp, deaths, net adena after the tithe and gear tier per bot-hour); `--bot NAME` prints one bot's timeline. `--html report.html` also writes the report as one page with charts (median level by class and adena over sim time, where the time goes, deaths by zone) that opens offline in any browser. To look at a run instead of reading a report, open the Server Control Panel's Living Population tab and switch to **History**: it replays the run on the monitor's map, shows each bot's decisions with the options the planner weighed, compares live (hot) against modelled (cold) hunting, compares two runs with a bootstrap interval, and draws the economy file as "Economy history" in the Market view (see `tools/l2admin/README.md`, section Living Population). It reads the current run or any archived `LivingPopulation-runs/<stamp>/` folder from the game folder you picked.

Developer-tool data (same switch, same size cap, run archive and numbered copy rules as the files above):
- `LivingPopulation-decisions.jsonl`: a decision the goal planner made (go to town, change zone, keep hunting; cold bots only) also carries `chosen` and `considered`, both `{goal, priority, reason, blocker}` (`blocker` is null when the option could be done), `considered` highest priority first. The text field is unchanged, and GM `watch` output does not show them. Like any keyed decision, the planner line is written when a situation starts, not on every tick.
- `LivingPopulation-economy.jsonl`: one line per sample: `t`, `sim`, `cold_bots` and `cold_adena` (adena held by bots that are not live), `window_ms`, `adena_created` and `adena_removed` (the economy ledger's external flows over the last `window_ms`, the sample interval between 5 and 60 minutes; the ledger counts in five minute buckets, so consecutive lines can overlap or leave a small gap), `shot_demand_hours`, and `towns`: for each town `stock_count`, `stock_value` (count times the item's vendor price, half its reference price, as in the Market view), `top` (its 20 most valuable stock items: `item`, `count`, `price`) and `shots` (per grade none, D, C, B, A, S that has demand or stock: `fired_per_hour` and `wanted_per_hour` of soulshots, spiritshots and blessed spiritshots over the last `shot_demand_hours`, and `stock` of them in the town's stock). Anything the code does not track is `null`.


## Named bots

Titles: Sateya "The Merchant", aiSateriok "Dev God", aiSonOfZion "Bot Torturer", aiTeras "Administrator" (shown while they are live characters).

The first birth wave also adds four named bots, each only if no bot or character already has the name: Sateya (the Merchant, above), aiSateriok (a male human Fighter who always becomes a Warrior, Gladiator and Duelist, with no other special behavior), aiSonOfZion (a man: half the time a human Mystic who becomes a Cleric and a Bishop, half an Orc Fighter who becomes a Titan) and aiTeras (a dwarf, a man or a woman by a coin toss, who becomes a Scavenger, a Bounty Hunter and a Fortune Seeker: a spoiler). If a character already uses one of the names, that bot is not born and a warning is logged.

The other dwarves split half and half between the two lines (FPC-469): sorted by id (birth order), they take the Artisan and the Scavenger line in turn, the first an Artisan, so every world gets crafters and spoilers. A dwarf that already changed class keeps it, and one partway through its class quest keeps the quest's target. Its gear class follows the same pick.

## Real clans

Living bots found and join real clans through the server's own rules (`LivingClans` in config/module.ini, on by default; `ClanPassMinutes` and `ClanJoinsPerPass` pace it). 15 living clans by default (`ClanCount` in config/clans.ini; 0 for one per `BotsPerClan` bots); missing clans are founded at random times, a mean of `FoundingMeanHours` (12 game hours) each, not all at once, and a clan takes members one by one, a mean of `ClanJoinMeanHours` (2 game hours) between two joins; raising the count founds the extra clans the same way, lowering it founds none and dissolves none. Each clan rolls its size, ambition (target clan level), tithe and war stance and gets its own crest set, which it wears from clan level 3 (the server's crest rule); members tithe hunting adena into the real clan warehouse and the leader levels the clan up to its ambition at the server's cost. A bot accepts a real player clan's invite 60% of the time. The rolls are kept in `LivingPopulation-clans.txt` and membership in the server's own character rows, so both survive a restart. Details: specs/clans.md. Core change: the module zip alone does not carry it.

Clanmates group more readily: a bot is three times as likely to want a party while a clanmate hunts its zone, counts a party with a clanmate in it as `PartyClanWeight` (3) times closer in level (its gap plus one, divided by the weight), and seekers of one clan pair up with each other first. `PartyClanWeight = 1` turns the preference off.

## Clan membership (Phase 2)

Settings: `config/clans.ini` (its own file; every value below can be changed there, and the l2admin config editor shows it as "Living clans").

- Leaders: nobody has to found a clan. When one is wanted, the eligible bot (level 10 or more on a third class path) with the best leader score (ambition, sociability, number of party partners) founds it, a third class that leads no clan yet first. Existing clans keep their leader.
- Joining: each pass a clanless bot looks for a clan by its sociability, and joins the living clan with room that fits it best: the role it would fill that the clan lacks (tank, healer, buffer, damage, crafter, spoiler), the party runs it has had with the members, the leader's zone and level.
- Leaving: members judge their clan (few friends in it, a clan stuck below its ambition, a much better clan elsewhere) and may leave by a daily chance (5% at most) that falls with happiness and loyalty, through the server's own withdraw and join penalty. A bot stays away from the clan it left for 24 hours, then may join that or another one. At most 10 leave per pass. Bots in a real player's clan leave at half the rate and never while that clan's leader is online.
- Players: `.clanjoin <clan>` (alone it lists the clans with room), or a whisper or party chat line to a member that says join and clan. The leader answers in a whisper: no when a rule stands in the way (a clan already, a join penalty, below `PlayerJoinMinLevel` (1 by default: any level), the clan at its rolled size or the server's cap), otherwise yes 60% of the time (more when the player fills a missing role, and by the leader's sociability). A yes joins the player the server's normal way. After a no the player waits an hour to ask that clan again. Real players are never tithed.
- Saved: membership is the server's own; each bot's join time, last clan left and mood are in its row, and players' waits are in `LivingPopulation-clans.txt`, so all of it survives a restart. The mood shows in the l2admin bot card and the GM panel bot details.

## Clan skills and academy graduates (ClanSkills, AcademyGraduates)
Both run in the clan pass (`LivingClans.learnSkills`, `graduatesJoin`; rules in `ClanRules`).
- **Clan skills, cold.** A clan's leader learns one pledge skill a pass: from the skills the server lists as learnable for the clan's level, among those it can pay in reputation above the reserve (the next clan level's cost and the next royal guard or knight order) and whose items the warehouse holds (`LifeCrystalNeeded`), the cheapest that helps a role among its members, else the cheapest that helps everyone. It uses the server's own `Clan.addNewSkill`. Raid trophies the pledge skills take (items 8160 to 8176) are kept out of the town trader and handed to the clan warehouse by members.
- **Clan skills, hot.** The same pick, made again on the game thread through the live leader, learned only if it is still the same pick; the online members get the skill as the server gives it.
- **Graduates, cold and hot.** A bot that graduates from the academy (on its second class change; for a hot bot the server graduates it itself) joins the main pledge of the clan it graduated from when that has room, with no rejoin wait. The pass remembers who is in an academy by the previous pass.
- **Switches.** `ClanSkills` and `AcademyGraduates` in `config/module.ini` (default `True`). The skill items are still handed to the warehouse when `ClanSkills` is off.
- **Shortcuts.** The cold combat model does not count clan skills in a fight (only live characters get the effect). Clan Luck is never learnable (item 8175 has no source here). Who is in an academy is not saved, so a graduate during a restart is recruited like any free bot.

## Clan management

- Online: the clan window shows every living bot online, whether it plays live near a player or in the background, since it is playing either way. It is display only (the server's clan packets still go to real clients only).
- Warehouse: every member of a living clan, bot or player, may look into the clan warehouse (from clan level 1, the server's rule) and deposit. Only the leader and its officers take items out, in a living clan even where `AltMembersCanWithdrawFromClanWH` is off. Bots pay in and hand items over through the server directly and need no right.
- Officers: each pass the leader makes its trusted members officers (rank 2, which a living clan gives the warehouse right): 3 days in the clan, and for a bot loyalty 60 or more, the longest serving first, up to 20% of the members, at least one. A player is told in a whisper. Officers keep the rank while they stay. Settings in `config/clans.ini` ("Officers and the clan warehouse"). The rank is the server's own (character row and clan_privs) and a player's time in the clan is in `LivingPopulation-clans.txt`, so it survives a restart.
- GM test tools: `.livingpop clan <clan>` shows level, leader, members, the treasury (in the warehouse and still waiting) and the officers; `.livingpop officer <name>` and `.livingpop member <name>` make a member of a living clan an officer or a plain member at once.
- l2admin: the Living Population monitor has a Clans tab: every living clan and every real player's clan with a living bot, with level, leader, members and treasury; a clan opens with its rolls (size, ambition, tithe, stance, crest) and its members (rank, level, class, online, bot or player, join date, mood); a bot member opens that bot. The server writes the clans into the monitor snapshot.
- Real players' clans keep the server's own rules for all of this.

## Clan halls (ClanHalls)
The clan pass (`ClanHallPass`, rules in `ClanHalls`) lets a living clan with no hall bid in the server's own auction in the last day of it (one bid per auction; the hall in its leader's town if it can afford it with the rent weeks in reserve, else the cheapest), and a clan with a hall pay the rent from its warehouse (unpaid for a week the server takes the hall back), buy and drop hall functions at the server's own fees.
- **Cold.** The leader changes the server's own rows (`ClanHallAuction.setBid(Clan, int)`, `ClanHall.updateFunctions(Clan, ...)`). A member recovering from a death in the hall's town stays shorter by the HP/MP function, and leaves wearing the support function's buffs for 20 minutes on its cold body.
- **Hot.** The leader acts through its live character on the game side, goods handed over first. A recovering member is teleported into the hall and sits, the chamberlain's support skills are cast one at a time per hall, and it goes back to the town's arrival point when the stay ends.
- **Switch.** `ClanHalls` in `config/module.ini` (default `True`). Off: no bidding, no functions bought, no faster recovery, no buffs. A hall a clan already owns still costs its rent by the server's rules.
- **Shortcuts.** The hot leader acts where it stands (no walk to the Auctioneer or chamberlain). A clan never bids again in an auction it was outbid in. The "won" and "lost" clan log lines come from a pass seeing the change, so a change while the module was off is not logged.

## Clan hall sieges (HallSieges)
Part of the siege pass (`LivingHallSieges`, rules in `HallSieges`), for the two boss-kill halls (Fortress of Resistance, Devastated Castle).
- **Cold.** In a hall's registration, the first living clan (level and registration rules of the server, `CHSiegeManager.registerBlock`) whose free members clear the boss's room on paper registers through the server's registration. On siege day its free members are held at the hall, the paper fight (the boss, his privates and the guards within 1000 of him as one wave) decides which clan kills him, and the siege ends through `ClanHallSiegeEngine.endSiegeBy`, so the owner is real. A clan never registers for a hall a real clan is registered for or owns, and a siege with a real clan or player in its zone is left alone.
- **More halls (clan-hall-sieges-more).** Fortress of the Dead joins the boss-kill halls (Lidia). In the flag wars (Bandit Stronghold, Wild Beast Reserve) a clan registers by the messenger's fee (200,000 adena from its leader, given back through the bot's cold row or live bag if the registration fails or the clan withdraws), takes an ally warrior nobody holds, and on paper fights its rivals' warriors; the last clan with its warrior takes the hall, with the owner's final round. Bots fill at most one place less than the hall has (4 of 5 flag clans, 3 of 4 arenas), so a real clan always has one. Rainbow Springs Chateau registers only a clan whose leader really carries war decrees; no bot can get one, so it stays inert.
- **Hot.** Not fielded: only cold bots are held and fight; a hot member of a clan does not take part. The one hot path is the refund of a registration fee, which pays a hot leader's live bag on a game thread.
- **Switch.** `HallSieges` in `config/module.ini` (default `True`) covers every supported hall. Off: no new registering or siege start; a paper siege already under way still ends.
- **Saved**: a paper siege under way is saved in `LivingPopulation-sieges.txt` with the castle sieges, and its members stay held over a restart. The server itself does not resume a clan hall siege after a restart (it frees the hall and sets the next siege a week on), so when the paper siege ends its result is applied as the server's end would have: the winner gets the hall and the server announces it, a flag war or Rainbow Springs owner loses it on a draw, and the clans' registrations are spent. A hall a real clan holds by then is left alone.
- **Shortcuts.** A hall whose boss room cannot be read stays unread until a restart. The clans do not hurt each other or share the boss's HP on paper (the quickest kill wins). A flag war is played as one round on paper (the owner's second round, with the doors, is not). The Rainbow Springs arena is not played (one Hot Springs Gourd stands for it), the flag war's quest-item route is not played, and only the leader is entered as a flag-war member.

## Clan goals

Each pass the leader of a living clan works a few goals, 1 for the least ambitious clans up to 3 for the most ambitious, one of each kind at most. Among the kinds it can set now the leader picks by weight from its own traits, with some chance: ambition toward a level, sociability toward gear, loyalty toward a craft, aggression toward a raid. Every kind keeps some weight.

- Level: the next clan level. The level-up itself is the leader's, as before; when the level needs an item nobody found (Blood Mark, Alliance Manifesto, Seal of Aspiration), the treasury buys it from a store. No NPC shop sells those, so a level that needs one is set only while the warehouse or a member holds one or a real player's store or the town stock sells one within the goal's budget; when nobody does, the goal is put aside and set again once someone does.
- Gear: the next piece the clan's weakest cold member would save up for. A piece in the clan warehouse goes to it first; otherwise the treasury buys it and hands it over.
- Craft: a clan crafter (an Artisan line member that crafts gear) makes the piece a clanmate wishes for. The crafter takes its clanmates' wishes before anyone else's. Members keep the materials the craft needs from their hunting and put them in the clan warehouse; after a day the treasury buys what is still missing. The crafter uses the warehouse's materials (and any of its own) and the clanmate pays that much less.
- Raid: a raid boss for a drop a member would put on (that member gets the drop first), or the strongest boss in reach for the loot. The raid director takes the clan's own free members first and fills the party with other bots only when the clan alone cannot win, never more than half of it.

A goal not reached within 3 days is dropped and another is picked; the same goal (the same piece for the same member, the same level or boss) is not set again for 2 days, and a clan raid that failed rests its boss the same way. These rests are in the clan book too.

Purchases are all or nothing: the treasury pays first, and when the goods do not reach the warehouse the adena goes back and town stock returns to its town. A piece is handed out only after the member is checked to wear it, and goes back to the warehouse if it is not put on.

Gear sharing: a member puts a piece it outgrew in the clan warehouse instead of selling it when a clanmate would wear it and the warehouse has room. Each pass the weakest cold members first take the warehouse piece that helps each of them most, up to 5 pieces a clan. Only pieces the clan itself put in are handed out: a member's outgrown piece or one the treasury bought. The clan book marks each by its item object id; a piece a real player deposited, or one whose origin is not known, is never handed out, and a piece a player takes out or puts in loses its mark at once (a piece keeps its object id through a withdrawal, so this is done in the warehouse packets, not only at the next pass). A purchase pays only when the warehouse has room for all of it, and a part delivery is taken back before any refund. A hand-out whose bot row cannot be saved is undone: the bot goes back to its old gear and the piece back to the warehouse. Materials count toward a craft whoever put them in. Gear from the warehouse is free to members. Real players in a bot clan are never handed gear automatically; as officers they take what they want.

Treasury: each goal gets a budget for its whole life when it is set, 30% of the treasury then, and keeps what it spent in the clan book, so a restart never starts it over; a failed or refunded purchase does not count. Every purchase also stays within 30% of the treasury at that moment that is not held for the next level-up. The level-up holds its adena cost, but never more than half the treasury, so a clan below the cost (every new clan) can still spend on its goals and reaches the level a little later. Each goal has its own budget, so 3 goals can spend up to 90% of the treasury between them; the level-up payment is separate. Once the treasury has doubled since a budget was set (`GoalBudgetRaisePercent`), the budget is set again to what the goal spent plus 30% of the treasury then. It buys from the cheapest seller: the trader's town stock (what the bot stores sell), an NPC shop, or a real player's open private store, online or offline trade. At a player's store it pays at most 1.2 times the town trader's price. The purchase goes through the store's own list: the seller gets the adena and the usual sale message, and a store that sold out closes and updates its offline trade record as for any buyer. Package sell stores and the clan's own members' stores are left alone.

Restarts: the goals (with their budgets and spending), the marks on the clan's own pieces and the last 20 lines of each clan's log are in `LivingPopulation-clans.txt`; the gear, the materials and the adena are real clan warehouse rows. A clan raid waiting for a party is asked for again after a restart.

Tools: `.livingpop clan <clan>` lists the goals and the last log lines; the l2admin Clans tab shows each living clan's goals (a craft with its materials) and its log. Settings in `config/clans.ini` ("Clan goals").

shortcut: a bot wears gear by item id, so an enchanted piece bought from a player's store is worn as a plain one.

## Personality and party history

Every living bot has five traits from 0 to 100: sociability, ambition, loyalty, aggression and greed. They are rolled once from the bot's id (each the average of two even rolls, so most bots sit near the middle) and saved in its row, so they survive a restart; a row from before this change rolls the same traits again. Each bot also remembers who it partied with: the number of runs together and when it last was, up to 20 partners (the one with the fewest runs is forgotten first), saved in its row too.

Greed weighs adena against experience when a 4.0 bot picks where to hunt (`ZoneMoneyWeight`). A bot saved before greed existed keeps its four traits and gets the greed its id rolls. The clan work reads the others (who leads, who joins, who leaves). They show in the l2admin monitor (bot card, "Clan and personality") and in the GM panel's bot details.

## Living bot shouts

Living bots shout server wide about real things that happen to them, the way players do: a raid boss their party
killed, a class change, levels 52 and 61 (with `ClassChanges` on, the class change shout stands for levels 20, 40 and
76), their living clan recruiting (the leader, while the clan has room, "pm me": a player can whisper to ask to join),
and looking for a party (a hunter that wants a group; a player can invite it by name). The looking-for-party shout is made by
cold hunters and by hot ones alike (a hot bot shouts from its live character, and not while it serves in a party). Every level, class, zone and
clan in a line is the bot's real one, and the lines are fixed, so it works with the brain off. At most one shout every
`LivingShoutIntervalSeconds`, the most important first, and only while a real player is online. Shouts share the world
budget `FakePlayerMaxPublicChatsPerMinute` (FakePlayers.ini) with the town fakes; `FakePlayerPublicChat = False` there
silences the town fakes' public chat. What each bot last shouted is saved with it, so a restart neither repeats a shout
nor resets a cooldown. Settings: `LivingShouts` and the `LivingShout*` keys in `config/module.ini`.
## Living bots in trade chat

While the brain is up, a living bot now and then posts a WTS or WTB ad in trade chat for something it really has (a
hunter listing in its town) or really wants (a buy order), at its own price. The brain writes the line and the server
checks that the item and price are the real ones; when the brain is down no ads are posted. When a player posts a WTS
or WTB in trade chat, a living bot that has the item or wants it answers first, by whisper, at its fixed listed price
(no haggling). A bot already in the player's town comes over and opens a store next to them; otherwise the player goes
to the bot's `[Offline]` stall, which holds the item at that price for a while. With the brain down the bot still
answers with a plain line, since the deal is real. Promised deals are saved with the bot, so a restart keeps them.
Settings: `LivingTradeAds`, `LivingTradeAnswers`, `LivingTradeAdIntervalSeconds`, `LivingTradeAdBotCooldownMinutes`,
`LivingTradeAdMinValue`, `LivingTradeHoldMinutes` and `LivingTradeMeetMinutes` in `config/module.ini`.

## Recommendations (BotRecommends)
A bot of level 10 or more looks for someone to recommend every 10 to 60 real minutes (`RecommendRules`), among those it was in a party with in the last day, a real player three times as likely as another bot, and only while it has recommendations left (3, 6 or 9 a day by level, reset at 13:00 by the server).
- **Hot.** The live bot recommends through its character's own `giveRecom`, so the credits, the daily reset, the once-per-target rule and the 255 cap are the server's. When the partner is cold the target's count is raised in the database (`OfflineRecommends`, while the partner is cold and not about to go hot).
- **Cold.** Two cold party partners recommend each other the same way in the database (`OfflineRecommends.pass`), with the server's counts and the giver's credits.
- **Switch.** `BotRecommends` in `config/module.ini` (default `True`); off, no bot recommends.
- **Shortcuts.** The bot lookup scans the population list (index it past a few thousand bots).

## What bots remember about players

Each living bot remembers up to 10 players: how often they met, partied and for how long, how often the player attacked it, killed it or resurrected it, and scores for familiarity, trust and resentment. It also keeps the last 12 whisper lines with each player (dropped after 14 days). Resentment fades a little each day, but a player who killed the bot is never fully forgiven. A pet or summon counts as its owner; olympiad matches, duels, party members and fair PvP do not count. It is saved in the bot's row (`relationships` column, added on startup), so it survives restarts.

A dead live bot accepts a resurrection on its own, since it has no window to click.

Bots talk from this memory. How a bot feels about you (new, neutral, friendly, cold or hostile) follows what you did: one attack makes it cold, a kill hostile, parties and chats friendly. Its personality sets its style (chatty or quiet, blunt or polite). The first time you whisper it after a kill, a fight, a resurrection or a party, it brings that up in a fixed line, which works with the brain off. The brain gets its mood, one thing it remembers and the last 4 lines you two whispered, so the talk carries on after a restart; a reply that is warm from a bot that hates you, or that claims a past you never had, is dropped. `LivingMemoryPrompt = Short` keeps the prompt small for local models; `Full` sends every fact and all saved lines, for cloud models.
And they act on it. A bot that resents you (by default one kill, `ResentRefuseAbove = 30`) refuses your party invites, your requests to join its clan and your clan invites, in its own words. After an attack (`ResentAvoidOfferAbove = 15`) it never offers you a party. When it looks for a group it asks the players it trusts first (`TrustOfferWeight`), and trust helps a clan say yes (`TrustClanBonusPercent`). Resentment fades by 2 a day: a kill, with the fight before it, keeps a bot refusing you for about a week and avoiding you for about two, and it never fully forgets. The level gap and every other game rule stay the same.

## Castle sieges (living clans)

Living clans of the server's siege level (`SiegeClanMinLevel`) register for castles and siege them, settled on the raid planner. Sieges are on with `LivingClans` and raid parties, and they read the raid settings. See specs/clans.md, "castle sieges". The registration without a player is a core change to `Siege.java`, so the module zip alone does not carry it.
- **Registration**: while a castle takes registrations, each living clan is played against the castle's guards, wave by wave, from `data/fight/siege_waves.tsv`. A clan whose chance clears `RaidMinWinChance` registers through the server's own rules.
- **Contested castle**: when several living clans register for the same castle, they fight it out on paper. The losers pay deaths, and the winner sieges alone.
- **The waves**: the gates and every door on the way are broken; the guards' damage skills count (magic against M.Def). Between waves the team rests to full (cut short when the siege's time would run out, and then it starts the next wave hurt). Before the first wave and after each wipe it buffs (the raid preparation). A wipe also costs the respawn wait and the walk back from the flag.
- **Defence**: a castle a living clan owns has that clan's free members as the last wave, with their heals and buffs. They go to the castle for the siege and come home after. When the castle falls, each of them pays a death. When it holds and the attackers reached them, each may still fall (the same rule as a clash's winners).
- **Guards**: the guards' heals count (the Court Sorcerers' Gludio Heal, on their MP), and a guard group's area spells hit every member. Mages' damage counts against M.Def.
- **Flag**: the clan's flag stands at the first point outside the castle that no guard reaches (`flag_out` in siege_waves.tsv, 900 to 1400 out of the outer gate: the guards aggro at 1000); fallen members walk back from it at their run speed (on cold model 4.0 with their party's buffs).
- **Contested castle**: the winner of a clash goes on without the members it lost, after a rest.
- **Experience**: siege guards give experience, shared like a raid boss's.
- **Real players**: a siege with a real player or a real clan in it is left alone.
- **Saved**: a siege under way and each clan's paper chance are saved in `LivingPopulation-sieges.txt`; after a restart the siege goes on to its end.

## Castle mercenaries (CastleMercenaries)
Part of the castle pass (`ClanCastleDirector.mercenaries`). Within the lead time before a siege date, in the Seal Validation period, a lord posts mercenary tickets in its keep.
- **Cold lord.** Picks the cheapest ticket the Strife seal's owner allows, and while the treasury (above the reserve) pays and the castle and type limits and the 25-unit spacing allow, places up to 5 at spots around the castle's owner restart points. It pays the treasury first and refunds it if the ticket manager refuses or throws.
- **Hot lord.** The same, through the same calls on the game thread, after the checks of a player lord (castle rights for mercenaries, castle lord).
- **Switch.** `CastleMercenaries` (default `True`), also off when `ClanCastleOps` is off.
- **Shortcuts.** The spots are the owner restart points and four steps of 40 around each (kept if in sight at the geodata's height), not a chosen defensive line. The treasury is paid in two steps with no lock against income landing between them.

## Castle operations (ClanCastleOps)
A living clan that holds a castle runs it from the clan pass (`ClanCastleDirector`, rules in `ClanCastleRules`):
- **Cold lord.** Sets the tax rate (within the Seven Signs limit, rested between changes), plans the next manor period from its hunters' levels (seed and crop limits and price range as the chamberlain checks), reinforces the outer gate, inner gate and walls before a siege, and takes the Lord's Crown once. Writes the real castle at once.
- **Hot lord.** The same decisions through the same calls on the game thread, after the checks the server makes of a player (clan leader, castle rights).
- **Switch.** `ClanCastleOps` in `config/module.ini` (default `True`); off, the pass skips castles for both. The lord's crown is still never sold from its bag.
- **Shortcuts.** The hot lord does not walk to the chamberlain first. The last tax change, the planned window, last period's sales and the crown given are kept in memory only: after a restart the tax is the same pick, the window is planned again from the hunters alone, and a lord that lost its crown with the bag gets one more.

## Clan quests and clan reputation (living clans)

A living clan at level 3 runs Q501 (Alliance Manifesto) and at level 4 Q503 (Seal of Aspiration) with its members, cold, on the live monsters. See specs/clans.md "Built: clan quests". Core change: the module zip alone does not carry it.
- **Time**: each fight is played when the run's own clock reaches it in real time, so the walks between fights take their time too. Trips go on foot, or by Scroll of Escape and gatekeepers when that is sooner and the bot can take it: a scroll beyond the one it keeps for the way home, and the gatekeepers' fee from the adena it set off with (less what its earlier trips cost). A bot that cannot pay walks.
- **Rewards and costs**: the quest's hunting earns experience, SP, adena and loot and uses shots, potions and crystals as hunting does. Every death costs its experience (and the death penalty's chance). Each teleported trip uses one Scroll of Escape, and one more takes it home at the end. The gatekeeper fees of the trips are paid at the end (none at or below the free teleport level).
- **Quest fights** (Athrea's chests, the Blitz Wyrms, the Grave Keymasters): on cold model 4.0 the party's buffs are the gains measured on the members' bodies, as in raids; a fight waits for those measurements like the rest (2.0's raid math for the whole team after the wait).
- **Saved**: a run under way is saved (`LivingPopulation-clanquests.txt`, next to the snapshot) and goes on after a restart.
- **Levels 6 to 8**: the clan's reputation and members pay for them, by the server's own rule (`ClanLevel6Cost` ... and `ClanLevel6Requirement` ... in Feature.ini). Living clans earn reputation from their sieges, from the weekly raid ranking (their won raids give raid points to the party that lands the last hit, drawn by each party's share of the damage) and from academy graduations.
- **Sub-units**: levels 7 and 8 need 50 and 80 members, more than the 40 a main pledge holds. The leader makes the units the clan needs to hold the members it aims for, through the server's own call: the academy at clan level 5 (free), a royal guard at level 6 (`CreateRoyalGuardCost`, 5000 reputation) and an order of knights at level 7 (`CreateKnightUnitCost`, 10000), each with a captain from the main pledge: the highest level living bot there that leads no unit (a real player is never made captain by the leader). While the pledges it has can already hold the next level's members, the reputation goes to that level first. Recruits fill the academy first (only bots of level 40 or below without their 2nd class, the server's rule), then the main pledge and the units, each up to its cap. A bot still picks its clan by fit; the clan's room counts every pledge, so a clan whose main pledge is full keeps recruiting into its academy and units. A graduate leaves with no rejoin wait (the server gives it no join penalty) and may come back into the main pledge.
- **Academy graduation**: an academy bot that makes its 2nd class change graduates as the server does it: the clan gets 400 reputation for a bot that joined at level 16 or below, 10 less for each level above, 170 from level 39 (`CompleteAcademyMaxPoints`, `CompleteAcademyMinPoints`), the bot leaves the clan with no join penalty and gets the academy circlet. A hot bot graduates through the server itself; a cold one at the next clan pass.

## Town conversations

On by default (`TownTalk = False` turns it off). Two living bots idle in town near each other (standing, sitting or AFK, not shopping, trading or in a party), with a real player within 1500 of them, now and then talk three lines in normal chat: an opener, an answer and a goodbye. The one who starts talks about what happened to it lately (a level up, a good drop picked up while hunting, a death in the last two hours), else their clan, else the ground they both hunt, else small talk. Each bot has a mood from its traits: sociable bots start talks most often, quiet ones rarely, an AFK one is tired, and one that died in the last 15 minutes keeps to itself. The brain writes the lines when it is up; otherwise, or when the brain's line breaks a rule, the prewritten lines in `data/living/lines/talk.*.txt` are used. `TownTalkChancePercent` (10) is the chance a minute that a calm bot starts a talk; one talk at a time in a town, at least `TownTalkTownGapSeconds` (30) between two talks in a town, the same two bots at most once every `TownTalkPairCooldownSeconds` (90) and the same bot at most once every `TownTalkBotCooldownSeconds` (180). What a bot did lately is kept in memory only: after a restart bots make small talk until something new happens.

## Free living chat

On by default (`LivingShoutEventsOnly = True` turns it off). Living bots chat in shout when no event is waiting: a comment, a question or banter about what they are really doing, written by the brain with their real level and class (so it needs the brain). Sociable bots talk more and quiet ones almost never. At most one line every `LivingChatIntervalSeconds` (120) in the world and once every `LivingChatBotCooldownMinutes` (60) per bot.

Living bots also answer shout, the way the town fakes do. A real player's shout always gets one living bot's answer (chatty bots answer most often), and the town fakes then stay quiet so it is never answered twice. A living bot's line may get another living bot's answer: each sociable bot rolls `FakePlayerBotChatReplyChance`, up to `FakePlayerBotChatChainDepth` hops (FakePlayers.ini). A thin line such as "lol" never starts a thread.

A real player who asks in shout for someone to group with ("any level 21 around?", "anyone wanna party?") is answered by
a living bot within 3 levels that is free to group, when one is on: it offers itself and takes the player's invite. "looking for party", "lfp" and "lfg" count too. A
player asking for a clan ("any clan recruiting?", "looking for clan") is answered by a member of a living clan that would
take them; whispering that member "can I join?" goes to its leader. A raid question ("anyone going to Queen Ant?") is answered by a member of a bot
raid party going for it, or by a bot who says none is going; "anyone in Giran?" by a bot that is there; "where to level
at 30?" by any bot, naming the zones where bots around that level hunt now. "who's sieging Giran?" or "who owns Aden?" is answered by a member of the living clan
that holds the castle or registered for its siege, or by any bot with the real facts.

A real player's shout that names a living clan (spaces and capitals ignored) is answered by a member of that clan when
one can speak, in the clan's temperament: peaceful clans stay calm and ask for proof, aggressive ones defend their name,
PK clans taunt.

A line that is a party or trade ad, or that claims a level more than 5 away from the bot's own, is dropped. A bot that died or logged off while the brain wrote its line says nothing. Everything shares `FakePlayerMaxPublicChatsPerMinute`, and free chat and bot answers always leave one slot of the minute for an event shout. The town fakes' own public chat is off by default (`FakePlayerPublicChat = False`), so shout belongs to the living bots. `FakePlayerTradeChat = True` (the default) keeps the town fakes on the trade channel only.

### Prewritten lines, player profiles, clan chat and gossip

The folder `game/data/living` holds plain text files the bots draw on, one `tag | text` entry per line. `lines/` has
prewritten chat lines by situation (openers after a kill, attack, res or party; short whisper replies by mood; free chat
by activity; real life lines; gossip). `profile/` has pieces of the imaginary person who plays each bot (how they know
the game, how they play, a bit of real life, a habit, a goal for their kind of class). Blanks such as `{player}`,
`{zone}` or `{level}` are filled in by the game. Every entry is checked at startup and one that breaks the rules is
dropped and logged, so the files can be edited by hand safely; a change needs a restart.

With free chat on: a bot whose brain line is missing says a prewritten line instead, the brain gets a few as tone
examples, and every bot's profile goes to the brain with its whispers and shouts. In a living clan with a real player
online, bots may say in clan chat that they log off, log in, step away or are back, and now and then tell a clanmate
what they think of a player who killed, raised or partied with them. The clanmate then feels a little of it too (never
enough to refuse that player on gossip alone).

## Clan grudges, wars, alliances and credibility (living clans)

Each living clan rolled a temperament (peaceful, aggressive or bloodthirsty) and holds grudges toward other clans and
real players: members killed or attacked, a contested siege fight or a castle lost raise them; raising members,
partying with them and standing together in a war lower them. The temperament sets how hard a hit lands and how fast a
grudge fades. With `ClanWars` on, a clan answers any war declared on it, declares its own once a grudge passes its mark
(never a peaceful clan; a real player's clan only by a bloodthirsty one whose members it hurt), and stops its side once
the war is old enough and the grudge faded. Cold members of two clans at war who hunt the same zone may meet; the loser
dies with a quarter of the usual experience loss. With `ClanAlliances` on, clans that like each other ally under a
level 5 clan, and allies never fight over a castle. A clan remembers what happened between its members and each player
for a few days: a player who says in shout that it killed them, with nothing on record, has lied, and a repeat liar is
not believed or taken in. A clan also turns down a player who hurt its members. Everything is saved with the clan book
and set in `config/clans.ini`.

## Private stores (PrivateStores)
A bot AFK or resting in town, not in a party and not a crafter, opens its own private store (`ColdLife.tendStore`, rules in `BotStores`).
- SELL: it lists the surplus its bag holds beyond what it keeps (what the town trader had no room for), at `Storage.usedPrice` (the price the town stores ask, never below the trader price), up to 4 lines. Cold: the items move from the bag into the town stock under the bot's id, which the crowd vendors already show (a sale pays the bot through the existing owner payout). Hot: the live character sits in a real private sell store (`PhantomManager.livingOpenStore`); players buy through the server's own trade code and the purse is read back at capture.
- BUY, hot: with nothing to sell, a bot short of shots while the shot shelf holds too few sits in a private BUY store for them at the shelf price, within half its spendable adena.
- BUY, cold (and hot when the shelf has them): an idle bot in the shot sale town (D Gludio, C Giran) short of shots buys what the Merchant's shelf holds once it is a worthwhile batch, within the same half-of-spendable rule, through the shelf's own trade (the Merchant is paid once). The want is not posted again: a bot that hunts without shots already records them as wanted in ShotDemand, which the Merchant restocks from. A cold bot short of shots while the shelf is empty buys when the Merchant restocks during its break, or on its next town visit.
- Closing: when the break ends or the bot leaves town, goes cold, goes hot or its character is captured, the store closes and the unsold items go back into the bag. Items still on a hot character after a failed close are swept into the bag by the next bag review (`livingReviewBag` skips only items listed in an open store).
- Switch `ManufactureStores` (True; needs `PrivateStores` on): off = no crafter opens a manufacture store. Cold crafters never open one (they serve through the gear order book), hot ones do via `tendWorkshop`, run from the same `ColdLife.advance` both ways.
- Dwarven manufacture store (hot only): a non-Sateya crafter idle in town lists up to 4 recipes it knows (dearest product first, fee = 10% of one craft's value at the town price, the customer brings the materials). Only dwarven recipes within the character's Create Item level are listed; the server's own manufacture code does the craft, takes the fee and the crafter's MP. Materials and products never touch the crafter, only the fee reaches its purse. Common recipes are not listed. Cold crafters (every Artisan-line bot except Sateya) serve other bots through the gear order book and the shot shelf, not through this store. A non-Sateya crafter that is AFK or RESTING with no craft errand or gear order waiting (`ColdLife.craftErrand`) may go hot like any bot, so a player nearby can see it and use the store; every other crafter state stays cold as before (shop trips, craft and gear trips, crafting, delivering, walking to town, Sateya always). If an order turns up during the break the crafter stays live until the break ends (intended: a store a player is using is not closed under them); the order is served after it. It stays cold when `PrivateStores` or `ManufactureStores` is off.
- Craft shop on request (FPC-660): a player whispers a gear crafter `open shop` (or `open craft shop`, `craft shop`). The crafter finishes what it cannot drop (a craft, a buying trip, an NPC errand), takes the gatekeeper to the town nearest the player, and sits there for 30 minutes as a live character in a manufacture store listing every recipe it knows (up to 100), fee as above; the player brings the materials. It whispers the player when the shop opens and when it closes. `close shop` ends it early, or drops it before it opens. One shop per crafter and per player at a time. Sateya refuses (her shot business), as does a crafter that knows no recipe or is in a party, raid, siege or festival. It gives up when it cannot get there within 30 minutes, or when something takes it away (a party, a raid, a cursed weapon), and tells the player. The request is saved with the crafter, so it survives a restart. Needs `ManufactureStores`, `PrivateStores` and `CraftersStayHot` on.
- Not built: package sell, potions in a BUY store, a cold bot selling surplus shots to another (shots are a counter on a cold row, not items; outgrown ones already go back to the shelf via sellOldShots).
- Shortcuts: the BUY store is one shots line, priced when opened and not refreshed when the shelf restocks (the store closes with the break); a cold listing needs the town stock shops on; hot store sales show in the ledger as live play income. A bot with nothing to list looks again at most once a minute.

## Castle manor (bots sow, harvest and sell crops)
Settings: `BotManor`, `ManorSteward`, `ManorStewardHours` (module.ini). Code: `ManorPlanner` (the weighing and the selling math, pure), `LivingManor` (reads and changes the real `CastleManorManager`), `ColdLife.manorPlan / shopAtManor / sellCrops / sowAndHarvest`, and for a live bot `PhantomManager.trySow / harvestCorpse`.
- **Who**: a solo hunter, each span, weighs manor work like potions against resting (`ManorPlanner.pays`): the crops a kill brings (the server's own sow and harvest chances, Strong Type multipliers and the level bonus, at what the castle's manager pays for the crop, the vendor's price once his list would be full) less the seed, against the kills the sowing (about 2 s) and harvesting (about 1.5 s) cost, with the kill value the potion planner uses. It also needs the Sowing skill's 10 s rest to allow it. It sows only on the monsters where the crops beat the seed.
- **Town**: in a town of the castle whose land it hunts, it buys the seeds (the real stock and price, the castle's treasury is paid, the stock goes down) and a Harvester once, with its other supplies. It sells the crops it holds to the castle's manager under his crop list (what he still takes, at his price, in his reward items; the list goes down) before the vendor sale; the rest go to the vendor.
- **Cold**: the span's kills x sow share x chances x crops, the seeds used, the kill rate cut by the seconds the casts take, the crops put in the bag.
- **Hot**: the live character uses the seed item on its target after claiming it (the Seed handler and Sowing skill) and the Harvester on the corpse in the post-kill window. Seeds and the Harvester ride on the character both ways like crystals; the crops it harvests are loot and go to the row's bag.
- **Steward**: as on retail, a castle with no owner has no manor (no seeds, no crops), so by default bots work the manor only around castles whose owner set it (a bot clan sets it with `ClanCastleOps`). `ManorSteward` (off by default, not retail) has a steward stock a castle with no owner (every seed it grows and every crop at reference prices, first reward item) and refill it every `ManorStewardHours`; its Manor Manager then trades with real players too. A castle with an owner is left alone.
- **Needs a live test**: the Sowing cast not being cut short by the next attack, the Harvester cast on the corpse, the steward's lists next to a client reading them.

