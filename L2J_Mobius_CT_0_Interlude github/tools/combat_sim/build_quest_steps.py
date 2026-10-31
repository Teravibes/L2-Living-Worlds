"""Class-change quest steps, read from the datapack quest scripts (item 17 phase A). Writes quest_steps.tsv and quest_classes.tsv next to this file.

Reads only; never edits a script. Nothing is typed by hand: the quest list comes from the class masters (village_master/*Change1/2: which mark items each class
change takes) and the Saga quests (3rd class: _classId / _prevClass arrays), the steps from the quest Java (onEvent / onTalk / onKill), the NPC and monster
positions from data/spawns, names from data/stats.

How a script is read: Java is stripped of comments and cut into a tree of blocks (header + statements). Every statement of interest (giveItems, takeItems,
setCond, addExpAndSp, exitQuest, rewardItems, giveAdena, addSpawn, startQuestTimer ...) keeps the headers above it. From the headers come the quest cond it
runs in (cond == N, isCond(N), switch(cond) case N), the NPC (case NAME under switch(npc.getId()), npc.getId() == X, or the "30010-06.htm" event prefix),
the drop chance (getRandom(N) < M, getRandomBoolean(), a local `chance = getRandom(100)` read in an else-if chain) and the item-count caps
(getQuestItemsCount(player, X) < N). The Saga quests share AbstractSagaQuest: the same reader runs over that file with each saga's arrays (_npc, _items, _mob).
A step the reader is not certain about is written with kind `unparsed` and the reason; modelable = no says why the runner cannot walk it.

Columns of quest_steps.tsv:
quest_id, quest_name, tier (1/2/3), classes (new classes that use the quest), mark_items (what the class master takes), step (the quest cond the action runs
in; 0 = before the quest), seq, kind (talk / hunt / deliver / other / unparsed), npc_id, npc_name, npc_spawns (group@x,y,z), event (the script event or
"talk"/"kill"), monster_ids, monster_names, monster_spawns (id:total[group:count@x,y,z|...]), item_id, item_name, need_count, chance (per kill, exact
decimal), count_rule (items per drop), gives (id:count;..), takes, next_step, reward_items, reward_exp, reward_sp, req_level, modelable (yes/no), reason,
chance_src (the script expression), notes.
Phase 17B appends these columns after notes (the older ones are unchanged): run (yes/no: the runner walks this row), timer_reason (when no: `shortcut: <limit>,
<when to upgrade>`), spawn_at (NPCs/monsters the quest script spawns: id@x,y,z|x,y,z from the addSpawn call, or id@here for addSpawn(id, npc|player ...)),
equip_item (item ids, any one of them, the player must wield for the kill to count: the quest hands the item over), ground (where a hunt is fought, see ground_text),
task (the runner's order, rows of one hunt share the number; blank for rows the runner does not walk), quest_run (yes/no for the whole quest: no means the flat
class-quest timer), quest_timer_reason, gives_by_class (items whose count the script looks up by the player's class: item@flag:class=count|class=count).
Phase 17B shortcut fix appends sp_per_item after gives_by_class: an SP reward that grows with held items, base:per:free:item;item;.. = base + per * (held - free),
and drop_pool: on a kill-only hunt, the items one kill gives at random (id;id;..), each kill picks one and gives it unless held (Q403's stolen goods).
Usage: python3 build_quest_steps.py"""
import csv, glob, os, re, sys
import xml.etree.ElementTree as ET
from fractions import Fraction

HERE = os.path.dirname(os.path.abspath(__file__))
GAME = os.path.abspath(os.path.join(HERE, "..", ".."))
DATA = os.path.join(GAME, "dist", "game", "data")
SCRIPTS = os.path.join(DATA, "scripts")
QUESTS = os.path.join(SCRIPTS, "quests")
MASTERS = os.path.join(SCRIPTS, "village_master")
ADENA = 57
CMAX = 60   # highest quest cond of the quest being read (set per quest); a range test like cond > 3 is cut here

# ----------------------------------------------------------------------------- Java reading

def strip_comments(s):
    out, i, n = [], 0, len(s)
    while i < n:
        c = s[i]
        if c == '"' or c == "'":
            j = i + 1
            while j < n and s[j] != c:
                j += 2 if s[j] == "\\" else 1
            out.append(s[i:j + 1]); i = j + 1
        elif s.startswith("//", i):
            j = s.find("\n", i); j = n if j < 0 else j
            i = j
        elif s.startswith("/*", i):
            j = s.find("*/", i); j = n if j < 0 else j + 2
            out.append("\n" * s.count("\n", i, j)); i = j
        else:
            out.append(c); i += 1
    return "".join(out)

def match_close(s, i, open_c="{", close_c="}"):
    d, n = 0, len(s)
    while i < n:
        c = s[i]
        if c == '"' or c == "'":
            i += 1
            while i < n and s[i] != c:
                i += 2 if s[i] == "\\" else 1
        elif c == open_c:
            d += 1
        elif c == close_c:
            d -= 1
            if d == 0:
                return i
        i += 1
    return -1

def methods(src):
    """name -> body text of every method declared in the file."""
    out = {}
    for m in re.finditer(r"\b(?:public|protected|private)\s+(?:static\s+)?(?:final\s+)?[\w<>\[\], ]+?\s+(\w+)\s*\([^)]*\)\s*(?:throws [\w, ]+)?\{", src):
        e = match_close(src, m.end() - 1)
        if e > 0:
            out.setdefault(m.group(1), src[m.end():e])
    return out

class Node:
    def __init__(self, header, parent):
        self.header, self.parent, self.items = header, parent, []

class Stmt:
    def __init__(self, text, parent):
        self.text, self.parent = text, parent

def parse_block(body):
    root = Node("", None); cur = root; buf = []; i, n, par = 0, len(body), 0
    def flush():
        t = "".join(buf).strip()
        if t:
            cur.items.append(Stmt(t, cur))
        buf.clear()
    while i < n:
        c = body[i]
        if c == '"' or c == "'":
            j = i + 1
            while j < n and body[j] != c:
                j += 2 if body[j] == "\\" else 1
            buf.append(body[i:j + 1]); i = j + 1; continue
        if c == "(":
            par += 1
        elif c == ")":
            par -= 1
        if par == 0 and c == ";":
            flush()
        elif par == 0 and c == "{":
            h = "".join(buf).strip()
            if re.search(r"(\]|=)\s*$", h) or h.endswith("new int[]"):  # array initializer, part of a statement
                e = match_close(body, i); buf.append(body[i:e + 1]); i = e + 1; continue
            buf.clear()
            nd = Node(h, cur); cur.items.append(nd); cur = nd
        elif par == 0 and c == "}":
            flush()
            cur = cur.parent or cur
        else:
            buf.append(c)
        i += 1
    flush()
    return root

def split_top(s, sep):
    parts, d, cur, i = [], 0, [], 0
    while i < len(s):
        c = s[i]
        if c == '"':
            j = i + 1
            while j < len(s) and s[j] != '"':
                j += 2 if s[j] == "\\" else 1
            cur.append(s[i:j + 1]); i = j + 1; continue
        if c in "([{":
            d += 1
        elif c in ")]}":
            d -= 1
        if d == 0 and s.startswith(sep, i):
            parts.append("".join(cur)); cur = []; i += len(sep); continue
        cur.append(c); i += 1
    parts.append("".join(cur))
    return [p.strip() for p in parts]

def unparen(s):
    s = s.strip()
    while s.startswith("(") and match_close(s, 0, "(", ")") == len(s) - 1:
        s = s[1:-1].strip()
    return s

def call_args(text, name):
    """arguments of every call `name(` in text (top-level split)."""
    out = []
    for m in re.finditer(r"(?<![\w.])(?:\w+\.)?" + name + r"\s*\(", text):
        e = match_close(text, m.end() - 1, "(", ")")
        if e > 0:
            out.append(split_top(text[m.end():e], ","))
    return out

# ----------------------------------------------------------------------------- Java values

class Env:
    def __init__(self, src):
        self.v = {}
        for m in re.finditer(r"\b(?:private|protected|public)\s+(?:static\s+)?(?:final\s+)?(?:int|long)\s+([A-Za-z_]\w*)\s*=\s*(-?(?:0x[0-9a-fA-F]+|\d+))L?\s*;", src):
            self.v[m.group(1)] = int(m.group(2), 0)
        for m in re.finditer(r"\bint\s*(\[\]\s*\[\]|\[\])\s+(\w+)\s*=\s*(?:new int\s*\[\]\s*(?:\[\]\s*)?)?\{", src):
            e = match_close(src, m.end() - 1)
            self.v[m.group(2)] = self.arr(src[m.end() - 1:e + 1])
        for m in re.finditer(r"\b(_\w+)\s*=\s*new int\[\]\s*\{", src):
            e = match_close(src, m.end() - 1)
            self.v[m.group(1)] = self.arr(src[m.end() - 1:e + 1])
        self.maps = {}
        for m in re.finditer(r"\b(\w+)\.put\(\s*([^,]+),\s*([^;]+)\)\s*;", src):
            a, b = self.ev(m.group(2)), self.ev(m.group(3))
            if isinstance(a, int) and isinstance(b, (int, list)):
                self.maps.setdefault(m.group(1), {})[a] = b
        self.v.update(self.maps)

    def arr(self, t):
        inner = t.strip()[1:-1]
        if inner.strip().startswith("{"):
            rows, i = [], 0
            while True:
                i = inner.find("{", i)
                if i < 0:
                    break
                e = match_close(inner, i); rows.append(self.arr(inner[i:e + 1])); i = e + 1
            return rows
        return [self.ev(x) for x in split_top(inner, ",") if x.strip()]

    def ev(self, expr, **extra):
        e = expr.strip()
        e = re.sub(r"\(\s*(?:int|long)\s*\)", "", e)
        e = re.sub(r"(\d)L\b", r"\1", e)
        e = e.replace("npc.getId()", "NPCID").replace("npcId", "NPCID")
        e = e.replace("&&", " and ").replace("||", " or ").replace("true", "True").replace("false", "False")
        e = re.sub(r"!(?!=)", " not ", e)
        for _ in range(8):  # Java ternary -> Python, innermost parenthesised group first, then the whole expression
            m = re.search(r"\(([^()]*\?[^()]*)\)", e) or (re.fullmatch(r"([^()]*\?[^()]*)", e) if "?" in e else None)
            if not m:
                break
            t = re.fullmatch(r"\s*(.+?)\s*\?\s*(.+?)\s*:\s*(.+?)\s*", m.group(1))
            if not t:
                break
            conv = f"(({t.group(2)}) if ({t.group(1)}) else ({t.group(3)}))"
            e = e[:m.start()] + conv + e[m.end():]
        e = re.sub(r"(?<![/])/(?![/])", "//", e)
        try:
            r = eval(e, {"__builtins__": {}}, {**self.v, **extra})
        except Exception:
            return None
        return r

def num(x):
    return x if isinstance(x, int) and not isinstance(x, bool) else None

# ----------------------------------------------------------------------------- context of a statement

CMP = {"<": lambda a, b: a < b, "<=": lambda a, b: a <= b, ">": lambda a, b: a > b, ">=": lambda a, b: a >= b, "==": lambda a, b: a == b, "!=": lambda a, b: a != b}

def cond_set(expr, env):
    """set of cond values (0..60) an expression allows, or None if it does not talk about the cond."""
    if not re.search(r"\bcond\b|isCond|getCond", expr):
        return None
    e = expr
    e = re.sub(r"\w+\.isCond\(\s*(\w+)\s*\)", r"(C == \1)", e)
    e = re.sub(r"\w+\.getCond\(\)|\bcond\b", "C", e)
    keep = [p for p in split_top(e, "&&")]
    sets = []
    for p in keep:
        if "C" not in re.sub(r"\w+\(", "", p) and "C" not in p.split("(")[0]:
            continue
        if re.search(r"\b(?:has|get|is|player|npc|st)\w*\(", re.sub(r"\(C == \w+\)", "", p)):
            continue  # mixed atom: not a pure cond test
        ok = set()
        for c in range(0, CMAX + 1):
            v = env.ev(p.replace("C", str(c)))
            if v:
                ok.add(c)
        sets.append(ok)
    if not sets:
        return None
    r = sets[0]
    for s in sets[1:]:
        r &= s
    return r

class Ctx:
    def __init__(self):
        self.conds = None; self.npcs = None; self.events = None
        self.needs = {}; self.has = []; self.lacks = []; self.level = None
        self.flags = []; self.chances = []; self.notes = []; self.counter = None

def switch_kind(h):
    m = re.match(r"switch\s*\((.*)\)\s*$", h, re.S)
    if not m:
        return None
    s = m.group(1)
    if re.search(r"cond|getCond", s):
        return "cond"
    if re.search(r"getId\(\)|npcId", s):
        return "npc"
    if re.search(r"\bevent\b", s):
        return "event"
    if "getState" in s:
        return "state"
    return "other"

def and_sets(a, b):
    return b if a is None else (a if b is None else a & b)

def header_ctx(node, env, ctx, bound):
    """fold one header (an if / else if / case / for / while) into ctx."""
    h = node.header.strip()
    par = node.parent
    if re.match(r"(case\b|default\b)", h):
        kind = switch_kind(par.header.strip()) if par else None
        labels = [x.strip() for x in re.findall(r"case\s+(.+?)\s*:", h, re.S)]
        if kind == "cond":
            ctx.conds = and_sets(ctx.conds, {num(env.ev(x)) for x in labels} - {None})
        elif kind == "npc":
            ctx.npcs = and_sets(ctx.npcs, {num(env.ev(x)) for x in labels} - {None})
        elif kind == "event":
            ctx.events = and_sets(ctx.events, {x.strip('"') for x in labels})
        elif kind == "state":
            pass
        return
    m = re.match(r"for\s*\(\s*int\s+(\w+)\s*=\s*([^;]+);\s*\w+\s*<\s*([^;]+);", h)
    if m:
        a, b = env.ev(m.group(2)), env.ev(m.group(3))
        if num(a) is not None and num(b) is not None:
            bound[m.group(1)] = set(range(a, b))
        return
    m = re.match(r"for\s*\(\s*(?:final\s+)?int\s+(\w+)\s*:\s*(\w+)\s*\)", h)
    if m and isinstance(env.v.get(m.group(2)), list):
        bound[m.group(1)] = set(env.v[m.group(2)])
        return
    if h == "else" and par is not None:  # the else of `if (counter < N)`: the Nth event
        ch = chain_of(node)
        if len(ch) > 1:
            pm = re.match(r"(?:else\s+)?if\s*(\(.*\))\s*$", ch[-2].header.strip(), re.S)
            if pm:
                mm = re.fullmatch(r"(\w+)\s*<\s*(\d+)", unparen(pm.group(1)))
                if mm and mm.group(1) in getattr(env, "counters", ()):
                    ctx.counter = (mm.group(1), int(mm.group(2)) + 1)
        return
    m = re.match(r"(?:else\s+)?if\s*(\(.*\))\s*$", h, re.S)
    if not m:
        return
    for c in split_top(unparen(m.group(1)), "&&"):
        conjunct_ctx(unparen(c), env, ctx, bound)

def conjunct_ctx(c, env, ctx, bound):
    cs = cond_set(c, env)
    if cs is not None:
        ctx.conds = and_sets(ctx.conds, cs); return
    m = re.fullmatch(r"(?:npc\.getId\(\)|npcId)\s*==\s*(\w+)", c)
    if m:
        if m.group(1) in bound:
            ctx.npcs = and_sets(ctx.npcs, set(bound[m.group(1)]))
        else:
            v = num(env.ev(m.group(1)))
            if v is not None:
                ctx.npcs = and_sets(ctx.npcs, {v})
        return
    m = re.fullmatch(r"(?:npc\.getId\(\)|npcId)\s*==\s*(.+)", c)
    if m and num(env.ev(m.group(1))) is not None:
        ctx.npcs = and_sets(ctx.npcs, {num(env.ev(m.group(1)))}); return
    m = re.fullmatch(r"\(?\s*(?:event\.equals\(\"(.+?)\"\)|\"(.+?)\"\.equals\(event\))\s*\)?", c)
    if m:
        ctx.events = and_sets(ctx.events, {m.group(1) or m.group(2)}); return
    if re.search(r"getRandom", c):
        ctx.chances.append(c); return
    m = re.fullmatch(r"(?:\(\s*)?getQuestItemsCount\(\s*\w+\s*,\s*(.+?)\s*\)\s*(<=|>=|==|<|>)\s*(.+?)(?:\s*\))?", c)
    if m:
        it, n = num(env.ev(m.group(1))), num(env.ev(m.group(3)))
        if it is not None and n is not None:
            cap = n if m.group(2) in ("<", ">=", "==") else n + 1
            ctx.needs[it] = max(ctx.needs.get(it, 0), cap); return
    m = re.fullmatch(r"(\w+)\s*<\s*(\d+)", c)
    if m and m.group(1) in getattr(env, "counters", ()):
        ctx.counter = (m.group(1), int(m.group(2)) + 1); return
    m = re.fullmatch(r"(!?)\s*hasQuestItems\(\s*\w+\s*,\s*(.+)\)", c)
    if m:
        its = [num(env.ev(x)) for x in split_top(m.group(2), ",")]
        (ctx.lacks if m.group(1) else ctx.has).extend(i for i in its if i is not None)
        if m.group(1) and len(its) == 1 and its[0] is not None:
            ctx.needs.setdefault(its[0], 1)
        return
    m = re.fullmatch(r"\w*\.?getLevel\(\)\s*(<|>=|<=|>)\s*(\w+)", c)
    if m:
        ctx.level = (m.group(1), num(env.ev(m.group(2)))); return
    if re.search(r"getPaperdollItemId", c):
        ctx.flags.append("equip: needs an equipped quest item"); return
    if re.search(r"isScriptValue|getSpoilerObjectId|isSpoiled", c):
        ctx.flags.append("spoil/script value: " + c[:60]); return
    if re.search(r"isSummon|isPet|getSummon|getServitor", c):
        ctx.flags.append("pet/summon condition"); return
    if re.search(r"isInParty|getParty", c):
        ctx.flags.append("party condition"); return
    if re.search(r"getPlayerClass|getRace|isInCategory|getClassId", c):
        ctx.notes.append("class/race condition: " + c[:70]); return
    if re.search(r"isStarted|isCreated|isCompleted|getState|st\s*==|st\d?\s*!=|getVariables|getInt\(", c):
        return
    ctx.notes.append("cond: " + c[:70])

def chain_of(node):
    """if / else-if / else chain a node belongs to, in order, up to and including node."""
    sib = node.parent.items if node.parent else [node]
    idx = sib.index(node); out = [node]
    while out[0].header.strip().startswith("else") and idx > 0:
        idx -= 1
        if not isinstance(sib[idx], Node):
            break
        out.insert(0, sib[idx])
    return out

def rand_atoms(h, env, rvars):
    """random atoms of an if header: list of ('inline', Fraction) | ('var', name, predicate) and whether non-random conjuncts exist."""
    m = re.match(r"(?:else\s+)?if\s*(\(.*\))\s*$", h.strip(), re.S)
    if not m:
        return [], False
    atoms, other = [], False
    for c in split_top(unparen(m.group(1)), "&&"):
        c = unparen(c)
        if re.fullmatch(r"!?\s*getRandomBoolean\(\)", c):
            atoms.append(("inline", Fraction(1, 2))); continue
        mm = re.fullmatch(r"getRandom\(\s*(\d+)\s*\)\s*(<=|>=|<|>|==)\s*(.+)", c)
        if mm:
            return_n = int(mm.group(1)); atoms.append(("inline", ("draw", return_n, mm.group(2), mm.group(3)))); continue
        mm = re.fullmatch(r"(.+?)\s*(>=|<=|>|<)\s*getRandom\(\s*(\d+)\s*\)", c)
        if mm:
            flip = {"<": ">", "<=": ">=", ">": "<", ">=": "<="}[mm.group(2)]
            atoms.append(("inline", ("draw", int(mm.group(3)), flip, mm.group(1)))); continue
        mm = re.fullmatch(r"(\w+)\s*(<=|>=|<|>|==)\s*(.+)", c)
        if mm and mm.group(1) in rvars:
            atoms.append(("var", mm.group(1), mm.group(2), mm.group(3))); continue
        other = True
    return atoms, other

def stmt_chance(stmt, env, rvars, npcid):
    """probability that the statement runs given the random gates above it; (Fraction | None, reason)."""
    nodes, n = [], stmt.parent
    while n is not None and n.parent is not None:
        nodes.append(n); n = n.parent
    nodes.reverse()
    p = Fraction(1)
    for node in nodes:
        chain = chain_of(node)
        per = [rand_atoms(c.header, env, rvars) for c in chain]
        mine = per[-1]
        if not any(a for a, _ in per):
            continue
        vars_in = {a[1] for atoms, _ in per for a in atoms if a[0] == "var"}
        if len(vars_in) > 1 or (vars_in and any(a[0] == "inline" for atoms, _ in per for a in atoms)):
            return None, "mixed random draws in an else-if chain"
        if vars_in:
            v = next(iter(vars_in)); N = rvars[v]
            def sat(k, d):
                for a in per[k][0]:
                    if a[0] == "var":
                        b = env.ev(a[3], NPCID=npcid)
                        if num(b) is None or not CMP[a[2]](d, b):
                            return False
                return True
            if any(per[k][1] for k in range(len(chain))):
                return None, "else-if chain mixes the draw with other conditions"
            k = len(chain) - 1
            cnt = sum(1 for d in range(N) if sat(k, d) and not any(sat(j, d) for j in range(k)))
            p *= Fraction(cnt, N); continue
        # independent inline draws
        fail = ["random threshold is not a number"]
        def own(k):
            q = Fraction(1)
            for a in per[k][0]:
                if isinstance(a[1], Fraction):
                    q *= a[1]
                else:
                    _, N, op, rhs = a[1]
                    b = env.ev(rhs, NPCID=npcid)
                    if num(b) is None:
                        if "getQuestItemsCount" in rhs:
                            fail[0] = "drop chance depends on how many of an item the player holds"
                        return None
                    q *= Fraction(sum(1 for d in range(N) if CMP[op](d, b)), N)
            return q
        q = own(len(chain) - 1)
        if q is None:
            return None, fail[0]
        for j in range(len(chain) - 1):
            if per[j][0] and per[j][1]:
                return None, "else branch of a gate that also tests something else"
            if per[j][0]:
                qj = own(j)
                if qj is None:
                    return None, fail[0]
                q *= (1 - qj)
        p *= q
    return p, ""

# ----------------------------------------------------------------------------- walking a method

ACTIONS = ("giveItems", "rewardItems", "takeItems", "giveAdena", "addExpAndSp", "setCond", "exitQuest", "startQuest", "addSpawn", "startQuestTimer",
           "giveItemRandomly", "addRadar", "castSkill", "playSound")

class Act:
    def __init__(self, stmt, ctx, kind, args, chain_stmts):
        self.stmt, self.ctx, self.kind, self.args = stmt, ctx, kind, args

def peel(text):
    """`if (x) call();` and `else call();` without braces: (extra headers, statement)."""
    heads = []
    while True:
        m = re.match(r"(else\s+)?if\s*\(", text)
        if m:
            e = match_close(text, m.end() - 1, "(", ")")
            heads.append(("else " if m.group(1) else "") + "if " + text[m.end() - 1:e + 1]); text = text[e + 1:].strip(); continue
        if text.startswith("else "):
            heads.append("else"); text = text[5:].strip(); continue
        return heads, text

def guard_header(node):
    """`if (st == null || !st.isCond(1)) { return; }`: what must hold for the code after it, as a positive if-header (or None)."""
    h = node.header.strip()
    m = re.match(r"if\s*(\(.*\))\s*$", h, re.S)
    if not m or not node.items or not all(isinstance(x, Stmt) and re.match(r"return\b", x.text) for x in node.items):
        return None
    pos = []
    for d in split_top(unparen(m.group(1)), "||"):
        d = unparen(d)
        if d.startswith("!"):
            pos.append(unparen(d[1:]))
        elif "!=" in d:
            pos.append(d.replace("!=", "=="))
    return "if (" + " && ".join(pos) + ")" if pos else None

def walk(node, env, rvars, out, guards=(), bound=None, prefix=(), lm=None, depth=0):
    bound = dict(bound or {})
    guards = list(guards)
    for it in node.items:
        if isinstance(it, Node):
            g = guard_header(it)
            if g:
                guards.append(g)
                continue
            walk(it, env, rvars, out, guards, bound, prefix, lm, depth)
            continue
        heads, text = peel(it.text)
        m = re.match(r"(\w+)\s*(?:\.\s*(\w+))?\s*\(", text) or re.match(r"(?:\w+\s*=\s*)?(?:\w+\.)?(\w+)\s*\(", text)
        name = None
        mm = re.search(r"(?<![\w])(?:\w+\.)?(" + "|".join(ACTIONS) + r")\s*\(", text)
        if mm and (text.startswith(mm.group(0)) or re.match(r"(?:final\s+\w+\s+\w+\s*=\s*)?(?:\w+\.)?" + mm.group(1), text) or "for (" in text):
            name = mm.group(1)
        chain = []
        n = it.parent
        while n is not None and n.parent is not None:
            chain.append(n); n = n.parent
        chain.reverse()
        if not name:  # a call to a helper method of the same class: read its body here, under the headers of the call
            hm = re.match(r"(?:\w+\s*=\s*)?(\w+)\s*\(", text)
            if lm and hm and hm.group(1) in lm and depth < 2 and hm.group(1) not in ("onKill", "onTalk", "onEvent"):
                pre = list(prefix) + chain + [Node(h, it.parent) for h in list(guards) + heads]
                walk(parse_block(lm[hm.group(1)]), env, rvars, out, (), bound, pre, lm, depth + 1)
            continue
        ctx = Ctx(); b2 = dict(bound)
        for nd in list(prefix) + chain:
            header_ctx(nd, env, ctx, b2)
        for hh in list(guards) + heads:
            fake = Node(hh, it.parent); header_ctx(fake, env, ctx, b2)
        if text.startswith("for ("):
            fake = Node(text[:match_close(text, text.index("("), "(", ")") + 1], it.parent); header_ctx(fake, env, ctx, b2)
        e = None
        args = []
        for a in call_args(text, name):
            args = a; break
        a = Act(it, ctx, name, args, None); a.chain = chain; a.text = text
        out.append(a)

def node_pairs(src, env, name):
    """(npc, cond) pairs a method's headers talk about, even when no statement sits below them."""
    body = methods(src).get(name)
    out = {}
    if body is None:
        return out
    def visit(node, ctx_chain):
        for it in node.items:
            if isinstance(it, Node):
                ctx = Ctx(); b = {}
                for nd in ctx_chain + [it]:
                    header_ctx(nd, env, ctx, b)
                if ctx.npcs and ctx.conds:
                    for n in ctx.npcs:
                        out.setdefault(n, set()).update(ctx.conds)
                visit(it, ctx_chain + [it])
    visit(parse_block(body), [])
    return out

def method_acts(src, env, name):
    ms = methods(src)
    body = ms.get(name)
    if body is None:
        return [], {}
    root = parse_block(body)
    rvars = {m.group(1): int(m.group(2)) for m in re.finditer(r"int\s+(\w+)\s*=\s*getRandom\(\s*(\d+)\s*\)\s*;", body)}
    env.counters = {m.group(1) for m in re.finditer(r"int\s+(\w+)\s*=\s*\w+\.getInt\(", body)}
    out = []
    walk(root, env, rvars, out, lm=ms)
    return out, rvars

# ----------------------------------------------------------------------------- data: names, items, spawns

def load_names(pattern, tag):
    d = {}
    for f in glob.glob(os.path.join(DATA, pattern)):
        for n in ET.parse(f).getroot().iter(tag):
            d[int(n.get("id"))] = (n.get("name") or "", n.get("type") or "")
    return d

NPC_INFO = load_names("stats/npcs/*.xml", "npc")
ITEM_INFO = load_names("stats/items/*.xml", "item")

def load_spawns():
    sp = {}
    for f in sorted(glob.glob(os.path.join(DATA, "spawns", "**", "*.xml"), recursive=True)):
        rel = os.path.relpath(f, os.path.join(DATA, "spawns"))[:-4]
        root = ET.parse(f).getroot()
        if root.get("enabled") == "false":
            continue
        for s in root.iter("spawn"):
            nodes = [(int(n.get("x")), int(n.get("y")), int(n.get("z") or n.get("minZ") or 0)) for n in s.iter("node")]
            c = (sum(n[0] for n in nodes) // len(nodes), sum(n[1] for n in nodes) // len(nodes), sum(n[2] for n in nodes) // len(nodes)) if nodes else None
            for n in s.findall("npc"):
                i = int(n.get("id")); grp = rel + ("/" + s.get("name") if s.get("name") and s.get("name") != os.path.basename(rel) else "")
                if n.get("x") is not None:
                    sp.setdefault(i, []).append((grp, 1, int(n.get("x")), int(n.get("y")), int(n.get("z"))))
                elif c:
                    sp.setdefault(i, []).append((grp, int(n.get("count") or 1), c[0], c[1], c[2]))
    return sp

SPAWNS = load_spawns()

def npc_spawn_text(i, cap=8):
    s = SPAWNS.get(i, [])
    t = ";".join(f"{g}@{x},{y},{z}" + (f"x{n}" if n > 1 else "") for g, n, x, y, z in s[:cap])
    return t + (f";(+{len(s) - cap} more)" if len(s) > cap else "")

def mon_spawn_text(i):
    s = SPAWNS.get(i, [])
    if not s:
        return f"{i}:0"
    by = {}
    for g, n, x, y, z in s:
        e = by.setdefault(g, [0, 0, 0, 0, 0]); e[0] += n; e[1] += x * n; e[2] += y * n; e[3] += z * n
    top = sorted(by.items(), key=lambda kv: -kv[1][0])[:4]
    tot = sum(v[0] for v in by.values())
    return f"{i}:{tot}[" + "|".join(f"{g}:{v[0]}@{v[1] // v[0]},{v[2] // v[0]},{v[3] // v[0]}" for g, v in top) + "]"

_REFS = {}
def script_refs(i):
    """other (non-quest) scripts that mention an id: they may place the NPC themselves."""
    if not _REFS:
        want = set(NPC_INFO)
        for f in sorted(glob.glob(os.path.join(SCRIPTS, "**", "*.java"), recursive=True)):
            rel = os.path.relpath(f, SCRIPTS)
            if rel.startswith("quests") or rel.startswith("village_master"):
                continue
            for m in set(re.findall(r"\b\d{4,6}\b", open(f, encoding="utf-8", errors="replace").read())):
                if int(m) in want:
                    _REFS.setdefault(int(m), []).append(rel)
        _REFS[-1] = []
    return _REFS.get(i, [])

def where_placed(i, spawned_by_quest):
    if i in spawned_by_quest:
        return " (spawned by the quest script)"
    r = script_refs(i)
    return f" (mentioned in script {r[0]})" if r else " (no spawn anywhere in the datapack)"

def item_name(i):
    return ITEM_INFO.get(i, ("?", ""))[0]

def npc_name(i):
    return NPC_INFO.get(i, ("?", ""))[0]

# ----------------------------------------------------------------------------- class masters

def class_names():
    src = open(os.path.join(GAME, "java/org/l2jmobius/gameserver/model/actor/enums/player/PlayerClass.java"), encoding="utf-8").read()
    return {int(m.group(2)): m.group(1) for m in re.finditer(r"^\s*([A-Z_0-9]+)\((\d+),", src, re.M)}

CLASS = class_names()

def read_masters():
    """[(tier, new_class, from_class, [mark items], master script)] from the Change1/Change2 scripts."""
    rows = []
    for f in sorted(glob.glob(os.path.join(MASTERS, "*Change[12]", "*.java"))):
        name = os.path.basename(f)[:-5]
        tier = int(name[-1])
        src = strip_comments(open(f, encoding="utf-8").read()); env = Env(src)
        tbl = env.v.get("CLASSES")
        if isinstance(tbl, list) and tbl and isinstance(tbl[0], list):  # table style (DarkElf)
            for r in tbl:
                rows.append((tier, r[0], r[1], [x for x in r[6:] if isinstance(x, int)], name))
            continue
        for m in re.finditer(r"\(classId\s*==\s*(\w+)\)\s*&&\s*\(player\.getPlayerClass\(\)\s*==\s*PlayerClass\.(\w+)\)", src):
            e = src.find("else if ((classId", m.end()); e = len(src) if e < 0 else e
            seg = src[m.end():e]
            tk = call_args(seg, "takeItems")
            if not tk:
                continue
            a = tk[0][1:]
            items = [num(env.ev(x)) for x in a if num(env.ev(x)) not in (None, -1)]
            frm = next((k for k, v in CLASS.items() if v == m.group(2)), None)
            rows.append((tier, num(env.ev(m.group(1))), frm, items, name))
    return rows

# ----------------------------------------------------------------------------- one quest

def quest_dirs():
    return {int(re.match(r"Q(\d+)_", os.path.basename(d)).group(1)): d for d in glob.glob(os.path.join(QUESTS, "Q*_*")) if os.path.isdir(d)}

def read_quest_src(d):
    f = os.path.join(d, os.path.basename(d) + ".java")
    return strip_comments(open(f, encoding="utf-8").read())

def reg_ids(src, env, fn):
    out = []
    for a in call_args(src, fn):
        for x in a:
            v = env.ev(x)
            if isinstance(v, list):
                out.extend(v)
            elif num(v) is not None:
                out.append(v)
    return out

class Row(dict):
    pass

COLS = ["quest_id", "quest_name", "tier", "classes", "mark_items", "step", "seq", "kind", "npc_id", "npc_name", "npc_spawns", "event", "monster_ids",
        "monster_names", "monster_spawns", "item_id", "item_name", "need_count", "chance", "count_rule", "gives", "takes", "next_step", "reward_items",
        "reward_exp", "reward_sp", "req_level", "requires", "modelable", "reason", "quest_fallback", "chance_src", "notes",
        "run", "timer_reason", "spawn_at", "equip_item", "ground", "task", "quest_run", "quest_timer_reason", "gives_by_class", "sp_per_item", "drop_pool"]

def dec(fr):
    if fr is None:
        return ""
    s = f"{float(fr):.6f}".rstrip("0").rstrip(".")
    return s or "0"

def item_arg(args, env, k=1, **extra):
    return num(env.ev(args[k], **extra)) if len(args) > k else None

def count_text(expr, env, **extra):
    if expr is None:
        return ""
    v = env.ev(expr, **extra)
    if num(v) is not None:
        return str(v)
    m = re.fullmatch(r"getRandom\(\s*(.+?)\s*,\s*(.+?)\s*\)", expr.strip())
    if m:
        a, b = env.ev(m.group(1)), env.ev(m.group(2))
        if num(a) is not None and num(b) is not None:
            return f"{a}..{b}"
    m = re.fullmatch(r"getRandom\(\s*(.+?)\s*\)", expr.strip())
    if m and num(env.ev(m.group(1))) is not None:
        return f"0..{env.ev(m.group(1)) - 1}"
    return "expr:" + expr.strip()

def build_quest(qid, d, tier, classes, marks, saga=None):
    global CMAX
    src = read_quest_src(d)
    CMAX = max([int(x) for x in re.findall(r"setCond\(\s*(\d+)", src)] + [20]) + 1
    if saga:  # saga: the shared engine file + this saga's arrays
        base = strip_comments(open(os.path.join(QUESTS, "AbstractSagaQuest.java"), encoding="utf-8").read())
        env = Env(src + "\n" + base)
        code = base
    else:
        env = Env(src); code = src
    m = re.search(r"super\(\s*(\d+)\s*,\s*\"(.*?)\"", src)
    qname = m.group(2) if m else os.path.basename(d)
    starts = reg_ids(src + (code if saga else ""), env, "addStartNpc")
    kill_ids = set(reg_ids(src, env, "addKillId")) | (set(reg_ids(code, env, "addKillId")) if saga else set())
    attack_ids = set(reg_ids(src, env, "addAttackId"))
    spawned = set()
    for a in call_args(code, "addSpawn"):
        v = num(env.ev(a[0]))
        if v:
            spawned.add(v)
    has_timer = "startQuestTimer" in code
    tokens = [t for t in ("addMoveToLocation", "Intention", "setIntention", "getAI()", "addRadar") if t in code and t != "addRadar"]
    acts = {}
    for mname in ("onEvent", "onTalk", "onKill", "onAttack", "onDeath", "onFirstTalk", "onSkillSee", "onAdvEvent"):
        a, rv = method_acts(code, env, mname)
        acts[mname] = (a, rv)
    rows = []
    notes_q = []
    if "onAttack" in methods(code) and not saga:
        notes_q.append("onAttack handler")
    if "onDeath" in methods(code):
        notes_q.append("onDeath handler")

    # ---- talk / event / deliver records, grouped by (method, npc, event, cond, block)
    groups = {}
    talk_ids = set(reg_ids(code, env, "addTalkId")) | set(starts)
    for mname in ("onEvent", "onTalk", "onFirstTalk"):
        for a in acts[mname][0]:
            if a.kind in ("playSound", "addRadar", "castSkill"):
                continue
            ev = next(iter(a.ctx.events)) if a.ctx.events and len(a.ctx.events) == 1 else None
            npcs = a.ctx.npcs
            if mname == "onEvent" and a.ctx.events and not npcs:
                npcs = set()
                for e1 in a.ctx.events:
                    pm = re.match(r"(\d+)-(\d+)$", e1) if saga else None
                    if pm and isinstance(env.v.get("_npc"), list):  # saga events are "<npc index>-<n>"
                        k = int(pm.group(1))
                        if k < len(env.v["_npc"]):
                            npcs.add(env.v["_npc"][k])
                        continue
                    pm = re.match(r"(\d{4,5})[-_]", e1)
                    if pm:
                        npcs.add(int(pm.group(1)))
                npcs = npcs or None
            if saga and mname == "onEvent" and ev and re.match(r"(\d+)-\d+$", ev) and isinstance(env.v.get("_npc"), list):
                k = int(ev.split("-")[0]); npcs = {env.v["_npc"][k]} if k < len(env.v["_npc"]) else npcs
            if not npcs and mname == "onTalk" and len(talk_ids) == 1:
                npcs = set(talk_ids)
            if not npcs and a.kind == "startQuest" and starts:
                npcs = set(starts)
            key = (mname, tuple(sorted(npcs)) if npcs else None, ev, tuple(sorted(a.ctx.conds)) if a.ctx.conds is not None else None, id(a.stmt.parent))
            groups.setdefault(key, []).append(a)
    talk_conds = node_pairs(code, env, "onTalk")  # npc -> conds it is talked to in
    # saga: onTalk lists npcs by condition even without an action; add every (npc, cond) seen in headers
    if saga:
        for a in acts["onTalk"][0]:
            pass
    seq = {}
    trans = []
    for key, lst in groups.items():
        mname, npcs, ev, conds, _ = key
        kinds = [a.kind for a in lst]
        if not any(k in kinds for k in ("setCond", "exitQuest", "startQuest", "giveItems", "takeItems", "rewardItems", "addExpAndSp", "giveAdena", "addSpawn", "giveItemRandomly")):
            continue
        gives, takes, rewards, exp, sp, spx, nxt, exits, notes, flags = [], [], [], None, None, None, [], False, [], []
        req_has, req_lacks = [], []
        rvars_m = acts[mname][1]
        starts_q = False; spawns_here = []
        for a in lst:
            ar = a.args
            req_has += a.ctx.has; req_lacks += a.ctx.lacks
            if a.kind in ("giveItems", "rewardItems", "giveAdena") and (len(ar) >= 3 or (a.kind == "giveAdena" and ar)):
                pr, why = stmt_chance(a.stmt, env, rvars_m, 0)
                if why:
                    notes.append("reward chance not derived: " + why)
                if a.kind == "giveAdena":
                    gives.append((ADENA, count_text(ar[1], env) if len(ar) > 1 else "?", pr))
                else:
                    gives.append((num(env.ev(ar[1])), count_text(ar[2], env), pr))
            elif a.kind == "takeItems" and len(ar) >= 3:
                it = num(env.ev(ar[1])); takes.append((it, count_text(ar[2], env)))
            elif a.kind == "addExpAndSp" and len(ar) >= 3:
                exp, sp = env.ev(ar[1]), env.ev(ar[2])
                spx = ar[2]
            elif a.kind == "setCond" and ar:
                v = num(env.ev(ar[0]))
                if v is not None:
                    nxt.append(v)
            elif a.kind == "exitQuest":
                exits = True
            elif a.kind == "startQuest":
                starts_q = True
            elif a.kind == "addSpawn" and ar:
                v = num(env.ev(ar[0])); spawns_here.append(v)
                flags.append("spawns " + (f"{v} {npc_name(v)}" if v else "an NPC/monster") + " on event")
            elif a.kind == "startQuestTimer":
                flags.append("starts a quest timer")
            for fl in a.ctx.flags:
                flags.append(fl)
            notes += a.ctx.notes
        lvl = None
        for a in lst:
            if a.ctx.level:
                lvl = a.ctx.level
        trans.append(dict(has=sorted(set(req_has)), lacks=sorted(set(req_lacks)), m=mname, npcs=npcs, ev=ev, conds=conds, gives=gives, takes=takes, exp=exp, sp=sp, spx=spx, nxt=nxt, exits=exits, starts=starts_q,
                          flags=flags, notes=notes, lvl=lvl, spawns=spawns_here, block=key[4]))
    # from-cond for events without a cond: highest cond < to-cond where the npc is talked to (the script offers the link there)
    for t in trans:
        if t["conds"] is None:
            if t["starts"] and not t["nxt"]:
                t["conds"] = (0,); t["nxt"] = [1]
            elif t["m"] == "onEvent" and t["npcs"] and t["nxt"]:
                best = None
                for n in t["npcs"]:
                    c = [x for x in talk_conds.get(n, ()) if x < min(t["nxt"])]
                    if c:
                        best = max(c) if best is None else max(best, max(c))
                t["conds"] = (best,) if best is not None else None
                if best is not None:
                    t["notes"].append("from-cond inferred from where the NPC is talked to")
            elif t["starts"]:
                t["conds"] = (0,)
                if not t["nxt"]:
                    t["nxt"] = [1]
        elif t["starts"] and not t["nxt"]:
            t["nxt"] = [1]
    for t in trans:
        cs = sorted(t["conds"]) if t["conds"] is not None else []
        if t["m"] == "onTalk" and not cs and not t["npcs"]:
            continue
        kind = "other"
        if t["npcs"]:
            kind = "deliver" if t["takes"] else "talk"
        if len(cs) > 1:
            t["notes"].append("same action in conds " + ",".join(map(str, cs)))
        rows.append(dict(kind=kind, step=(cs[0] if cs else None), t=t))
    # ---- kill records: one per (monster set, cond, item given)
    kills = []
    for a in acts["onKill"][0]:
        if a.kind not in ("giveItems", "rewardItems", "giveItemRandomly", "setCond", "addSpawn", "exitQuest", "startQuestTimer", "takeItems"):
            continue
        kills.append((a, tuple(sorted(a.ctx.conds)) if a.ctx.conds is not None else None))
    return dict(qid=qid, name=qname, env=env, rows=rows, kills=kills, starts=starts, kill_ids=kill_ids, spawned=spawned, has_timer=has_timer,
                tokens=tokens, notes=notes_q, acts=acts, kill_code=methods(code).get("onKill", ""), attack_code=methods(code).get("onAttack", ""),
                var_flow=("progress is kept in quest variables, not cond" if len(re.findall(r"st\.set\(", code)) > len(re.findall(r"setCond\(", code)) else ("flow follows held items, the script has no cond numbers" if not re.search(r"setCond\(", code) else "")), saga=saga, attack_ids=attack_ids, code=code)

# ----------------------------------------------------------------------------- rows

def fmt_items(lst):
    out = []
    for x in lst:
        if x[0] is None:
            continue
        t = f"{x[0]}:{x[1]}"
        if len(x) > 2 and x[2] is not None and x[2] != 1:
            t += "@" + dec(x[2])
        out.append(t)
    return ";".join(out)

def sp_per_item(expr, code, env):
    """An SP reward of the form `base + (per * (n - free))` where n is a local sum of getQuestItemsCount calls (Q402: 1500 + 1920 * (coins - 3)), as
    base:per:free:item;item;.. ; blank for any other expression."""
    m = re.fullmatch(r"(\w+)\s*\+\s*\(\s*(\w+)\s*\*\s*\(\s*(\w+)\s*-\s*(\w+)\s*\)\s*\)", (expr or "").strip())
    d = m and re.search(r"\bint\s+" + m.group(3) + r"\s*=\s*([^;]+);", code)
    if not d:
        return ""
    base, per, free = (num(env.ev(m.group(i))) for i in (1, 2, 4))
    items = [num(env.ev(x)) for x in re.findall(r"getQuestItemsCount\(\s*\w+\s*,\s*(\w+)\s*\)", d.group(1))]
    return "" if None in (base, per, free) or not items or None in items else f"{base}:{per}:{free}:" + ";".join(map(str, items))

def emit_quest(q, tier, classes, marks):
    env = q["env"]; out = []
    base = dict(quest_id=q["qid"], quest_name=q["name"], tier=tier, classes=";".join(classes), mark_items=";".join(map(str, marks)))
    seqn = {}
    def add(step, **kw):
        s = dict(base); s["step"] = "" if step is None else step
        seqn[step] = seqn.get(step, 0) + 1; s["seq"] = seqn[step]
        s.update(kw); out.append(s); return s
    # talk-type rows
    for r in sorted(q["rows"], key=lambda r: (-1 if r["step"] is None else r["step"], r["t"]["m"])):
        t = r["t"]
        npc = sorted(t["npcs"]) if t["npcs"] else []
        reasons, notes = [], list(dict.fromkeys(t["notes"]))
        modelable = "yes"
        for fl in dict.fromkeys(t["flags"]):
            reasons.append(fl)
        for n in npc:
            if not SPAWNS.get(n):
                reasons.append(f"NPC {n} {npc_name(n)} has no spawn in the spawn data" + where_placed(n, q["spawned"]))
        if r["kind"] == "other":
            reasons.append("no NPC could be tied to this action")
        rew_items = fmt_items(t["gives"]) if t["exits"] else ""
        step = r["step"]
        row = add(step, kind=r["kind"], npc_id=";".join(map(str, npc)), npc_name=";".join(npc_name(n) for n in npc),
                  npc_spawns=" || ".join(npc_spawn_text(n) for n in npc), event=t["ev"] or ("talk" if t["m"] != "onEvent" else ""),
                  gives="" if t["exits"] else fmt_items(t["gives"]), takes=fmt_items(t["takes"]),
                  next_step=("done" if t["exits"] else ";".join(map(str, dict.fromkeys(t["nxt"])))),
                  requires=";".join([f"has {i}" for i in t["has"]] + [f"lacks {i}" for i in t["lacks"]]), reward_items=rew_items, reward_exp=("" if t["exp"] is None else t["exp"]), reward_sp=("" if t["sp"] is None else t["sp"]), sp_per_item=("" if t["sp"] is not None else sp_per_item(t["spx"], q["code"], env)),
                  req_level=(f"{t['lvl'][0]}{t['lvl'][1]}" if t["lvl"] and step == 0 else ""), notes="; ".join(notes))
        row["modelable"] = "no" if reasons else "yes"; row["reason"] = "; ".join(dict.fromkeys(reasons))
        if any("expr:" in str(g[1]) for g in t["gives"]):
            row["notes"] = (row["notes"] + "; " if row["notes"] else "") + "a count is a script expression (see gives)"
    lv = re.search(r"getLevel\(\)\s*<\s*(\w+)", q["code"])
    if lv and num(env.ev(lv.group(1))) is not None:
        for o in out:
            if o["step"] == 0:
                o["req_level"] = ">=" + str(num(env.ev(lv.group(1)))); o["notes"] = (o["notes"] + "; " if o["notes"] else "") + "req_level = first level check in the script"
                break
    # kill rows
    kmap = {}
    for a, c in q["kills"]:
        mons = sorted(a.ctx.npcs) if a.ctx.npcs else (sorted(q["kill_ids"]) or None)
        kmap.setdefault((tuple(mons) if mons else None, c), []).append(a)
    rv = q["acts"]["onKill"][1]
    for (mons, cs), lst in sorted(kmap.items(), key=lambda kv: (-1 if not kv[0][1] else kv[0][1][0], str(kv[0][0]))):
        c = cs[0] if cs else None
        nxt = sorted({num(env.ev(a.args[0])) for a in lst if a.kind == "setCond" and a.args} - {None})
        sp_here = [a for a in lst if a.kind == "addSpawn"]
        timers = [a for a in lst if a.kind == "startQuestTimer"]
        gives = [a for a in lst if a.kind in ("giveItems", "rewardItems", "giveItemRandomly")]
        takes = [a for a in lst if a.kind == "takeItems"]
        exits = any(a.kind == "exitQuest" for a in lst)
        if not mons:
            mons_list = None
        else:
            mons_list = list(mons)
        flags = []
        for a in lst:
            flags += a.ctx.flags
        flags = [f for f in flags if not (f.startswith("spoil/script value") and "isScriptValue" in f and "setScriptValue" in q["kill_code"])]
        flags = list(dict.fromkeys(flags))
        shared_notes = list(dict.fromkeys(n for a in lst for n in a.ctx.notes))
        sp_notes = []
        for a in sp_here:
            v = num(env.ev(a.args[0])) if a.args else None
            sp_notes.append("spawns " + (f"{v} {npc_name(v)}" if v else "an NPC/monster") + " on kill")
        if timers:
            sp_notes.append("starts a quest timer")
        shared_notes += sp_notes
        base_reasons = list(flags)
        item_rows = []
        def random_args(g):
            """giveItemRandomly(player, [npc,] item, min, [max,] limit, chance, sound) -> (item, count text, limit, chance) or None."""
            a = g.args; k = 2 if len(a) >= 7 else 1
            try:
                if len(a) == 8:
                    it, lo, hi, lim, ch = a[2], a[3], a[4], a[5], a[6]
                elif len(a) == 7:
                    it, lo, hi, lim, ch = a[2], a[3], a[3], a[4], a[5]
                elif len(a) == 6:
                    it, lo, hi, lim, ch = a[1], a[2], a[2], a[3], a[4]
                else:
                    return None
            except IndexError:
                return None
            vals = [env.ev(x) for x in (it, lo, hi, lim, ch)]
            if any(v is None for v in vals):
                return dict(item=num(vals[0]), why="giveItemRandomly amount/limit/chance is not a literal (" + ",".join(x.strip() for x in (lo, lim, ch)) + ")")
            cnt = str(vals[1]) if vals[1] == vals[2] else f"{vals[1]}..{vals[2]}"
            return dict(item=vals[0], cnt=cnt, limit=vals[3], chance=Fraction(str(vals[4])).limit_denominator(10 ** 6), why="")
        def need_for(item):
            n = 0
            for a in lst:
                n = max(n, a.ctx.needs.get(item, 0))
            return n
        def row_for(item, g=None):
            per_chance = {}
            monsters = mons_list or [None]
            ra = random_args(g) if g is not None and g.kind == "giveItemRandomly" else None
            for mid in monsters:
                if g is not None:
                    ch, why = stmt_chance(g.stmt, env, rv, mid if mid is not None else 0)
                    if ra and not ra["why"] and ch is not None:
                        ch = ch * ra["chance"]
                else:
                    ch, why = Fraction(1), ""
                per_chance.setdefault((ch, why), []).append(mid)
            for (ch, why), ms in per_chance.items():
                notes = list(shared_notes)
                reasons = list(base_reasons)
                usable = []
                for mid in ms:
                    if mid is None:
                        continue
                    nm, ty = NPC_INFO.get(mid, ("?", ""))
                    if ty in ("RaidBoss", "GrandBoss"):
                        notes.append(f"raid boss {mid} {nm} cannot be farmed")
                    elif not SPAWNS.get(mid):
                        notes.append(f"monster {mid} {nm} has no spawn" + where_placed(mid, q["spawned"]))
                    else:
                        usable.append(mid)
                scripted = [m for m in ms if m in q["attack_ids"]]
                if scripted and re.search(r"\b(set|setCond|giveItems|startQuestTimer|doDie|takeItems)\(", q["attack_code"]):
                    reasons.append("onAttack handler changes quest state for monster(s) " + ",".join(map(str, scripted)))
                elif scripted and "addSpawn(" in q["attack_code"]:
                    notes.append("onAttack may spawn extra monsters around monster(s) " + ",".join(map(str, scripted)))
                if any(m is not None for m in ms) and not usable:
                    reasons.append("no monster of this step can be farmed (" + "; ".join(n for n in notes if n.startswith(("raid boss", "monster "))) + ")")
                bad = why
                if why:
                    notes.append("chance not derived: " + why)
                cnt = ""
                need = None
                if g is not None:
                    if ra:
                        cnt = ra.get("cnt", ""); need = ra.get("limit") or None
                        bad = bad or ra["why"]
                    elif len(g.args) >= 3:
                        cnt = count_text(g.args[2], env, NPCID=(ms[0] or 0))
                    if g.text.startswith("for ("):
                        cnt = "loop: " + g.text[:90]; bad = bad or "count comes from a for loop"
                    if item is not None and not ra:
                        need = need_for(item) or None
                    for a2 in lst:
                        if a2.ctx.counter:
                            need = need or a2.ctx.counter[1]
                            notes.append(f"kill counter '{a2.ctx.counter[0]}': the item comes with kill number {a2.ctx.counter[1]}")
                            break
                    if cnt.startswith("expr:"):
                        bad = bad or "count is a script expression"
                    if re.search(r"\bcount\b", g.text) and not cnt.isdigit() and not ra:
                        pass
                chance_src = ""
                if g is not None:
                    gs = []
                    for nd in g.chain:
                        gs += [x for x in re.findall(r"getRandom\w*\([^)]*\)[^&|)]*", nd.header)]
                    chance_src = " ; ".join(gs)
                req = ([f"has {i}" for i in dict.fromkeys(g.ctx.has)] + [f"lacks {i}" for i in dict.fromkeys(g.ctx.lacks)]) if g is not None else []
                row = dict(requires=";".join(req), kind="unparsed" if bad else "hunt", item_id=("" if item is None else item), item_name=("" if item is None else item_name(item)),
                           need_count=("" if not need else need), chance=("" if (why or ch is None) else dec(ch)), count_rule=cnt, chance_src=chance_src,
                           monster_ids=";".join(str(x) for x in ms if x is not None), monster_names=";".join(npc_name(x) for x in ms if x is not None),
                           monster_spawns=" || ".join(mon_spawn_text(x) for x in ms if x is not None), next_step=";".join(map(str, nxt)),
                           notes="; ".join(dict.fromkeys(notes)), _reasons=reasons, _unparsed=bad)
                if exits:
                    row["next_step"] = "done"
                if row["item_id"] != "" and not row["need_count"] and nxt and not bad:
                    row["need_count"] = 1  # the cond moves on at the first drop: no count threshold in the script
                item_rows.append(row)
        if gives:
            seen = set()
            for g in gives:
                if g.kind == "giveItemRandomly":
                    it = (random_args(g) or {}).get("item")
                else:
                    it = num(env.ev(g.args[1])) if len(g.args) > 1 else None
                key = (it, g.stmt.text)
                if key in seen:
                    continue
                seen.add(key)
                row_for(it, g)
        elif nxt or exits or ((sp_here or timers) and cs):
            row_for(None)
        for r in item_rows:
            reasons = list(r.pop("_reasons")); why = r.pop("_unparsed")
            if r["kind"] == "unparsed":
                reasons.append("unparsed: " + why)
            if r["item_id"] == "" and r["kind"] == "hunt":
                nt = "kill without a quest item (a counter or a single kill advances the quest)"
                r["notes"] = (r["notes"] + "; " if r["notes"] else "") + nt
                if any(re.search(r"\.set\(|getInt\(", a.text) for a in lst):
                    r["kind"] = "unparsed"; reasons.append("unparsed: kill counter kept in a quest variable")
            r["modelable"] = "no" if reasons else "yes"; r["reason"] = "; ".join(dict.fromkeys(reasons))
            if cs and len(cs) > 1:
                r["notes"] = (r["notes"] + "; " if r["notes"] else "") + "same action in conds " + ",".join(map(str, cs))
            add(c, **r)
    return out

# ----------------------------------------------------------------------------- phase 17B: what the runner walks

def poly_area(poly):
    return abs(sum(poly[i - 1][0] * poly[i][1] - poly[i][0] * poly[i - 1][1] for i in range(len(poly)))) / 2.0

def load_grounds():
    """Territory spawns (centre, area, monsters and their counts) and fixed-point spawns, from the same files as SPAWNS (build_fight_zones.py reads them alike)."""
    terr, fixed = [], {}
    for f in sorted(glob.glob(os.path.join(DATA, "spawns", "**", "*.xml"), recursive=True)):
        rel = os.path.relpath(f, os.path.join(DATA, "spawns"))[:-4]
        root = ET.parse(f).getroot()
        if root.get("enabled") == "false":
            continue
        for s in root.iter("spawn"):
            grp = rel + ("/" + s.get("name") if s.get("name") and s.get("name") != os.path.basename(rel) else "")
            polys = [[(float(n.get("x")), float(n.get("y")), int(n.get("z") or n.get("minZ") or 0)) for n in t.iter("node")] for t in s.iter("territory")]
            polys = [p for p in polys if len(p) >= 3]
            counts = {}
            for n in s.findall("npc"):
                i = int(n.get("id"))
                if n.get("x") is not None:
                    fixed.setdefault(i, []).append((grp, int(n.get("x")), int(n.get("y")), int(n.get("z"))))
                else:
                    counts[i] = counts.get(i, 0) + int(n.get("count") or 1)
            if polys and counts:
                nodes = [n for p in polys for n in p]
                terr.append(dict(grp=grp, cx=int(sum(n[0] for n in nodes) / len(nodes)), cy=int(sum(n[1] for n in nodes) / len(nodes)), cz=int(sum(n[2] for n in nodes) / len(nodes)),
                                 area=sum(poly_area([(a, b) for a, b, _ in p]) for p in polys), counts=counts))
    return terr, fixed

_GROUNDS = []
def grounds():
    if not _GROUNDS:
        _GROUNDS.append(load_grounds())
    return _GROUNDS[0]

def ground_text(kind, at, area, counts):
    """T:x,y,z:area:id=count;.. a territory the monsters scatter over | P:x,y,z:area:id=count;.. fixed spawns (area = the box around them, 0 = one point) | H:id=count;.. where the bot stands."""
    mons = ";".join(f"{i}={c}" for i, c in sorted(counts.items()))
    if kind in ("T", "P"):
        return f"{kind}:{at[0]},{at[1]},{at[2]}:{round(area)}:{mons}"
    return f"H:{mons}"

def spawn_points(q):
    """id -> where the quest script spawns it: 'x,y,z' for an addSpawn with coordinates, 'here' for addSpawn(id, npc|player ...), '?' otherwise."""
    out = {}
    env = q["env"]
    for a in call_args(q["code"], "addSpawn"):
        i = num(env.ev(a[0]))
        if not i:
            continue
        xyz = [num(env.ev(x)) for x in a[1:4]]
        if len(a) >= 4 and None not in xyz:
            out.setdefault(i, []).append(",".join(map(str, xyz)))
        elif len(a) >= 2 and re.fullmatch(r"(npc|player|killer|mob\d*|st\.getPlayer\(\))", a[1].strip()):
            out.setdefault(i, []).append("here")
        else:
            out.setdefault(i, []).append("?")
    return out

FRAG_START = r"(?:equip:|NPC \d|spawns |no monster|no NPC|starts a quest|party cond|spoil|pet/summon|onAttack|unparsed|raid boss)"

def reason_ok(frag, pts):
    """Whether one reason fragment of a row is something the runner covers: an equip check, or an NPC/monster the script spawns where it says."""
    if frag.startswith("equip:") or frag == "no NPC could be tied to this action":
        return True
    m = re.match(r"NPC (\d+) .* has no spawn in the spawn data \(spawned by the quest script\)$", frag)
    if m:
        return m.group(1) and int(m.group(1)) in pts and "?" not in pts[int(m.group(1))]
    m = re.match(r"spawns (\d+) .* on (?:event|kill)$", frag)
    if m:
        return int(m.group(1)) in pts and "?" not in pts[int(m.group(1))]
    m = re.match(r"no monster of this step can be farmed \((.*)\)$", frag, re.S)
    if m and not re.search(r"mentioned in script|no spawn anywhere|raid boss", frag):
        ids = [int(x) for x in re.findall(r"monster (\d+) ", frag)]
        return bool(ids) and all(i in pts and "?" not in pts[i] for i in ids)
    return False

def timer_text(frag):
    """`shortcut: <limit>, <when to upgrade>` for a reason the runner leaves on the flat timer."""
    f = frag
    rules = [(r"party", "needs a party, upgrade with party quest hunts (item 7)"),
             (r"pet/summon", "a pet or summon takes part (Q230 duels), upgrade with a pet duel model"),
             (r"quest variables", "progress is kept in quest variables, upgrade by reading the variable flow"),
             (r"held items|how many of an item", "drop chance depends on the items held, upgrade by tracking the held count"),
             (r"spoil|script value", "spoil/sweep or a flag set in onAttack is not in the sim, upgrade with spoil/sweep"),
             (r"onAttack", "the script reacts to hits, upgrade by reading the onAttack rules"),
             (r"timer", "the script runs a quest timer, upgrade by reading its timer events"),
             (r"Halisha", "the Halisha 700-mark chain (a party mini-game), upgrade with a party/mark model"),
             (r"mentioned in script|no spawn anywhere|no spawn", "an NPC or monster no spawn data places (another script moves it), upgrade by reading that script"),
             (r"raid boss", "a raid boss, upgrade with the raid party model"),
             (r"unparsed|mixes|not a literal", "the script's drop rule is not a literal the reader can derive, upgrade the reader"),
             (r"count is a script|loop", "a count from a script expression or loop, upgrade the reader")]
    for rx, text in rules:
        if re.search(rx, f, re.I):
            return "shortcut: " + text
    return "shortcut: " + f[:80] + ", upgrade when the runner reads it"

def runner_columns(rows, qinfo):
    """Fills the 17B columns of every row (see the module docstring)."""
    byq = {}
    for r in rows:
        byq.setdefault(r["quest_id"], []).append(r)
    for r in rows:
        for c in COLS:
            r.setdefault(c, "")
        for c in ("run", "timer_reason", "spawn_at", "equip_item", "ground", "task", "quest_run", "quest_timer_reason", "gives_by_class", "drop_pool"):
            r[c] = ""
    for qid, qrows in byq.items():
        q = qinfo[qid]
        env, pts = q["env"], spawn_points(q)
        equips = sorted({num(env.ev(x)) for x in re.findall(r"getPaperdollItemId\([^)]*\)\s*==\s*(\w+)", q["code"])} - {None})
        for r in qrows:
            ids = [int(x) for x in (str(r["monster_ids"]).split(";") + str(r["npc_id"]).split(";")) if x.isdigit()]
            r["spawn_at"] = ";".join(f"{i}@{'|'.join(pts[i])}" for i in ids if i in pts)
            frags = [f for f in re.split(r";\s+(?=" + FRAG_START + ")", r["reason"]) if f] if r["modelable"] == "no" else []
            notes = r["notes"]
            bad = [f for f in frags if not reason_ok(f, pts)]
            if r["kind"] == "unparsed":
                bad.append("unparsed: " + r["reason"])
            m = re.findall(r"equippedItemId == (\w+)", notes)
            if m:
                r["equip_item"] = ";".join(str(num(env.ev(x))) for x in m)
            elif any(f.startswith("equip:") for f in frags) and equips:
                r["equip_item"] = ";".join(map(str, equips))
            elif any(f.startswith("equip:") for f in frags):
                bad.append("equip: the item is not named in the script")
            if r["kind"] == "hunt" and re.search(r"cond:[^;]*\bcount\b", notes):
                bad.append("drop chance depends on how many of an item the player holds")
            r["run"] = "no" if bad else "yes"
            r["timer_reason"] = "; ".join(dict.fromkeys(timer_text(f) for f in bad))
            gc = re.findall(r"(\d+):expr:(DF_REWARD_\d+)\.get\(player\.getPlayerClass\(\)\.getId\(\)\)", r["gives"])
            if gc:
                core = open(os.path.join(GAME, "java/org/l2jmobius/gameserver/model/script/Quest.java"), encoding="utf-8").read()
                parts = []
                for item, mp in gc:
                    flag = re.search(r'getBoolean\("(secondClassChange\d+)"', q["code"])
                    table = re.findall(mp + r"\.put\((\d+),\s*(\d+)\)", core)
                    parts.append(f"{item}@{flag.group(1) if flag else ''}:" + "|".join(f"{c}={n}" for c, n in table))
                r["gives_by_class"] = ";".join(parts)
        # a kill that gives one random item of a range unless it is held: getRandom(A, B) in a kill handler
        pool = re.search(r"int\s+(\w+)\s*=\s*getRandom\(\s*(\w+)\s*,\s*(\w+)\s*\);\s*if\s*\(\s*!hasQuestItems\(\s*\w+\s*,\s*\1\s*\)\s*\)\s*\{\s*giveItems\(\s*\w+\s*,\s*\1\s*,\s*1\s*\)", q["code"])
        lo, hi = (num(env.ev(pool.group(2))), num(env.ev(pool.group(3)))) if pool else (None, None)
        if lo is not None and hi is not None:
            for r in qrows:
                if r["kind"] == "hunt" and r["item_id"] == "":
                    r["drop_pool"] = ";".join(map(str, range(lo, hi + 1)))
        # the quest as a whole
        sagas = q["saga"]
        reason = []
        if sagas:
            reason.append(timer_text("Halisha 700-mark chain"))
        elif q["var_flow"] == "progress is kept in quest variables, not cond":
            reason.append(timer_text("quest variables"))
        plan_rows = [] if reason else plan_quest(qrows)
        if not reason and not plan_rows:
            reason.append("shortcut: the step graph has no walkable path from the first talk to the reward, upgrade the planner")
        if not reason:
            assign_grounds(plan_rows, pts)
            # one row the runner cannot walk anywhere in the script keeps the whole quest on the timer: a hunt it skipped could be a step the main line needs
            reason += list(dict.fromkeys(r["timer_reason"] for r in qrows if r["run"] != "yes"))
        for r in qrows:
            r["quest_run"] = "no" if reason else "yes"
            r["quest_timer_reason"] = "; ".join(reason)
            if reason or r not in plan_rows:
                r["task"] = ""
                if reason:
                    r["ground"] = ""

def items_of(text):
    out = []
    for part in str(text).split(";"):
        if ":" in part:
            a, b = part.split(":", 1)
            if a.isdigit():
                out.append((int(a), int(b) if re.fullmatch(r"-?\d+", b) else None))
    return out

def plan_quest(qrows):
    """The rows the runner walks, in order, with r['task'] set (one number per visit, one per hunt ground); [] when no walkable path reaches the reward.
    A quest with cond numbers follows them from the start (cond 0, or the first talk that sets a cond) along the smallest next cond; the rows of a cond that lead on
    are its tasks, plus the rows of the same cond that make the items they need (a hand-in needs the item a sub-quest hunt gives). A quest without cond numbers
    does its starts, then its hunts, then its hand-ins. The row that ends the quest with the reward comes last.
    shortcut: branches are not chosen (the smallest next cond is the main line) and a hand-in's own item counts are not checked, upgrade with the branch rules."""
    rows = sorted(qrows, key=lambda r: (-1 if r["step"] == "" else int(r["step"]), int(r["seq"])))
    walk = [r for r in rows if r["kind"] in ("talk", "deliver", "hunt", "unparsed")]
    done = [r for r in walk if r["next_step"] == "done"]
    numbered = any(r["step"] != "" for r in rows)
    order = []
    def take(r):
        if r not in order:
            order.append(r)
    def producers(R, row, seen):
        for h in re.findall(r"has (\d+)", row["requires"]):
            for p in R:
                if p is row or p["next_step"] != "" or p in seen:
                    continue
                if int(h) in [i for i, _ in items_of(p["gives"])] or str(p["item_id"]) == h:
                    seen.append(p)
                    producers(R, p, seen)
                    take(p)
    if numbered:
        by = {}
        for r in walk:
            by.setdefault(-1 if r["step"] == "" else int(r["step"]), []).append(r)
        cur = 0
        if 0 not in by:
            starts = [r for r in by.get(-1, []) if r["next_step"].isdigit()]
            if not starts:
                return []
            for r in starts:
                take(r)
            cur = min(int(r["next_step"]) for r in starts)
        seen_steps = set()
        while cur not in seen_steps:
            if cur not in by:
                later = [k for k in by if k > cur]  # a cond set by a row the runner does not walk (a gap): go on with the next step that has rows
                if not later:
                    break
                cur = min(later)
            seen_steps.add(cur)
            R = by[cur]
            nums = sorted({int(n) for r in R for n in r["next_step"].split(";") if n.isdigit()})
            nxt = nums[0] if nums else None
            main = [r for r in R if (nxt is not None and str(nxt) in r["next_step"].split(";")) or (nxt is None and r["next_step"] == "done")]
            if nxt is None and not main:
                main = [r for r in R if r["next_step"] == ""]
            seen = []
            main.sort(key=lambda r: 2 if r["requires"] else (0 if r["kind"] in ("talk", "deliver") and not r["takes"] else 1))
            for r in main:
                producers(R, r, seen)
            vis = {}
            for r in main:
                key = (r["kind"] in ("talk", "deliver")) and r["npc_id"]
                if key and key in vis:
                    continue
                if key:
                    vis[key] = r
                take(r)
            if nxt is None:
                break
            cur = nxt
    else:
        starts = [r for r in walk if r["kind"] in ("talk", "deliver") and not r["requires"] and not r["takes"] and r["next_step"] != "done"]
        hunts = [r for r in walk if r["kind"] in ("hunt", "unparsed")]
        hands = [r for r in walk if r["kind"] in ("talk", "deliver") and r not in starts and r["next_step"] != "done"]
        for r in starts + hunts + hands:
            key = (r["npc_id"], r["gives"], r["takes"]) if r["kind"] in ("talk", "deliver") else None
            if key and any(key == (o["npc_id"], o["gives"], o["takes"]) for o in order):
                continue
            take(r)
    fin = [r for r in done if r not in order]
    reward = [r for r in done if r["reward_items"] or r["reward_exp"] not in ("", "0", 0)]
    if not any(r["next_step"] == "done" for r in order):
        pick = (reward or done or [None])[0]
        if pick is None:
            return []
        take(pick)
    elif fin and not [r for r in order if r["next_step"] == "done"]:
        take(fin[0])
    close_needs(order, walk)
    for r in order:
        r["task"] = ""
    return order

def close_needs(order, walk):
    """Puts in front of every row the rows that make the items it takes or needs held (Q402's hand-in takes the six coins, each made by a sub-quest of a mark, a
    hunt and a hand-in). The first row of the script that makes an item is the one walked.
    shortcut: an item with several makers gets the first in script order, upgrade with the branch rules."""
    def made(r):
        return {i for i, _ in items_of(r["gives"])} | ({int(r["item_id"])} if str(r["item_id"]).isdigit() else set()) | {int(x) for x in r["drop_pool"].split(";") if x}
    def need(r):
        return {i for i, _ in items_of(r["takes"])} | {int(x) for x in re.findall(r"has (\d+)", r["requires"])}
    i = 0
    while i < len(order):
        r = order[i]
        for item in sorted(need(r)):
            if item in made(r) or any(item in made(o) for o in order[:i]):
                continue
            maker = next((c for c in walk if c not in order and c["next_step"] != "done" and item in made(c)), None)
            if maker is not None:
                order.insert(i, maker)
                break
        else:
            i += 1

def assign_grounds(order, pts):
    """Numbers the tasks and picks, per item a hunt collects, the ground with the best expected yield (an earlier chosen ground that already holds the
    monsters is kept: one trip hunts what it can). shortcut: a hunt row not on a territory or fixed spawn gets no ground and the quest stays on the timer (set
    by the caller through run), upgrade by placing it."""
    terr, fixed = grounds()
    n = 0
    chosen = []
    groups = {}
    for r in order:
        if r["kind"] in ("hunt", "unparsed"):
            groups.setdefault(r["item_id"] if r["item_id"] != "" else f"k{id(r)}", []).append(r)
    placed = {}
    for r in order:
        if r["kind"] not in ("hunt", "unparsed"):
            n += 1
            r["task"] = n
            continue
        key = r["item_id"] if r["item_id"] != "" else f"k{id(r)}"
        if key in placed:
            r["task"], r["ground"] = placed[key]
            continue
        grp = groups[key]
        mons = {}
        for g in grp:
            for m in str(g["monster_ids"]).split(";"):
                if m.isdigit():
                    mons[int(m)] = max(mons.get(int(m), 0), float(g["chance"] or 1))
        spawned = {m for m in mons if m in pts}
        best = None
        if spawned:
            c = {}
            at = None
            for m in sorted(spawned):
                for p in pts[m]:
                    c[m] = c.get(m, 0) + 1
                    at = at or p
            best = ground_text("H", None, 0, c) if at == "here" else ground_text("P", [int(x) for x in at.split(",")], 0, c)
        else:
            def rate(t):
                return sum(t["counts"].get(m, 0) * ch for m, ch in mons.items()) / max(1.0, t["area"])
            cand = [t for t in terr if any(m in t["counts"] for m in mons)]
            hold = [c for c in chosen if any(m in c["counts"] for m in mons)]
            if hold:
                t = hold[0]
            elif cand:
                t = max(cand, key=rate)
            else:
                t = None
            if t is not None:
                chosen.append(t)
                best = ground_text("T", (t["cx"], t["cy"], t["cz"]), t["area"], {m: t["counts"][m] for m in mons if m in t["counts"]})
            else:
                f = [(grp_, x, y, z, m) for m in mons for grp_, x, y, z in fixed.get(m, [])]
                if f:
                    top = max(sorted({e[0] for e in f}), key=lambda g: sum(1 for e in f if e[0] == g))
                    pick = [e for e in f if e[0] == top]
                    c = {}
                    for e in pick:
                        c[e[4]] = c.get(e[4], 0) + 1
                    xs, ys = [e[1] for e in pick], [e[2] for e in pick]
                    best = ground_text("P", (pick[0][1], pick[0][2], pick[0][3]), (max(xs) - min(xs)) * (max(ys) - min(ys)), c)
        prev = [o for o in order[:order.index(r)] if o["task"] != ""]
        if prev and best and prev[-1]["ground"] == best and prev[-1]["step"] == r["step"]:
            number = prev[-1]["task"]   # the same ground in the same step: hunted together
        else:
            n += 1
            number = n
        placed[key] = (number, best or "")
        r["task"], r["ground"] = number, best or ""
        if best is None:
            r["run"] = "no"
            r["timer_reason"] = "shortcut: the monsters have no territory or fixed spawn to hunt on, upgrade by placing them"

# ----------------------------------------------------------------------------- main

def main():
    dirs = quest_dirs()
    masters = read_masters()
    # which quest gives each mark item at its end
    qinfo = {}
    wanted = {}   # quest -> (tier, set(classes), marks)
    unmatched = []
    # 1st / 2nd class: the quests whose completion gives the mark items the masters take
    giver = {}
    for qid, d in dirs.items():
        if not (211 <= qid <= 233 or 401 <= qid <= 418):
            pass
    # find giver quests by scanning every quest script for `giveItems(..., MARK, 1)` with exitQuest in the same block (cheap pre-scan over all quests)
    cand = {}
    for qid, d in dirs.items():
        src = read_quest_src(d)
        if "AbstractSagaQuest" in src:
            continue
        env = Env(src)
        byb = {}
        for mn in ("onTalk", "onEvent", "onKill"):
            for a in method_acts(src, env, mn)[0]:
                byb.setdefault(id(a.stmt.parent), []).append(a)
        for lst in byb.values():
            if any(a.kind == "exitQuest" for a in lst):
                for a in lst:
                    if a.kind in ("giveItems", "rewardItems") and len(a.args) >= 3:
                        it = num(env.ev(a.args[1]))
                        if it is not None:
                            cand.setdefault(it, set()).add(qid)
    cls_rows = []
    for tier, new, frm, items, script in masters:
        qs = set()
        for it in items:
            g = cand.get(it, set())
            if not g:
                unmatched.append((script, CLASS.get(new), it))
            qs |= g
        cls_rows.append((tier, new, frm, items, script, sorted(qs)))
        for q in qs:
            w = wanted.setdefault(q, [tier, set(), set()])
            w[1].add(CLASS.get(new, str(new))); w[2].update(items)
    # 3rd class: sagas
    sagas = {}
    for qid, d in dirs.items():
        src = read_quest_src(d)
        if "AbstractSagaQuest" in src and "_classId" in src:
            env = Env(src)
            cid, prev = env.v.get("_classId"), env.v.get("_prevClass")
            sagas[qid] = (cid, prev)
            for k, c in enumerate(cid):
                cls_rows.append((3, c, (prev[k] if prev and k < len(prev) else None), [], "Saga Q%05d" % qid, [qid]))
            w = wanted.setdefault(qid, [3, set(), set()]); w[1].update(CLASS.get(c, str(c)) for c in cid)
    rows = []
    for qid in sorted(wanted):
        tier, classes, marks = wanted[qid]
        marks = [m for m in marks if qid in cand.get(m, ())] if tier < 3 else marks
        q = build_quest(qid, dirs[qid], tier, sorted(classes), sorted(marks), saga=qid in sagas)
        rows += emit_quest(q, tier, sorted(classes), sorted(marks))
        qinfo[qid] = q
    CAT = [("quest-spawned monster or NPC", r"spawned by the quest|spawns \d+|on event|on kill|mentioned in script|no spawn anywhere|no monster of this step"),
           ("raid boss", r"raid boss"), ("equip condition", r"equip"), ("spoil/sweep or a monster flag set in onAttack", r"spoil"), ("onAttack scripted", r"onAttack"),
           ("chance depends on held items", r"depends on how many"), ("timer", r"timer"), ("party", r"party"), ("pet/summon", r"pet/summon"),
           ("unparsed", r"unparsed|mixes the draw")]
    fall = {}
    for r in rows:
        if r["modelable"] == "no" and (r["step"] != "" or r.get("next_step")):
            for name, rx in CAT:
                if re.search(rx, r["reason"]):
                    fall.setdefault(r["quest_id"], set()).add(name)
    for qid, qq in qinfo.items():
        if qq["var_flow"]:
            fall.setdefault(qid, set()).add(qq["var_flow"])
    for r in rows:
        r["quest_fallback"] = ("flat timer: " + ", ".join(sorted(fall[r["quest_id"]]))) if r["quest_id"] in fall else ""
    runner_columns(rows, qinfo)
    with open(os.path.join(HERE, "quest_steps.tsv"), "w", encoding="utf-8", newline="") as f:
        w = csv.DictWriter(f, COLS, delimiter="\t", lineterminator="\n", extrasaction="ignore", restval="")
        w.writeheader()
        for r in sorted(rows, key=lambda r: (r["quest_id"], -1 if r["step"] == "" else r["step"], r["seq"])):
            w.writerow({k: ("" if v is None else v) for k, v in r.items()})
    with open(os.path.join(HERE, "quest_classes.tsv"), "w", encoding="utf-8", newline="") as f:
        w = csv.writer(f, delimiter="\t", lineterminator="\n")
        w.writerow(["tier", "class_id", "class", "from_class_id", "from_class", "mark_items", "master_script", "quests"])
        for tier, new, frm, items, script, qs in sorted(cls_rows, key=lambda r: (r[0], r[1] if r[1] is not None else -1)):
            w.writerow([tier, new, CLASS.get(new, ""), "" if frm is None else frm, CLASS.get(frm, ""), ";".join(map(str, items)), script, ";".join(f"Q{q:05d}" for q in qs)])
    print(f"{len(rows)} rows, {len(wanted)} quests", file=sys.stderr)
    for u in unmatched:
        print("no quest gives mark item:", u, file=sys.stderr)

if __name__ == "__main__":
    main()
