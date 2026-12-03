# config ledger

Scope: 81 shipped .ini files (`dist/game/config`, `dist/login/config`, `dist/game/modules/*/config`), 2266 keys, against every `ConfigReader` in `java/` plus the module scripts' `context.config()` calls. Run: `python3 -I tools/data_validators/run.py --only config`.

Result: the datapack and the Java agree almost everywhere. No key is read without being shipped, no shipped key is unread, no key is read from the wrong file, no value fails to parse. Two latent value typos and one reviewed default difference are all there is.

## Group 1: boolean value with a trailing blank (INI_BAD_VALUE), REAL BUG (latent)
- `dist/game/config/General.ini:357`  `AltVillagesRepQuestReward = False ` (trailing space), read at `java/org/l2jmobius/gameserver/config/GeneralConfig.java:260` with `getBoolean(..., false)`.
- `dist/game/config/Player.ini:179`  `FakeDeathUntarget = False ` (trailing space), read at `java/org/l2jmobius/gameserver/config/PlayerConfig.java:332` with `getBoolean(..., false)`.

What is wrong: `ConfigReader` loads the file with `java.util.Properties.load` (`commons/util/ConfigReader.java:65`), which keeps trailing blanks in a value. `getBoolean` calls `Boolean.parseBoolean(value)` (`:115`), which is true only for exactly "true" (any case). `"False "` and `"True "` both give false.

In-game effect today: none, the value is false and the default is false. Latent: an admin who edits the word to `True` and leaves the blank (the usual way to change these lines) turns nothing on: the village repeatable quest reward stays at its normal amount, and a fake-deathing player stays targeted. The same file was shipped to every install, so every install has the trap.

Fix (data, exact): remove the trailing space on `General.ini:357` and `Player.ini:179` (`AltVillagesRepQuestReward = False`, `FakeDeathUntarget = False`). Optional hardening in code, not needed: `ConfigReader.getBoolean` could `trim()`; not part of this tool's job.

## Group 2: `Enabled` of module living-population read with two defaults (INI_DEFAULT_CONFLICT), REVIEWED
- `java/org/l2jmobius/gameserver/modules/ModuleManager.java:122` `getBoolean("Enabled", false)` (decides resource registration) and `dist/game/modules/living-population/scripts/LivingPopulationModule.java:95` `getBoolean("Enabled", true)` (decides start-up).
- Evidence: `dist/game/modules/living-population/config/module.ini:11` sets `Enabled = True`, so neither default is used. They would only disagree if someone deleted the line: the manager would then register nothing while the script would start. Only an issue after a hand edit that removes the key; added to REVIEWED.

## Not a bug, listed because the check saw it
- `INI_FILE_UNREAD dist/game/modules/living-population/config/quests.ini`: no `ConfigReader` opens it; `LivingPopulationManager.questsOff` (`livingpop/LivingPopulationManager.java:189`, path constant `:186`) parses `Q<n> = True|False` lines by hand. REVIEWED.

## Checks
| check | hits | false positives seen |
|---|---|---|
| INI_KEY_MISSING | 0 | 1 in the first run (`ThreadsForLoading`, `ThreadConfig.java:63`, guarded by `containsKey`), fixed: a key behind an explicit `containsKey` is not a silent default |
| INI_KEY_UNREAD | 0 | 12 in the first run (`TargetFrame.*` in `Custom/Fermata.ini`, read by `TargetFramePolicy.java:72` with the key `"TargetFrame." + category.name()`), fixed by modelling a key built from `+` pieces as a pattern |
| INI_KEY_WRONG_FILE | 0 | 0 |
| INI_DEFAULT_CONFLICT | 1 | 1 (Group 2, reviewed) |
| INI_BAD_VALUE | 2 | 0 |
| INI_FILE_MISSING | 0 | 0 |
| INI_FILE_UNREAD | 1 | 1 (quests.ini, reviewed) |

Cross-check done by hand: all 389 keys of `living-population/module.ini` appear as a quoted literal in `LivingPopulationModule.java`.

## Not covered
- Readers whose file name is built at run time (`tools/Search.java`, `tools/DatabaseInstaller.java`) and `dist/db_installer/config`, `dist/launcher/launcher.ini`: not scanned.
- `Network.ini`: `ConnectionConfig.java:85` iterates `getStringPropertyNames()` and filters by a regex, so every key of that file counts as read; a misspelled buffer-pool key there is not seen.
- A `ConfigReader` handed to another class as a parameter (`TargetFramePolicy.load`): its key pattern only silences dead-key hits, it is not matched to a file, so a missing key behind such a reader is not seen.
- Keys passed through a variable or helper with no literal (`getInt(name, ...)`) are matched as "anything": no dead-key hit can come from a file that has one. `getEnum`/`getIntArray`/`getDuration` values are not parsed.
- Duplicate keys inside one .ini (the last one wins in `Properties`) are not reported.
- Values being sensible (a rate of 0, a typo in an enum name) are not judged.
- `tools/gen_ini_defaults.py` is not reused: it parses with the l2admin editor's regex, which drops line numbers, continuation lines and trailing blanks, the three things this check needs from `java.util.Properties`.
