"""Checks hand-folded side quest plans (side_quest_plans.tsv format) before they are merged: columns, numbers, task order, the ids against the
datapack (NPCs placed by spawns or spawn_at, monsters with spawns unless spawned at the bot, items that exist), the reward on the last task, and the
start conditions (side_gate, when the column is there), raid rows (kind raid: the boss the bot's raid party must kill) and reward choices (reward_choice,
when the column is there). Prints one line per problem and a summary; exit code 1 when there is any.
Usage: python3 check_side_plans.py [FILE.tsv ...]   (no file: the plan table next to this script, side_quest_plans.tsv)"""
import csv
import importlib.util
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("bqs", os.path.join(HERE, "build_quest_steps.py"))
bqs = importlib.util.module_from_spec(spec)
spec.loader.exec_module(bqs)

COLS = ["quest_id", "quest_name", "task", "kind", "npc_id", "gives", "takes", "monster_ids", "item_id", "need_count", "chance", "count_rule", "equip_item",
        "requires", "drop_pool", "ground", "spawn_at", "next_step", "reward_items", "reward_exp", "reward_sp", "adena", "side_min", "side_max", "side_races",
        "side_mage", "side_repeat", "side_after", "src", "note"]
RACES = {"Human", "Elf", "DarkElf", "Orc", "Dwarf"}
ITEMS = re.compile(r"^(\d+:-?\d+)(;\d+:-?\d+)*$")
GATE = re.compile(r"^(subclass>=\d+|noble|clan_level>=\d+|clan_leader|academy_pair|pk>=\d+|pet_level>=\d+|hatchling_level>=\d+|item:\d+(x\d+)?|path|cabal_dawn|cabal_dusk|other:.+)$")
CHOICE = re.compile(r"^((\d+:\d+|exp:\d+|sp:\d+)(;(\d+:\d+|exp:\d+|sp:\d+))*)$")


def main(files):
    problems = []
    terr, fixed = bqs.grounds()
    spawned_monsters = {m for t in terr for m in t["counts"]} | set(fixed)
    quests = {}
    for f in files:
        rows = list(csv.DictReader(open(f, encoding="utf-8"), delimiter="\t"))
        if not rows:
            problems.append(f"{f}: empty")
            continue
        missing = [c for c in COLS if c not in rows[0]]
        if missing:
            problems.append(f"{f}: missing columns {missing}")
            continue
        for r in rows:
            quests.setdefault(r["quest_id"], []).append(r)
    for q, rows in sorted(quests.items(), key=lambda kv: int(kv[0])):
        p = lambda text: problems.append(f"Q{q}: {text}")
        if rows[0]["kind"] == "skip":
            if len(rows) != 1 or not rows[0]["note"]:
                p("a skipped quest is one row with its reason in note")
            continue
        try:
            tasks = sorted({int(r["task"]) for r in rows})
        except ValueError:
            p("task is not a number")
            continue
        if tasks != list(range(1, len(tasks) + 1)):
            p(f"tasks are not 1..n: {tasks}")
        last = [r for r in rows if int(r["task"]) == tasks[-1]]
        if last[-1]["next_step"] != "done":
            p("the last task's last row has no next_step done")
        if not (last[-1]["reward_items"] or last[-1]["reward_exp"] not in ("", "0") or last[-1]["reward_sp"] not in ("", "0")) and "not an item" not in last[-1]["note"]:
            p("the last task gives no reward (a reward the runner cannot give, as clan reputation, is said in note with 'not an item')")
        first = rows[0]
        if not first["side_min"].isdigit():
            p("side_min is not a level")
        if first["side_max"] and not first["side_max"].isdigit():
            p("side_max is not a level")
        if first["side_races"] and not set(first["side_races"].split(";")) <= RACES:
            p(f"side_races not in {sorted(RACES)}")
        if first["side_mage"] not in ("", "0", "1"):
            p("side_mage is not blank, 0 or 1")
        if first["side_repeat"] not in ("yes", "no"):
            p("side_repeat is not yes or no")
        if first.get("side_classes") and not re.fullmatch(r"\d+(;\d+)*", first["side_classes"]):
            p("side_classes is not class ids")
        for g in filter(None, first.get("side_gate", "").split(";")):
            if not GATE.match(g):
                p(f"side_gate term {g!r} is not one of subclass>=N, noble, clan_level>=N, clan_leader, academy_pair, pk>=N, pet_level>=N, hatchling_level>=N, item:ID[xN], path, cabal_dawn, cabal_dusk, other:...")
        if first["side_after"] and not re.fullmatch(r"\d+(;\d+)*", first["side_after"]):
            p("side_after is not quest numbers")
        for r in rows:
            t = f"task {r['task']}"
            for col in ("gives", "takes", "reward_items"):
                if r[col] and not ITEMS.match(r[col]):
                    p(f"{t}: {col} is not id:count;id:count ({r[col]})")
                for e in filter(None, r[col].split(";")):
                    item = int(e.split(":")[0])
                    if bqs.item_name(item) == "?":
                        p(f"{t}: {col} item {item} is not in the item data")
            if r.get("reward_choice"):
                if r["next_step"] != "done":
                    p(f"{t}: reward_choice on a row that gives no reward")
                for opt in r["reward_choice"].split("|"):
                    if not CHOICE.match(opt):
                        p(f"{t}: reward_choice option {opt!r} is not id:count / exp:N / sp:N joined by ;")
                        continue
                    for e in opt.split(";"):
                        if not e.startswith(("exp:", "sp:")) and bqs.item_name(int(e.split(":")[0])) == "?":
                            p(f"{t}: reward_choice item {e} is not in the item data")
            for col in ("reward_exp", "reward_sp", "adena"):
                if r[col] and not r[col].isdigit():
                    p(f"{t}: {col} is not a number")
            if r["kind"] in ("talk", "fish"):
                if not r["npc_id"].isdigit():
                    p(f"{t}: npc_id is not a number")
                elif r["kind"] == "talk" and not bqs.npc_spawn_text(int(r["npc_id"]), 1) and not r["spawn_at"].startswith(r["npc_id"] + "@"):
                    p(f"{t}: NPC {r['npc_id']} has no spawn and no spawn_at")
            elif r["kind"] == "hunt":
                mons = [m for m in r["monster_ids"].split(";") if m]
                if not mons or not all(m.isdigit() for m in mons):
                    p(f"{t}: monster_ids missing or not numbers")
                    continue
                if r["ground"] not in ("spawn", "H") and not re.fullmatch(r"spawn:\d+", r["ground"]):
                    p(f"{t}: ground is not spawn, spawn:BASE or H")
                if r["ground"].startswith("spawn:") and int(r["ground"].split(":")[1]) not in spawned_monsters:
                    p(f"{t}: {r['ground']}: that monster has no spawn")
                if r["ground"] == "spawn" and not any(int(m) in spawned_monsters for m in mons):
                    p(f"{t}: no monster of {mons} has a spawn (ground spawn)")
                if r["item_id"] and not r["item_id"].isdigit():
                    p(f"{t}: item_id is not a number")
                if r["need_count"] and not r["need_count"].isdigit():
                    p(f"{t}: need_count is not a number")
                try:
                    if r["chance"] and not (0 < float(r["chance"]) <= 1):
                        p(f"{t}: chance is not in (0, 1]")
                except ValueError:
                    p(f"{t}: chance is not a number")
                if r["count_rule"] and not r["count_rule"].isdigit():
                    p(f"{t}: count_rule is not a number")
                # A kill goal (blank item_id) counts its kills under one key per task (ColdQuest: item -task): a second kill goal in the task, or a drop
                # pool (done when every piece is held), would leave its need_count ignored.
                if not r["item_id"] and r["need_count"] not in ("", "1"):
                    if r.get("drop_pool"):
                        p(f"{t}: a kill goal with a drop_pool ignores its need_count {r['need_count']}")
                    if sum(1 for x in rows if x["task"] == r["task"] and x["kind"] == "hunt" and not x["item_id"]) > 1:
                        p(f"{t}: two kill goals (blank item_id) in one task share one kill count; their need_count is not kept apart (give one an item or its own task)")
            elif r["kind"] == "raid":
                boss = r["monster_ids"]
                if not boss.isdigit():
                    p(f"{t}: a raid row names one boss id in monster_ids ({boss})")
                    continue
                kind = bqs.NPC_INFO.get(int(boss), ("?", ""))[1]
                if kind not in ("RaidBoss", "GrandBoss") and not (kind != "?" and r["spawn_at"]):
                    p(f"{t}: raid boss {boss} is neither a RaidBoss/GrandBoss in the npc data nor a boss the script spawns (spawn_at)")
                if r["item_id"] and (not r["item_id"].isdigit() or bqs.item_name(int(r["item_id"])) == "?"):
                    p(f"{t}: item_id {r['item_id']} is not an item")
                if r["need_count"] not in ("", "1"):
                    p(f"{t}: a raid row needs 1 kill (need_count 1 or blank)")
                try:
                    if r["chance"] and not (0 < float(r["chance"]) <= 1):
                        p(f"{t}: chance is not in (0, 1]")
                except ValueError:
                    p(f"{t}: chance is not a number")
                if r["ground"]:
                    p(f"{t}: a raid row has no ground")
                if r["spawn_at"] and not re.fullmatch(boss + r"@-?\d+,-?\d+,-?\d+", r["spawn_at"]):
                    p(f"{t}: spawn_at of a raid row is BOSSID@x,y,z")
            else:
                p(f"{t}: kind {r['kind']} is not talk, hunt, fish, raid or skip")
    for line in problems:
        print(line)
    print(f"{len(quests)} quests, {len(problems)} problems")
    return 1 if problems else 0


if __name__ == "__main__":
    files = sys.argv[1:] or [os.path.join(HERE, "side_quest_plans.tsv")]
    missing = [f for f in files if not os.path.isfile(f)]
    if missing:
        sys.exit(f"no such file: {', '.join(missing)}")
    sys.exit(main(files))
