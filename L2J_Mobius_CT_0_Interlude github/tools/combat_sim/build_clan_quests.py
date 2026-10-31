"""Hunt grounds for the clan quests a living clan runs (ClanQuests, LivingClans): Q501 Proof of Clan Alliance and Q503 Pursuit of Clan Ambition.
The hunts and their monsters, drop chances and spawned foes are read off the two scripts by hand (the class-quest reader cannot follow a quest that several clan
members share); each line below cites the script. Where a hunt is fought is picked like build_quest_steps.assign_grounds: the datapack territory with the best
expected yield (monsters x chance per area), else the fixed spawns; foes the script spawns on the spot get an H ground (found where the bot stands).
Output: clan_quest_hunts.tsv  quest_id, hunt, ground (T:x,y,z:area:id=count;.. | P:.. | H:id=count;..)
Copy the output to dist/game/modules/living-population/data/fight/ (LivingClans reads it there).
Usage: python3 build_clan_quests.py"""
import os
import build_quest_steps as Q

HERE = os.path.dirname(os.path.abspath(__file__))

# quest, hunt, {monster: drop chance} (territory hunts) or {monster: count} with spawned=True (H grounds)
HUNTS = [
    # Q00501: DROP map, onKill getRandom(10) == 1 -> 1 in 10
    (501, "harit", {20644: 0.1}, False),
    (501, "vanor", {20685: 0.1}, False),
    (501, "oel", {20576: 0.1}, False),
    # Q00501: the 16 CHESTS_SPAWN points get CHEST_IDS.get(getRandom(5)): the five boxes alike
    (501, "chests", {27173: 1, 27174: 1, 27175: 1, 27176: 1, 27177: 1}, True),
    # Q00503 DROPLIST: Drake 20137 200000, Drake 20285 250000; Thunder Wyrm 20282 200000, 20243 150000 (per million)
    (503, "drake", {20137: 0.2, 20285: 0.25}, False),
    (503, "thunder", {20282: 0.2, 20243: 0.15}, False),
    # Q00503: Lutz and Fritz each addSpawn(BLITZ_WYRM) twice
    (503, "blitz", {27178: 4}, True),
    # Q00503 DROPLIST: Lesser Giant Soldier 250000, Scout 350000
    (503, "giants", {20654: 0.25, 20656: 0.35}, False),
    # Q00503: every Grave Guard kill spawns a Grave Keymaster at the player; the Imperial Gravekeeper's kill spawns the Coffer
    (503, "graveguard", {20668: 1.0}, False),
    (503, "keymaster", {27179: 1}, True),
    (503, "gravekeeper", {27181: 1.0}, False),
]

terr, fixed = Q.grounds()
out = ["quest_id\thunt\tground"]
for quest, hunt, mons, spawned in HUNTS:
    if spawned:
        ground = Q.ground_text("H", None, 0, mons)
    else:
        cand = [t for t in terr if any(m in t["counts"] for m in mons)]
        if cand:
            t = max(cand, key=lambda t: sum(t["counts"].get(m, 0) * ch for m, ch in mons.items()) / max(1.0, t["area"]))
            ground = Q.ground_text("T", (t["cx"], t["cy"], t["cz"]), t["area"], {m: t["counts"][m] for m in mons if m in t["counts"]})
        else:
            f = [(g, x, y, z, m) for m in mons for g, x, y, z in fixed.get(m, [])]
            if not f:
                raise SystemExit(f"no spawn for the {hunt} hunt of Q{quest}")
            top = max(sorted({e[0] for e in f}), key=lambda g: sum(1 for e in f if e[0] == g))
            pick = [e for e in f if e[0] == top]
            c = {}
            for e in pick:
                c[e[4]] = c.get(e[4], 0) + 1
            xs, ys = [e[1] for e in pick], [e[2] for e in pick]
            ground = Q.ground_text("P", (pick[0][1], pick[0][2], pick[0][3]), (max(xs) - min(xs)) * (max(ys) - min(ys)), c)
    out.append(f"{quest}\t{hunt}\t{ground}")
    print(quest, hunt, ground)

with open(os.path.join(HERE, "clan_quest_hunts.tsv"), "w", encoding="utf-8", newline="\n") as f:
    f.write("\n".join(out) + "\n")
