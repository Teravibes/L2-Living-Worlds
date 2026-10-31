"""How class_quest_plans.tsv was put together: the per-quest plan files read from the scripts (qplans/*.tsv, not kept), merged with the fixes found on review. Kept for the record; edit class_quest_plans.tsv directly from now on."""
import csv, sys, glob, os, importlib.util
_spec = importlib.util.spec_from_file_location("bpq", sys.argv[2])
bpq = importlib.util.module_from_spec(_spec)
_spec.loader.exec_module(bpq)
D = os.path.dirname(os.path.abspath(__file__)) + "/qplans"
OUT = sys.argv[1]
COLS = ["quest_id","quest_name","task","kind","npc_id","gives","takes","monster_ids","item_id","need_count","chance","count_rule","equip_item","requires","drop_pool","ground","spawn_at","next_step","reward_items","reward_exp","reward_sp","adena","src","note"]
rows = []
for f in sorted(glob.glob(D + "/*.tsv")):
    rows += list(csv.DictReader(open(f), delimiter="\t"))
def strip(items, drop):
    return ";".join(e for e in items.split(";") if e and e.split(":")[0].split("@")[0] not in drop)
out = []
for r in rows:
    r = dict(r)
    r["gives"] = strip(r.get("gives", ""), {"7562"})  # Dimensional Diamonds: a once-per-character gift, not a quest item
    # What a visit takes that is bought, not quested for, is its cost: adena itself, and Q232's 1000 Bone Arrows (1341) at their shop price.
    cost = 0
    for e in r.get("takes", "").split(";"):
        if e.startswith("57:"):
            cost += int(e.split(":")[1])
        elif e.startswith("1341:") and r["quest_id"] == "232":
            cost += int(e.split(":")[1]) * bpq.price(1341)
    r["adena"] = str(cost) if cost else (r.get("adena") or "")
    r["takes"] = strip(r.get("takes", ""), {"57"} | ({"1341"} if r["quest_id"] == "232" else set()))
    if cost:
        r["note"] = (r["note"] + " " if r["note"] else "") + f"Folded: what it hands over that is bought (adena, Bone Arrows at shop price) is the visit's cost, {cost} adena."
    out.append(r)
# Per-monster chances where a plan averaged them (the runner takes one row per monster group, as Q403's Spartoi bones):
# Q221 petals (Q00221:57-60, onKill getRandom(10) < 3/6/8, sure), shells (20157/20230/20232/20234: < 2/3/5/6); Q417 beads (Q00417:508: 33 / 60 of 100).
SPLIT = {("221", "3265"): [("20223", "0.3"), ("20154", "0.6"), ("20155", "0.8"), ("20156", "1")],
         ("221", "3273"): [("20157", "0.2"), ("20230", "0.3"), ("20232", "0.5"), ("20234", "0.6")],
         ("417", "1656"): [("20403", "0.33"), ("20508", "0.6")]}
split = []
for r in out:
    key = (r["quest_id"], r["item_id"])
    if r["kind"] == "hunt" and key in SPLIT:
        for mon, ch in SPLIT[key]:
            n = dict(r); n["monster_ids"] = mon; n["chance"] = ch; n["note"] = "Per-monster chance from the script." + (" Spoil assumed (sweep not modelled)." if key[0] == "417" else "")
            split.append(n)
    else:
        split.append(r)
out = split
# Q221: Maryse's 100 Animal Skins (1867) are no quest drop: they are bought at their shop price, not hunted on a monster the script does not name.
out = [r for r in out if not (r["quest_id"] == "221" and r["item_id"] == "1867" and r["kind"] == "hunt")]
for r in out:
    if r["quest_id"] == "221" and "1867:100" in r["takes"]:
        r["takes"] = strip(r["takes"], {"1867"}); r["adena"] = str(int(r["adena"] or 0) + 100 * bpq.price(1867))
        r["note"] = (r["note"] + " " if r["note"] else "") + "Folded: the 100 Animal Skins are bought at shop price (visit cost)."
# Crafts the runner does not do, paid as their Crystal D (1458) at shop price on the visit that hands the product over:
# Q216 seven Journeyman Rings (70 Crystal D), Q221 the Key of Titan (10 Crystal D).
for r in out:
    if (r["quest_id"] == "216" and "3139:7" in r["gives"]) or (r["quest_id"] == "221" and "3245:1" in r["gives"]):
        n = 70 if r["quest_id"] == "216" else 10
        r["adena"] = str(int(r["adena"] or 0) + n * bpq.price(1458))
        r["note"] = (r["note"] + " " if r["note"] else "") + f"Folded: the craft is instant; its {n} Crystal D are paid at shop price (visit cost)."
# renumber tasks per quest (gaps from removed rows)
by = {}
for r in out:
    by.setdefault(r["quest_id"], []).append(r)
for q, rs in by.items():
    order = sorted({int(r["task"]) for r in rs})
    m = {t: i + 1 for i, t in enumerate(order)}
    for r in rs:
        r["task"] = str(m[int(r["task"])])
# Q230: three of Lara's lists (each hand-in gives 2 Beginner Arcanas, six duels take one each): lists 1, 2 and 3 in turn (Q00230:143-151, 197-212, 390-396, 807-875).
q230 = [r for r in out if r["quest_id"] == "230"]
rest = [r for r in out if r["quest_id"] != "230"]
if q230:
    name = q230[0]["quest_name"]
    def talk(t, npc, gives="", takes="", src="", note=""):
        return {"quest_id": "230", "quest_name": name, "task": str(t), "kind": "talk", "npc_id": str(npc), "gives": gives, "takes": takes, "src": src, "note": note}
    def hunt(t, mons, item, chance, src):
        return {"quest_id": "230", "quest_name": name, "task": str(t), "kind": "hunt", "monster_ids": mons, "item_id": str(item), "need_count": "30", "chance": chance, "count_rule": "1", "ground": "spawn", "src": src, "note": ""}
    new = [r for r in q230 if r["task"] == "1"]
    new += [talk(2, 30063, "3347:1", "3352:-1", "L197-204", "Folded: Lara's list is random of five (getRandom(5)); the bot takes lists 1, 2 and 3 in turn, three lists for the six arcanas the duels take."),
            hunt(3, "20555", 3338, "0.8", "L807-813"), hunt(3, "20577;20578", 3337, "0.25", "L815-822"), hunt(3, "20579;20580", 3337, "0.5", "L824-831"), hunt(3, "20581;20582", 3337, "0.75", "L833-840"),
            talk(4, 30063, "3353:2", "3347:1;3338:-1;3337:-1", "L383-396"),
            talk(5, 30063, "3348:1", "", "L206-212"),
            hunt(6, "20600", 3339, "0.8", "L850-855"), hunt(6, "20563", 3340, "0.8", "L842-848"),
            talk(7, 30063, "3353:2", "3348:1;3339:-1;3340:-1", "L383-396"),
            talk(8, 30063, "3349:1", "", "L206-212"),
            hunt(9, "20267;20268;20271", 3341, "0.25", "L856-861"), hunt(9, "20269;20270", 3341, "0.5", "L863-866"), hunt(9, "20552", 3342, "0.6", "L868-871"),
            talk(10, 30063, "3353:2", "3349:1;3341:-1;3342:-1", "L383-396")]
    for r in q230:
        t = int(r["task"])
        if t >= 5:
            r = dict(r); r["task"] = str(t + 6); new.append(r)
    rest += new
for r in rest:
    for c in COLS:
        r.setdefault(c, "")
with open(OUT, "w", newline="") as f:
    w = csv.DictWriter(f, COLS, delimiter="\t", lineterminator="\n", extrasaction="ignore")
    w.writeheader()
    for r in sorted(rest, key=lambda r: (int(r["quest_id"]), int(r["task"]))):
        w.writerow(r)
print(len(rest), "rows", sorted({int(r["quest_id"]) for r in rest}))
