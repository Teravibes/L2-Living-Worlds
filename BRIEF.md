# PR A: hot bot parity round 1 (seven fixes) — removed before the PR

Worktree `/home/claude/wt-hotfix`, branch `fix/hot-bot-parity-round1`, cut from projectLW main 406bffb5. Read `BRIEF-shared.md` first. Paths below are under `L2J_Mobius_CT_0_Interlude github/java/org/l2jmobius/gameserver/`. Line numbers are as of 406bffb5. One commit per item.

## 1. Stuck watchdog acts (owner decision: hop, then escape)
Today `HotColdHandoff.watchForStuck` (~l.867) only logs "Stuck?" and lists the bot for the GM panel. Threshold `HotStuckSeconds` (module.ini l.69, default 180).
Build: when a bot first passes the threshold, hop it forward along its current route/target (reuse the hop in `LivingMovement.followRoute`/`walkStraight`, ~l.112-160: not into water, not up a wall, never in a town walk; if it has no route, a short hop toward its leg target or current hunt spot). If it is still stuck one more threshold later, it goes to town the way a player would: a Scroll of Escape if it has one, else the server's /unstuck-style return (`livingCastEscape`, `PhantomLivingAdapter`), driven through the existing emergency path (`bot.setEmergencyTrip(true)` + `entry._planNow = true`, see ~l.1692; check `ColdLifeTravel` ~l.195 and that the no-scroll case still reaches town). Never act on bots the watchdog already skips (party members, pilots, drafted, still activities, dormant). Reset after acting. Log each action in the bot's decisions.

## 2. Starter-book quests advance from live kills
`ColdLifeQuests.huntQuests` (~l.459) moves starter-book quests only for cold stretches ("a hot bot's quests wait while it plays live"). Quest-runner quests already get live kill credit via `LivingPopulationManager.listenForQuestKills` (~l.3686) -> `HotColdHandoff.questKill` (~l.1955).
Build: a live bot's kill of a monster one of its active starter-book quests needs progresses that quest the same way (`QuestBook.progress` with that one kill), under the bot lock, with the same "quest-ready" decision event. Listen only on the templates those quests need (not every kill). Do not double count a monster that both listeners cover. Starter-book quest monsters that have no real spawns cannot be killed live: check what happens to those (if they would stall forever, keep them cold-only through the same kind of check `ColdLifeCrafting.staysCold` uses for runner quests, ~l.187).

## 3. Walk to the Olympiad Manager before signing up
`HotColdHandoff.olympiadSignUp` (~l.3540) signs up where it stands (marked shortcut ~l.3536). Build: the live bot walks to the Olympiad Manager of its town (find the NPC id/spawns in the datapack; Interlude towns have one) and stands in front of it like the class master walk (`frontSpot`, `walkInTown`, `dwelled`, ~l.1890), then signs up. Overtime cap like `ERRAND_OVERTIME_MS` so it can never hang; a town with no manager signs up where it stands. Remove the shortcut comment.

## 4. Party join beside the nearest calm member
`HotColdHandoff.joinSpot` (~l.2767) takes the first calm live member (marked shortcut). Build: the nearest calm live member to the bot's own cold position. Remove the shortcut comment.

## 5. Town walk visits the shops it actually buys from
`TownErrands.plan` picks random stops (grocer on most visits, up to two random nearby shops/masters/trainers, gatekeeper last), called from `LivingTownMovement.newVisit` (~l.191). Find where the cold step decides this visit's purchases (`ColdLifeShopping`, the IN_TOWN step) and whether it is known when the visit starts. Build: the stops include the shops that sell what it buys this visit (supplies/potions/shots -> grocer or the shot seller; weapon -> weapon shop; armor/jewelry -> armor shop; use the town's shop points), then the gatekeeper last; keep at most one random extra stop as browsing. If the purchases are only decided at the end of the visit, ask the shopping planner what it will buy, without buying twice or changing what it buys. Watch for duplicated purchases at the handoff.

## 6. Gatekeeper trips between towns walk to the gatekeeper
`TO_TOWN` on a live bot hits the default case in the live switch (~l.1920): it stands still for the cast time and teleports from where it is. `TO_ZONE`/`TO_ENTRANCE` already walk to the gatekeeper first (`_gatekeeperTown`, `teleportPending`, `teleportOut`, `frontSpot`, ~l.1795; set up in the step switch ~l.2230). Build the same for `TO_TOWN` when the trip is a paid gatekeeper teleport from a town (not the scroll/escape-cast cases, not the free race-track ride back, not a bot in the field with no town). Reuse, don't copy.

## 7. Unreachable fishing spot: next spot
`HotColdHandoff` ~l.1838: a spot it cannot reach within `FISH_WALK_LIMIT_MS` ends the trip as if fished there (marked shortcut). Build: it picks the next nearest fishing spot (`FishingSpots`) it has not tried this trip and walks there; after a small number of failed spots (2-3) it ends the trip as today. Remove or narrow the shortcut comment.

## Tests
LivingTravelTest and the pure helpers. Pure logic to test at least: the stuck action sequence (hop, then escape, then reset), the errand stop planning from a purchase list, nearest calm member choice, next fishing spot choice.
