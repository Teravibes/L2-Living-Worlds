# Phantom combat measuring

Test only. Counts how phantoms deal their damage: weapon hits against skill hits, by class.

- Turn it on with `Enabled = True` in `config/module.ini` and restart.
- Every `IntervalMinutes` it writes `log/combat-measure.csv` with the totals since startup.
- Columns: class, weapon hits, weapon damage, skill hits, skill damage, and the skill share of hits and of damage.
- Damage over time and reflected damage are left out (reflection is told apart with `ModuleDamage.isReflected()`). A skill that hits several targets counts once per target.
- Only damage dealt by phantoms is counted. Real players and their pets are ignored.

Use it to compare a class before and after a playstyle change (for example an `attackAfterMs` Auto Attack window).
