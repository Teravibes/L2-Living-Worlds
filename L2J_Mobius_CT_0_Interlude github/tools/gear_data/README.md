# Gear data tools

Read the datapack directly (run from `dist/game`). No server needed.

- `python3 ../../tools/gear_data/rank_sets.py data` ranks every armor set by role and grade (damage, tank, light, mage, healer), with the previous grade's sets alongside. The scores behind the gearing design doc's armor tables.
- `python3 ../../tools/gear_data/recipes.py data goals > modules/living-population/data/recipe_goals.tsv` regenerates the recipe goals file (only recipes some monster drops or spoils). Other modes: `shots`, `armor`, `wtop` (top weapons per type), `dualtop` (dual-sword parts), `item <ids>`.
- `python3 ../../tools/gear_data/gear_targets.py data modules/living-population/data/gear_targets.tsv` regenerates the D grade armor and jewelry targets bots buy straight to (value set chest and legs, top shop helmet, gloves, boots, shield, Elven jewelry); it stops when a target is sold by no NPC shop.

Mr. Cat's shop (NPC 31756) is left out of the shop sources on purpose.
