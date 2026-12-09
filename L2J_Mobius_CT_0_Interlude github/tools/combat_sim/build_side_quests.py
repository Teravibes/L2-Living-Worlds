"""Side quests for the quest runner: every quest script that is not a class change, a Saga or a pet quest, read by build_quest_steps.py's reader
(the same reader as the class quests) with who may start it read by quest_eligibility.py. Writes side_quests.tsv (the class_quests.tsv columns plus
side_min, side_max, side_races, side_mage, side_repeat, side_after, side_classes, side_gate, reward_choice, reward_mystic and reward_unrated on the reward row) into the module's data/fight folder, where the server loads it after the Sagas
(ColdQuest.loadPlans): a bot with nothing else to do takes one of these at random among those it may start (ColdLife.progressSideQuest).
A quest is written only when the reader walks it (quest_run yes) and its start branch tests nothing beyond level and race; the others, with why, go to
side_quest_todo.tsv for hand folding (side_quest_plans.tsv, read here too: hand-folded rows win over the reader's).
Run from this folder: python3 build_side_quests.py, then python3 audit_reward_rates.py --write (fills reward_unrated: the items a script gives with giveItems, which the quest reward rate does not scale)
"""
import contextlib
import csv
import importlib.util
import io
import os
import re
import signal

HERE = os.path.dirname(os.path.abspath(__file__))


def load(name, file):
    spec = importlib.util.spec_from_file_location(name, os.path.join(HERE, file))
    mod = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(mod)
    return mod


bqs = load("bqs", "build_quest_steps.py")
bpq = load("bpq", "build_pet_quests.py")
elig = load("elig", "quest_eligibility.py")
bcq = load("bcq", "build_class_quests.py")
FIGHT = os.path.join(HERE, "..", "..", "dist", "game", "modules", "living-population", "data", "fight")
OUT = os.path.join(FIGHT, "side_quests.tsv")
TODO = os.path.join(HERE, "side_quest_todo.tsv")
HAND = os.path.join(HERE, "side_quest_plans.tsv")
RACES = {"HUMAN": "Human", "ELF": "Elf", "DARK_ELF": "DarkElf", "ORC": "Orc", "DWARF": "Dwarf"}
SIDE = ["side_min", "side_max", "side_races", "side_mage", "side_repeat", "side_after", "side_classes", "side_gate"]
COLS = bpq.COLS + ["drop_pool"] + SIDE + ["reward_choice", "reward_mystic", "reward_unrated"]
READER_SECONDS = 10  # a script the reader has not finished in this long is folded by hand (two loop the reader today)


class Slow(Exception):
    pass


def taken():
    """Quests that are not side quests: class changes (quest_steps.tsv, class_quests.tsv), Sagas, pet quests."""
    out = set(range(70, 101)) | {419, 420}
    for f in ("quest_steps.tsv", "class_quests.tsv"):
        for r in csv.DictReader(open(os.path.join(FIGHT, f), encoding="utf-8"), delimiter="\t"):
            out.add(int(r["quest_id"]))
    return out


def read(qid, d):
    def stop(*_):
        raise Slow()
    signal.signal(signal.SIGALRM, stop)
    signal.alarm(READER_SECONDS)
    try:
        with contextlib.redirect_stderr(io.StringIO()):
            q = bqs.build_quest(qid, d, 0, [], [])
            rows = bqs.emit_quest(q, 0, [], [])
            bqs.runner_columns(rows, {qid: q})
        return rows, None
    except Slow:
        return None, f"the reader did not finish in {READER_SECONDS} s"
    except Exception as e:
        return None, "the reader failed: " + repr(e)[:100]
    finally:
        signal.alarm(0)


# Bosses the raid director puts in the world itself (LivingPopulationManager.ALTARS and the Halisha shadows of Sepulchers.BOSSES), with RaidQuestBosses on.
DIRECTOR_SUMMONS = {25290, 25296, 25306, 25316, 25339, 25342, 25346, 25349}
# Raid bosses the server spawns from its raid boss table (RaidBossSpawnManager reads raidboss_spawnlist, installed from this file).
RB_SPAWNS = {int(m) for m in re.findall(r"^\((\d+),", open(os.path.join(HERE, "..", "..", "dist", "db_installer", "sql", "game", "raidboss_spawnlist.sql"), encoding="utf-8").read(), re.M)}
NOTES = {620: "walked, as a shortcut: Q620 sepulcher runs are a temporary shortcut; the Four Sepulchers dungeon runner needs to be built later to replace it "
              "(RaidDirector SEPULCHER: rooms fought on paper as plain waves)"}


# Start gates a bot can meet (ColdLife.questGate, LivingClans.questGate); a PK count, an academy pair, a Seven Signs side or an other: note it never meets.
MET_GATE = re.compile(r"item:\d+(x\d+)?|pet_level>=\d+|hatchling_level>=\d+|clan_level>=\d+|clan_leader|subclass>=\d+|noble")


def never_taken(plan):
    """Why a quest written to side_quests.tsv is still never taken by a bot (the runner refuses it), so it is visibly out: a start gate no bot meets yet
    (ColdQuest.Side.gatesOpen), or a raid stop on a boss the director never fights (a grand boss, or a boss with no spawn the director does not summon)."""
    out = []
    gate = plan[0].get("side_gate", "")
    unmet = [g for g in gate.split(";") if g and not MET_GATE.fullmatch(g)]
    if unmet:
        out.append("walked, but not taken: start gate " + ";".join(unmet) + " (no bot meets it yet)")
    for r in plan:
        if r["kind"] == "raid":
            boss = int(r["monster_ids"])
            kind = bqs.NPC_INFO.get(boss, ("?", ""))[1]
            if kind == "GrandBoss":
                out.append(f"walked, but not taken: task {r['task']} needs grand boss {boss} ({bqs.npc_name(boss)}), which raid parties never fight")
            elif boss not in DIRECTOR_SUMMONS and boss not in RB_SPAWNS and not bqs.npc_spawn_text(boss, 1):
                out.append(f"walked, but not taken: task {r['task']} needs boss {boss} ({bqs.npc_name(boss)}), which has no spawn (npc or raid boss table) and is not summoned by the raid director")
    if int(plan[0]["quest_id"]) in NOTES:
        out.append(NOTES[int(plan[0]["quest_id"])])
    return out


def side_cells(e):
    return {"side_min": e["min"] or 1, "side_max": e["max"] or "", "side_races": ";".join(sorted(RACES[r] for r in e["races"])), "side_mage": "",
            "side_repeat": "yes" if e["repeat"] else "no", "side_after": "", "side_classes": "", "side_gate": ""}


def main():
    skip = taken()
    hand = {}
    if os.path.exists(HAND):
        for r in csv.DictReader(open(HAND, encoding="utf-8"), delimiter="\t"):
            hand.setdefault(int(r["quest_id"]), []).append(r)
    out, todo = [], []
    for qid, d in sorted(bqs.quest_dirs().items()):
        src = bqs.read_quest_src(d)
        if qid in skip or "AbstractSagaQuest" in src:
            continue
        if qid in hand:
            plan = [r for r in hand[qid] if r["kind"] != "skip"]
            if not plan:
                todo.append({"quest_id": qid, "quest_name": hand[qid][0]["quest_name"], "why": "not walked: " + hand[qid][0]["note"]})
                continue
            cells = {k: plan[0].get(k, "") for k in SIDE}
            before = len(bcq.UNPLACED)
            converted = bcq.convert(plan)
            lost = bcq.UNPLACED[before:]
            if lost:
                todo.append({"quest_id": qid, "quest_name": plan[0]["quest_name"], "why": "not walked: a hunt drop has no monster with a spawn in the datapack: " + "; ".join(f"task {t} item {i} monsters {m}" for _, t, i, m in lost)})
                continue
            out += [dict(r, **cells) for r in converted]
            for why in never_taken(plan):
                todo.append({"quest_id": qid, "quest_name": plan[0]["quest_name"], "why": why})
            continue
        name = re.search(r'super\(\s*\d+\s*,\s*"(.*?)"', src)
        name = name.group(1) if name else os.path.basename(d)
        e = elig.elig(src)
        rows, err = read(qid, d)
        why = []
        if err:
            why.append(err)
        elif not any(r.get("quest_run") == "yes" for r in rows):
            why.append(next((r.get("quest_timer_reason") for r in rows if r.get("quest_timer_reason")), "no step the runner walks"))
        if e["flags"]:
            why.append("start branch tests: " + ", ".join(e["flags"]))
        if why:
            todo.append({"quest_id": qid, "quest_name": name, "why": " | ".join(why)})
            continue
        cells = side_cells(e)
        for r in rows:
            if r.get("quest_run") == "yes" and r.get("task", "") != "":
                out.append(dict(r, **cells))
    # Plans with no script of their own (ids from 10000 up): a part of a script the runner walks as a quest of its own, such as Q373's mixing
    # (37301 Pure Silver, 37302 Lunargent and Hellfire Oil), started by the noblesse path rather than drawn at random.
    for qid in sorted(q for q in hand if q >= 10000):
        plan = [r for r in hand[qid] if r["kind"] != "skip"]
        cells = {k: plan[0].get(k, "") for k in SIDE}
        before = len(bcq.UNPLACED)
        converted = bcq.convert(plan)
        lost = bcq.UNPLACED[before:]
        if lost:
            todo.append({"quest_id": qid, "quest_name": plan[0]["quest_name"], "why": "not walked: a hunt drop has no monster with a spawn in the datapack: " + "; ".join(f"task {t} item {i} monsters {m}" for _, t, i, m in lost)})
            continue
        out += [dict(r, **cells) for r in converted]
    with open(OUT, "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, COLS, delimiter="\t", lineterminator="\n", restval="", extrasaction="ignore")
        w.writeheader()
        w.writerows(out)
    with open(TODO, "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, ["quest_id", "quest_name", "why"], delimiter="\t", lineterminator="\n")
        w.writeheader()
        w.writerows(todo)
    print("wrote", os.path.normpath(OUT), len(out), "rows,", len({r["quest_id"] for r in out}), "quests;", len(todo), "not walked (", os.path.basename(TODO), "says why)")


if __name__ == "__main__":
    main()
