# Test Gear (GM, test servers only)

Outfits characters with a full set of one grade for their class, to take gear out of the picture while testing.
The set is what the living bots' gear rules would pick with an open purse: the best weapon of that grade, the chest
the armor table (`living-population/data/armor_ranks.tsv`) ranks first for the class's role (heavy damage, tank, light,
bow, mage, healer), the rest of that chest's set, the best shield and the best jewelry. Read from the server's item
data, so it follows item edits after a restart. At no grade, or without the table, the armor is the best P.Def per slot.

Each character also gets a test loadout, so every class can use all it has learned: 10,000 soulshots (fighters) or 5,000
blessed spiritshots (mages) of the grade, 10,000 arrows of the grade with a bow, 200 Greater Healing potions, 5
Scrolls of Escape, and 1,000 casts' worth of every item its skills consume (Spirit Ore, summoning crystals and the
like). Only what it lacks is given. A held bot carries 10,000 shots (5,000 for a mage) and 10,000 arrows of its set's
grade, topped up while held.

## Commands (GM only)
- `.testgear <grade> [me|target|party|bots]`: grade is `ng`, `d`, `c`, `b`, `a`, `s`, or `auto` (the grade each
  character's level allows). Default target is `me`.
  - `me`, `target`, `party`: real characters (and party phantoms) get the items in their bag and put on. What they wore
    before stays in the bag. Living bots among them are handled as below.
  - `bots`: every living bot (cold and live). Their gear is HELD: they buy, put on and wish for no other gear until
    released. Drops still go to their bag and are sold as usual.
- `.testgear release`: every held bot gets back the gear it wore before its first test set and shops for gear again.
- `.testgear status`: how many bots are held.

## Test gear for everyone (`TestGearAll`)

In the Living Population settings (config editor: Living Population, "Test gear for everyone"): Off, Auto, or a grade
(NG, D, C, B, A, S). On, every living bot wears a held set without a command, checked once a minute (new bots too).
With Auto each bot gets the grade its level allows and is dressed again within a minute of reaching a new grade, for
leveling and boss tests without gear in the way; real players also get their new grade's set and loadout when they
level into it (use `.testgear auto me` once for the grade you are at now). Turning it off undresses no one: use
`.testgear release` (this module on). While it is on, a release is undone within a minute. A bot the `.testgear` command
dressed keeps that set: the timed pass leaves it alone until a release (until a restart, as this is not saved).

## Notes
- A hold survives a restart (`LivingPopulation-testgear.txt` next to the population snapshot) until `.testgear release`.
- Needs gear kept per slot (the Living Population's `GearSlots` on); without it bots are not dressed.
- No enchants are given (the loadout above covers shots, arrows, potions and reagents). Giving the same character a set
  again puts on the pieces it already holds instead of adding copies.
- A held bot is given shots of its set's grade and topped up while held. Once released, a bot dressed above the grade
  its level allows looks for shots it cannot buy. Use `auto` for bots unless the test needs otherwise.
- Bots in the middle of going live or cooling are skipped (the reply says how many); run the command again.
- A character the autopilot drives is not dressed (its bag review would sell the gear taken off).
- A live bot's test shots and arrows come from its row (synced onto the character); it gets no extra reagents or potions.
- A held bot makes no gear errands and no trip for a crafted piece.
- Rows that do not keep gear per slot yet are skipped until the population converts them.
- The core part (the hold) is in the server jar: this module alone is not enough, rebuild the server.

## Changelog
- 1.1.1: review fixes: the Auto level-up set is the new grade's; `.testgear` sets are not redressed by `TestGearAll`; a
  release always lifts the hold; held bots take no crafted-piece trips; no live loadout extras sold as loot; autopilot
  characters are skipped; old rows convert with their own fit and wear the shadow copy of a C or B weapon from level 40.
- 1.1.0: sets follow the armor ranking by role (top-ranked chest and its set); test loadout of shots, arrows, potions
  and skill reagents; `TestGearAll` (Off/Auto/grade) dresses every bot without a command, and with Auto again at each
  new grade, players included; a set given again reuses the pieces held; a release ends the hold only once a live bot's own gear is back on. Needs Living Population 0.6.1 (the gear rules).
- 1.0.1: review fixes: sets were always empty (free offers were skipped), C and B sets now get a weapon, bots between
  live and cold are skipped instead of keeping their old gear while held, a release restores before lifting the hold,
  status counts only bots that exist, the reply counts only pieces actually put on.
- 1.0.0: first version.
