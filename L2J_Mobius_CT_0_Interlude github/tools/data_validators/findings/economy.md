# Economy findings

Run: `python3 -I tools/data_validators/run.py --only economy` (3 hits, 2 groups). Tax floor used: 10 percent (lowest `baseTax`, `MerchantPriceConfig.xml`; `RequestBuyItem.java:227` charges `price*(1+baseTax+castleTax)`), so a hit is the best case for the player.

## Group 1: Community Board jewel set pays out more than it costs (REAL BUG)

- Check: MULTISELL_PROFIT
- `dist/game/data/multisell/custom/600010.xml:6` (entry 1), `:18` (entry 2)
- What is wrong: entry 1 sells 2x Ring of Seal (886), 2x Earring of Seal (854) and 1x Necklace of Seal (119) for 250,000 adena; entry 2 sells 2x Earring of Aid, 2x Ring of Aid and 1x Necklace of Aid for 500,000 adena. Each set is five items, so the price looks like it was set for one piece.
- Evidence: reference prices are 282000 / 295000 / 565000 (Seal) and 606000 / 404000 / 808000 (Aid), all sellable (no `is_sellable` set, default true, `ItemTemplate.java:150`). A merchant pays half (`RequestSellItem.java:185`): Seal set sells for 2*141000 + 2*147500 + 282500 = 859,500; Aid set sells for 2*303000 + 2*202000 + 404000 = 1,414,000. Nobody corrects it: the load-time price fix (`MultisellData.java:226-250`) only handles entries with exactly one product, and these have five. The list is open to everyone (`<npc>-1</npc>`, `MultisellData.java:287`) and is the "Jewels C-S" button in `data/html/CommunityBoard/Custom/merchant/main.html:13`. Custom multisells load because `CustomMultisellLoad = True` (`General.ini:672`).
- In-game effect: every click turns 250,000 adena into 859,500 (profit 609,500), or 500,000 into 1,414,000 (profit 914,000), repeatable without limit. Other CB lists in the folder (600012/14/16/24) are priced above sell value.
- Fix: price per piece. Either keep five products and raise the adena to at least the sell value plus a margin (Seal set above 859,500, Aid set above 1,414,000, e.g. ingredient count equal to the retail buy price of the items), or split into one entry per jewel at `reference price` adena (what the C-S shops charge).

## Group 2: Wolf pet armor upgrade (RETAIL?)

- Check: MULTISELL_PROFIT
- `dist/game/data/multisell/1000.xml:326` (entry 32)
- What: Wolf's Ring Mail (3894) + 26 Gemstone D + 25,800 adena gives Wolf's Bone Armor (3895). Bought from shops that is 60,613 adena (3894 at 5649 * 1.1, 26 gems at 1100, adena); the product sells for 65,000 (price 130000 / 2). Profit 4,387 per round at 10 percent tax, gone at about 25 percent tax or more (town dependent). Other steps of the line do not profit.
- Consistent code and data, looks like the original pet armor line (not a custom file, untouched since the merge that imported the data). Retail Interlude pet armor prices are not checked here. Decision belongs to the owner.

## Checks

- BUY_SELL_ARBITRAGE: 0 hits. Buylist 423 (`buylists/0000423.xml`) is modelled as reachable with no NPC and no tax: `RequestBuyItem.java:50,116,129` skip the merchant check for that id and tax rates stay 0 without a merchant (`:127-157`); it has no arbitrage. Shop rows in reachable lists checked. The load-time buylist price fix never applies because every file lists `<item>` before `<npcs>` (`BuyListData.java:165-170` needs the npc set first), so the check models the data as written.
- MULTISELL_PROFIT: 3 hits, 0 false positives seen (2 REAL, 1 RETAIL?).
- MULTISELL_LOOP: 0 hits. 4,908 one-item exchange edges, 43 strongly connected groups, searched up to 8 exchanges.
- MULTISELL_ZERO_COUNT: 0 hits.

## Not covered

- Buylists with no `<npcs>` block (141 files besides 423, all the bot/gear lists such as `0009948.xml`, `0030057.xml`) are skipped: `BuyListHolder.isNpcAllowed` is false for them, so only a GM or bot code reaches them. About 4,200 rows in them sell below half the reference price (many at price 0). If any player-facing code opens them, BUY_SELL_ARBITRAGE would fire. Same for multisell lists with no npcs.
- Ingredients no shop sells (drops, quest items, special currencies below 0) are not priced, so profit through drops is not seen.
- Loops with several ingredients/products and recipe cycles (`Recipes.xml`) are not in the graph; crafting profit is design.
- Castle/town tax is a 10 percent floor, not the real tax per town; `applyTaxes` and `isTaxIngredient` extras are ignored (they only raise cost).
- Enchant level, `maintainEnchantment`, ancient-adena bartering and player private shops are not modelled; `maintainIngredient` is ignored because `AltBlacksmithUseRecipes = True` consumes those ingredients anyway (`MultiSellChoose.java:215,253`).
- Bot/phantom Java that sells or buys outside these packets (livingpop) is not read.
