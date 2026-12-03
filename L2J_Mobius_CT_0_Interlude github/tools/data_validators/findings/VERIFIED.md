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

## spawns (tools/dv-spawns)
- FIX (core): `model/spawns/Spawn.java:552-554` ground snap compares squared distance to 300 (LocationUtil.calculateDistance(..., true, true)), real limit 17.3: monsters 18-299 off the geodata floor keep the data z. Pass squared=false. Moves ~1274 monster spawns onto the floor; say so in the PR.
- FIX: `spawns/Others/17_23.xml:6` z -35924 -> -3600 (Vuku Orc Fighter); `spawns/Others/18_22.xml:69` z -29200 -> -2920 (Ol Mahum Guard). Neighbouring rows confirm.
- FIX: `spawns/Rune/StakatoNest.xml:99` exact duplicate of :98 (22108): delete.
- RETAIL: Fenril Hounds 29030/29033/29036/29037 (`Others/25_14.xml:4-7`) exist nowhere (RaidBoss type skipped by SpawnData.java:176, raid table rows commented out).
- DECISION (needs in-game look, not fixed): SPAWN_NO_FLOOR 403 points > 300 off the geodata floor (Mithril Mines 66, Others/21_16.xml 111, town NPCs on roof layers 39, ...); TELEPORT_NO_FLOOR chamberlain 35226 Ancient Battleground.

## scripts (tools/dv-scripts)
- FIX: CastleChamberlain 35555-du.html double -h (same as html).
- DECISION: `CastleChamberlain/chamberlain-23.html:8` "Manage the next siege time" sends `siege_change`, handled nowhere (siege dates come from config/SiegeSchedule.xml). Recommend removing the button.
- NO: items 9910/9911/9912 (Blood Oath/Alliance, Knight's Epaulette, later chronicles) missing: CastleWarehouse warehouse-04 is linked from no page (event links are validated against the last page shown), so Receive/Exchange are unreachable; CastleCourtMagician epaulette exchange likewise later-chronicle. Do NOT add the items.
- NO: Tunatun (31537) gives missing item 15473, but Tunatun spawns nowhere (dead Gracia script).
- FIX (minor): `ai/others/ValakasTeleporters/ValakasTeleporters.java:192` default returns `<id>.htm`, which getHtm only looks for in the script/quest folders (Quest.java:2345-2351); the pages live in html/default. Return `"data/html/default/" + npc.getId() + ".htm"` so the Quest button reshows the gatekeeper page.
- RETAIL: `html/default/30601-1.htm:6` Newbie Guide `Script 0` always shows the no-quest message.

## refs (tools/dv-refs)
- FIX (crash): 7 "- Light" weapons (4683, 4707, 4713, 4836, 4845, 4857, 5608) list skill 3498, which does not exist. SkillData.getSkill returns null (SkillData.java:282-283), Item.giveSkillsToOwner calls skill.isPassive() on it (Item.java:1800-1806): NPE on equip/login, and the weapons' other skills (3599, 3552) are never given. "Light" is already the weight (e.g. Stormbringer 1430 vs Light 430). Remove the 3498 `<skill>` line from each; keep the other skills.
- FIX: `multisell/custom/600016.xml:100` Majestic Leather set produces 2383 (Majestic Plate Armor) -> 2395 (Majestic Leather Armor). Line 88 (plate set) stays 2383.
- FIX (minor, test NPC): `multisell/697.xml:168` 5731 (Avadon Boots) under "Blue Wolf Leather Armor" -> 2391. Not adding the missing gloves row (would be guessing content).
- FIX if safe: `Seeds.xml` 16 crops whose seed items (17087, 17088, 15327-15340) do not exist: delete the rows ONLY if CastleManorManager loads saved manor rows for unknown seeds without error (read it; else leave and report).
- NO: recipe 436 duplicates 138 (same recipe item 5008): harmless, and recipe ids are saved in players' recipe books.
- NO: Antharas 8620 chance 200 in a one-item group (always drops either way); item 61 drop comments; 5342/5343 skills (items unobtainable); 3038 handler (no effect).

## Build list
Branch `fix/validator-data-bugs` (off main, one commit per bullet):
1. config trailing spaces (General.ini:357, Player.ini:179)
2. SellBuffData.xml: delete the 29 rows with missing skills (list from `run.py --only bots`)
3. CastleChamberlain/35555-du.html:4-7 double `bypass -h`
4. Core/899099.html: links -> `bypass -h Script Core TELEPORT floor3` / `TELEPORT ground`
5. html/default/30949.htm:8 `bypass -h talk_select` -> `bypass Script`
6. ValakasTeleporters.java:192 default -> `"data/html/default/" + npc.getId() + ".htm"`
7. spawns: Others/17_23.xml:6 z -3600; Others/18_22.xml:69 z -2920; Rune/StakatoNest.xml:99 delete
8. items: remove skill 3498 from the 7 Light weapons
9. multisell 600016.xml:100 -> 2395; 697.xml:168 -> 2391
10. Seeds.xml 16 rows (conditional, see refs)
Branch `fix/spawn-ground-snap` (off main): Spawn.java:554 squared true -> false.

## Independent review
- Batch A (config, sellbuff, chamberlain, Core cube, Keplon, Valakas, ground snap): all AGREE on the in-game path. Core cube matches retail (L2jBrasil teleporter/31842.htm: "Return to the 3rd floor" / "Go above ground"). Keplon matches retail (Quest-list button). Valakas: correct but latent (no page sends an empty `Script ValakasTeleporters` to those NPCs); PR text says so. Ground snap: concern on flyers checked by me: of the ~1307 moved points, 1092 sit 18-299 BELOW the floor (underground) and 215 above (Hungry Eye, winds, ghosts: server movement already puts them on the geodata floor once they move); only 3 RaidBoss points. Keep, with the PR note.
- Batch B (spawn z/duplicate, Light weapons, multisell ids, Seeds rows): all AGREE. Retail confirms: L2jBrasil has no skill 3498 and no skills on "_light" weapons; its seeds.csv has none of the 16 removed seeds. Nit: three weapons keep an empty `<skills>` block (parses safely: DocumentItem.java:269-295, ItemTemplate.java:170) -> remove the empty element in the fix round.
- RETAIL (new, for him): 14 retail Interlude seeds are missing from Seeds.xml on main (5045, 5679, 6735, 6740, 6746, 6752, 6761, 6766, 6772, 6778, 8523-8526), incl. castle 8's level 82/85 crops. Items exist.
