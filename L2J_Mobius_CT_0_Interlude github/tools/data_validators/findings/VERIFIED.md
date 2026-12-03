# Verified hits (my check of each builder ledger, temporary, removed before the PR)
Verdicts: FIX (exact change) / NO (why) / DECISION (his call) / RETAIL (source needed).

## config (tools/dv-config)
- FIX: `config/General.ini:357` AltVillagesRepQuestReward and `config/Player.ini:179` FakeDeathUntarget: delete the trailing space (Properties keeps it; `Boolean.parseBoolean("True ")` is false, ConfigReader.java:115). Latent: both ship False.

## bots (tools/dv-bots)
- FIX (dead data): `SellBuffData.xml` 29 skill ids absent from stats/skills (later-chronicle buffs). Inert (SellBuffsManager only matches skills the player has). Delete the rows.
- NO: Routes.xml gordon: Gordon spawns from raidboss_spawnlist.sql:230 at the exact route target; check fixed by its builder.
- NO (dead data, leave): Routes.xml rune_ghost1b: Q21 spawns the page elsewhere and walks it itself.

## html (tools/dv-html)
- FIX: `scripts/ai/others/CastleChamberlain/35555-du.html:4-7` `bypass -h bypass -h Script` -> `bypass -h Script` (four door buttons dead).
- FIX: `scripts/ai/bosses/Core/899099.html:2-3`: custom cube links use `npc_%objectId%_teleport OTHER n` but 899099 has no teleporter list; Core.java:307-325 already handles `TELEPORT floor3` / `TELEPORT ground`. Change the links to `bypass -h Script Core TELEPORT floor3` and `... TELEPORT ground` (builder's teleporter-xml fix is wrong: those destinations are Cruma 2F/Core room, not 3rd floor/entrance).
- FIX: `html/default/30949.htm:8` Keplon (Folk, live page via Npc.getHtmlPath) `bypass -h talk_select` -> `bypass Script` (the form 1176 other pages use).
- NO (latent, leave): ClassMaster `test_server_helper001a.html` Buy0-7: ClassMaster ships disabled (`config/ClassMaster.xml:3`), later-chronicle helper page.

## economy (tools/dv-economy)
- DECISION (real exploit, enabled): `multisell/custom/600010.xml` Community Board "Jewels C-S" (CommunityEnableMultisells = True, open to all via npc -1): Seal set 250,000 adena -> 5 pieces with item price 1,719,000 (merchant pays 859,500); Aid set 500,000 -> 2,828,000 (pays 1,414,000). Prints ~609k / ~914k adena per click. Options: set price to the five pieces' total, or the pieces' sell value as a floor.
- RETAIL: `multisell/1000.xml:326` Wolf's Bone Armor upgrade: profit only below ~25% tax (pet armor manager line).
- Check gap sent back: buylist 423 is buyable with no NPC (RequestBuyItem.java:50,116); no arbitrage in it today (checked by hand).
