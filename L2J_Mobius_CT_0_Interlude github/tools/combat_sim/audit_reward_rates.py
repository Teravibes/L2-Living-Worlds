"""Which reward items of the side quest plans the script gives unrated (giveItems, giveAdena(.., false)) and which rated (rewardItems, giveAdena(.., true)).
The server's quest reward rate applies only to the rated ones (Quest.rewardItems, giveAdena with rates). Reads side_quests.tsv's reward_items, reward_mystic
and reward_choice, and each quest's script. Prints one line per quest item: quest, item, how the script gives it. With --write it fills the reward_unrated
column of side_quest_plans.tsv (hand-folded rows) and side_quests.tsv with the item ids the script gives only unrated.
Run from this folder: python3 audit_reward_rates.py [--write]"""
import csv, os, re, sys

HERE = os.path.dirname(os.path.abspath(__file__))
FIGHT = os.path.join(HERE, "..", "..", "dist", "game", "modules", "living-population", "data", "fight")
SIDE = os.path.join(FIGHT, "side_quests.tsv")
HAND = os.path.join(HERE, "side_quest_plans.tsv")
QUESTS = os.path.join(HERE, "..", "..", "dist", "game", "data", "scripts", "quests")
ADENA = 57


def script(qid):
    for d in os.listdir(QUESTS):
        if re.match(rf"Q0*{qid}_", d):
            src = open(os.path.join(QUESTS, d, d + ".java"), encoding="utf-8").read()
            return re.sub(r"//[^\n]*|/\*.*?\*/", "", src, flags=re.S)
    return None


def split_args(text):
    out, depth, cur = [], 0, ""
    for c in text:
        if c in "([":
            depth += 1
        elif c in ")]":
            depth -= 1
        if c == "," and depth == 0:
            out.append(cur); cur = ""
        else:
            cur += c
    out.append(cur)
    return out


def how(src):
    """item id -> set of 'give' / 'reward'."""
    const = {m.group(1): int(m.group(2)) for m in re.finditer(r"static final int (\w+)\s*=\s*(\d+)\s*;", src)}
    got = {}
    for m in re.finditer(r"\b(giveItems|rewardItems|giveAdena)\(", src):
        kind, depth, i = m.group(1), 1, m.end()
        while i < len(src) and depth:
            depth += {"(": 1, ")": -1}.get(src[i], 0)
            i += 1
        args = split_args(src[m.end():i - 1])
        if kind == "giveAdena":
            got.setdefault(ADENA, set()).add("reward" if args[-1].strip() == "true" else "give")
            continue
        if len(args) < 3:
            continue
        named = False
        for name in ([args[1].strip()] if args[1].strip().isdigit() else re.findall(r"[A-Za-z_]\w*", args[1])):
            item = int(name) if name.isdigit() else const.get(name, ADENA if name == "ADENA" else None)
            if item is not None:
                named = True
                got.setdefault(item, set()).add("give" if kind == "giveItems" else "reward")
        if not named:
            got.setdefault(0, set()).add("give" if kind == "giveItems" else "reward")  # 0: an item the script picks from a table or a variable
    return got


def plan_items(row):
    ids = set()
    for col in ("reward_items", "reward_mystic", "reward_choice"):
        for part in re.split(r"[;|]", row.get(col) or ""):
            if re.match(r"\d+:\d+$", part) and int(part.split(":")[1]) > 0:
                ids.add(int(part.split(":")[0]))
    return ids


def main():
    rows = list(csv.DictReader(open(SIDE, encoding="utf-8", newline=""), delimiter="\t"))
    unrated, report = {}, []
    for r in rows:
        if r["next_step"] != "done":
            continue
        q = int(r["quest_id"])
        src = script(q)
        if src is None:
            continue
        found = how(src)
        for item in sorted(plan_items(r)):
            kinds = found.get(item) or (found.get(0, set()) if len(found.get(0, set())) == 1 else set()) # a table-driven item takes the way the script's other table-driven calls give
            report.append((q, r["quest_name"], item, "+".join(sorted(kinds)) or "not found"))
            if kinds == {"give"}:
                unrated.setdefault(q, []).append(item)
    for q, n, i, k in report:
        print(f"{q}\t{n}\t{i}\t{k}")
    if "--write" in sys.argv:
        for path in (HAND, SIDE):
            lines = open(path, encoding="utf-8", newline="").read().split("\n")
            head = lines[0].split("\t")
            if "reward_unrated" not in head:
                lines[0] += "\treward_unrated"
                head.append("reward_unrated")
            qi, ni, ui = head.index("quest_id"), head.index("next_step"), head.index("reward_unrated")
            for i, l in enumerate(lines[1:], 1):
                if not l:
                    continue
                c = l.split("\t")
                c += [""] * (len(head) - len(c))
                c[ui] = ";".join(map(str, unrated.get(int(c[qi]), []))) if c[ni] == "done" else ""
                lines[i] = "\t".join(c)
            open(path, "w", encoding="utf-8", newline="").write("\n".join(lines))


main()
