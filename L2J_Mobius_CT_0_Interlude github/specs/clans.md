# Clans for living bots (separate project after cold sim 3.0)

Designer: Opus. Implementer: Sonnet, one phase per session; Opus reviews each. Branch: its own branch off the cold sim work once 3.0 merges (user decision). Rules: as `specs/item-10-pve-effects.md` "Rules for every phase" (no guessed numbers, cold mirrors hot, smallest change, tests, no run_all.sh, no commit without the user).
Goal (user, 2026-10-19): baseline clan functionality as the base for later mass PvP and sieges: a shared treasury, progressing the clan level with real costs, and shared group goals pursued by the clan's bots. Shape: a **ClanDirector** like `RaidDirector`, embodied by the clan leader bot.

## Today (verified)
- `managers/BotClanManager.java` (457 lines): synthetic clans built from `data/BotClans.xml` at boot, never written to `clan_data`, membership in memory only (runtime `ClanMember`), fixed level from XML; crests reused by bytes (`CrestTable.findByData`). Used by field phantoms (population `botClan`), LFM recruits and town fakes. Crest delivery has its own solved history: skill `l2-bot-clan-crest-fix`.
- Living Population bots never join them: `PhantomManager.finishSpawn` skips `attachBotClan` when `living != null`.
- Sieges, wars, alliances, clan warehouse, reputation and clan skills all work on REAL clans (`ClanTable`, `Clan`), so bot clans for sieges must be real.

## Server rules to mirror (verified 2026-10-19)
- Create (`ClanTable.createClan`, ClanTable.java:175): leader level >= 10, not in a clan, past the clan-create penalty, name alphanumeric 2-16 chars and unique.
- Level up (`Clan.levelUpClan`, Clan.java:2545), leader pays: 0->1 20,000 SP + 650,000 adena; 1->2 100,000 SP + 2,500,000 adena; 2->3 350,000 SP + Blood Mark (1419); 3->4 1,000,000 SP + Alliance Manifesto (3874); 4->5 2,500,000 SP + Seal of Aspiration (3870); 5->6/6->7/7->8 clan reputation `ClanLevel6/7/8Cost` (FeatureConfig defaults 5000/10000/20000; read the ini) and members >= `ClanLevel6/7/8Requirement`.
- Researched 2026-10-19: see `specs/research-clans.md` (level-up items, reputation sources, member caps, join rules, warehouse access). Key facts: the level 3-5 items come from Blood Queen drops (1419) and clan quests Q501 (3874) and Q503 (3870); levels 7-8 need 50/80 members but the main pledge caps at 40, so sub-units (academy, royal guard, knights) are needed; the clan warehouse loads without anyone online but only the leader withdraws. Previously listed to research (kept for reference): how 1419/3874/3870 are obtained (clan quests), every source of clan reputation in this datapack (clan quests, raid kills, sieges, olympiad, member level-ups if any), max members per clan level, join rules and penalties, clan warehouse access rules.

## Phase C1: real clans for living bots
1. A living bot that meets the create rules can found a real clan through the server's own path (`ClanTable.createClan` or the same steps for an offline character: research how to do it without an online Player; do not write clan_data by hand). Names from a name list or generator like bot names (no guessed real-player names).
2. Living bots join real clans (invite/accept per server join rules: level, penalties, member cap by clan level). Cold rows record the clan id (stats_json counters or the character's own clan link: the character is persistent, so prefer the server's own membership).
3. Hot parity: a hot living bot simply is a member of its real clan (crest and name show natively). Crest art for new clans: reuse the crest pipeline from `l2-bot-clan-crest-fix` (ask the user for the art source).
4. Non-living phantoms keep the synthetic bot clans unchanged.
Tests: a level 9 bot cannot found a clan; a level 10 one can; membership survives a restart and a hot/cold handoff.

## Phase C2: ClanDirector in the leader
1. Each clan leader carries a rolled temperament (for example greed, ambition, aggression), stored with the clan. Values and ranges must be stated as manual user values (no server source): ask the user.
2. Director tick (like `RaidDirector.tick`): reviews the clan's state and sets goals in priority order: grow (recruit nearby compatible bots), fund the treasury, level the clan, group goals.
3. Treasury: the real clan warehouse holds the clan's adena. Members tithe a share of their income into it (share set by the leader's temperament; manual value, ask the user); the leader spends it on level-ups and later on wars/sieges. Cold: an accounting entry against the real warehouse; hot: the real deposit.
4. Level-ups: when the leader has the SP and the clan has the adena/items, the leader levels the clan through the server rule above (SP from the leader's own row; adena drawn from the treasury to the leader first).
Tests: a clan with funds and a qualifying leader levels up and pays exactly the server cost; a poor clan does not.

## Phase C3: group goals and reputation
1. Clan parties and raids: clanmates are a lot more likely to party and raid together (user 2026-10-19): x3 group-roll weight and RaidDirector prefers one-clan teams; the hook is built in item 7 (specs/item-07-parties.md decision 8).
2. Clan quests for the level 3-5 items and reputation (once researched): the director assigns members to them (needs the quest runner, item 17).
3. Clan raids: the director asks `RaidDirector` for raids with clan members (more reputation if the server gives it for raid kills; quote the source).
4. Clan level 6+ by reputation from those sources only.
Tests per source added.

## Later (out of scope here)
Wars, alliances, castle/fortress sieges (the user's next goal), clan skills, academy, sub-units, clan chat beyond a basic flavor line.

## User decisions (2026-10-19)
1. **How many:** about 1 clan per 100 bots on the server (ratio, so 2,000-5,000 bots -> roughly 20-50 clans). Not every bot joins one; the director decides clan-dense or sparse from the ratio.
2. **Leaders (clarified):** appointed by the population director (`PopulationDirector`). A leader is a bot whose class path has a 3rd class; it does not have to have reached it. Bots' paths are fixed from birth (`ClassPath.next` is stable per bot), so the real gate is the server's clan-create rule (level 10+). **At least one leader per 3rd class** (Interlude ids 88-118: 31 classes), so at least 31 clans; with the ratio, clans = max(31, bots / 100). These leaders are the bots that also vie for their class's hero spot.
2b. **Size (target members):** small / medium / large / huge. CONFIRMED (user 2026-10-19): 15 / 30 / 40 / 80, chosen from the server's own limits (15 = level 1 cap, 30 = level 3 cap and level 6 requirement, 40 = main roster cap, 80 = level 8 requirement with academy/royal guard/knight sub-units). Roll weights: equal (25% each), confirmed.
2c. **Ambition (target clan level):** low / medium / high / top. CONFIRMED (user 2026-10-19): 2 / 5 / 7 / 8 (2 = adena and SP only, 5 = after the clan-quest items, 7 = reputation tier needing 50 members, 8 = the top here). An ambition needs the size to match: level 6 needs 30 members, 7 needs 50, 8 needs 80, so when the size cannot support the ambition, the size is raised to the smallest that can (an ambitious leader recruits more); confirmed. Roll weights: low 40%, medium 30%, high 20%, top 10%, confirmed.
3. **Temperament (manual user values, no server source):**
   - Tithe, tied to ambition (user 2026-10-19), within 1-10% of members' income, rolled uniformly inside the band. CONFIRMED bands: low 1-2%, medium 3-5%, high 6-8%, top 9-10%.
   - War stance, rolled per leader: **Peaceful** 70% (never starts wars), **Aggressive** 25% (starts 1-3 wars), **Bloodthirsty** 5% (starts wars with nearly every clan). Wars themselves are later work (see "Later"); C2 stores the stance.
4. **Crests:** pick one at random from the existing crest sets in `dist/game/data/crests` (1,043 `clan-*` sets with pledge_16x12.dds/.png, 561 `ally-*` sets), the same folders the config editor (`tools/l2admin`) and `BotClans.xml` use; never two clans with the same set.
5. **Real players' clans:** living bots may join real players' clans with a better-than-even acceptance roll, like parties.

## Built: Phase C1 (2026-10-19, branch wip/clans-c1; compiles and unit-tested, not run live)
- Code: `livingpop/ClanRules` (pure: founding rule, 31-class floor, rolls, recruit order, crest pick, the book), `livingpop/LivingClans` (the director), hooks in `LivingPopulationManager` (`startClans`, `onClanInvite`, tick, save), `RequestJoinPledge`, `EnterWorld` (crest push), `PhantomManager.livingCharacterId`, `BotClanManager.pledgeCrest/crestSets`. Setting `LivingClans` in module.ini. Rolls and crest set per clan: `LivingPopulation-clans.txt`.
- Cold founding: `new Clan(IdManager.getNextId(), name)`, `setLeader`, `Clan.store` (Clan.java:1036), `ClanTable.registerClan` (ClanTable.java:150), the leader's `characters.clanid` row (the same columns `Player.storeMe` writes, Player.java:370); this is `ClanTable.createClan` (ClanTable.java:175-233) minus the Player and its packets; its checks are `ClanRules.mayFound`. A bot with no character gets one (not spawned) from `PhantomManager.livingCharacterId`.
- Hot: the same rows; a live character is linked when it enters the world (`LivingClans.attach`, what Player.java:6981-7003 and EnterWorld.java:738 do). Invite by a real clan: `RequestJoinPledge` -> `onClanInvite` -> 60% (`PARTY_ACCEPT_PERCENT`, MANUAL).
- Shortcuts: see the class comment of `LivingClans` (cold bots only, level 0 clans cap at 10 members until C2, no create event, fixed 5-minute pass and 50 joins per pass).

## Built: Phase C2 (2026-10-19; compiles and unit-tested, not run live)
- Treasury: `LivingClans.tithe` takes the clan's rolled % where income is credited (cold: after `addHunting` in the resolve loop; hot: `HotColdHandoff.capture`, a real `reduceAdena` on the character); `flush` deposits into the real clan warehouse offline-safely (`ItemContainer.addItem` ItemContainer.java:262 + `Item.updateDatabase(true)` Item.java:1255; the bulk `updateDatabase` skips an offline owner, ItemContainer.java:578).
- Level-ups: `ClanRules.levelCost/levelUpCost` mirror Clan.java:2557-2608; `LivingClans.levelUp` pays from the treasury, the leader's SP and held item, then `Clan.changeLevel` (Clan.java:2705). Stops at the ambition; the member cap follows the level (Clan.java:617-654, 2283).
- Items 1419/3874/3870: only Blood Queen (npc 18001, level 60, Seal of Shilen spots 4 and 7) drops 1419 (about 20% a kill), but the cold loot never rolls it (no reference price and `immediate_effect` count it a herb in `DropYield`). 3874/3870 are quest rewards (Q501/Q503, C3). So clans reach level 2.

## C2 fixes (2026-10-19)
- Blood Mark: the cause was only that it has no price (`DropYield` sells-price filter); it is not a herb (`ex_immediate_effect` is what `herb` reads). `DropYield.Items.carried` now keeps unpriced real drops (not quest items, herbs or gear). Same rule now also carries: Key of Splendor Room, Breaking Arrow, Anteroom Key, Chapel Key, Key of Darkness, Apiga, Pirate's Booty, the six Philosopher's Stone Transmutation Circles, Philosopher's Stone Ore and Conversion Formula, Magic Reagents (they sell to the vendor for nothing at the next town visit). Clan members keep 1419/3874/3870 (`ColdLife.keep`); cold members hand them to the clan warehouse each pass, a hot member's real pickup moves there at capture; the level-up reads the warehouse.
- A hot leader levels the clan through `Clan.levelUpClan(player)` with the goods handed to the character.
- Tithes flush into the warehouse at every snapshot. Real player clans get `ClanRules.PLAYER_CLAN_TITHE` 4% (MANUAL; the server has no clan tithe).

## Built: clanmate parties, traits and party history (2026-10-28; compiles and unit-tested, not run live)
- Clanmate parties: `BotParties.CLANMATE_WEIGHT` 3.0 (MANUAL). A bot is three times as likely to want a party while a clanmate hunts its zone (`groupChance`), prefers a party with a clanmate in it, and leftover seekers pair up by clan first.
- Traits: `livingpop/BotTraits`, four traits 0 to 100 (sociability, ambition, loyalty, aggression), rolled from the bot id (average of two even rolls, MANUAL) and saved in `stats_json`; an older row rolls the same traits.
- Party history: `livingpop/PartyHistory`, runs together and last time per partner, up to 20 (MANUAL), saved in `stats_json`.
- Shown in the l2admin monitor bot card ("Clan and personality") and the GM panel's bot details. Nothing reads them for behavior yet (Phase 2 onward).

## Built: Phase 2, clan membership (2026-10-28; compiles and unit-tested, not run live)
- Settings in `modules/living-population/config/clans.ini` (`LivingClans.loadSettings`, `ClanRules.Settings`, defaults `ClanRules.DEFAULTS`). User decisions 2026-10-28: real players are never tithed; bots in a player's clan leave at half the rate and never while its leader is online; existing clans keep their leader; rejoin wait 1 day; the rest as proposed.
- Leaders: `ClanRules.chooseLeaders(..., score)` with `leaderScore` (ambition 50, sociability 30, partners 20).
- Joining: `LivingClans.recruit` by `ClanRules.lookChance` and `fit` (role need from `roleOf` on the bot's end class, runs with members, leader's zone, level gap), minimum fit 20, best matches first.
- Leaving: `LivingClans.leave`, `ClanRules.mood` and `leaveChance` (daily chance spread over passes), `Clan.removeClanMember` with `DaysBeforeJoinAClan`, hot on the game thread and not in combat. `ClanLife` keeps join time, last clan left and mood in `stats_json`.
- Players: `.clanjoin` (module script) and `LivingChat.asksToJoinClan` in `handleWhisper` and `handlePartyChat` (ChatParty hook) call `LivingPopulationManager.requestClanJoin`; `LivingClans.requestJoin` / `answerPlayer` follow RequestAnswerJoinPledge's steps with the bot leader as inviter, then `Player.storeMe`. Players count against the clan's rolled size like bots (`memberCap`). Review 2026-10-28: a bot whose first choice is full tries its next best clan in the same pass. Refusal waits are `refusal|player|clan|until` lines in the clan book.
