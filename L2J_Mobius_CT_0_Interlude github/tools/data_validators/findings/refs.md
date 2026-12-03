# refs ledger (check_refs.py)

Run: `python3 -I tools/data_validators/run.py --only refs` (after merging index fix d6577a38; counts unchanged by it). Paths below are under `dist/game/data/`.

## REAL BUG

### R1. Seven "- Light" weapons name skill 3498, which does not exist (ITEM_SKILL_MISSING)
- `stats/items/04600-04699.xml:1063` (4683 Stormbringer), `04700-04799.xml:224` (4707 Sword of Nightmare), `:392` (4713 Flamberge), `04800-04899.xml:1080` (4836 Scythe), `:1345` (4845 Bec de Corbin), `:1698` (4857 Great Axe), `05600-05699.xml:270` (5608 Carnage Bow), all `- Light`.
- Evidence: no `<skill id="3498">` in `stats/skills`. `Item.giveSkillsToOwner` (Item.java:1783-1806) loops `getSkills()`, `holder.getSkill()` is null (SkillHolder.java:56-64, SkillData.getSkill returns null), then `skill.isPassive()` -> NullPointerException. It runs when the item enters PAPERDOLL (`setItemLocation`, Item.java:380-410) and for every worn item at login (`EnterWorld.java:514` applyItemSkills). The items are obtainable: Blacksmith of Mammon multisell 311262509 hands them out.
- In game: equipping one of these weapons throws; logging in wearing one throws inside EnterWorld.
- Fix: add skill 3498 ("Special Ability: Light", the weight-halving one) to `stats/skills`, or delete the seven `<skills>` blocks. Needs a decision which (retail has the skill).

### R2. Majestic Leather set sells the Plate chest (NAME_MISMATCH)
- `multisell/custom/600016.xml:100`: production id 2383 (Majestic Plate Armor); comment and the rest of the entry (5775/5787 light gauntlets/boots) say 2395 (Majestic Leather Armor).
- In game: the Community Board "Armors A" shop (npc -1, `html/CommunityBoard/Custom/merchant/main.html:19`) sells a Plate chest for the 26,412,000 leather price instead of 35,216,000.
- Fix: `id="2383"` -> `id="2395"` at line 100.

### R3. List 697 has Avadon Boots under a Blue Wolf comment and lacks two Blue Wolf pieces (NAME_MISMATCH)
- `multisell/697.xml:168`: id 5731 is "Avadon Boots - Light Armor", comment says "Blue Wolf Leather Armor". Every other set in the list has armor, gloves, boots; Blue Wolf has only boots (5735), so 2391 (Blue Wolf Leather Armor) and 5719 (Blue Wolf Gloves - Light) are missing. Avadon has 2390, 5715, 5731.
- In game: Mr. Cat (31756, Test Server Helper) cannot sell Blue Wolf light chest and gloves. Test NPC, low impact.
- Fix: add the two entries (286712000 adena each, like their neighbours) and correct the comment at line 168 to Avadon Boots - Light Armor.

### R4. 16 manor crops use seed items that do not exist (DATA_REF_MISSING)
- `Seeds.xml:134,135,168,169,192-195,232-235,274-277` (seedId 17087, 17088, 15327-15340), level 79/82 rows.
- Evidence: no such items. `Seed.java:46-53` falls back to price 1; `ExShowSeedSetting` (:44) and `ExShowCropSetting` list every seed of the castle, so the manor windows show 16 rows for items the client and the item table do not have; nobody can obtain the seeds.
- Fix: delete those 16 `<crop>` rows (they are later-chronicle seeds), unless the items are added.

### R5. Recipe 436 duplicates recipe 138 (RECIPE_REF_MISSING)
- `Recipes.xml:4266`: same recipeId 5008, same name `mk_pata_i`, same ingredients and product as `Recipes.xml:1169`. `RecipeData.getRecipeByItemId` (:273-285) returns one of them; the other is dead and bots listing recipes see Pata twice.
- Fix: delete recipe 436 (lines 4266-4276).

## RETAIL? (not decided)

- **Antharas drop chance above 100**: `stats/npcs/29000-29099.xml:998` (29019, chance 200), `:3389` (29066), `:3588` (29067), `:3787` (29068), 148.76 each; single-item group for item 8620. The roll is `Rnd*100 < chance` (NpcTemplate.java:1086-1093), so 200 and 148.76 both act as 100%: it always drops. Consistent code; retail value unknown.
- **Item 61 commented "Mithril Gloves"** in 13 drop groups (npcs 20216, 20603, 20631, 20832, 20937, 21602, 21603, 21690, 21704, 25041, 25223, 25385, 25391). Item 61 is "Mithril Plate Gloves"; "Mithril Gloves" is item 2450. 13 identical pairs look like an old name in the comment rather than a typo'd id, but whether retail drops 61 or 2450 cannot be told from the files.
- **Items 5342/5343 "Recipe: Phoenix Earring"** (`stats/items/05300-05399.xml:726,740`): handler ItemSkills with skills 2584/2585 that do not exist; no `Recipes.xml` entry, no drop or shop sells them. ItemSkillsTemplate is null safe (:78), so using one does nothing. Unobtainable stubs.
- **Item 3038 "Blueprint: Summon Mechanic Golem"** has handler Recipes but no recipe names it (`stats/items/03000-03099.xml:562`; Recipes.java:57-60 returns false). It is the learn item of `skillTrees/1stClass/Artisan.xml:57`; the handler is a harmless no-op.

## REVIEWED (in REVIEWED)
- 36 `PetSkillData.xml` rows (npc 14261-14264, 14445-14448, 14629-14632): no such npc exists, so the row is never read.
- `multisell/002.xml:46`: 7120 is the "Scroll of Escape to Orc Village" of the 7117-7120 series; the comment uses item 6663's wording.
- `multisell/301660373.xml:46-82`: six recipes 4953/4959/4958/4998/4992/4993; comment says "Sealed" (5744-5754), but only the 49xx ones are in `Recipes.xml`, so the produced ones are right.
- DROP_GROUP_SUM npc 20651 group 2 (100.30) and 22060 group 1 (100.08): rounding.

## Checks
| check | raw hits | real / not | false-positive rate seen |
|---|---|---|---|
| DROP_ITEM_MISSING | 0 | | 0 |
| DROP_GROUP_SUM | 6 | 4 RETAIL?, 2 rounding | first version (sum must equal 100) fired 284 times; under 100 is normal ("nothing" share), so it now fires only above 100 |
| NPC_SKILL_MISSING | 0 | | 0 (comments on skillList are per-level labels, so no NAME check there) |
| MULTISELL_ITEM_MISSING / MULTISELL_NPC_MISSING | 0 / 0 | | 0 |
| BUYLIST_ITEM_MISSING / BUYLIST_NPC_MISSING | 0 / 0 | | 0 |
| SKILLTREE_SKILL_MISSING / SKILLTREE_NAME_MISMATCH / SKILLTREE_LEVEL_GAP | 0 / 0 / 0 | | skillName is a per-level label ("Expertise C" on skill 239), so it fires only when the name belongs to another skill |
| ARMORSET_REF_MISSING | 0 | | 0 |
| RECIPE_REF_MISSING | 1 | 1 real (R5) | 0 |
| RECIPE_ORPHAN_ITEM | 1 | 1 RETAIL? | 0 |
| ITEM_SKILL_MISSING | 9 | 7 real (R1), 2 RETAIL? | 0 |
| ITEM_HANDLER_UNKNOWN | 0 | | 0 |
| DATA_REF_MISSING | 52 | 16 real (R4), 36 dead rows | 0 false, 36 harmless |
| NAME_MISMATCH | 22 | 2 real (R2, R3), 13 RETAIL?, 7 reviewed | 7/22 wording variants |

## Not covered
- Enchant-route skill levels (above 100) are accepted without checking.
- Module data (`dist/game/modules/*/data` items/npcs/skills) counts as loaded whether or not the module is enabled; module-only xml of other types is not read.
- Item `recipe_id` back-pointer: no Java reads it, so no check.
- NPC `Privates`/minion ids, spawns, html, scripts, bots, `EnchantItemGroups.xml`, `Doors`, zones: other areas.
- Skills inside skill XML (summons, effects naming other skills), `SchemeBufferSkills`, quest scripts.
- NAME_MISMATCH only sees a comment that is the exact name of another known item/npc/skill; free-text or misspelt comments are ignored. Duplicate armor-set chest ids and duplicate ids across files are not checked.
- Level 0 pet skills are accepted as level 1 (formula-by-pet-level).
