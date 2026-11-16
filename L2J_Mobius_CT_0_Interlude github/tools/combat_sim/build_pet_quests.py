"""Pet quests for the quest runner (bot pets): Q419 Get a Pet (one plan per race, as the script hands a race's slayer list) and Q420 Little Wing
(the normal fairy stone and Shamhai's eggs). Writes pet_quests.tsv in the quest_steps.tsv format (only the runner's columns) into the module's
data/fight folder. Facts are read from the scripts:
  Q00419_GetAPet.java: list 3418+race (Human, Elf, Dark Elf, Orc, Dwarf), 50 proofs of the race's monsters (every kill drops one: onKill has no
  roll), Martin trades list and proofs for the Animal Lover's List (3417), Bella, Metty and Ellie, Martin's quiz (always answered right), Wolf Collar 2375.
  Q00420_LittleWing.java: Cooper starts, Cronos gives the Fairy Stone List (3818), Toad Lord (20231) back skins 3820 at 30% up to 10, Maria makes the
  Fairy Stone (3816) from 10 Coal, 10 Charcoal, 1 Gemstone D, 3 Silver Nuggets (bought: their shop prices are the visit's cost), back to Cronos, Byron,
  Mimyu takes the stone and gives Juice of Monkshood (3821), Shamhai (30752) takes it for her scale (3830), Dead Seeker (20202) eggs 3831 at 100% up to
  20, Shamhai takes 19 and the scale, Mimyu gives the flute (rolled by the runner: Wind 85%, Star 15% for Shamhai's egg without Fairy Dust).
Run from this folder: python3 build_pet_quests.py
"""
import csv
import importlib.util
import os
import re

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("bqs", os.path.join(HERE, "build_quest_steps.py"))
bqs = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bqs)

OUT = os.path.join(HERE, "..", "..", "dist", "game", "modules", "living-population", "data", "fight", "pet_quests.tsv")
COLS = ["quest_id", "quest_name", "quest_run", "task", "kind", "npc_id", "npc_name", "npc_spawns", "spawn_at", "gives", "takes", "monster_ids", "item_id",
        "need_count", "chance", "count_rule", "equip_item", "requires", "ground", "next_step", "reward_items", "reward_exp", "reward_sp", "sp_per_item", "adena", "quest_timer_reason"]

PRICES = {}


def price(item):
    if not PRICES:
        for f in bqs.glob.glob(os.path.join(bqs.DATA, "stats", "items", "*.xml")):
            text = open(f, encoding="utf-8").read()
            for m in re.finditer(r'<item id="(\d+)"(.*?)</item>', text, re.S):
                p = re.search(r'name="price" val="(\d+)"', m.group(2))
                PRICES[int(m.group(1))] = int(p.group(1)) if p else 0
    return PRICES.get(item, 0)


def npc_row(qid, name, task, npc, gives="", takes="", reward="", adena=0, at=""):
    return {"quest_id": qid, "quest_name": name, "quest_run": "yes", "task": task, "kind": "talk", "npc_id": npc, "npc_name": bqs.npc_name(npc),
            "npc_spawns": bqs.npc_spawn_text(npc, 1), "spawn_at": at, "gives": gives, "takes": takes, "next_step": "done" if reward else "",
            "reward_items": reward, "reward_exp": "0" if reward else "", "reward_sp": "0" if reward else "", "adena": adena or ""}


def hunt_row(qid, name, task, monsters, item, need, chance, requires=""):
    terr, fixed = bqs.grounds()
    cand = [t for t in terr if any(m in t["counts"] for m in monsters)]
    if cand:
        t = max(cand, key=lambda t: sum(t["counts"].get(m, 0) for m in monsters) / max(1.0, t["area"]))
        ground = bqs.ground_text("T", (t["cx"], t["cy"], t["cz"]), t["area"], {m: t["counts"][m] for m in monsters if m in t["counts"]})
    else:
        # Fixed spawns only: the spawn group holding most of them, as build_quest_steps.assign_grounds places them.
        f = [(g, x, y, z, m) for m in monsters for g, x, y, z in fixed.get(m, [])]
        top = max(sorted({e[0] for e in f}), key=lambda g: sum(1 for e in f if e[0] == g))
        pick = [e for e in f if e[0] == top]
        counts = {}
        for e in pick:
            counts[e[4]] = counts.get(e[4], 0) + 1
        xs, ys = [e[1] for e in pick], [e[2] for e in pick]
        ground = bqs.ground_text("P", (pick[0][1], pick[0][2], pick[0][3]), (max(xs) - min(xs)) * (max(ys) - min(ys)), counts)
    return {"quest_id": qid, "quest_name": name, "quest_run": "yes", "task": task, "kind": "hunt", "monster_ids": ";".join(map(str, monsters)), "item_id": item,
            "need_count": need, "chance": chance, "count_rule": 1, "requires": requires, "ground": ground}


def baby_rows():
    """Baby pets: Q42 Help the Uncle (Buffalo), Q43 Help the Sister (Cougar), Q44 Help the Son (Kookaburra), copied from side_quests.tsv under the ids
    4201, 4301 and 4401. The script ends by giving a Pet Exchange Ticket (7583 to 7585); the runner's last stop gives the pet's item instead (6648 to 6650):
    the quest giver is a pet manager (multisell 101), so the ticket is swapped on the spot and never held."""
    items = {42: 6648, 43: 6649, 44: 6650}
    out = []
    with open(os.path.join(os.path.dirname(OUT), "side_quests.tsv"), encoding="utf-8", newline="") as f:
        for r in csv.DictReader(f, delimiter="\t"):
            if r["quest_id"] in ("42", "43", "44"):
                qid = int(r["quest_id"])
                r = {c: r[c] for c in COLS}
                r["quest_id"] = qid * 100 + 1
                if r["next_step"] == "done":
                    r["reward_items"] = f"{items[qid]}:1"
                out.append(r)
    return out


def main():
    rows = []
    # Q419, one plan per race: quest id 41900 + the race's ordinal (Race enum order: Human, Elf, Dark Elf, Orc, Dwarf).
    races = [([20103, 20106, 20108], 3423), ([20460, 20308, 20466], 3424), ([20025, 20105, 20034], 3425), ([20474, 20476, 20478], 3426), ([20403, 20508], 3427)]
    for race, (monsters, proof) in enumerate(races):
        qid, name, slayer = 41900 + race, "Get a Pet", 3418 + race
        rows.append(npc_row(qid, name, 1, 30731, gives=f"{slayer}:1"))
        rows.append(hunt_row(qid, name, 2, monsters, proof, 50, 1.0))
        rows.append(npc_row(qid, name, 3, 30731, gives="3417:1", takes=f"{slayer}:1;{proof}:-1"))
        rows.append(npc_row(qid, name, 4, 30256))
        rows.append(npc_row(qid, name, 5, 30072))
        rows.append(npc_row(qid, name, 6, 30091))
        rows.append(npc_row(qid, name, 7, 30731, takes="3417:1", reward="2375:1"))
    qid, name = 420, "Little Wing"
    materials = {1870: 10, 1871: 10, 2130: 1, 1873: 3}
    rows.append(npc_row(qid, name, 1, 30829))
    rows.append(npc_row(qid, name, 2, 30610, gives="3818:1"))
    rows.append(hunt_row(qid, name, 3, [20231], 3820, 10, 0.3, requires="has 3818"))
    rows.append(npc_row(qid, name, 4, 30608, gives="3816:1", takes="3818:1;3820:-1", adena=sum(price(i) * n for i, n in materials.items())))
    rows.append(npc_row(qid, name, 5, 30610))
    rows.append(npc_row(qid, name, 6, 30711))
    rows.append(npc_row(qid, name, 7, 30747, gives="3821:1", takes="3816:1", at="30747@110395,41625,-4619"))
    rows.append(npc_row(qid, name, 8, 30752, gives="3830:1", takes="3821:1"))
    rows.append(hunt_row(qid, name, 9, [20202], 3831, 20, 1.0, requires="has 3830"))
    rows.append(npc_row(qid, name, 10, 30752, takes="3831:19;3830:1"))
    rows.append(npc_row(qid, name, 11, 30747, takes="3831:1", reward="3500:1", at="30747@110395,41625,-4619"))
    qid, name = 421, "Little Wing's Big Adventure"
    # shortcut: the hatchling must be summoned at steps 3 and 5 (Mimyu checks the summon), ignored cold; upgrade with a summon check on the hot character.
    # shortcut: step 4 hunts only the first tree's spot (27185) and counts one kill per tree; the script wants the pet to hit all four trees ~100 times
    # each (1% per hit gives a leaf) with 20 ghosts spawning per kill; upgrade by walking each tree and rolling the pet's hits.
    # shortcut: step 6's 3500 and 4422 are placeholders; ColdLife.striderSwap takes the flute the bot really holds and gives flute id + 922.
    rows.append(npc_row(qid, name, 1, 30610))
    rows.append(npc_row(qid, name, 2, 30747, at="30747@110395,41625,-4619"))
    rows.append(npc_row(qid, name, 3, 30747, gives="4325:4", at="30747@110395,41625,-4619"))
    rows.append(hunt_row(qid, name, 4, [27185, 27186, 27187, 27188], "", 4, 1))
    rows.append(npc_row(qid, name, 5, 30747, at="30747@110395,41625,-4619"))
    rows.append(npc_row(qid, name, 6, 30747, takes="3500:1", reward="4422:1", at="30747@110395,41625,-4619"))
    rows += baby_rows()
    with open(OUT, "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, COLS, delimiter="\t", lineterminator="\n", restval="")
        w.writeheader()
        for r in rows:
            w.writerow(r)
    print("wrote", os.path.normpath(OUT), len(rows), "rows")


if __name__ == "__main__":
    main()
