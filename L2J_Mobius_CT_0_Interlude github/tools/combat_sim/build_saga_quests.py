"""The 31 third-class Sagas (Q70-Q100) for the quest runner, with the quests their items come from walked as steps of the saga. Writes saga_quests.tsv
(the class_quests.tsv columns) into the module's data/fight folder; the server loads it after class_quests.tsv (ColdQuest.loadPlans).
Facts are read from the scripts:
  AbstractSagaQuest.java: every saga runs the same events on its own arrays (_npc[12], _items[12], _mob[3], _x/_y/_z); each saga file only fills them.
    accept at npc0 (gives items10) - npc2 "2-1" - npc1 "1-3" - npc1 "1-4" (takes the Ice Crystal items0 and items11 when not 0, gives items1) - npc2 "2-2"
    (items1 -> items4) - npc5 "5-1" (takes items4) - 10 kills of Guardians of Forbidden Knowledge 27214-27216 (a counter: the 10th gives items5, L632-650)
    - npc6 "6-1" (takes items5) - npc7 "7-1" spawns mob0 at x0 (next to npc7); the bot's solo kill gives items6 - npc7 "7-2" (takes items6) - npc3 "3-6",
    "3-7", "3-8" (takes the Divine Stone of Wisdom items2, gives items7) - npc8 "8-1" (takes items7) - npc11 "11-9" - Halisha's marks items3 from the
    archon minions 21646-21651: getRandom(1, 4) a kill (Rnd.get is inclusive: 1-4, 2.5 on average) until 700, then the archon mob1 spawns at the bot and
    its solo kill gives items8 and takes the marks (L576-628, giveHalishaMark) - npc9 "9-1" (takes items8) - npc10 "10-1" spawns mob2 at x1 (next to
    npc10); its kill moves the quest on (L712-722) - npc10 "10-2" - npc0 "0-2": 2,299,404 exp, 5,000,000 adena, item 6622, the class.
  The Ice Crystal (7080): Q00624_TheFinestIngredientsPart1 (Jeremy 31521, level 73): 50 each of trunk 7202 (Nepenthes 21319), spice 7204 (Atrox 21321,
    Atrox spawn 21317) and foot 7203 (Bandersnatch 21314), one a kill with no roll for a solo player (Quest.getRandomPartyMemberState); Jeremy takes them
    for the crystal and a Soy Sauce Jar 7205.
  The Divine Stone of Wisdom (7081): Q00615_MagicalPowerOfFirePart1 (Naran Ashanuk 31378, level 74), which needs a Mark of Varka's Alliance: from
    Q00611_AllianceWithVarkaSilenos (Naran Ashanuk), 100 Ketra soldier badges 7226 from Ketra's cond-1 monsters (their chance in 1000, per monster) for
    the level-1 mark 7221. Then Udan Mardui 31379 (cond 2), the Box of Asefa 31559 opened with a Thief Key 1661 (bought: its price is the visit's cost)
    for the stolen red totem 7242, Udan again: the red totem 7243 and the stone. The Ketra-side twins (Q605/Q609) give the same stone; one side is walked.
    Attacking a Ketra monster at cond 2 calls Asefa's eye (a fail); the bot does not hunt between those stops, so it never does.
  The fourth item of Q70-Q74 (items11): Q70 6482 Big White Fat Fish, Q71 6482, Q72 6482, Q74 6480 Big White Nimble Fish: fished (level-24 fish,
    fishes.xml), a 'fish' stop at the fishing zone nearest the NPC that wants it; Q73 7546 Top Quality Meat: Q00631_DeliciousTopChoiceMeat (Tunatun 31537,
    level 65) drops it only from Beast Farm beasts grown by feeding Golden Spice (FeedableBeasts.java): the bot buys the spices at the Feed Seller and
    fights grown Alpen Cougars at the wild cougars' spawns (MEAT_COUGARS).
shortcut: what the plan leaves out, upgrade each by modelling it: Q73's spices are paid at their mean count (5), not fed one by one with the 40% growth
  rolled, and the feeding itself takes no time (only the grown cougars are fought, not a growth-1
  cougar a failed 40% roll leaves standing); the despawn timers of the script's own monsters (mob0 5 min, mob2 59 s, the archon
  10 min: the runner's kill always lands) and the other way past mob2 (the npc4 "4-2" route); the reward item 6622 (Giant's Codex) stays in the quest bag
  and is dropped with it at the class change (only the reward's adena is paid); the fishing spot is the zone's first corner at its top height, not the
  shore worked out from geodata (FishingSpots does that for hot bots).
Run from this folder: python3 build_saga_quests.py
"""
import csv
import glob
import importlib.util
import math
import os
import re

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("bpq", os.path.join(HERE, "build_pet_quests.py"))
bpq = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bpq)
bqs = bpq.bqs

QUESTS = os.path.join(HERE, "..", "..", "dist", "game", "data", "scripts", "quests")
FISHING = os.path.join(HERE, "..", "..", "dist", "game", "data", "zones", "fishing.xml")
OUT = os.path.join(HERE, "..", "..", "dist", "game", "modules", "living-population", "data", "fight", "saga_quests.tsv")

KETRA_SOLDIERS = {21324: 500, 21325: 500, 21327: 509, 21328: 521, 21329: 519}  # Q00611 MOBS, cond 1 (chance in 1000)
FISH = {6480, 6482}
# Q73's Top Quality Meat (Q00631 CHANCES, in 1,000,000) drops from fed Beast Farm beasts (FeedableBeasts.java). The bot feeds Golden Spice to a wild
# Alpen Cougar (21489): growth 0 grows at 100% into one of 21490-21493, growth 1 at 40% a spice into Cougar_1_Gold_1 {21498, 21500} (from 21490, 21492)
# or Cougar_1_Gold_2 {21499, 21501} (from 21491, 21493): each of the four grown cougars is equally likely. Cougars: the best meat chance of the three
# beasts (mean 0.7145; Kookaburra 0.584, Buffalo 0.5735).
MEAT_COUGARS = {21498: 509000, 21499: 920000, 21500: 509000, 21501: 920000}
# Spices for one meat, on average: (1 + 1 / 0.4) a grown cougar, 1 / 0.7145 grown cougars a meat = 4.9, paid as 5 (Golden Spice, 50 adena, Feed Seller).
MEAT_SPICES = round((1 + 1 / 0.4) / (sum(MEAT_COUGARS.values()) / len(MEAT_COUGARS) / 1_000_000))


def arrays(path):
    text = open(path, encoding="utf-8").read()
    out = {"id": int(re.search(r"super\((\d+),", text).group(1)), "name": re.search(r'super\(\d+, "([^"]+)"', text).group(1)}
    for key in ("_npc", "_items", "_mob", "_x", "_y", "_z"):
        body = re.search(key + r" = new int\[\]\s*\{(.*?)\}", text, re.S).group(1)
        out[key] = [int(v) for v in re.findall(r"-?\d+", body)]
    return out


def fishing_zones():
    text = open(FISHING, encoding="utf-8").read()
    out = []
    for m in re.finditer(r'<zone name="([^"]+)" type="FishingZone"[^>]*maxZ="(-?\d+)">(.*?)</zone>', text, re.S):
        nodes = [(int(x), int(y)) for x, y in re.findall(r'X="(-?\d+)" Y="(-?\d+)"', m.group(3))]
        out.append((m.group(1), nodes[0][0], nodes[0][1], int(m.group(2))))
    return out


def npc_point(npc):
    text = bqs.npc_spawn_text(npc, 1)
    m = re.search(r"@(-?\d+),(-?\d+),(-?\d+)", text)
    assert m, f"no spawn for npc {npc}"
    return tuple(int(v) for v in m.groups())


def plan(s):
    qid, name, n, it, mob = s["id"], s["name"], s["_npc"], s["_items"], s["_mob"]
    rows = []

    def talk(npc, gives="", takes="", adena=0, at="", src=""):
        npc_point(npc)
        rows.append(dict(kind="talk", npc_id=npc, gives=gives, takes=takes, adena=adena, spawn_at=at, src=src))

    def hunt(monsters, item, need, chance=1.0, count=1, ground="", src=""):
        rows.append(dict(kind="hunt", monster_ids=";".join(map(str, monsters)), item_id=item, need_count=need, chance=chance, count_rule=count, ground=ground, src=src))

    def per_monster(chances, scale, item, need, src):
        # one hunt row a monster, all of one task (ColdQuest rolls each kill against its own monster's chance); the task is fought on one ground (the
        # runner reads it from the first row), the one that holds most of them
        ground = bpq.hunt_row(qid, name, 0, list(chances), item, need, 1.0)["ground"]
        task = []
        for m, c in chances.items():
            task.append(dict(kind="hunt", monster_ids=str(m), item_id=item, need_count=need, chance=round(c / scale, 6), count_rule=1, ground=ground, src=src))
        rows.append(task)

    talk(n[0], gives=f"{it[10]}:1", src="accept")
    talk(n[2], src="2-1")
    talk(n[1], src="1-3")
    # The Ice Crystal: Q624.
    talk(31521, src="Q624 accept")
    hunt([21319], 7202, 50, src="Q624 trunk")
    hunt([21321, 21317], 7204, 50, src="Q624 spice")
    hunt([21314], 7203, 50, src="Q624 foot")
    talk(31521, gives="7080:1;7205:1", takes="7202:-1;7203:-1;7204:-1", src="Q624 31521-05")
    takes = "7080:1"
    if it[11] in FISH:
        x, y, z = npc_point(n[1])
        zone = min(fishing_zones(), key=lambda f: math.hypot(f[1] - x, f[2] - y))
        rows.append(dict(kind="fish", npc_id=0, npc_name="the fishing spot " + zone[0], item_id=it[11], need_count=1, spawn_at=f"0@{zone[1]},{zone[2]},{zone[3]}", gives=f"{it[11]}:1", src="fish"))
        takes += f";{it[11]}:1"
    elif it[11] == 7546:
        # Top Quality Meat: Q631 started, spices bought at the Feed Seller, a wild Alpen Cougar fed into a grown one and killed (FeedableBeasts).
        talk(31537, src="Q631 accept")
        talk(31366, adena=MEAT_SPICES * bpq.price(6643), src=f"Feed Seller: {MEAT_SPICES} Golden Spices (the mean a meat takes)")
        base = bpq.hunt_row(qid, name, 0, [21489], 7546, 1, 1.0)["ground"].split(":")
        wild = int(base[3].split("=")[1])  # the wild cougars' spawns, each grown into one of the four (equally likely): their count shared out
        ground = ":".join(base[:3] + [";".join(f"{m}={max(1, wild // len(MEAT_COUGARS))}" for m in MEAT_COUGARS)])
        rows.append([dict(kind="hunt", monster_ids=str(m), item_id=7546, need_count=1, chance=c / 1_000_000, count_rule=1, ground=ground, src="Q631 meat from a fed cougar")
                     for m, c in MEAT_COUGARS.items()])
        takes += ";7546:1"
    else:
        assert it[11] == 0, (qid, it[11])
    talk(n[1], gives=f"{it[1]}:1", takes=takes, src="1-4")
    talk(n[2], gives=f"{it[4]}:1", takes=f"{it[1]}:1", src="2-2")
    talk(n[5], takes=f"{it[4]}:1", src="5-1")
    hunt([27214, 27215, 27216], it[5], 10, src="Guardian Angels: 10 kills (counted as the item, the 10th gives one)")
    talk(n[6], takes=f"{it[5]}:-1", src="6-1")
    talk(n[7], src="7-1 spawns mob0")
    hunt([mob[0]], it[6], 1, ground=f"H:{mob[0]}=1", src="mob0 at x0")
    talk(n[7], takes=f"{it[6]}:1", src="7-2")
    # The Divine Stone of Wisdom: Q611 (a level-1 Varka mark), then Q615.
    talk(31378, src="Q611 accept")
    per_monster(KETRA_SOLDIERS, 1000, 7226, 100, "Q611 Ketra soldier badges")
    talk(31378, gives="7221:1", takes="7226:-1", src="Q611 31378-12")
    talk(31378, src="Q615 accept (needs the mark)")
    talk(31379, src="Q615 Udan cond 2")
    talk(31559, gives="7242:1", adena=bpq.price(1661), src="Q615 open_box with a bought Thief Key")
    talk(31379, gives="7243:1;7081:1", takes="7242:1", src="Q615 31379-04")
    talk(n[3], gives=f"{it[7]}:1", takes="7081:1", src="3-6 3-7 3-8")
    talk(n[8], takes=f"{it[7]}:1", src="8-1")
    talk(n[11], src="11-9")
    hunt(list(range(21646, 21652)), it[3], 700, chance=0.5, count=5, src="Halisha marks: 1-4 a kill, rolled as 5 at half the kills (same 2.5 mean)")
    hunt([mob[1]], it[8], 1, ground=f"H:{mob[1]}=1", src="Archon of Halisha at the bot")
    talk(n[9], takes=f"{it[8]}:1;{it[3]}:-1", src="9-1")
    talk(n[10], src="10-1 spawns mob2")
    hunt([mob[2]], "", 1, ground=f"H:{mob[2]}=1", src="mob2 at x1: its kill moves the quest on")
    talk(n[10], src="10-2")
    talk(n[0], takes=f"{it[10]}:-1", src="0-2 reward")
    out = []
    for task, r in enumerate(rows, 1):
        for one in (r if isinstance(r, list) else [r]):
            out.append(dict(one, quest_id=qid, quest_name=name, task=task))
    last = out[-1]
    last.update(next_step="done", reward_items="57:5000000;6622:1", reward_exp="2299404", reward_sp="0")
    return out


def main():
    rows = []
    for path in sorted(glob.glob(os.path.join(QUESTS, "Q000*_SagaOf*", "*.java")) + glob.glob(os.path.join(QUESTS, "Q00100_SagaOf*", "*.java"))):
        s = arrays(path)
        for r in plan(s):
            qid, name, task = r["quest_id"], r["quest_name"], r["task"]
            last = r.get("next_step") == "done"
            if r["kind"] == "hunt":
                monsters = [int(m) for m in r["monster_ids"].split(";")]
                if r.get("ground"):
                    row = {"quest_id": qid, "quest_name": name, "quest_run": "yes", "task": task, "kind": "hunt", "monster_ids": r["monster_ids"], "item_id": r["item_id"],
                           "need_count": r["need_count"], "chance": r["chance"], "count_rule": r["count_rule"], "requires": "", "ground": r["ground"]}
                else:
                    row = bpq.hunt_row(qid, name, task, monsters, r["item_id"], r["need_count"], r["chance"])
                    row["count_rule"] = r["count_rule"]
            elif r["kind"] == "fish":
                row = {"quest_id": qid, "quest_name": name, "quest_run": "yes", "task": task, "kind": "fish", "npc_id": 0, "npc_name": r["npc_name"], "npc_spawns": "",
                       "spawn_at": r["spawn_at"], "gives": r["gives"], "takes": "", "item_id": r["item_id"], "need_count": 1}
            else:
                row = bpq.npc_row(qid, name, task, r["npc_id"], gives=r["gives"], takes=r["takes"], adena=r["adena"], at=r["spawn_at"])
            if last:
                row.update({k: r[k] for k in ("next_step", "reward_items", "reward_exp", "reward_sp")})
            rows.append(row)
    with open(OUT, "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, bpq.COLS + ["drop_pool"], delimiter="\t", lineterminator="\n", restval="", extrasaction="ignore")
        w.writeheader()
        w.writerows(rows)
    print("wrote", os.path.normpath(OUT), len(rows), "rows,", len({r["quest_id"] for r in rows}), "quests")


if __name__ == "__main__":
    main()
