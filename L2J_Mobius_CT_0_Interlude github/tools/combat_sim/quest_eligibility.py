"""Who may start a quest, read from the start branch of its onTalk (case State.CREATED / isCreated()), for build_side_quests.py.
min: the lowest level (getLevel() < N or >= N there), max: the highest (getLevel() > N), races: the only races let in (getRace() != Race.X),
repeat: no exitQuest(false) anywhere (the script ends it repeatable). Anything else the start branch tests (a held item, another quest, a class,
fighter or mystic, noble/subclass/clan, getRace() == ..., a level <= test) is listed in flags: such a quest is folded by hand, not taken from here.
Run alone to count the flags: python3 quest_eligibility.py"""
import re, os, glob, collections
Q = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "dist", "game", "data", "scripts", "quests")

def block_after(src, i):
    j = src.find("{", i); k = src.find("\n", i)
    # case X: { ... }  or  if (...) { ... }  — take the braced block when it starts on the next lines, else up to the next case/break
    depth, p = 0, j
    if j < 0: return ""
    while p < len(src):
        if src[p] == "{": depth += 1
        elif src[p] == "}":
            depth -= 1
            if depth == 0: return src[j:p + 1]
        p += 1
    return src[j:]

def created(src):
    out = []
    for m in re.finditer(r"case\s+State\.CREATED\s*:|\.isCreated\(\)\s*\)|getState\(\)\s*==\s*State\.CREATED\s*\)", src):
        out.append(block_after(src, m.end()))
    return "\n".join(out)

def consts(src):
    return {k: int(v) for k, v in re.findall(r"static final int (\w+)\s*=\s*(\d+)\s*;", src)}

def elig(src):
    c = consts(src)
    b = created(src)
    val = lambda t: int(t) if t.isdigit() else c.get(t)
    e = {"min": None, "max": None, "races": set(), "flags": []}
    for op, t in re.findall(r"getLevel\(\)\s*(<=|>=|<|>)\s*(\w+)", b):
        n = val(t)
        if n is None: e["flags"].append("level " + op + t); continue
        if op == "<": e["min"] = max(e["min"] or 0, n)
        elif op == ">=": e["min"] = max(e["min"] or 0, n)
        elif op == ">": e["max"] = n
        elif op == "<=": e["flags"].append(f"level <= {n}")
    ne = re.findall(r"getRace\(\)\s*!=\s*Race\.(\w+)", b)
    eq = re.findall(r"getRace\(\)\s*==\s*Race\.(\w+)", b)
    if ne and not eq: e["races"] = set(ne)
    elif eq: e["flags"].append("race == " + ",".join(eq) + (" != " + ",".join(ne) if ne else ""))
    for pat, name in [(r"isMageClass", "mage/fighter"), (r"getPlayerClass|getClassId|ClassId\.|PlayerClass\.", "class"), (r"hasQuestItems|hasAtLeastOneQuestItem|getQuestItemsCount", "holds item"),
                      (r"getQuestState\(|isCompleted\(\)", "other quest"), (r"isNoble|isSubClass|getClan|isClanLeader|getPledge|isHero|getKarma|getSex", "noble/sub/clan/other"), (r"getRace\(\)", None)]:
        if name and re.search(pat, b): e["flags"].append(name)
    if not b.strip(): e["flags"].append("no start branch found")
    e["repeat"] = "exitQuest(false" not in src
    return e

if __name__ == "__main__":
    cnt = collections.Counter(); res = {}
    for f in sorted(glob.glob(os.path.join(Q, "Q0*", "*.java"))):
        src = open(f, encoding="utf-8").read()
        if "AbstractSagaQuest" in src: continue
        q = int(re.search(r"Q0*(\d+)_", f).group(1)); e = elig(src); res[q] = e
        for fl in e["flags"] or ["clean"]: cnt[fl.split(" ")[0] if fl.startswith(("level","race")) else fl] += 1
        if e["min"] is None: cnt["no min level"] += 1
    print(cnt.most_common())
    print(sum(1 for e in res.values() if not e["flags"]), "clean of", len(res))
