"""The class-change quests build_quest_steps.py leaves on the flat timer, folded by hand into runner steps (class_quest_plans.tsv: one row per task or
hunt drop, each with the script lines it comes from and a note on what was folded and the arithmetic). This adds the hunt grounds from the spawn data, as
build_pet_quests.py does, and writes class_quests.tsv (the quest_steps.tsv columns the runner reads) into the module's data/fight folder, where the server
loads it after quest_steps.tsv (ColdQuest.loadPlans): a quest planned here is walked in place of the timer.
Run from this folder: python3 build_class_quests.py
"""
import csv
import importlib.util
import os

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("bpq", os.path.join(HERE, "build_pet_quests.py"))
bpq = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bpq)
bqs = bpq.bqs

SRC = os.path.join(HERE, "class_quest_plans.tsv")
OUT = os.path.join(HERE, "..", "..", "dist", "game", "modules", "living-population", "data", "fight", "class_quests.tsv")


def _saga():
    spec = importlib.util.spec_from_file_location("bsq", os.path.join(HERE, "build_saga_quests.py"))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


UNPLACED = []  # (quest, task, item, monsters): a hunt drop none of whose monsters spawns anywhere (convert fills it)


def convert(plan_rows):
    """Plan rows (class_quest_plans.tsv columns) to runner rows (the quest_steps.tsv columns the runner reads), hunt grounds placed from the spawns."""
    plan_rows = list(plan_rows)
    # ground "spawn:BASE": the monsters are fought where BASE spawns (Q631's grown cougars at the wild cougars' spawns, FeedableBeasts.java): BASE's count
    # shared out over every monster of the task's rows on that ground
    grown = {}
    for r in plan_rows:
        if r["kind"] == "hunt" and r["ground"].startswith("spawn:"):
            grown.setdefault((r["quest_id"], r["task"], r["ground"]), []).extend(m for m in r["monster_ids"].split(";") if m)
    rows = []
    for r in plan_rows:
        qid, name, task = int(r["quest_id"]), r["quest_name"], int(r["task"])
        last = r["next_step"] == "done"
        if r["kind"] == "hunt":
            monsters = [int(m) for m in r["monster_ids"].split(";") if m]
            row = bpq.hunt_row(qid, name, task, monsters if not r["ground"].startswith("spawn:") else [int(r["ground"].split(":")[1])], r["item_id"], r["need_count"] or 1, r["chance"] or 1.0, r["requires"]) if r["ground"] != "H" else \
                {"quest_id": qid, "quest_name": name, "quest_run": "yes", "task": task, "kind": "hunt", "monster_ids": r["monster_ids"], "item_id": r["item_id"],
                 "need_count": r["need_count"] or 1, "chance": r["chance"] or 1.0, "count_rule": 1, "requires": r["requires"],
                 "ground": "H:" + ";".join(f"{m}=1" for m in monsters)}
            if r["ground"].startswith("spawn:"):
                base = int(r["ground"].split(":")[1])
                mons = grown[(r["quest_id"], r["task"], r["ground"])]
                at = bpq.hunt_row(qid, name, task, [base], r["item_id"], 1, 1.0)["ground"].split(":")
                share = max(1, int(at[3].split("=")[1]) // len(mons))
                row["ground"] = ":".join(at[:3] + [";".join(f"{m}={share}" for m in mons)])
            row["count_rule"] = r["count_rule"] or 1
            row["equip_item"] = r["equip_item"]
            row["drop_pool"] = r["drop_pool"]
            if last:
                row.update({"next_step": "done", "reward_items": r["reward_items"], "reward_exp": r["reward_exp"] or "0", "reward_sp": r["reward_sp"] or "0"})
        elif r["kind"] == "fish":
            # a fishing stop at the fishing zone nearest the plan's npc_id (the NPC that wants the catch), as the Sagas' (build_saga_quests.py)
            bsq = _saga()
            x, y, _ = bsq.npc_point(int(r["npc_id"]))
            zone = min(bsq.fishing_zones(), key=lambda f: (f[1] - x) ** 2 + (f[2] - y) ** 2)
            row = {"quest_id": qid, "quest_name": name, "quest_run": "yes", "task": task, "kind": "fish", "npc_id": 0, "npc_name": "the fishing spot " + zone[0], "npc_spawns": "",
                   "spawn_at": f"0@{zone[1]},{zone[2]},{zone[3]}", "gives": f"{r['item_id']}:1", "takes": "", "item_id": r["item_id"], "need_count": 1}
            if last:
                row.update({"reward_exp": r["reward_exp"] or "0", "reward_sp": r["reward_sp"] or "0", "next_step": "done", "reward_items": r["reward_items"]})
        elif r["kind"] == "raid":
            # a boss the bot's raid party kills (RaidDirector); the runner waits on it (ColdQuest.Task.raids)
            row = {"quest_id": qid, "quest_name": name, "quest_run": "yes", "task": task, "kind": "raid", "npc_id": 0, "npc_name": bqs.npc_name(int(r["monster_ids"])),
                   "spawn_at": r["spawn_at"], "monster_ids": r["monster_ids"], "item_id": r["item_id"], "need_count": 1, "chance": r["chance"] or 1.0}
            if last:
                row.update({"reward_exp": r["reward_exp"] or "0", "reward_sp": r["reward_sp"] or "0", "next_step": "done", "reward_items": r["reward_items"]})
        else:
            row = bpq.npc_row(qid, name, task, int(r["npc_id"]), gives=r["gives"], takes=r["takes"], reward=r["reward_items"] if last else "", adena=int(r.get("adena") or 0), at=r["spawn_at"])
            if last:
                row.update({"reward_exp": r["reward_exp"] or "0", "reward_sp": r["reward_sp"] or "0", "next_step": "done", "reward_items": r["reward_items"]})
        if last and r.get("reward_choice"):
            row["reward_choice"] = r["reward_choice"]
        for extra in ("reward_mystic", "reward_unrated"):
            if last and r.get(extra):
                row[extra] = r[extra]
        rows.append(row)
    # The runner fights a task on one ground, its first row's (ColdQuest.plan). A task whose drops live on different grounds is split into one task per
    # ground, in the plan's order (the drops are collected one ground after another): the drops (rows of one item stay together) are placed greedily, each
    # ground taken from the spawns of every drop still unplaced (bpq.hunt_row), and the drops with a monster on it are fought there. Rows the script spawns
    # at the bot (H) and rows on a spawn:BASE ground keep their own ground, a task each. A drop none of whose monsters spawns anywhere is recorded in
    # UNPLACED (build_side_quests.py lists its quest in side_quest_todo.tsv) and left on the last ground.
    for plan, row in zip(plan_rows, rows):
        if plan["kind"] == "hunt" and plan["ground"].startswith("spawn:"):
            row["monster_ids"] = plan["monster_ids"]  # the grown monsters, fought on BASE's spawns: the ground's counts are theirs
    spawned = {m for t in bqs.grounds()[0] for m in t["counts"]} | set(bqs.grounds()[1])
    tasks = {}
    for plan, row in zip(plan_rows, rows):
        if row["kind"] == "hunt":
            tasks.setdefault((row["quest_id"], row["task"]), []).append((plan, row))
    split = {}  # (quest, task) -> [[row, ...], ...] when the task is fought on more than one ground
    for key, group in tasks.items():
        parts = []  # (first index in the group, rows)
        items = {}
        for i, (plan, row) in enumerate(group):
            if plan["ground"] == "spawn":
                items.setdefault(row["item_id"] or f"row{i}", []).append((i, row))
            else:
                k = ("H" if plan["ground"] == "H" else plan["ground"])
                found = next((p for p in parts if p[2] == k), None)
                if found:
                    found[1].append(row)
                else:
                    parts.append([i, [row], k])
        left = dict(items)
        while left:
            mons = sorted({int(m) for rs in left.values() for _, r in rs for m in str(r["monster_ids"]).split(";") if m and int(m) in spawned})
            if not mons:
                for item, rs in left.items():
                    UNPLACED.append((key[0], key[1], item, sorted({int(m) for _, r in rs for m in str(r["monster_ids"]).split(";") if m})))
                (parts[-1][1] if parts else parts.append([rs[0][0], [], "lost"]) or parts[-1][1]).extend(r for rs in left.values() for _, r in rs)
                break
            ground = bpq.hunt_row(key[0], group[0][1]["quest_name"], key[1], mons, "", 1, 1.0)["ground"]
            on = {int(c.split("=")[0]) for c in ground.split(":", 3)[3].split(";")}
            here = [item for item, rs in left.items() if any(int(m) in on for _, r in rs for m in str(r["monster_ids"]).split(";") if m)]
            rs_here = sorted((ir for item in here for ir in left.pop(item)), key=lambda ir: ir[0])
            for _, r in rs_here:
                r["ground"] = ground
            parts.append([rs_here[0][0], [r for _, r in rs_here], ground])
        parts.sort(key=lambda p: p[0])
        if len(parts) > 1:
            split[key] = [p[1] for p in parts]
    # Renumber: a split task becomes consecutive tasks, the later tasks of its quest move up; the reward stays on the quest's last row.
    for qid in sorted({k[0] for k in split}):
        quest_rows = [r for r in rows if r["quest_id"] == qid]
        last = quest_rows[-1]
        reward = {c: last.get(c) for c in ("next_step", "reward_items", "reward_exp", "reward_sp", "reward_choice", "reward_mystic", "reward_unrated") if c in last}
        shift, number = 0, {}
        for t in sorted({int(r["task"]) for r in quest_rows}):
            number[t] = t + shift
            shift += len(split.get((qid, t), [[]])) - 1
        for r in quest_rows:
            parts = split.get((qid, int(r["task"])))
            r["task"] = number[int(r["task"])] + (next(i for i, p in enumerate(parts) if any(x is r for x in p)) if parts else 0)
        quest_rows.sort(key=lambda r: int(r["task"]))
        for c in reward:
            last.pop(c, None)
        quest_rows[-1].update(reward)
        start = next(i for i, r in enumerate(rows) if r["quest_id"] == qid)
        rows[start:start + len(quest_rows)] = quest_rows
    return rows


def main():
    rows = convert(csv.DictReader(open(SRC, encoding="utf-8"), delimiter="\t"))
    cols = bpq.COLS + ["drop_pool"]
    with open(OUT, "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, cols, delimiter="\t", lineterminator="\n", restval="", extrasaction="ignore")
        w.writeheader()
        for r in rows:
            w.writerow(r)
    print("wrote", os.path.normpath(OUT), len(rows), "rows,", len({r["quest_id"] for r in rows}), "quests")


if __name__ == "__main__":
    main()
