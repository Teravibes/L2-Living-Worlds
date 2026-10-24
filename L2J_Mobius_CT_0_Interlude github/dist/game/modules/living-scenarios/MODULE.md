# Living Population scenario tests (test only)

Short scenarios against the real game, run on a real server with no client: the Living Population's live (hot) bots
and the cold sim behave in the world as they should. Off by default; never enable it on a played server.

Run it with `tests/run_scenarios.sh` (Linux, with the Java 25 and the running MariaDB the game server uses; it loads the
game database on the first run, builds the core, switches this module on for the run and back off, and prints the results). The
results are in `dist/game/log/living-scenarios.json` and as `SCENARIO PASS/FAIL` lines in the server log. `FRESH=1 CONFIRM_DROP=l2jmobiusinterlude bash tests/run_scenarios.sh` drops and reloads that database first (a new population; throwaway test databases only); otherwise the bots of the last run carry on.

First runs (Oct 21 2026, on a test machine): the first run failed "live bot fights": a bot kept live with no player near went dormant (field phantoms park their auto-hunt when no real player is within 4500), which `.livingpop hot` now prevents. After the fix all 7 passed in about 8 minutes.

## Scenarios
1. **population starts**: within 2 minutes of the first bots existing there is a cold bot hunting alone in a zone.
2. **bot goes live on request**: a cold hunting bot made live with the same call as `.livingpop hot` has a live character
   in the world within 60 s.
3. **live bot fights**: that character damages a monster within 3 minutes.
4. **live bot gains experience**: its experience goes up within 5 minutes.
5. **bot cools on request**: let go (`.livingpop cold`), its character leaves the world and its row is unlocked within 60 s.
6. **sim clock runs faster**: at `SimSpeed` 10 for 90 real seconds the sim clock moves at least 5 sim minutes and the
   bots are still resolved; the speed then goes back to 1.
7. **analysis export writes**: with `AnalysisExport` on, the samples file has rows.

A scenario that depends on an earlier one is skipped (FAIL with "needs ...") when that one failed.

## Notes
- Hot bots run in real time, so every scenario has to finish in minutes; longer behaviors (a trip to town for potions,
  a class change) are not covered.
- Randomness and geodata can make a scenario fail now and then; a fail is a lead to check in the log, not proof.
